package dev.foxtok.hook

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.IXposedHookZygoteInit
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import dev.foxtok.app.Protocol
import dev.foxtok.bootstrap.CoreVerifier
import dev.foxtok.bootstrap.EmbeddedEnvironment
import dev.foxtok.bootstrap.EngineLoader
import dev.foxtok.bootstrap.FeatureHost
import dev.foxtok.bootstrap.FeatureRuntime
import dev.foxtok.bootstrap.XposedHookBridge
import dev.foxtok.engine.UpdateJournal
import java.io.File

class FoxTokModule : IXposedHookLoadPackage, IXposedHookZygoteInit {
    override fun initZygote(param: IXposedHookZygoteInit.StartupParam) {
        EmbeddedEnvironment.modulePath = param.modulePath
    }

    override fun handleLoadPackage(p: XC_LoadPackage.LoadPackageParam) {
        if (p.packageName != "com.zhiliaoapp.musically") return
        if (p.processName == p.packageName + ":foxtok") {
            // Some component factories are already executing when legacy modules initialize.
            // Also guard onCreate directly so the settings process never initializes TikTok SDKs.
            val appClass = XposedHelpers.findClass(p.appInfo.className, p.classLoader)
            XposedBridge.hookMethod(
                appClass.getMethod("onCreate"),
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        param.result = null
                    }
                },
            )
            installComponents()
            return
        }
        if (p.processName != p.packageName) return
        XposedBridge.log("FoxTok: initializing scoped module; confirmed-trial journal v2")
        try {
            XposedHelpers.findAndHookMethod(
                Application::class.java,
                "attach",
                Context::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val host = param.args[0] as Context
                        try {
                            start(host, param.thisObject as Application)
                        } catch (e: Throwable) {
                            XposedBridge.log("FoxTok disabled: ${e.javaClass.simpleName}")
                        }
                    }
                },
            )
        } catch (e: Throwable) {
            XposedBridge.log(e)
        }
    }

    private fun installComponents() {
        // The settings process needs a plain Application. TikTok's Application starts its
        // onboarding asynchronously; running it here would cover the FoxTok settings window.
        XposedHelpers.findAndHookMethod(
            android.app.AppComponentFactory::class.java,
            "instantiateApplication",
            ClassLoader::class.java,
            String::class.java,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    param.result = Application()
                }
            },
        )
        XposedHelpers.findAndHookMethod(
            android.app.Instrumentation::class.java,
            "newActivity",
            ClassLoader::class.java,
            String::class.java,
            android.content.Intent::class.java,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args[1] == "dev.foxtok.app.MainActivity")
                        param.result = dev.foxtok.app.MainActivity()
                }
            },
        )
        XposedHelpers.findAndHookMethod(
            android.app.AppComponentFactory::class.java,
            "instantiateService",
            ClassLoader::class.java,
            String::class.java,
            android.content.Intent::class.java,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args[1] == "dev.foxtok.app.UpdateJob")
                        param.result = dev.foxtok.app.UpdateJob()
                }
            },
        )
        XposedHelpers.findAndHookMethod(
            android.app.AppComponentFactory::class.java,
            "instantiateProvider",
            ClassLoader::class.java,
            String::class.java,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args[1] == "dev.foxtok.app.SettingsProvider")
                        param.result = dev.foxtok.app.SettingsProvider()
                }
            },
        )
    }

    private fun start(host: Context, application: Application) {
        var config =
            host.contentResolver.call(
                android.net.Uri.parse("content://${EmbeddedEnvironment.AUTHORITY}"),
                "snapshot",
                null,
                null,
            ) ?: return
        val module = EmbeddedEnvironment.wrap(host)
        val core = Protocol.core(module)
        val packageInfo = host.packageManager.getPackageInfo(host.packageName, 0)
        if (packageInfo.longVersionCode != core.versionCode) return
        // The normal launcher pre-verifies on an IO thread. A direct external launch verifies
        // once here so region/privacy hooks cannot start after the host's Application.onCreate.
        CoreVerifier.ensure(host)
        val channel = config.getString("channel", "stable")
        require(channel in setOf("stable", "beta"))
        val journal =
            UpdateJournal(
                File(
                    host.filesDir,
                    "foxtok/rules-api${Protocol.ENGINE_API}-${core.sha256.take(16)}-$channel",
                ),
            )
        val engine = EngineLoader(host, module, channel)
        config.getString("envelope")?.let { envelope ->
            try {
                val m = Protocol.verifyStored(module, envelope, channel, "rules")
                journal.stage(m.getLong("sequence"), m.getString("id"), envelope.toByteArray())
            } catch (_: Exception) {}
        }
        val active = journal.beginLaunch()
        val rules = mutableSetOf<String>()
        if (active != null)
            try {
                val m =
                    Protocol.verifyStored(module, active.toString(Charsets.UTF_8), channel, "rules")
                val r = m.getJSONArray("rules")
                for (i in 0 until r.length()) if (r.getJSONObject(i).getBoolean("enabled"))
                    rules.add(r.getJSONObject(i).getString("id"))
            } catch (_: Exception) {
                journal.rejectActive()
            }
        val verified = java.util.concurrent.atomic.AtomicBoolean(true)
        val main = Handler(Looper.getMainLooper())
        var current: java.lang.ref.WeakReference<Activity>? = null
        var installedRuntime: FeatureRuntime? = null
        var featureHooks: XposedHookBridge? = null
        var catalog = "[]"
        val diagnostics = java.util.concurrent.ConcurrentHashMap<String, org.json.JSONObject>()

        fun report() {
            try {
                val loaded = engine.runtime
                host.contentResolver.call(
                    android.net.Uri.parse("content://${EmbeddedEnvironment.AUTHORITY}"),
                    "health",
                    null,
                    Bundle().apply {
                        putString("active", journal.activeId())
                        putBoolean("verified", verified.get())
                        putString("channel", channel)
                        // The bundled version remains the floor for update requests even
                        // when loop protection rejected it and no runtime is executing.
                        putInt("engine", loaded?.version ?: Protocol.ENGINE_VERSION)
                        putBoolean("runtimeLoaded", loaded != null)
                        putString("catalog", if (loaded == null) "[]" else catalog)
                        putString(
                            "diagnostics",
                            org.json.JSONObject(diagnostics.toMap()).toString(),
                        )
                        putBoolean(
                            "confirmed",
                            loaded != null && verified.get() && journal.isConfirmed() && engine.confirmed,
                        )
                        putString(
                            "status",
                            if (!verified.get() || !config.getBoolean("enabled", true)) "disabled"
                            else if (engine.status == "rollback" || journal.status() == "rollback")
                                "rollback"
                            else "healthy",
                        )
                    },
                )
            } catch (_: Exception) {}
        }
        fun loadRuntime(): dev.foxtok.bootstrap.WindowRuntime? {
            val runtime = engine.load()
            if (runtime is FeatureRuntime && runtime !== installedRuntime) {
                featureHooks?.close()
                val bridge = XposedHookBridge {
                    main.post {
                        engine.failed()
                        installedRuntime = null
                        catalog = "[]"
                        report()
                    }
                }
                featureHooks = bridge
                try {
                    runtime.install(
                        object : FeatureHost {
                            override fun getContext() = host

                            override fun getHostClassLoader() = host.classLoader

                            override fun getHooks() = bridge

                            override fun report(
                                featureId: String,
                                state: String,
                                installedHooks: Int,
                            ) {
                                require(featureId.matches(Regex("[a-z0-9._-]{1,80}")))
                                require(state in setOf("supported", "missing", "failed", "active"))
                                require(installedHooks in 0..1000)
                                diagnostics[featureId] =
                                    org.json
                                        .JSONObject()
                                        .put("state", state)
                                        .put("hooks", installedHooks)
                            }
                        },
                        config.getString("featureConfig", "{\"enabled\":true,\"values\":{}}"),
                    )
                    catalog = engine.catalog(runtime)
                    require(catalog.length <= 65536)
                    org.json.JSONArray(catalog)
                    installedRuntime = runtime
                } catch (e: Throwable) {
                    bridge.close()
                    engine.failed()
                    throw e
                }
            }
            return runtime
        }
        var pendingConfirmation: Runnable? = null
        fun confirm(activity: Activity) {
            pendingConfirmation?.let { main.removeCallbacks(it) }
            if (journal.isConfirmed() && engine.confirmed) return
            val task = object : Runnable {
                override fun run() {
                    if (current?.get() !== activity || !verified.get() ||
                        activity.isFinishing || activity.isDestroyed) return
                    // The first frame can be delayed or covered by a system dialog.
                    if (!activity.hasWindowFocus()) {
                        main.postDelayed(this, 1500)
                        return
                    }
                    try {
                        journal.healthy()
                        engine.healthy()
                        report()
                    } catch (_: Exception) {}
                }
            }
            pendingConfirmation = task
            main.postDelayed(task, 15000)
        }
        fun applyRules(activity: Activity) {
            if (!verified.get()) return
            val enabled = config.getBoolean("enabled", true)
            try {
                val runtime = loadRuntime() ?: return
                (runtime as? FeatureRuntime)?.updateConfiguration(
                    config.getString("featureConfig", "{\"enabled\":true,\"values\":{}}"),
                )
                runtime.resume(
                    activity,
                    enabled && "screen-awake" in rules && config.getBoolean("screen-awake", false),
                    enabled && "immersive" in rules && config.getBoolean("immersive", false),
                )
            } catch (failure: Throwable) {
                android.util.Log.w("FoxTok", "Runtime resume failed", failure)
                engine.failed()
                report()
            }
        }
        application.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) {
                    dev.foxtok.app.UsageReporter.setForeground(host, true)
                    current = java.lang.ref.WeakReference(activity)
                    try {
                        config =
                            host.contentResolver.call(
                                android.net.Uri.parse("content://${EmbeddedEnvironment.AUTHORITY}"),
                                "snapshot",
                                null,
                                null,
                            ) ?: config
                    } catch (_: Exception) {}
                    applyRules(activity)
                    confirm(activity)
                    report()
                }

                override fun onActivityPaused(activity: Activity) {
                    dev.foxtok.app.UsageReporter.setForeground(host, false)
                    // Changes are scoped to the foreground host and never keep the phone awake in
                    // background.
                    if (current?.get() === activity) {
                        current = null
                        pendingConfirmation?.let { main.removeCallbacks(it) }
                        pendingConfirmation = null
                    }
                    try {
                        engine.runtime?.pause(activity)
                    } catch (failure: Throwable) {
                        android.util.Log.w("FoxTok", "Runtime pause failed", failure)
                        engine.failed()
                        report()
                    }
                }

                override fun onActivityCreated(a: Activity, b: Bundle?) {}

                override fun onActivityStarted(a: Activity) {}

                override fun onActivityStopped(a: Activity) {}

                override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}

                override fun onActivityDestroyed(a: Activity) {}
            },
        )
        engine.stage(config.getString("engineEnvelope"))
        engine.begin()
        try {
            loadRuntime()
        } catch (_: Throwable) {
            /* Selected package rejected; next resume loads recovery. */
        }
        val commands =
            object : android.os.Binder() {
                override fun onTransact(
                    code: Int,
                    data: android.os.Parcel,
                    reply: android.os.Parcel?,
                    flags: Int,
                ): Boolean {
                    if (code != android.os.IBinder.FIRST_CALL_TRANSACTION)
                        return super.onTransact(code, data, reply, flags)
                    require(android.os.Binder.getCallingUid() == android.os.Process.myUid())
                    data.enforceInterface("dev.foxtok.FeatureRuntime")
                    val runtime = engine.runtime as? FeatureRuntime ?: error("Движок недоступен")
                    val result = runtime.runDiagnostics()
                    reply!!.writeNoException()
                    reply.writeString(result)
                    return true
                }
            }
        host.contentResolver.call(
            android.net.Uri.parse("content://${EmbeddedEnvironment.AUTHORITY}"),
            "registerRuntime",
            null,
            Bundle().apply { putBinder("runtime", commands) },
        )
        report()
    }
}

package dev.foxtok.bootstrap

import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Process
import android.view.LayoutInflater
import dev.foxtok.app.Protocol
import java.io.File
import kotlinx.coroutines.delay

/** The embedded module owns resources and storage without a separately installed package. */
object EmbeddedEnvironment {
    var modulePath: String? = null
    const val AUTHORITY = "com.zhiliaoapp.musically.foxtok.settings"
    private var cachedResources: Pair<String, Resources>? = null

    @Synchronized
    fun wrap(base: Context): Context {
        if (base is ModuleContext || base.packageName != "com.zhiliaoapp.musically") return base
        val path = requireNotNull(modulePath) { "Embedded module path is unavailable" }
        val key = path + base.resources.configuration.toString()
        val resources =
            cachedResources?.takeIf { it.first == key }?.second
                ?: run {
                    if (android.app.Application.getProcessName().endsWith(":foxtok")) {
                        val info = requireNotNull(
                            base.packageManager.getPackageArchiveInfo(path, 0)?.applicationInfo,
                        )
                        info.sourceDir = path
                        info.publicSourceDir = path
                        val module = base.packageManager.getResourcesForApplication(info)
                        @Suppress("DEPRECATION")
                        return@run Resources(
                            module.assets,
                            base.resources.displayMetrics,
                            base.resources.configuration,
                        ).also { cachedResources = key to it }
                    }
                    val assets = AssetManager::class.java.getDeclaredConstructor().newInstance()
                    val cookie =
                        AssetManager::class
                            .java
                            .getMethod("addAssetPath", String::class.java)
                            .invoke(assets, path) as Int
                    check(cookie != 0) { "Cannot load embedded resources" }
                    @Suppress("DEPRECATION")
                    Resources(assets, base.resources.displayMetrics, base.resources.configuration)
                        .also {
                            cachedResources = key to it
                        }
                }
        return ModuleContext(base, resources)
    }

    private class ModuleContext(base: Context, private val moduleResources: Resources) :
        ContextWrapper(base) {
        override fun getResources() = moduleResources

        override fun getAssets() = moduleResources.assets

        override fun getClassLoader() = EmbeddedEnvironment::class.java.classLoader!!

        override fun getApplicationContext(): Context =
            ModuleContext(baseContext.applicationContext, moduleResources)

        override fun getFilesDir() = File(baseContext.filesDir, "foxtok-app").apply { mkdirs() }

        override fun getCacheDir() = File(baseContext.cacheDir, "foxtok-app").apply { mkdirs() }

        override fun getSystemService(name: String): Any? =
            if (name == LAYOUT_INFLATER_SERVICE)
                LayoutInflater.from(baseContext).cloneInContext(this)
            else super.getSystemService(name)
    }

    /**
     * Seed only previously absent state, verifying shipped packages exactly like network packages.
     */
    fun seed(context: Context) {
        val prefs = context.getSharedPreferences("foxtok", 0)
        // Existing installations retain even implicit choices from earlier defaults.
        if (prefs.all.isEmpty()) {
            val defaults =
                org.json.JSONObject().put("privacy-contacts", true).put("privacy-apps", true)
            check(prefs.edit().putString("features", defaults.toString()).commit())
        }
        val bundledFingerprint =
            Protocol.hash(context.assets.open("bundled-engine.json").use { it.readBytes() })
                .take(16)
        val seedKey =
            "embeddedSeeded:${Protocol.ENGINE_API}:${Protocol.core(context).sha256}:$bundledFingerprint"
        if (prefs.getBoolean(seedKey, false)) return
        seedChannel(context, "stable", "bundled-rules.json", "bundled-engine.json")
        seedChannel(context, "beta", "bundled-beta-rules.json", "bundled-beta-engine.json")
        check(
            prefs
                .edit()
                .putBoolean(seedKey, true)
                .putLong("hostSeen", 0)
                .putBoolean("hostConfirmed", false)
                .remove("hostRuntimeLoaded")
                .remove("hostActive")
                .remove("hostStatus")
                .remove("localDiagnostics")
                .remove("diagnosticsAt")
                .remove("engineAvailable:stable")
                .remove("engineAvailable:beta")
                .remove("updateMessage")
                .remove("lastCheck")
                .putString("featureCatalog", "[]")
                .putString("featureDiagnostics", "{}")
                .putBoolean("restartRequired", true)
                .remove("hostEngine")
                .remove("hostEngine:stable")
                .remove("hostEngine:beta")
                .commit(),
        )
    }

    private fun seedChannel(
        context: Context,
        channel: String,
        rulesAsset: String,
        engineAsset: String,
    ) {
        val prefs = context.getSharedPreferences("foxtok", 0)
        val rules = context.assets.open(rulesAsset).bufferedReader().use { it.readText() }
        var r = Protocol.verifyStored(context, rules, channel, "rules")
        val engine = context.assets.open(engineAsset).bufferedReader().use { it.readText() }
        var e = Protocol.verifyStored(context, engine, channel, "engine")
        val rulesFile = File(context.filesDir, "latest-rules-$channel.json")
        val previousRules = runCatching {
            Protocol.verifyStored(context, rulesFile.readText(), channel, "rules")
        }
            .getOrNull()
        if (previousRules == null || previousRules.getLong("sequence") < r.getLong("sequence"))
            dev.foxtok.app.UpdateClient.writeAtomic(rulesFile, rules.toByteArray())
        else r = previousRules
        val engineFile = File(context.filesDir, "engine-update-$channel.json")
        val artifact = e.getJSONObject("artifact")
        val apk = File(context.filesDir, "engine-candidates/${artifact.getString("sha256")}.apk")
        if (!apk.isFile || apk.length() != artifact.getLong("size") || Protocol.hash(apk) != artifact.getString("sha256")) {
            apk.parentFile!!.mkdirs()
            val bytes = context.assets.open("bundled-runtime.apk").use { it.readBytes() }
            require(
                bytes.size.toLong() == artifact.getLong("size") &&
                    Protocol.hash(bytes) == artifact.getString("sha256"),
            )
            dev.foxtok.app.UpdateClient.writeAtomic(apk, bytes)
            check(apk.setReadOnly())
        }
        val previousEngine = runCatching {
            Protocol.verifyStored(context, engineFile.readText(), channel, "engine")
        }
            .getOrNull()
        if (previousEngine == null || previousEngine.getLong("sequence") < e.getLong("sequence"))
            dev.foxtok.app.UpdateClient.writeAtomic(engineFile, engine.toByteArray())
        else e = previousEngine
        check(
            prefs
                .edit()
                .putLong(
                    Protocol.stateKey(context, "rulesHighWater", channel),
                    maxOf(
                        prefs.getLong(Protocol.stateKey(context, "rulesHighWater", channel), 0),
                        r.getLong("sequence"),
                    ),
                )
                .putString("availableRules:$channel", r.getString("id"))
                .putLong(
                    Protocol.stateKey(context, "engineHighWater", channel),
                    maxOf(
                        prefs.getLong(Protocol.stateKey(context, "engineHighWater", channel), 0),
                        e.getLong("sequence"),
                    ),
                )
                .putLong(
                    Protocol.stateKey(context, "engineStagedSequence", channel),
                    e.getLong("sequence"),
                )
                .putBoolean("engineStaged:$channel", true)
                .commit(),
        )
    }

    suspend fun openTikTok(context: Context) {
        val prefs = context.getSharedPreferences("foxtok", 0)
        val restart = prefs.getBoolean("restartRequired", false)
        if (restart) {
            val manager = context.getSystemService(ActivityManager::class.java)
            val previous = manager.runningAppProcesses.orEmpty()
                .firstOrNull {
                    it.uid == Process.myUid() &&
                        it.processName == "com.zhiliaoapp.musically" &&
                        it.pid != Process.myPid()
                }
            if (previous != null) {
                Process.killProcess(previous.pid)
                // Let ActivityManager retire the old process before starting the launcher.
                // Reusing a pending popup from the previous task can immediately exit TikTok.
                for (attempt in 1..20) {
                    delay(100)
                    if (manager.runningAppProcesses.orEmpty().none {
                            it.pid == previous.pid && it.uid == previous.uid
                        }) break
                    check(attempt < 20) { "TikTok ещё закрывается. Повторите запуск через несколько секунд." }
                }
            }
        }
        context.startActivity(
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(
                    "com.zhiliaoapp.musically",
                    "com.ss.android.ugc.aweme.splash.SplashActivity",
                )
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .apply {
                    // The FoxTok activity has its own affinity. Only reset TikTok's task
                    // when applying a restart, leaving ordinary foreground returns intact.
                    if (restart) addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
                },
        )
    }
}

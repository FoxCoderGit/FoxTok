package dev.foxtok.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.io.File

/** Read bridge for the scoped host; writable state is limited to authenticated health reports. */
class SettingsProvider : ContentProvider() {
    @Volatile private var runtimeBinder: android.os.IBinder? = null

    override fun onCreate(): Boolean {
        dev.foxtok.bootstrap.EmbeddedEnvironment.seed(
            dev.foxtok.bootstrap.EmbeddedEnvironment.wrap(context!!),
        )
        return true
    }

    private fun checkCaller() {
        val c = context!!
        val uid = Binder.getCallingUid()
        if (uid == c.applicationInfo.uid) return
        val packages =
            c.packageManager.getPackagesForUid(uid) ?: throw SecurityException("Unknown caller")
        require(packages.contains("com.zhiliaoapp.musically")) { "Wrong package" }
        require(
            c.packageManager.checkSignatures(c.applicationInfo.uid, uid) ==
                PackageManager.SIGNATURE_MATCH,
        ) {
            "Wrong signing certificate"
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        checkCaller()
        val c = dev.foxtok.bootstrap.EmbeddedEnvironment.wrap(context!!)
        val prefs = c.getSharedPreferences("foxtok", 0)
        if (method == "registerRuntime") {
            val remote =
                extras?.getBinder("runtime") ?: throw IllegalArgumentException("Missing runtime")
            remote.linkToDeath({ if (runtimeBinder == remote) runtimeBinder = null }, 0)
            runtimeBinder = remote
            return Bundle.EMPTY
        }
        if (method == "diagnose") {
            val remote = runtimeBinder ?: error("Сначала откройте TikTok для подключения движка")
            val data = android.os.Parcel.obtain()
            val reply = android.os.Parcel.obtain()
            try {
                data.writeInterfaceToken("dev.foxtok.FeatureRuntime")
                check(remote.transact(android.os.IBinder.FIRST_CALL_TRANSACTION, data, reply, 0))
                reply.readException()
                val result = reply.readString() ?: error("Пустой результат проверки")
                require(result.length <= 16384)
                val rows = org.json.JSONArray(result)
                require(rows.length() <= 100)
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    require(row.getString("code").matches(Regex("[a-z0-9._-]{1,80}")))
                    row.getBoolean("passed")
                }
                check(
                    prefs
                        .edit()
                        .putString("localDiagnostics", result)
                        .putLong("diagnosticsAt", System.currentTimeMillis())
                        .commit(),
                )
                return Bundle().apply { putString("result", result) }
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        if (method == "usage") {
            val source =
                extras?.getBinder("source") ?: throw IllegalArgumentException("Missing source")
            UsageTracker.event(c, source, extras.getBoolean("foreground", false))
            return Bundle.EMPTY
        }
        if (method == "snapshot")
            return Bundle().apply {
                putBoolean("enabled", prefs.getBoolean("enabled", true))
                putBoolean("screen-awake", prefs.getBoolean("screen-awake", false))
                putBoolean("immersive", prefs.getBoolean("immersive", false))
                putString("channel", prefs.getString("channel", "stable"))
                putString(
                    "featureConfig",
                    org.json
                        .JSONObject()
                        .put("enabled", prefs.getBoolean("enabled", true))
                        .put("values", org.json.JSONObject(prefs.getString("features", "{}")!!))
                        .toString(),
                )
                val channel = prefs.getString("channel", "stable")!!
                val f = File(c.filesDir, "latest-rules-$channel.json")
                if (f.exists() && f.length() <= 131072) putString("envelope", f.readText())
                if (prefs.getBoolean("engineStaged:$channel", false)) {
                    val engine = File(c.filesDir, "engine-update-$channel.json")
                    if (engine.exists() && engine.length() <= 131072)
                        putString("engineEnvelope", engine.readText())
                }
            }
        if (method == "health") {
            val catalog = extras?.getString("catalog") ?: "[]"
            val diagnostics = extras?.getString("diagnostics") ?: "{}"
            require(catalog.length <= 65536 && diagnostics.length <= 16384)
            org.json.JSONArray(catalog)
            org.json.JSONObject(diagnostics)
            val active = extras?.getString("active") ?: ""
            val status = extras?.getString("status") ?: "healthy"
            val loaded = extras?.getBoolean("runtimeLoaded", true) ?: false
            val engine =
                extras?.getInt("engine", Protocol.ENGINE_VERSION) ?: Protocol.ENGINE_VERSION
            val channel = extras?.getString("channel") ?: "stable"
            require(channel in setOf("stable", "beta"))
            require(engine > 0)
            require(
                active.matches(Regex("[a-z0-9._-]{0,80}")) &&
                    status in setOf("healthy", "rollback", "disabled"),
            )
            check(
                prefs
                    .edit()
                    .also { editor ->
                        if (!loaded || prefs.getInt("hostEngine", -1) != engine) {
                            editor.remove("localDiagnostics").remove("diagnosticsAt")
                        }
                    }
                    .putString("hostActive", active)
                    .putString("hostStatus", status)
                    .putInt("hostEngine", engine)
                    .putInt("hostEngine:$channel", engine)
                    .putBoolean("hostRuntimeLoaded", loaded)
                    .putBoolean("hostConfirmed", loaded && extras?.getBoolean("confirmed", false) == true)
                    .putLong("hostSeen", System.currentTimeMillis())
                    .putString("featureCatalog", if (loaded) catalog else "[]")
                    .putString("featureDiagnostics", diagnostics)
                    .commit(),
            )
            if (
                channel == prefs.getString("channel", "stable") &&
                    extras?.getBoolean("verified", false) == true
            )
                prefs.edit().putBoolean("restartRequired", false).apply()
            return Bundle.EMPTY
        }
        throw IllegalArgumentException("Unknown method")
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        checkCaller()
        require(mode == "r" && uri.pathSegments.size == 2 && uri.pathSegments[0] == "engine")
        val hash = uri.pathSegments[1]
        require(hash.matches(Regex("[a-f0-9]{64}")))
        return ParcelFileDescriptor.open(
            File(
                dev.foxtok.bootstrap.EmbeddedEnvironment.wrap(context!!).filesDir,
                "engine-candidates/$hash.apk",
            ),
            ParcelFileDescriptor.MODE_READ_ONLY,
        )
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw SecurityException("Read-only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw SecurityException("Read-only")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw SecurityException("Read-only")
}

package dev.foxtok.bootstrap

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import dalvik.system.DexClassLoader
import dev.foxtok.app.Protocol
import dev.foxtok.app.SettingsSchema
import dev.foxtok.engine.UpdateJournal
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import org.json.JSONObject

/** Stable verifier/selector. No class is resolved from an APK before all checks succeed. */
class EngineLoader(
    private val host: Context,
    private val module: Context,
    private val channel: String,
) {
    private val directory =
        File(
                host.filesDir,
                "foxtok/engine-api${Protocol.ENGINE_API}-${Protocol.core(module).sha256.take(16)}-$channel",
            )
            .apply { mkdirs() }
    private val journal = UpdateJournal(directory)
    private var selected: ByteArray? = null
    private var settingsSchema = emptyMap<String, JSONObject>()
    var runtime: WindowRuntime? = null
        private set

    val status
        get() = journal.status()

    val activeId
        get() = journal.activeId()

    val confirmed
        get() = journal.isConfirmed()

    fun stage(envelope: String?) {
        if (envelope == null) return
        try {
            val manifest = Protocol.verifyStored(module, envelope, channel, "engine")
            if (manifest.getLong("sequence") <= journal.highWater()) return
            val artifact = manifest.getJSONObject("artifact")
            val hash = artifact.getString("sha256")
            val apk = File(directory, "$hash.apk")
            if (!apk.exists()) {
                val part = File(directory, "$hash.part")
                try {
                    val uri = Uri.parse("content://${EmbeddedEnvironment.AUTHORITY}/engine/$hash")
                    host.contentResolver.openInputStream(uri)!!.use { input ->
                        FileOutputStream(part).use { out ->
                            var count = 0L
                            val buffer = ByteArray(32768)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                count += n
                                require(count <= artifact.getLong("size"))
                                out.write(buffer, 0, n)
                            }
                            require(count == artifact.getLong("size"))
                            out.fd.sync()
                        }
                    }
                    verifyApk(part, manifest)
                    check(part.setReadOnly())
                    java.nio.file.Files.move(
                        part.toPath(),
                        apk.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    )
                } finally {
                    part.delete()
                }
            }
            verifyApk(apk, manifest)
            journal.stage(
                manifest.getLong("sequence"),
                manifest.getString("id"),
                envelope.toByteArray(),
            )
        } catch (_: Exception) {
            /* A failed candidate never replaces the selected engine. */
        }
    }

    fun begin() {
        selected = journal.beginLaunch()
    }

    fun catalog(runtime: FeatureRuntime): String =
        SettingsSchema.apply(runtime.catalog, settingsSchema)

    fun load(): WindowRuntime? {
        runtime?.let {
            return it
        }
        // Reject a broken candidate, then independently validate the last confirmed package.
        repeat(2) {
            val bytes = selected ?: return builtin()
            try {
                val m =
                    Protocol.verifyStored(module, bytes.toString(Charsets.UTF_8), channel, "engine")
                val apk = File(directory, m.getJSONObject("artifact").getString("sha256") + ".apk")
                return loadVerified(apk, m)
            } catch (_: Throwable) {
                journal.rejectActive()
                selected = journal.activeBytes()
            }
        }
        return builtin()
    }

    private fun loadVerified(apk: File, m: JSONObject): WindowRuntime {
        verifyApk(apk, m)
        val nextSchema =
            java.util.zip.ZipFile(apk).use { zip ->
                val entry = zip.getEntry(SettingsSchema.PATH) ?: return@use emptyMap()
                require(entry.size in 1..SettingsSchema.MAX_BYTES.toLong())
                val bytes = zip.getInputStream(entry).use(SettingsSchema::read)
                require(bytes.size.toLong() == entry.size)
                SettingsSchema.parse(bytes.toString(Charsets.UTF_8))
            }
        check(apk.setReadOnly())
        val parent = WindowRuntime::class.java.classLoader!!
        val loader =
            object :
                DexClassLoader(
                    apk.absolutePath,
                    host.codeCacheDir.absolutePath,
                    null,
                    parent,
                ) {
                override fun loadClass(name: String, resolve: Boolean): Class<*> {
                    synchronized(this) {
                        val found =
                            findLoadedClass(name)
                                ?: if (name.startsWith("dev.foxtok.runtime."))
                                    findClass(name)
                                else super.loadClass(name, false)
                        if (resolve) resolveClass(found)
                        return found
                    }
                }
            }
        val candidate =
            loader
                .loadClass("dev.foxtok.runtime.WindowRuntimeImpl")
                .getDeclaredConstructor()
                .newInstance() as WindowRuntime
        require(candidate.version == m.getInt("engineVersion"))
        settingsSchema = nextSchema
        runtime = candidate
        return candidate
    }

    // A recovery start must use exactly the bytes pinned by the factory envelope.
    // Never compile the next OTA's development sources into an older bootstrap.
    private fun builtin(): WindowRuntime? {
        val asset = if (channel == "beta") "bundled-beta-engine.json" else "bundled-engine.json"
        val envelope = module.assets.open(asset).bufferedReader().use { it.readText() }
        val m = Protocol.verifyStored(module, envelope, channel, "engine")
        require(m.getInt("engineVersion") == Protocol.ENGINE_VERSION)
        if (journal.rejectedId() == m.getString("id")) return null
        val artifact = m.getJSONObject("artifact")
        val expected = artifact.getString("sha256")
        val file = File(directory, "factory-$expected.apk")
        if (!file.isFile || file.length() != artifact.getLong("size") || Protocol.hash(file) != expected) {
            val bytes = module.assets.open("bundled-runtime.apk").use { it.readBytes() }
            require(bytes.size.toLong() == artifact.getLong("size") && Protocol.hash(bytes) == expected)
            dev.foxtok.app.UpdateClient.writeAtomic(file, bytes)
        }
        return loadVerified(file, m)
    }

    fun failed() {
        try {
            (runtime as? FeatureRuntime)?.close()
        } catch (_: Throwable) {}
        try {
            journal.rejectActive()
            selected = journal.activeBytes()
        } catch (_: Exception) {
            selected = null
        }
        runtime = null
    }

    fun healthy() {
        journal.healthy()
    }

    private fun verifyApk(file: File, manifest: JSONObject) {
        val a = manifest.getJSONObject("artifact")
        require(file.length() == a.getLong("size"))
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val b = ByteArray(65536)
            while (true) {
                val n = input.read(b)
                if (n < 0) break
                digest.update(b, 0, n)
            }
        }
        require(digest.digest().joinToString("") { "%02x".format(it) } == a.getString("sha256"))
        val info =
            module.packageManager.getPackageArchiveInfo(
                file.absolutePath,
                PackageManager.GET_SIGNING_CERTIFICATES,
            ) ?: error("Invalid engine APK")
        require(
            info.packageName == "dev.foxtok.runtime" &&
                info.longVersionCode == manifest.getLong("engineVersion"),
        )
        val signers = info.signingInfo?.apkContentsSigners ?: error("Missing engine certificate")
        val current =
            module.packageManager
                .getPackageInfo(module.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo!!
                .apkContentsSigners
        require(
            signers.size == 1 &&
                current.size == 1 &&
                signers[0] == current[0] &&
                Protocol.hash(signers[0].toByteArray()) == a.getString("certificateSha256"),
        )
    }
}

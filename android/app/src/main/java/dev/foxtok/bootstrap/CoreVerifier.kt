package dev.foxtok.bootstrap

import android.content.Context
import dev.foxtok.app.Protocol
import dev.foxtok.app.UpdateClient
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.json.JSONObject

/**
 * Verify once per immutable installed APK. A private proof is invalidated by package replacement.
 */
object CoreVerifier {
    @Synchronized
    fun ensure(context: Context) {
        val core = Protocol.core(EmbeddedEnvironment.wrap(context))
        val source = File(context.applicationInfo.sourceDir)
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        require(info.longVersionCode == core.versionCode) { "Версия ядра не совпадает" }
        val expected =
            JSONObject()
                .put("path", source.canonicalPath)
                .put("size", source.length())
                .put("modified", source.lastModified())
                .put("updated", info.lastUpdateTime)
                .put("sha256", core.sha256)
        val proof = File(context.applicationInfo.dataDir, "files/foxtok/core-verified.json")
        if (
            proof.exists() &&
                proof.length() < 4096 &&
                runCatching { proof.readText() }.getOrNull() == expected.toString()
        )
            return
        val digest = MessageDigest.getInstance("SHA-256")
        ZipFile(source).use { zip ->
            val original = zip.getEntry("assets/lspatch/origin.apk")
            (if (original != null) zip.getInputStream(original) else source.inputStream()).use {
                input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        }
        require(digest.digest().joinToString("") { "%02x".format(it) } == core.sha256) {
            "SHA-256 ядра не совпадает"
        }
        proof.parentFile!!.mkdirs()
        UpdateClient.writeAtomic(proof, expected.toString().toByteArray())
    }
}

package dev.foxtok.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.net.URL
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import org.json.JSONObject

class UpdateClient(private val context: Context) {
    private val prefs = context.getSharedPreferences("foxtok", Context.MODE_PRIVATE)
    private val service =
        JSONObject(context.assets.open("service.json").bufferedReader().use { it.readText() })
    private val origin = service.getString("origin")
    private val factory by lazy {
        if (service.optString("trust") == "system") HttpsURLConnection.getDefaultSSLSocketFactory()
        else {
            val cert =
                context.assets.open("server-cert.der").use {
                    CertificateFactory.getInstance("X.509").generateCertificate(it)
                }
            val store = KeyStore.getInstance(KeyStore.getDefaultType())
            store.load(null)
            store.setCertificateEntry("foxtok", cert)
            val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tm.init(store)
            SSLContext.getInstance("TLS").apply { init(null, tm.trustManagers, null) }.socketFactory
        }
    }

    private fun id(key: String, length: Int): String {
        prefs.getString(key, null)?.let {
            return it
        }
        val value =
            java.security.SecureRandom().generateSeed(length).joinToString("") { "%02x".format(it) }
        check(prefs.edit().putString(key, value).commit())
        return value
    }

    private fun connection(path: String, method: String = "GET"): HttpsURLConnection {
        require(origin.startsWith("https://"))
        return (URL(origin + path).openConnection() as HttpsURLConnection).apply {
            sslSocketFactory = factory
            connectTimeout = 15000
            readTimeout = 20000
            requestMethod = method
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            // The platform HTTP client can reuse a closed TLS socket after a long idle interval.
            // Update checks are infrequent; finish each connection explicitly instead of retrying a
            // stale pool entry.
            setRequestProperty("Connection", "close")
        }
    }

    private fun json(path: String, method: String = "GET", data: JSONObject? = null): JSONObject {
        val c = connection(path, method)
        try {
            if (data != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(data.toString().toByteArray()) }
            }
            require(c.responseCode in 200..299) { "Сервер вернул ${c.responseCode}" }
            val bytes =
                c.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        require(out.size() + n <= 131072) { "Ответ слишком большой" }
                        out.write(buffer, 0, n)
                    }
                    out.toByteArray()
                }
            return JSONObject(bytes.toString(Charsets.UTF_8))
        } finally {
            c.disconnect()
        }
    }

    @Synchronized
    fun checkUpdates(): String {
        synchronized(UpdateClient::class.java) {
            // Erasure is retried before any future telemetry; consent is already disabled locally.
            if (prefs.getBoolean("erasePending", false))
                try {
                    eraseTelemetry()
                } catch (_: Exception) {
                    /* Erasure never blocks independent updates. */
                }
            val core = Protocol.core(context)
            val channel = prefs.getString("channel", "stable")!!
            val response =
                json(
                    "/v1/updates?engine=${Protocol.ENGINE_API}&coreVersion=${core.versionCode}&coreSha256=${core.sha256}&channel=$channel&cohort=${id("cohort",16)}",
                )
            var message = "Вы используете актуальные правила"
            if (!response.isNull("rules")) {
                val envelope = response.getJSONObject("rules").toString()
                val manifest = Protocol.verify(context, envelope, channel, "rules")
                val high = prefs.getLong(Protocol.stateKey(context, "rulesHighWater", channel), 0)
                if (manifest.getLong("sequence") > high) {
                    writeAtomic(
                        File(context.filesDir, "latest-rules-$channel.json"),
                        envelope.toByteArray(),
                    )
                    check(
                        prefs
                            .edit()
                            .putLong(
                                Protocol.stateKey(context, "rulesHighWater", channel),
                                manifest.getLong("sequence"),
                            )
                            .putString("availableRules:$channel", manifest.getString("id"))
                            .commit(),
                    )
                    message = "Правила ${manifest.getString("id")} готовы. Перезапустите TikTok."
                    prefs.edit().putBoolean("restartRequired", true).apply()
                }
            }
            var engineOffered = false
            if (!response.isNull("engine")) {
                val envelope = response.getJSONObject("engine").toString()
                val m = Protocol.verify(context, envelope, channel, "engine")
                if (
                    m.getLong("sequence") >=
                        prefs.getLong(Protocol.stateKey(context, "engineHighWater", channel), 0) &&
                        m.getInt("engineVersion") >
                            prefs.getInt("hostEngine:$channel", Protocol.ENGINE_VERSION) &&
                        m.getLong("sequence") >
                            prefs.getLong(
                                Protocol.stateKey(context, "engineStagedSequence", channel),
                                0,
                            )
                ) {
                    writeAtomic(
                        File(context.filesDir, "engine-offer-$channel.json"),
                        envelope.toByteArray(),
                    )
                    check(
                        prefs
                            .edit()
                            .putLong(
                                Protocol.stateKey(context, "engineHighWater", channel),
                                m.getLong("sequence"),
                            )
                            .putBoolean("engineAvailable:$channel", true)
                            .commit(),
                    )
                    engineOffered = true
                    message =
                        "Доступен движок ${m.getInt("engineVersion")}. Нажмите «Применить обновление движка»."
                }
            }
            if (!engineOffered) prefs.edit().putBoolean("engineAvailable:$channel", false).apply()
            prefs
                .edit()
                .putLong("lastCheck", System.currentTimeMillis())
                .putString("updateMessage", message)
                .apply()
            if (prefs.getBoolean("analytics", false))
                try {
                    sendTelemetry()
                } catch (_: Exception) {
                    /* Daily totals remain queued for the next heartbeat. */
                }
            return message
        }
    }

    private fun sendTelemetry() {
        if (!prefs.getBoolean("analytics", false) || prefs.getBoolean("erasePending", false)) return
        val b =
            JSONObject()
                .put("consent", true)
                .put("id", id("installId", 16))
                .put("token", id("installToken", 32))
                .put("engine", prefs.getInt("hostEngine", Protocol.ENGINE_VERSION))
                .put("core", Protocol.core(context).versionCode)
                .put("android", Build.VERSION.SDK_INT)
                .put("rules", prefs.getString("hostActive", ""))
                .put("channel", prefs.getString("channel", "stable"))
                .put("status", prefs.getString("hostStatus", "healthy"))
        if (prefs.getInt("consentVersion", 1) >= 2) {
            b.put("consentVersion", 2)
                .put("usageDays", UsageTracker.payload(context))
                .put("foreground", UsageTracker.foreground(context))
        }
        json("/v1/telemetry", "POST", b)
    }

    fun syncTelemetry() {
        synchronized(UpdateClient::class.java) {
            if (prefs.getBoolean("erasePending", false)) eraseTelemetry()
            sendTelemetry()
        }
    }

    fun setConsent(enabled: Boolean) {
        synchronized(UpdateClient::class.java) {
            if (enabled) {
                check(!prefs.getBoolean("erasePending", false)) {
                    "Сначала дождитесь удаления предыдущих данных"
                }
                check(
                    prefs
                        .edit()
                        .putBoolean("analytics", true)
                        .putInt("consentVersion", 2)
                        .putBoolean("analyticsChoiceMade", true)
                        .commit(),
                )
                sendTelemetry()
            } else {
                check(
                    prefs
                        .edit()
                        .putBoolean("analytics", false)
                        .putBoolean("erasePending", true)
                        .putBoolean("analyticsChoiceMade", true)
                        .commit(),
                )
                UsageTracker.reset(context)
                eraseTelemetry()
            }
        }
    }

    private fun eraseTelemetry() {
        val install = prefs.getString("installId", null)
        if (install != null)
            json(
                "/v1/telemetry",
                "DELETE",
                JSONObject().put("id", install).put("token", prefs.getString("installToken", "")),
            )
        check(
            prefs
                .edit()
                .remove("installId")
                .remove("installToken")
                .putBoolean("erasePending", false)
                .commit(),
        )
    }

    fun downloadEngine(): File {
        val channel = prefs.getString("channel", "stable")!!
        val m =
            Protocol.verify(
                context,
                File(context.filesDir, "engine-offer-$channel.json").readText(),
                channel,
                "engine",
            )
        require(
            m.getLong("sequence") >=
                prefs.getLong(Protocol.stateKey(context, "engineHighWater", channel), 0) &&
                m.getInt("engineVersion") >
                    prefs.getInt("hostEngine:$channel", Protocol.ENGINE_VERSION),
        )
        val artifact = m.getJSONObject("artifact")
        val expected = artifact.getLong("size")
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val temp = File(dir, "engine.part")
        val file = File(dir, "foxtok-engine.apk")
        val c = connection("/v1/artifacts/${artifact.getString("sha256")}.apk")
        c.readTimeout = 60000
        try {
            require(c.responseCode == 200)
            var count = 0L
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            c.inputStream.use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(32768)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        require(count <= expected) { "APK слишком большой" }
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            require(count == expected && hash == artifact.getString("sha256")) {
                "SHA-256 APK не совпадает"
            }
            val info =
                context.packageManager.getPackageArchiveInfo(
                    temp.absolutePath,
                    PackageManager.GET_SIGNING_CERTIFICATES,
                ) ?: error("Некорректный APK")
            require(
                info.packageName == "dev.foxtok.runtime" &&
                    info.longVersionCode == m.getLong("engineVersion"),
            ) {
                "Неожиданный пакет или версия"
            }
            val cert =
                info.signingInfo?.apkContentsSigners?.singleOrNull()
                    ?: error("Неожиданный сертификат")
            val current =
                context.packageManager
                    .getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo!!
                    .apkContentsSigners
                    .single()
            require(
                Protocol.hash(cert.toByteArray()) == artifact.getString("certificateSha256") &&
                    cert == current,
            ) {
                "Сертификат APK не совпадает"
            }
            java.nio.file.Files.move(
                temp.toPath(),
                file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
            return file
        } finally {
            c.disconnect()
            temp.delete()
        }
    }

    fun stageEngine(): String {
        synchronized(UpdateClient::class.java) {
            val channel = prefs.getString("channel", "stable")!!
            val envelope = File(context.filesDir, "engine-offer-$channel.json").readText()
            val m = Protocol.verify(context, envelope, channel, "engine")
            val downloaded = downloadEngine()
            val hash = m.getJSONObject("artifact").getString("sha256")
            val dir = File(context.filesDir, "engine-candidates").apply { mkdirs() }
            val target = File(dir, "$hash.apk")
            if (
                !target.exists() ||
                    target.length() != downloaded.length() ||
                    Protocol.hash(target) != hash
            ) {
                val part = File(dir, "$hash.part")
                try {
                    downloaded.inputStream().use { input ->
                        java.io.FileOutputStream(part).use { out ->
                            input.copyTo(out)
                            out.fd.sync()
                        }
                    }
                    check(part.setReadOnly())
                    java.nio.file.Files.move(
                        part.toPath(),
                        target.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                } finally {
                    part.delete()
                }
            }
            writeAtomic(
                File(context.filesDir, "engine-update-$channel.json"),
                envelope.toByteArray(),
            )
            check(
                prefs
                    .edit()
                    .putBoolean("engineStaged:$channel", true)
                    .putBoolean("restartRequired", true)
                    .putLong(
                        Protocol.stateKey(context, "engineStagedSequence", channel),
                        m.getLong("sequence"),
                    )
                    .putBoolean("engineAvailable:$channel", false)
                    .commit(),
            )
            return "Движок проверен и готов. Перезапустите TikTok."
        }
    }

    companion object {
        fun writeAtomic(file: File, bytes: ByteArray) {
            val temp = File(file.parentFile, file.name + ".tmp")
            java.io.FileOutputStream(temp).use {
                it.write(bytes)
                it.fd.sync()
            }
            java.nio.file.Files.move(
                temp.toPath(),
                file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
        }
    }
}

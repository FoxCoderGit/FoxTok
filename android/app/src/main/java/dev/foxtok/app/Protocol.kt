package dev.foxtok.app

import android.content.Context
import dev.foxtok.engine.EnvelopeVerifier
import java.security.MessageDigest
import org.json.JSONObject

data class Core(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val sha256: String,
)

object Protocol {
    const val ENGINE_API = 2

    fun stateKey(context: Context, name: String, channel: String) =
        "$name:$ENGINE_API:${core(context).sha256.take(16)}:$channel"

    val ENGINE_VERSION
        get() = dev.foxtok.runtime.RuntimeVersion.VALUE

    fun core(context: Context): Core {
        val j = JSONObject(context.assets.open("core.json").bufferedReader().use { it.readText() })
        return Core(
            j.getString("packageName"),
            j.getLong("versionCode"),
            j.getString("versionName"),
            j.getString("sha256"),
        )
    }

    fun hash(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun hash(file: java.io.File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verify(
        context: Context,
        envelope: String,
        channel: String,
        expectedKind: String,
        previouslyAccepted: Boolean = false,
    ): JSONObject {
        require(envelope.toByteArray().size <= 131072) { "Пакет слишком большой" }
        val e = JSONObject(envelope)
        require(e.keys().asSequence().toSet() == setOf("keyId", "payload", "signature")) {
            "Некорректный конверт"
        }
        val keys =
            JSONObject(
                context.assets.open("trusted-keys.json").bufferedReader().use { it.readText() },
            )
        val trusted =
            keys.keys().asSequence().associateWith {
                keys
                    .getString(it)
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replace(Regex("\\s"), "")
            }
        val bytes =
            EnvelopeVerifier(trusted)
                .verify(e.getString("keyId"), e.getString("payload"), e.getString("signature"))
        val m = JSONObject(bytes.toString(Charsets.UTF_8))
        val now = System.currentTimeMillis() / 1000
        val core = core(context)
        val c = m.getJSONObject("core")
        require(m.getInt("schema") == 1 && m.getString("kind") == expectedKind) {
            "Неподдерживаемый пакет"
        }
        require(
            m.getLong("sequence") > 0 &&
                m.getString("id").matches(Regex("[a-z0-9][a-z0-9._-]{0,79}")),
        )
        require(m.getString("channel") == channel && channel in setOf("stable", "beta")) {
            "Другой канал"
        }
        require(
            dev.foxtok.engine.ReleaseValidity.valid(
                m.getLong("issuedAt"),
                m.getLong("expiresAt"),
                now,
                previouslyAccepted,
            ),
        ) {
            "Срок пакета истёк"
        }
        require(
            m.getInt("engineMin") > 0 &&
                m.getInt("engineMin") <= ENGINE_API &&
                m.getInt("engineMax") >= ENGINE_API,
        ) {
            "Несовместимый движок"
        }
        require(
            c.getString("packageName") == core.packageName &&
                c.getLong("versionCode") == core.versionCode &&
                c.getString("sha256") == core.sha256,
        ) {
            "Несовместимое ядро TikTok"
        }
        require(m.getString("notes").length <= 4000)
        if (expectedKind == "rules") {
            val rules = m.getJSONArray("rules")
            require(rules.length() <= 2)
            val seen = mutableSetOf<String>()
            for (i in 0 until rules.length()) {
                val rule = rules.getJSONObject(i)
                val id = rule.getString("id")
                require(
                    id in setOf("screen-awake", "immersive") &&
                        seen.add(id) &&
                        rule.get("enabled") is Boolean &&
                        rule.keys().asSequence().toSet() == setOf("id", "enabled"),
                ) {
                    "Неизвестное правило"
                }
            }
        } else {
            val a = m.getJSONObject("artifact")
            require(
                a.getString("name") == "foxtok-engine.apk" &&
                    a.getLong("size") in 1..64L * 1024 * 1024 &&
                    a.getString("sha256").matches(Regex("[a-f0-9]{64}")) &&
                    a.getString("certificateSha256").matches(Regex("[a-f0-9]{64}")),
            )
            require(m.getInt("engineVersion") > 0)
        }
        return m
    }

    /**
     * Only APK assets and app-private envelopes already accepted by the strict network verifier.
     */
    fun verifyStored(
        context: Context,
        envelope: String,
        channel: String,
        kind: String,
    ): JSONObject = verify(context, envelope, channel, kind, previouslyAccepted = true)
}

package dev.foxtok.app

import org.json.JSONArray
import org.json.JSONObject

/** A signed runtime APK can add presentation data to settings its code actually implements. */
object SettingsSchema {
    const val PATH = "assets/foxtok-settings.json"
    const val MAX_BYTES = 32768
    private val idPattern = Regex("[a-z0-9._-]{1,80}")
    private val common =
        setOf(
            "id",
            "group",
            "type",
            "choices",
            "min",
            "max",
            "step",
            "unit",
            "requires",
            "keywords",
        )

    fun read(input: java.io.InputStream): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= MAX_BYTES)
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    fun parse(text: String): Map<String, JSONObject> {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        val schema = JSONObject(text)
        require(
            schema.keys().asSequence().toSet() == setOf("version", "settings") &&
                schema.get("version") == 1,
        )
        val fields = schema.getJSONArray("settings")
        require(fields.length() <= 160)
        val entries = linkedMapOf<String, JSONObject>()
        for (index in 0 until fields.length()) {
            val field = fields.getJSONObject(index)
            val id = field.getString("id")
            require(id.matches(idPattern) && entries.put(id, field) == null)
            require(field.keys().asSequence().all { it in common })
            if (field.has("keywords")) keywords(field)
            field.opt("group")?.let { require(it is String && it.isNotBlank() && it.length <= 80) }
            when (field.optString("type")) {
                "",
                "toggle",
                "text",
                "number",
                "country",
                "operator" -> {
                    require(listOf("choices", "min", "max", "step", "unit").none(field::has))
                }
                "choice" -> choices(field)
                "slider" -> slider(field)
                else -> error("Unknown setting type")
            }
            field.opt("requires")?.let {
                require(it is JSONObject && it.keys().asSequence().toSet() == setOf("id", "value"))
                require(it.getString("id").matches(idPattern) && it.getString("id") != id)
                val value = it.get("value")
                require(value is Boolean || value is String && value.length <= 80 || value is Int)
            }
        }
        return entries
    }

    fun keywords(field: JSONObject): String {
        if (!field.has("keywords")) return ""
        val words = field.getJSONArray("keywords")
        require(words.length() <= 24)
        return (0 until words.length()).joinToString(" ") { index ->
            val word = words.get(index)
            require(word is String && word.isNotBlank() && word.length <= 64)
            word as String
        }
    }

    fun choices(field: JSONObject): List<Pair<String, String>> {
        val list = field.getJSONArray("choices")
        require(list.length() in 2..40)
        val ids = mutableSetOf<String>()
        return (0 until list.length()).map { i ->
            val row = list.getJSONObject(i)
            require(row.keys().asSequence().toSet() == setOf("value", "label"))
            val value = row.getString("value")
            val label = row.getString("label")
            require(
                value.matches(idPattern) &&
                    ids.add(value) &&
                    label.isNotBlank() &&
                    label.length <= 100,
            )
            value to label
        }
    }

    data class Range(val min: Int, val max: Int, val step: Int, val unit: String) {
        fun accepts(value: Long) = value in min.toLong()..max.toLong() && (value - min) % step == 0L
    }

    fun slider(field: JSONObject): Range {
        val min = field.get("min") as? Int ?: error("Invalid min")
        val max = field.get("max") as? Int ?: error("Invalid max")
        val step = field.get("step") as? Int ?: error("Invalid step")
        val unit = field.opt("unit") ?: ""
        require(unit is String && unit.length <= 16)
        require(min in -10000..10000 && max in min + 1..10000 && step > 0)
        require((max - min) % step == 0 && (max - min) / step in 1..200)
        return Range(min, max, step, unit)
    }

    fun apply(catalog: String, schema: Map<String, JSONObject>): String {
        require(catalog.length <= 65536)
        val rows = JSONArray(catalog)
        require(rows.length() <= 200)
        val fields =
            (0 until rows.length()).associateBy(
                { rows.getJSONObject(it).getString("id") },
                { rows.getJSONObject(it) },
            )
        require(fields.size == rows.length())
        // A schema may describe only a setting advertised by the loaded runtime.
        for ((id, patch) in schema) {
            val row = fields[id] ?: continue
            val original = row.getString("type")
            val replacement = patch.optString("type", original)
            require(
                replacement == original ||
                    replacement == "choice" && original == "text" ||
                    replacement == "slider" && original == "number",
            )
            if (replacement == "choice")
                require(choices(patch).any { it.first == row.get("default") })
            if (replacement == "slider")
                require(slider(patch).accepts((row.get("default") as Number).toLong()))
            val seen = mutableSetOf(id)
            var dependency = patch.optJSONObject("requires")
            while (dependency != null) {
                val required = dependency.getString("id")
                require(seen.add(required) && fields.containsKey(required))
                val actual = fields.getValue(required).get("default")
                val expected = dependency.get("value")
                require(
                    actual is Boolean && expected is Boolean ||
                        actual is String && expected is String ||
                        actual is Number && expected is Int,
                )
                dependency = schema[required]?.optJSONObject("requires")
            }
            patch.keys().forEach { key -> if (key != "id") row.put(key, patch.get(key)) }
        }
        return rows.toString().also { require(it.length <= 65536) }
    }
}

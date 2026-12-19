package dev.foxtok.app

import android.content.SharedPreferences
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import org.json.JSONArray
import org.json.JSONObject

/** Local validation before the endpoint ever reaches preferences or the runtime. */
internal fun validProxyAddress(address: String): Boolean {
    if (address.length !in 3..259) return false
    val host = address.substringBeforeLast(':', "")
    val port = address.substringAfterLast(':', "")
    if (host.length !in 1..253 || !port.matches(Regex("[1-9][0-9]{0,4}")) || port.toInt() > 65535)
        return false
    val labels = host.split('.')
    if (host.all { it in '0'..'9' || it == '.' })
        return labels.size == 4 && labels.all { it.matches(Regex("0|[1-9][0-9]{0,2}")) && it.toInt() <= 255 }
    val label = Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?")
    return labels.all(label::matches)
}

/** The verified executable supplies this catalog; adding compatible features needs no UI APK. */
data class RuntimeSetting(
    val id: String,
    val title: String,
    val detail: String,
    val group: String,
    val type: String,
    val fallback: Any,
    val supported: Boolean,
    val reason: String,
    val choices: List<Pair<String, String>>,
    val range: SettingsSchema.Range?,
    val requires: Pair<String, Any>?,
    val keywords: String,
)

fun runtimeCatalog(text: String): List<RuntimeSetting> = runCatching {
    require(text.length <= 65536)
    val array = JSONArray(text)
    require(array.length() <= 200)
    val ids = mutableSetOf<String>()
    (0 until array.length()).map { i ->
        val s = array.getJSONObject(i)
        val id = s.getString("id")
        require(id.matches(Regex("[a-z0-9._-]{1,80}")) && ids.add(id))
        RuntimeSetting(
            id,
            s.getString("title").take(160),
            s.getString("detail").take(1000),
            s.getString("group").take(80),
            s.getString("type"),
            s.get("default"),
            s.getBoolean("supported"),
            s.optString("reason").take(500),
            if (s.getString("type") == "choice") SettingsSchema.choices(s) else emptyList(),
            if (s.getString("type") == "slider") SettingsSchema.slider(s) else null,
            s.optJSONObject("requires")?.let { it.getString("id") to it.get("value") },
            SettingsSchema.keywords(s),
        )
    }
}
    .getOrDefault(emptyList())

fun LazyListScope.runtimeSettings(
    catalog: List<RuntimeSetting>,
    allSettings: List<RuntimeSetting>,
    prefs: SharedPreferences,
    storedValues: JSONObject,
    enabled: Boolean,
    showGroupNames: Boolean,
    changed: () -> Unit,
) {
    val byId = allSettings.associateBy { it.id }
    fun requirementsMet(setting: RuntimeSetting): Boolean {
        val visited = mutableSetOf(setting.id)
        var requirement = setting.requires
        while (requirement != null) {
            val (id, expected) = requirement
            val dependency = byId[id] ?: return false
            if (!visited.add(id) || !dependency.supported) return false
            val value = storedValues.opt(id) ?: dependency.fallback
            if (value is Number && expected is Number) {
                if (value.toLong() != expected.toLong()) return false
            } else if (value != expected) return false
            requirement = dependency.requires
        }
        return true
    }
    catalog
        .groupBy { it.group }
        .forEach { (group, rows) ->
            if (showGroupNames)
                item(key = "runtime-group:$group") { SectionLabel(group.uppercase()) }
            rows.forEach { s ->
                item(key = "runtime:${s.id}") {
                    val unmet = when {
                        s.id == "proxy-enabled" && !storedValues.optBoolean(s.id) &&
                            !validProxyAddress(storedValues.optString("proxy-address")) -> "Адрес прокси"
                        requirementsMet(s) -> null
                        else -> byId[s.requires?.first]?.title
                    }
                    RuntimeSettingRow(
                        s,
                        prefs,
                        storedValues,
                        enabled && unmet == null,
                        unmet,
                        changed,
                    )
                }
            }
        }
}

@Composable
private fun RuntimeSettingRow(
    s: RuntimeSetting,
    prefs: SharedPreferences,
    values: JSONObject,
    enabled: Boolean,
    unmet: String?,
    changed: () -> Unit,
) {
    var edit by remember { mutableStateOf(false) }
    val value = values.opt(s.id) ?: s.fallback
    val detail = if (unmet == null) s.detail else "Зависит от настройки «$unmet»"
    fun save(result: Any) {
        val latest = JSONObject(prefs.getString("features", "{}")!!).put(s.id, result)
        if (s.id == "proxy-address" && result == "") latest.put("proxy-enabled", false)
        check(
            prefs
                .edit()
                .putString("features", latest.toString())
                .putBoolean("restartRequired", true)
                .commit(),
        )
        changed()
    }
    if (!s.supported) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(s.title, style = MaterialTheme.typography.titleSmall)
            Text(
                s.reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else if (s.type == "toggle") {
        SettingToggle(s.title, detail, s.glyph(), value as? Boolean ?: false, enabled) {
            save(it)
        }
    } else if (s.type == "choice" || s.type == "slider") {
        val summary =
            if (s.type == "choice") s.choices.firstOrNull { it.first == value }?.second
            else if (value == 0) "Автоматически" else "$value ${s.range?.unit.orEmpty()}".trim()
        SettingAction(
            s.title,
            if (unmet == null) summary ?: detail else detail,
            Glyph.Settings,
            enabled,
        ) {
            edit = true
        }
    } else if (s.type in setOf("text", "number", "country", "operator")) {
        SettingAction(
            s.title,
            if (unmet != null || value.toString().isBlank() || value == 0) detail
            else value.toString().take(100),
            Glyph.Settings,
            enabled = enabled,
        ) {
            edit = true
        }
    } else {
        Text(
            "${s.title}: обновите FoxTok для этого типа настройки",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (edit) {
        if (s.type == "choice" || s.type == "slider") {
            StructuredSettingDialog(s, value, dismiss = { edit = false }) {
                save(it)
                edit = false
            }
            return
        }
        val currentValues = JSONObject(prefs.getString("features", "{}")!!)
        var input by remember(s.id) { mutableStateOf(value.toString()) }
        val numeric = s.type == "number"
        val error =
            when {
                input.length > 5000 -> "Не более 5000 символов"
                s.id == "proxy-address" && input.isNotBlank() && !validProxyAddress(input.trim()) ->
                    "Укажите сервер и порт от 1 до 65535 без протокола, логина или пароля."
                JSONObject(prefs.getString("features", "{}")!!).put(s.id, input).toString().length >
                    24000 -> "Общий размер фильтров превышает 24 000 символов"
                numeric &&
                    (input.toLongOrNull() == null ||
                        input.toLongOrNull()!! !in 0..1_000_000_000_000_000L) ->
                    "Введите целое число от 0 до 1 000 000 000 000 000"
                s.type == "country" &&
                    input.lowercase() !in
                        java.util.Locale.getISOCountries().map { it.lowercase() } ->
                    "Нужен двухбуквенный ISO-код страны"
                s.type == "operator" && !input.matches(Regex("[0-9]{5,6}")) ->
                    "MCC/MNC должен содержать 5 или 6 цифр"
                numeric &&
                    s.id.endsWith("-max") &&
                    input.toLongOrNull()!! in
                        1L until currentValues.optLong(s.id.removeSuffix("-max") + "-min", 0) ->
                    "Максимум должен быть не меньше минимума"
                numeric &&
                    s.id.endsWith("-min") &&
                    currentValues.optLong(s.id.removeSuffix("-min") + "-max", 0) > 0 &&
                    input.toLongOrNull()!! >
                        currentValues.optLong(s.id.removeSuffix("-min") + "-max", 0) ->
                    "Минимум должен быть не больше максимума"
                else -> null
            }
        AlertDialog(
            onDismissRequest = { edit = false },
            title = { Text(s.title) },
            text = {
                Column(
                    Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(s.detail, style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = { Text("Значение") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = numeric || s.type in setOf("country", "operator") || s.id == "proxy-address",
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType =
                                    if (numeric || s.type == "operator") KeyboardType.Number
                                    else if (s.id == "proxy-address") KeyboardType.Uri
                                    else KeyboardType.Text,
                            ),
                        isError = error != null,
                        supportingText = { if (error != null) Text(error) },
                    )
                    if (s.type == "country")
                        Text(
                            runCatching {
                                    java.util
                                        .Locale("", input.uppercase())
                                        .getDisplayCountry(java.util.Locale("ru"))
                                }
                                .getOrDefault(""),
                        )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = error == null,
                    onClick = {
                        save(if (numeric) input.toLong() else input.trim())
                        edit = false
                    },
                ) {
                    Text("Сохранить")
                }
            },
            dismissButton = { TextButton(onClick = { edit = false }) { Text("Отмена") } },
        )
    }
}

/** Long signed lists can contain up to 40 entries. Keep a scroll cue visible at rest. */
private fun Modifier.choiceScrollIndicator(state: ScrollState, color: Color) = drawWithContent {
    drawContent()
    val overflow = state.maxValue
    if (overflow <= 0 || overflow == Int.MAX_VALUE || size.height <= 0f) return@drawWithContent
    val thickness = 3.dp.toPx()
    val thumb = (size.height * size.height / (size.height + overflow))
        .coerceAtLeast(24.dp.toPx()).coerceAtMost(size.height)
    val x = if (layoutDirection == LayoutDirection.Rtl) 0f else size.width - thickness
    val y = (size.height - thumb) * state.value / overflow
    val radius = CornerRadius(thickness / 2)
    drawRoundRect(color.copy(alpha = .15f), Offset(x, 0f), Size(thickness, size.height), radius)
    drawRoundRect(color.copy(alpha = .8f), Offset(x, y), Size(thickness, thumb), radius)
}

@Composable
private fun StructuredSettingDialog(
    s: RuntimeSetting,
    current: Any,
    dismiss: () -> Unit,
    save: (Any) -> Unit,
) {
    var value by remember { mutableStateOf(current) }
    val range = s.range
    val valid =
        if (range != null) value is Number && range.accepts((value as Number).toLong())
        else s.choices.any { it.first == value }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(s.title) },
        text = {
            val scroll = rememberScrollState()
            Column(
                Modifier.heightIn(max = 520.dp)
                    .choiceScrollIndicator(scroll, MaterialTheme.colorScheme.primary)
                    .verticalScroll(scroll)
                    .padding(end = 8.dp),
            ) {
                Text(s.detail, style = MaterialTheme.typography.bodyMedium)
                if (range != null) {
                    val selected =
                        if (valid) (value as Number).toFloat() else (s.fallback as Number).toFloat()
                    Slider(
                        value = selected,
                        onValueChange = {
                            value =
                                range.min +
                                    kotlin.math.round((it - range.min) / range.step).toInt() *
                                        range.step
                        },
                        valueRange = range.min.toFloat()..range.max.toFloat(),
                        steps = (range.max - range.min) / range.step - 1,
                    )
                    Text("${selected.toInt()} ${range.unit}".trim())
                } else {
                    s.choices.forEach { (key, label) ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(value == key, role = Role.RadioButton) { value = key }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RadioButton(selected = value == key, onClick = null)
                            Text(label)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { save(value) }, enabled = valid) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Отмена") } },
    )
}

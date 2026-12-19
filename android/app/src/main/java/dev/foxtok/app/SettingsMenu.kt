package dev.foxtok.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import java.util.Locale

internal data class SettingsCategory(
    val name: String,
    val description: String,
    val glyph: Glyph,
)

private val builtInCategories =
    listOf(
        SettingsCategory("Лента", "Реклама, LIVE, истории и типы публикаций", Glyph.Home),
        SettingsCategory(
            "Фильтры ленты",
            "Слова, авторы, язык, длительность и популярность",
            Glyph.Search,
        ),
        SettingsCategory("Регион", "Страна SIM, оператор и MCC/MNC", Glyph.Settings),
        SettingsCategory("Просмотр", "Активность модуля, экран и полноэкранный режим", Glyph.Phone),
        SettingsCategory(
            "Приватность",
            "Контакты, буфер обмена, список приложений и статистика",
            Glyph.Shield,
        ),
        SettingsCategory("Оформление", "Темы Eclipse, Monet и AMOLED", Glyph.Sun),
        SettingsCategory("Обновления FoxTok", "Канал Stable или Beta", Glyph.Download),
    )

private val categoryNames = builtInCategories.map { it.name }.toSet()
private val runtimeCategories =
    listOf(
        SettingsCategory("Плеер", "Качество, скорость и перемотка", Glyph.Player),
        SettingsCategory("Сведения о видео", "Дата, регион автора и точные счётчики", Glyph.Info),
        SettingsCategory("Комментарии", "Высота панели, поиск и фильтры", Glyph.Comment),
        SettingsCategory("Загрузки", "Видео, фото, звук, обложки и папки", Glyph.Download),
        SettingsCategory("Навигация", "Верхние вкладки и кнопки нижней панели", Glyph.Home),
        SettingsCategory("Прокси", "HTTP и SOCKS5 без авторизации", Glyph.Shield),
        SettingsCategory("Экран TikTok", "Частота обновления дисплея", Glyph.Phone),
        SettingsCategory("Ссылки", "Внешний браузер и очистка ссылок", Glyph.Arrow),
    ).associateBy { it.name }

internal fun settingsCategories(catalog: List<RuntimeSetting>): List<SettingsCategory> {
    val groups = catalog.groupBy { it.group }
    val categories = builtInCategories.toMutableList()
    for ((name, rows) in groups) {
        if (name in categoryNames) continue
        val category = runtimeCategories[name] ?: SettingsCategory(
            name,
            rows.filter { it.supported }.take(2).joinToString(" · ") { it.title },
            Glyph.Settings,
        )
        if (name == "Плеер") {
            val description = if (rows.any { it.id == "player-speed" && it.supported })
                category.description else "Качество видео, кодек и битрейт"
            categories.add(1, category.copy(description = description))
        } else categories.add(category)
    }
    val order = listOf("Лента", "Плеер", "Сведения о видео", "Фильтры ленты", "Комментарии", "Загрузки", "Навигация",
        "Регион", "Прокси", "Просмотр", "Экран TikTok", "Приватность", "Ссылки", "Оформление")
    return categories.sortedBy { category ->
        when (category.name) {
            "Обновления FoxTok" -> Int.MAX_VALUE
            else -> order.indexOf(category.name).takeIf { it >= 0 } ?: order.size
        }
    }
}

private val searchAliases =
    mapOf(
        "feed-ads" to "реклама убрать блокировка баннер sponsored ads adblock",
        "feed-live" to "эфиры стрим трансляция stream live",
        "feed-stories" to "сторис stories story",
        "feed-photos" to "фото карусель photo slideshow",
        "feed-ai" to "нейросеть искусственный интеллект аигс ai aigc",
        "feed-words" to "ключевые слова описание теги caption keywords",
        "feed-authors" to "блок авторов блогер пользователь аккаунт автор creators",
        "feed-sounds" to "музыка трек звук audio sound music",
        "feed-languages" to "английский русский язык language",
        "feed-regions" to "страна регион видео рф россия country region",
        "privacy-clipboard" to "вставка скопировать clipboard paste",
        "privacy-contacts" to "телефонная книга адресная список номеров contacts",
        "privacy-apps" to "установленные программы пакеты packages apps",
        "privacy-applog" to "трекеры отслеживание telemetry tracking",
        "sim-enabled" to "сим регион страна сменить россия рф location sim",
        "sim-country" to "сим код страны country sim",
        "sim-operator" to "сим сеть код оператора carrier mcc mnc",
        "sim-carrier" to "сим сеть оператор carrier",
    )

internal fun settingsMatch(query: String, vararg terms: String): Boolean {
    fun normalize(value: String) = value.lowercase(Locale.ROOT).replace('ё', 'е')
    val words = normalize(query).split(Regex("[\\s/‐–—-]+")).filter(String::isNotBlank)
    val haystack = normalize(terms.joinToString(" "))
    return words.all { it in haystack }
}

internal fun RuntimeSetting.matches(query: String): Boolean =
    settingsMatch(query, title, detail, group, id, keywords, searchAliases[id].orEmpty(),
        choices.joinToString(" ") { it.second }, range?.unit.orEmpty())

internal fun RuntimeSetting.glyph(): Glyph =
    runtimeCategories[group]?.glyph ?: builtInCategories.firstOrNull { it.name == group }?.glyph ?: Glyph.Settings

@Composable
internal fun SettingsSearch(
    query: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text("Поиск по настройкам", maxLines = 1) },
        leadingIcon = { Symbol(Glyph.Search) },
        trailingIcon =
            if (query.isNotEmpty()) {
                {
                    TextButton(
                        onClick = {
                            onChange("")
                            focus.clearFocus()
                        },
                    ) {
                        Text("Сбросить")
                    }
                }
            } else null,
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

@Composable
internal fun SettingsCategoryRow(category: SettingsCategory, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Symbol(category.glyph, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(category.name, style = MaterialTheme.typography.titleMedium)
                if (category.description.isNotEmpty()) {
                    Text(
                        category.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Symbol(Glyph.Arrow)
        }
    }
}

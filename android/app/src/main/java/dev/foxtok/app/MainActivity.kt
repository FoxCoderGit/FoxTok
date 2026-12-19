@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.foxtok.app

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.foxtok.bootstrap.EmbeddedEnvironment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(EmbeddedEnvironment.wrap(newBase))
    }

    override fun setTheme(resId: Int) {
        super.setTheme(R.style.Theme_FoxTok)
    }

    override fun getResources() = baseContext?.resources ?: super.getResources()

    override fun getAssets() = resources.assets

    private val prefs by lazy { getSharedPreferences("foxtok", 0) }
    private var revision by mutableIntStateOf(0)
    // A cold TikTok startup may report its verified runtime after settings
    // already resumed. The provider commits hostSeen with the full snapshot.
    private val hostListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "hostSeen" || key == "restartRequired") revision++
        }

    override fun onResume() {
        super.onResume()
        prefs.registerOnSharedPreferenceChangeListener(hostListener)
        revision++
        UsageReporter.setForeground(this, true)
    }

    override fun onPause() {
        prefs.unregisterOnSharedPreferenceChangeListener(hostListener)
        UsageReporter.setForeground(this, false)
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Compiled out of production releases. Exercise the actual native browser container on QA.
        if (
            BuildConfig.EMULATOR_QA &&
                android.os.Build.HARDWARE in setOf("ranchu", "goldfish") &&
                intent.getBooleanExtra("foxtokQaBrowserProbe", false)
        ) {
            startActivity(
                android.content
                    .Intent()
                    .setClassName(
                        "com.zhiliaoapp.musically",
                        "com.ss.android.ugc.aweme.crossplatform.activity.CrossPlatformActivity",
                    )
                    .putExtra("url", "https://example.org/"),
            )
            finish()
            return
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val scheduler = getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(0x465458) == null)
            scheduler.schedule(
                JobInfo.Builder(0x465458, ComponentName(this, UpdateJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(12 * 60 * 60 * 1000L)
                    .setPersisted(true)
                    .build(),
            )
        setContent { FoxTok() }
    }

    @Composable
    private fun FoxTok() {
        var theme by remember { mutableStateOf(prefs.getString("theme", "eclipse")!!) }
        val colors =
            when (theme) {
                "monet" ->
                    if (android.os.Build.VERSION.SDK_INT >= 31) dynamicDarkColorScheme(this)
                    else Eclipse
                "amoled" ->
                    Eclipse.copy(
                        background = Color.Black,
                        surface = Color(0xFF0A0A0A),
                        surfaceVariant = Color(0xFF191919),
                    )
                else -> Eclipse
            }
        MaterialTheme(
            colorScheme = colors,
            shapes =
                Shapes(
                    small = RoundedCornerShape(12.dp),
                    medium = RoundedCornerShape(20.dp),
                    large = RoundedCornerShape(28.dp),
                ),
        ) {
            val scope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            fun notify(text: String) {
                scope.launch {
                    snack.currentSnackbarData?.dismiss()
                    snack.showSnackbar(text)
                }
            }
            var page by remember { mutableIntStateOf(0) }
            var query by rememberSaveable { mutableStateOf("") }
            var category by rememberSaveable { mutableStateOf<String?>(null) }
            val focus = LocalFocusManager.current
            fun settingsHome() {
                focus.clearFocus()
                query = ""
                category = null
            }
            BackHandler(page == 1 && (category != null || query.isNotBlank())) {
                if (query.isNotBlank()) query = "" else settingsHome()
            }
            var busy by remember { mutableStateOf(false) }
            var checkingUpdates by remember { mutableStateOf(false) }
            var awaitingLaunch by rememberSaveable { mutableStateOf(false) }
            var message by remember {
                mutableStateOf(prefs.getString("updateMessage", "Правила ещё не загружены")!!)
            }
            var consentDialog by remember {
                mutableStateOf(
                    !prefs.getBoolean("analyticsChoiceMade", prefs.contains("analytics")),
                )
            }
            var channelDialog by remember { mutableStateOf(false) }
            var enabled by remember(revision) { mutableStateOf(prefs.getBoolean("enabled", true)) }
            var awake by
                remember(revision) { mutableStateOf(prefs.getBoolean("screen-awake", false)) }
            var immersive by
                remember(revision) { mutableStateOf(prefs.getBoolean("immersive", false)) }
            var analytics by
                remember(revision) { mutableStateOf(prefs.getBoolean("analytics", false)) }
            val core = remember { Protocol.core(this) }
            val tick = revision
            val hostSeen = prefs.getLong("hostSeen", 0)
            val running = prefs.getInt("hostEngine", Protocol.ENGINE_VERSION)
            val status = prefs.getString("hostStatus", "disabled")!!
            val unavailable = hostSeen > 0 && !prefs.getBoolean(
                "hostRuntimeLoaded",
                status != "rollback" || prefs.getString("featureCatalog", "[]") != "[]",
            )
            val confirmed = !unavailable && prefs.getBoolean("hostConfirmed", false)
            val recoveryHint = "Движок не загружен. Проверьте обновления FoxTok."
            LaunchedEffect(revision, awaitingLaunch) {
                if (awaitingLaunch && !prefs.getBoolean("restartRequired", false)) {
                    message = when {
                        unavailable -> recoveryHint
                        status == "rollback" -> "Выполнен откат. Активен движок $running"
                        confirmed -> "Движок $running запущен"
                        else -> "Проверяем запуск движка $running"
                    }
                    if (unavailable || status == "rollback" || confirmed) {
                        awaitingLaunch = false
                        prefs.edit().putString("updateMessage", message).apply()
                    }
                }
            }
            val catalog =
                remember(revision) { runtimeCatalog(prefs.getString("featureCatalog", "[]")!!) }
            fun openTikTok() {
                if (busy) return
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            dev.foxtok.bootstrap.CoreVerifier.ensure(this@MainActivity)
                        }
                        EmbeddedEnvironment.openTikTok(this@MainActivity)
                    } catch (e: Exception) {
                        notify(e.message ?: "Не удалось проверить ядро")
                    } finally {
                        busy = false
                    }
                }
            }
            fun check(manual: Boolean = true) {
                if (busy || checkingUpdates) return
                checkingUpdates = true
                scope.launch {
                    try {
                        message =
                            withContext(Dispatchers.IO) {
                                UpdateClient(this@MainActivity).checkUpdates()
                            }
                        if (manual) notify(message)
                    } catch (e: Exception) {
                        message = "Не удалось проверить обновления"
                        if (manual) notify(message)
                    } finally {
                        checkingUpdates = false
                        revision++
                    }
                }
            }
            LaunchedEffect(Unit) { check(manual = false) }
            Scaffold(
                containerColor = colors.background,
                snackbarHost = { SnackbarHost(snack) },
                topBar = {
                    CenterAlignedTopAppBar(
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_fox),
                                    null,
                                    Modifier.size(29.dp),
                                    tint = Color.Unspecified,
                                )
                                Text("FoxTok", fontWeight = FontWeight.SemiBold, fontSize = 21.sp)
                            }
                        },
                        colors =
                            TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
                    )
                },
                bottomBar = {
                    NavigationBar(containerColor = colors.surface, tonalElevation = 0.dp) {
                        listOf(
                                "Обзор" to Glyph.Home,
                                "Настройки" to Glyph.Settings,
                                "Обновления" to Glyph.Download,
                            )
                            .forEachIndexed { i, (title, g) ->
                                NavigationBarItem(
                                    selected = page == i,
                                    onClick = {
                                        if (page == 1 && i == 1) settingsHome()
                                        page = i
                                    },
                                    icon = {
                                        Symbol(
                                            g,
                                            tint =
                                                if (page == i) colors.primary
                                                else colors.onSurfaceVariant,
                                        )
                                    },
                                    label = { Text(title, fontSize = 11.sp) },
                                )
                            }
                    }
                },
            ) { padding ->
                AnimatedContent(
                    targetState = page,
                    label = "navigation",
                    modifier = Modifier.padding(padding),
                ) { selected ->
                    val listState = rememberLazyListState()
                    val searching = selected == 1 && query.isNotBlank()
                    val settingsCategory = category.takeIf { !searching }
                    LaunchedEffect(searching, settingsCategory) {
                        if (selected == 1) listState.scrollToItem(0)
                    }
                    Column(Modifier.fillMaxSize()) {
                        if (selected == 1)
                            SettingsSearch(
                                query,
                                { query = it },
                                Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                            )
                        LazyColumn(
                            state = listState,
                            contentPadding =
                                PaddingValues(
                                    start = 24.dp,
                                    end = 24.dp,
                                    top = 12.dp,
                                    bottom = 28.dp,
                                ),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            if (selected != 1)
                                item {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            if (selected == 0) "Личный режим" else "Обновления",
                                            style = MaterialTheme.typography.headlineMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            when (selected) {
                                                0 -> "Больше контроля. Меньше лишнего."
                                                else -> "Небольшие пакеты. Проверенная подпись."
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                }
                            if (selected == 0) {
                                item {
                                    Surface(
                                        color = colors.primaryContainer,
                                        shape = RoundedCornerShape(24.dp),
                                    ) {
                                        Column(
                                            Modifier.padding(22.dp),
                                            verticalArrangement = Arrangement.spacedBy(14.dp),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Symbol(
                                                    Glyph.Shield,
                                                    tint = colors.onPrimaryContainer,
                                                )
                                                Text(
                                                    when {
                                                        !enabled -> "Изменения выключены"
                                                        hostSeen == 0L -> "Готов к запуску"
                                                        unavailable -> "Движок неактивен"
                                                        status == "disabled" -> "Проверка TikTok"
                                                        else -> "Модуль подключён"
                                                    },
                                                    color = colors.onPrimaryContainer,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                            Text(
                                                if (unavailable) recoveryHint
                                                else if (hostSeen > 0)
                                                    "${if(status=="rollback")"Сработала защита: выполнен откат." else "Настройки применятся при возврате в TikTok."}"
                                                else
                                                    "Всё уже встроено. Откройте TikTok для первой проверки модуля.",
                                                color = colors.onPrimaryContainer,
                                                style = MaterialTheme.typography.bodyMedium,
                                            )
                                            Button(
                                                enabled = !busy,
                                                onClick = {
                                                    openTikTok()
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Text(
                                                    if (hostSeen > 0) "Открыть TikTok"
                                                    else "Открыть TikTok",
                                                )
                                                Spacer(Modifier.width(10.dp))
                                                Symbol(Glyph.Arrow, tint = colors.onPrimary)
                                            }
                                        }
                                    }
                                }
                                item {
                                    SectionLabel("БЫСТРЫЕ НАСТРОЙКИ")
                                    Spacer(Modifier.height(10.dp))
                                    SettingToggle(
                                        "Модуль FoxTok",
                                        "Общий переключатель изменений",
                                        Glyph.Shield,
                                        enabled,
                                    ) {
                                        enabled = it
                                        prefs.edit().putBoolean("enabled", it).apply()
                                    }
                                    HorizontalDivider(color = colors.outlineVariant)
                                    SettingToggle(
                                        "Не гасить экран",
                                        "Только пока TikTok открыт",
                                        Glyph.Sun,
                                        awake,
                                        enabled,
                                    ) {
                                        awake = it
                                        prefs.edit().putBoolean("screen-awake", it).apply()
                                    }
                                }
                                item {
                                    SectionLabel("ВНЕШНИЙ ВИД")
                                    Spacer(Modifier.height(12.dp))
                                    ThemeSelector(theme) {
                                        theme = it
                                        prefs.edit().putString("theme", it).apply()
                                    }
                                }
                                item {
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Symbol(Glyph.Shield, tint = colors.primary)
                                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                            Text(
                                                "Контроль остаётся у вас",
                                                style = MaterialTheme.typography.titleSmall,
                                            )
                                            Text(
                                                if (analytics)
                                                    "Статистика разрешена вами. Выключить и удалить данные можно в настройках."
                                                else
                                                    "Статистика отправляется только после вашего согласия. Обновления работают без неё.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            } else if (selected == 1) {
                                if (!searching && settingsCategory == null) {
                                    item {
                                        Text(
                                            "Разделы настроек",
                                            style = MaterialTheme.typography.titleLarge,
                                        )
                                    }
                                    settingsCategories(catalog).forEach { entry ->
                                        item(key = "category:${entry.name}") {
                                            SettingsCategoryRow(entry) {
                                                focus.clearFocus()
                                                category = entry.name
                                            }
                                        }
                                    }
                                } else {
                                    if (!searching)
                                        item {
                                            Column {
                                                TextButton(onClick = { settingsHome() }) {
                                                    Text("Все разделы")
                                                }
                                                Text(
                                                    settingsCategory.orEmpty(),
                                                    style = MaterialTheme.typography.headlineSmall,
                                                )
                                            }
                                        }
                                    fun matches(group: String, vararg terms: String) =
                                        if (searching) settingsMatch(query, group, *terms)
                                        else settingsCategory == group
                                    val moduleMatch =
                                        matches(
                                            "Просмотр",
                                            "Модуль FoxTok",
                                            "Изменения внутри TikTok",
                                            "включить выключить все твики",
                                        )
                                    val awakeMatch =
                                        matches(
                                            "Просмотр",
                                            "Не гасить экран",
                                            "Сохранять экран включённым при просмотре",
                                            "яркость сон таймаут keep awake",
                                        )
                                    val immersiveMatch =
                                        matches(
                                            "Просмотр",
                                            "Полноэкранный просмотр",
                                            "Панели возвращаются жестом от края",
                                            "системные панели",
                                            "fullscreen immersive",
                                        )
                                    val themeMatch =
                                        matches(
                                            "Оформление",
                                            "Тема",
                                            "Цвет тёмный",
                                            "Monet",
                                            "AMOLED",
                                            "Eclipse",
                                        )
                                    val channelMatch =
                                        matches(
                                            "Обновления FoxTok",
                                            "Канал обновлений",
                                            "Stable Beta бета",
                                        )
                                    val privacyMatch =
                                        matches(
                                            "Приватность",
                                            "Добровольная аналитика",
                                            "статистика телеметрия согласие удалить данные онлайн analytics",
                                        )
                                    val results = catalog.filter {
                                        if (searching) it.matches(query)
                                        else it.group == settingsCategory
                                    }
                                    val resultCount =
                                        results.size +
                                            listOf(
                                                    moduleMatch,
                                                    awakeMatch,
                                                    immersiveMatch,
                                                    themeMatch,
                                                    channelMatch,
                                                    privacyMatch,
                                                )
                                                .count { it }
                                    if (searching && resultCount > 0)
                                        item {
                                            Text(
                                                "Найдено настроек: $resultCount",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = colors.onSurfaceVariant,
                                            )
                                        }
                                    if (moduleMatch || awakeMatch || immersiveMatch)
                                        item {
                                            if (searching) SectionLabel("ПРОСМОТР")
                                            if (moduleMatch)
                                                SettingToggle(
                                                    "Модуль FoxTok",
                                                    "Изменения внутри TikTok",
                                                    Glyph.Shield,
                                                    enabled,
                                                ) {
                                                    enabled = it
                                                    prefs.edit().putBoolean("enabled", it).apply()
                                                }
                                            if (awakeMatch)
                                                SettingToggle(
                                                    "Не гасить экран",
                                                    "Сохранять экран включённым при просмотре",
                                                    Glyph.Sun,
                                                    awake,
                                                    enabled,
                                                ) {
                                                    awake = it
                                                    prefs
                                                        .edit()
                                                        .putBoolean("screen-awake", it)
                                                        .apply()
                                                }
                                            if (immersiveMatch)
                                                SettingToggle(
                                                    "Полноэкранный просмотр",
                                                    "Панели возвращаются жестом от края",
                                                    Glyph.Phone,
                                                    immersive,
                                                    enabled,
                                                ) {
                                                    immersive = it
                                                    prefs.edit().putBoolean("immersive", it).apply()
                                                }
                                        }
                                    if (themeMatch)
                                        item {
                                            if (searching) SectionLabel("ОФОРМЛЕНИЕ")
                                            ThemeSelector(theme) {
                                                theme = it
                                                prefs.edit().putString("theme", it).apply()
                                            }
                                        }
                                    if (channelMatch)
                                        item {
                                            if (searching) SectionLabel("ОБНОВЛЕНИЯ FOXTok")
                                            SettingAction(
                                                "Канал обновлений",
                                                prefs
                                                    .getString("channel", "stable")!!
                                                    .replaceFirstChar {
                                                        it.uppercase()
                                                    },
                                                Glyph.Download,
                                            ) {
                                                channelDialog = true
                                            }
                                        }
                                    if (privacyMatch)
                                        item {
                                            if (searching) SectionLabel("СТАТИСТИКА FOXTok")
                                            SettingToggle(
                                                "Добровольная аналитика",
                                                if (
                                                    analytics &&
                                                        prefs.getInt("consentVersion", 1) < 2
                                                )
                                                    "Версии и состояние модуля. Базовое согласие."
                                                else
                                                    "Версии, онлайн и время использования. Без истории просмотров.",
                                                Glyph.Shield,
                                                analytics,
                                                !busy,
                                            ) {
                                                if (it) consentDialog = true
                                                else {
                                                    analytics = false
                                                    busy = true
                                                    scope.launch {
                                                        try {
                                                            withContext(Dispatchers.IO) {
                                                                UpdateClient(this@MainActivity)
                                                                    .setConsent(false)
                                                            }
                                                            notify("Данные удалены с сервера")
                                                        } catch (_: Exception) {
                                                            notify(
                                                                "Сбор выключен. Удаление повторится при подключении.",
                                                            )
                                                        } finally {
                                                            busy = false
                                                            revision++
                                                        }
                                                    }
                                                }
                                            }
                                            if (prefs.getBoolean("erasePending", false))
                                                Text(
                                                    "Удаление ожидает подключения к серверу",
                                                    color = colors.error,
                                                    style = MaterialTheme.typography.bodySmall,
                                                )
                                            if (analytics && prefs.getInt("consentVersion", 1) < 2)
                                                SettingAction(
                                                    "Расширить статистику",
                                                    "Онлайн и время использования — с отдельного согласия",
                                                    Glyph.Shield,
                                                ) {
                                                    consentDialog = true
                                                }
                                        }
                                    if (resultCount == 0 && searching)
                                        item {
                                            Column(
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Text(
                                                    "Ничего не найдено",
                                                    style = MaterialTheme.typography.titleMedium,
                                                )
                                                Text(
                                                    "Попробуйте «реклама», «SIM» или «буфер обмена».",
                                                    color = colors.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    runtimeSettings(
                                        results,
                                        catalog,
                                        prefs,
                                        org.json.JSONObject(prefs.getString("features", "{}")!!),
                                        enabled,
                                        showGroupNames = searching,
                                    ) {
                                        revision++
                                    }
                                    if (resultCount == 0 && !searching)
                                        item {
                                            if (catalog.isEmpty()) {
                                                Text(
                                                    "Откройте TikTok, чтобы проверить совместимость и загрузить настройки раздела.",
                                                    color = colors.onSurfaceVariant,
                                                )
                                                TextButton(
                                                    enabled = !busy,
                                                    onClick = { openTikTok() },
                                                ) {
                                                    Text("Открыть TikTok")
                                                }
                                            } else {
                                                Text(
                                                    "У текущего движка нет настроек для этого раздела.",
                                                    color = colors.onSurfaceVariant,
                                                )
                                            }
                                        }
                                }
                                if (hostSeen > 0 && prefs.getBoolean("restartRequired", false))
                                    item(key = "apply-settings") {
                                        OutlinedButton(
                                            onClick = { openTikTok() },
                                            enabled = !busy,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text("Перезапустить TikTok для применения")
                                        }
                                    }
                            } else {
                                item {
                                    Surface(
                                        color = colors.surface,
                                        shape = RoundedCornerShape(20.dp),
                                    ) {
                                        Column(
                                            Modifier.padding(20.dp),
                                            verticalArrangement = Arrangement.spacedBy(16.dp),
                                        ) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Symbol(Glyph.Download, tint = colors.primary)
                                                Column {
                                                    Text(
                                                        "Правила FoxTok",
                                                        style =
                                                            MaterialTheme.typography.titleMedium,
                                                    )
                                                    Text(
                                                        prefs.getString(
                                                            "availableRules:${prefs.getString("channel","stable")}",
                                                            null,
                                                        ) ?: "Пакет не установлен",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = colors.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                            Text(
                                                message,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = colors.onSurfaceVariant,
                                            )
                                            if (checkingUpdates || busy)
                                                LinearProgressIndicator(
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                            OutlinedButton(
                                                onClick = { check() },
                                                enabled = !busy && !checkingUpdates,
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Text(
                                                    if (checkingUpdates) "Проверяем…"
                                                    else "Проверить обновления",
                                                )
                                            }
                                            val last = prefs.getLong("lastCheck", 0)
                                            if (last > 0)
                                                Text(
                                                    "Проверено " +
                                                        SimpleDateFormat(
                                                                "d MMM, HH:mm",
                                                                Locale.getDefault(),
                                                            )
                                                            .format(Date(last)),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.onSurfaceVariant,
                                                )
                                        }
                                    }
                                }
                                if (
                                    prefs.getBoolean(
                                        "engineAvailable:${prefs.getString("channel","stable")}",
                                        false,
                                    )
                                )
                                    item {
                                        Button(
                                            onClick = {
                                                busy = true
                                                scope.launch {
                                                    try {
                                                        message =
                                                            withContext(Dispatchers.IO) {
                                                                UpdateClient(this@MainActivity)
                                                                    .stageEngine()
                                                                    .also {
                                                                        dev.foxtok.bootstrap
                                                                            .CoreVerifier
                                                                            .ensure(
                                                                                this@MainActivity,
                                                                            )
                                                                    }
                                                            }
                                                        awaitingLaunch = true
                                                        EmbeddedEnvironment.openTikTok(
                                                            this@MainActivity,
                                                        )
                                                    } catch (e: Exception) {
                                                        android.util.Log.w(
                                                            "FoxTok",
                                                            "Engine staging failed",
                                                            e,
                                                        )
                                                        message =
                                                            if (e is java.io.IOException)
                                                                "Не удалось загрузить движок. Проверьте подключение и повторите."
                                                            else
                                                                "Обновление движка не прошло проверку. Текущая версия сохранена."
                                                        notify(message)
                                                    } finally {
                                                        busy = false
                                                        revision++
                                                    }
                                                }
                                            },
                                            enabled = !busy && !checkingUpdates,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text("Применить обновление движка")
                                        }
                                    }
                                item {
                                    SectionLabel("КОМПОНЕНТЫ")
                                    Spacer(Modifier.height(12.dp))
                                    InfoLine(
                                        "Движок",
                                        if (unavailable) "Не загружен"
                                        else "$running · API ${Protocol.ENGINE_API}",
                                    )
                                    InfoLine("Ядро TikTok", core.versionName)
                                    InfoLine("FoxTok", BuildConfig.VERSION_NAME)
                                    OutlinedButton(
                                        enabled = !busy && hostSeen > 0 && !unavailable,
                                        onClick = {
                                            busy = true
                                            scope.launch {
                                                try {
                                                    val result =
                                                        withContext(Dispatchers.IO) {
                                                            contentResolver
                                                                .call(
                                                                    android.net.Uri.parse(
                                                                        "content://${EmbeddedEnvironment.AUTHORITY}",
                                                                    ),
                                                                    "diagnose",
                                                                    null,
                                                                    null,
                                                                )!!
                                                                .getString("result")!!
                                                        }
                                                    val rows = org.json.JSONArray(result)
                                                    val passed =
                                                        (0 until rows.length()).count {
                                                            rows
                                                                .getJSONObject(it)
                                                                .getBoolean("passed")
                                                        }
                                                    notify(
                                                        "Локальная проверка: $passed из ${rows.length()}",
                                                    )
                                                } catch (e: Exception) {
                                                    notify(
                                                        e.message
                                                            ?: "Откройте TikTok и повторите проверку",
                                                    )
                                                } finally {
                                                    busy = false
                                                    revision++
                                                }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text("Проверить патчи")
                                    }
                                    Text(
                                        if (unavailable) recoveryHint
                                        else "Проверка клиентских моделей и ограничений доступа. Серверные функции не проверяются.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                    )
                                    val localChecks =
                                        org.json.JSONArray(
                                            if (unavailable) "[]" else prefs.getString("localDiagnostics", "[]"),
                                        )
                                    val diagnosticsAt = prefs.getLong("diagnosticsAt", 0)
                                    if (!unavailable && diagnosticsAt > 0)
                                        Text(
                                            "Локальная проверка · " +
                                                SimpleDateFormat(
                                                        "d MMM, HH:mm:ss",
                                                        Locale.getDefault(),
                                                    )
                                                    .format(Date(diagnosticsAt)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant,
                                        )
                                    for (i in 0 until localChecks.length()) {
                                        val row = localChecks.getJSONObject(i)
                                        InfoLine(
                                            row.getString("code"),
                                            if (row.getBoolean("passed")) "Проверено"
                                            else "Не пройдено",
                                        )
                                    }
                                    InfoLine(
                                        "Проверка запуска",
                                        if (hostSeen == 0L) "Ожидание"
                                        else if (unavailable) "Не пройдена"
                                        else if (confirmed)
                                            "Подтверждена"
                                        else "Выполняется",
                                    )
                                    InfoLine("Канал", prefs.getString("channel", "stable")!!)
                                    InfoLine(
                                        "Активные правила",
                                        prefs.getString("hostActive", "")!!.ifBlank {
                                            "Нет подтверждения"
                                        },
                                    )
                                    InfoLine(
                                        "Состояние",
                                        if (hostSeen == 0L) "Модуль ещё не запускался"
                                        else if (unavailable) "Без движка"
                                        else if (status == "rollback") "Выполнен откат"
                                        else if (status == "disabled") "Выключен" else "Работает",
                                    )
                                }
                                item {
                                    Surface(
                                        color = colors.surface,
                                        shape = RoundedCornerShape(20.dp),
                                    ) {
                                        Column(
                                            Modifier.padding(20.dp),
                                            verticalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Text(
                                                "Один APK — всё внутри",
                                                style = MaterialTheme.typography.titleMedium,
                                            )
                                            Text(
                                                "TikTok, настройки FoxTok и загрузчик уже встроены. Отдельный менеджер не нужен.\n\nОткройте TikTok с главного экрана FoxTok. После обновления этот же вход применит новые правила и движок. Настройки доступны через иконку FoxTok.",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = colors.onSurfaceVariant,
                                            )
                                            Text(
                                                "Для замены официального TikTok потребуется его удалить. Сначала сохраните локальные черновики.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.error,
                                            )
                                            OutlinedButton(
                                                onClick = {
                                                    openTikTok()
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Text("Открыть TikTok")
                                            }
                                        }
                                    }
                                }
                            }
                            item {
                                Text(
                                    "FoxTok · независимо от TikTok",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (consentDialog)
                AlertDialog(
                    onDismissRequest = {
                        prefs.edit().putBoolean("analyticsChoiceMade", true).apply()
                        consentDialog = false
                    },
                    icon = { Symbol(Glyph.Shield, tint = colors.primary) },
                    title = { Text("Помочь улучшить FoxTok?") },
                    text = {
                        Text(
                            "Предлагаем включить статистику FoxTok: случайный ID установки, версии Android, ядра, правил и движка, канал, состояние защиты, последняя связь, онлайн и суммарное время использования по дням.\n\nВремя считается, пока FoxTok или TikTok открыты на разблокированном экране. Аккаунт, видео, сообщения и история просмотров не собираются. Получатель — сервер FoxTok.\n\nХранение — до 90 дней. Выключение удаляет данные с сервера; без сети удаление повторится позже. До вашего согласия статистика не отправляется. Обновления работают при любом выборе.",
                            modifier =
                                Modifier.heightIn(max = 420.dp)
                                    .verticalScroll(rememberScrollState()),
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                consentDialog = false
                                busy = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            UpdateClient(this@MainActivity).setConsent(true)
                                        }
                                        analytics = true
                                        UsageReporter.setForeground(this@MainActivity, true)
                                        notify("Аналитика включена")
                                    } catch (e: Exception) {
                                        analytics = prefs.getBoolean("analytics", false)
                                        notify(e.message ?: "Нет подключения")
                                    } finally {
                                        if (prefs.getBoolean("analytics", false))
                                            UsageReporter.setForeground(this@MainActivity, true)
                                        busy = false
                                        revision++
                                    }
                                }
                            },
                        ) {
                            Text("Разрешить")
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                prefs.edit().putBoolean("analyticsChoiceMade", true).apply()
                                consentDialog = false
                            },
                        ) {
                            Text("Без статистики")
                        }
                    },
                )
            if (channelDialog)
                AlertDialog(
                    onDismissRequest = { channelDialog = false },
                    title = { Text("Канал обновлений") },
                    text = {
                        Column {
                            Text(
                                "Stable получает проверенные обновления. В Beta новые возможности появляются раньше и могут работать нестабильно. Правила выбранного канала применятся после перезапуска TikTok.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            listOf(
                                    "stable" to "Stable · стабильные релизы",
                                    "beta" to "Beta · ранние обновления",
                                )
                                .forEach { (key, title) ->
                                    TextButton(
                                        onClick = {
                                            prefs.edit().putString("channel", key).apply()
                                            prefs.edit().putBoolean("restartRequired", true).apply()
                                            channelDialog = false
                                            check()
                                        },
                                    ) {
                                        Text(title)
                                    }
                                }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { channelDialog = false }) { Text("Закрыть") }
                    },
                )
        }
    }
}

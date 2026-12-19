package dev.foxtok.runtime;

import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.database.MatrixCursor;
import android.net.Uri;
import android.telephony.TelephonyManager;
import dev.foxtok.bootstrap.FeatureHost;
import dev.foxtok.bootstrap.HookBridge;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONArray;
import org.json.JSONObject;

/** Independently authored model/framework hooks. No target APK classes are linked at compile time. */
final class FeatureController implements AutoCloseable {
    private FeatureHost host;
    final FeedInfo info = new FeedInfo();
    private final FeedPip pip = new FeedPip();
    private final FeedInfo.Seen seen = new FeedInfo.Seen();
    private final ThreadLocal<FeedInfo.Seen> testSeen = new ThreadLocal<>();
    private final PlaybackPositions positions = new PlaybackPositions();
    private final FeedEnd end = new FeedEnd(
            entry -> regularVideo(entry) ? string(entry, "getAid") : "",
            () -> current().optBoolean("enabled", true) ? text("player-end") : "auto");
    private final CoreOptions options = new CoreOptions(this::enabled, this::hit);
    private final InterfaceLanguage language = new InterfaceLanguage(
            () -> current().optBoolean("enabled", true) ? text("app-language") : "auto", this::hit);
    private final SeekPreview preview = new SeekPreview(
            () -> current().optBoolean("enabled", true) ? text("player-preview") : "auto",
            entry -> regularVideo(entry) ? string(entry, "getAid") : "", this::hit);
    private final CommentEditor editor = new CommentEditor(
            key -> current().optBoolean("enabled", true) ? text(key) : "auto", this::hit);
    private final DownloadHooks downloads = new DownloadHooks(this::enabled, this::text);
    private final CleanDownload cleanDownload = new CleanDownload(this::enabled);
    private final Navigation navigation = new Navigation(this::enabled);
    private final ProxyRoute proxy = new ProxyRoute(this::enabled, this::text);
    private final ThreadLocal<PlaybackPositions> testPositions = new ThreadLocal<>();
    private final List<HookBridge.Handle> hooks = new ArrayList<>();
    private final JSONArray catalog = new JSONArray();
    private final Map<String, Method> getters = new ConcurrentHashMap<>();
    private final Map<String, Object> defaults = new ConcurrentHashMap<>();
    private volatile JSONObject config = new JSONObject();
    private final ThreadLocal<JSONObject> diagnosticConfig = new ThreadLocal<>();
    private final ThreadLocal<Integer> diagnosticHits = new ThreadLocal<>();
    private final Map<android.content.Context, BrowserLaunch> pendingBrowsers =
            Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final class BrowserLaunch {
        final android.content.Intent intent;
        final long created = android.os.SystemClock.elapsedRealtime();
        BrowserLaunch(android.content.Intent intent) { this.intent = intent; }
    }
    private boolean installed;

    void install(FeatureHost environment, String configuration) throws Exception {
        if (installed) throw new IllegalStateException("Already installed");
        installed = true;
        host = environment;
        configure(configuration);
        installFeed();
        installPlayer();
        installFeedPlayer();
        installComments();
        installSim();
        installPrivacy();
        installLinkCleaning();
        installBrowser();
        setting("refresh-enabled", "Запрашивать частоту экрана", "Выбирает предпочтительную частоту окна TikTok из режимов дисплея.", "Экран TikTok", "toggle", false, true);
        setting("refresh-target", "Частота экрана", "Верхняя граница предпочтительной частоты. Android может выбрать другой режим из-за батареи или нагрева.", "Экран TikTok", "number", 120, true);
    }

    void configure(String value) {
        try {
            if (value.length() > 32768) throw new IllegalArgumentException("Configuration too large");
            JSONObject parsed = new JSONObject(value);
            if (!(parsed.opt("values") instanceof JSONObject)) throw new IllegalArgumentException("Invalid values");
            config = parsed;
            if (!enabled("feed-seen", false)) seen.clear();
            if (!enabled("player-resume", false)) positions.clear();
            if (!enabled("player-pip", false)) pip.clear(null);
            if (!showInfo()) info.dismiss();
        } catch (org.json.JSONException e) { throw new IllegalArgumentException("Invalid configuration", e); }
    }

    String catalog() { return catalog.toString(); }
    private JSONObject current() { JSONObject test = diagnosticConfig.get(); return test == null ? config : test; }
    private JSONObject values() { return current().optJSONObject("values"); }
    private boolean enabled(String key, boolean fallback) {
        return current().optBoolean("enabled", true) && values().optBoolean(key, fallback);
    }
    private String text(String key) { return values().optString(key, defaults.getOrDefault(key, "").toString()).trim(); }
    private long number(String key) { return Math.max(0, values().optLong(key, 0)); }

    int refreshTarget() {
        if (!enabled("refresh-enabled", false)) return 0;
        return Math.min(120, Math.max(60, values().optInt("refresh-target", 120)));
    }

    boolean redirectBrowser(android.app.Activity activity) {
        if (!enabled("links-external-browser", false) || !BrowserLinks.CONTAINERS.contains(activity.getClass().getName())) return false;
        try {
            android.content.Intent external = BrowserLinks.plan(activity, activity.getIntent(), -1);
            if (external == null) return false;
            activity.startActivity(external);
            pendingBrowsers.remove(activity);
            activity.finish();
            return true;
        } catch (RuntimeException ignored) { return false; }
    }

    private void installBrowser() {
        boolean available = false;
        try {
            type("com.ss.android.ugc.aweme.crossplatform.activity.CrossPlatformActivity");
            // CrossPlatformActivity may immediately hand its URL to an opaque Spark context.
            // Retain only this validated direct website while that native handoff is occurring.
            for (Method method : android.app.Activity.class.getDeclaredMethods()) {
                if (!method.getName().equals("performCreate")) continue;
                after(method, new HookBridge.Interceptor() {
                    @Override public void before(HookBridge.Invocation call) {
                        if (!enabled("links-external-browser", false)) return;
                        android.app.Activity activity = (android.app.Activity) call.getReceiver();
                        if (!BrowserLinks.CONTAINERS.contains(activity.getClass().getName())) return;
                        try {
                            android.content.Intent external = BrowserLinks.plan(activity, activity.getIntent(), -1);
                            if (external != null) pendingBrowsers.put(activity, new BrowserLaunch(external));
                        } catch (RuntimeException ignored) {}
                    }
                });
            }
            for (Method method : android.app.Instrumentation.class.getDeclaredMethods()) {
                if (!method.getName().equals("execStartActivity")) continue;
                Class<?>[] parameters = method.getParameterTypes();
                int found = -1;
                for (int i = 1; i + 1 < parameters.length; i++)
                    if (parameters[i] == android.content.Intent.class && parameters[i + 1] == int.class) found = i;
                if (found < 0 || parameters[0] != android.content.Context.class) continue;
                final int intentIndex = found;
            after(method, new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    if (!enabled("links-external-browser", false)) return;
                    Object[] args = call.getArguments();
                    if (!(args[0] instanceof android.content.Context) || !(args[intentIndex] instanceof android.content.Intent)) return;
                    try {
                        android.content.Context context = (android.content.Context) args[0];
                        android.content.Intent original = (android.content.Intent) args[intentIndex];
                        int requestCode = (Integer) args[intentIndex + 1];
                        android.content.Intent external = BrowserLinks.plan(context, original, requestCode);
                        android.content.Context owner = context;
                        if (external == null && requestCode < 0 && original.getComponent() != null &&
                                context.getPackageName().equals(original.getComponent().getPackageName()) &&
                                BrowserLinks.CONTAINERS.contains(original.getComponent().getClassName()) &&
                                original.getData() == null && original.getStringExtra("url") == null) {
                            for (int depth = 0; depth < 10; depth++) {
                                BrowserLaunch pending = pendingBrowsers.get(owner);
                                if (pending != null) {
                                    if (android.os.SystemClock.elapsedRealtime() - pending.created < 5000) external = pending.intent;
                                    break;
                                }
                                if (!(owner instanceof android.content.ContextWrapper)) break;
                                android.content.Context base = ((android.content.ContextWrapper) owner).getBaseContext();
                                if (base == owner) break;
                                owner = base;
                            }
                        }
                        if (external == null) return;
                        context.startActivity(external);
                        pendingBrowsers.remove(owner);
                        if (owner instanceof android.app.Activity && BrowserLinks.CONTAINERS.contains(owner.getClass().getName()))
                            ((android.app.Activity) owner).finish();
                        call.returnWith(null);
                    } catch (RuntimeException ignored) { /* unavailable browser retains TikTok's normal path */ }
                }
            });
            available = true;
            }
        } catch (ReflectiveOperationException ignored) {}
        setting("links-external-browser", "Открывать сайты в браузере", "Прямые HTTP(S)-ссылки из браузерного контейнера TikTok. Вход, обратные вызовы и внутренние страницы сохраняются.", "Ссылки", "toggle", false, available);
    }

    private void installLinkCleaning() {
        boolean available = false;
        try {
            Method method = ClipboardManager.class.getMethod("setPrimaryClip", android.content.ClipData.class);
            after(method, new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    if (!enabled("links-clean-copy", false)) return;
                    Object[] args = call.getArguments();
                    if (!(args[0] instanceof android.content.ClipData)) return;
                    android.content.ClipData clip = (android.content.ClipData) args[0];
                    if (clip.getItemCount() != 1 || clip.getDescription().getMimeTypeCount() != 1 ||
                            !clip.getDescription().hasMimeType("text/plain")) return;
                    android.content.ClipData.Item item = clip.getItemAt(0);
                    if (!(item.getText() instanceof String) || item.getHtmlText() != null ||
                            item.getUri() != null || item.getIntent() != null) return;
                    String original = (String) item.getText();
                    String clean = ShareLinks.clean(original, "public".equals(text("links-clean-mode")));
                    if (!original.equals(clean)) args[0] = new android.content.ClipData(
                            new android.content.ClipDescription(clip.getDescription()), new android.content.ClipData.Item(clean));
                }
            });
            available = true;
        } catch (ReflectiveOperationException ignored) {}
        setting("links-clean-copy", "Очищать скопированные ссылки", "Убирает метки отслеживания из прямых ссылок на публичные публикации TikTok.", "Ссылки", "toggle", false, available);
        setting("links-clean-mode", "Какие ссылки очищать", "Применяется при копировании ссылки TikTok.", "Ссылки", "text", "video", available);
    }

    private void setting(String id, String title, String detail, String group, String type, Object fallback, boolean supported) {
        try {
            defaults.put(id, fallback);
            catalog.put(new JSONObject().put("id", id).put("title", title).put("detail", detail)
                .put("group", group).put("type", type).put("default", fallback).put("supported", supported)
                .put("reason", supported ? "" : "В этом ядре не найдены необходимые методы"));
        } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
    }

    private Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(name, false, host.getHostClassLoader());
    }
    private Method getter(Class<?> owner, String name) throws NoSuchMethodException {
        Method m = owner.getMethod(name);
        getters.put(owner.getName() + ":" + name, m);
        return m;
    }
    private Object read(Object value, String name) throws Exception {
        if (value == null) return null;
        String key = value.getClass().getName() + ":" + name;
        Method method = getters.get(key);
        if (method == null) { method = value.getClass().getMethod(name); getters.put(key, method); }
        return method.invoke(value);
    }
    private boolean truth(Object value, String name) throws Exception { return Boolean.TRUE.equals(read(value, name)); }
    private String string(Object value, String name) throws Exception {
        Object result = read(value, name); return result == null ? "" : result.toString();
    }
    private long numeric(Object value, String name) throws Exception {
        Object result = read(value, name); return result instanceof Number ? ((Number) result).longValue() : 0;
    }
    private void after(Method method, HookBridge.Interceptor interceptor) {
        hooks.add(host.getHooks().hook(method, interceptor));
    }

    private void installPlayer() {
        int start = hooks.size();
        try {
            PlaybackVariants variants = new PlaybackVariants(host.getHostClassLoader());
            HookBridge.Interceptor selector = new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    JSONObject state = current();
                    Object[] args = call.getArguments();
                    if (state.optBoolean("enabled", true) && args[0] instanceof List<?>) {
                        args[0] = variants.select((List<?>) args[0], state.optJSONObject("values"));
                    }
                }
            };
            for (String owner : new String[]{"SimVideo", "SimVideoUrlModel"}) {
                Method setter = type(PlaybackVariants.PACKAGE + owner).getMethod("setBitRate", List.class);
                after(setter, selector);
            }
        } catch (ReflectiveOperationException | LinkageError ignored) {
            while (hooks.size() > start) hooks.remove(hooks.size() - 1).remove();
        }
        boolean supported = hooks.size() > start;
        host.report("player", supported ? "supported" : "missing", hooks.size() - start);
        setting("player-quality", "Качество видео", "Выбор из доступных дорожек по короткой стороне кадра. Если подходящей нет, выбирает TikTok.",
                "Плеер", "text", "auto", supported);
        setting("player-codec", "Кодек видео", "Предпочтительный формат для роликов с несколькими вариантами воспроизведения.",
                "Плеер", "text", "auto", supported);
        setting("player-bitrate", "Максимальный битрейт", "Видеодорожки в пределах лимита. При 0 ограничение отключено.",
                "Плеер", "number", 0, supported);
    }

    private boolean regularVideo(Object entry) throws Exception {
        return entry != null && read(entry, "getVideo") != null && !truth(entry, "isAd")
                && !truth(entry, "getIsTikTokStory") && numeric(entry, "getAwemeType") != 101
                && read(entry, "getPhotoModeImageInfo") == null;
    }

    private void discardHooksSince(int start) {
        while (hooks.size() > start) hooks.remove(hooks.size() - 1).remove();
    }

    // These obfuscated callbacks were matched against the pinned 48.1.3 DEX.
    // Recheck both the core version and descriptors before installing any hook.
    private void installFeedPlayer() {
        boolean speed = false;
        boolean seek = false;
        boolean resume = false;
        boolean pipAvailable = false;
        boolean background = false, metrics = false;
        boolean seenAvailable = false, date = false, region = false, counters = false;
        int start = hooks.size();
        try {
            android.content.Context context = host.getContext();
            if (context.getPackageManager().getPackageInfo(context.getPackageName(), 0)
                    .getLongVersionCode() == 2024801030L) {
                Class<?> item = type("com.ss.android.ugc.aweme.feed.model.Aweme");
                speed = installFirstFrame(item);
                pipAvailable = speed && installPip();
                seek = installSeekBar(item);
                preview.install(host, hooks);
                language.install(host, hooks);
                resume = installPositionMemory(item);
                end.install(host, hooks);
                background = installBackgroundMode();
                metrics = installTtmMetrics();
                options.install(host, hooks);
                editor.install(host, hooks);
                downloads.install(host, hooks);
                cleanDownload.install(host, hooks);
                navigation.install(host, hooks);
                proxy.install(host, hooks);
                seenAvailable = speed && hasGetters(item, "getAid");
                date = speed && hasGetters(item, "getCreateTime");
                region = speed && hasGetters(item, "getAuthor") &&
                        hasGetters(type("com.ss.android.ugc.aweme.profile.model.User"), "getRegion", "getCountry");
                counters = speed && hasGetters(item, "getStatistics") &&
                        hasGetters(type("com.ss.android.ugc.aweme.feed.model.AwemeStatistics"),
                                "getPlayCount", "getDiggCount", "getCommentCount", "getShareCount");
            }
        } catch (android.content.pm.PackageManager.NameNotFoundException | ClassNotFoundException ignored) {}
        host.report("feed-player", hooks.size() == start ? "missing" : "supported", hooks.size() - start);
        setting("player-speed", "Скорость воспроизведения", "Применяется при первом кадре каждого обычного видео в ленте.",
                "Плеер", "text", "auto", speed);
        setting("player-end", "После окончания видео",
                "В основной ленте можно остановить повтор или перейти дальше. Если следующая публикация ещё не загружена, видео встанет на паузу.",
                "Плеер", "text", "auto", end.installed);
        setting("player-seek", "Показывать перемотку", "Включает штатную шкалу на видео в ленте, в том числе на коротких роликах.",
                "Плеер", "toggle", false, seek);
        setting("player-preview", "Кадр при перемотке",
                "Миниатюра над шкалой в вертикальной ленте. Для показа нужны кадры от TikTok. Их загрузка расходует трафик.",
                "Плеер", "text", "auto", preview.installed);
        setting("player-resume", "Продолжать после прокрутки", "При возврате к ролику в ленте восстанавливает позицию. До 100 видео в памяти до перезапуска. Досмотренные начинаются сначала.",
                "Плеер", "toggle", false, resume);
        setting("player-pip", "Картинка в картинке", "При выходе на главный экран запрашивать мини-окно Android для играющего видео в основной ленте. Нужен доступ к режиму в настройках Android.",
                "Плеер", "toggle", false, pipAvailable);
        setting("player-background", "Фоновое воспроизведение", "Удерживайте ролик и включите фон в меню TikTok. Доступность зависит от типа видео и экрана.",
                "Плеер", "text", "auto", background);
        setting("privacy-ttm", "Отключить отчёты TTM", "Отключает флаг отчётов компонента TTM при запуске TikTok. Для изменения перезапустите приложение.",
                "Приватность", "toggle", true, metrics);
        setting("privacy-relay", "Не загружать P2P для видео", "Отключает загрузку модуля раздачи через медиаплеер. Для полного применения перезапустите TikTok.",
                "Приватность", "toggle", false, options.videoRelay);
        setting("privacy-live-relay", "Запретить P2P для LIVE", "Отключает P2P в проигрывателе прямых эфиров. После изменения перезапустите TikTok.",
                "Приватность", "toggle", false, options.liveRelay);
        setting("feed-no-refresh", "Не обновлять ленту автоматически", "Отключает штатное автообновление после перезапуска TikTok. Ленту можно обновить вручную.",
                "Лента", "toggle", false, options.refresh);
        setting("upload-hd", "Запрашивать HD при публикации", "Включает HD в решении клиента независимо от скорости сети и выбора в TikTok. Итоговое качество зависит от исходника и сервера.",
                "Публикации", "toggle", false, options.upload);
        String saves = "Загрузки";
        setting("download-clean", "Скачивать без водяного знака",
                "При сохранении видео выбрать версию без логотипа TikTok, если она доступна и автор разрешил скачивание.",
                saves, "toggle", true, cleanDownload.installed);
        setting("export-video", "Копия видео", "После сохранения в TikTok создать копию MP4 в Movies без потери качества. Учитывайте разрешение автора.",
                saves, "toggle", false, downloads.installed);
        setting("export-photo", "Копии фотографий", "При сохранении подборки скопировать фото в Pictures в исходном формате.",
                saves, "toggle", false, downloads.installed);
        setting("export-audio", "Звук из видео", "После сохранения ролика извлечь дорожку AAC в Music в формате M4A. Только для разрешённого использования.",
                saves, "toggle", false, downloads.installed);
        setting("export-cover", "Обложка из первого кадра", "Сохранить первый ключевой кадр в Pictures как JPEG до 1920 пикселей.",
                saves, "toggle", false, downloads.installed);
        setting("export-quality", "Качество JPEG", "Более высокое качество увеличивает размер обложки.",
                saves, "number", 90, downloads.installed);
        setting("export-folder", "Папка для копий", "Имя подпапки в Movies, Pictures и Music. До 48 букв, цифр, пробелов, дефисов и подчёркиваний.",
                saves, "text", "FoxTok", downloads.installed);
        setting("export-name", "Имена файлов", "Правило для новых копий, звука и обложек. Оригиналы остаются в галерее.",
                saves, "text", "date", downloads.installed);
        setting("export-prefix", "Начало имени файла", "Перед датой и временем. До 48 символов.",
                saves, "text", "FoxTok", downloads.installed);
        String tabs = "Навигация";
        setting("nav-shop", "Скрыть магазин", "Убирает вкладки Shop и GoDeals сверху и снизу. Карточки товаров в ленте настраиваются отдельно.",
                tabs, "toggle", false, navigation.installed);
        setting("nav-friends", "Скрыть «Друзья»", "Убирает вкладку друзей с обеих панелей.",
                tabs, "toggle", false, navigation.installed);
        setting("nav-live", "Скрыть вкладку LIVE", "Убирает вкладку прямых эфиров. Для самих трансляций есть фильтр в разделе «Лента».",
                tabs, "toggle", false, navigation.installed);
        setting("nav-following", "Скрыть «Подписки»", "Убирает верхнюю вкладку. Подписки на авторов сохраняются.",
                tabs, "toggle", false, navigation.installed);
        setting("nav-nearby", "Скрыть «Рядом»", "Убирает вкладку местных рекомендаций.",
                tabs, "toggle", false, navigation.installed);
        setting("nav-stem", "Скрыть STEM", "Убирает вкладку с научными и образовательными видео.",
                tabs, "toggle", false, navigation.installed);
        setting("nav-publish", "Скрыть кнопку «+»", "Убирает создание публикации с нижней панели.",
                tabs, "toggle", false, navigation.installed);
        setting("nav-inbox", "Скрыть «Входящие»", "Убирает вкладку с нижней панели. Уведомления Android продолжат приходить.",
                tabs, "toggle", false, navigation.installed);
        setting("search-private", "Поиск без персонализации", "Включает в клиенте запрос неперсонализированного поиска. Выдача зависит от сервера.",
                "Приватность", "toggle", false, options.search);
        setting("comment-length", "Длина комментария",
                "Расширяет ввод в вертикальном редакторе. Более высокий лимит TikTok сохранится. Сервер может отклонить длинный текст.",
                "Комментарии", "text", "auto", editor.longer);
        setting("comment-photo", "Фото в комментариях",
                "Кнопка добавления фото. Доступность зависит от публикации, региона и аккаунта.",
                "Комментарии", "text", "auto", editor.photos);
        setting("comment-sticker", "Стикеры в комментариях",
                "Выбор стикеров при написании комментария. Каталог и отправка зависят от сервера.",
                "Комментарии", "text", "auto", editor.stickers);
        setting("comment-voice", "Голосовые комментарии", "Экспериментальная кнопка записи. Для отправки нужны разрешение микрофона и поддержка аккаунта.",
                "Комментарии", "toggle", false, options.voice);
        setting("proxy-address", "Адрес прокси", "Имя сервера или IPv4 и порт, например proxy.example.org:8080. Без логина и пароля.",
                "Прокси", "text", "", proxy.installed);
        setting("proxy-type", "Протокол прокси", "Поддерживаются серверы без авторизации.",
                "Прокси", "text", "http", proxy.installed);
        setting("proxy-enabled", "Использовать прокси", "Для TTNet и клиентов со стандартным выбором прокси. Часть трафика может идти напрямую. Укажите адрес и перезапустите TikTok.",
                "Прокси", "toggle", false, proxy.installed);
        setting("feed-seen", "Скрывать просмотренные видео", "Скрывает повторные загрузки последних 500 роликов после первого кадра. История хранится в памяти до отключения или перезапуска.",
                "Лента", "toggle", false, seenAvailable);
        String group = "Сведения о видео";
        setting("info-date", "Дата публикации", "Показывать дату в вашем часовом поясе при начале ролика.", group, "toggle", false, date);
        setting("info-region", "Регион автора", "Код страны из профиля, если TikTok его передал.", group, "toggle", false, region);
        setting("info-counts", "Точные счётчики", "Просмотры, лайки, комментарии и отправки без округления по данным TikTok.", group, "toggle", false, counters);
        setting("info-seconds", "Время показа", "На сколько секунд показывать выбранные сведения в начале видео.", group, "number", 5, date || region || counters);
    }

    private boolean showInfo() {
        return enabled("info-date", false) || enabled("info-region", false) || enabled("info-counts", false);
    }

    private String details(Object item) throws Exception {
        long timestamp = enabled("info-date", false) ? numeric(item, "getCreateTime") : 0;
        String region = "";
        if (enabled("info-region", false)) {
            Object author = read(item, "getAuthor");
            region = FeedInfo.region(string(author, "getRegion"));
            if (region.isEmpty()) region = FeedInfo.region(string(author, "getCountry"));
        }
        Object stats = enabled("info-counts", false) ? read(item, "getStatistics") : null;
        long[] counters = stats == null ? null : new long[]{numeric(stats, "getPlayCount"),
                numeric(stats, "getDiggCount"), numeric(stats, "getCommentCount"), numeric(stats, "getShareCount")};
        return FeedInfo.format(timestamp, region, counters);
    }

    private FeedInfo.Seen history() {
        FeedInfo.Seen isolated = testSeen.get();
        return isolated == null ? seen : isolated;
    }

    private static float speedFactor(String value) {
        switch (value) {
            case "50": return 0.5f;
            case "75": return 0.75f;
            case "100": return 1f;
            case "125": return 1.25f;
            case "150": return 1.5f;
            case "175": return 1.75f;
            case "200": return 2f;
            default: return 0;
        }
    }

    private boolean installFirstFrame(Class<?> item) {
        int start = hooks.size();
        try {
            Class<?> controller = type("com.ss.android.ugc.aweme.feed.controller.PlayerController");
            Method first = controller.getMethod("LLJI", controller, type("X.070C"));
            Method active = controller.getMethod("LLJJ");
            Method manager = controller.getMethod("getPlayerManager");
            Method apply = manager.getReturnType().getMethod("LIZ", float.class);
            if (!Modifier.isStatic(first.getModifiers()) || first.getReturnType() != void.class ||
                    active.getReturnType() != item || apply.getReturnType() != void.class ||
                    !manager.getReturnType().getName().equals("X.091i")) return false;
            Method stop = controller.getMethod("onPlayStop", String.class, JSONObject.class, type("X.06Bg"));
            after(stop, new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    pip.clear(call.getReceiver());
                    info.dismiss();
                }
            });
            after(first, new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    if (call.getThrowable() != null || !current().optBoolean("enabled", true)) return;
                    float factor = speedFactor(text("player-speed"));
                    boolean remember = enabled("feed-seen", false);
                    boolean show = showInfo();
                    boolean window = enabled("player-pip", false);
                    if (factor == 0 && !remember && !show && !window) return;
                    try {
                        Object player = call.getArguments()[0];
                        Object entry = active.invoke(player);
                        if (!regularVideo(entry)) { pip.clear(player); info.dismiss(); return; }
                        if (window) pip.playing(player);
                        if (remember) history().record(string(entry, "getAid"), entry);
                        if (show) {
                            int seconds = Math.max(2, Math.min(15, values().optInt("info-seconds", 5)));
                            info.show(details(entry), seconds);
                        }
                        if (factor == 0) return;
                        Object target = manager.invoke(player);
                        if (target != null) apply.invoke(target, factor);
                    } catch (Exception ignored) { /* the native player may have been released */ }
                }
            });
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            discardHooksSince(start);
            return false;
        }
    }

    private boolean installPip() {
        try {
            if (!host.getContext().getPackageManager().hasSystemFeature(
                    android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false;
            Class<?> activity = type(FeedPip.MAIN);
            Class<?> owner = activity;
            Method leaving = null;
            while (owner != null && owner != android.app.Activity.class) {
                try { leaving = owner.getDeclaredMethod("onUserLeaveHint"); break; }
                catch (NoSuchMethodException inherited) { owner = owner.getSuperclass(); }
            }
            if (leaving == null || leaving.getReturnType() != void.class) return false;
            Class<?> player = type("com.ss.android.ugc.aweme.feed.controller.PlayerController");
            Method manager = player.getMethod("getPlayerManager");
            Method currentItem = player.getMethod("LLJJ");
            Method context = player.getMethod("getContext");
            Class<?> state = type("X.091c");
            if (!state.isAssignableFrom(manager.getReturnType())) return false;
            Method playing = state.getMethod("isPlaying");
            Method width = state.getMethod("getVideoWidth");
            Method height = state.getMethod("getVideoHeight");
            after(leaving, new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    if (!enabled("player-pip", false) || !activity.isInstance(call.getReceiver())) return;
                    Object controller = pip.current();
                    if (controller == null) return;
                    try {
                        android.app.Activity window = (android.app.Activity) call.getReceiver();
                        if (context.invoke(controller) != window || !regularVideo(currentItem.invoke(controller))) return;
                        Object target = manager.invoke(controller);
                        if (target == null || !Boolean.TRUE.equals(playing.invoke(target))) return;
                        info.dismiss();
                        FeedPip.enter(window, true, (int) width.invoke(target), (int) height.invoke(target));
                    } catch (Exception ignored) { /* detached or released */ }
                }
            });
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { return false; }
    }

    // PlayerController updates lastPosition on every progress callback. Read it only
    // when playback pauses/stops, avoiding a hook on the high-frequency callback.
    private boolean installPositionMemory(Class<?> item) {
        int start = hooks.size();
        try {
            Class<?> controller = type("com.ss.android.ugc.aweme.feed.controller.PlayerController");
            Method active = controller.getMethod("LLJJ");
            java.lang.reflect.Field elapsed = controller.getDeclaredField("lastPosition");
            Method lookup = type("X.06Fa").getMethod("LIZJ", item, String.class, String.class);
            if (elapsed.getType() != long.class || active.getReturnType() != item ||
                    lookup.getReturnType() != long.class || !Modifier.isStatic(lookup.getModifiers()) ||
                    !hasGetters(item, "getAid", "getVideo") ||
                    !hasGetters(item.getMethod("getVideo").getReturnType(), "getDuration")) return false;
            elapsed.setAccessible(true);
            HookBridge.Interceptor save = new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    if (!enabled("player-resume", false)) return;
                    try {
                        Object entry = active.invoke(call.getReceiver());
                        if (!regularVideo(entry)) return;
                        String id = string(entry, "getAid");
                        if (!id.equals(call.getArguments()[0])) return;
                        positions.remember(id, elapsed.getLong(call.getReceiver()),
                                numeric(read(entry, "getVideo"), "getDuration"));
                    } catch (Exception ignored) { /* controller released or changed feed */ }
                }
            };
            after(controller.getMethod("onPlayPause", String.class), save);
            after(controller.getMethod("onPlayStop", String.class, JSONObject.class, type("X.06Bg")), save);
            after(controller.getMethod("onPlayCompleted", String.class), new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    if (enabled("player-resume", false)) positions.finish((String) call.getArguments()[0]);
                }
            });
            after(lookup, new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    if (!enabled("player-resume", false) || call.getThrowable() != null ||
                            !Long.valueOf(0).equals(call.getResult())) return;
                    Object[] args = call.getArguments();
                    // Keep explicit start positions, pausing in place and non-feed surfaces intact.
                    if (!("tryPlay-ctrler".equals(args[2]) || "prerender-ctrler".equals(args[2]))) return;
                    try {
                        if (!regularVideo(args[0])) return;
                        PlaybackPositions memory = testPositions.get();
                        if (memory == null) memory = positions;
                        long next = memory.lookup(string(args[0], "getAid"),
                                numeric(read(args[0], "getVideo"), "getDuration"));
                        if (next > 0) { hit(); call.returnWith(next); }
                    } catch (Exception ignored) { /* keep the native answer */ }
                }
            });
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            discardHooksSince(start);
            return false;
        }
    }

    private boolean installSeekBar(Class<?> item) {
        int start = hooks.size();
        try {
            Method[] checks = {
                type("X.052a").getMethod("LIZJ", item),
                type("X.052a").getMethod("LIZIZ", item),
                type("X.075q").getMethod("LIZ", item)
            };
            Method display = type("X.06AQ").getMethod("setSeekBarShowType", int.class);
            if (display.getReturnType() != void.class) return false;
            for (Method method : checks) {
                if (method.getReturnType() != boolean.class || !Modifier.isStatic(method.getModifiers()))
                    throw new NoSuchMethodException();
                after(method, new HookBridge.Interceptor() {
                    @Override public void after(HookBridge.Invocation call) {
                        if (!enabled("player-seek", false) || call.getThrowable() != null) return;
                        try {
                            if (regularVideo(call.getArguments()[0])) {
                                hit();
                                call.returnWith(true);
                            }
                        } catch (Exception ignored) {}
                    }
                });
            }
            after(display, new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    if (!enabled("player-seek", false)) return;
                    int mode = (int) call.getArguments()[0];
                    if (mode == 3 || mode == 4) call.getArguments()[0] = 0;
                }
            });
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            discardHooksSince(start);
            return false;
        }
    }

    private boolean hasGetters(Class<?> owner, String... names) {
        if (owner == null) return false;
        try {
            for (String name : names) getter(owner, name);
            return true;
        } catch (NoSuchMethodException ignored) { return false; }
    }

    private boolean legacyLive;
    private boolean legacyPhotos;

    // This controls the existing long-press action only. Leave native eligibility checks,
    // audio focus, and the user's saved menu choice in the hands of BackgroundPlayService.
    private boolean installBackgroundMode() {
        try {
            type("com.ss.android.ugc.aweme.backgroundplay.service.BackgroundPlayServiceImpl");
            Class<?> modes = type("X.06Ch");
            Method mode = modes.getMethod("LIZ");
            if (!Modifier.isStatic(mode.getModifiers()) || mode.getReturnType() != int.class) return false;
            for (String name : new String[]{"LIZIZ", "LIZJ", "LIZLLL"}) {
                Method gate = modes.getMethod(name);
                if (!Modifier.isStatic(gate.getModifiers()) || gate.getReturnType() != boolean.class) return false;
            }
            after(mode, new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    if (call.getThrowable() != null || !current().optBoolean("enabled", true)) return;
                    String choice = text("player-background");
                    if (!"once".equals(choice) && !"remember".equals(choice)) return;
                    hit();
                    call.returnWith("once".equals(choice) ? 1 : 2);
                }
            });
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) { return false; }
    }

    // 48.1.3 generateCommonCfg sets bit 4 only for Config.reportEnable.
    // Avoid mutating the shared Config and retain every other native setting.
    private static final long TTM_REPORT = 1L << 4;
    private boolean installTtmMetrics() {
        try {
            Class<?> cfg = type("com.tiktok.ttm.TTMCore$Config");
            Method flags = type("com.tiktok.ttm.TTMCore").getDeclaredMethod("generateCommonCfg", cfg);
            if (cfg.getDeclaredField("reportEnable").getType() != boolean.class ||
                    flags.getReturnType() != long.class || Modifier.isStatic(flags.getModifiers())) return false;
            after(flags, new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    if (call.getThrowable() != null || !(call.getResult() instanceof Long) ||
                            !enabled("privacy-ttm", true)) return;
                    hit();
                    call.returnWith((Long) call.getResult() & ~TTM_REPORT);
                }
            });
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) { return false; }
    }

    private void installFeed() {
        boolean supported = false;
        int start = hooks.size();
        Class<?> model = null;
        try {
            Class<?> item = type("com.ss.android.ugc.aweme.feed.model.Aweme");
            model = item;
            for (String name : new String[]{"isAd", "getIsTikTokStory",
                "getDesc", "getDescLanguage", "getRegion", "getAuthor", "getMusic", "getVideo", "getStatistics"}) getter(item, name);
            Class<?> list = type("com.ss.android.ugc.aweme.feed.model.FeedItemList");
            HookBridge.Interceptor filter = new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    if (!current().optBoolean("enabled", true) || call.getThrowable() != null || !(call.getResult() instanceof List<?>)) return;
                    List<?> source = (List<?>) call.getResult();
                    List<Object> filtered = null;
                    for (int index = 0; index < source.size(); index++) {
                        Object entry = source.get(index);
                        boolean hidden = false;
                        // Unknown/malformed entries pass through; one changed model must not erase the feed.
                        try { hidden = item.isInstance(entry) && remove(entry); }
                        catch (Exception ignored) {}
                        if (hidden && filtered == null) filtered = new ArrayList<>(source.subList(0, index));
                        if (!hidden && filtered != null) filtered.add(entry);
                    }
                    if (filtered != null) call.returnWith(filtered);
                }
            };
            after(list.getMethod("getItems"), filter);
            if (hasGetters(list, "getAwemeList")) after(list.getMethod("getAwemeList"), filter);
            if (hasGetters(list, "getPreloadAds")) after(list.getMethod("getPreloadAds"), new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    if (enabled("feed-ads", true) && call.getThrowable() == null && call.getResult() instanceof List<?>)
                        call.returnWith(Collections.emptyList());
                }
            });
            supported = true;
            host.report("feed", "supported", hooks.size() - start);
        } catch (ReflectiveOperationException e) {
            while (hooks.size() > start) hooks.remove(hooks.size() - 1).remove();
            host.report("feed", "missing", 0);
        }
        setting("feed-ads", "Скрывать рекламу в ленте", "Рекламные записи и список предзагрузки. Заставки и другие рекламные поверхности проверяются отдельно.", "Лента", "toggle", true, supported);
        legacyLive = hasGetters(model, "isLive");
        legacyPhotos = hasGetters(model, "isImage", "isPhotoMode");
        boolean live = legacyLive || hasGetters(model, "getAwemeType", "getLiveId", "isLiveReplay");
        boolean photos = legacyPhotos || hasGetters(model, "getPhotoModeImageInfo", "getImageInfos");
        setting("feed-live", "Скрывать LIVE", "Прямые эфиры в рекомендательной ленте", "Лента", "toggle", false, supported && live);
        setting("feed-stories", "Скрывать истории", "Записи с отметкой TikTok Story", "Лента", "toggle", false, supported);
        setting("feed-photos", "Скрывать фотопубликации", "Изображения и режим Photo Mode", "Лента", "toggle", false, supported && photos);
        setting("feed-products", "Скрывать видео с товарами", "Публикации с прикреплёнными товарами в ленте", "Лента", "toggle", false,
                supported && hasGetters(model, "getProductsCount", "getProductsInfo"));
        installTako(model);
        boolean ai = false;
        try { getter(type("com.ss.android.ugc.aweme.feed.model.Aweme"), "getAigcInfo");
            getter(type("com.ss.android.ugc.aweme.feed.AIGCInfo"), "getAIGCLabelType"); ai = supported; }
        catch (ReflectiveOperationException ignored) {}
        setting("feed-ai", "Скрывать отмеченный ИИ-контент", "Только записи с ненулевой меткой AIGC. Не является распознаванием видео.", "Лента", "toggle", false, ai);
        setting("feed-words", "Слова в описании", "Скрывать совпадения. Одна фраза на строку, без учёта регистра.", "Фильтры ленты", "text", "", supported);
        setting("feed-authors", "Заблокированные авторы", "ID или @имя пользователя, по одному на строку", "Фильтры ленты", "text", "", supported);
        setting("feed-sounds", "Заблокированные звуки", "Числовые ID звуков, по одному на строку", "Фильтры ленты", "text", "", supported);
        setting("feed-languages", "Скрывать языки", "Коды языка описания: ru, en и другие; по одному на строку", "Фильтры ленты", "text", "", supported);
        setting("feed-regions", "Скрывать регионы", "Двухбуквенные коды региона автора, по одному на строку", "Фильтры ленты", "text", "", supported);
        for (String prefix : new String[]{"duration", "views", "likes"}) {
            String unit = prefix.equals("duration") ? "Длительность, секунды" : prefix.equals("views") ? "Просмотры" : "Лайки";
            setting("feed-" + prefix + "-min", unit + ": минимум", "0 — без ограничения", "Фильтры ленты", "number", 0, supported);
            setting("feed-" + prefix + "-max", unit + ": максимум", "0 — без ограничения", "Фильтры ленты", "number", 0, supported);
        }
    }

    private void installTako(Class<?> model) {
        boolean supported = hasGetters(model, "getTakoBubbleInfo");
        if (supported) {
            try {
                Method bubble = getter(model, "getTakoBubbleInfo");
                if (bubble.getReturnType().isPrimitive()) throw new NoSuchMethodException();
                after(bubble, new HookBridge.Interceptor() {
                    @Override public void after(HookBridge.Invocation call) {
                        if (call.getThrowable() == null && enabled("feed-tako", false)) {
                            hit();
                            call.returnWith(null);
                        }
                    }
                });
            } catch (NoSuchMethodException ignored) { supported = false; }
        }
        setting("feed-tako", "Скрывать подсказки Tako", "Убирает подсказку ИИ в модели публикации", "Лента", "toggle", false, supported);
    }

    private boolean hasItems(Object entry, String method) throws Exception {
        Object list = read(entry, method);
        return list instanceof List<?> && !((List<?>) list).isEmpty();
    }

    private boolean listed(String key, String candidate, boolean contains) {
        if (candidate.isEmpty()) return false;
        candidate = candidate.toLowerCase(Locale.ROOT).replaceFirst("^@", "");
        for (String line : text(key).split("\\r?\\n")) {
            String term = line.trim().toLowerCase(Locale.ROOT).replaceFirst("^@", "");
            if (!term.isEmpty() && (contains ? candidate.contains(term) : candidate.equals(term))) return true;
        }
        return false;
    }
    private boolean outside(String key, long value) {
        long min = number("feed-" + key + "-min"), max = number("feed-" + key + "-max");
        return (min > 0 && value < min) || (max > 0 && value > max);
    }
    private boolean hasList(String key) { return !text(key).isEmpty(); }
    private boolean hasRange(String key) { return number("feed-" + key + "-min") > 0 || number("feed-" + key + "-max") > 0; }
    private boolean remove(Object item) throws Exception {
        if (enabled("feed-ads", true) && truth(item, "isAd")) return true;
        if (enabled("feed-seen", false) && history().duplicate(string(item, "getAid"), item)) return true;
        if (enabled("feed-live", false) && (legacyLive ? truth(item, "isLive") :
                numeric(item, "getAwemeType") == 101 ||
                (numeric(item, "getLiveId") > 0 && !truth(item, "isLiveReplay")))) return true;
        if (enabled("feed-stories", false) && truth(item, "getIsTikTokStory")) return true;
        if (enabled("feed-photos", false) && (legacyPhotos ? truth(item, "isImage") || truth(item, "isPhotoMode") :
                read(item, "getPhotoModeImageInfo") != null || hasItems(item, "getImageInfos"))) return true;
        if (enabled("feed-products", false) && (numeric(item, "getProductsCount") > 0 || hasItems(item, "getProductsInfo"))) return true;
        if (enabled("feed-ai", false) && numeric(read(item, "getAigcInfo"), "getAIGCLabelType") > 0) return true;
        if ((hasList("feed-words") && listed("feed-words", string(item, "getDesc"), true)) ||
            (hasList("feed-languages") && listed("feed-languages", string(item, "getDescLanguage"), false)) ||
            (hasList("feed-regions") && listed("feed-regions", string(item, "getRegion"), false))) return true;
        if (hasList("feed-authors")) {
            Object author = read(item, "getAuthor");
            if (listed("feed-authors", string(author, "getUid"), false) || listed("feed-authors", string(author, "getUniqueId"), false)) return true;
        }
        if (hasList("feed-sounds") && listed("feed-sounds", string(read(item, "getMusic"), "getIdStr"), false)) return true;
        Object video = hasRange("duration") ? read(item, "getVideo") : null;
        Object stats = hasRange("views") || hasRange("likes") ? read(item, "getStatistics") : null;
        return (video != null && outside("duration", numeric(video, "getDuration") / 1000)) ||
            (stats != null && (outside("views", numeric(stats, "getPlayCount")) || outside("likes", numeric(stats, "getDiggCount"))));
    }

    private void installComments() {
        int start = hooks.size();
        boolean filter = false;
        try {
            Class<?> comment = type("com.ss.android.ugc.aweme.comment.model.Comment");
            Class<?> page = type("com.ss.android.ugc.aweme.comment.model.CommentItemList");
            if (hasGetters(comment, "getText", "getUser") && hasGetters(
                    type("com.ss.android.ugc.aweme.profile.model.User"), "getUid", "getUniqueId")) {
                HookBridge.Interceptor interceptor = new HookBridge.Interceptor() {
                    @Override public void after(HookBridge.Invocation call) {
                        if (!current().optBoolean("enabled", true) || call.getThrowable() != null ||
                                !(call.getResult() instanceof List<?>)) return;
                        boolean words = hasList("comment-block");
                        boolean authors = hasList("comment-authors");
                        boolean search = hasList("comment-find");
                        if (!words && !authors && !search) return;
                        List<?> source = (List<?>) call.getResult();
                        List<Object> kept = new ArrayList<>(source.size());
                        for (Object row : source) {
                            try {
                                if (comment.isInstance(row)) {
                                    String body = words || search ? string(row, "getText") : "";
                                    if (words && listed("comment-block", body, true)) continue;
                                    if (search && !listed("comment-find", body, true)) continue;
                                    if (authors) {
                                        Object author = read(row, "getUser");
                                        if (listed("comment-authors", string(author, "getUid"), false) ||
                                            listed("comment-authors", string(author, "getUniqueId"), false)) continue;
                                    }
                                }
                            } catch (Exception ignored) { /* unknown comments remain visible */ }
                            kept.add(row);
                        }
                        if (kept.size() != source.size()) call.returnWith(kept);
                    }
                };
                after(page.getMethod("getItems"), interceptor);
                after(comment.getMethod("getReplyComments"), interceptor);
                filter = true;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            discardHooksSince(start);
        }
        boolean panel = false;
        boolean copy = false;
        try {
            android.content.Context context = host.getContext();
            if (context.getPackageManager().getPackageInfo(context.getPackageName(), 0)
                    .getLongVersionCode() == 2024801030L) {
                CommentPanel hook = new CommentPanel(host.getHostClassLoader(),
                        () -> enabled("comment-full", false));
                after(hook.resize, hook);
                panel = true;
                Method builder = type("X.0w3D").getMethod("LIZ", String.class, String.class, List.class);
                if (Modifier.isStatic(builder.getModifiers()) &&
                        builder.getReturnType() == android.content.ClipData.class) {
                    after(builder, new HookBridge.Interceptor() {
                        @Override public void before(HookBridge.Invocation call) {
                            Object[] args = call.getArguments();
                            if (enabled("comment-copy", false) && args[0] instanceof String &&
                                    args[1] instanceof String && !((String) args[1]).isEmpty()) {
                                args[0] = "";
                                hit();
                            }
                        }
                    });
                    copy = true;
                }
            }
        } catch (android.content.pm.PackageManager.NameNotFoundException | ReflectiveOperationException |
                 RuntimeException | LinkageError ignored) {}
        host.report("comments", panel || filter ? "supported" : "missing", hooks.size() - start);
        String section = "Комментарии";
        setting("comment-full", "Комментарии на весь экран", "Разворачивает панель при следующем открытии комментариев к видео.", section, "toggle", false, panel);
        setting("comment-copy", "Копировать без имени автора", "При копировании из меню комментария оставлять только текст и эмодзи.", section, "toggle", false, copy);
        setting("comment-find", "Показывать только совпадения", "Поиск по тексту загружаемых комментариев и ответов. По одной фразе на строку. Очистите поле, чтобы видеть все.", section, "text", "", filter);
        setting("comment-block", "Скрывать по словам", "Фразы в тексте комментариев и ответов, по одной на строку. Регистр не учитывается.", section, "text", "", filter);
        setting("comment-authors", "Скрывать комментарии авторов", "ID или @имена, по одному на строку. Список действует только в комментариях.", section, "text", "", filter);
    }

    private void installSim() {
        int count = 0;
        for (Method method : TelephonyManager.class.getDeclaredMethods()) {
            String key;
            switch (method.getName()) {
                case "getSimCountryIso": case "getNetworkCountryIso": key = "sim-country"; break;
                case "getSimOperator": case "getNetworkOperator": key = "sim-operator"; break;
                case "getSimOperatorName": case "getNetworkOperatorName": key = "sim-carrier"; break;
                default: continue;
            }
            if (method.getReturnType() != String.class || Modifier.isAbstract(method.getModifiers())) continue;
            after(method, new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    if (!enabled("sim-enabled", false)) return;
                    String value = text(key);
                    if (key.equals("sim-country") && !value.matches("(?i)[a-z]{2}")) return;
                    if (key.equals("sim-operator") && !value.matches("[0-9]{5,6}")) return;
                    if (!value.isEmpty()) call.returnWith(key.equals("sim-country") ? value.toLowerCase(Locale.ROOT) : value);
                }
            });
            count++;
        }
        host.report("sim", count > 0 ? "supported" : "missing", count);
        setting("app-language", "Язык TikTok",
                "Для интерфейса TikTok после перезапуска. Язык Android, настройки FoxTok и страна SIM сохраняются.",
                "Регион", "text", "auto", language.installed);
        setting("sim-enabled", "Подменять регион SIM", "Меняет клиентские ответы о стране и операторе. IP и серверный регион аккаунта остаются прежними. Требуется перезапуск TikTok.", "Регион", "toggle", false, count > 0);
        setting("sim-country", "Страна SIM", "Двухбуквенный ISO-код: например us. Язык интерфейса не меняется.", "Регион", "country", "us", count > 0);
        setting("sim-operator", "MCC/MNC оператора", "5 или 6 цифр. Должен соответствовать выбранной стране.", "Регион", "operator", "310260", count > 0);
        setting("sim-carrier", "Название оператора", "Название, возвращаемое TikTok вместо реального оператора", "Регион", "text", "T-Mobile", count > 0);
    }

    private void installPrivacy() {
        int clipboard = 0;
        for (Method method : ClipboardManager.class.getDeclaredMethods()) {
            if (!Set.of("getPrimaryClip", "getPrimaryClipDescription", "hasPrimaryClip", "hasText", "getText").contains(method.getName())) continue;
            if (Modifier.isAbstract(method.getModifiers())) continue;
            after(method, new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    if (enabled("privacy-clipboard", false)) { hit(); call.returnWith(method.getReturnType() == boolean.class ? false : null); }
                }
            }); clipboard++;
        }
        setting("privacy-clipboard", "Запретить чтение буфера", "TikTok не получает содержимое буфера. Вставка в TikTok также блокируется; выключите для ручной вставки.", "Приватность", "toggle", false, clipboard > 0);
        int contacts = 0;
        for (Method method : ContentResolver.class.getDeclaredMethods()) {
            if (!method.getName().equals("query") || method.getParameterCount() < 2 || method.getParameterTypes()[0] != Uri.class) continue;
            after(method, new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    if (!enabled("privacy-contacts", false)) return;
                    Object[] args = call.getArguments();
                    if (!(args[0] instanceof Uri)) return;
                    String authority = ((Uri) args[0]).getAuthority();
                    if (!"com.android.contacts".equals(authority) && !"contacts".equals(authority)) return;
                    String[] columns = args[1] instanceof String[] ? (String[]) args[1] : new String[]{"_id", "display_name", "data1", "mimetype"};
                    hit();
                    call.returnWith(new MatrixCursor(columns));
                }
            }); contacts++;
        }
        setting("privacy-contacts", "Не передавать контакты", "Запросы TikTok к адресной книге получают пустой результат", "Приватность", "toggle", false, contacts > 0);
        int apps = 0;
        try {
            Class<?> manager = type("android.app.ApplicationPackageManager");
            for (Method method : manager.getDeclaredMethods()) {
                if (!Set.of("getInstalledApplications", "getInstalledPackages").contains(method.getName()) || !List.class.isAssignableFrom(method.getReturnType())) continue;
                after(method, new HookBridge.Interceptor() {
                    @Override public void after(HookBridge.Invocation call) throws Exception {
                        if (!enabled("privacy-apps", false) || !(call.getResult() instanceof List<?>)) return;
                        hit();
                        List<Object> result = new ArrayList<>();
                        for (Object row : (List<?>) call.getResult()) {
                            if (host.getContext().getPackageName().equals(row.getClass().getField("packageName").get(row))) result.add(row);
                        }
                        call.returnWith(result);
                    }
                }); apps++;
            }
        } catch (ReflectiveOperationException ignored) {}
        setting("privacy-apps", "Ограничить список приложений", "Общие списки установленных пакетов содержат только TikTok. Выбор приложения для отправки сохраняется.", "Приватность", "toggle", false, apps > 0);
        int telemetry = 0;
        try {
            for (Method method : type("com.bytedance.applog.AppLog").getDeclaredMethods()) {
                if (!Set.of("onEvent", "onEventV3", "onMiscEvent", "onInternalEventV3").contains(method.getName()) || method.getReturnType() != void.class) continue;
                after(method, new HookBridge.Interceptor() {
                    @Override public void before(HookBridge.Invocation call) {
                        if (enabled("privacy-applog", false)) call.returnWith(null);
                    }
                }); telemetry++;
            }
        } catch (ClassNotFoundException ignored) {}
        setting("privacy-applog", "Отключить события AppLog", "Блокирует события этого SDK. Может влиять на персонализацию. Не является блокировкой всей телеметрии TikTok.", "Приватность", "toggle", false, telemetry > 0);
        host.report("privacy", "supported", clipboard + contacts + apps + telemetry);
    }

    private void hit() { Integer count = diagnosticHits.get(); if (count != null) diagnosticHits.set(count + 1); }

    private interface Check { boolean run() throws Exception; }
    private void check(JSONArray output, String code, JSONObject values, Check check) {
        try {
            diagnosticConfig.set(new JSONObject().put("enabled", true).put("values", values));
            diagnosticHits.set(0);
            output.put(new JSONObject().put("code", code).put("passed", check.run()));
        } catch (Throwable e) {
            try { output.put(new JSONObject().put("code", code).put("passed", false)); }
            catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
        } finally { diagnosticConfig.remove(); diagnosticHits.remove(); }
    }
    private Object model(String name) throws Exception { return type("com.ss.android.ugc.aweme." + name).getConstructor().newInstance(); }
    private void set(Object target, String name, Class<?> parameter, Object value) throws Exception {
        target.getClass().getMethod(name, parameter).invoke(target, value);
    }
    private boolean feedResult(Object entry, boolean removed) throws Exception {
        Object response = model("feed.model.FeedItemList");
        set(response, "setItems", List.class, new ArrayList<>(Collections.singletonList(entry)));
        return ((List<?>) read(response, "getItems")).isEmpty() == removed;
    }
    private Object track(int side, int bitrate, int codec) throws Exception {
        Object url = type(PlaybackVariants.PACKAGE + "SimUrlModel").getConstructor().newInstance();
        set(url, "setWidth", int.class, side);
        set(url, "setHeight", int.class, side * 16 / 9);
        Object track = type(PlaybackVariants.PACKAGE + "SimBitRate").getConstructor().newInstance();
        set(track, "setPlayAddr", url.getClass(), url);
        set(track, "setBitRate", int.class, bitrate);
        set(track, "setBytevc1", int.class, codec);
        return track;
    }

    private boolean selectedTrack(int expected) throws Exception {
        List<Object> source = new ArrayList<>();
        source.add(track(480, 500000, 0));
        source.add(track(1080, 4000000, 1));
        source.add(track(720, 1500000, 0));
        for (String owner : new String[]{"SimVideo", "SimVideoUrlModel"}) {
            Object player = type(PlaybackVariants.PACKAGE + owner).getConstructor().newInstance();
            set(player, "setBitRate", List.class, source);
            List<?> result = (List<?>) read(player, owner.equals("SimVideo") ? "getRawBitrate" : "getRawBitRate");
            if (source.size() != 3 || result == null) return false;
            if (expected < 0 ? !source.equals(result) : result.size() != 1 || result.get(0) != source.get(expected)) return false;
        }
        return true;
    }

    String diagnose() {
        JSONArray output = new JSONArray();
        try {
            check(output, "feed-ad", new JSONObject(), () -> {
                Object ad = model("feed.model.Aweme"); set(ad, "setAd", boolean.class, true);
                Object raw = model("feed.model.AwemeRawAd"); set(ad, "setAwemeRawAd", raw.getClass(), raw);
                return feedResult(ad, true) && feedResult(model("feed.model.Aweme"), false);
            });
            check(output, "feed-ad-off", new JSONObject().put("feed-ads", false), () -> {
                Object ad = model("feed.model.Aweme"); set(ad, "setAd", boolean.class, true);
                Object raw = model("feed.model.AwemeRawAd"); set(ad, "setAwemeRawAd", raw.getClass(), raw);
                return feedResult(ad, false);
            });
            check(output, "feed-words", new JSONObject().put("feed-words", "foxtok-local-test"), () -> {
                Object entry = model("feed.model.Aweme"); set(entry, "setDesc", String.class, "FOXToK-LOCAL-TEST");
                return feedResult(entry, true) && feedResult(model("feed.model.Aweme"), false);
            });
            check(output, "feed-story", new JSONObject().put("feed-stories", true), () -> {
                Object entry = model("feed.model.Aweme"); set(entry, "setIsTikTokStory", boolean.class, true); return feedResult(entry, true);
            });
            check(output, "feed-duration", new JSONObject().put("feed-duration-max", 10), () -> {
                Object entry = model("feed.model.Aweme"), video = model("feed.model.Video");
                set(video, "setDuration", double.class, 12000d); set(entry, "setVideo", video.getClass(), video); return feedResult(entry, true);
            });
            check(output, "feed-region", new JSONObject().put("feed-regions", "ru"), () -> {
                Object entry = model("feed.model.Aweme"); set(entry, "setRegion", String.class, "RU"); return feedResult(entry, true);
            });
            check(output, "feed-author", new JSONObject().put("feed-authors", "@foxtok_local_test"), () -> {
                Object entry = model("feed.model.Aweme"), author = model("profile.model.User");
                set(author, "setUniqueId", String.class, "foxtok_local_test"); set(entry, "setAuthor", author.getClass(), author); return feedResult(entry, true);
            });
            check(output, "feed-live", new JSONObject().put("feed-live", true), () -> {
                Object entry = model("feed.model.Aweme");
                set(entry, "setAwemeType", int.class, 101);
                return feedResult(entry, true) && feedResult(model("feed.model.Aweme"), false);
            });
            check(output, "feed-photos", new JSONObject().put("feed-photos", true), () -> {
                Object entry = model("feed.model.Aweme");
                set(entry, "setImageInfos", List.class, Collections.singletonList(model("feed.model.ImageInfo")));
                return feedResult(entry, true) && feedResult(model("feed.model.Aweme"), false);
            });
            check(output, "feed-products", new JSONObject().put("feed-products", true), () -> {
                Object entry = model("feed.model.Aweme");
                set(entry, "setProductsCount", int.class, 1);
                return feedResult(entry, true) && feedResult(model("feed.model.Aweme"), false);
            });
            check(output, "feed-tako", new JSONObject().put("feed-tako", true), () -> {
                Object entry = model("feed.model.Aweme");
                Object bubble = model("feed.model.search.TakoBubbleInfo");
                set(entry, "setTakoBubbleInfo", bubble.getClass(), bubble);
                return read(entry, "getTakoBubbleInfo") == null && diagnosticHits.get() == 1;
            });
            for (boolean trim : new boolean[]{true, false}) {
                check(output, trim ? "comment-copy" : "comment-copy-off", new JSONObject().put("comment-copy", trim), () -> {
                    Method builder = type("X.0w3D").getMethod("LIZ", String.class, String.class, List.class);
                    String body = "Привет 🦊 @друг";
                    android.content.ClipData clip = (android.content.ClipData) builder.invoke(null,
                            "@author: ", body, Collections.emptyList());
                    String expected = trim ? body : "@author: " + body;
                    return clip != null && clip.getItemCount() == 1 &&
                            expected.contentEquals(clip.getItemAt(0).getText()) && diagnosticHits.get() == (trim ? 1 : 0);
                });
            }
            check(output, "comment-text", new JSONObject().put("comment-block", "спам\nреклама"), () ->
                    commentFilter("РекЛама", "Обычный ответ", false));
            check(output, "comment-find", new JSONObject().put("comment-find", "лето\nзима"), () ->
                    commentFilter("Осень", "ЗимА в городе", false));
            check(output, "comment-author", new JSONObject().put("comment-authors", "@foxtok_test"), () ->
                    commentFilter("Текст", "Ответ", true));
            check(output, "feed-seen", new JSONObject().put("feed-seen", true), () -> {
                testSeen.set(new FeedInfo.Seen());
                try {
                    Object original = model("feed.model.Aweme");
                    Object duplicate = model("feed.model.Aweme");
                    set(original, "setAid", String.class, "1000001");
                    set(duplicate, "setAid", String.class, "1000001");
                    history().record(string(original, "getAid"), original);
                    if (!feedResult(original, false) || !feedResult(duplicate, true)) return false;
                    for (int i = 0; i < 500; i++) history().record(Integer.toString(i), original);
                    return feedResult(duplicate, false);
                } finally { testSeen.remove(); }
            });
            check(output, "info-region", new JSONObject().put("info-region", true), () -> {
                Object entry = model("feed.model.Aweme");
                set(entry, "setRegion", String.class, "FR");
                if (!details(entry).isEmpty()) return false;
                Object author = model("profile.model.User");
                set(entry, "setAuthor", author.getClass(), author);
                set(author, "setCountry", String.class, "gb");
                set(author, "setRegion", String.class, "ZZ");
                if (!details(entry).equals("Автор GB")) return false;
                set(author, "setRegion", String.class, "JP");
                return details(entry).equals("Автор JP");
            });
            check(output, "info-date", new JSONObject().put("info-date", true), () -> {
                Object entry = model("feed.model.Aweme");
                if (!details(entry).isEmpty()) return false;
                set(entry, "setCreateTime", long.class, 1704110400L);
                String date = new java.text.SimpleDateFormat("dd.MM.yyyy", Locale.ROOT)
                        .format(new java.util.Date(1704110400000L));
                return details(entry).equals(date);
            });
            check(output, "info-counts", new JSONObject().put("info-counts", true), () -> {
                Object entry = model("feed.model.Aweme");
                Object stats = model("feed.model.AwemeStatistics");
                set(stats, "setPlayCount", long.class, 12345678901L);
                set(stats, "setDiggCount", long.class, 12345L);
                set(stats, "setShareCount", long.class, -1L);
                set(stats, "setCommentCount", long.class, 23L);
                set(entry, "setStatistics", stats.getClass(), stats);
                String data = details(entry);
                return data.contains("12345678901") && data.contains("Лайки 12345")
                        && data.contains("Комментарии 23") && !data.contains("Поделились");
            });
            check(output, "player-quality", new JSONObject().put("player-quality", "720"), () -> selectedTrack(2));
            check(output, "player-codec", new JSONObject().put("player-codec", "bytevc1"), () -> selectedTrack(1));
            check(output, "player-bitrate", new JSONObject().put("player-bitrate", 500), () -> selectedTrack(0));
            check(output, "player-auto", new JSONObject(), () -> selectedTrack(-1));
            for (String behavior : new String[]{"auto", "pause", "next"}) {
                check(output, "end-" + behavior, new JSONObject().put("player-end", behavior), () -> {
                    Object item = model("feed.model.Aweme"), video = model("feed.model.Video");
                    set(item, "setAid", String.class, "clip");
                    set(item, "setVideo", video.getClass(), video);
                    PlaybackEnd.Action expected = "pause".equals(behavior) ? PlaybackEnd.Action.PAUSE :
                            "next".equals(behavior) ? PlaybackEnd.Action.NEXT : PlaybackEnd.Action.KEEP;
                    if (!end.check(item, "clip", 2, expected) || !end.check(item, "previous", 2, PlaybackEnd.Action.KEEP)
                            || !end.check(item, "clip", 1, "auto".equals(behavior)
                                    ? PlaybackEnd.Action.KEEP : PlaybackEnd.Action.PAUSE)) return false;
                    set(item, "setAd", boolean.class, true);
                    Object raw = model("feed.model.AwemeRawAd");
                    set(item, "setAwemeRawAd", raw.getClass(), raw);
                    return end.check(item, "clip", 2, PlaybackEnd.Action.KEEP);
                });
            }
            check(output, "player-resume", new JSONObject().put("player-resume", true), () -> {
                PlaybackPositions memory = new PlaybackPositions();
                testPositions.set(memory);
                try {
                    Object item = model("feed.model.Aweme");
                    Object video = model("feed.model.Video");
                    String id = "foxtok_local_resume";
                    set(item, "setAid", String.class, id);
                    set(video, "setDuration", double.class, 60000d);
                    set(item, "setVideo", video.getClass(), video);
                    Method lookup = type("X.06Fa").getMethod("LIZJ", item.getClass(), String.class, String.class);
                    memory.remember(id, 13750L, 60000L);
                    if (!Long.valueOf(13750L).equals(lookup.invoke(null, item, "homepage_hot", "tryPlay-ctrler"))) return false;
                    memory.remember(id, 59000L, 60000L);
                    return Long.valueOf(0).equals(lookup.invoke(null, item, "homepage_hot", "tryPlay-ctrler")) &&
                            diagnosticHits.get() == 1;
                } finally { testPositions.remove(); }
            });
            check(output, "player-seek", new JSONObject().put("player-seek", true), () -> {
                Object item = model("feed.model.Aweme");
                Method visible = type("X.052a").getMethod("LIZJ", item.getClass());
                if (Boolean.TRUE.equals(visible.invoke(null, item))) return false;
                Object video = model("feed.model.Video");
                set(item, "setVideo", video.getClass(), video);
                return Boolean.TRUE.equals(visible.invoke(null, item)) && diagnosticHits.get() > 0;
            });
            for (String scenario : new String[]{"show", "hide", "empty", "stale", "auto"}) {
                String mode = scenario.equals("empty") || scenario.equals("stale") ? "show" : scenario;
                int hits = scenario.equals("show") || scenario.equals("hide") ? 1 : 0;
                check(output, "preview-" + scenario, new JSONObject().put("player-preview", mode),
                        () -> preview.exercise(scenario) && diagnosticHits.get() == hits);
            }
            for (String choice : new String[]{"once", "remember", "auto"}) {
                check(output, "background-" + choice, new JSONObject().put("player-background", choice), () -> {
                    Class<?> modes = type("X.06Ch");
                    int mode = (int) modes.getMethod("LIZ").invoke(null);
                    if ("auto".equals(choice)) return diagnosticHits.get() == 0;
                    boolean single = "once".equals(choice);
                    return mode == (single ? 1 : 2) && (boolean) modes.getMethod("LIZIZ").invoke(null) &&
                            (boolean) modes.getMethod("LIZJ").invoke(null) == single &&
                            (boolean) modes.getMethod("LIZLLL").invoke(null) != single && diagnosticHits.get() >= 4;
                });
            }
            for (boolean block : new boolean[]{true, false}) {
                check(output, block ? "ttm-private" : "ttm-original", new JSONObject().put("privacy-ttm", block), () -> {
                    Class<?> core = type("com.tiktok.ttm.TTMCore");
                    Class<?> cfg = type("com.tiktok.ttm.TTMCore$Config");
                    Object settings = cfg.getConstructor().newInstance();
                    java.lang.reflect.Field report = cfg.getDeclaredField("reportEnable");
                    report.setAccessible(true);
                    Method flags = core.getDeclaredMethod("generateCommonCfg", cfg);
                    flags.setAccessible(true);
                    Object instance = core.getMethod("getInstance").invoke(null);
                    report.setBoolean(settings, false);
                    long base = (long) flags.invoke(instance, settings);
                    report.setBoolean(settings, true);
                    long actual = (long) flags.invoke(instance, settings);
                    return base != 0 && (base & TTM_REPORT) == 0 && report.getBoolean(settings) &&
                            actual == (block ? base : base | TTM_REPORT) && diagnosticHits.get() == (block ? 2 : 0);
                });
            }
            check(output, "player-fallback", new JSONObject().put("player-codec", "bytevc1").put("player-bitrate", 500), () -> selectedTrack(-1));
            check(output, "export-scope", new JSONObject(), downloads::checkScope);
            for (String scenario : new String[]{"on", "mask", "off", "denied", "hidden", "blocked",
                    "required", "missing", "same", "share", "mute", "drm"}) {
                check(output, "clean-" + scenario, new JSONObject().put("download-clean", !scenario.equals("off")),
                        () -> cleanDownload.exercise(scenario));
            }
            check(output, "search-private", new JSONObject().put("search-private", true),
                    () -> options.exercise("search-private") && diagnosticHits.get() == 2);
            check(output, "comment-voice", new JSONObject().put("comment-voice", true),
                    () -> options.exercise("comment-voice") && diagnosticHits.get() == 1);
            for (String key : new String[]{"comment-photo", "comment-sticker"}) {
                for (String choice : new String[]{"show", "hide"}) {
                    check(output, key + "-" + choice, new JSONObject().put(key, choice), () ->
                            editor.checkEntry("comment-photo".equals(key), "show".equals(choice))
                                    && diagnosticHits.get() == 1);
                }
            }
            for (int target : new int[]{4000, 10000}) {
                check(output, "comment-" + target, new JSONObject().put("comment-length", Integer.toString(target)),
                        () -> editor.checkLimit(target) && diagnosticHits.get() == 1);
            }
            for (String protocol : new String[]{"http", "socks5"}) {
                check(output, "proxy-" + protocol, new JSONObject().put("proxy-enabled", true)
                        .put("proxy-type", protocol).put("proxy-address", "example.org:1080"),
                        () -> proxy.check(host.getContext(), protocol.equals("socks5")));
            }
            check(output, "nav-top", new JSONObject().put("nav-shop", true).put("nav-stem", true),
                    () -> navigation.checkTop(true));
            check(output, "nav-original", new JSONObject(), () -> navigation.checkTop(false));
            check(output, "nav-bottom", new JSONObject().put("nav-shop", true).put("nav-inbox", true)
                    .put("nav-publish", true), navigation::checkBottom);
            check(output, "export-source", new JSONObject(), () ->
                    MediaExport.valid(Uri.parse("content://media/external_primary/video/media/123"), true) &&
                    MediaExport.valid(Uri.parse("content://media/external/images/media/43"), false) &&
                    !MediaExport.valid(Uri.parse("content://media/external/images/media/43"), true) &&
                    !MediaExport.valid(Uri.parse("content://other/external/images/media/43"), false) &&
                    !MediaExport.valid(Uri.parse("file:///sdcard/DCIM/a.mp4"), true) &&
                    MediaExport.segment("../../").equals("FoxTok") && MediaExport.segment("Мои 42").equals("Мои 42"));
            for (String key : new String[]{"feed-no-refresh", "upload-hd", "privacy-relay", "privacy-live-relay"}) {
                check(output, key, new JSONObject().put(key, true), () ->
                        options.exercise(key) && diagnosticHits.get() == 1);
            }
            for (String choice : new String[]{"ru", "en", "auto"}) {
                check(output, "language-" + choice, new JSONObject().put("app-language", choice),
                        () -> language.exercise(host.getContext(), choice) &&
                                diagnosticHits.get() == ("auto".equals(choice) ? 0 : 2));
            }
            check(output, "sim-country", new JSONObject().put("sim-enabled", true).put("sim-country", "nl"), () ->
                "nl".equals(host.getContext().getSystemService(TelephonyManager.class).getSimCountryIso()));
            check(output, "sim-operator", new JSONObject().put("sim-enabled", true).put("sim-operator", "20408"), () ->
                "20408".equals(host.getContext().getSystemService(TelephonyManager.class).getSimOperator()));
            check(output, "clipboard", new JSONObject().put("privacy-clipboard", true), () ->
                host.getContext().getSystemService(ClipboardManager.class).getPrimaryClip() == null && diagnosticHits.get() > 0);
            check(output, "contacts", new JSONObject().put("privacy-contacts", true), () -> {
                try (android.database.Cursor cursor = host.getContext().getContentResolver().query(
                    android.provider.ContactsContract.Contacts.CONTENT_URI, new String[]{"_id"}, null, null, null)) {
                    return cursor != null && cursor.getCount() == 0 && diagnosticHits.get() > 0;
                }
            });
            check(output, "installed-apps", new JSONObject().put("privacy-apps", true), () -> {
                List<android.content.pm.PackageInfo> packages = host.getContext().getPackageManager().getInstalledPackages(0);
                for (android.content.pm.PackageInfo info : packages) if (!host.getContext().getPackageName().equals(info.packageName)) return false;
                return diagnosticHits.get() > 0;
            });
            check(output, "clean-links", new JSONObject(), () -> {
                String video = "https://www.tiktok.com/@fox/video/123";
                String profile = "https://www.tiktok.com/@fox";
                String other = "https://www.tiktok.com.example.org/@fox/video/123?utm_source=copy";
                return (video + "?lang=en%2DUS#tag").equals(ShareLinks.clean(
                        video + "?utm_source=copy&lang=en%2DUS&%5Fr=1#tag", false))
                        && profile.equals(ShareLinks.clean(profile + "?share_link_id=1", true))
                        && (profile + "?share_link_id=1").equals(ShareLinks.clean(profile + "?share_link_id=1", false))
                        && other.equals(ShareLinks.clean(other, true));
            });
            check(output, "browser-policy", new JSONObject(), () ->
                    BrowserLinks.externalWebsite("https://example.org/page?q=video")
                    && !BrowserLinks.externalWebsite("https://www.tiktok.com/@fox")
                    && !BrowserLinks.externalWebsite("https://www.tiktok.com./@fox")
                    && !BrowserLinks.externalWebsite("https://accounts.example.org/auth")
                    && !BrowserLinks.externalWebsite("https://accounts.example.org/oauth/authorize")
                    && !BrowserLinks.externalWebsite("https://example.org/next?redirect_uri=foxtok%3A%2F%2Fdone")
                    && !BrowserLinks.externalWebsite("intent://example.org/page")
                    && !BrowserLinks.externalWebsite("https://user:password@example.org/"));
        } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
        return output.toString();
    }

    private boolean commentFilter(String first, String second, boolean author) throws Exception {
        Object page = model("comment.model.CommentItemList");
        Object parent = model("comment.model.Comment");
        Object hidden = model("comment.model.Comment");
        Object visible = model("comment.model.Comment");
        set(hidden, "setText", String.class, first);
        set(visible, "setText", String.class, second);
        if (author) {
            Object user = model("profile.model.User");
            set(user, "setUniqueId", String.class, "FoxTok_Test");
            set(hidden, "setUser", user.getClass(), user);
        }
        List<?> original = java.util.Arrays.asList(hidden, visible);
        set(page, "setItems", List.class, original);
        set(parent, "setReplyComments", List.class, original);
        List<?> comments = (List<?>) read(page, "getItems");
        List<?> replies = (List<?>) read(parent, "getReplyComments");
        return comments.size() == 1 && replies.size() == 1 &&
                comments.get(0) == visible && replies.get(0) == visible && original.size() == 2;
    }

    @Override public void close() {
        end.close();
        downloads.close();
        proxy.close();
        info.close();
        seen.clear();
        positions.clear();
        pip.clear(null);
        for (HookBridge.Handle hook : hooks) hook.remove();
        hooks.clear();
        pendingBrowsers.clear();
    }
}

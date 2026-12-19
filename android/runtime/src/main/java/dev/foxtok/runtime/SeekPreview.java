package dev.foxtok.runtime;

import dev.foxtok.bootstrap.FeatureHost;
import dev.foxtok.bootstrap.HookBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/** Use the native portrait controller and decoder. Leave other readers of the experiment alone. */
final class SeekPreview {
    private final Supplier<String> preference;
    private final FeedEnd.ClipId id;
    private final Runnable hit;
    private final ThreadLocal<Scope> active = new ThreadLocal<>();
    private Class<?> item, video, sheet;
    private Method gate, clip, duration, sheets;
    private Field playing, bound, urls, uris, columns, rows, width, height, seconds, step;
    boolean installed;

    private static final class Scope {
        final Scope parent;
        final String mode;
        final Object entry, source;
        Scope(Scope parent, String mode, Object entry, Object source) {
            this.parent = parent;
            this.mode = mode;
            this.entry = entry;
            this.source = source;
        }
    }

    SeekPreview(Supplier<String> preference, FeedEnd.ClipId id, Runnable hit) {
        this.preference = preference;
        this.id = id;
        this.hit = hit;
    }

    private static Field field(Class<?> owner, String name, Class<?> type) throws NoSuchFieldException {
        Field f = owner.getField(name);
        if (f.getType() != type || Modifier.isStatic(f.getModifiers())) throw new NoSuchFieldException(name);
        return f;
    }

    void install(FeatureHost host, List<HookBridge.Handle> hooks) {
        int start = hooks.size();
        try {
            ClassLoader loader = host.getHostClassLoader();
            String base = "com.ss.android.ugc.aweme.feed.model.";
            item = loader.loadClass(base + "Aweme");
            video = loader.loadClass(base + "Video");
            sheet = loader.loadClass(base + "BigThumb");
            Class<?> controller = loader.loadClass("X.050f");
            playing = field(controller, "LLJLL", item);
            bound = field(controller, "LLJZ", item);
            field(controller, "LLLLII", loader.loadClass("X.0Ddu"));
            clip = item.getMethod("getVideo");
            duration = video.getMethod("getDuration");
            sheets = video.getMethod("getBigThumbs");
            urls = field(sheet, "imgUrls", List.class);
            uris = field(sheet, "imgUris", List.class);
            columns = field(sheet, "imgXLen", long.class);
            rows = field(sheet, "imgYLen", long.class);
            width = field(sheet, "imgXSize", long.class);
            height = field(sheet, "imgYSize", long.class);
            seconds = field(sheet, "duration", double.class);
            step = field(sheet, "interval", double.class);
            Method check = controller.getMethod("LJI");
            gate = loader.loadClass("X.052S").getMethod("LIZIZ", long.class, String.class);
            if (Modifier.isStatic(check.getModifiers()) || !Modifier.isStatic(gate.getModifiers()) ||
                    check.getReturnType() != boolean.class || gate.getReturnType() != boolean.class ||
                    clip.getReturnType() != video || duration.getReturnType() != int.class ||
                    sheets.getReturnType() != List.class) return;

            hooks.add(host.getHooks().hook(check, new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    String mode = preference.get();
                    if ("auto".equals(mode) && active.get() == null) return;
                    Object current = null, source = null;
                    try {
                        current = playing.get(call.getReceiver());
                        source = bound.get(call.getReceiver());
                    } catch (IllegalAccessException | RuntimeException ignored) { mode = "auto"; }
                    active.set(new Scope(active.get(), mode, current, source));
                }
                @Override public void after(HookBridge.Invocation call) { leave(); }
            }));
            hooks.add(host.getHooks().hook(gate, new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    Scope scope = active.get();
                    if (scope == null || call.getThrowable() != null || "auto".equals(scope.mode)) return;
                    try {
                        String aid = id.regularId(scope.entry);
                        if (aid == null || aid.isEmpty()) return;
                        if ("hide".equals(scope.mode)) {
                            call.returnWith(false);
                        } else if ("show".equals(scope.mode)) {
                            if (!aid.equals(id.regularId(scope.source))) return;
                            Object source = clip.invoke(scope.source);
                            long millis = (long) call.getArguments()[0];
                            if (millis <= 0 || millis != (int) duration.invoke(source) || !valid(source)) return;
                            call.returnWith(true);
                        } else return;
                        hit.run();
                    } catch (Exception | LinkageError ignored) { /* keep the core decision */ }
                }
            }));
            installed = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            while (hooks.size() > start) hooks.remove(hooks.size() - 1).remove();
        }
    }

    private void leave() {
        Scope scope = active.get();
        if (scope == null || scope.parent == null) active.remove();
        else active.set(scope.parent);
    }

    static boolean geometry(long x, long y, long w, long h, double length, double interval) {
        return x > 0 && y > 0 && w > 0 && h > 0 && x <= Integer.MAX_VALUE / w && y <= Integer.MAX_VALUE / h &&
                x <= Integer.MAX_VALUE / y && interval > 0 && Double.isFinite(interval) &&
                length > 0 && Double.isFinite(length) && length / interval <= Integer.MAX_VALUE;
    }

    static boolean addresses(List<?> links, List<?> names) {
        if (links == null || links.isEmpty() || names == null || names.size() != links.size()) return false;
        for (int i = 0; i < links.size(); i++) {
            Object link = links.get(i), name = names.get(i);
            if (!(link instanceof String) || !(name instanceof String) || ((String) name).trim().isEmpty()) return false;
            try {
                URI uri = URI.create((String) link);
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
                    return false;
            } catch (IllegalArgumentException invalid) { return false; }
        }
        return true;
    }

    private boolean valid(Object source) throws ReflectiveOperationException {
        List<?> list = (List<?>) sheets.invoke(source);
        if (list == null || list.isEmpty()) return false;
        for (Object s : list) {
            if (!sheet.isInstance(s) || !geometry(columns.getLong(s), rows.getLong(s),
                    width.getLong(s), height.getLong(s), seconds.getDouble(s), step.getDouble(s)) ||
                    !addresses((List<?>) urls.get(s), (List<?>) uris.get(s))) return false;
        }
        return true;
    }

    // Exercise the scene gate directly with synthetic models. No renderer, file or network work.
    boolean exercise(String scenario) throws Exception {
        if (!installed || active.get() != null) return false;
        Object entry = item.getConstructor().newInstance(), source = video.getConstructor().newInstance();
        item.getMethod("setAid", String.class).invoke(entry, "fox-preview");
        item.getMethod("setVideo", video).invoke(entry, source);
        video.getMethod("setDuration", double.class).invoke(source, 12000.0);
        Object s = sheet.getConstructor().newInstance();
        urls.set(s, Collections.singletonList("https://example.invalid/preview.jpg"));
        uris.set(s, Collections.singletonList("preview.jpg"));
        columns.setLong(s, 2); rows.setLong(s, 1);
        width.setLong(s, 32); height.setLong(s, 48);
        seconds.setDouble(s, 12.0); step.setDouble(s, 6.0);
        if (!"empty".equals(scenario))
            video.getMethod("setBigThumbs", List.class).invoke(source, Collections.singletonList(s));
        String scene = "fox-preview-test";
        boolean original = (boolean) gate.invoke(null, 12000L, scene);
        active.set(new Scope(null, preference.get(), entry, "stale".equals(scenario) ? null : entry));
        try {
            boolean actual = (boolean) gate.invoke(null, 12000L, scene);
            if (actual != ("show".equals(scenario) || (!"hide".equals(scenario) && original))) return false;
        } finally { leave(); }
        return (boolean) gate.invoke(null, 12000L, scene) == original;
    }
}

package dev.foxtok.runtime;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import dev.foxtok.bootstrap.FeatureHost;
import dev.foxtok.bootstrap.HookBridge;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/** Only gallery writes made inside the three confirmed 48.1.3 save operations. */
final class DownloadHooks {
    private enum Path { SLIDES, COMPILE, VIDEO }
    private static final class Save {
        final Path path;
        Uri created;
        Save(Path path) { this.path = path; }
    }
    private final ThreadLocal<ArrayDeque<Save>> active = new ThreadLocal<>();
    private final CoreOptions.Policy policy;
    private final Function<String, String> text;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64), r -> new Thread(r, "FoxTok media"));
    private final AtomicBoolean warning = new AtomicBoolean();
    private Context context;
    boolean installed;

    DownloadHooks(CoreOptions.Policy policy, Function<String, String> text) {
        this.policy = policy;
        this.text = text;
    }

    private static Method method(Class<?> owner, String name, boolean isStatic, Class<?> type,
                                 Class<?>... params) throws NoSuchMethodException {
        Method m = owner.getDeclaredMethod(name, params);
        if (m.getReturnType() != type || Modifier.isStatic(m.getModifiers()) != isStatic ||
                Modifier.isAbstract(m.getModifiers()) || Modifier.isNative(m.getModifiers()))
            throw new NoSuchMethodException(name);
        return m;
    }

    private HookBridge.Interceptor scope(Path path) {
        return new HookBridge.Interceptor() {
            @Override public void before(HookBridge.Invocation call) {
                ArrayDeque<Save> stack = active.get();
                if (stack == null) active.set(stack = new ArrayDeque<>());
                stack.push(new Save(path));
            }
            @Override public void after(HookBridge.Invocation call) {
                ArrayDeque<Save> stack = active.get();
                if (stack == null) return;
                stack.pop();
                if (stack.isEmpty()) active.remove();
            }
        };
    }

    private Save current() {
        ArrayDeque<Save> stack = active.get();
        return stack == null ? null : stack.peek();
    }

    void install(FeatureHost host, List<HookBridge.Handle> hooks) {
        if (Build.VERSION.SDK_INT < 29) return;
        int start = hooks.size();
        context = host.getContext().getApplicationContext();
        if (context == null) context = host.getContext();
        ClassLoader loader = host.getHostClassLoader();
        HookBridge bridge = host.getHooks();
        try {
            Class<?> compile = loader.loadClass("Y.ACallableS21S1000000_32_I1");
            hooks.add(bridge.hook(method(compile, "call$0", true, Object.class, compile), scope(Path.COMPILE)));
            hooks.add(bridge.hook(method(loader.loadClass("X.0WgJ"), "invokeSuspend", false, Object.class,
                    Object.class), scope(Path.SLIDES)));
            hooks.add(bridge.hook(method(loader.loadClass("X.0m5e"), "call", false, Object.class), scope(Path.VIDEO)));
            hooks.add(bridge.hook(method(loader.loadClass("X.08zV"), "LJJIJIL", true, Uri.class, Context.class,
                    String.class, String.class, boolean.class, String.class, int.class), new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    Save save = current();
                    if (save == null || save.path == Path.VIDEO || call.getThrowable() != null) return;
                    boolean video = Boolean.TRUE.equals(call.getArguments()[3]);
                    if (video == (save.path == Path.COMPILE)) enqueue((Uri) call.getResult(), video);
                }
            }));
            hooks.add(bridge.hook(method(loader.loadClass("X.018x"), "LIZLLL", true, Uri.class, Context.class,
                    String.class), new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    Save save = current();
                    if (save != null && save.path == Path.VIDEO && call.getThrowable() == null)
                        save.created = (Uri) call.getResult();
                }
            }));
            // The video writer resolves the exact new Uri after the stream copy. Existing
            // items, failed copies and unrelated gallery lookups cannot start an export.
            hooks.add(bridge.hook(method(loader.loadClass("X.01Fc"), "LIZ", true, String.class, Context.class,
                    Uri.class), new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    Save save = current();
                    if (save == null || save.created == null || call.getThrowable() != null ||
                            !save.created.equals(call.getArguments()[1])) return;
                    Uri source = save.created;
                    save.created = null;
                    enqueue(source, true);
                }
            }));
            installed = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            while (hooks.size() > start) hooks.remove(hooks.size() - 1).remove();
        }
    }

    private boolean on(String id) { return policy.enabled("export-" + id, false); }

    private void enqueue(Uri source, boolean video) {
        if (!MediaExport.valid(source, video)) return;
        String kind = video ? "video" : "photo";
        boolean copy = on(kind), audio = video && on("audio"), cover = video && on("cover");
        if (!copy && !audio && !cover) return;
        String folder = text.apply("export-folder"), name = text.apply("export-name");
        String prefix = text.apply("export-prefix"), quality = text.apply("export-quality");
        try {
            worker.execute(() -> {
                try {
                    MediaExport export = new MediaExport(context, source, video, folder, name, prefix, uri -> {});
                    if (copy && on(kind)) attempt(export::copy);
                    if (audio && on("audio")) attempt(export::audio);
                    if (cover && on("cover")) attempt(() -> export.cover(
                            Math.max(50, Math.min(100, Integer.parseInt(quality)))));
                } catch (IOException | RuntimeException e) { warn(); }
            });
        } catch (RejectedExecutionException full) { warn(); }
    }

    private interface Action { void run() throws IOException; }
    private void attempt(Action action) {
        if (worker.isShutdown()) return;
        try { action.run(); } catch (IOException | RuntimeException e) { warn(); }
    }

    private void warn() {
        if (worker.isShutdown() || !warning.compareAndSet(false, true)) return;
        Handler handler = new Handler(Looper.getMainLooper());
        handler.post(() -> {
            try {
                Toast.makeText(context, "FoxTok не смог экспортировать часть файлов. Проверьте формат и свободное место.",
                        Toast.LENGTH_LONG).show();
            } catch (RuntimeException ignored) {}
        });
        handler.postDelayed(() -> warning.set(false), 5000);
    }

    boolean checkScope() {
        if (!installed || current() != null) return false;
        HookBridge.Interceptor slides = scope(Path.SLIDES), video = scope(Path.VIDEO);
        try {
            slides.before(null);
            video.before(null);
            if (current().path != Path.VIDEO) return false;
            video.after(null);
            if (current().path != Path.SLIDES) return false;
            slides.after(null);
            return current() == null;
        } catch (Throwable ignored) { return false; }
        finally { active.remove(); }
    }

    void close() { worker.shutdownNow(); }
}

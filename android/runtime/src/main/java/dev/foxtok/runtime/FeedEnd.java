package dev.foxtok.runtime;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import dev.foxtok.bootstrap.FeatureHost;
import dev.foxtok.bootstrap.HookBridge;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.function.Supplier;

/** Keep completion scoped to the active 48.1.3 feed, leaving native looping elsewhere alone. */
final class FeedEnd implements AutoCloseable {
    interface ClipId { String regularId(Object entry) throws Exception; }
    private final ClipId id;
    private final Supplier<String> mode;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Method current, context, panel, pager, page, adapter, count, expected, state, next, pause, attached;
    private Class<?> home;
    private volatile boolean closed;
    boolean installed;

    FeedEnd(ClipId id, Supplier<String> mode) {
        this.id = id;
        this.mode = mode;
    }

    private static Method method(Class<?> type, String name, Class<?> result, Class<?>... args)
            throws NoSuchMethodException {
        Method found = type.getMethod(name, args);
        if (Modifier.isStatic(found.getModifiers()) || found.getReturnType() != result)
            throw new NoSuchMethodException(name);
        return found;
    }

    void install(FeatureHost host, List<HookBridge.Handle> hooks) {
        try {
            ClassLoader loader = host.getHostClassLoader();
            String feed = "com.ss.android.ugc.aweme.feed.";
            Class<?> controller = loader.loadClass(feed + "controller.PlayerController");
            Class<?> list = loader.loadClass(feed + "panel.IBaseListFragmentPanel");
            Class<?> view = loader.loadClass("com.ss.android.ugc.aweme.common.widget.VerticalViewPager");
            Class<?> pages = loader.loadClass("androidx.viewpager.widget.PagerAdapter");
            home = loader.loadClass(FeedPip.MAIN);
            if (!View.class.isAssignableFrom(view) || !Activity.class.isAssignableFrom(home)) return;
            current = method(controller, "LLJJ", loader.loadClass(feed + "model.Aweme"));
            context = method(controller, "getContext", android.content.Context.class);
            attached = method(controller, "LLIL", boolean.class);
            panel = method(controller, "LJJIJIIJI", list);
            pager = method(list, "LLIIZ", view);
            page = method(view, "getCurrentItem", int.class);
            expected = method(view, "getExpectedAdapterCount", int.class);
            state = method(view, "getScrollState", int.class);
            adapter = method(view, "getAdapter", pages);
            count = method(pages, "getCount", int.class);
            next = method(view, "setCurrentItemWithDefaultVelocity", void.class, int.class);
            pause = method(controller, "pauseVideo", void.class);
            Method completed = method(controller, "onPlayCompleted", void.class, String.class);
            hooks.add(host.getHooks().hook(completed, new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    if (closed || call.getThrowable() != null) return;
                    String behavior = mode.get();
                    if (!"next".equals(behavior) && !"pause".equals(behavior)) return;
                    Object player = call.getReceiver();
                    String ended = (String) call.getArguments()[0];
                    if (ended == null || ended.isEmpty()) return;
                    if (Looper.myLooper() == main.getLooper()) schedule(player, ended, behavior);
                    else main.post(() -> schedule(player, ended, behavior));
                }
            }));
            installed = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
    }

    private View visiblePage(Object player) throws ReflectiveOperationException {
        if (closed || !(boolean) attached.invoke(player)) return null;
        Object window = context.invoke(player);
        if (!home.isInstance(window)) return null;
        Activity activity = (Activity) window;
        if (activity.isFinishing() || activity.isDestroyed() || !activity.hasWindowFocus()
                || activity.isInPictureInPictureMode()) return null;
        Object parent = panel.invoke(player);
        if (parent == null) return null;
        View view = (View) pager.invoke(parent);
        if (view == null || !view.isAttachedToWindow() || !view.isShown() || !view.hasWindowFocus()
                || (int) state.invoke(view) != 0 || view.getAlpha() <= 0f) return null;
        Rect visible = new Rect();
        if (!view.getGlobalVisibleRect(visible) || visible.width() < view.getWidth() * .8f
                || visible.height() < view.getHeight() * .8f) return null;
        return view;
    }

    private void schedule(Object player, String ended, String behavior) {
        try {
            View view = visiblePage(player);
            if (view == null || !ended.equals(id.regularId(current.invoke(player)))) return;
            int position = (int) page.invoke(view);
            Object source = adapter.invoke(view);
            if (source == null) return;
            // Allow the host's own completion listeners and manual swipes to move first.
            main.postDelayed(() -> {
                try {
                    if (closed || !behavior.equals(mode.get()) || visiblePage(player) != view
                            || source != adapter.invoke(view)) return;
                    int index = (int) page.invoke(view);
                    PlaybackEnd.Action action = PlaybackEnd.decide(behavior, ended,
                            id.regularId(current.invoke(player)), position, index,
                            (int) expected.invoke(view), (int) count.invoke(source), (int) state.invoke(view));
                    if (action == PlaybackEnd.Action.PAUSE) pause.invoke(player);
                    if (action == PlaybackEnd.Action.NEXT) next.invoke(view, index + 1);
                } catch (Exception | LinkageError ignored) { /* released or replaced player */ }
            }, 100);
        } catch (Exception | LinkageError ignored) { /* no usable feed */ }
    }

    boolean check(Object entry, String ended, int count, PlaybackEnd.Action expectedAction) throws Exception {
        return installed && PlaybackEnd.decide(mode.get(), ended, id.regularId(entry), 0, 0, count, count, 0)
                == expectedAction;
    }

    @Override public void close() {
        closed = true;
        main.removeCallbacksAndMessages(null);
    }
}

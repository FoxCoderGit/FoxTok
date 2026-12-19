package dev.foxtok.runtime;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.VideoView;
import android.widget.FrameLayout;
import android.widget.TextView;
import dev.foxtok.bootstrap.FeatureHost;
import dev.foxtok.bootstrap.HookBridge;
import java.lang.reflect.Method;
import java.util.ArrayList;

/** A visible Android player with test doubles for the pinned host's feed interfaces. */
public final class FeedEndProbe extends Activity implements FeatureHost {
    private HookBridge.Interceptor callback;
    private final Player player = new Player();
    private final Panel panel = new Panel();
    private String mode = "next";
    private FeedEnd end;
    private TextView status;
    private int step;
    private int pauses;
    private int moves;
    private boolean started;

    public static final class Clip {
        final String id;
        Clip(int index) { id = "clip" + index; }
    }

    public final class Player {
        public Clip LLJJ() { return new Clip(panel.view.index); }
        public Context getContext() { return FeedEndProbe.this; }
        public Panel LJJIJIIJI() { return panel; }
        public boolean LLIL() { return true; }
        public void pauseVideo() {
            pauses++;
            panel.view.pause();
        }
        public void onPlayCompleted(String id) {
            try {
                callback.after(new HookBridge.Invocation() {
                    public Object getReceiver() { return player; }
                    public Object[] getArguments() { return new Object[]{id}; }
                    public Method getMethod() { return null; }
                    public Object getResult() { return null; }
                    public Throwable getThrowable() { return null; }
                    public void returnWith(Object value) { throw new AssertionError(); }
                });
            } catch (Throwable problem) { throw new AssertionError(problem); }
        }
    }

    public static final class Panel {
        Pager view;
        public Pager LLIIZ() { return view; }
    }

    public static final class Adapter {
        public int getCount() { return 2; }
    }

    public final class Pager extends VideoView {
        final Adapter source = new Adapter();
        int index;
        int scroll;
        Pager(Context context) { super(context); }
        public int getCurrentItem() { return index; }
        public int getExpectedAdapterCount() { return source.getCount(); }
        public int getScrollState() { return scroll; }
        public Adapter getAdapter() { return source; }
        public void setCurrentItemWithDefaultVelocity(int position) {
            moves++;
            if (position != 1 || index != 0) throw new AssertionError("unexpected position");
            play(position);
        }
        void play(int position) {
            index = position;
            int resource = getResources().getIdentifier("clip" + position, "raw", getPackageName());
            setVideoURI(Uri.parse("android.resource://" + getPackageName() + "/" + resource));
            start();
        }
    }

    public Context getContext() { return this; }
    public HookBridge getHooks() {
        return (method, listener) -> {
            if (!"onPlayCompleted".equals(method.getName())) throw new AssertionError("unexpected callback");
            callback = listener;
            return () -> callback = null;
        };
    }
    public void report(String id, String state, int count) {}
    public ClassLoader getHostClassLoader() {
        return new ClassLoader(getClassLoader()) {
            @Override public Class<?> loadClass(String name) throws ClassNotFoundException {
                switch (name.substring(name.lastIndexOf('.') + 1)) {
                    case "PlayerController": return Player.class;
                    case "IBaseListFragmentPanel": return Panel.class;
                    case "VerticalViewPager": return Pager.class;
                    case "MainActivity": return FeedEndProbe.class;
                    case "Aweme": return Clip.class;
                    case "PagerAdapter": return Adapter.class;
                    default: return super.loadClass(name);
                }
            }
        };
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout frame = new FrameLayout(this);
        panel.view = new Pager(this);
        frame.addView(panel.view);
        status = new TextView(this);
        status.setText("playing");
        status.setTextSize(21);
        status.setPadding(32,120,32,20);
        status.setBackgroundColor(0xbb000000);
        frame.addView(status, new FrameLayout.LayoutParams(-1,-2));
        setContentView(frame);
        end = new FeedEnd(entry -> ((Clip) entry).id, () -> mode);
        end.install(this, new ArrayList<>());
        if (!end.installed) throw new AssertionError("listener unavailable");
        panel.view.setOnCompletionListener(mp -> {
            Pager view = panel.view;
            String id = player.LLJJ().id;
            if (step == 0) {
                step++;
                player.onPlayCompleted(id);
            } else if (step == 1) {
                step++;
                if (moves != 1 || view.index != 1 || pauses != 0) throw new AssertionError("no advance");
                view.start();
                player.onPlayCompleted(id);
                view.postDelayed(this::testPause, 450);
            }
        });
    }

    private void testPause() {
        Pager view = panel.view;
        if (pauses != 1 || view.isPlaying()) throw new AssertionError("last clip kept playing");
        mode = "pause";
        view.play(0);
        view.postDelayed(() -> {
            if (!view.isPlaying()) throw new AssertionError("not playing");
            player.onPlayCompleted("clip0");
            view.postDelayed(this::testRace, 350);
        }, 550);
    }

    private void testRace() {
        Pager view = panel.view;
        if (pauses != 2 || view.isPlaying()) throw new AssertionError("pause failed");
        mode = "next";
        player.onPlayCompleted("clip0");
        view.scroll = 1;
        view.postDelayed(() -> {
            view.scroll = 0;
            mode = "auto";
            player.onPlayCompleted("clip0");
            view.postDelayed(() -> {
                if (moves != 1 || pauses != 2 || view.index != 0) throw new AssertionError("unwanted action");
                status.setText("advance, last, pause, swipe, default passed");
            }, 300);
        }, 300);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && !started) {
            started = true;
            panel.view.play(0);
        }
    }

    @Override protected void onDestroy() {
        if (end != null) end.close();
        panel.view.stopPlayback();
        super.onDestroy();
    }
}

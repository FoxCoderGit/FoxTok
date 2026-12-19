package dev.foxtok.runtime;

/** Emulator-only activity for the production view. No TikTok account, content or permissions. */
public final class FeedInfoProbe extends android.app.Activity {
    private final FeedInfo info = new FeedInfo();
    private boolean started;
    private android.widget.VideoView video;

    @Override protected void onCreate(android.os.Bundle saved) {
        super.onCreate(saved);
        if (getIntent().getBooleanExtra("pip", false)) {
            started = true;
            video = new android.widget.VideoView(this);
            setContentView(video);
            video.setOnPreparedListener(player -> {
                player.setLooping(true);
                video.start();
                video.setContentDescription("test video ready");
            });
            video.setVideoURI(android.net.Uri.parse("android.resource://" + getPackageName() + "/raw/pattern"));
            return;
        }
        if (getIntent().getBooleanExtra("panel", false)) {
            testPanel();
            return;
        }
        android.view.View backdrop = new android.view.View(this);
        backdrop.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                new int[]{0xff846c8b, 0xff415170, 0xff101420}));
        backdrop.setOnClickListener(v -> v.setContentDescription("tap received"));
        setContentView(backdrop);
    }
    @Override protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (video == null) return;
        int before = video.getCurrentPosition();
        boolean entered = FeedPip.enter(this, video.isPlaying(), 360, 640);
        video.postDelayed(() -> android.util.Log.i("FoxTokPipProbe",
                "requested=" + entered + " active=" + isInPictureInPictureMode() +
                " playing=" + video.isPlaying() + " before=" + before +
                " after=" + video.getCurrentPosition()), 2200);
    }
    private void testPanel() {
        started = true;
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        android.widget.LinearLayout panel = new android.widget.LinearLayout(this);
        panel.setOrientation(android.widget.LinearLayout.VERTICAL);
        root.addView(panel, new android.widget.FrameLayout.LayoutParams(-1, 500));
        android.widget.TextView title = new android.widget.TextView(this);
        title.setText("Проверка высоты");
        panel.addView(title, new android.widget.LinearLayout.LayoutParams(-1, 120));
        android.widget.TextView body = new android.widget.TextView(this);
        panel.addView(body, new android.widget.LinearLayout.LayoutParams(-1, 380));
        setContentView(root);
        root.post(() -> {
            if (!CommentPanel.expand(panel, body)) return;
            panel.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
                if (panel.getHeight() > 500 && panel.getBottom() == root.getHeight()
                        && body.getHeight() == panel.getHeight() - title.getHeight()) {
                    body.setContentDescription("expanded");
                }
            });
        });
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused || started) return;
        started = true;
        info.resume(this);
        info.show(FeedInfo.format(1704110400L, "JP", new long[]{12345678901L, 12345, 4321, 210}), 10);
    }
    @Override protected void onPause() {
        info.pause(this);
        super.onPause();
    }
}

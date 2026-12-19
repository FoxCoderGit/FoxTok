package dev.foxtok.runtime;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;

/** Temporary, non-interactive details. Never modify the native caption or share text. */
final class FeedInfo {
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile WeakReference<Activity> foreground = new WeakReference<>(null);
    private WeakReference<TextView> label = new WeakReference<>(null);
    private final Runnable expire = this::hide;

    static final class Seen {
        private final LinkedHashMap<String, WeakReference<Object>> recent = new LinkedHashMap<>();

        synchronized void record(String id, Object item) {
            if (id.isEmpty() || id.length() > 80) return;
            recent.remove(id);
            recent.put(id, new WeakReference<>(item));
            if (recent.size() > 500) recent.remove(recent.keySet().iterator().next());
        }

        synchronized boolean duplicate(String id, Object item) {
            WeakReference<Object> previous = recent.get(id);
            // The player repeatedly asks for its current list while scrolling.
            return previous != null && previous.get() != item;
        }

        synchronized void clear() { recent.clear(); }
    }

    static String region(String code) {
        if (code.length() != 2) return "";
        code = code.toUpperCase(Locale.ROOT);
        for (String iso : Locale.getISOCountries()) if (iso.equals(code)) return code;
        return "";
    }

    static String format(long timestamp, String country, long[] counts) {
        ArrayList<String> lines = new ArrayList<>(3);
        String date = "";
        if (timestamp > 0 && timestamp <= 253402300799L) {
            date = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT)
                    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(timestamp));
        }
        if (!country.isEmpty()) date += (date.isEmpty() ? "" : "   ·   ") + "Автор " + country;
        if (!date.isEmpty()) lines.add(date);
        if (counts != null) {
            String[] names = {"Просмотры", "Лайки", "Комментарии", "Поделились"};
            for (int i = 0; i < names.length; i += 2) {
                String pair = counts[i] < 0 ? "" : names[i] + " " + counts[i];
                if (counts[i+1] >= 0) pair += (pair.isEmpty() ? "" : "   ·   ") + names[i+1] + " " + counts[i+1];
                if (!pair.isEmpty()) lines.add(pair);
            }
        }
        return String.join("\n", lines);
    }

    void resume(Activity activity) {
        if (foreground.get() != activity) {
            hide();
            foreground = new WeakReference<>(activity);
        }
    }

    void pause(Activity activity) {
        if (foreground.get() == activity) close();
    }

    void close() {
        foreground.clear();
        dismiss();
    }

    void dismiss() {
        if (Looper.myLooper() == Looper.getMainLooper()) hide();
        else main.post(this::hide);
    }

    private void hide() {
        main.removeCallbacks(expire);
        TextView view = label.get();
        label.clear();
        if (view != null && view.getParent() instanceof ViewGroup)
            ((ViewGroup) view.getParent()).removeView(view);
    }

    void show(String text, int seconds) {
        WeakReference<Activity> owner = foreground;
        main.post(() -> {
            Activity activity = owner.get();
            if (activity == null || owner != foreground) return;
            hide();
            if (text.isEmpty() || activity.isFinishing() || activity.isDestroyed()
                    || activity.isInPictureInPictureMode() || !activity.hasWindowFocus()) return;
            try {
                if (!(activity.getWindow().getDecorView() instanceof FrameLayout)) return;
                FrameLayout decor = (FrameLayout) activity.getWindow().getDecorView();
                float dp = decor.getResources().getDisplayMetrics().density;
                int margin = Math.round(16 * dp);
                int width = Math.min(Math.round(dp * 368), decor.getWidth() - margin * 2);
                if (width < dp * 180) return;
                TextView view = new TextView(activity);
                view.setMaxWidth(width);
                view.setTextSize(13);
                view.setTextColor(Color.WHITE);
                // Keep each count next to its label on narrow screens and at large font scales.
                StringBuilder wrapped = new StringBuilder();
                for (String line : text.split("\n")) {
                    if (wrapped.length() > 0) wrapped.append('\n');
                    wrapped.append(view.getPaint().measureText(line) <= width - margin * 2
                            ? line : line.replace("   ·   ", "\n"));
                }
                view.setText(wrapped);
                view.setPadding(margin, margin / 2, margin, margin / 2);
                view.setGravity(Gravity.CENTER);
                GradientDrawable background = new GradientDrawable();
                background.setColor(0xDA0B0D13);
                background.setCornerRadius(16 * dp);
                view.setBackground(background);
                FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                        -2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                params.topMargin = Math.round(dp * 72) + (decor.getRootWindowInsets() == null ? 0 :
                        decor.getRootWindowInsets().getSystemWindowInsetTop());
                decor.addView(view, params);
                label = new WeakReference<>(view);
                main.postDelayed(expire, 1000L * seconds);
            } catch (RuntimeException ignored) { hide(); }
        });
    }
}

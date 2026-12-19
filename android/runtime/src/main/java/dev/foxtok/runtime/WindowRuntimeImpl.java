package dev.foxtok.runtime;

import android.app.Activity;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import dev.foxtok.bootstrap.WindowRuntime;
import dev.foxtok.bootstrap.FeatureRuntime;
import dev.foxtok.bootstrap.FeatureHost;
import java.util.WeakHashMap;

/** Self-contained executable namespace: only the stable ABI and Android/Java APIs are referenced.
 * No app resources, Kotlin runtime helpers, or obfuscated companion classes may be referenced here. */
@SuppressWarnings("deprecation")
public final class WindowRuntimeImpl implements FeatureRuntime {
    private final FeatureController features = new FeatureController();
    @Override public void install(FeatureHost host, String configuration) throws Exception { features.install(host, configuration); }
    @Override public void updateConfiguration(String configuration) { features.configure(configuration); }
    @Override public String getCatalog() { return features.catalog(); }
    @Override public String runDiagnostics() { return features.diagnose(); }
    @Override public void close() {
        features.close();
        java.util.Set<Activity> changed = new java.util.HashSet<>(wakeChanged.keySet());
        changed.addAll(barsChanged.keySet());
        changed.addAll(legacyBars.keySet());
        changed.addAll(originalRefreshRates.keySet());
        for (Activity activity : changed) {
            try { pause(activity); } catch (RuntimeException ignored) { /* closing windows may already be detached */ }
        }
    }
    private final WeakHashMap<Activity, Boolean> wakeChanged = new WeakHashMap<>();
    private final WeakHashMap<Activity, Integer> barsChanged = new WeakHashMap<>();
    private final WeakHashMap<Activity, Integer> legacyBars = new WeakHashMap<>();
    private final WeakHashMap<Activity, Float> originalRefreshRates = new WeakHashMap<>();
    @Override public int getVersion() { return RuntimeVersion.VALUE; }

    @Override public void resume(Activity activity, boolean awake, boolean immersive) {
        if (features.redirectBrowser(activity)) return;
        features.info.resume(activity);
        applyRefreshRate(activity);
        if (awake && (activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) == 0) {
            wakeChanged.put(activity, true);
            activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (immersive && Build.VERSION.SDK_INT >= 30) {
            var insets = activity.getWindow().getDecorView().getRootWindowInsets();
            int visible = 0;
            if (insets != null && insets.isVisible(WindowInsets.Type.statusBars())) visible |= WindowInsets.Type.statusBars();
            if (insets != null && insets.isVisible(WindowInsets.Type.navigationBars())) visible |= WindowInsets.Type.navigationBars();
            if (!barsChanged.containsKey(activity)) barsChanged.put(activity, visible);
            var controller = activity.getWindow().getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            }
        } else if (immersive) {
            var view = activity.getWindow().getDecorView();
            if (!legacyBars.containsKey(activity)) legacyBars.put(activity, view.getSystemUiVisibility());
            view.setSystemUiVisibility(view.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }
    @Override public void pause(Activity activity) {
        features.info.pause(activity);
        restoreRefreshRate(activity);
        if (Boolean.TRUE.equals(wakeChanged.remove(activity))) activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        var bars = barsChanged.remove(activity);
        if (Build.VERSION.SDK_INT >= 30 && bars != null && bars != 0 && activity.getWindow().getInsetsController() != null) activity.getWindow().getInsetsController().show(bars);
        var legacy = legacyBars.remove(activity);
        if (legacy != null) activity.getWindow().getDecorView().setSystemUiVisibility(legacy);
    }

    private void applyRefreshRate(Activity activity) {
        int target = features.refreshTarget();
        if (target == 0) {
            restoreRefreshRate(activity);
            return;
        }
        android.view.Display display = activity.getWindowManager().getDefaultDisplay();
        android.view.Display.Mode current = display.getMode();
        float preferred = 0;
        for (android.view.Display.Mode mode : display.getSupportedModes()) {
            if (mode.getPhysicalWidth() == current.getPhysicalWidth() &&
                    mode.getPhysicalHeight() == current.getPhysicalHeight() &&
                    mode.getRefreshRate() <= target + 0.05f) preferred = Math.max(preferred, mode.getRefreshRate());
        }
        if (preferred <= 0) return;
        WindowManager.LayoutParams params = activity.getWindow().getAttributes();
        // Leave an explicit host mode untouched. It has priority over a refresh-rate preference.
        if (params.preferredDisplayModeId != 0 || params.preferredRefreshRate == preferred) return;
        originalRefreshRates.putIfAbsent(activity, params.preferredRefreshRate);
        params.preferredRefreshRate = preferred;
        activity.getWindow().setAttributes(params);
    }

    private void restoreRefreshRate(Activity activity) {
        Float previous = originalRefreshRates.remove(activity);
        if (previous == null) return;
        WindowManager.LayoutParams params = activity.getWindow().getAttributes();
        params.preferredRefreshRate = previous;
        activity.getWindow().setAttributes(params);
    }
}

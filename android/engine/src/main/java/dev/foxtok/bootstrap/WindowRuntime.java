package dev.foxtok.bootstrap;
import android.app.Activity;
/** Stable ABI 1, supplied only by the bootstrap classloader. */
public interface WindowRuntime {
    int getVersion();
    void resume(Activity activity, boolean awake, boolean immersive);
    void pause(Activity activity);
}

package dev.foxtok.runtime;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.PictureInPictureParams;
import android.content.pm.PackageManager;
import android.util.Rational;
import java.lang.ref.WeakReference;

/** The main feed declares PiP in the publisher's manifest. No overlay permission is used. */
final class FeedPip {
    static final String MAIN = "com.ss.android.ugc.aweme.main.MainActivity";
    private volatile WeakReference<Object> player = new WeakReference<>(null);

    void playing(Object controller) { player = new WeakReference<>(controller); }
    void clear(Object controller) {
        WeakReference<Object> previous = player;
        if (controller == null || previous.get() == controller) previous.clear();
    }
    Object current() { return player.get(); }

    static Rational aspect(int width, int height) {
        if (width <= 0 || height <= 0) return new Rational(9, 16);
        if ((long) width * 100 > (long) height * 239) return new Rational(239, 100);
        if ((long) height * 100 > (long) width * 239) return new Rational(100, 239);
        return new Rational(width, height);
    }

    static boolean enter(Activity window, boolean playing, int width, int height) {
        if (!playing || window == null || window.isDestroyed() || window.isFinishing() ||
                window.isInPictureInPictureMode() || window.isInMultiWindowMode() ||
                !window.getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE))
            return false;
        try {
            KeyguardManager lock = window.getSystemService(KeyguardManager.class);
            if (lock != null && lock.isKeyguardLocked()) return false;
            PictureInPictureParams params = new PictureInPictureParams.Builder()
                    .setAspectRatio(aspect(width, height)).build();
            return window.enterPictureInPictureMode(params);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
}

package dev.foxtok.requestprobe;

import android.app.Instrumentation;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.SpannedString;
import java.util.Arrays;

/** Exercise a detached keyboard and actual native input filter. No publication or account action. */
public final class CommentEditorProbe extends Instrumentation {
    public CommentEditorProbe() {
        new Handler(Looper.getMainLooper()).postDelayed(this::start, 3000);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            if (!Build.MODEL.startsWith("sdk_gphone")) throw new AssertionError("emulator required");
            Context target = getTargetContext();
            Context context = target.createPackageContext(target.getPackageName(), Context.CONTEXT_INCLUDE_CODE);
            ClassLoader loader = context.getClassLoader();
            Class<?> editor = loader.loadClass("com.ss.android.ugc.aweme.comment.keyboard.keyboardv2.refactor.PortraitInputKeyboard");
            Object keyboard = editor.getConstructor().newInstance();
            // Supply the standard empty source normally provided by the surrounding panel.
            Object delegate = editor.getField("LLJJLIIIJLLLLLLLZ").get(keyboard);
            Class<?> source = loader.loadClass("com.ss.android.ugc.aweme.comment.model.CommentContextSource");
            delegate.getClass().getField("LIZ").set(delegate, source.getConstructor().newInstance());
            int max = (int) editor.getMethod("wt").invoke(keyboard);
            if (max <= 0 || max > 100000) throw new AssertionError("unexpected input limit");
            InputFilter filter = (InputFilter) loader.loadClass("X.0ZoT").getConstructor(int.class).newInstance(max);
            char[] text = new char[max];
            Arrays.fill(text, 'я');
            String message = new String(text);
            CharSequence accepted = filter.filter(message, 0, max, new SpannedString(""), 0, 0);
            if (accepted != null && !message.contentEquals(accepted)) throw new AssertionError("input was truncated");
            result.putInt("length", max);
            result.putBoolean("sticker", (boolean) loader.loadClass("com.ss.android.ugc.aweme.experiment.CommentWithStickerExp")
                    .getMethod("LIZIZ").invoke(null));
            result.putBoolean("photo", (boolean) loader.loadClass("X.0LRZ").getMethod("LIZIZ").invoke(null));
            result.putString("result", "native keyboard and input filter passed");
            finish(-1, result);
        } catch (Throwable failure) {
            while (failure.getCause() != null) failure = failure.getCause();
            result.putString("failure", failure.getClass().getName() + " " + failure.getMessage() +
                    " " + (failure.getStackTrace().length == 0 ? "" : failure.getStackTrace()[0]));
            finish(0, result);
        }
    }
}

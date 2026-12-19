package dev.foxtok.runtime;

import android.content.res.Configuration;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import dev.foxtok.bootstrap.HookBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;

/** Layout contract verified against DefaultCommentPageContainerFragment in 2024801030. */
final class CommentPanel implements HookBridge.Interceptor {
    private static final int SHEET = 2131381330;
    private final BooleanSupplier enabled;
    private final Field pager;
    private final Method root;
    final Method resize;

    CommentPanel(ClassLoader loader, BooleanSupplier enabled) throws ReflectiveOperationException {
        this.enabled = enabled;
        Class<?> panel = Class.forName("com.ss.android.ugc.aweme.commentv2.commentpage.commonvideo.DefaultCommentPageContainerFragment", false, loader);
        Class<?> base = Class.forName("com.ss.android.ugc.aweme.commentv2.commentpage.commonvideo.BaseCommentPageContainerFragment", false, loader);
        resize = panel.getMethod("RY", Configuration.class);
        root = panel.getMethod("getView");
        pager = base.getDeclaredField("LLJJIJIL");
        if (!base.isAssignableFrom(panel) || resize.getReturnType() != void.class ||
                !View.class.isAssignableFrom(pager.getType()) || root.getReturnType() != View.class)
            throw new NoSuchMethodException("Unsupported comment panel");
        pager.setAccessible(true);
    }

    @Override public void after(HookBridge.Invocation call) {
        if (call.getThrowable() != null || !enabled.getAsBoolean()) return;
        try {
            View view = (View) root.invoke(call.getReceiver());
            View content = (View) pager.get(call.getReceiver());
            if (view == null || content == null) return;
            View sheet = view.findViewById(SHEET);
            if (sheet instanceof LinearLayout && content.getParent() == sheet)
                expand((LinearLayout) sheet, content);
        } catch (ReflectiveOperationException | RuntimeException ignored) { /* leave native layout */ }
    }

    static boolean expand(LinearLayout sheet, View content) {
        if (!(sheet.getLayoutParams() instanceof FrameLayout.LayoutParams) ||
                !(content.getLayoutParams() instanceof LinearLayout.LayoutParams) ||
                sheet.getOrientation() != LinearLayout.VERTICAL) return false;
        FrameLayout.LayoutParams box = (FrameLayout.LayoutParams) sheet.getLayoutParams();
        LinearLayout.LayoutParams body = (LinearLayout.LayoutParams) content.getLayoutParams();
        WindowInsets insets = sheet.getRootWindowInsets();
        int top = 0;
        if (insets != null) {
            if (Build.VERSION.SDK_INT >= 30) top = insets.getInsets(
                    WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top;
            else top = insets.getSystemWindowInsetTop();
        }
        if (box.height != ViewGroup.LayoutParams.MATCH_PARENT || box.topMargin < top) {
            FrameLayout.LayoutParams next = new FrameLayout.LayoutParams(box);
            next.height = ViewGroup.LayoutParams.MATCH_PARENT;
            next.topMargin = Math.max(top, box.topMargin);
            sheet.setLayoutParams(next);
        }
        if (body.height != 0 || body.weight != 1f) {
            LinearLayout.LayoutParams next = new LinearLayout.LayoutParams(body);
            next.height = 0;
            next.weight = 1f;
            content.setLayoutParams(next);
        }
        return true;
    }
}

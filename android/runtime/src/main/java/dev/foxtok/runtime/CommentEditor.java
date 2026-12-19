package dev.foxtok.runtime;

import dev.foxtok.bootstrap.FeatureHost;
import dev.foxtok.bootstrap.HookBridge;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.function.Function;

/** Client keyboard preferences on 48.1.3. No changes to post restrictions or publish requests. */
final class CommentEditor {
    private final Function<String, String> option;
    private final Runnable hit;
    private Method photo, sticker, length;
    boolean photos, stickers, longer;

    CommentEditor(Function<String, String> option, Runnable hit) {
        this.option = option;
        this.hit = hit;
    }

    static int limit(int nativeValue, String choice) {
        if (nativeValue <= 0) return nativeValue;
        if ("4000".equals(choice)) return Math.max(nativeValue, 4000);
        if ("10000".equals(choice)) return Math.max(nativeValue, 10000);
        return nativeValue;
    }

    static Boolean preference(String choice) {
        if ("show".equals(choice)) return Boolean.TRUE;
        if ("hide".equals(choice)) return Boolean.FALSE;
        return null;
    }

    private static Method gate(Class<?> owner) throws NoSuchMethodException {
        Method target = owner.getDeclaredMethod("LIZIZ");
        if (target.getReturnType() != boolean.class || !Modifier.isStatic(target.getModifiers())
                || Modifier.isNative(target.getModifiers())) throw new NoSuchMethodException("LIZIZ");
        return target;
    }

    private HookBridge.Interceptor entry(String key) {
        return new HookBridge.Interceptor() {
            @Override public void before(HookBridge.Invocation call) {
                Boolean value = preference(option.apply(key));
                if (value != null) {
                    hit.run();
                    call.returnWith(value);
                }
            }
        };
    }

    void install(FeatureHost host, List<HookBridge.Handle> hooks) {
        ClassLoader loader = host.getHostClassLoader();
        HookBridge bridge = host.getHooks();
        try {
            // Only the UI reader of bit 1 in comment_photo_publish. The per-post check
            // in X.0ISC still rejects excluded regions, ads and incompatible inputs.
            Class<?> flags = loader.loadClass("X.0LRZ");
            if (flags.getMethod("LIZJ").getReturnType() != int.class) throw new NoSuchMethodException();
            photo = gate(flags);
            hooks.add(bridge.hook(photo, entry("comment-photo")));
            photos = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        try {
            String name = "com.ss.android.ugc.aweme.experiment.CommentWithStickerExp";
            Class<?> config = loader.loadClass(name + "$CommentStickerConfig");
            if (config.getField("stickerSendEnable").getType() != int.class) throw new NoSuchFieldException();
            sticker = gate(loader.loadClass(name));
            hooks.add(bridge.hook(sticker, entry("comment-sticker")));
            stickers = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        try {
            Class<?> keyboard = loader.loadClass(
                    "com.ss.android.ugc.aweme.comment.keyboard.keyboardv2.refactor.PortraitInputKeyboard");
            length = keyboard.getMethod("wt");
            if (length.getReturnType() != int.class || Modifier.isStatic(length.getModifiers())
                    || length.getDeclaringClass() != keyboard) return;
            hooks.add(bridge.hook(length, new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    if (call.getThrowable() != null || !(call.getResult() instanceof Integer)) return;
                    int original = (int) call.getResult();
                    int selected = limit(original, option.apply("comment-length"));
                    if (selected != original) call.returnWith(selected);
                    hit.run();
                }
            }));
            longer = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
    }

    boolean checkEntry(boolean image, boolean visible) throws ReflectiveOperationException {
        if (image ? !photos : !stickers) return false;
        return Boolean.valueOf(visible).equals((image ? photo : sticker).invoke(null));
    }

    boolean checkLimit(int target) throws ReflectiveOperationException {
        if (!longer) return false;
        Class<?> keyboard = length.getDeclaringClass();
        Object instance = keyboard.getConstructor().newInstance();
        Object delegate = keyboard.getField("LLJJLIIIJLLLLLLLZ").get(instance);
        java.lang.reflect.Field source = delegate.getClass().getField("LIZ");
        source.set(delegate, source.getType().getConstructor().newInstance());
        return (int) length.invoke(instance) >= target;
    }
}

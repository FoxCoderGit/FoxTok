package dev.foxtok.runtime;

import android.content.Context;
import dev.foxtok.bootstrap.FeatureHost;
import dev.foxtok.bootstrap.HookBridge;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/** Resolve TikTok's app locale at the two public readers used during resource initialization.
 * Explicit lookups from the core's language selection UI still resolve their own requested locale.
 */
final class InterfaceLanguage {
    private final Supplier<String> selection;
    private final Runnable hit;
    private Method early, current;
    boolean installed;

    InterfaceLanguage(Supplier<String> selection, Runnable hit) {
        this.selection = selection;
        this.hit = hit;
    }

    static Locale resolve(String choice) {
        if (choice == null) return null;
        // The full string tables in 48.1.3 use a mix of regional and plain language tags.
        // The short ru, de, uk and tr files are partial overlays.
        switch (choice) {
            case "ru": return Locale.forLanguageTag("ru-RU");
            case "uk": return Locale.forLanguageTag("uk-UA");
            case "de": return Locale.forLanguageTag("de-DE");
            case "tr": return Locale.forLanguageTag("tr-TR");
            case "en": case "fr": case "es":
                return Locale.forLanguageTag(choice);
            default: return null;
        }
    }

    static boolean implicit(Object[] args) {
        return args.length == 1 || (args.length == 3 && args[1] == null && args[2] == null);
    }

    void install(FeatureHost host, List<HookBridge.Handle> hooks) {
        int start = hooks.size();
        try {
            ClassLoader loader = host.getHostClassLoader();
            early = loader.loadClass("X.08dh").getMethod("LIZ", Context.class);
            current = loader.loadClass("X.09cB").getMethod("LIZJ", Context.class, String.class, String.class);
            if (!Modifier.isStatic(early.getModifiers()) || early.getReturnType() != Locale.class ||
                    !Modifier.isStatic(current.getModifiers()) || current.getReturnType() != Locale.class) return;
            HookBridge.Interceptor reader = new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    if (!implicit(call.getArguments())) return;
                    Locale locale = resolve(selection.get());
                    if (locale != null) {
                        call.returnWith(locale);
                        hit.run();
                    }
                }
            };
            hooks.add(host.getHooks().hook(early, reader));
            hooks.add(host.getHooks().hook(current, reader));
            installed = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            while (hooks.size() > start) hooks.remove(hooks.size() - 1).remove();
        }
    }

    boolean exercise(Context context, String language) throws Exception {
        if (!installed) return false;
        Locale expected = resolve(language);
        if (expected == null) {
            // Supplying both inputs avoids the host's write-on-first-read initialization path.
            return current.invoke(null, context, "en", "en") instanceof Locale;
        }
        return expected.equals(early.invoke(null, context)) &&
                expected.equals(current.invoke(null, context, null, null)) &&
                current.invoke(null, context, "en", "en") instanceof Locale;
    }
}

package dev.foxtok.runtime;

import dev.foxtok.bootstrap.FeatureHost;
import dev.foxtok.bootstrap.HookBridge;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

/** Narrow, version-specific decisions in the 48.1.3 client. */
final class CoreOptions {
    interface Policy { boolean enabled(String id, boolean fallback); }
    private final Policy policy;
    private final Runnable hit;
    private Method refreshFlag, hdDecision, loadVideoPlugin, liveStatus;
    private Method searchGate, searchState, voiceEntry;
    boolean refresh, upload, videoRelay, liveRelay, search, voice;

    CoreOptions(Policy policy, Runnable hit) {
        this.policy = policy;
        this.hit = hit;
    }

    private static Method method(Class<?> owner, String name, boolean isStatic, Class<?> result,
                                 Class<?>... args) throws NoSuchMethodException {
        Method m = owner.getDeclaredMethod(name, args);
        if (m.getReturnType() != result || Modifier.isStatic(m.getModifiers()) != isStatic ||
                Modifier.isAbstract(m.getModifiers()) || Modifier.isNative(m.getModifiers())) {
            throw new NoSuchMethodException(name);
        }
        return m;
    }

    private HookBridge.Interceptor decision(String key, Object response) {
        return new HookBridge.Interceptor() {
            @Override public void before(HookBridge.Invocation call) {
                if (!policy.enabled(key, false)) return;
                hit.run();
                call.returnWith(response);
            }
        };
    }

    private static boolean hasLazyValue(Class<?> owner, Class<?> lazy) throws NoSuchFieldException {
        java.lang.reflect.Field field = owner.getDeclaredField("LIZ");
        return Modifier.isStatic(field.getModifiers()) && field.getType() == lazy;
    }

    void install(FeatureHost host, List<HookBridge.Handle> hooks) {
        ClassLoader loader = host.getHostClassLoader();
        HookBridge bridge = host.getHooks();
        int searchStart = hooks.size();
        try {
            // Opt in only at the two local readers. No account or Keva settings are changed.
            searchGate = method(loader.loadClass("X.09mI"), "LIZ", true, boolean.class);
            searchState = method(loader.loadClass("X.09vq"), "LIZLLL", true, boolean.class);
            hooks.add(bridge.hook(searchGate, decision("search-private", true)));
            hooks.add(bridge.hook(searchState, decision("search-private", true)));
            search = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            while (hooks.size() > searchStart) hooks.remove(hooks.size() - 1).remove();
        }
        try {
            Class<?> voiceGate = loader.loadClass("X.1Ji6");
            if (!hasLazyValue(voiceGate, loader.loadClass("X.0302")))
                throw new NoSuchFieldException("voice lazy");
            voiceEntry = method(voiceGate, "LIZ", true, boolean.class);
            hooks.add(bridge.hook(voiceEntry, decision("comment-voice", true)));
            voice = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        try {
            Class<?> flag = loader.loadClass("X.05WU");
            flag.getConstructor();
            refreshFlag = method(flag, "invoke", false, Object.class);
            hooks.add(bridge.hook(refreshFlag, decision("feed-no-refresh", false)));
            refresh = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        try {
            Class<?> publish = loader.loadClass("jlj.x0");
            method(publish, "LIZLLL", true, String.class, long.class);
            method(publish, "LJI", true, boolean.class);
            hdDecision = method(publish, "LIZJ", true, boolean.class, long.class);
            hooks.add(bridge.hook(hdDecision, decision("upload-hd", true)));
            upload = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        try {
            Class<?> live = loader.loadClass("com.ss.videoarch.liveio.LiveIOWrapper");
            method(live, "getInstance", true, live);
            liveStatus = method(live, "getP2PCheckStatus", false, int.class);
            // LiveIO uses -2 when networking for the relay is not permitted.
            hooks.add(bridge.hook(liveStatus, decision("privacy-live-relay", -2)));
            liveRelay = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}

        int start = hooks.size();
        try {
            Class<?> mdl = loader.loadClass("com.ss.mediakit.medialoader.AVMDLDataLoader");
            loadVideoPlugin = method(mdl, "INVOKESTATIC_com_ss_mediakit_medialoader_AVMDLDataLoader_" +
                    "com_ss_android_ugc_aweme_lancet_LoadSoLancet_loadLibrary", true, void.class, String.class);
            Method deferred = method(mdl, "handleLoadPcdn", false, void.class);
            // The synchronous and asynchronous loaders use this same wrapper. Only skip
            // the optional relay. Deferred loading also signals readiness to native code.
            hooks.add(bridge.hook(loadVideoPlugin, new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    if ("avmdlp2pv2".equals(call.getArguments()[0]) && policy.enabled("privacy-relay", false)) {
                        hit.run();
                        call.returnWith(null);
                    }
                }
            }));
            hooks.add(bridge.hook(deferred, decision("privacy-relay", null)));
            videoRelay = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            while (hooks.size() > start) hooks.remove(hooks.size() - 1).remove();
        }
    }

    // Called with a thread-local override and only for installed interceptors.
    // No upload, keystore edits, account reads, or calls to an unhooked loading path.
    boolean exercise(String key) throws ReflectiveOperationException {
        switch (key) {
            case "search-private":
                return search && Boolean.TRUE.equals(searchGate.invoke(null)) &&
                        Boolean.TRUE.equals(searchState.invoke(null));
            case "comment-voice":
                return voice && Boolean.TRUE.equals(voiceEntry.invoke(null));
            case "feed-no-refresh":
                return refresh && Boolean.FALSE.equals(refreshFlag.invoke(
                        refreshFlag.getDeclaringClass().getConstructor().newInstance()));
            case "upload-hd":
                return upload && Boolean.TRUE.equals(hdDecision.invoke(null, 0L));
            case "privacy-relay":
                if (!videoRelay) return false;
                loadVideoPlugin.invoke(null, "avmdlp2pv2");
                return true;
            case "privacy-live-relay":
                if (!liveRelay) return false;
                Object instance = liveStatus.getDeclaringClass().getMethod("getInstance").invoke(null);
                return Integer.valueOf(-2).equals(liveStatus.invoke(instance));
            default: return false;
        }
    }
}

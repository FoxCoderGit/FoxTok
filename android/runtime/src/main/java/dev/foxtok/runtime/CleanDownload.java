package dev.foxtok.runtime;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import dev.foxtok.bootstrap.FeatureHost;
import dev.foxtok.bootstrap.HookBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.util.Collections;
import java.util.List;

/** Only the native Save video request builder in 48.1.3. No model writes or URL rewriting. */
final class CleanDownload {
    private final CoreOptions.Policy policy;
    private final ThreadLocal<Request> active = new ThreadLocal<>();
    private Class<?> item, video, rule, permissions, url, selector;
    private Method transcode, getPermissions, general, mask, getVideo, prevent, required,
            code, show, muted, drm, token, playback, clean, download, urls, select;
    private Field selected, cache;
    boolean installed;

    private static final class Request {
        final Request parent;
        final Object item;
        Object evaluated;
        boolean useClean, unavailable;

        Request(Request parent, Object item) {
            this.parent = parent;
            this.item = item;
        }
    }

    CleanDownload(CoreOptions.Policy policy) { this.policy = policy; }

    private static Method getter(Class<?> type, String name, Class<?> result) throws NoSuchMethodException {
        Method m = type.getMethod(name);
        if (m.getReturnType() != result || Modifier.isStatic(m.getModifiers())) throw new NoSuchMethodException(name);
        return m;
    }

    void install(FeatureHost host, List<HookBridge.Handle> hooks) {
        int start = hooks.size();
        try {
            ClassLoader loader = host.getHostClassLoader();
            String feed = "com.ss.android.ugc.aweme.feed.model.";
            item = loader.loadClass(feed + "Aweme");
            video = loader.loadClass(feed + "Video");
            permissions = loader.loadClass(feed + "AwemeACLShare");
            rule = loader.loadClass(feed + "ACLCommonShare");
            url = loader.loadClass("com.ss.android.ugc.aweme.base.model.UrlModel");
            selector = loader.loadClass("X.19zb");
            getPermissions = getter(item, "getAwemeACLShareInfo", permissions);
            getVideo = getter(item, "getVideo", video);
            prevent = getter(item, "isPreventDownload", boolean.class);
            required = getter(item, "needTTSWatermarkWhenDownload", boolean.class);
            general = getter(permissions, "getDownloadGeneral", rule);
            mask = getter(permissions, "getDownloadMaskPanel", rule);
            code = getter(rule, "getCode", int.class);
            show = getter(rule, "getShowType", int.class);
            muted = getter(rule, "getMute", boolean.class);
            transcode = getter(rule, "getTranscode", int.class);
            drm = getter(video, "enableIntertrustDrm", boolean.class);
            token = getter(video, "getDrmTokenAuth", loader.loadClass(feed + "video.PlayTokenAuth"));
            clean = getter(video, "getDownloadNoWatermarkAddr", url);
            download = getter(video, "getDownloadAddr", url);
            playback = getter(video, "getPlayAddrH264", loader.loadClass(feed + "VideoUrlModel"));
            urls = getter(url, "getUrlList", List.class);
            selector.getConstructor();
            selected = selector.getField("LIZ");
            cache = selector.getField("LIZIZ");
            select = selector.getMethod("LIZ", item, boolean.class);
            Class<?> factory = loader.loadClass("X.1A4j");
            Method build = factory.getMethod("LIZ", Context.class, loader.loadClass("X.1Rlg"), item,
                    String.class, String.class, boolean.class, String.class, int.class, String.class,
                    String.class, int.class, boolean.class);
            if (!Modifier.isStatic(build.getModifiers()) || build.getReturnType() != loader.loadClass("X.1A6A")
                    || selected.getType() != url || cache.getType() != String.class || select.getReturnType() != void.class)
                return;

            hooks.add(host.getHooks().hook(build, new HookBridge.Interceptor() {
                @Override public void before(HookBridge.Invocation call) {
                    Object[] args = call.getArguments();
                    begin(args[2], args[6], Boolean.TRUE.equals(args[11]));
                }
                @Override public void after(HookBridge.Invocation call) {
                    Request request = end();
                    if (request != null && request.unavailable && call.getThrowable() == null && call.getResult() != null)
                        warn(host.getContext());
                }
            }));
            hooks.add(host.getHooks().hook(transcode, new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    Request request = active.get();
                    if (request == null || request.item == null || call.getThrowable() != null ||
                            Integer.valueOf(1).equals(call.getResult())) return;
                    try {
                        Object acl = call.getReceiver();
                        if (request.evaluated == null) evaluate(request, acl);
                        if (request.useClean && request.evaluated == acl) call.returnWith(1);
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                        request.useClean = false;
                    }
                }
            }));
            installed = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            while (hooks.size() > start) hooks.remove(hooks.size() - 1).remove();
        }
    }

    private void begin(Object entry, Object action, boolean alreadyClean) {
        boolean enabled = !alreadyClean && "download_action".equals(action) && policy.enabled("download-clean", true);
        active.set(new Request(active.get(), enabled ? entry : null));
    }

    private Request end() {
        Request current = active.get();
        if (current == null || current.parent == null) active.remove();
        else active.set(current.parent);
        return current;
    }

    private void evaluate(Request request, Object acl) throws ReflectiveOperationException {
        Object entry = request.item, tree = getPermissions.invoke(entry);
        if (tree == null || (general.invoke(tree) != acl && mask.invoke(tree) != acl)) return;
        request.evaluated = acl;
        if (!Integer.valueOf(0).equals(code.invoke(acl)) || !Integer.valueOf(2).equals(show.invoke(acl)) ||
                (boolean) muted.invoke(acl) || (boolean) prevent.invoke(entry) || (boolean) required.invoke(entry)) return;
        Object clip = getVideo.invoke(entry);
        if (clip == null || (boolean) drm.invoke(clip) || token.invoke(clip) != null) return;

        // Ask the core which source and cache key it would actually use under its current flags.
        // The selector only constructs local metadata. The host retains its normal save pipeline.
        Object probe = selector.getConstructor().newInstance();
        select.invoke(probe, entry, true);
        Object source = selected.get(probe);
        String key = (String) cache.get(probe);
        request.useClean = source != null && key != null && !key.isEmpty()
                && (source == clean.invoke(clip) || source == playback.invoke(clip))
                && usable(source, download.invoke(clip));
        request.unavailable = !request.useClean;
    }

    private boolean usable(Object source, Object standard) throws ReflectiveOperationException {
        List<?> candidates = (List<?>) urls.invoke(source);
        List<?> ordinary = standard == null ? null : (List<?>) urls.invoke(standard);
        if (candidates == null || candidates.isEmpty()) return false;
        for (Object candidate : candidates) {
            if (!(candidate instanceof String) || (ordinary != null && ordinary.contains(candidate))) return false;
            try {
                URI address = URI.create((String) candidate);
                if (!"https".equalsIgnoreCase(address.getScheme()) || address.getHost() == null ||
                        address.getRawUserInfo() != null) return false;
            } catch (IllegalArgumentException invalid) { return false; }
        }
        return true;
    }

    private static void warn(Context context) {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                Toast.makeText(context, "Версия без водяного знака недоступна. TikTok сохранит обычное видео.",
                        Toast.LENGTH_LONG).show();
            } catch (RuntimeException ignored) {}
        });
    }

    private Object address(Class<?> type, String name) throws ReflectiveOperationException {
        Object model = type.getConstructor().newInstance();
        url.getMethod("setUri", String.class).invoke(model, "foxtok-test-" + name);
        url.getMethod("setUrlList", List.class).invoke(model,
                Collections.singletonList("https://example.org/" + name + ".mp4"));
        return model;
    }

    // Only synthetic models. Do not start a download or touch the host's global last-saved item.
    boolean exercise(String scenario) throws ReflectiveOperationException {
        if (!installed || active.get() != null) return false;
        Object entry = item.getConstructor().newInstance(), clip = video.getConstructor().newInstance();
        Object tree = permissions.getConstructor().newInstance(), acl = rule.getConstructor().newInstance();
        boolean longPress = scenario.equals("mask");
        permissions.getMethod(longPress ? "setDownloadMaskPanel" : "setDownloadGeneral", rule).invoke(tree, acl);
        item.getMethod("setAwemeACLShareInfo", permissions).invoke(entry, tree);
        item.getMethod("setVideo", video).invoke(entry, clip);
        item.getMethod("setPreventDownload", boolean.class).invoke(entry, scenario.equals("blocked"));
        item.getMethod("setNeedTTSWatermarkWhenDownload", boolean.class).invoke(entry, scenario.equals("required"));
        rule.getMethod("setCode", int.class).invoke(acl, scenario.equals("denied") ? 1 : 0);
        rule.getMethod("setShowType", int.class).invoke(acl, scenario.equals("hidden") ? 0 : 2);
        rule.getMethod("setTranscode", int.class).invoke(acl, 3);
        rule.getMethod("setMute", boolean.class).invoke(acl, scenario.equals("mute"));
        video.getMethod("setEnableIntertrustDrm", boolean.class).invoke(clip, scenario.equals("drm"));
        video.getMethod("setDownloadAddr", url).invoke(clip, address(url, "standard"));
        if (!scenario.equals("missing")) {
            String variant = scenario.equals("same") ? "standard" : "clean";
            video.getMethod("setDownloadNoWatermarkAddr", url).invoke(clip, address(url, variant));
            Class<?> play = playback.getReturnType();
            video.getMethod("setPlayAddr", play).invoke(clip, address(play, variant));
        }
        begin(entry, scenario.equals("share") ? "share_download" : "download_action", false);
        try {
            int expected = longPress || scenario.equals("on") ? 1 : 3;
            if ((int) transcode.invoke(acl) != expected || (int) transcode.invoke(acl) != expected) return false;
            if (active.get().unavailable != (scenario.equals("missing") || scenario.equals("same"))) return false;
            if ((int) transcode.invoke(rule.getConstructor().newInstance()) != 3) return false;
        } finally { end(); }
        return active.get() == null && (int) transcode.invoke(acl) == 3;
    }
}

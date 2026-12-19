package dev.foxtok.requestprobe;

import android.app.Instrumentation;
import android.content.Context;
import android.content.ContentUris;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.os.Build;
import android.os.Bundle;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Emulator instrumentation only. Construct local request metadata without dispatching it. */
public final class DownloadRequestProbe extends Instrumentation {
    private static final String FEED = "com.ss.android.ugc.aweme.feed.model.";

    public DownloadRequestProbe() {
        android.util.Log.i("RequestProbe", "test instrumentation created");
        // The embedded loader can replace Android's active Instrumentation during startup.
        // Queue the fixture until binding is complete, without opening an activity.
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(this::start, 2500);
    }

    private static Object source(Class<?> type, Class<?> url, String name) throws Exception {
        Object result = type.getConstructor().newInstance();
        url.getMethod("setUri", String.class).invoke(result, "test-clip-" + name);
        url.getMethod("setUrlList", List.class).invoke(result, Collections.singletonList("https://example.invalid/" + name));
        return result;
    }

    private static Uri find(Context context, String name) {
        Uri videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        try (Cursor rows = context.getContentResolver().query(videos, new String[]{"_id"},
                "_display_name = ? AND owner_package_name = ?",
                new String[]{name, context.getPackageName()}, null)) {
            if (rows == null || rows.getCount() > 1) throw new AssertionError("ambiguous media row");
            return rows.moveToFirst() ? ContentUris.withAppendedId(videos, rows.getLong(0)) : null;
        }
    }

    private byte[] fixture(String name) throws Exception {
        try (InputStream stream = getContext().getAssets().open(name + ".mp4")) {
            return readClip(stream);
        }
    }

    private static byte[] readClip(InputStream stream) throws Exception {
        java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int count; (count = stream.read(buf)) != -1;) {
            if (data.size() + count > 524288) throw new AssertionError("unexpected fixture size");
            data.write(buf, 0, count);
        }
        return data.toByteArray();
    }

    // Replace only transport with test assets. Invoke the actual TikTok gallery copy operation.
    private void gallery(Context context, String address) throws Exception {
        byte[] clean = fixture("clean"), ordinary = fixture("standard");
        if (clean.length == 0 || ordinary.length == 0 || Arrays.equals(clean, ordinary))
            throw new AssertionError("missing or indistinguishable fixtures");
        byte[] selected = switch (address) {
            case "https://example.invalid/standard" -> ordinary;
            case "https://example.invalid/h264", "https://example.invalid/without" -> clean;
            default -> throw new AssertionError("unknown source");
        };
        File clip = File.createTempFile("foxtokprobe", ".mp4", context.getCacheDir());
        try {
            Files.write(clip.toPath(), selected);
            if (find(context, clip.getName()) != null) throw new AssertionError("name collision");
            ClassLoader loader = context.getClassLoader();
            Class<?> status = loader.loadClass("X.099T");
            Object success = status.getConstructor().newInstance();
            status.getField("element").setBoolean(success, true);
            Object writer = loader.loadClass("X.0m5e").getConstructor(Context.class, String.class, status)
                    .newInstance(context, clip.getAbsolutePath(), success);
            try {
                writer.getClass().getMethod("call").invoke(writer);
                Uri row = find(context, clip.getName());
                if (row == null || !status.getField("element").getBoolean(success))
                    throw new AssertionError("gallery copy failed");
                try (InputStream input = context.getContentResolver().openInputStream(row)) {
                    if (!Arrays.equals(readClip(input), ProbeConfig.CLEAN ? clean : ordinary))
                        throw new AssertionError("saved video differs from expected payload");
                }
            } finally {
                Uri row = find(context, clip.getName());
                if (row != null && context.getContentResolver().delete(row, null, null) != 1)
                    throw new AssertionError("fixture cleanup failed");
            }
        } finally {
            Files.deleteIfExists(clip.toPath());
        }
    }

    private String verify(Context context, String scenario) throws Exception {
        boolean denied = scenario.equals("denied");
        boolean expectClean = ProbeConfig.CLEAN && scenario.equals("allowed");
        ClassLoader loader = context.getClassLoader();
        Class<?> item = loader.loadClass(FEED + "Aweme"), video = loader.loadClass(FEED + "Video");
        Class<?> permissions = loader.loadClass(FEED + "AwemeACLShare"), rule = loader.loadClass(FEED + "ACLCommonShare");
        Class<?> url = loader.loadClass("com.ss.android.ugc.aweme.base.model.UrlModel");
        Class<?> play = loader.loadClass(FEED + "VideoUrlModel");
        Object entry = item.getConstructor().newInstance(), clip = video.getConstructor().newInstance();
        Object tree = permissions.getConstructor().newInstance(), acl = rule.getConstructor().newInstance();
        permissions.getMethod("setDownloadGeneral", rule).invoke(tree, acl);
        permissions.getMethod("setDownloadMaskPanel", rule).invoke(tree, acl);
        item.getMethod("setAwemeACLShareInfo", permissions).invoke(entry, tree);
        item.getMethod("setVideo", video).invoke(entry, clip);
        item.getMethod("setAid", String.class).invoke(entry, "foxtok-probe");
        rule.getMethod("setCode", int.class).invoke(acl, denied ? 1 : 0);
        rule.getMethod("setShowType", int.class).invoke(acl, scenario.equals("hidden") ? 0 : 2);
        rule.getMethod("setTranscode", int.class).invoke(acl, 3);
        Object ordinary = source(url, url, "standard");
        boolean missing = scenario.equals("missing");
        boolean duplicate = scenario.equals("duplicate");
        Object without = missing ? null : source(url, url, duplicate ? "standard" : "without");
        Object h264 = missing ? null : source(play, url, duplicate ? "standard" : "h264");
        // Both native options can be chosen depending on the core's feature flags.
        String bad = switch (scenario) {
            case "http" -> "http://example.invalid/without";
            case "userinfo" -> "https://test@example.invalid/without";
            case "badUri" -> "https://example.invalid/invalid path";
            case "mixed" -> "https://example.invalid/standard";
            default -> null;
        };
        if (bad != null) {
            Method set = url.getMethod("setUrlList", List.class);
            for (Object candidate : new Object[]{without, h264})
                set.invoke(candidate, Arrays.asList("https://example.invalid/valid", bad));
        }
        item.getMethod("setPreventDownload", boolean.class).invoke(entry, scenario.equals("prevent"));
        item.getMethod("setNeedTTSWatermarkWhenDownload", boolean.class).invoke(entry, scenario.equals("required"));
        rule.getMethod("setMute", boolean.class).invoke(acl, scenario.equals("mute"));
        video.getMethod("setEnableIntertrustDrm", boolean.class).invoke(clip, scenario.equals("drm"));
        video.getMethod("setDownloadAddr", url).invoke(clip, ordinary);
        video.getMethod("setDownloadNoWatermarkAddr", url).invoke(clip, without);
        video.getMethod("setPlayAddr", play).invoke(clip, h264);
        Class<?> factory = loader.loadClass("X.1A4j");
        Method build = factory.getMethod("LIZ", Context.class, loader.loadClass("X.1Rlg"), item,
                String.class, String.class, boolean.class, String.class, int.class, String.class, String.class,
                int.class, boolean.class);
        Object request = build.invoke(null, context, null, entry, "foxtok", "foxtok", false, "download_action",
                0, "download", "foxtok", 0, false);
        Class<?> requestType = loader.loadClass("X.1A4d");
        if (!requestType.isInstance(request)) throw new AssertionError("wrong builder");
        boolean noWater = (boolean) requestType.getMethod("LJIIJJI").invoke(request);
        Object selected = requestType.getField("LJIILL").get(request);
        Object chosen = selected.getClass().getField("LIZ").get(selected);
        String cache = (String) selected.getClass().getField("LIZIZ").get(selected);
        if (noWater != expectClean || (expectClean ? chosen != without && chosen != h264 : chosen != ordinary))
            throw new AssertionError(scenario + " mode " + noWater + " standard " + (chosen == ordinary));
        if ((int) rule.getMethod("getTranscode").invoke(acl) != 3 ||
                (int) rule.getMethod("getCode").invoke(acl) != (denied ? 1 : 0))
            throw new AssertionError("ACL changed");
        if (cache == null || cache.isEmpty()) throw new AssertionError("no cache key");
        if (scenario.equals("allowed")) {
            List<?> urls = (List<?>) url.getMethod("getUrlList").invoke(chosen);
            gallery(context, (String) urls.get(0));
        }
        return cache;
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            android.util.Log.i("RequestProbe", "checking fixture");
            if (!Build.MODEL.startsWith("sdk_gphone"))
                throw new AssertionError("emulator required");
            Context context = getTargetContext();
            if (context == null) throw new IllegalStateException("host context unavailable");
            context = context.createPackageContext(context.getPackageName(), Context.CONTEXT_INCLUDE_CODE);
            if (context.getApplicationContext() != null) context = context.getApplicationContext();
            android.util.Log.i("RequestProbe", "application ready");
            String first = verify(context, "allowed");
            String[] guards = {"denied", "hidden", "missing", "duplicate", "prevent", "required",
                    "mute", "drm", "http", "userinfo", "badUri", "mixed"};
            for (String scenario : guards) {
                String standard = verify(context, scenario);
                if (ProbeConfig.CLEAN && first.equals(standard)) throw new AssertionError("same cache key " + scenario);
            }
            result.putString("result", (ProbeConfig.CLEAN ? "native builder clean, separate cache keys" :
                    "disabled, native builder standard") + ", standard for " +
                    Arrays.toString(guards) + ", gallery bytes matched, ACL intact");
            android.util.Log.i("RequestProbe", "success");
            finish(-1, result);
        } catch (Throwable error) {
            while (error.getCause() != null) error = error.getCause();
            android.util.Log.e("RequestProbe", "failure", error);
            result.putString("failure", error.getClass().getName() + " " + error.getMessage() +
                    " " + (error.getStackTrace().length == 0 ? "" : error.getStackTrace()[0]));
            finish(0, result);
        }
    }
}

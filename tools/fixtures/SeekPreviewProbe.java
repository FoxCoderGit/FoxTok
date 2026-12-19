package dev.foxtok.requestprobe;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Detached TikTok seek controller, no network dispatch or interaction with a live feed. */
public final class SeekPreviewProbe extends Instrumentation {
    public SeekPreviewProbe() {
        new Handler(Looper.getMainLooper()).postDelayed(this::start, 3000);
    }

    @Override public void onStart() {
        new Handler(Looper.getMainLooper()).post(() -> {
            Bundle result = new Bundle();
            try {
                if (!Build.MODEL.startsWith("sdk_gphone")) throw new AssertionError("emulator required");
                Context target = getTargetContext();
                Context context = target.createPackageContext(target.getPackageName(), Context.CONTEXT_INCLUDE_CODE);
                if (context.getApplicationContext() != null) context = context.getApplicationContext();
                probe(context, result);
                result.putString("result", "native seek controller checked");
                finish(-1, result);
            } catch (Throwable e) {
                while (e.getCause() != null) e = e.getCause();
                android.util.Log.e("SeekProbe", "failure", e);
                result.putString("failure", e.getClass().getName() + " " + e.getMessage() +
                        " " + (e.getStackTrace().length == 0 ? "" : e.getStackTrace()[0]));
                finish(0, result);
            }
        });
    }

    private static void probe(Context context, Bundle result) throws Exception {
        ClassLoader loader = context.getClassLoader();
        Class<?> owner = loader.loadClass("X.050f");
        FrameLayout panel = new FrameLayout(context);
        for (int id : new int[]{2131369654,2131397512,2131369655}) {
            View child = new View(context);
            child.setId(id);
            panel.addView(child);
        }
        ImageView image = new ImageView(context);
        panel.addView(image);
        Object bar = loader.loadClass("X.06AQ").getConstructor(Context.class, AttributeSet.class).newInstance(context, null);
        panel.addView((View) bar);
        Object controller = owner.getConstructors()[0].newInstance(bar, panel, null, image, null, null, null);
        Method eligible = owner.getMethod("LJI");
        String base = "com.ss.android.ugc.aweme.feed.model.";
        Class<?> aweme = loader.loadClass(base+"Aweme"), video = loader.loadClass(base+"Video");
        Class<?> sheet = loader.loadClass(base+"BigThumb");
        Object entry = aweme.getConstructor().newInstance(), clip = video.getConstructor().newInstance();
        aweme.getMethod("setAid", String.class).invoke(entry, "foxtok-seek-probe");
        aweme.getMethod("setVideo", video).invoke(entry, clip);
        video.getMethod("setDuration", double.class).invoke(clip, 12000.0);
        owner.getField("LLJLL").set(controller, entry);
        owner.getField("LLJZ").set(controller, entry);
        result.putBoolean("empty", (boolean) eligible.invoke(controller));
        Object tiles = sheet.getConstructor().newInstance();
        sheet.getField("imgUrls").set(tiles, Collections.singletonList("https://example.invalid/tiles.png"));
        sheet.getField("imgUris").set(tiles, Collections.singletonList("tiles.png"));
        sheet.getField("duration").setDouble(tiles, 12.0);
        sheet.getField("interval").setDouble(tiles, 6.0);
        sheet.getField("imgNum").setLong(tiles, 2L);
        sheet.getField("imgXLen").setLong(tiles, 2L);
        sheet.getField("imgYLen").setLong(tiles, 1L);
        sheet.getField("imgXSize").setLong(tiles, 32L);
        sheet.getField("imgYSize").setLong(tiles, 48L);
        video.getMethod("setBigThumbs", List.class).invoke(clip, Collections.singletonList(tiles));
        boolean first = (boolean) eligible.invoke(controller);
        result.putBoolean("eligible", first);
        sheet.getField("imgXSize").setLong(tiles, 0L);
        result.putBoolean("bad", (boolean) eligible.invoke(controller));
        sheet.getField("imgXSize").setLong(tiles, 32L);
        owner.getField("LLJZ").set(controller, null);
        result.putBoolean("stale", (boolean) eligible.invoke(controller));
        owner.getField("LLJZ").set(controller, entry);
        owner.getField("LLLLIIIILLL").setBoolean(controller, false);
        if ((boolean) eligible.invoke(controller)) throw new AssertionError("native disable lost");
        owner.getField("LLLLIIIILLL").setBoolean(controller, true);
        if (first) {
            Class<?> binder = loader.loadClass("X.051V");
            binder.getMethod("invoke", Object.class).invoke(binder.getConstructor(owner).newInstance(controller), image);
            if (!(boolean) owner.getMethod("LJIJI").invoke(controller)) throw new AssertionError("renderer unavailable");
            Object renderer = owner.getField("LLLLII").get(controller);
            try {
                checkTimeline(controller, image, renderer, loader);
                result.putString("timeline", "3,9,1");
                checkDecoder(context, renderer, loader);
                result.putString("decoder", "two tiles");
            } finally {
                renderer.getClass().getMethod("LIZIZ").invoke(renderer);
            }
        }
    }

    private static void checkTimeline(Object controller, ImageView image, Object renderer, ClassLoader loader)
            throws Exception {
        // A local observer receives the renderer's time requests instead of dispatching them to the CDN.
        Class<?> type = renderer.getClass();
        Field sink = type.getField("LJIIIZ");
        if (type.getField("LJIILJJIL").get(renderer) == null ||
                type.getField("LJIILLIIL").get(renderer) != type.getField("LJIIZILJ").get(renderer))
            throw new AssertionError("renderer not initialized");
        List<Integer> times = new ArrayList<>();
        Object observer = Proxy.newProxyInstance(loader, new Class<?>[]{sink.getType()}, (p, m, args) -> {
            if (!"onNext".equals(m.getName())) throw new AssertionError(m.getName());
            times.add((Integer) args[0]);
            return null;
        });
        sink.set(renderer, observer);
        Class<?> callback = loader.loadClass("X.051Z");
        Object progress = callback.getConstructor(controller.getClass()).newInstance(controller);
        Method update = callback.getMethod("invoke", Object.class, Object.class);
        for (int position : new int[]{2500, 2500, 7500, 1000}) update.invoke(progress, position, image);
        if (!times.equals(Arrays.asList(3,9,1)) || sink.get(renderer) != observer)
            throw new AssertionError("unexpected timeline " + times);
    }

    private static void checkDecoder(Context context, Object renderer, ClassLoader loader) throws Exception {
        File path = File.createTempFile("fox-seek", ".png", context.getCacheDir());
        try {
            Bitmap tiles = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888);
            tiles.eraseColor(Color.BLUE);
            for (int x = 0; x < 32; x++) for (int y = 0; y < 48; y++) tiles.setPixel(x, y, Color.RED);
            try (FileOutputStream out = new FileOutputStream(path)) {
                if (!tiles.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new AssertionError("image");
            }
            tiles.recycle();
            Method decode = renderer.getClass().getMethod("LIZLLL", String.class, Rect.class, loader.loadClass("X.0Xaq"));
            for (int i = 0; i < 2; i++) {
                Bitmap frame = (Bitmap) decode.invoke(renderer, path.getPath(), new Rect(i*32,0,(i+1)*32,48),null);
                if (frame.getWidth() != 32 || frame.getHeight() != 48 || frame.getPixel(16,24) !=
                        (i == 0 ? Color.RED : Color.BLUE)) throw new AssertionError("unexpected tile");
                frame.recycle();
            }
        } finally {
            renderer.getClass().getMethod("LJII").invoke(renderer);
            if (!path.delete()) throw new AssertionError("fixture cleanup");
        }
    }
}

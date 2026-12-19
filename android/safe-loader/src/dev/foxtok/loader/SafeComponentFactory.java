package dev.foxtok.loader;

import android.app.AppComponentFactory;
import android.app.Activity;
import android.app.Application;
import android.app.Service;
import android.content.ContentProvider;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import dalvik.system.PathClassLoader;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipFile;
import org.json.JSONObject;

/** Runs before the upstream meta-loader can observe a partially extracted cached APK. */
public final class SafeComponentFactory extends AppComponentFactory {
    private static volatile ClassLoader settings;

    private static synchronized void loadSettings(File module, ClassLoader parent) throws Exception {
        if (settings != null) return;
        ClassLoader verified = new PathClassLoader(module.getAbsolutePath(), parent);
        Class<?> environment = verified.loadClass("dev.foxtok.bootstrap.EmbeddedEnvironment");
        environment.getMethod("setModulePath", String.class)
                .invoke(environment.getField("INSTANCE").get(null), module.getAbsolutePath());
        settings = verified;
    }

    @Override public Application instantiateApplication(ClassLoader cl, String name)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        return settings == null ? super.instantiateApplication(cl, name) : new Application();
    }

    @Override public Activity instantiateActivity(ClassLoader cl, String name, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        return super.instantiateActivity(settings == null ? cl : settings, name, intent);
    }

    @Override public ContentProvider instantiateProvider(ClassLoader cl, String name)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        return super.instantiateProvider(settings == null ? cl : settings, name);
    }

    @Override public Service instantiateService(ClassLoader cl, String name, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        return super.instantiateService(settings == null ? cl : settings, name, intent);
    }

    public SafeComponentFactory() {
        try {
            ClassLoader loader = getClass().getClassLoader();
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object thread = activityThread.getDeclaredMethod("currentActivityThread").invoke(null);
            if (thread != null) {
                Field boundField = activityThread.getDeclaredField("mBoundApplication"); boundField.setAccessible(true);
                Object bound = boundField.get(thread);
                Field infoField = bound.getClass().getDeclaredField("appInfo"); infoField.setAccessible(true);
                ApplicationInfo info = (ApplicationInfo) infoField.get(bound);
                if (!"com.zhiliaoapp.musically".equals(info.packageName)) throw new SecurityException("Unexpected host");
                File apk = new File(info.sourceDir);
                try (ZipFile zip = new ZipFile(apk)) {
                    var entry = zip.getEntry("assets/foxtok-bootstrap.json");
                    if (entry == null || entry.getSize() > 2048) throw new SecurityException("Missing bootstrap metadata");
                    JSONObject metadata;
                    try (var input = zip.getInputStream(entry)) {
                        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                        byte[] buffer = new byte[512]; int n;
                        while ((n = input.read(buffer)) != -1) {
                            if (bytes.size() + n > 2048) throw new SecurityException("Bootstrap metadata too large");
                            bytes.write(buffer, 0, n);
                        }
                        metadata = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                    }
                    File module = CacheFiles.prepare(apk, new File(info.dataDir, "cache"), metadata.getString("moduleSha256"), metadata.getString("coreSha256"));
                    // The settings process only needs the verified module. Loading the host's
                    // entire dex set here duplicates the main process's startup memory cost.
                    if ("com.zhiliaoapp.musically:foxtok".equals(Application.getProcessName())) {
                        loadSettings(module, loader);
                        return;
                    }
                }
            }
            // Initializing this existing class preserves upstream's exact bootstrap timing.
            Class.forName("org.lsposed.lspatch.metaloader.LSPAppComponentFactoryStub", true, loader);
        } catch (Throwable failure) { throw new IllegalStateException("FoxTok loader integrity check failed", failure); }
    }
}

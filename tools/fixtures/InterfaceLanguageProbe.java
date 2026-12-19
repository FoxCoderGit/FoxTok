package dev.foxtok.requestprobe;

import android.app.Instrumentation;
import android.content.Context;
import android.content.res.Resources;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.telephony.TelephonyManager;
import java.lang.reflect.Method;
import java.util.Locale;

/** Check the application locale and native i18n layer without changing language preferences. */
public final class InterfaceLanguageProbe extends Instrumentation {
    public InterfaceLanguageProbe() {
        new Handler(Looper.getMainLooper()).postDelayed(this::start, 4500);
    }

    private static String tag(Locale value) {
        return value == null ? "none" : value.toLanguageTag();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            if (!Build.MODEL.startsWith("sdk_gphone")) throw new AssertionError("emulator required");
            Context target = getTargetContext();
            Context host = target.createPackageContext(target.getPackageName(), Context.CONTEXT_INCLUDE_CODE);
            if (host.getApplicationContext() != null) host = host.getApplicationContext();
            ClassLoader loader = host.getClassLoader();
            Class<?> service = loader.loadClass("com.tiktok.ef.i18nimpl.service.I18nManagerServiceImpl");
            Object i18n = service.getConstructor().newInstance();
            Method saved = loader.loadClass("X.091O").getMethod("LIZ", Context.class, String.class, String.class);
            for (String key : new String[]{"key_current_locale", "pref_language_key", "key_current_region"}) {
                String value = (String) saved.invoke(null, host, key, "none");
                result.putString(key, value == null || value.isEmpty() ? "none" : value);
            }
            result.putString("android",tag(Resources.getSystem().getConfiguration().getLocales().get(0)));
            result.putString("app",tag(host.getResources().getConfiguration().getLocales().get(0)));
            result.putString("sim",host.getSystemService(TelephonyManager.class).getSimCountryIso());
            result.putString("service",tag((Locale) service.getMethod("LJIIJJI",Context.class).invoke(i18n,host)));
            result.putString("early",tag((Locale) loader.loadClass("X.08dh").getMethod("LIZ",Context.class).invoke(null,host)));
            result.putString("reword",tag((Locale) loader.loadClass("com.ss.android.ugc.aweme.nxreword.manager.NxRewordManager")
                    .getMethod("LIZIZ").invoke(null)));
            result.putString("result","native language readers checked");
            finish(-1, result);
        } catch (Throwable e) {
            while (e.getCause() != null) e = e.getCause();
            result.putString("failure", e.getClass().getName() + " " + e.getMessage() +
                    " " + (e.getStackTrace().length == 0 ? "" : e.getStackTrace()[0]));
            finish(0, result);
        }
    }
}

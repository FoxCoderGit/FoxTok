package dev.foxtok.runtime;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import java.util.Locale;
import java.util.Set;

/** Routes direct website containers to the selected browser, preserving authentication flows. */
final class BrowserLinks {
    static final Set<String> CONTAINERS = Set.of(
            "com.ss.android.ugc.aweme.crossplatform.activity.CrossPlatformActivity",
            "com.bytedance.hybrid.spark.page.SparkActivity");
    private static final Set<String> AUTH_PARAMETERS = Set.of(
            "redirect_uri", "client_id", "response_type", "code_challenge", "oauth_token", "state", "code");

    private BrowserLinks() {}

    static boolean externalWebsite(String value) {
        if (value == null || value.length() > 8192 || value.matches("(?s).*\\s.*")) return false;
        Uri uri = Uri.parse(value);
        if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) return false;
        String domain = uri.getHost();
        if (domain == null || domain.isEmpty() || uri.getUserInfo() != null) return false;
        domain = domain.toLowerCase(Locale.ROOT);
        while (domain.endsWith(".")) domain = domain.substring(0, domain.length() - 1);
        if (domain.equals("tiktok.com") || domain.endsWith(".tiktok.com") ||
                domain.equals("tiktokv.com") || domain.endsWith(".tiktokv.com") ||
                domain.equals("musical.ly") || domain.endsWith(".musical.ly")) return false;
        String path = uri.getPath();
        if (path != null && (path.toLowerCase(Locale.ROOT).matches(".*(?:oauth|authorize|login|signin|callback).*") ||
                path.toLowerCase(Locale.ROOT).matches(".*(?:^|/)auth(?:/.*|$)"))) return false;
        for (String parameter : uri.getQueryParameterNames()) {
            if (AUTH_PARAMETERS.contains(parameter.toLowerCase(Locale.ROOT))) return false;
        }
        return true;
    }

    static Intent plan(Context context, Intent original, int requestCode) {
        if (requestCode >= 0 || original == null || original.getComponent() == null ||
                !context.getPackageName().equals(original.getComponent().getPackageName()) ||
                !CONTAINERS.contains(original.getComponent().getClassName())) return null;
        String url = original.getDataString();
        if (url == null) url = original.getStringExtra("url");
        if (!externalWebsite(url)) return null;
        Intent external = new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // Let Android resolve its browser category. Package visibility can hide the selected
        // browser from resolveActivity() even though startActivity() is permitted.
        external.setSelector(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER));
        return external;
    }
}

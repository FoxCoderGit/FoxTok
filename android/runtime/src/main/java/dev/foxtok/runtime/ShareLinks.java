package dev.foxtok.runtime;

import android.net.Uri;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Removes known attribution keys only from direct public TikTok links. */
final class ShareLinks {
    private static final Set<String> TRACKING = Set.of(
            "_r", "_t", "_d", "share_app_id", "share_item_id", "share_link_id",
            "share_iid", "share_uid", "share_scene", "share_author_id", "timestamp",
            "sec_user_id", "u_code", "user_id", "utm_campaign", "utm_medium", "utm_source");

    private ShareLinks() {}

    static String clean(String input, boolean profiles) {
        if (input.length() > 8192 || !input.startsWith("https://") || input.matches("(?s).*\\s.*")) return input;
        Uri uri = Uri.parse(input);
        String authority = uri.getEncodedAuthority();
        if (!"www.tiktok.com".equalsIgnoreCase(authority) && !"tiktok.com".equalsIgnoreCase(authority)) return input;
        String path = uri.getEncodedPath();
        if (path == null) return input;
        boolean post = path.matches("/@[A-Za-z0-9_.]{1,32}/(?:video|photo)/[0-9]{1,30}/?");
        boolean profile = profiles && path.matches("/@[A-Za-z0-9_.]{1,32}/?");
        if (!post && !profile) return input;
        String query = uri.getEncodedQuery();
        if (query == null) return input;
        // Preserve unknown parameters and their encoding, including known signing fields.
        List<String> keep = new ArrayList<>();
        int removed = 0;
        for (String parameter : query.split("&", -1)) {
            String name = parameter.split("=", 2)[0];
            if (TRACKING.contains(Uri.decode(name))) removed++;
            else keep.add(parameter);
        }
        if (removed == 0) return input;
        return uri.buildUpon().encodedQuery(keep.isEmpty() ? null : String.join("&", keep)).build().toString();
    }
}

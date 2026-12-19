package dev.foxtok.runtime;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/** Restrict only the player kit's copy. Keep the feed and download models intact. */
final class PlaybackVariants {
    static final String PACKAGE = "com.ss.android.ugc.playerkit.simapicommon.model.";
    private final Class<?> variant;
    private final Method rate;
    private final Method width;
    private final Method height;
    private final Method codec;

    PlaybackVariants(ClassLoader loader) throws ReflectiveOperationException {
        variant = Class.forName(PACKAGE + "SimBitRate", false, loader);
        rate = variant.getMethod("getBitRate");
        width = variant.getMethod("getVideoWidth");
        height = variant.getMethod("getVideoHeight");
        codec = variant.getMethod("isBytevc1");
    }

    List<?> select(List<?> source, JSONObject settings) {
        String mode = settings.optString("player-quality", "auto");
        String encoding = settings.optString("player-codec", "auto");
        int kbps = settings.optInt("player-bitrate", 0);
        if (source.size() < 2 || source.size() > 128 || kbps < 0 || kbps > 10000) return source;
        if (mode.equals("auto") && encoding.equals("auto") && kbps == 0) return source;
        int maxSide;
        switch (mode) {
            case "480": maxSide = 480; break;
            case "720": maxSide = 720; break;
            case "1080": maxSide = 1080; break;
            case "low": case "high": case "auto": maxSide = Integer.MAX_VALUE; break;
            default: return source;
        }
        int requestedCodec = encoding.equals("avc") ? 0 : encoding.equals("bytevc1") ? 1 : -1;
        boolean lowest = mode.equals("low");
        boolean adaptive = mode.equals("auto");
        List<Object> eligible = new ArrayList<>();
        int bestPixels = 0;
        int bestRate = 0;
        try {
            for (Object entry : source) {
                if (!variant.isInstance(entry)) return source;
                if (requestedCodec >= 0 && (int) codec.invoke(entry) != requestedCodec) continue;
                int bitrate = (int) rate.invoke(entry);
                if (kbps > 0 && (bitrate <= 0 || bitrate > kbps * 1000)) continue;
                if (adaptive) {
                    eligible.add(entry);
                    continue;
                }
                int side = Math.min((int) width.invoke(entry), (int) height.invoke(entry));
                if (side <= 0 || side > maxSide) continue;
                int rank = side == bestPixels ? Integer.compare(bitrate, bestRate) : Integer.compare(side, bestPixels);
                if (!eligible.isEmpty() && (lowest ? rank > 0 : rank < 0)) continue;
                if (rank != 0) eligible.clear();
                bestPixels = side;
                bestRate = bitrate;
                eligible.add(entry);
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return source;
        }
        return eligible.isEmpty() || eligible.size() == source.size() ? source : eligible;
    }
}

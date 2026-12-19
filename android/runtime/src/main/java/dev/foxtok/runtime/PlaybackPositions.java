package dev.foxtok.runtime;

import java.util.LinkedHashMap;

/** Session-only progress in milliseconds. No writes to disk or TikTok's own cache. */
final class PlaybackPositions {
    private final LinkedHashMap<String, Long> positions = new LinkedHashMap<>();

    synchronized void remember(String id, long elapsed, long duration) {
        if (id == null || id.isEmpty() || id.length() > 80 || duration <= 0) return;
        positions.remove(id);
        if (elapsed < 2000 || elapsed >= duration - 2000 || elapsed > Integer.MAX_VALUE) return;
        positions.put(id, elapsed);
        if (positions.size() > 100) positions.remove(positions.keySet().iterator().next());
    }

    synchronized long lookup(String id, long duration) {
        Long position = positions.get(id);
        return position != null && position < duration - 2000 ? position : 0L;
    }

    synchronized void finish(String id) { positions.remove(id); }
    synchronized void clear() { positions.clear(); }
}

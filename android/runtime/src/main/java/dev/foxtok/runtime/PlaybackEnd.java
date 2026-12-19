package dev.foxtok.runtime;

/** One completion may only act on the same visible page and the same video. */
final class PlaybackEnd {
    enum Action { KEEP, PAUSE, NEXT }

    static Action decide(String mode, String completed, String current, int before, int page,
                         int expected, int count, int scrollState) {
        if (scrollState != 0 || completed == null || completed.isEmpty() || !completed.equals(current)
                || before != page || page < 0 || page >= count || expected != count) return Action.KEEP;
        if ("pause".equals(mode)) return Action.PAUSE;
        if ("next".equals(mode)) return page == count - 1 ? Action.PAUSE : Action.NEXT;
        return Action.KEEP;
    }
}

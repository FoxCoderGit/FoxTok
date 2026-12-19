package dev.foxtok.runtime;

import org.junit.Test;
import static dev.foxtok.runtime.PlaybackEnd.Action.*;
import static org.junit.Assert.assertEquals;

public class PlaybackEndTest {
    @Test public void behaviorIsOptIn() {
        assertEquals(KEEP, PlaybackEnd.decide("auto", "a", "a", 1, 1, 4, 4, 0));
        assertEquals(KEEP, PlaybackEnd.decide("unknown", "a", "a", 1, 1, 4, 4, 0));
        assertEquals(PAUSE, PlaybackEnd.decide("pause", "a", "a", 1, 1, 4, 4, 0));
        assertEquals(NEXT, PlaybackEnd.decide("next", "a", "a", 1, 1, 4, 4, 0));
        assertEquals(PAUSE, PlaybackEnd.decide("next", "a", "a", 3, 3, 4, 4, 0));
    }

    @Test public void staleVideoOrMovedPageCannotAdvance() {
        for (String mode : new String[]{"next", "pause"}) {
            assertEquals(KEEP, PlaybackEnd.decide(mode, "a", "b", 1, 1, 4, 4, 0));
            assertEquals(KEEP, PlaybackEnd.decide(mode, "", "", 1, 1, 4, 4, 0));
            assertEquals(KEEP, PlaybackEnd.decide(mode, null, null, 1, 1, 4, 4, 0));
            assertEquals(KEEP, PlaybackEnd.decide(mode, "a", "a", 1, 2, 4, 4, 0));
            assertEquals(KEEP, PlaybackEnd.decide(mode, "a", "a", 1, 1, 4, 4, 1));
            assertEquals(KEEP, PlaybackEnd.decide(mode, "a", "a", 1, 1, 4, 4, 2));
        }
    }

    @Test public void invalidOrUpdatingAdapterIsUntouched() {
        assertEquals(KEEP, PlaybackEnd.decide("next", "a", "a", 1, 1, 3, 4, 0));
        assertEquals(KEEP, PlaybackEnd.decide("next", "a", "a", 2, 2, 2, 2, 0));
        assertEquals(KEEP, PlaybackEnd.decide("next", "a", "a", 0, 0, 0, 0, 0));
        assertEquals(KEEP, PlaybackEnd.decide("next", "a", "a", -1, -1, 3, 3, 0));
    }
}

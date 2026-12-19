package dev.foxtok.engine;

import org.junit.Test;
import static org.junit.Assert.*;

public class ReleaseValidityTest {
    @Test public void expiredNetworkReleaseCannotBeAccepted() {
        assertTrue(ReleaseValidity.valid(100, 200, 150, false));
        assertFalse(ReleaseValidity.valid(100, 200, 200, false));
        assertFalse(ReleaseValidity.valid(100, 200, 300, false));
    }
    @Test public void acceptedReleaseKeepsWorkingOfflineAfterExpiry() {
        assertTrue(ReleaseValidity.valid(100, 200, 300, true));
        assertFalse(ReleaseValidity.valid(100, 90, 300, true));
        assertFalse(ReleaseValidity.valid(-1, 200, 300, true));
        assertFalse(ReleaseValidity.valid(1000, 2000, 300, true));
    }
}

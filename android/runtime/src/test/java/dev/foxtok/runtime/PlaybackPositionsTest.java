package dev.foxtok.runtime;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class PlaybackPositionsTest {
    @Test public void positionIsScopedToOneVideoAndClearedAtTheBoundaries() {
        PlaybackPositions memory = new PlaybackPositions();
        memory.remember("a", 1999, 10000);
        assertEquals(0L, memory.lookup("a", 10000));
        memory.remember("a", 2000, 10000);
        assertEquals(2000L, memory.lookup("a", 10000));
        assertEquals(0L, memory.lookup("b", 10000));
        assertEquals(0L, memory.lookup("a", 3500));
        memory.remember("a", 8000, 10000);
        assertEquals(0L, memory.lookup("a", 10000));
    }

    @Test public void lastHundredPositionsHaveBoundedLifetime() {
        PlaybackPositions memory = new PlaybackPositions();
        for (int i = 0; i < 101; i++) memory.remember("v" + i, 3000, 50000);
        assertEquals(0L, memory.lookup("v0", 50000));
        assertEquals(3000L, memory.lookup("v1", 50000));
        memory.finish("v1");
        assertEquals(0L, memory.lookup("v1", 50000));
        assertEquals(3000L, memory.lookup("v100", 50000));
        memory.clear();
        assertEquals(0L, memory.lookup("v100", 50000));
    }
}

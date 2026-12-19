package dev.foxtok.runtime;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public class SeekPreviewTest {
    @Test public void acceptsUsableTilesAndRejectsBadFrameMath() {
        assertTrue(SeekPreview.geometry(5, 4, 160, 90, 40, 2));
        assertFalse(SeekPreview.geometry(0, 4, 160, 90, 40, 2));
        assertFalse(SeekPreview.geometry(5, 4, -1, 90, 40, 2));
        assertFalse(SeekPreview.geometry(5, 4, 160, 90, Double.NaN, 2));
        assertFalse(SeekPreview.geometry(5, 4, 160, 90, 40, 0));
        assertFalse(SeekPreview.geometry(5, 4, 160, 90, 40, Double.POSITIVE_INFINITY));
        assertFalse(SeekPreview.geometry(Long.MAX_VALUE, 4, 160, 90, 40, 2));
        assertFalse(SeekPreview.geometry(65536, 65536, 1, 1, 40, 2));
    }

    @Test public void matchesEverySheetToItsAddress() {
        String link = "https://example.invalid/tiles?x=1";
        assertTrue(SeekPreview.addresses(Arrays.asList(link,link), Arrays.asList("one","two")));
        assertFalse(SeekPreview.addresses(Arrays.asList(link,link), Collections.singletonList("one")));
        assertFalse(SeekPreview.addresses(Collections.singletonList(link), null));
        for (String bad : new String[]{null, "file:///tiles", "http://example.invalid",
                "https://user@example.invalid", "https://", "https://a b"})
            assertFalse(SeekPreview.addresses(Collections.singletonList(bad), Collections.singletonList("one")));
        assertFalse(SeekPreview.addresses(Collections.singletonList(link), Collections.singletonList(" ")));
    }
}

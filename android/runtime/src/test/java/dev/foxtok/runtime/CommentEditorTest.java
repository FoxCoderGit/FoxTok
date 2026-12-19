package dev.foxtok.runtime;

import org.junit.Test;
import static org.junit.Assert.*;

public class CommentEditorTest {
    @Test public void neverReduceHigherNativeLimitsOrChangeSentinels() {
        assertEquals(10000, CommentEditor.limit(10000, "4000"));
        assertEquals(12000, CommentEditor.limit(12000, "10000"));
        assertEquals(-1, CommentEditor.limit(-1, "4000"));
        assertEquals(0, CommentEditor.limit(0, "10000"));
    }

    @Test public void explicitOptionsOnly() {
        assertEquals(2200, CommentEditor.limit(2200, "auto"));
        assertEquals(2200, CommentEditor.limit(2200, "99999999"));
        assertEquals(4000, CommentEditor.limit(2200, "4000"));
        assertEquals(10000, CommentEditor.limit(150, "10000"));
        assertNull(CommentEditor.preference("auto"));
        assertNull(CommentEditor.preference("unknown"));
        assertEquals(Boolean.TRUE, CommentEditor.preference("show"));
        assertEquals(Boolean.FALSE, CommentEditor.preference("hide"));
    }
}

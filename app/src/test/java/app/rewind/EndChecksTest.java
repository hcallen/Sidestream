package app.rewind;

import org.junit.Test;
import static org.junit.Assert.*;

public class EndChecksTest {
    @Test public void lateOfflineReplyCannotEndResumedStream() {
        StreamView.EndChecks checks = new StreamView.EndChecks();
        assertTrue(checks.change(true, LiveEnd.ASK, false));
        int first = checks.ticket();
        assertTrue(checks.accepts(first));
        assertEquals(1, checks.record(false));
        assertTrue(checks.change(false, LiveEnd.ASK, false));
        assertFalse(checks.accepts(first));
        assertTrue(checks.change(true, LiveEnd.ASK, false));
        assertFalse(checks.accepts(first));
        assertTrue(checks.accepts(checks.ticket()));
        assertEquals(1, checks.record(false));
        assertEquals(2, checks.record(false));
    }

    @Test public void disablingAndReenablingInvalidatesOldRequestAndAvoidsDuplicateTimers() {
        StreamView.EndChecks checks = new StreamView.EndChecks();
        assertFalse(checks.change(true, LiveEnd.OFF, false));
        assertFalse(checks.change(false, LiveEnd.RAID, false));
        assertTrue(checks.change(true, LiveEnd.RAID, false));
        int old = checks.ticket();
        assertFalse(checks.change(true, LiveEnd.ASK, false));
        assertTrue(checks.change(true, LiveEnd.OFF, false));
        assertFalse(checks.change(true, LiveEnd.OFF, false));
        assertTrue(checks.change(true, LiveEnd.ASK, false));
        assertFalse(checks.accepts(old));
    }
}

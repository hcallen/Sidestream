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

    /**
     * An ended live stream tried again with OK, and the service says the streamer is back: the next end counts like the
     * first, and the choices for the last one are dropped. Not on a guess (what was loaded can play on after an end),
     * not when the service couldn't tell, and not after a raid.
     */
    @Test public void aStreamThatCameBackCanEndAgain() throws Exception {
        String s = Sources.main("StreamView");
        ScreensTest.inOrder(Sources.method(s, "    final boolean retried() {"), "if (!retryOnOk()) return false;", "triedAgain();", "return true;");
        ScreensTest.inOrder(Sources.method(s, "    private void triedAgain() {"), "if (released || !endSeen || c == null || Raids.target(c) != null) return;",
                "final boolean back = Boolean.TRUE.equals(liveNow(c));", "if (back && !released && endSeen && now != null && now.key().equals(c.key())) liveAgain();");
        ScreensTest.inOrder(Sources.method(s, "    private void liveAgain() {"), "endSeen = pendingEnd = false;", "checks.change(false, LiveEnd.OFF, false);", "updateEndChecks();");
        // every OK (and play key) that tries again goes through it, on both players
        assertEquals(1, Sources.count(s, "retryOnOk()) "));
        assertEquals(0, Sources.count(Sources.main("WebStream"), "if (retryOnOk())"));
        assertEquals(2, Sources.count(Sources.main("WebStream"), "if (retried()) return;"));
        assertEquals("playing on is no sign of it: nothing else calls it", 1, Sources.count(s, "liveAgain();"));
        String show = Sources.method(Sources.main("LiveEnd"), "    private static void show(");
        ScreensTest.inOrder(show, "!s.over()", "retryIn(tries)", "if (s.over()) go.accept(auto);", "else Sheet.close(s.a);", "s.main.postDelayed(start, AFTER_MS);");
    }

    /** A service that can't be reached says neither: the end checks go on as if live, and an ended stream isn't taken to be back. */
    @Test public void aServiceThatCantTellSaysNeither() {
        java.util.Map<Service, Provider> before = new java.util.EnumMap<>(Provider.all);
        try {
            Provider.all.put(Service.KICK, new KickProvider() {
                @Override Channel channel(String slug) throws java.io.IOException {
                    if (slug.equals("down")) throw new java.io.IOException("no answer");
                    Channel c = new Channel();
                    c.service = Service.KICK;
                    c.id = slug;
                    c.live = slug.equals("on");
                    return c;
                }
            });
            assertEquals(Boolean.TRUE, StreamView.liveNow(kick("on")));
            assertEquals(Boolean.FALSE, StreamView.liveNow(kick("off")));
            assertNull(StreamView.liveNow(kick("down")));
            assertTrue(StreamView.stillLive(kick("on")));
            assertFalse(StreamView.stillLive(kick("off")));
            assertTrue("not known: asked again later, not ended", StreamView.stillLive(kick("down")));
        } finally {
            Provider.all.clear();
            Provider.all.putAll(before);
        }
    }

    private static Channel kick(String id) {
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = id;
        return c;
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

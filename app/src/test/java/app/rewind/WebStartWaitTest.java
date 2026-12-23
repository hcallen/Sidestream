package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Watch together starts its web players (Twitch, YouTube) a little apart, but the screen resumes them all at once:
 * a player that hasn't begun yet must not say "This stream isn't starting" (nor tap Twitch's start button), since
 * its wait hasn't started. Seen on the Fire TV with four Twitch streams: every tile said so within seconds.
 */
public class WebStartWaitTest {
    @Test
    public void noWaitBeforeItBegins() {
        assertEquals(-1, WebStream.waited(0, 5_000_000)); // up for hours, not begun: nothing to wait for yet
        assertEquals(35_000, WebStream.waited(1_000_000, 1_035_000)); // begun 35 s ago
        assertEquals(0, WebStream.waited(1_000_000, 1_000_000));
    }

    /** Alone, a stream that hasn't started in 30 s says how to move on; in multi-view, after a minute. */
    @Test
    public void longerWaitWithSeveral() throws Exception {
        assertEquals(30_000, WebStream.helpAfterMs(false));
        assertEquals(60_000, WebStream.helpAfterMs(true));
        assertTrue(DriftTest.src("WebStream.java").contains("if (waited > helpAfterMs(several())) sayStuck();"));
    }

    /** The loading help and the start taps come only once it has begun. */
    @Test
    public void passGateWaitsForTheStart() throws Exception {
        String s = DriftTest.src("WebStream.java");
        int at = s.indexOf("    private void passGate() {");
        String body = s.substring(at, s.indexOf("\n    }\n", at));
        int guard = body.indexOf("if (waited < 0) return;");
        assertTrue(body.contains("long waited = waited(openedAt, SystemClock.uptimeMillis());"));
        int says = body.indexOf("sayStuck();"); // the words "This stream isn't starting"
        assertTrue(says > 0 && Sources.method(s, "    private void sayStuck() {").contains("This stream isn't starting"));
        assertTrue(guard > 0 && guard < body.indexOf("tap(") && guard < says);
    }
}

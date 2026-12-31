package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * A live stream that ends can stop answering before its service says it's over: the player gives up with an error.
 * The service is then asked a few more times, and the screen says the stream has ended instead of the error code.
 */
public class LiveEndedAfterErrorTest {
    @Test
    public void askedFourTimesOverAFewMinutes() {
        assertEquals(15_000, NativeStream.endedAskDelay(0));
        assertEquals(30_000, NativeStream.endedAskDelay(1));
        assertEquals(60_000, NativeStream.endedAskDelay(2));
        assertEquals(120_000, NativeStream.endedAskDelay(3));
        assertEquals("then no more", -1, NativeStream.endedAskDelay(4));
        assertEquals(-1, NativeStream.endedAskDelay(9));
    }

    /** Both ways the player gives up on a live stream ask, and only for a live one. */
    @Test
    public void givingUpOnALiveStreamAsks() throws Exception {
        String src = Sources.main("NativeStream");
        ScreensTest.inOrder(src, "showMessage(I18n.f(\"Playback stopped: %s\", error.getErrorCodeName()) + tryAgain());",
                "if (video == null && channel != null) askIfEnded(channel, liveLoads, 0);");
        // Out of reloads after a stall: recover() and the stall watchdog both end in stopped(), which says so and asks.
        ScreensTest.inOrder(Sources.method(src, "    void recover() {"), "if (!recovery.retry()) {", "stopped();", "return;");
        ScreensTest.inOrder(Sources.method(src, "    void stopped() {"), "showMessage(stoppedSays(null));",
                "if (video == null && channel != null) askIfEnded(channel, liveLoads, 0);");
    }

    /** It says so only while that error is still up (OK pressed loads anew: a newer load), and goes on asking while still live. */
    @Test
    public void saysItEndedOnlyWhileTheErrorIsUp() throws Exception {
        String ask = Sources.method(Sources.main("NativeStream"), "    private void askIfEnded(Channel c, int load, int n) {");
        ScreensTest.inOrder(ask, "long wait = endedAskDelay(n);", "if (wait < 0) return;", "main.postDelayed(() -> {",
                "load != liveLoads || message.getVisibility() != View.VISIBLE) return;", "boolean live = stillLive(c);",
                "load != liveLoads || message.getVisibility() != View.VISIBLE) return;", "askIfEnded(c, load, n + 1);",
                "showMessage(I18n.t(\"The stream has ended.\"));", "liveEnded();", "}, wait);");
    }

    /** The question is the one the regular end-of-stream check asks: written once. */
    @Test
    public void oneWayOfAsking() throws Exception {
        String sv = Sources.main("StreamView");
        assertEquals(1, Sources.count(sv, "Provider.of(c.service).stillOn(c)"));
        assertTrue(Sources.method(sv, "    private void checkLiveEnd() {").contains("final boolean stillLive = stillLive(c);"));
        assertEquals(0, Sources.count(Sources.main("NativeStream"), "Provider.of(c.service).stillOn(c)"));
        assertEquals(0, Sources.count(sv + Sources.main("NativeStream"), "Provider.of(c.service).channel(c.id)"));
    }
}

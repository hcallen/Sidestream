package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;

import org.junit.Test;

/**
 * Multi-view: ◀ ▶ always move between streams, past ones included (they used to seek whenever their bar showed).
 * A past stream is moved through from its options (Rewind & fast-forward), as a live one is.
 */
public class MultiSeekTest {
    private static final int LEFT = KeyEvent.KEYCODE_DPAD_LEFT, RIGHT = KeyEvent.KEYCODE_DPAD_RIGHT,
            UP = KeyEvent.KEYCODE_DPAD_UP, DOWN = KeyEvent.KEYCODE_DPAD_DOWN;

    @Test
    public void sidewaysMovesBetweenStreamsEvenWithAPastStreamsBarUp() {
        // A past stream whose bar is up (it would take ◀ ▶ to seek): the arrows still move to the next stream
        assertTrue(StreamView.arrowMovesBetween(LEFT, true, true));
        assertTrue(StreamView.arrowMovesBetween(RIGHT, true, true));
        // A live stream going back through itself (started from Rewind & fast-forward) keeps them
        assertFalse(StreamView.arrowMovesBetween(LEFT, true, false));
        // Nothing on the stream wants them: they move, live or past
        assertTrue(StreamView.arrowMovesBetween(UP, false, true));
        assertTrue(StreamView.arrowMovesBetween(DOWN, false, false));
    }

    @Test
    public void hintSaysWhatTheArrowsDo() {
        assertEquals("OK  pause  ·  ◀ ▶  seek  ·  Hold OK  options", StreamView.seekHint(false, false, false)); // one stream
        assertEquals("OK  pause  ·  Hold OK  options", StreamView.seekHint(false, true, false)); // several: no ◀ ▶ seek
        assertEquals("◀ ▶  move", StreamView.seekHint(true, true, false)); // moving through it from its options
        // paused, OK plays (as the live bar says it)
        assertEquals("OK  play  ·  ◀ ▶  seek  ·  Hold OK  options", StreamView.seekHint(false, false, true));
        assertEquals("OK  play  ·  Hold OK  options", StreamView.seekHint(false, true, true));
        assertEquals(LiveBar.hint(true, false), StreamView.seekHint(false, true, true));
        assertEquals("◀ ▶  move", StreamView.seekHint(true, false, true));
    }

    /** Both players use the hint when their bar shows; the screen asks the shared rule; the options offer the way to seek. */
    @Test
    public void wiredInEveryPlayer() throws Exception {
        assertTrue(DriftTest.src("NativeStream.java").contains("seekBar.hint(seekHint());"));
        assertTrue(DriftTest.src("WebStream.java").contains("overlay.hint(seekHint());"));
        String mv = DriftTest.src("MultiView.java");
        assertTrue(mv.contains("if (arrow && arrowPicks(k, s)) {"));
        assertTrue(Sources.method(mv, "    private static boolean arrowPicks(int k, StreamView s) {").contains("return s == null || StreamView.arrowMovesBetween(k, s.usesArrow(k), s.video() != null);"));
        assertTrue(mv.contains("if (s.canSeek() && p != null) rows.add(new Sheet.Row(\"⏩  Rewind & fast-forward\""));
        assertTrue(mv.contains("if (seekKey(e)) return true;")); // seeking from the options comes before moving
    }

    /**
     * A live stream's bar names the keys on its own, but with several streams the screen's bar along the bottom says
     * them (and a lower stream's would sit under it): there it has none. Both players tell it at every layout.
     */
    @Test
    public void liveBarLeavesKeysToTheScreen() throws Exception {
        assertEquals("OK  pause  ·  Hold OK  options", LiveBar.hint(false, false));
        assertEquals("OK  play  ·  Hold OK  options", LiveBar.hint(true, false)); // paused: OK plays
        assertNull(LiveBar.hint(false, true));
        assertNull(LiveBar.hint(true, true));
        assertTrue(DriftTest.src("NativeStream.java").contains("if (liveBar != null) liveBar.setSeveral(several());"));
        assertTrue(DriftTest.src("WebStream.java").contains("if (liveBar != null) liveBar.setSeveral(several());"));
    }
}

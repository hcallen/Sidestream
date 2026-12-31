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

    /** Owner, 2026-12-31: only the key nobody would guess; with several streams the screen says it once for all of them. */
    @Test
    public void aBarNamesOnlyTheOptionsKey() {
        assertEquals("Hold OK  options", StreamView.barHint(false));
        assertNull(StreamView.barHint(true));
    }

    /** Both players use the hint when their bar shows; the screen asks the shared rule; the options offer the way to seek. */
    @Test
    public void wiredInEveryPlayer() throws Exception {
        assertTrue(DriftTest.src("NativeStream.java").contains("seekBar.hint(barHint(several()));"));
        assertTrue(DriftTest.src("WebStream.java").contains("overlay.hint(barHint(several()));"));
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
        assertTrue(Sources.method(DriftTest.src("LiveBar.java"), "    private void showHint() {").contains("String h = hasButtons() ? null : StreamView.barHint(several);"));
        assertTrue(DriftTest.src("NativeStream.java").contains("if (liveBar != null) liveBar.setSeveral(several());"));
        assertTrue(DriftTest.src("WebStream.java").contains("if (liveBar != null) liveBar.setSeveral(several());"));
    }
}

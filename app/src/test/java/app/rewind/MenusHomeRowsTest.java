package app.rewind;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Settings › Home › Rows: moving a row works on the order saved now. The phone page may have reordered the rows since
 * the TV drew them; a move made from what the TV drew would write that old order back.
 */
public class MenusHomeRowsTest {
    private static final List<String> NOW = Arrays.asList("past", "live", "continue", "groups", "watchlater", "guide", "following", "recent", "lineups");

    @Test public void movesFromWhereTheRowIsNow() {
        // Drawn with "past" sixth; the phone page has since put it first.
        assertEquals(Arrays.asList("live", "past", "continue", "groups", "watchlater", "guide", "following", "recent", "lineups"),
                SettingsActivity.movedRow(NOW, "past", 1));
        assertEquals(Arrays.asList("past", "continue", "live", "groups", "watchlater", "guide", "following", "recent", "lineups"),
                SettingsActivity.movedRow(NOW, "continue", -1));
    }

    @Test public void topAndBottomStopAtTheEnds() {
        assertEquals(Arrays.asList("recent", "past", "live", "continue", "groups", "watchlater", "guide", "following", "lineups"),
                SettingsActivity.movedRow(NOW, "recent", -NOW.size()));
        assertEquals(Arrays.asList("live", "continue", "groups", "watchlater", "guide", "following", "recent", "lineups", "past"),
                SettingsActivity.movedRow(NOW, "past", NOW.size()));
        assertEquals("already first: Move up changes nothing", NOW, SettingsActivity.movedRow(NOW, "past", -1));
        assertEquals("not there: nothing moves", NOW, SettingsActivity.movedRow(NOW, "gone", 1));
    }

    /** OK again on the same icon goes on moving the row; at an end, the highlight goes to the one that moves it back. */
    @Test public void theHighlightStaysOnWhatWasDone() {
        assertEquals("up, and more to go", 2, SettingsActivity.slotAfter(-1, 3, 9));
        assertEquals("up, now the first: down", 3, SettingsActivity.slotAfter(-1, 0, 9));
        assertEquals("down, and more to go", 3, SettingsActivity.slotAfter(1, 3, 9));
        assertEquals("down, now the last: up", 2, SettingsActivity.slotAfter(1, 8, 9));
        // The places of the row, its settings, up and down don't overlap the next row's.
        assertEquals(4, SettingsActivity.SLOTS);
    }

    @Test public void theRowMovesByIdInTheSavedOrder() throws Exception {
        String move = Sources.method(Sources.main("SettingsActivity"), "    private void moveHome(String id, int step) {");
        ScreensTest.inOrder(move, "List<String> now = store.moveHomeRow(id, step);", "rebuild(homeAt + now.indexOf(id) * SLOTS + slotAfter(step, now.indexOf(id), now.size()));");
    }

    /** ◀ and BACK close a row's open settings from anywhere among them, and only there (owner, 2026-12-29). */
    @Test public void backClosesTheOpenSettingsAndGoesToTheirRow() throws Exception {
        assertTrue(SettingsActivity.inOpen(42, 42, 45));
        assertTrue(SettingsActivity.inOpen(44, 42, 45));
        assertFalse("the last row's icons", SettingsActivity.inOpen(41, 42, 45));
        assertFalse("Reset to default order", SettingsActivity.inOpen(45, 42, 45));
        String src = Sources.main("SettingsActivity");
        ScreensTest.inOrder(Sources.method(src, "    private void leavePane() {"), "if (page != null) closePage();", "else if (inOpenRow(getCurrentFocus())) {",
                "int at = homeAt + store.homeRows().indexOf(homeOpen) * SLOTS;", "homeOpen = null;", "rebuild(at);", "} else focusNav();");
        assertTrue("◀ too, though the rows above begin further left", src.contains("if (next == null || !Ui.isInside(next, pane) || inOpenRow(f)) {"));
    }
}

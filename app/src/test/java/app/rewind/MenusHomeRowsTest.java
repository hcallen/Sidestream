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

    @Test public void theMenuMovesByIdInTheSavedOrder() throws Exception {
        String settings = Sources.main("SettingsActivity");
        String move = Sources.method(settings, "    private void moveRow(String id, int step, int firstIdx) {");
        ScreensTest.inOrder(move, "List<String> now = store.homeRows(), o = movedRow(now, id, step);", "if (!o.equals(now)) store.setHomeRows(o);",
                "rebuild(firstIdx + o.indexOf(id));");
        for (String row : new String[]{"moveRow(id, -1, my - pos)", "moveRow(id, 1, my - pos)", "moveRow(id, -order.size(), my - pos)",
                "moveRow(id, order.size(), my - pos)"})
            assertTrue(row, settings.contains(row));
        assertFalse("no move made from the order as drawn", settings.contains("moveRow(order,"));
    }
}

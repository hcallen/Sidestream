package app.rewind;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Emptying a grid, row or bar that has the highlight let Android give it to whatever was nearest (the search box, the
 * menu on the left), and nothing put it back when the results came. Search also built its whole grid again for each
 * service's answer.
 */
public class HomeFocusHeldTest {
    @Test public void theHighlightGoesBackToTheSameTileElseTheFirst() {
        List<Object> tags = Arrays.asList("KICK:a", "TWITCH:b", "KICK:c");
        assertEquals(1, FocusHold.target(tags, "TWITCH:b"));
        assertEquals("that one's gone", 0, FocusHold.target(tags, "TWITCH:z"));
        assertEquals("none had a tag", 0, FocusHold.target(tags, null));
        assertEquals("nothing to go to yet", -1, FocusHold.target(Collections.emptyList(), "KICK:a"));
    }

    /** Another service answering adds its tiles between the others (the lists are mixed); the tiles there stay. */
    @Test public void anotherAnswerOnlyAddsItsTilesInPlace() {
        List<String> kick = Arrays.asList("KICK:a", "KICK:b");
        List<String> mixed = Arrays.asList("KICK:a", "TWITCH:x", "KICK:b", "TWITCH:y");
        assertEquals(Arrays.asList(1, 3), FocusHold.inserts(kick, mixed));
        assertEquals("the first answer: every tile is new", Arrays.asList(0, 1), FocusHold.inserts(Collections.emptyList(), kick));
        assertTrue("the same again: nothing to add", FocusHold.inserts(kick, kick).isEmpty());
        assertNull("one shown has gone: drawn anew", FocusHold.inserts(mixed, kick.subList(0, 1)));
        assertNull("in another order: drawn anew", FocusHold.inserts(kick, Arrays.asList("KICK:b", "KICK:a")));
    }

    /** Search: a grid is emptied through the hold, and filled in place; the hold lets go when nothing more comes. */
    @Test public void searchKeepsTheHighlightInItsResults() throws Exception {
        String src = Sources.main("SearchActivity");
        assertEquals("grids are only emptied through the hold", 1, Sources.count(src, ".removeAllViews()"));
        ScreensTest.inOrder(Sources.method(src, "    private void empty(GridLayout grid)"), "FocusHold.take(grid);", "grid.removeAllViews();");
        String fill = Sources.method(src, "    private void fillGrid(");
        ScreensTest.inOrder(fill, "List<Integer> add = FocusHold.inserts(shown, next);", "if (add == null) {", "empty(grid);",
                "for (int i : add) addTile(grid, tile.apply(list.get(i)), list.get(i), widthDp, i);", "FocusHold.give(grid);");
        assertTrue(Sources.method(src, "    private void addTile(").contains("grid.addView(card, at, lp);"));
        ScreensTest.inOrder(Sources.method(src, "    private void loadLive()"), "empty(liveGrid);", "nothingMore(liveGrid);");
        ScreensTest.inOrder(Sources.method(src, "    private void liveAnswered("), "fillLive(topic, res, mine, allFailed);", "if (last) nothingMore(liveGrid);");
        ScreensTest.inOrder(Sources.method(src, "    private void searchChannels()"), "empty(channelGrid);", "nothingMore(channelGrid);",
                "showChannels(q, res, title + err);", "if (last) nothingMore(channelGrid);");
        assertTrue(Sources.method(src, "    private void showChannels(").contains("fillGrid(channelGrid,"));
        assertTrue(Sources.method(src, "    private void fillLive(").contains("fillGrid(liveGrid,"));
        assertFalse("the old redraw-all helper is gone", src.contains("keepFocus("));
    }

    /** The other screens that empty something with the highlight in it do it the same way. */
    @Test public void theOtherScreensHoldItTheSameWay() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("GuideActivity"), "    private void pills("), "FocusHold.take(bar);", "bar.removeAllViews();",
                "FocusHold.give(bar);", "FocusHold.release(bar, this::focusPage);");
        ScreensTest.inOrder(Sources.method(Sources.main("GroupsActivity"), "    private void actions("), "FocusHold.take(bar);", "bar.removeAllViews();",
                "bar.getChildAt(target).requestFocus();", "FocusHold.release(bar,");
        String channel = Sources.main("ChannelActivity");
        ScreensTest.inOrder(Sources.method(channel, "    void fillHeader()"), "FocusHold.take(header);", "header.removeAllViews();",
                ".requestFocus();", "FocusHold.release(header,");
        ScreensTest.inOrder(Sources.method(channel, "    private void fillGrid()"), "FocusHold.take(grid);", "grid.removeAllViews();",
                "FocusHold.release(grid,", "FocusHold.give(grid);");
        // The hold hands the highlight on before it lets go, so it never passes anywhere else.
        String hold = Sources.main("FocusHold");
        ScreensTest.inOrder(Sources.method(hold, "    static boolean give(ViewGroup g)"), "View to = next(g);", "to.requestFocus();", "drop(g);");
        ScreensTest.inOrder(Sources.method(hold, "    static void release(ViewGroup g, Runnable elsewhere)"), "if (g.isFocused()) elsewhere.run();", "drop(g);");
        assertTrue("moved on meanwhile: left there", Sources.method(hold, "    static boolean give(ViewGroup g)").contains("if (!g.isFocused()) {"));
    }

    /**
     * Home's rows are rebuilt through the same hold (it had its own way: the highlight passed through whatever was
     * nearest while the row was empty). A tile there can sit further in (a row inside a section), so the hold looks
     * for the tag below what's directly inside too.
     */
    @Test
    public void homeRowsRebuildThroughTheHold() throws Exception {
        String grown = Sources.method(Sources.main("MainActivity"), "    private void keepGrown(ViewGroup row, Runnable rebuild) {");
        ScreensTest.inOrder(grown, "View had = FocusHold.take(row);", "rebuild.run();", "View again = FocusHold.next(row);", "grown(had, again);",
                "if (!FocusHold.give(row)) FocusHold.release(row, this::focusTopLeft);");
        assertEquals("no way of its own left", 0, Sources.count(grown, "getCurrentFocus()"));
        assertEquals(0, Sources.count(grown, "requestFocus()"));
        String hold = Sources.main("FocusHold");
        ScreensTest.inOrder(Sources.method(hold, "    static View take(ViewGroup g)"), "if (had == null && v.getTag() != null) had = v;", "g.requestFocus();", "return had;");
        ScreensTest.inOrder(Sources.method(hold, "    static View next(ViewGroup g)"), "int at = target(tags, was);", "if (at < 0) return null;",
                "View deep = g.findViewWithTag(was);", "if (deep != null && deep != g) to = deep;", "return to;");
    }
}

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

    /**
     * Home checks who's live as you come back from a stream; pick a tile meanwhile and the row was drawn again under its
     * Watch live menu. The menu then had nothing to go back to: the highlight went to the screen's first view (a filter
     * pill), and the next OK opened that instead of the tile (owner, 2026-12-22).
     */
    @Test public void aMenuGoesBackToItsTileDrawnAgainUnderIt() throws Exception {
        List<Object> row = Arrays.asList("together", "c:kick:a", "c:kick:b", "c:kick:c");
        assertEquals("the same tile, wherever it is now", 2, FocusHold.target(row, "c:kick:b", 1));
        assertEquals("it went offline: the one in its place", 1, FocusHold.target(row, "c:kick:z", 1));
        assertEquals("the row is shorter now: its last", 3, FocusHold.target(row, "c:kick:z", 7));
        assertEquals("a view without a tag: its place", 2, FocusHold.target(row, null, 2));
        assertEquals("its place wasn't known", 0, FocusHold.target(row, "c:kick:z", -1));
        assertEquals("the row is empty", -1, FocusHold.target(Collections.emptyList(), "c:kick:b", 1));

        String sheet = Sources.main("Sheet");
        String origin = Sources.method(Sources.main("FocusHold"), "        View now(View content, ViewGroup not)");
        assertTrue(Sources.method(sheet, "private View origin()").contains("return from.now("));
        assertTrue("the menu on the left too", Sources.method(Sources.main("SideBar"), "    private void returnToContent()").contains("View to = last.now(content, null);"));
        assertTrue("still there: back to it", origin.contains("if (view == null || onScreen(view)) return view;"));
        assertTrue(origin.contains("target(tags(in), tag, at)"));
        assertTrue("its row went too: the same tile anywhere", origin.contains("content.findViewWithTag(tag)"));
        String close = Sources.method(sheet, "void dismiss()");
        ScreensTest.inOrder(close, "View to = origin();", "to.requestFocus();", "content.requestFocus();", "removeView(this);");
        assertFalse("not only what it remembered", close.contains("from.requestFocus()"));
        // Where it sat is noted as the menu opens, for a menu opened from a menu too.
        assertTrue(Sources.method(sheet, "static Sheet show(Activity a, String title, Rows rows)").contains("s.comeFrom(open, focus);"));
        assertTrue(Sources.method(sheet, "private static Sheet box(").contains("s.comeFrom(open, focus);"));
        String came = Sources.method(Sources.main("FocusHold"), "        void note(View v)");
        assertTrue(came.contains("at = in == null ? -1 : in.indexOfChild(v);"));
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
        ScreensTest.inOrder(Sources.method(src, "    private void liveAnswered("), "fillLive(topic, res, allFailed);", "if (last) nothingMore(liveGrid);");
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
        ScreensTest.inOrder(Sources.method(Sources.main("GroupActivity"), "    private void actions("), "FocusHold.take(bar);", "bar.removeAllViews();",
                "bar.getChildAt(target).requestFocus();", "FocusHold.release(bar,");
        String channel = Sources.main("ChannelActivity");
        ScreensTest.inOrder(Sources.method(channel, "    void fillHeader()"), "FocusHold.take(header);", "header.removeAllViews();",
                ".requestFocus();", "FocusHold.release(header,");
        ScreensTest.inOrder(Sources.method(channel, "    private void fillGrid()"), "FocusHold.take(grid);", "grid.removeAllViews();",
                "FocusHold.release(grid,", "FocusHold.give(grid);");
        // The hold hands the highlight on before it lets go, so it never passes anywhere else.
        String hold = Sources.main("FocusHold");
        ScreensTest.inOrder(Sources.method(hold, "    private static boolean give(ViewGroup g, int otherwise)"), "View to = next(g, otherwise);", "to.requestFocus();", "drop(g);");
        ScreensTest.inOrder(Sources.method(hold, "    static void release(ViewGroup g, Runnable elsewhere)"), "if (g.isFocused()) elsewhere.run();", "drop(g);");
        assertTrue("moved on meanwhile: left there", Sources.method(hold, "    private static boolean give(ViewGroup g, int otherwise)").contains("if (!g.isFocused()) {"));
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
        ScreensTest.inOrder(Sources.method(hold, "    private static View next(ViewGroup g, int otherwise)"), "int at = target(tags(g), was, otherwise);", "if (at < 0) return null;",
                "View deep = g.findViewWithTag(was);", "if (deep != null && deep != g) to = deep;", "return to;");
    }

    /** Unfollowing a category on Home threw the highlight to the top of the screen: the row was emptied without the hold. */
    @Test public void theCategoriesRowHoldsTheHighlight() throws Exception {
        String show = Sources.method(Sources.main("CategoryRow"), "    boolean show(List<Category> found, Runnable lost) {");
        ScreensTest.inOrder(show, "FocusHold.take(row);", "row.removeAllViews();", "row.addView(card, lp);", "if (!FocusHold.give(row)) FocusHold.release(row, lost);");
        // Home then goes to the one now in its place, as its other rows do.
        ScreensTest.inOrder(Sources.method(Sources.main("MainActivity"), "    private void fillCategories()"),
                "boolean hadFocus = holdFocus(getCurrentFocus(), catsRow);", "catTiles.show(own,", "if (hadFocus) restoreFocus(catsRow, null);");
    }

    /** With the menu open, a tile drawn again (new viewers) was no longer the one to go back to: → went to the page's first. */
    @Test public void theMenuGoesBackToATileDrawnAgain() throws Exception {
        String home = Sources.main("MainActivity");
        ScreensTest.inOrder(Sources.method(home, "    protected void onCreate(Bundle b)"), "if (now != col && Ui.isInside(now, col)) {", "lastContent = now;",
                "side.contains(now) && !side.contains(was)) holdFocus(lastContent, col);");
        ScreensTest.inOrder(Sources.method(home, "    private View cameFrom()"), "lastContent.isShown()) return lastContent;", "placeOf(spots.get(col), col);", "firstIn(col)");
        assertTrue(Sources.method(home, "    private void backToContent()").contains("View back = cameFrom();"));
        assertTrue("Back too", Sources.method(home, "    private boolean sideKey(").contains("View back = cameFrom();"));
        // Its own row first, then further out; and one way of finding it for the rows and the menu.
        ScreensTest.inOrder(Sources.method(home, "    private static View placeOf(Spot sp, ViewGroup row)"), "for (int i : sp.path) {", "way.add(v);",
                "for (int i = way.size() - 1; i >= 0 && same == null; i--) same = way.get(i).findViewWithTag(sp.tag);");
        assertTrue(Sources.method(home, "    private void restoreFocus(").contains("placeOf(spots.remove(row), row)"));
    }

    /** Setting a reminder took the highlighted Schedule tile away before the new one was there. */
    @Test public void aScheduleTileIsReplacedBeforeItGoes() throws Exception {
        String fill = Sources.method(Sources.main("MainActivity"), "    private void fillGuide(");
        assertFalse(fill.contains("removeViewAt("));
        ScreensTest.inOrder(fill, "keepGrown(guideRow, () -> {", "guideRow.removeAllViews();", "FocusHold.swap(guideRow, n, ");
        assertEquals(1, Sources.count(fill, "removeAllViews()"));
    }
}

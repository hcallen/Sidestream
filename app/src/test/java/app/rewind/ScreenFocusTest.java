package app.rewind;

import android.app.Activity;
import android.view.View;
import android.widget.PopupWindow;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

/** The highlight stays where it was when a screen redraws, and keys go to what's on top. */
public class ScreenFocusTest {
    // ---- A list open under a pill

    private static PopupWindow list(View content, boolean[] showing) {
        return new PopupWindow() {
            @Override public boolean isShowing() { return showing[0]; }
            @Override public View getContentView() { return content; }
        };
    }

    @Test public void thePhoneRemotesKeysGoToTheOpenList() throws Exception {
        Activity home = new Activity(), search = new Activity();
        View content = new View(home);
        boolean[] showing = {true};
        PopupWindow open = list(content, showing);
        Sheet.opened(home, open);
        assertSame(content, Sheet.openDropdown(home));
        assertNull("another screen's", Sheet.openDropdown(search));
        showing[0] = false;
        assertNull("closed", Sheet.openDropdown(home));
        assertTrue(Sources.method(Sources.main("Sheet"), "private static void showDropdown(").contains("opened(a, popup);"));
        String press = Sources.method(Sources.main("PhoneLink"), "private static void press(");
        assertTrue(press.contains("View list = Sheet.openDropdown(a);"));
        assertTrue(press.contains("View to = list != null ? list : a.getWindow().getDecorView();"));
        assertTrue(press.contains("keys.dispatchKeyEventFromInputMethod(to, "));
        assertFalse("handed to the screen, Android doesn't move the highlight", press.contains("a.dispatchKeyEvent("));
    }

    // ---- A channel's page

    @Test public void comingBackToAButtonDoesNotJumpToThePastStreamOpenedBefore() {
        assertEquals("9", ChannelActivity.focusedId(true, "v:9", "4"));
        assertNull("on Watch live", ChannelActivity.focusedId(true, "primary", "4"));
        assertNull("on something without a name", ChannelActivity.focusedId(true, null, "4"));
        assertEquals("nothing highlighted yet", "4", ChannelActivity.focusedId(false, null, "4"));
    }

    /** Ticking a group redraws the header under the menu: Back from it went to the first button, not to Groups. */
    @Test public void aMenuGoesBackToTheButtonDrawnAgainUnderIt() throws Exception {
        String header = Sources.method(Sources.main("ChannelActivity"), "void fillHeader()");
        assertTrue(header.contains("} else Sheet.returnTo(this, header, header.findViewWithTag(\"primary\"));"));
        String back = Sources.method(Sources.main("Sheet"), "static void returnTo(");
        assertTrue(back.contains("in.findViewWithTag(tag)"));
        assertTrue(back.contains("s.from(again != null ? again : otherwise);"));
        String grid = Sources.method(Sources.main("ChannelActivity"), "private void fillGrid()");
        assertTrue("a past stream's own menu", grid.contains("Sheet.returnTo(this, grid, grid.getChildAt(0));"));
    }

    /** A change to any other channel on the phone page built the whole top of this one's page again. */
    @Test public void theTopOfTheChannelPageIsBuiltAgainOnlyWhenItChanged() throws Exception {
        String src = Sources.main("ChannelActivity");
        assertTrue(Sources.method(src, "public void savedChanged()").contains("if (!drawn.same(header, headerFrom())) fillHeader();"));
        assertTrue("and it's remembered", Sources.method(src, "void fillHeader()").contains("drawn.same(header, headerFrom());"));
    }

    @Test public void theChannelPageKeepsItsButtonAndUnchangedTiles() throws Exception {
        String src = Sources.main("ChannelActivity");
        String header = Sources.method(src, "void fillHeader()");
        assertTrue(header.contains("if (inHeader) {"));
        assertTrue("every button can be found again", header.contains("start.setTag(\"start\");"));
        String grid = Sources.method(src, "private void fillGrid()");
        int same = grid.indexOf("if (changed != RowKeys.ALL && !videos.isEmpty()) {");
        assertTrue(same > 0 && same < grid.indexOf("grid.removeAllViews();"));
    }

    // ---- Groups

    /** A change from a row's menu leaves the highlight in the list: only opening or refreshing gives it to the pills. */
    @Test public void aChangeFromTheListDoesNotMoveToThePills() throws Exception {
        String src = Sources.main("GroupsActivity");
        assertTrue(Sources.method(src, "private void channelMenu(").contains("Ui.channelSheet(this, store, c, () -> reload(false),"));
        assertTrue(Sources.method(src, "private void reload(boolean focusBar)").contains("select(group == null ? \"\" : group.name, focusBar);"));
        assertTrue(Sources.method(src, "public void savedChanged()").contains("reload(false)"));
        String select = Sources.method(src, "private void select(String name, boolean focusBar)");
        int pills = select.indexOf("if (channels.isEmpty() && list.hasFocus() && bar.getChildCount() > 0) bar.getChildAt(0).requestFocus();");
        assertTrue("the last row gone: the pills, before the list lets go", pills > 0 && pills < select.indexOf("notifyDataSetChanged()"));
    }

    // ---- Search

    @Test public void hidingATileMovesToTheOneThatTakesItsPlace() {
        assertEquals(1, SearchActivity.tileAfter(0, 5));
        assertEquals(4, SearchActivity.tileAfter(3, 5));
        assertEquals("the last: the one before it", 3, SearchActivity.tileAfter(4, 5));
        assertEquals("the only one: none", -1, SearchActivity.tileAfter(0, 1));
    }

    // ---- Settings

    /** Back from a text box leaves the settings as from every other row; with the keyboard up it closes that first. */
    @Test public void backFromASettingsTextBoxGoesToTheSections() throws Exception {
        String keys = Sources.method(Sources.main("SettingsActivity"), "public boolean dispatchKeyEvent(");
        String back = keys.substring(keys.indexOf("KeyEvent.KEYCODE_BACK"));
        assertFalse("text boxes are no exception", back.contains("EditText"));
        assertTrue(back.contains("if (Ui.keyboardShowing(this)) Ui.hideKeyboard(f);\n                    else leavePane();"));
        // To the sections: from a page to its section's list first, from a Home row's open settings to that row.
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void leavePane() {"), "if (page != null) closePage();", "else if (inOpenRow(getCurrentFocus())) {", "} else focusNav();");
        assertTrue("Search asks the same way", Sources.method(Sources.main("SearchActivity"), "private boolean keyboardShowing()").contains("Ui.keyboardShowing(this)"));
    }

    /** A held ▼ passing onto About & updates as an update check ended (or the website changed something) closed Sidestream: its rows weren't there yet. */
    @Test public void aCheckThatEndsBeforeAboutIsDrawnIsNoError() throws Exception {
        SettingsActivity settings = HiddenChatterNoWayAroundTest.blank(SettingsActivity.class);
        java.lang.reflect.Field section = SettingsActivity.class.getDeclaredField("section");
        section.setAccessible(true);
        section.set(settings, SettingsActivity.ABOUT);
        settings.savedChanged(); // a NullPointerException before
    }

    /** Each change to a setting had the section list scroll and the line about the keys written twice, for a highlight that never left the settings. */
    @Test public void drawingTheSettingsAgainLeavesTheSectionListAlone() throws Exception {
        String src = Sources.main("SettingsActivity");
        ScreensTest.inOrder(Sources.method(src, "    private View navItem(String id, String icon, String label) {"), "t.setOnFocusChangeListener((v, has) -> {",
                "if (building) return;", "SideBar.revealHeading(navScroll);", "SideBar.snapToRows(navScroll, v);", "styleNav();");
        ScreensTest.inOrder(src, "root.getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {", "if (building) return;", "showKeys(keysAt(", "navPanel.setVisibility(");
        // The highlight is put back once: by build, or after it when it wasn't among the settings.
        String build = Sources.method(src, "    private void build(boolean resetScroll) {"), rebuild = Sources.method(src, "    private void rebuild(int keepIdx) {");
        assertEquals("with the one focusPane does", 1, Sources.count(build, "styleNav();"));
        ScreensTest.inOrder(build, "if (refocus) {", "focusAfter = keep;", "focusPane();", "building = false;", "styleNav();");
        ScreensTest.inOrder(rebuild, "focusAfter = keepIdx;", "build(false);", "focusAfter = -1;",
                "if (!inNav && !Sheet.isOpen(this) && !Ui.isInside(getCurrentFocus(), pane)) focusPane();");
        assertEquals(1, Sources.count(rebuild, "focusPane();"));
    }

    /** Back on Settings with a menu or a QR code open over it, the highlight went to a row behind that. */
    @Test public void comingBackLeavesTheHighlightInAnOpenMenu() throws Exception {
        String resume = Sources.method(Sources.main("SettingsActivity"), "    protected void onResume() {");
        ScreensTest.inOrder(resume, "Sheet open = Sheet.current(this);", "} else if ((inPane || !inNav) && open == null) focusPane();", "if (open != null) open.refresh();");
        assertEquals("the other one is for a language just changed", 2, Sources.count(resume, "focusPane();"));
    }

    /** An icon beside a row of Home that has nothing to do any more (turned off from the website meanwhile) can't take the highlight: its row does. */
    @Test public void anIconThatIsGoneHandsTheHighlightToItsRow() throws Exception {
        int first = 3; // three settings above Home's rows
        assertEquals("the first row's icons", 3, SettingsActivity.rowOf(first + SettingsActivity.DOWN, first));
        assertEquals("the third row's settings", 11, SettingsActivity.rowOf(12, first));
        assertEquals("a row itself", 11, SettingsActivity.rowOf(11, first));
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void focusPane() {"), "View v = pane.findViewWithTag(rowToFocus(want, idx));",
                "if (v != null && v.getVisibility() != View.VISIBLE) v = pane.findViewWithTag(rowOf(want, homeAt));", "v.requestFocus();");
    }

    /**
     * ◀ out of the box under Add by name and ▶ back went to a row above it, and a check of who's live took the
     * highlight from Following's pills to a row: only rows noted that they had it.
     */
    @Test public void boxesAndPillsGetTheHighlightBackToo() throws Exception {
        String src = Sources.main("SettingsActivity");
        ScreensTest.inOrder(Sources.method(src, "    private boolean notePlace() {"), "View f = getCurrentFocus();", "if (f == null || !Ui.isInside(f, pane)) return false;",
                "if (f.getTag() instanceof Integer) lastPaneIdx = (Integer) f.getTag();", "return true;");
        // Asked when leaving for the sections, before the settings are drawn again, and on coming back to the screen.
        ScreensTest.inOrder(Sources.method(src, "    private void focusNav() {"), "notePlace();", "n.requestFocus();");
        ScreensTest.inOrder(Sources.method(src, "    private void build(boolean resetScroll) {"), "boolean refocus = notePlace();", "pane.removeAllViews();");
        ScreensTest.inOrder(Sources.method(src, "    protected void onResume() {"), "boolean inPane = notePlace();", "build();");
        // Each has a place: the box, its dropdown and button, and the three pills.
        String box = Sources.method(src, "    private int serviceBox(");
        for (String part : new String[]{"pick", "field", "go"}) assertTrue(part, box.contains(part + ".setTag(idx++);"));
        ScreensTest.inOrder(Sources.method(src, "    private void followPills("), "GroupBar.sortPill(", "followBar.getChildAt(i).setTag(idx++);", "pane.addView(followBar);");
        // A row pressed long ago isn't where the highlight goes back to.
        String row = Sources.method(src, "    private View row(View label, View note, String value, Runnable run) {");
        assertTrue(row.contains("lastPaneIdx = my;"));
        assertFalse(row.contains("focusAfter"));
        ScreensTest.inOrder(Sources.method(src, "    private void addByName("), "section = TWITCH;", "focusAfter = 0;", "build(true);", "focusNav();");
    }

    // ---- Line-ups on Home

    private static Store.Lineup lineup() {
        Store.Lineup l = new Store.Lineup();
        l.name = "Evening";
        for (String id : new String[]{"chess", "music"}) {
            Channel c = new Channel();
            c.service = Service.KICK;
            c.id = c.login = c.name = id;
            l.channels.add(c);
        }
        return l;
    }

    private static List<Object> from(Store.Lineup l) {
        List<Object> out = new ArrayList<>();
        MainActivity.drawnFrom(out, l);
        return out;
    }

    /** Read from the saved settings again on every return to home: the same line-ups, though never the same objects. */
    @Test public void lineUpsAreDrawnAgainOnlyWhenOneChanged() throws Exception {
        RowKeys<String> drawn = new RowKeys<>();
        assertFalse("first time", drawn.same("row", from(lineup())));
        assertTrue(drawn.same("row", from(lineup())));
        Store.Lineup side = lineup();
        side.chatSide = "left"; // saved again with chat on the other side: says the same, opens differently
        assertFalse(drawn.same("row", from(side)));
        Store.Lineup fewer = lineup();
        fewer.channels.remove(1);
        assertFalse(drawn.same("row", from(fewer)));
        assertFalse("deleted", drawn.same("row", Collections.emptyList()));
        String fill = Sources.method(Sources.main("MainActivity"), "private void fillLineups()");
        assertTrue(fill.contains("boolean same = drawn.same(lineupsRow, from);\n        if (!same) lineupsRow.removeAllViews();"));
    }

    /**
     * A highlighted tile is drawn larger than the place it rests in: the screens with rows of tiles bring it on as it
     * is drawn, so the lowest row's tile isn't cut by the screen's bottom edge (owner, 2026-12-24).
     */
    @Test
    public void aHighlightedTileIsBroughtOnWhole() throws Exception {
        // 171 dp of tile at 2 px a dp: 6% larger is 20.5 px more, half of it at each end.
        assertEquals(11, Ui.focusGrowth(342));
        assertEquals(0, Ui.focusGrowth(0));
        assertEquals("a taller tile reaches further", 14, Ui.focusGrowth(460));
        String ui = Sources.main("Ui");
        assertTrue("the tile grows by the same measure", ui.contains("view.animate().scaleX(has ? FOCUS_SCALE : 1f).scaleY(has ? FOCUS_SCALE : 1f)"));
        String scroller = Sources.main("TileScroll");
        ScreensTest.inOrder(Sources.method(scroller, "    protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {"),
                "int more = Ui.focusGrowth(rect.height()) + room;",
                "grown.set(rect.left, Math.min(rect.top - more, from.applyAsInt(rect.top)), rect.right, rect.bottom + more);",
                "return super.computeScrollDeltaToGetChildRectOnScreen(grown);");
        for (String screen : new String[]{"MainActivity", "SearchActivity", "ChannelActivity"})
            assertTrue(screen, Sources.main(screen).contains(" scroll = new TileScroll(this);"));
    }

    /**
     * The highlighted tile stays where it is on screen when rows above it grow or shrink, whichever redraw did that:
     * a row that grew a moment after its redraw pushed the tile down 7 px each time, till the screen's edge cut it
     * (found on the Fire TV, 2026-12-24: 701, 708, 715, 722 over six redraws of a group).
     */
    @Test
    public void theHighlightStaysPutWhenRowsAboveItChange() throws Exception {
        // What the Fire TV showed: the row above grew 7 px after its redraw, and shrank again with the next.
        TileScroll.Place p = new TileScroll.Place();
        p.moved("c:lofi", 2027, 350);
        assertEquals("the row above grew: the page is scrolled as far", 7, p.laidOut(2034, 350));
        assertTrue(p.changed);
        assertEquals("nothing moved", 0, p.laidOut(2034, 350));
        assertFalse(p.changed);
        assertEquals(-7, p.laidOut(2027, 350));
        assertEquals("the tile itself grew: nothing to scroll by, but it may be cut now", 0, p.laidOut(2027, 364));
        assertTrue(p.changed);

        // The tile is drawn again as a new view: it takes its old one's place.
        p.moved("v:9", 1000, 343);
        p.drawn("v:9");
        assertEquals(12, p.laidOut(1012, 343));
        // Another tile got the highlight instead: it has no place to keep till it is laid out.
        p.drawn("v:8");
        assertEquals(0, p.laidOut(1500, 343));
        assertFalse(p.changed);
        assertEquals(7, p.laidOut(1507, 343));

        // Its row holds the highlight while it is drawn again, and gives it to the new tile before the layout.
        p.moved("v:9", 1000, 343);
        p.heldBy(900, 420);
        assertTrue(p.holding);
        p.drawn("v:9");
        assertFalse(p.holding);
        assertEquals("the tile is where the old one was, 7 px lower", 7, p.laidOut(1007, 343));

        // The row waits for its tiles (Search, a channel's page) while rows above it fill: the row stays in place
        // meanwhile, and the tile that comes back is as far below the row's top as before, so the page doesn't jump.
        p.moved("v:9", 1000, 343);
        p.heldBy(900, 420);
        assertEquals(200, p.laidOut(1100, 60));
        assertTrue(p.holding);
        p.drawn("v:9");
        assertEquals(0, p.laidOut(1200, 343));
        p.heldBy(1100, 420);
        p.drawn("v:9");
        assertEquals("a tile before it in the row grew", 30, p.laidOut(1230, 343));

        // Nothing is carried over once the highlight has left the page, or from a tile that never had a place.
        p.moved("v:9", 1000, 343);
        p.gone();
        assertEquals("no place is kept once it has left", 0, p.laidOut(1100, 343));
        p.gone();
        p.drawn("v:9");
        assertEquals(0, p.laidOut(1300, 343));
        p.gone();
        p.drawn("v:9");
        p.heldBy(900, 420);
        assertEquals("the row has a place, and is kept there", 50, p.laidOut(950, 420));
        p.drawn("v:9");
        assertEquals("the tile that never had one takes none over", 0, p.laidOut(1300, 343));
        p.moved(null, 1300, 343);
        p.drawn(null);
        assertEquals("views without a tag are never the same tile", 0, p.laidOut(1400, 343));

        String scroller = Sources.main("TileScroll");
        // The page's scroll is read before the plain scroller lays out (it may scroll to the highlight by itself).
        ScreensTest.inOrder(Sources.method(scroller, "    protected void onLayout(boolean changed, int l, int t, int r, int b) {"),
                "int scrolled = getScrollY();", "super.onLayout(changed, l, t, r, b);", "View f = findFocus();", "place.gone();",
                "int shift = place.laidOut(topIn(f), f.getHeight());", "if (!place.changed || !keeps.getAsBoolean()) return;",
                "if (shift != 0) scrollTo(getScrollX(), scrolled + shift);", "if (place.holding) return;", "postDelayed(whole, SETTLE_MS);");
        ScreensTest.inOrder(Sources.method(scroller, "    public void requestChildFocus(View child, View focused) {"),
                "super.requestChildFocus(child, focused);", "if (focused == null || focused == held) return;",
                "if (!focused.isLaidOut()) place.drawn(focused.getTag());",
                "else if (held != null && Ui.isInside(held, focused)) place.heldBy(topIn(focused), focused.getHeight());",
                "else place.moved(focused.getTag(), topIn(focused), focused.getHeight());", "held = focused;");
        assertTrue("a row holding the highlight isn't brought on screen as a tile is",
                scroller.contains("if (f == null || f == this || !f.isLaidOut() || (f == held && place.holding)) return 0;"));
        ScreensTest.inOrder(Sources.method(scroller, "    protected void onDetachedFromWindow() {"), "removeCallbacks(whole);", "held = null;", "place.gone();");
        String home = Sources.main("MainActivity");
        assertTrue("Home: once a key was pressed (before that it shows its top)", home.contains("scroll.keepsWhen(() -> touched);"));
        assertTrue("one measure of a tile on screen whole", Sources.method(home, "    private void steady(Runnable fill) {").contains("scroll.settle();"));
        assertFalse(home.contains("scrollToShow"));
    }

    /**
     * Opening Sidestream after the stream you were on went offline: its tile is gone from Live now (or its group) but
     * the channel still has one in Following, and the highlight jumped down to that. It's looked for in its own row
     * only, and with it gone stays on the tile that took its place, held at the same height.
     */
    @Test public void theHighlightStaysInItsRowWhenItsTileGoes() throws Exception {
        String home = Sources.main("MainActivity"), steady = Sources.method(home, "    private void steady(Runnable fill) {");
        assertFalse("not anywhere in home", steady.contains("col.findViewWithTag"));
        ScreensTest.inOrder(steady, "for (android.view.ViewParent p = f.getParent(); p instanceof ViewGroup && p != col; p = p.getParent()) around.add((ViewGroup) p);",
                "fill.run();", "ViewGroup row = stillThere(around);", "View again = row.findViewWithTag(tag);", "again.requestFocus();",
                "if (now == null || !sameSpot(tag, now.getTag(), row != col && Ui.isInside(now, row), now.getParent() == bar)) return;",
                "final int rowAt = tag == null || tag.equals(now.getTag()) ? -1 : around.indexOf(row);", "final View keep = rowAt < 0 ? now : row;", "final int was = rowAt < 0 ? before : aroundBefore[rowAt];",
                "scroll.scrollTo(0, scrollBefore);", "int dy = yOnScreen(keep) - was;");
        ScreensTest.inOrder(Sources.method(home, "    private ViewGroup stillThere(List<ViewGroup> around) {"), "for (ViewGroup g : around) if (Ui.isInside(g, col)) return g;", "return col;");
        // Live now's and Following's tiles of one channel carry the same name: that's what was found.
        assertTrue(Sources.method(home, "    private Tile liveTileOf(Channel c) {").contains("tagged(liveTile(c), \"c:\" + c.key())"));
        assertTrue(Sources.method(home, "    private Tile channelTileOf(Channel c, String status, Runnable hold) {").contains("card.setTag(\"c:\" + c.key());"));
        ScreensTest.inOrder(steady, "aroundBefore[i] = yOnScreen(around.get(i));", "fill.run();");
        assertTrue("the same tile, new view", MainActivity.sameSpot("c:kick:ann", "c:kick:ann", false, false));
        assertTrue("its tile went: the one in its place, same row", MainActivity.sameSpot("c:kick:ann", "c:kick:ben", true, false));
        assertFalse("somewhere else: not pulled back", MainActivity.sameSpot("c:kick:ann", "c:kick:ben", false, true));
        assertFalse(MainActivity.sameSpot("c:kick:ann", null, false, true));
        assertTrue("a pill: its bar", MainActivity.sameSpot(null, "service", false, true));
        assertFalse(MainActivity.sameSpot(null, "service", true, false));
    }
}

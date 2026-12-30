package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Owner, 2026-12-29: the main menu's icons are grey (Settings' sections stay white), and the buttons of Home's rows are
 * beside the title, on the title's line, shown only on the row with the highlight. These need Android views, so the checks
 * read the source.
 */
public class HomeRowButtonsTest {
    private static String home(String signature) throws Exception {
        return Sources.method(Sources.main("MainActivity"), "    " + signature);
    }

    @Test public void theMainMenusIconsAreGreyAndTheSectionsWhite() throws Exception {
        String side = Sources.main("SideBar");
        assertTrue(side.contains("LinearLayout row = entry(a, icon, label, Ui.CARD, Ui.MUTED);"));
        assertTrue("Settings' sections", Sources.method(side, "    static LinearLayout entry(Activity a, String icon, String label, int selectedFill) {")
                .contains("return entry(a, icon, label, selectedFill, Ui.TEXT);"));
        String entry = Sources.method(side, "    private static LinearLayout entry(Activity a, String icon, String label, int selectedFill, int iconColor) {");
        assertTrue("the icon only", entry.contains("iv.setImageTintList(Ui.menuColors(iconColor));"));
        ScreensTest.inOrder(entry, "ColorStateList colors = Ui.menuColors();", "t.setTextColor(colors);");
        assertTrue("dark while highlighted and green on the open screen, as before",
                Sources.method(Sources.main("Ui"), "    static ColorStateList menuColors(int normal) {").contains("return stateColors(INK, ACCENT, normal);"));
    }

    @Test public void theButtonsAreRightBesideTheTitle() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("Ui"), "    static LinearLayout row(Context c, LinearLayout parent, String title) {"),
                "line.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1));",
                "parent.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));", "parent.addView((View) items.getParent());");
        assertTrue(home("private LinearLayout addFilterBar(LinearLayout sec) {").contains("((LinearLayout) sec.getChildAt(0)).addView(hs,"));
    }

    /** Hidden, they keep their room (INVISIBLE, not GONE): a step to another row lays nothing out, and a step along a row does nothing at all. */
    @Test public void theyShowOnlyOnTheRowWithTheHighlight() throws Exception {
        String follow = home("private void barsFollow(View now) {");
        ScreensTest.inOrder(follow, "if (row == null || row == hereRow) return;", "hereRow = row;", "if (was != null) showBar(was);", "showBar(row);", "placeClock();");
        String show = home("private void showBar(View row) {");
        ScreensTest.inOrder(show, "if (bar == null || bar.getVisibility() == View.GONE) return;",
                "int want = row == hereRow || !hasTiles(row) ? View.VISIBLE : View.INVISIBLE;", "if (bar.getVisibility() != want) bar.setVisibility(want);");
        assertTrue("a row filtered to nothing keeps them, or its filter could never be changed back",
                home("private static boolean hasTiles(View row) {").contains("strip.getChildCount() > 0 && ((View) strip.getParent()).getVisibility() == View.VISIBLE"));
        ScreensTest.inOrder(home("protected void onCreate(Bundle b) {"), "super.onLayout(changed, l, t, r, b);", "settleBars();", "if (Ui.isInside(now, col)) {", "barsFollow(now);");
        for (String bars : new String[]{"private void barsFollow(View now) {", "private void showBar(View row) {", "private void settleBars() {", "private void placeClock() {"})
            assertFalse(bars + " runs in a layout: it must not ask for another", home(bars).contains("GONE);") || home(bars).contains("setLayoutParams") || home(bars).contains("requestLayout"));
    }

    /** They are at the left, so ▲ from a tile further along has to be led to them, and back. */
    @Test public void upReachesThemFromAnyTile() throws Exception {
        String key = home("private boolean barKey(android.view.KeyEvent e) {");
        ScreensTest.inOrder(key, "if (host == null || !Ui.isInside(f, host)) {", "? firstButton(row) : bareRow(row, up);", "if (button == null) return false;", "upFrom = f;", "scroll.goTo(button);");
        ScreensTest.inOrder(key, "View next = !up && tile != null ? tile : bareRow(row, up);", "if (next == null) next = beyond(row,", "if (next == null) return false;", "scroll.goTo(next);", "return true;");
        ScreensTest.inOrder(home("private View beyond(View row, View from, boolean up) {"), "int edge = up ? all.top : all.bottom - 1;", "at.set(at.left, edge, at.right, edge + 1);", "up ? View.FOCUS_UP : View.FOCUS_DOWN");
        ScreensTest.inOrder(home("public boolean dispatchKeyEvent(android.view.KeyEvent e) {"), "if (holdKeys) {", "if (Sheet.key(this, e)) return true;", "if (barKey(e)) return true;", "sideKey(e)");
        assertTrue("Home in the menu goes to the first tile, not to the buttons before it", home("private void toTop() {").contains("View first = topTile(col);"));
    }

    /** A row whose filter leaves no tiles has only its button, over the first tile: from further along ▲ and ▼ went past it, so its filter was hard to change back. */
    @Test public void aRowWithOnlyItsButtonsIsNotSteppedOver() throws Exception {
        String bare = home("private View bareRow(View row, boolean up) {");
        assertTrue(bare.contains("to = up ? at - 1 : at + 1;"));
        assertTrue(bare.contains("hasTiles(rows.get(to)) ? null : firstButton(rows.get(to))"));
    }

    /** A long group name, or the buttons beside it, reach under "Live checked …": they are what counts. */
    @Test public void liveCheckedIsNotDrawnOverALongTitle() throws Exception {
        assertTrue("just fits", MainActivity.clockFits(1000, 588, 400, 12));
        assertFalse("a pixel too long", MainActivity.clockFits(1000, 589, 400, 12));
        assertTrue(home("private void placeClock() {").contains("liveClock.setAlpha(clockFits("));
    }

    @Test public void liveCheckedCountsTheButtonsWhileTheyShowAndNeverMoves() throws Exception {
        String clock = home("private void placeClock() {");
        ScreensTest.inOrder(clock, "getLineWidth(0));", "bar.getVisibility() == View.VISIBLE) used = title.getWidth() + bar.getWidth() - bar.getPaddingRight();", "clockFits(col.getWidth(), used,");
        assertFalse(clock.contains("setTranslation"));
        assertTrue(home("private void showLiveClock() {").contains("placeClock();"));
    }

    /**
     * Home opened with the highlight on its second tile when that one's viewer count had just changed: Android lists
     * what can take the highlight by its place on screen, and a tile drawn again a moment ago has none yet, so it came first.
     */
    @Test public void theFirstTileIsTheFirstInTheRowNotTheFirstByPlaceOnScreen() throws Exception {
        String first = home("private static View firstIn(ViewGroup g) {");
        assertFalse(first.contains("ocusables"));
        ScreensTest.inOrder(first, "for (int i = 0; i < g.getChildCount(); i++) {", "if (v.getVisibility() != View.VISIBLE) continue;",
                "firstIn((ViewGroup) v)", "if (in != null) return in;", "if (v.isFocusable() && v.isShown()) return v;", "return null;");
        assertTrue(home("private static View firstTile(ViewGroup row) {").contains("View v = firstIn(row);"));
    }

    /** A button with its name is as tall as with only its icon: showing it moved the rows under it by a pixel. */
    @Test public void aButtonsNameDoesNotMakeItTaller() throws Exception {
        assertTrue(Sources.method(Sources.main("GroupBar"), "    static TextView iconPill(Activity a, String icon) {").contains("Ui.evenLines(tv);"));
    }

    /** Back up at the top row the page stopped as soon as the tile showed, with "Live now" pressed against the screen's edge or cut by it. */
    @Test public void aRowComesOnWithItsTitle() throws Exception {
        int[] tops = {60, 540, 1010};
        assertEquals("the top row: the very top", 0, TileScroll.rowFrom(150, tops, 24));
        assertEquals("its title's line too", 0, TileScroll.rowFrom(60, tops, 24));
        assertEquals("just before the second row", 0, TileScroll.rowFrom(539, tops, 24));
        assertEquals("a tile in the second row", 516, TileScroll.rowFrom(630, tops, 24));
        assertEquals("the last row", 986, TileScroll.rowFrom(1400, tops, 24));
        assertEquals("above every row", 20, TileScroll.rowFrom(20, tops, 24));
        assertEquals("no rows", 300, TileScroll.rowFrom(300, new int[0], 24));
        assertTrue(home("protected void onCreate(Bundle b) {").contains("scroll.showsFrom(this::showFrom);"));
        ScreensTest.inOrder(home("private int showFrom(int y) {"), "rows.removeIf(row -> !hasTiles(row) && firstButton(row) == null);", "== groupsCol ? groupsCol.getTop() : 0", "TileScroll.rowFrom(y, tops,");
        ScreensTest.inOrder(Sources.method(Sources.main("TileScroll"), "    void goTo(View v) {"), "if (off != 0) smoothScrollBy(0, off);", "v.requestFocus();");
        assertTrue(Sources.method(Sources.main("TileScroll"), "    protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {")
                .contains("Math.min(rect.top - more, from.applyAsInt(rect.top))"));
    }
}

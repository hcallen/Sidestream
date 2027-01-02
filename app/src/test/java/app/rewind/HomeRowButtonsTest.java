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
        ScreensTest.inOrder(Sources.method(Sources.main("Ui"), "    static LinearLayout namedRow(Context c, LinearLayout parent, String title) {"),
                "line.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1));",
                "parent.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));", "parent.addView((View) items.getParent());");
        String addBar = home("private LinearLayout addFilterBar(LinearLayout sec, String hintText) {");
        assertTrue(addBar.contains("line.addView(hs,"));
        assertTrue("uses RTL-safe relative padding for buttons and hint", addBar.contains("hs.setPaddingRelative(") && addBar.contains("hint.setPaddingRelative("));
        assertTrue("shows a Hold ▲ hint beside the row's buttons", addBar.contains("Ui.keys(this, hintText, Sp.SMALL, Ui.MUTED, false)"));
    }

    /** Owner, 2026-12-31: Live now's order can be set right there, not only in Settings. The same setting and choices, on the pill Groups has. */
    @Test public void liveNowsButtonsSetItsOrderToo() throws Exception {
        String pill = home("private List<Tile> liveSortPill(int streams) {");
        ScreensTest.inOrder(pill, "if (streams < 2) return Collections.emptyList();", "if (its.isEmpty()) return Collections.emptyList();", "RowOption order = its.get(0);",
                "java.util.Arrays.asList(\"sort\", order.values[at])", "GroupBar.sortPill(this, order.names[at], at != 0,",
                "if (i == at) return;", "order.set.accept(order.values[i]);", "fillFollowing();");
        assertTrue("counts what the chosen service has", home("private void fillLive(List<Channel> live,").contains("s -> liveSortPill(s == null ? live.size() : liveCounts.getOrDefault(s, 0))"));
        String fill = Sources.main("MainActivity");
        fill = fill.substring(fill.indexOf("java.util.function.Function<Service, List<Tile>> more) {"), fill.indexOf("private void addServicePill("));
        // With everyone on one service there is nothing to filter, but still an order to set.
        ScreensTest.inOrder(fill, "List<Tile> others = more.apply(selected);", "if (!several && others.isEmpty()) {", "hideBar(barHost);",
                "for (Tile t : others) from.addAll(t.look);", "if (drawn.same(bar, from)) return selected;", "if (several) addServicePill(",
                "for (Tile t : others) bar.addView(tagged(", "FocusHold.give(bar);");
        // One word for it, the pill's, in Settings and on the website too, in every language (owner, 2026-12-31: "change live now to sort").
        assertEquals("Sort", SettingsActivity.label("liveSort"));
        assertEquals("Choose how its streams are sorted", RowOption.summary("live"));
        String[] name = null, onPill = null;
        for (String row : Sources.i18n().split("\n")) {
            if (row.startsWith("Sort\t")) name = row.split("\t");
            if (row.startsWith("Sort: %s\t")) onPill = row.split("\t");
        }
        for (int i = 0; i < onPill.length; i++) assertEquals(name[i], onPill[i].split("\\s*[:：]")[0]);
        assertTrue("the hint names more than a filter", Sources.main("MainActivity").contains("liveFilterBar = addFilterBar(section(\"live\"), \"Hold ▲  Row options\");"));
    }

    /** Hidden, they keep their room (INVISIBLE, not GONE): a step to another row lays nothing out, and a step along a row does nothing at all. */
    @Test public void theyShowOnlyOnTheRowWithTheHighlight() throws Exception {
        String follow = home("private void barsFollow(View now) {");
        ScreensTest.inOrder(follow, "if (row == null) return;", "if (row == hereRow && inBar == hereInBar) return;", "hereRow = row;", "hereInBar = inBar;", "if (was != null && was != row) showBar(was);", "showBar(row);", "placeClock();");
        String show = home("private void showBar(View row) {");
        ScreensTest.inOrder(show, "if (bar == null || bar.getVisibility() == View.GONE) return;",
                "int want = row == hereRow || !hasTiles(row) ? View.VISIBLE : View.INVISIBLE;", "if (bar.getVisibility() != want) bar.setVisibility(want);",
                "int wantHint = row == hereRow && !hereInBar && hasTiles(row) ? View.VISIBLE : View.INVISIBLE;");
        assertTrue("a row filtered to nothing keeps them, or its filter could never be changed back",
                home("private static boolean hasTiles(View row) {").contains("strip.getChildCount() > 0 && ((View) strip.getParent()).getVisibility() == View.VISIBLE"));
        ScreensTest.inOrder(home("protected void onCreate(Bundle b) {"), "super.onLayout(changed, l, t, r, b);", "settleBars();", "if (now != col && Ui.isInside(now, col)) {", "barsFollow(now);");
        for (String bars : new String[]{"private void barsFollow(View now) {", "private void showBar(View row) {", "private void settleBars() {", "private void placeClock() {"})
            assertFalse(bars + " runs in a layout: it must not ask for another", home(bars).contains("GONE);") || home(bars).contains("setLayoutParams") || home(bars).contains("requestLayout"));
    }

    /**
     * Owner, 2026-12-30: ▲ and ▼ step straight tile-to-tile across Home without stopping on filter buttons; Hold ▲
     * jumps to the current row's buttons (▼ or Back drops back to that tile, ▲ moves on to the row above).
     */
    @Test public void upStepsTileToTileAndHoldUpReachesRowButtons() throws Exception {
        // Real Press.Hold sequence for Home's ▲ key: tap steps up on release; hold opens buttons and eats repeats/release.
        Press.Hold hold = new Press.Hold();
        boolean[] opened = {false};
        assertEquals("down waits on a row with buttons", Press.Hold.TAKEN, hold.key(true, 0, 1000, false, true, true, () -> opened[0] = true));
        assertFalse(opened[0]);
        assertEquals("quick release steps up tile-to-tile", Press.Hold.PRESSED, hold.key(false, 0, 1120, false, true, true, () -> opened[0] = true));
        assertFalse(opened[0]);
        assertEquals("fresh down arms hold", Press.Hold.TAKEN, hold.key(true, 0, 2000, false, true, true, () -> opened[0] = true));
        assertEquals("repeat at 400 ms opens row buttons", Press.Hold.TAKEN, hold.key(true, 1, 2000 + Press.HOLD_MS, false, true, true, () -> opened[0] = true));
        assertTrue(opened[0]);
        assertEquals("extra repeat while lifting finger is eaten", Press.Hold.TAKEN, hold.key(true, 2, 2460, false, false, true, () -> { fail("must not fire twice"); return true; }));
        assertEquals("release after hold is eaten", Press.Hold.TAKEN, hold.key(false, 0, 2500, false, false, true, () -> true));
        assertEquals("fresh ▲ from inside buttons passes through", Press.Hold.PASS, hold.key(true, 0, 3000, false, false, true, () -> true));

        String key = home("private boolean barKey(android.view.KeyEvent e) {");
        ScreensTest.inOrder(key,
                "if (back && !eatBackUp) {",
                "eatBackUp = true;",
                "scroll.goTo(tile);",
                "upHold.key(down, e.getRepeatCount(), e.getEventTime(), e.isCanceled(), button != null, true, () -> {",
                "if (button == null) return false;",
                "upFrom = f;",
                "scroll.goTo(button);",
                "if (act == Press.Hold.TAKEN) return true;",
                "if (act == Press.Hold.PRESSED) {",
                "stepUp(row, f);",
                "if (!inButtons) {",
                "stepUp(row, f);");
        ScreensTest.inOrder(key, "View tile = returnTile(row);", "View next = !up && tile != null ? tile : bareRow(row, up);", "if (next == null) next = beyond(row,", "scroll.goTo(next);", "return true;");
        ScreensTest.inOrder(home("private void stepUp(View row, View f) {"), "View bare = bareRow(row, true);", "if (bare != null) {", "upFrom = f;", "scroll.goTo(bare);", "View next = beyond(row, f, true);", "if (next != null) scroll.goTo(next);", "else scroll.smoothScrollTo(0, 0);");
        assertTrue("resets pending Hold ▲ state on pause", home("protected void onPause() {").contains("upHold.reset();"));
        ScreensTest.inOrder(home("private View beyond(View row, View from, boolean up) {"), "int edge = up ? all.top : all.bottom - 1;", "at.set(at.left, edge, at.right, edge + 1);", "up ? View.FOCUS_UP : View.FOCUS_DOWN");
        ScreensTest.inOrder(home("public boolean dispatchKeyEvent(android.view.KeyEvent e) {"), "if (holdKeys) {", "if (Sheet.key(this, e))", "if (barKey(e)) return true;", "sideKey(e)");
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
        ScreensTest.inOrder(clock, "getLineWidth(0));", "bar.getVisibility() == View.VISIBLE)", "used = title.getWidth() + bar.getWidth() - bar.getPaddingEnd();", "hint.getVisibility() == View.VISIBLE)", "hint.getPaddingEnd()", "clockFits(col.getWidth(), used,");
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

    /**
     * On a TV set to Arabic, Home's first tiles and its rows' titles were under the menu, which was at the right while
     * ◀ opens it. The app has no language written from right to left, so nothing in it is turned round.
     */
    @Test public void aTvInArabicHasTheSameLayoutAsAnyOther() throws Exception {
        String languages = Sources.i18n().substring(0, Sources.i18n().indexOf('\n'));
        for (String rtl : new String[]{"ar", "he", "iw", "fa", "ur"}) assertFalse(rtl + ": once there is one, the layout has to be turned round with it", languages.matches(".*\\b" + rtl + "\\b.*"));
        assertTrue(Sources.manifest().contains("android:supportsRtl=\"false\""));
    }

    /** The highlight on a row's button never jumps to the top of Home while the buttons are drawn again, and goes to the row's tiles when they go (independent review, 2026-12-31). */
    @Test public void theHighlightOnAButtonStaysInItsRow() throws Exception {
        String fill = Sources.main("MainActivity");
        fill = fill.substring(fill.indexOf("java.util.function.Function<Service, List<Tile>> more) {"), fill.indexOf("private void addServicePill("));
        ScreensTest.inOrder(fill, "if (!several && others.isEmpty()) {", "FocusHold.take(bar);", "bar.removeAllViews();", "FocusHold.release(bar, () -> {", "returnTile(rowOf(bar));", "barHost.setVisibility(View.INVISIBLE);", "firstIn(col);", "to.requestFocus();", "hideBar(barHost);",
                "FocusHold.take(bar);", "bar.removeAllViews();", "FocusHold.give(bar);");
        assertEquals("never emptied without holding it", Sources.count(fill, "FocusHold.take(bar);"), Sources.count(fill, "bar.removeAllViews();"));
        assertTrue("its last tile went with them", home("private void fillFollowing(boolean liveOnly) {").contains("if (hadLiveFocus || onLiveButton && !liveFilterBar.hasFocus() && !liveRow.hasFocus()) restoreFocus(liveRow, liveFilterBar);"));
    }

    /** Sort showed over Live now with one stream in it when the other one was hidden (independent review, 2026-12-31). */
    @Test public void hiddenChannelsDontCountInLiveNow() throws Exception {
        String fill = home("private void fillFollowing(boolean liveOnly) {");
        assertTrue(fill.contains("if (!Store.hidden(c)) liveCounts.put("));
        assertTrue(fill.contains("fillLive(Store.dropHidden(live), liveCounts, followCounts.keySet());"));
    }
}

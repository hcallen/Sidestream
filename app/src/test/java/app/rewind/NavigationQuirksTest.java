package app.rewind;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Navigation resets and focus quirks across Settings, SideBar, Sheet, Home, Search, and Groups (owner, 2026-12-30).
 */
public class NavigationQuirksTest {

    @Test public void returningToSettingsFromMainMenuResetsToTopSectionAndSetting() throws Exception {
        String src = Sources.main("SettingsActivity");
        assertTrue(src.contains("side.toContent = this::focusTop;"));
        String newIntent = Sources.method(src, "    protected void onNewIntent(Intent intent) {");
        ScreensTest.inOrder(newIntent,
                "Sheet open = Sheet.current(this);",
                "if (open != null) open.dismiss();",
                "listSections();",
                "justReset = focusTop(openSection(sections(),");
        String resume = Sources.method(src, "    protected void onResume() {");
        ScreensTest.inOrder(resume,
                "boolean built = reset || (started && sectionsNow());",
                "if (!built) {",
                "if (FOLLOWED.equals(section) && followCount != null && followCount.getParent() == pane)",
                "if (!followsNow()) followCheck();",
                "} else build();");
        String secsNow = Sources.method(src, "    private boolean sectionsNow() {");
        ScreensTest.inOrder(secsNow, "section = to;", "page = null;", "sub = null;");
        String top = Sources.method(src, "    private boolean focusTop(String target) {");
        ScreensTest.inOrder(top,
                "boolean changed = !target.equals(section);",
                "section = target;",
                "focusNav();",
                "if (target.equals(sections()[0][0])) SideBar.revealHeading(navScroll);",
                "return resetTo(target, changed);");
        String reset = Sources.method(src, "    private boolean resetTo(String target, boolean force) {");
        ScreensTest.inOrder(reset,
                "boolean changed = force || paneStale || !target.equals(section) || page != null || sub != null || homeOpen != null;",
                "section = target;",
                "page = null;",
                "sub = null;",
                "homeOpen = null;",
                "focusAfter = -1;",
                "lastPaneIdx = 0;",
                "if (changed) build(true);",
                "else paneScroll.scrollTo(0, 0);",
                "return changed;");
        String keys = Sources.method(src, "    public boolean dispatchKeyEvent(KeyEvent e) {");
        ScreensTest.inOrder(keys,
                "if (k == KeyEvent.KEYCODE_DPAD_LEFT)",
                "resetTo(sections()[0][0], false);",
                "side.focus();");
        assertTrue("switching sections clears sub too",
                Sources.method(src, "    private View navItem(").contains("page = null;\n                sub = null;"));
    }

    @Test public void sideBarResetsToCurrentScreenWhenClosed() throws Exception {
        String bar = Sources.main("SideBar");
        assertTrue(bar.contains("current = own = homeRow;"));
        assertTrue(bar.contains("current = own = row;"));
        ScreensTest.inOrder(Sources.method(bar, "    void focusChanged(View now) {"),
                "boolean on = now != null && contains(now);",
                "if (!on) current = own != null ? own : col.getChildAt(1);",
                "if (on != open) setOpen(on);");
    }

    @Test public void sheetUpReachesFiltersEvenWithLeadingHeading() throws Exception {
        Sheet.Row heading = Sheet.Row.heading("Channels");
        Sheet.Row item = new Sheet.Row("NASA", null, () -> {}, false);
        List<Sheet.Row> withHeading = Arrays.asList(heading, item, item);
        assertTrue("first selectable row after heading", Sheet.atFirstRow(withHeading, 1));
        assertFalse("second selectable row", Sheet.atFirstRow(withHeading, 2));
        List<Sheet.Row> twoHeadings = Arrays.asList(heading, heading, item);
        assertTrue("two leading headings", Sheet.atFirstRow(twoHeadings, 2));
        List<Sheet.Row> plain = Arrays.asList(item, item);
        assertTrue("row 0 with no heading", Sheet.atFirstRow(plain, 0));
        assertFalse("row 1 with no heading", Sheet.atFirstRow(plain, 1));
        assertTrue("empty list", Sheet.atFirstRow(Collections.emptyList(), 0));

        String sheet = Sources.main("Sheet");
        assertTrue(sheet.contains("k == KeyEvent.KEYCODE_DPAD_UP && atFirstRow(s.rows, s.focus)"));
        String key = Sources.method(sheet, "    static boolean key(Activity a, KeyEvent e) {");
        ScreensTest.inOrder(key,
                "if (s.search != null && s.search.hasFocus()) {",
                "if (Ui.keyboardShowing(a)) Ui.hideKeyboard(s.search);",
                "else s.back();",
                "if (k == KeyEvent.KEYCODE_MENU)",
                "Ui.hideKeyboard(s.search);",
                "s.dismiss();");
    }

    @Test public void homeSideBarEatsHeldBackAndRightRepeats() throws Exception {
        String sideKey = Sources.method(Sources.main("MainActivity"), "    private boolean sideKey(android.view.KeyEvent e) {");
        ScreensTest.inOrder(sideKey,
                "if (k == android.view.KeyEvent.KEYCODE_BACK && eatBackUp)",
                "if (!down) eatBackUp = false;",
                "if (k == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && eatRightUp)",
                "if (!down) eatRightUp = false;");
        assertTrue(sideKey.contains("if (down) eatRightUp = true;"));
    }

    @Test public void searchGridLandingPicksBottomRowGoingUpAndTopRowGoingDown() throws Exception {
        assertEquals(-1, SearchActivity.gridLanding(0, 5, true));
        assertEquals(-1, SearchActivity.gridLanding(0, 5, false));
        assertEquals("down always lands on tile 0", 0, SearchActivity.gridLanding(12, 5, false));
        assertEquals("up into 1-row grid lands on tile 0", 0, SearchActivity.gridLanding(3, 5, true));
        assertEquals("up into 2-row grid lands on first tile of row 2", 5, SearchActivity.gridLanding(7, 5, true));
        assertEquals("up into exact 2-row grid lands on tile 5", 5, SearchActivity.gridLanding(10, 5, true));
        assertEquals("up into 3-row grid lands on tile 10", 10, SearchActivity.gridLanding(11, 5, true));
        assertTrue(Sources.main("SearchActivity").contains("gridLanding(dest.getChildCount(), ((GridLayout) dest).getColumnCount(), k == KeyEvent.KEYCODE_DPAD_UP)"));
    }

    @Test public void groupsRefreshDoesNotStealFocusToTopBar() throws Exception {
        String onCreate = Sources.method(Sources.main("GroupsActivity"), "    @Override protected void onCreate(Bundle state) {");
        ScreensTest.inOrder(onCreate, "side = SideBar.secondary(this, () -> {", "reload(false);", "LiveRefresh.run(this, its,");
    }
}

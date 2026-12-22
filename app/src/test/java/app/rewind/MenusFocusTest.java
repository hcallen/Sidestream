package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Android hands the focus to the window's first focusable view whenever a view that has it is taken away. Under a menu
 * that is the screen underneath: Home scrolls to its top, snaps its top row and animates, and after the menu closes the
 * tile it was opened from ends at the screen's edge. So a menu never takes away a view with the focus before something
 * of its own (or what it goes back to) has it. The views aren't there in these tests: the order of the calls is checked.
 */
public class MenusFocusTest {
    private static String sheet() throws Exception {
        return Sources.main("Sheet");
    }

    /** A changed row: its replacement goes in and takes the focus first, then the old one goes. */
    @Test public void aChangedRowIsReplacedBeforeItGoes() throws Exception {
        String refill = Sources.method(sheet(), "    private void refill(int focusIndex, String title, boolean allowDismiss, boolean moveFocus) {");
        ScreensTest.inOrder(refill, "list.addView(view, i, rowParams());", "if (old != null) removeRow(old, view);");
        assertFalse("no row taken out before its replacement is in", refill.contains("removeViewAt("));
        assertFalse("no rows taken out without a look at the focus", refill.contains("removeViews("));
        // Rows left over at the end go one by one, through the same care.
        assertTrue(refill.contains("for (int i = list.getChildCount() - 1; i >= rows.size(); i--) removeRow(list.getChildAt(i), null);"));
    }

    /** Taking a row out: the focus moves to its replacement, or the panel itself, before the row goes. */
    @Test public void theFocusMovesBeforeARowGoes() throws Exception {
        String remove = Sources.method(sheet(), "    private void removeRow(View old, View instead) {");
        ScreensTest.inOrder(remove, "if (old.hasFocus() && (instead == null || !instead.requestFocus())) requestFocus();", "list.removeView(old);");
        assertEquals("the only place a row is taken out", 1, Sources.count(sheet(), "list.removeView"));
    }

    /** The panel can hold the focus (for a moment, or as a QR code with nothing to choose), with no grey wash over it. */
    @Test public void thePanelCanHoldTheFocus() throws Exception {
        String made = Sources.method(sheet(), "    private Sheet(Activity a, String title, Rows source) {");
        assertTrue(made.contains("setFocusable(true);"));
        assertTrue(made.contains("if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false);"));
        String qr = Sources.method(sheet(), "    static void qr(Activity a, String title, String what, String url, Runnable back) {");
        ScreensTest.inOrder(qr, "s.attach();", "s.requestFocus();");
    }

    /** Closing: the focus goes back to where the menu was opened from (or the screen) while the menu is still there. */
    @Test public void closingGivesTheFocusBackFirst() throws Exception {
        String dismiss = Sources.method(sheet(), "    void dismiss() {");
        // To the tile it came from, or the one drawn again in its place ({@code origin()}).
        ScreensTest.inOrder(dismiss, "if (hasFocus()) {", "View to = origin();", "to.requestFocus()", "content.requestFocus();",
                "((ViewGroup) getParent()).removeView(this);", "if (onClose != null) onClose.run();");
        assertEquals("taken away once, after", 1, Sources.count(dismiss, "removeView(this)"));
    }

    /** Clear hides itself as the filters reset: the focus is in the search box before it does. */
    @Test public void clearMovesToTheBoxBeforeHidingItself() throws Exception {
        String clear = Sources.method(sheet(), "    private void clear() {");
        ScreensTest.inOrder(clear, "if (search != null) search.requestFocus();", "search.setText(\"\")", "clearShown();");
    }
}

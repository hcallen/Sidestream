package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/** OK / BACK acted on when let go, only for a press that began on this screen or menu. */
public class PressTest {
    private static final boolean DOWN = true, UP = false, OK = false, MENU = true;
    /** When a press begins, on the TV's clock (ms since it started). */
    private static final long T = 86_400_000L;

    @Test public void releaseOfThePressThatOpenedTheMenuDoesNothing() {
        Press p = new Press();
        assertFalse(p.released(UP, 0, false));
        // Its held-down repeats arrived before the menu opened, or arrive now: none of them count as a fresh press.
        assertFalse(p.released(DOWN, 3, false));
        assertFalse(p.released(UP, 0, false));
    }

    @Test public void aPressThatBeganHereActsOnceOnRelease() {
        Press p = new Press();
        assertFalse(p.released(DOWN, 0, false));
        assertTrue(p.released(UP, 0, false));
        assertFalse("only once", p.released(UP, 0, false));
        assertFalse(p.released(DOWN, 0, false));
        assertFalse(p.released(DOWN, 1, false));
        assertTrue("a long press still acts when let go", p.released(UP, 0, false));
    }

    @Test public void cancelledPressDoesNothing() {
        Press p = new Press();
        p.released(DOWN, 0, false);
        assertFalse(p.released(UP, 0, true));
        assertFalse(p.released(UP, 0, false));
    }

    @Test public void holdingActsOnceAndThenTheReleaseDoesNothing() {
        Press p = new Press();
        assertFalse(p.held(DOWN, 5, 700));
        p.released(DOWN, 0, false);
        assertFalse("not on the first down", p.held(DOWN, 0, 0));
        assertTrue(p.held(DOWN, 5, 600));
        assertFalse(p.held(DOWN, 6, 650));
        assertFalse(p.released(UP, 0, false));
    }

    /**
     * A hold is OK kept down for 400 ms, the time of Android's own long press and of a held key's first repeat (the
     * owner had it put back from 600, 2026-12-22). A repeat that comes sooner isn't one yet.
     */
    @Test public void aHoldBeginsAtAndroidsOwnLongPressTime() {
        assertEquals(400, Press.HOLD_MS);
        assertTrue("the first repeat, where Android's own long press is", Press.longEnough(DOWN, 1, 400));
        assertFalse("a remote that repeats sooner", Press.longEnough(DOWN, 1, 399));
        assertFalse(Press.longEnough(DOWN, 3, 250));
        assertTrue(Press.longEnough(DOWN, 5, 600));
        assertTrue(Press.longEnough(DOWN, 12, 950));
        assertFalse("a first down, however late it's read", Press.longEnough(DOWN, 0, 900));
        assertFalse("a release", Press.longEnough(UP, 0, 900));
    }

    /** The hold is measured from the first down as it came here (T), whatever start time the events themselves carry. */
    @Test public void aHoldIsTimedFromThePressesFirstDown() throws Exception {
        Press p = new Press();
        p.released(DOWN, 0, false, T);
        assertFalse(p.held(DOWN, 1, T + 250));
        assertFalse(p.held(DOWN, 2, T + 300));
        assertTrue("let go at 350 ms: a press", p.released(UP, 0, false, T + 350));
        p.released(DOWN, 0, false, T + 2000);
        assertFalse("300 ms into the second press, not 2.3 s after the first", p.held(DOWN, 1, T + 2300));
        assertTrue(p.held(DOWN, 2, T + 2400));
        for (String src : new String[]{"Press", "StreamView", "MultiView", "Sheet"})
            assertEquals(src + ": a TV's own remote stamps each repeat as its own start", 0, Sources.count(Sources.main(src), "getDownTime"));
    }

    /** OK on a tile with a hold menu: let go before 400 ms it opens the tile, held it opens the menu, once each. */
    @Test public void aTilesPressAndHold() {
        Press.OnTile t = new Press.OnTile();
        assertEquals(Press.OnTile.NONE, t.act(OK, DOWN, 0, T, false, true));
        assertEquals(Press.OnTile.NONE, t.act(OK, DOWN, 1, T + 250, false, true));
        assertEquals(Press.OnTile.NONE, t.act(OK, DOWN, 2, T + 300, false, true));
        assertEquals("a press opens the stream", Press.OnTile.CLICK, t.act(OK, UP, 0, T + 350, false, true));
        assertEquals(Press.OnTile.NONE, t.act(OK, DOWN, 0, T + 3000, false, true));
        assertEquals(Press.OnTile.NONE, t.act(OK, DOWN, 1, T + 3350, false, true));
        assertEquals("held: its options", Press.OnTile.HOLD, t.act(OK, DOWN, 2, T + 3400, false, true));
        assertEquals("only once", Press.OnTile.NONE, t.act(OK, DOWN, 6, T + 3650, false, true));
        assertEquals("and letting go opens nothing", Press.OnTile.NONE, t.act(OK, UP, 0, T + 3900, false, true));
    }

    /** A press belongs to the tile it began on, and to this screen: other releases and holds do nothing. */
    @Test public void aTilesPressIsItsOwn() {
        Press.OnTile t = new Press.OnTile();
        assertEquals("the release of the press that opened this screen", Press.OnTile.NONE, t.act(OK, UP, 0, T, false, true));
        assertEquals("still held from before", Press.OnTile.NONE, t.act(OK, DOWN, 7, T + 700, false, true));
        t.act(OK, DOWN, 0, T, false, true);
        assertEquals("the row was drawn again: let go on another tile", Press.OnTile.NONE, t.act(OK, UP, 0, T + 150, false, false));
        t.act(OK, DOWN, 0, T, false, true);
        assertEquals("held on another tile", Press.OnTile.NONE, t.act(OK, DOWN, 5, T + 600, false, false));
        t.act(OK, DOWN, 0, T, false, true);
        assertEquals("cancelled", Press.OnTile.NONE, t.act(OK, UP, 0, T + 150, true, true));
    }

    /** Menu on a tile is its hold menu, when the key is let go; and the keys that press a tile are Android's own. */
    @Test public void menuOpensTheTilesOptions() {
        Press.OnTile t = new Press.OnTile();
        assertEquals(Press.OnTile.NONE, t.act(MENU, DOWN, 0, T, false, true));
        assertEquals(Press.OnTile.HOLD, t.act(MENU, UP, 0, T + 90, false, true));
        t.act(OK, DOWN, 0, T + 1000, false, true);
        t.act(MENU, UP, 0, T + 1100, false, true);
        assertEquals("Menu leaves an OK press as it was", Press.OnTile.CLICK, t.act(OK, UP, 0, T + 1200, false, true));
        for (int k : new int[]{23 /* DPAD_CENTER */, 66 /* ENTER */, 160 /* NUMPAD_ENTER */, 62 /* SPACE */}) assertTrue("key " + k, Press.OnTile.isOk(k));
        for (int k : new int[]{82 /* MENU */, 4 /* BACK */, 19, 20, 21, 22 /* arrows */, 85 /* PLAY_PAUSE */}) assertFalse("key " + k, Press.OnTile.isOk(k));
    }

    /** Every hold in the app goes by the one rule: tiles, list rows, menu rows, the go-live card and the players' options. */
    @Test public void oneHoldEverywhere() throws Exception {
        String[][] screens = {{"MainActivity", "tileKeys"}, {"SearchActivity", "tileKeys"}, {"ChannelActivity", "tileKeys"}, {"GroupActivity", "rowKeys"}, {"GroupsActivity", "tileKeys"}, {"GuideActivity", "rowKeys"}};
        for (String[] screen : screens) {
            String src = Sources.main(screen[0]), keys = Sources.method(src, "public boolean dispatchKeyEvent(");
            ScreensTest.inOrder(keys, "if (Sheet.key(this, e", "if (" + screen[1] + ".key(this, e", "super.dispatchKeyEvent(e");
            assertEquals(screen[0], 1, Sources.count(src, "private final Press.OnTile " + screen[1] + " = new Press.OnTile();"));
        }
        // Whatever holds a hold menu is on one of those screens: nothing is left to Android's own long click.
        for (java.io.File f : Sources.mainFiles()) {
            String name = f.getName().replace(".java", ""), src = Sources.main(name);
            // Sheet's rows: by its own keys, below. CategoryRow's tiles are Home's and Search's, whose tileKeys hold them.
            boolean listed = name.equals("Sheet") || name.equals("CategoryRow");
            for (String[] screen : screens) listed |= screen[0].equals(name);
            if (!listed) assertEquals(name, 0, Sources.count(src, "setOnLongClickListener(") + Sources.count(src, "setOnItemLongClickListener("));
        }
        String view = Sources.main("StreamView");
        ScreensTest.inOrder(Sources.method(view, "    final boolean okHeld(KeyEvent e) {"), "if (e.getRepeatCount() == 0) okDownAt = e.getEventTime();",
                "if (centerLongPressed || !Press.longEnough(true, e.getRepeatCount(), e.getEventTime() - okDownAt)) return false;", "centerLongPressed = true;");
        assertEquals("live streams", 1, Sources.count(view, "if (okHeld(e)) {"));
        for (String player : new String[]{"NativeStream", "WebStream"}) assertEquals(player, 1, Sources.count(Sources.main(player), "if (okHeld(e)) showOptions();"));
        for (String player : new String[]{"StreamView", "NativeStream", "WebStream"}) assertEquals(player, 0, Sources.count(Sources.main(player), "getRepeatCount() > 0 && !centerLongPressed"));
        assertTrue("OK still down neither shows the bar again nor reaches its button", view.contains("if (e.getRepeatCount() > 0 || !visible || !liveBar.hasButtons()) return true;"));
        assertTrue("menu rows", Sources.main("Sheet").contains("s.rows.get(s.focus).hold != null && s.ok.held(e)"));
        assertTrue("the go-live card", Sources.main("MultiView").contains("if (canAdd && ok.held(down, repeat, at)) return ADD;"));
        String tile = Sources.main("Press");
        assertTrue("a box you type in keeps OK", tile.contains("|| f.onCheckIsTextEditor()"));
        ScreensTest.inOrder(tile, "int act = act(menu, down, e.getRepeatCount(), e.getEventTime(), e.isCanceled(), began != null && began.get() == f && beganRow == row);",
                "if (act == HOLD) f.performLongClick();", "else f.performClick();",
                "list.getOnItemLongClickListener().onItemLongClick(list, list.getSelectedView(), row, list.getItemIdAtPosition(row));",
                "list.performItemClick(list.getSelectedView(), row, list.getItemIdAtPosition(row));");
    }

    @Test public void resetForgetsAPressInProgress() {
        Press p = new Press();
        p.released(DOWN, 0, false);
        p.reset();
        assertFalse(p.released(UP, 0, false));
    }

    /** A tile's Hold OK options that came unasked (owner, 2026-12-22): what opened them is noted, to read from the TV afterwards. */
    @Test public void whatOpenedATilesHoldOptionsIsNoted() throws Exception {
        String key = Sources.method(Sources.main("Press"), "boolean key(android.app.Activity a, KeyEvent e)");
        ScreensTest.inOrder(key, "if (act == NONE) return true;",
                "if (act == HOLD) Crashes.log(menu ? \"Hold OK options: Menu key\" : \"Hold OK options: OK held \" + ok.heldFor(e.getEventTime()) + \" ms, repeat \" + e.getRepeatCount());",
                "f.performLongClick();");
        assertEquals("only where a hold is acted on, not for every key", 1, Sources.count(Sources.main("Press"), "Crashes.log("));
        Press p = new Press();
        p.released(true, 0, false, 5_000);
        assertEquals("measured from the press's first down as it came here", 640, p.heldFor(5_640));
    }
}

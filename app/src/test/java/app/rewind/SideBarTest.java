package app.rewind;

import android.view.KeyEvent;

import org.junit.Test;

import static org.junit.Assert.*;

public class SideBarTest {
    @Test public void menusSkipScrollingWhenTheHeadingIsAlreadyVisible() throws Exception {
        for (String screen : new String[]{"SideBar", "SettingsActivity"}) {
            String source = Sources.main(screen);
            assertTrue(screen, source.contains("revealHeading("));
            assertFalse(screen, source.contains("smoothScrollTo(0, 0)"));
        }
    }

    @Test public void movingLeftOnlyLeavesContentAtTheEdgeOutsideASelection() {
        assertTrue(SideBar.leftEnters(0, 0, true));
        assertFalse(SideBar.leftEnters(0, 0, false));
        assertFalse(SideBar.leftEnters(3, 3, true));
        assertFalse(SideBar.leftEnters(0, 3, true));
        assertFalse(SideBar.leftEnters(2, 0, true));
    }

    @Test public void movingLeftInsideAGridOnlyEntersRailFromFirstColumn() {
        assertTrue(SideBar.leftEntersGrid(0, 3));
        assertFalse(SideBar.leftEntersGrid(1, 3));
        assertFalse(SideBar.leftEntersGrid(2, 3));
        assertTrue(SideBar.leftEntersGrid(3, 3));
        assertFalse(SideBar.leftEntersGrid(4, 3));
        assertTrue(SideBar.leftEntersGrid(-1, 3));
        assertTrue(SideBar.leftEntersGrid(0, 0));
    }

    @Test public void closingRailConsumesOneBackOrRightPressThroughRelease() {
        SideBar.ReturnKey keys = new SideBar.ReturnKey();
        for (int key : new int[]{KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_RIGHT}) {
            int[] visits = {0};
            Runnable restore = () -> visits[0]++;
            assertFalse(keys.handle(KeyEvent.KEYCODE_DPAD_DOWN, true, true, restore));
            assertTrue(keys.handle(key, true, true, restore));
            assertTrue(keys.handle(key, true, false, restore));
            assertTrue(keys.handle(key, false, false, restore));
            assertEquals(1, visits[0]);
            assertFalse(keys.handle(key, true, false, restore));
        }
    }

    @Test public void settingsRoutesHeldReturnKeysBeforeSectionNavigation() throws Exception {
        String dispatch = Sources.main("SettingsActivity").split("public boolean dispatchKeyEvent")[1];
        int route = dispatch.indexOf("if (side.secondaryKey(e, false)) return true;");
        assertTrue("Rail must see repeats after focus returns, leaving Left to Settings", route >= 0
                && route < dispatch.indexOf("if (inNav)"));
    }

    /** A channel's own screen has the menu on the left too, and Left from its left edge steps into it (owner, 2026-12-22). */
    @Test public void aChannelsScreenHasTheMenuToo() throws Exception {
        String channel = Sources.main("ChannelActivity");
        assertTrue(channel.contains("side = SideBar.secondary(this, this::load);"));
        assertTrue("its page starts past the slim menu", channel.contains("setContentView(side.wrap(scroll));"));
        assertEquals(0, Sources.count(channel, "setContentView(scroll);"));
        String keys = Sources.method(channel, "public boolean dispatchKeyEvent(android.view.KeyEvent e)");
        ScreensTest.inOrder(keys, "if (Sheet.key(this, e)) return true;", "if (side != null && side.secondaryKey(e)) return true;", "if (tileKeys.key(this, e)) return true;");
        // From a channel's screen a destination already open underneath comes forward: never two of one screen, one behind the other.
        assertTrue(Sources.method(Sources.main("SideBar"), "private void destination(").contains(
                "a.startActivity(new Intent(a, screen).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));"));
        assertTrue("three tiles still fit beside it", channel.contains("widthPixels / density) - 80 - SideBar.RAIL_DP;"));
        // Left steps in when nothing is further left: the same rule every other screen's page goes by.
        String entry = Sources.method(Sources.main("SideBar"), "boolean secondaryKey(KeyEvent e, boolean automaticEntry)");
        assertTrue(entry.contains("View next = f.focusSearch(View.FOCUS_LEFT);") && entry.contains("next == null || contains(next))) {"));
    }

    @Test public void allDestinationsShareTheHomeRail() throws Exception {
        String rail = Sources.main("SideBar");
        assertTrue(Sources.main("MainActivity").contains("SideBar.home("));
        for (String screen : new String[]{"SearchActivity", "GroupsActivity", "GuideActivity", "StatsActivity", "PhoneActivity", "SettingsActivity"}) {
            String source = Sources.main(screen);
            assertTrue(screen, rail.contains(screen + ".class"));
            assertTrue(screen, source.contains("SideBar.secondary("));
            assertTrue(screen, source.contains(".secondaryKey("));
        }
    }

    /** Leaving Home through its menu closes the menu behind you: Back (or Home) comes back to Home itself, not its open menu. */
    @Test public void homeClosesItsMenuWhenAScreenOpensFromIt() throws Exception {
        String rail = Sources.main("SideBar");
        String go = Sources.method(rail, "private void destination(");
        int start = go.indexOf("a.startActivity(new Intent(a, screen).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));");
        assertTrue(start >= 0);
        assertTrue(java.util.Arrays.stream(go.substring(start).split("\n")).anyMatch(l -> l.trim().equals("else leftFromMenu();")));
        String left = Sources.method(rail, "private void leftFromMenu()");
        java.util.List<String> lines = java.util.Arrays.asList(left.split("\n"));
        assertTrue(lines.stream().anyMatch(l -> l.trim().equals("returnToContent();")));
        assertTrue("opens again on Home's own entry", lines.stream().anyMatch(l -> l.trim().equals("current = col.getChildAt(1);")));
        // Only the other screens' pages are kept by wrap(): Home's menu is told the way back, or leaving through it crashed
        String home = Sources.main("MainActivity");
        assertTrue(Sources.method(rail, "FrameLayout wrap(View content)").contains("if (secondary) {"));
        assertTrue(home.contains("side.toContent = this::backToContent;"));
        assertTrue(Sources.method(rail, "private void returnToContent()").contains("toContent.run();"));
        assertTrue("Right in the menu goes back the same way", home.contains("if (down) backToContent();"));
    }
}

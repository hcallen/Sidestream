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
        int start = go.indexOf("a.startActivity(new Intent(a, screen));");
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

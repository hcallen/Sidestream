package app.rewind;

import android.view.KeyEvent;

import org.junit.Test;
import java.util.Arrays;
import java.util.List;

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

    private static android.widget.EditText box(int start, int end) {
        return new android.widget.EditText(null) {
            @Override public int getSelectionStart() { return start; }
            @Override public int getSelectionEnd() { return end; }
        };
    }

    /** ◀ in a text box of Settings with its words selected left the settings: only the selection's start was looked at. */
    @Test public void aTextBoxIsLeftOnlyWithTheCursorAtItsStart() throws Exception {
        assertTrue(SideBar.leftEnters(box(0, 0), true));
        assertFalse("all of it selected: ◀ goes to its start first", SideBar.leftEnters(box(0, 5), true));
        assertFalse(SideBar.leftEnters(box(3, 3), true));
        assertTrue("no cursor in it", SideBar.leftEnters(box(-1, -1), true));
        assertTrue("not a text box", SideBar.leftEnters(new android.view.View(null), true));
        assertFalse(SideBar.leftEnters(new android.view.View(null), false));
        // The one rule, for the screens with a menu and for Settings, which handles ◀ itself.
        assertTrue(Sources.method(Sources.main("SideBar"), "    boolean secondaryKey(KeyEvent e, boolean automaticEntry) {").contains("if (leftEnters(f, next == null || contains(next))) {"));
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "    public boolean dispatchKeyEvent(KeyEvent e) {").contains("boolean atStart = SideBar.leftEnters(f, true);"));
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

    /** Back on Stats and Phone & computer is the screen's own, as everywhere: straight to the screen before (owner, 2026-12-31). Only an open menu takes it. */
    @Test public void backOnAPageToReadLeavesItAtOnce() throws Exception {
        SideBar.ReturnKey k = new SideBar.ReturnKey();
        int[] left = {0};
        assertFalse(k.handle(KeyEvent.KEYCODE_BACK, true, false, () -> left[0]++));
        assertFalse(k.handle(KeyEvent.KEYCODE_BACK, false, false, () -> left[0]++));
        assertEquals(0, left[0]);
        String keys = Sources.method(Sources.main("SideBar"), "    boolean secondaryKey(KeyEvent e, boolean automaticEntry) {");
        assertEquals("nothing else looks at Back", 0, Sources.count(keys, "KEYCODE_BACK"));
        assertTrue(keys.contains("if (returnKey.handle(key, down, open, leave)) return true;"));
        for (String screen : new String[]{"StatsActivity", "PhoneActivity"}) assertFalse(screen, Sources.main(screen).contains("KEYCODE_BACK"));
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
        assertTrue("its tiles fit beside it", Sources.method(channel, "    private int tileWdp()").contains("Ui.gridTileDp(this, COLUMNS, SIDE_DP, GAP_DP)")
                && Sources.method(Sources.main("Ui"), "    static int gridTileDp(int").contains("- SideBar.RAIL_DP"));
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

    /** Refresh in the menu of Settings, Following, Stats, Groups, the Guide and Phone & computer checks who's live and says so, as Home's does (owner, 2026-12-29). */
    @Test public void refreshChecksWhosLiveOnEveryScreenWithoutAListOfItsOwn() throws Exception {
        for (String screen : new String[]{"SettingsActivity", "StatsActivity", "GroupsActivity", "GroupActivity", "GuideActivity"}) {
            String src = Sources.main(screen);
            int menu = src.indexOf("side = SideBar.secondary(this, () -> {");
            assertTrue(screen, menu >= 0);
            assertTrue(screen, src.substring(menu, src.indexOf("\n        });", menu)).contains("LiveRefresh.run(this, "));
        }
        String run = Sources.method(Sources.main("LiveRefresh"), "    static void run(Activity a, List<String> its, Consumer<LiveState.Result> then) {");
        // Phone & computer: also when it's drawn anew, for an address that changed.
        String phone = Sources.main("PhoneActivity");
        ScreensTest.inOrder(phone, "if (shown.equals(shown())) checkLive();", "getIntent().putExtra(CHECK, true);", "recreate();",
                "side.readingPage(row);", "getIntent().removeExtra(CHECK);", "checkLive();", "private void checkLive() {", "LiveRefresh.run(this, ");
        // The Schedule goes by that check's answer, without a second one; Groups asks about its own categories, and draws nothing while behind another screen.
        assertTrue(Sources.main("GuideActivity").contains("LiveRefresh.run(this, java.util.Collections.emptyList(), this::checked);"));
        assertFalse(Sources.method(Sources.main("GuideActivity"), "    private void checked(LiveState.Result r) {").contains("LiveState.check("));
        ScreensTest.inOrder(Sources.main("GroupActivity"), "LiveRefresh.run(this, its, r -> {", "if (stopped) catsDue = true;", "else reload();");
        ScreensTest.inOrder(Sources.main("GroupsActivity"), "LiveRefresh.run(this, CategoryLive.first(", "if (!stopped) fill();");
        // And it stays where it was: only the menu's Home goes there.
        assertFalse(Sources.main("LiveRefresh").contains("startActivity("));
        String menu = Sources.method(Sources.main("SideBar"), "    static SideBar secondary(Activity a, Runnable refresh) {");
        assertEquals(1, Sources.count(menu, "startActivity("));
        ScreensTest.inOrder(menu, "startActivity(new Intent(a, MainActivity.class)), () -> {", "side.returnToContent();", "refresh.run();");
        ScreensTest.inOrder(run, "if (!ON.add(a)) return;", "pill.begin(\"refresh\", I18n.t(\"Checking who's live…\"));", "ON.remove(a);", "pill.end(\"refresh\");",
                "categories(store, its, true, ", "found[0] = LiveState.check(list, null, 0, 0, null);");
        assertFalse("shown whatever Settings says of the timed check's note, as on Home", run.contains("liveRefreshInfo"));
    }

    /** Leaving Home through its menu closes the menu behind you: Back (or Home) comes back to Home itself, not its open menu. */
    @Test public void homeClosesItsMenuWhenAScreenOpensFromIt() throws Exception {
        String rail = Sources.main("SideBar");
        String go = Sources.method(rail, "private void destination(");
        int start = go.indexOf("a.startActivity(new Intent(a, screen));");
        assertTrue(start >= 0);
        assertTrue(java.util.Arrays.stream(go.substring(start).split("\n")).anyMatch(l -> l.trim().equals("leftFromMenu();")));
        String left = Sources.method(rail, "private void leftFromMenu()");
        java.util.List<String> lines = java.util.Arrays.asList(left.split("\n"));
        assertTrue(lines.stream().anyMatch(l -> l.trim().equals("else returnToContent();")));
        assertTrue("opens again on the screen's own entry", lines.stream().anyMatch(l -> l.trim().equals("current = own != null ? own : col.getChildAt(1);")));
        // Only the other screens' pages are kept by wrap(): Home's menu is told the way back, or leaving through it crashed
        String home = Sources.main("MainActivity");
        assertTrue(Sources.method(rail, "FrameLayout wrap(View content)").contains("if (secondary) {"));
        assertTrue(home.contains("side.toContent = this::backToContent;"));
        assertTrue(Sources.method(rail, "private void returnToContent()").contains("toContent.run();"));
        assertTrue("Right in the menu goes back the same way", home.contains("if (down) backToContent();"));
    }

    /**
     * Owner, 2026-12-31: Back returns to the screen you were at, not to Home. A screen left through the menu stays open
     * underneath; going round and round keeps one of each kind, so they can't pile up.
     */
    @Test public void backReturnsToTheScreenBefore() throws Exception {
        String go = Sources.method(Sources.main("SideBar"), "private void destination(");
        assertFalse("the screen left stays for Back", go.contains("a.finish()"));
        assertFalse("nor do those before it close", go.contains("FLAG_ACTIVITY"));
        // One group's page goes back to the cards it was opened from, as Back does, not to new ones over it.
        ScreensTest.inOrder(go, "if (screen == GroupsActivity.class && GroupActivity.toCards(a)) return;", "a.startActivity(");
        ScreensTest.inOrder(Sources.method(Sources.main("GroupActivity"), "    static boolean toCards(Activity a) {"), "!App.has(GroupsActivity.class)) return false;", "a.finish();", "return true;");
        ScreensTest.inOrder(go, "a.startActivity(new Intent(a, screen));", "App.closeOthers(a, screen);", "leftFromMenu();");
        // Home, Groups, an older channel and Following, then a channel; Following is chosen: Groups stays for Back.
        List<Class<?>> open = Arrays.asList(MainActivity.class, GroupsActivity.class, ChannelActivity.class, FollowingActivity.class, SettingsActivity.class);
        assertEquals("Settings is a screen of its own, though Following is laid out by it", Arrays.asList(2, 3), SideBar.surplus(open, ChannelActivity.class, FollowingActivity.class));
        // Round and round: Following, a stream, its channel's page, the menu. The players have no menu, and they pile up all the same.
        open = Arrays.asList(MainActivity.class, MultiView.class, FollowingActivity.class, MultiView.class);
        assertEquals("the last stream stays for Back, the one before it goes", Arrays.asList(1, 2), SideBar.surplus(open, ChannelActivity.class, FollowingActivity.class));
        String app = Sources.main("App"), close = Sources.method(app, "    static void closeOthers(Activity from, Class<? extends Activity> chosen) {");
        ScreensTest.inOrder(close, "open.removeIf(a -> a == from ||", "SideBar.surplus(kinds, from.getClass(), chosen)", ".finish();");
        assertTrue("oldest first", Sources.method(app, "    public void onActivityCreated(Activity a, Bundle b) {").contains("open.add(a);"));
        assertTrue("a closed one is let go", Sources.method(app, "    public void onActivityDestroyed(Activity a) {").contains("open.remove(a);"));
        // Settings starts over as its menu opens, but Back from another screen finds the section it was at.
        assertTrue(Sources.method(Sources.main("SideBar"), "    private void leftFromMenu() {").contains("if (asItWas != null) asItWas.run();"));
        ScreensTest.inOrder(Sources.main("SettingsActivity"), "side.asItWas = () -> focusTop(menuFrom != null", "menuFrom = section;", "resetTo(sections()[0][0], false);", "side.focus();");
        assertTrue("its figures are today's on coming back", Sources.method(Sources.main("StatsActivity"), "    protected void onRestart() {").contains("build();"));
    }

    /** The menu has its own entries and nothing under them: no list of Home's rows to jump to (owner, 2026-12-29). */
    @Test
    public void theMenuHasOnlyItsEntries() throws Exception {
        String bar = Sources.main("SideBar"), home = Sources.main("MainActivity");
        assertEquals("the heading and the entries", 2, Sources.count(bar, "col.addView("));
        assertFalse(home.contains("side.onOpen"));
        for (String row : Sources.i18n().split("\n")) assertFalse("no translations kept for it", row.startsWith("JUMP TO\t"));
    }
}

package app.rewind;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

/**
 * One look for the same kind of thing: Settings' section list is built like Home's menu, the phone & computer page
 * shows the same icons, and rows, chips and titles share one style each.
 */
public class MenusMatchTest {

    /** Every icon in the shared table, by its path. */
    private static Set<String> icons() throws Exception {
        Set<String> all = new HashSet<>();
        for (Field f : Icons.class.getDeclaredFields())
            if (f.getType() == String.class && Modifier.isStatic(f.getModifiers())) all.add((String) f.get(null));
        return all;
    }

    @Test public void settingsSectionsUseTheSharedIconsNotEmoji() throws Exception {
        Set<String> icons = icons(), used = new HashSet<>();
        for (String[] sec : SettingsActivity.SECTIONS) {
            assertTrue(sec[2] + " has an icon from the table (as Home's menu does)", icons.contains(sec[1]));
            assertTrue(sec[2] + " has its own icon", used.add(sec[1]));
        }
    }

    @Test public void phonePageListsTheSectionsWithTheSameIcons() {
        String nav = WebPage.nav();
        for (String[] sec : SettingsActivity.SECTIONS)
            assertEquals(sec[2] + " is listed once, with the TV's icon (but for who may use the page: only the TV says that)", sec[0].equals("website") ? 0 : 1, Sources.count(nav, Icons.svg(sec[1]) + "</i>" + J.escHtml(sec[2]) + "</a>"));
        // The page's own sections (Home & remote, Following, Stats) are drawn the same way: no emoji left anywhere.
        assertTrue(nav, nav.codePoints().noneMatch(cp -> cp > 0x2000));
        assertTrue(nav.contains(Icons.svg(Icons.REMOTE)) && nav.contains(Icons.svg(Icons.STAR) + "</i>Following") && nav.contains(Icons.svg(Icons.STATS)));
    }

    /** Owner, 2026-12-23: on the page, Add channels comes right below Following; the settings keep the TV's order under their heading. */
    @Test public void phonePageHasAddChannelsBelowFollowing() {
        java.util.List<String> shown = new java.util.ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<a href='#([a-z]+)'><i>.*?</i>([^<]+)</a>|<span class=navsep>([^<]+)</span>").matcher(WebPage.nav());
        while (m.find()) shown.add(m.group(3) != null ? "-- " + m.group(3) : m.group(1) + ": " + m.group(2));
        assertEquals(java.util.Arrays.asList("home: Home &amp; remote", "following: Following", "channels: Add channels", "addcategories: Add categories", "stats: Stats", "-- Settings",
                "language: Language", "services: Services", "homescreen: Home screen", "watching: Watching", "live: Live streams", "chat: Chat",
                "twitch: Twitch", "backup: Backup &amp; sync", "history: History &amp; storage", "about: About &amp; updates"), shown);
    }

    @Test public void svgDrawsThePathInTheTextColour() {
        String svg = Icons.svg(Icons.PLAY);
        assertEquals("<svg viewBox='0 0 24 24' aria-hidden='true'><path fill='currentColor' d='M8,5v14l11,-7z'/></svg>", svg);
    }

    @Test public void textOnAFillIsDarkOnlyOnTheLightOnes() {
        int white = 0xFFFFFFFF;
        assertEquals(Ui.INK, Ui.inkOn(Ui.ACCENT));
        assertEquals(Ui.INK, Ui.inkOn(0xFF53FC18)); // Kick green
        assertEquals(Ui.INK, Ui.inkOn(0xFF85C742)); // Rumble green
        assertEquals(white, Ui.inkOn(0xFF9146FF)); // Twitch purple
        assertEquals(white, Ui.inkOn(0xFFFF0033)); // YouTube red
        assertEquals(white, Ui.inkOn(0xFF123456)); // anything else
    }

    private static String method(String src, String signature) {
        int a = src.indexOf(signature);
        assertTrue(signature, a >= 0);
        int b = src.indexOf("\n    }\n", a);
        return src.substring(a, b);
    }

    @Test public void settingsListIsBuiltFromHomesMenu() throws Exception {
        String s = Sources.main("SettingsActivity");
        assertTrue("the same panel", s.contains("SideBar.panel(this, list, Ui.SECTION_PANEL)"));
        assertTrue("the same column", s.contains("SideBar.column(this)"));
        assertTrue("the same heading", s.contains("SideBar.header(this, gear, heading()[1])") && s.contains("return new String[]{Icons.SETTINGS, \"Settings\", \"OK  change  ·  ◀ ▶  switch sides\"};"));
        assertTrue("the same entries", method(s, "private View navItem(").contains("SideBar.entry(this, icon, label, Ui.CARD_FOCUS)"));
        assertTrue(Sources.main("SideBar").contains("LinearLayout row = entry(a, icon, label, Ui.CARD);"));
    }

    /** Average step between two colours' red, green and blue, 0-255: how far apart they look on a dark screen. */
    static int step(int a, int b) {
        int sum = 0;
        for (int shift = 0; shift <= 16; shift += 8) sum += Math.abs(((a >> shift) & 0xFF) - ((b >> shift) & 0xFF));
        return sum / 3;
    }

    @Test public void settingsSectionsStandApartFromTheMainMenu() throws Exception {
        // The section list sits right beside the main menu (and under it when it opens), so it gets its own lighter
        // surface, and the open section a chip that still shows up on that surface.
        String s = Sources.main("SettingsActivity");
        assertTrue(s.contains("SideBar.panel(this, list, Ui.SECTION_PANEL)"));
        assertTrue(method(s, "private View navItem(").contains("Ui.CARD_FOCUS"));
        assertTrue("sections vs main menu", step(Ui.SECTION_PANEL, Ui.PANEL) >= 12);
        assertTrue("open section vs sections", step(Ui.CARD_FOCUS, Ui.SECTION_PANEL) >= 12);
        assertTrue("main menu's current screen vs main menu", step(Ui.CARD, Ui.PANEL) >= 12);
    }

    @Test public void movingThroughSettingsSectionsDrawsNothingNew() throws Exception {
        // Focus and the open section are drawn by state lists: a step only flips "selected", it builds no drawables.
        String style = method(Sources.main("SettingsActivity"), "private void styleNav()");
        assertTrue(style.contains("setSelected("));
        assertFalse(style.contains("rounded(") || style.contains("Drawable") || style.contains("setTextColor"));
    }

    @Test public void dropdownWaitsForPillLayoutBeforeReadingPosition() throws Exception {
        String sheet = Sources.main("Sheet");
        String open = method(sheet, "private static void dropdown(");
        assertTrue(open.contains("isLayoutRequested()"));
        assertTrue(open.contains("OneShotPreDrawListener.add(anchor"));
        assertTrue(method(sheet, "private static void showDropdown(").contains("anchor.getLocationInWindow(pos)"));
    }

    private static int px(String css, String rule, String property) {
        int at = css.indexOf(rule);
        assertTrue(rule, at >= 0);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[{;]" + property + ":(?:\\d+(?:px)? )?(\\d+)px").matcher(css.substring(at, css.indexOf('}', at)));
        assertTrue(rule + " " + property, m.find());
        return Integer.parseInt(m.group(1));
    }

    /**
     * The page's "Connected" line sits under the menu: its dot under the middle of the menu's icons, its word under the
     * menu's words (owner, 2026-12-24), on a computer and on a phone, where the menu is smaller.
     */
    @Test public void thePagesConnectedLineLinesUpWithItsMenu() throws Exception {
        String page = Sources.main("WebPage"), phone = page.substring(page.indexOf("@media(max-width:820px)"));
        String[][] both = {{page, "\nnav a{", "nav a i{", "\n.hint{", "\n.dot{"}, {phone, "nav a{", "nav a i{", ".hint{", ".dot{"}};
        for (String[] w : both) {
            int edge = px(w[0], w[1], "padding") + px(page, "\nnav a{", "border"); // where a menu row's icon starts
            int icon = px(w[0], w[2], "width"), dot = px(page, "\n.dot{", "width");
            int words = edge + icon + px(w[0], w[1], "gap");
            int dotAt = px(w[0], w[3], "padding-left") + px(w[0], w[4], "margin");
            assertEquals("the dot's middle is the icons' middle", edge + icon / 2, dotAt + dot / 2);
            assertEquals("the word starts where the menu's words do", words, dotAt + dot + px(w[0], w[4], "margin") + px(w[0], w[3], "gap"));
        }
    }

    @Test public void groupFilterCancelsPendingRemoteSearchBeforeRefilling() throws Exception {
        String picker = Sources.main("MultiView").split("filters\\(pickerFilters")[1].split("onClose")[0];
        assertTrue(picker.contains("genRef[0]++"));
        assertTrue("searched again only when no group (or Following only) keeps the list to your own", picker.contains("String want = at.searchKey();"));
        assertTrue(Sources.method(Sources.main("MultiView"), "        String searchKey() {").contains("return searches() ? q + \"|\" + service[0] : null;"));
        assertTrue(Sources.method(Sources.main("MultiView"), "        boolean searches() {").contains("return !q.isEmpty() && group[0] == null && !mine && streams.live();"));
    }

    @Test public void unchangedPlayerBadgesSkipLayerMovesAndDrawableCreation() throws Exception {
        String style = method(Sources.main("MultiView"), "private void styleBadges()");
        assertFalse(style.contains("bringToFront"));
        int guard = style.indexOf("if (!sig.equals");
        assertTrue(guard >= 0 && style.indexOf("ServiceIcons.drawable") > guard);
    }

    @Test public void rowsChipsAndTitlesShareOneStyle() throws Exception {
        String settings = Sources.main("SettingsActivity"), sheet = Sources.main("Sheet");
        assertTrue(method(settings, "private View row(View label").contains("Ui.rowBg(this)"));
        assertTrue(method(sheet, "private View rowView(").contains("option(a, r)"));
        assertTrue(method(sheet, "private static void showDropdown(").contains("option(a, r)"));
        assertTrue(method(sheet, "private static LinearLayout option(").contains("Ui.rowBg(a)"));
        assertTrue(method(Sources.main("GroupBar"), "static TextView iconPill(").contains("Ui.chip(tv, Ui.ACCENT, false, false)"));
        assertTrue(method(sheet, "private void styleChips()").contains("Ui.chip("));
        assertTrue(method(Sources.main("CompactChip"), "static void active(").contains("Ui.chip(chip, Ui.ACCENT, active, false)"));
        for (String screen : new String[]{"StatsActivity", "PhoneActivity", "CodeLogin", "SettingsActivity", "ChannelPage"})
            assertTrue(screen + " uses the shared title", Sources.main(screen).matches("(?s).*Ui\\.title\\((this|a), .*"));
        for (String f : new String[]{"SettingsActivity", "Sheet", "MainActivity", "SearchActivity", "SideBar"})
            assertFalse(f + " builds no focus drawables of its own", Sources.main(f).contains("new StateListDrawable()")
                    || Sources.main(f).contains("new android.graphics.drawable.StateListDrawable()"));
    }
}

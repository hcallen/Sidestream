package app.rewind;

import android.app.Activity;
import android.view.View;
import android.widget.PopupWindow;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** What the release audit of 2026-12-31 found on Home, in Following, and in the menus. */
public class AuditHomeTest {
    private final android.content.Context appBefore = Provider.app;
    private Store store;

    @Before public void anAppInGerman() {
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        store = FakePrefs.store(app);
        Map<String, String> de = new HashMap<>();
        de.put("Music", "Musik");
        de.put("Live", "Live jetzt");
        de.put("Past", "Vergangen");
        de.put("Add to a home row", "Zu einer Reihe");
        I18n.use(de, "de");
    }

    @After public void putBack() {
        I18n.use(java.util.Collections.emptyMap(), "en");
        Provider.app = appBefore;
    }

    // ---- 1: the highlight stays on the same channel

    private static View row(int place) {
        return new View(null) {
            @Override public Object getTag() { return place; }
        };
    }

    @Test public void theRowTheHighlightIsOnIsKnownByItsChannelNotItsPlace() {
        Map<String, View> rows = new LinkedHashMap<>();
        rows.put("twitch:a", row(3)); // three pills before the first channel
        rows.put("kick:b", row(4));
        assertEquals("kick:b", SettingsActivity.keptRow(rows, 4));
        assertEquals("twitch:a", SettingsActivity.keptRow(rows, 3));
        assertNull("a pill", SettingsActivity.keptRow(rows, 1));
        assertNull("nothing highlighted there yet", SettingsActivity.keptRow(rows, -1));
        assertNull(SettingsActivity.keptRow(new LinkedHashMap<>(), 3));
    }

    @Test public void aListDrawnAgainPutsTheHighlightAndAnOpenMenuBackOnTheSameChannelOrCategory() throws Exception {
        String settings = Sources.main("SettingsActivity");
        ScreensTest.inOrder(Sources.method(settings, "    private void followed()"), "String kept = keptRow(followRows, lastPaneIdx);", "followRows.clear();",
                "followRows.put(e.key, row);", "keepRow(followRows.get(kept));");
        ScreensTest.inOrder(Sources.method(settings, "    private void categories()"), "String kept = keptRow(categoryRows, lastPaneIdx);", "categoryRows.clear();",
                "categoryRows.put(ref, ", "keepRow(categoryRows.get(kept));");
        // Gone: the place stays as it was, so the row now there gets the highlight.
        ScreensTest.inOrder(Sources.method(settings, "    private void keepRow(View row)"), "if (row == null) return;", "lastPaneIdx = (Integer) row.getTag();", "Sheet.returnTo(this, row);");
        // The place is noted before the rows go, and used after they are back.
        ScreensTest.inOrder(Sources.method(settings, "    private void build(boolean resetScroll)"), "boolean refocus = notePlace();", "pane.removeAllViews();", "case FOLLOWED: followed(); break;", "focusPane();");
        assertTrue("a menu whose row is still there goes back to that one", Sources.method(Sources.main("Sheet"), "    static void returnTo(Activity a, View again)")
                .contains("if (s != null && !FocusHold.onScreen(s.from.view)) s.from.note(again);"));
    }

    // ---- 3: names people chose are never translated

    @Test public void aChannelsGroupsAreNamedAsTheyAreCalled() {
        Channel c = new Channel();
        c.service = Service.TWITCH;
        c.id = c.login = "42";
        c.name = "Someone";
        store.follow(c);
        List<Sheet.Row> rows = new ArrayList<>();
        Ui.addGroupsRow(rows, null, store, c);
        assertEquals("what the app says itself is still translated", "Zu einer Reihe", rows.get(0).value);
        store.addGroup("Music");
        store.setInGroup("Music", c, true);
        rows.clear();
        Ui.addGroupsRow(rows, null, store, c);
        assertEquals("Music", rows.get(0).value);
        assertTrue("and not translated as the menu draws it", rows.get(0).rawValue);
        assertTrue("nor in a player's menu", StreamView.whileOpen(rows.get(0), () -> false).rawValue);
        assertFalse("any other row's still is", new Sheet.Row("Chat", "On", null, false).rawValue);
    }

    @Test public void aMenuRowDrawsANameItIsSetToAsItIs() throws Exception {
        assertTrue(Sources.method(Sources.main("Sheet"), "    private static LinearLayout option(Activity a, Row r)")
                .contains("r.rawValue ? Ui.rawText(a, r.value, Sp.SMALL, Ui.MUTED, true) : Ui.value(a, r.value, Sp.SMALL)"));
    }

    @Test public void groupsLineUpsAndHiddenChannelsKeepTheirNames() throws Exception {
        String home = Sources.main("MainActivity"), ui = Sources.main("Ui");
        assertTrue("a group's title on Home", home.contains("Ui.namedRow(this, section, g.name)"));
        assertTrue(Sources.method(ui, "    static LinearLayout namedRow(").contains("TextView t = rawText(c, title,"));
        assertTrue("Home's own rows are translated", Sources.method(ui, "    static LinearLayout row(Context c, LinearLayout parent, String title)").contains("namedRow(c, parent, I18n.t(title))"));
        String card = Sources.method(ui, "    static LinearLayout wideCard(Context c, int widthDp, ImageLoader images, Service service,");
        assertTrue("a line-up's tile", card.contains("TextView t = rawText(c, title,") && card.contains("TextView s = rawText(c, subtitle,"));
        assertTrue("the hint in its place is the app's own words", home.contains("I18n.t(\"Follow channels to see them here\")") && home.contains("I18n.t(\"Search for a channel and choose Follow\")"));
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "    private void hiddenChannels()").contains("}, false).named().badge(f.service, false)"));
        String multi = Sources.main("MultiView");
        assertTrue(Sources.method(multi, "    private void lineupsSheet()").contains("() -> loadLineup(l), false).named()"));
        assertTrue(Sources.method(multi, "    private void deleteLineupSheet()").contains("}, true).named()"));
    }

    @Test public void aChannelsNameInStatsIsNotTranslatedButTheAppsWordsAre() {
        Stats.Block own = Stats.Block.bar("Live", 1, 1, 0, ""), channel = Stats.Block.bar("Music", 1, 1, 0, "");
        channel.named = true;
        assertEquals("Live jetzt", own.said());
        assertEquals("Music", channel.said());
    }

    /** "Music" as a stream's whole title came out as "Musik" in the picker, the saved chat stats, and a group's page. */
    @Test public void aStreamsTitleIsNotTranslatedInAMenu() throws Exception {
        String multi = Sources.main("MultiView");
        assertTrue(multi.contains("Ui.dots(I18n.t(\"Past\"), when, v.title)"));
        assertTrue(Sources.method(multi, "    private static String liveValue(Channel c)").contains("return Ui.dots("));
        assertTrue(Sources.main("SettingsActivity").contains("Ui.dots(J.str(e, \"title\"), ChatStatsHistory.summary(e))"));
        assertTrue(Sources.main("GroupActivity").contains("Ui.dots(I18n.t(\"Offline\"), last.title)"));
        assertTrue("the next stream's title and channel", Sources.count(Sources.main("Next"), "false).named());") == 1 && Sources.count(Sources.main("Next"), "false).namedValue());") == 1);
        assertEquals("Vergangen · 5:00 · Music", Ui.dots(I18n.t("Past"), "5:00", "Music"));
    }

    // ---- 4 to 6: work nobody needs

    /** Hiding a channel from Recently watched asked every service who is live, and dropped a check already on its way. */
    @Test public void aRecentChannelsMenuStartsNoCheckOfWhoIsLive() throws Exception {
        String menu = Sources.method(Sources.main("MainActivity"), "    private void recentOptions(Channel c)");
        assertFalse(menu.contains("loadFollowing"));
        ScreensTest.inOrder(menu, "fillFollowing();", "loadPast(false);", "store.removeRecentChannel(c);");
    }

    @Test public void liveNowsTitleIsNeverHiddenOnTheWayToAnEmptyRow() throws Exception {
        String home = Sources.main("MainActivity"), live = Sources.method(home, "    private void fillLive(");
        assertFalse(live.contains("Ui.setRowVisible(liveRow, false)"));
        assertEquals("nobody live, and nobody of the service picked", 2, Sources.count(live, "onlyLiveTitle();"));
        String only = Sources.method(home, "    private void onlyLiveTitle()");
        assertTrue("the strip goes", only.contains("((View) liveRow.getParent()).setVisibility(View.GONE);"));
        assertTrue("the title stays", only.contains("((View) liveRow.getTag()).setVisibility(View.VISIBLE);"));
        assertEquals("nothing else is hidden", 1, Sources.count(only, "View.GONE"));
    }

    @Test public void theCategoriesRowIsLeftAloneBehindAnotherScreen() throws Exception {
        String home = Sources.main("MainActivity");
        assertTrue(Sources.method(home, "    private void fillCategories()").contains("if (!gone()) whenShown(this::fillCategories);"));
        assertTrue(Sources.method(home, "    private void checkCategories(boolean all, boolean channelsToo)").contains("if (!stopped) catTiles.count();"));
        assertTrue("coming back draws it", Sources.method(home, "    protected void onResume()").contains("fillCategories();"));
    }

    // ---- 8: one piece for every row's service pill

    @Test public void everyRowsServicePillGoesThroughTheSamePiece() throws Exception {
        String home = Sources.main("MainActivity");
        ScreensTest.inOrder(Sources.method(home, "    private java.util.function.Consumer<Service> picks("), "keep.accept(s);", "store.setHomeFilter(id, s);", ".scrollTo(0, 0);", "refill.run();");
        String[][] rows = {{"continue", "continueRow", "continueFilter"}, {"watchlater", "watchLaterRow", "watchLaterFilter"}, {"live", "liveRow", "liveFilter"},
                {"following", "followRow", "followFilter"}, {"guide", "guideRow", "guideFilter"}, {"recent", "recentRow", "recentFilter"}, {"past", "row", "pastFilter"}};
        for (String[] r : rows) {
            assertTrue(r[0] + " keeps what was picked in its own place", home.contains("picks(\"" + r[0] + "\", " + r[1] + ", s -> " + r[2] + " = s, "));
            assertTrue(r[0] + " reads the same name back", home.contains(r[2] + " = store.homeFilter(\"" + r[0] + "\");"));
        }
        assertEquals("saved there, and by a group's own pill", 2, Sources.count(home, "store.setHomeFilter("));
    }

    // ---- A pill's open list when its screen goes

    @Test public void aPillsOpenListGoesWithItsScreen() throws Exception {
        boolean[] showing = {true};
        int[] closed = {0};
        PopupWindow list = new PopupWindow() {
            @Override public boolean isShowing() { return showing[0]; }
            @Override public void dismiss() {
                closed[0]++;
                showing[0] = false;
            }
        };
        Activity home = new Activity(), other = new Activity();
        Sheet.opened(home, list);
        Sheet.closeDropdown(other);
        assertEquals("another screen's list stays", 0, closed[0]);
        Sheet.closeDropdown(home);
        assertEquals(1, closed[0]);
        Sheet.closeDropdown(home);
        assertEquals("closed already", 1, closed[0]);
        assertTrue(Sources.method(Sources.main("App"), "    public void onActivityDestroyed(Activity a)").contains("Sheet.closeDropdown(a);"));
    }
}

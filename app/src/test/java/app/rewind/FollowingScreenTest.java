package app.rewind;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Following, under Search & browse in the menu: everyone followed, to open or unfollow, and the clean-up (owner,
 * 2026-12-22). Where it needs Android views, a check reads the source instead, so it relies on those exact lines.
 */
public class FollowingScreenTest {
    @Test public void itIsInTheMenuUnderSearchAndBrowse() throws Exception {
        String bar = Sources.main("SideBar");
        ScreensTest.inOrder(Sources.method(bar, "private void entries(Runnable home, Runnable refresh)"),
                "destination(Icons.SEARCH, \"Search & browse\", SearchActivity.class);", "destination(Icons.STAR, \"Following\", FollowingActivity.class);",
                "destination(Icons.PEOPLE, \"Groups\", GroupsActivity.class);", "destination(Icons.SETTINGS, \"Settings\", SettingsActivity.class);");
        // It is laid out by Settings' own screen: each is marked as the one you're on only on itself.
        assertTrue(Sources.method(bar, "private void destination(").contains("boolean here = a.getClass() == screen;"));
        assertEquals(0, Sources.count(bar, "screen.isInstance(a)"));
        assertTrue(SettingsActivity.class.isAssignableFrom(FollowingActivity.class));
        String manifest = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("src/main/AndroidManifest.xml")), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(manifest.contains("android:name=\".FollowingActivity\""));
        assertTrue("the page's Following tab has the same picture", WebPage.nav().contains(Icons.svg(Icons.STAR) + "</i>Following"));
    }

    @Test public void itHasItsOwnSectionsAndHeading() throws Exception {
        assertEquals(3, SettingsActivity.FOLLOWING.length);
        assertEquals(Arrays.asList(SettingsActivity.FOLLOWED, Icons.STAR, "Channels"), Arrays.asList(SettingsActivity.FOLLOWING[0]));
        // The categories followed, in an entry of their own under Channels (owner, 2026-12-24).
        assertEquals(Arrays.asList(SettingsActivity.CATEGORIES, Icons.GRID, "Categories"), Arrays.asList(SettingsActivity.FOLLOWING[1]));
        assertEquals(Arrays.asList(SettingsActivity.CLEANUP, Icons.DELETE, "Clean up"), Arrays.asList(SettingsActivity.FOLLOWING[2]));
        for (String[] sec : SettingsActivity.SECTIONS) {
            assertFalse("Settings keeps its own list", sec[0].equals(SettingsActivity.FOLLOWED) || sec[0].equals(SettingsActivity.CATEGORIES) || sec[0].equals(SettingsActivity.CLEANUP));
        }
        String following = Sources.main("FollowingActivity");
        assertTrue("the clean-up only where a service can say when a channel last streamed", following.contains("return offered(FOLLOWING, !store.categories().isEmpty());"));
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "    static boolean sectionOffered(String id, boolean anyCategories) {").contains("if (CLEANUP.equals(id)) return SettingGates.offered(\"findInactive\");"));
        assertTrue(following.contains("return new String[]{Icons.STAR, \"Following\"};"));
        String settings = Sources.main("SettingsActivity");
        assertTrue("each screen opens on its own first section, also for a saved one it doesn't have (any more)", settings.contains("        section = openSection(sections(), s);"));
        assertTrue(settings.contains("List<String[]> now = java.util.Arrays.asList(sections());") && settings.contains("View item = navItem(sec[0], sec[1], sec[2]);"));
        // Following's own sections have none that add: nothing is set apart there.
        assertEquals(0, SettingsActivity.setApart(SettingsActivity.FOLLOWING));
        assertTrue(settings.contains("gear.setImageDrawable(Icons.drawable(this, heading()[0], 28));"));
        ScreensTest.inOrder(Sources.method(settings, "private void build(boolean resetScroll)"), "case FOLLOWED: followed(); break;", "case CLEANUP: cleanUp(); break;");
    }

    @Test public void theListOpensOrUnfollowsAChannelAndLeavesGroupsToTheirScreen() throws Exception {
        String settings = Sources.main("SettingsActivity");
        String list = Sources.method(settings, "private void followed()");
        assertTrue("by service, then by name whatever its case, unless another order is picked (FollowFilterTest.theOrders)", settings.contains("FollowFilter.order(shown, sort);"));
        assertTrue("a channel's name is shown as it is, not put into the TV's language", list.contains("Ui.rawText(this, e.name, Sp.NAME, Ui.TEXT, true)"));
        // Its service's icon starts the line under the name, where its picture stands in front; on the page it is in front of the name.
        assertTrue(list.contains("Ui.serviceNamed(this, e.service, line, 14, 6)"));
        assertTrue(list.contains("row(Ui.rawText(this, e.name, Sp.NAME, Ui.TEXT, true), under, \"›\", () -> followMenu(c, e.key));"));
        ScreensTest.inOrder(Sources.method(Sources.main("Ui"), "    static LinearLayout serviceNamed(Context c, Service s, TextView name, int iconDp, int gapDp) {"),
                "row.addView(ServiceIcons.badge(c, s, iconDp, false));", "row.addView(name);", "return row;");
        String page = Sources.main("WebPage"), rowF = page.substring(page.indexOf("function rowF(f){"));
        ScreensTest.inOrder(rowF.substring(0, rowF.indexOf("\n}") < 0 ? rowF.length() : rowF.indexOf("\n}")), "<div class=fm><img class=sv-ic src='\"+K+\"/favicon/\"+esc(f.service)+\"'", "<b>\"+esc(f.name)+\"</b>", "Live now");
        assertTrue("the menu every channel has, without its groups row", list.contains("() -> followMenu(c, e.key));"));
        // While it's live, Watch live comes first and plays at once, on the TV and on the page (owner, 2026-12-29).
        ScreensTest.inOrder(Sources.method(settings, "    private void followMenu(Channel c, String key) {"), "Channel live = LiveState.liveNow().get(key);",
                "live == null ? null : Ui.watchLiveRow(() -> Ui.openLive(this, live));", "Ui.channelSheet(this, store, c, this::followsNow, watch, new Sheet.Row[0], false);");
        // On the page every channel's buttons are beside its name (owner, 2026-12-29), at the right, a live one's extra first: the others line up in every row.
        // Where five don't fit beside a name, every channel's go below it, not only a live one's.
        ScreensTest.inOrder(rowF, "<div class=fa>", "(f.live?\"<button class=ghost", "action:'watch'", "Watch live on TV", ":\"\")", "action:'open'", "Open on TV", "Groups", "(f.hidden?\"{{q:Unhide}}\":\"{{q:Hide}}\")", "Unfollow", "</div>\"+gp");
        assertTrue(page.contains(".fr>.fa{justify-content:flex-end;max-width:calc(100% - 256px)}@media(max-width:1200px){.fr>.fa{flex:0 0 100%;max-width:none;justify-content:flex-start}}"));
        ScreensTest.inOrder(Sources.method(Sources.main("WebFollows"), "    private static String apply(JSONObject o, Store s) {"), "case \"watch\":", "LiveState.liveNow().get(LiveState.key(c0.service, c0.id))",
                "if (live != null) Links.openLive(live);", "ChannelActivity.open(Provider.app, c0)");
        String sheet = Sources.method(Sources.main("Ui"), "static void channelSheet(Activity a, Store store, Channel c, Runnable changed, Sheet.Row first, Sheet.Row[] extra, boolean groups)");
        assertTrue(sheet.contains("if (groups) addGroupsRow(rows, a, store, c);"));
        assertEquals("one Follow or Unfollow row", 1, Sources.count(sheet, "followRow("));
        ScreensTest.inOrder(sheet, "Open channel", "rows.add(followRow(store, () -> c, x -> {", "if (changed != null) changed.run();", "}, false));", "hideRow(a, store, c, changed)");
        assertTrue("everywhere else it stays", Sources.main("Ui").contains("channelSheet(a, store, c, changed, first, extra, true);"));
        // The clean-up's settings are here now, not under Settings ▶ Add channels.
        ScreensTest.inOrder(Sources.method(settings, "private void cleanUp()"), "title(\"Clean up\",", "days(\"inactiveDays\",", "toggle(\"inactiveVideos\",",
                "row(name(label(\"findInactive\")), about(\"findInactive\"), \"›\", this::findInactive);");
        assertEquals(0, Sources.count(Sources.method(settings, "private void channels()"), "findInactive"));
    }

    /**
     * Owner, 2026-12-31: no buttons for adding here, a line that says where in Settings it is done. With nothing
     * followed there is nothing to choose, and the highlight stays on the section.
     */
    @Test public void aLineSaysWhereToAddMore() throws Exception {
        assertEquals("3 channels. Add more in Settings ▶ Add channels", SettingsActivity.followSaid(3, 3));
        assertEquals("You don't follow any channels yet. Add some in Settings ▶ Add channels", SettingsActivity.followSaid(0, 0));
        assertEquals("Add more in Settings ▶ Add categories", SettingsActivity.whereToAdd(false, "Add categories"));
        // The name it gives is the section's own.
        assertEquals("Add channels", SettingsActivity.SECTIONS[0][2]);
        assertEquals("Add categories", SettingsActivity.SECTIONS[1][2]);
        String settings = Sources.main("SettingsActivity"), list = Sources.method(settings, "private void followed()"), categories = Sources.method(settings, "private void categories()");
        assertFalse(list.contains("link(") || categories.contains("link("));
        assertTrue("only where categories can be added", categories.contains("sectionOffered(ADD_CATEGORIES, false) ? whereToAdd(all.isEmpty(), \"Add categories\") : \"\""));
        ScreensTest.inOrder(Sources.method(settings, "private void focusPane()"), "if (v == null) {", "focusNav();", "return;", "v.requestFocus();");
        ScreensTest.inOrder(Sources.method(settings, "private void followPills(List<String> shows, String sort)"), "pane.addView(followBar);", "firstRow = idx;");
        assertTrue(Sources.method(settings, "private void focusPane()").contains("lastPaneIdx >= 0 ? lastPaneIdx : firstRow;"));
    }

    /** One channel gone takes only its own row away; the list is drawn again only when it must be. */
    @Test public void unfollowingTakesOnlyThatRowAway() throws Exception {
        List<String> drawn = Arrays.asList("kick:a", "kick:b", "twitch:t", "youtube:uc1");
        assertEquals(Collections.emptyList(), SettingsActivity.FollowList.gone(drawn, drawn));
        assertEquals(Arrays.asList("kick:b"), SettingsActivity.FollowList.gone(drawn, Arrays.asList("kick:a", "twitch:t", "youtube:uc1")));
        assertEquals("several at once (a clean-up from the page)", Arrays.asList("kick:a", "youtube:uc1"),
                SettingsActivity.FollowList.gone(drawn, Arrays.asList("kick:b", "twitch:t")));
        assertEquals("the last ones", Arrays.asList("twitch:t", "youtube:uc1"), SettingsActivity.FollowList.gone(drawn, Arrays.asList("kick:a", "kick:b")));
        assertEquals("everyone", drawn, SettingsActivity.FollowList.gone(drawn, Collections.<String>emptyList()));
        assertNull("someone new isn't in the list: it is drawn again", SettingsActivity.FollowList.gone(drawn, Arrays.asList("kick:a", "kick:b", "rumble:c/new", "twitch:t", "youtube:uc1")));
        assertNull("someone new in place of one gone", SettingsActivity.FollowList.gone(drawn, Arrays.asList("kick:a", "kick:z", "twitch:t", "youtube:uc1")));
        assertNull("the same channels in another order (one went live under Most recently live)", SettingsActivity.FollowList.gone(drawn, Arrays.asList("twitch:t", "kick:a", "kick:b", "youtube:uc1")));
        assertNull("nothing was drawn and someone shows now", SettingsActivity.FollowList.gone(Collections.<String>emptyList(), Arrays.asList("kick:a")));
        // A heading goes with the last row under it: by what is still shown, not by what is still followed (a filter leaves some out).
        List<String> left = Arrays.asList("kick:a", "youtube:uc1");
        assertFalse("its service still shows others: its heading stays", SettingsActivity.FollowList.emptied(Arrays.asList("kick:b"), left));
        assertTrue("the last one shown of its service: its heading goes too", SettingsActivity.FollowList.emptied(Arrays.asList("twitch:t"), left));
        assertTrue(SettingsActivity.FollowList.emptied(Arrays.asList("kick:b", "twitch:t"), left));
        assertFalse("nothing gone", SettingsActivity.FollowList.emptied(Collections.<String>emptyList(), left));
        String settings = Sources.main("SettingsActivity");
        String changed = Sources.method(settings, "private boolean followsNow()");
        ScreensTest.inOrder(changed, "if (!FOLLOWED.equals(section) || followCount == null || isFinishing() || isDestroyed()) return false;", "Follows now = new Follows();",
                "List<String> gone = FollowList.gone(followOrder, keys);",
                "if (gone == null || !now.shows.equals(followShows) || !now.sort.equals(followSorted)",
                "|| (!gone.isEmpty() && (keys.isEmpty() || (FollowFilter.BY_SERVICE.equals(now.sort) && FollowList.emptied(gone, keys))))) {",
                "build(false);", "boolean mine = row.hasFocus() || Integer.valueOf(lastPaneIdx).equals(row.getTag());", "pane.removeView(row);",
                "lastPaneIdx = (Integer) next.getTag();", "if (held && !Sheet.isOpen(this)) next.requestFocus();",
                "Ui.setText(followCount, followSaid(followRows.size(), followTotal));",
                "for (FollowFilter.Entry e : now.shown) followShown(e, now.live.get(e.key));", "faces.look();");
        assertTrue("its picture goes with its row", changed.contains("faces.remove(key);"));
        assertEquals("nowhere else is the whole list drawn again for it", 1, Sources.count(changed, "build(false);"));
        assertTrue("the phone & computer page's changes reach the list too", Sources.method(settings, "public void savedChanged()").contains("else followsNow();"));
        // One look at the stores for it all: follows, who's live, last-live times, groups, hidden, the saved order.
        String follows = Sources.method(settings, "    private final class Follows {");
        for (String read : new String[]{"store.followed()", "LiveState.liveNow()", "LastLive.known(store)", "store.groups()", "store.hiddenChannels()", "store.followSort()"})
            assertEquals(read, 1, Sources.count(follows, read));
    }

    /** With the first channel unfollowed, Up from the new first one went to whichever pill was nearest, not the first. */
    @Test public void upFromTheFirstChannelGoesToTheFirstPill() throws Exception {
        String settings = Sources.main("SettingsActivity");
        assertTrue(Sources.method(settings, "    private void firstToPills()").contains("followRows.values().iterator().next().setNextFocusUpId(followBar.getChildAt(0).getId());"));
        ScreensTest.inOrder(Sources.method(settings, "    private void followed()"), "followRows.put(e.key, row);", "firstToPills();");
        // A highlight that has moved on to a menu isn't pulled back into the list when a check ends.
        ScreensTest.inOrder(Sources.method(settings, "private boolean followsNow()"), "boolean held = row.hasFocus() || getCurrentFocus() == null;", "pane.removeView(row);",
                "lastPaneIdx = (Integer) next.getTag();", "if (held && !Sheet.isOpen(this)) next.requestFocus();");
        ScreensTest.inOrder(Sources.method(settings, "private boolean followsNow()"), "pane.removeView(row);", "if (!gone.isEmpty()) firstToPills();");
    }

    /** ▶ on History & storage before its rows had come left the highlight on the section list. */
    @Test public void theHighlightGoesToHistorysRowsWhenTheyCome() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void readHistory("), "build(false);", "if (entering && Ui.isInside(getCurrentFocus(), nav)) focusPane();");
    }
}

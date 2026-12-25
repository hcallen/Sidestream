package app.rewind;

import static app.rewind.TestChannels.ids;
import static app.rewind.TestChannels.live;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import org.junit.Test;

/**
 * Search &amp; browse and the stream picker (Add stream, Change stream) filter the same way, from one piece of code:
 * the service, the category, Following only and the language (owner, 2026-12-24).
 */
public class BrowseTest {
    /**
     * A menu of categories only for one service whose categories aren't tiles in the results: all services have too
     * many to list, and Kick's, Rumble's and Twitch's are chosen from their tiles. The one picked stays only in a menu
     * that has it.
     */
    @Test
    public void aMenuOfCategoriesOnlyWhereTheyAreNotTiles() throws Exception {
        Browse.Cats cats = new Browse.Cats();
        cats.forService(null);
        assertFalse("all services: no menu", cats.menu());
        assertTrue(cats.list.isEmpty());
        assertFalse("and no pill, with nothing typed either", Browse.categoryVisible("", cats));
        for (Service s : Service.values()) {
            cats.forService(s);
            assertEquals(s.label, !s.hasCategories(), cats.menu());
            if (s.hasCategories()) {
                assertTrue(s.label + ": nothing to list", cats.list.isEmpty());
                assertTrue("its tile was chosen", cats.choose("Chess"));
                assertEquals("Chess", cats.selected);
                assertTrue("not put in a menu nobody sees", cats.list.isEmpty());
                assertFalse(s.label + ": no pill once a category is chosen either", Browse.categoryVisible("", cats));
                assertFalse("your channels' categories aren't listed there either", cats.front(Arrays.asList("Music")));
            }
        }
        // A menu's pick stays where the next menu has it, and one service's own category isn't carried to another.
        cats.forService(Service.YOUTUBE);
        assertTrue(Browse.categoryVisible("", cats));
        assertTrue(cats.pick("Gaming"));
        cats.forService(Service.ODYSEE);
        assertEquals("kept until Odysee's own categories say", "Gaming", cats.selected);
        assertEquals("Gaming", cats.pending);
        cats.forService(Service.YOUTUBE);
        assertEquals("YouTube has Gaming too", "Gaming", cats.selected);
        assertTrue(cats.pick("Politics"));
        cats.forService(Service.BITCHUTE);
        assertNull("BitChute lists none", cats.selected);
        cats.forService(Service.YOUTUBE);
        cats.pick("Gaming");
        cats.forService(Service.RUMBLE);
        assertNull("Rumble's are tiles: a menu's pick isn't one of them", cats.selected);
        cats.forService(Service.TWITCH);
        cats.choose("Chess");
        cats.forService(Service.KICK);
        assertNull("Twitch's Chess isn't Kick's", cats.selected);
        cats.choose("Chess");
        cats.forService(null);
        assertNull("all services: none picked", cats.selected);
        assertNull(cats.pending);
        assertTrue("Rumble's are searched for, as Kick's and Twitch's are", Browse.startingCategories(Service.RUMBLE).isEmpty());
        assertFalse(Browse.startingCategories(Service.YOUTUBE).isEmpty());
        assertTrue(Browse.startingCategories(Service.VAUGHN).isEmpty());
        assertTrue(Browse.startingCategories(Service.TWITCH).isEmpty());
        // Nothing asks a service for popular categories it has no menu for.
        assertTrue(Sources.method(Sources.main("SearchActivity"), "    private void loadTopCategories() {").contains("if (!cats.menu()) return;"));
        assertTrue(Sources.main("MultiView").contains("at.cats.forService(Browse.categoryService(filterRef[0]));\n            if (!at.cats.menu()) return;"));
        assertEquals("Kick's and Twitch's popular lists aren't asked for any more", 1, Sources.count(Sources.main("KickProvider") + Sources.main("TwitchProvider") + Sources.main("OdyseeProvider"), "List<String> topCategories()"));
    }

    /** A service's popular categories come in after its starting ones; one picked before that it doesn't have is dropped. */
    @Test
    public void popularCategoriesAreAddedOnce() {
        Browse.Cats cats = new Browse.Cats();
        cats.forService(Service.ODYSEE);
        assertEquals(Browse.Cats.MORE, cats.loaded(Arrays.asList("Chess", "Music", "chess")));
        assertEquals("the same name in other letters isn't a second one", Arrays.asList("Chess", "Music"), cats.list);
        assertEquals("nothing new: nothing drawn", Browse.Cats.SAME, cats.loaded(Arrays.asList("Music")));
        cats.forService(Service.YOUTUBE);
        cats.pick("Gaming");
        cats.forService(Service.ODYSEE);
        assertEquals("Odysee has it: still picked", Browse.Cats.MORE, cats.loaded(Arrays.asList("IRL", "gaming")));
        assertEquals("Gaming", cats.selected);
        cats.forService(Service.YOUTUBE);
        cats.pick("Podcasts");
        cats.forService(Service.ODYSEE);
        assertEquals("Odysee's don't have it: dropped, and its list is loaded again", Browse.Cats.DROPPED, cats.loaded(Arrays.asList("Chess")));
        assertNull(cats.selected);
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) many.add("Game " + i);
        cats.loaded(many);
        assertEquals(Browse.Cats.MOST, cats.list.size());
    }

    /** The category menu: All categories first, the one picked ticked; picking it again drops it. */
    @Test
    public void theCategoryMenuTicksTheOnePicked() throws Exception {
        Browse.Cats cats = new Browse.Cats();
        cats.forService(Service.YOUTUBE);
        int[] changed = {0};
        List<Sheet.Row> rows = new ArrayList<>();
        cats.rows(rows, () -> changed[0]++);
        assertEquals("✓  All categories", rows.get(0).title);
        assertEquals("     Gaming", rows.get(1).title);
        // A category that's ticked, chosen again, is dropped: the menu's owner must draw for it. All categories, ticked, changes nothing.
        assertFalse(rows.get(0).again);
        assertTrue(rows.get(1).again);
        assertTrue(Sources.main("Sheet").contains("if (changed != null && (!current || r.again)) changed.run();"));
        assertEquals(Browse.startingCategories(Service.YOUTUBE).size() + 1, rows.size());
        rows.get(0).action.run();
        assertEquals("already all: nothing loads", 0, changed[0]);
        rows.get(1).action.run();
        assertEquals("Gaming", cats.selected);
        assertEquals(1, changed[0]);
        rows.clear();
        cats.rows(rows, () -> changed[0]++);
        assertEquals("     All categories", rows.get(0).title);
        assertEquals("✓  Gaming", rows.get(1).title);
        rows.get(1).action.run();
        assertNull("picked again: dropped", cats.selected);
        assertEquals(2, changed[0]);
        assertTrue("your channels' categories first", cats.front(Arrays.asList("Chess", "Gaming")));
        assertEquals("Chess", cats.list.get(0));
        assertFalse(cats.front(Arrays.asList("chess")));
        assertEquals("All categories ▾", Browse.categoryLabel(null));
        assertEquals("Chess ▾", Browse.categoryLabel("Chess"));
    }

    @Test
    public void theCategoryPillHidesWhileSomethingIsTyped() {
        Browse.Cats cats = new Browse.Cats();
        cats.forService(Service.BITCHUTE);
        assertFalse("none to pick", Browse.categoryVisible("", cats));
        cats.forService(Service.YOUTUBE);
        assertTrue(Browse.categoryVisible("", cats));
        cats.pick("Music");
        assertTrue(Browse.categoryVisible("", cats));
        assertFalse(Browse.categoryVisible("jazz", cats));
        assertTrue(Browse.matches("Grand Theft Auto V (GTA)", "GTA"));
        assertTrue(Browse.matches("chess", "Chess"));
        assertFalse(Browse.matches("", "Chess"));
        assertFalse(Browse.matches("Music", "Chess"));
    }

    /** Everyone's live streams: the services in turn, none twice. Following only: your live channels in the category, most viewers first. */
    @Test
    public void liveListsAreMixedOrKeptToYourOwn() {
        Channel a = live(Service.TWITCH, "a", "Chess", 50), b = live(Service.TWITCH, "b", "Music", 40), k = live(Service.KICK, "k", "Chess", 900);
        List<List<Channel>> lists = Arrays.asList(Arrays.asList(a, b), Arrays.asList(k, live(Service.KICK, "k", "Chess", 900)));
        assertEquals(Arrays.asList("a", "k", "b"), ids(Browse.listed("", null, false, null, lists, null).channels));
        Channel mine = live(Service.TWITCH, "mine", "Chess", 5), other = live(Service.YOUTUBE, "yt", "Music", 70);
        Browse.LiveList got = Browse.listed("", "Chess", true, Arrays.asList(mine, other), lists, new HashSet<>(Arrays.asList(k.key().toLowerCase(java.util.Locale.ROOT))));
        assertEquals("the followed one a service listed is in too; nobody else's", Arrays.asList("k", "mine"), ids(got.channels));
        assertEquals("what your channels are live in, for the category menu", new java.util.LinkedHashSet<>(Arrays.asList("Chess", "Music")), got.cats);
        other.liveTitle = "Late night chess";
        assertTrue("a typed search also reads the title", Browse.inTopic(other, "chess", "chess"));
        assertFalse("a category doesn't", Browse.inTopic(other, "", "Chess"));
        assertTrue(Browse.inTopic(other, "", null));
        assertEquals(1, Browse.answered(Arrays.asList(null, Arrays.asList(a))).size());
    }

    /**
     * Each keeps the live lists it loaded for five minutes, under the same names: Search for as long as its screen is
     * open (a new one loads anew), the picker from one opening to the next, emptied with its other kept lists.
     */
    @Test
    public void liveListsAreKeptAWhileAndAskedForOnce() throws Exception {
        assertEquals("chess|false|TWITCH|", Browse.seenKey("Chess", false, Service.TWITCH));
        assertEquals("|true|null|", Browse.seenKey(null, true, null));
        String search = Sources.main("SearchActivity"), mv = Sources.main("MultiView"), picker = Sources.method(mv, "    private static Sheet openStreamPicker(");
        assertTrue(search.contains("final String seenKey = Browse.seenKey(topic, mine, only);"));
        assertTrue(mv.contains("private static final Recent<Browse.LiveList> browseSeen = new Recent<>(3, 5 * 60_000);"));
        assertTrue(Sources.method(mv, "    static void clearCache() {").contains("browseSeen.clear();"));
        assertEquals("nothing of a closed screen is held for the whole app", 0, Sources.count(Sources.main("Browse"), "LiveList> SEEN"));
        String browse = picker.substring(picker.indexOf("final Runnable runBrowse = () -> {"), picker.indexOf("final Runnable loadCats = () -> {"));
        // Your own only (or a name typed): nobody else's is asked for, and what's listed stays for when that ends.
        ScreensTest.inOrder(browse, "if (!at.browses()) return;", "final String key = Browse.seenKey(topic, false, only);", "if (key.equals(browseFor[0])) return;",
                "final int gen = ++browseGen[0];", "Browse.LiveList seen = browseSeen.get(key, System.currentTimeMillis());");
        assertTrue("a list missing a service isn't kept", browse.contains("if (last && failures == 0) browseSeen.put(key, got, System.currentTimeMillis());"));
        assertTrue("and is asked for again", browse.contains("if (last && failures > 0) browseFor[0] = null;"));
        assertTrue("no service answered: said so", browse.contains("unreachable[0] = last && failures >= ps.size();"));
        // The name typed is deleted: the filters may have changed meanwhile.
        ScreensTest.inOrder(picker, "}).search(\"Search streamers or categories…\", text -> {", "if (!at.searches()) {", "runBrowse.run();", "} else {");
        for (String src : new String[]{search, picker}) assertTrue(src.contains("Workers.asTheyFinish(Browse.asks("));
        // The language or a category chosen while a name is typed: the same channels have that name, so they aren't searched for again.
        ScreensTest.inOrder(picker, "String want = at.searchKey();", "if (!java.util.Objects.equals(want, searchFor[0])) {", "if (want != null) main.post(runSearch);");
        MultiView.PickerFilters at = new MultiView.PickerFilters();
        assertNull(at.searchKey());
        at.q = "lofi";
        assertEquals("lofi|null", at.searchKey());
        at.service[0] = Service.KICK;
        assertEquals("lofi|KICK", at.searchKey());
        at.mine = true;
        assertNull(at.searchKey());
        // A service's popular categories: asked once in half an hour, not at every opening of the picker.
        String top = Sources.method(Sources.main("Browse"), "    static Set<String> topCategories(List<Provider> providers) {");
        ScreensTest.inOrder(top, "List<String> top = TOP.get(key, System.currentTimeMillis());", "if (top == null) {", "top = p.topCategories();", "TOP.put(key, top, System.currentTimeMillis());");
        assertTrue(Sources.main("Browse").contains("TOP = new Recent<>(Service.values().length, 30 * 60_000);"));
        // More categories came in: the pills are drawn for them, not every row again.
        assertTrue(picker.contains("else if (change == Browse.Cats.MORE) sheetRef[0].pills();"));
        Channel a = live(Service.TWITCH, "a", "Chess", 1), k = live(Service.KICK, "k", "Music", 1);
        assertEquals(Arrays.asList("k"), ids(Browse.on(Arrays.asList(a, k), Service.KICK)));
        assertEquals(2, Browse.on(Arrays.asList(a, k), null).size());
        assertTrue(picker.contains("at.cats.front(Browse.categoriesOf(Browse.on(followedRef[0], filterRef[0])));"));
    }

    /** The language pill shows only where a language means something: Kick, Odysee and Twitch say their streams' language. */
    @Test
    public void theLanguagePillShowsOnlyWhereAServiceSaysTheLanguage() {
        assertTrue(Browse.languagesAmong(Service.KICK, Collections.emptyList()));
        assertTrue(Browse.languagesAmong(Service.ODYSEE, Collections.emptyList()));
        assertTrue(Browse.languagesAmong(Service.TWITCH, Collections.emptyList()));
        assertFalse("YouTube alone: no", Browse.languagesAmong(Service.YOUTUBE, Arrays.asList(Service.TWITCH, Service.YOUTUBE)));
        assertTrue("all services, Twitch among them", Browse.languagesAmong(null, Arrays.asList(Service.YOUTUBE, Service.TWITCH)));
        assertFalse(Browse.languagesAmong(null, Arrays.asList(Service.YOUTUBE, Service.RUMBLE, Service.BITCHUTE, Service.VAUGHN)));
        assertEquals("Any language ▾", Browse.languageLabel());
        assertEquals("✓ Following only", Browse.followLabel(true));
        assertEquals("Following only", Browse.followLabel(false));
    }

    @Test
    public void anEmptyListSaysWhatWasLookedFor() throws Exception {
        assertEquals("No live streams right now.", Browse.none(null, false, null));
        assertEquals("No live streams on Kick right now.", Browse.none(null, false, Service.KICK));
        assertEquals("No live streams in Chess right now.", Browse.none("Chess", false, null));
        assertEquals("None of the channels you follow are live in Chess on Kick right now.", Browse.none("Chess", true, Service.KICK));
        assertEquals("None of the channels you follow are live right now.", Browse.none(null, true, null));
        Store.Group g = new Store.Group();
        assertEquals("No streams in this group yet", MultiView.pickerNone(g, null, false, null, false));
        assertEquals("a group has streams, none in the category", "None of the channels you follow are live in Chess right now.", MultiView.pickerNone(g, "Chess", false, null, false));
        assertEquals("your own, no category: past streams count too", "No followed streams available", MultiView.pickerNone(null, null, true, null, false));
        assertEquals("No followed Kick streams available", MultiView.pickerNone(null, null, true, Service.KICK, false));
        assertEquals("None of the channels you follow are live in Chess right now.", MultiView.pickerNone(null, "Chess", true, null, false));
        assertEquals("No live streams right now.", MultiView.pickerNone(null, null, false, null, false));
        assertEquals("no service answered: not \"nothing is live\"", "Couldn't reach the services.", MultiView.pickerNone(null, null, false, null, true));
        assertEquals("Couldn't reach Kick.", MultiView.pickerNone(null, "Chess", false, Service.KICK, true));
        assertTrue(Sources.i18n().contains("\nCouldn't reach %s.\tNo se pudo conectar con %s.\t"));
    }

    /** The picker: everyone's live streams are listed, and any streamer searched for, only while nothing keeps the list to your own. */
    @Test
    public void thePickerLooksBeyondYourChannelsOnlyWhenNotKeptToThem() {
        MultiView.PickerFilters at = new MultiView.PickerFilters();
        assertTrue("as it opens: your streams, then everyone's", at.browses());
        assertFalse(at.searches());
        at.q = "lofi";
        assertTrue("a name typed: any streamer is searched for", at.searches());
        assertFalse(at.browses());
        at.mine = true;
        assertFalse("Following only: your own", at.searches());
        at.q = "";
        assertFalse(at.browses());
        at.mine = false;
        at.group[0] = new Store.Group();
        assertFalse("a group is your own channels", at.browses());
        at.q = "lofi";
        assertFalse(at.searches());
    }

    /** The picker has Search &amp; browse's pills in its order, then the group; and Clear, which puts the language back to any too. */
    @Test
    public void thePickerHasTheSameFiltersAndClear() throws Exception {
        String mv = Sources.main("MultiView"), pills = Sources.method(mv, "    private static List<Sheet.Filter> pickerFilters(");
        ScreensTest.inOrder(pills, "Ui.serviceFilter(services, filterRef, onChanged)", "new Sheet.Filter(Icons.GRID, () -> Browse.categoryLabel(at.cats.selected)",
                "Sheet.Filter.toggle(Icons.PEOPLE, () -> Browse.followLabel(at.mine), () -> at.mine, followingOnly, followingOnly)",
                "new Sheet.Filter(Icons.LANGUAGE, Browse::languageLabel", "new Sheet.Filter(Icons.FOLDER,");
        assertTrue("the category hides while a name is typed, as in Search", pills.contains(".when(() -> at.streams.live() && Browse.categoryVisible(at.q, at.cats))"));
        ScreensTest.inOrder(pills, "rows -> Browse.languageRows(rows, onChanged),", "if (Browse.anyLanguage()) onChanged.run();", "}).when(() -> Browse.languagesAmong(filterRef[0], services)));");
        String search = Sources.main("SearchActivity");
        ScreensTest.inOrder(search, "serviceBtn = button(Icons.TV);", "categoryBtn = button(Icons.GRID);", "followBtn = button(Icons.PEOPLE);", "langBtn = button(Icons.LANGUAGE);");
        assertTrue(search.contains("CompactChip.action(categoryBtn, Browse.categoryLabel(cats.selected), cats.selected != null);"));
        assertTrue(search.contains("CompactChip.action(followBtn, Browse.followLabel(followingOnly), followingOnly);"));
        assertTrue(search.contains("CompactChip.action(langBtn, Browse.languageLabel(), !Provider.language().isEmpty());"));
        assertTrue(search.contains("Sheet.dropdown(this, v, rows -> Browse.languageRows(rows, () -> {"));
        // One copy of each: nothing of it is left in the screens.
        for (String once : new String[]{"\"Just Chatting\", \"Gaming\"", "p.liveInCategory(topic)", "p.topCategories()", "\"All categories\"", "\"✓ Following only\"", "Provider.languageChoices()"})
            assertEquals(once, 0, Sources.count(search + mv, once));

        Sheet.Filter fixed = new Sheet.Filter(Icons.LANGUAGE, () -> "English ▾", () -> true, rows -> { }, null);
        assertFalse("lit, but with nothing to reset it: nothing for Clear", fixed.clears());
        boolean[] on = {true};
        Sheet.Filter following = Sheet.Filter.toggle(Icons.PEOPLE, () -> "Following only", () -> on[0], () -> on[0] = !on[0], () -> on[0] = false);
        assertTrue(following.clears());
        following.toggle.run();
        assertFalse("off: Clear has nothing to do", following.clears());
        assertTrue(following.shownNow());
        assertFalse(following.when(() -> false).shownNow());
        String sheet = Sources.main("Sheet");
        assertTrue(Sources.method(sheet, "    private boolean anyFilterActive()").contains("if (f.clears()) return true;"));
        assertTrue(Sources.method(sheet, "    private void clear()").contains("for (Filter f : filterList) if (f.clears()) f.reset.run();"));
        assertTrue("a pill that's a switch is switched where it is", Sources.method(sheet, "    private void openPicker(int idx)").contains("filter.toggle.run();"));
        assertTrue("pills show and hide as the list is drawn again", Sources.method(sheet, "    void refresh()").contains("pills();"));
        assertTrue("▼ from the search box goes to a pill that's set, never to one that's hidden", sheet.contains("if (filterList.get(i).shownNow() && filterList.get(i).active.getAsBoolean()) return i;"));
    }

    /** ◀ ▶ along the pills pass one that's hidden, and the highlight never lands on it. */
    @Test
    public void hiddenPillsArePassedOver() {
        boolean[] shown = {true, false, true, false};
        assertEquals(2, Sheet.chipToward(shown, 0, 1));
        assertEquals(0, Sheet.chipToward(shown, 2, -1));
        assertEquals(-1, Sheet.chipToward(shown, 2, 1));
        assertEquals(-1, Sheet.chipToward(shown, 0, -1));
        assertEquals(0, Sheet.chipShown(shown, 0));
        assertEquals("hidden: the next one", 2, Sheet.chipShown(shown, 1));
        assertEquals("none after it: the one before", 2, Sheet.chipShown(shown, 3));
        assertEquals(-1, Sheet.chipShown(new boolean[]{false, false}, 0));
    }

    /** A category keeps the picker to live streams in it: your past streams aren't in a category. */
    @Test
    public void aCategoryNarrowsThePickersOwnRowsToo() throws Exception {
        String rows = Sources.method(Sources.main("MultiView"), "    private static int followedRows(");
        assertTrue(rows.contains("if (cat != null && !Browse.matches(c.liveCategory, cat)) continue;"));
        assertTrue(rows.contains("if (past == null || cat != null || !kind.past()) return shown;"));
        String picker = Sources.method(Sources.main("MultiView"), "    private static Sheet openStreamPicker(");
        assertTrue(picker.contains("String cat = at.category();"));
        assertTrue(Sources.method(Sources.main("MultiView"), "        String category() {").contains("return q.isEmpty() && streams.live() ? cats.selected : null;"));
        assertTrue("no more than the list can draw quickly", picker.contains("if (listed >= BROWSE_MOST) break;"));
        assertEquals(30, MultiView.BROWSE_MOST);
    }

    /** Owner, 2026-12-24: the pills set the language of live lists; Settings has no row for it, on the TV or the page. */
    @Test
    public void settingsHasNoLiveStreamLanguage() throws Exception {
        String settings = Sources.main("SettingsActivity") + Sources.main("WebSettings") + Sources.main("SettingGates");
        assertEquals(0, Sources.count(settings, "streamLang"));
        assertEquals(0, Sources.count(settings, "Provider.language"));
        assertFalse(Sources.i18n().contains("\nLive stream language\t"));
        assertTrue("what was chosen is still in a backup", Sources.main("Backup").contains("streamLanguage") || Sources.main("Provider").contains("getString(\"streamLanguage\", \"\")"));
    }

    /** Owner, 2026-12-24: "add a filter pill for live/past streams/both" (the stream pop-up lists both). */
    @Test public void thePopUpListsLiveStreamsPastOnesOrBoth() throws Exception {
        assertTrue(Browse.Streams.BOTH.live() && Browse.Streams.BOTH.past());
        assertTrue(Browse.Streams.LIVE.live() && !Browse.Streams.LIVE.past());
        assertTrue(!Browse.Streams.PAST.live() && Browse.Streams.PAST.past());
        // The pill's choices: the one chosen is ticked, and choosing it again changes nothing.
        List<Sheet.Row> rows = new ArrayList<>();
        List<Browse.Streams> chosen = new ArrayList<>();
        Browse.Streams.rows(rows, Browse.Streams.LIVE, chosen::add);
        assertEquals(3, rows.size());
        assertEquals(Sheet.tick(false) + "All streams", rows.get(0).title);
        assertEquals(Sheet.tick(true) + "Live streams", rows.get(1).title);
        assertEquals(Sheet.tick(false) + "Past streams", rows.get(2).title);
        rows.get(1).action.run();
        assertTrue(chosen.isEmpty());
        rows.get(2).action.run();
        assertEquals(Arrays.asList(Browse.Streams.PAST), chosen);
        // Both, as before, until one is chosen. Past streams only: nobody's live streams are asked for or searched, and no category is listed.
        MultiView.PickerFilters at = new MultiView.PickerFilters();
        assertEquals(Browse.Streams.BOTH, at.streams);
        at.cats.forService(Service.KICK);
        at.cats.choose("Chess");
        assertTrue(at.browses());
        assertEquals("Chess", at.category());
        at.q = "zed";
        assertTrue(at.searches());
        assertNull("typed: not in a category", at.category());
        at.streams = Browse.Streams.PAST;
        assertFalse(at.searches());
        assertNull(at.searchKey());
        at.q = "";
        assertFalse(at.browses());
        assertNull("a past stream isn't in a category", at.category());
        at.streams = Browse.Streams.LIVE;
        assertTrue(at.browses());
        assertEquals("Chess", at.category());
        // The pill is there where past streams are offered, Clear puts it back, and each kind of row follows it.
        String mv = Sources.main("MultiView");
        ScreensTest.inOrder(Sources.method(mv, "    private static List<Sheet.Filter> pickerFilters(List<Service> services, List<Store.Group> groups,"), "if (past) {", "at.streams = s;", "onChanged.run();",
                "new Sheet.Filter(Icons.FILM, () -> I18n.t(at.streams.label) + \" ▾\", () -> at.streams != Browse.Streams.BOTH,", "rows -> Browse.Streams.rows(rows, at.streams, show), () -> show.accept(Browse.Streams.BOTH)));");
        assertTrue(mv.contains("pickerFilters(services, groups, allFollowed, at, onPickVideo != null, () -> {"));
        ScreensTest.inOrder(Sources.method(mv, "    private static int followedRows(Activity a, List<Sheet.Row> rows, Store store, String q, Service f, Store.Group group, String cat, Browse.Streams kind,"),
                "if (kind.live()) for (Channel c : live) {", "if (past == null || cat != null || !kind.past()) return shown;");
        assertTrue(mv.contains("if (!at.streams.live()) return n;"));
        assertTrue(mv.contains("if (g != null && q.isEmpty() && kind.live() && cat == null) {"));
        assertTrue(mv.contains("}).when(() -> at.streams.live() && Browse.categoryVisible(at.q, at.cats)));"));
        assertTrue(mv.contains("kind.live() ? pickerNone(g, cat, at.mine, f, unreachable[0] && at.browses()) : I18n.t(\"No past streams yet.\")"));
        for (Browse.Streams s : Browse.Streams.values()) assertTrue(s.label, Sources.i18n().contains("\n" + s.label + "\t"));
    }
}

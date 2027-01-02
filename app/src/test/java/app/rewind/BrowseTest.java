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
 * the service, the category and the language (owner, 2026-12-24).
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

    /** Everyone's live streams: the services in turn, none twice. */
    @Test
    public void liveListsAreMixed() {
        Channel a = live(Service.TWITCH, "a", "Chess", 50), b = live(Service.TWITCH, "b", "Music", 40), k = live(Service.KICK, "k", "Chess", 900);
        assertEquals(Arrays.asList("a", "k", "b"), ids(Browse.interleave(Arrays.asList(Arrays.asList(a, b), Arrays.asList(k, live(Service.KICK, "k", "Chess", 900))))));
        assertEquals(1, Browse.answered(Arrays.asList(null, Arrays.asList(a))).size());
    }

    /**
     * Search keeps the live lists it loaded for as long as its screen is open (a new one loads anew).
     */
    @Test
    public void liveListsAreKeptAWhileAndAskedForOnce() throws Exception {
        assertEquals("chess|TWITCH|", Browse.seenKey("Chess", Service.TWITCH));
        assertEquals("|null|", Browse.seenKey(null, null));
        String search = Sources.main("SearchActivity");
        assertTrue(search.contains("final String seenKey = Browse.seenKey(topic, only);"));
        assertEquals("nothing of a closed screen is held for the whole app", 0, Sources.count(Sources.main("Browse"), "Recent<List<Channel>>"));
        assertTrue(search.contains("Workers.asTheyFinish(Browse.asks("));
        // A service's popular categories: asked once in half an hour.
        String top = Sources.method(Sources.main("Browse"), "    static Set<String> topCategories(List<Provider> providers) {");
        ScreensTest.inOrder(top, "List<String> top = TOP.get(key, System.currentTimeMillis());", "if (top == null) {", "top = p.topCategories();", "TOP.put(key, top, System.currentTimeMillis());");
        assertTrue(Sources.main("Browse").contains("TOP = new Recent<>(Service.values().length, 30 * 60_000);"));
    }

    /** The language pill shows only once a service is chosen that has it: Kick, Odysee and Twitch say their streams' language. */
    @Test
    public void theLanguagePillShowsOnlyWhereAServiceSaysTheLanguage() {
        for (Service s : new Service[]{Service.KICK, Service.ODYSEE, Service.TWITCH}) assertTrue(s.label, Browse.languages(s));
        for (Service s : new Service[]{Service.YOUTUBE, Service.RUMBLE, Service.BITCHUTE, Service.VAUGHN}) assertFalse(s.label, Browse.languages(s));
        assertFalse("all services: one has to be chosen (owner, 2026-12-31)", Browse.languages(null));
        assertEquals("Any language ▾", Browse.languageLabel());
    }

    @Test
    public void anEmptyListSaysWhatWasLookedFor() throws Exception {
        assertEquals("No live streams right now.", Browse.none(null, null));
        assertEquals("No live streams on Kick right now.", Browse.none(null, Service.KICK));
        assertEquals("No live streams in Chess right now.", Browse.none("Chess", null));
        assertEquals("No live streams in Chess on Kick right now.", Browse.none("Chess", Service.KICK));
        assertEquals("None of the channels you follow are live right now.", Browse.noneFollowed(null));
        // The stream picker: the people you follow who are live, and what keeps the list empty.
        android.content.Context before = Provider.app;
        java.util.Map<Service, Provider> were = new java.util.HashMap<>(Provider.all);
        Provider.app = new FakePrefs.App();
        for (Provider p : new Provider[]{new KickProvider(), new YouTubeProvider(), new RumbleProvider(), new TwitchProvider()}) Provider.all.put(p.service(), p);
        try {
            java.util.Set<Service> all = java.util.EnumSet.noneOf(Service.class), noKick = java.util.EnumSet.of(Service.KICK), none = java.util.EnumSet.allOf(Service.class);
            List<Store.Followed> kick = Arrays.asList(followed(Service.KICK, "ann")), both = Arrays.asList(followed(Service.KICK, "ann"), followed(Service.YOUTUBE, "bea"));
            Store.Group g = new Store.Group();
            assertEquals("None of the channels you follow are live right now.", StreamPicker.pickerNone(both, all, false, null, null));
            assertEquals("None of the channels you follow are live on Kick right now.", StreamPicker.pickerNone(kick, all, false, null, Service.KICK));
            assertEquals("Nobody in this group is live right now.", StreamPicker.pickerNone(both, all, false, g, null));
            assertEquals("the one live is on screen already", "Nobody else you follow is live right now.", StreamPicker.pickerNone(both, all, true, null, null));
            assertEquals("Follow channels to see them here", StreamPicker.pickerNone(new ArrayList<>(), all, false, null, null));
            // One service or group at a time says nothing about the others, and no answer isn't "nobody".
            assertEquals("others are live elsewhere", "Nobody else here is live right now.", StreamPicker.pickerNone(kick, all, true, null, Service.KICK));
            assertEquals("Nobody else here is live right now.", StreamPicker.pickerNone(both, all, true, g, null));
            assertEquals("Couldn't reach the services.", StreamPicker.pickerNone(both, none, false, null, null));
            assertEquals("Couldn't reach Kick.", StreamPicker.pickerNone(kick, none, false, g, Service.KICK));
            assertEquals("one gave no answer, the other did", "Couldn't reach Kick.", StreamPicker.pickerNone(both, noKick, false, null, null));
            assertEquals("some of them, by name: the third did answer", "Couldn't reach Kick and YouTube.", StreamPicker.pickerNone(Arrays.asList(followed(Service.KICK, "ann"),
                    followed(Service.YOUTUBE, "bea"), followed(Service.RUMBLE, "cal")), java.util.EnumSet.of(Service.KICK, Service.YOUTUBE), false, null, null));
            assertEquals("the one chosen did answer", "None of the channels you follow are live on YouTube right now.",
                    StreamPicker.pickerNone(Arrays.asList(followed(Service.YOUTUBE, "bea")), noKick, false, null, Service.YOUTUBE));
            assertEquals("nothing was asked without the sign-in", "Add your Twitch client ID in Settings ▶ Twitch and sign in",
                    StreamPicker.pickerNone(Arrays.asList(followed(Service.TWITCH, "cat")), all, false, null, null));
        } finally {
            Provider.app = before;
            Provider.all.clear();
            Provider.all.putAll(were);
        }
        // Which services were silent is read from what the last check kept: one that answered for any of its channels wasn't.
        Store.Followed ann = followed(Service.KICK, "ann"), art = followed(Service.KICK, "art"), bea = followed(Service.YOUTUBE, "bea");
        LiveState.Snapshot last = new LiveState.Snapshot(new java.util.HashMap<>(), 1, new java.util.HashSet<>(Arrays.asList(LiveState.key(ann))));
        assertEquals(java.util.EnumSet.of(Service.YOUTUBE), last.silent(Arrays.asList(ann, art, bea)));
        assertEquals(java.util.EnumSet.of(Service.KICK), last.silent(Arrays.asList(art)));
        String picker = Sources.main("StreamPicker");
        assertTrue(picker.contains("pickerNone(lookedAt(followed, only, group), silent, !all.isEmpty(), group, only)"));
        ScreensTest.inOrder(picker, "silent = r.answered ? silent(followed) : java.util.EnumSet.allOf(Service.class);", "sheet.refreshAtTop();");
        assertTrue(Sources.i18n().contains("\nCouldn't reach %s.\tNo se pudo conectar con %s.\t"));
    }

    private static Store.Followed followed(Service s, String id) {
        Store.Followed f = new Store.Followed();
        f.service = s;
        f.id = f.name = id;
        return f;
    }

    /** Search's pills, in order, and a menu's: Clear resets what has something to reset. */
    @Test
    public void searchAndMenusHaveTheirPillsAndClear() throws Exception {
        String search = Sources.main("SearchActivity");
        ScreensTest.inOrder(search, "serviceBtn = button(Icons.TV);", "categoryBtn = button(Icons.GRID);", "langBtn = button(Icons.LANGUAGE);");
        assertTrue(search.contains("CompactChip.action(categoryBtn, Browse.categoryLabel(cats.selected), cats.selected != null);"));
        assertTrue(search.contains("CompactChip.action(langBtn, Browse.languageLabel(), !Provider.language().isEmpty());"));
        assertEquals("no Following only any more: Home and the stream picker list them (owner, 2026-12-31)", 0, Sources.count(search, "ollowingOnly"));
        // Gone with a service that has none: one left chosen would go on filtering unseen, and the list is loaded after.
        ScreensTest.inOrder(Sources.method(search, "    private void labels() {"), "boolean langs = Browse.languages(Browse.categoryService(filter));", "if (!langs) Browse.anyLanguage();", "CompactChip.action(langBtn,", "showButton(langBtn, langs);");
        assertTrue(search.contains("Sheet.dropdown(this, v, rows -> Browse.languageRows(rows, () -> {"));
        for (String once : new String[]{"\"Just Chatting\", \"Gaming\"", "p.liveInCategory(topic)", "p.topCategories()", "\"All categories\"", "Provider.languageChoices()"})
            assertEquals(once, 0, Sources.count(search, once));
        Sheet.Filter setting = new Sheet.Filter(Icons.SORT, () -> "Sort ▾", () -> true, rows -> { }, null);
        assertFalse("lit, but with nothing to reset it: nothing for Clear", setting.clears());
        boolean[] on = {true};
        Sheet.Filter group = new Sheet.Filter(Icons.FOLDER, () -> "Group ▾", () -> on[0], rows -> { }, () -> on[0] = false);
        assertTrue(group.clears());
        group.reset.run();
        assertFalse("all groups: Clear has nothing to do", group.clears());
        String sheet = Sources.main("Sheet");
        assertTrue(Sources.method(sheet, "    private boolean anyFilterActive()").contains("if (f.clears()) return true;"));
        assertTrue(Sources.method(sheet, "    private void clear()").contains("for (Filter f : filterList) if (f.clears()) f.reset.run();"));
        assertTrue("▼ from the search box goes to a pill that's set", sheet.contains("if (filterList.get(i).active.getAsBoolean()) return i;"));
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

    /** Owner, 2026-12-24: the pills set the language of live lists; Settings has no row for it, on the TV or the page. */
    @Test
    public void settingsHasNoLiveStreamLanguage() throws Exception {
        String settings = Sources.main("SettingsActivity") + Sources.main("WebSettings") + Sources.main("SettingGates");
        assertEquals(0, Sources.count(settings, "streamLang"));
        assertEquals(0, Sources.count(settings, "Provider.language"));
        assertFalse(Sources.i18n().contains("\nLive stream language\t"));
        assertTrue("what was chosen is still in a backup", Sources.main("Backup").contains("streamLanguage") || Sources.main("Provider").contains("getString(\"streamLanguage\", \"\")"));
    }
}

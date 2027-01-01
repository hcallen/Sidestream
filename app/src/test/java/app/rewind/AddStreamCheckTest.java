package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Adding a stream while watching one checks who's live when it's due, as Home does, and says so with Home's pill
 * (owner, 2026-12-21: the list kept from the last check showed, with nothing saying it was being checked).
 */
public class AddStreamCheckTest {
    private static final long FRESH = 290_000; // five minutes between checks, less ten seconds

    @Test
    public void dueWhenTheLastCheckIsOldOrThereIsNone() {
        long now = 1_000_000_000L;
        assertTrue("never checked", LiveState.due(0, now, FRESH));
        assertFalse("checked a minute ago", LiveState.due(now - 60_000, now, FRESH));
        assertFalse(LiveState.due(now - FRESH + 1, now, FRESH));
        assertTrue("as old as a check may be", LiveState.due(now - FRESH, now, FRESH));
        assertTrue("an hour ago", LiveState.due(now - 3_600_000, now, FRESH));
        assertTrue("after now: the clock went back, so it can't be trusted", LiveState.due(now + 5_000, now, FRESH));
    }

    @Test
    public void thePickerChecksWhenDueAndSaysSoLikeHome() throws Exception {
        String mv = Sources.main("MultiView");
        // The list it has shows at once; it's checked again when who's live is due, not only when it has none.
        assertTrue(mv.contains("final boolean[] loading = {cached == null || !kept && LiveState.due()};"));
        assertTrue(mv.contains("final List<Channel>[] followedRef = new List[]{cached != null ? cached : new ArrayList<>()};"));
        // Still checking after an older answer handed over when its wait ran out (ServicesCheckTest).
        ScreensTest.inOrder(mv, "if (loading[0]) {", "List<Channel> fresh = followedOrder(r.liveToShow());", "loading[0] = r.pending != null;",
                "followedRef[0] = fresh;", "sheetRef[0].refresh();");
        // The same words as Home's pill while who's live is checked.
        assertTrue(Sources.main("MainActivity").contains("I18n.t(\"Checking who's live…\")"));
        assertTrue(mv.contains("pickerWait(a, loading[0] ? I18n.t(\"Checking who's live…\") : null);"));
        // The check is the shared one, with the same "due" as Home's (LiveState.freshMs).
        assertTrue(mv.contains("LiveState.check(store.allFollowed(), null, LiveState.freshMs(), 6000, null)"));
    }

    /** No who's-live check unless someone is looking at who's live (owner, 2026-12-21), at the Settings' pace. */
    @Test
    public void noCheckInTheBackground() throws Exception {
        String mv = Sources.main("MultiView");
        assertFalse("no check while a stream plays", mv.contains("preloadTask"));
        assertFalse(mv.contains("Math.min(150_000"));
        // Add stream and channel zapping list the one saved check, no list of their own (review, 2026-12-21).
        assertFalse(mv.contains("followedLiveCache"));
        // The pop-ups' check keeps it up to date: the picker asks nothing more as it opens (owner, 2026-12-31).
        ScreensTest.inOrder(mv, "final boolean kept = Alerts.keepsFresh(store.allFollowed());", "List<Channel> cached = savedFollowedLive(store, kept);");
        // The setting that turned the background check on is gone, on the TV and the phone page.
        assertFalse(Sources.main("SettingsActivity").contains("\"preload\""));
        assertFalse(Sources.main("WebSettings").contains("\"preload\""));
        assertFalse(Sources.main("MainActivity").contains("seedLiveCache"));
        // Go-live alerts only check while a Sidestream screen shows (they can't show otherwise).
        ScreensTest.inOrder(Sources.method(Sources.main("Alerts"), "    private static void check() {"),
                "if (!enabled()) return;", "if (!App.visible()) {", "seen = null;", "return;", "LiveState.check(");
    }

    /**
     * Zapping (CH+/CH-) goes by the saved check while it isn't due; when it is, the press is a reason to check: Home's
     * pill, then the zap (review, 2026-12-21: after a few minutes of watching, every press opened the picker instead).
     */
    @Test
    public void zappingChecksWhenDueThenZaps() throws Exception {
        String zap = Sources.method(Sources.main("MultiView"), "    static void zap(StreamView s, int dir) {");
        ScreensTest.inOrder(zap, "if (s.channel() == null || zapChecking) return;",
                "boolean kept = Alerts.keepsFresh(s.store.allFollowed());", "List<Channel> saved = !kept && LiveState.due() ? null : savedFollowedLive(s.store, kept);", "zapTo(s, dir, saved);", "return;",
                "zapChecking = true;", "pill.begin(key, I18n.t(\"Checking who's live…\"));", "try {", "found = loadFollowedLive(s.store);", "} catch (RuntimeException e) {", "App.MAIN.post(() -> {",
                "zapChecking = false;", "pill.end(key);", "zapTo(s, dir, fresh);");
    }

    /** The check takes a few seconds: the stream that was zapped changes, not the one highlighted by the time it answers. */
    @Test
    public void aZapChangesTheStreamItWasPressedOn() throws Exception {
        String to = Sources.method(Sources.main("MultiView"), "    private static void zapTo(StreamView s, int dir, List<Channel> followedLive) {");
        ScreensTest.inOrder(to, "if (s.isFinishing() || s.isDestroyed() || s.channel() == null) return;", "zapTarget(live, s.channel(), on.showing(), dir);",
                "if (on.isActive(s)) on.pick(false);", "return;", "on.switchTo(s, target);");
        assertFalse("nothing that goes to the highlighted stream", to.contains("openLive(") || to.contains("playHere("));
        assertTrue(Sources.main("StreamView").contains("MultiView.zap(this, "));
    }

    /** The saved check, whoever made it, as Add stream lists it: followed only, most watched first, hidden left out. */
    @Test
    public void theSavedCheckIsWhatAddStreamShows() throws Exception {
        android.content.Context before = Provider.app;
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        Provider was = Provider.all.put(Service.YOUTUBE, new YouTubeProvider());
        LiveState.reload();
        try {
            Store store = FakePrefs.store(app);
            Channel quiet = live("quiet", 10), busy = live("busy", 500), hidden = live("hidden", 900), stranger = live("stranger", 50);
            store.follow(quiet);
            store.follow(busy);
            store.follow(hidden);
            store.setHidden(hidden, true);
            assertNull("no check yet", MultiView.savedFollowedLive(store));
            List<Store.Followed> asked = new ArrayList<>(store.allFollowed());
            asked.add(Store.Followed.of(stranger)); // home also checks recently watched channels
            LiveState.check(asked, null, 0, 0, null, (svc, l) -> {
                List<Channel> out = new ArrayList<>();
                for (Store.Followed f : l) for (Channel c : new Channel[]{quiet, busy, hidden, stranger}) if (c.id.equals(f.id)) out.add(c);
                return out;
            }, svc -> true);
            List<Channel> shown = MultiView.savedFollowedLive(store);
            assertEquals(Arrays.asList("busy", "quiet"), names(shown));
            store.follow(live("newcomer", 1)); // nothing known of it yet: there's no saved answer for all of them
            assertNull(MultiView.savedFollowedLive(store));
        } finally {
            if (was == null) Provider.all.remove(Service.YOUTUBE);
            else Provider.all.put(Service.YOUTUBE, was);
            Provider.app = before;
            LiveState.reload();
        }
    }

    /**
     * Owner, 2026-12-31: "just limit to people you follow". The picker lists the followed channels that are live in the
     * order chosen for live streams on Home, kept to a service and a group.
     */
    @Test
    public void thePickerListsWhoYouFollowInTheChosenOrder() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        try {
            Store store = FakePrefs.store((FakePrefs.App) Provider.app);
            Channel bravo = live("bravo", 500), alpha = live("alpha", 10), zed = live("zed", 90);
            zed.service = Service.KICK;
            zed.liveStartedAt = 3000;
            alpha.liveStartedAt = 2000;
            bravo.liveStartedAt = 1000;
            List<Channel> live = Arrays.asList(alpha, bravo, zed);
            assertEquals(Arrays.asList("bravo", "zed", "alpha"), names(MultiView.pickerList(store, live, null, null)));
            store.setLiveSort("newest");
            assertEquals(Arrays.asList("zed", "alpha", "bravo"), names(MultiView.pickerList(store, live, null, null)));
            store.setLiveSort("name");
            assertEquals(Arrays.asList("alpha", "bravo", "zed"), names(MultiView.pickerList(store, live, null, null)));
            assertEquals(Arrays.asList("zed"), names(MultiView.pickerList(store, live, Service.KICK, null)));
            Store.Group g = new Store.Group();
            g.keys = new ArrayList<>(Arrays.asList(LiveState.key(zed), LiveState.key(alpha)));
            assertEquals(Arrays.asList("alpha", "zed"), names(MultiView.pickerList(store, live, null, g)));
            g.sort = GroupSort.OWN;
            assertEquals("a group goes by its own order, as on Home (owner, 2026-12-31)", Arrays.asList("zed", "alpha"), names(MultiView.pickerList(store, live, null, g)));
            g.keys.add(LiveState.key(bravo));
            g.sort = GroupSort.VIEWERS;
            assertEquals(Arrays.asList("bravo", "zed", "alpha"), names(MultiView.pickerList(store, live, null, g)));
            assertEquals("the saved list isn't touched", Arrays.asList("alpha", "bravo", "zed"), names(live));
        } finally {
            Provider.app = before;
        }
    }

    /** Nobody else is looked for: no search, popular streams, categories or past streams, so opening it costs next to nothing. */
    @Test
    public void thePickerAsksForNothingButWhoIsLive() throws Exception {
        String picker = Sources.method(Sources.main("MultiView"), "    private static Sheet openStreamPicker(");
        for (String ask : new String[]{".search(q)", "Browse.asks(", "Browse.topCategories(", "categoriesByViewers(", ".videos(", "CategoryLive."}) assertEquals(ask, 0, Sources.count(picker, ask));
        assertEquals("one check, when it's due", 2, Sources.count(picker, "pickerPool.execute(load[0])"));
        assertEquals("no search box (owner, 2026-12-31)", 0, Sources.count(picker, ".search("));
        ScreensTest.inOrder(picker, "onClose(() -> {", "images.shutdown();");
        assertTrue("who is on screen already isn't offered", picker.contains("shown = without(all, excludeKeys);"));
        assertEquals(Arrays.asList("alpha"), names(MultiView.without(Arrays.asList(live("alpha", 1), live("bravo", 2)), java.util.Collections.singleton(LiveState.key(live("bravo", 2))))));
    }

    /** Owner, 2026-12-31: the live sort choices of Home, one setting for both; and how many are live beside each service. */
    @Test
    public void thePickersPillsSortAndCount() throws Exception {
        String mv = Sources.main("MultiView"), pills = Sources.method(mv, "    private static List<Sheet.Filter> pickerFilters(");
        ScreensTest.inOrder(pills, "Ui.serviceFilter(services, service, counts)", "RowOption order = RowOption.liveSort(store);", "new Sheet.Filter(Icons.SORT,", "if (group[0] == null) order.set.accept(order.values[to]);",
                "else if (store.setGroupSort(group[0].name, GroupSort.ALL.get(to))) group[0].sort = GroupSort.ALL.get(to);", "}, null)); // a setting", "return out;");
        ScreensTest.inOrder(pills, "everyone = () -> !groupsTab[0] && group[0] == null;", "() -> everyone.getAsBoolean() ? f.label.get() : null, () -> everyone.getAsBoolean() && f.active.getAsBoolean()");
        assertTrue("the same choices as Home's row", Sources.main("RowOption").contains("out.add(liveSort(s));"));
        assertTrue("those on screen aren't counted", mv.contains("for (Channel c : without(pickerList(store, followedRef[0], null, group[0]), excludeKeys)) n.merge(c.service, 1, Integer::sum);"));
        java.util.Map<Service, Integer> live = new java.util.EnumMap<>(Service.class);
        assertFalse("nobody to put in order", MultiView.sortable(live));
        live.put(Service.KICK, 1);
        assertFalse("nor just one", MultiView.sortable(live));
        live.put(Service.YOUTUBE, 1);
        assertTrue("two, on two services", MultiView.sortable(live));
        assertTrue("then the pill isn't there", pills.contains("() -> (!groupsTab[0] || group[0] != null) && sortable(counts.get()) ? "));
        live.put(Service.KICK, 2);
        live.put(Service.YOUTUBE, 3);
        Service[] chosen = {null};
        Sheet.Filter f = Ui.serviceFilter(Arrays.asList(Service.KICK, Service.TWITCH, Service.YOUTUBE), chosen, () -> live);
        List<Sheet.Row> rows = new ArrayList<>();
        f.choices.fill(rows);
        List<String> said = new ArrayList<>();
        for (Sheet.Row r : rows) said.add(r.title.replace(Sheet.tick(true), "").replace(Sheet.tick(false), ""));
        assertEquals(Arrays.asList("All services (5)", "Kick (2)", "Twitch (0)", "YouTube (3)"), said);
        rows.get(1).action.run();
        assertEquals(Service.KICK, chosen[0]);
        f.reset.run();
        assertNull(chosen[0]);
    }

    /** Owner, 2027-01-01: the groups with someone live in a tab of their own, each opening its list in the same menu; no tabs while no group has anyone live. */
    @Test
    public void groupsHaveATabOfTheirOwn() throws Exception {
        String picker = Sources.method(Sources.main("MultiView"), "    private static Sheet openStreamPicker(");
        ScreensTest.inOrder(picker, "if (groups.isEmpty()) groupsTab[0] = false;", "if (groupsTab[0] && group[0] == null) {", "for (Store.Group g : groups) {", "rows.add(Sheet.Row.group(images, g.name, in.size(), faces, () -> {", "group[0] = g;", "sheetRef[0].page(g.name, null);",
                "return;", "for (Channel c : shown) rows.add(Sheet.Row.stream(");
        ScreensTest.inOrder(picker, ".tabs(new String[]{\"Everyone live\", \"Groups\"}, () -> group[0] != null || groups.isEmpty() ? null", "without(followedRef[0], excludeKeys).size(), groups.size()}", "to -> groupsTab[0] = to == 1");
        ScreensTest.inOrder(picker, ".backFirst(() -> {", "if (group[0] == null) return false;", "group[0] = null;", "sheetRef[0].page(I18n.t(title), from);", "return true;");
        ScreensTest.inOrder(picker, "followedRef[0] = fresh;", "found.run();", "sheetRef[0].refresh();");
        Channel ann = live("ann", 1), bea = live("bea", 2);
        Store.Group music = new Store.Group(), space = new Store.Group(), empty = new Store.Group();
        music.keys.addAll(Arrays.asList(LiveState.key(ann), LiveState.key(live("off", 0))));
        space.keys.add(LiveState.key(bea));
        List<Store.Group> all = Arrays.asList(space, empty, music);
        java.util.Set<String> none = java.util.Collections.emptySet();
        assertEquals("in the owner's order, without one nobody is live in", Arrays.asList(space, music), MultiView.liveGroups(all, Arrays.asList(ann, bea), none));
        assertEquals("nor one whose only live channel is on screen already", Arrays.asList(music), MultiView.liveGroups(all, Arrays.asList(ann, bea), java.util.Collections.singleton(LiveState.key(bea))));
        assertEquals(Arrays.asList(), MultiView.liveGroups(all, Arrays.asList(), none));
        Sheet.Row r = Sheet.Row.group(null, "Music", 4, new String[][]{{"Ann", "a.jpg"}}, () -> {});
        assertEquals("📁  Music", r.title);
        assertEquals(I18n.f("%s live", 4), r.value);
        assertTrue("its name isn't translated, it has an arrow, and the menu stays", r.raw && r.opens && r.keepOpen);
        assertEquals("Back finds it again", "group:Music", r.key);
        assertTrue(r.sameView(Sheet.Row.group(null, "Music", 4, new String[][]{{"Ann", "a.jpg"}}, () -> {})));
        assertFalse("someone else in it", r.sameView(Sheet.Row.group(null, "Music", 4, new String[][]{{"Bea", "b.jpg"}}, () -> {})));
        String sheet = Sources.main("Sheet");
        ScreensTest.inOrder(Sources.method(sheet, "    private void back() {"), "if (backFirst != null && backFirst.getAsBoolean()) return;", "dismiss();");
        ScreensTest.inOrder(Sources.method(sheet, "    private void inPlace(int i, Row r, Runnable action) {"), "turned = false;", "action.run();", "if (getParent() != null && !turned) refill(");
    }

    private static Channel live(String id, long viewers) {
        Channel c = new Channel();
        c.service = Service.YOUTUBE;
        c.id = id;
        c.name = id;
        c.live = true;
        c.viewers = viewers;
        return c;
    }

    private static List<String> names(List<Channel> l) {
        List<String> out = new ArrayList<>();
        for (Channel c : l) out.add(c.id);
        return out;
    }
}

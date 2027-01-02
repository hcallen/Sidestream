package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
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
        String mv = Sources.main("MultiView"), picker = Sources.main("StreamPicker");
        // The list it has shows at once; it's checked again when who's live is due, not only when it has none.
        assertTrue(picker.contains("loading = cached == null || (kept ? Alerts.askAgain() : LiveState.due());"));
        assertTrue(picker.contains("live = cached != null ? cached : new ArrayList<>();"));
        // Still checking after an older answer handed over when its wait ran out (ServicesCheckTest).
        ScreensTest.inOrder(picker, "if (loading) MultiView.pickerPool.execute(this::check);", "List<Channel> fresh = MultiView.followedOrder(r.liveToShow());", "loading = r.pending != null;",
                "live = fresh;", "sheet.refreshAtTop();");
        // The same words as Home's pill while who's live is checked.
        assertTrue(Sources.main("MainActivity").contains("I18n.t(\"Checking who's live…\")"));
        assertTrue(picker.contains("loading ? I18n.t(\"Checking who's live…\") : null);"));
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
        ScreensTest.inOrder(Sources.main("StreamPicker"), "final boolean kept = Alerts.keepsFresh(store.allFollowed());", "List<Channel> cached = MultiView.savedFollowedLive(store, kept);");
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
            assertEquals(Arrays.asList("bravo", "zed", "alpha"), names(StreamPicker.pickerList(store, live, null, null, java.util.Collections.emptyMap())));
            store.setLiveSort("newest");
            assertEquals(Arrays.asList("zed", "alpha", "bravo"), names(StreamPicker.pickerList(store, live, null, null, java.util.Collections.emptyMap())));
            store.setLiveSort("name");
            assertEquals(Arrays.asList("alpha", "bravo", "zed"), names(StreamPicker.pickerList(store, live, null, null, java.util.Collections.emptyMap())));
            assertEquals(Arrays.asList("zed"), names(StreamPicker.pickerList(store, live, Service.KICK, null, java.util.Collections.emptyMap())));
            Store.Group g = new Store.Group();
            g.keys = new ArrayList<>(Arrays.asList(LiveState.key(zed), LiveState.key(alpha)));
            assertEquals(Arrays.asList("alpha", "zed"), names(StreamPicker.pickerList(store, live, null, g, java.util.Collections.emptyMap())));
            g.sort = GroupSort.OWN;
            assertEquals("a group goes by its own order, as on Home (owner, 2026-12-31)", Arrays.asList("zed", "alpha"), names(StreamPicker.pickerList(store, live, null, g, java.util.Collections.emptyMap())));
            g.keys.add(LiveState.key(bravo));
            g.sort = GroupSort.VIEWERS;
            assertEquals(Arrays.asList("bravo", "zed", "alpha"), names(StreamPicker.pickerList(store, live, null, g, java.util.Collections.emptyMap())));
            assertEquals("the saved list isn't touched", Arrays.asList("alpha", "bravo", "zed"), names(live));
        } finally {
            Provider.app = before;
        }
    }

    /** Opening it costs next to nothing: no search, popular streams, or categories, and past streams only of a channel that is opened. */
    @Test
    public void thePickerAsksForNothingButWhoIsLive() throws Exception {
        String picker = Sources.main("StreamPicker");
        for (String ask : new String[]{".search(", "Browse.asks(", "Browse.topCategories(", "categoriesByViewers(", ".videos(", "CategoryLive."}) assertEquals(ask, 0, Sources.count(picker, ask));
        assertEquals("one check, when it's due", 2, Sources.count(picker, "MultiView.pickerPool.execute(this::check)"));
        assertEquals("past streams, from the answer everyone shares", 1, Sources.count(picker, "PastStreams.of("));
        ScreensTest.inOrder(Sources.method(picker, "    private void fill(List<Sheet.Row> rows) {"), "if (channel != null && past.get(", "load(channel, ");
        assertEquals("only there", 1, Sources.count(picker, " load(channel, "));
        ScreensTest.inOrder(Sources.method(picker, "    private Map<String, Long> last() {"), "if (last != null) return last;", "LastLive.ask(store, false, () -> {", "if (!open()) return;");
        ScreensTest.inOrder(picker, "onClose(() -> {", "images.shutdown();");
        assertTrue("who is on screen already isn't offered", picker.contains("shown = without(all, onScreen);"));
        assertEquals(Arrays.asList("alpha"), names(StreamPicker.without(Arrays.asList(live("alpha", 1), live("bravo", 2)), java.util.Collections.singleton(LiveState.key(live("bravo", 2))))));
    }

    /** Owner, 2026-12-31: the live sort choices of Home, one setting for both; and how many are live beside each service. */
    @Test
    public void thePickersPillsSortAndCount() throws Exception {
        String picker = Sources.main("StreamPicker"), pills = Sources.method(picker, "    private List<Sheet.Filter> pills() {");
        ScreensTest.inOrder(pills, "Ui.serviceFilter(services, service, this::perService)", "whole = () -> tab != GROUPS && group == null && channel == null;", "() -> whole.getAsBoolean() ? f.label.get() : null, () -> whole.getAsBoolean() && f.active.getAsBoolean()",
                "RowOption order = RowOption.liveSort(store);", "new Sheet.Filter(Icons.SORT,", "if (group == null) order.set.accept(order.values[to]);",
                "else if (store.setGroupSort(group.name, GroupSort.ALL.get(to))) group.sort = GroupSort.ALL.get(to);", "}, null)); // a setting", "return out;");
        assertTrue("the same choices as Home's row", Sources.main("RowOption").contains("out.add(liveSort(s));"));
        assertTrue("those on screen aren't counted", picker.contains("for (Channel c : without(listed(null), onScreen)) n.merge(c.service, 1, Integer::sum);"));
        java.util.Map<Service, Integer> live = new java.util.EnumMap<>(Service.class);
        assertFalse("nobody to put in order", StreamPicker.sortable(live));
        live.put(Service.KICK, 1);
        assertFalse("nor just one", StreamPicker.sortable(live));
        live.put(Service.YOUTUBE, 1);
        assertTrue("two, on two services", StreamPicker.sortable(live));
        assertTrue("then the pill isn't there", pills.contains("() -> channel == null && (tab != GROUPS || group != null) && sortable(perService()) ? "));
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

    /** Owner, 2027-01-01: "the first tab would be following and you can remove the everyone live". Without groups there is nothing to turn to. */
    @Test
    public void followingIsTheFirstTabAndGroupsTheOther() throws Exception {
        String picker = Sources.main("StreamPicker");
        ScreensTest.inOrder(picker, ".tabs(new String[]{\"Following\", \"Groups\"}, this::tabCounts, () -> tab, to -> {", "tab = to;", ".backFirst(this::up)");
        assertTrue("none on a page of its own", Sources.method(picker, "    private int[] tabCounts() {").contains("return group != null || channel != null ? null"));
        assertEquals(0, StreamPicker.FOLLOWING);
        assertTrue("it opens there", picker.contains("private int tab = FOLLOWING;"));
        assertArrayEquals(new int[]{9, 3}, StreamPicker.counts(9, 3));
        assertNull("no groups", StreamPicker.counts(9, 0));
        assertNull("nobody followed", StreamPicker.counts(0, 0));
        ScreensTest.inOrder(Sources.method(Sources.main("Sheet"), "    private void turnTab(int to) {"), "while (counts != null && to >= 0 && to < counts.length && counts[to] < 0) to += dir;", "if (!turns(counts, at, to)) return;", "onTab.accept(to);");
        assertTrue(Sources.method(Sources.main("Sheet"), "    private void syncTabs() {").contains("t.setVisibility(counts[i] < 0 ? GONE : VISIBLE);"));
    }

    /** "show everyone in the groups, even if they're offline so you can drill into them and select a past stream" (owner, 2027-01-01). */
    @Test
    public void aGroupListsEveryoneInIt() throws Exception {
        Channel ann = live("ann", 1), bea = live("bea", 2), off = live("off", 0), annThen = live("ann", 0);
        off.live = annThen.live = false;
        List<Channel> everyone = StreamPicker.everyone(Arrays.asList(ann, bea), Arrays.asList(off, annThen));
        assertEquals("each once, as live", Arrays.asList("ann", "bea", "off"), names(everyone));
        assertSame(ann, everyone.get(0));
        Store.Group music = new Store.Group(), space = new Store.Group(), empty = new Store.Group();
        music.keys.addAll(Arrays.asList(LiveState.key(ann), LiveState.key(off)));
        space.keys.add(LiveState.key(bea));
        List<Store.Group> all = Arrays.asList(space, empty, music);
        java.util.Set<String> none = java.util.Collections.emptySet();
        assertEquals("in the owner's order, without an empty one", Arrays.asList(space, music), StreamPicker.groupsWith(all, everyone, none));
        assertEquals("nobody live in it", Arrays.asList(music), StreamPicker.groupsWith(all, Arrays.asList(off), none));
        assertEquals("nor one whose only channel is on screen already", Arrays.asList(music), StreamPicker.groupsWith(all, everyone, java.util.Collections.singleton(LiveState.key(bea))));
        String row = Sources.method(Sources.main("StreamPicker"), "    private Sheet.Row groupRow(Store.Group g) {");
        ScreensTest.inOrder(row, "without(pickerList(store, everyone(), null, g, last()), onScreen);", "if (c.live) on++;", "on > 0 ? I18n.f(\"%s live\", on) : I18n.channels(in.size())", "group = g;", "sheet.page(g.name, null);");
        assertTrue("what its page lists", Sources.method(Sources.main("StreamPicker"), "    private List<Channel> all(Service only) {").contains("if (group != null) return pickerList(store, everyone(), null, group, last());"));
    }

    /** Following: those not live by when they last were, the ones nothing is known of last; by name where the live ones go by name. */
    @Test
    public void followingListsTheOthersByWhenTheyWereLive() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        try {
            Store store = FakePrefs.store((FakePrefs.App) Provider.app);
            Channel zoe = live("zoe", 0), amy = live("amy", 0), max = live("max", 0), eve = live("eve", 0);
            max.service = Service.KICK;
            java.util.Map<String, Long> last = new java.util.HashMap<>();
            last.put(LiveState.key(zoe), 300L);
            last.put(LiveState.key(max), 200L);
            last.put(LiveState.key(eve), 0L);
            List<Channel> others = Arrays.asList(amy, max, eve, zoe);
            assertEquals(Arrays.asList("zoe", "max", "eve", "amy"), names(StreamPicker.rested(store, others, last, null)));
            assertEquals("one service's", Arrays.asList("max"), names(StreamPicker.rested(store, others, last, Service.KICK)));
            store.setLiveSort("name");
            assertEquals(Arrays.asList("amy", "eve", "max", "zoe"), names(StreamPicker.rested(store, others, last, null)));
        } finally {
            Provider.app = before;
        }
    }

    /** The pop-up said "Sep 3, 2023" of a channel whose group said "Jan 2, 2024": a newer past stream had loaded. */
    @Test
    public void thePopUpAndTheGroupSayTheSameLastTime() {
        Channel ann = live("ann", 0), bea = live("bea", 0), cat = live("cat", 0);
        Video newer = new Video();
        newer.startedAt = 500;
        java.util.Map<String, List<Video>> videos = new java.util.HashMap<>();
        videos.put(LiveState.key(ann), Arrays.asList(newer));
        videos.put(LiveState.key(bea), Arrays.asList(newer));
        java.util.Map<String, Long> known = new java.util.HashMap<>();
        known.put(LiveState.key(ann), 300L);
        java.util.Map<String, Long> last = StreamPicker.lastLive(known, Arrays.asList(ann, bea, cat), videos);
        assertEquals(Long.valueOf(500), last.get(LiveState.key(ann)));
        assertEquals("nothing else known", Long.valueOf(500), last.get(LiveState.key(bea)));
        assertNull(last.get(LiveState.key(cat)));
        known.put(LiveState.key(ann), 900L);
        assertEquals("live since", Long.valueOf(900), StreamPicker.lastLive(known, Arrays.asList(ann), videos).get(LiveState.key(ann)));
    }

    /** "drill down into offline accounts and select past streams to play" (owner, 2027-01-01): a page of them, asking where from when one was started, and Back goes up one page at a time. */
    @Test
    public void someoneNotLiveOpensTheirPastStreams() throws Exception {
        String picker = Sources.main("StreamPicker");
        ScreensTest.inOrder(Sources.method(picker, "    private void fill(List<Sheet.Row> rows) {"), "channel = c;", "sheet.page(c.name, null);", "rows.add(c.live ? Sheet.Row.stream(images, c, ", "Sheet.Row.channel(images, c,", "open));");
        ScreensTest.inOrder(Sources.method(picker, "    private void streams(List<Sheet.Row> rows) {"), "if (onScreen.contains(v.key().toLowerCase(Locale.ROOT))) continue;", "boolean asks = p != null && p.resumable();", "if (!asks) onPick.accept(null, v, 0);", "video = v;", "sheet.page(");
        ScreensTest.inOrder(Sources.method(picker, "    private void whereFrom(List<Sheet.Row> rows) {"), "onPick.accept(null, v, at)", "Ui.resumeRow(a, video, p, start)", "Ui.startOverRow(a, video, start)");
        ScreensTest.inOrder(Sources.method(picker, "    private boolean up() {"), "if (video != null) {", "video = null;", "sheet.page(channel.name, from);", "} else if (channel != null) {", "channel = null;",
                "sheet.page(group != null ? group.name : I18n.t(title), from);", "} else if (group != null) {", "group = null;", "sheet.page(I18n.t(title), from);", "} else return false;");
        ScreensTest.inOrder(Sources.method(Sources.main("MultiView"), "    void pick(boolean add) {"), "if (add) addPane(c, v, startMs);", "else playHere(c, v, startMs, false);");
        Channel off = live("off", 0);
        off.live = false;
        Sheet.Row r = Sheet.Row.channel(null, off, null, "Last live: 3 days ago", () -> {});
        assertTrue("its name and day as they are, an arrow, and the menu stays", r.raw && r.rawValue && r.opens && r.keepOpen && !r.wide);
        assertEquals("going live or off it is the same row to come back to", Sheet.Row.stream(null, live("off", 5), null, () -> {}, false).key, r.key);
        Video v = new Video();
        v.thumb = "t.jpg";
        assertFalse("plays: the menu goes", Sheet.Row.video(null, v, "Title", "Today", () -> {}, false).keepOpen);
        Sheet.Row asks = Sheet.Row.video(null, v, "Title", "Today", () -> {}, true);
        assertTrue(asks.keepOpen && asks.opens && asks.wide);
        assertFalse(asks.sameView(Sheet.Row.video(null, v, "Title", "Today", () -> {}, false)));
    }

    /** "for live streamer, you can select either to watch them live or to select one of their past streams" (owner, 2027-01-01). */
    @Test
    public void someoneLiveOpensToWatchLiveOrAPastStream() throws Exception {
        String streams = Sources.method(Sources.main("StreamPicker"), "    private void streams(List<Sheet.Row> rows) {");
        ScreensTest.inOrder(streams, "for (Channel c : live) if (key.equals(LiveState.key(c))) {", "rows.add(Ui.watchLiveRow(() -> onPick.accept(c, null, 0)).key(\"live\"));", "Sheet.Row.heading(I18n.t(\"Past streams\"))",
                "int before = rows.size();", "if (all == null) {", "for (Video v : all) {", "if (rows.size() == before) rows.add(says(I18n.t(\"No past streams yet.\")");
        Channel on = live("on", 5);
        assertTrue(StreamPicker.hasPage(on));
        on.hasPastStreams = false;
        assertFalse("keeps none: OK plays what's on", StreamPicker.hasPage(on));
        on.hasPastStreams = true;
        on.service = Service.VAUGHN;
        assertFalse("nor does its service", StreamPicker.hasPage(on));
        Sheet.Row page = Sheet.Row.stream(null, on, null, () -> {}, true), plays = Sheet.Row.stream(null, on, null, () -> {}, false);
        assertTrue("an arrow, and the menu stays", page.opens && page.keepOpen);
        assertFalse(plays.opens || plays.keepOpen);
    }

    /** With everyone in one list, "Offline" isn't said of those whose service gave no answer. */
    @Test
    public void aServiceThatGaveNoAnswerIsSaid() throws Exception {
        assertEquals("Last live: Today", StreamPicker.offline("Last live: Today", Service.KICK));
        assertEquals("Couldn't reach Kick.", StreamPicker.offline("", Service.KICK));
        assertEquals("Offline", StreamPicker.offline("", null));
        assertTrue("not while it is still being asked", Sources.main("StreamPicker").contains("!loading && silent.contains(c.service) ? c.service : null"));
    }

    /** It opens on those not live while who's live is checked: they come in above, and a highlight nobody moved stays at the top. */
    @Test
    public void whoIsLiveComesInAtTheTop() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("Sheet"), "    void refreshAtTop() {"), "if (focus > 0 || rows.isEmpty() || hasChipFocus() || finding() || search != null && search.hasFocus()) {", "refresh();", "return;", "Row on = rows.get(0);", "turn(null);", "ok.reset();");
    }

    /** "add a pill for add/change stream pop-up that allows a search", "in front of the services pill" (owner, 2027-01-01): among those you follow, by name. */
    @Test
    public void thePickerSearchesThoseYouFollowByName() throws Exception {
        Channel ann = live("ann", 1);
        ann.name = "Ann's Birds";
        ann.login = "birdcam";
        for (String typed : new String[]{"", "  ", "S BIR", "ANN", " cam "}) assertTrue(typed, ann.named(typed));
        assertFalse(ann.named("bea"));
        String picker = Sources.main("StreamPicker"), pills = Sources.method(picker, "    private List<Sheet.Filter> pills() {");
        ScreensTest.inOrder(pills, "if (!followed.isEmpty()) out.add(Sheet.Filter.find(", "channel == null && (tab != GROUPS || group != null)", "query = text;", "most = ROWS;", "Ui.serviceFilter(");
        ScreensTest.inOrder(Sources.method(picker, "    private List<Channel> listed(Service only) {"), "List<Channel> out = all(only);", "out.removeIf(c -> !c.named(query));");
        ScreensTest.inOrder(Sources.method(picker, "    private void fill(List<Sheet.Row> rows) {"), "if (shown.isEmpty() && !query.isEmpty()) rows.add(says(I18n.t(\"No channels found\")", "pickerNone(");
        ScreensTest.inOrder(Sources.method(picker, "    private void anotherList() {"), "query = \"\";", "sheet.forgetSearch();");
        assertEquals("another tab, a group opened, and one left", 3, Sources.count(picker, " anotherList();"));
    }

    /** The highlight was on someone far down the list: their past streams, once loaded, came with the one that far down highlighted. */
    @Test
    public void aListThatLoadsStartsAtItsTop() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("Sheet"), "    private void refill(int focusIndex, java.util.function.ToIntFunction<List<Row>> place, boolean allowDismiss, boolean moveFocus) {"), "if (rows.isEmpty()) {", "focus = 0;", "return;", "int idx = ");
    }

    /** Hundreds may be followed: the rows come a part at a time, as the highlight nears the end. */
    @Test
    public void aLongListComesInParts() throws Exception {
        String picker = Sources.main("StreamPicker");
        ScreensTest.inOrder(picker, ".more(() -> {", "if (!more) return;", "most += ROWS;", "sheet.refresh();");
        ScreensTest.inOrder(Sources.method(picker, "    private void fill(List<Sheet.Row> rows) {"), "more = false;", "more = shown.size() > most;", "more ? shown.subList(0, most) : shown");
        assertTrue(Sources.method(Sources.main("Sheet"), "    private void setFocus(int i) {").contains("if (more != null && i >= rows.size() - NEARS) scroll.post(more);"));
    }

    /** A group's row, and Back in a menu. */
    @Test
    public void aGroupsRowOpensItsPage() throws Exception {
        Sheet.Row r = Sheet.Row.group(null, "Music", "4 live", new String[][]{{"Ann", "a.jpg"}}, () -> {});
        assertEquals("📁  Music", r.title);
        assertEquals(I18n.f("%s live", 4), r.value);
        assertTrue("its name isn't translated, it has an arrow, and the menu stays", r.raw && r.opens && r.keepOpen);
        assertEquals("Back finds it again", "group:Music", r.key);
        assertTrue(r.sameView(Sheet.Row.group(null, "Music", "4 live", new String[][]{{"Ann", "a.jpg"}}, () -> {})));
        assertFalse("someone else in it", r.sameView(Sheet.Row.group(null, "Music", "4 live", new String[][]{{"Bea", "b.jpg"}}, () -> {})));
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

    /** Another service or order is another list: it began with as many rows as had been scrolled through before. And the tab is settled before its pills are. */
    @Test
    public void anotherServiceOrOrderStartsWithTheFirstRows() throws Exception {
        String picker = Sources.main("StreamPicker");
        ScreensTest.inOrder(Sources.method(picker, "    private void fill(List<Sheet.Row> rows) {"), "String by = only + \" \" + (group == null ? store.liveSort() : group.sort);", "if (!by.equals(listedBy)) most = ROWS;", "listedBy = by;", "more = shown.size() > most;");
        ScreensTest.inOrder(Sources.method(picker, "    private void check() {"), "live = fresh;", "if (tab == GROUPS && groupsWith(saved, everyone(), onScreen).isEmpty()) tab = FOLLOWING;", "sheet.refreshAtTop();");
    }

    /** "OK asks again" showed the same failure for a minute without asking. */
    @Test
    public void askingAgainAsksTheService() throws Exception {
        String picker = Sources.main("StreamPicker");
        ScreensTest.inOrder(Sources.method(picker, "    private void streams(List<Sheet.Row> rows) {"), "rows.add(says(failed, () -> {", "askAgain(key);");
        ScreensTest.inOrder(Sources.method(picker, "    private boolean up() {"), "if (past.get(from) == null && !\"\".equals(waits.get(from))) askAgain(from);", "channel = null;");
        ScreensTest.inOrder(Sources.method(picker, "    private void askAgain(String key) {"), "PastStreams.again(channel);", "waits.remove(key);");
        assertTrue("a group's page has no services to choose", picker.contains("whole = () -> tab != GROUPS && group == null && channel == null;"));
    }
}

package app.rewind;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class GroupSortTest {
    @Test public void holdOkOffersMoveOnlyForCustomGroupsWithMovableMembers() {
        for (String sort : GroupSort.ALL) {
            if (!"own".equals(sort)) assertNull(sort, GroupActivity.moveRow(sort, 3, null));
        }
        assertNull(GroupActivity.moveRow("own", 1, null));
        assertNull(GroupActivity.moveRow("own", 0, null));
        int[] edits = {0};
        Sheet.Row row = GroupActivity.moveRow("own", 2, () -> edits[0]++);
        assertEquals("↕  Move up or down", row.title);
        assertEquals(0, edits[0]);
        row.action.run();
        assertEquals(1, edits[0]);
    }

    @Test public void existingManualSortUsesCustomLabel() {
        assertEquals("Custom", GroupSort.label("own"));
    }

    @Test public void sortSurvivesReloadOnlyForChosenGroupAndNoOpsNeverWrite() {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        store.addGroup("Music");
        store.addGroup("Chess");
        assertTrue(store.setGroupSort("music", "az"));
        FakePrefs file = app.file("follows");
        int writes = file.writes;
        assertFalse(store.setGroupSort("Music", "az"));
        assertFalse(store.setGroupSort("Music", "unknown"));
        assertFalse(store.setGroupSort("Missing", "often"));
        assertEquals(writes, file.writes);
        List<Store.Group> groups = new Store(app).groups();
        assertEquals("az", groups.get(0).sort);
        assertEquals("default", groups.get(1).sort);
        assertTrue(store.setGroupSort("Music", "default"));
        assertFalse(file.getString("groups", "").contains("sort"));
    }

    @Test public void changingChannelsStartsAnotherVisitWithinOneSession() {
        android.content.Context before = Provider.app;
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        try {
            Stats.WatchClock clock = new Stats.WatchClock(new Stats.Session());
            Channel a = channel("a"), b = channel("b");
            for (Channel c : Arrays.asList(a, a, b, a)) clock.credit(Stats.Item.of(c, "live"), 5000);
            Stats.flush();
            assertEquals(2, Stats.timesWatched(a));
            assertEquals(1, Stats.timesWatched(b));
            assertEquals(15000, Stats.channel(a));
            assertEquals(1, app.file("stats").getInt("sessions", 0));
        } finally {
            Stats.clearPending();
            Provider.app = before;
        }
    }

    /** Four streams side by side, each watched in turn, are one sitting: they used to count as four sessions. */
    @Test public void streamsSideBySideAreOneSession() {
        android.content.Context before = Provider.app;
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        try {
            Stats.Session player = new Stats.Session();
            Stats.WatchClock left = new Stats.WatchClock(player), right = new Stats.WatchClock(player);
            left.credit(Stats.Item.of(channel("a"), "multi"), 5000);
            right.credit(Stats.Item.of(channel("b"), "multi"), 5000);
            left.credit(Stats.Item.of(channel("a"), "multi"), 5000);
            Stats.flush();
            assertEquals(1, app.file("stats").getInt("sessions", 0));
            assertEquals(1, Stats.timesWatched(channel("a")));
            assertEquals(1, Stats.timesWatched(channel("b")));
            new Stats.WatchClock(new Stats.Session()).credit(Stats.Item.of(channel("a"), "live"), 5000); // the player opened again
            Stats.flush();
            assertEquals(2, app.file("stats").getInt("sessions", 0));
        } finally {
            Stats.clearPending();
            Provider.app = before;
        }
    }

    private Channel channel(String name) {
        Channel c = new Channel();
        c.id = c.name = name;
        return c;
    }

    @Test public void visitsBreakTiesByDurationThenNameAndDurationIgnoresVisits() {
        android.content.Context before = Provider.app;
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        try {
            Channel a = channel("alpha"), b = channel("Bravo"), c = channel("Charlie"), d = channel("Delta");
            app.file("stats").edit().putLong("visits:KICK:Delta", 3).putLong("visits:KICK:Bravo", 3)
                    .putLong("ch:KICK:Delta", 120000).putLong("ch:KICK:Bravo", 30000)
                    .putLong("ch:KICK:alpha", 150000).putLong("ch:KICK:Charlie", 150000).apply();
            List<Channel> list = Arrays.asList(c, d, b, a);
            GroupSort.sort(list, "own", java.util.Collections.emptyMap(), java.util.Collections.emptyMap());
            assertEquals(Arrays.asList(c, d, b, a), list);
            GroupSort.sort(list, "often", java.util.Collections.emptyMap(), java.util.Collections.emptyMap());
            assertEquals(Arrays.asList(d, b, a, c), list);
            GroupSort.sort(list, "longest", java.util.Collections.emptyMap(), java.util.Collections.emptyMap());
            assertEquals(Arrays.asList(a, c, d, b), list);
            GroupSort.sort(list, "az", java.util.Collections.emptyMap(), java.util.Collections.emptyMap());
            assertEquals(Arrays.asList(a, b, c, d), list);
        } finally {
            Provider.app = before;
        }
    }

    @Test public void defaultPutsOneLiveChannelFirstAndOrdersOfflineChannelsByLatestRecording() {
        Store store = FakePrefs.store(new FakePrefs.App());
        Channel older = channel("A"), newer = channel("B"), live = channel("C"), unknown = channel("D");
        live.live = true;
        List<Channel> members = new java.util.ArrayList<>(Arrays.asList(unknown, older, newer, live));
        java.util.Map<String, List<Video>> cache = new java.util.HashMap<>();
        GroupSort.order(store, members, "default", cache, java.util.Collections.emptyMap());
        assertEquals(Arrays.asList(live, unknown, older, newer), members);
        Video first = new Video(), last = new Video();
        first.startedAt = 100;
        last.startedAt = 200;
        cache.put(LiveState.key(older), Arrays.asList(first));
        cache.put(LiveState.key(newer), Arrays.asList(last));
        GroupSort.order(store, members, "default", cache, java.util.Collections.emptyMap());
        assertEquals(Arrays.asList(live, newer, older, unknown), members);
        live.live = false;
        GroupSort.order(store, members, "default", cache, java.util.Collections.emptyMap());
        assertEquals(Arrays.asList(newer, older, live, unknown), members);
    }

    @Test public void defaultOrdersSeveralLiveChannelsByTheChosenLiveSort() {
        Store store = FakePrefs.store(new FakePrefs.App());
        Channel zed = channel("Zed"), amy = channel("amy"), max = channel("Max"), off = channel("Off");
        zed.live = amy.live = max.live = true;
        zed.viewers = 300; amy.viewers = 100; max.viewers = 200;
        zed.liveStartedAt = 10; amy.liveStartedAt = 20; max.liveStartedAt = 30;
        List<Channel> members = new java.util.ArrayList<>(Arrays.asList(off, amy, max, zed));
        java.util.Map<String, List<Video>> none = new java.util.HashMap<>();
        GroupSort.order(store, members, "default", none, java.util.Collections.emptyMap()); // viewers unless set
        assertEquals(Arrays.asList(zed, max, amy, off), members);
        store.setLiveSort("newest");
        GroupSort.order(store, members, "default", none, java.util.Collections.emptyMap());
        assertEquals(Arrays.asList(max, amy, zed, off), members);
        store.setLiveSort("name"); // ignoring case
        GroupSort.order(store, members, "default", none, java.util.Collections.emptyMap());
        assertEquals(Arrays.asList(amy, max, zed, off), members);
        List<Channel> liveOnly = new java.util.ArrayList<>(Arrays.asList(zed, max, amy));
        store.setLiveSort("newest");
        GroupSort.sortLive(store, liveOnly);
        assertEquals(Arrays.asList(max, amy, zed), liveOnly);
    }

    @Test public void liveSortsUseBroadcastTimesAndPutUnknownStartsAfterKnownOnes() {
        Channel old = channel("old"), fresh = channel("new"), unknown = channel("absent");
        Channel off = channel("offline"), past = channel("previous");
        old.live = fresh.live = unknown.live = true;
        old.liveStartedAt = 100;
        fresh.liveStartedAt = 200;
        old.viewers = 20;
        unknown.viewers = 50;
        Video v = new Video();
        v.startedAt = 300;
        java.util.Map<String,List<Video>> videos = java.util.Collections.singletonMap(
                LiveState.key(past), java.util.Collections.singletonList(v));
        List<Channel> list = Arrays.asList(off, old, unknown, fresh, past);
        GroupSort.sort(list, "recent", videos, java.util.Collections.emptyMap());
        assertEquals(Arrays.asList(fresh, old, unknown, past, off), list);
        GroupSort.sort(list, "duration", videos, java.util.Collections.emptyMap());
        assertEquals(Arrays.asList(old, fresh, unknown, off, past), list);
        GroupSort.sort(list, "viewers", videos, java.util.Collections.emptyMap());
        assertEquals(Arrays.asList(unknown, old, fresh, off, past), list);
    }

    @Test public void onlyMissingBroadcastTimesNeedAWatchPage() {
        Channel c = channel("piano");
        c.service = Service.YOUTUBE;
        c.liveVideoId = "broadcast";
        assertFalse(GroupSort.needsStart(c, "duration"));
        c.live = true;
        assertTrue(GroupSort.needsStart(c, "duration"));
        assertTrue(GroupSort.needsStart(c, "recent"));
        assertFalse(GroupSort.needsStart(c, "viewers"));
        c.liveStartedAt = 100;
        assertFalse(GroupSort.needsStart(c, "recent"));
    }

    /**
     * Owner, 2026-12-24: "the sorting doesn't work properly when you have a category in a group", "double check all the
     * sorting for the groups", "figure out a way to incorporate categories in groups into sorting". A group's
     * categories are rows among its channels, sorted with them: live while someone is live in one, watched by everyone
     * watching them, called by its name.
     */
    @Test public void aGroupsCategoriesAreSortedWithItsChannels() throws Exception {
        Store store = FakePrefs.store(new FakePrefs.App());
        Channel bravo = channel("Bravo"), alpha = channel("alpha"), delta = channel("Delta");
        bravo.live = alpha.live = true;
        bravo.viewers = 500;
        alpha.viewers = 20;
        List<Channel> channels = Arrays.asList(delta, alpha, bravo);
        String chess = Category.ref(Service.KICK, "Chess"), music = Category.ref(Service.TWITCH, "music"), slots = Category.ref(Service.KICK, "Slots");
        java.util.Map<String, CategoryLive.Counts> counts = new java.util.HashMap<>();
        counts.put(chess, new CategoryLive.Counts(3, 100, false));
        counts.put(music, new CategoryLive.Counts(0, 0, false)); // slots: not counted yet
        List<String> refs = Arrays.asList(slots, music, chess);
        java.util.Map<String, List<Video>> none = new java.util.HashMap<>();
        java.util.function.Function<String, List<String>> names = sort -> {
            List<String> out = new java.util.ArrayList<>();
            for (Channel c : GroupSort.withCategories(store, channels, refs, sort, none, java.util.Collections.emptyMap(), counts::get)) out.add(c.name);
            return out;
        };
        assertEquals("live first, the most watched before the less, then the rest as they were",
                Arrays.asList("Bravo", "Chess", "alpha", "Delta", "Slots", "music"), names.apply(GroupSort.DEFAULT));
        assertEquals("Most viewers: the same among the live, the others by name",
                Arrays.asList("Bravo", "Chess", "alpha", "Delta", "music", "Slots"), names.apply(GroupSort.VIEWERS));
        assertEquals(Arrays.asList("alpha", "Bravo", "Chess", "Delta", "music", "Slots"), names.apply(GroupSort.A_TO_Z));
        assertEquals("Custom is the channels' own order: the categories after them, as they were added",
                Arrays.asList("Delta", "alpha", "Bravo", "Slots", "music", "Chess"), names.apply(GroupSort.OWN));
        store.setLiveSort("name");
        assertEquals("Home's own live order", Arrays.asList("alpha", "Bravo", "Chess", "Delta", "Slots", "music"), names.apply(GroupSort.DEFAULT));
        // A category's row: told apart from a channel's, on its own service, live only while someone is live in it.
        Channel face = GroupSort.face(chess, counts.get(chess));
        assertEquals(chess, GroupSort.category(face));
        assertNull(GroupSort.category(bravo));
        assertEquals(Service.KICK, face.service);
        assertTrue(face.live);
        assertEquals(100, face.viewers);
        assertFalse(GroupSort.face(music, counts.get(music)).live);
        assertFalse("not counted yet", GroupSort.face(slots, null).live);
        assertNotEquals("its own row, never a channel's", LiveState.key(face), LiveState.key(GroupSort.face(music, null)));
        List<Channel> rows = GroupSort.withCategories(store, channels, refs, GroupSort.A_TO_Z, none, java.util.Collections.emptyMap(), counts::get);
        assertEquals("what's played, moved and counted", Arrays.asList(alpha, bravo, delta), GroupSort.channels(rows));
        assertSame("a group without categories: its channels as they are", channels, GroupSort.withCategories(store, channels, java.util.Collections.emptyList(), GroupSort.A_TO_Z, none, java.util.Collections.emptyMap(), counts::get));
        assertEquals("the group's own list isn't touched", Arrays.asList(delta, alpha, bravo), channels);
        // One piece orders them wherever a group is listed: Home's row and the Groups screen.
        for (String screen : Arrays.asList("MainActivity", "GroupActivity"))
            assertEquals(screen, 1, Sources.count(Sources.main(screen), "GroupSort.withCategories(store, "));
    }

    /** A to Z: a channel followed without a name (only its address is known) goes by its address, not before everyone. */
    @Test public void aToZGoesByTheAddressWhereThereIsNoName() {
        Channel named = new Channel(), unnamed = new Channel(), last = new Channel();
        named.name = "Bravo";
        named.login = "bravo";
        unnamed.name = "";
        unnamed.login = "delta";
        last.name = "echo";
        last.login = "echo";
        List<Channel> members = new java.util.ArrayList<>(Arrays.asList(last, unnamed, named));
        GroupSort.sort(members, GroupSort.A_TO_Z, new java.util.HashMap<>(), java.util.Collections.emptyMap());
        assertEquals(Arrays.asList(named, unnamed, last), members);
        assertTrue(GroupSort.byName(unnamed, last) < 0 && GroupSort.byName(last, unnamed) > 0 && GroupSort.byName(named, named) == 0);
    }

    private Channel youTube(String name, String stream, long started) {
        Channel c = channel(name);
        c.service = Service.YOUTUBE;
        c.live = true;
        c.liveVideoId = stream;
        c.liveStartedAt = started;
        return c;
    }

    /** YouTube's lists don't say when a stream started: under "Most recently started" one just begun came after streams hours old. */
    @Test public void mostRecentlyStartedAsksForTheStartsYouTubeLeavesOut() {
        Store store = FakePrefs.store(new FakePrefs.App());
        Channel old = youTube("old", "u4-old", 100), begun = youTube("begun", "u4-begun", 0);
        List<Channel> live = new java.util.ArrayList<>(Arrays.asList(old, begun));
        java.util.Set<Channel> requested = new java.util.HashSet<>();
        List<Channel> none = java.util.Collections.emptyList();
        assertEquals("by viewers: nothing to ask", none, GroupSort.missingStarts(store, live, GroupSort.DEFAULT, requested));
        store.setLiveSort("newest");
        assertEquals("one alone needs no order", none, GroupSort.missingStarts(store, Arrays.asList(begun), GroupSort.DEFAULT, requested));
        assertEquals(none, GroupSort.missingStarts(store, live, GroupSort.A_TO_Z, requested));
        assertEquals("only the one without a start", Arrays.asList(begun), GroupSort.missingStarts(store, live, GroupSort.DEFAULT, requested));
        assertEquals("asked for once", none, GroupSort.missingStarts(store, live, GroupSort.DEFAULT, requested));
        GroupSort.startFound("u4-begun", 200);
        Channel next = youTube("begun", "u4-begun", 0); // the next check's: again without it
        live = new java.util.ArrayList<>(Arrays.asList(old, next));
        assertEquals("known: not asked for again", none, GroupSort.missingStarts(store, live, GroupSort.DEFAULT, requested));
        assertEquals(200, next.liveStartedAt);
        GroupSort.sortLive(store, live);
        assertEquals(Arrays.asList(next, old), live);
    }

    /** Home's Live now and every list of a group look starts up the same way, before they sort. */
    @Test public void startsAreLookedUpBeforeSorting() throws Exception {
        String home = Sources.main("MainActivity");
        ScreensTest.inOrder(Sources.method(home, "    private void fillFollowing(boolean liveOnly)"), "GroupSort.missingStarts(store, live, GroupSort.DEFAULT, requestedStarts)", "GroupSort.sortLive(store, live);");
        ScreensTest.inOrder(Sources.method(home, "    private void fillGroups("), "GroupSort.missingStarts(store, members, g.sort, requestedStarts)", "GroupSort.order(store, members,");
        assertTrue(Sources.main("GroupActivity").contains("GroupSort.missingStarts(store, list, group.sort, requestedStarts)"));
    }

    /** Renaming a group on the Groups screen went to the first group: the screen looked for the one it shows by its old name. */
    @Test public void aRenamedGroupIsStillTheOneShown() throws Exception {
        Store store = FakePrefs.store(new FakePrefs.App());
        store.addGroup("Music");
        store.addGroup("Chess");
        Store.Group shown = store.group("Chess"), edited = store.group("Chess");
        assertFalse("the name is taken", Ui.renameGroup(store, "Music", edited, shown));
        assertEquals("Chess", shown.name);
        assertTrue(Ui.renameGroup(store, "Openings", edited, shown));
        assertEquals("Openings", shown.name);
        assertEquals("Openings", edited.name);
        assertNotNull(store.group(shown.name));
        assertNull(store.group("Chess"));
        assertTrue(Sources.method(Sources.main("Ui"), "    static void editGroup(").contains("renameGroup(store, trimmed, g, selected)"));
        ScreensTest.inOrder(Sources.method(Sources.main("GroupActivity"), "    private void actions("), "group.name = g.name;", "getIntent().putExtra(EXTRA_NAME, g.name);", "select(true);");
    }

    /** The order is that of the dates the rows show: a channel without past streams seen live yesterday came last, under ones from weeks ago. */
    @Test public void theOrderGoesByTheDatesShown() {
        long now = System.currentTimeMillis(), day = 86_400_000L;
        Channel seen = new Channel(), old = new Channel(), rough = new Channel();
        Channel[] all = {old, rough, seen};
        String[] names = {"old", "rough", "seen"};
        java.util.Map<String, List<Video>> videos = new java.util.HashMap<>();
        for (int i = 0; i < 3; i++) {
            all[i].service = Service.YOUTUBE;
            all[i].id = all[i].name = names[i];
            if (all[i] == seen) continue;
            Video v = new Video();
            v.service = Service.YOUTUBE;
            v.startedAt = now - 10 * day;
            videos.put(LiveState.key(all[i]), Arrays.asList(v));
        }
        videos.get(LiveState.key(rough)).get(0).roughBy = 5 * day;
        java.util.Map<String, Long> known = new java.util.HashMap<>();
        known.put(LiveState.key(seen), now - day);
        known.put(LiveState.key(rough), now - 12 * day); // known exactly: "about 10 days ago" is that stream
        for (String sort : new String[]{GroupSort.RECENT, GroupSort.DEFAULT}) {
            List<Channel> list = new java.util.ArrayList<>(Arrays.asList(all));
            GroupSort.order(new Store(new FakePrefs.App()), list, sort, videos, known);
            assertEquals(sort, Arrays.asList(seen, old, rough), list);
        }
    }

    /** A check that found it live says only the day, as its end: two streams of one day stood by name, whichever ended last. */
    @Test public void oneDaysStreamsGoByWhenTheyEnded() throws Exception {
        long noon = J.utc("2026-12-29T18:00:00Z");
        java.util.TimeZone was = java.util.TimeZone.getDefault();
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Chicago"));
            Channel first = new Channel(), last = new Channel();
            java.util.Map<String, List<Video>> videos = new java.util.HashMap<>();
            java.util.Map<String, Long> known = new java.util.HashMap<>();
            for (Channel c : new Channel[]{first, last}) {
                c.service = Service.TWITCH;
                c.id = c.name = c == first ? "a" : "b";
                Video v = new Video();
                v.service = Service.TWITCH;
                v.startedAt = c == first ? noon : noon + 3 * 3_600_000;
                v.durationMs = 3_600_000;
                videos.put(LiveState.key(c), Arrays.asList(v));
                known.put(LiveState.key(c), LiveState.endOf(LiveState.day(noon)));
            }
            List<Channel> list = new java.util.ArrayList<>(Arrays.asList(first, last));
            GroupSort.sort(list, GroupSort.RECENT, videos, known);
            assertEquals("the one that ended last", Arrays.asList(last, first), list);
            Video v = videos.get(LiveState.key(first)).get(0);
            assertEquals("seen the day after: that is later", known.get(LiveState.key(first)) + 86_400_000L, (long) GroupActivity.lastAt(v, known.get(LiveState.key(first)) + 86_400_000L));
        } finally {
            java.util.TimeZone.setDefault(was);
        }
        ScreensTest.inOrder(Sources.main("GroupActivity"), "LastLive.ask(store, false, () -> {", "lastLive = LastLive.known(store);", "|| GroupSort.RECENT.equals(group.sort)) select(false);", "rebindShown();");
    }
}

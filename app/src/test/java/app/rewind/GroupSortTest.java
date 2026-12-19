package app.rewind;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class GroupSortTest {
    @Test public void holdOkOffersMoveOnlyForCustomGroupsWithMovableMembers() {
        for (String sort : GroupSort.ALL) {
            if (!"own".equals(sort)) assertNull(sort, GroupsActivity.moveRow(sort, 3, null));
        }
        assertNull(GroupsActivity.moveRow("own", 1, null));
        assertNull(GroupsActivity.moveRow("own", 0, null));
        int[] edits = {0};
        Sheet.Row row = GroupsActivity.moveRow("own", 2, () -> edits[0]++);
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
            GroupSort.sort(list, "own", java.util.Collections.emptyMap());
            assertEquals(Arrays.asList(c, d, b, a), list);
            GroupSort.sort(list, "often", java.util.Collections.emptyMap());
            assertEquals(Arrays.asList(d, b, a, c), list);
            GroupSort.sort(list, "longest", java.util.Collections.emptyMap());
            assertEquals(Arrays.asList(a, c, d, b), list);
            GroupSort.sort(list, "az", java.util.Collections.emptyMap());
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
        GroupSort.order(store, members, "default", cache);
        assertEquals(Arrays.asList(live, unknown, older, newer), members);
        Video first = new Video(), last = new Video();
        first.startedAt = 100;
        last.startedAt = 200;
        cache.put(LiveState.key(older), Arrays.asList(first));
        cache.put(LiveState.key(newer), Arrays.asList(last));
        GroupSort.order(store, members, "default", cache);
        assertEquals(Arrays.asList(live, newer, older, unknown), members);
        live.live = false;
        GroupSort.order(store, members, "default", cache);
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
        GroupSort.order(store, members, "default", none); // viewers unless set
        assertEquals(Arrays.asList(zed, max, amy, off), members);
        store.setLiveSort("newest");
        GroupSort.order(store, members, "default", none);
        assertEquals(Arrays.asList(max, amy, zed, off), members);
        store.setLiveSort("name"); // ignoring case
        GroupSort.order(store, members, "default", none);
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
        GroupSort.sort(list, "recent", videos);
        assertEquals(Arrays.asList(fresh, old, unknown, past, off), list);
        GroupSort.sort(list, "duration", videos);
        assertEquals(Arrays.asList(old, fresh, unknown, off, past), list);
        GroupSort.sort(list, "viewers", videos);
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
}

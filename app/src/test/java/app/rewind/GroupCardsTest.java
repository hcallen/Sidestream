package app.rewind;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class GroupCardsTest {
    @Test public void downFromGroupControlsGoesToListBeforeAndroidFocusSearch() throws Exception {
        String keys = Sources.method(Sources.main("GroupsActivity"), "public boolean dispatchKeyEvent(");
        int route = keys.indexOf("KeyEvent.KEYCODE_DPAD_DOWN && bar.hasFocus()");
        assertTrue(route > keys.indexOf("side.secondaryKey(event)"));
        int target = keys.indexOf("list.requestFocus(View.FOCUS_DOWN)", route);
        assertTrue(target > route);
        int consumed = keys.indexOf("return true;", target);
        assertTrue(consumed > target && consumed < keys.indexOf("rowKeys.key(this, event)"));
    }

    @Test public void asyncRefreshRetainsFocusedFilterWithoutStealingGridFocus() {
        List<String> five = Arrays.asList("Relax", "All services", "Add stream", "Sort", "Edit");
        assertEquals(1, GroupsActivity.barFocusAfterRebuild(false, 1, null, five));
        assertEquals(-1, GroupsActivity.barFocusAfterRebuild(false, -1, null, five));
        assertEquals(0, GroupsActivity.barFocusAfterRebuild(true, -1, null, five));
        assertEquals(2, GroupsActivity.barFocusAfterRebuild(false, 3, null, Arrays.asList("Relax", "Sort", "Edit")));
    }

    @Test public void refreshKeepsFocusOnTheSamePillWhenOneAppearsBeforeIt() {
        // Random was 4th; Multi-view appears before it once enough channels are live.
        List<String> after = Arrays.asList("Relax", "Add stream", "Multi-view", "Random", "Sort", "Edit");
        assertEquals(3, GroupsActivity.barFocusAfterRebuild(false, 2, "Random", after));
        // A pill that's gone: the nearest slot.
        assertEquals(2, GroupsActivity.barFocusAfterRebuild(false, 2, "Gone", after));
    }

    @Test public void reSortKeepsHighlightOnTheSameChannel() {
        Channel a = new Channel(), b = new Channel(), c = new Channel(), copyOfB = new Channel();
        a.id = "a"; b.id = "b"; c.id = "c"; copyOfB.id = "b";
        assertEquals(0, GroupsActivity.movedTo(b, Arrays.asList(copyOfB, a, c)));
        assertEquals(2, GroupsActivity.movedTo(a, Arrays.asList(c, b, a)));
        assertEquals(-1, GroupsActivity.movedTo(a, Arrays.asList(b, c)));
        assertEquals(-1, GroupsActivity.movedTo(null, Arrays.asList(b, c)));
    }

    @Test public void groupsScreenUsesTheHighlightAndPillHelpers() throws Exception {
        String src = Sources.main("GroupsActivity");
        assertTrue(src.contains("int moved = movedTo(highlighted, channels);"));
        assertTrue(src.contains("else if (moved >= 0 && moved != pos) page.selectInPlace(moved, 0);"));
        assertTrue(src.contains("barFocusAfterRebuild(focus, index, focusedName, names)"));
    }

    @Test public void completedGroupLoadOnlyRequestsNewOrExpiredMembersAndForgetsRemovedOnes() {
        Channel a = new Channel(), b = new Channel(), c = new Channel();
        a.id = "a"; b.id = "b"; c.id = "c";
        Map<String, Long> retry = new HashMap<>();
        Map<String, List<Video>> cache = new HashMap<>();
        List<Video> videos = Collections.singletonList(new Video());
        MainActivity.cacheGroup(cache, retry, LiveState.key(a), videos, 100);
        MainActivity.cacheGroup(cache, retry, LiveState.key(b), videos, 100);
        MainActivity.retainChannels(cache, retry, Arrays.asList(LiveState.key(a), LiveState.key(c)));
        assertEquals(Collections.singleton(LiveState.key(a)), cache.keySet());
        assertSame(videos, cache.get(LiveState.key(a)));
        assertFalse(retry.containsKey(LiveState.key(b)));
        List<Channel> members = Arrays.asList(a, c, c);
        assertEquals(Collections.singletonList(c), MainActivity.dueGroupMembers(members, retry, 101));
        MainActivity.cacheGroup(cache, retry, LiveState.key(c), null, 102);
        assertTrue(MainActivity.dueGroupMembers(members, retry, 103).isEmpty());
        assertEquals(Collections.singletonList(c), MainActivity.dueGroupMembers(members, retry, 61000));
    }

    @Test public void listOnlyRebindsForChangedOrderOrMembership() {
        Channel first = new Channel(), second = new Channel();
        first.id = "a";
        second.id = "b";
        List<Channel> shown = new ArrayList<>(Arrays.asList(first, second));
        assertEquals(GroupsActivity.SAME, GroupsActivity.updateChannels(shown, Arrays.asList(first, second)));
        assertEquals(GroupsActivity.CHANGED, GroupsActivity.updateChannels(shown, Arrays.asList(second, first)));
        assertSame(second, shown.get(0));
        // The list read again (coming back, a check of who's live): the same channels in the same places are other
        // objects. The rows are told, each drawing only what it shows differently; the list isn't laid out again.
        Channel secondAgain = new Channel(), firstAgain = new Channel();
        secondAgain.id = "b";
        firstAgain.id = "a";
        firstAgain.live = true;
        assertEquals(GroupsActivity.REBIND, GroupsActivity.updateChannels(shown, Arrays.asList(secondAgain, firstAgain)));
        assertSame("the new reading is what the rows show", firstAgain, shown.get(1));
        assertEquals("one more", GroupsActivity.CHANGED, GroupsActivity.updateChannels(shown, Arrays.asList(secondAgain, firstAgain, new Channel())));
        assertEquals(GroupsActivity.CHANGED, GroupsActivity.updateChannels(shown, Collections.emptyList()));
        assertTrue(shown.isEmpty());
        // A category's row is made anew at each reading: saying the same, it's the same row, and nothing is told.
        String chess = Category.ref(Service.KICK, "Chess");
        shown.add(GroupSort.face(chess, new CategoryLive.Counts(3, 100, false)));
        assertEquals(GroupsActivity.SAME, GroupsActivity.updateChannels(shown, Arrays.asList(GroupSort.face(chess, new CategoryLive.Counts(3, 100, false)))));
        assertEquals("more watching", GroupsActivity.REBIND, GroupsActivity.updateChannels(shown, Arrays.asList(GroupSort.face(chess, new CategoryLive.Counts(3, 250, false)))));
        assertEquals(250, shown.get(0).viewers);
        assertEquals("nobody live in it any more", GroupsActivity.REBIND, GroupsActivity.updateChannels(shown, Arrays.asList(GroupSort.face(chess, new CategoryLive.Counts(0, 0, false)))));
    }

    /**
     * Owner, 2026-12-24: "I would think that categories that have active live streamers would show up before past
     * streams when sorting by live first". A group's category is one tile in its row: among the live ones while
     * someone is live in it, after the past streams when nobody is; it has no past streams and none are waited for.
     */
    @Test public void aCategoryWithSomeoneLiveComesBeforePastStreams() {
        Channel on = new Channel(), off = new Channel();
        on.id = "on";
        on.live = true;
        on.viewers = 50;
        off.id = "off";
        Video past = new Video();
        past.startedAt = 100;
        Map<String, List<Video>> cache = new HashMap<>();
        cache.put(LiveState.key(on), Collections.emptyList());
        cache.put(LiveState.key(off), Collections.singletonList(past));
        Channel busy = GroupSort.face(Category.ref(Service.KICK, "Chess"), new CategoryLive.Counts(3, 900, false));
        Channel quiet = GroupSort.face(Category.ref(Service.TWITCH, "Music"), new CategoryLive.Counts(0, 0, false));
        List<GroupCard> cards = GroupCard.row(Arrays.asList(on, off, quiet, busy), cache, "default", 0, 0);
        assertEquals(4, cards.size());
        assertSame(on, cards.get(0).channel);
        assertSame("live: before the past stream", busy, cards.get(1).channel);
        assertSame(past, cards.get(2).video);
        assertSame("nobody live in it: after them", quiet, cards.get(3).channel);
        assertNull(cards.get(1).video);
        // The row's most tiles is about channels' tiles: a category's own tile is always in its group's row.
        cards = GroupCard.row(Arrays.asList(on, off, quiet, busy), cache, "default", 1, 0);
        assertEquals(3, cards.size());
        assertSame(on, cards.get(0).channel);
        assertSame(busy, cards.get(1).channel);
        assertSame(quiet, cards.get(2).channel);
        // In a Custom order the categories come last: still there once the channels' tiles have filled the row.
        cards = GroupCard.row(Arrays.asList(on, off, quiet, busy), cache, "own", 1, 0);
        assertEquals(3, cards.size());
        assertSame(on, cards.get(0).channel);
        assertSame(quiet, cards.get(1).channel);
        assertSame(busy, cards.get(2).channel);
        assertEquals("without a limit: everything", 4, GroupCard.row(Arrays.asList(on, off, quiet, busy), cache, "own", 0, 0).size());
        // Only categories, one not counted yet: their tiles, with nothing waited for.
        Channel unknown = GroupSort.face(Category.ref(Service.KICK, "Art"), null);
        cards = GroupCard.row(Arrays.asList(unknown, busy), new HashMap<>(), "default", 0, 0);
        assertEquals(2, cards.size());
        assertSame(busy, cards.get(0).channel);
        assertSame(unknown, cards.get(1).channel);
        // A live order ("Most viewers"): live ones first there too.
        cards = GroupCard.row(Arrays.asList(off, quiet, busy), cache, "viewers", 0, 0);
        assertSame(busy, cards.get(0).channel);
    }

    @Test public void orderedChannelsKeepTheirStreamsTogetherWithinBothLimits() {
        Channel a = new Channel(), b = new Channel(), c = new Channel();
        a.id = "a";
        b.id = "b";
        c.id = "c";
        b.live = true;
        Video older = new Video(), newer = new Video();
        older.startedAt = 100;
        newer.startedAt = 200;
        Map<String,List<Video>> cache = new HashMap<>();
        cache.put(LiveState.key(a), Collections.singletonList(older));
        cache.put(LiveState.key(b), Arrays.asList(newer, new Video()));
        cache.put(LiveState.key(c), Collections.emptyList());
        List<Channel> members = Arrays.asList(a,b,c);
        List<GroupCard> cards = GroupCard.row(members, cache, "own", 3, 2);
        assertEquals(3, cards.size());
        assertSame(older, cards.get(0).video);
        assertSame(b, cards.get(1).channel);
        assertSame(newer, cards.get(2).video);
        cards = GroupCard.row(members, cache, "own", 0, 1);
        assertEquals(3, cards.size());
        assertSame(c, cards.get(2).channel);
        cards = GroupCard.row(members, cache, "default", 0, 0);
        assertSame(b, cards.get(0).channel);
        assertSame(newer, cards.get(1).video);
        assertSame(older, cards.get(2).video);
    }

    @Test public void randomGivesEachPlayableChannelOneChanceAndMultiNeedsTwoToFour() {
        Channel a = new Channel(), b = new Channel(), c = new Channel();
        a.id = "a";
        b.id = "b";
        c.id = "c";
        a.live = true;
        Video first = new Video();
        Map<String,List<Video>> cache = new HashMap<>();
        cache.put(LiveState.key(a), Collections.singletonList(new Video()));
        cache.put(LiveState.key(b), Arrays.asList(first, new Video()));
        List<Channel> members = Arrays.asList(a, b, c);
        List<GroupCard> pool = GroupCard.choices(members, cache);
        assertEquals(2, pool.size());
        assertSame(a, pool.get(0).channel);
        assertNull(pool.get(0).video);
        assertSame(first, pool.get(1).video);
        assertFalse(GroupCard.multi(1));
        assertTrue(GroupCard.multi(2));
        assertTrue(GroupCard.multi(4));
        assertFalse(GroupCard.multi(5));
        b.live = true;
        List<GroupCard> row = GroupCard.row(members, cache, "duration", 2, 0);
        assertSame(b, row.get(1).channel);
        assertNull(row.get(1).video);
    }

    @Test public void groupsBarSignatureSkipsRebuildWhenVisibleActionsStayTheSame() {
        Store.Group g = new Store.Group();
        g.name = "Music";
        g.sort = GroupSort.DEFAULT;
        String s3 = GroupsActivity.barSignature(g, null, true, true, 3, 2, 3);
        String s4 = GroupsActivity.barSignature(g, null, true, true, 4, 3, 4);
        assertEquals(s3, s4);
        assertNotEquals(s3, GroupsActivity.barSignature(g, Service.YOUTUBE, true, true, 3, 2, 3));
        assertNotEquals(s3, GroupsActivity.barSignature(g, null, false, true, 3, 2, 3));
        assertNotEquals(s3, GroupsActivity.barSignature(g, null, true, true, 1, 1, 1));
        assertNotEquals(s3, GroupsActivity.barSignature(g, null, true, true, 5, 5, 5)); // >4 live hides Multi-view
        g.sort = GroupSort.RECENT;
        assertNotEquals(s3, GroupsActivity.barSignature(g, null, true, true, 3, 2, 3));
        assertEquals("none", GroupsActivity.barSignature(null, null, false, false, 0, 0, 0));
    }

    @Test public void groupsOnlyShowMembersFilteredByServiceAndFollowedPickerIsAlphabeticalWithIcons() {
        Channel yt = new Channel(), kick = new Channel(), outside = new Channel();
        yt.service = Service.YOUTUBE; yt.id = "yt1"; yt.name = "Zeta"; yt.live = true;
        kick.service = Service.KICK; kick.id = "k1"; kick.name = "alpha";
        outside.service = Service.TWITCH; outside.id = "t1"; outside.name = "Beta";
        Map<String, Channel> followed = new LinkedHashMap<>();
        followed.put(LiveState.key(yt), yt);
        followed.put(LiveState.key(kick), kick);
        followed.put(LiveState.key(outside), outside);
        Store.Group g = new Store.Group();
        g.name = "Mix";
        g.keys = new ArrayList<>(Arrays.asList(LiveState.key(yt), LiveState.key(kick)));
        List<Channel> in = GroupsActivity.members(g, followed);
        assertEquals(2, in.size());
        assertEquals(1, GroupsActivity.filterService(in, Service.KICK).size());
        assertSame(kick, GroupsActivity.filterService(in, Service.KICK).get(0));

        // Add-stream list of all followed streams is alphabetical and carries live status.
        List<Store.Followed> raw = new ArrayList<>();
        for (Channel c : Arrays.asList(yt, outside, kick)) {
            Store.Followed f = new Store.Followed();
            f.service = c.service; f.id = c.id; f.name = c.name;
            raw.add(f);
        }
        List<Channel> sorted = Ui.followedAlphabetical(raw, Collections.singletonMap(LiveState.key(yt), yt));
        assertEquals(Arrays.asList("alpha", "Beta", "Zeta"),
                Arrays.asList(sorted.get(0).name, sorted.get(1).name, sorted.get(2).name));
        assertTrue(sorted.get(2).live);
        assertFalse(sorted.get(0).live);
        Set<String> glyphs = new HashSet<>();
        for (Service s : Service.values()) {
            assertFalse(s.iconGlyph().isEmpty());
            assertTrue(s.name(), glyphs.add(s.iconGlyph()));
        }
        assertEquals("▶", Service.YOUTUBE.iconGlyph());
    }
}

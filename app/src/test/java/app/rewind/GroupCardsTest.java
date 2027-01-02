package app.rewind;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class GroupCardsTest {
    private static Channel channel(Service s, String id, boolean live) {
        Channel c = new Channel();
        c.service = s;
        c.id = c.name = id;
        c.avatar = "avatar-" + id;
        c.live = live;
        if (live) c.liveThumb = "live-" + id;
        return c;
    }

    private static GroupFace face(Channel... rows) {
        return new GroupFace("Music", Arrays.asList(rows), c -> c.avatar);
    }

    private static List<String> faces(GroupFace f) {
        List<String> out = new ArrayList<>();
        for (String[] who : f.faces) out.add(who[0] + " " + who[1]);
        return out;
    }

    /** A row like those of Change stream (owner, 2027-01-01): the first three in the group's order, what it holds, and how many are live. */
    @Test public void aGroupsRowSaysWhoIsInIt() {
        GroupFace f = face(channel(Service.TWITCH, "a", true), channel(Service.KICK, "b", false), channel(Service.TWITCH, "c", false), channel(Service.TWITCH, "d", true));
        assertEquals("4 channels · 2 live", f.says);
        assertEquals("three at most", Arrays.asList("a avatar-a", "b avatar-b", "c avatar-c"), faces(f));
        assertEquals("nobody live", "1 channel", face(channel(Service.KICK, "b", false)).says);
        assertEquals("an empty group", 0, face().faces.length);
    }

    /** A category is in the row by its picture; who is live in it aren't the group's channels live. */
    @Test public void aCategoryIsInItsGroupsRow() {
        Channel chess = GroupSort.face(new Category(Service.TWITCH, "Chess", "").ref(), new CategoryLive.Counts(5, 900, false));
        GroupFace f = new GroupFace("Games", Arrays.asList(channel(Service.TWITCH, "a", false), chess), c -> c == chess ? "art" : c.avatar);
        assertEquals("1 channel · 1 category", f.says);
        assertEquals(Arrays.asList("a avatar-a", "Chess art"), faces(f));
    }

    /** The Groups screen and Change stream's tab draw a group with the same row, not with two that look alike. */
    @Test public void theGroupsScreenAndChangeStreamShareTheRow() throws Exception {
        String screen = Sources.main("GroupsActivity");
        assertTrue(screen.contains("Sheet.option(this, Sheet.Row.group(images, g.name, g.says, g.faces, null).large())"));
        assertTrue(Sources.main("StreamPicker").contains("Sheet.Row.group(images, g.name, on > 0 ? I18n.f(\"%s live\", on) : I18n.channels(in.size()), GroupFace.faces(in, picture), () -> {"));
        assertEquals("the same pictures", 2, Sources.count(screen + Sources.main("StreamPicker"), "picture = Ui.avatars(store);"));
        assertFalse("no grid of cards", screen.contains("GridLayout"));
    }

    /** "make the rows a bit larger so they're easier to read from a distance" (owner, 2027-01-01): on the Groups screen, New group with them; not in menus. */
    @Test public void theGroupsScreensRowsAreLarger() throws Exception {
        String screen = Sources.main("GroupsActivity"), option = Sources.method(Sources.main("Sheet"), "    static LinearLayout option(Activity a, Row r) {");
        assertEquals("every row of the screen", Sources.count(screen, "Sheet.option("), Sources.count(screen, ".large())"));
        assertFalse(Sources.main("StreamPicker").contains(".large()"));
        ScreensTest.inOrder(option, "int name = r.large ? Sp.NAME : Sp.TEXT, small = r.large ? Sp.TEXT : Sp.SMALL", "row.setMinimumHeight(Ui.dp(a, 34) + 2 * above);", "Ui.rawText(a, \"\", name,", "Ui.rawText(a, r.value, small,", "r.faces, r.large ? 34 : 24)");
        assertTrue(Sp.NAME > Sp.TEXT && Sp.TEXT > Sp.SMALL);
        Sheet.Row row = Sheet.Row.group(null, "Music", "4 live", new String[0][], () -> {});
        assertFalse(row.large);
        assertTrue(StreamView.whileOpen(row.large(), () -> false).large);
    }

    /** A check that finds the same leaves the rows alone; what they show changing draws that row. */
    @Test public void aRowIsDrawnAgainOnlyWhenItShowsSomethingElse() {
        RowKeys<Object> drawn = new RowKeys<>();
        Object list = new Object();
        List<List<Object>> was = Arrays.asList(face(channel(Service.TWITCH, "a", true)).look(), face(channel(Service.TWITCH, "b", false)).look());
        assertSame(RowKeys.ALL, drawn.changed(list, Collections.emptyList(), was));
        assertEquals(Collections.emptyList(), drawn.changed(list, Collections.emptyList(),
                Arrays.asList(face(channel(Service.TWITCH, "a", true)).look(), face(channel(Service.TWITCH, "b", false)).look())));
        assertEquals(Collections.singletonList(1), drawn.changed(list, Collections.emptyList(),
                Arrays.asList(face(channel(Service.TWITCH, "a", true)).look(), face(channel(Service.TWITCH, "b", true)).look())));
        assertEquals("another picture", Collections.singletonList(0), drawn.changed(list, Collections.emptyList(),
                Arrays.asList(face(channel(Service.TWITCH, "c", true)).look(), face(channel(Service.TWITCH, "b", true)).look())));
    }

    /** Up from a group's first row goes to its first pill, the services, not to whichever is above the row's middle (owner, 2027-01-01). */
    @Test public void upFromAGroupsFirstRowGoesToTheServices() throws Exception {
        String page = Sources.main("GroupActivity");
        ScreensTest.inOrder(Sources.method(page, "    @Override public boolean dispatchKeyEvent(KeyEvent event) {"), "moveKey(event)", "side.secondaryKey(event)",
                "KeyEvent.KEYCODE_DPAD_UP && event.getAction() == KeyEvent.ACTION_DOWN && list.hasFocus()", "&& list.getSelectedItemPosition() <= 0 && bar.getChildCount() > 0) {",
                "bar.getChildAt(0).requestFocus();", "return true;", "super.dispatchKeyEvent(event)");
        ScreensTest.inOrder(Sources.method(page, "    private void actions("), "bar.removeAllViews();", "if (hasServices) bar.addView(GroupBar.servicePill(", "bar.addView(GroupBar.action(");
    }

    /** OK on a row opens that group's own page, Back from it comes to the rows, and a group deleted meanwhile closes its page. */
    @Test public void aRowOpensItsGroup() throws Exception {
        String rows = Sources.main("GroupsActivity"), page = Sources.main("GroupActivity");
        assertTrue(rows.contains("row.setOnClickListener(v -> GroupActivity.open(this, g.name));"));
        assertTrue(rows.contains("Ui.newGroup(this, store, name -> GroupActivity.open(this, name))"));
        ScreensTest.inOrder(page, "Store.Group now = store.group(group.name);", "if (now == null) {", "finish();", "return;", "group = now;");
        assertTrue(Sources.manifest().contains("android:name=\".GroupActivity\""));
        assertTrue("its entry in the menu is Groups", Sources.main("SideBar").contains("here || a instanceof GroupActivity && screen == GroupsActivity.class"));
    }

    /** Names in the lists of groups are names, too; a group called "Music" stays that (review, 2026-12-31). */
    @Test public void aGroupsNameIsNeverTranslated() {
        Store.Group g = new Store.Group();
        g.name = "Music";
        List<Sheet.Row> rows = new ArrayList<>();
        rows.add(Sheet.Row.group(null, g.name, "1 live", new String[0][], null));
        rows.add(Ui.membershipRow(null, channel(Service.KICK, "a", false), g, "1 channel", null));
        for (Sheet.Row r : rows) assertTrue(r.title, r.raw);
        assertEquals(2, rows.size());
        assertTrue("in a category's menu", Ui.categoryGroupRow(null, new ArrayList<>(), "KICK:Chess", g, null).raw);
    }

    /** A row that goes while it is highlighted leaves the highlight in its place, and one drawn again behind the menu gets it back. */
    @Test public void theHighlightStaysAtARowsPlace() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("GroupsActivity"), "    private void fill() {"), "FocusHold.take(list);", "list.removeAllViews();", "FocusHold.giveInPlace(list);");
        ScreensTest.inOrder(Sources.method(Sources.main("FocusHold"), "    static View take(ViewGroup g)"), "child = v;", "PLACE.put(g, g.indexOfChild(child));");
        assertTrue(Sources.method(Sources.main("FocusHold"), "    static boolean giveInPlace(").contains("PLACE.get(g)"));
        assertFalse("its service's pill too", Sources.main("MainActivity").contains("int from = bar.getChildCount();"));
        assertTrue(Sources.main("MainActivity").contains("for (int i = 0; i < bar.getChildCount(); i++) bar.getChildAt(i).setTag(fk + ") && Sources.main("MainActivity").contains("bar.findViewWithTag(fk + \"|\" + SERVICE_PILL)"));
        assertTrue("on Home each group's own", Sources.main("MainActivity").contains("bar.getChildAt(i).setTag(fk + \"|\" + bar.getChildAt(i).getTag());"));
        assertTrue("a pill of the group's page is found again when the bar changes under a menu", Sources.method(Sources.main("GroupBar"), "    static TextView action(").contains("pill.setTag(icon);"));
    }

    /** Back from Add stream, Sort, or Rename goes to the group's menu it was opened from, on that row (it went out of both). */
    @Test public void backFromAListOfAGroupGoesToItsMenu() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("Ui"), "    static void editGroup("), "Sheet.showNamed(a, g.name,", "}).options(row -> {", "editGroup(a, store, selected, onChange);", "again.focusRow(row);");
    }

    @Test public void downFromGroupControlsGoesToListBeforeAndroidFocusSearch() throws Exception {
        String keys = Sources.method(Sources.main("GroupActivity"), "public boolean dispatchKeyEvent(");
        int route = keys.indexOf("KeyEvent.KEYCODE_DPAD_DOWN && bar.hasFocus()");
        assertTrue(route > keys.indexOf("side.secondaryKey(event)"));
        int target = keys.indexOf("list.requestFocus(View.FOCUS_DOWN)", route);
        assertTrue(target > route);
        int consumed = keys.indexOf("return true;", target);
        assertTrue(consumed > target && consumed < keys.indexOf("rowKeys.key(this, event)"));
    }

    @Test public void asyncRefreshRetainsFocusedFilterWithoutStealingGridFocus() {
        List<String> five = Arrays.asList("Relax", "All services", "Add stream", "Sort", "Edit");
        assertEquals(1, GroupActivity.barFocusAfterRebuild(false, 1, null, five));
        assertEquals(-1, GroupActivity.barFocusAfterRebuild(false, -1, null, five));
        assertEquals(0, GroupActivity.barFocusAfterRebuild(true, -1, null, five));
        assertEquals(2, GroupActivity.barFocusAfterRebuild(false, 3, null, Arrays.asList("Relax", "Sort", "Edit")));
    }

    @Test public void refreshKeepsFocusOnTheSamePillWhenOneAppearsBeforeIt() {
        // Random was 4th; Multi-view appears before it once enough channels are live.
        List<String> after = Arrays.asList("Relax", "Add stream", "Multi-view", "Random", "Sort", "Edit");
        assertEquals(3, GroupActivity.barFocusAfterRebuild(false, 2, "Random", after));
        // A pill that's gone: the nearest slot.
        assertEquals(2, GroupActivity.barFocusAfterRebuild(false, 2, "Gone", after));
    }

    @Test public void reSortKeepsHighlightOnTheSameChannel() {
        Channel a = new Channel(), b = new Channel(), c = new Channel(), copyOfB = new Channel();
        a.id = "a"; b.id = "b"; c.id = "c"; copyOfB.id = "b";
        assertEquals(0, GroupActivity.movedTo(b, Arrays.asList(copyOfB, a, c)));
        assertEquals(2, GroupActivity.movedTo(a, Arrays.asList(c, b, a)));
        assertEquals(-1, GroupActivity.movedTo(a, Arrays.asList(b, c)));
        assertEquals(-1, GroupActivity.movedTo(null, Arrays.asList(b, c)));
    }

    @Test public void groupsScreenUsesTheHighlightAndPillHelpers() throws Exception {
        String src = Sources.main("GroupActivity");
        assertTrue(src.contains("int moved = movedTo(highlighted, channels);"));
        assertTrue(src.contains("else if (moved >= 0 && moved != pos) page.selectInPlace(moved, 0);"));
        assertTrue(src.contains("barFocusAfterRebuild(focus && Sheet.current(this) == null, index, focusedName, names)"));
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
        assertEquals(GroupActivity.SAME, GroupActivity.updateChannels(shown, Arrays.asList(first, second)));
        assertEquals(GroupActivity.CHANGED, GroupActivity.updateChannels(shown, Arrays.asList(second, first)));
        assertSame(second, shown.get(0));
        // The list read again (coming back, a check of who's live): the same channels in the same places are other
        // objects. The rows are told, each drawing only what it shows differently; the list isn't laid out again.
        Channel secondAgain = new Channel(), firstAgain = new Channel();
        secondAgain.id = "b";
        firstAgain.id = "a";
        firstAgain.live = true;
        assertEquals(GroupActivity.REBIND, GroupActivity.updateChannels(shown, Arrays.asList(secondAgain, firstAgain)));
        assertSame("the new reading is what the rows show", firstAgain, shown.get(1));
        assertEquals("one more", GroupActivity.CHANGED, GroupActivity.updateChannels(shown, Arrays.asList(secondAgain, firstAgain, new Channel())));
        assertEquals(GroupActivity.CHANGED, GroupActivity.updateChannels(shown, Collections.emptyList()));
        assertTrue(shown.isEmpty());
        // A category's row is made anew at each reading: saying the same, it's the same row, and nothing is told.
        String chess = Category.ref(Service.KICK, "Chess");
        shown.add(GroupSort.face(chess, new CategoryLive.Counts(3, 100, false)));
        assertEquals(GroupActivity.SAME, GroupActivity.updateChannels(shown, Arrays.asList(GroupSort.face(chess, new CategoryLive.Counts(3, 100, false)))));
        assertEquals("more watching", GroupActivity.REBIND, GroupActivity.updateChannels(shown, Arrays.asList(GroupSort.face(chess, new CategoryLive.Counts(3, 250, false)))));
        assertEquals(250, shown.get(0).viewers);
        assertEquals("nobody live in it any more", GroupActivity.REBIND, GroupActivity.updateChannels(shown, Arrays.asList(GroupSort.face(chess, new CategoryLive.Counts(0, 0, false)))));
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
        String s3 = GroupActivity.barSignature(g, null, true, true, 3, 2, 3);
        String s4 = GroupActivity.barSignature(g, null, true, true, 4, 3, 4);
        assertEquals(s3, s4);
        assertNotEquals(s3, GroupActivity.barSignature(g, Service.YOUTUBE, true, true, 3, 2, 3));
        assertNotEquals(s3, GroupActivity.barSignature(g, null, false, true, 3, 2, 3));
        assertNotEquals(s3, GroupActivity.barSignature(g, null, true, true, 1, 1, 1));
        assertNotEquals(s3, GroupActivity.barSignature(g, null, true, true, 5, 5, 5)); // >4 live hides Multi-view
        g.sort = GroupSort.RECENT;
        assertNotEquals(s3, GroupActivity.barSignature(g, null, true, true, 3, 2, 3));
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
        List<Channel> in = GroupActivity.members(g, followed);
        assertEquals(2, in.size());
        assertEquals(1, GroupActivity.filterService(in, Service.KICK).size());
        assertSame(kick, GroupActivity.filterService(in, Service.KICK).get(0));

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

    /** Someone new is told what the page is for and how to go on, not only that it is empty (owner, 2026-12-31). */
    @Test public void emptyPagesSayWhatToDo() throws Exception {
        String groups = Sources.main("GroupsActivity");
        assertFalse("nothing but that there are none", groups.contains("\"No groups yet\""));
        assertTrue(groups.contains("Ui.lines(\"Put channels and categories that belong together in a group\","));
        assertTrue("only while there are none", groups.contains("empty.setVisibility(groups.isEmpty() ? View.VISIBLE : View.GONE);"));
        assertEquals("Follow channels to see them here\nAdd some in Settings ▶ Add channels", SettingsActivity.followFirst());
        for (String page : new String[]{"GroupActivity", "GuideActivity"}) assertTrue(page, Sources.main(page).contains("SettingsActivity.followFirst()"));
        assertTrue("by the button's own name", Sources.main("GroupActivity").contains("I18n.f(\"Choose %s above to put some in\", I18n.t(\"Add stream\"))"));
    }
}

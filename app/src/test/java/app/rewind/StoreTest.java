package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/** The Store itself, over saved files kept in memory ({@link FakePrefs}). */
public class StoreTest {
    private FakePrefs.App app;
    private Store store;

    private final android.content.Context appBefore = Provider.app;

    /** The classes run after this one get the app they had back. */
    @org.junit.After
    public void putBackTheApp() {
        Provider.app = appBefore;
        LeftAt.dir = null;
    }

    @Before
    public void firstRun() {
        app = new FakePrefs.App();
        Provider.app = app;
        store = FakePrefs.store(app);
        // (a made-up app has no folders; forgetting a stream looks for its picture, in LeftAtTest's own words)
        LeftAt.dir = new java.io.File(System.getProperty("java.io.tmpdir"), "left-none");
    }

    /**
     * The one Follow or Unfollow row every menu uses ({@link Ui#followRow}): it reads as what a press will do, a press
     * does it to the channel it is given at that moment, and whoever shows the menu hears which channel changed.
     */
    @Test public void theFollowRowFollowsThenUnfollowsTheChannelItIsGivenOnThePress() {
        Channel first = Ui.channelOf(video("42", false)), second = Ui.channelOf(video("43", false));
        Channel[] now = {first};
        List<Channel> heard = new ArrayList<>();
        Sheet.Row row = Ui.followRow(store, () -> now[0], heard::add, true);
        assertEquals("☆  Follow", row.title);
        assertTrue(row.keepOpen);
        assertFalse("nothing changes until it is pressed", store.isFollowed(first));
        row.action.run();
        assertTrue(store.isFollowed(first));
        assertEquals("★  Unfollow", Ui.followRow(store, () -> now[0], heard::add, false).title);
        now[0] = second; // the stream's channel was filled in after the menu opened
        row.action.run();
        assertTrue(store.isFollowed(second));
        assertTrue("the first one is left as it was", store.isFollowed(first));
        row.action.run();
        assertFalse(store.isFollowed(second));
        assertEquals(Arrays.asList(first, second, second), heard);
        now[0] = null; // nothing to follow yet: a press does nothing
        row.action.run();
        assertEquals(3, heard.size());
        assertEquals("☆  Follow", Ui.followRow(store, () -> null, heard::add, true).title);
    }

    @Test public void returningToCustomKeepsTheSavedOrderAndMovingIsOnlyOnTheGroupsScreen() throws Exception {
        Channel a = Ui.channelOf(video("1", false)), b = Ui.channelOf(video("2", false));
        store.addGroup("Music");
        for (Channel c : Arrays.asList(a, b)) store.setInGroup("Music", c, true);
        assertTrue(store.setGroupSort("Music", GroupSort.OWN));
        assertTrue(store.moveGroupMember("Music", a, b));
        assertTrue(store.setGroupSort("Music", GroupSort.DEFAULT));
        assertTrue(store.setGroupSort("Music", GroupSort.OWN));
        assertEquals(Arrays.asList(LiveState.key(b), LiveState.key(a)), new Store(app).groups().get(0).keys);
        String ui = Sources.main("Ui");
        String sort = Sources.method(ui, "static void sortGroup(Activity a, View anchor");
        assertTrue(sort.contains("store.setGroupSort("));
        assertFalse(sort.contains("reorder"));
        String edit = Sources.method(ui, "static void editGroup(");
        assertFalse(edit.contains("\"Order\"") || edit.contains("reorder") || edit.contains("Move"));
        assertTrue(Sources.method(Sources.main("GroupActivity"), "private void channelMenu(")
                .contains("moveRow(group.sort, GroupSort.channels(channels).size(), () -> startMove(c))"));
    }

    /** A Kick channel whose name is its id ("chess") keeps the service's spelling, so Home and Groups agree on it. */
    @Test public void aFollowNameSpeltDifferentlyTakesTheServicesSpelling() {
        Channel typed = new Channel();
        typed.service = Service.KICK;
        typed.id = "chess";
        typed.login = "chess";
        typed.name = "Chess"; // as it was added
        store.follow(typed);
        Channel checked = typed.copy();
        checked.name = "chess"; // what Kick calls it
        store.refreshFollowed(checked);
        assertEquals("chess", followed(new Store(app), "chess").name);
        Channel other = typed.copy();
        other.id = "someone";
        other.login = "someone";
        other.name = "Some One";
        store.follow(other);
        Channel bare = other.copy();
        bare.name = "someone"; // a service that only knew the id: the follow's own name stays
        store.refreshFollowed(bare);
        assertEquals("Some One", followed(new Store(app), "someone").name);
    }

    private static Store.Followed followed(Store s, String id) {
        for (Store.Followed f : s.allFollowed()) if (f.id.equals(id)) return f;
        return null;
    }

    @Test public void customOrderMovesToDestinationBothWaysAndRejectsStaleMembers() {
        Channel a = Ui.channelOf(video("1", false)), b = Ui.channelOf(video("2", false)), c = Ui.channelOf(video("3", false));
        store.addGroup("Music");
        for (Channel channel : Arrays.asList(a, b, c)) store.setInGroup("Music", channel, true);
        assertFalse(store.moveGroupMember("Music", a, c));
        store.setGroupSort("Music", GroupSort.OWN);
        assertTrue(store.moveGroupMember("Music", a, c));
        assertEquals(Arrays.asList(LiveState.key(b), LiveState.key(c), LiveState.key(a)), store.groups().get(0).keys);
        assertTrue(store.moveGroupMember("music", a, b));
        assertFalse(store.moveGroupMember("Music", a, a));
        store.setInGroup("Music", b, false);
        assertFalse(store.moveGroupMember("Music", a, b));
        assertEquals(Arrays.asList(LiveState.key(a), LiveState.key(c)), store.groups().get(0).keys);
    }

    @Test public void groupEditorListsChannelsAndTogglesOnlyTheChosenGroup() {
        Channel c = Ui.channelOf(video("42", false));
        c.name = "Piano";
        store.follow(c);
        store.addGroup("Music");
        store.addGroup("Live");
        Sheet.Row row = Ui.membershipRow(store, c, store.groups().get(1), null, null);
        assertEquals("☐  Piano", row.title);
        row.action.run();
        assertEquals(Arrays.asList("Live"), store.groupsOf(c));
        row = Ui.membershipRow(store, c, store.groups().get(1), null, null);
        assertEquals("☑  Piano", row.title);
        row.action.run();
        assertTrue(store.groupsOf(c).isEmpty());
        assertTrue(store.isFollowed(c));
    }

    @Test
    public void streamPopupAddsAndRemovesChannelOnceEvenIfTappedAgain() throws Exception {
        Channel c = Ui.channelOf(video("42", false));
        List<Sheet.Row> rows = new ArrayList<>();
        Ui.addGroupsRow(rows, null, store, new Channel());
        assertTrue(rows.isEmpty());
        Ui.addGroupsRow(rows, null, store, c);
        assertEquals("📁  Groups", rows.get(0).title);
        store.addGroup("Music");
        int[] changes = {0};
        Runnable update = () -> changes[0]++;
        Sheet.Row add = Ui.membershipRow(store, c, store.groups().get(0), "2 categories", update);
        assertEquals("☐  Music", add.title);
        assertEquals("what it holds, as wherever groups are listed", "2 categories", add.value);
        assertTrue(Sources.method(Sources.main("Ui"), "    static void groupSheet(").contains("membershipRow(store, c, g, Store.holds(g, followed, categories), onChange)"));
        add.action.run();
        add.action.run();
        assertEquals(1, changes[0]);
        assertTrue(store.isFollowed(c));
        assertEquals(Arrays.asList("Music"), store.groupsOf(c));
        Sheet.Row remove = Ui.membershipRow(store, c, store.groups().get(0), "1 channel", update);
        assertEquals("☑  Music", remove.title);
        remove.action.run();
        assertEquals(2, changes[0]);
        assertTrue(store.groupsOf(c).isEmpty());
        assertTrue(store.isFollowed(c));
    }

    @Test
    public void groupEditsKeepOrderMembersAndFilterAndRejectConflicts() {
        store.addGroup("Music");
        store.addGroup("Dance");
        Channel c = Ui.channelOf(video("42", true));
        store.setInGroup("Music", c, true);
        store.setGroupSort("Music", GroupSort.A_TO_Z);
        store.setHomeFilter("group_music", Service.TWITCH);
        assertFalse(store.renameGroup("Music", "  "));
        assertFalse(store.renameGroup("Music", "Music"));
        assertFalse(store.renameGroup("Music", " dance "));
        assertTrue(store.renameGroup("Music", " MUSIC "));
        assertTrue(store.renameGroup("MUSIC", " Jazz "));
        assertEquals("Jazz", store.groups().get(0).name);
        assertEquals(GroupSort.A_TO_Z, store.groups().get(0).sort);
        assertEquals(Arrays.asList("Jazz"), store.groupsOf(c));
        assertNull(store.homeFilter("group_music"));
        assertEquals(Service.TWITCH, store.homeFilter("group_jazz"));
        assertTrue(store.deleteGroup("Jazz"));
        assertFalse(store.deleteGroup("Jazz"));
        assertNull(store.homeFilter("group_jazz"));
        assertTrue(store.isFollowed(c));
        assertEquals("Dance", store.groups().get(0).name);
    }

    @Test
    public void youtubeLiveProgressBelongsToTheCurrentBroadcastWithoutATimestamp() {
        Video v = video("7", true);
        v.service = Service.YOUTUBE;
        store.save(v, 600_000L, 3_600_000L);
        Channel c = liveChannel("7", 0);
        c.service = Service.YOUTUBE;
        c.liveVideoId = "8";
        assertNull(store.liveProgressFor(c));
        c.liveVideoId = "7";
        assertEquals(600_000L, store.liveProgressFor(c).positionMs);
    }

    /**
     * Seen on the Fire TV with a 24/7 YouTube radio 1,089 h in: its player, sent back to its start, plays from the
     * oldest part it keeps (12 h back), and that spot was saved over a place 6 h 40 min back, so Resume went greyed.
     * A spot past the 12 h isn't saved; one inside it still is; Twitch keeps whole streams, so there it always is.
     */
    @Test
    public void aYouTubeLiveSpotOlderThanItKeepsDoesNotReplaceYourPlace() {
        long h = 3_600_000L, now = System.currentTimeMillis();
        Video v = video("9", true);
        v.service = Service.YOUTUBE;
        v.startedAt = now - (1089 * h + 21 * 60_000L + 56_000L); // live at 1089:21:56, as at 19:22:35
        long place = 1082 * h + 38 * 60_000L + 49_000L; // 1082:38:49, 6 h 43 min behind live
        store.save(v, place, 1090 * h);
        assertEquals(place, store.get(v).positionMs);
        store.save(v, 1077 * h + 20 * 60_000L + 57_000L, 1090 * h); // 1077:20:57, 12 h 1 min behind live
        assertEquals("a spot YouTube no longer keeps was saved over your place", place, store.get(v).positionMs);
        store.save(v, 1088 * h, 1090 * h); // watching on, 1 h 22 min behind live
        assertEquals(1088 * h, store.get(v).positionMs);

        Video t = video("10", true); // Twitch: the whole stream can be watched back
        t.startedAt = now - 1089 * h;
        store.save(t, 1077 * h, 1089 * h);
        assertEquals(1077 * h, store.get(t).positionMs);
    }

    private static Video video(String id, boolean live) {
        Video v = new Video();
        v.service = Service.TWITCH;
        v.id = id;
        v.title = "Stream " + id;
        v.channelId = "chan" + id;
        v.channelLogin = "chan" + id;
        v.channelName = "Chan " + id;
        v.startedAt = 1_800_000_000_000L;
        v.live = live;
        return v;
    }

    private static Channel liveChannel(String id, long startedAt) {
        Channel c = new Channel();
        c.service = Service.TWITCH;
        c.id = "chan" + id;
        c.login = "chan" + id;
        c.name = "Chan " + id;
        c.live = true;
        c.liveStartedAt = startedAt;
        return c;
    }

    // ---- a playing stream's position: saved every 15 s without rewriting every saved position

    @Test
    public void playingPositionGoesToItsOwnSmallFile() throws Exception {
        FakePrefs big = app.file("progress"), small = app.file("playing");
        Video v = video("1", false);
        int before = big.writes;
        for (int i = 1; i <= 10; i++) store.save(v, i * 15_000L, 3_600_000L); // two and a half minutes of playing
        assertEquals("the file with every position was rewritten while playing", before, big.writes);
        assertEquals(10, small.writes);
        assertFalse(big.contains(v.key()));
        // Whoever asks next gets the latest position, and it's in the big file from then on.
        assertEquals(150_000L, store.get(v).positionMs);
        assertEquals(before + 1, big.writes);
        assertEquals(150_000L, new JSONObject(big.getString(v.key(), "")).getLong("pos"));
        assertTrue(small.getAll().isEmpty());
    }

    /** Twenty saves (five minutes of one stream) and it's moved over without anyone asking: a backup is never far behind. */
    @Test
    public void movedIntoTheBigFileEveryTwentySaves() throws Exception {
        FakePrefs big = app.file("progress");
        Video v = video("1", false);
        int before = big.writes;
        for (int i = 1; i <= 19; i++) store.save(v, i * 15_000L, 3_600_000L);
        assertFalse(big.contains(v.key()));
        store.save(v, 20 * 15_000L, 3_600_000L);
        assertEquals(300_000L, new JSONObject(big.getString(v.key(), "")).getLong("pos"));
        for (int i = 21; i <= 40; i++) store.save(v, i * 15_000L, 3_600_000L);
        assertEquals("ten minutes of playing: the big file written twice, not forty times", before + 2, big.writes);
        assertEquals(600_000L, new JSONObject(big.getString(v.key(), "")).getLong("pos"));
    }

    /** Sidestream closed (or was killed) in the player: the position is there the next time, in every list. */
    @Test
    public void positionKeptWhenSidestreamClosesWhilePlaying() {
        Video v = video("1", false);
        store.save(v, 45_000L, 3_600_000L);
        Store next = FakePrefs.store(app); // the next run
        List<Store.Progress> list = next.continueWatching();
        assertEquals(1, list.size());
        assertEquals(45_000L, list.get(0).positionMs);
        assertEquals("TWITCH:1", list.get(0).video.key());
    }

    /** A backup reads the saved files as they are: flushPositions() puts the playing stream's place in them first. */
    @Test
    public void flushPutsThePlayingPositionInTheSavedFile() throws Exception {
        Video v = video("1", false);
        store.save(v, 45_000L, 3_600_000L);
        assertFalse(app.file("progress").contains(v.key()));
        Store.flushPositions();
        assertEquals(45_000L, new JSONObject(app.file("progress").getString(v.key(), "")).getLong("pos"));
    }

    /** Forgetting a position, or clearing them all, also drops what the playing stream last saved. */
    @Test
    public void clearingAlsoClearsTheUnmovedPosition() {
        Video a = video("1", false), b = video("2", false);
        store.save(a, 45_000L, 3_600_000L);
        store.clear(a);
        assertNull(store.get(a));
        assertNull(FakePrefs.store(app).get(a)); // and it doesn't come back on the next run
        store.save(b, 45_000L, 3_600_000L);
        store.clearWatchHistory();
        assertTrue(FakePrefs.store(app).continueWatching().isEmpty());
    }

    /** A restore replaces every saved position: one saved before it but not moved in yet doesn't come back on top. */
    @Test
    public void aRestoreIsNotOverwrittenByAnEarlierPlayingPosition() throws Exception {
        Video v = video("1", false);
        store.save(v, 10_000L, 3_600_000L);
        Store.flushPositions();
        String inBackup = app.file("progress").getString(v.key(), ""); // the backup has it at 10 s
        store.save(v, 45_000L, 3_600_000L); // then it plays on, in the small file only
        // What Backup.restore does with the files:
        app.file("progress").edit().clear().putString(v.key(), inBackup).commit();
        Store.dropUnsavedPositions();
        Store.invalidateCaches();
        assertEquals(10_000L, FakePrefs.store(app).get(v).positionMs);
        assertTrue(Sources.method(Sources.main("Backup"), "    static int restore(JSONObject o)").contains("Store.dropUnsavedPositions();"));
    }

    /** A restore that can't be saved leaves everything as it was, the playing stream's latest position included: that was dropped before anything was saved. */
    @Test
    public void aFailedRestoreKeepsThePlayingPosition() throws Exception {
        Video v = video("1", false);
        store.save(v, 10_000L, 3_600_000L);
        org.json.JSONObject backup = Backup.export(false);
        store.save(v, 45_000L, 3_600_000L); // in the small file only
        assertFalse(app.file("playing").getAll().isEmpty());
        app.file("follows").full = true;
        assertThrows(Exception.class, () -> Backup.restore(backup));
        app.file("follows").full = false;
        assertEquals(45_000L, FakePrefs.store(app).get(v).positionMs);
    }

    /** Memory running out in the middle of the save must not leave the first half of the other setup here. */
    @Test
    public void aRestoreThatRunsOutOfMemoryChangesNothing() throws Exception {
        org.json.JSONObject backup = Backup.export(false);
        for (FakePrefs f : new FakePrefs[]{app.file("settings"), app.file("follows"), app.file("progress")}) f.edit().putString("mine", "here").commit();
        for (String last : new String[]{"settings", "follows", "progress"}) {
            app.file(last).fails = new OutOfMemoryError("made up");
            assertThrows(OutOfMemoryError.class, () -> Backup.restore(backup));
            for (String f : new String[]{"settings", "follows", "progress"}) assertEquals(f + ", failing at " + last, "here", app.file(f).getString("mine", null));
        }
    }

    // ---- "have I started this live stream?" for every live tile

    @Test
    public void liveTilesReadTheSavedPositionsOnce() {
        for (int i = 0; i < 30; i++) store.save(video("past" + i, false), 60_000L, 3_600_000L);
        store.save(video("7", true), 600_000L, 3_600_000L);
        store.save(video("8", true), 10_000L, 3_600_000L); // too short to count as started
        FakePrefs big = app.file("progress");
        store.get(video("7", true)); // moved into the big file
        int reads = big.reads, writes = big.writes;
        Store.Progress p = null;
        for (int tile = 0; tile < 12; tile++) p = store.liveProgressFor(liveChannel("7", 1_800_000_000_000L));
        assertEquals("every tile read every saved position again", reads + 1, big.reads);
        assertEquals(writes, big.writes);
        assertNotNull(p);
        assertEquals(600_000L, p.positionMs);
        assertEquals("TWITCH:7", p.video.key());
        assertNull(store.liveProgressFor(liveChannel("8", 1_800_000_000_000L)));
        assertNull(store.liveProgressFor(liveChannel("9", 1_800_000_000_000L)));
        // An earlier stream of the same channel isn't the one on now (started a day later).
        assertNull(store.liveProgressFor(liveChannel("7", 1_800_000_000_000L + 86_400_000L)));
        assertEquals(reads + 1, big.reads);
    }

    @Test
    public void liveTilesSeeAStreamStartedSince() {
        Channel c = liveChannel("7", 1_800_000_000_000L);
        assertNull(store.liveProgressFor(c));
        store.save(video("7", true), 600_000L, 3_600_000L); // started watching it
        assertEquals(600_000L, store.liveProgressFor(c).positionMs);
        store.clear(video("7", true));
        assertNull(store.liveProgressFor(c));
    }

    /** Asking doesn't save anything, even for a stream marked ended too early; markLiveAgain() is what does. */
    @Test
    public void askingAboutALiveStreamSavesNothing() {
        Video v = video("7", true);
        store.save(v, 600_000L, 3_600_000L);
        store.markEnded(v, 3_600_000L);
        assertTrue(store.get(v).endedLive);
        FakePrefs big = app.file("progress");
        int writes = big.writes;
        Channel c = liveChannel("7", 1_800_000_000_000L + 60_000L); // the same stream (starts within minutes of each other)
        Store.Progress p = store.liveProgressFor(c);
        assertTrue("it's the stream that is on now", p.live && p.video.live && !p.endedLive);
        assertEquals(writes, big.writes);
        assertFalse(store.get(v).live);
        store.markLiveAgain(c);
        assertEquals(writes + 1, big.writes);
        assertTrue(store.get(v).live);
        assertFalse(store.get(v).endedLive);
        store.markLiveAgain(c); // nothing left to change
        assertEquals(writes + 1, big.writes);
    }

    // ---- read, change, save: one at a time (the phone page and the TV change the same things)

    /** The Guide's reminders go into a backup, and an older one without them still restores. */
    @Test
    public void remindersAreBackedUp() throws Exception {
        android.content.Context was = Provider.app;
        try {
            FakePrefs.App app = new FakePrefs.App();
            Provider.app = app;
            app.file("reminders").edit().putStringSet("on", java.util.Collections.singleton("kick:ann@5")).apply();
            org.json.JSONObject on = Backup.export(false).getJSONObject("reminders").getJSONObject("on");
            assertEquals("kick:ann@5", on.getJSONArray("v").getString(0));
            assertTrue(Backup.valid("reminders", "on", on.getString("t"), on.get("v")));
            assertFalse(Backup.valid("reminders", "on", "s", "kick:ann@5"));
            assertEquals(null, Backup.section(new org.json.JSONObject(), "reminders"));
        } finally {
            Provider.app = was;
        }
        assertTrue("what was read before is forgotten", Sources.method(Sources.main("Backup"), "static int restore(").contains("App.MAIN.post(Reminders::restored);"));
    }

    /** Home's order until you change it (owner, 2026-12-20); one you made stays. */
    @Test
    public void homeStartsInTheDefaultOrder() {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        assertEquals(Arrays.asList("live", "continue", "groups", "categories", "watchlater", "guide", "past", "following", "recent", "lineups"), store.homeRows());
        List<String> own = Arrays.asList("past", "live", "continue", "groups", "categories", "watchlater", "guide", "following", "recent", "lineups");
        app.file("settings").edit().putString("homeRows", String.join(",", own)).apply();
        assertEquals(own, store.homeRows());
    }

    /** A row that came with an update goes after the one it follows by default, not to the very end of an order you made. */
    @Test
    public void aNewHomeRowTakesItsPlaceInYourOrder() {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        app.file("settings").edit().putString("homeRows", "following,live,past,continue,watchlater,groups,recent,lineups").apply();
        // Schedule after Watch later, and the followed categories' row (2026.12.13) after the groups.
        assertEquals(Arrays.asList("following", "live", "past", "continue", "watchlater", "guide", "groups", "categories", "recent", "lineups"), store.homeRows());
    }

    @Test
    public void homeRowsHiddenFromTwoPlacesAtOnceBothStay() throws Exception {
        app.file("settings").inBetween("homeHidden", () -> store.setHomeRowShown("past", false),
                () -> new Store(app).setHomeRowShown("live", false));
        assertFalse(store.homeRowShown("past"));
        assertFalse("the other change was lost", store.homeRowShown("live"));
    }

    /** The TV and the website moving rows at once: both moves stay; a reset isn't undone by a move that read the order before it. */
    @Test
    public void homeRowsMovedFromTwoPlacesAtOnceBothMove() throws Exception {
        List<String> first = store.homeRows();
        String a = first.get(1), b = first.get(first.size() - 1);
        app.file("settings").inBetween("homeRows", () -> store.moveHomeRow(a, -first.size()), () -> new Store(app).moveHomeRow(b, -first.size()));
        assertEquals("the other move was lost", Arrays.asList(b, a), store.homeRows().subList(0, 2));
        app.file("settings").inBetween("homeRows", () -> store.moveHomeRow(b, 1), () -> new Store(app).resetHomeRows());
        assertEquals("the reset was lost", Arrays.asList(Store.HOME_ROWS), store.homeRows());
    }

    @Test
    public void resettingHomesRowsIsOneSave() {
        store.setHomeRowShown("past", false);
        store.moveHomeRow("past", -1);
        int before = app.file("settings").writes;
        store.resetHomeRows();
        assertEquals(Arrays.asList(Store.HOME_ROWS), store.homeRows());
        assertTrue(store.homeRowShown("past"));
        assertEquals(before + 1, app.file("settings").writes);
    }

    private static Store.Lineup lineup(String name) {
        Store.Lineup l = new Store.Lineup();
        l.name = name;
        l.channels.add(liveChannel("1", 0));
        l.channels.add(liveChannel("2", 0));
        return l;
    }

    @Test
    public void lineupsSavedAtOnceBothStay() throws Exception {
        app.file("settings").inBetween("lineups", () -> store.saveLineup(lineup("Morning")), () -> new Store(app).saveLineup(lineup("Evening")));
        List<String> names = new ArrayList<>();
        for (Store.Lineup l : store.lineups()) names.add(l.name);
        assertEquals(new HashSet<>(Arrays.asList("Morning", "Evening")), new HashSet<>(names));
        app.file("settings").inBetween("lineups", () -> store.deleteLineup("Morning"), () -> new Store(app).saveLineup(lineup("Night")));
        names.clear();
        for (Store.Lineup l : store.lineups()) names.add(l.name);
        assertEquals(new HashSet<>(Arrays.asList("Night", "Evening")), new HashSet<>(names));
    }

    @Test
    public void bookmarksAddedAtOnceBothStay() throws Exception {
        Video v = video("1", false);
        app.file("settings").inBetween("bookmarks", () -> store.addBookmark(v, 60_000L), () -> new Store(app).addBookmark(v, 90_000L));
        assertEquals("a bookmark added from elsewhere at that moment was lost", Arrays.asList(60_000L, 90_000L), store.bookmarks(v));
        app.file("settings").inBetween("bookmarks", () -> store.removeBookmark(v, 60_000L), () -> new Store(app).addBookmark(v, 120_000L));
        assertEquals(Arrays.asList(90_000L, 120_000L), store.bookmarks(v));
    }

    /** A stream marked ended while its position is being saved: the newer position isn't put back to the older one. */
    @Test
    public void endingAStreamDoesNotUndoAPositionSavedMeanwhile() throws Exception {
        Video v = video("7", true);
        store.save(v, 600_000L, 3_600_000L);
        store.get(v);
        app.file("progress").inBetween(v.key(), () -> store.markEnded(v, 4_000_000L), () -> {
            Store other = new Store(app);
            other.save(v, 900_000L, 3_600_000L);
            other.get(v);
        });
        assertEquals(900_000L, store.get(v).positionMs);
    }

    /** The phone page and chat's own menu can both change the hidden chatters at once. */
    @Test
    public void chattersHiddenAtOnceBothStayHidden() throws Exception {
        app.file("settings").inBetween(Store.hiddenChattersKey(Service.KICK), () -> store.setChatterHidden(Service.KICK, "first", true),
                () -> new Store(app).setChatterHidden(Service.KICK, "second", true));
        assertEquals(new HashSet<>(Arrays.asList("first", "second")), new HashSet<>(store.hiddenChatters(Service.KICK)));
    }

    /** Clearing Watch later while something is being added to it: the list read before the clearing isn't saved back over it. */
    @Test
    public void clearingWatchLaterWaitsForAChangeUnderWay() throws Exception {
        store.addWatchLater(video("1", false));
        app.file("settings").inBetween("watchLater", () -> store.addWatchLater(video("2", false)), () -> new Store(app).clearWatchLater());
        assertTrue(store.watchLater().isEmpty());
    }

    // ---- many channels changed at once (the phone page's bar for the ticked ones)

    private static List<Channel> channels(int n) {
        List<Channel> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(Ui.channelOf(video(String.valueOf(i), false)));
        return out;
    }

    @Test
    public void manyChannelsJoinAndLeaveAGroupWithOneSave() {
        List<Channel> many = channels(50);
        store.followAll(many.subList(0, 49));
        store.addGroup("Music");
        store.setInGroup("Music", many.get(3), true);
        FakePrefs follows = app.file("follows");
        int before = follows.writes;
        assertTrue(store.setAllInGroup("music", many, true));
        assertEquals("one save of the groups, one of the list for the channel not followed yet", before + 2, follows.writes);
        assertEquals("the one in it already stays first, the others follow in order", LiveState.key(many.get(3)), store.group("Music").keys.get(0));
        assertEquals(LiveState.key(many.get(0)), store.group("Music").keys.get(1));
        assertEquals(50, store.group("Music").keys.size());
        assertTrue(store.isFollowed(many.get(49)));
        assertFalse("all in it already", store.setAllInGroup("Music", many, true));
        assertTrue(store.setAllInGroup("Music", many.subList(1, 50), false));
        assertEquals(Arrays.asList(LiveState.key(many.get(0))), store.group("Music").keys);
        assertFalse(store.setAllInGroup("Music", many.subList(1, 50), false));
        assertEquals("saved once for the change, not at all when there was none", before + 3, follows.writes);
        assertFalse("no such group", store.setAllInGroup("Other", channels(51), true));
        assertEquals("and nothing is followed for it", 50, store.allFollowed().size());
    }

    @Test
    public void manyChannelsAreHiddenAndShownWithOneSave() {
        List<Channel> many = channels(50);
        FakePrefs settings = app.file("settings");
        store.setHidden(many.get(7), true);
        int before = settings.writes;
        store.setAllHidden(many, true);
        assertEquals(before + 1, settings.writes);
        assertEquals("each once", 50, store.hiddenChannels().size());
        assertTrue(store.isHidden(many.get(49)));
        store.setAllHidden(many.subList(0, 49), false);
        assertEquals(before + 2, settings.writes);
        assertEquals(1, store.hiddenChannels().size());
        store.setAllHidden(many.subList(0, 49), false);
        assertEquals("none of them was hidden", before + 2, settings.writes);
    }

    /** The page's changes go the one-save way: ticking many channels used to read and save everything once per channel. */
    @Test
    public void thePagesChangesToManyChannelsAreSavedOnce() throws Exception {
        List<Channel> many = channels(50);
        store.followAll(many);
        JSONArray keys = new JSONArray(), items = new JSONArray();
        for (Channel c : many) {
            keys.put(c.key());
            items.put(new JSONObject().put("service", c.service.name()).put("id", c.id).put("name", c.name).put("avatar", c.avatar)
                    .put("groups", new JSONArray().put("Evening").put("Music")));
        }
        FakePrefs follows = app.file("follows"), settings = app.file("settings");
        Runnable told = () -> {
        };
        int before = follows.writes;
        WebFollows.edit(new JSONObject().put("action", "group_create").put("group", "Evening").put("keys", keys).toString(), told);
        assertEquals("the group made, then filled", before + 2, follows.writes);
        assertEquals(50, store.group("Evening").keys.size());
        int hidden = settings.writes;
        WebFollows.edit(new JSONObject().put("action", "hide").put("keys", keys).toString(), told);
        assertEquals(hidden + 1, settings.writes);
        assertEquals(50, store.hiddenChannels().size());
        // Unfollowed (its groups forgotten too), then Undo: the list once, and each group once made and once filled.
        store.unfollowAll(many);
        store.deleteGroup("Evening");
        before = follows.writes;
        assertEquals("Following 50 channels again", WebFollows.edit(new JSONObject().put("action", "follow").put("items", items).toString(), told));
        assertEquals(before + 5, follows.writes);
        assertEquals(50, store.followed().size());
        assertEquals(50, store.group("Evening").keys.size());
        assertEquals(50, store.group("Music").keys.size());
    }

    /**
     * A backup (or another TV) can bring any number back. A time between live checks of 0 can't be scheduled: the
     * restore failed half-way and Sidestream closed at every start from then on. Each such setting reads as a choice there is.
     */
    @Test
    public void aRestoredNumberThatIsNoChoiceReadsAsTheNearestOne() {
        FakePrefs settings = app.file("settings");
        for (int bad : new int[]{0, -5, Integer.MIN_VALUE}) {
            settings.edit().putInt("liveCheckSec", bad).putInt("chatSize", bad).putInt("chatArea", bad).putInt("chatStatsKeep", bad)
                    .putInt("pastDays", bad).putFloat("catchUpSpeed", bad).apply();
            assertEquals(120, Store.liveCheckSec());
            assertEquals(11, store.chatSize());
            assertEquals(0, store.chatArea());
            assertEquals(0, store.chatStatsKeep());
            assertEquals(0, store.pastDays());
            assertEquals(1.25f, store.catchUpSpeed(), 0f);
        }
        int big = 1_000_000;
        settings.edit().putInt("liveCheckSec", big).putInt("chatSize", big).putInt("chatArea", big).putInt("chatStatsKeep", big)
                .putInt("pastDays", big).putFloat("catchUpSpeed", big).apply();
        assertEquals(1800, Store.liveCheckSec());
        assertEquals(19, store.chatSize());
        assertEquals(3, store.chatArea());
        assertEquals(50, store.chatStatsKeep());
        assertEquals(30, store.pastDays());
        assertEquals(2f, store.catchUpSpeed(), 0f);
        for (int before : new int[]{30, 60}) { // choices there used to be: too often (owner, 2026-12-29)
            settings.edit().putInt("liveCheckSec", before).apply();
            assertEquals(120, Store.liveCheckSec());
        }
        settings.edit().remove("liveCheckSec").apply();
        assertEquals("Every 5 min", Store.liveCheckLabel(Store.liveCheckSec()));
        assertEquals("Every 30 min", Store.liveCheckLabel(1800));
        settings.edit().putInt("liveCheckSec", 120).putInt("chatSize", 16).putInt("chatArea", 2).putInt("chatStatsKeep", 25)
                .putInt("pastDays", 7).putFloat("catchUpSpeed", 1.75f).apply();
        assertEquals("a choice stays as it is", 120, Store.liveCheckSec());
        assertEquals(16, store.chatSize());
        assertEquals(2, store.chatArea());
        assertEquals(25, store.chatStatsKeep());
        assertEquals(7, store.pastDays());
        assertEquals(1.75f, store.catchUpSpeed(), 0f);
    }

    // ---- the once-per-run moves of old data

    private static HashSet<String> names(JSONObject o) {
        HashSet<String> out = new HashSet<>();
        for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) out.add(it.next());
        return out;
    }

    private static String followsJson(String id) throws Exception {
        return new JSONArray().put(new JSONObject().put("service", "TWITCH").put("id", id).put("name", id).put("avatar", "")).toString();
    }

    @Test
    public void oldAccountFollowsAreKeptAndTwitchStaysSignedIn() throws Exception {
        app.file("follows").edit().putString("local", followsJson("mine")).putString("acct_TWITCH", followsJson("fromaccount"))
                .putString("imp_KICK", followsJson("imported")).apply();
        app.file("auth_twitch").edit().putString("refresh", "sign-in").apply();
        Store s = FakePrefs.store(app);
        List<String> ids = new ArrayList<>();
        for (Store.Followed f : s.followed()) ids.add(f.id);
        assertEquals(Arrays.asList("mine", "imported", "fromaccount"), ids); // services in their usual order: Kick before Twitch
        assertFalse(app.file("follows").contains("acct_TWITCH"));
        assertFalse(app.file("follows").contains("imp_KICK"));
        assertEquals("restoring an old backup signed Twitch out", "sign-in", app.file("auth_twitch").getString("refresh", ""));
    }

    /** A Store made on another thread while the old data is still being moved waits for it: it never reads half of it. */
    @Test
    public void aStoreMadeDuringTheMoveWaitsForIt() throws Exception {
        app.file("follows").edit().putString("local", followsJson("mine")).putString("acct_TWITCH", followsJson("fromaccount")).apply();
        List<String> seen = new ArrayList<>();
        Store.invalidateCaches();
        app.file("follows").inBetween("local", () -> new Store(app), () -> {
            for (Store.Followed f : new Store(app).followed()) seen.add(f.id);
        });
        assertEquals(Arrays.asList("mine", "fromaccount"), seen);
    }

    // ---- saved numbers from older versions, and how things are saved (the same text as before)

    @Test
    public void olderRowSizesBecomeTheNearestChoice() {
        assertEquals(20, Store.rowCount(15)); // up, never down: a row gets no shorter
        assertEquals(50, Store.rowCount(25));
        assertEquals(50, Store.rowCount(30));
        assertEquals(20, Store.rowCount(20));
        assertEquals(50, Store.rowCount(500));
        assertEquals(5, Store.rowCount(1));
        assertEquals("a group row nobody changed", 20, store.groupTotal());
        FakePrefs settings = app.file("settings");
        settings.edit().putInt("groupPerStreamer", 3).putInt("pastPerService", 12).putInt("continueLimit", 16).putInt("pastCount", 0).apply();
        assertEquals(1, store.groupPerStreamer()); // 3: as near to 1 as to 5
        assertEquals(10, store.pastPerService());
        assertEquals(20, store.continueLimit());
        assertEquals(50, store.pastCount()); // "no limit" then: the most there is now
        settings.edit().putInt("groupPerStreamer", 4).putInt("pastPerService", 3).apply();
        assertEquals(5, store.groupPerStreamer());
        assertEquals(5, store.pastPerService());
        settings.edit().putInt("groupPerStreamer", 0).putInt("pastPerService", -1).apply();
        assertEquals(0, store.groupPerStreamer()); // no limit stays no limit
        assertEquals(0, store.pastPerService());
        settings.edit().putInt("groupPerStreamer", 20).putInt("pastPerService", 25).apply(); // no longer offered: the most there is
        assertEquals(10, store.groupPerStreamer());
        assertEquals(20, store.pastPerService());
    }

    /** Few enough to choose from at a glance (owner, 2026-12-29). */
    @Test
    public void howManyOffersFourChoices() {
        for (String row : new String[]{"continue", "past", "groups", "recent"})
            for (RowOption o : RowOption.of(store, row)) if (!o.id.equals("pastDays")) assertEquals(row + " " + o.id, 4, o.names.length);
    }

    /** A Recently watched size that is no longer offered keeps every channel it held. */
    @Test
    public void fewerSizesForgetNoRecentChannel() {
        app.file("settings").edit().putInt("recentLimit", 30).apply();
        assertEquals(50, store.recentLimit());
    }

    @Test
    public void channelsAndStreamsAreSavedAsBefore() throws Exception {
        FakePrefs settings = app.file("settings");
        // As versions before wrote them.
        settings.edit().putString("recentChannels", "[{\"service\":\"YOUTUBE\",\"id\":\"UC1\",\"login\":\"@one\",\"name\":\"One\",\"avatar\":\"a.png\"},"
                + "{\"service\":\"KICK\",\"id\":\"two\"},{\"service\":\"KICK\",\"id\":\"\"}]")
                .putString("watchLater", "[{\"service\":\"TWITCH\",\"id\":\"99\",\"title\":\"T\",\"cid\":\"c9\",\"name\":\"Nine\",\"avatar\":\"n.png\","
                        + "\"thumb\":\"https://x/t-%320x%180.jpg\",\"started\":1234,\"dur\":5678,\"category\":\"Chess\",\"play\":\"https://x/p\"}]").apply();
        List<Channel> recent = store.recentChannels();
        assertEquals(2, recent.size());
        assertEquals("YOUTUBE:UC1", recent.get(0).key());
        assertEquals("@one", recent.get(0).login);
        assertEquals("One", recent.get(0).name);
        assertEquals("a.png", recent.get(0).avatar);
        assertEquals("two", recent.get(1).login); // not saved: the id
        assertEquals("two", recent.get(1).name);
        Video w = store.watchLater().get(0);
        assertEquals("TWITCH:99", w.key());
        assertEquals("T", w.title);
        assertEquals("c9", w.channelId);
        assertEquals("c9", w.channelLogin); // not saved: the id
        assertEquals("Nine", w.channelName);
        assertEquals("n.png", w.avatar);
        assertEquals("https://x/t-320x180.jpg", w.thumb);
        assertEquals(1234L, w.startedAt);
        assertEquals(5678L, w.durationMs);
        assertEquals("Chess", w.category);
        assertEquals("https://x/p", w.playUrl);
        // And written with the same names.
        store.recordWatched(recent.get(0));
        JSONObject c = new JSONArray(settings.getString("recentChannels", "")).getJSONObject(0);
        assertEquals(new HashSet<>(Arrays.asList("service", "id", "login", "name", "avatar")), names(c));
        assertEquals("@one", c.getString("login"));
        store.addWatchLater(w);
        JSONObject v = new JSONArray(settings.getString("watchLater", "")).getJSONObject(0);
        assertEquals(new HashSet<>(Arrays.asList("service", "id", "title", "cid", "clogin", "name", "avatar", "thumb", "started", "dur", "category", "play")), names(v));
        assertEquals(5678L, v.getLong("dur"));
        store.saveLineup(lineup("Morning"));
        JSONObject l = new JSONArray(settings.getString("lineups", "")).getJSONObject(0);
        assertEquals(new HashSet<>(Arrays.asList("service", "id", "login", "name", "avatar")), names(l.getJSONArray("channels").getJSONObject(1)));
        assertEquals("chan2", store.lineups().get(0).channels.get(1).id);
        // A saved position: its own fields and the stream's.
        Video p = video("5", true);
        p.thumb = "https://x/_404/t.jpg";
        p.avatar = "p.png";
        store.save(p, 40_000L, 100_000L);
        Store.Progress got = store.get(p);
        JSONObject saved = new JSONObject(app.file("progress").getString("TWITCH:5", ""));
        assertEquals(new HashSet<>(Arrays.asList("live", "pos", "dur", "at", "title", "cid", "clogin", "name", "avatar", "thumb", "started", "category", "play")), names(saved));
        assertEquals(40_000L, got.positionMs);
        assertEquals(100_000L, got.video.durationMs);
        assertTrue(got.video.live);
        assertEquals("no picture yet: the channel's", "p.png", got.video.thumb);
        assertEquals("Chan 5", got.video.channelName);
    }

    // ---- chat stats rows: one switch for every service

    /** Hiding a row hides it for every service that has it; a service without the row never shows it. */
    @Test
    public void oneChatStatsSwitchCoversEveryService() {
        assertTrue(store.chatMetricShown(Service.KICK, ChatMetric.SUBS)); // rows start shown
        store.setChatMetricShown(ChatMetric.SUBS, false);
        assertFalse(store.chatMetricShown(Service.KICK, ChatMetric.SUBS));
        assertFalse(store.chatMetricShown(Service.TWITCH, ChatMetric.SUBS));
        assertTrue(store.chatMetricShown(Service.TWITCH, ChatMetric.BITS)); // other rows untouched
        store.setChatMetricShown(ChatMetric.SUBS, true);
        assertTrue(store.chatMetricShown(Service.TWITCH, ChatMetric.SUBS));
        assertFalse("YouTube has no subs row", store.chatMetricShown(Service.YOUTUBE, ChatMetric.SUBS));
    }

    /**
     * Switches saved per service by earlier versions (and old backups) move once: a row hidden for any service stays
     * hidden, rows left on stay shown, a switch already set the new way wins, and the old keys and the service chooser
     * are dropped.
     */
    @Test
    public void perServiceChatStatsSwitchesMoveToOne() {
        FakePrefs settings = app.file("settings");
        settings.edit().putBoolean("chatMetric_KICK_SUBS", false).putBoolean("chatMetric_TWITCH_SUBS", true)
                .putBoolean("chatMetric_TWITCH_BITS", true).putBoolean("chatMetric_TWITCH_TOP_EMOTE", false)
                .putBoolean("chatMetric_RUMBLE_SUPPORT", false).putBoolean("chatMetric_SUPPORT", true)
                .putString("chatStatsEditor", "KICK").commit();
        Store moved = FakePrefs.store(app);
        assertFalse(moved.chatMetricShown(Service.TWITCH, ChatMetric.SUBS)); // hidden on Kick before: hidden everywhere
        assertFalse(moved.chatMetricShown(Service.KICK, ChatMetric.TOP_EMOTE)); // a row with an underscore in its name
        assertTrue(moved.chatMetricShown(Service.TWITCH, ChatMetric.BITS));
        assertTrue("set the new way already", moved.chatMetricShown(Service.RUMBLE, ChatMetric.SUPPORT));
        for (String key : settings.getAll().keySet()) {
            assertNull(key, Store.oldChatMetric(key));
            assertFalse(key, key.equals("chatStatsEditor"));
        }
        assertEquals(ChatMetric.TOP_EMOTE, Store.oldChatMetric("chatMetric_YOUTUBE_TOP_EMOTE"));
        assertNull(Store.oldChatMetric("chatMetric_TOP_EMOTE"));
        assertNull(Store.oldChatMetric("chatMetric_KICK_NOPE"));
    }

    /** Settings name each row once for every service; the services that have it show as icons under its name (owner, 2026-12-29). */
    @Test
    public void chatStatsSettingsRowsNameTheirServices() throws Exception {
        assertEquals("Raids and hosts", ChatMetric.RAIDS.settingLabel());
        assertEquals("Rants and tips", ChatMetric.SUPPORT.settingLabel());
        assertEquals("Hosts", ChatMetric.RAIDS.settingLabel(Service.KICK)); // the player's menu names its own service's
        assertEquals(Arrays.asList(Service.KICK, Service.TWITCH), ChatMetric.SUBS.shownIn());
        assertEquals(Arrays.asList(Service.YOUTUBE), ChatMetric.SUPER_CHATS.shownIn());
        assertEquals("never on a live stream", "Only on past streams", ChatMetric.BUSIEST.settingNote());
        assertNull(ChatMetric.SUBS.settingNote());
        assertEquals("all of them, where every chat has it", ChatMetric.services(), ChatMetric.CHATTERS.shownIn());
        Provider.setShown(Service.KICK, false); // a hidden service has no icon
        assertEquals(Arrays.asList(Service.TWITCH), ChatMetric.SUBS.shownIn());
        assertTrue(ChatMetric.KICKS.shownIn().isEmpty()); // so Settings leaves the row out
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "    private View servicesLines(").contains("for (Service s : e.getValue()) {"));
        assertTrue(Sources.main("WebSettings").contains(".in(metric.shownIn()));"));
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private View servicesLines("), "lines.setOrientation(LinearLayout.VERTICAL);", "lines.addView(icons);", "if (said != null) {", "lines.addView(said);");
        // On the website too they have a line of their own, the description under it (owner, 2026-12-29).
        assertTrue(Sources.page().contains("\"<small class=snote>\"+iconsS(it)+noteS(it.note||'')"));
        assertTrue(Sources.page().contains(".snote .svs{display:block;"));
    }

    private void unfinished(Service service, String id, int minutesAgo) throws Exception {
        Video v = video(id, false);
        v.service = service;
        store.save(v, 600_000L, 3_600_000L);
        Store.flushPositions();
        FakePrefs big = app.file("progress");
        JSONObject saved = new JSONObject(big.getString(v.key(), ""));
        assertTrue(saved.has("at"));
        big.edit().putString(v.key(), saved.put("at", System.currentTimeMillis() - minutesAgo * 60_000L).toString()).apply();
    }

    /** The newest streams were on a service turned off since: they used the row's ten places up, and it stayed empty. */
    @Test
    public void aHiddenServiceLeavesRoomInContinueWatching() throws Exception {
        for (int i = 1; i <= 10; i++) unfinished(Service.TWITCH, "" + i, i);
        for (int i = 11; i <= 13; i++) unfinished(Service.KICK, "" + i, i);
        app.file("settings").edit().putBoolean("show_TWITCH", false).apply();
        List<Store.Progress> row = store.continueWatching();
        assertEquals(3, row.size());
        for (Store.Progress p : row) assertEquals(Service.KICK, p.video.service);
        assertEquals("KICK:11", row.get(0).video.key()); // newest first
    }

    /** "separate options" (owner, 2026-12-29): the pop-up while it checks and the note of the last check, both shown at first. */
    @Test
    public void thePopUpAndTheLastCheckedNoteHaveSwitchesOfTheirOwn() {
        android.content.Context before = Provider.app;
        try {
            FakePrefs.App app = new FakePrefs.App();
            Provider.app = app;
            Store.invalidateCaches();
            Store store = new Store(app);
            assertTrue(Store.liveRefreshInfo() && Store.liveCheckedInfo());
            store.setLiveRefreshInfo(false);
            assertTrue("the note stays", !Store.liveRefreshInfo() && Store.liveCheckedInfo());
            Store.invalidateCaches();
            new Store(app); // the next start
            assertTrue("and it does after a restart", Store.liveCheckedInfo());
            store.setLiveRefreshInfo(true);
            store.setLiveCheckedInfo(false);
            assertTrue("the pop-up stays", Store.liveRefreshInfo() && !Store.liveCheckedInfo());

            FakePrefs.App old = new FakePrefs.App(); // both hidden with the one switch there was
            old.file("settings").edit().putBoolean("liveRefreshInfo", false).apply();
            Provider.app = old;
            Store.invalidateCaches();
            new Store(old);
            assertTrue("both still hidden", !Store.liveRefreshInfo() && !Store.liveCheckedInfo());
        } finally {
            Provider.app = before;
            Store.invalidateCaches();
        }
    }

    /** Off until someone turns it on, whatever the TV's size ("leave it off by default", owner, 2026-12-29). */
    @Test
    public void lowMemoryModeIsOffUntilTurnedOn() throws Exception {
        FakePrefs.App app = new FakePrefs.App();
        Store store = new Store(app);
        assertFalse(store.lowMemory());
        app.file("settings").edit().putBoolean("lowMemory", true).apply(); // as the switch does
        assertTrue(store.lowMemory());
        assertFalse("no TV is asked its size for it", Sources.main("Store").contains("isLowRamDevice") || Sources.main("Store").contains("totalMem"));
        assertFalse(SettingsActivity.note("lowMemory").contains("by itself"));
    }

    /** Adjusts by itself for a while when the TV runs short of memory, but not where the mode was turned off (owner, 2026-12-29). */
    @Test
    public void runningShortOfMemoryAdjustsForAWhileUnlessTurnedOff() throws Exception {
        MemoryWatch.low(5_000);
        assertTrue(MemoryWatch.isShort(5_000));
        assertTrue(MemoryWatch.isShort(5_000 + 9 * 60_000));
        assertFalse("over by itself", MemoryWatch.isShort(5_000 + 10 * 60_000));
        FakePrefs.App app = new FakePrefs.App();
        Store store = new Store(app);
        try {
            MemoryWatch.low(android.os.SystemClock.uptimeMillis());
            MemoryWatch.tell(store, () -> 1);
            assertTrue("nobody chose", store.shortOfMemory());
            assertTrue("a playing stream loads less", MemoryWatch.adjusting());
            app.file("settings").edit().putBoolean("lowMemory", false).apply();
            MemoryWatch.tell(store, () -> 1);
            assertFalse("turned off: left alone", store.shortOfMemory());
            assertFalse("also by a stream that is playing", MemoryWatch.adjusting());
        } finally {
            MemoryWatch.low(android.os.SystemClock.uptimeMillis() - MemoryWatch.LASTS_MS);
            MemoryWatch.tell(new Store(new FakePrefs.App()), () -> 1);
        }
        // The session's log says when it is used, and why (owner, 2026-12-29).
        assertTrue(Sources.main("Provider").contains("MemoryWatch.started(new Store(app));"));
        assertTrue(Sources.method(Sources.main("Store"), "    void setLowMemory(boolean on) {").contains("MemoryWatch.tell(this);"));
        ScreensTest.inOrder(Sources.main("Backup"), "commit(ready);", "MemoryWatch.tell(now);");
        assertTrue(Sources.main("App").contains("if (SessionLog.back(System.currentTimeMillis())) MemoryWatch.started(new Store(a));"));
        ScreensTest.inOrder(Sources.main("NativeStream"), "if (host.count() == 1 && store.shortOfMemory())", "Crashes.note(null, \"Loading: In low memory mode");
        // Told by Android, or asked as a stream starts.
        String app_ = Sources.main("App");
        assertEquals(2, Sources.count(app_, "MemoryWatch.low();"));
        ScreensTest.inOrder(app_, "boolean inUse = ImageLoader.whileInUse(level); // else it only left the screen", "if (inUse) Crashes.note(\"Memory: Low", "if (inUse) MemoryWatch.low();");
        assertTrue("a screen makes its streams as it is created: their lines go into the new session", Sources.method(app_, "    public void onActivityCreated(").contains("if (shown.isEmpty()) session(a);"));
        assertTrue(Sources.method(Sources.main("StreamView"), "    static StreamView create(").contains("MemoryWatch.check(a, store, s == Service.TWITCH);"));
        ScreensTest.inOrder(Sources.main("MemoryWatch"), "if (!store.mayAdjustMemory()) return;", "if (mem == null || !mem.lowMemory) return;", "low();", "if (twitch) return;", "TwitchWarm.drop();", "TwitchReady.trim();");
    }
}

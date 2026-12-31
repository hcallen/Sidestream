package app.rewind;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * What an audit of the saved data found (2026-12-31): cleared chat stats that came back, a clock that's wrong, entries
 * of a service only a newer version has, a full Watch later, a backup without the last minute, and look-ups asked again
 * and again, or never again.
 */
public class AuditDataTest {
    private static final long DAY = 86_400_000L, START = 1_765_000_000_000L;
    private android.content.Context before;
    private FakePrefs.App app;

    @Before
    public void folders() throws Exception {
        before = Provider.app;
        File dir = Files.createTempDirectory("audit-data").toFile();
        Provider.app = app = new FakePrefs.App(dir);
        ChatStatsHistory.clear();
        Stats.clearPending();
    }

    @After
    public void back() {
        ChatStatsHistory.clear();
        Stats.clearPending();
        Provider.app = before;
        Store.invalidateCaches();
    }

    private static long number(ChatStats cs, String field) throws Exception {
        return ((Number) HiddenChatterNoWayAroundTest.get(cs, field)).longValue();
    }

    // ---------------- chat stats ----------------

    /** Cleared while a stream is open: neither what it had counted nor the earlier sessions in it come back; what's counted after is saved. */
    @Test
    public void clearedChatStatsDontComeBack() throws Exception {
        ChatStats cs = ChatStatsSavingTest.counting(ChatStatsSavingTest.store(true), Service.TWITCH, false);
        Channel c = TestChannels.live(Service.TWITCH, "demo", 0);
        c.liveStartedAt = START;
        cs.live(c);
        ChatStatsHistory.worker.submit(() -> { }).get(); // no earlier session of it
        HiddenChatterNoWayAroundTest.set(cs, "earlier", new JSONArray().put(new JSONObject().put("start", START).put("end", START + 60_000)));
        for (int i = 0; i < 30; i++) cs.message("Early" + i, 0, 0);
        cs.bits(100);
        JSONObject first = ChatStatsSavingTest.saved(cs);
        assertEquals(30, first.getJSONObject("data").getInt("messages"));
        assertEquals("the earlier one, and this", 2, first.getJSONArray("sessions").length());

        ChatStatsHistory.clear();
        assertEquals("saving again brings nothing back", null, ChatStatsSavingTest.saved(cs));
        for (int i = 0; i < 25; i++) cs.message("Later" + i, 0, 0);
        cs.bits(7);
        JSONObject after = ChatStatsSavingTest.saved(cs);
        assertEquals(25, after.getJSONObject("data").getInt("messages"));
        assertEquals(7, after.getJSONObject("data").getJSONObject("support").getInt("bits"));
        assertEquals(1, after.getJSONArray("sessions").length());
        assertTrue("a session of its own", after.getLong("id") != first.getLong("id"));
        File[] details = new File(app.getFilesDir(), "chatstats").listFiles();
        assertEquals(1, details.length);
        JSONObject detail = new JSONObject(new String(Files.readAllBytes(details[0].toPath()), java.nio.charset.StandardCharsets.UTF_8));
        assertEquals("only those who chatted since", 25, detail.getJSONObject("chatters").length());
    }

    /** The first thing counted after the clear counts, whatever it is, with no save in between. */
    @Test
    public void whatComesRightAfterTheClearCounts() throws Exception {
        ChatStats cs = ChatStatsSavingTest.counting(ChatStatsSavingTest.store(true), Service.TWITCH, false);
        cs.message("Early", 0, 0);
        ChatStatsHistory.clear();
        cs.notice("sub", 0, "1000");
        assertEquals(1, number(cs, "subs"));
        assertEquals(0, number(cs, "messages"));
        ChatStatsHistory.clear();
        cs.removal("Banned");
        assertEquals(1, number(cs, "bans"));
        assertEquals(0, number(cs, "subs"));
        HiddenChatterNoWayAroundTest.set(cs, "sessionStart", 0L); // its screen closed
        ChatStatsHistory.clear();
        cs.message("Late", 0, 0);
        assertEquals("a session that ended doesn't begin again", 0, number(cs, "messages"));
    }

    /** A part of a past stream counted before the clear counts when it's watched again. */
    @Test
    public void aPartWatchedBeforeTheClearCountsAgain() throws Exception {
        ChatStats cs = ChatStatsSavingTest.counting(ChatStatsSavingTest.store(true), Service.KICK, true);
        for (int i = 0; i < 3; i++) cs.message("Demo", 0, START + i * 1000);
        cs.jumped();
        cs.message("Demo", 0, START + 1000);
        assertEquals("already counted", 3, number(cs, "messages"));
        ChatStatsHistory.clear();
        cs.message("Demo", 0, START + 1000);
        assertEquals(1, number(cs, "messages"));
    }

    /** With "Collect chat stats" off, subs and Bits on a chat page aren't counted, as its messages aren't. */
    @Test
    public void supportIsntCountedWithCollectingOff() throws Exception {
        for (boolean on : new boolean[]{false, true}) {
            ChatStats cs = ChatStatsSavingTest.counting(ChatStatsSavingTest.store(on), Service.TWITCH, false);
            cs.bits(100);
            cs.notice("sub", 0, "1000");
            assertEquals(on ? 100 : 0, number(cs, "bits"));
            assertEquals(on ? 1 : 0, number(cs, "subs"));
        }
    }

    // ---------------- stats, and a clock that was wrong ----------------

    /** Stats begun while the clock was ahead: Stats still opens, and the streak is counted from the days watched. */
    @Test
    public void statsBegunInTheFutureStillShowTheStreak() {
        long now = System.currentTimeMillis();
        long[] days = Stats.Days.last(3);
        FakePrefs stats = app.file("stats");
        FakePrefs.Editor e = stats.edit().putLong("since", now + 10 * DAY);
        for (long day : days) e.putLong("day:" + Stats.day(day), 120_000L);
        e.apply();
        assertArrayEquals(new int[]{3, 3}, Stats.streaks());
        stats.edit().putLong("since", now - 10 * DAY).apply();
        assertArrayEquals("as with a clock that was right", new int[]{3, 3}, Stats.streaks());
    }

    /** Days when the clock is years ahead drop nothing, one or a few of them; after a real break the old days go once there are a week's days again. */
    @Test
    public void aClockYearsAheadDropsNoStats() {
        long now = System.currentTimeMillis(), ahead = now + 1500 * DAY;
        FakePrefs stats = app.file("stats");
        String[] mine = {"day:" + Stats.day(now), "dsvc:" + Stats.day(now) + "|KICK", "net:day:" + Stats.day(now), "net:dsvc:" + Stats.day(now) + "|CHAT"};
        FakePrefs.Editor e = stats.edit();
        for (String k : mine) e.putLong(k, 60_000L);
        e.putLong("day:" + Stats.day(ahead), 60_000L).apply(); // the save that starts the look-through wrote that day
        Stats.tidy(stats, ahead);
        for (String k : mine) assertTrue(k, stats.contains(k));

        for (int d = 1; d <= 6; d++) {
            stats.edit().putLong("day:" + Stats.day(ahead + d * DAY), 60_000L).apply();
            Stats.tidy(stats, ahead + d * DAY);
            for (String k : mine) assertTrue(d + 1 + " such days: " + k, stats.contains(k));
        }
        stats.edit().putLong("day:" + Stats.day(ahead + 7 * DAY), 60_000L).apply();
        Stats.tidy(stats, ahead + 7 * DAY);
        for (String k : mine) assertFalse(k, stats.contains(k));
    }

    /** A backup has the watch time not saved yet (it's saved once a minute). */
    @Test
    public void aBackupHasTheLastMinutesWatchTime() throws Exception {
        Store.invalidateCaches();
        Channel c = TestChannels.live(Service.KICK, "demo", 0);
        new Stats.WatchClock(new Stats.Session()).credit(Stats.Item.of(c, "live"), 5000);
        JSONObject stats = Backup.export(false).getJSONObject("stats");
        assertEquals(5000, stats.getJSONObject("total").getLong("v"));
    }

    // ---------------- entries of a service this version doesn't have ----------------

    private static JSONObject entry(String service, String id) throws Exception {
        return new JSONObject().put("service", service).put("id", id).put("name", id).put("extra", "kept");
    }

    private static JSONArray mixed() throws Exception {
        return new JSONArray().put(entry("NEWSITE", "far")).put(entry("KICK", "chess"));
    }

    /** What's saved of the service not known here, as text. */
    private String kept(String file, String key) throws Exception {
        StringBuilder out = new StringBuilder();
        JSONArray a = new JSONArray(app.file(file).getString(key, "[]"));
        for (int i = 0; i < a.length(); i++) if ("NEWSITE".equals(a.getJSONObject(i).optString("service"))) out.append(a.getJSONObject(i));
        return out.toString();
    }

    private static Channel music() {
        return TestChannels.live(Service.KICK, "music", 0);
    }

    /** A backup from a newer version can name a service this one lacks: its channels aren't shown as Kick's, and aren't lost by the next save. */
    @Test
    public void channelsOfAnUnknownServiceAreKeptAndNotShown() throws Exception {
        Store store = FakePrefs.store(app);
        app.file("follows").edit().putString("local", mixed().toString()).apply();
        app.file("settings").edit().putString("hidden", mixed().toString()).putString("recentChannels", mixed().toString()).apply();
        assertEquals(1, store.followed().size());
        assertEquals("KICK:chess", store.followed().get(0).key());
        assertEquals(1, store.hiddenChannels().size());
        assertEquals(1, store.recentChannels().size());

        String whole = entry("NEWSITE", "far").toString();
        store.follow(music());
        store.setHidden(music(), true);
        store.recordWatched(music());
        assertEquals(2, store.followed().size());
        for (int saves = 0; saves < 2; saves++) { // once each, however often it's saved
            assertEquals(whole, kept("follows", "local"));
            assertEquals(whole, kept("settings", "hidden"));
            assertEquals(whole, kept("settings", "recentChannels"));
            store.unfollow(music());
            store.setHidden(music(), false);
            store.removeRecentChannel(music());
        }
        assertEquals(1, store.followed().size());
        store.clearRecentChannels();
        assertEquals("cleared is cleared", "", kept("settings", "recentChannels"));
    }

    @Test
    public void streamsOfAnUnknownServiceAreKeptAndNotShown() throws Exception {
        Store store = FakePrefs.store(app);
        app.file("settings").edit().putString("watchLater", mixed().toString()).apply();
        assertEquals(1, store.watchLater().size());
        assertEquals(Service.KICK, store.watchLater().get(0).service);
        store.addWatchLater(stream("new"));
        assertEquals(2, store.watchLater().size());
        assertEquals(entry("NEWSITE", "far").toString(), kept("settings", "watchLater"));

        String place = new JSONObject().put("pos", 600_000).put("dur", 3_600_000).put("at", 5).toString();
        app.file("progress").edit().putString("NEWSITE:far", place).putString("KICK:near", place).apply();
        List<Store.Progress> on = store.allContinueWatching();
        assertEquals(1, on.size());
        assertEquals("KICK:near", on.get(0).video.key());
        assertTrue(app.file("progress").contains("NEWSITE:far"));
    }

    @Test
    public void lineUpsKeepChannelsOfAnUnknownService() throws Exception {
        Store store = FakePrefs.store(app);
        JSONObject some = new JSONObject().put("name", "Some").put("channels", mixed());
        JSONObject none = new JSONObject().put("name", "None").put("channels", new JSONArray().put(entry("NEWSITE", "far")));
        app.file("settings").edit().putString("lineups", new JSONArray().put(some).put(none).toString()).apply();
        assertEquals("one with nothing to show isn't listed", 1, store.lineups().size());
        assertEquals(1, store.lineups().get(0).channels.size());

        Store.Lineup l = new Store.Lineup();
        l.name = "Mine";
        l.channels.add(music());
        store.saveLineup(l);
        JSONArray saved = new JSONArray(app.file("settings").getString("lineups", "[]"));
        assertEquals(3, saved.length());
        assertEquals(Arrays.asList("Mine", "Some", "None"), Arrays.asList(saved.getJSONObject(0).getString("name"), saved.getJSONObject(1).getString("name"), saved.getJSONObject(2).getString("name")));
        assertEquals(2, saved.getJSONObject(1).getJSONArray("channels").length());
        assertEquals("far", saved.getJSONObject(1).getJSONArray("channels").getJSONObject(1).getString("id"));
        assertEquals("NEWSITE", saved.getJSONObject(2).getJSONArray("channels").getJSONObject(0).getString("service"));
        store.deleteLineup("Some");
        assertEquals(2, new JSONArray(app.file("settings").getString("lineups", "[]")).length());
    }

    // ---------------- Watch later ----------------

    private static Video stream(String id) {
        Video v = new Video();
        v.service = Service.TWITCH;
        v.id = id;
        v.title = "Stream " + id;
        return v;
    }

    /** Watch later is full at 40: adding one more says the oldest went. Adding one that's in it already drops none. */
    @Test
    public void aFullWatchLaterSaysTheOldestWent() throws Exception {
        Store store = FakePrefs.store(app);
        for (int i = 0; i < 40; i++) assertEquals("", store.addWatchLater(stream("s" + i)));
        assertEquals("only moved to the front", "", store.addWatchLater(stream("s0")));
        assertEquals("Watch later keeps 40 streams. The oldest one was removed", store.addWatchLater(stream("one more")));
        assertEquals(40, store.watchLater().size());
        assertFalse("the oldest", store.inWatchLater(stream("s1")));
        assertTrue(store.inWatchLater(stream("s0")));
        // Said where a stream is added: on the TV's menu, and in the page's one answer (and the TV's one toast) after "Saved to Watch later".
        assertTrue(Sources.method(Sources.main("Ui"), "    static void videoOptions(").contains("else notice(a, store.addWatchLater(v));"));
        ScreensTest.inOrder(Sources.method(Sources.main("Links"), "    static String saveWatchLater("),
                "String dropped = new Store(Provider.app).addWatchLater(v);", "I18n.f(\"Saved to Watch later: %s\"", "dropped);",
                "Ui.notice(Provider.app, said);", "Screens.tell(activity())", "return said;");
        int callers = 0;
        for (File f : Sources.mainFiles()) callers += Sources.count(Sources.main(f.getName()), ".addWatchLater(");
        assertEquals("nowhere else", 2, callers);
    }

    // ---------------- look-ups ----------------

    /** The seek bar's pictures: a list that couldn't be had is asked for again after a minute, one that says there are none isn't. */
    @Test
    public void previewsThatFailedAreAskedForAgain() throws Exception {
        assertTrue("at first", Previews.asks(false, false, 0, 5000));
        assertFalse("just failed", Previews.asks(false, false, 5000, 64_000));
        assertTrue("a minute later", Previews.asks(false, false, 5000, 65_001));
        assertFalse("a past stream's answer stands", Previews.asks(true, false, 5000, 900_000));
        assertTrue("a live one's grows", Previews.asks(true, true, 5000, 65_001));
        assertFalse(Previews.asks(true, true, 5000, 64_000));
        String src = Sources.main("Previews");
        ScreensTest.inOrder(Sources.method(src, "    private void pump() {"), "got = source.load();", "catch (Exception | OutOfMemoryError e)", "got = null;",
                "loadedAt = android.os.SystemClock.uptimeMillis();", "if (l != null && (levels == null || !l.isEmpty()))", "if (levels == null) return;", "for (int i = levels.size() - 1;");
        assertTrue("another seek after letting go asks at once", Sources.method(src, "    void release() {").contains("loadedAt = 0;"));
    }

    private static Set<String> ids(String... ids) {
        return new HashSet<>(Arrays.asList(ids));
    }

    /** Channels whose name can't be had are asked about after 10 minutes, then 20…, not every minute; a new one still at once. */
    @Test
    public void channelsWithoutANameAreAskedAboutLessOften() throws Exception {
        long now = START, min = 60_000;
        Importer.Repairs r = new Importer.Repairs();
        assertTrue(r.due(ids("a"), now));
        r.answered(ids("a"), false);
        assertFalse(r.due(ids("a"), now + 9 * min));
        assertTrue("another channel", r.due(ids("a", "b"), now + 9 * min));
        r.answered(ids("a", "b"), false);
        now += 9 * min;
        assertFalse(r.due(ids("a", "b"), now + 9 * min));
        assertTrue(r.due(ids("a", "b"), now += 10 * min));
        r.answered(ids("a", "b"), false);
        assertFalse(r.due(ids("a", "b"), now + 19 * min));
        assertTrue(r.due(ids("a", "b"), now += 20 * min));
        r.answered(ids("a", "b"), true); // one of them has its name now
        assertFalse(r.due(ids("a"), now + min - 1));
        assertTrue("the rest soon", r.due(ids("a"), now + min));
        Importer.Repairs offline = new Importer.Repairs();
        assertTrue(offline.due(ids("a", "b"), now));
        offline.answered(ids(), false);
        assertTrue("no network, no answer: soon again", offline.due(ids("a", "b"), now + min));
        offline.answered(ids("a"), false);
        assertTrue("nor from one of them", offline.due(ids("a", "b"), now + 2 * min));
        assertTrue(offline.due(ids("a"), now + 12 * min));
        offline.answered(ids(), false);
        assertFalse("one known to have none waits as long as before", offline.due(ids("a"), now + 14 * min));
        assertTrue("asked while the clock was ahead", offline.due(ids("a"), now - 100 * DAY));
        // One deleted (404) has answered, one that couldn't be asked hasn't.
        assertTrue(Provider.missing(new Http.HttpError(404, "https://example.com")));
        assertFalse(Provider.missing(new java.io.IOException("timeout")));
        assertTrue(Sources.main("Importer").contains("if (Provider.missing(e)) answered.add(c.id);"));
        assertFalse("nobody needs one", new Importer.Repairs().due(Collections.emptySet(), now));
    }

    /** An answer that says nothing new saves nothing, and the channel cards aren't drawn again for it. */
    @Test
    public void namesAlreadyKnownDrawNothing() throws Exception {
        Store store = FakePrefs.store(app);
        Channel c = music();
        store.follow(c);
        String key = "kick:music";
        int saves = app.file("follows").writes;
        assertFalse(store.refreshFollowedBatch(Collections.singletonMap(key, c)));
        assertEquals(saves, app.file("follows").writes);
        c.avatar = "https://pics.example/music.png";
        assertTrue(store.refreshFollowedBatch(Collections.singletonMap(key, c)));
        ScreensTest.inOrder(Sources.main("Importer"), "store.refreshFollowedBatch(updates)) changed[0] = true;", "done.accept(answered, changed[0]);",
                "if (!changed[0]) return;", ".picturesUpdated();");
    }

    /** A file kept about a stream is named in one place, and one check at a time says how far it is in one place. */
    @Test
    public void namesAndCountsAreMadeInOnePlace() throws Exception {
        int names = 0;
        for (File f : Sources.mainFiles()) names += Sources.count(Sources.main(f.getName()), "replaceAll(\"[^A-Za-z0-9_-]\", \"_\")");
        assertEquals(1, names);
        assertTrue(Sources.main("ChatStats").contains("new File(dir, CacheLimit.nameOf(v) + \"_3.json\")"));
        String aloud = Sources.method(Sources.main("Inactive"), "    static Found aloud(");
        ScreensTest.inOrder(aloud, "VOICES.begin(say)", "} finally {", "mine.at(0, 0);");
        assertFalse(aloud.contains("synchronized"));
    }
}

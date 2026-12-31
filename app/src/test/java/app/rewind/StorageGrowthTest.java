package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Saved files that don't grow for good, and big changes saved once rather than once per item. */
public class StorageGrowthTest {
    private static final long DAY = 86_400_000L;
    private final android.content.Context appBefore = Provider.app;
    private FakePrefs.App app;

    @Before
    public void firstRun() {
        app = new FakePrefs.App();
        Provider.app = app;
        Stats.clearPending();
    }

    @After
    public void putBackTheApp() {
        Stats.clearPending();
        Provider.app = appBefore;
    }

    // ---------------- an import ----------------

    private static String kickList(int from, int to) {
        StringBuilder b = new StringBuilder("[");
        for (int i = from; i < to; i++) {
            if (i > from) b.append(',');
            b.append("{\"slug\":\"chan").append(i).append("\",\"username\":\"Chan ").append(i)
                    .append("\",\"profile_pic\":\"https://files.example/chan").append(i).append(".png\"}");
        }
        return b.append(']').toString();
    }

    private static Channel kick(String slug, String name) {
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = c.login = slug;
        c.name = name;
        c.avatar = "https://files.example/" + slug + ".png";
        return c;
    }

    /**
     * Importing 50 channels read the follow list and saved it again for each one (50 saves of a list growing each
     * time; 500 for a big import). Now it's saved once, with the same follows, in the same order, and the same answer.
     */
    @Test
    public void anImportSavesTheFollowListOnce() {
        Store store = FakePrefs.store(app);
        store.follow(kick("chan0", "Chan 0"));
        store.follow(kick("chan1", "Chan 1"));
        FakePrefs follows = app.file("follows");
        int before = follows.writes;

        Outcome done = Importer.run(kickList(0, 50), "");

        assertTrue(done.ok);
        assertEquals("Imported 48 channels (2 already followed).", done.text);
        assertEquals("one save for 48 new channels", before + 1, follows.writes);
        List<Store.Followed> now = new Store(app).followed();
        assertEquals(50, now.size());
        for (int i = 0; i < 50; i++) assertEquals("KICK:chan" + i, now.get(i).key());
        assertEquals("Chan 49", now.get(49).name);
    }

    /** A channel already followed under an old name takes the new one, and nothing is followed twice. */
    @Test
    public void anImportStillRenamesWhatsFollowedAndAddsNothingTwice() {
        Store store = FakePrefs.store(app);
        store.follow(kick("chan3", "chan3"));
        FakePrefs follows = app.file("follows");
        int before = follows.writes;

        Outcome done = Importer.run(kickList(0, 5), "");
        assertEquals("Imported 4 channels (1 already followed).", done.text);
        assertEquals("one save for the new name, one for the new channels", before + 2, follows.writes);
        List<Store.Followed> now = new Store(app).followed();
        assertEquals(5, now.size());
        assertEquals("KICK:chan3", now.get(0).key());
        assertEquals("Chan 3", now.get(0).name);

        assertEquals("All 5 channels were already followed.", Importer.run(kickList(0, 5), "").text);
        assertEquals(5, new Store(app).followed().size());

        List<Channel> twice = new ArrayList<>();
        twice.add(kick("new", "New"));
        twice.add(kick("NEW", "New again")); // the same channel, spelt another way
        store.followAll(twice);
        assertEquals(6, new Store(app).followed().size());
        int saves = follows.writes;
        store.followAll(twice);
        assertEquals("nothing new: not saved again", saves, follows.writes);
    }

    /**
     * Following again from the phone page (undoing an unfollow of many) saved the follow list once per channel; now
     * once, with each channel back in its groups and the screens told once.
     */
    @Test
    public void followingManyAgainSavesTheListOnce() throws Exception {
        Store store = FakePrefs.store(app);
        store.addGroup("Chess");
        org.json.JSONArray items = new org.json.JSONArray();
        for (int i = 0; i < 20; i++) {
            Channel c = kick("chan" + i, "Chan " + i);
            store.follow(c);
            store.setInGroup("Chess", c, true);
            items.put(new JSONObject().put("service", "KICK").put("id", c.id).put("name", c.name).put("avatar", c.avatar)
                    .put("groups", new org.json.JSONArray().put("Chess")));
        }
        org.json.JSONArray keys = new org.json.JSONArray();
        for (int i = 0; i < 20; i++) keys.put("KICK:chan" + i);
        int[] told = {0};
        WebFollows.edit(new JSONObject().put("action", "unfollow").put("keys", keys).toString(), () -> told[0]++);
        assertEquals(0, new Store(app).followed().size());

        FakePrefs follows = app.file("follows");
        int before = follows.writes;
        String reply = WebFollows.edit(new JSONObject().put("action", "follow").put("items", items).toString(), () -> told[0]++);
        assertEquals("Following 20 channels again", reply);
        List<Store.Followed> back = new Store(app).followed();
        assertEquals(20, back.size());
        for (int i = 0; i < 20; i++) assertEquals("KICK:chan" + i, back.get(i).key());
        assertEquals(20, Store.countIn(new Store(app).groups().get(0), back));
        // Back in their group already (an unfollowed channel's groups are remembered): only the follow list is saved.
        assertEquals("the follow list saved once, not 20 times", before + 1, follows.writes);
        assertEquals("told once for the unfollow, once for the follow", 2, told[0]);
    }

    // ---------------- stats ----------------

    /**
     * What no screen shows any more goes: day totals past the best streak's reach (800 days), data used by day past
     * the last 30 days, the charts' days split by service past two weeks, and the old recap's totals. Totals of all
     * time (channels, categories, services) are shown in the top lists, so they stay.
     */
    @Test
    public void statsNoScreenShowsAreDropped() {
        long now = System.currentTimeMillis();
        FakePrefs stats = app.file("stats");
        String recent = Stats.day(now - 799 * DAY), old = Stats.day(now - 805 * DAY);
        stats.edit()
                .putLong("day:" + recent, 60_000L).putLong("day:" + old, 60_000L)
                .putLong("net:day:" + Stats.day(now - 29 * DAY), 5L).putLong("net:day:" + Stats.day(now - 40 * DAY), 5L)
                .putLong("dsvc:" + Stats.day(now - 13 * DAY) + "|KICK", 5L).putLong("dsvc:" + Stats.day(now - 20 * DAY) + "|KICK", 5L)
                .putLong("net:dsvc:" + Stats.day(now - 13 * DAY) + "|CHAT", 5L).putLong("net:dsvc:" + Stats.day(now - 20 * DAY) + "|CHAT", 5L)
                .putLong("week:2026-W40", 5L).putString("recapFor", "2026-W40")
                .putLong("ch:KICK:chess", 5L).putString("chn:KICK:chess", "Chess").putLong("visits:KICK:chess", 2L)
                .putLong("cats:KICK|Chess", 5L).putLong("cat:Old", 5L).putLong("svc:KICK", 5L).putLong("total", 5L)
                .putLong("since", now - 900 * DAY).putInt("remindHours", 2).putString("remindedOn", "2026-12-19").apply();
        watchedAllWeek(stats, now);

        Stats.tidy(stats, now);

        for (String gone : new String[]{"day:" + old, "net:day:" + Stats.day(now - 40 * DAY), "dsvc:" + Stats.day(now - 20 * DAY) + "|KICK",
                "net:dsvc:" + Stats.day(now - 20 * DAY) + "|CHAT", "week:2026-W40", "recapFor", "remindHours", "remindedOn"})
            assertFalse(gone, stats.contains(gone));
        for (String kept : new String[]{"day:" + recent, "net:day:" + Stats.day(now - 29 * DAY), "dsvc:" + Stats.day(now - 13 * DAY) + "|KICK",
                "net:dsvc:" + Stats.day(now - 13 * DAY) + "|CHAT", "ch:KICK:chess", "chn:KICK:chess", "visits:KICK:chess",
                "cats:KICK|Chess", "cat:Old", "svc:KICK", "total", "since"})
            assertTrue(kept, stats.contains(kept));

        int saves = stats.writes;
        Stats.tidy(stats, now);
        assertEquals("nothing left to drop: not saved again", saves, stats.writes);
    }

    /** Watched on each of the last seven days: only then is the clock trusted after a long time without. */
    private static void watchedAllWeek(FakePrefs stats, long now) {
        FakePrefs.Editor e = stats.edit();
        for (int d = 1; d <= 7; d++) e.putLong("day:" + Stats.day(now - d * DAY), 60_000L);
        e.apply();
    }

    /** The streak still reaches back as far as the days kept: the oldest day it reads is never one dropped. */
    @Test
    public void theStreakReadsNoDayThatsDropped() throws Exception {
        long now = System.currentTimeMillis();
        long[] read = Stats.Days.last(Stats.STREAK_DAYS, now, java.util.TimeZone.getDefault());
        FakePrefs stats = app.file("stats");
        stats.edit().putLong("day:" + Stats.day(read[0]), 60_000L).apply();
        watchedAllWeek(stats, now);
        Stats.tidy(stats, now);
        assertTrue(stats.contains("day:" + Stats.day(read[0])));
        String streaks = Sources.method(Sources.main("Stats"), "    static int[] streaks() {");
        assertTrue(streaks.contains("Math.min(STREAK_DAYS,"));
    }

    /**
     * Each save of the stats (every minute while watching, on the main thread) used to read the whole file to look for
     * what to drop. Now that's done once a day, on a shared thread.
     */
    @Test
    public void statsAreLookedThroughOnceADayNotAtEverySave() throws Exception {
        FakePrefs stats = app.file("stats");
        String old = "day:" + Stats.day(System.currentTimeMillis() - 900 * DAY);
        stats.edit().putLong(old, 60_000L).apply();
        watchedAllWeek(stats, System.currentTimeMillis());
        Stats.WatchClock clock = new Stats.WatchClock(new Stats.Session());
        Channel c = kick("chess", "Chess");

        clock.credit(Stats.Item.of(c, "live"), 5000);
        Stats.flush();
        long until = System.currentTimeMillis() + 5000;
        while (stats.contains(old) && System.currentTimeMillis() < until) Thread.sleep(20);
        assertFalse("looked through after the first save", stats.contains(old));
        assertEquals("the whole file read once", 1, stats.reads);

        for (int i = 0; i < 3; i++) {
            clock.credit(Stats.Item.of(c, "live"), 5000);
            Stats.flush();
        }
        Thread.sleep(300);
        assertEquals("not again the same day", 1, stats.reads);
        assertEquals("every save still made", 20_000L, Stats.channel(c));

        Stats.clearPending(); // a restore may bring back what no screen shows: looked through at the next save
        stats.edit().putLong(old, 60_000L).apply();
        clock.credit(Stats.Item.of(c, "live"), 5000);
        Stats.flush();
        until = System.currentTimeMillis() + 5000;
        while (stats.contains(old) && System.currentTimeMillis() < until) Thread.sleep(20);
        assertFalse(stats.contains(old));
    }

    // ---------------- bookmarks ----------------

    private static Video video(String id) {
        Video v = new Video();
        v.service = Service.TWITCH;
        v.id = id;
        v.title = "Stream " + id;
        return v;
    }

    private void watchedAt(String id, long at) throws Exception {
        app.file("progress").edit().putString("TWITCH:" + id, new JSONObject().put("pos", 60_000).put("dur", 3_600_000).put("at", at)
                .put("title", "Stream " + id).toString()).apply();
    }

    private int bookmarked() throws Exception {
        return new JSONObject(app.file("settings").getString("bookmarks", "{}")).length();
    }

    /**
     * Bookmarks of every stream ever bookmarked were kept for good, in the settings file that's read and saved whole.
     * Past 300 streams, bookmarking one more lets go of the stream watched longest ago: one gone from the watch
     * history first. Streams watched lately, and more bookmarks on a stream that has some, lose nothing.
     */
    @Test
    public void bookmarksOfStreamsWatchedLongAgoGoPastTheLimit() throws Exception {
        Store store = FakePrefs.store(app);
        assertEquals(300, Store.BOOKMARKED_STREAMS);
        for (int i = 0; i < 300; i++) {
            if (i != 7) watchedAt("v" + i, 1_000_000L + i); // v7 isn't in the watch history any more
            store.addBookmark(video("v" + i), 60_000L);
        }
        assertEquals(300, bookmarked());

        store.addBookmark(video("v5"), 120_000L); // one more on a stream that has some: nothing goes
        assertEquals(300, bookmarked());
        assertEquals(2, store.bookmarks(video("v5")).size());

        watchedAt("new1", 2_000_000L);
        store.addBookmark(video("new1"), 60_000L);
        assertEquals(300, bookmarked());
        assertTrue("gone from the history: first to go", store.bookmarks(video("v7")).isEmpty());
        assertEquals(1, store.bookmarks(video("new1")).size());

        watchedAt("new2", 2_000_001L);
        store.addBookmark(video("new2"), 60_000L);
        assertEquals(300, bookmarked());
        assertTrue("then the one watched longest ago", store.bookmarks(video("v0")).isEmpty());
        assertEquals(1, store.bookmarks(video("v1")).size());
        assertEquals(1, store.bookmarks(video("v299")).size());
        assertEquals(2, store.bookmarks(video("v5")).size());
    }
}

package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Chat stats' saves: the history list is read once and kept, a list the file already holds isn't written again, the
 * detail folder isn't looked through at every checkpoint, checkpoints come minutes apart, and a session's end hands its
 * counts over to be saved on the history's thread instead of copying them on the main one.
 */
public class ChatStatsSavingTest {
    private android.content.Context before;
    private File dir;

    @Before
    public void folders() throws Exception {
        before = Provider.app;
        dir = Files.createTempDirectory("chatstats-saving").toFile();
        Provider.app = new FakePrefs.App(dir);
        ChatStatsHistory.clear(); // nothing kept from another test
    }

    @After
    public void back() {
        ChatStatsHistory.clear();
        Provider.app = before;
    }

    private static JSONObject entry(long id, long savedAt) throws Exception {
        return new JSONObject().put("id", id).put("service", "Twitch").put("live", true).put("savedAt", savedAt)
                .put("data", new JSONObject().put("messages", 12));
    }

    private static JSONObject detail() throws Exception {
        return new JSONObject().put("chatters", new JSONObject().put("Demo", new JSONObject().put("messages", 12)));
    }

    private File index() {
        return new File(new File(dir, "files"), "chatstats_history.json");
    }

    private File details() {
        return new File(new File(dir, "files"), "chatstats");
    }

    private static void add(JSONObject e, JSONObject detail, int keep) {
        ChatStatsHistory.add(e, detail == null ? null : out -> out.write(detail.toString()), keep, 0, ChatStatsHistory.clearGeneration);
    }

    /** A checkpoint whose list is what the file holds already writes nothing (no write, no fsync). */
    @Test
    public void theSameListIsNotWrittenAgain() throws Exception {
        add(entry(1, 100), detail(), 5);
        add(entry(1, 100), null, 5); // marked as pointing at the detail last written: the list changed
        assertTrue(index().setLastModified(1_000_000L));
        add(entry(1, 100), null, 5); // nothing new
        assertEquals(1_000_000L, index().lastModified());
        add(entry(1, 200), null, 5); // a newer save: written
        assertNotEquals(1_000_000L, index().lastModified());
        assertEquals(200, new JSONArray(new String(Files.readAllBytes(index().toPath()), StandardCharsets.UTF_8)).getJSONObject(0).getLong("savedAt"));
    }

    /** The list is read and parsed once: a checkpoint works from what it kept, not from reading the file again. */
    @Test
    public void theListIsReadOnce() throws Exception {
        add(entry(1, 100), detail(), 5);
        // Only this class writes the file; something else written there behind its back isn't read again.
        Files.write(index().toPath(), new JSONArray().put(entry(7, 50)).toString().getBytes(StandardCharsets.UTF_8));
        add(entry(2, 300), null, 5);
        JSONArray all = ChatStatsHistory.all();
        assertEquals(2, all.length());
        assertEquals(2, all.getJSONObject(0).getLong("id"));
        assertEquals(1, all.getJSONObject(1).getLong("id"));
        assertEquals(2, ChatStatsHistory.count());
        // What's handed out is a copy: changing it doesn't change what's kept.
        all.remove(0);
        assertEquals(2, ChatStatsHistory.all().length());
    }

    /**
     * The detail folder is looked through once; after that only the files the list stops naming are deleted, so a
     * checkpoint that keeps the same files never lists the folder.
     */
    @Test
    public void aCheckpointDoesNotListTheDetailFolder() throws Exception {
        add(entry(1, 100), detail(), 2);
        assertTrue(new File(details(), "1.json").exists());
        File stray = new File(details(), "stray.json");
        Files.write(stray.toPath(), "{}".getBytes(StandardCharsets.UTF_8));
        add(entry(1, 150), null, 2); // the index alone: the same detail file
        assertTrue(stray.exists());
        add(entry(1, 160), detail(), 2); // the detail into the other file: the old one goes
        assertTrue(new File(details(), "1.alt.json").exists());
        assertFalse(new File(details(), "1.json").exists());
        add(entry(2, 200), detail(), 2);
        add(entry(3, 300), detail(), 2); // only two kept: the oldest one's detail goes too
        assertFalse(new File(details(), "1.alt.json").exists());
        assertTrue(new File(details(), "2.json").exists());
        assertTrue(new File(details(), "3.json").exists());
    }

    /** Clearing forgets the kept list too; a history that can't be read is still never written over. */
    @Test
    public void clearingForgetsAndAnUnreadableListIsLeftAlone() throws Exception {
        add(entry(1, 100), detail(), 5);
        ChatStatsHistory.clear();
        assertEquals(0, ChatStatsHistory.count());
        assertEquals(0, ChatStatsHistory.all().length());
        add(entry(2, 200), detail(), 5);
        assertEquals(1, ChatStatsHistory.count());
        assertEquals(2, ChatStatsHistory.all().getJSONObject(0).getLong("id"));
        ChatStatsHistory.clear();
        Files.write(index().toPath(), "not a list at all".getBytes(StandardCharsets.UTF_8));
        add(entry(3, 300), detail(), 5);
        assertEquals("not a list at all", new String(Files.readAllBytes(index().toPath()), StandardCharsets.UTF_8));
        assertEquals(0, ChatStatsHistory.count());
    }

    /**
     * Checkpoints come minutes apart, and the app going to the background saves at once, the detail too: told by the
     * screen's own to-background hook (no Sidestream screen shows), not by its screen merely being covered by another of
     * Sidestream's (no lifecycle listener of its own); closing a stream still saves through stop().
     */
    @Test
    public void checkpointsAreSpacedAndTheBackgroundSavesAtOnce() throws Exception {
        assertTrue(ChatStats.CHECKPOINT_MS >= 5 * 60_000L);
        assertTrue(ChatStats.CHECKPOINT_MS < ChatStats.DETAIL_EVERY_MS);
        String s = Sources.main("ChatStats");
        assertTrue(Sources.method(s, "private void scheduleCheckpoint() {").contains("main.postDelayed(checkpoint, CHECKPOINT_MS)"));
        assertFalse(s.contains("ActivityLifecycleCallbacks"));
        assertFalse(s.contains("onActivityStopped"));
        ScreensTest.inOrder(Sources.method(s, "    void flush() {"), "main.removeCallbacks(checkpoint);",
                "if (!checkpointPending) return;", "save(false, true);");
        ScreensTest.inOrder(Sources.method(s, "    void stop() {"), "endSession();");
        ScreensTest.inOrder(Sources.method(s, "    private void endSession() {"), "save(true, false);");
        // The one screen streams (and so chat stats) live on: every pane's stats are saved as the app leaves the screen.
        assertTrue(Sources.main("MultiView").contains("class MultiView extends Activity implements StreamView.Host, App.Background {"));
        ScreensTest.inOrder(Sources.method(Sources.main("MultiView"), "    public void toBackground() {"),
                "if (started) return;", "for (Pane p : panes) {", "ChatStats stats = p.s.chatStatsView();", "if (stats != null) stats.flush();");
        for (java.io.File f : Sources.mainFiles())
            if (!f.getName().equals("MultiView.java") && !f.getName().equals("StreamView.java"))
                assertFalse(f.getName() + " hosts streams, so it would need to save their chat stats too",
                        Sources.text(f).contains("implements StreamView.Host"));
    }

    /**
     * A session's end hands its counts over as they are and starts empty ones; the detail is made from them on the
     * history's thread, not on the main one as the next stream starts.
     */
    @Test
    public void aSessionsEndHandsItsCountsOver() throws Exception {
        String s = Sources.main("ChatStats");
        ScreensTest.inOrder(Sources.method(s, "private java.util.function.Supplier<Snapshot> snapshot(boolean handOver) {"),
                "Map<String, Who> who = chatters;", "chatters = new HashMap<>();", "emotes = new HashMap<>();",
                "minutes = new HashMap<>();", "emoteUrl = new HashMap<>();", "return () -> new Snapshot(mask, who, used, mins, pics, ids);");
        String save = Sources.method(s, "private void save(boolean ending, boolean withDetail) {");
        ScreensTest.inOrder(save, "ending ? snapshot(true) : null", "ChatStatsHistory.worker.execute(() -> {", "atEnd.get()");
        assertFalse(save.contains("new Snapshot("));
        assertEquals(1, Sources.count(save, "atEnd.get()"));
    }

    /** What's saved of each chatter, emote and minute: the same whichever way the counts got to the history's thread. */
    @Test
    public void theDetailSavesEveryCount() throws Exception {
        Map<String, ChatStats.Who> who = new HashMap<>();
        ChatStats.Who ann = new ChatStats.Who("Ann");
        ann.n = 3;
        ann.roles = ChatStats.SUB | ChatStats.OG; // OG isn't one of this service's roles
        who.put("ann", ann);
        ChatStats.Who bob = new ChatStats.Who("bob");
        bob.n = 1;
        who.put("bob", bob);
        Map<String, int[]> emotes = new HashMap<>();
        emotes.put("Kappa", new int[]{2});
        emotes.put("hi", new int[]{5});
        Map<Long, int[]> minutes = new HashMap<>();
        minutes.put(29_000_000L, new int[]{4});
        Map<String, String> pictures = new HashMap<>();
        pictures.put("Kappa", "https://p/kappa");
        ChatStats.Snapshot snap = new ChatStats.Snapshot(ChatStats.SUB | ChatStats.MOD, who, emotes, minutes, pictures, new JSONArray().put("x1"));
        // Counting goes on in the maps it was made from (a checkpoint's): what it holds stays as it was.
        ann.n = 99;
        emotes.get("Kappa")[0] = 99;
        minutes.put(29_000_001L, new int[]{1});
        pictures.put("hi", "https://p/hi");
        java.io.StringWriter text = new java.io.StringWriter();
        snap.write(text);
        JSONObject d = new JSONObject(text.toString());
        JSONObject c = d.getJSONObject("chatters");
        assertEquals(2, c.length());
        assertEquals(3, c.getJSONObject("Ann").getInt("messages"));
        assertEquals("[\"subscribers\"]", c.getJSONObject("Ann").getJSONArray("roles").toString());
        assertEquals(1, c.getJSONObject("bob").getInt("messages"));
        assertFalse(c.getJSONObject("bob").has("roles"));
        assertEquals(2, d.getJSONObject("emotes").getInt("Kappa"));
        assertEquals(5, d.getJSONObject("emotes").getInt("hi"));
        assertEquals("{\"Kappa\":\"https://p/kappa\"}", d.getJSONObject("emote_pictures").toString());
        assertEquals("{\"29000000\":4}", d.getJSONObject("minutes").toString());
        assertEquals("[\"x1\"]", d.getJSONArray("support_ids").toString());
        assertEquals("nothing else in it", 5, d.length());
    }

    /**
     * The detail is written out chatter by chatter (never held whole as a tree or a text), and read
     * back the same: names with quotes, several roles, no one at all.
     */
    @Test
    public void theDetailIsWrittenOutAndReadBack() throws Exception {
        Map<String, ChatStats.Who> who = new HashMap<>();
        ChatStats.Who odd = new ChatStats.Who("O\"dd\\ é😀");
        odd.n = 2;
        odd.roles = ChatStats.SUB | ChatStats.MOD | ChatStats.SUPPORTER;
        who.put("odd", odd);
        ChatStats.Snapshot snap = new ChatStats.Snapshot(-1, who, new HashMap<>(), new HashMap<>(), new HashMap<>(), new JSONArray());
        Channel c = TestChannels.live(Service.TWITCH, "demo", 0);
        c.liveVideoId = "v";
        ChatStatsHistory.add(entry(1, 100).put("videoId", "v").put("channelId", c.id), snap::write, 5, 0, ChatStatsHistory.clearGeneration);
        ChatStats.SavedChatters back = new ChatStats.SavedChatters(ChatStatsHistory.earlier(Service.TWITCH, c, null, 9)[1]);
        assertArrayEquals(new String[]{"O\"dd\\ é😀"}, back.names);
        assertArrayEquals(new String[]{"o\"dd\\ é😀"}, back.keys);
        assertArrayEquals(new int[]{2}, back.counts);
        assertArrayEquals(new int[]{odd.roles}, back.roles);
        java.io.StringWriter none = new java.io.StringWriter();
        new ChatStats.Snapshot(-1, new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>(), new JSONArray()).write(none);
        assertEquals(0, new JSONObject(none.toString()).getJSONObject("chatters").length());
        assertEquals(0, new ChatStats.SavedChatters(null).names.length);
        // Each name and role is made out before the lock is taken: the panel and the chat's reader wait on it.
        String merge = Sources.method(Sources.main("ChatStats"), "    private void merge(JSONObject e, JSONObject detail, SavedChatters who) {");
        assertFalse(merge.contains("toLowerCase(") || merge.contains("ROLE_") || merge.contains("optJSONArray(\"roles\")"));
        // Never the whole of it in memory as a tree or a text.
        assertTrue(Sources.main("ChatStats").contains("ChatStatsHistory.add(e, snapshot == null ? null : snapshot::write, keep, replaces, generation);"));
    }

    /** A detail that can't be written whole leaves the saved one, and the list, as they were, and nothing half-written. */
    @Test
    public void aDetailCutShortLeavesTheSavedOne() throws Exception {
        add(entry(1, 100), detail(), 5);
        ChatStatsHistory.add(entry(1, 200), out -> {
            out.write("{\"chatters\":{");
            throw new java.io.IOException("disk full");
        }, 5, 0, ChatStatsHistory.clearGeneration);
        byte[] piece = new byte[1 << 20];
        java.util.Arrays.fill(piece, (byte) ' ');
        String mb = new String(piece, StandardCharsets.US_ASCII);
        ChatStatsHistory.add(entry(1, 300), out -> { // more than is ever read back
            for (int i = 0; i < 33; i++) out.write(mb);
        }, 5, 0, ChatStatsHistory.clearGeneration);
        assertEquals(100, ChatStatsHistory.all().getJSONObject(0).getLong("savedAt"));
        assertArrayEquals(new String[]{"1.json"}, details().list());
        assertEquals(detail().toString(), new String(Files.readAllBytes(new File(details(), "1.json").toPath()), StandardCharsets.UTF_8));
    }

    // ---------------- counting, and what's saved of it ----------------

    private static ChatStats counting(Store store, Service service, boolean replay) throws Exception {
        ChatStats cs = HiddenChatterNoWayAroundTest.counting(store, service, replay);
        HiddenChatterNoWayAroundTest.set(cs, "earlier", new JSONArray());
        HiddenChatterNoWayAroundTest.set(cs, "reading", new ChatStats.Clock());
        HiddenChatterNoWayAroundTest.set(cs, "leastLag", Long.MAX_VALUE);
        HiddenChatterNoWayAroundTest.set(cs, "paceSec", -1L);
        HiddenChatterNoWayAroundTest.set(cs, "roleCount", new int[10]); // one for each role
        HiddenChatterNoWayAroundTest.set(cs, "checkpointPending", true); // no timers here: saved by hand
        return cs;
    }

    private static Object get(ChatStats cs, String field) throws Exception {
        return HiddenChatterNoWayAroundTest.get(cs, field);
    }

    private static Object call(ChatStats cs, String method, Class<?>[] types, Object... args) throws Exception {
        java.lang.reflect.Method m = ChatStats.class.getDeclaredMethod(method, types);
        m.setAccessible(true);
        return m.invoke(cs, args);
    }

    /** Saves with the detail, as going to the background does, and gives back the newest entry. */
    private static JSONObject saved(ChatStats cs) throws Exception {
        call(cs, "save", new Class<?>[]{boolean.class, boolean.class}, false, true);
        ChatStatsHistory.worker.submit(() -> { }).get();
        return ChatStatsHistory.all().optJSONObject(0);
    }

    private Store store(boolean collecting) {
        Store store = FakePrefs.store(Provider.app);
        store.setChatStatsKeep(5);
        store.setChatStats(collecting);
        return store;
    }

    private static Video video() {
        Video v = new Video();
        v.service = Service.KICK;
        v.id = "past1";
        v.channelLogin = v.channelId = v.channelName = "demo";
        v.title = "A long night";
        v.startedAt = START;
        return v;
    }

    private static final long START = 1_765_000_000_000L;

    /** A stream that ends (its service then answers "offline", with no title or start) is still saved as what it was. */
    @Test
    public void aStreamThatEndedKeepsItsTitleAndStart() throws Exception {
        ChatStats cs = counting(store(true), Service.KICK, false);
        Channel on = TestChannels.live(Service.KICK, "demo", 0), off = TestChannels.live(Service.KICK, "demo", 0);
        on.liveTitle = "A long night";
        on.liveStartedAt = START;
        off.live = false;
        cs.live(on);
        for (int i = 0; i < 25; i++) cs.message("Demo" + i, 0, 0);
        cs.live(off);
        JSONObject e = saved(cs);
        assertEquals("A long night", e.getString("title"));
        assertEquals(START, e.getLong("streamStart"));
        assertTrue(e.getLong("streamLength") > 0);
    }

    /** Kick's and Vaughn's chats go by the channel: its next broadcast, in the same open view, starts a session of its own. */
    @Test
    public void theNextBroadcastStartsOver() throws Exception {
        Channel a = new Channel(), b = new Channel();
        a.service = b.service = Service.KICK;
        a.liveStartedAt = START;
        b.liveStartedAt = START + 60_000;
        assertFalse("the same start, told a little differently", ChatStatsHistory.anotherBroadcast(a, b));
        b.liveStartedAt = START + 3 * 3_600_000;
        assertTrue(ChatStatsHistory.anotherBroadcast(a, b));
        b.liveStartedAt = 0;
        assertFalse("not known", ChatStatsHistory.anotherBroadcast(a, b));
        a.service = b.service = Service.VAUGHN;
        a.liveVideoId = b.liveVideoId = "demo"; // the channel's name, not the stream's
        b.liveStartedAt = START + 3 * 3_600_000;
        assertTrue(ChatStatsHistory.anotherBroadcast(a, b));
        a.service = b.service = Service.RUMBLE;
        assertFalse("the same video", ChatStatsHistory.anotherBroadcast(a, b));
        a.service = b.service = Service.TWITCH;
        b.liveStartedAt = START;
        b.liveVideoId = "another";
        assertTrue("Twitch says which stream it is", ChatStatsHistory.anotherBroadcast(a, b));
        ScreensTest.inOrder(Sources.method(Sources.main("ChatStats"), "    synchronized void live(Channel c) {"),
                "ChatStatsHistory.anotherBroadcast(channel, c)) reset(c.service, false);", "channel = c;", "retryLive();");
    }

    /** A past stream opened with collecting off, then switched on (from the phone, say), is saved like any other. */
    @Test
    public void aPastStreamSwitchedOnLaterIsSaved() throws Exception {
        Store store = store(false);
        ChatStats cs = counting(store, Service.KICK, true);
        cs.past(video(), null);
        assertEquals("nothing looked up while it's off", false, get(cs, "pastBegun"));
        cs.message("Early", 0, START + 1000);
        store.setChatStats(true);
        call(cs, "beginPast", new Class<?>[0]);
        for (int i = 0; i < 25; i++) cs.message("Demo" + i, 0, START + 60_000 + i * 1000);
        ChatStatsHistory.worker.submit(() -> { }).get(); // no earlier session: counted once that's known
        JSONObject e = saved(cs);
        assertEquals("past1", e.getString("videoId"));
        assertEquals("A long night", e.getString("title"));
        assertEquals(25, e.getJSONObject("data").getInt("messages"));
        assertEquals(24_000, e.getLong("counted"));
        String listener = Sources.main("ChatStats");
        listener = listener.substring(listener.indexOf("OnSharedPreferenceChangeListener prefs = "));
        ScreensTest.inOrder(listener, "\"chatStats\".equals(key)", "clock();", "beginPast();", "sync();", "onSwitched.run();");
    }

    /** Lines that come before the history has said what was watched before wait for it: none counts twice, none is lost. */
    @Test
    public void linesWaitForTheEarlierSession() throws Exception {
        Store store = store(true);
        ChatStats first = counting(store, Service.TWITCH, true);
        Video v = video();
        v.service = Service.TWITCH;
        first.past(v, null);
        for (int i = 0; i < 30; i++) first.message("Demo", ChatStats.VIP, START + i * 1000);
        ChatStatsHistory.worker.submit(() -> { }).get();
        saved(first);

        ChatStats again = counting(store, Service.TWITCH, true);
        HiddenChatterNoWayAroundTest.set(again, "sessionStart", 2L);
        HiddenChatterNoWayAroundTest.set(again, "waiting", new java.util.ArrayList<Runnable>()); // asked, not answered yet
        java.util.List<Emotes.Part> kappa = java.util.Collections.singletonList(new Emotes.Part("Kappa", "https://p/kappa"));
        for (long at : new long[]{START + 20_000, START + 40_000}) { // counted last time, and new
            Support.countPage(again, "Demo", "Demo subscribed at Tier 1.", at, kappa, java.util.Collections.singleton("cheer"));
            again.message("Demo", ChatStats.VIP, at);
            again.emotes(kappa);
        }
        assertEquals(0L, get(again, "messages"));
        JSONObject[] found = ChatStatsHistory.earlier(Service.TWITCH, null, v, 2);
        assertNotNull(found);
        call(again, "answered", new Class<?>[]{long.class, long.class, JSONObject[].class, ChatStats.SavedChatters.class},
                2L, ChatStatsHistory.clearGeneration, found, new ChatStats.SavedChatters(found[1]));
        assertEquals("30 before, one new", 31L, get(again, "messages"));
        assertEquals(1L, get(again, "subs"));
        assertEquals(1, ((int[]) ((Map<?, ?>) get(again, "emotes")).get("Kappa"))[0]);
        assertEquals(31, ((ChatStats.Who) get(again, "leader")).n);
        assertEquals("one VIP, by the role as saved", 1, ((int[]) get(again, "roleCount"))[2]);
        again.message("Demo", 0, START + 41_000); // from now on as they come
        assertEquals(32L, get(again, "messages"));
        // The real lookup makes them wait, and always answers.
        String stitch = Sources.method(Sources.main("ChatStats"), "    private void stitch(Channel c, Video v) {");
        ScreensTest.inOrder(stitch, "waiting = new ArrayList<>();", "ChatStatsHistory.worker.execute(", "ChatStatsHistory.earlier(",
                "new SavedChatters(found[1])", "} finally {", "answered(session, generation, found, who)");
    }

    /**
     * Lines read back after a drop come all at once, minutes late: they count in the minute they were said, and are no
     * busy moment now. The service's clock needn't be this device's.
     */
    @Test
    public void linesReadBackLateAreNoPeak() throws Exception {
        long skew = 7_200_000, now = System.currentTimeMillis() + skew;
        ChatStats cs = counting(store(true), Service.KICK, false);
        for (int i = 0; i < 10; i++) cs.message("Demo", 0, now - i * 1000); // as its list brings them
        for (int i = 0; i < 200; i++) cs.message("Demo", 0, now - 300_000 + i * 1000); // five minutes ago up to 101 s ago
        assertEquals(210L, get(cs, "messages"));
        assertEquals(10, call(cs, "minute", new Class<?>[0]));
        cs.message("Demo", 0, now - 40_000); // less than a minute late: its own second of it
        int[] sec = (int[]) get(cs, "perSec");
        long paceSec = (Long) get(cs, "paceSec");
        assertEquals(11, call(cs, "minute", new Class<?>[0]));
        int at = 0;
        for (int back = 38; back <= 42; back++) at += sec[(int) ((paceSec - back) % 60)];
        assertEquals(1, at);
        Map<?, ?> minutes = (Map<?, ?>) get(cs, "minutes");
        for (Object minute : minutes.keySet()) assertTrue((Long) minute <= now / 60_000 && (Long) minute >= (now - 300_000) / 60_000);
        assertTrue("spread over the minutes they were said in", minutes.size() >= 4);
        assertEquals("a live stream has no place in a replay", 0L, get(cs, "spanFrom"));
        String live = Sources.main("LiveChat");
        assertTrue("Rumble", live.contains("false, J.utc(J.str(m, \"time\")));"));
        assertTrue("Odysee", live.contains("kind[0], null, false, m.optLong(\"timestamp\") * 1000);"));
    }

    /**
     * The TV slept through five minutes of chat, which is read back at once as it wakes: no busy moment either. Its
     * running time stood still meanwhile, so lateness goes by the clock that didn't.
     */
    @Test
    public void linesReadBackAfterSleepAreNoPeak() throws Exception {
        long now = System.currentTimeMillis();
        ChatStats cs = counting(store(true), Service.KICK, false);
        for (int i = 0; i < 10; i++) cs.message("Demo", 0, now - i * 1000);
        assertEquals(10, call(cs, "minute", new Class<?>[0]));
        android.os.SystemClock.slept += 300_000;
        try {
            now += 300_000;
            for (int i = 0; i < 200; i++) cs.message("Demo", 0, now - 300_000 + i * 1000); // said while it slept, oldest first
            assertEquals(210L, get(cs, "messages"));
            assertEquals("only what was said before it slept", 10, call(cs, "minute", new Class<?>[0]));
            cs.message("Demo", 0, now); // and chat goes on
            assertEquals(11, call(cs, "minute", new Class<?>[0]));
        } finally {
            android.os.SystemClock.slept -= 300_000;
        }
        assertEquals(1, Sources.count(Sources.main("ChatStats"), "late(SystemClock.elapsedRealtime() - at)"));
    }

    /**
     * A sub or cheer asked about just as the history answers: it was told yes only because nothing was known yet, so it
     * is asked about again before it counts. One from a part counted last time doesn't count twice.
     */
    @Test
    public void supportAskedAboutAsTheHistoryAnswersIsAskedAgain() throws Exception {
        Store store = store(true);
        ChatStats first = counting(store, Service.TWITCH, true);
        Video v = video();
        v.service = Service.TWITCH;
        first.past(v, null);
        for (int i = 0; i < 30; i++) first.message("Demo", 0, START + i * 1000);
        ChatStatsHistory.worker.submit(() -> { }).get();
        saved(first);
        JSONObject[] found = ChatStatsHistory.earlier(Service.TWITCH, null, v, 2);
        assertNotNull(found);
        for (boolean sub : new boolean[]{true, false}) {
            ChatStats again = counting(store, Service.TWITCH, true);
            HiddenChatterNoWayAroundTest.set(again, "sessionStart", 2L);
            HiddenChatterNoWayAroundTest.set(again, "waiting", new java.util.ArrayList<Runnable>());
            assertTrue("not known yet", again.counts(START + 20_000)); // counted last time
            call(again, "answered", new Class<?>[]{long.class, long.class, JSONObject[].class, ChatStats.SavedChatters.class},
                    2L, ChatStatsHistory.clearGeneration, found, new ChatStats.SavedChatters(found[1]));
            if (sub) again.notice("sub", 0, "1000");
            else again.bits(100);
            assertEquals(0L, get(again, "subs"));
            assertEquals(0L, get(again, "bits"));
            assertTrue(again.counts(START + 40_000)); // new
            if (sub) again.notice("sub", 0, "1000");
            else again.bits(100);
            assertEquals(sub ? 1L : 0L, get(again, "subs"));
            assertEquals(sub ? 0L : 100L, get(again, "bits"));
            // live chat's own, with no question before them, count as ever
            again.bits(5);
            assertEquals(sub ? 5L : 105L, get(again, "bits"));
        }
    }

    /** What was skipped over in a replay isn't time watched, however short. */
    @Test
    public void aSkipIsNotTimeWatched() throws Exception {
        ChatStats cs = counting(store(true), Service.KICK, true);
        cs.message("Demo", 0, START + 10_000);
        cs.message("Demo", 0, START + 12_000);
        cs.jumped();
        cs.message("Demo", 0, START + 90_000);
        cs.message("Demo", 0, START + 93_000);
        assertEquals(5000L, get(cs, "covered"));
    }

    /** Chat can show with collecting off: that time isn't counted. */
    @Test
    public void timeWithCollectingOffIsNotCounted() throws Exception {
        Store store = store(true);
        ChatStats cs = counting(store, Service.KICK, false);
        ChatStats.Clock clock = (ChatStats.Clock) get(cs, "reading");
        long later = android.os.SystemClock.uptimeMillis() + 3_600_000;
        cs.reading(true);
        assertTrue(clock.total(later) >= 3_500_000);
        store.setChatStats(false);
        call(cs, "clock", new Class<?>[0]);
        assertTrue("stopped", clock.total(later) < 60_000);
        store.setChatStats(true);
        call(cs, "clock", new Class<?>[0]);
        assertTrue("goes on", clock.total(later) >= 3_500_000);
        cs.reading(false);
        call(cs, "clock", new Class<?>[0]);
        assertTrue("chat isn't read", clock.total(later) < 60_000);
    }

    /** With its screen away (Home, another screen over it) the panel isn't made again every 2 s; back, it's up to date at once. */
    @Test
    public void thePanelRestsWhileItsScreenIsAway() throws Exception {
        String s = Sources.main("ChatStats");
        ScreensTest.inOrder(s, "private final Runnable tick = new Runnable() {", "if (away || !shown() || a.isFinishing()) return;", "refreshViewers();", "render();", "main.postDelayed(this, TICK_MS);");
        ScreensTest.inOrder(Sources.method(s, "    void pause() {"), "away = true;", "main.removeCallbacks(tick);");
        ScreensTest.inOrder(Sources.method(s, "    void resume() {"), "if (!away) return;", "away = false;", "main.removeCallbacks(tick);", "tick.run();");
        for (String player : new String[]{"NativeStream", "WebStream"}) {
            String p = Sources.main(player);
            assertTrue(player, Sources.method(p, "    void pause() {").contains("        health.suspend();\n        chatStats.pause();\n"));
            assertTrue(player, Sources.method(p, "    void resume() {").contains("        chatStats.resume();\n"));
        }
    }
}

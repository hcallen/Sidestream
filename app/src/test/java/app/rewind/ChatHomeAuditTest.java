package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * An audit of chat, Chat stats, Stats and Home (2027-01-01): lines shown twice, chatters not saved, the highlight lost
 * as Home's rows are put in another order, and the like. What needs Android's views or a live chat reads the source.
 */
public class ChatHomeAuditTest {
    private static final long START = 1_765_000_000_000L;
    private android.content.Context before;
    private FakePrefs.App app;

    @Before
    public void folders() throws Exception {
        before = Provider.app;
        Provider.app = app = new FakePrefs.App(Files.createTempDirectory("chat-home-audit").toFile());
        ChatStatsHistory.clear();
        Stats.clearPending();
    }

    @After
    public void back() {
        ChatStatsHistory.clear();
        Stats.clearPending();
        Provider.app = before;
    }

    private static Field field(Class<?> of, String name) throws Exception {
        Field f = of.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    // ---------------- chat ----------------

    private static JSONObject comment(String id, long at, boolean pinned) throws Exception {
        return new JSONObject().put("comment_id", id).put("timestamp", at).put("is_pinned", pinned);
    }

    private static boolean shows(LiveChat chat, JSONObject comment) throws Exception {
        java.lang.reflect.Method m = LiveChat.class.getDeclaredMethod("odyseeNew", JSONObject.class, int.class);
        m.setAccessible(true);
        return (Boolean) m.invoke(chat, comment, 0);
    }

    /** Odysee lists its pinned comments every time: an old one isn't a new line again once 500 others came after it. */
    @Test
    public void anOldPinnedCommentIsNoNewLine() throws Exception {
        LiveChat chat = HiddenChatterNoWayAroundTest.blank(LiveChat.class);
        field(LiveChat.class, "seen").set(chat, new Seen(LiveChat.SEEN_LINES));
        JSONObject pin = comment("pin", 100, true);
        assertTrue("on joining it shows where it was said", shows(chat, pin));
        for (int i = 0; i < LiveChat.SEEN_LINES + 10; i++) assertTrue(shows(chat, comment("c" + i, 200 + i, false)));
        assertFalse("forgotten by now, and still no new line", shows(chat, pin));
        assertFalse("an older one, pinned later", shows(chat, comment("older", 150, true)));
        assertTrue("one just said and pinned at once", shows(chat, comment("new", 9000, true)));
        assertTrue("one that isn't pinned shows, however late it comes", shows(chat, comment("late", 8000, false)));
        String live = Sources.main("LiveChat");
        ScreensTest.inOrder(Sources.method(live, "    private void runOdysee("), "odyseePinned(list);", "pinned(J.str(pin, \"comment_id\")", "!odyseeNew(m, myGen)", "post(user,");
        ScreensTest.inOrder(Sources.method(live, "    private void startNative("), "seen.clear();", "odyseeNewest = 0;", "} else showWaiting();");
    }

    /** The lines YouTube's page had before the last 40 are passed over on joining: marked seen, or the page loaded again would bring them. */
    @Test
    public void youTubesPassedOverLinesAreSeen() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("LiveChat"), "    private void runYouTube("),
                "for (int i = 0; i < arr.length(); i++) {", "if (!firstTime(J.str(m, \"id\"), myGen) || i < skip) continue;", "cs.youTube(m, 0);", "post(line.user,");
    }

    /** A stream closed while Rumble's page was read: its chat isn't registered after it let go of its pictures. */
    @Test
    public void aClosedRumbleChatIsNotRegistered() throws Exception {
        String live = Sources.main("LiveChat");
        ScreensTest.inOrder(Sources.method(live, "    private void runRumble("), "RumbleProvider.chatId(", "synchronized (seen) {",
                "if (myGen != gen) return;", "Emotes.preload(Service.RUMBLE, chatId, this);\n                }");
        ScreensTest.inOrder(Sources.method(live, "    void release() {"), "nextGen();", "Emotes.release(this);");
        ScreensTest.inOrder(Sources.method(live, "    private int nextGen() {"), "synchronized (seen) {", "return ++gen;");
        // The others register as they're shown, on the main thread, where they're closed too.
        assertEquals(3, Sources.count(live, "Emotes.preload("));
        assertEquals(2, Sources.count(Sources.method(live, "    void show(Channel c, boolean here) {"), "Emotes.preload("));
    }

    /** YouTube's chat page belongs in its stream's view, also when its panel is in multi-view's chat column as it's made. */
    @Test
    public void theChatPageGoesInItsStreamsView() throws Exception {
        String live = Sources.main("LiveChat");
        ScreensTest.inOrder(Sources.method(live, "    void attach("), "pane = outer;", "pageAt = outer.getChildCount();", "outer.addView(nativePanel,");
        String make = Sources.method(live, "    private void makePage() {");
        assertTrue(make.contains("pane.addView(web, Math.min(pageAt, pane.getChildCount()),"));
        assertFalse(make.contains("nativePanel.getParent()"));
    }

    /** Joining a Kick chat asks Kick about the channel once, for its feed, its 7TV emotes and its badges; a failure isn't kept. */
    @Test
    public void joiningAKickChatAsksAboutItsChannelOnce() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        JSONObject page = new JSONObject().put("id", 7).put("user_id", 8).put("chatroom", new JSONObject().put("id", 9))
                .put("subscriber_badges", new JSONArray().put(new JSONObject().put("months", 1))).put("livestream", new JSONObject());
        Cached.Fetch<JSONObject> kick = () -> {
            if (asked.incrementAndGet() == 1) throw new IOException("made up");
            return page;
        };
        assertThrows(IOException.class, () -> KickSupport.channel("audit-demo", kick));
        for (int i = 0; i < 3; i++) {
            JSONObject o = KickSupport.channel("audit-demo", kick);
            assertEquals(7, o.getLong("id"));
            assertEquals(8, o.getLong("user_id"));
            assertEquals(9, o.getJSONObject("chatroom").getLong("id"));
            assertEquals(1, o.getJSONArray("subscriber_badges").length());
            assertFalse("only what joining needs is kept", o.has("livestream"));
        }
        assertEquals("the failed one, and one for all three", 2, asked.get());
        String emotes = Sources.main("Emotes");
        assertEquals("7TV's, and the badges", 2, Sources.count(emotes, "KickSupport.channel(slug)"));
        assertFalse(emotes.contains("/api/v2/channels/"));
        assertEquals(1, Sources.count(Sources.main("KickSupport"), "/api/v2/channels/"));
        assertTrue(Sources.method(Sources.main("KickSupport"), "    private void run() {").contains("JSONObject o = channel(slug);"));
        ScreensTest.inOrder(Sources.method(Sources.main("KickSupport"), "    private void run() {"), "if (room == 0 || channel == 0) {", "CHANNELS.forget(slug);", "throw new java.io.IOException(");
    }

    /** An event's data is read in one place, and an unreadable one is passed over. */
    @Test
    public void kicksEventDataIsReadInOnePlace() throws Exception {
        assertNull(KickSupport.parse("App\\Events\\SubscriptionEvent", "not json"));
        assertEquals(1, Sources.count(Sources.main("KickSupport"), "new JSONObject(String.valueOf(data))"));
        assertFalse("follows are put by service in one place too", Sources.main("MainActivity").contains(" byService("));
    }

    // ---------------- Chat stats ----------------

    private static void save(ChatStats cs, boolean withDetail) throws Exception {
        java.lang.reflect.Method m = ChatStats.class.getDeclaredMethod("save", boolean.class, boolean.class);
        m.setAccessible(true);
        m.invoke(cs, false, withDetail);
        ChatStatsHistory.worker.submit(() -> { }).get();
    }

    private static Video video() {
        Video v = new Video();
        v.service = Service.TWITCH;
        v.id = "past1";
        v.channelLogin = v.channelId = v.channelName = "demo";
        v.startedAt = START;
        return v;
    }

    /** A session of the past stream above, with 30 lines from {@code who}, a second apart from {@code from} on. */
    private static ChatStats watched(Store store, Video v, long session, String who, long from) throws Exception {
        ChatStats cs = ChatStatsSavingTest.counting(store, Service.TWITCH, true);
        HiddenChatterNoWayAroundTest.set(cs, "sessionStart", session);
        HiddenChatterNoWayAroundTest.set(cs, "crunchFor", v);
        for (int i = 0; i < 30; i++) cs.message(who, 0, from + i * 1000);
        return cs;
    }

    private static JSONObject savedChatters(Video v) throws Exception {
        return ChatStatsHistory.earlier(Service.TWITCH, null, v, 99)[1].getJSONObject("chatters");
    }

    /** After a save with the counts alone, leaving the app still writes who chatted since the last whole one. */
    @Test
    public void whoChattedSinceTheLastWholeSaveIsOwed() throws Exception {
        Video v = video();
        ChatStats cs = watched(ChatStatsSavingTest.store(true), v, 1, "Ann", START);
        save(cs, false);
        assertEquals("a session's first save is whole", false, HiddenChatterNoWayAroundTest.get(cs, "detailOwed"));
        cs.message("Bob", 0, START + 60_000);
        save(cs, false);
        assertFalse("minutes later, only the counts", savedChatters(v).has("Bob"));
        assertEquals(true, HiddenChatterNoWayAroundTest.get(cs, "detailOwed"));
        save(cs, true); // as flush() does then (its condition: ChatStatsSavingTest)
        assertTrue(savedChatters(v).has("Bob"));
        assertEquals("nothing more to write on leaving again", false, HiddenChatterNoWayAroundTest.get(cs, "detailOwed"));
    }

    /** A ban, a timeout or a deleted message is something new to save, as a message is. */
    @Test
    public void removalsAreSavedToo() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("ChatStats"), "    synchronized void removal(String label) {"), "scheduleCheckpoint();", "timeouts++;");
    }

    /** Earlier sessions found after this one's first save: the save that takes their entry's place has their chatters. */
    @Test
    public void earlierChattersAreSavedBeforeTheirEntryGoes() throws Exception {
        Store store = ChatStatsSavingTest.store(true);
        Video v = video();
        save(watched(store, v, 1, "Ann", START), true);
        JSONObject[] found = ChatStatsHistory.earlier(Service.TWITCH, null, v, 2);
        ChatStats again = watched(store, v, 2, "Bob", START + 60_000);
        save(again, false); // its first: whole
        assertEquals(2, ChatStatsHistory.count());
        java.lang.reflect.Method answered = ChatStats.class.getDeclaredMethod("answered", long.class, long.class, JSONObject[].class, ChatStats.SavedChatters.class);
        answered.setAccessible(true);
        assertEquals(true, answered.invoke(again, 2L, ChatStatsHistory.clearGeneration, found, new ChatStats.SavedChatters(found[1])));
        save(again, false);
        assertEquals("one entry for both", 1, ChatStatsHistory.count());
        assertEquals(30, savedChatters(v).getJSONObject("Ann").getInt("messages"));
        assertEquals(30, savedChatters(v).getJSONObject("Bob").getInt("messages"));
    }

    /** A panel whose rows say the same still takes another width, and a picture that has come since. */
    @Test
    public void thePanelTakesAnotherWidthWithTheSameRows() throws Exception {
        int[] room = {100};
        InfoPanel panel = new InfoPanel(null, null, () -> room[0]);
        field(InfoPanel.class, "builtSp").set(panel, 12f); // no rows, so nothing to build without Android
        Field filled = field(InfoPanel.class, "filledWidth");
        panel.begin();
        panel.end(false);
        assertEquals(100, filled.get(panel));
        room[0] = 200;
        panel.begin();
        panel.end(false);
        assertEquals(200, filled.get(panel));
        String source = Sources.main("InfoPanel");
        ScreensTest.inOrder(Sources.method(source, "    void end(boolean small, boolean compact) {"), "boolean arrived = missing.removeIf(url -> Emotes.cached(url) != null);",
                "builtSp == sp && width == filledWidth && !arrived) return;");
        ScreensTest.inOrder(Sources.method(source, "    private CharSequence styled("), "loading = true;", "missing.add(url);");
    }

    // ---------------- Stats ----------------

    /** Watch time is saved a minute after it began to add up, whatever the TV's own clock says meanwhile. */
    @Test
    public void statsAreSavedByTheClockNobodySets() {
        Stats.WatchClock clock = new Stats.WatchClock(new Stats.Session());
        Stats.Item item = Stats.Item.of(TestChannels.live(Service.KICK, "demo", 0), "live");
        clock.credit(item, 5000);
        FakePrefs saved = app.file("stats");
        assertFalse("not at once", saved.contains("total"));
        android.os.SystemClock.slept += 61_000;
        try {
            clock.credit(item, 5000);
        } finally {
            android.os.SystemClock.slept -= 61_000;
        }
        assertEquals(10_000L, saved.getLong("total", 0));
    }

    /** A clock put right isn't a restart when the TV says how often it has started; one that doesn't say goes by its clock, as before. */
    @Test
    public void aClockPutRightIsNoRestart() {
        long boot = START, corrected = START + 3_600_000;
        assertFalse(Stats.restarted(4, 4, boot, corrected));
        assertTrue("started again, at what looks like the same time", Stats.restarted(4, 5, boot, boot));
        assertTrue("saved by the version before, or not said", Stats.restarted(0, 5, boot, corrected));
        assertFalse(Stats.restarted(0, 5, boot, boot + 1000));
        assertTrue(Stats.restarted(4, 0, boot, corrected));
    }

    /** Stats cleared before the first sample of a run: how often the TV has started is still saved with the next. */
    @Test
    public void theStartsAreReadWhateverWasCleared() throws Exception {
        String stats = Sources.main("Stats");
        assertTrue(Sources.method(stats, "    private static SharedPreferences.Editor sampled(SharedPreferences.Editor e) {").contains(".putLong(\"net:boots\", boots())"));
        ScreensTest.inOrder(Sources.method(stats, "    private static long boots() {"), "if (boots < 0) try {", "BOOT_COUNT", "return boots;");
        assertFalse(Sources.method(stats, "    private static void loadNetLast() {").contains("BOOT_COUNT"));
    }

    /** This TV's traffic counter stays out of a backup, its count of starts too. */
    @Test
    public void theTrafficCounterIsInNoBackup() throws Exception {
        app.file("stats").edit().putLong("net:last", 5).putLong("net:boot", 6).putLong("net:boots", 7).putLong("total", 8).apply();
        JSONObject stats = Backup.export(false).getJSONObject("stats");
        assertTrue(stats.has("total"));
        assertEquals("nothing else", 1, stats.length());
    }

    /** The streak looks at up to 800 days each time Stats is drawn: one formatter and one calendar for all of them. */
    @Test
    public void theStreaksDaysAreNamedByOneFormatter() throws Exception {
        long[] days = Stats.Days.last(40);
        String[] names = Stats.Days.lastKeys(40);
        assertEquals(40, names.length);
        assertEquals(Stats.day(days[0]), names[0]);
        assertEquals(Stats.day(System.currentTimeMillis()), names[39]);
        assertEquals("each day once", 40, new java.util.HashSet<>(Arrays.asList(names)).size());
        String stats = Sources.main("Stats");
        assertEquals(1, Sources.count(stats, "new SimpleDateFormat(\"yyyy-MM-dd\""));
        ScreensTest.inOrder(stats, "static String[] keys(", "new SimpleDateFormat(\"yyyy-MM-dd\"", "for (int i = 0; i < at.length; i++) out[i] = f.format(at[i]);");
        ScreensTest.inOrder(stats, "static long[] last(int n, long now", "Calendar.getInstance(tz);", "for (int i = 0; i < n; i++) {\n                cal.setTimeInMillis(now);");
        String streaks = Sources.method(stats, "    static int[] streaks() {");
        assertTrue(streaks.contains("Days.lastKeys(days)"));
        assertFalse(streaks.contains("day("));
    }

    // ---------------- Home, and what's followed ----------------

    /** Home's rows are taken out and put back in another order: the highlight stays on its tile, or goes to the first one shown. */
    @Test
    public void theHighlightOutlivesAnotherOrderOfRows() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("MainActivity"), "    private void applyLayout() {"), "View focused = getCurrentFocus();",
                "holdFocus(focused, l)", "FocusHold.take(col);", "col.removeView(l)", "col.addView(l);", "FocusHold.release(col, () -> {",
                "had.getVisibility() == View.VISIBLE) restoreFocus(had, null);", "else focusTopLeft();", "if (now != null) now.requestLayout();");
        assertTrue("the page itself is no tile to come back to from the menu: Back did nothing when no row was left",
                Sources.main("MainActivity").contains("if (now != col && Ui.isInside(now, col)) {"));
    }

    /** No channel to ask for past streams any more: an answer still on its way is for channels that are gone. */
    @Test
    public void aLateAnswerDoesNotFillAnEmptiedRow() throws Exception {
        String home = Sources.main("MainActivity");
        String state = home.substring(home.indexOf("class PastState {"), home.indexOf("    private TextView liveStatus;"));
        ScreensTest.inOrder(state, "void empty() {", "gen++;", "videos.clear();", "lastKeys = \"\";");
        ScreensTest.inOrder(Sources.method(home, "    private void loadPast(PastState st, List<Store.Followed> list, boolean force)"),
                "if (list.isEmpty()) {", "st.empty();", "return;", "if (gen != st.gen || gone()) return;");
        ScreensTest.inOrder(Sources.method(home, "    private void loadFollowing()"), "if (list.isEmpty() && extra.isEmpty()) {", "pastAll.empty();", "return;");
    }

    /** A backup that lists a channel twice follows it once, and one from a newer version keeps what isn't known here. */
    @Test
    public void aRestoredChannelIsFollowedOnce() throws Exception {
        String twice = "[{\"service\":\"KICK\",\"id\":\"demo\",\"name\":\"First\"},{\"service\":\"TWITCH\",\"id\":\"demo\"},"
                + "{\"service\":\"KICK\",\"id\":\"Demo\",\"name\":\"Second\"},{\"service\":\"LATER\",\"id\":\"demo\"}]";
        JSONArray once = new JSONArray(Backup.once(twice));
        assertEquals(3, once.length());
        assertEquals("First", once.getJSONObject(0).getString("name"));
        assertEquals("TWITCH", once.getJSONObject(1).getString("service"));
        assertEquals("LATER", once.getJSONObject(2).getString("service"));
        assertTrue(Sources.method(Sources.main("Backup"), "    static int restore(JSONObject o)").contains("k.equals(\"local\") ? once((String) raw)"));
        // Followed twice already: unfollowing it draws the list again, since one of its two rows isn't known.
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private boolean followsNow() {"),
                "|| (!gone.isEmpty() && followRows.size() != followOrder.size())", "build(false);", "return true;", "View row = followRows.remove(key);");
    }

    /** A list worked out while something changed can't be kept after that change: looking and keeping are one step, as changing is. */
    @Test
    public void aStaleListIsNeverKept() throws Exception {
        String store = Sources.main("Store");
        ScreensTest.inOrder(Sources.method(store, "    private static java.util.Set<String> hiddenKeys() {"), "hiddenChannels()", "synchronized (CACHE_LOCK) {", "if (gen == hiddenGen.get()) hiddenCache = h;");
        ScreensTest.inOrder(Sources.method(store, "    private List<Started> startedLive() {"), "all.getAll()", "synchronized (CACHE_LOCK) {", "if (gen == progressGen.get()) startedLive = list;");
        ScreensTest.inOrder(Sources.method(store, "    private static void hiddenChanged() {"), "synchronized (CACHE_LOCK) {", "hiddenGen.incrementAndGet();", "hiddenCache = null;");
        ScreensTest.inOrder(Sources.method(store, "    private static void progressChanged() {"), "synchronized (CACHE_LOCK) {", "progressGen.incrementAndGet();", "startedLive = null;");
        for (String gen : new String[]{"hiddenGen", "progressGen"}) assertEquals("changed in one place", 1, Sources.count(store, gen + ".incrementAndGet()"));
    }
}

package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Settings → History &amp; storage reads only what it has to, and not on the main thread: the saved chat stats are
 * counted without reading the whole list again, the cache is walked only when it can have changed, Continue watching
 * is read once per drawing.
 */
public class HistoryStorageTest {
    private final android.content.Context appBefore = Provider.app;
    private File dir;
    private FakePrefs.App app;

    @Before
    public void folders() throws Exception {
        dir = Files.createTempDirectory("history-storage").toFile();
        app = new FakePrefs.App(dir);
        Provider.app = app;
    }

    @After
    public void putBack() {
        ChatStatsHistory.clear(); // the next test class starts with none saved
        Provider.app = appBefore;
        delete(dir);
    }

    private static void delete(File f) {
        File[] in = f.listFiles();
        if (in != null) for (File x : in) delete(x);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static String entries(int n) throws Exception {
        JSONArray a = new JSONArray();
        for (int i = 0; i < n; i++) a.put(new JSONObject().put("id", 1000 + i).put("streamer", "demo" + i));
        return a.toString();
    }

    private File history() {
        return new File(app.getFilesDir(), "chatstats_history.json");
    }

    @Test
    public void savedChatStatsAreCountedWithoutReadingTheListEachTime() throws Exception {
        ChatStatsHistory.clear(); // as at start-up: nothing known yet
        Files.write(history().toPath(), entries(3).getBytes(StandardCharsets.UTF_8));
        assertEquals("the first count reads the list", 3, ChatStatsHistory.count());

        // Changed behind its back (nothing in the app does this): the count it kept shows it isn't read again.
        Files.write(history().toPath(), entries(5).getBytes(StandardCharsets.UTF_8));
        assertEquals("counted again only after a save or a clear", 3, ChatStatsHistory.count());

        // A save knows how many it wrote: the list it kept (it isn't read again either) and the new one.
        ChatStatsHistory.add(new JSONObject().put("id", 1).put("streamer", "new"), null, 10, 0, ChatStatsHistory.clearGeneration);
        assertEquals(4, ChatStatsHistory.all().length());
        assertEquals("a save updates the count", 4, ChatStatsHistory.count());
        ChatStatsHistory.trim(2); // the setting lowered
        assertEquals(2, ChatStatsHistory.all().length());
        assertEquals(2, ChatStatsHistory.count());
        ChatStatsHistory.clear();
        assertFalse(history().exists());
        assertEquals(0, ChatStatsHistory.count());
    }

    @Test(timeout = 20_000)
    public void theCacheIsWalkedOnlyWhenItCanHaveChanged() throws Exception {
        File cache = app.getCacheDir();
        Files.write(new File(cache, "a.png").toPath(), new byte[1000]);
        CacheLimit.setMaxMb(100); // a new limit: measured again (and trimmed, which measures it too)
        waitForTrim();
        assertEquals(1000, CacheLimit.size());

        Files.write(new File(cache, "b.png").toPath(), new byte[500]);
        assertEquals("drawing the section again doesn't walk the folder again", 1000, CacheLimit.size());

        CacheLimit.setMaxMb(250);
        waitForTrim();
        assertEquals("after a trim it's the trim's own measure", 1500, CacheLimit.size());
    }

    private static void waitForTrim() throws InterruptedException {
        for (boolean busy = true; busy; ) {
            busy = false;
            for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().equals("cache-trim") && t.isAlive()) busy = true;
            if (busy) Thread.sleep(20);
        }
    }

    @Test
    public void clearingTheCacheMeasuresItAgain() throws Exception {
        String clear = Sources.method(Sources.main("CacheLimit.java"), "static void clearAll(Runnable done)");
        int forget = clear.indexOf("SIZE.forget();"), done = clear.indexOf("main.post(done)");
        assertTrue("its size is forgotten once the files are gone, before the section is drawn again", forget > clear.indexOf("delete(x)") && forget < done);
        assertTrue(Sources.method(Sources.main("CacheLimit.java"), "static void setMaxMb(int mb)").contains("SIZE.forget();"));
    }

    @Test
    public void continueWatchingIsReadOnceForItsCountAndSize() throws Exception {
        Store store = FakePrefs.store(app);
        for (int i = 1; i <= 3; i++) {
            Video v = new Video();
            v.service = Service.TWITCH;
            v.id = "v" + i;
            v.title = "Stream " + i;
            store.save(v, 10 * 60_000L, 3_600_000L);
        }
        List<Store.Progress> cont = store.continueWatching(); // brings the playing positions in
        assertEquals(3, cont.size());
        long expected = 0;
        for (Map.Entry<String, ?> e : app.file("progress").getAll().entrySet())
            expected += e.getKey().getBytes(StandardCharsets.UTF_8).length + String.valueOf(e.getValue()).getBytes(StandardCharsets.UTF_8).length;
        assertEquals(expected, store.continueBytes(cont));

        FakePrefs positions = app.file("progress");
        int before = positions.reads;
        List<HistoryActions.Item> items = HistoryActions.items(store, 0);
        assertEquals("one read for Continue watching (its count and its size), one for all watch history",
                2, positions.reads - before);
        assertTrue(items.get(0).note.contains(Stats.size(expected)));
    }

    @Test
    public void theSectionReadsSavedFilesOffTheMainThread() throws Exception {
        String s = Sources.main("SettingsActivity.java");
        String history = Sources.method(s, "private void history()");
        for (String read : new String[]{"HistoryActions.items(", "ChatStatsHistory.all()", "ChatStatsHistory.count()", "CacheLimit.size()", "CacheLimit.bytesIn("})
            assertFalse("drawing the section doesn't read " + read, history.contains(read));
        assertTrue("it draws what was read", history.contains("for (HistoryActions.Item it : shown.items)"));
        String read = Sources.method(s, "private void readHistory(Runnable first, Runnable then, int keepIdx)");
        String background = read.substring(read.indexOf("io.execute(() -> {"), read.lastIndexOf("main.post(")); // up to the rows going back
        assertTrue(background.contains("first.run();"));
        assertTrue(background.contains("ChatStatsHistory.count()"));
        assertTrue(background.contains("HistoryActions.items(store, saved)"));
        assertTrue(background.contains("CacheLimit.size()"));
        String clear = Sources.method(s, "private void clearRow(String label, String note, boolean any, Runnable clear)");
        assertFalse("clearing is done in the background too", clear.contains("clear.run()"));
        assertTrue(clear.contains("readHistory(clear, "));
    }

    @Test
    public void aReadThatChangedNothingDoesNotRedraw() {
        HistoryActions.Item a = new HistoryActions.Item("recent", null, "Clear Recently watched", "2 channels · 80 B", true, () -> {});
        HistoryActions.Item same = new HistoryActions.Item("recent", null, "Clear Recently watched", "2 channels · 80 B", true, () -> {});
        HistoryActions.Item fewer = new HistoryActions.Item("recent", null, "Clear Recently watched", "1 channel · 40 B", true, () -> {});
        SettingsActivity.Loaded<SettingsActivity.HistoryRows> rows = new SettingsActivity.Loaded<>();
        assertTrue(rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(a), 2, "12 MB")));
        assertFalse("the same rows read again", rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(same), 2, "12 MB")));
        assertTrue(rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(fewer), 2, "12 MB")));
        assertTrue(rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(fewer), 1, "12 MB")));
        assertTrue(rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(fewer), 1, "3 MB")));
    }

    @Test public void aMeasureAClearOvertookIsNotKept() throws Exception {
        Cached<Long> size = new Cached<>(60_000);
        int stamp = size.stamp(); // a trim starts measuring
        size.forget(); // Clear cache empties the folder meanwhile
        size.put(1000L, stamp); // the trim's total, from before the clear
        assertNull("the old total isn't shown after the clear", size.peek());
        size.put(0L, size.stamp());
        assertEquals("a fresh measure is kept", Long.valueOf(0), size.peek());
        assertEquals("and used without measuring again", Long.valueOf(0), size.get(() -> { throw new AssertionError("measured again"); }));
    }

    @Test public void aClearThatFailsSaysSoInsteadOfCleared() throws Exception {
        String read = Sources.method(Sources.main("SettingsActivity.java"), "private void readHistory(Runnable first, Runnable then, int keepIdx)");
        int fail = read.indexOf("catch (RuntimeException e)");
        assertTrue(fail > 0 && read.indexOf("I18n.f(\"Couldn't clear it: %s\"", fail) > fail);
        assertTrue("and stops before \"Cleared\"", read.indexOf("return;", fail) < read.indexOf("then.run()"));
    }

    @Test public void theDisplayIsReadEachTime() throws Exception {
        String d = Sources.main("Diagnostics.java");
        assertTrue(Sources.method(d, "static Map<String, String> specs(Context c, boolean quick)").contains("rows.put(\"Display\""));
        assertFalse("not kept for the whole run", Sources.method(d, "private static Map<String, String> fixedSpecs(Context c, boolean decoders)").contains("\"Display\""));
    }

    /** Only the ten the row shows were cleared (and counted), and the ones after them took their place. */
    @Test
    public void clearingContinueWatchingClearsMoreThanTheRowShows() {
        Store store = FakePrefs.store(app);
        Video v = new Video();
        v.service = Service.TWITCH;
        for (int i = 1; i <= 12; i++) {
            v.id = "v" + i;
            store.save(v, 10 * 60_000L, 3_600_000L);
        }
        v.id = "done";
        store.save(v, 3_599_000L, 3_600_000L); // watched to the end: its mark stays
        assertEquals(10, store.continueWatching().size());
        assertTrue(HistoryActions.items(store, 0).get(0).note, HistoryActions.items(store, 0).get(0).note.startsWith("12 "));
        assertEquals(12, store.clearContinueWatching());
        assertTrue(store.continueWatching().isEmpty());
        assertNotNull(store.get(v));
    }

    /** "Reset stats" promises watch time, streaks, channels and categories: the daily reminder is a setting. */
    @Test
    public void resettingStatsKeepsTheReminder() {
        app.file("stats").edit().putLong("total", 5_000L).putInt("remindHours", 2).putString("remindedOn", "2026-12-19").apply();
        Stats.reset();
        assertEquals(0, Stats.get("total"));
        assertEquals(2, Stats.reminderHours());
        Stats.setReminderHours(0);
        Stats.reset();
        assertTrue("nothing is left", app.file("stats").getAll().isEmpty());
    }

    /** A stream on for weeks offered "Resume · From 1098:50:26": when you watched it says more. */
    @Test
    public void aSpotInARoundTheClockStreamIsToldByWhen() {
        Store.Progress p = new Store.Progress();
        p.updatedAt = System.currentTimeMillis() - 11 * 3_600_000L - 60_000;
        p.positionMs = 2 * 3_600_000L;
        assertEquals("From 2:00:00", Ui.spot(p, "From 2:00:00"));
        p.positionMs = 1098 * 3_600_000L;
        assertEquals("watched 11 h ago", Ui.spot(p, "From 1098:00:00"));
    }

    private static java.lang.reflect.Field limit(String name) throws Exception {
        java.lang.reflect.Field f = CacheLimit.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /** What the cache holds counts as room, so a full cache isn't trimmed for a default worked out before it was measured. */
    @Test(timeout = 20_000)
    public void theDefaultSizeCountsWhatTheCacheHolds() throws Exception {
        long mb = 1L << 20;
        assertEquals(500, CacheLimit.defaultFor(1700 * mb, 450 * mb));
        assertEquals("the same TV with an empty cache", 250, CacheLimit.defaultFor(1700 * mb, 0));
        assertEquals("never more than the usual size", 500, CacheLimit.defaultFor(100_000 * mb, 0));
        assertEquals("nor less than the smallest", 100, CacheLimit.defaultFor(10 * mb, 0));

        limit("lastTotal").setLong(null, -1); // as at start-up: nothing measured yet
        limit("defaultMb").setInt(null, 0);
        assertTrue(CacheLimit.maxMb() > 0);
        assertEquals("worked out without the cache's size: not kept", 0, limit("defaultMb").getInt(null));
        Files.write(new File(app.getCacheDir(), "a.png").toPath(), new byte[1000]);
        CacheLimit.trim(true, false); // measures it, then works the default out
        waitForTrim();
        assertEquals(1000, limit("lastTotal").getLong(null));
        assertTrue("kept now", limit("defaultMb").getInt(null) > 0);
        ScreensTest.inOrder(Sources.method(Sources.main("CacheLimit"), "private static void trimNow(boolean allowWeb)"), "lastTotal = total;", "long max = maxMb()", "if (total <= max) return;");
    }

    private void cached(String path, int mb, long at) throws Exception {
        File f = new File(app.getCacheDir(), path);
        //noinspection ResultOfMethodCallIgnored
        f.getParentFile().mkdirs();
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "rw")) {
            r.setLength(mb * (1L << 20)); // takes no room on the disk
        }
        assertTrue(f.setLastModified(at));
    }

    /** Emotes, maps and saved stats aren't deleted for a size only the web pages' cache can get under. */
    @Test(timeout = 20_000)
    public void aFullWebCacheDoesNotCostTheOtherFiles() throws Exception {
        long at = 1_700_000_000_000L;
        cached("WebView/pages", 95, at);
        cached("emotes/a.png", 5, at);
        cached("emotes/b.png", 5, at + 60_000);
        app.getSharedPreferences("settings", 0).edit().putInt("cacheMaxMb", 100).apply();
        CacheLimit.trim(true, false);
        waitForTrim();
        assertTrue(new File(app.getCacheDir(), "emotes/a.png").exists());
        assertTrue(new File(app.getCacheDir(), "emotes/b.png").exists());

        // Where deleting files does get there, the oldest go, as many as it takes for 90 MB.
        cached("WebView/pages", 60, at);
        cached("emotes/a.png", 25, at);
        cached("emotes/b.png", 25, at + 60_000);
        CacheLimit.trim(true, false);
        waitForTrim();
        assertFalse(new File(app.getCacheDir(), "emotes/a.png").exists());
        assertTrue(new File(app.getCacheDir(), "emotes/b.png").exists());

        // Too much of both: the other files still keep to the size by themselves.
        cached("WebView/pages", 95, at);
        cached("emotes/a.png", 50, at);
        cached("emotes/b.png", 50, at + 60_000);
        CacheLimit.trim(true, false);
        waitForTrim();
        assertFalse(new File(app.getCacheDir(), "emotes/a.png").exists());
        assertTrue(new File(app.getCacheDir(), "emotes/b.png").exists());
    }
}

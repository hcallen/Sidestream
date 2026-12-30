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
    private final java.util.Map<Service, Provider> providers = new java.util.HashMap<>(Provider.all);
    private File dir;
    private FakePrefs.App app;

    @Before
    public void folders() throws Exception {
        dir = Files.createTempDirectory("history-storage").toFile();
        app = new FakePrefs.App(dir);
        Provider.app = app;
        for (Provider p : new Provider[]{new YouTubeProvider(), new BitChuteProvider(), new OdyseeProvider(), new VaughnProvider(), new TwitchProvider(), new KickProvider(), new RumbleProvider()})
            Provider.all.put(p.service(), p);
    }

    @After
    public void putBack() {
        ChatStatsHistory.clear(); // the next test class starts with none saved
        Provider.app = appBefore;
        Provider.all.clear();
        Provider.all.putAll(providers);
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

    /** On the website the saved streams, with their download, are in History & storage, first in Stats, and nowhere else (owner, 2026-12-29). */
    @Test
    public void theWebsiteHasSavedChatStatsInHistoryAndStorage() throws Exception {
        ChatStatsHistory.clear();
        assertEquals("none saved: nothing to show", "", WebHistory.savedChatStats());
        ChatStatsHistory.clear(); // read again
        Files.write(history().toPath(), entries(7).getBytes(StandardCharsets.UTF_8));
        ScreensTest.inOrder(Sources.method(Sources.main("WebHistory"), "    static String pageHtml() {"), "append(\"</div>\");", "if (it.id.equals(\"chatstats\")) b.append(savedChatStats());", "b.append(\"<div class=card>\");", "WebWords.t(it.does())", "\"histAsk('do=\"", "inAttribute(does)", "escHtml(does)");
        for (HistoryActions.Item it : HistoryActions.items(new Store(app), 0))
            assertEquals(it.id, it.label.substring(0, it.label.indexOf(' ')), it.does()); // "Delete session logs": Delete
        ScreensTest.inOrder(Sources.method(Sources.main("WebHistory"), "    static String apply(String body) {"), "CacheLimit.setMaxMb(mb);", "CacheLimit.size();", "told();");
        String saved = WebHistory.savedChatStats();
        assertTrue("where the TV's code leads, folded and named as on the TV", saved.startsWith("<details class=card id=savedAt data-k=saved><summary>Saved chat stats (7)</summary>"));
        assertTrue(saved.contains("demo0") && saved.contains("demo6"));
        assertTrue("the download is with them", saved.contains("/chatstats.json'"));
        assertEquals("each opened by itself", 7, Sources.count(saved, "<details data-k="));
        assertFalse("not in Chat too", WebSettings.json().toString().contains("demo0") || Sources.main("WebSettings").contains("savedstats"));
        // Fewer chosen: those over are gone from the answer already.
        assertTrue(WebHistory.set(new Store(app), "chatStatsKeep=5"));
        assertEquals(5, savedOnTheWebsite());
        // A restored backup with a lower number: looking deletes none of them, on the TV or the website.
        app.file("settings").edit().putInt("chatStatsKeep", 0).apply();
        ChatStatsHistory.settle();
        assertEquals(5, savedOnTheWebsite());
        assertFalse(Sources.method(Sources.main("SettingsActivity"), "    private void readHistory(").contains("trim("));
    }

    private static int savedOnTheWebsite() {
        return Sources.count(WebHistory.savedChatStats(), "<details data-k=");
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

    /** A smaller limit chosen while a trim runs that has already read the one before: the cache is trimmed to the new one too. */
    @Test(timeout = 20_000)
    public void aLimitLoweredDuringATrimIsTrimmedTo() throws Exception {
        waitForTrim();
        android.content.Context before = Provider.app;
        FakePrefs settings = app.file("settings");
        settings.edit().putInt("cacheMaxMb", 100).apply();
        java.util.concurrent.atomic.AtomicBoolean once = new java.util.concurrent.atomic.AtomicBoolean();
        // The settings as they are, but the first time a trim has read the limit, 1 MB is chosen before it goes on.
        android.content.SharedPreferences hooked = (android.content.SharedPreferences) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{android.content.SharedPreferences.class}, (p, m, args) -> {
                    Object read = m.invoke(settings, args);
                    if (m.getName().equals("getInt") && "cacheMaxMb".equals(args[0]) && Thread.currentThread().getName().equals("cache-trim") && once.compareAndSet(false, true)) CacheLimit.setMaxMb(1);
                    return read;
                });
        Provider.app = new android.content.ContextWrapper(null) {
            @Override public File getCacheDir() {
                return app.getCacheDir();
            }

            @Override public android.content.SharedPreferences getSharedPreferences(String name, int mode) {
                return name.equals("settings") ? hooked : app.file(name);
            }
        };
        try {
            for (int i = 0; i < 5; i++) Files.write(new File(app.getCacheDir(), i + ".png").toPath(), new byte[1 << 20]);
            CacheLimit.trim(true, false);
            waitForTrim();
            assertTrue("chosen during the trim", once.get());
            long left = CacheLimit.bytesIn(app.getCacheDir());
            assertTrue(left + " bytes left", left <= 1 << 20);
            CacheLimit.trim(true, false); // and a trim can run again afterwards
            waitForTrim();
            assertEquals(left, CacheLimit.size());
        } finally {
            Provider.app = before;
        }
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
        String clear = Sources.method(s, "private void clearRow(String label, String note, boolean any, String yes, Runnable clear)");
        assertFalse("clearing is done in the background too", clear.contains("clear.run()"));
        assertTrue(clear.contains("readHistory(clear, "));
    }

    @Test
    public void aReadThatChangedNothingDoesNotRedraw() throws Exception {
        HistoryActions.Item a = new HistoryActions.Item("recent", null, "Clear Recently watched", "2 channels · 80 B", true, () -> {});
        HistoryActions.Item same = new HistoryActions.Item("recent", null, "Clear Recently watched", "2 channels · 80 B", true, () -> {});
        HistoryActions.Item fewer = new HistoryActions.Item("recent", null, "Clear Recently watched", "1 channel · 40 B", true, () -> {});
        SettingsActivity.Loaded<SettingsActivity.HistoryRows> rows = new SettingsActivity.Loaded<>();
        Store store = new Store(app);
        assertTrue(rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(a), 2, "12 MB", store)));
        assertFalse("the same rows read again", rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(same), 2, "12 MB", store)));
        assertTrue(rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(fewer), 2, "12 MB", store)));
        assertTrue(rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(fewer), 1, "12 MB", store)));
        assertTrue(rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(fewer), 1, "3 MB", store)));
        // Changed on the website: the TV's rows say it too.
        for (String key : new String[]{"keepSessions", "keepCrashes", "chatStatsKeep"}) {
            app.file("settings").edit().putInt(key, key.equals("chatStatsKeep") ? 25 : 10).apply();
            assertTrue(key, rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(fewer), 1, "3 MB", store)));
        }
        app.file("settings").edit().putBoolean("lowMemory", !store.lowMemory()).apply();
        assertFalse("not in this section any more: nothing to draw", rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(fewer), 1, "3 MB", store)));
        // Changed on the TV itself: drawn at once, so the read after it draws nothing again.
        app.file("settings").edit().putInt("keepSessions", 20).apply();
        rows.shown.drawn(store);
        assertFalse(rows.loaded(new SettingsActivity.HistoryRows(java.util.Arrays.asList(fewer), 1, "3 MB", store)));
        // Two changes in a row: only the newest read draws, whatever was drawn meanwhile.
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void readHistory("), "final int read = ++historyRead;", "io.execute(", "readHistory(null, null, -1);", "read != historyRead", "historyRows.loaded(now)",
                "if (Ui.isInside(getCurrentFocus(), pane)) {", "focusAfter = -1;", "build(false);", "else if (keepIdx >= 0) rebuild(keepIdx);");
        assertTrue("Chat's settings keep the keyboard's place too", Sources.main("WebPage").contains("var back=hold(all);if(typing)aroundS(all,a,h);else all.innerHTML=h;back();"));
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void history() {"), "shown.drawn(store);", "for (HistoryActions.Item it : shown.items)");
    }

    /** A smaller limit just chosen: History & storage tells the size of what stays, not of what is being deleted. */
    @Test(timeout = 20_000) public void theSizeIsToldAfterATrim() throws Exception {
        File cache = app.getCacheDir();
        for (int i = 0; i < 6; i++) try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(new File(cache, "big" + i), "rw")) {
            f.setLength(30L << 20);
        }
        CacheLimit.setMaxMb(100);
        long size = CacheLimit.size();
        assertTrue("" + size, size > 0 && size <= 100L << 20);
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
        String d = Sources.main("TvSpecs.java");
        assertTrue(Sources.method(d, "static Map<String, String> specs(Context c, boolean quick)").contains("rows.put(\"Screen\""));
        assertFalse("not kept for the whole run", Sources.method(d, "private static Map<String, String> fixedSpecs(Context c, boolean decoders)").contains("\"Screen\""));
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

    /** "Reset stats" leaves nothing, what the old watch-time reminder saved included. */
    @Test
    public void resettingStatsLeavesNothing() {
        app.file("stats").edit().putLong("total", 5_000L).putInt("remindHours", 2).putString("remindedOn", "2026-12-19").apply();
        Stats.reset();
        assertEquals(0, Stats.get("total"));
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

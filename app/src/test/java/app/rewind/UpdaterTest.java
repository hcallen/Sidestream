package app.rewind;

import java.io.IOException;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

/** Version numbers compare as numbers, part by part, so the update check offers 1.0 over 0.10.x. */
public class UpdaterTest {
    @Test
    public void oneZeroIsNewerThanZeroTen() {
        assertTrue(Updater.compare("1.0.0", "0.10.13") > 0);
        assertTrue(Updater.compare("v1.0.0", "0.10.13") > 0);
        assertTrue(Updater.compare("1.0", "0.10.13") > 0);
        assertEquals(0, Updater.compare("1.0", "1.0.0"));
        assertTrue(Updater.compare("0.10.13", "0.9.20") > 0);
        assertTrue(Updater.compare("1.0.1", "1.0.0") > 0);
        // Calendar versions from 2026-12-20 (YEAR.MONTH.N): newer than the old numbers, and in order by month and count
        assertTrue("an installed 1.5.9 is offered the first", Updater.compare("v2026.12.1", "1.5.9") > 0);
        assertTrue("December after September", Updater.compare("2026.12.1", "2026.9.4") > 0);
        assertTrue("a new year", Updater.compare("2027.1.1", "2026.12.9") > 0);
        assertTrue("the tenth of a month after the ninth", Updater.compare("2026.12.10", "2026.12.9") > 0);
        assertEquals(0, Updater.compare("2026.12.1", "2026.12.1"));
    }

    private static JSONObject asset(String name, String url, long size) throws Exception {
        return new JSONObject().put("name", name).put("browser_download_url", url).put("size", size);
    }

    /** GitHub's answer for a newer release: its version, notes, and the Sidestream.apk asset even when other APKs are listed first. */
    @Test
    public void newerReleaseOffersSidestreamApk() throws Exception {
        JSONObject o = new JSONObject().put("tag_name", "v1.2.0").put("body", "- Faster chat")
                .put("assets", new JSONArray()
                        .put(asset("notes.txt", "https://example.com/notes.txt", 10))
                        .put(asset("Rewind.apk", "https://example.com/Rewind.apk", 99))
                        .put(asset("Sidestream.apk", "https://example.com/Sidestream.apk", 1_200_000)));
        Updater.Release r = Updater.releaseFrom(o, "1.1.1");
        assertEquals("1.2.0", r.version);
        assertEquals("- Faster chat", r.notes);
        assertEquals("https://example.com/Sidestream.apk", r.apkUrl);
        assertEquals(1_200_000, r.size);
    }

    @Test
    public void sameOrOlderReleaseOffersNothing() throws Exception {
        JSONObject apk = new JSONObject().put("assets", new JSONArray().put(asset("Sidestream.apk", "https://example.com/Sidestream.apk", 1)));
        assertNull(Updater.releaseFrom(new JSONObject(apk.toString()).put("tag_name", "v1.1.1"), "1.1.1"));
        assertNull(Updater.releaseFrom(new JSONObject(apk.toString()).put("tag_name", "1.0.0"), "1.1.1"));
        assertNull(Updater.releaseFrom(new JSONObject(apk.toString()), "1.1.1")); // no tag at all
    }

    /** A release published before its APK was uploaded (or with only notes) says so rather than offering nothing to install. */
    @Test
    public void releaseWithoutApkSaysSo() throws Exception {
        JSONObject o = new JSONObject().put("tag_name", "v2.0.0")
                .put("assets", new JSONArray().put(asset("notes.txt", "https://example.com/n", 1)).put(asset("Sidestream.apk", "", 5)));
        IOException e = assertThrows(IOException.class, () -> Updater.releaseFrom(o, "1.1.1"));
        assertTrue(e.getMessage().contains("2.0.0"));
        assertThrows(IOException.class, () -> Updater.releaseFrom(new JSONObject().put("tag_name", "v2.0.0"), "1.1.1"));
    }

    /** A release with only the app's first file name (or any other APK): that one is offered. */
    @Test
    public void anyApkWhenNoSidestreamApk() throws Exception {
        JSONObject o = new JSONObject().put("tag_name", "v1.1.2")
                .put("assets", new JSONArray().put(asset("Rewind.apk", "https://example.com/r.apk", 7)));
        assertEquals("https://example.com/r.apk", Updater.releaseFrom(o, "1.1.1").apkUrl);
    }

    private static long at(String utc) throws Exception {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.parse(utc).getTime();
    }

    /** Twenty hours used to be enough, so one date could have two checks (just after midnight, then late evening). */
    @Test public void oneAutomaticCheckADate() throws Exception {
        java.util.TimeZone utc = java.util.TimeZone.getTimeZone("UTC"), la = java.util.TimeZone.getTimeZone("America/Los_Angeles");
        assertFalse(Updater.due(at("2026-12-19 00:30"), at("2026-12-19 23:30"), utc));
        assertTrue(Updater.due(at("2026-12-19 08:00"), at("2026-12-20 07:00"), utc)); // a little earlier the next day still checks
        assertTrue("never checked", Updater.due(0, at("2026-12-19 08:00"), utc));
        assertTrue("the clock was set back", Updater.due(at("2027-05-01 08:00"), at("2026-12-19 08:00"), utc));
        // 07:30 UTC is still the evening before in Los Angeles: the TV's own date counts.
        assertFalse(Updater.due(at("2026-12-19 20:00"), at("2026-12-20 07:30"), la));
        assertTrue(Updater.due(at("2026-12-19 20:00"), at("2026-12-20 08:30"), la));
    }

    /** Opening Sidestream again before GitHub has answered (or after it couldn't) doesn't ask again that day. */
    @Test public void openingAgainDoesNotCheckAgain() {
        android.content.Context before = Provider.app;
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        int[] asked = {0};
        java.util.concurrent.ExecutorService counts = new java.util.concurrent.AbstractExecutorService() {
            @Override public void execute(Runnable r) { asked[0]++; } // GitHub never answers
            @Override public void shutdown() { }
            @Override public java.util.List<Runnable> shutdownNow() { return new java.util.ArrayList<>(); }
            @Override public boolean isShutdown() { return false; }
            @Override public boolean isTerminated() { return false; }
            @Override public boolean awaitTermination(long t, java.util.concurrent.TimeUnit u) { return true; }
        };
        try {
            Updater.checkDaily(null, counts);
            Updater.checkDaily(null, counts);
            assertEquals(1, asked[0]);
            app.file("settings").edit().putLong("updateCheckedAt", System.currentTimeMillis() - 3 * 86_400_000L).apply();
            Updater.checkDaily(null, counts);
            assertEquals("another day", 2, asked[0]);
            app.file("settings").edit().putLong("updateCheckedAt", 0).putBoolean("updateCheck", false).apply();
            Updater.checkDaily(null, counts);
            assertEquals("turned off", 2, asked[0]);
        } finally {
            Provider.app = before;
        }
    }
}

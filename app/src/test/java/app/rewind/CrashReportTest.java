package app.rewind;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** Crash reports carry what's needed to find the cause, and nothing that names what was watched. */
public class CrashReportTest {
    @Test public void stripsUserInfoAndHostOnlySecrets() {
        for (String url : new String[]{"https://example.org?q=private", "https://example.org#private",
                "https://user:private@example.org/path", "https://example.org?q=a@b"})
            assertEquals("https://example.org/…", Crashes.withoutLinks(url));
    }


    private static Map<String, String> header() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Time", "2026-12-16 21:40:17 +0000");
        h.put("Sidestream", "1.3.1 (50)");
        return h;
    }

    @Test public void aLostConnectionKeepsItsWholeTrace() {
        // Android's Log.getStackTraceString gives "" for these: the report would have had no error at all.
        Exception e = new RuntimeException("Couldn't load the list", new java.net.UnknownHostException("kick.com"));
        String t = Crashes.trace(e);
        assertTrue(t, t.startsWith("java.lang.RuntimeException: Couldn't load the list"));
        assertTrue(t, t.contains("Caused by: java.net.UnknownHostException: kick.com"));
        assertTrue(t, t.contains("at app.rewind.CrashReportTest.aLostConnectionKeepsItsWholeTrace"));
    }

    @Test public void theErrorComesFirstThenEachSection() {
        Map<String, List<String>> sections = new LinkedHashMap<>();
        sections.put("State at the crash", Arrays.asList("Screen: MultiView", "Playing: Kick live"));
        sections.put("This TV", Collections.singletonList("Model: Amazon AFTKM (kara)"));
        sections.put("Empty", Collections.emptyList());
        String r = Crashes.report(header(), "java.lang.IllegalStateException: boom\n\tat x.y(z)", sections);
        assertTrue(r, r.startsWith("Time: 2026-12-16 21:40:17 +0000\nSidestream: 1.3.1 (50)\n\njava.lang.IllegalStateException: boom"));
        assertEquals("java.lang.IllegalStateException: boom", Crashes.headline(r)); // the phone page's one-line summary
        int state = r.indexOf("\n\nState at the crash\n  Screen: MultiView\n  Playing: Kick live\n");
        int tv = r.indexOf("\n\nThis TV\n  Model: Amazon AFTKM (kara)\n");
        assertTrue(r, state > 0 && tv > state);
        assertFalse("an empty section isn't written", r.contains("Empty"));
    }

    @Test public void aHugeTraceIsCutButTheContextStays() {
        StringBuilder huge = new StringBuilder("java.lang.StackOverflowError");
        while (huge.length() < 200_000) huge.append("\n\tat app.rewind.Loop.again(Loop.java:1)");
        Map<String, List<String>> sections = new LinkedHashMap<>();
        sections.put("Recent events (oldest first)", Collections.singletonList("21:40:15  Screen: MultiView"));
        String r = Crashes.report(header(), huge.toString(), sections);
        assertTrue("within the size kept: " + r.length(), r.length() <= Crashes.MAX_CHARS);
        assertTrue(r.endsWith("\n\nRecent events (oldest first)\n  21:40:15  Screen: MultiView\n"));
        assertEquals("java.lang.StackOverflowError", Crashes.headline(r));
        assertTrue(r.contains("\n…\n\nRecent events"));
    }

    @Test public void theKeptTrailIsOnlyWrittenWhenItChanged() {
        assertTrue(Crashes.changed("Pid: 1\nWhere: MultiView · Kick live\n10:00:00  Screen: MultiView (test)"));
        assertFalse("nothing new: no write", Crashes.changed("Pid: 1\nWhere: MultiView · Kick live\n10:00:00  Screen: MultiView (test)"));
        assertTrue(Crashes.changed("Pid: 1\nWhere: MainActivity · nothing\n10:00:09  Screen: MainActivity (test)"));
    }

    @Test public void aFreezeOrNativeCrashGetsItsRunsTrailOnly() {
        String kept = "Pid: 4242\nWhere: MultiView · YouTube live\n10:00:00  Screen: MultiView\n10:00:02  Playing: YouTube live";
        assertEquals(Arrays.asList("Where: MultiView · YouTube live", "10:00:00  Screen: MultiView", "10:00:02  Playing: YouTube live"),
                Crashes.lastRun(kept, 4242));
        assertEquals("another run's trail: left out", Collections.emptyList(), Crashes.lastRun(kept, 424));
        assertEquals("no trail kept", Collections.emptyList(), Crashes.lastRun("", 4242));
    }

    @Test public void linksInAnErrorKeepOnlyTheirSite() {
        String err = "java.io.FileNotFoundException: https://www.youtube.com/watch?v=abc123&list=xyz\n\tat x.y(z)";
        String r = Crashes.report(header(), err, new LinkedHashMap<>());
        assertTrue(r, r.contains("java.io.FileNotFoundException: https://www.youtube.com/…\n\tat x.y(z)"));
        assertFalse(r.contains("abc123"));
        assertEquals("no link: as it was", "java.lang.NullPointerException", Crashes.withoutLinks("java.lang.NullPointerException"));
        assertEquals("http://kick.com/…", Crashes.withoutLinks("http://kick.com"));
        assertEquals("Odysee's own reasons name the video: only the kind of link stays",
                "Failed to resolve stream at 'lbry://…'", Crashes.withoutLinks("Failed to resolve stream at 'lbry://@StarWatch#a/night-sky#b'"));
        assertEquals("two links", "a https://x.tv/… b HTTPS://y.tv/…", Crashes.withoutLinks("a https://x.tv/p/1 b HTTPS://y.tv/q"));
    }

    @Test public void aFirstReadOfAndroidsRecordsGoesBackOneDayOnly() {
        long now = 1_800_000_000_000L;
        assertEquals("nothing read yet", now - 24 * 3600_000L, Crashes.seenUpTo("", now));
        assertEquals("read before", 1_799_000_000_000L, Crashes.seenUpTo("1799000000000\n", now));
    }

    @Test public void reportsOfAndroidsRecordsAreFewAndTheTrailKeepsNoReasonsThatNameAVideo() throws Exception {
        String s = Sources.main("Crashes.java");
        assertTrue("at the most 3 a start", s.contains("|| left-- <= 0) continue;"));
        assertTrue("every event cut like an error", Sources.method(s, "static void note(String event)").contains("withoutLinks(event)"));
        String o = Sources.main("OdyseeProvider.java");
        assertFalse("Odysee's own reason stays out of the trail", o.contains("Crashes.warn(\"Odysee \" + method + \": \" + (err == null ? \"no result\" : J.str(err"));
    }

    /** 16 Dec 2026 at this time on the TV's clock. */
    private static long at(int h, int m, int s) {
        return java.time.LocalDateTime.of(2026, 12, 16, h, m, s).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    @Test public void theTrailKeepsTheNewestAndCountsRepeats() {
        Crashes.Trail t = new Crashes.Trail(3);
        t.add(at(10, 0, 0), "Screen: MainActivity");
        t.add(at(10, 0, 5), "Waiting for data");
        t.add(at(10, 0, 6), "Waiting for data");
        t.add(at(10, 0, 9), "Waiting for data");
        assertEquals(Arrays.asList("10:00:00  Screen: MainActivity", "10:00:09  Waiting for data (×3)"), t.lines());
        t.add(at(10, 1, 0), "Screen: MultiView");
        t.add(at(10, 1, 2), "Playing: Kick live");
        assertEquals(Arrays.asList("10:00:09  Waiting for data (×3)", "10:01:00  Screen: MultiView", "10:01:02  Playing: Kick live"), t.lines());
    }

    @Test public void whatPlaysIsNamedWithoutTitlesChannelsOrLinks() {
        NowOnTv.Now a = new NowOnTv.Now("Night sky tour", "StarWatch", "Kick", true, "https://kick.com/starwatch");
        NowOnTv.Now b = new NowOnTv.Now("Chess finals", "QueenSide", "Twitch", false, "https://twitch.tv/videos/1");
        b.active = true;
        String s = Crashes.playing(Arrays.asList(a, b));
        assertEquals("Kick live, Twitch past (highlighted: Twitch)", s);
        assertEquals("Kick live", Crashes.playing(Collections.singletonList(a)));
        assertEquals("nothing", Crashes.playing(Collections.emptyList()));
        for (String secret : new String[]{"Night", "StarWatch", "Chess", "QueenSide", "http"}) assertFalse(s.contains(secret));
    }

    @Test public void onlyCrashesJavaCouldNotCatchGetAReportFromAndroidsRecord() {
        assertTrue(Crashes.worthReport(android.app.ApplicationExitInfo.REASON_ANR, 100));
        assertTrue(Crashes.worthReport(android.app.ApplicationExitInfo.REASON_CRASH_NATIVE, 400));
        assertTrue(Crashes.worthReport(android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE, 100));
        assertTrue(Crashes.worthReport(android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, 100));
        // A Java crash already wrote its own report; quitting, updating or being closed by the user isn't a crash.
        assertFalse(Crashes.worthReport(android.app.ApplicationExitInfo.REASON_CRASH, 100));
        assertFalse(Crashes.worthReport(android.app.ApplicationExitInfo.REASON_EXIT_SELF, 100));
        assertFalse(Crashes.worthReport(android.app.ApplicationExitInfo.REASON_USER_REQUESTED, 100));
        // Out of memory: a crash while on screen (foreground 100, visible 200), housekeeping in the background (400).
        assertTrue(Crashes.worthReport(android.app.ApplicationExitInfo.REASON_LOW_MEMORY, 100));
        assertTrue(Crashes.worthReport(android.app.ApplicationExitInfo.REASON_LOW_MEMORY, 200));
        assertFalse(Crashes.worthReport(android.app.ApplicationExitInfo.REASON_LOW_MEMORY, 400));
        assertEquals("Sidestream stopped responding (ANR)", Crashes.exitWords(android.app.ApplicationExitInfo.REASON_ANR));
    }

    @Test public void aFrozenAppsMainThreadIsShownFirst() {
        String anr = "----- pid 123 at 2026-12-16 -----\nCmd line: app.rewind\n\n"
                + "\"Signal Catcher\" daemon prio=10 tid=7 Runnable\n  at x.y(Native method)\n\n"
                + "\"main\" prio=5 tid=1 Blocked\n  at app.rewind.MultiView.onKeyDown(MultiView.java:1)\n\n"
                + "\"fetch-1\" prio=5 tid=20 Waiting\n  at java.lang.Object.wait(Native method)\n";
        String t = Crashes.mainFirst(anr);
        assertTrue(t, t.startsWith("\"main\" prio=5 tid=1 Blocked\n  at app.rewind.MultiView.onKeyDown"));
        assertTrue("nothing is lost", t.contains("Signal Catcher") && t.contains("fetch-1") && t.contains("Cmd line"));
        assertEquals("no main thread: as it was", "abc", Crashes.mainFirst("abc"));
    }

    @Test public void videoDecodersReadAsOneLine() {
        Map<String, Integer> d = new LinkedHashMap<>();
        assertEquals("None in hardware", Diagnostics.videoDecoders(d));
        d.put("H.264", 2160);
        d.put("VP9", 1080);
        assertEquals("H.264 up to 2160p · VP9 up to 1080p", Diagnostics.videoDecoders(d));
        d.put("H.264", 2176); // a Fire TV Stick's own figure (rounded up to its blocks)
        d.put("VP9", 4096); // the emulator's
        d.put("AV1", 1088);
        assertEquals("H.264 up to 2160p · VP9 up to 2160p · AV1 up to 1080p", Diagnostics.videoDecoders(d));
        assertEquals("an odd small one stays as it is", 240, Diagnostics.standard(240));
    }

    @Test public void thePhonePageShowsTheSpecsNotItsOwnAddress() throws Exception {
        String page = Sources.page();
        assertTrue(page.contains("<div class=card><h2>{{DEVICE}}</h2>{{SPECS}}</div>"));
        assertFalse(page.contains("{{ADDR}}"));
        assertFalse(page.contains("This page:"));
        Map<String, String> specs = new LinkedHashMap<>();
        specs.put("Model", "Amazon AFTKM (kara)");
        specs.put("Video decoders", "H.264 up to 2160p");
        assertEquals("<div class=hrow><b>Model</b><span>Amazon AFTKM (kara)</span></div>"
                + "<div class=hrow><b>Video decoders</b><span>H.264 up to 2160p</span></div>", WebPage.rows(specs));
    }
}

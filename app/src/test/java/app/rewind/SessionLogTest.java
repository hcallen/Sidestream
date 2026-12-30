package app.rewind;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

/** Session logs (owner, 2026-12-29): what Sidestream did each time it was opened, as many as Settings says. */
public class SessionLogTest {
    private static final long MINUTE = 60_000;
    /** Later than any session another test left going on; each test goes on from where the last one stopped. */
    private static long clock = 4_000_000_000_000L;

    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private android.content.Context appBefore;
    private File dirBefore;
    private Store store;

    @Before public void ownFolder() {
        appBefore = Provider.app;
        dirBefore = Crashes.dir;
        SessionLog.flush(); // what other tests noted goes where it was going
        FakePrefs.App app = new FakePrefs.App(folder.getRoot());
        Provider.app = app;
        store = new Store(app);
        Crashes.dir = new File(folder.getRoot(), "logs");
        reopened();
    }

    @After public void back() {
        SessionLog.flush();
        Provider.app = appBefore;
        Crashes.dir = dirBefore;
    }

    /** Left, and opened again an hour later: a new session. */
    private static void reopened() {
        SessionLog.add(clock, "App: Before");
        SessionLog.left(clock);
        clock += 60 * MINUTE;
        SessionLog.back(clock);
    }

    private static String newest() throws Exception {
        return new String(Files.readAllBytes(Crashes.list(SessionLog.PREFIX)[0].toPath()), StandardCharsets.UTF_8);
    }

    @Test public void eachOpeningHasItsOwnLogAndAShortBreakDoesnt() throws Exception {
        SessionLog.add(clock, "Screen: MainActivity");
        SessionLog.flush();
        int before = Crashes.list(SessionLog.PREFIX).length;
        SessionLog.left(clock);
        SessionLog.back(clock += 9 * MINUTE);
        SessionLog.add(clock, "Screen: MultiView");
        SessionLog.flush();
        assertEquals("back within ten minutes: the same one", before, Crashes.list(SessionLog.PREFIX).length);
        assertTrue(newest(), newest().contains("Screen: MainActivity") && newest().contains("Screen: MultiView"));
        SessionLog.left(clock);
        SessionLog.add(clock, "App: To the background");
        SessionLog.back(clock += 11 * MINUTE);
        SessionLog.add(clock, "Screen: GuideActivity");
        SessionLog.flush();
        assertEquals("longer: a new one", before + 1, Crashes.list(SessionLog.PREFIX).length);
        assertTrue(newest(), newest().startsWith("Sidestream: " + BuildConfig.VERSION_NAME) && newest().contains("Screen: GuideActivity"));
        assertFalse("what came before stays in the one before", newest().contains("To the background"));
    }

    @Test public void onlyAsManyAsAskedAreKeptAndOffKeepsNone() throws Exception {
        assertEquals("five unless said otherwise (owner, 2026-12-29)", 5, store.keepSessions());
        assertEquals(5, store.keepCrashes());
        for (int i = 0; i < 12; i++) {
            SessionLog.add(clock, "Screen: Number" + i);
            SessionLog.flush();
            reopened();
        }
        assertEquals(5, Crashes.list(SessionLog.PREFIX).length);
        assertTrue("the newest stay", newest().contains("Number11"));
        store.setKeepSessions(10);
        for (int i = 12; i < 24; i++) {
            SessionLog.add(clock, "Screen: Number" + i);
            SessionLog.flush();
            reopened();
        }
        assertEquals(10, Crashes.list(SessionLog.PREFIX).length);
        store.setKeepSessions(0);
        SessionLog.prune();
        SessionLog.add(clock, "Screen: Secret");
        SessionLog.flush();
        assertEquals("off: deleted, and nothing written", 0, Crashes.list(SessionLog.PREFIX).length);
        assertTrue(SessionLog.pageHtml().contains("Session logs are off."));
        store.setKeepSessions(10);
        SessionLog.add(clock, "Screen: Again");
        SessionLog.flush();
        assertEquals(1, Crashes.list(SessionLog.PREFIX).length);
        assertFalse("nor later", newest().contains("Secret"));
    }

    @Test public void crashReportsCanBeFewerOrOff() throws Exception {
        assertTrue(Crashes.dir.mkdirs());
        for (int i = 1; i <= 12; i++) Files.write(new File(Crashes.dir, Crashes.PREFIX + i + ".txt").toPath(), "Time: x\n\nboom".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(Crashes.dir, Crashes.TRAIL_FILE).toPath(), new byte[]{1});
        Crashes.prune();
        assertEquals(5, Crashes.list(Crashes.PREFIX).length);
        assertEquals("the newest first", 12, Crashes.stamp(Crashes.list(Crashes.PREFIX)[0]));
        store.setKeepCrashes(0);
        Crashes.prune();
        assertEquals(0, Crashes.list(Crashes.PREFIX).length);
        assertFalse("nor the trail kept for the next one", new File(Crashes.dir, Crashes.TRAIL_FILE).exists());
        assertTrue(Crashes.pageHtml().contains("Crash reports are off."));
        assertTrue("a crash writes none", Sources.main("Crashes").contains("if (keep() > 0) write(now, report("));
    }

    @Test public void aLogNeverGrowsPastItsLimit() throws Exception {
        SessionLog.add(clock, "Screen: TheFirst");
        SessionLog.flush();
        char[] much = new char[1000];
        Arrays.fill(much, 'x');
        Arrays.fill(much, 0, 100, 'é'); // two bytes each
        for (int i = 0; i < 80; i++) {
            SessionLog.add(clock, "Event: " + i + " " + new String(much));
            if (i % 7 == 0) SessionLog.flush();
            assertTrue(Crashes.list(SessionLog.PREFIX)[0].length() <= SessionLog.MAX_BYTES);
        }
        SessionLog.flush();
        String log = newest();
        assertTrue("many at once", log.length() > SessionLog.MAX_BYTES / 4);
        char[] endless = new char[500_000];
        Arrays.fill(endless, 'y');
        assertFalse(log.contains("TheFirst"));
        assertTrue(log.startsWith("Sidestream: ") && log.contains("Event: 79 "));
        int kept = log.trim().split("\n").length - 2; // its two first lines are no events
        assertTrue(SessionLog.pageHtml().contains("Events: " + kept + "<"));
        for (String line : log.trim().split("\n")) assertTrue("no line cut in two: " + line, line.matches("(Sidestream: .*|\\(older events removed\\)|\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d  Event: .*)"));
        for (int i = 0; i < 200; i++) SessionLog.add(clock, "Event: " + i + " " + new String(endless));
        SessionLog.flush();
        assertTrue("one burst of endless events", Crashes.list(SessionLog.PREFIX)[0].length() <= SessionLog.MAX_BYTES);
        assertTrue(newest().contains("Event: 199 "));
    }

    /** Owner, 2026-12-29: "multiview doesn't mean anything since all streams are considered multiview even if only one stream is playing". */
    @Test public void screensAreLoggedByTheNameTheyHaveInTheApp() throws Exception {
        assertEquals("Player", Crashes.screenName(MultiView.class));
        assertEquals("Home", Crashes.screenName(MainActivity.class));
        assertEquals("Schedule", Crashes.screenName(GuideActivity.class));
        assertEquals("Phone & computer", Crashes.screenName(PhoneActivity.class));
        assertEquals("Settings", Crashes.screenName(SettingsActivity.class));
        assertTrue(Sources.main("App").contains("Crashes.note(\"Screen: \" + Crashes.screenName(a.getClass()));"));
        assertTrue("a crash report's Where too", Sources.main("Crashes").contains(": screenName(a.getClass()) + (App.visible()"));
    }

    /** "include the links", and "make sure relative information has a TAG: infront of it" (owner, 2026-12-29). A crash report has neither link nor name. */
    @Test public void aStreamIsLoggedWithItsLinkEachPartTagged() {
        NowOnTv.Now live = new NowOnTv.Now("Night sky tour", "StarWatch", "Kick", true, "https://kick.com/starwatch");
        NowOnTv.Now past = new NowOnTv.Now("Chess finals", "QueenSide", "Twitch", false, "https://www.twitch.tv/videos/1?t=0h5m0s");
        past.page = "https://www.twitch.tv/videos/1";
        assertEquals("Service: Kick · Type: Live · Stream URL: https://kick.com/starwatch", Crashes.playingTagged(Collections.singletonList(live)));
        past.active = true;
        assertEquals("Multi-view: 2 streams | Service: Kick · Type: Live · Stream URL: https://kick.com/starwatch | Service: Twitch · Type: Past · Stream URL: https://www.twitch.tv/videos/1 · Highlighted: Yes",
                Crashes.playingTagged(Arrays.asList(live, past)));
        assertEquals("a place with nothing in it yet isn't a stream", "Service: Twitch · Type: Past · Stream URL: https://www.twitch.tv/videos/1",
                Crashes.playingTagged(Arrays.asList(past, new NowOnTv.Now("", "", "", false, ""))));
        assertEquals("Nothing", Crashes.playingTagged(Collections.emptyList()));
        assertEquals("Service: Kick · Type: Live", Crashes.stream(live, false));
    }

    /** Every event starts with a tag to find it by. */
    @Test public void everyEventHasATag() throws Exception {
        int seen = 0;
        for (File f : Sources.mainFiles()) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Crashes\\.(?:note|log|warn)\\((?:[a-z]+ \\? )?\"([^\"]*)\"").matcher(Sources.main(f.getName()));
            while (m.find()) {
                assertTrue(f.getName() + ": " + m.group(1), m.group(1).matches("[A-Z][A-Za-z &-]*: ?.*"));
                seen++;
            }
        }
        assertTrue("found only " + seen, seen > 15);
    }

    @Test public void theWebsitesListCountsEventsAndCrashes() throws Exception {
        SessionLog.add(clock, "Screen: MainActivity");
        SessionLog.add(clock, "Playing: Service: Kick");
        SessionLog.flush();
        Files.write(new File(Crashes.dir, Crashes.PREFIX + (clock + 5) + ".txt").toPath(), "Time: x\n\nboom".getBytes(StandardCharsets.UTF_8));
        String html = SessionLog.pageHtml(), first = html.substring(0, html.indexOf("</details>"));
        assertTrue(first, first.contains("Events: 2</span> <span style='color:var(--bad)'>Crashes: 1</span>") && first.contains("Playing: Service: Kick"));
        assertTrue(html.contains("clearLogs('sessions')"));
        // Refresh before deleting, and still there with nothing to delete (owner, 2026-12-29: "a refresh button added for the session logs and crash logs").
        for (String what : new String[]{"sessions", "crashes"}) {
            ScreensTest.inOrder(Crashes.buttons(what, "Delete"), "loadPart('" + what + "')", ">Refresh</button>", "clearLogs('" + what + "')");
            String empty = Crashes.buttons(what, null);
            assertTrue(empty.contains("loadPart('" + what + "')") && !empty.contains("clearLogs"));
        }
        assertTrue(Sources.main("Crashes").contains("+ buttons(\"crashes\", null);") && Sources.main("SessionLog").contains("+ Crashes.buttons(\"sessions\", null);"));
        assertTrue("known again by its start", html.contains("<details class=crash data-k="));
        SessionLog.clear();
        assertTrue(SessionLog.pageHtml().contains("No session logs saved."));
    }

    @Test public void bothNumbersAreOnTheTvAndInABackup() throws Exception {
        String about = Sources.method(Sources.main("SettingsActivity"), "    private void about() {");
        assertFalse("Diagnostics is in History & storage alone (owner, 2026-12-29)", about.contains("Diagnostics"));
        assertFalse("not in two places", about.contains("keep(\""));
        // In History & storage, each right above deleting them (owner, 2026-12-29); the saved chat stats stay with Chat stats.
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void history() {"), "for (HistoryActions.Item it : shown.items)",
                "if (it.id.equals(\"sessionlogs\")) keep(\"keepSessions\"", "if (it.id.equals(\"crashes\")) keep(\"keepCrashes\"", "if (it.id.equals(\"chatstats\")) link(", "clearRow(it.label,");
        java.util.Map<String, String> groups = new java.util.HashMap<>();
        for (HistoryActions.Item it : HistoryActions.items(store, 0)) groups.put(it.id, it.group);
        assertEquals("Diagnostics", groups.get("sessionlogs"));
        assertEquals("Diagnostics", groups.get("crashes"));
        assertEquals("Stats", groups.get("chatstats"));
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void readHistory(Runnable first, Runnable then, int keepIdx) {"),
                "SessionLog.prune();", "Crashes.prune();", "HistoryActions.items(store, saved)");
        for (String key : new String[]{"keepSessions", "keepCrashes"}) {
            assertTrue(Backup.valid("settings", key, "i", 5));
            assertFalse(Backup.valid("settings", key, "s", "5"));
        }
        assertEquals("Off", SessionLog.keepLabel(0));
    }

    /** Which services didn't answer is said once, not at every check: offline, those lines would push all others out of a crash report. */
    @Test public void aServiceThatDoesntAnswerIsLoggedOnce() throws Exception {
        for (Service s : Service.values()) Diagnostics.serviceChecked(s, 100);
        Diagnostics.unansweredNow(); // whatever another test left
        Diagnostics.serviceChecked(Service.KICK, -1);
        assertEquals("Kick", Diagnostics.unansweredNow());
        Diagnostics.serviceChecked(Service.KICK, -1);
        assertNull("the same at the next check", Diagnostics.unansweredNow());
        Diagnostics.serviceChecked(Service.KICK, 200);
        assertEquals("", Diagnostics.unansweredNow());
        assertNull(Diagnostics.unansweredNow());
        ScreensTest.inOrder(Sources.main("MainActivity"), "if (r.interrupted) return; // home was closed", "Diagnostics.tellUnanswered(services);");
        Diagnostics.serviceChecked(Service.KICK, -1);
        Diagnostics.unansweredNow();
        Diagnostics.serviceChecked(Service.TWITCH, 100);
        File dir = Crashes.dir;
        Crashes.dir = null; // no writing by itself
        Diagnostics.tellUnanswered(java.util.Collections.singleton(Service.TWITCH)); // Kick unfollowed: no longer said to be silent
        Crashes.dir = dir;
        SessionLog.add(clock, "Screen: After");
        SessionLog.flush();
        assertTrue(newest().contains("Screen: After"));
        assertFalse("and not said to answer again", newest().contains("answers again"));
        assertNull(Diagnostics.unansweredNow());
        assertFalse(Diagnostics.rows(new java.util.HashMap<>()).containsKey("Kick check"));
    }

    /** A restored or synced setup with fewer kept, or none, deletes what is over at once; so does a download, before it's made. */
    @Test public void aRestoreAndTheDownloadKeepNoMoreThanAsked() throws Exception {
        ScreensTest.inOrder(Sources.main("Backup"), "commit(ready);", "SessionLog.prune();", "Crashes.prune();");
        SessionLog.add(clock, "Screen: Secret");
        SessionLog.flush();
        assertTrue(Crashes.list(SessionLog.PREFIX).length > 0);
        ((FakePrefs.App) Provider.app).file("settings").edit().putInt("keepSessions", 0).apply(); // as a restore brings it
        SessionLog.prune();
        assertEquals(0, Crashes.list(SessionLog.PREFIX).length);
        ScreensTest.inOrder(Sources.main("Crashes"), "static void export(", "SessionLog.prune();", "prune();", "out.write(");
    }

    @Test public void theLogSaysWhyLowMemoryModeIsOn() throws Exception {
        File dir = Crashes.dir;
        Crashes.dir = null; // no writing by itself: the events only wait
        try {
            android.content.SharedPreferences settings = ((FakePrefs.App) Provider.app).file("settings");
            MemoryWatch.tell(store, () -> 1); // off all along: nothing to say
            MemoryWatch.low(android.os.SystemClock.uptimeMillis());
            MemoryWatch.tell(store, () -> 200L << 20);
            MemoryWatch.tell(store, () -> 100L << 20); // Android says it again: no second line
            MemoryWatch.low(android.os.SystemClock.uptimeMillis() - MemoryWatch.LASTS_MS);
            MemoryWatch.tell(store, () -> 1);
            settings.edit().putBoolean("lowMemory", true).apply();
            MemoryWatch.tell(store, () -> 312L << 20);
            settings.edit().putBoolean("lowMemory", false).apply();
            MemoryWatch.tell(store, () -> 1);
            settings.edit().putBoolean("lowMemory", true).apply();
            MemoryWatch.tell(store, () -> -1); // not known
            settings.edit().remove("lowMemory").apply(); // a restored backup without it
            MemoryWatch.tell(store, () -> 1);
        } finally {
            MemoryWatch.low(android.os.SystemClock.uptimeMillis() - MemoryWatch.LASTS_MS);
            Crashes.dir = dir;
        }
        SessionLog.flush();
        String log = newest();
        java.util.List<String> said = new java.util.ArrayList<>();
        for (String line : log.split("\n")) if (line.contains("Low memory mode: ")) said.add(line.substring(line.indexOf("mode: ") + 6));
        assertEquals(Arrays.asList("On for now · Reason: The TV ran low on memory · Free memory: " + Stats.bytes(200L << 20),
                "Off · Reason: No low memory for a while",
                "On · Reason: Turned on in Settings · Free memory: " + Stats.bytes(312L << 20),
                "Off · Reason: Turned off in Settings",
                "On · Reason: Turned on in Settings",
                "Off · Reason: Settings restored"), said);
    }

    /** What was noted a moment ago isn't written yet: it goes too, or the deleted log would be back at once. */
    @Test public void deletingTakesWhatIsNotWrittenYetToo() {
        SessionLog.add(clock, "Screen: Written");
        SessionLog.flush();
        SessionLog.add(clock, "Screen: Waiting");
        SessionLog.clear();
        SessionLog.flush();
        assertEquals(0, Crashes.list(SessionLog.PREFIX).length);
    }

    @Test public void deletedIsSaidOnlyWhenItWas() throws Exception {
        String page = Sources.main("WebPage");
        assertTrue(page.contains("if(!r.ok)throw r;return r.text()}).then(function(t){var d=$('d_'+p);if(d){var back=hold(d);d.innerHTML=t;back()}return true})"));
        assertTrue(page.contains("loadPart(p,'clear').then(function(done){if(done&&!$('d_'+p).querySelector('details'))say("));
    }

    @Test public void theSettingsInAReportSayWhatWasChanged() {
        String said = TvSpecs.settings(Collections.singletonMap("maxQuality", 720));
        assertTrue(said, said.startsWith("language=default maxQuality=720 "));
    }

    /** A log past its size is made again shorter; one being read meanwhile (the website, a download) is still whole. */
    @Test public void aLogBeingReadIsNeverFoundCut() throws Exception {
        char[] much = new char[900];
        Arrays.fill(much, 'x');
        for (int i = 0; i < 60; i++) SessionLog.add(clock, "Event: " + i + " " + new String(much));
        SessionLog.flush();
        File log = Crashes.list(SessionLog.PREFIX)[0];
        String before = newest();
        for (int i = 60; i < 80; i++) SessionLog.add(clock, "Event: " + i + " " + new String(much));
        File left = new File(Crashes.dir, "session.tmp");
        String read;
        try (java.io.FileInputStream reader = new java.io.FileInputStream(log)) { // opened just before, read just after
            SessionLog.flush();
            java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
            byte[] some = new byte[8192];
            for (int n; (n = reader.read(some)) > 0; ) all.write(some, 0, n);
            read = new String(all.toByteArray(), StandardCharsets.UTF_8);
        }
        assertEquals(before, read);
        assertTrue(newest().contains("(older events removed)") && newest().contains("Event: 79 "));
        assertFalse("nothing left beside it", left.exists());
        // One cut short by Sidestream closing isn't a log, and goes with the logs when they are deleted.
        Files.write(left.toPath(), "Stream URL: ".getBytes(StandardCharsets.UTF_8));
        for (File f : Crashes.list(SessionLog.PREFIX)) assertNotEquals(left.getName(), f.getName());
        SessionLog.clear();
        assertFalse(left.exists());
    }

    /** What happened while the logs were off is in none, even when they are switched on again before the next writing. */
    @Test public void whatHappenedWhileOffIsNeverWritten() throws Exception {
        android.content.SharedPreferences settings = ((FakePrefs.App) Provider.app).file("settings");
        SessionLog.add(clock, "Screen: Before");
        settings.edit().putInt("keepSessions", 0).apply(); // as a restore brings it
        SessionLog.add(clock += MINUTE, "Screen: Secret");
        settings.edit().putInt("keepSessions", 5).apply();
        SessionLog.add(clock += MINUTE, "Screen: After");
        SessionLog.flush();
        assertTrue(newest(), newest().contains("Screen: After"));
        assertFalse(newest(), newest().contains("Secret"));
        assertEquals("a log begins as they are switched on", clock, Crashes.stamp(Crashes.list(SessionLog.PREFIX)[0]));
        // On all along, nothing noted is lost, whoever tidies up meanwhile.
        SessionLog.add(clock, "Screen: Waiting");
        SessionLog.prune();
        SessionLog.flush();
        assertTrue(newest().contains("Screen: After") && newest().contains("Screen: Waiting"));
    }

    /** Deleted during a session: what comes next begins a new log, which doesn't say it goes back to before, nor count that time's crashes. */
    @Test public void afterDeletingTheNextLogBeginsThen() throws Exception {
        SessionLog.add(clock, "Screen: Before");
        SessionLog.flush();
        Files.write(new File(Crashes.dir, Crashes.PREFIX + (clock + 5) + ".txt").toPath(), "Time: x\n\nboom".getBytes(StandardCharsets.UTF_8));
        SessionLog.clear();
        SessionLog.add(clock += 20 * MINUTE, "Screen: After");
        assertFalse(SessionLog.pageHtml().contains("Crashes: "));
        assertEquals(clock, Crashes.stamp(Crashes.list(SessionLog.PREFIX)[0]));
        // Deleted while away: coming back is still a new session, whose log says when low memory mode is on (App.session).
        SessionLog.left(clock);
        SessionLog.clear();
        assertTrue(SessionLog.back(clock += 60 * MINUTE));
    }
}

package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class RegressionTest {
    @Test public void fragmentedChatDecodesUtf8OnlyAtEnd() throws Exception {
        WebSocketLite.Fragments f = new WebSocketLite.Fragments();
        assertNull(f.add(1, false, new byte[]{65, (byte) 0xc3}));
        assertTrue(f.pending());
        assertEquals("AéB", f.add(0, true, new byte[]{(byte) 0xa9, 66}));
        assertFalse(f.pending());
        assertThrows(IOException.class, () -> f.add(0, true, new byte[0]));
        assertNull(f.add(2, false, new byte[]{1}));
        assertNull(f.add(0, true, new byte[]{2}));
        assertNull(f.add(1, false, new byte[1 << 20]));
        assertThrows(IOException.class, () -> f.add(0, true, new byte[1]));
    }

    @Test public void pendingCodeInvalidAfterCancelOrSignOut() {
        OAuth.DeviceCode d = new OAuth.DeviceCode();
        d.generation = 5;
        assertTrue(d.current(5));
        assertFalse(d.current(6));
        d.cancel();
        assertFalse(d.current(5));
    }

    @Test public void rejectMalformedBackupWithoutCoercion() {
        assertFalse(Backup.valid("settings", "language", "b", false));
        assertFalse(Backup.valid("settings", "maxQuality", "i", 3000000000L));
        assertFalse(Backup.valid("settings", "evenVolume", "b", "false"));
        assertFalse(Backup.valid("settings", "homeHidden", "set", new JSONArray().put(1)));
        assertFalse(Backup.valid("keys", "key", "i", 10));
        assertFalse(Backup.valid("stats", "sessions", "l", 1));
        assertTrue(Backup.valid("settings", "catchUpSpeed", "f", 1));
        assertTrue(Backup.valid("settings", "homeHidden", "set", new JSONArray().put("test")));
        assertTrue(Backup.valid("stats", "total", "l", 100));
    }

    @Test public void firstBackupsWithoutStatsStillRestore() throws Exception {
        JSONObject old = new JSONObject().put("settings", new JSONObject()).put("follows", new JSONObject()).put("progress", new JSONObject());
        for (String part : new String[]{"settings", "follows", "progress"}) assertNotNull(Backup.section(old, part));
        assertNull(Backup.section(old, "stats"));
        assertNull(Backup.section(old, "keys"));
        old.put("stats", "damaged").remove("follows");
        assertThrows(Exception.class, () -> Backup.section(old, "stats"));
        assertThrows(Exception.class, () -> Backup.section(old, "follows"));
    }

    @Test public void onlyALiveSnapshotAtItsEndCatchesUpOnReturn() {
        int ended = androidx.media3.common.Player.STATE_ENDED, ready = androidx.media3.common.Player.STATE_READY;
        assertTrue(NativeStream.ranOut(true, true, ended));
        assertFalse(NativeStream.ranOut(true, true, ready));
        assertFalse(NativeStream.ranOut(true, false, ended));
        assertFalse(NativeStream.ranOut(false, true, ended));
    }

    @Test public void historyRowsStayUnlessTheSavedCountChanges() {
        SettingsActivity.Loaded<Integer> c = new SettingsActivity.Loaded<>();
        assertNull(c.shown);
        assertTrue(c.stale());
        assertTrue(c.loaded(9)); // the first count replaces "Loading…"
        assertFalse(c.stale()); // that redraw doesn't count again
        assertTrue(c.stale()); // clearing something else redraws with the count it has
        assertEquals(Integer.valueOf(9), c.shown);
        assertFalse(c.loaded(9));
        assertTrue(c.stale());
        assertTrue(c.loaded(0)); // saved chat stats cleared
    }

    @Test public void repeatedReadyThenErrorExhaustsRecovery() {
        NativeStream.Recovery r = new NativeStream.Recovery();
        for (int i = 0; i < 3; i++) {
            assertTrue(r.retry());
            r.second(true);
        }
        assertFalse(r.retry());
        for (int i = 0; i < 29; i++) r.second(true);
        r.second(false);
        r.second(true);
        assertFalse(r.retry());
        for (int i = 0; i < 30; i++) r.second(true);
        assertTrue(r.retry());
    }

    @Test public void shortPlaybackCountsOnlyPlayingInterval() {
        Stats.WatchClock clock = new Stats.WatchClock(new Stats.Session());
        assertEquals(0, clock.update(500, false));
        assertEquals(0, clock.update(3000, true));
        assertEquals(700, clock.update(3700, false));
        assertEquals(0, clock.update(4000, true));
        assertEquals(800, clock.update(4800, false));
        assertEquals(0, clock.update(20000, false));
    }

    @Test public void replaySharedUntilLastPaneLeaves() throws Exception {
        ReplayJobs<Integer> jobs = new ReplayJobs<>();
        LinkedBlockingQueue<Runnable> main = new LinkedBlockingQueue<>();
        File key = new File("test-replay");
        Runnable leave = jobs.join(key, main::add, () -> 9, ignored -> fail());
        int[] received = {0};
        jobs.join(key, main::add, () -> 10, result -> received[0] = result);
        leave.run();
        main.poll(3, TimeUnit.SECONDS).run();
        assertEquals(9, received[0]);
        CountDownLatch started = new CountDownLatch(1);
        Runnable cancel = jobs.join(key, main::add, () -> {
            started.countDown();
            Thread.sleep(10000);
            return 1;
        }, ignored -> fail());
        assertTrue(started.await(3, TimeUnit.SECONDS));
        cancel.run();
        main.poll(3, TimeUnit.SECONDS).run();
    }

    @Test public void corruptWholeChatIsACacheMiss() throws Exception {
        assertNull(ChatStats.Whole.cached("{".getBytes(StandardCharsets.UTF_8)));
        assertNull(ChatStats.Whole.cached("{}".getBytes(StandardCharsets.UTF_8)));
        ChatStats.Whole good = new ChatStats.Whole();
        good.durMs = 600000;
        good.samples = 30;
        assertEquals(30, ChatStats.Whole.cached(good.json().toString().getBytes(StandardCharsets.UTF_8)).samples);
        // a file an earlier build wrote, by hand: renaming a key in both directions would make every cached file a miss
        ChatStats.Whole old = ChatStats.Whole.cached(("{\"dur\":600000,\"total\":1200,\"busiestAt\":120000,\"samples\":30,\"avg\":2,"
                + "\"busiest\":9,\"chatters\":45,\"top\":[\"MoonLofi 12\"],\"emotes\":[\"Kappa 4\"],\"roles\":[],\"emoteUrl\":\"https://example.com/e.png\"}")
                .getBytes(StandardCharsets.UTF_8));
        assertEquals(600000, old.durMs);
        assertEquals(1200, old.total);
        assertEquals(120000, old.busiestAt);
        assertEquals(2, old.avg);
        assertEquals(9, old.busiest);
        assertEquals(45, old.chatters);
        assertEquals("[MoonLofi 12]", old.top.toString());
        assertEquals("[Kappa 4]", old.emotes.toString());
        assertEquals("https://example.com/e.png", old.emoteUrl);
    }

    @Test public void historyExportKeepsSeparateBroadcasts() throws Exception {
        JSONArray all = new JSONArray();
        for (int i = 0; i < 2; i++)
            all.put(new JSONObject().put("service", "demo").put("channelId", "demo" + i)
                    .put("videoId", "video" + i).put("title", "Title " + i));
        StringWriter writer = new StringWriter();
        ChatStatsHistory.export(writer, all, entry -> null);
        JSONObject download = new JSONObject(writer.toString());
        assertEquals("Sidestream", download.getString("app"));
        assertEquals(2, download.getJSONArray("streams").length());
    }

    @Test public void previewSheetFitsDecodedBudget() {
        assertEquals(1, Previews.sampleSize(640, 360));
        int sample = Previews.sampleSize(8000, 4000);
        assertTrue(8000 / sample * (4000 / sample) * 4 <= (6 << 20));
    }

    /**
     * Search's keyboard opens on a press of OK, asked for explicitly: the Fire TV's full-screen keyboard turns down an
     * implicit request (Android still counts it as shown, so nothing appears). Every keyboard Sidestream opens itself.
     */
    @Test public void keyboardIsAskedForExplicitly() throws Exception {
        String search = DriftTest.src("SearchActivity.java");
        assertTrue(search.contains("imm.showSoftInput(field, 0)"));
        for (File f : Sources.mainFiles()) {
            String code = Sources.text(f);
            assertFalse(f.getName(), code.contains("SHOW_IMPLICIT"));
        }
    }

    /** The multi-view picker without past streams (adding a live one) doesn't wait forever on them, so it can say none were found. */
    @Test
    public void pickerWithoutPastStreamsDoesNotWaitOnThem() throws Exception {
        String mv = DriftTest.src("MultiView.java");
        assertTrue(mv.contains("final boolean[] loadingPast = {cachedPast == null && onPickVideo != null};"));
        assertTrue(mv.contains("if (onPickVideo != null && cachedPast == null) {")); // the only place that clears it
        // Nor in a category, where past streams aren't listed at all.
        assertTrue(mv.contains("boolean waiting = loading[0] && kind.live() || loadingPast[0] && cat == null && kind.past() || browsing[0] && at.browses();"));
        assertTrue(mv.contains("if (!waiting && shown + listed == 0) {"));
    }

    /** Twitch's sign-in page shows the shared loading pop-up while each of its pages loads, and hides it when done. */
    @Test
    public void twitchSignInShowsLoading() throws Exception {
        String src = DriftTest.src("TwitchPlayerLogin.java");
        int started = src.indexOf("public void onPageStarted("), finished = src.indexOf("public void onPageFinished(");
        assertTrue(started > 0 && finished > started);
        assertTrue(src.substring(started, finished).contains("ProgressPill.of(TwitchPlayerLogin.this).begin(\"page\", I18n.t(\"Loading…\"));"));
        assertTrue(src.substring(finished).startsWith("public void onPageFinished(WebView view, String url) {\n                ProgressPill.of(TwitchPlayerLogin.this).end(\"page\");"));
    }
}

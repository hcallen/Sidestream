package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Streams that don't save replays (Kick recordings off, YouTube rewinding off, or further back than YouTube keeps):
 * only reachable positions are offered. Watching live still works.
 */
public class ReplaysTest {
    private static final long H = 3_600_000L;
    private static final long NOW = 1_800_000_000_000L;

    @Test public void kickRecordingUsesSingleMetadataLookupAndCacheWriter() throws Exception {
        String replay = Sources.main("Replays");
        String recording = Sources.method(replay, "    static Video recording(");
        assertTrue("Provider resolves the recording and channel together when the numeric id is missing",
                recording.contains("c.numericId != 0"));
        String check = Sources.method(replay, "    static Boolean saved(Service");
        assertFalse("Channel lookup already records the policy", check.contains("rememberKick("));
        String channel = Sources.method(Sources.main("KickProvider"), "    Channel channel(");
        assertTrue("Only cache a second alias when it differs", channel.contains("!c.login.equalsIgnoreCase(slug)"));
    }

    @Test
    public void notSavedMeansNoReplay() {
        assertFalse(Replays.reachable(Service.KICK, false, NOW - 2 * H, 30 * 60_000L, NOW));
        assertTrue(Replays.reachable(Service.KICK, true, NOW - 2 * H, 30 * 60_000L, NOW));
        assertTrue(Replays.reachable(Service.KICK, null, NOW - 2 * H, 0, NOW)); // can't tell: tried
        assertFalse(Replays.reachable(Service.YOUTUBE, false, NOW - H, 0, NOW)); // rewinding off, even for a short one
    }

    /** YouTube keeps only the last 12 hours of a longer stream (real case: Lofi Girl, live since 3 Nov, ~1,004 h). */
    @Test
    public void youTubeKeepsTheLastTwelveHours() {
        long started = NOW - 1004 * H;
        assertTrue(Replays.reachable(Service.YOUTUBE, true, started, 998 * H, NOW)); // 6 h behind live: still there
        assertFalse(Replays.reachable(Service.YOUTUBE, true, started, 0, NOW)); // the start, 1,004 h back: gone
        assertFalse(Replays.reachable(Service.YOUTUBE, true, started, 990 * H, NOW)); // 14 h back
        assertTrue(Replays.reachable(Service.YOUTUBE, true, NOW - 11 * H, 0, NOW)); // a stream under 12 h: from the start
        assertTrue(Replays.reachable(Service.YOUTUBE, null, 0, 0, NOW)); // start unknown: tried
        assertTrue(Replays.reachable(Service.YOUTUBE, null, started, 0, NOW)); // not live now (ended since): its recording plays whole
        // Other sites keep the whole stream
        assertTrue(Replays.reachable(Service.TWITCH, true, started, 0, NOW));
        assertTrue(Replays.reachable(Service.RUMBLE, null, started, 0, NOW));
    }

    /** Jump to live leaves the recording for the live stream itself on every service: Rumble's stayed in it, without its live chat. */
    @Test
    public void jumpToLiveOpensTheLiveStream() throws Exception {
        for (Service service : Service.values()) {
            Video v = new Video();
            v.service = service;
            v.id = "rec1";
            v.channelId = "user/ann";
            v.channelName = "Ann";
            v.live = true;
            Channel c = StreamView.liveOf(v);
            assertTrue(service + " opens live", c.live);
            assertEquals(service, c.service);
            assertEquals("user/ann", c.id);
            assertEquals("Ann", c.name);
            assertEquals(service + ": only YouTube's recording is the live video", service == Service.YOUTUBE ? "rec1" : "", c.liveVideoId);
        }
        assertTrue(Sources.method(Sources.main("StreamView"), "final void jumpToLive()").contains("host.switchTo(this, liveOf(video()));"));
        for (String player : new String[]{"NativeStream", "WebStream"})
            assertFalse(player + " has no way of its own", Sources.main(player).contains("void jumpToLive("));
    }

    /** Read off the live watch page (real pages, 2026-12-15: Lofi Girl's on, NASA's off). */
    @Test
    public void youTubeSaysWhetherItRewinds() {
        assertEquals(Boolean.TRUE, YouTubeWeb.dvrIn("{\"isLiveContent\":true,\"isLiveDvrEnabled\":true,\"liveChunkReadahead\":3,\"isLiveNow\":true}"));
        assertEquals(Boolean.FALSE, YouTubeWeb.dvrIn("{\"isLiveDvrEnabled\":false,\"isLowLatencyLiveStream\":false,\"isLiveNow\":true}"));
        assertNull(YouTubeWeb.dvrIn("{\"isLiveDvrEnabled\":false,\"isLiveNow\":false}")); // ended since: not a live stream's limit
        assertNull(YouTubeWeb.dvrIn("{\"isLiveContent\":true}")); // a page that doesn't say
    }

    @Test
    public void liveMenusGreyOutUnreachableOptionsAndKeepPastPlayback() {
        Video v = new Video();
        v.live = true;
        v.service = Service.YOUTUBE;
        Store.Progress p = new Store.Progress();
        p.positionMs = 3 * H;
        p.durationMs = 4 * H;
        java.util.List<Sheet.Row> rows = new java.util.ArrayList<>();
        boolean[] watched = {false};
        Runnable live = () -> watched[0] = true;
        // DVR off even when the channel listing omitted the start time: popup stays with unavailable options greyed out.
        Ui.replayRows(rows, null, v, p, false, NOW, live, false);
        assertEquals(3, rows.size());
        assertNull(rows.get(0).off);
        rows.get(0).action.run();
        assertTrue(watched[0]);
        assertEquals("▶  Resume", rows.get(1).title);
        assertEquals(Replays.NOT_AVAILABLE, rows.get(1).off);
        assertEquals("⏮  Watch from the start", rows.get(2).title);
        assertEquals(Replays.NOT_AVAILABLE, rows.get(2).off);
        rows.clear();
        // 14 h YouTube live stream with DVR on: Resume (3 h in) enabled, Start (0) greyed out.
        v.startedAt = NOW - 14 * H;
        Ui.replayRows(rows, null, v, p, true, NOW, live, false);
        assertEquals(3, rows.size());
        assertNull(rows.get(0).off);
        assertEquals("▶  Resume", rows.get(1).title);
        assertNull(rows.get(1).off);
        assertEquals("⏮  Watch from the start", rows.get(2).title);
        assertEquals(Replays.NOT_AVAILABLE, rows.get(2).off);
        rows.clear();
        // Kick VOD off: Watch live enabled, Resume and Watch from the start greyed out.
        v.service = Service.KICK;
        Ui.replayRows(rows, null, v, p, false, NOW, live, false);
        assertEquals(3, rows.size());
        assertNull(rows.get(0).off);
        assertEquals(Replays.NOT_AVAILABLE, rows.get(1).off);
        assertEquals(Replays.NOT_AVAILABLE, rows.get(2).off);
        rows.clear();
        // Still asking Kick whether it keeps the stream: Watch live works at once, the other two wait for the answer.
        Ui.replayRows(rows, null, v, p, null, NOW, live, true);
        assertEquals(3, rows.size());
        assertNull(rows.get(0).off);
        assertEquals("Checking the stream…", rows.get(1).off);
        assertEquals("Checking the stream…", rows.get(2).off);
        rows.clear();
        // Past recording: both enabled regardless of live replay flag.
        v.live = false;
        Ui.replayRows(rows, null, v, p, false, NOW, live, false);
        assertEquals(2, rows.size());
        assertEquals("▶  Resume", rows.get(0).title);
        assertNull(rows.get(0).off);
        assertEquals("⏮  Start from the beginning", rows.get(1).title);
        assertNull(rows.get(1).off);
    }

    @Test
    public void nonContinuableLiveStreamsHideTileProgressBarAndBadge() {
        Video v = new Video();
        v.service = Service.YOUTUBE;
        v.live = true;
        v.startedAt = NOW - 14 * H;
        Store.Progress p = new Store.Progress();
        p.live = true;
        p.positionMs = H; // 13 h behind live -> outside 12 h window
        p.durationMs = 14 * H;
        // DVR off -> no progress bar
        assertEquals(0f, Ui.tileProgress(v, p, false, NOW), 0f);
        // DVR on, spot > 12 h behind -> no progress bar
        assertEquals(0f, Ui.tileProgress(v, p, true, NOW), 0f);
        // DVR on, spot 3 h in (11 h behind) -> shows progress bar
        p.positionMs = 3 * H;
        assertTrue(Ui.tileProgress(v, p, true, NOW) > 0f);
        // Service without live recordings (Odysee) -> no progress bar or badge
        v.service = Service.ODYSEE;
        assertEquals(0f, Ui.tileProgress(v, p), 0f);
        assertFalse(Ui.tileStarted(v, p));
        // Past stream keeps its progress bar and badge
        v.live = false;
        p.live = false;
        assertTrue(Ui.tileProgress(v, p) > 0f);
        assertTrue(Ui.tileStarted(v, p));
    }

    @Test
    public void nonRewindableLiveChannelsCannotRewindAndMissingStartOpensAsLive() {
        Channel kick = new Channel();
        kick.service = Service.KICK;
        kick.live = true;
        kick.hasPastStreams = false;
        assertFalse(Replays.canRewind(kick));
        kick.hasPastStreams = true;
        assertTrue(Replays.canRewind(kick));
        kick.live = false;
        assertFalse(Replays.canRewind(kick));
        Channel odysee = new Channel();
        odysee.service = Service.ODYSEE;
        odysee.live = true;
        assertFalse(Replays.canRewind(odysee));

        Video yt = new Video();
        yt.service = Service.YOUTUBE;
        yt.live = true;
        yt.startedAt = 0;
        assertTrue(Ui.openAsLiveChannel(yt, true));
        yt.startedAt = NOW - 2 * H;
        assertTrue(Ui.openAsLiveChannel(yt, false));
        assertFalse(Ui.openAsLiveChannel(yt, true));
        assertFalse(Ui.openAsLiveChannel(yt, null));

        // 14 h YouTube live stream with DVR on: start (0) is outside the 12 h window, 3 h in is reachable.
        yt.startedAt = NOW - 14 * H;
        assertFalse(Replays.canPlay(yt, true, 0, NOW));
        assertTrue(Replays.canPlay(yt, true, 3 * H, NOW));

        // YouTube live options wait for a confirmed DVR recording before offering "Watch from the start".
        Channel ytCh = new Channel();
        ytCh.service = Service.YOUTUBE;
        ytCh.live = true;
        ytCh.liveVideoId = "testLiveId";
        assertFalse(Replays.canStart(ytCh, null));
        Video ytRec = new Video();
        ytRec.service = Service.YOUTUBE;
        ytRec.id = "testLiveId";
        ytRec.live = true;
        ytRec.startedAt = System.currentTimeMillis() - H;
        assertTrue(Replays.canStart(ytCh, ytRec));
    }

    @Test
    public void bothMenusCheckBeforeOfferingActions() throws Exception {
        String ui = DriftTest.src("Ui.java");
        String code = Sources.method(ui, "    private static void liveChoices(Activity a, String title, Runnable live, Video v, Store.Progress p, Boolean saved,");
        // Watch live is offered at once (owner, 2026-12-21: on Live now, during a check of who's live, it didn't come);
        // what's looked up comes meanwhile, on threads a refresh doesn't fill, and the menu is then drawn again.
        ScreensTest.inOrder(code, "Sheet s = Sheet.show(", "replayRows(rows, a, now[0].v, p, now[0].saved", "if (ask == null) return;",
                "s.onClose(() -> {", "closed.set(true);", "pill.end(key);", "Workers.asked(() -> {", "if (closed.get()) return;",
                "got = ask.get();", "} catch (RuntimeException e) {", "got = new Found(v, Boolean.FALSE);",
                "pill.end(key);", "checking[0] = false;", "if (Sheet.current(a) == s) s.refresh();");
        // Review, 2026-12-21: the pill went with the menu only when the answer came; a look-up that threw left it up for good.
        assertFalse(code.contains("Workers.run("));
        // A stream you've started asks whether the site keeps it, through the same menu.
        assertTrue(Sources.method(ui, "    private static void liveChoices(Activity a, String title, Runnable live, Video v, Store.Progress p) {")
                .contains("liveChoices(a, title, live, v, p, known, ask ? () -> new Found(v, Replays.saved(v)) : null);"));
        // Holding OK on a video doesn't offer what OK itself does (watch live, resume, start over), so it checks nothing first (owner, 2026-12-20).
        String hold = Sources.method(ui, "    static void videoOptions(");
        for (String no : new String[]{"replayRows(", "liveChoices(", "resumeRow(", "startOverRow(", "Watch live"}) assertFalse(no, hold.contains(no));
        assertTrue(hold.contains("Watch later"));
        assertTrue(ui.contains("final Video v = Replays.recording(c, 0);"));
        assertTrue(DriftTest.src("LiveScrub.java").contains("final Video v = Replays.recording(ch, at);"));
        String sheet = DriftTest.src("Sheet.java");
        assertTrue(sheet.contains("if (r.off != null) {\n            Ui.notice(a, I18n.t(r.off));\n            return;\n        }"));
        assertTrue(sheet.contains("if (r.off != null) for (int i = 0; i < row.getChildCount(); i++) row.getChildAt(i).setAlpha(0.4f);"));
        assertEquals("Replay not available", Replays.NOT_AVAILABLE);
        assertFalse(ui.contains("recording isn't available") || DriftTest.src("LiveScrub.java").contains("recording isn't available"));
    }

    private static Store.Progress place(long positionMs, long durationMs, long at) {
        Store.Progress p = new Store.Progress();
        p.live = true;
        p.positionMs = positionMs;
        p.durationMs = durationMs;
        p.updatedAt = at;
        return p;
    }

    /** A 24/7 YouTube stream watched days ago: no badge, also before Sidestream has looked up whether it can be rewound. */
    @Test
    public void aPlaceYouTubeNoLongerKeepsIsNotInProgress() {
        Video v = new Video();
        v.service = Service.YOUTUBE;
        v.live = true;
        v.startedAt = NOW - 1000 * H;
        assertFalse("20 h behind", Replays.canContinue(v, place(980 * H, 980 * H, NOW - 20 * H), null, NOW));
        assertTrue("11 h behind", Replays.canContinue(v, place(989 * H, 989 * H, NOW - 11 * H), null, NOW));
        assertFalse("rewinding turned off since", Replays.canContinue(v, place(989 * H, 989 * H, NOW - 11 * H), false, NOW));
        v.startedAt = 0; // not known: from when the place was saved
        assertFalse("left at its live end 20 h ago", Replays.canContinue(v, place(5 * H, 5 * H, NOW - 20 * H), null, NOW));
        assertFalse("13 h behind when left", Replays.canContinue(v, place(H, 14 * H, NOW), null, NOW));
        assertTrue("left an hour ago", Replays.canContinue(v, place(5 * H, 5 * H, NOW - H), null, NOW));
        v.service = Service.TWITCH; // keeps the whole stream
        v.startedAt = NOW - 30 * H;
        assertTrue(Replays.canContinue(v, place(H, H, NOW - 29 * H), null, NOW));
        v.service = Service.ODYSEE; // keeps nothing while live
        assertFalse(Replays.canContinue(v, place(29 * H, 29 * H, NOW - H), null, NOW));
        v.service = Service.YOUTUBE;
        v.live = false; // ended: its recording plays whole
        assertTrue(Replays.canContinue(v, place(H, 14 * H, NOW - 99 * H), null, NOW));
    }

    /** Rumble's live playlist holds 4 h however long the stream has been on. */
    @Test
    public void aPlaceRumbleNoLongerKeepsIsNotInProgress() throws Exception {
        Video v = new Video();
        v.service = Service.RUMBLE;
        v.live = true;
        v.startedAt = NOW - 100 * H;
        Store.Progress gone = place(95 * H, 95 * H, NOW - 5 * H), kept = place(97 * H, 97 * H, NOW - 3 * H);
        assertFalse("5 h behind", Replays.canContinue(v, gone, null, NOW));
        assertTrue("3 h behind", Replays.canContinue(v, kept, null, NOW));
        assertEquals(0f, Ui.tileProgress(v, gone, null, NOW), 0f);
        assertTrue(Ui.tileProgress(v, kept, null, NOW) > 0f);
        java.util.List<Sheet.Row> rows = new java.util.ArrayList<>();
        Ui.replayRows(rows, null, v, gone, null, NOW, () -> { }, false);
        assertEquals("▶  Resume", rows.get(1).title);
        assertEquals(Replays.NOT_AVAILABLE, rows.get(1).off);
        assertNull("from the start opens at the earliest point", rows.get(2).off);
        v.live = false; // ended: its recording plays whole
        assertTrue(Replays.canContinue(v, gone, null, NOW));
        assertEquals("Kick keeps it all", 0, Replays.windowMs(Service.KICK));
        assertEquals("Twitch too", 0, Replays.windowMs(Service.TWITCH));
        assertTrue("the live bar goes back no further", Sources.main("LiveScrub").contains("Replays.windowMs(channel.service)"));
    }

    @Test
    public void aLiveChannelsTileFollowsTheSameRule() {
        long now = System.currentTimeMillis();
        Channel c = new Channel();
        c.service = Service.YOUTUBE;
        c.live = true;
        c.liveVideoId = "never-looked-up";
        Store.Progress p = place(970 * H, 970 * H, now - 30 * H);
        p.video = new Video();
        p.video.service = Service.YOUTUBE;
        p.video.id = c.liveVideoId;
        p.video.startedAt = now - 1000 * H;
        assertFalse("30 h behind", Replays.canContinue(c, p));
        p.positionMs = p.durationMs = 998 * H;
        assertTrue("2 h behind", Replays.canContinue(c, p));
        c.live = false;
        assertFalse("not on now", Replays.canContinue(c, p));
    }

    /** Every channel tile gets the badge from the one rule, and is drawn again when that changes. */
    @Test
    public void everyChannelTileCanSayInProgress() throws Exception {
        String ui = Sources.main("Ui");
        assertTrue(Sources.method(ui, "    static LinearLayout liveCard(").contains("liveStarted(store, ch)"));
        assertTrue(Sources.method(ui, "    static LinearLayout channelCard(").contains("inProgress(card, liveStarted(store, ch))"));
        assertTrue("the plain one isn't for others", ui.contains("private static LinearLayout channelCard(Context c, ImageLoader images, String name"));
        String home = Sources.main("MainActivity");
        assertTrue(Sources.method(home, "    private void drawnFrom(List<Object> to, Channel c, String status)").contains("Ui.liveStarted(store, c)"));
        String search = Sources.main("SearchActivity");
        assertTrue(Sources.method(search, "    private void showChannels(").contains("asLive(res, LiveState.liveNow())"));
        assertTrue(Sources.method(search, "    private void addTile(").contains("tiles.put(card, c)"));
        assertTrue(Sources.method(search, "    protected void onResume()").contains("Ui.inProgress(e.getKey(), Ui.liveStarted(store, e.getValue()))"));
    }

    private static Channel found(String id, boolean live) {
        Channel c = new Channel();
        c.service = Service.YOUTUBE;
        c.id = id;
        c.live = live;
        return c;
    }

    /** YouTube's channel search doesn't say who's live; the last live check does. */
    @Test
    public void searchShowsAChannelKnownToBeLiveAsLive() {
        Channel quiet = found("UCquiet", false), on = found("UCOn", false), already = found("UCalready", true);
        Channel checked = found("UCOn", true), older = found("UCalready", true);
        java.util.Map<String, Channel> liveNow = new java.util.HashMap<>();
        liveNow.put("youtube:ucon", checked);
        liveNow.put("youtube:ucalready", older);
        java.util.List<Channel> shown = SearchActivity.asLive(java.util.Arrays.asList(quiet, on, already), liveNow);
        assertEquals(3, shown.size());
        assertTrue("not known to be live", shown.get(0) == quiet);
        assertTrue("as the check found it", shown.get(1) == checked);
        assertTrue("the search's own answer is newer", shown.get(2) == already);
    }

    /** A live Twitch channel's page: whether its recording is kept isn't known, and that mustn't stop the page loading. */
    @Test
    public void aLiveTwitchChannelPageLoads() {
        Channel c = new Channel();
        c.service = Service.TWITCH;
        c.live = true;
        Video rec = new Video();
        rec.service = Service.TWITCH;
        rec.live = true;
        assertNull(ChannelActivity.recordingSaved(c, rec)); // was a NullPointerException
        assertNull(ChannelActivity.recordingSaved(c, null));
        c.service = rec.service = Service.KICK;
        c.hasPastStreams = false;
        assertEquals(Boolean.FALSE, ChannelActivity.recordingSaved(c, rec));
        c.hasPastStreams = true;
        assertEquals(Boolean.TRUE, ChannelActivity.recordingSaved(c, rec));
    }
}

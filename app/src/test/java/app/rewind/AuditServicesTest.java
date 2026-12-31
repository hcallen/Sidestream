package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

/** Audit of the services, 2026-12-31: when a stream is over, answers that say nothing, and what is asked for. */
public class AuditServicesTest {
    @After
    public void theRealYouTube() {
        YouTubeWeb.watch = YouTubeWeb.YOUTUBE;
    }

    private static Channel channel(Service s, String id) {
        Channel c = new Channel();
        c.service = s;
        c.id = id;
        return c;
    }

    /** What the check on a stream's end hears of {@code c} from this provider: live, over, or null when it can't tell. */
    private static Boolean heard(Provider p, Channel c) {
        Provider was = Provider.all.put(p.service(), p);
        try {
            return StreamView.liveNow(c);
        } finally {
            if (was == null) Provider.all.remove(p.service());
            else Provider.all.put(p.service(), was);
        }
    }

    // ---------------- YouTube: is the stream being watched over? ----------------

    private static YouTubeProvider youTube(YouTubeWebStandIn web) {
        YouTubeProvider yt = new YouTubeProvider();
        yt.web = web;
        return yt;
    }

    /** A channel whose page has a stream on or not, and past streams or not; its videos page has the upload "up1". */
    private static class YouTubeWebStandIn implements YouTubeProvider.Web {
        boolean live;
        boolean past = true;
        final List<String> read = new ArrayList<>(), asked = new ArrayList<>();

        @Override
        public boolean hasStream(String id) {
            throw new AssertionError("not a check of who's live");
        }

        @Override
        public YouTubeWeb.Page channel(String id, String tab) throws IOException {
            read.add(tab);
            YouTubeWeb.Page p = new YouTubeWeb.Page();
            p.channel = AuditServicesTest.channel(Service.YOUTUBE, id);
            p.channel.name = "Demo";
            boolean streams = tab.equals("streams");
            p.channel.live = streams && live;
            if (p.channel.live) p.channel.liveVideoId = "listed";
            if (streams ? past : true) {
                Video v = new Video();
                v.id = streams ? "past1" : "up1";
                p.videos.add(v);
            }
            return p;
        }

        /** "unlisted" is on, "down" can't be had, any other is over. */
        @Override
        public boolean stillLive(String id) throws IOException {
            asked.add(id);
            if (id.equals("down")) throw new IOException("page didn't come");
            return id.equals("unlisted");
        }
    }

    private static Channel watching(String video) {
        Channel c = channel(Service.YOUTUBE, "UCdemo");
        c.live = true;
        c.liveVideoId = video;
        c.liveTitle = "Opened";
        return c;
    }

    @Test
    public void anUnlistedYouTubeStreamIsNotOverWhileItsOwnPageSaysItsOn() {
        YouTubeWebStandIn web = new YouTubeWebStandIn();
        YouTubeProvider yt = youTube(web);
        assertEquals(Boolean.TRUE, heard(yt, watching("unlisted")));
        assertEquals(Boolean.FALSE, heard(yt, watching("ended")));
        assertNull("its page didn't come: nobody can tell", heard(yt, watching("down")));
        assertEquals("none named: the channel's page is all there is", Boolean.FALSE, heard(yt, watching("")));
        assertEquals(Arrays.asList("unlisted", "ended", "down"), web.asked);

        YouTubeWebStandIn on = new YouTubeWebStandIn();
        on.live = true;
        assertEquals(Boolean.TRUE, heard(youTube(on), watching("listed")));
        assertTrue("the channel's page said so already", on.asked.isEmpty());
    }

    @Test
    public void anUnlistedYouTubeStreamPlaysWhenItsChannelHasNoOtherOn() throws Exception {
        YouTubeProvider yt = youTube(new YouTubeWebStandIn());
        Channel c = yt.playbackChannel(watching("unlisted"));
        assertTrue(c.live);
        assertEquals("unlisted", c.liveVideoId);
        assertEquals("Opened", c.liveTitle);
        assertEquals("Demo", c.name);
        assertFalse(yt.playbackChannel(watching("ended")).live);
        assertFalse("the page kept for others stays as YouTube gave it", yt.channel("UCdemo").live);
    }

    /** The second "no" after 15 s was the first one read again: YouTube's and BitChute's answers are kept a minute, Odysee's half a minute. */
    @Test
    public void theSecondNoComesFromAFreshAnswer() throws Exception {
        YouTubeWebStandIn web = new YouTubeWebStandIn();
        YouTubeProvider yt = youTube(web);
        long[] now = {1_800_000_000_000L};
        yt.clock = () -> now[0];
        assertEquals(Boolean.FALSE, heard(yt, watching("ended")));
        now[0] += StreamView.recheckAfter(yt.answerKeptMs());
        web.live = true; // the channel's page had been a little behind
        assertEquals("read again", Boolean.TRUE, heard(yt, watching("ended")));
        assertEquals(Arrays.asList("streams", "streams"), web.read);

        assertEquals(65_000, StreamView.recheckAfter(new BitChuteProvider().answerKeptMs()));
        assertEquals(35_000, StreamView.recheckAfter(new OdyseeProvider().answerKeptMs()));
        for (Provider asksAnew : new Provider[]{new TwitchProvider(), new KickProvider(), new RumbleProvider(), new VaughnProvider()})
            assertEquals(asksAnew.service().label, 15_000, StreamView.recheckAfter(asksAnew.answerKeptMs()));
        assertEquals("both of BitChute's lists", 2, Sources.count(Sources.main("BitChuteProvider"), "new Cached<>(LIVE_KEPT_MS)"));
        assertTrue(Sources.main("OdyseeProvider").contains("live = new Cached<>(LIVE_KEPT_MS)"));
        ScreensTest.inOrder(Sources.method(Sources.main("StreamView"), "    private void checkLiveEnd() {"), "int notLive = checks.record(stillLive);",
                "notLive > 0 ? recheckAfter(Provider.of(c.service).answerKeptMs()) : checkEvery(c)");
    }

    private static String details(String more) {
        return "\"videoDetails\":{\"videoId\":\"demo\",\"title\":\"Demo\"" + more + "}";
    }

    /** What a stream's page has to say before it counts as over: a page that didn't come, or is about something else, says nothing. */
    @Test
    public void aYouTubePageThatDidNotComeSaysNothingOfTheStream() throws Exception {
        String[] page = {""};
        YouTubeWeb.watch = id -> page[0];
        page[0] = details(",\"isLive\":true");
        assertTrue(YouTubeWeb.stillLive("demo"));
        page[0] = details(",\"isLiveContent\":true");
        assertFalse("ended", YouTubeWeb.stillLive("demo"));
        page[0] = "\"videoViewCountRenderer\":{\"viewCount\":{},\"isLive\":true}";
        assertTrue("without the player's details, its view count says", YouTubeWeb.stillLive("demo"));
        page[0] = "\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\",\"reason\":\"This video is private\"}";
        assertFalse("made private at its end", YouTubeWeb.stillLive("demo"));
        page[0] = "\"playabilityStatus\":{\"status\":\"ERROR\",\"reason\":\"Video unavailable\"}";
        assertFalse("removed", YouTubeWeb.stillLive("demo"));
        for (String asks : new String[]{"Sign in to confirm you\u2019re not a bot", "Sign in to confirm your age"}) {
            page[0] = "\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\",\"reason\":\"" + asks + "\"}";
            assertThrows(asks + ": about this TV, not the stream", IOException.class, () -> YouTubeWeb.stillLive("demo"));
        }
        for (String status : new String[]{"UNPLAYABLE", "ERROR"}) {
            page[0] = "\"playabilityStatus\":{\"status\":\"" + status + "\",\"reason\":\"This content isn\u2019t available, try again later.\"}";
            assertThrows("asked too often", IOException.class, () -> YouTubeWeb.stillLive("demo"));
        }
        page[0] = "\"playabilityStatus\":{\"status\":\"AGE_CHECK_REQUIRED\",\"reason\":\"This video may be inappropriate for some users.\"}";
        assertThrows("about who watches", IOException.class, () -> YouTubeWeb.stillLive("demo"));
        page[0] = "<title>Before you continue</title>";
        assertThrows(IOException.class, () -> YouTubeWeb.stillLive("demo"));

        IOException down = new IOException("timeout");
        YouTubeWeb.watch = id -> {
            throw down;
        };
        assertSame(down, assertThrows(IOException.class, () -> YouTubeWeb.stillLive("demo")));
        assertSame("nor does a link open it as a past stream", down, assertThrows(IOException.class, () -> YouTubeWeb.video("demo")));
        assertTrue("saving it for later needs only its name", Sources.method(Sources.main("Links"), "    private static Video resolveVideo(String u)")
                .contains("return YouTubeWeb.videoOembed(m.group(1));"));
    }

    // ---------------- Twitch ----------------

    private static JSONObject json(String s) {
        try {
            return new JSONObject(s);
        } catch (org.json.JSONException e) {
            throw new AssertionError(e);
        }
    }

    private static final String ON = "{\"data\":[{\"id\":\"s1\",\"user_id\":\"111\",\"user_login\":\"demo\",\"user_name\":\"Demo\",\"viewer_count\":40}]}";

    /** Asked every minute while a stream plays: one request, where it was three. */
    @Test
    public void twitchIsAskedOnlyForTheStream() {
        TwitchProvider p = new TwitchProvider();
        List<String> asked = new ArrayList<>();
        String[] answer = {ON};
        p.web = path -> {
            asked.add(path);
            if (answer[0] == null) throw new Http.HttpError(503, "");
            return json(answer[0]);
        };
        Channel c = channel(Service.TWITCH, "111");
        assertEquals(Boolean.TRUE, heard(p, c));
        assertEquals(Arrays.asList("streams?user_id=111"), asked);
        answer[0] = "{\"data\":[]}";
        assertEquals(Boolean.FALSE, heard(p, c));
        answer[0] = "{}";
        assertNull("an answer without its list", heard(p, c));
        answer[0] = null;
        assertNull(heard(p, c));
        assertEquals("one request each time", 4, asked.size());
    }

    @Test
    public void aLiveTwitchChannelStaysLiveWhenItsPictureDoesNotLoad() throws Exception {
        TwitchProvider p = new TwitchProvider();
        String[] streams = {ON};
        p.web = path -> {
            if (path.startsWith("streams?")) return json(streams[0]);
            throw new Http.HttpError(503, "");
        };
        Channel c = p.channel("111");
        assertTrue(c.live);
        assertEquals("Demo", c.name);
        streams[0] = "{\"data\":[]}";
        assertThrows("offline there is no name at all without it", IOException.class, () -> p.channel("111"));
        assertTrue("nor does opening one from a list fail", Sources.method(Sources.main("TwitchProvider"), "    Channel playbackChannel(Channel c)").contains("tryUsers("));
    }

    // ---------------- who's live among followed channels ----------------

    /** Twitch fails this time: the Twitch channel live at the last check stays in the lists, one that Kick says is over doesn't. */
    @Test(timeout = 20_000)
    public void aServiceThatFailsDoesNotEmptyTheListsOfWhosLive() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        LiveState.reload();
        try {
            List<Store.Followed> follows = Arrays.asList(TestChannels.followed(Service.TWITCH, "t"), TestChannels.followed(Service.KICK, "k1"), TestChannels.followed(Service.KICK, "k2"));
            LiveState.check(follows, null, 0, 0, null, (s, l) -> {
                List<Channel> all = new ArrayList<>();
                for (Store.Followed f : l) all.add(TestChannels.live(s, f.id, 5));
                return all;
            }, s -> true);
            LiveState.Result r = LiveState.check(follows, null, 0, 0, null, (s, l) -> {
                if (s == Service.TWITCH) throw new IOException("down");
                return Arrays.asList(TestChannels.live(s, "k1", 7), channel(s, "k2"));
            }, s -> true);
            assertEquals(Collections.singleton(Service.TWITCH), r.failed);
            List<String> shown = TestChannels.ids(r.liveToShow());
            Collections.sort(shown);
            assertEquals(Arrays.asList("k1", "t"), shown);
            assertEquals("the answers alone, for what mustn't offer an ended stream", Arrays.asList("k1"), TestChannels.ids(r.live()));
        } finally {
            Provider.app = before;
            LiveState.reload();
        }
        assertTrue(Sources.main("MultiView").contains("followedOrder(r.liveToShow())"));
        String search = Sources.main("SearchActivity");
        ScreensTest.inOrder(Sources.method(search, "    private void loadLive() {"), "check.liveToShow()", "check.failed.isEmpty()", "liveAnswered(gen, q, topic, mine, followed, known,");
        assertTrue("not kept five minutes either", Sources.method(search, "    private void liveAnswered(").contains("whole = known && last && failures == 0;"));
    }

    // ---------------- answers without their list ----------------

    private static OdyseeProvider odysee(String result) {
        OdyseeProvider o = new OdyseeProvider();
        o.web = new OdyseeProvider.Web() {
            @Override
            public JSONObject post(String url, JSONObject body) {
                return json("{\"result\":" + result + "}");
            }

            @Override
            public Object get(String url) {
                return json("{\"data\":[]}");
            }
        };
        return o;
    }

    @Test
    public void anOdyseeAnswerWithoutItsListIsNotAnEmptyOne() throws Exception {
        Channel c = channel(Service.ODYSEE, "demo");
        List<Store.Followed> follows = Collections.singletonList(TestChannels.followed(Service.ODYSEE, "demo"));
        IOException e = assertThrows(IOException.class, () -> odysee("{}").channel("demo"));
        assertFalse("not taken for a deleted channel", Provider.missing(e));
        assertTrue(Provider.missing(assertThrows(IOException.class, () -> odysee("{\"items\":[]}").channel("demo"))));
        assertThrows(IOException.class, () -> odysee("{}").videos(c));
        assertTrue(odysee("{\"items\":[]}").videos(c).isEmpty());
        assertThrows(IOException.class, () -> odysee("{}").schedules(follows));
        assertTrue(odysee("{\"items\":[]}").schedules(follows).get("demo").isEmpty());
    }

    private static String rumble(String... items) {
        return "<script type=\"application/json\">{\"items\":[" + String.join(",", items) + "]}</script>";
    }

    @Test
    public void aRumblePageWithoutItsListIsNotAChannelWithoutVideos() throws Exception {
        RumbleProvider p = new RumbleProvider();
        Channel c = channel(Service.RUMBLE, "c/demo");
        String[] page = {"<html>Just a moment…</html>"};
        p.pages = path -> page[0];
        assertThrows(IOException.class, () -> p.videos(c));
        page[0] = "<html>No videos found</html>";
        assertTrue(p.videos(c).isEmpty());
        page[0] = rumble();
        assertTrue(p.videos(c).isEmpty());
        p.pages = path -> path.endsWith("/videos") ? rumble("{\"permalink_id\":\"v1\",\"videos\":[{\"type\":\"hls\",\"url\":\"https://v.example/1.m3u8\"}]}") : "<html>Just a moment…</html>";
        assertEquals("one tab that came is shown", "v1", p.videos(c).get(0).id);
        p.pages = path -> path.endsWith("/videos") ? "<html>Just a moment…</html>" : "<html>No videos found</html>";
        assertThrows("or a followed channel would be renamed to its address", IOException.class, () -> p.channel("c/demo"));
    }

    @Test
    public void aKickOrBitChuteAnswerWithoutItsListIsNotAChannelWithoutVideos() throws Exception {
        KickProvider k = new KickProvider();
        Channel c = channel(Service.KICK, "demo");
        c.numericId = 77;
        k.web = url -> json("{\"message\":\"busy\"}");
        assertThrows(IOException.class, () -> k.videos(c));
        for (String none : new String[]{"{\"data\":[]}", "{\"data\":null}"}) {
            k.web = url -> json(none);
            assertTrue(none, k.videos(c).isEmpty());
        }
        assertThrows(IOException.class, () -> BitChuteProvider.videosIn(null, c));
        assertTrue(BitChuteProvider.videosIn(new JSONArray(), c).isEmpty());
    }

    // ---------------- what is known stays ----------------

    @Test
    public void aLiveYouTubeChannelWithoutPastStreamsShowsItsUploads() throws Exception {
        YouTubeWebStandIn web = new YouTubeWebStandIn();
        web.live = true;
        web.past = false;
        YouTubeProvider yt = youTube(web);
        assertTrue(yt.channel("UCdemo").live);
        assertEquals("a check of who's live doesn't read them", Arrays.asList("streams"), web.read);
        List<Video> videos = yt.videos(channel(Service.YOUTUBE, "UCdemo"));
        assertEquals(1, videos.size());
        assertEquals("up1", videos.get(0).id);
        yt.videos(channel(Service.YOUTUBE, "UCdemo"));
        assertEquals("once", Arrays.asList("streams", "videos"), web.read);
        assertTrue("and it is still live", yt.channel("UCdemo").live);
    }

    /** A recording still going whose start the service doesn't say: its listed length, not the 56 years since 1970. */
    @Test
    public void aLiveRecordingWithoutAStartHasNoLengthFrom1970() throws Exception {
        KickProvider k = new KickProvider();
        Channel kc = channel(Service.KICK, "demo");
        kc.numericId = 77;
        k.web = url -> json("{\"data\":[{\"id\":\"v1\",\"is_live\":true,\"duration\":90}]}");
        assertEquals(90_000, k.videos(kc).get(0).durationMs);

        RumbleProvider r = new RumbleProvider();
        r.pages = path -> rumble("{\"permalink_id\":\"v1\",\"live\":true,\"videos\":[{\"type\":\"hls\",\"url\":\"https://v.example/1.m3u8\"}]}");
        assertEquals(0, r.videos(channel(Service.RUMBLE, "c/demo")).get(0).durationMs);

        TwitchProvider t = new TwitchProvider();
        String[] created = {""};
        t.web = path -> json("{\"data\":[{\"id\":\"v1\",\"stream_id\":\"s1\",\"duration\":\"1m30s\"" + created[0] + "}]}");
        Channel tc = channel(Service.TWITCH, "111");
        tc.live = true;
        tc.liveVideoId = "s1";
        assertEquals(90_000, t.videos(tc).get(0).durationMs);
        created[0] = ",\"created_at\":\"" + Clips.iso(System.currentTimeMillis() - 3_600_000) + "\"";
        long hour = t.videos(tc).get(0).durationMs;
        assertTrue("begun an hour ago: " + hour, hour >= 3_600_000 - 1000 && hour < 3_660_000);
    }

    // ---------------- YouTube: one read of a page ----------------

    /** Two videos' pages are read side by side; one asked for twice at once is read once. */
    @Test(timeout = 30_000)
    public void oneYouTubeVideosPageDoesNotWaitForAnothers() throws Exception {
        CountDownLatch both = new CountDownLatch(2);
        AtomicInteger waited = new AtomicInteger();
        YouTubeWeb.watch = id -> {
            both.countDown();
            try {
                if (!both.await(5, TimeUnit.SECONDS)) waited.incrementAndGet();
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            return "";
        };
        together(() -> YouTubeWeb.replay("side-a"), () -> YouTubeWeb.replay("side-b"));
        assertEquals(0, waited.get());

        AtomicInteger reads = new AtomicInteger();
        YouTubeWeb.watch = id -> {
            reads.incrementAndGet();
            try {
                Thread.sleep(400); // the other asks meanwhile
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            return "\"isLiveNow\":true,\"isLiveDvrEnabled\":true,\"startTimestamp\":\"2027-01-15T07:00:00+00:00\"";
        };
        together(() -> YouTubeWeb.replay("same-a"), () -> YouTubeWeb.replay("same-a"));
        assertEquals("a past one's chat, previews and maps", 1, reads.getAndSet(0));
        together(() -> assertEquals(Boolean.TRUE, YouTubeWeb.liveDvr("live-a")), () -> assertEquals(1_799_996_400_000L, YouTubeWeb.liveStartedAt("live-a")));
        assertEquals("a live one's start and DVR", 1, reads.get());
        assertEquals(Boolean.TRUE, YouTubeWeb.knownDvr("live-a"));
        assertEquals(1_799_996_400_000L, YouTubeWeb.knownStartedAt("live-a"));
        // ◀ uses it too (owner's report, 2026-12-31: "Continue where I stopped" was offered, and ◀ said the start wasn't known).
        Channel c = new Channel();
        c.service = Service.YOUTUBE;
        c.live = true;
        c.liveVideoId = "live-a";
        assertTrue(Replays.fillStartedAt(c));
        assertEquals(1_799_996_400_000L, c.liveStartedAt);
        c.liveStartedAt = 5; // the player's own word stays
        assertFalse(Replays.fillStartedAt(c));
        assertEquals(5, c.liveStartedAt);
        c.liveStartedAt = 0;
        c.liveVideoId = "never read";
        assertFalse(Replays.fillStartedAt(c));
        assertEquals(0, c.liveStartedAt);
        ScreensTest.inOrder(Sources.method(DriftTest.src("LiveScrub.java"), "    boolean key(KeyEvent e, Channel c) {"), "if (Replays.fillStartedAt(c)) startFromPage = true;", "if (c.liveStartedAt <= 0) {",
                "if (opening != null && opening.getAsBoolean()) return true;", "Ui.notice(");
        assertTrue(DriftTest.src("WebStream.java").contains("scrub.opening = this::loading;"));
        assertTrue("the player's own place counts for more than the page's start", DriftTest.src("WebStream.java").contains("(channel.liveStartedAt <= 0 || (scrub != null && scrub.startFromPage))"));
    }

    private interface Work {
        void run() throws Exception;
    }

    private static void together(Work... works) throws Exception {
        List<Throwable> failed = Collections.synchronizedList(new ArrayList<>());
        List<Thread> threads = new ArrayList<>();
        for (Work w : works) {
            Thread t = new Thread(() -> {
                try {
                    w.run();
                } catch (Throwable e) {
                    failed.add(e);
                }
            });
            t.start();
            threads.add(t);
        }
        for (Thread t : threads) t.join();
        assertEquals(Collections.emptyList(), failed);
    }

    // ---------------- read in one place ----------------

    @Test
    public void aBitChuteVideoIsReadTheSameInAListAndByItsLink() throws Exception {
        JSONObject o = json("{\"video_id\":\"vid1\",\"video_name\":\"Tea &amp; chess\",\"state_id\":\"published\",\"date_published\":\"2027-01-15T07:00:00Z\","
                + "\"duration\":\"1:30\",\"thumbnail_url\":\"https://pics.example/1.png\",\"category_name\":\"Gaming\"}");
        Channel c = channel(Service.BITCHUTE, "demo");
        c.name = "Demo";
        Video v = BitChuteProvider.videosIn(new JSONArray().put(o), c).get(0);
        assertEquals("BITCHUTE:vid1", v.key());
        assertEquals("Tea & chess", v.title);
        assertEquals(1_799_996_400_000L, v.startedAt);
        assertEquals(90_000, v.durationMs);
        assertEquals("https://pics.example/1.png", v.thumb);
        assertEquals("Gaming", v.category);
        assertEquals("Demo", v.channelName);
        assertEquals("demo", v.channelLogin);
        assertEquals("written once", 1, Sources.count(Sources.main("BitChuteProvider"), "\"date_published\""));
    }

    @Test
    public void aYouTubeChannelsNameAndPictureAreReadInOnePlace() throws Exception {
        Channel c = YouTubeWeb.channelPage("UCdemo", "var ytInitialData = {\"metadata\":{\"channelMetadataRenderer\":{\"title\":\"Demo\",\"description\":\"Tea\","
                + "\"vanityChannelUrl\":\"http://www.youtube.com/@demo\",\"avatar\":{\"thumbnails\":[{\"url\":\"https://pics.example/a.png\"}]}}}};").channel;
        assertEquals("Demo", c.name);
        assertEquals("Tea", c.bio);
        assertEquals("@demo", c.login);
        assertEquals("https://pics.example/a.png", c.avatar);
        assertEquals("without them, its header names it", "Header", YouTubeWeb.channelPage("UCdemo",
                "var ytInitialData = {\"header\":{\"pageHeaderRenderer\":{\"pageTitle\":\"Header\"}}};").channel.name);
        String src = Sources.main("YouTubeWeb");
        assertEquals("written once", 1, Sources.count(src, "optJSONObject(\"channelMetadataRenderer\")"));
        assertTrue("a channel looked up by its handle too", Sources.method(src, "    static Channel resolveChannel(String handle)").contains("named(c, h, d)"));
    }
}

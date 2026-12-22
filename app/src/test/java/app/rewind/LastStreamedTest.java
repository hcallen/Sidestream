package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * When each followed channel last streamed live, for Find inactive channels (owner, 2026-12-22: remove the ones that
 * haven't streamed for a number of days). Saying "long ago" of an active channel would offer to unfollow it, so what
 * a service can't tell stays out of the answer. The samples are shaped like the services' real answers (December
 * 2026), with made-up channels.
 */
public class LastStreamedTest {
    /** 22 December 2026, 12:00 UTC. */
    private static final long NOW = J.utc("2026-12-22T12:00:00Z");
    private static final long DAY = 86_400_000L;

    // ---------------- YouTube: the channel's feed of live streams, and its /live address ----------------

    /** A feed of a channel's live streams: the feed's own date first (when the list was made), then its entries. */
    private static String feed(String... published) {
        StringBuilder s = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<feed xmlns=\"http://www.w3.org/2005/Atom\">\n"
                + " <title>Live streams</title>\n <published>2021-11-11T02:00:00+00:00</published>\n");
        for (String p : published) s.append(" <entry>\n  <yt:videoId>abc</yt:videoId>\n  <title>Night sky watch</title>\n  <published>")
                .append(p).append("</published>\n  <updated>2026-12-22T07:54:48+00:00</updated>\n </entry>\n");
        return s.append("</feed>\n").toString();
    }

    private static class FakeYouTube implements YouTubeProvider.Web {
        final Map<String, String> feeds = new HashMap<>();
        final List<String> on = new ArrayList<>(), down = new ArrayList<>();
        final List<String> askedLive = Collections.synchronizedList(new ArrayList<>());

        @Override
        public boolean hasStream(String id) throws IOException {
            askedLive.add(id);
            if (down.contains(id + "/live")) throw new IOException("no answer");
            return on.contains(id);
        }

        @Override
        public YouTubeWeb.Page channel(String id, String tab) {
            throw new AssertionError("a channel's page (over 1 MB) isn't read for this");
        }

        @Override
        public String streams(String id) throws IOException {
            if (down.contains(id)) throw new Http.HttpError(503, "");
            return feeds.get(id); // none: YouTube said "not found"
        }
    }

    private static Map<String, Long> youTube(FakeYouTube web, String... ids) throws IOException {
        YouTubeProvider yt = new YouTubeProvider();
        yt.web = web;
        yt.clock = () -> NOW;
        AtomicInteger answered = new AtomicInteger();
        Map<String, Long> got = yt.lastStreamed(Arrays.asList(ids), answered::addAndGet);
        assertEquals("every channel is counted as answered for, told or not", ids.length, answered.get());
        return got;
    }

    @Test
    public void youTubeSaysTheNewestStreamInItsFeed() throws Exception {
        FakeYouTube web = new FakeYouTube();
        web.feeds.put("UCactive", feed("2026-12-21T16:55:54+00:00", "2026-12-21T12:26:24+00:00", "2026-12-16T20:43:54+00:00"));
        web.feeds.put("UCold", feed("2024-03-23T03:07:27+00:00", "2021-07-04T16:52:00+00:00"));
        web.feeds.put("UCunsorted", feed("2026-10-01T10:00:00Z", "2026-11-05T10:00:00-05:00"));
        Map<String, Long> got = youTube(web, "UCactive", "UCold", "UCunsorted");
        assertEquals((Long) J.utc("2026-12-21T16:55:54Z"), got.get("UCactive"));
        assertEquals("not the feed's own date (2021), nor any entry's 'updated'", (Long) J.utc("2024-03-23T03:07:27Z"), got.get("UCold"));
        assertEquals("the newest, wherever it is in the list", (Long) J.utc("2026-11-05T15:00:00Z"), got.get("UCunsorted"));
        assertEquals("a stream from yesterday needs no question about one on now", Arrays.asList("UCold", "UCunsorted"), sorted(web.askedLive));
    }

    /** A stream that runs for weeks keeps the day it began in the feed: one on now (or waiting to begin) is now. */
    @Test
    public void youTubeChannelLiveForWeeksIsLiveNow() throws Exception {
        FakeYouTube web = new FakeYouTube();
        web.feeds.put("UCradio", feed("2026-11-03T09:54:25+00:00"));
        web.on.add("UCradio");
        assertEquals((Long) NOW, youTube(web, "UCradio").get("UCradio"));
    }

    @Test
    public void youTubeChannelWithoutAFeedNeverStreamed() throws Exception {
        FakeYouTube web = new FakeYouTube();
        assertEquals((Long) 0L, youTube(web, "UCvideosonly").get("UCvideosonly"));
        assertTrue("'not found' is the answer itself", web.askedLive.isEmpty());
    }

    @Test
    public void youTubeLeavesOutWhatItCantTell() throws Exception {
        FakeYouTube web = new FakeYouTube();
        web.down.add("UCdown");
        web.feeds.put("UCnotafeed", "<html><title>Before you continue to YouTube</title></html>");
        web.feeds.put("UCempty", feed());
        web.feeds.put("UCliveunknown", feed("2025-01-01T00:00:00Z"));
        web.down.add("UCliveunknown/live");
        web.feeds.put("UCtold", feed("2025-01-01T00:00:00Z"));
        Map<String, Long> got = youTube(web, "UCdown", "UCnotafeed", "UCempty", "UCliveunknown", "UCtold");
        assertEquals(Collections.singleton("UCtold"), got.keySet());
        assertFalse("a page that isn't the feed is no answer, with no more questions", web.askedLive.contains("UCnotafeed"));
    }

    @Test
    public void youTubeNeverStreamedReadsTheSameFeed() throws Exception {
        FakeYouTube web = new FakeYouTube();
        web.feeds.put("UCstreams", feed("2026-12-01T00:00:00Z"));
        web.down.add("UCdown");
        YouTubeProvider yt = new YouTubeProvider();
        yt.web = web;
        assertEquals(Collections.singleton("UCvideosonly"), yt.neverStreamed(Arrays.asList("UCstreams", "UCvideosonly", "UCdown"), n -> { }));
        assertTrue("whether it ever streamed takes the feed alone", web.askedLive.isEmpty());
    }

    // ---------------- Rumble: the channel's Live tab ----------------

    private static String liveTab(JSONObject... items) {
        JSONArray a = new JSONArray();
        for (JSONObject it : items) a.put(it);
        return "<html><div class=\"videostream\"></div><script type=\"application/json\">{\"items\":" + a + ",\"analytics\":{}}</script></html>";
    }

    private static JSONObject item(boolean live, int status, String on, long seconds) throws Exception {
        return new JSONObject().put("title", "Morning birdsong").put("live", live).put("livestream_status", status)
                .put("live_streamed_on", on).put("upload_date", on).put("live_datetime", JSONObject.NULL)
                .put("live_placeholder", false).put("duration", seconds);
    }

    @Test
    public void rumbleSaysWhenTheNewestPastStreamEnded() throws Exception {
        String tab = liveTab(item(false, 0, "2026-12-21T12:14:01+00:00", 17897), item(false, 0, "2026-12-20T14:19:56+00:00", 5551));
        assertEquals("began, plus how long it ran", (Long) (J.utc("2026-12-21T12:14:01Z") + 17_897_000L), RumbleProvider.lastStreamed(tab, NOW));
        String old = liveTab(item(false, 0, "2026-09-20T17:33:12+00:00", 32737));
        assertEquals((Long) (J.utc("2026-09-20T17:33:12Z") + 32_737_000L), RumbleProvider.lastStreamed(old, NOW));
    }

    @Test
    public void rumbleLiveOrPlannedIsNow() throws Exception {
        String live = liveTab(item(true, 2, "2026-12-22T11:12:07+00:00", 0), item(false, 0, "2026-12-21T12:14:01+00:00", 17897));
        assertEquals((Long) NOW, RumbleProvider.lastStreamed(live, NOW));
        JSONObject planned = item(false, 1, "2026-10-01T09:00:00+00:00", 0).put("live_datetime", "2026-12-28T15:00:00+00:00");
        assertEquals("when it's planned for", (Long) J.utc("2026-12-28T15:00:00Z"), RumbleProvider.lastStreamed(liveTab(planned, item(false, 0, "2026-08-01T10:00:00Z", 3600)), NOW));
        JSONObject late = item(false, 1, "2026-10-01T09:00:00+00:00", 0).put("live_datetime", "2026-12-22T11:50:00+00:00");
        assertEquals("ten minutes late: still to begin", (Long) NOW, RumbleProvider.lastStreamed(liveTab(late), NOW));
    }

    @Test
    public void rumbleWaitingRoomLongPastItsTimeIsNoStream() throws Exception {
        JSONObject stale = item(false, 1, "2025-06-01T09:00:00+00:00", 0).put("live_datetime", "2025-06-02T15:00:00+00:00").put("live_placeholder", true);
        assertNull("its upload date isn't a stream", RumbleProvider.lastStreamed(liveTab(stale), NOW));
        assertEquals("the stream before it is", (Long) (J.utc("2025-03-01T10:00:00Z") + 3_600_000L),
                RumbleProvider.lastStreamed(liveTab(stale, item(false, 0, "2025-03-01T10:00:00Z", 3600)), NOW));
    }

    @Test
    public void rumbleEmptyLiveTabNeverStreamedAndAnUnreadablePageIsNoAnswer() throws Exception {
        assertEquals((Long) 0L, RumbleProvider.lastStreamed("<html><a class=\"active\">Live</a> No videos found </html>", NOW));
        assertThrows(IOException.class, () -> RumbleProvider.lastStreamed("<html>Just a moment…</html>", NOW));
        String active = liveTab(item(true, 2, "2026-12-22T11:12:07+00:00", 0));
        RumbleProvider p = new RumbleProvider();
        p.pages = path -> {
            if (path.startsWith("c/Down")) throw new Http.HttpError(503, "");
            if (path.startsWith("c/Blocked")) return "<html>Just a moment…</html>";
            if (path.equals("c/Videos/livestreams")) return "<html>No videos found</html>";
            if (path.equals("c/Active/livestreams")) return active;
            throw new AssertionError("asked for " + path);
        };
        AtomicInteger answered = new AtomicInteger();
        Map<String, Long> got = p.lastStreamed(Arrays.asList("c/Down", "c/Blocked", "c/Videos", "c/Active"), answered::addAndGet);
        assertEquals(4, answered.get());
        assertEquals(Arrays.asList("c/Active", "c/Videos"), sorted(got.keySet()));
        assertEquals((Long) 0L, got.get("c/Videos"));
        assertTrue("live now", got.get("c/Active") >= System.currentTimeMillis() - 60_000);
    }

    // ---------------- Odysee: its live service, one channel at a time ----------------

    private static JSONObject claim(String id, String release, boolean scheduled) throws Exception {
        return new JSONObject().put("ClaimID", id).put("CanonicalURL", "lbry://@demo#a/" + id + "#b").put("ReleaseTime", release)
                .put("Protected", false).put("Scheduled", scheduled);
    }

    private static JSONObject isLive(boolean live, String start, JSONObject active, JSONObject[] past, JSONObject[] future) throws Exception {
        JSONObject d = new JSONObject().put("Live", live).put("Start", start).put("ViewerCount", 0).put("ChannelClaimID", "abc")
                .put("ActiveClaim", active).put("PastClaims", past == null ? JSONObject.NULL : new JSONArray(Arrays.asList(past)))
                .put("FutureClaims", future == null ? JSONObject.NULL : new JSONArray(Arrays.asList(future)));
        return new JSONObject().put("success", true).put("error", JSONObject.NULL).put("data", d);
    }

    private static final JSONObject NO_CLAIM = new JSONObject(Collections.singletonMap("ReleaseTime", "0001-01-01T00:00:00Z"));

    @Test
    public void odyseeSaysWhenTheLastStreamBeganNotWhenItsClaimWasMade() throws Exception {
        JSONObject reused = isLive(false, "2026-12-19T18:37:49Z", claim("live1", "2026-12-02T16:35:38Z", false),
                new JSONObject[]{claim("live0", "2026-11-17T18:00:10Z", false)}, null);
        assertEquals((Long) J.utc("2026-12-19T18:37:49Z"), OdyseeProvider.lastStreamed(reused, NOW));
        JSONObject old = isLive(false, "2022-12-25T00:08:36Z", claim("live1", "2022-02-13T20:30:00Z", false), new JSONObject[0], null);
        assertEquals((Long) J.utc("2022-12-25T00:08:36Z"), OdyseeProvider.lastStreamed(old, NOW));
    }

    @Test
    public void odyseeLiveOrPlannedIsNow() throws Exception {
        JSONObject live = isLive(true, "2026-12-21T20:08:15Z", claim("live1", "2025-03-07T07:12:13Z", false), new JSONObject[0], null);
        assertEquals("live on a claim from last year", (Long) NOW, OdyseeProvider.lastStreamed(live, NOW));
        JSONObject planned = isLive(false, "2026-09-01T20:08:06Z", claim("talk", "2026-12-22T17:30:00Z", true), new JSONObject[0],
                new JSONObject[]{claim("later", "2026-12-27T20:30:00Z", true)});
        assertEquals((Long) J.utc("2026-12-27T20:30:00Z"), OdyseeProvider.lastStreamed(planned, NOW));
        JSONObject stalePlan = isLive(false, "2026-09-01T20:08:06Z", claim("talk", "2026-10-01T17:30:00Z", true), new JSONObject[0], null);
        assertEquals("a plan whose time is long past didn't happen", (Long) J.utc("2026-09-01T20:08:06Z"), OdyseeProvider.lastStreamed(stalePlan, NOW));
    }

    @Test
    public void odyseeNeverStreamedOnlyWithNoStreamAndNoClaim() throws Exception {
        assertEquals((Long) 0L, OdyseeProvider.lastStreamed(isLive(false, "0001-01-01T00:00:00Z", NO_CLAIM, null, null), NOW));
        assertNull("claims, but no stream on record: can't be told",
                OdyseeProvider.lastStreamed(isLive(false, "0001-01-01T00:00:00Z", NO_CLAIM, new JSONObject[]{claim("old", "2021-05-01T00:00:00Z", false)}, null), NOW));
        assertThrows(IOException.class, () -> OdyseeProvider.lastStreamed(new JSONObject("{\"success\":false,\"error\":\"oops\",\"data\":null}"), NOW));
        assertThrows(IOException.class, () -> OdyseeProvider.lastStreamed(new JSONArray(), NOW));
    }

    @Test
    public void odyseeAsksEachChannelAndLeavesOutFailures() throws Exception {
        OdyseeProvider p = new OdyseeProvider();
        List<String> asked = Collections.synchronizedList(new ArrayList<>());
        p.web = new OdyseeProvider.Web() {
            @Override
            public JSONObject post(String url, JSONObject body) {
                throw new AssertionError("no claim search for this");
            }

            @Override
            public Object get(String url) throws IOException {
                asked.add(url);
                try {
                    if (url.endsWith("=down")) throw new Http.HttpError(502, "");
                    if (url.endsWith("=never")) return isLive(false, "0001-01-01T00:00:00Z", NO_CLAIM, null, null);
                    return isLive(false, "2026-12-19T18:37:49Z", claim("live1", "2026-12-02T16:35:38Z", false), null, null);
                } catch (IOException e) {
                    throw e;
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }
        };
        AtomicInteger answered = new AtomicInteger();
        Map<String, Long> got = p.lastStreamed(Arrays.asList("down", "never", "streams"), answered::addAndGet);
        assertEquals(3, answered.get());
        assertEquals(Arrays.asList("never", "streams"), sorted(got.keySet()));
        assertEquals((Long) 0L, got.get("never"));
        assertEquals((Long) J.utc("2026-12-19T18:37:49Z"), got.get("streams"));
        assertTrue(asked.contains("https://api.odysee.live/livestream/is_live?channel_claim_id=streams"));
    }

    // ---------------- Twitch: who's live, then each other channel's newest past stream ----------------

    private static JSONObject archive(String created, String duration) throws Exception {
        return new JSONObject().put("id", "2000000001").put("stream_id", "300").put("title", "Chess puzzles").put("created_at", created)
                .put("duration", duration).put("view_count", 12).put("thumbnail_url", "").put("type", "archive");
    }

    @Test
    public void twitchSaysLiveNowOrWhenItsNewestArchiveEnded() throws Exception {
        TwitchProvider p = new TwitchProvider();
        List<String> asked = Collections.synchronizedList(new ArrayList<>());
        p.web = path -> {
            asked.add(path);
            try {
                if (path.startsWith("streams?")) return new JSONObject().put("data", new JSONArray()
                        .put(new JSONObject().put("user_id", "1").put("user_login", "onair").put("id", "300").put("started_at", "2026-12-22T10:00:00Z")));
                if (path.endsWith("user_id=2")) return new JSONObject().put("data", new JSONArray().put(archive("2026-12-20T18:00:00Z", "3h2m1s")));
                if (path.endsWith("user_id=3")) return new JSONObject().put("data", new JSONArray()); // keeps no past streams
                if (path.endsWith("user_id=4")) throw new Http.HttpError(503, "");
                if (path.endsWith("user_id=5")) return new JSONObject().put("error", "Bad Request");
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            throw new AssertionError("asked for " + path);
        };
        AtomicInteger answered = new AtomicInteger();
        Map<String, Long> got = p.lastStreamed(Arrays.asList("1", "2", "3", "4", "5"), answered::addAndGet);
        assertEquals(5, answered.get());
        assertEquals(Arrays.asList("1", "2"), sorted(got.keySet()));
        assertTrue("live now", got.get("1") >= System.currentTimeMillis() - 60_000);
        assertEquals((Long) (J.utc("2026-12-20T18:00:00Z") + (3 * 3600 + 2 * 60 + 1) * 1000L), got.get("2"));
        assertEquals("one question for who's live, then the newest past stream of each other one",
                "streams?first=100&user_id=1&user_id=2&user_id=3&user_id=4&user_id=5", asked.get(0));
        assertFalse("not the live one's past streams", asked.contains("videos?type=archive&first=1&user_id=1"));
        assertTrue(asked.contains("videos?type=archive&first=1&user_id=2"));
    }

    @Test
    public void twitchWhoIsLiveNotAnsweringIsNoAnswer() {
        TwitchProvider p = new TwitchProvider();
        p.web = path -> {
            throw new Http.HttpError(503, "");
        };
        assertThrows(IOException.class, () -> p.lastStreamed(Arrays.asList("1", "2"), n -> { }));
    }

    // ---------------- Kick: the channel (as the live check reads it), then its past streams ----------------

    private static Video past(String started, long seconds) {
        Video v = new Video();
        v.startedAt = J.utc(started);
        v.durationMs = seconds * 1000;
        return v;
    }

    private static Channel kick(boolean live, boolean keepsPast) {
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = "demo";
        c.live = live;
        c.hasPastStreams = keepsPast;
        return c;
    }

    @Test
    public void kickSaysWhenItsNewestPastStreamEnded() throws Exception {
        List<Video> list = Arrays.asList(past("2026-12-18T22:55:31Z", 34094), past("2026-12-22T00:05:17Z", 17843), past("2026-12-15T03:22:03Z", 18459));
        assertEquals((Long) J.utc("2026-12-22T05:02:40Z"), KickProvider.lastStreamed(kick(false, true), c -> list, NOW));
        assertEquals((Long) J.utc("2026-06-01T11:00:00Z"), KickProvider.lastStreamed(kick(false, true), c -> Collections.singletonList(past("2026-06-01T10:00:00Z", 3600)), NOW));
    }

    @Test
    public void kickLiveIsNowWithoutAskingForPastStreams() throws Exception {
        assertEquals((Long) NOW, KickProvider.lastStreamed(kick(true, false), c -> {
            throw new AssertionError("not needed");
        }, NOW));
    }

    @Test
    public void kickWithoutPastStreamsCantBeTold() throws Exception {
        assertNull("none listed", KickProvider.lastStreamed(kick(false, true), c -> new ArrayList<>(), NOW));
        assertNull("doesn't keep them: its newest kept one may be older than its last stream",
                KickProvider.lastStreamed(kick(false, false), c -> Collections.singletonList(past("2026-06-01T10:00:00Z", 3600)), NOW));
        assertThrows(IOException.class, () -> KickProvider.lastStreamed(kick(false, true), c -> {
            throw new Http.HttpError(503, "");
        }, NOW));
    }

    @Test
    public void onlyServicesThatCanTellSayIt() {
        for (Provider p : new Provider[]{new YouTubeProvider(), new RumbleProvider(), new OdyseeProvider(), new TwitchProvider(), new KickProvider()})
            assertTrue(p.service().name(), p.tellsLastStream());
        for (Provider p : new Provider[]{new VaughnProvider(), new BitChuteProvider()}) assertFalse(p.service().name(), p.tellsLastStream());
    }

    private static List<String> sorted(java.util.Collection<String> c) {
        List<String> out = new ArrayList<>(c);
        Collections.sort(out);
        return out;
    }

    /** The inactive check can also look at when a channel last posted a video (owner, 2026-12-22): each service that has videos says so. */
    @Test
    public void youTubeRumbleAndOdyseeSayWhenAChannelLastPostedAVideo() throws Exception {
        assertEquals("everything the channel posts, not only its streams", "https://www.youtube.com/feeds/videos.xml?playlist_id=UUabc", YouTubeWeb.uploadsFeed("UCabc"));
        assertEquals("https://www.youtube.com/feeds/videos.xml?playlist_id=UULVabc", YouTubeWeb.streamsFeed("UCabc"));
        YouTubeProvider yt = new YouTubeProvider();
        Map<String, String> posts = new HashMap<>();
        posts.put("UCposts", "<feed><entry><published>2026-12-01T10:00:00+00:00</published></entry><entry><published>2026-12-19T08:30:00+00:00</published></entry></feed>");
        posts.put("UCempty", "<feed></feed>");
        yt.web = new FakeYouTube() {
            @Override
            public String uploads(String id) throws IOException {
                if (id.equals("UCdown")) throw new Http.HttpError(503, "");
                return posts.get(id);
            }
        };
        AtomicInteger answered = new AtomicInteger();
        Map<String, Long> got = yt.lastPosted(Arrays.asList("UCposts", "UCempty", "UCnone", "UCdown"), answered::addAndGet);
        assertEquals(4, answered.get());
        assertEquals("its newest video", (Long) J.utc("2026-12-19T08:30:00Z"), got.get("UCposts"));
        assertEquals("a feed with nothing in it", (Long) 0L, got.get("UCempty"));
        assertEquals("no feed at all: it has posted nothing", (Long) 0L, got.get("UCnone"));
        assertFalse("a failed request can't be told", got.containsKey("UCdown"));
        assertTrue(yt.tellsLastVideo() && new RumbleProvider().tellsLastVideo() && new OdyseeProvider().tellsLastVideo());
        assertFalse("where every video is a stream there is nothing more to ask", new KickProvider().tellsLastVideo() || new TwitchProvider().tellsLastVideo());

        String tab = liveTab(item(false, 0, "2026-11-02T09:00:00+00:00", 600), item(false, 0, "2026-12-05T18:45:00+00:00", 900));
        assertEquals("the newest upload on the Videos tab", (Long) J.utc("2026-12-05T18:45:00Z"), RumbleProvider.lastPosted(tab));
        assertEquals((Long) 0L, RumbleProvider.lastPosted("<html>No videos found</html>"));
        assertThrows(IOException.class, () -> RumbleProvider.lastPosted("<html>Just a moment…</html>"));
        assertNull("listed, but without a date", RumbleProvider.lastPosted(liveTab(new JSONObject().put("title", "x"))));
        RumbleProvider r = new RumbleProvider();
        List<String> asked = new ArrayList<>();
        r.pages = path -> {
            asked.add(path);
            return tab;
        };
        assertEquals((Long) J.utc("2026-12-05T18:45:00Z"), r.lastPosted(Arrays.asList("c/Birds"), n -> {}).get("c/Birds"));
        assertEquals(Arrays.asList("c/Birds/videos"), asked);

        JSONObject answer = new JSONObject().put("items", new org.json.JSONArray()
                .put(new JSONObject().put("signing_channel", new JSONObject().put("claim_id", "aaa")).put("value", new JSONObject().put("release_time", "1766000000")))
                .put(new JSONObject().put("signing_channel", new JSONObject().put("claim_id", "aaa")).put("value", new JSONObject().put("release_time", "1765000000")))
                .put(new JSONObject().put("signing_channel", new JSONObject().put("claim_id", "bbb")).put("value", new JSONObject()).put("meta", new JSONObject().put("creation_timestamp", 1700000000L))));
        Map<String, Long> newest = OdyseeProvider.newestBySigner(answer);
        assertEquals("a channel's newest release", (Long) 1766000000000L, newest.get("aaa"));
        assertEquals("else when the claim was made", (Long) 1700000000000L, newest.get("bbb"));
        assertThrows(IOException.class, () -> OdyseeProvider.newestBySigner(new JSONObject()));
        String od = Sources.method(Sources.main("OdyseeProvider"), "Map<String, Long> lastPosted(List<String> ids, java.util.function.IntConsumer answered)");
        assertTrue("uploads only, newest first, one for each channel", od.contains(".put(\"limit_claims_per_channel\", 1)") && od.contains(".put(\"has_source\", true).put(\"order_by\", new JSONArray().put(\"release_time\"))"));
        assertTrue("a channel Odysee answered about and left out has posted nothing", od.contains("out.put(id, newest.containsKey(id) ? newest.get(id) : 0L);"));
    }
}

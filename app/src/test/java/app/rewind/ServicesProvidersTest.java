package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Review, 2026-12-21: what each service's check of who's live asks for, and what it does when part of it fails. */
public class ServicesProvidersTest {
    private static Store.Followed follow(Service s, String id) {
        Store.Followed f = new Store.Followed();
        f.service = s;
        f.id = id;
        f.name = "Name of " + id;
        f.avatar = "https://pics.example/" + id + ".png";
        return f;
    }

    private static Map<String, Channel> byId(List<Channel> got) {
        Map<String, Channel> out = new HashMap<>();
        for (Channel c : got) out.put(c.id, c);
        return out;
    }

    // ---------------- BitChute ----------------

    private static JSONArray streams(int n) throws Exception {
        JSONArray vs = new JSONArray();
        for (int i = 0; i < n; i++) {
            vs.put(new JSONObject().put("video_id", "vid" + i).put("video_name", "Stream " + i).put("view_count", 1000 - i)
                    .put("sensitivity_id", "normal").put("channel", new JSONObject().put("channel_id", "chan" + i).put("channel_name", "Channel " + i)));
        }
        return vs;
    }

    /**
     * BitChute lists 45 streams; two of the followed channels are among them (one the most watched). A check of who's
     * live asks for the list once and looks at those two streams only, not at the 40 most watched (two requests each),
     * and the next check within the minute uses the same list.
     */
    @Test(timeout = 20_000)
    public void bitChutesCheckLooksOnlyAtFollowedStreams() throws Exception {
        BitChuteProvider p = new BitChuteProvider();
        JSONArray listed = streams(45);
        AtomicInteger lists = new AtomicInteger();
        List<String> looked = Collections.synchronizedList(new ArrayList<>());
        p.onNow = () -> {
            lists.incrementAndGet();
            return listed;
        };
        p.address = video -> {
            looked.add(video);
            return "https://live.example/" + video + ".m3u8";
        };
        List<Store.Followed> follows = Arrays.asList(follow(Service.BITCHUTE, "chan0"), follow(Service.BITCHUTE, "chan42"),
                follow(Service.BITCHUTE, "offline"));
        Map<String, Channel> got = byId(p.refresh(follows));
        assertEquals(3, got.size());
        assertTrue(got.get("chan0").live);
        assertEquals("https://live.example/vid0.m3u8", got.get("chan0").playUrl);
        assertTrue(got.get("chan42").live);
        assertFalse(got.get("offline").live);
        assertEquals(1, lists.get());
        assertEquals("only the followed streams", Arrays.asList("vid0", "vid42"), sorted(looked));
        p.refresh(follows);
        assertEquals("the list again within the minute: kept", 1, lists.get());
        assertEquals("and the streams already looked at aren't looked at again", 2, looked.size());

        // The live rows still get the 40 most watched, each looked at.
        looked.clear();
        assertEquals(BitChuteProvider.SHOWN, p.liveNow().size());
        assertEquals(BitChuteProvider.SHOWN, looked.size());
    }

    private static List<String> sorted(List<String> l) {
        List<String> out = new ArrayList<>(l);
        Collections.sort(out);
        return out;
    }

    // ---------------- YouTube ----------------

    /**
     * A stand-in for YouTube: "soon" has a stream waiting to begin (video "w1", two hours from now), "radio" is live.
     * Each page read is counted.
     */
    private static final class Waiting implements YouTubeProvider.Web {
        String video = "w1";
        long startsAt;
        final AtomicInteger soonRead = new AtomicInteger();

        @Override
        public boolean hasStream(String id) {
            throw new AssertionError("asked which video instead");
        }

        @Override
        public String streamVideo(String id) {
            return id.equals("soon") ? video : id.equals("radio") ? "live1" : "";
        }

        @Override
        public YouTubeWeb.Page channel(String id, String tab) {
            YouTubeWeb.Page p = new YouTubeWeb.Page();
            p.channel = new Channel();
            p.channel.service = Service.YOUTUBE;
            p.channel.id = id;
            p.channel.name = "Name of " + id;
            p.channel.planned = new ArrayList<>();
            p.videos.add(new Video());
            if (id.equals("soon")) {
                soonRead.incrementAndGet();
                p.channel.planned.add(new Planned.Stream(startsAt, 0, "Demo talk", "", ""));
            }
            if (id.equals("radio")) {
                p.channel.live = true;
                p.channel.liveVideoId = "live1";
            }
            return p;
        }
    }

    /**
     * A channel with a stream waiting to begin has its large page read once, then not again while it's the same stream
     * and its start isn't near (its planned stream is still passed on); read again when its stream changes, when the
     * start is close, and after half an hour in any case.
     */
    @Test(timeout = 30_000)
    public void aWaitingStreamsPageIsNotReadEveryCheck() throws Exception {
        YouTubeProvider yt = new YouTubeProvider();
        yt.savedLive = ArrayList::new;
        long[] now = {1_800_000_000_000L};
        yt.clock = () -> now[0];
        Waiting web = new Waiting();
        web.startsAt = now[0] + 2 * 3_600_000L;
        yt.web = web;
        List<Store.Followed> follows = Arrays.asList(follow(Service.YOUTUBE, "soon"), follow(Service.YOUTUBE, "radio"), follow(Service.YOUTUBE, "none"));

        Map<String, Channel> got = byId(yt.refresh(follows));
        assertEquals(1, web.soonRead.get());
        assertEquals(1, got.get("soon").planned.size());
        assertTrue(got.get("radio").live);

        now[0] += 5 * 60_000L; // the next check, five minutes on
        got = byId(yt.refresh(follows));
        assertEquals("the same stream, two hours off: not read again", 1, web.soonRead.get());
        assertFalse(got.get("soon").live);
        assertEquals("what it said is passed on", web.startsAt, got.get("soon").planned.get(0).at);
        assertTrue("the live one is still read", got.get("radio").live);

        web.video = "w2"; // another stream now
        now[0] += 5 * 60_000L;
        yt.refresh(follows);
        assertEquals(2, web.soonRead.get());
        now[0] += 5 * 60_000L;
        yt.refresh(follows);
        assertEquals("and that one is remembered", 2, web.soonRead.get());

        now[0] = web.startsAt - YouTubeProvider.NEAR_MS + 60_000L; // its start is close
        yt.refresh(follows);
        assertEquals(3, web.soonRead.get());
        now[0] += 5 * 60_000L;
        yt.refresh(follows);
        assertEquals("every check now", 4, web.soonRead.get());

        // Far off again (moved to tomorrow): half an hour without a read at most.
        web.startsAt = now[0] + 24 * 3_600_000L;
        now[0] += 5 * 60_000L;
        yt.refresh(follows);
        assertEquals(5, web.soonRead.get());
        now[0] += YouTubeProvider.WAITING_MS - 60_000L;
        yt.refresh(follows);
        assertEquals(5, web.soonRead.get());
        now[0] += 2 * 60_000L;
        yt.refresh(follows);
        assertEquals("read again after half an hour", 6, web.soonRead.get());
    }

    /** Two checks asking for the same channel's page at once: it's read once, and both get that read. */
    @Test(timeout = 20_000)
    public void aYouTubePageAskedForTwiceAtOnceIsReadOnce() throws Exception {
        YouTubeProvider yt = new YouTubeProvider();
        AtomicInteger reads = new AtomicInteger();
        CountDownLatch both = new CountDownLatch(2);
        yt.web = new YouTubeProvider.Web() {
            @Override
            public boolean hasStream(String id) {
                return true;
            }

            @Override
            public YouTubeWeb.Page channel(String id, String tab) {
                reads.incrementAndGet();
                try {
                    Thread.sleep(300); // the other asks meanwhile
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                YouTubeWeb.Page p = new YouTubeWeb.Page();
                p.channel = new Channel();
                p.channel.service = Service.YOUTUBE;
                p.channel.id = id;
                p.channel.name = "Demo";
                p.channel.live = true;
                return p;
            }
        };
        Channel[] got = new Channel[2];
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            int k = i;
            Thread t = new Thread(() -> {
                both.countDown();
                try {
                    both.await();
                    got[k] = yt.channel("UCdemo");
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            t.start();
            ts.add(t);
        }
        for (Thread t : ts) t.join(10_000);
        assertEquals(1, reads.get());
        assertTrue(got[0].live && got[1].live);
    }

    // ---------------- Twitch ----------------

    /**
     * Twitch says who's live, then the names-and-pictures request fails: who's live still counts (an offline channel
     * keeps its followed name), rather than the whole of Twitch's answer being lost.
     */
    @Test(timeout = 20_000)
    public void twitchsAnswerStandsWhenNamesDoNotLoad() throws Exception {
        TwitchProvider p = new TwitchProvider();
        List<String> asked = Collections.synchronizedList(new ArrayList<>());
        p.web = path -> {
            asked.add(path.substring(0, path.indexOf('?')));
            if (path.startsWith("streams?")) return new JSONObject(Collections.singletonMap("data", new JSONArray())); // nobody live
            throw new Http.HttpError(503, "");
        };
        List<Channel> got = p.refresh(Arrays.asList(follow(Service.TWITCH, "111"), follow(Service.TWITCH, "222")));
        assertEquals(Arrays.asList("streams", "users"), asked);
        assertEquals(2, got.size());
        for (Channel c : got) {
            assertFalse(c.live);
            assertEquals("Name of " + c.id, c.name);
        }
    }

    private static JSONObject data(JSONArray list) {
        return new JSONObject(Collections.singletonMap("data", list));
    }

    /** Runs with saved values of its own, as on a TV: a setting or key put in {@code app} is the one in use. */
    private interface Work {
        void run(FakePrefs.App app) throws Exception;
    }

    private static void onATv(Work work) throws Exception {
        android.content.Context before = Provider.app;
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        try {
            work.run(app);
        } finally {
            Provider.app = before;
        }
    }

    /** A category's counts take Twitch's list alone; where its streams are shown, they are even when their pictures don't load. */
    @Test(timeout = 20_000)
    public void twitchsCategoryListStandsWithoutPictures() throws Exception {
        onATv(app -> {
            app.file("keys").edit().putString(Keys.TWITCH_CLIENT_ID, "id").putString(Keys.TWITCH_CLIENT_SECRET, "secret").apply();
            TwitchProvider p = new TwitchProvider();
            List<String> asked = new ArrayList<>();
            p.web = path -> {
                String what = path.substring(0, path.indexOf('?'));
                asked.add(what);
                if (what.equals("users")) throw new Http.HttpError(503, "");
                if (what.equals("games")) return data((JSONArray) Http.parse("[{\"id\":\"9\"}]"));
                return data((JSONArray) Http.parse("[{\"user_id\":\"111\",\"user_name\":\"Demo\",\"viewer_count\":40}]"));
            };
            List<Channel> counted = p.liveToCount("Chess");
            assertEquals(40, counted.get(0).viewers);
            assertEquals("no names or pictures asked for", Arrays.asList("games", "streams"), asked);
            assertEquals("Demo", p.liveInCategory("Chess").get(0).name);
            assertEquals("Demo", p.liveNow().get(0).name);
            assertEquals(Arrays.asList("games", "streams", "streams", "users", "streams", "users"), asked);
        });
    }

    // ---------------- Odysee ----------------

    /** Odysee with {@code n} streams, the most watched first, every {@code nth} in Spanish and the others in English; counts the claim requests. */
    private static OdyseeProvider odysee(int n, int nth, AtomicInteger requests) throws Exception {
        JSONArray live = new JSONArray();
        for (int i = 0; i < n; i++)
            live.put(new JSONObject().put("Live", true).put("ViewerCount", 1000 - i).put("ActiveClaim", new JSONObject().put("ClaimID", "claim" + i)));
        OdyseeProvider p = new OdyseeProvider();
        p.web = new OdyseeProvider.Web() {
            @Override
            public Object get(String url) {
                return data(live);
            }

            @Override
            public JSONObject post(String url, JSONObject body) throws IOException {
                requests.incrementAndGet();
                JSONArray ids = body.optJSONObject("params").optJSONArray("claim_ids");
                List<String> items = new ArrayList<>();
                for (int i = 0; i < ids.length(); i++) {
                    int k = Integer.parseInt(ids.optString(i).substring(5));
                    items.add("{\"claim_id\":\"claim" + k + "\",\"name\":\"stream" + k + "\",\"value\":{\"languages\":[\"" + (k % nth == 0 ? "es" : "en")
                            + "\"]},\"signing_channel\":{\"claim_id\":\"chan" + k + "\",\"name\":\"@demo" + k + "\"}}");
                }
                return Http.object(Http.parse("{\"result\":{\"items\":[" + String.join(",", items) + "]}}"));
            }
        };
        return p;
    }

    /** With a stream language chosen, Odysee's list is read on past the most watched until there are enough, though not without end. */
    @Test(timeout = 20_000)
    public void odyseesStreamsInALanguageAreLookedForFurtherDown() throws Exception {
        onATv(app -> {
            AtomicInteger requests = new AtomicInteger();
            assertEquals("any language: the 40 most watched", 40, odysee(400, 10, requests).liveNow().size());
            assertEquals(1, requests.getAndSet(0));
            Provider.setLanguage("es");
            List<Channel> spanish = odysee(400, 10, requests).liveNow();
            assertEquals("one in ten of the 150 looked at", 15, spanish.size());
            assertEquals("chan0", spanish.get(0).id);
            assertEquals("chan140", spanish.get(14).id);
            assertEquals(3, requests.getAndSet(0));
            assertEquals("every other one: enough after 100", 40, odysee(400, 2, requests).liveNow().size());
            assertEquals(2, requests.get());
        });
    }

    // ---------------- Kick ----------------

    /** A language chosen in Search & browse is for its lists: how many are live in a category, on Home and in Groups, counts everyone. */
    @Test(timeout = 20_000)
    public void aCategorysCountIsForAnyLanguage() throws Exception {
        onATv(app -> {
            app.file("keys").edit().putString(Keys.TWITCH_CLIENT_ID, "id").putString(Keys.TWITCH_CLIENT_SECRET, "secret").apply();
            Provider.setLanguage("es");
            TwitchProvider twitch = new TwitchProvider();
            List<String> asked = new ArrayList<>();
            twitch.web = path -> {
                if (path.startsWith("games?")) return data((JSONArray) Http.parse("[{\"id\":\"9\"}]"));
                if (path.startsWith("streams?")) asked.add(path);
                return data((JSONArray) Http.parse("[{\"user_id\":\"111\",\"user_name\":\"Demo\",\"viewer_count\":40}]"));
            };
            twitch.liveToCount("Chess");
            twitch.liveInCategory("Chess");
            assertEquals(2, asked.size());
            assertFalse(asked.get(0), asked.get(0).contains("language"));
            assertTrue(asked.get(1), asked.get(1).contains("&language=es"));
            KickProvider kick = new KickProvider();
            kick.web = url -> {
                if (url.contains("/subcategories")) return data((JSONArray) Http.parse("[{\"name\":\"Chess\",\"slug\":\"chess\"}]"));
                if (url.endsWith("/categories")) return Http.parse("[]");
                return data((JSONArray) Http.parse("[{\"language\":\"English\",\"viewer_count\":5,\"channel\":{\"id\":1,\"slug\":\"demo1\"}},"
                        + "{\"language\":\"Spanish\",\"viewer_count\":3,\"channel\":{\"id\":2,\"slug\":\"demo2\"}}]"));
            };
            assertEquals("both are counted", 2, kick.liveToCount("Chess").size());
            List<Channel> listed = kick.liveInCategory("Chess");
            assertEquals("only the Spanish one is listed", 1, listed.size());
            assertEquals("Spanish", listed.get(0).language);
        });
    }

    /** Kick's two lists of categories are asked for once an hour, and once a minute at most while one doesn't load. */
    @Test(timeout = 20_000)
    public void kicksCategoryListsAreKeptAnHour() throws Exception {
        KickProvider p = new KickProvider();
        long[] now = {1_800_000_000_000L};
        p.clock = () -> now[0];
        boolean[] down = {true};
        AtomicInteger lists = new AtomicInteger();
        List<String> streams = new ArrayList<>();
        p.web = url -> {
            if (url.contains("/subcategories")) {
                lists.incrementAndGet();
                if (down[0]) throw new Http.HttpError(503, "");
                return data((JSONArray) Http.parse("[{\"name\":\"Slots & Casino\",\"slug\":\"slots\"}]"));
            }
            if (url.endsWith("/categories")) return Http.parse("[{\"name\":\"Games\",\"slug\":\"games\"}]");
            if (url.contains("/search")) return new JSONObject();
            streams.add(url.replaceFirst(".*&((sub)?category=[^&]*).*", "$1"));
            return data(new JSONArray());
        };
        p.liveInCategory("Gaming");
        p.liveInCategory("Slots & Casino");
        assertEquals("didn't load: not asked again for the next category", 1, lists.get());
        now[0] += 60_000;
        down[0] = false;
        p.liveInCategory("Slots & Casino");
        assertEquals("a minute later it is", 2, lists.get());
        assertEquals("category=games", streams.get(0));
        assertEquals("the address name it lists", "subcategory=slots", streams.get(streams.size() - 1));
        now[0] += 59 * 60_000;
        p.liveInCategory("Gaming");
        assertEquals("kept for an hour", 2, lists.get());
        now[0] += 60_000;
        p.liveInCategory("Gaming");
        assertEquals(3, lists.get());
    }

    /** A channel's past streams are asked for by its number: the one the live check found, without asking about the channel again. */
    @Test(timeout = 20_000)
    public void kicksPastStreamsUseTheNumberAlreadyKnown() throws Exception {
        onATv(app -> {
            KickProvider p = new KickProvider();
            List<String> asked = new ArrayList<>();
            p.web = url -> {
                asked.add(url.replaceFirst("https://[^/]+/api/", ""));
                return url.endsWith("/videos") ? data(new JSONArray()) : Http.parse("{\"id\":77,\"slug\":\"demo\"}");
            };
            Channel c = new Channel();
            c.service = Service.KICK;
            c.id = "demo";
            p.videos(c);
            p.videos(c);
            assertEquals(Arrays.asList("v2/channels/demo", "v1/channels/77/videos", "v1/channels/77/videos"), asked);
        });
    }
}

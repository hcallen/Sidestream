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
}

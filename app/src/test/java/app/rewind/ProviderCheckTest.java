package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** How each service is asked who's live: several channels together, every channel in turn, one fetch shared. */
public class ProviderCheckTest {
    private static Store.Followed follow(String id) {
        Store.Followed f = new Store.Followed();
        f.id = id;
        f.name = id;
        return f;
    }

    private static Channel channel(String id) {
        Channel c = new Channel();
        c.id = id;
        return c;
    }

    // ---------------- services asked one channel at a time (Kick, Rumble, Vaughn) ----------------

    /**
     * Three channels have to be asked about at the same moment for any to answer: asked one after another, each
     * would wait for the others in vain and none would load.
     */
    @Test(timeout = 30_000)
    public void channelsAreAskedSeveralAtOnce() throws Exception {
        CountDownLatch together = new CountDownLatch(3);
        Provider p = new Provider() {
            @Override
            Service service() {
                return Service.KICK;
            }

            @Override
            List<Channel> liveNow() {
                return new ArrayList<>();
            }

            @Override
            Channel channel(String id) throws IOException {
                together.countDown();
                try {
                    if (!together.await(3, TimeUnit.SECONDS)) throw new IOException("asked alone");
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
                if (id.equals("gone")) throw new IOException("no such channel");
                return ProviderCheckTest.channel(id);
            }

            @Override
            List<Video> videos(Channel c) {
                return new ArrayList<>();
            }

            @Override
            List<Channel> search(String q) {
                return new ArrayList<>();
            }
        };
        List<Channel> got = p.refresh(Arrays.asList(follow("a"), follow("b"), follow("gone"), follow("c"), follow("d")));
        List<String> ids = new ArrayList<>();
        for (Channel c : got) ids.add(c.id);
        assertEquals(Arrays.asList("a", "b", "c", "d"), ids); // in order, the one that couldn't load left out
    }

    // ---------------- YouTube ----------------

    private static List<String> ids(String prefix, int n) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(prefix + i);
        return out;
    }

    /** 40 channels with a stream, 15 pages a check: three checks in a row read every channel's page. */
    @Test
    public void everyFollowedChannelGetsItsTurn() {
        YouTubeProvider yt = new YouTubeProvider();
        List<String> rest = ids("c", 40);
        Set<String> read = new HashSet<>();
        for (int check = 0; check < 3; check++) {
            List<String> picked = yt.pick(new ArrayList<>(), rest);
            assertEquals(15, picked.size());
            assertEquals(15, new HashSet<>(picked).size());
            read.addAll(picked);
        }
        assertEquals(new HashSet<>(rest), read);
    }

    /** Channels that were live last time are read every check, ahead of the others, which share what's left. */
    @Test
    public void liveChannelsAreReadEveryCheck() {
        YouTubeProvider yt = new YouTubeProvider();
        List<String> live = Arrays.asList("live1", "live2"), rest = ids("c", 30);
        Set<String> read = new HashSet<>();
        for (int check = 0; check < 3; check++) {
            List<String> picked = yt.pick(live, rest);
            assertEquals(15, picked.size());
            assertEquals(live, picked.subList(0, 2));
            read.addAll(picked.subList(2, 15));
        }
        assertEquals(new HashSet<>(rest), read); // 13 a check: all 30 within three
        assertEquals(Arrays.asList("live1", "c0", "c1"), new YouTubeProvider().pick(Arrays.asList("live1"), ids("c", 2))); // few enough: all of them
    }

    /** More live channels than a check reads: they take turns too, and the others still get theirs beside them. */
    @Test
    public void manyLiveChannelsTakeTurns() {
        YouTubeProvider yt = new YouTubeProvider();
        List<String> live = ids("live", 20), all = ids("c", 5);
        all.addAll(live);
        Set<String> read = new HashSet<>();
        for (int check = 0; check < 2; check++) {
            List<String> picked = yt.pick(live, ids("c", 5));
            assertEquals(15, picked.size());
            read.addAll(picked);
        }
        assertEquals("11 of the live ones and 4 of the others a check", new HashSet<>(all), read);
        assertEquals("nobody else has a stream: every page is for the live ones", 15, new HashSet<>(yt.pick(live, new ArrayList<>())).size());
    }

    /** With as many channels live as a check reads pages for, one that goes live is still found by the next check. */
    @Test(timeout = 30_000)
    public void aChannelGoingLiveIsFoundHoweverManyAreLive() throws Exception {
        YouTubeProvider yt = new YouTubeProvider();
        FakeYouTube web = new FakeYouTube();
        List<String> ids = ids("on", 15);
        web.live.addAll(ids);
        yt.savedLive = () -> new ArrayList<>(ids("on", 15));
        yt.web = web;
        ids.add("starts");
        List<Store.Followed> follows = youTubeFollows(ids.toArray(new String[0]));
        assertFalse(byId(yt.refresh(follows)).get("starts").live);
        web.live.add("starts");
        Channel starts = byId(yt.refresh(follows)).get("starts");
        assertTrue("found by the very next check", starts != null && starts.live);
    }

    /** A channel deleted while live: its page isn't there any more, so it's gone and offline, and isn't asked for as live again. One that only failed stays unknown. */
    @Test(timeout = 30_000)
    public void aYouTubeChannelDeletedWhileLiveIsOffline() throws Exception {
        YouTubeProvider yt = new YouTubeProvider();
        yt.savedLive = () -> Arrays.asList("deleted", "slow", "lofi");
        List<String> looked = java.util.Collections.synchronizedList(new ArrayList<>());
        FakeYouTube web = new FakeYouTube();
        yt.web = new YouTubeProvider.Web() {
            @Override
            public boolean hasStream(String id) {
                looked.add(id);
                return web.hasStream(id);
            }

            @Override
            public YouTubeWeb.Page channel(String id, String tab) throws IOException {
                if (id.equals("deleted")) throw new Http.HttpError(404, "");
                if (id.equals("slow")) throw new Http.HttpError(503, "");
                return web.channel(id, tab);
            }
        };
        Map<String, Channel> got = byId(yt.refresh(youTubeFollows("deleted", "slow", "lofi")));
        assertEquals("the one that failed is left out", new HashSet<>(Arrays.asList("deleted", "lofi")), got.keySet());
        assertFalse(got.get("deleted").live);
        assertTrue(got.get("deleted").gone);
        assertTrue(got.get("lofi").live);
        assertTrue(looked.isEmpty());
        yt.refresh(youTubeFollows("deleted", "slow", "lofi"));
        assertEquals("no longer among the live ones", Arrays.asList("deleted"), looked);
    }

    /**
     * A whole check against a stand-in for YouTube, 40 followed channels: every channel's page gets read within a
     * few checks, a channel found live is then read every time, and a channel that couldn't be asked
     * about or read is left out of the answer (nothing known) rather than reported offline.
     */
    @Test(timeout = 60_000)
    public void youTubeCheckTakesTurnsAndLeavesOutWhatItCouldNotLoad() throws Exception {
        YouTubeProvider yt = new YouTubeProvider();
        yt.savedLive = ArrayList::new;
        AtomicInteger pagesRead = new AtomicInteger();
        yt.web = new YouTubeProvider.Web() {
            @Override
            public boolean hasStream(String id) throws IOException {
                if (id.equals("ch5")) throw new IOException("didn't answer");
                return !id.equals("ch6"); // the others: live, or waiting to begin
            }

            @Override
            public YouTubeWeb.Page channel(String id, String tab) throws IOException {
                pagesRead.incrementAndGet();
                if (id.equals("ch7")) throw new IOException("page didn't load");
                YouTubeWeb.Page p = new YouTubeWeb.Page();
                p.channel = ProviderCheckTest.channel(id);
                p.channel.service = Service.YOUTUBE;
                p.channel.name = "Name of " + id;
                p.channel.live = id.equals("ch20") || id.equals("ch39");
                p.videos.add(new Video());
                return p;
            }
        };
        List<Store.Followed> follows = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            Store.Followed f = follow("ch" + i);
            f.service = Service.YOUTUBE;
            f.name = "Channel " + i;
            f.avatar = "https://pics.example/" + i + ".png";
            follows.add(f);
        }
        Set<String> answered = new HashSet<>(), live = new HashSet<>();
        for (int check = 0; check < 3; check++) {
            int before = pagesRead.get();
            for (Channel c : yt.refresh(follows)) {
                answered.add(c.id);
                if (c.live) live.add(c.id);
            }
            assertTrue(pagesRead.get() - before <= YouTubeProvider.PAGES);
        }
        Set<String> all = new HashSet<>(ids("ch", 40));
        all.remove("ch5");
        all.remove("ch7");
        assertEquals(all, answered);
        assertEquals(new HashSet<>(Arrays.asList("ch20", "ch39")), live);
        // From now on the two live ones are in every answer, and still live.
        for (int check = 0; check < 2; check++) {
            Set<String> liveNow = new HashSet<>();
            for (Channel c : yt.refresh(follows)) {
                if (c.live) liveNow.add(c.id);
                if (c.id.equals("ch6")) assertFalse(c.live);
                assertEquals("Channel " + c.id.substring(2), c.name); // the followed name, as before
            }
            assertEquals(live, liveNow);
        }
    }

    /**
     * A stand-in for YouTube with channels like the real ones: "radio" (a stream it began eleven days ago) and "lofi"
     * are live; those in {@code waiting} have a stream that hasn't begun; the others have none.
     */
    private static final class FakeYouTube implements YouTubeProvider.Web {
        final Set<String> live = new HashSet<>(Arrays.asList("radio", "lofi")), waiting = new HashSet<>();
        final List<String> pagesRead = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public boolean hasStream(String id) {
            return live.contains(id) || waiting.contains(id);
        }

        @Override
        public YouTubeWeb.Page channel(String id, String tab) {
            pagesRead.add(id);
            YouTubeWeb.Page p = new YouTubeWeb.Page();
            p.channel = ProviderCheckTest.channel(id);
            p.channel.service = Service.YOUTUBE;
            p.channel.name = "Name of " + id;
            p.channel.live = live.contains(id);
            if (p.channel.live) {
                p.channel.liveVideoId = "vid-" + id;
                p.channel.liveTitle = "Essentials Radio - chill beats to enjoy Winter to ❄️";
                p.channel.viewers = 527;
            }
            p.videos.add(new Video());
            return p;
        }
    }

    private static List<Store.Followed> youTubeFollows(String... ids) {
        List<Store.Followed> out = new ArrayList<>();
        for (String id : ids) {
            Store.Followed f = follow(id);
            f.service = Service.YOUTUBE;
            out.add(f);
        }
        return out;
    }

    private static Map<String, Channel> byId(List<Channel> got) {
        Map<String, Channel> out = new HashMap<>();
        for (Channel c : got) out.put(c.id, c);
        return out;
    }

    /**
     * A channel live for days (a 24/7 radio) is live in the follow list's check, the same as on its channel page,
     * which reads the same page.
     */
    @Test(timeout = 30_000)
    public void aStreamBegunLongAgoIsLiveInTheCheckAsOnItsPage() throws Exception {
        YouTubeProvider yt = new YouTubeProvider();
        yt.savedLive = ArrayList::new;
        FakeYouTube web = new FakeYouTube();
        yt.web = web;
        Map<String, Channel> got = byId(yt.refresh(youTubeFollows("lofi", "radio", "q0")));
        assertEquals(3, got.size());
        assertTrue(got.get("lofi").live);
        assertTrue("a stream begun eleven days ago", got.get("radio").live);
        assertEquals("vid-radio", got.get("radio").liveVideoId);
        assertEquals("Essentials Radio - chill beats to enjoy Winter to ❄️", got.get("radio").liveTitle);
        assertEquals(527, got.get("radio").viewers);
        assertFalse(got.get("q0").live);
        assertFalse("no stream: its large page isn't read", web.pagesRead.contains("q0"));
        Channel page = yt.channel("radio"); // what the channel page shows
        assertEquals(page.live, got.get("radio").live);
        assertEquals(page.liveVideoId, got.get("radio").liveVideoId);
    }

    /** A long list is checked whole every time: the one live channel at its end shows at once, and only its page is read. */
    @Test(timeout = 30_000)
    public void aLongListIsCheckedWholeEveryTime() throws Exception {
        YouTubeProvider yt = new YouTubeProvider();
        yt.savedLive = ArrayList::new;
        FakeYouTube web = new FakeYouTube();
        yt.web = web;
        List<String> ids = ids("q", 400);
        ids.add("radio");
        Map<String, Channel> got = byId(yt.refresh(youTubeFollows(ids.toArray(new String[0]))));
        assertEquals("every one answered", 401, got.size());
        assertTrue(got.get("radio").live);
        assertEquals(Arrays.asList("radio"), web.pagesRead);
        web.live.add("q7");
        assertTrue("begun since: in the next check", byId(yt.refresh(youTubeFollows(ids.toArray(new String[0])))).get("q7").live);
    }

    /**
     * After a restart, a channel live at the last saved check is read first (as live last time), even when more
     * channels wait for a stream to begin than a check reads; without that it would be unknown until its turn.
     */
    @Test(timeout = 30_000)
    public void liveAtTheSavedCheckIsReadFirstAfterARestart() throws Exception {
        YouTubeProvider yt = new YouTubeProvider();
        yt.savedLive = () -> Arrays.asList("radio");
        FakeYouTube web = new FakeYouTube();
        yt.web = web;
        List<String> ids = ids("q", 20);
        web.waiting.addAll(ids);
        ids.add("radio"); // last in the list: past the first check's turn
        Map<String, Channel> got = byId(yt.refresh(youTubeFollows(ids.toArray(new String[0]))));
        assertTrue(got.get("radio").live);
        assertTrue(web.pagesRead.contains("radio"));
        assertTrue(web.pagesRead.size() <= YouTubeProvider.PAGES);
    }

    /**
     * Two checks starting at once after a restart (Home and a pop-up): the one that doesn't load the saved list
     * waits for it instead of going ahead without it, which would leave a live channel unknown until its turn.
     */
    @Test(timeout = 30_000)
    public void aCheckStartingDuringTheRestartSeedingStillReadsTheSavedLiveFirst() throws Exception {
        YouTubeProvider yt = new YouTubeProvider();
        FakeYouTube web = new FakeYouTube();
        yt.web = web;
        List<String> ids = ids("q", 20);
        web.waiting.addAll(ids);
        ids.add("radio"); // last in the list: past a check's turn
        List<Store.Followed> follows = youTubeFollows(ids.toArray(new String[0]));
        java.util.concurrent.CountDownLatch secondDone = new java.util.concurrent.CountDownLatch(1);
        List<Channel> second = java.util.Collections.synchronizedList(new ArrayList<>());
        Thread other = new Thread(() -> {
            try {
                second.addAll(yt.refresh(follows));
            } catch (Exception ignored) {
            }
            secondDone.countDown();
        });
        yt.savedLive = () -> {
            other.start(); // the second check starts while the saved list is still being read
            try {
                secondDone.await(2, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
            return Arrays.asList("radio");
        };
        Map<String, Channel> first = byId(yt.refresh(follows));
        other.join();
        assertTrue(first.get("radio").live);
        Channel radio = byId(second).get("radio");
        assertTrue("the second check knew radio was live", radio != null && radio.live);
    }

    @Test
    public void youTubeLinksNameTheirChannelPage() {
        assertEquals("c/SomeName", YouTubeProvider.channelPath("https://www.youtube.com/c/SomeName"));
        assertEquals("user/OldName", YouTubeProvider.channelPath("youtube.com/user/OldName/videos?view=0"));
        assertEquals("@handle", YouTubeProvider.channelPath("youtube.com/@handle"));
        assertEquals("@handle", YouTubeProvider.channelPath(" HTTPS://M.YouTube.com/@handle/streams "));
        assertEquals("@handle", YouTubeProvider.channelPath("@handle"));
        assertEquals("@handle", YouTubeProvider.channelPath("handle"));
        assertEquals("UCabcdefghijklmnopqrst_-", YouTubeProvider.channelPath("https://www.youtube.com/channel/UCabcdefghijklmnopqrst_-/live"));
        assertEquals("UCabcdefghijklmnopqrst_-", YouTubeProvider.channelPath("UCabcdefghijklmnopqrst_-"));
    }

    // ---------------- Twitch ----------------

    /**
     * Screens ask "is Twitch ready?" while drawing (Provider.usable): nothing the provider does may hold its own
     * lock, or a slow token request would freeze them.
     */
    @Test
    public void twitchNeverHoldsItsOwnLock() {
        for (Method m : TwitchProvider.class.getDeclaredMethods()) {
            assertFalse(m.getName() + " is synchronized", Modifier.isSynchronized(m.getModifiers()));
        }
    }

    private static JSONObject tokenAnswer(String token, long seconds) throws Exception {
        return new JSONObject().put("access_token", token).put("expires_in", seconds);
    }

    /** While a token request is on its way, reading the token doesn't wait, and a second asker shares the one request. */
    @Test(timeout = 30_000)
    public void aTokenRequestBlocksNoReader() throws Exception {
        TwitchProvider.AppToken tokens = new TwitchProvider.AppToken();
        CountDownLatch sent = new CountDownLatch(1), answer = new CountDownLatch(1);
        AtomicInteger requests = new AtomicInteger();
        TwitchProvider.AppToken.Request slow = () -> {
            requests.incrementAndGet();
            sent.countDown();
            try {
                answer.await();
                return tokenAnswer("tok", 3600);
            } catch (Exception e) {
                throw new IOException(e);
            }
        };
        String[] got = new String[2];
        Thread first = new Thread(() -> {
            try {
                got[0] = tokens.get("keys", false, slow);
            } catch (IOException ignored) {
            }
        });
        first.start();
        assertTrue(sent.await(5, TimeUnit.SECONDS));
        Thread second = new Thread(() -> {
            try {
                got[1] = tokens.get("keys", false, slow);
            } catch (IOException ignored) {
            }
        });
        second.start();
        long t0 = System.nanoTime();
        assertNull(tokens.current("keys", System.currentTimeMillis())); // answers at once: no token yet
        assertTrue(System.nanoTime() - t0 < TimeUnit.SECONDS.toNanos(2));
        Thread.sleep(200); // the second asker is waiting for the first one's request by now
        answer.countDown();
        first.join(5000);
        second.join(5000);
        assertEquals("tok", got[0]);
        assertEquals("tok", got[1]);
        assertEquals(1, requests.get());
    }

    /** A token is used until five minutes before Twitch says it ends, only for the keys it was made with, and replaced when refused. */
    @Test
    public void tokenIsKeptRenewedAndTiedToItsKeys() throws Exception {
        TwitchProvider.AppToken tokens = new TwitchProvider.AppToken();
        AtomicInteger requests = new AtomicInteger();
        TwitchProvider.AppToken.Request r = () -> {
            try {
                return tokenAnswer("tok" + requests.incrementAndGet(), 3600);
            } catch (Exception e) {
                throw new IOException(e);
            }
        };
        long now = System.currentTimeMillis();
        assertEquals("tok1", tokens.get("id\nsecret", false, r));
        assertEquals("tok1", tokens.get("id\nsecret", false, r));
        assertEquals(1, requests.get());
        assertEquals("tok1", tokens.current("id\nsecret", now + 54 * 60_000L));
        assertNull(tokens.current("id\nsecret", now + 56 * 60_000L));
        assertNull(tokens.current("id\nother", now));
        assertEquals("tok2", tokens.get("id\nsecret", true, r)); // Twitch refused it
        assertEquals("tok3", tokens.get("id\nother", false, r)); // the keys changed in Settings
        assertEquals(3, requests.get());
        try {
            new TwitchProvider.AppToken().get("k", false, () -> {
                throw new IOException("no network");
            });
            fail();
        } catch (IOException expected) {
        }
    }

    /** A check of who's live asks Twitch for names and pictures only of channels it hasn't asked about in the last six hours. */
    @Test
    public void twitchAsksOnlyForNamesItDoesNotHave() {
        TwitchProvider.Known known = new TwitchProvider.Known();
        long t = 1_700_000_000_000L;
        known.put("1", "alpha", "Alpha", "https://pics.example/a.png", "about a", t);
        Channel a = channel("1"), b = channel("2");
        a.name = "old name";
        List<Channel> ask = known.fill(Arrays.asList(a, b), t + 60_000);
        assertEquals(1, ask.size());
        assertSame(b, ask.get(0));
        assertEquals("alpha", a.login);
        assertEquals("Alpha", a.name);
        assertEquals("https://pics.example/a.png", a.avatar);
        assertEquals("about a", a.bio);
        assertEquals("", b.avatar);
        // Almost six hours later it is still kept; after that Twitch is asked again, so a new name or picture arrives.
        assertTrue(known.fill(Arrays.asList(channel("1")), t + 6 * 3_600_000L - 1).isEmpty());
        assertEquals(1, known.fill(Arrays.asList(channel("1")), t + 6 * 3_600_000L).size());
    }

    // ---------------- BitChute ----------------

    private static JSONObject stream(int i, long viewers, String sensitivity) throws Exception {
        return new JSONObject().put("video_id", "vid" + i).put("video_name", "Stream " + i).put("view_count", viewers)
                .put("sensitivity_id", sensitivity)
                .put("channel", new JSONObject().put("channel_id", "chan" + i).put("channel_name", "Channel " + i));
    }

    /**
     * BitChute lists 45 streams, the most watched one last. All of them count for "is this channel live", the most
     * watched come first, and only the first 40 of those are the ones shown.
     */
    @Test
    public void everyListedStreamCountsAsLive() throws Exception {
        JSONArray vs = new JSONArray();
        for (int i = 0; i < 45; i++) vs.put(stream(i, i == 44 ? 9000 : 100 - i, "normal"));
        vs.put(stream(99, 50_000, "nsfw")); // not for everyone: never listed
        List<Channel> listed = BitChuteProvider.listed(vs);
        assertEquals(45, listed.size());
        assertEquals("chan44", listed.get(0).id);
        assertEquals(9000, listed.get(0).viewers);
        assertEquals("chan0", listed.get(1).id);
        assertEquals("vid0", listed.get(1).liveVideoId);
        assertTrue(listed.get(1).live);
        assertEquals("chan43", listed.get(44).id);

        // The first 40 were checked to be sending video; chan3 (one of them) wasn't, so it is offline.
        List<Channel> shown = new ArrayList<>(listed.subList(0, BitChuteProvider.SHOWN));
        assertEquals(40, shown.size());
        Channel silent = null;
        for (Channel c : shown) {
            c.playUrl = "https://live.example/" + c.id + ".m3u8";
            if (c.id.equals("chan3")) silent = c;
        }
        shown.remove(silent);
        listed.remove(silent); // as the check does for one that sends nothing
        BitChuteProvider.Live live = new BitChuteProvider.Live(listed, shown);
        assertEquals(39, live.shown.size());
        assertNull(live.byChannel.get("chan3"));
        assertSame(listed.get(0), live.byChannel.get("chan44"));
        // Past the 40 shown: still live for a followed channel, its playlist address looked up when asked.
        for (int i = 39; i <= 43; i++) {
            Channel c = live.byChannel.get("chan" + i);
            assertTrue("chan" + i, c != null && c.live && c.playUrl.isEmpty());
        }
        assertEquals(39 + 5, live.byChannel.size());
        assertNull(live.byChannel.get("chan99"));
    }

    /**
     * Followed channels live past the checked ones are looked at side by side: one sending video is live, one that
     * sends nothing is offline (and dropped from the list), and one whose look failed is left out, so it stays as it was.
     */
    @Test(timeout = 20_000)
    public void followedStreamsPastTheShownOnesAreLookedAtTogether() throws Exception {
        JSONArray vs = new JSONArray();
        for (int i = 0; i < 44; i++) vs.put(stream(i, 1000 - i, "normal"));
        List<Channel> listed = BitChuteProvider.listed(vs);
        List<Channel> shown = new ArrayList<>(listed.subList(0, BitChuteProvider.SHOWN));
        for (Channel c : shown) c.playUrl = "https://live.example/" + c.id + ".m3u8";
        BitChuteProvider.Live live = new BitChuteProvider.Live(listed, shown);
        List<Store.Followed> follows = new ArrayList<>();
        for (String id : new String[]{"chan0", "chan40", "chan41", "chan42", "offline"}) {
            Store.Followed f = new Store.Followed();
            f.service = Service.BITCHUTE;
            f.id = id;
            f.name = id;
            follows.add(f);
        }
        CountDownLatch together = new CountDownLatch(3);
        List<String> looked = java.util.Collections.synchronizedList(new ArrayList<>());
        List<Channel> got = BitChuteProvider.followed(live, follows, l -> {
            looked.add(l.id);
            together.countDown();
            try {
                assertTrue("looked at one after another", together.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            if (l.id.equals("chan41")) {
                live.byChannel.remove(l.id, l); // as the real look does for a stream that sends nothing
                return false;
            }
            if (l.id.equals("chan42")) throw new IOException("slow");
            l.playUrl = "https://live.example/" + l.id + ".m3u8";
            return true;
        });
        assertEquals(3, looked.size()); // chan0 was checked already: not looked at again
        assertFalse(looked.contains("chan0"));
        Map<String, Channel> by = new HashMap<>();
        for (Channel c : got) by.put(c.id, c);
        assertEquals(4, got.size());
        assertTrue(by.get("chan0").live);
        assertTrue(by.get("chan40").live);
        assertEquals("https://live.example/chan40.m3u8", by.get("chan40").playUrl);
        assertFalse(by.get("chan41").live);
        assertFalse(by.containsKey("chan42")); // can't tell: left out
        assertFalse(by.get("offline").live);
    }

    // ---------------- shared pieces ----------------

    /** A live list is fetched once for everyone asking together, kept for its time, and not kept when the fetch fails. */
    @Test(timeout = 30_000)
    public void cachedListIsFetchedOnceForEveryoneAsking() throws Exception {
        Cached<List<String>> cache = new Cached<>(60_000);
        assertNull(cache.peek());
        try {
            cache.get(() -> {
                throw new IOException("down");
            });
            fail();
        } catch (IOException expected) {
        }
        assertNull(cache.peek());
        AtomicInteger fetches = new AtomicInteger();
        CountDownLatch go = new CountDownLatch(1);
        List<Thread> askers = new ArrayList<>();
        List<List<String>> got = java.util.Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < 4; i++) {
            Thread t = new Thread(() -> {
                try {
                    go.await();
                    got.add(cache.get(() -> {
                        fetches.incrementAndGet();
                        try {
                            Thread.sleep(300); // long enough for the others to arrive meanwhile
                        } catch (InterruptedException e) {
                            throw new IOException(e);
                        }
                        return Arrays.asList("x");
                    }));
                } catch (Exception ignored) {
                }
            });
            t.start();
            askers.add(t);
        }
        go.countDown();
        for (Thread t : askers) t.join(10_000);
        assertEquals(1, fetches.get());
        assertEquals(4, got.size());
        for (List<String> l : got) assertSame(got.get(0), l);
        assertSame(got.get(0), cache.peek());

        Cached<String> brief = new Cached<>(100);
        assertEquals("one", brief.get(() -> "one"));
        assertEquals("one", brief.get(() -> "two"));
        Thread.sleep(150);
        assertNull(brief.peek());
        assertEquals("two", brief.get(() -> "two"));
    }

    @Test
    public void categoryNamesBecomeLinkSlugs() {
        assertEquals("just-chatting", J.slug("Just Chatting"));
        assertEquals("irl-travel", J.slug("  IRL & Travel! "));
        assertEquals("counter-strike-2", J.slug("Counter-Strike 2"));
        assertEquals("", J.slug("!!!"));
        assertEquals("", J.slug(""));
    }

    @Test
    public void pastedNamesLoseTheirSiteAndAtSign() {
        assertEquals("demo_1", VaughnProvider.clean(" @Demo_1 "));
        assertEquals("demo", VaughnProvider.clean("HTTP://www.vaughnlive.tv/Demo/chat"));
        assertEquals("demo", BitChuteProvider.clean("@demo"));
        assertEquals("Demo", BitChuteProvider.clean("old.bitchute.com/channel/Demo?x=1"));
        assertEquals("", VaughnProvider.clean(null));
    }

    @Test
    public void aVideoTakesItsChannelsNameAndPicture() {
        Channel c = channel("id1");
        c.login = "login1";
        c.name = "Name";
        c.avatar = "https://pics.example/p.png";
        Video v = new Video();
        v.title = "kept";
        assertSame(v, v.by(c));
        assertEquals("id1", v.channelId);
        assertEquals("login1", v.channelLogin);
        assertEquals("Name", v.channelName);
        assertEquals("https://pics.example/p.png", v.avatar);
        assertEquals("kept", v.title);
    }
}

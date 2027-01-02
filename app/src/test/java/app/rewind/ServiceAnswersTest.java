package app.rewind;

import static app.rewind.TestChannels.ids;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * A service that fails, is slow or is cancelled says nothing: that must never read as "offline", "nothing is live" or
 * "no such channel". And the links and names people paste lead to the channel they name.
 */
public class ServiceAnswersTest {
    private static Channel channel(Service s, String id, boolean live) {
        Channel c = new Channel();
        c.service = s;
        c.id = c.login = c.name = id;
        c.live = live;
        if (live) c.liveVideoId = "vid-" + id;
        return c;
    }

    // ---------------- BitChute ----------------

    private static String address(String videoId) throws IOException {
        if (videoId.equals("vid-silent")) throw new BitChuteProvider.NotSending("no playlist");
        if (videoId.equals("vid-slow")) throw new SocketTimeoutException("timeout");
        return "https://live.example/" + videoId + ".m3u8";
    }

    /** Of three listed streams, the one sending nothing is offline; the one whose look failed isn't shown, but isn't offline either. */
    @Test(timeout = 20_000)
    public void aBitChuteStreamThatCouldNotBeCheckedIsNotOffline() throws Exception {
        List<Channel> listed = new ArrayList<>();
        for (String id : new String[]{"works", "silent", "slow"}) listed.add(channel(Service.BITCHUTE, id, true));
        BitChuteProvider.Live live = BitChuteProvider.sending(listed, ServiceAnswersTest::address);
        assertEquals(Arrays.asList("works"), ids(live.shown));
        assertEquals("https://live.example/vid-works.m3u8", live.shown.get(0).playUrl);
        assertNull(live.byChannel.get("silent"));
        assertNotNull(live.byChannel.get("slow"));

        List<Store.Followed> follows = new ArrayList<>();
        for (String id : new String[]{"works", "silent", "slow"}) follows.add(TestChannels.followed(Service.BITCHUTE, id));
        List<String> looked = Collections.synchronizedList(new ArrayList<>());
        List<Channel> got = BitChuteProvider.followed(live, follows, l -> {
            looked.add(l.id);
            throw new SocketTimeoutException("timeout");
        });
        assertEquals("only the unchecked one is looked at again", Arrays.asList("slow"), looked);
        assertEquals("still slow: left out, so it stays as it was", Arrays.asList("works", "silent"), ids(got));
        assertTrue(got.get(0).live);
        assertFalse(got.get(1).live);
    }

    /** When no listed stream could be checked, that is a failure (and isn't kept), not an empty list of what's live. */
    @Test(timeout = 20_000)
    public void noBitChuteAnswerAtAllIsAFailure() throws Exception {
        assertThrows(IOException.class, () -> BitChuteProvider.sending(Arrays.asList(channel(Service.BITCHUTE, "slow", true)), ServiceAnswersTest::address));
        assertTrue(BitChuteProvider.sending(Arrays.asList(channel(Service.BITCHUTE, "silent", true)), ServiceAnswersTest::address).shown.isEmpty());
        assertTrue(BitChuteProvider.sending(new ArrayList<>(), ServiceAnswersTest::address).shown.isEmpty());
    }

    /** A playlist that's gone or refused means no video; asked too often, too slow or BitChute's own trouble says nothing. */
    @Test
    public void onlySomeBitChuteAnswersMeanNoVideo() {
        for (int code : new int[]{403, 404, 410}) assertTrue("" + code, BitChuteProvider.noPlaylist(code));
        for (int code : new int[]{408, 429, 500, 503}) assertFalse("" + code, BitChuteProvider.noPlaylist(code));
    }

    /** A channel asked about while it plays: live or offline when BitChute says so, a failure (with the channel) when it can't. */
    @Test
    public void aBitChuteChannelIsOnlyOfflineWhenBitChuteSaysSo() throws Exception {
        List<Channel> listed = Arrays.asList(channel(Service.BITCHUTE, "works", true), channel(Service.BITCHUTE, "silent", true), channel(Service.BITCHUTE, "slow", true));
        BitChuteProvider.Live live = new BitChuteProvider.Live(listed, new ArrayList<>());
        Channel works = BitChuteProvider.withLive(channel(Service.BITCHUTE, "works", false), () -> live, ServiceAnswersTest::address);
        assertTrue(works.live);
        assertEquals("vid-works", works.liveVideoId);
        assertEquals("https://live.example/vid-works.m3u8", works.playUrl);
        assertFalse(BitChuteProvider.withLive(channel(Service.BITCHUTE, "silent", false), () -> live, ServiceAnswersTest::address).live);
        assertFalse(BitChuteProvider.withLive(channel(Service.BITCHUTE, "other", false), () -> live, ServiceAnswersTest::address).live);

        Channel slow = channel(Service.BITCHUTE, "slow", false);
        Provider.LiveUnknown e = assertThrows(Provider.LiveUnknown.class, () -> BitChuteProvider.withLive(slow, () -> live, ServiceAnswersTest::address));
        assertSame(slow, e.channel);
        assertFalse("nothing said about a stream", slow.live);
        Channel any = channel(Service.BITCHUTE, "works", false);
        assertThrows(Provider.LiveUnknown.class, () -> BitChuteProvider.withLive(any, () -> {
            throw new IOException("no list");
        }, ServiceAnswersTest::address));
    }

    /** To follow or open a channel it is enough that it was found; a channel known to be live stays so on its page. */
    @Test
    public void aChannelFoundWithoutItsLiveStatusCanStillBeUsed() throws Exception {
        Channel found = channel(Service.BITCHUTE, "demo", false);
        Cached.Fetch<Channel> ask = () -> {
            throw new Provider.LiveUnknown(found, new IOException("no list"));
        };
        assertSame(found, Provider.found(ask));
        assertThrows(Provider.NotFound.class, () -> Provider.found(() -> {
            throw new Provider.NotFound("none");
        }));
        Provider.LiveUnknown e = assertThrows(Provider.LiveUnknown.class, ask::get);
        Channel known = channel(Service.BITCHUTE, "demo", true);
        assertSame(known, e.or(known));
        assertSame(found, e.or(channel(Service.BITCHUTE, "demo", false)));
    }

    // ---------------- Vaughn ----------------

    private static VaughnProvider vaughn(Cached.Fetch<List<String>> names, AtomicInteger channelAsks) {
        VaughnProvider p = new VaughnProvider();
        p.web = new VaughnProvider.Web() {
            @Override
            public List<String> liveNames() throws IOException {
                return names.get();
            }

            @Override
            public Channel channel(String name, boolean skipMature) throws IOException {
                channelAsks.incrementAndGet();
                if (name.equals("down")) throw new SocketTimeoutException("timeout");
                if (name.equals("nobody")) throw new Provider.NotFound("none");
                return ServiceAnswersTest.channel(Service.VAUGHN, name, !name.equals("quiet"));
            }
        };
        return p;
    }

    private static VaughnProvider vaughn(String... names) {
        return vaughn(() -> Arrays.asList(names), new AtomicInteger());
    }

    /** A page that didn't load isn't "nobody is live": it's a failure, and the next question reads the page again. */
    @Test(timeout = 20_000)
    public void aVaughnPageThatDidNotLoadIsAskedForAgain() throws Exception {
        assertThrows(IOException.class, () -> VaughnWeb.names("[]"));
        assertThrows(IOException.class, () -> VaughnWeb.names("null"));

        AtomicInteger reads = new AtomicInteger();
        VaughnProvider p = vaughn(() -> {
            if (reads.incrementAndGet() == 1) return VaughnWeb.names("[]");
            return Arrays.asList("demo", "quiet", "nobody", "down");
        }, new AtomicInteger());
        assertThrows(IOException.class, p::liveNow);
        assertEquals("one that failed or isn't a channel doesn't hide the others", Arrays.asList("demo"), ids(p.liveNow()));
        assertEquals(2, reads.get());
        p.liveNow();
        assertEquals("kept once it's there", 2, reads.get());

        assertThrows("nobody found live, and one couldn't be asked", IOException.class, vaughn("down", "nobody")::liveNow);
        assertTrue(vaughn("quiet", "nobody").liveNow().isEmpty());
    }

    /** Cancelled while the page loads (a newer search started): says so, instead of handing back "no names". */
    @Test(timeout = 20_000)
    public void aCancelledVaughnReadSaysSo() {
        AtomicInteger closed = new AtomicInteger();
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedIOException.class, () -> VaughnWeb.await(new CountDownLatch(1), 5000, closed::incrementAndGet));
            assertEquals("the page is closed all the same", 1, closed.get());
            assertTrue("whoever called it can tell too", Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    /** Search: the channel of that exact name even without the live list; no answer at all is a failure, no such channel isn't. */
    @Test(timeout = 20_000)
    public void aVaughnSearchTellsNoAnswerFromNoChannel() throws Exception {
        Cached.Fetch<List<String>> noList = () -> {
            throw new IOException("no page");
        };
        assertEquals(Arrays.asList("demo"), ids(vaughn(noList, new AtomicInteger()).search("Demo")));
        assertEquals(Arrays.asList("demo"), ids(vaughn(noList, new AtomicInteger()).liveInCategory("demo")));
        assertThrows(IOException.class, () -> vaughn(noList, new AtomicInteger()).search("nobody"));
        assertThrows(IOException.class, () -> vaughn(noList, new AtomicInteger()).liveInCategory("quiet"));
        assertThrows("the name couldn't be asked about", IOException.class, () -> vaughn("demo").search("down"));
        assertTrue(vaughn("demo").search("nobody").isEmpty());
        assertEquals("offline, but it's the one", Arrays.asList("quiet"), ids(vaughn("demo").search("quiet")));
        AtomicInteger asks = new AtomicInteger();
        assertEquals("the exact name first", Arrays.asList("demo2", "demo2x"),
                ids(vaughn(() -> Arrays.asList("demo2x", "demo", "demo2"), asks).search("demo2")));
        assertEquals("already in the live list: not asked about again", 3, asks.get());
    }

    // ---------------- shared pieces ----------------

    /** One waiting for another's fetch lets go when it's cancelled, while the fetch goes on. */
    @Test(timeout = 20_000)
    public void aCancelledWaitForASharedListEnds() throws Exception {
        Cached<String> cache = new Cached<>(60_000);
        CountDownLatch fetching = new CountDownLatch(1), finish = new CountDownLatch(1);
        Thread first = new Thread(() -> {
            try {
                cache.get(() -> {
                    fetching.countDown();
                    try {
                        finish.await();
                    } catch (InterruptedException e) {
                        throw new IOException(e);
                    }
                    return "list";
                });
            } catch (IOException ignored) {
            }
        });
        first.start();
        assertTrue(fetching.await(5, TimeUnit.SECONDS));
        Throwable[] said = new Throwable[1];
        Thread second = new Thread(() -> {
            try {
                cache.get(() -> "another");
            } catch (Throwable e) {
                said[0] = e;
            }
        });
        try {
            second.start();
            second.interrupt();
            second.join(3000);
            assertFalse("still waiting", second.isAlive());
            assertTrue(String.valueOf(said[0]), said[0] instanceof InterruptedIOException);
        } finally {
            finish.countDown();
        }
        first.join(5000);
        assertEquals("the fetch it waited for went on", "list", cache.peek());
    }

    /** With a time limit, what hasn't answered by then counts as failed, and the rest are handed over. */
    @Test(timeout = 20_000)
    public void atOnceGivesUpOnLateAnswers() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        List<Callable<String>> tasks = Arrays.asList(() -> {
            never.await();
            return "late";
        }, () -> "quick");
        long t0 = System.nanoTime();
        assertEquals(Arrays.asList(null, "quick"), Workers.atOnce(2, tasks, 500));
        assertTrue(System.nanoTime() - t0 < TimeUnit.SECONDS.toNanos(5));
    }

    // ---------------- Twitch sign-in ----------------

    /** Waiting for the code to be entered outlasts a dropped connection and Twitch's own trouble; only a real answer ends it. */
    @Test
    public void signInKeepsWaitingThroughANetworkHiccup() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        try {
            OAuth.Config cfg = new OAuth.Config();
            cfg.clientId = "id";
            OAuth auth = new OAuth("test", cfg);
            OAuth.DeviceCode d = new OAuth.DeviceCode();
            d.deviceCode = "code";
            d.generation = auth.generation();
            for (IOException hiccup : new IOException[]{new SocketTimeoutException("timeout"), new java.net.UnknownHostException("id.example"),
                    new Http.HttpError(503, "down"), new Http.HttpError(429, "slow"), new Http.HttpError(400, "{\"message\":\"authorization_pending\"}")}) {
                assertFalse(hiccup.toString(), auth.poll(d, (url, form) -> {
                    throw hiccup;
                }));
            }
            assertFalse(auth.signedIn());
            for (String refusal : new String[]{"access_denied", "expired_token", "invalid device code"}) {
                assertThrows(refusal, IOException.class, () -> auth.poll(d, (url, form) -> {
                    throw new Http.HttpError(400, refusal);
                }));
            }
            assertTrue(auth.poll(d, (url, form) -> answer("tok")));
            assertTrue(auth.signedIn());
            OAuth.DeviceCode cancelled = new OAuth.DeviceCode();
            cancelled.generation = auth.generation();
            assertThrows("cancelled while Twitch answered", IOException.class, () -> auth.poll(cancelled, (url, form) -> {
                cancelled.cancel();
                return answer("other");
            }));
        } finally {
            Provider.app = before;
        }
    }

    private static JSONObject answer(String token) {
        return new JSONObject(Collections.singletonMap("access_token", token));
    }

    // ---------------- names and links ----------------

    private static List<String> all(Pattern p, String text) {
        List<String> out = new ArrayList<>();
        Matcher m = p.matcher(text);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    /** Links written one after another with commas or semicolons, with or without a space: every one, and nothing else in its name. */
    @Test
    public void pastedLinksMayBeSeparatedByCommas() {
        for (String sep : new String[]{", ", ",", ";", "\n", " "}) {
            Map<String, Channel> found = new LinkedHashMap<>();
            Importer.parseUrls("https://rumble.com/c/DemoOne" + sep + "https://rumble.com/user/DemoTwo" + sep
                    + "https://kick.com/demo-one" + sep + "kick.com/demo2" + sep + "https://kick.com/demo3", found);
            assertEquals("[" + sep + "]", Arrays.asList("c/DemoOne", "user/DemoTwo", "demo-one", "demo2", "demo3"), ids(new ArrayList<>(found.values())));
            assertEquals(Arrays.asList("demo_one", "demo_two"), all(Importer.TWITCH_URL, "twitch.tv/demo_one" + sep + "https://www.twitch.tv/demo_two"));
            assertEquals(Arrays.asList("demo_one", "demo_two"), all(Importer.VAUGHN_URL, "vaughn.live/demo_one" + sep + "https://vaughn.live/demo_two"));
            assertEquals(Arrays.asList("@demo:1", "@demo2"), all(Importer.ODYSEE_URL, "https://odysee.com/@demo:1" + sep + "odysee.com/@demo2"));
            assertEquals(Arrays.asList("@demo", "@demo2"), all(Importer.YT_URL, "https://youtube.com/@demo" + sep + "youtube.com/@demo2"));
        }
    }

    private static String channelIn(Pattern p, String link) {
        Matcher m = p.matcher(link);
        return m.find() ? m.group(1) : "";
    }

    /** A channel's link as the site shares it, or one of its tabs, is the channel's; another page under its name isn't. */
    @Test
    public void channelLinksWithMoreAfterTheNameAreKnown() {
        for (String end : new String[]{"", "/", "?sr=a", "/?a=b", "#chat", "/videos", "/about?x=1"}) {
            assertEquals(end, "demo_1", channelIn(Links.TWITCH_CHANNEL, "twitch.tv/demo_1" + end));
            assertEquals(end, "demo-1", channelIn(Links.KICK_CHANNEL, "kick.com/demo-1" + end));
        }
        assertEquals("demo_1", channelIn(Links.VAUGHN, "vaughn.live/demo_1?a=b"));
        assertEquals("", channelIn(Links.TWITCH_CHANNEL, "twitch.tv/demo_1/clip/SomeClip"));
        assertEquals("", channelIn(Links.TWITCH_CHANNEL, "twitch.tv/directory/category/chess"));
        assertEquals("", channelIn(Links.KICK_CHANNEL, "kick.com/category/chess"));
    }

    /** A Rumble video's page leads to its channel and a channel's own page to itself; a page that lists many leads to none. */
    @Test
    public void aRumblePageOfManyChannelsOpensNone() {
        String list = "<link rel=canonical href=https://rumble.com/browse/live><a href=\"/c/Someone?e9s=x\">a</a><a href=\"/user/Else\">b</a>";
        assertEquals("", Links.rumbleChannel("rumble.com/browse/live", list));
        assertEquals("", Links.rumbleChannel("rumble.com/videos?sort=views", list));
        assertEquals("", Links.rumbleChannel("rumble.com/videos", list));
        assertEquals("c/Demo", Links.rumbleChannel("rumble.com/v7abcde-a-demo.html?e9s=x", "<a href=\"/c/Demo?e9s=x\">a</a>"));
        assertEquals("c/demo", Links.rumbleChannel("rumble.com/Demo", "<link rel=canonical href=https://rumble.com/c/demo><a href=\"/c/other\">"));
        assertEquals("user/demo", Links.rumbleChannel("rumble.com/Demo", "<link rel=\"canonical\" href=\"https://rumble.com/user/demo\">"));
    }

    /** A name its service doesn't have isn't followed; one that couldn't be looked up still is. */
    @Test
    public void onlyANameTheServiceDoesNotHaveIsLeftOut() {
        List<String> asked = new ArrayList<>();
        Provider rumble = new Provider() {
            @Override
            Channel channel(String id) throws IOException {
                asked.add(id);
                if (id.equals("c/blocked")) throw new Http.HttpError(403, "");
                if (id.equals("c/slow")) throw new SocketTimeoutException("timeout");
                if (id.equals("c/real") || id.equals("user/moved")) return ServiceAnswersTest.channel(Service.RUMBLE, id, false);
                throw new Http.HttpError(404, "");
            }

            @Override
            Service service() {
                return Service.RUMBLE;
            }

            @Override
            List<Channel> liveNow() {
                return new ArrayList<>();
            }

            @Override
            List<Channel> search(String q) {
                return new ArrayList<>();
            }

            @Override
            List<Video> videos(Channel c) {
                return new ArrayList<>();
            }
        };
        assertNull(Importer.lookUp(rumble, channel(Service.RUMBLE, "c/typo", false)));
        assertEquals(Arrays.asList("c/typo", "user/typo"), asked);
        assertEquals("user/moved", Importer.lookUp(rumble, channel(Service.RUMBLE, "c/moved", false)).id);
        assertEquals("c/real", Importer.lookUp(rumble, channel(Service.RUMBLE, "c/real", false)).id);
        for (String id : new String[]{"c/blocked", "c/slow"}) {
            Channel c = channel(Service.RUMBLE, id, false);
            assertSame(c, Importer.lookUp(rumble, c));
        }
    }

    /** What the import then says: nothing followed is a failure; otherwise the names left out come after what was added. */
    @Test
    public void theNamesLeftOutAreNamed() {
        Map<Service, List<String>> missing = new EnumMap<>(Service.class);
        missing.put(Service.KICK, Collections.singletonList("typo"));
        Outcome none = Importer.result(0, 0, Collections.emptyList(), Inactive.NEVER, missing);
        assertFalse(none.ok);
        assertEquals("Couldn't find that Kick channel. Not found on Kick: typo.", none.text);
        Outcome some = Importer.result(2, 0, Collections.emptyList(), Inactive.NEVER, missing);
        assertTrue(some.ok);
        assertTrue(some.text, some.text.startsWith("Imported ") && some.text.endsWith(" Not found on Kick: typo."));
        assertFalse(Importer.result(2, 0, Collections.emptyList(), Inactive.NEVER, new EnumMap<>(Service.class)).text.contains("Not found"));
    }

    // ---------------- Rumble ----------------

    private static String rumblePage(String... items) {
        return "<script type=\"application/json\">{\"items\":[" + String.join(",", items) + "]}</script>";
    }

    /** A category Rumble doesn't have is empty; one that couldn't be read is a failure. */
    @Test
    public void aRumbleCategoryThatDidNotLoadIsAFailure() throws Exception {
        RumbleProvider p = new RumbleProvider();
        p.pages = path -> {
            throw new Http.HttpError(404, "");
        };
        assertTrue(p.liveInCategory("No such").isEmpty());
        p.pages = path -> {
            throw new Http.HttpError(503, "");
        };
        assertThrows(IOException.class, () -> p.liveInCategory("Chess"));
        p.pages = path -> {
            throw new SocketTimeoutException("timeout");
        };
        assertThrows(IOException.class, () -> p.liveInCategory("Chess"));
    }

    /** A channel with no streams listed: its name comes from its videos page, read once and not at every check. */
    @Test
    public void aRumbleChannelWithoutStreamsIsNotReadTwiceEveryCheck() throws Exception {
        RumbleProvider p = new RumbleProvider();
        List<String> read = new ArrayList<>();
        p.pages = path -> {
            read.add(path);
            return path.endsWith("/videos") ? rumblePage("{\"by\":{\"name\":\"The Demo\",\"thumb\":\"https://pics.example/a.png\",\"followers\":12}}") : rumblePage();
        };
        for (int check = 0; check < 3; check++) {
            Channel c = p.channel("c/demo");
            assertEquals("The Demo", c.name);
            assertEquals("https://pics.example/a.png", c.avatar);
            assertEquals(12, c.followers);
        }
        assertEquals(Arrays.asList("c/demo/livestreams", "c/demo/videos", "c/demo/livestreams", "c/demo/livestreams"), read);
    }

    // ---------------- YouTube ----------------

    /** Uploads that didn't load: a failure for who asked for them, then asked for again, without the streams page twice. */
    @Test
    public void youTubeUploadsThatDidNotLoadAreAskedForAgain() throws Exception {
        YouTubeProvider yt = new YouTubeProvider();
        List<String> read = new ArrayList<>();
        boolean[] down = {true};
        yt.web = new YouTubeProvider.Web() {
            @Override
            public boolean hasStream(String id) {
                return false;
            }

            @Override
            public YouTubeWeb.Page channel(String id, String tab) throws IOException {
                read.add(tab);
                YouTubeWeb.Page p = new YouTubeWeb.Page();
                p.channel = ServiceAnswersTest.channel(Service.YOUTUBE, id, false);
                if (tab.equals("videos")) {
                    if (down[0]) throw new IOException("didn't load");
                    p.videos.add(new Video());
                }
                return p;
            }
        };
        Channel c = yt.channel("demo");
        assertFalse(c.live); // that much is known
        assertThrows(IOException.class, () -> yt.videos(c));
        down[0] = false;
        assertEquals(1, yt.videos(c).size());
        assertEquals("then kept", 1, yt.videos(c).size());
        assertEquals(Arrays.asList("streams", "videos", "videos", "videos"), read);
    }

    // ---------------- Odysee ----------------

    private static final class FakeOdysee implements OdyseeProvider.Web {
        boolean liveDown = true;

        private static JSONObject demo() throws Exception {
            return new JSONObject("{\"claim_id\":\"abc\",\"name\":\"@demo\",\"value_type\":\"channel\",\"canonical_url\":\"lbry://@demo#a\",\"value\":{\"title\":\"Demo\"}}");
        }

        @Override
        public JSONObject post(String url, JSONObject body) {
            try {
                JSONObject result = new JSONObject();
                if (url.endsWith("resolve")) {
                    String asked = body.getJSONObject("params").getJSONArray("urls").getString(0);
                    result.put(asked, asked.contains("demo") ? demo() : new JSONObject().put("error", "none"));
                } else {
                    result.put("items", new JSONArray().put(demo()));
                }
                return new JSONObject().put("result", result);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }

        @Override
        public Object get(String url) throws IOException {
            if (url.contains("search")) return new JSONArray(Collections.singletonList(new JSONObject(Collections.singletonMap("claimId", "abc"))));
            if (liveDown) throw new Http.HttpError(502, "");
            return new JSONObject(Collections.singletonMap("data", new JSONArray()));
        }
    }

    /** Only Odysee's live list is down: the channel is still found (search, links, names), while its live status is a failure. */
    @Test
    public void odyseeChannelsAreFoundWithoutTheLiveList() throws Exception {
        OdyseeProvider p = new OdyseeProvider();
        FakeOdysee web = new FakeOdysee();
        p.web = web;
        assertEquals(Arrays.asList("abc"), ids(p.search("demo")));
        Object opened = p.open("@demo:a");
        assertTrue(opened instanceof Channel);
        assertEquals("Demo", ((Channel) opened).name);
        assertEquals("abc", Provider.found(() -> p.byName("demo")).id);
        assertThrows(Provider.LiveUnknown.class, () -> p.channel("abc"));
        assertThrows(Provider.NotFound.class, () -> Provider.found(() -> p.byName("nobody")));
        Store.Followed f = new Store.Followed();
        f.service = Service.ODYSEE;
        f.id = "abc";
        assertThrows("a check of who's live can't tell", IOException.class, () -> p.refresh(Collections.singletonList(f)));
        web.liveDown = false;
        assertFalse(p.channel("abc").live);
    }

    // ---------------- service icons ----------------

    /** A badge made while an icon couldn't be fetched (or just after) is filled in by the next fetch that works. */
    @Test
    public void badgesKeepWaitingForAnIconThatFailed() {
        ServiceIcons.Loads loads = new ServiceIcons.Loads();
        List<String> told = new ArrayList<>();
        Runnable first = () -> told.add("first"), second = () -> told.add("second");
        assertTrue(loads.start(Service.KICK, first, 100_000));
        assertFalse("one fetch at a time", loads.start(Service.KICK, null, 100_000));
        loads.asks.done(Service.KICK, false, 101_000);
        assertFalse("not again so soon", loads.start(Service.KICK, second, 120_000));
        assertTrue(loads.start(Service.KICK, null, 161_001));
        loads.asks.done(Service.KICK, true, 162_000);
        for (java.lang.ref.WeakReference<Runnable> r : loads.ready(Service.KICK)) r.get().run();
        assertEquals(Arrays.asList("first", "second"), told);
        assertTrue("each is told once", loads.ready(Service.KICK).isEmpty());
        java.lang.ref.Reference.reachabilityFence(first);
        java.lang.ref.Reference.reachabilityFence(second);
    }

    // ---------------- an answer without its list ----------------

    /** A page that came without its list (blocked, or laid out anew) doesn't say the channel is offline; "No videos found" does. */
    @Test(timeout = 20_000)
    public void aRumblePageWithoutItsListIsNotOffline() throws Exception {
        RumbleProvider p = new RumbleProvider();
        p.pages = path -> path.startsWith("c/blocked") ? "<html>Just a moment…</html>"
                : path.startsWith("c/broken") ? "<script type=\"application/json\">{\"items\":[{</script>"
                : path.startsWith("c/none") ? "<html>No videos found</html>"
                : rumblePage("{\"live\":true,\"title\":\"On\",\"by\":{\"name\":\"The Demo\"}}");
        assertThrows(IOException.class, () -> p.channel("c/blocked"));
        assertThrows(IOException.class, () -> p.channel("c/broken"));
        assertFalse(p.channel("c/none").live);
        assertTrue(p.channel("c/on").live);
        List<Store.Followed> follows = new ArrayList<>();
        for (String id : new String[]{"c/blocked", "c/none", "c/on"}) follows.add(TestChannels.followed(Service.RUMBLE, id));
        assertEquals("left out, so it stays as it was", Arrays.asList("c/none", "c/on"), ids(p.refresh(follows)));
    }

    /** BitChute's and Odysee's list of everyone live, missing from an answer: a failure. An empty one is an answer. */
    @Test(timeout = 20_000)
    public void anAnswerWithoutTheLiveListIsAFailure() throws Exception {
        BitChuteProvider b = new BitChuteProvider();
        List<Store.Followed> follows = Arrays.asList(TestChannels.followed(Service.BITCHUTE, "demo"));
        b.onNow = () -> null;
        assertThrows(IOException.class, () -> b.refresh(follows));
        assertThrows(IOException.class, b::liveNow);
        b.onNow = JSONArray::new;
        assertFalse(b.refresh(follows).get(0).live);

        OdyseeProvider o = new OdyseeProvider();
        for (String answer : new String[]{"{\"success\":false,\"data\":null}", "{\"error\":\"busy\"}"}) {
            o.web = odysee(new JSONObject(answer));
            assertThrows(answer, IOException.class, o::liveNow);
        }
        o.web = odysee(new JSONObject("{\"data\":[]}"));
        assertTrue(o.liveNow().isEmpty());
    }

    private static OdyseeProvider.Web odysee(Object liveList) {
        return new OdyseeProvider.Web() {
            @Override
            public JSONObject post(String url, JSONObject body) {
                throw new AssertionError("nobody to look up");
            }

            @Override
            public Object get(String url) {
                return liveList;
            }
        };
    }

    // ---------------- Vaughn's text, Twitch's tokens ----------------

    /** Vaughn writes an apostrophe as " #039 "; a number the streamer wrote after a # stays. */
    @Test
    public void aNumberInAVaughnTitleStays() {
        assertEquals("Demo's stream", VaughnProvider.plain("Demo #039 s stream"));
        assertEquals("Demo's stream", VaughnProvider.plain("Demo#039s stream"));
        for (String title : new String[]{"Road to #50", "Episode #100 tonight", "#42"}) assertEquals(title, VaughnProvider.plain(title));
        assertEquals("", VaughnProvider.plain("0"));
    }

    /** Only Twitch refusing the keys is told as wrong keys: its own trouble keeps its own failure. */
    @Test
    public void onlyARefusalBlamesTheTwitchKeys() {
        for (int code : new int[]{400, 401, 403}) assertTrue("" + code, TwitchProvider.noToken(new Http.HttpError(code, "")).getMessage().contains("client ID and secret"));
        for (int code : new int[]{429, 500, 503}) {
            Http.HttpError e = new Http.HttpError(code, "");
            assertSame("" + code, e, TwitchProvider.noToken(e));
        }
    }

    /** Two requests refused with the same token: the sign-in is refreshed for the first, and the second takes that token. */
    @Test
    public void aRefusedSignInIsRefreshedOnce() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        try {
            OAuth.Config cfg = new OAuth.Config();
            cfg.clientId = "id";
            OAuth auth = new OAuth("test", cfg);
            OAuth.DeviceCode d = new OAuth.DeviceCode();
            d.generation = auth.generation();
            assertTrue(auth.poll(d, (url, form) -> Http.object(Http.parse("{\"access_token\":\"old\",\"refresh_token\":\"r\"}"))));
            AtomicInteger refreshes = new AtomicInteger();
            OAuth.Ask service = (url, form) -> answer("new" + refreshes.incrementAndGet());
            assertEquals("old", auth.token(null, service));
            assertEquals("new1", auth.token("old", service));
            assertEquals("another request refused with the old one", "new1", auth.token("old", service));
            assertEquals("new1", auth.token(null, service));
            assertEquals(1, refreshes.get());
            assertEquals("the new one refused too", "new2", auth.token("new1", service));
        } finally {
            Provider.app = before;
        }
    }

    /**
     * Twitch takes a refresh token once: an answer dropped because the screen that asked had closed left the old one
     * here, and the next refresh signed the TV out. It is saved whoever is still waiting, and asked for once.
     */
    @Test
    public void aRefreshIsSavedThoughItsAskerIsGone() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        try {
            OAuth.Config cfg = new OAuth.Config();
            cfg.clientId = "id";
            OAuth auth = new OAuth("test", cfg);
            OAuth.DeviceCode d = new OAuth.DeviceCode();
            d.generation = auth.generation();
            assertTrue(auth.poll(d, (url, form) -> Http.object(Http.parse("{\"access_token\":\"old\",\"refresh_token\":\"r\"}"))));
            java.util.concurrent.CountDownLatch asked = new java.util.concurrent.CountDownLatch(1), answers = new java.util.concurrent.CountDownLatch(1);
            AtomicInteger refreshes = new AtomicInteger();
            OAuth.Ask slow = (url, form) -> {
                refreshes.incrementAndGet();
                asked.countDown();
                try {
                    answers.await();
                } catch (InterruptedException e) {
                    throw Workers.cancelled();
                }
                return answer("new");
            };
            Object[] got = new Object[2];
            Thread[] askers = new Thread[2];
            for (int i = 0; i < 2; i++) {
                int at = i;
                askers[i] = new Thread(() -> {
                    try {
                        got[at] = auth.token("old", slow);
                    } catch (IOException e) {
                        got[at] = e;
                    }
                });
                askers[i].start();
                asked.await();
            }
            askers[0].interrupt(); // its screen closed
            askers[0].join(5_000);
            assertTrue("it stops waiting", got[0] instanceof java.io.InterruptedIOException);
            answers.countDown();
            askers[1].join(5_000);
            assertEquals("the other has the answer", "new", got[1]);
            assertEquals("and it is kept", "new", auth.token("old", slow));
            assertEquals(1, refreshes.get());
        } finally {
            Provider.app = before;
        }
    }

    /** A reply nested without end closed the app, from any thread. */
    @Test
    public void aReplyNestedWithoutEndIsOnlyABadOne() throws Exception {
        assertTrue("Android's own reader has no limit, as the one in these tests has", Sources.method(Sources.main("Http"), "    static Object parse(String s) throws IOException {").contains("catch (JSONException | StackOverflowError e)"));
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 300_000; i++) deep.append("{\"a\":");
        assertThrows(IOException.class, () -> Http.parse(deep.toString()));
        assertThrows(IOException.class, () -> YouTubeWeb.data("ytInitialData = " + deep));
        assertThrows(IOException.class, () -> YouTubeWeb.data("ytInitialData = '" + deep + "'"));
        assertTrue("its quoted form goes the same way", Sources.main("YouTubeWeb").contains("return Http.object(Http.parse(unescape(html.substring(i + 1, end))));"));
    }

    /** The raid listener takes a connection for working once Twitch took a subscription, and replaces a token it refuses. */
    @Test
    public void aRaidListenerNobodyListensToWaitsLonger() throws Exception {
        String raids = Sources.main("Raids");
        String run = Sources.method(raids, "    private static void runTwitch() {");
        ScreensTest.inOrder(run, "if (subscribe(session, id)) {", "backoff.worked();", "else retryAt.put(");
        assertEquals(1, Sources.count(run, "backoff.worked()"));
        assertTrue(Sources.method(raids, "    private static boolean subscribe(String session, String broadcasterId) {").contains(".signed(true, h -> Http.postJson("));
        ScreensTest.inOrder(Sources.method(Sources.main("TwitchProvider"), "    JSONObject signed(boolean own, Call call) throws IOException {"), "auth().token(refused)", "return call.with(h);", "if (e.code != 401 || refused != null) throw e;", "refused = t;");
        String kick = Sources.method(Sources.main("KickProvider"), "    private void loadCategories() throws IOException {");
        ScreensTest.inOrder(kick, "askingCats.lockInterruptibly();", "categoriesIfDue();", "askingCats.unlock();");
        assertEquals("looked in while it's filled, neither list is ever half there", 2, Sources.count(Sources.main("KickProvider"), "        take(") ); // waiting on a slow Kick can be given up
    }
}

package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Review, 2026-12-21: the shared check of who's live. A service that answered nothing has failed, a channel its service
 * no longer has counts as checked, screens waiting for a check share one and keep to their time, and the services'
 * questions never wait behind other fetches.
 */
public class ServicesCheckTest {
    private android.content.Context before;

    @Before
    public void freshSavedCheck() {
        before = Provider.app;
        Provider.app = new FakePrefs.App();
        LiveState.reload();
    }

    @After
    public void putBack() {
        Provider.app = before;
        LiveState.reload();
    }

    interface Lookup {
        Channel of(String id) throws IOException;
    }

    /** A service asked one channel at a time (as Kick, Rumble and Vaughn are), its answers from {@code lookup}. */
    private static final class OneByOne extends Provider {
        final Service service;
        final Lookup lookup;

        OneByOne(Service service, Lookup lookup) {
            this.service = service;
            this.lookup = lookup;
        }

        @Override
        Service service() {
            return service;
        }

        @Override
        List<Channel> liveNow() {
            return new ArrayList<>();
        }

        @Override
        Channel channel(String id) throws IOException {
            return lookup.of(id);
        }

        @Override
        List<Video> videos(Channel c) {
            return new ArrayList<>();
        }

        @Override
        List<Channel> search(String q) {
            return new ArrayList<>();
        }
    }

    private static Store.Followed follow(Service s, String id) {
        Store.Followed f = new Store.Followed();
        f.service = s;
        f.id = id;
        f.name = "Name of " + id;
        return f;
    }

    private static List<Store.Followed> follows(Service s, String... ids) {
        List<Store.Followed> out = new ArrayList<>();
        for (String id : ids) out.add(follow(s, id));
        return out;
    }

    private static Channel channel(Service s, String id, boolean live) {
        Channel c = new Channel();
        c.service = s;
        c.id = id;
        c.live = live;
        return c;
    }

    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    private static Set<String> ids(List<Channel> got) {
        Set<String> out = new HashSet<>();
        for (Channel c : got) out.add(c.id);
        return out;
    }

    private static LiveState.Source answering(AtomicInteger asked) {
        return (svc, l) -> {
            if (asked != null) asked.incrementAndGet();
            List<Channel> out = new ArrayList<>();
            for (Store.Followed f : l) out.add(channel(svc, f.id, true));
            return out;
        };
    }

    // ---------------- a service where every request failed ----------------

    /**
     * Kick down (every channel's request fails): the service failed, as Twitch does when its one request fails, rather
     * than answering that none of its channels is live. With some answers, those are its answer.
     */
    @Test(timeout = 15_000)
    public void aServiceWhereEveryRequestFailedHasFailed() throws Exception {
        OneByOne down = new OneByOne(Service.KICK, id -> {
            throw new IOException("down for " + id);
        });
        IOException e = assertThrows(IOException.class, () -> down.refresh(follows(Service.KICK, "a", "b", "c")));
        assertEquals("the first channel's failure", "down for a", e.getMessage());
        assertTrue("nothing to ask: no failure", down.refresh(new ArrayList<>()).isEmpty());

        OneByOne some = new OneByOne(Service.KICK, id -> {
            if (id.equals("b")) throw new IOException("slow");
            return channel(Service.KICK, id, id.equals("a"));
        });
        assertEquals(set("a", "c"), ids(some.refresh(follows(Service.KICK, "a", "b", "c"))));

        // In the shared check: Kick is among the failed services, its live channel stays live, and the next screen asks again.
        List<Store.Followed> all = new ArrayList<>(follows(Service.KICK, "a", "b"));
        all.add(follow(Service.TWITCH, "t"));
        LiveState.check(all, null, 0, 0, null, answering(null), s -> true); // all three live
        LiveState.Result r = LiveState.check(all, null, 0, 0, null,
                (svc, l) -> svc == Service.KICK ? down.refresh(l) : answering(null).refresh(svc, l), s -> true);
        assertTrue(r.failed.contains(Service.KICK));
        assertEquals(set("kick:a", "kick:b"), r.unknown);
        assertTrue("still live: nothing was said about it", LiveState.liveNow().containsKey("kick:a"));
        AtomicInteger asked = new AtomicInteger();
        LiveState.check(all, null, 60_000, 0, null, answering(asked), s -> true);
        assertEquals("the saved check doesn't answer for Kick: every service asked again", 2, asked.get());
    }

    // ---------------- a channel its service no longer has ----------------

    /**
     * A followed channel that was renamed, banned or deleted (the service says it has no such channel) is answered as
     * offline: the check counts as having checked it, so other screens share that check instead of asking again.
     */
    @Test(timeout = 15_000)
    public void aChannelTheServiceNoLongerHasIsCheckedAsOffline() throws Exception {
        OneByOne kick = new OneByOne(Service.KICK, id -> {
            if (id.equals("renamed")) throw new Provider.NotFound("no such channel");
            if (id.equals("banned")) throw new Http.HttpError(404, "");
            if (id.equals("slow")) throw new java.net.SocketTimeoutException("timeout");
            return channel(Service.KICK, id, true);
        });
        List<Channel> got = kick.refresh(follows(Service.KICK, "on", "renamed", "banned", "slow"));
        assertEquals("a timeout says nothing: left out", set("on", "renamed", "banned"), ids(got));
        for (Channel c : got) {
            if (c.id.equals("on")) continue;
            assertFalse(c.live);
            assertEquals("its followed name", "Name of " + c.id, c.name);
            assertEquals(Service.KICK, c.service);
        }
        assertEquals("all of them gone is an answer too", 2, kick.refresh(follows(Service.KICK, "renamed", "banned")).size());

        List<Store.Followed> all = follows(Service.KICK, "on", "renamed", "banned");
        LiveState.check(all, null, 0, 0, null, (svc, l) -> kick.refresh(l), s -> true);
        AtomicInteger asked = new AtomicInteger();
        LiveState.Result shared = LiveState.check(all, null, 60_000, 0, null, answering(asked), s -> true);
        assertEquals("the next screen uses that check", 0, asked.get());
        assertEquals(set("kick:on"), shared.channels.keySet());
        assertTrue(LiveState.read().covers(set("kick:on", "kick:renamed", "kick:banned")));
    }

    /** Odysee answers about all its channels in one request: one it leaves out of that answer has no claim any more. */
    @Test(timeout = 15_000)
    public void aChannelOdyseeLeavesOutIsOffline() throws Exception {
        OdyseeProvider p = new OdyseeProvider();
        p.web = new OdyseeProvider.Web() {
            @Override
            public JSONObject post(String url, JSONObject body) {
                try {
                    JSONObject demo = new JSONObject("{\"claim_id\":\"abc\",\"name\":\"@demo\",\"value_type\":\"channel\",\"canonical_url\":\"lbry://@demo#a\",\"value\":{\"title\":\"Demo\"}}");
                    return new JSONObject().put("result", new JSONObject().put("items", new JSONArray().put(demo)));
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }

            @Override
            public Object get(String url) {
                return new JSONObject(Collections.singletonMap("data", new JSONArray()));
            }
        };
        List<Channel> got = p.refresh(follows(Service.ODYSEE, "abc", "deleted"));
        assertEquals(set("abc", "deleted"), ids(got));
        for (Channel c : got) {
            assertFalse(c.live);
            assertEquals(c.id.equals("abc") ? "Demo" : "Name of deleted", c.name);
        }
    }

    // ---------------- screens waiting for a check ----------------

    /**
     * Two screens wait for a running check that doesn't answer for all their channels (Kick failed in it): the first
     * to ask again is a check of its own that the other shares, not two checks of every service at once.
     */
    @Test(timeout = 15_000)
    public void waitersThatHaveToAskAgainShareOneCheck() throws Exception {
        List<Store.Followed> all = new ArrayList<>(follows(Service.KICK, "talk"));
        all.add(follow(Service.TWITCH, "radio"));
        CountDownLatch started = new CountDownLatch(2), answer = new CountDownLatch(1);
        Thread running = new Thread(() -> LiveState.check(all, null, 0, 0, null, (svc, l) -> {
            started.countDown();
            answer.await();
            if (svc == Service.KICK) throw new IOException("down");
            return answering(null).refresh(svc, l);
        }, s -> true));
        running.start();
        assertTrue(started.await(5, TimeUnit.SECONDS));
        AtomicInteger asked = new AtomicInteger();
        LiveState.Source slow = (svc, l) -> {
            asked.incrementAndGet();
            Thread.sleep(300); // long enough for the other waiter to find this check on its way
            return answering(null).refresh(svc, l);
        };
        LiveState.Result[] got = new LiveState.Result[2];
        List<Thread> waiters = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            int k = i;
            Thread t = new Thread(() -> got[k] = LiveState.check(all, null, 0, 0, null, slow, s -> true));
            t.start();
            waiters.add(t);
        }
        Thread.sleep(300); // both waiting for the running check
        assertEquals(0, asked.get());
        answer.countDown();
        running.join();
        for (Thread t : waiters) t.join(10_000);
        assertEquals("each service asked once, by one check", 2, asked.get());
        for (LiveState.Result r : got) {
            assertTrue(r.answered);
            assertTrue(r.channels.get("kick:talk").live);
            assertNull(r.pending);
        }
    }

    /**
     * A screen with 500 ms to wait, behind a check that takes longer and with no saved answer: back within its time,
     * with nothing asked of its own (not another 500 ms of asking), and told the running check is still on its way.
     */
    @Test(timeout = 15_000)
    public void aWaitThatRunsOutKeepsToItsTime() throws Exception {
        List<Store.Followed> all = follows(Service.KICK, "talk");
        CountDownLatch started = new CountDownLatch(1), answer = new CountDownLatch(1);
        Thread running = new Thread(() -> LiveState.check(all, null, 0, 0, null, (svc, l) -> {
            started.countDown();
            answer.await();
            return answering(null).refresh(svc, l);
        }, s -> true));
        running.start();
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            AtomicInteger asked = new AtomicInteger();
            LiveState.Source slow = (svc, l) -> {
                asked.incrementAndGet();
                Thread.sleep(2000);
                return answering(null).refresh(svc, l);
            };
            long t0 = System.nanoTime();
            LiveState.Result r = LiveState.check(all, null, 60_000, 500, null, slow, s -> true);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assertTrue("took " + ms + " ms", ms >= 450 && ms < 900);
            assertEquals("nothing asked of its own", 0, asked.get());
            assertFalse("nothing to go by", r.answered);
            assertEquals(set("kick:talk"), r.unknown);
            assertNotNull("said to be still on its way", r.pending);
            assertFalse(r.pending.isDone());
            answer.countDown();
            r.pending.get(5, TimeUnit.SECONDS); // told when it ends
            running.join();
            LiveState.Result after = LiveState.check(all, null, 60_000, 500, null, slow, s -> true);
            assertEquals("then its answer is there to share", 0, asked.get());
            assertTrue(after.channels.get("kick:talk").live);
            assertNull(after.pending);
        } finally {
            answer.countDown();
        }
    }

    /**
     * A screen that wants a check no older than a moment, out of time behind a running one: the saved answer it gets
     * is older than that, so it's marked as still to come (multi-view's picker keeps saying it's checking).
     */
    @Test(timeout = 15_000)
    public void anOlderAnswerAfterAWaitIsMarkedAsSuch() throws Exception {
        List<Store.Followed> all = follows(Service.KICK, "talk");
        LiveState.check(all, null, 0, 0, null, answering(null), s -> true); // an earlier answer, saved
        Thread.sleep(150);
        CountDownLatch started = new CountDownLatch(1), answer = new CountDownLatch(1);
        Thread running = new Thread(() -> LiveState.check(all, null, 0, 0, null, (svc, l) -> {
            started.countDown();
            answer.await();
            return answering(null).refresh(svc, l);
        }, s -> true));
        running.start();
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            LiveState.Result r = LiveState.check(all, null, 100, 300, null, answering(null), s -> true);
            assertTrue(r.answered);
            assertTrue("the earlier answer", r.channels.get("kick:talk").live);
            assertTrue("older than the 100 ms asked for", System.currentTimeMillis() - r.at >= 100);
            assertNotNull(r.pending);
            assertFalse(r.pending.isDone());
            answer.countDown();
            r.pending.get(5, TimeUnit.SECONDS);
        } finally {
            answer.countDown();
            running.join();
        }
    }

    /** Multi-view's picker keeps "Checking who's live…" up after such an answer, and takes the running check's when it ends. */
    @Test
    public void thePickerWaitsForTheRunningCheck() throws Exception {
        String picker = Sources.method(Sources.main("MultiView"), "    private static Sheet openStreamPicker(");
        ScreensTest.inOrder(picker, "if (loading[0]) {", "LiveState.Result r = checkFollowedLive(store);", "loading[0] = r.pending != null;",
                "if (r.pending == null || r.answered) followedRef[0] = fresh;", "r.pending.thenRun(", "pickerPool.execute(load[0])");
        assertTrue(Sources.method(Sources.main("MultiView"), "    static LiveState.Result checkFollowedLive(Store store)")
                .contains("LiveState.check(store.allFollowed(), null, LiveState.freshMs(), 6000, null)"));
    }

    // ---------------- the services' questions start at once ----------------

    /**
     * Every shared fetch thread busy (multi-view's picker loads 16 channels' past streams at once): a check of who's
     * live with 2 seconds still gets every service's answer, instead of its questions waiting in line until it gave up.
     */
    @Test(timeout = 20_000)
    public void aCheckDoesNotWaitBehindOtherFetches() throws Exception {
        CountDownLatch release = new CountDownLatch(1), busy = new CountDownLatch(6);
        try {
            for (int i = 0; i < 16; i++) Workers.run(() -> {
                busy.countDown();
                try {
                    release.await();
                } catch (InterruptedException ignored) {
                }
            });
            assertTrue(busy.await(5, TimeUnit.SECONDS));
            List<Store.Followed> all = new ArrayList<>(follows(Service.KICK, "talk"));
            all.add(follow(Service.TWITCH, "radio"));
            all.add(follow(Service.RUMBLE, "c/demo"));
            Map<Service, List<Store.Followed>> by = LiveState.byService(all, null, s -> true);
            LiveState.Result r = LiveState.ask(by, answering(null), 2000, null);
            assertTrue("failed: " + r.failed, r.failed.isEmpty());
            assertEquals(3, r.channels.size());
        } finally {
            release.countDown();
        }
    }
}

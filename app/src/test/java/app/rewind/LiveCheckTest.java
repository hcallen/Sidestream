package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

/** The one check of who's live that home, the pop-ups, Search, multi-view and "stream ended" share. */
public class LiveCheckTest {
    private static Store.Followed follow(Service s, String id) {
        Store.Followed f = new Store.Followed();
        f.service = s;
        f.id = id;
        f.name = id;
        return f;
    }

    private static Channel channel(Service s, String id, boolean live) {
        Channel c = new Channel();
        c.service = s;
        c.id = id;
        c.live = live;
        return c;
    }

    private static Map<Service, List<Store.Followed>> twoServices() {
        return LiveState.byService(Arrays.asList(follow(Service.KICK, "A"), follow(Service.KICK, "b"), follow(Service.TWITCH, "t")), null, s -> true);
    }

    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    /** Kick answers (A live, b offline), Twitch fails: Twitch's channel keeps what it showed, Kick's are as answered. */
    @Test(timeout = 15_000)
    public void aFailedServiceKeepsWhatItShowedBefore() {
        Channel a = channel(Service.KICK, "A", true), b = channel(Service.KICK, "b", false);
        LiveState.Result r = LiveState.ask(twoServices(), (s, l) -> {
            if (s == Service.TWITCH) throw new IOException("down");
            return Arrays.asList(a, b);
        }, 0, null);
        assertFalse(r.interrupted);
        assertTrue(r.answered);
        assertEquals(EnumSet.of(Service.TWITCH), r.failed);
        assertEquals(set("kick:a", "kick:b"), r.channels.keySet());
        assertEquals(set("twitch:t"), r.unknown);
        assertEquals(1, r.live().size());
        assertSame(a, r.live().get(0));

        // Home: Twitch's channel was live and b was live before; b answered offline, Twitch didn't answer.
        Channel wasT = channel(Service.TWITCH, "t", true), wasB = channel(Service.KICK, "b", true);
        Map<String, Channel> before = new HashMap<>();
        before.put("twitch:t", wasT);
        before.put("kick:b", wasB);
        before.put("rumble:gone", channel(Service.RUMBLE, "gone", true)); // no longer asked about
        Map<String, Channel> shown = r.over(before);
        assertEquals(set("kick:a", "kick:b", "twitch:t"), shown.keySet());
        assertSame(wasT, shown.get("twitch:t"));
        assertSame(b, shown.get("kick:b"));

        // The pop-ups: the failed service's channel is still counted live, so it isn't announced again later.
        assertEquals(set("kick:a", "twitch:t"), r.liveKeys(set("twitch:t", "kick:b")));
        assertEquals(set("kick:a"), r.liveKeys(null));
    }

    /** A service that leaves a channel out (it couldn't check that one) says nothing about it. */
    @Test(timeout = 15_000)
    public void aChannelLeftOutIsUnknownNotOffline() {
        LiveState.Result r = LiveState.ask(twoServices(), (s, l) ->
                s == Service.KICK ? Collections.singletonList(channel(Service.KICK, "A", false)) : Collections.singletonList(channel(Service.TWITCH, "t", true)), 0, null);
        assertTrue(r.failed.isEmpty());
        assertEquals(set("kick:b"), r.unknown);
        assertEquals(set("twitch:t", "kick:b"), r.liveKeys(set("kick:b", "kick:a")));
    }

    /** Every service failing is not an answer (nothing to stamp or save); having nobody to ask is. */
    @Test(timeout = 15_000)
    public void nothingAnsweredIsNotACheck() {
        LiveState.Result r = LiveState.ask(twoServices(), (s, l) -> {
            throw new IOException("offline");
        }, 0, null);
        assertFalse(r.answered);
        assertEquals(EnumSet.of(Service.KICK, Service.TWITCH), r.failed);
        assertEquals(set("kick:a", "kick:b", "twitch:t"), r.unknown);
        assertTrue(LiveState.ask(new HashMap<>(), (s, l) -> null, 0, null).answered);
    }

    /** Without a network some services come back with no channels instead of failing: no answer either, so no "checked just now". */
    @Test(timeout = 15_000)
    public void comingBackWithNothingIsNotAnAnswer() {
        LiveState.Result r = LiveState.ask(twoServices(), (s, l) -> {
            if (s == Service.TWITCH) throw new IOException("offline");
            return Collections.emptyList();
        }, 0, null);
        assertFalse(r.answered);
        assertEquals(set("kick:a", "kick:b", "twitch:t"), r.unknown);
    }

    /** Home then says it couldn't reach them, not that nobody is live. */
    @Test
    public void homeSaysWhenNothingAnswered() throws Exception {
        String home = Sources.main("MainActivity");
        assertTrue(home.contains("unreached = !r.answered;"));
        assertTrue(home.contains("Ui.setText(liveStatus, !checking && unreached ? Ui.couldntReach(null)"));
    }

    /** Each service is reported as it answers: its channels and a time, or null and -1 when it failed. */
    @Test(timeout = 15_000)
    public void eachServiceIsReported() {
        List<String> told = Collections.synchronizedList(new ArrayList<>());
        LiveState.ask(twoServices(), (s, l) -> {
            if (s == Service.TWITCH) throw new IOException("down");
            return Collections.singletonList(channel(Service.KICK, "A", true));
        }, 0, (s, got, ms) -> told.add(s + " " + (got == null ? "failed" : got.size()) + " " + (ms >= 0)));
        Collections.sort(told);
        assertEquals(Arrays.asList("KICK 1 true", "TWITCH failed false"), told);
    }

    /** With a time limit, a service that takes too long counts as failed and the others are still used. */
    @Test(timeout = 15_000)
    public void aSlowServiceDoesNotHoldTheAnswer() throws Exception {
        CountDownLatch never = new CountDownLatch(1), cancelled = new CountDownLatch(1);
        long t0 = System.nanoTime();
        LiveState.Result r = LiveState.ask(twoServices(), (s, l) -> {
            if (s == Service.TWITCH) {
                try {
                    never.await();
                } catch (InterruptedException e) {
                    cancelled.countDown();
                    throw e;
                }
            }
            return Collections.singletonList(channel(Service.KICK, "A", true));
        }, 300, null);
        assertTrue(System.nanoTime() - t0 < TimeUnit.SECONDS.toNanos(5));
        assertEquals(EnumSet.of(Service.TWITCH), r.failed);
        assertEquals(1, r.live().size());
        assertTrue("the slow request is cancelled, not left running", cancelled.await(5, TimeUnit.SECONDS));
    }

    /** The screen closed (its thread was interrupted): the check stops waiting and cancels its requests. */
    @Test(timeout = 15_000) // a version that swallows the interruption waits forever: fails instead
    public void stopsWhenInterrupted() throws Exception {
        CountDownLatch never = new CountDownLatch(1), started = new CountDownLatch(2), cancelled = new CountDownLatch(2);
        Thread waiting = Thread.currentThread();
        Thread closer = new Thread(() -> {
            try {
                if (started.await(5, TimeUnit.SECONDS)) waiting.interrupt();
            } catch (InterruptedException ignored) {
            }
        });
        closer.start();
        try {
            LiveState.Result r = LiveState.ask(twoServices(), (s, l) -> {
                started.countDown();
                try {
                    never.await();
                } catch (InterruptedException e) {
                    cancelled.countDown();
                    throw e;
                }
                return null;
            }, 0, null);
            assertTrue(r.interrupted);
            assertFalse(r.answered);
            assertTrue("still interrupted, for whoever called", Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        assertTrue(cancelled.await(5, TimeUnit.SECONDS));
    }

    /** Only services that can be asked now, and only the chosen one when one is chosen. */
    @Test
    public void groupsByUsableService() {
        List<Store.Followed> all = Arrays.asList(follow(Service.KICK, "a"), follow(Service.TWITCH, "t"), follow(Service.RUMBLE, "c/r"), follow(Service.KICK, "b"));
        Map<Service, List<Store.Followed>> by = LiveState.byService(all, null, s -> s != Service.TWITCH);
        assertEquals(EnumSet.of(Service.KICK, Service.RUMBLE), by.keySet());
        assertEquals(2, by.get(Service.KICK).size());
        assertEquals("b", by.get(Service.KICK).get(1).id);
        assertEquals(EnumSet.of(Service.RUMBLE), LiveState.byService(all, Service.RUMBLE, s -> true).keySet());
        assertTrue(LiveState.byService(all, Service.TWITCH, s -> s != Service.TWITCH).isEmpty());
    }

    /**
     * Saving a check: a channel no longer asked about (unfollowed while live) is dropped, one asked about but not
     * answered keeps its state, one answered offline goes, one answered live comes in.
     */
    @Test
    public void savedMapForgetsUnfollowedChannels() {
        Map<String, Channel> live = new HashMap<>();
        live.put("kick:unfollowed", channel(Service.KICK, "unfollowed", true));
        live.put("kick:ended", channel(Service.KICK, "ended", true));
        live.put("twitch:noanswer", channel(Service.TWITCH, "noanswer", true));
        Map<String, Channel> checked = new HashMap<>();
        checked.put("kick:ended", channel(Service.KICK, "ended", false));
        checked.put("kick:new", channel(Service.KICK, "new", true));
        LiveState.merge(live, checked, set("kick:ended", "kick:new", "twitch:noanswer"), null);
        assertEquals(set("kick:new", "twitch:noanswer"), live.keySet());
    }

    /** A check of one service (Search's filter) leaves the other services' saved channels alone. */
    @Test
    public void oneServiceCheckLeavesTheOthers() {
        Map<String, Channel> live = new HashMap<>();
        live.put("kick:unfollowed", channel(Service.KICK, "unfollowed", true));
        live.put("twitch:other", channel(Service.TWITCH, "other", true));
        Map<String, Channel> checked = new HashMap<>();
        checked.put("kick:new", channel(Service.KICK, "new", true));
        LiveState.merge(live, checked, set("kick:new"), Service.KICK);
        assertEquals(set("kick:new", "twitch:other"), live.keySet());
    }

    /** Home adopting another screen's check: only the channels it asks for change. */
    @Test
    public void adoptsOnlyWantedChannels() {
        Channel offlineCard = channel(Service.KICK, "quiet", false), hidden = channel(Service.TWITCH, "off", true);
        Map<String, Channel> shown = new HashMap<>();
        shown.put("kick:quiet", offlineCard);
        shown.put("kick:ended", channel(Service.KICK, "ended", true));
        shown.put("twitch:off", hidden); // its service was turned off: not asked for
        Map<String, Channel> now = new HashMap<>();
        Channel started = channel(Service.KICK, "started", true);
        now.put("kick:started", started);
        now.put("twitch:other", channel(Service.TWITCH, "other", true)); // live, but not one of home's
        Map<String, Channel> m = LiveState.adopt(shown, now, set("kick:quiet", "kick:ended", "kick:started"));
        assertEquals(set("kick:quiet", "kick:started", "twitch:off"), m.keySet());
        assertSame(started, m.get("kick:started"));
        assertSame(offlineCard, m.get("kick:quiet"));
        assertNull(m.get("kick:ended"));
        assertEquals(set("kick:started"), LiveState.adopt(null, now, set("kick:started", "kick:x")).keySet());
    }

    /**
     * Home opening after a saved check too old to show at once (nothing shown yet): a channel the first check couldn't
     * answer about (its page didn't load) shows what the saved check said, live, rather than offline. Seen on a Fire
     * TV: a 24/7 stream live at the last check was shown offline after the TV woke, and live again on Refresh.
     * A channel the check did answer about shows the answer, even when the saved check said otherwise.
     */
    @Test
    public void openingShowsTheSavedAnswerForAChannelTheCheckMissed() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        LiveState.reload();
        try {
            List<Store.Followed> follows = Arrays.asList(follow(Service.YOUTUBE, "station"), follow(Service.YOUTUBE, "radio"),
                    follow(Service.YOUTUBE, "talk"));
            // The last check before the TV slept: all three live.
            LiveState.check(follows, null, 0, 0, null, (svc, l) -> {
                List<Channel> out = new ArrayList<>();
                for (Store.Followed f : l) out.add(channel(svc, f.id, true));
                return out;
            }, s -> true);
            // After waking: "station" couldn't be read (left out), "radio" is still live, "talk" has ended.
            Channel radio = channel(Service.YOUTUBE, "radio", true), talk = channel(Service.YOUTUBE, "talk", false);
            LiveState.Result r = LiveState.check(follows, null, 0, 0, null, (svc, l) -> Arrays.asList(radio, talk), s -> true);
            assertEquals(set("youtube:station"), r.unknown);
            Map<String, Channel> shown = r.over(null);
            assertEquals(set("youtube:station", "youtube:radio", "youtube:talk"), shown.keySet());
            assertTrue("missed by this check, live at the saved one", shown.get("youtube:station").live);
            assertSame(radio, shown.get("youtube:radio"));
            assertFalse("answered offline now", shown.get("youtube:talk").live);
        } finally {
            Provider.app = before;
            LiveState.reload();
        }
    }

    /**
     * A channel YouTube left out this time (its turn hadn't come, or its page didn't load) keeps the last check's
     * answer, so the saved check still answers for it: the pop-ups, Search and multi-view use it instead of asking
     * every service again. A service that failed outright, or a channel no check has answered yet, is asked again.
     */
    @Test
    public void aChannelLeftOutByAServiceThatAnsweredStillCountsAsChecked() throws Exception {
        assertEquals(set("a", "b", "c"), LiveState.answeredAfter(set("a", "b", "c"), set("c"), set(), set("a", "b", "c")));
        assertEquals("failed service", set("a", "b"), LiveState.answeredAfter(set("a", "b", "c"), set("c"), set("c"), set("a", "b", "c")));
        assertEquals("never answered", set("a", "b"), LiveState.answeredAfter(set("a", "b", "c"), set("c"), set(), set("a", "b")));
        assertEquals("unfollowed since", set("a"), LiveState.answeredAfter(set("a"), set(), set(), set("a", "b")));

        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        LiveState.reload();
        try {
            List<Store.Followed> follows = Arrays.asList(follow(Service.YOUTUBE, "station"), follow(Service.YOUTUBE, "radio"),
                    follow(Service.KICK, "talk"));
            AtomicInteger asked = new AtomicInteger(); // the services are asked at the same time
            LiveState.Source all = (svc, l) -> {
                asked.incrementAndGet();
                List<Channel> out = new ArrayList<>();
                for (Store.Followed f : l) out.add(channel(svc, f.id, true));
                return out;
            };
            LiveState.check(follows, null, 0, 0, null, all, s -> true); // home: every channel answered
            // home's next check: YouTube answers, but leaves "station" out this time
            LiveState.check(follows, null, 0, 0, null, (svc, l) -> svc == Service.YOUTUBE
                    ? Arrays.asList(channel(svc, "radio", true)) : all.refresh(svc, l), s -> true);
            asked.set(0);
            LiveState.Result shared = LiveState.check(follows, null, 60_000, 0, null, all, s -> true); // a pop-up's check
            assertEquals("used home's check", 0, asked.get());
            assertTrue("station keeps its last answer", shared.channels.get("youtube:station").live);
            // a service that fails: the next screen asks again
            LiveState.check(follows, null, 0, 0, null, (svc, l) -> {
                if (svc == Service.KICK) throw new java.io.IOException("down");
                return all.refresh(svc, l);
            }, s -> true);
            asked.set(0);
            LiveState.check(follows, null, 60_000, 0, null, all, s -> true);
            assertEquals("asked every service again", 2, asked.get());
        } finally {
            Provider.app = before;
            LiveState.reload();
        }
    }

    /**
     * Home's first check after opening: once the loading screen gives up waiting (a slow service), the services that
     * answer fill home's map in as they come, so by the end it isn't empty any more. What decides "nothing was shown
     * before" is home's map when the check began, not that map, or the saved check would never be used.
     */
    @Test
    public void homeUsesTheSavedCheckWhenNothingWasShownBeforeTheCheck() throws Exception {
        String load = Sources.method(Sources.main("MainActivity"), "private void loadFollowing() {");
        java.util.regex.Matcher over = java.util.regex.Pattern.compile("r\\.over\\(([^;]*)\\);").matcher(load);
        assertTrue("home shows the check over what it showed", over.find());
        assertFalse("not the map the services answering meanwhile fill in", over.group(1).trim().equals("fresh"));
        assertTrue(Sources.method(Sources.main("MainActivity"), "private void serviceAnswered(").contains("fresh = m;")); // what makes it so
    }

    /**
     * A saved check is used again only for channels it got an answer about. Kick didn't answer it: a screen that
     * wants a Kick channel asks again instead of taking it as offline; one that wants only Twitch uses it.
     */
    @Test
    public void aSavedCheckAnswersOnlyForWhatItAsked() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        LiveState.reload();
        try {
            Map<Service, Integer> asked = new java.util.EnumMap<>(Service.class);
            LiveState.Source source = (svc, l) -> {
                asked.merge(svc, 1, Integer::sum);
                if (svc == Service.KICK) return null; // didn't answer
                List<Channel> out = new ArrayList<>();
                for (Store.Followed f : l) out.add(channel(svc, f.id, true));
                return out;
            };
            List<Store.Followed> both = Arrays.asList(follow(Service.TWITCH, "t1"), follow(Service.KICK, "k1"));
            long hour = 3_600_000L;
            LiveState.check(both, null, hour, 0, null, source, s -> true);
            assertEquals(Integer.valueOf(1), asked.get(Service.TWITCH));
            assertEquals(Integer.valueOf(1), asked.get(Service.KICK));
            // Only Twitch wanted: the saved check answers, nothing is asked.
            LiveState.Result r = LiveState.check(Collections.singletonList(follow(Service.TWITCH, "t1")), null, hour, 0, null, source, s -> true);
            assertEquals(Integer.valueOf(1), asked.get(Service.TWITCH));
            assertEquals(1, r.live().size());
            // Kick wanted too: the saved check knows nothing of it, so both are asked again.
            LiveState.check(both, null, hour, 0, null, source, s -> true);
            assertEquals(Integer.valueOf(2), asked.get(Service.KICK));
            // A channel followed since the check: not in it either.
            LiveState.check(Arrays.asList(follow(Service.TWITCH, "t1"), follow(Service.TWITCH, "t2")), null, hour, 0, null, source, s -> true);
            assertEquals(Integer.valueOf(3), asked.get(Service.TWITCH));
        } finally {
            Provider.app = before;
            LiveState.reload();
        }
    }

    /**
     * One check of who's live at a time (owner, 2026-12-21): asked again while the same one is on its way (Add stream
     * while home or alerts check), it waits for that answer instead of asking every service again; if that one
     * fails, it asks itself.
     */
    @Test(timeout = 15_000)
    public void aCheckAskedWhileTheSameOneRunsSharesItsAnswer() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        LiveState.reload();
        try {
            List<Store.Followed> follows = Arrays.asList(follow(Service.KICK, "talk"), follow(Service.TWITCH, "radio"));
            java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
            CountDownLatch started = new CountDownLatch(2), answer = new CountDownLatch(1);
            LiveState.Source slow = (svc, l) -> {
                asked.incrementAndGet();
                started.countDown();
                answer.await();
                return Collections.singletonList(channel(svc, l.get(0).id, true));
            };
            LiveState.Result[] first = new LiveState.Result[1];
            Thread home = new Thread(() -> first[0] = LiveState.check(follows, null, 0, 0, null, slow, s -> true));
            home.start();
            assertTrue(started.await(5, TimeUnit.SECONDS)); // both services asked once
            LiveState.Result[] second = new LiveState.Result[1];
            Thread picker = new Thread(() -> second[0] = LiveState.check(follows, null, 60_000, 6000, null, slow, s -> true));
            picker.start();
            Thread.sleep(300);
            answer.countDown();
            home.join();
            picker.join();
            assertEquals("every service asked once in all", 2, asked.get());
            assertTrue(second[0].answered);
            assertEquals(set("kick:talk", "twitch:radio"), second[0].channels.keySet());
            assertTrue(second[0].channels.get("kick:talk").live);

            // The first one fails: the one waiting asks itself rather than going without.
            CountDownLatch failing = new CountDownLatch(1), go = new CountDownLatch(1);
            asked.set(0);
            Thread.sleep(5); // the answer saved above is older than this check's start: in the same millisecond it would count as found by it
            Thread broken = new Thread(() -> LiveState.check(follows, null, 0, 0, null, (svc, l) -> {
                failing.countDown();
                go.await();
                throw new IOException("down");
            }, s -> true));
            broken.start();
            assertTrue(failing.await(5, TimeUnit.SECONDS));
            LiveState.Result[] after = new LiveState.Result[1];
            Thread waits = new Thread(() -> after[0] = LiveState.check(follows, null, 0, 6000, null, (svc, l) -> {
                asked.incrementAndGet();
                return Collections.singletonList(channel(svc, l.get(0).id, false));
            }, s -> true));
            waits.start();
            Thread.sleep(300);
            assertEquals("still waiting for the one on its way", 0, asked.get());
            go.countDown();
            broken.join();
            waits.join();
            assertEquals(2, asked.get());
            assertFalse(after[0].channels.get("twitch:radio").live);
        } finally {
            Provider.app = before;
            LiveState.reload();
        }
    }

    /**
     * Review, 2026-12-21: one asking about some of the channels a running check asks about (home also checks recently
     * watched channels) shares it; a single service's check never waits; a wait that runs out uses the saved answer
     * instead of asking all over again; one showing each service as it answers (home) asks for itself.
     */
    @Test(timeout = 15_000)
    public void sharingCoversFewerChannelsAndNeverDoublesTheWait() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        LiveState.reload();
        try {
            List<Store.Followed> home = Arrays.asList(follow(Service.KICK, "talk"), follow(Service.TWITCH, "radio"), follow(Service.KICK, "recent"));
            List<Store.Followed> followed = Arrays.asList(follow(Service.KICK, "talk"), follow(Service.TWITCH, "radio"));
            LiveState.Source quick = (svc, l) -> {
                List<Channel> out = new ArrayList<>();
                for (Store.Followed f : l) out.add(channel(svc, f.id, true));
                return out;
            };
            LiveState.check(home, null, 0, 0, null, quick, s -> true); // an earlier answer, saved
            java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
            CountDownLatch started = new CountDownLatch(2), answer = new CountDownLatch(1);
            Thread running = new Thread(() -> LiveState.check(home, null, 0, 0, null, (svc, l) -> {
                started.countDown();
                answer.await();
                return quick.refresh(svc, l);
            }, s -> true));
            running.start();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            LiveState.Source counted = (svc, l) -> {
                asked.incrementAndGet();
                return quick.refresh(svc, l);
            };
            // A single service: asks at once, no waiting for the running one.
            LiveState.check(followed, Service.KICK, 0, 0, null, counted, s -> true);
            assertEquals(1, asked.get());
            // Fewer channels, with a time limit that runs out: the saved answer, no second asking of every service.
            long t0 = System.nanoTime();
            LiveState.Result r = LiveState.check(followed, null, 0, 300, null, counted, s -> true);
            assertTrue("waited no longer than its limit", (System.nanoTime() - t0) / 1_000_000 < 2_000);
            assertEquals(1, asked.get());
            assertTrue(r.answered);
            assertTrue("says when that answer was saved", r.at > 0);
            assertEquals(2, r.channels.size());
            // Showing each service as it answers: asks itself.
            LiveState.check(followed, null, 0, 0, (svc, got, ms) -> { }, counted, s -> true);
            assertEquals(3, asked.get());
            answer.countDown();
            running.join();
        } finally {
            Provider.app = before;
            LiveState.reload();
        }
    }

    /** Read again, the channels not found any more are the saved ones too, not those of before. */
    @Test public void reloadingForgetsWhoWasNotFound() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        LiveState.reload();
        try {
            LiveState.check(Arrays.asList(follow(Service.KICK, "renamed")), null, 0, 0, null, (svc, l) -> {
                Channel c = channel(svc, "renamed", false);
                c.gone = true;
                return Arrays.asList(c);
            }, s -> true);
            assertEquals(set("kick:renamed"), LiveState.gone());
            LiveState.reload();
            assertEquals("still saved", set("kick:renamed"), LiveState.gone());
            Provider.app = new FakePrefs.App();
            LiveState.reload();
            assertEquals(set(), LiveState.gone());
        } finally {
            Provider.app = before;
            LiveState.reload();
        }
    }

    /** How far a check is: each channel a service looks at counts, and a service's answer counts all of its channels (owner, 2026-12-22). */
    @Test public void theCheckCountsItsChannels() {
        List<String> said = new ArrayList<>();
        long[] now = {0};
        LiveState.Count c = new LiveState.Count(twoServices(), (done, total) -> said.add(done + "/" + total), () -> now[0] += 1000);
        assertEquals("said at once, so the line is there from the start", Arrays.asList("0/3"), said);
        c.looked(Service.KICK);
        assertEquals(Arrays.asList("0/3", "1/3"), said);
        c.looked(Service.KICK);
        c.looked(Service.KICK);
        assertEquals("a service's last channel counts only with its answer, however often it looks", Arrays.asList("0/3", "1/3"), said);
        c.answered(Service.KICK);
        assertEquals(Arrays.asList("0/3", "1/3", "2/3"), said);
        c.looked(Service.TWITCH);
        assertEquals("one channel: only its answer counts it", 3, said.size());
        c.answered(Service.TWITCH);
        assertEquals(Arrays.asList("0/3", "1/3", "2/3", "3/3"), said);
        c.over();
        assertEquals("over: nothing is counted any more", "0/0", said.get(said.size() - 1));
        c.answered(Service.KICK);
        c.looked(Service.TWITCH);
        assertEquals("a service answering after the check was given up on says nothing", 5, said.size());
    }

    /** The count isn't said more than twice a second, except its end. */
    @Test public void theCountIsNotSaidForEveryChannel() {
        List<String> said = new ArrayList<>();
        List<Store.Followed> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) many.add(follow(Service.YOUTUBE, "c" + i));
        long[] now = {10_000};
        LiveState.Count c = new LiveState.Count(LiveState.byService(many, null, s -> true), (done, total) -> said.add(done + "/" + total), () -> now[0] += 100);
        for (int i = 0; i < 39; i++) c.looked(Service.YOUTUBE);
        assertTrue("40 channels in 4 seconds: some 8 lines, not 40 (" + said.size() + ")", said.size() >= 5 && said.size() <= 10);
        c.answered(Service.YOUTUBE);
        assertEquals("40/40", said.get(said.size() - 1));
    }

    /** A service that asks about its channels one by one (through Workers.atOnce) is counted as each is done; the asking itself is told. */
    @Test(timeout = 15_000)
    public void askingSaysHowFarItIs() throws Exception {
        List<int[]> said = Collections.synchronizedList(new ArrayList<>());
        List<Store.Followed> list = new ArrayList<>();
        for (int i = 0; i < 6; i++) list.add(follow(Service.YOUTUBE, "y" + i));
        list.add(follow(Service.TWITCH, "t"));
        LiveState.Result r = LiveState.ask(LiveState.byService(list, null, s -> true), (s, l) -> {
            List<java.util.concurrent.Callable<Channel>> each = new ArrayList<>();
            for (Store.Followed f : l) each.add(() -> channel(s, f.id, false));
            return s == Service.YOUTUBE ? Workers.atOnce(2, each) : Arrays.asList(channel(s, "t", true));
        }, 0, null, (done, total) -> said.add(new int[]{done, total}));
        assertTrue(r.answered);
        assertEquals(7, r.channels.size());
        assertEquals("begins at none of them", 0, said.get(0)[0]);
        assertEquals(7, said.get(0)[1]);
        assertEquals("and is over at the end", 0, said.get(said.size() - 1)[1]);
        assertEquals("all of them, just before", 7, said.get(said.size() - 2)[0]);
        for (int i = 1; i < said.size() - 1; i++) assertTrue("never back", said.get(i)[0] >= said.get(i - 1)[0]);
        assertEquals("without anyone to tell, nothing is counted", 7, LiveState.ask(LiveState.byService(list, null, s -> true),
                (s, l) -> { List<Channel> out = new ArrayList<>(); for (Store.Followed f : l) out.add(channel(s, f.id, false)); return out; }, 0, null).channels.size());
        // Only a check of every service says it (a single service's is a search's own), and only when it really asks.
        String state = Sources.main("LiveState");
        assertTrue(state.contains("Provider::usable, only == null ? LiveState::onPills : null);"));
        assertTrue(Sources.method(state, "private static Result askAndSave(").contains("ask(by, source, withinMs, each, progress == null ? null : progress.get());"));
    }

    /** Workers.atOnce tells its caller's counter as each task ends, failed ones too, and only while asked to. */
    @Test(timeout = 15_000)
    public void theRunnerCountsEachTaskForItsCaller() throws Exception {
        java.util.concurrent.atomic.AtomicInteger steps = new java.util.concurrent.atomic.AtomicInteger();
        List<java.util.concurrent.Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            int n = i;
            tasks.add(() -> {
                if (n == 2) throw new IOException("no answer");
                return "ok" + n;
            });
        }
        List<String> got = Workers.counting(steps::incrementAndGet, () -> Workers.atOnce(2, tasks));
        assertEquals(5, steps.get());
        assertEquals("ok4", got.get(4));
        assertNull("the one that failed", got.get(2));
        Workers.atOnce(2, tasks);
        assertEquals("not counted once the counting is over", 5, steps.get());
        try {
            Workers.counting(steps::incrementAndGet, () -> { throw new IOException("failed"); });
        } catch (IOException expected) {
            // its counter is put away all the same
        }
        Workers.atOnce(2, tasks);
        assertEquals(5, steps.get());
    }
}

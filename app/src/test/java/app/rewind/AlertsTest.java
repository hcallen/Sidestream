package app.rewind;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

/** "X is live" pops up only for a channel that went live while Sidestream was watching for it. */
public class AlertsTest {
    private static final long EVERY = 5 * 60_000L;

    private static Set<String> set(String... k) {
        return new HashSet<>(Arrays.asList(k));
    }

    private static Channel channel(String id, boolean live) {
        Channel c = new Channel();
        c.service = Service.YOUTUBE; // doesn't say when a stream began, so only this rule can tell
        c.id = id;
        c.live = live;
        return c;
    }

    /** A check that heard from {@code got} and nothing about {@code unknown}. */
    private static LiveState.Result result(Set<String> unknown, Channel... got) {
        LiveState.Result r = new LiveState.Result();
        for (Channel c : got) r.channels.put(LiveState.key(c), c);
        r.unknown.addAll(unknown);
        return r;
    }

    private static final String A = LiveState.key(channel("a", true)), B = LiveState.key(channel("b", true));

    @Test
    public void goingLiveBetweenTwoChecksIsNews() {
        Alerts.Seen first = Alerts.Seen.after(null, set(A, B), result(set(), channel("a", false), channel("b", true)), 1000);
        assertTrue(first.wentLive(A, 1000 + EVERY, EVERY));
        assertFalse("already live then", first.wentLive(B, 1000 + EVERY, EVERY));
    }

    /** Followed, imported or restored since the last check: it may have been live for hours. */
    @Test
    public void aChannelFollowedSinceIsNotNews() {
        Alerts.Seen first = Alerts.Seen.after(null, set(A), result(set(), channel("a", false)), 1000);
        assertFalse(first.wentLive(B, 1000 + EVERY, EVERY));
    }

    /** Sidestream was away (Home pressed, its process kept): what changed in those hours isn't news. */
    @Test
    public void anOldCheckTellsNothing() {
        Alerts.Seen first = Alerts.Seen.after(null, set(A), result(set(), channel("a", false)), 1000);
        assertFalse(first.wentLive(A, 1000 + 3 * 3_600_000L, EVERY));
        assertTrue("a slow check is still in time", first.wentLive(A, 1000 + EVERY + 60_000, EVERY));
        assertTrue("also with the shortest time between checks", first.wentLive(A, 1000 + 30_000 + 45_000, 30_000));
    }

    /** No answer is neither live nor offline: a channel first heard of now isn't news, one known before stays as it was. */
    @Test
    public void aFailedCheckDoesNotCountAsOffline() {
        Alerts.Seen failed = Alerts.Seen.after(null, set(A), result(set(A)), 1000);
        assertFalse("never answered yet", failed.wentLive(A, 1000 + EVERY, EVERY));

        Alerts.Seen first = Alerts.Seen.after(null, set(A, B), result(set(), channel("a", true), channel("b", false)), 1000);
        Alerts.Seen then = Alerts.Seen.after(first, set(A, B), result(set(A, B)), 1000 + EVERY);
        assertFalse("was live, then no answer", then.wentLive(A, 1000 + 2 * EVERY, EVERY));
        assertTrue("was offline, then no answer", then.wentLive(B, 1000 + 2 * EVERY, EVERY));
    }

    /** Hidden channels stay out of the pop-ups as they do out of the live lists, and showing one again isn't news either. */
    @Test
    public void aHiddenChannelDoesNotPopUp() {
        android.content.Context appBefore = Provider.app;
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        try {
            Store store = FakePrefs.store(app);
            Channel shown = channel("popup-shown", true), hidden = channel("popup-hidden", true);
            Set<String> both = set(LiveState.key(shown), LiveState.key(hidden));
            store.setHidden(hidden, true);
            Alerts.Seen offline = Alerts.Seen.after(null, both,
                    result(set(), channel("popup-shown", false), channel("popup-hidden", false)), 1000);
            long now = 1_800_000_000_000L;
            java.util.Map<String, Long> alertedAt = new java.util.HashMap<>();
            assertEquals(Arrays.asList(shown), offline.news(Arrays.asList(hidden, shown), 1000 + EVERY, now, EVERY, alertedAt));
            Alerts.Seen live = Alerts.Seen.after(offline, both, result(set(), shown, hidden), 1000 + EVERY);
            store.setHidden(hidden, false); // Unhide, while it's still live
            assertTrue(live.news(Arrays.asList(hidden, shown), 1000 + 2 * EVERY, now + EVERY, EVERY, alertedAt).isEmpty());
            assertEquals("the next time it goes live it does", Arrays.asList(hidden),
                    offline.news(Arrays.asList(hidden), 1000 + EVERY, now + EVERY, EVERY, alertedAt));
        } finally {
            Provider.app = appBefore;
            Store.invalidateCaches();
        }
    }

    /** A restore brings other channels and maybe another time between checks: once saved, the pop-ups start over with them. */
    @Test
    public void aRestoreStartsFresh() throws Exception {
        String restore = Sources.method(Sources.main("Backup"), "static int restore(JSONObject o)");
        assertTrue(restore.indexOf("Alerts.startFresh();") > restore.indexOf("commit(ready);"));
        String fresh = Sources.method(Sources.main("Alerts"), "static void startFresh()");
        assertTrue(fresh.contains("seen = null;") && fresh.contains("restart();"));
    }

    /** Before Android 9, an app on top of a TV that's asleep reads 150, which counted as showing: its checks never stopped. */
    @Test
    public void asleepIsNotOnScreen() {
        assertFalse(App.Importance.onScreen(150, 25));
        assertTrue(App.Importance.onScreen(100, 25)); // in front
        assertTrue(App.Importance.onScreen(200, 25)); // visible behind something
        assertFalse(App.Importance.onScreen(400, 25)); // in the background
        assertTrue(App.Importance.onScreen(100, 34));
        assertFalse(App.Importance.onScreen(325, 34)); // asleep, from Android 9 on
    }

    /** Turned off (or started over) while a check runs: that check pops nothing up, and what it found isn't the next one's start. */
    @Test
    public void aCheckRunningWhenAlertsAreTurnedOffSaysNothing() throws Exception {
        String alerts = Sources.main("Alerts");
        assertTrue(Sources.method(alerts, "static void setEnabled(boolean on)").contains("seen = null;"));
        ScreensTest.inOrder(Sources.method(alerts, "private static void check()"), "Seen before = seen;", "LiveState.check(",
                "if (r.interrupted || seen != before) return;", "seen = Seen.after(", "App.MAIN.post(() -> show(c))");
    }

    /**
     * The next check comes when the last one, whichever screen made it, is as old as the time between checks: after
     * one that used Home's, who's live went out of date for minutes and the menus asked again (owner, 2026-12-31).
     */
    @Test
    public void theNextCheckIsDueWhenTheLastAnswerGetsOld() {
        long now = 1_000_000_000L;
        assertEquals("just checked", EVERY, Alerts.nextMs(now, now, EVERY));
        assertEquals("Home checked two minutes ago: in three", 3 * 60_000L, Alerts.nextMs(now - 2 * 60_000, now, EVERY));
        assertEquals("never in a hurry", 10_000, Alerts.nextMs(now - EVERY + 1, now, EVERY));
        assertEquals("nothing came of the last ones: no sooner for that", EVERY, Alerts.nextMs(now - 2 * EVERY, now, EVERY));
        assertEquals("never checked", EVERY, Alerts.nextMs(0, now, EVERY));
        assertEquals("the clock went back", EVERY, Alerts.nextMs(now + 5_000, now, EVERY));
    }

    /** A menu goes by the pop-ups' check only for channels it asked about, in time, and while the pop-ups are on. */
    @Test
    public void menusGoByThePopUpsCheckWhileItKeepsUp() throws Exception {
        android.content.Context before = Provider.app;
        Provider was = Provider.all.put(Service.YOUTUBE, new YouTubeProvider());
        Provider.app = new FakePrefs.App();
        try {
            java.util.List<Store.Followed> mine = Arrays.asList(Store.Followed.of(channel("a", true)), Store.Followed.of(channel("b", true)));
            assertFalse("no check yet", Alerts.keepsFresh(mine));
            long up = android.os.SystemClock.elapsedRealtime();
            Alerts.kept = new Alerts.Kept(set(A, B), up + 60_000, 0);
            assertTrue(Alerts.keepsFresh(mine));
            Alerts.kept = new Alerts.Kept(set(A), up + 60_000, 0);
            assertFalse("one followed since", Alerts.keepsFresh(mine));
            Alerts.kept = new Alerts.Kept(set(A, B), up, 0);
            assertFalse("the next check never came", Alerts.keepsFresh(mine));
            Alerts.kept = new Alerts.Kept(set(A, B), up + 600_000, up + 60_000); // a service didn't answer
            assertTrue("changing channel doesn't ask every time", Alerts.keepsFresh(mine));
            assertFalse("the pop-up's list: not within the minute", Alerts.askAgain());
            Alerts.kept = new Alerts.Kept(set(A, B), up + 600_000, up);
            assertTrue("then it asks, and shows what there is meanwhile", Alerts.askAgain());
            Alerts.kept = new Alerts.Kept(set(A, B), up + 600_000, 0);
            assertFalse("all answered", Alerts.askAgain());
            Alerts.kept = new Alerts.Kept(set(A, B), up + 60_000, 0);
            Provider.app.getSharedPreferences("settings", 0).edit().putBoolean("liveAlerts", false).apply();
            assertFalse("pop-ups off: nothing checks", Alerts.keepsFresh(mine));
        } finally {
            Alerts.kept = null;
            Provider.app = before;
            if (was == null) Provider.all.remove(Service.YOUTUBE);
            else Provider.all.put(Service.YOUTUBE, was);
        }
        String check = Sources.method(Sources.main("Alerts"), "    private static void check() {");
        ScreensTest.inOrder(check, "if (!App.visible()) {", "kept = null;", "return;", "LiveState.check(", "kept = r.answered ? new Kept(asked, up + nextMs() + CHECK_MS, r.failed.isEmpty() ? 0 : up + CHECK_MS) : null;");
    }
}

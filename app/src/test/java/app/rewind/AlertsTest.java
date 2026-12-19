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
}

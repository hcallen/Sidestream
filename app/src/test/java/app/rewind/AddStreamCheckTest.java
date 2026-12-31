package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Adding a stream while watching one checks who's live when it's due, as Home does, and says so with Home's pill
 * (owner, 2026-12-21: the list kept from the last check showed, with nothing saying it was being checked).
 */
public class AddStreamCheckTest {
    private static final long FRESH = 290_000; // five minutes between checks, less ten seconds

    @Test
    public void dueWhenTheLastCheckIsOldOrThereIsNone() {
        long now = 1_000_000_000L;
        assertTrue("never checked", LiveState.due(0, now, FRESH));
        assertFalse("checked a minute ago", LiveState.due(now - 60_000, now, FRESH));
        assertFalse(LiveState.due(now - FRESH + 1, now, FRESH));
        assertTrue("as old as a check may be", LiveState.due(now - FRESH, now, FRESH));
        assertTrue("an hour ago", LiveState.due(now - 3_600_000, now, FRESH));
        assertTrue("after now: the clock went back, so it can't be trusted", LiveState.due(now + 5_000, now, FRESH));
    }

    @Test
    public void thePickerChecksWhenDueAndSaysSoLikeHome() throws Exception {
        String mv = Sources.main("MultiView");
        // The list it has shows at once; it's checked again when who's live is due, not only when it has none.
        assertTrue(mv.contains("final boolean[] loading = {cached == null || LiveState.due()};"));
        assertTrue(mv.contains("final List<Channel>[] followedRef = new List[]{cached != null ? cached : new ArrayList<>()};"));
        // Still checking after an older answer handed over when its wait ran out (ServicesCheckTest).
        ScreensTest.inOrder(mv, "if (loading[0]) {", "List<Channel> fresh = followedOrder(r.liveToShow());", "loading[0] = r.pending != null;",
                "followedRef[0] = fresh;", "sheetRef[0].refresh();");
        // The same words as Home's pill while who's live is checked.
        assertTrue(Sources.main("MainActivity").contains("I18n.t(\"Checking who's live…\")"));
        assertTrue(mv.contains("q.isEmpty() && loading[0] && kind.live() ? I18n.t(\"Checking who's live…\")"));
        // The check is the shared one, with the same "due" as Home's (LiveState.freshMs).
        assertTrue(mv.contains("LiveState.check(store.allFollowed(), null, LiveState.freshMs(), 6000, null)"));
    }

    /** No who's-live check unless someone is looking at who's live (owner, 2026-12-21), at the Settings' pace. */
    @Test
    public void noCheckInTheBackground() throws Exception {
        String mv = Sources.main("MultiView");
        assertFalse("no check while a stream plays", mv.contains("preloadTask"));
        assertFalse(mv.contains("Math.min(150_000"));
        // Add stream and channel zapping list the one saved check, no list of their own (review, 2026-12-21).
        assertFalse(mv.contains("followedLiveCache"));
        assertTrue(mv.contains("List<Channel> cached = savedFollowedLive(store);"));
        // The setting that turned the background check on is gone, on the TV and the phone page.
        assertFalse(Sources.main("SettingsActivity").contains("\"preload\""));
        assertFalse(Sources.main("WebSettings").contains("\"preload\""));
        assertFalse(Sources.main("MainActivity").contains("seedLiveCache"));
        // Go-live alerts only check while a Sidestream screen shows (they can't show otherwise).
        ScreensTest.inOrder(Sources.method(Sources.main("Alerts"), "    private static void check() {"),
                "if (!enabled()) return;", "if (!App.visible()) {", "seen = null;", "return;", "LiveState.check(");
    }

    /**
     * Zapping (CH+/CH-) goes by the saved check while it isn't due; when it is, the press is a reason to check: Home's
     * pill, then the zap (review, 2026-12-21: after a few minutes of watching, every press opened the picker instead).
     */
    @Test
    public void zappingChecksWhenDueThenZaps() throws Exception {
        String zap = Sources.method(Sources.main("MultiView"), "    static void zap(StreamView s, int dir) {");
        ScreensTest.inOrder(zap, "if (s.channel() == null || zapChecking) return;",
                "List<Channel> saved = LiveState.due() ? null : savedFollowedLive(s.store);", "zapTo(s, dir, saved);", "return;",
                "zapChecking = true;", "pill.begin(key, I18n.t(\"Checking who's live…\"));", "try {", "found = loadFollowedLive(s.store);", "} catch (RuntimeException e) {", "App.MAIN.post(() -> {",
                "zapChecking = false;", "pill.end(key);", "zapTo(s, dir, fresh);");
    }

    /** The check takes a few seconds: the stream that was zapped changes, not the one highlighted by the time it answers. */
    @Test
    public void aZapChangesTheStreamItWasPressedOn() throws Exception {
        String to = Sources.method(Sources.main("MultiView"), "    private static void zapTo(StreamView s, int dir, List<Channel> followedLive) {");
        ScreensTest.inOrder(to, "if (s.isFinishing() || s.isDestroyed() || s.channel() == null) return;", "zapTarget(live, s.channel(), on.showing(), dir);",
                "if (on.isActive(s)) on.pick(false);", "return;", "on.switchTo(s, target);");
        assertFalse("nothing that goes to the highlighted stream", to.contains("openLive(") || to.contains("playHere("));
        assertTrue(Sources.main("StreamView").contains("MultiView.zap(this, "));
    }

    /** The saved check, whoever made it, as Add stream lists it: followed only, most watched first, hidden left out. */
    @Test
    public void theSavedCheckIsWhatAddStreamShows() throws Exception {
        android.content.Context before = Provider.app;
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        Provider was = Provider.all.put(Service.YOUTUBE, new YouTubeProvider());
        LiveState.reload();
        try {
            Store store = FakePrefs.store(app);
            Channel quiet = live("quiet", 10), busy = live("busy", 500), hidden = live("hidden", 900), stranger = live("stranger", 50);
            store.follow(quiet);
            store.follow(busy);
            store.follow(hidden);
            store.setHidden(hidden, true);
            assertNull("no check yet", MultiView.savedFollowedLive(store));
            List<Store.Followed> asked = new ArrayList<>(store.allFollowed());
            asked.add(Store.Followed.of(stranger)); // home also checks recently watched channels
            LiveState.check(asked, null, 0, 0, null, (svc, l) -> {
                List<Channel> out = new ArrayList<>();
                for (Store.Followed f : l) for (Channel c : new Channel[]{quiet, busy, hidden, stranger}) if (c.id.equals(f.id)) out.add(c);
                return out;
            }, svc -> true);
            List<Channel> shown = MultiView.savedFollowedLive(store);
            assertEquals(Arrays.asList("busy", "quiet"), names(shown));
            store.follow(live("newcomer", 1)); // nothing known of it yet: there's no saved answer for all of them
            assertNull(MultiView.savedFollowedLive(store));
        } finally {
            if (was == null) Provider.all.remove(Service.YOUTUBE);
            else Provider.all.put(Service.YOUTUBE, was);
            Provider.app = before;
            LiveState.reload();
        }
    }

    private static Channel live(String id, long viewers) {
        Channel c = new Channel();
        c.service = Service.YOUTUBE;
        c.id = id;
        c.name = id;
        c.live = true;
        c.viewers = viewers;
        return c;
    }

    private static List<String> names(List<Channel> l) {
        List<String> out = new ArrayList<>();
        for (Channel c : l) out.add(c.id);
        return out;
    }
}

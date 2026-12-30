package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Decisions the screens make (Home, Search, the menus), without a screen. */
public class ScreensTest {
    private final android.content.Context appBefore = Provider.app;

    /** Some tests here put in a pretend app: the classes run after them get the real stub back. */
    @org.junit.After
    public void putBackTheApp() {
        Provider.app = appBefore;
    }


    // ---- "Checking the stream…": one at a time, and only the latest answer opens anything

    @Test
    public void okAgainWhileCheckingStartsNoSecondCheck() {
        Pending p = new Pending();
        Object home = new Object();
        Object first = p.ask(home, "TWITCH:1");
        assertNotNull(first);
        assertNull("a second check of the same stream: it would open twice", p.ask(home, "TWITCH:1"));
        assertNull(p.ask(home, "TWITCH:1"));
        assertTrue(p.answered(home, first));
        assertFalse("answered once only", p.answered(home, first));
        assertNotNull("checked again the next time it's opened", p.ask(home, "TWITCH:1"));
    }

    @Test
    public void onlyTheLatestCheckOpensItsStream() {
        Pending p = new Pending();
        Object home = new Object();
        Object first = p.ask(home, "TWITCH:1");
        Object second = p.ask(home, "KICK:2"); // another tile picked while the first is still checked
        assertNotNull(second);
        assertFalse("the first stream opened over the second", p.answered(home, first));
        assertTrue(p.answered(home, second));
    }

    @Test
    public void aStreamOpenedMeanwhileStaysInFront() {
        Pending p = new Pending();
        Object home = new Object();
        Object first = p.ask(home, "TWITCH:1");
        p.forget(home); // something else was opened from this screen
        assertFalse(p.answered(home, first));
        assertFalse(p.answered(home, null));
    }

    /** Each screen (and each stream in a multi-view) waits for its own. */
    @Test
    public void screensWaitSeparately() {
        Pending p = new Pending();
        Object home = new Object(), search = new Object();
        Object a = p.ask(home, "TWITCH:1"), b = p.ask(search, "TWITCH:1");
        assertNotNull(b);
        assertFalse(p.answered(search, a));
        assertTrue(p.answered(home, a));
        assertTrue(p.answered(search, b));
    }

    /** Each piece is there, in this order. */
    static void inOrder(String code, String... pieces) {
        int at = -1;
        for (String p : pieces) {
            int i = code.indexOf(p, at + 1);
            assertTrue("missing or out of order: " + p, i > at);
            at = i;
        }
    }

    /** Both places that put up "Checking the stream…" go through it, and so does everything that opens a player. */
    @Test
    public void bothChecksAskFirst() throws Exception {
        String ui = Sources.main("Ui");
        String open = Sources.method(ui, "static void openVideo(Activity a, Video v, Store store) {");
        // In both: ask, then leave if that stream is already being checked, and only then put the pill up.
        inOrder(open, "Object mine = CHECKING.ask(a, v.key());", "if (mine == null) return;", "pill.begin(");
        assertTrue(open.contains("if (!stillOpens(a, mine, a)) return;"));
        int from = ui.indexOf("Object mine = CHECKING.ask(io, c.key());");
        assertTrue("the channel check asks", from >= 0);
        String start = ui.substring(from);
        inOrder(start, "Object mine = CHECKING.ask(io, c.key());", "if (mine == null) return;", "pill.begin(");
        assertTrue(start.contains("if (!stillOpens(io, mine, a)) return;"));
        // A stream's choices change only their own menu.
        inOrder(ui, "checking[0] = false;", "if (Sheet.current(a) != s) return;", "s.refresh(); // only the rows that changed are drawn again");
        assertTrue(Sources.method(ui, "private static void play(Activity a, Channel c, Video v, long startMs, boolean atLive) {").contains("CHECKING.forget(a);"));
    }

    // ---- Opening home: rows are redrawn as answers come in, and a link from the phone page may open a menu meanwhile

    /** Home took the highlight from a menu open over it while it was still loading: the menu showed no highlighted row. */
    @Test
    public void openingHomeLeavesAnOpenMenuItsHighlight() throws Exception {
        String main = Sources.main("MainActivity");
        assertTrue(Sources.method(main, "    private void firstFocus(View tile) {").contains("if (!Sheet.isOpen(this)) tile.requestFocus();"));
        inOrder(Sources.method(main, "    private void focusTopLeft() {"), "if (Sheet.isOpen(this)) return;", "View tile = topTile(l);", "if (tile == null) continue;", "tile.requestFocus();", "scroll.scrollTo(0, 0)");
        int at = -1, first = 0;
        while ((at = main.indexOf("!firstFocusDone", at + 1)) >= 0) {
            String then = main.substring(at, main.indexOf("\n    }\n", at));
            assertFalse("the first highlight goes through firstFocus", then.substring(0, then.lastIndexOf("firstFocusDone = true;")).contains("requestFocus("));
            first++;
        }
        assertEquals("continue watching, and live or followed channels", 2, first);
    }

    // ---- "When Sidestream starts: last live channel" doesn't start over what was picked meanwhile

    @Test
    public void startScreenOnlyOpensOnAnUntouchedHome() throws Exception {
        assertTrue(MainActivity.startScreenOpens(false, true, true)); // home in front, nothing pressed
        assertTrue("answered before home's first frame", MainActivity.startScreenOpens(false, false, false));
        assertFalse("a key was pressed on home", MainActivity.startScreenOpens(true, true, true));
        assertFalse("another screen is in front", MainActivity.startScreenOpens(false, false, true));
        assertFalse(MainActivity.startScreenOpens(true, false, true));
        String main = Sources.main("MainActivity");
        String start = Sources.method(main, "private void openStartScreen() {");
        assertEquals("both ways of going back (several streams, one) ask first", 2, Sources.count(start, "if (!startScreenOpens()) return;"));
        assertFalse(start.contains("if (gone()) return;"));
    }

    // ---- Past streams: a channel that didn't answer keeps its streams, and is asked again in a minute

    private static Video video(String id) {
        Video v = new Video();
        v.id = id;
        return v;
    }

    @Test
    public void aChannelThatFailsKeepsItsPastStreams() {
        Map<String, List<Video>> kept = new HashMap<>();
        Map<String, Long> retry = new HashMap<>();
        List<String> keys = Arrays.asList("kick:a", "twitch:b");
        Video a1 = video("a1"), a2 = video("a2"), b1 = video("b1"), b2 = video("b2");
        long t0 = 1_000_000L;
        List<Video> first = MainActivity.keepLoaded(kept, retry, keys, Arrays.asList(Arrays.asList(a1, a2), Arrays.asList(b1)), t0);
        assertEquals(Arrays.asList(a1, a2, b1), first);
        assertEquals("all answered: again in five minutes", t0 + 300_000L, MainActivity.earliest(retry, -1));
        // Ten minutes on, the first channel doesn't answer.
        long t1 = t0 + 600_000L;
        List<Video> second = MainActivity.keepLoaded(kept, retry, keys, Arrays.asList(null, Arrays.asList(b2)), t1);
        assertEquals("its streams vanished from the row", Arrays.asList(a1, a2, b2), second);
        assertEquals("asked again in a minute, not five", t1 + 60_000L, MainActivity.earliest(retry, -1));
        // It answers again: back to every five minutes, with what it has now.
        long t2 = t1 + 60_000L;
        assertEquals(Arrays.asList(a2, b2), MainActivity.keepLoaded(kept, retry, keys, Arrays.asList(Arrays.asList(a2), Arrays.asList(b2)), t2));
        assertEquals(t2 + 300_000L, MainActivity.earliest(retry, -1));
    }

    @Test
    public void unfollowedChannelsAreForgotten() {
        Map<String, List<Video>> kept = new HashMap<>();
        Map<String, Long> retry = new HashMap<>();
        Video a1 = video("a1"), b1 = video("b1");
        MainActivity.keepLoaded(kept, retry, Arrays.asList("kick:a", "twitch:b"), Arrays.asList(Arrays.asList(a1), Arrays.asList(b1)), 0);
        // Only one is followed now, and it fails: the other's streams don't come back with it.
        List<Video> now = MainActivity.keepLoaded(kept, retry, Collections.singletonList("twitch:b"), Collections.singletonList(null), 500);
        assertEquals(Collections.singletonList(b1), now);
        assertEquals(Collections.singleton("twitch:b"), kept.keySet());
        assertEquals(Collections.singleton("twitch:b"), retry.keySet());
        // A channel that has never answered has nothing to show; nothing to wait for with no channels.
        assertTrue(MainActivity.keepLoaded(new HashMap<>(), new HashMap<>(), Collections.singletonList("kick:c"), Collections.singletonList(null), 0).isEmpty());
        assertEquals(77L, MainActivity.earliest(new HashMap<>(), 77L));
    }

    /** The row uses it: what was loaded is kept by channel, and the next load comes when the first channel is due. */
    @Test
    public void pastRowKeepsWhatFailed() throws Exception {
        String load = Sources.method(Sources.main("MainActivity"), "private void loadPast(PastState st, List<Store.Followed> list, boolean force) {");
        assertTrue(load.contains("keepLoaded(st.byChannel, st.retryAt, followedKeys, tkeys, got, now)"));
        assertTrue(load.contains("st.nextLoad = earliest(st.retryAt, tkeys, now + PAST_EVERY_MS);"));
        assertTrue(load.contains("System.currentTimeMillis() < st.nextLoad"));
    }

    // ---- Hold OK on a hidden channel: Unhide, and its tile stays when something else about it changes

    private static Channel channel(String id) {
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = id;
        c.login = id;
        c.name = "Channel " + id;
        return c;
    }

    @Test
    public void hiddenChannelOffersUnhide() throws Exception {
        FakePrefs.App app = new FakePrefs.App();
        android.content.Context before = Provider.app;
        Provider.app = app;
        try {
        Store store = FakePrefs.store(app);
        Channel c = channel("one");
        Sheet.Row hide = Ui.hideRow(null, store, c, null);
        assertTrue(hide.title, hide.title.endsWith("Hide channel"));
        // Where to undo it is short and on a line of its own (owner, 2026-12-29), with room for both in the longer languages.
        assertEquals("Not shown in lists or pop-ups\nUnhide in Settings ▶ Services", hide.value);
        assertTrue(Sources.method(Sources.main("Sheet"), "    private static LinearLayout option(Activity a, Row r) {").contains("v.setMaxLines(linesFor(r.value));"));
        assertEquals(4, Sheet.linesFor(hide.value));
        store.setHidden(c, true);
        Sheet.Row show = Ui.hideRow(null, store, c, null);
        assertTrue("a hidden channel was offered \"Hide channel\" again: " + show.title, show.title.endsWith("Unhide"));
        assertEquals("Hidden", show.value);
        } finally {
            Provider.app = before;
        }
    }

    @Test
    public void tileGoesOnlyWhenItsChannelBecomesHidden() throws Exception {
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        Store store = FakePrefs.store(app);
        Channel hidden = channel("one"), shown = channel("two");
        store.setHidden(hidden, true);
        int[] gone = {0};
        Runnable changed = Ui.whenHidden(store, hidden, () -> gone[0]++);
        store.follow(hidden); // followed from Search while hidden
        changed.run();
        assertEquals("following a hidden channel made its tile vanish", 0, gone[0]);
        store.setHidden(hidden, false); // Unhide
        changed.run();
        assertEquals(0, gone[0]);
        store.setHidden(hidden, true); // and hidden once more
        changed.run();
        assertEquals(1, gone[0]);
        Runnable other = Ui.whenHidden(store, shown, () -> gone[0] += 10);
        store.follow(shown);
        other.run();
        assertEquals(1, gone[0]);
        store.setHidden(shown, true);
        other.run();
        other.run(); // a second change after it: not removed twice
        assertEquals(11, gone[0]);
        // Search's tiles use it.
        assertTrue(Sources.main("SearchActivity").contains("Ui.channelSheet(this, store, c, Ui.whenHidden(store, c, gone));"));
    }

    // ---- a followed channel before any check has said more about it

    @Test
    public void followedChannelAsAChannel() throws Exception {
        Store.Followed f = new Store.Followed();
        f.service = Service.YOUTUBE;
        f.id = "UC123";
        f.name = "Name";
        f.avatar = "pic.png";
        Channel c = f.channel();
        assertSame(Service.YOUTUBE, c.service);
        assertEquals("UC123", c.id);
        assertEquals("the id until a check gives its login", "UC123", c.login);
        assertEquals("Name", c.name);
        assertEquals("pic.png", c.avatar);
        assertFalse(c.live);
        assertEquals(f.key(), c.key());
        List<String> copies = new ArrayList<>();
        for (String name : new String[]{"MainActivity", "SearchActivity"}) if (Sources.main(name).contains("c.login = f.id;")) copies.add(name);
        assertTrue("built by hand again in " + copies, copies.isEmpty());
    }
}

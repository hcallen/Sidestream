package app.rewind;

import android.app.Activity;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Follows, groups, hidden channels or history changed from outside a screen (the phone & computer page, a menu over it):
 * the screen in front is told, once, and only when something did change.
 */
public class ScreensToldTest {
    private final android.content.Context appBefore = Provider.app;
    @Rule public final TemporaryFolder dir = new TemporaryFolder(); // the saved chat stats are counted from a file
    private FakePrefs.App app;
    private Store store;
    private Channel chess, music;

    @Before public void setUp() {
        app = new FakePrefs.App(dir.getRoot());
        Provider.app = app;
        LiveState.reload();
        store = FakePrefs.store(app);
        chess = channel(Service.TWITCH, "chess");
        music = channel(Service.KICK, "music");
        store.follow(chess);
        store.follow(music);
        store.addGroup("Evening");
    }

    @After public void putBack() {
        Provider.app = appBefore;
        LiveState.reload();
        Store.invalidateCaches();
    }

    private static Channel channel(Service s, String id) {
        Channel c = new Channel();
        c.service = s;
        c.id = c.login = c.name = id;
        return c;
    }

    /** A screen that counts how often it's told. */
    private static class Screen extends Activity implements Screens.Told {
        int told;
        boolean finishing, destroyed, focused = true;

        @Override public void savedChanged() { told++; }
        @Override public boolean isFinishing() { return finishing; }
        @Override public boolean isDestroyed() { return destroyed; }
        @Override public boolean hasWindowFocus() { return focused; }
        @Override public <T extends android.view.View> T findViewById(int id) { return null; } // nothing on it: no menu open
    }

    // ---- Who's live, with no check to go by

    @Test public void nobodyIsLiveBeforeTheFirstCheck() {
        assertTrue(LiveState.liveNow().isEmpty());
        List<Channel> all = Ui.followedAlphabetical(Ui.shownFollowed(store), LiveState.liveNow());
        assertEquals(2, all.size());
        assertFalse(all.get(0).live || all.get(1).live);
    }

    @Test public void nobodyIsLiveWhenTheClockIsBehindTheLastCheck() throws Exception {
        Channel live = channel(Service.TWITCH, "chess");
        live.live = true;
        LiveState.Source answers = (s, l) -> Collections.singletonList(live);
        LiveState.check(Collections.singletonList(Store.Followed.of(chess)), null, 0, 0, null, answers, s -> true);
        assertEquals(Collections.singleton("twitch:chess"), LiveState.liveNow().keySet());
        app.file("livestate").edit().putLong("at", System.currentTimeMillis() + 3_600_000L).apply();
        LiveState.reload();
        assertTrue(LiveState.liveNow().isEmpty());
    }

    /** Opening Groups used to read the last check straight off, and closed the app when there was none. */
    @Test public void noScreenReadsACheckThatMayNotBeThere() throws Exception {
        assertFalse(Sources.allMain().contains("LiveState.read()."));
    }

    // ---- The phone page's Following

    private String edit(int[] told, String action, String group, Channel... on) throws JSONException {
        JSONArray keys = new JSONArray();
        for (Channel c : on) keys.put(c.key());
        return WebFollows.edit(new JSONObject().put("action", action).put("group", group).put("keys", keys).toString(), () -> told[0]++);
    }

    @Test public void anEditTellsTheScreenOnceAndOnlyWhenItChangedSomething() throws Exception {
        int[] told = {0};
        edit(told, "group_add", "Evening", chess, music);
        assertEquals(1, told[0]);
        edit(told, "group_add", "Evening", chess, music); // both are in it already
        assertEquals(1, told[0]);
        edit(told, "hide", "", chess);
        assertEquals(2, told[0]);
        edit(told, "hide", "", chess);
        assertEquals(2, told[0]);
        edit(told, "unhide", "", chess);
        assertEquals(3, told[0]);
        edit(told, "unfollow", "", music);
        assertEquals(4, told[0]);
        edit(told, "unfollow", "", music); // no longer there
        assertEquals(4, told[0]);
        edit(told, "group_delete", "Evening");
        assertEquals(5, told[0]);
        org.junit.Assert.assertThrows(WebFollows.Refused.class, () -> edit(told, "dance", "", chess));
        assertEquals(5, told[0]);
    }

    /** What a screen compares on coming back: the order and the sorting of a group count, and a service turned off. */
    @Test public void followsChangeWithOrderSortingAndServices() {
        store.setInGroup("Evening", chess, true);
        store.setInGroup("Evening", music, true);
        store.setGroupSort("Evening", GroupSort.OWN);
        String was = Screens.follows(store);
        assertEquals(was, Screens.follows(new Store(app)));
        assertTrue(store.moveGroupMember("Evening", music, chess));
        assertNotEquals(was, was = Screens.follows(store));
        store.setGroupSort("Evening", GroupSort.DEFAULT);
        assertNotEquals(was, was = Screens.follows(store));
        Provider.setShown(Service.KICK, false);
        assertNotEquals(was, Screens.follows(store));
    }

    /** Only a channel that wasn't in the last check is a reason to ask who's live again. */
    @Test public void onlyANewFollowAsksWhosLive() {
        assertTrue(MainActivity.followsAdded("twitch:chess,", "twitch:chess,kick:music,"));
        assertTrue(MainActivity.followsAdded("", "twitch:chess,"));
        assertFalse(MainActivity.followsAdded("twitch:chess,kick:music,", "kick:music,"));
        assertFalse(MainActivity.followsAdded("twitch:chess,", ""));
        assertFalse(MainActivity.followsAdded("", ""));
    }

    /** "{" used to close the connection with no answer. */
    @Test public void brokenJsonIsABadRequestNotSilence() throws Exception {
        try {
            WebFollows.edit("{", () -> fail("told"));
            fail("read as JSON");
        } catch (JSONException e) {
            assertTrue(PhoneGuard.badRequest(e));
        }
        assertTrue(PhoneGuard.badRequest(new IllegalArgumentException("URLDecoder")));
        assertFalse("the phone has gone: nobody to answer", PhoneGuard.badRequest(new java.net.SocketException("reset")));
        String answer = Sources.method(Sources.main("PhoneLink"), "private static void answer(");
        assertTrue(answer.contains("if (!PhoneGuard.badRequest(e)) throw e;\n            send(out, \"400 Bad Request\""));
    }

    // ---- The phone page's History

    @Test public void clearingHistoryTellsTheScreenOnlyWhenThereWasSome() {
        Video v = new Video();
        v.service = Service.TWITCH;
        v.id = "42";
        v.title = "Endgame study";
        int[] told = {0};
        WebHistory.clear(HistoryActions.find(store, "watchlater"), () -> told[0]++);
        assertEquals(0, told[0]);
        store.addWatchLater(v);
        WebHistory.clear(HistoryActions.find(store, "watchlater"), () -> {
            assertTrue("told once it's cleared", store.watchLater().isEmpty());
            told[0]++;
        });
        assertEquals(1, told[0]);
        WebHistory.clear(null, () -> told[0]++); // an id this version doesn't know
        assertEquals(1, told[0]);
    }

    // ---- Telling

    @Test public void onlyAnOpenScreenIsTold() {
        Screen s = new Screen();
        Screens.tell(s);
        assertEquals(1, s.told);
        s.finishing = true;
        Screens.tell(s);
        s.finishing = false;
        s.destroyed = true;
        Screens.tell(s);
        assertEquals(1, s.told);
        Screens.tell(null); // nothing in front
        Screens.tell(new Activity()); // a player, say
        for (Class<?> c : Arrays.asList(MainActivity.class, GroupsActivity.class, GroupActivity.class, GuideActivity.class, ChannelActivity.class, SettingsActivity.class))
            assertTrue(c.getSimpleName(), Screens.Told.class.isAssignableFrom(c));
    }

    /** Groups changed from a channel's menu on any screen that shows them, the Groups screen included. */
    @Test public void groupsChangedFromAMenuReachTheScreenUnderIt() {
        Screen s = new Screen();
        Runnable changed = Ui.groupsChanged(s, store, chess, true);
        changed.run();
        changed.run();
        assertEquals(2, s.told);
    }

    /** One way for every change: the phone page no longer builds Home again for each tick. */
    @Test public void followsHistoryAndWatchLaterDontRebuildHome() throws Exception {
        assertFalse(Sources.main("WebFollows").contains("recreate()"));
        assertFalse(Sources.main("WebHistory").contains("recreate()"));
        assertFalse(Sources.main("Links").contains("recreate()"));
        assertTrue(Sources.method(Sources.main("WebHistory"), "static String apply(").contains("clear(HistoryActions.find(new Store(Provider.app), id), WebHistory::told);"));
        assertTrue(Sources.method(Sources.main("WebHistory"), "    static void told() {").contains("PhoneLink.onMainWait(() -> Screens.tell(App.current()), 5);"));
        assertEquals("the cache, its size and a setting", 3, Sources.count(Sources.method(Sources.main("WebHistory"), "static String apply("), "told();"));
        for (String logs : new String[]{"SessionLog", "Crashes"}) ScreensTest.inOrder(Sources.main("PhoneLink"), "if (post) {", logs + ".clear();", "WebHistory.told();", logs + ".pageHtml()");
        assertTrue(Sources.method(Sources.main("Links"), "static String saveWatchLater(").contains("Screens.tell(activity());"));
    }

    /** Groups comes back from a channel's page (unfollowed there, say) as it is now, and is left alone when nothing changed. */
    @Test public void groupsReadsAgainOnReturnWhenSomethingChanged() throws Exception {
        String groups = Sources.main("GroupActivity"), back = Sources.method(groups, "protected void onResume()");
        assertTrue(back.contains("if (!readFrom.equals(shownFrom()) || LiveState.newerThan(readAt) != null) reload();"));
        assertTrue(Sources.method(groups, "private String shownFrom()").contains("return Screens.follows(store) + "));
    }

    // ---- Settings changed on the phone page

    @Test public void aNewMenuLanguageRedrawsEveryScreenButAPlayer() {
        for (Class<? extends Activity> c : Arrays.asList(MainActivity.class, SearchActivity.class, SettingsActivity.class, FollowingActivity.class,
                PhoneActivity.class, StatsActivity.class, GroupsActivity.class, GroupActivity.class, GuideActivity.class, ChannelActivity.class))
            assertTrue(c.getSimpleName(), WebSettings.redrawn(c, true, true));
        assertFalse(WebSettings.redrawn(MultiView.class, true, true));
        assertFalse(WebSettings.redrawn(TwitchPlayerLogin.class, true, true));
        // A service turned off: the lists, not the pages without any (Groups is told instead, and keeps its place).
        assertTrue(WebSettings.redrawn(MainActivity.class, true, false));
        assertFalse(WebSettings.redrawn(GroupActivity.class, true, false));
        assertFalse(WebSettings.redrawn(PhoneActivity.class, true, false));
        // A chat setting changes nothing there.
        assertFalse(WebSettings.redrawn(MainActivity.class, false, false));
        assertTrue(WebSettings.redrawn(SettingsActivity.class, false, false));
    }

    /** Built again it would lose its place in a long list, its filters, and an open menu: only another language needs that. */
    @Test public void followingIsToldAndKeepsItsPlace() throws Exception {
        assertFalse(WebSettings.redrawn(FollowingActivity.class, true, false));
        assertTrue(WebSettings.redrawn(FollowingActivity.class, false, true));
        ScreensTest.inOrder(Sources.method(Sources.main("WebSettings"), "    static String apply(String body) {"),
                "cleanUp = in.has(\"inactiveDays\") || in.has(\"inactiveVideos\");", "words != I18n.generation())) a.recreate();", "else if (redraw || unhid || cleanUp) Screens.tell(a);");
        String src = Sources.main("SettingsActivity");
        ScreensTest.inOrder(Sources.method(src, "    public void savedChanged() {"), "else if (sectionsNow()) return;", "cleanUpNow();", "else followsNow();");
        // A section that went with its services: the first one instead, the highlight moved before its row is taken away.
        String[][] all = SettingsActivity.FOLLOWING, one = {all[0]};
        assertEquals(SettingsActivity.CLEANUP, SettingsActivity.openSection(all, SettingsActivity.CLEANUP));
        assertEquals(SettingsActivity.FOLLOWED, SettingsActivity.openSection(one, SettingsActivity.CLEANUP));
        assertEquals(SettingsActivity.FOLLOWED, SettingsActivity.openSection(all, null));
        ScreensTest.inOrder(Sources.method(src, "    private boolean sectionsNow() {"), "section = to;", "if (here) focusNav();", "lastPaneIdx = -1;", "build(true);", "listSections();");
        assertTrue("only when one of them changed", Sources.method(src, "    private void cleanUpNow() {").contains("if (!cleanUpHas(store).equals(cleanUpShown)) build(false);"));
        ScreensTest.inOrder(Sources.method(src, "    protected void onResume() {"), "boolean built = started && sectionsNow();", "boolean inPane = notePlace();", "if (!built) {", "} else build();");
    }

    /** Android gives the highlight to the scroll area itself past a long text (About): Back and ◀ still go to the sections. */
    @Test public void backFromALongTextStaysInSettings() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    public boolean dispatchKeyEvent(KeyEvent e) {"),
                "if (f == paneScroll && (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_BACK)) {", "if (down && e.getRepeatCount() == 0) leavePane();", "return true;", "Ui.isInside(f, nav)");
    }

    // ---- "Checking the stream…"

    @Test public void pickingALiveTileSupersedesAnOlderContinueCheckBeforeShowingTheChoices() {
        // Stop at the Android view boundary. Both choices use the very same focused window.
        class OpeningMenu extends RuntimeException {}
        Screen home = new Screen() {
            @Override public <T extends android.view.View> T findViewById(int id) {
                assertEquals(android.R.id.content, id);
                throw new OpeningMenu();
            }
        };
        Object old = Ui.CHECKING.ask(home, "saved");
        chess.live = true;
        assertThrows(OpeningMenu.class, () -> Ui.openLive(home, chess, store));
        assertFalse("the saved stream would replace the new choices", Ui.stillOpens(home, old, home));
    }

    @Test public void anAnswerOpensNothingOverAnotherScreen() {
        Screen s = new Screen();
        assertTrue(Ui.stillOpens(s, Ui.CHECKING.ask(s, "a"), s));
        Object old = Ui.CHECKING.ask(s, "a");
        Object now = Ui.CHECKING.ask(s, "b");
        assertFalse("another stream was picked", Ui.stillOpens(s, old, s));
        s.focused = false; // Settings opened from the side menu, or the TV's home screen
        assertFalse(Ui.stillOpens(s, now, s));
        s.focused = true;
        Object again = Ui.CHECKING.ask(s, "b");
        assertNotNull("the wait is over, so it can be asked again", again);
        s.destroyed = true;
        assertFalse(Ui.stillOpens(s, again, s));
    }
}

package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;

import static org.junit.Assert.*;

/** The website and the TV's screens after a change made on the other one, and the website's Following list as it is used. */
public class AuditWebTest {
    private final android.content.Context appBefore = Provider.app;
    @Rule public final TemporaryFolder dir = new TemporaryFolder();
    private Store store;
    private Channel chess;

    @Before public void setUp() {
        FakePrefs.App app = new FakePrefs.App(dir.getRoot());
        Provider.app = app;
        LiveState.reload();
        store = FakePrefs.store(app);
        chess = channel("chess");
        store.follow(chess);
    }

    @After public void putBack() {
        Provider.app = appBefore;
        LiveState.reload();
        Store.invalidateCaches();
    }

    private static Channel channel(String id) {
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = c.login = c.name = id;
        return c;
    }

    private static Field field(Class<?> of, String name) throws Exception {
        Field f = of.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    // ---- The TV's Stats screen

    /** Reset on the website with Stats in front: the old numbers stayed. Drawn only when what it counts is another. */
    @Test public void statsResetOnTheWebsiteAreDrawnAgainOnTheTv() throws Exception {
        assertTrue("told of the website's changes", Screens.Told.class.isAssignableFrom(StatsActivity.class));
        String src = Sources.main("StatsActivity");
        assertTrue(Sources.method(src, "    public void savedChanged() {").contains("build();"));
        ScreensTest.inOrder(Sources.method(src, "    private void build() {"), "watched == Stats.get(\"total\")", "return;", "col.removeAllViews();");
        ScreensTest.inOrder(Sources.main("WebHistory"), "clear(HistoryActions.find(", "WebHistory::told");
    }

    // ---- Channels added on the website

    /** Only Home showed them, by starting over (it lost its place even when nothing was added). */
    @Test public void anImportTellsWhicheverScreenIsInFront() throws Exception {
        String link = Sources.main("PhoneLink"), from = link.substring(link.indexOf("case \"/import\": {")), done = from.substring(0, from.indexOf("break;"));
        ScreensTest.inOrder(done, "Outcome imported = Importer.run(text, svc);", "main.post(() -> {", "Screens.tell(App.current());");
        assertFalse(done.contains("recreate()"));
        for (Class<?> c : Arrays.asList(MainActivity.class, FollowingActivity.class, GroupsActivity.class, GroupActivity.class, GuideActivity.class, ChannelActivity.class, SearchActivity.class))
            assertTrue(c.getSimpleName(), Screens.Told.class.isAssignableFrom(c));
        assertTrue("Home checks whether the new ones are live", Sources.method(Sources.main("MainActivity"), "    public void savedChanged() {").contains("if (followsAdded(lastFollowKeys, followKeys())) loadFollowing();"));
    }

    /** The Schedule knows nothing of someone new until their service is asked: once, not at every change. */
    @Test public void theScheduleAsksAboutSomeoneNewOnce() throws Exception {
        GuideActivity guide = HiddenChatterNoWayAroundTest.blank(GuideActivity.class);
        int[] checks = {0};
        ExecutorService io = (ExecutorService) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ExecutorService.class}, (p, m, a) -> {
            assertEquals("execute", m.getName());
            checks[0]++;
            return null;
        });
        field(GuideActivity.class, "io").set(guide, io);
        field(GuideActivity.class, "store").set(guide, store);
        field(GuideActivity.class, "asked").set(guide, store.followedKeys());
        guide.checkNew();
        assertEquals("nobody new", 0, checks[0]);
        store.follow(channel("music"));
        guide.checkNew();
        assertEquals(1, checks[0]);
        guide.checkNew();
        assertEquals("asked already", 1, checks[0]);
        store.unfollow(chess);
        guide.checkNew();
        assertEquals("one fewer", 1, checks[0]);
        ScreensTest.inOrder(Sources.method(Sources.main("GuideActivity"), "    @Override public void savedChanged() {"), "readAgain();", "checkNew();");
    }

    /** "Following only" kept its list of five minutes ago, without the ones just added. */
    @Test public void searchForgetsItsListsWhenSomeoneIsFollowedElsewhere() throws Exception {
        SearchActivity search = HiddenChatterNoWayAroundTest.blank(SearchActivity.class);
        Browse.Cats cats = new Browse.Cats();
        cats.mine = store.categories();
        Recent<Object> seen = new Recent<>(6);
        seen.put("popular", "a list", 0);
        field(SearchActivity.class, "store").set(search, store);
        field(SearchActivity.class, "cats").set(search, cats);
        field(SearchActivity.class, "liveSeen").set(search, seen);
        field(SearchActivity.class, "followed").set(search, store.followedKeys());
        search.savedChanged();
        assertEquals("nothing changed", 1, seen.size());
        store.unfollow(chess);
        search.savedChanged();
        assertEquals("one fewer: the list on screen keeps its place", 1, seen.size());
        store.follow(chess);
        search.savedChanged();
        assertEquals(0, seen.size());
        // With that filter on, the lists on screen are made again too, and only then.
        ScreensTest.inOrder(Sources.method(Sources.main("SearchActivity"), "    public void savedChanged() {"), "if (more) {", "liveSeen.clear();", "if (followingOnly) {", "searchChannels();", "loadLive();");
    }

    // ---- The website's Following list

    /** See web-following.js. */
    @Test public void theFollowingListKeepsItsRowsTheKeyboardAndWhatIsTyped() throws Exception {
        EmbedTest.runScript("/web-following.js", Sources.page());
    }

    /** Its chip still on the page, a group deleted on the TV came back holding only the channel added. */
    @Test public void addingToAGroupDeletedMeanwhileDoesNotMakeItAgain() throws Exception {
        store.addGroup("Evening");
        int[] told = {0};
        assertEquals("Added to \"Evening\"", edit("group_add", told));
        assertEquals(1, told[0]);
        store.deleteGroup("Evening");
        assertEquals("That group isn't there any more", assertThrows(WebFollows.Refused.class, () -> edit("group_add", told)).getMessage());
        ScreensTest.inOrder(Sources.main("PhoneLink"), "WebFollows.edit(text));", "} catch (WebFollows.Refused e) {", "\"409 Conflict\"", "e.getMessage()");
        assertNull(store.group("Evening"));
        assertEquals("nothing changed: nobody told", 1, told[0]);
        assertEquals("Added to \"Evening\"", edit("group_create", told)); // asked for as a new one
        assertEquals(List.of("kick:chess"), store.group("Evening").keys);
    }

    private String edit(String action, int[] told) throws Exception {
        return WebFollows.edit(new JSONObject().put("action", action).put("group", "Evening").put("keys", new JSONArray().put(chess.key())).toString(), () -> told[0]++);
    }

    // ---- Phone & computer

    private static final class Phone extends PhoneActivity {
        int drawn;

        @Override public void recreate() { drawn++; }
    }

    /** Opened on a TV just woken, it said "Connect the TV to your home network" until it was opened again. */
    @Test public void phoneAndComputerHearsOfTheNetworkOnlyWhileItIsInFront() throws Exception {
        String src = Sources.main("PhoneActivity");
        ScreensTest.inOrder(src, "onLinkPropertiesChanged(Network n, LinkProperties p) { changed(); }", "onLost(Network n) { changed(); }", "App.MAIN.removeCallbacks(look);", "App.MAIN.post(look);");
        ScreensTest.inOrder(Sources.method(src, "    protected void onResume() {"), "registerNetworkCallback(", "listening = true;");
        ScreensTest.inOrder(Sources.method(src, "    protected void onPause() {"), "if (listening) ", "unregisterNetworkCallback(network);", "listening = false;", "App.MAIN.removeCallbacks(look);");
        assertFalse("nothing asks again and again", src.contains("postDelayed"));
        assertTrue("Android may refuse to say: the screen opens as before", Sources.method(src, "    protected void onResume() {").contains("catch (RuntimeException ignored)"));
    }

    @Test public void phoneAndComputerIsDrawnAgainOnlyForAnotherAddress() throws Exception {
        WebAccess.get().turnSite(false); // "off" is what it would show now, whatever this computer's address is
        Phone phone = new Phone();
        Runnable look = (Runnable) field(PhoneActivity.class, "look").get(phone);
        field(PhoneActivity.class, "shown").set(phone, "off");
        look.run();
        assertEquals("the same", 0, phone.drawn);
        field(PhoneActivity.class, "shown").set(phone, "null ");
        look.run();
        assertEquals(1, phone.drawn);
        // No address yet, then one; and the network gone for a moment.
        String address = "http://192.0.2.7:13390/sidestream ";
        assertEquals(address, PhoneActivity.nowBeside("null ", address));
        assertEquals(address, PhoneActivity.nowBeside(address, "null "));
    }
}

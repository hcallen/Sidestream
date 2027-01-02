package app.rewind;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.*;

/**
 * A web page's renderer can go away (it crashed, or Android closed it for memory). Any WebView whose client doesn't
 * say it dealt with that takes the whole app down (seen on a Fire TV: "Render process's crash wasn't handled by all
 * associated webviews, triggering application crash"). Every page Sidestream makes gets the shared {@link RewindWebClient},
 * which frees the page and lets its owner carry on.
 */
public class RendererGoneTest {

    // ---------------- every page has the shared client ----------------

    @Test
    public void noPageGetsAPlainClientThatWouldLetTheAppCrash() throws Exception {
        Pattern plain = Pattern.compile("new\\s+(android\\.webkit\\.)?WebViewClient\\s*\\(");
        Pattern extendsPlain = Pattern.compile("extends\\s+(android\\.webkit\\.)?WebViewClient\\b");
        int files = 0;
        for (File f : Sources.mainFiles()) {
            String s = Sources.text(f);
            Matcher m = plain.matcher(s);
            assertFalse(f.getName() + " makes a plain WebViewClient (its renderer going would crash the app)", m.find());
            if (!f.getName().equals("RewindWebClient.java"))
                assertFalse(f.getName() + " has its own WebViewClient instead of extending RewindWebClient", extendsPlain.matcher(s).find());
            files++;
        }
        assertTrue("read the app's files", files > 50);
        assertTrue("the shared one is the WebViewClient", extendsPlain.matcher(Sources.main("RewindWebClient")).find());
    }

    @Test
    public void everyClientSetIsTheSharedOne() throws Exception {
        int set = 0;
        for (File f : Sources.mainFiles()) {
            String s = Sources.text(f);
            for (int i = s.indexOf("setWebViewClient("); i >= 0; i = s.indexOf("setWebViewClient(", i + 1)) {
                String arg = s.substring(i + "setWebViewClient(".length(), Math.min(s.length(), i + 80));
                assertTrue(f.getName() + ": " + arg, arg.startsWith("new RewindWebClient("));
                set++;
            }
        }
        // WebStream's player and replay chat, LiveChat, TwitchPlayerLogin, TwitchWarm, TwitchReady, VaughnWeb, CacheLimit
        assertTrue("found the pages' clients: " + set, set >= 8);
    }

    @Test
    public void everyFileThatMakesAPageGivesItTheSharedClient() throws Exception {
        Pattern made = Pattern.compile("new\\s+(android\\.webkit\\.)?WebView\\s*\\(");
        int makers = 0;
        for (File f : Sources.mainFiles()) {
            String s = Sources.text(f);
            if (!made.matcher(s).find()) continue;
            makers++;
            if (f.getName().equals("TwitchWarm.java")) continue; // make() hands the page on: its callers set the client (below)
            assertTrue(f.getName() + " makes a page without the shared client", s.contains("setWebViewClient(new RewindWebClient("));
        }
        assertTrue("found the files that make pages: " + makers, makers >= 6);
        // TwitchWarm.make's pages: the player (WebStream.show) and the recording loaded ahead (TwitchReady.prepare).
        assertTrue(Sources.method(Sources.main("WebStream"), "    private void show(WebView w").contains("setWebViewClient(new RewindWebClient(this::playerGone)"));
        String prepare = Sources.method(Sources.main("TwitchReady"), "    static void prepare(");
        int made1 = prepare.indexOf("TwitchWarm.make("), client = prepare.indexOf("setWebViewClient(new RewindWebClient(TwitchReady::gone))");
        assertTrue("made, then given the client before it loads", made1 >= 0 && client > made1 && prepare.indexOf("loadUrl(") > client);
    }

    // ---------------- what the shared client does ----------------

    @Test
    public void theSharedClientSaysItDealtWithItAndFreesThePage() throws Exception {
        String gone = Sources.method(Sources.main("RewindWebClient"), "    public boolean onRenderProcessGone(");
        assertTrue("true: the app isn't taken down", gone.contains("return true;"));
        assertFalse(gone.contains("return false") || gone.contains("super.onRenderProcessGone"));
        assertTrue("freed at once; its owner hears of it on the main thread's queue (what after() does is tested below)",
                gone.contains("after(view, WebContext::gone, gone, App.MAIN::post);"));
        int warn = gone.indexOf("Crashes.warn(");
        assertTrue("noted for crash reports, saying which way it went", warn >= 0 && gone.indexOf("detail.didCrash()", warn) > warn);
        // Freed: off the screen and destroyed, nothing else asked of a page whose renderer is gone.
        String free = Sources.method(Sources.main("WebContext"), "    static void gone(");
        assertTrue(free.contains("unparent(w)") && free.contains("w.destroy()"));
        assertFalse(free.contains("loadUrl") || free.contains("stopLoading"));
        assertTrue(Sources.method(Sources.main("WebContext"), "    static void unparent(").contains(".removeView(w)"));
    }

    /** A stand-in for the main thread's queue: what's posted runs only when it's run. */
    private static final class Queue {
        final List<Runnable> posted = new ArrayList<>();

        void runAll() {
            List<Runnable> now = new ArrayList<>(posted);
            posted.clear();
            for (Runnable r : now) r.run();
        }
    }

    @Test
    public void thePageIsFreedAtOnceButItsOwnerHearsOfItOnlyFromTheQueue() {
        List<String> freed = new ArrayList<>(), told = new ArrayList<>();
        Queue main = new Queue();
        RewindWebClient.after("player", freed::add, told::add, main.posted::add);
        assertEquals("freed at once", List.of("player"), freed);
        assertTrue("its owner doesn't carry on (a new page, loading) while the renderer's loss is still being told", told.isEmpty());
        assertEquals(1, main.posted.size());
        main.runAll();
        assertEquals("then it hears of that page", List.of("player"), told);
        assertEquals("freed only once", 1, freed.size());
    }

    @Test
    public void everyPageOfTheSharedRendererIsFreedBeforeAnyOwnerCarriesOn() {
        // Since Android 8 one renderer serves all of an app's pages: each of them is told of its loss, one after another.
        List<String> events = new ArrayList<>();
        Queue main = new Queue();
        for (String page : new String[]{"player", "chat", "replay chat"})
            RewindWebClient.after(page, p -> events.add("freed " + p), p -> events.add("told " + p), main.posted::add);
        assertEquals(List.of("freed player", "freed chat", "freed replay chat"), events);
        main.runAll();
        assertEquals(List.of("freed player", "freed chat", "freed replay chat", "told player", "told chat", "told replay chat"), events);
    }

    @Test
    public void aPageNobodyOwnsIsJustFreed() {
        List<String> freed = new ArrayList<>();
        Queue main = new Queue();
        RewindWebClient.after("cache page", freed::add, null, main.posted::add);
        assertEquals(List.of("cache page"), freed);
        assertTrue("nothing to post", main.posted.isEmpty());
    }

    @Test
    public void anOwnerThatFailsToCarryOnDoesntTakeTheAppDown() throws Exception {
        // Posted, an exception would end the app on the main thread: it's caught there and noted instead.
        // (Crashes.warn needs Android, so this one is read from the source.)
        String after = Sources.method(Sources.main("RewindWebClient"), "    static <P> void after(");
        int post = after.indexOf("later.accept(() -> {"), tryAt = after.indexOf("try {", post), call = after.indexOf("gone.accept(page);", tryAt);
        assertTrue("the owner is called inside the posted part, in a try", post >= 0 && tryAt > post && call > tryAt);
        assertTrue(after.indexOf("catch (RuntimeException e)", call) > call && after.indexOf("Crashes.warn(", call) > call);
    }

    // ---------------- pages kept for later ----------------

    @Test
    public void aKeptTwitchPlayerWhosePageWentIsNotHandedOutAgain() throws Exception {
        String warm = Sources.main("TwitchWarm");
        assertTrue("a kept page hears of it", Sources.method(warm, "    static boolean keep(").contains("setWebViewClient(new RewindWebClient(TwitchWarm::gone))"));
        String gone = Sources.method(warm, "    static void gone(");
        assertTrue(gone.contains("if (w != kept) return;"));
        assertTrue("no longer kept, so take() has nothing to hand out", gone.contains("kept = null;"));
        assertTrue(gone.contains("removeCallbacks(expire)"));
        assertTrue("take() hands out only what's kept", Sources.method(warm, "    static WebView take(").contains("if (w == null) return null;"));
    }

    @Test
    public void aRecordingLoadedAheadWhosePageWentIsNotTakenOver() throws Exception {
        String ready = Sources.main("TwitchReady");
        String gone = Sources.method(ready, "    static void gone(");
        assertTrue(gone.contains("if (w != web) return;"));
        assertTrue("nothing loaded ahead: take() and has() say so", gone.contains("web = null;") && gone.contains("forget();"));
        assertTrue(Sources.method(ready, "    static WebView take(").contains("if (web == null"));
    }

    // ---------------- each page's owner carries on ----------------

    @Test
    public void aPlayerWhosePageWentLoadsAgainOrWaitsForPlay() {
        // afterGone(livePaused, pastPaused, resumed); livePaused and pastPaused can't both be (one's live, one's a video)
        assertEquals("paused live: play loads it again", WebStream.GONE_WAITS_FOR_PLAY, WebStream.afterGone(true, false, true));
        assertEquals("paused live, screen away: still waits for play", WebStream.GONE_WAITS_FOR_PLAY, WebStream.afterGone(true, false, false));
        assertEquals("a live pause wins", WebStream.GONE_WAITS_FOR_PLAY, WebStream.afterGone(true, true, true));
        assertEquals(WebStream.GONE_WAITS_FOR_PLAY, WebStream.afterGone(true, true, false));
        assertEquals("playing: loads again where it was, now", WebStream.GONE_LOADS_NOW, WebStream.afterGone(false, false, true));
        assertEquals("a past video you paused: loads again where it was, and stays paused",
                WebStream.GONE_LOADS_PAUSED, WebStream.afterGone(false, true, true));
        assertEquals("screen away: loads again when it's back", WebStream.GONE_LOADS_ON_RESUME, WebStream.afterGone(false, false, false));
        assertEquals("paused and away: when it's back too", WebStream.GONE_LOADS_ON_RESUME, WebStream.afterGone(false, true, false));
        int[] all = {WebStream.GONE_WAITS_FOR_PLAY, WebStream.GONE_LOADS_NOW, WebStream.GONE_LOADS_ON_RESUME, WebStream.GONE_LOADS_PAUSED};
        for (int i = 0; i < all.length; i++)
            for (int j = i + 1; j < all.length; j++) assertNotEquals("each way is its own", all[i], all[j]);
    }

    @Test
    public void backAfterItsPageWentAPastVideoPlaysOnOrWaitsAsAfterAnyReturn() {
        // On return, the page that went while away loads as afterGone(false, !resumesPlaying(), true) says, the same
        // choice a normal return makes (StreamView.resumeDue): playing and back soon, it plays; else it waits for you.
        long away = 1_000_000L;
        int soon = WebStream.afterGone(false, !StreamView.resumeDue(true, away + 60_000, away), true);
        assertEquals("was playing, back within a minute: plays on", WebStream.GONE_LOADS_NOW, soon);
        int late = WebStream.afterGone(false, !StreamView.resumeDue(true, away + StreamView.RESUME_WITHIN_MS + 1, away), true);
        assertEquals("was playing, away too long: loads there and waits for you", WebStream.GONE_LOADS_PAUSED, late);
        int paused = WebStream.afterGone(false, !StreamView.resumeDue(false, away + 1000, away), true);
        assertEquals("paused when it went away: stays paused", WebStream.GONE_LOADS_PAUSED, paused);
    }

    @Test
    public void thePlayerGetsANewPageInTheSamePlaceAndRecoversAsAfterAStall() throws Exception {
        String ws = Sources.main("WebStream");
        String gone = Sources.method(ws, "    private void playerGone(");
        assertTrue("only its own page, while it's open", gone.contains("if (isFinishing() || dead != web) return;"));
        assertTrue("a new page", gone.contains("web = TwitchWarm.make(a);"));
        assertTrue("where the old one was", gone.contains("show(web, dead.getLayoutParams());"));
        assertTrue("its live chat sits beside the new one", gone.contains("liveChat.video(web)"));
        assertTrue("paused: a past video you paused (paused live is livePaused)",
                Sources.method(ws, "    private void carryOnAfterGone() {").contains("carryOnAfterGone(afterGone(livePaused, video != null && userPaused, resumed));"));
        String carry = Sources.method(ws, "    private void carryOnAfterGone(int how) {");
        assertTrue("loads again as after a stall", carry.contains("case GONE_LOADS_NOW:\n                recover();"));
        int pausedCase = carry.indexOf("case GONE_LOADS_PAUSED:"), reload = carry.indexOf("recover();", pausedCase);
        int hold = carry.indexOf("userPaused = true;", reload), first = carry.indexOf("holdFirstFrame(true);", reload);
        assertTrue("loads again (which plays), then paused as while loading: to its first picture, then stops",
                pausedCase >= 0 && reload > pausedCase && hold > reload && first > reload && carry.indexOf("break;", reload) > Math.max(hold, first));
        assertTrue("paused live: as after its page was let go for memory", carry.contains("liveGone = true;"));
        assertTrue(carry.contains("recoverOnResume = true;"));
        String resume = Sources.method(ws, "    void resume() {");
        int at = resume.indexOf("if (recoverOnResume) {");
        assertTrue("resume() loads it again, playing on or waiting as a normal return does (resumesPlaying)", at >= 0
                && resume.indexOf("carryOnAfterGone(afterGone(livePaused, video != null && !resumesPlaying(), true));", at) > at);
        // Until playerGone runs (posted), the dead page isn't handed to TwitchWarm should the screen close meanwhile.
        String show = Sources.method(ws, "    private void show(WebView w");
        int seen = show.indexOf("public boolean onRenderProcessGone(");
        assertTrue(seen >= 0 && show.indexOf("embedUp = false;", seen) > seen && show.indexOf("return super.onRenderProcessGone(view, detail);", seen) > seen);
        assertTrue("TwitchWarm keeps only a player whose embed is up",
                Sources.method(ws, "    void release() {").contains("embedUp && everPlayed"));
        // A live pause carries on through endPause, which loads a page let go again.
        String end = Sources.method(ws, "    private void endPause() {");
        assertTrue(end.contains("if (!liveGone) return;") && end.indexOf("recover();") > end.indexOf("if (!liveGone) return;"));
    }

    @Test
    public void theReplayChatPageWhosePageWentIsDroppedAndTheVideoGetsItsRoomBack() throws Exception {
        String ws = Sources.main("WebStream");
        assertTrue(Sources.method(ws, "    private void setupYtChat(String url) {").contains("setWebViewClient(new RewindWebClient(this::ytChatGone))"));
        String gone = Sources.method(ws, "    private void ytChatGone(");
        assertTrue(gone.contains("if (dead != ytChat) return;") && gone.contains("forgetYtChat();"));
        gone = Sources.method(ws, "    private void forgetYtChat() {"); // shared with a page let go when its chat isn't wanted
        assertTrue(gone.contains("ytChat = null;") && gone.contains("ytChatOk = false;"));
        assertTrue("its feed into the merged chat goes", gone.contains("feedYtChat();"));
        assertTrue("the video fills its width again", gone.contains("ChatLayout.noChatBeside(web);"));
        assertTrue("the bar too", gone.contains("barClearOfChat(false);"));
    }

    @Test
    public void liveChatCarriesOnInANewPage() throws Exception {
        String lc = Sources.main("LiveChat");
        assertTrue(Sources.method(lc, "    private void makePage() {").contains("setWebViewClient(new RewindWebClient(this::pageGone) {"));
        String gone = Sources.method(lc, "    private void pageGone(");
        assertTrue(gone.contains("if (dead != web) return;"));
        int freed = gone.indexOf("web = null;"), again = gone.indexOf("show(currentChannel, here);");
        assertTrue("forgets the page, then starts the chat again (show() makes a new one)", freed >= 0 && again > freed);
        assertTrue("stopped first, or show() would keep the running reader", gone.indexOf("stopIrc();") > freed && gone.indexOf("stopIrc();") < again);
        assertTrue("show() makes the page when it's missing", Sources.method(lc, "    void show(Channel c, boolean here) {").contains("makePage();"));
    }

    @Test
    public void oneOffPagesEndTheirWorkAsTheirOwnFailureDoes() throws Exception {
        String login = Sources.main("TwitchPlayerLogin");
        int client = login.indexOf("new RewindWebClient(dead -> {");
        assertTrue(client >= 0);
        String onGone = login.substring(client, login.indexOf("}) {", client));
        assertTrue("the sign-in closes", onGone.contains("web = null;") && onGone.contains("finish();"));
        assertTrue("its loading pill goes", onGone.contains("end(\"page\")"));

        String vaughn = Sources.main("VaughnWeb");
        client = vaughn.indexOf("new RewindWebClient(dead -> {");
        assertTrue(client >= 0);
        onGone = vaughn.substring(client, vaughn.indexOf("}) {", client));
        assertTrue("the wait ends with no names", onGone.contains("done.countDown();"));
        assertTrue("and the freed page isn't destroyed again", onGone.contains("holder.compareAndSet(dead, null);"));

        String cache = Sources.main("CacheLimit");
        assertEquals("one page for emptying the web cache, shared by both callers", 1, Sources.count(cache, "new android.webkit.WebView("));
        assertEquals("its declaration and its two calls (trimming, and clearing it all)", 3, Sources.count(cache, "clearWebCache()"));
        assertTrue(Sources.method(cache, "    private static boolean clearWebCache() {").contains("setWebViewClient(new RewindWebClient())"));
    }

    @Test public void aPageWhoseRendererWentIsRememberedUntilItIsDropped() {
        Object page = new Object(), other = new Object();
        assertFalse(WebContext.isGone(page));
        WebContext.markGone(page);
        assertTrue("asked again before its owner heard: gone", WebContext.isGone(page));
        assertFalse("another page isn't", WebContext.isGone(other));
        assertFalse(WebContext.isGone(null));
    }

    @Test public void theKeptTwitchPagesAreNotHandedOutOnceTheirRendererWent() throws Exception {
        String warm = Sources.method(Sources.main("TwitchWarm.java"), "static WebView take(Activity a)");
        assertTrue(warm.contains("if (WebContext.isGone(w)) return null;"));
        String ready = Sources.main("TwitchReady.java");
        String take = Sources.method(ready, "static WebView take(Activity a, Video v)");
        assertTrue(take.indexOf("WebContext.isGone(web)") < take.indexOf("WebView w = web;"));
        assertTrue("and not said to be ready", Sources.method(ready, "static boolean has(").contains("WebContext.isGone(web)"));
        assertTrue("the freeing marks it", Sources.method(Sources.main("WebContext.java"), "static void gone(android.webkit.WebView w)").contains("markGone(w);"));
    }

    /** A page that keeps going was loaded again for good, several of them at once: after three in a row it says so, and they take turns. */
    @Test
    public void aPageThatKeepsGoingIsLeftAfterThree() throws Exception {
        long now = 5_000_000;
        int n = WebStream.lostInARow(0, 0, now);
        assertEquals("the first", 1, n);
        for (int i = 0; i < WebStream.MOST_LOST; i++) n = WebStream.lostInARow(n, now, now += 20_000);
        assertEquals("the fourth, each soon after the other", 4, n);
        assertTrue(n > WebStream.MOST_LOST);
        assertEquals("one it played a while before", 1, WebStream.lostInARow(n, now, now + WebStream.LOST_APART_MS));
        StreamView.Stall stall = new StreamView.Stall(now);
        stall.gaveUp();
        assertTrue("OK tries again", stall.stopped());
        assertFalse("nothing reloads it meanwhile", stall.due(now + 600_000, 1, 1));
        assertFalse("nor says it twice", stall.spent(now + 600_000, 1, 1));
        stall.again(now);
        assertFalse(stall.stopped());
        ScreensTest.inOrder(Sources.method(Sources.main("WebStream"), "    private void playerGone("), "if (lost > MOST_LOST && resumed && !livePaused) {", "stall.gaveUp();", "stopped();", "return;",
                "loadsFrom = now + wait + MultiView.WEB_STAGGER_MS;", "waitsToLoad = wait > 0;", "if (wait == 0) carryOnAfterGone();", "if (resumed && !livePaused) loadingCover();",
                "if (released || web != mine) return;", "waitsToLoad = false;", "if (load == loadGeneration) carryOnAfterGone();");
        assertTrue("one still waiting for its turn did nothing wrong", Sources.main("WebStream").contains("if (!waitsToLoad) lost = lostInARow(lost, lostAt, now);"));
        ScreensTest.inOrder(Sources.method(Sources.main("WebStream"), "    private void startAfresh() {"), "tryStalledAgain();", "lost = 0;");
        assertEquals("however you load it again", 1, Sources.count(Sources.main("WebStream"), "tryStalledAgain();"));
    }
}

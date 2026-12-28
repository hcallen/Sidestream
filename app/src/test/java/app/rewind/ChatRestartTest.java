package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/**
 * Live chat stopped and started again, or read by a slow TV, loses no line and leaves no connection behind: what was
 * read shows even when its reader is gone, a late answer is still taken, and only the running reader's connection counts.
 */
public class ChatRestartTest {
    /** A chat page that, as the real one does, gives each line once: to the read that marks it. */
    private static final class Page {
        final List<String> unread = new ArrayList<>();
        final List<Consumer<String>> asked = new ArrayList<>();

        /** The read under way at last runs and answers. */
        void answer(int read) {
            String lines = String.join(",", unread);
            unread.clear();
            asked.get(read).accept(lines);
        }
    }

    /** A read answered after its wait was over marked its lines on the page: they're taken from the late answer, not lost. */
    @Test
    public void aLateAnswerFromThePageIsStillTaken() throws Exception {
        Page page = new Page();
        LiveChat.PageReads reads = new LiveChat.PageReads();
        page.unread.addAll(Arrays.asList("a", "b"));
        assertNull("the TV is busy", reads.next(page.asked::add, 1));
        assertNull(reads.next(page.asked::add, 1));
        assertEquals("not asked again beside the one under way", 1, page.asked.size());
        page.answer(0);
        assertEquals("a,b", reads.next(page.asked::add, 1));
        // from here on as usual: each asks, and takes its own answer
        page.unread.add("c");
        assertEquals("c", reads.next(r -> {
            page.asked.add(r);
            page.answer(1);
        }, 1000));
        assertEquals(2, page.asked.size());
    }

    /** A read that never answers (its page went) doesn't stop chat; if it answers after all, that isn't lost either. */
    @Test
    public void aLostReadIsMadeAgain() throws Exception {
        Page page = new Page();
        LiveChat.PageReads reads = new LiveChat.PageReads();
        for (int i = 0; i < LiveChat.PageReads.LOST_AFTER; i++) assertNull(reads.next(page.asked::add, 1));
        assertEquals(1, page.asked.size());
        assertNull(reads.next(page.asked::add, 1));
        assertEquals("asked again", 2, page.asked.size());
        page.unread.add("a");
        page.answer(0);
        page.unread.add("b");
        page.answer(1);
        assertEquals("a", reads.next(page.asked::add, 1));
        assertEquals("b", reads.next(page.asked::add, 1));
        assertEquals(2, page.asked.size());
        // the second is lost, the third answers: the second isn't waited for any more
        for (int i = 0; i <= LiveChat.PageReads.LOST_AFTER; i++) assertNull(reads.next(page.asked::add, 1));
        assertEquals(4, page.asked.size());
        page.unread.add("c");
        page.answer(3);
        assertEquals("c", reads.next(page.asked::add, 1));
        assertNull(reads.next(page.asked::add, 1));
        assertEquals(5, page.asked.size());
    }

    @Test
    public void youTubeIsReadThroughThem() throws Exception {
        String run = Sources.method(Sources.main("LiveChat"), "    private void runYouTube(Channel c0, int myGen) {");
        ScreensTest.inOrder(run, "PageReads reads = new PageReads();", "main.post(load);\n                    reads = new PageReads();",
                "res = reads.next(answer -> main.post(() -> {", "web.evaluateJavascript(ytRead(joining, lines), answer::accept);");
        assertFalse(run.contains("CountDownLatch"));
    }

    /** Each waiting line shows once: at its moment, or with all the others, in their order, when chat starts again. */
    @Test
    public void waitingLinesShowOnceInOrder() {
        LiveChat.Waiting<String> w = new LiveChat.Waiting<>();
        for (String s : Arrays.asList("a", "b", "c")) assertTrue(w.add(s, () -> true));
        assertTrue("its moment came", w.take("a"));
        assertFalse(w.take("a"));
        assertEquals(Arrays.asList("b", "c"), w.takeAll());
        assertFalse("shown already: not at its moment too", w.take("b"));
        assertFalse("its reader was stopped: shown now, it doesn't wait", w.add("d", () -> false));
        assertEquals(Collections.emptyList(), w.takeAll());
    }

    /**
     * The same chat started again keeps what was read (it's marked seen, so it wouldn't be read again): lines are
     * dropped only for another chat, and those still waiting show before the new reader's first.
     */
    @Test
    public void theSameChatStartedAgainKeepsWhatWasRead() throws Exception {
        String live = Sources.main("LiveChat");
        String post = live.substring(live.indexOf("render.execute(() -> {", live.indexOf("    private void post(String user,")), live.indexOf("static final class Waiting<T>"));
        assertEquals("on the render thread, as it's kept, and as it shows", 3, Sources.count(post, "myGen < chatGen"));
        assertEquals("a stopped reader's line only doesn't wait", 1, Sources.count(post, "myGen == gen"));
        assertFalse(post.contains("myGen != gen"));
        ScreensTest.inOrder(post, "waiting.add(show, () -> myGen == gen)", "main.postAtTime(() -> {", "if (waiting.take(show)) show.run();", "else main.post(show);");
        ScreensTest.inOrder(Sources.method(live, "    void show(Channel c, boolean here) {"), "final int g = nextGen();",
                "if (c == null || !sk.equals(ircLogin)) {", "chatGen = g;", "waiting.takeAll();", "held.clear();");
        assertEquals("nowhere else", 1, Sources.count(live, "chatGen = "));
        // Another chat is marked before its stats start over: a line of the one before still being drawn isn't counted in them.
        ScreensTest.inOrder(Sources.method(live, "    void show(Channel c, boolean here) {"), "chatGen = g;", "stats.reset(c.service, false);");
        // Switched off, the lines that waited go in first: one being drawn just then would land above them.
        ScreensTest.inOrder(Sources.method(live, "    private void off() {"), "stopIrc();", "showWaiting();", "setVisible(false);");
        assertEquals("every way show() stops chat", 3, Sources.count(Sources.method(live, "    void show(Channel c, boolean here) {"), "off();"));
        ScreensTest.inOrder(Sources.method(live, "    private void startNative(String key, Runnable loop) {"), "if (!key.equals(ircLogin)) {",
                "} else showWaiting();", "ircThread.start();");
        ScreensTest.inOrder(Sources.method(live, "    private void drawHeld("), "showWaiting();", "nativePanel.addHeld(");
        ScreensTest.inOrder(Sources.method(live, "    private void startKick(Channel c, int myGen) {"), "kickDue = 0;", "startNative(");
        assertTrue("one a moderator removed meanwhile is marked too", Sources.method(live, "    private void parseRemoval(String line, int myGen) {")
                .contains("main.post(() -> {\n            if (myGen < chatGen) return;"));
    }

    /** A reader stopped while still connecting can't put its connection in place of the new reader's. */
    @Test
    public void onlyTheRunningReadersConnectionIsHeld() {
        LiveChat.Connection held = new LiveChat.Connection();
        AutoCloseable old = () -> { }, now = () -> { };
        assertTrue(held.hold(now, () -> true)); // the new one connects first
        assertFalse(held.hold(old, () -> false)); // the old one after it
        held.letGo(old); // and ends
        assertSame("closed as chat stops", now, held.take());
        assertNull(held.take());
        assertTrue(held.hold(now, () -> true));
        held.letGo(now);
        assertNull("its reader closed it", held.take());
        LiveChat.Connection.close(null);
        LiveChat.Connection.close(() -> {
            throw new java.io.IOException("gone already");
        });
    }

    /** Twitch, Vaughn and Rumble alike: held right after connecting, else closed; and only an answer makes the next wait short again. */
    @Test
    public void everyReaderHoldsItAndCountsAnAnswerAsWorking() throws Exception {
        String live = Sources.main("LiveChat");
        String twitch = Sources.method(live, "    private void runIrc(String login, int myGen) {"),
                vaughn = Sources.method(live, "    private void runVaughn(Channel c0, int myGen) {"),
                rumble = Sources.method(live, "    private void runRumble(Channel c0, int myGen) {");
        ScreensTest.inOrder(twitch, "sock = WebSocketLite.tls(", "if (!connection.hold(sock, () -> reading(myGen))) break;", "line = in.readLine();",
                "quiet.heard();", "backoff.worked();", "Connection.close(sock);", "connection.letGo(sock);");
        ScreensTest.inOrder(vaughn, "ws = new WebSocketLite(", "if (!connection.hold(ws, () -> reading(myGen))) break;", "ws.receiveOrQuiet();",
                "backoff.worked();", "ws.close();", "connection.letGo(ws);");
        ScreensTest.inOrder(rumble, "Http.openFeed(", "if (!connection.hold(open, () -> reading(myGen))) break;", "in.readLine()",
                "backoff.worked();", "Connection.close(open);", "connection.letGo(open);");
        for (String run : new String[]{twitch, vaughn, rumble}) assertEquals(1, Sources.count(run, "backoff.worked()"));
        assertTrue(Sources.method(live, "    private void stopIrc() {").contains("connection.take()"));
        assertTrue(Sources.method(live, "    private boolean reading(int myGen) {").contains("return ircActive && myGen == gen;"));
    }

    /** After a seek, what was being read for the moment before stops at the next step, so the new moment's chat isn't behind it. */
    @Test
    public void aSeekStopsTheReplaysOldReading() throws Exception {
        String panel = Sources.main("ChatPanel");
        ScreensTest.inOrder(Sources.method(panel, "    private void fetch() {"), "io.execute(() -> {\n            if (gen != generation) return;",
                "got = source.after(from);", "if (gen != generation) return;", "Emotes.awaitLists(",
                "for (ChatSource.Message m : got) {\n                    if (gen != generation) return;", "m.rendered = rendered(", "main.post(() -> {");
        ScreensTest.inOrder(Sources.method(panel, "    private void picturesAhead() {"), "for (ChatSource.Message m : light) {\n                    if (gen != generation) return;",
                "Emotes.again(");
        // the one stopped leaves nothing waiting: starting over already said none is under way
        ScreensTest.inOrder(Sources.method(panel, "    private void reset(long from) {"), "generation++;", "fetching = false;");
    }

    /** A WebSocket's traffic is counted where it's read, not again by those who use it. */
    @Test
    public void webSocketTrafficIsCountedOnce() throws Exception {
        assertEquals(1, Sources.count(Sources.main("WebSocketLite"), "Stats.chatBytes("));
        for (String f : new String[]{"Raids", "KickSupport"}) {
            String s = Sources.main(f);
            assertTrue(f, s.contains("new WebSocketLite("));
            assertFalse(f, s.contains("Stats.chatBytes("));
        }
    }
}

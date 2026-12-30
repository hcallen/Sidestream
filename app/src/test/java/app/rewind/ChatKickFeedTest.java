package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * Kick's live chat comes pushed over the feed Kick's own site listens to (as each message is said), not by reading its
 * chat list over and over: the list is read on joining, when the feed connects anew, and now and then to catch what
 * the feed missed. Each line shows once, whichever way it came; when the feed drops or misses lines, the list is read
 * as often as before.
 */
public class ChatKickFeedTest {
    /** A chat message as Kick's feed sends it: the event, its data as a JSON string, and the channel. */
    private static final String FRAME = "{\"event\":\"App\\\\Events\\\\ChatMessageEvent\",\"data\":\"{\\\"id\\\":\\\"5d1e-77\\\",\\\"chatroom_id\\\":123,"
            + "\\\"content\\\":\\\"hello [emote:37226:KEKW]\\\",\\\"type\\\":\\\"message\\\",\\\"created_at\\\":\\\"2027-01-15T08:00:01+00:00\\\","
            + "\\\"sender\\\":{\\\"id\\\":42,\\\"username\\\":\\\"Comet_Kid\\\",\\\"slug\\\":\\\"comet-kid\\\",\\\"identity\\\":{\\\"color\\\":\\\"#75FD46\\\","
            + "\\\"badges\\\":[]}},\\\"metadata\\\":{\\\"message_ref\\\":\\\"1\\\"}}\",\"channel\":\"chatrooms.123.v2\"}";

    @Test
    public void aPushedMessageReadsAsTheListsDo() {
        JSONObject o = KickSupport.frame(FRAME);
        JSONObject m = KickSupport.chatMessage(J.str(o, "event"), o.opt("data"));
        assertNotNull(m);
        ChatSource.Message x = KickProvider.chatLine(m);
        assertEquals("5d1e-77", x.id);
        assertEquals("Comet_Kid", x.user);
        assertEquals("hello KEKW", x.text);
        assertEquals(J.utc("2027-01-15T08:00:01Z"), x.at);
        assertEquals(2, x.parts.size()); // the words, and the emote as a picture
        assertTrue(x.parts.get(1).emote());
        // already read (an object): the same
        assertNotNull(KickSupport.chatMessage("App\\Events\\ChatMessageEvent", m));
    }

    /** Anything else, or a message it can't read, isn't shown from the feed: the list, read now and then, has it then. */
    @Test
    public void whatIsntAMessageIsLeftToTheList() {
        assertNull(KickSupport.chatMessage("App\\Events\\SubscriptionEvent", "{\"id\":\"1\",\"sender\":{}}"));
        assertNull(KickSupport.chatMessage("App\\Events\\ChatMessageEvent", "not json"));
        assertNull("no id", KickSupport.chatMessage("App\\Events\\ChatMessageEvent", "{\"content\":\"hi\",\"sender\":{\"username\":\"a\"}}"));
        assertNull("no sender", KickSupport.chatMessage("App\\Events\\ChatMessageEvent", "{\"id\":\"1\",\"content\":\"hi\"}"));
        assertNull("not a chat message event", KickSupport.chatMessage("App\\Events\\NotChatMessageEvent", "{\"id\":\"1\",\"sender\":{}}"));
        // a renewal shared in chat is still counted once as support, and not shown twice as a chat line
        String shared = "{\"id\":\"c1\",\"type\":\"celebration\",\"content\":\"hi\",\"sender\":{\"username\":\"Demo\"},"
                + "\"metadata\":{\"celebration\":{\"type\":\"subscription_renewed\",\"total_months\":3}}}";
        JSONObject m = KickSupport.chatMessage("App\\Events\\ChatMessageEvent", shared);
        assertNotNull(m);
        assertNull(KickProvider.chatLine(m));
        assertEquals(KickSupport.Kind.RESUB, KickSupport.parse("App\\Events\\ChatMessageEvent", m).kind);
    }

    private static JSONObject line(String id, String at) throws Exception {
        return new JSONObject().put("id", id).put("created_at", at);
    }

    private static List<String> ids(List<JSONObject> l) {
        List<String> out = new ArrayList<>();
        for (JSONObject o : l) out.add(o.optString("id"));
        return out;
    }

    /** On joining, the list's last lines and those the feed brought meanwhile: each once, in the order they were said. */
    @Test
    public void joiningMergesBothOnceInOrder() throws Exception {
        List<JSONObject> listed = Arrays.asList(line("a", "2027-01-15T08:00:00Z"), line("b", "2027-01-15T08:00:02Z"));
        JSONObject pushedB = line("b", "2027-01-15T08:00:02+00:00");
        List<JSONObject> pushed = Arrays.asList(line("c", "2027-01-15T08:00:01+00:00"), pushedB, line("d", "2027-01-15T08:00:03+00:00"));
        List<JSONObject> all = LiveChat.kickJoin(listed, pushed);
        assertEquals(Arrays.asList("a", "c", "b", "d"), ids(all));
        assertTrue("the list's own copy", all.get(2) == listed.get(1));
        assertTrue(LiveChat.kickJoin(listed, Collections.emptyList()) == listed);
    }

    /** A chat of lines 1..newest, served 25 at a time, newest first; line i said at second i. */
    private static final class Chat implements LiveChat.KickPages {
        final int newest;
        int reads;

        Chat(int newest) {
            this.newest = newest;
        }

        @Override
        public JSONObject read(String cursor) throws Exception {
            reads++;
            int top = cursor.isEmpty() ? newest : Integer.parseInt(cursor);
            JSONArray a = new JSONArray();
            for (int i = top; i > Math.max(0, top - 25); i--) a.put(line("m" + i, at(i)));
            return new JSONObject().put("data", new JSONObject().put("messages", a).put("cursor", String.valueOf(Math.max(0, top - 25))));
        }
    }

    private static String at(int i) {
        return String.format("2027-01-15T08:%02d:%02dZ", i / 60, i % 60);
    }

    /**
     * The feed brought lines 41..80 but missed 45; the list was last read whole up to line 40. Going back until a line
     * already seen would stop at the first list (its lines came over the feed) and lose 45; going back by time finds it.
     */
    @Test
    public void aLineTheFeedMissedIsFoundEvenBehindThoseItBrought() throws Exception {
        Set<String> seen = new HashSet<>();
        for (int i = 1; i <= 80; i++) if (i != 45) seen.add("m" + i);
        List<JSONObject> bySeen = LiveChat.kickLines(new Chat(80), seen::contains, LiveChat.KICK_PAGES);
        assertFalse("the old way stops too soon", ids(bySeen).contains("m45"));
        long whole = J.utc(at(40));
        Chat chat = new Chat(80);
        List<JSONObject> byTime = LiveChat.kickLinesTo(chat, m -> J.utc(J.str(m, "created_at")) < whole, LiveChat.KICK_PAGES);
        assertTrue(ids(byTime).contains("m45"));
        assertEquals("back to where it was read whole, no further", 2, chat.reads);
    }

    private static final long WAIT = 10_000;

    @Test
    public void theListIsReadAsBeforeUntilTheFeedBringsTheChat() {
        LiveChat.KickFeed f = new LiveChat.KickFeed();
        assertFalse(f.readNow(5_000, 0, WAIT, 0));
        assertTrue(f.readNow(10_000, 0, WAIT, 0));
        assertFalse(f.trusted());
        // it connects: the list at once (what was said meanwhile), then only now and then
        assertTrue(f.readNow(10_500, 10_000, WAIT, 1));
        assertTrue("its lines wait until the list has what was said before", f.holds(1));
        assertFalse(f.trusted());
        f.read(Arrays.asList(1L, 2L)); // catching up: expected, not missed
        // the list may be up to 10 s old: read every second until it has caught up
        assertFalse(f.readNow(10_500 + LiveChat.KICK_POLL_MS - 1, 10_500, WAIT, 1));
        assertTrue(f.readNow(10_500 + LiveChat.KICK_POLL_MS, 10_500, WAIT, 1));
        assertFalse("a list kept from before it connected", f.covers(11_500, 10_499, 0, Long.MIN_VALUE));
        assertTrue(f.holds(1));
        assertTrue("one held from after", f.covers(11_600, 10_500, 0, Long.MIN_VALUE));
        assertFalse(f.holds(1));
        assertTrue(f.trusted());
        long settled = 11_600;
        assertFalse(f.readNow(settled + LiveChat.KickFeed.CHECK_MS - 1, settled, WAIT, 1));
        assertTrue(f.readNow(settled + LiveChat.KickFeed.CHECK_MS, settled, WAIT, 1));
        // it drops: read at once, and as often as before
        assertTrue(f.readNow(settled + 20_000, settled + 15_000, WAIT, 0));
        assertFalse(f.trusted());
        assertFalse(f.readNow(settled + 25_000, settled + 20_000, WAIT, 0));
        assertTrue(f.readNow(settled + 30_000, settled + 20_000, WAIT, 0));
    }

    /** Connected (and caught up), as each case starts. */
    private static LiveChat.KickFeed fed() {
        LiveChat.KickFeed f = new LiveChat.KickFeed();
        f.readNow(0, 0, WAIT, 1);
        f.read(Collections.emptyList());
        assertTrue(f.covers(LiveChat.KickFeed.SETTLE_MS, 0, 0, Long.MIN_VALUE));
        f.read(Collections.emptyList());
        return f;
    }

    /**
     * The feed's lines wait until the list reaches the first of them (or holds what Kick had after it connected), so
     * the lines said just before show first, not seconds later below newer ones; at worst, once the list surely has them.
     */
    @Test
    public void theFeedsLinesWaitForTheLinesSaidJustBefore() {
        LiveChat.KickFeed f = new LiveChat.KickFeed();
        assertFalse("no feed: nothing waits", f.holds(0));
        f.readNow(1_000, 0, WAIT, 1);
        assertTrue(f.holds(1));
        assertFalse("the list's newest is older than the first line that waits", f.covers(2_000, 0, 50_000, 50_001));
        assertTrue(f.holds(1));
        assertTrue("it has reached it", f.covers(3_000, 0, 50_001, 50_001));
        assertFalse(f.holds(1));
        assertTrue("caught up already", f.covers(3_100, 0, 0, 99_999));
        // connecting anew: they wait again; and a list that never catches up stops holding them once it surely has
        f.readNow(10_000, 3_000, WAIT, 2);
        assertTrue(f.holds(2));
        assertFalse(f.covers(10_000 + LiveChat.KickFeed.SETTLE_MS - 1, 0, 0, 1));
        assertTrue(f.covers(10_000 + LiveChat.KickFeed.SETTLE_MS, 0, 0, 1));
        assertFalse(f.holds(2));
    }

    @Test
    public void aMissedLineMeansTheListIsReadAsBefore() {
        LiveChat.KickFeed f = fed();
        f.pushed(100_000);
        f.read(Collections.emptyList());
        assertTrue(f.trusted());
        f.pushed(110_000);
        f.read(Arrays.asList(105_000L)); // older than one it brought: missed
        assertFalse(f.trusted());
        assertTrue(f.readNow(200_000, 200_000 - WAIT, WAIT, 1)); // as often as before
    }

    @Test
    public void aSilentFeedMeansTheListIsReadAsBefore() {
        LiveChat.KickFeed f = fed();
        f.read(Arrays.asList(50_000L)); // lines, and none came over the feed since the last read
        assertFalse(f.trusted());
    }

    /** A line said a moment before the list was read, not come over the feed yet, isn't taken for a missed one. */
    @Test
    public void aLineJustSaidIsNoMiss() {
        LiveChat.KickFeed f = fed();
        f.pushed(100_000);
        f.read(Arrays.asList(100_500L));
        assertTrue(f.trusted());
        f.pushed(101_000);
        f.read(Arrays.asList(101_000L - LiveChat.KickFeed.MISSED_MS + 1)); // as good as at the same time as the newest it brought
        assertTrue(f.trusted());
    }

    @Test
    public void trustedAgainOnceItBringsEveryLineForAWhile() {
        LiveChat.KickFeed f = fed();
        f.read(Arrays.asList(1L));
        assertFalse(f.trusted());
        for (int i = 1; i < LiveChat.KickFeed.CLEAN_READS; i++) {
            f.pushed(1000L * i);
            f.read(Collections.emptyList());
            assertFalse(f.trusted());
        }
        f.read(Arrays.asList(2L)); // one it missed again: counted from the start
        for (int i = 0; i < LiveChat.KickFeed.CLEAN_READS; i++) {
            f.pushed(100_000L + i);
            f.read(Collections.emptyList());
        }
        assertTrue(f.trusted());
        // connecting anew always starts trusted, once caught up from the list
        LiveChat.KickFeed g = fed();
        g.read(Arrays.asList(1L));
        assertTrue(g.readNow(5, 0, WAIT, 2));
        assertTrue(g.covers(5 + LiveChat.KickFeed.SETTLE_MS, 0, 0, Long.MIN_VALUE));
        assertTrue(g.trusted());
    }

    /** A quiet chat: reads that find nothing count too (the feed having brought a line among them), so it's trusted again. */
    @Test
    public void aQuietChatTrustsItAgainToo() {
        LiveChat.KickFeed f = fed();
        f.read(Arrays.asList(1L));
        assertFalse(f.trusted());
        f.pushed(5_000);
        f.read(Collections.emptyList());
        for (int i = 1; i < LiveChat.KickFeed.CLEAN_READS; i++) {
            assertFalse(f.trusted());
            f.read(Collections.emptyList()); // nobody said anything
        }
        assertTrue(f.trusted());
        // but reads of a chat where the feed brought nothing at all never do
        LiveChat.KickFeed g = fed();
        g.read(Arrays.asList(1L));
        for (int i = 0; i < 3 * LiveChat.KickFeed.CLEAN_READS; i++) g.read(Collections.emptyList());
        assertFalse(g.trusted());
    }

    /** Both ways mark each line seen, so a line both pushed and listed shows once; the feed's lines show at once. */
    @Test
    public void wiredInOnce() throws Exception {
        String live = Sources.main("LiveChat");
        String pushed = Sources.method(live, "    private void kickPushed(org.json.JSONObject m, String slug, int myGen, KickFeed feed) {");
        // a reader stopped meanwhile can't leave a line for the next chat; the newest wait (the list has the older ones);
        // shown after the lines still due, so either way they keep their order
        ScreensTest.inOrder(pushed, "synchronized (kickEarly) {", "if (myGen != gen) return;", "if (kickJoined != myGen || feed.holds(conn)) {",
                "kickEarly.add(m);", "kickEarly.remove(0);", "if (id.isEmpty() || !firstTime(id, myGen)) return;",
                "KickProvider.chatLine(m);", "kickNext(android.os.SystemClock.uptimeMillis()), null,", "counted(false, x.roles)");
        String next = Sources.method(live, "    private synchronized long kickNext(long at) {");
        ScreensTest.inOrder(next, "long due = kickStep(at, kickDue, kickCameAt);", "kickCameAt = at;", "kickDue = due;", "return due;");
        // the list's lines go in under the same lock, and the feed's start showing only after them; a list that can't
        // be read never stops the reader
        String run = Sources.method(live, "    private void runKick(Channel c0, int myGen, KickFeed kickFeed) {");
        ScreensTest.inOrder(run, "kickFeed.readNow(", "boolean fed = !first && kickFeed.trusted();", "synchronized (kickEarly) {",
                "kickFeed.covers(now, listAt, whole, oldest(kickEarly))", "list = kickJoin(", "if (id.isEmpty() || !firstTime(id, myGen)) continue;",
                "long at = fed ? kickNext(now) : base + spacing * n++;", "if (!first && !catchingUp && !late) kickFeed.read(unseen);",
                "if (joins) kickJoined = myGen;", "} catch (RuntimeException odd) {");
        // once the feed has brought lines, the list is read back by time (aLineTheFeedMissedIsFoundEvenBehindThoseItBrought)
        assertTrue(run.contains("kickFeed.everPushed() && to != Long.MIN_VALUE ? m -> J.utc(J.str(m, \"created_at\")) < to : m -> seen.has(J.str(m, \"id\"))"));
        String ks = Sources.main("KickSupport");
        assertTrue(ks.contains("if (lines != null && (\"chatrooms.\" + room + \".v2\").equals(J.str(o, \"channel\"))) chatFeed = ++connections;"));
        ScreensTest.inOrder(ks, "} finally {\n            chatFeed = 0;");
    }
}

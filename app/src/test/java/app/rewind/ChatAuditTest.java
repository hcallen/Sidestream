package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** What the chat audit of 2026-12-19 found, each put right: reading, pacing and counting chat. */
public class ChatAuditTest {
    private static ChatSource.Message line(String id, long at) {
        ChatSource.Message m = new ChatSource.Message();
        m.id = id;
        m.at = at;
        return m;
    }

    private static List<String> ids(List<ChatSource.Message> list) {
        List<String> out = new ArrayList<>();
        for (ChatSource.Message m : list) out.add(m.id);
        return out;
    }

    // ---------------- YouTube's live chat page ----------------

    /** A chat page that failed to load is loaded again, once per failure, waiting longer each time until one works. */
    @Test
    public void aFailedChatPageIsLoadedAgain() {
        LiveChat.PageLoad page = new LiveChat.PageLoad();
        assertEquals("still loading: left alone", -1, page.again());
        page.failed();
        assertEquals(2000, page.again());
        assertEquals("asked for once", -1, page.again());
        page.failed();
        assertEquals(4000, page.again());
        page.failed();
        page.loading(); // another chat's page since
        assertEquals(-1, page.again());
        page.worked();
        page.failed();
        assertEquals("the short wait again once it worked", 2000, page.again());
    }

    /** An empty first read isn't an empty chat: the lines that then come are still those from before joining. */
    @Test
    public void linesComingLateAreStillFromBeforeJoining() {
        boolean first = true;
        for (int empty = 1; empty <= 3; empty++) first = LiveChat.stillJoining(first, false, empty);
        assertTrue("the page was there before its lines", first);
        assertFalse("its lines came", LiveChat.stillJoining(first, true, 0));
        assertFalse("nobody had said anything", LiveChat.stillJoining(first, false, 4));
        assertFalse("joined for good", LiveChat.stillJoining(false, false, 1));
    }

    /** An answer without a result is a failed read; taken as an empty chat, old tips would count as new. */
    @Test
    public void odyseesFailedReadIsNotAnEmptyChat() throws Exception {
        try {
            OdyseeProvider.comments(new JSONObject("{\"error\":{\"message\":\"busy\"}}"));
            fail("a failed read passed for an empty chat");
        } catch (IOException expected) {
        }
        assertEquals(0, OdyseeProvider.comments(new JSONObject("{\"result\":{\"page\":1}}")).length());
        assertEquals(2, OdyseeProvider.comments(new JSONObject("{\"result\":{\"items\":[{},{}]}}")).length());
    }

    // ---------------- past streams' chat ----------------

    /** Behind the video (just opened, a busy chat, a jump), the next part is read at once, not a second later. */
    @Test
    public void aReplayBehindTheVideoCatchesUpAtOnce() {
        ChatPanel.Reader r = new ChatPanel.Reader();
        assertTrue("nothing read yet", r.startsOver(1_000_000));
        r.startAt(970_000);
        r.now = 1_000_000;
        assertTrue(r.wantsMore());
        // a busy chat: a full answer covering two seconds, far behind what's on screen
        List<ChatSource.Message> busy = new ArrayList<>();
        for (int i = 0; i < 60; i++) busy.add(line("a" + i, 970_000 + i * 30));
        assertTrue("60 lines wait, all of them late already", r.got(970_000, busy));
        assertEquals(60, r.due().size());
        // ahead now, with enough lines waiting for their moment
        List<ChatSource.Message> ahead = new ArrayList<>();
        for (int i = 0; i < 40; i++) ahead.add(line("b" + i, 1_000_100 + i * 30));
        assertFalse(r.got(r.until, ahead));
        r.now = 1_000_130;
        assertEquals("only those whose moment came", Arrays.asList("b0", "b1"), ids(r.due()));
        // a quiet chat, read well ahead
        r = new ChatPanel.Reader();
        r.startAt(1_000_000);
        r.now = 1_000_000;
        assertTrue(r.got(1_000_000, Collections.singletonList(line("c", 1_001_000))));
        assertFalse(r.got(1_020_000, Collections.<ChatSource.Message>emptyList()));
    }

    /** A jump past what was read starts over there; a chat that's only slow doesn't, however far behind it is. */
    @Test
    public void aJumpPastWhatWasReadStartsOver() {
        ChatPanel.Reader r = new ChatPanel.Reader();
        r.startAt(1_000_000);
        r.now = 1_010_000;
        r.until = 1_020_000;
        assertFalse("ten seconds on, read already", r.startsOver(1_020_000));
        assertTrue("a minute on", r.startsOver(1_070_000));
        assertTrue("back", r.startsOver(1_000_000));
        assertTrue("far", r.startsOver(1_200_000));
        r.now = 1_100_000; // failing to read for a while: the video only played on
        assertFalse(r.startsOver(1_101_000));
    }

    /** Lines that came together are spread until the next ones; joining shows them at once. Too many: the oldest only count. */
    @Test
    public void aReplaysLinesAreSpreadOut() {
        assertArrayEquals(new long[]{5000, 5250, 5500, 5750}, ChatPanel.times(4, false, 5000, 0, 1000));
        assertArrayEquals("after the last one still due", new long[]{5750, 6250}, ChatPanel.times(2, false, 5000, 5750, 1000));
        assertArrayEquals(new long[]{5000, 5000, 5000}, ChatPanel.times(3, true, 5000, 0, 1000));
        long[] many = ChatPanel.times(50, true, 5000, 0, 1000);
        assertEquals(ChatPanel.UNSHOWN, many[4]);
        assertEquals(5000, many[5]); // the panel holds 45
        assertEquals(0, ChatPanel.times(0, false, 5000, 0, 1000).length);
    }

    // ---------------- counting ----------------

    /** A part of a past stream counts once, in one viewing or two; a part jumped over still counts when it's watched. */
    @Test
    public void aPartWatchedAgainCountsOnce() throws Exception {
        ChatStats.Watched w = new ChatStats.Watched();
        for (long at = 100_000; at <= 200_000; at += 1000) assertTrue(w.first(at));
        assertTrue("shown a little late", w.first(195_000));
        w.jump();
        for (long at = 600_000; at <= 700_000; at += 1000) assertTrue(w.first(at));
        w.jump(); // back to the part in between
        assertFalse("watched before", w.first(150_000));
        assertTrue("jumped over before", w.first(300_000));
        assertTrue("asked twice about one line", w.first(300_000));
        assertFalse(w.first(650_000));
        assertTrue("past the end", w.first(701_000));
        // without being told of the jump
        assertFalse(w.first(160_000));

        JSONObject session = new JSONObject().put("parts", w.json());
        ChatStats.Watched later = new ChatStats.Watched();
        later.add(ChatStats.Watched.of(new JSONObject(session.toString())));
        assertFalse(later.first(150_000));
        assertTrue("a gap in the earlier session", later.first(250_000));
        assertEquals(100_000, w.span()[0]);
        assertEquals(701_000, w.span()[1]);
    }

    /** A session saved by an earlier version says only from where to where: all of it counts as watched, as it did. */
    @Test
    public void sessionsSavedBeforeKeepTheirMeaning() throws Exception {
        ChatStats.Watched w = new ChatStats.Watched();
        w.add(ChatStats.Watched.of(new JSONObject("{\"start\":5,\"spanFrom\":1000,\"spanTo\":9000}")));
        assertFalse(w.first(5000));
        assertTrue(w.first(9500));
        assertTrue(ChatStats.Watched.of(new JSONObject("{\"start\":5,\"end\":9}")).isEmpty());
    }

    /** The history's export says which parts were covered, not the stretch jumped over between them. */
    @Test
    public void exportLeavesOutWhatWasJumpedOver() throws Exception {
        String times = "\"start\":1765000000000,\"end\":1765000900000,\"counted\":200000,\"spanFrom\":1764000000000,\"spanTo\":1764003600000";
        assertEquals("one saved before: from where to where", 1, covered("{" + times + "}").length());
        JSONArray parts = covered("{" + times + ",\"parts\":[[1764000000000,1764000600000],[1764003000000,1764003600000]]}");
        assertEquals(2, parts.length());
        assertEquals(Clips.iso(1764000600000L), parts.getJSONObject(0).getString("to"));
        assertEquals(Clips.iso(1764003000000L), parts.getJSONObject(1).getString("from"));
    }

    private static JSONArray covered(String session) throws Exception {
        JSONObject e = new JSONObject().put("id", 1).put("streamer", "Demo").put("service", "Twitch").put("live", false).put("video", "v1")
                .put("sessions", new JSONArray().put(new JSONObject(session)));
        java.io.StringWriter out = new java.io.StringWriter();
        ChatStatsHistory.export(out, new JSONArray().put(e), x -> null);
        return new JSONObject(out.toString()).getJSONArray("streams").getJSONObject(0).getJSONObject("combined").getJSONArray("covered");
    }

    /** Notes what a past stream's page lines are counted as. */
    private static final class Counted implements Support.Counter {
        final List<String> got = new ArrayList<>();
        boolean before;

        @Override
        public boolean counts(long at) {
            return !before;
        }

        @Override
        public void message(String user, int roles, long at) {
            got.add("message " + at);
        }

        @Override
        public void emotes(List<Emotes.Part> parts) {
            got.add("emotes");
        }

        @Override
        public void notice(String kind, int viewers, String plan) {
            got.add(kind + " " + plan);
        }

        @Override
        public void bits(int n) {
            got.add("bits " + n);
        }
    }

    private static List<String> counted(String text, boolean before) {
        Counted c = new Counted();
        c.before = before;
        ChatSource.Message m = line("", 7000);
        m.user = "Demo";
        m.text = text;
        m.parts = Emotes.twitchParts(text, "");
        Support.countPageLine(c, m, Collections.singleton("cheer"));
        return c.got;
    }

    /** A sub notice, or a cheer alone, is support and not a message too, as in live chat and multi-view. */
    @Test
    public void aPagesSupportIsNotAlsoAMessage() {
        assertEquals(Arrays.asList("sub 2000"), counted("Demo subscribed at Tier 2.", false));
        assertEquals(Arrays.asList("bits 100"), counted("Cheer100", false));
        assertEquals(Arrays.asList("bits 100", "message 7000", "emotes"), counted("Cheer100 well played", false));
        assertEquals(Arrays.asList("message 7000", "emotes"), counted("well played", false));
    }

    /** A part watched again doesn't count its subs and Bits again either. */
    @Test
    public void supportWatchedAgainCountsOnce() {
        assertEquals(Collections.emptyList(), counted("Demo subscribed at Tier 2.", true));
        assertFalse(counted("Cheer100 well played", true).contains("bits 100"));
    }

    /** Live chat's time counts only while chat is read: not the hours the TV slept. */
    @Test
    public void onlyTimeChatWasReadCounts() throws Exception {
        ChatStats.Clock c = new ChatStats.Clock();
        assertEquals(0, c.total(500));
        c.run(true, 1000);
        assertEquals(4000, c.total(5000));
        c.run(true, 5000); // told twice
        c.run(false, 6000);
        assertEquals("away", 5000, c.total(9_000_000));
        c.run(false, 9_000_000);
        c.run(true, 10_000_000);
        assertEquals(5250, c.total(10_000_250));
        // told where every reader starts and stops
        String s = DriftTest.src("LiveChat.java");
        assertTrue(s.contains("ircActive = true;\n        if (stats != null) stats.reading(true);"));
        assertTrue(s.contains("ircActive = false;\n        if (stats != null) stats.reading(false);"));
    }

    /** Kicks alone are worth keeping, like any other support. */
    @Test
    public void kicksAloneAreKept() {
        Map<String, long[]> none = Collections.emptyMap();
        assertFalse(ChatStats.supported(none, 0, 0, 0, 0, 0));
        assertTrue(ChatStats.supported(none, 0, 0, 0, 500, 0));
        assertTrue(ChatStats.supported(none, 1, 0, 0, 0, 0));
        assertTrue(ChatStats.supported(Collections.singletonMap("Tips", new long[]{1, 0}), 0, 0, 0, 0, 0));
    }

    @Test
    public void shekelsAreKnown() throws Exception {
        PaidChat paid = new PaidChat();
        assertTrue(paid.add("₪20.00"));
        assertEquals("20.00", paid.json().get("ILS").toString());
    }

    // ---------------- drawing ----------------

    /** Lines on screen are styled again only for a setting that changes how they look. */
    @Test
    public void linesAreStyledAgainOnlyForAChange() {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        List<Object> was = LiveChat.styleKey(store, false);
        assertEquals(was, LiveChat.styleKey(store, false));
        assertNotEquals(was, LiveChat.styleKey(store, true));
        store.setRemovedMessages(Options.REMOVED_HIDDEN);
        List<Object> now = LiveChat.styleKey(store, false);
        assertNotEquals(was, now);
        for (String key : new String[]{"chatBadges", "chatAvatars", "streamerMentions", "hideEmoteOnly", "hideBots", "hideHiddenReplies", "showSupport"}) {
            boolean on = read(store, key);
            app.file("settings").edit().putBoolean(key, !on).apply();
            List<Object> next = LiveChat.styleKey(store, false);
            assertNotEquals(key, now, next);
            now = next;
        }
        app.file("settings").edit().putString(Store.hiddenChattersKey(Service.KICK), "somebot").apply();
        assertNotEquals(now, LiveChat.styleKey(store, false));
    }

    private static boolean read(Store s, String key) {
        switch (key) {
            case "chatBadges": return s.chatBadges();
            case "chatAvatars": return s.chatAvatars();
            case "streamerMentions": return s.streamerMentions();
            case "hideEmoteOnly": return s.hideEmoteOnly();
            case "hideBots": return s.hideBots();
            case "hideHiddenReplies": return s.hideHiddenReplies();
            default: return s.showSupport();
        }
    }

    /** A video beside no chat isn't laid out again when it already fills its width. */
    @Test
    public void theVideoIsLaidOutOnlyWhenItsRoomChanges() {
        android.view.ViewGroup.MarginLayoutParams lp = new android.view.ViewGroup.MarginLayoutParams(0, 0);
        int[] laidOut = {0};
        android.view.View video = new android.view.View(null) {
            @Override
            public android.view.ViewGroup.LayoutParams getLayoutParams() {
                return lp;
            }

            @Override
            public void setLayoutParams(android.view.ViewGroup.LayoutParams p) {
                laidOut[0]++;
            }
        };
        ChatLayout.noChatBeside(video);
        assertEquals(0, laidOut[0]);
        lp.leftMargin = 300;
        ChatLayout.noChatBeside(video);
        assertEquals(0, lp.leftMargin);
        assertEquals(1, laidOut[0]);
    }

    /** Jumping back over a part already counted: the page's lines from there came before the jump had landed, and counted again. */
    @Test
    public void linesReadDuringAJumpAreFromWhereItGoes() throws Exception {
        long minute = 60_000;
        assertEquals(1 + 10 * minute, WebStream.pageLineAt(1, 30 * minute, 10 * minute, true));
        assertEquals("to the very start", 1, WebStream.pageLineAt(1, 30 * minute, 0, true));
        assertEquals("no jump", 1 + 30 * minute, WebStream.pageLineAt(1, 30 * minute, -1, true));
        ChatStats.Watched w = new ChatStats.Watched();
        for (long at = 0; at <= 30 * minute; at += 5000) w.first(1 + at);
        w.jump();
        assertFalse(w.first(WebStream.pageLineAt(1, 30 * minute, 10 * minute, true)));
        String src = Sources.main("WebStream");
        assertTrue(Sources.method(src, "private void reloadAt(long ms)").contains("chatStats.jumped();"));
        assertTrue(src.contains("final long lineAt = pageLineAt(1);"));
    }

    /** Going on elsewhere without a word (a late line after a jump) doesn't make what lies between watched. */
    @Test
    public void aLongWayOnWithoutALineIsAPartOfItsOwn() {
        ChatStats.Watched w = new ChatStats.Watched();
        assertTrue(w.first(100_000));
        assertTrue(w.first(200_000)); // a quiet minute or so is still the same part
        assertTrue(w.first(4_000_000));
        w.jump();
        assertFalse(w.first(150_000));
        assertTrue("never watched", w.first(2_000_000));
    }
}

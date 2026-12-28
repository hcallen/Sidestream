package app.rewind;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.function.Predicate;

import static org.junit.Assert.*;

/**
 * The message a chat has pinned (Kick, Odysee, Rumble, YouTube): what each service's data says is pinned, when the
 * box at the top of chat shows, and its setting. The events are shaped as the services sent them on 2026-12-28, with
 * made-up names and words.
 */
public class PinnedMessagesTest {
    private static JSONObject json(String text) throws Exception {
        return new JSONObject(text);
    }

    // ---- Kick ----

    private static final String KICK_MESSAGE = "{\"id\":\"01a2-b3\",\"chat_id\":7,\"user_id\":9,\"content\":\"Rules: be kind\",\"type\":\"message\","
            + "\"sender\":{\"id\":9,\"slug\":\"demo-host\",\"username\":\"Demo_Host\",\"identity\":{\"color\":\"#75FD46\",\"badges\":[]}}}";

    @Test
    public void kickListAndFeedHoldThePinnedMessageTheSameWay() throws Exception {
        // the chat list: data.pinned_message
        JSONObject list = json("{\"message\":" + KICK_MESSAGE + ",\"duration\":0,\"pinned_by\":{\"id\":9,\"username\":\"Demo_Host\"}}");
        assertEquals("01a2-b3", KickProvider.pinned(list).getString("id"));
        assertEquals("Rules: be kind", KickProvider.pinned(list).getString("content"));
        // the feed's event: the same holder, sent as text
        JSONObject fed = KickProvider.pinned(KickSupport.json("{\"message\":" + KICK_MESSAGE + ",\"duration\":1200,\"pinnedBy\":{\"id\":9}}"));
        assertEquals("01a2-b3", fed.getString("id"));
        assertNull("nothing pinned: the list has no pinned_message", KickProvider.pinned(null));
        assertNull("the unpin event's data is empty", KickProvider.pinned(KickSupport.json("{}")));
        assertNull("a message without an id can't be told from the next", KickProvider.pinned(json("{\"message\":{\"content\":\"hi\"}}")));
    }

    @Test
    public void kickFeedDataIsReadAsTextOrAsAnObject() throws Exception {
        JSONObject already = json("{\"a\":1}");
        assertSame(already, KickSupport.json(already));
        assertEquals(1, KickSupport.json("{\"a\":1}").getInt("a"));
        assertNull("not JSON: skipped, nothing thrown", KickSupport.json("<html>"));
    }

    @Test
    public void kickFeedSaysWhenAMessageIsPinnedOrTakenDown() {
        assertEquals(KickSupport.PINNED, KickSupport.pinEvent("App\\Events\\PinnedMessageCreatedEvent"));
        assertEquals(KickSupport.UNPINNED, KickSupport.pinEvent("App\\Events\\PinnedMessageDeletedEvent"));
        assertEquals(KickSupport.PINNED, KickSupport.pinEvent("PinnedMessageCreatedEvent"));
        assertEquals("a chat message is not a pin", 0, KickSupport.pinEvent("App\\Events\\ChatMessageEvent"));
        assertEquals(0, KickSupport.pinEvent("App\\Events\\MessageDeletedEvent"));
    }

    /** The chat list is kept for some seconds by Kick: one made before the feed last spoke would bring back what it changed. */
    @Test
    public void kickListDoesNotBringBackWhatTheFeedJustChanged() {
        LiveChat.KickFeed f = new LiveChat.KickFeed();
        assertTrue("before the feed says anything, the list is all there is", f.pinFromList(0));
        f.pinFed(50_000);
        assertFalse("a list made 8 s before the feed's word", f.pinFromList(42_000));
        assertFalse("made at the same moment: the feed's word stands", f.pinFromList(50_000));
        assertTrue("a list made after it counts again", f.pinFromList(50_001));
        f.pinFed(90_000);
        assertFalse(f.pinFromList(60_000));
        // Kick says its copy's age in whole seconds: "3" is anything from 3 up to 4 s, so it counts as the older.
        assertEquals(100_000 - 4_000, LiveChat.kickListMadeAt(100_000, 3));
        assertEquals("a fresh list may still be a second old", 99_000, LiveChat.kickListMadeAt(100_000, 0));
        assertEquals("no age said", 99_000, LiveChat.kickListMadeAt(100_000, -1));
        f.pinFed(96_500);
        assertFalse("read 3.5 s after the feed's word, 3 s old: maybe made before it", f.pinFromList(LiveChat.kickListMadeAt(100_000, 3)));
        assertTrue(f.pinFromList(LiveChat.kickListMadeAt(100_000, 2)));
    }

    // ---- Rumble ----

    private static final String RUMBLE_PIN = "{\"id\":\"555\",\"time\":\"2026-12-28T03:00:00+00:00\",\"user_id\":\"u1\",\"text\":\"New video at 8\",\"blocks\":[]}";

    @Test
    public void rumbleSaysWhatIsPinnedOnJoiningAndWhenItChanges() throws Exception {
        JSONObject init = json("{\"messages\":[{\"id\":\"1\",\"text\":\"hi\"}],\"pinned_message\":" + RUMBLE_PIN + "}");
        assertEquals("555", LiveChat.rumblePinned("init", init).getString("id"));
        assertFalse(LiveChat.rumbleUnpins("init", init));

        JSONObject plain = json("{\"messages\":[{\"id\":\"1\",\"text\":\"hi\"}]}");
        assertNull(LiveChat.rumblePinned("init", plain));
        assertTrue("joining a chat with nothing pinned: nothing is", LiveChat.rumbleUnpins("init", plain));
        assertTrue(LiveChat.rumbleUnpins("init", null));

        // ordinary lines say nothing about pins either way: what is pinned stays
        assertNull(LiveChat.rumblePinned("messages", init));
        assertFalse(LiveChat.rumbleUnpins("messages", plain));

        assertEquals("555", LiveChat.rumblePinned("pin_message", json("{\"message\":" + RUMBLE_PIN + "}")).getString("id"));
        assertEquals("555", LiveChat.rumblePinned("pin_message", json("{\"pinned_message\":" + RUMBLE_PIN + "}")).getString("id"));
        assertFalse(LiveChat.rumbleUnpins("pin_message", json("{\"message\":" + RUMBLE_PIN + "}")));
        assertTrue(LiveChat.rumbleUnpins("unpin_message", json("{}")));
        // a newly pinned message that can't be shown: the one before it isn't pinned any more either
        assertTrue(LiveChat.rumbleUnpins("pin_message", json("{\"message\":{\"id\":\"6\",\"text\":\"\"}}")));
        assertTrue(LiveChat.rumbleUnpins("pin_message", json("{}")));

        assertNull("no words: nothing to show", LiveChat.rumblePinned("init", json("{\"pinned_message\":{\"id\":\"5\",\"text\":\"  \"}}")));
        assertNull("no id: can't be told from the next", LiveChat.rumblePinned("init", json("{\"pinned_message\":{\"text\":\"hi\"}}")));
    }

    // ---- Odysee ----

    private static JSONObject comment(String id, boolean pinned, long at, String said) throws Exception {
        return new JSONObject().put("comment_id", id).put("is_pinned", pinned).put("timestamp", at).put("comment", said).put("channel_name", "@Demo");
    }

    @Test
    public void odyseeShowsTheNewestPinnedComment() throws Exception {
        assertNull(LiveChat.odyseePinned(Collections.emptyList()));
        assertNull("none is pinned", LiveChat.odyseePinned(Arrays.asList(comment("a", false, 30, "hi"), comment("b", false, 40, "yo"))));
        assertEquals("b", LiveChat.odyseePinned(Arrays.asList(comment("a", false, 90, "hi"), comment("b", true, 40, "welcome"))).getString("comment_id"));
        // several pinned (they come first in the list, old ones too): the newest, wherever it is in the list
        assertEquals("new", LiveChat.odyseePinned(Arrays.asList(comment("old", true, 10, "rules"), comment("new", true, 70, "tonight"),
                comment("mid", true, 50, "links"), comment("x", false, 99, "hi"))).getString("comment_id"));
        assertNull("a pinned comment without words", LiveChat.odyseePinned(Collections.singletonList(comment("a", true, 5, "  "))));
        assertNull("without an id", LiveChat.odyseePinned(Collections.singletonList(comment("", true, 5, "hi"))));
        assertEquals("Demo", LiveChat.odyseeName(comment("a", true, 5, "hi")));
    }

    // ---- what a reader's word changes, and when the box shows ----

    @Test
    public void aPinIsNewsOnlyWhenItIsAnotherMessage() {
        assertTrue("the first word of a chat: something is pinned", LiveChat.pinChanged(null, "m1"));
        assertTrue("the first word of a chat: nothing is (clears a box left from before)", LiveChat.pinChanged(null, ""));
        assertFalse("said again with every read: nothing to do", LiveChat.pinChanged("m1", "m1"));
        assertFalse(LiveChat.pinChanged("", ""));
        assertTrue("another message pinned in its place", LiveChat.pinChanged("m1", "m2"));
        assertTrue("taken down", LiveChat.pinChanged("m1", ""));
    }

    @Test
    public void theBoxShowsOnlyWhileEverythingItNeedsHolds() {
        assertTrue(LiveChat.pinShows(true, true, true, true, false));
        assertFalse("the chat isn't running", LiveChat.pinShows(false, true, true, true, false));
        assertFalse("the chat's lines are off (counted for stats only)", LiveChat.pinShows(true, false, true, true, false));
        assertFalse("pinned messages are switched off", LiveChat.pinShows(true, true, false, true, false));
        assertFalse("nothing is pinned", LiveChat.pinShows(true, true, true, false, false));
        assertFalse("a hidden chatter's message stays hidden, pinned or not", LiveChat.pinShows(true, true, true, true, true));
    }

    /** The box is drawn again only when something it shows changed: each part of the key on its own makes it another. */
    @Test
    public void theBoxIsDrawnAgainOnlyWhenItsLookChanges() {
        Object message = new Object(), column = new Object();
        java.util.List<Object> key = LiveChat.pinKey(message, column, "AB", 13, false, 0xFFFFFFFF, true, true);
        assertEquals("the same look: nothing to draw", key, LiveChat.pinKey(message, column, "AB", 13, false, 0xFFFFFFFF, true, true));
        assertNotEquals("another message", key, LiveChat.pinKey(new Object(), column, "AB", 13, false, 0xFFFFFFFF, true, true));
        assertNotEquals("another column (merged or not)", key, LiveChat.pinKey(message, new Object(), "AB", 13, false, 0xFFFFFFFF, true, true));
        assertNotEquals("its stream's mark", key, LiveChat.pinKey(message, column, null, 13, false, 0xFFFFFFFF, true, true));
        assertNotEquals("text size", key, LiveChat.pinKey(message, column, "AB", 16, false, 0xFFFFFFFF, true, true));
        assertNotEquals("see-through chat", key, LiveChat.pinKey(message, column, "AB", 13, true, 0xFFFFFFFF, true, true));
        assertNotEquals("its color", key, LiveChat.pinKey(message, column, "AB", 13, false, 0xFFFFD54A, true, true));
        assertNotEquals("profile pictures", key, LiveChat.pinKey(message, column, "AB", 13, false, 0xFFFFFFFF, false, true));
        assertNotEquals("badges", key, LiveChat.pinKey(message, column, "AB", 13, false, 0xFFFFFFFF, true, false));
    }

    /** Chat's lines are cut off where the pinned box ends, wherever the column has slid to. */
    @Test
    public void linesAreCutOffUnderTheBox() {
        assertEquals("nothing pinned: the column's own top", 8, ChatLines.linesTop(8, 0, 0));
        assertEquals(8 + 120, ChatLines.linesTop(8, 120, 0));
        assertEquals("while new lines slide in (the column is scrolled), the cut stays under the box on screen", 30 + 8 + 120, ChatLines.linesTop(8, 120, 30));
    }

    /**
     * Where a pinned message is taken down or read again, in the code's own words (views can't be made here): a
     * chat's lines moving to or from the merged column, its column starting over, another chat, and a new reader.
     */
    @Test
    public void aPinNeverOutlivesItsChatOrItsColumn() throws Exception {
        String lines = Sources.main("ChatLines");
        ScreensTest.inOrder(Sources.method(lines, "    void mergeInto(ChatLines target, CharSequence mark) {"),
                "if (elsewhere) {", "pin(null);", "into = target;", "if (moved != null && (elsewhere || was != this.mark)) moved.run();");
        ScreensTest.inOrder(Sources.method(lines, "    void startOver(View keep) {"), "pin(null);", "removeAllViews();");
        ScreensTest.inOrder(Sources.method(lines, "    void pin(View v) {"), "if (pin == v) return;", "if (pin != null && at.pins != null) at.pins.removeView(pin);", "pin = v;");
        String live = Sources.main("LiveChat");
        ScreensTest.inOrder(Sources.method(live, "    void show(Channel c, boolean here) {"), "held.clear();", "setPinned(null); // the chat before's");
        ScreensTest.inOrder(Sources.method(live, "    private int nextGen() {"), "pinRead = null;", "return ++gen;");
        assertTrue("a stopped reader's word is refused", Sources.method(live, "    private void pinned(String id, String user,").contains("if (myGen != gen || !pinChanged(pinRead, id)) return;"));
        assertTrue(live.contains("nativePanel.onMoved(this::drawPin);"));
        // A setting changed (the switch, its color, a hidden chatter): the box follows at once, wherever it was changed.
        ScreensTest.inOrder(Sources.method(live, "    void applyEmoteOnly() {"), "drawPin();", "filterLines();");
    }

    /**
     * Kick reads what is pinned before any line, on joining: its words wait for the channel's emote lists as a
     * chat's first line does, or an emote in it would stay a word for as long as it is pinned.
     */
    @Test
    public void aPinsEmotesWaitForTheChannelsListsLikeAFirstLine() throws Exception {
        String live = Sources.main("LiveChat");
        assertEquals("the pinned message and a line", 2, Sources.count(live, "wordsOf(service, channelId)"));
        ScreensTest.inOrder(Sources.method(live, "    private java.util.Map<String, String> wordsOf(Service service, String channelId) {"),
                "if (!key.equals(listsFor)) {", "Emotes.awaitLists(service, channelId, FIRST_LISTS_MS);", "return Emotes.wordsNow(service, channelId);");
        assertTrue(Sources.method(live, "    private void pinned(String id, String user,").contains("Emotes.withWords(parts, wordsOf(service, channelId))"));
        // Said again with every read (Kick's list, Odysee's, YouTube's page twice a second): its words are read once.
        assertTrue(Sources.method(live, "    private void kickPin(org.json.JSONObject m, String slug, int myGen) {").contains("if (m != null && pinSaid(J.str(m, \"id\"))) return;"));
        assertEquals("Kick and Odysee", 2, Sources.count(live, "pinSaid(J.str("));
        assertEquals("and YouTube, by the id its message goes by", 1, Sources.count(live, "else if (!pinSaid(pinId)) {"));
    }

    /**
     * The pinned message stays put while the lines slide (owner, 2026-12-28: "make sure the pinned chat doesn't
     * stutter"): it is moved against the column's scroll, and the column is drawn in that same frame. Without that the
     * scroll shows a frame after the move, and the box dips with every new line (seen on a TV, 10 px).
     */
    @Test
    public void thePinnedMessageStaysPutWhileLinesSlide() throws Exception {
        String lines = Sources.main("ChatLines");
        ScreensTest.inOrder(Sources.method(lines, "    protected void onScrollChanged(int l, int t, int oldl, int oldt) {"),
                "if (pins == null) return;", "pins.setTranslationY(t);", "invalidate();");
        ScreensTest.inOrder(Sources.method(lines, "    void pin(View v) {"), "at.getOverlay().add(at.pins);", "at.pins.setTranslationY(at.getScrollY());");
        // Where it is on screen, whatever the slide: the column's scroll shifts it down by -scrollY, its move up by the same.
        for (int scrollY : new int[]{0, -1, -37, -240}) assertEquals(8 + 120, ChatLines.linesTop(8, 120, scrollY) - scrollY);
    }

    /**
     * Switched off, the pinned message goes at once, and comes back at once switched on (owner, 2026-12-28: "make
     * sure that the pinned message disappears instantly when you turn it off"): from the player's menu, from Settings
     * and from the phone page alike, for every kind of stream, without waiting for chat to move.
     */
    @Test
    public void switchedOffThePinnedMessageGoesAtOnce() throws Exception {
        // The switch is one of the settings the player watches, whoever changes it...
        assertTrue(MultiView.chatFilterKey(Store.PINNED_MESSAGES));
        String player = Sources.main("MultiView");
        ScreensTest.inOrder(player, "if (chatFilterKey(key)) {", "main.removeCallbacks(refreshFilters);", "main.post(refreshFilters);");
        assertTrue(player.contains("for (Pane pane : panes) if (pane.s != null && !pane.s.released) pane.s.refreshChatFilters();"));
        // ...the player's own menu says so itself, right in the press...
        ScreensTest.inOrder(Sources.method(Sources.main("ChatMenu"), "    private Sheet.Row switchRow("), "set.accept(!on);", "refresh(all);");
        assertTrue(Sources.method(Sources.main("ChatMenu"), "    private static void refresh(List<StreamView> all) {").contains("for (StreamView s : all) s.refreshChatFilters();"));
        // ...and both kinds of stream pass it to their live chat, which draws the pinned message as the settings are now.
        for (String stream : new String[]{"NativeStream", "WebStream"})
            assertTrue(stream, Sources.method(Sources.main(stream), "    void refreshChatFilters() {").contains("if (liveChat != null) liveChat.applyEmoteOnly();"));
        String live = Sources.main("LiveChat");
        ScreensTest.inOrder(Sources.method(live, "    void applyEmoteOnly() {"), "drawPin();", "filterLines();");
        String draw = Sources.method(live, "    private void drawPin() {");
        ScreensTest.inOrder(draw, "boolean shows = pinShows(running, lines, store.pinnedMessages(),", "if (!shows) {", "nativePanel.pin(null);", "return;");
        // Not wanted: it doesn't show, whatever else holds. Wanted again: it does, with what is still pinned.
        assertFalse(LiveChat.pinShows(true, true, false, true, false));
        assertTrue(LiveChat.pinShows(true, true, true, true, false));
    }

    // ---- the setting ----

    @Test
    public void pinnedMessagesAreOfferedWhereAChatHasThem() {
        for (Service s : Service.values())
            assertEquals(s.name(), s == Service.KICK || s == Service.ODYSEE || s == Service.RUMBLE || s == Service.YOUTUBE, s.pins());
        for (String id : new String[]{"pinnedMessages", "pinnedColor"}) {
            for (Service s : Service.values()) {
                Predicate<Service> only = one -> one == s;
                assertEquals(id + " with only " + s, s.pins(), SettingGates.offered(id, only));
            }
            assertFalse(id, SettingGates.offered(id, s -> false));
        }
        assertTrue("only Twitch says a message was removed", SettingGates.offered("removedColor", s -> s == Service.TWITCH));
        assertFalse(SettingGates.offered("removedColor", s -> s == Service.KICK));
        assertTrue("mentions are in every chat", SettingGates.offered("mentionColor", s -> false));
    }

    @Test
    public void pinnedMessagesShowUntilSwitchedOffAndSavingTheSameSavesNothing() {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        assertTrue("shown until switched off", store.pinnedMessages());
        int writes = app.file("settings").writes;
        store.setPinnedMessages(true);
        assertEquals("already so: nothing saved", writes, app.file("settings").writes);
        store.setPinnedMessages(false);
        assertEquals(writes + 1, app.file("settings").writes);
        assertFalse(new Store(app).pinnedMessages());
        assertFalse(Highlight.PINNED.on(store));
        store.setPinnedMessages(true);
        assertTrue(Highlight.PINNED.on(new Store(app)));
    }

    @Test
    public void theSettingIsBackedUpAndRedrawsChatAtOnce() {
        assertTrue(Backup.valid("settings", "pinnedMessages", "b", Boolean.FALSE));
        assertFalse("a switch, not a number", Backup.valid("settings", "pinnedMessages", "i", 1));
        assertTrue(MultiView.chatFilterKey(Store.PINNED_MESSAGES));
        assertEquals("pinnedMessages", Store.PINNED_MESSAGES);
    }

    /**
     * A pinned message read off YouTube's page goes by its element's id; should the page give it none, by who wrote it
     * and what it says, never by "", which is how a reader says nothing is pinned (review, 2026-12-28: such a message
     * would never show, and the one pinned after it would go unnoticed too).
     */
    @Test
    public void aPinnedMessageWithoutAnIdOfItsOwnStillShows() throws Exception {
        assertEquals("its own id where it has one", "pin1", LiveChat.pinId("pin1", "Ada", "[\"hello\"]"));
        String made = LiveChat.pinId("", "Ada", "[\"hello\"]");
        assertTrue(made, made.startsWith("said:") && made.length() > "said:".length());
        assertEquals("the same message read again is no news", made, LiveChat.pinId("", "Ada", "[\"hello\"]"));
        assertEquals(made, LiveChat.pinId(null, "Ada", "[\"hello\"]"));
        assertNotEquals("another message pinned after it is", made, LiveChat.pinId("", "Ada", "[\"goodbye\"]"));
        assertNotEquals("so is the same words from someone else", made, LiveChat.pinId("", "Bo", "[\"hello\"]"));
        assertTrue("the first one shows", LiveChat.pinChanged(null, made));
        assertFalse(LiveChat.pinChanged(made, made));
        String reader = Sources.method(Sources.main("LiveChat"), "    private void runYouTube(");
        ScreensTest.inOrder(reader, "String pinId = pin == null ? \"\" : pinId(J.str(pin, \"id\"), J.str(pin, \"u\"), pin.opt(\"p\"));",
                "else if (!pinSaid(pinId)) {", "else pinned(pinId, top.user, top.color, top.parts, top.badges, Service.YOUTUBE, c0.id, myGen);");
    }
}

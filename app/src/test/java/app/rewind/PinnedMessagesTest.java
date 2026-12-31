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
        // Nobody named: one name to go by in every language, translated only as it's drawn.
        I18n.use(java.util.Collections.singletonMap("Anonymous", "Anónimo"), "es");
        try {
            String nobody = LiveChat.odyseeName(new org.json.JSONObject());
            assertEquals("Anonymous", nobody);
            assertEquals("Anónimo", LiveChat.shownName(nobody, Service.ODYSEE));
            assertEquals("a chatter who picked that name", "Anonymous", LiveChat.shownName("Anonymous", Service.TWITCH));
            assertEquals("Demo", LiveChat.shownName("Demo", Service.ODYSEE));
        } finally {
            I18n.use(java.util.Collections.emptyMap(), "en");
        }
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
        assertTrue(LiveChat.pinShows(true, true, true, true, false, false));
        assertFalse("the chat isn't running", LiveChat.pinShows(false, true, true, true, false, false));
        assertFalse("the chat's lines are off (counted for stats only)", LiveChat.pinShows(true, false, true, true, false, false));
        assertFalse("pinned messages are switched off", LiveChat.pinShows(true, true, false, true, false, false));
        assertFalse("nothing is pinned", LiveChat.pinShows(true, true, true, false, false, false));
        assertFalse("a hidden chatter's message stays hidden, pinned or not", LiveChat.pinShows(true, true, true, true, true, false));
    }

    /** The box is drawn again only when something it shows changed: each part of the key on its own makes it another. */
    @Test
    public void theBoxIsDrawnAgainOnlyWhenItsLookChanges() {
        Object message = new Object(), column = new Object();
        java.util.List<Object> key = LiveChat.pinKey(message, column, "AB", 13, 0xFFFFFFFF, true, true);
        assertEquals("the same look: nothing to draw", key, LiveChat.pinKey(message, column, "AB", 13, 0xFFFFFFFF, true, true));
        assertNotEquals("another message", key, LiveChat.pinKey(new Object(), column, "AB", 13, 0xFFFFFFFF, true, true));
        assertNotEquals("another column (merged or not)", key, LiveChat.pinKey(message, new Object(), "AB", 13, 0xFFFFFFFF, true, true));
        assertNotEquals("its stream's mark", key, LiveChat.pinKey(message, column, null, 13, 0xFFFFFFFF, true, true));
        assertNotEquals("text size", key, LiveChat.pinKey(message, column, "AB", 16, 0xFFFFFFFF, true, true));
        assertNotEquals("its color", key, LiveChat.pinKey(message, column, "AB", 13, 0xFFFFD54A, true, true));
        assertNotEquals("profile pictures", key, LiveChat.pinKey(message, column, "AB", 13, 0xFFFFFFFF, false, true));
        assertNotEquals("badges", key, LiveChat.pinKey(message, column, "AB", 13, 0xFFFFFFFF, true, false));
    }

    /** On its card the stripe has the colour picked for it, and takes on the padding after the background (a view's own padding goes when one is set). */
    @Test
    public void thePinnedMessageHasACardWithAStripe() throws Exception {
        String place = Sources.method(Sources.main("LiveChat"), "    private void placePin() {");
        ScreensTest.inOrder(place, "int color = store.highlightColor(Highlight.PINNED);", "ChatLines.card(t, color);", "nativePanel.pin(t);");
        assertFalse(place.contains("ChatLines.box("));
        ScreensTest.inOrder(Sources.method(Sources.main("ChatLines"), "    static void card(View line, int color) {"), "stripe(line, color, Ui.CARD, 8, 0);", "pad(line, 11, 8, 11);");
        ScreensTest.inOrder(Sources.method(Sources.main("ChatLines"), "    private static void stripe(View line, int color, int ground, int cornersDp, int gapPx) {"),
                "ColorDrawable(color)", "ColorDrawable(ground)", "d.setLayerWidth(0, wide);", "d.setLayerInset(1, wide, gapPx, 0, gapPx);", "Ui.roundCorners(line, cornersDp);", "line.setBackground(d);");
        ScreensTest.inOrder(Sources.method(Sources.main("ChatLines"), "    void pin(View v) {"), "lp.bottomMargin = Ui.dp(getContext(), 4);", "at.pins.addView(v, lp);"); // several (merged chats) stay apart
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
        ScreensTest.inOrder(Sources.method(live, "    void show(Channel c, boolean here) {"), "held.clear();", "pinClosed.forget();", "setPinned(null, \"\"); // the chat before's");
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
        // ...the player's own menu among them: it only saves, or chat would be gone over twice for one press...
        assertFalse(Sources.main("ChatMenu").contains("refreshChatFilters"));
        // ...and both kinds of stream pass it to their live chat, which draws the pinned message as the settings are now.
        for (String stream : new String[]{"NativeStream", "WebStream"})
            assertTrue(stream, Sources.method(Sources.main(stream), "    void refreshChatFilters() {").contains("if (liveChat != null) liveChat.applyEmoteOnly();"));
        String live = Sources.main("LiveChat");
        ScreensTest.inOrder(Sources.method(live, "    void applyEmoteOnly() {"), "drawPin();", "filterLines();");
        String draw = Sources.method(live, "    private void placePin() {");
        ScreensTest.inOrder(draw, "boolean wanted = store.pinnedMessages();", "boolean shows = pinShows(running, lines, wanted,", "if (!shows) {", "nativePanel.pin(null);", "return;");
        // Not wanted: it doesn't show, whatever else holds. Wanted again: it does, with what is still pinned.
        assertFalse(LiveChat.pinShows(true, true, false, true, false, false));
        assertTrue(LiveChat.pinShows(true, true, true, true, false, false));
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
        assertTrue("mentions are in every chat", SettingGates.offered("mentionColor", s -> s == Service.VAUGHN));
        assertFalse(SettingGates.offered("mentionColor", s -> s == Service.BITCHUTE));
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
                "else if (!pinSaid(pinId)) {", "else pinned(pinId, top.user, null, top.color, top.parts, top.badges, Service.YOUTUBE, c0.id, myGen);");
    }

    // ---- hold ▲: the pinned message is closed ----

    /** One ▲ event, counting how often the hold's action ran; {@code closes}: what the action answers. */
    private static boolean up(Press.Hold k, boolean down, int repeat, long at, boolean closes, int[] ran) {
        int does = waiting(k, down, repeat, at, false, false, closes, ran);
        assertNotEquals("only a press that waits is ever handed back as pressed", Press.Hold.PRESSED, does);
        return does == Press.Hold.TAKEN;
    }

    /** The same for a press that may wait for its release ({@code wait}): what becomes of the event. */
    private static int waiting(Press.Hold k, boolean down, int repeat, long at, boolean canceled, boolean wait, boolean closes, int[] ran) {
        return k.key(down, repeat, at, canceled, true, wait, () -> {
            ran[0]++;
            return closes;
        });
    }

    /** The same, saying whether a pinned message is in view ({@code can}), which counts at the press's first down. */
    private static int began(Press.Hold k, boolean down, int repeat, long at, boolean can, boolean wait, boolean closes, int[] ran) {
        return k.key(down, repeat, at, false, can, wait, () -> { // never canceled
            ran[0]++;
            return closes;
        });
    }

    /**
     * Review, 2026-12-28: with several streams and no pinned message in view, ▲ picks the stream above at once, and
     * its chat may bring a pinned message up. A ▲ kept down to go on up through the streams mustn't close that one:
     * a hold closes only what was in view as the press began.
     */
    @Test
    public void aHoldClosesOnlyWhatWasInViewAsThePressBegan() {
        final int PASS = Press.Hold.PASS, TAKEN = Press.Hold.TAKEN;
        Press.Hold k = new Press.Hold();
        int[] ran = {0};
        assertEquals("nothing pinned in view: the press picks the stream above", PASS, began(k, true, 0, 1000, false, true, true, ran));
        assertEquals("that stream's pinned message shows now, and the press is a hold: it stays", PASS, began(k, true, 1, 1400, true, true, true, ran));
        assertEquals(PASS, began(k, true, 2, 1450, true, true, true, ran));
        assertEquals("its release too is the player's", PASS, began(k, false, 0, 1500, true, true, true, ran));
        assertEquals("nothing was closed", 0, ran[0]);
        // the next press begins with it in view: held, it closes
        assertEquals(TAKEN, began(k, true, 0, 3000, true, true, true, ran));
        assertEquals(TAKEN, began(k, true, 1, 3400, true, true, true, ran));
        assertEquals(1, ran[0]);
        assertEquals(TAKEN, began(k, false, 0, 3500, true, true, true, ran));
    }

    /**
     * A ▲ press whose later events go to a menu (it opened mid-press) is over as far as the player goes: what it had
     * begun mustn't be finished by another press, begun in a menu that then closed (review, 2026-12-28: its first
     * repeat here counted as a hold as long as the time since the old press, and closed at once).
     */
    @Test
    public void aPressThatWentToAMenuIsOver() throws Exception {
        final int PASS = Press.Hold.PASS, TAKEN = Press.Hold.TAKEN;
        Press.Hold k = new Press.Hold();
        int[] ran = {0};
        assertEquals(PASS, began(k, true, 0, 1000, true, false, true, ran));
        k.reset(); // the menu took its repeats and its release
        assertEquals("a press begun in the menu, which has closed: its repeats are no hold", PASS, began(k, true, 3, 9000, true, false, true, ran));
        assertEquals(PASS, began(k, false, 0, 9100, true, false, true, ran));
        assertEquals(0, ran[0]);
        // the same for a press that was waiting for its release: it never picks a stream afterwards
        assertEquals(TAKEN, began(k, true, 0, 20_000, true, true, true, ran));
        k.reset();
        assertEquals("not handed back as pressed", PASS, began(k, false, 0, 20_100, true, true, true, ran));
        assertEquals(PASS, began(k, true, 2, 30_000, true, true, true, ran));
        assertEquals(0, ran[0]);
        String keys = Sources.method(Sources.main("MultiView"), "    public boolean dispatchKeyEvent(KeyEvent e) {");
        ScreensTest.inOrder(keys, "if (Sheet.key(this, e) || alertKey(e)) {", "upHeld.reset();", "return true;", "Pane p = activePane();");
    }

    /**
     * When the highlight goes from one stream to another, the chat it left hides its pinned message and the one it
     * reached shows its own: the key bar's words are worked out once, afterwards, not written twice to end as they
     * were (review, 2026-12-28). The same when every stream is placed anew. And when its words run to a second line,
     * the streams' bars above it follow.
     */
    @Test
    public void theKeyBarIsWrittenOnceWhenSeveralChatsArePlaced() throws Exception {
        String player = Sources.main("MultiView");
        ScreensTest.inOrder(Sources.method(player, "    private void highlightMoved(int was) {"), "placingChats = true;", "if (!s.released) s.relayout();", "placingChats = false;", "pinSeenChanged();", "placePanels(rects());");
        ScreensTest.inOrder(Sources.method(player, "    private void settle() {"), "placingChats = true;", "p.s.relayout();", "placingChats = false;", "pinSeenChanged();");
        ScreensTest.inOrder(Sources.method(player, "    public void pinSeenChanged() {"), "if (placingChats) return;", "int seen = chats(LiveChat::pinSeen);", "hint.setText(");
        assertEquals("never left set", Sources.count(player, "placingChats = true;"), Sources.count(player, "placingChats = false;"));
        ScreensTest.inOrder(player, "hint.addOnLayoutChangeListener(", "if (wasBottom - wasTop > 0 && bottom - top != wasBottom - wasTop) liftBars();");
    }

    /**
     * Audio only: the key that turns it off does nothing else, a held ▲ included. With several streams ▲ picks a
     * stream and never reaches the black screen, so there it stays what it is and its hold still dismisses (review,
     * 2026-12-28: the key bar said to hold ▲ and holding it only went up through the streams).
     */
    @Test
    public void upStillDismissesBesideAStreamInAudioOnly() {
        assertTrue("one stream in Audio only: ▲ only turns it off", MultiView.upEndsAudioOnly(1, true, true));
        assertFalse("several streams: ▲ picks, the hold is read", MultiView.upEndsAudioOnly(2, true, true));
        assertTrue("several, but its bar has the arrows: the press reaches the black screen", MultiView.upEndsAudioOnly(2, true, false));
        assertFalse("no Audio only", MultiView.upEndsAudioOnly(1, false, false));
        assertFalse(MultiView.upEndsAudioOnly(3, false, true));
    }

    /**
     * Owner, 2026-12-28: "you can hold the up button to close the pinned message in the chat". ▲ kept down for a
     * hold's length (400 ms, as for OK) closes once; until then every event stays the player's (the bar shows, the
     * next stream is picked), and after it the rest of that press does nothing more.
     */
    @Test
    public void upHeldClosesOnceAndTheRestOfThePressDoesNothing() {
        Press.Hold k = new Press.Hold();
        int[] ran = {0};
        long t = 7_200_000;
        assertFalse("its first down is the player's", up(k, true, 0, t, true, ran));
        assertFalse("not yet a hold: the player's still", up(k, true, 1, t + 399, true, ran));
        assertEquals("nothing closed before 400 ms", 0, ran[0]);
        assertTrue("held 400 ms: closed, and taken", up(k, true, 2, t + 400, true, ran));
        assertEquals(1, ran[0]);
        assertTrue("further repeats are taken and do nothing", up(k, true, 3, t + 450, true, ran));
        assertTrue(up(k, true, 9, t + 900, true, ran));
        assertTrue("so is its release", up(k, false, 0, t + 950, true, ran));
        assertEquals("closed once for the whole press", 1, ran[0]);
        assertFalse("the next press is the player's again", up(k, true, 0, t + 2000, true, ran));
        assertFalse("and so is its release", up(k, false, 0, t + 2100, true, ran));
        assertEquals(1, ran[0]);
    }

    /** With no pinned message to close, a held ▲ stays what it was: every repeat and the release go on to the player, and it's asked once only. */
    @Test
    public void upHeldWithNothingToCloseStaysThePlayers() {
        Press.Hold k = new Press.Hold();
        int[] ran = {0};
        assertFalse(up(k, true, 0, 1000, false, ran));
        assertFalse("held, nothing to close: passed on", up(k, true, 1, 1500, false, ran));
        assertEquals(1, ran[0]);
        assertFalse(up(k, true, 2, 1550, false, ran));
        assertFalse("a message pinned meanwhile isn't closed by a press that began before it", up(k, true, 3, 1600, true, ran));
        assertFalse(up(k, false, 0, 1700, false, ran));
        assertEquals("asked once for the whole press", 1, ran[0]);
    }

    /** A short ▲ never closes, however quickly the next follows; nor does a press whose first down went elsewhere (a menu that has just closed). */
    @Test
    public void onlyAHoldBegunHereCloses() {
        Press.Hold k = new Press.Hold();
        int[] ran = {0};
        assertFalse(up(k, true, 0, 1000, true, ran));
        assertFalse(up(k, false, 0, 1200, true, ran));
        assertFalse(up(k, true, 0, 1300, true, ran));
        assertFalse("300 ms into the second press (600 after the first began): no hold", up(k, true, 1, 1600, true, ran));
        assertFalse(up(k, false, 0, 1650, true, ran));
        assertEquals(0, ran[0]);
        Press.Hold other = new Press.Hold();
        assertFalse("repeats of a press that began in a menu", up(other, true, 4, 5000, true, ran));
        assertFalse(up(other, true, 5, 9000, true, ran));
        assertFalse(up(other, false, 0, 9100, true, ran));
        assertEquals(0, ran[0]);
    }

    /**
     * With several streams ▲ picks the stream above, whose chat would take the place of the one on show before the
     * hold is long enough (review, 2026-12-28). While a pinned message can be seen there, the press waits: held, it
     * only dismisses; let go sooner, it picks the stream then, once.
     */
    @Test
    public void withSeveralStreamsUpWaitsForItsReleaseWhileAPinnedMessageShows() {
        final int PASS = Press.Hold.PASS, TAKEN = Press.Hold.TAKEN, PRESSED = Press.Hold.PRESSED;
        Press.Hold k = new Press.Hold();
        int[] ran = {0};
        // held: nothing is picked, the pinned messages go, and the release does nothing
        assertEquals("its first down waits", TAKEN, waiting(k, true, 0, 1000, false, true, true, ran));
        assertEquals(TAKEN, waiting(k, true, 1, 1300, false, true, true, ran));
        assertEquals(0, ran[0]);
        assertEquals(TAKEN, waiting(k, true, 2, 1400, false, true, true, ran));
        assertEquals("dismissed", 1, ran[0]);
        assertEquals(TAKEN, waiting(k, true, 3, 1450, false, true, true, ran));
        assertEquals("let go after the hold: no stream is picked", TAKEN, waiting(k, false, 0, 1500, false, true, true, ran));
        // a short press: the stream is picked as the key is let go, once
        assertEquals(TAKEN, waiting(k, true, 0, 3000, false, true, true, ran));
        assertEquals("pressed and let go", PRESSED, waiting(k, false, 0, 3150, false, true, true, ran));
        assertEquals("whether it waits is asked at the first down only", PASS, waiting(k, true, 0, 4000, false, false, true, ran));
        assertEquals("(a pinned message that came into view meanwhile doesn't hold back the rest of the press)", PASS, waiting(k, true, 1, 4100, false, true, true, ran));
        assertEquals(PASS, waiting(k, false, 0, 4200, false, true, true, ran));
        // held with nothing left to dismiss (it was taken down meanwhile): still one pick, at the release
        assertEquals(TAKEN, waiting(k, true, 0, 6000, false, true, false, ran));
        assertEquals(TAKEN, waiting(k, true, 1, 6500, false, true, false, ran));
        assertEquals(TAKEN, waiting(k, true, 2, 6550, false, true, false, ran));
        assertEquals(PRESSED, waiting(k, false, 0, 6600, false, true, false, ran));
        // a press Android cancels picks nothing
        assertEquals(TAKEN, waiting(k, true, 0, 8000, false, true, true, ran));
        assertEquals(TAKEN, waiting(k, false, 0, 8100, true, true, true, ran));
        assertEquals("asked twice in all: dismissed once, and once with nothing left to dismiss", 2, ran[0]);
        // when it waits: several streams, a pinned message in view, and ▲ not busy showing where a stream is
        assertTrue(MultiView.upWaits(2, 1, false));
        assertTrue(MultiView.upWaits(4, 3, false));
        assertFalse("one stream: ▲ only shows its bar, which says how to dismiss", MultiView.upWaits(1, 1, false));
        assertFalse("no pinned message in view: ▲ picks at once, as ever", MultiView.upWaits(2, 0, false));
        assertFalse("moving through a stream", MultiView.upWaits(2, 1, true));
    }

    /** A closed message stays closed while it's the one pinned, also when the chat starts again; the next one pinned shows. */
    @Test
    public void aClosedPinStaysClosedUntilAnotherMessageIsPinned() {
        LiveChat.ClosedPin closed = new LiveChat.ClosedPin();
        assertFalse("nothing closed yet", closed.is("m1"));
        closed.close("m1");
        assertTrue(closed.is("m1"));
        assertFalse("another message was never closed", closed.is("m2"));
        closed.pinned("m1"); // the chat started again and its reader says once more what is pinned
        assertTrue("the same message again: still closed", closed.is("m1"));
        closed.pinned(""); // a reader that says nothing is pinned for a moment
        assertFalse(closed.is(""));
        closed.pinned("m1");
        assertTrue("back after a moment: still closed", closed.is("m1"));
        closed.pinned("m2");
        assertFalse("another message pinned: it shows", closed.is("m2"));
        closed.pinned("m1");
        assertFalse("and the first, pinned again after it, shows too", closed.is("m1"));
        closed.close("m1");
        closed.forget();
        assertFalse("forgotten (switched off, another chat)", closed.is("m1"));
        closed.close(""); // closing with nothing pinned closes nothing: no pinned message of a service without ids is hidden for it
        assertFalse("nothing pinned is nothing closed", closed.is(""));
        // closed, the box doesn't show though everything else holds
        assertTrue(LiveChat.pinShows(true, true, true, true, false, false));
        assertFalse(LiveChat.pinShows(true, true, true, true, false, true));
    }

    /** Another message pinned while ▲ is held down isn't the one it was pressed for: it stays. */
    @Test
    public void aHoldClosesTheMessageItBeganWithNotTheNext() throws Exception {
        LiveChat.ClosedPin pin = new LiveChat.ClosedPin();
        assertFalse("no press yet", pin.closes("m1"));
        pin.begin("m1");
        assertTrue(pin.closes("m1"));
        assertFalse("pinned meanwhile", pin.closes("m2"));
        pin.begin("");
        assertFalse("nothing in view as this press began", pin.closes("m1"));
        assertFalse(pin.closes(""));
        assertTrue(Sources.method(Sources.main("LiveChat"), "    void beginPinHold() {").contains("pinClosed.begin(pinSeen() ? pinnedId : \"\");"));
    }

    /** A pinned message goes with a hidden chatter as a line does: theirs, an answer to them, or one that @mentions them (while those are hidden). */
    @Test
    public void aPinnedMessageAboutAHiddenChatterGoesToo() throws Exception {
        Store store = FakePrefs.store(new FakePrefs.App());
        store.setChatterHidden(Service.KICK, "Demo_Troll", true);
        LiveChat.Held theirs = pin("Demo_Troll", null, "hi"), answer = pin("Host", "Demo_Troll", "no"), mention = pin("Host", null, "bye @demo_troll!"), other = pin("Host", "Friend", "hi @friend");
        assertTrue(LiveChat.pinHidden(theirs, Service.KICK, store));
        assertTrue(LiveChat.pinHidden(answer, Service.KICK, store));
        assertTrue(LiveChat.pinHidden(mention, Service.KICK, store));
        assertFalse(LiveChat.pinHidden(other, Service.KICK, store));
        assertFalse("hidden on Kick only", LiveChat.pinHidden(mention, Service.RUMBLE, store));
        store.setHideHiddenReplies(false);
        assertTrue(LiveChat.pinHidden(theirs, Service.KICK, store));
        assertFalse("replies and mentions are shown", LiveChat.pinHidden(answer, Service.KICK, store));
        assertFalse(LiveChat.pinHidden(mention, Service.KICK, store));
        String live = Sources.main("LiveChat");
        assertTrue(Sources.method(live, "    private void placePin() {").contains("p != null && service != null && pinHidden(p, service, store)"));
        assertTrue(Sources.method(live, "    private void pinned(String id, String user,").contains("line.about = ChatReply.about(answers, textOf(parts));"));
        assertTrue("Kick says who a pinned message answers", Sources.method(live, "    private void kickPin(").contains("x.reply == null ? null : x.reply.to"));
    }

    private static LiveChat.Held pin(String user, String answers, String said) {
        LiveChat.Held p = new LiveChat.Held(user, 0, java.util.Collections.singletonList(new Emotes.Part(said, null)), null, "c", null, LiveChat.NO_SUPPORT, null, false);
        p.about = ChatReply.about(answers, said);
        return p;
    }

    /** Kick's list and its feed both say what is pinned: what the one read first said is handed on first, and the list can't slip in an old word after the feed's. */
    @Test
    public void twoReadersOfAPinKeepTheirOrder() throws Exception {
        String live = Sources.main("LiveChat"), pinned = Sources.method(live, "    private void pinned(String id, String user,");
        ScreensTest.inOrder(pinned, "synchronized (seen) {", "pinRead = id;", "render.execute(() -> {");
        String locked = pinned.substring(pinned.indexOf("synchronized (seen) {"), pinned.indexOf("render.execute("));
        assertEquals("still under the lock: only the try opened since the check", 1 + 1, Sources.count(locked, "{") - Sources.count(locked, "}"));
        ScreensTest.inOrder(live, "synchronized (feed) {", "feed.pinFed(android.os.SystemClock.uptimeMillis());", "kickPin(m, c.id, myGen);");
        ScreensTest.inOrder(live, "synchronized (kickFeed) {", "if (kickFeed.pinFromList(", "kickPin(KickProvider.pinned(");
    }

    /** From the key to the box: where ▲ is read, which pinned messages a hold closes, and what brings a closed one back. */
    @Test
    public void upHeldClosesEveryPinnedMessageThatCanBeSeen() throws Exception {
        String player = Sources.main("MultiView");
        // a menu or the go-live card in front has the keys first; then ▲, before anything that would take its repeats
        ScreensTest.inOrder(Sources.method(player, "    public boolean dispatchKeyEvent(KeyEvent e) {"), "if (Sheet.key(this, e) || alertKey(e)) {",
                "if (k == KeyEvent.KEYCODE_DPAD_UP && !upEndsAudioOnly(panes.size(), s != null && s.dimTakesKeys(), arrowPicks(k, s))) {",
                // only the pinned messages in view as the press began: the key bar's count, which is 0 exactly when none shows
                "if (down && e.getRepeatCount() == 0) for (Pane q : panes)", ".beginPinHold();",
                "int up = upHeld.key(down, e.getRepeatCount(), e.getEventTime(), e.isCanceled(), hintPins > 0, upWaits(s), this::closePins);",
                "if (up == Press.Hold.PRESSED) pick(k);", "if (up != Press.Hold.PASS) return true;",
                "if (seekKey(e)) return true;", "if (panes.size() > 1) {", "if (down) pick(k);", "if (s != null && s.key(e)) return true;");
        assertTrue(Sources.method(player, "    private boolean upWaits(StreamView s) {").contains("return upWaits(panes.size(), hintPins, seekPane != null) && arrowPicks(KeyEvent.KEYCODE_DPAD_UP, s);"));
        // every stream's chat is asked (with chats merged each has its own box), not only the first that had one
        assertTrue(Sources.method(player, "    private boolean closePins() {").contains("return chats(LiveChat::closePin) > 0;"));
        String each = Sources.method(player, "    private int chats(java.util.function.Predicate<LiveChat> does) {");
        ScreensTest.inOrder(each, "for (Pane p : panes) {", "if (chat != null && does.test(chat)) n++;", "return n;");
        assertFalse("no stopping at the first", each.contains("break;") || each.contains("return 1;") || each.contains("n == 0 &&"));
        String live = Sources.main("LiveChat");
        // only one that can be seen is closed: a chat whose column doesn't show keeps its own
        ScreensTest.inOrder(Sources.method(live, "    boolean closePin() {"), "if (!pinSeen() || !pinClosed.closes(pinnedId)) return false;",
                "pinClosed.close(pinnedId);", "drawPin();", "return true;");
        String column = Sources.main("ChatLines");
        assertTrue(Sources.method(column, "    boolean pinSeen() {").contains("return pin != null && showsInScreen(lines());"));
        // ...within its screen: the window, hidden while the screen is stopped, doesn't count (the hint would be gone on coming back)
        String shows = Sources.method(column, "    static boolean showsInScreen(View v) {");
        ScreensTest.inOrder(shows, "if (here.getId() == android.R.id.content) return true;", "if (here.getVisibility() != VISIBLE) return false;", "return false; // in no screen");
        assertFalse(shows.contains("isShown()"));
        // the box goes by what was closed, and each word from the reader is checked against it first
        String draw = Sources.method(live, "    private void placePin() {");
        ScreensTest.inOrder(draw, "if (!wanted) pinClosed.forget();", "boolean shows = pinShows(running, lines, wanted,", "pinClosed.is(pinnedId));", "if (!shows) {", "nativePanel.pin(null);");
        ScreensTest.inOrder(Sources.method(live, "    private void setPinned(Held line, String id) {"), "pinnedId = id;", "pinClosed.pinned(id);", "drawPin();");
        assertTrue(Sources.method(live, "    private void pinned(String id, String user,").contains("if (myGen == gen) setPinned(line, line == null ? \"\" : id);"));
    }

    /**
     * Owner, 2026-12-28: "make sure the instructions on how to dismiss the pinned message only shows if pinned messages
     * are turned on in the chat settings and a pinned message is visible"; "just have it say 'Dismiss pinned
     * message'"; "have it say 'Dismiss pinned messages' if there's multiple due to merged chats". The words are on the
     * key bars only, and only through the one check of what can be seen.
     */
    @Test
    public void howToDismissIsSaidOnlyWhileAPinnedMessageCanBeSeen() throws Exception {
        assertNull("none in view (switched off, closed, nothing pinned, chat hidden): not a word", StreamView.pinHint(0));
        assertEquals("Hold ▲  Dismiss pinned message", StreamView.pinHint(1));
        assertEquals("a merged chat showing two streams' pinned messages", "Hold ▲  Dismiss pinned messages", StreamView.pinHint(2));
        assertEquals("Hold ▲  Dismiss pinned messages", StreamView.pinHint(4));
        assertEquals("a key and what it does, like every hint", Arrays.asList("Hold ▲", "Dismiss pinned message"), Arrays.asList(KeyHints.parse(StreamView.pinHint(1)).get(0)));
        assertEquals(Arrays.asList("Hold ▲", "Dismiss pinned messages"), Arrays.asList(KeyHints.parse(StreamView.pinHint(2)).get(0)));
        for (String hint : new String[]{StreamView.pinHint(1), StreamView.pinHint(2)}) { // both in every language, ▲ still in a key of its own
            String[] row = null;
            for (String r : Sources.i18n().split("\n")) if (r.startsWith(hint + "\t")) row = r.split("\t", -1);
            assertNotNull("no translations: " + hint, row);
            assertEquals(hint, 13, row.length);
            for (int i = 1; i < row.length; i++) {
                assertNotEquals("left in English [" + i + "]", hint, row[i]);
                assertEquals(row[i], 1, KeyHints.parse(row[i]).size());
                String key = KeyHints.parse(row[i]).get(0)[0];
                assertTrue(row[i], key != null && key.contains("▲"));
            }
        }
        // the words are written once and reached only through pinHint; no setting's note says them (that would always show)
        int named = 0;
        for (String file : new String[]{"StreamView", "LiveBar", "MultiView", "LiveChat", "ChatLines", "ChatMenu", "SettingsActivity", "WebSettings", "NativeStream", "WebStream", "KeyHints"}) {
            String src = Sources.main(file);
            named += Sources.count(src, "PIN_HINT");
            named += Sources.count(src, "PINS_HINT");
            assertEquals(file, file.equals("StreamView") ? 2 : 0, Sources.count(src, "Dismiss pinned"));
        }
        assertEquals("each one's definition and pinHint's answer", 4, named);
        // one stream: its bar's hint; several: the screen's key bar. Both go by what can be seen now.
        String bar = Sources.main("LiveBar");
        assertTrue(Sources.method(bar, "    private void showHint() {").contains("if (h != null) hint.setText(KeyHints.of(h, StreamView.pinHint(pin ? 1 : 0)));"));
        ScreensTest.inOrder(Sources.method(bar, "    void setPin(boolean seen) {"), "if (pin == seen) return;", "pin = seen;", "showHint();");
        String stream = Sources.method(Sources.main("StreamView"), "    final LiveChat newLiveChat(Runnable onVisibilityChanged) {");
        ScreensTest.inOrder(stream, "chat.onPinSeen = () -> {", "if (liveBar != null) liveBar.setPin(chat.pinSeen());", "host.pinSeenChanged();");
        String player = Sources.main("MultiView");
        ScreensTest.inOrder(Sources.method(player, "    public void pinSeenChanged() {"), "int seen = chats(LiveChat::pinSeen);", "if (java.util.Objects.equals(StreamView.pinHint(seen), StreamView.pinHint(hintPins))) return;", "hintPins = seen;",
                "hint.setText(KeyHints.of(StreamView.OPTIONS_HINT, StreamView.pinHint(seen)));");
        assertTrue("a stream that leaves takes its pinned message along", Sources.method(player, "    private void settle() {").contains("pinSeenChanged();"));
        // seen: drawn (so wanted, pinned, not closed, its chatter not hidden) in a column that shows; told at every change, also when only the column came or went
        String live = Sources.main("LiveChat");
        assertTrue(Sources.method(live, "    boolean pinSeen() {").contains("return nativePanel != null && nativePanel.pinSeen();"));
        ScreensTest.inOrder(Sources.method(live, "    private void drawPin() {"), "placePin();", "boolean seen = pinSeen();", "if (seen == pinSeenTold) return;", "pinSeenTold = seen;",
                "if (onPinSeen != null) onPinSeen.run();");
        ScreensTest.inOrder(Sources.method(live, "    private void setVisible(boolean on) {"), "nativePanel.setVisibility(shown ? View.VISIBLE : View.GONE);", "drawPin();");
    }

    /** Over the video the whole column counts as drawn on, or the TV shows the video in place of a pinned message (in the column's overlay, which Android doesn't ask) and of a line that slid up after the layout. */
    @Test
    public void overTheVideoNothingInChatIsCutAway() throws Exception {
        String lines = Sources.main("ChatLines");
        assertTrue("they are drawn in the overlay", Sources.method(lines, "    void pin(View v) {").contains("at.getOverlay().add(at.pins);"));
        ScreensTest.inOrder(Sources.method(lines, "    public boolean gatherTransparentRegion(android.graphics.Region region) {"), "super.gatherTransparentRegion(region);",
                "(pinsHeight > 0 || getChildCount() > 0)) {", "getLocationInWindow(at);", "region.op(at[0], at[1], at[0] + getWidth(), at[1] + getHeight(), android.graphics.Region.Op.DIFFERENCE);");
    }
}

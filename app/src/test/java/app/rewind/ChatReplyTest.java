package app.rewind;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Chat shows who a line answers and what they had said, and marks the @names in what people say. */
public class ChatReplyTest {
    private static Emotes.Part text(String t) {
        return new Emotes.Part(t, null);
    }

    private static Emotes.Part pic(String t) {
        return new Emotes.Part(t, "https://pics.example/" + t);
    }

    /** A line in words; a picture as [name]. */
    private static String read(List<Emotes.Part> parts) {
        StringBuilder b = new StringBuilder();
        for (Emotes.Part p : parts) b.append(p.emote() ? "[" + p.text + "]" : p.text);
        return b.toString();
    }

    private static String names(String said) {
        StringBuilder b = new StringBuilder();
        for (int[] at : ChatReply.mentions(said)) b.append(said, at[0], at[1]).append(' ');
        return b.toString().trim();
    }

    /** Kick says who a reply answers beside the line, as JSON written as text; its words alone name nobody. */
    @Test
    public void aKickReplyQuotesTheMessageItAnswers() throws Exception {
        JSONObject line = new JSONObject().put("id", "r1").put("type", "reply").put("content", "me too")
                .put("sender", new JSONObject().put("username", "RiverAtlas"));
        JSONObject to = new JSONObject().put("original_sender", new JSONObject().put("id", 7).put("username", "Comet_Kid"))
                .put("original_message", new JSONObject().put("id", "m1").put("content", "love this [emote:37226:KEKW]"));
        for (Object sent : new Object[]{to.toString(), to}) {
            ChatSource.Message m = KickProvider.chatLine(line.put("metadata", sent));
            assertEquals("Comet_Kid", m.reply.to);
            assertEquals("love this [KEKW]", read(m.reply.said));
            assertEquals("me too", read(m.parts));
        }
        line.put("metadata", new JSONObject().put("original_sender", new JSONObject().put("username", "Comet_Kid")).toString());
        assertEquals("the message is gone: still who it answers", "Comet_Kid", KickProvider.chatLine(line).reply.to);
        line.put("metadata", "not json");
        assertNull("shown as an ordinary line", KickProvider.chatLine(line).reply);
        line.remove("metadata");
        assertNull(KickProvider.chatLine(line).reply);
        line.put("type", "message").put("metadata", to.toString());
        assertNull(KickProvider.chatLine(line).reply);
    }

    /** YouTube's page reader (youtube-chat.js runs it) gives who was answered and their words; a line without stays ordinary. */
    @Test
    public void aYouTubeReplyQuotesTheMessageItAnswers() throws Exception {
        ChatSource.Message m = LiveChat.youTubeMessage(new JSONObject("{\"u\":\"@Host\",\"p\":[[\"thank you!\"]],"
                + "\"r\":{\"u\":\"@Comet-Kid\",\"p\":[[\"great show \"],[\":wave:\",\"https://yt3.ggpht.com/w.png\"]]}}"));
        assertEquals("Comet-Kid", m.reply.to);
        assertEquals("great show [:wave:]", read(m.reply.said));
        assertEquals("thank you!", read(m.parts));
        assertNull(LiveChat.youTubeMessage(new JSONObject("{\"u\":\"@Host\",\"p\":[[\"hi\"]],\"r\":null}")).reply);
        assertTrue("live", Sources.main("LiveChat").contains("ChatStats.NOT_COUNTED, line.support, line.reply);"));
    }

    /** Twitch sends the answered message in the line's tags, which can't hold a space or a semicolon. */
    @Test
    public void twitchTagsAreReadAsTheyWereWritten() {
        assertEquals("so; that's it \\ really", LiveChat.untag("so\\:\\sthat's\\sit\\s\\\\\\sreally"));
        assertEquals("two lines", LiveChat.untag("two\\nlines"));
        assertEquals("cut off", LiveChat.untag("cut\\soff\\"));
        assertEquals("plain", LiveChat.untag("plain"));
    }

    @Test
    public void aTwitchReplyQuotesTheMessageItAnswers() {
        String line = "@color=;display-name=Orbit;reply-parent-display-name=Comet_Kid;reply-parent-msg-body=so\\sgood\\:);reply-parent-msg-id=ab-1;"
                + "reply-parent-user-login=comet_kid :orbit!orbit@orbit.tmi.twitch.tv PRIVMSG #demo :@Comet_Kid same here";
        ChatReply r = LiveChat.twitchReply(line);
        assertEquals("Comet_Kid", r.to);
        assertEquals("so good;)", read(r.said));
        assertEquals("no name given: the login", "comet_kid", LiveChat.twitchReply(line.replace("display-name=Comet_Kid", "display-name=")).to);
        assertNull(LiveChat.twitchReply("@display-name=Orbit :orbit!orbit@orbit.tmi.twitch.tv PRIVMSG #demo :reply-parent-user-login=x"));
    }

    private static List<Emotes.Part> without(String to, String login, Emotes.Part... said) {
        return ChatReply.withoutName(Arrays.asList(said), ChatReply.of(to, null), login);
    }

    /** Twitch starts an answer with "@name ": the quote above says it already. Other names in it stay. */
    @Test
    public void theAnsweredNameIsSaidOnce() {
        assertEquals("same here @Orbit", read(without("Comet_Kid", "comet_kid", text("@Comet_Kid same here @Orbit"))));
        assertEquals("by the login, for a name in another script", "hi", read(without("彗星", "comet_kid", text("@comet_kid hi"))));
        assertEquals("[LUL]", read(without("Comet_Kid", "", text("@Comet_Kid "), pic("LUL"))));
        assertEquals("nothing else said", "@Comet_Kid ", read(without("Comet_Kid", "", text("@Comet_Kid "))));
        assertEquals("someone else", "@Comet_Kid2 hi", read(without("Comet_Kid", "", text("@Comet_Kid2 hi"))));
        assertEquals("[LUL]@Comet_Kid hi", read(without("Comet_Kid", "", pic("LUL"), text("@Comet_Kid hi"))));
        assertEquals("an ordinary line", "@Comet_Kid hi", read(ChatReply.withoutName(Arrays.asList(text("@Comet_Kid hi")), null, "")));
    }

    /** The filters go by what was said, not by the name before it: the same for a Twitch reply as for Kick's, which has none. */
    @Test
    public void aReplysNameDoesntKeepItFromTheFilters() {
        assertTrue(LiveChat.isBot("Orbit", read(without("Comet_Kid", "", text("@Comet_Kid !discord")))));
        assertTrue(Emotes.emoteOnly(without("Comet_Kid", "", text("@Comet_Kid "), pic("LUL"))));
        assertTrue("a cheer on its own is support only", Support.withoutCheers(without("Comet_Kid", "", text("@Comet_Kid Cheer100")), 100).isEmpty());
    }

    /** Moving pictures are shared by every line: one in a quote is drawn smaller without changing its size. */
    @Test
    public void aQuotedEmoteLeavesTheOtherLinesAlone() throws Exception {
        String emotes = Sources.main("Emotes");
        assertTrue(emotes.contains("if (p.kind == Pending.QUOTE) return new QuotedEmote(emoteSpan(c, pic, textPx).getDrawable());"));
        int at = emotes.indexOf("private static final class QuotedEmote");
        String span = emotes.substring(at, emotes.indexOf("private static ImageSpan emoteSpan(", at));
        assertTrue(span.contains("canvas.scale(ChatReply.SIZE, ChatReply.SIZE);"));
        assertEquals(0, Sources.count(span, "setBounds("));
    }

    /** All of the message answered, however long, on one line. */
    @Test
    public void aQuoteIsTheWholeMessageOnOneLine() {
        assertEquals("Comet", ChatReply.of(" @Comet ", null).to);
        assertTrue(ChatReply.of("Comet", null).said.isEmpty());
        assertNull(ChatReply.of("", Arrays.asList(text("hi"))));
        assertNull(ChatReply.of(null, null));
        assertEquals("one two", read(ChatReply.of("a", Arrays.asList(text("one\n  two"))).said));
        StringBuilder all = new StringBuilder();
        for (int i = 1; i <= 100; i++) all.append("word").append(i).append(' ');
        assertEquals(all + "[a][b]😀 end", read(ChatReply.of("Comet_Kid", Arrays.asList(text(all.toString()), pic("a"), pic("b"), text("😀 end"))).said));
    }

    /** The streamer's own @name, however a chat writes it; nobody else's. */
    @Test
    public void mentionsOfTheStreamerAreKnown() {
        java.util.Set<String> kick = ChatReply.names("Comet_Kid", "comet-kid", null), odysee = ChatReply.names("Comet Kid TV", "@CometKid:5", "");
        for (String n : new String[]{"@Comet_Kid", "@comet_kid", "@comet-kid", "@CometKid"}) assertTrue(n, ChatReply.isStreamer(n, kick));
        assertTrue(ChatReply.isStreamer("@CometKid:5", odysee));
        assertTrue(ChatReply.isStreamer("@CometKidTV", odysee));
        assertTrue("typed without the number of their link", ChatReply.isStreamer("@CometKid", odysee));
        assertTrue("any script", ChatReply.isStreamer("@彗星", ChatReply.names("彗星")));
        for (String n : new String[]{"@Comet_Kid2", "@Comet", "@Orbit", "@_"}) assertFalse(n, ChatReply.isStreamer(n, kick));
        assertFalse("no name known", ChatReply.isStreamer("@_", ChatReply.names("", null, "__")));
    }

    /** WCAG relative luminance of an opaque colour. */
    private static double luminance(int rgb) {
        double l = 0;
        double[] w = {0.2126, 0.7152, 0.0722};
        for (int i = 0; i < 3; i++) {
            double c = ((rgb >> (16 - 8 * i)) & 0xFF) / 255.0;
            l += w[i] * (c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
        }
        return l;
    }

    private static double contrast(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    /**
     * The message a reply answers is nearly as bright as the line's own text, so it reads over the video and on black
     * (it was a dim grey), with no background behind it (owner, 2026-12-20); it stays a little dimmer, as the quote.
     */
    @Test
    public void theQuoteIsBrightWithoutABackground() throws Exception {
        double quote = luminance(ChatReply.COLOR & 0xFFFFFF), text = luminance(Ui.TEXT & 0xFFFFFF);
        assertTrue("nearly as bright as the line: " + quote / text, quote >= 0.85 * text);
        assertTrue("a little dimmer than the line", quote < text);
        assertTrue("reads against its shadow and on black", contrast(ChatReply.COLOR & 0xFFFFFF, 0) >= 15);
        String q = Sources.method(Sources.main("Emotes"), "private static void quote(");
        assertTrue(q.contains("new ForegroundColorSpan(ChatReply.COLOR), 0, b.length()"));
        assertFalse("no background", q.contains("BackgroundColorSpan") || q.contains("LineBackgroundSpan"));
        assertTrue("the same shadow as every line over the video", Sources.method(Sources.main("ChatLines"), "static void shadow(").contains("if (seeThrough) t.setShadowLayer("));
    }

    /** Only an @mention of the streamer is marked: the name in a reply's quote, and the reply itself, look like any other's (owner, 2026-12-20). */
    @Test
    public void repliesToTheStreamerArentHighlighted() throws Exception {
        String quote = Sources.method(Sources.main("Emotes"), "private static void quote(");
        assertTrue(quote.contains("append(m.reply.to)"));
        assertFalse(quote.contains("StreamerMark") || quote.contains("isStreamer"));
        assertFalse(Sources.main("ChatReply").contains("ChatLines.box("));
    }

    /** The quote takes one line however long it is (owner, 2026-12-31: a compact chat): cut where its column ends, when it comes, and when the column, its text, or a picture in it is another size. */
    @Test
    public void theQuoteTakesOneLine() throws Exception {
        String lines = Sources.main("ChatLines");
        ScreensTest.inOrder(Sources.method(Sources.main("ChatReply"), "    static void fit(TextView line, int room) {"), "if (all.length == 0) return;", "getSpanEnd(all[0]) - 1;", "text.subSequence(0, end);", "TextUtils.ellipsize(quote, line.getPaint(), room,", "if (cut == quote || cut.length() == 0) return;", "b.getSpanStart(o) >= keep) b.removeSpan(o);", "b.replace(keep, end, \"…\");", "Support.shift(line, cut.length() - end);", "line.setText(b);");
        ScreensTest.inOrder(Sources.method(lines, "    void addLine(android.widget.TextView t) {"), "into.addLine(t);", "fit(t);", "addView(t);"); // merged: cut for the column it goes to, after its mark
        ScreensTest.inOrder(Sources.method(lines, "    private void addLines(java.util.List<? extends View> lines) {"), "fit((android.widget.TextView) t);", "addView(t);");
        ScreensTest.inOrder(Sources.method(lines, "    protected void onMeasure(int widthSpec, int heightSpec) {"), "if (w != fittedTo) {", "fittedTo = w;", "fitAll();", "c.measure("); // never drawn whole first
        ScreensTest.inOrder(Sources.method(Sources.main("LiveChat"), "    private void applyNativeStyle() {"), "tv.setTextSize(sz);", "at.fitAll();");
        ScreensTest.inOrder(Sources.method(Sources.main("ChatPanel"), "    void applyTextSize() {"), "setTextSize(store.chatSize());", "at.fitAll();");
        ScreensTest.inOrder(Sources.method(Sources.main("Emotes"), "    private static void arrived(String url, Pic pic) {"), "line.setText(b);", "((ChatLines) line.getParent()).fit(line);");
    }

    /** A message that @mentions the streamer has a green box around it, new or already shown, while the setting is on. */
    @Test
    public void aMentionOfTheStreamerIsBoxed() throws Exception {
        String live = Sources.main("LiveChat"), box = Sources.method(live, "private static void boxLine(");
        Store store = FakePrefs.store(new FakePrefs.App());
        assertTrue("told by the mark on the name, which a quote never has", box.contains("Emotes.StreamerMark.class).length > 0;"));
        assertTrue(box.contains("ChatLines.box(line, boxColor(store, removed, word, mentions, store.showSupport() && Support.in(line)));"));
        assertEquals("green while the setting is on", Ui.ACCENT, LiveChat.boxColor(store, false, false, true, false));
        assertEquals("none without a mention", 0, LiveChat.boxColor(store, false, false, false, false));
        store.setStreamerMentions(false);
        assertEquals("none while it's off", 0, LiveChat.boxColor(store, false, false, true, false));
        assertTrue("a new line", Sources.method(live, "static void tag(View line, String user, boolean emoteOnly, boolean bot, int support, Store store, Service service, String answers, String said) {").contains("boxLine((TextView) line, store, service);"));
        assertTrue("switched while it's shown", Sources.method(live, "static void applyFilters(").contains("boxLine((TextView) v, store, service);"));
        assertTrue("a line that's already so isn't laid out again", Sources.method(Sources.main("ChatLines"), "static void box(").contains("if (color == (has instanceof Integer ? (Integer) has : 0)) return;"));
    }

    /**
     * Owner, 2026-12-24: messages moderators remove can be highlighted, with a red box around each (as a mention of
     * the streamer has a green one); then they aren't dimmed.
     */
    @Test
    public void removedMessagesCanBeBoxedInRed() throws Exception {
        Store store = FakePrefs.store(new FakePrefs.App());
        assertEquals("not highlighted: a mention in it keeps its green", Ui.ACCENT, LiveChat.boxColor(store, true, false, true, false));
        assertEquals(0, LiveChat.boxColor(store, true, false, false, false));
        store.setRemovedMessages(Options.REMOVED_HIGHLIGHTED);
        assertEquals(LiveChat.REMOVED_BOX, LiveChat.boxColor(store, true, false, false, false));
        assertEquals("red wins over a mention's green", LiveChat.REMOVED_BOX, LiveChat.boxColor(store, true, false, true, false));
        assertEquals("a red, not the mentions' green", 0xFFE57373, LiveChat.REMOVED_BOX);
        assertTrue(LiveChat.REMOVED_BOX != Ui.ACCENT);
        String live = Sources.main("LiveChat");
        ScreensTest.inOrder(Sources.method(live, "private static void boxLine("), "boolean removed = line.getTag() instanceof Integer && ((Integer) line.getTag() & REMOVED) != 0;",
                "float alpha = store.highlightRemoved() ? 1f : REMOVED_DIM;", "if (line.getAlpha() != alpha) line.setAlpha(alpha);");
        ScreensTest.inOrder(Sources.method(live, "    private void markRemoved(TextView t, String label) {"), "t.setTag(f);", "boxLine(t, store, serviceOf(t, null));", "if (hidden(f, store)) t.setVisibility(View.GONE);");
        assertTrue("lines already shown change with it", MultiView.chatFilterKey("highlightRemoved"));
        List<Object> look = LiveChat.styleKey(store, false);
        store.setRemovedMessages(Options.REMOVED_SHOWN);
        assertNotEquals("the chat's look includes it", look, LiveChat.styleKey(store, false));
        assertTrue("a backup keeps it", Sources.main("Backup").contains("|showRemoved|highlightRemoved|"));
    }

    /**
     * Owner, 2026-12-25: showing and highlighting the messages moderators remove are one setting with three choices,
     * picked from a list of its own, in place of a second switch that came and went with the first.
     */
    @Test
    public void removedMessagesAreOneChoice() throws Exception {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        assertEquals("until chosen: kept, dimmed", Options.REMOVED_SHOWN, store.removedMessages());
        assertFalse(removedLineHidden(store));
        assertEquals(0, removedLineBox(store));

        store.setRemovedMessages(Options.REMOVED_HIGHLIGHTED);
        assertEquals(Options.REMOVED_HIGHLIGHTED, new Store(app).removedMessages());
        assertFalse(removedLineHidden(store));
        assertEquals(LiveChat.REMOVED_BOX, removedLineBox(store));

        store.setRemovedMessages(Options.REMOVED_HIDDEN);
        assertEquals(Options.REMOVED_HIDDEN, new Store(app).removedMessages());
        assertTrue(removedLineHidden(store));

        store.setRemovedMessages(Options.REMOVED_SHOWN);
        assertEquals(Options.REMOVED_SHOWN, new Store(app).removedMessages());
        assertFalse(removedLineHidden(store));
        assertEquals("shown again without the box it had before it was hidden", 0, removedLineBox(store));

        // Saved under the two names it always had: an earlier copy's values (and a backup's) read as the same choice.
        FakePrefs old = app.file("settings");
        old.edit().putBoolean("showRemoved", true).putBoolean("highlightRemoved", true).apply();
        assertEquals(Options.REMOVED_HIGHLIGHTED, new Store(app).removedMessages());
        old.edit().putBoolean("showRemoved", false).apply();
        assertEquals("hidden, whatever the highlight was left at", Options.REMOVED_HIDDEN, new Store(app).removedMessages());
        old.edit().putBoolean("showRemoved", true).putBoolean("highlightRemoved", false).apply();
        assertEquals(Options.REMOVED_SHOWN, new Store(app).removedMessages());

        // One save for a choice that changes both parts, and none for the choice it already is.
        store.setRemovedMessages(Options.REMOVED_HIDDEN);
        int writes = old.writes;
        store.setRemovedMessages(Options.REMOVED_HIGHLIGHTED);
        assertEquals(writes + 1, old.writes);
        store.setRemovedMessages(Options.REMOVED_HIGHLIGHTED);
        assertEquals(writes + 1, old.writes);
        ScreensTest.inOrder(Sources.main("MultiView"), "if (chatFilterKey(key)) {", "main.removeCallbacks(refreshFilters);", "main.post(refreshFilters);");

        assertArrayEquals(new int[]{Options.REMOVED_HIDDEN, Options.REMOVED_SHOWN, Options.REMOVED_HIGHLIGHTED}, Options.REMOVED);
        assertEquals("Hidden", Options.removedName(Options.REMOVED_HIDDEN));
        assertEquals("Shown", Options.removedName(Options.REMOVED_SHOWN));
        assertEquals("Highlighted", Options.removedName(Options.REMOVED_HIGHLIGHTED));

        assertFalse("only Twitch says when a moderator removes a message", SettingGates.offered("removedMessages", s -> s == Service.KICK));
        assertTrue(SettingGates.offered("removedMessages", s -> s == Service.TWITCH));
        assertEquals("Messages moderators remove", SettingsActivity.label("removedMessages"));
        // A list of its own in all three places, each built from the one list of choices.
        assertTrue("TV", Sources.main("SettingsActivity").contains("choose(\"removedMessages\", Options.removedName(store.removedMessages()),"));
        assertTrue("page", Sources.main("WebSettings").contains("chat.ints(\"removedMessages\", SettingsActivity.label(\"removedMessages\"), SettingsActivity.note(\"removedMessages\"),"));
        assertTrue("chat menu", Sources.main("ChatMenu").contains("choiceRow(\"🛡\", \"Messages moderators remove\", Options.REMOVED, Options::removedName,"));
        for (String screen : new String[]{"SettingsActivity", "WebSettings", "ChatMenu", "SettingGates"}) {
            assertFalse(screen + ": no second row", Sources.main(screen).contains("ighlight messages moderators remove"));
            assertFalse(screen + ": no second setting", Sources.main(screen).contains("\"highlightRemoved\""));
            assertFalse(screen + ": no switch", Sources.main(screen).contains("\"showRemoved\""));
        }
    }

    /** Whether a line a moderator removed is taken out of chat, with the settings as saved. */
    private static boolean removedLineHidden(Store store) {
        return LiveChat.hidden(LiveChat.REMOVED, store.hideEmoteOnly(), store.hideBots(), store.showSupport(), store.showRemoved());
    }

    /** The box around a line a moderator removed (no mention in it), with the settings as saved. */
    private static int removedLineBox(Store store) {
        return LiveChat.boxColor(store, true, false, false, false);
    }

    /** The streamer's @name looks like any other @name, in every chat: only the box tells, and only it follows the switch (owner, 2026-12-20). */
    @Test
    public void mentionsLookTheSameForEveryone() throws Exception {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        assertTrue("on by default", store.streamerMentions());
        store.setStreamerMentions(false);
        assertFalse(store.streamerMentions());
        String emotes = Sources.main("Emotes");
        String piece = Sources.method(emotes, "private static void piece(");
        assertTrue(piece.contains("if (ChatReply.isStreamer(p.text.substring(at[0], at[1]), m.streamer))"));
        assertEquals("one colour for every name", piece.indexOf("ForegroundColorSpan"), piece.lastIndexOf("ForegroundColorSpan"));
        assertTrue("given before it's known whose name it is", piece.indexOf("ForegroundColorSpan") < piece.indexOf("isStreamer("));
        assertTrue("the mark draws nothing", emotes.contains("static final class StreamerMark {"));
        assertFalse("the switch is only the box's", emotes.contains("streamerMentions()"));
        assertTrue(Sources.main("LiveChat").contains("streamer = c == null ? java.util.Collections.emptySet() : ChatReply.names(c.name, c.login, c.id);"));
        assertTrue(Sources.main("ChatPanel").contains("streamer = ChatReply.names(video.channelName, video.channelLogin, video.channelId);"));
        assertTrue("a past stream's lines follow a change too", Sources.main("ChatPanel").contains("LiveChat.filterLines(lines(), store, emoteService);"));
        List<Object> off = LiveChat.filterKey(store);
        store.setStreamerMentions(true);
        assertNotEquals("…as the settings it watches have it", off, LiveChat.filterKey(store));
        // Its switch: the TV's settings, the website and the stream's chat options
        assertTrue(Sources.main("SettingsActivity").contains("store.streamerMentions(), store::setStreamerMentions);"));
        assertTrue(Sources.main("WebSettings").contains("s::streamerMentions, s::setStreamerMentions);"));
        assertTrue(Sources.method(Sources.main("ChatMenu"), "    private void highlight(Highlight h,").contains("switchRow(\"📣  Highlight streamer mentions\", store.streamerMentions(), \"On\", \"Off\", store::setStreamerMentions)"));
        ScreensTest.inOrder(Sources.method(Sources.main("ChatMenu"), "    private Sheet.Row switchRow("), "return new Sheet.Row(title, on ? onWord : offWord, () -> set.accept(!on), true);");
        assertTrue(Backup.valid("settings", "streamerMentions", "b", false));
        assertFalse(Backup.valid("settings", "streamerMentions", "s", "false"));
    }

    @Test
    public void theChannelsEmotesShowInAQuote() {
        ChatReply r = ChatReply.withWords(ChatReply.of("Comet", Arrays.asList(text("so catJAM good"))), Collections.singletonMap("catJAM", "https://pics.example/cat"));
        assertEquals("so [catJAM] good", read(r.said));
        assertNull(ChatReply.withWords(null, Collections.singletonMap("a", "b")));
    }

    @Test
    public void namesWithAnAtAreFound() {
        assertEquals("@Comet_Kid @orbit-fan.2", names("@Comet_Kid, and (@orbit-fan.2)!"));
        assertEquals("a full stop isn't part of it", "@Comet", names("ask @Comet."));
        assertEquals("Odysee's handles", "@Comet:5 @Orbit", names("@Comet:5 hi @Orbit: yes"));
        assertEquals("any script", "@彗星 @ольга @नमस्ते", names("hi @彗星 @ольга @नमस्ते"));
        assertEquals("no address, no lone sign", "", names("me@mail.example @ 5 https://site.example/@comet @@ @_@x"));
    }

    /** Every service's line goes through the same drawing: the quote first, the names marked in what's said, not in the quote or support. */
    @Test
    public void everyChatDrawsThemTheSameWay() throws Exception {
        String emotes = Sources.main("Emotes"), draw = Sources.method(emotes, "static SpannableStringBuilder spannable(");
        assertTrue(draw.indexOf("if (m.reply != null) quote(c, b, m, textPx, store);") < draw.indexOf("if (m.badges != null)"));
        assertTrue(draw.contains("if (m.reply != null) quote(c, b, m, textPx, store);"));
        String piece = Sources.method(emotes, "private static void piece(");
        assertTrue(piece.indexOf("if (kind != Pending.EMOTE) return;") > 0);
        assertTrue(piece.indexOf("ChatReply.mentions(p.text)") > piece.indexOf("if (kind != Pending.EMOTE) return;"));
        String live = Sources.main("LiveChat"), replay = Sources.main("ChatPanel");
        assertTrue(live.contains("ChatReply.withWords(reply, w)"));
        assertTrue(replay.contains("ChatReply.withWords(m.reply, words)"));
        assertTrue("Kick, live", live.contains("counted(first && !early.contains(m), x.roles), NO_SUPPORT, x.reply, false, x.at);"));
        assertTrue("Kick, live, over its feed", live.contains("counted(false, x.roles), NO_SUPPORT, x.reply, false, x.at);"));
    }

    /**
     * A chatter you hid isn't read in someone else's quote, on new lines and on those already shown: the line that
     * answers them is hidden whole, or (replies to them shown) their words are taken out of it.
     */
    @Test
    public void aHiddenChatterIsntQuoted() throws Exception {
        String live = Sources.main("LiveChat");
        assertTrue(Sources.method(live, "static void tag(View line, String user, boolean emoteOnly, boolean bot, int support, Store store, Service service, String answers, String said) {")
                .contains("int answersHidden = replyFlag(line, store, service);"));
        assertTrue(Sources.method(live, "static void applyFilters(").contains("int answersHidden = replyFlag(v, store, service);"));
        ScreensTest.inOrder(Sources.method(live, "    static int replyFlag(View line, Store store, Service service) {"),
                "if (!(about instanceof String[])) return 0;", "if (!aboutHidden((String[]) about, store, service)) return 0;",
                "if (store.hideHiddenReplies()) return HIDDEN_REPLY;",
                "if (line instanceof TextView) ChatReply.dropHidden((TextView) line, store, service);", "return 0;");
        String drop = Sources.method(Sources.main("ChatReply"), "static void dropHidden(");
        assertTrue(drop.contains("if (all.length == 0 || !store.chatterHidden(service, all[0].to)) return;"));
        assertTrue("taken-out support goes back in its place", drop.contains("Support.shift(line, from - to);"));
    }
}

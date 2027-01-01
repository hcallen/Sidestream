package app.rewind;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

/**
 * Multi-view "Merge chats" (All streams, off by default): every stream's chat in one, each line starting with its
 * stream's name; each stream's own choice to show its chat counts there, and each line keeps its own stream's filters.
 */
public class MergedChatTest {

    /** With chats merged, a stream's own choice wins; else (and until it chooses) the setting for every stream. */
    @Test
    public void eachStreamsOwnChoice() {
        assertTrue(StreamView.wantedChat(false, false, true)); // not merged: the setting, whatever was chosen while merged
        assertFalse(StreamView.wantedChat(false, true, false));
        assertFalse(StreamView.wantedChat(true, false, true)); // merged: this stream's chat turned off
        assertTrue(StreamView.wantedChat(true, true, false)); // merged: turned on though the setting is off
        assertTrue(StreamView.wantedChat(true, null, true)); // merged, no choice yet: the setting
        assertFalse(StreamView.wantedChat(true, null, false));
    }

    /** Off by default, a row in All streams, and while merged every stream's chat runs (not only the highlighted one's). */
    @Test
    public void optionAndRouting() throws Exception {
        String store = DriftTest.src("Store.java");
        assertTrue(store.contains("return settings.getBoolean(\"mvMergeChat\", false);"));
        assertTrue(Backup.valid("settings", "mvMergeChat", "b", true)); // restored from a backup as the on/off it is
        assertFalse(Backup.valid("settings", "mvMergeChat", "s", "true"));
        String mv = DriftTest.src("MultiView.java");
        int all = mv.indexOf("rows.add(Sheet.Row.heading(I18n.t(\"All streams\")));");
        int row = mv.indexOf("rows.add(new Sheet.Row(\"💬  Merge chats\"");
        assertTrue(all > 0 && row > all); // in the All streams part of the options
        assertTrue(mv.contains("return store.multiMergeChat() && panes.size() > 1;")); // only with several streams
        String sv = DriftTest.src("StreamView.java");
        assertTrue(sv.contains("return host.count() <= 1 || host.isActive(this) || merging();"));
        assertTrue(sv.contains("ChatLines to = merging() && can && chatWanted(video() == null) ? host.mergedChat() : null;"));
        // the one place every chat line goes through sends it on, marked with its stream
        String lines = DriftTest.src("ChatLines.java");
        assertTrue(lines.contains("if (into != null) {\n            t.setTag(R.id.chat_owner, this);\n            if (mark != null) {\n                t.setText(android.text.TextUtils.concat(mark, t.getText()));"));
        assertTrue(lines.contains("            }\n            into.addLine(t);\n            return;"));
        // every chat panel of both players is routed, and leaves the merged chat when its stream closes
        for (String player : new String[]{"NativeStream.java", "WebStream.java"}) {
            String src = DriftTest.src(player);
            assertTrue(player, src.contains("if (liveChat != null && liveChat.panel() != null) out.add(liveChat.panel());"));
            assertTrue(player, src.contains("if (chat != null) out.add(chat);"));
            assertTrue(player, src.contains("        if (released) return;\n        leaveMergedChat();"));
            assertTrue(player, Sources.method(src, "    void relayout() {").contains("routeChat();")); // inside relayout itself
            assertTrue(player, src.contains("liveChat = newLiveChat(this::syncLiveBarMargin);"));
        }
        assertTrue(Sources.method(DriftTest.src("StreamView.java"), "    final LiveChat newLiveChat(Runnable onVisibilityChanged) {").contains("chat.wanted = () -> chatWanted(true);"));
        String web = DriftTest.src("WebStream.java");
        assertTrue(web.contains("if (feed != null) out.add(feed);")); // Twitch past streams, read off the page
        assertTrue(web.contains("if (ytFeed != null) out.add(ytFeed);")); // YouTube past streams, read off its chat page
        // the chat menus show and change this stream's own choice
        String menu = DriftTest.src("ChatMenu.java");
        assertTrue(menu.contains("v.chatWanted(true) ? \"On\" : \"Off\", () -> v.toggleChat(true)"));
        assertTrue(menu.contains("v.chatWanted(false) ? \"On\" : \"Off\", v::toggleReplayChat"));
        // its own panel stays hidden while its lines go to the merged chat
        assertTrue(DriftTest.src("LiveChat.java").contains("boolean shown = on && lines && !nativePanel.merged();"));
        assertTrue(DriftTest.src("NativeStream.java").contains("boolean on = chatWanted(false) && chatHere() && chat.available() && !chat.merged();"));
        assertTrue(web.contains("return replayRuns() && !merging();"));
    }

    /**
     * Each line keeps its own stream's filters in the merged chat: its flags (emote-only, bot, support, removed) and its
     * service, so a chatter hidden on one service is hidden there, and lines of other services aren't.
     */
    @Test
    public void eachLineKeepsItsStreamsFilters() throws Exception {
        String live = DriftTest.src("LiveChat.java");
        assertTrue(live.contains("line.setTag(R.id.chat_service, service);"));
        assertTrue(live.contains("Service service = serviceOf(v, defaultService);"));
        assertTrue(live.contains("if (store.chatterHidden(service, (String) sender)) flags |= HIDDEN_USER;"));
        // filter changes are applied where the lines are (the merged chat), for live chat and chat replay alike
        assertTrue(live.contains("filterLines(nativePanel.lines(), store, currentChannel == null ? null : currentChannel.service);"));
        // (once for the column all its streams share, not once for each of them)
        assertTrue(live.contains("if (!filtered.same(at, filterKey(store))) applyFilters(at, store, service);"));
        assertTrue(DriftTest.src("ChatPanel.java").contains("LiveChat.filterLines(lines(), store, emoteService);"));
        // a moderator's removal marks only its own stream's lines there
        assertTrue(live.contains("!(v.getTag(R.id.chat_msg) instanceof String[]) || !nativePanel.owns(v)) continue;"));
        // the flags themselves: each kind hidden only by its own filter
        int emoteOnly = LiveChat.flags(true, false, LiveChat.NO_SUPPORT, false);
        int bot = LiveChat.flags(false, true, LiveChat.NO_SUPPORT, false);
        assertTrue(LiveChat.hidden(emoteOnly, true, false, true, true));
        assertFalse(LiveChat.hidden(emoteOnly, false, true, true, true));
        assertTrue(LiveChat.hidden(bot, false, true, true, true));
        assertFalse(LiveChat.hidden(bot, true, false, true, true));
    }

    /**
     * Each stream's lines start with the streamer's profile picture, small and round; without one, a circle with the
     * start of their handle: one letter or digit, more where two streams start alike, numbered when still alike.
     */
    @Test
    public void streamsToldApart() throws Exception {
        assertArrayEquals(new String[]{"C", "D"}, ChatLines.shortHandles(new String[]{"chessowl", "DawnGlider"}));
        assertArrayEquals(new String[]{"CH", "CL"}, ChatLines.shortHandles(new String[]{"Chessowl", "clara"}));
        assertArrayEquals(new String[]{"MO", "MA", "ME", "S"}, ChatLines.shortHandles(new String[]{"Moon", "Mars", "Mercury", "Stars"}));
        assertArrayEquals(new String[]{"X", "1"}, ChatLines.shortHandles(new String[]{"x", "123abc"})); // a digit too
        assertArrayEquals(new String[]{"L1", "L2"}, ChatLines.shortHandles(new String[]{"@lofi_room", "Lofi Room"})); // the same handle
        assertArrayEquals(new String[]{"?", "A"}, ChatLines.shortHandles(new String[]{"", "abc"}));
        assertArrayEquals(new String[]{"AB", "ABC"}, ChatLines.shortHandles(new String[]{"ab", "abc"}));
        // numbered, but never as another stream's own handle reads ("L1" is taken by "l1")
        assertArrayEquals(new String[]{"L2", "L3", "L1"}, ChatLines.shortHandles(new String[]{"lofi", "lofi", "l1"}));
        // the letters drawn on a circle, like a chatter's initial
        assertEquals("badge:initial:123456:CH", Badges.drawnText("CH", 0xFF123456));
        assertEquals(Badges.initial("misterWiggles", 0xFF8A2BE2), Badges.drawnText("M", 0xFF8A2BE2));
        String sv = DriftTest.src("StreamView.java");
        // the picture when there is one and it loads, else the letters; letters as text until then
        assertTrue(sv.contains("Emotes.Pic got = Emotes.cached(pic.isEmpty() ? Badges.drawnText(letters, color) : pic);"));
        assertTrue(sv.contains("chatMark = got == null || got.still == null ? ChatLines.mark(letters, color) : ChatLines.mark(Emotes.round(a, got.still, size), gap);"));
        // the picture loads off the main thread, then the mark is made again with it
        assertTrue(sv.contains("boolean loaded = Emotes.fetch(pic) != null;"));
        assertTrue(sv.contains("if (loaded) main.post(() -> {"));
        assertTrue(sv.contains("if (!released) routeChat();"));
        assertTrue(sv.contains("CharSequence mark = to == null ? null : chatMark();"));
    }

    /**
     * With chats merged the chat options are the merged chat's, under All streams, for every stream at once (one
     * stream's Chat menu doesn't offer them); a row shows where any stream can use it, and a change reaches them all.
     */
    @Test
    public void mergedChatOptionsUnderAllStreams() throws Exception {
        String menu = DriftTest.src("ChatMenu.java");
        assertTrue(menu.contains("if (shown && lc != null && !v.merging()) rows.add(optionsRow(true));"));
        assertTrue(menu.contains("if (shown && !v.merging()) rows.add(optionsRow(false));"));
        assertTrue(menu.contains("Sheet.show(v.a, several ? \"Merged chat options\" : \"Chat options\", rows -> {"));
        ScreensTest.inOrder(menu, "boolean own = several || live || v.ownReplayPanel();", "group(rows, \"Messages\", messageRows(own, all, again));", "group(rows, \"Appearance\", appearanceRows(own, all, again));");
        assertTrue(menu.contains("if (!own || hasBadges(all)) rows.add(badgesRow(all));"));
        // a setting changed there reaches every stream shown: the player watches the settings
        assertTrue(DriftTest.src("MultiView.java").contains("for (Pane pane : panes) if (pane.s != null && !pane.s.released) pane.s.refreshChatFilters();"));
        assertTrue(menu.contains("ChatLayout.overVideo(v.store) || !own || v.hasBadges() || v.hasAvatars()), () -> options(live), false).opens();"));
        String mv = DriftTest.src("MultiView.java");
        assertTrue(mv.contains("if (chatSizeChanged) for (StreamView s : on) s.chatTextSizeChanged();")); // the player follows the saved size
        int all = mv.indexOf("rows.add(Sheet.Row.heading(I18n.t(\"All streams\")));");
        int row = mv.indexOf("rows.add(new Sheet.Row(\"⚙  Merged chat options\", ChatMenu.mergedDescription(all),");
        assertTrue(all > 0 && row > all);
        // Only while merging, and while a stream in it shows its chat: with every one hidden they have nothing to act on.
        ScreensTest.inOrder(mv.substring(all, row), "boolean shown = false;", "for (Pane p : panes) shown |= chatShows(p.s);", "if (mergingChats() && shown) {");
        assertTrue(mv.contains("() -> ChatMenu.merged(all, () -> s.reopenMenu(\"⚙\")), false).opens());"));
    }

    @Test
    public void descriptionNamesOnlyAvailableChatOptions() {
        assertEquals("the groups inside, by the names of Settings' pages", "Position & size · Highlights · Messages · Appearance", ChatMenu.description(true, true, true));
        assertEquals("a page's own chat replay has no highlights of ours", "Position & size · Appearance", ChatMenu.description(false, false, true));
        assertEquals("Position & size · Highlights · Messages", ChatMenu.mergedDescription(java.util.Collections.emptyList()));
        assertEquals("Twitch's own chat page: its lines get no boxes", "Position & size · Messages · Appearance", ChatMenu.description(false, true, true));
    }

    /**
     * Highlights is inside Chat options, right under Chat text size (owner, 2026-12-28), for one stream's chat and for
     * the merged chat alike: one row, in the rows both share, and none in the Chat menu itself.
     */
    @Test
    public void highlightsSitsUnderChatTextSizeInChatOptions() throws Exception {
        String menu = DriftTest.src("ChatMenu.java");
        String options = Sources.method(menu, "    private void options(boolean live, List<StreamView> all, Runnable onBack) {");
        assertTrue("right after the text size: only the name of its group between them",
                options.contains("if (own) rows.add(textSizeRow(again));\n            group(rows, \"Messages\", messageRows(own, all, again));"));
        String messages = Sources.method(menu, "    private List<Sheet.Row> messageRows(boolean own, List<StreamView> all, Runnable again) {");
        assertEquals("the first of its group", messages.indexOf("rows.add("), messages.indexOf("rows.add(highlightsRow(all, back(again, HIGHLIGHTS)));"));
        assertEquals("one Highlights row, in Chat options", 1, Sources.count(menu, "rows.add(highlightsRow("));
        for (String rows : new String[]{"    private void liveRows(List<Sheet.Row> rows) {", "    private void replayRows(List<Sheet.Row> rows) {"})
            assertFalse("not in the Chat menu itself", Sources.method(menu, rows).contains("highlightsRow("));
    }

    /** From the review of the merged chat: what broke it, kept fixed. */
    @Test
    public void mergedChatHoldsUp() throws Exception {
        String mv = DriftTest.src("MultiView.java");
        // a stream still being made (its pane's stream not set yet) asks for its letters without a crash
        assertTrue(mv.contains("if (p.s == null || p.s.released) continue;"));
        // the column (and merged chat) only for a chat that can show; merging offered only with two of them
        assertTrue(mv.contains("return s != null && !s.released && s.chatCanShow() && s.chatWanted(s.video() == null);"));
        // offered with two chats to merge, and always while merging (so it can be turned off)
        assertTrue(mv.contains("if (mergingChats() || chatsThatCanShow() > 1) rows.add(new Sheet.Row(\"💬  Merge chats\""));
        assertTrue(DriftTest.src("StreamView.java").contains("return c != null && c.service.liveChat();")); // its live mark may come later
        assertTrue(mv.contains("boolean on = mergedChat() != null && columnShown();"));
        // under alerts and hints: added once just above the chat column, never brought to the front
        assertTrue(mv.contains("root.addView(merged, root.indexOfChild(chatColumn) + 1,"));
        assertFalse(mv.contains("merged.bringToFront()"));
        String sv = DriftTest.src("StreamView.java");
        assertTrue(sv.contains("if (couldChat != null && couldChat != can) host.changed(this);"));
        // support taken out of a merged line comes back after the mark; the note returns when no lines are left
        String cl = DriftTest.src("ChatLines.java");
        assertTrue(cl.contains("Support.shift(t, mark.length());"));
        assertTrue(cl.contains("if (getChildCount() == 0 && note != null) addView(note);"));
        assertTrue(DriftTest.src("Support.java").contains("if (out instanceof Label) ((Label) out).at += by;"));
        // a live chat starting over takes its lines out of the merged chat too
        assertTrue(DriftTest.src("LiveChat.java").contains("nativePanel.startOver(nativeEmpty);"));
        // YouTube's replay: filters and text size reach its lines; after a seek, or when it starts feeding, it joins afresh
        String ws = DriftTest.src("WebStream.java");
        assertTrue(ws.contains("if (ytFeed != null) ytFeed.applyEmoteOnly();"));
        assertTrue(ws.contains("if (ytFeed != null) ytFeed.applyTextSize();"));
        assertTrue(ws.contains("if (feeding && !ytWasFeeding) ytJoined = false;"));
        assertTrue(ws.contains("ytFeed.clearLines();\n            ytJoined = false;"));
        assertTrue(ws.contains("main.post(() -> to.push(said, YT_FEED_MS));"));
        // a picture known later, or already in memory, still replaces the letters on its next lines
        String svp = DriftTest.src("StreamView.java");
        assertTrue(svp.contains("if (!pic.equals(pictureShown)) {"));
        assertTrue(svp.contains("pictureShown = pic;\n            main.post(() -> {\n                if (!released) routeChat();"));
        // merging stops: the hidden feed and its thread go
        assertTrue(ws.contains("if (!ytFeeding()) {\n            if (ytFeed != null) {"));
        assertTrue(ws.contains("ytFeed.release();\n                root.removeView(ytFeed);\n                ytFeed = null;"));
        // a hidden stream's Chat stats (another stream highlighted) doesn't keep counting on screen
        String cs = DriftTest.src("ChatStats.java");
        assertTrue(cs.contains("return panel.getVisibility() == View.VISIBLE && health.panelsShown();"));
        assertTrue(cs.contains("health.onShown = () -> {"));
    }

    /** YouTube's chat page, live or replay, read into one line the same way (the merged chat gets replays this way). */
    @Test
    public void youTubeLineFromItsChatPage() throws Exception {
        JSONObject member = new JSONObject("{\"id\":\"m1\",\"u\":\"@skyWatcher\",\"t\":\"member\",\"p\":[[\"clear skies \"],"
                + "[\":wave:\",\"https://yt3.ggpht.com/wave.png\"]],\"paid\":false,\"a\":\"\",\"ph\":\"https://yt4.ggpht.com/sky.jpg\"}");
        ChatSource.Message m = LiveChat.youTubeMessage(member);
        assertEquals("skyWatcher", m.user); // without YouTube's @
        assertEquals(0xFF2BA640, m.color); // YouTube's member green
        assertEquals(2, m.parts.size());
        assertEquals("clear skies ", m.parts.get(0).text);
        assertEquals("https://yt3.ggpht.com/wave.png", m.parts.get(1).url);
        assertEquals("https://yt4.ggpht.com/sky.jpg", m.badges.get(0).url); // their profile picture first
        assertEquals(LiveChat.NO_SUPPORT, m.support);
        assertEquals("m1", m.id);

        JSONObject paid = new JSONObject("{\"id\":\"p1\",\"u\":\"Orbit Fan\",\"t\":\"\",\"p\":[[\"thanks!\"]],\"paid\":true,\"a\":\"US$4.99\",\"ph\":\"\"}");
        ChatSource.Message s = LiveChat.youTubeMessage(paid);
        assertEquals(LiveChat.WITH_SUPPORT, s.support);
        assertEquals("💰\u00a0US$4.99\n", s.parts.get(0).text); // the amount (kept on one line), then what they said
        assertEquals("thanks!", s.parts.get(1).text);

        assertNull(LiveChat.youTubeMessage(new JSONObject("{\"u\":\"\",\"p\":[[\"hi\"]]}"))); // no name
        assertNull(LiveChat.youTubeMessage(new JSONObject("{\"u\":\"quiet\",\"p\":[]}"))); // nothing said, no support
    }

    /**
     * A closing stream leaves the merged chat for good: release() pauses after leaving it, and a pause can lay the
     * stream out again, which routes its chat; a released stream's lines must not join again (the merged chat would
     * keep a closed stream's panel). Source check: a StreamView needs a real screen.
     */
    @Test
    public void closedStreamNeverRejoins() throws Exception {
        String s = DriftTest.src("StreamView.java");
        int route = s.indexOf("    void routeChat() {");
        assertTrue(route > 0);
        String body = s.substring(route, s.indexOf("\n    }\n", route));
        int guard = body.indexOf("if (released) {"), join = body.indexOf("host.mergedChat()");
        assertTrue("released streams return before joining", guard > 0 && join > guard);
        assertTrue(body.substring(guard, join).contains("leaveMergedChat();\n            return;"));
    }
}

package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/** Chatters' profile pictures before their names (YouTube, Rumble), under their own setting, on by default like badges. */
public class ChatAvatarsTest {
    @Test
    public void pictureGoesInFrontOfTheBadges() {
        Emotes.Part mod = new Emotes.Part("", "https://example.org/mod.png");
        List<Emotes.Part> badges = Collections.singletonList(mod);
        List<Emotes.Part> both = Badges.withAvatar("https://example.org/a.jpeg", badges);
        assertEquals(2, both.size());
        assertEquals(Badges.AVATAR, both.get(0).text);
        assertEquals("https://example.org/a.jpeg", both.get(0).url);
        assertSame(mod, both.get(1));
        assertEquals(1, Badges.withAvatar("https://example.org/a.jpeg", null).size()); // no badges: just the picture
        // No picture (or not a safe link): the badges as they were
        assertSame(badges, Badges.withAvatar("", badges));
        assertSame(badges, Badges.withAvatar(null, badges));
        assertSame(badges, Badges.withAvatar("http://example.org/a.jpeg", badges));
        assertNull(Badges.withAvatar("", null));
        // Kept through the badge lookup that every chat line goes through
        List<Emotes.Part> resolved = Badges.resolve(both, "chan");
        assertEquals(Badges.AVATAR, resolved.get(0).text);
        assertEquals(Arrays.asList("https://example.org/a.jpeg", "https://example.org/mod.png"), Arrays.asList(resolved.get(0).url, resolved.get(1).url));
    }

    /** A chatter with no picture gets their initial in their name's colour (Rumble's own chat does the same), not a gap. */
    @Test
    public void noPictureGivesTheirInitial() {
        List<Emotes.Part> line = Badges.withAvatar("", null, "misterWiggles", 0xFF8A2BE2);
        assertEquals(1, line.size());
        assertEquals(Badges.AVATAR, line.get(0).text);
        assertEquals("badge:initial:8A2BE2:M", line.get(0).url);
        assertTrue(Badges.isDrawn(line.get(0).url));
        assertEquals("badge:initial:00AAFF:É", Badges.withAvatar(null, null, "éva", 0x0000AAFF).get(0).url);
        assertEquals("https://example.org/a.jpeg", Badges.withAvatar("https://example.org/a.jpeg", null, "x", 0).get(0).url);
        assertNull(Badges.withAvatar("", null, " ", 0)); // no name: nothing
    }

    /** A picture that comes for a line on screen takes its initial's place: drawn again, with no new layout, only where it takes the same room. */
    @Test
    public void aLatePictureOfTheSameSizeNeedsNoLayout() throws Exception {
        assertTrue(Badges.Span.sameRoom(42, 42, 11, 42, 42, 11));
        assertFalse("nothing kept a badge's place: laid out", Badges.Span.sameRoom(0, 0, 0, 36, 36, 8));
        assertFalse(Badges.Span.sameRoom(42, 42, 11, 50, 42, 11));
        assertFalse("the text size changed meanwhile", Badges.Span.sameRoom(42, 42, 11, 42, 50, 11));
        assertFalse(Badges.Span.sameRoom(42, 42, 11, 42, 42, 8));
        String em = Sources.main("Emotes");
        String arrived = Sources.method(em, "    private static void arrived(String url, Pic pic) {");
        ScreensTest.inOrder(arrived, "((Badges.Span) p.standIn).take((Badges.Span) span)", "p.done = true;", "line.invalidate();", "continue;",
                "new SpannableStringBuilder(text)", "line.setText(b);");
        assertTrue("not loaded again when settings change", Sources.method(em, "    static void fill(android.widget.TextView line, boolean avatarsShown) {").contains("if (p.done || "));
        String span = Sources.main("Badges");
        assertTrue(span.contains("return taken != null ? taken : super.getDrawable();"));
    }

    /** A profile picture that moves can't be drawn round: every line of that chatter shows their initial, not only the first. */
    @Test
    public void aMovingPictureShowsTheInitial() throws Exception {
        String em = Sources.main("Emotes");
        assertTrue(Sources.method(em, "    private static Badges.Span badgeSpan(").contains("if (pic.still == null) return null;"));
        ScreensTest.inOrder(Sources.method(em, "    static SpannableStringBuilder spannable("), "if (pic == null || (avatar && span == null)) {",
                "Badges.initial(user, color)", "span = drawn == null ? noBadge()", "if (pic == null) wait = new Pending(", "if (span == null) continue;");
    }

    /** Only where the chat has them: YouTube (its own chat page) and Rumble (each chatter's or channel's picture). */
    @Test
    public void onlyWhereChatsHaveThem() throws Exception {
        for (Service s : Service.values()) assertEquals(s.name(), s == Service.YOUTUBE || s == Service.RUMBLE, StreamView.avatarsIn(s));
        String live = DriftTest.src("LiveChat.java");
        assertTrue(live.contains("String picture = J.first(as == null ? \"\" : J.str(as, \"image.1\"), user == null ? \"\" : J.str(user, \"image.1\"));"));
        assertTrue(live.contains("Badges.withAvatar(picture, Badges.rumble("));
        assertTrue(live.contains("Badges.rumble(user == null ? null : user.optJSONArray(\"badges\"), known), name, color);")); // no picture: their initial
        assertTrue(DriftTest.src("WebStream.java").contains("(store.chatAvatars() ? \"\" : \"#author-photo{display:none!important}"));
        // In the chat options of live chat and of chat replay, YouTube's own replay page included
        String menu = DriftTest.src("ChatMenu.java");
        assertTrue(Sources.method(menu, "    private static boolean hasAvatars(List<StreamView> all) {").contains("for (StreamView s : all) if (s.hasAvatars()) return true;")); // where any stream has them
        assertTrue("whoever draws the chat", Sources.method(menu, "    private List<Sheet.Row> appearanceRows(boolean own, List<StreamView> all, Runnable again) {").contains("\n        if (hasAvatars(all)) rows.add(avatarsRow(all));"));
    }

    /** Its own switch, on by default like badges, drawn round, and lines already shown follow a change. */
    @Test
    public void ownSettingOnByDefault() throws Exception {
        String store = DriftTest.src("Store.java");
        assertTrue(store.contains("settings.getBoolean(\"chatBadges\", true)"));
        assertTrue(store.contains("settings.getBoolean(\"chatAvatars\", true)"));
        String em = DriftTest.src("Emotes.java");
        assertTrue(em.contains("r.setCircular(true);"));
        assertTrue(em.contains("avatar ? store::chatAvatars : store::chatBadges"));
        assertTrue("a past stream's lines follow a change too", DriftTest.src("ChatPanel.java").contains("LiveChat.filterLines(lines(), store, emoteService);")
                && DriftTest.src("LiveChat.java").contains("store.chatBadges(), store.chatAvatars(), store.streamerMentions(),"));
        // On the TV's settings and the phone page alike
        assertTrue(DriftTest.src("SettingsActivity.java").contains("toggle(\"chatAvatars\", store.chatAvatars(), store::setChatAvatars);"));
        assertTrue(DriftTest.src("WebSettings.java").contains("chat.bool(\"chatAvatars\", SettingsActivity.label(\"chatAvatars\"), SettingsActivity.note(\"chatAvatars\"), s::chatAvatars, s::setChatAvatars);"));
    }

    /** Changed on the phone page while a stream plays: lines already shown follow (they used to wait for the stream to reopen). */
    @Test
    public void phoneChangesReachAPlayingChat() throws Exception {
        for (String k : new String[]{"chatBadges", "chatAvatars", "streamerMentions", "hideEmoteOnly", "hideBots", "showSupport", "showRemoved", "highlightRemoved", "hiddenChatters_KICK"})
            assertTrue(k, MultiView.chatFilterKey(k));
        for (String k : new String[]{"chatSize", "chatArea", "lang"}) assertEquals(String.valueOf(k), false, MultiView.chatFilterKey(k));
        String player = DriftTest.src("MultiView.java");
        assertTrue("all at once: a backup restored", MultiView.chatFilterKey(null));
        ScreensTest.inOrder(player, "if (chatFilterKey(key)) {", "main.post(refreshFilters);");
        ScreensTest.inOrder(player, "private final Runnable refreshFilters = () -> {", "pane.s.refreshChatFilters();");
        assertTrue(DriftTest.src("WebStream.java").contains("if (ytChat != null) styleYtChat();"));
    }

    /** YouTube's live chat is drawn by Sidestream from YouTube's own page: the reader picks up each chatter's picture. */
    @Test
    public void youTubeLiveChatReadsPictures() throws Exception {
        assertTrue(LiveChat.YT_READ.contains("ph=e.querySelector('#author-photo img')"));
        assertTrue(LiveChat.YT_READ.contains("ph:ph&&ph.src&&ph.src.indexOf('https://')==0?ph.src:''"));
        // each line read gets its picture first (see MergedChatTest for the whole line), and live chat posts it so
        org.json.JSONObject m = new org.json.JSONObject("{\"u\":\"Comet Kid\",\"p\":[[\"hi\"]],\"ph\":\"https://yt4.ggpht.com/c.jpg\"}");
        assertEquals("https://yt4.ggpht.com/c.jpg", LiveChat.youTubeMessage(m).badges.get(0).url);
        assertTrue(DriftTest.src("LiveChat.java").contains("post(line.user, line.color, line.parts, line.badges, Service.YOUTUBE,"));
    }

    /** A picture per chatter fills the saved pictures quickly: the oldest go once over the limit, in a long chat too. */
    @Test
    public void savedPicturesStayBounded() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("pics").toFile();
        try {
            for (int i = 0; i < 10; i++) {
                java.io.File f = new java.io.File(dir, i + ".png");
                java.nio.file.Files.write(f.toPath(), new byte[100]);
                assertTrue(f.setLastModified(1_000_000L + i * 1000L));
            }
            Emotes.pruneDir(dir, 1000, 600); // at the limit: nothing goes
            assertEquals(10, dir.listFiles().length);
            Emotes.pruneDir(dir, 900, 600); // over: the oldest go until 600 bytes are left
            List<String> left = new java.util.ArrayList<>();
            for (java.io.File f : dir.listFiles()) left.add(f.getName());
            Collections.sort(left);
            assertEquals(Arrays.asList("4.png", "5.png", "6.png", "7.png", "8.png", "9.png"), left);
        } finally {
            for (java.io.File f : dir.listFiles()) assertTrue(f.delete());
            assertTrue(dir.delete());
        }
        // Trimmed again while running (it used to be only once, at the first Twitch, Kick or Rumble chat)
        String em = DriftTest.src("Emotes.java");
        assertTrue(Sources.method(em, "    private static void saveStill(File f, Bitmap b) {").contains("writeFile(f, out -> {")); // counted there, as a moving one is
        assertTrue(em.contains("            tmp.delete();\n            return false;\n        }\n        saved();\n        return true;")); // after the file is in place
        assertTrue(em.contains("if (savedSincePrune.incrementAndGet() % PRUNE_EVERY != 0) return;"));
    }
}

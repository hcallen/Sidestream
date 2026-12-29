package app.rewind;

import org.junit.Test;

import java.io.InputStream;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Run the actual player wrapper offline with a deterministic Twitch player in Node.js. */
public class EmbedTest {
    @Test public void companionPolling() throws Exception {
        String page = Sources.page();
        java.util.regex.Matcher fmt = java.util.regex.Pattern.compile("function fmt\\(s\\)\\{[^\n]*\\}").matcher(page);
        assertTrue(fmt.find());
        runScript("/companion-poll.js", fmt.group() + "\n" + page.substring(page.indexOf("var offline="), page.indexOf("// ◀ ▶ ▲ ▼")));
    }

    /** The page makes itself again in the TV's new language, but not over anything unsaved, nor because a browser translated it. */
    @Test
    public void languageChangeReload() throws Exception {
        String page = Sources.page();
        runScript("/page-reload.js", page.substring(page.indexOf("var sending=0;"), page.indexOf("function loadS()"))
                + page.substring(page.indexOf("function unsaved()"), page.indexOf("\nfunction keyState(", page.indexOf("function showNow("))));
    }

    /** What a browser would write in its own language, the page writes itself: its file boxes' words and its questions' buttons. */
    @Test
    public void nothingIsLeftForTheBrowserToSay() throws Exception {
        String page = Sources.page();
        for (String own : new String[]{"WebPage", "WebHistory", "WebTwitch", "WebFollows", "WebSettings", "TwitchGuide", "Crashes"}) {
            assertEquals(own + " asks with the page's own question", 0, Sources.count(Sources.main(own).replace("browser's own confirm()", ""), "confirm(")
                    + Sources.count(Sources.main(own), "alert(") + Sources.count(Sources.main(own), "prompt("));
        }
        assertEquals(3, Sources.count(page, "type=file "));
        assertEquals("each file box has the page's words", 3, Sources.count(page, "<div class=file><b>Choose file</b><span></span><input type=file "));
        assertTrue("and the browser's lie unseen", page.contains(".file input{position:absolute;inset:0;width:100%;height:100%;opacity:0;"));
        runScript("/page-words.js", page.substring(page.indexOf("function ask("), page.indexOf("function histAsk("))
                + page.substring(page.indexOf("function fileSaid("), page.indexOf("function sendImport(")));
    }

    @Test
    public void twitchSwitching() throws Exception {
        String html = Embed.twitch("first", null, 0, false, 0);
        String script = html.substring(html.indexOf("<script>") + "<script>".length(), html.lastIndexOf("</script>"));
        runScript("/twitch-switch.js", script);
    }

    /** A YouTube video its channel won't let play embedded is reported, so it plays on YouTube's own page. */
    @Test
    public void youtubeEmbeddingOff() throws Exception {
        String html = Embed.youtube("abcdefghijk", 0, false, true, 0);
        String script = html.substring(html.indexOf("<script>") + "<script>".length(), html.indexOf("</script>"));
        runScript("/youtube-noembed.js", script);
        assertEquals("https://m.youtube.com/watch?v=abcdefghijk&t=95s", WebStream.youTubePageUrl("abcdefghijk", 95_400));
        assertEquals("https://m.youtube.com/watch?v=abcdefghijk", WebStream.youTubePageUrl("abcdefghijk", 0));
    }

    @Test
    public void youtubeSupport() throws Exception {
        runScript("/youtube-chat.js", LiveChat.YT_READ);
    }

    /** YouTube's chat replay hides support with nothing said while "Show support" is off. */
    @Test
    public void youtubeReplaySupportRows() throws Exception {
        runScript("/youtube-support-only.js", WebStream.YT_SUPPORT_ONLY);
    }

    /** …and draws support with words like any other message, without its card or amount; hidden chatters are found by name. */
    @Test
    public void youtubeReplayPlainSupport() throws Exception {
        runScript("/youtube-plain-support.js", WebStream.YT_FILTER, LiveChat.YT_READ,
                new org.json.JSONArray(Store.chatterNames("@TROLLName")).toString());
        assertTrue(WebStream.YT_PLAIN_CSS.contains("[data-rw-plain] #purchase-amount-column"));
        assertTrue(WebStream.YT_PLAIN_CSS.contains("[data-rw-plain] #header-primary-text"));
    }

    /**
     * Twitch's past-stream chat: cheers as Bits, support, emote-only, bots and hidden chatters hidden when asked, before
     * the emote words are loaded too (the real script, run).
     */
    @Test
    public void twitchReplayChat() throws Exception {
        // The sub pattern and labels as the app sends them (Support), so the page and the panel read sub lines alike.
        runScript("/twitch-replay-chat.js", WebStream.TWITCH_EMOTES_JS, org.json.JSONObject.quote(Support.PAGE_SUB),
                new org.json.JSONObject(Support.pageSubLabels()).toString(), org.json.JSONObject.quote(Support.PAGE_NOTICE),
                new org.json.JSONArray(Store.chatterNames("@RiverAtlas, TROLLNAME")).toString());
        // The app sends it as the chat is found, without waiting for the words (null until they're loaded).
        String s = Sources.main("WebStream");
        String send = Sources.method(s, "    private void sendTwitchEmotes() {");
        assertTrue(send.contains("if (web == null || !twitchVodPage) return;"));
        assertTrue(send.contains("twitchEmoteWords == NO_WORDS ? \"null\" : new JSONObject(twitchEmoteWords).toString()"));
        assertTrue(s.contains("if (twitchEmoteWords != sentEmoteWords) sendTwitchEmotes();"));
    }

    /**
     * Twitch's player shows only its video: no buttons or the boxes behind them, links, offline cards, ad banner
     * ("Catch … right after this ad break"), countdown ("Ad 0:15") or "Learn More"; nothing on other sites (the real script, run).
     */
    @Test
    public void twitchAdButtonHidden() throws Exception {
        runScript("/twitch-ad-overlay.js", Embed.TWITCH_AD_OVERLAY);
        assertTrue(DriftTest.src("TwitchWarm.java").contains("Embed.everyFrame(w, Embed.TWITCH_AD_OVERLAY);")); // every player has it
    }

    /**
     * Twitch's notices (e.g. "Audio for portions of this video has been muted…", a box a remote can't close) never show:
     * its past-stream page hides everything but the video and the chat replay, as its player frame hides all but the video.
     */
    @Test
    public void twitchPageShowsOnlyVideoAndChat() throws Exception {
        String s = DriftTest.src("WebStream.java");
        assertTrue(s.contains("\"html.__tw_on,html.__tw_on body{background:#000!important;overflow:hidden!important}\"\n"
                + "                    + \"html.__tw_on body *{visibility:hidden!important}\"\n"
                + "                    + \"html.__tw_on video.__tw_v{visibility:visible!important;"));
        assertTrue(s.contains("html.__tw_on.__tw_showchat .__tw_chat *{visibility:visible!important;"));
        assertTrue(s.contains("R.classList.toggle('__tw_on',on)"));
    }

    /**
     * YouTube's 720p60 and 1080p60 are offered on a TV whose WebView says no to frame rates over 30, and YouTube's frame
     * tells the embed page its Stream health, draws no focus ring (a blue square in the corner) and hides what YouTube
     * draws over a paused picture: its title, "More videos" and logo (the real script, run).
     */
    @Test
    public void youtubeFrame() throws Exception {
        runScript("/youtube-frame.js", Embed.YOUTUBE_FRAME);
        assertTrue(DriftTest.src("TwitchWarm.java").contains("Embed.everyFrame(w, Embed.YOUTUBE_FRAME);")); // every player has it
        // The embed page's side (asking the frame, showing its answer) runs in youtubeEmbeddingOff's page test.
    }

    /** The phone's Next box on the TV's Twitch sign-in page: next box on screen, then the button (the real script, run). */
    @Test
    public void twitchSignInNextBox() throws Exception {
        runScript("/twitch-next-box.js", TwitchPlayerLogin.NAV_JS);
        assertTrue(DriftTest.src("TwitchPlayerLogin.java").contains("web.evaluateJavascript(NAV_JS + \"(1,1)\", null);"));
    }

    /** Sound on Twitch's past-stream page stays as Sidestream wants it: the page muting itself later is undone (owner's report, 2026-12-20). */
    @Test
    public void twitchPastStreamKeepsItsSound() throws Exception {
        Video longStream = new Video(), shortStream = new Video();
        longStream.durationMs = 3_600_000;
        shortStream.durationMs = 30_000;
        runScript("/twitch-vod-sound.js", WebStream.TWITCH_VOD_POLL_JS,
                String.valueOf(WebStream.twitchVodMinSeconds(longStream)), String.valueOf(WebStream.twitchVodMinSeconds(shortStream)));
        String args = Sources.method(DriftTest.src("WebStream.java"), "private String twitchVodArgs(boolean pictureOnly)");
        assertTrue("the poll is told the sound wanted", args.contains("(pictureOnly ? \"null\" : String.valueOf(muted || holdingFirst))"));
        assertTrue("also when to leave a pre-roll alone", args.contains("twitchVodMinSeconds(video)"));
    }

    @Test
    public void twitchAudioClock() throws Exception {
        runScript("/twitch-volume.js", EvenVolume.script(true));
    }

    /** Runs a Node.js test from the resources with the script as {@code argv[2]} and any {@code more} values after it. */
    static void runScript(String path, String script, String... more) throws Exception {
        try (InputStream test = EmbedTest.class.getResourceAsStream(path)) {
            assertNotNull(test);
            java.util.List<String> cmd = new java.util.ArrayList<>(java.util.Arrays.asList("node", "-", script));
            cmd.addAll(java.util.Arrays.asList(more));
            Process node = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try {
                try (java.io.OutputStream input = node.getOutputStream()) {
                    test.transferTo(input);
                }
                assertTrue("Player test timed out", node.waitFor(10, TimeUnit.SECONDS));
                assertEquals(new String(node.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8),
                        0, node.exitValue());
            } finally {
                node.destroyForcibly();
            }
        }
    }
}

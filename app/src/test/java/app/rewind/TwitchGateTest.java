package app.rewind;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A Twitch recording the site won't play (found 2026-12-23 on a Fire TV: going back on a live stream of a channel whose
 * past streams are for subscribers only stayed black, and the loading screen only said "This stream isn't starting").
 * Twitch's page says why, in a notice over the video: the loading screen now says it too.
 */
public class TwitchGateTest {
    @Test public void theReasonIsTwitchsFirstSentenceWithoutTheCallToSubscribe() {
        // As read from Twitch's page on 2026-12-23, in English and in Spanish (the page follows the TV's language).
        assertEquals("This video is only available to subscribers.",
                WebStream.gateReason("This video is only available to subscribers. Sub now to watch and support Chess."));
        assertEquals("Este vídeo solo está disponible para suscriptores.",
                WebStream.gateReason("Este vídeo solo está disponible para suscriptores. Suscríbete ahora para ver a Chess y darle tu apoyo."));
        assertEquals("one sentence stays whole", "Only for subscribers.", WebStream.gateReason("  Only for subscribers.\n"));
        assertEquals("on one line", "Only for subscribers", WebStream.gateReason("Only\n   for\tsubscribers"));
    }

    @Test public void noNoticeIsNoReason() {
        assertEquals("", WebStream.gateReason(""));
        assertEquals("", WebStream.gateReason(null));
        assertEquals("", WebStream.gateReason(" \n "));
    }

    @Test public void aLongNoticeIsCutToFitTheScreen() {
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < 60; i++) words.append("word ");
        String cut = WebStream.gateReason(words.toString());
        assertEquals(120, cut.length());
        assertTrue(cut.endsWith("…"));
        assertTrue(cut.startsWith("word word word"));
        String fits = new String(new char[120]).replace('\0', 'a');
        assertEquals("120 letters fit as they are", fits, WebStream.gateReason(fits));
        assertEquals("one more is cut", fits.substring(0, 119) + "…", WebStream.gateReason(fits + "a"));
    }

    @Test public void thePageIsAskedOnlyWhileNothingPlaysAndTheLoadingScreenSaysItAtOnce() throws Exception {
        String ws = Sources.main("WebStream");
        assertEquals("[data-a-target=\"player-overlay-content-gate\"] strong", WebStream.TWITCH_GATE);
        // The notice's words (not its Subscribe button), looked for only while the video isn't playing.
        assertTrue(WebStream.TWITCH_VOD_POLL_JS.contains("var gt=m&&m.readyState>1?null:d.querySelector('" + WebStream.TWITCH_GATE + "');"));
        assertTrue(WebStream.TWITCH_VOD_POLL_JS.contains(",g:gt?gt.textContent:'',"));
        assertTrue(ws.contains("if (twitchVodPage && video != null) noteGate(o.optString(\"g\"));"));
        String note = Sources.method(ws, "    private void noteGate(String said) {");
        ScreensTest.inOrder(note, "video.unplayable = gateReason(said);", "if (!video.unplayable.isEmpty() && !helpShown && loading()) sayStuck();");
        // The same words as for any stream that won't start, with the reason in front; set once, not at every look.
        String stuck = Sources.method(ws, "    private void sayStuck() {");
        assertTrue(stuck.contains("String why = siteReason();"));
        assertTrue(Sources.method(ws, "    private String siteReason() {").contains("video.service.label + \": \" + video.unplayable"));
        assertTrue(stuck.contains("Ui.setText(coverText, why.isEmpty() ? I18n.t(\"This stream isn't starting. Hold OK for options\") : I18n.sentences(why, I18n.t(\"Hold OK for options\")));"));
        assertFalse(stuck.contains("coverText.setText("));
        assertTrue(Sources.method(ws, "    private void passGate() {").contains("if (waited > helpAfterMs(several())) sayStuck();"));
    }
}

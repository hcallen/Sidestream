package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/**
 * Twitch /me messages: IRC sends them wrapped as "\u0001ACTION waves\u0001". They show as Twitch shows them, the name
 * and then what they did in italics, with the emotes Twitch marked in them as pictures (Twitch counts their places in
 * the words inside the wrapper).
 */
public class ChatActionTest {
    private static final String WHO = "@badges=;color=#1E90FF;display-name=Comet_Kid;emotes=%s;id=ab-1;tmi-sent-ts=1700000000000 "
            + ":comet_kid!comet_kid@comet_kid.tmi.twitch.tv PRIVMSG #demo :";

    private static String line(String emotes, String said) {
        return String.format(WHO, emotes) + said;
    }

    /** Text pieces as they are, pictures as [name]. */
    private static String read(List<Emotes.Part> parts) {
        StringBuilder b = new StringBuilder();
        for (Emotes.Part p : parts) b.append(p.emote() ? "[" + p.text + "]" : p.text);
        return b.toString();
    }

    private static List<Emotes.Part> said(LiveChat.TwitchLine t) {
        return Emotes.twitchParts(t.text, t.emotes);
    }

    @Test
    public void aMeShowsItsWordsWithoutTheWrapper() {
        LiveChat.TwitchLine t = LiveChat.twitchLine(line("", "\u0001ACTION waves hello\u0001"));
        assertTrue(t.action);
        assertEquals("waves hello", t.text);
        assertTrue(t.shown());
        assertEquals("Comet_Kid", t.user);
        assertEquals("comet_kid", t.login);
    }

    /** "Kappa" is at 6-10 of "waves Kappa": the picture is Kappa, not " wave" (7 places off, counted in "ACTION waves…"). */
    @Test
    public void anEmoteInAMeIsWhereTwitchSaysItIs() {
        LiveChat.TwitchLine t = LiveChat.twitchLine(line("25:6-10", "\u0001ACTION waves Kappa\u0001"));
        List<Emotes.Part> parts = said(t);
        assertEquals("waves [Kappa]", read(parts));
        assertEquals(Emotes.twitchPicture("25"), parts.get(1).url);
    }

    @Test
    public void twoEmotesWithWordsBetween() {
        // "Kappa hugs PogChamp": Kappa 0-4, PogChamp 11-18
        LiveChat.TwitchLine t = LiveChat.twitchLine(line("25:0-4/88:11-18", "\u0001ACTION Kappa hugs PogChamp\u0001"));
        List<Emotes.Part> parts = said(t);
        assertEquals("[Kappa] hugs [PogChamp]", read(parts));
        assertEquals(Emotes.twitchPicture("25"), parts.get(0).url);
        assertEquals(Emotes.twitchPicture("88"), parts.get(2).url);
        assertFalse(Emotes.emoteOnly(parts));
        // the same emote twice
        t = LiveChat.twitchLine(line("25:0-4,11-15", "\u0001ACTION Kappa hugs Kappa\u0001"));
        assertEquals("[Kappa] hugs [Kappa]", read(said(t)));
    }

    /** The filters read the cleaned words: a /me of emotes only is emote-only, a bot's /me is a bot's. */
    @Test
    public void theFiltersReadTheCleanedWords() {
        LiveChat.TwitchLine t = LiveChat.twitchLine(line("25:0-4", "\u0001ACTION Kappa\u0001"));
        assertTrue(Emotes.emoteOnly(said(t)));
        t = LiveChat.twitchLine(line("", "\u0001ACTION !discord\u0001"));
        assertTrue(LiveChat.isBot("Comet_Kid", LiveChat.textOf(said(t))));
        t = LiveChat.twitchLine(line("", "\u0001ACTION waves at @Host\u0001"));
        assertEquals(1, ChatReply.mentions(t.text).size());
    }

    @Test
    public void anOrdinaryLineIsNoMe() {
        LiveChat.TwitchLine t = LiveChat.twitchLine(line("25:0-4", "Kappa hi"));
        assertFalse(t.action);
        assertEquals("[Kappa] hi", read(said(t)));
        t = LiveChat.twitchLine(line("", "ACTION movie tonight"));
        assertFalse("words that only start like one", t.action);
        assertEquals("ACTION movie tonight", t.text);
    }

    @Test
    public void whatCountsAsAMe() {
        assertEquals("waves", LiveChat.actionText("\u0001ACTION waves\u0001"));
        assertEquals("closing mark lost", "waves", LiveChat.actionText("\u0001ACTION waves"));
        assertEquals("spaces kept: emote places count them", " waves ", LiveChat.actionText("\u0001ACTION  waves \u0001"));
        assertEquals("", LiveChat.actionText("\u0001ACTION\u0001"));
        assertNull(LiveChat.actionText("\u0001ACTIONS\u0001"));
        assertNull(LiveChat.actionText("waves"));
        assertNull(LiveChat.actionText("\u0001VERSION\u0001"));
        assertFalse("an empty /me shows nothing", LiveChat.twitchLine(line("", "\u0001ACTION \u0001")).shown());
    }

    /** A reply that's a /me: the quote above it, and its words in italics without the wrapper. */
    @Test
    public void aMeCanAnswerSomeone() {
        String l = "@display-name=Orbit;reply-parent-display-name=Comet_Kid;reply-parent-msg-body=hi;reply-parent-user-login=comet_kid "
                + ":orbit!orbit@orbit.tmi.twitch.tv PRIVMSG #demo :\u0001ACTION @Comet_Kid waves back\u0001";
        LiveChat.TwitchLine t = LiveChat.twitchLine(l);
        assertTrue(t.action);
        assertEquals("Comet_Kid", t.reply().to);
        assertEquals("waves back", read(ChatReply.withoutName(said(t), t.reply(), t.replyLogin)));
    }

    /** Vaughn's chat is IRC's too: a /me there loses its wrapper and is marked as one. */
    @Test
    public void vaughnsMeToo() {
        String[] m = LiveChat.vaughnLine("Comet;#1E90FF;0;0;x CHAT #vl-demo :\u0001ACTION waves (clap)", "#vl-demo");
        assertEquals("Comet", m[0]);
        assertEquals("waves (clap)", m[1]);
        assertEquals("me", m[4]);
        m = LiveChat.vaughnLine("Comet;#1E90FF;0;0;x CHAT #vl-demo :hello", "#vl-demo");
        assertEquals("hello", m[1]);
        assertNull(m[4]);
    }

    /**
     * The mark goes from where the line is read to where it's drawn (one flag on the rendered line, the same drawing for
     * every line): no colon after the name, one space, and the words in italics in the usual text colour.
     */
    @Test
    public void itIsDrawnAsTwitchDrawsIt() throws Exception {
        String live = Sources.main("LiveChat");
        String parse = Sources.method(live, "    private void parseAndPost(String line, int myGen) {");
        assertTrue(parse.contains("shape[0], reply, t.action, 0);"));
        assertTrue(live.contains("r.action = action;"));
        String emotes = Sources.main("Emotes");
        String draw = Sources.method(emotes, "    static SpannableStringBuilder spannable(Context c, String user, int color, Rendered m, Store store) {");
        assertTrue(draw.contains("b.append(m.action ? \" \" : \"  \");"));
        ScreensTest.inOrder(draw, "if (!p.support && saidFrom < 0) saidFrom = b.length();",
                "if (m.action && saidFrom >= 0 && saidFrom < b.length()) b.setSpan(new StyleSpan(Typeface.ITALIC), saidFrom, b.length()");
        assertFalse("the words keep the usual colour", draw.contains("ForegroundColorSpan(color), saidFrom"));
        // lines read again with their pictures keep it
        assertTrue(Sources.method(emotes, "    static Rendered again(Rendered r, Load how, boolean avatars) {").contains("out.action = r.action;"));
    }
}

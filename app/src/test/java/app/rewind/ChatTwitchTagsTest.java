package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * A Twitch chat line's tags are read once, in one pass: what it shows, who it answers and what Chat stats count, with
 * no pattern compiled and no second split for each message; the channel's numeric id is worked out once per chat.
 */
public class ChatTwitchTagsTest {

    @Test
    public void oneLineReadOnce() {
        String line = "@badge-info=subscriber/14;badges=subscriber/12,premium/1;bits=100;color=#FF4500;display-name=Orbit;emotes=;"
                + "id=m-7;reply-parent-display-name=Comet_Kid;reply-parent-msg-body=so\\sgood;reply-parent-user-login=comet_kid;"
                + "tmi-sent-ts=1700000000123 :orbit!orbit@orbit.tmi.twitch.tv PRIVMSG #demo :@Comet_Kid cheer100 same";
        LiveChat.TwitchLine t = LiveChat.twitchLine(line);
        assertFalse(t.notice);
        assertEquals("Orbit", t.user);
        assertEquals("orbit", t.login);
        assertEquals("#FF4500", t.colorHex);
        assertEquals("subscriber/12,premium/1", t.badges);
        assertEquals(100, t.bits);
        assertEquals("m-7", t.msgId);
        assertEquals("1700000000123", t.sentAt);
        assertEquals("@Comet_Kid cheer100 same", t.text);
        assertEquals("comet_kid", t.replyLogin);
        ChatReply r = t.reply();
        assertEquals("Comet_Kid", r.to);
        assertEquals("so good", r.said.get(0).text);
        assertNull("an ordinary line answers nobody", LiveChat.twitchLine(line.replace("reply-parent-user-login=comet_kid;", "")).reply());
    }

    /** A notice's own fields, and who it's about (its login tag, not the server that sent it). */
    @Test
    public void aNoticesFields() {
        String sub = "@badges=;color=;display-name=Comet_Kid;login=comet_kid;msg-id=resub;msg-param-cumulative-months=14;"
                + "msg-param-sub-plan=1000;msg-param-viewerCount=0;tmi-sent-ts=1 :tmi.twitch.tv USERNOTICE #demo :still here";
        LiveChat.TwitchLine t = LiveChat.twitchLine(sub);
        assertTrue(t.notice);
        assertEquals("resub", t.kind);
        assertEquals(14, t.months);
        assertEquals("1000", t.plan);
        assertEquals("comet_kid", t.login);
        assertEquals("still here", t.text);
        assertTrue(t.shown());
        String raid = "@display-name=Comet_Kid;login=comet_kid;msg-id=raid;msg-param-viewerCount=42 :tmi.twitch.tv USERNOTICE #demo";
        t = LiveChat.twitchLine(raid);
        assertEquals("raid", t.kind);
        assertEquals(42, t.viewers);
        assertEquals("", t.text);
        assertTrue("a notice with nothing said still shows", t.shown());
        String gift = "@display-name=Gifter;login=gifter;msg-id=subgift;msg-param-community-gift-id=99;msg-param-recipient-display-name=Lucky;"
                + "msg-param-mass-gift-count=5 :tmi.twitch.tv USERNOTICE #demo";
        t = LiveChat.twitchLine(gift);
        assertTrue(t.inMassGift);
        assertEquals("Lucky", t.recipient);
        assertEquals(5, t.massCount);
        // Chat stats count a notice even when no line shows: its tags are read all the same
        t = LiveChat.twitchLine("@msg-id=raid;msg-param-viewerCount=7 :tmi.twitch.tv USERNOTICE #demo");
        assertFalse(t.shown());
        assertEquals("raid", t.kind);
        assertEquals(7, t.viewers);
    }

    @Test
    public void linesWithNothingToShow() {
        assertFalse(LiveChat.twitchLine("@display-name=Orbit :orbit!orbit@orbit.tmi.twitch.tv PRIVMSG #demo :   ").shown());
        assertFalse(LiveChat.twitchLine("@display-name=Orbit :orbit!orbit@orbit.tmi.twitch.tv JOIN #demo").shown());
        assertFalse(LiveChat.twitchLine("@display-name= :tmi.twitch.tv PRIVMSG #demo :hi").shown());
        assertFalse(LiveChat.twitchLine("@novalue").shown());
        assertEquals("no tags: the login", "orbit", LiveChat.twitchLine(":orbit!orbit@orbit.tmi.twitch.tv PRIVMSG #demo :hi").user);
        assertEquals("a tag with no value", "", LiveChat.twitchLine("@color=;display-name=Orbit :orbit!o@o PRIVMSG #demo :hi").colorHex);
        assertEquals("a value with '=' in it", "a=b", LiveChat.twitchLine("@display-name=Orbit;id=a=b :orbit!o@o PRIVMSG #demo :hi").msgId);
    }

    @Test
    public void theChannelsNumberOnce() {
        assertEquals("141981764", LiveChat.numericId("141981764"));
        assertEquals("a login isn't one", "", LiveChat.numericId("demo"));
        assertEquals("", LiveChat.numericId("12a"));
        assertEquals("", LiveChat.numericId(""));
        assertEquals("", LiveChat.numericId(null));
    }

    /** Nothing in a line's path compiles a pattern or splits its tags again. */
    @Test
    public void noRepeatedWorkForEachMessage() throws Exception {
        String live = Sources.main("LiveChat");
        String parse = Sources.method(live, "    private void parseAndPost(String line, int myGen) {");
        String read = Sources.method(live, "    static TwitchLine twitchLine(String line) {");
        String irc = Sources.method(live, "    private void runIrc(String login, int myGen) {");
        for (String code : new String[]{parse, read, irc}) {
            assertFalse(code.contains(".matches("));
            assertFalse(code.contains(".split("));
            assertFalse(code.contains("tag(line,"));
        }
        assertTrue(parse.contains("TwitchLine t = twitchLine(line);"));
        assertTrue(parse.contains("twitchChannelId"));
        assertTrue(Sources.method(live, "    void show(Channel c, boolean here) {").contains("twitchChannelId = c != null && c.service == Service.TWITCH ? numericId(c.id) : \"\";"));
        assertTrue(irc.contains("if (cmd.equals(\"PRIVMSG\") || cmd.equals(\"USERNOTICE\")) parseAndPost(line, myGen);"));
        assertTrue(parse.contains("if (t.notice && cs != null && cs.on()) cs.notice(t.kind, (int) t.viewers, t.plan);"));
    }
    /**
     * A moderator's removal (CLEARMSG / CLEARCHAT) reads its tags with the same one-pass reader as every chat line: the
     * message removed, a timeout's length (none for a ban) and its send time, which stays "now" without one.
     */
    @Test
    public void removalsReadTheirTagsLikeChatLines() throws Exception {
        String deleted = "@login=comet_kid;room-id=1;target-msg-id=ab-12;tmi-sent-ts=1700000000123 :tmi.twitch.tv CLEARMSG #demo :hi";
        LiveChat.RemovalTags r = new LiveChat.RemovalTags(5L);
        int rest = LiveChat.readTags(deleted, r);
        assertEquals("ab-12", r.target);
        assertNull(r.duration);
        assertEquals(1_700_000_000_123L, r.at);
        assertTrue("the rest of the line starts after the tags", deleted.startsWith(":tmi.twitch.tv CLEARMSG", rest));
        r = new LiveChat.RemovalTags(5L);
        LiveChat.readTags("@ban-duration=600;novalue;=x;tmi-sent-ts=oops :tmi.twitch.tv CLEARCHAT #demo :comet_kid", r);
        assertEquals("600", r.duration);
        assertEquals("a send time that isn't one: now", 5L, r.at);
        assertEquals("", r.target);
        assertEquals("no tags", 0, LiveChat.readTags(":tmi.twitch.tv CLEARCHAT #demo", r));
        assertEquals("only tags", -1, LiveChat.readTags("@ban-duration=1", r));

        String live = Sources.main("LiveChat");
        String removal = Sources.method(live, "    private void parseRemoval(String line, int myGen) {");
        assertTrue(removal.contains("if (readTags(line, tags) < 0) return;"));
        assertFalse(removal.contains(".split("));
        assertTrue(Sources.method(live, "    static TwitchLine twitchLine(String line) {").contains("int pos = readTags(line, t);"));
        String reader = Sources.method(live, "    static int readTags(String line, IrcTags into) {");
        assertFalse(reader.contains(".split("));
        assertEquals("the one tag walker", 1, Sources.count(live, "line.indexOf(';', i)"));
    }
}

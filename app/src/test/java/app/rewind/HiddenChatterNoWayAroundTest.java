package app.rewind;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Nothing a hidden chatter sends gets round being hidden (owner, 2026-12-25: "make sure there isn't any workarounds like
 * if you hide a chatter, but they mention the streamer, their message still shows"), and all of it still counts in Chat
 * stats ("make sure the hidden chatters still are counted in the chat stats").
 */
public class HiddenChatterNoWayAroundTest {
    private static final String TROLL = "TrollName";

    /** A chat line's view as far as the filters use it: its tags, its text, whether it shows. */
    static class Line extends TextView {
        private final Map<Integer, Object> tags = new HashMap<>();
        private final String text;
        private Object flags;
        private int visibility = View.VISIBLE;
        private float alpha = 1f;

        Line(String text) {
            super(null);
            this.text = text;
        }

        /** The colour of the box around it; 0: none. */
        int box() {
            Object c = tags.get(R.id.chat_box);
            return c == null ? 0 : (Integer) c;
        }

        @Override public void setTag(int key, Object v) { tags.put(key, v); }
        @Override public Object getTag(int key) { return tags.get(key); }
        @Override public void setTag(Object v) { flags = v; }
        @Override public Object getTag() { return flags; }
        @Override public void setVisibility(int v) { visibility = v; }
        @Override public int getVisibility() { return visibility; }
        @Override public CharSequence getText() { return text; }
        @Override public float getAlpha() { return alpha; }
        @Override public void setAlpha(float a) { alpha = a; }

        boolean shows() {
            return visibility == View.VISIBLE;
        }

        /** As a moderator's removal leaves it ({@code LiveChat.markRemoved}): the mark beside the flags it had, its red box drawn. */
        void removed() {
            flags = (flags == null ? 0 : (Integer) flags) | LiveChat.REMOVED;
            tags.put(R.id.chat_box, LiveChat.REMOVED_BOX);
        }
    }

    static ViewGroup column(Line... lines) {
        return new FrameLayout(null) {
            @Override public int getChildCount() { return lines.length; }
            @Override public View getChildAt(int i) { return lines[i]; }
        };
    }

    private static Line line(Store store, Service service, String user, String text, int support) {
        Line l = new Line(text);
        LiveChat.tag(l, user, false, LiveChat.isBot(user, text), support, store, service, null, text);
        return l;
    }

    /** Every mix of what else decides whether a line shows: hidden is hidden, however the message was sent and whatever became of it. */
    @Test
    public void noFlagOrSettingBringsAHiddenChattersLineBack() {
        for (int kind : new int[]{LiveChat.NO_SUPPORT, LiveChat.WITH_SUPPORT, LiveChat.SUPPORT_ONLY})
            for (int mix = 0; mix < 128; mix++) {
                int f = LiveChat.flags((mix & 1) != 0, (mix & 2) != 0, kind, true) | ((mix & 4) != 0 ? LiveChat.REMOVED : 0);
                assertTrue("kind " + kind + ", mix " + mix, LiveChat.hidden(f, (mix & 8) != 0, (mix & 16) != 0, (mix & 32) != 0, (mix & 64) != 0));
            }
        assertFalse("removed, and those are shown: only a hidden chatter's goes", LiveChat.hidden(LiveChat.REMOVED, true, true, true, true));
        assertFalse(LiveChat.hidden(LiveChat.flags(false, false, LiveChat.SUPPORT_ONLY, false), true, true, true, true));
    }

    /** A new line, with everything on that draws attention to messages: mentions boxed, support and removed messages shown. */
    @Test
    public void aNewLineThatMentionsTheStreamerOrPaysStaysHidden() {
        Store store = FakePrefs.store(new FakePrefs.App());
        store.setStreamerMentions(true);
        store.setShowSupport(true);
        store.setRemovedMessages(Options.REMOVED_HIGHLIGHTED);
        for (Service s : ChatMetric.services()) {
            store.setChatterHidden(s, TROLL, true);
            for (int kind : new int[]{LiveChat.NO_SUPPORT, LiveChat.WITH_SUPPORT, LiveChat.SUPPORT_ONLY}) {
                assertFalse(s + " " + kind, line(store, s, TROLL, "@DemoStreamer look at me", kind).shows());
                assertFalse(s + " " + kind, line(store, s, "@" + TROLL.toUpperCase(java.util.Locale.ROOT), "@DemoStreamer look at me", kind).shows());
                assertTrue(s + " " + kind + ": another chatter", line(store, s, "RiverAtlas", "@DemoStreamer hi", kind).shows());
            }
        }
    }

    /** What each service sends for each kind of message names the person who sent it, so the line goes under that name. */
    @Test
    public void everyKindOfMessageIsHiddenUnderItsSender() throws Exception {
        Store store = FakePrefs.store(new FakePrefs.App());
        for (Service s : ChatMetric.services()) store.setChatterHidden(s, TROLL, true);
        String who = "@badges=;display-name=TrollName;login=trollname;id=1;", from = " :trollname!trollname@trollname.tmi.twitch.tv PRIVMSG #demo :";
        String[] twitch = {who + "bits=0" + from + "@Demo look at me", who + "bits=100" + from + "Cheer100 @Demo hi",
                who + "bits=0" + from + "\u0001ACTION waves at @Demo\u0001",
                who + "reply-parent-user-login=demo;reply-parent-display-name=Demo;reply-parent-msg-body=hello" + from + "@Demo no",
                who + "msg-id=resub;msg-param-cumulative-months=5 :tmi.twitch.tv USERNOTICE #demo :still here @Demo",
                who + "msg-id=subgift;msg-param-recipient-display-name=Other :tmi.twitch.tv USERNOTICE #demo",
                who + "msg-id=raid;msg-param-viewerCount=9 :tmi.twitch.tv USERNOTICE #demo",
                who + "msg-id=announcement :tmi.twitch.tv USERNOTICE #demo :look @Demo"};
        for (String sent : twitch) {
            LiveChat.TwitchLine t = LiveChat.twitchLine(sent);
            assertTrue(sent, t.shown());
            assertFalse(sent, line(store, Service.TWITCH, t.user, t.text, LiveChat.WITH_SUPPORT).shows());
        }

        JSONObject kick = new JSONObject().put("id", "k").put("type", "reply").put("content", "@Demo no")
                .put("sender", new JSONObject().put("username", TROLL))
                .put("metadata", new JSONObject().put("original_sender", new JSONObject().put("username", "Demo")));
        ChatSource.Message k = KickProvider.chatLine(kick);
        assertEquals("Demo", k.reply.to);
        assertFalse("not under who it answers", line(store, Service.KICK, k.user, k.text, k.support).shows());

        for (String kind : new String[]{"", "sticker", "member", "gift"}) {
            JSONObject m = new JSONObject().put("id", "y" + kind).put("u", "@TrollName").put("k", kind).put("a", "$5.00")
                    .put("p", new JSONArray().put(new JSONArray().put("hi @Demo")));
            ChatSource.Message y = LiveChat.youTubeMessage(m);
            assertFalse("YouTube " + kind, line(store, Service.YOUTUBE, y.user, y.text, y.support).shows());
        }

        String[] v = LiveChat.vaughnLine("TrollName;FF0000;0;1 CHAT #vl-demo :\u0001ACTION waves at Demo\u0001", "#vl-demo");
        assertEquals("waves at Demo", v[1]);
        assertFalse(line(store, Service.VAUGHN, v[0], v[1], LiveChat.NO_SUPPORT).shows());
    }

    /** The merged chat: each line goes by its own service's list, whichever stream's settings change goes over them. */
    @Test
    public void inTheMergedChatEachLineFollowsItsOwnService() {
        Store store = FakePrefs.store(new FakePrefs.App());
        Line twitch = line(store, Service.TWITCH, TROLL, "@Demo hi", LiveChat.NO_SUPPORT);
        Line kick = line(store, Service.KICK, TROLL, "@Demo hi", LiveChat.NO_SUPPORT);
        ViewGroup merged = column(twitch, kick);
        assertTrue(twitch.shows() && kick.shows());
        store.setChatterHidden(Service.TWITCH, TROLL, true);
        for (Service of : new Service[]{Service.KICK, Service.TWITCH, null}) {
            LiveChat.applyFilters(merged, store, of);
            assertFalse("gone over by " + of, twitch.shows());
            assertTrue("gone over by " + of, kick.shows());
        }
        store.setChatterHidden(Service.TWITCH, TROLL, false);
        LiveChat.applyFilters(merged, store, Service.KICK);
        assertTrue("shown again", twitch.shows());
    }

    /** Lines already in chat, one of them removed by a moderator: no other setting shows them, and removing a line doesn't. */
    @Test
    public void linesOnScreenStayHiddenWhateverElseIsSwitched() {
        Store store = FakePrefs.store(new FakePrefs.App());
        Line plain = line(store, Service.TWITCH, TROLL, "@Demo hi", LiveChat.NO_SUPPORT);
        Line paid = line(store, Service.TWITCH, TROLL, "100 Bits", LiveChat.SUPPORT_ONLY);
        Line removed = line(store, Service.TWITCH, TROLL, "@Demo bad words", LiveChat.NO_SUPPORT);
        removed.removed();
        ViewGroup chat = column(plain, paid, removed);
        store.setRemovedMessages(Options.REMOVED_HIGHLIGHTED);
        LiveChat.applyFilters(chat, store, Service.TWITCH);
        assertTrue("before: all show", plain.shows() && paid.shows() && removed.shows());

        store.setChatterHidden(Service.TWITCH, TROLL, true);
        for (int mix = 0; mix < 16; mix++) {
            store.setStreamerMentions((mix & 1) != 0);
            store.setShowSupport((mix & 2) != 0);
            store.setHideBots((mix & 4) != 0);
            store.setHideEmoteOnly((mix & 8) != 0);
            LiveChat.applyFilters(chat, store, Service.TWITCH);
            assertFalse("mix " + mix, plain.shows() || paid.shows() || removed.shows());
        }

        // Shown again, each comes back as what it was: the paid one follows Show support, the removed one its own setting.
        store.setChatterHidden(Service.TWITCH, TROLL, false);
        store.setShowSupport(false);
        LiveChat.applyFilters(chat, store, Service.TWITCH);
        assertTrue(plain.shows());
        assertFalse(paid.shows());
        assertTrue(removed.shows());
        store.setRemovedMessages(Options.REMOVED_HIDDEN);
        removed.tags.remove(R.id.chat_box); // the box itself takes a real view to draw or clear
        LiveChat.applyFilters(chat, store, Service.TWITCH);
        assertFalse(removed.shows());
        assertTrue(plain.shows());
    }

    /** What touches a line after it was made keeps its flags and never makes it visible (this needs real views: read in the source). */
    @Test
    public void nothingDoneToALineLaterMakesItVisible() throws Exception {
        String live = Sources.main("LiveChat"), lines = Sources.main("ChatLines"), emotes = Sources.main("Emotes"), panel = Sources.main("ChatPanel");
        String mark = Sources.method(live, "    private void markRemoved(TextView t, String label) {");
        ScreensTest.inOrder(mark, "int f = (t.getTag() instanceof Integer ? (Integer) t.getTag() : 0) | REMOVED;", "if (hidden(f, store)) t.setVisibility(View.GONE);");
        for (String after : new String[]{mark, Sources.method(live, "    private static void boxLine(TextView line, Store store, Service service) {"),
                Sources.method(Sources.main("Support"), "    static void show(TextView line, boolean on) {"),
                Sources.method(Sources.main("ChatReply"), "    static void dropHidden(TextView line, Store store, Service service) {"),
                Sources.method(emotes, "    private static void arrived(String url, Pic pic) {"),
                Sources.method(lines, "    static void box(View line, int color) {"), Sources.method(lines, "    void addLine(android.widget.TextView t) {"),
                Sources.method(lines, "    private void addLines(java.util.List<? extends View> lines) {")})
            assertFalse(after, after.contains("setVisibility(View.VISIBLE)") || after.contains("setVisibility(VISIBLE)"));
        // Every line is made in one place for each kind of chat, kept ones (chat was off) too, and tagged there.
        assertTrue(Sources.method(live, "    private TextView lineView(Held line, Emotes.Rendered r) {").contains("tag(t, line.user,"));
        assertTrue(Sources.method(panel, "    private TextView lineView(ChatSource.Message m) {").contains("LiveChat.tag(t, m.user,"));
        assertEquals("a chat line's one place, and the pinned message's", 2, Sources.count(live, "ChatLines.line("));
        assertTrue(Sources.method(live, "    private void drawHeld(java.util.List<Held> back) {").contains("this::lineView"));
        assertTrue(Sources.method(panel, "    private void checkShown() {").contains("(m, r) -> lineView(m)"));
    }

    // ---------------- replies to a hidden chatter, and mentions of them ----------------

    private static ChatReply answering(String name) {
        return ChatReply.of(name, java.util.Collections.singletonList(new Emotes.Part("what they said", null)));
    }

    /** A line that answers {@code to} (null: nobody), its name taken out of the words as chat does: only the quote says whom. */
    private static Line reply(Store store, Service service, String from, String to) {
        Line l = new Line("calm down");
        LiveChat.tag(l, from, false, false, LiveChat.NO_SUPPORT, store, service, to == null ? null : answering(to).to, "calm down");
        return l;
    }

    /** A line that answers nobody and says {@code said}. */
    private static Line saying(Store store, Service service, String said) {
        return line(store, service, "RiverAtlas", said, LiveChat.NO_SUPPORT);
    }

    /**
     * Owner, 2026-12-25: "make sure that the mentions of the hidden chatter are also hid, update the "Hide replies to
     * hidden chatters" setting to control it." A line that @mentions them goes on every service, wherever the name
     * stands in it; a longer name, an address and the bare word are not mentions of them.
     */
    @Test
    public void aMentionOfAHiddenChatterGoesWithThem() {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        for (Service s : Service.values()) {
            store.setChatterHidden(s, TROLL, true);
            for (String said : new String[]{"@TrollName calm down", "hey @trollname stop", "ok @TROLLNAME, enough", "look (@TrollName)", "lol @TrollName", "@CometKid and @TrollName both",
                    "@trollname\u2019s right", "@trollname\u2026", "@trollname\ud83d\udc4b hi", "@TrollName."})
                assertFalse(s + ": " + said, saying(store, s, said).shows());
            for (String said : new String[]{"@TrollNameFan hello", "write to owl@trollname.example", "write to owl@trollname today", "trollname is here", "hi @CometKid", "see example.com/@trollname", ""})
                assertTrue(s + ": " + said, saying(store, s, said).shows());
            store.setHideHiddenReplies(false);
            Line shown = saying(store, s, "hey @TrollName stop");
            assertTrue(s + ": switched off, a mention shows", shown.shows());
            assertNull("and carries no mark", shown.getTag());
            // On screen it follows the switch and the list, both ways.
            ViewGroup chat = column(shown);
            store.setHideHiddenReplies(true);
            LiveChat.applyFilters(chat, store, s);
            assertFalse(s + ": switched on", shown.shows());
            store.setChatterHidden(s, TROLL, false);
            LiveChat.applyFilters(chat, store, s);
            assertTrue(s + ": nobody hidden", shown.shows());
            assertNull(shown.getTag());
        }
        // Hidden on one service only: the same name mentioned on another is someone else.
        store.setChatterHidden(Service.KICK, TROLL, true);
        assertTrue(saying(store, Service.TWITCH, "hey @TrollName").shows());
        assertFalse(saying(store, Service.KICK, "hey @TrollName").shows());
        // Odysee writes a name with the start of its id; a Twitch name in other letters is known by its login too.
        store.setChatterHidden(Service.ODYSEE, TROLL, true);
        assertFalse(saying(store, Service.ODYSEE, "hi @TrollName:5a there").shows());
        store.setChatterHidden(Service.TWITCH, "brook_jp", true);
        assertTrue(saying(store, Service.TWITCH, "hi @\u30d6\u30eb\u30c3\u30af").shows());
        Store.alsoKnownAs(Service.TWITCH, "\u30d6\u30eb\u30c3\u30af", "brook_jp");
        assertFalse("mentioned by the name they show, hidden by the login", saying(store, Service.TWITCH, "hi @\u30d6\u30eb\u30c3\u30af").shows());
        // A line made of pieces is searched to its end, and a name right after a picture is still a name (review,
        // 2026-12-25: only the first 40 letters were looked at, and the words on each side of an emote ran together).
        List<Emotes.Part> late = Arrays.asList(new Emotes.Part("this is a long sentence that goes on for a while", null),
                new Emotes.Part("KEKW", "https://pics.example/KEKW"), new Emotes.Part("@TrollName", null));
        assertEquals("this is a long sentence that goes on for a while KEKW @TrollName", LiveChat.textOf(late));
        store.setChatterHidden(Service.TWITCH, TROLL, true);
        assertFalse(saying(store, Service.TWITCH, LiveChat.textOf(late)).shows());
        assertEquals("what the giver paid for is not what was said", "hi", LiveChat.textOf(Arrays.asList(new Emotes.Part("hi", null), new Emotes.Part("\u2b50 Subscribed", null, true))));
        store.setChatterHidden(Service.TWITCH, TROLL, false);
        // Whom a line is about: nothing kept for the lines that answer and mention nobody (most of them).
        assertNull(ChatReply.about(null, "no names here"));
        assertNull(ChatReply.about("", null));
        assertArrayEquals(new String[]{"CometKid"}, ChatReply.about("CometKid", null));
        assertArrayEquals(new String[]{"CometKid", "RiverAtlas", "MossyOwl"}, ChatReply.about("CometKid", "hi @RiverAtlas and @MossyOwl:5a"));
        assertArrayEquals(new String[]{"RiverAtlas"}, ChatReply.about(null, "@RiverAtlas."));
    }

    /** Owner, 2026-12-25: "hide replies to hidden chatters messages", on unless switched off, on every chat. */
    @Test
    public void aReplyToAHiddenChatterGoesWithThem() {
        Store store = FakePrefs.store(new FakePrefs.App());
        assertTrue("on from the start", store.hideHiddenReplies());
        for (Service s : Service.values()) {
            store.setChatterHidden(s, TROLL, true);
            assertFalse(s + ": answers them", reply(store, s, "RiverAtlas", TROLL).shows());
            assertFalse(s + ": however the name is written", reply(store, s, "RiverAtlas", "@" + TROLL.toUpperCase(java.util.Locale.ROOT)).shows());
            assertTrue(s + ": answers someone else", reply(store, s, "RiverAtlas", "CometKid").shows());
            assertTrue(s + ": answers nobody", reply(store, s, "RiverAtlas", null).shows());
            store.setChatterHidden(s, TROLL, false);
            assertTrue(s + ": nobody is hidden", reply(store, s, "RiverAtlas", TROLL).shows());
        }
        // Hidden on one service only: the same name answered on another is someone else.
        store.setChatterHidden(Service.KICK, TROLL, true);
        assertTrue(reply(store, Service.TWITCH, "RiverAtlas", TROLL).shows());
    }

    /** Switched off, the line stays (only the quote of their words leaves it); lines on screen follow the switch and the list both ways. */
    @Test
    public void repliesOnScreenFollowTheSwitchAndTheList() {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        store.setChatterHidden(Service.TWITCH, TROLL, true);
        store.setHideHiddenReplies(false);
        Line answer = reply(store, Service.TWITCH, "RiverAtlas", TROLL), other = reply(store, Service.TWITCH, "RiverAtlas", "CometKid");
        Line theirs = line(store, Service.TWITCH, TROLL, "hello", LiveChat.NO_SUPPORT);
        ViewGroup chat = column(answer, other, theirs);
        assertTrue("switched off: an answer to them shows", answer.shows());
        assertNull("and carries no mark of its own", answer.getTag());
        store.setHideHiddenReplies(true);
        LiveChat.applyFilters(chat, store, Service.TWITCH);
        assertFalse("switched on: gone from the screen", answer.shows());
        assertTrue(other.shows());
        assertFalse(theirs.shows());
        store.setChatterHidden(Service.TWITCH, TROLL, false);
        LiveChat.applyFilters(chat, store, Service.TWITCH);
        assertTrue("shown again: so is what answered them", answer.shows());
        assertNull(answer.getTag());
        assertTrue(theirs.shows());
        store.setChatterHidden(Service.TWITCH, TROLL, true);
        LiveChat.applyFilters(chat, store, Service.TWITCH);
        assertFalse("hidden once more", answer.shows());
        store.setHideHiddenReplies(false);
        LiveChat.applyFilters(chat, store, Service.TWITCH);
        assertTrue("switched off again", answer.shows());
        assertFalse("their own line stays hidden either way", theirs.shows());
        // The switch is one of the settings lines on screen follow, and saving what it already says writes nothing.
        assertTrue(MultiView.chatFilterKey(Store.HIDE_HIDDEN_REPLIES));
        int before = app.file("settings").writes;
        store.setHideHiddenReplies(false);
        assertEquals("nothing saved, so nothing refreshed", before, app.file("settings").writes);
        store.setHideHiddenReplies(true);
        assertEquals(before + 1, app.file("settings").writes);
    }

    /** No other setting brings a hidden answer back, and an answer that is support or removed is hidden all the same. */
    @Test
    public void noSettingBringsAHiddenReplyBack() {
        for (int kind : new int[]{LiveChat.NO_SUPPORT, LiveChat.WITH_SUPPORT, LiveChat.SUPPORT_ONLY})
            for (int mix = 0; mix < 128; mix++) {
                int f = LiveChat.flags((mix & 1) != 0, (mix & 2) != 0, kind, false) | LiveChat.HIDDEN_REPLY | ((mix & 4) != 0 ? LiveChat.REMOVED : 0);
                assertTrue("kind " + kind + ", mix " + mix, LiveChat.hidden(f, (mix & 8) != 0, (mix & 16) != 0, (mix & 32) != 0, (mix & 64) != 0));
            }
        assertEquals("its own mark, beside the others", 0, LiveChat.HIDDEN_REPLY & (LiveChat.EMOTE_ONLY | LiveChat.BOT | LiveChat.HIDDEN_USER | LiveChat.REMOVED | LiveChat.SUPPORT));
    }

    /** A Twitch name in other letters: hidden by the login, an answer written to the name they show goes too (and the other way round). */
    @Test
    public void aReplyToTheirOtherNameGoesToo() throws Exception {
        Store store = FakePrefs.store(new FakePrefs.App());
        store.setChatterHidden(Service.TWITCH, "river_jp", true);
        LiveChat.TwitchLine t = LiveChat.twitchLine("@reply-parent-user-login=river_jp;reply-parent-display-name=\u30ea\u30d0\u30fc\u30ed\u30b0;reply-parent-msg-body=hello;"
                + "display-name=CometKid :cometkid!cometkid@cometkid.tmi.twitch.tv PRIVMSG #demo :@river_jp calm down");
        assertEquals("\u30ea\u30d0\u30fc\u30ed\u30b0", t.reply().to);
        assertTrue("not known under that name yet", reply(store, Service.TWITCH, "CometKid", t.reply().to).shows());
        String post = Sources.method(Sources.main("LiveChat"), "    private void parseAndPost(String line, int myGen) {");
        ScreensTest.inOrder(post, "ChatReply reply = t.reply();",
                "if (reply != null && !t.replyLogin.equalsIgnoreCase(reply.to)) Store.alsoKnownAs(Service.TWITCH, reply.to, t.replyLogin);", "post(t.user,");
        Store.alsoKnownAs(Service.TWITCH, t.reply().to, t.replyLogin);
        assertFalse(reply(store, Service.TWITCH, "CometKid", t.reply().to).shows());
    }

    /** Every chat line is tagged with what it answers and says, and the switch sits on all three Hidden chatters screens, for every service. */
    @Test
    public void theSwitchIsOfferedWhereverHiddenChattersAre() throws Exception {
        String live = Sources.main("LiveChat"), panel = Sources.main("ChatPanel");
        assertTrue(Sources.method(live, "    private TextView lineView(Held line, Emotes.Rendered r) {").contains("currentChannel.service, line.reply == null ? null : line.reply.to, said);"));
        assertTrue(Sources.method(panel, "    private TextView lineView(ChatSource.Message m) {").contains("store, emoteService, m.reply == null ? null : m.reply.to, m.text);"));
        // Any chat can @mention a chatter: the switch is there whenever someone is hidden, with no gate by service.
        assertFalse(Sources.allMain().contains("offered(\"hiddenReplies\""));
        String chat = Sources.method(Sources.main("SettingsActivity"), "    private void chat() {");
        ScreensTest.inOrder(chat, "if (chatters) {", "nameList(NameList.HIDDEN);",
                "store.hideHiddenReplies(), store::setHideHiddenReplies);");
        ScreensTest.inOrder(Sources.main("WebSettings"), "chat.sub(NameList.HIDDEN.title", "chat.names(s, NameList.HIDDEN, chatServices);",
                "chat.bool(Store.HIDE_HIDDEN_REPLIES, SettingsActivity.label(\"hiddenReplies\"), SettingsActivity.note(\"hiddenReplies\"), s::hideHiddenReplies, s::setHideHiddenReplies);");
        assertEquals("Hide replies and mentions of hidden chatters", SettingsActivity.label("hiddenReplies"));
        assertEquals("Messages that answer or @mention a hidden chatter never show either", SettingsActivity.note("hiddenReplies"));
        // The player's pop-up: the row under the box says how it stands and turns it over, in every chat.
        Store store = FakePrefs.store(new FakePrefs.App());
        for (Service s : ChatMetric.services()) {
            java.util.List<Sheet.Row> rows = new java.util.ArrayList<>();
            ChatMenu.nameRows(rows, store, NameList.HIDDEN, Collections.singleton(s), "", (name, hidden) -> { });
            assertEquals(s.name() + ": nobody hidden, nobody to answer", 1, rows.size());
            assertEquals("🙈  No hidden chatters", rows.get(0).title);
            store.setChatterHidden(s, "someone", true);
            rows.clear();
            ChatMenu.nameRows(rows, store, NameList.HIDDEN, Collections.singleton(s), "", (name, hidden) -> { });
            assertEquals("💬  Hide replies and mentions of hidden chatters", rows.get(0).title);
            assertEquals("On", rows.get(0).value);
            rows.get(0).action.run();
            assertFalse(store.hideHiddenReplies());
            rows.clear();
            store.setChatterHidden(s, "someone", false);
            store.setChatterHidden(s, TROLL, true);
            ChatMenu.nameRows(rows, store, NameList.HIDDEN, Collections.singleton(s), "", (name, hidden) -> { });
            assertEquals("Off", rows.get(0).value);
            assertEquals("then the names, and no empty-list row", 2, rows.size());
            assertEquals("👁  trollname", rows.get(1).title);
            rows.get(0).action.run();
            assertTrue(store.hideHiddenReplies());
            store.setChatterHidden(s, TROLL, false);
        }
    }

    /** Twitch's replay page writes an answer as a line that starts with "@name", a mention as one anywhere: both go with a hidden chatter while the switch is on. */
    @Test
    public void twitchsReplayPageHidesRepliesToThem() throws Exception {
        EmbedTest.runScript("/hidden-chatter-pages.js", WebStream.TWITCH_EMOTES_JS, "twitchReplies", saved("@" + TROLL), WebStream.TWITCH_VOD_POLL_JS,
                JSONObject.quote(Support.PAGE_SUB), new JSONObject(Support.pageSubLabels()).toString(), JSONObject.quote(Support.PAGE_NOTICE));
    }

    /**
     * Several streams: Twitch's replay chat is read off the page and drawn by Sidestream. A line read there carries its
     * words, "@name" included, and the login beside a name, so the same lines go there (review, 2026-12-25: they showed).
     */
    @Test
    public void twitchReplayLinesReadOffThePageGoWhenTheyAnswerOrMentionThem() throws Exception {
        Store store = FakePrefs.store(new FakePrefs.App());
        store.setChatterHidden(Service.TWITCH, TROLL, true);
        for (String said : new String[]{": @TrollName calm down", ": hi @TrollName", ": lol @trollname, stop"}) {
            ChatSource.Message m = WebStream.pageMessage(new JSONObject().put("u", "RiverAtlas").put("c", "rgb(1, 2, 3)")
                    .put("p", new JSONArray().put(new JSONArray().put("t").put(said))), 0);
            assertNull("nothing to quote", m.reply);
            assertFalse(said, saying(store, Service.TWITCH, m.text).shows());
        }
        ChatSource.Message other = WebStream.pageMessage(new JSONObject("{\"u\":\"RiverAtlas\",\"p\":[[\"t\",\": hi @CometKid\"]]}"), 0);
        assertTrue(saying(store, Service.TWITCH, other.text).shows());
        store.setChatterHidden(Service.TWITCH, "pagelogin_jp", true);
        assertFalse(store.chatterHidden(Service.TWITCH, "\u30da\u30fc\u30b8"));
        WebStream.pageMessage(new JSONObject("{\"u\":\"\u30da\u30fc\u30b8\",\"l\":\"pagelogin_jp\",\"p\":[[\"t\",\": hello\"]]}"), 0);
        assertTrue("hidden by the login the page gives beside the name", store.chatterHidden(Service.TWITCH, "\u30da\u30fc\u30b8"));
        assertFalse("and so is a line that mentions the name", saying(store, Service.TWITCH, "hi @\u30da\u30fc\u30b8").shows());
        // One rule for every page script, and the settings a chat panel watches include the switch.
        String web = Sources.main("WebStream");
        assertEquals("the filter and the reader", 2, Sources.count(web, "+ TWITCH_LINE_JS"));
        assertEquals("written once", 1, Sources.count(Sources.allMain(), "function loginOf("));
        assertEquals("written once", 1, Sources.count(Sources.allMain(), "function mentioned("));
        assertTrue("the app finds the names in the words itself", WebStream.TWITCH_VOD_POLL_JS.contains("l:loginOf(li)});}") && !WebStream.TWITCH_VOD_POLL_JS.contains("answersTo"));
        List<Object> watched = LiveChat.filterKey(store);
        store.setHideHiddenReplies(!store.hideHiddenReplies());
        assertNotEquals(watched, LiveChat.filterKey(store));
        assertEquals("on each update, on each batch of lines and as it leaves the merged chat", 3, Sources.count(Sources.main("ChatPanel"), "applyEmoteOnly();"));
        assertTrue(Sources.method(Sources.main("ChatPanel"), "    void applyEmoteOnly() {").contains("LiveChat.filterLines(lines(), store, emoteService);"));
    }

    /** YouTube's replay page names who a row answers on a button, and whom it mentions in its words: the row goes with a hidden chatter while the switch is on. */
    @Test
    public void youTubesReplayPageHidesRepliesToThem() throws Exception {
        EmbedTest.runScript("/hidden-chatter-pages.js", WebStream.YT_FILTER, "youtubeReplies", saved(TROLL), LiveChat.YT_READ);
        // The live chat's reader and the replay page's filter find the button the same way, and both are told the switch.
        assertEquals(2, Sources.count(Sources.main("WebStream") + Sources.main("LiveChat"), "WebStream.YT_ANSWERS") + Sources.count(Sources.main("WebStream"), "+ YT_ANSWERS +"));
        assertTrue(Sources.method(Sources.main("WebStream"), "    private void filterYoutubeReplay() {")
                .contains("hiddenChattersJson(Service.YOUTUBE) + \",\" + !store.showSupport() + \",\" + store.hideHiddenReplies();"));
        assertTrue(Sources.method(Sources.main("WebStream"), "    private void sendTwitchEmotes() {").contains("store.hideHiddenReplies() ? \"true\" : \"false\");"));
    }

    private static String saved(String name) {
        return new JSONArray(Store.chatterNames(name)).toString();
    }

    /** Twitch's own replay page: mentions, cheers, subs, emotes and commands of theirs, there already, said later or after a seek; each still read once for Chat stats. */
    @Test
    public void twitchsReplayPageHidesAllTheySendAndStillCountsIt() throws Exception {
        EmbedTest.runScript("/hidden-chatter-pages.js", WebStream.TWITCH_EMOTES_JS, "twitch", saved("@" + TROLL), WebStream.TWITCH_VOD_POLL_JS,
                JSONObject.quote(Support.PAGE_SUB), new JSONObject(Support.pageSubLabels()).toString(), JSONObject.quote(Support.PAGE_NOTICE));
    }

    /** YouTube's replay page: the same with Super Chats, stickers, memberships and gifts, and rows YouTube uses again for another chatter. */
    @Test
    public void youTubesReplayPageHidesAllTheySendAndStillCountsIt() throws Exception {
        EmbedTest.runScript("/hidden-chatter-pages.js", WebStream.YT_FILTER, "youtube", saved(TROLL), LiveChat.YT_READ);
    }

    /**
     * With "Show support" off, a hidden chatter's Super Chat with words was drawn like any other message: the row was
     * marked hidden and plain, and the plain look ({@link WebStream#YT_PLAIN_CSS}) makes a row a block again.
     */
    @Test
    public void aHiddenChattersSuperChatIsNotDrawnAsAPlainMessage() throws Exception {
        EmbedTest.runScript("/hidden-chatter-pages.js", WebStream.YT_FILTER, "youtubePlain", saved(TROLL));
    }

    /** A row YouTube fills in several steps is checked once for all of them, not once for each. */
    @Test
    public void aReplayRowIsCheckedOncePerBatchOfChanges() throws Exception {
        EmbedTest.runScript("/hidden-chatter-pages.js", WebStream.YT_FILTER, "youtubeOnce", saved(TROLL));
    }

    // ---------------- Chat stats ----------------

    static void set(Object on, String field, Object value) throws Exception {
        Field f = ChatStats.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(on, value);
    }

    static Object get(Object on, String field) throws Exception {
        Field f = ChatStats.class.getDeclaredField(field);
        f.setAccessible(true);
        return f.get(on);
    }

    /** One of these with nothing in it: its constructor, which needs Android, isn't run. */
    static <T> T blank(Class<T> of) throws Exception {
        Field theUnsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Object unsafe = theUnsafe.get(null);
        return of.cast(unsafe.getClass().getMethod("allocateInstance", Class.class).invoke(unsafe, of));
    }

    /** Chat stats counting {@code service}, without its panel (these tests have no views): only what counting uses is filled in. */
    static ChatStats counting(Store store, Service service, boolean replay) throws Exception {
        ChatStats cs = blank(ChatStats.class);
        for (Field f : ChatStats.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            if (f.getType() == Map.class) f.set(cs, new HashMap<>());
            else if (f.getType() == PaidChat.class) f.set(cs, new PaidChat());
            else if (f.getType() == ChatStats.Watched.class) f.set(cs, new ChatStats.Watched());
            else if (f.getType() == int[].class) f.set(cs, new int[60]);
            else if (f.getType() == long[].class) f.set(cs, new long[4]);
        }
        set(cs, "store", store);
        set(cs, "service", service);
        set(cs, "replay", replay);
        set(cs, "sessionStart", 1L);
        return cs;
    }

    private static Store countingStore(FakePrefs.App app) {
        app.file("settings").edit().putInt("chatStatsKeep", 0).apply(); // nothing saved to the history: no timers
        return FakePrefs.store(app);
    }

    private static List<Emotes.Part> parts(String text, String emote) {
        return Arrays.asList(new Emotes.Part(text, null), new Emotes.Part(emote, "https://pics.example/" + emote));
    }

    /** Messages, chatters, Top chatter, roles and Top emote: a hidden chatter's count as anybody's, once each. */
    @Test
    public void aHiddenChattersMessagesCountInChatStats() throws Exception {
        for (Service s : ChatMetric.services()) {
            Store store = countingStore(new FakePrefs.App());
            store.setChatterHidden(s, TROLL, true);
            ChatStats cs = counting(store, s, false);
            for (int i = 0; i < 3; i++) {
                cs.message(TROLL, 1, 0);
                cs.emotes(parts("hi ", "KEKW"));
            }
            cs.message("RiverAtlas", 0, 0);
            LiveChat.applyFilters(column(line(store, s, TROLL, "hi", LiveChat.NO_SUPPORT)), store, s); // gone over again: counts nothing
            assertEquals(s.name(), 4L, get(cs, "messages"));
            assertEquals(s.name(), 2, ((Map<?, ?>) get(cs, "chatters")).size());
            ChatStats.Who top = (ChatStats.Who) get(cs, "leader");
            assertEquals("Top chatter is who wrote most, hidden or not", TROLL, top.name);
            assertEquals(3, top.n);
            assertEquals("one chatter with that role", 1, ((int[]) get(cs, "roleCount"))[0]);
            assertEquals(3, ((int[]) ((Map<?, ?>) get(cs, "emotes")).get("KEKW"))[0]);
        }
    }

    /** Support totals: YouTube's as read off its page, live and in replays; Twitch's replay page; each counted once. */
    @Test
    public void aHiddenChattersSupportCountsInChatStats() throws Exception {
        Store store = countingStore(new FakePrefs.App());
        store.setChatterHidden(Service.YOUTUBE, TROLL, true);
        store.setChatterHidden(Service.TWITCH, TROLL, true);
        for (boolean replay : new boolean[]{false, true}) {
            ChatStats cs = counting(store, Service.YOUTUBE, replay);
            JSONObject paid = new JSONObject().put("id", "p").put("u", "@TrollName").put("paid", true).put("a", "$5.00")
                    .put("p", new JSONArray().put(new JSONArray().put("hi @Demo")));
            cs.youTube(paid, 0);
            cs.youTube(paid, 0); // the same Super Chat read again
            cs.youTube(new JSONObject().put("id", "s").put("u", "@TrollName").put("k", "sticker").put("a", "$1.00"), 0);
            cs.youTube(new JSONObject().put("id", "g").put("u", "@TrollName").put("k", "gift").put("g", 5), 0);
            Map<?, ?> support = (Map<?, ?>) get(cs, "support");
            assertEquals(1L, ((long[]) support.get("Super Chats"))[0]);
            assertEquals(1L, ((long[]) support.get("Super Stickers"))[0]);
            assertEquals(5L, ((long[]) support.get("Gifted memberships"))[0]);
            assertEquals("the words of the Super Chat are a message", 1L, get(cs, "messages"));
        }

        ChatStats cs = counting(store, Service.TWITCH, true);
        for (String said : new String[]{"Cheer100 @Demo hi", "TrollName subscribed at Tier 2.", "@Demo look at me"}) {
            ChatSource.Message m = new ChatSource.Message();
            m.user = TROLL;
            m.text = said;
            m.parts = Collections.singletonList(new Emotes.Part(said, null));
            Support.countPageLine(cs, m, Collections.singleton("cheer"));
        }
        assertEquals(100L, get(cs, "bits"));
        assertEquals(1L, get(cs, "subs"));
        assertEquals("the sub line is support, not a message", 2L, get(cs, "messages"));
    }

    /** Both kinds of chat drawn here count a line before anything decides whether it shows, and only there. */
    @Test
    public void linesAreCountedBeforeTheyAreHidden() throws Exception {
        String live = Sources.main("LiveChat"), panel = Sources.main("ChatPanel");
        String post = live.substring(live.indexOf("                      boolean action, long sentAt) {\n        ChatStats cs"));
        ScreensTest.inOrder(post, "cs.message(user, roles, sentAt);", "cs.emotes(all);", "held.keep(line)", "appendNative(line, r);");
        ScreensTest.inOrder(Sources.method(panel, "    private void show(ChatSource.Message m) {"), "count(m);", "held.keep(m)", "lineView(m)");
        assertEquals("live: one place", 1, Sources.count(live, "cs.message("));
        assertEquals("replays: one place", 1, Sources.count(panel, "cs.message("));
        assertEquals("live: who is hidden is asked only for a line's view (new, and gone over again), for whom it answers and for the pinned message", 4, Sources.count(live, "chatterHidden("));
        assertEquals("…and that one is asked from those two places only", 3, Sources.count(live, "replyFlag("));
        assertFalse(panel.contains("chatterHidden("));
        for (String f : new String[]{"ChatStats", "Support", "KickSupport"})
            assertFalse(f + " doesn't ask who is hidden", Sources.main(f).contains("chatterHidden(") || Sources.main(f).contains("hiddenChatters("));
    }
}

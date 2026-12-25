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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Nothing a hidden chatter sends gets round being hidden (owner, 2026-12-25: "make sure there isn't any workarounds like
 * if you hide a chatter, but they mention the streamer, their message still shows"), and all of it still counts in Chat
 * stats ("make sure the hidden chatters still are counted in the chat stats").
 */
public class HiddenChatterNoWayAroundTest {
    private static final String TROLL = "TrollName";

    /** A chat line's view as far as the filters use it: its tags, its text, whether it shows. */
    private static final class Line extends TextView {
        private final Map<Integer, Object> tags = new HashMap<>();
        private final String text;
        private Object flags;
        private int visibility = View.VISIBLE;
        private float alpha = 1f;

        Line(String text) {
            super(null);
            this.text = text;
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

    private static ViewGroup column(Line... lines) {
        return new FrameLayout(null) {
            @Override public int getChildCount() { return lines.length; }
            @Override public View getChildAt(int i) { return lines[i]; }
        };
    }

    private static Line line(Store store, Service service, String user, String text, int support) {
        Line l = new Line(text);
        LiveChat.tag(l, user, false, LiveChat.isBot(user, text), support, store, service);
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
                assertTrue(s + " " + kind + ": another chatter naming them", line(store, s, "RiverAtlas", "@TrollName hi", kind).shows());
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
        for (String after : new String[]{mark, Sources.method(live, "    private static void boxLine(TextView line, Store store) {"),
                Sources.method(Sources.main("Support"), "    static void show(TextView line, boolean on) {"),
                Sources.method(Sources.main("ChatReply"), "    static void dropHidden(TextView line, Store store, Service service) {"),
                Sources.method(emotes, "    private static void arrived(String url, Pic pic) {"),
                Sources.method(lines, "    static void box(View line, int color) {"), Sources.method(lines, "    void addLine(android.widget.TextView t) {"),
                Sources.method(lines, "    private void addLines(java.util.List<? extends View> lines) {")})
            assertFalse(after, after.contains("setVisibility(View.VISIBLE)") || after.contains("setVisibility(VISIBLE)"));
        // Every line is made in one place for each kind of chat, kept ones (chat was off) too, and tagged there.
        assertTrue(Sources.method(live, "    private TextView lineView(Held line, Emotes.Rendered r) {").contains("tag(t, line.user,"));
        assertTrue(Sources.method(panel, "    private TextView lineView(ChatSource.Message m) {").contains("LiveChat.tag(t, m.user,"));
        assertEquals(1, Sources.count(live, "ChatLines.line("));
        assertTrue(Sources.method(live, "    private void drawHeld(java.util.List<Held> back) {").contains("this::lineView"));
        assertTrue(Sources.method(panel, "    private void checkShown() {").contains("(m, r) -> lineView(m)"));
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

    // ---------------- Chat stats ----------------

    private static void set(Object on, String field, Object value) throws Exception {
        Field f = ChatStats.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(on, value);
    }

    private static Object get(Object on, String field) throws Exception {
        Field f = ChatStats.class.getDeclaredField(field);
        f.setAccessible(true);
        return f.get(on);
    }

    /** Chat stats counting {@code service}, without its panel (these tests have no views): only what counting uses is filled in. */
    private static ChatStats counting(Store store, Service service, boolean replay) throws Exception {
        Field theUnsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Object unsafe = theUnsafe.get(null);
        ChatStats cs = (ChatStats) unsafe.getClass().getMethod("allocateInstance", Class.class).invoke(unsafe, ChatStats.class);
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
        String post = live.substring(live.indexOf("                      boolean action) {\n        ChatStats cs"));
        ScreensTest.inOrder(post, "cs.message(user, roles, 0);", "cs.emotes(all);", "held.keep(line)", "appendNative(line, r);");
        ScreensTest.inOrder(Sources.method(panel, "    private void show(ChatSource.Message m) {"), "count(m);", "held.keep(m)", "lineView(m)");
        assertEquals("live: one place", 1, Sources.count(live, "cs.message("));
        assertEquals("replays: one place", 1, Sources.count(panel, "cs.message("));
        assertEquals("live: who is hidden is asked only for a line's view (new, and gone over again)", 2, Sources.count(live, "chatterHidden("));
        assertFalse(panel.contains("chatterHidden("));
        for (String f : new String[]{"ChatStats", "Support", "KickSupport"})
            assertFalse(f + " doesn't ask who is hidden", Sources.main(f).contains("chatterHidden(") || Sources.main(f).contains("hiddenChatters("));
    }
}

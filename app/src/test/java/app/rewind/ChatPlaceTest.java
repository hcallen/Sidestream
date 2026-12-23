package app.rewind;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/** Chat's place while something plays: it follows its settings at once, whoever changes them, and fills a top corner from the top. */
public class ChatPlaceTest {

    /** Every setting written by picking a place, width, text size or background is one the player follows. */
    @Test
    public void thePlayerFollowsEverySettingOfThePlace() {
        List<String> written = new ArrayList<>();
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        app.getSharedPreferences("settings", 0).registerOnSharedPreferenceChangeListener((sp, key) -> written.add(key));
        for (String place : ChatLayout.PLACES) ChatLayout.setPlace(store, place);
        store.setChatArea(3);
        store.setChatSize(18);
        store.setChatBackground(0xFF000000);
        for (String key : new String[]{"chatPosition", "chatClear", "chatArea", "chatSize", "chatBackground"}) assertTrue(key, written.contains(key));
        for (String key : written) assertTrue(key, MultiView.chatPlaceKey(key, false));
    }

    /** With several streams chat is in its column: where it'd sit over one stream changes nothing there, its text size does. */
    @Test
    public void inTheColumnOnlyTheTextSizeCounts() {
        for (String key : new String[]{"chatPosition", "chatClear", "chatArea", "chatBackground"}) assertFalse(key, MultiView.chatPlaceKey(key, true));
        assertTrue(MultiView.chatPlaceKey("chatSize", true));
    }

    @Test
    public void otherSettingsDontLayChatOutAgain() {
        for (String key : new String[]{null, "chatBadges", "liveChat", "chat", "maxQuality"}) assertFalse(String.valueOf(key), MultiView.chatPlaceKey(key, false));
    }

    /** One path for the pop-up, Settings and the website: the player's listener lays chat out, once for both parts of a place. */
    @Test
    public void onePathLaysItOut() throws Exception {
        String mv = DriftTest.src("MultiView.java");
        int at = mv.indexOf("if (chatPlaceKey(key, columnShown())) {");
        assertTrue(at > 0);
        String then = mv.substring(at, mv.indexOf("\n        }\n", at));
        assertTrue(then.indexOf("main.removeCallbacks(placeChat);") > 0);
        assertTrue(then.indexOf("main.post(placeChat);") > then.indexOf("main.removeCallbacks(placeChat);"));
        String menu = Sources.method(DriftTest.src("ChatMenu.java"), "private void options(boolean live, List<StreamView> all, Runnable onBack)");
        assertTrue(menu.contains("i -> ChatLayout.menuSet(v.store, i), back(again"));
        assertFalse("laid out twice", menu.contains("apply(all)"));
    }

    /** 1000 high, 24 padding below: a top corner's lines end right under the last one until they fill it; elsewhere at the foot. */
    @Test
    public void aTopCornerFillsFromTheTop() {
        assertEquals(176, ChatLines.foot(true, 200, 1000, 24));
        assertEquals(976, ChatLines.foot(true, 1000, 1000, 24));
        assertEquals(976, ChatLines.foot(true, 1700, 1000, 24)); // full: the newest line stays whole, the oldest go off the top
        assertEquals(976, ChatLines.foot(false, 200, 1000, 24));
    }

    /** With room left under the lines a new one just appears there; they move only by what doesn't fit. */
    @Test
    public void linesFromTheTopMoveOnlyWhenFull() {
        assertEquals(0, ChatLines.slideBy(true, 200, 40, 1000));
        assertEquals(0, ChatLines.slideBy(true, 960, 40, 1000));
        assertEquals(15, ChatLines.slideBy(true, 975, 40, 1000));
        assertEquals(40, ChatLines.slideBy(true, 1700, 40, 1000));
        assertEquals(40, ChatLines.slideBy(false, 200, 40, 1000));
    }

    /** Only a top corner's chat starts at the top, and never in the column beside several streams. */
    @Test
    public void onlyTopCornersStartAtTheTop() throws Exception {
        String place = Sources.method(DriftTest.src("ChatLayout.java"), "static void place(View chat, View video, boolean on, boolean overVideo, Store store)");
        assertTrue(place.contains(".fromTop(!column && store.chatPosition().startsWith(\"top\"));"));
    }

    /** A bar 36 in from its sides, chat 480 wide at the right: drawn over the bar, the bar stays full width and only its words move. */
    @Test
    public void aBarRunsOnBehindTheChatOverIt() {
        assertArrayEquals(new int[]{0, 0, 36, 516}, ChatLayout.barRoom(new int[]{0, 480}, 36, true));
        assertArrayEquals(new int[]{0, 0, 516, 36}, ChatLayout.barRoom(new int[]{480, 0}, 36, true));
        assertArrayEquals(new int[]{0, 480, 36, 36}, ChatLayout.barRoom(new int[]{0, 480}, 36, false)); // chat in the page under it: the bar ends there
        assertArrayEquals(new int[]{0, 0, 36, 36}, ChatLayout.barRoom(new int[]{0, 0}, 36, true)); // no chat: its own place again
    }

    private static final class Bar extends android.view.View {
        final int[] pad = {48, 48, 48, 28};
        Object tag;
        int moves;

        Bar(int side) {
            super(null);
            pad[0] = pad[2] = side;
        }

        @Override public int getPaddingLeft() { return pad[0]; }
        @Override public int getPaddingTop() { return pad[1]; }
        @Override public int getPaddingRight() { return pad[2]; }
        @Override public int getPaddingBottom() { return pad[3]; }
        @Override public Object getTag(int key) { return tag; }
        @Override public void setTag(int key, Object v) { tag = v; }

        @Override public void setPadding(int l, int t, int r, int b) {
            moves++;
            pad[0] = l;
            pad[1] = t;
            pad[2] = r;
            pad[3] = b;
        }
    }

    /** The rewind bar, wider inside than the channel's bar it replaces, leaves the same room for chat. */
    @Test
    public void theRewindBarLeavesTheSameRoom() {
        Bar channel = new Bar(36), rewind = new Bar(48);
        ChatLayout.sameRoom(rewind, channel); // it never made room
        ChatLayout.sameRoom(rewind, null);
        assertEquals(0, rewind.moves);
        channel.setTag(0, 36);
        channel.setPadding(36, 32, 36 + 480, 24);
        ChatLayout.sameRoom(rewind, channel);
        assertArrayEquals(new int[]{48, 48, 528, 28}, rewind.pad);
    }

    /** Every bar goes through the one helper, with chat drawn over it, except where Twitch's page draws the chat itself. */
    @Test
    public void everyBarUsesIt() throws Exception {
        String nat = DriftTest.src("NativeStream.java"), web = DriftTest.src("WebStream.java");
        assertTrue(nat.contains("ChatLayout.keepBarClear(seekBar, box, store, on && over, true);"));
        ScreensTest.inOrder(Sources.method(nat, "    private void syncLiveBarMargin() {"), "boolean over = liveChat != null && liveChat.visible() && ChatLayout.overVideo(store);",
                "ChatLayout.keepBarClear(liveBar, box, store, over, true);");
        ScreensTest.inOrder(Sources.method(web, "    private void syncLiveBarMargin() {"), "boolean on = liveChat != null && liveChat.visible();",
                "ChatLayout.keepBarClear(liveBar, box, store, on, true);");
        assertTrue(web.contains("ChatLayout.keepBarClear(overlay, box, store, on, !pageChat());"));
        assertTrue(Sources.method(web, "    private boolean pageChat() {").contains("return twitchVodPage && !feedMode();"));
        int bars = Math.max(web.indexOf("root.addView(overlay,"), web.indexOf("root.addView(liveBar,"));
        assertTrue(bars > 0 && web.indexOf("chat, feed, ytChat}) if (panel != null) panel.bringToFront();") > bars);
        assertTrue(DriftTest.src("LiveScrub.java").contains("if (chat != null && chat.getParent() == root) chat.bringToFront();"));
    }

    /** Chat sits right at the screen's edges in every corner, as at the sides, however each player places it. */
    @Test
    public void cornersAreAtTheEdges() throws Exception {
        String place = Sources.method(DriftTest.src("ChatLayout.java"), "static void place(View chat, View video, boolean on, boolean overVideo, Store store)");
        assertEquals("one margin for every place", 1, place.split("setMargins\\(", -1).length - 1);
        assertTrue(place.contains("        }\n        lp.setMargins(0, 0, 0, 0);"));
        String twitch = Sources.method(DriftTest.src("WebStream.java"), "private String twitchVodArgs(boolean pictureOnly)"); // its page places its own
        assertTrue(twitch.contains("String cl = pos.endsWith(\"left\") ? \"0\" : (100 - wPct) + \"vw\";"));
        assertTrue(twitch.contains("String cr = \"auto\";"));
        assertTrue(twitch.contains("String cb = !side && pos.startsWith(\"bottom\") ? \"0\" : \"auto\";"));
        String youtube = Sources.method(DriftTest.src("WebStream.java"), "private void styleYtChat()"); // nothing of its page's own edge shows
        assertTrue(youtube.contains("{background:transparent!important;border:0!important}\"") && youtube.contains("+ \"::-webkit-scrollbar{display:none!important}\""));
        assertTrue(DriftTest.src("StreamHealth.java").contains("int chatTop = py + (pos.startsWith(\"top\") ? 0 : ph - chatH);")); // the panels keep off it there
    }

    /** Twitch's page draws its chat under the bar, so it gets the bar's shade itself: black at the foot, gone at the bar's top. */
    @Test
    public void twitchsOwnChatHasTheBarsShade() throws Exception {
        assertEquals("linear-gradient(to top,#000 0,rgba(0,0,0,.95) 15.5vh,transparent 31vh)", WebStream.shadeCss(31));
        assertArrayEquals("the same steps", new int[]{0xFF000000, Math.round(.95f * 255) << 24, 0}, Ui.BOTTOM_SHADE);
        String web = DriftTest.src("WebStream.java");
        assertTrue(web.contains("if (twitchVodPage && !feedMode() && chatOn() && ChatLayout.seeThrough(store)) applyChatLayout();")); // as the bar comes and goes
        String bar = Sources.method(DriftTest.src("SeekBar.java"), "public void setVisibility(int v)");
        assertTrue(bar.contains("if (changed && onShown != null) post(onShown);"));
    }
}

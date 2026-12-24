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
        int[] edge = {0, 0}; // the picture fills the window
        assertArrayEquals(new int[]{0, 0, 36, 516}, ChatLayout.barRoom(new int[]{0, 480}, 36, true, edge));
        assertArrayEquals(new int[]{0, 0, 516, 36}, ChatLayout.barRoom(new int[]{480, 0}, 36, true, edge));
        assertArrayEquals(new int[]{0, 480, 36, 36}, ChatLayout.barRoom(new int[]{0, 480}, 36, false, edge)); // chat in the page under it: the bar ends there
        assertArrayEquals(new int[]{0, 0, 36, 36}, ChatLayout.barRoom(new int[]{0, 0}, 36, true, edge)); // no chat: its own place again
    }

    /**
     * In a multi-view window with black bars 200 wide at each side of the picture, a bar ends at the picture's edges
     * (owner, 2026-12-23: only over the video). Chat lies over the black bars too, so the bar moves in only by what
     * reaches further: the chat's 480 at the right is 280 past the picture's edge.
     */
    @Test
    public void aBarEndsAtThePicturesEdges() {
        int[] bars = {200, 200};
        assertArrayEquals(new int[]{200, 200, 36, 36}, ChatLayout.barRoom(new int[]{0, 0}, 36, true, bars));
        assertArrayEquals(new int[]{200, 200, 36, 36 + 280}, ChatLayout.barRoom(new int[]{0, 480}, 36, true, bars));
        assertArrayEquals(new int[]{200, 200, 36, 36}, ChatLayout.barRoom(new int[]{0, 150}, 36, true, bars)); // chat only over the black bar
        assertArrayEquals(new int[]{200, 480, 36, 36}, ChatLayout.barRoom(new int[]{0, 480}, 36, false, bars));
        assertArrayEquals(new int[]{200, 200, 36, 36}, ChatLayout.barRoom(new int[]{0, 150}, 36, false, bars));
        // A picture off to one side (chat beside it): each side by its own black bar.
        assertArrayEquals(new int[]{40, 520, 36, 36}, ChatLayout.barRoom(new int[]{0, 480}, 36, true, new int[]{40, 520}));
    }

    /**
     * Which black bars a stream's bars keep out of: none for a stream alone (its bar runs across the screen, lifted only
     * over multi-view's key bar), the picture's own for one of several. The sides never take more than half the window.
     */
    @Test
    public void barsKeepToThePictureOnlyInAWindow() {
        assertArrayEquals(new int[]{0, 0, 0}, StreamHealth.barInsets(false, 240, 240, 135, 1920, 0, 0)); // alone: across the screen
        assertArrayEquals(new int[]{0, 0, 44}, StreamHealth.barInsets(false, 240, 240, 135, 1920, 44, 0));
        assertArrayEquals(new int[]{160, 160, 0}, StreamHealth.barInsets(true, 160, 160, 0, 960, 0, 0)); // a wide window: black at the sides
        assertArrayEquals(new int[]{0, 0, 90}, StreamHealth.barInsets(true, 0, 0, 90, 640, 0, 0)); // a tall window: black under it
        assertArrayEquals(new int[]{0, 0, 90}, StreamHealth.barInsets(true, 0, 0, 90, 640, 44, 0)); // the key bar is inside the black
        assertArrayEquals(new int[]{0, 0, 44}, StreamHealth.barInsets(true, 0, 0, 20, 640, 44, 0));
        assertArrayEquals(new int[]{30, 290, 0}, StreamHealth.barInsets(true, 30, 290, 0, 960, 0, 0)); // off to one side
        // A tall (phone) picture in a wide window: 400 of 1000 black at each side would leave the bar 200; it keeps half.
        assertArrayEquals(new int[]{250, 250, 0}, StreamHealth.barInsets(true, 400, 400, 0, 1000, 0, 0));
        assertArrayEquals(new int[]{100, 400, 0}, StreamHealth.barInsets(true, 200, 800, 0, 1000, 0, 0)); // shared as the black is
        assertArrayEquals(new int[]{0, 0, 0}, StreamHealth.barInsets(true, -3, -3, -5, 960, -1, 0)); // rounding never pulls it outward
        // It reaches 4 into the black, so a picture a pixel or two bigger than worked out has no bright line beside the bar.
        assertArrayEquals(new int[]{156, 156, 86}, StreamHealth.barInsets(true, 160, 160, 90, 960, 0, 4));
        assertArrayEquals(new int[]{0, 0, 44}, StreamHealth.barInsets(true, 3, 3, 46, 960, 44, 4)); // never past the window, never under the key bar
        assertArrayEquals(new int[]{0, 0, 44}, StreamHealth.barInsets(false, 160, 160, 90, 960, 44, 4));
    }

    /** The bars are placed from the picture's box in both players, in the one place, and only when something moved. */
    @Test
    public void bothPlayersGiveThePicturesBox() throws Exception {
        String health = DriftTest.src("StreamHealth.java"), layout = DriftTest.src("ChatLayout.java");
        assertTrue(DriftTest.src("NativeStream.java").contains("health.place(several(), box[0], box[1], w - box[0] - box[2], h - box[1] - box[3]);"));
        assertTrue(DriftTest.src("WebStream.java").contains("health.place(several(), left, top, root.getWidth() - left - box[2], root.getHeight() - top - box[3]);"));
        String place = Sources.method(health, "private void placeBars()");
        assertTrue(place.contains("int[] at = barInsets(small, left, right, bottom, root.getWidth(), lift, Ui.dp(root.getContext(), 2));"));
        assertTrue(place.contains("ChatLayout.sideInset(bar, at[0], at[1]);"));
        assertTrue(place.contains("if (lp.bottomMargin == at[2]) continue;"));
        assertEquals("when the picture's box is set, and when the key bar comes or goes", 2, Sources.count(health, "        placeBars();"));
        assertTrue(Sources.method(layout, "static void sideInset(View bar, int left, int right)").contains("if (p[3] == left && p[4] == right) return;"));
        String settle = Sources.method(layout, "private static void settle(View bar)");
        assertTrue(settle.contains("barRoom(new int[]{p[0], p[1]}, (Integer) kept, p[2] == 1, new int[]{p[3], p[4]});"));
        assertTrue(settle.contains("if (lp.leftMargin == r[0] && lp.rightMargin == r[1]) return;"));
        assertEquals("margins are set in one place", 1, Sources.count(layout, "lp.rightMargin = r[1];"));
        // The rewind bar of a live stream takes the channel bar's size and place.
        String scrub = DriftTest.src("LiveScrub.java");
        assertTrue(scrub.contains("if (channelBar instanceof LiveBar) bar.size(((LiveBar) channelBar).scale());"));
        assertTrue(scrub.contains("ChatLayout.sameRoom(bar, lp, channelBar);"));
        // ...and is one of the stream's bars while it's up: lifted, kept on the picture and sized with them, until it goes.
        assertTrue(scrub.contains("root.addView(bar, lp);\n        if (bars != null) bars.add(bar);"));
        assertTrue(scrub.contains("root.removeView(bar);\n            if (bars != null) bars.remove(bar);"));
        for (String player : new String[]{"NativeStream.java", "WebStream.java"})
            assertTrue(player, DriftTest.src(player).contains("if (scrub != null) scrub.bars = health.bottomBars;"));
        assertTrue(Sources.method(DriftTest.src("StreamView.java"), "final void sizeBars()")
                .contains("for (View joined : h.bottomBars) if (joined != bar && joined instanceof SeekBar) ((SeekBar) joined).size(barScale);"));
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
        ChatLayout.sameRoom(rewind, null, channel); // it never made room
        ChatLayout.sameRoom(rewind, null, null);
        assertEquals(0, rewind.moves);
        channel.setTag(0, 36);
        channel.setPadding(36, 32, 36 + 480, 24);
        ChatLayout.sameRoom(rewind, null, channel);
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

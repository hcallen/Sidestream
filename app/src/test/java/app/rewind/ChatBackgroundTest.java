package app.rewind;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.After;
import org.junit.Test;

/** Chat background (black or transparent): what's behind chat that sits over the video. Beside the video it's always black. */
public class ChatBackgroundTest {
    private static final int BLACK = 0xFF000000, TRANSPARENT = 0x00000000;

    private final Store store = FakePrefs.store(new FakePrefs.App());

    @After
    public void noColumn() {
        ChatLayout.setColumn(null);
    }

    @Test
    public void blackAndTransparentAreTheOnlyChoices() {
        assertArrayEquals(new int[]{BLACK, TRANSPARENT}, Options.CHAT_BACKGROUNDS);
        assertEquals("Black", Options.chatBackgroundName(BLACK));
        assertEquals("Transparent", Options.chatBackgroundName(TRANSPARENT));
    }

    /** Until it's changed, chat over the video is see-through, as it was before there was a choice. */
    @Test
    public void everyPlaceOverTheVideoFollowsIt() {
        for (String place : new String[]{"right-over", "left-over", "top-right", "bottom-right", "top-left", "bottom-left"}) {
            ChatLayout.setPlace(store, place);
            store.setChatBackground(TRANSPARENT);
            assertTrue(place, ChatLayout.seeThrough(store));
            store.setChatBackground(BLACK);
            assertFalse(place, ChatLayout.seeThrough(store));
            assertTrue(place + ": black, but still over the video", ChatLayout.overVideo(store));
        }
        Store fresh = FakePrefs.store(new FakePrefs.App());
        ChatLayout.setPlace(fresh, "top-right");
        assertTrue(ChatLayout.seeThrough(fresh));
    }

    /** Beside the video, or in the column beside several streams, nothing is behind chat to show: black whatever was picked. */
    @Test
    public void besideTheVideoItIsAlwaysBlack() {
        store.setChatBackground(TRANSPARENT);
        for (String place : new String[]{"right", "left"}) {
            ChatLayout.setPlace(store, place);
            assertFalse(place, ChatLayout.seeThrough(store));
            assertFalse(place + ": nothing to choose", ChatLayout.placedOver(store));
        }
        ChatLayout.setPlace(store, "top-right");
        assertTrue(ChatLayout.seeThrough(store));
        ChatLayout.setColumn(new android.widget.FrameLayout(null) {
            @Override
            public int getChildCount() {
                return 0;
            }
        });
        assertFalse("several streams", ChatLayout.seeThrough(store));
    }

    @Test
    public void thePanelIsPaintedBlackOrNotAtAll() {
        List<String> painted = new ArrayList<>();
        android.view.View panel = new android.view.View(null) {
            @Override
            public void setBackgroundColor(int color) {
                painted.add(Integer.toHexString(color));
            }

            @Override
            public void setBackground(android.graphics.drawable.Drawable d) {
                painted.add(String.valueOf(d));
            }
        };
        ChatLayout.background(panel, false);
        ChatLayout.background(panel, true);
        assertEquals(Arrays.asList("ff000000", "null"), painted);
    }

    /** Lines already on screen change with it: their shadow is only for text with the video behind it. */
    @Test
    public void shownLinesAreStyledAgain() throws Exception {
        assertFalse(LiveChat.styleKey(store, true).equals(LiveChat.styleKey(store, false)));
        String live = DriftTest.src("LiveChat.java");
        assertTrue(Sources.method(live, "private void applyNativeStyle()").contains("boolean clear = ChatLayout.seeThrough(store);"));
        assertTrue(DriftTest.src("NativeStream.java").contains("chat.setClear(ChatLayout.seeThrough(store));"));
    }

    /** The two chats drawn by a site's own page: its boxes are see-through, so the chosen background shows in both. */
    @Test
    public void thePagesOwnChatsFollowIt() throws Exception {
        String web = DriftTest.src("WebStream.java");
        assertTrue(web.contains("String cbg = clear ? \"transparent\" : \"#000\";"));
        assertTrue(web.contains("html.__tw_on.__tw_showchat .__tw_chat :is(div,ul,li){background-color:transparent!important}"));
        String yt = Sources.method(web, "private void styleYtChat()");
        assertTrue(yt.contains("ytChat.setBackgroundColor(clear ? android.graphics.Color.TRANSPARENT : android.graphics.Color.BLACK);"));
        assertTrue(yt.contains("+ \"html,body,yt-live-chat-app,yt-live-chat-renderer,yt-live-chat-item-list-renderer,"));
    }

    /** Offered with chat over the video only: on the TV, the phone page and in the player's chat options. */
    @Test
    public void offeredOnlyOverTheVideo() throws Exception {
        assertTrue(DriftTest.src("SettingsActivity.java").contains("if (ChatLayout.placedOver(store)) choose(label(\"chatBackground\"), note(\"chatBackground\"),"));
        String phone = DriftTest.src("WebSettings.java");
        int row = phone.indexOf(".ints(\"chatBackground\"");
        assertTrue(row > 0);
        assertTrue(phone.substring(row, phone.indexOf(".bool(\"chatBadges\"", row)).contains(".only(ChatLayout.placedOver(s))"));
        assertTrue(DriftTest.src("ChatMenu.java").contains("if (ChatLayout.overVideo(v.store)) rows.add(choiceRow(\"🎨\", \"Chat background\","));
    }

    /** Changed in the chat options or on the phone page, the playing chat follows at once, from one place. */
    @Test
    public void aPlayingChatFollows() throws Exception {
        String mv = DriftTest.src("MultiView.java");
        int at = mv.indexOf("if (\"chatBackground\".equals(key) && ChatLayout.overVideo(store)) main.post(() -> {");
        assertTrue(at > 0);
        assertTrue(mv.substring(at, at + 400).contains("ChatMenu.apply(on);"));
    }

    @Test
    public void keptInBackups() {
        assertTrue(Backup.valid("settings", "chatBackground", "i", BLACK));
        assertTrue(Backup.valid("settings", "chatBackground", "i", TRANSPARENT));
        assertFalse(Backup.valid("settings", "chatBackground", "s", "black"));
    }
}

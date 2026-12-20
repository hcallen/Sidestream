package app.rewind;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Multi-view: with several streams chat is never over a video, only in a column beside the streams; two streams in
 * the grid are stacked one above the other.
 */
public class MultiChatSideTest {

    /** Grid columns: one stream; two stacked by default (one column) or side by side; three or four in two. */
    @Test
    public void twoStreamsStackedOrSideBySide() {
        assertEquals(1, MultiView.columns(1, false));
        assertEquals(1, MultiView.columns(1, true));
        assertEquals(1, MultiView.columns(2, false));
        assertEquals(2, MultiView.columns(2, true));
        assertEquals(2, MultiView.columns(3, false));
        assertEquals(2, MultiView.columns(4, true));
    }

    /** Focus: the large stream on the left, the rest smaller in a column on its right, sharing its height. */
    @Test
    public void focusRestOnTheRight() {
        int[][] three = MultiView.focusRects(3, 0, 1920, 1080);
        assertArrayEquals(new int[]{0, 0, 1382, 1080}, three[0]);
        assertArrayEquals(new int[]{1382, 0, 538, 540}, three[1]);
        assertArrayEquals(new int[]{1382, 540, 538, 540}, three[2]);
        int[][] two = MultiView.focusRects(2, 1, 1440, 1080); // beside the chat column too: still on the right
        assertArrayEquals(new int[]{0, 0, 1037, 1080}, two[1]);
        assertArrayEquals(new int[]{1037, 0, 403, 1080}, two[0]);
    }

    /** Two streams offer stacked, side by side and Focus; more offer Grid and Focus; the right one is ticked. */
    @Test
    public void layoutChoices() throws Exception {
        assertEquals(3, MultiView.layouts(2).length);
        assertEquals("Grid · stacked, one above the other", MultiView.layouts(2)[0]);
        assertEquals("Grid · side by side", MultiView.layouts(2)[1]);
        assertEquals("Focus · one large, rest on side", MultiView.layouts(2)[2]);
        assertEquals(2, MultiView.layouts(3).length);
        assertEquals(0, MultiView.layoutIndex(2, false, false));
        assertEquals(1, MultiView.layoutIndex(2, false, true));
        assertEquals(2, MultiView.layoutIndex(2, true, true));
        assertEquals(0, MultiView.layoutIndex(3, false, true)); // side by side only means something with two
        assertEquals(1, MultiView.layoutIndex(4, true, false));
        String store = DriftTest.src("Store.java");
        assertTrue(store.contains("return settings.getBoolean(\"mvSideBySide\", false);")); // stacked by default
        assertTrue(Backup.valid("settings", "mvSideBySide", "b", true));
        String mv = DriftTest.src("MultiView.java");
        assertTrue(mv.contains("boolean focus = i == layouts.length - 1;"));
        assertTrue(mv.contains("if (n == 2 && !focus) store.setMultiSideBySide(i == 1);"));
    }

    /**
     * The column shows while any stream's chat is wanted, whichever stream is highlighted, so moving between streams
     * never resizes the videos; never with every chat off, nor for one stream.
     */
    @Test
    public void columnWhileAChatIsWanted() {
        assertTrue(MultiView.chatColumn(new boolean[]{true, false}));
        assertTrue(MultiView.chatColumn(new boolean[]{false, true})); // the first one has no chat: still there for the second
        assertTrue(MultiView.chatColumn(new boolean[]{false, false, false, true}));
        assertFalse(MultiView.chatColumn(new boolean[]{false, false, false}));
        assertFalse(MultiView.chatColumn(new boolean[]{true})); // one stream: chat where Chat position says
    }

    /**
     * YouTube's chat replay is a page, made with a context that wraps the screen: it goes in the column like any other
     * chat (it stayed in its own tile, beside a column that only said chat shows there). Another screen's chat doesn't.
     */
    @Test
    public void aPagesChatGoesInTheColumnToo() throws Exception {
        android.app.Activity screen = new android.app.Activity(), other = new android.app.Activity();
        assertTrue("the app's own chat", WebContext.screen(screen) == screen);
        assertTrue("a page's chat", WebContext.screen(wraps(screen)) == screen);
        assertFalse("another screen's", WebContext.screen(wraps(other)) == screen);
        assertTrue(Sources.method(DriftTest.src("ChatLayout.java"), "private static boolean toColumn(View chat, boolean on)")
                .contains("on && WebContext.screen(chat.getContext()) == column.getContext();"));
    }

    private static android.content.Context wraps(android.content.Context c) {
        return new android.content.ContextWrapper(null) {
            @Override
            public android.content.Context getBaseContext() {
                return c;
            }
        };
    }

    /** With several streams chat goes in the column (never over a video); the layouts no longer offer a column choice. */
    @Test
    public void onlyBesideWithSeveral() throws Exception {
        String mv = DriftTest.src("MultiView.java");
        assertTrue(mv.contains("ChatLayout.setColumn(n > 1 ? chatColumn : null);"));
        assertFalse(mv.contains("multiChatColumn"));
        // in the column, chat isn't drawn over a video, and the chat menus offer only the column's sides
        String cl = DriftTest.src("ChatLayout.java");
        assertTrue(cl.contains("return !columnOn() && placedOver(store);"));
        assertTrue(cl.contains("return columnOn() ? COLUMN_PLACES : PLACES;"));
        // the settings (TV and phone page share them) say how chat and the panels sit with several streams
        String set = DriftTest.src("SettingsActivity.java");
        assertTrue(set.contains("or floating in a corner (half height). With several streams, always beside them\"}"));
        assertTrue(set.contains("How wide the chat panel is (all services), and the chat column with several streams\"}"));
        assertTrue(set.contains("{\"healthPosition\", \"Stream health position\", \"The corner it sits in: of the video, or of the screen with several streams (for the selected one);"));
        assertTrue(set.contains("{\"chatStatsPosition\", \"Chat stats position\", \"The corner it sits in: of the video, or of the screen with several streams (for the selected one);"));
        assertTrue(set.contains("with chats merged in multi-view, each stream has its own choice\"},"));
        // chat turned on or off (on the TV or the phone page) brings or takes away the column
        assertTrue(mv.contains("if (columnWidth() != laidColumn) {"));
        assertTrue(mv.contains("if (\"liveChat\".equals(key) || \"chat\".equals(key)) main.post(this::settle);"));
    }
}

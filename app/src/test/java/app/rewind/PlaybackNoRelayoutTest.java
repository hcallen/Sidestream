package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Laid out again with nothing changed (a highlight move, a pane resize): no new layout or page work. View setters
 * such as setMinimumWidth and setLayoutParams ask for a layout even when given the value they hold.
 */
public class PlaybackNoRelayoutTest {
    @Test
    public void healthCornersAreHeldAtANewSizeOnly() throws Exception {
        String src = Sources.main("StreamHealth");
        String hold = Sources.method(src, "    private static void holdAt(LinearLayout col, int w, int h) {");
        ScreensTest.inOrder(hold, "if (col.getMinimumWidth() != w) col.setMinimumWidth(w);", "if (col.getMinimumHeight() != h) col.setMinimumHeight(h);", "fillTo(col, h);");
        String arrange = Sources.method(src, "    private void arrange() {");
        assertTrue(arrange.contains("holdAt(col, kept == null ? 0 : kept[i][0], kept == null ? 0 : kept[i][1]);"));
        assertEquals("set only in holdAt", 1, Sources.count(src, ".setMinimumWidth("));
        assertEquals(1, Sources.count(src, "col.setMinimumHeight("));
    }

    @Test
    public void theNativePictureGetsNewLayoutParamsOnlyAtANewSize() throws Exception {
        String fit = Sources.method(Sources.main("NativeStream"), "    private void fitVideo(VideoSize s) {");
        ScreensTest.inOrder(fit, "ViewGroup.LayoutParams lp = surface.getLayoutParams();",
                "if (lp == null || lp.width != box[2] || lp.height != box[3])",
                "surface.setLayoutParams(new FrameLayout.LayoutParams(box[2], box[3], Gravity.CENTER));", "health.place(");
    }

    /** YouTube's chat page: its background, style and row filter are sent again only when they changed. */
    @Test
    public void youTubesChatPageIsStyledOnlyWhenTheLookChanges() throws Exception {
        String src = Sources.main("WebStream");
        String style = Sources.method(src, "    private void styleYtChat() {");
        ScreensTest.inOrder(style, "if (ytClear == null || ytClear != clear) {", "ytClear = clear;", "ytChat.setBackgroundColor(",
                "if (!ytChatOk) return;", "if (!css.equals(ytStyle)) {", "ytStyle = css;", "ytChat.evaluateJavascript(", "filterYoutubeReplay();");
        String filter = Sources.method(src, "    private void filterYoutubeReplay() {");
        ScreensTest.inOrder(filter, "if (args.equals(ytFilter)) return;", "ytFilter = args;", "ytChat.evaluateJavascript(YT_FILTER + \"(\" + args + \")\", null);");
        // A new page has none of it: everything is sent to it.
        ScreensTest.inOrder(Sources.method(src, "    private void setupYtChat(String url) {"), "ytClear = false;", "ytStyle = ytFilter = null;", "ytChat.loadUrl(url);");
    }
}

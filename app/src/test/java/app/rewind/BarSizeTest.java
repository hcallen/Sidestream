package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Owner, 2026-12-23: in multi-view a stream's bars (who's live, the seek bar) were drawn as big as on the whole
 * screen, jammed into the small window. They're sized for the window now.
 */
public class BarSizeTest {
    private static final int W = 1920, H = 1080;

    @Test public void aWindowCountsByItsTighterSide() {
        assertEquals("the whole screen", 1f, BarSize.of(W, H, W, H), 0);
        assertEquals("one of four", 0.5f, BarSize.of(960, 540, W, H), 0);
        assertEquals("one of two, one above the other: as wide as the screen but half as tall", 0.5f, BarSize.of(1920, 540, W, H), 0);
        assertEquals("one of two, side by side", 0.5f, BarSize.of(960, 1080, W, H), 0);
        assertEquals("Focus: the large one", 0.7f, BarSize.of(1382, 1080, W, H), 0);
        assertEquals("Focus: one of three small ones (28% wide, a third tall), to the nearest twentieth", 0.3f, BarSize.of(538, 360, W, H), 0);
        assertEquals("never counted as smaller than a quarter", 0.25f, BarSize.of(200, 100, W, H), 0);
        assertEquals("nearly the whole screen is the whole screen", 1f, BarSize.of(1900, 1070, W, H), 0);
        assertEquals("never more than the whole screen", 1f, BarSize.of(2400, 1400, W, H), 0);
        assertEquals("nothing laid out yet", 1f, BarSize.of(0, 0, W, H), 0);
        assertEquals(1f, BarSize.of(960, 540, 0, 0), 0);
    }

    @Test public void spacingShrinksWithTheWindowAndTextMoreGently() {
        assertEquals(48f, BarSize.dp(48, 1), 0);
        assertEquals(24f, BarSize.dp(48, 0.5f), 0);
        assertEquals(22f, BarSize.sp(22, 1), 0);
        assertEquals("a title in one of four: about 16, not 11", 15.56f, BarSize.sp(22, 0.5f), 0.01f);
        assertEquals("the large Focus window", 18.41f, BarSize.sp(22, 0.7f), 0.01f);
    }

    @Test public void textIsNeverTooSmallToRead() {
        for (float k : new float[]{0.25f, 0.3f, 0.5f, 0.7f})
            for (float full : new float[]{13, 14, 15, 22})
                assertTrue(full + " at " + k, BarSize.sp(full, k) >= 11f && BarSize.sp(full, k) <= full);
        assertEquals("small text in one of four stops at the smallest", 11f, BarSize.sp(13, 0.5f), 0);
        assertEquals(11f, BarSize.sp(15, 0.5f), 0);
        assertEquals("a title in the smallest window", 11f, BarSize.sp(22, 0.25f), 0);
        assertEquals("text already under the smallest isn't made bigger", 9f, BarSize.sp(9, 0.5f), 0);
    }

    @Test public void aSmallWindowsTitleTakesOneLine() {
        assertEquals(2, BarSize.titleLines(1));
        assertEquals(2, BarSize.titleLines(0.7f));
        assertEquals(1, BarSize.titleLines(0.5f));
        assertEquals(1, BarSize.titleLines(0.3f));
    }

    /** The picture shown while seeking fits above the line of a small bar (its top was cut off otherwise). */
    @Test public void theSeekPictureFitsAboveTheLine() {
        assertEquals("room to spare: full size", 356, SeekBar.previewWidth(356, 1728, 280));
        assertEquals("a narrow bar: three fifths of it", 240, SeekBar.previewWidth(356, 400, 280));
        assertEquals("little room above the line: as tall as the room, 178 wide for 100 tall", 178, SeekBar.previewWidth(356, 1728, 100));
        assertEquals(0, SeekBar.previewWidth(356, 1728, -12));
    }

    @Test public void multiViewTellsEachStreamItsWindowsShare() throws Exception {
        String layout = Sources.method(Sources.main("MultiView"), "private void layout()");
        assertTrue(layout.contains("p.s.sizeBars(n == 1 ? 1 : BarSize.of(r[i][2], r[i][3], root.getWidth(), root.getHeight()));"));
        String view = Sources.main("StreamView");
        String size = Sources.method(view, "final void sizeBars(float k)");
        assertTrue("nothing is laid out again for the same share", size.contains("if (k == barScale) return;"));
        String apply = Sources.method(view, "final void sizeBars() {");
        assertTrue(apply.contains("if (liveBar != null) liveBar.size(barScale);") && apply.contains("if (bar != null) bar.size(barScale);"));
        // A bar is made once its stream starts, after the window was sized: it takes the size as it's made.
        for (String player : new String[]{"NativeStream", "WebStream"}) {
            String src = Sources.main(player);
            assertEquals(player + ": the live bar", 1, Sources.count(src, "this::showOverlay);\n            sizeBars();"));
            assertEquals(player + ": the seek bar", 1, Sources.count(src, "new SeekBar(a, video, SEEK_HINT);\n            sizeBars();"));
            assertEquals(2, Sources.count(src, "sizeBars();"));
        }
    }

    @Test public void bothBarsTakeEverySizeFromTheShare() throws Exception {
        String seek = Sources.main("SeekBar"), live = Sources.main("LiveBar");
        String size = Sources.method(seek, "void size(float k)");
        assertTrue(size.contains("if (k == scale) return;"));
        assertTrue(size.contains("title.setMaxLines(BarSize.titleLines(k));"));
        assertTrue(size.contains("setPadding(px(c, 48), px(c, 48), px(c, 48), px(c, 28));"));
        for (String text : new String[]{"state", "title", "sub", "countdown", "left", "right", "hint"})
            assertTrue(text, size.contains(text + ".setTextSize(BarSize.sp("));
        assertTrue("the whole screen's sizes are set by the same code", Sources.method(seek, "SeekBar(Context c, Video v, String hintText)").contains("size(1);"));
        // No size is left fixed beside it: every length in the bar's layout goes through the share.
        String made = Sources.method(seek, "SeekBar(Context c, Video v, String hintText)");
        assertEquals(0, Sources.count(made, "setPadding("));
        assertEquals(0, Sources.count(made, "setMaxLines("));
        String resize = Sources.method(live, "void size(float k)");
        assertTrue("drawn again at the new size, only when it changed", resize.contains("if (k == scale) return;") && resize.contains("if (shown != null) show(shown);"));
        String show = Sources.method(live, "void show(Channel c)");
        // Its padding is set with its size, not with each thing it shows: the room it made for chat stays.
        assertEquals("the bar's own (what's inside it sets its own)", 0, Sources.count(show, "\n        setPadding("));
        assertTrue(Sources.method(live, "private void pad()").contains("setPadding(px(36), px(32), px(36), px(24));\n        ChatLayout.ownPadding(this);"));
        assertTrue(resize.contains("scale = k;\n        pad();"));
        assertTrue(Sources.method(live, "LiveBar(Activity a, ImageLoader images, Store store, Runnable fromStart, Runnable multi, Runnable touched)").contains("pad();"));
        assertTrue(size.contains("setPadding(px(c, 48), px(c, 48), px(c, 48), px(c, 28));\n        ChatLayout.ownPadding(this);"));
        for (String sp : new String[]{"c.name, sp(22)", "c.liveTitle, sp(15)", "status(c), sp(13)", "hint = Ui.rawText(a, \"\", sp(13)"}) assertTrue(sp, show.contains(sp));
        assertEquals("no text left at a fixed size", 0, Sources.count(show, ", 22, Ui.TEXT") + Sources.count(show, ", 15, Ui.TEXT") + Sources.count(show, ", 13, "));
    }
}

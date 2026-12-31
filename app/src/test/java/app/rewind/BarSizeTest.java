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

    /** The picture shown while seeking fits in the room over a small bar's card (its top was cut off otherwise). */
    @Test public void theSeekPictureFitsAboveTheLine() {
        assertEquals("room to spare: full size", 356, SeekBar.previewWidth(356, 1728, 280));
        assertEquals("a narrow bar: three fifths of it", 240, SeekBar.previewWidth(356, 400, 280));
        assertEquals("little room above the card: as tall as the room, 178 wide for 100 tall", 178, SeekBar.previewWidth(356, 1728, 100));
        assertEquals(0, SeekBar.previewWidth(356, 1728, -12));
    }

    @Test public void multiViewTellsEachStreamItsWindowsShare() throws Exception {
        String layout = Sources.method(Sources.main("MultiView"), "private void layout()");
        assertTrue(layout.contains("p.s.sizeBars(n == 1 ? 1 : BarSize.of(r[i][2], r[i][3], root.getWidth(), root.getHeight()));"));
        String view = Sources.main("StreamView");
        String size = Sources.method(view, "final void sizeBars(float k)");
        assertTrue("nothing is laid out again for the same share", size.contains("if (k == barScale) return;"));
        assertTrue("every bar there is, a live stream's rewind bar too", Sources.method(view, "final void sizeBars() {").contains("for (View bar : h.bottomBars) ((StreamBar) bar).size(barScale);"));
        // A bar is made once its stream starts, after the window was sized: it takes the size as it's made.
        assertTrue(Sources.method(view, "final <B extends StreamBar> B newBar(B bar)").contains("bar.size(barScale);"));
        for (String player : new String[]{"NativeStream", "WebStream"}) {
            String src = Sources.main(player);
            assertEquals(player + ": the live bar", 1, Sources.count(src, "liveBar = newBar(new LiveBar("));
            assertEquals(player + ": the seek bar", 1, Sources.count(src, "= newBar(new SeekBar("));
            assertEquals("no other way to make one", 2, Sources.count(src, "new LiveBar(") + Sources.count(src, "new SeekBar("));
        }
    }

    /** Every length and text on the card goes through the window's share; only what is under a hair's width stays. */
    @Test public void bothBarsTakeEverySizeFromTheShare() throws Exception {
        String card = Sources.main("StreamBar"), seek = Sources.main("SeekBar"), live = Sources.main("LiveBar");
        String size = Sources.method(card, "final void size(float k)");
        ScreensTest.inOrder(size, "if (k == scale) return;", "scale = k;", "setPadding(px(SIDE), 0, px(SIDE), px(FOOT));", "title.setTextSize(sp(Sp.HEAD));", "line.setTextSize(sp(Sp.TEXT));", "drawFace();", "drawChips();", "sized();");
        assertTrue(Sources.method(seek, "    void sized() {").contains("for (TextView t : new TextView[]{left, whole, state, countdown}) t.setTextSize(sp(Sp.TEXT));"));
        assertTrue(Sources.method(seek, "    void sized() {").contains("hint.setTextSize(sp(Sp.SMALL));"));
        assertTrue(Sources.method(live, "    void sized() {").contains("hint.setTextSize(sp(Sp.SMALL));"));
        assertTrue("the whole screen's sizes are set by the same code", seek.contains("size(1);") && live.contains("size(1);"));
        for (String made : new String[]{"    SeekBar(Activity a, ImageLoader images, Video v, String hintText) {", "    private TextView one(int color, boolean bold) {"})
            assertEquals(made, 0, Sources.count(Sources.method(seek, made), "setPadding(") + Sources.count(Sources.method(seek, made), "setTextSize("));
    }

    /** In a small window the title gets the room the chips would take. */
    @Test public void aSmallWindowHasNoChips() throws Exception {
        assertTrue("one of four still has them, Focus's small ones don't", BarSize.of(960, 540, W, H) >= StreamBar.CHIPS_FROM && BarSize.of(538, 360, W, H) < StreamBar.CHIPS_FROM);
        assertTrue(Sources.method(Sources.main("StreamBar"), "    private void drawChips() {").contains("chips.setVisibility(scale < CHIPS_FROM || said.isEmpty() ? GONE : VISIBLE);"));
    }
}

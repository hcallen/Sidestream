package app.rewind;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Multi-view: each stream's name tag (shown while picking a stream) sits in its own pane's top-left corner, and on
 * the screen layer above the corner panels (Chat stats, Stream health, Device status), which used to cover it.
 */
public class MultiBadgeTest {

    /** The tag is 10 px in from its pane's corner, wherever the pane is, and never wider than the pane allows. */
    @Test
    public void tagSitsInsideItsPane() {
        // Focus on a 1920-wide room: the large pane at 0,0 and a side pane at 1382,540 that is 538 wide.
        assertArrayEquals(new int[]{10, 10, 340}, MultiView.badgeSpot(new int[]{0, 0, 1382, 1080}, 10, 340));
        assertArrayEquals(new int[]{1392, 550, 340}, MultiView.badgeSpot(new int[]{1382, 540, 538, 540}, 10, 340));
        // A pane narrower than the widest tag: the tag shrinks to the pane less both margins.
        assertArrayEquals(new int[]{1392, 10, 180}, MultiView.badgeSpot(new int[]{1382, 0, 200, 113}, 10, 340));
        // Tinier than the margins: no room at all, never a negative width.
        assertArrayEquals(new int[]{15, 15, 0}, MultiView.badgeSpot(new int[]{5, 5, 12, 12}, 10, 340));
    }

    /** The tag is the screen's, lifted above the panels; leaving the pane takes its tag along. */
    @Test
    public void tagIsAbovePanels() throws Exception {
        String mv = DriftTest.src("MultiView.java");
        assertFalse(mv.contains("box.addView(badge"));
        assertTrue(mv.contains("root.addView(badge,"));
        assertTrue(mv.contains("onHudLayer(badge);"));
        assertTrue(mv.contains("onHudLayer(hint);"));
        assertTrue(mv.contains("v.setTranslationZ(Ui.dp(this, 2));"));
        assertFalse(mv.contains("root.removeView(p.box)")); // every removal goes through detach(), tag too
        // The panels never raise themselves over it.
        String health = DriftTest.src("StreamHealth.java") + DriftTest.src("InfoPanel.java") + DriftTest.src("DevicePanel.java");
        assertFalse(health.contains("setTranslationZ"));
        assertFalse(health.contains("setElevation"));
    }

    /**
     * The key bar along the screen's bottom would cover the name or seek bar of a stream at the bottom: those streams'
     * bars sit above it while it shows (stacked: only the lower one; side by side: both), and drop back when it goes.
     */
    @Test
    public void barsAboveTheKeyBar() throws Exception {
        int screen = 1080;
        assertFalse(MultiView.atBottom(new int[]{0, 0, 1440, 540}, screen)); // stacked: the upper one
        assertTrue(MultiView.atBottom(new int[]{0, 540, 1440, 540}, screen)); // stacked: the lower one
        assertTrue(MultiView.atBottom(new int[]{0, 0, 720, 1079}, screen)); // side by side, a pixel short from rounding
        assertFalse(MultiView.atBottom(new int[]{0, 270, 720, 405}, screen)); // side by side, letterboxed in the middle
        assertFalse(MultiView.atBottom(new int[]{0, 540, 1440, 540}, 0)); // not laid out yet
        String mv = DriftTest.src("MultiView.java");
        assertTrue(mv.contains("hint.setVisibility(View.VISIBLE);\n        liftBars();")); // shown
        assertTrue(mv.contains("p.badge.setVisibility(View.GONE);\n        liftBars();")); // gone
        assertTrue(mv.contains("liftBars(); // the panes' sizes are known now\n        placePanels(r);")); // and at every layout
        assertTrue(DriftTest.src("StreamHealth.java").contains("top = Math.max(top, reach(bar));")); // panels clear the lifted bar
    }
}

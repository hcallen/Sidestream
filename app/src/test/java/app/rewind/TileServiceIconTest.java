package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * New look, step 3: wide tiles tuck a compact translucent service pill beside LIVE or duration at the bottom-end
 * corner of the thumbnail so both text lines underneath stay clean and fade smoothly while scrolling; round channel
 * and category tiles put the service icon beside their centred name.
 */
public class TileServiceIconTest {

    @Test public void centeredNameFitsOrShrinksToRemainingWidth() {
        assertEquals("short name keeps its own width so the line stays centred", -1, Ui.fitBeside(120, 19, 40));
        assertEquals("exact fit needs no second measure", -1, Ui.fitBeside(120, 19, 101));
        assertEquals("one pixel over shrinks to the remaining width", 101, Ui.fitBeside(120, 19, 102));
        assertEquals("long name ellipsizes inside the remaining width", 101, Ui.fitBeside(120, 19, 250));
        assertEquals("narrower than the icon clamps cleanly to zero", 0, Ui.fitBeside(10, 19, 10));
        assertEquals("empty text needs no shrink", -1, Ui.fitBeside(120, 19, 0));
    }

    @Test public void streamSubtitleOmitsChannelNameWhenHeadingAlreadyIsIt() {
        assertEquals("NASA · 259 watching", Ui.streamSubtitle("NASA live from space", "NASA", "259 watching"));
        assertEquals("NASA", Ui.streamSubtitle("NASA live from space", "NASA", ""));
        assertEquals("259 watching", Ui.streamSubtitle("NASA", "NASA", "259 watching"));
        assertEquals("259 watching", Ui.streamSubtitle("nasa", "NASA", "259 watching"));
        assertEquals("259 watching", Ui.streamSubtitle("Some stream", "", "259 watching"));
        assertEquals("", Ui.streamSubtitle("NASA", "NASA", ""));
    }

    @Test public void noTilePutsTheServiceIconOnItsPicture() throws Exception {
        String ui = Sources.main("Ui");
        assertFalse("Ui.tag is retired", ui.contains("tag(T card, Service s)"));
        assertFalse("badgeUnder is retired", ui.contains("badgeUnder("));
        java.util.regex.Pattern thumbBadge = java.util.regex.Pattern.compile("ServiceIcons\\.badge\\([^;\\n]*,\\s*true\\s*\\)");
        assertTrue("pattern catches nested calls like the retired Ui.tag", thumbBadge.matcher("ServiceIcons.badge(card.getContext(), s, 24, true)").find());
        assertFalse("pattern allows inline non-thumbnail badges", thumbBadge.matcher("ServiceIcons.badge(c, s, TILE_ICON_DP, false)").find());
        for (java.io.File f : Sources.mainFiles()) {
            String src = Sources.text(f);
            assertFalse(f.getName() + " must not call Ui.tag", src.contains("Ui.tag("));
            assertFalse(f.getName() + " must not draw a thumbnail badge", thumbBadge.matcher(src).find());
        }
    }

    @Test public void wideStreamAndScheduleTilesPutTheIconBesideLiveOrDuration() throws Exception {
        String ui = Sources.main("Ui");
        String stream = Sources.method(ui, "    private static LinearLayout streamCard(");
        assertTrue(stream.contains("wideCard(c, width, images, service,"));
        String wide = Sources.method(ui, "    static LinearLayout wideCard(Context c, int widthDp, ImageLoader images, Service service,");
        ScreensTest.inOrder(wide,
                "Gravity.BOTTOM | Gravity.END",
                "corner.addView(servicePill(c, service), ip);",
                "corner.addView(badgeView(c, badge, badgeColor));",
                "scrollWhenFocused(s);", "evenLines(s);",
                "card.addView(s, new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT));");
        String pill = Sources.method(ui, "    private static FrameLayout servicePill(Context c, Service s) {");
        ScreensTest.inOrder(pill, "pill.setBackground(rounded(LABEL, dp(c, 4)));", "pill.addView(tileIcon(c, s),");
        assertTrue("scrolling lines fade smoothly at their edges",
                Sources.method(ui, "    static void scrollWhenFocused(TextView t) {").contains("t.setHorizontalFadingEdgeEnabled(true);"));
        String guide = Sources.method(Sources.main("MainActivity"), "    private View guideTile(GuideActivity.Item i) {");
        assertTrue("Home's Schedule tiles pass their service into wideCard", guide.contains("Ui.wideCard(this, images, i.c.service,"));
    }

    @Test public void roundChannelAndCategoryTilesShareTileLine() throws Exception {
        String ui = Sources.main("Ui");
        String pic = Sources.method(ui, "    private static LinearLayout pictureCard(Context c, View picture, Service service, String name, boolean live, String status) {");
        ScreensTest.inOrder(pic, "card.addView(picture);", "if (service != null) {", "card.addView(tileLine(c, service, n), lp);", "card.addView(s,");
        String line = Sources.method(ui, "    private static LinearLayout tileLine(Context c, Service s, TextView text) {");
        ScreensTest.inOrder(line,
                "fitBeside(max - getPaddingLeft() - getPaddingRight(), icon + gap, text.getMeasuredWidth())",
                "row.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);",
                "row.setBaselineAligned(false);",
                "lp.setMarginEnd(gap);",
                "row.addView(tileIcon(c, s), lp);");
        assertFalse("onMeasure must not trigger a second layout pass", line.contains("requestLayout") || line.contains("setMaxWidth"));
        assertTrue("categoryPicture still targets child 0", Sources.method(ui, "    static void categoryPicture(").contains("getChildAt(0)"));
        assertTrue("inProgress still targets child 0", Sources.method(ui, "    static <T extends View> T inProgress(").contains("getChildAt(0)"));
        assertTrue("categoryCounts still targets the last child", Sources.method(ui, "    static void categoryCounts(View card, CategoryLive.Counts n) {").contains("getChildCount() - 1"));
    }
}

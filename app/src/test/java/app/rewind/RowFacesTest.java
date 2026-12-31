package app.rewind;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The profile pictures in Following: the ones near the screen are loaded and held, the others aren't. */
public class RowFacesTest {
    /** A screen of 800 showing 1000 to 1800 of the list; every row is 100 high. */
    private static int away(int rowTop) {
        return RowFaces.away(rowTop, rowTop + 100, 1000, 1800);
    }

    @Test public void howFarARowIs() {
        assertEquals("on the screen", 0, away(1300));
        assertEquals("half off its top", 0, away(950));
        assertEquals("half off its end", 0, away(1750));
        assertEquals("above", 200, away(700));
        assertEquals("below", 200, away(2000));
    }

    @Test public void onlyNearTheScreenArePicturesLoaded() {
        assertTrue(RowFaces.loads(away(1300), 800));
        assertTrue("the next rows down, before they are reached", RowFaces.loads(away(2200), 800));
        assertTrue("and up", RowFaces.loads(away(500), 800));
        assertFalse("a whole screen further", RowFaces.loads(away(2600), 800));
        assertFalse(RowFaces.loads(away(0), 800));
    }

    @Test public void onlyFarFromItAreTheyLetGoOf() {
        assertFalse(RowFaces.goes(away(1300), 800));
        assertFalse("a screen away: kept for the way back", RowFaces.goes(away(2600), 800));
        assertTrue("three screens below", RowFaces.goes(away(4200), 800));
        assertTrue("three screens above", RowFaces.goes(RowFaces.away(1000, 1100, 3500, 4300), 800));
        for (int far = 0; far < 5000; far += 50) assertFalse("never both", RowFaces.loads(far, 800) && RowFaces.goes(far, 800));
    }

    /** A scroll draws many frames: the list isn't gone through for each, but always before a row that isn't loaded shows. */
    @Test public void theListIsGoneThroughEverySoOftenWhileItScrolls() {
        assertFalse(RowFaces.farEnough(1000, 1010, 800));
        assertTrue(RowFaces.farEnough(1000, 1300, 800));
        assertTrue("up too", RowFaces.farEnough(1000, 700, 800));
        int unseen = 0;
        while (!RowFaces.farEnough(0, unseen, 800)) unseen++;
        assertTrue("what comes on screen before the next look was loaded at the last", RowFaces.loads(unseen, 800));
    }

    @Test public void aPictureThatShowsIsLeftAlone() throws Exception {
        String faces = Sources.main("RowFaces");
        ScreensTest.inOrder(Sources.method(faces, "    void look() {"), "if (row.getHeight() == 0) continue;", "if (loads(far, height)) {",
                "boolean waits = far == 0 && !f.picture.isEmpty() && image.getDrawable() == null;", "if (waits || ImageLoader.changed(image.getTag(), f.picture)) images.load(", "} else if (goes(far, height) && image.getTag() != null) drop(f);");
        ScreensTest.inOrder(Sources.method(faces, "    void show(String key, String picture, boolean live) {"), "if (f.live == live) return;", "f.ring.setStroke(Ui.dp(c, RING_DP), live ? Ui.LIVE : 0);");
        assertEquals("the ring is never put in anew: that would lay the list out", 0, Sources.count(Sources.method(faces, "    void show(String key, String picture, boolean live) {"), "setBackground("));
        ScreensTest.inOrder(Sources.method(faces, "    private void drop(Face f) {"), "images.forget(f.view);", "setImageDrawable(null);");
        // Another picture in a place of a fixed size lays nothing out again: the list has a row for everyone followed.
        String ui = Sources.main("Ui"), fixed = Sources.method(ui, "    static final class FixedPicture extends ImageView {");
        assertTrue(Sources.method(ui, "    static FrameLayout face(").contains("new FixedPicture(c)"));
        ScreensTest.inOrder(fixed, "swapping = isLaidOut() && !isLayoutRequested();", "super.setImageDrawable(d);", "swapping = false;", "if (!swapping) super.requestLayout();");
    }

    @Test public void theListGivesItsPicturesBack() throws Exception {
        String settings = Sources.main("SettingsActivity");
        ScreensTest.inOrder(Sources.method(settings, "    private void build(boolean resetScroll)"), "faces.clear();", "pane.removeAllViews();");
        assertTrue(Sources.method(settings, "    protected void onDestroy()").contains("faces.close();"));
        assertTrue("held arrows: no picture is fetched for a row that only passes", Sources.method(settings, "    public boolean dispatchKeyEvent(KeyEvent e)").contains("ImageLoader.navigation(e);"));
        // The follow's own picture first; the live check may know one where the follow has none.
        assertTrue(Sources.method(settings, "    private void followShown(").contains("faces.show(e.key, J.first(e.follow.avatar, live == null ? \"\" : live.avatar), live != null);"));
    }

    /** A follow nothing is known of had its service's icon alone on the line under its name; the letter in a picture's place was read out before the name. */
    @Test public void theLineIsNeverOnlyAnIconAndTheLetterIsNotReadOut() throws Exception {
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "    private void followLine(").contains("e.hidden), e.service.label);"));
        assertTrue(Sources.method(Sources.main("Ui"), "    static FrameLayout face(").contains("f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);"));
    }

    /** Each arrow press looked through every view of every row for the next one: on the TiVo it took 28 ms with 160 rows, 45 with the pictures. */
    @Test public void anArrowPressLooksAtTheRowsOnly() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void followed()"), "LinearLayout row = (LinearLayout) row(",
                "row.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);", "faces.addTo(row, e.key, e.name);");
    }

    /** The page has the same red ring round the pictures of those who are live. */
    @Test public void theWebsiteHasTheRingToo() throws Exception {
        String page = Sources.main("WebPage");
        assertTrue(page.contains(".av.on-air{outline:2px solid #e5383b;"));
        assertEquals("with a picture and without one", 2, Sources.count(page, "class='av\"+(f.live?\" on-air\":\"\")+\"'"));
        assertTrue("a picture that doesn't load leaves its letter, and the ring", page.contains("function avErr(img){var d=document.createElement('div');d.className=img.className;"));
        assertEquals("the TV's red", 0xFFE5383B, Ui.LIVE);
    }
}

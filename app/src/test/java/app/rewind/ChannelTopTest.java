package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

/** The channel page's top (owner's mock-up, 2026-12-29): a picture behind it, round buttons, and two small cards. */
public class ChannelTopTest {
    private static Video past(String thumb) {
        Video v = new Video();
        v.thumb = thumb;
        return v;
    }

    @Test public void thePictureBehindIsWhatIsOnElseTheNewestStream() {
        Channel c = new Channel();
        c.service = Service.YOUTUBE;
        c.liveThumb = "live.jpg";
        List<Video> videos = Arrays.asList(past(""), past("new.jpg"), past("old.jpg"));
        assertEquals("offline: not the picture it had while it was on", "new.jpg", ChannelActivity.behind(c, videos));
        assertEquals("nothing loaded yet", "", ChannelActivity.behind(c, null));
        c.live = true;
        assertEquals("live.jpg", ChannelActivity.behind(c, videos));
        c.liveThumb = "";
        assertEquals("live without a picture", "new.jpg", ChannelActivity.behind(c, videos));
        assertEquals("", ChannelActivity.behind(c, Collections.emptyList()));
    }

    @Test public void theGroupsButtonNamesTheGroup() {
        assertEquals("Groups", ChannelActivity.groupsLabel(new ArrayList<>()));
        assertEquals("Space", ChannelActivity.groupsLabel(Collections.singletonList("Space")));
        assertEquals("Space +2", ChannelActivity.groupsLabel(Arrays.asList("Space", "Relax", "Music")));
        try {
            I18n.use(Collections.singletonMap("Music", "Musik"), "de");
            assertEquals("a name stays as it was typed", "Music", ChannelActivity.groupsLabel(Collections.singletonList("Music")));
        } finally {
            I18n.use(Collections.emptyMap(), "en");
        }
    }

    /** Built again with the rest of the top, the picture would be loaded again and flash. */
    @Test public void thePictureBehindIsLoadedOnlyWhenItIsAnother() throws Exception {
        String page = Sources.main("ChannelActivity");
        assertTrue(Sources.method(page, "    private void showBehind()").contains("if (still(picture).equals(still(behindShows))) {"));
        assertTrue("coming back asks again for what didn't load", Sources.method(page, "    protected void onResume()").contains("images.retryMissing();"));
        assertTrue("one that came isn't asked for again", Sources.main("ImageLoader").contains("missing.remove(v);"));
        ScreensTest.inOrder(Sources.method(page, "    private void showBehind()"), "images.retryMissing();", "return;", "behindShows = picture;", "images.load(");
        assertFalse(Sources.method(page, "    void fillHeader()").contains("new Ui.FixedPicture("));
        assertTrue("which groups, not only how many: the button names one", Sources.method(page, "    private List<Object> headerFrom()").contains("store.groupsOf(c)") && !Sources.method(page, "    private List<Object> headerFrom()").contains("groupsOf(c).size()"));
        assertEquals("Twitch's newer still of the same stream", ChannelActivity.still("https://pic/a-480x270.jpg?t=5988"), ChannelActivity.still("https://pic/a-480x270.jpg?t=5989"));
        assertEquals("https://pic/a.jpg?s=2", ChannelActivity.still("https://pic/a.jpg?s=2"));
    }

    /** On its own page a stream's line starts with when it was, not with the channel's name again. */
    @Test public void aTileLeavesOutWhoseItIs() throws Exception {
        assertTrue(Sources.method(Sources.main("ChannelActivity"), "    private LinearLayout tile(").contains("Ui.ownVideoCard("));
        assertTrue("no channel to put in its line, but its name for a title when it has none", Sources.method(Sources.main("Ui"), "    static LinearLayout ownVideoCard(")
                .contains("J.first(v.title == null ? \"\" : v.title.trim(), v.channelName, v.channelLogin), \"\","));
        assertEquals("Today", Ui.streamSubtitle("Docking", "", "Today"));
    }

    @Test public void thePageComesOnWithWhatIsAboveTheHighlight() {
        assertEquals("a button: the very top", 0, ChannelActivity.showFrom(330, 460, 790, 80));
        assertEquals("the first streams: with their title", 380, ChannelActivity.showFrom(472, 460, 790, 80));
        assertEquals("further down: the tile itself", 822, ChannelActivity.showFrom(822, 460, 790, 80));
    }

    /** Tiles, their gaps, and the sides fill the page beside the menu, and never more. */
    @Test public void theTilesFitBesideTheMenu() {
        for (int[] g : new int[][]{{4, 22, 6}, {3, 22, 8}, {3, 36, 8}, {5, 36, 8}}) {
            int all = SideBar.RAIL_DP + 2 * (g[1] - g[2]) + g[0] * (Ui.gridTileDp(960, g[0], g[1], g[2]) + 2 * g[2]);
            assertTrue(all + " of 960", all <= 960 && all > 960 - g[0]);
        }
    }

    /** German, French, and Italian buttons are wider than the page for a stream that can be resumed: the group's name gives way, the others stay whole. */
    @Test public void theGroupsNameGivesWay() throws Exception {
        String top = Sources.method(Sources.main("ChannelActivity"), "    void fillHeader()");
        ScreensTest.inOrder(top, "gives.weight = 1;", "actions.addView(groups, gives);", "setSingleLine(true);", "header.addView(actions, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,");
    }
}

package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Home's rows after a check of who's live: every check brings new channel objects, and comparing those made every
 * row count as changed, built again, and the highlighted tile shrink and grow. Tiles are compared by what they show.
 */
public class HomeTileLooksTest {
    private static Channel live(String id, long viewers) {
        Channel c = new Channel();
        c.service = Service.TWITCH;
        c.id = c.login = id;
        c.name = "Name " + id;
        c.avatar = "https://pic/" + id;
        c.live = true;
        c.liveTitle = "Title " + id;
        c.liveThumb = "https://thumb/" + id;
        c.viewers = viewers;
        return c;
    }

    private static List<List<Object>> row(Channel... cs) {
        List<List<Object>> out = new ArrayList<>();
        for (Channel c : cs) out.add(RowKeys.liveLook(c, c.viewers + " watching", false));
        return out;
    }

    private static final List<Object> HEAD = Collections.singletonList("");

    @Test public void aNewCheckThatShowsTheSameLeavesTheRowAlone() {
        RowKeys<String> drawn = new RowKeys<>();
        Channel a = live("a", 10), b = live("b", 20);
        assertSame("first time: built", RowKeys.ALL, drawn.changed("live", HEAD, row(a, b)));
        // The next check: new objects (copies), saying the same.
        Channel a2 = a.copy(), b2 = b.copy();
        List<Integer> changed = drawn.changed("live", HEAD, row(a2, b2));
        assertNotSame("not built again", RowKeys.ALL, changed);
        assertTrue("no tile drawn again", changed.isEmpty());
    }

    @Test public void onlyTheTileThatChangedIsDrawnAgain() {
        RowKeys<String> drawn = new RowKeys<>();
        drawn.changed("live", HEAD, row(live("a", 10), live("b", 20), live("c", 30)));
        assertEquals(Collections.singletonList(1), drawn.changed("live", HEAD, row(live("a", 10), live("b", 21), live("c", 30))));
        assertEquals(Arrays.asList(0, 2), drawn.changed("live", HEAD, row(live("a", 11), live("b", 21), live("c", 31))));
    }

    @Test public void otherTilesAnotherOrderOrHeadBuildItWhole() {
        RowKeys<String> drawn = new RowKeys<>();
        drawn.changed("live", HEAD, row(live("a", 10), live("b", 20)));
        assertSame("another order", RowKeys.ALL, drawn.changed("live", HEAD, row(live("b", 20), live("a", 10))));
        assertSame("one more", RowKeys.ALL, drawn.changed("live", HEAD, row(live("b", 20), live("a", 10), live("c", 1))));
        assertSame("one gone", RowKeys.ALL, drawn.changed("live", HEAD, row(live("b", 20), live("a", 10))));
        assertSame("Watch together changed", RowKeys.ALL, drawn.changed("live", Collections.singletonList("2 x"), row(live("b", 20), live("a", 10))));
        drawn.forget("live");
        assertSame("forgotten", RowKeys.ALL, drawn.changed("live", Collections.singletonList("2 x"), row(live("b", 20), live("a", 10))));
    }

    /** Each thing a live tile shows makes it another. */
    @Test public void everythingALiveTileShowsCounts() {
        Channel a = live("a", 10);
        List<Object> base = RowKeys.liveLook(a, "10 watching", false);
        assertEquals("its tag first: the tile's own", "c:TWITCH:a", base.get(0));
        assertEquals(base, RowKeys.liveLook(a.copy(), "10 watching", false));
        Channel x = live("a", 10);
        x.liveThumb = "https://thumb/other";
        assertNotEquals(base, RowKeys.liveLook(x, "10 watching", false));
        x = live("a", 10);
        x.liveTitle = "Another title";
        assertNotEquals(base, RowKeys.liveLook(x, "10 watching", false));
        x = live("a", 10);
        x.name = "Renamed";
        assertNotEquals(base, RowKeys.liveLook(x, "10 watching", false));
        x = live("a", 10);
        x.liveCategory = "Chess";
        assertNotEquals(base, RowKeys.liveLook(x, "10 watching", false));
        assertNotEquals("viewers, time on", base, RowKeys.liveLook(a, "11 watching", false));
        assertNotEquals("In progress", base, RowKeys.liveLook(a, "10 watching", true));
        x = live("a", 10);
        x.service = Service.KICK;
        assertNotEquals("another service's channel", base, RowKeys.liveLook(x, "10 watching", false));
    }

    @Test public void everythingARoundTileShowsCounts() {
        Channel a = live("a", 10);
        a.live = false;
        List<Object> base = RowKeys.channelLook(a, "Offline", false);
        assertEquals(base, RowKeys.channelLook(a.copy(), "Offline", false));
        Channel x = a.copy();
        x.live = true;
        assertNotEquals("the live ring", base, RowKeys.channelLook(x, "Offline", false));
        x = a.copy();
        x.avatar = "https://pic/new";
        assertNotEquals(base, RowKeys.channelLook(x, "Offline", false));
        x = a.copy();
        x.name = "Renamed";
        assertNotEquals(base, RowKeys.channelLook(x, "Offline", false));
        assertNotEquals(base, RowKeys.channelLook(a, "LIVE · 10", false));
        assertNotEquals("In progress", base, RowKeys.channelLook(a, "Offline", true));
    }

    /**
     * What a tile is compared by can't drift from what the tile draws: every field of the channel that Ui's live and
     * round tiles read is in the look, and Home hands the look the same values the tiles work out.
     */
    @Test public void theLooksCoverWhatTheTilesDraw() throws Exception {
        String ui = Sources.main("Ui"), keys = Sources.main("RowKeys");
        String liveLook = Sources.method(keys, "    static List<Object> liveLook("), channelLook = Sources.method(keys, "    static List<Object> channelLook(");
        String liveCard = Sources.method(ui, "    static LinearLayout liveCard("), channelCard = Sources.method(ui, "    static LinearLayout channelCard(Context c, ImageLoader images, Channel ch, String status, Store store)");
        assertCovered(liveCard, liveLook);
        assertCovered(channelCard, channelLook);
        // Under the title the name, then the category, and at the end of that line viewers and time live, in full (owner, 2026-12-31).
        ScreensTest.inOrder(liveCard, "J.first(ch.name, ch.login)", "join(ch.liveCategory)", "liveStarted(store, ch)", "liveNumbers(c, ch)", "if (numbers == null) return card;",
                "line.addView(who, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));", "line.addView(numbers);");
        String numbers = Sources.method(ui, "    private static TextView liveNumbers(Context c, Channel ch)");
        ScreensTest.inOrder(numbers, "rawText(c, \"\", Sp.LABEL, MUTED, false)", "sayNumbers(t, ch, said);", "evenLines(t);");
        ScreensTest.inOrder(Sources.method(ui, "    private static void sayNumbers(TextView t, Channel ch, String said)"), "t.setText(iconed(said));", "t.setTextColor(MUTED);", "t.setSingleLine(true);", "t.setContentDescription(");
        ScreensTest.inOrder(channelCard, "if (ch.live && !status.equals(\"LIVE\")) sayNumbers(", "ch, status);");
        assertEquals("Ann · Chess", Ui.streamSubtitle("Friday Blitz", "Ann", "Chess"));
        assertTrue("the tile says what Home compares", Sources.method(ui, "    private static TextView liveNumbers(Context c, Channel ch)").contains("String said = liveDetails(ch);"));
        assertTrue(channelCard.contains("liveStarted(store, ch)") && channelCard.contains("status"));
        String home = Sources.main("MainActivity");
        assertTrue(Sources.method(home, "    private Tile liveTileOf(Channel c)").contains("RowKeys.liveLook(c, Ui.liveDetails(c), Ui.liveStarted(store, c))"));
        String round = Sources.method(home, "    private Tile channelTileOf(Channel c, String status, Runnable hold)");
        assertTrue(round.contains("RowKeys.channelLook(c, status, Ui.liveStarted(store, c))"));
        assertTrue("drawn with the status compared", round.contains("Ui.channelCard(this, images, c, status, store)"));
    }

    /** Owner, 2027-01-01: everyone live says how many watch and for how long, in Following, recently watched, and Search too, not only in Live now. */
    @Test public void everyLiveChannelSaysItsNumbers() throws Exception {
        Channel c = new Channel();
        c.service = Service.KICK;
        c.live = true;
        assertEquals("nothing known yet", "LIVE", Ui.liveStatus(c));
        c.viewers = 1200;
        assertEquals("👁  1.2K", Ui.liveStatus(c));
        c.liveStartedAt = System.currentTimeMillis() - 133 * 60_000L - 20_000;
        assertEquals("👁  1.2K   🕒  2:13", Ui.liveStatus(c));
        assertEquals("the same as its wide tile", Ui.liveDetails(c), Ui.liveStatus(c));
        c.viewers = 0;
        assertEquals("🕒  2:13", Ui.liveStatus(c));
        String home = Sources.main("MainActivity");
        assertTrue("Following", Sources.method(home, "    private String channelStatus(Channel c) {").contains("c.live ? Ui.liveStatus(c)"));
        assertTrue("recently watched", Sources.method(home, "    private void fillRecent()").contains("c.live ? Ui.liveStatus(c)"));
        assertTrue("Search", Sources.method(Sources.main("SearchActivity"), "    private void showChannels(").contains("c.live ? Ui.liveStatus(c)"));
    }

    private static void assertCovered(String tile, String look) {
        Matcher m = Pattern.compile("\\bch\\.(\\w+)").matcher(tile);
        int fields = 0;
        while (m.find()) {
            fields++;
            String field = m.group(1);
            if (field.equals("service")) assertTrue("the service is in the tag", look.contains("c.key()"));
            else assertTrue(field + " is drawn but not compared", look.contains("c." + field));
        }
        assertTrue(fields > 2);
    }

    /** Home's channel rows go through the tile looks; a kept tile acts on the newest channel the last check gave. */
    @Test public void homeComparesTilesNotChannelObjects() throws Exception {
        String home = Sources.main("MainActivity");
        String following = Sources.method(home, "    private void fillFollowing(boolean liveOnly)"), live = Sources.method(home, "    private void fillLive(");
        assertTrue(live.contains("tiles.add(liveTileOf(c));"));
        assertTrue(live.contains("drawTiles(liveRow, Collections.singletonList(togetherLook(filteredLive)), tiles,"));
        assertTrue(following.contains("tiles.add(channelTileOf(c, channelStatus(c), null));"));
        assertTrue(following.contains("drawTiles(followRow, Collections.emptyList(), tiles, null);"));
        assertTrue(Sources.method(home, "    private void fillRecent()").contains("drawTiles(recentRow,"));
        String groups = Sources.method(home, "    private void fillGroups(List<Store.Followed> allFollowed)");
        ScreensTest.inOrder(groups, "List<Integer> changed = drawn.changed(section, head, looks(tiles));",
                "if (changed != RowKeys.ALL) {", "swapTiles(shown.strip, changed, tiles);", "continue;", "section.removeAllViews();");
        assertFalse("a choice's channel object isn't compared", groups.contains("choice.channel : choice.video"));
        // The pills act on lists kept up to date while the row stays.
        ScreensTest.inOrder(groups, "shown.together.clear();", "shown.choices.addAll(choices);",
                "GroupBar.add(this, bar, store, g, several, shown.together, shown.choices,");
        // A kept tile opens what the last check knows.
        ScreensTest.inOrder(Sources.method(home, "    private LinearLayout liveTile(Channel c)"), "Channel now = latest(c);", "Ui.openLive(this, now, store);", "followedOptions(latest(c));");
        String round = Sources.method(home, "    private Tile channelTileOf(Channel c, String status, Runnable hold)");
        assertTrue(round.contains("ChannelActivity.open(this, latest(c))"));
        assertTrue(Sources.method(home, "    private void addWatchTogetherCard(").contains("MultiView.openChannels(this, latest(pick), store.multiFocus())"));
        // Only the tiles that changed are replaced, the highlighted one put in first and already grown.
        ScreensTest.inOrder(Sources.method(Sources.main("FocusHold"), "    static void swap("), "boolean focused = old.hasFocus();", "if (focused) grown(old, now);",
                "g.addView(now, at,", "if (focused) now.requestFocus();", "g.removeView(old);");
    }

    /** Owner, 2026-12-23: "Watch together in Live now and groups" is off until it's switched on; off, there's no tile. */
    @Test public void watchTogetherIsOffUntilSwitchedOn() throws Exception {
        FakePrefs.App app = new FakePrefs.App();
        assertFalse("a new install", FakePrefs.store(app).watchTogetherCard());
        FakePrefs.store(app).setWatchTogetherCard(true);
        assertTrue("it stays as chosen", FakePrefs.store(app).watchTogetherCard());
        assertTrue(Sources.method(Sources.main("MainActivity"), "private String togetherLook(List<Channel> live)").contains("if (!store.watchTogetherCard() || live.size() < 2) return \"\";"));
    }
}

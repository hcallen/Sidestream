package app.rewind;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Redraws and requests Home and the screens beside it made for nothing, or missed. */
public class HomeRedrawsKeptTest {
    /** Refresh during a running check started a second full check; a real Refresh still starts one. */
    @Test public void refreshWaitsForTheCheckOnItsWay() throws Exception {
        String home = Sources.main("MainActivity");
        assertTrue(home.contains("side = SideBar.home(this, this::toTop, this::refresh);"));
        ScreensTest.inOrder(Sources.method(home, "    private void refresh()"), "pastAll.nextLoad = 0;",
                // Asked for is said before the check starts: its categories are all asked about then, not only those due.
                "manualRefresh = true;", "if (!followLoading) loadFollowing();", "showLiveClock();");
        // That check's answer loads the past streams again (nextLoad 0 lets it).
        ScreensTest.inOrder(Sources.method(home, "    private void loadFollowing()"), "fresh = out;", "fillFollowing();", "loadPast(false);");
    }

    /** A past-streams load overtaken by a newer one moved the turn on anyway: its channels were skipped till next time. */
    @Test public void onlyAUsedLoadMovesTheTurnOn() throws Exception {
        String load = Sources.method(Sources.main("MainActivity"), "    private void loadPast(PastState st, List<Store.Followed> list, boolean force)");
        assertEquals(1, Sources.count(load, "st.turn.put("));
        ScreensTest.inOrder(load, "takeTurns(lists, start, PAST_CHANNELS)", "io.execute(", "if (gen != st.gen || gone()) return;",
                "for (int i = 0; i < svcs.size(); i++) st.turn.put(svcs.get(i), start[i]);", "keepLoaded(");
    }

    /** Answers arriving while home is behind a stream keep their data and draw nothing; coming back draws every row once. */
    @Test public void nothingIsDrawnBehindAStream() throws Exception {
        String home = Sources.main("MainActivity");
        ScreensTest.inOrder(Sources.method(home, "    protected void onStop()"), "stopped = true;", "main.removeCallbacks(partialLive);");
        assertTrue(Sources.method(home, "    protected void onStart()").contains("stopped = false;"));
        assertTrue(Sources.method(home, "    private void whenShown(Runnable draw)").contains("if (!stopped) draw.run();"));
        assertTrue(home.contains("if (!gone() && followLoading && !holdKeys && !stopped) steadyOrTop(() -> fillFollowing(true));"));
        // The data first, then the drawing only when shown.
        ScreensTest.inOrder(Sources.method(home, "    private void loadFollowing()"), "store.refreshFollowedBatch(r.channels);", "fresh = out;",
                "whenShown(() -> steadyOrTop(() -> {", "releaseKeys();");
        ScreensTest.inOrder(Sources.method(home, "    private void loadPast(PastState st, List<Store.Followed> list, boolean force)"),
                "st.videos = out;", "boolean saved = store.updateFrom(out);", "whenShown(() -> steady(() -> {", "fillPast(st);");
        ScreensTest.inOrder(Sources.method(home, "    private void loadGroupVideos("), "boolean saved = store.updateFrom(all);",
                "groupsLoading = false;", "whenShown(() -> {", "fillGroups(");
        ScreensTest.inOrder(Sources.method(home, "    private void checkStillLive("), "store.markEnded(", "whenShown(() -> {", "fillContinue();");
        assertTrue(Sources.method(home, "    void picturesUpdated()").contains("whenShown(this::fillFollowing);"));
        // Coming back draws every row from what's known (each only where it changed).
        String resume = Sources.method(home, "    protected void onResume()");
        ScreensTest.inOrder(resume, "fillContinue();", "fillWatchLater();", "fillLineups();", "fillCategories();", "fillFollowing();", "loadPast(false);");
    }

    /** Groups: a row's line says its channel's last stream; when those came in, the rows on screen weren't told. */
    @Test public void groupRowsShowTheirStreamsWhenTheyCome() throws Exception {
        String groups = Sources.main("GroupActivity");
        ScreensTest.inOrder(Sources.method(groups, "    private void fetchMissingData(List<Channel> list)"), "MainActivity.fetchGroupVideos(io, list, all -> {",
                "store.updateFrom(all);", "select(false);", "rebindShown();", "loadingVideos = true;");
        String rebind = Sources.method(groups, "    private void rebindShown()");
        ScreensTest.inOrder(rebind, "int first = list.getFirstVisiblePosition();", "for (int i = 0; i < list.getChildCount(); i++) {",
                "rows.getView(first + i, list.getChildAt(i), list);");
        assertFalse("only the rows on screen, not the whole list", rebind.contains("notifyDataSetChanged"));
        assertTrue("a row's line comes from the streams", groups.contains("rowLine(GroupActivity.this, c, GroupSort.latest(c, MainActivity.groupVideos),"));
    }

    /** The channel page built its whole top again on every return, changed or not. */
    @Test public void theChannelPageTopIsBuiltOnlyWhenItChanged() throws Exception {
        String channel = Sources.main("ChannelActivity");
        String resume = Sources.method(channel, "    protected void onResume()");
        assertTrue(resume.contains("savedChanged();"));
        assertFalse(resume.contains("fillHeader()"));
        assertTrue(Sources.method(channel, "    public void savedChanged()").contains("if (!drawn.same(header, headerFrom())) fillHeader();"));
        // What changes with time alone is part of what it's compared by.
        String from = Sources.method(channel, "    private List<Object> headerFrom()");
        assertTrue(from.contains("(c.live ? Ui.liveLine(c) : \"\")"));
        assertTrue(from.contains("Replays.canContinue(rec, p, liveSaved, now)") && from.contains("Replays.canPlay(rec, liveSaved, 0, now)"));
    }

    /** Guide and Groups rows made a new avatar each time they were bound to another channel. */
    @Test public void aRowKeepsItsAvatarView() throws Exception {
        assertFalse("the same picture: not loaded again", ImageLoader.changed("https://pic/a@96", "https://pic/a"));
        assertTrue(ImageLoader.changed("https://pic/a@96", "https://pic/b"));
        assertTrue("nothing loaded yet", ImageLoader.changed(null, "https://pic/b"));
        assertFalse("no picture, none shown", ImageLoader.changed(null, ""));
        assertFalse("no picture, none loaded", ImageLoader.changed("@96", ""));
        assertTrue("a picture to take away", ImageLoader.changed("https://pic/a@96", ""));
        String bind = Sources.method(Sources.main("ChannelPage"), "        void bind(Channel c, String leadText, String nameText, String metaText, boolean live, int color)");
        assertTrue(bind.contains("avatar(this, 1, bound != null, boundLive, c, live);"));
        assertTrue(Sources.main("PlanRow").contains("page.avatar(card, 0, bound != null, boundLive, i.c, i.on);"));
        String avatar = Sources.method(Sources.main("ChannelPage"), "    void avatar(ViewGroup row, int at, boolean had, boolean wasLive, Channel c, boolean live) {");
        ScreensTest.inOrder(avatar, "if (had && wasLive == live) {", "ImageLoader.changed(iv.getTag(), c.avatar)", "return;", "Ui.avatarView(");
        // The view it reuses is laid out as Ui makes it: the initial, then the picture.
        ScreensTest.inOrder(Sources.method(Sources.main("Ui"), "    static FrameLayout face("), "f.addView(initial(", "f.addView(iv,");
        assertTrue(Sources.method(Sources.main("Ui"), "    static FrameLayout avatarView(").contains("FrameLayout f = face(c, name, sizeDp);"));
    }

    /** A past-stream link sent while no Sidestream screen was in front was dropped; a live one opens its channel's page. */
    @Test public void aPastStreamLinkOpensWithSidestreamBehind() throws Exception {
        String links = Sources.main("Links");
        String open = Sources.method(links, "    private static void openVideo(Video v, String link)");
        assertFalse(open.contains("if (a == null) return;"));
        ScreensTest.inOrder(open, "if (a != null) play(a, v, at);", "else ChannelActivity.openPlaying(Provider.app, v, at);");
        ScreensTest.inOrder(Sources.method(links, "    static void play(Activity a, Video v, long at)"), "Sheet.close(a);",
                "if (at > 0) Ui.startVideo(a, v, at);", "else Ui.openVideo(a, v, new Store(a));");
        String channel = Sources.main("ChannelActivity");
        ScreensTest.inOrder(Sources.method(channel, "    static void openPlaying(Context c, Video v, long atMs)"),
                "intent(c, Ui.channelOf(v))", ".putExtra(EXTRA_PLAY, v).putExtra(EXTRA_AT, atMs)");
        assertTrue("from outside a screen: a task of its own", Sources.method(channel, "    private static Intent intent(Context c, Channel ch)")
                .contains("if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);"));
        ScreensTest.inOrder(Sources.method(channel, "    protected void onCreate(Bundle b)"), "load();", "if (b == null) playSent();");
        ScreensTest.inOrder(Sources.method(channel, "    private void playSent()"), "getIntent().getSerializableExtra(EXTRA_PLAY)",
                "getIntent().removeExtra(EXTRA_PLAY);", "Links.play(this, v, at);");
    }

    /** What a tile says under its title was worked out twice each redraw: once to compare, once to draw. */
    @Test public void eachSubtitleIsWorkedOutOnce() throws Exception {
        String home = Sources.main("MainActivity");
        String cont = Sources.method(home, "    private void fillContinue()");
        assertEquals(1, Sources.count(cont, "continueDetails(p)"));
        assertTrue(cont.contains("Ui.resumeCard(this, images, p, details, picture)"));
        assertEquals("and so is its picture", 1, Sources.count(cont, "LeftAt.address("));
        String recent = Sources.method(home, "    private void fillRecent()");
        assertEquals(1, Sources.count(recent, "liveStatus(c)"));
        assertFalse(recent.contains("Ui.join(\"LIVE\""));
        String round = Sources.method(home, "    private Tile channelTileOf(Channel c, String status, Runnable hold)");
        assertFalse("the status handed in is the one drawn", round.contains("channelStatus("));
        String video = Sources.method(home, "    private Tile videoTileOf(Video v, Store.Progress p, boolean listed)");
        assertEquals(1, Sources.count(video, "Ui.videoSubtitle("));
        String grid = Sources.method(Sources.main("ChannelActivity"), "    private void fillGrid()");
        assertEquals("each stream's place looked up once", 1, Sources.count(grid, "store.getFor(v)"));
    }

    /** Coming back to Home worked Past streams out twice: once by itself, once as its load was looked at. */
    @Test public void pastStreamsAreWorkedOutOnceOnComingBack() throws Exception {
        String home = Sources.main("MainActivity");
        String resume = Sources.method(home, "    protected void onResume()");
        // By itself only where a check of who's live comes first, and the load after it.
        assertEquals(2, Sources.count(resume, "fillPast();"));
        ScreensTest.inOrder(resume, "if (otherServices) {", "fillPast();", "loadFollowing();", "return;", "adoptShared()",
                "fillPast();", "loadFollowing();", "} else {", "loadPast(false);");
        String load = Sources.method(home, "    private void loadPast(PastState st, List<Store.Followed> list, boolean force)");
        // The load draws what's kept at once, due or not, and again only with its answers.
        ScreensTest.inOrder(load, "if (list.isEmpty()) {", "fillPast(st);", "return;", "fillPast(st);", "if (!force && keyStr.equals(st.lastKeys)",
                "io.execute(", "fillPast(st);");
        assertEquals(3, Sources.count(load, "fillPast(st);"));
    }

    /** Rows hidden in Settings were built all the same, pictures and all, and Continue watching asked who is still live. */
    @Test public void aHiddenRowIsNeitherBuiltNorAskedFor() throws Exception {
        String home = Sources.main("MainActivity");
        String hidden = Sources.method(home, "    private boolean hiddenRow(String id, LinearLayout row)");
        ScreensTest.inOrder(hidden, "if (store.homeRowShown(id)) return false;", "row.removeAllViews();", "drawn.forget(row);", "return true;");
        String[][] rows = {{"fillContinue()", "continue", "store.continueWatching()"}, {"fillWatchLater()", "watchlater", "store.watchLater()"},
                {"fillLineups()", "lineups", "store.lineups()"}, {"fillRecent()", "recent", "store.recentChannels()"},
                {"fillPast(PastState st)", "past", "pastToShow("}, {"fillGroups(List<Store.Followed> allFollowed)", "groups", "store.groups()"}};
        for (String[] r : rows)
            ScreensTest.inOrder(Sources.method(home, "    private void " + r[0]), "if (hiddenRow(\"" + r[1] + "\", ", ")) return;", r[2]);
        String follows = Sources.method(home, "    private void fillFollowing(boolean liveOnly)");
        ScreensTest.inOrder(follows, "boolean showLive = !hiddenRow(\"live\", liveRow);", "if (liveOnly && !showLive) return;", "if (showLive) fillLive(");
        assertFalse("only through the check", follows.contains("liveTileOf("));
        for (String[] r : rows) assertTrue(r[1] + " is one of Home's rows", java.util.Arrays.asList(Store.HOME_ROWS).contains(r[1]));
        assertTrue(java.util.Arrays.asList(Store.HOME_ROWS).contains("live"));
    }

    /** A channel page whose videos didn't answer a Refresh dropped its list while the tiles stayed: a tile's menu then crashed it. */
    @Test public void aFailedRefreshKeepsTheChannelsStreams() throws Exception {
        String channel = Sources.main("ChannelActivity");
        String load = Sources.method(channel, "    private void load()");
        ScreensTest.inOrder(load, "if (vs != null) {", "videos = vs;", "liveSaved = saved;", "}", "fillHeader();", "if (vs == null) {", "return;", "fillGrid();");
        assertEquals("nowhere else is it set", 1, Sources.count(channel, "videos = "));
    }
}

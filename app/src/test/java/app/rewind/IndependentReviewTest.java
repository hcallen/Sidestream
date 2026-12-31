package app.rewind;

import static org.junit.Assert.*;

import org.junit.Test;

/** What the independent review of the new look found (2026-12-31), where no other test has its place. */
public class IndependentReviewTest {
    /** The quality on a website player's bar was only read with Stream health or Auto quality: a fixed quality never showed, or kept the one before it. */
    @Test public void theQualityIsReadWhileTheBarShows() throws Exception {
        String web = Sources.main("WebStream");
        assertTrue(web.contains("boolean numbers = health.shown() || barShows() || (!twitchVodPage && dropsDue());"));
        assertTrue("Twitch's own page too", Sources.method(web, "    private String twitchVodArgs(boolean pictureOnly) {").contains("(!pictureOnly && (health.shown() || barShows()) ? Embed.VIDEO_HEALTH : \"null\")"));
        ScreensTest.inOrder(Sources.method(web, "    private boolean barShows() {"), "liveBar != null ? liveBar : overlay;", "bar != null && bar.getVisibility() == View.VISIBLE || scrub != null && scrub.active();");
    }

    /** ▶ on History & storage before its rows were read did nothing; moving on to another section calls it off. */
    @Test public void aSectionStillReadingIsEnteredOnceItsRowsCome() throws Exception {
        String s = Sources.main("SettingsActivity");
        ScreensTest.inOrder(Sources.method(s, "    private void focusPane() {"), "if (v == null) {", "focusNav();", "entering = HISTORY.equals(section) && historyRows.shown == null;", "return;");
        ScreensTest.inOrder(Sources.method(s, "    private View navItem("), "section = id;", "entering = false;");
        ScreensTest.inOrder(s, "if (!historyRows.loaded(now)) return;", "if (entering && Ui.isInside(getCurrentFocus(), nav)) focusPane();", "entering = false;");
    }

    /** A pop-up is gone in 3.5 seconds; its picture waited up to 4 for the screen "still opening". */
    @Test public void aPopUpsPictureIsNeverPutOff() throws Exception {
        String images = Sources.main("ImageLoader");
        assertTrue(images.contains("if (!atOnce && now - openedAt < OPENING_MS && "));
        assertTrue(images.contains("if (now < movingUntil && !atOnce) {"));
        assertTrue(images.contains("if (wait <= 0 || atOnce) v.setImageBitmap(result);"));
        assertEquals("nor as wide as the TV", 2, Sources.count(Sources.main("Alerts"), ".setMaxWidth(Ui.dp(ctx, WORDS_DP));"));
    }

    /** "In progress" on a round picture sat 2.5 dp to the left: a margin at its end took the place of the one at its right. */
    @Test public void theBadgeOnARoundPictureIsCentred() throws Exception {
        String badge = Sources.method(Sources.main("Ui"), "    static <T extends View> T inProgress(T card, boolean on) {");
        assertFalse(badge.contains("setMarginEnd"));
        ScreensTest.inOrder(badge, "lp.setMargins(-first.getPaddingLeft(), -first.getPaddingTop(), -first.getPaddingRight(), 0);", "} else lp.setMargins(0, dp(c, 4), dp(c, 4), 0);");
    }

    /** Beside an icon already drawn, multi-view's ◀ ▶ stayed low: what was done was taken for all of it. */
    @Test public void trianglesBesideADrawnIconAreCentredToo() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("TriText"), "    static CharSequence centred(CharSequence s) {"), "for (int i = 0, n = s.length(); i < n; i++) {", "|| done(s, i)) continue;", "out.setSpan(", "return out == null ? s : out;");
        assertTrue(Sources.method(Sources.main("TriText"), "    private static boolean done(CharSequence s, int i) {").contains("getSpans(i, i + 1, Centre.class)"));
    }

    /** Back while moving through one of several streams closed the bar, and the stream went to the place anyway. */
    @Test public void backCallsOffAPlaceStillBeingChosen() throws Exception {
        String key = Sources.method(Sources.main("MultiView"), "    private boolean seekKey(KeyEvent e) {");
        ScreensTest.inOrder(key, "if (k == KeyEvent.KEYCODE_BACK && seekPane.s.choosing()) return seekPane.s.key(e);", "switch (k) {", "seekOkDown |= e.getRepeatCount() == 0;", "else if (seekOkDown) endSeek();");
        for (String player : new String[]{"NativeStream", "WebStream"})
            assertTrue(player, Sources.method(Sources.main(player), "    boolean choosing() {").contains("return pendingSeekMs >= 0 || scrub != null && scrub.active();"));
    }

    /** The highlight went to a heading or a hidden button, which can't have it, and so to the top of the screen. */
    @Test public void theHighlightComesBackToWhatCanHaveIt() throws Exception {
        assertEquals("itself", 1, FocusHold.nearest(new boolean[]{true, true, true}, 1));
        assertEquals("the next one", 2, FocusHold.nearest(new boolean[]{true, false, true}, 1));
        assertEquals("the one above, with none below", 0, FocusHold.nearest(new boolean[]{true, false, false}, 2));
        assertEquals("nearest first", 3, FocusHold.nearest(new boolean[]{true, false, false, true}, 2));
        assertEquals(-1, FocusHold.nearest(new boolean[]{false, false}, 0));
        assertEquals(-1, FocusHold.nearest(new boolean[0], 0));
        ScreensTest.inOrder(Sources.method(Sources.main("FocusHold"), "        View now(View content, ViewGroup not) {"), "hasFocusable();", "k = nearest(can, k);", "in.getChildAt(k);");
    }

    /** Going back through a live stream: the bar under the rewind bar kept counting, and an answer after the stream was closed still spoke up. */
    @Test public void goingBackHidesTheLiveBarAndEndsWithItsStream() throws Exception {
        String scrub = Sources.main("LiveScrub");
        ScreensTest.inOrder(Sources.method(scrub, "    private void start(Channel c) {"), "root.addView(bar, lp);", "barWasUp |= channelBar.getVisibility() == android.view.View.VISIBLE;", "channelBar.setVisibility(android.view.View.GONE);");
        assertEquals("Back, ▶ to the end, Menu, and no recording: it comes back", 4, Sources.count(scrub, " barAgain();"));
        ScreensTest.inOrder(Sources.method(scrub, "    private void commit() {"), "if (released || a.isFinishing()) return;", "if (!active()) barAgain();", "Ui.notice(");
        ScreensTest.inOrder(Sources.method(scrub, "    void release() {"), "released = true;", "cancel();");
        for (String player : new String[]{"NativeStream", "WebStream"}) assertTrue(player, Sources.main(player).contains("scrub.showBar = this::showOverlay;"));
    }

    /** A group opened after it was deleted elsewhere has nothing on screen yet when a key arrives; and its categories are sorted too. */
    @Test public void aGroupsPageWithoutItsGroupAndWithOnlyCategories() throws Exception {
        String group = Sources.main("GroupActivity");
        ScreensTest.inOrder(Sources.method(group, "    @Override public boolean dispatchKeyEvent(KeyEvent event) {"), "if (side == null) return super.dispatchKeyEvent(event);", "Sheet.key(this, event)", "side.secondaryKey(event)", "bar.hasFocus()");
        ScreensTest.inOrder(Sources.method(group, "    private void actions("), "int all = full.size() + Store.shownCats(group, store.categories()).size();", "canAdd, all,", "GroupBar.add(this, bar, store, g, all > 1,");
    }

    /** Groups: back at the first cards its title shows again, and a picture that didn't load is tried again. */
    @Test public void groupsShowsItsTitleAndMissingPicturesAgain() throws Exception {
        String groups = Sources.main("GroupsActivity");
        assertTrue(groups.contains("scroll.showsFrom(y -> grid.getChildCount() > 0 && y < grid.getTop() + grid.getChildAt(0).getBottom() ? 0 : y);"));
        ScreensTest.inOrder(Sources.method(groups, "    @Override protected void onRestart() {"), "fill();", "images.retryMissing();");
        ScreensTest.inOrder(Sources.method(groups, "    private void fill() {"), "images.forget(grid.getChildAt(i));", "FocusHold.swap(", "images.forget(grid);", "grid.removeAllViews();");
    }

    /** A quote cut in the middle of an emote's name, the emote still loading: its picture came for half a name. */
    @Test public void anEmoteCutInHalfStaysText() throws Exception {
        assertTrue(Sources.method(Sources.main("ChatReply"), "    static void fit(TextView line, int room) {").contains("if (o instanceof Emotes.Pending || o instanceof android.text.style.ReplacementSpan && b.getSpanStart(o) >= keep) b.removeSpan(o);"));
    }

    /** Words that go with channels and categories alike have no gender: "alguno" and "altri" went with channels only; and a service's chat is "de", whichever it is. */
    @Test public void wordsFitWhateverIsPutIn() throws Exception {
        java.util.Map<String, String[]> rows = new java.util.HashMap<>();
        for (String line : Sources.i18n().split("\n")) if (!line.startsWith("#")) rows.put(line.split("\t")[0], line.split("\t"));
        assertEquals("Añade en Ajustes ▶ %s", rows.get("Add some in Settings ▶ %s")[1]);
        assertEquals("Aggiungi altro da Impostazioni ▶ %s", rows.get("Add more in Settings ▶ %s")[5]);
        for (String[] c : rows.values()) {
            assertFalse(c[0], c[4].matches(".*\\bchat d[ao] %s.*"));
            assertFalse("one stripe, not a striped pattern: " + c[0], c[8].contains("줄무늬"));
        }
    }

    /** Seen checking the above: "Watching live" was as wide as the longer message before it, and a stream changing its quality said 0:00 for a moment. */
    @Test public void whatWasSeenOnTheWay() throws Exception {
        assertTrue(Sources.main("ProgressPill").contains("words.addView(text, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,"));
        assertTrue("playing", WebStream.pageTimeCounts(-1, -1, 4));
        assertFalse("no video in the page yet", WebStream.pageTimeCounts(-1, -1, 0));
        assertTrue(Sources.main("WebStream").contains("if (pageTimeCounts(pendingSeekMs, jumpTo, readyState)) {"));
    }

    /** Channels, categories and streams listed to pick from are names, also when they are words the app has: "Music" was put into the TV's language. */
    @Test public void namesToPickFromStayAsTheyAre() throws Exception {
        String multi = Sources.main("MultiView");
        for (String row : new String[]{"() -> onPickLive.accept(c), false).named().badge(", "() -> onPickVideo.accept(v), false).named().badge(", "categoryValue(counts), choose, true).named().iconFirst("})
            assertTrue(row, multi.contains(row));
        assertTrue(MultiView.categoryRow("KICK|Music", () -> { }).raw);
        assertTrue(Sources.method(multi, "    private static Sheet.Row channelRow(").contains("}, false).named()"));
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void savedChatStats(org.json.JSONObject e) {"), "new Sheet.Row(J.first(J.str(e, \"title\")", "}, true).named());");
    }
}

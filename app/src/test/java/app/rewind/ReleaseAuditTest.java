package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** What the audits of the whole app before 2026.12.23 found, each kept from coming back. */
public class ReleaseAuditTest {
    private static Channel channel(Service s, String id) {
        Channel c = new Channel();
        c.service = s;
        c.id = c.login = id;
        c.name = "Name of " + id;
        return c;
    }

    // ---- Following and importing

    /** One service that was slow to answer ended the whole check, which then said no channel was inactive. */
    @Test public void aSlowServiceDoesNotEndTheInactiveCheck() throws Exception {
        List<Channel> all = Arrays.asList(channel(Service.TWITCH, "1"), channel(Service.KICK, "quiet"));
        Inactive.Found found = Inactive.among(all, s -> (ids, answered) -> {
            if (s == Service.TWITCH) throw new SocketTimeoutException("timeout");
            return new Inactive.Answer(new HashSet<>(ids), Collections.emptySet());
        }, new Inactive.Tally((done, total) -> { }, () -> 0));
        assertEquals("Kick's answer counts", Collections.singletonList(all.get(1)), found.quiet);
        assertEquals("Twitch's channel can't be told", Collections.singletonList(all.get(0)), found.unknown);

        Inactive.Answer quiet = new Inactive.Answer(Collections.singleton("a"), Collections.emptySet());
        Inactive.Answer left = Inactive.notPosting(quiet, ids -> {
            throw new SocketTimeoutException("timeout");
        }, 5L);
        assertTrue(left.quiet.isEmpty());
        assertEquals(Collections.singleton("a"), left.unknown);

        List<Integer> gone = new ArrayList<>();
        OdyseeProvider.paged(Arrays.asList("a", "b"), gone::add, some -> {
            throw new SocketTimeoutException("timeout");
        });
        assertEquals("gone through all the same", Collections.singletonList(2), gone);
        assertFalse(Thread.currentThread().isInterrupted());
    }

    /** Of a longer pasted list only the first 500 names are looked up, and nothing said so. */
    @Test public void aListCutShortSaysSo() throws Exception {
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < 500; i++) names.append("name").append(i).append(",");
        assertEquals("exactly as many, and a comma after them", "", Importer.tooMany(names.toString()));
        assertEquals("Only the first 500 names were read.", Importer.tooMany(names + "one more"));
        assertEquals("", Importer.tooMany("one, two"));
        Outcome all = Outcome.done("Imported 500. Not found: many").summed("Imported 500.", Collections.singletonList(new Outcome.Part("Imported", null, 500, Collections.emptyList())));
        Outcome said = all.noting("Only the first 500 names were read.");
        assertEquals("first, where a short pop-up still shows it", "Only the first 500 names were read. Imported 500.", said.brief);
        assertEquals("the page keeps its rows", 1, said.parts.size());
        assertSame(all, all.noting(""));
        assertTrue(Sources.main("Categories").contains(".noting("));
    }

    // ---- Player

    /** "Mute all streams" stayed on when one stream was left, which has no way to unmute. */
    @Test public void oneStreamLeftIsNotMuted() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("MultiView"), "    private void settle() {"),
                "if (panes.size() <= 1) allMuted = false;", "applySound();");
    }

    /** Any raid ended every stream on screen whose streamer had raided in the last half hour. */
    @Test public void aRaidIsItsOwnStreamersOnly() throws Exception {
        Channel c = channel(Service.TWITCH, "4242");
        c.login = "nightsky";
        assertTrue(Raids.is(c, Service.TWITCH, "NightSky", "1"));
        assertTrue("by its id", Raids.is(c, Service.TWITCH, "other", "4242"));
        assertFalse(Raids.is(c, Service.TWITCH, "chess", "77"));
        assertFalse("the same name elsewhere", Raids.is(c, Service.KICK, "nightsky"));
        assertFalse(Raids.is(c, Service.TWITCH, null, " "));
        assertTrue(Sources.method(Sources.main("Raids"), "    static synchronized void note(").contains("StreamView.raidSeen(s, from)"));
    }

    /** A newer copy of a recording kept the jump the old one hadn't finished: the bar and the next jump went by it. */
    @Test public void aNewCopyDropsAnUnfinishedJump() throws Exception {
        String web = Sources.main("WebStream");
        ScreensTest.inOrder(Sources.method(web, "    private void reloadAt(long ms) {"), "jumpLanded();", "load(ms);");
        ScreensTest.inOrder(Sources.method(web, "    private void openVodPage() {"), "startMs = resumeSpot();", "jumpLanded();", "load(startMs);");
    }

    /** With two streams on, Rumble's channel page always gave its first, whichever tile was opened. */
    @Test public void rumbleOpensTheStreamThatWasPicked() throws Exception {
        JSONArray streams = new JSONArray()
                .put(new JSONObject().put("live", false).put("permalink_id", "v1old"))
                .put(new JSONObject().put("live", true).put("permalink_id", "v2first"))
                .put(new JSONObject().put("live", true).put("permalink_id", "v3second"));
        assertEquals("v3second", RumbleProvider.liveOne(streams, "v3second-stars-tonight.html").getString("permalink_id"));
        assertEquals("over since: the first that is on", "v2first", RumbleProvider.liveOne(streams, "v1old").getString("permalink_id"));
        assertEquals("v2first", RumbleProvider.liveOne(streams, "").getString("permalink_id"));
        assertNull(RumbleProvider.liveOne(new JSONArray(), "v2first"));
        assertEquals("both ways a stream is opened", 2, Sources.count(Sources.method(Sources.main("Replays"), "    static Channel channelForStart(Channel c)"), "p.playbackChannel(c)"));
        assertTrue("and the same one after an error", Sources.method(Sources.main("NativeStream"), "    private void loadLive(int load, int attempt) {").contains(".playbackChannel(c0);"));
        Video v = new Video();
        v.service = Service.RUMBLE;
        v.id = "v3second";
        assertEquals("or on going live from its recording", "v3second", StreamView.liveOf(v).liveVideoId);
        v.service = Service.TWITCH;
        assertEquals("a Twitch recording has an id of its own", "", StreamView.liveOf(v).liveVideoId);
    }

    // ---- Chat

    /** Kick's feed waited for the chat list for as long as that didn't answer: no line showed. */
    @Test public void kicksFeedDoesNotWaitForeverForTheList() throws Exception {
        LiveChat.KickFeed f = new LiveChat.KickFeed();
        assertFalse("no feed: nothing waits", f.overdue(1_000_000));
        assertTrue(f.readNow(1000, 0, 1000, 7));
        assertTrue(f.holds(7));
        assertFalse(f.overdue(1000 + LiveChat.KickFeed.SETTLE_MS - 1));
        assertTrue(f.overdue(1000 + LiveChat.KickFeed.SETTLE_MS));
        assertTrue(f.without(500));
        assertFalse("its lines show as they come", f.holds(7));
        assertFalse(f.overdue(1_000_000));
        assertTrue("a new connection waits again", f.holds(8));
        String run = Sources.method(Sources.main("LiveChat"), "    private void runKick(Channel c0, int myGen, KickFeed kickFeed) {");
        ScreensTest.inOrder(run, "boolean alone = list == null && !first && kickFeed.overdue(now);", "if (list != null || joins || alone) try {",
                "synchronized (kickEarly) {", "list == null ? kickFeed.without(oldest(kickEarly)) : kickFeed.covers(", "kickEarly.clear();");
    }

    /** Once Kick's list answered again, lines from before those already shown came after them, all at once. */
    @Test public void kicksListAnsweringLateBringsNoOldLines() throws Exception {
        LiveChat.KickFeed f = new LiveChat.KickFeed();
        f.readNow(1000, 0, 1000, 7);
        f.without(50_000);
        assertTrue("said before the first line shown", f.tooLate(49_999));
        assertFalse("one the feed missed since", f.tooLate(50_000));
        assertTrue(f.answersLate());
        assertFalse("only the first answer is late", f.answersLate());
        LiveChat.KickFeed quiet = new LiveChat.KickFeed();
        quiet.readNow(1000, 0, 1000, 7);
        quiet.without(Long.MIN_VALUE);
        assertFalse("nothing shown yet: nothing is out of order", quiet.tooLate(1));
        quiet.pushed(60_000);
        quiet.pushed(61_000);
        assertTrue(quiet.tooLate(59_999));
        assertFalse(quiet.tooLate(60_500));
        LiveChat.KickFeed twice = new LiveChat.KickFeed();
        twice.readNow(1000, 0, 1000, 7);
        twice.without(50_000);
        twice.readNow(20_000, 1000, 1000, 8); // connected anew, the list still silent, and nobody said a thing
        twice.without(Long.MIN_VALUE);
        assertTrue("lines from 50 s on show already", twice.tooLate(49_999));
        assertFalse(twice.tooLate(55_000));
        twice.pushed(70_000);
        assertTrue("and now from 70 s on again", twice.tooLate(69_999));
        LiveChat.KickFeed none = new LiveChat.KickFeed();
        none.without(Long.MIN_VALUE);
        assertFalse("joined with no feed: the list's lines are all there is", none.answersLate());
        String run = Sources.method(Sources.main("LiveChat"), "    private void runKick(Channel c0, int myGen, KickFeed kickFeed) {");
        ScreensTest.inOrder(run, "boolean late = list != null && kickFeed.answersLate();", "firstTime(id, myGen)", "late && kickFeed.tooLate(x.at)) continue;",
                "&& !late) kickFeed.read(unseen);");
    }

    /** Everything said while the list's lines were still being spread out showed at one moment. */
    @Test public void kicksLinesDoNotPileUp() throws Exception {
        assertEquals("nothing due: now", 5000, LiveChat.kickStep(5000, 4000, 4900));
        assertEquals(8150, LiveChat.kickStep(5000, 8000, 4000));
        long due = 7000, came = 0;
        int together = 0;
        long lag = Long.MAX_VALUE;
        for (long now = 300; now <= 15_000; now += 300) { // three lines a second, the first with 6.7 s still due
            long at = LiveChat.kickStep(now, due, came);
            assertTrue("in order", at >= due || at == now);
            if (at == due) together++;
            assertTrue("the wait only gets shorter", at - now <= lag);
            lag = at - now;
            due = at;
            came = now;
        }
        assertEquals("never two at one moment", 0, together);
        assertEquals("caught up", 0, lag);
        // Forty lines a second: still no growing wait.
        due = 3000;
        came = 0;
        for (long now = 25; now <= 8000; now += 25) {
            due = LiveChat.kickStep(now, due, came);
            came = now;
        }
        assertEquals(8000, due);
        String run = Sources.method(Sources.main("LiveChat"), "    private void runKick(Channel c0, int myGen, KickFeed kickFeed) {");
        ScreensTest.inOrder(run, "kickFeed.covers(", "boolean handsOver = !fed && !first && kickFeed.trusted();",
                "base = handsOver ? Math.max(now, kickDue)", "handsOver ? kickSpacing(base, base, 0, fresh)");
    }

    /** One line a moderator took away, and Vaughn's last lines all showed again after a reconnect. */
    @Test public void vaughnsLinesDoNotShowTwiceAfterAPurge() {
        List<String> shown = Arrays.asList("a\n1", "b\n2", "c\nbad", "d\n4");
        assertEquals(3, LiveChat.newFrom(shown, Arrays.asList("a\n1", "b\n2", "d\n4", "e\n5")));
        assertEquals("the last one taken away", 2, LiveChat.newFrom(Arrays.asList("a\n1", "b\n2", "c\nbad"), Arrays.asList("a\n1", "b\n2", "e\n5")));
        assertEquals("one common word isn't the place", 0, LiveChat.newFrom(Arrays.asList("x\n1", "y\n2", "z\nlol"), Arrays.asList("p\n1", "z\nlol", "q\n3")));
    }

    /** With the network gone, loading emotes ahead tried every one of thousands and remembered each for good. */
    @Test public void loadingEmotesAheadStopsWhenNoneCome() throws Exception {
        String emotes = Sources.main("Emotes");
        assertTrue("a bounded list", emotes.contains("Recent<Boolean> badPictures = new Recent<>("));
        ScreensTest.inOrder(Sources.method(emotes, "    private static void loadAhead("), "if (failed.getOrDefault(site, 0) >= AHEAD_FAILURES) {", "skipped.set(true);", "continue;", "long n = save(u);",
                "if (n > 0) failed.remove(site);", "else if (n < 0) failed.merge(site, 1, Integer::sum);", "listsAnswered && !skipped.get()");
        assertTrue("a picture that's gone says nothing about its site", emotes.contains("return gone.code == 404 || gone.code == 410 ? 0 : -1;"));
        assertEquals("a site that is down doesn't hold up the others", "cdn.example", Emotes.site("https://cdn.example/emote/1/2x.webp"));
    }

    // ---- Website, syncing, sign-in, updates

    /** After Decline the other device could put the question back over the stream at once. */
    @Test public void decliningATransferHoldsForAWhile() throws Exception {
        TvSync.Answer a = new TvSync.Answer(Outcome.failed("nobody"));
        assertTrue("this no counts", a.end(Outcome.failed("no")));
        assertFalse("the sheet closing after it doesn't", a.end(Outcome.failed("closed")));
        TvSync.Answer yes = new TvSync.Answer(Outcome.failed("nobody"));
        assertTrue(yes.accept());
        assertFalse("nor after a yes", yes.end(Outcome.failed("closed")));
        String sync = Sources.main("TvSync");
        ScreensTest.inOrder(Sources.method(sync, "    private static Outcome ask("), "DECLINED.get(ip,", "return Outcome.failed(", "OFFERING.compareAndSet(false, true)");
        assertTrue(Sources.method(sync, "    private static Outcome asked(").contains("deviceName())))) DECLINED.put(ip, true,"));
    }

    /** A good backup this TV had no room for was called no backup at all. */
    @Test public void aBackupThatCannotBeSavedIsNotCalledABadFile() throws Exception {
        String page = Sources.main("PhoneLink");
        String restore = page.substring(page.indexOf("case \"/restore\":"), page.indexOf("case \"/sync-offer\":"));
        ScreensTest.inOrder(restore, "} catch (Backup.NotSaved full) {", "reply = full.getMessage();", "status = \"500", "} catch (Exception e) {", "isn't a Sidestream backup.");
        assertEquals("both ways it fails", 2, Sources.count(Sources.main("Backup"), "throw new NotSaved("));
        assertTrue("the page keeps the chosen file", Sources.page().contains("return r.ok?t:''"));
    }

    /** Behind another screen Twitch's sign-in page went on, and its cookies were looked at every 1.5 s. */
    @Test public void theTwitchSignInRestsBehindAnotherScreen() throws Exception {
        String login = Sources.main("TwitchPlayerLogin");
        ScreensTest.inOrder(Sources.method(login, "    protected void onStop() {"), "shown = false;", "main.removeCallbacks(check);", "web.onPause();");
        ScreensTest.inOrder(Sources.method(login, "    protected void onStart() {"), "shown = true;", "web.onResume();", "main.postDelayed(check, 2000);");
        assertTrue("a page that finishes loading behind it doesn't start it again", login.contains("if (isFinishing() || done || !shown) return;"));
    }

    /** An update found after its screen had closed wasn't offered or mentioned. */
    @Test public void aFoundUpdateIsAlwaysSaid() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("Updater"), "    static void checkAndOffer(Activity a) {"),
                "Activity on = a.isFinishing() || a.isDestroyed() ? App.current() : a;", "offer(on, r, BG);", "else Ui.notice(Provider.app, installed());");
    }

    /** Reasons that end up in a message were English in every language. */
    @Test public void reasonsShownToPeopleAreTranslated() throws Exception {
        for (String f : new String[]{"Links", "OAuth", "Updater"})
            for (String line : Sources.main(f).split("\n"))
                assertFalse(f + ": " + line.trim(), line.matches(".*new (IO)?Exception\\(\"[A-Za-z].*") && !line.contains("\"Account changed\""));
    }

    // ---- Screens

    /** Each reading of a list makes its streams anew: tiles saying the same were all drawn again. */
    @Test public void aStreamReadAgainKeepsItsTile() throws Exception {
        Video v = new Video();
        v.id = "v1";
        v.title = "Night sky";
        List<Object> one = new ArrayList<>(), again = new ArrayList<>(), renamed = new ArrayList<>();
        MainActivity.drawnFrom(one, v, null, "2 h");
        MainActivity.drawnFrom(again, v.copy(), null, "2 h");
        Video w = v.copy();
        w.title = "Morning sky";
        MainActivity.drawnFrom(renamed, w, null, "2 h");
        RowKeys<String> drawn = new RowKeys<>();
        assertSame(RowKeys.ALL, drawn.changed("row", Collections.emptyList(), Collections.singletonList(one)));
        assertTrue(drawn.changed("row", Collections.emptyList(), Collections.singletonList(again)).isEmpty());
        assertEquals("only the one that says something else", Collections.singletonList(0), drawn.changed("row", Collections.emptyList(), Collections.singletonList(renamed)));
        // A tile that stays acts on the newest.
        assertEquals(2, Sources.count(Sources.main("MainActivity"), "saved ? v.copy() : latest(v), store"));
        String page = Sources.main("ChannelActivity"), tile = Sources.method(page, "    private LinearLayout tile(Video v, Store.Progress p) {");
        assertEquals(2, Sources.count(tile, "latest(v), store"));
        ScreensTest.inOrder(Sources.method(page, "    private void fillGrid()"), "drawn.changed(grid,", "FocusHold.swap(grid, i,", "return;", "grid.removeAllViews();");
    }

    /** With nobody followed, Home built its one tile again on every look, and the highlight left it for a moment. */
    @Test public void theEmptyListsTileStays() throws Exception {
        String fill = Sources.method(Sources.main("MainActivity"), "    private void fillFollowing(boolean liveOnly)");
        ScreensTest.inOrder(fill, "if (!list.isEmpty() && !showFollowing) {", "followRow.removeAllViews();", "if (list.isEmpty()) {",
                "drawTiles(followRow, Collections.emptyList(), Collections.singletonList(new Tile(Collections.singletonList(\"hint\")");
        assertFalse("the same words aren't set again", Sources.main("MainActivity").contains("liveStatus.setText("));
    }

    /** A Categories row hidden in Settings kept its tiles, and their counts were still asked for. */
    @Test public void aHiddenCategoriesRowIsEmptied() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("MainActivity"), "    private void fillCategories()"),
                "store.homeRowShown(\"categories\") ? Categories.pictured(", ": Collections.emptyList();", "catTiles.show(own,");
    }

    /** With the main menu open, a new order put the list of a group back at its first row. */
    @Test public void aGroupsListKeepsItsRowBehindTheMenu() throws Exception {
        String select = Sources.method(Sources.main("GroupsActivity"), "    private void select(String name, boolean focusBar)");
        ScreensTest.inOrder(select, "group.name +", "serviceFilter.name()", "group.sort;", "boolean sameList = listNow.equalsIgnoreCase(listed);",
                "Channel highlighted = sameList &&", "if (!sameList) list.setSelection(0);", "page.selectInPlace(moved, 0);");
        assertFalse(select.contains("inList"));
    }

    /** A keyboard's Enter and Space opened a tile's menu, but chose nothing in it. */
    @Test public void aMenuTakesTheSameKeysAsATile() throws Exception {
        assertTrue(Press.OnTile.isOk(android.view.KeyEvent.KEYCODE_NUMPAD_ENTER));
        String key = Sources.method(Sources.main("Sheet"), "    static boolean key(Activity a, KeyEvent e) {");
        assertTrue(key.contains("int k = Press.OnTile.isOk(e.getKeyCode()) ? KeyEvent.KEYCODE_DPAD_CENTER : e.getKeyCode();"));
        assertTrue("what's typed in a menu's search box stays as it is", key.contains("superDispatchKeyEvent(e);"));
    }
}

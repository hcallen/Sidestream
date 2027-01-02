package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** Groups laid out like WorldTV's: a numbered list, its hints, and Hold OK → Move up or down in a Custom group. */
public class GroupMoveTest {
    private static Channel channel(Service s, String id) {
        Channel c = new Channel();
        c.service = s;
        c.id = id;
        c.name = id;
        return c;
    }

    @Test public void stepsStayInsideTheList() {
        assertEquals(1, GroupActivity.stepTo(0, 1, 3));
        assertEquals(0, GroupActivity.stepTo(0, -1, 3));
        assertEquals(2, GroupActivity.stepTo(2, 1, 3));
        assertEquals(1, GroupActivity.stepTo(2, -1, 3));
    }

    @Test public void movedChannelTakesTheSlotItLandsOnAndFilteredChannelsKeepTheirs() {
        Store store = FakePrefs.store(new FakePrefs.App());
        Channel a = channel(Service.KICK, "a"), b = channel(Service.YOUTUBE, "b"),
                c = channel(Service.KICK, "c"), d = channel(Service.YOUTUBE, "d");
        store.addGroup("Mix");
        for (Channel x : Arrays.asList(a, b, c, d)) store.setInGroup("Mix", x, true);
        assertTrue(store.setGroupSort("Mix", GroupSort.OWN));
        // Kick only: a, c. Move a down one.
        List<Channel> before = Arrays.asList(a, c), now = Arrays.asList(c, a);
        Channel target = GroupActivity.moveTarget(before, now, a);
        assertSame(c, target);
        assertTrue(store.moveGroupMember("Mix", a, target));
        assertEquals(Arrays.asList("youtube:b", "kick:c", "kick:a", "youtube:d"), keys(store));
        // Everything shown: d up two places, to where b was.
        List<Channel> all = new ArrayList<>(Arrays.asList(b, c, a, d));
        List<Channel> moved = Arrays.asList(b, d, c, a);
        assertSame(c, GroupActivity.moveTarget(all, moved, d));
        assertTrue(store.moveGroupMember("Mix", d, c));
        assertEquals(Arrays.asList("youtube:b", "youtube:d", "kick:c", "kick:a"), keys(store));
        // Put back where it started: nothing to save.
        assertNull(GroupActivity.moveTarget(all, all, d));
    }

    private static List<String> keys(Store store) {
        return store.groups().get(0).keys;
    }

    @Test public void hintsSayHowToMoveOnlyInCustomGroups() {
        List<String> custom = GroupActivity.hintLines(false, true, true);
        assertTrue(custom.contains("Hold OK  move it, or change its groups"));
        assertFalse(custom.contains("Hold OK  options"));
        List<String> other = GroupActivity.hintLines(false, false, true);
        assertTrue(other.contains("Hold OK  options"));
        for (String line : other) assertFalse(line, line.contains("move"));
        assertEquals(Arrays.asList("▲ ▼  move it", "OK  leave it here", "BACK  put it back"),
                GroupActivity.hintLines(true, true, true));
        List<String> none = GroupActivity.hintLines(false, false, false);
        assertEquals("nobody to hold OK on", Arrays.asList(), none);
    }

    @Test public void rowSaysLiveStateOrLastStream() {
        Channel live = channel(Service.KICK, "l");
        live.live = true;
        live.viewers = 1500;
        live.liveCategory = "Chess";
        assertEquals("LIVE · Chess · 1.5K watching", GroupActivity.rowLine(null, live, null, 5L));
        Channel off = channel(Service.KICK, "o");
        assertEquals("Offline", GroupActivity.rowLine(null, off, null, null));
        Video v = new Video();
        v.title = "Endgame study";
        assertEquals("a stream with no day known", "Offline · Endgame study", GroupActivity.rowLine(null, off, v, null));
    }

    private static long daysAgo(int days) {
        java.util.Calendar noon = java.util.Calendar.getInstance();
        noon.set(java.util.Calendar.HOUR_OF_DAY, 12);
        noon.add(java.util.Calendar.DAY_OF_YEAR, -days);
        return noon.getTimeInMillis();
    }

    /** "I'd like to see when their last stream was in their description line too" (owner, 2027-01-01). */
    @Test public void aRowSaysWhenTheLastStreamWas() {
        Channel off = channel(Service.KICK, "o");
        Video v = new Video();
        v.title = "Endgame study";
        v.startedAt = daysAgo(3);
        assertEquals("Offline · Last live: 3 days ago · Endgame study", GroupActivity.rowLine(null, off, v, null));
        assertEquals("no past streams to see: what the Following list knows", "Offline · Last live: 2 days ago", GroupActivity.rowLine(null, off, null, daysAgo(2)));
        assertEquals("the service knows an older one only", "Offline · Last live: 3 days ago · Endgame study", GroupActivity.rowLine(null, off, v, daysAgo(5)));
        assertEquals("seen live hours into that stream", "Endgame study", GroupActivity.lastTitle(v, v.startedAt + 6 * 3_600_000L));
        v.startedAt = daysAgo(6);
        assertEquals("live since: that title was another stream's", "Offline · Last live: 2 days ago", GroupActivity.rowLine(null, off, v, daysAgo(2)));
        assertEquals("Offline · Never streamed live", GroupActivity.rowLine(null, off, null, 0L));
    }

    /** The page reads what is known with the group, and asks for what isn't (at most daily, without a pill); the rows on screen are told. */
    @Test public void aGroupAsksWhenItsChannelsLastStreamed() throws Exception {
        String page = Sources.main("GroupActivity");
        assertTrue(Sources.method(page, "    private void reload() {").contains("lastLive = LastLive.known(store);"));
        ScreensTest.inOrder(Sources.method(page, "    @Override protected void onCreate(Bundle state) {"), "LastLive.ask(store, false, () -> {",
                "if (isFinishing() || isDestroyed()) return;", "lastLive = LastLive.known(store);", "rebindShown();", "showInfoAt(");
        assertTrue(page.contains("rowLine(GroupActivity.this, c, GroupSort.latest(c, MainActivity.groupVideos), lastLive.get(LiveState.key(c)))"));
    }

    /** Under the picture: when the last stream was, with "Last live:" in front as the Following list has it (owner, 2026-12-26). */
    @Test public void thePaneSaysLastLiveAsTheFollowingListDoes() throws Exception {
        Channel off = channel(Service.KICK, "o");
        assertEquals("no stream known: just offline", "Offline", GroupActivity.infoLine(null, off, null, null));
        Video v = new Video();
        v.title = "Endgame study";
        assertEquals("a stream with no day known", "Offline", GroupActivity.infoLine(null, off, v, null));
        java.util.Calendar noon = java.util.Calendar.getInstance();
        noon.set(java.util.Calendar.HOUR_OF_DAY, 12);
        noon.add(java.util.Calendar.DAY_OF_YEAR, -3);
        v.startedAt = noon.getTimeInMillis();
        assertEquals("Offline · Last live: 3 days ago", GroupActivity.infoLine(null, off, v, null));
        assertEquals("the Following list's own words", "Offline · " + LastLive.line(null, v.startedAt), GroupActivity.infoLine(null, off, v, null));
        Channel live = channel(Service.KICK, "l");
        live.live = true;
        live.viewers = 1500;
        live.liveCategory = "Chess";
        assertEquals("live: no last time", "LIVE · Chess · 1.5K watching", GroupActivity.infoLine(null, live, v, null));
        assertTrue("the pane shows that line", Sources.method(Sources.main("GroupActivity"), "    private void showInfo(Channel c) {").contains("page.info(c, GroupFace.picture(c, MainActivity.groupVideos), infoLine(this, c, last, known), color(c),"));
    }

    @Test public void movingKeysComeBeforeTheMenuAndRefreshesLeaveTheOrderAlone() throws Exception {
        String src = Sources.main("GroupActivity");
        String keys = Sources.method(src, "public boolean dispatchKeyEvent(");
        int move = keys.indexOf("moving != null && moveKey(event)");
        assertTrue(move > 0 && move < keys.indexOf("side.secondaryKey(event)"));
        assertTrue(src.contains("if (moving != null) refreshSkipped = true;\n        else {\n            int rows = updateChannels(channels, filterService(rowsNow, serviceFilter));"));
        String moveKey = Sources.method(src, "private boolean moveKey(");
        assertTrue("OK places on its own release", moveKey.contains("if (ok.released(e)) finishMove(true);"));
        assertTrue("BACK puts it back", moveKey.contains("if (back.released(e)) finishMove(false);"));
        String sheet0 = Sources.main("Sheet");
        assertFalse("one shared press guard", sheet0.contains("armed"));
        assertTrue(sheet0.contains("if (s.ok.released(e)) s.choose(s.focus);"));
        String finish = Sources.method(src, "private void finishMove(");
        assertTrue("reads the group again after a save, a refused save, or a refresh held back while moving",
                finish.contains("if (reread) select(false);"));
        assertTrue(finish.contains("boolean reread = refreshSkipped;"));
        assertTrue(finish.indexOf("reread = true;") > finish.indexOf("store.moveGroupMember(group.name, c, target);"));
        assertFalse("not just when the save worked", finish.contains("if (saved)"));
        assertTrue("a refresh while moving is remembered, not lost", src.contains("if (moving != null) refreshSkipped = true;"));
        for (String m : new String[]{"private void step(", "private void finishMove(", "private void startMove("})
            assertFalse(m + " keeps the row's place on screen", Sources.method(src, m).contains("list.setSelection(to)")
                    || Sources.method(src, m).contains("list.setSelection(channels.indexOf"));
        assertTrue(Sources.method(src, "private void step(").contains("selectInPlace(to, direction);"));
        String sheet = Sources.method(Sources.main("Ui"), "static void channelSheet(Activity a, Store store, Channel c, Runnable changed, Sheet.Row first, Sheet.Row[] extra, boolean groups)");
        assertTrue("Move is the first choice", sheet.indexOf("rows.add(first)") < sheet.indexOf("Open channel"));
    }

    @Test public void initialIsTheWholeFirstCharacterUpperCase() {
        assertEquals("M", Ui.initialOf("misterWiggles"));
        assertEquals("É", Ui.initialOf("  émile"));
        assertEquals("🎵", Ui.initialOf("🎵 beats"));
        assertEquals("?", Ui.initialOf("   "));
        assertEquals("?", Ui.initialOf(null));
    }

    @Test public void channelWithoutAPictureShowsItsInitialAndLiveLinesAreRed() throws Exception {
        String src = Sources.main("ChannelPage");
        String build = Sources.method(src, "ChannelPage(Activity a, String title");
        int initial = build.indexOf("frame.addView(infoInitial");
        assertTrue("the initial sits behind the picture", initial > 0 && initial < build.indexOf("frame.addView(infoPicture"));
        String show = Sources.method(src, "void info(Channel c");
        assertTrue(show.contains("Ui.setText(infoInitial, Ui.initialOf(c.name));"));
        assertTrue(show.contains("color(infoLine, color);"));
        assertTrue(Sources.method(src, "void bind(Channel c, String leadText").contains("color(meta, color);"));
    }

    @Test public void aMovedRowStaysWhereItIsOnScreenInsideTheList() {
        // Rows 100 px apart, the list's rows between 0 and 800 from the top.
        assertEquals(400, ChannelPage.rowTop(300, 1, 100, 0, 800));
        assertEquals(200, ChannelPage.rowTop(300, -1, 100, 0, 800));
        assertEquals(300, ChannelPage.rowTop(300, 0, 100, 0, 800));
        assertEquals("not past the bottom", 800, ChannelPage.rowTop(750, 1, 100, 0, 800));
        assertEquals("not above the top", 0, ChannelPage.rowTop(50, -1, 100, 0, 800));
        assertEquals("a list shorter than a row", 20, ChannelPage.rowTop(20, 1, 100, 20, 10));
    }
}

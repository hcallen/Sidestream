package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

/** Every player's options menu lists the stream's own rows most used first, in one order kept in StreamView. */
public class MenuOrderTest {
    private static List<String> titles(List<Sheet.Row> rows) {
        List<String> out = new ArrayList<>();
        for (Sheet.Row r : rows) out.add(r.title);
        return out;
    }

    /** A past stream's rows, added in the players' old order, come out most used first, Mark as watched and close right below Start from the beginning. */
    @Test
    public void pastStreamRowsMostUsedFirst() {
        List<Sheet.Row> rows = new ArrayList<>();
        for (String t : new String[]{"⏩  Speed", "🎚  Quality", "🔤  Closed captions", "🎧  Audio only", "🔴  Jump to live",
                "🏃  Catch up to live", "⏮  Start from the beginning", "🎬  Clips", "🔥  Hype moments", "📑  Bookmarks (2)", "💬  Chat",
                "👤  SomeChannel", "📱  Open on your phone", "📊  Stream health", "🌙  Sleep timer", "✓  Mark as watched and close", "★  Unfollow"})
            rows.add(new Sheet.Row(t, null, null, false));
        StreamView.mostUsedFirst(rows);
        assertEquals(Arrays.asList("🔴  Jump to live", "💬  Chat", "🎚  Quality", "⏩  Speed", "🏃  Catch up to live",
                "⏮  Start from the beginning", "✓  Mark as watched and close", "📑  Bookmarks (2)", "🎬  Clips", "🔥  Hype moments",
                "★  Unfollow", "👤  SomeChannel", "🎧  Audio only", "🔤  Closed captions", "🌙  Sleep timer", "📱  Open on your phone", "📊  Stream health"), titles(rows));
    }

    /**
     * Neither menu, live or past, has a Groups or Past streams row: one shared channel row opens the channel's page,
     * where both are kept (owner, 2026-12-23).
     */
    @Test
    public void bothMenusLeaveGroupsAndPastStreamsToTheChannelPage() throws Exception {
        String view = DriftTest.src("StreamView.java");
        assertFalse(view.contains("addGroupsRow"));
        String live = Sources.method(view, "    final void liveOptions() {");
        assertFalse(live.contains("Groups") || live.contains("Past streams"));
        assertTrue(live.contains("rows.add(Ui.channelRow(a, channel.name, this::channel));"));
        for (String player : new String[]{"NativeStream.java", "WebStream.java"}) {
            String menu = Sources.method(DriftTest.src(player), "    void showOptions() {");
            assertFalse(player, menu.contains("Groups") || menu.contains("Past streams"));
            assertTrue(player, menu.contains("rows.add(Ui.channelRow(a, video.channelName, () -> Ui.channelOf(video)));"));
        }
        String page = DriftTest.src("ChannelActivity.java");
        assertTrue(page.contains("Ui.groupSheet(") && page.contains("\"Past streams\""));
    }

    /** "Watch from the start" needs no note under it, in a live stream's options as on a tile (owner, 2026-12-23). */
    @Test
    public void watchFromTheStartHasNoNote() throws Exception {
        String live = Sources.method(DriftTest.src("StreamView.java"), "    final void liveOptions() {");
        assertTrue(live.contains("new Sheet.Row(\"⏮  Watch from the start\", null, this::watchFromStart, false)"));
        assertTrue(DriftTest.src("Ui.java").contains("\"⏮  Watch from the start\" : \"⏮  Start from the beginning\", null, "));
        assertFalse(Sources.asset("i18n.tsv").contains("The stream so far"));
    }

    /**
     * Returning to where a live stream is now says so in one message, the same from every player and from the seek
     * bar, worded as what's on ("Watching live"; owner, 2026-12-24: without "again"), not as a label that reads like a button ("Back to live").
     */
    @Test
    public void theReturnToLiveMessageIsSharedAndReadsAsAStatement() throws Exception {
        assertTrue(Sources.method(DriftTest.src("Ui.java"), "    static void liveAgain(Context c) {").contains("notice(c, I18n.t(\"Watching live\"));"));
        assertEquals(2, Sources.count(DriftTest.src("LiveScrub.java"), "Ui.liveAgain(a);"));
        for (String player : new String[]{"NativeStream.java", "WebStream.java"})
            assertTrue(player, Sources.method(DriftTest.src(player), "    void playAtLive() {").contains("Ui.liveAgain(a);"));
        for (String f : new String[]{"Ui.java", "LiveScrub.java", "NativeStream.java", "WebStream.java", "StreamView.java"})
            assertFalse(f, DriftTest.src(f).contains("I18n.t(\"Back to live\")"));
        String rows = "\n" + Sources.asset("i18n.tsv");
        assertFalse(rows.contains("\nBack to live\t"));
        assertFalse(rows.contains("\nWatching live again\t"));
        assertTrue(rows.contains("\nWatching live\tViendo el directo\t"));
    }

    /**
     * Follow or Unfollow is in both menus, live and past, from one shared row added where every menu is put together,
     * right above the channel row (owner, 2026-12-23).
     */
    @Test
    public void followOrUnfollowIsInBothMenusAboveTheChannel() throws Exception {
        String view = DriftTest.src("StreamView.java");
        assertTrue(Sources.method(view, "    void menuRows(").contains("mine.add(followRow());"));
        // One row for every menu in the app (the players' and a tile's), built in one place.
        String ui = DriftTest.src("Ui.java");
        assertEquals("one row, built once", 1, Sources.count(ui, "\"★  Unfollow\" : \"☆  Follow\""));
        ScreensTest.inOrder(Sources.method(ui, "    static Sheet.Row followRow("), "store.isFollowed(shown) ? \"★  Unfollow\" : \"☆  Follow\"", "Channel ch = c.get();",
                "if (store.isFollowed(ch)) store.unfollow(ch);", "else store.follow(ch);", "then.accept(ch);", "}, keepOpen);");
        // In a player it stays open and turns into the other; a live stream's bar shows the change too.
        ScreensTest.inOrder(Sources.method(view, "    private Sheet.Row followRow() {"), "Ui.followRow(store, () -> live || video() == null ? channel() : Ui.channelOf(video()), c -> {",
                "if (live) liveBar.show(c);", "}, true);");
        for (String f : new String[]{"StreamView.java", "NativeStream.java", "WebStream.java"}) assertFalse(f, DriftTest.src(f).contains("Follow\""));
        for (String title : new String[]{"☆  Follow", "★  Unfollow"}) {
            List<Sheet.Row> rows = new ArrayList<>();
            for (String t : Arrays.asList("🎧  Audio only", "👤  SomeChannel", title, "📑  Bookmarks", "⏮  Start from the beginning"))
                rows.add(new Sheet.Row(t, null, null, false));
            StreamView.mostUsedFirst(rows);
            assertEquals(Arrays.asList("⏮  Start from the beginning", "📑  Bookmarks", title, "👤  SomeChannel", "🎧  Audio only"), titles(rows));
        }
    }

    /** The channel row carries the channel's name and says what it does; the channel is only asked for on the press. */
    @Test
    public void theChannelRowNamesTheChannel() {
        boolean[] asked = {false};
        Sheet.Row row = Ui.channelRow(null, "SomeChannel", () -> {
            asked[0] = true;
            return null;
        });
        assertEquals("👤  SomeChannel", row.title);
        assertEquals("Open the channel", row.value);
        assertFalse(row.keepOpen);
        assertFalse(asked[0]);
    }

    /** In a live stream's options the channel comes right after Follow or Unfollow. */
    @Test
    public void theChannelImmediatelyFollowsUnfollowInLiveOptions() {
        List<Sheet.Row> rows = new ArrayList<>();
        for (String title : Arrays.asList("👤  SomeChannel", "🎧  Audio only", "★  Unfollow", "💬  Chat"))
            rows.add(new Sheet.Row(title, null, null, false));
        StreamView.mostUsedFirst(rows);
        assertEquals(Arrays.asList("💬  Chat", "★  Unfollow", "👤  SomeChannel", "🎧  Audio only"), titles(rows));
    }

    /** A live stream's rows, added in the players' old order, come out most used first; a row the order doesn't name goes last. */
    @Test
    public void liveRowsMostUsedFirst() {
        List<Sheet.Row> rows = new ArrayList<>();
        for (String t : new String[]{"🎚  Quality", "🎧  Audio only", "🔴  Jump to live", "⏮  Watch from the start", "🧪  Something new",
                "💬  Chat", "👤  SomeChannel", "📱  Open on your phone", "📊  Stream health", "🌙  Sleep timer", "☆  Follow"})
            rows.add(new Sheet.Row(t, null, null, false));
        StreamView.mostUsedFirst(rows);
        assertEquals(Arrays.asList("🔴  Jump to live", "💬  Chat", "🎚  Quality", "⏮  Watch from the start", "☆  Follow", "👤  SomeChannel",
                "🎧  Audio only", "🌙  Sleep timer", "📱  Open on your phone", "📊  Stream health", "🧪  Something new"), titles(rows));
    }

    /** Each menu (the live one all players share, and each player's past one) goes through the shared order, and none adds the screen's rows itself. */
    @Test
    public void everyMenuUsesTheSharedOrder() throws Exception {
        for (String player : new String[]{"StreamView.java", "NativeStream.java", "WebStream.java"}) {
            String s = DriftTest.src(player);
            assertEquals(player, 1, s.split("all -> menuRows\\(all, rows -> \\{", -1).length - 1);
            assertFalse(player, s.contains("topRows(rows)") || s.contains("bottomRows(rows)"));
        }
    }

    /** Every row the menus add is named in the order, so none drops to the end by mistake. */
    @Test
    public void everyRowIsInTheOrder() throws Exception {
        Pattern row = Pattern.compile("new Sheet\\.Row\\((?:[^\"]*\\? )?\"([^\"]+?)  ");
        int seen = 0;
        for (String player : new String[]{"StreamView.java", "NativeStream.java", "WebStream.java"}) {
            String s = DriftTest.src(player);
            int from = 0;
            while ((from = s.indexOf("all -> menuRows(all, rows -> {", from)) >= 0) {
                String body = s.substring(from, s.indexOf("}))", from));
                Matcher m = row.matcher(body);
                while (m.find()) {
                    seen++;
                    assertTrue(player + ": " + m.group(1), StreamView.menuRank(m.group(1) + "  x") < StreamView.MENU_ORDER.length);
                }
                from += 10;
            }
        }
        assertTrue("rows checked: " + seen, seen >= 14);
        for (String helper : new String[]{"🎚  Quality", "🎧  Audio only", "🔤  Closed captions", "📱  Open on your phone",
                "📊  Stream health", "💬  Chat", "🎬  Clips", "🔥  Hype moments", "🔁  Most replayed", "☆  Follow", "★  Unfollow"})
            assertTrue(helper, StreamView.menuRank(helper) < StreamView.MENU_ORDER.length);
    }

    /**
     * Owner (2026-12-25): a live stream's menu has no "Open on your phone" where its Chat menu holds the same code
     * ("Chat on your phone", always that menu's last row). A live stream without a Chat menu keeps the row (BitChute has
     * no live chat), and a past stream keeps its own, which opens the stream at this moment.
     */
    @Test
    public void aLiveStreamsPhoneCodeIsInOneMenuOnly() throws Exception {
        String live = Sources.method(DriftTest.src("StreamView.java"), "    final void liveOptions() {");
        ScreensTest.inOrder(live, "boolean chat = channel.live && channel.service.liveChat();", "if (chat) rows.add(chatMenu.row(true));",
                "if (!chat) rows.add(phoneRow(null));");
        assertEquals("one row, and only without the Chat menu", 1, Sources.count(live, "phoneRow("));
        // The Chat menu's own: added whatever else the menu has, for the same page as the row it replaces.
        String chat = Sources.method(DriftTest.src("ChatMenu.java"), "    private void liveRows(List<Sheet.Row> rows) {");
        assertTrue(chat.contains("\n        rows.add(new Sheet.Row(\"📱  Chat on your phone\""));
        assertTrue(chat.contains("Sheet.qr(v.a, \"Chat on your phone\", c.name, SiteLinks.link(c),"));
        assertTrue(Sources.method(DriftTest.src("StreamView.java"), "    final Sheet.Row phoneRow(Long posMs) {")
                .contains("else Sheet.qr(a, \"Open on your phone\", c.name, SiteLinks.link(c),"));
        assertFalse("a live stream with no Chat menu", Service.BITCHUTE.liveChat());
        // Past streams: the stream at this moment, which no other menu has.
        for (String player : new String[]{"NativeStream.java", "WebStream.java"})
            assertEquals(player, 1, Sources.count(Sources.method(DriftTest.src(player), "    void showOptions() {"), "rows.add(phoneRow("));
    }
}

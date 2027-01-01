package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
                "🔤  Closed captions", "🎧  Audio only", "🌙  Sleep timer", "📱  Open on your phone", "📊  Stream health", "★  Unfollow", "👤  SomeChannel"), titles(rows));
    }

    /**
     * Neither menu, live or past, has a Past streams row: one shared channel row opens the channel's page, where they
     * are (owner, 2026-12-23). Its groups have a row, right below Follow or Unfollow (owner, 2027-01-01).
     */
    @Test
    public void bothMenusHaveTheChannelsGroupsButNotItsPastStreams() throws Exception {
        String view = DriftTest.src("StreamView.java");
        ScreensTest.inOrder(Sources.method(view, "    private List<Sheet.Row> menuRows("), "mine.add(followRow());", "Ui.addGroupsRow(mine, a, store, c, live ? () -> {", "if (!released) liveBar.show(watched(true));", "} : null);", "mostUsedFirst(mine);");
        for (String follow : new String[]{"☆  Follow", "★  Unfollow"}) {
            List<Sheet.Row> rows = rows("👤  SomeChannel", "📁  Groups", follow, "💬  Chat", "🎧  Audio only");
            StreamView.mostUsedFirst(rows);
            assertEquals(Arrays.asList("💬  Chat", "⋯  More options", "Channel", follow, "📁  Groups", "👤  SomeChannel"), titles(StreamView.Fold.fold(rows, f -> { })));
        }
        String live = Sources.method(view, "    final void liveOptions() {");
        assertFalse("the shared menu adds the groups, for every player", live.contains("Groups") || live.contains("Past streams"));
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
        assertTrue(Sources.method(view, "    private List<Sheet.Row> menuRows(").contains("mine.add(followRow());"));
        // One row for every menu in the app (the players' and a tile's), built in one place.
        String ui = DriftTest.src("Ui.java");
        assertEquals("one row, built once", 1, Sources.count(ui, "\"★  Unfollow\" : \"☆  Follow\""));
        ScreensTest.inOrder(Sources.method(ui, "    static Sheet.Row followRow("), "store.isFollowed(shown) ? \"★  Unfollow\" : \"☆  Follow\"", "Channel ch = c.get();",
                "if (store.isFollowed(ch)) store.unfollow(ch);", "else store.follow(ch);", "then.accept(ch);", "}, keepOpen);");
        // In a player it stays open and turns into the other; a live stream's bar shows the change too.
        ScreensTest.inOrder(Sources.method(view, "    private Sheet.Row followRow() {"), "Ui.followRow(store, () -> watched(live), c -> {",
                "if (live) liveBar.show(c);", "}, true);");
        assertTrue(Sources.method(view, "    private Channel watched(boolean live) {").contains("return live || video() == null ? channel() : Ui.channelOf(video());"));
        for (String f : new String[]{"StreamView.java", "NativeStream.java", "WebStream.java"}) assertFalse(f, DriftTest.src(f).contains("Follow\""));
        for (String title : new String[]{"☆  Follow", "★  Unfollow"}) {
            List<Sheet.Row> rows = new ArrayList<>();
            for (String t : Arrays.asList("🎧  Audio only", "👤  SomeChannel", title, "📑  Bookmarks", "⏮  Start from the beginning"))
                rows.add(new Sheet.Row(t, null, null, false));
            StreamView.mostUsedFirst(rows);
            assertEquals(Arrays.asList("⏮  Start from the beginning", "📑  Bookmarks", "🎧  Audio only", title, "👤  SomeChannel"), titles(rows));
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
        assertEquals(Arrays.asList("💬  Chat", "🎧  Audio only", "★  Unfollow", "👤  SomeChannel"), titles(rows));
    }

    /** A live stream's rows, added in the players' old order, come out most used first; a row the order doesn't name goes last. */
    @Test
    public void liveRowsMostUsedFirst() {
        List<Sheet.Row> rows = new ArrayList<>();
        for (String t : new String[]{"🎚  Quality", "🎧  Audio only", "🔴  Jump to live", "⏮  Watch from the start", "🧪  Something new",
                "💬  Chat", "👤  SomeChannel", "📱  Open on your phone", "📊  Stream health", "🌙  Sleep timer", "☆  Follow"})
            rows.add(new Sheet.Row(t, null, null, false));
        StreamView.mostUsedFirst(rows);
        assertEquals(Arrays.asList("🔴  Jump to live", "💬  Chat", "🎚  Quality", "⏮  Watch from the start",
                "🎧  Audio only", "🌙  Sleep timer", "📱  Open on your phone", "📊  Stream health", "☆  Follow", "👤  SomeChannel", "🧪  Something new"), titles(rows));
    }

    /** Each menu (the live one all players share, and each player's past one) goes through the shared order, and none adds the screen's rows itself. */
    @Test
    public void everyMenuUsesTheSharedOrder() throws Exception {
        for (String player : new String[]{"StreamView.java", "NativeStream.java", "WebStream.java"}) {
            String s = DriftTest.src(player);
            assertEquals(player, 1, Sources.count(s, "        openMenu("));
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
            while ((from = s.indexOf(", rows -> {\n", s.indexOf(" openMenu(", from) < 0 ? s.length() : s.indexOf(" openMenu(", from))) >= 0) {
                String body = s.substring(from, s.indexOf("\n        }, this::", from));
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

    private static List<Sheet.Row> rows(String... titles) {
        List<Sheet.Row> rows = new ArrayList<>();
        for (String t : titles) rows.add(t.startsWith("#") ? Sheet.Row.heading(t.substring(1)) : new Sheet.Row(t, null, () -> { }, false));
        return rows;
    }

    /**
     * Owner, 2026-12-29: "are there too many options in the options pop-up menu", then "can you do the options pop-up
     * grouping like you suggested?": the jumps to a moment share a row, and so does what is seldom changed, last.
     */
    @Test
    public void jumpsAndSeldomUsedRowsShareARowEach() {
        List<Sheet.Row> all = rows("📺  Change stream", "➕  Add stream", "💬  Chat", "🎚  Quality", "⏩  Speed", "✓  Mark as watched and close", "📑  Bookmarks (2)",
                "🎬  Clips", "🔥  Hype moments", "🔇  Skip muted parts", "🎧  Audio only", "🌙  Sleep timer", "📱  Open on your phone",
                "📊  Stream health", "★  Unfollow", "👤  SomeChannel", "🖥  Device status");
        List<StreamView.Fold> opened = new ArrayList<>();
        List<Sheet.Row> menu = StreamView.Fold.fold(all, opened::add);
        assertEquals(Arrays.asList("📺  Change stream", "➕  Add stream", "💬  Chat", "🎚  Quality", "⏩  Speed", "✓  Mark as watched and close", "🕒  Jump to a moment",
                "⋯  More options", "Channel", "★  Unfollow", "👤  SomeChannel"), titles(menu));
        assertEquals("says what is in it, without how many", "Bookmarks, Clips, Hype moments, Skip muted parts", menu.get(6).value);
        assertEquals("Audio only, Sleep timer, Open on your phone, Stream health, Device status", menu.get(7).value);
        menu.get(6).action.run();
        menu.get(7).action.run();
        assertEquals(Arrays.asList(StreamView.Fold.JUMP, StreamView.Fold.MORE), opened);
        assertEquals(Arrays.asList("📑  Bookmarks (2)", "🎬  Clips", "🔥  Hype moments", "🔇  Skip muted parts"), titles(StreamView.Fold.JUMP.of(all)));
        for (StreamView.Fold f : StreamView.Fold.values()) {
            assertNotNull("its symbol is drawn", Icons.of(f.title.substring(0, f.title.indexOf("  "))));
            assertNull("Back from it goes to the options, not to itself", StreamView.Fold.of(f.title));
        }
    }

    /**
     * Owner, 2026-12-29: "make sure the pop-up options that differ between services are somewhat uniform". A past stream
     * with nothing but bookmarks to jump to (BitChute, Odysee, a Rumble one without chat) has the row Twitch's have.
     */
    @Test
    public void everyServicesOptionsHaveTheSameRowsInTheSamePlace() throws Exception {
        List<Sheet.Row> bookmarks = StreamView.Fold.fold(rows("💬  Chat", "📑  Bookmarks", "👤  SomeChannel", "📊  Stream health"), f -> { });
        List<Sheet.Row> many = StreamView.Fold.fold(rows("💬  Chat", "📑  Bookmarks", "🎬  Clips", "🔇  Skip muted parts", "👤  SomeChannel", "🎧  Audio only", "📊  Stream health"), f -> { });
        assertEquals(Arrays.asList("💬  Chat", "🕒  Jump to a moment", "⋯  More options", "Channel", "👤  SomeChannel"), titles(bookmarks));
        assertEquals(titles(many), titles(bookmarks));
        assertEquals("Bookmarks", bookmarks.get(1).value);
        assertEquals("a live stream has no moments to jump to", Arrays.asList("💬  Chat"), titles(StreamView.Fold.fold(rows("💬  Chat"), f -> { })));
        // How many there are, once known, for each kind of moment alike.
        String maps = Sources.main("SeekMaps");
        for (String many1 : new String[]{"%d busy moments in chat", "%d clips from this stream", "%d parts people watch again most"}) assertTrue(many1, java.util.regex.Pattern.compile("I18n\\.many\\([^\n]*, \"1 [a-z ]+\", \"" + java.util.regex.Pattern.quote(many1) + "\"\\)").matcher(maps).find());
    }

    /** In multi-view the group says which rows are this stream's and which are for all of them; one kind alone needs no heading. */
    @Test
    public void multiViewsGroupsKeepTheirHeadings() {
        List<Sheet.Row> all = rows("#Streams", "➕  Add stream", "#This stream · A", "💬  Chat", "📑  Bookmarks", "🎬  Clips", "🎧  Audio only", "📊  Stream health",
                "#All streams", "📐  Layout", "🔇  Mute all streams", "🌙  Sleep timer", "🖥  Device status");
        assertEquals(Arrays.asList("Streams", "➕  Add stream", "This stream · A", "💬  Chat", "🕒  Jump to a moment", "All streams", "📐  Layout", "🔇  Mute all streams", "⋯  More options"),
                titles(StreamView.Fold.fold(all, f -> { })));
        assertEquals(Arrays.asList("This stream · A", "🎧  Audio only", "📊  Stream health", "All streams", "🌙  Sleep timer", "🖥  Device status"), titles(StreamView.Fold.MORE.of(all)));
        assertEquals(Arrays.asList("📑  Bookmarks", "🎬  Clips"), titles(StreamView.Fold.JUMP.of(all)));
    }

    /** Each part of the menu has its label, and no label is left with nothing under it. */
    @Test
    public void everyLabelHasRowsUnderIt() {
        assertEquals("More options isn't about the channel", Arrays.asList("Streams", "📺  Change stream", "This stream", "⋯  More options", "Channel", "☆  Follow", "👤  A"),
                titles(StreamView.Fold.fold(rows("#Streams", "📺  Change stream", "#This stream", "🎧  Audio only", "☆  Follow", "👤  A", "🖥  Device status"), f -> { })));
        assertEquals("the parts for all streams come after the channel", Arrays.asList("This stream · A", "💬  Chat", "Channel", "★  Unfollow", "👤  A", "All streams", "📐  Layout"),
                titles(StreamView.Fold.fold(rows("#This stream · A", "💬  Chat", "★  Unfollow", "👤  A", "#All streams", "📐  Layout"), f -> { })));
    }

    /** Back from a page opened in a group (Sleep timer's choices, a clip list) returns to that group, on its row, and from there to the options. */
    @Test
    public void backReturnsToTheGroupARowIsIn() throws Exception {
        for (String row : new String[]{"📑", "🎬  Clips", "🔥  Hype moments", "🔁  Most replayed"}) assertEquals(row, StreamView.Fold.JUMP, StreamView.Fold.of(row));
        for (String row : new String[]{"🎧", "🌙", "📱", "📊", "🖥"}) assertEquals(row, StreamView.Fold.MORE, StreamView.Fold.of(row));
        for (String row : new String[]{"💬  Chat", "🎚", "🎚  Quality, all", "⏩", "📐", "⚙"}) assertNull(row, StreamView.Fold.of(row));
        String view = DriftTest.src("StreamView.java");
        ScreensTest.inOrder(Sources.method(view, "    final Runnable backTo(boolean live, String rowStart) {"), "returnTo = Fold.of(rowStart);", "if (live) liveOptions();", "else showOptions();",
                "returnTo = null;", "s.focusRow(rowStart);");
        ScreensTest.inOrder(Sources.method(view, "    final void openMenu("), "if (returnTo != null) {", "openFold(returnTo, own, closed);", "return;", ".options(this::reopenMenu).onClose(closed);");
        assertTrue(Sources.method(view, "    private Sheet openFold(").contains(".options(this::reopenMenu).onClose(closed).onBack(() -> reopenMenu(f.title));"));
    }

    /** The two rows' words are put together in code, so nothing else checks that they are translated. */
    @Test
    public void theGroupsAreTranslated() throws Exception {
        String rows = "\n" + Sources.i18n();
        for (StreamView.Fold f : StreamView.Fold.values()) assertTrue(f.name, rows.contains("\n" + f.name + "\t"));
        assertEquals("Bookmarks, Clips", I18n.list(Arrays.asList("Bookmarks", "Clips")));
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

    /** The player's menu starts with Change stream, then Add stream (owner, 2026-12-31). */
    @Test public void changeStreamComesBeforeAddStream() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("MultiView"), "    public void topRows("), "heading(I18n.t(\"Streams\"))", "Change stream\"", "Add stream\"", "Line-ups\"");
    }
}

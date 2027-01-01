package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * One Chat menu for every player, with its options in a sub-menu of their own. The menu is built from Android views,
 * which unit tests can't make, so these read its source: they rely on its method names and row labels.
 */
public class ChatMenuTest {
    @Test
    public void everyPlayerUsesTheSharedMenu() throws Exception {
        // Live chat's row is in the live menu both players share; each past-stream menu adds the replay's.
        assertTrue(DriftTest.src("StreamView.java").contains("chatMenu.row(true)"));
        for (String file : new String[]{"NativeStream.java", "WebStream.java", "StreamView.java"}) {
            String s = DriftTest.src(file);
            if (!file.equals("StreamView.java")) {
                assertFalse(file + " has a live menu of its own", s.contains("chatMenu.row(true)"));
                assertTrue(file, s.contains("chatMenu.row(false)"));
            }
            String player = file;
            // No chat rows of its own: they would drift apart from the shared menu.
            for (String row : new String[]{"Chat position", "Chat width", "Chat background", "Chat text size", "Emote-only messages",
                    "Bots & !commands", "Chat badges", "Highlight streamer mentions", "Chat on your phone", "Manage chat settings"})
                assertFalse(player + " builds " + row, s.contains("\"" + row) || s.contains("  " + row + "\""));
        }
    }

    @Test
    public void optionsAreTheirOwnSubMenu() throws Exception {
        String s = DriftTest.src("ChatMenu.java");
        int options = s.indexOf("private void options(");
        int live = s.indexOf("private void liveRows(");
        int replay = s.indexOf("private void replayRows(");
        assertTrue(options > 0 && live > 0 && replay > 0);
        String optionsBody = s.substring(options, live);
        assertTrue(optionsBody.contains("Chat position"));
        assertTrue(optionsBody.contains("Chat width"));
        assertTrue(optionsBody.contains("messageRows("));
        // The Chat menu itself never grows when chat is switched on: no position or filters there.
        String menus = s.substring(live, s.indexOf("private Sheet.Row optionsRow("));
        assertFalse(menus.contains("Chat position"));
        assertFalse(menus.contains("messageRows(") || menus.contains("appearanceRows("));
        assertEquals(2, menus.split("optionsRow\\(", -1).length - 1);
    }

    /**
     * One stream's Chat options list each row once (review, 2026-12-25: the merged chat's Hidden chatters row was put
     * between the look rows and their "else", so a live stream's options had Badges and Support twice).
     */
    @Test
    public void oneStreamsChatOptionsListEachRowOnce() throws Exception {
        String s = DriftTest.src("ChatMenu.java");
        String options = s.substring(s.indexOf("private void options("), s.indexOf("private Runnable back("));
        ScreensTest.inOrder(options, "Sheet.Row.heading(I18n.t(\"Position & size\"))", "Chat position", "Chat width", "textSizeRow(again)",
                "group(rows, \"Messages\", messageRows(own, all, again));", "group(rows, \"Appearance\", appearanceRows(own, all, again));", "}).onBack(onBack);");
        for (String row : new String[]{"textSizeRow(again)", "highlightsRow(all, ", "\"😀  Emote-only messages\"", "\"🤖  Bots & !commands\"", "\"💰  Support\"",
                "namesRow(rows, NameList.HIDDEN, all, again)", "\"Chat background\"", "rows.add(badgesRow(all))", "rows.add(avatarsRow(all))"})
            assertEquals(row, 1, Sources.count(s, row));
        ScreensTest.inOrder(Sources.method(s, "    private List<Sheet.Row> messageRows(boolean own, List<StreamView> all, Runnable again) {"),
                "if (own) {", "highlightsRow(", "Emote-only", "Bots & !commands", "}", "if (hasSupport(all))", "if (all.size() > 1) namesRow(");
        ScreensTest.inOrder(Sources.method(s, "    private List<Sheet.Row> appearanceRows(boolean own, List<StreamView> all, Runnable again) {"),
                "if (ChatLayout.overVideo(v.store))", "if (!own || hasBadges(all))", "if (hasAvatars(all))");
        assertTrue("no name over nothing", s.contains("if (group.isEmpty()) return;"));
    }

    /** Back from each choice returns to Chat options on its row, and from Chat options to the Chat menu on its row. */
    @Test
    public void backReturnsToTheRowItCameFrom() throws Exception {
        String s = DriftTest.src("ChatMenu.java");
        String options = s.substring(s.indexOf("private void options("), s.indexOf("private Runnable back("));
        assertTrue(options.contains("back(again, \"📍\")"));
        assertTrue(options.contains("back(again, \"↔\")"));
        assertTrue(options.contains("options(live, only(), back(live, false, \"⚙\"));")); // a stream's own: to its Chat menu
        assertTrue(options.contains("}).onBack(onBack);"));
        assertTrue(s.contains("i -> pick.accept(values[i]), back(again, icon)), false).opens();")); // text size and background
        assertTrue(s.contains(".onBack(() -> v.reopenMenu(\"💬  Chat\"))"));
        // Each choice sheet in the menu says where Back goes: the options sheet it came from, on its row.
        int sheets = s.split("Ui.(choice|color)Sheet\\(", -1).length - 1;
        int backs = s.split(", back\\(again, ", -1).length - 1;
        // …and so do the pop-up of a list of names (hidden chatters, highlighted words) and Chat options' Highlights,
        // which are menus of their own, not choice sheets.
        assertEquals(1, Sources.count(s, "names(list, services, back(again, list.symbol))"));
        assertEquals(1, Sources.count(s, "highlightsRow(all, back(again, HIGHLIGHTS))"));
        // …and each highlight's own menu, from Highlights' list.
        assertEquals(1, Sources.count(s, "highlight(h, all, back(again, h.symbol))"));
        int popUps = 3;
        assertEquals(sheets, backs - popUps);
    }

    /** A row's leading icon is found up to its two-space gap; titles without one are left alone. */
    @Test
    public void rowIconIsFound() {
        assertEquals(1, Sheet.iconEnd("☆  Follow"));
        assertEquals(2, Sheet.iconEnd("👤  Open channel"));
        assertEquals(2, Sheet.iconEnd("⚙\uFE0F  Chat options"));
        assertEquals(-1, Sheet.iconEnd("Right side, beside the video")); // no icon
        assertEquals(-1, Sheet.iconEnd("Top  right")); // a letter before the gap: no icon
        assertEquals(-1, Sheet.iconEnd("  Indented")); // nothing before the gap
        assertEquals(-1, Sheet.iconEnd(null));
    }

    /** A narrow icon gets a wider gap and a wide one a narrower gap, so the words start at the same place. */
    @Test
    public void rowWordsStartTogether() {
        float narrow = 8f + Sheet.gapWidth(20f, 8f, 10f), wide = 24f + Sheet.gapWidth(20f, 24f, 10f);
        assertEquals(36f, narrow, 0.001f); // 20 × 1.3 = 26 slot + 10 gap
        assertEquals(36f, wide, 0.001f);
        assertEquals(10f, Sheet.gapWidth(20f, 40f, 10f), 0.001f); // wider than the slot: just the gap
    }

    /** Every row that shows a QR code for the phone wears the same phone icon, so the same choice looks the same everywhere. */
    @Test
    public void phoneRowsShareTheirIcon() throws Exception {
        java.util.regex.Pattern row = java.util.regex.Pattern.compile("new Sheet\\.Row\\(\"([^\"]*on your phone)\"");
        int seen = 0;
        for (String name : new String[]{"ChatMenu.java", "StreamView.java"}) {
            java.util.regex.Matcher m = row.matcher(DriftTest.src(name));
            while (m.find()) {
                seen++;
                assertTrue(name + ": " + m.group(1), m.group(1).startsWith("📱  "));
            }
        }
        assertEquals(2, seen); // "Chat on your phone" and "Open on your phone"
    }
}

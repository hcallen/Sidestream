package app.rewind;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Owner, 2026-12-31: "Chat · Off" in the pop-up menu looked like a switch. A row that opens a list, a page or a code has an arrow, in every menu. */
public class RowArrowTest {
    private static final String NEW = "new Sheet.Row(";
    /** What opens something: a menu (every one's method is called …Sheet), a code to scan, a screen. */
    private static final Pattern OPENS = Pattern.compile("\\w*Sheet\\(|::\\w*Sheet\\b|Sheet\\.(show|showNamed|qr)\\(|(ChannelActivity|PhoneActivity)\\.open\\(|SearchActivity\\.browse\\(|sortGroup\\(|groupMembers\\(|groupCategories\\(");

    /** Just past the bracket that closes the one at {@code open}; brackets in texts don't count. */
    private static int end(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'') {
                for (i++; s.charAt(i) != c; i++) if (s.charAt(i) == '\\') i++;
            } else if (c == '(') depth++;
            else if (c == ')' && --depth == 0) return i + 1;
        }
        throw new AssertionError("not closed");
    }

    @Test public void everyRowThatOpensSomethingHasAnArrow() throws Exception {
        List<String> without = new ArrayList<>();
        int with = 0;
        for (File f : Sources.mainFiles()) {
            String s = Sources.text(f);
            for (int at = s.indexOf(NEW); at >= 0; at = s.indexOf(NEW, at + 1)) {
                int end = end(s, at + NEW.length() - 1);
                String row = s.substring(at + NEW.length(), end);
                boolean arrow = s.startsWith(".opens()", end);
                if (arrow) with++;
                else if (OPENS.matcher(row).find()) without.add(f.getName() + ": " + row.substring(0, Math.min(70, row.length())));
            }
        }
        assertEquals("rows that open something and don't show it", new ArrayList<String>(), without);
        assertTrue("found them: " + with, with > 40);
    }

    /** Those that open their page through a method of another name, which the search above can't tell. */
    @Test public void rowsThatOpenTheirPageByAnotherWayHaveOneToo() throws Exception {
        for (String[] r : new String[][]{{"ChatMenu", "\"💬  Chat\"", "HIGHLIGHTS, ", "h.row(), ", "list.row(), ", "\"⚙  Chat options\""}, {"ChatStats", "\"📈  Chat stats\""},
                {"CleanUp", "\"🔎  \" + untold.title", "c.name, !on ?"}, {"MultiView", "\"📺  Change stream\"", "\"➕  Add stream\"", "\"⚙  Merged chat options\""},
                {"SeekMaps", "\"🔥  Hype moments\"", "\"🎬  Clips\", ", "\"🔁  Most replayed\""}, {"SettingsActivity", "\"📈  \" + ChatStatsHistory"},
                {"StreamHealth", "icon + \"  \" + name"}, {"StreamView", "f.title, says(in)"}, {"TvSync", "\"📺  \" + p.device"}}) {
            String s = Sources.main(r[0]);
            for (int i = 1; i < r.length; i++) {
                int at = s.indexOf(NEW + r[i]);
                assertTrue(r[i], at >= 0);
                assertTrue(r[0] + " " + r[i], s.startsWith(".opens()", end(s, at + NEW.length() - 1)));
            }
        }
    }

    /** A switch, something done at once, and a question before something is deleted: no arrow. */
    @Test public void aRowThatActsHasNone() throws Exception {
        for (String[] r : new String[][]{{"WebStream", "\"🔤  Closed captions\""}, {"StreamView", "\"🎧  Audio only\""}, {"ChatMenu", "\"💬  Live chat\""},
                {"MultiView", "\"💬  Merge chats\""}, {"Ui", "\"🗑  Delete all bookmarks\""}, {"ChatStats", "\"Show chat stats\""}}) {
            String s = Sources.main(r[0]);
            int at = s.indexOf(NEW + r[1]);
            assertTrue(r[1], at >= 0);
            assertFalse(r[1], s.startsWith(".opens()", end(s, at + NEW.length() - 1)));
        }
    }

    @Test public void theArrowIsDrawnAtTheEndAndKept() throws Exception {
        Sheet.Row plain = new Sheet.Row("💬  Chat", "Off", () -> {}, false), opens = new Sheet.Row("💬  Chat", "Off", () -> {}, false).opens();
        assertFalse("drawn again when it changes", plain.sameView(opens));
        assertTrue("kept when the player copies its rows", StreamView.whileOpen(opens, () -> false).opens);
        assertFalse(StreamView.whileOpen(plain, () -> false).opens);
        ScreensTest.inOrder(Sources.method(Sources.main("Sheet"), "    static LinearLayout option(Activity a, Row r) {"),
                "if (r.opens) {", "row.addView(in,", "row.addView(arrow(a));", "in.addView(said);");
        assertTrue("and of someone not live, or a stream that asks", Sources.method(Sources.main("Sheet"), "    private static LinearLayout stream(Activity a, Row r) {").contains("if (r.opens) row.addView(arrow(a));"));
        ScreensTest.inOrder(Sources.method(Sources.main("Sheet"), "    private static TextView arrow(Activity a) {"), "\"›\"", "IMPORTANT_FOR_ACCESSIBILITY_NO");
    }
}

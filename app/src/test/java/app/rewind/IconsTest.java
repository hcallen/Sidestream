package app.rewind;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Every icon outside chat looks like the left menu's: drawn in one colour from one table, never a colour emoji (owner, 2026-12-20). */
public class IconsTest {
    private static final Pattern LITERAL = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");

    /** Characters a TV or phone may draw as a colour picture. */
    private static boolean emoji(int cp) {
        return cp >= 0x1F000 && cp <= 0x1FAFF || cp >= 0x2600 && cp <= 0x27BF || cp >= 0x23E9 && cp <= 0x23FA || cp == 0x2328 || cp == 0x2B50
                || cp >= 0x2B05 && cp <= 0x2B07 || cp == 0x2194 || cp == 0x2195;
    }

    private static List<String[]> sources() throws Exception {
        List<String[]> out = new ArrayList<>();
        for (File f : new File("src/main/java/app/rewind").listFiles())
            if (f.getName().endsWith(".java")) out.add(new String[]{f.getName().replace(".java", ""), Sources.main(f.getName().replace(".java", ""))});
        assertTrue(out.size() > 50);
        return out;
    }

    @Test
    public void everySymbolTheAppWritesHasAnIcon() throws Exception {
        int seen = 0;
        for (String[] src : sources()) {
            if (src[0].equals("Support")) continue; // chat and Chat stats: colour
            for (String line : src[1].split("\n")) {
                String code = line.trim();
                if (code.startsWith("*") || code.startsWith("/*") || code.startsWith("//")) continue;
                Matcher m = LITERAL.matcher(code);
                while (m.find()) {
                    for (int cp : m.group(1).codePoints().filter(IconsTest::emoji).toArray()) {
                        if (cp == 0x2731) continue; // the star after a quality of its own: plain text
                        String symbol = new String(Character.toChars(cp));
                        assertNotNull(src[0] + " writes " + symbol + " with no icon: " + code, Icons.of(symbol));
                        seen++;
                    }
                }
            }
        }
        assertTrue("found " + seen, seen > 150);
    }

    /** The phone & computer page draws its icons too. */
    @Test
    public void thePageHasNoEmoji() {
        assertEquals("", Sources.page().codePoints().filter(cp -> emoji(cp) && cp != 0x2713).mapToObj(cp -> new String(Character.toChars(cp))).collect(java.util.stream.Collectors.joining()));
    }

    @Test
    public void aSymbolIsFoundHoweverItsWritten() {
        assertEquals(Icons.SETTINGS, Icons.of("⚙"));
        assertEquals("asked as an emoji", Icons.SETTINGS, Icons.of("⚙\uFE0F"));
        assertEquals(Icons.FOLDER, Icons.of("📁"));
        assertNull("a chatter's own", Icons.of("😂"));
        assertNull(Icons.of("a"));
        assertNull(Icons.of(null));
    }

    /** Support in chat and in Chat stats is written with colour emoji and left that way (owner, 2026-12-20). */
    @Test
    public void chatAndChatStatsKeepTheirColours() throws Exception {
        for (String shown : new String[]{"Support", "Emotes", "InfoPanel"}) {
            String src = Sources.main(shown);
            for (String drawing : new String[]{"Icons.draw(", "Icons.of(", "Icons.inText("}) assertFalse(shown + " " + drawing, src.contains(drawing));
        }
        assertEquals(java.util.Arrays.asList("🥉", "🥈", "🥇"), java.util.Arrays.asList(Support.TIER_ICONS));
        assertTrue(Support.STATS_ICONS.containsValue("🎁"));
    }

    /**
     * The live symbol in front of a menu row ("Watch live", "Jump to live") is red, on the green highlight too (owner,
     * 2026-12-21: red again in the watch-live pop-ups). In Settings' list, on the website and among words it stays
     * white like every other icon, and dark on the green.
     */
    @Test
    public void theLiveSymbolIsRedInMenuRows() throws Exception {
        final int red = 0xFFE5383B;
        assertEquals(red, Ui.LIVE);
        assertEquals("the menu's own symbol for it", Icons.LIVE, Icons.of("🔴"));
        assertEquals("a menu row", red, Icons.tint(Icons.LIVE, true, Ui.TEXT));
        assertEquals("a menu row on the green highlight, where words are dark", red, Icons.tint(Icons.LIVE, true, Ui.INK));
        assertEquals("among words (an alert): white", Ui.TEXT, Icons.tint(Icons.LIVE, false, Ui.TEXT));
        assertEquals(Ui.INK, Icons.tint(Icons.LIVE, false, Ui.INK));
        assertEquals("any other icon in a menu row: like the words", Ui.TEXT, Icons.tint(Icons.STATS, true, Ui.TEXT));
        assertEquals(Ui.TEXT, Icons.tint(Icons.STATS, true, Ui.MUTED));
        assertEquals("dark on the green", Ui.INK, Icons.tint(Icons.STATS, true, Ui.INK));
        String icons = Sources.main("Icons");
        assertTrue("menu rows say so", Sources.method(icons, "    static void draw(android.text.Spannable text, int from, int to) {").contains("new InText(icon, true)"));
        assertTrue("among words doesn't", Sources.main("TriText").contains("new Icons.InText(icon)"));
        assertTrue("Settings' list and the website: like the words", Icons.svg(Icons.LIVE).contains("<path fill='currentColor' d='"));
        assertTrue(Sources.main("SideBar").contains("iv.setImageTintList(Ui.menuColors(iconColor));"));
    }

    /** Where the app's symbols are shown, the icon is drawn; never in chat or Chat stats. */
    @Test
    public void theyAreDrawnWhereTheyShow() throws Exception {
        assertTrue("menu rows", Sources.method(Sources.main("Sheet"), "static CharSequence iconSlot(").contains("if (drawn) Icons.draw(s, 0, cut);"));
        assertTrue("phone screen", Sources.main("PhoneActivity").contains("t.setText(Sheet.iconSlot(I18n.t(s)));"));
        assertTrue("in the colour for where it is", Sources.main("Icons").contains("paint.setColor(tint(icon, menuRow, color));"));
        for (String[] src : sources()) assertFalse(src[0], src[1].contains("CompactChip.symbol("));
    }
}

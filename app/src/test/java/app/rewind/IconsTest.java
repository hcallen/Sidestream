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
        assertEquals("", WebPage.PAGE.codePoints().filter(cp -> emoji(cp) && cp != 0x2713).mapToObj(cp -> new String(Character.toChars(cp))).collect(java.util.stream.Collectors.joining()));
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

    /** Where the app's symbols are shown, the icon is drawn; never in chat or Chat stats. */
    @Test
    public void theyAreDrawnWhereTheyShow() throws Exception {
        assertTrue("menu rows", Sources.method(Sources.main("Sheet"), "static CharSequence iconSlot(").contains("if (drawn) Icons.draw(s, 0, cut);"));
        assertTrue("phone screen", Sources.main("PhoneActivity").contains("t.setText(Sheet.iconSlot(I18n.t(s)));"));
        assertTrue("dark on the green", Sources.main("Icons").contains("if (color != Ui.INK) paint.setColor(Ui.TEXT);"));
        for (String[] src : sources()) assertFalse(src[0], src[1].contains("CompactChip.symbol("));
    }
}

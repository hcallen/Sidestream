package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Owner, 2026-12-29: green is kept for the highlight, what is selected, and On. Titles are white, other values and
 * the lines under a menu's rows grey. Where that needs Android views, a check reads the source instead.
 */
public class LessGreenTest {
    private static final int GREEN = 0xFF5EE37A, GREY = 0xFF9AA3A8;

    @Test public void onlyOnIsGreen() {
        for (String on : new String[]{"On", "On ›", "On · 1.5× until you reach live"}) assertEquals(on, GREEN, Ui.valueColor(on));
        for (String other : new String[]{"Off", "Off ›", "Home ›", "1080p ›", "Up to date ›", "›", "", "Once ›", "Only live ›", "Turned On ›", "Once · 1.5×", "Off · On", "1080p · 60 fps"})
            assertEquals(other, GREY, Ui.valueColor(other));
    }

    /** A value may come already translated (a highlight's state does): it is On in the TV's language too. */
    @Test public void onIsGreenInTheTvsLanguage() {
        try {
            I18n.use(java.util.Collections.singletonMap("On", "Ein"), "de");
            assertEquals(GREEN, Ui.valueColor("Ein ›"));
            assertEquals("not translated yet", GREEN, Ui.valueColor("On ›"));
            assertEquals(GREY, Ui.valueColor("Aus ›"));
        } finally {
            I18n.use(java.util.Collections.emptyMap(), "en");
        }
    }

    /** "Catch up to live" says On and how fast in one text: it has to start with the very word On is translated with. */
    @Test public void catchingUpIsOnInEveryLanguage() throws Exception {
        String[] on = null, catching = null;
        for (String row : Sources.asset("i18n.tsv").split("\n")) {
            if (row.startsWith("On\t")) on = row.split("\t");
            if (row.startsWith("On · %s until you reach live\t")) catching = row.split("\t");
        }
        assertEquals(13, on.length);
        assertEquals(13, catching.length);
        for (int i = 0; i < 13; i++) assertTrue(catching[i], catching[i].startsWith(on[i] + " · "));
    }

    @Test public void settingsAndMenusColourTheirValuesTheSameWay() throws Exception {
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "    private View row(View label, View note, String value, Runnable run) {").contains("Ui.value(this, value, Sp.TEXT)"));
        assertTrue(Sources.method(Sources.main("Sheet"), "    private static LinearLayout option(Activity a, Row r) {").contains("Ui.value(a, r.value, Sp.SMALL)"));
    }

    @Test public void titlesAreWhite() throws Exception {
        assertTrue(Sources.method(Sources.main("Ui"), "    static TextView title(Context c, String en) {").contains("TEXT, true"));
        assertTrue(Sources.method(Sources.main("SideBar"), "    static LinearLayout header(Activity a, ImageView icon, String name) {").contains("Ui.TEXT, true"));
    }

    /** The website as the TV: its titles and the rows that fold out are white, its small headings and values grey. */
    @Test public void theWebsitesTitlesAndValuesAreNotGreen() throws Exception {
        String page = Sources.main("WebPage");
        for (String rule : new String[]{"h1", "summary", ".rowi em", ".glbl"}) {
            int at = page.indexOf((rule.equals(".glbl") ? "" : "\n") + rule + "{"); // the rule itself, not ".crash summary"
            assertTrue(rule, at > 0);
            String style = page.substring(at, page.indexOf('}', at));
            assertFalse(rule + " is green", style.contains("--acc") || style.contains("#5ee37a"));
            assertEquals(rule, rule.startsWith("."), style.contains("color:var(--muted)"));
        }
        assertTrue("the page you are on stays green", page.contains("nav a.on{background:var(--card);color:var(--acc)}"));
    }

    /** The files that may still draw green words or fills, each for a reason and so many times; one more is a title or value gone green again. */
    @Test public void nothingElseDrawsGreen() throws Exception {
        java.util.List<String> may = java.util.Arrays.asList(
                "Ui", // the highlight, chosen entries, On, and a picture's progress
                "CompactChip", "GroupBar", "Sheet", // the highlighted or chosen pill
                "MultiView", // the picked stream
                "SeekBar", // how far it has played
                "Emotes", "Highlight", // chat's own colours
                "Stats", "StreamHealth", "Diagnostics", // a bar in a chart, "all is well"
                "PlanRow", // a reminder that is on
                "ChannelPage"); // a jump's date over the list, green by the owner's order of 2026-12-20
        for (java.io.File f : Sources.mainFiles()) {
            String name = f.getName().replace(".java", "");
            if (!may.contains(name)) assertFalse(name, Sources.text(f).contains("Ui.ACCENT"));
        }
        String ui = Sources.main("Ui").replaceAll("(?m)//.*$", "");
        assertEquals("its own value, a menu entry's text, three highlights, On, a switch that is on, the chosen one of a few, ink on it, a progress bar, and the loading circle", 11, ui.split("\\bACCENT\\b", -1).length - 1);
        for (String once : new String[]{"CompactChip", "GroupBar", "Stats", "StreamHealth", "Diagnostics", "ChannelPage", "Emotes", "SeekBar", "PlanRow"})
            assertEquals(once, 1, Sources.count(Sources.main(once), "Ui.ACCENT"));
        assertEquals(2, Sources.count(Sources.main("Highlight"), "Ui.ACCENT"));
        assertEquals("only the pills", 4, Sources.count(Sources.main("Sheet"), "Ui.ACCENT"));
        assertEquals("the ring and the picked stream's tag", 2, Sources.count(Sources.main("MultiView"), "Ui.ACCENT"));
    }
}

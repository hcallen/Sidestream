package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

/** The menu that picks the language of live lists, in Search & browse, in Settings and on the page. */
public class LanguageMenuTest {
    /** "Any language" comes first and is a choice like the others; every language follows, once. */
    @Test
    public void anyLanguageIsTheFirstChoice() {
        List<String> choices = Provider.languageChoices();
        assertEquals("", choices.get(0));
        assertEquals("Any language", Provider.languageName(choices.get(0)));
        assertEquals("English", Provider.languageName(choices.get(1)));
        assertEquals(Provider.LANGUAGES.length + 1, choices.size());
        assertEquals("each once", choices.size(), new java.util.HashSet<>(choices).size());
        for (String code : Provider.LANGUAGES) assertTrue(code, choices.contains(code));
    }

    /** Owner, 2026-12-24: "Any language" has no description under it; no row of the menu has. */
    @Test
    public void noChoiceHasADescription() throws Exception {
        List<Sheet.Row> rows = new java.util.ArrayList<>();
        Browse.languageRows(rows, () -> { });
        assertEquals(Provider.languageChoices().size(), rows.size());
        assertEquals("none chosen yet: it's the one ticked", "✓  Any language", rows.get(0).title);
        assertEquals("     English", rows.get(1).title);
        for (Sheet.Row row : rows) assertEquals(row.title, null, row.value);
        for (java.io.File f : Sources.mainFiles()) assertFalse(f.getName(), Sources.main(f.getName()).contains("streams on the other services always show"));
        assertFalse("its translations went with it", Sources.i18n().contains("streams on the other services always show"));
        assertEquals("one menu, wherever it opens", 1, Sources.count(Sources.main("SearchActivity") + Sources.main("MultiView") + Sources.main("Browse"), "Provider.languageChoices()"));
    }
}

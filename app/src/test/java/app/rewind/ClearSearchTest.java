package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Search and the menus with a search box offer Clear: shown only when there's something to clear, and it clears it all. */
public class ClearSearchTest {
    /** Search: a search term, a service, a category or a language each make Clear show; a fresh Search hides it. */
    @Test
    public void searchClearShowsOnlyWithSomethingToClear() {
        assertFalse(SearchActivity.clearable("", null, null, false));
        assertTrue(SearchActivity.clearable("chess", null, null, false));
        assertTrue(SearchActivity.clearable("", Service.KICK, null, false));
        assertTrue(SearchActivity.clearable("", null, "Chess", false));
        assertTrue("a language chosen", SearchActivity.clearable("", null, null, true));
    }

    /** Owner, 2026-12-24: "clear doesn't clear the language filter". Clear puts it back to any language. */
    @Test
    public void clearPutsTheLanguageBackToAny() throws Exception {
        Provider.app = new FakePrefs.App();
        try {
            assertFalse("any already: nothing written, nothing loaded again", Browse.anyLanguage());
            Provider.setLanguage("de");
            assertEquals("de", Provider.language());
            assertTrue(Browse.anyLanguage());
            assertEquals("", Provider.language());
            assertFalse(Browse.anyLanguage());
        } finally {
            Provider.app = null;
        }
        String s = Sources.main("SearchActivity");
        // Search: its Clear shows for a language whose pill shows, and resets it before the list is loaded again.
        ScreensTest.inOrder(Sources.method(s, "    private void clearShown() {"), "boolean language = langBtn.getVisibility() == View.VISIBLE && !Provider.language().isEmpty();",
                "clearable(query(), filter, cats.selected, language)");
        ScreensTest.inOrder(Sources.method(s, "    private void clearAll() {"), "Browse.anyLanguage();", "setFilter(null);");
        ScreensTest.inOrder(Sources.method(s, "    private void setFilter(Service svc) {"), "labels();", "refreshAll();");
        assertTrue("the pill is drawn with what's chosen", Sources.method(s, "    private void labels() {").contains("CompactChip.action(langBtn, Browse.languageLabel(), !Provider.language().isEmpty());"));
    }

    /** Search's Clear empties the box and resets every filter it shows (service, category, language). */
    @Test
    public void searchClearResetsEverything() throws Exception {
        String s = DriftTest.src("SearchActivity.java");
        int at = s.indexOf("private void clearAll() {");
        assertTrue(at > 0);
        String body = s.substring(at, s.indexOf("\n    }\n", at));
        for (String step : new String[]{"field.setText(\"\")", "Browse.anyLanguage()", "cats.selected = null", "setFilter(null)"})
            assertTrue(step, body.contains(step));
        assertTrue(s.contains("clearBtn = button(Icons.CLEAR)"));
        // The search box shows when it has focus (it had no outline), drawn like every other text box.
        assertTrue(DriftTest.src("SearchPill.java").contains("field = Ui.textBox("));
        assertTrue(Sources.method(Sources.main("Ui"), "    static android.widget.EditText textBox(").contains("t.setBackground(fieldBg(c, CARD, strokeDp));"));
        for (String f : new String[]{"SettingsActivity.java", "Sheet.java", "SearchActivity.java"})
            assertTrue(f, !DriftTest.src(f).contains("bg.addState(new int[]{android.R.attr.state_focused}, f);"));
    }

    @Test public void steppingUpFromResultsFocusesFirstVisibleActiveFilterOrSearch() {
        assertEquals(-1, SearchActivity.topTargetIndex(
                new boolean[]{true, true, true, true}, new boolean[]{false, false, false, false}));
        assertEquals(2, SearchActivity.topTargetIndex(
                new boolean[]{false, true, true, true}, new boolean[]{true, false, true, true}));
        assertEquals(0, SearchActivity.topTargetIndex(
                new boolean[]{true, true}, new boolean[]{true, true}));
    }

    @Test public void randomPillIsAlwaysLastOnSearchAndGroups() throws Exception {
        String search = DriftTest.src("SearchActivity.java");
        int randomAt = search.indexOf("randomBtn = button(");
        assertTrue(randomAt > 0);
        for (String earlier : new String[]{"serviceBtn = button(", "categoryBtn = button(", "langBtn = button(", "clearBtn = button(", "recentBtn = button(", "TextView refresh = button("}) {
            int at = search.indexOf(earlier);
            assertTrue(earlier, at > 0 && at < randomAt);
        }
        String bar = DriftTest.src("GroupBar.java");
        int groupRandom = bar.indexOf("Icons.DICE");
        assertTrue(groupRandom > bar.indexOf("Icons.SORT"));
        assertTrue(groupRandom > bar.indexOf("Icons.EDIT"));
        assertTrue(groupRandom > bar.indexOf("Icons.GRID"));
    }

    /** A menu with a search box: Clear shows with a search term or an active filter; not for spaces alone. */
    @Test
    public void menuClearShowsOnlyWithSomethingToClear() {
        assertFalse(Sheet.clearable(0, ""));
        assertFalse(Sheet.clearable(0, "   "));
        assertTrue(Sheet.clearable(0, "xqc"));
        assertTrue(Sheet.clearable(2, ""));
        assertFalse(Sheet.clearable(false, ""));
        assertTrue(Sheet.clearable(true, ""));
    }

    /** Every filter bar across Home, Groups, Search, and Sheet menus uses collapsible icon pills. */
    @Test
    public void allFilterBarsUseCollapsiblePills() throws Exception {
        String main = DriftTest.src("MainActivity.java");
        assertTrue(main.contains("GroupBar.servicePill(this, current, "));
        assertTrue(Sources.method(Sources.main("GroupBar"), "static TextView servicePill(Activity a, Service service, String label").contains("action(a, Icons.TV, label, service != null, action)"));
        String mv = DriftTest.src("MultiView.java");
        assertTrue(DriftTest.src("StreamPicker.java").contains(".filters(pills())"));
        assertFalse(mv.contains(".chips("));
        String ui = DriftTest.src("Ui.java");
        assertTrue(ui.contains(".filters("));
        assertFalse(ui.contains(".chips("));
    }

    /** The menu's Clear empties the box and goes back to the first filter, telling the menu's owner so its list follows. */
    @Test
    public void menuClearResetsSearchAndFilter() throws Exception {
        String s = DriftTest.src("Sheet.java");
        int at = s.indexOf("private void clear() {");
        assertTrue(at > 0);
        String body = s.substring(at, s.indexOf("\n    }\n", at));
        for (String step : new String[]{"search.setText(\"\")", "chipSelected = 0", "onChipSelect.accept(0)", "search.requestFocus()"})
            assertTrue(step, body.contains(step));
        // Picking the Clear chip clears rather than selecting it as a filter.
        assertTrue(s.contains("if (idx == clearChip) {\n            clear();"));
    }
}

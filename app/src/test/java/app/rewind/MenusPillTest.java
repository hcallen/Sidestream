package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/** The "something is on its way" pill: no needless layouts, and one wait never takes down another's. */
public class MenusPillTest {
    /**
     * The player's picker begins its wait again with the same text on every refresh: setting the same text again would
     * lay out the whole player window each time.
     */
    @Test public void theSameTextAgainChangesNothing() throws Exception {
        String display = Sources.method(Sources.main("ProgressPill"), "    private void display(String shownText) {");
        assertTrue(display.contains("Ui.setText(text, shownText);"));
        assertFalse(display.contains("text.setText("));
        // The shared helper is what skips it: it only sets a text that differs.
        String set = Sources.method(Sources.main("Ui"), "    static boolean setText(TextView t, CharSequence s) {");
        ScreensTest.inOrder(set, "if (android.text.TextUtils.equals(t.getText(), s)) return false;", "t.setText(s);");
    }

    /** Two "Add" presses (two services, or the same one twice): the first to finish leaves "Adding…" up for the other. */
    @Test public void eachAddHasItsOwnWait() throws Exception {
        String settings = Sources.main("SettingsActivity");
        ScreensTest.inOrder(settings, "String wait = ProgressPill.key(\"import\", new Object());", "pill.begin(wait, I18n.t(\"Adding…\"));",
                "Importer.run(", "pill.end(wait);");
        assertFalse("no key shared by every Add", settings.contains("pill.begin(\"import\"") || settings.contains("pill.end(\"import\")"));
    }

    /** What a key of its own is for: one Add ending leaves the other's wait on. */
    @Test public void oneWaitEndingLeavesTheOther() {
        Object first = new Object(), second = new Object();
        String a = ProgressPill.key("import", first), b = ProgressPill.key("import", second);
        assertNotEquals(a, b);
        ProgressPill.Waits waits = new ProgressPill.Waits();
        waits.begin(a, "Adding…");
        waits.begin(b, "Adding…");
        assertTrue(waits.end(a));
        assertEquals("still up for the second", "Adding…", waits.current());
        assertTrue(waits.end(b));
        assertNull(waits.current());
    }
}

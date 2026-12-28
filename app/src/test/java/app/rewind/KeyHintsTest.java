package app.rewind;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class KeyHintsTest {
    @Test
    public void keysAndDescriptions() {
        List<String[]> p = KeyHints.parse("Sign in  ·  ◀ ▶  move  ·  Hold OK  options      ◀ or BACK  close");
        assertEquals(4, p.size());
        assertArrayEquals(new String[]{null, "Sign in"}, p.get(0));
        assertArrayEquals(new String[]{"◀ ▶", "move"}, p.get(1));
        assertArrayEquals(new String[]{"Hold OK", "options"}, p.get(2));
        assertArrayEquals(new String[]{"◀ or BACK", "close"}, p.get(3));
    }

    /** Every language names the same number of keys, so none of them loses its keycaps. */
    @Test
    public void translationsKeepTheirKeys() throws Exception {
        int checked = 0;
        for (String line : Sources.i18n().split("\n")) {
            String[] c = line.split("\t", -1);
            if (!c[0].matches("(?s)(OK|Hold OK|Hold ▲|BACK|[◀▶▲▼ ]+|OK or BACK)  \\S.*")) continue;
            checked++;
            for (int i = 1; i < c.length; i++) {
                List<String[]> en = KeyHints.parse(c[0]), tr = KeyHints.parse(c[i]);
                assertEquals(c[i], en.size(), tr.size());
                for (String[] item : tr) assertNotNull(c[i], item[0]);
            }
        }
        assertTrue("hints found: " + checked, checked >= 17);
    }

    /** Several hints make one line, in their order; one that's null (nothing to say just now) is left out. */
    @Test
    public void severalHintsInARowAndNoneForNull() throws Exception {
        List<String[]> both = KeyHints.items("OK  pause  ·  Hold OK  options", "Hold ▲  Dismiss pinned message");
        assertEquals(3, both.size());
        assertArrayEquals(new String[]{"OK", "pause"}, both.get(0));
        assertArrayEquals(new String[]{"Hold ▲", "Dismiss pinned message"}, both.get(2));
        List<String[]> one = KeyHints.items("OK  pause  ·  Hold OK  options", null);
        assertEquals(2, one.size());
        assertArrayEquals(new String[]{"Hold OK", "options"}, one.get(1));
        assertEquals(0, KeyHints.items((String) null).size());
        assertTrue(Sources.method(Sources.main("KeyHints"), "    static CharSequence of(String... texts) {").contains("for (String[] item : items(texts)) {"));
    }
}

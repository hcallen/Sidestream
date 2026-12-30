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
        assertArrayEquals(new String[]{"◀ ▶", "Move"}, p.get(1));
        assertArrayEquals(new String[]{"Hold OK", "Options"}, p.get(2));
        assertArrayEquals(new String[]{"◀ or BACK", "Close"}, p.get(3));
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
        assertArrayEquals(new String[]{"OK", "Pause"}, both.get(0));
        assertArrayEquals(new String[]{"Hold ▲", "Dismiss pinned message"}, both.get(2));
        List<String[]> one = KeyHints.items("OK  pause  ·  Hold OK  options", null);
        assertEquals(2, one.size());
        assertArrayEquals(new String[]{"Hold OK", "Options"}, one.get(1));
        assertEquals(0, KeyHints.items((String) null).size());
        assertTrue(Sources.method(Sources.main("KeyHints"), "    static CharSequence of(String... texts) {").contains("for (String[] item : items(texts)) {"));
    }

    /** What a key does, and what an empty box suggests, start with a capital in every language that has them (owner, 2026-12-29). */
    @Test
    public void hintsStartWithACapital() throws Exception {
        assertEquals("Ändern", KeyHints.parse("OK  ändern").get(0)[1]);
        assertEquals("Выбрать", KeyHints.parse("OK  выбрать").get(0)[1]);
        assertEquals("选择", KeyHints.parse("OK  选择").get(0)[1]);
        java.util.Set<String> boxes = new java.util.TreeSet<>(java.util.Arrays.asList("Username, Username", "ChannelName, ChannelName", "Game or category, another one", NameList.HIDDEN.hint, NameList.WORDS.hint));
        java.util.regex.Pattern given = java.util.regex.Pattern.compile("(?:setHint\\(I18n\\.t\\(|\\.(?:search|entry)\\((?:WebAccess\\.words\\()?)\"([^\"]+)\"(?:, \"([^\"]+)\")?|placeholder='\\{\\{[a-z]:([^}|]+)");
        for (java.io.File f : Sources.mainFiles()) {
            java.util.regex.Matcher m = given.matcher(Sources.main(f.getName()));
            while (m.find()) for (int g = 1; g <= 3; g++) if (m.group(g) != null) boxes.add(m.group(g));
        }
        assertTrue("found " + boxes, boxes.containsAll(java.util.Arrays.asList("Search any streamer…", "Search streamers or categories…", "New group name", "Name (optional)", "Search channels, categories, or topics", "One per line…")));
        int seen = 0;
        for (String row : (Sources.i18n() + "\n" + Sources.asset("i18n-web.tsv")).split("\n")) {
            String[] c = row.split("\t", -1);
            if (!boxes.contains(c[0])) continue;
            seen++;
            for (String said : c) assertFalse(said, Character.isLowerCase(said.codePointAt(0)));
        }
        assertEquals("a row for each of " + boxes, boxes.size(), seen);
        for (String src : new String[]{"SettingsActivity", "WebPage"})
            assertFalse(src, java.util.regex.Pattern.compile("\"@?[a-z]+, @?[a-z]+\"").matcher(Sources.main(src)).find());
    }

    private static List<String> named(String text) {
        List<String> out = new java.util.ArrayList<>();
        for (int[] at : KeyHints.named(text)) out.add(text.substring(at[0], at[1]));
        return out;
    }

    /**
     * Owner, 2026-12-29: "find all the references to buttons in the settings descriptions and update to icons so it's
     * uniform with the hints". Every description naming a key does so in every language, on the TV and the website.
     */
    @Test public void aDescriptionsKeysAreDrawnAsTheHintsDrawThem() throws Exception {
        assertEquals(java.util.Arrays.asList("◀", "▶"), named(SettingsActivity.note("seekStep")));
        assertEquals(java.util.Arrays.asList("OK", "▲"), named("Press OK or ▲ to search"));
        assertEquals(java.util.Arrays.asList("OK"), named("长按OK查看"));
        assertEquals("a path, and words that only hold the letters", 0, named("Unhide in Settings ▶ Services. BOOKS, Okay, ok").size());

        List<String> texts = new java.util.ArrayList<>(java.util.Arrays.asList("Settings ▶ Twitch", "长按OK查看", "Press OK or ▲"));
        List<String> describe = new java.util.ArrayList<>();
        for (String[] t : SettingsActivity.TEXT.values()) if (t[1] != null && !named(t[1]).isEmpty()) describe.add(t[1]);
        describe.add(SettingsActivity.HIDDEN_CHANNELS);
        describe.add("%s. OK on one opens it or unfollows it.");
        describe.add("%s. OK on one lists its live streams, puts it in groups, or unfollows it.");
        describe.add("Use your phone or computer. Press OK to see how");
        assertTrue(describe.toString(), describe.size() >= 6);
        for (String en : describe) {
            String row = null;
            for (String line : Sources.i18n().split("\n")) if (line.startsWith(en + "\t")) row = line;
            assertTrue(en, row != null);
            java.util.Set<String> keys = new java.util.TreeSet<>(named(en));
            assertTrue(en, !keys.isEmpty());
            for (String text : row.split("\t")) {
                assertEquals(text, keys, new java.util.TreeSet<>(named(text)));
                texts.add(text);
            }
        }
        org.json.JSONArray found = new org.json.JSONArray();
        for (String t : texts) found.put(new org.json.JSONArray(named(t)));
        EmbedTest.runScript("/key-names.js", Sources.page(), new org.json.JSONArray(texts).toString(), found.toString());

        String settings = Sources.main("SettingsActivity");
        assertTrue(Sources.method(settings, "    private TextView small(String note) {").contains("small.setText(KeyHints.inText("));
        assertTrue(Sources.method(settings, "    private TextView under(TextView line) {").contains("line.setText(KeyHints.inText(line.getText()));"));
        assertEquals("the count under Following, drawn again as it changes", 2, Sources.count(settings, "Ui.setText(followCount, KeyHints.inText(followSaid("));
        assertEquals("on the page, every note", 0, Sources.count(Sources.main("WebPage"), "esc(it.note"));
    }
}

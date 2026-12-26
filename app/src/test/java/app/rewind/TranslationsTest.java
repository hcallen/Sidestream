package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.After;
import org.junit.Test;

/**
 * Every text the app shows is in all its languages: English plus 12 translations, each said once, each one used.
 * The checks read the code's own texts ("…" as written) and ask I18n itself whether it finds a row for them, so
 * they follow its rules (a mark before the words, " (3)" or "…" after them) without a copy of those rules here.
 */
public class TranslationsTest {
    private static String[] rows() throws Exception {
        return Sources.i18n().split("\n");
    }

    private static Set<String> keys() throws Exception {
        Set<String> keys = new HashSet<>();
        for (String row : rows()) if (!row.isEmpty() && !row.startsWith("#")) keys.add(row.split("\t", -1)[0]);
        return keys;
    }

    @After
    public void backToEnglish() {
        I18n.use(Collections.emptyMap(), "en");
    }

    // ---------------- the table itself ----------------

    @Test
    public void everyRowIsCompleteAndSaidOnce() throws Exception {
        Set<String> keys = new HashSet<>();
        for (String row : rows()) {
            if (row.isEmpty() || row.startsWith("#")) continue; // the header says which language is which
            String[] cols = row.split("\t", -1);
            assertEquals(row, 13, cols.length);
            for (int i = 1; i < cols.length; i++) assertFalse("missing translation " + i + ": " + cols[0], cols[i].trim().isEmpty());
            assertTrue("said twice: " + cols[0], keys.add(cols[0]));
        }
    }

    /** A name or number goes in where the English has it: each language keeps as many %s and %d ("%2$s" counts too). */
    @Test
    public void everyLanguageKeepsTheBlanks() throws Exception {
        StringBuilder wrong = new StringBuilder();
        for (String row : rows()) {
            if (row.isEmpty() || row.startsWith("#")) continue;
            String[] cols = row.split("\t", -1);
            for (int i = 1; i < cols.length; i++)
                if (!blanks(cols[i]).equals(blanks(cols[0]))) wrong.append(cols[0]).append(" [").append(i).append("]\n");
        }
        assertEquals("", wrong.toString());
        assertEquals("ds", blanks("%s of %d"));
        assertEquals("ds", blanks("%2$d / %1$s"));
    }

    private static String blanks(String text) {
        Matcher m = Pattern.compile("%(?:\\d\\$)?([sd])").matcher(text);
        List<String> kinds = new ArrayList<>();
        while (m.find()) kinds.add(m.group(1));
        Collections.sort(kinds);
        return String.join("", kinds);
    }

    @Test
    public void newTextIsTranslated() throws Exception {
        Set<String> keys = keys();
        for (String key : new String[]{"Chat options", "Position & size", "Background", "Badges", "Filters", "Manage chat settings", "Prime", "Tier %s",
                "Upgraded from Prime", "Continued a gifted sub", "1 Bit", "1 Kick", "Raided with 1 viewer", "Hosted with 1 viewer", "Support earnings", "Total",
                "Portions are muted due to copyright", "Resume at %s", "Remove from recent searches", "Channels you follow",
                "No past streams yet.", "Open line-up", "Signed in as %s", "Transfer from %s?",
                "No live streams on %s right now.", "1 group", "%d groups"})
            assertTrue(key, keys.contains(key));
        assertFalse("no longer used", keys.contains("Play from the beginning"));
        assertFalse("no longer used", keys.contains("Position, size and filters"));
        assertFalse("no longer used", keys.contains("Paid chat total"));
        assertFalse("no longer used", keys.contains("Your week on Sidestream"));
    }

    // ---------------- how I18n finds a row ----------------

    /** The lookup itself, with a small table: the whole text, the words after a mark, the words before a count or mark. */
    @Test
    public void aRowIsFoundAroundMarks() {
        Map<String, String> words = new HashMap<>();
        words.put("Resume", "Reanudar");
        words.put("Groups", "Grupos");
        words.put("Loading", "Cargando");
        words.put("Following ✓", "Siguiendo ✓");
        words.put("Back to %s", "De vuelta a %s");
        words.put("%d groups", "%d grupos");
        I18n.use(words, "es");
        assertEquals("Reanudar", I18n.t("Resume"));
        assertEquals("▶  Reanudar", I18n.t("▶  Resume")); // the mark stays, the words change
        assertEquals("Grupos (3)", I18n.t("Groups (3)"));
        assertEquals("Grupos ›", I18n.t("Groups ›"));
        assertEquals("📁  Grupos ▾", I18n.t("📁  Groups ▾"));
        assertEquals("Cargando…", I18n.t("Loading…"));
        assertEquals("Siguiendo ✓", I18n.t("Following ✓")); // its own row wins over the rule
        assertEquals("De vuelta a Demo", I18n.f("Back to %s", "Demo"));
        assertEquals("3 grupos", I18n.groups(3));
        assertEquals("Back to Demo", I18n.t("Back to Demo")); // glued together first: no row, stays English
        assertEquals("Resume now", I18n.t("Resume now"));
        assertEquals("", I18n.t(""));
        I18n.use(Collections.emptyMap(), "en");
        assertEquals("▶  Resume", I18n.t("▶  Resume"));
        assertEquals("Back to Demo", I18n.f("Back to %s", "Demo"));
    }

    // ---------------- the code's texts ----------------

    /** One "…" in the code: where it is and what it says. */
    private static final class Text {
        final String file, line, said;
        final int lineNo, from;

        Text(String file, int lineNo, String line, int from, String said) {
            this.file = file;
            this.lineNo = lineNo;
            this.line = line;
            this.from = from;
            this.said = said;
        }

        /** The code on its line before it, without spaces at the end. */
        String before() {
            return line.substring(0, from).replaceFirst("\\s+$", "");
        }

        /** Inside the brackets of I18n.t(…), I18n.f(…) or KeyHints.of(…), which translate what they're given. */
        boolean translated() {
            Matcher m = Pattern.compile("I18n\\.[tf]\\(|KeyHints\\.of\\(").matcher(line);
            while (m.find()) if (m.start() < from && closes(line, m.end() - 1) > from) return true;
            return false;
        }

        String at() {
            return file + ":" + lineNo + "  " + said + "\n";
        }
    }

    /** Where the bracket opened at {@code open} closes on this line (its end if it goes on), skipping "…" texts. */
    private static int closes(String line, int open) {
        int depth = 0;
        for (int i = open; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                for (i++; i < line.length() && line.charAt(i) != '"'; i++) if (line.charAt(i) == '\\') i++;
            } else if (c == '(') depth++;
            else if (c == ')' && --depth == 0) return i;
        }
        return line.length();
    }

    /** Every "…" in a source file, as the app would hold it (\" and \n undone). Comments and the phone page's """ blocks aren't code texts. */
    private static List<Text> texts(File f) throws Exception {
        List<Text> out = new ArrayList<>();
        String[] lines = Sources.main(f.getName()).split("\n", -1);
        boolean block = false;
        for (int n = 0; n < lines.length; n++) {
            String line = lines[n], start = line.trim();
            int marks = Sources.count(line, "\"\"\"");
            if (block || marks > 0) {
                if (marks % 2 == 1) block = !block;
                continue;
            }
            if (start.startsWith("//") || start.startsWith("*") || start.startsWith("/*")) continue;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (c == '/' && line.startsWith("//", i)) break;
                if (c == '\'') { // a single character, maybe '"'
                    for (i++; i < line.length() && line.charAt(i) != '\''; i++) if (line.charAt(i) == '\\') i++;
                } else if (c == '"') {
                    int j = i + 1;
                    for (; j < line.length() && line.charAt(j) != '"'; j++) if (line.charAt(j) == '\\') j++;
                    String said = line.substring(i + 1, Math.min(j, line.length()))
                            .replace("\\n", "\n").replace("\\\"", "\"").replace("\\'", "'").replace("\\\\", "\\");
                    out.add(new Text(f.getName(), n + 1, line, i, said));
                    i = j;
                }
            }
        }
        return out;
    }

    private static List<Text> allTexts() throws Exception {
        List<Text> all = new ArrayList<>();
        for (File f : Sources.mainFiles()) all.addAll(texts(f));
        assertTrue("found only " + all.size() + " texts: the reader no longer sees the code's texts", all.size() > 3000);
        return all;
    }

    /** Has letters that are words, once the blanks ("%s", "%.1f") are out. */
    private static String words(String said) {
        return said.replaceAll("%[.\\d$]*[a-z]", "");
    }

    private static boolean hasWord(String said) {
        return Pattern.compile("\\p{L}{2}").matcher(words(said)).find();
    }

    /** Several words ("No past streams yet."), or one that starts a sentence or label and goes on ("Resume at "). */
    private static boolean phrase(String said) {
        return Pattern.compile("[a-z,] [A-Za-z]|^[^A-Za-z]*[A-Z][a-z]+ ").matcher(words(said)).find();
    }

    /** A capital and small letters first, after any mark: "Decline", "✕  Decline". */
    private static boolean label(String said) {
        return Pattern.compile("^[^A-Za-z]*[A-Z][a-z]+").matcher(words(said)).find();
    }

    /** Not words for people: pieces of pages, addresses, patterns, styles, date patterns. */
    private static boolean machine(String said) {
        // an HTTP status line ("502 Bad Gateway") is the protocol's, not something the page shows
        return Pattern.compile("[<>{}=;\\\\]|https?:|^\\^|__|rgba\\(|^[yMdHms:\\- ]+$|^[1-5]\\d\\d [A-Z]").matcher(said).find();
    }

    /** Loads every row as "found", so I18n.t answers with the row it used: its own lookup decides, not a copy of it. */
    private static void markRows() throws Exception {
        Map<String, String> found = new HashMap<>();
        for (String key : keys()) found.put(key, FOUND + key + END);
        I18n.use(found, "es");
    }

    private static final String FOUND = "\u0001", END = "\u0002";

    /** The row I18n uses for this text, or null: also for "Groups (" + n + ")", which reaches it as "Groups (3)". */
    private static String rowFor(String said) {
        String got = I18n.t(said.endsWith(" (") ? said + "1)" : said);
        int from = got.indexOf(FOUND), to = got.indexOf(END);
        return from < 0 || to < from ? null : got.substring(from + 1, to);
    }

    /**
     * Text with a name or number in it is a template ("Back to %s") filled in by I18n.f: text glued together before
     * it's translated ("Back to " + name) never matches a row, so it stays English in every language.
     */
    @Test
    public void namesGoIntoTemplates() throws Exception {
        Pattern glued = Pattern.compile(
                "I18n\\.[tf]\\(\\s*(\"[^\"]*\\p{L}[^\"]*\"\\s*\\+|[^\"(),]+\\+\\s*\"[^\"]*\\p{L})");
        StringBuilder found = new StringBuilder();
        for (File f : Sources.mainFiles()) {
            String[] lines = Sources.main(f.getName()).split("\n", -1);
            for (int n = 0; n < lines.length; n++)
                if (glued.matcher(lines[n]).find()) found.append(f.getName()).append(':').append(n + 1).append(' ');
        }
        assertEquals("", found.toString());
        Set<String> keys = keys();
        for (String key : new String[]{"Back to %s", "Save as \"%s\"", "Line-up: %s", "Synced from %s", "Saved to Watch later: %s",
                "You've watched %s today", "Downloading Sidestream %s…", "Couldn't install the update: %s",
                "The update wasn't installed.", "The update wasn't installed: %s", "%s doesn't seem to be live; trying anyway…",
                "Rumble keeps the last %s of a live stream; starting at the earliest point."})
            assertTrue(key, keys.contains(key));
    }

    /**
     * Every text the code hands to I18n.t or I18n.f has its row, also when it's one of two to choose from
     * (I18n.t(on ? "Shown" : "Hidden")): one without a row shows in English in every language.
     */
    @Test
    public void everyTextInTheCodeHasARow() throws Exception {
        markRows();
        StringBuilder missing = new StringBuilder();
        int seen = 0;
        for (Text t : allTexts()) {
            String before = t.before();
            // I18n's own counted texts ("1 stream", "%d streams") call t(…) and f(…) by their short names.
            boolean own = t.file.equals("I18n.java") && before.matches(".*[ (][tf]\\($");
            if (!hasWord(t.said) || !(own || t.translated())) continue;
            // What another call inside the brackets is given isn't the text shown: e.optBoolean("live"), id.equals("stats").
            if (!own && before.endsWith("(") && !before.matches(".*I18n\\.[tf]\\($")) continue;
            seen++;
            if (rowFor(t.said) == null) missing.append(t.at());
        }
        assertTrue("found only " + seen + " texts: the reader no longer matches the calls", seen > 250);
        assertEquals("", missing.toString());
    }

    /** Files whose English is on purpose: the phone & computer page's own shell and its answers, and tools' plumbing. */
    private static final Set<String> NOT_SCREENS = new HashSet<>(Arrays.asList(
            "WebPage.java", "WebFollows.java", "WebTwitch.java", "PhoneGuard.java", "Http.java", "WebSocketLite.java", "Crashes.java", "I18n.java"));

    /** Lines that don't put their text on the TV: errors for logs and reports (crash reports are in English, like Android's log), answers to the phone page, patterns, row lookups. */
    private static final Pattern NOT_SHOWN = Pattern.compile("throw new|Log\\.[a-z]\\(|Crashes\\.(log|warn|note|state)\\(|send\\(out|Pattern\\.compile\\(|SuppressLint|Exception\\("
            + "|reply = |result\\.set\\(|\\.put\\(\"[a-z_]+\", \"|\\bh\\.put\\(|reopenMenu\\(|focusRow\\(");

    /** A text the code compares or searches with, not one it shows: x.equals("…"), msg.startsWith("…"), case "…". */
    private static final Pattern COMPARED = Pattern.compile("(\\.(equals|equalsIgnoreCase|startsWith|endsWith|contains|replace|replaceFirst|replaceAll|matches|split|indexOf)\\(|\\bcase)$");

    /**
     * English on purpose, each for its reason: answers saving to Watch later that only the phone & computer page shows
     * (the page itself is in English), and the page's own plumbing.
     */
    private static final Set<String> ENGLISH_ANSWERS = new HashSet<>(Arrays.asList(
            // Links: saving to Watch later from the page (the TV's own notice is translated)
            "Paste a video link first.", "Paste a BitChute, Kick, Odysee, Rumble, Twitch or YouTube video link to save to Watch later.",
            "Saved to Watch later: ", "Couldn't save that link (",
            // the page's own words and plumbing
            "built in", "Bad request", "Twitch client secret", " · Android "));

    /** Names, the same in every language (also with a space before what follows: "Sidestream " + the version). */
    private static final Set<String> NAMES = new HashSet<>(Arrays.asList("Sidestream", "Twitch"));

    /** Calls that put what they're given on the screen, translating it themselves (Sheet, Ui.text and what's built on it) or not. */
    private static final Pattern SHOWS = Pattern.compile("new Sheet\\.Row\\(|Row\\.heading\\(|Sheet\\.show\\(|Sheet\\.qr\\("
            + "|\\bUi\\.(text|button|message|row|notice|keys|join|choiceSheet|wideCard|dimOverlay)\\(|\\b(text|button|message|notice|join|choiceSheet)\\("
            + "|toast\\(|\\.setText\\(|\\.setHint\\(|showMessage\\(|\\.note\\(|\\.search\\(|\\.hint\\(|\\.off\\(|\\.begin\\(|\\bsay\\("
            + "|\\b(title|group|toggle|choose|cycle|link|info|row|bool|ints|choice)\\(");

    /** Calls that show exactly what they're given: their text must come translated. */
    private static final Pattern SHOWS_AS_GIVEN = Pattern.compile("Ui\\.notice\\(|\\.setText\\(|\\.setHint\\(|rawText\\(|Toast\\.makeText\\(|\\.begin\\(");

    private static boolean onScreen(Text t, String[] lines) {
        if (NOT_SCREENS.contains(t.file) || machine(t.said) || NOT_SHOWN.matcher(t.line).find() || COMPARED.matcher(t.before()).find()) return false;
        String above = t.lineNo >= 2 ? lines[t.lineNo - 2] : "";
        return above.matches(".*[;{}]\\s*$") || !NOT_SHOWN.matcher(above).find(); // the second line of a call that isn't shown
    }

    /**
     * Texts that never pass through I18n.t as written are still shown: a sheet row's title and subtitle, a sheet's
     * title, a button, a table of settings, a text kept in a variable first. So every phrase in the code has its row
     * (a piece like "Resume at " has none: it's a template, "Resume at %s"), and so does every one-word label handed
     * to a call that shows it. Only the lists above are left in English.
     */
    @Test
    public void everyTextShownHasARow() throws Exception {
        markRows();
        StringBuilder missing = new StringBuilder();
        int phrases = 0, labels = 0;
        for (File f : Sources.mainFiles()) {
            String[] lines = Sources.main(f.getName()).split("\n", -1);
            for (Text t : texts(f)) {
                if (!hasWord(t.said) || !onScreen(t, lines) || ENGLISH_ANSWERS.contains(t.said) || NAMES.contains(t.said.trim())) continue;
                Matcher shows = SHOWS.matcher(t.line);
                boolean phrase = phrase(t.said), label = !phrase && label(t.said) && shows.find() && shows.start() < t.from;
                if (!phrase && !label) continue;
                if (phrase) phrases++;
                else labels++;
                if (rowFor(t.said) == null) missing.append(t.at());
            }
        }
        assertTrue("found only " + phrases + " phrases and " + labels + " labels: the reader no longer sees them", phrases > 700 && labels > 80);
        assertEquals("", missing.toString());
    }

    /** Names, units, codes and protocol words in capitals: the same in every language, or never on the screen. */
    private static final Set<String> CAPITALS = new HashSet<>(Arrays.asList(
            "GB", "MB", "KB", "LBC", "USD", "IRL", "GIF", "API", "UTC", "UTF", "SHA", "WEB", "PT", "VP", "AV", "GET", "POST", "HTTP", "EEE",
            // names of services and kinds in saved data
            "KICK", "RUMBLE", "BROWSE", "CHAT", "OTHER", "UPCOMING", "SHORTS"));

    /** Files whose capitals are codes: chat commands, currencies. */
    private static final Set<String> CODES = new HashSet<>(Arrays.asList("LiveChat.java", "PaidChat.java"));

    /** Texts written in capitals ("FINISHED", "LIVE · ") need a row too: as written, or the row I18n.upper makes them from. */
    @Test
    public void textInCapitalsHasARow() throws Exception {
        markRows();
        StringBuilder missing = new StringBuilder();
        int seen = 0;
        for (Text t : allTexts()) {
            if (CODES.contains(t.file) || NOT_SCREENS.contains(t.file) || machine(t.said) || NOT_SHOWN.matcher(t.line).find()
                    || COMPARED.matcher(t.before()).find() || !Pattern.matches("[^A-Za-z_]*[A-Z]{2,}([ -][A-Z]+)*[^A-Za-z_]*", t.said)) continue;
            String word = t.said.replaceAll("^[^A-Z]+|[^A-Z]+$", "");
            if (CAPITALS.contains(word)) continue;
            seen++;
            if (rowFor(t.said) == null) missing.append(t.at());
        }
        assertTrue("found only " + seen + " texts", seen > 8);
        assertEquals("", missing.toString());
    }

    /** Units written after a number, the same in every language the app has. */
    private static final Set<String> UNITS = new HashSet<>(Arrays.asList("ms", "kbps", "dpi"));

    /** English joined onto a value (count + " saved", time + " behind") can't be translated: it's a template filled in by I18n.f. */
    @Test
    public void noEnglishIsJoinedOntoAValue() throws Exception {
        markRows();
        StringBuilder glued = new StringBuilder();
        int units = 0;
        for (File f : Sources.mainFiles()) {
            String[] lines = Sources.main(f.getName()).split("\n", -1);
            for (Text t : texts(f)) {
                if (!t.before().endsWith("+") || !Pattern.matches(" [a-z]{2,}( [a-z]+)*[ .]?", t.said) || !onScreen(t, lines)) continue;
                if (UNITS.contains(t.said.trim())) units++;
                else if (!t.said.equals(" position")) glued.append(t.at()); // the panels' names with it have their rows, checked below
            }
        }
        assertEquals("", glued.toString());
        assertTrue("found only " + units + " units: the reader no longer sees what's joined on", units > 1);
        for (String panel : new String[]{"Stream health", "Device status"}) assertEquals(panel + " position", rowFor(panel + " position"));
    }

    /** The player's own words over the video, in the menu's language. */
    @Test
    public void thePlayersStateIsTranslated() throws Exception {
        I18n.use(I18n.parse(Sources.i18n().getBytes(java.nio.charset.StandardCharsets.UTF_8), 0), "es");
        assertEquals("EN DIRECTO · 1:05 por detrás", SeekBar.behind(65_000));
        assertEquals("EN DIRECTO · 0:00 por detrás", SeekBar.behind(-5_000));
        assertEquals("FINALIZADO", I18n.upper("Finished"));
        assertEquals("ANUNCIO", I18n.upper("Ad"));
        assertEquals("CARGANDO…", I18n.upper("Loading…"));
        I18n.use(I18n.parse(Sources.i18n().getBytes(java.nio.charset.StandardCharsets.UTF_8), 2), "de");
        assertEquals("45 Min.", I18n.span(45));
        assertEquals("2 Std.", I18n.span(120));
        assertEquals("1 Std. 9 Min.", I18n.span(69));
        I18n.use(Collections.emptyMap(), "en");
        assertEquals("LIVE · 1:05 behind", SeekBar.behind(65_000));
        assertEquals("1 h 9 min", I18n.span(69));
        assertEquals("▶▶ 0:30", SeekBar.seeking(60_000, 90_000));
        assertEquals("◀◀ 0:30", SeekBar.seeking(90_000, 60_000));
    }

    /** What's left in English on purpose is still there: a list entry nothing says any more is taken out, so the list stays short and true. */
    @Test
    public void theEnglishListsAreStillNeeded() throws Exception {
        Set<String> said = new HashSet<>();
        for (Text t : allTexts()) said.add(t.said);
        for (String s : ENGLISH_ANSWERS) assertTrue("no longer in the code: " + s, said.contains(s));
        for (String s : NAMES) assertTrue("no longer in the code: " + s, said.contains(s));
    }

    /**
     * Ui.notice, setText, setHint, rawText, a toast and the pill show exactly what they're given, so a text written
     * straight into them ("Saved") would stay English even with a row: it goes through I18n.t or I18n.f first.
     */
    @Test
    public void textShownAsGivenIsTranslatedFirst() throws Exception {
        StringBuilder raw = new StringBuilder();
        int seen = 0;
        for (File f : Sources.mainFiles()) {
            String[] lines = Sources.main(f.getName()).split("\n", -1);
            for (Text t : texts(f)) {
                Matcher shows = SHOWS_AS_GIVEN.matcher(t.line);
                if (!shows.find() || shows.start() > t.from || !hasWord(t.said) || !onScreen(t, lines)) continue;
                if (!phrase(t.said) && !label(t.said)) continue; // "channel", "import": the pill's own keys
                if (ENGLISH_ANSWERS.contains(t.said) || NAMES.contains(t.said.trim())) continue;
                seen++;
                if (!t.translated()) raw.append(t.at());
            }
        }
        assertTrue("found only " + seen + " texts: the reader no longer matches the calls", seen > 60);
        assertEquals("", raw.toString());
    }

    /**
     * Every row is used: some text in the code reaches it, as written, joined ("a" + "b"), or in capitals (a sheet's
     * section headings). A row nothing reaches is an old wording, and usually means the new wording has no row.
     */
    @Test
    public void everyRowHasACaller() throws Exception {
        markRows();
        Set<String> used = new HashSet<>();
        Text last = null;
        for (Text t : allTexts()) {
            use(used, t.said);
            if (last != null && last.file.equals(t.file) && last.lineNo == t.lineNo
                    && t.line.substring(last.from, t.from).matches("\"(?:[^\"\\\\]|\\\\.)*\"\\s*\\+\\s*")) use(used, last.said + t.said);
            last = t;
        }
        StringBuilder unused = new StringBuilder();
        for (String key : keys()) if (!used.contains(key)) unused.append(key).append('\n');
        assertEquals("", unused.toString());
    }

    private static void use(Set<String> used, String said) {
        for (String form : new String[]{said, said.toUpperCase(java.util.Locale.ROOT)}) {
            String row = rowFor(form);
            if (row != null) used.add(row);
        }
    }
}

package app.rewind;

import android.content.Context;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Menu language, the same set as WorldTV. Text is written in English in the code and translated where it
 * reaches the screen (Ui.text, sheets, settings rows); anything without a translation stays English.
 * Translations live in assets/i18n.tsv: the English text, then one column per language in {@link #COLUMNS}.
 */
final class I18n {
    /** Setting values, and how each language is shown in the picker (in its own language). */
    static final String[] CODES = {"auto", "en", "es", "fr", "de", "pt", "it", "zh", "ja", "ko", "hi", "vi", "th", "id"};
    static final String[] NAMES = {"TV language", "English", "Español", "Français", "Deutsch", "Português", "Italiano",
            "中文（简体）", "日本語", "한국어", "हिन्दी", "Tiếng Việt", "ไทย", "Bahasa Indonesia"};

    private static final String[] COLUMNS = {"es", "fr", "de", "pt", "it", "zh", "ja", "ko", "hi", "vi", "th", "id"};
    private static final Pattern TAIL = Pattern.compile("^(.*?)( \\(\\d+\\)| ›| ✓| ▾|…)$");
    private static volatile Map<String, String> table = Collections.emptyMap();
    private static volatile Locale locale = Locale.ENGLISH;
    private static volatile int generation;
    private static volatile int column = -1; // the chosen language's place in COLUMNS; -1: English
    private static volatile String chosen = "auto", tvLanguage = "";

    /** "TV language": picks up a change made in the TV's own settings since Sidestream loaded its words. */
    static void followTv(Context c) {
        if ("auto".equals(chosen) && !Locale.getDefault().getLanguage().equals(tvLanguage)) set(c, "auto");
    }

    /** Goes up each time the language changes, so open screens know to redraw. */
    static int generation() {
        return generation;
    }

    /** Loads the chosen language ("auto" follows the TV). */
    static synchronized void set(Context c, String code) {
        chosen = code == null ? "auto" : code;
        tvLanguage = Locale.getDefault().getLanguage();
        String lang = code == null || code.equals("auto") ? Locale.getDefault().getLanguage() : code;
        if (lang.equals("in")) lang = "id"; // Android still reports Indonesian by its old code
        int col = -1;
        for (int i = 0; i < COLUMNS.length; i++) if (COLUMNS[i].equals(lang)) col = i;
        if (col < 0) {
            column = -1;
            table = Collections.emptyMap();
            locale = Locale.ENGLISH;
        } else {
            column = col;
            use(load(c, "i18n.tsv"), lang);
        }
        generation++; // last: whoever sees the new number finds the new words
    }

    /** The chosen language's words out of one of the tables in assets; none for English or a file that can't be read. */
    static Map<String, String> load(Context c, String file) {
        int col = column;
        if (col < 0) return Collections.emptyMap();
        try {
            return parse(asset(c, file), col);
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    /** One of the app's own files, whole. */
    static byte[] asset(Context c, String file) throws java.io.IOException {
        try (java.io.InputStream in = c.getAssets().open(file)) {
            java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream(Math.max(1 << 14, in.available()));
            byte[] buf = new byte[1 << 14];
            for (int n; (n = in.read(buf)) > 0; ) all.write(buf, 0, n);
            return all.toByteArray();
        }
    }

    /** The menus are in English, as the code has them: nothing to look up. */
    static boolean english() {
        return table.isEmpty();
    }

    /** The words and the locale that go with them (numbers, dates, capitals). */
    static void use(Map<String, String> words, String lang) {
        table = words;
        locale = lang.equals("zh") ? Locale.SIMPLIFIED_CHINESE : new Locale(lang);
    }

    /**
     * One language out of the file: English → column {@code col} of {@link #COLUMNS}. The file holds every language,
     * so only the English text and the one wanted column of each line are made into text; the rest is stepped over
     * as bytes (a tab or line end is never part of another character in UTF-8). Empty cells keep the English.
     */
    static Map<String, String> parse(byte[] tsv, int col) {
        Map<String, String> m = new HashMap<>(2048);
        int n = tsv.length, at = 0;
        while (at < n) {
            int end = at;
            while (end < n && tsv[end] != '\n') end++;
            int stop = end > at && tsv[end - 1] == '\r' ? end - 1 : end; // the line without its ending
            if (stop > at && tsv[at] != '#') {
                int keyEnd = at;
                while (keyEnd < stop && tsv[keyEnd] != '\t') keyEnd++;
                int from = keyEnd + 1;
                for (int skip = col; skip > 0 && from <= stop; skip--) { // past the columns before it
                    while (from < stop && tsv[from] != '\t') from++;
                    from++;
                }
                if (from < stop) {
                    int to = from;
                    while (to < stop && tsv[to] != '\t') to++;
                    if (to > from) m.put(new String(tsv, at, keyEnd - at, StandardCharsets.UTF_8), new String(tsv, from, to - from, StandardCharsets.UTF_8));
                }
            }
            at = end + 1;
        }
        return m;
    }

    /** A heading in capitals: translated first (the table holds the text as written), then by the menu language's rules. */
    static String upper(String en) {
        String t = t(en);
        return t == null ? "" : t.toUpperCase(locale);
    }

    static Locale locale() {
        return locale;
    }

    /** The code saved in settings, shown in the picker as its name. */
    static String name(String code) {
        for (int i = 0; i < CODES.length; i++) if (CODES[i].equals(code)) return NAMES[i];
        return NAMES[0];
    }

    /** Names after each other, parted as the TV's language does; each is in that language already. */
    static String list(java.util.List<String> names) {
        String lang = locale.getLanguage();
        return String.join(lang.equals("zh") || lang.equals("ja") ? "、" : ", ", names);
    }

    /** Names in a sentence, the last joined with the TV's language's "and" ("Kick, Rumble, and YouTube"): each is in that language already. */
    static String and(java.util.List<String> names) {
        int n = names.size();
        if (n < 2) return list(names);
        String lang = locale.getLanguage(), first = list(names.subList(0, n - 1)), last = names.get(n - 1);
        switch (lang) {
            case "es": return first + " y " + last;
            case "fr": return first + " et " + last;
            case "de": return first + " und " + last;
            case "pt":
            case "it": return first + " e " + last;
            case "zh": return first + "和" + last;
            case "ja": return list(names);
            case "ko": return first + " 및 " + last;
            case "hi": return first + " और " + last;
            case "vi": return first + " và " + last;
            case "th": return first + " และ " + last;
            case "in": // Java's older code for Indonesian
            case "id": return first + (n > 2 ? ", dan " : " dan ") + last;
            default: return first + (n > 2 ? ", and " : " and ") + last;
        }
    }

    /**
     * Pieces of information after each other as sentences, never with a dot between (owner, 2026-12-29); each is in the
     * TV's language already, and empty ones are left out.
     */
    static String sentences(String... parts) {
        return sentencesIn(locale.getLanguage(), parts);
    }

    /** Something to do, already in the TV's language ("Clear cache"), as the question before it's done, with that language's marks. */
    static String asked(String todo) {
        switch (locale.getLanguage()) {
            case "es": return "¿" + todo + "?";
            case "fr": return todo + "\u00a0?";
            case "zh":
            case "ja": return todo + "？";
            case "th": return todo + "หรือไม่";
            default: return todo + "?";
        }
    }

    static String sentencesIn(String lang, String... parts) {
        boolean wide = lang.equals("zh") || lang.equals("ja");
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            if (b.length() > 0) {
                if (".!?…。！？।".indexOf(b.charAt(b.length() - 1)) < 0) b.append(wide ? "。" : lang.equals("hi") ? "।" : lang.equals("th") ? "" : ".");
                if (!wide) b.append(' ');
            }
            int first = p.offsetByCodePoints(0, 1);
            b.append(b.length() == 0 ? p.substring(0, first) : p.substring(0, first).toUpperCase(Locale.ROOT)).append(p.substring(first));
        }
        return b.toString();
    }

    /** Translates text for the screen: whole text, or the words after an emoji, or before " (3)", " ›" and " ✓". */
    static String t(String en) {
        return t(en, table);
    }

    /** The same rules with another table ({@link WebWords}). */
    static String t(String en, Map<String, String> m) {
        if (en == null || m.isEmpty() || en.isEmpty()) return en;
        String r = m.get(en);
        if (r != null) return r;
        int i = 0;
        while (i < en.length() && !Character.isLetter(en.codePointAt(i))) i += Character.charCount(en.codePointAt(i));
        if (i > 0 && i < en.length()) {
            r = m.get(en.substring(i));
            if (r != null) return en.substring(0, i) + r;
        }
        Matcher x = TAIL.matcher(en);
        if (x.matches() && !x.group(1).isEmpty()) {
            String b = t(x.group(1), m);
            if (!b.equals(x.group(1))) return b + x.group(2);
        }
        return en;
    }

    /** Translates a template, then fills in its %s / %d (numbers stay plain digits). */
    static String f(String en, Object... args) {
        return fill(t(en), en, args);
    }

    /** {@code said}, the translation of {@code en}, with its %s / %d filled in; the English if it can't be. */
    static String fill(String said, String en, Object... args) {
        try {
            return String.format(Locale.ROOT, said, args);
        } catch (Exception e) {
            return String.format(Locale.ROOT, en, args);
        }
    }

    /** "1 stream" / "12 streams". */
    static String streams(int n) {
        return n == 1 ? t("1 stream") : f("%d streams", n);
    }

    /** "1 day" / "3 days". */
    static String days(int n) {
        return n == 1 ? t("1 day") : f("%d days", n);
    }

    /** "1 bookmark" / "4 bookmarks". */
    static String bookmarks(int n) {
        return n == 1 ? t("1 bookmark") : f("%d bookmarks", n);
    }

    /** "1 search" / "5 searches". */
    static String searches(int n) {
        return n == 1 ? t("1 search") : f("%d searches", n);
    }

    /** A count in its one or its many form ("1 clip", "%d clips"), both as they stand in the list of texts. */
    static String many(int n, String one, String more) {
        return n == 1 ? t(one) : f(more, n);
    }

    /** "1 channel" / "12 channels". */
    static String channels(int n) {
        return many(n, "1 channel", "%d channels");
    }

    /** "1 group" / "3 groups". */
    static String groups(int n) {
        return many(n, "1 group", "%d groups");
    }

    /** "45 min" / "2 h" / "1 h 9 min". */
    static String span(long min) {
        return min < 60 ? f("%d min", min) : min % 60 == 0 ? f("%d h", min / 60) : f("%d h %d min", min / 60, min % 60);
    }

    static CharSequence t(CharSequence s) {
        return s instanceof String ? t((String) s) : s;
    }
}

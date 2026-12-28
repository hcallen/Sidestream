package app.rewind;

import java.util.Collection;
import java.util.Locale;

/**
 * The words and phrases a viewer highlights in chat ({@link NameList#WORDS}): how they are saved, and whether a
 * message has one. Asked for every chat line, so a line is made ready once ({@link #plain}) and then only searched.
 */
final class ChatWords {
    private ChatWords() {
    }

    /** The longest entry kept. */
    static final int LONGEST = 40;

    /** What is typed as it's saved: {@link #plain}, cut to {@link #LONGEST}; empty: nothing typed. */
    static String entry(String typed) {
        String p = plain(typed);
        if (p.length() <= LONGEST) return p;
        return p.substring(0, Character.isHighSurrogate(p.charAt(LONGEST - 1)) ? LONGEST - 1 : LONGEST).trim(); // never half an emoji
    }

    /**
     * A message's words, or an entry, as the two are compared: lower case, with one space for each run of spaces and
     * commas (commas part the saved entries), none at the ends.
     */
    static String plain(String text) {
        if (text == null) return "";
        String s = text.toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(s.length());
        boolean gap = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ',' || Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                gap = true;
                continue;
            }
            if (gap && b.length() > 0) b.append(' ');
            gap = false;
            b.append(c);
        }
        return b.toString();
    }

    /** Whether {@code said} (as {@link #plain} gives it) has one of {@code words} (saved entries) as a whole word or phrase. */
    static boolean has(String said, Collection<String> words) {
        if (words.isEmpty() || said == null || said.isEmpty()) return false;
        for (String w : words)
            for (int at = said.indexOf(w); at >= 0; at = said.indexOf(w, at + 1)) {
                int end = at + w.length();
                if ((at == 0 || parted(said.codePointBefore(at), w.codePointAt(0)))
                        && (end == said.length() || parted(w.codePointBefore(w.length()), said.codePointAt(end)))) return true;
            }
        return false;
    }

    /** Whether a word can end between two characters: one of them isn't part of a word, or is of a script written without spaces. */
    private static boolean parted(int before, int after) {
        return !inWord(before) || !inWord(after) || unspaced(before) || unspaced(after);
    }

    /** Letters, digits, "_" and the marks written on letters (Hindi's vowels); not an emoji's variation selector, which is a mark too. */
    private static boolean inWord(int c) {
        if (Character.isLetterOrDigit(c) || c == '_') return true;
        int type = Character.getType(c);
        return (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK) && !(c >= 0xFE00 && c <= 0xFE0F);
    }

    /** Whether words run on without spaces in the script {@code c} is of. */
    private static boolean unspaced(int c) {
        if (c < 0x0E00) return false; // Latin, Cyrillic, Arabic, Hindi…: most lines
        if (c == 0x30FC || c == 0xFF70) return true; // the long vowel mark of both Japanese scripts
        switch (Character.UnicodeScript.of(c)) {
            case HAN: case HIRAGANA: case KATAKANA: case HANGUL: case THAI: case LAO: case KHMER: case MYANMAR:
                return true;
            default:
                return false;
        }
    }
}

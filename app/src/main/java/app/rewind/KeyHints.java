package app.rewind;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The lines that say what the remote's keys do: each key in bold white before a grey description, with no box around it
 * (owner, 2026-12-31). Written as "OK  choose  ·  BACK  close": two spaces after the key.
 * What a key does is always shown with a capital, in every language (owner, 2026-12-29).
 */
final class KeyHints {
    private static final int KEY = 0xFFF0F3F6; // the key's name is as bright as a title

    private KeyHints() {
    }

    /** A line of hints, each translated, with their keys marked; one that's null is left out. */
    static CharSequence of(String... texts) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        for (String[] item : items(texts)) {
            if (b.length() > 0) b.append("      "); // wide enough to tell one hint from the next
            if (item[0] != null) {
                int at = b.length();
                b.append(item[0].replace(' ', '\u00a0')); // "Hold OK" stays on one line
                mark(b, at, b.length());
                b.append("  "); // a line never breaks between a key and what it does
            }
            b.append(item[1]);
        }
        return b;
    }

    /** The {key, description} pairs of several hints in a row, each translated; a hint that's null is left out. */
    static List<String[]> items(String... texts) {
        List<String[]> out = new ArrayList<>();
        for (String text : texts) if (text != null) out.addAll(parse(I18n.t(text)));
        return out;
    }

    /** The {key, description} pairs in a text; the key is null for a plain remark. */
    static List<String[]> parse(String text) {
        List<String[]> out = new ArrayList<>();
        for (String part : text.trim().split("\\s+·\\s+|\\s{3,}")) {
            int gap = part.indexOf("  ");
            out.add(gap > 0 ? new String[]{part.substring(0, gap), capital(part.substring(gap).trim())} : new String[]{null, capital(part)});
        }
        return out;
    }

    // Not the OK inside another word; Chinese and Japanese write it with no space around it.
    private static final Pattern NAMED = Pattern.compile("(?<![A-Za-z])OK(?![A-Za-z])|[◀▲▼]"), NAMED_OR_RIGHT = Pattern.compile(NAMED.pattern() + "|▶");

    /** Where a sentence names a key, as {start, end}. A ▶ is one only beside a ◀: elsewhere it's a path ("Settings ▶ Twitch"). */
    static List<int[]> named(CharSequence text) {
        List<int[]> out = new ArrayList<>();
        Matcher m = (text.toString().indexOf('◀') >= 0 ? NAMED_OR_RIGHT : NAMED).matcher(text);
        while (m.find()) out.add(new int[]{m.start(), m.end()});
        return out;
    }

    /** A sentence (a setting's description) with the keys it names marked as the hints mark them (owner, 2026-12-29). */
    static CharSequence inText(CharSequence text) {
        List<int[]> keys = named(text);
        if (keys.isEmpty()) return text;
        SpannableStringBuilder b = new SpannableStringBuilder(text);
        for (int[] k : keys) mark(b, k[0], k[1]);
        return b;
    }

    /** A key's name, in a hint or a sentence. Its triangles are lined up by {@link TriText}, as everywhere. */
    private static void mark(SpannableStringBuilder b, int from, int to) {
        b.setSpan(new StyleSpan(Typeface.BOLD), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(new ForegroundColorSpan(KEY), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    static String capital(String text) {
        if (text.isEmpty()) return text;
        int first = text.codePointAt(0);
        return new StringBuilder().appendCodePoint(Character.toUpperCase(first)).append(text, Character.charCount(first), text.length()).toString();
    }
}

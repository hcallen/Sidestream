package app.rewind;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ReplacementSpan;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The lines that say what the remote's keys do, as in WorldTV: each key is drawn as a small keycap, so it can't be
 * mistaken for part of its description. Written as "OK  choose  ·  BACK  close": two spaces after the key.
 * What a key does is always shown with a capital, in every language (owner, 2026-12-29).
 */
final class KeyHints {
    private static final int CAP = 0x2EFFFFFF, KEY = 0xFFF0F3F6; // the key's name is as bright as a title

    private KeyHints() {
    }

    /** A line of hints, each translated, with their keys as keycaps; one that's null is left out. */
    static CharSequence of(String... texts) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        for (String[] item : items(texts)) {
            if (b.length() > 0) b.append("    ");
            if (item[0] != null) {
                int at = b.length();
                b.append(item[0]);
                b.setSpan(new Keycap(item[0]), at, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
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

    /** A sentence (a setting's description) with the keys it names drawn as the hints draw them (owner, 2026-12-29). */
    static CharSequence inText(CharSequence text) {
        List<int[]> keys = named(text);
        if (keys.isEmpty()) return text;
        SpannableStringBuilder b = new SpannableStringBuilder(text);
        for (int[] k : keys) b.setSpan(new Keycap(text.subSequence(k[0], k[1]).toString()), k[0], k[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    static String capital(String text) {
        if (text.isEmpty()) return text;
        int first = text.codePointAt(0);
        return new StringBuilder().appendCodePoint(Character.toUpperCase(first)).append(text, Character.charCount(first), text.length()).toString();
    }

    /** One key. Its name, triangles included, sits in the middle of the cap both ways, whatever the TV's font. */
    static final class Keycap extends ReplacementSpan {
        private static final Rect INK = new Rect();
        private final RectF box = new RectF();
        /** Kept here: in a line cut short with "…", Android hands {@link #draw} placeholders instead of the text. */
        private final String key;

        Keycap(String key) {
            this.key = key;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) {
                paint.getFontMetricsInt(fm);
                int room = Math.round(paint.getTextSize() * 0.16f);
                fm.ascent -= room;
                fm.top = Math.min(fm.top, fm.ascent);
                fm.descent += room;
                fm.bottom = Math.max(fm.bottom, fm.descent);
            }
            Typeface before = paint.getTypeface();
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            float width = paint.measureText(key) + paint.getTextSize();
            paint.setTypeface(before);
            return Math.round(width);
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            int color = paint.getColor();
            Typeface before = paint.getTypeface();
            float size = paint.getTextSize();
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            float width = paint.measureText(key) + size;
            paint.getTextBounds("H", 0, 1, INK);
            float middle = y + INK.exactCenterY(), half = size * 0.62f;
            box.set(x, middle - half, x + width, middle + half);
            paint.setColor(CAP);
            canvas.drawRoundRect(box, size * 0.35f, size * 0.35f, paint);
            paint.setColor(KEY);
            float at = x + size / 2;
            for (int from = 0, n = key.length(); from < n; ) {
                int to = from + 1;
                boolean tri = TriText.isTri(key.charAt(from));
                while (!tri && to < n && !TriText.isTri(key.charAt(to))) to++;
                float advance = paint.measureText(key, from, to), dx = 0, dy = 0;
                if (tri) { // fonts draw triangles off to one side and low: the shape itself is centred
                    paint.getTextBounds(key, from, to, INK);
                    dx = advance / 2 - INK.exactCenterX();
                    dy = middle - y - INK.exactCenterY();
                }
                canvas.drawText(key, from, to, at + dx, y + dy, paint);
                at += advance;
                from = to;
            }
            paint.setTypeface(before);
            paint.setColor(color);
        }
    }
}

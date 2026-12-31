package app.rewind;

import android.content.Context;
import android.graphics.Rect;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.MetricAffectingSpan;
import android.util.AttributeSet;
import android.widget.TextView;

/**
 * A TextView that lines up ◀ ▶ ▲ ▼ with the text beside them: each triangle is moved so its middle sits at the
 * middle of the capital letters, whatever the TV's font. (Fonts put these triangles lower, on the small letters.)
 * It also draws the icons that stand among words ({@link Icons#inText}).
 */
class TriText extends TextView {
    TriText(Context c) { super(c); }
    TriText(Context c, AttributeSet a) { super(c, a); }

    @Override public void setText(CharSequence text, BufferType type) {
        super.setText(centred(text), type);
    }

    static boolean isTri(char ch) { return ch == '▶' || ch == '◀' || ch == '▲' || ch == '▼'; }

    /** The text with every triangle centred and every icon drawn; the same text when there's nothing (more) to do. Part of it may be done already. */
    static CharSequence centred(CharSequence s) {
        if (s == null) return null;
        SpannableString out = null;
        for (int i = 0, n = s.length(); i < n; i++) {
            char ch = s.charAt(i);
            String icon = Icons.inText(ch);
            if (icon == null && !(isTri(ch) && !emoji(s, i)) || done(s, i)) continue;
            if (out == null) out = new SpannableString(s);
            out.setSpan(icon != null ? new Icons.InText(icon) : new Centre(ch), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out == null ? s : out;
    }

    private static boolean done(CharSequence s, int i) {
        return s instanceof Spanned && (((Spanned) s).getSpans(i, i + 1, Centre.class).length > 0 || ((Spanned) s).getSpans(i, i + 1, Icons.InText.class).length > 0);
    }

    /** "▶️" (with the emoji selector) is a picture, drawn as it is. */
    private static boolean emoji(CharSequence s, int i) {
        return i + 1 < s.length() && s.charAt(i + 1) == '\uFE0F';
    }

    /** Moves one triangle up (or down) by the gap between its middle and the capitals' middle. */
    private static final class Centre extends MetricAffectingSpan {
        private final String glyph;
        private final Rect cap = new Rect(), tri = new Rect();
        private float forSize = -1;
        private android.graphics.Typeface forFace;
        private int shift;

        Centre(char c) { glyph = String.valueOf(c); }

        @Override public void updateDrawState(TextPaint tp) {
            if (tp.getTextSize() != forSize || tp.getTypeface() != forFace) {
                tp.getTextBounds("H", 0, 1, cap);
                tp.getTextBounds(glyph, 0, 1, tri);
                shift = Math.round((cap.top + cap.bottom) / 2f - (tri.top + tri.bottom) / 2f);
                forSize = tp.getTextSize();
                forFace = tp.getTypeface();
            }
            tp.baselineShift += shift;
        }

        @Override public void updateMeasureState(TextPaint tp) { }
    }
}

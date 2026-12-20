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

    /** The text with every triangle centred and every icon drawn; the same text when there's none. */
    static CharSequence centred(CharSequence s) {
        if (s == null) return null;
        int n = s.length(), first = -1;
        if (s instanceof Spanned && ((Spanned) s).getSpans(0, n, Centre.class).length + ((Spanned) s).getSpans(0, n, Icons.InText.class).length > 0) return s; // already done
        for (int i = 0; i < n && first < 0; i++) if (isTri(s.charAt(i)) && !emoji(s, i) || Icons.inText(s.charAt(i)) != null) first = i;
        if (first < 0) return s;
        SpannableString out = new SpannableString(s);
        for (int i = first; i < n; i++) {
            String icon = Icons.inText(s.charAt(i));
            if (icon != null) out.setSpan(new Icons.InText(icon), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            else if (isTri(s.charAt(i)) && !emoji(s, i) && out.getSpans(i, i + 1, KeyHints.Keycap.class).length == 0) // a keycap centres its own
                out.setSpan(new Centre(s.charAt(i)), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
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

package app.rewind;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;

/**
 * A column of chat lines stacked from the bottom: the newest line always gets its full height, and once the
 * column is full the oldest lines go off the top. (A plain bottom-gravity LinearLayout squeezes the newest
 * lines into whatever height is left, which cut the latest message off.) In a top corner they start at the top
 * instead, until the column is full.
 */
class ChatLines extends LinearLayout {
    ChatLines(Context c) {
        super(c);
        setOrientation(VERTICAL);
        setClipToPadding(false); // older lines run off the very top, not a margin below it
    }

    /**
     * Drops the oldest lines past {@code shown} visible ones. Filtered lines (bots, emote-only…) are kept but don't
     * count, so hiding them doesn't leave the top of the column empty; {@code all} limits the lot.
     */
    void trim(int shown, int all) {
        int visible = 0, keep = 0;
        for (int i = getChildCount() - 1; i >= 0 && keep < all && visible < shown; i--) {
            keep++;
            if (getChildAt(i).getVisibility() != GONE) visible++;
        }
        while (getChildCount() > keep) removeViewAt(0);
    }

    // ---------------- multi-view: several streams' chats merged into one ----------------

    /** Where this chat's lines go instead of here (the merged chat), or null; and what marks each one as this stream's. */
    private ChatLines into;
    private CharSequence mark;

    /** Sends the lines from now on to {@code target} (null or this: back here), each starting with {@code mark}. */
    void mergeInto(ChatLines target, CharSequence mark) {
        if (target == this) target = null;
        if (into != target) {
            if (into != null) into.dropLinesOf(this); // they'd stay there, unmarked as gone, until scrolled away
            into = target;
        }
        this.mark = target == null ? null : mark; // a new mark (its picture came) for the lines from now on
    }

    /** Its lines go to the merged chat. */
    boolean merged() {
        return into != null;
    }

    /** Where this chat's lines are now: here, or the merged chat (where only those {@link #owns} are its own). */
    ChatLines lines() {
        return into != null ? into : this;
    }

    /** A line of this chat (in the merged chat, other streams' lines are there too). */
    boolean owns(View line) {
        return into == null ? line.getParent() == this : line.getTag(R.id.chat_owner) == this;
    }

    /** Takes out the lines {@code source} sent here (its chat starts over, or leaves). */
    void dropLinesOf(ChatLines source) {
        for (int i = getChildCount() - 1; i >= 0; i--) if (getChildAt(i).getTag(R.id.chat_owner) == source) removeViewAt(i);
        if (getChildCount() == 0 && note != null) addView(note); // none left: the note again
    }

    /** Clears this chat's lines, here or in the merged chat; {@code keep} (its note) stays here. */
    void startOver(View keep) {
        if (into != null) into.dropLinesOf(this);
        removeAllViews();
        if (keep != null) addView(keep);
    }

    /**
     * What tells the streams apart in the merged chat when a streamer has no picture: the start of each handle, one
     * letter (or digit) where that's enough, more where two start alike ("Ch", "Cl"); the same handle twice gets a number.
     */
    static String[] shortHandles(String[] names) {
        int n = names.length;
        String[] up = new String[n], out = new String[n];
        for (int i = 0; i < n; i++) up[i] = clean(names[i]);
        for (int i = 0; i < n; i++) {
            String u = up[i];
            int len = 1;
            for (; len < Math.min(3, u.length()); len++) {
                boolean clash = false;
                for (int j = 0; j < n && !clash; j++) clash = j != i && prefix(up[j], len).equals(prefix(u, len));
                if (!clash) break;
            }
            out[i] = prefix(u, len);
        }
        String[] first = out.clone();
        java.util.Set<String> taken = new java.util.HashSet<>();
        boolean[] alike = new boolean[n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) alike[i] |= j != i && first[j].equals(first[i]);
            if (!alike[i]) taken.add(out[i]);
        }
        for (int i = 0; i < n; i++) { // still alike (the same handle, or alike for three letters): numbered in order
            if (!alike[i]) continue;
            int k = 1;
            while (taken.contains(prefix(first[i], 1) + k)) k++; // never one another stream's handle already reads
            out[i] = prefix(first[i], 1) + k;
            taken.add(out[i]);
        }
        return out;
    }

    /** A handle's letters and digits, upper case ("@lofi_room" → "LOFIROOM"); "?" without any. */
    private static String clean(String name) {
        StringBuilder b = new StringBuilder();
        if (name != null) for (int i = 0; i < name.length(); ) {
            int cp = name.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) b.appendCodePoint(Character.toUpperCase(cp));
            i += Character.charCount(cp);
        }
        return b.length() == 0 ? "?" : b.toString();
    }

    private static String prefix(String s, int len) {
        return s.substring(0, s.offsetByCodePoints(0, Math.min(len, s.codePointCount(0, s.length()))));
    }

    /** Until its picture is ready: the stream's letters, bold in its colour. */
    static CharSequence mark(String letters, int color) {
        android.text.SpannableString m = new android.text.SpannableString(letters + "  ");
        m.setSpan(new android.text.style.ForegroundColorSpan(readable(color)), 0, letters.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        m.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, letters.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return m;
    }

    /** A mark (a picture in a span, see {@link StreamView#chatMark}) and a little gap after it. */
    static CharSequence mark(android.graphics.drawable.Drawable d, int gap) {
        android.text.SpannableString m = new android.text.SpannableString("\uFFFC ");
        m.setSpan(new Badges.Span(d, gap, () -> true), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return m;
    }

    /** The merged chat's note until a line comes ("Chat from every stream"). */
    private View note;

    void note(View v) {
        if (note != null) removeView(note);
        note = v;
        if (v != null) addView(v);
    }

    /** A chat line's view, the same for live chat and replays: its text, size and spacing, and a shadow with the video behind it. */
    static android.widget.TextView line(Context c, CharSequence text, int sizeSp, boolean seeThrough) {
        android.widget.TextView t = new android.widget.TextView(c);
        t.setText(text);
        t.setTextColor(Ui.TEXT);
        t.setTextSize(sizeSp);
        pad(t, 0, 3);
        shadow(t, seeThrough);
        return t;
    }

    private static void pad(View line, int sideDp, int endsDp) {
        int side = Ui.dp(line.getContext(), sideDp), ends = Ui.dp(line.getContext(), endsDp);
        line.setPadding(side, ends, side, ends);
    }

    /** A box of this colour around a line, or none (0); a line that's already so is left alone. */
    static void box(View line, int color) {
        Object has = line.getTag(R.id.chat_box);
        if (color == (has instanceof Integer ? (Integer) has : 0)) return;
        boolean on = color != 0, was = has != null;
        line.setTag(R.id.chat_box, on ? (Integer) color : null);
        Context c = line.getContext();
        android.graphics.drawable.GradientDrawable d = null;
        if (on) {
            d = Ui.rounded(0, Ui.dp(c, 8));
            d.setStroke(Ui.dp(c, 2), color);
        }
        // Boxes one after the other don't touch
        line.setBackground(on ? new android.graphics.drawable.InsetDrawable(d, 0, Ui.dp(c, 2), 0, Ui.dp(c, 2)) : null);
        if (on != was) pad(line, on ? 8 : 0, on ? 8 : 3); // another colour: the same room
    }

    /** With the video showing behind it (a clear background) text gets a shadow to stay readable; on the solid panel, none. */
    static void shadow(android.widget.TextView t, boolean seeThrough) {
        if (seeThrough) t.setShadowLayer(Ui.dp(t.getContext(), 3), 0, Ui.dp(t.getContext(), 1), 0xFF000000);
        else t.setShadowLayer(0, 0, 0, 0);
    }

    /** Lines kept on show, live and in replays alike. */
    static final int MAX_LINES = 45;

    /**
     * A new line at the foot, the same way for live chat and replays: the oldest past MAX_LINES go, and the others slide
     * up by its height instead of jumping.
     */
    void addLine(android.widget.TextView t) {
        if (into != null) {
            t.setTag(R.id.chat_owner, this);
            if (mark != null) {
                t.setText(android.text.TextUtils.concat(mark, t.getText()));
                Support.shift(t, mark.length()); // support taken out comes back after the mark
            }
            into.addLine(t);
            return;
        }
        if (note != null && note.getParent() == this) removeView(note); // kept: back when its lines are all gone
        addView(t);
        trim(MAX_LINES, MAX_LINES * 4);
        if (t.getVisibility() == GONE) return;
        int w = getWidth() - getPaddingLeft() - getPaddingRight();
        if (w > 0 && getVisibility() == VISIBLE) {
            t.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int by = slideBy(fromTop, linesHeight, t.getMeasuredHeight(), getHeight());
            linesHeight += t.getMeasuredHeight(); // another line may come before this one is laid out
            if (by > 0) slideUp(by, Math.round(120 * getResources().getDisplayMetrics().density));
        }
    }

    /**
     * Lines read while this chat didn't show, put here together as it shows (in this column itself, where they'd have
     * gone then): one layout for all of them, and no slide, since they're not new.
     */
    private void addLines(java.util.List<? extends View> lines) {
        if (lines.isEmpty()) return;
        if (note != null && note.getParent() == this) removeView(note);
        for (View t : lines) addView(t);
        trim(MAX_LINES, MAX_LINES * 4);
    }

    /**
     * Lines kept while this chat didn't show ({@link LiveChat.HeldLines}), live and in replays alike, drawn together as
     * it shows ({@link #addLines}): each one's pictures as {@code render} found them, and those it was drawn without
     * come into it as they load (as for any line drawn in a hurry).
     */
    <T> void addHeld(java.util.List<T> back, java.util.function.Function<T, Emotes.Rendered> render,
                     java.util.function.BiFunction<T, Emotes.Rendered, android.widget.TextView> view, boolean avatars) {
        if (back.isEmpty()) return;
        java.util.List<android.widget.TextView> views = new java.util.ArrayList<>(back.size());
        java.util.List<android.widget.TextView> waiting = new java.util.ArrayList<>();
        for (T line : back) {
            Emotes.Rendered r = render.apply(line);
            android.widget.TextView t = view.apply(line, r);
            views.add(t);
            if (r != null && r.pending) waiting.add(t);
        }
        addLines(views);
        for (android.widget.TextView t : waiting) Emotes.fill(t, avatars);
    }

    /** A chatter's colour made readable on dark: too dark a colour shows grey. */
    static int readable(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, bl = c & 0xFF;
        return (r * 299 + g * 587 + bl * 114) / 1000 < 90 ? 0xFFB0B8BD : (c | 0xFF000000);
    }

    /** Chat sits in a top corner: its lines start at the top, not in the middle of the screen, until they fill it. */
    private boolean fromTop;
    /** What the lines and the padding took when last measured. */
    private int linesHeight;

    void fromTop(boolean on) {
        if (fromTop == on) return;
        fromTop = on;
        requestLayout();
    }

    /** Where the newest line ends, in a column {@code height} high whose lines and padding take {@code taken}. */
    static int foot(boolean fromTop, int taken, int height, int paddingBottom) {
        return (fromTop ? Math.min(taken, height) : height) - paddingBottom;
    }

    /** How far the lines move up for a new one {@code line} high: from the top, only by what no longer fits. */
    static int slideBy(boolean fromTop, int taken, int line, int height) {
        return fromTop ? Math.max(0, Math.min(line, taken + line - height)) : line;
    }

    private android.animation.ValueAnimator slide;

    /** Slides the lines up by {@code by} instead of jumping; the background stays where it is. */
    void slideUp(int by, int most) {
        int from = Math.min(-getScrollY() + by, most);
        if (slide != null) slide.cancel();
        setScrollY(-from);
        slide = android.animation.ValueAnimator.ofInt(-from, 0);
        slide.setDuration(220);
        slide.setInterpolator(new android.view.animation.DecelerateInterpolator());
        slide.addUpdateListener(v -> setScrollY((Integer) v.getAnimatedValue()));
        slide.start();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        int inner = Math.max(0, w - getPaddingLeft() - getPaddingRight());
        int lineH = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        int total = getPaddingTop() + getPaddingBottom();
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (c.getVisibility() == GONE) continue;
            LayoutParams lp = (LayoutParams) c.getLayoutParams();
            c.measure(lp.width == LayoutParams.WRAP_CONTENT
                    ? MeasureSpec.makeMeasureSpec(Math.max(0, inner - lp.leftMargin - lp.rightMargin), MeasureSpec.AT_MOST)
                    : MeasureSpec.makeMeasureSpec(Math.max(0, inner - lp.leftMargin - lp.rightMargin), MeasureSpec.EXACTLY), lineH);
            total += c.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;
        }
        linesHeight = total;
        int mode = MeasureSpec.getMode(heightSpec), size = MeasureSpec.getSize(heightSpec);
        int h = mode == MeasureSpec.EXACTLY ? size : mode == MeasureSpec.AT_MOST ? Math.min(total, size) : total;
        setMeasuredDimension(MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED ? inner + getPaddingLeft() + getPaddingRight() : w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int y = foot(fromTop, linesHeight, b - t, getPaddingBottom());
        int x = getPaddingLeft();
        for (int i = getChildCount() - 1; i >= 0; i--) {
            View c = getChildAt(i);
            if (c.getVisibility() == GONE) continue;
            LayoutParams lp = (LayoutParams) c.getLayoutParams();
            y -= lp.bottomMargin;
            int h = c.getMeasuredHeight();
            c.layout(x + lp.leftMargin, y - h, x + lp.leftMargin + c.getMeasuredWidth(), y);
            y -= h + lp.topMargin;
        }
    }
}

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
        setPadding(Ui.dp(c, EDGE_DP - SIDE_DP), Ui.dp(c, EDGE_DP), Ui.dp(c, EDGE_DP - SIDE_DP), Ui.dp(c, EDGE_DP));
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

    /** Sends the lines from now on to {@code target} (null or this: back here, with those it has there), each starting with {@code mark}. */
    void mergeInto(ChatLines target, CharSequence mark) {
        if (target == this) target = null;
        CharSequence was = this.mark;
        boolean elsewhere = into != target;
        if (elsewhere) {
            pin(null); // drawn again where the lines go now, by whoever listens (moved)
            ChatLines from = into;
            into = target;
            if (from != null) comeBack(from);
        }
        this.mark = target == null ? null : mark; // a new mark (its picture came) for the lines from now on
        if (moved != null && (elsewhere || was != this.mark)) moved.run();
    }

    /** Its stream closes: its lines leave the merged chat, and none has to come back here first. */
    void leaveMerged() {
        if (into != null) into.dropLinesOf(this);
        mergeInto(null, null);
    }

    /**
     * The lines sent to {@code from} come back here in their order, without their mark: nobody brings them a second
     * time, so the chat stayed empty until somebody wrote.
     */
    private void comeBack(ChatLines from) {
        java.util.List<android.widget.TextView> mine = new java.util.ArrayList<>();
        for (int i = 0; i < from.getChildCount(); i++) {
            View line = from.getChildAt(i);
            if (line.getTag(R.id.chat_owner) == this) mine.add((android.widget.TextView) line);
        }
        from.dropLinesOf(this);
        for (android.widget.TextView line : mine) unmark(line);
        addLines(mine);
        LiveChat.unstyled(this); // styled for the column beside the streams: this one may be clear
    }

    /** Marks the merged chat's mark in a line's text, whatever it was then (letters, later a picture), for {@link #markEnd}. */
    static final class Mark {
    }

    /** Where the merged chat's mark at the start of a line ends; 0: it has none (sent there before its stream had one). */
    static int markEnd(CharSequence text) {
        if (!(text instanceof android.text.Spanned)) return 0;
        Mark[] all = ((android.text.Spanned) text).getSpans(0, text.length(), Mark.class);
        return all.length == 0 ? 0 : ((android.text.Spanned) text).getSpanEnd(all[0]);
    }

    /** Takes the merged chat's mark off a line. */
    private static void unmark(android.widget.TextView line) {
        CharSequence text = line.getText();
        int end = markEnd(text);
        if (end == 0) return;
        line.setText(text.subSequence(end, text.length()));
        Support.shift(line, -end); // support taken out goes back where it was
    }

    /** What its lines start with in the merged chat; null in its own column. */
    CharSequence mark() {
        return mark;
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
        pin(null);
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
        m.setSpan(new Mark(), 0, m.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return m;
    }

    /** A mark (a picture in a span, see {@link StreamView#chatMark}) and a little gap after it. */
    static CharSequence mark(android.graphics.drawable.Drawable d, int gap) {
        android.text.SpannableString m = new android.text.SpannableString("\uFFFC ");
        m.setSpan(new Badges.Span(d, gap, () -> true), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        m.setSpan(new Mark(), 0, m.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return m;
    }

    // ---------------- pinned messages: at the top, the lines running under them ----------------

    /**
     * The pinned messages shown in this column, one under the other: its own chat's, or with chats merged each
     * stream's. They're drawn over the column (its overlay), not among its lines, so nothing that counts, trims,
     * filters or slides the lines meets them; null until the first one.
     */
    private PinBar pins;
    /** This chat's own pinned message, wherever its lines are; null: none. */
    private View pin;
    /** Told when where this chat's lines go, or what marks them, changes: its pinned message is drawn for there. */
    private Runnable moved;
    /** How high the pinned messages are, as last measured (0: none). */
    private int pinsHeight;

    void onMoved(Runnable r) {
        moved = r;
    }

    /** This chat's pinned message (null: none), at the top of where its lines are; the one that's there already is left alone. */
    void pin(View v) {
        if (pin == v) return;
        ChatLines at = lines();
        if (pin != null && at.pins != null) at.pins.removeView(pin);
        pin = v;
        if (v == null) return;
        if (at.pins == null) {
            at.pins = new PinBar(at);
            at.getOverlay().add(at.pins);
            at.pins.setTranslationY(at.getScrollY());
        }
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(getContext(), 4); // a little room before the next one, and before the lines that run under them
        at.pins.addView(v, lp);
    }

    /** Whether this chat's pinned message is on show. */
    boolean pinned() {
        return pin != null;
    }

    /** Whether it can be seen too: the column its lines are in shows (with several streams, only the picked one's does). */
    boolean pinSeen() {
        return pin != null && showsInScreen(lines());
    }

    /**
     * Whether a view shows in its screen: it and everything it is in, up to the screen's own content. Not
     * {@link View#isShown}, which also counts the window: Android hides that while its screen is stopped and shows it
     * again after the screen has started, without telling anyone (review, 2026-12-28: the hint that goes by this
     * would be gone after coming back to the player).
     */
    static boolean showsInScreen(View v) {
        for (View here = v; here != null; here = here.getParent() instanceof View ? (View) here.getParent() : null) {
            if (here.getId() == android.R.id.content) return true;
            if (here.getVisibility() != VISIBLE) return false;
        }
        return false; // in no screen
    }

    /** The pinned messages of a column. A view in an overlay has no parent to pass a layout request to: it asks the column itself. */
    private static final class PinBar extends LinearLayout {
        private final ChatLines column;

        PinBar(ChatLines column) {
            super(column.getContext());
            this.column = column;
            setOrientation(VERTICAL);
        }

        @Override
        public void requestLayout() {
            super.requestLayout();
            if (column != null) column.requestLayout(); // (null while LinearLayout's own constructor runs)
        }
    }

    /** Where the lines end at the top: under the pinned messages, which stay put while the lines slide. */
    static int linesTop(int paddingTop, int pinsHeight, int scrollY) {
        return scrollY + paddingTop + pinsHeight;
    }

    @Override
    protected void dispatchDraw(android.graphics.Canvas canvas) {
        if (pinsHeight == 0) {
            super.dispatchDraw(canvas);
            return;
        }
        int save = canvas.save();
        canvas.clipRect(0, linesTop(getPaddingTop(), pinsHeight, getScrollY()), getWidth(), getScrollY() + getHeight());
        super.dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }

    private final int[] inWindow = new int[2]; // asked for at every layout

    /**
     * Over the video Android leaves out of this window what nobody draws on. It asks the views, where they are at a
     * layout: not their overlay, so a pinned message was cut off wherever no chat line ran behind it (owner, 2026-12-31:
     * "doesn't show reliably when using over the screen"), and not where a line slides to afterwards. So all of a column
     * with anything in it counts as drawn on. A TV's own video layer cuts it so; a screenshot of the emulator doesn't.
     */
    @Override
    public boolean gatherTransparentRegion(android.graphics.Region region) {
        boolean opaque = super.gatherTransparentRegion(region);
        if (region != null && getVisibility() == VISIBLE && (pinsHeight > 0 || getChildCount() > 0)) {
            int[] at = inWindow;
            getLocationInWindow(at);
            region.op(at[0], at[1], at[0] + getWidth(), at[1] + getHeight(), android.graphics.Region.Op.DIFFERENCE);
        }
        return opaque;
    }

    @Override
    protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        super.onScrollChanged(l, t, oldl, oldt);
        if (pins == null) return;
        // The lines slide (slideUp), the pinned messages don't: they move against the slide by as much. A view draws
        // its new scroll a frame later (it only asks for that on the next frame), while a translation shows at once:
        // drawn now, both land in the same frame, or the pinned messages would dip by a frame's worth at every new line.
        pins.setTranslationY(t);
        invalidate();
    }

    /** What the column says until a line comes ("Live chat", "Chat from every stream shows here"). */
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
        pad(t, SIDE_DP, ENDS_DP, SIDE_DP);
        shadow(t, seeThrough);
        return t;
    }

    /** A column's own words while no line is in it, where the lines' words start. */
    static android.widget.TextView hint(Context c, String text) {
        android.widget.TextView t = Ui.text(c, text, Sp.SMALL, Ui.MUTED, true);
        pad(t, SIDE_DP, 0, SIDE_DP);
        return t;
    }

    /**
     * The room at a line's sides: always there, so a highlight that comes or goes never breaks its words anew. The column
     * leaves that much less at its own edges ({@link #EDGE_DP} is where the words start and end).
     */
    private static final int SIDE_DP = 8, EDGE_DP = 12;
    /** Over and under a line's words; with an outline, enough to keep them clear of it. */
    private static final int ENDS_DP = 2, BOX_ENDS_DP = 5;

    private static void pad(View line, int leftDp, int endsDp, int rightDp) {
        Context c = line.getContext();
        line.setPadding(Ui.dp(c, leftDp), Ui.dp(c, endsDp), Ui.dp(c, rightDp), Ui.dp(c, endsDp));
    }

    /**
     * A line that stands out: an outline of this colour all the way around it on a small dark patch, see-through over the
     * video (owner, 2026-12-31: option 2 of five); none (0) for the others. A line that's already so is left alone.
     */
    static void box(View line, int color) {
        Object has = line.getTag(R.id.chat_box);
        if (color == (has instanceof Integer ? (Integer) has : 0)) return;
        line.setTag(R.id.chat_box, color != 0 ? (Integer) color : null);
        patch(line);
        pad(line, SIDE_DP, color != 0 ? BOX_ENDS_DP : ENDS_DP, SIDE_DP); // after the background: a view can lose its padding to one
    }

    /** What is behind a line's words, by its colour and whether the video shows behind chat. */
    private static void patch(View line) {
        Object color = line.getTag(R.id.chat_box);
        line.setBackground(color instanceof Integer ? outline(line.getContext(), (Integer) color, seeThrough(line) ? PATCH : Ui.CARD, 6, 1) : null);
    }

    private static final int PATCH = 0xB8101316;

    /** A pinned message's card: grey, with an outline in its colour like the highlighted lines'. */
    static void card(View line, int color) {
        line.setBackground(outline(line.getContext(), color, Ui.CARD, 8, 0));
        pad(line, 11, 8, 11);
    }

    private static final int OUTLINE_DP = 2;

    /** An outline of {@code color} around {@code ground}; it sets no padding of its own. {@code gapDp}: left clear over and under it, so two in a row stay apart. */
    private static android.graphics.drawable.Drawable outline(Context c, int color, int ground, int cornersDp, int gapDp) {
        android.graphics.drawable.GradientDrawable g = Ui.rounded(ground, Ui.dp(c, cornersDp));
        g.setStroke(Ui.dp(c, OUTLINE_DP), color);
        android.graphics.drawable.LayerDrawable d = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{g});
        d.setLayerInset(0, 0, Ui.dp(c, gapDp), 0, Ui.dp(c, gapDp));
        return d;
    }

    /** With the video showing behind it (a clear background) text gets a shadow to stay readable; on the solid panel, none. A line that's already so is left alone. */
    static void shadow(android.widget.TextView t, boolean seeThrough) {
        if (seeThrough == seeThrough(t)) return;
        if (seeThrough) t.setShadowLayer(Ui.dp(t.getContext(), 3), 0, Ui.dp(t.getContext(), 1), 0xFF000000);
        else t.setShadowLayer(0, 0, 0, 0);
        if (t.getTag(R.id.chat_box) != null) patch(t);
    }

    private static boolean seeThrough(View line) {
        return line instanceof android.widget.TextView && ((android.widget.TextView) line).getShadowRadius() > 0;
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
        fit(t);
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
        if (note != null) removeView(note);
        for (View t : lines) {
            if (t instanceof android.widget.TextView) fit((android.widget.TextView) t);
            addView(t);
        }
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

    /** The width its lines' quotes were last cut for. */
    private int fittedTo;

    /** Keeps a line's quote on one line, as wide as this column is (nothing before that is known: {@link #onMeasure}). */
    void fit(android.widget.TextView line) {
        ChatReply.fit(line, fittedTo - getPaddingLeft() - getPaddingRight() - line.getPaddingLeft() - line.getPaddingRight());
    }

    /** The text of every line there is, and the pictures in it, take the size {@code sp}. */
    void textSize(int sp) {
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (!(v instanceof android.widget.TextView) || v == note) continue;
            android.widget.TextView line = (android.widget.TextView) v;
            float was = line.getTextSize();
            line.setTextSize(sp);
            if (line.getTextSize() != was) Emotes.sizePictures(line);
        }
        fitAll();
    }

    /** The same for every line there is: the column or its text is another size. */
    void fitAll() {
        for (int i = 0; i < getChildCount(); i++) if (getChildAt(i) instanceof android.widget.TextView) fit((android.widget.TextView) getChildAt(i));
    }

    /** A chatter's colour made readable on dark: too dark a colour shows grey. */
    static int readable(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, bl = c & 0xFF;
        return (r * 299 + g * 587 + bl * 114) / 1000 < 90 ? 0xFFB0B8BD : (c | 0xFF000000);
    }

    /** Chat sits in a top corner: its lines start at the top, not in the middle of the screen, until they fill it. */
    private boolean fromTop;
    /** What the lines, the pinned messages and the padding took when last measured. */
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
        if (w != fittedTo) { // before the lines are measured, so none shows with its whole quote first
            fittedTo = w;
            fitAll();
        }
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
        pinsHeight = 0;
        if (pins != null && pins.getChildCount() > 0) {
            pins.measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.EXACTLY), lineH);
            pinsHeight = pins.getMeasuredHeight();
        }
        total += pinsHeight; // from the top, the lines start under them
        linesHeight = total;
        int mode = MeasureSpec.getMode(heightSpec), size = MeasureSpec.getSize(heightSpec);
        int h = mode == MeasureSpec.EXACTLY ? size : mode == MeasureSpec.AT_MOST ? Math.min(total, size) : total;
        setMeasuredDimension(MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED ? inner + getPaddingLeft() + getPaddingRight() : w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int y = foot(fromTop, linesHeight, b - t, getPaddingBottom());
        int x = getPaddingLeft();
        if (pins != null) pins.layout(x, getPaddingTop(), x + pins.getMeasuredWidth(), getPaddingTop() + pinsHeight);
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

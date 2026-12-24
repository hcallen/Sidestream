package app.rewind;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewTreeObserver;

import java.util.function.Supplier;

/**
 * The big sign in the middle of a paused stream (live or past, every player): a round pause symbol, no words (the
 * owner's choice), sized to the pane, so a pause can't be missed from across the room. It centres on the picture ({@code over}),
 * clear of a chat beside it. While it shows, the views it stands in for (a loading spinner and its words) are hidden
 * by their alpha only, so their own show/hide logic is left alone: a pause pressed while loading shows the sign at once.
 * Played again, a play symbol of the same size stands in its place for a moment and fades away (owner, 2026-12-23).
 */
final class PausedSign extends View {
    /** Its size against the picture's smaller side, and the smallest and largest it gets (dp). */
    static final float SHARE = 0.26f, MIN_DP = 44, MAX_DP = 180;
    /** The dark see-through backing that keeps a sign or words readable over any picture. */
    static final int BACKING = 0xB3000000;

    private final Supplier<View> over;
    private final View[] under;
    private final Paint disk = new Paint(Paint.ANTI_ALIAS_FLAG), bar = new Paint(Paint.ANTI_ALIAS_FLAG), tip = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path arrow = new Path();
    /** The play symbol fades away from the moment it shows, in about half a second (owner, 2026-12-23). */
    static final long PLAY_FADE_MS = 500;
    /** The play symbol is up, on its way out (the sign itself is down: {@link #shown} is false). */
    private boolean playing;
    private int seenL, seenT, seenR, seenB;
    /** How much of the picture a chat over its left and right side covers (px): the sign sits in the middle of the rest. */
    private int coverL, coverR;
    /** While shown: redraws when the picture moves or changes size (a chat opening beside it, a layout change). */
    private final ViewTreeObserver.OnGlobalLayoutListener follow = () -> {
        View v = target();
        if (v.getLeft() == seenL && v.getTop() == seenT && v.getRight() == seenR && v.getBottom() == seenB) return;
        seenL = v.getLeft();
        seenT = v.getTop();
        seenR = v.getRight();
        seenB = v.getBottom();
        invalidate();
    };
    private boolean shown, following;

    /** {@code over}: the picture's view, a sibling of this sign (looked up each time: a site player's page can be replaced). */
    PausedSign(Context c, Supplier<View> over, View... under) {
        super(c);
        this.over = over;
        this.under = under;
        disk.setColor(BACKING);
        bar.setColor(Ui.TEXT);
        tip.setColor(Ui.TEXT);
        tip.setStyle(Paint.Style.FILL_AND_STROKE); // a thin rounded outline softens the corners, as the bars' are
        tip.setStrokeJoin(Paint.Join.ROUND);
        setVisibility(GONE);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /**
     * Shows or hides it; nothing changes when it already is so. {@code played}: it comes down because the stream plays
     * again (not because it ended or failed), so the play symbol takes its place and fades away.
     */
    void show(boolean on, boolean played) {
        if (on == shown) return;
        shown = on;
        animate().cancel(); // a play symbol still fading: paused again, or gone for another reason
        playing = !on && played;
        setAlpha(1f);
        setVisibility(on || playing ? VISIBLE : GONE);
        if (playing) {
            invalidate();
            animate().alpha(0f).setStartDelay(0).setDuration(PLAY_FADE_MS).withEndAction(() -> {
                playing = false;
                setVisibility(GONE);
                setAlpha(1f);
            });
        }
        for (View v : under) if (v != null) v.setAlpha(on ? 0f : 1f);
        if (on != following) {
            following = on;
            if (on) getViewTreeObserver().addOnGlobalLayoutListener(follow);
            else getViewTreeObserver().removeOnGlobalLayoutListener(follow);
        }
        if (on) invalidate();
    }

    boolean shown() {
        return shown;
    }

    /** A chat over the picture's side now covers this much of it ({left, right} px): the sign moves to the middle of the rest. */
    void covered(int[] sides) {
        if (sides[0] == coverL && sides[1] == coverR) return;
        coverL = sides[0];
        coverR = sides[1];
        if (shown || playing) invalidate();
    }

    /**
     * Where the sign goes on a picture w px wide starting at {@code left}, with coverL and coverR px of it under a chat:
     * {centre x, the width left free}. A chat that leaves no room is ignored.
     */
    static float[] place(float left, float w, int coverL, int coverR) {
        float free = w - coverL - coverR;
        return free > 0 ? new float[]{left + coverL + free / 2, free} : new float[]{left + w / 2, w};
    }

    /** Fading is the whole view's alpha: the disk and the symbol on it fade each by itself, with no extra layer to draw into. */
    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }

    @Override
    protected void onDetachedFromWindow() {
        if (following) getViewTreeObserver().removeOnGlobalLayoutListener(follow);
        following = false;
        if (playing) { // closed mid-fade: nothing is left running
            animate().cancel();
            playing = false;
            setVisibility(GONE);
            setAlpha(1f);
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (shown && !following) {
            following = true;
            getViewTreeObserver().addOnGlobalLayoutListener(follow);
        }
    }

    private View target() {
        View v = over.get();
        return v != null && v.getParent() == getParent() && v.getWidth() > 0 ? v : this;
    }

    /** The symbol's width in px for a picture w × h px: a share of its smaller side, kept between MIN_DP and MAX_DP. */
    static float diameter(int w, int h, float density) {
        float d = Math.min(w, h) * SHARE;
        return Math.max(MIN_DP * density, Math.min(MAX_DP * density, d));
    }

    /**
     * The play symbol's three corners (x, y each: top left, bottom left, the point) on a sign d wide centred on cx, cy:
     * as tall as the pause bars, and balanced on the centre (a triangle's weight sits a third of the way from its back).
     */
    static float[] playArrow(float cx, float cy, float d) {
        float h = d * 0.40f, w = d * 0.36f;
        return new float[]{cx - w / 3, cy - h / 2, cx - w / 3, cy + h / 2, cx + w * 2 / 3, cy};
    }

    /**
     * The picture's shape (width / height) where the view the sign is over isn't the picture itself: a web player's
     * page draws its 16:9 video in the middle of its window, with black around it in a multi-view window of another
     * shape. 0: the view is the picture.
     */
    private float shape;

    void shape(float ratio) {
        if (ratio == shape) return;
        shape = ratio;
        if (shown || playing) invalidate();
    }

    /**
     * The sign on a view w × h px at {@code left, top}: {centre x, centre y, width}. It's placed and sized on the
     * picture: with a {@code shape}, the picture fitted in the view (a sign sized by a tall window was far too big for
     * the small picture in it, and lay over the name in its bar), and a chat counts only for what it covers of that.
     */
    static float[] sign(float left, float top, int w, int h, float shape, int coverL, int coverR, float density) {
        if (shape > 0 && w > 0 && h > 0) {
            int[] box = StreamView.fit(w, h, shape);
            coverL = Math.max(0, coverL - box[0]);
            coverR = Math.max(0, coverR - (w - box[0] - box[2]));
            left += box[0];
            top += box[1];
            w = box[2];
            h = box[3];
        }
        float[] at = place(left, w, coverL, coverR);
        return new float[]{at[0], top + h / 2f, diameter((int) at[1], h, density)};
    }

    @Override
    protected void onDraw(Canvas c) {
        View t = target();
        float left = t == this ? 0 : t.getLeft() - getLeft(), top = t == this ? 0 : t.getTop() - getTop();
        float[] at = sign(left, top, t.getWidth(), t.getHeight(), shape, coverL, coverR, getResources().getDisplayMetrics().density);
        float cx = at[0], cy = at[1], d = at[2];
        c.drawCircle(cx, cy, d / 2, disk);
        if (playing) {
            float[] p = playArrow(cx, cy, d);
            arrow.rewind();
            arrow.moveTo(p[0], p[1]);
            arrow.lineTo(p[2], p[3]);
            arrow.lineTo(p[4], p[5]);
            arrow.close();
            tip.setStrokeWidth(d * 0.03f);
            c.drawPath(arrow, tip);
            return;
        }
        float bw = d * 0.11f, bh = d * 0.40f, bg = d * 0.10f, round = bw * 0.3f;
        r.set(cx - bg / 2 - bw, cy - bh / 2, cx - bg / 2, cy + bh / 2);
        c.drawRoundRect(r, round, round, bar);
        r.set(cx + bg / 2, cy - bh / 2, cx + bg / 2 + bw, cy + bh / 2);
        c.drawRoundRect(r, round, round, bar);
    }
}

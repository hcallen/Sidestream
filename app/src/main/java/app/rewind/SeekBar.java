package app.rewind;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** The bottom overlay of a video: state, title, progress bar with seek marker, bookmark ticks, times. */
final class SeekBar extends LinearLayout {
    private static final int PREVIEW_W = 178, PREVIEW_H = 100, PREVIEW_MIN_W = 96;
    private final LinearLayout who;
    private final TextView state, title, left, right, countdown;
    private final Video video;
    private final HypeGraph graph, below;
    private final FrameLayout bar;
    private final View fill, seek;
    private final MutedTrack mutedTrack;
    private final List<View> markViews = new ArrayList<>();
    private List<Long> marks = new ArrayList<>();
    private long lastTotal;
    private Previews previews;
    private long previewAt = -1; // where the seek marker is; -1 when there is nothing to show
    private final android.graphics.Rect previewSrc = new android.graphics.Rect();
    private final android.graphics.RectF previewBox = new android.graphics.RectF();
    private final android.graphics.Paint previewPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);

    /** The bar appeared or went away. */
    Runnable onShown;

    @Override
    public void setVisibility(int v) {
        boolean changed = v != getVisibility();
        super.setVisibility(v);
        if (changed && onShown != null) post(onShown); // laid out first: its height is known
    }

    private final TextView hint;
    private String hintShown;

    /** Changes the keys shown under the bar (only when they differ). */
    void hint(String text) {
        if (text.equals(hintShown)) return;
        hintShown = text;
        hint.setText(KeyHints.of(text));
    }

    SeekBar(Context c, Video v, String hintText) {
        super(c);
        setOrientation(VERTICAL);
        setClipToPadding(false); // the state moves up for the preview
        setBackground(Ui.bottomShade());

        // Every size here is set in size(), for the window the stream plays in.
        state = Ui.text(c, "", STATE_SP, Ui.ACCENT, true);
        addView(state);
        title = Ui.text(c, v.title, TITLE_SP, Ui.TEXT, true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        addView(title);
        roll.of(title);
        who = new LinearLayout(c);
        who.setGravity(Gravity.CENTER_VERTICAL);
        sub = Ui.text(c, described(c, v), TEXT_SP, Ui.MUTED, false);
        who.addView(sub);
        video = v;
        categoryKnown = false;
        countdown = Ui.rawText(c, "", TEXT_SP, Ui.MUTED, false);
        countdown.setVisibility(GONE);
        who.addView(countdown);
        addView(who);

        graph = new HypeGraph(c, false);
        graph.setVisibility(GONE);
        addView(graph, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));

        bar = new FrameLayout(c);
        bar.setBackground(Ui.rounded(0x55FFFFFF, Ui.dp(c, 3)));
        fill = new View(c);
        fill.setBackground(Ui.rounded(Ui.ACCENT, Ui.dp(c, 3)));
        bar.addView(fill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        mutedTrack = new MutedTrack(c);
        bar.addView(mutedTrack, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        seek = new View(c);
        seek.setBackground(Ui.rounded(0xFFFFFFFF, Ui.dp(c, 2)));
        seek.setVisibility(GONE);
        bar.addView(seek, new FrameLayout.LayoutParams(Ui.dp(c, 4), ViewGroup.LayoutParams.MATCH_PARENT));
        addView(bar, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
        // Under the bar, hanging down: where people clipped (Kick, Twitch) or YouTube's Most replayed.
        below = new HypeGraph(c, true);
        below.setVisibility(GONE);
        addView(below, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));

        times = new LinearLayout(c);
        // The times always fit on one line; the key hint gets what's left (cut short in a narrow multi-view tile).
        left = Ui.text(c, "", TEXT_SP, Ui.TEXT, true);
        left.setSingleLine(true);
        times.addView(left, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        hint = Ui.keys(c, hintText, HINT_SP, Ui.MUTED, false);
        hintShown = hintText;
        hint.setSingleLine(true);
        hint.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hint.setGravity(Gravity.CENTER);
        times.addView(hint, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        right = Ui.text(c, "", TEXT_SP, Ui.TEXT, true);
        right.setSingleLine(true);
        right.setGravity(Gravity.END);
        times.addView(right, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(times);
        // First shown, or made wider or narrower: what it says is placed for the width it has now (the rewind bar is
        // told once per key press, the first time before it has a width).
        bar.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol) post(again);
        });
        size(1);
        setPreviews(Previews.of(v));
    }

    private static final float STATE_SP = 14, TITLE_SP = 22, TEXT_SP = 15, HINT_SP = 13;
    private final TextView sub;
    private final LinearLayout times;
    private View icon;
    private float scale;

    /**
     * Sizes the bar for a window of this share of the screen ({@link BarSize#of}; 1 is the whole screen): in a
     * multi-view window it's smaller, with the title on one line, so it doesn't fill the window.
     */
    void size(float k) {
        if (k == scale) return;
        scale = k;
        roll.stop(); // its title gets another size and other lines
        Context c = getContext();
        setPadding(px(c, 48), px(c, 48), px(c, 48), px(c, 28));
        ChatLayout.ownPadding(this);
        state.setTextSize(BarSize.sp(STATE_SP, k));
        title.setTextSize(BarSize.sp(TITLE_SP, k));
        title.setMaxLines(BarSize.titleLines(k));
        title.setPadding(0, px(c, 4), 0, 0);
        who.setPadding(0, px(c, 4), 0, px(c, 14));
        if (icon != null) who.removeView(icon);
        icon = ServiceIcons.badge(c, video.service, Math.round(BarSize.sp(Ui.SERVICE_ICON_DP, k)), false); // as the text beside it
        who.addView(icon, 0);
        sub.setTextSize(BarSize.sp(TEXT_SP, k));
        sub.setPadding(px(c, 8), 0, 0, 0);
        countdown.setTextSize(BarSize.sp(TEXT_SP, k));
        tall(graph, px(c, 22), 0, px(c, 4));
        tall(bar, Math.max(Ui.dp(c, 4), px(c, 6)), 0, 0); // the line stays thick enough to see
        tall(below, px(c, 16), px(c, 3), 0);
        times.setPadding(0, px(c, 8), 0, 0);
        left.setTextSize(BarSize.sp(TEXT_SP, k));
        right.setTextSize(BarSize.sp(TEXT_SP, k));
        hint.setTextSize(BarSize.sp(HINT_SP, k));
        hint.setPadding(px(c, 12), 0, px(c, 12), 0);
        if (getVisibility() == VISIBLE && onShown != null) post(onShown); // as tall as it is now
        roll.again();
    }

    /** The stream's title, when it is too long for its lines ({@link TitleRoll}). */
    final TitleRoll roll = new TitleRoll();

    /** As on a live stream's bar ({@link LiveBar#onWindowFocusChanged}). */
    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        roll.focus(has);
    }

    private int px(Context c, float dp) {
        return Ui.dp(c, BarSize.dp(dp, scale));
    }

    private static void tall(View v, int height, int above, int below) {
        LayoutParams lp = (LayoutParams) v.getLayoutParams();
        lp.height = height;
        lp.topMargin = above;
        lp.bottomMargin = below;
        v.setLayoutParams(lp);
    }

    /** Small pictures of the stream above the seek marker; null for none. */
    void setPreviews(Previews p) {
        freePreviews();
        previews = p;
        if (p != null) p.onReady = () -> {
            if (previewAt >= 0) showPreview(previewAt);
        };
    }

    /** Sidestream went to the background: the pictures and any decoder making them go (the next seek starts again). */
    void freePreviews() {
        if (previews != null) previews.release();
    }

    /** Pictures are let go a while after the bar hides (four streams' worth add up), kept for a quick second seek. */
    private static final long TRIM_AFTER_MS = 30_000;
    private final Runnable trimPreviews = () -> {
        if (previews != null) previews.trim();
    };

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        roll.shown(isVisible);
        removeCallbacks(trimPreviews);
        if (!isVisible) postDelayed(trimPreviews, TRIM_AFTER_MS);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(trimPreviews);
        super.onDetachedFromWindow();
        freePreviews();
    }

    /** The picture takes the title's place while you seek. */
    private void showPreview(long at) {
        previewAt = at;
        if (previews != null && at >= 0) previews.at(at, previewSrc); // starts fetching it
        // Full size on a wide bar; smaller on a narrow one (a multi-view pane with chat beside it).
        int gap = Ui.dp(getContext(), 8), above = graph.getVisibility() == VISIBLE ? graph.getTop() : bar.getTop();
        int w = previewWidth(Ui.dp(getContext(), PREVIEW_W), bar.getWidth(), above - gap), h = w * PREVIEW_H / PREVIEW_W;
        boolean on = at >= 0 && previews != null && lastTotal > 0 && w >= Ui.dp(getContext(), PREVIEW_MIN_W) && previews.covers(at);
        if ((title.getVisibility() != VISIBLE) != on) {
            title.setVisibility(on ? INVISIBLE : VISIBLE);
            roll.again(); // hidden behind the preview nothing moves (and the bar doesn't wait for it); back in view it goes by, unless it has
        }
        who.setVisibility(on ? INVISIBLE : VISIBLE);
        if (on) {
            float x = bar.getLeft() + bar.getWidth() * Math.min(1f, at / (float) lastTotal) - w / 2f;
            x = Math.max(bar.getLeft(), Math.min(bar.getRight() - w, x));
            float y = above - gap - h;
            previewBox.set(x, y, x + w, y + h);
            state.setTranslationY(Math.min(0, y - gap - state.getBottom()));
        } else {
            previewBox.setEmpty();
            state.setTranslationY(0);
        }
        invalidate();
    }

    /**
     * How wide the seek picture is: full size with room, less on a narrow bar, and in a small window's bar no taller
     * than the room above the line ({@code room}), so its top isn't cut off.
     */
    static int previewWidth(int full, int barWidth, int room) {
        return Math.min(Math.min(full, barWidth * 3 / 5), Math.max(0, room) * PREVIEW_W / PREVIEW_H);
    }

    @Override
    protected void dispatchDraw(android.graphics.Canvas cv) {
        super.dispatchDraw(cv);
        if (previewBox.isEmpty()) return;
        int line = Ui.dp(getContext(), 2);
        previewPaint.setColor(0xFFFFFFFF);
        cv.drawRect(previewBox.left - line, previewBox.top - line, previewBox.right + line, previewBox.bottom + line, previewPaint);
        previewPaint.setColor(0xFF14181B);
        cv.drawRect(previewBox, previewPaint);
        android.graphics.Bitmap b = previews.at(previewAt, previewSrc);
        if (b != null) cv.drawBitmap(b, previewSrc, previewBox, previewPaint);
    }

    /** How busy chat was along the stream, drawn just above the bar (hype moments in orange). */
    void setHype(Hype.Map m) {
        graph.map = m;
        graph.setVisibility(m == null ? GONE : VISIBLE);
        graph.invalidate();
    }

    /** Clips (Kick, Twitch) or YouTube's Most replayed, drawn under the bar (in blue, its moments brighter). */
    void setBelow(Hype.Map m) {
        below.map = m;
        below.setVisibility(m == null ? GONE : VISIBLE);
        below.invalidate();
    }

    /** Saved bookmark timestamps in ms, drawn as gold ticks along the seek bar. */
    void setBookmarks(List<Long> times) {
        marks = times == null ? new ArrayList<>() : new ArrayList<>(times);
        drawMarks(lastTotal);
    }

    /** Where the bookmarks' ticks start along a bar {@code w} wide, kept inside it; none before the bar or the length is known. */
    static int[] tickLefts(List<Long> marks, long total, int w, int tickW) {
        int[] out = new int[w <= 0 || total <= 0 ? 0 : marks.size()];
        for (int i = 0; i < out.length; i++)
            out[i] = Math.max(0, Math.min(w - tickW, Math.round(w * Math.min(1f, marks.get(i) / (float) total)) - tickW / 2));
        return out;
    }

    /** How much of a bar {@code w} wide is filled at {@code pos}. */
    static int fillWidth(int w, long pos, long total) {
        return (int) (w * Math.min(1f, Math.max(0, pos) / (float) total));
    }

    /** Puts the ticks where they belong for the bar's width and the length now; those already there aren't touched. */
    private void drawMarks(long total) {
        int tickW = Ui.dp(getContext(), 4);
        int[] at = tickLefts(marks, total, bar.getWidth(), tickW);
        while (markViews.size() > at.length) bar.removeView(markViews.remove(markViews.size() - 1));
        for (int i = 0; i < at.length; i++) {
            if (i == markViews.size()) {
                View tick = new View(getContext());
                tick.setBackground(Ui.rounded(0xFFFFD166, Ui.dp(getContext(), 2)));
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(tickW, ViewGroup.LayoutParams.MATCH_PARENT);
                lp.leftMargin = at[i];
                bar.addView(tick, lp);
                markViews.add(tick);
                continue;
            }
            View tick = markViews.get(i);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) tick.getLayoutParams();
            if (lp.leftMargin == at[i]) continue;
            lp.leftMargin = at[i];
            tick.setLayoutParams(lp);
        }
    }

    /** Twitch: the parts muted for copyright (start and length pairs in ms), in Twitch's own red; null for none. */
    void setMuted(long[] parts) {
        mutedTrack.parts = parts;
        mutedTrack.invalidate();
    }

    /** Twitch's colour for muted parts on its own seek bar: rgba(212, 73, 73, 0.5). */
    static final int MUTED_RED = 0x80D44949;

    /** Where muted parts sit along a bar for a video this long: start and end, as fractions of the bar. */
    static float[] spans(long[] parts, long total) {
        if (parts == null || total <= 0) return new float[0];
        float[] out = new float[parts.length - parts.length % 2];
        int k = 0;
        for (int i = 0; i + 1 < parts.length; i += 2) {
            if (parts[i] >= total || parts[i + 1] <= 0) continue;
            out[k++] = Math.max(0, parts[i]) / (float) total;
            out[k++] = Math.min(total, parts[i] + parts[i + 1]) / (float) total;
        }
        return java.util.Arrays.copyOf(out, k);
    }

    private static final class MutedTrack extends View {
        long[] parts;
        long total;
        private final android.graphics.Paint paint = new android.graphics.Paint();

        MutedTrack(Context c) {
            super(c);
            paint.setColor(MUTED_RED);
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            float[] s = spans(parts, total);
            int w = getWidth(), h = getHeight();
            for (int i = 0; i + 1 < s.length; i += 2) cv.drawRect(s[i] * w, 0, Math.max(s[i] * w + 2, s[i + 1] * w), h, paint);
        }
    }

    /** Chat activity as thin columns: faint white, hype moments orange; hanging down: faint blue, moments bright blue. */
    private static final class HypeGraph extends View {
        Hype.Map map;
        private final android.graphics.Paint paint = new android.graphics.Paint();
        private final boolean down;

        HypeGraph(Context c, boolean down) {
            super(c);
            this.down = down;
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            Hype.Map m = map;
            if (m == null) return;
            int n = m.levels.length, w = getWidth(), h = getHeight();
            float colW = w / (float) n, gap = colW > 4 ? 1 : 0;
            for (int i = 0; i < n; i++) {
                float bh = Math.max(2, h * m.levels[i]);
                paint.setColor(down ? (m.peak[i] ? 0xFF4FC3F7 : 0x664FC3F7) : m.peak[i] ? 0xFFFF7A45 : 0x47FFFFFF);
                if (down) cv.drawRect(i * colW, 0, (i + 1) * colW - gap, bh, paint);
                else cv.drawRect(i * colW, h - bh, (i + 1) * colW - gap, h, paint);
            }
        }
    }

    /** " · 5:12:03 left", after who and when: counts down as a past stream plays (none while it's still live and growing). */
    static String countdown(long pos, long total, boolean live) {
        return live || total <= 0 ? "" : " · " + I18n.f("%s left", Ui.clock(Math.max(0, total - pos), true));
    }

    /**
     * What the whole bar stands for: a past stream's length ({@code dur}); for a stream still going, how far it has got
     * by the clock ({@code edge}), which the copy that was loaded falls behind by the second.
     */
    static long total(long dur, long edge, boolean live) {
        return live ? Math.max(dur, edge) : dur;
    }

    /** "LIVE · 0:30 behind". */
    static String behind(long ms) {
        return I18n.f("LIVE · %s behind", Ui.clock(Math.max(0, ms)));
    }

    /** "▶▶ 0:30": which way a seek goes from {@code pos}, and how far. */
    static String seeking(long pos, long pending) {
        return (pending > pos ? "▶▶ " : "◀◀ ") + Ui.clock(Math.abs(pending - pos));
    }

    /** Whose stream it is, when it was and what it was in. */
    private static String described(Context c, Video v) {
        return Ui.join(v.channelName, Ui.when(c, v.startedAt), v.category);
    }

    /** A category learned since the stream opened (YouTube's comes with its page): kept on the stream, and shown. */
    private void learnCategory() {
        if (categoryKnown) return;
        String c = video.category.isEmpty() ? Provider.of(video.service).categoryOf(video) : null;
        categoryKnown = c == null; // it has one, or its service never tells one later: not asked every second
        if (c == null || c.isEmpty()) return;
        categoryKnown = true;
        video.category = c;
        Ui.setText(sub, described(getContext(), video));
    }

    /** Nothing more to learn about the stream's category ({@link #learnCategory}). */
    private boolean categoryKnown;

    /** What {@link #update} was last told, for a bar whose width changed; nothing before its first. */
    private Runnable last;
    private final Runnable again = () -> {
        if (last != null) last.run();
    };

    /** pending < 0: no seek in progress. */
    void update(long pos, long pending, long total, String stateText, String rightText) {
        last = () -> update(pos, pending, total, stateText, rightText);
        learnCategory();
        // Asked every second, also while paused: only what changed is set (a set lays the bar out again).
        Ui.setText(left, Ui.clock(pending >= 0 ? pending : pos));
        Ui.setText(right, rightText);
        Ui.setText(state, stateText);
        String togo = countdown(pending >= 0 ? pending : pos, total, video.live);
        Ui.setText(countdown, togo);
        if (togo.isEmpty() != (countdown.getVisibility() == GONE)) countdown.setVisibility(togo.isEmpty() ? GONE : VISIBLE);
        int w = bar.getWidth();
        if (w <= 0 || total <= 0) return;
        lastTotal = total;
        drawMarks(total); // the bar may have another width (chat beside the video, a stream added)
        if (mutedTrack.total != total) {
            mutedTrack.total = total;
            if (mutedTrack.parts != null) mutedTrack.invalidate();
        }
        ViewGroup.LayoutParams lp = fill.getLayoutParams();
        int filled = fillWidth(w, pos, total);
        if (lp.width != filled) {
            lp.width = filled;
            fill.setLayoutParams(lp);
        }
        if (pending >= 0) {
            seek.setVisibility(VISIBLE);
            seek.setTranslationX(w * Math.min(1f, pending / (float) total) - seek.getWidth() / 2f);
        } else {
            seek.setVisibility(GONE);
        }
        if (pending >= 0 || previewAt >= 0) showPreview(pending);
    }
}

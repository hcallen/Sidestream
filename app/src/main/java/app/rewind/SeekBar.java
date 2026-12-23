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
        setPadding(Ui.dp(c, 48), Ui.dp(c, 48), Ui.dp(c, 48), Ui.dp(c, 28));
        setBackground(Ui.bottomShade());

        state = Ui.text(c, "", 14, Ui.ACCENT, true);
        addView(state);
        title = Ui.text(c, v.title, 22, Ui.TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(0, Ui.dp(c, 4), 0, 0);
        addView(title);
        who = new LinearLayout(c);
        who.setGravity(Gravity.CENTER_VERTICAL);
        who.setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 14));
        who.addView(Ui.serviceIcon(c, v.service));
        TextView sub = Ui.text(c, Ui.join(v.channelName, Ui.when(c, v.startedAt), v.category), 15, Ui.MUTED, false);
        sub.setPadding(Ui.dp(c, 8), 0, 0, 0);
        who.addView(sub);
        video = v;
        countdown = Ui.rawText(c, "", 15, Ui.MUTED, false);
        countdown.setVisibility(GONE);
        who.addView(countdown);
        addView(who);

        graph = new HypeGraph(c, false);
        graph.setVisibility(GONE);
        LayoutParams glp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 22));
        glp.bottomMargin = Ui.dp(c, 4);
        addView(graph, glp);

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
        addView(bar, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 6)));
        // Under the bar, hanging down: where people clipped (Kick, Twitch) or YouTube's Most replayed.
        below = new HypeGraph(c, true);
        below.setVisibility(GONE);
        LayoutParams blp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 16));
        blp.topMargin = Ui.dp(c, 3);
        addView(below, blp);

        LinearLayout times = new LinearLayout(c);
        times.setPadding(0, Ui.dp(c, 8), 0, 0);
        // The times always fit on one line; the key hint gets what's left (cut short in a narrow multi-view tile).
        left = Ui.text(c, "", 15, Ui.TEXT, true);
        left.setSingleLine(true);
        times.addView(left, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        hint = Ui.keys(c, hintText, 13, Ui.MUTED, false);
        hintShown = hintText;
        hint.setSingleLine(true);
        hint.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 12), 0);
        times.addView(hint, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        right = Ui.text(c, "", 15, Ui.TEXT, true);
        right.setSingleLine(true);
        right.setGravity(Gravity.END);
        times.addView(right, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(times);
        setPreviews(Previews.of(v));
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
        int w = Math.min(Ui.dp(getContext(), PREVIEW_W), bar.getWidth() * 3 / 5), h = w * PREVIEW_H / PREVIEW_W, gap = Ui.dp(getContext(), 8);
        boolean on = at >= 0 && previews != null && lastTotal > 0 && w >= Ui.dp(getContext(), PREVIEW_MIN_W) && previews.covers(at);
        title.setVisibility(on ? INVISIBLE : VISIBLE);
        who.setVisibility(on ? INVISIBLE : VISIBLE);
        if (on) {
            float x = bar.getLeft() + bar.getWidth() * Math.min(1f, at / (float) lastTotal) - w / 2f;
            x = Math.max(bar.getLeft(), Math.min(bar.getRight() - w, x));
            float y = (graph.getVisibility() == VISIBLE ? graph.getTop() : bar.getTop()) - gap - h;
            previewBox.set(x, y, x + w, y + h);
            state.setTranslationY(Math.min(0, y - gap - state.getBottom()));
        } else {
            previewBox.setEmpty();
            state.setTranslationY(0);
        }
        invalidate();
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

    /** pending < 0: no seek in progress. */
    void update(long pos, long pending, long total, String stateText, String rightText) {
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

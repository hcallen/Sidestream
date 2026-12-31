package app.rewind;

import android.app.Activity;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** The bar over a past stream: its track with what is marked along it, the times, and how it stands; while seeking, a picture of the spot above it. */
final class SeekBar extends StreamBar {
    private static final int PREVIEW_W = 178, PREVIEW_H = 100, PREVIEW_MIN_W = 96;
    /** The track is this thick, its knob this wide, a bookmark's flag this tall, and busy chat drawn this high above it (dp). */
    private static final int LINE = 5, KNOB = 13, FLAG = 15, GRAPH = 24;
    private final TextView state, left, whole, countdown, hint;
    private final Video video;
    /** Room for the seek picture over the card: empty, and the first to give way in a window too low for both. */
    private final Space room;
    private final HypeGraph graph, below;
    private final FrameLayout bar;
    private final View track, fill, knob;
    private final MutedTrack mutedTrack;
    private final LinearLayout times;
    private final List<View> markViews = new ArrayList<>();
    private List<Long> marks = new ArrayList<>();
    private long lastTotal;
    private Previews previews;
    private long previewAt = -1; // where the seek marker is; -1 when there is nothing to show
    private final android.graphics.Rect previewSrc = new android.graphics.Rect();
    private final android.graphics.RectF previewBox = new android.graphics.RectF();
    private final android.graphics.Path previewEdge = new android.graphics.Path();
    private final android.graphics.Paint previewPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);
    private final android.graphics.Paint spotPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private String hintShown;

    /** Changes the keys shown under the track (only when they differ); null: none. */
    void hint(String text) {
        if (java.util.Objects.equals(text, hintShown)) return;
        hintShown = text;
        hint.setText(KeyHints.of(text));
    }

    SeekBar(Activity a, ImageLoader images, Video v, String hintText) {
        super(a, images, v.service);
        video = v;
        title(v.title);
        line.setText(described(a, v));
        room = new Space(a);
        addView(room, 0, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setTranslationZ(1); // the seek picture goes over the panels in the corners

        bar = new FrameLayout(a);
        graph = new HypeGraph(a, false);
        graph.setVisibility(GONE);
        bar.addView(graph);
        track = new View(a);
        bar.addView(track);
        fill = new View(a);
        bar.addView(fill);
        mutedTrack = new MutedTrack(a);
        bar.addView(mutedTrack);
        knob = new View(a);
        knob.setBackground(Ui.oval(0xFFFFFFFF));
        knob.setVisibility(INVISIBLE); // until the length is known
        bar.addView(knob);
        card.addView(bar, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
        // Under the track, hanging down: where people clipped (Kick, Twitch) or YouTube's Most replayed.
        below = new HypeGraph(a, true);
        below.setVisibility(GONE);
        card.addView(below, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));

        times = new LinearLayout(a);
        // The times always fit on one line; the key hint gets what's left (cut short in a narrow multi-view tile).
        left = one(Ui.TEXT, true);
        whole = one(Ui.MUTED, false);
        hint = Ui.rawText(a, "", Sp.SMALL, Ui.MUTED, false);
        hint(hintText);
        hint.setSingleLine(true);
        hint.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hint.setGravity(Gravity.CENTER);
        times.addView(hint, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        state = one(Ui.TEXT, true);
        countdown = one(Ui.MUTED, false);
        card.addView(times);
        // First shown, or made wider or narrower: what it says is placed for the width it has now (the rewind bar is
        // told once per key press, the first time before it has a width).
        bar.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol) post(again);
        });
        size(1);
        setPreviews(Previews.of(v));
    }

    /** One of the words under the track, on one line. */
    private TextView one(int color, boolean bold) {
        TextView t = Ui.rawText(a, "", Sp.TEXT, color, bold);
        t.setSingleLine(true);
        times.addView(t);
        return t;
    }

    @Override
    void sized() {
        spotPaint.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp(Sp.TEXT), getResources().getDisplayMetrics()));
        spotPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        spotPaint.setTextAlign(android.graphics.Paint.Align.CENTER);
        spotPaint.setColor(Ui.TEXT);
        spotPaint.setShadowLayer(Ui.dp(a, 4), 0, 0, 0xFF000000); // read over any picture
        tall(room, previewFull() * PREVIEW_H / PREVIEW_W + spotRoom() + edge(), 0);
        placeTrack();
        tall(below, px(12), 0);
        times.setPadding(0, px(5), 0, 0);
        for (TextView t : new TextView[]{left, whole, state, countdown}) t.setTextSize(sp(Sp.TEXT));
        hint.setTextSize(sp(Sp.SMALL));
        hint.setPadding(px(12), 0, px(12), 0);
    }

    private static void tall(View v, int height, int above) {
        LayoutParams lp = (LayoutParams) v.getLayoutParams();
        if (lp.height == height && lp.topMargin == above) return;
        lp.height = height;
        lp.topMargin = above;
        v.setLayoutParams(lp);
    }

    private int knobPx() {
        return Math.max(Ui.dp(a, 8), px(KNOB));
    }

    /** The track, its knob, and what stands on it: as tall as what there is to show. */
    private void placeTrack() {
        int k = knobPx(), thick = Math.max(Ui.dp(a, 3), px(LINE)), top = (k + thick) / 2;
        boolean busy = graph.map != null;
        tall(bar, k + (busy ? px(GRAPH) : marks.isEmpty() ? 0 : px(FLAG) - (k - thick) / 2), px(busy ? 4 : 10));
        put(graph, ViewGroup.LayoutParams.MATCH_PARENT, px(GRAPH), top);
        put(track, ViewGroup.LayoutParams.MATCH_PARENT, thick, top - thick);
        put(fill, fill.getLayoutParams().width < 0 ? 0 : fill.getLayoutParams().width, thick, top - thick);
        put(mutedTrack, ViewGroup.LayoutParams.MATCH_PARENT, thick, top - thick);
        put(knob, k, k, 0);
        for (View flag : markViews) put(flag, px(FLAG), px(FLAG), top);
        track.setBackground(Ui.rounded(TRACK, thick / 2f));
        fill.setBackground(Ui.rounded(Ui.ACCENT, thick / 2f));
    }

    /** Places a part of the track {@code up} px from its foot; where it is along it stays. */
    private static void put(View v, int width, int height, int up) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
        lp.width = width;
        lp.height = height;
        lp.gravity = Gravity.BOTTOM;
        lp.bottomMargin = up;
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
        removeCallbacks(trimPreviews);
        if (!isVisible) postDelayed(trimPreviews, TRIM_AFTER_MS);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(trimPreviews);
        super.onDetachedFromWindow();
        freePreviews();
    }

    /** How wide the seek picture is with room for it, its white edge, and the line for the time under it (px). */
    private int previewFull() {
        return Math.max(Ui.dp(a, PREVIEW_MIN_W), px(PREVIEW_W));
    }

    private int edge() {
        return Ui.dp(a, 2);
    }

    private int spotRoom() {
        return Math.round(spotPaint.getTextSize() * 1.25f) + px(10);
    }

    /** A picture of the spot over the card while you seek, above where the knob is, with the time under it. */
    private void showPreview(long at) {
        previewAt = at;
        if (previews != null && at >= 0) previews.at(at, previewSrc); // starts fetching it
        // Full size on a wide bar; smaller on a narrow one (a multi-view pane with chat beside it).
        int foot = room.getBottom() - spotRoom();
        int w = previewWidth(previewFull(), bar.getWidth(), foot - edge()), h = w * PREVIEW_H / PREVIEW_W;
        if (at >= 0 && previews != null && lastTotal > 0 && w >= Ui.dp(a, PREVIEW_MIN_W) && previews.covers(at)) {
            int from = card.getLeft() + bar.getLeft();
            float x = from + bar.getWidth() * Math.min(1f, at / (float) lastTotal) - w / 2f;
            x = Math.max(from, Math.min(from + bar.getWidth() - w, x));
            previewBox.set(x, foot - h, x + w, foot);
        } else previewBox.setEmpty();
        invalidate();
    }

    /**
     * How wide the seek picture is: full size with room, less on a narrow bar, and in a small window's bar no taller
     * than the room there is above it ({@code room}), so its top isn't cut off.
     */
    static int previewWidth(int full, int barWidth, int room) {
        return Math.min(Math.min(full, barWidth * 3 / 5), Math.max(0, room) * PREVIEW_W / PREVIEW_H);
    }

    @Override
    protected void dispatchDraw(android.graphics.Canvas cv) {
        super.dispatchDraw(cv);
        if (previewBox.isEmpty()) return;
        float round = px(9);
        previewEdge.rewind();
        previewEdge.addRoundRect(previewBox, round, round, android.graphics.Path.Direction.CW);
        cv.save();
        cv.clipPath(previewEdge);
        android.graphics.Bitmap b = previews.at(previewAt, previewSrc);
        if (b != null) cv.drawBitmap(b, previewSrc, previewBox, previewPaint);
        else cv.drawColor(0xFF14181B);
        cv.restore();
        previewPaint.setColor(0xFFFFFFFF);
        previewPaint.setStyle(android.graphics.Paint.Style.STROKE);
        previewPaint.setStrokeWidth(edge());
        cv.drawRoundRect(previewBox, round, round, previewPaint);
        cv.drawText(Ui.clock(previewAt), previewBox.centerX(), previewBox.bottom + spotRoom() - px(10), spotPaint);
    }

    /** How busy chat was along the stream, standing on the track (hype moments brighter). */
    void setHype(Hype.Map m) {
        boolean had = graph.map != null;
        graph.map = m;
        graph.setVisibility(m == null ? GONE : VISIBLE);
        if (had != (m != null)) placeTrack();
        graph.invalidate();
    }

    /** Clips (Kick, Twitch) or YouTube's Most replayed, drawn under the track (its moments brighter). */
    void setBelow(Hype.Map m) {
        below.map = m;
        below.setVisibility(m == null ? GONE : VISIBLE);
        below.invalidate();
    }

    /** Saved bookmark timestamps in ms, drawn as flags along the track. */
    void setBookmarks(List<Long> times) {
        boolean had = !marks.isEmpty();
        marks = times == null ? new ArrayList<>() : new ArrayList<>(times);
        if (had == marks.isEmpty()) placeTrack();
        drawMarks(lastTotal);
    }

    /** Where the bookmarks' flags start along a bar {@code w} wide, kept inside it; none before the bar or the length is known. */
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

    /** Puts the flags where they belong for the bar's width and the length now; those already there aren't touched. */
    private void drawMarks(long total) {
        int flagW = px(FLAG);
        int[] at = tickLefts(marks, total, bar.getWidth(), flagW);
        while (markViews.size() > at.length) bar.removeView(markViews.remove(markViews.size() - 1));
        for (int i = 0; i < at.length; i++) {
            if (i == markViews.size()) {
                View tick = new View(a);
                tick.setBackground(Icons.drawable(Icons.BOOKMARK, flagW));
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(flagW, flagW, Gravity.BOTTOM);
                lp.leftMargin = at[i];
                lp.bottomMargin = ((FrameLayout.LayoutParams) graph.getLayoutParams()).bottomMargin; // on the track, as busy chat is
                bar.addView(tick, bar.indexOfChild(knob), lp);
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

    /** Something along the stream as thin columns, standing or hanging: grey, its moments nearly white. */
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
                paint.setColor(m.peak[i] ? 0xFFC9D0D4 : 0xFF454C52);
                if (down) cv.drawRect(i * colW, 0, (i + 1) * colW - gap, bh, paint);
                else cv.drawRect(i * colW, h - bh, (i + 1) * colW - gap, h, paint);
            }
        }
    }

    /** "5:12:03 left", at the end of the track: counts down as a past stream plays (none while it's still live and growing). */
    static String countdown(long pos, long total, boolean live) {
        return live || total <= 0 ? "" : I18n.f("%s left", Ui.clock(Math.max(0, total - pos), true));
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
        return Ui.dots(v.channelName, Ui.join(Ui.when(c, v.startedAt), v.category));
    }

    /** A category learned since the stream opened (YouTube's comes with its page): kept on the stream, and shown. */
    private void learnCategory() {
        if (categoryKnown) return;
        String c = video.category.isEmpty() ? Provider.of(video.service).categoryOf(video) : null;
        categoryKnown = c == null; // it has one, or its service never tells one later: not asked every second
        if (c == null || c.isEmpty()) return;
        categoryKnown = true;
        video.category = c;
        Ui.setText(line, described(getContext(), video));
    }

    /** Nothing more to learn about the stream's category ({@link #learnCategory}). */
    private boolean categoryKnown;

    /** What {@link #update} was last told, for a bar whose width changed; nothing before its first. */
    private Runnable last;
    private final Runnable again = () -> {
        if (last != null) last.run();
    };

    /**
     * pending < 0: no seek in progress. {@code stateText}: how it stands, "" for nothing out of the ordinary (what is
     * left is said there then); {@code live}: that says where live is, in red. {@code length}: "" while it isn't known.
     */
    void update(long pos, long pending, long total, String stateText, boolean live, String length) {
        last = () -> update(pos, pending, total, stateText, live, length);
        learnCategory();
        chips();
        face(video.channelName, video.avatar, video.live);
        // Asked every second, also while paused: only what changed is set (a set lays the bar out again).
        long at = pending >= 0 ? pending : pos;
        Ui.setText(left, Ui.clock(at));
        Ui.setText(whole, length.isEmpty() ? "" : " / " + length);
        if (state.getCurrentTextColor() != (live ? Ui.LIVE : Ui.TEXT)) state.setTextColor(live ? Ui.LIVE : Ui.TEXT);
        Ui.setText(state, stateText);
        Ui.setText(countdown, stateText.isEmpty() ? countdown(at, total, video.live) : "");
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
        // Where it plays, or while seeking the spot it would go to.
        knob.setTranslationX(knobLeft(w, knobPx(), at, total));
        if (knob.getVisibility() != VISIBLE) knob.setVisibility(VISIBLE);
        if (pending >= 0 || previewAt >= 0) showPreview(pending);
    }

    /** Where the knob starts along a track {@code w} wide with {@code at} in its middle, kept inside it. */
    static int knobLeft(int w, int knob, long at, long total) {
        return Math.max(0, Math.min(w - knob, fillWidth(w, at, total) - knob / 2));
    }
}

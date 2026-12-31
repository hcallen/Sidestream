package app.rewind;

import android.app.Activity;
import android.text.SpannableString;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/**
 * The bar over a playing stream, live ({@link LiveBar}) or past ({@link SeekBar}): a dark card that floats over the
 * foot of the picture (owner, 2026-12-29: the new look). It starts the same on both: the streamer's round picture, the
 * stream's title, the service's icon with whose stream it is, and at the right what is set (speed, sleep timer, quality)
 * with how many watch and how long it has been live under it.
 */
abstract class StreamBar extends LinearLayout {
    /** What a chip lies on, and the part of the track not played yet. */
    static final int CHIP = 0xFF2A3035, TRACK = 0xFF525B62;
    /** How far the card stays from the picture's sides and foot, and its words from the card's (dp, on the whole screen). */
    private static final float SIDE = 42, FOOT = 27, INSIDE = 21;
    private static final int FACE_DP = 46;
    /** In a window smaller than this share of the screen the title needs the chips' room. */
    static final float CHIPS_FROM = 0.5f;

    final Activity a;
    private final ImageLoader images;
    /** The card itself: everything the bar says is on it. */
    final LinearLayout card;
    /** The service's icon, and beside it whose stream it is and more ({@link #line}). */
    private final LinearLayout head, info, top, who, chips, counts;
    private final TextView title;
    final TextView line;
    private final Service service;
    private FrameLayout face;
    private String faceName, faceUrl = "";
    private boolean faceLive;
    private float scale;

    /** The stream's title, when it is too long for its line ({@link TitleRoll}). */
    final TitleRoll roll = new TitleRoll();

    /** What the chips say now ({@link StreamView#facts}). */
    Supplier<List<String>> facts = Collections::emptyList;
    private List<String> said = Collections.emptyList(), counted = Collections.emptyList();

    StreamBar(Activity a, ImageLoader images, Service service) {
        super(a);
        this.a = a;
        this.images = images;
        this.service = service;
        setOrientation(VERTICAL);
        card = column(a);
        card.addOnLayoutChangeListener((v, l, t, r, b, wasL, wasT, wasR, wasB) -> {
            if (b - t != wasB - wasT) tellMoved();
        });
        head = line();
        info = column(a);
        // Every size here is set in size(), for the window the stream plays in.
        title = Ui.rawText(a, "", Sp.HEAD, Ui.TEXT, true);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        top = line();
        top.addView(title, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        info.addView(top);
        who = line();
        line = Ui.rawText(a, "", Sp.TEXT, Ui.MUTED, false);
        line.setSingleLine(true);
        line.setEllipsize(TextUtils.TruncateAt.END);
        who.addView(line, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        counts = line();
        who.addView(counts);
        info.addView(who);
        head.addView(info, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        chips = line();
        top.addView(chips);
        card.addView(head);
        addView(card, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        roll.of(title);
    }

    /**
     * Views side by side, level in the middle. Never by their baselines: for those every view with a weight is measured
     * once more, without a limit, whenever anything on the card changes, and a title on its way starts over (owner,
     * 2026-12-31: it twitched with each second of the clock).
     */
    private LinearLayout line() {
        LinearLayout l = new LinearLayout(a);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setBaselineAligned(false);
        return l;
    }

    static LinearLayout column(Activity a) {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(VERTICAL);
        return l;
    }

    final float scale() {
        return scale;
    }

    /**
     * Sizes the bar for a window of this share of the screen ({@link BarSize#of}; 1 is the whole screen): in a
     * multi-view window it is drawn smaller, so it doesn't fill the window (owner, 2026-12-23).
     */
    final void size(float k) {
        if (k == scale) return;
        scale = k;
        roll.stop(); // its title gets another size
        setPadding(px(SIDE), 0, px(SIDE), px(FOOT));
        card.setBackground(Ui.rounded(Ui.FLOAT, px(14)));
        card.setPadding(px(INSIDE), px(14), px(INSIDE), px(12));
        title.setTextSize(sp(Sp.HEAD));
        line.setTextSize(sp(Sp.TEXT));
        info.setPadding(px(14), 0, 0, 0);
        chips.setPadding(px(14), 0, 0, 0);
        who.setPadding(0, px(2), 0, 0);
        line.setPadding(px(8), 0, 0, 0);
        if (who.getChildCount() > 2) who.removeViewAt(0);
        who.addView(ServiceIcons.badge(a, service, Math.round(sp(Sp.NAME)), false), 0); // as tall as the text beside it
        drawFace();
        drawChips();
        drawCounts();
        sized();
        roll.again();
    }

    /** The rest of the bar's own sizes, for the window's share there is now. */
    abstract void sized();

    final int px(float dp) {
        return Ui.dp(a, BarSize.dp(dp, scale));
    }

    final float sp(float full) {
        return BarSize.sp(full, scale);
    }

    /** Whose stream it is: their round picture, with the red ring while they're live. Drawn again only when it's another. */
    final void face(String name, String url, boolean live) {
        String pic = url == null ? "" : url;
        if (face != null && live == faceLive && pic.equals(faceUrl) && name.equals(faceName)) return;
        faceName = name;
        faceUrl = pic;
        faceLive = live;
        drawFace();
    }

    private void drawFace() {
        if (scale == 0 || faceName == null) return; // drawn once both the size and whose it is are known
        if (face != null) head.removeView(face);
        face = Ui.avatarView(a, images, faceName, faceUrl, Math.round(BarSize.dp(FACE_DP, Math.max(scale, 0.5f))), faceLive); // a face, not a dot
        head.addView(face, 0);
    }

    /** The stream's title: another one than before goes by once if it is too long. */
    final void title(String t) {
        roll.text(t);
    }

    /** Looks at what is set now: the chips are drawn again only when they'd say something else. */
    final void chips() {
        List<String> now = facts.get();
        if (now.equals(said)) return;
        said = now;
        drawChips();
    }

    /** How wide the card was when the chips, and the counts, were last picked: each their own, since one may be drawn without the other. */
    private int chipsFor, countsFor;

    private void drawChips() {
        chipsFor = card.getWidth();
        chips.setVisibility(scale < CHIPS_FROM || said.isEmpty() ? GONE : VISIBLE);
        fill(chips, chips.getVisibility() == GONE ? Collections.emptyList() : said, true, top.getWidth() / 2); // the title keeps the other half
    }

    private void drawCounts() {
        countsFor = card.getWidth();
        fill(counts, counted, false, who.getWidth() * 3 / 5); // both fit beside a short name in the smallest window too
    }

    /**
     * How many watch and how long it has been live, each with its icon, under the chips (owner, 2026-12-31: the line
     * beside them was cut short). The clock among them ticks: only that text is drawn again, and nothing is laid out.
     */
    final void counts(List<String> now) {
        if (now.equals(counted)) return;
        boolean fits = asWide(now, counted);
        List<String> was = counted;
        counted = now;
        if (!fits) drawCounts();
        else for (int i = 0; i < counts.getChildCount(); i++) if (!now.get(i).equals(was.get(i))) ((TextView) counts.getChildAt(i)).setText(iconed(now.get(i)));
    }

    /** Each of them in a place of its own width, as many as there is room for: the rest is for the words beside them. */
    private void fill(LinearLayout into, List<String> texts, boolean chip, int room) {
        into.removeAllViews();
        if (room == 0) return; // not laid out yet: onSizeChanged picks them, once
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        for (String s : texts) {
            TextView t = Ui.rawText(a, "", sp(chip ? Sp.SMALL : Sp.TEXT), chip ? Ui.TEXT : Ui.MUTED, chip);
            t.setSingleLine(true);
            if (chip) {
                t.setBackground(Ui.rounded(CHIP, Ui.dp(a, 99)));
                t.setPadding(px(10), px(4), px(10), px(4));
            }
            t.setText(iconed(widest(s)));
            t.measure(free, free);
            LayoutParams lp = new LayoutParams(t.getMeasuredWidth(), ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = px(chip ? into.getChildCount() == 0 ? 0 : 8 : 14);
            room -= lp.width + lp.leftMargin;
            if (room < 0) break; // the first ones say the most
            into.addView(t, lp);
            t.setText(iconed(s)); // once it has its place: a text measured before that has no width to keep, and Android fails
        }
    }

    private static CharSequence iconed(String s) {
        SpannableString words = new SpannableString(s);
        Icons.draw(words, 0, words.length());
        return words;
    }

    /** A text as wide as it gets while its digits change. */
    static String widest(String s) {
        return s.replaceAll("[0-9]", "0");
    }

    /** Whether these texts fit the places of those: the same but for their digits ("3.1K" is narrower than "310K"). */
    static boolean asWide(List<String> now, List<String> was) {
        boolean same = now.size() == was.size();
        for (int i = 0; same && i < now.size(); i++) same = widest(now.get(i)).equals(widest(was.get(i)));
        return same;
    }

    /** Told when the bar comes up, goes, or its card is another height: a message on screen sits above it ({@link StreamView#barMoved}). */
    Runnable moved;

    void tellMoved() {
        if (moved != null) moved.run();
    }

    @Override
    public void setVisibility(int to) {
        boolean other = to != getVisibility();
        super.setVisibility(to);
        if (other) tellMoved();
    }

    /** How far the card reaches up from the bar's foot, as measured: right already while the bar is still being laid out. */
    int reach() {
        return card.getMeasuredHeight() + getPaddingBottom();
    }

    /** Chat came beside the bar or left it, or its window is another size: as many chips as there is room for now. */
    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        if (w != oldW && !(said.isEmpty() && counted.isEmpty())) post(() -> {
            if (card.getWidth() != chipsFor) drawChips();
            if (card.getWidth() != countsFor) drawCounts();
        });
    }

    /** Includes the window and parents, even when the paused bar itself stays visible. */
    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        if (isVisible) chips();
        roll.shown(isVisible);
    }

    /** Android stops a moving title while something else has the window's focus and starts it over afterwards: so does its count. */
    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        roll.focus(has);
    }
}

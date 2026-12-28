package app.rewind;

import android.app.Activity;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Bottom bar over a live stream: who's live, and From the start · + Add stream · Past streams · Follow. */
final class LiveBar extends LinearLayout {
    private final Activity a;
    private final ImageLoader images;
    private final Store store;
    private final Runnable fromStart, touched, multi;
    private TextView first;
    private TextView hint;
    private boolean paused;

    LiveBar(Activity a, ImageLoader images, Store store, Runnable fromStart, Runnable multi, Runnable touched) {
        super(a);
        this.a = a;
        this.images = images;
        this.store = store;
        this.fromStart = fromStart;
        this.touched = touched;
        this.multi = multi;
        setOrientation(VERTICAL);
        setBackground(Ui.bottomShade());
        pad();
    }

    /** Its padding at this size: set when the size changes, not with each thing it shows (the room made for chat stays). */
    private void pad() {
        setPadding(px(36), px(32), px(36), px(24));
        ChatLayout.ownPadding(this);
    }

    float scale() {
        return scale;
    }

    private float scale = 1;
    private Channel shown;

    /**
     * Sizes the bar for a window of this share of the screen ({@link BarSize#of}; 1 is the whole screen): in a
     * multi-view window it's drawn smaller, so the name and title fit and the bar doesn't fill the window.
     */
    void size(float k) {
        if (k == scale) return;
        scale = k;
        pad();
        if (shown != null) show(shown);
    }

    private int px(float dp) {
        return Ui.dp(a, BarSize.dp(dp, scale));
    }

    private float sp(float full) {
        return BarSize.sp(full, scale);
    }

    /** Paused: the hint says OK plays it (the big sign over the picture says it's paused). */
    void setPaused(boolean on) {
        if (paused == on) return;
        paused = on;
        showHint();
    }

    /** One stream of several: the screen's own bar says what the keys do, so this one doesn't (it'd sit under it). */
    void setSeveral(boolean on) {
        if (several == on) return;
        several = on;
        showHint();
    }

    private boolean several;

    /** A pinned message can be seen in chat (this stream's own: one at most): only then does the hint say how to dismiss it. */
    void setPin(boolean seen) {
        if (pin == seen) return;
        pin = seen;
        showHint();
    }

    private boolean pin;

    private void showHint() {
        if (hint == null) return;
        String h = hint(paused, several);
        hint.setVisibility(h == null ? GONE : VISIBLE);
        if (h != null) hint.setText(KeyHints.of(h, StreamView.pinHint(pin ? 1 : 0)));
    }

    /** What the keys do on a live stream's bar; null with several streams (multi-view's own bar says it). */
    static String hint(boolean paused, boolean several) {
        return several ? null : paused ? StreamView.PAUSED_HINT : StreamView.MULTI_SEEK_HINT; // the same words as a past stream's bar
    }

    void show(Channel c) {
        shown = c;
        hint = null;
        TextView title = null;
        roll.stop(); // the title on its way is about to be taken away
        removeAllViews();
        LinearLayout top = new LinearLayout(a);
        top.setOrientation(HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(Ui.avatarView(a, images, c.name, c.avatar, Math.round(BarSize.dp(60, Math.max(scale, 0.5f))), c.live)); // a face, not a dot
        LinearLayout info = new LinearLayout(a);
        info.setOrientation(VERTICAL);
        info.setPadding(px(16), 0, 0, 0);
        TextView nm = Ui.rawText(a, c.name, sp(22), Ui.TEXT, true);
        // A long name gets cut short rather than pushing the service off a narrow pane.
        LinearLayout name = new LinearLayout(a) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) {
                    int rest = MeasureSpec.getSize(widthSpec), free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
                    for (int i = 0; i < getChildCount(); i++) {
                        android.view.View v = getChildAt(i);
                        if (v == nm) continue;
                        v.measure(free, free);
                        LayoutParams lp = (LayoutParams) v.getLayoutParams();
                        rest -= v.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
                    }
                    rest -= ((LayoutParams) nm.getLayoutParams()).leftMargin;
                    nm.setMaxWidth(Math.max(Ui.dp(a, 40), rest));
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        name.setGravity(Gravity.CENTER_VERTICAL);
        nm.setSingleLine(true);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        name.addView(ServiceIcons.badge(a, c.service, Math.round(sp(22)), false)); // as tall as the name
        name.addView(nm, Ui.gap(a));
        info.addView(name);
        if (!c.liveTitle.isEmpty()) {
            TextView t = Ui.rawText(a, c.liveTitle, sp(15), Ui.TEXT, false);
            t.setMaxLines(1);
            t.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(t);
            title = t;
        }
        roll.of(title); // too long for its line: it goes by once, each time the bar comes into view
        TextView status = Ui.rawText(a, status(c), sp(13), c.live ? Ui.LIVE : Ui.MUTED, false);
        info.addView(status);
        top.addView(info, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        addView(top);
        clock.bind(c, text -> Ui.setText(status, text));
        first = null;
        // While a stream plays, hold OK / Menu has all of these (and more), so the bar only says what's on.
        if (c.live) {
            hint = Ui.rawText(a, "", sp(13), Ui.MUTED, false);
            hint.setPadding(0, px(10), 0, 0);
            addView(hint);
            showHint(); // its words, as things are now
            return;
        }

        LinearLayout buttons = new LinearLayout(a);
        buttons.setOrientation(HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(0, px(14), 0, 0);
        first = null;
        TextView add = Ui.button(a, "+ Add stream");
        add.setOnClickListener(v -> multi.run());
        buttons.addView(add);
        first = add;
        if (c.service.pastStreams()) {
            TextView past = Ui.button(a, "Past streams");
            past.setOnClickListener(v -> ChannelActivity.open(a, c));
            buttons.addView(past, Ui.gap(a));
        }
        buttons.addView(Ui.followButton(a, store, c, touched), Ui.gap(a));
        addView(buttons);
    }

    /** "LIVE · Just Chatting · 1.2K watching · Live for 2:13:05", or when it's offline. */
    static String status(Channel c) {
        return c.live ? Ui.liveLine(c, true) : Ui.join(Ui.offline(c), c.liveCategory);
    }

    private final Clock clock = new Clock(this);

    /** Includes the window and parents, even when the paused bar itself stays visible. */
    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        clock.visible(isVisible);
        roll.shown(isVisible);
    }

    /** The stream's title, when it is too long for its line ({@link TitleRoll}). */
    final TitleRoll roll = new TitleRoll();

    /** Android stops a moving title while something else has the window's focus and starts it over afterwards: so does its count. */
    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        roll.focus(has);
    }

    @Override
    protected void onDetachedFromWindow() {
        clock.visible(false);
        super.onDetachedFromWindow();
    }

    static final class Clock implements Runnable {
        private final android.view.View bar;
        private Channel channel;
        private java.util.function.Consumer<String> line;
        private boolean visible;

        Clock(android.view.View bar) {
            this.bar = bar;
        }

        void bind(Channel c, java.util.function.Consumer<String> status) {
            channel = c;
            line = status;
            if (visible) {
                bar.removeCallbacks(this);
                schedule();
            }
        }

        void visible(boolean on) {
            if (visible == on) return;
            visible = on;
            if (on) run();
            else bar.removeCallbacks(this);
        }

        private void schedule() {
            long ms = Ui.liveMs(channel, System.currentTimeMillis());
            if (ms >= 0) bar.postDelayed(this, 1000 - ms % 1000);
        }

        @Override
        public void run() {
            if (!visible || line == null) return;
            line.accept(status(channel));
            schedule();
        }
    }

    /** False while live: the bar is just information then. */
    boolean hasButtons() {
        return first != null;
    }

    void focusFirst() {
        if (first != null) first.requestFocus();
    }
}

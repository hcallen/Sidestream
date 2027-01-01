package app.rewind;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The bar over a live stream: who's live, and with the channel offline + Add stream · Past streams · Follow. */
final class LiveBar extends StreamBar {
    private final Store store;
    private final Runnable touched, multi;
    /** Whether this stream is the one the remote goes to: only its bar takes the highlight. */
    private final java.util.function.BooleanSupplier leads;
    private final TextView hint;
    /** What can be done with a channel that's offline; null while it's live. */
    private LinearLayout buttons;

    LiveBar(Activity a, ImageLoader images, Store store, Service service, java.util.function.BooleanSupplier leads, Runnable multi, Runnable touched) {
        super(a, images, service);
        this.store = store;
        this.leads = leads;
        this.touched = touched;
        this.multi = multi;
        hint = Ui.rawText(a, "", Sp.SMALL, Ui.MUTED, false);
        card.addView(hint);
        size(1);
    }

    @Override
    void sized() {
        hint.setTextSize(sp(Sp.SMALL));
        hint.setPadding(0, px(10), 0, 0);
        fitButtons();
    }

    /** The buttons are as large as the rest of the bar, so they fit a small window too. */
    private void fitButtons() {
        if (buttons == null) return;
        buttons.setPadding(0, px(14), 0, 0);
        for (int i = 0; i < buttons.getChildCount(); i++) {
            TextView b = (TextView) buttons.getChildAt(i);
            b.setTextSize(sp(Sp.TEXT));
            b.setPadding(px(14), px(8), px(18), px(8));
            if (i > 0) ((LayoutParams) b.getLayoutParams()).leftMargin = px(12);
            android.graphics.drawable.Drawable icon = b.getCompoundDrawablesRelative()[0];
            int side = Math.round(b.getTextSize() * 1.2f); // beside words of 15 it is 18, and never smaller than them
            icon.setBounds(0, 0, side, side);
            b.setCompoundDrawablesRelative(icon, null, null, null);
            b.setCompoundDrawablePadding(px(7));
        }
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

    /** While a stream plays, hold OK / Menu has all there is to do, so the bar says only that; offline it has buttons. */
    private void showHint() {
        String h = hasButtons() ? null : StreamView.barHint(several);
        hint.setVisibility(h == null ? GONE : VISIBLE);
        if (h != null) hint.setText(KeyHints.of(h, StreamView.pinHint(pin ? 1 : 0)));
    }

    void show(Channel c) {
        face(c.name, c.avatar, c.live);
        title(c.liveTitle.isEmpty() ? c.name : c.liveTitle);
        Ui.setText(line, status(c));
        clock.bind(c, now -> {
            Ui.setText(line, status(c)); // its start may be learned late: the clock says it's live then
            counts(now);
            chips();
        });
        counts(counts(c));
        chips();
        LinearLayout was = buttons;
        buttons = c.live ? null : buttons(c);
        fitButtons();
        if (buttons != null) {
            card.addView(buttons, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            // New buttons on a bar already up: the highlight stays on the one it was on (the first, when it was on none), before the old ones go.
            int on = was == null ? -1 : was.indexOfChild(was.getFocusedChild());
            if (takesFocus() && !Sheet.isOpen(a)) buttons.getChildAt(Math.max(0, on)).requestFocus();
        }
        if (was != null) card.removeView(was);
        if (buttons != null && takesFocus()) Sheet.returnTo(a, buttons, buttons.getChildAt(0)); // a menu opened from one of the old buttons goes back to the same one
        showHint();
    }

    private LinearLayout buttons(Channel c) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView add = Ui.button(a, "Add stream", Icons.ADD);
        add.setOnClickListener(v -> multi.run());
        add.setTag("add");
        row.addView(add);
        if (c.service.pastStreams()) {
            TextView past = Ui.button(a, "Past streams", Icons.HISTORY);
            past.setOnClickListener(v -> ChannelActivity.open(a, c));
            past.setTag("past");
            past.setSingleLine(true);
            past.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LayoutParams gives = Ui.gap(a);
            gives.weight = 1; // in a small window this one gives way
            row.addView(past, gives);
        }
        TextView follow = Ui.followButton(a, store, c, () -> {
            fitButtons(); // its star is another one now
            touched.run();
        });
        follow.setTag("follow");
        row.addView(follow, Ui.gap(a));
        return row;
    }

    /**
     * "Explore · Nature" (with no start known, or nothing else to say, "LIVE" too), or that it's offline; how many watch
     * and for how long is {@link #counts(Channel)}. The channel's name is left out where it is the big line already, for want of a title.
     */
    static String status(Channel c) {
        String name = c.liveTitle.isEmpty() ? null : c.name;
        if (!c.live) return Ui.dots(name, Ui.join(Ui.offline(c), c.liveCategory));
        boolean says = Ui.liveMs(c, System.currentTimeMillis()) < 0 || (name == null && c.liveCategory.isEmpty());
        return Ui.dots(name, Ui.join(says ? "LIVE" : null, c.liveCategory));
    }

    /** "👁  1.2K" and "🕒  2:13:05" for a live stream, each only when it's known. */
    static java.util.List<String> counts(Channel c) {
        return counts(c, true);
    }

    /** The same; without {@code seconds} "2:13", for a tile, which stands still. */
    static java.util.List<String> counts(Channel c, boolean seconds) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (c.live && c.viewers > 0) out.add("👁  " + Ui.count(c.viewers));
        long ms = Ui.liveMs(c, System.currentTimeMillis());
        if (ms >= 0) out.add("🕒  " + (seconds ? Ui.clock(ms, true) : Ui.hoursMinutes(ms)));
        return out;
    }

    /** Something it says is another (quality, sleep timer, viewers, a start learned late): said now while it shows, and the clock runs if there is something to count. */
    void factsChanged() {
        chips();
        clock.now();
    }

    private final Clock clock = new Clock(this);

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        clock.visible(isVisible);
    }

    @Override
    protected void onDetachedFromWindow() {
        clock.visible(false);
        super.onDetachedFromWindow();
    }

    static final class Clock implements Runnable {
        private final android.view.View bar;
        private Channel channel;
        private java.util.function.Consumer<java.util.List<String>> told;
        private boolean visible;

        Clock(android.view.View bar) {
            this.bar = bar;
        }

        void bind(Channel c, java.util.function.Consumer<java.util.List<String>> tell) {
            channel = c;
            told = tell;
            again();
        }

        void again() {
            bar.removeCallbacks(this);
            if (visible) schedule();
        }

        /** Says it now, if the bar shows, and goes on from there. */
        void now() {
            bar.removeCallbacks(this);
            run();
        }

        void visible(boolean on) {
            if (visible == on) return;
            visible = on;
            if (on) run();
            else bar.removeCallbacks(this);
        }

        private void schedule() {
            long wait = wait(Ui.liveMs(channel, System.currentTimeMillis()), SleepTimer.counting());
            if (wait > 0) bar.postDelayed(this, wait);
        }

        /** How long until the bar says something else by itself: its next second, or the sleep timer's minutes where the stream has no time to count; 0: never. */
        static long wait(long liveMs, boolean sleepCounts) {
            return liveMs >= 0 ? 1000 - liveMs % 1000 : sleepCounts ? 10_000 : 0;
        }

        @Override
        public void run() {
            if (!visible || told == null) return;
            told.accept(counts(channel));
            schedule();
        }
    }

    /** False while live: the bar is just information then. */
    boolean hasButtons() {
        return buttons != null;
    }

    /** Its buttons can be seen, for OK to press. */
    boolean buttonsUp() {
        return hasButtons() && getVisibility() == VISIBLE;
    }

    /** Whether this arrow goes on to another of its buttons. Any other one is for the screen: with several streams it picks one (Android would take it to a button of another stream's bar). */
    boolean usesArrow(int keyCode) {
        if (!buttonsUp() || !StreamView.sideways(keyCode)) return false;
        boolean on = (keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) != (getLayoutDirection() == LAYOUT_DIRECTION_RTL);
        return hasNext(buttons.indexOfChild(buttons.getFocusedChild()), on ? 1 : -1, buttons.getChildCount());
    }

    /** Whether there is a button beside number {@code at} (-1: the highlight is on none). */
    static boolean hasNext(int at, int step, int count) {
        return at >= 0 && at + step >= 0 && at + step < count;
    }

    private boolean takesFocus() {
        return getVisibility() == VISIBLE && leads.getAsBoolean();
    }

    /** The highlight goes to its first button, unless it is on one already; under an open menu, once that closes. */
    void focusFirst() {
        if (buttons == null || !takesFocus() || buttons.hasFocus()) return;
        View first = buttons.getChildAt(0);
        if (Sheet.isOpen(a)) Sheet.returnTo(a, first);
        else first.requestFocus();
    }
}

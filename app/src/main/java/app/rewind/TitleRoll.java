package app.rewind;

import android.text.Layout;
import android.widget.TextView;

/**
 * A stream bar's title that is too long for its place goes by once, sideways, so all of it can be read, and its bar
 * stays up until it has (owner, 2026-12-28: "if the title is too long scroll the title and don't close the overlay
 * until the scrolling completes once or the user presses the return key"). It moves the way a tile's long title does
 * (Android's own marquee, {@link Ui#marquee}): once for each time the bar comes into view, never while the bar is out
 * of sight, and a title that fits never moves.
 */
final class TitleRoll {
    /** Android's marquee (TextView.Marquee, the same since Android 5): it waits this long, then moves at this speed. */
    static final int WAIT_MS = 1200, DP_PER_SECOND = 30;
    /** A bar that has just come into view is laid out by then; and the title, back at its start, stays this long before the bar may go. */
    static final int LAID_OUT_MS = 250, AFTER_MS = 500;

    private TextView title;
    private boolean shown;
    /** The title has gone by in full since its bar came into view: once is all (a seek's preview, a new size or the window's focus don't send it round again). */
    private boolean passed;
    /** This time in view the bar came up by itself (a stream loading on): its title stays put, until a key asks for the bar. */
    private boolean sat;
    /** When a pass is to start (uptime ms; 0: none is waiting), and when the one under way is over (0: nothing moves). */
    private long startsAt, endsAt;
    /** The lines the title had before it became one moving line. */
    private int lines;
    /**
     * Its own, not the title's: a view taken off the screen can no longer take back what it posted (review,
     * 2026-12-28: a bar drawn again mid-pass left the old title's end to cut the new title's pass short).
     */
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable start = this::start, end = () -> {
        passed = true;
        end();
    };
    /**
     * Wider or narrower (chat came or went beside it): mid-pass Android starts its marquee over, and so does the
     * count; and a title that fitted until now may be cut short. Not its first layout, which {@link #again} waits for.
     */
    private final android.view.View.OnLayoutChangeListener resized = (v, l, t, r, b, ol, ot, or, ob) -> {
        if (changed(r - l, or - ol)) again();
    };

    /**
     * The title as the one line it becomes: its line breaks are spaces there. (Measured with them, only its longest
     * paragraph counted and the bar went before the rest had gone by.)
     */
    static CharSequence oneLine(CharSequence title) {
        String s = title.toString();
        return s.indexOf('\n') < 0 ? title : s.replace('\n', ' ');
    }

    /** Whether a title laid out {@code was} wide before is another width now. */
    static boolean changed(int width, int was) {
        return was > 0 && width != was;
    }

    /** Whether a bar drawn again has the title it had (its line breaks may be spaces by now, {@link #oneLine}). */
    static boolean same(CharSequence was, CharSequence now) {
        return was != null && now != null && oneLine(was).toString().equals(oneLine(now).toString());
    }

    /** Whether a pass may start: the bar is in view, was asked for, and its title hasn't gone by since it came. */
    static boolean due(boolean shown, boolean passed, boolean sat) {
        return shown && !passed && !sat;
    }

    /**
     * How long one pass takes for a line {@code linePx} wide in {@code roomPx} of room: the marquee's wait, then the
     * line and the gap that follows it (a third of the room) going by, and the moment it stays afterwards.
     */
    static long passMs(float linePx, int roomPx, float density) {
        return WAIT_MS + Math.round((linePx + roomPx / 3f) * 1000.0 / (DP_PER_SECOND * density)) + AFTER_MS;
    }

    /** Whether a title is cut short: its last line ends in "…", or it has more lines than it may show. */
    static boolean cut(int lineCount, int lastLineEllipsis, int maxLines) {
        return lineCount > 0 && (lastLineEllipsis > 0 || (maxLines > 0 && lineCount > maxLines));
    }

    /**
     * How long a bar still stays for its title at {@code now}: until a pass about to start ({@code startsAt}; 0: none)
     * has had its chance, or the one that ends at {@code endsAt} (0: none) is over.
     */
    static long left(long startsAt, long endsAt, long now) {
        if (startsAt != 0) return Math.max(1, startsAt - now + 1);
        return endsAt == 0 ? 0 : Math.max(0, endsAt - now);
    }

    /** The bar's title (null: it has none); another one than before starts over, if the bar shows. */
    void of(TextView t) {
        if (t == title) return;
        boolean same = same(title == null ? null : title.getText(), t == null ? null : t.getText());
        stop();
        if (title != null) title.removeOnLayoutChangeListener(resized);
        title = t;
        if (t != null) t.addOnLayoutChangeListener(resized);
        if (!same) passed = sat = false; // the bar drawn again (Follow): a title that has gone by doesn't again
        again();
    }

    /** The bar came into view, or left it. */
    void shown(boolean on) {
        if (on == shown) return;
        shown = on;
        passed = sat = false;
        again();
    }

    /** Something else has the window's focus (the TV's own panel over the app), or gave it back: a pass cut short starts over. */
    void focus(boolean has) {
        if (has) again();
        else stop();
    }

    /** This time in view the title stays put: the bar came up by itself (a stream loading on), not to be read. */
    void sit() {
        stop();
        sat = true;
    }

    /** A key asked for the bar: a title kept put because the bar had come up by itself goes by now. */
    void asked() {
        if (!sat) return;
        sat = false;
        again();
    }

    /**
     * From the start (the bar was sized anew, its title is back in view or another width), if the bar shows and the
     * title hasn't gone by yet this time; nothing moves until then.
     */
    void again() {
        stop();
        if (!due(shown, passed, sat) || title == null) return;
        startsAt = android.os.SystemClock.uptimeMillis() + LAID_OUT_MS;
        main.postDelayed(start, LAID_OUT_MS);
    }

    /** How long the bar should still stay for its title (0: it isn't moving, and isn't about to). */
    long leftMs() {
        return left(startsAt, endsAt, android.os.SystemClock.uptimeMillis());
    }

    private void start() {
        startsAt = 0;
        TextView t = title;
        if (t == null || !t.isShown()) return;
        Layout layout = t.getLayout();
        int room = t.getWidth() - t.getCompoundPaddingLeft() - t.getCompoundPaddingRight();
        if (layout == null || room <= 0) return;
        int n = layout.getLineCount();
        if (!cut(n, n > 0 ? layout.getEllipsisCount(n - 1) : 0, t.getMaxLines())) return; // all of it shows: nothing moves
        lines = t.getMaxLines();
        int height = t.getHeight();
        long ms = passMs(Layout.getDesiredWidth(oneLine(t.getText()), t.getPaint()), room, t.getResources().getDisplayMetrics().density);
        t.setSingleLine(true); // a marquee is one line
        if (lines > 1) t.setMinHeight(height); // as tall as its lines were: the bar doesn't jump
        t.setMarqueeRepeatLimit(1);
        Ui.marquee(t, true);
        endsAt = android.os.SystemClock.uptimeMillis() + ms;
        main.postDelayed(end, ms);
    }

    private void end() {
        endsAt = 0;
        TextView t = title;
        if (t == null) return;
        Ui.marquee(t, false);
        // as it was, a title of one line too: left a single line it would stay one when its bar is given two (review, 2026-12-28)
        t.setSingleLine(false);
        if (lines > 0) t.setMaxLines(lines);
        if (lines > 1) t.setMinHeight(0);
    }

    /** Nothing waits and nothing moves; a title on its way is cut short with "…" again. */
    void stop() {
        main.removeCallbacks(start);
        main.removeCallbacks(end);
        startsAt = 0;
        if (endsAt != 0) end();
    }
}

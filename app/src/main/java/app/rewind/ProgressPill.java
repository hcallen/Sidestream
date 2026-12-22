package app.rewind;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * The little pop-up at the bottom that says something is on its way ("Checking who's live…", "Going back to 1:02:03…"):
 * one look everywhere something loads in the background.
 */
final class ProgressPill {
    private final LinearLayout view;
    private final TextView text, detail;
    private final ProgressBar spin;
    private boolean shown;

    /** Made at the bottom of {@code root}, hidden. */
    ProgressPill(Context c, FrameLayout root) {
        view = new LinearLayout(c);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 16), Ui.dp(c, 8));
        view.setBackground(Ui.rounded(Ui.ACCENT, Ui.dp(c, 18)));
        spin = new ProgressBar(c);
        spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(INK));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(c, 16), Ui.dp(c, 16));
        slp.rightMargin = Ui.dp(c, 10);
        view.addView(spin, slp);
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        text = Ui.rawText(c, "", 14, INK, true);
        words.addView(text);
        detail = Ui.rawText(c, "", 12, INK, false);
        // The count sits centred under the message (owner, 2026-12-22). Each line is as wide as the wider of the two,
        // so it is the text inside that is centred; a message alone is as wide as itself and stays where it was.
        text.setGravity(Gravity.CENTER_HORIZONTAL);
        detail.setGravity(Gravity.CENTER_HORIZONTAL);
        detail.setVisibility(View.GONE);
        words.addView(detail);
        view.addView(words);
        view.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Ui.dp(c, 24);
        root.addView(view, lp);
        all.add(this);
    }

    /** The screen's own pill, made the first time it's needed (for screens that don't keep one). */
    static ProgressPill of(android.app.Activity a) {
        FrameLayout content = a.findViewById(android.R.id.content);
        Object p = content.getTag(R.id.progress_pill);
        if (p instanceof ProgressPill) return (ProgressPill) p;
        ProgressPill made = new ProgressPill(a, content);
        content.setTag(R.id.progress_pill, made);
        return made;
    }

    /** The pill's text and spinner colour, dark on the accent. */
    private static final int INK = Ui.INK;

    /** Every pill, to keep two in the same place (a stream's and its screen's) from covering each other. */
    private static final java.util.Set<ProgressPill> all = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /** Shows it with this text (already translated); just changes the text when it's already up. */
    private void display(String shownText) {
        Ui.setText(text, shownText); // the same again (a list's wait begun on each refresh) lays nothing out
        showDetail();
        if (shown) return;
        shown = true;
        view.setTranslationY(-lift());
        view.animate().cancel();
        view.setAlpha(0f);
        view.setVisibility(View.VISIBLE);
        view.bringToFront();
        view.animate().alpha(1f).setDuration(150).start();
    }

    /** The lines under messages, whichever pills say them. Main thread. */
    private static final Details DETAILS = new Details();

    /**
     * A smaller line under {@code message} (already translated) wherever a pill says it, now or later: how far what it
     * waits for is ("38 of 207 channels"). Null or empty: none any more. Main thread.
     */
    static void detail(String message, String line) {
        if (!DETAILS.set(message, line)) return; // the same line again draws nothing
        for (ProgressPill p : all) if (p.shown && message.equals(p.waits.current())) p.showDetail();
    }

    /**
     * What {@code message}'s line counted is over. The pills still saying the message keep the line until they stop
     * (a check that has looked at every channel is still wrapping up: its pill doesn't lose its count first); with no
     * pill saying it, the line goes now. Main thread.
     */
    static void detailOver(String message) {
        DETAILS.over(message, said(message)); // nothing to draw either way: kept as it shows, or no pill shows it
    }

    /** Whether a pill on screen is saying this message now. */
    private static boolean said(String message) {
        // On a screen that is still there: a pill left up on one that was closed says nothing to anyone.
        for (ProgressPill p : all) if (p.shown && p.view.isAttachedToWindow() && message.equals(p.waits.current())) return true;
        return false;
    }

    private void showDetail() {
        String line = DETAILS.of(waits.current());
        Ui.setText(detail, line == null ? "" : line);
        int want = line == null ? View.GONE : View.VISIBLE;
        if (detail.getVisibility() != want) detail.setVisibility(want);
    }

    /** Which message has which line under it. */
    static final class Details {
        private final java.util.HashMap<String, String> lines = new java.util.HashMap<>();

        /** False when that changes nothing. */
        boolean set(String message, String line) {
            boolean none = line == null || line.isEmpty();
            ending.remove(message);
            return !java.util.Objects.equals(none ? lines.remove(message) : lines.put(message, line), none ? null : line);
        }

        /** The line under a message; null when it has none (or there is no message). */
        String of(String message) {
            return message == null ? null : lines.get(message);
        }

        /** Messages whose line is only kept for the pills still saying them ({@link #over}). */
        private final java.util.HashSet<String> ending = new java.util.HashSet<>();

        /**
         * What the line counted is over: kept while the message is {@code stillSaid} (true), dropped at once when it
         * isn't. A new line for the message ({@link #set}) starts it afresh.
         */
        void over(String message, boolean stillSaid) {
            if (!lines.containsKey(message)) return;
            if (stillSaid) ending.add(message);
            else lines.remove(message);
        }

        /** The message isn't said any more ({@code stillSaid} false) or is said anew: a line kept only for the pills that were saying it goes. */
        void unsaid(String message, boolean stillSaid) {
            if (message != null && !stillSaid && ending.remove(message)) lines.remove(message);
        }
    }

    private void conceal() {
        if (!shown) return;
        shown = false;
        view.animate().cancel();
        view.animate().alpha(0f).setDuration(250).withEndAction(() -> view.setVisibility(View.GONE)).start();
    }

    /** How far up to sit: above any other pill showing in the same place. */
    private float lift() {
        View root = (View) view.getParent();
        if (root == null || !root.isAttachedToWindow()) return 0;
        int[] me = bounds(root);
        measured(view);
        int gap = Ui.dp(view.getContext(), 8);
        float up = 0;
        for (ProgressPill o : all) {
            if (o == this || !o.shown) continue;
            View r = (View) o.view.getParent();
            if (r == null || !r.isAttachedToWindow() || r.getWindowToken() != root.getWindowToken()) continue;
            // The other one may have come up this very moment (a notice carried to a screen as it opens): not laid out yet.
            int w = size(o.view.getWidth(), () -> measured(o.view).getMeasuredWidth()), h = size(o.view.getHeight(), () -> measured(o.view).getMeasuredHeight());
            if (sameSpot(me, bounds(r), gap, (view.getMeasuredWidth() + w) / 2)) up = Math.max(up, -o.view.getTranslationY() + h + gap);
        }
        return up;
    }

    /** A pill's width or height: as laid out, or, before its first layout (0), as it measures. */
    static int size(int laidOut, java.util.function.IntSupplier measured) {
        return laidOut > 0 ? laidOut : measured.getAsInt();
    }

    private static View measured(View v) {
        v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        return v;
    }

    private static int[] bounds(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return new int[]{at[0], at[1], at[0] + v.getWidth(), at[1] + v.getHeight()};
    }

    /**
     * Two pills would cover each other: each sits at the bottom centre of what it's in ({left, top, right, bottom}),
     * and those bottoms meet while the centres are closer than half the two pills' widths ({@code halfWidths}).
     */
    static boolean sameSpot(int[] a, int[] b, int slack, int halfWidths) {
        int ca = (a[0] + a[2]) / 2, cb = (b[0] + b[2]) / 2;
        return Math.abs(a[3] - b[3]) <= slack && Math.abs(ca - cb) < halfWidths;
    }

    boolean shown() {
        return shown;
    }

    private final Waits waits = new Waits();

    /** A key of its own for a wait that {@code owner} starts, so another's same kind of wait can't end it. */
    static String key(String kind, Object owner) {
        return kind + "@" + Integer.toHexString(System.identityHashCode(owner));
    }

    /**
     * One of several waits on a screen (a search and a list loading at once): the pill shows while any is on, saying
     * the latest one's text (already translated). Again with the same key just changes its text.
     */
    void begin(String key, String shownText) {
        // Said anew, by a pill that wasn't saying it: a count left from the check before isn't this wait's.
        if (!(shown && shownText.equals(waits.current()))) DETAILS.unsaid(shownText, said(shownText));
        waits.begin(key, shownText);
        showCurrent();
    }

    /** That wait is over (done, failed or given up): the pill says the one still on, or goes. */
    void end(String key) {
        String was = waits.current();
        if (!waits.end(key)) return;
        if (waits.current() == null) conceal(); // fading out with its line as it was
        else showCurrent();
        DETAILS.unsaid(was, said(was));
    }

    private void showCurrent() {
        display(waits.current());
        spin.setVisibility(Waits.isNote(waits.currentKey()) ? View.GONE : View.VISIBLE);
    }

    private final java.util.HashMap<String, Integer> noteTimes = new java.util.HashMap<>();

    /**
     * A message that isn't a wait ("Portions are muted due to copyright"): the same pill without the spinner, for
     * {@code ms}. Text already translated. Use {@link Ui#notice}, which finds the screen in front.
     */
    void note(String shownText, long ms) {
        String key = Waits.NOTE + shownText;
        Integer n = noteTimes.get(key);
        int mine = n == null ? 1 : n + 1;
        noteTimes.put(key, mine);
        begin(key, shownText);
        view.postDelayed(() -> {
            Integer now = noteTimes.get(key);
            if (now == null || now != mine) return; // shown again since: stays its full time
            noteTimes.remove(key);
            end(key);
        }, ms);
    }

    /** The waits on, in the order they began (the latest says what the pill shows). */
    static final class Waits {
        /** Keys of notices (no spinner) start with this. */
        static final String NOTE = "\u0000note:";
        private final java.util.LinkedHashMap<String, String> on = new java.util.LinkedHashMap<>();

        static boolean isNote(String key) {
            return key != null && key.startsWith(NOTE);
        }

        /** The latest one's key; null when none is on. */
        String currentKey() {
            String last = null;
            for (String k : on.keySet()) last = k;
            return last;
        }

        void begin(String key, String text) {
            on.remove(key);
            on.put(key, text);
        }

        /** False when it wasn't on. */
        boolean end(String key) {
            return on.remove(key) != null;
        }

        /** The latest wait's text; null when none is on. */
        String current() {
            String last = null;
            for (String t : on.values()) last = t;
            return last;
        }
    }
}

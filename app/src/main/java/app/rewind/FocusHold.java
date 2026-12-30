package app.rewind;

import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Keeps the highlight in a row, grid or bar while it is emptied and filled again. Taking away the view that has it
 * makes Android hand it to whatever is nearest (the search box, the menu on the left), and nothing brought it back
 * when the new tiles came. Here the emptied view holds it meanwhile (it can take the highlight only then) and gives
 * it to the same tile again, or the first, once it has tiles. On the main thread only.
 */
final class FocusHold {
    /** The views holding the highlight, with the tag of the one that had it (NONE: one without a tag). */
    private static final Map<ViewGroup, Object> HELD = new WeakHashMap<>();
    private static final Object NONE = new Object();

    private FocusHold() {
    }

    /**
     * Before {@code g} is emptied: if the highlight is in it, {@code g} itself holds it till {@link #give}. The view
     * that had it comes back (the tagged one nearest the highlight, which may sit a level or two inside {@code g});
     * null when the highlight isn't in {@code g}.
     */
    static View take(ViewGroup g) {
        View f = g.findFocus();
        if (f == null || f == g) return null; // not in it, or held already
        View had = null, child = f;
        for (View v = f; v != g; v = (View) v.getParent()) {
            if (had == null && v.getTag() != null) had = v;
            child = v;
        }
        if (had == null) had = child;
        HELD.put(g, had.getTag() == null ? NONE : had.getTag());
        g.setFocusable(true);
        g.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        g.requestFocus();
        return had;
    }

    /** Puts {@code now} where {@code g}'s tile {@code at} is; the highlight goes from one to the other, and never leaves {@code g}. */
    static void swap(ViewGroup g, int at, View now, ViewGroup.LayoutParams lp) {
        View old = g.getChildAt(at);
        boolean focused = old.hasFocus();
        if (focused) grown(old, now);
        g.addView(now, at, lp);
        if (focused) now.requestFocus(); // before the old one goes
        g.removeView(old);
    }

    /** A new tile in the highlighted one's place starts as large as that one was, instead of growing again in front of you. */
    static void grown(View from, View to) {
        to.setScaleX(from.getScaleX());
        to.setScaleY(from.getScaleY());
    }

    /** Whether {@code g} holds the highlight for tiles still to come. */
    static boolean holding(ViewGroup g) {
        return HELD.containsKey(g) && g.isFocused();
    }

    /**
     * {@code g} has its tiles: the highlight goes back to the one it was on, else the first. False when it still has
     * none (it keeps holding: more may come; {@link #release} when nothing will).
     */
    static boolean give(ViewGroup g) {
        if (!HELD.containsKey(g)) return false;
        if (!g.isFocused()) { // the highlight was moved on meanwhile: it stays there
            drop(g);
            return false;
        }
        View to = next(g);
        if (to == null) return false;
        to.requestFocus(); // before g stops holding it, so it never passes anywhere else
        drop(g);
        return true;
    }

    /** Where {@link #give} would put the highlight now: the view tagged as the one that had it, else the first; null with none (or when not holding). */
    static View next(ViewGroup g) {
        if (!HELD.containsKey(g)) return null;
        Object was = HELD.get(g);
        List<Object> tags = new ArrayList<>();
        for (int i = 0; i < g.getChildCount(); i++) tags.add(g.getChildAt(i).getTag());
        int at = target(tags, was);
        if (at < 0) return null;
        View to = g.getChildAt(at);
        if (was != NONE && !was.equals(to.getTag())) { // not among those directly inside: it may be further in (a row in a section)
            View deep = g.findViewWithTag(was);
            if (deep != null && deep != g) to = deep;
        }
        return to;
    }

    /** Nothing more is coming into {@code g}: if it's still holding the highlight, {@code elsewhere} moves it on. */
    static void release(ViewGroup g, Runnable elsewhere) {
        if (!HELD.containsKey(g)) return;
        if (g.isFocused()) elsewhere.run();
        drop(g);
    }

    private static void drop(ViewGroup g) {
        HELD.remove(g);
        g.setFocusable(false);
    }

    /** Where the highlight goes among tiles tagged {@code tags}: the one tagged {@code was}, else the first; -1 with none. */
    static int target(List<Object> tags, Object was) {
        return target(tags, was, 0);
    }

    /** The same, going to the one at {@code otherwise} (the last, when there are fewer) when none is tagged {@code was}. */
    static int target(List<Object> tags, Object was, int otherwise) {
        if (tags.isEmpty()) return -1;
        if (was != NONE) for (int i = 0; i < tags.size(); i++) if (was != null && was.equals(tags.get(i))) return i;
        return Math.max(0, Math.min(otherwise, tags.size() - 1));
    }

    /**
     * Where new tiles go when {@code next} only adds to what {@code shown} has, in the same order (another service's
     * answer mixed in): their places in {@code next}. Null when something shown has gone or moved: drawn anew then.
     */
    static List<Integer> inserts(List<?> shown, List<?> next) {
        List<Integer> out = new ArrayList<>();
        int s = 0;
        for (int i = 0; i < next.size(); i++) {
            if (s < shown.size() && shown.get(s).equals(next.get(i))) s++;
            else out.add(i);
        }
        return s == shown.size() ? out : null;
    }
}

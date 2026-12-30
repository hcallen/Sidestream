package app.rewind;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.widget.ScrollView;

/**
 * A screen's up-and-down scroller for rows of tiles (Home, Search, a channel's page). It does three things the plain
 * one doesn't (owner, 2026-12-24: the highlighted tile of the lowest row was cut by the screen's edge):
 * a highlighted tile is drawn larger than the place it rests in, and is brought on as it is drawn, with a little
 * room; and it stays where it is on the screen when the rows above it grow or shrink, whichever redraw did that
 * (a row growing a moment after its redraw pushed the tile down a little each time, till the edge cut it);
 * and Home's rows come on with their title ({@link #showsFrom}).
 */
final class TileScroll extends ScrollView {
    /** A place in the page that isn't known yet: the view hasn't been laid out. */
    static final int NOWHERE = Integer.MIN_VALUE;
    /** A scroll that was running ends where it was going, whatever a layout did meanwhile: the tile is looked at again after it. */
    private static final int SETTLE_MS = 300;

    private final int room;
    private final Rect grown = new Rect(), spot = new Rect();
    /** The view inside that has the highlight (a tile, or the row holding it while its tiles are drawn again), and where it is. */
    private View held;
    private final Place place = new Place();
    private java.util.function.BooleanSupplier keeps = () -> true;
    private java.util.function.IntUnaryOperator from = y -> y;
    private final Runnable whole = () -> {
        int off = off();
        if (off != 0) smoothScrollBy(0, off);
    };

    TileScroll(Context c) {
        super(c);
        room = Ui.dp(c, 4);
    }

    /** Only while {@code when} says so is the highlight kept in place (Home: once a key was pressed; before that it shows its top). */
    void keepsWhen(java.util.function.BooleanSupplier when) {
        keeps = when;
    }

    /** Where the page has to show from for a view at a height in it: {@code top} gives that (Home: the title of the view's row). */
    void showsFrom(java.util.function.IntUnaryOperator top) {
        from = top;
    }

    /** The highlight goes to {@code v}, and the page glides there as Android's own ▲ and ▼ do (only asking for the highlight snaps it there). */
    void goTo(View v) {
        v.getDrawingRect(spot);
        offsetDescendantRectToMyCoords(v, spot);
        int off = computeScrollDeltaToGetChildRectOnScreen(spot);
        if (off != 0) smoothScrollBy(0, off);
        v.requestFocus();
    }

    /**
     * What the page shows from, for a view at {@code y} in a page with rows at {@code tops}: its row's title, {@code room}
     * below the screen's edge; for the first row the very top; above every row the view itself.
     */
    static int rowFrom(int y, int[] tops, int room) {
        int row = -1;
        while (row + 1 < tops.length && tops[row + 1] <= y) row++;
        return row < 0 ? y : row == 0 ? 0 : tops[row] - room;
    }

    /**
     * Where the highlight is in the page, from one layout to the next: TileScroll's arithmetic, free of views. A
     * place is a view's top in the page (not on the screen); the page is scrolled by as much as it moved.
     */
    static final class Place {
        private Object tile;
        private int at = NOWHERE, tall, in;
        /** A row has the highlight for tiles still to come: there is no tile to bring on screen. */
        boolean holding;
        /** The last layout moved or resized the view that has the highlight. */
        boolean changed;

        /** The highlight moved to a view that is laid out: a tile (by its tag) at {@code top}. */
        void moved(Object tag, int top, int height) {
            tile = tag;
            at = top;
            tall = height;
            in = 0;
            holding = false;
        }

        /** The row the tile is in took the highlight while its tiles are drawn again: the tile's place is kept, as far below the row's top as it was. */
        void heldBy(int top, int height) {
            if (at == NOWHERE) tile = null; // never laid out: no place for the tile that comes back to take over
            else in += at - top;
            at = top;
            tall = height;
            holding = true;
        }

        /** The highlight went to a view drawn just now (no place yet): the same tile as before takes that one's place. */
        void drawn(Object tag) {
            at = at != NOWHERE && tile != null && tile.equals(tag) ? at + in : NOWHERE;
            tile = tag;
            tall = -1;
            in = 0;
            holding = false;
        }

        /** After a layout the view is at {@code top}: how far it moved in the page (0 while it had no place), which the page is scrolled by. */
        int laidOut(int top, int height) {
            int shift = at == NOWHERE ? 0 : top - at;
            changed = at != NOWHERE && (shift != 0 || height != tall);
            at = top;
            tall = height;
            return shift;
        }

        /** The highlight left the page. */
        void gone() {
            tile = null;
            at = NOWHERE;
            in = 0;
            holding = false;
        }
    }

    @Override
    protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
        int more = Ui.focusGrowth(rect.height()) + room;
        grown.set(rect.left, Math.min(rect.top - more, from.applyAsInt(rect.top)), rect.right, rect.bottom + more); // a copy: the rect is the caller's
        return super.computeScrollDeltaToGetChildRectOnScreen(grown);
    }

    @Override
    public void requestChildFocus(View child, View focused) {
        super.requestChildFocus(child, focused);
        if (focused == null || focused == held) return;
        if (!focused.isLaidOut()) place.drawn(focused.getTag());
        else if (held != null && Ui.isInside(held, focused)) place.heldBy(topIn(focused), focused.getHeight());
        else place.moved(focused.getTag(), topIn(focused), focused.getHeight());
        held = focused;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int scrolled = getScrollY();
        super.onLayout(changed, l, t, r, b);
        View f = findFocus();
        if (f == null || f == this) { // the highlight is elsewhere: nothing to keep
            held = null;
            place.gone();
            return;
        }
        if (f != held) return;
        int shift = place.laidOut(topIn(f), f.getHeight());
        if (!place.changed || !keeps.getAsBoolean()) return;
        if (shift != 0) scrollTo(getScrollX(), scrolled + shift); // (a scroll still running ends where it was going: see whole)
        if (place.holding) return;
        removeCallbacks(whole);
        postDelayed(whole, SETTLE_MS);
    }

    /** The highlighted view may be left cut by the screen's edge (a scroll to it was stopped): it's brought on whole. */
    void settle() {
        if (off() == 0) return;
        removeCallbacks(whole);
        postDelayed(whole, SETTLE_MS);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(whole);
        held = null;
        place.gone(); // nothing is carried over to when it is shown again
        super.onDetachedFromWindow();
    }

    /** How far the highlighted view inside is from being on screen whole, as it is drawn; 0 when it is, or when none is. */
    private int off() {
        View f = findFocus();
        if (f == null || f == this || !f.isLaidOut() || (f == held && place.holding)) return 0;
        f.getDrawingRect(spot);
        offsetDescendantRectToMyCoords(f, spot);
        return computeScrollDeltaToGetChildRectOnScreen(spot);
    }

    private int topIn(View v) {
        spot.set(0, 0, 0, 0);
        offsetDescendantRectToMyCoords(v, spot);
        return spot.top;
    }
}

package app.rewind;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** Views side by side on one line when they fit, with the gaps drawn in if that's what it takes; else on as few lines as they need. Each line is centred. */
@android.annotation.SuppressLint("ViewConstructor") // made in code only, never by the layout editor
final class Flow extends ViewGroup {
    private final int wide, tight, between;

    /** {@code wide}: the gap between two views, {@code tight}: how small it may get to keep one line, {@code between}: lines. In px. */
    Flow(Context c, int wide, int tight, int between) {
        super(c);
        this.wide = wide;
        this.tight = tight;
        this.between = between;
    }

    /** The gap that keeps all of these on one line; the wide one when no gap does. */
    static int gap(int[] widths, int room, int tight, int wide) {
        if (widths.length < 2) return wide;
        int left = room;
        for (int w : widths) left -= w;
        int each = Math.floorDiv(left, widths.length - 1);
        return each < tight ? wide : Math.min(each, wide);
    }

    /** Which line each goes on. */
    static int[] lines(int[] widths, int room, int gap) {
        int[] out = new int[widths.length];
        int x = 0, line = 0;
        for (int i = 0; i < widths.length; i++) {
            if (x > 0 && x + widths[i] > room) {
                line++;
                x = 0;
            }
            out[i] = line;
            x += widths[i] + gap;
        }
        return out;
    }

    /** How far in each starts, its line in the middle of the room. */
    static int[] starts(int[] widths, int[] lines, int room, int gap) {
        int[] out = new int[widths.length];
        for (int from = 0, to; from < widths.length; from = to) {
            int wide = -gap;
            for (to = from; to < widths.length && lines[to] == lines[from]; to++) wide += widths[to] + gap;
            int x = Math.max(0, (room - wide) / 2);
            for (int i = from; i < to; i++) {
                out[i] = x;
                x += widths[i] + gap;
            }
        }
        return out;
    }

    private int[] widths() {
        int[] w = new int[getChildCount()];
        for (int i = 0; i < w.length; i++) w[i] = getChildAt(i).getMeasuredWidth();
        return w;
    }

    private int tallest() {
        int h = 0;
        for (int i = 0; i < getChildCount(); i++) h = Math.max(h, getChildAt(i).getMeasuredHeight());
        return h;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), room = width - getPaddingLeft() - getPaddingRight();
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        }
        int[] w = widths(), line = lines(w, room, gap(w, room, tight, wide));
        int n = w.length == 0 ? 0 : line[w.length - 1] + 1;
        setMeasuredDimension(width, getPaddingTop() + getPaddingBottom() + n * tallest() + Math.max(0, n - 1) * between);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int room = r - l - getPaddingLeft() - getPaddingRight(), tall = tallest();
        int[] w = widths();
        int gap = gap(w, room, tight, wide);
        int[] line = lines(w, room, gap), start = starts(w, line, room, gap);
        for (int i = 0; i < w.length; i++) {
            View v = getChildAt(i);
            int x = getPaddingLeft() + start[i];
            int top = getPaddingTop() + line[i] * (tall + between) + (tall - v.getMeasuredHeight()) / 2;
            v.layout(x, top, x + w[i], top + v.getMeasuredHeight());
        }
    }
}

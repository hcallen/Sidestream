package app.rewind;

/**
 * How big a stream's bars (who's live, the seek bar) are drawn for the window it plays in: as designed on the whole
 * screen, smaller in a multi-view window, where they'd otherwise fill it (owner, 2026-12-23). Spacing and pictures
 * shrink with the window; text shrinks more gently and never below {@link #SMALLEST_SP}, so it can still be read.
 */
final class BarSize {
    /** The smallest share a window counts as, and the smallest text (sp) a bar shows. */
    static final float SMALLEST = 0.25f, SMALLEST_SP = 11f;

    private BarSize() {
    }

    /**
     * The window's share of the screen, by its tighter side, to the nearest twentieth: 1 for the whole screen (and
     * before anything is laid out), 0.5 for one of four.
     */
    static float of(int w, int h, int screenW, int screenH) {
        if (w <= 0 || h <= 0 || screenW <= 0 || screenH <= 0) return 1;
        float k = Math.min((float) w / screenW, (float) h / screenH);
        return Math.max(SMALLEST, Math.min(1, Math.round(k * 20) / 20f));
    }

    /** A length (dp) for a window of share {@code k}. */
    static float dp(float full, float k) {
        return full * k;
    }

    /** A text size (sp): half as far down as the lengths go, and never under the smallest (text already smaller stays). */
    static float sp(float full, float k) {
        return k >= 1 ? full : Math.max(Math.min(full, SMALLEST_SP), full * (float) Math.sqrt(k));
    }

    /** A title's lines: two with room for them, one in a small window. */
    static int titleLines(float k) {
        return k < 0.7f ? 1 : 2;
    }
}

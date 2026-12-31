package app.rewind;

import android.app.Activity;

/** Stops playback after a while; it carries on across streams until it goes off. */
final class SleepTimer {
    /** Minutes: off, then by half hours up to 3 hours. */
    private static final int[] STEPS = {0, 30, 60, 90, 120, 150, 180};
    private static volatile long endsAt;
    private static volatile boolean atEnd;
    private static final Runnable fire = () -> {
        endsAt = 0;
        atEnd = false;
        MultiView a = App.showing(MultiView.class); // also with a system message over it, where it plays on
        if (a != null) {
            a.finish();
            Ui.notice(Provider.app, I18n.t("Sleep timer: playback stopped"));
        }
    };

    private SleepTimer() {
    }

    /** It is set: playback stops by itself, after a while or at the stream's end. */
    static boolean on() {
        return atEnd || endsAt != 0;
    }

    /** It is counting down: what {@link #label} says changes by itself. */
    static boolean counting() {
        return !atEnd && endsAt != 0;
    }

    static String label() {
        if (atEnd) return "End of video";
        if (endsAt == 0) return "Off";
        long min = Math.max(1, (endsAt - System.currentTimeMillis() + 59_999) / 60_000);
        if (min < 60) return I18n.f("%d min left", min);
        return min % 60 == 0 ? I18n.f("%d h left", min / 60) : I18n.f("%d h %d min left", min / 60, min % 60);
    }

    /** Called when a stream ends, past or live. Returns true if playback was stopped by the timer. */
    static boolean onVideoEnded(Activity a) {
        if (!atEnd) return false;
        atEnd = false;
        App.MAIN.removeCallbacks(fire);
        endsAt = 0;
        if (a != null && !a.isFinishing()) a.finish();
        Ui.notice(Provider.app, I18n.t("Sleep timer: stopped at end of video"));
        return true;
    }

    /** Stops at the end of the stream on screen. */
    static boolean atEnd() {
        return atEnd;
    }

    /** Every choice, for the options sub-menu: Off, the times, End of video. */
    static String[] choices() {
        String[] out = new String[STEPS.length + 1];
        for (int i = 0; i < STEPS.length; i++) {
            int m = STEPS[i];
            out[i] = m == 0 ? "Off" : I18n.span(m);
        }
        out[STEPS.length] = "End of video";
        return out;
    }

    /** The ticked choice: Off or End of video; a running timer has none (its row shows the time left). */
    static int choiceIndex() {
        return atEnd ? STEPS.length : endsAt == 0 ? 0 : -1;
    }

    /** Sets the timer to {@link #choices}[i], counting from now. */
    static void set(int i) {
        App.MAIN.removeCallbacks(fire);
        atEnd = i >= STEPS.length;
        long ms = atEnd || i <= 0 ? 0 : STEPS[i] * 60_000L;
        endsAt = ms == 0 ? 0 : System.currentTimeMillis() + ms;
        if (ms > 0) App.MAIN.postDelayed(fire, ms);
        Activity on = App.current();
        if (on instanceof MultiView) ((MultiView) on).sleepChanged();
    }

    /** Off → every 30 min up to 3 h → End of video → Off. */
    static void next() {
        set(after(atEnd, endsAt == 0 ? -1 : (endsAt - System.currentTimeMillis()) / 60_000));
    }

    /** The choice after the one that's on ({@code left}: whole minutes to go, under 0 with no time set). */
    static int after(boolean atEnd, long left) {
        if (atEnd) return 0;
        int cur = left < 0 ? 0 : STEPS.length - 1;
        for (int i = STEPS.length - 1; left >= 0 && i > 0; i--) if (left <= STEPS[i]) cur = i;
        return cur + 1;
    }
}

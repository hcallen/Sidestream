package app.rewind;

import android.app.ActivityManager;
import android.content.Context;
import android.os.SystemClock;

import java.util.function.LongSupplier;

/**
 * The TV running short of memory while Sidestream is on screen (owner, 2026-12-29: adjust on the fly, as WorldTV does).
 * For a while after Android says so, streams load less far ahead and no Twitch player is kept ready, as in low memory
 * mode, unless someone turned that mode off ({@link Store#shortOfMemory}). The session's log says when the mode comes on
 * or goes off, why, and how much memory was free.
 */
final class MemoryWatch {
    /** How long after Android last said so: long enough not to go back and forth, and over by itself. */
    static final long LASTS_MS = 10 * 60_000;
    /** Long ago: not since Sidestream started. */
    private static volatile long saidAt = Long.MIN_VALUE / 2;
    /** {@link Store#mayAdjustMemory} as last seen: players ask many times a second, while they load. */
    private static volatile boolean mayAdjust = true;
    /** Whether the mode is turned on in Settings, as last seen. */
    private static volatile boolean turnedOn;
    /** What the log last said of the mode; empty: nothing yet in this session. */
    private static String told = "";
    private static final Runnable OVER = () -> tell(new Store(Provider.app));

    private MemoryWatch() {
    }

    /** Android says the TV is short of memory. Main thread. */
    static void low() {
        low(SystemClock.uptimeMillis());
        tell(new Store(Provider.app));
        App.MAIN.removeCallbacks(OVER);
        App.MAIN.postDelayed(OVER, LASTS_MS);
    }

    static void low(long now) {
        saidAt = now;
    }

    static boolean isShort() {
        return isShort(SystemClock.uptimeMillis());
    }

    static boolean isShort(long now) {
        return now - saidAt < LASTS_MS;
    }

    /** Whether a playing stream should load less far ahead for now ({@link Store#shortOfMemory}); follows the setting while it plays. */
    static boolean adjusting() {
        return turnedOn || mayAdjust && isShort();
    }

    /** A session begins: its log says so when the mode is on. */
    static synchronized void started(Store store) {
        told = "";
        tell(store);
    }

    /** The mode may have changed (the setting, a restored setup, Android's word, or the time since): the log says so if it did. */
    static void tell(Store store) {
        tell(store, () -> {
            ActivityManager.MemoryInfo mem = TvSpecs.memory(Provider.app);
            return mem == null ? -1 : mem.availMem;
        });
    }

    static synchronized void tell(Store store, LongSupplier free) {
        mayAdjust = store.mayAdjustMemory();
        turnedOn = store.lowMemory();
        boolean on = store.shortOfMemory();
        String now = !on ? "Off · Reason: " + (!mayAdjust ? "Turned off in Settings" : told.startsWith("On for now") ? "No low memory for a while" : "Settings restored")
                : !store.lowMemory() ? "On for now · Reason: The TV ran low on memory"
                : "On · Reason: Turned on in Settings";
        boolean wasOn = told.startsWith("On");
        if (now.equals(told) || !on && !wasOn) return;
        told = now;
        long bytes = on ? free.getAsLong() : -1;
        Crashes.note("Low memory mode: " + now + (bytes < 0 ? "" : " · Free memory: " + Stats.bytes(bytes)));
    }

    /**
     * As a stream starts: from Android 14 on, an app on screen isn't told any more, so it asks. {@code twitch}: the stream
     * may be about to take over the Twitch player kept ready, so that stays.
     */
    static void check(Context c, Store store, boolean twitch) {
        if (!store.mayAdjustMemory()) return;
        ActivityManager.MemoryInfo mem = TvSpecs.memory(c);
        if (mem == null || !mem.lowMemory) return;
        if (!isShort()) Crashes.note("Memory: Low as a stream starts · Free memory: " + Stats.bytes(mem.availMem)); // once, not for every stream
        low();
        ImageLoader.trim(false);
        if (twitch) return;
        TwitchWarm.drop();
        TwitchReady.trim();
    }
}

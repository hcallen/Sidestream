package app.rewind;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.upstream.BandwidthMeter;
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter;

/**
 * How fast this TV's connection is, kept from one run to the next. A player picks its first quality by it: knowing
 * nothing, every first stream after a start began at 480p and only went up 12 s later (owner, 2026-12-31: "it start me
 * at 480p"). One measure for all players, as they share the connection: with several playing it adds up what they all load. Only on this TV: not in backups or sync.
 */
@UnstableApi
final class LineSpeed {
    private static final String KEY = "bitsPerSecond";
    /** Kept within what a stream can need and a wrong measure can do: 1 to 50 Mb/s. */
    private static final long LEAST = 1_000_000, MOST = 50_000_000;
    private static BandwidthMeter meter;
    /** What the measure started from: it says so again after the network was gone, which isn't a measure. */
    static long from;

    private LineSpeed() {
    }

    private static SharedPreferences kept(Context c) {
        return c.getSharedPreferences("lineSpeed", Context.MODE_PRIVATE);
    }

    /** The players' measure, starting from what was last kept (nothing kept: Media3's own guess for the country and network). */
    static synchronized BandwidthMeter meter(Context c) {
        if (meter != null) return meter;
        DefaultBandwidthMeter.Builder b = new DefaultBandwidthMeter.Builder(c.getApplicationContext());
        long last = last(c);
        if (last > 0) b.setInitialBitrateEstimate(last);
        meter = b.build();
        from = meter.getBitrateEstimate();
        return meter;
    }

    /** What was kept; 0: nothing. */
    static long last(Context c) {
        long v = kept(c).getLong(KEY, 0);
        return v <= 0 ? 0 : Math.max(LEAST, Math.min(MOST, v));
    }

    /** Keeps what is measured now, when it has changed by a tenth or more. */
    static void keep(Context c, long bitsPerSecond) {
        if (bitsPerSecond <= 0 || bitsPerSecond == from || !worthKeeping(kept(c).getLong(KEY, 0), bitsPerSecond)) return;
        kept(c).edit().putLong(KEY, bitsPerSecond).apply();
    }

    static boolean worthKeeping(long had, long now) {
        return Math.abs(now - had) * 10 >= had;
    }
}

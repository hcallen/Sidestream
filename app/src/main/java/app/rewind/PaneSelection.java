package app.rewind;

import androidx.media3.common.Format;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.util.Clock;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.source.chunk.MediaChunk;
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator;
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection;
import androidx.media3.exoplayer.upstream.BandwidthMeter;

import com.google.common.collect.ImmutableList;

import java.util.List;

/**
 * Picks a stream's quality within what its pane is worth showing. The limit moves with the pane (streams
 * added or removed, another layout, a stream put in the main view) and the quality follows at the next
 * segment. A limit in the player's track settings would instead throw the buffer away: live HLS then
 * stalls for a moment every time the panes change.
 */
@UnstableApi
final class PaneSelection extends AdaptiveTrackSelection.Factory {
    /** Set on the main thread, read on the player's while it loads. */
    static final class Limit {
        /** The tallest picture; 0 for any. */
        volatile int height;
        /** The highest rate; Integer.MAX_VALUE for any. */
        volatile int rate = Integer.MAX_VALUE;
        /** The height is one the viewer chose, not what Auto gives the pane. */
        volatile boolean chosen;

        boolean allows(Format f) {
            return fits(f, height, rate, chosen);
        }

        /** Whether this changed anything. */
        boolean set(int height, int rate, boolean chosen) {
            if (this.height == height && this.rate == rate && this.chosen == chosen) return false;
            this.height = height;
            this.rate = rate;
            this.chosen = chosen;
            return true;
        }
    }

    /** What counts as loaded ahead with a small buffer, once this much really is: see {@link #loaded}. */
    private static final long SOME_US = 3_000_000;
    /** What counts as loaded while the quality now isn't to play any more: enough to go up, and too little to put off going down. */
    private static final long LEAVES_US = AdaptiveTrackSelection.DEFAULT_MIN_DURATION_FOR_QUALITY_INCREASE_MS * 1000L;
    private final Limit limit;
    private final java.util.function.BooleanSupplier small;

    /** {@code small}: whether only little is loaded ahead now ({@link NativeStream.PaneLoadControl}). */
    PaneSelection(Limit limit, java.util.function.BooleanSupplier small) {
        this.limit = limit;
        this.small = small;
    }

    /**
     * How much the choice takes to be loaded ahead. Media3 goes up in quality only with 10 s loaded, not counting the
     * last piece: with a small buffer and a service's long pieces (10 s in Kick's past streams) that never came, and a
     * stream stayed as blurry as it started. There the connection's speed alone decides, unless playback is about to run out.
     */
    static long loaded(long bufferedUs, boolean small) {
        return small && bufferedUs >= SOME_US ? Math.max(bufferedUs, AdaptiveTrackSelection.DEFAULT_MIN_DURATION_FOR_QUALITY_INCREASE_MS * 1000L) : bufferedUs;
    }

    /**
     * Whether a quality is within the limit. One listed without a size or rate can't be judged there, and is.
     * {@code chosen}: the height was chosen by hand, and the rate then counts only where no height is listed: 1080p
     * refused a Kick stream's 1080p for its rate, and gave 720p (2026-12-31).
     */
    static boolean fits(Format f, int height, int rate, boolean chosen) {
        if (height > 0 && f.height != Format.NO_VALUE) {
            if (f.height > height) return false;
            if (chosen) return true;
        }
        return f.bitrate == Format.NO_VALUE || f.bitrate <= rate;
    }

    /**
     * Whether {@code better} shows a taller picture than {@code f} for no more data. Media3 takes the highest rate for the
     * best picture; a streamer who sends little has a 1080p that takes less than the 720p the service makes of it (Kick,
     * owner, 2027-01-01), and that stream stayed at 720p.
     */
    static boolean beats(Format better, Format f) {
        return f.height != Format.NO_VALUE && better.height > f.height
                && better.bitrate != Format.NO_VALUE && f.bitrate != Format.NO_VALUE && better.bitrate <= f.bitrate;
    }

    @Override
    protected AdaptiveTrackSelection createAdaptiveTrackSelection(TrackGroup group, int[] tracks, int type,
            BandwidthMeter meter, ImmutableList<AdaptiveTrackSelection.AdaptationCheckpoint> checkpoints) {
        // The settings of AdaptiveTrackSelection.Factory(), as before.
        return new AdaptiveTrackSelection(group, tracks, type, meter,
                AdaptiveTrackSelection.DEFAULT_MIN_DURATION_FOR_QUALITY_INCREASE_MS, AdaptiveTrackSelection.DEFAULT_MAX_DURATION_FOR_QUALITY_DECREASE_MS,
                AdaptiveTrackSelection.DEFAULT_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS, AdaptiveTrackSelection.DEFAULT_MAX_WIDTH_TO_DISCARD,
                AdaptiveTrackSelection.DEFAULT_MAX_HEIGHT_TO_DISCARD, AdaptiveTrackSelection.DEFAULT_BANDWIDTH_FRACTION,
                AdaptiveTrackSelection.DEFAULT_BUFFERED_FRACTION_TO_LIVE_EDGE_FOR_QUALITY_INCREASE, checkpoints, Clock.DEFAULT) {
            @Override
            protected boolean canSelectFormat(Format format, int trackBitrate, long effectiveBitrate) {
                // When nothing fits, the lowest quality plays.
                return limit.allows(format) && !beaten(format) && super.canSelectFormat(format, trackBitrate, effectiveBitrate);
            }

            /** Whether another quality that may play here {@link #beats} this one (not one that just failed to load). */
            private boolean beaten(Format f) {
                long now = android.os.SystemClock.elapsedRealtime(); // the clock Media3 leaves a quality out by
                for (int i = 0; i < length(); i++) if (beats(getFormat(i), f) && limit.allows(getFormat(i)) && !isTrackExcluded(i, now)) return true;
                return false;
            }

            @Override
            public void updateSelectedTrack(long positionUs, long bufferedUs, long availableUs, List<? extends MediaChunk> queue, MediaChunkIterator[] next) {
                // With plenty loaded it puts off going down, and with little going up. Right for a slow connection; but one
                // that isn't to play any more (a lower quality was asked for) would then stay, as the buffer stays full.
                Format now = queue.isEmpty() ? getSelectedFormat() : queue.get(queue.size() - 1).trackFormat;
                super.updateSelectedTrack(positionUs, !limit.allows(now) || beaten(now) ? LEAVES_US : loaded(bufferedUs, small.getAsBoolean()), availableUs, queue, next);
            }
        };
    }
}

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

        /** Whether this changed anything. */
        boolean set(int height, int rate) {
            if (this.height == height && this.rate == rate) return false;
            this.height = height;
            this.rate = rate;
            return true;
        }
    }

    /** What counts as loaded ahead with a small buffer, once this much really is: see {@link #loaded}. */
    private static final long SOME_US = 3_000_000;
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

    /** Whether a quality is within the limit. One listed without a size or rate can't be judged there, and is. */
    static boolean fits(Format f, int height, int rate) {
        if (height > 0 && f.height != Format.NO_VALUE && f.height > height) return false;
        return f.bitrate == Format.NO_VALUE || f.bitrate <= rate;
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
                return fits(format, limit.height, limit.rate) && super.canSelectFormat(format, trackBitrate, effectiveBitrate);
            }

            @Override
            public void updateSelectedTrack(long positionUs, long bufferedUs, long availableUs, List<? extends MediaChunk> queue, MediaChunkIterator[] next) {
                // With plenty loaded it puts off going down, which is right for a slow connection; but a lower
                // quality that was asked for would then never come, as the buffer stays full.
                Format now = queue.isEmpty() ? getSelectedFormat() : queue.get(queue.size() - 1).trackFormat;
                super.updateSelectedTrack(positionUs, fits(now, limit.height, limit.rate) ? loaded(bufferedUs, small.getAsBoolean()) : 0, availableUs, queue, next);
            }
        };
    }
}

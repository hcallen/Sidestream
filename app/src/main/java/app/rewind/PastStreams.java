package app.rewind;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Each channel's past streams, asked once for everyone who wants them: Home's Past streams and the group rows (on Home
 * and in Groups) want the same channels at the same moment, after each check of who's live. The second to ask waits for
 * the first's answer, or takes it if it came in the last few minutes, instead of asking the service again.
 */
final class PastStreams {
    /** How long a channel's answer is good for: the rows (Home's and the groups') load again after this long. */
    static final long KEEP_MS = 5 * 60_000;
    /** A channel that didn't answer is asked again after this long, as the rows do. */
    static final long RETRY_MS = 60_000;
    /** Channels kept at most (the least recently asked go first), and streams kept of each: a row's worth at most. */
    static final int MAX_CHANNELS = 64, MAX_STREAMS = 50;

    /** Each channel's answer, by {@link LiveState#key}; asked once for everyone asking at the same time. */
    private static final Recent<List<Video>> KEPT = new Recent<>(MAX_CHANNELS, KEEP_MS);
    /** Channels that didn't answer: everyone asking within the minute gets the same, and they're asked again after it. */
    private static final Recent<IOException> FAILED = new Recent<>(MAX_CHANNELS, RETRY_MS);

    private PastStreams() {
    }

    interface Source {
        List<Video> videos(Channel c) throws IOException;
    }

    /** The channel's past streams (not the one it has on now), newest as the service lists them. Waits for one ask already on its way. */
    static List<Video> of(Channel c) throws IOException {
        return of(c, ch -> Provider.of(ch.service).videos(ch), System::currentTimeMillis);
    }

    static List<Video> of(Channel c, Source source, long now) throws IOException {
        return of(c, source, () -> now);
    }

    private static List<Video> of(Channel c, Source source, LongSupplier clock) throws IOException {
        String key = LiveState.key(c);
        List<Video> got = KEPT.fetch(key, clock, () -> {
            IOException failed = FAILED.get(key, clock.getAsLong());
            if (failed != null) throw failed;
            try {
                return past(source.videos(c));
            } catch (IOException e) {
                // Given up on (the screen that asked was closed): nothing to remember, and one still waiting asks itself.
                if (!Workers.wasCancelled(e)) FAILED.put(key, e, clock.getAsLong());
                throw e;
            }
        });
        return new ArrayList<>(got); // each asker's own list: one may sort or trim it
    }

    /** You asked again: the channel's last failure doesn't answer for it. */
    static void again(Channel c) {
        FAILED.forget(LiveState.key(c));
    }

    /** The streams that are over, as many as a row can show. */
    static List<Video> past(List<Video> all) {
        List<Video> out = new ArrayList<>();
        if (all != null) for (Video v : all) {
            if (v.live) continue;
            out.add(v);
            if (out.size() >= MAX_STREAMS) break;
        }
        return out;
    }

    /** For tests: nothing kept. */
    static void clear() {
        KEPT.clear();
        FAILED.clear();
    }

    static int size() {
        return KEPT.size();
    }
}

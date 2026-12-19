package app.rewind;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** What to fetch now: not something already on its way, nor what failed a moment ago (see {@link ImageLoader#deferRetry}). */
final class Asks<K> {
    private final Set<K> onItsWay = new HashSet<>();
    private final Map<K, Long> failedAt = new HashMap<>();

    /** Whether to fetch it now; {@link #done} says how that went. */
    synchronized boolean ask(K what, long now) {
        return !ImageLoader.deferRetry(false, failedAt.get(what), now) && onItsWay.add(what);
    }

    synchronized void done(K what, boolean loaded, long now) {
        onItsWay.remove(what);
        if (loaded) failedAt.remove(what);
        else failedAt.put(what, now);
    }
}

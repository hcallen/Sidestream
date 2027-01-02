package app.rewind;

import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A few recent results by what they're for, each kept a short while: going back to one (Clear, another filter and
 * back) shows it again without asking the services. The least recently used goes first; plain Java, so tests run it.
 */
final class Recent<V> {
    private final int max;
    private final long keepMs;
    private final LinkedHashMap<String, Object[]> map = new LinkedHashMap<>(8, 0.75f, true);

    Recent(int max, long keepMs) {
        this.max = max;
        this.keepMs = keepMs;
    }

    /** Kept until the newer ones push it out, however old ({@link #keep(String, java.util.function.Supplier)}). */
    Recent(int max) {
        this(max, Long.MAX_VALUE);
    }

    /** What was kept for this key, or null when there's none or it's older than the time it's kept for. */
    @SuppressWarnings("unchecked")
    synchronized V get(String key, long now) {
        Object[] e = map.get(key);
        if (e == null) return null;
        if (now - (Long) e[1] >= keepMs || now < (Long) e[1]) {
            map.remove(key);
            return null;
        }
        return (V) e[0];
    }

    synchronized void put(String key, V value, long now) {
        map.put(key, new Object[]{value, now});
        for (Iterator<Map.Entry<String, Object[]>> it = map.entrySet().iterator(); map.size() > max && it.hasNext(); ) {
            it.next();
            it.remove();
        }
    }

    /**
     * What's kept for this key, or a new one made and kept now (made while holding the lock: keep it cheap). Nothing
     * made (null) is not kept: it doesn't push out one that was, and it is made again next time.
     */
    synchronized V keep(String key, long now, java.util.function.Supplier<V> make) {
        V had = get(key, now);
        if (had != null) return had;
        V made = make.get();
        if (made != null) put(key, made, now);
        return made;
    }

    /** {@link #keep(String, long, java.util.function.Supplier)} for those kept however old ({@link #Recent(int)}). */
    V keep(String key, java.util.function.Supplier<V> make) {
        return keep(key, 0, make);
    }

    /** One fetch per key at a time, for {@link #fetch}. */
    private final Workers.PerKey fetching = new Workers.PerKey();

    /**
     * What's kept for this key, or fetched and kept ({@code clock} says when). One fetch per key at a time: those asking
     * for it meanwhile wait, then take its answer instead of each fetching again; other keys aren't held up. A fetch
     * that fails keeps nothing (the next one asks again), and neither does one that gives nothing (null).
     */
    V fetch(String key, java.util.function.LongSupplier clock, Cached.Fetch<V> fetch) throws IOException {
        V had = get(key, clock.getAsLong());
        if (had != null) return had;
        try {
            return fetching.run(key, () -> {
                V kept = get(key, clock.getAsLong()); // by the one this waited for
                if (kept != null) return kept;
                V got = fetch.get();
                if (got != null) put(key, got, clock.getAsLong());
                return got;
            });
        } catch (IOException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    synchronized void forget(String key) {
        map.remove(key);
    }

    synchronized void clear() {
        map.clear();
    }

    synchronized int size() {
        return map.size();
    }
}

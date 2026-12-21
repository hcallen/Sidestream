package app.rewind;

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

    /** What's kept for this key, or a new one made and kept now (made while holding the lock: keep it cheap). */
    synchronized V keep(String key, long now, java.util.function.Supplier<V> make) {
        V had = get(key, now);
        if (had != null) return had;
        V made = make.get();
        put(key, made, now);
        return made;
    }

    synchronized void clear() {
        map.clear();
    }

    synchronized int size() {
        return map.size();
    }
}

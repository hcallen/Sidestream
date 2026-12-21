package app.rewind;

import java.io.IOException;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Something fetched and kept for a while (a service's list of who's live). One fetch at a time: screens asking
 * together (home, Search, the pop-ups) wait for the same answer instead of each starting their own. One that is
 * cancelled while it waits stops waiting, so it doesn't keep a shared thread ({@link Workers}) for nothing.
 */
final class Cached<T> {
    interface Fetch<T> {
        T get() throws IOException;
    }

    private static final class Held<T> {
        final T value;
        final long at;

        Held(T value, long at) {
            this.value = value;
            this.at = at;
        }
    }

    private final long keepMs;
    private final ReentrantLock fetching = new ReentrantLock();
    private volatile Held<T> held;
    /** How many times {@link #forget} was called: a fetch it overtook isn't kept. */
    private volatile int changes;
    /** How many fetches have ended, and how the last one failed (null: it didn't, or it was only cancelled). */
    private volatile int ended;
    private IOException lastFailed;

    Cached(long keepMs) {
        this.keepMs = keepMs;
    }

    /** What's kept, or null when there's nothing or it is too old. Never waits. */
    T peek() {
        Held<T> h = held;
        long age = h == null ? 0 : System.currentTimeMillis() - h.at;
        return h != null && age >= 0 && age < keepMs ? h.value : null;
    }

    /**
     * What's kept, fetched first when there's nothing or it is too old. A fetch that fails keeps nothing: the next
     * one asks again. But those that waited for it get its failure, rather than each fetching again in turn (three
     * screens behind a service that times out would otherwise wait three timeouts).
     */
    T get(Fetch<T> fetch) throws IOException {
        T v = peek();
        if (v != null) return v;
        int seen = ended;
        try {
            fetching.lockInterruptibly();
        } catch (InterruptedException e) {
            throw Workers.cancelled();
        }
        try {
            v = peek(); // someone else fetched it while this waited
            if (v != null) return v;
            if (ended != seen && lastFailed != null) throw lastFailed; // and it failed: that answer, not another wait
            int before = stamp();
            lastFailed = null;
            try {
                v = fetch.get();
            } catch (IOException e) {
                if (!Workers.wasCancelled(e)) lastFailed = e; // a cancelled one: whoever waits asks for itself
                throw e;
            } finally {
                ended++;
            }
            put(v, before); // not one that changed while it was fetched
            return v;
        } finally {
            fetching.unlock();
        }
    }

    /** Taken before measuring something to {@link #put}: a {@link #forget} after it makes that measure too old. */
    int stamp() {
        return changes;
    }

    /** Keeps a value measured since {@code since} (a {@link #stamp}), as if just fetched: not if it changed meanwhile. */
    synchronized void put(T value, int since) {
        if (since == changes) held = new Held<>(value, System.currentTimeMillis());
    }

    /** It has changed: the next {@link #get} fetches again. */
    synchronized void forget() {
        changes++;
        held = null;
    }
}

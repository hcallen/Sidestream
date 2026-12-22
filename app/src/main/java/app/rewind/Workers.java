package app.rewind;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Background threads shared by every screen: reused instead of started for each refresh, and gone when idle. */
final class Workers {
    /** Lists, channels and pages fetched in parallel. */
    private static final ExecutorService NET = make(6, "fetch");
    /** Pictures for cards and logos. */
    static final ExecutorService IMAGES = make(4, "images");
    /** Look-ups someone is waiting on. Keep one batch in reserve when the network is slow. */
    private static final ThreadPoolExecutor ASKED = make(6, "asked", 6);
    /**
     * The services a check of who's live asks, one thread each, started at once: never queued behind other fetches
     * (past streams for a list can fill {@link #NET}), since a check gives them only a few seconds to answer. As many
     * as the checks running together need (a few services each), and gone when idle.
     */
    private static final ThreadPoolExecutor CHECKS = new ThreadPoolExecutor(0, Integer.MAX_VALUE, 30, TimeUnit.SECONDS,
            new java.util.concurrent.SynchronousQueue<>(), named("live-check"));

    private Workers() {
    }

    private static ExecutorService make(int n, String name) {
        return make(n, name, Integer.MAX_VALUE);
    }

    private static ThreadPoolExecutor make(int n, String name, int waiting) {
        return make(n, name, waiting, 30);
    }

    /**
     * {@code n} threads called {@code name} with at most {@code waiting} tasks in line (more are turned away), gone
     * after {@code idleSeconds} with nothing to do. All are core threads: with a bounded line, threads past the core
     * ones only start once the line is full, so fewer core threads would run tasks one by one.
     */
    static ThreadPoolExecutor make(int n, String name, int waiting, int idleSeconds) {
        ThreadPoolExecutor p = new ThreadPoolExecutor(n, n, idleSeconds, TimeUnit.SECONDS, new LinkedBlockingQueue<>(waiting), named(name));
        p.allowCoreThreadTimeOut(true);
        return p;
    }

    /** Background threads called {@code name}: they don't keep the app from closing. */
    private static java.util.concurrent.ThreadFactory named(String name) {
        return r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        };
    }

    /** One fetch on the shared threads. */
    static void run(Runnable r) {
        NET.execute(r);
    }

    /** Independent of refreshes. If full, tell the caller immediately so it can end its wait. */
    static boolean asked(Runnable r) {
        try {
            ASKED.execute(r);
            return true;
        } catch (java.util.concurrent.RejectedExecutionException full) {
            return false;
        }
    }

    /** Every look-up thread busy and the queue full: a new one would be turned away. */
    static boolean askedFull() {
        return ASKED.getActiveCount() >= ASKED.getMaximumPoolSize() && ASKED.getQueue().remainingCapacity() == 0;
    }

    /** A closed menu drops its queued work. A fetch already in progress can still serve the player. */
    static void withdraw(Runnable r) {
        ASKED.remove(r);
    }

    /** One refresh's fetches on the shared threads; shutdownNow() cancels only these. */
    static Batch batch() {
        return new Batch();
    }

    /** A check of who's live: each service's question starts at once ({@link #CHECKS}). */
    static Batch checks() {
        return new Batch(CHECKS);
    }

    /** The same on threads of the caller's own (emote pictures load on theirs, not on the ones screens fetch with). */
    static Batch batch(ExecutorService on) {
        return new Batch(on);
    }

    static final class Batch {
        private final List<Future<?>> started = new ArrayList<>();
        private final ExecutorService on;

        Batch() {
            this(NET);
        }

        Batch(ExecutorService on) {
            this.on = on;
        }

        synchronized <T> Future<T> submit(Callable<T> task) {
            Future<T> f = on.submit(task);
            started.add(f);
            return f;
        }

        synchronized void shutdownNow() {
            for (Future<?> f : started) f.cancel(true);
            started.clear();
        }
    }

    /**
     * Runs every task, at most {@code width} at a time, and waits for them all: one request per followed channel,
     * a few together rather than in a row. On threads of its own, because the caller is already on a shared one and
     * waiting there for more of them could leave none free. Results in the tasks' order, null where a task failed.
     * Interrupted (the check was cancelled): stops what's left and says so.
     */
    static <T> List<T> atOnce(int width, List<? extends Callable<T>> tasks) throws java.io.InterruptedIOException {
        return atOnce(width, tasks, 0);
    }

    /** The same; {@code withinMs} over 0: all of them together get that long, and what hasn't answered by then counts as failed. */
    static <T> List<T> atOnce(int width, List<? extends Callable<T>> tasks, long withinMs) throws java.io.InterruptedIOException {
        List<T> out = new ArrayList<>(java.util.Collections.nCopies(tasks.size(), (T) null));
        if (tasks.isEmpty()) return out;
        Runnable step = STEP.get();
        ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(Math.max(1, Math.min(width, tasks.size())), r -> {
            Thread t = new Thread(r, "fetch-some");
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<T>> fs = new ArrayList<>();
            for (Callable<T> t : tasks) fs.add(pool.submit(step == null ? t : counted(t, step)));
            if (!inTurn(fs, withinMs, out::set)) throw cancelled();
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    /** Who {@link #atOnce}, called on this thread, tells as each of its tasks ends ({@link #counting}). */
    private static final ThreadLocal<Runnable> STEP = new ThreadLocal<>();

    /**
     * Runs {@code work} here with {@code step} told as each task of the {@link #atOnce} calls it makes on this thread
     * ends, answered or not: how a check of who's live counts the channels a service has looked at.
     */
    static <T> T counting(Runnable step, Callable<T> work) throws Exception {
        STEP.set(step);
        try {
            return work.call();
        } finally {
            STEP.remove();
        }
    }

    private static <T> Callable<T> counted(Callable<T> task, Runnable step) {
        return () -> {
            try {
                return task.call();
            } finally {
                step.run();
            }
        };
    }

    /**
     * Whether a fetch that failed with {@code e} was only given up on (its screen closed) rather than unanswered: that
     * says nothing about the service, so it isn't remembered as a failure. A time-out is a real failure.
     */
    static boolean wasCancelled(java.io.IOException e) {
        return Thread.currentThread().isInterrupted()
                || e instanceof java.io.InterruptedIOException && !(e instanceof java.net.SocketTimeoutException);
    }

    /** What a wait throws when its thread was interrupted; marks the thread as interrupted again, so its caller can tell too. */
    static java.io.InterruptedIOException cancelled() {
        Thread.currentThread().interrupt();
        return new java.io.InterruptedIOException("cancelled");
    }

    /** What {@link #inTurn} hands over for each task: its place and its result, null when it failed or ran out of time. */
    interface Got<T> {
        void got(int index, T result);
    }

    /**
     * Waits for each task in order and hands over its result. {@code withinMs} over 0: all of them together get that
     * long, and what hasn't answered by then counts as failed. False when this thread was interrupted (the screen
     * closed, a newer check started): the waiting stops there instead of going on to the next task.
     */
    static <T> boolean inTurn(List<Future<T>> fs, long withinMs, Got<T> each) {
        long until = withinMs > 0 ? System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(withinMs) : 0;
        for (int i = 0; i < fs.size(); i++) {
            T got = null;
            try {
                got = withinMs > 0 ? fs.get(i).get(Math.max(0, until - System.nanoTime()), TimeUnit.NANOSECONDS) : fs.get(i).get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (Exception failed) { // this one failed, was cancelled or is too slow: the others still count
            }
            each.got(i, got);
        }
        return true;
    }

    /** What {@link #asTheyFinish} hands over each time a task finishes. */
    interface Each<T> {
        /**
         * {@code sofar}: every result in the tasks' order, null where a task hasn't finished or failed; {@code failures}:
         * how many failed; {@code last}: all have finished. Returns false to stop (what's left is cancelled).
         */
        boolean got(List<T> sofar, int failures, boolean last);
    }

    /**
     * Runs the tasks at once, on the shared threads, and hands over the results so far each time one finishes, so a
     * slow one (a service taking half a minute) doesn't hold back the others. Waits here until all have finished; false
     * when stopped or interrupted.
     */
    static <T> boolean asTheyFinish(List<Callable<T>> tasks, Each<T> each) {
        Batch pool = batch();
        LinkedBlockingQueue<Object[]> done = new LinkedBlockingQueue<>();
        int n = tasks.size();
        try {
            for (int i = 0; i < n; i++) {
                final int k = i;
                final Callable<T> t = tasks.get(i);
                pool.submit(() -> {
                    Object r;
                    try {
                        r = t.call();
                    } catch (Throwable e) {
                        r = e;
                    }
                    done.add(new Object[]{k, r});
                    return null;
                });
            }
            List<T> sofar = new ArrayList<>(java.util.Collections.nCopies(n, (T) null));
            if (n == 0) return each.got(sofar, 0, true);
            int failures = 0;
            for (int got = 0; got < n; got++) {
                Object[] d = done.take();
                if (d[1] instanceof Throwable) failures++;
                else {
                    @SuppressWarnings("unchecked") T r = (T) d[1];
                    sofar.set((Integer) d[0], r);
                }
                if (!each.got(new ArrayList<>(sofar), failures, got == n - 1)) return false;
            }
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * The wait before connecting again after a connection drops: longer each time it fails (doubled, up to
     * {@code mostMs}), and back to {@code firstMs} once it has worked. One per connection loop.
     */
    static final class Backoff {
        private final long firstMs, mostMs;
        private long nextMs;

        Backoff(long firstMs, long mostMs) {
            this.firstMs = firstMs;
            this.mostMs = mostMs;
            nextMs = firstMs;
        }

        /** It connected: the next failure waits the short time again. */
        void worked() {
            nextMs = firstMs;
        }

        /** How long to wait now; the next one is twice as long, up to the cap. */
        long next() {
            long now = nextMs;
            nextMs = Math.min(mostMs, nextMs * 2);
            return now;
        }

        /** Waits {@link #next}; false when interrupted (the caller is being stopped). */
        boolean pause() {
            try {
                Thread.sleep(next());
                return true;
            } catch (InterruptedException e) {
                return false;
            }
        }
    }

    /**
     * One piece of work per key at a time: whoever asks for the same key meanwhile waits for it to finish, then runs
     * (and finds what the first one left: a list in memory, a file on disk) instead of doing it at the same time.
     * Other keys aren't held up.
     */
    static final class PerKey {
        private final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.locks.ReentrantLock> busy = new java.util.concurrent.ConcurrentHashMap<>();

        /** One cancelled while it waits ({@link #cancelled}) stops waiting, so it doesn't hold a shared thread for nothing. */
        <T> T run(String key, Callable<T> work) throws Exception {
            while (true) {
                java.util.concurrent.locks.ReentrantLock lock = busy.computeIfAbsent(key, k -> new java.util.concurrent.locks.ReentrantLock());
                try {
                    lock.lockInterruptibly();
                } catch (InterruptedException e) {
                    throw cancelled();
                }
                try {
                    if (busy.get(key) != lock) continue; // let go by the one before: a new turn
                    try {
                        return work.call();
                    } finally {
                        busy.remove(key, lock);
                    }
                } finally {
                    lock.unlock();
                }
            }
        }
    }
}

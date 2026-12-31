package app.rewind;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** One calculation per key (a replay's cache file, a stream). Subscriptions and completion run on the UI thread. */
final class ReplayJobs<T> {
    private final Map<Object, Job> jobs = new HashMap<>();

    private final class Job {
        final List<Consumer<T>> listeners = new ArrayList<>();
        Thread worker;
    }

    Runnable join(Object key, Executor main, Callable<T> calculate, Consumer<T> done) {
        Job job = jobs.computeIfAbsent(key, ignored -> new Job());
        job.listeners.add(done);
        if (job.worker == null) {
            job.worker = new Thread(() -> {
                T value;
                try {
                    value = calculate.call();
                } catch (Exception | OutOfMemoryError unavailable) {
                    value = null;
                }
                T result = value;
                main.execute(() -> {
                    if (!jobs.remove(key, job)) return;
                    for (Consumer<T> listener : new ArrayList<>(job.listeners)) listener.accept(result);
                    job.listeners.clear();
                });
            }, "replay-analysis");
            job.worker.setPriority(Thread.MIN_PRIORITY);
            job.worker.start();
        }
        return () -> {
            job.listeners.remove(done);
            // interrupt also cancels the outstanding invokeAll tasks in the sampling pool.
            if (job.listeners.isEmpty() && jobs.remove(key, job)) job.worker.interrupt();
        };
    }
}

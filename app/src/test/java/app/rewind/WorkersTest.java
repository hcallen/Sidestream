package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

/** Services asked at once: each one's answer is handed over as it comes, so a slow one doesn't hold back the rest. */
public class WorkersTest {
    /** A fast answer arrives while a slow service is still busy; a failed one is counted and left null. */
    @Test(timeout = 15_000) // a broken version hangs: fails instead
    public void fastAnswersDoNotWaitForSlowOnes() {
        CountDownLatch slowMayFinish = new CountDownLatch(1);
        List<Callable<String>> tasks = Arrays.asList(
                () -> {
                    assertTrue(slowMayFinish.await(5, TimeUnit.SECONDS)); // only once the fast answer was handed over
                    return "slow";
                },
                () -> "fast",
                () -> {
                    throw new java.io.IOException("down");
                });
        List<String> seen = new ArrayList<>();
        boolean finished = Workers.asTheyFinish(tasks, (sofar, failures, last) -> {
            seen.add(sofar + " " + failures + " " + last);
            if (sofar.get(1) != null) slowMayFinish.countDown();
            return true;
        });
        assertTrue(finished);
        assertEquals(3, seen.size());
        assertTrue(seen.get(0) + " / " + seen.get(1), seen.get(0).startsWith("[null, fast, null]") || seen.get(1).startsWith("[null, fast, null]"));
        assertEquals("[slow, fast, null] 1 true", seen.get(2));
    }

    /** Stopping (a newer search started) cancels the rest and says so. */
    @Test(timeout = 15_000) // a broken version hangs: fails instead
    public void stopsWhenAsked() {
        CountDownLatch never = new CountDownLatch(1);
        List<Callable<String>> tasks = Arrays.asList(() -> "a", () -> {
            never.await(); // cancelled, not waited for
            return "b";
        });
        List<List<String>> seen = new ArrayList<>();
        long t0 = System.nanoTime();
        assertFalse(Workers.asTheyFinish(tasks, (sofar, failures, last) -> {
            seen.add(sofar);
            return false;
        }));
        assertTrue(System.nanoTime() - t0 < TimeUnit.SECONDS.toNanos(3));
        assertEquals(1, seen.size());
        assertEquals("a", seen.get(0).get(0));
        assertNull(seen.get(0).get(1));
    }

    /** Nothing to ask: handed over once, empty and last. */
    @Test(timeout = 15_000) // a broken version hangs: fails instead
    public void noTasks() {
        List<String> seen = new ArrayList<>();
        assertTrue(Workers.<String>asTheyFinish(new ArrayList<>(), (sofar, failures, last) -> {
            seen.add(sofar.size() + " " + failures + " " + last);
            return true;
        }));
        assertEquals(Arrays.asList("0 0 true"), seen);
    }

    /** Search, its live list and the multi-view picker all use it, and none waits on every service in turn any more. */
    @Test
    public void searchesUseIt() throws Exception {
        // Channels by name, and live lists (asked the same way by the stream picker: Browse.asks).
        assertEquals(1, Sources.count(DriftTest.src("SearchActivity.java"), "Workers.asTheyFinish(asks"));
        assertEquals(1, Sources.count(DriftTest.src("SearchActivity.java"), "Workers.asTheyFinish(Browse.asks(providers, topic)"));
        assertEquals(1, Sources.count(DriftTest.src("MultiView.java"), "Workers.asTheyFinish(Browse.asks(ps, topic)"));
        assertTrue(DriftTest.src("MultiView.java").contains("Workers.asTheyFinish(asks"));
        assertFalse(DriftTest.src("MultiView.java").contains("fut.get(6, java.util.concurrent.TimeUnit.SECONDS)"));
    }

    /** One request per followed channel: several run together, never more than the width, and the answers keep their order. */
    @Test(timeout = 30_000)
    public void atOnceRunsAFewTogether() throws Exception {
        java.util.concurrent.atomic.AtomicInteger running = new java.util.concurrent.atomic.AtomicInteger(), most = new java.util.concurrent.atomic.AtomicInteger();
        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            final int k = i;
            tasks.add(() -> {
                int n = running.incrementAndGet();
                most.accumulateAndGet(n, Math::max);
                try {
                    Thread.sleep(150);
                    if (k == 4) throw new java.io.IOException("that channel failed");
                    return "c" + k;
                } finally {
                    running.decrementAndGet();
                }
            });
        }
        assertEquals(Arrays.asList("c0", "c1", "c2", "c3", null, "c5", "c6", "c7", "c8"), Workers.atOnce(3, tasks));
        assertEquals(3, most.get());
        assertTrue(Workers.atOnce(3, new ArrayList<Callable<String>>()).isEmpty());
    }

    /** A cancelled check stops its requests and says so, rather than handing back half an answer. */
    @Test(timeout = 15_000)
    public void atOnceStopsWhenInterrupted() throws Exception {
        CountDownLatch never = new CountDownLatch(1), started = new CountDownLatch(1), cancelled = new CountDownLatch(1);
        List<Callable<String>> tasks = Arrays.asList(() -> {
            started.countDown();
            try {
                never.await();
            } catch (InterruptedException e) {
                cancelled.countDown();
                throw e;
            }
            return "never";
        });
        Thread waiting = Thread.currentThread();
        new Thread(() -> {
            try {
                if (started.await(5, TimeUnit.SECONDS)) waiting.interrupt();
            } catch (InterruptedException ignored) {
            }
        }).start();
        try {
            Workers.atOnce(2, tasks);
            org.junit.Assert.fail("should say it was cancelled");
        } catch (java.io.InterruptedIOException expected) {
        } finally {
            Thread.interrupted();
        }
        assertTrue(cancelled.await(5, TimeUnit.SECONDS));
    }

    /** Waiting for answers in order: a failed one is handed over as null; interrupted, it stops instead of waiting for the next. */
    @Test(timeout = 15_000) // a version that swallows the interruption waits forever on the second: fails instead
    public void inTurnStopsAtAnInterruption() {
        java.util.concurrent.CompletableFuture<String> failed = new java.util.concurrent.CompletableFuture<>();
        failed.completeExceptionally(new java.io.IOException("down"));
        List<String> seen = new ArrayList<>();
        assertTrue(Workers.inTurn(Arrays.asList(java.util.concurrent.CompletableFuture.completedFuture("a"), failed), 0, (i, v) -> seen.add(i + "=" + v)));
        assertEquals(Arrays.asList("0=a", "1=null"), seen);

        seen.clear();
        Thread.currentThread().interrupt();
        try {
            List<java.util.concurrent.Future<String>> never = Arrays.asList(new java.util.concurrent.CompletableFuture<>(), new java.util.concurrent.CompletableFuture<>());
            assertFalse(Workers.inTurn(never, 0, (i, v) -> seen.add(i + "=" + v)));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        assertTrue(seen.isEmpty());
    }

    /** With a time limit, all the answers together get that long; what's late is handed over as null. */
    @Test(timeout = 15_000)
    public void inTurnGivesUpOnLateAnswers() {
        List<java.util.concurrent.Future<String>> fs = Arrays.asList(new java.util.concurrent.CompletableFuture<>(),
                java.util.concurrent.CompletableFuture.completedFuture("b"), new java.util.concurrent.CompletableFuture<>());
        List<String> seen = new ArrayList<>();
        long t0 = System.nanoTime();
        assertTrue(Workers.inTurn(fs, 400, (i, v) -> seen.add(i + "=" + v)));
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertEquals(Arrays.asList("0=null", "1=b", "2=null"), seen);
        assertTrue("waited " + ms, ms >= 350 && ms < 750); // one limit for all three, not one each
    }

    /** A look-up someone waits on isn't queued behind a refresh's fetches (owner, 2026-12-21: Live now's Watch live). */
    @Test
    public void whatYouAskForRunsWhileARefreshFillsTheFetchThreads() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try {
            // More fetches than there are threads for them, all still waiting on the network.
            for (int i = 0; i < 12; i++) Workers.run(() -> {
                try {
                    release.await();
                } catch (InterruptedException ignored) {
                }
            });
            CountDownLatch asked = new CountDownLatch(1);
            Workers.asked(asked::countDown);
            assertTrue("the look-up waited for the refresh", asked.await(2, TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }
    }

    /** Nor behind earlier look-ups still waiting on the network (menus opened and closed one after another). */
    @Test
    public void aLookUpDoesntWaitForEarlierOnes() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try {
            for (int i = 0; i < 4; i++) Workers.asked(() -> {
                try {
                    release.await();
                } catch (InterruptedException ignored) {
                }
            });
            CountDownLatch asked = new CountDownLatch(1);
            Workers.asked(asked::countDown);
            assertTrue("the look-up waited for older ones", asked.await(2, TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }
    }

    @Test(timeout = 10_000)
    public void rapidLookUpsHaveABoundedNumberOfWorkers() throws Exception {
        CountDownLatch release = new CountDownLatch(1), first = new CountDownLatch(6), tooMany = new CountDownLatch(7);
        CountDownLatch closed = new CountDownLatch(1), done = new CountDownLatch(6);
        try {
            for (int i = 0; i < 6; i++) assertTrue(Workers.asked(() -> {
                first.countDown();
                tooMany.countDown();
                try {
                    release.await();
                } catch (InterruptedException ignored) {
                }
            }));
            assertTrue(first.await(2, TimeUnit.SECONDS));
            assertFalse(Workers.askedFull());
            Runnable oldMenu = closed::countDown;
            assertTrue(Workers.asked(oldMenu));
            Workers.withdraw(oldMenu);
            for (int i = 0; i < 6; i++) assertTrue(Workers.asked(() -> {
                tooMany.countDown();
                done.countDown();
            }));
            assertTrue("a menu can tell before it opens", Workers.askedFull());
            assertFalse("bounded backlog", Workers.asked(closed::countDown));
            assertFalse("opened seven simultaneous requests", tooMany.await(300, TimeUnit.MILLISECONDS));
        } finally {
            release.countDown();
        }
        assertTrue(done.await(2, TimeUnit.SECONDS));
        assertEquals("the closed menu started work", 1, closed.getCount());
    }

    /** One waiting for another's turn on the same key stops when it's cancelled (its screen closed), not when the turn ends. */
    @Test(timeout = 15_000)
    public void aWaitForATurnCanBeCancelled() throws Exception {
        Workers.PerKey k = new Workers.PerKey();
        CountDownLatch holding = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            try {
                k.run("a", () -> {
                    holding.countDown();
                    return release.await(10, TimeUnit.SECONDS);
                });
            } catch (Exception ignored) {
            }
        });
        holder.start();
        assertTrue(holding.await(5, TimeUnit.SECONDS));
        Object[] got = new Object[1];
        boolean[] ran = new boolean[1];
        Thread waiter = new Thread(() -> {
            try {
                got[0] = k.run("a", () -> ran[0] = true);
            } catch (Exception e) {
                got[0] = e;
            }
        });
        waiter.start();
        Thread.sleep(100); // waiting for the holder's turn now
        waiter.interrupt();
        waiter.join(2_000);
        assertFalse("stopped waiting", waiter.isAlive());
        assertTrue(String.valueOf(got[0]), got[0] instanceof java.io.InterruptedIOException);
        assertFalse(ran[0]);
        release.countDown();
        holder.join(5_000);
        assertEquals("the key is free again", "b", k.run("a", () -> "b"));
    }
}

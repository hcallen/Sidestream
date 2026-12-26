package app.rewind;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class LifecycleTest {
    @Test public void autoplayRequiresOriginalPaneAndForeground() {
        assertTrue(Next.eligible(false, true, true, true));
        assertFalse(Next.eligible(true, true, true, true));
        assertFalse(Next.eligible(false, false, true, true));
        assertFalse(Next.eligible(false, true, false, true));
    }

    /** The channel's videos take a few seconds to come: a stream played again or moved back meanwhile isn't replaced. */
    @Test public void upNextIsOnlyForAStreamStillAtItsEnd() throws Exception {
        assertFalse(Next.eligible(false, true, true, false));
        String offer = Sources.method(Sources.main("Next"), "    static void offer(");
        ScreensTest.inOrder(offer, "a.hasWindowFocus(), over.getAsBoolean());", "main.post(() -> {", "if (!due.getAsBoolean() || Sheet.isOpen(a)) return;",
                "Runnable autoPlay = () -> {", "if (cancelled[0] || !due.getAsBoolean()) return;");
        assertTrue(Sources.method(Sources.main("NativeStream"), "    private void finished() {")
                .contains("Next.offer(this, video, () -> player != null && pendingSeekMs < 0 && player.getPlaybackState() == Player.STATE_ENDED, store,"));
        assertTrue(Sources.main("WebStream").contains("Next.offer(this, video, () -> (ended || !found) && pendingSeekMs < 0 && jumpTo < 0, store,"));
    }

    @Test public void transientGroupFailureKeepsLastVideosButSuccessCanClear() {
        Map<String, List<Video>> cache = new HashMap<>();
        Map<String, Long> retry = new HashMap<>();
        List<Video> videos = Collections.singletonList(new Video());
        MainActivity.cacheGroup(cache, retry, "test", videos, 0);
        MainActivity.cacheGroup(cache, retry, "test", null, 300000);
        assertSame(videos, cache.get("test"));
        assertEquals(Long.valueOf(360000), retry.get("test"));
        MainActivity.cacheGroup(cache, retry, "test", Collections.emptyList(), 360000);
        assertTrue(cache.get("test").isEmpty());
        assertEquals(Long.valueOf(660000), retry.get("test"));
    }

    @Test public void retryGetsFreshRecordingPage() throws Exception {
        AtomicInteger page = new AtomicInteger();
        KickProvider.RecordingPage load = () -> "{\"recording_url\":\"https://demo.invalid/"
                + page.incrementAndGet() + ".m3u8\"}";
        assertTrue(KickProvider.recordingUrl(load).endsWith("/1.m3u8"));
        assertTrue(KickProvider.recordingUrl(load).endsWith("/2.m3u8"));
    }

    @Test public void onlyFirstImportInBurstSchedulesFlush() {
        Importer.FollowBatch batch = new Importer.FollowBatch();
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = "demo";
        assertTrue(batch.add(c));
        assertFalse(batch.add(c));
        assertEquals(1, batch.drain().size());
        assertTrue(batch.drain().isEmpty());
        assertTrue(batch.add(c));
    }

    @Test public void cancellingSearchLeavesOtherBatchesAlone() throws Exception {
        Workers.Batch old = Workers.batch(), current = Workers.batch();
        CountDownLatch started = new CountDownLatch(1);
        Future<Integer> stale = old.submit(() -> {
            started.countDown();
            Thread.sleep(10000);
            return 0;
        });
        assertTrue(started.await(3, TimeUnit.SECONDS));
        Future<Integer> next = current.submit(() -> 1);
        old.shutdownNow();
        assertTrue(stale.isCancelled());
        assertEquals(Integer.valueOf(1), next.get(3, TimeUnit.SECONDS));
        current.shutdownNow();
    }

    private static SharedPreferences.Editor editor(boolean succeeds, AtomicInteger writes) {
        Class<?> type = SharedPreferences.Editor.class;
        return (SharedPreferences.Editor) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> {
                    if (!method.getName().equals("commit")) return proxy;
                    writes.incrementAndGet();
                    return succeeds;
                });
    }

    private static SharedPreferences prefs(AtomicInteger rollbacks) {
        Class<?> type = SharedPreferences.class;
        return (SharedPreferences) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        case "edit": return editor(true, rollbacks);
                        case "getAll": return Collections.singletonMap("saved", 12);
                        default: throw new AssertionError(method);
                    }
                });
    }

    @Test public void failedRestoreUndoesEvenTheFailedEditorAndStops() {
        Map<SharedPreferences, SharedPreferences.Editor> plans = new LinkedHashMap<>();
        AtomicInteger writes = new AtomicInteger(), rollbacks = new AtomicInteger();
        for (boolean success : new boolean[]{true, false, true})
            plans.put(prefs(rollbacks), editor(success, writes));
        assertThrows(Exception.class, () -> Backup.commit(plans));
        assertEquals(2, writes.get());
        assertEquals(2, rollbacks.get());
    }
}

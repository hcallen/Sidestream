package app.rewind;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Home's Past streams and the group rows (on Home and in Groups) each asked every channel's past streams, at the same
 * moment after each check of who's live: twice the requests for the same answers. Now the second asker gets the first's.
 */
public class HomePastStreamsAskedOnceTest {
    @Before @After public void empty() {
        PastStreams.clear();
    }

    private static Channel channel(String id) {
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = c.login = c.name = id;
        return c;
    }

    private static Video video(String id, boolean live) {
        Video v = new Video();
        v.service = Service.KICK;
        v.id = id;
        v.live = live;
        return v;
    }

    @Test public void theSecondAskerWithinTheTimeGetsTheFirstsAnswer() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        PastStreams.Source source = c -> {
            asked.incrementAndGet();
            List<Video> l = new ArrayList<>();
            l.add(video("live-now", true));
            l.add(video("v1", false));
            return l;
        };
        List<Video> first = PastStreams.of(channel("a"), source, 1_000);
        List<Video> second = PastStreams.of(channel("a"), source, 1_000 + PastStreams.KEEP_MS - 1);
        assertEquals(1, asked.get());
        assertEquals("the one on now isn't a past stream", 1, first.size());
        assertEquals("v1", second.get(0).id);
        second.clear();
        assertEquals("each asker has its own list", 1, PastStreams.of(channel("a"), source, 2_000).size());
        PastStreams.of(channel("b"), source, 2_000);
        assertEquals("another channel is asked", 2, asked.get());
        PastStreams.of(channel("a"), source, 1_000 + PastStreams.KEEP_MS);
        assertEquals("asked again once the answer is old", 3, asked.get());
    }

    /** Both rows start loading together: the one asking second waits for the answer on its way. */
    @Test public void askersAtTheSameTimeShareOneRequest() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        CountDownLatch inside = new CountDownLatch(1), go = new CountDownLatch(1);
        PastStreams.Source slow = c -> {
            asked.incrementAndGet();
            inside.countDown();
            try {
                go.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            List<Video> l = new ArrayList<>();
            l.add(video("v1", false));
            return l;
        };
        List<Video>[] got = new List[2];
        Thread first = new Thread(() -> {
            try {
                got[0] = PastStreams.of(channel("a"), slow, 1_000);
            } catch (IOException ignored) {
            }
        });
        first.start();
        assertTrue(inside.await(5, TimeUnit.SECONDS));
        Thread second = new Thread(() -> {
            try {
                got[1] = PastStreams.of(channel("a"), slow, 1_001);
            } catch (IOException ignored) {
            }
        });
        second.start();
        Thread.sleep(100); // the second is waiting now
        go.countDown();
        first.join(5000);
        second.join(5000);
        assertEquals(1, asked.get());
        assertEquals("v1", got[0].get(0).id);
        assertEquals("v1", got[1].get(0).id);
    }

    @Test public void aChannelThatDidntAnswerIsAskedAgainAfterAMinute() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        PastStreams.Source failing = c -> {
            asked.incrementAndGet();
            throw new IOException("down");
        };
        for (long at : new long[]{1_000, 1_000 + PastStreams.RETRY_MS - 1}) {
            try {
                PastStreams.of(channel("a"), failing, at);
                fail();
            } catch (IOException expected) {
            }
        }
        assertEquals("not asked again within the minute", 1, asked.get());
        try {
            PastStreams.of(channel("a"), failing, 1_000 + PastStreams.RETRY_MS);
            fail();
        } catch (IOException expected) {
        }
        assertEquals(2, asked.get());
    }

    /** A channel that timed out didn't answer: not asked again within the minute (a cancelled ask is: next test). */
    @Test public void aTimeOutIsAFailure() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        PastStreams.Source slow = c -> {
            asked.incrementAndGet();
            throw new java.net.SocketTimeoutException("timed out");
        };
        for (long at : new long[]{1_000, 2_000}) {
            try {
                PastStreams.of(channel("a"), slow, at);
                fail();
            } catch (java.net.SocketTimeoutException expected) {
            }
        }
        assertEquals(1, asked.get());
    }

    /** Given up on (its screen closed): nothing is remembered, so the next asker asks the service itself. */
    @Test public void aCancelledAskIsNotRemembered() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        PastStreams.Source source = c -> {
            if (asked.incrementAndGet() == 1) throw new java.io.InterruptedIOException("cancelled");
            List<Video> l = new ArrayList<>();
            l.add(video("v1", false));
            return l;
        };
        try {
            PastStreams.of(channel("a"), source, 1_000);
            fail();
        } catch (java.io.InterruptedIOException expected) {
        }
        assertEquals("v1", PastStreams.of(channel("a"), source, 1_001).get(0).id);
        assertEquals(2, asked.get());
    }

    @Test public void itKeepsFewChannelsAndAFewStreamsEach() throws Exception {
        PastStreams.Source many = c -> {
            List<Video> l = new ArrayList<>();
            for (int i = 0; i < PastStreams.MAX_STREAMS + 30; i++) l.add(video("v" + i, false));
            return l;
        };
        assertEquals(PastStreams.MAX_STREAMS, PastStreams.of(channel("a"), many, 1_000).size());
        for (int i = 0; i < PastStreams.MAX_CHANNELS + 20; i++) PastStreams.of(channel("c" + i), many, 1_000);
        assertEquals(PastStreams.MAX_CHANNELS, PastStreams.size());
    }

    /** Both of Home's loads go through it; neither asks the service itself. */
    @Test public void bothLoadsAskThroughIt() throws Exception {
        String home = Sources.main("MainActivity");
        String past = Sources.method(home, "    private void loadPast(PastState st, List<Store.Followed> list, boolean force)");
        String groups = Sources.method(home, "    static boolean fetchGroupVideos(");
        for (String load : new String[]{past, groups}) {
            assertTrue(load.contains("pool.submit(() -> PastStreams.of(c))"));
            assertFalse(load.contains(".videos(c)"));
        }
    }

    /** You ask again yourself: the failure kept for the rows doesn't answer. */
    @Test
    public void askedAgainByYouTheServiceIsAsked() throws Exception {
        AtomicInteger asks = new AtomicInteger();
        PastStreams.Source failing = c -> {
            asks.incrementAndGet();
            throw new IOException("down");
        };
        for (int i = 0; i < 3; i++) {
            if (i == 2) PastStreams.again(channel("again"));
            try {
                PastStreams.of(channel("again"), failing, 1_000 + i);
                org.junit.Assert.fail();
            } catch (IOException expected) {
                assertEquals("down", expected.getMessage());
            }
        }
        assertEquals("the second look took the kept failure, the third asked", 2, asks.get());
    }
}

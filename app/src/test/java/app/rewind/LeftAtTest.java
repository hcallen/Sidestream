package app.rewind;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** The picture a stream showed where it was left, on its Continue watching tile. */
public class LeftAtTest {
    private File dir;
    private final List<String> told = new ArrayList<>();
    private final Runnable listener = () -> told.add("saved");

    @Before
    public void setUp() throws Exception {
        dir = Files.createTempDirectory("left").toFile();
        LeftAt.dir = dir;
        LeftAt.toMain = Runnable::run;
        LeftAt.lost();
        LeftAt.listen(listener);
    }

    @After
    public void tearDown() {
        LeftAt.listen(null);
        LeftAt.dir = null;
        LeftAt.sheets = Previews::pictureAt;
        LeftAt.clock = android.os.SystemClock::uptimeMillis;
        LeftAt.lost();
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) f.delete();
        dir.delete();
    }

    private static Video video(Service s, String id) {
        Video v = new Video();
        v.service = s;
        v.id = id;
        return v;
    }

    private static byte[] jpeg(String what) {
        return what.getBytes(StandardCharsets.UTF_8);
    }

    /** A picture of {@code stream} at {@code ms}, taken now. */
    private static void keep(String stream, long ms, byte[] jpeg) {
        LeftAt.keep(LeftAt.ticket(stream, ms), jpeg);
    }

    /** Every ask from here on is noted ("KICK:id@ms") and answered with "none" (a picture can't be made in a test). */
    private static List<String> noted() {
        List<String> asks = java.util.Collections.synchronizedList(new ArrayList<>());
        LeftAt.sheets = (v, ms) -> {
            asks.add(v.key() + "@" + ms);
            return null;
        };
        return asks;
    }

    /** Waits till everything asked so far was answered: asks run one after the other, so one more, of another stream, comes last. */
    private void settled(List<String> asks) throws Exception {
        String last = "KICK:end" + System.nanoTime() + "@0";
        LeftAt.want(video(Service.KICK, last.substring(5, last.length() - 2)), 0);
        waitUntil(() -> asks.contains(last));
        asks.remove(last);
    }

    private String[] files() {
        String[] names = dir.list();
        Arrays.sort(names);
        return names;
    }

    /** One picture per stream: a new one replaces the last, under an address of its own, and the screen is told. */
    @Test
    public void aStreamKeepsItsLatestPicture() throws Exception {
        Video v = video(Service.KICK, "abc/1");
        assertNull("none yet", LeftAt.address(v, 754_900));
        keep(CacheLimit.nameOf(v), 754_900, jpeg("first"));
        String first = LeftAt.address(v, 760_000);
        assertNotNull("left a few seconds after it was taken", LeftAt.address(v, 754_900 + 15_000));
        assertNull("left somewhere else in the stream: that isn't its picture", LeftAt.address(v, 754_900 + LeftAt.NEAR_MS));
        assertNull(LeftAt.address(v, 754_900 - LeftAt.NEAR_MS));
        assertTrue(first, first.startsWith("file:" + dir.getPath() + File.separator + "KICK_abc_1.754.jpg#"));
        assertTrue(LeftAt.local(first));
        assertFalse(LeftAt.local("https://example.com/a.jpg"));
        assertFalse(LeftAt.local(null));
        assertArrayEquals(jpeg("first"), LeftAt.read(first));
        assertEquals(1, told.size());

        keep(CacheLimit.nameOf(v), 1_200_000, jpeg("second"));
        String second = LeftAt.address(v, 1_200_000);
        assertNotEquals(first, second);
        assertArrayEquals(jpeg("second"), LeftAt.read(second));
        assertArrayEquals("the last one's file went", new String[]{"KICK_abc_1.1200.jpg"}, files());
        assertEquals(2, told.size());

        keep(CacheLimit.nameOf(v), 1_200_400, jpeg("third")); // the same second of the stream, saved again
        String third = LeftAt.address(v, 1_200_000);
        assertNotEquals("a tile drawn from the last one is drawn again", second, third);
        assertArrayEquals(jpeg("third"), LeftAt.read(third));
        assertEquals(1, files().length);

        assertNull("another stream has none", LeftAt.address(video(Service.KICK, "abc_2"), 1_200_000));
        assertNull(LeftAt.address(video(Service.KICK, ""), 1_200_000));
        assertNull(LeftAt.address(null, 1_200_000));
        // Nothing is kept that isn't a picture's size.
        keep("KICK_x", 0, new byte[0]);
        keep("KICK_x", 0, new byte[LeftAt.MOST_BYTES + 1]);
        assertEquals(1, files().length);
        assertEquals(3, told.size());
    }

    /** A screen that has gone isn't told, and neither is one that came after the picture was on its way. */
    @Test
    public void onlyTheScreenThatListensIsTold() {
        List<Runnable> waiting = new ArrayList<>();
        LeftAt.toMain = waiting::add;
        keep("KICK_1", 1000, jpeg("a"));
        assertEquals(1, waiting.size());
        LeftAt.listen(null);
        waiting.get(0).run();
        assertEquals(0, told.size());
        keep("KICK_1", 2000, jpeg("b"));
        assertEquals("nobody to tell", 1, waiting.size());
        LeftAt.listen(listener);
        keep("KICK_1", 3000, jpeg("c"));
        waiting.get(1).run();
        assertEquals(1, told.size());
        // Another screen took its place while the word was on its way: neither is told of what the first one asked about.
        keep("KICK_1", 4000, jpeg("d"));
        List<String> other = new ArrayList<>();
        LeftAt.listen(() -> other.add("saved"));
        waiting.get(2).run();
        assertEquals(1, told.size());
        assertEquals(0, other.size());
    }

    /** The newest sixty are kept: the oldest go, files and all. */
    @Test
    public void onlyTheNewestAreKept() {
        long t = System.currentTimeMillis() - 1_000_000;
        for (int i = 0; i < LeftAt.KEEP; i++) {
            keep("KICK_" + i, 5000, jpeg("p" + i));
            assertTrue(new File(dir, "KICK_" + i + ".5.jpg").setLastModified(t + i * 2000L));
        }
        assertEquals(LeftAt.KEEP, files().length);
        for (int i = 0; i < 3; i++) keep("RUMBLE_" + i, 5000, jpeg("new" + i));
        assertEquals(LeftAt.KEEP, files().length);
        for (int i = 0; i < 3; i++) assertNull("the oldest: " + i, LeftAt.address(video(Service.KICK, String.valueOf(i)), 5000));
        assertNotNull(LeftAt.address(video(Service.KICK, "3"), 5000));
        for (int i = 0; i < 3; i++) assertNotNull(LeftAt.address(video(Service.RUMBLE, String.valueOf(i)), 5000));
    }

    /** Sidestream starts again, or its cache was cleared: what's in the folder is what there is. */
    @Test
    public void picturesAreFoundAgainFromTheirFiles() throws Exception {
        Files.write(new File(dir, "TWITCH_99.61.jpg").toPath(), jpeg("old"));
        Files.write(new File(dir, "TWITCH_99.3600.jpg").toPath(), jpeg("new"));
        assertTrue(new File(dir, "TWITCH_99.61.jpg").setLastModified(System.currentTimeMillis() - 60_000));
        Files.write(new File(dir, "notes.txt").toPath(), jpeg("x"));
        Files.write(new File(dir, "TWITCH_98.jpg").toPath(), jpeg("x"));
        Files.write(new File(dir, "TWITCH_97.12.jpg.part").toPath(), jpeg("x"));
        LeftAt.lost();
        Video v = video(Service.TWITCH, "99");
        assertArrayEquals("the later one", jpeg("new"), LeftAt.read(LeftAt.address(v, 3_600_000)));
        assertNull("the place is in its file's name", LeftAt.address(v, 61_000));
        assertNull(LeftAt.address(video(Service.TWITCH, "98"), 0));
        assertNull(LeftAt.address(video(Service.TWITCH, "97"), 12_000));
        assertArrayEquals(new String[]{"KICK_7", "42"}, LeftAt.parts(LeftAt.fileName("KICK_7", 42_999)));
        assertEquals("KICK_7.0.jpg", LeftAt.fileName("KICK_7", -5));
        for (String not : new String[]{"KICK_7.jpg", "KICK_7.x.jpg", ".5.jpg", "KICK_7.5.png", "a.b.5.jpg", "KICK_7.5.jpg.part"}) assertNull(not, LeftAt.parts(not));

        // The cache was trimmed under a tile: its picture can't be read, so the tile is told to go back to the stream's own.
        String address = LeftAt.address(v, 3_600_000);
        assertTrue(new File(dir, "TWITCH_99.3600.jpg").delete());
        told.clear();
        try {
            LeftAt.read(address);
            fail("gone");
        } catch (java.io.IOException expected) {
        }
        assertNull(LeftAt.address(v, 3_600_000));
        assertEquals(1, told.size());
    }

    private void waitUntil(java.util.function.BooleanSupplier done) throws Exception {
        for (int i = 0; i < 300 && !done.getAsBoolean(); i++) Thread.sleep(10);
        assertTrue(done.getAsBoolean());
    }

    /** A stream finished, taken out of Continue watching, or history cleared: its picture goes with it. */
    @Test
    public void aPictureGoesWithItsPlace() throws Exception {
        Store store = FakePrefs.store(new FakePrefs.App());
        Video a = video(Service.KICK, "a"), b = video(Service.KICK, "b"), c = video(Service.RUMBLE, "c"), d = video(Service.RUMBLE, "d");
        for (Video v : new Video[]{a, b, c, d}) {
            v.title = "Demo";
            v.durationMs = 3_600_000;
            store.save(v, 600_000, 3_600_000);
            keep(CacheLimit.nameOf(v), 600_000, jpeg(v.id));
        }
        assertEquals(4, files().length);
        store.save(a, 630_000, 3_600_000); // watched on: it stays
        assertNotNull(LeftAt.address(a, 630_000));
        LeftAt.Ticket onItsWay = LeftAt.ticket(a, 3_400_000); // its player is taking one as it nears its end
        store.save(a, 3_599_000, 3_600_000); // to its end
        assertNull("finished", LeftAt.address(a, 630_000));
        LeftAt.keep(onItsWay, jpeg("late"));
        assertNull("one asked for before it finished isn't kept after", LeftAt.address(a, 3_400_000));
        LeftAt.keep(LeftAt.ticket(a, 700_000), jpeg("again")); // watched again from earlier on
        assertNotNull(LeftAt.address(a, 700_000));
        store.clear(a);
        LeftAt.Ticket ofB = LeftAt.ticket(b, 600_000);
        store.clear(b);
        assertNull("taken out", LeftAt.address(b, 600_000));
        LeftAt.keep(ofB, jpeg("late"));
        assertNull(LeftAt.address(b, 600_000));
        assertNotNull(LeftAt.address(c, 600_000));
        waitUntil(() -> files().length == 2);
        assertArrayEquals(new String[]{"RUMBLE_c.600.jpg", "RUMBLE_d.600.jpg"}, files());
        LeftAt.Ticket ofC = LeftAt.ticket(c, 610_000);
        store.clearContinueWatching();
        assertNull(LeftAt.address(c, 600_000));
        assertNull(LeftAt.address(d, 600_000));
        LeftAt.keep(ofC, jpeg("late"));
        assertNull("nor one on its way as history was cleared", LeftAt.address(c, 610_000));
        waitUntil(() -> files().length == 0);
        keep(CacheLimit.nameOf(d), 600_000, jpeg("d"));
        store.clearWatchHistory();
        assertNull(LeftAt.address(d, 600_000));
        waitUntil(() -> files().length == 0);
        // Whatever else lies there goes too, also when no picture is known.
        Files.write(new File(dir, "KICK_z.5.jpg.part").toPath(), jpeg("half"));
        store.clearWatchHistory();
        waitUntil(() -> files().length == 0);
        // Players only take one of a stream that will be in Continue watching: not barely begun, not as good as over.
        assertFalse(StreamView.inContinue(false, Store.MIN_RESUME_MS - 1, 3_600_000));
        assertTrue(StreamView.inContinue(false, Store.MIN_RESUME_MS, 3_600_000));
        assertTrue(StreamView.inContinue(false, 3_600_000 - Store.FINISHED_REMAINING_MS, 3_600_000));
        assertFalse(StreamView.inContinue(false, 3_600_000 - Store.FINISHED_REMAINING_MS + 1, 3_600_000));
        assertTrue("a stream still going has no end yet", StreamView.inContinue(true, 3_599_000, 3_600_000));
        assertTrue(Sources.method(Sources.main("StreamView"), "    final void pictureFor(Video saved, long ms, long durationMs) {")
                .contains("|| !inContinue(saved.live, ms, durationMs)) return;"));
        // Clearing the cache takes the files itself: what was known is dropped.
        assertTrue(Sources.method(Sources.main("CacheLimit"), "    static void clearAll(Runnable done) {").contains("LeftAt.lost();"));
    }

    /**
     * A tile with no picture from about where its stream was left asks the service for one, once: not when one from
     * within the minute is kept, and not of a service that publishes none.
     */
    @Test
    public void aTileAsksTheServiceOnceForAPlaceWithNoPicture() throws Exception {
        List<String> askedFor = java.util.Collections.synchronizedList(new ArrayList<>());
        CountDownLatch[] done = {new CountDownLatch(1)};
        LeftAt.sheets = (v, ms) -> {
            askedFor.add(v.key() + "@" + ms);
            done[0].countDown();
            return null; // (a picture can't be made in a test: what's done with one is checked on a TV)
        };
        Video kick = video(Service.KICK, "k1"), odysee = video(Service.ODYSEE, "o1"), twitchLive = video(Service.TWITCH, "t1");
        twitchLive.live = true;
        assertTrue(Previews.has(kick));
        assertFalse("Odysee publishes none", Previews.has(odysee));
        assertFalse("Twitch makes them once the stream has ended", Previews.has(twitchLive));
        assertTrue(Previews.has(video(Service.TWITCH, "t2")) && Previews.has(video(Service.YOUTUBE, "y")) && Previews.has(video(Service.RUMBLE, "r")));
        assertFalse(Previews.has(video(Service.KICK, "")));

        LeftAt.want(odysee, 500_000);
        LeftAt.want(twitchLive, 500_000);
        LeftAt.want(kick, 500_000);
        assertTrue(done[0].await(5, TimeUnit.SECONDS));
        LeftAt.want(kick, 500_000); // drawn again: not asked again
        LeftAt.want(kick, 510_000); // the same minute of it
        // A picture asked for earlier that comes after one asked for later isn't put in its place.
        LeftAt.Ticket slow = LeftAt.ticket(CacheLimit.nameOf(kick), 690_000);
        keep(CacheLimit.nameOf(kick), 700_000, jpeg("asked for later"));
        LeftAt.keep(slow, jpeg("the service's, late"));
        assertArrayEquals(jpeg("asked for later"), LeftAt.read(LeftAt.address(kick, 700_000)));
        LeftAt.keep(LeftAt.ticket(CacheLimit.nameOf(kick), 705_000), jpeg("the service's, in time"));
        assertArrayEquals(jpeg("the service's, in time"), LeftAt.read(LeftAt.address(kick, 700_000)));
        LeftAt.want(kick, 730_000); // one from about there is kept
        done[0] = new CountDownLatch(1);
        LeftAt.want(kick, 900_000); // left somewhere else since
        assertTrue(done[0].await(5, TimeUnit.SECONDS));
        assertEquals(Arrays.asList("KICK:k1@500000", "KICK:k1@900000"), askedFor);
        // A service that couldn't be reached is asked again, but not at once; a cleared cache starts over.
        Video rumble = video(Service.RUMBLE, "r1");
        long[] now = {7_000_000};
        LeftAt.clock = () -> now[0];
        CountDownLatch failed = new CountDownLatch(1);
        LeftAt.sheets = (v, ms) -> {
            askedFor.add("failed " + v.key());
            failed.countDown();
            throw new java.io.IOException("no network");
        };
        LeftAt.want(rumble, 500_000);
        assertTrue(failed.await(5, TimeUnit.SECONDS));
        CountDownLatch after = new CountDownLatch(1);
        LeftAt.sheets = (v, ms) -> {
            askedFor.add("again " + v.key());
            after.countDown();
            return null;
        };
        Thread.sleep(50); // (the failed ask notes when to try again as it ends)
        LeftAt.want(rumble, 500_000);
        LeftAt.want(video(Service.RUMBLE, "r2"), 500_000);
        assertTrue(after.await(5, TimeUnit.SECONDS));
        assertEquals(Arrays.asList("failed RUMBLE:r1", "again RUMBLE:r2"), askedFor.subList(2, askedFor.size()));
        now[0] += LeftAt.ASK_AGAIN_MS - 1;
        LeftAt.want(rumble, 500_000);
        CountDownLatch later = new CountDownLatch(1);
        LeftAt.sheets = (v, ms) -> {
            askedFor.add("later " + v.key());
            later.countDown();
            return null;
        };
        now[0]++;
        LeftAt.want(rumble, 500_000);
        assertTrue("asked again after a while", later.await(5, TimeUnit.SECONDS));
        now[0] += LeftAt.ASK_AGAIN_MS * 10;
        LeftAt.want(rumble, 500_000); // it answered ("none"): that was it (seen below, once every ask has run)
        assertFalse("it answered", LeftAt.askDue(Long.MAX_VALUE, 1000));
        assertFalse(LeftAt.askDue(1000 + LeftAt.ASK_AGAIN_MS, 1000 + LeftAt.ASK_AGAIN_MS - 1));
        assertTrue(LeftAt.askDue(1000 + LeftAt.ASK_AGAIN_MS, 1000 + LeftAt.ASK_AGAIN_MS));
        CountDownLatch cleared = new CountDownLatch(1);
        LeftAt.sheets = (v, ms) -> {
            askedFor.add("cleared " + v.key());
            cleared.countDown();
            return null;
        };
        LeftAt.lost();
        LeftAt.want(video(Service.RUMBLE, "r2"), 500_000);
        assertTrue("asked again once the cache was cleared", cleared.await(5, TimeUnit.SECONDS));
        assertEquals(Arrays.asList("failed RUMBLE:r1", "again RUMBLE:r2", "later RUMBLE:r1", "cleared RUMBLE:r2"), askedFor.subList(2, askedFor.size()));
        // A service whose finest pictures can't be had gives a coarser one, as its seek bar does.
        ScreensTest.inOrder(Sources.method(Sources.main("Previews"), "    static Bitmap pictureAt(Video v, long ms) throws Exception {"),
                "for (int i = levels.size() - 1; i >= 0; i--) {", "sheet = l.sheet(n / (l.cols * l.rows));", "} catch (Exception coarser) {",
                "if (i == 0) throw coarser;", "if (sheet == null) continue;", "close(levels);");
        assertTrue(LeftAt.near(700_000, 730_000) && LeftAt.near(730_000, 700_000));
        assertFalse(LeftAt.near(700_000, 760_000));
        // Home asks as it draws each Continue watching tile, and draws the tile from the picture's address.
        String fill = Sources.method(Sources.main("MainActivity"), "    private void fillContinue() {");
        ScreensTest.inOrder(fill, "LeftAt.want(p.video, p.positionMs);", "picture = LeftAt.address(p.video, p.positionMs);",
                "videoTileOf(p.video, p, details, picture, false, () -> Ui.resumeCard(this, images, p, details, picture))");
        assertTrue("part of what the tile is drawn from", Sources.main("MainActivity").contains("look.add(picture == null ? \"\" : picture);"));
        assertTrue(Sources.method(Sources.main("Ui"), "    static LinearLayout resumeCard(").contains("picture != null ? picture : v.thumb"));
        ScreensTest.inOrder(Sources.method(Sources.main("MainActivity"), "    protected void onResume() {"), "LeftAt.listen(pictureSaved);", "fillContinue();");
        assertTrue(Sources.method(Sources.main("MainActivity"), "    protected void onPause() {").contains("LeftAt.listen(null);"));
        assertTrue(Sources.main("ImageLoader").contains("LeftAt.local(url) ? LeftAt.read(url) : Http.getImage(url, 3 * 1024 * 1024)"));
    }

    /**
     * A tile whose picture went asks the service again: you watched on and came back to where you were, the cache was
     * trimmed, or the stream was taken out of Continue watching and watched again. And a recording still being made,
     * which may have no picture of the place yet, is asked again after a while.
     */
    @Test
    public void aPlaceIsAskedAboutAgainOnceItsPictureWent() throws Exception {
        List<String> asks = noted();
        Video v = video(Service.KICK, "k2");
        String stream = CacheLimit.nameOf(v);
        LeftAt.want(v, 500_000);
        keep(stream, 500_000, jpeg("at 8:20"));
        LeftAt.want(v, 900_000); // watched on
        keep(stream, 900_000, jpeg("at 15:00"));
        LeftAt.want(v, 520_000); // and back to about where it was: that picture was replaced
        settled(asks);
        assertEquals(Arrays.asList("KICK:k2@500000", "KICK:k2@900000", "KICK:k2@520000"), asks);

        keep(stream, 520_000, jpeg("at 8:40"));
        String address = LeftAt.address(v, 520_000);
        LeftAt.want(v, 520_000); // it has one: nothing to ask
        assertTrue(new File(dir, LeftAt.fileName(stream, 520_000)).delete()); // the cache was trimmed
        try {
            LeftAt.read(address);
            fail("gone");
        } catch (java.io.IOException expected) {
        }
        LeftAt.want(v, 520_000);
        settled(asks);
        assertEquals("asked again for the one that was trimmed", 4, asks.size());

        LeftAt.want(v, 520_000); // "none", it said: not again
        LeftAt.forget(v); // taken out of Continue watching...
        LeftAt.want(v, 520_000); // ...and watched again to the same minute
        settled(asks);
        assertEquals(5, asks.size());

        long[] now = {9_000_000};
        LeftAt.clock = () -> now[0];
        Video recording = video(Service.KICK, "k3");
        recording.live = true;
        LeftAt.want(recording, 600_000);
        settled(asks);
        LeftAt.want(recording, 600_000);
        now[0] += LeftAt.ASK_AGAIN_MS - 1;
        LeftAt.want(recording, 600_000);
        settled(asks);
        assertEquals("not at once", Arrays.asList("KICK:k3@600000"), asks.subList(5, asks.size()));
        now[0]++;
        LeftAt.want(recording, 600_000);
        settled(asks);
        assertEquals("its pictures may be there by now", Arrays.asList("KICK:k3@600000", "KICK:k3@600000"), asks.subList(5, asks.size()));
        // Its last picture so far isn't taken for one of a later place: a set of pictures counts only as far as it goes.
        assertTrue(Previews.reaches(660, 10_000, 6_600_000));
        assertTrue(Previews.reaches(660, 10_000, 6_609_999));
        assertFalse(Previews.reaches(660, 10_000, 6_610_000));
        assertFalse(Previews.reaches(0, 10_000, 10_000));
        ScreensTest.inOrder(Sources.method(Sources.main("Previews"), "    static Bitmap pictureAt(Video v, long ms) throws Exception {"),
                "if (!reaches(l.count, l.stepMs, ms)) continue;", "int n = index(l, ms);", "return one;",
                "if (v.live) throw new java.io.IOException(", "return null;");
        assertTrue("the seek bar's own rule", Sources.method(Sources.main("Previews"), "    boolean covers(long ms) {").contains("return reaches(l.count, l.stepMs, ms) && "));
    }

    /** Two pictures asked for one after the other can come the other way round: the one asked for later stays. */
    @Test
    public void theLaterAskedPictureStaysWhicheverComesFirst() throws Exception {
        Video o = video(Service.KICK, "o"), p = video(Service.KICK, "p");
        LeftAt.Ticket first = LeftAt.ticket(o, 500_000), second = LeftAt.ticket(o, 900_000);
        LeftAt.keep(first, jpeg("first"));
        LeftAt.keep(second, jpeg("second"));
        assertArrayEquals("in order: the later one replaces", jpeg("second"), LeftAt.read(LeftAt.address(o, 900_000)));
        first = LeftAt.ticket(p, 500_000);
        second = LeftAt.ticket(p, 900_000);
        LeftAt.keep(second, jpeg("second"));
        LeftAt.keep(first, jpeg("first"));
        assertArrayEquals("the other way round: the earlier one is dropped", jpeg("second"), LeftAt.read(LeftAt.address(p, 900_000)));
        assertNull(LeftAt.address(p, 500_000));
        assertArrayEquals(new String[]{"KICK_o.900.jpg", "KICK_p.900.jpg"}, files());
    }

    /** A black picture (a fade, a loading screen) isn't kept. */
    @Test
    public void aBlackPictureIsNoPicture() {
        int[] black = new int[96], night = new int[96], scene = new int[96];
        Arrays.fill(black, 0xFF000000);
        Arrays.fill(night, 0xFF060709);
        for (int i = 0; i < scene.length; i++) scene[i] = i % 4 == 0 ? 0xFF000000 : 0xFF3A5F7D;
        assertTrue(LeftAt.dark(black));
        assertTrue(LeftAt.dark(night));
        assertFalse(LeftAt.dark(scene));
        assertTrue(LeftAt.dark(new int[0]));
        int[] oneLight = black.clone();
        oneLight[5] = 0xFFFFFFFF; // a logo in a corner of a black screen
        assertTrue(LeftAt.dark(oneLight));
        int[] red = new int[96];
        Arrays.fill(red, 0xFF400000);
        assertFalse("any colour counts", LeftAt.dark(red));
    }

    /**
     * Nothing is done for the picture while a stream plays: the service's own is asked for by the tile. Only a player
     * whose service publishes none takes one itself, once, as the stream is left.
     */
    @Test
    public void thePlayerTakesOneOnlyOnLeavingAndOnlyWhereTheServiceHasNone() throws Exception {
        String view = Sources.main("StreamView"), nat = Sources.main("NativeStream"), web = Sources.main("WebStream");
        // As the screen goes (its picture is still there; once stopped it isn't), and only for a player that can take one
        // of a stream whose service has none: nobody else saves an extra time.
        ScreensTest.inOrder(Sources.method(view, "    final void leaving() {"), "Video v = video() != null ? video() : liveRec;",
                "if (released || v == null || !takesPictures() || Previews.has(v)) return;", "leaving = true;", "save();", "} finally {", "leaving = false;");
        ScreensTest.inOrder(Sources.method(Sources.main("MultiView"), "    protected void onPause() {"), "super.onPause();", "for (Pane p : panes) p.s.leaving();");
        assertTrue(Sources.method(view, "    boolean takesPictures() {").contains("return false;"));
        assertTrue(Sources.method(nat, "    boolean takesPictures() {").contains("return true;"));
        assertFalse("a service's page takes none", web.contains("takesPictures"));
        ScreensTest.inOrder(Sources.method(view, "    final void pictureFor(Video saved, long ms, long durationMs) {"),
                "if (!leaving || released || Previews.has(saved) || !inContinue(saved.live, ms, durationMs)) return;",
                "LeftAt.Ticket t = LeftAt.ticket(saved, ms);", "if (t != null) takePicture(t);");
        assertEquals("leaving is the only time", 1, Sources.count(view + nat + web, "leaving = true;"));
        ScreensTest.inOrder(Sources.method(view, "    final void saveLive() {"), "store.save(liveRec, pos, dur);", "pictureFor(liveRec, pos, dur);");
        ScreensTest.inOrder(Sources.method(nat, "    void save() {"), "store.save(video, at, dur);", "if (!done) pictureFor(video, at, dur);");
        // Only once it shows the place it was sent to; copied off the main thread, the answer not through the player's
        // own handler (closing the player drops what waits there), and let go of if it fails.
        ScreensTest.inOrder(Sources.method(nat, "    void takePicture(LeftAt.Ticket t) {"),
                "player.getPlaybackState() != Player.STATE_READY || pendingSeekMs >= 0) return;",
                "if (from != null && from.isValid()) LeftAt.copy(from, surface.getWidth(), surface.getHeight(), t);");
        ScreensTest.inOrder(Sources.method(Sources.main("LeftAt"), "    static void copy(android.view.Surface surface, int width, int height, Ticket t) {"), "work(() -> {",
                "createBitmap(WIDTH,", "android.view.PixelCopy.request(surface, frame,", "save(t, frame);", "else frame.recycle();", "}, App.MAIN);", "frame.recycle();");
        // A service's page isn't asked to draw its video (on some TVs that only gives black), and nothing is added to its pages.
        assertFalse(web.contains("LeftAt") || web.contains("takePicture") || web.contains("pictureFor"));
        assertFalse(DriftTest.src("TwitchWarm.java").contains("LeftAt"));
        assertFalse(Sources.main("LeftAt").contains("evaluateJavascript") || Sources.main("LeftAt").contains("postMessage"));
        assertNull("no name to keep one under", LeftAt.ticket(new Video(), 0));
        assertNull(LeftAt.ticket((Video) null, 0));
    }
}

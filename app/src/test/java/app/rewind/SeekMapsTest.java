package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

public class SeekMapsTest {
    @Test
    public void paceCountsMessagesOverTheirSpan() {
        StringBuilder b = new StringBuilder("{\"videoOffsetTimeMsec\":\"0\"}"); // pinned notice: not counted
        b.append(",{\"videoOffsetTimeMsec\":\"5000\"}"); // a stray one from long before
        for (int i = 0; i < 100; i++) b.append(",{\"videoOffsetTimeMsec\":\"").append(600_000 + i * 1000).append("\"}");
        // a message a second: 60 a minute, the stray one ignored
        assertEquals(60, Hype.paceOf(b.toString()), 1);
        assertEquals(0, Hype.paceOf("{}"));
        assertEquals(1, Hype.paceOf("{\"videoOffsetTimeMsec\":\"5000\"}"));
        assertEquals(0, Hype.paceOf("\"videoOffsetTimeMsec\":\"" + "9".repeat(40)));
    }

    private static Clips.Clip clip(long atMs) {
        Clips.Clip c = new Clips.Clip();
        c.atMs = atMs;
        c.lengthMs = 30_000;
        return c;
    }

    @Test
    public void clipGraphMarksWhereMostClipped() {
        long dur = 3600_000L; // 60 slices of a minute
        List<Clips.Clip> cs = new ArrayList<>();
        for (int i = 0; i < 5; i++) cs.add(clip(30 * 60_000L + i * 1000));
        cs.add(clip(5 * 60_000L));
        Hype.Map m = Clips.graph(cs, dur);
        assertNotNull(m);
        assertEquals(60, m.levels.length);
        assertTrue(m.peak[30]);
        assertTrue(!m.peak[5]); // a single clip isn't a moment
        assertEquals(1f, m.levels[30], 1e-6);
        List<long[]> ms = m.moments(dur);
        assertEquals(1, ms.size());
        assertEquals(30 * 60_000L, ms.get(0)[0]); // clips need no chat delay
        assertNull(Clips.graph(new ArrayList<>(), dur));
    }

    /** Kick's clips of a stream from an hour ago, a page of two for each cursor; {@code at} runs as each page is asked for. */
    private static KickProvider.Web kickClips(java.util.function.IntConsumer at) {
        return url -> {
            int page = url.contains("&cursor=") ? Integer.parseInt(url.replaceFirst(".*&cursor=", "")) : 0;
            at.accept(page);
            if (page == 3) throw new java.io.IOException("page didn't load");
            List<String> clips = new ArrayList<>();
            for (int i = 0; i < 2; i++) clips.add("{\"created_at\":\"" + Clips.iso(START + (50 - page * 10 - i) * 60_000L)
                    + "\",\"duration\":30,\"livestream_id\":\"1\",\"title\":\"clip " + page + "." + i + "\"}");
            return Http.parse("{\"clips\":[" + String.join(",", clips) + "],\"nextCursor\":\"" + (page + 1) + "\"}");
        };
    }

    private static final long START = 1_800_000_000_000L;

    /** A page of clips that doesn't load doesn't lose the ones already found; a list cut short says so, so it isn't kept. */
    @Test
    public void clipsAlreadyFoundCountWhenAPageFails() throws Exception {
        Video v = new Video();
        v.service = Service.KICK;
        v.channelLogin = "demo";
        v.startedAt = START;
        v.durationMs = 3600_000L;
        List<Clips.Clip> got = new ArrayList<>();
        assertFalse("not the whole list", Clips.kick(v, kickClips(page -> { }), got));
        assertEquals(6, got.size());
        assertEquals("clip 0.0", got.get(0).title);
        assertThrows("nothing found: a failure", java.io.IOException.class, () -> Clips.kick(v, url -> {
            throw new java.io.IOException("down");
        }, new ArrayList<>()));
        v.startedAt = START + 45 * 60_000L; // the second page's are from before it began
        got.clear();
        assertTrue(Clips.kick(v, kickClips(page -> { }), got));
        assertEquals(2, got.size());
        assertTrue("only a whole list is kept", Sources.method(Sources.main("Clips"), "    static Runnable load(").contains("if (whole) recent.put(key, out, System.currentTimeMillis());"));
    }

    /** Closing the player stops the reading of clips at the page it's on. */
    @Test
    public void clipsStopBeingReadWhenThePlayerCloses() throws Exception {
        List<Integer> read = new ArrayList<>();
        Video v = new Video();
        v.service = Service.KICK;
        v.channelLogin = "demo";
        v.startedAt = START;
        v.durationMs = 3600_000L;
        try {
            assertThrows(java.io.InterruptedIOException.class, () -> Clips.kick(v, kickClips(page -> {
                read.add(page);
                if (page == 1) Thread.currentThread().interrupt(); // as cancelling its job does
            }), new ArrayList<>()));
        } finally {
            Thread.interrupted();
        }
        assertEquals(java.util.Arrays.asList(0, 1), read);
        assertTrue(Sources.method(Sources.main("Clips"), "    static Runnable load(").contains("return jobs.join(key, "));
        String maps = Sources.main("SeekMaps");
        assertTrue(maps.contains("cancelClips = Clips.load("));
        assertTrue(Sources.method(maps, "    void release() {").contains("if (cancelClips != null) cancelClips.run();"));
    }

    @Test
    public void evenVolumeLabels() {
        assertEquals("+4.5 dB", EvenVolume.label(4.46f));
        assertEquals("−3.0 dB", EvenVolume.label(-3f));
        assertEquals("0.0 dB", EvenVolume.label(0.01f));
        assertEquals("—", EvenVolume.label(Float.NaN));
    }

    /** RMS (dBFS) of a sine after running through the processor for {@code seconds}, measured over the last second. */
    private static double run(EvenVolume.Processor p, double amp, double seconds) throws Exception {
        int rate = 48000, frames = (int) (rate * seconds);
        ByteBuffer in = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder());
        for (int i = 0; i < frames; i++) {
            short v = (short) Math.round(amp * 32767 * Math.sin(2 * Math.PI * 1000 * i / rate));
            in.putShort(v).putShort(v);
        }
        in.flip();
        p.queueInput(in);
        ByteBuffer out = p.getOutput();
        int n = out.remaining() / 4;
        double sum = 0, peak = 0;
        for (int i = 0; i < n; i++) {
            short l = out.getShort();
            out.getShort();
            if (i >= n - rate) {
                sum += (l / 32768.0) * (l / 32768.0);
                peak = Math.max(peak, Math.abs(l / 32768.0));
            }
        }
        assertTrue("peak " + peak, !EvenVolume.on || peak <= 0.9);
        return 10 * Math.log10(sum / rate);
    }

    private static EvenVolume.Processor processor() throws Exception {
        EvenVolume.Processor p = new EvenVolume.Processor();
        p.configure(new AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT));
        p.flush();
        assertTrue(p.isActive());
        return p;
    }

    @Test
    public void evenVolumeBringsQuietAndLoudTogether() throws Exception {
        EvenVolume.on = true;
        try {
            double quiet = run(processor(), 0.02, 20); // −37 dBFS in
            double loud = run(processor(), 0.7, 20);   // −6 dBFS in
            assertTrue("quiet " + quiet + " loud " + loud, loud - quiet < 10); // 31 dB apart before
            assertTrue(quiet > -30);
            assertTrue(loud < -12);
        } finally {
            EvenVolume.on = false;
        }
    }

    @Test
    public void evenVolumeOffLeavesAudioAlone() throws Exception {
        EvenVolume.on = false;
        double out = run(processor(), 0.1, 3);
        assertEquals(20 * Math.log10(0.1 / Math.sqrt(2)), out, 0.1);
    }

    @Test public void volumeReacquiresQuietProgrammeAfterSilence() throws Exception {
        EvenVolume.on = true;
        try {
            EvenVolume.Processor p = processor();
            run(p, 1, 5);
            float before = p.shownDb;
            run(p, 0, 3);
            assertEquals(before, p.shownDb, 0.1);
            assertTrue(run(p, 0.03, 20) > -27);
        } finally {
            EvenVolume.on = false;
        }
    }

    @Test public void disablingLimiterRestoresFullScale() throws Exception {
        EvenVolume.Processor p = processor();
        EvenVolume.on = true;
        try {
            run(p, 1, 5);
        } finally {
            EvenVolume.on = false;
        }
        run(p, 1, 1);
        assertEquals(-3.01, run(p, 1, 1), 0.01);
    }

    @Test public void pendingSurroundFormatStillDrainsStereo() throws Exception {
        EvenVolume.Processor p = processor();
        p.configure(new AudioProcessor.AudioFormat(48000, 6, C.ENCODING_PCM_16BIT));
        ByteBuffer in = ByteBuffer.allocateDirect(4096);
        p.queueInput(in);
        assertEquals(0, in.remaining());
        assertEquals(4096, p.getOutput().remaining());
        p.flush();
        in.clear();
        p.queueInput(in);
        assertEquals(4092, p.getOutput().remaining());
    }

    @Test public void longReplayBoundsSamplingWhileKeepingAllSlices() {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        int[] counts = Hype.sample(at -> { calls.incrementAndGet(); return 7; }, 3 * 3600_000L, true);
        assertEquals(160, counts.length);
        assertEquals(160, calls.get());
        assertEquals(14, counts[0]);
    }
}

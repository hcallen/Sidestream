package app.rewind;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * How busy chat was along a past stream: chat replay is sampled at evenly spaced moments (a few seconds
 * each), the busiest stretches are marked as "hype moments". Worked out once per stream, kept on disk.
 */
final class Hype {
    /** The levels (0..1) per slice, and which slices are hype moments. */
    static final class Map {
        final float[] levels;
        final boolean[] peak;
        /** For each hype moment: the slice its busy stretch started in (chat building up to it). */
        final int[] from;
        /** From chat (it answers a little late), or from how often each part was replayed (YouTube). */
        boolean chat = true;

        Map(float[] levels, boolean[] peak, int[] from) {
            this.levels = levels;
            this.peak = peak;
            this.from = from;
        }

        /**
         * The hype moments, busiest first: {where to start watching in ms, how busy 0..100, end of the busiest
         * slice in ms}. It starts where chat began to build up, a little before (chat reacts after the moment).
         */
        List<long[]> moments(long durMs) {
            List<long[]> out = new ArrayList<>();
            int n = levels.length;
            if (n == 0 || durMs <= 0) return out;
            for (int i = 0; i < n; i++) {
                if (!peak[i]) continue;
                long start = Math.max(0, durMs * from[i] / n - (chat ? CHAT_LAG_MS : 0));
                out.add(new long[]{start, Math.round(levels[i] * 100), durMs * (i + 1) / n});
            }
            Collections.sort(out, (x, y) -> Long.compare(y[1], x[1]));
            return out;
        }
    }

    private static final int MIN_SLICES = 40, MAX_SLICES = 160, MAX_MOMENTS = 10;
    /** Chat answers what happened on stream a little later: moments start this much earlier. */
    private static final long CHAT_LAG_MS = 15_000;
    /** How far back a moment's build-up is followed, in slices. */
    private static final int MAX_BUILD_UP = 3;
    private static final long SLICE_TARGET_MS = 60_000, MIN_STREAM_MS = 10 * 60_000L, MIN_VIDEO_MS = 2 * 60_000L;
    private static final ReplayJobs<Map> jobs = new ReplayJobs<>();
    private static ExecutorService pool;

    private Hype() {
    }

    static synchronized ExecutorService pool() {
        if (pool == null) {
            ThreadPoolExecutor p = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
                Thread t = new Thread(r, "hype");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            });
            p.allowCoreThreadTimeOut(true); // one map now and then: its threads go when idle
            pool = p;
        }
        return pool;
    }

    /**
     * Whether a map can be worked out at all: a stream that has ended and is long enough, with chat replay to
     * sample (Kick; YouTube's own, found once its page is read).
     */
    static boolean possible(Video v, ChatSource src) {
        if (v == null || v.live || v.durationMs < MIN_STREAM_MS) return false;
        if (v.service == Service.YOUTUBE) return !v.id.isEmpty();
        return src != null && v.startedAt > 0;
    }

    /** Whether YouTube may say how often each part of the video was replayed. */
    static boolean replaysPossible(Video v) {
        return v != null && v.service == Service.YOUTUBE && !v.live && v.durationMs >= MIN_VIDEO_MS && !v.id.isEmpty();
    }

    /** YouTube's "most replayed" changes as people watch: read again after a day. */
    private static final long REPLAYS_KEPT_MS = 24 * 3600_000L;

    private static File fileFor(Context c, Video v, String suffix) {
        return new File(new File(c.getCacheDir(), "hype"), CacheLimit.nameOf(v) + suffix + ".txt");
    }

    /**
     * Works out (or reads back) the stream's map off the main thread; {@code done} runs on the main thread,
     * with null when there's nothing to draw (chat was too quiet, or couldn't be read).
     */
    static Runnable load(Context c, Video v, ChatSource src, Consumer<Map> done) {
        if (!possible(v, src)) return () -> {};
        File f = fileFor(c, v, "");
        final long dur = v.durationMs, start = v.startedAt;
        final String id = v.id;
        final boolean yt = v.service == Service.YOUTUBE;
        return jobs.join(f, r -> App.MAIN.post(r), () -> {
            Map m = null;
            try {
                int[] counts = read(f);
                if (counts == null) {
                    if (yt) {
                        YouTubeWeb.Replay r = YouTubeWeb.replay(id);
                        if (r.continuation != null) counts = sample(off -> youTubeRate(r, off), dur, false);
                    } else {
                        // On long streams a single midpoint per slice bounds background downloads.
                        counts = sample(off -> batch(src, start + off), dur, true);
                    }
                    if (counts != null) write(f, counts);
                }
                m = counts == null ? null : build(counts);
            } catch (Exception ignored) { // no map this time; whoever waits still hears back
            }
            return m;
        }, done);
    }

    /** YouTube's Most replayed, as a map (its moments: the most replayed parts); null when YouTube has none. */
    static Runnable loadReplays(Context c, Video v, Consumer<Map> done) {
        if (!replaysPossible(v)) return () -> {};
        File f = fileFor(c, v, "_r");
        final String id = v.id;
        return jobs.join(f, r -> App.MAIN.post(r), () -> {
            Map m = null;
            try {
                int[] heat = System.currentTimeMillis() - f.lastModified() < REPLAYS_KEPT_MS ? read(f) : null;
                if (heat == null) {
                    heat = YouTubeWeb.replay(id).heat;
                    if (heat != null) write(f, heat);
                }
                m = heat == null ? null : build(heat);
                if (m != null) m.chat = false;
            } catch (Exception ignored) {
            }
            return m;
        }, done);
    }

    /**
     * Chat's pace in each slice: two of the site's few-second batches, a quarter and three quarters in, read with
     * {@code rate} (by ms into the stream; -1 when it fails). Null when too many requests fail.
     */
    /** How many slices a stream of this length is cut into (the clips graph uses the same, so the two line up). */
    static int slices(long dur) {
        return (int) Math.max(MIN_SLICES, Math.min(MAX_SLICES, dur / SLICE_TARGET_MS));
    }

    /** Sample twice on short Kick replays. Cap longer jobs at one midpoint per slice, counted double. */
    static int[] sample(java.util.function.LongToIntFunction rate, long dur, boolean twice) {
        int n = slices(dur);
        long slice = dur / n;
        List<Callable<Integer>> jobs = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            final long a = i * slice + slice / 4, b = i * slice + slice * 3 / 4;
            final long mid = i * slice + slice / 2;
            jobs.add(() -> {
                if (!twice || n > 80) {
                    int x = rate.applyAsInt(mid);
                    return x < 0 ? -1 : x * 2;
                }
                int x = rate.applyAsInt(a);
                if (Thread.currentThread().isInterrupted()) return -1;
                int y = rate.applyAsInt(b);
                return x < 0 && y < 0 ? -1 : x < 0 ? y * 2 : y < 0 ? x * 2 : x + y;
            });
        }
        int[] out = new int[n];
        int failed = 0;
        try {
            List<Future<Integer>> fs = pool().invokeAll(jobs);
            for (int i = 0; i < n; i++) {
                out[i] = fs.get(i).get();
                if (out[i] < 0) failed++;
            }
        } catch (Exception e) {
            return null;
        }
        return failed * 4 > n ? null : out;
    }

    /** YouTube's replay answers with about 100 messages around the moment asked for: their pace, per minute. */
    private static int youTubeRate(YouTubeWeb.Replay r, long offMs) {
        for (int tries = 0; tries < 2 && !Thread.currentThread().isInterrupted(); tries++) {
            try {
                return paceOf(YouTubeWeb.replayBatch(r, offMs));
            } catch (Exception ignored) {
            }
        }
        return -1;
    }

    /**
     * The messages' pace (per minute) in a replay batch, from their places in the video; it's never parsed whole.
     * Over the middle half of them: a batch can hold a few stray messages from long before.
     */
    static int paceOf(String reply) {
        String key = "\"videoOffsetTimeMsec\":\"";
        long[] ts = new long[64];
        int k = 0;
        for (int i = reply.indexOf(key); i >= 0; i = reply.indexOf(key, i + key.length())) {
            int a = i + key.length(), b = reply.indexOf('"', a);
            if (b < 0 || b - a > 15) break;
            long t;
            try {
                t = Long.parseLong(reply.substring(a, b));
            } catch (NumberFormatException e) {
                continue;
            }
            if (t <= 0) continue; // a notice pinned at the start
            if (k == ts.length) ts = java.util.Arrays.copyOf(ts, k * 2);
            ts[k++] = t;
        }
        if (k < 4) return k;
        java.util.Arrays.sort(ts, 0, k);
        int lo = k / 4, hi = k * 3 / 4;
        return Math.round((hi - lo) * 60_000f / Math.max(1000, ts[hi] - ts[lo]));
    }

    private static int batch(ChatSource src, long at) {
        for (int tries = 0; tries < 2 && !Thread.currentThread().isInterrupted(); tries++) {
            try {
                return (int) Math.round(ChatSource.perWindow(src.after(at)));
            } catch (Exception ignored) {
            }
        }
        return -1;
    }

    static Map build(int[] counts) {
        int n = counts.length;
        if (n < 3) return null;
        int[] known = Arrays.stream(counts).filter(x -> x >= 0).sorted().toArray();
        if (known.length == 0) return null;
        long total = 0;
        for (int x : known) total += x;
        if (total < known.length * 2L) return null; // too quiet to tell busy moments apart
        float median = known[known.length / 2];
        float[] c = new float[n];
        for (int i = 0; i < n; i++) c[i] = counts[i] < 0 ? median : counts[i];
        float[] s = smooth(c);
        float max = max(s);
        if (max <= 0) return null;
        float smoothedMedian = median(s);
        float floor = Math.max(smoothedMedian * 1.6f, smoothedMedian + 3);
        boolean[] peak = peaks(s, i -> s[i] >= floor, MAX_MOMENTS);
        // Where each moment began: back from its busiest slice while chat was still well above usual.
        int[] from = new int[n];
        for (int i = 0; i < n; i++) {
            from[i] = i;
            if (!peak[i]) continue;
            float top = Math.max(c[i], Math.max(i > 0 ? c[i - 1] : 0, i + 1 < n ? c[i + 1] : 0));
            float busy = median + (top - median) / 2;
            int j = i;
            while (j > 0 && i - j < MAX_BUILD_UP && c[j - 1] >= busy) j--;
            from[i] = j;
        }
        float[] levels = new float[n];
        for (int i = 0; i < n; i++) levels[i] = s[i] / max;
        return new Map(levels, peak, from);
    }

    /** Each slice evened out with its neighbours (1-2-1), so one odd slice isn't a moment. Shared with the clips map. */
    static float[] smooth(float[] c) {
        int n = c.length;
        float[] s = new float[n];
        for (int i = 0; i < n; i++) s[i] = (c[Math.max(0, i - 1)] + 2 * c[i] + c[Math.min(n - 1, i + 1)]) / 4f;
        return s;
    }

    static float max(float[] s) {
        float max = 0;
        for (float x : s) max = Math.max(max, x);
        return max;
    }

    /**
     * The moments in a smoothed map: its local tops that are {@code enough}, the highest first, {@code most} at the
     * most and none within three slices of a higher one.
     */
    static boolean[] peaks(float[] s, java.util.function.IntPredicate enough, int most) {
        int n = s.length;
        List<Integer> tops = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            boolean localMax = (i == 0 || s[i] >= s[i - 1]) && (i == n - 1 || s[i] > s[i + 1]);
            if (localMax && enough.test(i)) tops.add(i);
        }
        Collections.sort(tops, (x, y) -> Float.compare(s[y], s[x]));
        boolean[] peak = new boolean[n];
        List<Integer> kept = new ArrayList<>();
        for (int i : tops) {
            if (kept.size() >= most) break;
            boolean near = false;
            for (int k : kept) if (Math.abs(k - i) < 3) near = true;
            if (near) continue;
            kept.add(i);
            peak[i] = true;
        }
        return peak;
    }

    private static float median(float[] a) {
        float[] b = a.clone();
        Arrays.sort(b);
        return b[b.length / 2];
    }

    private static int[] read(File f) {
        if (!f.isFile()) return null;
        try {
            String[] parts = new String(CacheLimit.read(f, 8192), StandardCharsets.US_ASCII).trim().split(",");
            int[] out = new int[parts.length];
            for (int i = 0; i < parts.length; i++) out[i] = Integer.parseInt(parts[i].trim());
            return out.length >= MIN_SLICES ? out : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static void write(File f, int[] counts) {
        f.getParentFile().mkdirs();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < counts.length; i++) b.append(i == 0 ? "" : ",").append(counts[i]);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(b.toString().getBytes(StandardCharsets.US_ASCII));
        } catch (Exception ignored) {
        }
        pruneOld(f.getParentFile());
    }

    /** Keeps the newest 200 maps. */
    private static void pruneOld(File dir) {
        CacheLimit.keepNewest(dir, 200);
    }
}

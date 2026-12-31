package app.rewind;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Small pictures of a recording for the seek bar, from the thumbnail sheets the services publish for their own.
 * For the bar nothing is fetched until the first seek; then one sheet at a time on a low-priority thread, always
 * for where the marker is now, with only a few kept in memory: used from the main thread. {@link #pictureAt} is
 * the one picture of a place, for a Continue watching tile, fetched on the caller's (background) thread.
 */
final class Previews {
    /** One set of pictures, {@code stepMs} apart, {@code cols × rows} to a sheet. */
    private abstract static class Level {
        long stepMs;
        int cols = 1, rows = 1, count;

        abstract Bitmap sheet(int n) throws Exception;

        void close() {
        }
    }

    private interface Source {
        /** Coarsest first; empty when the recording has no pictures. */
        List<Level> load() throws Exception;
    }

    private static final int MEMORY = 6 << 20;
    /** The finer pictures are fetched only once the marker rests this long. */
    private static final long FINE_AFTER_MS = 150;
    /** A live recording's list is read again this long after the last time, and one that couldn't be had asked for again. */
    private static final long RELOAD_MS = 60_000;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "previews");
        t.setDaemon(true);
        return t;
    });

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Source source;
    private final boolean live;
    private final LruCache<String, Bitmap> sheets = new LruCache<String, Bitmap>(MEMORY) {
        @Override
        protected int sizeOf(String key, Bitmap b) {
            return b.getByteCount();
        }
    };
    private final Set<String> failed = new HashSet<>();
    private List<Level> levels;
    private long loadedAt, wanted = -1, wantedSince;
    private boolean busy;
    /** Raised by release(), so that work still on its way is dropped. */
    private int generation;
    private final Runnable pump = this::pump;
    /** A picture arrived. */
    Runnable onReady;

    private Previews(Source source, boolean live) {
        this.source = source;
        this.live = live;
    }

    /** Where a recording's pictures are listed; null when the service has none. Only Kick has them while the stream goes on. */
    private static Source source(Video v) {
        if (v.id.isEmpty()) return null;
        switch (v.service) {
            case KICK:
                return () -> kick(v.id);
            case TWITCH:
                return v.live ? null : () -> twitch(v); // made once the stream has ended
            case YOUTUBE:
                return v.live ? null : () -> youtube(v.id);
            case RUMBLE:
                return v.live ? null : () -> rumble(v.id);
            default:
                return null;
        }
    }

    /** Null when the service has none. */
    static Previews of(Video v) {
        Source s = source(v);
        return s == null ? null : new Previews(s, v.live);
    }

    /** Whether the service publishes pictures of this recording. */
    static boolean has(Video v) {
        return source(v) != null;
    }

    /**
     * The recording's picture nearest to {@code ms}, the finest there is, as a bitmap of its own; null when it has
     * none. Asks the service and downloads one sheet: on a worker thread.
     */
    static Bitmap pictureAt(Video v, long ms) throws Exception {
        Source s = source(v);
        if (s == null) return null;
        List<Level> levels = s.load();
        try {
            Rect src = new Rect();
            for (int i = levels.size() - 1; i >= 0; i--) {
                Level l = levels.get(i);
                if (!reaches(l.count, l.stepMs, ms)) continue; // its last picture isn't of there
                int n = index(l, ms);
                Bitmap sheet = null;
                try {
                    sheet = l.sheet(n / (l.cols * l.rows));
                } catch (Exception coarser) {
                    if (i == 0) throw coarser; // none could be had
                }
                if (sheet == null) continue;
                place(l, sheet, n, src);
                Bitmap one = Bitmap.createBitmap(sheet, src.left, src.top, src.width(), src.height());
                if (one != sheet) sheet.recycle();
                return one;
            }
            if (v.live) throw new java.io.IOException("no picture of there yet"); // still being recorded: asked again later
            return null;
        } finally {
            close(levels);
        }
    }

    /** For going back on a live stream: the pictures of its recording so far. */
    static Previews ofLive(Channel c) {
        if (c.service != Service.KICK) return null; // the others have them only for past streams
        return new Previews(() -> {
            Video rec = Provider.of(c.service).liveRecording(c);
            return rec == null ? Collections.emptyList() : kick(rec.id);
        }, true);
    }

    /** Whether there is a picture for this time (it may still be on its way). */
    boolean covers(long ms) {
        if (levels == null || levels.isEmpty()) return false;
        Level l = levels.get(0);
        return reaches(l.count, l.stepMs, ms) && !failed.contains(key(0, index(l, ms) / (l.cols * l.rows)));
    }

    /** Whether {@code count} pictures {@code stepMs} apart go as far as {@code ms}: a recording still being made has them only up to a while ago. */
    static boolean reaches(int count, long stepMs, long ms) {
        return ms < (count + 1) * stepMs;
    }

    /** The sheet with the picture nearest to {@code ms}, its place in {@code src}; null until it's here. Starts fetching it. */
    Bitmap at(long ms, Rect src) {
        if (ms != wanted) {
            wanted = ms;
            wantedSince = android.os.SystemClock.uptimeMillis();
        }
        pump();
        if (levels == null) return null;
        for (int i = levels.size() - 1; i >= 0; i--) {
            Level l = levels.get(i);
            int n = index(l, ms), per = l.cols * l.rows;
            Bitmap b = sheets.get(key(i, n / per));
            if (b == null) continue;
            place(l, b, n, src);
            return b;
        }
        return null;
    }

    /** Where picture {@code n} of the level is on its sheet {@code b}. */
    private static void place(Level l, Bitmap b, int n, Rect src) {
        int per = l.cols * l.rows, at = n % per, left = l.count - (n - at); // the last sheet can have fewer rows
        int rows = l.cols > 1 && left < per ? sheetRows(b, l, left) : l.rows;
        int w = b.getWidth() / l.cols, h = b.getHeight() / rows;
        src.set(at % l.cols * w, at / l.cols * h, (at % l.cols + 1) * w, (at / l.cols + 1) * h);
    }

    /** A part-filled last sheet is either full size with empty places, or only as tall as its pictures. */
    private static int sheetRows(Bitmap b, Level l, int pictures) {
        int used = (pictures + l.cols - 1) / l.cols;
        float w = b.getWidth() / (float) l.cols, full = w / (b.getHeight() / (float) l.rows), cut = w / (b.getHeight() / (float) used);
        return Math.abs(full - 16 / 9f) <= Math.abs(cut - 16 / 9f) ? l.rows : used;
    }

    private static int index(Level l, long ms) {
        return (int) Math.max(0, Math.min(l.count - 1, (ms + l.stepMs / 2) / l.stepMs));
    }

    private static String key(int level, int sheet) {
        return level + ":" + sheet;
    }

    /** Whether the list of pictures is asked for now: at first, then ({@code loadedAt}: last asked) while it's not here or grows. */
    static boolean asks(boolean listed, boolean live, long loadedAt, long now) {
        return loadedAt == 0 || (live || !listed) && now - loadedAt > RELOAD_MS;
    }

    /** Fetches the next thing the marker needs, if nothing is being fetched. */
    private void pump() {
        if (busy || wanted < 0) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (asks(levels != null, live, loadedAt, now) && !covers(wanted)) {
            busy = true;
            final int g = generation;
            worker.execute(() -> {
                List<Level> got;
                try {
                    got = source.load();
                } catch (Exception | OutOfMemoryError e) {
                    got = null; // not an answer: it may have pictures all the same
                }
                final List<Level> l = got;
                main.post(() -> {
                    if (g != generation) {
                        if (l != null) close(l);
                        return;
                    }
                    busy = false;
                    loadedAt = android.os.SystemClock.uptimeMillis();
                    if (l != null && (levels == null || !l.isEmpty())) {
                        if (levels != null) close(levels);
                        levels = l;
                        sheets.evictAll(); // a live recording's last sheet has grown
                        failed.clear();
                    }
                    ready();
                });
            });
            return;
        }
        if (levels == null) return; // couldn't be had just now
        // A finer sheet already covers this marker. Never refetch coarser sheets it evicted.
        int first = 0;
        for (int i = levels.size() - 1; i >= 0; i--) {
            Level level = levels.get(i);
            if (sheets.get(key(i, index(level, wanted) / (level.cols * level.rows))) != null) {
                first = i + 1;
                break;
            }
        }
        for (int i = first; i < levels.size(); i++) {
            final Level l = levels.get(i);
            final int n = index(l, wanted) / (l.cols * l.rows);
            final String k = key(i, n);
            if (sheets.get(k) != null || failed.contains(k)) continue;
            if (i > 0 && now - wantedSince < FINE_AFTER_MS) {
                main.removeCallbacks(pump);
                main.postDelayed(pump, FINE_AFTER_MS);
                return;
            }
            busy = true;
            final int g = generation;
            worker.execute(() -> {
                Bitmap got = null;
                try {
                    got = l.sheet(n);
                } catch (Exception | OutOfMemoryError ignored) {
                }
                final Bitmap b = got;
                main.post(() -> {
                    if (g != generation) return;
                    busy = false;
                    if (b == null || b.getByteCount() > MEMORY) failed.add(k);
                    else sheets.put(k, b);
                    ready();
                });
            });
            return;
        }
    }

    private void ready() {
        if (onReady != null) onReady.run();
        pump();
    }

    private static void close(List<Level> l) {
        if (!l.isEmpty()) worker.execute(() -> {
            for (Level x : l) x.close();
        });
    }

    /** Frees everything; a later seek starts again. */
    /** Lets go of the pictures (the list of where they are stays, so the next seek only fetches pictures). */
    void trim() {
        main.removeCallbacks(pump);
        wanted = -1;
        sheets.evictAll();
    }

    void release() {
        generation++;
        // Only the next fetch is called off: a result already on its way still comes, and being from before
        // (its generation) it's closed there. Dropping it here would leave its players and connections open.
        main.removeCallbacks(pump);
        if (levels != null) close(levels);
        levels = null;
        loadedAt = 0;
        busy = false;
        wanted = -1;
        sheets.evictAll();
        failed.clear();
    }

    // ---------------- services ----------------

    static int sampleSize(int width, int height) {
        int sample = 1;
        while ((long) Math.max(1, width / sample) * Math.max(1, height / sample) > MEMORY / 4)
            sample *= 2;
        return sample;
    }

    private static Level sheets(long stepMs, int cols, int rows, int count, java.util.function.IntFunction<String> url) {
        Level l = new Level() {
            @Override
            Bitmap sheet(int n) throws IOException {
                byte[] d = Http.getBytes(url.apply(n), 1 << 20);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(d, 0, d.length, o);
                if (o.outWidth <= 0 || o.outHeight <= 0) return null;
                o.inJustDecodeBounds = false;
                o.inSampleSize = sampleSize(o.outWidth, o.outHeight);
                o.inPreferredConfig = Bitmap.Config.RGB_565;
                return BitmapFactory.decodeByteArray(d, 0, d.length, o);
            }
        };
        l.stepMs = stepMs;
        l.cols = cols;
        l.rows = rows;
        l.count = count;
        return l;
    }

    private static void add(List<Level> out, Level l) {
        if (l.stepMs > 0 && l.cols > 0 && l.rows > 0 && l.count > 0) out.add(l);
    }

    private static List<Level> kick(String id) throws IOException {
        List<Level> out = new ArrayList<>();
        for (int secs : new int[]{60, 10}) {
            JSONObject o = Http.getJsonObject("https://web.kick.com/api/v1/videos/" + Http.enc(id) + "/storyboards?interval_secs=" + secs);
            JSONArray r = o.optJSONArray("renditions");
            JSONObject x = r == null ? null : r.optJSONObject(0);
            JSONArray s = x == null ? null : x.optJSONArray("sheets");
            if (s == null) continue;
            add(out, sheets(o.optLong("interval_secs") * 1000, x.optInt("columns"), x.optInt("rows"), o.optInt("count"), s::optString));
        }
        return out;
    }

    private static final Pattern TWITCH_PATH = Pattern.compile("/cf_vods/(d[a-z0-9]+)/([^/]+)/");

    /** The sheets lie beside the pictures Twitch's API gives for the recording. */
    private static List<Level> twitch(Video v) throws IOException {
        List<Level> out = new ArrayList<>();
        Matcher m = TWITCH_PATH.matcher(v.thumb);
        if (!m.find()) { // first watched while it was live: the picture saved then isn't the recording's
            JSONArray now = ((TwitchProvider) Provider.of(Service.TWITCH)).api("videos?id=" + Http.enc(v.id)).optJSONArray("data");
            m = TWITCH_PATH.matcher(now == null || now.length() == 0 ? "" : J.str(now.optJSONObject(0), "thumbnail_url"));
            if (!m.find()) return out;
        }
        String base = "https://" + m.group(1) + ".cloudfront.net/" + m.group(2) + "/storyboards/";
        JSONArray a = (JSONArray) Http.getJson(base + v.id + "-info.json");
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            JSONArray s = x == null ? null : x.optJSONArray("images");
            if (s == null || !"high".equals(J.str(x, "quality"))) continue;
            add(out, sheets((long) (x.optDouble("interval", 0) * 1000), x.optInt("cols"), x.optInt("rows"), x.optInt("count"), n -> base + s.optString(n)));
        }
        return out;
    }

    /** "address|level|level…", each level "width#height#count#cols#rows#interval#name#signature". */
    private static List<Level> youtube(String id) throws IOException {
        List<Level> out = new ArrayList<>();
        String[] p = YouTubeWeb.storyboard(id).split("\\|");
        for (int i = 1; i < p.length; i++) {
            String[] f = p[i].split("#");
            if (f.length < 8 || (J.parseLong(f[0]) < 160 && i < p.length - 1)) continue;
            String base = p[0].replace("$L", String.valueOf(i - 1)).replace("$N", f[6]) + "&sigh=" + f[7];
            add(out, sheets(J.parseLong(f[5]), (int) J.parseLong(f[3]), (int) J.parseLong(f[4]), (int) J.parseLong(f[2]),
                    n -> base.replace("$M", String.valueOf(n))));
        }
        return out;
    }

    private static final Pattern RUMBLE_EMBED = Pattern.compile("embed\\\\?/(v[a-z0-9]+)");

    /** Rumble has a tiny video instead: 320 × 180, one picture every two seconds, about 3 KB each. */
    private static List<Level> rumble(String id) throws Exception {
        if (!id.matches("v[a-z0-9]+")) return Collections.emptyList();
        Matcher m = RUMBLE_EMBED.matcher(Http.getString(RumbleProvider.SITE + "/api/Media/oembed.json?url="
                + Http.enc(RumbleProvider.SITE + "/" + id + "-x.html"), null));
        if (!m.find()) return Collections.emptyList();
        JSONObject o = Http.getJsonObject(RumbleProvider.SITE + "/embedJS/u3/?request=video&ver=2&v=" + m.group(1));
        JSONObject u = o.optJSONObject("u"), t = u == null ? null : u.optJSONObject("timeline"), meta = t == null ? null : t.optJSONObject("meta");
        String url = t == null ? "" : J.str(t, "url");
        long size = meta == null ? 0 : meta.optLong("size"), secs = o.optLong("duration");
        if (!url.startsWith("https://") || size <= 0 || secs <= 0) return Collections.emptyList();
        Level l = new TinyVideo(new Remote(url, size));
        l.stepMs = 2000;
        l.count = (int) (secs / 2);
        return Collections.singletonList(l);
    }

    /**
     * A video whose every frame stands alone: the one wanted is decoded by itself, in software, so the hardware
     * decoder playing the stream isn't disturbed. (The system's own frame grabber gives up on these.)
     */
    private static final class TinyVideo extends Level {
        private final MediaExtractor in = new MediaExtractor();
        private MediaCodec codec;
        private boolean used;

        TinyVideo(MediaDataSource src) throws IOException {
            try {
                in.setDataSource(src);
                MediaFormat f = in.getTrackFormat(0);
                String mime = f.getString(MediaFormat.KEY_MIME), name = null;
                for (MediaCodecInfo c : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos())
                    if (name == null && !c.isEncoder() && c.getName().matches("(?i)(omx\\.google|c2\\.android)\\..*")
                            && java.util.Arrays.asList(c.getSupportedTypes()).contains(mime)) name = c.getName();
                if (name == null) throw new IOException("no software decoder");
                in.selectTrack(0);
                f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
                codec = MediaCodec.createByCodecName(name);
                codec.configure(f, null, null, 0);
                codec.start();
            } catch (IOException | RuntimeException e) {
                close();
                throw e;
            }
        }

        @Override
        Bitmap sheet(int n) throws IOException {
            if (used) codec.flush();
            used = true;
            in.seekTo(n * stepMs * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
            int i = codec.dequeueInputBuffer(200_000);
            if (i < 0) throw new IOException("decoder busy");
            int size = in.readSampleData(codec.getInputBuffer(i), 0);
            codec.queueInputBuffer(i, 0, Math.max(0, size), 0, size < 0 ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
            // Nothing more is coming: the decoder hands the picture over instead of waiting for the next one.
            if (size >= 0 && (i = codec.dequeueInputBuffer(200_000)) >= 0) codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            for (int tries = 0; tries < 10; tries++) {
                int o = codec.dequeueOutputBuffer(info, 100_000);
                if (o < 0) continue;
                Bitmap b = null;
                if (info.size > 0) try (Image img = codec.getOutputImage(o)) {
                    if (img != null) b = bitmap(img);
                }
                codec.releaseOutputBuffer(o, false);
                if (b != null || (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return b;
            }
            return null;
        }

        private static Bitmap bitmap(Image img) {
            Rect c = img.getCropRect();
            int w = c.width(), h = c.height();
            int[] px = new int[w * h];
            Image.Plane[] p = img.getPlanes();
            java.nio.ByteBuffer yb = p[0].getBuffer(), ub = p[1].getBuffer(), vb = p[2].getBuffer();
            int yr = p[0].getRowStride(), yp = p[0].getPixelStride(), cr = p[1].getRowStride(), cp = p[1].getPixelStride();
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int at = (y + c.top) / 2 * cr + (x + c.left) / 2 * cp;
                    int l = 298 * ((yb.get((y + c.top) * yr + (x + c.left) * yp) & 255) - 16) + 128, u = (ub.get(at) & 255) - 128, v = (vb.get(at) & 255) - 128;
                    px[y * w + x] = 0xFF000000 | clamp(l + 459 * v) << 16 | clamp(l - 55 * u - 136 * v) << 8 | clamp(l + 541 * u); // BT.709
                }
            }
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.RGB_565);
        }

        private static int clamp(int v) {
            return Math.max(0, Math.min(255, v >> 8));
        }

        @Override
        void close() {
            if (codec != null) codec.release();
            in.release();
        }
    }

    /** A file on the web read in small pieces, so only the parts around the marker are downloaded. */
    private static final class Remote extends MediaDataSource {
        private static final int PIECE = 64 << 10;
        private final String url;
        private final long size;
        private final LruCache<Long, byte[]> pieces = new LruCache<>(8);

        Remote(String url, long size) {
            this.url = url;
            this.size = size;
        }

        @Override
        public synchronized int readAt(long pos, byte[] out, int off, int len) throws IOException {
            if (pos >= size) return -1;
            if (len == 0) return 0;
            long n = pos / PIECE;
            byte[] d = pieces.get(n);
            if (d == null) {
                Map<String, String> h = Collections.singletonMap("Range",
                        "bytes=" + n * PIECE + "-" + (Math.min(size, (n + 1) * PIECE) - 1));
                d = Http.getBytes(url, PIECE, h); // a server that ignores the range sends too much, and fails here
                pieces.put(n, d);
            }
            int at = (int) (pos - n * PIECE), k = Math.min(len, d.length - at);
            if (k <= 0) return -1;
            System.arraycopy(d, at, out, off, k);
            return k;
        }

        @Override
        public long getSize() {
            return size;
        }

        @Override
        public void close() {
        }
    }
}

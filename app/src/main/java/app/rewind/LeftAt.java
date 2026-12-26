package app.rewind;

import android.graphics.Bitmap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/**
 * The picture a stream showed about where you left it, for its Continue watching tile: one small JPEG per stream in
 * the cache, the newest {@link #KEEP} of them. It's the one nearest that place among the pictures the service
 * publishes for its own seek bar, asked for as the tile is drawn: nothing is done for it while the stream plays.
 * Only where a service publishes none does the player take one itself, once, as the stream is left.
 */
final class LeftAt {
    /** How wide a picture is kept: a tile is drawn about this wide. */
    static final int WIDTH = 480;
    /** How many streams' pictures are kept (about 25 KB each). */
    static final int KEEP = 60;
    /** A picture is at most this big. */
    static final int MOST_BYTES = 300_000;
    /** A picture from this near the place you left is "about there": no other is looked for. */
    static final long NEAR_MS = 60_000;
    /** A service that couldn't be asked for its picture is asked again after this long, when the tile is drawn. */
    static final long ASK_AGAIN_MS = 5 * 60_000L;
    private static final String FILE = "file:", END = ".jpg";

    /** Where they're kept; tests name another place. */
    static volatile File dir;
    /** The time since the TV started; tests set their own. */
    static volatile java.util.function.LongSupplier clock = android.os.SystemClock::uptimeMillis;
    /** How a "saved" is told on the main thread; tests run it where they are. */
    static volatile Consumer<Runnable> toMain = r -> App.MAIN.post(r);
    /** A service's own picture of {@code v} nearest {@code ms} (null: none); tests give their own. */
    static volatile Sheets sheets = Previews::pictureAt;

    interface Sheets {
        Bitmap at(Video v, long ms) throws Exception;
    }

    private static final class Pool {
        /** Writes and deletes the files, in order. */
        static final ExecutorService FILES = Workers.make(1, "left-at", 16, 30);
        /** Asks the services, one at a time: a row of tiles mustn't start a dozen downloads at once. */
        static final ExecutorService ASKS = Workers.make(1, "left-at-ask", 40, 30);
    }

    /** One stream's kept picture: its file, the place in the stream it shows, when it was saved, and its ticket's number (0: from before Sidestream started). */
    private static final class Kept {
        final String file;
        final long ms, at, no;

        Kept(String file, long ms, long at, long no) {
            this.file = file;
            this.ms = ms;
            this.at = at;
            this.no = no;
        }
    }

    /** Each stream's ({@link CacheLimit#nameOf}) kept picture; read from the folder once. Guarded by the class. */
    private static Map<String, Kept> known;
    /**
     * The place each stream's service was last asked about ({minute of the stream, when it may be asked again:
     * Long.MAX_VALUE once it answered}). Guarded by the class.
     */
    private static final Map<String, long[]> asked = new HashMap<>();
    private static Runnable listener;
    /** Numbers the tickets and the times a place was forgotten, in the order they happened. Guarded by the class. */
    private static long count, allForgotten;
    private static final Map<String, Long> forgotten = new HashMap<>();

    /**
     * What a picture on its way is for, numbered as it was asked for: one asked for before its stream's place was
     * forgotten isn't kept, and neither is one asked for before the picture the stream has by then.
     */
    static final class Ticket {
        final String stream;
        final long ms;
        private final long no;

        private Ticket(String stream, long ms, long no) {
            this.stream = stream;
            this.ms = ms;
            this.no = no;
        }
    }

    /** For a picture about to be taken of {@code v} at {@code ms}; null for a stream with no name to keep it under. */
    static Ticket ticket(Video v, long ms) {
        return v == null || v.id.isEmpty() ? null : ticket(CacheLimit.nameOf(v), ms);
    }

    static synchronized Ticket ticket(String stream, long ms) {
        return new Ticket(stream, ms, ++count);
    }

    private LeftAt() {
    }

    /** The folder, or null where there's no app to keep them for (tests of other things). */
    private static File dir() {
        File d = dir;
        return d != null ? d : Provider.app == null ? null : new File(Provider.app.getCacheDir(), "left");
    }

    /** "KICK_123.754.jpg": the stream, and the second of it the picture shows. */
    static String fileName(String stream, long ms) {
        return stream + "." + Math.max(0, ms / 1000) + END;
    }

    /** The stream a file is of, and its second ({name, seconds}); null for a file that isn't one of these. */
    static String[] parts(String file) {
        if (!file.endsWith(END)) return null;
        String[] p = file.substring(0, file.length() - END.length()).split("\\.");
        return p.length == 2 && !p[0].isEmpty() && p[1].matches("\\d{1,9}") ? p : null;
    }

    private static Map<String, Kept> known() { // caller holds the class
        if (known == null) {
            known = new HashMap<>();
            File d = dir();
            File[] files = d == null ? null : d.listFiles();
            if (files != null) for (File f : files) {
                String[] p = parts(f.getName());
                Kept before = p == null ? null : known.get(p[0]);
                long at = f.lastModified();
                if (p != null && (before == null || before.at < at)) known.put(p[0], new Kept(f.getName(), Long.parseLong(p[1]) * 1000, at, 0));
            }
        }
        return known;
    }

    /**
     * Where the picture of {@code v} from about {@code ms} is, for the picture loader, or null when it has none from
     * there (one from another part of the stream isn't where you left it). Each new picture has another address (it
     * ends with when it was saved), so a tile drawn from the last one is drawn again.
     */
    static String address(Video v, long ms) {
        if (v == null || v.id.isEmpty()) return null;
        File d = dir();
        Kept k;
        synchronized (LeftAt.class) {
            k = known().get(CacheLimit.nameOf(v));
        }
        return k == null || d == null || !near(k.ms, ms) ? null : FILE + new File(d, k.file).getPath() + "#" + k.at;
    }

    /** Whether {@link #address} gave this. */
    static boolean local(String address) {
        return address != null && address.startsWith(FILE);
    }

    /** The picture at {@code address}, as the loader reads one from the web. */
    static byte[] read(String address) throws IOException {
        int end = address.lastIndexOf('#');
        File f = new File(address.substring(FILE.length(), end < 0 ? address.length() : end));
        try {
            return CacheLimit.read(f, MOST_BYTES);
        } catch (IOException gone) { // the cache was trimmed: its tile goes back to the stream's own picture
            String[] p = parts(f.getName());
            Runnable tell = null;
            synchronized (LeftAt.class) {
                Kept k = p == null ? null : known().get(p[0]);
                if (k != null && k.file.equals(f.getName())) {
                    known.remove(p[0]);
                    asked.remove(p[0]); // its tile asks the service again
                    tell = listener;
                }
            }
            tell(tell);
            throw gone;
        }
    }

    /** The cache was emptied: none is left. */
    static synchronized void lost() {
        known = null;
        asked.clear(); // the services' pictures went too: they're asked for again
    }

    /** Told on the main thread whenever a picture was saved or lost (null: nobody). One screen at a time shows them. */
    static synchronized void listen(Runnable saved) {
        listener = saved;
    }

    /** Tells the screen that listened when this began, on the main thread, unless it has gone since. */
    private static void tell(Runnable tell) {
        if (tell != null) toMain.accept(() -> {
            synchronized (LeftAt.class) {
                if (listener != tell) return;
            }
            tell.run();
        });
    }

    /**
     * A Continue watching tile is drawn for {@code v}, left at {@code ms}: when no picture from about there is kept,
     * the service's own is asked for, once (told to the listener when it's here).
     */
    static void want(Video v, long ms) {
        if (v == null || v.id.isEmpty() || dir() == null || !Previews.has(v)) return;
        final String stream = CacheLimit.nameOf(v);
        final long minute = ms / NEAR_MS;
        final Ticket t;
        synchronized (LeftAt.class) {
            Kept k = known().get(stream);
            if (k != null && near(k.ms, ms)) return;
            if (asked.size() > 500) asked.clear();
            long[] last = asked.get(stream); // (only the last place counts: left somewhere else and back, it's asked again)
            if (last != null && last[0] == minute && !askDue(last[1], clock.getAsLong())) return;
            asked.put(stream, new long[]{minute, Long.MAX_VALUE});
            t = ticket(stream, ms);
        }
        final Video of = v.copy();
        try {
            Pool.ASKS.execute(() -> {
                try {
                    Bitmap b = sheets.at(of, ms);
                    if (b != null) save(t, b);
                    else if (of.live) askAgain(stream, minute, clock.getAsLong() + ASK_AGAIN_MS); // still being recorded: perhaps none yet
                } catch (Exception unreached) { // no network just now, perhaps: asked again later
                    askAgain(stream, minute, clock.getAsLong() + ASK_AGAIN_MS);
                } catch (OutOfMemoryError tooBig) {
                    ImageLoader.trim(true);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) { // the next time its tile is drawn
            askAgain(stream, minute, 0);
        }
    }

    /** Whether a service that couldn't give its picture is asked once more: from {@code again} on. */
    static boolean askDue(long again, long now) {
        return now >= again;
    }

    private static synchronized void askAgain(String stream, long minute, long from) {
        long[] last = asked.get(stream);
        if (last != null && last[0] == minute) last[1] = from;
    }

    static boolean near(long a, long b) {
        return Math.abs(a - b) < NEAR_MS;
    }

    /**
     * Copies what a player's surface shows into a small picture and keeps it for {@code t}. Off the main thread: the
     * copy waits for the picture (on most TVs right in the call).
     */
    static void copy(android.view.Surface surface, int width, int height, Ticket t) {
        if (t == null || width <= 0 || height <= 0) return;
        work(() -> {
            if (!surface.isValid()) return;
            final Bitmap frame;
            try {
                frame = Bitmap.createBitmap(WIDTH, Math.max(1, WIDTH * height / width), Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError tooBig) {
                ImageLoader.trim(true);
                return;
            }
            try {
                android.view.PixelCopy.request(surface, frame, result -> {
                    if (result == android.view.PixelCopy.SUCCESS) save(t, frame);
                    else frame.recycle();
                }, App.MAIN); // not the player's own: that one drops what waits as the player closes
            } catch (IllegalArgumentException gone) { // its surface went just now
                frame.recycle();
            }
        });
    }

    /** A picture for {@code t} ({@code frame}, which this lets go of): kept unless it's all but black. */
    static void save(Ticket t, Bitmap frame) {
        if (t == null || !work(() -> {
            try {
                if (dark(samples(frame))) return;
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(48_000);
                if (frame.compress(Bitmap.CompressFormat.JPEG, 80, out)) keep(t, out.toByteArray());
            } finally {
                frame.recycle();
            }
        })) frame.recycle(); // the next one will do
    }

    /** On the one thread that writes and deletes them, in order; false when too many wait already. */
    private static boolean work(Runnable r) {
        try {
            Pool.FILES.execute(r);
            return true;
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            return false;
        }
    }

    /** A few dozen of the picture's points, spread over it. */
    private static int[] samples(Bitmap b) {
        int cols = 12, rows = 8, w = b.getWidth(), h = b.getHeight();
        int[] out = new int[cols * rows];
        for (int y = 0; y < rows; y++)
            for (int x = 0; x < cols; x++) out[y * cols + x] = b.getPixel((2 * x + 1) * w / (2 * cols), (2 * y + 1) * h / (2 * rows));
        return out;
    }

    /**
     * Whether a picture with these points (colours, as Android packs them) is all but black: a fade, or a loading
     * screen. The tile is better off with the stream's own.
     */
    static boolean dark(int[] points) {
        long sum = 0;
        for (int p : points) sum += Math.max((p >> 16) & 0xFF, Math.max((p >> 8) & 0xFF, p & 0xFF));
        return points.length == 0 || sum < 16L * points.length;
    }

    /**
     * Writes the picture's file (whole, or not at all) in place of the stream's last one, drops the oldest over
     * {@link #KEEP}, and tells the listener. Not one asked for before its stream's place was forgotten, nor before
     * the picture the stream has by now (two asked for one after the other can come the other way round). On the
     * files' thread.
     */
    static void keep(Ticket t, byte[] jpeg) {
        File d = dir();
        if (d == null || jpeg.length == 0 || jpeg.length > MOST_BYTES) return;
        String name = fileName(t.stream, t.ms);
        File f = new File(d, name), part = new File(d, name + ".part");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        try (FileOutputStream out = new FileOutputStream(part)) {
            out.write(jpeg);
        } catch (IOException full) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            return;
        }
        Runnable tell;
        synchronized (LeftAt.class) {
            Map<String, Kept> all = known();
            Kept before = all.get(t.stream);
            Long gone = forgotten.get(t.stream);
            boolean late = t.no < allForgotten || (gone != null && t.no < gone) || (before != null && before.no > t.no);
            if (late || !part.renameTo(f)) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                return;
            }
            forgotten.remove(t.stream);
            if (before != null && !before.file.equals(name)) //noinspection ResultOfMethodCallIgnored
                new File(d, before.file).delete();
            // Each save has another time, also two within the same second (some file systems only keep whole seconds).
            all.put(t.stream, new Kept(name, t.ms, Math.max(f.lastModified(), before == null ? 0 : before.at + 1), t.no));
            if (all.size() > KEEP) {
                CacheLimit.keepNewest(d, KEEP);
                all.values().removeIf(k -> !new File(d, k.file).exists());
            }
            tell = listener;
        }
        tell(tell);
    }

    /** The stream is no longer in Continue watching (finished, or taken out): its picture goes, and so does one on its way. */
    static void forget(Video v) {
        File d = dir();
        if (v == null || v.id.isEmpty() || d == null) return;
        String stream = CacheLimit.nameOf(v);
        Kept k;
        synchronized (LeftAt.class) {
            if (forgotten.size() > 500) forgotten.clear();
            forgotten.put(stream, ++count);
            asked.remove(stream); // watched again, it's asked about again
            k = known().remove(stream);
        }
        if (k == null) return;
        final File f = new File(d, k.file);
        if (!work(f::delete)) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    /** History was cleared: every picture goes, with any on its way and whatever else is in the folder. */
    static void forgetAll() {
        final File d = dir();
        if (d == null) return;
        synchronized (LeftAt.class) {
            allForgotten = ++count;
            forgotten.clear();
            asked.clear();
            known().clear();
        }
        Runnable all = () -> {
            File[] files = d.listFiles();
            if (files != null) for (File f : files) //noinspection ResultOfMethodCallIgnored
                f.delete();
        };
        if (!work(all)) all.run();
    }
}

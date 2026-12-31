package app.rewind;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;

/** Minimal logo loader: background download, downsampling, memory cache. */
final class ImageLoader {
    /** One cache for every screen (each used to keep its own 24 MB), sized to what the device allows. */
    private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(
            (int) Math.min(32L << 20, Runtime.getRuntime().maxMemory() / 6)) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private static volatile boolean lowMemory;
    /** Until then pictures are loaded small: the TV ran short of memory while Sidestream was in use. */
    private static volatile long pressureUntil;
    private static long lastArrow, movingUntil;

    static void configure(boolean low) {
        lowMemory = low;
        cache.resize((int) Math.min((low ? 8L : 32L) << 20, Runtime.getRuntime().maxMemory() / (low ? 12 : 6)));
    }

    static void trim(boolean critical) {
        pressureUntil = android.os.SystemClock.uptimeMillis() + 60_000;
        cache.trimToSize(critical ? 0 : cache.maxSize() / 2);
    }

    /** Android's word on memory ({@link android.content.ComponentCallbacks2}). */
    static void trim(int level) {
        if (whileInUse(level)) trim(level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL);
        else cache.trimToSize(0); // the pictures go, but back within the minute they load in full, not small
    }

    /** Short of memory while Sidestream is on screen; from UI_HIDDEN up the levels only say that it isn't any more. */
    static boolean whileInUse(int level) {
        return level < android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN;
    }

    static void navigation(android.view.KeyEvent e) {
        int k = e.getKeyCode();
        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN || k < android.view.KeyEvent.KEYCODE_DPAD_UP || k > android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastArrow < 180) movingUntil = now + 180;
        lastArrow = now;
    }

    private final LruCache<String, Long> failed = new LruCache<>(256);
    /** How many times in a row each address failed: the first failure is tried again by itself ({@link #retryIn}). Main thread only. */
    private final LruCache<String, Integer> failures = new LruCache<>(256);
    /** A picture that didn't load is tried once more this soon (a dropped connection, a slow answer), where it's still wanted. */
    static final long RETRY_MS = 3000;

    /**
     * When a picture that didn't load is tried again by itself, after its {@code failures}th failure in a row: soon
     * after the first, and not after that (a minute later whoever still wants it asks again: {@link #deferRetry}).
     * Below 0: not by itself.
     */
    static long retryIn(int failures) {
        return failures == 1 ? RETRY_MS : -1;
    }

    /**
     * These tiles are going (their row is drawn again): nothing more is fetched for them, so the pictures of the ones
     * replacing them aren't kept waiting behind theirs. Main thread.
     */
    void forget(android.view.View root) {
        if (root instanceof ImageView) {
            Object tag = root.getTag();
            if (tag instanceof String) {
                Map<ImageView, Boolean> waiting = loading.get(tag);
                if (waiting != null) waiting.remove(root);
                root.setTag(null); // a load put off until later finds it isn't wanted there any more
            }
            missing.remove(root);
        } else if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) forget(group.getChildAt(i));
        }
    }
    // Main thread owns the registry. Workers only check their own set before downloading.
    private final Map<String, Map<ImageView, Boolean>> loading = new HashMap<>();
    private final ExecutorService pool = Workers.IMAGES;
    /** While a screen opens, pictures you can see come first; the rest wait this long from its opening. */
    private static final long OPENING_MS = 4000;
    private final long openedAt = android.os.SystemClock.uptimeMillis();
    private long nextBackgroundLoad;
    private final android.graphics.Rect seen = new android.graphics.Rect();

    /** For what comes up by itself (a pop-up): not put off while arrows are pressed or a screen opens, since it is gone again in seconds. */
    boolean atOnce;

    /** The screen closed: nothing more is fetched for it. */
    private volatile boolean closed;
    private final Handler main = new Handler(Looper.getMainLooper());

    /** Pictures that didn't load, by where they belong: {address, size}. Main thread only. */
    private final Map<ImageView, Object[]> missing = new WeakHashMap<>();

    /** Tries those again (a screen that keeps its tiles calls this when it's back on screen). */
    void retryMissing() {
        if (missing.isEmpty()) return;
        Map<ImageView, Object[]> again = new HashMap<>(missing);
        missing.clear();
        for (Map.Entry<ImageView, Object[]> e : again.entrySet()) {
            ImageView iv = e.getKey();
            if (iv.isAttachedToWindow() && belongs(iv.getTag(), (String) e.getValue()[0]))
                load((String) e.getValue()[0], iv, (Integer) e.getValue()[1]);
        }
    }

    /** The picture is still wanted there: {@code tag} is "address@size" (see load). */
    static boolean belongs(Object tag, String url) {
        return tag instanceof String && ((String) tag).startsWith(url + "@");
    }

    /** Whether a place showing what was loaded as {@code tag} must load {@code picture} instead. */
    static boolean changed(Object tag, String picture) {
        if (picture == null || picture.isEmpty()) return tag instanceof String && !((String) tag).startsWith("@"); // a picture to take away
        return !belongs(tag, picture);
    }

    static boolean deferRetry(boolean cached, Long failedAt, long now) {
        return !cached && failedAt != null && now - failedAt < 60_000;
    }

    void load(final String url, final ImageView iv, final int requested) {
        load(url, iv, requested, false);
    }

    private void load(final String url, final ImageView iv, final int requested, final boolean lookedAgain) {
        long now = android.os.SystemClock.uptimeMillis();
        boolean small = lowMemory || now < pressureUntil;
        int maxPx = small && requested > 0 ? Math.min(requested, 240) : requested;
        final String key = url + "@" + maxPx + (small ? "s" : "");
        Object previous = iv.getTag();
        if (previous instanceof String && !key.equals(previous)) {
            Map<ImageView, Boolean> old = loading.get(previous);
            if (old != null) old.remove(iv);
        }
        iv.setTag(key);
        Bitmap hit = cache.get(key);
        Long failedAt = url == null ? null : failed.get(url);
        if (url == null || url.isEmpty() || deferRetry(hit != null, failedAt, now)) {
            iv.setImageDrawable(null);
            if (failedAt != null) missing.put(iv, new Object[]{url, requested});
            return;
        }
        if (hit != null) {
            missing.remove(iv);
            iv.setImageBitmap(hit);
            return;
        }
        iv.setImageDrawable(null);
        if (closed) return; // the screen is closing
        if (!atOnce && now - openedAt < OPENING_MS && !(iv.getWidth() > 0 && iv.isShown() && iv.getGlobalVisibleRect(seen))) {
            if (iv.getWidth() == 0 && !lookedAgain) {
                // Not laid out yet: look again once the screen is (whether it's on screen isn't known before).
                final android.view.ViewTreeObserver.OnGlobalLayoutListener[] once = {null};
                once[0] = () -> {
                    iv.getViewTreeObserver().removeOnGlobalLayoutListener(once[0]);
                    main.post(() -> {
                        if (!closed && key.equals(iv.getTag())) load(url, iv, requested, true);
                    });
                };
                iv.getViewTreeObserver().addOnGlobalLayoutListener(once[0]);
                return;
            }
            // Spread background downloads across frames instead of submitting the entire
            // list on the first frame after opening. Newly visible cards can still load first.
            long due = Math.max(openedAt + OPENING_MS, nextBackgroundLoad);
            nextBackgroundLoad = Math.min(openedAt + OPENING_MS + 2000, due + 24);
            main.postDelayed(() -> {
                if (!closed && key.equals(iv.getTag()) && iv.isAttachedToWindow()) load(url, iv, requested, true);
            }, due - now);
            return;
        }
        if (now < movingUntil && !atOnce) {
            main.postDelayed(() -> {
                if (!closed && key.equals(iv.getTag()) && iv.isAttachedToWindow()) load(url, iv, requested, true);
            }, movingUntil - now);
            return;
        }
        Map<ImageView, Boolean> existing = loading.get(key);
        if (existing != null) {
            existing.put(iv, true);
            return;
        }
        boolean prepare = !small && iv.isShown() && iv.getGlobalVisibleRect(seen);
        Map<ImageView, Boolean> waiting = Collections.synchronizedMap(new WeakHashMap<>());
        waiting.put(iv, true);
        loading.put(key, waiting);
        try {
            pool.execute(() -> {
                if (closed) return;
                if (waiting.isEmpty()) {
                    // A new card may have joined between the worker check and this callback.
                    main.post(() -> {
                        if (closed) return;
                        loading.remove(key);
                        for (ImageView v : waiting.keySet()) {
                            if (key.equals(v.getTag())) load(url, v, requested, true);
                        }
                    });
                    return;
                }
                Bitmap bmp = null;
                try {
                    byte[] data = LeftAt.local(url) ? LeftAt.read(url) : Http.getImage(url, 3 * 1024 * 1024);
                    bmp = decode(data, maxPx, small);
                    // Queue the texture upload before the UI thread needs the first frame.
                    if (prepare && bmp != null && !closed) bmp.prepareToDraw();
                } catch (OutOfMemoryError exhausted) {
                    trim(true);
                } catch (Exception ignored) {
                }
                final Bitmap result = bmp;
                if (result == null) failed.put(url, android.os.SystemClock.uptimeMillis());
                else cache.put(key, result);
                main.post(() -> {
                    loading.remove(key);
                    if (closed) return;
                    if (result == null) {
                        for (ImageView v : waiting.keySet()) if (key.equals(v.getTag())) missing.put(v, new Object[]{url, requested});
                        Integer before = failures.get(url);
                        int now1 = before == null ? 1 : before + 1;
                        failures.put(url, now1);
                        long again = retryIn(now1);
                        if (again >= 0) main.postDelayed(() -> {
                            if (closed) return;
                            failed.remove(url); // this one try isn't put off for the minute
                            for (ImageView v : waiting.keySet()) if (key.equals(v.getTag()) && v.isAttachedToWindow()) load(url, v, requested, true);
                        }, again);
                        return;
                    }
                    failures.remove(url);
                    for (ImageView v : waiting.keySet()) if (key.equals(v.getTag())) {
                        missing.remove(v); // it came after all: not asked for again
                        long wait = movingUntil - android.os.SystemClock.uptimeMillis();
                        if (wait <= 0 || atOnce) v.setImageBitmap(result);
                        else main.postDelayed(() -> {
                            if (!closed && key.equals(v.getTag())) v.setImageBitmap(result);
                        }, wait);
                    }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            loading.remove(key);
        }
    }

    void shutdown() {
        closed = true;
        loading.clear();
        missing.clear();
        main.removeCallbacksAndMessages(null);
    }

    static Bitmap decode(byte[] data, int maxPx, boolean small) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int sample = 1;
        if (maxPx > 0) {
            while (o.outWidth / (sample * 2) >= maxPx && o.outHeight / (sample * 2) >= maxPx / 2) sample *= 2;
        }
        // A very wide or tall source must still fit the per-picture allocation budget.
        while ((long) (o.outWidth / sample) * (o.outHeight / sample) > (small ? 160_000 : 1_000_000)) sample *= 2;
        boolean opaque = "image/jpeg".equals(o.outMimeType); // no see-through parts: half the memory
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        if (opaque) {
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            o.inDither = true;
        }
        return BitmapFactory.decodeByteArray(data, 0, data.length, o);
    }
}

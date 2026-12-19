package app.rewind;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Real website favicons for the 7 streaming services, discovered from each site's HTML icon links
 * (falling back to {@link SiteLinks#favicon(Service)}), decoded once, cached in memory and on disk
 * (7 days), and rendered with a clean colored monogram fallback while loading.
 */
final class ServiceIcons {
    private static final long DISK_TTL_MS = 7L * 24 * 3_600_000L;
    private static final int MAX_BYTES = 256 * 1024;
    // Stop at the next opening bracket too, so malformed tags never rescan the rest of the page.
    private static final Pattern LINK_TAG = Pattern.compile("<link\\b[^<>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern REL_ATTR = Pattern.compile("\\brel\\s*=\\s*(?:\"([^\"]+)\"|'([^']+)'|([^\\s>]+))", Pattern.CASE_INSENSITIVE);
    private static final Pattern HREF_ATTR = Pattern.compile("\\bhref\\s*=\\s*(?:\"([^\"]+)\"|'([^']+)'|([^\\s>]+))", Pattern.CASE_INSENSITIVE);
    private static final Pattern SIZES_ATTR = Pattern.compile("\\bsizes\\s*=\\s*(?:\"(\\d+)|'(\\d+)|(\\d+))", Pattern.CASE_INSENSITIVE);

    private static final Map<Service, Bitmap> MEMORY = new EnumMap<>(Service.class);
    private static final Map<Service, byte[]> PNG_BYTES = new EnumMap<>(Service.class);
    private static final Loads LOADS = new Loads(); // under MEMORY's lock, like the rest
    private static final java.util.WeakHashMap<TextView, String> FILTER_STATE = new java.util.WeakHashMap<>();
    private static final java.util.WeakHashMap<TextView, Runnable> FILTER_WAITERS = new java.util.WeakHashMap<>();
    private static final ExecutorService IO = Executors.newFixedThreadPool(2);

    private ServiceIcons() {
    }

    /**
     * Which icons are being fetched, which failed lately, and the badges waiting for one. A badge keeps waiting when
     * the fetch fails, or when it's made too soon after one that did: the next fetch that works fills it in.
     */
    static final class Loads {
        final Asks<Service> asks = new Asks<>();
        private final Map<Service, List<WeakReference<Runnable>>> waiters = new EnumMap<>(Service.class);

        /** Whether to fetch it now; {@code onReady} (or null) is told when it's there. */
        boolean start(Service s, Runnable onReady, long now) {
            if (onReady != null) {
                List<WeakReference<Runnable>> list = waiters.get(s);
                if (list == null) waiters.put(s, list = new ArrayList<>());
                list.removeIf(ref -> ref.get() == null); // badges gone since
                list.add(new WeakReference<>(onReady));
            }
            return asks.ask(s, now);
        }

        /** Those waiting for it, who are then told (none: empty). */
        List<WeakReference<Runnable>> ready(Service s) {
            List<WeakReference<Runnable>> list = waiters.remove(s);
            return list == null ? new ArrayList<>() : list;
        }
    }

    /** Picks the sharpest PNG icon URL from a site's HTML {@code <link>} tags, or null if none. */
    static String discoverIconUrl(String html, String baseUrl) {
        if (html == null || html.isEmpty() || baseUrl == null || baseUrl.isEmpty()) return null;
        String best = null;
        int bestScore = -1;
        Matcher m = LINK_TAG.matcher(html);
        while (m.find()) {
            String tag = m.group();
            String rel = attr(REL_ATTR, tag);
            if (rel == null || !rel.toLowerCase(Locale.ROOT).contains("icon")) continue;
            String href = attr(HREF_ATTR, tag);
            if (href == null || href.isEmpty() || href.startsWith("data:")) continue;
            String resolved;
            try {
                resolved = new URL(new URL(baseUrl), href).toString();
            } catch (Exception e) {
                continue;
            }
            String lower = resolved.toLowerCase(Locale.ROOT);
            int score = 0;
            if (lower.contains(".png") || tag.toLowerCase(Locale.ROOT).contains("image/png")) score += 100;
            else if (lower.contains(".webp")) score += 80;
            else if (lower.contains(".svg")) continue; // BitmapFactory doesn't decode SVG
            String sz = attr(SIZES_ATTR, tag);
            if (sz != null) {
                try {
                    int px = Integer.parseInt(sz);
                    if (px >= 32 && px <= 192) score += px;
                    else if (px > 192) score += 90;
                    else if (px > 0) score += 10;
                } catch (NumberFormatException ignored) {
                }
            }
            if (rel.toLowerCase(Locale.ROOT).contains("apple-touch")) score += 20;
            if (score > bestScore) {
                bestScore = score;
                best = resolved;
            }
        }
        return best;
    }

    private static String attr(Pattern p, String tag) {
        Matcher m = p.matcher(tag);
        if (!m.find()) return null;
        for (int i = 1; i <= m.groupCount(); i++) {
            String g = m.group(i);
            if (g != null) return g;
        }
        return null;
    }

    /** Homepage URL to discover high-res PNG favicons when the site's static URL is a low-res .ico. */
    static String discoveryPage(Service s) {
        switch (s) {
            case YOUTUBE: return "https://www.youtube.com/?app=desktop&persist_app=0";
            case TWITCH: return "https://www.twitch.tv/";
            case KICK: return KickProvider.SITE + "/";
            default: return null;
        }
    }

    /** Fast memory-only lookup safe on the main thread (never touches disk). */
    static Bitmap cached(Service s) {
        if (s == null) return null;
        synchronized (MEMORY) {
            return MEMORY.get(s);
        }
    }

    /** Loads a cached PNG from disk into memory (call only on background threads). Returns true if stale. */
    private static Bitmap readDisk(Service s, boolean[] staleOut) {
        File f = cacheFile(s);
        if (f == null || !f.isFile() || f.length() <= 0) return null;
        Bitmap b = BitmapFactory.decodeFile(f.getPath());
        if (b == null) return null;
        synchronized (MEMORY) {
            MEMORY.put(s, b);
        }
        if (staleOut != null && staleOut.length > 0) {
            staleOut[0] = System.currentTimeMillis() - f.lastModified() > DISK_TTL_MS;
        }
        return b;
    }

    /** Cached PNG bytes for the companion web server, or null if not yet cached. */
    static byte[] pngBytes(Service s) {
        if (s == null) return null;
        synchronized (MEMORY) {
            byte[] b = PNG_BYTES.get(s);
            if (b != null) return b;
        }
        Bitmap bmp = cached(s);
        if (bmp == null) {
            boolean[] stale = {false};
            bmp = readDisk(s, stale);
            if (stale[0]) loadAsync(s, null);
        }
        if (bmp == null) {
            loadAsync(s, null);
            return null;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
        byte[] bytes = out.toByteArray();
        synchronized (MEMORY) {
            PNG_BYTES.put(s, bytes);
        }
        return bytes;
    }

    /** Preloads favicons for visible services off the main thread (disk-cached for 7 days). */
    static void preloadShown() {
        for (Service s : Service.values()) {
            if (Provider.shown(s) && cached(s) == null) loadAsync(s, null);
        }
    }

    private static File cacheFile(Service s) {
        if (Provider.app == null) return null;
        File dir = new File(Provider.app.getCacheDir(), "favicons");
        return new File(dir, s.name().toLowerCase(Locale.ROOT) + ".png");
    }

    private static void loadAsync(Service s, Runnable onReady) {
        boolean start;
        synchronized (MEMORY) {
            if (onReady != null && MEMORY.containsKey(s)) {
                App.MAIN.post(onReady);
                return;
            }
            start = LOADS.start(s, onReady, android.os.SystemClock.uptimeMillis());
        }
        if (!start) return;
        IO.execute(() -> {
            Bitmap decoded = null;
            boolean hadInMemory = cached(s) != null;
            try {
                boolean[] stale = {false};
                if (!hadInMemory) {
                    Bitmap disk = readDisk(s, stale);
                    if (disk != null) {
                        decoded = disk;
                        if (!stale[0]) return; // fresh disk hit: skip network completely
                        // Show disk icon immediately, then refresh stale file silently.
                        notifyWaiters(s);
                    }
                }
                Bitmap fetched = fetchBitmap(s);
                if (fetched != null) {
                    decoded = fetched;
                    File f = cacheFile(s);
                    if (f != null) {
                        File dir = f.getParentFile();
                        if (dir != null && !dir.exists()) dir.mkdirs();
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        fetched.compress(Bitmap.CompressFormat.PNG, 100, out);
                        byte[] png = out.toByteArray();
                        try (FileOutputStream fos = new FileOutputStream(f)) {
                            fos.write(png);
                        }
                        synchronized (MEMORY) {
                            PNG_BYTES.put(s, png);
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                synchronized (MEMORY) {
                    if (decoded != null) MEMORY.put(s, decoded);
                    LOADS.asks.done(s, decoded != null, android.os.SystemClock.uptimeMillis());
                }
                if (decoded != null) notifyWaiters(s);
            }
        });
    }

    private static void notifyWaiters(Service s) {
        List<WeakReference<Runnable>> notify;
        synchronized (MEMORY) {
            notify = LOADS.ready(s);
        }
        if (notify.isEmpty()) return;
        App.MAIN.post(() -> {
            for (WeakReference<Runnable> ref : notify) {
                Runnable r = ref.get();
                if (r != null) r.run();
            }
        });
    }

    private static Bitmap fetchBitmap(Service s) throws IOException {
        String page = discoveryPage(s);
        if (page != null) {
            try {
                Map<String, String> headers = s == Service.YOUTUBE ? youtubeHeaders() : null;
                String html = Http.getString(page, headers);
                String discovered = discoverIconUrl(html, page);
                if (discovered != null) {
                    Bitmap b = decodeUrl(discovered);
                    if (b != null) return b;
                }
            } catch (Exception ignored) {
            }
        }
        String direct = SiteLinks.favicon(s);
        return direct.isEmpty() ? null : decodeUrl(direct);
    }

    private static Map<String, String> youtubeHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("Cookie", "SOCS=CAI");
        return h;
    }

    private static Bitmap decodeUrl(String url) {
        try {
            byte[] data = Http.getImage(url, MAX_BYTES);
            if (data == null || data.length == 0) return null;
            Bitmap bmp = ImageLoader.decode(data, 128, true);
            if (bmp != null && bmp.getWidth() > 0 && bmp.getHeight() > 0) return bmp;
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Crisp full-color favicon drawable sized {@code sizeDp} square, or null while downloading. */
    static Drawable drawable(Context c, Service s, int sizeDp) {
        Bitmap b = cached(s);
        if (b == null) {
            loadAsync(s, null);
            return null;
        }
        BitmapDrawable d = new BitmapDrawable(c.getResources(), b);
        int px = Ui.dp(c, sizeDp);
        d.setBounds(0, 0, px, px);
        return d;
    }

    /**
     * Compact square badge showing the service's website favicon (with a crisp colored monogram fallback
     * until loaded). {@code onThumbnail} adds a subtle dark rounded backing so icons stand out on any image.
     */
    static FrameLayout badge(Context c, Service s, int sizeDp, boolean onThumbnail) {
        FrameLayout box = new FrameLayout(c);
        int px = Ui.dp(c, sizeDp);
        int pad = onThumbnail ? Ui.dp(c, 3) : 0;
        int inner = Math.max(1, px - 2 * pad);
        box.setLayoutParams(new ViewGroup.LayoutParams(px, px));
        box.setContentDescription(s.label);
        if (onThumbnail) {
            box.setBackground(Ui.rounded(0xCC101315, Ui.dp(c, 5)));
            box.setPadding(pad, pad, pad, pad);
        }
        Bitmap bmp = cached(s);
        if (bmp != null) {
            box.addView(faviconImage(c, bmp, inner));
            return box;
        }
        TextView fallback = Ui.rawText(c, s.iconGlyph(), Math.max(9, sizeDp * 0.5f), s.textColor, true);
        fallback.setGravity(Gravity.CENTER);
        fallback.setBackground(Ui.rounded(s.color, Ui.dp(c, 4)));
        box.addView(fallback, new FrameLayout.LayoutParams(inner, inner, Gravity.CENTER));
        final WeakReference<FrameLayout> boxRef = new WeakReference<>(box);
        final Runnable[] hold = new Runnable[1];
        hold[0] = () -> {
            FrameLayout target = boxRef.get();
            Bitmap ready = cached(s);
            if (target == null || ready == null) return;
            target.removeAllViews();
            target.addView(faviconImage(target.getContext(), ready, inner));
        };
        box.setTag(hold[0]); // keep waiter strongly referenced for as long as this view lives
        loadAsync(s, hold[0]);
        return box;
    }

    private static ImageView faviconImage(Context c, Bitmap bmp, int innerPx) {
        ImageView iv = new ImageView(c);
        iv.setImageBitmap(bmp);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setLayoutParams(new FrameLayout.LayoutParams(innerPx, innerPx, Gravity.CENTER));
        return iv;
    }

    /**
     * Sets a collapsible service filter pill's leading icon: the chosen service's website favicon
     * (full color) when filtered, or {@link Icons#TV} tinted with the pill's text color for All services.
     * Tracks state per pill to avoid redundant drawable allocation or redraws.
     */
    static void applyFilterIcon(TextView pill, Service selected, int sizeDp) {
        Bitmap bmp = selected == null ? null : cached(selected);
        String key = (selected == null ? "tv" : bmp != null ? "fav:" + selected.name() : "wait:" + selected.name()) + ":" + sizeDp;
        String prev = FILTER_STATE.get(pill);
        if (key.equals(prev)) {
            if (bmp != null) {
                if (pill.getCompoundDrawableTintList() != null) pill.setCompoundDrawableTintList(null);
            } else if (pill.getCompoundDrawableTintList() != pill.getTextColors()) {
                pill.setCompoundDrawableTintList(pill.getTextColors());
            }
            return;
        }
        FILTER_STATE.put(pill, key);
        if (bmp != null) {
            FILTER_WAITERS.remove(pill);
            BitmapDrawable d = new BitmapDrawable(pill.getResources(), bmp);
            int px = Ui.dp(pill.getContext(), sizeDp);
            d.setBounds(0, 0, px, px);
            pill.setCompoundDrawablesRelative(d, null, null, null);
            pill.setCompoundDrawableTintList(null);
            return;
        }
        Drawable[] existing = pill.getCompoundDrawablesRelative();
        if (existing[0] == null || (prev != null && prev.startsWith("fav:"))) {
            pill.setCompoundDrawablesRelative(Icons.drawable(pill.getContext(), Icons.TV, sizeDp), null, null, null);
        }
        if (pill.getCompoundDrawableTintList() != pill.getTextColors()) {
            pill.setCompoundDrawableTintList(pill.getTextColors());
        }
        if (selected != null) {
            final WeakReference<TextView> ref = new WeakReference<>(pill);
            final String expected = key;
            Runnable waiter = () -> {
                TextView p = ref.get();
                if (p == null) return;
                if (expected.equals(FILTER_STATE.get(p))) applyFilterIcon(p, selected, sizeDp);
            };
            FILTER_WAITERS.put(pill, waiter);
            loadAsync(selected, waiter);
        } else {
            FILTER_WAITERS.remove(pill);
        }
    }
}

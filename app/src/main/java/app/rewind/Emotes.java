package app.rewind;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.text.style.StyleSpan;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chat emotes as pictures, for live chat and chat replay alike.
 * - Twitch: the channel's and the global emotes from Twitch's API (plus the emotes Twitch marks in each
 *   message, which covers subscriber emotes from other channels).
 * - Kick: the emotes Kick writes into each message as {@code [emote:id:name]}.
 * - 7TV: the channel's and the global 7TV emotes, on both.
 * - BetterTTV and FrankerFaceZ: the channel's and the global ones, on Twitch.
 * Animated emotes move (Android 9 and up; a still first frame before that).
 * Lists are cached per channel for half an hour; pictures in a small shared cache. Network calls block: a chat line
 * never makes one. It is drawn with the lists and pictures already here ({@link #wordsNow}, {@link Load#LOCAL}), and
 * what's missing loads in the background ({@link #warm}, {@link #fill}). {@link #spannable} runs on the main thread.
 */
final class Emotes {
    private Emotes() {
    }

    /** A piece of a message: plain text, or an emote picture (its name kept as the text). */
    static final class Part {
        final String text;
        final String url;
        /** The line's support ("💰 $5"), not something said: see {@link Support}. */
        final boolean support;

        Part(String text, String url) {
            this(text, url, false);
        }

        Part(String text, String url, boolean support) {
            this.text = text;
            this.url = url;
            this.support = support;
        }

        boolean emote() {
            return url != null;
        }
    }

    /** A loaded picture: a still one, or a moving one (shared by every line that shows it). */
    static final class Pic {
        final Bitmap still;
        final Drawable moving;
        final int w, h;

        Pic(Bitmap still) {
            this.still = still;
            this.moving = null;
            w = still.getWidth();
            h = still.getHeight();
        }

        Pic(Drawable moving) {
            this.still = null;
            this.moving = moving;
            w = Math.max(1, moving.getIntrinsicWidth());
            h = Math.max(1, moving.getIntrinsicHeight());
        }
    }

    /** A message ready to show: its pieces, with the pictures loaded. */
    static final class Rendered {
        final List<Part> parts;
        final Map<String, Pic> pictures;
        final boolean emoteOnly;
        /** Shown before the name; may be null. */
        List<Part> badges;
        /** Shown above the line; may be null. */
        ChatReply reply;
        /** What the streamer may be called in this chat ({@link ChatReply#names}): mentions of them stand out. */
        java.util.Set<String> streamer = java.util.Collections.emptySet();
        /** Some of its pictures weren't loaded when it was drawn ({@link #spannable} marks their places for {@link #fill}). */
        boolean pending;
        /** A /me ("waves hello"): the name, then what they did in italics, as Twitch shows it. */
        boolean action;

        Rendered(List<Part> parts, Map<String, Pic> pictures, boolean emoteOnly) {
            this.parts = parts;
            this.pictures = pictures;
            this.emoteOnly = emoteOnly;
        }
    }

    private static final long LIST_TTL_MS = 30 * 60_000L;
    private static final long FAIL_TTL_MS = 5 * 60_000L;
    private static final Map<String, Map<String, String>> lists = new ConcurrentHashMap<>();
    private static final Map<String, Long> listAt = new ConcurrentHashMap<>();
    private static final Map<String, String> kickUserIds = new ConcurrentHashMap<>();
    private static final Recent<Boolean> badPictures = new Recent<>(500, FAIL_TTL_MS);
    /** Loading ahead leaves a site alone after this many of its pictures in a row couldn't be had: it's down, or the network is. */
    private static final int AHEAD_FAILURES = 8;
    /** Global emote lists change rarely: refreshed once a day (kept on disk between runs). */
    private static final long GLOBAL_TTL_MS = 24 * 3600_000L;
    /** Pictures are drawn at chat-line height, so they're kept no taller than this. */
    private static final int MAX_PICTURE_PX = 72;
    /** Pictures on disk (an emote's picture never changes): oldest go past this. */
    private static final long DISK_MAX = 48L << 20, DISK_KEEP = 32L << 20;
    /** Some animated emotes are big files (Kick's run to a few MB). */
    private static final int MAX_DOWNLOAD = 4 << 20;
    /** Loading ahead skips the biggest, so starting a stream stays light. */
    private static final int AHEAD_MAX = 1 << 20;
    /** Moving pictures kept ready (each holds its own decoder; the rest reopen from disk). */
    private static final LruCache<String, Drawable> moving = new LruCache<>(80);
    private static final LruCache<String, Bitmap> pictures = new LruCache<String, Bitmap>(
            (int) Math.min(8L << 20, Runtime.getRuntime().maxMemory() / 16)) { // the rest reload quickly from disk
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private static final Pattern KICK_EMOTE = Pattern.compile("\\[emote:(\\d+):([^\\]]*)\\]");

    // ---------------- emote lists ----------------

    /**
     * Word → picture for a channel's chat: global emotes, then the channel's own (which win).
     * {@code id}: Twitch's numeric user id, or Kick's channel slug. Never null; empty when nothing loaded.
     */
    // ---------------- Vaughn ----------------

    private static final String VAUGHN_PICS = "https://cdn.vaughnsoft.net/img/emoticons/";
    private static volatile Map<String, String> vaughn;
    private static final Pattern STICKER = Pattern.compile("https://s3-[a-z0-9-]+\\.vaughnsoft\\.net/klipy/[\\w/.-]+\\.(?:webp|gif|png)(?:#\\S*)?");

    /** Vaughn's emote codes ("(clap)", ":)", "KoRn" …) → picture file, from the list that comes with the app. */
    private static Map<String, String> vaughnEmotes() {
        Map<String, String> m = vaughn;
        if (m != null) return m;
        return vaughn = fromApp("vaughn_emotes.tsv");
    }

    /** A list that comes with the app: an emote's code, a tab, and what it stands for. */
    private static Map<String, String> fromApp(String file) {
        Map<String, String> m = new HashMap<>();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                Provider.app.getAssets().open(file), java.nio.charset.StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                int tab = line.indexOf('\t');
                if (tab > 0) m.put(line.substring(0, tab), line.substring(tab + 1));
            }
        } catch (Exception ignored) {
        }
        return m;
    }

    private static final String ODYSEE_PICS = "https://static.odycdn.com/";
    private static volatile Map<String, String> odysee;

    /** An Odysee chat line split into text, with its emoji codes as emoji (":black_heart:"), and its own emotes and stickers (":alien:"). */
    static List<Part> odyseeParts(String text) {
        if (text.indexOf(':') < 0) return codeParts(text, java.util.Collections.emptyMap()); // most lines need no list
        Map<String, String> m = odysee;
        if (m == null) {
            m = fromApp("odysee_emotes.tsv");
            m.replaceAll((code, is) -> is.endsWith(".png") ? ODYSEE_PICS + is : is);
            odysee = m;
        }
        return codeParts(text, m);
    }

    private static final java.util.regex.Pattern CODE = java.util.regex.Pattern.compile(":([\\w+-]+)(?=:)");

    private static Map<String, String> rumbleEmotes(String chatId, boolean wait) {
        return list("rumble:" + chatId, () -> RumbleProvider.chatEmotes(chatId), false, wait);
    }

    /** A Rumble chat line split into text and emotes (":r+usa:"), with the chat's emote list as far as it's loaded (never waits). */
    static List<Part> rumbleParts(String text, String chatId) {
        return codeParts(text, rumbleEmotes(chatId, false));
    }

    /** Text with ":codes:" in it, each one in {@code m} as its picture, or as the emoji it stands for. */
    static List<Part> codeParts(String text, Map<String, String> m) {
        List<Part> out = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        java.util.regex.Matcher c = CODE.matcher(text);
        int from = 0, at = 0;
        while (at < text.length() && c.find(at)) {
            String is = m.get(c.group(1));
            if (is == null) {
                at = c.end(); // its last colon may begin the next code
                continue;
            }
            plain.append(text, from, c.start());
            if (is.startsWith("http")) {
                if (plain.length() > 0) out.add(new Part(plain.toString(), null));
                plain.setLength(0);
                out.add(new Part(text.substring(c.start(), c.end() + 1), is));
            } else plain.append(is);
            from = at = c.end() + 1;
        }
        plain.append(text, from, text.length());
        if (plain.length() > 0) out.add(new Part(plain.toString(), null));
        return out;
    }

    /** A Vaughn chat line split into text and emotes: "(code)" anywhere, other codes as whole words. */
    static List<Part> vaughnParts(String text) {
        Map<String, String> m = vaughnEmotes();
        List<Part> out = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        int n = text.length();
        for (int i = 0; i < n; ) {
            char ch = text.charAt(i);
            String code = null;
            if (ch == '(') {
                int close = text.indexOf(')', i + 1);
                if (close > i && close - i <= 40 && m.containsKey(text.substring(i, close + 1))) code = text.substring(i, close + 1);
            }
            if (code == null && !Character.isWhitespace(ch) && (i == 0 || Character.isWhitespace(text.charAt(i - 1)))) {
                int end = i;
                while (end < n && !Character.isWhitespace(text.charAt(end))) end++;
                String word = text.substring(i, end);
                if (m.containsKey(word)) code = word;
                else if (STICKER.matcher(word).matches()) {
                    // A GIF sticker is posted as its link: shown as the picture.
                    if (plain.length() > 0) {
                        out.add(new Part(plain.toString(), null));
                        plain.setLength(0);
                    }
                    int hash = word.indexOf('#');
                    out.add(new Part("GIF", hash > 0 ? word.substring(0, hash) : word));
                    i = end;
                    continue;
                }
            }
            if (code == null) {
                plain.append(ch);
                i++;
                continue;
            }
            if (plain.length() > 0) {
                out.add(new Part(plain.toString(), null));
                plain.setLength(0);
            }
            out.add(new Part(code, VAUGHN_PICS + m.get(code)));
            i += code.length();
        }
        if (plain.length() > 0) out.add(new Part(plain.toString(), null));
        return out;
    }

    /** Whether a service's chat has lists to load (emote words, badges; Rumble's chat emotes). */
    private static boolean listed(Service service, String id) {
        return id != null && !id.isEmpty() && (service == Service.TWITCH || service == Service.KICK || service == Service.RUMBLE);
    }

    /** A channel's emote words put together, and when. */
    private static final class Words {
        final Map<String, String> map;
        final long at;
        /** Every list answered (else it's put together again sooner). */
        final boolean complete;

        Words(Map<String, String> map, boolean complete) {
            this.map = map;
            this.complete = complete;
            at = System.currentTimeMillis();
        }
    }

    /** The last few channels' words, ready for their chat lines. */
    private static final int MAX_WORDS = 8;
    private static final Map<String, Words> merged = new ConcurrentHashMap<>();
    /** Channels whose lists are loading now: who waits for the first load ({@link #awaitLists}) waits on these. */
    private static final Map<String, java.util.concurrent.CountDownLatch> warming = new ConcurrentHashMap<>();

    /**
     * Word → picture for a channel's chat: global emotes, then the channel's own (which win). Loads what isn't here
     * (blocks: never for a chat line, which uses {@link #wordsNow}).
     * {@code id}: Twitch's numeric user id, or Kick's channel slug. Never null; empty when nothing loaded.
     */
    static Map<String, String> words(Service service, String id) {
        if (!listed(service, id) || service == Service.RUMBLE) return Collections.emptyMap();
        return build(service, id).map;
    }

    /**
     * The same for a chat line, which never waits: the words as far as they're loaded (none at first), while what's
     * missing or old loads in the background for the lines after.
     */
    static Map<String, String> wordsNow(Service service, String id) {
        if (!listed(service, id) || service == Service.RUMBLE) return Collections.emptyMap();
        Words w = merged.get(service + ":" + id);
        if (w == null || stale(w.at, w.complete, System.currentTimeMillis())) warm(service, id);
        return w == null ? Collections.emptyMap() : w.map;
    }

    /** Words put together this long ago are put together again: 5 minutes when a list didn't answer, else half an hour. */
    static boolean stale(long at, boolean complete, long now) {
        return now - at >= (complete ? LIST_TTL_MS : FAIL_TTL_MS);
    }

    private static Words build(Service service, String id) {
        List<String> keys = new ArrayList<>();
        List<java.util.concurrent.Callable<Map<String, String>>> loads = new ArrayList<>(); // in this order: later ones win
        keys.add("7tv:global:moving");
        loads.add(() -> cachedDaily("7tv:global:moving", Emotes::sevenTvGlobal));
        if (service == Service.TWITCH) {
            keys.addAll(java.util.Arrays.asList("bttv:global", "ffz:global", "twitch:global:moving", "ffz:" + id, "bttv:" + id, "7tv:twitch:" + id, "twitch:" + id));
            loads.add(() -> cachedDaily("bttv:global", Emotes::bttvGlobal));
            loads.add(() -> cachedDaily("ffz:global", Emotes::ffzGlobal));
            loads.add(() -> cachedDaily("twitch:global:moving", () -> twitchList("chat/emotes/global")));
            loads.add(() -> cached("ffz:" + id, () -> ffzRoom(id)));
            loads.add(() -> cached("bttv:" + id, () -> bttvUser(id)));
            loads.add(() -> cached("7tv:twitch:" + id, () -> sevenTvUser("twitch", id)));
            loads.add(() -> cached("twitch:" + id, () -> twitchList("chat/emotes?broadcaster_id=" + Http.enc(id))));
        } else {
            keys.add("7tv:kick:" + id);
            loads.add(() -> cached("7tv:kick:" + id, () -> {
                String user = kickUserId(id);
                if (user.isEmpty()) throw new java.io.IOException("Kick didn't say who the channel is"); // asked again soon
                return sevenTvUser("kick", user);
            }));
        }
        Map<String, String> out = new HashMap<>();
        boolean complete = true;
        try {
            for (Map<String, String> m : Workers.atOnce(4, loads)) { // together: a channel's lists come from four sites
                if (m == null) complete = false;
                else out.putAll(m);
            }
        } catch (java.io.InterruptedIOException stopped) {
            Thread.currentThread().interrupt();
            complete = false;
        }
        for (String k : keys) complete &= !failedLists.contains(k);
        Words w = new Words(Collections.unmodifiableMap(out), complete);
        merged.put(service + ":" + id, w);
        if (merged.size() > MAX_WORDS) { // the longest-unused channel's go
            String oldest = null;
            long oldestAt = Long.MAX_VALUE;
            for (Map.Entry<String, Words> e : merged.entrySet()) if (e.getValue().at < oldestAt) {
                oldestAt = e.getValue().at;
                oldest = e.getKey();
            }
            if (oldest != null) merged.remove(oldest);
        }
        return w;
    }

    /**
     * Loads everything a channel's chat lines look up (emote words, badges, cheers; Rumble's chat emotes) in the
     * background, once at a time per channel. Returns at once.
     */
    static void warm(Service service, String id) {
        if (!listed(service, id)) return;
        String key = service + ":" + id;
        java.util.concurrent.CountDownLatch mine = new java.util.concurrent.CountDownLatch(1);
        if (warming.putIfAbsent(key, mine) != null) return;
        try {
            listPool.execute(() -> {
                try {
                    loadLists(service, id);
                } finally {
                    warming.remove(key, mine);
                    mine.countDown();
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            warming.remove(key, mine);
            mine.countDown();
        }
    }

    private static void loadLists(Service service, String id) {
        if (service == Service.RUMBLE) {
            rumbleEmotes(id, true);
            merged.put(service + ":" + id, new Words(Collections.emptyMap(), !failedLists.contains("rumble:" + id)));
            return;
        }
        build(service, id);
        if (service == Service.TWITCH) {
            twitchBadge("", id, true); // the channel's badges and Twitch's own
            cheermotes(id, true);
        } else kickSubBadges(id, true);
    }

    /**
     * For a chat's first lines: waits, {@code maxMs} at most, while the channel's lists load for the first time, so
     * the lines shown on joining have their emotes and badges. True when they're here. Once they have loaded (or
     * failed) it never waits again.
     */
    static boolean awaitLists(Service service, String id, long maxMs) {
        if (!listed(service, id)) return true;
        String key = service + ":" + id;
        if (merged.containsKey(key)) return true;
        warm(service, id);
        java.util.concurrent.CountDownLatch l = warming.get(key);
        if (l == null) return merged.containsKey(key);
        try {
            return l.await(maxMs, java.util.concurrent.TimeUnit.MILLISECONDS) && merged.containsKey(key);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    interface Loader {
        Map<String, String> load() throws Exception;
    }

    /** Lists that didn't answer the last time they were asked for. */
    private static final java.util.Set<String> failedLists = ConcurrentHashMap.newKeySet();
    /** One request per list at a time: whoever else wants it waits for that answer. */
    private static final Workers.PerKey loadingLists = new Workers.PerKey();
    /** Lists being loaded in the background for chat lines ({@link #list}). */
    private static final java.util.Set<String> refreshing = ConcurrentHashMap.newKeySet();

    /** The list in memory while it's still good, else null. A global one is good for a day, empty or not (a failed load is stamped to be asked again in minutes). */
    private static Map<String, String> fresh(String key, boolean daily, long now) {
        Long at = listAt.get(key);
        Map<String, String> have = lists.get(key);
        if (have == null || at == null) return null;
        return now - at < (daily ? GLOBAL_TTL_MS : have.isEmpty() ? FAIL_TTL_MS : LIST_TTL_MS) ? have : null;
    }

    /**
     * A list for a chat line or for a loader. {@code wait}: loads it when it isn't here (blocks). Else never waits: what's
     * in memory (old, or nothing yet) while it loads in the background for the lines after.
     */
    private static Map<String, String> list(String key, Loader loader, boolean daily, boolean wait) {
        if (wait) return daily ? cachedDaily(key, loader) : cached(key, loader);
        Map<String, String> have = fresh(key, daily, System.currentTimeMillis());
        if (have != null) return have;
        if (refreshing.add(key)) {
            try {
                listPool.execute(() -> {
                    try {
                        list(key, loader, daily, true);
                    } finally {
                        refreshing.remove(key);
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                refreshing.remove(key);
            }
        }
        have = lists.get(key);
        return have != null ? have : Collections.emptyMap();
    }

    static Map<String, String> cached(String key, Loader loader) {
        Map<String, String> good = fresh(key, false, System.currentTimeMillis());
        if (good != null) return good;
        try {
            return loadingLists.run(key, () -> {
                long now = System.currentTimeMillis();
                Map<String, String> have = fresh(key, false, now); // loaded by someone else while this waited
                if (have != null) return have;
                have = lists.get(key);
                Map<String, String> got;
                try {
                    got = loader.load();
                } catch (Exception e) {
                    got = null;
                }
                if (got == null) {
                    failedLists.add(key);
                    got = have != null ? have : Collections.emptyMap();
                } else failedLists.remove(key);
                lists.put(key, got);
                listAt.put(key, now);
                forgetOldChannels();
                return got;
            });
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    /** Channel lists kept in memory; the longest-unused go first (each can hold a thousand emotes). */
    private static final int MAX_CHANNEL_LISTS = 40;

    private static void forgetOldChannels() {
        if (lists.size() <= MAX_CHANNEL_LISTS + 8) return; // + the few global lists, which load through cachedDaily
        String oldest = null;
        long oldestAt = Long.MAX_VALUE;
        for (Map.Entry<String, Long> e : listAt.entrySet()) {
            if (e.getKey().contains("global")) continue;
            if (e.getValue() < oldestAt) {
                oldestAt = e.getValue();
                oldest = e.getKey();
            }
        }
        if (oldest != null) {
            lists.remove(oldest);
            listAt.remove(oldest);
            failedLists.remove(oldest);
        }
    }

    /** A global list: from memory, else from disk while under a day old, else fetched (and saved). */
    static Map<String, String> cachedDaily(String key, Loader loader) {
        Map<String, String> good = fresh(key, true, System.currentTimeMillis());
        if (good != null) return good;
        try {
            return loadingLists.run(key, () -> {
                long now = System.currentTimeMillis();
                Map<String, String> have = fresh(key, true, now);
                if (have != null) return have;
                have = lists.get(key);
                File f = diskFile("lists", key.replace(':', '_') + ".json");
                Map<String, String> disk = f == null ? null : readList(f);
                if (disk != null && !disk.isEmpty() && now - f.lastModified() < GLOBAL_TTL_MS) {
                    lists.put(key, disk);
                    listAt.put(key, f.lastModified());
                    failedLists.remove(key);
                    return disk;
                }
                Map<String, String> got;
                try {
                    got = loader.load();
                } catch (Exception e) {
                    got = null;
                }
                if (got != null && !got.isEmpty()) {
                    if (f != null) writeList(f, got);
                    failedLists.remove(key);
                } else {
                    failedLists.add(key);
                    got = disk != null && !disk.isEmpty() ? disk : have; // offline: the last good one
                    if (got == null) got = Collections.emptyMap();
                    now -= GLOBAL_TTL_MS - FAIL_TTL_MS; // try again in a few minutes
                }
                lists.put(key, got);
                listAt.put(key, now);
                return got;
            });
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    private static Map<String, String> readList(File f) {
        try {
            JSONObject o = new JSONObject(new String(CacheLimit.read(f, 8 << 20), StandardCharsets.UTF_8));
            Map<String, String> out = new HashMap<>();
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                out.put(k, o.optString(k));
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeList(File f, Map<String, String> m) {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(new JSONObject(m).toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    // ---------------- loading every picture up front ----------------

    private static final Map<String, Long> preloadedAt = new ConcurrentHashMap<>();
    /** Channels whose pictures are loading ahead now, each with what cancels it. */
    private static final Map<String, Workers.Batch> preloading = new ConcurrentHashMap<>();
    private static final Holders holders = new Holders();
    private static volatile boolean diskPruned;
    /** Pictures loading ahead, a channel's lists, and pictures a line on screen is waiting for: each on threads of its own. */
    private static final java.util.concurrent.ExecutorService preloadPool = background(3, "emote-preload"),
            listPool = background(2, "emote-lists"), picturePool = background(3, "emote-pictures");

    /** A few background threads that go away when idle. */
    private static java.util.concurrent.ExecutorService background(int n, String name) {
        java.util.concurrent.ThreadPoolExecutor p = new java.util.concurrent.ThreadPoolExecutor(n, n, 30, java.util.concurrent.TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<>(), r -> {
            Thread t = new Thread(() -> {
                try {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); // video comes first
                } catch (RuntimeException ignored) { // no Android here (a unit test)
                }
                r.run();
            }, name);
            t.setDaemon(true);
            return t;
        });
        p.allowCoreThreadTimeOut(true);
        return p;
    }

    /**
     * Which channel's pictures each open chat uses, so loading ahead for a channel stops once no chat uses it
     * (the stream was closed, or moved to another channel).
     */
    static final class Holders {
        private final Map<Object, String> held = new java.util.IdentityHashMap<>();

        /** {@code owner} uses {@code key} from now on. Returns the key it used before when nobody uses that one any more, else null. */
        synchronized String hold(Object owner, String key) {
            String old = held.put(owner, key);
            return old == null || old.equals(key) || held.containsValue(old) ? null : old;
        }

        /** {@code owner} is gone. Returns its key when nobody else uses it, else null. */
        synchronized String drop(Object owner) {
            String old = held.remove(owner);
            return old == null || held.containsValue(old) ? null : old;
        }
    }

    /** A chat is closed: loading ahead for its channel stops unless another open chat uses the same one. */
    static void release(Object owner) {
        stopPreload(holders.drop(owner));
    }

    private static void stopPreload(String key) {
        Workers.Batch b = key == null ? null : preloading.remove(key);
        if (b != null) b.shutdownNow();
    }

    /** When loading ahead is due again: half an hour after it finished, a few minutes after a list didn't answer. */
    static long preloadStamp(long now, boolean listsAnswered) {
        return listsAnswered ? now : now - (LIST_TTL_MS - FAIL_TTL_MS);
    }

    /**
     * Loads every emote picture the channel's chat can use (its own, the global ones, 7TV's), in the background,
     * so chat never waits on a picture. {@code id}: Twitch's numeric user id, Kick's channel slug, or a Rumble chat's number.
     * {@code owner}: the chat that wants them ({@link #release} when it closes), or null.
     */
    static void preload(Service service, String id, Object owner) {
        if (!listed(service, id)) return;
        String key = service + ":" + id;
        if (owner != null) stopPreload(holders.hold(owner, key));
        if (!merged.containsKey(key)) warm(service, id); // the lists first, on their own threads: lines look them up
        Long at = preloadedAt.get(key);
        if (at != null && System.currentTimeMillis() - at < LIST_TTL_MS) return;
        Workers.Batch batch = Workers.batch(preloadPool);
        if (preloading.putIfAbsent(key, batch) != null) return; // already loading
        try {
            batch.submit(() -> {
                loadAhead(service, id, key, batch);
                return null;
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            preloading.remove(key, batch);
        }
    }

    /** One channel's pictures, a few at a time, until done or cancelled ({@link #stopPreload}); stamped only when it finished. */
    /** "https://cdn.example/a/b" → "cdn.example". */
    static String site(String url) {
        String[] p = url.split("/", 4);
        return p.length > 2 ? p[2] : url;
    }

    private static void loadAhead(Service service, String id, String key, Workers.Batch batch) {
        if (!diskPruned) {
            diskPruned = true;
            pruneDisk();
        }
        java.util.LinkedHashSet<String> urls = new java.util.LinkedHashSet<>();
        boolean answered = true;
        if (service == Service.RUMBLE) {
            urls.addAll(rumbleEmotes(id, true).values());
            answered = !failedLists.contains("rumble:" + id);
        } else {
            if (service == Service.KICK) {
                urls.addAll(cached("kicklist:" + id, () -> kickList(id)).values());
                answered = !failedLists.contains("kicklist:" + id);
            }
            Words w = build(service, id);
            urls.addAll(w.map.values());
            answered &= w.complete;
        }
        java.util.concurrent.ConcurrentLinkedQueue<String> todo = new java.util.concurrent.ConcurrentLinkedQueue<>();
        for (String u : urls) if (ahead.wanted(u) && pictures.get(u) == null && moving.get(u) == null) todo.add(u);
        final boolean listsAnswered = answered;
        Map<String, Integer> failed = new ConcurrentHashMap<>(); // in a row, by site
        java.util.concurrent.atomic.AtomicBoolean skipped = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicInteger running = new java.util.concurrent.atomic.AtomicInteger(1); // this thread
        java.util.concurrent.atomic.AtomicLong saved = new java.util.concurrent.atomic.AtomicLong();
        java.util.concurrent.Callable<Void> puller = () -> {
            try {
                for (String u; preloading.get(key) == batch && !Thread.currentThread().isInterrupted() && saved.get() < AHEAD_BUDGET
                        && (u = todo.poll()) != null; ) {
                    String site = site(u);
                    if (failed.getOrDefault(site, 0) >= AHEAD_FAILURES) {
                        skipped.set(true);
                        continue;
                    }
                    long n = save(u);
                    if (n >= 0) ahead.done(u);
                    if (n > 0) failed.remove(site);
                    else if (n < 0) failed.merge(site, 1, Integer::sum);
                    saved.addAndGet(Math.max(0, n));
                }
            } finally {
                if (running.decrementAndGet() == 0 && preloading.remove(key, batch)) // not cancelled: done
                    preloadedAt.put(key, preloadStamp(System.currentTimeMillis(), listsAnswered && !skipped.get()));
            }
            return null;
        };
        for (int i = 1; i < Math.min(3, todo.size()); i++) {
            running.incrementAndGet();
            try {
                batch.submit(puller);
            } catch (java.util.concurrent.RejectedExecutionException e) {
                running.decrementAndGet();
                break;
            }
        }
        try {
            puller.call();
        } catch (Exception ignored) {
        }
    }

    /** Kick's own emote list for a channel: its emotes, Kick's global ones and its emoji. */
    private static Map<String, String> kickList(String slug) throws Exception {
        JSONArray groups = (JSONArray) Http.getJson(KickProvider.SITE + "/emotes/" + Http.enc(slug));
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.optJSONObject(i);
            JSONArray list = g == null ? null : g.optJSONArray("emotes");
            if (list == null) continue;
            for (int k = 0; k < list.length(); k++) {
                JSONObject e = list.optJSONObject(k);
                if (e == null) continue;
                String eid = J.str(e, "id");
                if (!eid.isEmpty()) out.put(J.str(e, "name") + ":" + eid, kickPicture(eid));
            }
        }
        return out;
    }

    // ---------------- disk ----------------

    private static File diskFile(String dir, String name) {
        Context c = Provider.app;
        if (c == null) return null;
        File d = new File(c.getCacheDir(), "emotes/" + dir);
        if (!d.isDirectory() && !d.mkdirs()) return null;
        return new File(d, name);
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private static String pictureName(String url) {
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-1").digest(url.getBytes(StandardCharsets.UTF_8));
            char[] hex = new char[h.length * 2];
            for (int i = 0; i < h.length; i++) {
                hex[i * 2] = HEX[(h[i] >> 4) & 15];
                hex[i * 2 + 1] = HEX[h[i] & 15];
            }
            return new String(hex);
        } catch (Exception e) {
            return Integer.toHexString(url.hashCode());
        }
    }

    /** Where pictures are saved ("pictures" held still first frames only: removed). */
    private static final String PICS = "pics";

    /** Keeps the saved pictures to a few MB: the oldest go first. */
    private static void pruneDisk() {
        File old = diskFile("pictures", "x");
        File[] stale = old == null ? null : old.getParentFile().listFiles();
        if (stale != null) {
            for (File f : stale) //noinspection ResultOfMethodCallIgnored
                f.delete();
            //noinspection ResultOfMethodCallIgnored
            old.getParentFile().delete();
        }
        File probe = diskFile(PICS, "x");
        if (probe != null) pruneDir(probe.getParentFile(), DISK_MAX, DISK_KEEP);
    }

    /** Trimmed again after this many pictures are saved: a long chat brings a new profile picture with each chatter. */
    static final int PRUNE_EVERY = 300;
    private static final java.util.concurrent.atomic.AtomicInteger savedSincePrune = new java.util.concurrent.atomic.AtomicInteger();

    /** A picture was saved: trims the saved pictures in the background now and then. */
    private static void saved() {
        if (savedSincePrune.incrementAndGet() % PRUNE_EVERY != 0) return;
        try {
            preloadPool.execute(Emotes::pruneDisk);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    /** Above {@code max} bytes, deletes the oldest files until {@code keep} remain. */
    static void pruneDir(File dir, long max, long keep) {
        File[] files = dir == null ? null : dir.listFiles();
        if (files != null) prune(files, max, keep);
    }

    static void prune(File[] files, long max, long keep) {
        long total = 0;
        for (File f : files) total += f.length();
        if (total <= max) return;
        for (File f : CacheLimit.oldestFirst(files)) { // pictures are saved meanwhile: see oldestFirst
            if (total <= keep) break;
            total -= f.length();
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** Twitch's API (needs Twitch set up; nothing otherwise). */
    /** Twitch's cheers anyone can use, for when Twitch can't be asked (not signed in). */
    static final String[] GLOBAL_CHEERS = {"cheer", "doodlecheer", "biblethump", "cheerwhal", "corgo", "scoops", "uni", "showlove", "party",
            "seemsgood", "pride", "kappa", "frankerz", "heyguys", "dansgame", "elegiggle", "trihard", "kreygasm", "4head", "swiftrage",
            "notlikethis", "failfish", "vohiyo", "pjsalt", "mrdestructoid", "bday", "ripcheer", "shamrock", "holidaycheer", "charity", "anon"};

    /**
     * The names of the cheers a Twitch channel's chat can use (lower case), global and its own: a past stream's chat writes
     * them as plain words ("Cheer100"), without the Bits they sent.
     */
    static java.util.Set<String> cheerNames(String channelId) {
        return cheerNames(channelId, true);
    }

    /** {@code wait} false (for a chat line): the channel's own as far as they're loaded, never waiting. */
    static java.util.Set<String> cheerNames(String channelId, boolean wait) {
        java.util.Set<String> out = new java.util.HashSet<>(java.util.Arrays.asList(GLOBAL_CHEERS));
        if (channelId == null || !NUMBER.matcher(channelId).matches()) return out;
        out.addAll(cheermotes(channelId, wait).keySet());
        return out;
    }

    private static final Pattern NUMBER = Pattern.compile("\\d+"), CHEER_NAME = Pattern.compile("[a-z0-9]{1,40}");

    /** Twitch's Bits gem (the plain "Cheer" at 1 Bit) as the channel's chat shows it: its picture's address, or null. */
    static String cheerGem(String channelId) {
        if (channelId == null || !NUMBER.matcher(channelId).matches()) return null;
        String url = cheermotes(channelId, true).get("cheer");
        return url == null || url.isEmpty() ? null : url;
    }

    /** The channel's cheers (lower-case name → the picture of its 1-Bit tier, or empty), one call for names and pictures. */
    private static Map<String, String> cheermotes(String channelId, boolean wait) {
        return list("cheers:" + channelId, () -> {
            Provider p = Provider.of(Service.TWITCH);
            Map<String, String> got = new HashMap<>();
            if (!(p instanceof TwitchProvider) || !p.ready()) return got;
            JSONArray a = ((TwitchProvider) p).api("bits/cheermotes?broadcaster_id=" + Http.enc(channelId)).optJSONArray("data");
            for (int i = 0; a != null && i < a.length(); i++) {
                String name = J.str(a.optJSONObject(i), "prefix").toLowerCase(java.util.Locale.ROOT);
                if (CHEER_NAME.matcher(name).matches()) got.put(name, J.first(firstTier(a.optJSONObject(i)), ""));
            }
            return got;
        }, false, wait);
    }

    /**
     * A cheer's picture at its lowest tier (1 Bit), still (the moving one shrinks and drops each loop, so it never sits
     * centred on the text) and on a dark background: Twitch's answer, or null.
     */
    static String firstTier(JSONObject cheer) {
        JSONArray tiers = cheer == null ? null : cheer.optJSONArray("tiers");
        JSONObject low = null;
        for (int i = 0; tiers != null && i < tiers.length(); i++) {
            JSONObject t = tiers.optJSONObject(i);
            if (t != null && (low == null || t.optLong("min_bits") < low.optLong("min_bits"))) low = t;
        }
        JSONObject images = low == null ? null : low.optJSONObject("images"), dark = images == null ? null : images.optJSONObject("dark");
        return largest(dark == null ? null : dark.optJSONObject("static"));
    }

    /** The largest https picture of a cheer's sizes ("4" down to "1"), or null. */
    private static String largest(JSONObject sizes) {
        for (String scale : new String[]{"4", "3", "2", "1"}) {
            String url = sizes == null ? "" : J.str(sizes, scale);
            if (url.startsWith("https://")) return url;
        }
        return null;
    }

    private static Map<String, String> twitchList(String path) throws Exception {
        Provider p = Provider.of(Service.TWITCH);
        if (!(p instanceof TwitchProvider) || !p.ready()) return Collections.emptyMap();
        JSONArray a = ((TwitchProvider) p).api(path).optJSONArray("data");
        Map<String, String> out = new HashMap<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e == null) continue;
            String name = J.str(e, "name"), id = J.str(e, "id");
            if (name.isEmpty() || id.isEmpty()) continue;
            out.put(name, twitchPicture(id));
        }
        return out;
    }

    static String twitchPicture(String emoteId) {
        return "https://static-cdn.jtvnw.net/emoticons/v2/" + emoteId + "/default/dark/1.0"; // moving when it's animated
    }

    static String kickPicture(String emoteId) {
        return "https://files.kick.com/emotes/" + emoteId + "/fullsize";
    }

    private static Map<String, String> sevenTvGlobal() throws Exception {
        return sevenTvEmotes(Http.getJsonObject("https://7tv.io/v3/emote-sets/global").optJSONArray("emotes"));
    }

    private static Map<String, String> sevenTvUser(String platform, String userId) throws Exception {
        try {
            JSONObject set = Http.getJsonObject("https://7tv.io/v3/users/" + platform + "/" + Http.enc(userId)).optJSONObject("emote_set");
            return sevenTvEmotes(set == null ? null : set.optJSONArray("emotes"));
        } catch (Http.HttpError e) {
            if (e.code == 404) return new HashMap<>(); // the channel doesn't use 7TV
            throw e;
        }
    }

    private static Map<String, String> sevenTvEmotes(JSONArray a) {
        Map<String, String> out = new HashMap<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e == null) continue;
            String name = J.str(e, "name");
            JSONObject data = e.optJSONObject("data");
            JSONObject host = data == null ? null : data.optJSONObject("host");
            String base = host == null ? "" : J.str(host, "url");
            if (name.isEmpty() || base.isEmpty()) continue;
            String file = Build.VERSION.SDK_INT >= 28 ? "1x.webp" : "1x_static.webp"; // older Android: a still picture
            out.put(name, (base.startsWith("//") ? "https:" + base : base) + "/" + file);
        }
        return out;
    }

    private static Map<String, String> bttvGlobal() throws Exception {
        return bttvEmotes(new JSONArray(new String(Http.getSmall("https://api.betterttv.net/3/cached/emotes/global", 1 << 20, 10_000),
                StandardCharsets.UTF_8)), new HashMap<>());
    }

    private static Map<String, String> bttvUser(String twitchId) throws Exception {
        try {
            JSONObject o = Http.getJsonObject("https://api.betterttv.net/3/cached/users/twitch/" + Http.enc(twitchId));
            Map<String, String> out = bttvEmotes(o.optJSONArray("sharedEmotes"), new HashMap<>());
            return bttvEmotes(o.optJSONArray("channelEmotes"), out);
        } catch (Http.HttpError e) {
            if (e.code == 404) return new HashMap<>(); // the channel doesn't use BetterTTV
            throw e;
        }
    }

    private static Map<String, String> bttvEmotes(JSONArray a, Map<String, String> out) {
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e == null) continue;
            String code = J.str(e, "code"), id = J.str(e, "id");
            if (!code.isEmpty() && !id.isEmpty()) out.put(code, "https://cdn.betterttv.net/emote/" + id + "/1x");
        }
        return out;
    }

    private static Map<String, String> ffzGlobal() throws Exception {
        JSONObject o = Http.getJsonObject("https://api.frankerfacez.com/v1/set/global");
        JSONArray use = o.optJSONArray("default_sets");
        JSONObject sets = o.optJSONObject("sets");
        Map<String, String> out = new HashMap<>();
        if (use == null || sets == null) return out;
        for (int i = 0; i < use.length(); i++) ffzSet(sets.optJSONObject(use.optString(i)), out);
        return out;
    }

    private static Map<String, String> ffzRoom(String twitchId) throws Exception {
        try {
            JSONObject sets = Http.getJsonObject("https://api.frankerfacez.com/v1/room/id/" + Http.enc(twitchId)).optJSONObject("sets");
            Map<String, String> out = new HashMap<>();
            if (sets != null) for (java.util.Iterator<String> it = sets.keys(); it.hasNext(); ) ffzSet(sets.optJSONObject(it.next()), out);
            return out;
        } catch (Http.HttpError e) {
            if (e.code == 404) return new HashMap<>(); // the channel doesn't use FrankerFaceZ
            throw e;
        }
    }

    private static void ffzSet(JSONObject set, Map<String, String> out) {
        JSONArray a = set == null ? null : set.optJSONArray("emoticons");
        if (a == null) return;
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e == null) continue;
            String name = J.str(e, "name");
            JSONObject anim = Build.VERSION.SDK_INT >= 28 ? e.optJSONObject("animated") : null;
            JSONObject urls = anim != null ? anim : e.optJSONObject("urls");
            String url = urls == null ? "" : J.str(urls, "1");
            if (name.isEmpty() || url.isEmpty()) continue;
            out.put(name, url.startsWith("//") ? "https:" + url : url);
        }
    }

    /** 7TV knows Kick channels by Kick's user number, which Kick's channel page gives. */
    private static String kickUserId(String slug) {
        String have = kickUserIds.get(slug);
        if (have != null) return have;
        String id = "";
        try {
            JSONObject o = Http.getJsonObject(KickProvider.SITE + "/api/v2/channels/" + Http.enc(slug));
            long n = o.optLong("user_id");
            if (n > 0) id = String.valueOf(n);
        } catch (Exception ignored) {
        }
        if (!id.isEmpty()) kickUserIds.put(slug, id);
        return id;
    }

    // ---------------- messages ----------------

    /** Kick's message text: {@code [emote:id:name]} becomes the emote's picture. */
    static List<Part> kickParts(String raw) {
        List<Part> out = new ArrayList<>();
        Matcher m = KICK_EMOTE.matcher(raw == null ? "" : raw);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) out.add(new Part(raw.substring(last, m.start()), null));
            out.add(new Part(m.group(2), kickPicture(m.group(1))));
            last = m.end();
        }
        if (raw != null && last < raw.length()) out.add(new Part(raw.substring(last), null));
        return out;
    }

    /** Twitch IRC: the {@code emotes} tag ("25:0-4,12-16/1902:6-10") marks emotes by character position. */
    static List<Part> twitchParts(String text, String emotesTag) {
        List<Part> out = new ArrayList<>();
        if (emotesTag == null || emotesTag.isEmpty()) {
            out.add(new Part(text, null));
            return out;
        }
        // Positions count Unicode code points, not Java chars.
        int[] cps = text.codePoints().toArray();
        String[] at = new String[cps.length];
        int[] end = new int[cps.length];
        for (String group : emotesTag.split("/")) {
            int colon = group.indexOf(':');
            if (colon <= 0) continue;
            String id = group.substring(0, colon);
            for (String range : group.substring(colon + 1).split(",")) {
                int dash = range.indexOf('-');
                if (dash < 0) continue;
                try {
                    int s = Integer.parseInt(range.substring(0, dash)), e = Integer.parseInt(range.substring(dash + 1));
                    if (s >= 0 && e >= s && e < cps.length) {
                        at[s] = id;
                        end[s] = e;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        StringBuilder plain = new StringBuilder();
        for (int i = 0; i < cps.length; i++) {
            if (at[i] != null) {
                if (plain.length() > 0) {
                    out.add(new Part(plain.toString(), null));
                    plain.setLength(0);
                }
                out.add(new Part(new String(cps, i, end[i] - i + 1), twitchPicture(at[i])));
                i = end[i];
            } else plain.appendCodePoint(cps[i]);
        }
        if (plain.length() > 0) out.add(new Part(plain.toString(), null));
        return out;
    }

    /** Splits the plain text into words and turns the ones in {@code words} into emote pictures. */
    static List<Part> withWords(List<Part> parts, Map<String, String> words) {
        if (words == null || words.isEmpty()) return parts;
        List<Part> out = new ArrayList<>();
        for (Part p : parts) {
            if (p.emote() || p.support) { // its words aren't the sender's: none of them is an emote
                out.add(p);
                continue;
            }
            String t = p.text;
            StringBuilder plain = new StringBuilder();
            int i = 0;
            while (i < t.length()) {
                int j = i;
                while (j < t.length() && !Character.isWhitespace(t.charAt(j))) j++;
                if (j > i) {
                    String w = t.substring(i, j);
                    String url = words.get(w);
                    if (url != null) {
                        if (plain.length() > 0) {
                            out.add(new Part(plain.toString(), null));
                            plain.setLength(0);
                        }
                        out.add(new Part(w, url));
                    } else plain.append(w);
                }
                int k = j;
                while (k < t.length() && Character.isWhitespace(t.charAt(k))) k++;
                plain.append(t, j, k);
                i = k;
            }
            if (plain.length() > 0) out.add(new Part(plain.toString(), null));
        }
        return out;
    }

    /** Nothing but emotes, emoji and spaces (for "hide emote-only messages"). */
    static boolean emoteOnly(List<Part> parts) {
        boolean any = false;
        StringBuilder rest = new StringBuilder();
        for (Part p : parts) {
            if (p.emote()) any = true;
            else rest.append(p.text);
        }
        String r = rest.toString().trim();
        if (r.isEmpty()) return any;
        return ChatSource.onlyEmoji(r);
    }

    /** How far a line's pictures are looked for: only those in memory, those saved on this device too, or downloaded as well (waits). */
    enum Load {MEMORY, LOCAL, ALL}

    /** Loads the message's pictures (blocking). A picture that won't load shows as its name. */
    static Rendered render(List<Part> parts) {
        return render(parts, true);
    }

    /** {@code fetch} false: only pictures already loaded (when chat is running behind). */
    static Rendered render(List<Part> parts, boolean fetch) {
        return render(parts, fetch, null);
    }

    static Rendered render(List<Part> parts, boolean fetch, List<Part> badges) {
        return render(parts, fetch ? Load.ALL : Load.MEMORY, badges, true, null);
    }

    /**
     * {@code avatars}: whether profile pictures show. A line's pictures that aren't found this far are left for
     * {@link #fill}, which brings them into the line once it's on screen.
     */
    static Rendered render(List<Part> parts, Load how, List<Part> badges, boolean avatars, ChatReply reply) {
        Map<String, Pic> got = new HashMap<>();
        load(parts, how, false, avatars, got);
        if (badges != null) load(badges, how, true, avatars, got);
        if (reply != null) load(reply.said, how, false, avatars, got);
        Rendered r = new Rendered(parts, got, emoteOnly(parts));
        r.badges = badges;
        r.reply = reply;
        return r;
    }

    /** The same line with its pictures looked for again, as far as {@code how} says (it was read looking less far). */
    static Rendered again(Rendered r, Load how, boolean avatars) {
        Rendered out = render(r.parts, how, r.badges, avatars, r.reply);
        out.action = r.action;
        return out;
    }

    /**
     * How far one picture is looked for. A profile picture is never downloaded while its line waits (there's a new
     * one with every chatter: it comes into the line afterwards), and while they're hidden it isn't even read from disk.
     */
    static Load loadFor(boolean avatar, Load asked, boolean avatarsShown) {
        if (!avatar) return asked;
        if (!avatarsShown) return Load.MEMORY;
        return asked == Load.MEMORY ? Load.MEMORY : Load.LOCAL;
    }

    private static void load(List<Part> parts, Load asked, boolean badges, boolean avatars, Map<String, Pic> got) {
        for (Part p : parts) {
            if (!p.emote() || got.containsKey(p.url)) continue;
            Load how = loadFor(badges && Badges.AVATAR.equals(p.text), asked, avatars);
            Pic b = how == Load.ALL ? picture(p.url) : how == Load.LOCAL ? local(p.url) : inMemory(p.url);
            if (b == null) continue;
            got.put(p.url, b);
            if (p.support || (badges && !Badges.AVATAR.equals(p.text))) copyAhead(p.url, b);
        }
    }

    /** Twitch's picture for a badge ("subscriber/12"): the channel's own, else Twitch's; null when there's none. */
    static String twitchBadge(String badge, String channelId) {
        return twitchBadge(badge, channelId, true);
    }

    /** {@code wait} false (for a chat line): from the lists as far as they're loaded, never waiting. */
    static String twitchBadge(String badge, String channelId, boolean wait) {
        String own = channelId == null || channelId.isEmpty() ? null
                : list("badges:twitch:" + channelId, () -> twitchBadgeList("chat/badges?broadcaster_id=" + Http.enc(channelId)), false, wait).get(badge);
        return own != null ? own : list("badges:twitch", () -> twitchBadgeList("chat/badges/global"), true, wait).get(badge);
    }

    private static Map<String, String> twitchBadgeList(String path) throws Exception {
        JSONArray sets = ((TwitchProvider) Provider.of(Service.TWITCH)).api(path).optJSONArray("data");
        Map<String, String> out = new HashMap<>();
        for (int i = 0; sets != null && i < sets.length(); i++) {
            JSONObject set = sets.optJSONObject(i);
            JSONArray versions = set == null ? null : set.optJSONArray("versions");
            for (int k = 0; versions != null && k < versions.length(); k++) {
                JSONObject v = versions.optJSONObject(k);
                String url = v == null ? "" : J.first(J.str(v, "image_url_4x"), J.str(v, "image_url_2x"));
                if (url.startsWith("https://")) out.put(J.str(set, "set_id") + "/" + J.str(v, "id"), url);
            }
        }
        return out;
    }

    /** A Kick channel's own subscriber badges: months → picture. */
    static Map<String, String> kickSubBadges(String slug, boolean wait) {
        if (slug == null || slug.isEmpty()) return Collections.emptyMap();
        return list("kickbadges:" + slug, () -> {
            JSONArray a = Http.getJsonObject(KickProvider.SITE + "/api/v2/channels/" + Http.enc(slug)).optJSONArray("subscriber_badges");
            Map<String, String> out = new HashMap<>();
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject b = a.optJSONObject(i), pic = b == null ? null : b.optJSONObject("badge_image");
                String src = pic == null ? "" : J.str(pic, "src");
                if (src.startsWith("https://") && b.optInt("months") > 0) out.put(String.valueOf(b.optInt("months")), src);
            }
            return out;
        }, false, wait);
    }

    /** An emote picture for elsewhere on screen (Chat stats): from memory, or null. */
    static Pic cached(String url) {
        return url == null || url.isEmpty() ? null : inMemory(url);
    }

    /** Loads an emote picture (memory, disk or download): off the main thread. Null when it can't. */
    static Pic fetch(String url) {
        try {
            return url == null || url.isEmpty() ? null : picture(url);
        } catch (Exception e) {
            return null;
        }
    }

    private static Pic inMemory(String url) {
        Bitmap b = pictures.get(url);
        if (b == null && Badges.isDrawn(url)) pictures.put(url, b = Badges.draw(url));
        if (b != null) return new Pic(b);
        Drawable d = moving.get(url);
        return d == null ? null : new Pic(d);
    }

    /** One download per picture at a time: a line's own and loading ahead share it, and the second finds the first one's file. */
    private static final Workers.PerKey downloading = new Workers.PerKey();

    /** From memory, else from this device's saved pictures; null when it's in neither (never the network). */
    private static Pic local(String url) {
        Pic have = inMemory(url);
        if (have != null) return have;
        String name = pictureName(url);
        File still = diskFile(PICS, name + ".png"), anim = diskFile(PICS, name + ".anim");
        if (still != null && still.isFile()) {
            Bitmap b = BitmapFactory.decodeFile(still.getPath());
            if (b != null) {
                pictures.put(url, b);
                return new Pic(b);
            }
        }
        if (anim != null && anim.isFile()) {
            Drawable d = Build.VERSION.SDK_INT >= 28 ? animate(ImageDecoder.createSource(anim)) : null;
            if (d != null) {
                moving.put(url, d);
                return new Pic(d);
            }
            //noinspection ResultOfMethodCallIgnored
            anim.delete(); // not readable after all: fetched again
        }
        return null;
    }

    /** From memory, else from disk, else downloaded (shrunk to chat size and saved). */
    private static Pic picture(String url) {
        Pic have = local(url);
        if (have != null) return have;
        try {
            return downloading.run(url, () -> {
                Pic saved = local(url); // downloaded by someone else while this waited
                return saved != null ? saved : download(url);
            });
        } catch (Exception e) {
            return null;
        }
    }

    private static Pic download(String url) {
        String name = pictureName(url);
        File still = diskFile(PICS, name + ".png"), anim = diskFile(PICS, name + ".anim");
        if (badPictures.get(url, System.currentTimeMillis()) != null) return null;
        byte[] bytes;
        try {
            bytes = Http.getSmall(url, MAX_DOWNLOAD, 8000);
        } catch (Exception e) {
            bytes = null;
        }
        if (bytes != null && Build.VERSION.SDK_INT >= 28 && moves(bytes)) {
            Drawable d;
            if (anim != null && writeFile(anim, bytes)) d = animate(ImageDecoder.createSource(anim)); // read from disk as it plays
            else d = animate(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)));
            if (d != null) {
                moving.put(url, d);
                return new Pic(d);
            }
            if (anim != null) //noinspection ResultOfMethodCallIgnored
                anim.delete();
        }
        Bitmap b = bytes == null ? null : shrink(bytes);
        if (b == null) {
            badPictures.put(url, true, System.currentTimeMillis());
            return null;
        }
        pictures.put(url, b);
        saveStill(still, b);
        return new Pic(b);
    }

    /**
     * For loading ahead: makes sure the picture is on disk, without opening moving ones. The bytes it took (0 when it
     * was there already, or is left for when a line uses it), or -1 when it couldn't be had (tried again next time).
     */
    private static long save(String url) {
        try {
            return downloading.run(url, () -> saveNow(url));
        } catch (Exception ignored) {
            return -1;
        }
    }

    private static long saveNow(String url) {
        String name = pictureName(url);
        File still = diskFile(PICS, name + ".png"), anim = diskFile(PICS, name + ".anim");
        if (still == null) return -1;
        if (still.isFile() || anim.isFile()) return 0;
        if (badPictures.get(url, System.currentTimeMillis()) != null) return -1;
        try {
            byte[] bytes = Http.getSmall(url, AHEAD_MAX, 8000);
            if (Build.VERSION.SDK_INT >= 28 && moves(bytes)) {
                return writeFile(anim, bytes) ? bytes.length : -1;
            }
            Bitmap b = shrink(bytes);
            if (b != null) { // on disk only: in memory it would push out pictures that lines show now
                saveStill(still, b);
                return still.length();
            }
        } catch (Http.TooLarge big) {
            return 0; // loaded when someone first uses it
        } catch (Http.HttpError gone) {
            badPictures.put(url, true, System.currentTimeMillis());
            return gone.code == 404 || gone.code == 410 ? 0 : -1; // the picture is gone, not its site
        } catch (Exception failed) {
            badPictures.put(url, true, System.currentTimeMillis());
            return -1; // asked for again next time
        }
        badPictures.put(url, true, System.currentTimeMillis());
        return 0; // not a picture: not asked for again ahead
    }

    /**
     * Loading ahead saves at most this much in one go, well under what the saved pictures are trimmed to: a channel with
     * more pictures than fit never pushes its own out of the disk cache while loading them ahead.
     */
    static final long AHEAD_BUDGET = DISK_KEEP / 2;

    /**
     * Pictures already loaded ahead in this run of the app: loading ahead again (every half hour) fetches only what's new
     * in the lists, never again what the disk cache's trimming took out since (that loads when a line first uses it).
     * Remembered by a bit for each address's hash: a fixed 64 KB, and a picture rarely mistaken for one loaded is only
     * loaded when it's used.
     */
    static final class Ahead {
        private final java.util.BitSet done;
        private final int mask;

        Ahead(int bits) {
            mask = Integer.highestOneBit(Math.max(2, bits)) - 1;
            done = new java.util.BitSet(mask + 1);
        }

        synchronized boolean wanted(String url) {
            return !done.get(url.hashCode() & mask);
        }

        synchronized void done(String url) {
            done.set(url.hashCode() & mask);
        }
    }

    private static final Ahead ahead = new Ahead(1 << 19);

    private static void saveStill(File f, Bitmap b) {
        if (f != null) writeFile(f, out -> {
            if (!b.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new java.io.IOException("Not a picture");
        });
    }

    private static final java.util.concurrent.atomic.AtomicLong partNumber = new java.util.concurrent.atomic.AtomicLong();

    /** Where a file is written before it takes its name: one of its own for each write, so two never write the same one. */
    static File partOf(File f) {
        return new File(f.getPath() + "." + partNumber.incrementAndGet() + ".part");
    }

    /** What is written into a file. */
    interface Content {
        void to(java.io.OutputStream out) throws java.io.IOException;
    }

    static boolean writeFile(File f, byte[] bytes) {
        return writeFile(f, out -> out.write(bytes));
    }

    /** The file is there whole or not at all: a line looks for its picture while another one is saving it. */
    static boolean writeFile(File f, Content content) {
        File tmp = partOf(f);
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            content.to(out);
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return false;
        }
        if (!tmp.renameTo(f)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return false;
        }
        saved();
        return true;
    }

    /**
     * A playing copy of a moving picture, its own (one drawable can't show at two sizes): Android's copy where it
     * makes one, else decoded again from its file on disk; null when there's neither.
     */
    static Drawable ownCopy(String url, Pic pic) {
        if (pic == null || pic.moving == null) return null;
        Drawable.ConstantState cs = pic.moving.getConstantState();
        if (cs != null) {
            Drawable d = cs.newDrawable();
            if (d instanceof android.graphics.drawable.Animatable) ((android.graphics.drawable.Animatable) d).start();
            return d;
        }
        if (Build.VERSION.SDK_INT < 28 || noCopy.contains(pic.moving)) return null; // older Android shows still pictures only
        File anim = diskFile(PICS, pictureName(url) + ".anim");
        if (anim != null && anim.isFile()) return animate(ImageDecoder.createSource(anim)); // animated pictures have no copy of their own
        noCopy.add(pic.moving);
        return null;
    }

    /**
     * Moving pictures whose file is gone (trimmed), so they can't be copied: the disk isn't asked again for every line.
     * Loaded anew (with its file), a picture is another one, and is tried again.
     */
    private static final java.util.Set<Drawable> noCopy = Collections.synchronizedSet(Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    /** A moving picture at chat size, playing; null when it doesn't move or won't open. */
    @android.annotation.TargetApi(28)
    private static Drawable animate(ImageDecoder.Source source) {
        try {
            Drawable d = ImageDecoder.decodeDrawable(source, (decoder, info, src) -> {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                if (h > MAX_PICTURE_PX) decoder.setTargetSize(Math.max(1, Math.round(w * MAX_PICTURE_PX / (float) h)), MAX_PICTURE_PX);
            });
            if (!(d instanceof AnimatedImageDrawable)) return null;
            ((AnimatedImageDrawable) d).start(); // drawn by the screen's own thread: no work for the app per frame
            return d;
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    /** An animated GIF or WebP (more than one frame), from its first bytes. */
    static boolean moves(byte[] b) {
        if (b == null || b.length < 32) return false;
        if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P')
            return b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == 'X' && (b[20] & 0x02) != 0;
        if (b[0] != 'G' || b[1] != 'I' || b[2] != 'F') return false;
        int i = 13;
        if ((b[10] & 0x80) != 0) i += 3 * (1 << ((b[10] & 7) + 1));
        int frames = 0;
        while (i < b.length) {
            int t = b[i] & 0xff;
            if (t == 0x21) { // extension: label, then blocks
                i += 2;
            } else if (t == 0x2C) { // a frame
                if (++frames > 1) return true;
                if (i + 9 >= b.length) return false;
                int packed = b[i + 9] & 0xff;
                i += 10;
                if ((packed & 0x80) != 0) i += 3 * (1 << ((packed & 7) + 1));
                i++; // LZW code size
            } else return false; // the end, or something unexpected
            while (i < b.length) { // data blocks up to an empty one
                int n = b[i] & 0xff;
                i += 1 + n;
                if (n == 0) break;
            }
        }
        return false;
    }

    /** Decodes no taller than chat needs (Kick's are 128 px; a line is about 50). */
    private static Bitmap shrink(byte[] bytes) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int sample = 1;
        while (o.outHeight / (sample * 2) >= MAX_PICTURE_PX) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap b = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        if (b == null || b.getHeight() <= MAX_PICTURE_PX) return b;
        int w = Math.max(1, Math.round(b.getWidth() * MAX_PICTURE_PX / (float) b.getHeight()));
        Bitmap s = Bitmap.createScaledBitmap(b, w, MAX_PICTURE_PX, true);
        if (s != b) b.recycle();
        return s;
    }

    /** A picture drawn round, {@code size} px across (profile pictures in chat, streams in the merged chat). */
    static Drawable round(Context c, Bitmap still, int size) {
        androidx.core.graphics.drawable.RoundedBitmapDrawable r = androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(c.getResources(), still);
        r.setCircular(true);
        r.setAntiAlias(true);
        r.setBounds(0, 0, size, size);
        return r;
    }

    // ---------------- pictures that come after their line ----------------

    /**
     * Marks where a picture belongs in a line shown without it (it wasn't on this device yet): {@link #fill} puts it
     * there when it has loaded. A profile picture or badge holds its place with {@code standIn} meanwhile.
     */
    static final class Pending {
        static final int EMOTE = 0, BADGE = 1, AVATAR = 2, SUPPORT = 3, QUOTE = 4;
        final String url;
        final int kind;
        final Object standIn;
        final java.util.function.BooleanSupplier on;
        /** Nothing more comes for it: its picture shows in the stand-in's place, or can't be drawn there (the mark itself stays: a line's text can't be changed where it is). */
        boolean done;

        Pending(String url, int kind, Object standIn, java.util.function.BooleanSupplier on) {
            this.url = url;
            this.kind = kind;
            this.standIn = standIn;
            this.on = on;
        }
    }

    /** Whether a missing picture is loaded for a line on screen: a profile picture only while they're shown. */
    static boolean wanted(int kind, boolean avatarsShown) {
        return kind != Pending.AVATAR || avatarsShown;
    }

    /**
     * Who waits for which picture: one download however many lines show it, and no more than {@code most} pictures
     * waited for at once (a line past that keeps its words; chat goes on). One thread's (the main thread's).
     */
    static final class Waiting<T> {
        private final Map<String, List<T>> by = new HashMap<>();
        private final int most;

        Waiting(int most) {
            this.most = most;
        }

        /** {@code who} waits for {@code url}. True when its download has to be started (the first to want it). */
        boolean add(String url, T who) {
            List<T> l = by.get(url);
            if (l != null) {
                if (!l.contains(who)) l.add(who);
                return false;
            }
            if (by.size() >= most) return false;
            l = new ArrayList<>(2);
            l.add(who);
            by.put(url, l);
            return true;
        }

        /** The picture came (or won't): everyone who waited for it, in the order they asked. */
        List<T> take(String url) {
            List<T> l = by.remove(url);
            return l == null ? Collections.emptyList() : l;
        }
    }

    private static final Waiting<java.lang.ref.WeakReference<android.widget.TextView>> waiting = new Waiting<>(256);

    /**
     * A line just shown (or shown again after a setting changed) without some of its pictures: they're loaded in the
     * background and put into the line where it is, without moving it. Main thread.
     */
    static void fill(android.widget.TextView line, boolean avatarsShown) {
        CharSequence text = line.getText();
        if (!(text instanceof Spanned)) return;
        Pending[] all = ((Spanned) text).getSpans(0, text.length(), Pending.class);
        if (all.length == 0) return;
        java.lang.ref.WeakReference<android.widget.TextView> ref = null;
        for (Pending p : all) {
            if (p.done || !wanted(p.kind, avatarsShown)) continue;
            if (ref == null) ref = new java.lang.ref.WeakReference<>(line);
            if (!waiting.add(p.url, ref)) continue;
            final String url = p.url;
            try {
                picturePool.execute(() -> {
                    Pic got = fetch(url);
                    if (p.kind == Pending.BADGE || p.kind == Pending.SUPPORT) copyAhead(url, got);
                    App.MAIN.post(() -> arrived(url, got));
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                waiting.take(url);
            }
        }
    }

    private static void arrived(String url, Pic pic) {
        for (java.lang.ref.WeakReference<android.widget.TextView> ref : waiting.take(url)) {
            android.widget.TextView line = ref.get();
            if (pic == null || line == null || line.getParent() == null) continue; // gone off the top meanwhile
            CharSequence text = line.getText();
            if (!(text instanceof Spanned)) continue;
            SpannableStringBuilder b = null;
            for (Pending p : ((Spanned) text).getSpans(0, text.length(), Pending.class)) {
                if (p.done || !p.url.equals(url)) continue;
                Object span = spanFor(line.getContext(), p, pic, line.getTextSize());
                // A profile picture is as big as the initial before it: drawn in its place, with no new layout of the column.
                if (span == null || (p.standIn instanceof Badges.Span && span instanceof Badges.Span && ((Badges.Span) p.standIn).take((Badges.Span) span))) {
                    p.done = true;
                    if (span != null) line.invalidate();
                    continue;
                }
                if (b == null) b = new SpannableStringBuilder(text);
                int start = b.getSpanStart(p), end = b.getSpanEnd(p);
                b.removeSpan(p);
                if (start < 0) continue;
                if (p.standIn != null) b.removeSpan(p.standIn);
                b.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (b == null) continue;
            line.setText(b); // the same line, in its place: only its picture changes
            if (line.getParent() instanceof ChatLines) ((ChatLines) line.getParent()).fit(line); // a picture can be wider than the name it had
        }
    }

    /** The span that shows a picture where {@code p} marked its place; null when it can't be drawn that way. */
    private static Object spanFor(Context c, Pending p, Pic pic, float textPx) {
        if (p.kind == Pending.EMOTE) return emoteSpan(c, pic, textPx);
        if (p.kind == Pending.QUOTE) return new QuotedEmote(emoteSpan(c, pic, textPx).getDrawable());
        if (p.kind == Pending.SUPPORT) return badgeSpan(c, new Part("", p.url), pic, false, textPx, 0, () -> true);
        boolean avatar = p.kind == Pending.AVATAR;
        return badgeSpan(c, new Part("", p.url), pic, avatar, textPx, badgeGap(textPx, avatar), p.on);
    }

    /**
     * An emote in a quote, smaller as the words are. A moving picture is shared by every line that shows it, so its size
     * isn't touched: it's scaled as it's drawn.
     */
    private static final class QuotedEmote extends ImageSpan {
        QuotedEmote(Drawable d) {
            super(d, ALIGN_BOTTOM);
        }

        @Override
        public int getSize(android.graphics.Paint paint, CharSequence text, int start, int end, android.graphics.Paint.FontMetricsInt fm) {
            android.graphics.Rect r = getDrawable().getBounds();
            if (fm != null) {
                fm.ascent = fm.top = -Math.round(r.height() * ChatReply.SIZE);
                fm.descent = fm.bottom = 0;
            }
            return Math.round(r.width() * ChatReply.SIZE);
        }

        @Override
        public void draw(android.graphics.Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, android.graphics.Paint paint) {
            canvas.save();
            canvas.translate(x, bottom - getDrawable().getBounds().height() * ChatReply.SIZE);
            canvas.scale(ChatReply.SIZE, ChatReply.SIZE);
            getDrawable().draw(canvas);
            canvas.restore();
        }
    }

    private static ImageSpan emoteSpan(Context c, Pic pic, float textPx) {
        int h = emoteHigh(textPx);
        Drawable d = pic.moving != null ? pic.moving : new BitmapDrawable(c.getResources(), pic.still);
        d.setBounds(0, 0, wide(h, pic.w, pic.h), h);
        return new ImageSpan(d, ImageSpan.ALIGN_BOTTOM);
    }

    /** How tall an emote is beside text of this size. */
    static int emoteHigh(float textPx) {
        return Math.round(textPx * 1.6f);
    }

    /** How tall a badge is beside text of this size, or a round picture (a profile picture, a stream's mark). */
    static int badgeHigh(float textPx, boolean round) {
        return Math.round(textPx * (round ? 1.3f : 1.1f));
    }

    /** The gap after it. */
    static int badgeGap(float textPx, boolean round) {
        return Math.round(textPx * (round ? 0.35f : 0.25f));
    }

    /** How wide a picture of {@code w} by {@code h} is when drawn {@code high} tall: its shape kept. */
    static int wide(int high, int w, int h) {
        return Math.max(1, Math.round(high * (w / (float) h)));
    }

    /**
     * The pictures in a line whose text is another size now, sized as a new line's are. Worked out from the text, not
     * from what they were: a moving emote is one picture for every line that shows it, and comes by here once for each.
     * A moving badge is left: its copy is shared at its size ({@link #badgeCopies}), and new lines get one at theirs.
     */
    static void sizePictures(android.widget.TextView line) {
        sizePictures(line.getText(), line.getTextSize());
        sizePictures(Support.takenOut(line), line.getTextSize());
    }

    private static void sizePictures(CharSequence text, float px) {
        if (!(text instanceof Spanned)) return;
        for (ImageSpan s : ((Spanned) text).getSpans(0, text.length(), ImageSpan.class)) {
            Drawable d = s.getDrawable();
            boolean badge = s instanceof Badges.Span, round = d instanceof androidx.core.graphics.drawable.RoundedBitmapDrawable;
            if (badge && (d instanceof android.graphics.drawable.Animatable || d.getIntrinsicHeight() <= 0)) continue; // (nothing in a badge's place yet)
            int high = badge ? badgeHigh(px, round) : emoteHigh(px);
            d.setBounds(0, 0, round ? high : wide(high, d.getIntrinsicWidth(), d.getIntrinsicHeight()), high);
            if (badge) ((Badges.Span) s).gapFor(px, round);
        }
    }

    /** A badge's span (a profile picture: round, its still picture; a moving badge: a copy of its own); null when it can't be drawn. */
    private static Badges.Span badgeSpan(Context c, Part p, Pic pic, boolean avatar, float textPx, int gap, java.util.function.BooleanSupplier on) {
        int size = badgeHigh(textPx, avatar);
        if (!avatar) badgeSize = size;
        Drawable d;
        if (avatar) { // a profile picture: round, its still picture
            if (pic.still == null) return null;
            d = round(c, pic.still, size);
        } else if (pic.moving == null) {
            d = badgeSized(new BitmapDrawable(c.getResources(), pic.still), pic, size);
        } else { // a moving picture is shared with other lines at emote size, so badges share a copy at theirs
            // null: none (older Android, no file), made again next time
            d = badgeCopies.keep(copyKey(p.url, size), () -> badgeSized(ownCopy(p.url, pic), pic, size));
            if (d == null) return null;
        }
        return new Badges.Span(d, gap, on);
    }

    /** The size badges are drawn at now (0: none drawn yet). */
    private static volatile int badgeSize;

    private static String copyKey(String url, int size) {
        return size + " " + url;
    }

    /**
     * A moving badge's copy ({@link #badgeCopies}), decoded where its picture was loaded, so the main thread finds it
     * made. Not under the copies' lock: the main thread never waits for a decode. Before any badge was drawn its size
     * isn't known, and the line's own span makes it.
     */
    private static void copyAhead(String url, Pic pic) {
        int size = badgeSize;
        if (size == 0 || pic == null || pic.moving == null || badgeCopies.get(copyKey(url, size), 0) != null) return;
        Drawable d = badgeSized(ownCopy(url, pic), pic, size);
        if (d != null) badgeCopies.keep(copyKey(url, size), () -> d);
    }

    /** A badge's picture sized to {@code size} high, its shape kept ({@code d} null: null). */
    private static Drawable badgeSized(Drawable d, Pic pic, int size) {
        if (d != null) d.setBounds(0, 0, wide(size, pic.w, pic.h), size);
        return d;
    }

    /**
     * Playing copies of moving badges, one for each picture and size, shared by every line that shows it there (as
     * emotes share theirs: each line's drawing of it moves on the screen's own thread). Few are kept, the least used
     * going first: badges in view are a few dozen lines' worth, and the lines still showing one that went keep it
     * until they scroll away.
     */
    private static final Recent<Drawable> badgeCopies = new Recent<>(24);

    /** Nothing, in a badge's place until its picture comes. */
    private static Badges.Span noBadge() {
        Drawable none = new android.graphics.drawable.ColorDrawable(0);
        none.setBounds(0, 0, 0, 0);
        return new Badges.Span(none, 0, () -> false);
    }

    /** One piece of a line: its words, with the @names in them marked; or its picture, {@code kind} saying how it's drawn. */
    private static void piece(Context c, SpannableStringBuilder b, Part p, Rendered m, float textPx, int kind, Store store) {
        int start = b.length();
        if (!p.emote()) {
            b.append(p.text);
            if (kind != Pending.EMOTE) return;
            for (int[] at : ChatReply.mentions(p.text)) {
                b.setSpan(new ForegroundColorSpan(Ui.ACCENT), start + at[0], start + at[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new StyleSpan(Typeface.BOLD), start + at[0], start + at[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (ChatReply.isStreamer(p.text.substring(at[0], at[1]), m.streamer))
                    b.setSpan(new StreamerMark(), start + at[0], start + at[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            return;
        }
        Pic pic = m.pictures.get(p.url);
        b.append(pic != null && p.text.isEmpty() ? "\uFFFC" : p.text);
        Object span = new Pending(p.url, kind, null, null);
        if (pic != null) span = spanFor(c, (Pending) span, pic, textPx); // null: can't be drawn, its words stay
        else if (b.length() > start) m.pending = true; // shown as its name until the picture comes
        if (span != null && b.length() > start) b.setSpan(span, start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** Marks an @mention of the streamer, for the outline around its message ({@link LiveChat}); the name itself looks like any other's. */
    static final class StreamerMark {
    }

    /** The message this line answers, small and a little dimmer above it ({@link ChatReply#COLOR}). */
    private static void quote(Context c, SpannableStringBuilder b, Rendered m, float textPx, Store store) {
        b.append("↩ @").append(m.reply.to);
        b.setSpan(new StyleSpan(Typeface.BOLD), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.append("  ");
        for (Part p : m.reply.said) piece(c, b, p, m, textPx, Pending.QUOTE, store);
        b.append("\n");
        b.setSpan(new ForegroundColorSpan(ChatReply.COLOR), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(new android.text.style.RelativeSizeSpan(ChatReply.SIZE), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(m.reply, 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /**
     * The line as shown: the message it answers, badges (when on), the name in its colour and bold, then the message with its emote pictures
     * (a /me's in italics, a space after the name, so it reads "name waves hello").
     * A picture that isn't loaded leaves its place marked ({@link Pending}; {@code m.pending} says so): a profile
     * picture shows the chatter's initial meanwhile, an emote its name.
     */
    static SpannableStringBuilder spannable(Context c, String user, int color, Rendered m, Store store) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        float textPx = store.chatSize() * c.getResources().getDisplayMetrics().scaledDensity;
        if (m.reply != null) quote(c, b, m, textPx, store);
        if (m.badges != null) for (Part p : m.badges) {
            Pic pic = m.pictures.get(p.url);
            boolean avatar = Badges.AVATAR.equals(p.text);
            java.util.function.BooleanSupplier on = avatar ? store::chatAvatars : store::chatBadges;
            int gap = badgeGap(textPx, avatar);
            Badges.Span span = pic == null ? null : badgeSpan(c, p, pic, avatar, textPx, gap, on);
            Pending wait = null;
            if (pic == null || (avatar && span == null)) { // not here yet: its place is kept; a profile picture that moves can't be drawn round: the initial stays
                String initial = avatar ? Badges.initial(user, color) : null;
                Pic drawn = initial == null ? null : inMemory(initial);
                span = drawn == null ? noBadge() : badgeSpan(c, p, drawn, true, textPx, gap, on);
                if (pic == null) wait = new Pending(p.url, avatar ? Pending.AVATAR : Pending.BADGE, span, on);
            }
            if (span == null) continue;
            b.append("￼");
            b.setSpan(span, b.length() - 1, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (wait != null) {
                b.setSpan(wait, b.length() - 1, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                m.pending = true;
            }
        }
        int name = b.length();
        b.append(user);
        b.setSpan(new ForegroundColorSpan(color), name, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(new StyleSpan(Typeface.BOLD), name, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.append(m.action ? " " : "  ");
        int supportFrom = -1, saidFrom = -1; // the support label so far: one Label over all of it, pictures included
        for (Part p : m.parts) {
            if (supportFrom >= 0 && !p.support) {
                b.setSpan(new Support.Label(), supportFrom, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                supportFrom = -1;
            }
            if (p.support && supportFrom < 0) supportFrom = b.length();
            if (!p.support && saidFrom < 0) saidFrom = b.length();
            piece(c, b, p, m, textPx, p.support ? Pending.SUPPORT : Pending.EMOTE, store);
        }
        if (supportFrom >= 0) b.setSpan(new Support.Label(), supportFrom, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        // A /me's words in italics (its support label, before them, stays as every line's)
        if (m.action && saidFrom >= 0 && saidFrom < b.length()) b.setSpan(new StyleSpan(Typeface.ITALIC), saidFrom, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }
}

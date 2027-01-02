package app.rewind;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Watch-time statistics, kept on the TV: totals per day, service, channel, category, hour of the
 * day, and live / past / multi-view. Added up in memory and saved about once a minute.
 */
final class Stats {
    static final String PREFS = "stats";

    /** What is playing. */
    static final class Item {
        Service service;
        String channelKey = "", channelName = "", category = "";
        String kind = "past"; // past, live or multi

        static Item of(Video v) {
            Item i = new Item();
            i.service = v.service;
            i.channelKey = Ui.channelOf(v).key();
            i.channelName = v.channelName;
            i.category = v.category;
            i.kind = "past";
            return i;
        }

        static Item of(Channel c, String kind) {
            Item i = new Item();
            i.service = c.service;
            i.channelKey = c.key();
            i.channelName = c.name;
            i.category = c.liveCategory;
            i.kind = kind;
            return i;
        }

        /** What a player shows: its past stream, else its channel live; null when it has neither. With other streams beside it, multi-view. */
        static Item of(Video video, Channel channel, int streams) {
            Item i = video != null ? of(video) : channel != null ? of(channel, "live") : null;
            if (i != null && streams > 1) i.kind = "multi";
            return i;
        }
    }

    /** A player tells the ticker what is on and whether it is playing. */
    interface Source {
        Item item();

        boolean playing();

        /**
         * Its share of the data used that isn't counted by a player itself (web page players), by size on screen;
         * 0 for a player that reports its own downloads through {@link Stats#streamBytes}.
         */
        default long dataWeight() {
            return 1;
        }

        /** Bytes downloaded since last asked, for a player that counts its own (see dataWeight). */
        default long takeBytes() {
            return 0;
        }

        /** Downloading its stream: playing, also when it isn't the picked one in multi-view (watch time counts only that one). */
        default boolean streaming() {
            return playing();
        }
    }

    /** One sitting in the player, shared by every stream in it: counted once, however many of them are watched. */
    static final class Session {
        private boolean counted;

        /** True the first time only. */
        private boolean begins() {
            boolean first = !counted;
            counted = true;
            return first;
        }
    }

    static final class WatchClock {
        private final Session session;
        long last;
        boolean playing;
        private String lastChannel;

        WatchClock(Session session) {
            this.session = session;
        }

        void credit(Item item, long ms) {
            add(item, ms, session.begins(), !item.channelKey.equals(lastChannel));
            lastChannel = item.channelKey;
        }

        long update(long now, boolean active) {
            long elapsed = playing ? now - last : 0;
            last = now;
            playing = active;
            return elapsed > 0 && elapsed < 3 * Ticker.EVERY_MS ? elapsed : 0;
        }
    }

    /** Counts watch time for one player while it is on screen. */
    static final class Ticker {
        private static final long EVERY_MS = 5_000;
        private final Source source;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final WatchClock clock;
        private boolean running;
        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!running) return;
                try {
                    account();
                    Item it = source.item();
                    takeBytes(it);
                    if (it != null && it.service != null && source.streaming()) watching(source, it.service, source.dataWeight());
                } catch (Exception ignored) { // counting never stops playback
                }
                main.postDelayed(this, EVERY_MS);
            }
        };

        Ticker(Session session, Source source) {
            clock = new WatchClock(session);
            this.source = source;
        }

        void start() {
            if (running) return;
            running = true;
            clock.update(SystemClock.elapsedRealtime(), source.playing());
            main.postDelayed(tick, EVERY_MS);
        }

        // Credit the interval that just ended to the previous state.
        void changed() {
            if (running && clock.playing != source.playing()) account();
        }

        private void account() {
            long d = clock.update(SystemClock.elapsedRealtime(), source.playing());
            if (d > 0) {
                Item it = source.item();
                if (it != null && it.service != null) {
                    clock.credit(it, d);
                }
            }
        }

        /** What the player downloaded goes on its stream's service. */
        private void takeBytes(Item it) {
            long b = source.takeBytes();
            if (b > 0 && it != null && it.service != null) streamBytes(it.service, b);
        }

        void stop() {
            main.removeCallbacks(tick);
            try {
                if (running) account();
                takeBytes(source.item());
            } catch (Exception ignored) {
            }
            running = false;
            sampleData(); // its data so far goes on its service before it leaves the list
            forget(source);
            flush();
        }
    }

    private static final Map<String, Long> pending = new HashMap<>();
    private static final Map<String, String> names = new HashMap<>();
    private static long pendingSince;
    private static int pendingSessions;

    private Stats() {
    }

    static SharedPreferences prefs() {
        return Provider.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String day(long t) {
        return Days.key(t, java.util.TimeZone.getDefault());
    }

    /** Calendar days counted back from now. A day isn't always 24 hours: one is 23 or 25 long when the clocks change. */
    static final class Days {
        private Days() {
        }

        /** "2026-03-08": the name a day's totals are kept under. */
        static String key(long t, java.util.TimeZone tz) {
            return keys(tz, t)[0];
        }

        /** Each of these moments' days, by one formatter (making one is the slow part). */
        static String[] keys(java.util.TimeZone tz, long... at) {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            f.setTimeZone(tz);
            String[] out = new String[at.length];
            for (int i = 0; i < at.length; i++) out[i] = f.format(at[i]);
            return out;
        }

        /** A moment in each of the last {@code n} days, oldest first and {@code now} last: no day left out or twice. */
        static long[] last(int n, long now, java.util.TimeZone tz) {
            long[] out = new long[n];
            Calendar cal = Calendar.getInstance(tz);
            for (int i = 0; i < n; i++) {
                cal.setTimeInMillis(now);
                cal.add(Calendar.DAY_OF_MONTH, -i); // by the calendar, not 24 hours
                out[n - 1 - i] = cal.getTimeInMillis();
            }
            return out;
        }

        static long[] last(int n) {
            return last(n, System.currentTimeMillis(), java.util.TimeZone.getDefault());
        }

        /** The names of the last {@code n} days, oldest first. */
        static String[] lastKeys(int n) {
            return keys(java.util.TimeZone.getDefault(), last(n));
        }
    }

    /** The two-week charts' columns: {each day's name in the totals, what is written under it}. */
    static String[][] twoWeeks() {
        long[] days = Days.last(14);
        String[] dates = new String[days.length], labels = new String[days.length];
        SimpleDateFormat dow = new SimpleDateFormat("EEE", I18n.locale());
        for (int i = 0; i < days.length; i++) {
            dates[i] = day(days[i]);
            labels[i] = i == days.length - 1 ? "Today" : dow.format(days[i]);
        }
        return new String[][]{dates, labels};
    }

    private static synchronized void add(Item it, long ms, boolean first, boolean switched) {
        if (first) pendingSessions++;
        if (switched && !it.channelKey.isEmpty()) bump("visits:" + it.channelKey, 1);
        long now = System.currentTimeMillis();
        bump("day:" + day(now), ms);
        bump("svc:" + it.service.name(), ms);
        bump("kind:" + it.kind, ms);
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        bump("hour:" + hour, ms);
        bump("dsvc:" + day(now) + "|" + it.service.name(), ms); // for the charts' colours
        bump("hsvc:" + hour + "|" + it.service.name(), ms);
        bump("total", ms);
        if (!it.channelKey.isEmpty()) {
            bump("ch:" + it.channelKey, ms);
            if (!it.channelName.isEmpty()) names.put("chn:" + it.channelKey, it.channelName);
        }
        // Per service: Kick's "Just Chatting" and Twitch's are told apart ("cat:" alone, from before, has no service).
        if (it.category != null && !it.category.isEmpty()) bump("cats:" + it.service.name() + "|" + it.category, ms);
        flushWhenDue();
    }

    /** What has been added up is saved a minute after the first of it came, by the clock nobody sets. */
    private static void flushWhenDue() {
        long up = SystemClock.elapsedRealtime();
        if (pendingSince == 0) pendingSince = up;
        if (up - pendingSince > 60_000) flush();
    }

    private static void bump(String k, long ms) {
        Long v = pending.get(k);
        pending.put(k, (v == null ? 0 : v) + ms);
    }

    /** Saves what has been added up; checks the daily reminder. */
    static synchronized void flush() {
        if (pending.isEmpty() && pendingSessions == 0 && names.isEmpty()) return;
        SharedPreferences p = prefs();
        SharedPreferences.Editor e = p.edit();
        for (Map.Entry<String, Long> x : pending.entrySet()) e.putLong(x.getKey(), p.getLong(x.getKey(), 0) + x.getValue());
        for (Map.Entry<String, String> x : names.entrySet()) e.putString(x.getKey(), x.getValue());
        if (pendingSessions > 0) e.putInt("sessions", p.getInt("sessions", 0) + pendingSessions);
        if (!p.contains("since")) e.putLong("since", System.currentTimeMillis());
        if (netLast >= 0) sampled(e);
        e.apply();
        pending.clear();
        names.clear();
        pendingSessions = 0;
        pendingSince = 0;
        // Looking through the whole file for what no screen shows any more: once a day, not at every save, and not on
        // the main thread (saves come from the players there every minute).
        String today = day(System.currentTimeMillis());
        if (!today.equals(tidiedOn)) {
            tidiedOn = today;
            Workers.run(() -> tidy(p, System.currentTimeMillis()));
        }
    }

    /** The day the stats were last looked through for what no screen shows any more ("": not yet this run, or since a restore). */
    private static String tidiedOn = "";

    /** The best streak looks back this many days at most: the oldest day totals any screen reads. */
    static final int STREAK_DAYS = 800;
    /** "Last 30 days", the furthest back the data used is shown by day. */
    static final int MONTH = 30;
    /** Days split by service only colour the two-week charts. */
    private static final int CHART_DAYS = 15;
    /** No watching for longer than this may be a clock that's wrong, until there are this many days watched since (see {@link #tidy}). */
    private static final int AWAY_DAYS = 60, SURE_DAYS = 7;

    /**
     * Drops what no screen can show any more: the old recap's totals, days split by service before the two-week charts,
     * data used by day before the last 30 days, and watch time by day before the best streak's reach. Totals per
     * channel, category and service, and the all-time ones, are all shown (top lists of all time), so they stay. Runs
     * without the stats' lock: it only removes keys that nothing adds to any more, so a save meanwhile loses nothing.
     * Nothing goes while there was a long time without watching just before today or the last few days watched: the
     * clock may be wrong (a TV without its network can start years ahead), and all of it would look old. After a real
     * break it's done once there are enough days again.
     */
    static void tidy(SharedPreferences p, long now) {
        String charts = day(now - CHART_DAYS * 86_400_000L), data = day(now - (MONTH + 1) * 86_400_000L),
                streaks = day(now - (STREAK_DAYS + 1) * 86_400_000L);
        java.util.Set<String> keys = p.getAll().keySet();
        if (longAway(keys, day(now))) return;
        SharedPreferences.Editor e = null;
        for (String k : keys) {
            if (retired(k) || before(k, "dsvc:", charts) || before(k, "net:dsvc:", charts)
                    || before(k, "net:day:", data) || before(k, "day:", streaks)) {
                if (e == null) e = p.edit();
                e.remove(k);
            }
        }
        if (e != null) e.apply(); // saved only when something went
    }

    /** A long time without watching, before today or one of the last few days watched. */
    private static boolean longAway(java.util.Set<String> keys, String today) {
        java.util.TreeSet<String> watched = new java.util.TreeSet<>();
        for (String k : keys) if (before(k, "day:", today)) watched.add(k.substring(4));
        String later = today;
        for (int i = 0; i < SURE_DAYS && !watched.isEmpty(); i++) {
            String d = watched.pollLast();
            if (J.utc(later + "T00:00:00Z") - J.utc(d + "T00:00:00Z") > AWAY_DAYS * 86_400_000L) return true;
            later = d;
        }
        return false;
    }

    /** A key made of {@code prefix} and a day (then maybe "|" and a service) whose day comes before {@code oldest}. */
    private static boolean before(String key, String prefix, String oldest) {
        if (!key.startsWith(prefix)) return false;
        int bar = key.indexOf('|', prefix.length());
        return key.substring(prefix.length(), bar < 0 ? key.length() : bar).compareTo(oldest) < 0;
    }

    // ---------------- reading ----------------

    static synchronized long get(String key) {
        Long extra = pending.get(key);
        return prefs().getLong(key, 0) + (extra == null ? 0 : extra);
    }

    static long today() {
        return get("day:" + day(System.currentTimeMillis()));
    }

    static long lastDays(int n) {
        return sumDays("day:", n);
    }

    /** The last {@code n} days' totals (today included) added up. */
    private static long sumDays(String prefix, int n) {
        long sum = 0;
        for (String day : Days.lastKeys(n)) sum += get(prefix + day);
        return sum;
    }

    static long timesWatched(Channel c) {
        return get("visits:" + c.key());
    }

    static long channel(Channel c) {
        return get("ch:" + c.key());
    }

    /** Days in a row with some watching, ending today (or yesterday); and the longest run. */
    static int[] streaks() {
        SharedPreferences p = prefs();
        long now = System.currentTimeMillis(), since = p.getLong("since", now);
        // Begun "later" than now: the clock was ahead that day, so it doesn't say how far back there is anything.
        int days = since > now ? STREAK_DAYS : (int) Math.min(STREAK_DAYS, (now - since) / 86_400_000L + 2);
        int current = 0, longest = 0, run = 0;
        boolean counting = true;
        String[] back = Days.lastKeys(days);
        for (int i = 0; i < days; i++) { // today first
            boolean watched = get("day:" + back[days - 1 - i]) >= 60_000;
            if (watched) {
                run++;
                if (counting) current++;
            } else {
                if (i > 0) counting = false; // today may not have started yet
                longest = Math.max(longest, run);
                run = 0;
            }
        }
        return new int[]{current, Math.max(longest, run)};
    }

    /** Totals by key prefix ("ch:", "svc:", "cat:"), largest first. */
    static List<Map.Entry<String, Long>> top(String prefix, int n) {
        flush();
        List<Map.Entry<String, Long>> out = new ArrayList<>();
        for (Map.Entry<String, ?> x : prefs().getAll().entrySet()) {
            if (x.getKey().startsWith(prefix) && x.getValue() instanceof Long) {
                out.add(new java.util.AbstractMap.SimpleEntry<>(x.getKey().substring(prefix.length()), (Long) x.getValue()));
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.getValue(), a.getValue()));
        return out.size() > n ? new ArrayList<>(out.subList(0, n)) : out;
    }

    /** A most-watched category: its name, the service it's on (null for time saved before services were kept). */
    static final class Category {
        final String name;
        final Service service;
        final long ms;

        Category(String name, Service service, long ms) {
            this.name = name;
            this.service = service;
            this.ms = ms;
        }

        int color() {
            return service == null ? 0xFFFFC34A : service.color;
        }
    }

    /**
     * Category time saved before services were kept ("cat:Name") moves to its service when the watch history
     * shows that category on one service only. A name seen on several (like Just Chatting) stays as it was.
     * Only does anything while such old entries are left (a restored backup may bring some back).
     */
    private static synchronized void sortOldCategories() {
        if (OldCategories.done || Provider.app == null) return;
        SharedPreferences p = prefs();
        Map<String, ?> all = p.getAll();
        Map<String, String> moves = OldCategories.moves(all.keySet(), Stats::positions);
        if (moves.isEmpty()) return;
        SharedPreferences.Editor ed = p.edit();
        for (Map.Entry<String, String> e : moves.entrySet()) {
            if (!(all.get(e.getKey()) instanceof Long)) continue;
            ed.putLong(e.getValue(), p.getLong(e.getValue(), 0) + (Long) all.get(e.getKey())).remove(e.getKey());
        }
        ed.apply();
    }

    /**
     * Every saved position as stored, the playing streams' latest ones (not yet moved into the big file) included.
     * Read without Store's lock: this runs holding Stats', and a restore takes Store's first.
     */
    static Map<String, ?> positions() {
        Map<String, Object> all = new java.util.HashMap<>(
                Provider.app.getSharedPreferences("progress", android.content.Context.MODE_PRIVATE).getAll());
        all.putAll(Provider.app.getSharedPreferences("playing", android.content.Context.MODE_PRIVATE).getAll());
        return all;
    }

    /**
     * Which old "cat:Name" totals can move to a service ("cats:KICK|Name"). Worked out once per run: names seen on
     * several services stay as they are for good, and reading every saved position again for them on each visit to
     * Stats is wasted work. A restored backup may bring old entries back, so that asks again ({@link #reset}).
     */
    static final class OldCategories {
        static volatile boolean done;

        private OldCategories() {
        }

        static void reset() {
            done = false;
        }

        /** Old key → new key. {@code progress} (the saved positions) is only read when there are old keys. */
        static synchronized Map<String, String> moves(java.util.Collection<String> statKeys, java.util.function.Supplier<Map<String, ?>> progress) {
            Map<String, String> out = new HashMap<>();
            if (done) return out;
            done = true;
            List<String> old = new ArrayList<>();
            for (String k : statKeys) if (k.startsWith("cat:")) old.add(k);
            if (old.isEmpty()) return out;
            Map<String, java.util.Set<Service>> seen = new HashMap<>();
            for (Map.Entry<String, ?> e : progress.get().entrySet()) {
                int colon = e.getKey().indexOf(':');
                Service s = colon > 0 ? Service.tryOf(e.getKey().substring(0, colon)) : null;
                if (s == null || !(e.getValue() instanceof String)) continue;
                try {
                    String cat = new org.json.JSONObject((String) e.getValue()).optString("category", "");
                    if (!cat.isEmpty()) {
                        java.util.Set<Service> set = seen.get(cat);
                        if (set == null) seen.put(cat, set = java.util.EnumSet.noneOf(Service.class));
                        set.add(s);
                    }
                } catch (org.json.JSONException ignored) {
                }
            }
            for (String k : old) {
                String cat = k.substring(4);
                java.util.Set<Service> on = seen.get(cat);
                if (on != null && on.size() == 1) out.put(k, "cats:" + on.iterator().next().name() + "|" + cat);
            }
            return out;
        }
    }

    /** The most-watched categories, each on its own service, largest first. */
    static List<Category> topCategories(int n) {
        sortOldCategories();
        List<Category> out = new ArrayList<>();
        for (Map.Entry<String, Long> e : top("cats:", Integer.MAX_VALUE)) {
            int bar = e.getKey().indexOf('|');
            Service s = bar > 0 ? Service.tryOf(e.getKey().substring(0, bar)) : null;
            if (s != null) out.add(new Category(e.getKey().substring(bar + 1), s, e.getValue()));
        }
        for (Map.Entry<String, Long> e : top("cat:", Integer.MAX_VALUE)) out.add(new Category(e.getKey(), null, e.getValue()));
        Collections.sort(out, (a, b) -> Long.compare(b.ms, a.ms));
        return out.size() > n ? new ArrayList<>(out.subList(0, n)) : out;
    }

    static String channelName(String key) {
        String n = prefs().getString("chn:" + key, "");
        return n.isEmpty() ? key.substring(key.indexOf(':') + 1) : n;
    }

    /** Discards unflushed in-memory counters (called when restoring a backup). */
    static synchronized void clearPending() {
        OldCategories.reset(); // the backup may hold old-style category totals
        tidiedOn = ""; // and totals no screen shows any more: looked through at the next save
        pending.clear();
        names.clear();
        pendingSessions = 0;
        pendingSince = 0;
    }

    /** Forgets what was watched. */
    static synchronized void reset() {
        clearPending();
        netLast = -1;
        exactPending = 0;
        chatRead.set(0);
        prefs().edit().clear().apply();
    }

    /** "3 h 20 m", "45 m" or "under a minute". */
    static String time(long ms) {
        long m = ms / 60_000;
        if (m < 1) return ms > 0 ? I18n.t("under a minute") : I18n.f("%d m", 0);
        return m >= 60 ? I18n.f("%d h %d m", m / 60, m % 60) : I18n.f("%d m", m);
    }

    // ---------------- data used ----------------

    /**
     * Sidestream's own network traffic (Android counts it per app, video pages included), sampled every half minute
     * while a Sidestream screen shows. A sample is shared out among the services being watched then; the rest is
     * browsing (pictures, lists, chat).
     */
    private static final long DATA_EVERY_MS = 30_000;
    /** The counter at the last sample (bytes since the TV started), or -1 before the first. */
    private static long netLast = -2;
    /** Players playing lately: their service, share of the data (see Source.dataWeight) and when they last were. */
    private static final Map<Source, Object[]> watchedAt = new java.util.IdentityHashMap<>();
    /** Bytes the players counted themselves (already on their services), still to come out of the next sample. */
    private static long exactPending;
    private static final Runnable dataTick = new Runnable() {
        @Override
        public void run() {
            sampleData();
            if (App.visible()) App.MAIN.postDelayed(this, DATA_EVERY_MS);
        }
    };

    /** A Sidestream screen came on: sampling runs (again) until none shows. */
    static void startDataSampling() {
        App.MAIN.removeCallbacks(dataTick);
        App.MAIN.postDelayed(dataTick, DATA_EVERY_MS);
    }

    private static synchronized void watching(Source src, Service s, long weight) {
        watchedAt.put(src, new Object[]{s, weight, SystemClock.elapsedRealtime()});
    }

    /** When the TV started, as its clock has it now. */
    private static long boot() {
        return System.currentTimeMillis() - SystemClock.elapsedRealtime();
    }

    /** How many times the TV has started, read once per run; 0 when it doesn't say. */
    private static long boots = -1;

    private static long boots() {
        if (boots < 0) try {
            boots = 0;
            boots = android.provider.Settings.Global.getInt(Provider.app.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, 0);
        } catch (RuntimeException ignored) { // not every TV lets it be read
        }
        return boots;
    }

    /** Reads back the last sample once per run. */
    private static void loadNetLast() {
        if (netLast != -2) return;
        SharedPreferences p = prefs();
        netLast = p.getLong("net:last", -1);
        // The counter starts again from zero when the TV restarts: everything since then is new.
        if (netLast >= 0 && restarted(p.getLong("net:boots", 0), boots(), p.getLong("net:boot", 0), boot())) netLast = 0;
    }

    /**
     * Whether the TV started again since the last sample: by how many times it has ({@code boots}, 0: not known), else
     * by when it did ({@code boot}), which a correction of its clock changes too.
     */
    static boolean restarted(long bootsThen, long boots, long bootThen, long boot) {
        return bootsThen > 0 && boots > 0 ? bootsThen != boots : Math.abs(bootThen - boot) > 120_000;
    }

    /** The last sample's own keys, this TV's alone: never in a backup. */
    static final List<String> SAMPLE = java.util.Arrays.asList("net:last", "net:boot", "net:boots");

    /** Saves the last sample, and which start of the TV it's from. */
    private static SharedPreferences.Editor sampled(SharedPreferences.Editor e) {
        return e.putLong("net:last", netLast).putLong("net:boot", boot()).putLong("net:boots", boots());
    }

    private static synchronized void forget(Source src) {
        watchedAt.remove(src);
    }

    /** What a player downloaded for a stream (it counts its own): straight onto that service. */
    static synchronized void streamBytes(Service s, long bytes) {
        loadNetLast();
        if (netLast < 0) return; // counting starts with the first sample, so the totals agree
        netTo(s.name(), bytes, System.currentTimeMillis());
        exactPending += bytes;
    }

    static synchronized void sampleData() {
        int uid = android.os.Process.myUid();
        long rx = android.net.TrafficStats.getUidRxBytes(uid), tx = android.net.TrafficStats.getUidTxBytes(uid);
        if (rx < 0 || tx < 0) return; // not counted on this TV
        long now = rx + tx;
        loadNetLast();
        long d = netLast < 0 ? 0 : now >= netLast ? now - netLast : now;
        netLast = now;
        if (d <= 0) {
            if (!prefs().contains("net:last")) sampled(prefs().edit()).apply();
            return;
        }
        long t = System.currentTimeMillis();
        bump("net:day:" + day(t), d);
        bump("net:total", d);
        // Players that count their own downloads have put them on their services already; the rest is shared out
        // among the web page players by size on screen, or is browsing when none is playing.
        long counted = Math.min(d, exactPending);
        exactPending -= counted;
        long rest = d - counted;
        // Chat comes out of what's left (never more: compressed answers count a little high).
        long chat = Math.min(rest, chatRead.getAndSet(0));
        if (chat > 0) netTo(CHAT, chat, t);
        rest -= chat;
        long recent = SystemClock.elapsedRealtime() - 3 * Ticker.EVERY_MS, total = 0;
        Map<Service, Long> share = new java.util.EnumMap<>(Service.class);
        for (java.util.Iterator<Object[]> it = watchedAt.values().iterator(); it.hasNext(); ) {
            Object[] w = it.next();
            if ((Long) w[2] < recent) {
                it.remove(); // stopped or closed
                continue;
            }
            long weight = (Long) w[1];
            if (weight <= 0) continue;
            Long had = share.get((Service) w[0]);
            share.put((Service) w[0], (had == null ? 0 : had) + weight);
            total += weight;
        }
        if (rest > 0) {
            if (total == 0) netTo(BROWSE, rest, t);
            else for (Map.Entry<Service, Long> e : share.entrySet()) netTo(e.getKey().name(), (long) (rest * (e.getValue() / (double) total)), t);
        }
        flushWhenDue();
    }

    /** Not a service: menus, lists and pictures. */
    static final String BROWSE = "BROWSE";
    /** Not a service: chat messages, emotes and badges. */
    static final String CHAT = "CHAT";
    /** Chat bytes counted where they're read (sockets and chat downloads), still to come out of the next sample. */
    private static final java.util.concurrent.atomic.AtomicLong chatRead = new java.util.concurrent.atomic.AtomicLong();

    /** Chat traffic, counted where it's read; any thread. */
    static void chatBytes(long n) {
        if (n > 0) chatRead.addAndGet(n);
    }

    private static void netTo(String who, long bytes, long t) {
        bump(who.equals(BROWSE) ? "net:browse" : who.equals(CHAT) ? "net:chat" : "net:svc:" + who, bytes);
        bump("net:dsvc:" + day(t) + "|" + who, bytes);
    }

    /** A chart's columns split into parts: services (and browsing for data), plus what came before the split was kept. */
    static final class Stacks {
        final List<String> keys = new ArrayList<>();
        final List<Integer> colors = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        /** Each part's service, its site icon before its name; null for chat, browsing and the rest. */
        final List<Service> services = new ArrayList<>();
        long[][] parts; // [column][key]
        long max = 1;
    }

    static final String OTHER = "OTHER";
    static final int CHAT_COLOR = 0xFFE7C76A;

    /**
     * Columns from totals (totalPrefix + column) split by service (partPrefix + column + "|" + service):
     * "day:"/"dsvc:" and "net:day:"/"net:dsvc:" by day, "hour:"/"hsvc:" by hour.
     */
    static synchronized Stacks stacks(String totalPrefix, String partPrefix, String[] cols) {
        List<String> all = new ArrayList<>();
        for (Service s : Service.values()) all.add(s.name());
        all.add(CHAT);
        all.add(BROWSE);
        long[][] raw = new long[cols.length][all.size() + 1];
        boolean[] used = new boolean[all.size() + 1];
        Stacks st = new Stacks();
        for (int c = 0; c < cols.length; c++) {
            long total = get(totalPrefix + cols[c]), sum = 0;
            for (int k = 0; k < all.size(); k++) {
                long v = get(partPrefix + cols[c] + "|" + all.get(k));
                raw[c][k] = v;
                sum += v;
                if (v > 0) used[k] = true;
            }
            raw[c][all.size()] = Math.max(0, total - sum);
            if (raw[c][all.size()] > 0) used[all.size()] = true;
            st.max = Math.max(st.max, Math.max(total, sum));
        }
        List<Integer> idx = new ArrayList<>();
        for (int k = 0; k <= all.size(); k++) {
            if (!used[k]) continue;
            idx.add(k);
            String key = k == all.size() ? OTHER : all.get(k);
            Service s = k < Service.values().length ? Service.values()[k] : null;
            st.keys.add(key);
            st.colors.add(s != null ? s.color : key.equals(CHAT) ? CHAT_COLOR : key.equals(BROWSE) ? 0xFF8B949E : 0xFF56606A);
            st.services.add(s);
            st.names.add(s != null ? s.label : key.equals(CHAT) ? "Chat" : key.equals(BROWSE) ? "Browsing" : "Other");
        }
        st.parts = new long[cols.length][idx.size()];
        for (int c = 0; c < cols.length; c++) for (int i = 0; i < idx.size(); i++) st.parts[c][i] = raw[c][idx.get(i)];
        return st;
    }

    static long dataToday() {
        return get("net:day:" + day(System.currentTimeMillis()));
    }

    static long dataLastDays(int n) {
        return sumDays("net:day:", n);
    }

    /** " · 52%" of the total; " · <1%" for a sliver; nothing without a total. */
    static String pct(long v, long total) {
        if (total <= 0 || v <= 0) return "";
        long p = Math.round(100.0 * v / total);
        return p < 1 ? " · <1%" : " · " + Math.min(100, p) + "%";
    }

    /** "1.4 GB", "350 MB", "12 KB". */
    static String bytes(long b) {
        if (b >= 1_000_000_000L) return String.format(Locale.ROOT, b >= 10_000_000_000L ? "%.0f GB" : "%.1f GB", b / 1e9);
        if (b >= 1_000_000L) return String.format(Locale.ROOT, "%.0f MB", b / 1e6);
        return String.format(Locale.ROOT, "%.0f KB", b / 1e3);
    }

    /** A size on the TV, small ones too: "640 B", "3.2 KB", "48 KB", "2 MB". */
    static String size(long b) {
        if (b < 1000) return b + " B";
        if (b < 10_000) return String.format(Locale.ROOT, "%.1f KB", b / 1e3);
        return bytes(b);
    }

    /** What the stats take up on the TV. */
    static long storedBytes() {
        long n = 0;
        for (Map.Entry<String, ?> e : prefs().getAll().entrySet()) n += e.getKey().length() + String.valueOf(e.getValue()).length();
        return n;
    }

    // ---------------- daily reminder ----------------

    /**
     * What the weekly recap kept (week totals, each channel's week, the week it last showed), from before the stats
     * opened only when asked for, and the watch-time reminder's hours and last day (removed; owner, 2026-12-29):
     * dropped when the stats are saved and when a backup is restored.
     */
    static boolean retired(String key) {
        return key.equals("recapFor") || key.equals("remindHours") || key.equals("remindedOn") || key.startsWith("week:") || key.startsWith("wch:");
    }

    /**
     * One piece of the stats (a heading, a row of tiles, a chart, a bar, a line of text). The Stats screen on the TV
     * and the Stats tab of the phone & computer page draw the same list, so they always show the same things.
     */
    static final class Block {
        static final int HEADING = 0, TILES = 1, COLUMNS = 2, BAR = 3, NOTE = 4;
        final int kind;
        /** A heading, a note or a bar's name, in English: translated where it's drawn. */
        final String text;

        /** The text as it is drawn. */
        String said() {
            return named ? text : I18n.t(text);
        }

        /** Tiles: {label, value, second line or null}. */
        final List<String[]> tiles = new ArrayList<>();
        /** Columns: their parts, what's under each, whether they count data (else time) and hours (else days). */
        Stacks stacks;
        String[] labels;
        boolean data, hours;
        /** A bar: how long it is out of {@code max}, its colour and the figures after it. */
        long value, max;
        int color;
        String shown = "";
        /** Its text is a channel's name: shown as it is. */
        boolean named;
        /** A bar's service, its site icon before the name; or null. */
        Service service;
        /** A note that is all its section has to show. */
        boolean alone;

        Block(int kind, String text) {
            this.kind = kind;
            this.text = text;
        }

        Block tile(String label, String value, String sub) {
            tiles.add(new String[]{label, value, sub});
            return this;
        }

        static Block bar(String label, long value, long max, int color, String shown) {
            Block k = new Block(BAR, label);
            k.value = value;
            k.max = max;
            k.color = color;
            k.shown = shown;
            return k;
        }

        Block on(Service s) {
            service = s;
            return this;
        }

        static Block columns(Stacks st, String[] labels, boolean data, boolean hours) {
            Block k = new Block(COLUMNS, "");
            k.stacks = st;
            k.labels = labels;
            k.data = data;
            k.hours = hours;
            return k;
        }
    }

    /**
     * A bar per service from totals kept under the services' names, in the order given. A name that isn't a
     * service (one Sidestream no longer has) gets no bar, rather than being shown as another service.
     */
    static List<Block> serviceBars(List<Map.Entry<String, Long>> totals, long max, long of, boolean data) {
        List<Block> out = new ArrayList<>();
        for (Map.Entry<String, Long> e : totals) {
            Service s = Service.tryOf(e.getKey());
            if (s == null) continue;
            out.add(Block.bar(s.label, e.getValue(), max, s.color, (data ? bytes(e.getValue()) : time(e.getValue())) + pct(e.getValue(), of)).on(s));
        }
        return out;
    }

    /** Everything the stats show after their title, in order. */
    static List<Block> blocks() {
        flush();
        List<Block> out = new ArrayList<>();
        long total = get("total");
        Block watch = new Block(Block.TILES, "").tile("Today", time(today()), null).tile("Last 7 days", time(lastDays(7)), null)
                .tile("Last 30 days", time(lastDays(MONTH)), null).tile("All time", time(total), null);
        int sessions = prefs().getInt("sessions", 0);
        if (sessions > 0) watch.tile("Sessions", String.valueOf(sessions), time(total / sessions) + " " + I18n.t("on average"));
        int[] st = streaks();
        watch.tile("Streak", I18n.days(st[0]), st[1] > 0 ? I18n.f("Best %s", I18n.days(st[1])) : null);
        out.add(watch);

        String[][] days = twoWeeks();
        out.add(new Block(Block.HEADING, "The last two weeks"));
        out.add(Block.columns(stacks("day:", "dsvc:", days[0]), days[1], false, false));

        long netTotal = get("net:total");
        out.add(new Block(Block.HEADING, "Data used"));
        out.add(new Block(Block.TILES, "").tile("Today", bytes(dataToday()), null).tile("Last 7 days", bytes(dataLastDays(7)), null)
                .tile("Last 30 days", bytes(dataLastDays(MONTH)), null).tile("All time", bytes(netTotal), null));
        out.add(Block.columns(stacks("net:day:", "net:dsvc:", days[0]), days[1], true, false));
        List<Map.Entry<String, Long>> net = top("net:svc:", 8);
        long browse = get("net:browse"), chatNet = get("net:chat");
        long netMax = Math.max(browse, net.isEmpty() ? 0 : net.get(0).getValue());
        out.addAll(serviceBars(net, netMax, netTotal, true));
        if (chatNet > 0) out.add(Block.bar("Chat", chatNet, Math.max(netMax, chatNet), CHAT_COLOR, bytes(chatNet) + pct(chatNet, netTotal)));
        if (browse > 0) out.add(Block.bar("Browsing", browse, Math.max(netMax, chatNet), 0xFF8B949E, bytes(browse) + pct(browse, netTotal)));
        if (netTotal == 0) out.add(new Block(Block.NOTE, "Counted from now on, while Sidestream is open."));

        out.add(new Block(Block.HEADING, "Watch duration by service"));
        List<Map.Entry<String, Long>> svc = top("svc:", 8);
        if (svc.isEmpty()) {
            Block none = new Block(Block.NOTE, "Watch something and it shows up here.");
            none.alone = true;
            out.add(none);
        }
        out.addAll(serviceBars(svc, svc.isEmpty() ? 1 : svc.get(0).getValue(), total, false));

        long live = get("kind:live"), past = get("kind:past"), multi = get("kind:multi"), all = live + past + multi;
        if (all > 0) {
            long max = Math.max(live, Math.max(past, multi));
            out.add(new Block(Block.HEADING, "How you watch"));
            out.add(Block.bar("Live", live, max, 0xFFE5484D, time(live) + pct(live, all)));
            out.add(Block.bar("Past streams", past, max, 0xFF5EA8E3, time(past) + pct(past, all)));
            out.add(Block.bar("Multi-view", multi, max, 0xFFB57EDC, time(multi) + pct(multi, all)));
        }

        List<Map.Entry<String, Long>> ch = top("ch:", 10);
        if (!ch.isEmpty()) {
            out.add(new Block(Block.HEADING, "Most watched channels"));
            long max = ch.get(0).getValue();
            for (Map.Entry<String, Long> e : ch) {
                int colon = e.getKey().indexOf(':');
                if (colon < 0) continue;
                Service s = Service.tryOf(e.getKey().substring(0, colon));
                Block bar = Block.bar(channelName(e.getKey()), e.getValue(), max, s == null ? Ui.ACCENT : s.color, time(e.getValue()) + pct(e.getValue(), total)).on(s);
                bar.named = true;
                out.add(bar);
            }
        }

        List<Category> cats = topCategories(8);
        if (!cats.isEmpty()) {
            out.add(new Block(Block.HEADING, "Top categories"));
            long max = cats.get(0).ms;
            for (Category c : cats) out.add(Block.bar(c.name, c.ms, max, c.color(), time(c.ms) + pct(c.ms, total)).on(c.service));
        }

        String[] hk = new String[24], hl = new String[24];
        long any = 0;
        for (int h = 0; h < 24; h++) {
            hk[h] = String.valueOf(h);
            hl[h] = h % 3 == 0 ? hk[h] : "";
            any += get("hour:" + h);
        }
        if (any > 0) {
            out.add(new Block(Block.HEADING, "When you watch (hour of the day)"));
            out.add(Block.columns(stacks("hour:", "hsvc:", hk), hl, false, true));
        }
        return out;
    }

    /** The Stats tab of the phone & computer page: the same sections as the Stats screen on the TV ({@link #blocks}). */
    static String pageHtml() {
        sampleData();
        return html(blocks());
    }

    static String html(List<Block> blocks) {
        StringBuilder b = new StringBuilder();
        b.append("<div class=grp>").append(J.escHtml(I18n.t("Watch time"))).append("</div><div class=card>");
        for (Block k : blocks) {
            switch (k.kind) {
                case Block.HEADING:
                    b.append("</div><div class=grp>").append(J.escHtml(I18n.t(k.text))).append("</div><div class=card>");
                    break;
                case Block.TILES:
                    b.append("<div class=st-tiles>");
                    for (String[] t : k.tiles) tileHtml(b, I18n.t(t[0]), t[1], t[2]);
                    b.append("</div>");
                    break;
                case Block.COLUMNS:
                    columnsHtml(b, k.stacks, k.labels, k.data, k.hours ? "" : "st-days");
                    break;
                case Block.BAR:
                    barHtml(b, k);
                    break;
                default:
                    b.append(k.alone ? "<p class=muted style='margin:0'>" : "<p class=muted>").append(J.escHtml(I18n.t(k.text))).append("</p>");
            }
        }
        return b.append("</div>").toString();
    }

    private static void tileHtml(StringBuilder b, String label, String value, String sub) {
        b.append("<div><small>").append(J.escHtml(label)).append("</small><b>").append(J.escHtml(value)).append("</b><small>")
                .append(sub == null ? "&nbsp;" : J.escHtml(sub)).append("</small></div>");
    }

    private static void barHtml(StringBuilder b, Block k) {
        double pct = k.max > 0 && k.value > 0 ? Math.max(1, 100.0 * k.value / k.max) : 0;
        boolean own = k.service != null && k.text.equals(k.service.label); // the service's own bar, not a channel's on it
        b.append("<div class=st-bar><span class=n>").append(own ? WebPage.serviceName(k.service)
                : (k.service == null ? "" : WebPage.serviceIcon(k.service)) + J.escHtml(k.said())).append("</span><span class=t><i style='width:")
                .append(String.format(Locale.ROOT, "%.1f", pct)).append("%;background:").append(J.color(k.color))
                .append("'></i></span><span class=v>").append(J.escHtml(k.shown)).append("</span></div>");
    }

    /** Columns, each split by service in its colour, with a legend; hovering a part says what it is. */
    private static void columnsHtml(StringBuilder b, Stacks st, String[] labels, boolean data, String cls) {
        b.append("<div class='st-cols ").append(cls).append("'>");
        for (int c = 0; c < st.parts.length; c++) {
            long sum = 0;
            for (long v : st.parts[c]) sum += v;
            b.append("<div title='").append(J.escHtml((cls.isEmpty() ? c + ":00" : I18n.t(labels[c])) + " · " + (data ? bytes(sum) : time(sum))))
                    .append("'><b style='height:").append(String.format(Locale.ROOT, "%.1f", 100.0 * sum / st.max)).append("%'>");
            for (int k = 0; k < st.keys.size(); k++) {
                long v = st.parts[c][k];
                if (v <= 0) continue;
                b.append("<i title='").append(J.escHtml(I18n.t(st.names.get(k)) + " · " + (data ? bytes(v) : time(v)))).append("' style='flex:")
                        .append(v).append(";background:").append(J.color(st.colors.get(k))).append("'></i>");
            }
            b.append("</b><small>").append(J.escHtml(I18n.t(labels[c]))).append("</small></div>");
        }
        b.append("</div><div class=st-legend>");
        for (int k = 0; k < st.keys.size(); k++) {
            b.append("<span><i style='background:").append(J.color(st.colors.get(k))).append("'></i>")
                    .append(st.services.get(k) != null ? WebPage.serviceName(st.services.get(k)) : J.escHtml(I18n.t(st.names.get(k)))).append("</span>");
        }
        b.append("</div>");
    }
}

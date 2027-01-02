package app.rewind;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * When each followed channel was last live, for the Following lists (the TV's and the page's): the newest of what its
 * service says ({@link Provider#lastStreamed}, kept here so the list asks about a channel once a day at most), what a
 * check of who's live found ({@link LiveState#seenLive}) and what was watched live here ({@link Store#watchedLive}).
 * Whatever asks a service when its channels last streamed (the clean-up, an import) leaves its answers here too.
 */
final class LastLive {
    private LastLive() {
    }

    /** How long a service's answer is gone by before the channel is asked about again. */
    static final long KEEP_MS = LiveState.DAY_MS;
    /** An answer this close to the time it was asked means "live, or a stream is planned", not a time it was live. */
    static final long NOW_MS = 60_000;
    /** No time told: the service couldn't say, or said "live or planned". */
    static final long UNTOLD = -1;
    private static final String PREFS = "lastlive";
    /** By channel key ({@link LiveState#key}): {when its service says it last streamed (0: never, {@link #UNTOLD}), when that was asked}. */
    private static Map<String, long[]> kept;
    private static final AtomicBoolean asking = new AtomicBoolean();
    /** Who wants to hear when the ask that is running ends: every screen that asked meanwhile, not only the one that began it. */
    private static final List<Runnable> waiting = new ArrayList<>();

    /** Keeps what a service said of the channels asked about ({@code ids}); hands the answer back as it came. */
    static Map<String, Long> noted(Service s, List<String> ids, Map<String, Long> last, long now) {
        synchronized (LastLive.class) {
            load();
            note(kept, s, ids, last, now);
            save();
        }
        return last;
    }

    /**
     * Every channel asked about is marked as asked now. One with a time keeps the later of that and what was kept (a
     * streamer who deletes a stream hasn't streamed any earlier for it); one the service couldn't tell for, or called
     * live or planned, keeps what it had.
     */
    static void note(Map<String, long[]> kept, Service s, List<String> ids, Map<String, Long> last, long now) {
        for (String id : ids) {
            String key = LiveState.key(s, id);
            long[] was = kept.get(key);
            long before = was == null ? UNTOLD : was[0];
            Long at = last.get(id);
            kept.put(key, new long[]{at == null || at >= now - NOW_MS ? before : Math.max(before, at), now});
        }
    }

    /** When each channel was last live, by key: 0 for one whose service says it never has; left out where nothing is known. */
    static Map<String, Long> known(Store store) {
        synchronized (LastLive.class) {
            load();
            return known(kept, store.watchedLive(LiveState.seenLive()));
        }
    }

    /** {@code seen}: when this TV found or watched a channel live; it counts over an older (or no) answer of its service. */
    static Map<String, Long> known(Map<String, long[]> kept, Map<String, Long> seen) {
        Map<String, Long> out = new HashMap<>(seen);
        for (Map.Entry<String, long[]> e : kept.entrySet())
            if (e.getValue()[0] != UNTOLD) out.merge(e.getKey(), e.getValue()[0], Math::max);
        return out;
    }

    /** A channel's line in a list of follows: "Last live: 3 days ago", "Never streamed live", "" when it isn't known. */
    static String line(Context c, Long at) {
        if (at == null) return "";
        return at <= 0 ? I18n.t("Never streamed live") : I18n.f("Last live: %s", Ui.when(c, at)); // a time ahead of now (a day's doubt in its favour) reads as today
    }

    /** The channels to ask their services about: not live now (the list says so), and not asked about in the last day. */
    static List<Channel> due(List<Channel> channels, Map<String, long[]> kept, Set<String> live, long now) {
        List<Channel> out = new ArrayList<>();
        for (Channel c : channels) {
            String key = LiveState.key(c);
            long[] was = kept.get(key);
            if (!live.contains(key) && (was == null || was[1] > now || now - was[1] >= KEEP_MS)) out.add(c);
        }
        return out;
    }

    /** A channel whose service didn't answer at all (it failed) is asked about again after this long, not at every look. */
    static final long RETRY_MS = 15 * 60_000;

    /** Marks the channels asked about since {@code began} that no answer came for, so they're due again in {@link #RETRY_MS}. */
    static boolean retryLater(Map<String, long[]> kept, List<Channel> asked, long began, long now) {
        boolean any = false;
        for (Channel c : asked) {
            long[] was = kept.get(LiveState.key(c));
            if (was != null && was[1] >= began) continue;
            kept.put(LiveState.key(c), new long[]{was == null ? UNTOLD : was[0], now - KEEP_MS + RETRY_MS});
            any = true;
        }
        return any; // false: every answer came and was saved as it did (noted), so there is nothing more to write
    }

    /**
     * For a list that looks again while this runs (the page's): starts the ask on a worker when channels are due,
     * without a word on the TV. True while one runs or was started.
     */
    static boolean inBackground(List<Store.Followed> followed, Set<String> live) {
        if (asking.get()) return true;
        List<Channel> due = due(followed, live);
        if (due.isEmpty()) return false;
        Workers.run(() -> ask(due, false, null));
        return true;
    }

    /** Whether a service can say when its channels last streamed: the others are never asked. */
    static boolean tells(Service s) {
        Provider p = Provider.of(s);
        return p != null && p.tellsLastStream();
    }

    /** The followed channels that are due; whoever isn't followed any more (or was only asked about for an import) is forgotten. */
    private static List<Channel> due(List<Store.Followed> followed, Set<String> live) {
        List<Channel> all = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        java.util.Map<Service, Boolean> tells = new java.util.EnumMap<>(Service.class);
        for (Store.Followed f : followed) {
            keys.add(LiveState.key(f.channel()));
            if (tells.computeIfAbsent(f.service, LastLive::tells)) all.add(f.channel());
        }
        synchronized (LastLive.class) {
            load();
            if (kept.keySet().retainAll(keys)) save();
            return due(all, kept, live, System.currentTimeMillis());
        }
    }

    /**
     * Asks the services, on a worker, about the followed channels that are due. {@code say}: with the clean-up's pill on
     * the TV (its own Following list asked); without, nothing shows there. {@code news}: run on the screen's thread once
     * there may be something new, also when another list was asking already; never when none were due.
     */
    static void ask(Store store, boolean say, Runnable news) {
        int before = ended;
        Workers.run(() -> {
            if (!ask(due(store.followed(), LiveState.liveNow().keySet()), say, news) && ended != before) App.MAIN.post(news);
        });
    }

    /** How many asks have ended: one that did between a screen's look at what is known and its turn here is news to it. */
    private static volatile int ended;

    /** False when there was nothing to ask and nobody asking: {@code news} isn't run. */
    private static boolean ask(List<Channel> due, boolean say, Runnable news) {
        synchronized (waiting) {
            if (due.isEmpty() && !asking.get()) return false;
            if (news != null) waiting.add(news);
            if (!asking.compareAndSet(false, true)) return true;
        }
        try {
            long began = System.currentTimeMillis();
            try {
                // The answers are kept as they come in (noted); who is inactive isn't the question here.
                if (say) Inactive.among(due, Inactive.DEFAULT_DAYS);
                else Inactive.quietly(due, Inactive.DEFAULT_DAYS);
            } finally {
                synchronized (LastLive.class) {
                    if (retryLater(kept, due, began, System.currentTimeMillis())) save();
                }
            }
        } catch (java.io.InterruptedIOException stopped) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (waiting) {
                asking.set(false);
                ended++;
                for (Runnable r : waiting) App.MAIN.post(r);
                waiting.clear();
            }
        }
        return true;
    }

    /** Forgets what was read, so it's read again (another TV's data, or a test's). */
    static synchronized void reload() {
        kept = null;
    }

    private static void load() {
        if (kept != null) return;
        kept = new HashMap<>();
        if (Provider.app == null) return;
        try {
            JSONObject o = new JSONObject(prefs().getString("kept", "{}"));
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String key = it.next();
                JSONArray a = o.optJSONArray(key);
                if (a != null && a.length() == 2) kept.put(key, new long[]{a.optLong(0, UNTOLD), a.optLong(1)});
            }
        } catch (JSONException e) {
            kept.clear();
        }
    }

    private static void save() {
        if (Provider.app == null) return;
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, long[]> e : kept.entrySet()) o.put(e.getKey(), new JSONArray().put(e.getValue()[0]).put(e.getValue()[1]));
        } catch (JSONException e) {
            return;
        }
        prefs().edit().putString("kept", o.toString()).apply();
    }

    private static SharedPreferences prefs() {
        return Provider.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}

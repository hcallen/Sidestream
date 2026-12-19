package app.rewind;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * When the channels you follow next go live, as planned on their service: their tiles say so while they're offline.
 * YouTube and Rumble say it with the live check; the others' schedules are asked for after it, once an hour. Kept
 * between launches.
 */
final class Planned {
    /** Streams often start a little late: a planned time stays up this much longer. */
    static final long LATE_MS = 30 * 60_000L;
    /** Further ahead than this isn't a plan (some streams are dated years from now). */
    private static final long AHEAD_MS = 90 * 86_400_000L;
    static final long ASK_MS = 3_600_000L, AGAIN_MS = 10 * 60_000L;

    /** A channel's planned time (0: none), and when its schedule was asked for (0: it comes with the live check). */
    static final class Plan {
        final long at, askedAt;

        Plan(long at, long askedAt) {
            this.at = at;
            this.askedAt = askedAt;
        }
    }

    private static Map<String, Plan> plans;
    private static boolean asking;
    /** Goes up each time a planned time changed, for a screen that reads its rows only when something did. */
    private static volatile int changes;

    private Planned() {
    }

    static int changes() {
        return changes;
    }

    static boolean coming(long at, long now) {
        return at > now - LATE_MS && at < now + AHEAD_MS;
    }

    /** The sooner of two planned times, of those still to come. */
    static long sooner(long one, long other, long now) {
        if (!coming(other, now)) return one;
        return coming(one, now) && one <= other ? one : other;
    }

    /** When this channel next goes live; 0 when nothing is known to be planned, or it's live now. */
    static long next(Channel c) {
        if (c == null || c.live) return 0;
        long now = System.currentTimeMillis();
        if (c.nextLiveAt > 0 && coming(c.nextLiveAt, now)) return c.nextLiveAt;
        synchronized (Planned.class) {
            Plan p = load().get(LiveState.key(c));
            return p != null && coming(p.at, now) ? p.at : 0;
        }
    }

    /**
     * What's kept after a live check that answered with {@code checked} about the channels in {@code wanted}
     * ({@code only}: of that service). A channel without an answer keeps its plan; one that's live has begun the
     * stream planned for about now.
     */
    static Map<String, Plan> after(Map<String, Plan> before, Map<String, Channel> checked, Set<String> wanted, Service only, long now) {
        Map<String, Plan> out = new HashMap<>(before);
        String prefix = only == null ? "" : only.name().toLowerCase(java.util.Locale.ROOT) + ":";
        out.keySet().removeIf(k -> k.startsWith(prefix) && !wanted.contains(k));
        for (Map.Entry<String, Channel> e : checked.entrySet()) {
            Channel c = e.getValue();
            Plan p = out.get(e.getKey());
            long asked = p == null ? 0 : p.askedAt, at = c.nextLiveAt >= 0 ? c.nextLiveAt : p == null ? 0 : p.at;
            if (c.live && at <= now + LATE_MS) at = 0;
            if (at == 0 && asked == 0) out.remove(e.getKey());
            else if (p == null || p.at != at) out.put(e.getKey(), new Plan(at, asked));
        }
        return out;
    }

    /** Whether a schedule that's asked for on its own should be asked for (again). */
    static boolean due(Plan p, long now) {
        if (p == null || p.askedAt <= 0 || p.askedAt > now || now - p.askedAt >= ASK_MS) return true;
        return p.at > 0 && p.at < now - LATE_MS && p.askedAt < p.at + LATE_MS; // that one is over: the next
    }

    /** After a live check, on its thread. */
    static void checked(Map<String, Channel> channels, Map<Service, List<Store.Followed>> by, Service only) {
        long now = System.currentTimeMillis();
        Set<String> wanted = new java.util.HashSet<>();
        for (List<Store.Followed> l : by.values()) for (Store.Followed f : l) wanted.add(LiveState.key(f));
        Map<Service, List<Store.Followed>> ask = new EnumMap<>(Service.class);
        synchronized (Planned.class) {
            keep(after(load(), channels, wanted, only, now));
            if (asking) return;
            for (Map.Entry<Service, List<Store.Followed>> e : by.entrySet()) {
                if (!Provider.of(e.getKey()).hasSchedules()) continue;
                List<Store.Followed> l = new ArrayList<>();
                for (Store.Followed f : e.getValue()) if (due(plans.get(LiveState.key(f)), now)) l.add(f);
                if (!l.isEmpty()) ask.put(e.getKey(), l);
            }
            if (ask.isEmpty()) return;
            asking = true;
        }
        Workers.run(() -> {
            try {
                boolean changed = false;
                for (Map.Entry<Service, List<Store.Followed>> e : ask.entrySet()) {
                    Map<String, Long> got = null;
                    try {
                        got = Provider.of(e.getKey()).schedules(e.getValue());
                    } catch (Exception ignored) { // asked again in a while
                    }
                    synchronized (Planned.class) {
                        changed |= keep(answered(load(), e.getValue(), got, System.currentTimeMillis()));
                    }
                }
                if (changed) Screens.changed();
            } finally {
                synchronized (Planned.class) {
                    asking = false;
                }
            }
        });
    }

    /** What's kept once schedules came in ({@code got}: channel id → time, 0 when nothing is planned; one missing, or null: no answer). */
    static Map<String, Plan> answered(Map<String, Plan> before, List<Store.Followed> asked, Map<String, Long> got, long now) {
        Map<String, Plan> out = new HashMap<>(before);
        for (Store.Followed f : asked) {
            String k = LiveState.key(f);
            Long at = got == null ? null : got.get(f.id);
            Plan p = before.get(k);
            out.put(k, at != null ? new Plan(at, now) : new Plan(p == null ? 0 : p.at, now - ASK_MS + AGAIN_MS));
        }
        return out;
    }

    /** Keeps and saves these if they differ; true when a planned time did (what tiles show). */
    private static boolean keep(Map<String, Plan> now) {
        boolean times = false, any = plans.size() != now.size();
        for (Map.Entry<String, Plan> e : now.entrySet()) {
            Plan was = plans.get(e.getKey());
            times |= (was == null ? 0 : was.at) != e.getValue().at;
            any |= was == null || was.askedAt != e.getValue().askedAt;
        }
        for (Map.Entry<String, Plan> e : plans.entrySet()) times |= e.getValue().at != 0 && !now.containsKey(e.getKey());
        if (!times && !any) return false;
        plans = now;
        if (times) changes++;
        if (Provider.app != null) prefs().edit().putString("plans", toJson(now)).apply();
        return times;
    }

    static String toJson(Map<String, Plan> plans) {
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, Plan> e : plans.entrySet())
                o.put(e.getKey(), new JSONArray().put(e.getValue().at).put(e.getValue().askedAt));
        } catch (JSONException ignored) {
        }
        return o.toString();
    }

    static Map<String, Plan> fromJson(String s) {
        Map<String, Plan> out = new HashMap<>();
        try {
            JSONObject o = new JSONObject(s);
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONArray a = o.optJSONArray(k);
                if (a != null) out.put(k, new Plan(a.optLong(0), a.optLong(1)));
            }
        } catch (JSONException ignored) { // asked for again
        }
        return out;
    }

    /** Under the lock. */
    private static Map<String, Plan> load() {
        if (plans == null) plans = Provider.app == null ? new HashMap<>() : fromJson(prefs().getString("plans", "{}"));
        return plans;
    }

    /** Forgets what was read, so it's read again (a test's). */
    static synchronized void reload() {
        plans = null;
    }

    private static SharedPreferences prefs() {
        return Provider.app.getSharedPreferences("planned", Context.MODE_PRIVATE);
    }
}

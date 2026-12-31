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
 * The streams planned by the channels you follow, as their service lists them: the Guide shows them all, and a tile
 * says when its channel next goes live while it's offline. YouTube and Rumble say it with the live check; the others'
 * schedules are asked for after it, once an hour. Kept between launches.
 */
final class Planned {
    /** Streams often start a little late: a planned time stays up this much longer. */
    static final long LATE_MS = 30 * 60_000L;

    /**
     * When a channel with a stream planned for {@code at} counts as having streamed: now (or the time planned, if
     * later) while that is still ahead or no more than {@link #LATE_MS} late; 0 once it is later than that.
     */
    static long streamsAt(long at, long now) {
        return at > now - LATE_MS ? Math.max(now, at) : 0;
    }
    /** Further ahead than this isn't a plan (some streams are dated years from now). */
    private static final long AHEAD_MS = 90 * 86_400_000L;
    /** A stream that began and has no end given is taken to be on this long at most. */
    private static final long LONGEST_MS = 12 * 3_600_000L;
    static final long ASK_MS = 3_600_000L, AGAIN_MS = 10 * 60_000L;

    /** The most kept of one channel (some plan every day for good). */
    static final int MOST = 20;

    /** One planned stream: when it begins, when it ends (0: the service doesn't say), and what it is ("" where it doesn't say). */
    static final class Stream implements java.io.Serializable {
        final long at, end;
        final String title, category, picture;

        Stream(long at, long end, String title, String category, String picture) {
            this.at = at;
            this.end = end > at ? end : 0;
            this.title = title;
            this.category = category;
            this.picture = picture;
        }

        /** When it's over; without an end, when it's too late to be expected. */
        long over() {
            return end > 0 ? end : at + LATE_MS;
        }

        /** Still to come or going on. */
        boolean current(long now) {
            return at > 0 && over() > now && at < now + AHEAD_MS;
        }

        /** The same, and one without an end that did begin ({@code begun}) may still be on. */
        private boolean listed(long now, long begun) {
            return current(now) || end == 0 && at == begun && at > now - LONGEST_MS;
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof Stream)) return false;
            Stream s = (Stream) o;
            return at == s.at && end == s.end && title.equals(s.title) && category.equals(s.category) && picture.equals(s.picture);
        }

        @Override public int hashCode() {
            return Long.hashCode(at) * 31 + title.hashCode();
        }
    }

    /**
     * A channel's planned streams, soonest first; when its schedule was asked for (0: it comes with the live check);
     * and when the latest of them that has begun was planned for (0: none), so it isn't expected again once it's over.
     */
    static final class Plan {
        final List<Stream> streams;
        final long askedAt, begun;

        Plan(List<Stream> streams, long askedAt, long begun) {
            this.streams = streams;
            this.askedAt = askedAt;
            this.begun = begun;
        }

        /**
         * {@link #begun} if what this live channel shows can be that stream: without an end it's over once the channel
         * went live anew, later than any stream begins for its planned time.
         */
        private long begunBy(Channel c) {
            for (Stream s : streams) if (s.at == begun && s.end == 0 && c.liveStartedAt > begun + LATE_MS) return 0;
            return begun;
        }

        private boolean sameStreams(Plan other) {
            return other == null ? streams.isEmpty() : begun == other.begun && streams.equals(other.streams);
        }
    }

    private static Map<String, Plan> plans;
    private static boolean asking;
    /** The schedules are asked for at the next check, however lately they were (Refresh in the Guide). */
    private static boolean askAll;
    private static final List<Runnable> whenAsked = new ArrayList<>();
    /** Goes up each time a planned stream changed, for a screen that reads its rows only when something did. */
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
        long now = System.currentTimeMillis(), next = 0;
        for (Stream s : streams(c, now)) next = sooner(next, s.at, now);
        return next;
    }

    /** The same for a channel that may be live: then the first one after what is on now. */
    static long nextAfterNow(Channel c) {
        if (!c.live) return next(c);
        long now = System.currentTimeMillis(), on = on(c), next = 0;
        for (Stream s : streams(c, now)) if (s.at > now && s.at != on) next = sooner(next, s.at, now);
        return next;
    }

    /** This channel's planned streams still to come or going on, soonest first. One it already ended isn't. */
    static List<Stream> streams(Channel c, long now) {
        List<Stream> out = new ArrayList<>();
        Plan p;
        synchronized (Planned.class) {
            p = load().get(LiveState.key(c));
        }
        if (p == null) return c.planned == null ? out : tidy(c.planned, now, 0); // not a channel you follow
        for (Stream s : p.streams) if (c.live ? s.listed(now, p.begunBy(c)) : s.current(now) && s.at > p.begun) out.add(s);
        return out;
    }

    /** When the planned stream this live channel is showing was planned for; 0 when it's live with something else. */
    static long on(Channel c) {
        if (!c.live) return 0;
        synchronized (Planned.class) {
            Plan p = load().get(LiveState.key(c));
            return p == null ? 0 : p.begunBy(c);
        }
    }

    /**
     * Of a live channel's planned streams (soonest first), when the one that's on was planned for; 0 when none was for
     * about now. One to come counts only if the channel went live for it: not while the one before runs over
     * ({@code liveSince} 0: not known).
     */
    static long begun(List<Stream> streams, long liveSince, long now) {
        long begun = 0;
        for (Stream s : streams) {
            if (!s.current(now) || s.at > now + LATE_MS) continue;
            if (s.at <= now || begun == 0 && (liveSince <= 0 || liveSince > s.at - LATE_MS)) begun = s.at;
        }
        return begun;
    }

    /** A service's answer as it's kept: soonest first, one for each time, without those that are over. */
    static List<Stream> tidy(List<Stream> got, long now, long begun) {
        java.util.TreeMap<Long, Stream> by = new java.util.TreeMap<>();
        for (Stream s : got) if (s.listed(now, begun)) by.putIfAbsent(s.at, s);
        List<Stream> out = new ArrayList<>(by.values());
        return out.size() > MOST ? new ArrayList<>(out.subList(0, MOST)) : out;
    }

    /**
     * What's kept after a live check that answered with {@code checked} about the channels in {@code wanted}
     * ({@code only}: of that service). A channel without an answer keeps its plan; one that's live has begun the
     * stream planned for about now. One not in {@code wanted} goes; a schedule that was asked for on its own only when
     * it's due again, as another screen's check may want it.
     */
    static Map<String, Plan> after(Map<String, Plan> before, Map<String, Channel> checked, Set<String> wanted, Service only, long now) {
        Map<String, Plan> out = new HashMap<>(before);
        String prefix = only == null ? "" : only.name().toLowerCase(java.util.Locale.ROOT) + ":";
        out.entrySet().removeIf(e -> e.getKey().startsWith(prefix) && !wanted.contains(e.getKey()) && due(e.getValue(), now));
        for (Map.Entry<String, Channel> e : checked.entrySet()) {
            Channel c = e.getValue();
            Plan p = out.get(e.getKey());
            if (p == null) p = NONE;
            List<Stream> streams = p.streams;
            long begun = p.begun;
            if (c.planned != null) {
                // This answer leaves out a stream once it has begun: of those known before, the one that's gone is on.
                List<Stream> left = new ArrayList<>(p.streams);
                for (Stream s : c.planned) left.removeIf(l -> l.at == s.at);
                if (c.live) begun = Math.max(begun, begun(left, c.liveStartedAt, now));
                List<Stream> got = new ArrayList<>(c.planned);
                if (c.live) for (Stream s : left) if (s.at == begun) got.add(s);
                streams = tidy(got, now, begun);
            } else if (c.live && p.askedAt > 0) { // not asked for on its own: an older answer, without the plans it came with
                begun = Math.max(begun, begun(streams, c.liveStartedAt, now));
            }
            if (streams.isEmpty() && p.askedAt == 0) out.remove(e.getKey());
            else out.put(e.getKey(), new Plan(streams, p.askedAt, begun));
        }
        return out;
    }

    /** Whether a schedule that's asked for on its own should be asked for (again). */
    static boolean due(Plan p, long now) {
        if (p == null || p.askedAt <= 0 || p.askedAt > now || now - p.askedAt >= ASK_MS) return true;
        if (p.streams.isEmpty()) return false;
        long last = p.streams.get(p.streams.size() - 1).at;
        return last < now - LATE_MS && p.askedAt < last + LATE_MS; // that was the last one known: the next
    }

    /** After a live check that asked the services, on its thread. */
    static void checked(Map<String, Channel> channels, Map<Service, List<Store.Followed>> by, Service only) {
        long now = System.currentTimeMillis();
        Set<String> wanted = new java.util.HashSet<>();
        for (List<Store.Followed> l : by.values()) for (Store.Followed f : l) wanted.add(LiveState.key(f));
        synchronized (Planned.class) {
            keep(after(load(), channels, wanted, only, now));
        }
        askDue(channels, by);
    }

    /**
     * Asks for the schedules that are due. All there is to do after a saved check: whoever made it kept its plans, for
     * the channels it asked about, which may be more than these (home's are, by the ones watched lately).
     */
    static void askDue(Map<String, Channel> channels, Map<Service, List<Store.Followed>> by) {
        long now = System.currentTimeMillis();
        Map<Service, List<Store.Followed>> ask = new EnumMap<>(Service.class);
        synchronized (Planned.class) {
            load();
            if (asking) return;
            boolean all = askAll;
            askAll = false;
            for (Map.Entry<Service, List<Store.Followed>> e : by.entrySet()) {
                if (!Provider.of(e.getKey()).hasSchedules()) continue;
                List<Store.Followed> l = new ArrayList<>();
                for (Store.Followed f : e.getValue()) if (all || due(plans.get(LiveState.key(f)), now)) l.add(f);
                if (!l.isEmpty()) ask.put(e.getKey(), l);
            }
            if (ask.isEmpty()) return;
            asking = true;
        }
        Workers.run(() -> {
            try {
                boolean changed = false;
                for (Map.Entry<Service, List<Store.Followed>> e : ask.entrySet()) {
                    Map<String, List<Stream>> got = null;
                    try {
                        got = Provider.of(e.getKey()).schedules(e.getValue());
                    } catch (Exception ignored) { // asked again in a while
                    }
                    synchronized (Planned.class) {
                        changed |= keep(answered(load(), e.getValue(), got, channels, System.currentTimeMillis()));
                    }
                }
                if (changed) Screens.changed();
            } finally {
                List<Runnable> waiting;
                synchronized (Planned.class) {
                    asking = false;
                    waiting = new ArrayList<>(whenAsked);
                    whenAsked.clear();
                }
                for (Runnable r : waiting) r.run();
            }
        });
    }

    static synchronized void askAgain() {
        askAll = true;
    }

    /** Runs this once no schedule is being asked for: at once, or on the asking thread. */
    static void whenAsked(Runnable then) {
        synchronized (Planned.class) {
            if (asking) {
                whenAsked.add(then);
                return;
            }
        }
        then.run();
    }

    /**
     * What's kept once schedules came in ({@code got}: channel id → its planned streams; one missing, or null: no answer).
     * {@code checked}: the live check they were asked for after; a channel live in it may be on with one of them already.
     */
    static Map<String, Plan> answered(Map<String, Plan> before, List<Store.Followed> asked, Map<String, List<Stream>> got, Map<String, Channel> checked, long now) {
        Map<String, Plan> out = new HashMap<>(before);
        for (Store.Followed f : asked) {
            String k = LiveState.key(f);
            List<Stream> streams = got == null ? null : got.get(f.id);
            Plan p = before.getOrDefault(k, NONE);
            if (streams == null) {
                out.put(k, new Plan(p.streams, now - ASK_MS + AGAIN_MS, p.begun));
                continue;
            }
            Channel c = checked.get(k);
            long begun = c != null && c.live ? Math.max(p.begun, begun(tidy(streams, now, 0), c.liveStartedAt, now)) : p.begun;
            out.put(k, new Plan(tidy(withBegun(streams, p), now, begun), now, begun));
        }
        return out;
    }

    /** A schedule may list a stream without an end only until it begins: it stays listed while it may be on. */
    private static List<Stream> withBegun(List<Stream> got, Plan p) {
        List<Stream> out = new ArrayList<>(got);
        for (Stream s : p.streams) if (s.at == p.begun) out.add(s); // the same time again: the new answer's is kept
        return out;
    }

    private static final Plan NONE = new Plan(java.util.Collections.emptyList(), 0, 0);

    /** Keeps and saves these if they differ; true when a planned stream did (what screens show). */
    private static boolean keep(Map<String, Plan> now) {
        boolean times = false, any = plans.size() != now.size();
        for (Map.Entry<String, Plan> e : now.entrySet()) {
            Plan was = plans.get(e.getKey());
            times |= !e.getValue().sameStreams(was);
            any |= was == null || was.askedAt != e.getValue().askedAt;
        }
        for (Map.Entry<String, Plan> e : plans.entrySet()) times |= !e.getValue().streams.isEmpty() && !now.containsKey(e.getKey());
        if (!times && !any) return false;
        plans = now;
        if (times) changes++;
        if (Provider.app != null) prefs().edit().putString("plans", toJson(now)).apply();
        return times;
    }

    static String toJson(Map<String, Plan> plans) {
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, Plan> e : plans.entrySet()) {
                Plan p = e.getValue();
                JSONArray streams = new JSONArray();
                for (Stream s : p.streams) streams.put(new JSONArray().put(s.at).put(s.end).put(s.title).put(s.category).put(s.picture));
                o.put(e.getKey(), new JSONObject().put("asked", p.askedAt).put("begun", p.begun).put("streams", streams));
            }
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
                JSONObject p = o.optJSONObject(k); // until 1.5.7 only the next time was kept: asked for again
                JSONArray a = p == null ? null : p.optJSONArray("streams");
                if (a == null) continue;
                List<Stream> streams = new ArrayList<>();
                for (int i = 0; i < a.length(); i++) {
                    JSONArray f = a.optJSONArray(i);
                    if (f != null) streams.add(new Stream(f.optLong(0), f.optLong(1), f.optString(2), f.optString(3), f.optString(4)));
                }
                out.put(k, new Plan(streams, p.optLong("asked"), p.optLong("begun")));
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

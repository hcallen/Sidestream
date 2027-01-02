package app.rewind;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;

/**
 * Who was live at the last check, kept between launches: the home screen opens with it straight away (and says
 * when it was checked) while a fresh check runs, and the home screen and live pop-ups share one check instead of
 * each asking every service. Only live channels are kept; any other channel counts as offline.
 */
final class LiveState {
    private static final String PREFS = "livestate";
    private static Map<String, Channel> live;
    private static long at;
    /** The channels the last check got an answer about (live or not): it says nothing about any other. */
    private static Set<String> answered = new HashSet<>();
    /**
     * The day ({@link #day}) each channel was last found live by a check, by key: so the clean-up of inactive
     * channels ({@link Inactive}) never lists a streamer whose service keeps none of their past streams.
     */
    private static Map<String, Integer> seen = new HashMap<>();
    /** A day that long ago is past every "Inactive after" choice: forgotten. */
    static final int SEEN_DAYS = 400;
    static final long DAY_MS = 86_400_000L;

    private LiveState() {
    }

    /** The last check: its live channels by lower-case key, and when it finished. */
    static final class Snapshot {
        final Map<String, Channel> live;
        final long at;
        private final Set<String> answered;

        Snapshot(Map<String, Channel> live, long at, Set<String> answered) {
            this.live = live;
            this.at = at;
            this.answered = answered;
        }

        /**
         * Whether it answers for all these channels: not for one followed (or whose service was turned on) since,
         * nor for one whose service didn't answer in time; those would be taken as offline.
         */
        boolean covers(java.util.Collection<String> keys) {
            return answered.containsAll(keys);
        }

        /** The services that answered for none of these channels: whether anyone is live there isn't known. */
        Set<Service> silent(java.util.Collection<Store.Followed> channels) {
            Set<Service> out = EnumSet.noneOf(Service.class), heard = EnumSet.noneOf(Service.class);
            for (Store.Followed f : channels) (answered.contains(key(f)) ? heard : out).add(f.service);
            out.removeAll(heard);
            return out;
        }

        /** When this channel was looked at; 0 when its service didn't answer. */
        long answeredAt(Channel c) {
            return answered.contains(key(c)) ? at : 0;
        }

        long age() {
            return System.currentTimeMillis() - at;
        }
    }

    /** Whether who's live should be checked again, as Home decides: the last check is older than {@link #freshMs}, or there's none. */
    static synchronized boolean due() {
        load();
        return due(at, System.currentTimeMillis(), freshMs());
    }

    /** {@link #due()} for a check that finished at {@code at} (0: none; after {@code now}: the clock went back). */
    static boolean due(long at, long now, long freshMs) {
        return at <= 0 || at > now || now - at >= freshMs;
    }

    /** A copy of the last check, or null when there hasn't been one. */
    static synchronized Snapshot read() {
        return newerThan(0);
    }

    /** Who was live at the last check, by lower-case key: nobody when there's none to go by (a first run, or the TV's clock is behind it). */
    static Map<String, Channel> liveNow() {
        Snapshot last = read();
        return last == null ? new HashMap<>() : last.live;
    }

    /**
     * The followed channels the last check that asked about them was told don't exist (their service answered "not
     * found": banned, deleted or renamed), by key. One is taken out again as soon as a check finds it.
     */
    static synchronized Set<String> gone() {
        load();
        return new HashSet<>(gone);
    }

    private static final Set<String> gone = new HashSet<>();

    /**
     * Notes in {@code gone} what a check was told: a channel answered as not found goes in, one answered as there
     * comes out, one not answered stays as it was. A check of everything ({@code wanted} non-null: the keys asked
     * about) also drops the ones not followed any more. True only when that changed something, so it's saved only then.
     */
    static boolean goneAfter(Set<String> gone, Map<String, Channel> checked, Set<String> wanted) {
        boolean changed = wanted != null && gone.retainAll(wanted);
        for (Map.Entry<String, Channel> e : checked.entrySet()) {
            if (e.getValue() == null) continue;
            changed |= e.getValue().gone ? gone.add(e.getKey()) : gone.remove(e.getKey());
        }
        return changed;
    }

    /** When the last check of everything finished (0: none to go by): for asking "is there a newer one?" without a copy of who's live. */
    static synchronized long checkedAt() {
        load();
        return at > System.currentTimeMillis() ? 0 : at;
    }

    /** Skip copying every live channel when the caller already has this snapshot. */
    static synchronized Snapshot newerThan(long seen) {
        load();
        if (at <= seen || at > System.currentTimeMillis()) return null;
        Map<String, Channel> copy = new HashMap<>();
        for (Map.Entry<String, Channel> e : live.entrySet()) copy.put(e.getKey(), e.getValue().copy());
        return new Snapshot(copy, at, new HashSet<>(answered));
    }

    // ---------------- the check ----------------

    /** How a channel is named in every map here. */
    static String key(Store.Followed f) {
        return f.key().toLowerCase(Locale.ROOT);
    }

    static String key(Channel c) {
        return c.key().toLowerCase(Locale.ROOT);
    }

    /** The same key for a service's channel id. */
    static String key(Service s, String id) {
        return Channel.key(s, id).toLowerCase(Locale.ROOT);
    }

    /** How old the last check may be for a screen to use it instead of asking again: a little under the time between checks. */
    static long freshMs() {
        return Store.liveCheckSec() * 1000L - 10_000;
    }

    /** One service's answer about the channels it was asked about (Provider.refresh). */
    interface Source {
        List<Channel> refresh(Service s, List<Store.Followed> channels) throws Exception;
    }

    /** Told (on the checking threads) as each service answers; {@code got} is null and {@code ms} -1 when it failed. */
    interface Each {
        void answered(Service s, List<Channel> got, long ms);
    }

    /** What a check found. */
    static final class Result {
        /** Every channel a service answered about, live or not, by key. From a saved check: its live ones only. */
        final Map<String, Channel> channels = new HashMap<>();
        /** The channels asked about that nothing is known of this time (their service failed or left them out). */
        final Set<String> unknown = new HashSet<>();
        /** Services that failed or didn't answer in time. */
        final Set<Service> failed = EnumSet.noneOf(Service.class);
        /**
         * A service said something about a channel, or there was none to ask: there is something new to show. Without a
         * network some services come back with nothing at all instead of failing: no answer either.
         */
        boolean answered;
        /** Stopped before the answers were in (the screen closed): nothing to use. */
        boolean interrupted;
        /** The last check's answer, not one asked for now. */
        boolean saved;
        /** When it was saved as the last check; 0 when it wasn't. */
        long at;
        /**
         * Not null when the time limit ran out waiting for a check on its way: this is then an older answer (or none),
         * not one as fresh as was asked for, and this completes when that check ends, to ask again then for its answer.
         */
        java.util.concurrent.CompletableFuture<Void> pending;

        List<Channel> live() {
            List<Channel> out = new ArrayList<>();
            for (Channel c : channels.values()) if (c.live) out.add(c);
            return out;
        }

        /** The live ones to list: a channel nothing is known of this time stays as the saved check had it ({@link #over}), so a service that fails doesn't empty the list. */
        List<Channel> liveToShow() {
            List<Channel> out = new ArrayList<>();
            for (Channel c : over(null).values()) if (c.live) out.add(c);
            return out;
        }

        /**
         * The keys live now, given the ones live before: a channel nothing is known of this time stays as it was,
         * so a failed request neither ends its stream nor announces it again.
         */
        Set<String> liveKeys(Set<String> before) {
            Set<String> out = new HashSet<>();
            for (Map.Entry<String, Channel> e : channels.entrySet()) if (e.getValue().live) out.add(e.getKey());
            if (before != null) for (String k : before) if (unknown.contains(k)) out.add(k);
            return out;
        }

        /**
         * Every channel to show: the answers, and for channels nothing is known of this time, what was shown before;
         * {@code before} null (nothing shown yet, e.g. home opening after a saved check too old to show at once):
         * what the saved check said, as {@link #save} keeps it for them.
         */
        Map<String, Channel> over(Map<String, Channel> before) {
            if (before == null && !unknown.isEmpty()) {
                Snapshot saved = read();
                if (saved != null) before = saved.live;
            }
            Map<String, Channel> out = new HashMap<>(channels);
            if (before != null) for (String k : unknown) if (before.get(k) != null) out.put(k, before.get(k));
            return out;
        }
    }

    /** The channels by service, leaving out services that can't be asked now (and, with {@code only}, every other one). */
    static Map<Service, List<Store.Followed>> byService(List<Store.Followed> channels, Service only, java.util.function.Predicate<Service> usable) {
        Map<Service, List<Store.Followed>> by = new EnumMap<>(Service.class);
        for (Store.Followed f : channels) {
            if ((only != null && f.service != only) || !usable.test(f.service)) continue;
            List<Store.Followed> l = by.get(f.service);
            if (l == null) by.put(f.service, l = new ArrayList<>());
            l.add(f);
        }
        return by;
    }

    /**
     * Asks every service at once about its channels and waits for the answers; with {@code withinMs} over 0, no
     * longer than that for all of them. A service that fails doesn't hide the others.
     */
    static Result ask(Map<Service, List<Store.Followed>> by, Source source, long withinMs, Each each) {
        return ask(by, source, withinMs, each, null);
    }

    /** The same, with {@code progress} told how many of the channels are done with, as it goes, and 0 of 0 at the end. */
    static Result ask(Map<Service, List<Store.Followed>> by, Source source, long withinMs, Each each, Inactive.Progress progress) {
        Result r = new Result();
        r.answered = by.isEmpty();
        List<Service> services = new ArrayList<>(by.keySet());
        Workers.Batch batch = Workers.checks(); // not behind other fetches: each service gets all of its time
        Count count = progress == null ? null : new Count(by, progress, System::currentTimeMillis);
        try {
            List<Future<List<Channel>>> asks = new ArrayList<>();
            for (Service s : services) {
                asks.add(batch.submit(() -> {
                    long t0 = System.nanoTime();
                    List<Channel> got = null;
                    try {
                        if (count == null) return got = source.refresh(s, by.get(s));
                        return got = Workers.counting(() -> count.looked(s), () -> source.refresh(s, by.get(s)));
                    } finally {
                        if (count != null) count.answered(s);
                        if (each != null) each.answered(s, got, got == null ? -1 : (System.nanoTime() - t0) / 1_000_000);
                    }
                }));
            }
            r.interrupted = !Workers.inTurn(asks, withinMs, (i, got) -> {
                if (got == null) {
                    r.failed.add(services.get(i));
                    return;
                }
                r.answered = true;
                for (Channel c : got) if (c != null) r.channels.put(key(c), c);
            });
        } finally {
            batch.shutdownNow();
            if (count != null) count.over(); // also when given up on: a service answering after this says nothing more
        }
        for (List<Store.Followed> l : by.values()) for (Store.Followed f : l) if (!r.channels.containsKey(key(f))) r.unknown.add(key(f));
        if (r.channels.isEmpty() && !r.unknown.isEmpty()) r.answered = false;
        return r;
    }

    /**
     * Who's live among these channels: the one check every screen shares (home, the live pop-ups, Search,
     * multi-view, what to watch when a stream ends). A check no older than {@code maxAgeMs} is used as it is;
     * otherwise every usable service is asked, and the answer saved for the others. {@code only}: just that service.
     */
    static Result check(List<Store.Followed> channels, Service only, long maxAgeMs, long withinMs, Each each) {
        Result r = check(channels, only, maxAgeMs, withinMs, each, (s, l) -> Provider.of(s).refresh(l), Provider::usable, only == null ? LiveState::onPills : null);
        if (!r.interrupted && r.answered) plans(r, byService(channels, only, Provider::usable), only);
        return r;
    }

    /** The same, asking {@code source} about the services {@code usable} allows. */
    static Result check(List<Store.Followed> channels, Service only, long maxAgeMs, long withinMs, Each each,
                        Source source, java.util.function.Predicate<Service> usable) {
        return check(channels, only, maxAgeMs, withinMs, each, source, usable, null);
    }

    /** What a check's answer means for the planned streams. A saved one says nothing new of them. */
    static void plans(Result r, Map<Service, List<Store.Followed>> by, Service only) {
        if (r.saved) Planned.askDue(r.channels, by);
        else Planned.checked(r.channels, by, only);
    }

    /** {@code progress}: makes who is told how far the asking is, only when this call is the one that asks (see {@link #ask}). */
    static Result check(List<Store.Followed> channels, Service only, long maxAgeMs, long withinMs, Each each,
                        Source source, java.util.function.Predicate<Service> usable, java.util.function.Supplier<Inactive.Progress> progress) {
        Map<Service, List<Store.Followed>> by = byService(channels, only, usable);
        Set<String> wanted = new HashSet<>();
        for (List<Store.Followed> l : by.values()) for (Store.Followed f : l) wanted.add(key(f));
        Result kept = maxAgeMs > 0 ? saved(wanted, System.currentTimeMillis() - maxAgeMs + 1) : null;
        if (kept != null) return kept;
        // A single service's check isn't saved as the last check (see save): nothing to share.
        if (only != null) return askAndSave(by, wanted, null, only, source, withinMs, each, progress);
        // A check of these channels (or more) already on its way: its answer, rather than asking every service again.
        // One that shows each service as it answers (home) always asks for itself. A time limit covers the wait and
        // the asking together.
        long until = withinMs > 0 ? System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(withinMs) : 0;
        while (true) {
            Running other = null, mine = null;
            synchronized (RUNNING) {
                if (each == null) for (Running r : RUNNING) if (r.wanted.containsAll(wanted)) other = r;
                if (other == null) RUNNING.add(mine = new Running(wanted));
            }
            if (other == null) {
                long left = withinMs > 0 ? leftMs(until) : 0;
                if (withinMs > 0 && left <= 0) { // its time went on waiting for one that didn't answer for all of these
                    done(mine);
                    return timedOut(wanted, maxAgeMs, null);
                }
                return askAndSave(by, wanted, mine, null, source, left, each, progress);
            }
            try {
                if (withinMs > 0) other.done.get(Math.max(1, leftMs(until)), java.util.concurrent.TimeUnit.MILLISECONDS);
                else other.done.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Result r = new Result();
                r.interrupted = true;
                return r;
            } catch (java.util.concurrent.ExecutionException e) {
                // asked below
            } catch (java.util.concurrent.TimeoutException e) {
                // Out of time: the last saved answer, rather than waiting all over again; marked as such.
                return timedOut(wanted, maxAgeMs, other.done);
            }
            kept = saved(wanted, other.startedAt); // what it found
            if (kept != null) return kept;
            // It didn't answer for all of these: through the sharing again, so one asking meanwhile shares this one.
        }
    }

    /** The time left until {@code until} (a nanoTime), in ms. */
    private static long leftMs(long until) {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime());
    }

    /**
     * For one whose time ran out: the saved answer when it is new enough after all (the check just finished), else the
     * last one of any age (or none) marked as {@link Result#pending} on {@code running}.
     */
    private static Result timedOut(Set<String> wanted, long maxAgeMs, java.util.concurrent.CompletableFuture<Void> running) {
        Result fresh = maxAgeMs > 0 ? saved(wanted, System.currentTimeMillis() - maxAgeMs + 1) : null;
        if (fresh != null) return fresh;
        Result r = saved(wanted, 0);
        if (r == null) {
            r = new Result();
            r.unknown.addAll(wanted);
        }
        r.pending = running != null ? running : java.util.concurrent.CompletableFuture.completedFuture(null);
        return r;
    }

    /** A check on its way: what it asks about, when it began, and done when it's over. */
    private static final class Running {
        final Set<String> wanted;
        final long startedAt = System.currentTimeMillis();
        final java.util.concurrent.CompletableFuture<Void> done = new java.util.concurrent.CompletableFuture<>();

        Running(Set<String> wanted) {
            this.wanted = wanted;
        }
    }

    /**
     * How far a check is: the channels done with so far, of those asked about. A service that asks about its channels
     * one by one counts each as it's looked at; one that asks about them together counts them all when it answers.
     */
    static final class Count {
        private final Map<Service, Integer> size = new java.util.EnumMap<>(Service.class);
        private final Map<Service, java.util.concurrent.atomic.AtomicInteger> done = new java.util.EnumMap<>(Service.class);
        private final Inactive.Tally tally;
        private final Inactive.Progress to;
        private volatile boolean over;

        Count(Map<Service, List<Store.Followed>> by, Inactive.Progress to, java.util.function.LongSupplier clock) {
            int total = 0;
            for (Map.Entry<Service, List<Store.Followed>> e : by.entrySet()) {
                size.put(e.getKey(), e.getValue().size());
                done.put(e.getKey(), new java.util.concurrent.atomic.AtomicInteger());
                total += e.getValue().size();
            }
            this.to = to;
            tally = new Inactive.Tally(to, clock);
            tally.begin(total);
        }

        /**
         * One more of a service's channels looked at. Some are looked at twice (YouTube: the channel, then its stream's
         * page), so a service's last channel counts only with its answer.
         */
        void looked(Service s) {
            int most = Math.max(0, size.get(s) - 1);
            done.get(s).updateAndGet(n -> Math.min(n + 1, most));
            said();
        }

        /** The service answered, or failed: its channels are done with. */
        void answered(Service s) {
            done.get(s).set(size.get(s));
            said();
        }

        private void said() {
            if (over) return;
            int sum = 0;
            for (java.util.concurrent.atomic.AtomicInteger n : done.values()) sum += n.get();
            tally.reached(sum);
        }

        /** The check is over, finished or given up on: nothing is counted any more (0 of 0). */
        void over() {
            over = true;
            to.at(0, 0);
        }
    }

    /** "12 of 207 channels". */
    static String count(int done, int total) {
        return I18n.f("%d of %d channels", done, total);
    }

    /** "38%": the line under a message saying how far a check is, on the TV and the page alike (owner, 2026-12-31). 100% only when all are done. */
    static String percent(int done, int total) {
        return (total <= 0 ? 0 : (int) (100L * Math.min(done, total) / total)) + "%";
    }

    /**
     * What the line under "Checking who's live…" says as a check's channels and its categories are counted: one
     * percentage for both (owner, 2026-12-31). They are asked side by side, so each is half of it, however few
     * categories there are; whichever finish first stay counted until the others are done too. It never goes back.
     */
    static final class Counted {
        /** The channels as last counted ({done, total}), kept while the categories still answer; null: none are counted. */
        private int[] channels;
        /** That count is over, whoever didn't answer: all of it, until the categories are done too. */
        private boolean channelsDone;
        private boolean channelsOver = true;
        /** A check that counts channels has begun and hasn't counted any yet: {@link #channelsComing}. */
        private boolean coming;
        /** The categories as last counted in this check ({done, total}), kept beside the channels until their count is over too; null: none were. */
        private int[] cats;
        /** The highest percentage this check has said. */
        private int said;
        /** After {@link #categories}: everything the line counted is over (it stays only while the pills still show). */
        boolean ended;

        /**
         * The channels were counted ({@code at}: {done, total}), or their count is over (null); {@code cats}: how far
         * the categories are ({@link CategoryLive#progress}). The line to say; null once the channels' count is over.
         */
        String channels(int[] at, int[] cats) {
            // Another check counts now: a new one has begun, or the newest ended and an older one carries on saying.
            if (at != null && (at[0] == 0 && coming || channels != null && (channelsDone || at[0] < channels[0] || at[1] != channels[1]))) {
                said = 0;
                if (!coming) this.cats = null; // those were the other check's; its own, if any, come below
            }
            if (at != null) coming = false; // that check is counting now
            channelsOver = at == null && !coming; // an earlier check's end isn't the end of the one about to count
            if (cats[1] > 0) this.cats = cats; // still answering; all answered: as they were last counted, to the end
            if (at != null) {
                channels = at;
                channelsDone = false;
                return line();
            }
            if (coming) { // an earlier check's end: its count goes, and this check's is still to come
                channels = null;
                said = 0;
                return null;
            }
            if (cats[1] == 0) { // no categories still to answer: nothing more is said
                over();
            } else channelsDone = channels != null;
            return null;
        }

        private void over() {
            channels = cats = null;
            channelsDone = false;
            said = 0;
        }

        private String line() {
            int parts = (channels != null || coming ? 1 : 0) + (cats != null ? 1 : 0);
            if (parts == 0) return null;
            double sum = (channels == null ? 0 : channelsDone ? 1 : part(channels)) + (cats == null ? 0 : part(cats));
            said = Math.max(said, (int) (100 * sum / parts + 1e-6));
            return percent(said, 100);
        }

        private static double part(int[] at) {
            return Math.min(at[0], at[1]) / (double) at[1];
        }

        /**
         * A check has begun that counts channels too, though none is counted yet: the categories' count isn't over
         * before theirs, even when every category answers first (the first check after opening: owner, 2026-12-24).
         */
        void channelsComing() {
            coming = true;
            channelsOver = false;
        }

        /** {@code done} of {@code total} categories have answered (as their part begins: none): the line to say. */
        String categories(int done, int total) {
            cats = total > 0 ? new int[]{done, total} : null;
            String line = line();
            ended = done >= total && channelsOver;
            if (ended) over();
            return line;
        }
    }

    private static final Counted COUNTED = new Counted();

    /** A check counted its channels ({done, total}), or their count is over (null). Main thread. */
    private static void channelsCounted(int[] at) {
        String line = COUNTED.channels(at, CategoryLive.progress());
        if (line == null) ProgressPill.detailOver(I18n.t("Checking who's live…"));
        else ProgressPill.detail(I18n.t("Checking who's live…"), line);
    }

    /** A check that counts channels as well as categories has begun: {@link Counted#channelsComing}. Main thread. */
    static void channelsComing() {
        COUNTED.channelsComing();
    }

    /** That check has its answer: one it didn't have to count for (another check's, almost done) leaves nothing to wait for. Main thread. */
    static void channelsCame() {
        if (!COUNTED.coming) return;
        COUNTED.coming = false;
        channelsCounted(null);
    }

    /**
     * The categories' part of a check: {@code done} of {@code total} have answered (as it begins: none). The line
     * says so after the channels, or alone when none are counted; once the last has answered and the channels' count
     * is over, the line goes with the pills. Main thread.
     */
    static void categoriesCounted(int done, int total) {
        ProgressPill.detail(I18n.t("Checking who's live…"), COUNTED.categories(done, total));
        if (COUNTED.ended) ProgressPill.detailOver(I18n.t("Checking who's live…"));
    }

    /**
     * Which of the checks running at once says how far it is: the newest. When it ends while an older one is still
     * running, that one carries on saying (the count mustn't stop, or end, in the middle of a check).
     */
    static final class Voices {
        private final List<Object> open = new ArrayList<>();

        synchronized Object begin() {
            Object mine = new Object();
            open.add(mine);
            return mine;
        }

        synchronized boolean speaks(Object mine) {
            return !open.isEmpty() && open.get(open.size() - 1) == mine;
        }

        /** {@code mine} is over; true when no other check is still running (what they counted is over too). */
        synchronized boolean end(Object mine) {
            open.remove(mine);
            return open.isEmpty();
        }

        /**
         * A check begins that tells {@code say} how far it is while it's the one that speaks, and 0 of 0 once the last of
         * them is over. Said while no other can begin, speak or end: words on their way can't come after the end.
         */
        Inactive.Progress begin(Inactive.Progress say) {
            Object mine = begin();
            return (done, total) -> {
                synchronized (this) {
                    if (total <= 0 ? end(mine) : speaks(mine)) say.at(done, total);
                }
            };
        }
    }

    private static final Voices VOICES = new Voices();

    /**
     * Under "Checking who's live…", on every pill showing it: how far the check is. Once every channel is looked at the
     * line stays ("100%") for as long as a pill still says the message (owner, 2026-12-22: the pill
     * mustn't end without its count), and goes with it.
     */
    private static Inactive.Progress onPills() {
        return VOICES.begin((done, total) -> {
            int[] at = total <= 0 ? null : new int[]{Math.min(done, total), total};
            App.MAIN.post(() -> channelsCounted(at));
        });
    }

    /** Checks of every service running now. */
    private static final List<Running> RUNNING = new ArrayList<>();

    /** The saved check's answer for these channels when it finished at {@code since} or later and covers them all; else null. */
    private static Result saved(Set<String> wanted, long since) {
        Snapshot snap = read();
        if (snap == null || snap.at < since || snap.age() < 0 || !snap.covers(wanted)) return null;
        Result r = new Result();
        r.answered = r.saved = true;
        r.at = snap.at;
        for (Map.Entry<String, Channel> e : snap.live.entrySet()) if (wanted.contains(e.getKey())) r.channels.put(e.getKey(), e.getValue());
        return r;
    }

    /** Asks and saves; {@code mine}: this check's place among the running ones, given up (and its waiters told) at the end. */
    private static Result askAndSave(Map<Service, List<Store.Followed>> by, Set<String> wanted, Running mine, Service only,
                                     Source source, long withinMs, Each each, java.util.function.Supplier<Inactive.Progress> progress) {
        try {
            Result r = ask(by, source, withinMs, each, progress == null ? null : progress.get());
            if (!r.interrupted && r.answered) {
                Set<String> failed = new HashSet<>();
                for (Service s : r.failed) for (Store.Followed f : by.get(s)) failed.add(key(f));
                r.at = save(r.channels, wanted, r.unknown, failed, only);
            }
            return r;
        } finally {
            done(mine);
        }
    }

    /** This check's place among the running ones given up, and its waiters told. */
    private static void done(Running mine) {
        if (mine == null) return;
        synchronized (RUNNING) {
            RUNNING.remove(mine);
        }
        mine.done.complete(null);
    }

    /**
     * What the saved map of live channels becomes after a check: `checked` holds every channel it got an answer
     * about (live or not), `wanted` every channel it asked about. Channels asked about but not answered keep what
     * the last check said; the ones no longer asked about (unfollowed, or their service turned off) are dropped.
     * {@code only}: the check was about that one service, so the others' channels are left alone.
     */
    static void merge(Map<String, Channel> live, Map<String, Channel> checked, Set<String> wanted, Service only) {
        live.entrySet().removeIf(e -> (only == null || e.getValue().service == only) && !wanted.contains(e.getKey()));
        for (Map.Entry<String, Channel> e : checked.entrySet()) {
            if (e.getValue() != null && e.getValue().live) live.put(e.getKey(), e.getValue().copy());
            else live.remove(e.getKey());
        }
    }

    /**
     * What home shows after adopting a check another screen made: of the `wanted` channels, the ones live in it
     * are shown live, and the ones home had as live but it doesn't are no longer. Everything else stays.
     */
    static Map<String, Channel> adopt(Map<String, Channel> shown, Map<String, Channel> liveNow, Set<String> wanted) {
        Map<String, Channel> m = shown == null ? new HashMap<>() : new HashMap<>(shown);
        for (String k : wanted) {
            Channel c = liveNow.get(k);
            if (c != null) m.put(k, c);
            else if (m.get(k) != null && m.get(k).live) m.remove(k); // live then, not now
        }
        return m;
    }

    /** A check just finished ({@link #merge}): saved for the next launch and for the other screens. Returns its time. */
    private static synchronized long save(Map<String, Channel> checked, Set<String> wanted, Set<String> unknown, Set<String> failed, Service only) {
        load();
        merge(live, checked, wanted, only);
        long now = System.currentTimeMillis();
        SharedPreferences.Editor e = prefs().edit();
        // Written only when somebody is live for the first time that day, not at every check.
        boolean newlySeen = seenAfter(seen, checked, day(now));
        if (newlySeen) e.putString(SEEN, new JSONObject(seen).toString()).remove(SEEN_UTC);
        boolean goneChanged = goneAfter(gone, checked, only == null ? wanted : null);
        if (goneChanged) e.putString("gone", new JSONArray(gone).toString());
        if (only == null) { // one service's check isn't a new check of everything: the others weren't asked
            at = now;
            answered = answeredAfter(wanted, unknown, failed, answered);
            JSONArray a = new JSONArray();
            for (Channel c : live.values()) a.put(toJson(c));
            e.putString("live", a.toString()).putLong("at", at).putString("answered", new JSONArray(answered).toString());
        }
        if (newlySeen || goneChanged || only == null) e.apply(); // one service's check with nobody new: nothing to write
        return only == null ? at : 0;
    }

    /** The calendar day of a moment where the TV is, in days since 1970: an evening stream counts for that evening, not for UTC's next day. */
    static int day(long at) {
        return (int) Math.floorDiv(at + java.util.TimeZone.getDefault().getOffset(at), DAY_MS);
    }

    /** The days channels were found live, by the TV's own calendar; and as they were kept until 2026.12.24, by UTC's. */
    private static final String SEEN = "seenDays", SEEN_UTC = "seen";

    /**
     * The {@link #day} for one of UTC's: the one it began on here. An evening in America was kept as the next day. One
     * too early is put right by what the channel's service says; one too late would count over it.
     */
    static int dayOfUtc(int day) {
        return day(day * DAY_MS);
    }

    /** The last moment of a {@link #day}. */
    static long endOf(int day) {
        long end = (day + 1) * DAY_MS - 1;
        java.util.TimeZone here = java.util.TimeZone.getDefault();
        return end - here.getOffset(end - here.getRawOffset());
    }

    /**
     * Notes in {@code seen} the channels a check found live on {@code day}, and forgets days over {@link #SEEN_DAYS}
     * old. True only when that changed something (the first time that day for a channel), so it's saved only then.
     */
    static boolean seenAfter(Map<String, Integer> seen, Map<String, Channel> checked, int day) {
        boolean changed = seen.values().removeIf(d -> day - d > SEEN_DAYS);
        for (Map.Entry<String, Channel> e : checked.entrySet()) {
            if (e.getValue() == null || !e.getValue().live) continue;
            Integer was = seen.put(e.getKey(), day);
            changed |= was == null || was != day;
        }
        return changed;
    }

    /** When each channel was last found live by a check, by key: the end of that day, so a day's doubt is in its favour. */
    static synchronized Map<String, Long> seenLive() {
        load();
        Map<String, Long> out = new HashMap<>();
        for (Map.Entry<String, Integer> e : seen.entrySet()) out.put(e.getKey(), endOf(e.getValue()));
        return out;
    }

    /**
     * The channels a saved check answers for, so other screens can use it instead of asking every service again:
     * those answered now, and those a service that did answer left out this time (YouTube's channels take turns, or
     * one page didn't load) while an earlier check answered for them, since they keep that answer ({@link #merge}).
     * A service that failed, or a channel never answered yet, makes the next screen ask.
     */
    static Set<String> answeredAfter(Set<String> wanted, Set<String> unknown, Set<String> failed, Set<String> before) {
        Set<String> out = new HashSet<>(wanted);
        for (String k : unknown) if (failed.contains(k) || !before.contains(k)) out.remove(k);
        return out;
    }

    /** Forgets what was read of the saved check, so it's read again (another TV's data, or a test's). */
    static synchronized void reload() {
        live = null;
        answered = new HashSet<>();
        seen = new HashMap<>();
        gone.clear();
    }

    private static void load() {
        if (live != null) return;
        live = new HashMap<>();
        if (Provider.app == null) return;
        SharedPreferences p = prefs();
        at = p.getLong("at", 0);
        try {
            JSONArray k = new JSONArray(p.getString("answered", "[]")); // none before 1.2: such a check is asked again
            for (int i = 0; i < k.length(); i++) answered.add(k.optString(i));
            JSONArray g = new JSONArray(p.getString("gone", "[]"));
            for (int i = 0; i < g.length(); i++) gone.add(g.optString(i));
            JSONArray a = new JSONArray(p.getString("live", "[]"));
            for (int i = 0; i < a.length(); i++) {
                Channel c = fromJson(a.optJSONObject(i));
                if (c != null) live.put(key(c), c);
            }
            boolean utc = !p.contains(SEEN);
            JSONObject days = new JSONObject(p.getString(utc ? SEEN_UTC : SEEN, "{}"));
            for (java.util.Iterator<String> it = days.keys(); it.hasNext(); ) {
                String key = it.next();
                seen.put(key, utc ? dayOfUtc(days.optInt(key)) : days.optInt(key));
            }
        } catch (JSONException e) {
            at = 0;
        }
    }

    private static SharedPreferences prefs() {
        return Provider.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static JSONObject toJson(Channel c) {
        JSONObject o = new JSONObject();
        try {
            o.put("s", c.service.name()).put("id", c.id).put("login", c.login).put("name", c.name).put("avatar", c.avatar)
                    .put("nid", c.numericId).put("title", c.liveTitle).put("cat", c.liveCategory).put("lang", c.language)
                    .put("viewers", c.viewers).put("thumb", c.liveThumb).put("started", c.liveStartedAt)
                    .put("play", c.playUrl).put("vid", c.liveVideoId);
        } catch (JSONException ignored) {
        }
        return o;
    }

    private static Channel fromJson(JSONObject o) {
        if (o == null) return null;
        Service s = Service.tryOf(o.optString("s"));
        if (s == null) return null;
        Channel c = new Channel();
        c.service = s;
        c.id = o.optString("id");
        c.login = o.optString("login");
        c.name = o.optString("name");
        c.avatar = o.optString("avatar");
        c.numericId = o.optLong("nid");
        c.live = true;
        c.liveTitle = o.optString("title");
        c.liveCategory = o.optString("cat");
        c.language = o.optString("lang");
        c.viewers = o.optLong("viewers");
        c.liveThumb = o.optString("thumb");
        c.liveStartedAt = o.optLong("started");
        c.playUrl = o.optString("play");
        c.liveVideoId = o.optString("vid");
        return c.id.isEmpty() ? null : c;
    }
}

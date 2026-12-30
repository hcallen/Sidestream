package app.rewind;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;

/**
 * Channels that don't stream: every one followed is asked about at each check of who's live, so fewer make it shorter.
 * <ul>
 * <li>Ones that have never streamed live, on the services that host videos too (YouTube, Rumble, Odysee: many
 * channels there only post videos). Adding and importing leave them out while "Only channels that have streamed
 * live" is on.</li>
 * <li>Ones that haven't streamed for a number of days ({@link #DAYS}): Settings ▶ Add channels ▶ Find inactive
 * channels lists the followed ones, to unfollow or keep.</li>
 * </ul>
 * A channel whose service couldn't say stays: only a clear answer counts.
 */
final class Inactive {
    private Inactive() {
    }

    /** How many channels a service is asked about together, where it's asked one channel at a time. */
    static final int AT_ONCE = 6;

    /** A service's answer for its channels' ids: the ones that don't stream ({@link Provider#neverStreamed}, or {@link #older} of {@link Provider#lastStreamed}). */
    interface Teller {
        Answer quiet(List<String> ids, IntConsumer answered) throws IOException;
    }

    /** What a service said of its channels: the ones that don't stream, and the ones it couldn't tell for. */
    static final class Answer {
        final Set<String> quiet;
        final Set<String> unknown;

        Answer(Set<String> quiet, Set<String> unknown) {
            this.quiet = quiet;
            this.unknown = unknown;
        }
    }

    /** What a check found: the channels that don't stream, and those that couldn't be told, each in the order asked. */
    static final class Found {
        final List<Channel> quiet = new ArrayList<>(), unknown = new ArrayList<>();
    }

    /** "Inactive after": days without a stream, {@link #NEVER} for only the ones that never streamed. */
    static final int NEVER = 0;
    static final int[] DAYS = {30, 60, 90, 180, 365, NEVER};
    static final int DEFAULT_DAYS = 90;

    /** The choice's name, not yet in the TV's language ("90 days" is put together there). */
    static String label(int days) {
        return days == NEVER ? I18n.t("Never streamed live") : days == 180 ? I18n.t("6 months") : days == 365 ? I18n.t("1 year") : I18n.days(days);
    }

    /** Whether "Posted videos count too" is a choice: not for "Never streamed live", which asks only whether a channel ever has. */
    static boolean videosOffered(int days) {
        return days != NEVER && SettingGates.offered("inactiveVideos");
    }

    /** What a clean-up found, as the TV's list and the page both say it: "Inactive (90 days): 15 channels", or that there are none. */
    static String said(int days, int found) {
        return found == 0 ? I18n.t("No inactive channels found.") : I18n.f("Inactive (%s): %s", label(days), I18n.channels(found));
    }

    /** The same choices for adding and importing ("Last streamed within"): there {@link #NEVER} is no limit, "Any time". */
    static String within(int days) {
        return days == NEVER ? I18n.t("Any time") : label(days);
    }

    /** The choice saved, or the usual one for a number that isn't a choice. */
    static int days(int saved) {
        return days(saved, DEFAULT_DAYS);
    }

    static int days(int saved, int otherwise) {
        for (int d : DAYS) if (d == saved) return d;
        return otherwise;
    }

    /** The channels whose last stream ({@link Provider#lastStreamed}: 0 for never) began before {@code cutoff}. */
    static Set<String> older(Map<String, Long> last, long cutoff) {
        Set<String> out = new HashSet<>();
        for (Map.Entry<String, Long> e : last.entrySet()) if (e.getValue() != null && e.getValue() < cutoff) out.add(e.getKey());
        return out;
    }

    /** When "inactive" begins for that many days, counted back from {@code now}. */
    static long cutoff(int days, long now) {
        return now - days * LiveState.DAY_MS;
    }

    /** How far a check is. */
    interface Progress {
        void at(int done, int total);
    }

    /** Each service's teller of who has never streamed; none (null) where every channel is a stream, or the service can't say. */
    private static final Function<Service, Teller> NEVER_STREAMED = s -> {
        Provider p = Provider.of(s);
        return p != null && p.tellsStreamers() ? (ids, answered) -> new Answer(p.neverStreamed(ids, answered), Collections.emptySet()) : null;
    };

    /**
     * Each service's teller of who hasn't streamed since {@code cutoff}: by its last streams where it says them, else
     * only who never has. {@code videos}: one that has posted a video since isn't among them either, where the service
     * says when it last did ({@link Provider#tellsLastVideo}); only the ones without a stream are asked about that.
     */
    private static Function<Service, Teller> since(long cutoff, boolean videos) {
        return s -> {
            Provider p = Provider.of(s);
            Teller streams = p != null && p.tellsLastStream() ? (ids, answered) -> since(ids, LastLive.noted(s, ids, p.lastStreamed(ids, answered), System.currentTimeMillis()), cutoff) : NEVER_STREAMED.apply(s);
            if (streams == null || !videos || !p.tellsLastVideo()) return streams;
            return (ids, answered) -> {
                Answer quiet = streams.quiet(ids, answered);
                return notPosting(quiet, silent -> p.lastPosted(silent, n -> {}), cutoff);
            };
        };
    }

    /** Asks a service when channels last posted a video ({@link Provider#lastPosted}). */
    interface Posted {
        Map<String, Long> of(List<String> ids) throws IOException;
    }

    /** Ends the check when it was stopped. A time-out is only one service being slow ({@link Workers#wasCancelled}): the others still count. */
    private static void giveUpIfStopped(IOException e) throws java.io.InterruptedIOException {
        if (!Workers.wasCancelled(e)) return;
        throw e instanceof java.io.InterruptedIOException ? (java.io.InterruptedIOException) e : Workers.cancelled();
    }

    /** Asks {@code posted} about the channels without a stream only. No answer at all: those can't be told, and the ones that streamed lately stay known as active. */
    static Answer notPosting(Answer quiet, Posted posted, long cutoff) throws java.io.InterruptedIOException {
        if (quiet.quiet.isEmpty()) return quiet;
        Map<String, Long> said;
        try {
            said = posted.of(new ArrayList<>(quiet.quiet));
        } catch (IOException failed) {
            giveUpIfStopped(failed);
            said = Collections.emptyMap();
        }
        return notPosting(quiet, said, cutoff);
    }

    /**
     * Of the channels without a stream since {@code cutoff}: the ones that haven't posted a video since then either
     * ({@code posted}: {@link Provider#lastPosted}). One whose videos can't be told isn't listed: it is among the unknown.
     */
    static Answer notPosting(Answer quiet, Map<String, Long> posted, long cutoff) {
        Set<String> still = new HashSet<>();
        Set<String> untold = new HashSet<>(quiet.unknown);
        for (String id : quiet.quiet) {
            Long at = posted.get(id);
            if (at == null) untold.add(id);
            else if (at < cutoff) still.add(id);
        }
        return new Answer(still, untold);
    }

    /** Of the channels asked about ({@code ids}): the ones whose last stream was before {@code cutoff}; the ones without an answer can't be told. */
    static Answer since(List<String> ids, Map<String, Long> last, long cutoff) {
        Set<String> untold = new HashSet<>();
        for (String id : ids) if (last.get(id) == null) untold.add(id);
        return new Answer(older(last, cutoff), untold);
    }

    /**
     * Those of {@code channels} that haven't streamed live for {@code days} days ({@link #NEVER}: ever), in their order,
     * saying how far it is meanwhile ({@link #doing}). Network.
     */
    static Found among(Collection<Channel> channels, int days) throws java.io.InterruptedIOException {
        return among(channels, days, false);
    }

    /** {@code videos}: a channel that has posted a video in those days isn't among them (not for {@link #NEVER}). */
    static Found among(Collection<Channel> channels, int days, boolean videos) throws java.io.InterruptedIOException {
        return aloud(channels, tellers(days, videos), Inactive::say);
    }

    /**
     * Saying how far it is. Checks may run at once (adding a channel mustn't wait for the Following list's own check),
     * but they share the pill and what the page reads of it: the newest speaks, and it goes with the last one.
     */
    static Found aloud(Collection<Channel> channels, Function<Service, Teller> tellers, Progress say) throws java.io.InterruptedIOException {
        Object mine = VOICES.begin();
        try {
            return among(channels, tellers, new Tally((done, total) -> {
                synchronized (VOICES) { // the older one's words can't come after the newer one's
                    if (VOICES.speaks(mine)) say.at(done, total);
                }
            }, System::currentTimeMillis));
        } finally {
            synchronized (VOICES) {
                if (VOICES.end(mine)) say.at(0, 0);
            }
        }
    }

    /** The same question without saying how far it is: for a list that asks by itself, perhaps while the TV shows something else. */
    static Found quietly(Collection<Channel> channels, int days) throws java.io.InterruptedIOException {
        return among(channels, tellers(days, false), new Tally((done, total) -> { }, System::currentTimeMillis));
    }

    private static final LiveState.Voices VOICES = new LiveState.Voices();

    private static Function<Service, Teller> tellers(int days, boolean videos) {
        return days == NEVER ? NEVER_STREAMED : since(cutoff(days, System.currentTimeMillis()), videos);
    }

    static Found among(Collection<Channel> channels, Function<Service, Teller> tellers, Tally tally) throws java.io.InterruptedIOException {
        Map<Service, List<String>> ids = new EnumMap<>(Service.class);
        Map<Service, Teller> asked = new EnumMap<>(Service.class);
        for (Channel c : channels) {
            Teller t = asked.containsKey(c.service) ? asked.get(c.service) : tellers.apply(c.service);
            asked.put(c.service, t);
            if (t != null) ids.computeIfAbsent(c.service, k -> new ArrayList<>()).add(c.id);
        }
        int total = 0, before = 0;
        for (List<String> l : ids.values()) total += l.size();
        tally.begin(total);
        Map<Service, Set<String>> never = new EnumMap<>(Service.class), untold = new EnumMap<>(Service.class);
        Found out = new Found();
        for (Map.Entry<Service, List<String>> e : ids.entrySet()) {
            try {
                Answer a = asked.get(e.getKey()).quiet(e.getValue(), tally::more);
                never.put(e.getKey(), a.quiet);
                untold.put(e.getKey(), a.unknown);
            } catch (IOException failed) { // that service's channels stay
                giveUpIfStopped(failed);
                untold.put(e.getKey(), new HashSet<>(e.getValue()));
            }
            before += e.getValue().size();
            tally.reached(before); // whatever its requests said, or didn't
        }
        for (Channel c : channels) {
            Set<String> of = never.get(c.service);
            if (of != null && of.contains(c.id)) out.quiet.add(c);
            of = untold.get(c.service);
            if (of != null && of.contains(c.id)) out.unknown.add(c);
        }
        return out;
    }

    /** "Couldn't tell for 12 channels." after a check that couldn't for some; "" when it could for all. */
    static String untold(int unknown) {
        return unknown <= 0 ? "" : I18n.f("Couldn't tell for %s.", I18n.channels(unknown));
    }

    /**
     * Counts the channels answered for, from the threads asking, and says how far that is: at the start, at the end,
     * and in between no more often than every {@link #SAY_MS} (an import of 500 channels isn't 500 changes of a text).
     */
    static final class Tally {
        static final long SAY_MS = 500;
        private final Progress to;
        private final LongSupplier clock;
        private int done, total;
        private long saidAt;

        Tally(Progress to, LongSupplier clock) {
            this.to = to;
            this.clock = clock;
        }

        synchronized void begin(int total) {
            this.total = total;
            done = 0;
            if (total > 0) said();
        }

        synchronized void more(int n) {
            reached(done + n);
        }

        /** At least this many are answered for now; never more than there are. */
        synchronized void reached(int n) {
            int now = Math.min(total, Math.max(done, n));
            if (now == done) return;
            done = now;
            if (done == total || clock.getAsLong() - saidAt >= SAY_MS) said();
        }

        private void said() {
            saidAt = clock.getAsLong();
            to.at(done, total);
        }
    }

    /** The followed channels that haven't streamed for {@code days} days; none when the question was given up on. Network. */
    static Found followed(Store store, int days) {
        List<Channel> all = new ArrayList<>();
        for (Store.Followed f : store.followed()) all.add(f.channel());
        try {
            // Found live by a check, or watched live here, since then: it streams, whatever its service still shows of it.
            Map<String, Long> seen = store.watchedLive(LiveState.seenLive());
            return among(notSeenLive(all, seen, days == NEVER ? 1 : cutoff(days, System.currentTimeMillis())), days, store.inactiveVideos() && videosOffered(days));
        } catch (java.io.InterruptedIOException e) {
            Thread.currentThread().interrupt();
            return new Found();
        }
    }

    /**
     * The channels this TV hasn't seen live since {@code cutoff} ({@code seen}: {@link LiveState#seenLive}, {@link
     * Store#watchedLive}). One it has seen has streamed since, whatever its service still shows of it (a streamer who
     * keeps no past streams, or deletes them), so it is neither listed nor asked about.
     */
    static List<Channel> notSeenLive(List<Channel> channels, Map<String, Long> seen, long cutoff) {
        List<Channel> out = new ArrayList<>();
        for (Channel c : channels) {
            Long at = seen.get(LiveState.key(c));
            if (at == null || at < cutoff) out.add(c);
        }
        return out;
    }

    /** The ids not among {@code streamed}, for a service that answers with the channels that have. */
    static Set<String> without(List<String> ids, Set<String> streamed) {
        Set<String> out = new HashSet<>(ids);
        out.removeAll(streamed);
        return out;
    }

    // ---- How far a check is: on the TV's pill, and for the phone & computer page asking meanwhile

    private static final String PILL = "inactive";
    private static volatile String doing = "";
    /** The pill saying it, on the screen that was in front when it began (its screen keeps it, not this). Main thread. */
    private static java.lang.ref.WeakReference<ProgressPill> pill = new java.lang.ref.WeakReference<>(null);

    /** What a running check says ("Checking who has streamed live…", and under it "120 of 400 channels"), in the TV's language; "" when none runs. */
    static String doing() {
        return doing;
    }

    /** The words for how far a check is; "" once it's over (or there was nothing to ask). */
    static String words(int done, int total) {
        return total <= 0 ? "" : message() + "\n" + LiveState.count(done, total);
    }

    private static String message() {
        return I18n.t("Checking who has streamed live…");
    }

    private static void say(int done, int total) {
        String text = words(done, total);
        if (text.equals(doing)) return;
        doing = text;
        String line = total <= 0 ? null : LiveState.count(done, total);
        App.MAIN.post(() -> {
            ProgressPill on = pill.get();
            ProgressPill.detail(message(), line); // under the message, as under "Checking who's live…"
            if (text.isEmpty()) {
                if (on != null) on.end(PILL);
                pill.clear();
                return;
            }
            android.app.Activity a = App.current();
            if (on != null || a == null || a.isFinishing() || a.isDestroyed()) return; // already up: the count line above is all that changed
            pill = new java.lang.ref.WeakReference<>(on = ProgressPill.of(a));
            on.begin(PILL, message());
        });
    }
}

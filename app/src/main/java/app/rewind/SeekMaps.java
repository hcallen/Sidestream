package app.rewind;

import android.app.Activity;

import java.util.ArrayList;
import java.util.List;

/**
 * What a past stream's seek bar shows besides the time, for both players: the hype map above the bar (how busy
 * chat was: Kick, YouTube) and, hanging under it, where people clipped (Kick, Twitch) or YouTube's Most replayed.
 * Each has a list in the options to jump from. Only pictures and lists: the bar's keys work the same without them.
 */
final class SeekMaps {
    interface Player {
        long pos();

        void jump(long ms);

        SeekBar bar();

        /** Back to the options menu, on the row starting with this. */
        Runnable back(String rowStart);
    }

    private final Activity a;
    private final Store store;
    private final Video video;
    private final ChatSource chatSrc;
    private final Player p;
    private boolean released;

    private Hype.Map hype;
    private boolean hypeNone;
    private final List<Runnable> hypeWaiting = new ArrayList<>();

    private List<Clips.Clip> clips;
    private Hype.Map clipGraph;
    private final List<Runnable> clipsWaiting = new ArrayList<>();

    private Hype.Map replays;
    private boolean replaysNone;
    private final List<Runnable> replaysWaiting = new ArrayList<>();

    SeekMaps(Activity a, Store store, Video video, ChatSource chatSrc, Player p) {
        this.a = a;
        this.store = store;
        this.video = video;
        this.chatSrc = chatSrc;
        this.p = p;
    }

    /** Opened from a link, a video's length is known only once its player says: until then nothing is worked out. */
    private boolean waitingForLength;

    /** Works out what's switched on (each once), drawing it as it arrives. */
    void start() {
        if (video.durationMs <= 0) {
            waitingForLength = true;
            return;
        }
        if (store.hypeMap()) withHype(this::apply);
        if (store.clipsShown()) withClips(this::apply);
        if (store.replaysShown()) withReplays(this::apply);
        withMuted();
        apply();
    }

    private Runnable cancelHype, cancelReplays, cancelClips;

    void release() {
        released = true;
        for (String key : pillWaits) ProgressPill.of(a).end(key); // what they waited for won't come now
        pillWaits.clear();
        mutedAsk.shutdownNow();
        if (cancelHype != null) cancelHype.run();
        if (cancelReplays != null) cancelReplays.run();
        if (cancelClips != null) cancelClips.run();
    }

    /** The player found out how long the video is: starts what was waiting for that. */
    void duration(long dur) {
        if (!waitingForLength || dur <= 0) return;
        waitingForLength = false;
        video.durationMs = dur;
        start();
    }

    void apply() {
        SeekBar b = p.bar();
        if (b == null) return;
        b.setHype(store.hypeMap() ? hype : null);
        b.setBelow(Clips.possible(video) ? (store.clipsShown() ? clipGraph : null) : store.replaysShown() ? replays : null);
        b.setMuted(video.muted);
        if (!mutedTold && hasMuted()) {
            mutedTold = true;
            Ui.notice(a, I18n.t("Portions are muted due to copyright"));
        }
    }

    private final Workers.Batch mutedAsk = Workers.batch();
    private boolean mutedAsked, mutedTold;

    /** Twitch past streams: the parts muted for copyright, asked of Twitch when the video came without them. */
    private void withMuted() {
        if (video.service != Service.TWITCH || video.live || video.muted != null || mutedAsked || !Provider.of(Service.TWITCH).ready()) return;
        mutedAsked = true;
        String id = video.id;
        mutedAsk.submit(() -> {
            long[] m = ((TwitchProvider) Provider.of(Service.TWITCH)).muted(id);
            a.runOnUiThread(() -> {
                if (released) return;
                video.muted = m;
                apply();
            });
            return null;
        });
    }

    // ---------------- loading (one at a time each, for the bar and the lists alike) ----------------

    private boolean hypePossible() {
        return !hypeNone && Hype.possible(video, chatSrc);
    }

    private void withHype(Runnable then) {
        if (hype != null || !hypePossible()) {
            if (hype == null) hypeNone = true;
            then.run();
            return;
        }
        hypeWaiting.add(then);
        if (hypeWaiting.size() > 1) return;
        cancelHype = Hype.load(a, video, chatSrc, m -> {
            if (released) return;
            hype = m;
            hypeNone = m == null;
            runAll(hypeWaiting);
        });
    }

    private void withClips(Runnable then) {
        if (clips != null || !Clips.possible(video)) {
            then.run();
            return;
        }
        clipsWaiting.add(then);
        if (clipsWaiting.size() > 1) return;
        cancelClips = Clips.load(video, list -> {
            if (released) return;
            clips = list;
            clipGraph = Clips.graph(list, video.durationMs);
            runAll(clipsWaiting);
        });
    }

    private void withReplays(Runnable then) {
        if (replays != null || replaysNone || !Hype.replaysPossible(video)) {
            if (replays == null) replaysNone = true;
            then.run();
            return;
        }
        replaysWaiting.add(then);
        if (replaysWaiting.size() > 1) return;
        cancelReplays = Hype.loadReplays(a, video, m -> {
            if (released) return;
            replays = m;
            replaysNone = m == null;
            runAll(replaysWaiting);
        });
    }

    private static void runAll(List<Runnable> waiting) {
        List<Runnable> run = new ArrayList<>(waiting);
        waiting.clear();
        for (Runnable r : run) r.run();
    }

    // ---------------- the options menu ----------------

    /** The rows for the options menu: each only when there can be something in it. */
    void rows(List<Sheet.Row> rows) {
        if (hype != null ? !hype.moments(video.durationMs).isEmpty() : hypePossible()) {
            rows.add(new Sheet.Row("🔥  Hype moments", hype != null
                    ? I18n.many(hype.moments(video.durationMs).size(), "1 busy moment in chat", "%d busy moments in chat")
                    : I18n.t("Jump to chat's busiest moments"), this::hypeMoments, false));
        }
        if (Clips.possible(video) && (clips == null || !clips.isEmpty())) {
            rows.add(new Sheet.Row("🎬  Clips", clips != null ? I18n.many(clips.size(), "1 clip from this stream", "%d clips from this stream")
                    : I18n.t("Jump to the moments people clipped"), this::clipList, false));
        }
        if (Hype.replaysPossible(video) && (replays != null ? !replays.moments(video.durationMs).isEmpty() : !replaysNone)) {
            rows.add(new Sheet.Row("🔁  Most replayed", replays != null
                    ? I18n.many(replays.moments(video.durationMs).size(), "1 part people watch again most", "%d parts people watch again most")
                    : I18n.t("Jump to the parts people watch again most"), this::replayMoments, false));
        }
        if (hasMuted())
            rows.add(new Sheet.Row("🔇  Skip muted portions", store.skipMuted() ? "On" : "Off", this::toggleSkipMuted, true));
    }

    // ---------------- Skip muted portions (Twitch) ----------------

    /**
     * How soon a reading must follow the last one to count as playing on rather than a jump: readings are a second
     * apart, so this leaves room for 2× speed and a late one, while a 10-second step (or more) still counts as a jump.
     */
    static final long PLAYED_ON_MS = 5000;
    /** Muted parts this close together count as one, so a skip doesn't stop for a moment of sound between them. */
    static final long MUTED_GAP_MS = 2000;

    /** Last playback reading or chosen seek target, -1 before the first. */
    private long playedAt = -1;
    /** Switched on in the menu: the next reading while playing skips the part it's in. */
    private boolean skipWhereItIs;
    /** {@link #runs} of the muted parts, worked out once for the array they came in. */
    private long[] mutedRuns, runsOf;

    private boolean hasMuted() {
        return video.muted != null && video.muted.length > 0;
    }

    /** No work on other services or while Twitch's muted portions are still loading. */
    private long[] runsToSkip() {
        if (!hasMuted() || !store.skipMuted()) return null;
        if (runsOf != video.muted) {
            runsOf = video.muted;
            mutedRuns = runs(video.muted);
        }
        return mutedRuns;
    }

    /**
     * Each reading of a past stream that's playing at a known spot: with Skip muted portions on, playback that has just
     * run into a part muted for copyright goes on from where the sound is back. Seeking goes over them
     * ({@link #seekOver}); a jump from a list (a clip, a bookmark) that lands inside one plays it.
     */
    void playedTo(long now) {
        long before = playedAt;
        playedAt = now;
        boolean here = skipWhereItIs;
        skipWhereItIs = false;
        long[] runs = runsToSkip();
        if (runs == null) return;
        long to = here ? mutedEnd(runs, now, video.durationMs) : pastMuted(runs, before, now, video.durationMs);
        if (to >= 0) skipMuted(now, to);
    }

    /** Count playback from the chosen spot, including the time before the first reading after the jump. */
    void jumped(long target) {
        playedAt = target;
        skipWhereItIs = false;
    }

    /** The menu's switch; turned on inside a muted part, it skips that part once it's playing (a pause stays paused). */
    private void toggleSkipMuted() {
        boolean on = !store.skipMuted();
        store.setSkipMuted(on);
        skipWhereItIs = on;
    }

    private void skipMuted(long from, long to) {
        p.jump(to);
        Ui.notice(a, I18n.f("Skipped a muted portion (%s)", Ui.clock(to - from)));
    }

    /**
     * Where to go on from when playback went from {@code before} to {@code now} by playing, and so ran into a muted part
     * ({@code r}: {@link #runs}); -1 when it didn't, or got there by a jump.
     */
    static long pastMuted(long[] r, long before, long now, long durMs) {
        if (now < before || now - before > PLAYED_ON_MS) return -1;
        for (int i = 0; i < r.length; i += 2) {
            if (before < r[i] && now >= r[i] && now < r[i + 1]) return mutedEnd(r, now, durMs);
        }
        return -1;
    }

    /**
     * Where the sound is back after the muted run ({@code r}: {@link #runs}) {@code at} is in; no later than a second
     * before the end of the video ({@code durMs}, 0: not known). -1 when {@code at} isn't muted.
     */
    static long mutedEnd(long[] r, long at, long durMs) {
        for (int i = 0; i < r.length; i += 2) {
            if (r[i] <= at && at < r[i + 1]) {
                long end = durMs > 0 ? Math.min(r[i + 1], durMs - 1000) : r[i + 1];
                return end > at ? end : -1;
            }
        }
        return -1;
    }

    /** With Skip muted portions on, where a seek from {@code from} towards {@code to} lands: see {@link #seekOver(long[], long, long)}. */
    long seekOver(long from, long to) {
        long[] runs = runsToSkip();
        return runs == null ? to : seekOver(runs, from, to);
    }

    /**
     * Where a seek from {@code from} to {@code to} lands when muted runs ({@code r}: {@link #runs}) count as no time
     * at all: it goes as far, in sound, past each one on its way (forward, after it; back, before it), so it never
     * lands in one. Back at the very start, when that is muted, it goes on to where the sound is.
     */
    static long seekOver(long[] r, long from, long to) {
        if (r.length == 0 || to == from) return to;
        long pos = from, left = Math.abs(to - from);
        if (to > from) {
            for (int i = 0; i < r.length; i += 2) {
                if (r[i + 1] <= pos) continue; // behind
                if (r[i] > pos && pos + left < r[i]) break; // lands before this one
                if (r[i] > pos) left -= r[i] - pos;
                pos = r[i + 1];
            }
            return pos + left;
        }
        for (int i = r.length - 2; i >= 0; i -= 2) {
            if (r[i] >= pos) continue; // ahead
            if (r[i + 1] < pos && pos - left >= r[i + 1]) break; // lands after this one (its end has sound)
            if (r[i + 1] < pos) left -= pos - r[i + 1];
            pos = r[i];
        }
        long at = Math.max(0, pos - left);
        return r[0] <= at && at < r[1] ? r[1] : at; // muted from the start: on to the sound
    }

    /** The muted parts ({@code muted}: start and length pairs) in order as start and end pairs, those (nearly) meeting joined. */
    static long[] runs(long[] muted) {
        if (muted == null || muted.length < 2) return new long[0];
        long[][] p = new long[muted.length / 2][];
        for (int i = 0; i < p.length; i++) p[i] = new long[]{muted[2 * i], muted[2 * i] + muted[2 * i + 1]};
        java.util.Arrays.sort(p, (x, y) -> Long.compare(x[0], y[0]));
        long[] out = new long[p.length * 2];
        int k = 0;
        for (long[] q : p) {
            if (k > 0 && q[0] <= out[k - 1] + MUTED_GAP_MS) out[k - 1] = Math.max(out[k - 1], q[1]);
            else {
                out[k++] = q[0];
                out[k++] = q[1];
            }
        }
        return java.util.Arrays.copyOf(out, k);
    }

    /** Waits for lists on the screen's pill (each list its own): cleared when it comes, or when this player goes first. */
    private final java.util.Set<String> pillWaits = new java.util.HashSet<>();

    /**
     * A list that's still being worked out: the pill says so while it is, then the list opens, unless another menu was
     * opened meanwhile.
     */
    private void waitFor(String what, java.util.function.Consumer<Runnable> with, Runnable list) {
        Sheet before = Sheet.current(a); // the options menu, on its way out
        String key = "seekmaps:" + what;
        ProgressPill.of(a).begin(key, I18n.t(what));
        pillWaits.add(key);
        with.accept(() -> {
            if (pillWaits.remove(key)) ProgressPill.of(a).end(key);
            apply();
            Sheet now = Sheet.current(a);
            if (now == null || now == before) list.run();
        });
    }

    /** Chat's busiest moments, busiest first, under the Hype map switch. */
    private void hypeMoments() {
        Runnable back = p.back("🔥  Hype moments");
        if (hype == null && !hypeNone) {
            waitFor("Finding chat's busiest moments…", this::withHype, this::hypeMoments);
            return;
        }
        List<long[]> ms = hype == null ? new ArrayList<>() : hype.moments(video.durationMs);
        if (ms.isEmpty()) {
            Sheet.close(a);
            Ui.notice(a, I18n.t("Chat was too steady here to pick out hype moments"));
            return;
        }
        momentSheet("Hype moments", "🔥", ms, "Busiest", "%d%% as busy", () -> new Sheet.Row("🔥  Hype map", store.hypeMap() ? "On" : "Off", () -> {
            store.setHypeMap(!store.hypeMap());
            apply();
        }, true), back);
    }

    /** YouTube's most replayed parts, most first, under the Most replayed switch. */
    private void replayMoments() {
        Runnable back = p.back("🔁  Most replayed");
        if (replays == null && !replaysNone) {
            waitFor("Finding the most replayed parts…", this::withReplays, this::replayMoments);
            return;
        }
        List<long[]> ms = replays == null ? new ArrayList<>() : replays.moments(video.durationMs);
        if (ms.isEmpty()) {
            Sheet.close(a);
            Ui.notice(a, I18n.t("YouTube doesn't show most replayed parts for this video yet"));
            return;
        }
        momentSheet("Most replayed", "🔁", ms, "Most replayed", "%d%% as often", () -> new Sheet.Row("🔁  Show on the seek bar",
                store.replaysShown() ? "On" : "Off", () -> {
            store.setReplaysShown(!store.replaysShown());
            apply();
        }, true), back);
    }

    private void momentSheet(String title, String icon, List<long[]> ms, String first, String others,
                             java.util.function.Supplier<Sheet.Row> toggle, Runnable back) {
        Sheet.show(a, title, rows -> {
            rows.add(toggle.get());
            long now = p.pos();
            int k = 0;
            for (long[] m : ms) {
                long at = m[0];
                String how = k++ == 0 ? I18n.t(first) : I18n.f(others, m[1]);
                boolean here = now >= at && now < m[2];
                rows.add(new Sheet.Row((here ? "▶  " : icon + "  ") + Ui.clock(at), here ? I18n.t("You're here") + " · " + how : how,
                        () -> p.jump(at), false));
            }
        }).hint("OK  jump there  ·  ◀ or BACK  options").onBack(back);
    }

    /** The stream's clips, most watched first: where it is, its name, how long, views, who made it and when. */
    private void clipList() {
        Runnable back = p.back("🎬  Clips");
        if (clips == null) {
            waitFor("Finding this stream's clips…", this::withClips, this::clipList);
            return;
        }
        if (clips.isEmpty()) {
            Sheet.close(a);
            Ui.notice(a, I18n.t("Nobody clipped this stream"));
            return;
        }
        List<Clips.Clip> byViews = new ArrayList<>(clips);
        java.util.Collections.sort(byViews, (x, y) -> Long.compare(y.views, x.views));
        Sheet.show(a, "Clips", rows -> {
            rows.add(new Sheet.Row("🎬  Clips on the seek bar", store.clipsShown() ? "On" : "Off", () -> {
                store.setClipsShown(!store.clipsShown());
                if (store.clipsShown()) withClips(this::apply);
                else apply();
            }, true));
            long now = p.pos();
            for (Clips.Clip c : byViews) {
                boolean here = now >= c.atMs && now < c.atMs + Math.max(1000, c.lengthMs);
                String name = c.title.isEmpty() ? I18n.t("Untitled clip") : c.title;
                List<String> about = new ArrayList<>();
                if (here) about.add(I18n.t("You're here"));
                if (c.lengthMs > 0) about.add(I18n.f("%s long", Ui.clock(c.lengthMs)));
                about.add(I18n.f("%s views", Ui.count(c.views)));
                if (!c.by.isEmpty()) about.add(I18n.f("by %s", c.by));
                if (c.madeAt > 0) about.add(MainActivity.since(c.madeAt));
                rows.add(new Sheet.Row((here ? "▶  " : "🎬  ") + Ui.clock(c.atMs) + "  ·  " + name, String.join(" · ", about),
                        () -> p.jump(c.atMs), false));
            }
        }).hint("OK  jump there  ·  ◀ or BACK  options").onBack(back);
    }
}

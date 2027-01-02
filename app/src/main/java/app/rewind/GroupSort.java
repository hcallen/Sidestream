package app.rewind;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A group's display order is independent of the order in which members were added. */
final class GroupSort {
    static final String DEFAULT = "default", OWN = "own", A_TO_Z = "az", OFTEN = "often", LONGEST = "longest";
    static final String RECENT = "recent", DURATION = "duration", VIEWERS = "viewers";
    /** Live now's order "Most recently started" ({@link Store#liveSort}). */
    private static final String NEWEST = "newest";
    static final List<String> ALL = Arrays.asList(DEFAULT, OWN, A_TO_Z, RECENT, DURATION, VIEWERS, OFTEN, LONGEST);

    private GroupSort() {
    }

    static String label(String sort) {
        switch (sort) {
            case OWN: return "Custom";
            case A_TO_Z: return "A to Z";
            case RECENT: return "Most recently live";
            case DURATION: return "Longest live";
            case VIEWERS: return "Most viewers";
            case OFTEN: return "Watched most often";
            case LONGEST: return "Watched longest";
            default: return "Live first, then newest";
        }
    }

    static boolean byLive(String sort) {
        return RECENT.equals(sort) || DURATION.equals(sort) || VIEWERS.equals(sort);
    }

    /** When YouTube streams started, by their id. A start never changes: once found it isn't asked for again, though every check brings new channels without it. */
    private static final Recent<Long> STARTS = new Recent<>(128);

    /** A stream's start was found. */
    static void startFound(String videoId, long at) {
        STARTS.put(videoId, at, 0);
    }

    private static boolean noStart(Channel c) {
        return c.live && c.service == Service.YOUTUBE && c.liveStartedAt <= 0 && !c.liveVideoId.isEmpty();
    }

    /** Fills a YouTube live channel's start time when it is known already. */
    static void fillStartedAt(Channel c) {
        if (c == null || !noStart(c)) return;
        Long started = STARTS.keep(c.liveVideoId, () -> {
            long at = YouTubeWeb.knownStartedAt(c.liveVideoId);
            return at > 0 ? at : null;
        });
        if (started != null) c.liveStartedAt = started;
    }

    /** YouTube channel listings omit the live start. Only fetch it for a time comparison. */
    static boolean needsStart(Channel c, String sort) {
        return (RECENT.equals(sort) || DURATION.equals(sort)) && noStart(c);
    }

    /**
     * Before ordering these: fills in the starts known already, and returns the channels whose start has to be asked
     * for this order (each once: {@code requested}). The usual order goes by start too while Live now's is
     * "Most recently started".
     */
    static List<Channel> missingStarts(Store store, List<Channel> channels, String sort, java.util.Set<Channel> requested) {
        List<Channel> out = new ArrayList<>();
        if (channels.size() < 2) return out; // nothing to order
        String by = DEFAULT.equals(sort) && NEWEST.equals(store.liveSort()) ? RECENT : sort;
        for (Channel c : channels) {
            fillStartedAt(c);
            if (needsStart(c, by) && requested.add(c)) out.add(c);
        }
        return out;
    }

    /** Fetches missing YouTube live start times in parallel, updating the channels in place. */
    static void fetchStarts(java.util.concurrent.Executor io, List<Channel> missing, Runnable onChanged) {
        if (missing.isEmpty()) return;
        io.execute(() -> {
            List<java.util.concurrent.Callable<Long>> tasks = new ArrayList<>();
            for (Channel c : missing) tasks.add(() -> YouTubeWeb.liveStartedAt(c.liveVideoId));
            try {
                List<Long> times = Workers.atOnce(3, tasks);
                App.MAIN.post(() -> {
                    boolean changed = false;
                    for (int i = 0; i < times.size(); i++) {
                        Channel c = missing.get(i);
                        Long time = times.get(i);
                        if (time != null && time > 0 && c.liveStartedAt <= 0) {
                            c.liveStartedAt = time;
                            startFound(c.liveVideoId, time);
                            changed = true;
                        }
                    }
                    if (changed) onChanged.run();
                });
            } catch (java.io.InterruptedIOException cancelled) {
                // Screen closed.
            }
        });
    }

    /** {@code known}: when each was last live ({@link LastLive#known}), so the order is that of the dates the rows show. */
    private static long liveScore(Channel c, String sort, Map<String, List<Video>> videos, Map<String, Long> known) {
        if (!c.live) {
            if (!RECENT.equals(sort)) return 0;
            Long at = GroupActivity.lastAt(latest(c, videos), known.get(LiveState.key(c)));
            return at == null ? 0 : at;
        }
        if (VIEWERS.equals(sort)) return c.viewers;
        if (c.liveStartedAt <= 0) return Long.MIN_VALUE;
        return DURATION.equals(sort) ? -c.liveStartedAt : c.liveStartedAt;
    }

    /** A channel's newest past stream that has loaded, or null. */
    static Video latest(Channel c, Map<String, List<Video>> videos) {
        List<Video> past = videos.get(LiveState.key(c));
        return past == null || past.isEmpty() ? null : past.get(0);
    }

    private static java.util.Comparator<Channel> liveOrder(Store store) {
        switch (store.liveSort()) {
            case NEWEST: return (a, b) -> Long.compare(b.liveStartedAt, a.liveStartedAt);
            case "name": return GroupSort::byName;
            default: return (a, b) -> Long.compare(b.viewers, a.viewers);
        }
    }

    static void sortLive(Store store, List<Channel> live) {
        live.sort(liveOrder(store));
    }

    static void order(Store store, List<Channel> members, String sort, Map<String, List<Video>> groupVideos, Map<String, Long> known) {
        if (!DEFAULT.equals(sort)) {
            sort(members, sort, groupVideos, known);
            return;
        }
        if (members.size() < 2) return;
        java.util.Comparator<Channel> live = liveOrder(store);
        // Snapshot recording times once while other channels may still be loading.
        Map<Channel, Long> latest = new HashMap<>();
        for (Channel c : members) if (!c.live) latest.put(c, liveScore(c, RECENT, groupVideos, known));
        members.sort((a, b) -> {
            if (a.live != b.live) return a.live ? -1 : 1;
            return a.live ? live.compare(a, b) : Long.compare(latest.get(b), latest.get(a));
        });
    }

    /** Input is in membership order. Read each channel's totals once, outside the comparator. */
    static void sort(List<Channel> members, String sort, Map<String, List<Video>> videos, Map<String, Long> known) {
        if (members.size() < 2 || DEFAULT.equals(sort) || OWN.equals(sort)) return;
        boolean often = OFTEN.equals(sort);
        Map<Channel, long[]> scores = new HashMap<>();
        if (byLive(sort)) {
            for (Channel c : members) scores.put(c, new long[]{c.live ? 1 : 0, liveScore(c, sort, videos, known)});
        } else if (often || LONGEST.equals(sort)) {
            for (Channel c : members) scores.put(c, new long[]{often ? Stats.timesWatched(c) : 0, Stats.channel(c)});
        }
        members.sort((a, b) -> {
            if (!scores.isEmpty()) {
                long[] x = scores.get(a), y = scores.get(b);
                int cmp = Long.compare(y[0], x[0]);
                if (cmp == 0) cmp = Long.compare(y[1], x[1]);
                if (cmp != 0) return cmp;
            }
            return byName(a, b);
        });
    }

    /** A to Z, whatever the capitals; one followed without a name (only its address is known) goes by that, not first. */
    static int byName(Channel a, Channel b) {
        return J.first(a.name, a.login).compareToIgnoreCase(J.first(b.name, b.login));
    }

    /** What marks a category among a group's channels ({@link #face}): its id begins with this, then its {@link Category#ref}. */
    private static final String CATEGORY = "category:";

    /**
     * A group's category as one of its rows, to sort with its channels (owner, 2026-12-24: "figure out a way to
     * incorporate categories in groups into sorting"): live while someone is live in it, watched by everyone watching
     * them, and called by its name. It has no start time, past streams or watching of yours: where an order goes by
     * those it comes after the channels that have them. Only for ordering and drawing; never played or saved.
     */
    static Channel face(String ref, CategoryLive.Counts n) {
        Channel c = new Channel();
        c.service = Category.service(ref);
        c.id = CATEGORY + ref;
        c.name = Category.name(ref);
        c.login = c.name;
        c.live = n != null && n.channels > 0;
        c.viewers = n == null ? 0 : n.viewers;
        return c;
    }

    /** The category this row stands for ({@link Category#ref}); null for a channel. */
    static String category(Channel c) {
        return c.id.startsWith(CATEGORY) ? c.id.substring(CATEGORY.length()) : null;
    }

    /** The channels among a group's rows: without its categories. */
    static List<Channel> channels(List<Channel> rows) {
        List<Channel> out = new ArrayList<>();
        for (Channel c : rows) if (category(c) == null) out.add(c);
        return out;
    }

    /**
     * A group's rows in its order: its channels (already in it) and its categories together. {@code counts}: how many
     * are live in a category and watching, null while that isn't known. A Custom order is the channels' own: the
     * categories come after them, as they were added.
     */
    static List<Channel> withCategories(Store store, List<Channel> channels, List<String> refs, String sort, Map<String, List<Video>> videos, Map<String, Long> known,
                                        java.util.function.Function<String, CategoryLive.Counts> counts) {
        if (refs.isEmpty()) return channels;
        List<Channel> rows = new ArrayList<>(channels);
        for (String ref : refs) rows.add(face(ref, counts.apply(ref)));
        order(store, rows, sort, videos, known);
        return rows;
    }
}

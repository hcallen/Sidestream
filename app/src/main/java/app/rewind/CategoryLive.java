package app.rewind;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Everyone live in a category, for what shows one: a group that holds it, and a category's tile (how many are live in
 * it, and how many are watching). A category is one service's ({@link Category#ref}), and that service is the one
 * asked, when a screen draws it, one category at a time; the answer is kept for as long as who's live is (the same
 * setting), and asked for once however many ask at once. Nothing is asked while no screen shows a category, and an
 * ask nobody waits for any more isn't made.
 */
final class CategoryLive {
    private CategoryLive() {
    }

    /** At most this many categories in one list of them (a row of tiles, the groups' ones): {@link #first}. */
    static final int MOST = 24;
    /**
     * This many categories' lists are kept, the least recently used going first: a screen's tiles and its groups' ones
     * at once. A screen that showed more than are kept would push its own lists out as they came in, find them gone
     * when it drew their answer, and ask for them again without end.
     */
    static final int KEPT = 2 * MOST;

    /** The ones of these a screen shows and asks about: the first {@link #MOST}. */
    static List<String> first(List<String> categories) {
        return categories.size() > MOST ? new ArrayList<>(categories.subList(0, MOST)) : categories;
    }

    /** The one of these services asked who's live in a category: its own, when it has categories and is ready (none otherwise). */
    static List<Provider> asked(List<Provider> ready, String category) {
        Service s = Category.service(category);
        List<Provider> out = new ArrayList<>();
        for (Provider p : ready) if (p.service() == s && s.hasCategories()) out.add(p);
        return out;
    }
    /** How many of a category's streams the services listed and how many watch them; {@code more}: a service has more than it listed. */
    static final class Counts {
        final int channels;
        final long viewers;
        final boolean more;

        Counts(int channels, long viewers, boolean more) {
            this.channels = channels;
            this.viewers = viewers;
            this.more = more;
        }

        /** "20+", "1.2K+": the number as shown, with the plus when there are more than were listed. */
        String shown(long n) {
            return Ui.count(n) + (more ? "+" : "");
        }
    }

    /** What's known of a category after asking: the answers' counts; with none in ({@code lists} empty), what was known before (null: nothing). */
    static Counts after(List<List<Channel>> lists, Counts had) {
        return lists.isEmpty() ? had : counts(lists);
    }

    /** The counts of a service's answer (one that failed or isn't in yet: null, left out). */
    static Counts counts(List<List<Channel>> lists) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        long viewers = 0;
        boolean more = false;
        for (List<Channel> l : lists) {
            if (l == null) continue;
            more |= l.size() >= Provider.PAGE;
            for (Channel c : l) if (seen.add(LiveState.key(c))) viewers += Math.max(0, c.viewers);
        }
        return new Counts(seen.size(), viewers, more);
    }

    /** A category as last counted, and when it was asked about: who was live in it isn't kept (its tile and rows only say how many). */
    private static final class Listed {
        /** Null while its service has never answered: that isn't "nobody live". */
        final Counts counts;
        final long at;

        Listed(Counts counts, long at) {
            this.counts = counts;
            this.at = at;
        }
    }

    private static final Recent<Listed> SEEN = new Recent<>(KEPT);
    /** The categories waiting to be asked about (in the order asked for), with who wants to hear: only touched under its own lock. */
    private static final Map<String, List<Runnable>> ASKING = new java.util.LinkedHashMap<>();
    /** One category at a time: a row of tiles doesn't ask every service about all of them at once. */
    private static final java.util.concurrent.ExecutorService ONE = Workers.make(1, "category-live", Integer.MAX_VALUE, 30);

    /** What a count is kept under: the category (its service and its name). Everyone live in it is counted, whatever language Search lists. */
    static String key(String category) {
        return Category.key(category);
    }

    /**
     * The categories the checks of who's live under way ask about, each once however many checks ask, and how many of
     * them have answered: their pill counts them as it counts channels ("2 of 3 categories").
     */
    static final class Round {
        private final java.util.Set<String> waiting = new java.util.HashSet<>();
        private int asked;

        /** {@code key} is asked about; one a check under way already asks about isn't counted again. With none under way the count starts over. */
        synchronized void began(String key) {
            if (waiting.isEmpty()) asked = 0;
            if (waiting.add(key)) asked++;
        }

        /** {@code key} answered: how far the round is now, {answered, asked about}. The last one's says all of them. */
        synchronized int[] ended(String key) {
            waiting.remove(key);
            return new int[]{asked - waiting.size(), asked};
        }

        /** How far it is, {answered, asked about}; {0, 0} while nothing is asked about. */
        synchronized int[] progress() {
            return waiting.isEmpty() ? new int[]{0, 0} : new int[]{asked - waiting.size(), asked};
        }
    }

    private static final Round CHECKING = new Round();

    /** How far the categories' part of the checks under way is: {@link Round#progress}. */
    static int[] progress() {
        return CHECKING.progress();
    }

    /** The ones of these that are asked about now: every one once ({@code all}: a refresh that was asked for), else those due. */
    static List<String> due(List<String> categories, boolean all, long now, long freshMs) {
        return due(categories, all, now, freshMs, c -> {
            Listed had = SEEN.get(key(c), 0);
            return had == null ? 0 : had.at;
        });
    }

    /** The same, told when each was last asked about ({@code askedAt}: 0 for never). */
    static List<String> due(List<String> categories, boolean all, long now, long freshMs, java.util.function.ToLongFunction<String> askedAt) {
        List<String> out = new ArrayList<>();
        for (String c : categories) {
            if ((all || LiveState.due(askedAt.applyAsLong(c), now, freshMs)) && Store.nameAt(out, c) < 0) out.add(c);
        }
        return out;
    }

    /**
     * A check of who's live, for the categories a screen's groups hold: the ones due (all of them when {@code all})
     * are asked about, and {@code done} runs on the main thread once the last has answered. Says how many are asked
     * about: none, and {@code done} doesn't run.
     */
    static int refresh(List<String> categories, boolean all, Runnable done) {
        List<String> due = due(categories, all, System.currentTimeMillis(), LiveState.freshMs());
        if (due.isEmpty()) return 0;
        int[] left = {due.size()};
        for (String c : due) {
            String key = key(c);
            CHECKING.began(key);
            ask(c, key, new Runnable() { // one each: every answer is counted, on the main thread
                @Override
                public void run() {
                    int[] at = CHECKING.ended(key);
                    LiveState.categoriesCounted(at[0], at[1]); // the pill's line says how far they are
                    if (--left[0] == 0) done.run();
                }
            });
        }
        return due.size();
    }

    /** {@link #of}'s counts: null until the first answer. */
    static Counts counts(String category, Runnable changed) {
        Listed had = listed(category, changed);
        return had == null ? null : had.counts;
    }

    /** How long a screen waits for more answers before it draws: a check's categories answer one after the other. */
    static final int GATHER_MS = 150;

    /**
     * A listener for counts that draws once for the answers arriving together: {@code draw} runs on the main thread
     * {@link #GATHER_MS} after the last of them, instead of once for each.
     */
    static Runnable gathered(Runnable draw) {
        return () -> {
            App.MAIN.removeCallbacks(draw);
            App.MAIN.postDelayed(draw, GATHER_MS);
        };
    }

    /**
     * A group's category as counted: asked for when due, {@code changed} hearing the answer; past the most a screen
     * asks about ({@code asked}), only what's known already.
     */
    static Counts counts(String category, List<String> asked, Runnable changed) {
        return Store.nameAt(asked, category) >= 0 ? counts(category, changed) : known(category);
    }

    private static Listed listed(String category, Runnable changed) {
        String key = key(category);
        Listed had = SEEN.get(key, 0);
        if (LiveState.due(had == null ? 0 : had.at, System.currentTimeMillis(), LiveState.freshMs())) ask(category, key, changed);
        return had;
    }

    /**
     * A category's counts for a search's results, on the caller's thread (never the main one): as kept while that's
     * fresh, else asked for now and kept, so its tile doesn't ask again. Null when nothing is known of it.
     */
    static Counts countsNow(String category) {
        String key = key(category);
        Listed had = SEEN.get(key, 0);
        if (had != null && !LiveState.due(had.at, System.currentTimeMillis(), LiveState.freshMs())) return had.counts;
        Listed got = list(category, had);
        if (got == null) return null; // stopped before it was asked (see list): not kept as asked
        if (got != had) SEEN.put(key, got, 0);
        return got.counts;
    }

    /** A category's counts as last kept, however old, without asking (a row that only mentions them); null when nothing is kept. */
    static Counts known(String category) {
        Listed had = SEEN.get(key(category), 0);
        return had == null ? null : had.counts;
    }

    /** {@code changed} no longer wants to hear (its screen closed, or shows other categories): what only it waited for isn't asked. */
    static void forget(Runnable changed) {
        synchronized (ASKING) {
            for (List<Runnable> waiting : ASKING.values()) waiting.remove(changed);
        }
    }

    private static void ask(String category, String key, Runnable changed) {
        synchronized (ASKING) {
            List<Runnable> waiting = ASKING.get(key);
            if (waiting != null) { // already on its way: this one hears of the same answer
                if (changed != null && !waiting.contains(changed)) waiting.add(changed);
                return;
            }
            waiting = new ArrayList<>();
            if (changed != null) waiting.add(changed);
            ASKING.put(key, waiting);
        }
        ONE.execute(() -> turn(category, key));
    }

    /** One category's turn on the thread: asked unless nobody waits any more, kept, and those waiting told. */
    private static void turn(String category, String key) {
        synchronized (ASKING) {
            List<Runnable> waiting = ASKING.get(key);
            if (waiting != null && waiting.isEmpty()) { // nobody waits for it any more
                ASKING.remove(key);
                return;
            }
        }
        Listed had = SEEN.get(key, 0), got = null;
        try {
            got = list(category, had);
        } catch (RuntimeException e) {
            Crashes.warn("Categories: List failed", e);
        } finally {
            // Whatever went wrong, it counts as asked (not again until it's due) and those waiting hear.
            SEEN.put(key, got != null ? got : new Listed(had == null ? null : had.counts, System.currentTimeMillis()), 0);
            List<Runnable> tell;
            synchronized (ASKING) {
                tell = ASKING.remove(key);
            }
            if (tell != null) for (Runnable r : tell) App.MAIN.post(r);
        }
    }

    /** The asking was stopped, by whoever wanted it: no failure of the service's. */
    static boolean stopped(Exception failed) {
        return failed instanceof java.io.IOException ? Workers.wasCancelled((java.io.IOException) failed) : Thread.currentThread().isInterrupted();
    }

    /**
     * Asks the category's service, and says when: the counts known before stay when it doesn't answer. Stopped
     * meanwhile: {@code had} as it was (null: nothing), so it's asked the next time. Network.
     */
    private static Listed list(String category, Listed had) {
        List<Provider> services = asked(Provider.readyOnes(), category);
        List<List<Channel>> lists = new ArrayList<>();
        // A category is one service's: asked on this thread (several categories at once each have a thread already).
        for (java.util.concurrent.Callable<List<Channel>> ask : Browse.counting(services, Category.name(category))) {
            try {
                lists.add(ask.call());
            } catch (Exception failed) {
                // Stopped (a search for other words began): that says nothing of the category, and it wasn't asked.
                if (stopped(failed)) return had;
                // left out: with none answering, what was listed stays (below)
            }
        }
        // No service answered: what was listed stays, and it isn't asked again until it's due.
        return new Listed(after(lists, had == null ? null : had.counts), System.currentTimeMillis());
    }
}

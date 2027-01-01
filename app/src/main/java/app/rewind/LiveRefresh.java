package app.rewind;

import android.app.Activity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/**
 * Refresh chosen in the side menu of a screen without a check of its own (Settings, Following, Stats, Groups, Guide,
 * Phone & computer): who's live is asked anew, channels and categories, under the pill Home shows for it (owner,
 * 2026-12-29). Home has its own check, which fills its rows as each service answers. Main thread.
 */
final class LiveRefresh {
    private LiveRefresh() {
    }

    /** The screens whose check is under way: Refresh pressed again meanwhile doesn't ask everyone a second time. */
    private static final Set<Activity> ON = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * {@code its}: the categories the screen shows itself, asked about whatever Home shows. {@code then}: once everything
     * has answered, if the screen is still there, with what the check of the channels found.
     */
    static void run(Activity a, List<String> its, Consumer<LiveState.Result> then) {
        if (!ON.add(a)) return;
        Store store = new Store(a);
        List<Store.Followed> list = store.allFollowed();
        list.removeIf(f -> !Provider.usable(f.service)); // the ones a check asks about: with none, the pill mustn't wait for their count
        ProgressPill pill = ProgressPill.of(a);
        pill.begin("refresh", I18n.t("Checking who's live…"));
        int[] left = {1 + (list.isEmpty() ? 0 : 1)};
        LiveState.Result[] found = {new LiveState.Result()}; // nothing answered, until the check says otherwise
        Runnable part = () -> {
            if (--left[0] > 0) return;
            ON.remove(a);
            pill.end("refresh");
            if (!a.isFinishing() && !a.isDestroyed()) then.accept(found[0]);
        };
        if (categories(store, its, true, !list.isEmpty(), part) == 0) part.run(); // nobody to ask at all: the pill is over before it shows
        if (!list.isEmpty()) Workers.run(() -> {
            try {
                found[0] = LiveState.check(list, null, 0, 0, null);
            } finally {
                App.MAIN.post(() -> {
                    LiveState.channelsCame();
                    part.run();
                });
            }
        });
    }

    /** When every category was last asked about together: the time between checks goes by this for them. */
    static long wholeAt;

    /**
     * Whether a check asks about every category: it was asked for, or the last one that did is due again. Going by each
     * one's own age left out those that had answered late in the check before, so they were asked about every second time
     * only (owner, 2026-12-29).
     */
    static boolean whole(boolean asked, long now, long freshMs) {
        if (!asked && !LiveState.due(wholeAt, now, freshMs)) return false;
        wholeAt = now;
        return true;
    }

    /**
     * The categories' part of a check of who's live: the ones Home shows, and {@code its}, are asked about when their
     * time has come ({@code all}: now; one not asked about lately, such as one just followed: at any check), and the pill's line counts them beside the channels ({@code channelsToo}: those are counted next). Says how
     * many are asked about: none, and {@code done} doesn't run.
     */
    static int categories(Store store, List<String> its, boolean all, boolean channelsToo, Runnable done) {
        List<String> ask = new ArrayList<>(its);
        for (String c : MainActivity.homeCategories(store.groups(), store.categories(), store.homeRowShown("categories"), store.homeRowShown("groups")))
            if (ask.size() < CategoryLive.KEPT && Store.nameAt(ask, c) < 0) ask.add(c); // more than are kept would push out the first answers
        int n = ask.isEmpty() ? 0 : CategoryLive.refresh(ask, whole(all, System.currentTimeMillis(), LiveState.freshMs()), done);
        // The channels are counted next: the categories' count waits for theirs, however soon the categories answer.
        if (n > 0 && channelsToo) LiveState.channelsComing();
        // Nobody followed, only categories: the pill's line is theirs alone, from none of them answered.
        if (n > 0 && !channelsToo) {
            int[] at = CategoryLive.progress();
            LiveState.categoriesCounted(at[0], at[1]);
        }
        return n;
    }
}

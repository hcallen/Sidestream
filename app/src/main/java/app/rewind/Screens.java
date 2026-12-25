package app.rewind;

import android.app.Activity;

/**
 * Tells the screen in front that something it shows was changed from outside it: on the phone & computer page (follows,
 * groups, hidden channels, history), or in a menu over it. Screens further back catch up when they're opened again.
 */
final class Screens {
    /** A screen that shows follows, groups, hidden channels or history. */
    interface Told {
        /** Shows what is saved now, redrawing only what changed and leaving the highlight where it is. */
        void savedChanged();
    }

    private Screens() {
    }

    /** From any thread: tells the screen in front. */
    static void changed() {
        App.MAIN.post(() -> tell(App.current()));
    }

    /** On the main thread: tells this screen, if it's one that shows such things and is still open. */
    static void tell(Activity a) {
        if (a instanceof Told && !a.isFinishing() && !a.isDestroyed()) ((Told) a).savedChanged();
    }

    /** Every followed channel and category, hidden channel and group as saved now: the same text means nothing changed. */
    static String follows(Store s) {
        StringBuilder b = new StringBuilder(channels(s));
        for (Store.Group g : s.groups()) b.append("cats\t").append(g.name).append('\t').append(g.cats).append('\n');
        b.append("categories\t").append(s.categories()).append('\n');
        return b.toString();
    }

    /** {@link #follows} without the categories: for a screen they change nothing on (the Schedule lists channels' plans). */
    static String channels(Store s) {
        StringBuilder b = new StringBuilder();
        for (Store.Followed f : s.allFollowed())
            b.append(LiveState.key(f)).append('\t').append(f.name).append('\t').append(Provider.shown(f.service)).append('\n');
        for (Store.Followed h : s.hiddenChannels()) b.append("hidden\t").append(LiveState.key(h)).append('\n');
        for (Store.Group g : s.groups()) b.append("group\t").append(g.name).append('\t').append(g.sort).append('\t').append(g.keys).append('\n');
        return b.toString();
    }
}

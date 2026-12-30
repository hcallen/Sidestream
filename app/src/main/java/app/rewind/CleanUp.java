package app.rewind;

import android.app.Activity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a clean-up found, as lists on the TV (owner, 2026-12-29): the inactive channels, and behind a row of their own the
 * ones it couldn't tell for. Each says when it was last live. All of a list can be unfollowed at once, but for the ones
 * kept; holding OK on one unfollows only that one. Who is unfollowed stays on the list saying so, to be followed again:
 * the companion website ticks, unticks and undoes the same.
 */
final class CleanUp {
    private static final String HINT = "OK  choose  ·  Hold OK  unfollow or undo  ·  ◀ or BACK  back";
    private final Activity a;
    private final Store store;
    private final String title;
    private final List<Channel> channels;
    private final Map<String, Long> last;
    /** The ones left out when the rest is unfollowed, by {@link LiveState#key}. */
    final Set<String> kept = new HashSet<>();
    /** The list of those that couldn't be told, a row in this one; null: none. */
    CleanUp untold;
    private Runnable back;

    CleanUp(Activity a, Store store, String title, List<Channel> channels, Map<String, Long> last) {
        this.a = a;
        this.store = store;
        this.title = title;
        this.channels = channels;
        this.last = last;
    }

    /** Opens the inactive ones; with none, the ones that couldn't be told, if any. {@code last}: {@link LastLive#known}. */
    static void show(Activity a, Store store, int days, Inactive.Found found, Map<String, Long> last) {
        CleanUp untold = found.unknown.isEmpty() ? null : new CleanUp(a, store, Inactive.untold(found.unknown.size()), found.unknown, last);
        if (found.quiet.isEmpty()) {
            if (untold != null) untold.open(untold.first());
            return;
        }
        CleanUp quiet = new CleanUp(a, store, Inactive.said(days, found.quiet.size()), found.quiet, last);
        quiet.untold = untold;
        if (untold != null) untold.back = () -> quiet.open(quiet.first() - 1);
        quiet.open(quiet.first()); // on a channel: one press can't unfollow them all
    }

    private void open(int at) {
        Sheet.show(a, title, this::rows).onBack(back).hint(HINT).focusAt(at);
    }

    /** Where the channels begin: after the two answers, and the row of those that couldn't be told. */
    private int first() {
        return untold == null ? 2 : 3;
    }

    void rows(List<Sheet.Row> rows) {
        Set<String> followed = store.followedKeys();
        List<Channel> going = going(channels, followed, kept), gone = gone(channels, followed);
        String who = I18n.channels(going.size());
        if (going.isEmpty() && !gone.isEmpty()) rows.add(new Sheet.Row("Undo", null, () -> store.followAll(gone), true));
        else rows.add(new Sheet.Row(I18n.f("Unfollow %s", who), null, () -> Ui.confirm(a, I18n.f("Unfollow %s?", who), "Unfollow", () -> {
            unfollowTheRest();
            Ui.notice(a, I18n.f("Unfollowed %s.", who));
            open(0);
        }).onBack(() -> open(0)), false).off(going.isEmpty() ? "Every channel here is kept" : null));
        rows.add(new Sheet.Row("✕  Close", null, () -> {
        }, false));
        if (untold != null) rows.add(new Sheet.Row("🔎  " + untold.title, null, () -> untold.open(untold.first()), false));
        for (Channel c : channels) {
            final int here = rows.size();
            boolean on = followed.contains(LiveState.key(c));
            Sheet.Row r = new Sheet.Row(c.name, !on ? "Unfollowed" : kept.contains(LiveState.key(c)) ? "Kept" : null, () -> choices(c, here), false).key(c.key()).hold(() -> follow(c)).holdStays();
            r.raw = true;
            r.service = c.service;
            Long at = last.get(LiveState.key(c));
            r.about = at == null ? I18n.t("Last live not known") : LastLive.line(a, at);
            rows.add(r);
        }
    }

    /** OK on a channel: its page, to look first; to keep it when the rest goes; or to unfollow it now. */
    private void choices(Channel c, int at) {
        String key = LiveState.key(c);
        Runnable list = () -> open(at);
        Sheet.show(a, c.name, rows -> {
            rows.add(new Sheet.Row("Open channel", null, () -> ChannelActivity.open(a, c), true));
            if (store.isFollowed(c)) rows.add(new Sheet.Row(kept.contains(key) ? "Unfollow with the others" : "Keep following", null, () -> {
                if (!kept.remove(key)) kept.add(key);
                list.run();
            }, false));
            rows.add(Ui.followRow(store, () -> c, x -> list.run(), false));
        }).onBack(list);
    }

    /** Unfollows everyone on the list but the ones kept. */
    void unfollowTheRest() {
        store.unfollowAll(going(channels, store.followedKeys(), kept));
    }

    /** Unfollows it, or follows it again. */
    void follow(Channel c) {
        if (store.isFollowed(c)) store.unfollow(c);
        else store.follow(c);
    }

    /** The ones "Unfollow" takes: still followed, and not kept. */
    static List<Channel> going(List<Channel> channels, Set<String> followed, Set<String> kept) {
        List<Channel> out = new ArrayList<>();
        for (Channel c : channels) if (followed.contains(LiveState.key(c)) && !kept.contains(LiveState.key(c))) out.add(c);
        return out;
    }

    /** The ones unfollowed since they were found. */
    static List<Channel> gone(List<Channel> channels, Set<String> followed) {
        List<Channel> out = new ArrayList<>();
        for (Channel c : channels) if (!followed.contains(LiveState.key(c))) out.add(c);
        return out;
    }
}

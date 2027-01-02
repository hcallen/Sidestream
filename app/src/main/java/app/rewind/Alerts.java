package app.rewind;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** While Sidestream is on screen: a short pop-up when a channel you follow (and haven't hidden) goes live. */
final class Alerts {
    private static ScheduledExecutorService timer;
    /** null until the first check, so channels already live don't pop up when Sidestream opens. */
    private static volatile Seen seen;

    /** What a check found, for the next one to tell who went live since. */
    static final class Seen {
        /** The channels it knew the state of, and those of them that were live. */
        final Set<String> known, live;
        /** When (the time since the TV started). */
        final long at;

        Seen(Set<String> known, Set<String> live, long at) {
            this.known = known;
            this.live = live;
            this.at = at;
        }

        /** After a check of the channels in {@code asked}. One that gave no answer stays as it was before. */
        static Seen after(Seen before, Set<String> asked, LiveState.Result r, long at) {
            Set<String> none = java.util.Collections.emptySet();
            return new Seen(LiveState.answeredAfter(asked, r.unknown, none, before == null ? none : before.known),
                    r.liveKeys(before == null ? null : before.live), at);
        }

        /**
         * Whether a channel live now went live since: it was looked at then and wasn't live. One followed after that
         * check may have been live for hours, and so may any when the last check is long ago (Sidestream was away).
         */
        boolean wentLive(String key, long now, long everyMs) {
            return now - at <= 2 * everyMs + 60_000 && known.contains(key) && !live.contains(key);
        }

        /**
         * Which of the channels live now pop up, at {@code up} since the TV started ({@code now} on its clock): those
         * that went live since, but none you've hidden. {@code alertedAt}: when each last did, kept up to date.
         */
        List<Channel> news(List<Channel> fresh, long up, long now, long everyMs, Map<String, Long> alertedAt) {
            List<Channel> out = new java.util.ArrayList<>();
            for (Channel c : Store.dropHidden(fresh)) {
                String k = LiveState.key(c);
                if (!wentLive(k, up, everyMs)) continue;
                // Went live a while ago (we just couldn't see it, e.g. a failed check): not news.
                if (c.liveStartedAt > 0 && now - c.liveStartedAt > everyMs + 5 * 60_000L) continue;
                Long last = alertedAt.get(k);
                if (last != null && now - last < AGAIN_AFTER_MS) continue;
                alertedAt.put(k, now);
                out.add(c);
            }
            return out;
        }
    }
    /** When each channel last popped up: a stream that drops and comes back doesn't pop up again. */
    private static final Map<String, Long> alertedAt = new java.util.HashMap<>();
    private static final long AGAIN_AFTER_MS = 30 * 60_000L;

    private Alerts() {
    }

    static boolean enabled() {
        return Provider.app.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("liveAlerts", true);
    }

    static void setEnabled(boolean on) {
        Provider.app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("liveAlerts", on).apply();
        seen = null; // start fresh: no pop-ups for channels that were already live
    }

    static synchronized void start() {
        if (timer != null) return;
        ScheduledExecutorService mine = timer = Executors.newSingleThreadScheduledExecutor();
        mine.schedule(() -> tick(mine), 20, TimeUnit.SECONDS);
    }

    /** One check, then the next one's time is set (unless the timer was stopped or started anew meanwhile). */
    private static void tick(ScheduledExecutorService mine) {
        checkKeepingOn();
        long wait = 5 * 60_000;
        try {
            wait = nextMs();
        } catch (RuntimeException ignored) { // a turn that breaks doesn't end the next ones
        }
        synchronized (Alerts.class) {
            if (timer == mine) mine.schedule(() -> tick(mine), wait, TimeUnit.MILLISECONDS);
        }
    }

    private static long nextMs() {
        return nextMs(LiveState.checkedAt(), System.currentTimeMillis(), Store.liveCheckSec() * 1000L);
    }

    /**
     * How long until the next check: when the last one ({@code checkedAt}), whichever screen made it, gets as old as
     * the time between checks. Counted from our own last turn, one that used Home's check left who's live out of date
     * for most of the time until the next, and every menu asked again meanwhile.
     */
    static long nextMs(long checkedAt, long now, long everyMs) {
        long age = now - checkedAt;
        return checkedAt <= 0 || age < 0 || age >= everyMs ? everyMs : Math.max(10_000, everyMs - age);
    }

    /** The channels the timer's last check asked about, and until when (the time since the TV started) the next one keeps that up to date. */
    static final class Kept {
        final Set<String> asked;
        final long until;
        /** When the pop-up that lists who's live asks again by itself, since a service didn't answer; 0: all of them did. */
        final long again;

        Kept(Set<String> asked, long until, long again) {
            this.asked = asked;
            this.until = until;
            this.again = again;
        }
    }

    static volatile Kept kept;
    /** How long the next check may take, counted from its turn. */
    private static final long CHECK_MS = 60_000;

    /** Whether the timer's checks keep who's live among these channels up to date, so a menu needn't ask as it opens. */
    static boolean keepsFresh(List<Store.Followed> channels) {
        Kept k = kept;
        return k != null && enabled() && android.os.SystemClock.elapsedRealtime() < k.until && k.asked.containsAll(usable(channels));
    }

    /** Whether a service didn't answer the last check, a minute ago or more: a list of who's live shows what there is, and asks again. */
    static boolean askAgain() {
        Kept k = kept;
        return k != null && k.again > 0 && android.os.SystemClock.elapsedRealtime() >= k.again;
    }

    /** The channels of services that can be asked now, by key. */
    private static Set<String> usable(List<Store.Followed> channels) {
        Set<String> keys = new java.util.HashSet<>();
        for (Store.Followed f : channels) if (Provider.usable(f.service)) keys.add(LiveState.key(f)); // a service turned off isn't asked
        return keys;
    }

    /** After the check interval changes. */
    static synchronized void restart() {
        if (timer == null) return;
        stop();
        start();
    }

    /** After a restore: nothing is known of its channels yet, and the time between checks may be another. */
    static void startFresh() {
        seen = null;
        restart();
    }

    static synchronized void stop() {
        if (timer != null) timer.shutdownNow();
        timer = null;
        kept = null;
    }

    /**
     * One check, on the timer: a check that breaks is noted and the next one still comes. (A timer task that throws
     * is never run again, which would end the pop-ups for the rest of the session without a word.)
     */
    static void checkKeepingOn() {
        try {
            check();
        } catch (RuntimeException e) {
            Crashes.note("Live pop-ups: A check failed · Error: " + e.getClass().getSimpleName());
        }
    }

    private static void check() {
        if (!enabled()) return;
        // Off screen nobody sees a pop-up, so nobody needs who's live: no check. Back on screen, channels live by then
        // aren't announced (as when alerts are turned on).
        if (!App.visible()) {
            seen = null;
            kept = null;
            return;
        }
        Seen before = seen;
        List<Store.Followed> followed = new Store(Provider.app).allFollowed();
        // The home screen (or this) checked a moment ago: that is used rather than asking every service again.
        LiveState.Result r = LiveState.check(followed, null, LiveState.freshMs(), 0, null);
        if (r.interrupted || seen != before) return; // the pop-ups were turned off or restarted meanwhile
        List<Channel> fresh = r.live();
        // A channel nothing is known of this time (a failed request) stays as it was: no false pop-up later.
        Set<String> asked = usable(followed);
        long up = android.os.SystemClock.elapsedRealtime(), every = Store.liveCheckSec() * 1000L;
        seen = Seen.after(before, asked, r, up);
        kept = r.answered ? new Kept(asked, up + nextMs() + CHECK_MS, r.failed.isEmpty() ? 0 : up + CHECK_MS) : null;
        if (before == null) return;
        for (Channel c : before.news(fresh, up, System.currentTimeMillis(), every, alertedAt)) App.MAIN.post(() -> show(c));
    }

    private static void show(Channel c) {
        if (!App.visible()) return;
        android.app.Activity a = App.current();
        if (a instanceof MultiView && !a.isFinishing()) {
            ((MultiView) a).liveAlert(c);
            return;
        }
        toast(card(Provider.app, c));
    }

    /** A planned stream you asked to be reminded of is about to begin, or has begun. */
    static void remind(Channel c, Planned.Stream s) {
        if (c.live) show(c);
        else if (App.visible()) toast(card(Provider.app, c, Icons.BELL_HERE + " " + I18n.f("Reminder: %s", c.name), Ui.dots(Ui.plannedAt(s.at), s.title)));
    }

    private static void toast(LinearLayout card) {
        Toast toast = new Toast(Provider.app);
        toast.setView(card);
        toast.setDuration(Toast.LENGTH_LONG);
        toast.setGravity(Gravity.TOP | Gravity.END, Ui.dp(Provider.app, 24), Ui.dp(Provider.app, 24));
        toast.show();
    }

    /** "Name is live" with the stream title. */
    static LinearLayout card(Context ctx, Channel c) {
        return card(ctx, c, I18n.f("%s is live", c.name), c.liveTitle);
    }

    /** As wide as the words get: a long title made the card as wide as the TV. */
    private static final int WORDS_DP = 270;

    /** The streamers' pictures on the cards: one loader for all of them, as they come and go on their own. */
    private static ImageLoader images;

    /** Who it is about, as the player's bar shows them (their round picture, ringed in red while they're live), what is up with them, and a line about it. */
    private static LinearLayout card(Context ctx, Channel c, String heading, String line) {
        if (images == null) {
            images = new ImageLoader();
            images.atOnce = true;
        }
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Sheet.panelBg(ctx, Ui.FLOAT)); // with its thin edge: Home is as dark as the card
        int p = Ui.dp(ctx, 14);
        box.setPadding(p, p, p, p);
        LinearLayout top = new LinearLayout(ctx);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(Ui.avatarView(ctx, images, c.name, c.avatar, 46, c.live));
        LinearLayout words = new LinearLayout(ctx);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(Ui.dp(ctx, 14), 0, 0, 0);
        TextView name = Ui.rawText(ctx, heading, Sp.NAME, Ui.TEXT, true);
        name.setMaxLines(2);
        name.setMaxWidth(Ui.dp(ctx, WORDS_DP));
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        words.addView(Ui.serviceNamed(ctx, c.service, name));
        if (!line.isEmpty()) {
            TextView t = Ui.rawText(ctx, line, Sp.SMALL, Ui.MUTED, false);
            t.setMaxLines(2);
            t.setMaxWidth(Ui.dp(ctx, WORDS_DP));
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setPadding(0, Ui.dp(ctx, 4), 0, 0);
            words.addView(t);
        }
        top.addView(words, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        box.addView(top);
        return box;
    }
}

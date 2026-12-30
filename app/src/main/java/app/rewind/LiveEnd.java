package app.rewind;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * When a live stream ends: where to go next, as Settings → Playback says, in two settings (owner, 2026-12-29).
 * One for a raid (the streamer sent their viewers to another channel and the service says where): follow it after a
 * 10-second countdown, show the choices, or leave it. The other for an end with no raid to go by: another live
 * channel you follow after the countdown, the choices with no countdown, or nothing at all.
 */
final class LiveEnd {
    static final String RAID = "raid", NEXT = "next", ASK = "ask", OFF = "off";
    /** What the setting for a stream's end offers, and the one for raids. */
    static final String[] MODES = {NEXT, ASK, OFF}, RAID_MODES = {RAID, ASK, OFF};
    private static final long AFTER_MS = 10_000;
    /** How many of your live channels the choices list. */
    private static final int MAX_FOLLOWED = 4;

    private LiveEnd() {
    }

    /** Which words describe "When a live stream ends": raids are left out where no service shown has them. */
    static String noteId() {
        return SettingGates.offered("liveRaid") ? "liveEnd" : "liveEndAlone";
    }

    static String label(String mode) {
        switch (mode) {
            case NEXT:
                return "Next live channel you follow";
            case ASK:
                return "Show the choices";
            case OFF:
                return "Do nothing";
            default:
                return "Follow the raid";
        }
    }

    /** A raid that is left alone is no end of its own: what the other setting says still happens. */
    static String raidLabel(String mode) {
        return OFF.equals(mode) ? "Ignore the raid" : label(mode);
    }

    /** Whether raids are heard of on this service: only Twitch says where a streamer sent their viewers. */
    static boolean raids(Service s) {
        return s == Service.TWITCH;
    }

    /** What the end of {@code c} (null: not known yet) is looked for with: the end's own setting, or else the one for raids where one can be heard of. */
    static String watched(Store store, Channel c) {
        return watched(store, c, Raids::heard);
    }

    static String watched(Store store, Channel c, java.util.function.Predicate<Service> heard) {
        String end = store.liveEnd();
        return !OFF.equals(end) || (c != null && !heard.test(c.service)) ? end : store.liveRaid();
    }

    /** The setting that decides: the raid's when there is one to go to, else the end's. */
    static String mode(Store store, Channel raid) {
        return raid != null ? store.liveRaid() : store.liveEnd();
    }

    /** Whether a live stream's end is looked for: only while something is done then (see StreamView.EndChecks). */
    static boolean looked(String mode, boolean sleepAtEnd) {
        return sleepAtEnd || !OFF.equals(mode);
    }

    enum Then {NOTHING, SLEEP, OFFER}

    /** What an ended live stream leads to: a sleep timer set to the end comes before going anywhere. */
    static Then then(boolean leads, boolean sleepAtEnd, String mode) {
        if (!leads) return Then.NOTHING;
        return sleepAtEnd ? Then.SLEEP : OFF.equals(mode) ? Then.NOTHING : Then.OFFER;
    }

    /** The live stream `s` was showing (`ended`) is over. */
    static void offer(StreamView s, Channel ended) {
        Then then = then(s.leads(), SleepTimer.atEnd(), watched(s.store, ended));
        if (then == Then.SLEEP) SleepTimer.onVideoEnded(s.a);
        if (then != Then.OFFER) return;
        s.io.execute(() -> {
            Channel raid = null;
            if (!OFF.equals(s.store.liveRaid())) {
                String to = Raids.target(ended);
                if (to != null) {
                    try {
                        Channel c = Provider.of(ended.service).channel(to);
                        if (c != null && c.live) raid = c;
                    } catch (Exception ignored) {
                    }
                }
            }
            final String mode = mode(s.store, raid);
            if (OFF.equals(mode)) return; // no raid to follow, and nothing to do at an end without one
            List<Channel> mine = liveFollowed(s.store, ended, raid);
            final Channel r = raid;
            s.main.post(() -> show(s, ended, mode, r, mine, 0));
        });
    }

    /** Channels you follow that are live now (not the one that ended, nor hidden ones), most watched first. */
    private static List<Channel> liveFollowed(Store store, Channel ended, Channel raid) {
        String gone = ended.key().toLowerCase(Locale.ROOT), raided = raid == null ? "" : raid.key().toLowerCase(Locale.ROOT);
        // A check from the last minute will do; an older one could offer a stream that has ended too.
        LiveState.Result r = LiveState.check(store.allFollowed(), null, Math.min(60_000, LiveState.freshMs()), 0, null);
        if (r.interrupted) return new ArrayList<>();
        List<Channel> out = new ArrayList<>();
        for (Channel c : r.live()) {
            String k = LiveState.key(c);
            if (!k.equals(gone) && !k.equals(raided)) out.add(c);
        }
        out = Store.dropHidden(out);
        java.util.Collections.sort(out, (x, y) -> Long.compare(y.viewers, x.viewers));
        return out.size() > MAX_FOLLOWED ? new ArrayList<>(out.subList(0, MAX_FOLLOWED)) : out;
    }

    /**
     * How long until the offer is tried again while another menu is open or Sidestream isn't in front ({@code tries} so
     * far): every second for half a minute, then every 5 s; after 5 minutes it's dropped (-1): who's live has changed
     * by then, and a screen left in the background would otherwise be woken every second for good.
     */
    static long retryIn(int tries) {
        return tries < 30 ? 1000 : tries < 84 ? 5000 : -1;
    }

    private static void show(StreamView s, Channel ended, String mode, Channel raid, List<Channel> mine, int tries) {
        if (s.isFinishing() || !s.leads() || !s.over() || !mode.equals(mode(s.store, raid))) return; // also: the streamer came back meanwhile
        if (raid == null && mine.isEmpty()) return; // nowhere to go: the player already says the stream ended
        if (!s.a.hasWindowFocus() || Sheet.isOpen(s.a)) {
            // A different menu may be open while the provider requests finish.
            long wait = retryIn(tries);
            if (wait >= 0) s.main.postDelayed(() -> show(s, ended, mode, raid, mine, tries + 1), wait);
            return;
        }
        final Channel auto = RAID.equals(mode) ? raid
                : NEXT.equals(mode) ? (mine.isEmpty() ? null : mine.get(0)) : null;
        final boolean[] done = {false};
        java.util.function.Consumer<Channel> go = c -> {
            if (done[0] || s.isFinishing()) return;
            done[0] = true;
            Sheet.close(s.a);
            if (s.leads() && s.a.hasWindowFocus() && mode.equals(mode(s.store, raid))) s.host.switchTo(s, c);
        };
        Runnable start = () -> {
            if (s.over()) go.accept(auto);
            else Sheet.close(s.a); // the streamer came back while it counted down
        };
        // keepOpen lets go close the sheet itself. Otherwise dismiss runs onClose before the row action.
        String countdown = I18n.t("Starts in 10 seconds. OK goes now");
        Sheet.show(s.a, I18n.f("%s's stream has ended", ended.name), rows -> {
            if (raid != null) {
                String why = I18n.f("%s sent their viewers here", ended.name);
                rows.add(new Sheet.Row("➜  " + I18n.f("Follow the raid to %s", raid.name),
                        raid == auto ? I18n.sentences(why, countdown) : why, () -> go.accept(raid), true).badge(raid.service, true));
            }
            for (Channel c : mine) {
                String about = Ui.join(c.liveCategory, c.viewers > 0 ? I18n.f("%s watching", Ui.count(c.viewers)) : null);
                String note = c == auto ? I18n.sentences(about, countdown) : (about.isEmpty() ? null : about);
                rows.add(new Sheet.Row("▶  " + c.name, note, () -> go.accept(c), true).badge(c.service, true));
            }
            rows.add(new Sheet.Row("✕  " + I18n.t("Stay here"), null, () -> done[0] = true, false));
        }).onClose(() -> {
            done[0] = true;
            s.main.removeCallbacks(start);
        });
        if (auto != null) s.main.postDelayed(start, AFTER_MS);
    }
}

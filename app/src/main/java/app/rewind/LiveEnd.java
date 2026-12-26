package app.rewind;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * When a live stream ends: where to go next, as Settings → Live streams says. A raid (when the streamer sent
 * their viewers to another channel and the service says where), or else another live channel you follow, chosen
 * after a 10-second countdown, or the choices with no countdown, or nothing at all.
 */
final class LiveEnd {
    static final String RAID = "raid", NEXT = "next", ASK = "ask", OFF = "off";
    static final String[] MODES = {RAID, NEXT, ASK, OFF};
    private static final long AFTER_MS = 10_000;
    /** How many of your live channels the choices list. */
    private static final int MAX_FOLLOWED = 4;

    private LiveEnd() {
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
        final String mode = s.store.liveEnd();
        Then then = then(s.leads(), SleepTimer.atEnd(), mode);
        if (then == Then.SLEEP) SleepTimer.onVideoEnded(s.a);
        if (then != Then.OFFER) return;
        s.io.execute(() -> {
            Channel raid = null;
            if (RAID.equals(mode) || ASK.equals(mode)) {
                String to = Raids.target(ended);
                if (to != null) {
                    try {
                        Channel c = Provider.of(ended.service).channel(to);
                        if (c != null && c.live) raid = c;
                    } catch (Exception ignored) {
                    }
                }
            }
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
        if (s.isFinishing() || !s.leads() || !s.over() || !mode.equals(s.store.liveEnd())) return; // also: the streamer came back meanwhile
        if (raid == null && mine.isEmpty()) return; // nowhere to go: the player already says the stream ended
        if (!s.a.hasWindowFocus() || Sheet.isOpen(s.a)) {
            // A different menu may be open while the provider requests finish.
            long wait = retryIn(tries);
            if (wait >= 0) s.main.postDelayed(() -> show(s, ended, mode, raid, mine, tries + 1), wait);
            return;
        }
        final Channel auto = RAID.equals(mode) ? (raid != null ? raid : mine.isEmpty() ? null : mine.get(0))
                : NEXT.equals(mode) ? (mine.isEmpty() ? null : mine.get(0)) : null;
        final boolean[] done = {false};
        java.util.function.Consumer<Channel> go = c -> {
            if (done[0] || s.isFinishing()) return;
            done[0] = true;
            Sheet.close(s.a);
            if (s.leads() && s.a.hasWindowFocus() && mode.equals(s.store.liveEnd())) s.host.switchTo(s, c);
        };
        Runnable start = () -> {
            if (s.over()) go.accept(auto);
            else Sheet.close(s.a); // the streamer came back while it counted down
        };
        // keepOpen lets go close the sheet itself. Otherwise dismiss runs onClose before the row action.
        String countdown = I18n.t("Starts in 10 seconds · OK goes now");
        Sheet.show(s.a, I18n.f("%s's stream has ended", ended.name), rows -> {
            if (raid != null) {
                String why = I18n.f("%s sent their viewers here", ended.name);
                rows.add(new Sheet.Row("➜  " + I18n.f("Follow the raid to %s", raid.name),
                        raid == auto ? why + " · " + countdown : why, () -> go.accept(raid), true).badge(raid.service, true));
            }
            for (Channel c : mine) {
                String about = Ui.join(c.liveCategory, c.viewers > 0 ? I18n.f("%s watching", Ui.count(c.viewers)) : null);
                String note = c == auto ? (about.isEmpty() ? countdown : about + " · " + countdown) : (about.isEmpty() ? null : about);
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

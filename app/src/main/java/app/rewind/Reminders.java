package app.rewind;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The planned streams you asked to be reminded of in the Guide: while Sidestream is on screen, a pop-up when one is
 * about to begin. Opened a little after that, it still says so. All on the main thread.
 */
final class Reminders {
    /** "kick:demo@1797770000000": the channel and when its stream was planned for. */
    private static Set<String> set;
    private static boolean running;
    private static final Runnable ring = Reminders::ring;

    private Reminders() {
    }

    static String id(Channel c, long at) {
        return LiveState.key(c) + "@" + at;
    }

    static long timeOf(String id) {
        return J.parseLong(id.substring(id.lastIndexOf('@') + 1));
    }

    static boolean has(String id) {
        return load().contains(id);
    }

    /** Sets a reminder, or removes it when there is one; whether there is one now. */
    static boolean toggle(String id) {
        boolean on = flip(load(), id);
        save();
        arm();
        return on;
    }

    /** Puts {@code id} in, or takes it out when it's there; whether it's there now. */
    static boolean flip(Set<String> ids, String id) {
        if (ids.remove(id)) return false;
        return ids.add(id);
    }

    /** A Sidestream screen shows. */
    static void start() {
        running = true;
        arm();
    }

    /** A backup was put back: what was read before isn't what's kept now. */
    static void restored() {
        set = null;
        arm();
    }

    static void stop() {
        running = false;
        App.MAIN.removeCallbacks(ring);
    }

    private static void arm() {
        App.MAIN.removeCallbacks(ring);
        long next = soonest(load());
        if (running && next > 0) App.MAIN.postDelayed(ring, Math.max(0, next - System.currentTimeMillis()));
    }

    /** The first one's time; 0 without any. */
    static long soonest(Set<String> ids) {
        long first = 0;
        for (String id : ids) if (first == 0 || timeOf(id) < first) first = timeOf(id);
        return first;
    }

    /** Takes out the ones whose time has come, and returns those still worth a pop-up. */
    static List<String> due(Set<String> ids, long now) {
        List<String> out = new ArrayList<>();
        for (String id : new ArrayList<>(ids)) {
            if (timeOf(id) > now) continue;
            ids.remove(id);
            if (Planned.coming(timeOf(id), now)) out.add(id);
        }
        return out;
    }

    private static void ring() {
        if (!App.visible()) return; // just left: kept for when Sidestream shows again (start)
        long now = System.currentTimeMillis();
        int before = load().size();
        List<String> due = due(set, now);
        if (set.size() != before) {
            save();
            Screens.changed(); // its bell in the Guide goes
        }
        if (!due.isEmpty()) {
            LiveState.Snapshot last = LiveState.read();
            remind(due, new Store(Provider.app).allFollowed(), last == null ? new HashMap<>() : last.live, last != null && recent(last.age()), now, Alerts::remind);
        }
        arm();
    }

    /** Whether a check this long ago still says who's live now (not yesterday's, as Sidestream opens). */
    static boolean recent(long ageMs) {
        return ageMs >= 0 && ageMs < 2 * Store.liveCheckSec() * 1000L;
    }

    interface Show {
        void remind(Channel c, Planned.Stream s);
    }

    /**
     * Shows the due ones that are still planned: not one called off or moved to another time since, nor of a channel
     * hidden or no longer followed. {@code live} from a check that isn't {@code recent} counts only for a channel that
     * had begun the due stream early.
     */
    static void remind(List<String> due, List<Store.Followed> follows, Map<String, Channel> live, boolean recent, long now, Show show) {
        for (Store.Followed f : follows) {
            Channel l = live.get(LiveState.key(f)), c = l != null && (recent || due.contains(id(l, Planned.on(l)))) ? l : f.channel();
            if (Store.hidden(c)) continue;
            for (Planned.Stream s : Planned.streams(c, now)) if (due.contains(id(c, s.at))) show.remind(c, s);
        }
    }

    private static Set<String> load() {
        if (set == null) set = new HashSet<>(prefs().getStringSet("on", new HashSet<>()));
        return set;
    }

    private static void save() {
        prefs().edit().putStringSet("on", new HashSet<>(set)).apply();
    }

    private static SharedPreferences prefs() {
        return Provider.app.getSharedPreferences("reminders", Context.MODE_PRIVATE);
    }
}

package app.rewind;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the Following list shows, and in what order: the pills above it on the TV, the choices on the page's Following
 * tab (owner, 2026-12-22: filter by service, by who is live, never streamed or hasn't for some days, and sort as
 * Groups does). One set of rules for both: the page is sent what each channel is in and where it sorts.
 */
final class FollowFilter {
    private FollowFilter() {
    }

    // ---------------- what is shown ----------------

    static final String ALL = "all", LIVE = "live", NEVER = "never", UNKNOWN = "unknown", GONE = "gone", NO_GROUP = "nogroup", HIDDEN = "hidden";
    private static final String QUIET = "quiet:";
    /** The days offered: three of the clean-up's ({@link Inactive#DAYS}), which made the list too long all together (owner, 2026-12-29). */
    private static final int[] QUIET_DAYS = {30, 90, 365};

    /** The choice "no live stream in this many days". */
    static String quiet(int days) {
        return QUIET + days;
    }

    /** A "no live stream in…" choice's days; 0 for any other choice. */
    static int days(String show) {
        if (show == null || !show.startsWith(QUIET)) return 0;
        try {
            return Math.max(0, Integer.parseInt(show.substring(QUIET.length())));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * The choices offered, the everyday ones first, then those for cleaning up, from quiet for a while to not there at
     * all (owner, 2026-12-29). Hidden, groups and not found only where there are any. The TV
     * and the website offer the same ones, but for the groups: the website has its own buttons for those.
     */
    static List<String> shows(boolean anyGone, boolean anyGroups, boolean anyHidden) {
        List<String> out = new ArrayList<>(Arrays.asList(ALL, LIVE));
        if (anyHidden) out.add(HIDDEN);
        if (anyGroups) out.add(NO_GROUP);
        for (int d : QUIET_DAYS) out.add(quiet(d));
        out.add(NEVER);
        out.add(UNKNOWN);
        if (anyGone) out.add(GONE);
        return out;
    }

    /**
     * The choices that can show something for these follows: "Possibly banned or deleted" when a check was told one of
     * them doesn't exist, "Hidden" when one of them is hidden, "Not in a group"
     * (with {@code groupsToo}) when some of them are in a group and some aren't.
     */
    static List<String> shows(List<Entry> all, boolean groupsToo) {
        boolean gone = false, grouped = false, loose = false, hidden = false;
        for (Entry e : all) {
            gone |= e.gone;
            grouped |= e.grouped;
            loose |= !e.grouped;
            hidden |= e.hidden;
        }
        return shows(gone, groupsToo && grouped && loose, hidden);
    }

    /** A choice's name, in the TV's language. */
    static String showLabel(String show) {
        int days = days(show);
        if (days > 0) return I18n.f("No live stream in %s", Inactive.label(days));
        switch (show == null ? ALL : show) {
            case LIVE: return I18n.t("Live now");
            case NEVER: return Inactive.label(Inactive.NEVER);
            case UNKNOWN: return I18n.t("Last live not known");
            case GONE: return I18n.t("Possibly banned or deleted");
            case NO_GROUP: return I18n.t("Not in a group");
            case HIDDEN: return I18n.t("Hidden");
            default: return I18n.t("Everyone");
        }
    }

    /** One followed channel as the filters and sorts see it. */
    static final class Entry {
        final Service service;
        final String name, key;
        final boolean live, grouped, hidden;
        /** Its service told the last check that asked that it has no such channel ({@link LiveState#gone}). */
        final boolean gone;
        /** When it was last live: 0 if its service says never, null where nothing is known ({@link LastLive#known}). */
        final Long last;
        /** The follow itself (null in a test). */
        final Store.Followed follow;

        Entry(Service service, String name, String key, boolean live, Long last, boolean grouped, boolean hidden) {
            this(service, name, key, live, last, grouped, hidden, false, null);
        }

        Entry(Service service, String name, String key, boolean live, Long last, boolean grouped, boolean hidden, boolean gone, Store.Followed follow) {
            this.gone = gone;
            this.service = service;
            this.name = name;
            this.key = key;
            this.live = live;
            this.last = last;
            this.grouped = grouped;
            this.hidden = hidden;
            this.follow = follow;
        }
    }

    /** A channel's line in Following on the TV, saying first that it is hidden (owner, 2026-12-29), as its tag on the website does. */
    static String labelled(String line, boolean hidden) {
        return Ui.dots(hidden ? I18n.t("Hidden") : null, line);
    }

    /** Every follow with what is known of it now: who's live and who wasn't found (by lower-case key), last live times, groups and hidden channels. */
    static List<Entry> entries(List<Store.Followed> follows, java.util.Set<String> live, java.util.Set<String> gone, Map<String, Long> last, List<Store.Group> groups, List<Store.Followed> hidden) {
        java.util.Set<String> hid = new java.util.HashSet<>(), grouped = new java.util.HashSet<>();
        for (Store.Followed h : hidden) hid.add(LiveState.key(h));
        for (Store.Group g : groups) grouped.addAll(g.keys);
        List<Entry> out = new ArrayList<>(follows.size());
        for (Store.Followed f : follows) {
            String k = LiveState.key(f);
            // Found live is found: a "not found" from before that says nothing any more.
            out.add(new Entry(f.service, J.first(f.name, f.id), k, live.contains(k), last.get(k), grouped.contains(k), hid.contains(k), gone.contains(k) && !live.contains(k), f));
        }
        return out;
    }

    /**
     * Whether a channel is in a choice. One that is live now is neither "never streamed" nor "no live stream in…",
     * whatever its service last said; "no live stream in 90 days" takes in the ones that never have, and leaves out
     * the ones nothing is known of (they have a choice of their own).
     */
    static boolean shown(String show, Entry e, long now) {
        int days = days(show);
        if (days > 0) return !e.live && e.last != null && e.last < Inactive.cutoff(days, now);
        switch (show == null ? ALL : show) {
            case LIVE: return e.live;
            case NEVER: return !e.live && e.last != null && e.last == 0;
            case UNKNOWN: return !e.live && e.last == null;
            case GONE: return e.gone;
            case NO_GROUP: return !e.grouped;
            case HIDDEN: return e.hidden;
            default: return true;
        }
    }

    /** Under a channel that isn't live, on the TV and the page: that it wasn't found, else when it was last live. */
    static String line(android.content.Context c, Entry e) {
        return e.gone ? I18n.t("Channel not found") : LastLive.line(c, e.last);
    }

    /** How many follows each service has (the services that have any). */
    static Map<Service, Integer> counts(List<Store.Followed> follows) {
        Map<Service, Integer> out = new java.util.EnumMap<>(Service.class);
        for (Store.Followed f : follows) out.merge(f.service, 1, Integer::sum);
        return out;
    }

    /** The entries' keys, in their order. */
    static List<String> keys(List<Entry> entries) {
        List<String> out = new ArrayList<>(entries.size());
        for (Entry e : entries) out.add(e.key);
        return out;
    }

    /** The entries of one service ({@code null}: all) that are in a choice, in the order given. */
    static List<Entry> filtered(List<Entry> all, Service service, String show, long now) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : all) if ((service == null || e.service == service) && shown(show, e, now)) out.add(e);
        return out;
    }

    // ---------------- the order ----------------

    static final String BY_SERVICE = "service", QUIETEST = "quietest";
    /** By service (each under its heading), then Groups' own names for the same orders, and the longest silent first. */
    static final List<String> SORTS = Arrays.asList(BY_SERVICE, GroupSort.A_TO_Z, GroupSort.RECENT, QUIETEST, GroupSort.OFTEN, GroupSort.LONGEST);

    /** A saved order, or the first when it isn't one (any more). */
    static String sort(String saved) {
        return SORTS.contains(saved) ? saved : BY_SERVICE;
    }

    /** An order's name, not yet in the TV's language (the choice list translates it, as it does Groups'). */
    static String sortLabel(String sort) {
        return BY_SERVICE.equals(sort) ? "By service" : QUIETEST.equals(sort) ? "Longest since last live" : GroupSort.label(sort);
    }

    /** Newest first: live now, then by when last live, then the ones that never were, then the ones nothing is known of. */
    private static long recent(Entry e) {
        return e.live ? Long.MAX_VALUE : e.last == null ? -1 : e.last;
    }

    /** Longest silent first: never streamed, then the oldest last stream; live ones and the ones nothing is known of come last. */
    private static long silent(Entry e) {
        return e.live ? Long.MAX_VALUE - 1 : e.last == null ? Long.MAX_VALUE : e.last;
    }

    private static final Comparator<Entry> BY_NAME = Comparator.comparing((Entry e) -> e.name.toLowerCase(Locale.ROOT)).thenComparing(e -> e.key);

    /** Puts the entries in an order. Watched most often and longest go by Groups' own sort ({@link GroupSort#sort}). */
    static void order(List<Entry> entries, String sort) {
        switch (sort(sort)) {
            case BY_SERVICE:
                entries.sort(Comparator.comparing((Entry e) -> e.service.label).thenComparing(BY_NAME));
                return;
            case GroupSort.A_TO_Z:
                entries.sort(BY_NAME);
                return;
            case GroupSort.RECENT:
                entries.sort(Comparator.comparingLong(FollowFilter::recent).reversed().thenComparing(BY_NAME));
                return;
            case QUIETEST:
                entries.sort(Comparator.comparingLong(FollowFilter::silent).thenComparing(BY_NAME));
                return;
            default:
                entries.sort(BY_NAME); // the order among the ones watched as much: Groups' sort keeps it where its own names tie
                Map<Channel, Entry> of = new HashMap<>();
                List<Channel> channels = new ArrayList<>();
                for (Entry e : entries) {
                    Channel c = e.follow.channel();
                    c.name = e.name; // the name the list shows (a follow without one goes by its id), as in the other orders
                    of.put(c, e);
                    channels.add(c);
                }
                GroupSort.sort(channels, sort, null, null);
                entries.clear();
                for (Channel c : channels) entries.add(of.get(c));
        }
    }

    /** For the page: where each key comes in each of {@code sorts} ({@link #SORTS}), in their order. */
    static Map<String, int[]> ranks(List<Entry> all, List<String> sorts) {
        Map<String, int[]> out = new HashMap<>();
        for (Entry e : all) out.put(e.key, new int[sorts.size()]);
        List<Entry> sorted = new ArrayList<>(all);
        for (int s = 0; s < sorts.size(); s++) {
            order(sorted, sorts.get(s));
            for (int i = 0; i < sorted.size(); i++) out.get(sorted.get(i).key)[s] = i;
        }
        return out;
    }
}

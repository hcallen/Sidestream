package app.rewind;

import android.app.Activity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The stream picker (Add stream, Change stream, and Switch channel), on the people you follow. Its tabs (owner,
 * 2027-01-01): everyone you follow, who is live first, and your groups. OK on someone opens their page: watch them live
 * while they are, or a past stream, asking where from when it was started. Back goes up a page.
 * It opens from what the last check of who's live found, and loads past streams only for the one opened.
 */
final class StreamPicker {
    /** What was picked: a live channel, or ({@code v}) a past stream and where it starts. */
    interface Pick {
        void accept(Channel c, Video v, long startMs);
    }

    static final int FOLLOWING = 0, GROUPS = 1;
    /** How many rows come at a time: there may be hundreds followed, each with a picture. */
    static final int ROWS = 40;

    private final Activity a;
    private final String title;
    private final Store store;
    /** The streams on screen already, by key: they aren't offered. */
    private final Set<String> onScreen;
    private final Pick onPick;
    private final ImageLoader images = new ImageLoader();
    private final Function<Channel, String> picture;
    private final List<Store.Followed> followed;
    private final List<Service> services = new ArrayList<>();
    private final List<Store.Group> saved;
    /** Everyone followed whose past streams can be listed, as they are while not live. */
    private final List<Channel> others = new ArrayList<>();

    private Sheet sheet;
    private List<Channel> live;
    private Set<Service> silent;
    private boolean loading;
    /** When each was last live; read, and asked for what isn't known, once a list with the others is looked at. */
    private Map<String, Long> last;
    private final Set<Channel> startsAsked = Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    // Where you are: a tab, in Groups the group opened, the channel whose past streams are listed, and the one of them asked about.
    private int tab = FOLLOWING;
    private Store.Group group;
    private Channel channel;
    private Video video;
    private final Service[] service = {null};
    /** What is searched for among those listed, by name (owner, 2027-01-01); "": nothing. */
    private String query = "";
    private int most = ROWS;
    /** The service and order {@link #most} was counted for. */
    private String listedBy = "";
    private boolean more;

    /** The past streams asked for, by channel; why there are none where that failed ("": no answer yet). */
    private final Map<String, List<Video>> past = new HashMap<>();
    private final Map<String, String> waits = new HashMap<>();

    StreamPicker(Activity a, String title, Store store, Set<String> onScreen, Pick onPick) {
        this.a = a;
        this.title = title;
        this.store = store;
        this.onScreen = onScreen;
        this.onPick = onPick;
        saved = store.groups();
        followed = Ui.shownFollowed(store);
        picture = Ui.avatars(store);
        for (Store.Followed f : followed) {
            if (!Provider.usable(f.service)) continue;
            if (!services.contains(f.service)) services.add(f.service);
            if (f.service.pastStreams()) others.add(f.channel());
        }
        others.retainAll(new HashSet<>(Store.dropHidden(others)));
        services.sort((x, y) -> x.label.compareToIgnoreCase(y.label));
        silent = silent(followed);
        // While the pop-ups' check keeps who's live up to date, its answer is the list: nothing is asked again (owner, 2026-12-31).
        final boolean kept = Alerts.keepsFresh(store.allFollowed());
        List<Channel> cached = MultiView.savedFollowedLive(store, kept);
        // Else what there is shows at once, then is checked again when that's due (owner, 2026-12-21: adding a stream while
        // watching one showed the list kept from the last check, with nothing saying it was out of date or checking).
        loading = cached == null || (kept ? Alerts.askAgain() : LiveState.due());
        live = cached != null ? cached : new ArrayList<>();
    }

    void show() {
        sheet = Sheet.show(a, title, this::fill).filters(pills()).tabs(new String[]{"Following", "Groups"}, this::tabCounts, () -> tab, to -> {
            tab = to;
            anotherList();
        }).more(() -> {
            if (!more) return;
            most += ROWS;
            sheet.refresh();
        }).backFirst(this::up).onClose(() -> {
            wait(a, null);
            images.shutdown();
        });
        if (loading) MultiView.pickerPool.execute(this::check);
    }

    private boolean open() {
        return !a.isFinishing() && sheet != null && sheet.getParent() != null;
    }

    private void check() {
        LiveState.Result r = MultiView.checkFollowedLive(store);
        List<Channel> fresh = MultiView.followedOrder(r.liveToShow());
        App.MAIN.post(() -> {
            // Out of time while another screen's check is on its way: what the last check said (if anything)
            // stays shown, still "checking", and that check's answer is taken when it ends (not a second check).
            loading = r.pending != null;
            if (!open()) return;
            if (r.pending == null || r.answered) live = fresh;
            if (tab == GROUPS && groupsWith(saved, everyone(), onScreen).isEmpty()) tab = FOLLOWING; // the last one's people went
            silent = r.answered ? silent(followed) : java.util.EnumSet.allOf(Service.class);
            sheet.refreshAtTop(); // who is live comes in above the others
            if (r.pending != null) r.pending.thenRun(() -> App.MAIN.post(() -> {
                if (open()) MultiView.pickerPool.execute(this::check);
            }));
        });
    }

    // ---------------- where you are ----------------

    /** One page up; false on the lists the tabs are over, which Back closes. */
    private boolean up() {
        if (video != null) {
            String from = key(video);
            video = null;
            sheet.page(channel.name, from);
        } else if (channel != null) {
            String from = LiveState.key(channel);
            if (past.get(from) == null && !"".equals(waits.get(from))) askAgain(from); // it failed: opened again, it's asked again
            channel = null;
            sheet.page(group != null ? group.name : I18n.t(title), from);
        } else if (group != null) {
            String from = "group:" + group.name;
            group = null;
            anotherList();
            sheet.page(I18n.t(title), from);
        } else return false;
        return true;
    }

    /** {@link #channel}'s past streams didn't load: nothing kept of that, so they're asked for when it's listed next. */
    private void askAgain(String key) {
        PastStreams.again(channel);
        waits.remove(key);
    }

    /** From its first rows, and with nothing searched for. */
    private void anotherList() {
        most = ROWS;
        query = "";
        sheet.forgetSearch();
    }

    /** How many each tab lists; null on a page of its own, and while there is only the one. */
    private int[] tabCounts() {
        return group != null || channel != null ? null
                : counts(without(everyone(), onScreen).size(), groupsWith(saved, everyone(), onScreen).size());
    }

    static int[] counts(int following, int groups) {
        return groups == 0 ? null : new int[]{following, groups};
    }

    /** Who is live, then the others. */
    private List<Channel> everyone() {
        return everyone(live, others);
    }

    static List<Channel> everyone(List<Channel> live, List<Channel> others) {
        Set<String> on = new HashSet<>();
        for (Channel c : live) on.add(LiveState.key(c));
        List<Channel> out = new ArrayList<>(live);
        for (Channel c : others) if (!on.contains(LiveState.key(c))) out.add(c);
        return out;
    }

    /** What the page shown lists, of the service picked ({@code only}; not in a group), with the name searched for, those on screen too. */
    private List<Channel> listed(Service only) {
        List<Channel> out = all(only);
        out.removeIf(c -> !c.named(query));
        return out;
    }

    private List<Channel> all(Service only) {
        if (group != null) return pickerList(store, everyone(), null, group, last());
        return everyone(pickerList(store, live, only, null, last()), rested(store, others, last(), only));
    }

    /** Those of a service who aren't live: the one live most recently first, or by name where the live ones go by that. */
    static List<Channel> rested(Store store, List<Channel> others, Map<String, Long> last, Service only) {
        List<Channel> out = new ArrayList<>();
        for (Channel c : others) if (only == null || c.service == only) out.add(c);
        Map<Channel, Long> at = new java.util.IdentityHashMap<>(); // looked up once, not at every comparison
        boolean byName = "name".equals(store.liveSort());
        for (Channel c : out) at.put(c, byName ? 0L : last.getOrDefault(LiveState.key(c), -1L));
        out.sort((x, y) -> at.get(x).equals(at.get(y)) ? GroupSort.byName(x, y) : Long.compare(at.get(y), at.get(x)));
        return out;
    }

    private Map<String, Long> last() {
        if (last != null) return last;
        last = lastLive(LastLive.known(store), others, MainActivity.groupVideos);
        // Asked at most once a day, as the Following list does.
        LastLive.ask(store, false, () -> {
            if (!open()) return;
            last = lastLive(LastLive.known(store), others, MainActivity.groupVideos);
            sheet.refresh();
        });
        return last;
    }

    /** When each was last live, as a group's page says it: by what is known, or a newer past stream that has loaded. */
    static Map<String, Long> lastLive(Map<String, Long> known, List<Channel> channels, Map<String, List<Video>> videos) {
        Map<String, Long> out = new HashMap<>(known);
        for (Channel c : channels) {
            String key = LiveState.key(c);
            Long at = GroupActivity.lastAt(GroupSort.latest(c, videos), known.get(key));
            if (at != null) out.put(key, at);
        }
        return out;
    }

    // ---------------- its rows ----------------

    private void fill(List<Sheet.Row> rows) {
        if (channel != null && past.get(LiveState.key(channel)) == null && !waits.containsKey(LiveState.key(channel))) load(channel, LiveState.key(channel));
        wait(a, channel != null && "".equals(waits.get(LiveState.key(channel))) ? I18n.t("Loading…") : loading ? I18n.t("Checking who's live…") : null);
        more = false;
        if (video != null) {
            whereFrom(rows);
            return;
        }
        if (channel != null) {
            streams(rows);
            return;
        }
        List<Store.Group> groups = groupsWith(saved, everyone(), onScreen);
        if (tab == GROUPS && group == null) { // each a page of its own (owner, 2026-12-31)
            for (Store.Group g : groups) rows.add(groupRow(g));
            return;
        }
        // By when they started: YouTube's lists don't say, so those are asked for (once), as on Home.
        GroupSort.fetchStarts(MultiView.pickerPool, GroupSort.missingStarts(store, group == null ? live : pickerList(store, live, null, group, last()), group == null ? GroupSort.DEFAULT : group.sort, startsAsked), () -> {
            if (open()) sheet.refresh();
        });
        Service only = group == null ? service[0] : null; // the service is a filter of everyone, not of a group (owner, 2026-12-31)
        String by = only + " " + (group == null ? store.liveSort() : group.sort);
        if (!by.equals(listedBy)) most = ROWS; // another list: from its top
        listedBy = by;
        List<Channel> all = listed(only), shown = without(all, onScreen);
        more = shown.size() > most;
        for (Channel c : more ? shown.subList(0, most) : shown) {
            Runnable open = () -> {
                channel = c;
                sheet.page(c.name, null);
            };
            boolean opens = hasPage(c);
            rows.add(c.live ? Sheet.Row.stream(images, c, picture.apply(c), opens ? open : () -> onPick.accept(c, null, 0), opens)
                    : Sheet.Row.channel(images, c, picture.apply(c), offline(LastLive.line(a, last().get(LiveState.key(c))), !loading && silent.contains(c.service) ? c.service : null), open));
        }
        if (shown.isEmpty() && !query.isEmpty()) rows.add(says(I18n.t("No channels found"), () -> {}));
        else if (shown.isEmpty() && !loading) rows.add(says(pickerNone(lookedAt(followed, only, group), silent, !all.isEmpty(), group, only), () -> {}));
    }

    /** Whether someone live opens as a page: with no past streams to choose from, OK plays what's on. */
    static boolean hasPage(Channel c) {
        return c.service.pastStreams() && c.hasPastStreams;
    }

    /** What is said of someone not live: when they last were; else that their service gave no answer, or that they're offline. */
    static String offline(String lastLive, Service silent) {
        return J.first(lastLive, silent != null ? Ui.unreachable(silent) : I18n.t("Offline"));
    }

    private Sheet.Row groupRow(Store.Group g) {
        List<Channel> in = without(pickerList(store, everyone(), null, g, last()), onScreen);
        int on = 0;
        for (Channel c : in) if (c.live) on++;
        return Sheet.Row.group(images, g.name, on > 0 ? I18n.f("%s live", on) : I18n.channels(in.size()), GroupFace.faces(in, picture), () -> {
            group = g;
            anotherList();
            sheet.page(g.name, null);
        });
    }

    private static Sheet.Row says(String text, Runnable ok) {
        return new Sheet.Row(text, null, ok, true).named().wraps();
    }

    /** The channel opened: what's on, while they're live (owner, 2027-01-01), and its past streams; one started before asks where from, as everywhere. */
    private void streams(List<Sheet.Row> rows) {
        String key = LiveState.key(channel), failed = waits.get(key);
        for (Channel c : live) if (key.equals(LiveState.key(c))) { // as the last check has it: they may come on or go while this is open
            rows.add(Ui.watchLiveRow(() -> onPick.accept(c, null, 0)).key("live"));
            if (past.get(key) != null || !failed.isEmpty()) rows.add(Sheet.Row.heading(I18n.t("Past streams")));
            break;
        }
        int before = rows.size();
        List<Video> all = past.get(key);
        if (all == null) {
            if (!failed.isEmpty()) rows.add(says(failed, () -> { // OK asks again
                askAgain(key);
            }));
            return;
        }
        for (Video v : all) {
            if (onScreen.contains(v.key().toLowerCase(Locale.ROOT))) continue;
            Store.Progress p = store.get(v);
            boolean asks = p != null && p.resumable();
            Sheet.Row r = Sheet.Row.video(images, v, J.first(v.title, channel.name), Ui.dots(Ui.videoSubtitle(a, v, p), v.durationMs > 0 && !asks ? Ui.clock(v.durationMs) : null), () -> {
                if (!asks) onPick.accept(null, v, 0);
                else {
                    video = v;
                    sheet.page(J.first(v.title, channel.name), null);
                }
            }, asks).key(key(v));
            rows.add(r);
        }
        if (rows.size() == before) rows.add(says(I18n.t("No past streams yet."), () -> {}));
    }

    private static String key(Video v) {
        return "video:" + v.key();
    }

    private void whereFrom(List<Sheet.Row> rows) {
        Store.Progress p = store.get(video);
        java.util.function.ObjLongConsumer<Video> start = (v, at) -> onPick.accept(null, v, at);
        if (p != null && p.resumable()) rows.add(Ui.resumeRow(a, video, p, start));
        rows.add(Ui.startOverRow(a, video, start));
    }

    private void load(Channel c, String key) {
        waits.put(key, "");
        MultiView.pickerPool.execute(() -> {
            List<Video> got = null;
            String why = null;
            try {
                got = PastStreams.of(c);
                store.updateFrom(got);
            } catch (Exception e) {
                why = I18n.f("Couldn't load past streams (%s).", e.getMessage() == null ? "" : e.getMessage());
            }
            final List<Video> videos = got;
            final String failed = why;
            App.MAIN.post(() -> {
                if (videos != null) past.put(key, videos);
                waits.put(key, failed);
                if (open() && channel != null && key.equals(LiveState.key(channel))) sheet.refresh();
            });
        });
    }

    /** What is waited for (who's live, or a channel's past streams), on the screen's pill: this text, or none (null). */
    private static void wait(Activity a, String text) {
        ProgressPill pill = ProgressPill.of(a);
        if (text == null) pill.end("picker");
        else pill.begin("picker", text);
    }

    // ---------------- its pills ----------------

    /**
     * First the search, by name (owner, 2027-01-01). Then the service (with how many there are of each), where there's one to choose, and the order, which is Home's. They are
     * about everyone followed; in a group there is only the order, and it is that group's. The list of groups and
     * a channel's past streams have neither.
     */
    private List<Sheet.Filter> pills() {
        List<Sheet.Filter> out = new ArrayList<>();
        if (!followed.isEmpty()) out.add(Sheet.Filter.find("Search by name…", () -> channel == null && (tab != GROUPS || group != null), () -> query, text -> {
            query = text;
            most = ROWS;
        }));
        if (services.size() > 1) {
            Sheet.Filter f = Ui.serviceFilter(services, service, this::perService);
            java.util.function.BooleanSupplier whole = () -> tab != GROUPS && group == null && channel == null;
            out.add(new Sheet.Filter(f.icon, () -> whole.getAsBoolean() ? f.label.get() : null, () -> whole.getAsBoolean() && f.active.getAsBoolean(), f.choices, f.reset, f.serviceIcon));
        }
        RowOption order = RowOption.liveSort(store);
        java.util.function.IntSupplier at = () -> group == null ? Math.max(0, order.current()) : GroupSort.ALL.indexOf(group.sort);
        java.util.function.Supplier<String[]> names = () -> group == null ? order.names : Ui.labels(GroupSort.ALL, GroupSort::label);
        out.add(new Sheet.Filter(Icons.SORT, () -> channel == null && (tab != GROUPS || group != null) && sortable(perService()) ? I18n.t(names.get()[at.getAsInt()]) + " ▾" : null, () -> at.getAsInt() != 0, rows -> {
            String[] all = names.get();
            for (int i = 0; i < all.length; i++) {
                int to = i;
                rows.add(new Sheet.Row(Sheet.tick(i == at.getAsInt()) + I18n.t(all[i]), null, () -> {
                    if (group == null) order.set.accept(order.values[to]);
                    else if (store.setGroupSort(group.name, GroupSort.ALL.get(to))) group.sort = GroupSort.ALL.get(to);
                }, false));
            }
        }, null)); // a setting: Clear leaves it
        return out;
    }

    private Map<Service, Integer> perService() {
        Map<Service, Integer> n = new java.util.EnumMap<>(Service.class);
        for (Channel c : without(listed(null), onScreen)) n.merge(c.service, 1, Integer::sum);
        return n;
    }

    /** Whether there are streams to put in order: two or more, as on Home. */
    static boolean sortable(Map<Service, Integer> counts) {
        int n = 0;
        for (int one : counts.values()) n += one;
        return n >= 2;
    }

    // ---------------- what it lists ----------------

    /**
     * Those of {@code from} on a service, in the order chosen for live streams; or those in a group, in the order chosen
     * for that group, as its own page and Home have it.
     */
    static List<Channel> pickerList(Store store, List<Channel> from, Service service, Store.Group group, Map<String, Long> last) {
        List<Channel> out = new ArrayList<>();
        if (group != null) {
            Map<String, Channel> by = new java.util.HashMap<>();
            for (Channel c : from) by.put(LiveState.key(c), c);
            for (String k : group.keys) if (by.get(k) != null) out.add(by.get(k)); // as its custom order has them
            GroupSort.order(store, out, group.sort, MainActivity.groupVideos, last);
            return out;
        }
        for (Channel c : from) if (service == null || c.service == service) out.add(c);
        GroupSort.sortLive(store, out);
        return out;
    }

    /** The groups with someone in {@code channels} who isn't on screen already: what the Groups tab lists. */
    static List<Store.Group> groupsWith(List<Store.Group> groups, List<Channel> channels, Set<String> onScreen) {
        Set<String> keys = new HashSet<>();
        for (Channel c : without(channels, onScreen)) keys.add(LiveState.key(c));
        List<Store.Group> out = new ArrayList<>();
        for (Store.Group g : groups) if (!Collections.disjoint(g.keys, keys)) out.add(g);
        return out;
    }

    /** Those that aren't on screen already. */
    static List<Channel> without(List<Channel> live, Set<String> onScreen) {
        List<Channel> out = new ArrayList<>();
        for (Channel c : live) if (!onScreen.contains(LiveState.key(c))) out.add(c);
        return out;
    }

    /**
     * What the picker says with nothing to list. {@code looked}: the followed channels it looked among.
     * {@code silent}: services that gave no answer. {@code playing}: one that would be listed is on screen already; with
     * a service or a group chosen that says nothing about the others.
     */
    static String pickerNone(List<Store.Followed> looked, Set<Service> silent, boolean playing, Store.Group group, Service service) {
        if (looked.isEmpty() && group == null && service == null) return I18n.t("Follow channels to see them here");
        String why = unasked(looked, silent);
        if (why != null) return why;
        if (playing) return I18n.t(service != null || group != null ? "Nobody else here is live right now." : "Nobody else you follow is live right now.");
        return group != null ? I18n.t("Nobody in this group is live right now.") : Browse.noneFollowed(service);
    }

    /** What kept these channels from being looked at: their services gave no answer, or all of them need signing in first; null: nothing. */
    private static String unasked(List<Store.Followed> looked, Set<Service> silent) {
        Set<Service> ready = java.util.EnumSet.noneOf(Service.class), gone = java.util.EnumSet.noneOf(Service.class);
        for (Store.Followed f : looked) {
            if (Provider.usable(f.service)) ready.add(f.service);
            if (silent.contains(f.service)) gone.add(f.service);
        }
        if (ready.isEmpty() && !looked.isEmpty()) return I18n.t(Provider.of(looked.get(0).service).notReadyReason());
        gone.retainAll(ready);
        return gone.isEmpty() ? null : gone.size() > 1 && gone.equals(ready) ? Ui.unreachable((Service) null) : Ui.unreachable(gone);
    }

    /** The followed channels a service and a group narrow the picker to (null: all of them). */
    private static List<Store.Followed> lookedAt(List<Store.Followed> followed, Service service, Store.Group group) {
        List<Store.Followed> out = new ArrayList<>(followed);
        out.removeIf(f -> service != null && f.service != service || group != null && !group.keys.contains(LiveState.key(f)));
        return out;
    }

    /** The services the last check got no answer from about these; every one when there was none. */
    private static Set<Service> silent(List<Store.Followed> followed) {
        LiveState.Snapshot last = LiveState.read();
        return last == null ? java.util.EnumSet.allOf(Service.class) : last.silent(followed);
    }
}

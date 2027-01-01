package app.rewind;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The player screen: one to four streams, live or past, from any mix of services. Each stream is a
 * full {@link StreamView} with its own bars, chat and options, so a stream works the same whether it
 * fills the screen or shares it. With several, the highlighted one has the sound, the keys and the
 * chat; arrows move between them, Back keeps the highlighted one full screen.
 */
public class MultiView extends Activity implements StreamView.Host, App.Background {
    static final String EXTRA_CHANNEL = "channel";
    static final String EXTRA_CHANNELS = "channels";
    static final String EXTRA_VIDEO = "video";
    static final String EXTRA_START_MS = "start";
    static final String EXTRA_AT_LIVE = "atLive";
    static final String EXTRA_FOCUS = "focus";
    /** Opens the "Add a stream" picker straight away. */
    static final int MAX = 4;
    private static final long HUD_MS = 5000;
    /** Line-ups: web players start one after another so the TV isn't loading four pages at once. */
    private static final long WEB_STAGGER_MS = 1200;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Store store;
    private FrameLayout root;
    private final List<Pane> panes = new ArrayList<>();
    private int active;
    private int mainPane;
    private boolean focusLayout;
    private boolean allMuted;
    private boolean started;
    /** Behind another screen, which may be a player too (opened from this one's channel page). */
    private boolean stopped;
    /** Something changed meanwhile: laid out again as this screen comes back ({@link #settleWhenSeen}). */
    private boolean settleDue;

    @Override public boolean started() { return started; }
    /** Device status: one panel for the screen, with the highlighted stream's panels. */
    private DevicePanel device;
    private TextView hint;

    /** Recent past streams from followed channels for add/change and channel switcher. */
    /** Everyone's live streams as the picker last listed them, for five minutes: Add stream, then Change stream, asks once. Emptied with the other caches. */
    private static final Recent<Browse.LiveList> browseSeen = new Recent<>(3, 5 * 60_000);
    private static List<Video> followedPastCache;
    private static long followedPastCachedAt;
    private static String followedPastKey = "";

    static void clearCache() {
        // The caches are read and written on the main thread; a restore can come from a background thread.
        if (Looper.myLooper() != Looper.getMainLooper()) {
            new Handler(Looper.getMainLooper()).post(MultiView::clearCache);
            return;
        }
        followedPastCache = null;
        followedPastCachedAt = 0;
        followedPastKey = "";
        browseSeen.clear();
    }

    /** Called by Home once past streams finish loading so the stream switcher has them instantly. */
    static void seedPastCache(Store store, List<Video> videos) {
        if (store == null || videos == null) return;
        followedPastCache = new ArrayList<>(videos);
        followedPastCachedAt = System.currentTimeMillis();
        followedPastKey = followedCacheKey(store);
    }


    private static String followedCacheKey(Store store) {
        StringBuilder b = new StringBuilder();
        for (Service s : Service.values()) if (Provider.usable(s)) b.append(s.name()).append(',');
        b.append('|');
        for (Store.Followed f : store.allFollowed()) b.append(f.key().toLowerCase(java.util.Locale.ROOT)).append(',');
        b.append('|');
        for (Store.Followed h : store.hiddenChannels()) b.append(h.key().toLowerCase(java.util.Locale.ROOT)).append(',');
        return b.toString();
    }

    /** What's typed in the picker's search ({@code q}, lower case; empty: everything) is in one of these names or titles. */
    static boolean pickerMatch(String q, String... texts) {
        if (q.isEmpty()) return true;
        for (String t : texts) if (t != null && t.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        return false;
    }

    static boolean inGroup(Store.Group group, Channel c) {
        return group == null || group.keys.contains(LiveState.key(c));
    }

    static boolean inGroup(Store.Group group, Video v) {
        return group == null || group.keys.contains(LiveState.key(Ui.channelOf(v)));
    }

    /**
     * The picker's rows for who you follow, the same with and without a search: live channels first, then their
     * recent past streams ({@code past} null: none are offered), or the one kind {@code kind} says. Answers how many
     * rows it added.
     */
    private static int followedRows(Activity a, List<Sheet.Row> rows, Store store, String q, Service f, Store.Group group, String cat, Browse.Streams kind,
            Set<String> added, Set<String> excludeKeys, List<Channel> followed, List<Video> past, List<String> groupCats, java.util.function.Function<String, Sheet.Row> categoryRow,
            java.util.function.Consumer<Channel> onPickLive, java.util.function.Consumer<Video> onPickVideo) {
        int shown = 0;
        List<Channel> live = followed;
        // A group's own come in its order, as in its row on Home: its channels and its categories ({@code groupCats},
        // one row each from {@code categoryRow}) together, all before the past streams.
        if (group != null && kind.live()) {
            live = new ArrayList<>();
            for (Channel c : followed) if (inGroup(group, c)) live.add(c);
            GroupSort.order(store, live, group.sort, MainActivity.groupVideos);
            live = GroupSort.withCategories(store, live, groupCats, group.sort, MainActivity.groupVideos, CategoryLive::known);
        }
        if (kind.live()) for (Channel c : live) {
            if (f != null && c.service != f) continue;
            String ref = GroupSort.category(c);
            if (ref != null) {
                shown++;
                rows.add(categoryRow.apply(ref));
                continue;
            }
            if (cat != null && !Browse.matches(c.liveCategory, cat)) continue;
            if (!pickerMatch(q, c.name, c.login)) continue;
            if (!added.add(LiveState.key(c))) continue;
            shown++;
            String rowTitle = "★  " + c.name;
            String value = c.live ? liveValue(c) : "Following";
            rows.add(new Sheet.Row(rowTitle, value, () -> onPickLive.accept(c), false).named().badge(c.service, c.live).key(LiveState.key(c)));
        }
        if (past == null || cat != null || !kind.past()) return shown; // a past stream isn't in a category
        List<Video> pool = past;
        if (group != null) {
            List<Video> merged = new ArrayList<>();
            for (Video v : past) if (inGroup(group, v)) merged.add(v);
            for (String k : group.keys) {
                List<Video> gv = MainActivity.groupVideos.get(k);
                if (gv != null) merged.addAll(gv);
            }
            merged.sort((x, y) -> Long.compare(y.startedAt, x.startedAt));
            pool = merged;
        }
        Set<String> addedVid = new HashSet<>(excludeKeys);
        for (Video v : pool) {
            if (v.live || !Provider.shown(v.service)) continue;
            if (f != null && v.service != f) continue;
            if (!inGroup(group, v)) continue;
            if (!pickerMatch(q, v.channelName, v.channelLogin, v.title)) continue;
            if (!addedVid.add(v.key().toLowerCase(java.util.Locale.ROOT))) continue;
            shown++;
            String rowTitle = "🎞  " + J.first(v.channelName, v.channelLogin);
            String when = v.durationMs > 0 ? Ui.clock(v.durationMs) : null;
            if (q.isEmpty()) { // the whole list also says how much is left, or when it was
                Store.Progress pr = store.getFor(v);
                when = pr != null && pr.resumable() ? I18n.f("%s left", Ui.clock(pr.durationMs - pr.positionMs))
                        : Ui.join(v.durationMs > 0 ? Ui.clock(v.durationMs) : null, Ui.when(a, v.startedAt));
            }
            rows.add(new Sheet.Row(rowTitle, Ui.dots(I18n.t("Past"), when, v.title), () -> onPickVideo.accept(v), false).named().badge(v.service, false).key(v.key()));
        }
        return shown;
    }

    /** The stream picker's wait on the screen's pill: this text, or none (null). */
    private static void pickerWait(Activity a, String text) {
        ProgressPill pill = ProgressPill.of(a);
        if (text == null) pill.end("picker");
        else pill.begin("picker", text);
    }

    /** Dedicated background pool for live-stream picker fetches so single-thread player executors never block. */
    private static final ExecutorService pickerPool = Executors.newCachedThreadPool();

    /** What the picker is narrowed to: Search &amp; browse's filters (service, category, Following only; the language is the app's), and a group. */
    static final class PickerFilters {
        final Service[] service = {null};
        final Store.Group[] group = {null};
        final Browse.Cats cats = new Browse.Cats();
        boolean mine;
        /** Live streams, past ones or both (the pill is there where past streams are offered). */
        Browse.Streams streams = Browse.Streams.BOTH;
        String q = "";

        /** Channels of any streamer are searched for: something is typed, and neither a group, Following only nor Past streams keeps it to your own. */
        boolean searches() {
            return !q.isEmpty() && group[0] == null && !mine && streams.live();
        }

        /** The category live streams are listed of: none while something is typed (its pill is hidden) or only past streams show (a past stream isn't in one). */
        String category() {
            return q.isEmpty() && streams.live() ? cats.selected : null;
        }

        /** What a search of any streamer is for (the name and the service), or null when none is made. */
        String searchKey() {
            return searches() ? q + "|" + service[0] : null;
        }

        /** Live streams of any streamer are listed under yours (popular ones, or the category's): nothing is typed, and neither a group, Following only nor Past streams keeps it to your own. */
        boolean browses() {
            return q.isEmpty() && group[0] == null && !mine && streams.live();
        }
    }

    /** At most this many of everyone's live streams under your own: the list stays quick to draw and to scroll. */
    static final int BROWSE_MOST = 30;

    /**
     * The picker's pills, the same as Search &amp; browse's and in its order (service, category, Following only,
     * language), then live or past streams ({@code past}: where past ones are offered) and the group. Clear resets
     * them all, as there.
     */
    private static List<Sheet.Filter> pickerFilters(List<Service> services, List<Store.Group> groups,
                                                    List<Store.Followed> followed, PickerFilters at, boolean past, Runnable onChanged) {
        List<Sheet.Filter> out = new ArrayList<>();
        Service[] filterRef = at.service;
        Store.Group[] groupRef = at.group;
        if (services.size() > 1) out.add(Ui.serviceFilter(services, filterRef, onChanged));
        out.add(new Sheet.Filter(Icons.GRID, () -> Browse.categoryLabel(at.cats.selected), () -> at.cats.selected != null,
                rows -> at.cats.rows(rows, onChanged),
                () -> {
                    at.cats.pick(null);
                    onChanged.run();
                }).when(() -> at.streams.live() && Browse.categoryVisible(at.q, at.cats)));
        Runnable followingOnly = () -> {
            at.mine = !at.mine;
            onChanged.run();
        };
        out.add(Sheet.Filter.toggle(Icons.PEOPLE, () -> Browse.followLabel(at.mine), () -> at.mine, followingOnly, followingOnly));
        out.add(new Sheet.Filter(Icons.LANGUAGE, Browse::languageLabel, () -> !Provider.language().isEmpty(),
                rows -> Browse.languageRows(rows, onChanged),
                () -> {
                    if (Browse.anyLanguage()) onChanged.run();
                }).when(() -> Browse.languagesAmong(filterRef[0], services)));
        if (past) {
            java.util.function.Consumer<Browse.Streams> show = s -> {
                at.streams = s;
                onChanged.run();
            };
            out.add(new Sheet.Filter(Icons.FILM, () -> I18n.t(at.streams.label) + " ▾", () -> at.streams != Browse.Streams.BOTH,
                    rows -> Browse.Streams.rows(rows, at.streams, show), () -> show.accept(Browse.Streams.BOTH)));
        }
        if (!groups.isEmpty()) {
            out.add(new Sheet.Filter(Icons.FOLDER,
                    () -> (groupRef[0] == null ? I18n.t("All groups") : groupRef[0].name) + " ▾",
                    () -> groupRef[0] != null,
                    rows -> {
                        rows.add(new Sheet.Row(Sheet.tick(groupRef[0] == null) + I18n.t("All groups"), null, () -> {
                            if (groupRef[0] != null) {
                                groupRef[0] = null;
                                onChanged.run();
                            }
                        }, false));
                        Ui.groupChoices(rows, groups, followed, at.cats.mine, groupRef[0], g -> {
                            groupRef[0] = g;
                            onChanged.run();
                        });
                    },
                    () -> {
                        groupRef[0] = null;
                        onChanged.run();
                    }));
        }
        return out;
    }

    /** A category found by name: choosing it lists who's live in it (the pop-up stays open). */
    static Sheet.Row categoryRow(String ref, Runnable choose) {
        return categoryRow(ref, CategoryLive.known(ref), choose);
    }

    private static Sheet.Row categoryRow(String ref, CategoryLive.Counts counts, Runnable choose) {
        return new Sheet.Row(Category.name(ref), categoryValue(counts), choose, true).named().iconFirst(Category.service(ref));
    }

    /** What a category's row says: that it is one, and how many watch it when that's known (found ones are listed the most watched first). */
    static String categoryValue(CategoryLive.Counts n) {
        return Ui.join("Category", n == null || n.channels == 0 ? null : Ui.categoryCounts(n));
    }

    /** What a live channel's row says beside its name: how many watch (or that it's live), and its title. */
    private static String liveValue(Channel c) {
        return Ui.dots(c.viewers > 0 ? I18n.f("%s watching", Ui.count(c.viewers)) : I18n.t("Live"), c.liveTitle);
    }

    /** A live (or searched-for) channel of any streamer as a row of the picker. */
    private static Sheet.Row channelRow(Activity a, Channel c, java.util.function.Consumer<Channel> onPickLive) {
        // YouTube's search doesn't say who is live: plays the live stream if there is one.
        boolean liveKnown = c.service != Service.YOUTUBE;
        String value = c.live ? liveValue(c) : liveKnown ? "Offline" : "Plays its live stream if it has one";
        return new Sheet.Row(c.name, value, () -> {
            if (!c.live && liveKnown) {
                Ui.notice(a, I18n.f("%s doesn't seem to be live; trying anyway…", c.name));
            }
            onPickLive.accept(c);
        }, false).named().badge(c.service, c.live).key(LiveState.key(c));
    }

    /** What the picker says when it has nothing to list (nothing typed, or a group chosen). {@code unreachable}: everyone's live streams were asked for and no service answered. */
    static String pickerNone(Store.Group g, String cat, boolean mine, Service f, boolean unreachable) {
        if (unreachable) return Ui.unreachable(f);
        if (g != null && cat == null) return I18n.t("No streams in this group yet");
        if (cat != null || !mine) return Browse.none(cat, mine || g != null, f); // live streams were looked for (a group's are your own)
        return f == null ? I18n.t("No followed streams available") : I18n.f("No followed %s streams available", f.label);
    }

    /**
     * Unified stream picker (used for Add stream, Change stream, and Switch channel).
     * Shows followed live channels first, followed by recent past streams from followed channels;
     * typing searches any streamer across all services or filtered by the selected service chip.
     */
    private static Sheet openStreamPicker(Activity a, String title, Store store, Set<String> excludeKeys, Handler main,
                                          java.util.function.Consumer<Channel> onPickLive,
                                          java.util.function.Consumer<Video> onPickVideo) {
        final String cacheKey = followedCacheKey(store);
        List<Channel> cached = savedFollowedLive(store);
        List<Video> cachedPast = followedPastCache != null
                && cacheKey.equals(followedPastKey)
                && System.currentTimeMillis() - followedPastCachedAt < 5 * 60_000
                ? new ArrayList<>(followedPastCache) : null;
        // Shown at once, then checked again when who's live is due (owner, 2026-12-21: adding a stream while watching
        // one showed the list kept from the last check, with nothing saying it was out of date or checking).
        final boolean[] loading = {cached == null || LiveState.due()};
        // Past streams load only when the picker offers them: otherwise there's nothing to wait for (or "nothing found" never shows)
        final boolean[] loadingPast = {cachedPast == null && onPickVideo != null};
        final List<Channel>[] followedRef = new List[]{cached != null ? cached : new ArrayList<>()};
        final List<Video>[] pastRef = new List[]{cachedPast != null ? cachedPast : new ArrayList<>()};
        final PickerFilters at = new PickerFilters();
        at.cats.mine = store.categories();
        final Service[] filterRef = at.service;
        final Store.Group[] groupRef = at.group;
        final List<Channel>[] foundRef = new List[]{new ArrayList<>()};
        // The categories named like what's typed (a Category.ref each): listed above the channels, as in Search & browse.
        final List<String>[] catsFound = new List[]{new ArrayList<>()};
        final boolean[] searching = {false};
        // What the search under way (or answered) is for: the name and the service. Another pill doesn't ask again.
        final String[] searchFor = {null};
        final int[] genRef = {0};
        // Everyone's live streams, under your own: popular ones, or the category's (as Search & browse lists them).
        final List<Channel>[] browseRef = new List[]{new ArrayList<>()};
        final boolean[] browsing = {false}, unreachable = {false};
        // What browseRef holds (or is being asked for): the same filters again ask nothing.
        final String[] browseFor = {null};
        final int[] browseGen = {0}, catGen = {0};
        final Service[] catsFor = {null};
        final Sheet[] sheetRef = {null};
        // A category of the group picked has been counted again: its row is drawn with the count.
        final Runnable[] groupCats = {null};
        groupCats[0] = CategoryLive.gathered(() -> { // once for the answers that come together
            if (sheetRef[0] != null && sheetRef[0].getParent() != null && !a.isFinishing()) sheetRef[0].refresh();
        });

        final List<Service> services = new ArrayList<>();
        for (Provider p : Provider.readyOnes()) services.add(p.service());
        final List<Store.Group> groups = store.groups();
        final List<Store.Followed> allFollowed = Ui.shownFollowed(store);
        final java.util.function.BooleanSupplier open = () -> !a.isFinishing() && sheetRef[0] != null && sheetRef[0].getParent() != null;

        final Runnable runSearch = () -> {
            final String q = at.q;
            if (!at.searches()) {
                searching[0] = false;
                foundRef[0] = new ArrayList<>();
                if (sheetRef[0] != null) sheetRef[0].refresh();
                return;
            }
            final Service f = filterRef[0];
            final int gen = ++genRef[0];
            searching[0] = true;
            if (sheetRef[0] != null) sheetRef[0].refresh();
            List<Provider> ps = Browse.providers(f);
            pickerPool.execute(() -> {
                List<String> named = Category.refs(Browse.categoriesByViewers(q, ps));
                main.post(() -> {
                    if (gen != genRef[0] || sheetRef[0] == null || a.isFinishing() || named.equals(catsFound[0])) return;
                    catsFound[0] = named;
                    sheetRef[0].refresh();
                });
            });
            pickerPool.execute(() -> {
                List<java.util.concurrent.Callable<List<Channel>>> asks = new ArrayList<>();
                for (Provider p : ps) asks.add(() -> p.search(q));
                // Each service's channels are listed as soon as it answers: a slow one doesn't hold back the rest.
                Workers.asTheyFinish(asks, (lists, failures, last) -> {
                    if (gen != genRef[0]) return false;
                    List<Channel> live = new ArrayList<>(), off = new ArrayList<>();
                    Browse.inTurn(lists, c -> {
                        c.bio = "";
                        (c.live ? live : off).add(c);
                    });
                    live.addAll(off);
                    main.post(() -> {
                        if (gen != genRef[0] || sheetRef[0] == null || a.isFinishing()) return;
                        searching[0] = !last;
                        foundRef[0] = live;
                        sheetRef[0].refresh();
                    });
                    return true;
                });
            });
        };

        // Everyone's live streams for the filters as they are now: kept ones at once, else asked for. Nothing is asked
        // while the list is kept to your own (Following only, a group) or a name is typed, and what's here stays for
        // when it isn't any more; the same filters again ask nothing.
        final Runnable runBrowse = () -> {
            if (!at.browses()) return;
            final String topic = at.cats.selected;
            final Service only = filterRef[0];
            final String key = Browse.seenKey(topic, false, only);
            if (key.equals(browseFor[0])) return;
            final int gen = ++browseGen[0];
            browseFor[0] = key;
            unreachable[0] = false;
            Browse.LiveList seen = browseSeen.get(key, System.currentTimeMillis());
            browsing[0] = seen == null;
            browseRef[0] = seen == null ? new ArrayList<>() : Store.dropHidden(seen.channels); // hidden since: still left out
            if (seen != null) return;
            List<Provider> ps = Browse.providers(only);
            pickerPool.execute(() -> Workers.asTheyFinish(Browse.asks(ps, topic), (sofar, failures, last) -> {
                if (gen != browseGen[0]) return false;
                Browse.LiveList got = Browse.listed("", topic, false, null, Browse.answered(sofar), null);
                main.post(() -> {
                    if (gen != browseGen[0] || !open.getAsBoolean()) return;
                    if (last && failures == 0) browseSeen.put(key, got, System.currentTimeMillis()); // a list missing a service isn't kept
                    if (last && failures > 0) browseFor[0] = null; // nor counted as loaded: the next change asks again
                    boolean more = got.channels.size() != browseRef[0].size();
                    browsing[0] = !last;
                    unreachable[0] = last && failures >= ps.size();
                    browseRef[0] = got.channels;
                    if (more || last) sheetRef[0].refresh(); // an answer that adds nothing draws nothing
                });
                return true;
            }));
        };

        // The categories of the service chosen, where it has a menu of them: its starting ones at once, its popular ones once they're in.
        final Runnable loadCats = () -> {
            final int gen = ++catGen[0];
            catsFor[0] = filterRef[0];
            at.cats.forService(Browse.categoryService(filterRef[0]));
            if (!at.cats.menu()) return;
            List<Provider> ps = Browse.providers(filterRef[0]);
            pickerPool.execute(() -> {
                Set<String> extra = Browse.topCategories(ps);
                main.post(() -> {
                    if (gen != catGen[0] || !open.getAsBoolean()) return;
                    int change = at.cats.loaded(extra);
                    if (change == Browse.Cats.DROPPED) runBrowse.run(); // the category picked isn't one of this service's
                    if (change == Browse.Cats.DROPPED) sheetRef[0].refresh();
                    else if (change == Browse.Cats.MORE) sheetRef[0].pills(); // the menu has more in it: the rows are the same
                });
            });
        };

        // A category was chosen, or Back returned from one: the list for these words (typed in the box, which lists; the same words: listed here).
        final Browse.Trail trail = new Browse.Trail();
        final java.util.function.Consumer<String> listAgain = words -> {
            Sheet s = sheetRef[0];
            if (s == null) return;
            if (!words.contentEquals(s.searchBox().getText())) {
                s.searchBox().setText(words);
                return;
            }
            runBrowse.run();
            s.refresh();
        };
        // A category's row was chosen: who's live in it is listed (everyone's: no group keeps the list to your own), and Back returns.
        final java.util.function.Consumer<String> enterCategory = ref -> {
            Service its = Category.service(ref);
            trail.chose(at.q, filterRef[0], at.cats.selected, groupRef[0], ref);
            groupRef[0] = null;
            if (Browse.categoryService(filterRef[0]) != its) { // its service's streams: the service pill goes to it
                filterRef[0] = its;
                loadCats.run();
            }
            at.cats.choose(Category.name(ref));
            listAgain.accept(""); // its live streams, with nothing typed any more
        };
        // The categories for what's typed as rows (Following only: the ones you follow, typed or not); says how many.
        final java.util.function.ToIntFunction<List<Sheet.Row>> yourCategories = rows -> {
            int n = 0;
            if (!at.streams.live()) return n; // past streams only: a category lists who's live in it
            for (String ref : at.mine ? at.cats.mineNamed(at.q) : catsFound[0]) {
                if (!at.cats.offers(ref)) continue;
                n++;
                rows.add(categoryRow(ref, () -> enterCategory.accept(ref)));
            }
            return n;
        };

        // Before the first rows are drawn: kept lists are in them at once, and the pill says what's still on its way.
        loadCats.run();
        runBrowse.run();
        sheetRef[0] = Sheet.show(a, title, rows -> {
            String q = at.q.toLowerCase(java.util.Locale.ROOT);
            Service f = filterRef[0];
            Store.Group g = groupRef[0];
            String cat = at.category();
            Browse.Streams kind = at.streams;
            // A category chosen from its row has no pill: the list says whose streams these are, as Search's heading does.
            if (cat != null && !at.cats.menu()) rows.add(Sheet.Row.heading(I18n.f("%s on %s", I18n.t(cat), Browse.categoryService(f).label)));
            // What's still on its way: the screen's pill says so, while the rows already here stay put.
            pickerWait(a, searching[0] ? (f == null ? I18n.t("Searching channels…") : I18n.f("Searching %s…", f.label))
                    : q.isEmpty() && loading[0] && kind.live() ? I18n.t("Checking who's live…")
                    : q.isEmpty() && loadingPast[0] && onPickVideo != null && cat == null && kind.past() ? I18n.t("Loading followed past streams…")
                    : browsing[0] && at.browses() ? I18n.t("Loading live streams…") : null);
            Set<String> added = new HashSet<>(excludeKeys);
            // A group's categories: one row each among its own channels, in its order, saying how many watch; choosing
            // one lists who's live in it to pick from (owner, 2026-12-24), and Back returns to the group.
            List<String> itsCats = new ArrayList<>();
            if (g != null && q.isEmpty() && kind.live() && cat == null) {
                for (String ref : CategoryLive.first(Store.shownCats(g, at.cats.mine))) if (at.cats.offers(ref)) itsCats.add(ref);
            }
            int shown = followedRows(a, rows, store, q, f, g, cat, kind, added, excludeKeys, followedRef[0], onPickVideo == null ? null : pastRef[0],
                    itsCats, ref -> categoryRow(ref, CategoryLive.counts(ref, groupCats[0]), () -> enterCategory.accept(ref)), onPickLive, onPickVideo);
            if (q.isEmpty() || g != null) {
                // 2. Everyone's live streams, under your own
                int listed = 0;
                if (at.browses()) for (Channel c : browseRef[0]) {
                    if (listed >= BROWSE_MOST) break;
                    if (f != null && c.service != f) continue;
                    if (!added.add(LiveState.key(c))) continue;
                    listed++;
                    rows.add(channelRow(a, c, onPickLive));
                }
                // Following only: the categories you follow too, as in Search (one chosen lists who's live in it).
                if (at.mine && g == null && cat == null) listed += yourCategories.applyAsInt(rows);
                boolean waiting = loading[0] && kind.live() || loadingPast[0] && cat == null && kind.past() || browsing[0] && at.browses();
                if (!waiting && shown + listed == 0) {
                    rows.add(new Sheet.Row(kind.live() ? pickerNone(g, cat, at.mine, f, unreachable[0] && at.browses()) : I18n.t("No past streams yet."), "Search streamers or categories…", () -> {
                        if (sheetRef[0] != null) sheetRef[0].focusSearch();
                    }, true));
                }
                return;
            }
            // 3. The categories named like it (Following only: yours), then search results from any streamer
            shown += yourCategories.applyAsInt(rows);
            if (at.searches()) for (Channel c : foundRef[0]) {
                if (f != null && c.service != f) continue;
                if (!added.add(LiveState.key(c))) continue;
                shown++;
                rows.add(channelRow(a, c, onPickLive));
            }
            if (!searching[0] && shown == 0) {
                rows.add(new Sheet.Row(at.mine || !kind.live() ? I18n.f("None of the channels you follow match \"%s\".", at.q) : I18n.t("No channels found"),
                        "Try another name or service", () -> {
                    if (sheetRef[0] != null) sheetRef[0].focusSearch();
                }, true));
            }
        }).search("Search streamers or categories…", text -> {
            at.q = text;
            main.removeCallbacks(runSearch);
            searchFor[0] = at.searchKey();
            if (!at.searches()) {
                genRef[0]++;
                searching[0] = false;
                foundRef[0] = new ArrayList<>();
                catsFound[0] = new ArrayList<>();
                runBrowse.run(); // the name is gone: everyone's live streams for the filters as they are now
                if (sheetRef[0] != null) sheetRef[0].refresh();
            } else {
                searching[0] = true;
                if (sheetRef[0] != null) sheetRef[0].refresh();
                main.postDelayed(runSearch, Ui.TYPING_MS);
            }
        }).filters(pickerFilters(services, groups, allFollowed, at, onPickVideo != null, () -> {
            if (filterRef[0] != catsFor[0]) loadCats.run(); // another service: its categories
            if (at.mine) at.cats.front(Browse.categoriesOf(Browse.on(followedRef[0], filterRef[0]))); // the ones your channels are live in come first
            String want = at.searchKey();
            if (!java.util.Objects.equals(want, searchFor[0])) { // not the language or a category: the same channels have that name
                main.removeCallbacks(runSearch);
                genRef[0]++;
                searchFor[0] = want;
                searching[0] = want != null;
                foundRef[0] = java.util.Collections.emptyList();
                catsFound[0] = new ArrayList<>();
                if (want != null) main.post(runSearch);
            }
            runBrowse.run();
        })).backFirst(() -> {
            // A category chosen from a search: Back is that search again, and only the next Back closes the menu.
            Browse.Chosen from = trail.back(at.q, Browse.categoryService(filterRef[0]), at.cats.selected);
            if (from == null) return false;
            filterRef[0] = from.filter;
            groupRef[0] = from.group;
            loadCats.run();
            if (from.category != null) at.cats.choose(from.category);
            listAgain.accept(from.query);
            sheetRef[0].focusSearch();
            return true;
        }).onClose(() -> {
            CategoryLive.forget(groupCats[0]);
            genRef[0]++;
            browseGen[0]++;
            catGen[0]++;
            main.removeCallbacks(runSearch);
            pickerWait(a, null);
        });

        if (loading[0]) {
            Runnable[] load = new Runnable[1];
            load[0] = () -> {
                LiveState.Result r = checkFollowedLive(store);
                List<Channel> fresh = followedOrder(r.liveToShow());
                main.post(() -> {
                    // Out of time while another screen's check is on its way: what the last check said (if anything)
                    // stays shown, still "checking", and that check's answer is taken when it ends (not a second check).
                    loading[0] = r.pending != null;
                    if (a.isFinishing() || sheetRef[0] == null || sheetRef[0].getParent() == null) return;
                    if (r.pending == null || r.answered) followedRef[0] = fresh;
                    sheetRef[0].refresh();
                    if (r.pending != null) r.pending.thenRun(() -> main.post(() -> {
                        if (!a.isFinishing() && sheetRef[0] != null && sheetRef[0].getParent() != null) pickerPool.execute(load[0]);
                    }));
                });
            };
            pickerPool.execute(load[0]);
        }
        if (onPickVideo != null && cachedPast == null) {
            pickerPool.execute(() -> {
                List<Video> past = loadFollowedPast(store);
                main.post(() -> {
                    followedPastCache = past;
                    followedPastCachedAt = System.currentTimeMillis();
                    followedPastKey = cacheKey;
                    loadingPast[0] = false;
                    if (a.isFinishing() || sheetRef[0] == null || sheetRef[0].getParent() == null) return;
                    pastRef[0] = past;
                    sheetRef[0].refresh();
                });
            });
        }
        return sheetRef[0];
    }

    /** Recent past streams from followed channels, interleaved across services and sorted newest first. */
    static List<Video> loadFollowedPast(Store store) {
        List<Store.Followed> all = store.allFollowed();
        all.removeIf(f -> !Provider.usable(f.service));
        List<List<Store.Followed>> lists = new ArrayList<>(MainActivity.byService(all).values());
        List<Channel> targets = new ArrayList<>();
        for (Store.Followed f : MainActivity.takeTurns(lists, new int[lists.size()], MainActivity.PAST_CHANNELS)) targets.add(f.channel());
        if (targets.isEmpty()) return new ArrayList<>();
        int perChannel = targets.size() <= 4 ? 6 : 3;
        Workers.Batch pool = Workers.batch();
        List<Video> found = new ArrayList<>();
        try {
            List<Future<List<Video>>> fs = new ArrayList<>();
            for (Channel c : targets) fs.add(pool.submit(() -> Provider.of(c.service).videos(c)));
            for (Future<List<Video>> f : fs) {
                try {
                    int n = 0;
                    for (Video v : f.get(6, java.util.concurrent.TimeUnit.SECONDS)) {
                        if (v.live) continue;
                        found.add(v);
                        if (++n >= perChannel) break;
                    }
                } catch (Exception ignored) {
                }
            }
        } finally {
            pool.shutdownNow();
        }
        Collections.sort(found, (a, b) -> Long.compare(b.startedAt, a.startedAt));
        return found.size() > 24 ? new ArrayList<>(found.subList(0, 24)) : found;
    }

    /** Followed channels that are currently live, sorted by viewers across all usable services. */
    static List<Channel> loadFollowedLive(Store store) {
        return followedOrder(checkFollowedLive(store).live());
    }

    /**
     * The check home and the pop-ups share: a recent one as it is, else every service gets 6 seconds to answer. Out of
     * time while another screen's check is on its way: an older answer, said by {@link LiveState.Result#pending}.
     */
    static LiveState.Result checkFollowedLive(Store store) {
        return LiveState.check(store.allFollowed(), null, LiveState.freshMs(), 6000, null);
    }

    /**
     * What the last check of who's live (whoever made it) says about followed channels, listed as {@link #loadFollowedLive}
     * lists them; null when there's none, or it didn't answer for every followed channel. One list for every screen.
     */
    static List<Channel> savedFollowedLive(Store store) {
        LiveState.Snapshot s = LiveState.read();
        if (s == null) return null;
        List<String> keys = new ArrayList<>();
        List<Channel> live = new ArrayList<>();
        for (Store.Followed f : store.allFollowed()) {
            if (!Provider.usable(f.service)) continue;
            keys.add(LiveState.key(f));
            Channel c = s.live.get(LiveState.key(f));
            if (c != null) live.add(c);
        }
        return s.covers(keys) ? followedOrder(live) : null;
    }

    /** Most watched first, hidden channels left out, each once. */
    private static List<Channel> followedOrder(List<Channel> fl) {
        Collections.sort(fl, (a, b) -> Long.compare(b.viewers, a.viewers));
        fl = Store.dropHidden(fl);
        List<Channel> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Channel c : fl) if (seen.add(LiveState.key(c))) {
            c.bio = "following";
            out.add(c);
        }
        return out;
    }

    // ---------------- opening ----------------

    /** Opens the player screen with one stream: a live channel, or a past stream (or recording) from a spot. */
    static void play(Activity a, Channel c, Video v, long startMs, boolean atLive) {
        Intent i = new Intent(a, MultiView.class);
        if (v != null) {
            i.putExtra(EXTRA_VIDEO, v);
            i.putExtra(EXTRA_START_MS, startMs);
            i.putExtra(EXTRA_AT_LIVE, atLive);
        } else i.putExtra(EXTRA_CHANNEL, c);
        a.startActivity(i);
    }

    static void openLineup(Activity a, Store.Lineup l) {
        if (l == null || l.channels.isEmpty()) return;
        applyChatColumn(new Store(a), l);
        openChannels(a, l.channels, l.focus);
    }

    static void openChannels(Context c, List<Channel> channels, boolean focus) {
        if (channels == null || channels.isEmpty()) return;
        Intent i = new Intent(c, MultiView.class);
        i.putExtra(EXTRA_CHANNELS, new ArrayList<>(channels.subList(0, Math.min(MAX, channels.size()))));
        i.putExtra(EXTRA_FOCUS, focus);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    /** Zaps this stream to the next (+1) or previous (-1) followed live channel (or opens the picker). */
    static void zap(StreamView s, int dir) {
        if (s.channel() == null || zapChecking) return;
        List<Channel> saved = LiveState.due() ? null : savedFollowedLive(s.store);
        if (saved != null) {
            zapTo(s, dir, saved);
            return;
        }
        // Who's live is due: this press is a reason to check (said as Home says it), then it zaps.
        zapChecking = true;
        ProgressPill pill = ProgressPill.of(s.a);
        String key = ProgressPill.key("zap", s.a);
        pill.begin(key, I18n.t("Checking who's live…"));
        pickerPool.execute(() -> {
            List<Channel> found = new ArrayList<>();
            try {
                found = loadFollowedLive(s.store);
            } catch (RuntimeException e) { // else no press would zap again until Sidestream restarts
                Crashes.warn("Zap: Who's live couldn't be checked", e);
            }
            final List<Channel> fresh = found;
            App.MAIN.post(() -> {
                zapChecking = false;
                pill.end(key);
                zapTo(s, dir, fresh);
            });
        });
    }

    /** A check for a zap is on its way: more presses meanwhile don't start more, or zap again when it answers. */
    private static boolean zapChecking;

    /** The check can take a few seconds: it is the stream that was zapped that changes, wherever the highlight is by then, or none once that one has gone. */
    private static void zapTo(StreamView s, int dir, List<Channel> followedLive) {
        if (s.isFinishing() || s.isDestroyed() || s.channel() == null) return;
        MultiView on = (MultiView) s.a;
        List<Channel> live = new ArrayList<>();
        for (Channel c : followedLive) {
            if (c.live && Provider.shown(c.service) && !s.store.isHidden(c)) live.add(c);
        }
        Channel target = zapTarget(live, s.channel(), on.showing(), dir);
        if (target == null) {
            if (on.isActive(s)) on.pick(false); // the picker changes the highlighted stream
            return;
        }
        Ui.notice(on, target.name + " · " + target.service.label);
        Ui.CHECKING.forget(on); // a stream still being checked for this screen isn't opened over this one
        on.switchTo(s, target);
    }

    /**
     * The live channel {@code dir} on from {@code current}, round the end; never one on screen already beside it
     * ({@code showing}: the streams' keys, lower case). Null with fewer than two to go between.
     */
    static Channel zapTarget(List<Channel> live, Channel current, Set<String> showing, int dir) {
        List<Channel> open = new ArrayList<>();
        int idx = -1;
        for (Channel c : live) {
            if (c.key().equalsIgnoreCase(current.key())) idx = open.size();
            else if (showing.contains(LiveState.key(c))) continue;
            open.add(c);
        }
        if (open.size() < 2) return null;
        return open.get(idx < 0 ? 0 : (idx + dir + open.size()) % open.size());
    }

    /** The sleep timer was set or turned off: every bar says so. */
    void sleepChanged() {
        updateEndChecks(); // a live stream's end is looked for now, or no longer
        for (Pane p : panes) if (p.s != null) p.s.factsChanged();
    }

    /** What's done when a live stream ends was changed. */
    void updateEndChecks() {
        for (Pane pane : panes) if (pane.s != null) pane.s.updateEndChecks();
    }

    /** The streams on screen now, by their keys. */
    private Set<String> showing() {
        Set<String> keys = new HashSet<>();
        for (Pane p : panes) keys.add(p.s.key());
        return keys;
    }

    /** A stream that should be playing but hasn't moved for this long gets reloaded where it was. */
    private static final long STALL_MS = 20_000;
    private static final long WATCH_EVERY_MS = 5_000;

    /** Checks every stream keeps moving (a stalled player or page is reloaded in place). */
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            main.postDelayed(this, WATCH_EVERY_MS);
            if (!started) return;
            boolean recover = store.autoRecover();
            long now = android.os.SystemClock.uptimeMillis();
            stayAwake(now);
            for (Pane p : new ArrayList<>(panes)) {
                StreamView s = p.s;
                if (s.released) continue;
                if (!recover || !s.expectPlaying()) {
                    s.resetProgress();
                    continue;
                }
                if (s.stall.due(now, STALL_MS, STALL_MS + WATCH_EVERY_MS * 2)) {
                    s.stall.reloaded(now);
                    s.recover();
                    break; // one at a time: a TV that's struggling isn't helped by reloading everything at once
                }
                if (s.stall.spent(now, STALL_MS, STALL_MS + WATCH_EVERY_MS * 2)) s.stopped();
            }
        }
    };

    // ---------------- keeping the TV awake ----------------

    /** With nothing playing (paused, ended, failed) the TV is kept awake this long, then it may sleep as it usually does. */
    static final long AWAKE_IDLE_MS = 5 * 60_000L;
    /** When a stream was last playing (uptime ms), and whether the screen is being kept on. */
    private long lastPlayedAt = android.os.SystemClock.uptimeMillis();
    private boolean awake = true;

    /**
     * Whether the screen is kept on: while any stream plays (Audio only too: its sound stops when the TV sleeps), and
     * for a while after the last one stopped.
     */
    static boolean keepAwake(boolean playing, long now, long lastPlayedAt) {
        return playing || now - lastPlayedAt < AWAKE_IDLE_MS;
    }

    private void stayAwake(long now) {
        boolean playing = false;
        for (Pane p : panes) if (p.s != null && !p.s.released && p.s.playingNow()) playing = true;
        if (playing) lastPlayedAt = now;
        boolean keep = keepAwake(playing, now, lastPlayedAt);
        if (keep == awake) return;
        awake = keep;
        if (keep) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private final Runnable hideHud = () -> {
        hint.setVisibility(View.GONE);
        for (Pane p : panes) p.badge.setVisibility(View.GONE);
        liftBars();
    };

    /** While the key bar shows along the bottom, the bars of the streams at the bottom (name, seek bar) and the screen's messages sit above it. */
    private void liftBars() {
        int h = hintsTall = hintsTall();
        int[][] r = rects();
        for (int i = 0; i < panes.size() && i < r.length; i++) {
            Pane p = panes.get(i);
            if (p.s != null && !p.s.released) p.s.health().liftBars(atBottom(r[i], root.getHeight()) ? h : 0);
        }
        liftMessages(h);
    }

    private int hintsTall;

    /** How tall the key bar is while it shows over several streams (px); 0 when it doesn't. */
    private int hintsTall() {
        if (hint.getVisibility() != View.VISIBLE || panes.size() < 2) return 0;
        if (hint.getHeight() > 0) return hint.getHeight();
        hint.measure(View.MeasureSpec.makeMeasureSpec(Math.max(1, root.getWidth()), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)); // not laid out yet: as tall as it will be
        return hint.getMeasuredHeight();
    }

    /** "Lowered to 480p" and the like sit above whatever is along the screen's bottom: the key bar ({@code hints} px), and a stream's own bar. */
    private void liftMessages(int hints) {
        int over = hints;
        int[][] r = rects();
        for (int i = 0; i < panes.size() && i < r.length; i++) {
            StreamView s = panes.get(i).s;
            if (s != null && !s.released && s.health() != null && atBottom(r[i], root.getHeight())) over = Math.max(over, s.health().footTaken(Ui.dp(this, 8)));
        }
        ProgressPill.of(this).over(over);
    }

    @Override
    public void barMoved() {
        liftMessages(hintsTall); // as last worked out: this can come in the middle of a layout, no time to measure
    }

    /** A pane reaching the screen's bottom edge (within a pixel or two of rounding). */
    static boolean atBottom(int[] rect, int screenHeight) {
        return screenHeight > 0 && rect[1] + rect[3] >= screenHeight - 2;
    }

    // ---------------- chat in a column of its own ----------------

    /** With several streams, the highlighted stream's chat sits here, beside the streams and never over them. */
    private FrameLayout chatColumn;
    private TextView columnNote;
    private static final String COLUMN_NOTE = "The picked stream's chat shows here";
    private static final String COLUMN_NOTE_IN_PAGE = "Twitch shows this past stream's chat in its own player. Watch it full screen to see the chat";
    private boolean chatSizeChanged;

    /** Lays the chat of everything that's playing out again, as its settings are now. */
    private final Runnable placeChat = () -> {
        List<StreamView> on = new ArrayList<>();
        for (Pane pane : panes) if (pane.s != null && !pane.s.released) on.add(pane.s);
        if (chatSizeChanged) for (StreamView s : on) s.chatTextSizeChanged();
        chatSizeChanged = false;
        if (stopped) settleDue = true;
        else ChatMenu.apply(on);
    };

    private final Runnable refreshFilters = () -> {
        for (Pane pane : panes) if (pane.s != null && !pane.s.released) pane.s.refreshChatFilters();
    };

    /** Settings changed while something plays (in its options, in Settings or on the phone page): what's on screen follows. */
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener columnPrefs = (sp, key) -> {
        if (key == null || "evenVolume".equals(key)) store.evenVolume();
        if ("liveEnd".equals(key) || "liveRaid".equals(key) || key == null) updateEndChecks();
        if (chatFilterKey(key)) {
            main.removeCallbacks(refreshFilters); // several can change at once (a restored backup): gone through once for all
            main.post(refreshFilters);
        }
        if (("mvChatSide".equals(key) || "chatArea".equals(key)) && columnShown()) main.post(this::settleWhenSeen);
        // chat moved, resized or on another background, from its options, Settings or the phone page: what's playing follows
        if (chatPlaceKey(key, columnShown())) {
            if ("chatSize".equals(key)) chatSizeChanged = true;
            main.removeCallbacks(placeChat); // a place is saved in two parts: laid out once for both
            main.post(placeChat);
        }
        // chat shown or hidden on the phone page: the column comes or goes
        if ("liveChat".equals(key) || "chat".equals(key)) main.post(this::settleWhenSeen); // each stream's chat starts or stops too
        // panels moved, shown or hidden: the corners size themselves afresh
        if (key != null && key.matches("(health|chatStats|device)(Position|Shown)|chatStats(Panel)?")) main.post(() -> {
            resizeCorners();
            placePanels(rects());
        });
    };

    /** Settings that say where a stream's own chat sits, how big it is and what's behind it. In the column beside several streams ({@code column}) only the text size counts. */
    static boolean chatPlaceKey(String key, boolean column) {
        if (key == null) return false;
        switch (key) {
            case "chatPosition": case "chatClear": case "chatArea": case "chatBackground":
                return !column;
            default:
                return "chatSize".equals(key);
        }
    }

    /** Settings that change what chat lines already shown look like (changed on the phone page, say): hidden chatters, highlighted words, the outlines' colours,
     *  badges, profile pictures, mentions and the filters. */
    static boolean chatFilterKey(String key) {
        if (key == null) return true; // all of them at once: a backup restored (Android 11 on says so)
        switch (key) {
            case "chatBadges": case "chatAvatars": case "streamerMentions": case "supportHighlight": case "hideEmoteOnly": case "hideBots": case "showSupport": case "showRemoved": case "highlightRemoved": case Store.HIDE_HIDDEN_REPLIES: case Store.PINNED_MESSAGES:
                return true;
            default:
                return NameList.isKey(key) || Highlight.isKey(key);
        }
    }

    /**
     * With several streams chat is never over a video: it sits in a column of its own beside them (the side Chat
     * position picks), while any stream's chat is wanted. It stays as the highlight moves, so the videos keep their
     * size: a highlighted stream with no chat to show leaves a note there.
     */
    private boolean columnShown() {
        boolean[] wanted = new boolean[panes.size()];
        for (int i = 0; i < wanted.length; i++) wanted[i] = chatShows(panes.get(i).s);
        return chatColumn(wanted);
    }

    /** A stream whose chat is wanted and can show (a stream being made, or with no chat, has none to show). */
    private static boolean chatShows(StreamView s) {
        return s != null && !s.released && s.chatCanShow() && s.chatWanted(s.video() == null);
    }

    /** Streams whose chat can show: merging needs two. */
    private int chatsThatCanShow() {
        int n = 0;
        for (Pane p : panes) if (p.s != null && !p.s.released && p.s.chatCanShow()) n++;
        return n;
    }

    /** With several streams, the chat column shows while any stream's chat is wanted, whichever is highlighted. */
    static boolean chatColumn(boolean[] wanted) {
        if (wanted.length <= 1) return false;
        for (boolean w : wanted) if (w) return true;
        return false;
    }

    /** The column's width when the screen was last laid out: a chat shown or hidden lays it out again. */
    private int laidColumn;
    /** How many streams the screen was last laid out for. */
    private int laidCount;

    private int columnWidth() {
        if (!columnShown()) return 0;
        int i = Math.max(0, Math.min(ChatLayout.WIDTH.length - 1, store.chatArea()));
        return Math.round(Math.max(2, root.getWidth()) * ChatLayout.WIDTH[i]);
    }

    private static final String[] LAYOUTS = {"Grid · equal tiles", "Focus · one large, rest on side"};
    /** Two streams: stacked or side by side, as well as Focus. */
    private static final String[] LAYOUTS_TWO = {"Grid · stacked, one above the other", "Grid · side by side", "Focus · one large, rest on side"};

    /** The Layout choices for {@code n} streams. */
    static String[] layouts(int n) {
        return n == 2 ? LAYOUTS_TWO : LAYOUTS;
    }

    /** Which of {@link #layouts} is on: Focus last; with two streams, stacked or side by side first. */
    static int layoutIndex(int n, boolean focus, boolean sideBySide) {
        if (n == 2) return focus ? 2 : sideBySide ? 1 : 0;
        return focus ? 1 : 0;
    }

    private int layoutIndex() {
        return layoutIndex(panes.size(), focusLayout, store.multiSideBySide());
    }

    // ---------------- the outline around the chosen stream ----------------

    /** Shown only while moving between streams, then it fades; the streams otherwise touch with no lines between. */
    private static final long OUTLINE_MS = 2500, FADE_MS = 700;
    private GradientDrawable outline;
    private Pane outlined;
    private android.animation.Animator fading;
    private final Runnable fadeOutline = () -> {
        if (outline == null) return;
        fading = android.animation.ObjectAnimator.ofInt(outline, "alpha", outline.getAlpha(), 0).setDuration(FADE_MS);
        fading.start();
    };

    /** No fade waiting or running: one still running would take a newly shown outline away again. */
    private void stopFade() {
        main.removeCallbacks(fadeOutline);
        if (fading != null) fading.cancel();
        fading = null;
    }

    /** Outlines the highlighted stream for a moment. */
    private void flashOutline() {
        Pane a = activePane();
        if (a == null || panes.size() <= 1) return;
        if (outline == null) {
            outline = new GradientDrawable();
            outline.setColor(0);
            outline.setStroke(Ui.dp(this, 3), Ui.ACCENT);
        }
        if (outlined != null && outlined != a) outlined.box.setForeground(null);
        outlined = a;
        a.box.setForeground(outline);
        stopFade();
        outline.setAlpha(255);
        main.postDelayed(fadeOutline, OUTLINE_MS);
    }

    private boolean outlineShowing() {
        return outlined != null && outlined == activePane() && outline != null && outline.getAlpha() > 0;
    }

    private void dropOutline() {
        stopFade();
        if (outlined != null) outlined.box.setForeground(null);
        outlined = null;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Provider.init(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        store = new Store(this);
        root = new FrameLayout(this);
        // The one black behind everything here, in place of the theme's grey, which every frame drew only to be covered:
        // the window's own fills it whatever the layout, so the screen and its streams have none of their own.
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF000000));
        hint = Ui.keys(this, StreamView.OPTIONS_HINT, Sp.SMALL, 0xFFD0D7DE, false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(Ui.dp(this, 24), Ui.dp(this, 16), Ui.dp(this, 24), Ui.dp(this, 16));
        hint.setBackground(Ui.bottomShade());
        hint.setVisibility(View.GONE);
        onHudLayer(hint);
        root.addView(hint, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        // Its words can run to a second line (how to dismiss a pinned message, in the longer languages): the streams' bars above it follow.
        hint.addOnLayoutChangeListener((v, left, top, right, bottom, wasLeft, wasTop, wasRight, wasBottom) -> {
            if (wasBottom - wasTop > 0 && bottom - top != wasBottom - wasTop) liftBars();
        });
        chatColumn = new FrameLayout(this);
        chatColumn.setVisibility(View.GONE);
        TextView empty = columnNote = Ui.text(this, COLUMN_NOTE, Sp.SMALL, Ui.MUTED, false);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        chatColumn.addView(empty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(chatColumn, 0, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        getSharedPreferences("settings", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(columnPrefs);
        setContentView(root);
        device = new DevicePanel(this, store, () -> main.post(this::placeDevice));
        root.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> {
            if (r - l != or - ol || bt - t != ob - ot) layout();
        });
        focusLayout = getIntent().getBooleanExtra(EXTRA_FOCUS, store.multiFocus());

        Kept kept = b == null ? null : (Kept) b.getSerializable(KEPT);
        if (kept != null) {
            reopen(kept);
            return;
        }
        @SuppressWarnings("unchecked")
        List<Channel> lineup = (List<Channel>) getIntent().getSerializableExtra(EXTRA_CHANNELS);
        if (lineup != null && !lineup.isEmpty()) {
            openAll(lineup);
            return;
        }
        Channel c = (Channel) getIntent().getSerializableExtra(EXTRA_CHANNEL);
        Video v = (Video) getIntent().getSerializableExtra(EXTRA_VIDEO);
        if (c == null && v == null) {
            finish();
            return;
        }
        Pane p = newPane(c, v, getIntent().getLongExtra(EXTRA_START_MS, 0), getIntent().getBooleanExtra(EXTRA_AT_LIVE, false));
        settle();
        p.s.begin();
    }

    /**
     * The streams on the screen and where each is. Android makes this screen again after a restore or a sync, for another
     * menu language, or when it had closed Sidestream in the background: it then opens these, not what it was first
     * opened with.
     */
    static final class Kept implements java.io.Serializable {
        final ArrayList<Channel> channels = new ArrayList<>(); // null for a past stream
        final ArrayList<Video> videos = new ArrayList<>();     // null for a live one
        final ArrayList<Long> at = new ArrayList<>();
        int active, mainPane;
        boolean focus;

        void add(Channel c, Video v, long resumeMs) {
            channels.add(v == null ? c : null);
            videos.add(v);
            at.add(v == null ? 0 : resumeMs);
        }
    }

    private static final String KEPT = "kept";

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (panes.isEmpty()) return;
        Kept k = new Kept();
        for (Pane p : panes) k.add(p.s.channel(), p.s.video(), p.s.video() == null ? 0 : p.s.resumeMs());
        k.active = active;
        k.mainPane = mainPane;
        k.focus = focusLayout;
        out.putSerializable(KEPT, k);
    }

    private void reopen(Kept k) {
        for (int i = 0; i < k.at.size(); i++) newPane(k.channels.get(i), k.videos.get(i), k.at.get(i), false);
        active = k.active;
        mainPane = k.mainPane;
        focusLayout = k.focus;
        beginAll();
    }

    // ---------------- panes ----------------

    private final class Pane {
        final FrameLayout box = new FrameLayout(MultiView.this);
        final TextView badge = Ui.rawText(MultiView.this, "", Sp.TEXT, Ui.TEXT, true);
        StreamView s;

        Pane() {
            // settle() routes chat immediately. Only changed pane dimensions need a second pass.
            box.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (PaneUpdates.resized(r - l, b - t, or - ol, ob - ot)) box.post(() -> {
                    if (started && s != null && !s.released) s.relayout();
                });
            });
            badge.setSingleLine(true);
            badge.setEllipsize(TextUtils.TruncateAt.END);
            badge.setPadding(Ui.dp(MultiView.this, 12), Ui.dp(MultiView.this, 6), Ui.dp(MultiView.this, 12), Ui.dp(MultiView.this, 6));
            badge.setCompoundDrawablePadding(Ui.dp(MultiView.this, 8));
            badge.setBackground(Ui.rounded(Ui.FLOAT, Ui.dp(MultiView.this, 10)));
            badge.setVisibility(View.GONE);
            onHudLayer(badge);
            root.addView(box, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP | Gravity.START));
            // On the screen, not in the box: the corner panels (also on the screen) would cover it there.
            root.addView(badge, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));
        }

        /** Off the screen: its stream and its name tag. */
        void detach() {
            root.removeView(box);
            root.removeView(badge);
        }
    }

    /** Above the streams' corner panels, whenever those are added (below the options sheets, at 12 dp). */
    private void onHudLayer(View v) {
        v.setTranslationZ(Ui.dp(this, 2));
        v.setOutlineProvider(null); // no shadow
    }

    /** A stream's name tag in its pane ({@code r}: x, y, width, height): {left, top, widest}, {@code m} in from the corner. */
    static int[] badgeSpot(int[] r, int m, int widest) {
        return new int[]{r[0] + m, r[1] + m, Math.max(0, Math.min(widest, r[2] - 2 * m))};
    }

    /** A new pane with its stream (not started yet). */
    private Pane newPane(Channel c, Video v, long startMs, boolean atLive) {
        Pane p = new Pane();
        panes.add(p);
        p.s = StreamView.create(this, this, p.box, store, c, v, startMs, atLive);
        return p;
    }

    private Pane activePane() {
        return panes.isEmpty() ? null : panes.get(Math.max(0, Math.min(active, panes.size() - 1)));
    }

    @Override
    public int paneIndex(StreamView s) {
        for (int i = 0; i < panes.size(); i++) if (panes.get(i).s == s) return i;
        return -1;
    }

    private Pane paneOf(StreamView s) {
        int i = paneIndex(s);
        return i < 0 ? null : panes.get(i);
    }

    /** The same after a setting changed; behind another player it waits, or its chat would lose its place and take that one's. */
    private void settleWhenSeen() {
        if (stopped) settleDue = true;
        else settle();
    }

    /** What plays here, for "When Sidestream starts: last live channel". */
    private void rememberStreams() {
        store.setLastMulti(panes.size() > 1 ? lineupNow("") : null);
    }

    /** After streams come or go: sizes, sound, quality, chat and badges. */
    private void settle() {
        if (active >= panes.size()) active = Math.max(0, panes.size() - 1);
        if (mainPane >= panes.size()) mainPane = 0;
        if (panes.size() <= 1) allMuted = false; // "Mute all streams" is offered for several only: one left alone couldn't be unmuted
        layout();
        applySound();
        placingChats = true;
        for (Pane p : panes) {
            p.s.applyQuality();
            p.s.relayout();
            p.s.rehint(); // one stream's bar names the options' key; with several the screen's own does
        }
        placingChats = false;
        pinSeenChanged(); // once for all of them; a stream that left took its pinned message with it
        Pane a = activePane();
        if (a != null && started) a.s.reportNow();
        if (stopped) settleDue = true; // a stream ended or changed behind another screen: its chat gets its column as this one comes back
        else rememberStreams();
        if (a != null) a.s.takeHighlight(false); // the one before it may have closed
        if (panes.size() > 1) showHud();
        else hideHud.run();
    }

    /** Opens a line-up (replacing what's on). */
    private void openAll(List<Channel> channels) {
        leaving(null);
        for (Pane p : panes) {
            p.s.release();
            p.detach();
        }
        panes.clear();
        active = 0;
        mainPane = 0;
        for (int i = 0; i < channels.size() && panes.size() < MAX; i++) newPane(channels.get(i), null, 0, false);
        beginAll();
    }

    /** Starts the streams of a screen just filled; web players start one after another. */
    private void beginAll() {
        settle();
        long delay = 0;
        for (Pane p : panes) {
            boolean web = p.s instanceof WebStream;
            if (!web) {
                p.s.begin();
                continue;
            }
            final StreamView s = p.s;
            main.postDelayed(() -> {
                if (s.released || isFinishing()) return;
                beginPane(s);
            }, delay);
            delay += WEB_STAGGER_MS;
        }
    }

    /** Starts a stream; with this screen away it waits paused, and with Sidestream in the background it takes no decoders. */
    private void beginPane(StreamView s) {
        s.begin();
        if (started) return;
        s.pause();
        if (inBackground) s.freeDecoders();
    }

    /** Adds a stream beside the others. The highlight, and with it the sound, the keys and the chat, stays where it is: only you move it (owner, 2026-12-31). */
    private void addPane(Channel c, Video v, long startMs) {
        if (panes.size() >= MAX) return;
        Pane old = activePane();
        if (old != null) old.s.hideOverlays();
        Pane p = newPane(c, v, startMs, false);
        settle();
        beginPane(p.s);
    }

    /** Puts another stream in a pane's place. */
    private void replace(Pane p, Channel c, Video v, long startMs, boolean atLive) {
        StreamView old = p.s;
        Channel oc = old.channel();
        // The live stream's own recording takes over: its live spot isn't saved over where you are in it.
        if (oc != null && v != null && v.service == oc.service
                && (v.channelId.equalsIgnoreCase(oc.id) || v.channelLogin.equalsIgnoreCase(oc.login))) old.handedOff = true;
        leaving(p);
        old.release();
        p.s = StreamView.create(this, this, p.box, store, c, v, startMs, atLive);
        settle();
        beginPane(p.s);
    }

    /** Ui's openers land here while this screen is open: the highlighted stream changes in place. */
    void playHere(Channel c, Video v, long startMs, boolean atLive) {
        Pane p = activePane();
        if (p == null) {
            Pane n = newPane(c, v, startMs, atLive);
            settle();
            n.s.begin();
            return;
        }
        replace(p, c, v, startMs, atLive);
    }

    /** Keeps one stream, full screen. */
    private void keepOnly(Pane keep) {
        leaving(null);
        for (Pane p : new ArrayList<>(panes)) {
            if (p == keep) continue;
            p.s.release();
            p.detach();
            panes.remove(p);
        }
        active = 0;
        mainPane = 0;
        settle();
        keep.s.showOverlay();
    }

    // ---------------- StreamView.Host ----------------

    @Override
    public int count() {
        return panes.size();
    }

    private final Stats.Session session = new Stats.Session();

    @Override
    public Stats.Session session() {
        return session;
    }

    @Override
    public boolean isActive(StreamView s) {
        Pane p = activePane();
        return p != null && p.s == s;
    }

    @Override
    public void closeStream(StreamView s) {
        Pane p = paneOf(s);
        if (p == null) return; // already replaced
        if (panes.size() <= 1) {
            finish();
            return;
        }
        int i = panes.indexOf(p);
        leaving(p);
        p.s.release();
        p.detach();
        panes.remove(i);
        if (i == mainPane) mainPane = 0;
        else if (i < mainPane) mainPane--;
        if (i < active || active >= panes.size()) active = Math.max(0, active - 1);
        settle();
    }

    @Override
    public void back(StreamView s) {
        finish(); // back to the screen the player was opened from, with every stream: none is kept or closed alone
    }

    @Override
    public void topRows(StreamView s, List<Sheet.Row> rows) {
        int n = panes.size();
        // The menu's parts: the streams on screen, this stream, its channel, and with several all of them together.
        rows.add(Sheet.Row.heading(I18n.t("Streams")));
        if (n < MAX) rows.add(new Sheet.Row("➕  Add stream", n <= 1 ? I18n.f("Up to %d", MAX) : I18n.f("%d of %d streams", n, MAX), () -> pick(true), false));
        rows.add(new Sheet.Row("📺  Change stream", null, () -> pick(false), false));
        List<Store.Lineup> saved = store.lineups();
        if (!saved.isEmpty()) rows.add(new Sheet.Row("📋  Line-ups", I18n.f("%d saved", saved.size()), this::lineupsSheet, false));
        if (n > 1) {
            Pane p = paneOf(s);
            if (focusLayout && p != null && panes.indexOf(p) != mainPane) {
                rows.add(new Sheet.Row("⭐  Put in main view", s.name(), () -> {
                    mainPane = panes.indexOf(p);
                    settle();
                }, false).namedValue());
            }
            rows.add(new Sheet.Row("⛶  Watch this one full screen", s.name(), () -> {
                if (p != null && panes.contains(p)) keepOnly(p);
            }, false).namedValue());
            rows.add(new Sheet.Row("➖  Remove this stream", null, () -> closeStream(s), false));
        }
        rows.add(Sheet.Row.heading(n > 1 ? I18n.t("This stream") + " · " + s.name() : I18n.t("This stream")));
        if (n > 1) {
            Pane p = paneOf(s);
            Runnable toLive = s.liveJump();
            if (toLive != null) rows.add(new Sheet.Row("🔴  Jump to live", "The stream is still live. Go to where it is now", toLive, false));
            if (s.canSeek() && p != null) rows.add(new Sheet.Row("⏩  Rewind & fast-forward", "◀ ▶ move through this stream, OK when done", () -> startSeek(p), false));
        }
    }

    // ---------------- rewind & fast-forward one stream, without the arrows leaving it ----------------

    private static final long SEEK_IDLE_MS = 15_000;
    /** The stream the arrows move through (from the menu), or null: arrows pick streams as usual. */
    private Pane seekPane;
    private TextView seekBanner;
    /** OK ends seeking when it's let go, but only an OK pressed while seeking (not the one that chose it). */
    private boolean seekOkDown;
    private final Runnable seekIdle = this::endSeek;

    /**
     * A stream is about to leave its pane ({@code p}; null: any of them may): what was up for it goes first. An open
     * options menu would act on a player that's gone, and the Rewind & fast-forward banner would move through
     * whatever comes in its place.
     */
    private void leaving(Pane p) {
        if (seekEndsWith(seekPane != null, p == null || p == seekPane)) endSeek();
        Sheet.close(this);
    }

    /** Rewind & fast-forward ends when the stream it moves through leaves (or any stream may be leaving). */
    static boolean seekEndsWith(boolean seeking, boolean itsStreamLeaves) {
        return seeking && itsStreamLeaves;
    }

    private void startSeek(Pane p) {
        if (!panes.contains(p)) return;
        if (panes.indexOf(p) != active) setActive(panes.indexOf(p));
        seekPane = p;
        seekOkDown = false;
        if (seekBanner == null) {
            seekBanner = Ui.text(this, "", Sp.TEXT, Ui.TEXT, true);
            seekBanner.setBackground(Ui.rounded(Ui.FLOAT, Ui.dp(this, 14)));
            seekBanner.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 10));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            lp.topMargin = Ui.dp(this, 16);
            root.addView(seekBanner, lp);
        }
        android.text.SpannableString seeking = new android.text.SpannableString("⏪ ⏩  " + p.s.name());
        Icons.draw(seeking, 0, 3);
        seekBanner.setText(android.text.TextUtils.concat(seeking, "      ", KeyHints.of("◀ ▶  move", "OK  done")));
        seekBanner.setVisibility(View.VISIBLE);
        seekBanner.bringToFront();
        hideHud.run();
        flashOutline();
        if (p.s.video() != null) p.s.showOverlay();
        else p.s.hideOverlays(); // live: ◀ starts going back through the stream
        main.removeCallbacks(seekIdle);
        main.postDelayed(seekIdle, SEEK_IDLE_MS);
    }

    private void endSeek() {
        main.removeCallbacks(seekIdle);
        if (seekBanner != null) seekBanner.setVisibility(View.GONE);
        Pane p = seekPane;
        seekPane = null;
        if (p != null && panes.contains(p)) {
            p.s.hideOverlays(); // a seek still on its way stays until it's done
        }
    }

    /** While seeking one stream: ◀ ▶ (and ⏪ ⏩) move through it, ▲ ▼ show where it is, OK or Back finish. Back first calls off a place still being chosen. */
    private boolean seekKey(KeyEvent e) {
        if (seekPane == null) return false;
        if (!panes.contains(seekPane) || seekPane != activePane()) {
            endSeek();
            return false;
        }
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        main.removeCallbacks(seekIdle);
        main.postDelayed(seekIdle, SEEK_IDLE_MS);
        if (k == KeyEvent.KEYCODE_BACK && seekPane.s.choosing()) return seekPane.s.key(e);
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                seekPane.s.key(e);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) seekPane.s.showOverlay();
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BACK:
                if (down) seekOkDown |= e.getRepeatCount() == 0; // still held from calling a place off: not a press of its own
                else if (seekOkDown) endSeek();
                return true;
            default:
                endSeek();
                return false;
        }
    }

    @Override
    public void bottomRows(StreamView s, List<Sheet.Row> rows) {
        int n = panes.size();
        if (n > 1) {
            rows.add(Sheet.Row.heading(I18n.t("All streams")));
            String[] layouts = layouts(n);
            rows.add(new Sheet.Row("📐  Layout", layouts[layoutIndex()], () -> Ui.choiceSheet(this, "Layout", layouts, layoutIcons(n), layoutIndex(), i -> {
                boolean focus = i == layouts.length - 1;
                if (focus != focusLayout) mainPane = active;
                focusLayout = focus;
                store.setMultiFocus(focus);
                if (n == 2 && !focus) store.setMultiSideBySide(i == 1);
                resizeCorners(); // the streams moved: each corner sizes itself afresh
                settle();
            }, () -> s.reopenMenu("📐")), false));
            if (mergingChats() || chatsThatCanShow() > 1) rows.add(new Sheet.Row("💬  Merge chats", store.multiMergeChat() ? "On" : "Off",
                    () -> {
                        store.setMultiMergeChat(!store.multiMergeChat());
                        settle();
                    }, true));
            boolean shown = false; // every stream's chat hidden: its options have nothing to act on, as with one stream's (ChatMenu.liveRows)
            for (Pane p : panes) shown |= chatShows(p.s);
            if (mergingChats() && shown) { // the merged chat's own options, for every stream in it
                List<StreamView> all = new ArrayList<>();
                for (Pane p : panes) if (p.s != null && !p.s.released) all.add(p.s);
                rows.add(new Sheet.Row("⚙  Merged chat options", ChatMenu.mergedDescription(all),
                        () -> ChatMenu.merged(all, () -> s.reopenMenu("⚙")), false));
            }
            int chosen = store.multiQuality();
            rows.add(new Sheet.Row("🎚  Quality, all streams", chosen < 0 ? I18n.t("Auto") : Options.qualityName(chosen), () -> {
                String[] names = new String[Options.QUALITIES.length + 1];
                names[0] = "Auto";
                for (int k = 0; k < Options.QUALITIES.length; k++) names[k + 1] = Options.qualityName(Options.QUALITIES[k]);
                Ui.choiceSheet(this, "Quality, all streams", names, Options.autoIndex(chosen), i -> {
                    store.setMultiQuality(Options.withAuto(i));
                    for (Pane p : panes) {
                        if (i == 0) p.s.clearDropCap();
                        p.s.applyQuality();
                    }
                    styleBadges();
                }, () -> s.reopenMenu("🎚  Quality, all"));
            }, false));
            rows.add(new Sheet.Row(allMuted ? "🔊  Unmute sound" : "🔇  Mute all streams", null, () -> {
                allMuted = !allMuted;
                applySound();
                showHud();
            }, true));
            rows.add(StreamView.sleepRow(this, () -> s.reopenMenu("🌙")));
            rows.add(new Sheet.Row("💾  Save this line-up", "Reopen these streams together", this::saveLineupSheet, false));
        }
        rows.add(DevicePanel.row(this, store, () -> s.reopenMenu("🖥")));
    }

    @Override
    public void addStream(StreamView s) {
        pick(true);
    }

    @Override
    public int autoQuality(StreamView s) {
        Pane p = paneOf(s);
        int n = panes.size();
        boolean focus = focusLayout && n >= 2;
        return autoQuality(s instanceof WebStream, n, focus, focus && p != null && panes.indexOf(p) == Math.min(mainPane, n - 1));
    }

    /**
     * Auto quality for a pane. Grid: two at 720p, three or four at 480p. Focus: the main
     * view (about 3/4 of the screen) at 720p, the side views (under a third of its height) at 360p.
     * Embedded web players (Twitch/YouTube) decode inside one shared renderer, so they stay a step lower.
     */
    static int autoQuality(boolean web, int n, boolean focus, boolean main) {
        if (focus) return !main ? 360 : web ? 480 : 720;
        if (web) return n == 2 ? 480 : 360;
        return n == 2 ? 720 : 480;
    }

    @Override
    public void changed(StreamView s) {
        styleBadges();
        if (columnWidth() != laidColumn) { // a chat shown or hidden: the column comes or goes, the streams resize
            settle();
            return;
        }
        placeMerged();
        placePanels(rects());
    }

    // ---------------- every stream's chat merged into one ----------------

    /** The merged chat: every stream's lines, each starting with its stream's name (made when first wanted). */
    private ChatLines merged;
    private static final String MERGED_NOTE = "Chat from every stream shows here";

    @Override
    public ChatLines mergedChat() {
        return mergingChats() ? merged : null;
    }

    @Override
    public String chatLetters(StreamView s) {
        // a stream still being made isn't in a pane yet (its pane's stream is null, or the one it replaces)
        List<String> names = new ArrayList<>();
        int me = -1;
        for (Pane p : panes) {
            if (p.s == null || p.s.released) continue;
            if (p.s == s) me = names.size();
            names.add(p.s.name());
        }
        if (me < 0) {
            me = names.size();
            names.add(s.name());
        }
        return ChatLines.shortHandles(names.toArray(new String[0]))[me];
    }

    private boolean mergingChats() {
        return store.multiMergeChat() && panes.size() > 1;
    }

    /** Makes the merged chat the first time it's wanted (at a layout, on the main thread). */
    private void makeMerged() {
        if (merged == null && mergingChats()) {
            merged = new ChatLines(this);
            merged.setGravity(Gravity.BOTTOM);
            merged.setFocusable(false);
            merged.setVisibility(View.GONE);
            merged.note(ChatLines.hint(this, MERGED_NOTE));
            ChatLayout.background(merged, false); // in the chat column's place, whose note doesn't show through
            // just above the chat column, under everything shown over the screen (alerts, hints, menus)
            root.addView(merged, root.indexOfChild(chatColumn) + 1, new FrameLayout.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    /**
     * Shows the merged chat while any stream's chat is wanted in it, in the chat column's place (beside the streams).
     */
    private void placeMerged() {
        makeMerged();
        boolean on = mergedChat() != null && columnShown();
        if (merged == null) return;
        if (!on) {
            merged.setVisibility(View.GONE);
            return;
        }
        merged.setVisibility(View.VISIBLE);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) merged.getLayoutParams();
        int width = Math.max(1, columnWidth()), gravity = ("left".equals(store.multiChatSide()) ? Gravity.START : Gravity.END) | Gravity.TOP;
        if (lp.width == width && lp.gravity == gravity) return; // there already: nothing to lay out
        lp.width = width;
        lp.gravity = gravity;
        merged.setLayoutParams(lp);
    }

    /** Every stream on the screen, in order, the highlighted one marked, for the phone page's "On your TV". */
    @Override
    public void reportNow() {
        updates.report();
    }

    private final Runnable tellNow = this::publishNow;
    private final PaneUpdates updates = new PaneUpdates(tellNow);

    private void publishNow() {
        if (!started || panes.isEmpty()) return; // gone from the screen (onStop said so): an answer that comes late mustn't put it back
        List<NowOnTv.Now> now = new ArrayList<>();
        Pane on = activePane();
        for (Pane p : panes) {
            if (p.s == null || p.s.released) continue;
            NowOnTv.Now n = p.s.now();
            if (n == null) continue;
            n.active = p == on;
            now.add(n);
        }
        NowOnTv.setNow(this, now, tellNow);
    }

    @Override
    public void switchTo(StreamView s, Channel c) {
        if (isFinishing() || isDestroyed() || c == null) return;
        for (Pane p : panes) {
            if (p.s == s) {
                replace(p, c, null, 0, false);
                return;
            }
        }
    }

    @Override
    public void replaceWith(StreamView s, Video v, long startMs) {
        if (isFinishing() || isDestroyed() || v == null) return;
        List<StreamView> on = new ArrayList<>();
        for (Pane p : panes) on.add(p.s);
        int i = StreamView.ownPane(on, s, s.released);
        if (i >= 0) replace(panes.get(i), null, v, startMs, false);
    }

    // ---------------- layout, sound, badges ----------------

    private void applySound() {
        for (int i = 0; i < panes.size(); i++) applySound(i);
        styleBadges();
    }

    private void applySound(int i) {
        panes.get(i).s.setMuted(allMuted || i != active);
    }

    /** Grid (3: the last one centred below): one stream, or two stacked one above the other, in one column; two side by side, three or four in two. */
    static int columns(int n, boolean sideBySide) {
        return n <= 1 || (n == 2 && !sideBySide) ? 1 : 2;
    }

    private int[][] rects() {
        int col = columnWidth();
        int[][] r = rectsIn(Math.max(2, root.getWidth() - col), Math.max(2, root.getHeight()));
        if (col > 0 && "left".equals(store.multiChatSide())) for (int[] x : r) x[0] += col;
        return r;
    }

    /** Share of the room's width the large stream takes in Focus. */
    static final float FOCUS_SHARE = 0.72f;

    /** Focus: the large stream ({@code main}) on the left, the rest smaller in a column on its right. */
    static int[][] focusRects(int n, int main, int rw, int rh) {
        int[][] r = new int[n][];
        int sideW = rw - Math.round(rw * FOCUS_SHARE);
        r[main] = new int[]{0, 0, rw - sideW, rh};
        int rest = n - 1, slot = 0;
        for (int i = 0; i < n; i++) {
            if (i == main) continue;
            int y = slot * rh / rest, h = (slot + 1) * rh / rest - y;
            r[i] = new int[]{rw - sideW, y, sideW, h};
            slot++;
        }
        return r;
    }

    private int[][] rectsIn(int rw, int rh) {
        int n = panes.size();
        if (focusLayout && n >= 2) return focusRects(n, Math.max(0, Math.min(mainPane, n - 1)), rw, rh);
        return gridRects(n, store.multiSideBySide(), rw, rh);
    }

    /** Grid: equal tiles in rows ({@link #columns}); a part-filled last row is centred. */
    static int[][] gridRects(int n, boolean sideBySide, int rw, int rh) {
        int[][] r = new int[n][];
        int cols = columns(n, sideBySide), rows = (n + cols - 1) / cols;
        int cw = rw / cols, chh = rh / rows;
        for (int i = 0; i < n; i++) {
            int row = i / cols, col = i % cols;
            int inRow = Math.min(cols, n - row * cols);
            int offset = (rw - inRow * cw) / 2;
            r[i] = new int[]{offset + col * cw, row * chh, cw, chh};
        }
        return r;
    }

    /**
     * {@link #layouts}' pictures, in their order (owner, 2026-12-22: see what each layout does at a glance): where it
     * puts {@code n} streams, drawn from the rectangles the layout itself uses.
     */
    static String[] layoutIcons(int n) {
        int rw = 2200, rh = 1600; // the picture's screen, 22 by 16
        String grid = Icons.tiles(gridRects(n, false, rw, rh), rw, rh), focus = Icons.tiles(focusRects(n, 0, rw, rh), rw, rh);
        return n == 2 ? new String[]{grid, Icons.tiles(gridRects(n, true, rw, rh), rw, rh), focus} : new String[]{grid, focus};
    }

    /** What the chat column says while the highlighted stream has no chat to show in it. */
    private void noteColumn() {
        Pane on = activePane();
        columnNote.setText(on != null && on.s.service() != null && !on.s.service().liveChat() && on.s.video() == null
                ? I18n.f("%s streams have no chat", on.s.service().label)
                : I18n.t(on != null && on.s.chatInPage() ? COLUMN_NOTE_IN_PAGE : COLUMN_NOTE));
    }

    private void layout() {
        int n = panes.size();
        int[][] r = rects();
        int col = columnWidth();
        FrameLayout.LayoutParams clp = (FrameLayout.LayoutParams) chatColumn.getLayoutParams();
        clp.width = Math.max(1, col);
        clp.gravity = ("left".equals(store.multiChatSide()) ? Gravity.START : Gravity.END) | Gravity.TOP;
        chatColumn.setLayoutParams(clp);
        chatColumn.setVisibility(col > 0 ? View.VISIBLE : View.GONE);
        laidColumn = col;
        if (n != laidCount) resizeCorners(); // a stream added or removed: each corner sizes itself afresh
        laidCount = n;
        if (!stopped) ChatLayout.setColumn(n > 1 ? chatColumn : null); // several streams: chat only ever beside them
        noteColumn();
        for (int i = 0; i < n; i++) {
            Pane p = panes.get(i);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) p.box.getLayoutParams();
            lp.gravity = Gravity.TOP | Gravity.START;
            if (n == 1) {
                lp.leftMargin = lp.topMargin = 0;
                lp.width = lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            } else {
                lp.leftMargin = r[i][0];
                lp.topMargin = r[i][1];
                lp.width = r[i][2];
                lp.height = r[i][3];
            }
            p.box.setLayoutParams(lp);
            // Its name and seek bar suit the window: smaller in a small one, so they don't fill it.
            if (p.s != null && !p.s.released) p.s.sizeBars(n == 1 ? 1 : BarSize.of(r[i][2], r[i][3], root.getWidth(), root.getHeight()));
            if (n > 1) {
                int[] at = badgeSpot(r[i], Ui.dp(this, 10), Ui.dp(this, 340));
                FrameLayout.LayoutParams b = (FrameLayout.LayoutParams) p.badge.getLayoutParams();
                b.leftMargin = at[0];
                b.topMargin = at[1];
                p.badge.setMaxWidth(at[2]);
                p.badge.setLayoutParams(b);
            }
        }
        if (outlined != null && (n <= 1 || outlined != activePane())) dropOutline();
        placeMerged();
        liftBars(); // the panes' sizes are known now
        placePanels(r);
    }

    /**
     * The streams' corner panels: with several streams only the highlighted one's show, at the corners of the whole
     * screen, clear of the chat column ({@code r}: the panes' places). Device status (one per screen) goes with them.
     */
    /** Each screen corner's panel size so far (see StreamHealth#keep): steady while the highlight moves. */
    private int[][] cornerSizes = new int[StreamHealth.CORNERS.length][2];

    /** The corners size themselves afresh (the panels or the streams changed). */
    private void resizeCorners() {
        cornerSizes = new int[StreamHealth.CORNERS.length][2];
    }

    private void placePanels(int[][] r) {
        int n = panes.size(), col = columnWidth();
        boolean left = "left".equals(store.multiChatSide());
        int insetL = left ? col : 0, insetR = left ? 0 : col;
        for (int i = 0; i < n; i++) {
            StreamView s = panes.get(i).s;
            if (s.released || s.health() == null) continue;
            s.health().onScreen(n > 1 && r.length == n ? root : null, i == active, r.length == n ? r[i] : null, insetL, insetR, cornerSizes);
        }
        placeDevice();
    }

    private void placeDevice() {
        if (device == null) return;
        Pane p = activePane();
        device.hostIn(p == null || p.s.released ? null : p.s.health());
    }

    static int bitrateFor(int h) {
        return h >= 1080 ? 8_000_000 : h >= 720 ? 4_500_000 : h >= 480 ? 2_000_000 : 1_200_000;
    }


    /** What a stream's name tag says between its service's icon and its sound: whose it is; in grey the service while its icon isn't there, and that it is a past stream. */
    static CharSequence tag(String name, String service, boolean past) {
        String more = Ui.dots(service, past ? I18n.t("Past") : "");
        if (more.isEmpty()) return name;
        android.text.SpannableString s = new android.text.SpannableString(name + " · " + more);
        s.setSpan(new android.text.style.ForegroundColorSpan(Ui.MUTED), name.length(), s.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    private void styleBadges() {
        for (int i = 0; i < panes.size(); i++) {
            Pane p = panes.get(i);
            boolean heard = i == active && !allMuted;
            StreamView s = p.s;
            boolean hasIcon = ServiceIcons.cached(s.service()) != null;
            String sig = heard + "|" + s.name() + "|" + s.service().name() + "|" + hasIcon + "|" + (s.video() != null);
            if (sig.equals(p.badge.getTag())) continue;
            p.badge.setTag(sig);
            android.graphics.drawable.Drawable service = hasIcon ? ServiceIcons.drawable(this, s.service(), 17) : null,
                    sound = Icons.drawable(this, heard ? Icons.SOUND : Icons.MUTED, 17);
            sound.setTint(heard ? Ui.ACCENT : Ui.MUTED); // green: the one you hear
            p.badge.setCompoundDrawablesRelative(service, null, sound, null); // each as large as asked: the service's own picture is far larger
            p.badge.setEllipsize(s.video() != null ? TextUtils.TruncateAt.MIDDLE : TextUtils.TruncateAt.END); // too long: "Past" stays
            p.badge.setText(tag(s.name(), hasIcon ? "" : s.service().label, s.video() != null));
        }
    }

    private void showHud() {
        if (panes.size() <= 1) return;
        styleBadges();
        hint.setVisibility(View.VISIBLE);
        liftBars();
        for (Pane p : panes) p.badge.setVisibility(View.VISIBLE);
        main.removeCallbacks(hideHud);
        main.postDelayed(hideHud, HUD_MS);
    }

    private void setActive(int i) {
        Pane old = activePane();
        if (old != null) old.s.hideOverlays();
        int was = active;
        active = i;
        highlightMoved(was);
        flashOutline();
    }

    /**
     * The highlight moved: only what follows it changes (the sound, the name tags, whose chat and corner panels show,
     * the column's note, what the phone page marks). The panes keep their places and sizes (in Focus too: the large one
     * is chosen in the menu, not by the highlight) and quality goes by pane, so nothing is laid out again and only the
     * two streams the highlight left and reached change their sound and place their chat. (All of settle() on each
     * arrow press ran a dozen page scripts with four web players.)
     */
    private void highlightMoved(int was) {
        int[] moved = followHighlight(was, active, panes.size());
        for (int i : moved) applySound(i);
        if (activePane() != null) activePane().s.takeHighlight(true);
        styleBadges();
        noteColumn();
        placingChats = true; // the chat it left hides its pinned message and the one it reached shows its own: the key bar is told once
        for (int i : moved) {
            StreamView s = panes.get(i).s;
            if (!s.released) s.relayout();
        }
        placingChats = false;
        pinSeenChanged();
        placePanels(rects());
        Pane a = activePane();
        if (a != null && started) a.s.reportNow();
        showHud();
    }

    /** The streams (of {@code n}) whose chat and panels change when the highlight goes from {@code was} to {@code now}: those two, each once. */
    static int[] followHighlight(int was, int now, int n) {
        boolean wasThere = was >= 0 && was < n && was != now, nowThere = now >= 0 && now < n;
        if (wasThere && nowThere) return new int[]{was, now};
        return wasThere ? new int[]{was} : nowThere ? new int[]{now} : new int[0];
    }

    /** Moves to the nearest stream in a direction. dir: 0 up, 1 right, 2 down, 3 left. */
    private void move(int dir) {
        int[][] r = rects();
        if (active >= r.length) return;
        float cx = r[active][0] + r[active][2] / 2f, cy = r[active][1] + r[active][3] / 2f;
        int best = -1;
        float bestScore = Float.MAX_VALUE;
        for (int i = 0; i < r.length; i++) {
            if (i == active) continue;
            float x = r[i][0] + r[i][2] / 2f, y = r[i][1] + r[i][3] / 2f;
            float along = dir == 0 ? cy - y : dir == 2 ? y - cy : dir == 1 ? x - cx : cx - x;
            float across = dir == 0 || dir == 2 ? Math.abs(x - cx) : Math.abs(y - cy);
            if (along <= 1) continue;
            float score = along + across * 2;
            if (score < bestScore) {
                bestScore = score;
                best = i;
            }
        }
        if (best >= 0) setActive(best);
        else {
            showHud();
            flashOutline();
        }
    }

    // ---------------- choosing streams ----------------

    /** Picks a live stream or followed past stream: for a new pane (add) or in place of the highlighted one. */
    void pick(boolean add) {
        if (add && panes.size() >= MAX) return;
        Set<String> showing = showing();
        Pane cur = activePane();
        if (cur != null) cur.s.hideOverlays();
        openStreamPicker(this, add ? "Add a stream" : "Change stream", store, showing, main, c -> {
            if (add) addPane(c, null, 0);
            else playHere(c, null, 0, false);
        }, v -> {
            Store.Progress pr = store.get(v);
            long at = pr != null && pr.resumable() ? pr.positionMs : 0;
            if (add) addPane(null, v, at);
            else playHere(null, v, at, false);
        });
    }

    private String saveName = "";
    private Sheet saveSheet;

    private String defaultLineupName() {
        StringBuilder b = new StringBuilder();
        for (Pane p : panes) {
            if (b.length() > 0) b.append(" + ");
            b.append(p.s.name());
        }
        return b.length() == 0 ? I18n.t("Line-up") : b.toString();
    }

    private void saveLineupSheet() {
        saveName = "";
        final String def = defaultLineupName();
        saveSheet = Sheet.show(this, "Save line-up", rows -> {
            String name = saveName.isEmpty() ? def : saveName;
            rows.add(new Sheet.Row("💾  " + I18n.f("Save as \"%s\"", name), I18n.t(focusLayout ? "Focus" : "Grid") + " · " + I18n.streams(panes.size()), () -> {
                store.saveLineup(lineupNow(name));
                Ui.notice(this, I18n.f("Saved line-up \"%s\"", name));
            }, false));
        }).entry(WebAccess.words("Name (optional — or type from phone)", "Name (optional)"), text -> {
            saveName = text;
            if (saveSheet != null) saveSheet.refresh();
        }, null).onClose(() -> saveSheet = null);
    }

    private void lineupsSheet() {
        Sheet.show(this, "Saved line-ups", rows -> {
            List<Store.Lineup> all = store.lineups();
            for (Store.Lineup l : all) {
                rows.add(new Sheet.Row("▶  " + l.name, lineupLabel(l, l.channels.size()), () -> loadLineup(l), false).named());
            }
            if (!all.isEmpty()) {
                rows.add(new Sheet.Row("🗑  Delete a line-up", null, this::deleteLineupSheet, false));
            }
        });
    }

    private void deleteLineupSheet() {
        Sheet.show(this, "Delete line-up", rows -> {
            for (Store.Lineup l : store.lineups()) {
                rows.add(new Sheet.Row("🗑  " + l.name, I18n.streams(l.channels.size()), () -> {
                    store.deleteLineup(l.name);
                    Ui.notice(this, I18n.f("Deleted \"%s\"", l.name));
                }, true).named());
            }
        });
    }

    private int lineupIdx = -1;

    /** The line-up {@code dir} on from {@code at} among {@code n}, round the end; with none opened yet (-1), CH+ starts at the first and CH− at the last. */
    static int nextLineup(int at, int dir, int n) {
        return at < 0 && dir < 0 ? n - 1 : (at + dir + n) % n;
    }

    private void cycleLineup(int dir) {
        List<Store.Lineup> all = store.lineups();
        if (all.isEmpty()) return;
        lineupIdx = nextLineup(lineupIdx, dir, all.size());
        Store.Lineup l = all.get(lineupIdx);
        Ui.notice(this, I18n.f("Line-up: %s", l.name));
        loadLineup(l);
    }

    /** The streams on screen now and how they're laid out, as a line-up named {@code name}. */
    private Store.Lineup lineupNow(String name) {
        Store.Lineup l = new Store.Lineup();
        l.name = name;
        l.focus = focusLayout;
        l.chatSide = store.multiChatSide();
        if (panes.size() == 2) l.sideBySide = store.multiSideBySide();
        for (Pane x : panes) {
            Channel c = x.s == null || x.s.released ? null : x.s.channelForLineup();
            if (c != null) l.channels.add(c);
        }
        return l;
    }

    /** A line-up brings back the side its chat column was on, and two streams side by side or stacked. */
    private static void applyChatColumn(Store store, Store.Lineup l) {
        if (l.chatSide != null) store.setMultiChatSide(l.chatSide);
        if (l.sideBySide != null) store.setMultiSideBySide(l.sideBySide);
    }

    /** "Grid · 3 streams", "Grid · side by side · 2 streams" */
    static String lineupLabel(Store.Lineup l, int count) {
        String layout = l.focus ? "Focus" : count == 2 && l.sideBySide != null
                ? (l.sideBySide ? "Grid · side by side" : "Grid · stacked, one above the other") : "Grid";
        return I18n.t(layout) + " · " + I18n.streams(count);
    }

    /** Opens the streams of the last multi-view (those still live; one alone opens as usual) and its layout. */
    static void reopenLast(Activity a, Store.Lineup l, List<Channel> live) {
        if (live.size() == 1) {
            Ui.openLive(a, live.get(0));
            return;
        }
        applyChatColumn(new Store(a), l);
        openChannels(a, live, l.focus);
    }

    private void loadLineup(Store.Lineup l) {
        focusLayout = l.focus;
        store.setMultiFocus(focusLayout);
        applyChatColumn(store, l);
        openAll(l.channels);
    }

    // ---------------- go-live card ----------------

    private static final long ALERT_MS = 12_000;
    private View alertCard;
    private Channel alertChannel;
    private final CardKeys cardKeys = new CardKeys();
    private final Runnable hideAlert = this::dismissAlert;

    /** A followed channel just went live: a card you can act on (OK watch, hold OK add beside, BACK dismiss). */
    void liveAlert(Channel c) {
        if (isFinishing() || isDestroyed() || c == null) return;
        for (Pane p : panes) if (p.s.key().equals(LiveState.key(c))) return; // already on screen
        dismissAlert();
        LinearLayout box = Alerts.card(this, c);
        TextView how = Ui.keys(this, panes.size() < MAX ? "OK  watch  ·  Hold OK  add beside" : "OK  watch", Sp.SMALL, Ui.MUTED, false);
        how.setPadding(0, Ui.dp(this, 10), 0, 0);
        box.addView(how);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, 380), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        lp.setMargins(0, Ui.dp(this, 24), Ui.dp(this, 24), 0);
        box.setElevation(Ui.dp(this, 12));
        root.addView(box, lp);
        alertCard = box;
        alertChannel = c;
        cardKeys.newCard();
        main.removeCallbacks(hideAlert);
        main.postDelayed(hideAlert, ALERT_MS);
    }

    private void dismissAlert() {
        main.removeCallbacks(hideAlert);
        if (alertCard != null) root.removeView(alertCard);
        alertCard = null;
        alertChannel = null;
    }

    /**
     * What OK and BACK do with the go-live card. A press that began on the card is the card's to its end, also once the
     * card has gone (its repeats would open the new stream's options); one that began before the card showed stays the
     * stream's.
     */
    static final class CardKeys {
        static final int PASS = 0, EAT = 1, WATCH = 2, ADD = 3, DISMISS = 4;
        private final Press ok = new Press();
        private boolean mine;

        /** Another card is up: a press still down was for the one before. */
        void newCard() {
            ok.reset();
        }

        /** An OK or BACK key ({@code back}) at time {@code at}; {@code card}: it shows; {@code canAdd}: there's room beside for another stream. */
        int key(boolean card, boolean back, boolean canAdd, boolean down, int repeat, long at, boolean canceled) {
            if (down && repeat == 0) mine = card;
            if (!mine) return PASS;
            if (!down) mine = false;
            if (!card) return EAT;
            if (back) return down && repeat == 0 ? DISMISS : EAT;
            if (canAdd && ok.held(down, repeat, at)) return ADD;
            return ok.released(down, repeat, canceled, at) ? WATCH : EAT;
        }
    }

    /** While the card is up, OK / hold OK / BACK act on it. */
    private boolean alertKey(KeyEvent e) {
        int k = e.getKeyCode();
        boolean back = k == KeyEvent.KEYCODE_BACK;
        if (!back && k != KeyEvent.KEYCODE_DPAD_CENTER && k != KeyEvent.KEYCODE_ENTER) return false;
        int does = cardKeys.key(alertCard != null && Sheet.current(this) == null, back, panes.size() < MAX, e.getAction() == KeyEvent.ACTION_DOWN, e.getRepeatCount(),
                e.getEventTime(), e.isCanceled());
        if (does == CardKeys.PASS) return false;
        if (does == CardKeys.EAT) return true;
        Channel c = alertChannel;
        dismissAlert();
        if (does == CardKeys.ADD) addPane(c, null, 0);
        else if (does == CardKeys.WATCH) playHere(c, null, 0, false);
        return true;
    }

    /** ▲ held down closes the pinned messages ({@link #closePins}). */
    private final Press.Hold upHeld = new Press.Hold();

    /** Every pinned message that can be seen in chat is closed, each until its chat pins another; false when there was none. */
    private boolean closePins() {
        return chats(LiveChat::closePin) > 0;
    }

    /** For how many streams' live chats {@code does} holds; every one of them is asked. */
    private int chats(java.util.function.Predicate<LiveChat> does) {
        int n = 0;
        for (Pane p : panes) {
            LiveChat chat = p.s == null || p.s.released ? null : p.s.liveChatView();
            if (chat != null && does.test(chat)) n++;
        }
        return n;
    }

    /** The pinned messages the key bar's words were last written for (0: it doesn't say how to dismiss any). */
    private int hintPins;
    /** Several chats are being placed in one go: each says its pinned message came or went, and the key bar is written once, afterwards. */
    private boolean placingChats;

    /**
     * With several streams the screen's key bar says what the keys do: how to dismiss a pinned message too, only while
     * one can be seen, and "messages" while a merged chat shows several.
     */
    @Override
    public void pinSeenChanged() {
        if (placingChats) return;
        int seen = chats(LiveChat::pinSeen);
        if (java.util.Objects.equals(StreamView.pinHint(seen), StreamView.pinHint(hintPins))) return; // the same words: three for two changes nothing
        hintPins = seen;
        hint.setText(KeyHints.of(StreamView.OPTIONS_HINT, StreamView.pinHint(seen)));
    }

    /** With several streams, whether this arrow picks another stream now (its own bar isn't using it). */
    private static boolean arrowPicks(int k, StreamView s) {
        return s == null || StreamView.arrowMovesBetween(k, s.usesArrow(k), s.video() != null);
    }

    /** An arrow that picks a stream. With no outline showing you can't see which stream is picked: the first press only shows it. */
    private void pick(int k) {
        if (!outlineShowing()) {
            showHud();
            flashOutline();
        } else move(k == KeyEvent.KEYCODE_DPAD_UP ? 0 : k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : k == KeyEvent.KEYCODE_DPAD_DOWN ? 2 : 3);
    }

    /**
     * Whether a ▲ press waits for its release before it picks a stream: with several streams while a pinned message
     * can be seen (the key bar says to hold ▲ then). Picked at once, the stream above would bring its own chat in
     * place of the one whose pinned message was to be dismissed (review, 2026-12-28).
     */
    private boolean upWaits(StreamView s) {
        return upWaits(panes.size(), hintPins, seekPane != null) && arrowPicks(KeyEvent.KEYCODE_DPAD_UP, s);
    }

    static boolean upWaits(int streams, int pinsSeen, boolean seeking) {
        return streams > 1 && pinsSeen > 0 && !seeking;
    }

    /**
     * Whether this ▲ press only turns Audio only off ({@code dim}: the picked stream's black screen takes keys). With
     * several streams an arrow that picks a stream never gets that far, so there ▲ stays what it is, hold and all
     * (review, 2026-12-28: the key bar said to hold ▲ and nothing came of it).
     */
    static boolean upEndsAudioOnly(int streams, boolean dim, boolean picks) {
        return dim && !(streams > 1 && picks);
    }

    // ---------------- keys & lifecycle ----------------

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (Sheet.key(this, e) || alertKey(e)) {
            upHeld.reset(); // a ▲ press that goes to a menu isn't one begun here any more
            return true;
        }
        Pane p = activePane();
        StreamView s = p == null ? null : p.s;
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        // ▲ does what it does anyway (the bar, the next stream); held, it closes the pinned messages in chat and the
        // rest of that press does nothing more: only those in view as the press began. Not the press that turns Audio
        // only off, which does nothing else.
        if (k == KeyEvent.KEYCODE_DPAD_UP && !upEndsAudioOnly(panes.size(), s != null && s.dimTakesKeys(), arrowPicks(k, s))) {
            if (down && e.getRepeatCount() == 0) for (Pane q : panes) if (q.s != null && !q.s.released && q.s.liveChatView() != null) q.s.liveChatView().beginPinHold();
            int up = upHeld.key(down, e.getRepeatCount(), e.getEventTime(), e.isCanceled(), hintPins > 0, upWaits(s), this::closePins);
            if (up == Press.Hold.PRESSED) pick(k);
            if (up != Press.Hold.PASS) return true;
        }
        if (seekKey(e)) return true;
        if (panes.size() > 1) {
            boolean arrow = k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
                    || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (arrow && arrowPicks(k, s)) {
                if (down) pick(k);
                return true;
            }
            if (k == KeyEvent.KEYCODE_VOLUME_MUTE) {
                if (down && e.getRepeatCount() == 0) {
                    allMuted = !allMuted;
                    applySound();
                    showHud();
                }
                return true;
            }
            if ((k == KeyEvent.KEYCODE_CHANNEL_UP || k == KeyEvent.KEYCODE_CHANNEL_DOWN) && !store.lineups().isEmpty()) {
                if (down && e.getRepeatCount() == 0) cycleLineup(k == KeyEvent.KEYCODE_CHANNEL_UP ? 1 : -1);
                return true;
            }
        }
        if (s != null && s.key(e)) return true;
        if (k == KeyEvent.KEYCODE_BACK) {
            if (down && e.getRepeatCount() == 0) {
                if (s != null) back(s);
                else finish();
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        stopped = false;
        inBackground = false;
        lastPlayedAt = android.os.SystemClock.uptimeMillis(); // back on screen: awake again, for a while at least
        layout(); // the chat column again, if it's on
        device.started(true);
        updates.resumeAll(() -> {
            for (Pane p : panes) {
                p.s.resume();
                p.s.updateEndChecks();
                p.s.resetProgress();
            }
        });
        if (settleDue) {
            settleDue = false;
            settle();
        } else rememberStreams(); // another player opened over this one has put its own there
        main.removeCallbacks(watchdog);
        main.postDelayed(watchdog, WATCH_EVERY_MS);
    }

    /** Going behind another screen, or closing: each player may still take its picture for Continue watching (once stopped, it has none). */
    @Override
    protected void onPause() {
        super.onPause();
        for (Pane p : panes) p.s.leaving();
    }

    @Override
    protected void onStop() {
        super.onStop();
        started = false;
        stopped = true;
        device.started(false);
        ChatLayout.clearColumn(chatColumn); // other screens place their chat as usual
        main.removeCallbacks(watchdog);
        NowOnTv.clearNow(this);
        for (Pane p : panes) {
            p.s.updateEndChecks();
            p.s.pause();
        }
    }

    /** No Sidestream screen shows (also when another of Sidestream's screens covered this one first): the decoders go. */
    @Override
    public void toBackground() {
        if (started) return;
        inBackground = true; // streams started meanwhile (a stream's recording taking over) free theirs too
        for (Pane p : panes) {
            p.s.freeDecoders();
            ChatStats stats = p.s.chatStatsView();
            if (stats != null) stats.flush(); // what was counted since the last checkpoint, saved before Android may close the app
        }
    }

    private boolean inBackground;

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        getSharedPreferences("settings", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(columnPrefs);
        ChatLayout.clearColumn(chatColumn);
        device.release();
        for (Pane p : panes) p.s.release();
        panes.clear();
        super.onDestroy();
    }
}

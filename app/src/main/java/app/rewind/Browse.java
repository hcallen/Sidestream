package app.rewind;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What Search &amp; browse and the stream picker (Add stream, Change stream) share, so both filter the same way: the
 * categories a live list can be narrowed to, the live lists themselves, what each filter's pill says, and the language
 * menu. No views here: plain Java, so tests run it.
 */
final class Browse {
    private Browse() {
    }

    // ---------------- categories ----------------

    /** YouTube looks a category up as a search, so anything works except site-specific names. */
    private static final List<String> YOUTUBE_CATS = Arrays.asList(
            "Gaming", "News", "Politics", "Sports", "Music", "Podcasts", "Finance", "Tech");

    /** The categories a service lists without being asked, for its menu of them: YouTube's. Odysee's load next; the others have none, or tiles in the results. */
    static List<String> startingCategories(Service s) {
        return s == Service.YOUTUBE ? YOUTUBE_CATS : Collections.emptyList();
    }

    /** The service whose categories should show, or null when browsing "All services" with several services enabled. */
    static Service categoryService(Service filter) {
        if (filter != null) return filter;
        List<Provider> ready = Provider.readyOnes();
        return ready.size() == 1 ? ready.get(0).service() : null;
    }

    /** The services asked: all that are ready, or only the one the filter names. */
    static List<Provider> providers(Service filter) {
        List<Provider> out = Provider.readyOnes();
        if (filter != null) out.removeIf(p -> p.service() != filter);
        return out;
    }

    /** A service's popular categories, for half an hour: they change slowly, and the picker would ask at every opening. */
    private static final Recent<List<String>> TOP = new Recent<>(Service.values().length, 30 * 60_000);

    /** These services' popular categories, in their order, once each; a service that doesn't answer is left out (and asked again next time). */
    static Set<String> topCategories(List<Provider> providers) {
        Set<String> out = new LinkedHashSet<>();
        for (Provider p : providers) {
            String key = p.service().name();
            List<String> top = TOP.get(key, System.currentTimeMillis());
            if (top == null) {
                try {
                    top = p.topCategories();
                    TOP.put(key, top, System.currentTimeMillis());
                } catch (Exception ignored) {
                    continue;
                }
            }
            out.addAll(top);
        }
        return out;
    }

    /** Does a stream's category belong under the chip? ("Grand Theft Auto V (GTA)" for "GTA" too.) */
    static boolean matches(String streamCat, String cat) {
        if (streamCat == null || streamCat.isEmpty()) return false;
        String a = streamCat.toLowerCase(Locale.ROOT), b = cat.toLowerCase(Locale.ROOT);
        return a.equals(b) || a.contains(b) || (b.length() > 3 && b.contains(a));
    }

    /**
     * The category pill shows while nothing is typed (a typed search isn't in a category), where there's a menu of
     * them ({@link Cats#menu}: not where categories are tiles in the results, nor for all services) with one to pick
     * or drop.
     */
    static boolean categoryVisible(String query, Cats cats) {
        return query.isEmpty() && cats.menu() && (!cats.list.isEmpty() || cats.selected != null);
    }

    /** About this many categories for what's typed: a row of them on the screen, shared out among the services. */
    static final int CATEGORIES_MOST = 8;
    /** A service's part of the row is never less than this many, however many services share it. */
    static final int CATEGORIES_LEAST = 3;

    /** How many of its categories each of {@code services} services gets of the row: all of it for one, half each for two. */
    static int categoriesEach(int services) {
        return Math.max(CATEGORIES_LEAST, CATEGORIES_MOST / Math.max(1, services));
    }

    /**
     * The categories (games) named like what's typed, a service's after the other's, as each service finds them
     * ({@link Provider#searchCategories}). Only of services whose categories can be followed
     * ({@link Service#hasCategories}); one that doesn't answer is left out. Asks the services: not for the main thread.
     */
    static List<Category> categoriesNamed(String q, List<Provider> providers) {
        String words = q.trim().toLowerCase(Locale.ROOT);
        List<Category> out = new ArrayList<>();
        if (words.isEmpty()) return out;
        List<Provider> asked = new ArrayList<>();
        for (Provider p : providers) if (p.service().hasCategories()) asked.add(p);
        List<List<Category>> searched = searched(asked, q);
        List<List<Category>> lists = new ArrayList<>();
        for (int i = 0; i < asked.size(); i++) {
            List<Category> found = new ArrayList<>();
            if (i < searched.size() && searched.get(i) != null) found.addAll(searched.get(i));
            if (!found.isEmpty()) lists.add(found);
        }
        // The row is shared among the services that found any: every one's are in sight, not the first one's alone.
        int each = categoriesEach(lists.size());
        for (List<Category> found : lists) out.addAll(named(words, found, each));
        return out;
    }

    /**
     * The same as a search's results show them (Search &amp; browse and the stream pop-up): the most watched first,
     * whichever service they're on (owner, 2026-12-24: "sort by viewers instead of service"). Network.
     */
    static List<Category> categoriesByViewers(String q, List<Provider> providers) {
        return byViewers(categoriesNamed(q, providers), Browse::watching);
    }

    /** How many watch each of these now, as their tiles say ({@link CategoryLive#countsNow}), asked at once; below 0 where a service doesn't say. Network. */
    private static long[] watching(List<Category> found) {
        long[] out = new long[found.size()];
        Arrays.fill(out, -1);
        List<java.util.concurrent.Callable<CategoryLive.Counts>> asks = new ArrayList<>();
        for (Category c : found) asks.add(() -> CategoryLive.countsNow(c.ref()));
        Workers.asTheyFinish(asks, (sofar, failures, last) -> {
            if (last) for (int i = 0; i < out.length; i++) if (sofar.get(i) != null) out[i] = sofar.get(i).viewers;
            return true;
        });
        return out;
    }

    /**
     * Found categories, the most watched first. {@code viewers}: how many watch each of the ones handed over, below 0
     * when that isn't known (those come last); asked once, and not at all about one alone. As many watching: as found.
     */
    static List<Category> byViewers(List<Category> found, java.util.function.Function<List<Category>, long[]> viewers) {
        if (found.size() < 2) return found;
        long[] counted = viewers.apply(found);
        Map<Category, Long> watched = new java.util.IdentityHashMap<>();
        for (int i = 0; i < counted.length; i++) watched.put(found.get(i), counted[i]);
        List<Category> out = new ArrayList<>(found);
        out.sort((x, y) -> Long.compare(watched.get(y), watched.get(x)));
        return out;
    }

    /**
     * What each of these services' own search finds for {@code q}, in their order; null for one that didn't answer.
     * Several are asked at once, so the row waits for the slowest, not for all of them added up (on the shared
     * threads: not for one of those to wait on).
     */
    private static List<List<Category>> searched(List<Provider> providers, String q) {
        List<java.util.concurrent.Callable<List<Category>>> asks = new ArrayList<>();
        for (Provider p : providers) asks.add(() -> p.searchCategories(q));
        List<List<Category>> out = new ArrayList<>();
        if (asks.size() > 1) {
            Workers.asTheyFinish(asks, (sofar, failures, last) -> {
                if (last) out.addAll(sofar);
                return true;
            });
            return out;
        }
        for (java.util.concurrent.Callable<List<Category>> ask : asks) {
            try {
                out.add(ask.call());
            } catch (Exception e) {
                out.add(null);
            }
        }
        return out;
    }

    /**
     * One service's part of {@link #categoriesNamed}: the one named exactly {@code words} first, then the rest in
     * their order, once each (one with a picture is the one kept), the first {@code most}.
     */
    static List<Category> named(String words, List<Category> found, int most) {
        List<Category> out = new ArrayList<>();
        for (Category c : found) if (c.name.equalsIgnoreCase(words)) keep(out, c);
        for (Category c : found) keep(out, c);
        return out.size() > most ? new ArrayList<>(out.subList(0, most)) : out;
    }

    /** Adds a category once; the same one again only brings its picture, when the one kept has none. */
    private static void keep(List<Category> out, Category c) {
        int at = Category.at(out, c.ref());
        if (at < 0) out.add(c);
        else if (out.get(at).image.isEmpty() && !c.image.isEmpty()) out.set(at, new Category(c.service, out.get(at).name, c.image));
    }

    /** The one of a service's called exactly this (whatever its capitals), asked of that service; null when it has none. Network. */
    static Category categoryCalled(Service s, String name) {
        for (Provider p : Provider.readyOnes()) {
            if (p.service() != s) continue;
            List<Category> found = categoriesNamed(name, Collections.singletonList(p));
            int at = Category.at(found, Category.ref(s, name));
            return at < 0 ? null : found.get(at);
        }
        return null;
    }

    /**
     * Which streams a list that has both shows (the stream pop-up's pill; owner, 2026-12-24): live ones and past
     * ones, or one kind only.
     */
    enum Streams {
        BOTH("All streams"), LIVE("Live streams"), PAST("Past streams");

        /** The pill's words, and the choice's row (English: {@link I18n} translates). */
        final String label;

        Streams(String label) {
            this.label = label;
        }

        /** Live streams are listed: yours, everyone's, the channels and categories a search finds. */
        boolean live() {
            return this != PAST;
        }

        /** Past streams are listed. */
        boolean past() {
            return this != LIVE;
        }

        /** The choices as a pill's rows, the one chosen ticked; {@code choose} hears of another one. */
        static void rows(List<Sheet.Row> rows, Streams now, java.util.function.Consumer<Streams> choose) {
            for (Streams s : values()) {
                rows.add(new Sheet.Row(Sheet.tick(s == now) + I18n.t(s.label), null, () -> {
                    if (s != now) choose.accept(s);
                }, false));
            }
        }
    }

    /**
     * Where a category was chosen from, in a list's rows: what was typed, the service, the category and (in the stream
     * pop-up) the group picked then, and the one chosen ({@link Category#ref}).
     */
    static final class Chosen {
        final String query, category, ref;
        final Service filter;
        final Store.Group group;

        Chosen(String query, Service filter, String category, Store.Group group, String ref) {
            this.query = query;
            this.filter = filter;
            this.category = category;
            this.group = group;
            this.ref = ref;
        }
    }

    /**
     * The categories chosen from results, one after the other: Back brings the search the last was chosen from back
     * (Search &amp; browse and the stream pop-up), instead of leaving it behind with what was found.
     */
    static final class Trail {
        private final java.util.ArrayDeque<Chosen> steps = new java.util.ArrayDeque<>();

        void chose(String query, Service filter, String category, String ref) {
            chose(query, filter, category, null, ref);
        }

        /** The same from a group's rows: Back picks the group again. */
        void chose(String query, Service filter, String category, Store.Group group, String ref) {
            steps.addLast(new Chosen(query, filter, category, group, ref));
        }

        /**
         * Back was pressed with this showing ({@code service}: the one whose categories show, {@link #categoryService}):
         * where the category shown was chosen from, to go back to. Null when it's something else by now (another
         * search, service or category since): Back is then the screen's own, and nothing is kept of the way here.
         */
        Chosen back(String query, Service service, String category) {
            Chosen last = steps.pollLast();
            if (last != null && query.isEmpty() && service == Category.service(last.ref) && Category.name(last.ref).equalsIgnoreCase(category)) return last;
            steps.clear();
            return null;
        }
    }

    /** What the star pill beside a picked category says. */
    static String followCategoryLabel(boolean followed) {
        return I18n.t(followed ? "✓ Following category" : "Follow category");
    }

    /** The categories offered for the service chosen, and the one picked: one of these per screen. Main thread only. */
    static final class Cats {
        /** At most this many once a service's popular ones are in. */
        static final int MOST = 28;
        /** {@link #loaded}: nothing new; more to pick from (the pill is drawn again); the one picked isn't this service's (its list is loaded again too). */
        static final int SAME = 0, MORE = 1, DROPPED = 2;

        final List<String> list = new ArrayList<>();
        /** The categories followed ({@link Store#categories}, a {@link Category#ref} each): the service chosen's come first in the menu. */
        List<String> mine = Collections.emptyList();
        /** The service the list is for ({@link #categoryService}); null: all of them. */
        private Service service;
        /** The category picked; null: all. */
        String selected;
        /** A category chosen before switching to Odysee: kept selected if that service has it. */
        String pending;

        /**
         * Whether there's a menu of categories to pick from: only for one service whose categories aren't tiles in the
         * results. Where they are (Kick, Rumble, Twitch) one is chosen from its tile, since a menu couldn't list them
         * all; nor could one for all services.
         */
        boolean menu() {
            return service != null && !service.hasCategories();
        }

        /** Into the menu, where there is one. */
        void add(String name, boolean front) {
            if (!menu() || Store.nameAt(list, name) >= 0) return;
            if (front) list.add(0, name);
            else list.add(name);
        }

        /**
         * The service filter changed: {@code catSvc}'s starting categories ({@link #categoryService}). The one picked
         * stays only in a menu that has it: without a menu it was one service's own, chosen from its tile there.
         */
        void forService(Service catSvc) {
            service = catSvc;
            list.clear();
            pending = null;
            if (!menu()) {
                selected = null;
                return;
            }
            for (String c : startingCategories(catSvc)) add(c, false);
            if (selected == null) return;
            if (catSvc == Service.ODYSEE) pending = selected; // kept if its categories, loading next, have it
            else if (Store.nameAt(list, selected) < 0) selected = null; // e.g. Politics when switching from YouTube
        }

        /** The service's popular categories came in: added after its starting ones. Says what changed ({@link #SAME}, {@link #MORE}, {@link #DROPPED}). */
        int loaded(Collection<String> extra) {
            int before = list.size();
            for (String name : extra) {
                if (list.size() >= MOST) break;
                add(name, false);
            }
            if (pending == null) return list.size() > before ? MORE : SAME;
            boolean keep = Store.nameAt(list, pending) >= 0;
            pending = null;
            if (keep || selected == null) return MORE;
            selected = null;
            return DROPPED;
        }

        /** The categories followed channels are live in come first (Following only), in their order; true when any was new. */
        boolean front(Collection<String> theirs) {
            List<String> names = new ArrayList<>(theirs);
            int before = list.size();
            for (int i = names.size() - 1; i >= 0; i--) add(names.get(i), true);
            return before != list.size();
        }

        /** Picks this category, or drops it when it's the one picked (null: all categories); false when that changes nothing. */
        boolean pick(String category) {
            boolean active = picked(category);
            if (active && category == null) return false;
            pending = null;
            selected = active ? null : category;
            return true;
        }

        boolean picked(String category) {
            return category == null ? selected == null : category.equalsIgnoreCase(selected);
        }

        /** A category found by name (or followed) was chosen: picked (and in the menu, where there is one). False when it already was the one picked. */
        boolean choose(String category) {
            add(category, true);
            return !picked(category) && pick(category);
        }

        /** Whether a category followed is the service chosen's (all services: any is). */
        boolean offers(String ref) {
            return service == null || service == Category.service(ref);
        }

        /** The service chosen's category called this, as it's followed ({@link Category#ref}); null when one service isn't chosen, or its categories can't be followed. */
        String ref(String name) {
            return name == null || service == null || !service.hasCategories() ? null : Category.ref(service, name);
        }

        /** The categories followed that are the service chosen's and have these words in their name (none typed: all of them). */
        List<String> mineNamed(String words) {
            List<String> out = Category.like(mine, words);
            out.removeIf(m -> !offers(m));
            return out;
        }

        /** What the menu lists, by name: the categories followed that are the service chosen's, then the rest; the one picked is always in it. */
        List<String> choices() {
            List<String> out = new ArrayList<>();
            for (String m : mine) if (offers(m) && Store.nameAt(out, Category.name(m)) < 0) out.add(Category.name(m));
            for (String c : list) if (Store.nameAt(out, c) < 0) out.add(c);
            if (selected != null && Store.nameAt(out, selected) < 0) out.add(0, selected);
            return out;
        }

        /** The menu: All categories, then each; the one picked is ticked. */
        void rows(List<Sheet.Row> rows, Runnable changed) {
            List<String> choices = new ArrayList<>();
            choices.add(null);
            choices.addAll(choices());
            for (String category : choices) {
                Sheet.Row row = new Sheet.Row(Sheet.tick(picked(category)) + I18n.t(category == null ? "All categories" : category), null, () -> {
                    if (pick(category)) changed.run();
                }, false);
                rows.add(category == null ? row : row.again()); // the one ticked, chosen again, is dropped
            }
        }
    }

    // ---------------- what the pills say ----------------

    static String categoryLabel(String selected) {
        return I18n.t(selected == null ? "All categories" : selected) + " ▾";
    }

    static String followLabel(boolean followingOnly) {
        return I18n.t(followingOnly ? "✓ Following only" : "Following only");
    }

    static String languageLabel() {
        return I18n.t(Provider.languageName(Provider.language())) + " ▾";
    }

    /**
     * Whether a language means anything here: only for a service that says what language its streams are in, or for
     * all services when one of those is among them. Other services' lists never apply it.
     */
    static boolean languages(Service filter, List<Provider> ready) {
        List<Service> services = new ArrayList<>();
        for (Provider p : ready) services.add(p.service());
        return languagesAmong(filter, services);
    }

    /** {@link #languages} for these services ({@code filter} null: all of them). */
    static boolean languagesAmong(Service filter, Collection<Service> ready) {
        if (filter != null) return filter.languages();
        for (Service s : ready) if (s.languages()) return true;
        return false;
    }

    /** Any language again, as Clear leaves it. False when it already was: nothing is written, and nothing needs loading. */
    static boolean anyLanguage() {
        if (Provider.language().isEmpty()) return false;
        Provider.setLanguage("");
        return true;
    }

    /** The language menu: only names, "Any language" first; the one chosen is ticked. {@code after}: another was picked. */
    static void languageRows(List<Sheet.Row> rows, Runnable after) {
        String now = Provider.language();
        for (String code : Provider.languageChoices()) {
            rows.add(new Sheet.Row(Sheet.tick(code.equals(now)) + Provider.languageName(code), null, () -> {
                if (code.equals(now)) return;
                Provider.setLanguage(code);
                after.run();
            }, false));
        }
    }

    // ---------------- live lists ----------------

    /** A live list as it was shown, with the categories followed channels were in (Following only). */
    static final class LiveList {
        final List<Channel> channels;
        final Set<String> cats;

        LiveList(List<Channel> channels, Set<String> cats) {
            this.channels = channels;
            this.cats = cats;
        }
    }

    /** What a kept list was for: the category or search ({@code topic}; null: popular live), whose, which service, which language. */
    static String seenKey(String topic, boolean mine, Service only) {
        return (topic == null ? "" : topic.toLowerCase(Locale.ROOT)) + "|" + mine + "|" + only + "|" + Provider.language();
    }

    /** What each service is asked: its popular live streams, or those in the category (or about the words) {@code topic}; hidden channels left out. */
    static List<java.util.concurrent.Callable<List<Channel>>> asks(List<Provider> providers, String topic) {
        return asks(providers, (Ask) p -> topic == null ? p.liveNow() : p.liveInCategory(topic));
    }

    /** The same for a category's counts ({@link Provider#liveToCount}): their names and pictures aren't asked for. */
    static List<java.util.concurrent.Callable<List<Channel>>> counting(List<Provider> providers, String category) {
        return asks(providers, (Ask) p -> p.liveToCount(category));
    }

    /** What each service is asked for its live streams. */
    private interface Ask {
        List<Channel> of(Provider p) throws java.io.IOException;
    }

    private static List<java.util.concurrent.Callable<List<Channel>>> asks(List<Provider> providers, Ask ask) {
        List<java.util.concurrent.Callable<List<Channel>>> asks = new ArrayList<>();
        for (Provider p : providers) asks.add(() -> Store.dropHidden(ask.of(p)));
        return asks;
    }

    /** The lists that came back (a service still to answer, or that failed, left out). */
    static List<List<Channel>> answered(List<List<Channel>> sofar) {
        List<List<Channel>> out = new ArrayList<>();
        for (List<Channel> l : sofar) if (l != null) out.add(l);
        return out;
    }

    /** Each list's first, then each one's second, and so on: the services in turn (one still to answer, null, is passed over). */
    static <T> void inTurn(List<List<T>> lists, java.util.function.Consumer<T> each) {
        for (int i = 0; ; i++) {
            boolean any = false;
            for (List<T> l : lists) {
                if (l == null || i >= l.size()) continue;
                any = true;
                each.accept(l.get(i));
            }
            if (!any) break;
        }
    }

    /** Mixes the services: the best of each in turn, without repeats. */
    static List<Channel> interleave(List<List<Channel>> lists) {
        List<Channel> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        inTurn(lists, c -> {
            if (seen.add(LiveState.key(c))) out.add(c);
        });
        return out;
    }

    /** The categories these live channels are in, in their order. */
    /** Those of the channels on this service (all of them when none is chosen). */
    static List<Channel> on(List<Channel> channels, Service only) {
        if (only == null) return channels;
        List<Channel> out = new ArrayList<>();
        for (Channel c : channels) if (c.service == only) out.add(c);
        return out;
    }

    static Set<String> categoriesOf(List<Channel> live) {
        Set<String> out = new LinkedHashSet<>();
        for (Channel c : live) if (!c.liveCategory.isEmpty()) out.add(c.liveCategory);
        return out;
    }

    /** Whether a followed live channel belongs in the list for {@code topic}: in that category, or (a typed search, {@code q}) with those words in its title or name. */
    static boolean inTopic(Channel c, String q, String topic) {
        if (topic == null || matches(c.liveCategory, topic)) return true;
        String tl = topic.toLowerCase(Locale.ROOT);
        return !q.isEmpty() && (c.liveTitle.toLowerCase(Locale.ROOT).contains(tl) || c.name.toLowerCase(Locale.ROOT).contains(tl));
    }

    /**
     * The list shown from the services' answers so far. Everyone's: the services mixed. Following only ({@code mine}):
     * the followed channels that are live and in the topic, then followed ones the services listed that the live check
     * didn't have, most viewers first.
     */
    static LiveList listed(String q, String topic, boolean mine, List<Channel> followed, List<List<Channel>> lists, Set<String> followedKeys) {
        if (!mine) return new LiveList(interleave(lists), new LinkedHashSet<>());
        Map<String, Channel> out = new LinkedHashMap<>();
        for (Channel c : followed) if (inTopic(c, q, topic)) out.put(c.key().toLowerCase(Locale.ROOT), c);
        for (List<Channel> l : lists) for (Channel c : l) {
            String k = c.key().toLowerCase(Locale.ROOT);
            if (followedKeys.contains(k)) out.putIfAbsent(k, c);
        }
        List<Channel> res = new ArrayList<>(out.values());
        Collections.sort(res, (a, b) -> Long.compare(b.viewers, a.viewers));
        return new LiveList(res, categoriesOf(followed));
    }

    /** What's said when a live list is empty: for this category (null: none), whose, and on which service (null: all). */
    static String none(String topic, boolean mine, Service filter) {
        String on = filter == null ? null : filter.label, in = I18n.t(topic);
        return topic == null ? (mine ? (on == null ? I18n.t("None of the channels you follow are live right now.") : I18n.f("None of the channels you follow are live on %s right now.", on))
                : on == null ? I18n.t("No live streams right now.") : I18n.f("No live streams on %s right now.", on))
                : mine ? (on == null ? I18n.f("None of the channels you follow are live in %s right now.", in) : I18n.f("None of the channels you follow are live in %s on %s right now.", in, on))
                : on == null ? I18n.f("No live streams in %s right now.", in) : I18n.f("No live streams in %s on %s right now.", in, on);
    }
}

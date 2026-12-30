package app.rewind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Following categories (games) from the Add categories screens, on the TV and on the page: names typed for a
 * service, each matched to a real category of its, or a saved page of the ones followed on Twitch or Kick (neither
 * offers that list to an app).
 */
final class Categories {
    /** {@link Importer#run}'s source for categories: a saved page's, whichever service's it is. */
    static final String SOURCE = "categories";

    /** {@link Importer#run}'s source for names typed for one service's categories ("categories:twitch"). */
    static String source(Service s) {
        return SOURCE + ":" + s.name().toLowerCase(java.util.Locale.ROOT);
    }

    /** Whether an import's source is categories, a saved page's or one service's. */
    static boolean sourced(String source) {
        return source != null && (SOURCE.equalsIgnoreCase(source) || source.toLowerCase(java.util.Locale.ROOT).startsWith(SOURCE + ":"));
    }

    /** The service the names of an import are for; null when its source names none (a saved page says whose it is). */
    static Service service(String source) {
        return source == null || source.length() <= SOURCE.length() ? null : Service.tryOf(source.substring(SOURCE.length() + 1).toUpperCase(java.util.Locale.ROOT));
    }

    /** The services whose categories can be followed now: shown, and with categories of their own ({@link Service#hasCategories}). */
    static List<Service> services() {
        List<Service> out = new ArrayList<>();
        for (Service s : Service.values()) if (s.hasCategories() && Provider.shown(s)) out.add(s);
        return out;
    }

    private Categories() {
    }

    /** A followed category's card on twitch.tv/directory/following/games; the side menu's category links are suggestions, and aren't cards. */
    private static final Pattern TWITCH_CARD = Pattern.compile("\\bgame-card__link\\b");
    // Inside the one tag only ("<" ends it too): a page cut off in a tag can't be read over and over from each "<h2".
    private static final Pattern TWITCH_NAME = Pattern.compile("<h2\\b[^<>]*\\stitle=\"([^\"]+)\"");
    /** The part of kick.com/following that lists the categories followed; the page's other category links are streams' and a list to browse. */
    private static final Pattern KICK_FOLLOWED = Pattern.compile("\\bdata-testid=[\"']following-categories[\"']");
    /** What marks a link as a category's card; the link's tag is found whole first ({@link Importer#LINK_TAG}). */
    private static final Pattern KICK_CARD = Pattern.compile("\\bdata-testid=[\"']category-card-link-[\\w-]+[\"']");

    /** The categories followed in a page saved from Twitch (Following ▶ Categories) or Kick (Following), {@link Category#ref} each, once each; none in any other page. */
    static List<String> inPage(String html) {
        List<String> out = new ArrayList<>();
        // A card's name is in the heading between its link and the next card's (the saved pages' links are Importer's).
        Matcher link = Importer.LINK_TAG.matcher(html), name = TWITCH_NAME.matcher(html);
        for (int at = -1; ; ) {
            int next = -1;
            while (next < 0 && link.find()) if (TWITCH_CARD.matcher(link.group()).find()) next = link.end();
            if (at >= 0 && name.region(at, next < 0 ? html.length() : next).find()) add(out, Service.TWITCH, name.group(1));
            if (next < 0) break;
            at = next;
        }
        int[] section = J.section(html, KICK_FOLLOWED);
        if (section != null) {
            // A card is a link marked as one, with nothing but its name inside.
            link.reset().region(section[0], section[1]);
            while (link.find()) {
                if (!KICK_CARD.matcher(link.group()).find()) continue;
                int end = html.indexOf('<', link.end());
                if (end > link.end() && end < section[1] && html.startsWith("</a>", end)) add(out, Service.KICK, html.substring(link.end(), end));
            }
        }
        return out;
    }

    private static void add(List<String> out, Service s, String escaped) {
        String name = J.html(escaped).trim();
        if (!name.isEmpty() && Store.nameAt(out, Category.ref(s, name)) < 0) out.add(Category.ref(s, name));
    }

    /**
     * Follows the saved page's categories, or the names typed: {@code service}'s (null: on every service that has one
     * called that), and says how it went. Asks the services about typed names: not for the main thread.
     */
    static Outcome add(Store store, Service service, String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) return Outcome.failed(I18n.t("Type a category's name or choose a saved page first."));
        List<String> found = new ArrayList<>(), missing = new ArrayList<>();
        List<Category> pictured = new ArrayList<>();
        if (text.contains("<")) {
            found = inPage(text);
            if (found.isEmpty()) return Outcome.failed(I18n.t("No followed categories in that page. Sign in, open Following ▶ Categories on Twitch or Following on Kick, then save the page again."));
        } else {
            List<Service> on = service != null ? Collections.singletonList(service) : services();
            for (String token : Importer.names(text)) {
                String name = token.trim();
                if (name.length() < 2) continue;
                boolean any = false;
                for (Service s : on) {
                    Category real = Browse.categoryCalled(s, name);
                    if (real == null) continue;
                    any = true;
                    if (Store.nameAt(found, real.ref()) < 0) {
                        found.add(real.ref());
                        pictured.add(real);
                    }
                }
                if (!any) missing.add(name);
            }
        }
        Outcome done = followed(store, found, missing).noting(text.contains("<") ? "" : Importer.tooMany(text));
        store.keepCategoryArt(pictured);
        return done;
    }

    /** Follows these and sums it up: followed, already followed, not found (with their names, for the page). */
    static Outcome followed(Store store, List<String> found, List<String> missing) {
        List<String> had = store.allCategories(), added = new ArrayList<>(), names = new ArrayList<>();
        for (String ref : found) {
            if (Store.nameAt(had, ref) >= 0) continue;
            added.add(ref);
            names.add(Category.name(ref));
        }
        store.followCategories(added);
        int already = found.size() - added.size();
        String none = missing.isEmpty() ? "" : I18n.f("No category is called %s.", String.join(", ", missing));
        if (found.isEmpty()) return Outcome.failed(none);
        Outcome done = Outcome.done(already > 0 ? I18n.f("Followed %s (%d already followed).", count(added.size()), already) : I18n.f("Followed %s.", count(added.size())));
        List<Outcome.Part> parts = new ArrayList<>();
        parts.add(new Outcome.Part(I18n.t("Followed"), null, added.size(), names));
        if (already > 0) parts.add(Importer.alreadyFollowed(already));
        if (!missing.isEmpty()) parts.add(new Outcome.Part(I18n.t("Not found"), null, missing.size(), missing));
        return done.plus(none).summed(done.text, parts);
    }

    /** These followed categories ({@link Category#ref} each) with the pictures kept for them ("" where none is). */
    static List<Category> pictured(Store store, List<String> refs) {
        java.util.Map<String, String> art = store.categoryArt();
        List<Category> out = new ArrayList<>();
        for (String ref : refs) out.add(Category.of(ref, art.get(Category.key(ref))));
        return out;
    }

    /** When each category's picture was last looked for while the app has run. */
    private static final java.util.Map<String, Long> ASKED = new java.util.HashMap<>();
    /** A picture that wasn't found (the TV was offline, its service not ready yet) is looked for again this much later, not at every draw. */
    static final long RETRY_MS = 10 * 60_000L;

    /** The ones of these shown without a picture (a saved page's, a backup's) to look up now: not looked for lately, and from now they count as asked. */
    static List<String> toPicture(List<Category> shown, long now) {
        List<String> out = new ArrayList<>();
        synchronized (ASKED) {
            for (Category c : shown) {
                if (!c.image.isEmpty()) continue;
                String key = Category.key(c.ref());
                Long at = ASKED.get(key);
                if (at != null && now >= at && now - at < RETRY_MS) continue;
                ASKED.put(key, now);
                out.add(c.ref());
            }
        }
        return out;
    }

    /** Looks these categories' pictures up and keeps them. True when one was kept: the tiles are drawn again. Network. */
    static boolean picture(Store store, List<String> refs) {
        List<Category> found = new ArrayList<>();
        for (String ref : refs) {
            Category real = Browse.categoryCalled(Category.service(ref), Category.name(ref));
            if (real != null && !real.image.isEmpty()) found.add(real);
        }
        return !found.isEmpty() && store.keepCategoryArt(found);
    }

    /** A followed category as a menu's title says it: its name, and whose it is ("Chess · Twitch"). */
    static String label(String ref) {
        return Category.name(ref) + " · " + Category.service(ref).label;
    }

    /** A line with the categories counted after it ("3 channels · 2 categories"); none: the line alone. */
    static String and(String line, int categories) {
        return categories > 0 ? line + " · " + count(categories) : line;
    }

    /** "1 category" / "3 categories". */
    static String count(int n) {
        return n == 1 ? I18n.t("1 category") : I18n.f("%d categories", n);
    }
}

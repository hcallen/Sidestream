package app.rewind;

/**
 * A category (a game, or a kind of stream) on one service, as that service names it, with its picture ("" when the
 * service gave none). Twitch's Chess and Kick's are two categories, as two services' channels of one name are.
 */
final class Category {
    final Service service;
    final String name, image;

    Category(Service service, String name, String image) {
        this.service = service;
        this.name = name;
        this.image = image == null ? "" : image;
    }

    /** Between a category's service and its name in {@link #ref}: in no service's name. */
    private static final char SEP = '|';

    /** What a followed category is saved and passed around as: its service, then its name ("TWITCH|Chess"). */
    String ref() {
        return ref(service, name);
    }

    static String ref(Service s, String name) {
        return s.name() + SEP + name.trim();
    }

    /**
     * A category saved or sent in, as it's written now: one given by name alone (before a category had a service) is
     * Twitch's; "" for one with no name, which is no category.
     */
    static String ref(String saved) {
        String n = name(saved);
        return n.isEmpty() ? "" : ref(service(saved), n);
    }

    /** The service a reference starts with, whatever its capitals; null when it starts with none. */
    private static Service served(String ref) {
        int bar = ref.indexOf(SEP);
        return bar <= 0 ? null : Service.tryOf(ref.substring(0, bar).trim().toUpperCase(java.util.Locale.ROOT));
    }

    /** The service of a category passed around as {@link #ref}. */
    static Service service(String ref) {
        Service s = served(ref);
        return s != null ? s : Service.TWITCH;
    }

    /** The name of a category passed around as {@link #ref}: what's shown, and what its service is asked for. */
    static String name(String ref) {
        return served(ref) == null ? ref.trim() : ref.substring(ref.indexOf(SEP) + 1).trim();
    }

    /** A followed category with the picture kept for it. */
    static Category of(String ref, String image) {
        return new Category(service(ref), name(ref), image);
    }

    /** What a category's picture and live list are kept under: its reference, whatever its capitals or the room around it. */
    static String key(String ref) {
        return ref.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /** Where this one is in a list, whatever its capitals; -1 when it isn't. */
    static int at(java.util.List<Category> list, String ref) {
        return Store.nameAt(refs(list), ref);
    }

    /** The names alone, in the list's order: what a service lists of its own. */
    static java.util.List<String> names(java.util.List<Category> list) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (Category c : list) out.add(c.name);
        return out;
    }

    /** Those of these categories ({@link #ref} each) with the words in their name, in their order; no words: all of them. */
    static java.util.List<String> like(java.util.List<String> refs, String words) {
        String w = words.trim().toLowerCase(java.util.Locale.ROOT);
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String r : refs) if (name(r).toLowerCase(java.util.Locale.ROOT).contains(w)) out.add(r);
        return out;
    }

    static java.util.List<String> refs(java.util.List<Category> list) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (Category c : list) out.add(c.ref());
        return out;
    }
}

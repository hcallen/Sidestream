package app.rewind;

/**
 * The messages that stand out in chat, each with an outline in a colour of its own (Settings → Chat → Highlights,
 * the player's Chat menu and the phone page all list them from here).
 */
enum Highlight {
    /** The message pinned at the top of chat. */
    PINNED("pinned", "pinnedColor", Colors.WHITE, "Pinned messages", "Pinned", "📌"),
    /** A message that @mentions the streamer. */
    MENTION("mentions", "mentionColor", Colors.GREEN, "Streamer mentions", "Mentions", "📣"),
    /** Support: subs, gifts, tips, and the like ({@link Support}). */
    SUPPORT("support", "supportColor", Colors.BLUE, "Support messages", "Paid", "💰"),
    /** A Twitch message a moderator removed, while those are highlighted. */
    REMOVED("removed", "removedColor", Colors.RED, "Removed messages", "Removed", "🛡"),
    /** A message with one of the words the viewer highlights ({@link NameList#WORDS}). */
    WORD("words", "wordColor", Colors.YELLOW, NameList.WORDS.title, "Words", NameList.WORDS.symbol);

    /** Its own menu's id: Highlights lists the highlights, and each opens a menu with its switch and its colour (owner, 2026-12-28). */
    final String id;
    /** Where its colour is saved, also its setting's id ({@link SettingsActivity#TEXT}). */
    final String key;
    /** Its colour until another is picked: the five are as far apart as they get (owner, 2026-12-31). */
    final int byDefault;
    /**
     * Its name, as its row and its menu are headed; the one word for it where the highlights are listed on a row's one
     * line ("Pinned · Mentions · Removed · Words"; owner, 2026-12-28); and its symbol in the player's menu.
     */
    final String title, brief, symbol;

    Highlight(String id, String key, int byDefault, String title, String brief, String symbol) {
        this.id = id;
        this.key = key;
        this.byDefault = byDefault;
        this.title = title;
        this.brief = brief;
        this.symbol = symbol;
    }

    /** The highlight whose menu is {@code id}; null: none is. */
    static Highlight of(String id) {
        for (Highlight h : values()) if (h.id.equals(id)) return h;
        return null;
    }

    /** Its row's title in the player's menu. */
    String row() {
        return symbol + "  " + title;
    }

    /** Whether its messages are in chat at all, as the settings are: support and removed messages can be left out. */
    boolean shown(Store store) {
        return this == SUPPORT ? store.showSupport() : this != REMOVED || store.showRemoved();
    }

    /** The same with the services shown in Settings, and not for messages that are switched off themselves ({@link Store#showSupport}, {@link Store#showRemoved}). */
    boolean offered(Store store) {
        return shown(store) && offered(Provider::shown);
    }

    /**
     * Whether it can do anything with the services shown ({@code shown}): pinned messages where a chat says what is
     * pinned, removed messages on Twitch, mentions and words where a service has chat.
     */
    boolean offered(java.util.function.Predicate<Service> shown) {
        switch (this) {
            case PINNED: return SettingGates.offered(Store.PINNED_MESSAGES, shown);
            case SUPPORT: return SettingGates.offered("supportHighlight", shown);
            case REMOVED: return SettingGates.offered("highlightRemoved", shown);
            default: return SettingGates.offered(key, shown);
        }
    }

    /**
     * How it is set now, in the TV's language, for its row: what its switch says ({@link #swatch} goes in front of it, not
     * the colour's name; owner, 2026-12-29). {@code services}: whose lists of words count.
     */
    String state(Store store, java.util.Collection<Service> services) {
        switch (this) {
            case PINNED: return I18n.t(store.pinnedMessages() ? "On" : "Off");
            case MENTION: return I18n.t(store.streamerMentions() ? "On" : "Off");
            case SUPPORT: return I18n.t(store.supportHighlight() ? "On" : "Off");
            case REMOVED: return I18n.t(store.highlightRemoved() ? "On" : "Off");
            default:
                return NameList.WORDS.howMany(store, services);
        }
    }

    /** The colour of the swatch in front of its row's value; 0, none, while nothing is highlighted: it is off, or no words are on the list (owner, 2026-12-31). */
    int swatch(Store store, java.util.Collection<Service> services) {
        return on(store) && (this != WORD || NameList.WORDS.count(store, services) > 0) ? store.highlightColor(this) : 0;
    }

    /** Whether its outline is drawn at all, as the settings are. (Its colour can be picked either way.) */
    boolean on(Store store) {
        switch (this) {
            case PINNED: return store.pinnedMessages();
            case MENTION: return store.streamerMentions();
            case SUPPORT: return store.supportHighlight();
            case REMOVED: return store.highlightRemoved();
            default: return true; // the words on the list are its switch
        }
    }

    /** The colours by name, strong enough to tell apart across a room (owner, 2026-12-31: "some of them are too pastel"). */
    static final class Colors {
        static final int GREEN = 0xFF00D936, RED = 0xFFFF2020, WHITE = Ui.TEXT, YELLOW = 0xFFFFE600, BLUE = 0xFF2B7BFF;
        private static final int ORANGE = 0xFFFF8C00, PURPLE = 0xFF9D3DFF, PINK = 0xFFFF40C8, TURQUOISE = 0xFF00E5FF;
    }

    /** The colours an outline can have. */
    static final int[] COLORS = {Colors.GREEN, Colors.RED, Colors.WHITE, Colors.YELLOW, Colors.ORANGE, Colors.BLUE, Colors.PURPLE, Colors.PINK, Colors.TURQUOISE};
    /** The same up to 2026.12.23, in that order: still how they are saved ({@link #saved}). */
    private static final int[] BEFORE = {0xFF5EE37A, 0xFFE57373, Ui.TEXT, 0xFFFFD54A, 0xFFFF9E64, 0xFF5EA8E3, 0xFFC792EA, 0xFFFF8AC4, 0xFF4DD0E1};
    private static final String[] NAMES = {"Green", "Red", "White", "Yellow", "Orange", "Blue", "Purple", "Pink", "Turquoise"};

    static String colorName(int color) {
        for (int i = 0; i < COLORS.length; i++) if (COLORS[i] == color) return NAMES[i];
        return NAMES[0];
    }

    /** {@code saved} if it's one of {@link #COLORS}, or was; anything else (a colour a newer version saved, say) is this highlight's own. */
    int valid(int saved) {
        for (int i = 0; i < BEFORE.length; i++) if (BEFORE[i] == saved) return COLORS[i];
        return offered(saved) ? saved : byDefault;
    }

    /** How {@code color}, one of {@link #COLORS}, is saved: as versions before knew it, so a TV that still has one of those shows it too ({@link #valid} reads it back). */
    static int saved(int color) {
        for (int i = 0; i < COLORS.length; i++) if (COLORS[i] == color) return BEFORE[i];
        return color;
    }

    /** Whether {@code color} is one of {@link #COLORS}. */
    static boolean offered(int color) {
        for (int c : COLORS) if (c == color) return true;
        return false;
    }

    /** Whether the highlight whose colour is saved under {@code key} exists. */
    static boolean isKey(String key) {
        for (Highlight h : values()) if (h.key.equals(key)) return true;
        return false;
    }
}

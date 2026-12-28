package app.rewind;

/**
 * The boxes chat draws around messages that stand out, each in a colour of its own (Settings → Chat → Highlights,
 * the player's Chat menu and the phone page all list them from here).
 */
enum Highlight {
    /** The message pinned at the top of chat. */
    PINNED("pinned", "pinnedColor", Ui.TEXT, "Pinned messages", "Pinned", "📌"),
    /** A message that @mentions the streamer. */
    MENTION("mentions", "mentionColor", Ui.ACCENT, "Streamer mentions", "Mentions", "📣"),
    /** A Twitch message a moderator removed, while those are highlighted. */
    REMOVED("removed", "removedColor", LiveChat.REMOVED_BOX, "Removed messages", "Removed", "🛡"),
    /** A message with one of the words the viewer highlights ({@link NameList#WORDS}). */
    WORD("words", "wordColor", 0xFFFFD54A, NameList.WORDS.title, "Words", NameList.WORDS.symbol);

    /** Its own menu's id: Highlights lists the highlights, and each opens a menu with its switch and its colour (owner, 2026-12-28). */
    final String id;
    /** Where its colour is saved, also its setting's id ({@link SettingsActivity#TEXT}). */
    final String key;
    /** Its colour until another is picked: the one it always had. */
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

    /**
     * Whether it can do anything with the services shown ({@code shown}): pinned messages where a chat says what is
     * pinned, removed messages on Twitch, words where a service has chat; mentions are in every chat.
     */
    boolean offered(java.util.function.Predicate<Service> shown) {
        switch (this) {
            case PINNED: return SettingGates.offered(Store.PINNED_MESSAGES, shown);
            case REMOVED: return SettingGates.offered("removedMessages", shown);
            case WORD:
                for (Service s : Service.values()) if (s.liveChat() && shown.test(s)) return true;
                return false;
            default: return true;
        }
    }

    /**
     * How it is set now, in the TV's language, for its row: what its switch says, then the colour picked for its box
     * ("Shown · White"), also while it is off or hidden ("Hidden · White"; owner, 2026-12-28): the colour can be picked
     * either way. {@code services}: whose lists of words count.
     */
    String state(Store store, java.util.Collection<Service> services) {
        String set;
        switch (this) {
            case PINNED: set = I18n.t(store.pinnedMessages() ? "Shown" : "Hidden"); break;
            case MENTION: set = I18n.t(store.streamerMentions() ? "On" : "Off"); break;
            case REMOVED: set = I18n.t(Options.removedName(store.removedMessages())); break;
            default:
                int n = NameList.WORDS.count(store, services);
                set = n == 0 ? I18n.t(NameList.WORDS.none) : I18n.f(NameList.WORDS.count, n);
        }
        return Ui.dots(set, I18n.t(colorName(store.highlightColor(this))));
    }

    /** Whether its box is drawn at all, as the settings are. (Its colour can be picked either way.) */
    boolean on(Store store) {
        switch (this) {
            case PINNED: return store.pinnedMessages();
            case MENTION: return store.streamerMentions();
            case REMOVED: return store.highlightRemoved();
            default: return true; // the words on the list are its switch
        }
    }

    /** The colours a box can have. */
    static final int[] COLORS = {Ui.ACCENT, LiveChat.REMOVED_BOX, Ui.TEXT, 0xFFFFD54A, 0xFFFF9E64, 0xFF5EA8E3, 0xFFC792EA, 0xFFFF8AC4, 0xFF4DD0E1};
    private static final String[] NAMES = {"Green", "Red", "White", "Yellow", "Orange", "Blue", "Purple", "Pink", "Turquoise"};

    static String colorName(int color) {
        for (int i = 0; i < COLORS.length; i++) if (COLORS[i] == color) return NAMES[i];
        return NAMES[0];
    }

    /** {@code saved} if it's one of {@link #COLORS}; anything else (a colour a newer version saved, say) is this highlight's own. */
    int valid(int saved) {
        return offered(saved) ? saved : byDefault;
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

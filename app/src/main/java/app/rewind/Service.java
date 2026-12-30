package app.rewind;

/** The streaming sites Sidestream mixes together. */
enum Service {
    // Alphabetical: every list, chip row and filter shows the services in this order.
    BITCHUTE("BitChute", 0xFFEF4137, 0xFFFFFFFF),
    KICK("Kick", 0xFF53FC18, Ui.INK),
    ODYSEE("Odysee", 0xFFEF1970, 0xFFFFFFFF),
    RUMBLE("Rumble", 0xFF85C742, Ui.INK),
    TWITCH("Twitch", 0xFF9146FF, 0xFFFFFFFF),
    VAUGHN("Vaughn", 0xFF1E9BE0, 0xFFFFFFFF),
    YOUTUBE("YouTube", 0xFFFF0033, 0xFFFFFFFF);

    final String label;
    final int color;
    final int textColor;

    Service(String label, int color, int textColor) {
        this.label = label;
        this.color = color;
        this.textColor = textColor;
    }

    /** Whether channels here have past streams or videos to list. */
    boolean pastStreams() {
        return this != VAUGHN;
    }

    /** Whether live streams here have a chat (BitChute's have none): no chat options without one. */
    boolean liveChat() {
        return this != BITCHUTE;
    }

    /** Whether a live chat here says which message is pinned, in what Sidestream reads of it (Twitch tells only moderators). */
    boolean pins() {
        return this == KICK || this == ODYSEE || this == RUMBLE || this == YOUTUBE;
    }

    /** Whether Search's language choice means anything here: only these say what language a stream is in. */
    boolean languages() {
        return this == KICK || this == ODYSEE || this == TWITCH;
    }

    /**
     * Whether a category here can be followed: streams are sorted into categories of the service's own (a game, a
     * section) that are found by name, searched or among the ones it lists, and everyone live in one can be listed.
     * The others only search titles for the words, or (Odysee) go by tags that can't be looked up.
     */
    boolean hasCategories() {
        return this == KICK || this == RUMBLE || this == TWITCH;
    }

    /** Whether the picture's quality can be chosen here: Vaughn's own player has only one. */
    boolean qualities() {
        return this != VAUGHN;
    }

    /** Whether a live stream here can be watched from its start (or rewound) while it's on. */
    boolean liveRecordings() {
        return this == KICK || this == RUMBLE || this == TWITCH || this == YOUTUBE;
    }

    /** Whether a live stream rewound here plays on to live, so it can be caught up with (Kick's recording stops where it was opened). */
    boolean catchesUp() {
        return liveRecordings() && this != KICK;
    }

    /** Short glyph shown inside the compact colored service icon badge. */
    String iconGlyph() {
        switch (this) {
            case YOUTUBE: return "▶";
            case KICK: return "K";
            case TWITCH: return "T";
            case RUMBLE: return "R";
            case ODYSEE: return "O";
            case VAUGHN: return "V";
            default: return "B";
        }
    }

    static Service of(String name) {
        Service s = tryOf(name);
        return s != null ? s : KICK;
    }

    static Service tryOf(String name) {
        try {
            return valueOf(name);
        } catch (Exception e) {
            return null;
        }
    }
}

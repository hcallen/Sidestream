package app.rewind;

import android.graphics.Color;

/**
 * The choices a setting offers and how each one is named, declared once: the TV's settings, the phone page's settings
 * and the player's menus all read them from here, so they always offer and say the same thing.
 */
final class Options {
    private Options() {
    }

    /** Seconds ◀ ▶ move through a past stream. */
    static final int[] SEEK_STEPS = {10, 15, 30};

    static String seekName(int sec) {
        return sec + " s";
    }

    /** Highest picture quality, by height; 0 is the best the stream has. */
    static final int[] QUALITIES = {0, 1080, 720, 480, 360};

    /** Where {@code height} is in {@link #QUALITIES}; -1 when it isn't offered (any more: 540p once was). */
    static int qualityIndex(int height) {
        for (int i = 0; i < QUALITIES.length; i++) if (QUALITIES[i] == height) return i;
        return -1;
    }

    /** The player's quality menus offer Auto first, then {@link #QUALITIES}: where a choice ({@code -1}: Auto) is in that list. */
    static int autoIndex(int quality) {
        return quality < 0 ? 0 : qualityIndex(quality) + 1;
    }

    /** …and the choice at a place in it (-1: Auto). */
    static int withAuto(int index) {
        return index <= 0 ? -1 : QUALITIES[index - 1];
    }

    static String qualityName(int height) {
        return height <= 0 ? "Best available" : height + "p";
    }

    /** Hours of watching before the break reminder; 0 is off. */
    static final int[] REMINDER_HOURS = {0, 1, 2, 3, 4};

    static String reminderName(int h) {
        return h == 0 ? "Off" : h == 1 ? I18n.t("After 1 hour") : I18n.f("After %d hours", h);
    }

    /** Chat text sizes, sp. */
    static final int[] CHAT_SIZES = {11, 13, 16, 19};

    static String chatSizeName(int sp) {
        return sp <= 11 ? "Small" : sp <= 13 ? "Medium" : sp <= 16 ? "Large" : "Extra large";
    }

    /** What's behind chat that sits over the video. */
    static final int[] CHAT_BACKGROUNDS = {Color.BLACK, Color.TRANSPARENT};

    static String chatBackgroundName(int color) {
        return color == Color.BLACK ? "Black" : "Transparent";
    }

    /** What becomes of a Twitch chat message a moderator removes: it goes, stays dimmed and labelled, or stays bright in a red box. */
    static final int REMOVED_HIDDEN = 0, REMOVED_SHOWN = 1, REMOVED_HIGHLIGHTED = 2;
    static final int[] REMOVED = {REMOVED_HIDDEN, REMOVED_SHOWN, REMOVED_HIGHLIGHTED};

    static String removedName(int choice) {
        return choice == REMOVED_HIDDEN ? "Hidden" : choice == REMOVED_SHOWN ? "Shown" : "Highlighted";
    }

    /** Speeds a live stream you're behind on catches up at. */
    static final float[] CATCH_UP_SPEEDS = {1.25f, 1.5f, 1.75f, 2f};
}

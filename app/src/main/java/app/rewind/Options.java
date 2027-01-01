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

    /** What a quality menu lists, Auto first: just "Auto" there, as only the row that opens it says what Auto comes to (owner, 2027-01-01). */
    static String[] qualityNames() {
        String[] names = new String[QUALITIES.length + 1];
        names[0] = "Auto";
        for (int k = 0; k < QUALITIES.length; k++) names[k + 1] = qualityName(QUALITIES[k]);
        return names;
    }

    static String qualityName(int height) {
        return height <= 0 ? "Best available" : height + "p";
    }

    /** "Auto · 1080p", in the TV's language: what Auto comes to now. */
    static String autoName(int height) {
        return Ui.join("Auto", qualityName(height));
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

    /** Speeds a live stream you're behind on catches up at. */
    static final float[] CATCH_UP_SPEEDS = {1.25f, 1.5f, 1.75f, 2f};
}

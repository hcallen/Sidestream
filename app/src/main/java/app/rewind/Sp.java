package app.rewind;

/**
 * The app's text sizes (owner, 2026-12-29: a handful in place of eighteen). Every text has one of these, but for the
 * chat, whose size the viewer picks, the numbers in a corner of the video ({@link InfoPanel}: as small as they can be
 * read, so they cover little of it), and what is a picture rather than a text: a code to copy off the TV, the letter
 * in a missing picture's place, a service's sign.
 */
final class Sp {
    /** A label on a picture, a tile's last lines. */
    static final int LABEL = 11;
    /** What is said about something: the line under a name, what the keys do. */
    static final int SMALL = 13;
    /** Sentences, values, buttons. */
    static final int TEXT = 15;
    /** A row's or a menu entry's name. */
    static final int NAME = 17;
    /** What heads a part of a screen or a menu. */
    static final int HEAD = 22;
    /** A screen's title. */
    static final int TITLE = 26;

    private Sp() {
    }
}

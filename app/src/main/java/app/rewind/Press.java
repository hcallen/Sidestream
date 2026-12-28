package app.rewind;

import android.view.KeyEvent;

/**
 * A key acted on when it's let go, and only for a press that began here: not the press that opened this screen or
 * menu, whose release arrives after it opened.
 */
final class Press {
    /**
     * How long OK is kept down before it's a hold: 400 ms, the time of Android's own long press (and of a held key's
     * first repeat). It was 600 for one release (2026.12.7); the owner had it put back (2026-12-22). One length for
     * every hold: tiles, list rows, menu rows and the player.
     */
    static final int HOLD_MS = 400;

    private boolean armed;
    /** When the press began: the time of its first down as it came here. A TV's own remote (over HDMI) stamps every repeat as its own start, so the event's down time can't be used. */
    private long downAt;

    /** Whether OK, down for {@code heldMs} and repeating, is a hold. */
    static boolean longEnough(boolean down, int repeat, long heldMs) {
        return down && repeat > 0 && heldMs >= HOLD_MS;
    }

    /** True on the release of a press whose first down came here; a cancelled press doesn't count. */
    boolean released(KeyEvent e) {
        return released(e.getAction() == KeyEvent.ACTION_DOWN, e.getRepeatCount(), e.isCanceled(), e.getEventTime());
    }

    boolean released(boolean down, int repeat, boolean canceled) {
        return released(down, repeat, canceled, 0);
    }

    /** {@code at}: the event's time, which a later {@link #held} measures from. */
    boolean released(boolean down, int repeat, boolean canceled, long at) {
        if (down) {
            if (repeat == 0) {
                armed = true;
                downAt = at;
            }
            return false;
        }
        boolean fire = armed && !canceled;
        armed = false;
        return fire;
    }

    /** True once while a press that began here has been held down long enough ({@link #HOLD_MS}); its release then does nothing. */
    boolean held(KeyEvent e) {
        return held(e.getAction() == KeyEvent.ACTION_DOWN, e.getRepeatCount(), e.getEventTime());
    }

    /** How long the press that began here has lasted at {@code at} (an event's time): from its first down, like {@link #held}. */
    long heldFor(long at) {
        return at - downAt;
    }

    /** {@code at}: the event's time. */
    boolean held(boolean down, int repeat, long at) {
        if (!armed || !longEnough(down, repeat, heldFor(at))) return false;
        armed = false;
        return true;
    }

    /**
     * The keys of a tile or list row that has a hold menu: an OK press opens it (on release), holding OK opens its
     * options, and so does Menu. Decided here rather than by Android's long click, which comes at about 400 ms. A
     * press belongs to the tile it began on: let go on another (the row was drawn again meanwhile), it does nothing.
     */
    static final class OnTile {
        private final Press ok = new Press();
        private java.lang.ref.WeakReference<android.view.View> began;
        private int beganRow;

        static final int NONE = 0, CLICK = 1, HOLD = 2;

        /** The keys Android presses a view with. */
        static boolean isOk(int k) {
            return k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER || k == KeyEvent.KEYCODE_SPACE;
        }

        /** What this OK (or {@code menu}) event at {@code at} does on the tile in front: {@code same}, the tile the press began on. */
        int act(boolean menu, boolean down, int repeat, long at, boolean canceled, boolean same) {
            if (menu) return down ? NONE : HOLD;
            if (!same) ok.reset();
            if (ok.held(down, repeat, at)) return HOLD;
            return ok.released(down, repeat, canceled, at) ? CLICK : NONE;
        }

        /** True when the key was OK or Menu on such a tile or row (handled here). */
        boolean key(android.app.Activity a, KeyEvent e) {
            int k = e.getKeyCode();
            boolean menu = k == KeyEvent.KEYCODE_MENU;
            if (!menu && !isOk(k)) return false;
            android.view.View f = a.getCurrentFocus();
            // A list's rows are pressed through the list: its highlighted row is the tile.
            android.widget.AdapterView<?> list = f instanceof android.widget.AdapterView ? (android.widget.AdapterView<?>) f : null;
            int row = list == null ? -1 : list.getSelectedItemPosition();
            // A box you type in is long-clickable by itself (to select its text): OK there stays the keyboard's.
            if (f == null || !f.isLongClickable() || !f.isEnabled() || f.onCheckIsTextEditor()
                    || (list != null && (row < 0 || list.getOnItemLongClickListener() == null))) {
                ok.reset();
                return false;
            }
            boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
            if (!menu && down && e.getRepeatCount() == 0) {
                began = new java.lang.ref.WeakReference<>(f);
                beganRow = row;
            }
            int act = act(menu, down, e.getRepeatCount(), e.getEventTime(), e.isCanceled(), began != null && began.get() == f && beganRow == row);
            if (act == NONE) return true;
            // In the trail and Android's log: what opened a tile's Hold OK options, when they came unasked (owner, 2026-12-22).
            if (act == HOLD) Crashes.log(menu ? "Hold OK options: Menu key" : "Hold OK options: OK held " + ok.heldFor(e.getEventTime()) + " ms, repeat " + e.getRepeatCount());
            if (list == null) {
                if (act == HOLD) f.performLongClick();
                else f.performClick();
            } else if (act == HOLD) list.getOnItemLongClickListener().onItemLongClick(list, list.getSelectedView(), row, list.getItemIdAtPosition(row));
            else list.performItemClick(list.getSelectedView(), row, list.getItemIdAtPosition(row));
            return true;
        }
    }

    /**
     * A key that goes on doing what it does and does one thing more when it's held: every event passes on until the
     * press has lasted long enough ({@link #HOLD_MS}); if the hold then did something, the rest of that press (its
     * repeats and its release) is taken here. Only for a press whose first down came here.
     *
     * Where what the key does would get in the hold's way (▲ picking another stream, whose chat then replaces the one
     * on show), the press can wait instead: nothing passes on, and let go before it became a hold it counts as
     * {@link #PRESSED}, for its owner to do then what the key does.
     *
     * The hold is only for a press that began with something for it to do: a ▲ held to go up through the streams
     * mustn't close a pinned message it only then brought into view (review, 2026-12-28).
     */
    static final class Hold {
        /** The event goes on to whoever has the key; it is taken here and does nothing more; the key was pressed and let go (a press that waited). */
        static final int PASS = 0, TAKEN = 1, PRESSED = 2;
        private final Press key = new Press();
        private boolean taken, waits, may;

        /**
         * What becomes of this event of the key. Asked at the press's first down: {@code can}, whether a hold has
         * anything to do, and {@code wait}, whether the press then waits for its release. {@code act} runs once, as
         * such a press becomes a hold, and says whether it did anything.
         */
        int key(boolean down, int repeat, long at, boolean canceled, boolean can, boolean wait, java.util.function.BooleanSupplier act) {
            if (down && repeat == 0) {
                taken = false;
                may = can;
                waits = can && wait;
            }
            if (taken) {
                if (!down) taken = false;
                return TAKEN;
            }
            if (key.held(down, repeat, at) && may && act.getAsBoolean()) {
                taken = true;
                waits = false;
                return TAKEN;
            }
            key.released(down, repeat, canceled, at); // begun at its first down, over as it's let go
            if (!waits) return PASS;
            if (down) return TAKEN;
            waits = false;
            return canceled ? TAKEN : PRESSED;
        }

        /** The key went to something else (a menu that opened): what is left of the press isn't one begun here. */
        void reset() {
            taken = waits = may = false; // with nothing a hold may do, what the key itself remembers no longer counts
        }
    }

    void reset() {
        armed = false;
    }
}

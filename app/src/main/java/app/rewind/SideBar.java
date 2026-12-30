package app.rewind;

import android.app.Activity;
import android.content.Intent;
import android.view.KeyEvent;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The shared left menu: a slim rail of icons that opens out with labels when it has focus. It lies
 * over the content, so opening and closing it never re-lays out the rows.
 */
final class SideBar {
    static final int RAIL_DP = 76;
    static final int OPEN_DP = 270;

    private final Activity a;
    final ScrollView view;
    private final LinearLayout col;
    private final List<TextView> labels = new ArrayList<>();
    private boolean open;
    private View current; // the entry focus returns to
    private View own; // this screen's own entry, reset to when the menu closes

    private View content, lastContent;
    private boolean secondary;
    private final ReturnKey returnKey = new ReturnKey();
    private ScrollView reading;

    static SideBar home(Activity a, Runnable toTop, Runnable refresh) {
        SideBar side = new SideBar(a);
        side.entries(toTop, refresh);
        return side;
    }

    static SideBar secondary(Activity a, Runnable refresh) {
        SideBar side = new SideBar(a);
        side.secondary = true;
        side.entries(() -> a.startActivity(new Intent(a, MainActivity.class)), () -> {
            side.returnToContent();
            refresh.run();
        });
        return side;
    }

    private void entries(Runnable home, Runnable refresh) {
        View homeRow = item(Icons.HOME, "Home", home);
        if (!secondary) {
            current = own = homeRow;
            homeRow.setSelected(true);
        }
        destination(Icons.SEARCH, "Search & browse", SearchActivity.class);
        destination(Icons.STAR, "Following", FollowingActivity.class);
        destination(Icons.PEOPLE, "Groups", GroupsActivity.class);
        destination(Icons.GUIDE, "Schedule", GuideActivity.class);
        destination(Icons.STATS, "Stats", StatsActivity.class);
        destination(Icons.PHONE, "Phone & computer", PhoneActivity.class);
        destination(Icons.SETTINGS, "Settings", SettingsActivity.class);
        item(Icons.REFRESH, "Refresh", refresh);
    }

    private void destination(String icon, String label, Class<? extends Activity> screen) {
        boolean here = a.getClass() == screen; // not isInstance: Following is laid out by Settings' own screen
        View row = item(icon, label, () -> {
            if (here) {
                if (a instanceof PhoneActivity) ((PhoneActivity) a).everything();
                returnToContent();
                return;
            }
            // One already open underneath (Following, then a channel, then Following again) comes forward: never two of a screen.
            a.startActivity(new Intent(a, screen).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            if (secondary) a.finish();
            else leftFromMenu();
        });
        if (here) {
            current = own = row;
            row.setSelected(true);
        }
    }

    private SideBar(Activity a) {
        this.a = a;
        col = column(a);
        view = panel(a, col, Ui.paneBg(a, Ui.PANEL, false, true));

        ImageView logo = new ImageView(a);
        logo.setImageResource(R.mipmap.ic_launcher);
        LinearLayout brand = header(a, logo, "Sidestream");
        labels.add((TextView) brand.getChildAt(1));
        col.addView(brand);

        setOpen(false);
    }

    /** Adds an entry with an icon. The first one added is where focus lands at first. */
    View item(String icon, String label, Runnable run) {
        LinearLayout row = entry(icon, label, run);
        col.addView(row, col.getChildCount());
        if (current == null) current = row;
        return row;
    }

    private LinearLayout entry(String icon, String label, Runnable run) {
        LinearLayout row = entry(a, icon, label, Ui.CARD, Ui.MUTED);
        TextView text = (TextView) row.getChildAt(row.getChildCount() - 1);
        text.setVisibility(open ? View.VISIBLE : View.GONE);
        labels.add(text);
        row.setOnClickListener(v -> {
            current = v;
            run.run();
        });
        row.setOnFocusChangeListener((v, has) -> {
            if (has) current = v;
            // The first entry: back to the very top, so the logo and name show again.
            if (has && col.indexOfChild(v) == 1) revealHeading(view);
        });
        return row;
    }

    // ---------------- shared with Settings' section list, so both menus look and behave alike ----------------
    static void revealHeading(ScrollView panel) {
        panel.post(() -> {
            if (panel.getScrollY() != 0) panel.scrollTo(0, 0);
        });
    }


    /**
     * An entry's height (its 24 dp icon with 10 dp above and under it), the room under it, and the two together:
     * menus that stand side by side (Home's rail and Settings' sections) keep their entries on the same rows by it.
     */
    static final int ENTRY_DP = 44, ENTRY_GAP_DP = 4, PITCH_DP = ENTRY_DP + ENTRY_GAP_DP;

    /**
     * Keeps a menu scrolled by whole rows, so its icons stay level with those of the menu beside it: call when
     * {@code entry} takes the highlight (the panel scrolls to it by itself, to wherever it just shows).
     */
    static void snapToRows(ScrollView panel, View entry) {
        panel.post(() -> {
            int pitch = Ui.dp(panel.getContext(), PITCH_DP), y = panel.getScrollY();
            if (y % pitch == 0 || panel.getChildCount() == 0) return;
            int top = 0;
            for (View v = entry; v != null && v.getParent() != panel; v = v.getParent() instanceof View ? (View) v.getParent() : null) top += v.getTop();
            panel.scrollTo(0, rowScroll(y, top, pitch, Math.max(0, panel.getChildAt(0).getHeight() - panel.getHeight())));
        });
    }

    /**
     * Where a menu scrolled to {@code y} goes to stand on a whole row: on to the next one, or back to the one before
     * when that would cut off the entry whose top is at {@code top}; never past {@code most}, the end of the list.
     */
    static int rowScroll(int y, int top, int pitch, int most) {
        int on = (y / pitch + 1) * pitch;
        return Math.min(top < on ? y / pitch * pitch : on, most);
    }

    /** The column a menu's entries go in, padded like Home's menu. */
    static LinearLayout column(Activity a) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(a, COLUMN_PAD_DP), Ui.dp(a, 18), Ui.dp(a, COLUMN_PAD_DP), Ui.dp(a, 24));
        return col;
    }

    /**
     * Whether a menu's entries may be next for a key pressed with the highlight on the page ({@code onPage}). Not for ▲▼:
     * Android takes the nearest below, and an entry beside the page can be nearer than the page's own next row (under
     * the last box of Add channels, past the More ways heading: owner, 2026-12-29). ◀ is the way into a menu.
     */
    static boolean offered(boolean onPage, int direction) {
        return !onPage || direction != View.FOCUS_UP && direction != View.FOCUS_DOWN;
    }

    /** What a menu scrolls in when it's taller than the screen, lying on {@code on} (null: on what is under it already). */
    static ScrollView panel(Activity a, View content, android.graphics.drawable.Drawable on) {
        ScrollView v = new ScrollView(a) {
            @Override
            public void addFocusables(java.util.ArrayList<View> views, int direction, int mode) {
                View at = getRootView().findFocus();
                if (offered(at != null && !hasFocus(), direction)) super.addFocusables(views, direction, mode);
            }
        };
        v.setVerticalScrollBarEnabled(false);
        v.setFillViewport(true);
        v.setBackground(on);
        v.addView(content);
        return v;
    }

    /** A menu's heading: a picture and a name (Home: the logo and "Sidestream"). */
    static LinearLayout header(Activity a, ImageView icon, String name) {
        LinearLayout h = new LinearLayout(a);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(Ui.dp(a, 7), 0, 0, Ui.dp(a, 18));
        h.addView(icon, new LinearLayout.LayoutParams(Ui.dp(a, 38), Ui.dp(a, 38)));
        TextView t = Ui.text(a, name, 22, Ui.TEXT, true);
        t.setPadding(Ui.dp(a, 12), 0, 0, 0);
        h.addView(t);
        return h;
    }

    /**
     * One menu entry: an icon (or none) and a label. Solid accent while focused, a {@code selectedFill} card with an
     * accent label while selected (Settings' open section); the colours follow by themselves, so moving costs no redraw work.
     */
    static LinearLayout entry(Activity a, String icon, String label, int selectedFill) {
        return entry(a, icon, label, selectedFill, Ui.TEXT);
    }

    /**
     * The same with its icon in {@code iconColor} otherwise: grey in the main menu (owner, 2026-12-29), so that it stays
     * in the background and can be told from Settings' white sections beside it.
     */
    private static LinearLayout entry(Activity a, String icon, String label, int selectedFill, int iconColor) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(a, ENTRY_PAD_DP), 0, Ui.dp(a, ENTRY_PAD_DP), 0);
        row.setFocusable(true);
        row.setClickable(true);
        row.setBackground(Ui.menuBg(a, selectedFill));
        ColorStateList colors = Ui.menuColors();
        if (icon != null) {
            ImageView iv = new ImageView(a);
            iv.setImageDrawable(Icons.drawable(a, icon, 24));
            iv.setImageTintList(Ui.menuColors(iconColor));
            iv.setDuplicateParentStateEnabled(true);
            row.addView(iv, new LinearLayout.LayoutParams(Ui.dp(a, ICON_DP), Ui.dp(a, ICON_DP)));
        }
        TextView t = Ui.text(a, label, LABEL_SP, Ui.TEXT, true);
        t.setMaxLines(2); // long translations ("Sauvegarde et synchronisation") wrap rather than being cut…
        // …in smaller letters, so the two lines fit the row: every row is as tall as the next, whatever the language.
        t.setTextSize(labelSp(t.getPaint().measureText(t.getText().toString()), Ui.dp(a, LABEL_DP)));
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(Ui.dp(a, LABEL_GAP_DP), 0, 0, 0);
        t.setTextColor(colors);
        t.setDuplicateParentStateEnabled(true);
        row.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, ENTRY_DP));
        lp.bottomMargin = Ui.dp(a, ENTRY_GAP_DP);
        row.setLayoutParams(lp);
        return row;
    }

    /** The room a label has on one line of an open menu, and its letters: smaller when it takes two lines. */
    static final int COLUMN_PAD_DP = 12, ENTRY_PAD_DP = 14, ICON_DP = 24, LABEL_GAP_DP = 16, LABEL_SP = 17, LONG_LABEL_SP = 14,
            LABEL_DP = OPEN_DP - 2 * (COLUMN_PAD_DP + ENTRY_PAD_DP) - ICON_DP - LABEL_GAP_DP;

    static int labelSp(float oneLine, float room) {
        return oneLine > room ? LONG_LABEL_SP : LABEL_SP;
    }

    boolean contains(View v) {
        return Ui.isInside(v, view);
    }

    boolean isOpen() {
        return open;
    }

    /** Runs before the menu opens (Search puts its keyboard away). */
    Runnable onOpen;
    /** Home's and Settings' own way out of the menu, back to their page (the other screens' pages are {@link #wrap}ped here, so it knows them). */
    Runnable toContent;

    static int nextEntry(int i, int count, boolean down) {
        return Math.max(0, Math.min(count - 1, i + (down ? 1 : -1)));
    }

    void move(boolean down) {
        ArrayList<View> all = new ArrayList<>();
        view.addFocusables(all, View.FOCUS_FORWARD);
        all.removeIf(v -> !v.isShown());
        int i = all.indexOf(a.getCurrentFocus());
        int to = nextEntry(i, all.size(), down);
        if (!all.isEmpty() && to != i) all.get(to).requestFocus();
    }

    /** Opens the menu and moves focus into it. */
    void focus() {
        if (onOpen != null) onOpen.run();
        if (!open) setOpen(true);
        View target = current != null && current.isShown() ? current : col.getChildAt(1);
        if (target != null) target.requestFocus();
    }

    /** Called when focus moves: open while it's inside, a slim rail otherwise. */
    void focusChanged(View now) {
        boolean on = now != null && contains(now);
        if (!on) current = own != null ? own : col.getChildAt(1);
        if (on != open) setOpen(on); // every D-pad step on the page comes through here: nothing to lay out again
    }

    private void setOpen(boolean on) {
        open = on;
        open(a, view, labels, on);
        view.setElevation(on ? Ui.dp(a, 12) : 0);
        if (makesRoom && content != null) {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) content.getLayoutParams();
            int left = Ui.dp(a, contentLeftDp(on, true));
            if (lp.leftMargin != left) {
                lp.leftMargin = left;
                content.setLayoutParams(lp);
            }
        }
    }

    /**
     * A screen with a menu of its own at its left edge (Settings' and Following's sections) moves over while this menu
     * is open: lying over it, this one cut that menu's names in half (owner, 2026-12-25). Its own menu hides meanwhile.
     * The other screens stay where they are, under the open menu: nothing of theirs is laid out again for it.
     */
    boolean makesRoom;

    /** Where a screen's left edge is: past the slim rail, or past the whole open menu on a screen that makes room for it. */
    static int contentLeftDp(boolean open, boolean makesRoom) {
        return open && makesRoom ? OPEN_DP : RAIL_DP;
    }

    /** A menu's panel opened out with its {@code labels}, or a slim rail of its icons: Home's menu and Settings' section list alike. */
    static void open(Activity a, View panel, List<? extends View> labels, boolean on) {
        for (View t : labels) t.setVisibility(on ? View.VISIBLE : View.GONE);
        ViewGroup.LayoutParams lp = panel.getLayoutParams();
        int width = Ui.dp(a, on ? OPEN_DP : RAIL_DP);
        if (lp != null && lp.width != width) {
            lp.width = width;
            panel.setLayoutParams(lp);
        }
    }

    /** Back on this screen's page goes to the menu ({@link ReturnKey#back}). */
    private boolean backToMenu;

    /**
     * A read-only page keeps focus on its scroll area, including when the heading has scrolled away. {@code backToMenu}:
     * Back goes to the menu it was chosen from first; false for one opened from another screen, where Back returns there.
     */
    void readingPage(View page, boolean backToMenu) {
        this.backToMenu = backToMenu;
        reading = new ScrollView(a);
        reading.setFocusable(true);
        reading.setFillViewport(true);
        reading.setVerticalScrollBarEnabled(false);
        reading.addView(page);
        a.setContentView(wrap(reading));
        reading.requestFocus();
    }

    /**
     * Home stays underneath the screen chosen from its menu: close the menu there, with Home's own entry first again,
     * so coming back (Back, or Home in that screen's menu) shows Home where it was, not its menu.
     */
    private void leftFromMenu() {
        current = col.getChildAt(1);
        returnToContent();
    }

    private void returnToContent() {
        if (toContent != null) {
            toContent.run();
            return;
        }
        if (lastContent != null && lastContent.isShown() && lastContent.requestFocus()) return;
        content.requestFocus();
    }

    /** Preserve cursor movement and selections inside Search before stepping into the menu. */
    static boolean leftEnters(int selectionStart, int selectionEnd, boolean atEdge) {
        return atEdge && selectionStart <= 0 && selectionEnd <= 0;
    }

    /** The same for whatever has the highlight: a text box by its cursor, anything else by where it is alone. */
    static boolean leftEnters(View f, boolean atEdge) {
        EditText box = f instanceof EditText ? (EditText) f : null;
        return leftEnters(box == null ? 0 : box.getSelectionStart(), box == null ? 0 : box.getSelectionEnd(), atEdge);
    }

    /** Inside a GridView, only the leftmost column steps out into the left menu. */
    static boolean leftEntersGrid(int position, int columns) {
        return position < 0 || position % Math.max(1, columns) == 0;
    }

    /** Back/Right moves focus once. Keep its repeats and release out of the content it just focused. */
    static final class ReturnKey {
        private int held;

        /**
         * Back on a page there is only to read: into the menu it was chosen from ({@code enter}), as Back in Settings goes
         * to its section list (owner, 2026-12-29); in the menu it's the screen's own and leaves it. The rest of the press
         * that opened the menu is eaten by {@link #handle}. Null: not for this.
         */
        Boolean back(int key, boolean down, boolean first, boolean inMenu, Runnable enter) {
            if (key != KeyEvent.KEYCODE_BACK || held == key) return null;
            if (inMenu) return false;
            if (!down) return null;
            if (first) {
                held = key;
                enter.run();
            }
            return true;
        }

        boolean handle(int key, boolean down, boolean inMenu, Runnable leave) {
            if (key != KeyEvent.KEYCODE_DPAD_RIGHT && key != KeyEvent.KEYCODE_BACK) return false;
            if (held == key) {
                if (!down) held = 0;
                return true;
            }
            if (!inMenu || !down) return false;
            held = key;
            leave.run();
            return true;
        }
    }

    private final Runnable leave = this::returnToContent;

    boolean secondaryKey(KeyEvent e) {
        return secondaryKey(e, true);
    }

    /** Settings handles Left itself so it can step through the section list first. */
    boolean secondaryKey(KeyEvent e, boolean automaticEntry) {
        int key = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        View f = a.getCurrentFocus();
        Boolean back = backToMenu ? returnKey.back(key, down, e.getRepeatCount() == 0, open, this::focus) : null;
        if (back != null) return back;
        if (returnKey.handle(key, down, open, leave)) return true;
        if (open) {
            if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (down) move(key == KeyEvent.KEYCODE_DPAD_DOWN);
                return true;
            }
            return key == KeyEvent.KEYCODE_DPAD_LEFT;
        }
        if (reading != null && (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN)) {
            if (down) reading.smoothScrollBy(0, (key == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1) * Ui.dp(a, 220));
            return true;
        }
        if (automaticEntry && down && key == KeyEvent.KEYCODE_DPAD_LEFT && f != null) {
            if (f instanceof android.widget.GridView) {
                android.widget.GridView gv = (android.widget.GridView) f;
                if (leftEntersGrid(gv.getSelectedItemPosition(), gv.getNumColumns())) {
                    if (e.getRepeatCount() == 0) focus();
                    return true;
                }
                return false;
            }
            View next = f.focusSearch(View.FOCUS_LEFT);
            if (leftEnters(f, next == null || contains(next))) {
                if (e.getRepeatCount() == 0) focus();
                return true;
            }
        }
        return false;
    }

    /** Lays the menu over `content` at the left edge; content starts cleanly past the slim rail so cards never tuck underneath it. */
    FrameLayout wrap(View content) {
        FrameLayout root = new FrameLayout(a);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        clp.leftMargin = Ui.dp(a, contentLeftDp(false, makesRoom));
        if (content.getBackground() == null && !makesRoom) content.setBackground(Ui.paneBg(a, 0, true, false)); // beside a second panel, that one has it
        root.addView(content, clp);
        if (secondary) {
            this.content = content;
            root.getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {
                focusChanged(now);
                if (now != null && Ui.isInside(now, content)) lastContent = now;
            });
        }
        root.addView(view, new FrameLayout.LayoutParams(Ui.dp(a, RAIL_DP), ViewGroup.LayoutParams.MATCH_PARENT));
        return root;
    }
}

package app.rewind;

import android.app.Activity;
import android.content.Intent;
import android.view.KeyEvent;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The shared left menu: a slim rail of icons that opens out with labels (and a "Jump to"
 * list of the home rows) when it has focus. It lies over the content, so opening and closing it
 * never re-lays out the rows.
 */
final class SideBar {
    static final int RAIL_DP = 76;
    static final int OPEN_DP = 270;

    private final Activity a;
    final ScrollView view;
    private final LinearLayout col;
    private final List<TextView> labels = new ArrayList<>();
    private final LinearLayout jump;
    private final TextView jumpTitle;
    private boolean open;
    private View current; // the entry focus returns to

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
            current = homeRow;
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
                returnToContent();
                return;
            }
            // One already open underneath (Following, then a channel, then Following again) comes forward: never two of a screen.
            a.startActivity(new Intent(a, screen).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            if (secondary) a.finish();
            else leftFromMenu();
        });
        if (here) {
            current = row;
            row.setSelected(true);
        }
    }

    private SideBar(Activity a) {
        this.a = a;
        col = column(a);
        view = panel(a, col, Ui.PANEL);

        ImageView logo = new ImageView(a);
        logo.setImageResource(R.mipmap.ic_launcher);
        LinearLayout brand = header(a, logo, "Sidestream");
        labels.add((TextView) brand.getChildAt(1));
        col.addView(brand);

        jumpTitle = Ui.caps(a, "JUMP TO");
        jumpTitle.setPadding(Ui.dp(a, 14), Ui.dp(a, 18), 0, Ui.dp(a, 4));
        jump = new LinearLayout(a);
        jump.setOrientation(LinearLayout.VERTICAL);
        setOpen(false);
    }

    /** Adds an entry with an icon. The first one added is where focus lands at first. */
    View item(String icon, String label, Runnable run) {
        LinearLayout row = entry(icon, label, run);
        col.addView(row, col.getChildCount());
        if (current == null) current = row;
        return row;
    }

    private final java.util.Map<View, String> jumpNames = new java.util.WeakHashMap<>();

    /** Fills the "Jump to" list (labels only; shown while the menu is open). */
    void jumpTo(List<String> names, List<Runnable> actions) {
        // Keep the highlight on the same entry when the list is rebuilt.
        // Compared by the English name kept on the row (the label shown may be translated).
        String was = current != null && current.getParent() == jump ? jumpNames.get(current) : null;
        for (int i = 0; i < jump.getChildCount(); i++) labels.remove(((LinearLayout) jump.getChildAt(i)).getChildAt(0));
        jump.removeAllViews();
        for (int i = 0; i < names.size(); i++) {
            LinearLayout row = entry(null, names.get(i), actions.get(i));
            jumpNames.put(row, names.get(i));
            row.getChildAt(0).setPadding(Ui.dp(a, 2), 0, 0, 0);
            jump.addView(row);
            if (names.get(i).equals(was)) current = row;
        }
        if (was != null && (current == null || current.getParent() != jump)) current = col.getChildAt(1);
        if (jumpTitle.getParent() == null) {
            col.addView(jumpTitle);
            col.addView(jump);
        }
        setOpen(open);
    }

    private LinearLayout entry(String icon, String label, Runnable run) {
        LinearLayout row = entry(a, icon, label, Ui.CARD);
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


    /** The column a menu's entries go in, padded like Home's menu. */
    static LinearLayout column(Activity a) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(a, 12), Ui.dp(a, 18), Ui.dp(a, 12), Ui.dp(a, 24));
        return col;
    }

    /** The panel a menu lies on, in {@code color}, scrolling when it's taller than the screen. */
    static ScrollView panel(Activity a, View content, int color) {
        ScrollView v = new ScrollView(a);
        v.setVerticalScrollBarEnabled(false);
        v.setFillViewport(true);
        v.setBackgroundColor(color);
        v.addView(content);
        return v;
    }

    /** A menu's heading: a picture and a name in the accent (Home: the logo and "Sidestream"). */
    static LinearLayout header(Activity a, ImageView icon, String name) {
        LinearLayout h = new LinearLayout(a);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(Ui.dp(a, 7), 0, 0, Ui.dp(a, 18));
        h.addView(icon, new LinearLayout.LayoutParams(Ui.dp(a, 38), Ui.dp(a, 38)));
        TextView t = Ui.text(a, name, 22, Ui.ACCENT, true);
        t.setPadding(Ui.dp(a, 12), 0, 0, 0);
        h.addView(t);
        return h;
    }

    /**
     * One menu entry: an icon (or none) and a label. Solid accent while focused, a {@code selectedFill} card with an
     * accent label while selected (Settings' open section); the colours follow by themselves, so moving costs no redraw work.
     */
    static LinearLayout entry(Activity a, String icon, String label, int selectedFill) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(a, 14), Ui.dp(a, 10), Ui.dp(a, 14), Ui.dp(a, 10));
        row.setFocusable(true);
        row.setClickable(true);
        row.setBackground(Ui.menuBg(a, selectedFill));
        ColorStateList colors = Ui.menuColors();
        if (icon != null) {
            ImageView iv = new ImageView(a);
            iv.setImageDrawable(Icons.drawable(a, icon, 24));
            iv.setImageTintList(colors);
            iv.setDuplicateParentStateEnabled(true);
            row.addView(iv, new LinearLayout.LayoutParams(Ui.dp(a, 24), Ui.dp(a, 24)));
        }
        TextView t = Ui.text(a, label, 17, Ui.TEXT, true);
        t.setMaxLines(2); // long translations ("Sauvegarde et synchronisation") wrap rather than being cut
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(Ui.dp(a, 16), 0, 0, 0);
        t.setTextColor(colors);
        t.setDuplicateParentStateEnabled(true);
        row.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(a, 4);
        row.setLayoutParams(lp);
        return row;
    }

    boolean contains(View v) {
        return Ui.isInside(v, view);
    }

    boolean isOpen() {
        return open;
    }

    /** Runs before the menu opens (to refresh the "Jump to" list). */
    Runnable onOpen;
    /** Home's way out of the menu, back to its page (the other screens' pages are {@link #wrap}ped here, so it knows them). */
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
        if (on != open) setOpen(on); // every D-pad step on the page comes through here: nothing to lay out again
    }

    private void setOpen(boolean on) {
        open = on;
        for (TextView t : labels) t.setVisibility(on ? View.VISIBLE : View.GONE);
        jumpTitle.setVisibility(on && jump.getChildCount() > 0 ? View.VISIBLE : View.GONE);
        jump.setVisibility(on ? View.VISIBLE : View.GONE);
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        int width = Ui.dp(a, on ? OPEN_DP : RAIL_DP);
        if (lp != null && lp.width != width) {
            lp.width = width;
            view.setLayoutParams(lp);
        }
        view.setElevation(on ? Ui.dp(a, 12) : 0);
    }

    /** A read-only page keeps focus on its scroll area, including when the heading has scrolled away. */
    void readingPage(View page) {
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

    /** Inside a GridView, only the leftmost column steps out into the left menu. */
    static boolean leftEntersGrid(int position, int columns) {
        return position < 0 || position % Math.max(1, columns) == 0;
    }

    /** Back/Right moves focus once. Keep its repeats and release out of the content it just focused. */
    static final class ReturnKey {
        private int held;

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
            android.widget.EditText field = f instanceof android.widget.EditText ? (android.widget.EditText) f : null;
            View next = f.focusSearch(View.FOCUS_LEFT);
            if (leftEnters(field == null ? 0 : field.getSelectionStart(), field == null ? 0 : field.getSelectionEnd(),
                    next == null || contains(next))) {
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
        clp.leftMargin = Ui.dp(a, RAIL_DP);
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

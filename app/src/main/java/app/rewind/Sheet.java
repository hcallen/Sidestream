package app.rewind;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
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
 * Options panel that slides in on the right over whatever is showing: a title, a hint line,
 * and rows of choices (icon, name, current value). Up/Down move, OK chooses, Back closes (not Left; owner, 2026-12-31).
 * Activities call {@link #key} first in dispatchKeyEvent so the panel gets the remote's keys.
 */
final class Sheet extends FrameLayout {
    static final class Row {
        final String title, value;
        final Runnable action;
        final boolean keepOpen;
        /** Its words are a name (a channel's), shown as they are: not put into the TV's language. */
        boolean raw;
        /** What holding OK on the row does (null: the same as a press). */
        Runnable hold;
        /** Holding OK changes this row only: the menu stays, and what changed is drawn again where it is. */
        boolean holdStays;
        /** Set: the row can't work right now; it shows greyed and pressing it says this instead. */
        String off;
        /** Optional service + live icons on the row: after its words, or before them ({@link #iconFirst}). */
        Service service;
        boolean live;
        /** A choice of service: its tick, its icon, its name. No service: the TV icon, for all of them. */
        boolean iconFirst;
        /** The icon before the words of an {@link #iconFirst} row instead of a service's ({@link Icons} path). */
        String icon;
        /** A small line under the row's name saying what it is (Diagnostics: what an entry measures); null: none. */
        String about;
        /** In a pill's menu: choosing it while it's ticked changes something too (a category picked again is dropped). */
        boolean again;

        /** Its words are a name: {@link #raw}. */
        Row named() {
            raw = true;
            return this;
        }

        /** What it is set to is a name (or in the TV's language already): shown as it is, like {@link #raw}. */
        boolean rawValue;

        Row namedValue() {
            rawValue = true;
            return this;
        }

        /** A live stream's row: who it is ({@link #title}) by their picture, its service on the corner, its title ({@link #value}) on one line and how many watch. */
        ImageLoader images;
        String picture;
        long viewers;

        /** {@code opens}: OK opens a page of this menu (watch live, or a past stream) instead of playing it. */
        static Row stream(ImageLoader images, Channel c, String picture, Runnable action, boolean opens) {
            Row r = new Row(c.name, c.liveTitle, action, opens).named().namedValue().badge(c.service, true).key(LiveState.key(c));
            r.opens = opens;
            r.images = images;
            r.picture = picture == null ? "" : picture;
            r.viewers = c.viewers;
            return r;
        }

        /** Someone not live now: as a live stream's row, with when they were ({@code says}); they open as a page of this menu. */
        static Row channel(ImageLoader images, Channel c, String picture, String says, Runnable open) {
            Row r = new Row(c.name, says, open, true).named().namedValue().badge(c.service, false).key(LiveState.key(c)).opens();
            r.images = images;
            r.picture = picture == null ? "" : picture;
            return r;
        }

        /** {@link #picture} is a past stream's: 16:9, without a service on it. */
        boolean wide;

        /** A past stream: its picture, title, and what is said of it. {@code asks}: OK opens a page (where to start from) instead of playing it. */
        static Row video(ImageLoader images, Video v, String title, String says, Runnable action, boolean asks) {
            Row r = new Row(title, says, action, asks).named().namedValue();
            r.opens = asks;
            r.images = images;
            r.picture = v.thumb;
            r.wide = true;
            return r;
        }

        /** On a screen of its own instead of in a menu (the Groups screen): larger, to read from the couch (owner, 2027-01-01). */
        boolean large;

        Row large() {
            large = true;
            return this;
        }

        /** Who is in it, in front of its value: {name, picture} each (a group's row). */
        String[][] faces;

        /** A group: some of who is in it by their pictures, and what it {@code says} of itself ("3 live"); it opens as a page. In menus and on the Groups screen. */
        static Row group(ImageLoader images, String name, String says, String[][] faces, Runnable open) {
            Row r = new Row("📁  " + name, says, open, true).named().namedValue().key("group:" + name).opens();
            r.images = images;
            r.faces = faces;
            return r;
        }

        Row(String title, String value, Runnable action, boolean keepOpen) {
            this.title = title;
            this.value = value;
            this.action = action;
            this.keepOpen = keepOpen;
        }

        /** What the row stands for, where its words don't say (two past streams of one channel) or can change; null: its words. */
        String key;

        Row key(String k) {
            key = k;
            return this;
        }

        /** The same choice, wherever it is now and whatever is said beside it. */
        boolean sameChoice(Row other) {
            return key != null || other.key != null ? java.util.Objects.equals(key, other.key)
                    : heading == other.heading && service == other.service && java.util.Objects.equals(title, other.title);
        }

        /** Listeners dispatch by current position, so a refreshed action needs no new view. */
        boolean sameView(Row other) {
            return heading == other.heading && (off == null) == (other.off == null)
                    && (hold == null) == (other.hold == null)
                    && service == other.service && live == other.live && opens == other.opens && wraps == other.wraps && iconFirst == other.iconFirst && tint == other.tint && swatch == other.swatch
                    && java.util.Objects.equals(icon, other.icon) && java.util.Objects.equals(about, other.about) && java.util.Objects.equals(title, other.title)
                    && (images == null) == (other.images == null) && java.util.Objects.equals(picture, other.picture) && wide == other.wide && large == other.large && viewers == other.viewers && java.util.Arrays.deepEquals(faces, other.faces)
                    && java.util.Objects.equals(value, other.value);
        }

        Row badge(Service service, boolean live) {
            this.service = service;
            this.live = live;
            return this;
        }

        Row iconFirst(Service service) {
            this.service = service;
            iconFirst = true;
            return this;
        }

        /** A choice shown by a picture: its tick, this icon, its words. */
        Row iconFirst(String icon) {
            this.icon = icon;
            iconFirst = true;
            return this;
        }

        /** The colour its {@link #iconFirst} icon is drawn in (a colour's swatch); 0: white like the words. */
        int tint;

        Row tint(int color) {
            tint = color;
            return this;
        }

        /** A colour whose swatch goes in front of the row's value; 0: none. */
        int swatch;

        Row swatch(int color) {
            swatch = color;
            return this;
        }

        /** A sentence, not a name: it takes as many lines as it needs, instead of going by while it is highlighted. */
        boolean wraps;

        Row wraps() {
            wraps = true;
            return this;
        }

        /** OK opens a list, a page or a code to scan: an arrow at its end says so (owner, 2026-12-31: "Chat · Off" looked like a switch). Not for one that only asks whether to go on. */
        boolean opens;

        Row opens() {
            opens = true;
            return this;
        }

        Row again() {
            again = true;
            return this;
        }

        Row hold(Runnable r) {
            hold = r;
            return this;
        }

        Row holdStays() {
            holdStays = true;
            return this;
        }

        Row off(String why) {
            off = why;
            return this;
        }

        /** A section title between rows: not chosen, skipped by the arrows. */
        boolean heading;

        static Row heading(String title) {
            Row r = new Row(title, null, () -> {
            }, true);
            r.heading = true;
            return r;
        }
    }

    /** Builds the rows; called again after a row that keeps the panel open, so values stay current. */
    interface Rows {
        void fill(List<Row> rows);
    }

    /**
     * A collapsible filter pill in a sheet's top strip (expands only while highlighted): OK opens its choices.
     * Clear resets it, unless it has no {@code reset} (it then doesn't make Clear show either).
     */
    static final class Filter {
        final String icon;
        /** Null from it: nothing to choose now, and the pill isn't shown. */
        final java.util.function.Supplier<String> label;
        final java.util.function.BooleanSupplier active;
        final Rows choices;
        final Runnable reset;
        final java.util.function.Supplier<Service> serviceIcon;
        /** Whether Clear has something to reset here. */
        boolean clears() {
            return reset != null && active.getAsBoolean();
        }

        Filter(String icon, java.util.function.Supplier<String> label,
               java.util.function.BooleanSupplier active, Rows choices, Runnable reset) {
            this(icon, label, active, choices, reset, null);
        }

        Filter(String icon, java.util.function.Supplier<String> label,
               java.util.function.BooleanSupplier active, Rows choices, Runnable reset,
               java.util.function.Supplier<Service> serviceIcon) {
            this.icon = icon;
            this.label = label;
            this.active = active;
            this.choices = choices;
            this.reset = reset;
            this.serviceIcon = serviceIcon;
        }

        /** Not a list to choose from but a search box ({@link SearchPill}), which goes first: what it says while empty, and who hears what is typed. */
        String hint;
        java.util.function.Consumer<String> typed;
        java.util.function.Supplier<String> query;

        /** {@code there}: whether there is something to search now. {@code query}: what is searched for now. */
        static Filter find(String hint, java.util.function.BooleanSupplier there, java.util.function.Supplier<String> query, java.util.function.Consumer<String> typed) {
            Filter f = new Filter(Icons.SEARCH, () -> there.getAsBoolean() ? "" : null, () -> there.getAsBoolean() && !query.get().isEmpty(), null, () -> typed.accept(""));
            f.hint = hint;
            f.query = query;
            f.typed = typed;
            return f;
        }
    }

    private final Activity a;
    private final Rows source;
    private final List<Filter> filterList = new ArrayList<>();
    private final LinearLayout list;
    private final ScrollView scroll;
    private final TextView title;
    private final LinearLayout panel;
    private android.widget.EditText search;
    private android.widget.HorizontalScrollView chipBar;
    private LinearLayout chipRow;
    /** The tabs' line, under the title ({@link #tabs}); null: a menu without any. */
    private LinearLayout tabBar;
    private java.util.function.Supplier<int[]> tabCounts;
    private java.util.function.IntSupplier tabAt;
    private java.util.function.IntConsumer onTab;
    private final List<TextView> chipViews = new ArrayList<>();
    /** The first pill, when it is a search box ({@link Filter#find}); null: it isn't. */
    private SearchPill find;
    private final List<Integer> chipColors = new ArrayList<>();
    private java.util.function.IntConsumer onChipSelect;
    private int chipSelected;
    private int chipFocus;
    /** The highlight is on a pill only because there are no rows yet: with no key pressed since, it goes to the first when they come. */
    private boolean lent;
    /** The Clear chip's place among the chips (-1: none): last, with a search box and filter chips. */
    private int clearChip = -1;
    private final List<Row> rows = new ArrayList<>();
    private Runnable onClose;
    /** Back runs this instead of only closing: a sub-menu goes back to its menu. */
    private Runnable onBack;
    private java.util.function.Consumer<String> returnToRow;

    /** Only options menus inherit a return path. Standalone pickers still close on Back. */
    Sheet options(java.util.function.Consumer<String> reopen) {
        returnToRow = reopen;
        return this;
    }

    Sheet options() {
        return options(title -> {
            attach();
            refill(focus, true, false);
            if (getParent() != null && !rows.isEmpty()) setFocus(returnIndex(rows, title, focus));
        });
    }

    /** Where the row {@code title} is now: still at {@code fallback} (also when others say the same), moved, or gone (then there). */
    static int returnIndex(List<Row> rows, String title, int fallback) {
        int at = find(rows, r -> r.title.equals(title), fallback);
        return at < 0 ? fallback : at;
    }

    /** Where the row that {@code is} it is: at {@code near} when that one is (others may read the same), else the first; -1: gone. */
    static int find(List<Row> rows, java.util.function.Predicate<Row> is, int near) {
        if (near >= 0 && near < rows.size() && is.test(rows.get(near))) return near;
        for (int i = 0; i < rows.size(); i++) if (is.test(rows.get(i))) return i;
        return -1;
    }

    static Runnable parentAction(java.util.function.Consumer<String> parent, String title, Runnable explicit) {
        if (explicit != null || parent == null) return explicit;
        return () -> parent.accept(title);
    }
    private final TextView hint;
    /** Text to read under the rows; ▼ from the last row scrolls it. */
    private ScrollView note;
    private int focus;

    private Sheet(Activity a, String title, Rows source) {
        super(a);
        this.a = a;
        this.source = source;
        setBackgroundColor(0x55000000);
        setClickable(true);
        // The panel itself can hold the focus while a row is swapped, or as a picture with no rows (a QR code): a focused
        // view taken away hands the focus to the screen underneath, which scrolls and animates there (Home jumps to its top).
        setFocusable(true);
        if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false); // no grey wash over the screen

        panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(panelBg(a, Ui.FLOAT));
        panel.setPadding(Ui.dp(a, 20), Ui.dp(a, 22), Ui.dp(a, 20), Ui.dp(a, 20));
        TextView t = this.title = Ui.text(a, title, Sp.HEAD, Ui.TEXT, true);
        Ui.scrollOnceShown(t);
        panel.addView(t);
        t.setPadding(0, 0, 0, Ui.dp(a, 12));
        TextView sub = Ui.rawText(a, "", Sp.SMALL, Ui.MUTED, false); // only what can't be guessed ({@link #hint}), or a box's own words
        sub.setPadding(0, 0, 0, Ui.dp(a, 14));
        sub.setVisibility(GONE);
        panel.addView(sub);
        hint = sub;
        list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.addView(list);
        panel.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LayoutParams lp = new LayoutParams(Ui.dp(a, 370), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
        lp.setMargins(Ui.dp(a, 24), Ui.dp(a, 24), Ui.dp(a, 24), Ui.dp(a, 24));
        addView(panel, lp);
    }

    /** The panel: its fill, with a faint edge. */
    static GradientDrawable panelBg(android.content.Context a, int fill) {
        GradientDrawable bg = Ui.rounded(fill, Ui.dp(a, 14));
        bg.setStroke(Ui.dp(a, 1), Ui.EDGE);
        return bg;
    }

    private void attach() {
        ViewGroup content = a.findViewById(android.R.id.content);
        content.addView(this, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** A menu about something with a name of its own (a channel, a stream, a group), which is never translated: a channel called "Music" stays that. {@code otherwise}: the title when it has none. */
    static Sheet showNamed(Activity a, String name, String otherwise, Rows rows) {
        return show(a, otherwise, rows).named(name);
    }

    /** Takes a name as its title, as it is written; "": keeps the one it has. */
    Sheet named(String name) {
        if (!name.isEmpty()) Ui.setText(title, name);
        return this;
    }

    static Sheet show(Activity a, String title, Rows rows) {
        Ui.CHECKING.forget(a); // something else chosen on this screen: a stream still being checked for it opens nothing
        Sheet open = current(a);
        View focus = a.getCurrentFocus();
        close(a);
        Sheet s = new Sheet(a, title, rows);
        s.comeFrom(open, focus);
        s.attach();
        s.refill(0, false, true);
        // Defer empty auto-dismiss so chained .search() / .chips() attach first.
        s.post(() -> {
            if (s.getParent() != null && s.rows.isEmpty() && s.search == null && s.chipViews.isEmpty()) s.dismiss();
        });
        return s;
    }

    /** A box in the middle with a QR code to scan; OK or Back closes it and runs {@code back} (the menu it came from). */
    static void qr(Activity a, String title, String what, String url, Runnable back) {
        Sheet s = box(a, title, "Point your phone's camera at the code", 340);
        s.onBack = back;
        TextView name = Ui.rawText(a, what, Sp.TEXT, Ui.TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        s.panel.addView(name, 1);
        android.widget.ImageView code = new android.widget.ImageView(a);
        code.setImageBitmap(PhoneLink.qr(url, Ui.dp(a, 240)));
        s.panel.addView(code, new LinearLayout.LayoutParams(Ui.dp(a, 240), Ui.dp(a, 240)));
        s.open();
    }

    /** A wide box in the middle with {@code what} in large, evenly spaced letters, to read or copy by hand; OK or Back closes it. */
    static void large(Activity a, String title, String line, String what) {
        Sheet s = box(a, title, line, 680);
        TextView big = Ui.rawText(a, what, 30, Ui.TEXT, true);
        big.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD); // 0 and O, 1 and l are told apart
        big.setGravity(Gravity.CENTER);
        big.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 10));
        s.panel.addView(big, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        s.open();
    }

    /** A box in the middle, only to look at, {@code widthDp} wide: its title and the line under it (null: none). {@link #open} shows it once it's filled. */
    private static Sheet box(Activity a, String title, String line, int widthDp) {
        Sheet open = current(a);
        View focus = a.getCurrentFocus();
        close(a);
        Sheet s = new Sheet(a, title, rows -> {
        });
        s.comeFrom(open, focus);
        s.popup = true;
        s.panel.removeView(s.scroll);
        s.panel.setGravity(Gravity.CENTER_HORIZONTAL);
        if (line != null) s.say(I18n.t(line));
        return s.middle(widthDp);
    }

    /** A box in the middle of the screen, only as tall as what is in it, instead of a panel down its side. */
    private Sheet middle(int widthDp) {
        panel.setLayoutParams(new LayoutParams(Ui.dp(a, widthDp), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        return this;
    }

    /** A menu that only asks for a name ({@link #entry}) and has a row or so under it: a small box in the middle (owner, 2027-01-01). */
    Sheet small() {
        return middle(380);
    }

    /** The menu is about a stream: whose it is goes in front of the title, and {@code line} with the service's icon under it. */
    Sheet about(ImageLoader images, String name, String pic, boolean live, Service service, String line) {
        View title = panel.getChildAt(0);
        panel.removeViewAt(0);
        title.setPadding(0, 0, 0, 0);
        LinearLayout head = new LinearLayout(a), words = new LinearLayout(a), who = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, 0, 0, Ui.dp(a, 8));
        head.addView(Ui.avatarView(a, images, name, pic, 44, live));
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(Ui.dp(a, 12), 0, 0, 0);
        words.addView(title);
        who.setGravity(Gravity.CENTER_VERTICAL);
        who.addView(ServiceIcons.badge(a, service, 16, false));
        TextView under = Ui.rawText(a, line, Sp.SMALL, Ui.MUTED, false);
        under.setSingleLine(true);
        under.setEllipsize(TextUtils.TruncateAt.END);
        under.setPadding(Ui.dp(a, 8), 0, 0, 0);
        who.addView(under);
        words.addView(who);
        head.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(head, 0);
        return this;
    }

    /** The line under the title. */
    private void say(CharSequence line) {
        hint.setText(line);
        hint.setVisibility(VISIBLE);
    }

    private void open() {
        setOnClickListener(v -> back());
        attach();
        requestFocus(); // on the box, not on the row underneath: closing hands it back there
    }

    /** Only something to look at: OK and Back both go back. */
    private boolean popup;

    Sheet onClose(Runnable r) {
        onClose = r;
        return this;
    }

    Sheet onBack(Runnable r) {
        onBack = r;
        return this;
    }

    /** What a key does here that can't be guessed: OK choosing and Back going back are never said (owner, 2026-12-31). */
    Sheet hint(String text) {
        say(KeyHints.of(text));
        return this;
    }

    /** A wider panel with text to read under the rows: ▼ on the last row scrolls it, ▲ scrolls back. */
    Sheet note(String heading, CharSequence body) {
        ViewGroup.LayoutParams pp = panel.getLayoutParams();
        pp.width = Ui.dp(a, 480);
        panel.setLayoutParams(pp);
        panel.setBackground(panelBg(a, 0xFF121619)); // solid: nothing shows through the text
        scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView h = Ui.text(a, heading, Sp.NAME, Ui.TEXT, true);
        h.setPadding(Ui.dp(a, 4), Ui.dp(a, 10), 0, Ui.dp(a, 8));
        panel.addView(h);
        TextView t = Ui.rawText(a, "", Sp.TEXT, Ui.TEXT, false);
        t.setText(body);
        t.setLineSpacing(0, 1.15f);
        t.setPadding(Ui.dp(a, 4), 0, Ui.dp(a, 4), Ui.dp(a, 4));
        note = new ScrollView(a);
        note.setFocusable(false);
        note.setVerticalScrollBarEnabled(false);
        note.setVerticalFadingEdgeEnabled(true);
        note.setFadingEdgeLength(Ui.dp(a, 28));
        note.addView(t);
        panel.addView(note, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        note.post(() -> {
            if (note.canScrollVertically(1)) h.setText(I18n.t(heading + " ▾")); // there's more below
        });
        return this;
    }

    /** ▲ ▼ on the last row move through the note first; false when there's nothing more that way. */
    private boolean scrollNote(int dir) {
        if (note == null || focus < rows.size() - 1) return false;
        boolean can = note.canScrollVertically(dir);
        if (noteRolls && (dir > 0 || can)) { // the reader has taken over, even while the last lines are held
            noteRolls = false;
            stopNote();
        }
        if (!can) return false;
        note.smoothScrollBy(0, dir * note.getHeight() / 2);
        return true;
    }

    /** How often a note that rolls goes through its text before it stays still (owner, 2026-12-25: "scroll max of three times"). */
    static final int NOTE_PASSES = 3;
    /** The first lines, and then the last, stay this long to be read. */
    static final int NOTE_HOLD_MS = 3500;
    /** Slow enough to read on the way: about a line every second and a half. */
    static final int NOTE_DP_PER_SECOND = 14;

    /** How long one pass over {@code px} of hidden text takes on a screen of that {@code density}. */
    static long notePassMs(int px, float density) {
        return Math.round(px / density * 1000.0 / NOTE_DP_PER_SECOND);
    }

    /** Whether the note goes through its text once more after {@code done} whole passes. */
    static boolean notePassAgain(int done) {
        return done < NOTE_PASSES;
    }

    private boolean noteRolls;
    private int notePasses;
    private android.animation.Animator noteMove;
    private final Runnable notePass = this::startNotePass, noteTop = this::noteToTop;

    /**
     * The note moves up by itself when it is too long for the panel (owner, 2026-12-25: the release notes in the update
     * prompt): from its first lines to its last, back to the top, {@link #NOTE_PASSES} times at most, then it stays
     * at the top. A note that fits never moves, ▲ ▼ on the last row take over for good, nothing runs while the menu is
     * closed or out of sight, and nothing moves on a TV whose animations are switched off.
     */
    Sheet noteRolls() {
        // With the TV's animations switched off a pass would end as it starts: the text would jump, not move.
        noteRolls = note != null && android.provider.Settings.Global.getFloat(a.getContentResolver(), android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0;
        if (noteRolls && getWindowVisibility() == View.VISIBLE) note.postDelayed(notePass, NOTE_HOLD_MS);
        return this;
    }

    private void startNotePass() {
        if (!noteRolls || note == null || note.getChildCount() == 0) return;
        int hidden = note.getChildAt(0).getHeight() - note.getHeight();
        if (hidden <= 0) return; // it all fits: nothing to move
        android.animation.ObjectAnimator move = android.animation.ObjectAnimator.ofInt(note, "scrollY", 0, hidden);
        move.setInterpolator(new android.view.animation.LinearInterpolator());
        move.setDuration(notePassMs(hidden, getResources().getDisplayMetrics().density));
        move.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (cancelled || noteMove != animation) return;
                noteMove = null;
                notePasses++;
                note.postDelayed(noteTop, NOTE_HOLD_MS);
            }
        });
        noteMove = move;
        move.start();
    }

    private void noteToTop() {
        note.scrollTo(0, 0);
        if (noteRolls && notePassAgain(notePasses)) note.postDelayed(notePass, NOTE_HOLD_MS);
    }

    /** Whatever the note was doing by itself stops: nothing waits and nothing moves. */
    private void stopNote() {
        if (note == null) return;
        note.removeCallbacks(notePass);
        note.removeCallbacks(noteTop);
        if (noteMove != null) {
            android.animation.Animator move = noteMove;
            noteMove = null;
            move.cancel();
        }
    }

    /** Out of sight (closed, or the app left): the note stops. Back in sight it starts its pass over, while it has passes left. */
    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (!noteRolls) return;
        stopNote();
        if (visibility != View.VISIBLE) return;
        note.scrollTo(0, 0);
        if (notePassAgain(notePasses)) note.postDelayed(notePass, NOTE_HOLD_MS);
    }

    /** The rows as they are now (to read, not to change). */
    List<Row> rows() {
        return java.util.Collections.unmodifiableList(rows);
    }

    /** The row with the highlight; null when there is none. */
    Row focused() {
        return focus >= 0 && focus < rows.size() ? rows.get(focus) : null;
    }

    /** Something of the menu's own that Back undoes before it closes (a group opened from its list); true: it did, and the menu stays. */
    private java.util.function.BooleanSupplier backFirst;

    Sheet backFirst(java.util.function.BooleanSupplier undo) {
        backFirst = undo;
        return this;
    }

    /** Long lists come in parts: run when the highlight nears the last row, to add to them. */
    private Runnable more;
    private static final int NEARS = 8;

    Sheet more(Runnable next) {
        more = next;
        return this;
    }

    /** A row's action turned the page: where the highlight goes is settled. */
    private boolean turned;

    /** The rows are another page of this menu now, called {@code name}: the highlight goes to the row with the key {@code on}, or (null) the first. */
    void page(String name, String on) {
        if (Ui.setText(title, name)) Ui.scrollOnceShown(title);
        turn(on);
    }

    private void turn(String on) {
        turned = true;
        pills();
        if (on == null) scroll.scrollTo(0, 0);
        refill(0, on == null ? null : now -> Math.max(0, find(now, r -> on.equals(r.key), 0)), false, true);
    }

    /**
     * Two or more lists in one menu, each under its tab: ◀ ▶ turn from any row (owner, 2027-01-01). {@code counts}: how many
     * each has (below 0: that tab isn't there), null while there is only the one and no tabs show. {@code at}: the one shown. {@code choose}: another is.
     */
    Sheet tabs(String[] names, java.util.function.Supplier<int[]> counts, java.util.function.IntSupplier at, java.util.function.IntConsumer choose) {
        tabCounts = counts;
        tabAt = at;
        onTab = choose;
        tabBar = new LinearLayout(a);
        for (int i = 0; i < names.length; i++) {
            final int to = i;
            TextView t = Ui.rawText(a, "", Sp.TEXT, Ui.MUTED, true);
            t.setTag(I18n.t(names[i]));
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Ui.dp(a, 6), Ui.dp(a, 4), Ui.dp(a, 6), Ui.dp(a, 10));
            t.setBackground(underline(a, false));
            t.setOnClickListener(v -> turnTab(to));
            t.setFocusable(false); // the highlight stays among the rows
            tabBar.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1)); // a long name takes room from a short one
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(a, 8);
        panel.addView(tabBar, panel.indexOfChild(scroll), lp);
        syncTabs();
        return this;
    }

    /** A tab's line: green under the one shown, else the faint one that goes on under them all. */
    private static android.graphics.drawable.Drawable underline(Activity a, boolean shown) {
        android.graphics.drawable.LayerDrawable d = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                new android.graphics.drawable.ColorDrawable(shown ? Ui.ACCENT : Ui.EDGE)});
        d.setLayerGravity(0, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        d.setLayerHeight(0, Ui.dp(a, shown ? 3 : 1));
        return d;
    }

    /** The tabs as they are now; only what changed is drawn. */
    private void syncTabs() {
        if (tabBar == null) return;
        int[] counts = tabCounts.get();
        tabBar.setVisibility(counts == null ? GONE : VISIBLE);
        if (counts == null) return;
        for (int i = 0; i < tabBar.getChildCount(); i++) {
            TextView t = (TextView) tabBar.getChildAt(i);
            boolean shown = i == tabAt.getAsInt();
            t.setVisibility(counts[i] < 0 ? GONE : VISIBLE);
            String name = (String) t.getTag();
            android.text.SpannableString said = new android.text.SpannableString(name + "  " + counts[i]);
            said.setSpan(new android.text.style.ForegroundColorSpan(Ui.MUTED), name.length(), said.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            Ui.setText(t, said);
            if (t.isSelected() == shown) continue;
            t.setSelected(shown);
            t.setTextColor(shown ? Ui.TEXT : Ui.MUTED);
            t.setBackground(underline(a, shown));
        }
    }

    /** The tab {@code to} (past one that isn't there, the next), from its first row; nothing when there is none there. */
    private void turnTab(int to) {
        int[] counts = tabCounts.get();
        int at = tabAt.getAsInt(), dir = to < at ? -1 : 1;
        while (counts != null && to >= 0 && to < counts.length && counts[to] < 0) to += dir;
        if (!turns(counts, at, to)) return;
        ok.reset(); // an OK that is down was meant for a row of the other one
        onTab.accept(to);
        turn(null);
    }

    /** Whether there is a tab {@code to} to turn to from {@code at}. */
    static boolean turns(int[] counts, int at, int to) {
        return counts != null && to >= 0 && to < counts.length && to != at;
    }

    /** Puts the focus on the first row whose title starts with this. */
    Sheet focusRow(String titleStart) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).title.startsWith(titleStart)) {
                setFocus(i);
                intoSight();
                break;
            }
        }
        return this;
    }

    /** Puts the focus on the row at {@code i}, or on the last one when there are fewer by now. */
    Sheet focusAt(int i) {
        if (!rows.isEmpty()) setFocus(Math.max(0, Math.min(i, rows.size() - 1)));
        return this;
    }

    /** What Back does once the menu is gone: the one before it, or nothing. */
    void wentBack() {
        if (onBack != null) onBack.run();
    }

    /** Back: returns to the previous menu or closes. */
    private void back() {
        if (backFirst != null && backFirst.getAsBoolean()) return;
        dismiss();
        wentBack();
    }

    /** Adds a search box above the rows; onChange gets the text as it is typed. */
    Sheet search(String hint, java.util.function.Consumer<String> onChange) {
        search = Ui.textBox(a, hint, Sp.TEXT, 3, 14, 10);
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence x, int b, int c, int d) {}
            @Override public void onTextChanged(CharSequence x, int b, int c, int d) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                onChange.accept(e.toString().trim());
                clearShown();
            }
        });
        Ui.onKeyboardAction(search, null, (v, id, e) -> {
            if (!rows.isEmpty()) setFocus(0);
            return false;
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(a, 10);
        panel.addView(search, 2, lp);
        return this;
    }

    /**
     * The same box for something to enter (a name) rather than look for: the keyboard's key is Done, not Search, and
     * pressing it runs {@code entered} and closes the keyboard, the highlight staying in the box (null: the highlight
     * goes to the first row, as after a search).
     */
    Sheet entry(String hint, java.util.function.Consumer<String> onChange, Runnable entered) {
        search(hint, onChange);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        if (entered != null) Ui.onEntered(search, entered);
        return this;
    }

    /** Adds selectable filter chips (e.g. service filter) under the search box. */
    Sheet chips(List<String> labels, int[] colors, int selected, java.util.function.IntConsumer onSelect) {
        onChipSelect = onSelect;
        chipSelected = Math.max(0, Math.min(selected, labels.size() - 1));
        chipFocus = chipSelected;
        chipViews.clear();
        chipColors.clear();
        chipBar = new android.widget.HorizontalScrollView(a);
        chipBar.setHorizontalScrollBarEnabled(false);
        chipBar.setFocusable(false);
        chipRow = new LinearLayout(a);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < labels.size(); i++) {
            final int idx = i;
            int col = colors != null && i < colors.length ? colors[i] : Ui.ACCENT;
            chipColors.add(col);
            TextView tv = Ui.text(a, labels.get(i), Sp.SMALL, Ui.TEXT, true);
            tv.setSingleLine(true);
            tv.setPadding(Ui.dp(a, 10), Ui.dp(a, 6), Ui.dp(a, 10), Ui.dp(a, 6));
            tv.setFocusable(true);
            tv.setOnClickListener(v -> selectChip(idx));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = Ui.dp(a, 6);
            chipRow.addView(tv, clp);
            chipViews.add(tv);
        }
        clearChip = -1;
        if (search != null) { // Clear: the search term and the filter, at once
            TextView tv = Ui.rawText(a, "✕  " + I18n.t("Clear"), Sp.SMALL, Ui.TEXT, true);
            tv.setSingleLine(true);
            tv.setPadding(Ui.dp(a, 10), Ui.dp(a, 6), Ui.dp(a, 10), Ui.dp(a, 6));
            tv.setFocusable(true);
            clearChip = chipViews.size();
            tv.setOnClickListener(v -> selectChip(clearChip));
            chipColors.add(Ui.ACCENT);
            chipRow.addView(tv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            chipViews.add(tv);
        }
        chipBar.addView(chipRow);
        clearShown();
        styleChips();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(a, 10);
        int pos = search != null ? 3 : 2;
        panel.addView(chipBar, pos, lp);
        return this;
    }

    /** Adds collapsible icon filter pills (like Search & browse) with inline dropdown selection. */
    Sheet filters(List<Filter> filters) {
        if (filters == null || filters.isEmpty()) return this;
        filterList.clear();
        filterList.addAll(filters);
        chipViews.clear();
        chipColors.clear();
        chipSelected = 0;
        chipFocus = 0;
        chipBar = new android.widget.HorizontalScrollView(a);
        chipBar.setHorizontalScrollBarEnabled(false);
        chipBar.setFocusable(false);
        chipBar.setClipToPadding(false);
        chipRow = new LinearLayout(a);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < filterList.size(); i++) {
            final int idx = i;
            Filter f = filterList.get(i);
            chipColors.add(Ui.ACCENT);
            if (f.typed != null) {
                chipRow.addView(findBox(f), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                chipViews.add(find.chip);
                continue;
            }
            TextView tv = GroupBar.iconPill(a, f.icon);
            tv.setMaxWidth(Ui.dp(a, 240));
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setOnClickListener(v -> selectChip(idx));
            chipRow.addView(tv, pillParams(i));
            chipViews.add(tv);
        }
        clearChip = chipViews.size();
        TextView clr = GroupBar.iconPill(a, Icons.CLEAR);
        CompactChip.action(clr, I18n.t("Clear"), false);
        clr.setOnClickListener(v -> selectChip(clearChip));
        chipRow.addView(clr, pillParams(clearChip));
        chipViews.add(clr);
        chipColors.add(Ui.ACCENT);
        chipBar.addView(chipRow);
        syncFilters();
        clearShown();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(a, 10);
        if (search != null) {
            panel.addView(chipBar, 3, lp);
            return this;
        }
        // No box to sit under: at the end of the title's line, which gives way to the pill that is open (owner, 2026-12-31).
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        panel.removeView(title);
        title.setPadding(0, 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(chipBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(head, 0, lp);
        if (rows.isEmpty()) { // still loading: the highlight waits on a pill, not on the screen underneath
            requestFocus();
            waitOnPill();
            lent = true;
        }
        return this;
    }

    /** The search box among the pills. The title gives way while it is open; the keyboard's key goes on to what was found. */
    private View findBox(Filter f) {
        find = new SearchPill(a, f.hint, f.hint, Sp.SMALL, open -> title.setVisibility(open ? INVISIBLE : VISIBLE));
        find.field.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence x, int b, int c, int d) {}
            @Override public void onTextChanged(CharSequence x, int b, int c, int d) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                int wide = Ui.dp(a, e.length() > 0 ? 176 : 222); // room for Clear, which comes with the first letter
                if (find.field.getLayoutParams().width != wide) {
                    find.field.getLayoutParams().width = wide;
                    find.field.requestLayout();
                }
                removeCallbacks(searchNow);
                postDelayed(searchNow, Ui.TYPING_MS);
            }
        });
        Ui.onKeyboardAction(find.field, null, (v, id, e) -> {
            Ui.hideKeyboard(v);
            searchNow.run();
            if (!rows.isEmpty()) setFocus(0);
            return true;
        });
        LinearLayout both = new LinearLayout(a);
        both.setGravity(Gravity.CENTER_VERTICAL);
        find.addTo(both, pillParams(0), new LinearLayout.LayoutParams(Ui.dp(a, 222), ViewGroup.LayoutParams.WRAP_CONTENT));
        return both;
    }

    /** Lists what the pill's box holds: once you stop typing (each letter would draw the list again), or go on to the list. */
    private final Runnable searchNow = this::searchNow;

    private void searchNow() {
        removeCallbacks(searchNow);
        Filter f = find == null || getParent() == null ? null : filterList.get(0);
        if (f == null || find.query().equals(f.query.get())) return;
        f.typed.accept(find.query());
        refresh();
    }

    private boolean finding() {
        return find != null && find.field.hasFocus();
    }

    /** What is typed in the pill's search box goes, as another list is shown. */
    void forgetSearch() {
        if (find != null && find.field.length() > 0) find.field.setText("");
    }

    /** A gap before each pill but the first; beside the title before that one too. */
    private LinearLayout.LayoutParams pillParams(int i) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (i > 0 || search == null) lp.setMarginStart(Ui.dp(a, 6));
        return lp;
    }

    private void syncFilters() {
        for (int i = 0; i < filterList.size() && i < chipViews.size(); i++) {
            Filter f = filterList.get(i);
            TextView tv = chipViews.get(i);
            boolean active = f.active.getAsBoolean();
            String label = f.label.get();
            if (label == null) {
                hideChip(tv, i);
                continue;
            }
            if (f.typed != null) { // it says by itself whether something is searched for
                if (!find.isOpen()) tv.setVisibility(VISIBLE);
                continue;
            }
            tv.setVisibility(VISIBLE);
            CompactChip.action(tv, label, active);
            if (f.serviceIcon != null) ServiceIcons.applyFilterIcon(tv, f.serviceIcon.get(), 16);
        }
    }

    /** Takes a pill with nothing to offer out of sight; the highlight moves off it first, or it would land on the screen underneath. */
    private void hideChip(View chip, int idx) {
        if (chip.hasFocus()) {
            ok.reset(); // an OK that is down was meant for this pill, not for what gets the highlight
            boolean[] left = chipsVisible();
            left[idx] = false;
            if (find != null) left[0] = false; // the search would open for it
            int to = chipShown(left, idx);
            if (to >= 0) focusChip(to);
            else if (!rows.isEmpty()) setFocus(0);
            else requestFocus();
        }
        chip.setVisibility(GONE);
    }

    /** The pills as the filters are now. */
    private void pills() {
        if (filterList.isEmpty() || getParent() == null) return;
        syncFilters();
        clearShown();
    }

    private boolean anyFilterActive() {
        for (Filter f : filterList) if (f.clears()) return true;
        return false;
    }

    private void openPicker(int idx) {
        if (idx < 0 || idx >= filterList.size()) return;
        Filter filter = filterList.get(idx);
        dropdown(a, chipViews.get(idx), filter.choices, () -> {
            if (getParent() == null) return;
            syncFilters();
            clearShown();
            refill(0, false, true);
            if (rows.isEmpty()) focusChip(idx);
        });
    }

    static void dropdown(Activity a, View anchor, Rows source) {
        dropdown(a, anchor, source, null);
    }

    static int dropdownLeft(int left, int width, int screenWidth) {
        return Math.max(0, Math.min(left, screenWidth - width));
    }

    private static void dropdown(Activity a, View anchor, Rows source, Runnable changed) {
        // A quick Right, OK can arrive before the newly focused chip expands.
        if (anchor.getRootView().isLayoutRequested()) {
            androidx.core.view.OneShotPreDrawListener.add(anchor, () -> {
                if (anchor.hasFocus()) showDropdown(a, anchor, source, changed);
            });
        } else showDropdown(a, anchor, source, changed);
    }

    private static void showDropdown(Activity a, View anchor, Rows source, Runnable changed) {
        List<Row> choices = new ArrayList<>();
        source.fill(choices);
        if (choices.isEmpty() || !anchor.isAttachedToWindow()) return;
        ScrollView scroll = new ScrollView(a);
        LinearLayout options = new LinearLayout(a);
        options.setOrientation(LinearLayout.VERTICAL);
        int gap = Ui.dp(a, 4);
        options.setPadding(gap, gap, gap, gap);
        scroll.addView(options);
        View root = anchor.getRootView();
        int[] pos = new int[2];
        anchor.getLocationInWindow(pos);
        int width = Math.min(root.getWidth(), Math.max(anchor.getWidth(), Ui.dp(a, 260)));
        int top = pos[1] + anchor.getHeight() + gap;
        int room = root.getHeight() - top;
        // A partially visible Home row can leave too little space for one choice.
        boolean above = room < Ui.dp(a, 70) && pos[1] > room;
        int limit = Math.min(Ui.dp(a, 320), above ? pos[1] - gap : room);
        android.widget.PopupWindow popup = new android.widget.PopupWindow(scroll, width, limit, true);
        popup.setBackgroundDrawable(panelBg(a, 0xFF121619));
        popup.setOutsideTouchable(true);
        popup.setElevation(Ui.dp(a, 8));
        popup.setAnimationStyle(0);
        int selected = 0;
        for (Row r : choices) {
            boolean current = ticked(r.title);
            if (current) selected = options.getChildCount();
            View item = option(a, r);
            item.setOnClickListener(v -> {
                popup.dismiss();
                r.action.run();
                if (changed != null && (!current || r.again)) changed.run();
            });
            options.addView(item);
        }
        scroll.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
        int height = scroll.getMeasuredHeight();
        popup.setHeight(height);
        popup.showAtLocation(root, Gravity.TOP | Gravity.LEFT, dropdownLeft(pos[0], width, root.getWidth()),
                above ? pos[1] - gap - height : top);
        options.getChildAt(selected).requestFocus();
        opened(a, popup);
    }

    /** The last list opened under a pill, and the screen it's on. */
    private static java.lang.ref.WeakReference<android.widget.PopupWindow> dropdown = new java.lang.ref.WeakReference<>(null);
    private static java.lang.ref.WeakReference<Activity> dropdownOn = new java.lang.ref.WeakReference<>(null);

    static void opened(Activity a, android.widget.PopupWindow list) {
        dropdown = new java.lang.ref.WeakReference<>(list);
        dropdownOn = new java.lang.ref.WeakReference<>(a);
    }

    /** The screen is going (built again after a change on the website, say): its open list goes first, or Android finds a window left behind. */
    static void closeDropdown(Activity a) {
        android.widget.PopupWindow list = openList(a);
        if (list != null) list.dismiss();
    }

    /** The list open under a pill on this screen, or null. It's a window of its own: keys sent to the screen go behind it. */
    static View openDropdown(Activity a) {
        android.widget.PopupWindow list = openList(a);
        return list == null ? null : list.getContentView();
    }

    private static android.widget.PopupWindow openList(Activity a) {
        android.widget.PopupWindow p = dropdown.get();
        return p != null && dropdownOn.get() == a && p.isShowing() ? p : null;
    }

    private void selectChip(int idx) {
        if (idx < 0 || idx >= chipViews.size()) return;
        if (idx == clearChip) {
            clear();
            return;
        }
        if (!filterList.isEmpty()) {
            openPicker(idx);
            return;
        }
        chipSelected = idx;
        chipFocus = idx;
        styleChips();
        if (onChipSelect != null) onChipSelect.accept(idx);
        clearShown();
        if (getParent() != null) refresh();
    }

    /** Clear shows only while there's a search term or an active filter. */
    private void clearShown() {
        if (clearChip < 0) return;
        boolean show = !filterList.isEmpty()
                ? clearable(anyFilterActive(), search == null ? "" : search.getText())
                : clearable(chipSelected, search == null ? "" : search.getText());
        chipViews.get(clearChip).setVisibility(show ? VISIBLE : GONE);
    }

    static boolean clearable(boolean filtered, CharSequence text) {
        return filtered || text.toString().trim().length() > 0;
    }

    static boolean clearable(int chip, CharSequence text) {
        return clearable(chip != 0, text);
    }

    /** Empties the search box and resets every filter, then waits in the box for a new search. */
    private void clear() {
        // Into the box first: the Clear chip hides as the filters reset, and a hidden focused chip would hand the focus
        // to the screen underneath.
        if (search != null) search.requestFocus();
        else if (!filterList.isEmpty()) focusChip(0); // no box: to the first pill, for the same reason
        if (search != null) search.setText("");
        forgetSearch();
        if (!filterList.isEmpty()) {
            for (Filter f : filterList) if (f.clears()) f.reset.run();
            syncFilters();
        }
        if (chipSelected != 0) {
            chipSelected = 0;
            styleChips();
            if (onChipSelect != null) onChipSelect.accept(0);
        }
        chipFocus = 0;
        clearShown();
        if (getParent() != null) refresh();
    }

    /** The pill ▲ comes to: the search where there is one (owner, 2027-01-01), else a filter that is on, else the first. */
    private int defaultChip() {
        if (find != null) return 0;
        if (!filterList.isEmpty()) {
            for (int i = 0; i < filterList.size(); i++) if (filterList.get(i).active.getAsBoolean()) return i;
            return 0; // or the first that shows ({@link #focusChip})
        }
        return chipSelected;
    }

    /** The nearest chip that is shown, going {@code dir} (1: right, -1: left) from this one; -1: none. */
    static int chipToward(boolean[] visible, int idx, int dir) {
        for (int i = idx + dir; i >= 0 && i < visible.length; i += dir) if (visible[i]) return i;
        return -1;
    }

    /** This chip if it shows, else the next one that does, else the one before; -1: none shows. */
    static int chipShown(boolean[] visible, int idx) {
        if (idx >= 0 && idx < visible.length && visible[idx]) return idx;
        int next = chipToward(visible, idx, 1);
        return next >= 0 ? next : chipToward(visible, idx, -1);
    }

    private boolean[] chipsVisible() {
        boolean[] out = new boolean[chipViews.size()];
        for (int i = 0; i < out.length; i++) out[i] = chipViews.get(i).getVisibility() == VISIBLE;
        return out;
    }

    /** The chip after this one that is shown (-1: none). */
    private int nextChip(int idx) {
        return chipToward(chipsVisible(), idx, 1);
    }

    private void focusChip(int idx) {
        if (idx < 0 || idx >= chipViews.size()) return;
        idx = chipShown(chipsVisible(), idx); // a pill that's hidden now can't take the highlight
        if (idx < 0) return;
        chipFocus = idx;
        View v = chipViews.get(idx);
        v.requestFocus();
        if (chipBar != null) chipBar.post(() -> chipBar.smoothScrollTo(Math.max(0, v.getLeft() - Ui.dp(a, 16)), 0));
    }

    /** With no rows the highlight waits on the pill chosen or the first one. Never on the search, which would open for it; with no other showing, on the menu itself. */
    private void waitOnPill() {
        int to = find == null ? chipShown(chipsVisible(), chipSelected) : nextChip(0);
        if (to >= 0) focusChip(to);
        else requestFocus();
    }

    private boolean hasChipFocus() {
        for (View v : chipViews) if (v.hasFocus()) return true;
        return false;
    }

    private void styleChips() {
        for (int i = 0; i < chipViews.size(); i++) Ui.chip(chipViews.get(i), chipColors.get(i), i == chipSelected && i != clearChip, false);
    }

    /** The box to type in, also from the phone; null: none here now. */
    android.widget.EditText searchBox() {
        if (search == null && find != null && (find.isOpen() || find.chip.getVisibility() == VISIBLE)) return find.field;
        return search;
    }

    void focusSearch() {
        post(() -> {
            if (search != null && getParent() != null) search.requestFocus();
        });
    }

    /**
     * Rebuilds the rows (new data arrived), keeping the highlight on the row it is on, wherever that is now. With that
     * row gone, an OK that is down chooses nothing when it's let go: it was meant for that row.
     */
    void refresh() {
        if (getParent() == null) return;
        boolean inSearch = search != null && search.hasFocus() || finding();
        pills(); // one may show or hide with what's loaded, and hand the highlight on to a row
        boolean inChips = hasChipFocus();
        Row on = !inSearch && !inChips && focus >= 0 && focus < rows.size() ? rows.get(focus) : null;
        refill(focus, on == null ? null : now -> {
            int at = find(now, on::sameChoice, focus);
            if (at < 0) ok.reset();
            return at < 0 ? focus : at;
        }, false, !(inSearch || inChips));
        if (inSearch) (finding() ? find.field : search).requestFocus();
        else if (lent && !rows.isEmpty()) {
            lent = false;
            setFocus(0);
        } else if (inChips && hasChipFocus()) focusChip(chipFocus);
    }

    /** As {@link #refresh}, for a list that gets its first rows later: a highlight still on the first row stays at the top, whatever comes there. */
    void refreshAtTop() {
        if (getParent() == null) return;
        if (focus > 0 || rows.isEmpty() || hasChipFocus() || finding() || search != null && search.hasFocus()) {
            refresh();
            return;
        }
        Row on = rows.get(0);
        turn(null);
        if (rows.isEmpty() || !rows.get(0).sameChoice(on)) ok.reset(); // an OK that is down was meant for the other row
    }

    static Sheet current(Activity a) {
        ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null) return null;
        for (int i = content.getChildCount() - 1; i >= 0; i--) {
            if (content.getChildAt(i) instanceof Sheet) return (Sheet) content.getChildAt(i);
        }
        return null;
    }

    static boolean isOpen(Activity a) {
        return current(a) != null;
    }

    static void close(Activity a) {
        Sheet s = current(a);
        if (s != null) s.dismiss();
    }

    /** What had focus when the menu opened: focus goes back there when it closes (if it's still on screen). */
    private final FocusHold.Spot from = new FocusHold.Spot();

    /** A menu opened from the menu {@code open} goes back where that one would; with none open, to {@code focus} (what has the highlight). */
    private void comeFrom(Sheet open, View focus) {
        if (open == null) {
            from.note(focus);
            return;
        }
        from.copy(open.from);
    }

    /**
     * Where the highlight goes as the menu closes, also when the screen drew its tiles again under the menu (Home
     * after a check of who's live, which comes right after a stream is left); null: nowhere. Without this the highlight went to the screen's first view (a filter pill), and
     * the next OK opened that instead of the tile (owner, 2026-12-22).
     */
    private View origin() {
        return from.now(a.findViewById(android.R.id.content), this);
    }

    /**
     * The screen redrew {@code in} under its menu: when what had focus there is gone, the same one drawn again (by its
     * tag) gets it as the menu closes, or {@code otherwise} when that's gone too.
     */
    static void returnTo(Activity a, View in, View otherwise) {
        Sheet s = current(a);
        if (s == null || FocusHold.onScreen(s.from.view)) return;
        Object tag = s.from.view == null ? null : s.from.view.getTag();
        View again = tag == null ? null : in.findViewWithTag(tag);
        s.from.note(again != null ? again : otherwise);
    }

    /** The same where the caller knows the new view (its tag is only its place in a list, another one's by now). */
    static void returnTo(Activity a, View again) {
        Sheet s = current(a);
        if (s != null && !FocusHold.onScreen(s.from.view)) s.from.note(again);
    }

    void dismiss() {
        if (getParent() == null) return;
        if (hasFocus()) {
            // The focus goes back before the menu goes: taken away with it, it would land on the screen's first view on
            // the way (Home scrolls to its top and the tile the menu came from ends up at the edge).
            View to = origin();
            boolean back = to != null && to.requestFocus();
            if (!back) {
                View content = a.findViewById(android.R.id.content);
                if (content != null) content.requestFocus();
            }
        }
        ((ViewGroup) getParent()).removeView(this);
        if (onClose != null) onClose.run();
    }

    private void refill(int focusIndex, boolean allowDismiss, boolean moveFocus) {
        refill(focusIndex, null, allowDismiss, moveFocus);
    }

    /**
     * For each row {@code now}, which of the rows on screen ({@code was}) shows it already and stays, in order; -1: it is
     * drawn. A row that came in or went leaves the ones around it alone, so the shorter way to the next one that stays
     * is taken: past rows that went, or past new ones.
     */
    static int[] keeps(List<Row> was, List<Row> now) {
        int[] out = new int[now.size()];
        int o = 0;
        for (int n = 0; n < out.length; n++) {
            out[n] = -1;
            if (o >= was.size()) continue;
            Row old = was.get(o), row = now.get(n);
            int gone = ahead(was, o, row), came = gone == 0 ? -1 : ahead(now, n, old);
            if (gone >= 0 && (came < 0 || gone <= came)) {
                out[n] = o + gone;
                o += gone + 1;
            } else if (came < 0) o++; // neither stays: one in the other's place
        }
        return out;
    }

    /** How far on from {@code from} a row that looks like {@code r} is; -1: none. */
    private static int ahead(List<Row> rows, int from, Row r) {
        for (int i = from; i < rows.size(); i++) if (rows.get(i).sameView(r)) return i - from;
        return -1;
    }

    /** {@code place}: finds the row to be on afterwards among the new ones; null: {@code focusIndex}. */
    private void refill(int focusIndex, java.util.function.ToIntFunction<List<Row>> place, boolean allowDismiss, boolean moveFocus) {
        rows.clear();
        source.fill(rows);
        syncTabs();
        List<View> views = new ArrayList<>();
        List<Row> was = new ArrayList<>();
        for (int i = 0; i < list.getChildCount(); i++) {
            views.add(list.getChildAt(i));
            was.add((Row) list.getChildAt(i).getTag());
        }
        int[] keeps = keeps(was, rows);
        // The new rows go in first, so the focus has somewhere to go; then the old ones that don't stay come out.
        for (int i = 0, o = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (keeps[i] >= 0) {
                views.get(keeps[i]).setTag(r);
                o = keeps[i] + 1;
                continue;
            }
            View view = rowView(r);
            view.setTag(r);
            list.addView(view, o < views.size() ? list.indexOfChild(views.get(o)) : list.getChildCount(), rowParams(a));
        }
        for (int k : keeps) if (k >= 0) views.set(k, null); // these stay
        for (View old : views) if (old != null) removeRow(old, list.getChildAt(list.indexOfChild(old) - 1));
        if (rows.isEmpty()) {
            focus = 0; // what comes is another list: from its top, not from where the last one was left
            if (allowDismiss && search == null && chipViews.isEmpty()) dismiss();
            else if (moveFocus && !chipViews.isEmpty()) waitOnPill();
            else if (moveFocus && search != null) search.requestFocus();
            return;
        }
        int idx = Math.max(0, Math.min(place == null ? focusIndex : place.applyAsInt(rows), rows.size() - 1));
        if (moveFocus) setFocus(idx);
        else focus = idx;
        if (moveFocus && focus != focusIndex) intoSight(); // its row moved: a view that has the focus already doesn't scroll by itself
    }

    /** Scrolls until the highlighted row shows whole, once the rows have their final heights: a text that wraps late pushes it down. */
    private void intoSight() {
        View on = list.getChildAt(focus);
        if (on != null) androidx.core.view.OneShotPreDrawListener.add(on, () -> on.requestRectangleOnScreen(new android.graphics.Rect(0, 0, on.getWidth(), on.getHeight()), true));
    }

    /**
     * Takes a row out. When it has the focus, {@code instead} (or else the panel) takes it first: a focused view taken
     * away hands the focus to the screen underneath on the way, which scrolls and animates there.
     */
    private void removeRow(View old, View instead) {
        if (old.hasFocus() && (instead == null || !instead.requestFocus())) requestFocus();
        list.removeView(old);
    }

    static LinearLayout.LayoutParams rowParams(Activity a) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(a, 2);
        return lp;
    }

    private View rowView(Row r) {
        if (r.heading) {
            TextView h = Ui.caps(a, r.title);
            h.setPadding(Ui.dp(a, 14), Ui.dp(a, 10), 0, Ui.dp(a, 4)); // in line with the rows' icons
            h.setFocusable(false);
            return h;
        }
        LinearLayout row = r.picture != null ? stream(a, r) : option(a, r);
        row.setOnClickListener(v -> choose(list.indexOfChild(v)));
        if (r.hold != null) row.setOnLongClickListener(v -> {
            hold(list.indexOfChild(v));
            return true;
        });
        return row;
    }

    /** How many lines a row's description may take: two for each of its parts, each on a line of its own. */
    static int linesFor(String value) {
        return 2 * value.split("\n").length;
    }

    private static LinearLayout stream(Activity a, Row r) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(a, 12), Ui.dp(a, 8), Ui.dp(a, 14), Ui.dp(a, 8));
        row.setBackground(Ui.optionBg(a));
        row.setFocusable(true);
        if (r.wide) {
            FrameLayout frame = Ui.tileFrame(a);
            ImageView shot = Ui.tilePicture(a);
            frame.addView(shot, new FrameLayout.LayoutParams(-1, -1));
            if (!r.picture.isEmpty()) r.images.load(r.picture, shot, Ui.dp(a, 80));
            row.addView(frame, new LinearLayout.LayoutParams(Ui.dp(a, 80), Ui.dp(a, 45)));
        } else row.addView(Ui.avatarOn(a, r.images, r.title, r.picture, 38, r.service, r.live)); // on now: the red ring, as everywhere
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView name = Ui.rawText(a, r.title, Sp.TEXT, Ui.TEXT, true);
        Ui.scrollWhenFocused(name);
        words.addView(name);
        if (r.value != null && !r.value.isEmpty()) {
            TextView title = Ui.rawText(a, r.value, Sp.SMALL, Ui.MUTED, false);
            Ui.scrollWhenFocused(title);
            words.addView(title);
        }
        row.setOnFocusChangeListener(Ui.scrollsLines(row));
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        wide.setMarginStart(Ui.dp(a, 10));
        row.addView(words, wide);
        if (r.viewers > 0) {
            View eye = Ui.icon(a, Icons.SHOW, 16, Ui.TEXT); // white with a gray number, as on Home's tiles (owner, 2027-01-01)
            LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(Ui.dp(a, 16), Ui.dp(a, 16));
            at.setMarginStart(Ui.dp(a, 10));
            row.addView(eye, at);
            TextView n = Ui.rawText(a, Ui.count(r.viewers), Sp.SMALL, Ui.MUTED, true);
            n.setContentDescription(I18n.f("%s watching", Ui.count(r.viewers)));
            n.setPaddingRelative(Ui.dp(a, 4), 0, 0, 0);
            row.addView(n);
        }
        if (r.opens) row.addView(arrow(a));
        return row;
    }

    /** At the end of a row that opens something. */
    private static TextView arrow(Activity a) {
        TextView arrow = Ui.rawText(a, "›", Sp.TEXT, Ui.MUTED, true); // as in Settings
        arrow.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        arrow.setPaddingRelative(Ui.dp(a, 8), 0, 0, 0);
        return arrow;
    }

    /** The row as it is drawn, without what OK does: the Groups screen shows its groups with it too. */
    static LinearLayout option(Activity a, Row r) {
        LinearLayout row = new LinearLayout(a);
        LinearLayout in = row; // what the row says, under each other
        if (r.opens) {
            row.setGravity(Gravity.CENTER_VERTICAL);
            in = new LinearLayout(a);
            row.addView(in, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(arrow(a));
        }
        in.setOrientation(LinearLayout.VERTICAL);
        int name = r.large ? Sp.NAME : Sp.TEXT, small = r.large ? Sp.TEXT : Sp.SMALL, above = Ui.dp(a, r.large ? 14 : 8);
        row.setPadding(Ui.dp(a, 14), above, Ui.dp(a, 14), above);
        if (r.large) { // as tall without pictures (an empty group, New group) as with them
            row.setMinimumHeight(Ui.dp(a, 34) + 2 * above);
            row.setGravity(Gravity.CENTER_VERTICAL);
        }
        row.setBackground(Ui.optionBg(a));
        row.setFocusable(true);
        TextView t = Ui.rawText(a, "", name, Ui.TEXT, true);
        String title = r.raw ? r.title : I18n.t(r.title);
        t.setText(r.iconFirst ? unticked(title) : iconSlot(title));
        if (!r.wraps) Ui.scrollWhenFocused(t); // a name too long for the menu goes by while its row is highlighted (owner, 2026-12-31)
        row.setOnFocusChangeListener(Ui.scrollsLines(row));
        View said = t;
        if (r.iconFirst) {
            LinearLayout top = new LinearLayout(a);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(ticked(title) ? Ui.icon(a, Icons.DONE, 18, Ui.TEXT) : new View(a), new LinearLayout.LayoutParams(Ui.dp(a, 24), Ui.dp(a, 18)));
            top.addView(r.service != null ? Ui.serviceIcon(a, r.service) : Ui.icon(a, r.icon != null ? r.icon : Icons.TV, 20, r.tint != 0 ? r.tint : Ui.TEXT),
                    new LinearLayout.LayoutParams(Ui.dp(a, 20), Ui.dp(a, 20)));
            LinearLayout.LayoutParams rest = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            rest.setMarginStart(Ui.dp(a, 10));
            top.addView(t, rest);
            said = top;
        } else if (r.service != null) {
            LinearLayout top = new LinearLayout(a);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (r.live) {
                View dot = Ui.liveIcon(a);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(a, 14), Ui.dp(a, 14));
                dlp.leftMargin = Ui.dp(a, 8);
                top.addView(dot, dlp);
            }
            View svc = Ui.serviceIcon(a, r.service);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(a, 20), Ui.dp(a, 20));
            slp.leftMargin = Ui.dp(a, 6);
            top.addView(svc, slp);
            said = top;
        }
        in.addView(said);
        boolean about = r.about != null && !r.about.isEmpty();
        if (about) in.addView(Ui.text(a, r.about, Sp.SMALL, Ui.MUTED, false));
        if (r.value != null && !r.value.isEmpty()) {
            TextView v = r.rawValue ? Ui.rawText(a, r.value, small, Ui.MUTED, true) : Ui.value(a, r.value, small);
            v.setMaxLines(linesFor(r.value));
            v.setEllipsize(TextUtils.TruncateAt.END);
            View set = v;
            if (r.swatch != 0 || r.faces != null) {
                LinearLayout both = new LinearLayout(a);
                both.setGravity(Gravity.CENTER_VERTICAL);
                both.addView(r.faces != null ? Ui.faces(a, r.images, r.faces, r.large ? 34 : 24) : Ui.swatch(a, r.swatch, 12, 6));
                both.addView(v);
                set = both;
            }
            if (about || said != t) { // a line of its own under what is there, and under the words, not under an icon in front of them
                if (!about && !r.iconFirst) set.setPaddingRelative(wordsAt(t), 0, 0, 0);
                in.addView(set);
            } else {
                in.removeView(t);
                in.addView(new Line(a, t, set, r.value.indexOf('\n') < 0));
            }
        }
        if (r.off != null) for (int i = 0; i < row.getChildCount(); i++) row.getChildAt(i).setAlpha(0.4f);
        return row;
    }

    /**
     * A row's words with what it is set to: at the right on the same line where that is short, else under the words
     * (a sentence that says what the row does). Measured, so it holds in every language and width.
     */
    private static final class Line extends ViewGroup {
        private final TextView words;
        private final View value;
        private final boolean oneLine;
        private boolean beside;

        Line(Activity a, TextView words, View value, boolean oneLine) {
            super(a);
            this.words = words;
            this.value = value;
            this.oneLine = oneLine;
            addView(words);
            addView(value);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec), free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            words.measure(free, free);
            value.measure(free, free);
            beside = oneLine && beside(words.getMeasuredWidth(), value.getMeasuredWidth(), Ui.dp(getContext(), 12), width);
            if (!beside) {
                words.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), free);
                value.measure(MeasureSpec.makeMeasureSpec(width - indent(), MeasureSpec.AT_MOST), free);
            }
            int a = words.getMeasuredHeight(), b = value.getMeasuredHeight();
            setMeasuredDimension(width, beside ? Math.max(a, b) : a + b);
        }

        /** Where the words start after their icon: what goes under them starts there too. */
        private int indent() {
            return wordsAt(words);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = words.getMeasuredWidth(), h = words.getMeasuredHeight(), vw = value.getMeasuredWidth(), vh = value.getMeasuredHeight();
            if (beside) {
                words.layout(0, (b - t - h) / 2, w, (b - t - h) / 2 + h);
                value.layout(r - l - vw, (b - t - vh) / 2, r - l, (b - t - vh) / 2 + vh);
            } else {
                int in = indent();
                words.layout(0, 0, w, h);
                value.layout(in, h, in + vw, h + vh);
            }
        }
    }

    /** Whether a value goes beside its words: it takes less than half the row, and both fit with a gap between them. */
    static boolean beside(int words, int value, int gap, int width) {
        return value < width / 2 && words + gap + value <= width;
    }

    private void setFocus(int i) {
        if (i >= 0 && i < rows.size() && rows.get(i).heading) {
            int j = i;
            while (j < rows.size() && rows.get(j).heading) j++;
            if (j >= rows.size()) {
                j = i;
                while (j >= 0 && rows.get(j).heading) j--;
            }
            if (j < 0) return;
            i = j;
        }
        focus = i;
        View v = list.getChildAt(i);
        if (v != null) v.requestFocus();
        if (more != null && i >= rows.size() - NEARS) scroll.post(more);
        // The section title above the first row of a section scrolls into view with it, unless the highlight has gone on
        // to another row by then: a menu coming back opens on its first row, then goes to the one it was left from.
        int at = i;
        if (i > 0 && rows.get(i - 1).heading) {
            View h = list.getChildAt(i - 1);
            if (h != null) scroll.post(() -> {
                if (focus == at && h.getTop() < scroll.getScrollY()) scroll.smoothScrollTo(0, h.getTop());
            });
        }
    }

    /** True when no selectable row sits above {@code focus} (a leading heading doesn't block ▲ to the search box or chips). */
    static boolean atFirstRow(List<Row> rows, int focus) {
        for (int i = Math.min(focus, rows.size()) - 1; i >= 0; i--) {
            if (!rows.get(i).heading) return false;
        }
        return true;
    }

    /** Up (-1) or down (+1) to the next row that can be chosen. */
    private void step(int dir) {
        int j = focus + dir;
        while (j >= 0 && j < rows.size() && rows.get(j).heading) j += dir;
        if (j >= 0 && j < rows.size()) setFocus(j);
        else if (dir < 0) scroll.smoothScrollTo(0, 0);
    }

    private void choose(int i) {
        if (i < 0 || i >= rows.size() || rows.get(i).heading) return;
        Row r = rows.get(i);
        if (r.off != null) {
            Ui.notice(a, I18n.t(r.off));
            return;
        }
        if (r.keepOpen) {
            inPlace(i, r, r.action);
        } else {
            openFrom(r, r.action);
        }
    }

    private void hold(int i) {
        if (i < 0 || i >= rows.size() || rows.get(i).hold == null) return;
        Row r = rows.get(i);
        if (r.holdStays) inPlace(i, r, r.hold);
        else openFrom(r, r.hold);
    }

    /** What a row does while the menu stays: then only the rows that say something else are drawn again. */
    private void inPlace(int i, Row r, Runnable action) {
        turned = false;
        action.run();
        if (getParent() != null && !turned) refill(i, now -> returnIndex(now, r.title, i), true, true); // the row that was pressed, wherever it is now
    }

    private void openFrom(Row row, Runnable action) {
        dismiss();
        action.run();
        if (returnToRow == null) return;
        Sheet child = current(a);
        if (child == null || child == this || child.popup || child.returnToRow != null) return;
        Runnable back = parentAction(returnToRow, row.title, child.onBack);
        if (back != child.onBack) child.options().onBack(back);
    }

    /** Call first from Activity.dispatchKeyEvent; true when the panel used the key. */
    static boolean key(Activity a, KeyEvent e) {
        Sheet s = current(a);
        if (s == null) return false;
        int k = Press.OnTile.isOk(e.getKeyCode()) ? KeyEvent.KEYCODE_DPAD_CENTER : e.getKeyCode(); // a keyboard's Enter and Space press here as they do on tiles
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (down) s.lent = false;
        if (s.popup) {
            if (k == KeyEvent.KEYCODE_BACK) {
                if (down && e.getRepeatCount() == 0) s.back();
            } else if (k == KeyEvent.KEYCODE_DPAD_CENTER) {
                // On release, so the menu it goes back to doesn't get this press too.
                if (s.ok.released(e)) s.back();
            } else if (k == KeyEvent.KEYCODE_MENU && down && e.getRepeatCount() == 0) s.dismiss();
            return true;
        }
        if (s.search != null && s.search.hasFocus()) {
            // Typing in the search box: Down goes to chips or results; Back closes; the rest is the box's.
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (down) {
                    if (!s.chipViews.isEmpty()) s.focusChip(s.defaultChip());
                    else if (!s.rows.isEmpty()) s.setFocus(0);
                }
                return true;
            }
            if (k == KeyEvent.KEYCODE_BACK) {
                if (down && e.getRepeatCount() == 0) {
                    if (Ui.keyboardShowing(a)) Ui.hideKeyboard(s.search);
                    else s.back();
                }
                return true;
            }
            if (k == KeyEvent.KEYCODE_MENU) {
                if (down && e.getRepeatCount() == 0) {
                    Ui.hideKeyboard(s.search);
                    s.dismiss();
                }
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
            a.getWindow().superDispatchKeyEvent(e); // OK opens the keyboard, typing goes in the box
            return true;
        }
        if (s.finding()) {
            // Typing in a pill's box: ▼ and Back go on to the rows and ▶ to the next pill, which closes it; the rest is the box's.
            boolean first = down && e.getRepeatCount() == 0;
            if (down && (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_RIGHT)) s.searchNow();
            switch (k) {
                case KeyEvent.KEYCODE_BACK:
                    if (!first) return true;
                    if (Ui.keyboardShowing(a)) Ui.hideKeyboard(s.find.field);
                    else if (!s.rows.isEmpty()) s.setFocus(0);
                    else s.back();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    if (!first) return true;
                    Ui.hideKeyboard(s.find.field);
                    s.dismiss();
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (down && !s.rows.isEmpty()) s.setFocus(0);
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (down && s.nextChip(0) >= 0) s.focusChip(s.nextChip(0));
                    return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    return true;
                default:
                    a.getWindow().superDispatchKeyEvent(e);
                    return true;
            }
        }
        if (s.hasChipFocus()) {
            switch (k) {
                case KeyEvent.KEYCODE_BACK:
                    if (down && e.getRepeatCount() == 0) s.back();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    if (down && e.getRepeatCount() == 0) s.dismiss();
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    if (down) s.focusChip(chipToward(s.chipsVisible(), s.chipFocus, -1));
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (down && s.nextChip(s.chipFocus) >= 0) s.focusChip(s.nextChip(s.chipFocus));
                    else if (down && e.getRepeatCount() == 0 && s.rows.isEmpty() && s.tabBar != null) s.turnTab(s.tabAt.getAsInt() + 1); // no row to turn from while a list loads
                    return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                    if (down && s.search != null) s.search.requestFocus();
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (down && !s.rows.isEmpty()) s.setFocus(0);
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                    if (s.ok.released(e)) s.selectChip(s.chipFocus);
                    return true;
                default:
                    return true;
            }
        }
        if (k == KeyEvent.KEYCODE_DPAD_UP && atFirstRow(s.rows, s.focus) && (!s.chipViews.isEmpty() || s.search != null)) {
            if (down) {
                if (!s.chipViews.isEmpty()) s.focusChip(s.defaultChip());
                else s.search.requestFocus();
            }
            return true;
        }
        switch (k) {
            case KeyEvent.KEYCODE_BACK:
                if (down && e.getRepeatCount() == 0) s.back();
                return true;
            case KeyEvent.KEYCODE_MENU:
                if (down && e.getRepeatCount() == 0) s.dismiss();
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down && !s.scrollNote(-1)) s.step(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down && !s.scrollNote(1)) s.step(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down && e.getRepeatCount() == 0 && s.tabBar != null) s.turnTab(s.tabAt.getAsInt() + (k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1));
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
                // Act on release, so the press that opened the panel (a long press) doesn't also choose.
                // Held down (on a row that has a hold action): that instead, once, without waiting for the release.
                if (s.focus < s.rows.size() && s.rows.get(s.focus).hold != null && s.ok.held(e)) {
                    s.hold(s.focus);
                    return true;
                }
                if (s.ok.released(e)) s.choose(s.focus);
                return true;
            default:
                return true; // nothing underneath reacts while the panel is open
        }
    }

    /** OK chooses on its release, and only for a press that began in this panel. */
    private final Press ok = new Press();

    /** What goes before a choice's words: a tick on the one picked now, the same room on the others. */
    static String tick(boolean picked) {
        return picked ? "✓  " : "     ";
    }

    /** What goes before the words of something that can be in or out (a group's channel, its category): a ticked box or an empty one. */
    static String box(boolean in) {
        return in ? "☑  " : "☐  ";
    }

    /** Whether a choice is the one picked now. */
    static boolean ticked(String title) {
        return title.startsWith("✓");
    }

    /** A choice's words, without the tick or the room kept for it. */
    static String unticked(String title) {
        return title.substring(ticked(title) ? 1 : 0).trim();
    }

    /** Where a row title's leading icon ends (at its two-space gap), or -1 when the title has none. */
    static int iconEnd(String title) {
        if (title == null) return -1;
        int cut = title.indexOf("  ");
        if (cut <= 0 || cut > 12) return -1;
        for (int i = 0; i < cut; i++) if (Character.isLetterOrDigit(title.charAt(i))) return -1;
        return cut;
    }

    /** How wide the gap after an icon is drawn so the words start one slot (1.3 em) past the row's edge. */
    static float gapWidth(float textSize, float iconWidth, float gapWidth) {
        return Math.max(0f, textSize * 1.3f - iconWidth) + gapWidth;
    }

    /** How far in a row's words start after the icon in front of them, px: what is under them starts there too. */
    private static int wordsAt(TextView words) {
        int from = wordsFrom(words.getText().toString());
        return from == 0 ? 0 : Math.round(android.text.Layout.getDesiredWidth(words.getText(), 0, from, words.getPaint()));
    }

    /** Where a row title's own words start: after its icon, or the room kept for a tick; 0: right away. */
    static int wordsFrom(String title) {
        int cut = iconEnd(title);
        return title.startsWith(tick(false)) ? tick(false).length() : cut < 0 ? 0 : cut + 2;
    }

    /** The title with its icon drawn ({@link Icons}) in a fixed-width slot (empty for one that isn't ticked), so every row's words line up whatever the icon's width. */
    static CharSequence iconSlot(String title) {
        int words = wordsFrom(title), cut = Math.max(0, iconEnd(title));
        if (words == 0) return title;
        android.text.SpannableString s = new android.text.SpannableString(title);
        boolean drawn = Icons.of(title.substring(0, cut)) != null;
        if (drawn) Icons.draw(s, 0, cut);
        s.setSpan(new android.text.style.ReplacementSpan() {
            @Override public int getSize(android.graphics.Paint p, CharSequence text, int start, int end, android.graphics.Paint.FontMetricsInt fm) {
                if (fm != null) p.getFontMetricsInt(fm);
                return Math.round(gapWidth(p.getTextSize(), drawn ? Icons.InText.width(p) : p.measureText(text, 0, cut), p.measureText("  ")));
            }
            @Override public void draw(android.graphics.Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, android.graphics.Paint p) { }
        }, cut, words, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }
}

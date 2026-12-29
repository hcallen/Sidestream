package app.rewind;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Settings in two panes: sections on the left, the chosen section's settings on the right.
 * ▲▼ choose · ▶ into the settings · OK change · ◀ back to the sections · Back closes.
 * While the highlight is in the settings, the section list is a rail of icons, like the main menu beside it; a long
 * section (Chat) lists pages, one per group of its settings (owner, 2026-12-25).
 */
public class SettingsActivity extends Activity implements Screens.Told {
    static final String EXTRA_SECTION = "section", EXTRA_PAGE = "page", EXTRA_PAGE_ROW = "pageRow", EXTRA_SUB = "sub", EXTRA_SUB_ROW = "subRow";

    static final String LANGUAGE = "language", SERVICES = "services", HOME = "home", WATCHING = "watching", LIVE = "live", CHAT = "chat",
            CHANNELS = "channels", ADD_CATEGORIES = "addcategories", TWITCH = "twitch", BACKUP = "backup", HISTORY = "history", WEBSITE = "website", ABOUT = "about";
    /** {id, icon (an {@link Icons} path), name}: the TV's Settings list, in order (the phone & computer page lists the same, but for {@link #tvOnly}). */
    static final String[][] SECTIONS = {
            {CHANNELS, Icons.ADD_PERSON, "Add channels"},
            {ADD_CATEGORIES, Icons.GRID, "Add categories"},
            {LANGUAGE, Icons.LANGUAGE, "Language"},
            {SERVICES, Icons.TV, "Services"},
            {HOME, Icons.HOME, "Home screen"},
            {WATCHING, Icons.PLAY, "Watching"},
            {LIVE, Icons.LIVE, "Live streams"},
            {CHAT, Icons.CHAT, "Chat"},
            {TWITCH, Icons.KEY, "Twitch"},
            {BACKUP, Icons.BACKUP, "Backup & sync"},
            {HISTORY, Icons.HISTORY, "History & storage"},
            {WEBSITE, Icons.PHONE, "Companion website"},
            {ABOUT, Icons.INFO, "About & updates"},
    };

    /** A section the phone & computer page doesn't have: who may use that page is said on the TV alone (owner, 2026-12-29). */
    static boolean tvOnly(String id) {
        return WEBSITE.equals(id);
    }

    /** The sections that add what's followed, first in the list and set apart from the settings below them (owner, 2026-12-24). */
    static boolean adds(String id) {
        return CHANNELS.equals(id) || ADD_CATEGORIES.equals(id);
    }

    /** How many of these sections are set apart at the top: the ones that add ({@link #adds}), when settings follow them. */
    static int setApart(String[][] sections) {
        int n = 0;
        while (n < sections.length && adds(sections[n][0])) n++;
        return n < sections.length ? n : 0;
    }

    /**
     * Whether a section can do anything with the services shown, on the TV and the page alike: Add categories where
     * one can be found by name (Kick, Twitch), Following's Categories there too or while any is followed (to unfollow
     * it), the clean-up where a service says when a channel last streamed.
     */
    static boolean sectionOffered(String id, boolean anyCategories) {
        if (ADD_CATEGORIES.equals(id)) return SettingGates.offered("addCategories");
        if (CATEGORIES.equals(id)) return anyCategories || SettingGates.offered("addCategories");
        if (CLEANUP.equals(id)) return SettingGates.offered("findInactive");
        return true;
    }

    /** The ones of these sections that are offered ({@link #sectionOffered}), in their order. */
    static String[][] offered(String[][] sections, boolean anyCategories) {
        List<String[]> out = new ArrayList<>();
        for (String[] sec : sections) if (sectionOffered(sec[0], anyCategories)) out.add(sec);
        return out.toArray(new String[0][]);
    }

    static final String FOLLOWED = "followed", CATEGORIES = "categories", CLEANUP = "cleanup";
    /** The Following screen's own list ({@link FollowingActivity}): the same layout with the follows in place of the settings. */
    static final String[][] FOLLOWING = {
            {FOLLOWED, Icons.STAR, "Channels"},
            {CATEGORIES, Icons.GRID, "Categories"},
            {CLEANUP, Icons.DELETE, "Clean up"},
    };

    /** This screen's sections, {id, icon, name}. */
    String[][] sections() {
        return offered(SECTIONS, false);
    }

    /** The screen's own icon and name, over its sections, and what its keys do. */
    String[] heading() {
        return new String[]{Icons.SETTINGS, "Settings", "OK  change  ·  ◀ ▶  switch sides"};
    }

    /** Opens Settings at a section (SERVICES, TWITCH, …). */
    static void open(Context c, String section) {
        Intent i = new Intent(c, SettingsActivity.class).putExtra(EXTRA_SECTION, section);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    /** Short reads of what's on the TV (saved stats, cache size) and TV sync; anything that waits on a service goes to {@link Workers}. */
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    Store store;
    private SideBar side;
    private LinearLayout nav, pane;
    private ScrollView paneScroll, navScroll;
    /** The section list's side of the screen: its heading, and under it the list ({@link #navScroll}). */
    private View navPanel;
    private String section;
    /** Where focus goes after the next rebuild of the settings (-1: the first one). */
    private int focusAfter = -1;
    private static boolean languageJustChanged;
    private int lastPaneIdx;
    private boolean started;
    /** True only while the user is actually navigating the left section list (never when a Sheet closes or pane rebuilds). */
    private boolean inNav = true;
    /** True while rebuilding the right pane so removing its focused row never switches sections on the left. */
    private boolean building;
    /** Twitch: show the client ID itself (off each time Settings opens). */
    private boolean showId;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Provider.init(this);
        Ui.fullScreenBg(this);
        store = new Store(this);
        String s = b != null ? b.getString(EXTRA_SECTION) : getIntent().getStringExtra(EXTRA_SECTION);
        section = sections()[0][0];
        for (String[] sec : sections()) if (sec[0].equals(s)) section = s; // one this screen doesn't have (any more) opens on its first
        if (b != null) page = b.getString(EXTRA_PAGE); // one that isn't offered (any more) falls back to the section's list
        if (b != null) pageRow = b.getInt(EXTRA_PAGE_ROW);
        if (b != null) sub = b.getString(EXTRA_SUB);
        if (b != null) subRow = b.getInt(EXTRA_SUB_ROW);

        LinearLayout root = new LinearLayout(this);

        // The sections: the same panel, heading and entries as Home's menu (SideBar), so the two menus match.
        LinearLayout left = SideBar.column(this);
        android.widget.ImageView gear = new android.widget.ImageView(this);
        gear.setImageDrawable(Icons.drawable(this, heading()[0], 28));
        gear.setImageTintList(ColorStateList.valueOf(Ui.ACCENT));
        gear.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        LinearLayout head = SideBar.header(this, gear, heading()[1]);
        left.addView(head);
        // The line about the keys takes one entry's row under the heading, so the sections stand on the same rows as
        // the main menu's entries beside them (its icons and these line up).
        navHint = Ui.keys(this, heading()[2], 13, Ui.MUTED, false);
        navHint.setGravity(Gravity.CENTER_VERTICAL);
        navHint.setPadding(Ui.dp(this, 14), 0, 0, 0);
        LinearLayout.LayoutParams hintRow = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, SideBar.ENTRY_DP));
        hintRow.bottomMargin = Ui.dp(this, SideBar.ENTRY_GAP_DP);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.addView(navHint, hintRow);
        navLabels.add(head.getChildAt(1));
        nav = new SectionList(this, setApart(sections()) - 1);
        nav.setOrientation(LinearLayout.VERTICAL);
        list.addView(nav);
        // A lighter panel than the main menu, so the section list stands apart from it. The heading stays where it is
        // and the list scrolls under it, by whole rows (SideBar.snapToRows).
        navScroll = SideBar.panel(this, list, Ui.SECTION_PANEL);
        int pitch = Ui.dp(this, SideBar.PITCH_DP);
        navScroll.addOnLayoutChangeListener((v, x0, y0, x1, y1, ox0, oy0, ox1, oy1) -> {
            if (y1 - y0 == oy1 - oy0) return;
            int under = (y1 - y0) % pitch; // room under the last section that puts the list's end on a whole row too
            v.post(() -> {
                if (list.getPaddingBottom() == under) return;
                list.setPadding(0, 0, 0, under);
                View open = nav.findViewWithTag(section); // scrolled to before the room was there: on its row now
                if (open != null && nav.indexOfChild(open) > 0) SideBar.snapToRows(navScroll, open);
            });
        });
        left.setPadding(left.getPaddingLeft(), left.getPaddingTop(), left.getPaddingRight(), 0);
        left.setBackgroundColor(Ui.SECTION_PANEL);
        left.addView(navScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        navPanel = left;
        root.addView(left, new LinearLayout.LayoutParams(Ui.dp(this, SideBar.OPEN_DP), ViewGroup.LayoutParams.MATCH_PARENT));

        paneScroll = new ScrollView(this);
        paneScroll.setVerticalScrollBarEnabled(false);
        paneScroll.setClipToPadding(false);
        paneScroll.setPadding(0, Ui.dp(this, 22), 0, Ui.dp(this, 32));
        pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        paneScroll.addView(pane);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        plp.leftMargin = Ui.dp(this, 36);
        plp.rightMargin = Ui.dp(this, 40);
        root.addView(paneScroll, plp);
        side = SideBar.secondary(this, this::build);
        side.makesRoom = true; // the sections stay whole beside the open main menu
        setContentView(side.wrap(root));

        for (String[] sec : sections()) {
            View item = navItem(sec[0], sec[1], sec[2]);
            nav.addView(item);
            navLabels.add(((ViewGroup) item).getChildAt(1));
        }
    }

    /**
     * The sections, one under the other. A thin line sets the ones that add apart from the settings (owner,
     * 2026-12-25: no empty row there). It is drawn in the room every row has under it, not a view of its own: the
     * list's places stay the sections', and every section stays on the main menu's rows.
     */
    private static final class SectionList extends LinearLayout {
        private final int lineUnder; // the place of the section the line is under; none below 0
        private final android.graphics.Paint line = new android.graphics.Paint();

        SectionList(Context c, int lineUnder) {
            super(c);
            this.lineUnder = lineUnder;
            line.setColor(Ui.RULE);
        }

        @Override protected void dispatchDraw(android.graphics.Canvas c) {
            super.dispatchDraw(c);
            View above = lineUnder < 0 ? null : getChildAt(lineUnder);
            if (above == null) return;
            int thick = Ui.dp(getContext(), RULE_DP), edge = Ui.dp(getContext(), SideBar.ENTRY_PAD_DP);
            int top = ruleTop(above.getBottom(), Ui.dp(getContext(), SideBar.ENTRY_GAP_DP), thick);
            // From the icons' left edge to the labels' end; on the rail, as wide as an icon.
            c.drawRect(edge, top, getWidth() - edge, top + thick, line);
        }
    }

    static final int RULE_DP = 1;

    /** Where the line starts, under a row that ends at {@code bottom}: in the middle of the room under it. */
    static int ruleTop(int bottom, int room, int thick) {
        return bottom + (room - thick) / 2;
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(EXTRA_SECTION, section); // back on the same section after the TV recreates the screen
        out.putString(EXTRA_PAGE, page);
        out.putInt(EXTRA_PAGE_ROW, pageRow); // Back from it lands on its row
        out.putString(EXTRA_SUB, sub);
        out.putInt(EXTRA_SUB_ROW, subRow);
    }

    @Override
    protected void onResume() {
        super.onResume();
        View f = getCurrentFocus();
        if (f != null && f.getTag() instanceof Integer) focusAfter = (Integer) f.getTag();
        boolean inPane = started && f != null && Ui.isInside(f, pane);
        // Back on the list of follows (from a channel's screen): its 200 rows stay, only what changed is touched.
        if (FOLLOWED.equals(section) && followCount != null && followCount.getParent() == pane) {
            if (!followsNow()) followCheck();
        } else build();
        if (!started && languageJustChanged) {
            // Reopened in the new language: stay on the Language row (the first row of Language).
            languageJustChanged = false;
            started = true;
            inNav = false;
            focusAfter = 0;
            focusPane();
        } else if (!started) {
            started = true;
            inNav = true;
            View n = nav.findViewWithTag(section);
            if (n != null) n.requestFocus();
        } else if (inPane || !inNav) focusPane();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }

    // ---------------- layout ----------------

    private View navItem(String id, String icon, String label) {
        View t = SideBar.entry(this, icon, label, Ui.CARD_FOCUS);
        t.setTag(id);
        t.setOnFocusChangeListener((v, has) -> {
            // The first section: back to the very top, so the heading shows again (as on Home's menu).
            if (has && nav.indexOfChild(v) == 0) SideBar.revealHeading(navScroll);
            else if (has) SideBar.snapToRows(navScroll, v);
            if (building) return;
            if (has && !inNav && !side.isOpen()) {
                // Focus fell onto the left list when a Sheet closed or a row rebuilt: stay in this section's right pane.
                main.post(() -> {
                    if (!inNav && !side.isOpen() && !Sheet.isOpen(this)) focusPane();
                });
                return;
            }
            if (has && !id.equals(section)) {
                section = id;
                page = null;
                focusAfter = -1;
                lastPaneIdx = 0;
                main.removeCallbacks(buildPane);
                paneStale = true;
                // One step: at once. A held ▲▼ passes sections by: only the one it stops on is built.
                if (held) main.postDelayed(buildPane, 150);
                else buildPane.run();
            }
            styleNav();
        });
        t.setOnClickListener(v -> {
            inNav = false;
            focusPane();
        });
        return t;
    }

    /** The open section is marked (a card, accent label) while you're in its settings; focus draws itself. Nothing is allocated per move. */
    private void styleNav() {
        for (int i = 0; i < nav.getChildCount(); i++) {
            View t = nav.getChildAt(i);
            t.setSelected(section.equals(t.getTag()));
        }
    }

    private boolean held, paneStale; // ▲▼ held down; the right side not yet built for the section shown as open
    private final Runnable buildPane = () -> {
        if (!paneStale) return;
        paneStale = false;
        build(true);
    };

    private void focusPane() {
        buildPane.run(); // ▶ or OK before a held key's section was built
        inNav = false;
        int want = focusAfter >= 0 ? focusAfter : lastPaneIdx;
        View v = pane.findViewWithTag(rowToFocus(want, idx));
        if (v == null) v = pane.findViewWithTag(0);
        focusAfter = -1;
        navOpen(false); // before the highlight moves: the rows are laid out once, at the width they keep
        if (v != null) {
            lastPaneIdx = v.getTag() instanceof Integer ? (Integer) v.getTag() : 0;
            v.requestFocus();
        }
        styleNav();
    }

    /** The row to highlight: the one wanted, or the last there is when it has gone (the last name on a list shown again). */
    static int rowToFocus(int want, int rows) {
        return Math.max(0, Math.min(want, rows - 1));
    }

    private void focusNav() {
        inNav = true;
        navOpen(true);
        View n = nav.findViewWithTag(section);
        if (n != null) n.requestFocus();
        styleNav();
    }

    /** The section list's heading and names: what goes while it is a rail of icons. */
    private final List<View> navLabels = new ArrayList<>();
    /** Its line about the keys: hidden in the rail, but its row stays, so the icons stay where they were. */
    private TextView navHint;
    private boolean navOpened = true;

    /**
     * The section list opened out with its names, or a rail of icons while the highlight is in a section's settings,
     * which get the room: as the main menu beside it does. Laid out again only when the side changes.
     */
    private void navOpen(boolean on) {
        if (navOpened == on) return;
        navOpened = on;
        navHint.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        SideBar.open(this, navPanel, navLabels, on);
    }

    /**
     * Chat's pages, {id, name, what is on it}: each group of its settings has a page of its own, listed by the
     * section. OK opens one; Back (or ◀) returns to the list, on the row it was opened from.
     */
    static final String[][] CHAT_PAGES = {
            {"show", "When to show", "Live chat and chat replay, on or off"},
            {"place", "Position & size", "Where chat sits, how wide it is and its text size"},
            {"look", "Appearance", "Badges, profile pictures and which messages show"},
            {"highlights", "Highlights", "Pinned messages, streamer mentions, removed messages and highlighted words: Show each and pick its color"},
            {"stats", "Chat stats", "Collect them, show the panel and how long to keep them"},
            {"statRows", "Stats to display", "Pick the rows the panel shows"},
            {"hidden", "Hidden chatters", "Usernames whose messages never show, by service"},
    };

    /** Whether a Chat page has anything on it: the stats rows while stats are collected, and they and the hidden chatters where a service shown has chat. */
    static boolean chatPageOffered(String id, boolean collectsStats, boolean chatServices) {
        if ("statRows".equals(id)) return collectsStats && chatServices;
        return !"hidden".equals(id) || chatServices;
    }

    /** What is said under each highlight's row on the Highlights page: what its menu's switch says, or for the words what the list does. */
    static String highlightNote(Highlight h) {
        switch (h) {
            case PINNED: return note(Store.PINNED_MESSAGES);
            case MENTION: return note("streamerMentions");
            case REMOVED: return note("removedMessages");
            default: return "Words that put a box around a message, by service, and the color of the box";
        }
    }

    /** {@code id}'s entry among {@code pages}; null: there's no such page. */
    static String[] pageOf(String[][] pages, String id) {
        for (String[] p : pages) if (p[0].equals(id)) return p;
        return null;
    }

    /** The page of the section that is open (null: the section's own list), and the row it was opened from. */
    private String page;
    private int pageRow;
    /** The menu open on that page (a highlight's, on Highlights: {@link Highlight#id}; null: the page's own list), and the row it was opened from. */
    private String sub;
    private int subRow;

    private void openPage(String id, int from) {
        page = id;
        pageRow = from;
        sub = null;
        focusAfter = 0;
        build(true);
        focusPane();
    }

    /** A menu of the page that is open: Back returns to the page, on the row it was opened from. */
    private void openSub(String id, int from) {
        sub = id;
        subRow = from;
        focusAfter = 0;
        build(true);
        focusPane();
    }

    /** Back one step: from a page's menu to the page, from a page to the section's list, each on the row it was opened from. */
    private void closePage() {
        if (sub != null) {
            sub = null;
            focusAfter = subRow;
        } else {
            page = null;
            focusAfter = pageRow;
        }
        build(true);
        focusPane();
    }

    /** Left (or Back) out of the settings: from a page's menu to the page, from a page to its section's list, from there to the sections. */
    private void leavePane() {
        if (page != null) closePage();
        else focusNav();
    }

    /**
     * What's typed in the settings' text boxes and not saved yet. The settings are drawn again after every change
     * (a switch flipped, a choice made), with new boxes: each shows what was typed, not what was last saved.
     */
    static final class Drafts {
        private final java.util.Map<String, String> saved = new java.util.HashMap<>(), typed = new java.util.HashMap<>();

        /** What a box shows when it's made: the text typed in it before, else what is saved. */
        String show(String key, String savedNow) {
            saved.put(key, savedNow);
            String t = typed.get(key);
            return t == null ? savedNow : t;
        }

        /** Before the boxes are thrown away: what this one holds, kept when it isn't just what was saved. */
        void keep(String key, String text) {
            if (text.equals(saved.get(key))) typed.remove(key);
            else typed.put(key, text);
        }

        /** Saved or sent: nothing typed is left over. */
        void done(String key) {
            typed.remove(key);
        }
    }

    private final Drafts drafts = new Drafts();
    /** The text boxes on screen now, by what they're for. */
    private final java.util.Map<String, EditText> boxes = new java.util.HashMap<>();

    /** A text box, looking the same wherever Settings has one; what's typed in it outlives a rebuild ({@link Drafts}). */
    private EditText textBox(String key, String hint, String saved) {
        EditText field = new EditText(this);
        field.setText(drafts.show(key, saved));
        field.setHint(I18n.t(hint));
        field.setHintTextColor(Ui.MUTED);
        field.setTextColor(Ui.TEXT);
        field.setSingleLine(true);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setBackground(Ui.fieldBg(this, Ui.CARD, 2));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        boxes.put(key, field);
        return field;
    }

    /** Asks before something is removed or cleared: {@code yes} does it, Keep it (or Back) leaves it. */
    private void confirm(String question, String yes, Runnable run) {
        confirm(question, yes, run, null);
    }

    /** {@code more}: rows under the two answers (what is about to go, to look at first). */
    private void confirm(String question, String yes, Runnable run, java.util.function.Consumer<List<Sheet.Row>> more) {
        Sheet.show(this, question, rows -> {
            rows.add(new Sheet.Row(yes, null, run, false));
            rows.add(new Sheet.Row("✕  Keep it", null, () -> {
            }, false));
            if (more != null) more.accept(rows);
        });
    }

    /** Rebuilds the right side for the chosen section. */
    private void build() {
        build(false);
    }

    private void build(boolean resetScroll) {
        boolean refocus = getCurrentFocus() != null && Ui.isInside(getCurrentFocus(), pane);
        int keep = focusAfter;
        building = true;
        try {
            for (java.util.Map.Entry<String, EditText> e : boxes.entrySet()) drafts.keep(e.getKey(), e.getValue().getText().toString());
            boxes.clear();
            pane.removeAllViews();
            idx = 0;
            switch (section) {
                case LANGUAGE: language(); break;
                case SERVICES: services(); break;
                case HOME: home(); break;
                case WATCHING: watching(); break;
                case LIVE: live(); break;
                case CHAT: chat(); break;
                case CHANNELS: channels(); break;
                case ADD_CATEGORIES: addCategories(); break;
                case CATEGORIES: categories(); break;
                case TWITCH: twitch(); break;
                case BACKUP: backup(); break;
                case HISTORY: history(); break;
                case WEBSITE: website(); break;
                case ABOUT: about(); break;
                case FOLLOWED: followed(); break;
                case CLEANUP: cleanUp(); break;
            }
            styleNav();
            if (refocus) {
                focusAfter = keep;
                focusPane();
            }
            if (resetScroll) paneScroll.scrollTo(0, 0);
        } finally {
            building = false;
            styleNav();
        }
    }

    /** Rebuild after a change, keeping focus on the setting that changed. */
    private void rebuild(int keepIdx) {
        lastPaneIdx = keepIdx;
        focusAfter = keepIdx;
        build(false);
        if (!inNav && !Sheet.isOpen(this)) {
            focusAfter = keepIdx;
            focusPane();
        }
    }

    private int idx;

    private void title(String t, String sub) {
        TextView h = Ui.title(this, t);
        pane.addView(h);
        if (sub != null) under(Ui.text(this, sub, 14, Ui.MUTED, false));
    }

    /** The line under a screen's title; made by the caller, so one that isn't put into the TV's language (a count, the version) can be given as it is. */
    private TextView under(TextView line) {
        line.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 6));
        pane.addView(line);
        return line;
    }

    private void group(String t) {
        TextView g = Ui.caps(this, t);
        g.setPadding(Ui.dp(this, 4), Ui.dp(this, 18), 0, Ui.dp(this, 6));
        pane.addView(g);
    }

    /** A setting: title and note on the left, its value on the right; OK runs it. */
    private View row(String label, String note, String value, Runnable run) {
        TextView small = note == null || note.isEmpty() ? null : Ui.text(this, note, 13, Ui.MUTED, false);
        if (small != null && note.contains("**")) small.setText(Ui.bold(I18n.t(note), false));
        return row(Ui.text(this, label, 17, Ui.TEXT, true), small, value, run);
    }

    /** The same with its name and the line under it as given: a channel's name isn't put into the TV's language. */
    private View row(View label, TextView note, String value, Runnable run) {
        final int my = idx++;
        LinearLayout r = new LinearLayout(this);
        r.setTag(my);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 12));
        r.setFocusable(true);
        r.setClickable(true);
        r.setBackground(Ui.rowBg(this));
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.addView(label);
        if (note != null) text.addView(note);
        r.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (value != null) {
            TextView v = Ui.text(this, value, 16, Ui.ACCENT, true);
            v.setPadding(Ui.dp(this, 16), 0, 0, 0);
            r.addView(v);
        }
        r.setOnFocusChangeListener((v, has) -> {
            if (has) {
                inNav = false;
                lastPaneIdx = my;
            }
        });
        r.setOnClickListener(x -> {
            inNav = false;
            lastPaneIdx = my;
            focusAfter = my;
            run.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 8);
        pane.addView(r, lp);
        return r;
    }

    private interface Setter {
        void set(boolean on);
    }

    /**
     * Each setting's name and description, shared by this screen and the phone & computer page so both say the same.
     * Switches read "on = it shows".
     */
    static final java.util.Map<String, String[]> TEXT = new java.util.HashMap<>();

    static {
        String chatAll = "Kick, Odysee, Twitch, Vaughn and YouTube chat";
        String[][] t = {
                {"watchTogether", "Watch together in Live now and groups", "Show a one-click multi-view card when 2+ followed channels are live"},
                {"lowMemory", "Low memory mode", "Use smaller thumbnails, a smaller picture cache and shorter video buffers"},
                {"autoRecover", "Recover frozen streams", "Retry a stalled player up to three times"},
                {"autoNext", "Play the next past stream", "When one ends"},
                {"captions", "Closed captions", "Subtitles on YouTube videos and streams, in your TV's language when there are some"},
                {"seekStep", "Seek step", "How far each tap of ◀ or ▶ jumps in a past stream"},
                {"maxQuality", "Highest quality", "For a single stream; lower it on a slow connection"},
                {"catchUp", "Catch-up speed", "How fast \"Catch up to live\" plays until you reach live"},
                {"alerts", "Pop-up when a channel you follow goes live", "A small card in the corner that says who just went live. While you're watching, press OK to switch to them or hold OK to add them beside your stream."},
                {"liveSort", "Order", "Which live streams come first"},
                {"liveEnd", "When a live stream ends", "Follow a Twitch raid to where the streamer sent their viewers, or go to the live channel you follow with the most viewers, after a 10-second countdown"},
                {"cacheMax", "Max cache size", "When it's full, the oldest saved files are deleted first"},
                {"liveRefreshInfo", "Show when it checks who's live", "On the home screen: when it last checked (top right), and a pop-up at the bottom while it checks"},
                {"liveCheck", "Check who's live", "How often Live now and live pop-ups look for channels going live"},
                {"liveChat", "Live chat", "Show chat on live streams; with chats merged in multi-view, each stream has its own choice"},
                {"chatReplay", "Chat replay on past streams", "Show synchronized chat replay on past streams (Kick, Twitch and YouTube); with chats merged in multi-view, each stream has its own choice"},
                {"hypeMap", "Hype map", "Past streams on Kick and YouTube: how busy chat was, drawn above the seek bar; its busiest moments are in the options (Hold OK)"},
                {"clipsShown", "Clips", "Past streams on Kick and Twitch: where people made clips, drawn under the seek bar; the clips are listed in the options (Hold OK)"},
                {"skipMuted", "Skip muted portions", "Twitch past streams: playing and seeking go past the portions muted for copyright; also in the options (Hold OK)"},
                {"replaysShown", "Most replayed", "YouTube: the parts people watch again most, drawn under the seek bar; also listed in the options (Hold OK)"},
                {"evenVolume", "Even volume", "Loud and quiet streams play at about the same volume; Stream health shows how much it turns them up or down"},
                {"chatPosition", "Chat position", "At a side, beside or over the video; or floating in a corner (half height). With several streams, always beside them"},
                {"chatWidth", "Chat width", "How wide the chat panel is (all services), and the chat column with several streams"},
                {"chatSize", "Chat text size", chatAll},
                {"chatBackground", "Chat background", "Behind chat over the video: black, or transparent so the video shows through"},
                {"chatBadges", "Show chat badges", "Moderator, VIP, subscriber and other badges before names · Kick, Twitch and Rumble chat, and YouTube chat replay"},
                {"chatAvatars", "Show profile pictures", "Chatters' pictures before their names · YouTube and Rumble chat"},
                {"streamerMentions", "Highlight streamer mentions", "A box around messages that @mention the streamer · all chats"},
                {"mentionColor", "Streamer mention color", "The color of the box around messages that @mention the streamer"},
                {Store.PINNED_MESSAGES, "Show pinned messages", "The message a streamer or moderator pinned stays at the top of chat, with a pin and a box around it · Kick, Odysee, Rumble and YouTube chat"},
                {"pinnedColor", "Pinned message color", "The color of the box around the pinned message"},
                {"wordColor", "Highlighted word color", "The color of the box around messages with a highlighted word"},
                {"removedColor", "Removed message color", "The color of the box around a message a moderator removed"},
                {"emoteOnly", "Show emote-only messages", "Messages with only emotes or emoji · Kick, Odysee, Twitch, Vaughn and YouTube chat"},
                {"showSupport", "Show support", "Subs, gifts, raids, Bits, Kicks, Super Chats, rants and tips · live chat, and Twitch and YouTube chat replay"},
                {"hiddenReplies", "Hide replies and mentions of hidden chatters", "Messages that answer or @mention a hidden chatter never show either"},
                {"bots", "Show bots & !commands", "Chat bots like Nightbot and StreamElements, and messages starting with ! · Kick, Odysee, Twitch, Vaughn and YouTube chat"},
                {"removedMessages", "Messages moderators remove", "Twitch chat: shown, they're dimmed and labelled Deleted, Timed out or Banned; highlighted, each has a box and stays bright"},
                {"chatStats", "Collect chat stats", "Counts chat in the background while it runs: messages, chatters, top emotes, moderator actions and more"},
                {"chatStatsShown", "Show chat stats", "A panel over the video, like Stream health; also in the chat menu (Hold OK)"},
                {"chatStatsPosition", "Chat stats position", "The corner it sits in: of the video, or of the screen with several streams (for the selected one); it moves aside to keep clear of the chat"},
                {"chatStatsKeep", "Keep chat stats history", "Saves each stream's chat stats when you leave it, to look at again in History & storage (or download as JSON from your phone)"},
                {"healthShown", "Show stream health", "A panel over the video: playing or buffering, the video's size and bitrate, buffer, delay and dropped frames; also in the options (Hold OK)"},
                {"healthPosition", "Stream health position", "The corner it sits in: of the video, or of the screen with several streams (for the selected one); with Chat stats in the same corner, it sits above it"},
                {"deviceShown", "Show device status", "A panel over the video: the TV's memory, CPU, network, storage and heat, shown once in multi-view too; also in the options (Hold OK)"},
                {"devicePosition", "Device status position", "The corner of the screen it sits in; with other panels in the same corner, it sits below them"},
                {"streamersOnly", "Only channels that have streamed live", "Adding and importing skip YouTube, Rumble and Odysee channels that never streamed live. Fewer channels make the check of who's live shorter"},
                {"importDays", "Last streamed within", "Adding and importing skip channels whose last live stream is older than this, on Kick and Twitch too"},
                {"inactiveDays", "Inactive after", "How long since a channel's last live stream before Find inactive channels lists it"},
                {"inactiveVideos", "Posted videos count too", "A channel that has posted a video in that time isn't listed as inactive, on YouTube, Rumble and Odysee"},
                {"findInactive", "Find inactive channels", "Checks when the channels you follow last streamed live, then asks before unfollowing any. Fewer channels make the check of who's live shorter"},
                {"reminder", "Watch-time reminder", "A pop-up once a day when you've watched that long"},
                {"autoUpdate", "Check for updates automatically", "Once a day when Sidestream opens"},
        };
        for (String[] r : t) TEXT.put(r[0], new String[]{r[1], r[2]});
    }

    /** The privacy notice, a point per line: here and on the phone & computer page. */
    static final String[] PRIVACY = {
            "Nothing is tracked. No ads, no analytics, no Sidestream servers.",
            "Ads you see come from the streaming services, inside their streams.",
            "Your follows, history, stats, settings and keys stay on this TV.",
            "The companion website is off until you turn it on, and only answers devices on this TV's network. If you require a code, only browsers where it was entered can use it.",
            "Sidestream only connects to BitChute, Kick, Odysee, Rumble, Twitch, Vaughn Live and YouTube; to 7TV, BetterTTV and FrankerFaceZ for emotes; and to GitHub for updates.",
            "Those services may keep their own records, like your IP address and what you watch.",
    };

    static String label(String id) {
        return TEXT.get(id)[0];
    }

    static String note(String id) {
        return TEXT.get(id)[1];
    }

    private View toggle(String label, String note, boolean value, Setter setter) {
        final int my = idx;
        return row(label, note, value ? "On ›" : "Off ›", () -> {
            setter.set(!value);
            rebuild(my);
        });
    }

    static String pastDaysLabel(int d) {
        return d == 0 ? I18n.t("Any age") : d == 1 ? I18n.t("Last day") : I18n.f("Last %d days", d);
    }

    /** A setting with a few choices: OK moves to the next one. */
    private void cycle(String label, String note, String value, Runnable next) {
        final int my = idx;
        row(label, note, value + " ›", () -> {
            next.run();
            rebuild(my);
        });
    }

    /** A setting with more than two choices: a sub-menu lists them all (current one ticked). */
    private void choose(String label, String note, String value, String[] names, int current, java.util.function.IntConsumer pick) {
        choose(label, note, value, names, null, current, pick);
    }

    /** With a picture before each choice ({@link Icons} paths, in the names' order). */
    private void choose(String label, String note, String value, String[] names, String[] icons, int current, java.util.function.IntConsumer pick) {
        final int my = idx;
        Choice choice = new Choice(current, pick, () -> rebuild(my));
        row(label, note, value + " ›", () -> Ui.choiceSheet(this, label.replaceAll("^[^\\p{L}]+", ""), names, icons, current, choice::select, choice::close));
    }

    /**
     * The colour of a highlight's box (where its service is shown): a list of the colours, a swatch before each. Always
     * there, also while that highlight is switched off (owner, 2026-12-28).
     */
    private void colorRow(Highlight h) {
        if (!SettingGates.offered(h.key)) return;
        final int my = idx;
        int now = store.highlightColor(h);
        Choice choice = new Choice(at(Highlight.COLORS, now), i -> store.setHighlightColor(h, Highlight.COLORS[i]), () -> rebuild(my));
        row(label(h.key), note(h.key), Highlight.colorName(now) + " ›", () -> Ui.colorSheet(this, h, now, choice::select, choice::close));
    }

    static final class Choice {
        private final int current;
        private final java.util.function.IntConsumer pick;
        private final Runnable refresh;
        private boolean changed;

        Choice(int current, java.util.function.IntConsumer pick, Runnable refresh) {
            this.current = current;
            this.pick = pick;
            this.refresh = refresh;
        }

        void select(int index) {
            if (index == current) return;
            changed = true;
            pick.accept(index);
        }

        void close() {
            // Sheet.dismiss already restores focus when nothing changed.
            if (changed) {
                changed = false;
                refresh.run();
            }
        }
    }

    static int at(int[] steps, int v) {
        for (int i = 0; i < steps.length; i++) if (steps[i] == v) return i;
        return -1;
    }

    static String[] names(int[] steps, java.util.function.IntFunction<String> name) {
        String[] out = new String[steps.length];
        for (int i = 0; i < steps.length; i++) out[i] = name.apply(steps[i]);
        return out;
    }

    private void link(String label, String note, Runnable run) {
        row(label, note, "›", run);
    }

    /** Something done on the companion website: opens its address, or how to turn it on while it's off. */
    private void onWebsite(String label, String note, String section) {
        link(label, WebAccess.words(note, WebAccess.HOW), () -> PhoneActivity.open(this, section, label));
    }

    // ---------------- sections ----------------

    private void language() {
        // The language of live lists isn't here: its pill in Search & browse and in the stream picker sets it (owner, 2026-12-24).
        title("Language", "The language of Sidestream's menus");
        String[] langNames = new String[I18n.CODES.length];
        for (int k = 0; k < langNames.length; k++) langNames[k] = I18n.name(I18n.CODES[k]);
        choose("Menu language", "The language of Sidestream's menus", I18n.name(store.language()), langNames,
                Arrays.asList(I18n.CODES).indexOf(store.language()), i -> {
            String next = I18n.CODES[i];
            store.setLanguage(next);
            I18n.set(this, next);
            languageJustChanged = true;
            recreate();
        });
    }

    private void services() {
        title("Services", "Choose whose streams appear in Continue watching, Following, Live now, Search and multi-view.");
        for (Service s : Service.values()) {
            boolean shown = Provider.shown(s);
            String note = shown ? (Provider.of(s).ready() ? "Shown" : I18n.t("Shown") + " · " + I18n.t(Provider.of(s).notReadyReason())) : "Hidden";
            LinearLayout r = (LinearLayout) toggle(s.label, note, shown, on -> {
                if (!on) {
                    int count = 0;
                    for (Service x : Service.values()) if (Provider.shown(x)) count++;
                    if (count <= 1) {
                        Ui.notice(this, I18n.t("Keep at least one service"));
                        return;
                    }
                }
                Provider.setShown(s, on);
            });
            badged(r, s);
        }
    }

    /** Puts a service's badge in front of a row's words (a service's own row, a category's). */
    private void badged(View row, Service s) {
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22));
        ilp.rightMargin = Ui.dp(this, 12);
        ((LinearLayout) row).addView(ServiceIcons.badge(this, s, 22, false), 0, ilp);
    }

    private void home() {
        title("Home screen", "The rows on the home screen, in order. Choose one to move it or hide it.");
        List<String> starts = new ArrayList<>(Arrays.asList("home", "last"));
        for (Store.Lineup l : store.lineups()) starts.add("lineup:" + l.name);
        String[] startNames = new String[starts.size()];
        for (int k = 0; k < startNames.length; k++) startNames[k] = startLabel(starts.get(k));
        if (starts.size() > 2) choose("When Sidestream starts", "What opens first", startLabel(store.startScreen()), startNames,
                starts.indexOf(store.startScreen()), i -> store.setStartScreen(starts.get(i)));
        else cycle("When Sidestream starts", "What opens first", startLabel(store.startScreen()), () -> {
            int i = starts.indexOf(store.startScreen());
            store.setStartScreen(starts.get((i + 1) % starts.size()));
        });
        toggle(label("watchTogether"), note("watchTogether"), store.watchTogetherCard(), store::setWatchTogetherCard);
        group("Continue watching row");
        java.util.function.IntFunction<String> limitName = n -> n == 0 ? I18n.t("No limit") : I18n.streams(n);
        choose("How many", "Most recently watched first", limitName.apply(store.continueLimit()),
                names(Store.CONTINUE_COUNTS, limitName), at(Store.CONTINUE_COUNTS, store.continueLimit()), i -> store.setContinueLimit(Store.CONTINUE_COUNTS[i]));
        group("Live now row");
        String[] sorts = {"viewers", "newest", "name"};
        String[] sortNames = new String[sorts.length];
        for (int k = 0; k < sorts.length; k++) sortNames[k] = liveSortLabel(sorts[k]);
        choose(label("liveSort"), note("liveSort"), liveSortLabel(store.liveSort()), sortNames,
                Arrays.asList(sorts).indexOf(store.liveSort()), i -> store.setLiveSort(sorts[i]));
        choose(label("liveCheck"), note("liveCheck"), Store.liveCheckLabel(Store.liveCheckSec()),
                names(Store.LIVE_CHECK_SECS, Store::liveCheckLabel), at(Store.LIVE_CHECK_SECS, Store.liveCheckSec()),
                i -> store.setLiveCheckSec(Store.LIVE_CHECK_SECS[i]));
        toggle(label("liveRefreshInfo"), note("liveRefreshInfo"), Store.liveRefreshInfo(), store::setLiveRefreshInfo);
        group("Past streams row");
        choose("How many", "Newest first, from every service together", I18n.streams(store.pastCount()),
                names(Store.PAST_COUNTS, I18n::streams), at(Store.PAST_COUNTS, store.pastCount()), i -> store.setPastCount(Store.PAST_COUNTS[i]));
        choose("How far back", "Leave out older streams", pastDaysLabel(store.pastDays()),
                names(Store.PAST_DAYS, SettingsActivity::pastDaysLabel), at(Store.PAST_DAYS, store.pastDays()), i -> store.setPastDays(Store.PAST_DAYS[i]));
        choose("Most from one service", "So one service doesn't crowd out the others", limitName.apply(store.pastPerService()),
                names(Store.PAST_PER_SERVICE, limitName), at(Store.PAST_PER_SERVICE, store.pastPerService()), i -> store.setPastPerService(Store.PAST_PER_SERVICE[i]));
        group("Group rows");
        choose("How many", "Each group's newest streams, live first", limitName.apply(store.groupTotal()),
                names(Store.GROUP_TOTALS, limitName), at(Store.GROUP_TOTALS, store.groupTotal()), i -> store.setGroupTotal(Store.GROUP_TOTALS[i]));
        choose("Per streamer", "So one streamer doesn't fill the row", limitName.apply(store.groupPerStreamer()),
                names(Store.GROUP_PER_STREAMER, limitName), at(Store.GROUP_PER_STREAMER, store.groupPerStreamer()), i -> store.setGroupPerStreamer(Store.GROUP_PER_STREAMER[i]));
        group("Recently watched row");
        choose("How many", "Most recently watched first", I18n.channels(store.recentLimit()),
                names(Store.RECENT_COUNTS, I18n::channels), at(Store.RECENT_COUNTS, store.recentLimit()), i -> store.setRecentLimit(Store.RECENT_COUNTS[i]));
        group("Rows");
        List<String> order = store.homeRows();
        for (int i = 0; i < order.size(); i++) {
            String id = order.get(i);
            final int pos = i, my = idx;
            boolean shown = store.homeRowShown(id);
            row((i + 1) + ".  " + Store.homeRowLabel(id), null, shown ? "Shown ›" : "Hidden ›", () -> Sheet.show(this, Store.homeRowLabel(id), rows -> {
                if (pos > 0) rows.add(new Sheet.Row("▲  Move up", null, () -> moveRow(id, -1, my - pos), false));
                if (pos < order.size() - 1) rows.add(new Sheet.Row("▼  Move down", null, () -> moveRow(id, 1, my - pos), false));
                if (pos > 0) rows.add(new Sheet.Row("⏫  Move to the top", null, () -> moveRow(id, -order.size(), my - pos), false));
                if (pos < order.size() - 1) rows.add(new Sheet.Row("⏬  Move to the bottom", null, () -> moveRow(id, order.size(), my - pos), false));
                rows.add(new Sheet.Row(shown ? "🙈  Hide this row" : "👁  Show this row", null, () -> {
                    store.setHomeRowShown(id, !shown);
                    rebuild(my);
                }, false));
            }));
        }
        final int my = idx;
        link("Reset to default order", "All rows shown, in the original order", () -> {
            store.setHomeRows(new ArrayList<>(Arrays.asList(Store.HOME_ROWS)));
            for (String id : Store.HOME_ROWS) store.setHomeRowShown(id, true);
            rebuild(my);
        });
    }

    /** How many hidden channels Watching says there are. */
    private int hiddenShown;

    private void watching() {
        title("Watching", "Playing past streams and how video looks.");
        toggle(label("lowMemory"), note("lowMemory"), store.lowMemory(), store::setLowMemory);
        toggle(label("autoRecover"), note("autoRecover"), store.autoRecover(), store::setAutoRecover);
        toggle(label("autoNext"), note("autoNext"), store.autoNext(), store::setAutoNext);
        if (SettingGates.offered("captions")) toggle(label("captions"), note("captions"), store.captions(), store::setCaptions);
        toggle(label("evenVolume"), note("evenVolume"), store.evenVolume(), store::setEvenVolume);
        int[] seekSteps = Options.SEEK_STEPS;
        choose(label("seekStep"), note("seekStep"), Options.seekName(store.seekStepSec()),
                names(seekSteps, Options::seekName), at(seekSteps, store.seekStepSec()), i -> store.setSeekStepSec(seekSteps[i]));
        int[] qualitySteps = Options.QUALITIES;
        choose(label("maxQuality"), note("maxQuality"), Options.qualityName(store.maxQuality()),
                names(qualitySteps, Options::qualityName), at(qualitySteps, store.maxQuality()), i -> store.setMaxQuality(qualitySteps[i]));
        int rh = Stats.reminderHours();
        choose(label("reminder"), note("reminder"), Options.reminderName(rh),
                names(Options.REMINDER_HOURS, Options::reminderName), at(Options.REMINDER_HOURS, rh), i -> Stats.setReminderHours(Options.REMINDER_HOURS[i]));
        List<Store.Followed> hidden = store.hiddenChannels();
        hiddenShown = hidden.size();
        final int hiddenIdx = idx;
        link(I18n.f("Hidden channels (%d)", hidden.size()), hidden.isEmpty() ? "Hide a channel from its page, or hold OK on its tile, to stop it being suggested" : "Choose one to show it again", () -> {
            if (store.hiddenChannels().isEmpty()) return;
            Sheet.show(this, "Hidden channels", rows -> {
                for (Store.Followed f : store.hiddenChannels()) {
                    rows.add(new Sheet.Row("👁  " + f.name, I18n.f("%s · show again", f.service.label), () -> {
                        store.setHidden(f.channel(), false);
                        rebuild(hiddenIdx);
                    }, false).badge(f.service, false));
                }
            });
        });
        if (SettingGates.offered("seekBar")) group("Seek bar");
        if (SettingGates.offered("hypeMap")) toggle(label("hypeMap"), note("hypeMap"), store.hypeMap(), store::setHypeMap);
        if (SettingGates.offered("clipsShown")) toggle(label("clipsShown"), note("clipsShown"), store.clipsShown(), store::setClipsShown);
        if (SettingGates.offered("replaysShown")) toggle(label("replaysShown"), note("replaysShown"), store.replaysShown(), store::setReplaysShown);
        if (SettingGates.offered("skipMuted")) toggle(label("skipMuted"), note("skipMuted"), store.skipMuted(), store::setSkipMuted);
        group("Stream health");
        toggle(label("healthShown"), note("healthShown"), store.healthShown(), store::setHealthShown);
        if (store.healthShown()) cornerRow("healthPosition", store.healthPosition(), store::setHealthPosition);
        group("Device status");
        toggle(label("deviceShown"), note("deviceShown"), store.deviceShown(), store::setDeviceShown);
        if (store.deviceShown()) cornerRow("devicePosition", store.devicePosition(), store::setDevicePosition);
    }

    /** A choice of corner (Stream health, Chat stats). */
    private void cornerRow(String key, String now, java.util.function.Consumer<String> set) {
        choose(label(key), note(key), StreamHealth.cornerName(now), StreamHealth.CORNER_NAMES, StreamHealth.cornerIcons(),
                java.util.Arrays.asList(StreamHealth.CORNERS).indexOf(now), i -> set.accept(StreamHealth.CORNERS[i]));
    }

    /** The saved chat stats, newest first; each opens on its own page. */
    private void savedChatStats() {
        loadThenShow("saved", ChatStatsHistory::all, all -> {
            if (all.length() > 0) showSavedChatStats(all);
        });
    }

    /**
     * Something read in the background before its page opens: the pill says "Loading…" meanwhile, and the page opens
     * only if nothing else was opened in between.
     */
    private <T> void loadThenShow(String key, java.util.function.Supplier<T> load, java.util.function.Consumer<T> show) {
        Sheet before = Sheet.current(this);
        ProgressPill pill = ProgressPill.of(this);
        pill.begin(key, I18n.t("Loading…"));
        io.execute(() -> {
            T got = load.get();
            main.post(() -> {
                pill.end(key);
                if (!isFinishing() && !isDestroyed() && Sheet.current(this) == before) show.accept(got);
            });
        });
    }

    private void showSavedChatStats(org.json.JSONArray all) {
        Sheet.show(this, "Saved chat stats", rows -> {
            for (int i = 0; i < all.length(); i++) {
                org.json.JSONObject e = all.optJSONObject(i);
                if (e == null) continue;
                rows.add(new Sheet.Row("📈  " + ChatStatsHistory.heading(e), Ui.join(J.str(e, "title"), ChatStatsHistory.summary(e)),
                        () -> savedChatStats(e), false));
            }
            String page = PhoneLink.address();
            if (!page.isEmpty()) rows.add(new Sheet.Row("⬇  Download as JSON", "On your phone or computer: scan the code, or open History there",
                    () -> Sheet.qr(this, "Download as JSON", "Saved chat stats", page + "/chatstats.json", this::savedChatStats), false));
        });
    }

    private void savedChatStats(org.json.JSONObject e) {
        Sheet.show(this, ChatStatsHistory.heading(e), rows -> {
            rows.add(new Sheet.Row(J.first(J.str(e, "title"), ChatStatsHistory.heading(e)), ChatStatsHistory.summary(e), () -> {
            }, true));
            org.json.JSONArray list = e.optJSONArray("rows");
            for (int k = 0; list != null && k < list.length(); k++) {
                org.json.JSONObject r = list.optJSONObject(k);
                if (r == null) continue;
                if (r.has("section")) rows.add(Sheet.Row.heading(Ui.join(J.str(r, "section"), J.str(r, "note"))));
                else rows.add(new Sheet.Row(r.has("line") ? J.str(r, "line") : J.str(r, "label"), r.has("line") ? null : J.str(r, "value"), () -> {
                }, true));
            }
            rows.add(new Sheet.Row(I18n.f("Saved %s", ChatStatsHistory.saved(e)), J.str(e, "url"), () -> {
            }, true));
        }).onBack(this::savedChatStats);
    }

    private void live() {
        title("Live streams", "Catching up, live pop-ups and what happens when a stream ends.");
        float[] catchUps = Options.CATCH_UP_SPEEDS;
        String[] catchUpNames = new String[catchUps.length];
        int catchUpNow = 0;
        for (int k = 0; k < catchUps.length; k++) {
            catchUpNames[k] = StreamView.speedLabel(catchUps[k]);
            if (Math.abs(catchUps[k] - store.catchUpSpeed()) < 0.01f) catchUpNow = k;
        }
        choose(label("catchUp"), note("catchUp"), StreamView.speedLabel(store.catchUpSpeed()),
                catchUpNames, catchUpNow, i -> store.setCatchUpSpeed(catchUps[i]));
        toggle(label("alerts"), note("alerts"), Alerts.enabled(), Alerts::setEnabled);
        choose(label("liveEnd"), note("liveEnd"), LiveEnd.label(store.liveEnd()), liveEndNames(),
                Arrays.asList(LiveEnd.MODES).indexOf(store.liveEnd()), i -> store.setLiveEnd(LiveEnd.MODES[i]));
    }

    static String[] liveEndNames() {
        String[] n = new String[LiveEnd.MODES.length];
        for (int k = 0; k < n.length; k++) n[k] = LiveEnd.label(LiveEnd.MODES[k]);
        return n;
    }

    private void chat() {
        boolean stats = store.chatStats(), chatServices = !ChatMetric.services().isEmpty();
        String[] open = page == null ? null : pageOf(CHAT_PAGES, page);
        if (open == null || !chatPageOffered(open[0], stats, chatServices)) { // the section's list of pages
            page = null;
            title("Chat", "Configure live chat and past-stream chat replay. Hold OK while watching to change these for the stream you're on.");
            for (String[] p : CHAT_PAGES) if (chatPageOffered(p[0], stats, chatServices)) {
                final int my = idx;
                link(p[1], p[2], () -> openPage(p[0], my));
            }
            return;
        }
        Highlight menu = "highlights".equals(page) ? Highlight.of(sub) : null;
        if (menu != null && !menu.offered(Provider::shown)) menu = null; // (its service was hidden meanwhile)
        if (menu == null) sub = null;
        title(I18n.t("Chat") + "  ▶  " + I18n.t(open[1]) + (menu == null ? "" : "  ▶  " + I18n.t(menu.title)), null);
        switch (page) {
            case "show":
                toggle(label("liveChat"), note("liveChat"), store.liveChat(), store::setLiveChat);
                if (SettingGates.offered("chatReplay")) toggle(label("chatReplay"), note("chatReplay"), store.chatVisible(), store::setChatVisible);
                break;
            case "place":
                choose(label("chatPosition"), note("chatPosition"), ChatLayout.label(ChatLayout.place(store)),
                        ChatLayout.labels(), ChatLayout.icons(ChatLayout.PLACES), ChatLayout.indexOf(ChatLayout.place(store)), i -> ChatLayout.setPlace(store, ChatLayout.PLACES[i]));
                choose(label("chatWidth"), note("chatWidth"), ChatLayout.sizeLabel(store.chatArea()),
                        ChatLayout.sizeLabels(), ChatLayout.sizeIcons(), store.chatArea(), store::setChatArea);
                int[] textSteps = Options.CHAT_SIZES;
                choose(label("chatSize"), note("chatSize"), Options.chatSizeName(store.chatSize()),
                        names(textSteps, Options::chatSizeName), at(textSteps, store.chatSize()), i -> store.setChatSize(textSteps[i]));
                break;
            case "look":
                if (ChatLayout.placedOver(store)) choose(label("chatBackground"), note("chatBackground"), Options.chatBackgroundName(store.chatBackground()),
                        names(Options.CHAT_BACKGROUNDS, Options::chatBackgroundName), at(Options.CHAT_BACKGROUNDS, store.chatBackground()),
                        i -> store.setChatBackground(Options.CHAT_BACKGROUNDS[i]));
                toggle(label("chatBadges"), note("chatBadges"), store.chatBadges(), store::setChatBadges);
                if (StreamView.avatarsShown())
                    toggle(label("chatAvatars"), note("chatAvatars"), store.chatAvatars(), store::setChatAvatars);
                toggle(label("emoteOnly"), note("emoteOnly"), !store.hideEmoteOnly(), on -> store.setHideEmoteOnly(!on));
                toggle(label("bots"), note("bots"), !store.hideBots(), on -> store.setHideBots(!on));
                if (Support.anyShown()) toggle(label("showSupport"), note("showSupport"), store.showSupport(), store::setShowSupport);
                break;
            case "highlights": // each highlight opens a menu of its own: its switch, and the colour of its box (owner, 2026-12-28)
                if (menu != null) highlight(menu);
                else for (Highlight h : Highlight.values()) if (h.offered(Provider::shown)) {
                    final int my = idx;
                    row(h.title, highlightNote(h), h.state(store, ChatMetric.services()) + " ›", () -> openSub(h.id, my));
                }
                break;
            case "stats":
                toggle(label("chatStats"), note("chatStats"), stats, store::setChatStats);
                if (stats) toggle(label("chatStatsShown"), note("chatStatsShown"), store.chatStatsShown(), store::setChatStatsShown);
                if (stats && store.chatStatsShown()) cornerRow("chatStatsPosition", store.chatStatsPosition(), store::setChatStatsPosition);
                if (stats) choose(label("chatStatsKeep"), WebAccess.words(note("chatStatsKeep"),
                                "Saves each stream's chat stats when you leave it, to look at again in History & storage"), ChatStatsHistory.keepLabel(store.chatStatsKeep()),
                        names(ChatStatsHistory.KEEP, ChatStatsHistory::keepLabel), at(ChatStatsHistory.KEEP, store.chatStatsKeep()), i -> store.setChatStatsKeep(ChatStatsHistory.KEEP[i]));
                break;
            case "statRows": // one switch per row for every service, noted with the services that have it; in groups
                ChatMetric.grouped(metric -> !metric.shownIn().isEmpty(), this::group,
                        metric -> toggle(metric.settingLabel(), metric.servicesNote(), store.chatMetricShown(metric), on -> store.setChatMetricShown(metric, on)));
                break;
            default: // "hidden"
                listNote(NameList.HIDDEN);
                // In every chat: any of them can @mention a chatter.
                toggle(label("hiddenReplies"), note("hiddenReplies"), store.hideHiddenReplies(), store::setHideHiddenReplies);
                for (Service service : ChatMetric.services()) listRow(NameList.HIDDEN, service);
        }
    }

    /** A highlight's own menu: its switch (for the words, the lists themselves), and while its box is drawn the colour of it. */
    private void highlight(Highlight h) {
        switch (h) {
            case PINNED:
                toggle(label(Store.PINNED_MESSAGES), note(Store.PINNED_MESSAGES), store.pinnedMessages(), store::setPinnedMessages);
                break;
            case MENTION:
                toggle(label("streamerMentions"), note("streamerMentions"), store.streamerMentions(), store::setStreamerMentions);
                break;
            case REMOVED:
                choose(label("removedMessages"), note("removedMessages"), Options.removedName(store.removedMessages()),
                        names(Options.REMOVED, Options::removedName), at(Options.REMOVED, store.removedMessages()), i -> store.setRemovedMessages(Options.REMOVED[i]));
                break;
            default:
                listNote(NameList.WORDS);
        }
        colorRow(h);
        if (h == Highlight.WORD) for (Service service : ChatMetric.services()) listRow(NameList.WORDS, service);
    }

    /** What a list of names does, said once above its boxes. */
    private void listNote(NameList list) {
        TextView note = Ui.text(this, list.note, 13, Ui.MUTED, false);
        note.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 6));
        pane.addView(note);
    }

    /**
     * A box to type an entry of {@code list} in (a chat username, a word) and its button, for one service; under it the
     * entries that service has, each a row that takes it off again (as the Chat menu's pop-up lists them while watching).
     */
    private void listRow(NameList list, Service service) {
        TextView label = Ui.text(this, service.label, 14, Ui.TEXT, true);
        label.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), 0, 0);
        pane.addView(label);
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        String key = list.key(service);
        EditText field = textBox(key, list.hint, "");
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        final int box = idx++;
        field.setTag(box);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        flp.setMargins(0, 0, Ui.dp(this, 12), 0);
        r.addView(field, flp);
        TextView add = Ui.button(this, list.add);
        add.setOnClickListener(v -> {
            String added = store.setName(list, service, field.getText().toString(), true);
            if (added == null) { // nothing typed, or an entry that is on the list already
                field.requestFocus();
                return;
            }
            field.setText("");
            drafts.done(key);
            Ui.saysListed(this, list, added, true);
            rebuild(box); // back in the box, for the next one; the new one is listed under it
        });
        Ui.onEntered(field, add::performClick); // the keyboard's key adds it, as in the Chat menu's box
        add.setTag(idx++);
        r.addView(add);
        pane.addView(r);
        for (String name : store.names(list, service)) {
            final int my = idx;
            row(Ui.rawText(this, name, 17, Ui.TEXT, true), null, I18n.t(list.remove) + " ›", () -> {
                store.setName(list, service, name, false);
                Ui.saysListed(this, list, name, false);
                rebuild(my);
            });
        }
    }

    private void channels() {
        title("Add channels", WebAccess.words("Type names separated by commas (for example channelname, anotherchannel), then Add. Easier to type on the phone & computer page.",
                "Type names separated by commas (for example channelname, anotherchannel), then Add."));
        // First, as on the phone & computer page: it applies to every way of adding below (owner, 2026-12-22).
        boolean streamers = SettingGates.offered("streamersOnly");
        if (streamers) toggle(label("streamersOnly"), note("streamersOnly"), store.streamersOnly(), store::setStreamersOnly);
        if (SettingGates.offered("importDays")) days("importDays", Inactive::within, store.importDays(), store::setImportDays);
        group("Add by name");
        for (Service s : Service.values()) if (SettingGates.offered("add:" + s.name())) namesRow(s);
        group("More ways");
        onWebsite("Import from a computer or phone", "Lists, links, Google Takeout for YouTube, saved Kick, Rumble, Twitch and YouTube pages", CHANNELS);
        if (((TwitchProvider) Provider.of(Service.TWITCH)).signedIn()) link("Import my Twitch follows", "Follow the channels your Twitch account follows", this::importTwitch);
    }

    // ---------------- the Following screen ----------------

    /** The rows of the channels shown, by key, and the line saying how many there are: one unfollowed takes only its own row away. */
    private final java.util.Map<String, View> followRows = new java.util.LinkedHashMap<>();
    /** The line under each one's name, by {@link LiveState#key}: live now, or when it was last live. */
    private final java.util.Map<String, TextView> followLines = new java.util.HashMap<>();
    private TextView followCount;

    /** Everyone followed, by service and name: OK on one opens it or unfollows it. Its groups are the Groups screen's (owner, 2026-12-22). */
    /** The Following list's filters, for as long as the screen is open: one service (null: all) and one of {@link FollowFilter#shows}. */
    private Service followService;
    private String followShow = FollowFilter.ALL;
    private LinearLayout followBar;
    /** What the list was drawn from: who is shown, in order (their keys), the choices its pills offer, the order, and how many are followed. */
    private List<String> followOrder = new ArrayList<>(), followShows = new ArrayList<>();
    private String followSorted = "";
    private int followTotal;

    /** The follows as the list shows them now: filtered and in order, with what the pills offer. Read once per look. */
    private final class Follows {
        final List<Store.Followed> all = store.followed();
        final java.util.Map<String, Channel> live = LiveState.liveNow();
        final String sort = store.followSort();
        final List<String> shows;
        final List<FollowFilter.Entry> shown;

        Follows() {
            List<FollowFilter.Entry> entries = FollowFilter.entries(all, live.keySet(), LiveState.gone(), LastLive.known(store), store.groups(), store.hiddenChannels());
            // A choice that isn't there any more (its service's last channel unfollowed, the last hidden one shown again) falls back to all.
            if (followService != null && !FollowFilter.counts(all).containsKey(followService)) followService = null;
            shows = FollowFilter.shows(entries, true);
            if (!shows.contains(followShow)) followShow = FollowFilter.ALL;
            shown = FollowFilter.filtered(entries, followService, followShow, System.currentTimeMillis());
            FollowFilter.order(shown, sort);
        }
    }

    private void followed() {
        Follows now = new Follows();
        followRows.clear();
        followLines.clear();
        followsAt = System.currentTimeMillis();
        followOrder = FollowFilter.keys(now.shown);
        followShows = now.shows;
        followSorted = now.sort;
        followTotal = now.all.size();
        title("Following", null);
        followCount = under(Ui.rawText(this, "", 14, Ui.MUTED, false));
        link("Add channels", "By name, or from another app or site", () -> open(this, CHANNELS));
        // Right above the list they filter: Down from "Add channels" reaches them, and Down again the first channel.
        if (followTotal > 0) followPills(now.shows, now.sort);
        if (now.shown.isEmpty() && followTotal > 0) pane.addView(Ui.text(this, "No channels match.", 15, Ui.MUTED, false));
        boolean headed = FollowFilter.BY_SERVICE.equals(now.sort); // the other orders mix the services: no headings
        Service under = null;
        for (FollowFilter.Entry e : now.shown) {
            if (headed && e.service != under) {
                under = e.service;
                group(under.label);
            }
            Channel c = e.follow.channel();
            TextView line = Ui.rawText(this, "", 13, Ui.MUTED, false);
            followLine(line, now.live.get(e.key), e);
            followLines.put(e.key, line);
            // Whose channel it is, at a glance: its service's icon in front of the name, as on the page's Following tab.
            View row = row(Ui.serviceNamed(this, e.service, Ui.rawText(this, e.name, 17, Ui.TEXT, true)), line, "›",
                    () -> Ui.channelSheet(this, store, c, this::followsNow, null, new Sheet.Row[0], false));
            followRows.put(e.key, row);
        }
        firstToPills();
        Ui.setText(followCount, followSaid(followRows.size(), followTotal));
        followCheck();
    }

    /**
     * The pills above the list, as on Groups: which service, who is shown (live now, never streamed, no stream for
     * some days…) and the order. Each is only its icon until it is highlighted or set to something. Picking the
     * choice that is already ticked draws nothing.
     */
    private void followPills(List<String> shows, String sort) {
        followBar = new LinearLayout(this);
        followBar.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        TextView first = GroupBar.servicePill(this, followService, v -> {
            List<Store.Followed> all = store.followed(); // counted when asked: a follow may have gone since the list was drawn
            java.util.Map<Service, Integer> counts = FollowFilter.counts(all);
            Ui.serviceSheet(this, v, new ArrayList<>(counts.keySet()), counts, all.size(), followService, s -> {
                followService = s;
                followsAgain(0);
            });
        });
        // Down from the row above goes to the first pill, as Up from the first channel does (not to whichever is nearest its middle).
        first.setId(View.generateViewId());
        if (pane.getChildCount() > 0) pane.getChildAt(pane.getChildCount() - 1).setNextFocusDownId(first.getId());
        followBar.addView(first);
        followBar.addView(GroupBar.action(this, Icons.SHOW, I18n.f("Show: %s", FollowFilter.showLabel(followShow)) + " ▾", !FollowFilter.ALL.equals(followShow),
                v -> Ui.choiceSheet(this, v, null, Ui.labels(shows, FollowFilter::showLabel), null, shows.indexOf(followShow), i -> {
                    if (shows.get(i).equals(followShow)) return;
                    followShow = shows.get(i);
                    followsAgain(1);
                }, null)));
        followBar.addView(GroupBar.sortPill(this, FollowFilter.sortLabel(sort), !FollowFilter.BY_SERVICE.equals(sort),
                v -> Ui.choiceSheet(this, v, null, Ui.labels(FollowFilter.SORTS, FollowFilter::sortLabel), null, FollowFilter.SORTS.indexOf(sort), i -> {
                    if (store.setFollowSort(FollowFilter.SORTS.get(i))) followsAgain(2);
                }, null)));
        pane.addView(followBar);
    }

    /** Up from the first channel goes to the first pill, not to whichever is nearest its middle. */
    private void firstToPills() {
        if (!followRows.isEmpty()) followRows.values().iterator().next().setNextFocusUpId(followBar.getChildAt(0).getId());
    }

    /** A pill's choice was made: the list is drawn for it, and the highlight goes back to that pill (the one at {@code at} in the new bar). */
    private void followsAgain(int at) {
        build(true);
        View again = followBar.getParent() == pane ? followBar.getChildAt(at) : null;
        if (again != null) again.requestFocus();
    }

    /** A followed channel's line: red while it's live, with what and how many (as on Groups), else when it was last live. Nothing is set that already shows. */
    private void followLine(TextView line, Channel live, FollowFilter.Entry e) {
        String text = live != null ? Ui.liveLine(live) : FollowFilter.line(this, e);
        int color = live != null ? Ui.LIVE : Ui.MUTED, shown = text.isEmpty() ? View.GONE : View.VISIBLE;
        if (!text.contentEquals(line.getText())) line.setText(text);
        if (line.getCurrentTextColor() != color) line.setTextColor(color);
        if (line.getVisibility() != shown) line.setVisibility(shown);
    }

    /**
     * Who's live, by the check every screen shares (the saved one while it is fresh), then the services' word on when
     * the others last streamed, for the ones not asked about in the last day ({@link LastLive#ask}).
     */
    private void followCheck() {
        long drawn = followsAt;
        io.execute(() -> {
            LiveState.Result r = LiveState.check(store.allFollowed(), null, LiveState.freshMs(), 0, null);
            if (!r.interrupted && LiveState.checkedAt() > drawn) main.post(this::followsNow); // not for the check the list was drawn from
        });
        // On its own thread: a slow service mustn't keep the next look at who's live waiting.
        Workers.run(() -> {
            if (LastLive.ask(store)) main.post(this::followsNow);
        });
    }

    /** When the list was last set against what is known: a check of who's live saved since then has something new for it. */
    private long followsAt;

    /** Under the title: how many are followed, or with a filter on how many of them are shown ("12 of 207 channels"). */
    static String followSaid(int shown, int all) {
        return all == 0 ? I18n.t("You don't follow any channels yet") : I18n.f("%s. OK on one opens it or unfollows it.", shown == all ? I18n.channels(all) : LiveState.count(shown, all));
    }

    /**
     * The list against what is known now: a follow gone (here, or from the phone & computer page), a channel hidden,
     * shown again or put in a group, a check of who's live or of who last streamed answered. While the same channels
     * show in the same order, only the lines and the count that changed are touched; when some of them simply left
     * (unfollowed, or not in what the pills show any more), only their rows go, the highlight moving to the next.
     * Anything else (someone new, another order, other choices on a pill, a heading left with nothing under it, nobody
     * left) draws the list again. True when it was drawn again.
     */
    private boolean followsNow() {
        if (!FOLLOWED.equals(section) || followCount == null || isFinishing() || isDestroyed()) return false;
        Follows now = new Follows();
        List<String> keys = FollowFilter.keys(now.shown);
        List<String> gone = FollowList.gone(followOrder, keys);
        if (gone == null || !now.shows.equals(followShows) || !now.sort.equals(followSorted)
                || (!gone.isEmpty() && (keys.isEmpty() || (FollowFilter.BY_SERVICE.equals(now.sort) && FollowList.emptied(gone, keys))))) {
            build(false);
            return true;
        }
        followsAt = System.currentTimeMillis();
        followOrder = keys;
        followTotal = now.all.size();
        for (String key : gone) {
            View row = followRows.remove(key);
            followLines.remove(key);
            int at = pane.indexOfChild(row);
            // The row the highlight is on, or was when its menu opened (the menu gives it back as it closes).
            boolean mine = row.hasFocus() || Integer.valueOf(lastPaneIdx).equals(row.getTag());
            pane.removeView(row);
            if (!mine) continue;
            View next = at < pane.getChildCount() && pane.getChildAt(at).isFocusable() ? pane.getChildAt(at) : pane.getChildAt(at - 1);
            if (next == null || !(next.getTag() instanceof Integer)) continue;
            lastPaneIdx = (Integer) next.getTag();
            if (focusAfter >= 0) focusAfter = lastPaneIdx; // OK on the row noted it as where to come back to
            if (!Sheet.isOpen(this)) next.requestFocus();
        }
        if (!gone.isEmpty()) firstToPills();
        Ui.setText(followCount, followSaid(followRows.size(), followTotal));
        for (FollowFilter.Entry e : now.shown) followLine(followLines.get(e.key), now.live.get(e.key), e);
        return false;
    }

    /** What changed in a list of follows on screen. */
    static final class FollowList {
        /**
         * The keys drawn that aren't in the list now, when the list now is what is drawn without them, in the same
         * order; null when it is anything else (someone new, another order): the list is drawn again.
         */
        static List<String> gone(List<String> drawn, List<String> now) {
            List<String> out = new ArrayList<>();
            int next = 0;
            for (String k : drawn) {
                if (next < now.size() && now.get(next).equals(k)) next++;
                else out.add(k);
            }
            return next == now.size() ? out : null;
        }

        /** Whether one of the keys gone ("service:id") was the last one shown of its service: its heading has nothing under it. */
        static boolean emptied(List<String> gone, List<String> left) {
            java.util.Set<String> services = new java.util.HashSet<>();
            for (String k : left) services.add(service(k));
            for (String k : gone) if (!services.contains(service(k))) return true;
            return false;
        }

        private static String service(String key) {
            return key.substring(0, Math.max(0, key.indexOf(':')));
        }
    }

    /** Under "Clean up", on the TV and on the page's Following tab. */
    static final String CLEANUP_NOTE = "Find channels that have stopped streaming, to unfollow or keep. Fewer channels make the check of who's live shorter.";

    /** Finding the channels that have stopped streaming: on the Following screen, as on the page's Following tab. */
    private void cleanUp() {
        title("Clean up", CLEANUP_NOTE);
        days("inactiveDays", Inactive::label, store.inactiveDays(), store::setInactiveDays);
        // Not for "Never streamed live": that asks only whether a channel ever has.
        if (Inactive.videosOffered(store.inactiveDays()))
            toggle(label("inactiveVideos"), note("inactiveVideos"), store.inactiveVideos(), store::setInactiveVideos);
        link(label("findInactive"), note("findInactive"), this::findInactive);
    }

    /** A choice among {@link Inactive#DAYS}, the same for importing and for the clean-up; {@code name}: what each is called there. */
    private void days(String id, java.util.function.IntFunction<String> name, int chosen, java.util.function.IntConsumer set) {
        int[] days = Inactive.DAYS;
        String[] names = new String[days.length];
        int now = 0;
        for (int k = 0; k < days.length; k++) {
            names[k] = name.apply(days[k]);
            if (days[k] == chosen) now = k;
        }
        choose(label(id), note(id), names[now], names, now, i -> set.accept(days[i]));
    }

    /** Looks for followed channels that haven't streamed for the days chosen ({@link Inactive}), then asks before unfollowing them. */
    private void findInactive() {
        int days = store.inactiveDays();
        Workers.run(() -> {
            Inactive.Found found = Inactive.followed(store, days); // it says how far it is itself, on the pill
            List<Channel> never = found.quiet;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                String untold = Inactive.untold(found.unknown);
                String said = Inactive.said(days, never.size());
                if (never.isEmpty()) {
                    Ui.notice(this, Outcome.done(said).plus(untold).text);
                    return;
                }
                Ui.notice(this, untold);
                String who = I18n.channels(never.size());
                confirm(said, I18n.f("Unfollow %s", who), () -> {
                    store.unfollowAll(never);
                    Ui.notice(this, I18n.f("Unfollowed %s.", who));
                }, rows -> {
                    for (Channel c : never) { // each one's page, to look before unfollowing: the question stays open under it
                        Sheet.Row r = new Sheet.Row(c.name, null, () -> ChannelActivity.open(this, c), true);
                        r.service = c.service;
                        rows.add(r);
                    }
                });
            });
        });
    }

    /** One service's name box with its Add button (Twitch's says what's needed until it's set up). */
    private void namesRow(Service s) {
        boolean setup = twitchFirst(s);
        namesRow("add:" + s.name(), Ui.serviceLabel(this, s, 14), setup ? twitchFirstHint()
                : s == Service.YOUTUBE || s == Service.ODYSEE ? "@Handle, @Handle" : s == Service.RUMBLE || s == Service.BITCHUTE ? "ChannelName, ChannelName" : "Username, Username",
                setup, s.name().toLowerCase(Locale.ROOT));
    }

    /** Whether a box for this service's names has to wait for Twitch to be set up. */
    private static boolean twitchFirst(Service s) {
        return s == Service.TWITCH && Importer.twitchSetupNeeded() != null;
    }

    private static String twitchFirstHint() {
        return Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty() ? "Add your Twitch client ID first" : "Sign in to Twitch first";
    }

    /**
     * A box for names and its Add button: what's typed goes to {@link Importer#run} as {@code source} (a service, or
     * {@link Categories#SOURCE}). {@code chip} (may be null) says before the box what the names are of; {@code setup}:
     * Twitch isn't set up yet, so the button leads there instead.
     */
    private void namesRow(String key, View chip, String hint, boolean setup, String source) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        if (chip != null) r.addView(chip, new LinearLayout.LayoutParams(Ui.dp(this, 116), ViewGroup.LayoutParams.WRAP_CONTENT));
        EditText field = textBox(key, hint, "");
        field.setTextSize(16);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        flp.setMargins(chip == null ? 0 : Ui.dp(this, 8), 0, Ui.dp(this, 12), 0);
        r.addView(field, flp);
        TextView go;
        if (setup) {
            field.setEnabled(false);
            field.setFocusable(false);
            field.setAlpha(0.6f);
            go = Ui.button(this, "Set up Twitch");
            go.setOnClickListener(v -> {
                section = TWITCH;
                page = null;
                build(true);
                focusNav();
            });
        } else {
            field.setTag(idx++);
            go = Ui.button(this, "Add");
            go.setOnClickListener(v -> {
                String names = field.getText().toString().trim();
                if (names.isEmpty()) {
                    field.requestFocus();
                    return;
                }
                ProgressPill pill = ProgressPill.of(this);
                String wait = ProgressPill.key("import", new Object()); // this press's own: another Add still running keeps the pill up
                pill.begin(wait, I18n.t("Adding…"));
                Workers.run(() -> { // not on io: History & storage's counts would wait behind a long import
                    Outcome done = Importer.run(names, source);
                    main.post(() -> {
                        pill.end(wait);
                        if (isFinishing() || isDestroyed()) return;
                        Ui.notice(this, J.brief(done.text));
                        if (done.ok) {
                            drafts.done(key);
                            EditText box = boxes.get(key); // the one on screen now, if the settings were drawn again meanwhile
                            if (box != null) box.setText("");
                        }
                    });
                });
            });
            Ui.onKeyboardAction(field, null, (v, id, e) -> {
                go.requestFocus();
                return false;
            });
        }
        go.setTag(idx++);
        r.addView(go);
        pane.addView(r);
    }

    // ---------------- categories (games) ----------------

    /** Settings ▶ Add categories, beside Add channels: by name here, or the ones followed elsewhere from the page. */
    private void addCategories() {
        title("Add categories", "Follow a game or category: everyone live in it is listed in Search & browse, and in the groups you put it in.");
        group("Add by name");
        // A box per service, as Add channels has: a category is one service's.
        for (Service s : Categories.services()) {
            boolean setup = twitchFirst(s);
            namesRow("add:" + Categories.source(s), Ui.serviceLabel(this, s, 14), setup ? twitchFirstHint() : "Game or category, another one", setup, Categories.source(s));
        }
        group("More ways");
        link("Find a category", "Type its name in Search & browse, choose it, then Follow category", () -> SearchActivity.browse(this, null));
        onWebsite("Import from a computer or phone", "The categories you follow on Twitch or Kick, from a saved page", ADD_CATEGORIES);
    }

    /** The categories Following ▶ Categories lists: a change made elsewhere (the page) draws it again. */
    private List<String> categoriesShown = new ArrayList<>();

    /** The Categories list is drawn again when it isn't what's followed any more (one unfollowed here or on the page); a group ticked changes nothing in it, and it stays as it is. */
    private void categoriesNow() {
        if (CATEGORIES.equals(section) && !store.categories().equals(categoriesShown)) build(false);
    }

    /** Following ▶ Categories, under Channels: the ones followed; OK on one lists its live streams, puts it in groups or unfollows it. */
    private void categories() {
        List<String> all = store.categories();
        categoriesShown = all;
        title("Categories", null);
        TextView count = Ui.rawText(this, all.isEmpty() ? I18n.t("You don't follow any categories yet") : I18n.f("%s. OK on one lists its live streams, puts it in groups or unfollows it.", Categories.count(all.size())), 14, Ui.MUTED, false);
        count.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 6));
        pane.addView(count);
        if (sectionOffered(ADD_CATEGORIES, false)) link("Add categories", "By name, or the ones you follow on Twitch or Kick", () -> open(this, ADD_CATEGORIES));
        for (String ref : all) {
            badged(row(Ui.rawText(this, Category.name(ref), 17, Ui.TEXT, true), null, "›", () -> Ui.categorySheet(this, store, ref, this::categoriesNow)), Category.service(ref));
        }
    }

    private void importTwitch() {
        ProgressPill pill = ProgressPill.of(this);
        pill.begin("twitchFollows", I18n.t("Getting the channels you follow on Twitch…"));
        Workers.run(() -> {
            String msg = Importer.importTwitchAccount().text;
            main.post(() -> {
                pill.end("twitchFollows");
                if (!isFinishing() && !isDestroyed()) Ui.notice(this, J.brief(msg));
            });
        });
    }

    private void twitch() {
        title("Twitch", WebAccess.words("A one-time setup, about 5 minutes: add your Twitch client ID, then sign in with a short code at twitch.tv/activate. You can sign in here or from the phone & computer page.",
                "A one-time setup, about 5 minutes: add your Twitch client ID, then sign in with a short code at twitch.tv/activate."));
        TwitchProvider p = (TwitchProvider) Provider.of(Service.TWITCH);
        boolean hasId = !Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty();
        group("Status");
        String status = !hasId ? "Not set up" : p.signedIn() ? (p.auth().userName().isEmpty() ? "Signed in" : I18n.f("Signed in as %s", p.auth().userName()))
                : p.hasSecret() ? "Ready" : "Ready to sign in";
        String step = !hasId ? "Step 1: add your Twitch client ID" : p.signedIn() || p.hasSecret() ? "Twitch works in search, live lists and channels" : "Step 2: sign in with a code";
        row(status, step, null, () -> {
        });
        boolean playerSigned = TwitchPlayerLogin.signedIn();
        if (playerSigned) {
            row("Ad-free player (Turbo & subs)", "Signed in on this TV · your Twitch Turbo and channel subs apply to playback", "Signed in ✓", () -> {
            });
        }
        group("Set up");
        link("How to set up Twitch", "Step by step: get a client ID, then link Sidestream at twitch.tv/activate", () -> TwitchGuide.show(this));
        if (!hasId) onWebsite("Add your Twitch client ID", "Opens the phone & computer page to paste it in", TWITCH);
        if (hasId && !p.signedIn()) {
            link(p.hasSecret() ? "Sign in to import your follows" : "Sign in to Twitch", "Shows a code to enter at twitch.tv/activate", () -> CodeLogin.open(this, Service.TWITCH));
        }
        if (p.signedIn()) {
            link("Import my follows", "Follow the channels your Twitch account follows", this::importTwitch);
            final int my = idx;
            link("Sign out of Twitch", null, () -> {
                WebTwitch.cancel();
                p.signOut();
                TwitchPlayerLogin.signOut();
                Ui.notice(this, I18n.t("Signed out of Twitch"));
                rebuild(my);
            });
        }
        if (!TwitchPlayerLogin.signedIn()) {
            group("Ad-free (Twitch Turbo & subs)");
            link("Sign in to Twitch player", "Optional: sign in so your Twitch Turbo and channel subs play ad-free",
                    () -> TwitchPlayerLogin.open(this));
        }
        if (!hasId) return;
        group("Twitch client ID");
        toggle("Show your Twitch client ID", showId ? Keys.get(Keys.TWITCH_CLIENT_ID)
                : Keys.entered(Keys.TWITCH_CLIENT_ID) ? "Entered on this TV" : "Built into the app", showId, on -> showId = on);
        onWebsite("Change your Twitch client ID", "Opens the phone & computer page to paste it in", TWITCH);
        if (Keys.entered(Keys.TWITCH_CLIENT_ID)) {
            final int my = idx;
            link("Remove your Twitch client ID", "Twitch stops working until you add one again", () -> confirm("Remove your Twitch client ID?", "🗑  Yes, remove it", () -> {
                for (String k : Keys.ALL) Keys.set(k, "");
                rebuild(my);
            }));
        }
    }

    private void backup() {
        title("Backup & sync", "Copy your follows, groups and settings to another TV, or save them to a file.");
        link("Sync with another TV", "Find other TVs running Sidestream on your network and transfer follows, groups, settings and keys directly",
                () -> TvSync.openSheet(this, main));
        onWebsite("Save or restore a backup", "Opens the phone & computer page: choose Backup & sync there", BACKUP);
    }

    /** {@code about}: for a row's name, the small line under it saying what it is (none for the others). */
    private void diagnostics(String title, java.util.Map<String, String> data, java.util.Map<String, String> about) {
        Sheet.show(this, title, rows -> {
            for (java.util.Map.Entry<String, String> e : data.entrySet()) {
                Sheet.Row r = new Sheet.Row(e.getKey(), e.getValue(), () -> {}, false);
                r.about = about.get(e.getKey());
                rows.add(r);
            }
        });
    }

    /**
     * What a section read off the main thread, kept on screen while it's read again, so the rows (and the cursor on
     * them) stay put; "Loading…" shows only before the first read.
     */
    static final class Loaded<T> {
        T shown;
        private boolean fresh;

        /** Whether to read again: not for the redraw a new read itself causes. */
        boolean stale() {
            boolean s = !fresh;
            fresh = false;
            return s;
        }

        /** A read came in; true when the rows need redrawing. */
        boolean loaded(T now) {
            fresh = !java.util.Objects.equals(now, shown);
            shown = now;
            return fresh;
        }
    }

    /** What History & storage shows from the TV's saved files: the clear-up rows, the saved chat stats, the cache's size. */
    static final class HistoryRows {
        final java.util.List<HistoryActions.Item> items;
        final int saved;
        final String cache;

        HistoryRows(java.util.List<HistoryActions.Item> items, int saved, String cache) {
            this.items = items;
            this.saved = saved;
            this.cache = cache;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof HistoryRows)) return false;
            HistoryRows r = (HistoryRows) o;
            return saved == r.saved && cache.equals(r.cache) && items.equals(r.items);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(items, saved, cache);
        }
    }

    private final Loaded<HistoryRows> historyRows = new Loaded<>();
    private int historyRequest;

    private void history() {
        title("History & storage", "What Sidestream remembers about your watching, and the space its saved files take, kept only on this TV. Clear any of it here.");
        final int request = ++historyRequest;
        final HistoryRows shown = historyRows.shown;
        final String wait = "history#" + request; // this read's own: an earlier one ending can't take its pill down
        if (historyRows.stale()) readHistory(null, () -> ProgressPill.of(this).end(wait), -1);
        if (shown == null) { // the first read: the pill says so, the rows come with it
            ProgressPill.of(this).begin(wait, I18n.t("Loading…"));
            return;
        }
        String lastGroup = null;
        for (HistoryActions.Item it : shown.items) { // the phone page shows the same list
            if (it.group != null && !it.group.equals(lastGroup)) group(it.group);
            lastGroup = it.group;
            clearRow(it.label, it.note, it.any, it.run);
        }
        link(I18n.f("Saved chat stats (%d)", shown.saved), shown.saved == 0 ? "Each stream's chat stats are saved when you leave it (Settings ▶ Chat ▶ Chat stats)"
                : "Choose one to see its stats", this::savedChatStats);
        group("Storage");
        link("Storage dashboard", null, () -> loadThenShow("storage", Diagnostics.Storage::new,
                storage -> diagnostics("Storage dashboard", storage.rows, java.util.Collections.emptyMap())));
        final int my = idx;
        row("Clear cache", "Saved pictures, emotes, hype maps and web pages · they download again when needed", shown.cache + " ›", () ->
                confirm(I18n.t("Clear cache") + "?", "🗑  Yes, clear it", () -> CacheLimit.clearAll(() -> {
                    if (!isDestroyed()) readHistory(null, this::cleared, my);
                })));
        choose(label("cacheMax"), note("cacheMax"), CacheLimit.label(CacheLimit.maxMb()),
                names(CacheLimit.SIZES_MB, CacheLimit::label), at(CacheLimit.SIZES_MB, CacheLimit.maxMb()), i -> CacheLimit.setMaxMb(CacheLimit.SIZES_MB[i]));
    }

    /**
     * Reads History & storage's rows in the background ({@code first}, e.g. a clear, runs there before), then on the
     * main thread runs {@code then} and redraws the section if anything changed: keeping {@code keepIdx} focused, or
     * where it was (-1).
     */
    private void readHistory(Runnable first, Runnable then, int keepIdx) {
        final int request = historyRequest;
        io.execute(() -> {
            if (first != null) try {
                first.run();
            } catch (RuntimeException e) { // nothing was cleared (or not all of it): say so, not "Cleared"
                Crashes.warn("History & storage: clear failed", e);
                main.post(() -> {
                    if (!isDestroyed()) Ui.notice(this, I18n.f("Couldn't clear it: %s", e.getClass().getSimpleName()));
                });
                return;
            }
            int saved = ChatStatsHistory.count();
            HistoryRows now = new HistoryRows(HistoryActions.items(store, saved), saved, Stats.bytes(CacheLimit.size()));
            main.post(() -> {
                if (then != null) then.run();
                if (isDestroyed() || isFinishing() || request != historyRequest || !HISTORY.equals(section)) return;
                if (!historyRows.loaded(now)) return;
                if (keepIdx >= 0) rebuild(keepIdx);
                else {
                    build(false);
                    if (!inNav && Ui.isInside(getCurrentFocus(), nav)) focusPane(); // ▶ was pressed before the first rows came
                }
            });
        });
    }

    /** Cleared or shown again from the phone page: the section that lists it is drawn again if it now says something else. */
    @Override
    public void savedChanged() {
        if (HISTORY.equals(section)) readHistory(null, null, -1);
        else if (WATCHING.equals(section) && store.hiddenChannels().size() != hiddenShown) build(false);
        else if (CATEGORIES.equals(section)) categoriesNow();
        else followsNow();
    }

    private void cleared() {
        if (!isDestroyed()) Ui.notice(this, I18n.t("Cleared"));
    }

    /** A row that asks first, then clears (in the background) and shows the section again. */
    private void clearRow(String label, String note, boolean any, Runnable clear) {
        final int my = idx;
        link(label, any ? note : I18n.t("Nothing to clear"), () -> {
            if (!any) return;
            confirm(I18n.t(label) + "?", "🗑  Yes, clear it", () -> readHistory(clear, this::cleared, my));
        });
    }

    /** Off, there's nothing to protect with a code and nothing to open: only the switch is here. */
    private void website() {
        WebAccess web = WebAccess.get();
        title("Companion website", "Change settings, add channels, back up and more with a phone or computer");
        toggle("Use the companion website", "While on, people on your network may be able to **change your settings** unless you **require a code**", web.siteOn(), web::turnSite);
        if (!web.siteOn()) return;
        toggle("Require a code for the website", "While on, a new browser has to **enter the code shown below**. The website **isn't encrypted**, so someone on your network could still intercept the code", web.codeOn(), web::turnCode);
        if (web.codeOn()) row(I18n.f("Code: %s", web.code), "Also under Phone & computer in the side menu. A new one is made each time Sidestream starts", null, () -> {
        });
        onWebsite("Open on a phone or computer", web.codeOn() ? "Shows the QR code, the address and the code to enter" : "Shows the QR code and the address", null);
    }

    private void about() {
        title("About & updates", null);
        under(Ui.rawText(this, "Sidestream " + BuildConfig.VERSION_NAME, 14, Ui.MUTED, false)); // which version this is, and nothing more
        final int my = idx;
        link("Check for updates", "Looks for a newer Sidestream on GitHub; your follows, settings and keys stay when it updates",
                () -> Updater.checkAndOffer(this)); // the same check as from the phone page
        toggle(label("autoUpdate"), note("autoUpdate"), Updater.autoCheck(), Updater::setAutoCheck);
        // Only on a TV that blocks it until allowed; gone once allowed (this section is built again on return).
        Intent allow = ReopenAfterUpdate.allowScreen(this);
        if (allow != null) link("Open again after updates", "Allow Sidestream here, so it comes back by itself after it updates", () -> {
            try {
                startActivity(allow);
            } catch (RuntimeException e) {
                Ui.notice(this, I18n.t("The TV's settings didn't open"));
            }
        });
        link("Diagnostics", null, () -> {
            java.util.Map<String, String> about = new java.util.HashMap<>();
            diagnostics("Diagnostics", Diagnostics.rows(about), about);
        });
        // A code to scan, as for every address the TV shows: many TVs have no browser to open it in.
        link("Sidestream on GitHub", "Report a problem or suggest a feature",
                () -> Sheet.qr(this, "Sidestream on GitHub", Updater.PROJECT, "https://" + Updater.PROJECT, null));
        group("Privacy");
        // Short points, one per line (each translated on its own); the phone & computer page shows the same.
        LinearLayout priv = new LinearLayout(this);
        priv.setOrientation(LinearLayout.VERTICAL);
        priv.setBackground(Ui.rounded(Ui.CARD, Ui.dp(this, 12)));
        priv.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 12));
        for (String line : PRIVACY) {
            TextView t = Ui.rawText(this, "•  " + I18n.t(line), 15, Ui.MUTED, false);
            t.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            priv.addView(t);
        }
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Ui.dp(this, 6);
        pane.addView(priv, plp);
    }

    // ---------------- helpers ----------------

    static String startLabel(String s) {
        if (s.equals("last")) return "Last live channel";
        if (s.startsWith("lineup:")) return I18n.f("Line-up \"%s\"", s.substring(7));
        return "Home";
    }

    static String liveSortLabel(String s) {
        return s.equals("newest") ? "Most recently started" : s.equals("name") ? "By name" : "Most viewers";
    }

    /** Moves Home's row {@code id} in the order saved now: the phone page may have changed it since this was drawn. */
    private void moveRow(String id, int step, int firstIdx) {
        List<String> now = store.homeRows(), o = movedRow(now, id, step);
        if (!o.equals(now)) store.setHomeRows(o);
        rebuild(firstIdx + o.indexOf(id));
    }

    /** {@code order} with {@code id} moved {@code step} places (up: less than 0), no further than the top or bottom. */
    static List<String> movedRow(List<String> order, String id, int step) {
        List<String> o = new ArrayList<>(order);
        int from = o.indexOf(id);
        if (from >= 0) Store.moveItem(o, from, Math.max(0, Math.min(o.size() - 1, from + step)));
        return o;
    }

    // ---------------- keys ----------------

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (Sheet.key(this, e)) return true;
        if (side.secondaryKey(e, false)) return true;
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN) {
            held = down && e.getRepeatCount() > 0;
            if (inNav) {
                if (!down) {
                    main.removeCallbacks(buildPane);
                    buildPane.run();
                } else {
                    int i = nav.indexOfChild(getCurrentFocus());
                    int to = SideBar.nextEntry(i, nav.getChildCount(), k == KeyEvent.KEYCODE_DPAD_DOWN);
                    if (to != i) nav.getChildAt(to).requestFocus();
                }
                return true;
            }
        }
        View f = getCurrentFocus();
        if (f != null && Ui.isInside(f, nav)) {
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down) focusPane();
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down && e.getRepeatCount() == 0) side.focus();
                return true;
            }
        } else if (f != null && Ui.isInside(f, pane)) {
            boolean atStart = !(f instanceof EditText) || ((EditText) f).getSelectionStart() == 0;
            if (k == KeyEvent.KEYCODE_DPAD_LEFT && atStart) {
                View next = android.view.FocusFinder.getInstance().findNextFocus((ViewGroup) f.getRootView(), f, View.FOCUS_LEFT);
                if (next == null || !Ui.isInside(next, pane)) {
                    // One level for one press: held (to reach a name's first letter), it would leave the page and then the section.
                    if (down && e.getRepeatCount() == 0) leavePane();
                    return true;
                }
            }
            if ((k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN) && android.view.FocusFinder.getInstance()
                    .findNextFocus(pane, f, k == KeyEvent.KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN : View.FOCUS_UP) == null) {
                // The first or last row: what's past it may still scroll in, but the highlight stays. Android would
                // take it to the section list, which hands it back: a flash there for every repeat of a held key.
                super.dispatchKeyEvent(e);
                return true;
            }
            if (k == KeyEvent.KEYCODE_BACK) {
                // Back from the settings goes to the section list first, from a page to its section's list before
                // that (a text box's keyboard closes first).
                if (down && e.getRepeatCount() == 0) {
                    if (Ui.keyboardShowing(this)) Ui.hideKeyboard(f);
                    else leavePane();
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }
}

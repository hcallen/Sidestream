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
    static final String EXTRA_SECTION = "section", EXTRA_PAGE = "page", EXTRA_PAGE_ROW = "pageRow", EXTRA_SUB = "sub", EXTRA_SUB_ROW = "subRow", EXTRA_IN_PANE = "inPane";

    static final String LANGUAGE = "language", SERVICES = "services", HOME = "home", WATCHING = "watching", LIVE = "live", CHAT = "chat",
            CHANNELS = "channels", ADD_CATEGORIES = "addcategories", TWITCH = "twitch", BACKUP = "backup", HISTORY = "history", WEBSITE = "website", ABOUT = "about";
    /** {id, icon (an {@link Icons} path), name}: the TV's Settings list, in order (the phone & computer page lists the same, but for {@link #tvOnly}). */
    static final String[][] SECTIONS = {
            {CHANNELS, Icons.ADD_PERSON, "Add channels"},
            {ADD_CATEGORIES, Icons.GRID, "Add categories"},
            {LANGUAGE, Icons.LANGUAGE, "Language"},
            {SERVICES, Icons.TV, "Services"},
            {HOME, Icons.LAYOUT, "Home screen"},
            {WATCHING, Icons.PLAY, "Playback"},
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
        if (CHAT.equals(id)) return !ChatMetric.services().isEmpty(); // no service with chat: nothing in it would do anything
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

    /** The screen's own icon and name, over its sections. */
    String[] heading() {
        return new String[]{Icons.SETTINGS, "Settings"};
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    /** Short reads of what's on the TV (saved stats, cache size) and TV sync; anything that waits on a service goes to {@link Workers}. */
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    Store store;
    private SideBar side;
    private SectionList nav;
    private LinearLayout pane;
    private ScrollView paneScroll, navScroll;
    /** The section list's side of the screen: its heading, and under it the list ({@link #navScroll}). */
    private View navPanel;
    private String section;
    /** Where focus goes after the next rebuild of the settings (-1: the first one). */
    private int focusAfter = -1;
    private static boolean languageJustChanged;
    /** The setting last highlighted in this section (-1: none yet, so {@link #firstRow}). */
    private int lastPaneIdx = -1;
    /** Where the highlight goes at first in this section: past the pills, where a list has some over it. */
    private int firstRow;
    private boolean started;
    /** True only while the user is actually navigating the left section list (never when a Sheet closes or pane rebuilds). */
    private boolean inNav = true;
    /** The setting the highlight was on when the screen was drawn anew; below 0: it wasn't among them. */
    private int cameBackTo = -1;
    /** True while rebuilding the right pane so removing its focused row never switches sections on the left. */
    private boolean building;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Provider.init(this);
        Ui.fullScreenBg(this);
        store = new Store(this);
        String s = b == null ? null : b.getString(EXTRA_SECTION);
        section = openSection(sections(), s);
        if (b != null && section.equals(s)) { // the page belongs to that section: none for one that's gone
            page = b.getString(EXTRA_PAGE); // one that isn't offered (any more) falls back to the section's list
            pageRow = b.getInt(EXTRA_PAGE_ROW);
            sub = b.getString(EXTRA_SUB);
            subRow = b.getInt(EXTRA_SUB_ROW);
            cameBackTo = b.getInt(EXTRA_IN_PANE, -1);
        }

        LinearLayout root = new LinearLayout(this);

        // The sections: the same panel, heading and entries as Home's menu (SideBar), so the two menus match.
        LinearLayout left = SideBar.column(this);
        android.widget.ImageView gear = new android.widget.ImageView(this);
        gear.setImageDrawable(Icons.drawable(this, heading()[0], 28));
        gear.setImageTintList(ColorStateList.valueOf(Ui.TEXT));
        gear.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        LinearLayout head = SideBar.header(this, gear, heading()[1]);
        left.addView(head);
        // Straight under the heading, no line about the keys (owner, 2026-12-29): the sections stand on the same rows
        // as the main menu's entries beside them (its icons and these line up).
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        navLabels.add(head.getChildAt(1));
        nav = new SectionList(this);
        nav.setOrientation(LinearLayout.VERTICAL);
        list.addView(nav);
        // A lighter panel than the main menu, so the section list stands apart from it. The heading stays where it is
        // and the list scrolls under it, by whole rows (SideBar.snapToRows).
        navScroll = SideBar.panel(this, list, null); // its panel is drawn once, under its heading too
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
        left.setBackground(Ui.paneBg(this, Ui.SECTION_PANEL, true, true));
        left.addView(navScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        navPanel = left;
        root.addView(left, new LinearLayout.LayoutParams(Ui.dp(this, SideBar.OPEN_DP), ViewGroup.LayoutParams.MATCH_PARENT));

        paneScroll = new ScrollView(this);
        paneScroll.setVerticalScrollBarEnabled(false);
        paneScroll.setClipToPadding(false);
        paneScroll.setPadding(0, Ui.dp(this, 24), 0, Ui.dp(this, 32));
        pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        paneScroll.addView(pane);
        faces = new RowFaces(this, paneScroll, pane);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(Ui.dp(this, 36), 0, Ui.dp(this, 40), 0); // not margins: the shadow at its left edge meets the panel
        right.setBackground(Ui.paneBg(this, 0, true, false));
        right.addView(paneScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(right, plp);
        side = SideBar.secondary(this, () -> {
            savedChanged(); // what this page lists, read anew: only what changed is drawn again
            LiveRefresh.run(this, java.util.Collections.emptyList(), r -> followsNow()); // Following's lines say who is live
        });
        side.makesRoom = true; // the settings stand beside the open main menu, in place of the sections
        side.toContent = this::focusTop; // back from the main menu: back at the top section, not the old spot
        side.asItWas = () -> focusTop(menuFrom != null && hasSection(menuFrom) ? menuFrom : sections()[0][0]); // Back from another screen: the section it was at
        setContentView(side.wrap(root));
        root.getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {
            if (now == null) return;
            if (building) return; // the settings are drawn again: the highlight is back among them before anything shows
            // One menu at a time (owner, 2026-12-29): the section list is gone while the main menu is open.
            navPanel.setVisibility(side.contains(now) ? View.GONE : View.VISIBLE);
        });

        listSections();
    }

    /** The section to show of those offered: {@code open}, or the first when this screen doesn't have that one (any more). */
    static String openSection(String[][] offered, String open) {
        for (String[] sec : offered) if (sec[0].equals(open)) return open;
        return offered[0][0];
    }

    /** The services shown may have changed (on the website): the sections they bring or take, and out of the open one when it went (true). */
    private boolean sectionsNow() {
        String to = openSection(sections(), section);
        boolean gone = !to.equals(section);
        if (gone) {
            View f = getCurrentFocus();
            boolean here = f != null && (Ui.isInside(f, nav) || Ui.isInside(f, pane));
            section = to;
            page = null;
            sub = null;
            if (here) focusNav(); // before its row goes: the highlight is never on something that is taken away
            focusAfter = -1;
            lastPaneIdx = -1;
            build(true);
        }
        listSections();
        return gone;
    }

    /** Lists the sections offered now. Called again when a service is shown or hidden: only what that adds or takes away is touched. */
    private void listSections() {
        List<String[]> now = java.util.Arrays.asList(sections());
        for (int i = nav.getChildCount() - 1; i >= 0; i--) {
            View item = nav.getChildAt(i);
            boolean stays = false;
            for (String[] sec : now) stays |= sec[0].equals(item.getTag());
            if (stays) continue;
            navLabels.remove(((ViewGroup) item).getChildAt(1));
            nav.removeViewAt(i);
        }
        for (int i = 0; i < now.size(); i++) {
            String[] sec = now.get(i);
            View there = nav.getChildAt(i);
            if (there != null && sec[0].equals(there.getTag())) continue;
            View item = navItem(sec[0], sec[1], sec[2]);
            nav.addView(item, i);
            View label = ((ViewGroup) item).getChildAt(1);
            label.setVisibility(navOpened ? View.VISIBLE : View.GONE); // as the rest of the list is now
            navLabels.add(label);
        }
        nav.lineUnder = setApart(sections()) - 1;
    }

    /**
     * The sections, one under the other. A thin line sets the ones that add apart from the settings (owner,
     * 2026-12-25: no empty row there). It is drawn in the room every row has under it, not a view of its own: the
     * list's places stay the sections', and every section stays on the main menu's rows.
     */
    private static final class SectionList extends LinearLayout {
        private int lineUnder = -1; // the place of the section the line is under; none below 0
        private final android.graphics.Paint line = new android.graphics.Paint();

        SectionList(Context c) {
            super(c);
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
        notePlace();
        if (!inNav) out.putInt(EXTRA_IN_PANE, Math.max(0, lastPaneIdx)); // a change on the phone page draws the screen anew: the highlight stays where it was
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean built = started && sectionsNow(); // the website may have changed the services while another screen was in front
        boolean inPane = notePlace();
        Sheet open = Sheet.current(this);
        // Back on the list of follows (from a channel's screen): its 200 rows stay, only what changed is touched.
        if (!built) {
            if (FOLLOWED.equals(section) && followCount != null && followCount.getParent() == pane) {
                if (!followsNow()) followCheck();
                faces.retry();
            } else build();
        }
        if (!started && languageJustChanged) {
            // Reopened in the new language: stay on the Language row (the first row of Language).
            languageJustChanged = false;
            started = true;
            inNav = false;
            focusAfter = 0;
            focusPane();
        } else if (!started && cameBackTo >= 0) {
            started = true;
            focusAfter = cameBackTo;
            focusPane();
        } else if (!started) {
            started = true;
            inNav = true;
            View n = nav.findViewWithTag(section);
            if (n != null) n.requestFocus();
        } else if ((inPane || !inNav) && open == null) focusPane(); // a menu left open keeps the highlight, and gives it back as it closes
        if (open != null) open.refresh(); // a channel looked at from the clean-up may have been unfollowed there
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        faces.close();
        super.onDestroy();
    }

    // ---------------- layout ----------------

    private View navItem(String id, String icon, String label) {
        View t = SideBar.entry(this, icon, label, Ui.CARD_FOCUS);
        t.setTag(id);
        t.setOnFocusChangeListener((v, has) -> {
            if (building) return; // the settings are drawn again and take the highlight back: the list stays as it is
            // The first section: back to the very top, so the heading shows again (as on Home's menu).
            if (has && nav.indexOfChild(v) == 0) SideBar.revealHeading(navScroll);
            else if (has) SideBar.snapToRows(navScroll, v);
            if (has && !inNav && !side.isOpen()) {
                // Focus fell onto the left list when a Sheet closed or a row rebuilt: stay in this section's right pane.
                main.post(() -> {
                    if (!inNav && !side.isOpen() && !Sheet.isOpen(this)) focusPane();
                });
                return;
            }
            if (has && !id.equals(section)) {
                section = id;
                entering = false;
                page = null;
                sub = null;
                focusAfter = -1;
                lastPaneIdx = -1;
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

    /** ▶ was pressed on a section whose rows aren't there yet: the highlight goes in with them. */
    private boolean entering;

    private void focusPane() {
        buildPane.run(); // ▶ or OK before a held key's section was built
        inNav = false;
        int want = focusAfter >= 0 ? focusAfter : lastPaneIdx >= 0 ? lastPaneIdx : firstRow;
        View v = pane.findViewWithTag(rowToFocus(want, idx));
        if (v != null && v.getVisibility() != View.VISIBLE) v = pane.findViewWithTag(rowOf(want, homeAt)); // an icon that has nothing to do there any more
        if (v == null) v = pane.findViewWithTag(0);
        focusAfter = -1;
        if (v == null) { // nothing followed yet: only a text to read, so the highlight stays on the section
            focusNav();
            entering = HISTORY.equals(section) && historyRows.shown == null; // its rows are still being read: in as they come
            return;
        }
        navOpen(false); // before the highlight moves: the rows are laid out once, at the width they keep
        lastPaneIdx = v.getTag() instanceof Integer ? (Integer) v.getTag() : 0;
        v.requestFocus();
        styleNav();
    }

    /** The row to highlight: the one wanted, or the last there is when it has gone (the last name on a list shown again). */
    static int rowToFocus(int want, int rows) {
        return Math.max(0, Math.min(want, rows - 1));
    }

    /**
     * Whether the highlight is among the settings. Its place there is kept, to come back to: also a text box's, a
     * button's or a pill's.
     */
    private boolean notePlace() {
        View f = getCurrentFocus();
        if (f == null || !Ui.isInside(f, pane)) return false;
        if (f.getTag() instanceof Integer) lastPaneIdx = (Integer) f.getTag();
        return true;
    }

    private void focusNav() {
        notePlace();
        inNav = true;
        navPanel.setVisibility(View.VISIBLE); // first: nothing in a hidden list takes the highlight
        navOpen(true);
        View n = nav.findViewWithTag(section);
        if (n != null) n.requestFocus();
        styleNav();
    }

    /** Back from the main menu: start at the top section and top setting rather than remembering the old spot. */
    private void focusTop() {
        focusTop(sections()[0][0]);
    }

    /** The section that was open as the main menu was entered. */
    private String menuFrom;

    private boolean hasSection(String id) {
        for (String[] s : sections()) if (s[0].equals(id)) return true;
        return false;
    }

    /** Back at {@code target}, at the top of both lists. */
    private void focusTop(String target) {
        boolean changed = !target.equals(section);
        section = target;
        focusNav();
        if (target.equals(sections()[0][0])) SideBar.revealHeading(navScroll);
        resetTo(target, changed);
    }

    /** Reset the right side to {@code target} at the top of its list without moving focus. */
    private void resetTo(String target, boolean force) {
        boolean changed = force || paneStale || !target.equals(section) || page != null || sub != null || homeOpen != null;
        section = target;
        page = null;
        sub = null;
        homeOpen = null;
        focusAfter = -1;
        lastPaneIdx = -1;
        main.removeCallbacks(buildPane);
        paneStale = false;
        if (changed) build(true);
        else paneScroll.scrollTo(0, 0);
        styleNav();
    }

    /** The section list's heading and names: what goes while it is a rail of icons. */
    private final List<View> navLabels = new ArrayList<>();
    private boolean navOpened = true;

    /**
     * The section list opened out with its names, or a rail of icons while the highlight is in a section's settings,
     * which get the room: as the main menu beside it does. Laid out again only when the side changes.
     */
    private void navOpen(boolean on) {
        if (navOpened == on) return;
        navOpened = on;
        SideBar.open(this, navPanel, navLabels, on);
    }

    /**
     * Chat's pages, {id, name, what is on it}: each group of its settings has a page of its own, listed by the
     * section under the two switches for chat itself, in the order the player's Chat options have. OK opens one; Back (or ◀) returns to the list, on the row it was opened from.
     */
    static final String[][] CHAT_PAGES = {
            {"place", "Position & size", "Where chat sits and how big it is"},
            {"highlights", "Highlights", "Choose which messages stand out and pick their colors"},
            {"messages", "Messages", "Choose which messages and chatters show in chat"},
            {"look", "Appearance", "Badges and profile pictures plus the background over the video"},
            {"stats", "Chat stats", "Collect chat stats and pick what the panel shows"},
    };

    /** The menu on Chat stats that picks the panel's rows (owner, 2026-12-29: in Chat stats, not beside it), {id, name, what it does}: the website's part of the same name. */
    static final String[] STAT_ROWS = {"statRows", "Stats to show", "Pick the rows the panel shows. Which ones a stream has depends on its service"};

    /** Whether there are rows to pick: while stats are collected, where a service shown has chat. */
    static boolean statRowsOffered(boolean collectsStats, boolean chatServices) {
        return collectsStats && chatServices;
    }

    /** The menu on Messages with the usernames never shown (owner, 2026-12-29), {id, name, what it does}; only where a service shown has chat. */
    static final String[] HIDDEN_CHATTERS = {"hidden", "Hidden chatters", "Usernames whose messages never show"};

    /** What is said under each highlight's row on the Highlights page: what its menu's switch says, or for the words what the list does. */
    static String highlightNote(Highlight h) {
        switch (h) {
            case PINNED: return note(Store.PINNED_MESSAGES);
            case MENTION: return note("streamerMentions");
            case SUPPORT: return note("supportHighlight");
            case REMOVED: return note("highlightRemoved");
            default: return "Highlights messages with words you pick";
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
    /** The menu open on that page (a highlight's, on Highlights: {@link Highlight#id}; {@link #HIDDEN_CHATTERS} on Messages; {@link #STAT_ROWS} on Chat stats; null: the page's own list), and the row it was opened from. */
    private String sub;
    private int subRow;
    /** The menu or page being closed, while the list it was opened from is built again, and the row to go back to there. */
    private String leaving;
    private int backRow;

    /** The next row's number, for the row that opens the menu or page {@code id}: Back from it comes here, also when rows above it came or went meanwhile (from the phone page). */
    private int opener(String id) {
        if (id.equals(leaving)) backRow = idx;
        return idx;
    }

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
        boolean menu = sub != null;
        leaving = menu ? sub : page;
        backRow = menu ? subRow : pageRow; // should its row be gone: the place it had
        if (menu) sub = null;
        else page = null;
        focusAfter = backRow;
        build(true);
        focusAfter = backRow; // where its row is now
        leaving = null;
        focusPane();
    }

    /** Left (or Back) out of the settings: from a page's menu to the page, from a page to its section's list, from there to the sections. */
    private void leavePane() {
        if (page != null) closePage();
        else if (inOpenRow(getCurrentFocus())) {
            int at = homeAt + store.homeRows().indexOf(homeOpen) * SLOTS;
            homeOpen = null;
            rebuild(at);
        } else focusNav();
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
        field.setTextSize(Sp.TEXT);
        field.setSingleLine(true);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setBackground(Ui.fieldBg(this, Ui.CARD, 2));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        boxes.put(key, field);
        return field;
    }

    private void confirm(String question, String yes, Runnable run) {
        Ui.confirm(this, question, yes, run);
    }

    /** Rebuilds the right side for the chosen section. */
    private void build() {
        build(false);
    }

    private void build(boolean resetScroll) {
        boolean refocus = notePlace();
        int keep = focusAfter;
        building = true;
        try {
            for (java.util.Map.Entry<String, EditText> e : boxes.entrySet()) drafts.keep(e.getKey(), e.getValue().getText().toString());
            boxes.clear();
            faces.clear();
            pane.removeAllViews();
            idx = 0;
            firstRow = 0;
            if (!HOME.equals(section)) homeOpen = null; // closed again the next time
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
        build(false); // the highlight goes back to it here when it was among the settings
        focusAfter = -1; // under an open menu it wasn't: nothing pulls it here later, from wherever it is by then
        if (!inNav && !Sheet.isOpen(this) && !Ui.isInside(getCurrentFocus(), pane)) focusPane();
    }

    private int idx;

    private void title(String t, String sub) {
        TextView h = Ui.title(this, t);
        pane.addView(h);
        if (sub != null) under(Ui.text(this, sub, Sp.TEXT, Ui.MUTED, false));
        iconsAt = pane.getChildCount();
    }

    /** What the icons under a setting's name mean, said once at the top of each page that has some (owner, 2026-12-29), on the website too. */
    static final String ICONS_NOTE = "Settings with service icons only affect those services.";
    /** Where on this page that goes, under its description; -1 once it is there. */
    private int iconsAt = -1;

    private void sayIcons() {
        if (iconsAt < 0) return;
        TextView line = Ui.text(this, ICONS_NOTE, Sp.TEXT, Ui.MUTED, false);
        line.setPadding(0, 0, 0, Ui.dp(this, 6));
        pane.addView(line, iconsAt);
        iconsAt = -1;
    }

    /** The line under a screen's title; made by the caller, so one that isn't put into the TV's language (a count, the version) can be given as it is. */
    private TextView under(TextView line) {
        line.setText(KeyHints.inText(line.getText()));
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
        return row(name(label), small(note), value, run);
    }

    /** A setting's name, in the TV's language. */
    private TextView name(String label) {
        return Ui.text(this, label, Sp.NAME, Ui.TEXT, true);
    }

    /** The same with a colour's swatch in front of its value (0: none). */
    private void row(String label, View note, String value, int color, Runnable run) {
        LinearLayout r = (LinearLayout) row(name(label), note, value + " ›", run);
        if (color == 0) return;
        r.getChildAt(1).setPadding(0, 0, 0, 0); // the swatch keeps the value's distance from the words instead
        View dot = Ui.swatch(this, color, 18, 10);
        ((LinearLayout.LayoutParams) dot.getLayoutParams()).setMarginStart(Ui.dp(this, 16));
        r.addView(dot, 1);
    }

    /** The line under a setting's name; null when there is nothing to say. */
    private TextView small(String note) {
        TextView small = note == null || note.isEmpty() ? null : Ui.text(this, note, Sp.SMALL, Ui.MUTED, false);
        if (small != null) small.setText(KeyHints.inText(note.contains("**") ? Ui.bold(I18n.t(note), false) : small.getText()));
        return small;
    }

    /** The same with its name and the line under it as given: a channel's name isn't put into the TV's language. */
    private View row(View label, View note, String value, Runnable run) {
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
            TextView v = Ui.value(this, value, Sp.TEXT);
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
        String[][] t = {
                {"watchTogether", "Watch together in Live now and groups", "Shows a multi-view card when two or more followed channels are live"},
                {"lowMemory", "Low memory mode", "Helps TVs with little memory run smoothly. Streams may pause more on a slow connection"},
                {"autoRecover", "Recover frozen streams", "Retries a frozen stream up to three times"},
                {"autoNext", "Play the next past stream", "When a past stream or video ends it plays the channel's next newer one. Uses Watch later if none is left"},
                {"captions", "Closed captions", "Shows subtitles when available"},
                {"seekStep", "Seek step", "How far each tap of ◀ or ▶ jumps in past streams and videos"},
                {"maxQuality", "Highest quality", "For a single stream. Lower it on a slow connection"},
                {"catchUp", "Catch-up speed", "How fast \"Catch up to live\" plays until you reach live"},
                {"alerts", "Pop-up when a channel you follow goes live", "Press OK to switch to the channel or hold OK to watch it beside your stream"},
                {"liveSort", "Sort", "Which live streams come first. Following and your groups use this too"},
                {"liveRaid", "When a streamer raids", "What to do when a streamer sends viewers to another channel. Requires sign-in"},
                {"liveEnd", "When a live stream ends", "What to do when there's no raid to follow"},
                {"liveEndAlone", "When a live stream ends", "What to watch next"},
                {"cacheMax", "Max cache size", "Deletes the oldest saved files first when full"},
                {"liveRefreshInfo", "Show when Sidestream checks who's live", "Shows a pop-up at the bottom of the home screen while checking"},
                {"liveCheckedInfo", "Show when Sidestream last checked", "Shows the time since the last check at the top of the home screen"},
                {"liveCheck", "Check who's live", "How often Live now and live pop-ups look for channels going live"},
                {"liveChat", "Live chat", "Shows chat on live streams"},
                {"chatReplay", "Chat replay on past streams", "Shows a past stream's chat in time with the video"},
                {"hypeMap", "Hype map", "Shows how busy a past stream's chat was"},
                {"clipsShown", "Clips", "Marks where people made clips of a past stream"},
                {"skipMuted", "Skip muted parts", "Skips parts of a past stream muted for copyright"},
                {"replaysShown", "Most replayed", "Marks the parts people replay most"},
                {"evenVolume", "Even volume", "Plays loud and quiet streams at about the same volume"},
                {"chatPosition", "Chat position", "Where chat sits on the screen. With several streams it's always beside them"},
                {"chatWidth", "Chat width", "How wide chat is"},
                {"chatSize", "Chat text size", null},
                {"chatBackground", "Chat background", "What's behind chat when it's over the video"},
                {"chatBadges", "Show chat badges", "Shows icons such as moderator and subscriber before names"},
                {"chatAvatars", "Show profile pictures", "Shows chatters' profile pictures before their names"},
                {"streamerMentions", "Highlight streamer mentions", "Highlights messages that @mention the streamer"},
                {"mentionColor", "Streamer mention color", "The color of the box around messages that @mention the streamer"},
                {"supportHighlight", "Highlight support", "Highlights support messages such as subs and tips"},
                {"supportColor", "Support message color", "The color of the box around support messages"},
                {Store.PINNED_MESSAGES, "Show pinned messages", "Keeps pinned messages at the top of live chat"},
                {"pinnedColor", "Pinned message color", "The color of the box around the pinned message"},
                {"wordColor", "Highlighted word color", "The color of the box around messages with a highlighted word"},
                {"highlightRemoved", "Highlight removed messages", "Highlights messages that moderators removed"},
                {"removedColor", "Removed message color", "The color of the box around removed messages"},
                {"emoteOnly", "Show emote-only messages", "Shows messages with only emotes or emoji"},
                {"showSupport", "Show support", "Shows support messages such as subs and tips"},
                {"hiddenReplies", "Hide replies and mentions of hidden chatters", "Hides messages that reply to or @mention a hidden chatter"},
                {"bots", "Show bots & !commands", "Shows messages from bots and commands sent to them"},
                {"showRemoved", "Show removed messages", "Shows messages that moderators removed"},
                {"chatStats", "Collect chat stats", "Keeps count of chat activity while you watch"},
                {"chatStatsShown", "Show chat stats", "Shows the chat stats panel over the video"},
                {"chatStatsPosition", "Chat stats position", "Which corner it appears in"},
                {"chatStatsKeep", "Saved chat stats to keep", null},
                {"healthShown", "Show stream health", "Shows how well the stream is playing"},
                {"healthPosition", "Stream health position", "Which corner it appears in"},
                {"deviceShown", "Show device status", "Shows how hard your TV is working"},
                {"devicePosition", "Device status position", "Which corner it appears in"},
                {"streamersOnly", "Only channels that have streamed live", "Skips channels that never streamed live when you add or import"},
                {"importDays", "Last streamed within", "Skips channels that haven't been live in this time when you add or import"},
                {"inactiveDays", "Inactive after", "How long without a live stream counts as inactive"},
                {"inactiveVideos", "Posted videos count too", "Keeps channels that posted a video in that time"},
                {"findInactive", "Find inactive channels", "Finds channels that stopped streaming. Asks before unfollowing any"},
                {"keepSessions", "Session logs to keep", null},
                {"keepCrashes", "Crash reports to keep", null},
                {"autoUpdate", "Check for updates automatically", "Checks once a day when Sidestream opens"},
        };
        for (String[] r : t) TEXT.put(r[0], new String[]{r[1], r[2]});
    }

    /** Shared section intros used by both TV Settings and the companion website. */
    static final String LANGUAGE_NOTE = "The language of Sidestream's menus.";
    static final String SERVICES_NOTE = "Choose which services appear in Sidestream. Channels on hidden services stay followed.";
    static final String CHAT_NOTE = "How live chat and chat replay look and work.";

    /** About & updates' cards to read, on the TV and the website, as WorldTV's (owner, 2026-12-29): each a title, then its sentences. */
    static final String[][] PRIVACY = {
            {"Nothing is tracked", "No ads or tracking. Sidestream has no servers.", "Any ads you see come straight from the streaming services."},
            {"Kept on this TV", "Everything you save stays on this TV unless you sync it to another TV or save a backup."},
            {"Over the internet", "Sidestream only connects to streaming and emote services and to GitHub for updates.",
                    "Those services may keep their own records such as your IP address and what you watch."},
            {"On your home network", "The companion website stays off until you turn it on. It only answers devices on your home network. When a code is required only browsers with that code can use it."},
    }, LICENSE = {
            {"Sidestream", "Copyright 2026 hcallen.", "Free for noncommercial use under the PolyForm Noncommercial License 1.0.0."},
            {"Open-source parts", "AndroidX and Media3, Material icons, Guava, Kotlin, and JSpecify under the Apache License 2.0.", "Project Nayuki's QR Code generator under the MIT License."},
    };

    /** One of those cards' texts, in the language {@code t} puts them in. */
    static String said(String[] note, java.util.function.UnaryOperator<String> t) {
        String[] parts = new String[note.length - 1];
        for (int i = 0; i < parts.length; i++) parts[i] = t.apply(note[i + 1]);
        return I18n.sentences(parts);
    }

    static String label(String id) {
        return TEXT.get(id)[0];
    }

    static String note(String id) {
        return TEXT.get(id)[1];
    }

    private View toggle(String label, String note, boolean value, Setter setter) {
        return toggle(name(label), small(note), value, setter);
    }

    private View toggle(View label, View note, boolean value, Setter setter) {
        final int my = idx;
        return switched(row(label, note, null, () -> {
            setter.set(!value);
            rebuild(my);
        }), value);
    }

    /** The switch at the end of a setting's row, or of a row of Home. */
    private View switched(View row, boolean on) {
        View s = Ui.onOff(this, on);
        ((LinearLayout.LayoutParams) s.getLayoutParams()).setMarginStart(Ui.dp(this, 16));
        ((LinearLayout) row).addView(s);
        return row;
    }

    /** A switch by its id in {@link #TEXT}, with the icons of the services it is for when it isn't for all of them. */
    private View toggle(String id, boolean value, Setter setter) {
        return toggle(name(label(id)), about(id), value, setter);
    }

    /** What is said under a setting's name, by its id: after the icons of the services it is for, when it isn't for all of them. */
    private View about(String id) {
        return about(SettingGates.iconRows(id), note(id));
    }

    private View about(List<Service> services, String said) {
        return about(services == null ? null : java.util.Collections.singletonMap("", services), said);
    }

    private View about(java.util.Map<String, List<Service>> services, String said) {
        if (services == null) return small(said);
        sayIcons();
        return servicesLines(services, said);
    }

    /** What is said under a highlight's row: its switch's words and icons, or for the words what the list does. */
    private View about(Highlight h) {
        switch (h) {
            case PINNED: return about(Store.PINNED_MESSAGES);
            case MENTION: return about("streamerMentions");
            case SUPPORT: return about("supportHighlight");
            case REMOVED: return about("highlightRemoved");
            default: return about(SettingGates.iconRows("highlightWords"), highlightNote(h));
        }
    }

    /**
     * Under a setting's name: the icon of each service it is for ({@link SettingGates#iconRows}: with "Live chat" and
     * "Chat replay" before them where those differ) and, on a row of its own as on the website, {@code more} if there
     * is something to add (owner, 2026-12-29).
     */
    private View servicesLines(java.util.Map<String, List<Service>> services, String more) {
        LinearLayout lines = new LinearLayout(this);
        lines.setOrientation(LinearLayout.VERTICAL);
        for (java.util.Map.Entry<String, List<Service>> e : services.entrySet()) {
            LinearLayout icons = new LinearLayout(this);
            icons.setGravity(Gravity.CENTER_VERTICAL);
            icons.setPadding(0, Ui.dp(this, 5), 0, 0);
            if (!e.getKey().isEmpty()) {
                TextView where = Ui.text(this, e.getKey(), Sp.SMALL, Ui.MUTED, false);
                float widest = 0; // the icons of both rows, and of the settings above and below, begin at the same place
                for (String s : SettingGates.CHATS) widest = Math.max(widest, where.getPaint().measureText(I18n.t(s)));
                icons.addView(where, new LinearLayout.LayoutParams((int) Math.ceil(widest) + Ui.dp(this, 12), ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            for (Service s : e.getValue()) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
                lp.rightMargin = Ui.dp(this, 8);
                icons.addView(ServiceIcons.badge(this, s, 18, false), lp);
            }
            lines.addView(icons);
        }
        View said = small(more);
        if (said != null) {
            said.setPadding(0, Ui.dp(this, 3), 0, 0);
            lines.addView(said);
        }
        return lines;
    }

    static String pastDaysLabel(int d) {
        return d == 0 ? I18n.t("Any age") : d == 1 ? I18n.t("Last day") : I18n.f("Last %d days", d);
    }

    /** A setting with choices: two or three short ones stand in the row, and OK moves to the next; any others are a list that OK opens, the current one ticked. */
    private void choose(String label, String note, String value, String[] names, int current, java.util.function.IntConsumer pick) {
        choose(label, note, value, names, null, current, pick);
    }

    /** By its id in {@link #TEXT}, with the icons of the services it is for when it isn't for all of them. */
    private void choose(String id, String value, String[] names, int current, java.util.function.IntConsumer pick) {
        choose(label(id), about(id), value, names, null, current, pick);
    }

    /** With a picture before each choice ({@link Icons} paths, in the names' order). */
    private void choose(String label, String note, String value, String[] names, String[] icons, int current, java.util.function.IntConsumer pick) {
        choose(label, small(note), value, names, icons, current, pick);
    }

    private void choose(String label, View note, String value, String[] names, String[] icons, int current, java.util.function.IntConsumer pick) {
        final int my = idx;
        View all = icons == null && current >= 0 ? Ui.segments(this, names, current) : null;
        if (all != null) {
            LinearLayout r = (LinearLayout) row(name(label), note, null, () -> {
                pick.accept((current + 1) % names.length);
                rebuild(my);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(Ui.dp(this, 16));
            r.addView(all, lp);
            return;
        }
        Choice choice = new Choice(current, pick, () -> rebuild(my));
        row(name(label), note, value + " ›", () -> Ui.choiceSheet(this, label.replaceAll("^[^\\p{L}]+", ""), names, icons, current, choice::select, choice::close));
    }

    /**
     * The colour of a highlight's outline (where its service is shown): a list of the colours, a swatch before each. Always
     * there, also while that highlight is switched off (owner, 2026-12-28).
     */
    private void colorRow(Highlight h) {
        if (!SettingGates.offered(h.key)) return;
        final int my = idx;
        int now = store.highlightColor(h);
        Choice choice = new Choice(at(Highlight.COLORS, now), i -> store.setHighlightColor(h, Highlight.COLORS[i]), () -> rebuild(my));
        row(label(h.key), small(note(h.key)), Highlight.colorName(now), now, () -> Ui.colorSheet(this, h, now, choice::select, choice::close));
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
        title("Language", LANGUAGE_NOTE);
        String[] langNames = new String[I18n.CODES.length];
        for (int k = 0; k < langNames.length; k++) langNames[k] = I18n.name(I18n.CODES[k]);
        choose("Menu language", null, I18n.name(store.language()), langNames,
                Arrays.asList(I18n.CODES).indexOf(store.language()), i -> {
            String next = I18n.CODES[i];
            store.setLanguage(next);
            I18n.set(this, next);
            languageJustChanged = true;
            recreate();
        });
    }

    private void services() {
        title("Services", SERVICES_NOTE);
        for (Service s : Service.values()) {
            boolean shown = Provider.shown(s);
            String note = shown && !Provider.of(s).ready() ? Provider.of(s).notReadyReason() : null;
            LinearLayout r = (LinearLayout) toggle(name(s.label), small(note), shown, on -> {
                if (!on) {
                    int count = 0;
                    for (Service x : Service.values()) if (Provider.shown(x)) count++;
                    if (count <= 1) {
                        Ui.notice(this, I18n.t("Keep at least one service"));
                        return;
                    }
                }
                Provider.setShown(s, on);
                listSections();
            });
            badged(r, s);
        }
        hiddenChannels();
    }

    /** Puts a service's badge in front of a row's words (a service's own row, a category's). */
    private View badged(View row, Service s) {
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22));
        ilp.rightMargin = Ui.dp(this, 12);
        ((LinearLayout) row).addView(ServiceIcons.badge(this, s, 22, false), 0, ilp);
        return row;
    }

    private void home() {
        title("Home screen", "The icons beside a row open its settings or move it.");
        List<String> starts = new ArrayList<>(Arrays.asList("home", "last"));
        for (Store.Lineup l : store.lineups()) starts.add("lineup:" + l.name);
        String[] startNames = new String[starts.size()];
        for (int k = 0; k < startNames.length; k++) startNames[k] = startLabel(starts.get(k));
        choose("When Sidestream starts", "What opens first", startLabel(store.startScreen()), startNames,
                starts.indexOf(store.startScreen()), i -> store.setStartScreen(starts.get(i)));
        toggle("watchTogether", store.watchTogetherCard(), store::setWatchTogetherCard);
        group("Rows");
        List<String> order = store.homeRows();
        homeAt = idx;
        final int count = order.size();
        openFrom = openTo = homeAt + count * SLOTS;
        for (int i = 0; i < count; i++) homeRow(order.get(i), i, count);
        idx = openTo;
        final int my = idx;
        link("Reset to default order", "Turns every row on and restores the original order", () -> {
            store.resetHomeRows();
            rebuild(my);
        });
    }

    /** Home's row (its id) whose own settings are open under it; null: none. */
    private String homeOpen;
    /** The places (tags) on the Home screen page: of the first row, {@link #SLOTS} for each, and after the last row's those of the open settings, from and up to. */
    private int homeAt, openFrom, openTo;
    /** What a row of Home has beside each other, always in the same place, so the highlight finds it again after a move: the row, its settings, up, down. */
    static final int SLOTS = 4, ROW = 0, GEAR = 1, UP = 2, DOWN = 3;

    /** Which icon the highlight goes to once a row was moved by {@code step} and is at {@code pos} of {@code count}: the same one, or at an end the one that moves it back. */
    static int slotAfter(int step, int pos, int count) {
        return step < 0 ? (pos > 0 ? UP : DOWN) : pos < count - 1 ? DOWN : UP;
    }

    /** The row of Home that the place {@code at} belongs to, when the first one is at {@code homeAt}. */
    static int rowOf(int at, int homeAt) {
        return at - (at - homeAt) % SLOTS;
    }

    /** One row of Home at {@code pos}: OK turns it on or off, the icons beside it open its settings (when it has any and is on) and move it. */
    private void homeRow(String id, int pos, int count) {
        final int at = homeAt + pos * SLOTS;
        boolean shown = store.homeRowShown(id);
        List<RowOption> options = RowOption.of(store, id);
        if (options.isEmpty() && id.equals(homeOpen)) homeOpen = null; // turned off: its settings go with it
        boolean open = id.equals(homeOpen);
        idx = at;
        View row = switched(row((pos + 1) + ".  " + Store.homeRowLabel(id), null, null, () -> {
            store.setHomeRowShown(id, !shown);
            rebuild(at);
        }), shown);
        ViewGroup.LayoutParams whole = row.getLayoutParams();
        pane.removeView(row);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.addView(row, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView gear = beside(line, Icons.SETTINGS, "Settings", at + GEAR, !options.isEmpty(), () -> {
            homeOpen = open ? null : id;
            rebuild(open ? at + GEAR : homeAt + count * SLOTS); // opened: on the first of them
        });
        CompactChip.active(gear, open);
        beside(line, Icons.UP, "Move up", at + UP, pos > 0, () -> moveHome(id, -1));
        beside(line, Icons.DOWN, "Move down", at + DOWN, pos < count - 1, () -> moveHome(id, 1));
        pane.addView(line, whole);
        if (!open) return;
        int from = pane.getChildCount();
        idx = openFrom;
        for (RowOption o : options) choose(o.label, o.note, o.current() < 0 ? "" : o.names[o.current()], o.names, o.current(), i -> o.set.accept(o.values[i]));
        openTo = idx;
        for (int i = from; i < pane.getChildCount(); i++) ((LinearLayout.LayoutParams) pane.getChildAt(i).getLayoutParams()).setMarginStart(Ui.dp(this, 24));
    }

    /** An icon at the end of a row of Home; its room stays empty when it has nothing to do there, so the others line up. */
    private TextView beside(LinearLayout line, String icon, String name, int at, boolean works, Runnable run) {
        TextView b = GroupBar.iconPill(this, icon);
        b.setContentDescription(I18n.t(name));
        b.setTag(at);
        b.setVisibility(works ? View.VISIBLE : View.INVISIBLE);
        b.setOnFocusChangeListener((v, has) -> {
            if (has) lastPaneIdx = at;
        });
        b.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(Ui.dp(this, 8));
        line.addView(b, lp);
        return b;
    }

    private void moveHome(String id, int step) {
        List<String> now = store.moveHomeRow(id, step);
        rebuild(homeAt + now.indexOf(id) * SLOTS + slotAfter(step, now.indexOf(id), now.size()));
    }

    /** Whether the highlight, at {@code at}, is among the open settings of a row of Home: ◀ and BACK close them then. */
    static boolean inOpen(int at, int from, int to) {
        return at >= from && at < to;
    }

    private boolean inOpenRow(View f) {
        return HOME.equals(section) && homeOpen != null && f != null && f.getTag() instanceof Integer && inOpen((Integer) f.getTag(), openFrom, openTo);
    }

    /** How many hidden channels Services says there are. */
    private int hiddenShown;

    /** The channels hidden one by one, under the services that are (owner, 2026-12-29): both say whose streams appear. */
    /** What hiding a channel does and how, said with none hidden and with some, on the website too (owner, 2026-12-29: clearer). */
    static final String HIDDEN_CHANNELS = "Channels that never appear in lists or pop-ups. Hold OK on a channel's tile to hide it";

    private void hiddenChannels() {
        List<Store.Followed> hidden = store.hiddenChannels();
        hiddenShown = hidden.size();
        final int hiddenIdx = idx;
        link(I18n.f("Hidden channels (%d)", hidden.size()), hidden.isEmpty() ? HIDDEN_CHANNELS : I18n.sentences(I18n.t(HIDDEN_CHANNELS), I18n.t("Choose one to unhide it")), () -> {
            if (store.hiddenChannels().isEmpty()) return;
            Sheet.show(this, "Hidden channels", rows -> {
                for (Store.Followed f : store.hiddenByName()) {
                    rows.add(new Sheet.Row("👁  " + f.name, "Unhide", () -> {
                        store.setHidden(f.channel(), false);
                        rebuild(hiddenIdx);
                    }, false).named().badge(f.service, false));
                }
            });
        });
    }

    private void watching() {
        title("Playback", "How streams play and what shows over the video.");
        int[] qualitySteps = Options.QUALITIES;
        if (SettingGates.offered("maxQuality")) choose("maxQuality", Options.qualityName(store.maxQuality()),
                names(qualitySteps, Options::qualityName), at(qualitySteps, store.maxQuality()), i -> store.setMaxQuality(qualitySteps[i]));
        toggle("evenVolume", store.evenVolume(), store::setEvenVolume);
        if (SettingGates.offered("captions")) toggle("captions", store.captions(), store::setCaptions);
        int[] seekSteps = Options.SEEK_STEPS;
        if (SettingGates.offered("seekStep")) choose("seekStep", Options.seekName(store.seekStepSec()),
                names(seekSteps, Options::seekName), at(seekSteps, store.seekStepSec()), i -> store.setSeekStepSec(seekSteps[i]));
        float[] catchUps = Options.CATCH_UP_SPEEDS;
        String[] catchUpNames = new String[catchUps.length];
        int catchUpNow = 0;
        for (int k = 0; k < catchUps.length; k++) {
            catchUpNames[k] = StreamView.speedLabel(catchUps[k]);
            if (Math.abs(catchUps[k] - store.catchUpSpeed()) < 0.01f) catchUpNow = k;
        }
        if (SettingGates.offered("catchUp")) choose("catchUp", StreamView.speedLabel(store.catchUpSpeed()),
                catchUpNames, catchUpNow, i -> store.setCatchUpSpeed(catchUps[i]));
        toggle("autoRecover", store.autoRecover(), store::setAutoRecover);
        toggle("lowMemory", store.lowMemory(), store::setLowMemory);
        group("When a stream ends"); // past, raiding, or live: what plays next is all here (owner, 2026-12-29)
        if (SettingGates.offered("autoNext")) toggle("autoNext", store.autoNext(), store::setAutoNext);
        if (SettingGates.offered("liveRaid")) choose("liveRaid", LiveEnd.raidLabel(store.liveRaid()), names(LiveEnd.RAID_MODES, LiveEnd::raidLabel),
                Arrays.asList(LiveEnd.RAID_MODES).indexOf(store.liveRaid()), i -> store.setLiveRaid(LiveEnd.RAID_MODES[i]));
        choose(label("liveEnd"), note(LiveEnd.noteId()), LiveEnd.label(store.liveEnd()), names(LiveEnd.MODES, LiveEnd::label),
                Arrays.asList(LiveEnd.MODES).indexOf(store.liveEnd()), i -> store.setLiveEnd(LiveEnd.MODES[i]));
        if (SettingGates.offered("seekBar")) group("Seek bar");
        if (SettingGates.offered("hypeMap")) toggle("hypeMap", store.hypeMap(), store::setHypeMap);
        if (SettingGates.offered("clipsShown")) toggle("clipsShown", store.clipsShown(), store::setClipsShown);
        if (SettingGates.offered("replaysShown")) toggle("replaysShown", store.replaysShown(), store::setReplaysShown);
        if (SettingGates.offered("skipMuted")) toggle("skipMuted", store.skipMuted(), store::setSkipMuted);
        group("Stream health & device status");
        toggle("healthShown", store.healthShown(), store::setHealthShown);
        if (store.healthShown()) cornerRow("healthPosition", store.healthPosition(), store::setHealthPosition);
        toggle("deviceShown", store.deviceShown(), store::setDeviceShown);
        if (store.deviceShown()) cornerRow("devicePosition", store.devicePosition(), store::setDevicePosition);
    }

    /** A choice of corner (Stream health, Chat stats). */
    private void cornerRow(String key, String now, java.util.function.Consumer<String> set) {
        choose(label(key), about(key), StreamHealth.cornerName(now), StreamHealth.CORNER_NAMES, StreamHealth.cornerIcons(),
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
                rows.add(new Sheet.Row("📈  " + ChatStatsHistory.heading(e), Ui.dots(J.str(e, "title"), ChatStatsHistory.summary(e)),
                        () -> savedChatStats(e), false));
            }
            String page = PhoneLink.address();
            if (!page.isEmpty()) rows.add(new Sheet.Row("⬇  Download as JSON", WebAccess.words("Scan the code on your phone or open History & storage on the companion website", WebAccess.HOW),
                    () -> Sheet.qr(this, "Download as JSON", "Saved chat stats", page + "/chatstats.json", this::savedChatStats), false));
        });
    }

    private void savedChatStats(org.json.JSONObject e) {
        Sheet.show(this, ChatStatsHistory.heading(e), rows -> {
            rows.add(new Sheet.Row(J.first(J.str(e, "title"), ChatStatsHistory.heading(e)), ChatStatsHistory.summary(e), () -> {
            }, true).named());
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
        title("Live streams", "How often Sidestream checks who's live and how it tells you.");
        choose(label("liveCheck"), note("liveCheck"), Store.liveCheckLabel(Store.liveCheckSec()),
                names(Store.LIVE_CHECK_SECS, Store::liveCheckLabel), at(Store.LIVE_CHECK_SECS, Store.liveCheckSec()),
                i -> store.setLiveCheckSec(Store.LIVE_CHECK_SECS[i]));
        toggle("liveRefreshInfo", Store.liveRefreshInfo(), store::setLiveRefreshInfo);
        toggle("liveCheckedInfo", Store.liveCheckedInfo(), store::setLiveCheckedInfo);
        toggle("alerts", Alerts.enabled(), Alerts::setEnabled);
    }

    private static String[] names(String[] values, java.util.function.UnaryOperator<String> name) {
        String[] n = new String[values.length];
        for (int k = 0; k < n.length; k++) n[k] = name.apply(values[k]);
        return n;
    }

    /**
     * Whether chat shows anywhere: on live streams, or as chat replay where a service shown has it. With both hidden
     * the rest of Chat has nothing to act on and goes (owner, 2026-12-29), all but Chat stats, which counts without it.
     */
    static boolean chatShown(Store store) {
        return store.liveChat() || (SettingGates.offered("chatReplay") && store.chatVisible());
    }

    /** Whether a page of Chat has anything on it: only Chat stats has while no chat shows. Appearance is empty with chat beside the video and no service shown whose chat has badges or pictures, Highlights with no chat at all. */
    static boolean chatPageOffered(String id, Store store) {
        if (!"stats".equals(id) && !chatShown(store)) return false;
        if ("highlights".equals(id)) return Highlight.MENTION.offered(Provider::shown);
        return !"look".equals(id) || ChatLayout.placedOver(store) || SettingGates.offered("chatBadges") || SettingGates.offered("chatAvatars");
    }

    private void chat() {
        boolean stats = store.chatStats(), chatServices = !ChatMetric.services().isEmpty();
        String[] open = page == null || !chatPageOffered(page, store) ? null : pageOf(CHAT_PAGES, page);
        if (open == null) { // chat itself on or off, then the section's list of pages
            page = null;
            title("Chat", CHAT_NOTE);
            toggle("liveChat", store.liveChat(), store::setLiveChat);
            if (SettingGates.offered("chatReplay")) toggle("chatReplay", store.chatVisible(), store::setChatVisible);
            for (String[] p : CHAT_PAGES) if (chatPageOffered(p[0], store)) {
                final int my = opener(p[0]);
                link(p[1], p[2], () -> openPage(p[0], my));
            }
            return;
        }
        Highlight menu = "highlights".equals(page) ? Highlight.of(sub) : null;
        if (menu != null && !menu.offered(store)) menu = null; // (its service was hidden meanwhile)
        boolean statRows = "stats".equals(page) && STAT_ROWS[0].equals(sub) && statRowsOffered(stats, chatServices);
        boolean chatters = "messages".equals(page) && HIDDEN_CHATTERS[0].equals(sub) && chatServices;
        if (menu == null && !statRows && !chatters) sub = null;
        title(I18n.t("Chat") + "  ▶  " + I18n.t(open[1]) + (sub == null ? "" : "  ▶  " + I18n.t(statRows ? STAT_ROWS[1] : chatters ? HIDDEN_CHATTERS[1] : menu.title)), null);
        switch (page) {
            case "place":
                choose(label("chatPosition"), about("chatPosition"), ChatLayout.label(ChatLayout.place(store)),
                        ChatLayout.labels(), ChatLayout.icons(ChatLayout.PLACES), ChatLayout.indexOf(ChatLayout.place(store)), i -> ChatLayout.setPlace(store, ChatLayout.PLACES[i]));
                choose(label("chatWidth"), about("chatWidth"), ChatLayout.sizeLabel(store.chatArea()),
                        ChatLayout.sizeLabels(), ChatLayout.sizeIcons(), store.chatArea(), store::setChatArea);
                int[] textSteps = Options.CHAT_SIZES;
                choose("chatSize", Options.chatSizeName(store.chatSize()),
                        names(textSteps, Options::chatSizeName), at(textSteps, store.chatSize()), i -> store.setChatSize(textSteps[i]));
                break;
            case "highlights": // each highlight opens a menu of its own: its switch, and the colour of its outline (owner, 2026-12-28)
                if (menu != null) highlight(menu);
                else for (Highlight h : Highlight.values()) if (h.offered(store)) {
                    final int my = opener(h.id);
                    row(h.title, about(h), h.state(store, ChatMetric.services()), h.swatch(store, ChatMetric.services()), () -> openSub(h.id, my));
                }
                break;
            case "messages":
                if (chatters) {
                    listNote(NameList.HIDDEN);
                    nameList(NameList.HIDDEN);
                    // In every chat: any of them can @mention a chatter.
                    if (NameList.HIDDEN.count(store, ChatMetric.services()) == 0) break; // nobody to answer or mention
                    View replies = toggle("hiddenReplies", store.hideHiddenReplies(), store::setHideHiddenReplies);
                    ((LinearLayout.LayoutParams) replies.getLayoutParams()).topMargin = Ui.dp(this, 14); // apart from the names above it
                    break;
                }
                toggle("emoteOnly", !store.hideEmoteOnly(), on -> store.setHideEmoteOnly(!on));
                toggle("bots", !store.hideBots(), on -> store.setHideBots(!on));
                if (Support.anyShown()) toggle("showSupport", store.showSupport(), store::setShowSupport);
                if (SettingGates.offered("showRemoved", Provider::shown)) toggle("showRemoved", store.showRemoved(), store::setShowRemoved);
                if (chatServices) {
                    final int my = opener(HIDDEN_CHATTERS[0]);
                    link(HIDDEN_CHATTERS[1], HIDDEN_CHATTERS[2], () -> openSub(HIDDEN_CHATTERS[0], my));
                }
                break;
            case "look":
                if (ChatLayout.placedOver(store)) choose("chatBackground", Options.chatBackgroundName(store.chatBackground()),
                        names(Options.CHAT_BACKGROUNDS, Options::chatBackgroundName), at(Options.CHAT_BACKGROUNDS, store.chatBackground()),
                        i -> store.setChatBackground(Options.CHAT_BACKGROUNDS[i]));
                if (SettingGates.offered("chatBadges")) toggle("chatBadges", store.chatBadges(), store::setChatBadges);
                if (SettingGates.offered("chatAvatars")) toggle("chatAvatars", store.chatAvatars(), store::setChatAvatars);
                break;
            default: // "stats"
                if (statRows) { // one switch per row for every service, the icons of those that have it under its name; in groups
                    ChatMetric.grouped(metric -> !metric.shownIn().isEmpty(), this::group,
                            metric -> toggle(name(metric.settingLabel()), about(metric.shownIn(), metric.settingNote()), store.chatMetricShown(metric), on -> store.setChatMetricShown(metric, on)));
                    break;
                }
                toggle("chatStats", stats, store::setChatStats);
                if (stats) toggle("chatStatsShown", store.chatStatsShown(), store::setChatStatsShown);
                if (stats && store.chatStatsShown()) cornerRow("chatStatsPosition", store.chatStatsPosition(), store::setChatStatsPosition);
                if (statRowsOffered(stats, chatServices)) {
                    final int my = opener(STAT_ROWS[0]);
                    link(STAT_ROWS[1], STAT_ROWS[2], () -> openSub(STAT_ROWS[0], my));
                }
        }
    }

    /** A highlight's own menu: its switch (for the words, the lists themselves), and while its outline is drawn the colour of it. */
    private void highlight(Highlight h) {
        switch (h) {
            case PINNED:
                toggle(Store.PINNED_MESSAGES, store.pinnedMessages(), store::setPinnedMessages);
                break;
            case MENTION:
                toggle("streamerMentions", store.streamerMentions(), store::setStreamerMentions);
                break;
            case SUPPORT:
                toggle("supportHighlight", store.supportHighlight(), store::setSupportHighlight);
                break;
            case REMOVED:
                toggle("highlightRemoved", store.highlightRemoved(), store::setHighlightRemoved);
                break;
            default:
                listNote(NameList.WORDS);
        }
        colorRow(h);
        if (h == Highlight.WORD) nameList(NameList.WORDS);
    }

    /** What a list of names does, said above its box. */
    private void listNote(NameList list) {
        TextView note = Ui.text(this, list.note, Sp.SMALL, Ui.MUTED, false);
        note.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 6));
        pane.addView(note);
    }

    /**
     * One row that adds what's typed to one service: a dropdown for which ({@code picked}; just its name with nothing to
     * pick), the box and its button (owner, 2026-12-29: a column of boxes "is a pain to use"). {@code key} keeps what's
     * half typed, whichever service is picked; {@code off}: nothing can be typed yet, and the button says why. Returns
     * the box's place on the page (the button's, with the box off), for {@link #rebuild}.
     */
    private int serviceBox(List<Service> services, Service service, java.util.function.Consumer<Service> picked, String key, String hint, String add, boolean off,
                           java.util.function.Consumer<EditText> entered) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        if (services.size() == 1) r.addView(Ui.serviceLabel(this, service, Sp.TEXT), new LinearLayout.LayoutParams(Ui.dp(this, LABEL_WIDTH), ViewGroup.LayoutParams.WRAP_CONTENT)); // nothing to pick
        else {
            TextView pick = Ui.button(this, "");
            pick.setText(service.label + " ▾");
            pick.setCompoundDrawablePadding(Ui.dp(this, 7));
            ServiceIcons.applyFilterIcon(pick, service, 18);
            final int next = idx + 1;
            pick.setOnClickListener(v -> Ui.servicePicker(this, pick, services, service, s -> {
                picked.accept(s);
                rebuild(next); // on to the box, with what was typed in it
            }));
            pick.setTag(idx++);
            r.addView(pick);
        }
        EditText field = textBox(key, hint, "");
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        final int box = idx;
        if (off) {
            field.setEnabled(false);
            field.setFocusable(false);
            field.setAlpha(0.6f);
        } else field.setTag(idx++);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        flp.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        r.addView(field, flp);
        TextView go = Ui.button(this, add);
        go.setOnClickListener(v -> entered.accept(field));
        Ui.onEntered(field, go::performClick); // the keyboard's key adds it, as in the Chat menu's box
        go.setTag(idx++);
        r.addView(go);
        pane.addView(r);
        return box;
    }

    /**
     * A list of names (hidden chatters, highlighted words): one row to add to it, with a dropdown for whose chat, then
     * every service's entries in one list, the service's icon in front of each (owner, 2026-12-29: a column of boxes
     * "is a pain to use"). OK on an entry takes it off again.
     */
    private void nameList(NameList list) {
        List<Service> services = ChatMetric.services();
        if (services.isEmpty()) return;
        Service service = store.nameService(services);
        final int box = serviceBox(services, service, store::setNameService, list.saved, list.hint, list.add, false, field -> {
            String added = store.setName(list, service, field.getText().toString(), true);
            if (added == null) { // nothing typed, or an entry that is on the list already
                field.requestFocus();
                return;
            }
            field.setText("");
            drafts.done(list.saved);
            Ui.saysListed(this, list, added, true);
            rebuild((int) field.getTag()); // back in the box, for the next one; the new one is listed under it
        });
        List<NameList.Entry> entries = list.all(store, services);
        group(list.howMany(store, services));
        for (NameList.Entry e : entries) {
            // Next: the entry after it, else the one before, else the box; never the switch under the list, where a second OK would turn it over.
            final int next = e != entries.get(entries.size() - 1) ? idx : entries.size() > 1 ? idx - 1 : box;
            badged(row(Ui.rawText(this, e.name, Sp.NAME, Ui.TEXT, true), null, I18n.t(list.remove) + " ›", () -> {
                store.setName(list, e.service, e.name, false);
                Ui.saysListed(this, list, e.name, false);
                rebuild(next);
            }), e.service);
        }
    }

    private void channels() {
        title("Add channels", WebAccess.words("Add one name or several separated by commas. It's easier to type on the companion website.",
                "Add one name or several separated by commas."));
        // First, as on the phone & computer page: it applies to every way of adding below (owner, 2026-12-22).
        boolean streamers = SettingGates.offered("streamersOnly");
        if (streamers) toggle("streamersOnly", store.streamersOnly(), store::setStreamersOnly);
        if (SettingGates.offered("importDays")) days("importDays", Inactive::within, store.importDays(), store::setImportDays);
        addByName(addServices(), false);
        group("More ways");
        link("Find a channel", "Search by name and choose Follow", () -> SearchActivity.browse(this, null)); // as Add categories has it (owner, 2026-12-29)
        if (((TwitchProvider) Provider.of(Service.TWITCH)).signedIn()) link("Import my Twitch follows", "Follow the channels your Twitch account follows", this::importTwitch);
        onWebsite("Import from a phone or computer", "Bring your follows over from other sites", CHANNELS);
    }

    // ---------------- the Following screen ----------------

    /** The rows of the channels shown, by key, and the line saying how many there are: one unfollowed takes only its own row away. */
    private final java.util.Map<String, View> followRows = new java.util.LinkedHashMap<>();
    /** The line under each one's name, by {@link LiveState#key}: live now, or when it was last live. */
    private final java.util.Map<String, TextView> followLines = new java.util.HashMap<>();
    private TextView followCount;
    /** The picture in front of each. */
    private RowFaces faces;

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
        String kept = keptRow(followRows, lastPaneIdx);
        followRows.clear();
        followLines.clear();
        followsAt = System.currentTimeMillis();
        followOrder = FollowFilter.keys(now.shown);
        followShows = now.shows;
        followSorted = now.sort;
        followTotal = now.all.size();
        title("Following", null);
        followCount = under(Ui.rawText(this, "", Sp.TEXT, Ui.MUTED, false));
        if (followTotal > 0) followPills(now.shows, now.sort);
        if (now.shown.isEmpty() && followTotal > 0) pane.addView(Ui.text(this, "No channels match.", Sp.TEXT, Ui.MUTED, false));
        boolean headed = FollowFilter.BY_SERVICE.equals(now.sort); // the other orders mix the services: no headings
        Service heading = null;
        for (FollowFilter.Entry e : now.shown) {
            if (headed && e.service != heading) {
                heading = e.service;
                group(heading.label);
            }
            Channel c = e.follow.channel();
            TextView line = Ui.rawText(this, "", Sp.SMALL, Ui.MUTED, false);
            followLines.put(e.key, line);
            // Whose channel it is, at a glance: its picture in front, and its service's icon at the start of the line under its name.
            LinearLayout under = Ui.serviceNamed(this, e.service, line, 14, 6);
            under.setPadding(0, Ui.dp(this, 2), 0, 0);
            LinearLayout row = (LinearLayout) row(Ui.rawText(this, e.name, Sp.NAME, Ui.TEXT, true), under, "›", () -> followMenu(c, e.key));
            row.setPaddingRelative(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 18), Ui.dp(this, 8)); // the picture makes it as high as the others
            // Nothing in it takes the highlight: an arrow press doesn't look through all that is in hundreds of rows for the next one.
            row.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            faces.addTo(row, e.key, e.name);
            followShown(e, now.live.get(e.key));
            followRows.put(e.key, row);
        }
        keepRow(followRows.get(kept));
        firstToPills();
        Ui.setText(followCount, followSaid(followRows.size(), followTotal));
        followCheck();
    }

    /** What the row at {@code place} stands for (a channel's key, a category), of {@code rows} as last drawn; null: it is none of them. */
    static String keptRow(java.util.Map<String, View> rows, int place) {
        for (java.util.Map.Entry<String, View> e : rows.entrySet()) if (Integer.valueOf(place).equals(e.getValue().getTag())) return e.getKey();
        return null;
    }

    /**
     * The list was drawn again: the highlight goes back to {@code row}, the same channel or category drawn again, as does
     * a menu open over it, and not to whichever has its old place. Null, it is gone: to the one in its place now.
     */
    private void keepRow(View row) {
        if (row == null) return;
        lastPaneIdx = (Integer) row.getTag();
        Sheet.returnTo(this, row);
    }

    /** OK on a followed channel: Watch live first while it's on (as known when OK is pressed; owner, 2026-12-29), then what every channel's menu has. */
    private void followMenu(Channel c, String key) {
        Channel live = LiveState.liveNow().get(key);
        Sheet.Row watch = live == null ? null : Ui.watchLiveRow(() -> Ui.openLive(this, live));
        Ui.channelSheet(this, store, c, this::followsNow, watch, new Sheet.Row[0], false);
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
        first.setId(View.generateViewId()); // Up from the first channel goes to it (firstToPills), not to whichever is nearest its middle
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
        for (int i = 0; i < followBar.getChildCount(); i++) followBar.getChildAt(i).setTag(idx++); // places like the rows', so the highlight comes back to them
        pane.addView(followBar);
        firstRow = idx; // OK or ▶ on the section goes to who is followed, not to the pills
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

    /** What a followed channel's row says of it: its picture (the live check may know one where the follow has none), its ring, and its line. */
    private void followShown(FollowFilter.Entry e, Channel live) {
        faces.show(e.key, J.first(e.follow.avatar, live == null ? "" : live.avatar), live != null);
        followLine(followLines.get(e.key), live, e);
    }

    /** A followed channel's line: red while it's live, with what and how many (as on Groups), else when it was last live. Nothing is set that already shows. */
    private void followLine(TextView line, Channel live, FollowFilter.Entry e) {
        // With nothing known, its service's name: the icon in front of the line is never on its own.
        String text = J.first(FollowFilter.labelled(live != null ? Ui.liveLine(live) : FollowFilter.line(this, e), e.hidden), e.service.label);
        int color = live != null ? Ui.LIVE : Ui.MUTED;
        if (!text.contentEquals(line.getText())) line.setText(text);
        if (line.getCurrentTextColor() != color) line.setTextColor(color);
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
        return I18n.sentences(all == 0 ? I18n.t("You don't follow any channels yet.") : shown == all ? I18n.channels(all) : LiveState.count(shown, all), whereToAdd(all == 0, "Add channels"));
    }

    /** On a page that shows what you follow, while you follow nothing: what would be there, and where to add it (owner, 2026-12-31: new users need to be told). */
    static String followFirst() {
        return Ui.lines("Follow channels to see them here", whereToAdd(true, "Add channels"));
    }

    /** Following only lists; adding is Settings' (owner, 2026-12-31: a line that says where, no button). {@code section}: its name there. */
    static String whereToAdd(boolean none, String section) {
        return I18n.f(none ? "Add some in Settings ▶ %s" : "Add more in Settings ▶ %s", I18n.t(section));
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
            faces.remove(key);
            int at = pane.indexOfChild(row);
            // The row the highlight is on, or was when its menu opened (the menu gives it back as it closes).
            boolean mine = row.hasFocus() || Integer.valueOf(lastPaneIdx).equals(row.getTag());
            boolean held = row.hasFocus() || getCurrentFocus() == null; // else it has moved on, to a menu or a pill: left there
            pane.removeView(row);
            if (!mine) continue;
            View next = at < pane.getChildCount() && pane.getChildAt(at).isFocusable() ? pane.getChildAt(at) : pane.getChildAt(at - 1);
            if (next == null || !(next.getTag() instanceof Integer)) continue;
            lastPaneIdx = (Integer) next.getTag();
            if (held && !Sheet.isOpen(this)) next.requestFocus();
        }
        if (!gone.isEmpty()) firstToPills();
        Ui.setText(followCount, followSaid(followRows.size(), followTotal));
        for (FollowFilter.Entry e : now.shown) followShown(e, now.live.get(e.key));
        faces.look(); // a picture that has only now been found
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
    static final String CLEANUP_NOTE = "Find channels that have stopped streaming.";

    /** Finding the channels that have stopped streaming: on the Following screen, as on the page's Following tab. */
    private void cleanUp() {
        cleanUpShown = cleanUpHas(store);
        title("Clean up", CLEANUP_NOTE);
        days("inactiveDays", Inactive::label, store.inactiveDays(), store::setInactiveDays);
        // Not for "Never streamed live": that asks only whether a channel ever has.
        if (Inactive.videosOffered(store.inactiveDays()))
            toggle("inactiveVideos", store.inactiveVideos(), store::setInactiveVideos);
        row(name(label("findInactive")), about("findInactive"), "›", this::findInactive);
    }

    private String cleanUpShown;

    /** What the clean-up's page shows now: its settings, and the services each is for. */
    static String cleanUpHas(Store s) {
        return s.inactiveDays() + " " + s.inactiveVideos() + " " + SettingGates.icons("inactiveDays") + " " + SettingGates.icons("inactiveVideos") + " " + SettingGates.icons("findInactive");
    }

    /** Its settings are the website's too, as the services are: drawn again only when any of it changed there, the highlight staying on its row. */
    private void cleanUpNow() {
        if (!cleanUpHas(store).equals(cleanUpShown)) build(false);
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
        choose(id, names[now], names, now, i -> set.accept(days[i]));
    }

    /** A clean-up's check runs: another press doesn't start a second one, whose list would replace the first. */
    private boolean finding;

    /**
     * Looks for followed channels that haven't streamed for the days chosen ({@link Inactive}), then asks before
     * unfollowing them. With another menu opened meanwhile, that one stays and a notice says what was found.
     */
    private void findInactive() {
        if (finding) return;
        finding = true;
        int days = store.inactiveDays();
        Sheet before = Sheet.current(this);
        Workers.run(() -> {
            Inactive.Found found = Inactive.followed(store, days); // it says how far it is itself, on the pill
            java.util.Map<String, Long> last = LastLive.known(store); // with what the check was just told
            main.post(() -> {
                finding = false;
                if (isFinishing() || isDestroyed()) return;
                boolean busy = Sheet.current(this) != before;
                if (busy || found.quiet.isEmpty()) Ui.notice(this, Outcome.done(Inactive.said(days, found.quiet.size())).text);
                if (!busy) CleanUp.show(this, store, days, found, last);
            });
        });
    }

    /** A single service's name in front of its box. */
    private static final int LABEL_WIDTH = 116;

    /** The services channels can be added to by name. */
    static List<Service> addServices() {
        List<Service> out = new ArrayList<>();
        for (Service s : Service.values()) if (SettingGates.offered("add:" + s.name())) out.add(s);
        return out;
    }

    /** Whether names for this service have to wait for Twitch to be set up. */
    static boolean twitchFirst(Service s) {
        return s == Service.TWITCH && Importer.twitchSetupNeeded() != null;
    }

    /** What the empty box for a service's channels ({@code categories}: its categories) says, here and on the website. */
    static String addHint(Service s, boolean categories) {
        if (twitchFirst(s)) return Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty() ? "Add your Twitch client ID first" : "Sign in to Twitch first";
        if (categories) return "Game or category, another one";
        return s == Service.YOUTUBE || s == Service.ODYSEE ? "@Handle, @Handle" : s == Service.RUMBLE || s == Service.BITCHUTE ? "ChannelName, ChannelName" : "Username, Username";
    }

    /** What {@link Importer#run} calls names typed for a service's channels or categories. */
    static String addSource(Service s, boolean categories) {
        return categories ? Categories.source(s) : s.name().toLowerCase(Locale.ROOT);
    }

    /** Add channels' and Add categories' row for names: Twitch's button leads to its setup until that is done. */
    private void addByName(List<Service> services, boolean categories) {
        if (services.isEmpty()) return;
        group("Add by name");
        Service service = store.addService(services);
        String key = categories ? "add:categories" : "add:channels";
        boolean setup = twitchFirst(service);
        serviceBox(services, service, store::setAddService, key, addHint(service, categories), setup ? "Set up Twitch" : "Add", setup, field -> {
            if (setup) {
                section = TWITCH;
                page = null;
                focusAfter = 0;
                build(true);
                focusNav();
                return;
            }
            String names = field.getText().toString().trim();
            if (names.isEmpty()) {
                field.requestFocus();
                return;
            }
            ProgressPill pill = ProgressPill.of(this);
            String wait = ProgressPill.key("import", new Object()); // this press's own: another Add still running keeps the pill up
            pill.begin(wait, I18n.t("Adding…"));
            Workers.run(() -> { // not on io: History & storage's counts would wait behind a long import
                Outcome done = Importer.run(names, addSource(service, categories));
                main.post(() -> {
                    pill.end(wait);
                    if (isFinishing() || isDestroyed()) return;
                    Ui.notice(this, J.brief(done.text));
                    if (!done.ok) return;
                    EditText box = boxes.get(key); // the one on screen now, if the settings were drawn again meanwhile
                    if (!(box != null ? box.getText().toString() : drafts.show(key, "")).trim().equals(names)) return; // the next names are being typed already
                    drafts.done(key);
                    if (box != null) box.setText("");
                });
            });
        });
    }

    // ---------------- categories (games) ----------------

    /** Settings ▶ Add categories, beside Add channels: by name here, or the ones followed elsewhere from the page. */
    private void addCategories() {
        title("Add categories", "Follow a game or category to see who's live in it from Home.");
        addByName(Categories.services(), true); // a category is one service's
        group("More ways");
        link("Find a category", "Search by name and choose Follow category", () -> SearchActivity.browse(this, null));
        onWebsite("Import from a phone or computer", "Bring your followed categories over from other sites", ADD_CATEGORIES);
    }

    /** The categories Following ▶ Categories lists: a change made elsewhere (the page) draws it again. */
    private List<String> categoriesShown = new ArrayList<>();
    private final java.util.Map<String, View> categoryRows = new java.util.LinkedHashMap<>();

    /** The Categories list is drawn again when it isn't what's followed any more (one unfollowed here or on the page); a group ticked changes nothing in it, and it stays as it is. */
    private void categoriesNow() {
        if (CATEGORIES.equals(section) && !store.categories().equals(categoriesShown)) build(false);
    }

    /** Following ▶ Categories, under Channels: the ones followed; OK on one lists its live streams, puts it in groups or unfollows it. */
    private void categories() {
        List<String> all = store.categories();
        String kept = keptRow(categoryRows, lastPaneIdx);
        categoryRows.clear();
        categoriesShown = all;
        title("Categories", null);
        TextView count = Ui.rawText(this, I18n.sentences(all.isEmpty() ? I18n.t("You don't follow any categories yet") : Categories.count(all.size()),
                sectionOffered(ADD_CATEGORIES, false) ? whereToAdd(all.isEmpty(), "Add categories") : ""), Sp.TEXT, Ui.MUTED, false);
        under(count);
        for (String ref : all) {
            categoryRows.put(ref, badged(row(Ui.rawText(this, Category.name(ref), Sp.NAME, Ui.TEXT, true), null, "›", () -> Ui.categorySheet(this, store, ref, this::categoriesNow)), Category.service(ref)));
        }
        keepRow(categoryRows.get(kept));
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
        title("Twitch", WebAccess.words("A one-time setup that takes about 5 minutes. Add your Twitch client ID and sign in with a short code at twitch.tv/activate. You can sign in here or on the companion website.",
                "A one-time setup that takes about 5 minutes. Add your Twitch client ID and sign in with a short code at twitch.tv/activate."));
        TwitchProvider p = (TwitchProvider) Provider.of(Service.TWITCH);
        boolean hasId = !Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty();
        group("Status");
        String status = !hasId ? "Not set up" : p.signedIn() ? (p.auth().userName().isEmpty() ? "Signed in" : I18n.f("Signed in as %s", p.auth().userName()))
                : p.hasSecret() ? "Ready" : "Ready to sign in";
        String step = !hasId ? "Add your Twitch client ID first" : p.signedIn() || p.hasSecret() ? "Twitch is ready everywhere in Sidestream" : "Now sign in with a code";
        row(status, step, null, () -> {
        });
        boolean playerSigned = TwitchPlayerLogin.signedIn();
        if (playerSigned) {
            row("Ad-free player (Turbo & subs)", "Signed in on this TV. Your Twitch Turbo and channel subs apply to playback", "Signed in ✓", () -> {
            });
        }
        group("Set up");
        link("How to set up Twitch", "The steps to get a client ID and then link Sidestream at twitch.tv/activate", () -> TwitchGuide.show(this));
        if (!hasId) onWebsite("Add your Twitch client ID", "Paste it in from your phone or computer", TWITCH);
        if (hasId && !p.signedIn()) {
            link(p.hasSecret() ? "Sign in to import your follows" : "Sign in to Twitch", "Shows a code to enter at twitch.tv/activate", () -> CodeLogin.open(this, Service.TWITCH));
        }
        if (p.signedIn()) {
            link("Import my follows", "Follow the channels your Twitch account follows", this::importTwitch);
            final int my = idx;
            link("Sign out of Twitch", "Also signs out of the ad-free player", () -> {
                WebTwitch.cancel();
                p.signOut();
                TwitchPlayerLogin.signOut();
                Ui.notice(this, I18n.t("Signed out of Twitch"));
                rebuild(my);
            });
        }
        if (!TwitchPlayerLogin.signedIn()) {
            group("Ad-free (Twitch Turbo & subs)");
            link("Sign in to Twitch player", "Optional. Sign in so your Twitch Turbo and channel subs play ad-free",
                    () -> TwitchPlayerLogin.open(this));
        }
        if (!hasId) return;
        group("Twitch client ID");
        String from = Keys.entered(Keys.TWITCH_CLIENT_ID) ? "Entered on this TV" : "Built into the app";
        link("Show your Twitch client ID", from, () -> Sheet.large(this, "Your Twitch client ID", null, Keys.get(Keys.TWITCH_CLIENT_ID)));
        onWebsite("Change your Twitch client ID", "Paste it in from your phone or computer", TWITCH);
        if (Keys.entered(Keys.TWITCH_CLIENT_ID)) {
            final int my = idx;
            link("Remove your Twitch client ID", "Twitch stops working until you add one again", () -> confirm("Remove your Twitch client ID?", "🗑  Yes, remove it", () -> {
                for (String k : Keys.ALL) Keys.set(k, "");
                rebuild(my);
            }));
        }
    }

    private void backup() {
        title("Backup & sync", "Copy your Sidestream setup to another TV or save it to a file.");
        link("Sync with another TV", I18n.sentences(I18n.t("Copy it to or from another TV on your home network. Your Twitch client ID is only included if you choose"), I18n.t("You'll need to select Allow or Accept on the other TV")),
                () -> TvSync.openSheet(this, main));
        onWebsite("Save or restore a backup", "Use your phone or computer", BACKUP);
    }

    /** {@code about}: for a row's name, the small line under it saying what it is (none for the others). */
    private void values(String title, java.util.Map<String, String> data, java.util.Map<String, String> about) {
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

    /** What the website's pages for these have. */
    static final String STATS_THERE = "The stats of each saved stream. You can download them there too", LOGS_THERE = "Load times plus session logs and crash reports. You can download them there too";

    /** What History & storage shows from the TV's saved files: the clear-up rows, the saved chat stats, the cache's size. */
    static final class HistoryRows {
        final java.util.List<HistoryActions.Item> items;
        final int saved;
        final String cache;
        /** The settings among them, as drawn or read last: changed on the website too. */
        private String chosen;

        HistoryRows(java.util.List<HistoryActions.Item> items, int saved, String cache, Store store) {
            this.items = items;
            this.saved = saved;
            this.cache = cache;
            drawn(store);
        }

        /** The settings are drawn as they are now: the next read redraws them only if they change after this. */
        void drawn(Store store) {
            chosen = store.keepSessions() + " " + store.keepCrashes() + " " + store.chatStatsKeep() + " " + ChatStatsHistory.collected(store) + " " + CacheLimit.maxMb();
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof HistoryRows)) return false;
            HistoryRows r = (HistoryRows) o;
            return saved == r.saved && chosen.equals(r.chosen) && cache.equals(r.cache) && items.equals(r.items);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(items, saved, cache);
        }
    }

    private final Loaded<HistoryRows> historyRows = new Loaded<>();
    private int historyRequest;
    private int historyRead;

    private void history() {
        title("History & storage", "What Sidestream remembers and the storage it uses.");
        final int request = ++historyRequest;
        final HistoryRows shown = historyRows.shown;
        final String wait = "history#" + request; // this read's own: an earlier one ending can't take its pill down
        if (historyRows.stale()) readHistory(null, () -> ProgressPill.of(this).end(wait), -1);
        if (shown == null) { // the first read: the pill says so, the rows come with it
            ProgressPill.of(this).begin(wait, I18n.t("Loading…"));
            return;
        }
        shown.drawn(store);
        String lastGroup = null;
        for (HistoryActions.Item it : shown.items) { // the phone page shows the same list
            if (!it.group.equals(lastGroup)) {
                if (it.group.equals(HistoryActions.DIAGNOSTICS)) storage(shown.cache);
                group(it.group);
                if (it.group.equals(HistoryActions.DIAGNOSTICS)) link("Load times", null, () -> { // as on the website (owner, 2026-12-29)
                    java.util.Map<String, String> about = new java.util.HashMap<>();
                    values("Load times", Diagnostics.rows(about), about);
                });
            }
            lastGroup = it.group;
            // How many to keep, right above deleting them (owner, 2026-12-29).
            if (it.id.equals("sessionlogs")) keep("keepSessions", SessionLog.KEEP, store.keepSessions(), store::setKeepSessions);
            if (it.id.equals("crashes")) keep("keepCrashes", SessionLog.KEEP, store.keepCrashes(), store::setKeepCrashes);
            if (it.id.equals("chatstats")) link(I18n.f("Saved chat stats (%d)", shown.saved), shown.saved == 0 ? store.chatStatsKeep() == 0 || !sectionOffered(CHAT, false) ? null : "Saved when you leave a stream. Turn it on in Settings ▶ Chat ▶ Chat stats"
                    : "Choose one to see its stats", this::savedChatStats);
            if (it.id.equals("chatstats") && ChatStatsHistory.collected(store)) keep("chatStatsKeep", ChatStatsHistory.KEEP, store.chatStatsKeep(), store::setChatStatsKeep);
            clearRow(it.label, it.note, it.any, it.does().equals("Reset") ? "🗑  Yes, reset them" : it.does().equals("Delete") ? "🗑  Yes, delete them" : "🗑  Yes, clear it", it.run);
            // The same on the companion website, where they can be downloaded, at the bottom of their group (owner, 2026-12-29).
            if (it.id.equals("stats") && shown.saved > 0) onWebsite("Chat stats on a phone or computer", STATS_THERE, PhoneActivity.CHAT_STATS);
            if (it.id.equals("crashes")) onWebsite("Diagnostics on a phone or computer", LOGS_THERE, PhoneActivity.DIAGNOSTICS);
        }
    }

    private void storage(String cache) {
        group("Storage");
        link("Storage dashboard", null, () -> loadThenShow("storage", Diagnostics.Storage::new,
                storage -> values("Storage dashboard", storage.rows, java.util.Collections.emptyMap())));
        final int my = idx;
        row("Clear cache", HistoryActions.CLEAR_CACHE_NOTE, cache + " ›", () ->
                confirm(I18n.asked(I18n.t("Clear cache")), "🗑  Yes, clear it", () -> CacheLimit.clearAll(() -> {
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
        final int read = ++historyRead;
        io.execute(() -> {
            if (first != null) try {
                first.run();
            } catch (RuntimeException e) { // nothing was cleared (or not all of it): say so, not "Cleared"
                Crashes.warn("History & storage: clear failed", e);
                main.post(() -> {
                    if (isDestroyed()) return;
                    Ui.notice(this, I18n.f("Couldn't clear it: %s", e.getClass().getSimpleName()));
                    readHistory(null, null, -1); // part of it may be gone
                });
                return;
            }
            SessionLog.prune(); // fewer to keep, chosen just now: the sizes are of what stays
            Crashes.prune();
            ChatStatsHistory.settle(); // only waits: a restored backup with a lower number deletes none by opening this
            int saved = ChatStatsHistory.count();
            HistoryRows now = new HistoryRows(HistoryActions.items(store, saved), saved, Stats.bytes(CacheLimit.size()), store);
            main.post(() -> {
                if (then != null) then.run();
                if (isDestroyed() || isFinishing() || read != historyRead || !HISTORY.equals(section)) return; // a newer read is on its way: it tells all of this too
                if (!historyRows.loaded(now)) return;
                if (Ui.isInside(getCurrentFocus(), pane)) { // the cursor stays where it is now, also when it moved on meanwhile
                    focusAfter = -1;
                    build(false);
                } else if (keepIdx >= 0) rebuild(keepIdx);
                else {
                    build(false);
                    if (entering && Ui.isInside(getCurrentFocus(), nav)) focusPane(); // ▶ was pressed before the first rows came
                    entering = false;
                }
            });
        });
    }

    /** Cleared or shown again from the phone page: the section that lists it is drawn again if it now says something else. */
    @Override
    public void savedChanged() {
        if (HISTORY.equals(section)) readHistory(null, null, -1);
        else if (SERVICES.equals(section) && store.hiddenChannels().size() != hiddenShown) build(false);
        else if (ABOUT.equals(section)) updateNow();
        else if (sectionsNow()) return;
        else if (CATEGORIES.equals(section)) categoriesNow();
        else if (CLEANUP.equals(section)) cleanUpNow();
        else followsNow();
    }

    private void cleared() {
        if (!isDestroyed()) Ui.notice(this, I18n.t("Cleared"));
    }

    /** A row that asks first, then clears (in the background) and shows the section again. */
    private void clearRow(String label, String note, boolean any, String yes, Runnable clear) {
        final int my = idx;
        link(label, any ? note : I18n.t("Nothing to clear"), () -> {
            if (!any) return;
            confirm(I18n.asked(I18n.t(label)), yes, () -> readHistory(clear, this::cleared, my));
        });
    }

    /** Off, there's nothing to protect with a code and nothing to open: only the switch is here. */
    private void website() {
        WebAccess web = WebAccess.get();
        title("Companion website", "Control Sidestream from a phone or computer.");
        toggle("Use the companion website", "People on your home network may be able to **see your watch history** and **change your settings** unless you **require a code**", web.siteOn(), web::turnSite);
        if (!web.siteOn()) return;
        toggle("Require a code for the website", "New browsers must **enter the code shown below**. The website **isn't encrypted**. Someone on your home network could still intercept the code", web.codeOn(), web::turnCode);
        if (web.codeOn()) row(I18n.f("Code: %s", web.code), "Also under Phone & computer in the side menu. A new one is made each time Sidestream starts", null, () -> {
        });
        onWebsite("Open on a phone or computer", WebAccess.shows(), null);
    }

    private void about() {
        title("About & updates", null);
        group("Updates");
        updateNote = Ui.rawText(this, Updater.installed(), Sp.SMALL, Ui.MUTED, false);
        View check = row(name("Check for updates"), updateNote, Updater.checked(), () -> Updater.checkAndOffer(this)); // the same check as from the phone page
        updateValue = (TextView) ((ViewGroup) check).getChildAt(1);
        toggle("autoUpdate", Updater.autoCheck(), Updater::setAutoCheck);
        // Only on a TV that blocks it until allowed; gone once allowed (this section is built again on return).
        Intent allow = ReopenAfterUpdate.allowScreen(this);
        if (allow != null) link("Open again after updates", "Lets Sidestream reopen automatically after an update", () -> {
            try {
                startActivity(allow);
            } catch (RuntimeException e) {
                Ui.notice(this, I18n.t("The TV's settings didn't open"));
            }
        });
        group("Feedback");
        // A code to scan, as for every address the TV shows: many TVs have no browser to open it in.
        link("Sidestream on GitHub", "Report a problem or suggest a feature",
                () -> Sheet.qr(this, "Sidestream on GitHub", Updater.PROJECT, "https://" + Updater.PROJECT, null));
        group("Privacy");
        notes(PRIVACY);
        group("License");
        notes(LICENSE);
        link("Read the licenses", "The full texts in English", () -> loadThenShow("licenses", () -> Licenses.each(Licenses.all(this)), this::licenses));
    }

    private void licenses(java.util.Map<String, String> texts) {
        Sheet.show(this, "Licenses", rows -> {
            for (java.util.Map.Entry<String, String> e : texts.entrySet()) rows.add(new Sheet.Row(e.getKey(), null,
                    () -> Sheet.show(this, "Licenses", only -> only.add(new Sheet.Row("✕  Close", null, () -> {
                    }, false))).note(e.getKey(), e.getValue()).onBack(() -> licenses(texts)), false));
        });
    }

    private TextView updateNote, updateValue;

    /** What Check for updates says, after a check from here or the website too: only what changed is written. */
    private void updateNow() {
        if (updateNote == null) return; // a held ▼ is on About & updates, which isn't drawn yet: it will say this itself
        Ui.setText(updateNote, Updater.installed());
        Ui.setText(updateValue, Updater.checked());
    }

    /** A card to read: titles, each with its text. It never has the highlight, and ▼ scrolls through it from the last setting. */
    private void notes(String[][] notes) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.rounded(Ui.CARD, Ui.dp(this, 12)));
        card.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 12));
        for (String[] note : notes) {
            TextView title = name(note[0]);
            if (card.getChildCount() > 0) title.setPadding(0, Ui.dp(this, 10), 0, 0);
            card.addView(title);
            card.addView(Ui.rawText(this, said(note, I18n::t), Sp.SMALL, Ui.MUTED, false));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 8);
        pane.addView(card, lp);
    }

    /** How many session logs, crash reports or streams' chat stats to keep. */
    private void keep(String id, int[] steps, int now, java.util.function.IntConsumer set) {
        choose(label(id), note(id), SessionLog.keepLabel(now), names(steps, SessionLog::keepLabel), at(steps, now), i -> set.accept(steps[i]));
    }

    // ---------------- helpers ----------------

    static String startLabel(String s) {
        if (s.equals("last")) return "Last live channel";
        if (s.startsWith("lineup:")) return I18n.f("Line-up \"%s\"", s.substring(7));
        return "Home";
    }

    static String liveSortLabel(String s) {
        return s.equals("newest") ? "Most recently started" : s.equals("name") ? GroupSort.label(GroupSort.A_TO_Z) : "Most viewers";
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
        ImageLoader.navigation(e);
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
        if (f == paneScroll && (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_BACK)) {
            // Scrolled down a text longer than the screen, Android gives the highlight to what scrolls: still in the settings.
            if (down && e.getRepeatCount() == 0) leavePane();
            return true;
        }
        if (f != null && Ui.isInside(f, nav)) {
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down) focusPane();
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down && e.getRepeatCount() == 0) {
                    menuFrom = section;
                    resetTo(sections()[0][0], false);
                    side.focus();
                }
                return true;
            }
        } else if (f != null && Ui.isInside(f, pane)) {
            boolean atStart = SideBar.leftEnters(f, true);
            if (k == KeyEvent.KEYCODE_DPAD_LEFT && atStart) {
                View next = android.view.FocusFinder.getInstance().findNextFocus((ViewGroup) f.getRootView(), f, View.FOCUS_LEFT);
                if (next == null || !Ui.isInside(next, pane) || inOpenRow(f)) { // the rows of Home reach further left than the settings open under one
                    // One level for one press: held (to reach a name's first letter), it would leave the page and then the section.
                    if (down && e.getRepeatCount() == 0) leavePane();
                    return true;
                }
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

package app.rewind;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Home: Continue watching, Live now & Past streams (followed channels), Following, groups and saved multi-views. */
public class MainActivity extends Activity implements Screens.Told {

    private Diagnostics startup;
    private final ExecutorService io = Executors.newFixedThreadPool(6);
    private final Handler main = new Handler(Looper.getMainLooper());
    private ImageLoader images;
    private Store store;

    private LinearLayout continueRow, watchLaterRow, liveRow, guideRow, pastRow, followRow, groupsCol, recentRow, lineupsRow, catsRow;
    /** Home's Categories row: a tile for each category followed. */
    private CategoryRow catTiles;
    private LinearLayout continueFilterBar, liveFilterBar, pastFilterBar, followFilterBar, watchLaterFilterBar, recentFilterBar;
    private Service continueFilter, liveFilter, pastFilter, followFilter, watchLaterFilter, recentFilter;
    /** One block per home row, so rows can be put in the order chosen in Settings. */
    private final Map<String, LinearLayout> sections = new HashMap<>();
    private LinearLayout col;
    private String lastLayout = "";
    private final PastState pastAll = new PastState();

    /** A row of past streams and what it was last loaded from. */
    private static final class PastState {
        LinearLayout row;
        List<Video> videos = new ArrayList<>();
        String lastKeys = "";
        /** When the row is next loaded (0: now). Five minutes after a load; a minute after one where a channel didn't answer. */
        long nextLoad;
        int gen;
        /** Each channel's streams as last loaded, and when it may be asked again: a channel that fails keeps its streams. */
        final Map<String, List<Video>> byChannel = new HashMap<>();
        final Map<String, Long> retryAt = new HashMap<>();
        /** Where each service's channels carry on at the next load: more than a load's worth of follows take turns. */
        final Map<Service, Integer> turn = new EnumMap<>(Service.class);

        /** No channel is asked about any more: what they had goes, and so does an answer still on its way. */
        void empty() {
            gen++;
            videos.clear();
            byChannel.clear();
            retryAt.clear();
            lastKeys = "";
        }
    }
    private TextView liveStatus;
    private boolean followLoading;
    /** At the top of the page: when it last checked who's live. At the bottom, only while checking: a pop-up. */
    private TextView liveClock;
    private ProgressPill livePopup;
    /** Covers home while it first checks who's live (the remote waits then), so it never looks stuck. */
    private View loadingScreen;

    private View buildLoadingScreen() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER);
        box.setBackgroundColor(Ui.PANEL);
        box.setClickable(true); // nothing underneath can be reached
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.drawable.logo);
        box.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 72), Ui.dp(this, 72)));
        TextView name = Ui.text(this, "Sidestream", Sp.TITLE, Ui.TEXT, true);
        name.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 22));
        name.setGravity(android.view.Gravity.CENTER);
        box.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        android.widget.ProgressBar spin = Ui.spinner(this);
        box.addView(spin, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        TextView msg = Ui.text(this, "Checking who's live…", Sp.TEXT, Ui.MUTED, false);
        msg.setPadding(0, Ui.dp(this, 14), 0, 0);
        msg.setGravity(android.view.Gravity.CENTER);
        box.addView(msg, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.setVisibility(View.GONE);
        return box;
    }
    private long liveRefreshedAt;
    /** The last check had no answer from any service. */
    private boolean unreached;
    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            showLiveClock();
            if (System.currentTimeMillis() >= guideChangesAt) steady(() -> fillGuide(Ui.shownFollowed(store)));
            main.postDelayed(this, 30_000);
        }
    };

    /** Refresh chosen in the side menu: Home's pill shows while it runs, like an automatic check with the note on. */
    private boolean manualRefresh;
    /** The groups' categories are being asked who's live in them: part of the check, so the pill stays for it. */
    private boolean catsChecking;

    /**
     * The categories Home asks about: every one followed while its Categories row is on ({@code row}), and the ones
     * in groups while the group rows are ({@code groupRows}); once each, the row's first, at most as many as are kept.
     */
    static List<String> homeCategories(List<Store.Group> groups, List<String> followed, boolean row, boolean groupRows) {
        List<String> out = new ArrayList<>();
        if (row) out.addAll(CategoryLive.first(followed));
        if (groupRows) for (String c : groupCategories(groups, followed)) if (Store.nameAt(out, c) < 0) out.add(c);
        return out;
    }

    /** The categories the group rows list everyone live in: the groups' own that are followed, once each, the first {@link CategoryLive#MOST}. */
    static List<String> groupCategories(List<Store.Group> groups, List<String> followed) {
        List<String> out = new ArrayList<>();
        for (Store.Group g : groups) for (String c : Store.shownCats(g, followed)) if (Store.nameAt(out, c) < 0) out.add(c);
        return CategoryLive.first(out);
    }

    /** Whether a row is hidden in Settings: it's emptied then (its pictures go), and nothing is worked out for it. */
    private boolean hiddenRow(String id, LinearLayout row) {
        if (store.homeRowShown(id)) return false;
        if (row.getChildCount() != 0) row.removeAllViews();
        drawn.forget(row);
        return true;
    }

    /** The tiles of the categories followed (the first {@link CategoryLive#MOST}); drawn only when they or their pictures change. */
    private void fillCategories() {
        // Hidden, it has no tiles, so nothing is asked about them.
        List<Category> own = store.homeRowShown("categories") ? Categories.pictured(store, CategoryLive.first(store.categories())) : Collections.emptyList();
        boolean hadFocus = holdFocus(getCurrentFocus(), catsRow);
        if (catTiles.show(own, this::focusTopLeft)) Ui.setRowVisible(catsRow, !own.isEmpty());
        if (hadFocus) restoreFocus(catsRow, null);
        CategoryRow.pictures(store, own, io, main, () -> {
            if (!gone()) whenShown(this::fillCategories); // else onResume does, on coming back
        });
    }

    /** A category was unfollowed or put in a group from its menu: its tile and the group rows say so. */
    private void categoriesChanged() {
        fillCategories();
        fillGroups(Ui.shownFollowed(store));
    }

    /**
     * The categories' part of a check of who's live ({@code all}: every one now, else when their time has come): the pill stays until
     * they've answered, and counts them as it counts channels.
     */
    private void checkCategories(boolean all, boolean channelsToo) {
        final int gen = followGen;
        catsChecking = LiveRefresh.categories(store, java.util.Collections.emptyList(), all, channelsToo, () -> {
            if (gen != followGen || gone()) return;
            catsChecking = false;
            showLiveClock();
            // A refresh asked for counts the ones that weren't due too: no tile was waiting for those, so they're told.
            if (!stopped) catTiles.count(); // else onStop let go of them: onResume counts them
            drawGroupsAgain.run();
        }) > 0;
    }

    /**
     * Whether Home's pill says it's checking who's live: while a check runs, not over the loading screen (that says so
     * itself); with the pop-up on, a refresh chosen from the menu, or the first check still going once
     * the loading screen has gone (a slow service), when there's nothing on screen yet to go by.
     */
    static boolean livePill(boolean popUpOn, boolean manual, boolean checking, boolean loadingScreen, boolean checkedBefore) {
        return checking && !loadingScreen && (popUpOn || manual || !checkedBefore);
    }

    private void showLiveClock() {
        if (liveClock == null) return;
        if (!followLoading && !catsChecking) manualRefresh = false;
        if (livePill(Store.liveRefreshInfo(), manualRefresh, followLoading || catsChecking, holdKeys, liveRefreshedAt != 0)) livePopup.begin("live", I18n.t("Checking who's live…"));
        else livePopup.end("live");
        if (!Store.liveCheckedInfo() || liveRefreshedAt == 0) {
            liveClock.setVisibility(View.GONE);
            return;
        }
        Ui.setText(liveClock, I18n.t("Live checked") + " " + since(liveRefreshedAt)); // ticks every 30 s, changes once a minute
        liveClock.setVisibility(View.VISIBLE);
        placeClock();
    }
    private int followGen;
    private boolean firstFocusDone;
    private long lastFollowLoad;
    private String lastFollowKeys = "";
    /** Latest live status of followed channels, by Channel.key(). */
    private Map<String, Channel> fresh;
    private SideBar side;
    private TileScroll scroll;
    private View lastContent;
    private long lastRowStepAt;

    @Override
    protected void onCreate(Bundle b) {
        startup = Diagnostics.begin();
        super.onCreate(b);
        Provider.init(this);
        Ui.fullScreenBg(this);
        startup.initialized();
        images = new ImageLoader();
        store = new Store(this);

        TileScroll scroll = new TileScroll(this);
        scroll.keepsWhen(() -> touched);
        scroll.showsFrom(this::showFrom); // a row comes on with its title, not cut at the screen's edge
        scroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                v.removeOnLayoutChangeListener(this);
                startup.firstLayout();
                if (topLeftAfterLayout) {
                    topLeftAfterLayout = false;
                    if (!touched) main.post(MainActivity.this::focusTopLeft);
                }
            }
        });
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, Ui.dp(this, TOP_DP), 0, Ui.dp(this, 40));
        col.setClipChildren(false);
        // The page: the rows, with "Live checked …" in its top-right corner (it scrolls away with the page).
        android.widget.FrameLayout page = new android.widget.FrameLayout(this) {
            @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                super.onLayout(changed, l, t, r, b);
                settleBars(); // only what is hidden, which lays nothing out
            }
        };
        page.addView(col, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        liveClock = Ui.rawText(this, "", Sp.SMALL, Ui.MUTED, false);
        liveClock.setVisibility(View.GONE);
        android.widget.FrameLayout.LayoutParams lcp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.TOP | android.view.Gravity.END);
        lcp.topMargin = Ui.dp(this, TOP_DP + 16); // level with the first row's title
        lcp.rightMargin = Ui.dp(this, EDGE_DP);
        page.addView(liveClock, lcp);
        scroll.addView(page);

        // Left menu (WorldTV-style): a slim rail of icons that opens with labels when focused.
        side = SideBar.home(this, this::toTop, this::refresh);
        this.scroll = scroll;
        side.toContent = this::backToContent;

        continueRow = Ui.row(this, section("continue"), "Continue watching");
        continueFilterBar = addFilterBar(section("continue"));
        watchLaterRow = Ui.row(this, section("watchlater"), "Watch later");
        watchLaterFilterBar = addFilterBar(section("watchlater"));
        Ui.setRowVisible(watchLaterRow, false);
        liveRow = Ui.row(this, section("live"), "Live now");
        liveFilterBar = addFilterBar(section("live"), "Hold ▲  Row options"); // its order too
        liveStatus = Ui.message(this, "");
        liveStatus.setPadding(Ui.dp(this, 22), Ui.dp(this, 8), Ui.dp(this, 22), Ui.dp(this, 8));
        liveStatus.setVisibility(View.GONE);
        section("live").addView(liveStatus);
        guideRow = Ui.row(this, section("guide"), "Schedule");
        guideFilterBar = addFilterBar(section("guide"));
        Ui.setRowVisible(guideRow, false);
        pastRow = Ui.row(this, section("past"), "Past streams");
        pastFilterBar = addFilterBar(section("past"));
        Ui.setRowVisible(pastRow, false);
        pastAll.row = pastRow;
        followRow = Ui.row(this, section("following"), "Following");
        followFilterBar = addFilterBar(section("following"));
        groupsCol = section("groups");
        catsRow = Ui.row(this, section("categories"), "Categories");
        Ui.setRowVisible(catsRow, false);
        catTiles = new CategoryRow(this, catsRow, images, openCategory, categoryMenu);
        recentRow = Ui.row(this, section("recent"), "Recently watched");
        recentFilterBar = addFilterBar(section("recent"));
        Ui.setRowVisible(recentRow, false);
        // Each row keeps the service it was filtered to.
        continueFilter = store.homeFilter("continue");
        watchLaterFilter = store.homeFilter("watchlater");
        liveFilter = store.homeFilter("live");
        guideFilter = store.homeFilter("guide");
        pastFilter = store.homeFilter("past");
        followFilter = store.homeFilter("following");
        recentFilter = store.homeFilter("recent");
        lineupsRow = Ui.row(this, section("lineups"), "Multi-view line-ups");
        applyLayout();
        Importer.fillMissingPictures(store);
        if (b == null && Intent.ACTION_MAIN.equals(getIntent().getAction())) {
            openStartScreen();
            main.postDelayed(() -> {
                if (!gone()) Updater.checkDaily(this, io);
                Importer.repairNames();
            }, 6000);
        }

        android.widget.FrameLayout root = side.wrap(scroll);
        // A little pop-up at the bottom, only while it's checking who's live.
        livePopup = new ProgressPill(this, root);
        loadingScreen = buildLoadingScreen();
        root.addView(loadingScreen, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        scroll.getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {
            side.focusChanged(now);
            if (now == null) return;
            if (now != col && Ui.isInside(now, col)) { // the page itself only holds it while its rows are moved
                lastContent = now;
                barsFollow(now);
                spots.remove(col);
            } else if (side.contains(now) && !side.contains(was)) holdFocus(lastContent, col); // where to come back to, should its row be drawn again meanwhile
        });
    }

    /**
     * Refresh in the menu: who's live is checked again, and the past streams with it. With a check already on its way,
     * the pill says so and that check's answer is the one shown: a second one would ask every service again.
     */
    private void refresh() {
        pastAll.nextLoad = 0; // loaded again when the check is in, whichever it is
        // Before the check starts: it asks about every category then, not only the ones due, and the pill says so
        // even with the pop-up off.
        manualRefresh = true;
        if (!followLoading) loadFollowing();
        showLiveClock();
    }

    /** Out of the menu: back to the card it was entered from. */
    private void backToContent() {
        View back = cameFrom();
        if (back != null) back.requestFocus();
    }

    /** The card the menu was entered from: itself, or drawn again since, or the one now in its place; the first on the page when that's gone too. */
    private View cameFrom() {
        if (lastContent != null && lastContent.isShown()) return lastContent;
        View again = placeOf(spots.get(col), col);
        return again != null ? again : firstIn(col);
    }

    /** Home in the menu: back to the top of the screen. */
    private void toTop() {
        scroll.smoothScrollTo(0, 0);
        View first = topTile(col); // not its row's buttons, which come before it
        if (first == null) first = firstIn(col);
        if (first != null) first.requestFocus();
    }

    /**
     * The first view in {@code g} that can take the highlight, in the order the views were added. Android's own list
     * (addFocusables) goes by where they are on screen: a tile drawn again a moment ago has no place yet and came
     * first, so Home opened with the highlight on the second or third tile when that one's count had changed.
     */
    private static View firstIn(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i);
            if (v.getVisibility() != View.VISIBLE) continue;
            View in = v instanceof ViewGroup ? firstIn((ViewGroup) v) : null;
            if (in != null) return in;
            if (v.isFocusable() && v.isShown()) return v;
        }
        return null;
    }

    /** Followed channels' pictures were looked up: redraw the channel cards. */
    void picturesUpdated() {
        if (gone()) return;
        if (fresh != null) for (Store.Followed f : store.allFollowed()) {
            Channel c = fresh.get(f.key().toLowerCase(java.util.Locale.ROOT));
            if (c == null) continue;
            if (!f.avatar.isEmpty()) c.avatar = f.avatar;
            if (!f.name.isEmpty()) c.name = f.name;
        }
        whenShown(this::fillFollowing);
    }

    /** Settings → When Sidestream starts: straight into the last live channel or a saved line-up. */
    private void openStartScreen() {
        String start = store.startScreen();
        if (start.startsWith("lineup:")) {
            for (Store.Lineup l : store.lineups()) {
                if (l.name.equals(start.substring(7))) {
                    MultiView.openLineup(this, l);
                    return;
                }
            }
        } else if (start.equals("last")) {
            List<Channel> recent = store.recentChannels();
            Store.Lineup multi = store.lastMulti();
            io.execute(() -> {
                // Several streams at once last time: those of them live now, together again.
                if (multi != null) {
                    List<Channel> live = new ArrayList<>();
                    for (Channel r : multi.channels) {
                        if (!Provider.usable(r.service)) { // its live state can't be asked here (no key): back as it was
                            if (Provider.shown(r.service)) live.add(r);
                            continue;
                        }
                        try {
                            Channel c = Provider.of(r.service).channel(r.id);
                            if (c != null && c.live) live.add(c);
                        } catch (Exception ignored) {
                        }
                    }
                    if (!live.isEmpty()) {
                        main.post(() -> {
                            if (!startScreenOpens()) return;
                            Ui.notice(this, I18n.f("Back to %s", Ui.names(live)));
                            MultiView.reopenLast(this, multi, live);
                        });
                        return;
                    }
                }
                // The most recent of the last few channels you watched that is live now.
                for (int i = 0; i < Math.min(3, recent.size()); i++) {
                    Channel r = recent.get(i);
                    if (!Provider.usable(r.service)) continue;
                    try {
                        Channel c = Provider.of(r.service).channel(r.id);
                        if (c != null && c.live) {
                            main.post(() -> {
                                if (!startScreenOpens()) return;
                                Ui.notice(this, I18n.f("Back to %s", c.name));
                                Ui.openLive(this, c);
                            });
                            return;
                        }
                    } catch (Exception ignored) {
                    }
                }
            });
        }
    }

    /** Home has had the window's focus at some point (so losing it means another screen is in front). */
    private boolean everFocused;

    private boolean startScreenOpens() {
        return !gone() && startScreenOpens(touched, hasWindowFocus(), everFocused);
    }

    /**
     * The channels were checked: does "When Sidestream starts" still open its stream? Not once a key was pressed on home,
     * nor with another screen in front (a stream opened meanwhile): it would start over whatever was picked.
     * Home not having been in front yet is fine: a quick answer can come before the first frame.
     */
    static boolean startScreenOpens(boolean touched, boolean focused, boolean everFocused) {
        return !touched && (focused || !everFocused);
    }

    private LinearLayout section(String id) {
        LinearLayout l = sections.get(id);
        if (l == null) {
            l = new LinearLayout(this);
            l.setOrientation(LinearLayout.VERTICAL);
            l.setClipChildren(false);
            sections.put(id, l);
        }
        return l;
    }

    /** Puts the rows in the order chosen in Settings and leaves out hidden ones. The highlight stays on its tile, or goes to the first when its row is hidden now. */
    private void applyLayout() {
        String key = store.homeLayoutKey();
        if (key.equals(lastLayout)) return;
        lastLayout = key;
        View focused = getCurrentFocus();
        LinearLayout had = sections.values().stream().filter(l -> holdFocus(focused, l)).findFirst().orElse(null);
        FocusHold.take(col); // it waits on the page while the rows are out of it, not on the menu
        for (LinearLayout l : sections.values()) col.removeView(l);
        for (String id : store.homeRows()) {
            LinearLayout l = sections.get(id);
            if (l == null) continue;
            l.setVisibility(store.homeRowShown(id) ? View.VISIBLE : View.GONE);
            col.addView(l);
        }
        FocusHold.release(col, () -> {
            if (had != null && had.getVisibility() == View.VISIBLE) restoreFocus(had, null);
            else focusTopLeft();
            // A row that only moved isn't laid out again, and then Android gives the highlight back to the page's first button.
            View now = getCurrentFocus();
            if (now != null) now.requestLayout();
        });
    }

    /** While home is on screen: look again for who's live, as often as Settings says. */
    private final Runnable liveTick = new Runnable() {
        @Override
        public void run() {
            // A slow service can outlast the interval. Let it finish instead of invalidating
            // its generation and starting the same requests again.
            if (followLoading) {
                main.postDelayed(this, 5000L);
                return;
            }
            if (adoptShared()) return; // it schedules the next tick
            if (liveCheckDue()) loadFollowing();
            main.postDelayed(this, nextLiveCheck());
        }
    };

    /**
     * Home is behind another screen (a stream): answers that come in meanwhile keep their data, but no row is drawn
     * for nobody to see. Coming back, onResume draws every row once from what's known, each only where it changed.
     */
    private boolean stopped;

    /** Draws the rows now, unless home is behind another screen: then onResume does, on coming back. */
    private void whenShown(Runnable draw) {
        if (!stopped) draw.run();
    }

    @Override
    protected void onStart() {
        super.onStart();
        stopped = false;
        if (groupsDue) {
            groupsDue = false;
            fillGroups(Ui.shownFollowed(store));
        }
    }

    @Override
    protected void onStop() {
        stopped = true;
        catTiles.close(); // behind another screen the tiles' counts aren't asked for: onResume draws them
        main.removeCallbacks(partialLive);
        super.onStop();
    }

    @Override
    protected void onPause() {
        super.onPause();
        main.removeCallbacks(liveTick);
        main.removeCallbacks(partialLive);
        main.removeCallbacks(clockTick);
        LeftAt.listen(null);
        upHold.reset();
        if (holdKeys) releaseKeys(false);
    }

    /** A stream's picture from where it was left was saved (or lost): its Continue watching tile is drawn with it. */
    private final Runnable pictureSaved = this::fillContinue;

    @Override
    protected void onResume() {
        super.onResume();
        images.retryMissing(); // rows that haven't changed keep their tiles
        LeftAt.listen(pictureSaved); // a stream just left may still be saving its picture
        main.removeCallbacks(liveTick);
        // The next check when it's due (counting from the last one), not a full interval from now.
        main.postDelayed(liveTick, nextLiveCheck());
        main.removeCallbacks(clockTick);
        main.postDelayed(clockTick, 30_000);
        showLiveClock(); // as Settings has it now, and not as old as when Home was left: the tick is half a minute away
        applyLayout();
        String shown = shownServices();
        boolean otherServices = lastShown != null && !lastShown.equals(shown);
        lastShown = shown;
        fillContinue();
        fillWatchLater();
        fillLineups();
        fillCategories();
        if (otherServices) {
            pastAll.nextLoad = 0;
            fillPast();
            loadFollowing();
            return;
        }
        Importer.repairNames();
        // Opening Sidestream: check who's live, holding the remote until that's in (every row is still arriving).
        // Back from Settings, Stats or a stream: only when the last check is older than "Check who's live" says,
        // or the follows changed; otherwise the rows are redrawn from what's known.
        if (!startFocusSet && openFromSaved()) return;
        if (!startFocusSet) holdKeysWhileLoading();
        else if (adoptShared()) return;
        if (!followKeys().equals(lastFollowKeys) || (!followLoading && (!startFocusSet || liveCheckDue()))) {
            fillPast(); // what's kept, till the check is in
            loadFollowing();
        } else {
            fillFollowing();
            loadPast(false); // draws the row
        }
    }

    /** A saved check younger than this opens home straight away; an older one waits behind the loading screen. */
    private static final long SAVED_MAX_MS = 2 * 60 * 60_000L;

    /**
     * Opening Sidestream with a recent saved check of who's live: home shows it at once (the top-right note says how
     * old it is) and the remote works right away, while a fresh check fills in each service as it answers.
     */
    private boolean openFromSaved() {
        LiveState.Snapshot snap = LiveState.read();
        if (snap == null || snap.age() < 0 || snap.age() > SAVED_MAX_MS) return false;
        fresh = snap.live;
        liveRefreshedAt = snap.at;
        seenSavedAt = snap.at;
        startFocusSet = true;
        loadFollowing(); // draws the saved rows first, then checks
        topLeftAfterLayout = true; // tiles count as on screen only once they're laid out
        return true;
    }

    /**
     * The live pop-ups checked more recently than home did (while a stream was on screen): use that check
     * instead of asking every service again. True when it did.
     */
    private boolean adoptShared() {
        if (followLoading) return false;
        LiveState.Snapshot snap = LiveState.newerThan(seenSavedAt);
        long interval = Store.liveCheckSec() * 1000L;
        if (snap == null || snap.age() > interval - 10_000 || !followKeys().equals(lastFollowKeys)) return false;
        java.util.Set<String> mine = new java.util.HashSet<>(); // not channels of a service that was turned off since
        for (Store.Followed f : store.allFollowed()) if (Provider.usable(f.service)) mine.add(LiveState.key(f));
        if (!snap.covers(mine)) return false; // a service didn't answer it, or was turned on since: home asks itself
        seenSavedAt = snap.at;
        fresh = LiveState.adopt(fresh, snap.live, mine);
        lastFollowLoad = snap.at;
        liveRefreshedAt = snap.at;
        checkCategories(false, false); // the pop-ups' check is of the channels only
        showLiveClock();
        main.removeCallbacks(liveTick);
        main.postDelayed(liveTick, Math.max(1000L, interval - snap.age()));
        steadyOrTop(() -> {
            fillFollowing();
            loadPast(false);
        });
        return true;
    }

    private boolean topLeftAfterLayout;

    /** The saved check home has already used (its own, or the live pop-ups'). */
    private long seenSavedAt;

    /** Before the first key press, updates keep the cursor on the top row's first tile; after it, where it is. */
    private boolean touched;

    private void steadyOrTop(Runnable fill) {
        if (touched) {
            steady(fill);
            return;
        }
        fill.run();
        focusTopLeft();
    }

    /** Opening home highlights a tile by itself, but never behind a menu already open over it (a link sent from the phone page). */
    private void firstFocus(View tile) {
        if (!Sheet.isOpen(this)) tile.requestFocus();
    }

    /** The first tile of the top row that has any, scrolled to the top. */
    private void focusTopLeft() {
        if (Sheet.isOpen(this)) return; // the menu keeps the highlight, as in firstFocus
        for (String id : store.homeRows()) {
            LinearLayout l = sections.get(id);
            if (l == null || l.getVisibility() != View.VISIBLE) continue;
            View tile = topTile(l);
            if (tile == null) continue;
            tile.requestFocus();
            scroll.post(() -> scroll.scrollTo(0, 0));
            return;
        }
    }

    /** The first tile of the first row made by Ui.row (its card strip carries the title as its tag) in {@code g}, however deep; null: none shows. */
    private static View topTile(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i);
            if (v.getVisibility() != View.VISIBLE || !(v instanceof ViewGroup)) continue;
            View tile;
            if (v instanceof android.widget.HorizontalScrollView) {
                if (((ViewGroup) v).getChildCount() == 0 || !(((ViewGroup) v).getChildAt(0).getTag() instanceof TextView)) continue;
                ViewGroup items = (ViewGroup) ((ViewGroup) v).getChildAt(0);
                tile = ((TextView) items.getTag()).getVisibility() != View.VISIBLE ? null : firstTile(items);
            } else tile = topTile((ViewGroup) v);
            if (tile != null) return tile;
        }
        return null;
    }

    private long nextLiveCheck() {
        long age = System.currentTimeMillis() - lastFollowLoad;
        return age < 0 ? 1000L : Math.max(1000L, Store.liveCheckSec() * 1000L - age);
    }

    /**
     * Whether Home's check asks about every category now: a refresh asked for, or its own time has come, however lately
     * another check asked about them (coming back from a stream does). Just opened ({@code lastLoad} 0): no, that goes by
     * when they were last asked about ({@link LiveRefresh#whole}).
     */
    static boolean everyCategory(boolean manual, long lastLoad, boolean due) {
        return manual || lastLoad > 0 && due;
    }

    private boolean liveCheckDue() {
        return nextLiveCheck() <= 1000L;
    }

    /**
     * Runs a refresh without moving the cursor: the focused tile (found again by its tag if its row was rebuilt)
     * or the filter pill stays at the same height on screen, however much the rows above it grew or shrank.
     */
    private void steady(Runnable fill) {
        View f = getCurrentFocus();
        if (f == null || holdKeys || !Ui.isInside(f, col) || (side != null && side.contains(f))) {
            fill.run();
            return;
        }
        String tag = f.getTag() instanceof String ? (String) f.getTag() : null;
        android.view.ViewParent bar = f.getParent(); // a pill's: its bar puts the highlight back itself
        List<ViewGroup> around = new ArrayList<>(); // its row first, then what that is in, up to all of home
        for (android.view.ViewParent p = f.getParent(); p instanceof ViewGroup && p != col; p = p.getParent()) around.add((ViewGroup) p);
        int before = yOnScreen(f);
        int[] aroundBefore = new int[around.size()];
        for (int i = 0; i < aroundBefore.length; i++) aroundBefore[i] = yOnScreen(around.get(i));
        int scrollBefore = scroll.getScrollY();
        fill.run();
        View now = getCurrentFocus();
        ViewGroup row = stillThere(around);
        if (tag != null && (now == null || !tag.equals(now.getTag()))) {
            // Its row was rebuilt: the same tile, new view. Looked for in its own row only (the nearest view around it
            // that's still there): a channel that went offline is gone from Live now (or was taken out of a group)
            // but still has a tile in Following, and the highlight mustn't follow it there. It stays with the tile
            // that took its place.
            View again = row.findViewWithTag(tag);
            if (again != null && again.isShown()) {
                again.requestFocus();
                now = again;
            }
        }
        if (now == null || !sameSpot(tag, now.getTag(), row != col && Ui.isInside(now, row), now.getParent() == bar)) return;
        // Another tile in its place (not as tall as the one that went, and not grown yet as that one was): the row is what stays put.
        final int rowAt = tag == null || tag.equals(now.getTag()) ? -1 : around.indexOf(row);
        final View keep = rowAt < 0 ? now : row;
        final int was = rowAt < 0 ? before : aroundBefore[rowAt];
        scroll.scrollTo(0, scrollBefore); // undo any jump from focusing
        scroll.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                scroll.getViewTreeObserver().removeOnPreDrawListener(this);
                int dy = yOnScreen(keep) - was;
                if (dy != 0) scroll.scrollBy(0, dy); // before the frame is drawn: no visible jump
                scroll.settle(); // it was still scrolling into view when the refresh stopped that: it's brought in after all
                return true;
            }
        });
    }

    /** The first of {@code around} (a tile's row, then what that is in) still part of home after a refresh; all of home when none is. */
    private ViewGroup stillThere(List<ViewGroup> around) {
        for (ViewGroup g : around) if (Ui.isInside(g, col)) return g;
        return col;
    }

    /**
     * Whether the highlight is, after a refresh, where it was before (so it's held at the same height on screen): on
     * the tile with the same {@code tag}, or with that one gone on another in the same row; for a view without a tag, in
     * the same bar.
     */
    static boolean sameSpot(String tag, Object nowTag, boolean sameRow, boolean sameBar) {
        return tag != null ? tag.equals(nowTag) || sameRow : sameBar;
    }

    private static int yOnScreen(View v) {
        int[] xy = new int[2];
        v.getLocationOnScreen(xy);
        return xy[1];
    }

    /** True while home is checking who's live on opening: arrows and OK wait (Back still works). */
    private boolean holdKeys;
    private static final long HOLD_KEYS_MAX_MS = 15_000;
    private final Runnable releaseKeys = this::releaseKeys;

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) everFocused = true;
        // A launch interrupted by another screen can release the key lock before Home is visible.
        if (focused && startFocusSet && !holdKeys) startup.ready();
    }

    private void holdKeysWhileLoading() {
        holdKeys = true;
        loadingScreen.animate().cancel();
        loadingScreen.setAlpha(1f);
        loadingScreen.setVisibility(View.VISIBLE);
        main.removeCallbacks(releaseKeys);
        main.postDelayed(releaseKeys, HOLD_KEYS_MAX_MS); // a slow service never locks the remote for long
    }

    private void releaseKeys() {
        releaseKeys(true);
    }

    private void releaseKeys(boolean interactive) {
        main.removeCallbacks(releaseKeys);
        if (!holdKeys) return;
        holdKeys = false;
        showLiveClock(); // a first check still going: the pill takes over from the loading screen
        if (interactive && hasWindowFocus() && !isFinishing()) startup.ready();
        loadingScreen.animate().alpha(0f).setDuration(250).withEndAction(() -> loadingScreen.setVisibility(View.GONE)).start();
        if (!startFocusSet) {
            // First time in: start at the top row's first tile, now that every row is in place.
            startFocusSet = true;
            focusTopLeft();
        }
    }

    private boolean startFocusSet;

    private String followKeys() {
        StringBuilder b = new StringBuilder();
        for (Store.Followed f : store.allFollowed()) if (Provider.shown(f.service)) b.append(f.key().toLowerCase(java.util.Locale.ROOT)).append(',');
        return b.toString();
    }

    private String lastShown;

    private static String shownServices() {
        StringBuilder b = new StringBuilder();
        for (Service s : Service.values()) if (Provider.shown(s)) b.append(s.name()).append(',');
        return b.toString();
    }

    /** Finished, or destroyed by recreate() (which doesn't count as finishing). */
    private boolean gone() {
        return isFinishing() || isDestroyed();
    }

    @Override
    protected void onDestroy() {
        CategoryLive.forget(groupsAgain);
        catTiles.close();
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        images.shutdown();
        super.onDestroy();
    }

    // ---------------- accounts ----------------

    /** From the screen's top edge to the first row. */
    private static final int TOP_DP = 30;
    /** From the screen's right edge to "Live checked …", and to a row's buttons where a long title pushes them that far. */
    private static final int EDGE_DP = 28;

    /** A row's buttons: beside its title, on the same line, shown only on the row with the highlight ({@link #settleBars}). */
    private LinearLayout addFilterBar(LinearLayout sec) {
        return addFilterBar(sec, "Hold ▲  Filter");
    }

    private LinearLayout addFilterBar(LinearLayout sec, String hintText) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        hs.setPaddingRelative(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 6)); // level with the title, a little room over the tiles
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(bar);
        hs.setVisibility(View.GONE);
        LinearLayout line = (LinearLayout) sec.getChildAt(0);
        line.addView(hs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView hint = Ui.keys(this, hintText, Sp.SMALL, Ui.MUTED, false);
        hint.setSingleLine(true);
        hint.setGravity(Gravity.CENTER_VERTICAL);
        hint.setPaddingRelative(0, Ui.dp(this, 12), Ui.dp(this, EDGE_DP), Ui.dp(this, 6));
        hint.setVisibility(View.GONE);
        line.addView(hint, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return bar;
    }

    /** The row with the highlight, or the last that had it (while the menu has it): the one whose buttons show. */
    private View hereRow;
    /** Whether the highlight is inside {@link #hereRow}'s buttons (the Hold ▲ hint hides while there). */
    private boolean hereInBar;

    /** The row (its title, buttons and tiles; one for each group) that {@code v} is in; null: none. */
    private View rowOf(View v) {
        for (; v != null && v != col; v = v.getParent() instanceof View ? (View) v.getParent() : null)
            if (v != groupsCol && (v.getParent() == col || v.getParent() == groupsCol)) return v;
        return null;
    }

    /** Where a row's buttons are; null: it can't have any. */
    private static View barOf(View row) {
        View line = row instanceof ViewGroup && ((ViewGroup) row).getChildCount() > 0 ? ((ViewGroup) row).getChildAt(0) : null;
        return line instanceof LinearLayout ? ((LinearLayout) line).getChildAt(1) : null;
    }

    /** The Hold ▲ hint beside a row's buttons; null: the row has no button bar. */
    private static View hintOf(View row) {
        View line = row instanceof ViewGroup && ((ViewGroup) row).getChildCount() > 0 ? ((ViewGroup) row).getChildAt(0) : null;
        return line instanceof LinearLayout && ((LinearLayout) line).getChildCount() > 2 ? ((LinearLayout) line).getChildAt(2) : null;
    }

    /** Where a row's tiles are; null: not made yet. */
    private static ViewGroup stripOf(View row) {
        View strip = ((ViewGroup) row).getChildAt(1);
        return strip instanceof android.widget.HorizontalScrollView ? (ViewGroup) ((ViewGroup) strip).getChildAt(0) : null;
    }

    private static boolean hasTiles(View row) {
        ViewGroup strip = stripOf(row);
        return strip != null && strip.getChildCount() > 0 && ((View) strip.getParent()).getVisibility() == View.VISIBLE;
    }

    /** The highlight is on {@code now}: its row's buttons show and the last row's go (owner, 2026-12-29). They keep their room, so nothing is laid out. */
    private void barsFollow(View now) {
        View row = rowOf(now);
        if (row == null) return;
        View bar = barOf(row);
        boolean inBar = bar != null && Ui.isInside(now, bar);
        if (row == hereRow && inBar == hereInBar) return;
        View was = hereRow;
        hereRow = row;
        hereInBar = inBar;
        if (was != null && was != row) showBar(was);
        showBar(row);
        placeClock();
    }

    /** A row's buttons, if it has any (GONE: none), show while it has the highlight. A row without tiles keeps them: there is no other way to them. */
    private void showBar(View row) {
        View bar = barOf(row);
        if (bar == null || bar.getVisibility() == View.GONE) return;
        int want = row == hereRow || !hasTiles(row) ? View.VISIBLE : View.INVISIBLE;
        if (bar.getVisibility() != want) bar.setVisibility(want);
        View hint = hintOf(row);
        if (hint != null && hint.getVisibility() != View.GONE) {
            int wantHint = row == hereRow && !hereInBar && hasTiles(row) ? View.VISIBLE : View.INVISIBLE;
            if (hint.getVisibility() != wantHint) hint.setVisibility(wantHint);
        }
    }

    /** After every layout (a row may have got its first tile or lost its last, a button its name): each row's buttons as they should be. */
    private void settleBars() {
        for (int i = 0; i < col.getChildCount(); i++) if (col.getChildAt(i) != groupsCol) showBar(col.getChildAt(i));
        for (int i = 0; i < groupsCol.getChildCount(); i++) showBar(groupsCol.getChildAt(i));
        placeClock();
    }

    /** The rows that show, from the top of the page down. */
    private List<View> rows() {
        List<View> all = new ArrayList<>();
        for (int i = 0; i < col.getChildCount(); i++) {
            View row = col.getChildAt(i);
            if (row.getVisibility() != View.VISIBLE) continue;
            if (row == groupsCol) for (int g = 0; g < groupsCol.getChildCount(); g++) addShown(all, groupsCol.getChildAt(g));
            else addShown(all, row);
        }
        return all;
    }

    private static void addShown(List<View> all, View row) {
        TextView title = titleOf(row);
        if (title != null && title.getVisibility() == View.VISIBLE) all.add(row);
    }

    /** {@link TileScroll#rowFrom} for Home's rows that can take the highlight: what is above the first of those shows with it. */
    private int showFrom(int y) {
        List<View> rows = rows();
        rows.removeIf(row -> !hasTiles(row) && firstButton(row) == null);
        int[] tops = new int[rows.size()];
        for (int i = 0; i < tops.length; i++) tops[i] = rows.get(i).getTop() + (rows.get(i).getParent() == groupsCol ? groupsCol.getTop() : 0);
        return TileScroll.rowFrom(y, tops, Ui.dp(this, 12));
    }

    /** A row's title; null: it has none (nothing in it yet). */
    private static TextView titleOf(View row) {
        View line = row instanceof ViewGroup ? ((ViewGroup) row).getChildAt(0) : null;
        View title = line instanceof ViewGroup ? ((ViewGroup) line).getChildAt(0) : null;
        return title instanceof TextView ? (TextView) title : null;
    }

    /** "Live checked …" is at the right of the top row's line. Where the row's title, buttons, or Hold ▲ hint reach that far, it isn't drawn. */
    private void placeClock() {
        if (liveClock.getVisibility() != View.VISIBLE) return;
        List<View> rows = rows();
        View row = rows.isEmpty() ? null : rows.get(0), bar = barOf(row), hint = hintOf(row);
        TextView title = titleOf(row);
        int used = title == null || title.getLayout() == null ? 0 : title.getPaddingStart() + (int) Math.ceil(title.getLayout().getLineWidth(0));
        if (title != null && bar != null && bar.getVisibility() == View.VISIBLE) {
            used = title.getWidth() + bar.getWidth() - bar.getPaddingEnd();
            if (hint != null && hint.getVisibility() == View.VISIBLE) used = title.getWidth() + bar.getWidth() + hint.getWidth() - hint.getPaddingEnd();
        }
        liveClock.setAlpha(clockFits(col.getWidth(), used, Ui.dp(this, EDGE_DP) + liveClock.getWidth(), Ui.dp(this, 12)) ? 1 : 0);
    }

    /** Whether a line {@code width} wide has room for what it starts with and, {@code gap} from that, what is at its other end. */
    static boolean clockFits(int width, int start, int end, int gap) {
        return start + gap + end <= width;
    }

    /** Hold ▲ on a tile to reach its row's buttons; a quick ▲ tap steps straight to the row above (owner, 2026-12-30). */
    private final Press.Hold upHold = new Press.Hold();
    /** The tile Hold ▲ left for its row's buttons. */
    private View upFrom;

    /**
     * ▲ and ▼ step straight from row to row (tile to tile) so scrolling Home never catches on filter buttons; Hold ▲
     * jumps from any tile to its row's buttons (▼ or Back drops back to that tile, ▲ moves on to the row above). A row
     * with buttons and no tiles (its filter leaves none) is still stepped into by its buttons so the filter can be cleared.
     */
    private boolean barKey(android.view.KeyEvent e) {
        int k = e.getKeyCode();
        boolean up = k == android.view.KeyEvent.KEYCODE_DPAD_UP;
        boolean downKey = k == android.view.KeyEvent.KEYCODE_DPAD_DOWN;
        boolean back = k == android.view.KeyEvent.KEYCODE_BACK;
        if (!up) upHold.reset();
        View f = getCurrentFocus(), row = rowOf(f), host = barOf(row);
        if (row == null || f == row) {
            if (up) upHold.reset();
            return false;
        }
        boolean inButtons = host != null && Ui.isInside(f, host);
        boolean down = e.getAction() == android.view.KeyEvent.ACTION_DOWN;
        if (back && !eatBackUp) {
            if (!inButtons) return false;
            View tile = returnTile(row);
            if (tile == null) return false;
            if (down && e.getRepeatCount() == 0) {
                eatBackUp = true;
                scroll.goTo(tile);
            }
            return true;
        }
        if (!up && !downKey) return false;
        if (up) {
            View button = !inButtons && host != null && host.getVisibility() == View.VISIBLE ? firstButton(row) : null;
            int act = upHold.key(down, e.getRepeatCount(), e.getEventTime(), e.isCanceled(), button != null, true, () -> {
                if (button == null) return false;
                upFrom = f;
                scroll.goTo(button);
                return true;
            });
            if (act == Press.Hold.TAKEN) return true;
            if (act == Press.Hold.PRESSED) {
                stepUp(row, f);
                return true;
            }
            if (!down) return false;
            if (!inButtons) {
                stepUp(row, f);
                return true;
            }
        } else if (!down) return false;
        if (!inButtons) {
            View bare = bareRow(row, false);
            if (bare == null) return false;
            upFrom = f;
            scroll.goTo(bare);
            return true;
        }
        View tile = returnTile(row);
        View next = !up && tile != null ? tile : bareRow(row, up);
        if (next == null) next = beyond(row, tile != null ? tile : upFrom != null && Ui.isInside(upFrom, col) ? upFrom : null, up);
        if (next == null) {
            if (up) scroll.smoothScrollTo(0, 0);
            return up;
        }
        scroll.goTo(next);
        return true;
    }

    /** Steps straight up from tile {@code f} in {@code row} to the row above, skipping {@code row}'s own buttons. */
    private void stepUp(View row, View f) {
        View bare = bareRow(row, true);
        if (bare != null) {
            upFrom = f;
            scroll.goTo(bare);
            return;
        }
        View next = beyond(row, f, true);
        if (next != null) scroll.goTo(next);
        else scroll.smoothScrollTo(0, 0);
    }

    /** The tile in {@code row} that Hold ▲ left, or the row's first tile when it was drawn again or none was remembered. */
    private View returnTile(View row) {
        View tile = upFrom != null && Ui.isInside(upFrom, row) ? upFrom : null;
        ViewGroup strip = stripOf(row);
        if (tile == null && strip != null) {
            if (upFrom != null && upFrom.getTag() instanceof String) tile = strip.findViewWithTag(upFrom.getTag()); // drawn again since
            if (tile == null) tile = firstTile(strip);
        }
        return tile;
    }

    /** The first of a row's buttons; null: it has none. */
    private static View firstButton(View row) {
        View host = barOf(row);
        return host == null || host.getVisibility() == View.GONE ? null : ((ViewGroup) ((ViewGroup) host).getChildAt(0)).getChildAt(0);
    }

    /** The first button of the row above or below {@code row}, when that one has buttons and no tiles; else null. */
    private View bareRow(View row, boolean up) {
        List<View> rows = rows();
        int at = rows.indexOf(row), to = up ? at - 1 : at + 1;
        return at < 0 || to < 0 || to >= rows.size() || hasTiles(rows.get(to)) ? null : firstButton(rows.get(to));
    }

    /** What is above or below {@code row}, straight over or under {@code from}; null: from the left edge, where a row's first tile is. */
    private View beyond(View row, View from, boolean up) {
        android.graphics.Rect at = new android.graphics.Rect(0, 0, Ui.dp(this, Ui.WIDE_W), 0), all = new android.graphics.Rect();
        if (from != null) {
            from.getDrawingRect(at);
            col.offsetDescendantRectToMyCoords(from, at);
        }
        row.getDrawingRect(all);
        col.offsetDescendantRectToMyCoords(row, all);
        int edge = up ? all.top : all.bottom - 1; // the row's own edge: its buttons aren't beyond that
        at.set(at.left, edge, at.right, edge + 1);
        return android.view.FocusFinder.getInstance().findNextFocusFromRect(col, at, up ? View.FOCUS_UP : View.FOCUS_DOWN);
    }

    /** The row has buttons (again): they show if it has the highlight. */
    private void offer(View bar) {
        View row = rowOf(bar), hint = hintOf(row);
        if (bar.getVisibility() == View.GONE) bar.setVisibility(row == hereRow ? View.VISIBLE : View.INVISIBLE);
        if (hint != null && hint.getVisibility() == View.GONE) hint.setVisibility(row == hereRow && !hereInBar && hasTiles(row) ? View.VISIBLE : View.INVISIBLE);
    }

    /** The row has no buttons right now: hide both the strip and its Hold ▲ hint. */
    private void hideBar(View bar) {
        bar.setVisibility(View.GONE);
        View hint = hintOf(rowOf(bar));
        if (hint != null) hint.setVisibility(View.GONE);
    }

    /** The service pill's tag; a group's has the group before it. */
    private static final String SERVICE_PILL = "service";

    /** Populates service filter pills (All + each service present) when 2+ services exist in the row. */
    private Service fillFilterBar(LinearLayout bar, Map<Service, Integer> counts, Service selected, java.util.function.Consumer<Service> onSelect) {
        return fillFilterBar(bar, counts, Collections.emptySet(), selected, onSelect);
    }

    /** As above; services in {@code always} get a pill even with nothing in the row right now. */
    private Service fillFilterBar(LinearLayout bar, Map<Service, Integer> counts, java.util.Set<Service> always, Service selected,
                                  java.util.function.Consumer<Service> onSelect) {
        return fillFilterBar(bar, counts, always, selected, -1, onSelect, s -> Collections.emptyList());
    }

    /**
     * {@code allTotal}: the number on the All pill when it isn't the sum of the services (-1: the sum). {@code more}: the
     * row's other buttons, for the service that turns out to be chosen (null: all); they show with one service too.
     */
    private Service fillFilterBar(LinearLayout bar, Map<Service, Integer> counts, java.util.Set<Service> always, Service selected,
                                  int allTotal, java.util.function.Consumer<Service> onSelect, java.util.function.Function<Service, List<Tile>> more) {
        View barHost = (View) bar.getParent();
        List<Service> present = new ArrayList<>();
        int total = 0;
        for (Service s : Service.values()) {
            Integer c = counts.get(s);
            if ((c != null && c > 0) || always.contains(s)) {
                present.add(s);
                if (c != null) total += c;
            }
        }
        boolean several = present.size() > 1;
        if (selected != null && !(several && present.contains(selected))) selected = null;
        List<Tile> others = more.apply(selected);
        if (!several && others.isEmpty()) {
            FocusHold.take(bar);
            bar.removeAllViews();
            drawn.forget(bar);
            FocusHold.release(bar, () -> { // the highlight was on a button: down to the row's tiles, before the bar goes
                View to = returnTile(rowOf(bar));
                if (to == null) {
                    barHost.setVisibility(View.INVISIBLE); // no tiles either: the first thing on Home that isn't this bar
                    to = firstIn(col);
                }
                if (to != null) to.requestFocus();
            });
            hideBar(barHost);
            return null;
        }
        List<Object> from = new ArrayList<>();
        for (Tile t : others) from.addAll(t.look);
        from.add(selected == null ? "" : selected.name());
        from.add(String.valueOf(allTotal >= 0 ? allTotal : total));
        for (Service s : present) from.add(s.name() + counts.get(s));
        if (drawn.same(bar, from)) return selected;
        FocusHold.take(bar); // the highlight on a button waits on the bar, or it would jump to the top of Home and back
        bar.removeAllViews();
        offer(barHost);
        if (several) addServicePill(bar, present, counts, selected, allTotal >= 0 ? allTotal : total, onSelect);
        for (Tile t : others) bar.addView(tagged(t.make.get(), (String) t.look.get(0)));
        FocusHold.give(bar); // the same button, drawn again
        return selected;
    }

    /** What picking a service on a row's pill does: the row keeps it ({@code keep}, and saved as {@code id}'s), and shows it from its start. */
    private java.util.function.Consumer<Service> picks(String id, LinearLayout row, java.util.function.Consumer<Service> keep, Runnable refill) {
        return s -> {
            keep.accept(s);
            store.setHomeFilter(id, s);
            ((android.widget.HorizontalScrollView) row.getParent()).scrollTo(0, 0);
            refill.run();
        };
    }

    private void addServicePill(LinearLayout bar, List<Service> present, Map<Service, Integer> counts, Service current, int allCount,
                                java.util.function.Consumer<Service> onSelect) {
        Integer count = current == null ? null : counts.get(current);
        String label = (current == null
                ? I18n.t("All services") + " (" + allCount + ")"
                : current.label + " (" + (count == null ? 0 : count) + ")") + " ▾";
        TextView pill = GroupBar.servicePill(this, current, label, v -> Ui.serviceSheet(this, v, present, counts, allCount, current, onSelect));
        pill.setTag(SERVICE_PILL);
        bar.addView(pill);
    }

    /** Live now's order, as Settings → Home screen has it (owner, 2026-12-31): one setting, the same choices. Nothing with fewer than two streams to order. */
    private List<Tile> liveSortPill(int streams) {
        if (streams < 2) return Collections.emptyList();
        List<RowOption> its = RowOption.of(store, "live");
        if (its.isEmpty()) return Collections.emptyList(); // the row was turned off on the website this moment
        RowOption order = its.get(0);
        int at = Math.max(0, order.current());
        return Collections.singletonList(new Tile(java.util.Arrays.asList("sort", order.values[at]),
                () -> GroupBar.sortPill(this, order.names[at], at != 0, v -> Ui.choiceSheet(this, v, null, order.names, null, at, i -> {
                    if (i == at) return;
                    order.set.accept(order.values[i]);
                    ((android.widget.HorizontalScrollView) liveRow.getParent()).scrollTo(0, 0);
                    fillFollowing();
                }, null)), 0));
    }

    // ---------------- Continue watching ----------------

    /** "5 min ago", "3 h ago", "2 days ago". */
    static String since(long at) {
        long m = Math.max(0, (System.currentTimeMillis() - at) / 60_000);
        if (m < 1) return I18n.t("just now");
        if (m < 60) return I18n.f("%d min ago", m);
        if (m < 48 * 60) return I18n.f("%d h ago", m / 60);
        return I18n.f("%d days ago", m / 1440);
    }

    /** When each channel was last asked whether it's still live (for Continue watching's LIVE marks). */
    private static final Map<String, Long> liveCheckedAt = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Entries saved while their stream was live keep a LIVE mark until the stream ends. Channels the home screen
     * doesn't follow never come up in Past streams, so ask each one directly (every few minutes at most).
     */
    /** What each service looks a channel up by: Kick its name in the address, the others the channel id. */
    private static String channelKey(Video v) {
        return v.service == Service.KICK ? J.first(v.channelLogin, v.channelId) : v.channelId;
    }

    private void checkStillLive(List<Store.Progress> list) {
        long now = System.currentTimeMillis();
        List<Store.Progress> ask = new ArrayList<>();
        for (Store.Progress p : list) {
            if (!p.live && !p.endedLive) continue; // an ended one is checked too: it may have been marked too early
            Video v = p.video;
            String who = channelKey(v);
            if (who == null || who.isEmpty()) continue;
            String key = v.service + ":" + who.toLowerCase(java.util.Locale.ROOT);
            Long at = liveCheckedAt.get(key);
            if (at != null && now - at < 5 * 60_000L) continue;
            liveCheckedAt.put(key, now);
            ask.add(p);
        }
        if (ask.isEmpty()) return;
        io.execute(() -> {
            Map<Store.Progress, Long> ended = new HashMap<>(); // → the finished recording's length, 0 when not found
            List<Channel> stillLive = new ArrayList<>();
            boolean replayChanged = false;
            for (Store.Progress p : ask) {
                try {
                    boolean before = p.live && Replays.canContinue(p.video, p);
                    Provider pr = Provider.of(p.video.service);
                    Channel c = pr.channel(channelKey(p.video));
                    if (c != null && c.live && !p.live) stillLive.add(c);
                    if (c != null && c.live && p.live) {
                        if (p.video.service == Service.YOUTUBE && YouTubeWeb.knownDvr(p.video.id) == null) Replays.saved(p.video);
                        if (before != Replays.canContinue(p.video, p)) replayChanged = true;
                    }
                    if (c == null || c.live || !p.live) continue;
                    long length = 0;
                    try {
                        Channel ch = Ui.channelOf(p.video);
                        ch.id = channelKey(p.video);
                        for (Video v : pr.videos(ch)) if (v.id.equals(p.video.id)) length = v.durationMs;
                    } catch (Exception ignored) {
                    }
                    ended.put(p, length);
                } catch (Exception ignored) { // unknown: keep the mark, ask again later
                }
            }
            final boolean refreshReplay = replayChanged;
            if (ended.isEmpty() && stillLive.isEmpty() && !refreshReplay) return;
            main.post(() -> {
                if (gone()) return;
                for (Channel c : stillLive) store.markLiveAgain(c); // the same stream, still on: live again
                for (Map.Entry<Store.Progress, Long> e : ended.entrySet()) {
                    store.markEnded(e.getKey().video, e.getValue()); // now a past stream, with its full length when that's known
                }
                whenShown(() -> {
                    fillContinue();
                    if (refreshReplay) {
                        fillFollowing(true);
                        fillGroups(Ui.shownFollowed(store));
                        fillRecent();
                    }
                });
            });
        });
    }

    private static String continueDetails(Store.Progress p) {
        // Round-the-clock streams have run for days: an hour count like 892:34:55 means nothing there.
        if (p.live && !Replays.canContinue(p.video, p)) return I18n.f("watched %s", since(p.updatedAt));
        return p.live || p.endedLive
                ? Ui.spot(p, I18n.f("left off at %s", Ui.clock(p.positionMs)))
                : I18n.f("%s left", Ui.clock(p.durationMs - p.positionMs));
    }

    private void fillContinue() {
        if (hiddenRow("continue", continueRow)) return;
        View focused = getCurrentFocus();
        boolean hadFocus = holdFocus(focused, continueRow);
        List<Store.Progress> list = store.continueWatching();
        Map<Service, Integer> counts = new EnumMap<>(Service.class);
        for (Store.Progress p : list) counts.put(p.video.service, (counts.get(p.video.service) == null ? 0 : counts.get(p.video.service)) + 1);
        Service effContinue = fillFilterBar(continueFilterBar, counts, continueFilter, picks("continue", continueRow, s -> continueFilter = s, this::fillContinue));
        Ui.setRowVisible(continueRow, !list.isEmpty());
        List<Tile> tiles = new ArrayList<>();
        for (Store.Progress p : list) {
            if (effContinue != null && p.video.service != effContinue) continue;
            LeftAt.want(p.video, p.positionMs); // none from about there yet: the service's own, drawn when it's here
            String details = continueDetails(p), picture = LeftAt.address(p.video, p.positionMs); // worked out once: compared, then drawn
            tiles.add(videoTileOf(p.video, p, details, picture, false, () -> Ui.resumeCard(this, images, p, details, picture)));
        }
        drawTiles(continueRow, Collections.emptyList(), tiles, null);
        if (hadFocus) restoreFocus(continueRow, continueFilterBar);
        else if (!firstFocusDone && continueRow.getChildCount() > 0) {
            firstFocus(continueRow.getChildAt(0));
            firstFocusDone = true;
        }
        checkStillLive(list);
    }

    /** When a focused row is rebuilt and may have become empty, move focus to its filter bar or the first visible card. */
    /** The tile with the highlight in a row about to be rebuilt: what it shows, and where it sits. */
    private static final class Spot {
        String tag;
        final List<Integer> path = new ArrayList<>();
    }

    private final Map<View, Spot> spots = new HashMap<>();
    /** The "Watch together" tile: opens several streams, so the highlight never lands on it by itself. */
    private static final String TOGETHER = "together:";

    private static boolean together(View v) {
        return v != null && v.getTag() instanceof String && ((String) v.getTag()).startsWith(TOGETHER);
    }

    /** True when the highlight is in this row; remembers on which tile, for {@link #restoreFocus}. */
    private boolean holdFocus(View focused, ViewGroup row) {
        if (focused == null || !Ui.isInside(focused, row)) return false;
        Spot sp = new Spot();
        for (View v = focused; v != row; v = (View) v.getParent()) {
            sp.path.add(0, ((ViewGroup) v.getParent()).indexOfChild(v));
            if (sp.tag == null && v.getTag() instanceof String) sp.tag = (String) v.getTag();
        }
        spots.put(row, sp);
        return true;
    }

    /** After a rebuild: the same tile again wherever it is now, else the one in its place. */
    private void restoreFocus(ViewGroup row, LinearLayout filterBar) {
        View v = placeOf(spots.remove(row), row);
        if (v == null) v = firstTile(row);
        if (v == null && filterBar != null && filterBar.getChildCount() > 0) v = filterBar.getChildAt(0);
        if (v == null) v = firstIn(col);
        if (v != null) v.requestFocus();
    }

    /** The tile noted by {@link #holdFocus}, wherever it is in {@code row} now, else the one in its place; null when neither can take the highlight. */
    private static View placeOf(Spot sp, ViewGroup row) {
        if (sp == null) return null;
        List<View> way = new ArrayList<>(); // from the row down to the tile's place, as far as there is one
        View v = row;
        way.add(v);
        for (int i : sp.path) {
            if (!(v instanceof ViewGroup) || ((ViewGroup) v).getChildCount() == 0) break;
            v = ((ViewGroup) v).getChildAt(Math.min(i, ((ViewGroup) v).getChildCount() - 1));
            way.add(v);
        }
        if (together(v)) v = firstTile((ViewGroup) v.getParent());
        if (sp.tag != null) {
            // The same stream can be in several rows (the groups, Live now and Following): its own row first.
            View same = null;
            for (int i = way.size() - 1; i >= 0 && same == null; i--) same = way.get(i).findViewWithTag(sp.tag);
            if (same != null) v = same;
        }
        return v == null || v == row || !v.isFocusable() || !v.isShown() ? null : v;
    }

    /** The first tile of a row that is a stream or channel. */
    private static View firstTile(ViewGroup row) {
        View v = firstIn(row);
        if (together(v)) {
            ViewGroup strip = (ViewGroup) v.getParent();
            if (strip.getChildCount() > 1) return strip.getChildAt(1);
        }
        return v;
    }

    // ---------------- Watch later ----------------

    private void fillWatchLater() {
        if (hiddenRow("watchlater", watchLaterRow)) return;
        View focused = getCurrentFocus();
        boolean hadFocus = holdFocus(focused, watchLaterRow);
        List<Video> list = store.watchLater();
        list.removeIf(v -> !Provider.shown(v.service));
        Map<Service, Integer> wlCounts = new EnumMap<>(Service.class);
        for (Video v : list) wlCounts.merge(v.service, 1, Integer::sum);
        Service effWatchLater = fillFilterBar(watchLaterFilterBar, wlCounts, watchLaterFilter, picks("watchlater", watchLaterRow, s -> watchLaterFilter = s, this::fillWatchLater));
        Ui.setRowVisible(watchLaterRow, !list.isEmpty());
        if (effWatchLater != null) list.removeIf(v -> v.service != effWatchLater);
        List<Tile> tiles = new ArrayList<>();
        for (Video v : list) tiles.add(videoTileOf(v, store.getFor(v), false));
        drawTiles(watchLaterRow, Collections.emptyList(), tiles, null);
        if (hadFocus) restoreFocus(watchLaterRow, watchLaterFilterBar);
    }

    // ---------------- Live now & Following ----------------

    private final Runnable partialLive = () -> {
        if (!gone() && followLoading && !holdKeys && !stopped) steadyOrTop(() -> fillFollowing(true));
    };

    private void fillFollowing() {
        main.removeCallbacks(partialLive);
        fillFollowing(false);
    }

    /** Intermediate service answers only affect Live now. Rebuild the other rows once on completion. */
    private void fillFollowing(boolean liveOnly) {
        boolean showLive = !hiddenRow("live", liveRow);
        if (liveOnly && !showLive) return;
        List<Store.Followed> list = Ui.shownFollowed(store);
        View focused = getCurrentFocus();
        boolean hadLiveFocus = holdFocus(focused, liveRow), onLiveButton = focused != null && Ui.isInside(focused, liveFilterBar);
        boolean hadFollowFocus = !liveOnly && holdFocus(focused, followRow);
        if (liveOnly && list.isEmpty()) return;
        boolean showFollowing = store.homeRowShown("following");
        if (!liveOnly) {
            if (!list.isEmpty() && !showFollowing) {
                followRow.removeAllViews();
                drawn.forget(followRow);
            }
            Ui.setRowVisible(followRow, true);
        }
        if (list.isEmpty()) {
            liveRow.removeAllViews();
            drawn.forget(liveRow);
            Ui.setRowVisible(liveRow, false);
            fillFilterBar(liveFilterBar, Collections.emptyMap(), liveFilter, s -> {});
            fillFilterBar(followFilterBar, Collections.emptyMap(), followFilter, s -> {});
            liveStatus.setVisibility(View.GONE);
            drawTiles(followRow, Collections.emptyList(), Collections.singletonList(new Tile(Collections.singletonList("hint"), () -> {
                LinearLayout hint = Ui.wideCard(this, images, null, null, 0, 0, I18n.t("Follow channels to see them here"),
                        I18n.t("Search for a channel and choose Follow"));
                hint.setOnClickListener(v -> startActivity(new Intent(this, SearchActivity.class)));
                return tagged(hint, "hint");
            }, Ui.WIDE_W)), null);
        } else {
            List<Channel> live = new ArrayList<>(), off = new ArrayList<>();
            Map<Service, Integer> liveCounts = new EnumMap<>(Service.class);
            Map<Service, Integer> followCounts = new EnumMap<>(Service.class);
            for (Store.Followed f : list) {
                Channel c = fresh == null ? null : fresh.get(f.key().toLowerCase(java.util.Locale.ROOT));
                if (c == null) c = f.channel();
                followCounts.put(c.service, (followCounts.get(c.service) == null ? 0 : followCounts.get(c.service)) + 1);
                if (c.live) {
                    live.add(c);
                    if (!Store.hidden(c)) liveCounts.put(c.service, (liveCounts.get(c.service) == null ? 0 : liveCounts.get(c.service)) + 1);
                } else {
                    off.add(c);
                }
            }
            // Live now: only followed channels that are live right now, in the order chosen in Settings.
            if (showLive || showFollowing) {
                loadStarts(GroupSort.missingStarts(store, live, GroupSort.DEFAULT, requestedStarts), () -> steadyOrTop(this::fillFollowing));
                GroupSort.sortLive(store, live);
            }
            if (showLive) fillLive(Store.dropHidden(live), liveCounts, followCounts.keySet());
            if (!liveOnly && showFollowing) {
                // Following: all followed channels (live ones first with live ring), filterable by service.
                Service effFollow = fillFilterBar(followFilterBar, followCounts, followFilter, picks("following", followRow, s -> followFilter = s, this::fillFollowing));
                List<Channel> cards = new ArrayList<>();
                for (Channel c : live) if (effFollow == null || c.service == effFollow) cards.add(c);
                for (Channel c : off) if (effFollow == null || c.service == effFollow) cards.add(c);
                List<Tile> tiles = new ArrayList<>();
                for (Channel c : cards) tiles.add(channelTileOf(c, channelStatus(c), null));
                drawTiles(followRow, Collections.emptyList(), tiles, null);
            }
        }
        if (!liveOnly) {
            fillGuide(list);
            fillGroups(list);
            fillRecent();
        }
        if (hadLiveFocus || onLiveButton && !liveFilterBar.hasFocus() && !liveRow.hasFocus()) restoreFocus(liveRow, liveFilterBar); // its buttons went, and its last tile with them
        else if (hadFollowFocus) restoreFocus(followRow, followFilterBar);
        else if (!firstFocusDone) {
            if (liveRow.getChildCount() > 0) {
                View first = firstTile(liveRow);
                if (first != null) firstFocus(first); // none counts as shown while Sidestream is still opening: placed after layout
                firstFocusDone = true;
            } else if (followRow.getChildCount() > 0) {
                firstFocus(followRow.getChildAt(0));
                firstFocusDone = true;
            }
        }
    }

    /** Live now: {@code live}, everyone followed who is live and not hidden, in order; {@code followed}: every service with someone followed. */
    private void fillLive(List<Channel> live, Map<Service, Integer> liveCounts, java.util.Set<Service> followed) {
        // Pills for every service you follow, so you can see at a glance which have someone live.
        Service effLive = fillFilterBar(liveFilterBar, liveCounts, live.isEmpty() ? Collections.emptySet() : followed, liveFilter, -1, picks("live", liveRow, s -> liveFilter = s, this::fillFollowing), s -> liveSortPill(s == null ? live.size() : liveCounts.getOrDefault(s, 0)));
        List<Channel> filteredLive = new ArrayList<>();
        for (Channel c : live) if (effLive == null || c.service == effLive) filteredLive.add(c);
        if (filteredLive.isEmpty()) {
            liveRow.removeAllViews();
            drawn.forget(liveRow);
        }
        if (!filteredLive.isEmpty()) {
            Ui.setRowVisible(liveRow, true);
            liveStatus.setVisibility(View.GONE);
            List<Tile> tiles = new ArrayList<>();
            for (Channel c : filteredLive) tiles.add(liveTileOf(c));
            drawTiles(liveRow, Collections.singletonList(togetherLook(filteredLive)), tiles,
                    () -> addWatchTogetherCard(liveRow, filteredLive, "live"));
        } else if (!live.isEmpty() && effLive != null) {
            onlyLiveTitle();
            liveStatus.setVisibility(View.VISIBLE);
            Ui.setText(liveStatus, I18n.f("None of the %s channels you follow are live right now.", effLive.label));
        } else {
            onlyLiveTitle();
            boolean checking = followLoading && fresh == null;
            // While it checks, the pop-up says so (one indicator); this line only when that's turned off.
            liveStatus.setVisibility(checking && Store.liveRefreshInfo() ? View.GONE : View.VISIBLE);
            Ui.setText(liveStatus, !checking && unreached ? Ui.couldntReach(null)
                    : I18n.t(checking ? "Checking who's live…" : "None of your followed channels are live right now."));
        }
    }

    /** Live now without tiles: its title and pills stay. The title is never hidden on the way, which would lay Home out again after every check. */
    private void onlyLiveTitle() {
        ((View) liveRow.getParent()).setVisibility(View.GONE);
        ((View) liveRow.getTag()).setVisibility(View.VISIBLE);
    }

    /** What the rows were drawn from (building their tiles is most of the work of coming back to home). */
    private final RowKeys<View> drawn = new RowKeys<>();

    /**
     * One tile of a row: what it shows (its tag first), worked out once per redraw, and how it's built from that.
     * Comparing that with what's drawn leaves alone a tile that would come out the same.
     */
    private static final class Tile {
        final List<Object> look;
        final java.util.function.Supplier<View> make;
        final int widthDp;

        Tile(List<Object> look, java.util.function.Supplier<View> make, int widthDp) {
            this.look = look;
            this.make = make;
            this.widthDp = widthDp;
        }
    }

    /**
     * Draws a row of tiles: whole (after {@code begin}, which puts in what comes before them: Watch together) when its
     * {@code head} changed or its tiles are others or in another order; else only the tiles that show something else.
     */
    private void drawTiles(LinearLayout row, List<Object> head, List<Tile> tiles, Runnable begin) {
        List<Integer> changed = drawn.changed(row, head, looks(tiles));
        if (changed != RowKeys.ALL) {
            swapTiles(row, changed, tiles);
            return;
        }
        keepGrown(row, () -> {
            row.removeAllViews();
            if (begin != null) begin.run();
            for (Tile t : tiles) row.addView(t.make.get(), Ui.cardParams(this, t.widthDp));
        });
    }

    private static List<List<Object>> looks(List<Tile> tiles) {
        List<List<Object>> out = new ArrayList<>(tiles.size());
        for (Tile t : tiles) out.add(t.look);
        return out;
    }

    /** Puts new tiles in the places {@code changed} of the row's last {@code tiles.size()} (any before them stay). */
    private void swapTiles(LinearLayout row, List<Integer> changed, List<Tile> tiles) {
        int before = row.getChildCount() - tiles.size();
        for (int i : changed) FocusHold.swap(row, before + i, tiles.get(i).make.get(), Ui.cardParams(this, tiles.get(i).widthDp));
    }

    /**
     * Rebuilds a row whose highlighted tile comes back as a new view: that one starts as large as the highlighted
     * one was, instead of shrinking and growing again in front of you.
     */
    private void keepGrown(ViewGroup row, Runnable rebuild) {
        View had = FocusHold.take(row); // the row holds the highlight meanwhile, so it never passes anywhere else
        rebuild.run();
        View again = FocusHold.next(row);
        if (had != null && again != null && again != had && had.getTag() != null && had.getTag().equals(again.getTag())) FocusHold.grown(had, again);
        if (!FocusHold.give(row)) FocusHold.release(row, this::focusTopLeft); // nothing came back into it
    }

    /** The channel as the last check has it: a tile kept because it shows the same acts on the newest (its stream may be another). */
    private Channel latest(Channel c) {
        Channel now = fresh == null ? null : fresh.get(LiveState.key(c));
        return now != null ? now : c;
    }

    private List<Channel> latest(List<Channel> list) {
        List<Channel> out = new ArrayList<>(list.size());
        for (Channel c : list) out.add(latest(c));
        return out;
    }

    /** A live channel's tile. */
    private Tile liveTileOf(Channel c) {
        return new Tile(RowKeys.liveLook(c, Ui.liveDetails(c), Ui.liveStarted(store, c)),
                () -> tagged(liveTile(c), "c:" + c.key()), Ui.WIDE_W);
    }

    /** A category's tile, here and in a group's row: OK lists who's live in it (Search &amp; browse); holding OK: its groups, or unfollow. */
    private final CategoryRow.Chosen openCategory = ref -> SearchActivity.browse(this, ref),
            categoryMenu = ref -> Ui.categorySheet(this, store, ref, this::categoriesChanged);

    /**
     * A group's category as a tile among its channels' ones and of their size, pressed as the Categories row's is,
     * saying how many watch.
     */
    private Tile categoryTileOf(Category c, CategoryLive.Counts counts) {
        return new Tile(java.util.Arrays.<Object>asList("cat:" + c.ref(), c.image, Ui.categoryCounts(counts)),
                () -> CategoryRow.tile(this, images, c, openCategory, categoryMenu), Ui.CHANNEL_W);
    }

    /** A channel's round tile, saying {@code status} under it; {@code hold}: what Hold OK offers (null: the followed channel's menu). */
    private Tile channelTileOf(Channel c, String status, Runnable hold) {
        return new Tile(RowKeys.channelLook(c, status, Ui.liveStarted(store, c)), () -> {
            LinearLayout card = Ui.channelCard(this, images, c, status, store);
            card.setOnClickListener(v -> ChannelActivity.open(this, latest(c)));
            card.setOnLongClickListener(v -> {
                if (hold != null) hold.run();
                else followedOptions(latest(c));
                return true;
            });
            card.setTag("c:" + c.key());
            return card;
        }, Ui.CHANNEL_W);
    }

    /** A stream's tile; {@code listed}: one a list keeps (the tile acts on its {@link #latest(Video)}), else a saved one (Continue watching, Watch later). */
    private Tile videoTileOf(Video v, Store.Progress p, String details, String picture, boolean listed, java.util.function.Supplier<LinearLayout> card) {
        List<Object> look = new ArrayList<>();
        look.add("v:" + v.key());
        look.add(picture == null ? "" : picture); // a picture taken where it was left, in place of its own
        drawnFrom(look, v, p, details);
        if (listed) listedNow.put(v.key(), v, 0);
        return new Tile(look, () -> {
            LinearLayout c = card.get();
            attachVideoCard(c, v, !listed);
            return c;
        }, Ui.WIDE_W);
    }

    /** A past stream's tile: thumbnail, length, how far you got. */
    private Tile videoTileOf(Video v, Store.Progress p, boolean listed) {
        return videoTileOf(v, p, Ui.videoSubtitle(this, v, p), null, listed, () -> Ui.videoCard(this, Ui.WIDE_W, images, v, p));
    }

    /** The streams in lists by key, as last read: a tile that stays because it shows the same acts on the newest. */
    private final Recent<Video> listedNow = new Recent<>(300);

    private Video latest(Video v) {
        Video now = listedNow.get(v.key(), 0);
        return now == null ? v : now;
    }

    /** What a stream's tile shows; never the object itself, which each reading of a list makes anew. */
    static void drawnFrom(List<Object> to, Video v, Store.Progress p, String details) {
        Collections.addAll(to, v.key(), v.title, v.thumb, v.channelName, v.channelLogin, v.channelId, v.avatar, v.category, v.playUrl,
                v.live + " " + v.startedAt + " " + v.durationMs, details,
                p == null ? "" : p.positionMs + " " + p.durationMs + " " + p.live + " " + p.endedLive
                        + " " + Ui.tileProgress(v, p) + " " + Ui.tileStarted(v, p));
    }

    private String channelStatus(Channel c) {
        boolean known = fresh != null && Provider.of(c.service).ready();
        return c.live ? Ui.liveStatus(c) : (known ? "Offline" : "");
    }

    /** What the Watch together tile shows ("" when there's none): drawn again with its row when that changes. */
    private String togetherLook(List<Channel> live) {
        if (!store.watchTogetherCard() || live.size() < 2) return "";
        List<Channel> pick = live.subList(0, Math.min(MultiView.MAX, live.size()));
        return pick.size() + " " + pick.get(0).thumbUrl() + " " + Ui.names(pick);
    }

    private void addWatchTogetherCard(LinearLayout row, List<Channel> live, String rowKey) {
        if (togetherLook(live).isEmpty()) return;
        int n = Math.min(MultiView.MAX, live.size());
        List<Channel> pick = new ArrayList<>(live.subList(0, n));
        String badge = I18n.upper("Multi-view") + " · " + n;
        LinearLayout card = Ui.wideCard(this, images, pick.get(0).thumbUrl(), badge, Ui.LABEL, 0,
                I18n.f("Watch %d live together", n), Ui.names(pick));
        card.setOnClickListener(v -> MultiView.openChannels(this, latest(pick), store.multiFocus()));
        card.setTag(TOGETHER + rowKey);
        row.addView(card, Ui.cardParams(this, Ui.WIDE_W));
    }

    private static View tagged(View card, String tag) {
        card.setTag(tag);
        return card;
    }

    private LinearLayout liveTile(Channel c) {
        LinearLayout card = Ui.liveCard(this, Ui.WIDE_W, images, c, store);
        card.setOnClickListener(v -> {
            Channel now = latest(c);
            Ui.openLive(this, now, store);
        });
        card.setOnLongClickListener(v -> {
            followedOptions(latest(c));
            return true;
        });
        return card;
    }

    /** After hiding a channel: the rows that leave hidden channels out. */
    void refreshAfterHide() {
        fillFollowing();
        fillPast();
    }

    /** Changed on the phone & computer page: each row is drawn again only if it now shows something else, with the highlight where it was. */
    @Override
    public void savedChanged() {
        steadyOrTop(() -> {
            fillContinue();
            fillWatchLater();
            fillCategories();
            if (followsAdded(lastFollowKeys, followKeys())) loadFollowing(); // not known yet whether they're live
            else {
                fillFollowing();
                loadPast(false);
            }
        });
    }

    /** Whether a channel is followed now that wasn't in the last check (both as {@link #followKeys} lists them). */
    static boolean followsAdded(String checked, String now) {
        java.util.Set<String> known = new java.util.HashSet<>(java.util.Arrays.asList(checked.split(",")));
        for (String k : now.split(",")) if (!k.isEmpty() && !known.contains(k)) return true;
        return false;
    }

    void onGroupChange(boolean newFollow) {
        if (newFollow) fillFollowing();
        else fillGroups(Ui.shownFollowed(store));
    }

    private void followedOptions(Channel c) {
        Ui.channelSheet(this, store, c, this::refreshAfterHide);
    }

    /** The group pill just picked ("group_name|SERVICE"), to keep focus on it after the rows are rebuilt. */
    private String groupPillFocus;
    private View pillToFocus;

    /** The service a group is filtered to, when it has others too (as its pills are only there then). */
    static Service groupFilter(Map<Service, Integer> counts, Service chosen) {
        return counts.size() > 1 && chosen != null && counts.containsKey(chosen) ? chosen : null;
    }

    private final java.util.Set<Channel> requestedStarts =
            Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /** Asks when these started; {@code draw} puts the rows in order again when any said. */
    private void loadStarts(List<Channel> missing, Runnable draw) {
        GroupSort.fetchStarts(io, missing, () -> {
            if (!gone() && fresh != null) whenShown(draw);
        });
    }

    /** The group rows drawn for their categories' new counts (only the tile that changed is, unless its place did). */
    private final Runnable drawGroupsAgain = () -> {
        // Behind another screen nothing is drawn: coming back draws the rows from what's kept.
        if (stopped) groupsDue = true;
        else if (!isFinishing() && !isDestroyed()) fillGroups(Ui.shownFollowed(store));
    };
    /** A group's category has been counted again: once for the answers that come together. */
    private final Runnable groupsAgain = CategoryLive.gathered(drawGroupsAgain);
    /** A category's list came in while Home was behind another screen: the group rows are drawn on coming back. */
    private boolean groupsDue;

    private void fillGroups(List<Store.Followed> allFollowed) {
        if (hiddenRow("groups", groupsCol)) return;
        View focused = getCurrentFocus();
        boolean hadFocus = holdFocus(focused, groupsCol);
        int index = 0;
        Map<String, Store.Followed> byKey = new HashMap<>();
        for (Store.Followed f : allFollowed) byKey.put(f.key().toLowerCase(java.util.Locale.ROOT), f);
        List<Store.Group> groups = store.groups();
        List<String> followedCats = store.categories();
        List<String> inGroups = groupCategories(groups, followedCats);
        List<Channel> missingStarts = new ArrayList<>();
        int total = store.groupTotal(), per = store.groupPerStreamer();
        Map<String, Long> known = groups.isEmpty() ? java.util.Collections.emptyMap() : LastLive.known(store);
        for (Store.Group g : groups) {
            List<Channel> members = new ArrayList<>();
            Map<Service, Integer> counts = new EnumMap<>(Service.class);
            for (String k : g.keys) {
                Store.Followed f = byKey.get(k);
                if (f == null) continue;
                Channel c = fresh == null ? null : fresh.get(k);
                members.add(c == null ? f.channel() : c);
                counts.merge(f.service, 1, Integer::sum);
            }
            // The group's categories are one tile each (owner, 2026-12-24: the category, "not all the streamers in that
            // category"; its tile lists them), sorted with its channels. Only the ones a check asks about are counted (inGroups).
            List<Category> cats = Categories.pictured(store, Store.shownCats(g, followedCats));
            for (Category c : cats) counts.merge(c.service, 1, Integer::sum);
            if (members.isEmpty() && cats.isEmpty()) continue;
            String fk = Store.groupFilterKey(g.name);
            Service sel = groupFilter(counts, store.homeFilter(fk));
            // Keep other groups and their horizontal scroll positions when just one row changes.
            LinearLayout sec = (LinearLayout) groupsCol.getChildAt(index);
            if (sec == null) {
                sec = new LinearLayout(this);
                sec.setOrientation(LinearLayout.VERTICAL);
                groupsCol.addView(sec);
            }
            index++;
            LinearLayout section = sec;
            if (!(section.getTag() instanceof GroupRow)) section.setTag(new GroupRow());
            GroupRow shown = (GroupRow) section.getTag();
            boolean several = members.size() > 1;
            if (sel != null) {
                members.removeIf(c -> c.service != sel);
                cats.removeIf(c -> c.service != sel);
            }
            missingStarts.addAll(GroupSort.missingStarts(store, members, g.sort, requestedStarts));
            GroupSort.order(store, members, g.sort, groupVideos, known);
            List<Channel> playable = Store.dropHidden(members);
            List<Channel> together = new ArrayList<>();
            for (Channel c : playable) if (c.live) together.add(c);
            List<GroupCard> choices = GroupCard.choices(playable, groupVideos);
            // The pills act on these lists: kept up to date even when the row stays as it is.
            shown.together.clear();
            shown.together.addAll(together);
            shown.choices.clear();
            shown.choices.addAll(choices);
            // What isn't a tile: the title, the pills (Multi-view and Random come and go) and Watch together.
            List<Object> head = new ArrayList<>();
            Collections.addAll(head, g.name, counts + " " + sel, g.sort, several + " " + GroupCard.multi(together.size()) + " " + (choices.size() > 1),
                    togetherLook(together));
            List<Tile> tiles = new ArrayList<>();
            Map<String, CategoryLive.Counts> counted = new HashMap<>();
            for (Category c : cats) counted.put(c.ref(), CategoryLive.counts(c.ref(), inGroups, groupsAgain)); // the group rows are drawn again with the answer
            List<Channel> rowOf = GroupSort.withCategories(store, members, Category.refs(cats), g.sort, groupVideos, known, counted::get);
            for (GroupCard card : GroupCard.row(rowOf, groupVideos, g.sort, total, per)) {
                Channel c = card.channel;
                String cat = GroupSort.category(c);
                if (cat != null) tiles.add(categoryTileOf(cats.get(Category.at(cats, cat)), counted.get(cat)));
                else if (card.video != null) tiles.add(videoTileOf(card.video, store.getFor(card.video), true));
                else if (c.live) tiles.add(liveTileOf(c));
                else tiles.add(channelTileOf(c, channelStatus(c), null));
            }
            List<Integer> changed = drawn.changed(section, head, looks(tiles));
            if (changed != RowKeys.ALL) {
                swapTiles(shown.strip, changed, tiles);
                continue;
            }
            keepGrown(section, () -> {
                section.removeAllViews();
                LinearLayout strip = shown.strip = Ui.namedRow(this, section, g.name);
                LinearLayout bar = addFilterBar(section, "Hold ▲  Row options");
                if (counts.size() > 1) fillFilterBar(bar, counts, sel, x -> {
                    if (sel == x) return;
                    store.setHomeFilter(fk, x);
                    groupPillFocus = fk + "|" + (x == null ? "" : x.name());
                    fillGroups(Ui.shownFollowed(store));
                });
                else offer((View) bar.getParent());
                GroupBar.add(this, bar, store, g, several, shown.together, shown.choices, () -> onGroupChange(false));
                // This group's own, the service's too: a menu opened from one goes back to it when the row was drawn again under it, not to the first group's.
                for (int i = 0; i < bar.getChildCount(); i++) bar.getChildAt(i).setTag(fk + "|" + bar.getChildAt(i).getTag());
                if (groupPillFocus != null && groupPillFocus.startsWith(fk + "|")) {
                    pillToFocus = bar.findViewWithTag(fk + "|" + SERVICE_PILL);
                }
                addWatchTogetherCard(strip, together, fk);
                for (Tile t : tiles) strip.addView(t.make.get(), Ui.cardParams(this, t.widthDp));
            });
        }
        int extra = groupsCol.getChildCount() - index;
        if (extra > 0) groupsCol.removeViews(index, extra);
        groupPillFocus = null;
        loadStarts(missingStarts, () -> fillGroups(Ui.shownFollowed(store)));
        if (!groupsLoading) loadGroupVideos(groups, byKey);
        if (pillToFocus != null) {
            pillToFocus.requestFocus();
            pillToFocus = null;
        } else if (hadFocus) {
            if (getCurrentFocus() != focused) restoreFocus(groupsCol, null);
            else spots.remove(groupsCol);
        }
    }


    /** A group's row on home: where its tiles go, and what its pills act on (kept up to date while the row stays). */
    private static final class GroupRow {
        LinearLayout strip;
        final List<Channel> together = new ArrayList<>();
        final List<GroupCard> choices = new ArrayList<>();
    }

    /** Each group member's newest past streams, by channel key (refreshed at most every 5 minutes). */
    static final Map<String, List<Video>> groupVideos = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<String, Long> groupRetryAt = new java.util.concurrent.ConcurrentHashMap<>();

    /** How long a channel's loaded past streams are good for; one that didn't answer is asked again after a minute. */
    private static final long PAST_EVERY_MS = PastStreams.KEEP_MS, PAST_RETRY_MS = PastStreams.RETRY_MS;

    static void cacheGroup(Map<String, List<Video>> cache, Map<String, Long> retry, String key,
                           List<Video> videos, long now) {
        if (videos != null) cache.put(key, videos);
        retry.put(key, now + (videos == null ? PAST_RETRY_MS : PAST_EVERY_MS));
    }

    /**
     * One load's answers for the channels {@code keys} (null: that channel didn't answer), put with what's kept of them:
     * returns every channel's streams in the channels' order, a failed channel's as they were before. Channels no
     * longer asked for (unfollowed) are forgotten.
     */
    static List<Video> keepLoaded(Map<String, List<Video>> cache, Map<String, Long> retry, List<String> keys,
                                  List<List<Video>> got, long now) {
        return keepLoaded(cache, retry, keys, keys, got, now);
    }

    /**
     * The same where only some of the channels kept were asked this time ({@code asked}, answers in {@code got}):
     * the others keep what they had, and channels no longer in {@code kept} are forgotten.
     */
    static List<Video> keepLoaded(Map<String, List<Video>> cache, Map<String, Long> retry, java.util.Collection<String> kept,
                                  List<String> asked, List<List<Video>> got, long now) {
        retainChannels(cache, retry, kept);
        for (int i = 0; i < asked.size(); i++) cacheGroup(cache, retry, asked.get(i), got.get(i), now);
        List<Video> all = new ArrayList<>(); // in the order of the channels kept
        for (String k : kept) {
            List<Video> have = cache.get(k);
            if (have != null) all.addAll(have);
        }
        return all;
    }

    /** How many followed channels one Past streams load asks. */
    static final int PAST_CHANNELS = 16;

    /**
     * Up to {@code max} items, one from each list in turn, each list starting at {@code start[i]} and wrapping
     * round; {@code start} is moved on past what was taken, so the next call carries on where this one stopped.
     * Lists shorter than their share give way to the others (a service with two channels never holds up one with forty).
     */
    static <T> List<T> takeTurns(List<List<T>> lists, int[] start, int max) {
        List<T> out = new ArrayList<>();
        int[] taken = new int[lists.size()];
        for (boolean any = true; any && out.size() < max; ) {
            any = false;
            for (int i = 0; i < lists.size() && out.size() < max; i++) {
                List<T> l = lists.get(i);
                if (taken[i] >= l.size()) continue;
                out.add(l.get((Math.floorMod(start[i], l.size()) + taken[i]) % l.size()));
                taken[i]++;
                any = true;
            }
        }
        for (int i = 0; i < lists.size(); i++) if (!lists.get(i).isEmpty()) start[i] = Math.floorMod(start[i] + taken[i], lists.get(i).size());
        return out;
    }

    /** When the first of those channels may be asked again ({@code none} when there are none). */
    static long earliest(Map<String, Long> retry, long none) {
        return earliest(retry, retry.keySet(), none);
    }

    /**
     * The same over the channels just asked only. With more follows than one load asks, the others' times ran out long
     * ago (they wait their turn), and counting them would load the row again at every live check.
     */
    static long earliest(Map<String, Long> retry, java.util.Collection<String> asked, long none) {
        long at = Long.MAX_VALUE;
        for (String k : asked) {
            Long t = retry.get(k);
            if (t != null) at = Math.min(at, t);
        }
        return at == Long.MAX_VALUE ? none : at;
    }
    static void retainChannels(Map<String, List<Video>> cache, Map<String, Long> retry,
                               java.util.Collection<String> kept) {
        cache.keySet().retainAll(kept);
        retry.keySet().retainAll(kept);
    }

    static List<Channel> dueGroupMembers(List<Channel> channels, Map<String, Long> retry, long now) {
        List<Channel> due = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Channel c : channels) {
            String k = LiveState.key(c);
            Long at = retry.get(k);
            if ((at == null || now >= at) && seen.add(k)) due.add(c);
        }
        return due;
    }

    private boolean groupsLoading;

    /** Fetches missing/stale past streams for {@code channels} into {@link #groupVideos}. */
    static boolean fetchGroupVideos(ExecutorService io, List<Channel> channels,
                                    java.util.function.Consumer<List<Video>> onDone) {
        List<Channel> targets = dueGroupMembers(channels, groupRetryAt, System.currentTimeMillis());
        targets.removeIf(c -> !Provider.usable(c.service));
        if (targets.isEmpty()) return false;
        io.execute(() -> {
            Workers.Batch pool = Workers.batch();
            List<Video> all = new ArrayList<>();
            try {
                List<Future<List<Video>>> fs = new ArrayList<>();
                for (Channel c : targets) fs.add(pool.submit(() -> PastStreams.of(c))); // Past streams' answer when it just asked
                boolean finished = Workers.inTurn(fs, 0, (i, videos) -> {
                    String k = LiveState.key(targets.get(i));
                    if (videos == null) {
                        cacheGroup(groupVideos, groupRetryAt, k, null, System.currentTimeMillis());
                        return;
                    }
                    List<Video> mine = new ArrayList<>(videos.subList(0, Math.min(5, videos.size())));
                    Collections.sort(mine, (x, y) -> Long.compare(y.startedAt, x.startedAt));
                    cacheGroup(groupVideos, groupRetryAt, k, mine, System.currentTimeMillis());
                    all.addAll(mine);
                });
                if (!finished) return;
            } finally {
                pool.shutdownNow();
            }
            App.MAIN.post(() -> onDone.accept(all));
        });
        return true;
    }

    private void loadGroupVideos(List<Store.Group> groups, Map<String, Store.Followed> byKey) {
        if (fresh == null) return;
        java.util.Set<String> kept = new java.util.LinkedHashSet<>();
        for (Store.Group g : groups) kept.addAll(g.keys);
        kept.retainAll(byKey.keySet());
        retainChannels(groupVideos, groupRetryAt, kept);
        List<Channel> targets = new ArrayList<>();
        for (String key : kept) {
            Channel c = fresh.get(key);
            targets.add(c != null ? c : byKey.get(key).channel());
        }
        // Wait for who's live: a live member's stream would otherwise look like a finished one.
        if (!fetchGroupVideos(io, targets, all -> {
            if (gone()) return;
            boolean saved = store.updateFrom(all);
            groupsLoading = false;
            whenShown(() -> {
                if (saved) fillContinue();
                fillGroups(Ui.shownFollowed(store));
            });
        })) return;
        groupsLoading = true;
    }

    // ---------------- Guide ----------------

    /** A row is a look ahead: the Guide itself has the rest. */
    private static final int GUIDE_TILES = 15;
    private LinearLayout guideFilterBar;
    private Service guideFilter;
    /** What the tiles show: only those that changed are drawn again. */
    private List<GuideActivity.Item> guideDrawn = new ArrayList<>();
    /** What a live one's tile shows besides. */
    private List<String> guideLive = new ArrayList<>();
    /** When the row next changes by itself: a stream begins or is over, or the day is. */
    private long guideChangesAt;

    /** The planned streams of the channels you follow: those on now, then the next ones. */
    private void fillGuide(List<Store.Followed> follows) {
        boolean hadFocus = holdFocus(getCurrentFocus(), guideRow);
        long now = System.currentTimeMillis();
        List<GuideActivity.Item> next = store.homeRowShown("guide") ? GuideActivity.forHome(follows, store.guideHideLive(), now) : new ArrayList<>();
        guideChangesAt = GuideActivity.changesAt(next, now, Ui.nextDay(now));
        Map<Service, Integer> counts = new EnumMap<>(Service.class);
        for (GuideActivity.Item i : next) counts.merge(i.c.service, 1, Integer::sum);
        Service only = fillFilterBar(guideFilterBar, counts, guideFilter, picks("guide", guideRow, s -> guideFilter = s, () -> fillGuide(Ui.shownFollowed(store))));
        if (only != null) next.removeIf(i -> i.c.service != only);
        if (next.size() > GUIDE_TILES) next = new ArrayList<>(next.subList(0, GUIDE_TILES));
        Ui.setRowVisible(guideRow, !next.isEmpty());
        List<String> live = new ArrayList<>();
        for (GuideActivity.Item i : next) live.add(i.on ? RowKeys.liveLook(i.c, Ui.liveDetails(i.c), Ui.liveStarted(store, i.c)).toString() : ""); // as Live now's tile
        final List<GuideActivity.Item> tiles = next;
        if (tiles.size() != guideDrawn.size()) keepGrown(guideRow, () -> {
            guideRow.removeAllViews();
            for (GuideActivity.Item i : tiles) guideRow.addView(guideTile(i), Ui.cardParams(this, Ui.WIDE_W));
        });
        else for (int n = 0; n < tiles.size(); n++) {
            if (tiles.get(n).looksLike(guideDrawn.get(n)) && live.get(n).equals(guideLive.get(n))) continue;
            FocusHold.swap(guideRow, n, guideTile(tiles.get(n)), Ui.cardParams(this, Ui.WIDE_W));
        }
        guideDrawn = tiles;
        guideLive = live;
        if (hadFocus) restoreFocus(guideRow, guideFilterBar);
    }

    /** "Today 8:30 PM", with a bell while its reminder is set, or saying it's late. */
    private static String guideBadge(GuideActivity.Item i) {
        return (i.reminder ? Icons.BELL_HERE + " " : "") + Ui.dots(i.late ? I18n.t("Late") : "", Ui.plannedAt(i.s.at));
    }

    /** OK does what it does in the Guide. One that's on looks as it does in Live now. */
    private View guideTile(GuideActivity.Item i) {
        if (i.on) return tagged(liveTile(i.c), "g:" + i.id());
        String category = I18n.t(i.s.category);
        LinearLayout card = Ui.wideCard(this, images, i.c.service, i.picture(), guideBadge(i), Ui.LABEL, 0,
                i.s.title.isEmpty() ? i.c.name : i.s.title, i.s.title.isEmpty() ? category : Ui.dots(i.c.name, category));
        card.setOnClickListener(v -> {
            if (GuideActivity.action(i, System.currentTimeMillis()) == GuideActivity.REMIND) {
                GuideActivity.remind(this, i);
                fillGuide(Ui.shownFollowed(store));
            } else ChannelActivity.open(this, i.c);
        });
        card.setOnLongClickListener(v -> {
            followedOptions(i.c);
            return true;
        });
        return tagged(card, "g:" + i.id());
    }

    private void fillRecent() {
        if (hiddenRow("recent", recentRow)) return;
        View focused = getCurrentFocus();
        boolean hadFocus = holdFocus(focused, recentRow);
        List<Channel> list = store.recentChannels();
        list.removeIf(c -> !Provider.shown(c.service));
        int limit = store.recentLimit();
        if (list.size() > limit) list = new ArrayList<>(list.subList(0, limit));
        Map<Service, Integer> recCounts = new EnumMap<>(Service.class);
        for (Channel rc : list) recCounts.merge(rc.service, 1, Integer::sum);
        Service effRecent = fillFilterBar(recentFilterBar, recCounts, recentFilter, picks("recent", recentRow, s -> recentFilter = s, this::fillRecent));
        Ui.setRowVisible(recentRow, !list.isEmpty());
        List<Tile> tiles = new ArrayList<>();
        for (Channel rc : list) {
            if (effRecent != null && rc.service != effRecent) continue;
            Channel c = latest(rc);
            tiles.add(channelTileOf(c, c.live ? Ui.liveStatus(c) : "", () -> recentOptions(latest(c))));
        }
        drawTiles(recentRow, Collections.emptyList(), tiles, null);
        if (hadFocus) restoreFocus(recentRow, recentFilterBar);
    }

    /** Hold OK on a recently watched channel: its menu, with removing it from the row. */
    private void recentOptions(Channel c) {
        Ui.channelSheet(this, store, c, () -> {
            fillFollowing(); // no check: the ones in this row are part of each
            loadPast(false); // asks only when the follows changed
        }, new Sheet.Row("✕  Remove from recently watched", null, () -> {
            store.removeRecentChannel(c);
            fillRecent();
        }, false), new Sheet.Row("🗑  Clear recently watched", null, () -> {
            store.clearRecentChannels();
            fillRecent();
        }, false));
    }

    private static String lineupDetails(Store.Lineup l) {
        return MultiView.lineupLabel(l, l.channels.size()) + " · " + Ui.names(l.channels);
    }

    /** A line-up tile's part: what it says, and everything it opens with. */
    static void drawnFrom(List<Object> to, Store.Lineup l) {
        to.add(lineupDetails(l));
        try {
            to.add(Store.lineupJson(l).toString());
        } catch (org.json.JSONException e) {
            to.add(l); // can't be told apart: drawn again
        }
    }

    private void fillLineups() {
        if (hiddenRow("lineups", lineupsRow)) return;
        View focused = getCurrentFocus();
        boolean hadFocus = holdFocus(focused, lineupsRow);
        List<Store.Lineup> list = store.lineups();
        Ui.setRowVisible(lineupsRow, !list.isEmpty());
        List<Object> from = new ArrayList<>();
        for (Store.Lineup l : list) drawnFrom(from, l);
        boolean same = drawn.same(lineupsRow, from);
        if (!same) lineupsRow.removeAllViews();
        if (!same) for (Store.Lineup l : list) {
            String sub = lineupDetails(l);
            LinearLayout card = Ui.wideCard(this, images, null, null, 0, 0, l.name, sub);
            card.setOnClickListener(v -> MultiView.openLineup(this, l));
            card.setOnLongClickListener(v -> {
                Sheet.showNamed(this, l.name, "", rows -> {
                    rows.add(new Sheet.Row("▶  Open line-up", sub, () -> MultiView.openLineup(this, l), false));
                    rows.add(new Sheet.Row("🗑  Delete line-up", null, () -> {
                        store.deleteLineup(l.name);
                        fillLineups();
                    }, false));
                });
                return true;
            });
            card.setTag("l:" + l.name);
            lineupsRow.addView(card, Ui.cardParams(this, Ui.WIDE_W));
        }
        if (hadFocus) restoreFocus(lineupsRow, null);
    }

    private void loadFollowing() {
        startup.checking();
        final int gen = ++followGen;
        boolean everyCategory = everyCategory(manualRefresh, lastFollowLoad, liveCheckDue());
        lastFollowLoad = System.currentTimeMillis();
        lastFollowKeys = followKeys();
        List<Store.Followed> list = store.allFollowed();
        list.removeIf(f -> !Provider.shown(f.service));
        // Recently watched channels you don't follow are checked too, so their cards can say LIVE.
        List<Store.Followed> extra = new ArrayList<>();
        java.util.Set<String> have = new java.util.HashSet<>();
        for (Store.Followed f : list) have.add(f.key().toLowerCase(java.util.Locale.ROOT));
        if (store.homeRowShown("recent")) {
            List<Channel> recent = store.recentChannels();
            for (int i = 0; i < Math.min(store.recentLimit(), recent.size()); i++) {
                Channel rc = recent.get(i);
                if (Provider.shown(rc.service) && have.add(rc.key().toLowerCase(java.util.Locale.ROOT))) extra.add(Store.Followed.of(rc));
            }
        }
        boolean asked = false; // a channel of a service that isn't set up is on the list, but no check counts it
        for (Store.Followed c : list) asked |= Provider.usable(c.service);
        for (Store.Followed c : extra) asked |= Provider.usable(c.service);
        checkCategories(everyCategory, asked);
        if (list.isEmpty() && extra.isEmpty()) {
            followLoading = false;
            showLiveClock();
            startup.checked();
            pastAll.empty();
            fillFollowing();
            fillPast();
            releaseKeys();
            return;
        }
        followLoading = true;
        showLiveClock();
        fillFollowing();
        List<Store.Followed> all = new ArrayList<>(list);
        all.addAll(extra);
        final boolean shownBefore = fresh != null; // services answering meanwhile fill fresh in, but that's this check
        io.execute(() -> {
            // Always a new check here (home decides for itself when a saved one will do); the others then share it.
            java.util.Set<Service> services = java.util.concurrent.ConcurrentHashMap.newKeySet();
            LiveState.Result r = LiveState.check(all, null, 0, 0, (service, got, ms) -> {
                services.add(service);
                Diagnostics.serviceChecked(service, ms);
                if (got != null) main.post(() -> serviceAnswered(gen, got)); // each service shows as soon as it answers
            });
            if (r.interrupted) return; // home was closed: nothing to show it on
            Diagnostics.tellUnanswered(services);
            main.post(() -> {
                if (gen != followGen || gone()) return;
                followLoading = false;
                startup.checked();
                unreached = !r.answered;
                if (r.answered) { // not when every service failed: the note keeps saying when home last really knew
                    liveRefreshedAt = System.currentTimeMillis();
                    if (r.at > 0) seenSavedAt = r.at;
                }
                showLiveClock();
                store.refreshFollowedBatch(r.channels);
                // A service that failed keeps what it showed before, instead of all its channels going offline;
                // on opening (nothing shown yet), what the saved check said.
                Map<String, Channel> out = r.over(shownBefore ? fresh : null);
                fresh = out;
                whenShown(() -> steadyOrTop(() -> {
                    fillFollowing();
                    loadPast(false); // coming back loads it too
                }));
                releaseKeys();
            });
        });
    }

    /** One service's part of a check of who's live: its channels go in now, the rest stay as they were. */
    private void serviceAnswered(int gen, List<Channel> got) {
        if (gen != followGen || gone() || holdKeys || got.isEmpty()) return; // behind the loading screen: all at once
        Map<String, Channel> m = fresh == null ? new HashMap<>() : new HashMap<>(fresh);
        boolean changed = fresh == null;
        for (Channel c : got) {
            String k = c.key().toLowerCase(java.util.Locale.ROOT);
            Channel was = m.put(k, c);
            if ((was != null && was.live) != c.live) changed = true;
        }
        fresh = m;
        // Redrawing every row is the slow part: only when someone went live or offline. Viewer counts and
        // titles come with the last service.
        if (changed && store.homeRowShown("live")) {
            main.removeCallbacks(partialLive);
            main.postDelayed(partialLive, 120);
        }
    }

    // ---------------- Past streams from followed channels ----------------

    private void fillPast() {
        fillPast(pastAll);
    }

    private void fillPast(PastState st) {
        LinearLayout row = st.row;
        if (hiddenRow("past", row)) return;
        View focused = getCurrentFocus();
        boolean hadFocus = holdFocus(focused, row);
        List<Video> shown = new ArrayList<>();
        for (Video v : st.videos) if (Provider.shown(v.service) && !Store.hidden(Ui.channelOf(v))) shown.add(v);
        Map<Service, Integer> counts = new EnumMap<>(Service.class);
        for (Service s : Service.values()) {
            int c = pastToShow(shown, s).size();
            if (c > 0) counts.put(s, c);
        }
        Service effPast = fillFilterBar(pastFilterBar, counts, pastFilter, picks("past", row, s -> pastFilter = s, () -> fillPast(st)));
        Ui.setRowVisible(row, !shown.isEmpty());
        List<Tile> tiles = new ArrayList<>();
        for (Video v : pastToShow(shown, effPast)) tiles.add(videoTileOf(v, store.getFor(v), true));
        drawTiles(row, Collections.emptyList(), tiles, null);
        if (hadFocus) restoreFocus(row, pastFilterBar);
    }

    /** Saved tiles need a fresh copy on each press because opening one stamps its last live check. */
    private void attachVideoCard(LinearLayout card, Video v, boolean saved) {
        card.setOnClickListener(x -> Ui.openVideo(this, saved ? v.copy() : latest(v), store));
        card.setOnLongClickListener(x -> {
            Ui.videoOptions(this, saved ? v.copy() : latest(v), store, () -> {
                fillContinue();
                fillWatchLater();
                refreshAfterHide();
            });
            return true;
        });
        card.setTag("v:" + v.key());
    }

    private void loadPast(boolean force) {
        List<Store.Followed> all = store.allFollowed();
        all.removeIf(f -> !Provider.usable(f.service));
        // A hidden row isn't loaded at all.
        loadPast(pastAll, store.homeRowShown("past") ? all : new ArrayList<>(), force);
    }

    private void loadPast(PastState st, List<Store.Followed> list, boolean force) {
        StringBuilder keys = new StringBuilder();
        for (Store.Followed f : list) keys.append(f.key().toLowerCase(java.util.Locale.ROOT)).append(',');
        keys.append(store.pastSettingsKey());
        String keyStr = keys.toString();
        if (list.isEmpty()) {
            st.empty();
            fillPast(st);
            return;
        }
        fillPast(st); // what's kept, at once: a load that's due draws it again only where its answers changed something
        if (!force && keyStr.equals(st.lastKeys) && System.currentTimeMillis() < st.nextLoad) return;
        st.lastKeys = keyStr;
        st.nextLoad = System.currentTimeMillis() + PAST_EVERY_MS; // until the answers say otherwise
        final int gen = ++st.gen;
        final List<Channel> targets = new ArrayList<>();
        final List<String> tkeys = new ArrayList<>();
        // Round-robin across services so followed channels on smaller-count services (e.g. Kick/YouTube) are always included.
        Map<Service, List<Store.Followed>> bySvc = LiveState.byService(list, null, s -> true);
        List<Service> svcs = new ArrayList<>(bySvc.keySet());
        List<List<Store.Followed>> lists = new ArrayList<>();
        int[] start = new int[svcs.size()];
        for (int i = 0; i < svcs.size(); i++) {
            lists.add(bySvc.get(svcs.get(i)));
            Integer t = st.turn.get(svcs.get(i));
            start[i] = t == null ? 0 : t;
        }
        for (Store.Followed f : takeTurns(lists, start, PAST_CHANNELS)) {
            Channel c = fresh == null ? null : fresh.get(f.key().toLowerCase(java.util.Locale.ROOT));
            if (c == null) c = f.channel();
            targets.add(c);
            tkeys.add(f.key().toLowerCase(java.util.Locale.ROOT));
        }
        final java.util.Set<String> followedKeys = new java.util.LinkedHashSet<>();
        for (Store.Followed f : list) followedKeys.add(f.key().toLowerCase(java.util.Locale.ROOT));
        // Each service's channels already come back with their recent streams in one request: keep up to a row's worth.
        final int perChannel = store.pastCount();
        io.execute(() -> {
            Workers.Batch pool = Workers.batch();
            final List<List<Video>> got = new ArrayList<>(); // each channel's, null for one that didn't answer
            for (int i = 0; i < targets.size(); i++) got.add(null);
            try {
                List<Future<List<Video>>> fs = new ArrayList<>();
                for (Channel c : targets) fs.add(pool.submit(() -> PastStreams.of(c))); // the group rows' answer when they just asked
                boolean finished = Workers.inTurn(fs, 0, (i, videos) -> {
                    if (videos == null) return; // its streams from the last load stay in the row; asked again in a minute
                    got.set(i, videos.size() > perChannel ? new ArrayList<>(videos.subList(0, perChannel)) : videos);
                });
                if (!finished) return; // home was closed: stop waiting for the rest
            } finally {
                pool.shutdownNow();
            }
            main.post(() -> {
                if (gen != st.gen || gone()) return;
                // Only a load whose answers are used moves the turn on: one overtaken by a newer load (whose
                // answers are dropped) leaves its channels to that one, rather than skipping them till next time.
                for (int i = 0; i < svcs.size(); i++) st.turn.put(svcs.get(i), start[i]);
                long now = System.currentTimeMillis();
                List<Video> found = keepLoaded(st.byChannel, st.retryAt, followedKeys, tkeys, got, now);
                st.nextLoad = earliest(st.retryAt, tkeys, now + PAST_EVERY_MS);
                Collections.sort(found, (a, b) -> Long.compare(b.startedAt, a.startedAt));
                // All of them: "All" is trimmed when shown, a service pill shows that service's own.
                final List<Video> out = withinAge(found);
                // Saved entries of streams that have ended since lose their LIVE mark (and learn their full length).
                st.videos = out;
                boolean saved = store.updateFrom(out);
                whenShown(() -> steady(() -> {
                    if (saved) fillContinue();
                    fillPast(st);
                }));
            });
        });
    }

    /** Settings → Home screen → Past streams → How far back. */
    private List<Video> withinAge(List<Video> list) {
        int days = store.pastDays();
        if (days <= 0) return list;
        long since = System.currentTimeMillis() - days * 86_400_000L;
        List<Video> out = new ArrayList<>();
        for (Video v : list) if (v.startedAt <= 0 || v.startedAt >= since) out.add(v);
        return out;
    }

    /**
     * What the row shows, newest first: "How many" streams in all, at most "Most from one service" from each.
     * A service's pill shows its part of that, so the All pill always equals the exact sum of the service pills.
     */
    private List<Video> pastToShow(List<Video> newestFirst, Service only) {
        int limit = store.pastCount();
        int perSvc = store.pastPerService();
        int cap = perSvc > 0 ? Math.min(limit, perSvc) : limit;
        Map<Service, Integer> n = new EnumMap<>(Service.class);
        List<Video> out = new ArrayList<>();
        int total = 0;
        for (Video v : newestFirst) {
            if (total >= limit) break;
            int had = n.containsKey(v.service) ? n.get(v.service) : 0;
            if (had >= cap) continue;
            n.put(v.service, had + 1);
            total++;
            if (only == null || v.service == only) out.add(v);
        }
        return out;
    }

    private final Press.OnTile tileKeys = new Press.OnTile();

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        ImageLoader.navigation(e);
        if (!holdKeys && e.getAction() == android.view.KeyEvent.ACTION_DOWN && e.getKeyCode() != android.view.KeyEvent.KEYCODE_BACK) touched = true;
        if (holdKeys) {
            int k = e.getKeyCode();
            if (k == android.view.KeyEvent.KEYCODE_DPAD_UP || k == android.view.KeyEvent.KEYCODE_DPAD_DOWN
                    || k == android.view.KeyEvent.KEYCODE_DPAD_LEFT || k == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                    || k == android.view.KeyEvent.KEYCODE_DPAD_CENTER || k == android.view.KeyEvent.KEYCODE_ENTER
                    || k == android.view.KeyEvent.KEYCODE_MENU) {
                upHold.reset();
                return true; // wait for who's live (a moment)
            }
        }
        if (Sheet.key(this, e)) {
            upHold.reset();
            return true;
        }
        if (tileKeys.key(this, e)) {
            upHold.reset();
            return true;
        }
        if (barKey(e)) return true;
        if (side != null && sideKey(e)) return true;
        return super.dispatchKeyEvent(e);
    }

    /** Back or Right just closed the menu: eat repeats and release so Home doesn't exit or step sideways. */
    private boolean eatBackUp, eatRightUp;

    /**
     * ← at the left edge opens the menu; → or Back goes back to where you were. Back on the page leaves Sidestream.
     */
    private boolean sideKey(android.view.KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == android.view.KeyEvent.ACTION_DOWN;
        View f = getCurrentFocus();
        boolean inSide = f != null && side.contains(f);
        if (k == android.view.KeyEvent.KEYCODE_BACK && eatBackUp) { // the rest of the press that closed the menu
            if (!down) eatBackUp = false;
            return true;
        }
        if (k == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && eatRightUp) {
            if (!down) eatRightUp = false;
            return true;
        }
        if (k == android.view.KeyEvent.KEYCODE_BACK && inSide) {
            View back = cameFrom();
            if (back == null) return false;
            if (down && e.getRepeatCount() == 0) {
                back.requestFocus();
                eatBackUp = true;
            }
            return true;
        }
        if ((k == android.view.KeyEvent.KEYCODE_DPAD_LEFT || k == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) && !inSide && f != null) {
            // Inside a horizontal row, step cleanly between adjacent cards and never jump to another row or overshoot into SideBar.
            if (f.getParent() instanceof LinearLayout && f.getParent().getParent() instanceof android.widget.HorizontalScrollView) {
                LinearLayout row = (LinearLayout) f.getParent();
                android.widget.HorizontalScrollView hs = (android.widget.HorizontalScrollView) row.getParent();
                int idx = row.indexOfChild(f);
                if (k == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (down) {
                        for (int i = idx + 1; i < row.getChildCount(); i++) {
                            View nxt = row.getChildAt(i);
                            if (nxt.isFocusable() && nxt.getVisibility() == View.VISIBLE) {
                                lastRowStepAt = android.os.SystemClock.uptimeMillis();
                                nxt.requestFocus();
                                break;
                            }
                        }
                    }
                    return true;
                }
                if (idx > 0) {
                    if (down) {
                        for (int i = idx - 1; i >= 0; i--) {
                            View prev = row.getChildAt(i);
                            if (prev.isFocusable() && prev.getVisibility() == View.VISIBLE) {
                                lastRowStepAt = android.os.SystemClock.uptimeMillis();
                                prev.requestFocus();
                                if (i == 0) hs.smoothScrollTo(0, 0);
                                break;
                            }
                        }
                    }
                    return true;
                }
                // At card 0: snap scroll to 0; only open SideBar on a deliberate fresh ◀ press (not while rapidly scrolling left).
                if (down) {
                    hs.smoothScrollTo(0, 0);
                    if (e.getRepeatCount() == 0 && android.os.SystemClock.uptimeMillis() - lastRowStepAt > 350) {
                        lastContent = f;
                        side.focus();
                    }
                }
                return true;
            }
            if (k == android.view.KeyEvent.KEYCODE_DPAD_LEFT) {
                View next = android.view.FocusFinder.getInstance().findNextFocus((ViewGroup) f.getRootView(), f, View.FOCUS_LEFT);
                if (next == null || side.contains(next)) {
                    if (down && e.getRepeatCount() == 0) {
                        lastContent = f;
                        side.focus();
                    }
                    return true;
                }
            }
            return false;
        }
        if (inSide && k == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (down) backToContent();
            if (down) eatRightUp = true;
            return true;
        }
        if (inSide && (k == android.view.KeyEvent.KEYCODE_DPAD_UP || k == android.view.KeyEvent.KEYCODE_DPAD_DOWN)) {
            if (down) side.move(k == android.view.KeyEvent.KEYCODE_DPAD_DOWN);
            return true;
        }
        if (inSide && k == android.view.KeyEvent.KEYCODE_DPAD_LEFT) return true;
        return false; // Back on the page leaves Sidestream
    }
}

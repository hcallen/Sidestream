package app.rewind;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Search and browse in one screen: type to find channels (and live streams about what you typed),
 * or leave the box empty to browse live streams by category. Filters: service, following only and
 * stream language.
 */
public class SearchActivity extends Activity implements Screens.Told {
    static final String EXTRA_QUERY = "query";
    static final String EXTRA_CATEGORY = "category";

    /** Opens the screen searching for q right away. */
    static void open(Context c, String q) {
        Intent i = new Intent(c, SearchActivity.class).putExtra(EXTRA_QUERY, q);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    /** Opens the screen browsing a category ({@link Category#ref}: on its service), or what's popular live when null. */
    static void browse(Context c, String category) {
        Intent i = new Intent(c, SearchActivity.class);
        if (category != null && !category.isEmpty()) i.putExtra(EXTRA_CATEGORY, category);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    /** The open search box: as wide as its hint needs in the longest language. The pills beside it scroll. */
    static final int FIELD_DP = 360;
    private static final int CHANNEL_COLUMNS = 5;
    private static final int LIVE_COLUMNS = 3;
    private final ExecutorService io = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private Store store;
    private ImageLoader images;

    private LinearLayout top, pillRow;
    private EditText field;
    private TextView searchChip, clearBtn;
    private SideBar side;
    private TextView followBtn, langBtn;
    private TextView serviceBtn, categoryBtn, followCatBtn, recentBtn, randomBtn;
    private TextView channelTitle, liveTitle, catTitle;
    /** The categories (games) named like what's typed, a button each: OK browses that one's live streams. */
    private LinearLayout catRow;
    private CategoryRow catTiles;
    /** The category whose tile was chosen last, with its picture: the row lists the ones followed by the time it's followed. */
    private Category picked;
    /** The searches categories were chosen from: Back returns to the last ({@link #backToSearch}). */
    private final Browse.Trail trail = new Browse.Trail();
    /** A category's tile to put the highlight back on, once the search it was chosen from is drawn again. */
    private String wantTile;
    private volatile int catFindGen; // also read by the search itself
    /** Live streams being fetched: the screen's pill says so (with a channel search, whichever began last). */
    private void liveLoading(boolean on) {
        ProgressPill pill = ProgressPill.of(this);
        if (on) pill.begin("live", I18n.t("Loading live streams…"));
        else pill.end("live");
    }
    private GridLayout channelGrid, liveGrid;

    private Service filter; // null = all services
    private boolean followingOnly;
    /** Who was followed when the lists were last looked at for it ({@link #savedChanged}). */
    private Set<String> followed = java.util.Collections.emptySet();
    /** The categories offered and the one picked: the same as the stream picker's ({@link Browse.Cats}). */
    private final Browse.Cats cats = new Browse.Cats();
    private volatile int searchGen, liveGen;
    private Future<?> channelJob, liveJob, catJob;
    private final Runnable runSearch = this::refreshAll;

    /** Followed channels with live status, reused for a minute so moving between categories stays quick. */
    private LiveState.Result followedLive;
    private long followedAt;
    private String followedFor = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Provider.init(this);
        Ui.fullScreenBg(this);
        store = new Store(this);
        images = new ImageLoader();
        filter = store.categoryService();
        followingOnly = store.categoryFollowingOnly();
        followed = store.followedKeys();
        String cat = getIntent().getStringExtra(EXTRA_CATEGORY);
        // null = no category: what's popular live right now.
        if (cat != null && !cat.trim().isEmpty()) toService(Category.service(cat));
        cats.forService(Browse.categoryService(filter));
        cats.mine = store.categories();
        if (cat != null && !cat.trim().isEmpty()) cats.choose(Category.name(cat));

        ScrollView scroll = new TileScroll(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 20));
        col.setClipChildren(false);
        scroll.addView(col);

        // One row for the search box and all browse controls.
        top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        field = new EditText(this);
        field.setHint(I18n.t("Search channels, categories, or topics"));
        field.setHintTextColor(Ui.MUTED);
        field.setTextColor(Ui.TEXT);
        field.setTextSize(Sp.TEXT);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setShowSoftInputOnFocus(false);
        field.setOnClickListener(v -> showKeyboard());
        field.setBackground(Ui.fieldBg(this, Ui.CARD, 2)); // outlined while it has focus, like every text box
        field.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        field.setCompoundDrawablesRelative(Icons.drawable(this, Icons.SEARCH, 18), null, null, null);
        field.setCompoundDrawablePadding(Ui.dp(this, 6));
        Ui.onKeyboardAction(field, () -> keyboardOpen = false, (v, id, e) -> {
            if (id == EditorInfo.IME_ACTION_SEARCH || id == EditorInfo.IME_ACTION_DONE
                    || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER && e.getAction() == KeyEvent.ACTION_DOWN)) {
                main.removeCallbacks(runSearch);
                String q = query();
                if (!q.isEmpty()) store.addSearch(q);
                refreshAll();
                hideKeyboard();
                View first = firstResult();
                if (first != null) first.requestFocus();
                return true;
            }
            return false;
        });
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                main.removeCallbacks(runSearch);
                main.postDelayed(runSearch, Ui.TYPING_MS);
                syncSearchChip();
                if (clearBtn != null) clearShown();
            }
        });
        // Collapsed search pill at rest (lit while a query is active); focusing it expands the text box.
        searchChip = GroupBar.iconPill(this, Icons.SEARCH);
        searchChip.setContentDescription(I18n.t("Search & browse"));
        searchChip.setOnFocusChangeListener((v, focused) -> {
            if (focused) focusSearch();
        });
        searchChip.setOnClickListener(v -> focusSearch());
        top.addView(searchChip);
        field.setVisibility(View.GONE);
        top.addView(field, new LinearLayout.LayoutParams(Ui.dp(this, FIELD_DP), ViewGroup.LayoutParams.WRAP_CONTENT));
        field.setOnFocusChangeListener((v, focused) -> {
            if (!focused) setSearchExpanded(false);
        });
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setFocusable(false);
        strip.setClipToPadding(false);
        pillRow = new LinearLayout(this);
        pillRow.setGravity(Gravity.CENTER_VERTICAL);
        strip.addView(pillRow);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        slp.leftMargin = Ui.dp(this, 8);
        top.addView(strip, slp);
        serviceBtn = button(Icons.TV);
        serviceBtn.setOnClickListener(v -> serviceSheet());
        categoryBtn = button(Icons.GRID);
        categoryBtn.setOnClickListener(v -> categorySheet());
        // Beside the category it follows: shown while one is picked.
        followCatBtn = button(Icons.STAR);
        followCatBtn.setOnClickListener(v -> {
            String c = cats.ref(cats.selected);
            if (c == null) return;
            if (!store.unfollowCategory(c)) {
                store.followCategories(java.util.Collections.singletonList(c));
                // Its picture, when a search just showed it: not looked up again.
                String art = picked != null && Category.key(picked.ref()).equals(Category.key(c)) ? picked.image : catTiles.image(c);
                store.keepCategoryArt(java.util.Collections.singletonList(Category.of(c, art)));
            }
            cats.mine = store.categories();
            categoryLabel();
            findCategories(); // the row of the ones followed
        });
        followBtn = button(Icons.PEOPLE);
        followBtn.setOnClickListener(v -> {
            followingOnly = !followingOnly;
            store.setCategoryFollowingOnly(followingOnly);
            labels();
            refreshAll();
        });
        langBtn = button(Icons.LANGUAGE);
        langBtn.setOnClickListener(v -> Sheet.dropdown(this, v, rows -> Browse.languageRows(rows, () -> {
            labels();
            loadLive();
        })));
        clearBtn = button(Icons.CLEAR);
        CompactChip.action(clearBtn, I18n.t("Clear"), false);
        clearBtn.setOnClickListener(v -> clearAll());
        recentBtn = button(Icons.HISTORY);
        CompactChip.action(recentBtn, I18n.t("Recent searches") + " ▾", false);
        recentBtn.setOnClickListener(v -> recentSheet());
        TextView refresh = button(Icons.REFRESH);
        CompactChip.action(refresh, I18n.t("Refresh"), false);
        refresh.setOnClickListener(v -> {
            synchronized (this) {
                followedLive = null;
            }
            liveSeen.clear();
            refreshAll();
        });
        randomBtn = button(Icons.DICE);
        CompactChip.action(randomBtn, I18n.t("Random"), false);
        randomBtn.setOnClickListener(v -> {
            int count = liveGrid.getChildCount();
            if (count > 1) liveGrid.getChildAt(GroupBar.randomIndex(count)).performClick();
        });
        col.addView(top);
        labels();

        catTitle = label(col, I18n.t("Categories"));
        // The strip Home's rows are: the highlighted tile grows and is drawn whole, not cut off at the strip's edges.
        catRow = Ui.tileStrip(this, 8);
        catRow.setTag(catTitle); // hidden with the row while it has no tiles
        catTiles = new CategoryRow(this, catRow, images, this::browseCategory, null);
        col.addView((View) catRow.getParent());
        Ui.setRowVisible(catRow, false);

        channelTitle = label(col, "");
        channelGrid = new GridLayout(this);
        channelGrid.setColumnCount(CHANNEL_COLUMNS);
        channelGrid.setClipChildren(false);
        col.addView(channelGrid);

        liveTitle = label(col, "");
        liveTitle.setTextSize(Sp.HEAD);
        liveTitle.setTextColor(Ui.TEXT);
        liveGrid = new GridLayout(this);
        liveGrid.setColumnCount(LIVE_COLUMNS);
        liveGrid.setClipChildren(false);
        col.addView(liveGrid);

        side = SideBar.secondary(this, refresh::performClick);
        side.onOpen = this::hideKeyboard;
        setContentView(side.wrap(scroll));
        loadTopCategories();
        String q = getIntent().getStringExtra(EXTRA_QUERY);
        if (q != null && !q.isEmpty()) {
            field.setText(q);
            field.setSelection(q.length());
            main.removeCallbacks(runSearch);
            store.addSearch(q);
            refreshAll();
            focusSearch();
        } else {
            refreshAll();
            if (cat == null || !focusCategory()) focusSearch();
        }
    }

    private void syncSearchChip() {
        if (searchChip != null) CompactChip.active(searchChip, !query().isEmpty());
    }

    private void setSearchExpanded(boolean expanded) {
        if (expanded) {
            if (field.getVisibility() != View.VISIBLE) field.setVisibility(View.VISIBLE);
        } else {
            syncSearchChip();
            if (field.getVisibility() != View.GONE) field.setVisibility(View.GONE);
            if (searchChip.getVisibility() != View.VISIBLE) searchChip.setVisibility(View.VISIBLE);
        }
    }

    private void focusSearch() {
        setSearchExpanded(true);
        field.requestFocus();
        if (searchChip.getVisibility() != View.GONE) searchChip.setVisibility(View.GONE);
    }

    private TextView button(String icon) {
        TextView b = GroupBar.iconPill(this, icon);
        b.setMaxWidth(Ui.dp(this, 255));
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(this, 8);
        pillRow.addView(b, lp);
        return b;
    }

    private String query() {
        return field.getText().toString().trim();
    }

    private TextView label(LinearLayout col, String text) {
        TextView t = Ui.text(this, text, Sp.TEXT, Ui.MUTED, true);
        t.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), 0, Ui.dp(this, 2));
        col.addView(t);
        return t;
    }

    private void showButton(TextView b, boolean show) {
        int visibility = show ? View.VISIBLE : View.GONE;
        if (b.getVisibility() == visibility) return;
        if (!show && b.hasFocus()) focusSearch();
        b.setVisibility(visibility);
    }

    private void labels() {
        List<Provider> ready = Provider.readyOnes();
        showButton(serviceBtn, ready.size() > 1);
        CompactChip.action(serviceBtn, (filter == null ? I18n.t("All services") : filter.label) + " ▾", filter != null);
        ServiceIcons.applyFilterIcon(serviceBtn, filter, 16);
        CompactChip.action(followBtn, Browse.followLabel(followingOnly), followingOnly);
        CompactChip.action(langBtn, Browse.languageLabel(), !Provider.language().isEmpty());
        boolean langs = Browse.languages(filter, ready); // only where a language means something
        if (langBtn.hasFocus() && !langs) followBtn.requestFocus();
        showButton(langBtn, langs);
        clearShown();
    }

    /** Clear shows only while there's something to clear: a search term, a service, a category, Following only or a language (where its pill shows). */
    private void clearShown() {
        boolean language = langBtn.getVisibility() == View.VISIBLE && !Provider.language().isEmpty();
        boolean any = clearable(query(), filter, cats.selected, followingOnly, language);
        showButton(clearBtn, any);
    }

    static boolean clearable(String query, Service filter, String category, boolean followingOnly, boolean language) {
        return !query.isEmpty() || filter != null || category != null || followingOnly || language;
    }

    /** Back to a fresh Search: no search term, all services, no category, not only followed channels, any language. */
    private void clearAll() {
        if (field.length() > 0) field.setText("");
        main.removeCallbacks(runSearch);
        if (followingOnly) {
            followingOnly = false;
            store.setCategoryFollowingOnly(false);
        }
        Browse.anyLanguage(); // setFilter draws its pill and loads the list
        cats.selected = null;
        cats.pending = null;
        setFilter(null);
        syncSearchChip();
        focusSearch();
    }

    private void serviceSheet() {
        List<Service> services = new ArrayList<>();
        for (Provider p : Provider.readyOnes()) services.add(p.service());
        Ui.serviceSheet(this, serviceBtn, services, filter, this::setFilter);
    }

    /** A category of this service is to be browsed: the service filter goes to it, unless it's the only one there is. True when it changed. */
    private boolean toService(Service svc) {
        if (Browse.categoryService(filter) == svc) return false;
        filter = svc;
        store.setCategoryService(svc);
        return true;
    }

    private void setFilter(Service svc) {
        if (filter != svc) {
            filter = svc;
            store.setCategoryService(svc);
        }
        labels();
        cats.forService(Browse.categoryService(filter));
        loadTopCategories();
        main.removeCallbacks(runSearch);
        refreshAll();
        clearShown();
    }

    private List<Provider> providers() {
        return Browse.providers(filter);
    }

    // ---------------- recent searches & categories ----------------

    private void fillRecent() {
        showButton(recentBtn, !store.recentSearches().isEmpty());
    }

    private void recentSheet() {
        Sheet.Row clearAll = new Sheet.Row("🗑  Clear all recent searches", null, () -> {
            store.clearSearches();
            fillRecent();
        }, false);
        Sheet.show(this, "Recent searches", rows -> {
            List<String> recent = store.recentSearches();
            for (String term : recent) {
                rows.add(new Sheet.Row(term, null, () -> runTerm(term), false).named().hold(() ->
                        Sheet.showNamed(this, term, "", actions -> {
                            actions.add(new Sheet.Row(I18n.f("🔎  Search \"%s\"", term), null, () -> runTerm(term), false));
                            actions.add(new Sheet.Row("✕  Remove from recent searches", null, () -> {
                                store.removeSearch(term);
                                fillRecent();
                            }, false));
                            actions.add(clearAll);
                        })));
            }
            if (!recent.isEmpty()) rows.add(clearAll);
        });
    }

    private void runTerm(String term) {
        field.setText(term);
        field.setSelection(term.length());
        store.addSearch(term);
        main.removeCallbacks(runSearch);
        refreshAll();
        hideKeyboard();
    }

    private void categoryLabel() {
        boolean shown = Browse.categoryVisible(query(), cats);
        showButton(categoryBtn, shown);
        if (shown) CompactChip.action(categoryBtn, Browse.categoryLabel(cats.selected), cats.selected != null);
        // One service's category, chosen from its tile, is what's followed (the heading over its streams names it).
        String ref = cats.ref(cats.selected);
        boolean followable = query().isEmpty() && ref != null;
        if (followable) {
            boolean followed = Store.nameAt(cats.mine, ref) >= 0;
            CompactChip.action(followCatBtn, Browse.followCategoryLabel(followed), followed);
        }
        showButton(followCatBtn, followable);
    }

    /**
     * The row of category tiles above the channels, each one service's, with its badge. Following only: the categories
     * you follow (a name typed: yours named like it), so that pill turns them on and off. Otherwise the ones named
     * like what's typed, a service's after the other's ({@link Browse#categoriesNamed}), and none with nothing typed.
     */
    private void findCategories() {
        final String q = query();
        final int gen = ++catFindGen;
        if (catJob != null) catJob.cancel(true); // an earlier text's: it would hold up this one, and the channels, on the same threads
        if (followingOnly) {
            List<Category> own = Categories.pictured(store, cats.mineNamed(q));
            showCategories(own, "Categories you follow");
            CategoryRow.pictures(store, own, io, main, () -> {
                if (gen == catFindGen && !isFinishing() && !isDestroyed()) findCategories();
            });
            return;
        }
        if (q.isEmpty()) {
            showCategories(java.util.Collections.emptyList(), "Categories");
            return;
        }
        List<Provider> providers = providers();
        if (io.isShutdown()) return;
        catJob = io.submit(() -> {
            if (gen != catFindGen) return;
            List<Category> found = Browse.categoriesByViewers(q, providers);
            main.post(() -> {
                if (gen == catFindGen && !isFinishing() && !isDestroyed()) showCategories(found, "Categories");
            });
        });
    }

    /** Draws the row for these categories; the same ones again draw nothing, and the highlight stays on the one it was on. */
    private void showCategories(List<Category> found, String title) {
        Ui.setText(catTitle, I18n.t(title));
        if (catTiles.show(found, this::focusSearch)) Ui.setRowVisible(catRow, !found.isEmpty());
        String want = wantTile;
        wantTile = null;
        if (want == null) return;
        // Back from a category: the highlight on its tile again, unless it has been moved into the results meanwhile.
        View tile = catRow.findViewWithTag(want), at = getCurrentFocus();
        if (tile != null && (at == null || at == field || at == searchChip || at.getParent() == pillRow)) tile.requestFocus();
    }

    /** A category's tile was chosen: its live streams on its service, with nothing typed any more. */
    private void browseCategory(String ref) {
        String q = query();
        if (!q.isEmpty()) store.addSearch(q);
        picked = Category.of(ref, catTiles.image(ref));
        final Service was = filter;
        final String had = cats.selected;
        boolean moved = toService(Category.service(ref));
        if (moved) {
            labels();
            cats.forService(Browse.categoryService(filter));
            loadTopCategories();
        }
        if (!cats.choose(Category.name(ref)) && !moved && q.isEmpty()) { // the one already picked, with nothing typed: its streams are below
            View first = liveGrid.getChildCount() > 0 ? liveGrid.getChildAt(0) : null;
            if (first != null) first.requestFocus();
            return;
        }
        trail.chose(q, was, had, ref);
        if (!q.isEmpty()) field.setText("");
        main.removeCallbacks(runSearch);
        syncSearchChip();
        refreshAll();
        clearShown();
        focusCategory();
    }

    /**
     * Back, after a category was chosen from a search's results (owner, 2026-12-24): that search again, as it was
     * (what was typed, the service, the category picked then), with the highlight on the category's tile. False when
     * there's none to go back to: Back leaves Search.
     */
    private boolean backToSearch() {
        Browse.Chosen from = trail.back(query(), Browse.categoryService(filter), cats.selected);
        if (from == null) return false;
        if (filter != from.filter) {
            filter = from.filter;
            store.setCategoryService(filter);
        }
        labels();
        cats.forService(Browse.categoryService(filter));
        if (from.category != null) cats.choose(from.category);
        loadTopCategories();
        wantTile = from.ref;
        if (!from.query.isEmpty()) {
            field.setText(from.query);
            field.setSelection(from.query.length());
        }
        main.removeCallbacks(runSearch); // not after a typing pause: now
        syncSearchChip();
        refreshAll();
        clearShown();
        return true;
    }

    /** The highlight goes to what a chosen category brought: its Follow pill, or the menu it's ticked in. False when neither shows. */
    private boolean focusCategory() {
        View pill = followCatBtn.getVisibility() == View.VISIBLE ? followCatBtn : categoryBtn.getVisibility() == View.VISIBLE ? categoryBtn : null;
        return pill != null && pill.requestFocus();
    }

    private void categorySheet() {
        Sheet.dropdown(this, categoryBtn, rows -> cats.rows(rows, () -> {
            categoryLabel();
            clearShown();
            loadLive();
        }));
    }

    private int catGen;

    private void loadTopCategories() {
        final int gen = ++catGen;
        if (!cats.menu()) return; // nothing to list them in: not asked for
        List<Provider> providers = providers();
        if (io.isShutdown()) return;
        io.execute(() -> {
            Set<String> extra = Browse.topCategories(providers);
            main.post(() -> {
                if (gen != catGen || isFinishing() || isDestroyed()) return;
                int change = cats.loaded(extra);
                if (change == Browse.Cats.DROPPED) loadLive(); // the category picked isn't one of this service's
                if (change != Browse.Cats.SAME) {
                    categoryLabel();
                    clearShown();
                }
            });
        });
    }

    // ---------------- results ----------------

    private void refreshAll() {
        fillRecent();
        categoryLabel();
        findCategories();
        searchChannels();
        loadLive();
    }

    private void searchChannels() {
        final String q = query();
        final Service only = filter;
        final boolean mine = followingOnly;
        final int gen = ++searchGen;
        if (channelJob != null) channelJob.cancel(true);
        ProgressPill.of(this).end("channels"); // an earlier search's
        empty(channelGrid);
        if (q.isEmpty()) {
            channelTitle.setVisibility(View.GONE);
            nothingMore(channelGrid);
            return;
        }
        channelTitle.setVisibility(View.VISIBLE);
        if (mine) {
            // Following only: match the names of channels you follow, no waiting on the network.
            List<Channel> res = new ArrayList<>();
            String ql = q.toLowerCase(Locale.ROOT);
            for (Store.Followed f : store.allFollowed()) {
                if (!Provider.shown(f.service)) continue;
                if (only != null && f.service != only) continue;
                if (f.name.toLowerCase(Locale.ROOT).contains(ql) || f.id.toLowerCase(Locale.ROOT).contains(ql)) {
                    res.add(f.channel());
                }
            }
            showChannels(q, res, res.isEmpty() ? I18n.f("None of the channels you follow match \"%s\".", q) : I18n.t("Channels you follow"));
            nothingMore(channelGrid);
            return;
        }
        channelTitle.setVisibility(View.GONE); // until there's something to head
        ProgressPill.of(this).begin("channels", only == null ? I18n.t("Searching channels…") : I18n.f("Searching %s…", only.label));
        List<Provider> providers = providers();
        channelJob = io.submit(() -> {
            if (gen != searchGen) return;
            List<java.util.concurrent.Callable<List<Channel>>> asks = new ArrayList<>();
            for (Provider p : providers) asks.add(() -> p.search(q));
            // Each service's channels show as soon as it answers; the title says when all have.
            Workers.asTheyFinish(asks, (sofar, failures, last) -> {
                if (gen != searchGen) return false;
                List<Channel> res = Browse.interleave(Browse.answered(sofar));
                List<String> errors = new ArrayList<>();
                if (last) for (int i = 0; i < sofar.size(); i++) if (sofar.get(i) == null) errors.add(providers.get(i).service().label);
                main.post(() -> {
                    if (gen != searchGen || isFinishing()) return;
                    String err = errors.isEmpty() ? "" : " · " + I18n.f("couldn't search %s", Ui.join(errors.toArray(new String[0])));
                    String title = res.isEmpty() ? (only == null ? I18n.t("No channels found.") : I18n.f("No %s channels found.", only.label))
                            : (only == null ? I18n.t("Channels") : I18n.f("%s channels", only.label));
                    if (last) ProgressPill.of(this).end("channels");
                    if (last || !res.isEmpty()) {
                        channelTitle.setVisibility(View.VISIBLE);
                        showChannels(q, res, title + err);
                    }
                    if (last) nothingMore(channelGrid);
                });
                return true;
            });
        });
    }

    /** Hold OK on a tile: watch, open the channel, or hide it (the tile goes). */
    private void tileOptions(Channel c, Runnable gone) {
        Ui.channelSheet(this, store, c, Ui.whenHidden(store, c, gone));
    }

    /** Not every search says who's live: a channel the last check found live (by lower-case key) shows as that check has it. */
    static List<Channel> asLive(List<Channel> found, Map<String, Channel> liveNow) {
        List<Channel> out = new ArrayList<>();
        for (Channel c : found) {
            Channel known = c.live ? null : liveNow.get(LiveState.key(c));
            out.add(known == null ? c : known);
        }
        return out;
    }

    private void showChannels(String q, List<Channel> res, String title) {
        Ui.setText(channelTitle, title);
        int w = Math.min(Ui.CHANNEL_W + 20, tileWidthDp(CHANNEL_COLUMNS));
        fillGrid(channelGrid, asLive(res, LiveState.liveNow()), w, c -> {
            String st = c.live ? "LIVE" : (c.followers > 0 ? I18n.f("%s followers", Ui.count(c.followers)) : "");
            LinearLayout card = Ui.channelCard(this, images, c, st, store);
            card.setOnClickListener(v -> {
                store.addSearch(q);
                ChannelActivity.open(this, c);
            });
            return card;
        });
    }

    /**
     * Puts these channels' tiles in a grid. Another service's answer only adds its tiles, each in its place, and the
     * ones there stay as they are (the highlight too); a list that drops or reorders some is drawn anew, the highlight
     * kept on the same channel.
     */
    private void fillGrid(GridLayout grid, List<Channel> list, int widthDp, java.util.function.Function<Channel, LinearLayout> tile) {
        List<Object> shown = new ArrayList<>(), next = new ArrayList<>();
        for (int i = 0; i < grid.getChildCount(); i++) shown.add(grid.getChildAt(i).getTag());
        for (Channel c : list) next.add(c.key());
        List<Integer> add = FocusHold.inserts(shown, next);
        if (add == null) {
            empty(grid);
            add = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) add.add(i);
        }
        for (int i : add) addTile(grid, tile.apply(list.get(i)), list.get(i), widthDp, i);
        FocusHold.give(grid);
    }

    /** Empties a grid of results; the highlight in it waits there for the next ones (FocusHold). */
    private void empty(GridLayout grid) {
        FocusHold.take(grid);
        images.forget(grid); // a list typed past: its pictures aren't fetched ahead of the next one's
        grid.removeAllViews();
    }

    /** No more results are coming into this grid: if it's empty and still holding the highlight, the next row up takes it. */
    private void nothingMore(GridLayout grid) {
        FocusHold.release(grid, () -> {
            View other = grid == channelGrid && liveGrid.getChildCount() > 0 ? liveGrid.getChildAt(0)
                    : grid == liveGrid && channelGrid.getChildCount() > 0 ? channelGrid.getChildAt(0) : null;
            if (other != null) other.requestFocus();
            else focusTopBar();
        });
    }

    /** How wide a tile is in a grid of results with this many columns, in dp. */
    private int tileWidthDp(int columns) {
        return Ui.gridTileDp(this, columns, 36, 8);
    }

    /** The tile to highlight when the one at {@code at} of {@code count} goes: the next, which takes its place, or the one before the last; -1: none. */
    static int tileAfter(int at, int count) {
        return at + 1 < count ? at + 1 : at - 1;
    }

    /** Each tile's channel, to put its "In progress" badge right on coming back from a stream. */
    private final java.util.WeakHashMap<View, Channel> tiles = new java.util.WeakHashMap<>();

    @Override
    protected void onResume() {
        super.onResume();
        for (java.util.Map.Entry<View, Channel> e : tiles.entrySet()) Ui.inProgress(e.getKey(), Ui.liveStarted(store, e.getValue()));
        savedChanged();
        images.retryMissing(); // tiles kept while another screen was in front
        catTiles.count(); // not asked for while another screen was in front
    }

    @Override
    protected void onStop() {
        catTiles.close();
        super.onStop();
    }

    /**
     * A category followed or unfollowed elsewhere (Following, the page): the star and the row of yours say so. A channel
     * followed elsewhere may belong in "Following only"; one unfollowed stays till the next list, so no place is lost.
     */
    @Override
    public void savedChanged() {
        Set<String> follows = store.followedKeys();
        boolean more = !followed.containsAll(follows);
        followed = follows;
        if (more) {
            liveSeen.clear();
            if (followingOnly) {
                searchChannels();
                loadLive();
            }
        }
        List<String> now = store.categories();
        if (now.equals(cats.mine)) return;
        cats.mine = now;
        categoryLabel();
        findCategories();
    }

    /** A channel's tile into a grid of results: found again by its channel, with the hold-OK menu (hidden: the tile goes). */
    private void addTile(GridLayout grid, LinearLayout card, Channel c, int widthDp, int at) {
        tiles.put(card, c);
        card.setTag(c.key()); // focus stays on it while more results arrive
        card.setOnLongClickListener(v -> {
            tileOptions(c, () -> {
                View tile = grid.findViewWithTag(c.key()); // drawn again if more results came while the menu was open
                if (tile == null) return;
                int next = tileAfter(grid.indexOfChild(tile), grid.getChildCount());
                if (next >= 0) grid.getChildAt(next).requestFocus(); // before it goes, so the highlight passes nothing else
                else focusTopBar();
                grid.removeView(tile);
                if (grid == liveGrid) showButton(randomBtn, grid.getChildCount() > 1);
            });
            return true;
        });
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = Ui.dp(this, widthDp);
        lp.setMargins(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        grid.addView(card, at, lp);
    }

    /** The last few live lists, for five minutes: Clear (or a filter and back) shows them again without loading. Refresh empties it. */
    private final Recent<Browse.LiveList> liveSeen = new Recent<>(6, 5 * 60_000);

    /** Live streams: in the chosen category, or about what was typed. */
    private void loadLive() {
        final String q = query();
        final String topic = q.isEmpty() ? cats.selected : q; // null: popular live, no category
        final boolean mine = followingOnly;
        final int gen = ++liveGen;
        if (liveJob != null) liveJob.cancel(true);
        liveLoading(false); // an earlier list's
        final Service only = filter;
        empty(liveGrid);
        showButton(randomBtn, false);
        String head = topic == null ? I18n.t("Popular live now") : q.isEmpty() ? I18n.t(topic) : I18n.f("Live now: \"%s\"", topic);
        liveTitle.setText((only == null ? head : I18n.f("%s on %s", head, only.label)) + (mine ? " · " + I18n.t("channels you follow") : ""));
        final String seenKey = Browse.seenKey(topic, mine, only);
        Browse.LiveList seen = liveSeen.get(seenKey, System.currentTimeMillis());
        if (seen != null) {
            if (mine && q.isEmpty()) frontCategories(seen.cats);
            fillLive(topic, Store.dropHidden(seen.channels), mine, false); // hidden since: still left out
            nothingMore(liveGrid);
            return;
        }
        List<Provider> providers = providers();
        if (io.isShutdown()) {
            nothingMore(liveGrid);
            return;
        }
        liveLoading(true);
        liveJob = io.submit(() -> {
            if (gen != liveGen) return;
            final LiveState.Result check = mine ? followedLive(only) : null;
            final List<Channel> followed = check == null ? null : check.liveToShow();
            final boolean known = check == null || check.failed.isEmpty();
            // Each service's streams show as soon as it answers (a service that didn't answer: the others still show).
            Workers.asTheyFinish(Browse.asks(providers, topic), (sofar, failures, last) -> {
                if (gen != liveGen) return false;
                liveAnswered(gen, q, topic, mine, followed, known, Browse.answered(sofar), failures, last, providers.size(), seenKey);
                return true;
            });
        });
    }

    private void liveAnswered(int gen, String q, String topic, boolean mine, List<Channel> followed, boolean known, List<List<Channel>> lists,
                              int failures, boolean last, int asked, String seenKey) {
        Browse.LiveList got = Browse.listed(q, topic, mine, followed, lists, mine ? store.followedKeys() : null);
        List<Channel> res = got.channels;
        Set<String> theirCats = got.cats;
        final boolean allFailed = last && asked > 0 && failures == asked;
        final boolean whole = known && last && failures == 0;
        main.post(() -> {
            if (gen != liveGen || isFinishing()) return;
            if (whole) liveSeen.put(seenKey, got, System.currentTimeMillis()); // a list missing a service isn't kept
            if (mine && q.isEmpty()) frontCategories(theirCats);
            if (!last && res.isEmpty()) return; // still loading: not "no live streams" yet
            fillLive(topic, res, mine, allFailed);
            if (last) liveLoading(false); // else more to come
            if (last) nothingMore(liveGrid);
        });
    }

    private void frontCategories(Set<String> theirs) {
        if (cats.front(theirs)) categoryLabel();
    }

    private void fillLive(String topic, List<Channel> list, boolean mine, boolean couldntLoad) {
        showButton(randomBtn, list.size() > 1);
        if (list.isEmpty()) {
            empty(liveGrid);
            if (couldntLoad) { // not "nothing is live": the service didn't answer
                liveTitle.setText(Ui.couldntReach(filter));
                return;
            }
            liveTitle.setText(Browse.none(topic, mine, filter));
            return;
        }
        int cardWdp = tileWidthDp(LIVE_COLUMNS);
        fillGrid(liveGrid, list, cardWdp, c -> {
            LinearLayout card = Ui.liveCard(this, cardWdp, images, c, store);
            card.setOnClickListener(v -> Ui.openLive(this, c, store));
            return card;
        });
    }

    /** Who's live among followed channels (for the chosen service); cached for a minute. */
    private LiveState.Result followedLive(Service only) {
        List<Store.Followed> all = store.allFollowed();
        StringBuilder kb = new StringBuilder(only == null ? "all" : only.name()).append('|');
        for (Store.Followed f : all) {
            if (Provider.usable(f.service) && (only == null || f.service == only)) {
                kb.append(f.key().toLowerCase(Locale.ROOT)).append(',');
            }
        }
        String key = kb.toString();
        synchronized (this) {
            if (followedLive != null && key.equals(followedFor) && System.currentTimeMillis() - followedAt < 60_000) return followedLive;
        }
        LiveState.Result r = LiveState.check(all, only, LiveState.freshMs(), 0, null);
        if (r.interrupted) return r; // a newer search started: not kept
        synchronized (this) {
            followedLive = r;
            followedAt = System.currentTimeMillis();
            followedFor = key;
        }
        return r;
    }

    // ---------------- keys ----------------

    private boolean keyboardOpen, eatBackUp;

    /**
     * Asked for by a press of OK, so it's an explicit request: a full-screen keyboard (the Fire TV's) turns implicit
     * ones down, while Android still counts the keyboard as shown.
     */
    private void showKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(field, 0);
        keyboardOpen = true;
    }

    private void hideKeyboard() {
        Ui.hideKeyboard(field);
        keyboardOpen = false;
    }

    /** Whether the on-screen keyboard is up (Android 11+ says so; before that, whether we opened it). */
    private boolean keyboardShowing() {
        return Ui.keyboardShowing(this) || (keyboardOpen && field.hasFocus());
    }

    private View firstResult() {
        if (catRow.getChildCount() > 0) return catRow.getChildAt(0);
        if (channelGrid.getChildCount() > 0) return channelGrid.getChildAt(0);
        if (liveGrid.getChildCount() > 0) return liveGrid.getChildAt(0);
        return null;
    }

    /** Index of the active filter chip to focus when stepping up from results, or -1 for the search box. */
    static int topTargetIndex(boolean[] visible, boolean[] active) {
        for (int i = 0; i < visible.length && i < active.length; i++) {
            if (visible[i] && active[i]) return i;
        }
        return -1;
    }

    private void focusTopBar() {
        TextView[] filters = {serviceBtn, categoryBtn, followBtn, langBtn};
        boolean[] vis = new boolean[filters.length], act = new boolean[filters.length];
        for (int i = 0; i < filters.length; i++) {
            vis[i] = filters[i].getVisibility() == View.VISIBLE;
            act[i] = filters[i].isSelected();
        }
        int idx = topTargetIndex(vis, act);
        if (idx >= 0) filters[idx].requestFocus();
        else focusSearch();
    }

    /** The screen's rows, top to bottom, that are showing and have something to focus. */
    private List<ViewGroup> rows() {
        List<ViewGroup> out = new ArrayList<>();
        out.add(top);
        if (catRow.getChildCount() > 0) out.add(catRow);
        if (channelGrid.getChildCount() > 0) out.add(channelGrid);
        if (liveGrid.getChildCount() > 0) out.add(liveGrid);
        return out;
    }

    private final Press.OnTile tileKeys = new Press.OnTile();

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        ImageLoader.navigation(e);
        if (Sheet.key(this, e)) return true;
        if (side.secondaryKey(e)) return true;
        if (tileKeys.key(this, e)) return true;
        int k = e.getKeyCode();
        // Back closes the keyboard first; only the next Back leaves Search.
        if (k == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && keyboardShowing()) {
                hideKeyboard();
                eatBackUp = true;
                return true;
            }
            if (e.getAction() == KeyEvent.ACTION_UP && eatBackUp) {
                eatBackUp = false;
                return true;
            }
            // A category chosen from a search: Back is that search again, and only the next Back leaves Search.
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0 && backToSearch()) {
                eatBackUp = true;
                return true;
            }
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN && (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_UP)) {
            View f = getCurrentFocus();
            List<ViewGroup> rows = rows();
            int at = -1;
            for (View v = f; v != null && v.getParent() instanceof View; v = (View) v.getParent()) {
                at = rows.indexOf(v.getParent());
                if (at < 0 && v.getParent() == pillRow) at = 0;
                if (at >= 0) {
                    // Inside a grid, ▲▼ move between its rows as usual.
                    ViewGroup row = rows.get(at);
                    if (row instanceof GridLayout) {
                        int cols = ((GridLayout) row).getColumnCount(), i = row.indexOfChild(v), n = row.getChildCount();
                        if (k == KeyEvent.KEYCODE_DPAD_DOWN && i + cols < n) return super.dispatchKeyEvent(e);
                        if (k == KeyEvent.KEYCODE_DPAD_DOWN && i / cols < (n - 1) / cols) {
                            row.getChildAt(n - 1).requestFocus();
                            return true;
                        }
                        if (k == KeyEvent.KEYCODE_DPAD_UP && i >= cols) return super.dispatchKeyEvent(e);
                    }
                    break;
                }
            }
            if (at >= 0) {
                int to = at + (k == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1);
                if (to >= 0 && to < rows.size()) {
                    if (f == field) hideKeyboard();
                    ViewGroup dest = rows.get(to);
                    if (dest == top) focusTopBar();
                    else {
                        int pick = dest instanceof GridLayout
                                ? gridLanding(dest.getChildCount(), ((GridLayout) dest).getColumnCount(), k == KeyEvent.KEYCODE_DPAD_UP) : 0;
                        if (pick >= 0 && pick < dest.getChildCount()) dest.getChildAt(pick).requestFocus();
                    }
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    /** First tile of the top row going down, or first tile of the bottom row going up. */
    static int gridLanding(int count, int columns, boolean up) {
        if (count <= 0) return -1;
        if (!up || columns <= 0) return 0;
        return ((count - 1) / columns) * columns;
    }

    @Override
    protected void onDestroy() {
        searchGen++;
        liveGen++;
        catFindGen++;
        catTiles.close();
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        images.shutdown();
        super.onDestroy();
    }
}

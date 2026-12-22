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
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
public class SearchActivity extends Activity {
    static final String EXTRA_QUERY = "query";
    static final String EXTRA_CATEGORY = "category";

    /** Opens the screen searching for q right away. */
    static void open(Context c, String q) {
        Intent i = new Intent(c, SearchActivity.class).putExtra(EXTRA_QUERY, q);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    /** Opens the screen browsing a category (or the first one when null). */
    static void browse(Context c, String category) {
        Intent i = new Intent(c, SearchActivity.class);
        if (category != null && !category.isEmpty()) i.putExtra(EXTRA_CATEGORY, category);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    private static final int CHANNEL_COLUMNS = 5;
    private static final int LIVE_COLUMNS = 3;
    private static final List<String> DEFAULT_CATS = Arrays.asList(
            "Just Chatting", "Gaming", "News", "Politics", "Sports", "Music", "Podcasts", "Finance", "IRL", "Tech");
    /** Rumble's own sections (rumble.com/category/…); it has no Just Chatting or IRL. */
    private static final List<String> RUMBLE_CATS = Arrays.asList(
            "Gaming", "News", "Podcasts", "Sports", "Music", "Finance", "Entertainment", "Viral", "Vlogs");
    /** YouTube looks a category up as a search, so anything works except site-specific names. */
    private static final List<String> YOUTUBE_CATS = Arrays.asList(
            "Gaming", "News", "Politics", "Sports", "Music", "Podcasts", "Finance", "Tech");

    /** Initial choices for a service filter: Kick and Twitch then add their own popular categories. */
    private static List<String> startingCategories(Service s) {
        if (s == Service.RUMBLE) return RUMBLE_CATS;
        if (s == Service.YOUTUBE) return YOUTUBE_CATS;
        if (s == Service.KICK || s == Service.TWITCH || s == Service.ODYSEE) return Collections.emptyList(); // their real categories load next
        if (s == Service.VAUGHN || s == Service.BITCHUTE) return Collections.emptyList(); // no categories to list
        return DEFAULT_CATS;
    }

    private final ExecutorService io = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private Store store;
    private ImageLoader images;

    private LinearLayout top, pillRow;
    private EditText field;
    private TextView searchChip, clearBtn;
    private SideBar side;
    private TextView followBtn, langBtn;
    private TextView serviceBtn, categoryBtn, recentBtn, randomBtn;
    private TextView channelTitle, liveTitle;
    /** Live streams being fetched: the screen's pill says so (with a channel search, whichever began last). */
    private void liveLoading(boolean on) {
        ProgressPill pill = ProgressPill.of(this);
        if (on) pill.begin("live", I18n.t("Loading live streams…"));
        else pill.end("live");
    }
    private GridLayout channelGrid, liveGrid;

    private Service filter; // null = all services
    private boolean followingOnly;
    private final List<String> categories = new ArrayList<>();
    private String selectedCat;
    private volatile int searchGen, liveGen;
    private Future<?> channelJob, liveJob;
    private final Runnable runSearch = this::refreshAll;

    /** Followed channels with live status, reused for a minute so moving between categories stays quick. */
    private List<Channel> followedLive;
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
        String cat = getIntent().getStringExtra(EXTRA_CATEGORY);
        // null = no category: what's popular live right now.
        selectedCat = cat != null && !cat.trim().isEmpty() ? cat.trim() : null;
        Service catSvc = activeCategoryService();
        for (String c : startingCategories(catSvc)) addCategory(c, false);
        if (selectedCat != null) addCategory(selectedCat, true);

        ScrollView scroll = new ScrollView(this);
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
        field.setHint(I18n.t("Search channels, games or topics"));
        field.setHintTextColor(Ui.MUTED);
        field.setTextColor(Ui.TEXT);
        field.setTextSize(15);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setShowSoftInputOnFocus(false);
        field.setOnClickListener(v -> showKeyboard());
        field.setBackground(Ui.fieldBg(this, Ui.CARD, 2)); // outlined while it has focus, like every text box
        field.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        field.setCompoundDrawablesRelative(Icons.drawable(this, Icons.SEARCH, 18), null, null, null);
        field.setCompoundDrawablePadding(Ui.dp(this, 6));
        Ui.onKeyboardAction(field, this::hideKeyboard, (v, id, e) -> {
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
                main.postDelayed(runSearch, 450);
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
        top.addView(field, new LinearLayout.LayoutParams(Ui.dp(this, 240), ViewGroup.LayoutParams.WRAP_CONTENT));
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
        followBtn = button(Icons.PEOPLE);
        followBtn.setOnClickListener(v -> {
            followingOnly = !followingOnly;
            store.setCategoryFollowingOnly(followingOnly);
            labels();
            refreshAll();
        });
        langBtn = button(Icons.LANGUAGE);
        langBtn.setOnClickListener(v -> languageSheet(this, v, () -> {
            labels();
            loadLive();
        }));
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

        channelTitle = label(col, "");
        channelGrid = new GridLayout(this);
        channelGrid.setColumnCount(CHANNEL_COLUMNS);
        channelGrid.setClipChildren(false);
        col.addView(channelGrid);

        liveTitle = label(col, "");
        liveTitle.setTextSize(20);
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
            if (cat != null && categoryBtn.getVisibility() == View.VISIBLE) categoryBtn.requestFocus();
            else focusSearch();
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
        TextView t = Ui.text(this, text, 15, Ui.MUTED, true);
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
        CompactChip.action(followBtn, I18n.t(followingOnly ? "✓ Following only" : "Following only"), followingOnly);
        String language = Provider.language();
        CompactChip.action(langBtn, I18n.t(Provider.languageName(language)) + " ▾", !language.isEmpty());
        // Only where it means something: a service that says what language its streams are in, or all of them
        // when one of those is among them. Other services' lists never apply it.
        boolean langs = false;
        if (filter != null) langs = filter.languages();
        else for (Provider p : ready) langs |= p.service().languages();
        if (langBtn.hasFocus() && !langs) followBtn.requestFocus();
        showButton(langBtn, langs);
        clearShown();
    }

    /** Clear shows only while there's something to clear: a search term, a service, a category or Following only. */
    private void clearShown() {
        boolean any = clearable(query(), filter, selectedCat, followingOnly);
        showButton(clearBtn, any);
    }

    static boolean clearable(String query, Service filter, String category, boolean followingOnly) {
        return !query.isEmpty() || filter != null || category != null || followingOnly;
    }

    /** Back to a fresh Search: no search term, all services, no category, not only followed channels. */
    private void clearAll() {
        if (field.length() > 0) field.setText("");
        main.removeCallbacks(runSearch);
        if (followingOnly) {
            followingOnly = false;
            store.setCategoryFollowingOnly(false);
        }
        selectedCat = null;
        pendingCat = null;
        setFilter(null);
        syncSearchChip();
        focusSearch();
    }

    /** Picks the language for live lists (Kick, Odysee and Twitch say what language a stream is in). */
    static void languageSheet(Activity a, Runnable after) {
        languageSheet(a, null, after);
    }

    private static void languageSheet(Activity a, View anchor, Runnable after) {
        String now = Provider.language();
        Sheet.Rows choices = rows -> {
            rows.add(new Sheet.Row((now.isEmpty() ? "✓  " : "     ") + "Any language", "Kick, Odysee and Twitch say what language a stream is in; streams on the other services always show", () -> {
                if (now.isEmpty()) return;
                Provider.setLanguage("");
                after.run();
            }, false));
            for (String code : Provider.LANGUAGES) {
                rows.add(new Sheet.Row((code.equals(now) ? "✓  " : "     ") + Provider.languageName(code),
                        null, () -> {
                    if (code.equals(now)) return;
                    Provider.setLanguage(code);
                    after.run();
                }, false));
            }
        };
        if (anchor == null) Sheet.show(a, "Live streams in", choices);
        else Sheet.dropdown(a, anchor, choices);
    }

    private void serviceSheet() {
        List<Service> services = new ArrayList<>();
        for (Provider p : Provider.readyOnes()) services.add(p.service());
        Ui.serviceSheet(this, serviceBtn, services, filter, this::setFilter);
    }

    private void setFilter(Service svc) {
        if (filter != svc) {
            filter = svc;
            store.setCategoryService(svc);
        }
        labels();
        categories.clear();
        pendingCat = null;
        Service catSvc = activeCategoryService();
        if (catSvc == null) {
            categories.addAll(DEFAULT_CATS);
            selectedCat = null;
        } else {
            for (String c : startingCategories(catSvc)) addCategory(c, false);
            if (selectedCat != null && catSvc != Service.KICK && catSvc != Service.TWITCH && catSvc != Service.ODYSEE) {
                boolean has = false;
                for (String c : categories) has |= c.equalsIgnoreCase(selectedCat);
                if (!has) selectedCat = null; // e.g. Just Chatting when switching to Rumble
            } else if (selectedCat != null) {
                pendingCat = selectedCat; // kept if that service's categories have it
            }
        }
        loadTopCategories();
        main.removeCallbacks(runSearch);
        refreshAll();
        clearShown();
    }

    /** The service whose categories should show, or null when browsing "All services" with multiple services enabled. */
    private Service activeCategoryService() {
        if (filter != null) return filter;
        List<Provider> ready = Provider.readyOnes();
        return ready.size() == 1 ? ready.get(0).service() : null;
    }

    private List<Provider> providers() {
        List<Provider> out = Provider.readyOnes();
        if (filter != null) out.removeIf(p -> p.service() != filter);
        return out;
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
                rows.add(new Sheet.Row(term, null, () -> runTerm(term), false).hold(() ->
                        Sheet.show(this, term, actions -> {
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

    private void addCategory(String name, boolean front) {
        for (String existing : categories) if (existing.equalsIgnoreCase(name)) return;
        if (front) categories.add(0, name);
        else categories.add(name);
    }

    static boolean categoryVisible(String query, List<String> categories, String selected) {
        return query.isEmpty() && (!categories.isEmpty() || selected != null);
    }

    private void categoryLabel() {
        showButton(categoryBtn, categoryVisible(query(), categories, selectedCat));
        CompactChip.action(categoryBtn, I18n.t(selectedCat == null ? "All categories" : selectedCat) + " ▾", selectedCat != null);
    }

    private void categorySheet() {
        Sheet.dropdown(this, categoryBtn, rows -> {
            rows.add(categoryChoice(null));
            for (String category : categories) rows.add(categoryChoice(category));
        });
    }

    private Sheet.Row categoryChoice(String category) {
        boolean active = category == null ? selectedCat == null : category.equalsIgnoreCase(selectedCat);
        String label = I18n.t(category == null ? "All categories" : category);
        return new Sheet.Row((active ? "✓  " : "     ") + label, null, () -> {
            if (active && category == null) return;
            pendingCat = null;
            selectedCat = active ? null : category;
            categoryLabel();
            clearShown();
            loadLive();
        }, false);
    }

    private int catGen;
    /** A category chosen before switching to Kick or Twitch: kept selected if that service has it. */
    private String pendingCat;

    private void loadTopCategories() {
        final int gen = ++catGen;
        if (activeCategoryService() == null) return;
        List<Provider> providers = providers();
        if (io.isShutdown()) return;
        io.execute(() -> {
            Set<String> extra = new LinkedHashSet<>();
            for (Provider p : providers) {
                try {
                    extra.addAll(p.topCategories());
                } catch (Exception ignored) {
                }
            }
            main.post(() -> {
                if (gen != catGen || isFinishing() || isDestroyed()) return;
                int before = categories.size();
                for (String name : extra) {
                    if (categories.size() >= 28) break;
                    addCategory(name, false);
                }
                if (pendingCat != null) {
                    String keep = null;
                    for (String c : categories) if (c.equalsIgnoreCase(pendingCat)) keep = c;
                    pendingCat = null;
                    if (keep == null && selectedCat != null) {
                        selectedCat = null;
                        loadLive();
                    }
                    before = -1;
                }
                if (categories.size() > before) {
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
                List<Channel> res = interleave(answered(sofar));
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
        float density = getResources().getDisplayMetrics().density;
        int availDp = Math.round(getResources().getDisplayMetrics().widthPixels / density) - 56 - SideBar.RAIL_DP;
        return availDp / columns - 16;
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

    /** A live list as it was shown, with the categories followed channels were in (Following only). */
    private static final class LiveList {
        final List<Channel> channels;
        final Set<String> cats;

        LiveList(List<Channel> channels, Set<String> cats) {
            this.channels = channels;
            this.cats = cats;
        }
    }

    /** The last few live lists, for five minutes: Clear (or a filter and back) shows them again without loading. Refresh empties it. */
    private final Recent<LiveList> liveSeen = new Recent<>(6, 5 * 60_000);

    /** Live streams: in the chosen category, or about what was typed. */
    private void loadLive() {
        final String q = query();
        final String topic = q.isEmpty() ? selectedCat : q; // null: popular live, no category
        final boolean mine = followingOnly;
        final int gen = ++liveGen;
        if (liveJob != null) liveJob.cancel(true);
        liveLoading(false); // an earlier list's
        final Service only = filter;
        empty(liveGrid);
        showButton(randomBtn, false);
        String head = topic == null ? I18n.t("Popular live now") : q.isEmpty() ? I18n.t(topic) : I18n.f("Live now: \"%s\"", topic);
        liveTitle.setText((only == null ? head : I18n.f("%s on %s", head, only.label)) + (mine ? " · " + I18n.t("channels you follow") : ""));
        final String seenKey = (topic == null ? "" : topic.toLowerCase(Locale.ROOT)) + "|" + mine + "|" + only + "|" + Provider.language();
        LiveList seen = liveSeen.get(seenKey, System.currentTimeMillis());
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
            final List<Channel> followed = mine ? followedLive(only) : null;
            List<java.util.concurrent.Callable<List<Channel>>> asks = new ArrayList<>();
            for (Provider p : providers) asks.add(() -> Store.dropHidden(topic == null ? p.liveNow() : p.liveInCategory(topic)));
            // Each service's streams show as soon as it answers (a service that didn't answer: the others still show).
            Workers.asTheyFinish(asks, (sofar, failures, last) -> {
                if (gen != liveGen) return false;
                liveAnswered(gen, q, topic, mine, followed, answered(sofar), failures, last, providers.size(), seenKey);
                return true;
            });
        });
    }

    private void liveAnswered(int gen, String q, String topic, boolean mine, List<Channel> followed, List<List<Channel>> lists,
                              int failures, boolean last, int asked, String seenKey) {
        List<Channel> res;
        Set<String> theirCats = new LinkedHashSet<>();
        if (mine) {
            Map<String, Channel> out = new LinkedHashMap<>();
            String tl = topic == null ? "" : topic.toLowerCase(Locale.ROOT);
            for (Channel c : followed) {
                if (topic == null || matches(c.liveCategory, topic) || (!q.isEmpty() && (c.liveTitle.toLowerCase(Locale.ROOT).contains(tl) || c.name.toLowerCase(Locale.ROOT).contains(tl)))) {
                    out.put(c.key().toLowerCase(Locale.ROOT), c);
                }
                if (!c.liveCategory.isEmpty()) theirCats.add(c.liveCategory);
            }
            java.util.Set<String> followedKeys = store.followedKeys();
            for (List<Channel> l : lists) for (Channel c : l) {
                String k = c.key().toLowerCase(Locale.ROOT);
                if (followedKeys.contains(k)) out.putIfAbsent(k, c);
            }
            res = new ArrayList<>(out.values());
            Collections.sort(res, (a, b) -> Long.compare(b.viewers, a.viewers));
        } else {
            res = interleave(lists);
        }
        final boolean allFailed = last && asked > 0 && failures == asked;
        final boolean whole = last && failures == 0;
        main.post(() -> {
            if (gen != liveGen || isFinishing()) return;
            if (whole) liveSeen.put(seenKey, new LiveList(res, theirCats), System.currentTimeMillis()); // a list missing a service isn't kept
            if (mine && q.isEmpty()) frontCategories(theirCats);
            if (!last && res.isEmpty()) return; // still loading: not "no live streams" yet
            fillLive(topic, res, mine, allFailed);
            if (last) liveLoading(false); // else more to come
            if (last) nothingMore(liveGrid);
        });
    }

    /** The lists that came back (a service still to answer, or that failed, left out). */
    private static List<List<Channel>> answered(List<List<Channel>> sofar) {
        List<List<Channel>> out = new ArrayList<>();
        for (List<Channel> l : sofar) if (l != null) out.add(l);
        return out;
    }

    private void frontCategories(Set<String> theirs) {
        List<String> list = new ArrayList<>(theirs);
        int before = categories.size();
        for (int i = list.size() - 1; i >= 0; i--) addCategory(list.get(i), true);
        if (before != categories.size()) categoryLabel();
    }

    private void fillLive(String topic, List<Channel> list, boolean mine, boolean couldntLoad) {
        showButton(randomBtn, list.size() > 1);
        if (list.isEmpty()) {
            empty(liveGrid);
            if (couldntLoad) { // not "nothing is live": the service didn't answer
                liveTitle.setText(Ui.couldntReach(filter));
                return;
            }
            String on = filter == null ? null : filter.label, in = I18n.t(topic);
            liveTitle.setText(topic == null ? (mine ? (on == null ? I18n.t("None of the channels you follow are live right now.") : I18n.f("None of the channels you follow are live on %s right now.", on))
                    : on == null ? I18n.t("No live streams right now.") : I18n.f("No live streams on %s right now.", on))
                    : mine ? (on == null ? I18n.f("None of the channels you follow are live in %s right now.", in) : I18n.f("None of the channels you follow are live in %s on %s right now.", in, on))
                    : on == null ? I18n.f("No live streams in %s right now.", in) : I18n.f("No live streams in %s on %s right now.", in, on));
            return;
        }
        int cardWdp = tileWidthDp(LIVE_COLUMNS);
        fillGrid(liveGrid, list, cardWdp, c -> {
            LinearLayout card = Ui.liveCard(this, cardWdp, images, c, store);
            card.setOnClickListener(v -> Ui.openLive(this, c, store));
            return card;
        });
    }

    /** Mixes the services: the best of each in turn, without repeats. */
    private static List<Channel> interleave(List<List<Channel>> lists) {
        List<Channel> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; ; i++) {
            boolean any = false;
            for (List<Channel> l : lists) {
                if (i < l.size()) {
                    any = true;
                    if (seen.add(l.get(i).key().toLowerCase(Locale.ROOT))) out.add(l.get(i));
                }
            }
            if (!any) break;
        }
        return out;
    }

    /** Does a stream's category belong under the chip? ("Grand Theft Auto V (GTA)" for "GTA" too.) */
    private static boolean matches(String streamCat, String cat) {
        if (streamCat == null || streamCat.isEmpty()) return false;
        String a = streamCat.toLowerCase(Locale.ROOT), b = cat.toLowerCase(Locale.ROOT);
        return a.equals(b) || a.contains(b) || (b.length() > 3 && b.contains(a));
    }

    /** Followed channels (for the chosen service) that are live; cached for a minute. */
    private List<Channel> followedLive(Service only) {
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
        List<Channel> out = r.live();
        if (r.interrupted) return out; // a newer search started: not kept
        synchronized (this) {
            followedLive = out;
            followedAt = System.currentTimeMillis();
            followedFor = key;
        }
        return out;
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
                    if (rows.get(to) == top) focusTopBar();
                    else rows.get(to).getChildAt(0).requestFocus();
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    protected void onDestroy() {
        searchGen++;
        liveGen++;
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        images.shutdown();
        super.onDestroy();
    }
}

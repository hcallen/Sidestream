package app.rewind;

import android.app.Activity;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.AdapterView;
import android.widget.ListView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Group browser and manager, laid out like WorldTV's: the group's channels in a numbered list, and beside it the
 * highlighted channel's picture, details and keys. OK starts the stream; in a Custom group, Hold OK → Move up or down.
 */
public final class GroupsActivity extends Activity implements Screens.Told {
    private Store store;
    private SideBar side;
    private LinearLayout bar;
    private ListView list;
    private ImageView infoPicture;
    private TextView infoInitial, infoName, infoLine, infoTitle, infoWatched;
    private LinearLayout infoBox, hints;
    private Channel infoShown;
    private String hintsSig = "";
    /** The channel being moved (Hold OK → Move up or down), the order to put back, and OK / BACK pressed while moving. */
    private Channel moving;
    private List<Channel> beforeMove;
    private final Press ok = new Press(), back = new Press();
    /** A refresh came while moving and was held back: read the group again when the move ends. */
    private boolean refreshSkipped;
    private TextView count, empty;
    private Store.Group group;
    private Service serviceFilter;
    private String barSig = "";
    private final ImageLoader images = new ImageLoader();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<Channel> channels = new ArrayList<>();
    private final Map<String, Channel> followed = new LinkedHashMap<>();
    private final List<Service> groupServices = new ArrayList<>();
    private final List<Channel> barLive = new ArrayList<>();
    private final List<GroupCard> barChoices = new ArrayList<>();
    private final Set<Channel> requestedStarts = Collections.newSetFromMap(new WeakHashMap<>());
    private boolean loadingVideos;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Provider.init(this);
        Ui.fullScreenBg(this);
        store = new Store(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 22);
        page.setPadding(pad, pad, 0, 0);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.title(this, "Groups"), new LinearLayout.LayoutParams(0, -2, 1));
        count = Ui.text(this, "", 14, Ui.MUTED, true);
        head.addView(count);
        page.addView(head);
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setFocusable(false);
        strip.setClipToPadding(false);
        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 16));
        strip.addView(bar);
        page.addView(strip);
        empty = Ui.text(this, "No streams in this group yet", 15, Ui.MUTED, false);
        empty.setPadding(0, Ui.dp(this, 16), 0, 0);
        empty.setVisibility(View.GONE);
        page.addView(empty);
        list = new ListView(this);
        list.setDivider(new android.graphics.drawable.ColorDrawable(0));
        list.setDividerHeight(Ui.dp(this, 6));
        list.setSelector(Ui.rowBg(this));
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, Ui.dp(this, 24));
        list.setAdapter(new Rows());
        list.setOnItemClickListener((parent, row, position, id) -> openStream(channels.get(position)));
        list.setOnItemLongClickListener((parent, row, position, id) -> {
            channelMenu(position);
            return true;
        });
        list.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View row, int position, long id) {
                if (position >= 0 && position < channels.size()) showInfo(channels.get(position));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout root = new LinearLayout(this);
        root.addView(page, new LinearLayout.LayoutParams(0, -1, 1.3f));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, -1, 1f);
        ilp.leftMargin = Ui.dp(this, 32);
        root.addView(buildInfo(), ilp);
        side = SideBar.secondary(this, () -> reload(true));
        setContentView(side.wrap(root));
        reload(true);
    }

    private void openStream(Channel c) {
        if (c.live) Ui.openLive(this, c, store);
        else ChannelActivity.open(this, c);
    }

    private String shownFrom() {
        return Screens.follows(store) + Planned.changes();
    }

    /** What the groups were read from (follows, groups, hidden channels, planned streams), and when: a check since then is news. */
    private String readFrom = "";
    private long readAt;

    /** Back from another screen: read again only when something changed there, or who's live was checked since. */
    @Override protected void onResume() {
        super.onResume();
        if (!readFrom.equals(shownFrom()) || LiveState.newerThan(readAt) != null) reload(false);
    }

    @Override public void savedChanged() {
        if (!readFrom.equals(shownFrom())) reload(false);
    }

    /** {@code focusBar}: opened or refreshed, so the pills may take the highlight; else it stays where it is. */
    private void reload(boolean focusBar) {
        readFrom = shownFrom();
        readAt = System.currentTimeMillis();
        followed.clear();
        Map<String, Channel> live = LiveState.liveNow();
        for (Store.Followed f : Ui.shownFollowed(store)) {
            String key = LiveState.key(f);
            Channel c = live.containsKey(key) ? live.get(key) : f.channel();
            GroupSort.fillStartedAt(c);
            followed.put(key, c);
        }
        select(group == null ? "" : group.name, focusBar);
    }

    static List<Channel> members(Store.Group group, Map<String, Channel> followed) {
        List<Channel> out = new ArrayList<>();
        for (String key : group.keys) {
            Channel c = followed.get(key);
            if (c != null) out.add(c);
        }
        return out;
    }

    static List<Channel> filterService(List<Channel> list, Service service) {
        if (service == null) return list;
        List<Channel> out = new ArrayList<>();
        for (Channel c : list) if (c.service == service) out.add(c);
        return out;
    }

    /** Signature of the top action strip; unchanged updates skip rebuilding the pill views. */
    static String barSignature(Store.Group g, Service serviceFilter, boolean hasServices, boolean canAdd,
                               int memberCount, int liveCount, int choiceCount) {
        if (g == null) return "none";
        return g.name + "|" + (serviceFilter == null ? "" : serviceFilter.name()) + "|" + hasServices + "|" + canAdd
                + "|" + g.sort + "|" + (memberCount > 1) + "|" + GroupCard.multi(liveCount) + "|" + (choiceCount > 1);
    }

    static boolean updateChannels(List<Channel> shown, List<Channel> next) {
        if (shown.equals(next)) return false;
        shown.clear();
        shown.addAll(next);
        return true;
    }

    private void select(String name) {
        select(name, true);
    }

    private void select(String name, boolean focusBar) {
        String prevName = group == null ? null : group.name;
        List<Store.Group> all = store.groups();
        group = all.isEmpty() ? null : all.get(0);
        for (Store.Group g : all) if (g.name.equalsIgnoreCase(name)) group = g;
        boolean sameGroup = prevName != null && group != null && prevName.equalsIgnoreCase(group.name);
        if (!sameGroup) serviceFilter = null;

        groupServices.clear();
        List<Channel> full = Collections.emptyList();
        if (group != null) {
            full = ordered();
            for (Channel c : full) if (!groupServices.contains(c.service)) groupServices.add(c.service);
            groupServices.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
            if (serviceFilter != null && !groupServices.contains(serviceFilter)) serviceFilter = null;
        }
        boolean inList = sameGroup && (list.hasFocus() || Sheet.isOpen(this)); // a menu goes back to the row it was opened on
        int pos = list.getSelectedItemPosition();
        Channel highlighted = inList && pos >= 0 && pos < channels.size() ? channels.get(pos) : null;
        // While a channel is being moved, the list is the order being made: a refresh mustn't reset it.
        if (moving != null) refreshSkipped = true;
        else if (updateChannels(channels, filterService(full, serviceFilter))) {
            // An empty list can't keep the highlight: the pills take it first, so it isn't lost.
            if (channels.isEmpty() && list.hasFocus() && bar.getChildCount() > 0) bar.getChildAt(0).requestFocus();
            ((Rows) list.getAdapter()).notifyDataSetChanged();
            // Recordings arriving can re-sort the rows: keep the highlight on the same channel, not the same slot.
            int moved = movedTo(highlighted, channels);
            if (!inList) list.setSelection(0);
            else if (moved >= 0 && moved != pos) selectInPlace(moved, 0);
        }
        int at = list.getSelectedItemPosition();
        showInfo(at >= 0 && at < channels.size() ? channels.get(at) : channels.isEmpty() ? null : channels.get(0));
        updateHints();
        boolean showEmpty = group != null && channels.isEmpty();
        if (showEmpty) {
            String msg = I18n.t(followed.isEmpty() ? "Follow channels to see them here" : "No streams in this group yet");
            if (!msg.contentEquals(empty.getText())) empty.setText(msg);
        }
        empty.setVisibility(showEmpty ? View.VISIBLE : View.GONE);
        list.setVisibility(showEmpty ? View.GONE : View.VISIBLE);
        actions(focusBar, full, channels);
        Sheet.returnTo(this, bar, bar.getChildAt(0));
        fetchMissingData(full);
    }

    private void fetchMissingData(List<Channel> list) {
        if (group == null || list.isEmpty()) return;
        if (list.size() > 1) {
            List<Channel> missingStarts = new ArrayList<>();
            for (Channel c : list) {
                GroupSort.fillStartedAt(c);
                if (GroupSort.needsStart(c, group.sort) && requestedStarts.add(c)) missingStarts.add(c);
            }
            if (!missingStarts.isEmpty()) {
                String name = group.name;
                GroupSort.fetchStarts(io, missingStarts, () -> {
                    if (!isFinishing() && !isDestroyed() && group != null && group.name.equalsIgnoreCase(name)) {
                        select(name, false);
                    }
                });
            }
        }
        if (!loadingVideos) {
            String name = group.name;
            if (MainActivity.fetchGroupVideos(io, list, all -> {
                loadingVideos = false;
                if (isFinishing() || isDestroyed() || group == null) return;
                store.updateFrom(all);
                if (!group.name.equalsIgnoreCase(name)) {
                    fetchMissingData(ordered());
                    return;
                }
                if (GroupSort.DEFAULT.equals(group.sort) || GroupSort.RECENT.equals(group.sort)) select(name, false);
                else {
                    List<Channel> full = ordered();
                    actions(false, full, channels);
                    fetchMissingData(full);
                }
            })) loadingVideos = true;
        }
    }

    private List<Channel> ordered() {
        List<Channel> list = members(group, followed);
        GroupSort.order(store, list, group.sort, MainActivity.groupVideos);
        return list;
    }

    private void serviceSheet(View anchor) {
        Ui.serviceSheet(this, anchor, groupServices, serviceFilter, service -> {
            serviceFilter = service;
            select(group.name, true);
        });
    }

    /** Where a highlighted channel is after the list changed, or -1 when it left. */
    static int movedTo(Channel was, List<Channel> now) {
        if (was == null) return -1;
        String key = LiveState.key(was);
        for (int i = 0; i < now.size(); i++) if (LiveState.key(now.get(i)).equals(key)) return i;
        return -1;
    }

    /** A pill's name: its label for icon pills, else its text. */
    private static String pillName(View v) {
        CharSequence name = v.getContentDescription();
        if (name == null && v instanceof TextView) name = ((TextView) v).getText();
        return name == null ? null : name.toString();
    }

    static int barFocusAfterRebuild(boolean focus, int index, String name, List<String> names) {
        // A background refresh can replace the focused pill while videos are loading; pills can appear before it.
        if (!focus && index < 0) return -1;
        int same = name == null ? -1 : names.indexOf(name);
        return same >= 0 ? same : Math.min(Math.max(0, index), names.size() - 1);
    }

    private void actions(boolean focus, List<Channel> full, List<Channel> shown) {
        barLive.clear();
        barChoices.clear();
        if (group != null) {
            String nextCount = I18n.channels(shown.size());
            if (!nextCount.contentEquals(count.getText())) count.setText(nextCount);
            List<Channel> playable = Store.dropHidden(shown);
            for (Channel c : playable) if (c.live) barLive.add(c);
            barChoices.addAll(GroupCard.choices(playable, MainActivity.groupVideos));
        } else {
            String none = I18n.t("No groups yet");
            if (!none.contentEquals(count.getText())) count.setText(none);
        }
        boolean hasServices = groupServices.size() > 1;
        boolean canAdd = !followed.isEmpty();
        String sig = barSignature(group, serviceFilter, hasServices, canAdd, full.size(), barLive.size(), barChoices.size());
        if (!sig.equals(barSig)) {
            barSig = sig;
            int index = bar.indexOfChild(getCurrentFocus());
            String focusedName = index >= 0 ? pillName(bar.getChildAt(index)) : null;
            bar.removeAllViews();
            String label = group == null ? "＋  " + I18n.t("New group") : "📁  " + group.name + "  ▾";
            TextView picker = GroupBar.pill(this, label, true, v -> Ui.pickGroup(this, v, store, group, this::select));
            picker.setMaxWidth(Ui.dp(this, 270));
            picker.setEllipsize(TextUtils.TruncateAt.END);
            bar.addView(picker);
            if (group != null) {
                final Store.Group g = group;
                if (hasServices) {
                    TextView svc = GroupBar.iconPill(this, Icons.TV);
                    CompactChip.action(svc, (serviceFilter == null ? I18n.t("All services") : serviceFilter.label) + " ▾", serviceFilter != null);
                    ServiceIcons.applyFilterIcon(svc, serviceFilter, 16);
                    svc.setOnClickListener(this::serviceSheet);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    slp.rightMargin = Ui.dp(this, 8);
                    bar.addView(svc, slp);
                }
                if (canAdd) {
                    TextView add = GroupBar.pill(this, "", false, v -> Ui.groupMembers(this, store, g.name, () -> select(g.name, false)));
                    CompactChip.symbol(add, I18n.t("Add stream"), "＋");
                    bar.addView(add);
                }
                GroupBar.add(this, bar, store, g, full.size() > 1, barLive, barChoices, () -> select(g.name, true));
            }
            List<String> names = new ArrayList<>();
            for (int i = 0; i < bar.getChildCount(); i++) names.add(pillName(bar.getChildAt(i)));
            int target = barFocusAfterRebuild(focus, index, focusedName, names);
            if (target >= 0) bar.getChildAt(target).requestFocus();
        } else if (focus && bar.getChildCount() > 0 && getCurrentFocus() == null) {
            bar.getChildAt(0).requestFocus();
        }
    }

    private final class Rows extends BaseAdapter {
        public int getCount() { return channels.size(); }
        public Channel getItem(int i) { return channels.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i, View recycled, ViewGroup parent) {
            Row row = recycled == null ? new Row() : (Row) recycled;
            Channel c = getItem(i);
            row.bind(c, i, c == moving);
            return row;
        }
    }

    /** One numbered row: the number, the avatar, the name, and the service, live state and what it's doing. */
    private final class Row extends LinearLayout {
        private final TextView number, name, meta;
        private final LinearLayout icons;
        private Channel bound;

        Row() {
            super(GroupsActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            int pad = Ui.dp(getContext(), 10);
            setPadding(pad, pad, Ui.dp(getContext(), 16), pad);
            number = Ui.rawText(getContext(), "", 16, Ui.MUTED, false);
            number.setGravity(Gravity.CENTER);
            addView(number, new LinearLayout.LayoutParams(Ui.dp(getContext(), 36), -2));
            LinearLayout labels = new LinearLayout(getContext());
            labels.setOrientation(VERTICAL);
            labels.setPadding(Ui.dp(getContext(), 14), 0, 0, 0);
            name = Ui.rawText(getContext(), "", 17, Ui.TEXT, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(name);
            LinearLayout line = new LinearLayout(getContext());
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, Ui.dp(getContext(), 4), 0, 0);
            icons = new LinearLayout(getContext());
            icons.setGravity(Gravity.CENTER_VERTICAL);
            line.addView(icons);
            meta = Ui.rawText(getContext(), "", 13, Ui.MUTED, false);
            meta.setSingleLine(true);
            meta.setEllipsize(TextUtils.TruncateAt.END);
            meta.setPadding(Ui.dp(getContext(), 8), 0, 0, 0);
            line.addView(meta);
            labels.addView(line);
            addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        }

        void bind(Channel c, int position, boolean moved) {
            Ui.setText(number, String.valueOf(position + 1));
            Ui.setText(name, (moved ? "↕  " : "") + c.name);
            Ui.setText(meta, rowLine(c, MainActivity.groupVideos));
            liveColor(meta, c.live);
            if (bound == c) return;
            if (bound != null) removeViewAt(1);
            addView(Ui.avatarView(getContext(), images, c.name, c.avatar, 48, c.live), 1);
            bound = c;
            icons.removeAllViews();
            icons.addView(Ui.serviceIcon(getContext(), c.service),
                    new LinearLayout.LayoutParams(Ui.dp(getContext(), 18), Ui.dp(getContext(), 18)));
            if (c.live) {
                ImageView liveDot = Ui.liveIcon(getContext());
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(getContext(), 14), Ui.dp(getContext(), 14));
                dlp.leftMargin = Ui.dp(getContext(), 6);
                icons.addView(liveDot, dlp);
            }
        }
    }

    /** Red while live, as on Home's tiles; set only when it changes. */
    private static void liveColor(TextView t, boolean live) {
        int color = live ? Ui.LIVE : Ui.MUTED;
        if (t.getCurrentTextColor() != color) t.setTextColor(color);
    }

    /** A row's second line: live, what and how many watching; or offline and when it last streamed. */
    static String rowLine(Channel c, Map<String, List<Video>> videos) {
        if (c.live) return Ui.liveLine(c);
        Video last = GroupSort.latest(c, videos);
        return last == null || Planned.next(c) > 0 ? Ui.offline(c) : Ui.join("Offline", last.title); // beside a plan it would read as that stream's
    }

    // ---------------- the panel beside the list ----------------

    private View buildInfo() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(0, Ui.dp(this, 30), Ui.dp(this, 36), Ui.dp(this, 24));
        infoBox = new LinearLayout(this);
        infoBox.setOrientation(LinearLayout.VERTICAL);
        FrameLayout frame = new FrameLayout(this) {
            @Override protected void onMeasure(int w, int h) {
                int width = MeasureSpec.getSize(w);
                int height = width * 9 / 16; // a 16:9 picture, whatever the panel's width
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            }
        };
        frame.setBackground(Ui.rounded(Ui.CARD, Ui.dp(this, 12)));
        frame.setClipToOutline(true);
        // The channel's initial shows behind the picture, so a channel without one isn't an empty box.
        infoInitial = Ui.initial(this, "", 72);
        frame.addView(infoInitial, new FrameLayout.LayoutParams(-1, -1));
        infoPicture = new ImageView(this);
        infoPicture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(infoPicture, new FrameLayout.LayoutParams(-1, -1));
        infoBox.addView(frame, new LinearLayout.LayoutParams(-1, -2));
        infoName = Ui.rawText(this, "", 22, Ui.TEXT, true);
        infoName.setSingleLine(true);
        infoName.setEllipsize(TextUtils.TruncateAt.END);
        infoName.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 4));
        infoBox.addView(infoName);
        infoLine = Ui.rawText(this, "", 15, Ui.MUTED, false);
        infoLine.setSingleLine(true);
        infoLine.setEllipsize(TextUtils.TruncateAt.END);
        infoBox.addView(infoLine);
        infoTitle = Ui.rawText(this, "", 14, Ui.MUTED, false);
        infoTitle.setMaxLines(2);
        infoTitle.setEllipsize(TextUtils.TruncateAt.END);
        infoTitle.setPadding(0, Ui.dp(this, 4), 0, 0);
        infoBox.addView(infoTitle);
        infoWatched = Ui.rawText(this, "", 14, Ui.MUTED, false);
        infoWatched.setPadding(0, Ui.dp(this, 4), 0, 0);
        infoBox.addView(infoWatched);
        infoBox.setVisibility(View.GONE);
        panel.addView(infoBox);
        hints = new LinearLayout(this);
        hints.setOrientation(LinearLayout.VERTICAL);
        hints.setPadding(0, Ui.dp(this, 22), 0, 0);
        panel.addView(hints);
        return panel;
    }

    /** The highlighted channel's picture and details; nothing is redrawn while it stays the same channel. */
    private void showInfo(Channel c) {
        int visible = c == null ? View.GONE : View.VISIBLE;
        if (infoBox.getVisibility() != visible) infoBox.setVisibility(visible);
        if (c == null) {
            infoShown = null;
            return;
        }
        Video last = c.live ? null : GroupSort.latest(c, MainActivity.groupVideos);
        String picture = c.live && !c.liveThumb.isEmpty() ? c.liveThumb : last != null && !last.thumb.isEmpty() ? last.thumb : c.avatar;
        if (c != infoShown || !ImageLoader.belongs(infoPicture.getTag(), picture)) {
            infoPicture.setImageDrawable(null);
            if (!picture.isEmpty()) images.load(picture, infoPicture, Ui.dp(this, 480));
        }
        infoShown = c;
        Ui.setText(infoInitial, Ui.initialOf(c.name));
        Ui.setText(infoName, c.name);
        Ui.setText(infoLine, Ui.join(c.service.label, c.live ? Ui.liveLine(c) : last == null || Planned.next(c) > 0 ? Ui.offline(c)
                : Ui.join("Offline", Ui.when(this, last.startedAt))));
        liveColor(infoLine, c.live);
        String title = c.live ? c.liveTitle : last == null ? "" : last.title;
        Ui.setText(infoTitle, title);
        infoTitle.setVisibility(title.isEmpty() ? View.GONE : View.VISIBLE);
        long watched = Stats.channel(c);
        String w = watched >= 60_000 ? I18n.f("📊 You've watched %s", Stats.time(watched)) : "";
        Ui.setText(infoWatched, w);
        infoWatched.setVisibility(w.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** The keys, one per line, for what the list can do right now; built again only when that changes. */
    static List<String> hintLines(boolean moving, boolean canMove, boolean hasChannels) {
        List<String> out = new ArrayList<>();
        if (moving) {
            out.add("▲ ▼  move it");
            out.add("OK  leave it here");
            out.add("BACK  put it back");
            return out;
        }
        if (hasChannels) {
            out.add("OK  watch");
            out.add(canMove ? "Hold OK  move it, or change its groups" : "Hold OK  options");
        }
        out.add("▲ at the top  choose, sort or edit the group");
        out.add("◀  show the menu");
        return out;
    }

    private void updateHints() {
        List<String> lines = hintLines(moving != null, moveRow(group == null ? null : group.sort, channels.size(), null) != null,
                !channels.isEmpty());
        String sig = String.join("\n", lines);
        if (sig.equals(hintsSig)) return;
        hintsSig = sig;
        hints.removeAllViews();
        for (String line : lines) {
            TextView t = Ui.keys(this, line, 15, Ui.MUTED, false);
            t.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 5));
            hints.addView(t);
        }
    }

    // ---------------- moving a channel in a Custom group ----------------

    /** "Move up or down" for the Hold OK menu: only in a Custom group with something to move past. */
    static Sheet.Row moveRow(String sort, int count, Runnable move) {
        if (count < 2 || !GroupSort.OWN.equals(sort)) return null;
        return new Sheet.Row("↕  Move up or down", null, move, false);
    }

    /** One step up (-1) or down (+1), staying in the list. */
    static int stepTo(int at, int step, int count) {
        int to = at + step;
        return to < 0 || to >= count ? at : to;
    }

    /**
     * The channel whose place a moved one takes: the one that was in its new slot before. With a service filter on, the
     * hidden channels keep their places. Null when it ended where it started.
     */
    static Channel moveTarget(List<Channel> before, List<Channel> now, Channel c) {
        int to = now.indexOf(c);
        return to < 0 || to >= before.size() || to == before.indexOf(c) ? null : before.get(to);
    }

    private void channelMenu(int position) {
        if (position < 0 || position >= channels.size()) return;
        Channel c = channels.get(position);
        Ui.channelSheet(this, store, c, () -> reload(false),
                moveRow(group == null ? null : group.sort, channels.size(), () -> startMove(c)), new Sheet.Row[0]);
    }

    private void startMove(Channel c) {
        int at = channels.indexOf(c);
        if (at < 0 || group == null) return;
        moving = c;
        beforeMove = new ArrayList<>(channels);
        ok.reset();
        back.reset();
        refreshSkipped = false;
        list.requestFocus();
        if (list.getSelectedItemPosition() != at) list.setSelection(at);
        ((Rows) list.getAdapter()).notifyDataSetChanged();
        updateHints();
    }

    /** Keys while moving: ▲ ▼ move the row, OK leaves it there, BACK puts it back; ◀ ▶ and Menu wait. */
    private boolean moveKey(KeyEvent e) {
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) step(e.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (ok.released(e)) finishMove(true); // not on the release of the press that chose Move
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                if (back.released(e)) finishMove(false);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MENU:
                return true;
            default:
                return false;
        }
    }

    private void step(int direction) {
        int at = channels.indexOf(moving);
        int to = stepTo(at, direction, channels.size());
        if (to == at) return;
        Store.moveItem(channels, at, to);
        ((Rows) list.getAdapter()).notifyDataSetChanged();
        selectInPlace(to, direction);
    }

    private void finishMove(boolean keep) {
        Channel c = moving;
        List<Channel> before = beforeMove;
        moving = null;
        beforeMove = null;
        ok.reset();
        back.reset();
        if (c == null || before == null) return;
        boolean reread = refreshSkipped;
        refreshSkipped = false;
        if (keep) {
            Channel target = moveTarget(before, channels, c);
            if (target != null && group != null) {
                store.moveGroupMember(group.name, c, target);
                reread = true; // saved, or refused (the group changed meanwhile): either way show what's stored
            }
        } else {
            channels.clear();
            channels.addAll(before);
        }
        ((Rows) list.getAdapter()).notifyDataSetChanged();
        selectInPlace(channels.indexOf(c), 0);
        updateHints();
        // Left where it started with nothing changed meanwhile: nothing to read again.
        if (reread && group != null) select(group.name, false);
    }

    /**
     * Highlights row {@code to} at the highlighted row's place on screen, moved {@code rows} rows (setSelection alone
     * scrolls the highlighted row to the top on a TV).
     */
    private void selectInPlace(int to, int rows) {
        View v = list.getSelectedView();
        if (to < 0) return;
        if (v == null) {
            list.setSelection(to);
            return;
        }
        list.setSelectionFromTop(to, rowTop(v.getTop(), rows, v.getHeight() + list.getDividerHeight(),
                list.getPaddingTop(), list.getHeight() - list.getPaddingBottom() - v.getHeight()));
    }

    /** Where a row moved {@code rows} rows from {@code top} goes, kept between {@code min} and {@code max}. */
    static int rowTop(int top, int rows, int rowStep, int min, int max) {
        return Math.max(min, Math.min(top + rows * rowStep, Math.max(min, max)));
    }

    @Override protected void onPause() {
        if (moving != null) finishMove(false);
        super.onPause();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (Sheet.key(this, event)) return true;
        if (moving != null && moveKey(event)) return true;
        if (side.secondaryKey(event)) return true;
        // Keep vertical navigation inside the page, even while a pill changes width.
        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN && bar.hasFocus()) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && !channels.isEmpty()) list.requestFocus(View.FOCUS_DOWN);
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU && list.hasFocus() && !channels.isEmpty()) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                int pos = list.getSelectedItemPosition();
                channelMenu(pos);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        images.shutdown();
        super.onDestroy();
    }
}

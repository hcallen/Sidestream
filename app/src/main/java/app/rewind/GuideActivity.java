package app.rewind;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The Guide: every stream the channels you follow have planned, on a time line, by day and soonest first; channels with
 * nothing planned aren't listed. OK watches the one that's on, or sets a reminder for one to come. A pill above the list says whether
 * streams that are on are listed, and switches that.
 */
public final class GuideActivity extends Activity implements Screens.Told {
    private static final int HEADING_DP = 34;
    private int timeWidth;
    private static final long TICK_MS = 30_000;

    private Store store;
    private SideBar side;
    private ChannelPage page;
    private ListView list;
    private LinearLayout bar;
    private final ImageLoader images = new ImageLoader();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Rows rows = new Rows();
    private List<Item> items = new ArrayList<>();
    private Service serviceFilter;
    private String barSig = "";
    /** Says whether streams that are on are listed; OK on it switches that. Null while no channel is followed. */
    private TextView livePill;
    private boolean checking;
    /** The last check got an answer: "nothing planned" can be believed. */
    private boolean reached;
    /** What the list was read from, and when it next changes by itself (a stream is over, or the day is). */
    private String readFrom = "";
    private int readChanges;
    private long readAt, changesAt;
    /** Who was followed at the last check. */
    private java.util.Set<String> asked = java.util.Collections.emptySet();

    /** A day's heading ({@code c} null), or one planned stream; {@code on}: it's live now; {@code late}: it should be. */
    static final class Item {
        final Channel c;
        final Planned.Stream s;
        final boolean on, reminder, late;
        final int day;

        Item(int day, Channel c, Planned.Stream s, boolean on, boolean reminder, boolean late) {
            this.late = late;
            this.reminder = reminder;
            this.day = day;
            this.c = c;
            this.s = s;
            this.on = on;
        }

        /** What it is called: as it says itself while it's on, else as it was planned; the streamer's name when nothing says. */
        String title() {
            return J.first(on ? c.liveTitle : s.title, s.title, c.name);
        }

        /** How it stands, at the end of its row; "" when there's nothing to say. A stream on early keeps its reminder till its time. */
        String state() {
            return (reminder ? Icons.BELL_HERE + " " : "") + (on ? I18n.t("LIVE") : late ? I18n.t("Late") : reminder ? I18n.t("Reminder set") : "");
        }

        /** Red while it's on, amber while it's late, else {@code otherwise}. */
        int color(int otherwise) {
            return on ? Ui.LIVE : late ? Ui.WAIT : otherwise;
        }

        /** The stream's own picture, or else the streamer's. */
        String picture() {
            return s.picture.isEmpty() ? c.avatar : s.picture;
        }

        String id() {
            return c == null ? "day" + day : Reminders.id(c, s.at);
        }

        /** Whether this is drawn the same as the other: then its row is left alone. */
        boolean looksLike(Item o) {
            return id().equals(o.id()) && day == o.day && on == o.on && reminder == o.reminder && late == o.late && (c == null || s.equals(o.s) && ChannelPage.sameFace(c, o.c) && title().equals(o.title()));
        }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Provider.init(this);
        Ui.fullScreenBg(this);
        store = new Store(this);
        page = new ChannelPage(this, "Schedule", "Loading the schedule…", images);
        list = page.list;
        bar = page.bar;
        page.empty.setFocusable(true); // with nothing listed, ◀ and Back still work from somewhere
        list.setDividerHeight(0); // the time line runs on from row to row: the space between the cards is the rows' own
        timeWidth = PlanRow.timeWidth(this);
        list.setSelector(PlanRow.selector(this, timeWidth));
        list.setDrawSelectorOnTop(true);
        list.setAdapter(rows);
        list.setOnItemClickListener((parent, row, position, id) -> press(items.get(position)));
        list.setOnItemLongClickListener((parent, row, position, id) -> {
            channelMenu(position);
            return true;
        });
        list.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View row, int position, long id) {
                showInfo();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        side = SideBar.secondary(this, () -> {
            Planned.askAgain();
            checking = true;
            LiveRefresh.run(this, java.util.Collections.emptyList(), this::checked);
        });
        setContentView(side.wrap(page.root));
        checking = true;
        reload(); // onResume asks for what's due
    }

    // ---------------- what's listed ----------------

    /** Remember what the filter removed so an empty Guide can explain why without reading all the schedules again. */
    static final class Schedule {
        final Map<Channel, List<Planned.Stream>> listed = new java.util.LinkedHashMap<>();
        boolean hidLive;

        void add(Channel c, List<Planned.Stream> streams, long hideAt) {
            if (hideAt > 0 && streams.removeIf(s -> s.at == hideAt)) hidLive = true;
            if (!streams.isEmpty()) listed.put(c, streams);
        }
    }

    private static Schedule planned(List<Store.Followed> follows, LiveState.Snapshot last, boolean hideLive, long now) {
        Schedule out = new Schedule();
        for (Channel c : Store.dropHidden(Ui.followedAlphabetical(follows, last == null ? new java.util.HashMap<>() : last.live))) {
            List<Planned.Stream> streams = Planned.streams(c, now);
            if (!streams.isEmpty()) out.add(c, streams, hideLive ? Planned.on(c) : 0);
        }
        return out;
    }

    private static List<Item> items(List<Channel> channels, Map<Channel, List<Planned.Stream>> planned, LiveState.Snapshot last, long now) {
        return items(channels, planned, Planned::on, Reminders::has, c -> last == null ? 0 : last.answeredAt(c), now);
    }

    /** Home's row: what the Guide lists, in its order: what's on, then what's still to begin. */
    static List<Item> forHome(List<Store.Followed> follows, boolean hideLive, long now) {
        LiveState.Snapshot last = LiveState.read();
        Map<Channel, List<Planned.Stream>> planned = planned(follows, last, hideLive, now).listed;
        return withoutDays(items(new ArrayList<>(planned.keySet()), planned, last, now));
    }

    static List<Item> withoutDays(List<Item> items) {
        List<Item> out = new ArrayList<>();
        for (Item i : items) if (i.c != null) out.add(i);
        return out;
    }

    /** Every planned stream of these channels, soonest first, under a heading for each day. One already going on is under today's. */
    static List<Item> items(List<Channel> channels, Map<Channel, List<Planned.Stream>> planned, java.util.function.ToLongFunction<Channel> on,
                            java.util.function.Predicate<String> reminder, java.util.function.ToLongFunction<Channel> checked, long now) {
        List<Item> all = new ArrayList<>();
        for (Channel c : channels) {
            long begun = on.applyAsLong(c);
            for (Planned.Stream s : planned.get(c))
                all.add(new Item(Math.max(0, Ui.days(now, s.at)), c, s, begun > 0 && s.at == begun, reminder.test(Reminders.id(c, s.at)), late(c, s, checked.applyAsLong(c))));
        }
        all.sort((a, b) -> a.s.at != b.s.at ? Long.compare(a.s.at, b.s.at) : a.c.name.compareToIgnoreCase(b.c.name));
        List<Item> out = new ArrayList<>();
        int day = -1;
        for (Item i : all) {
            if (i.day != day) out.add(new Item(day = i.day, null, null, false, false, false));
            out.add(i);
        }
        return out;
    }

    /** Some minutes' delay is usual, and the services take a moment to say someone went live. */
    static final long GRACE_MS = 5 * 60_000L;

    /** Whether a stream should have begun and hasn't: the channel was looked at since ({@code checked}; 0: no answer), and wasn't live. */
    static boolean late(Channel c, Planned.Stream s, long checked) {
        return !c.live && checked >= s.at + GRACE_MS;
    }

    /** When these change by themselves: the first stream to begin (OK does something else then) or to be over, or the next day. */
    static long changesAt(List<Item> items, long now, long nextDay) {
        long at = nextDay;
        for (Item i : items) {
            if (i.c == null) continue;
            if (i.s.at > now) at = Math.min(at, i.s.at);
            else if (i.s.over() > now) at = Math.min(at, i.s.over());
        }
        return at;
    }

    static boolean look(List<Item> a, List<Item> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).looksLike(b.get(i))) return false;
        return true;
    }

    /** Your choices the list is made from. */
    private String readFrom() {
        return store.guideHideLive() + "\n" + Screens.channels(store);
    }

    private void reload() {
        long now = System.currentTimeMillis();
        boolean hideLive = store.guideHideLive();
        readFrom = readFrom();
        readChanges = Planned.changes();
        readAt = now;
        List<Store.Followed> follows = Ui.shownFollowed(store);
        boolean followsAny = !follows.isEmpty();
        LiveState.Snapshot last = LiveState.read();
        Schedule schedule = planned(follows, last, hideLive, now);
        Map<Channel, List<Planned.Stream>> planned = schedule.listed;
        List<Service> services = new ArrayList<>();
        for (Channel c : planned.keySet()) if (!services.contains(c.service)) services.add(c.service);
        java.util.Collections.sort(services);
        if (serviceFilter != null && !services.contains(serviceFilter)) serviceFilter = null;
        List<Channel> shown = GroupActivity.filterService(new ArrayList<>(planned.keySet()), serviceFilter);
        List<Item> next = items(shown, planned, last, now);
        String none = !next.isEmpty() ? null : !followsAny ? SettingsActivity.followFirst() : I18n.t(checking ? "Loading the schedule…"
                : schedule.hidLive ? "Every stream planned is on now" : "None of the channels you follow has a stream planned");
        if (none != null && followsAny && !checking && !reached) none = Ui.couldntReach(null);
        if (none != null) page.empty(none); // the highlight moves to the message before the list lets go of it
        show(next);
        if (none == null) page.empty(null);
        changesAt = changesAt(items, now, Ui.nextDay(now));
        Ui.setText(page.count, shown.isEmpty() ? "" : I18n.channels(shown.size()));
        pills(services, followsAny, hideLive);
        if (getCurrentFocus() == null) focusPage();
        showInfo();
    }

    /** Lists these, with the highlight on the same stream, or else at the same place. */
    private void show(List<Item> next) {
        List<Item> was = items;
        Item highlighted = selected();
        int at = list.getSelectedItemPosition();
        items = next; // the channels' newest details, even when they look the same
        if (look(was, next)) return;
        rows.notifyDataSetChanged();
        if (next.isEmpty()) return;
        int to = place(next, highlighted, at, checking);
        if (to == 1) toTop(to);
        else page.selectInPlace(to, 0);
    }

    /**
     * Where the highlight goes in a new list: to the same stream, or else the same place. At the top it stays at the
     * top while the schedules come in one after another, instead of being carried down the list.
     */
    static int place(List<Item> next, Item highlighted, int at, boolean loading) {
        if (highlighted == null || loading && at == 1) return 1;
        int to = at(next, highlighted.id());
        if (to < 0) to = Math.min(Math.max(1, at), next.size() - 1);
        return next.get(to).c == null ? to + 1 : to; // a day is never empty: its first stream
    }

    static int at(List<Item> items, String id) {
        for (int i = 0; i < items.size(); i++) if (items.get(i).id().equals(id)) return i;
        return -1;
    }

    private Item selected() {
        int at = list.getSelectedItemPosition();
        Item i = at >= 0 && at < items.size() ? items.get(at) : null;
        return i == null || i.c == null ? null : i;
    }

    /** The live pill's tag: the highlight goes back to it when the bar is built again around it. */
    private static final String LIVE_PILL = "live";

    /** What the live pill says: how it is now. OK gives the other. */
    static String liveLabel(boolean hidden) {
        return hidden ? "Live streams: hidden" : "Live streams: shown";
    }

    /** Which pills the bar holds: built again only when this changes. What the live pill says isn't in it: that's set in place. */
    static String barSig(List<Service> services, Service filter, boolean follows) {
        return (services.size() < 2 ? "" : services + "|" + filter) + (follows ? "|live" : "");
    }

    private void pills(List<Service> services, boolean follows, boolean hideLive) {
        String sig = barSig(services, serviceFilter, follows);
        if (sig.equals(barSig)) {
            liveLook(hideLive);
            return;
        }
        barSig = sig;
        FocusHold.take(bar); // the highlight on the pill waits on the bar, not on the menu
        bar.removeAllViews();
        livePill = null;
        if (services.size() > 1) {
            TextView pill = GroupBar.servicePill(this, serviceFilter, null);
            pill.setOnClickListener(v -> Ui.serviceSheet(this, v, services, serviceFilter, s -> {
                serviceFilter = s;
                reload();
            }));
            bar.addView(pill);
        }
        if (follows) {
            livePill = GroupBar.action(this, Icons.LIVE, I18n.t(liveLabel(hideLive)), !hideLive, v -> {
                store.setGuideHideLive(!store.guideHideLive());
                reload();
            });
            livePill.setTag(LIVE_PILL);
            bar.addView(livePill);
        }
        FocusHold.give(bar);
        FocusHold.release(bar, this::focusPage); // no pill now
        Sheet.returnTo(this, bar, bar.getChildAt(0));
    }

    /** The live pill as the choice is now: lit while live streams are listed. Nothing is set when it already says so. */
    private void liveLook(boolean hideLive) {
        if (livePill != null) CompactChip.action(livePill, I18n.t(liveLabel(hideLive)), !hideLive);
    }

    private void focusPage() {
        if (!items.isEmpty()) list.requestFocus();
        else if (bar.getChildCount() > 0) bar.getChildAt(0).requestFocus();
        else page.empty.requestFocus();
    }

    // ---------------- keeping up ----------------

    /** Who's live, and the schedules that are due; the list follows as answers come in. A check still fresh is used as it is. */
    private void check() {
        checking = true;
        asked = store.followedKeys();
        io.execute(() -> {
            LiveState.Result r = LiveState.check(store.allFollowed(), null, LiveState.freshMs(), 0, null);
            if (!r.interrupted) App.MAIN.post(() -> checked(r));
        });
    }

    /** Who's live is known; the schedules asked about with it may still be answering. Main thread. */
    private void checked(LiveState.Result r) {
        catchUp();
        Planned.whenAsked(() -> App.MAIN.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            checking = false;
            reached = r.answered;
            if (items.isEmpty()) reload(); // the message says what was found
            else catchUp();
        }));
    }

    /** Reads the list again only when something it shows may have changed. */
    private void catchUp() {
        if (isFinishing() || isDestroyed()) return;
        if (readChanges != Planned.changes() || bellsChanged(items, Reminders::has) || System.currentTimeMillis() >= changesAt || LiveState.newerThan(readAt) != null) reload();
    }

    /** A reminder shown has gone off since (or one not shown was set). */
    static boolean bellsChanged(List<Item> items, java.util.function.Predicate<String> reminder) {
        for (Item i : items) if (i.c != null && i.reminder != reminder.test(i.id())) return true;
        return false;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            catchUp();
            showInfo(); // the time left till it starts
            App.MAIN.postDelayed(this, untilTick());
        }
    };

    /** The next look: at the moment the list changes by itself, or in half a minute for what the live checks found. */
    private long untilTick() {
        return Math.max(250, Math.min(TICK_MS, changesAt - System.currentTimeMillis()));
    }

    /** Also back from a stream: who's live is asked again when the last check is old. */
    @Override protected void onResume() {
        super.onResume();
        readAgain();
        check();
        App.MAIN.postDelayed(tick, untilTick());
    }

    @Override protected void onPause() {
        App.MAIN.removeCallbacks(tick);
        page.unsay();
        super.onPause();
    }

    @Override public void savedChanged() {
        readAgain();
        checkNew();
    }

    /** Someone followed since the last check: their schedule isn't known yet. */
    void checkNew() {
        if (!asked.containsAll(store.followedKeys())) check();
    }

    private void readAgain() {
        if (!readFrom.equals(readFrom())) reload();
        else catchUp();
    }

    // ---------------- rows ----------------

    private final class Rows extends BaseAdapter {
        public int getCount() { return items.size(); }
        public Item getItem(int i) { return items.get(i); }
        public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return getItem(i).c == null ? 0 : 1; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return getItem(i).c != null; }

        public View getView(int i, View recycled, ViewGroup parent) {
            Item item = getItem(i);
            if (item.c != null) {
                PlanRow row = recycled == null ? new PlanRow(GuideActivity.this, page, timeWidth) : (PlanRow) recycled;
                row.bind(item);
                return row;
            }
            TextView day = (TextView) recycled;
            if (day == null) {
                day = Ui.rawText(GuideActivity.this, "", Sp.TEXT, Ui.TEXT, true);
                day.setGravity(Gravity.CENTER_VERTICAL);
                day.setPadding(Ui.dp(GuideActivity.this, 10), 0, 0, 0);
                day.setLayoutParams(new AbsListView.LayoutParams(-1, Ui.dp(GuideActivity.this, HEADING_DP)));
            }
            Ui.setText(day, Ui.dayName(getItem(i + 1).s.at, item.day));
            return day;
        }
    }

    private void showInfo() {
        Item i = selected();
        if (i == null) {
            page.noInfo();
        } else {
            String when = Icons.PLANNED_HERE + " " + Ui.plannedAt(i.s.at) + (i.s.end > 0 ? "–" + Ui.time(i.s.end) : "")
                    + (i.late ? " · " + I18n.f("%s late", Stats.time(System.currentTimeMillis() - i.s.at)) : "");
            long now = System.currentTimeMillis();
            String picture = i.on && !i.c.thumbUrl().isEmpty() ? i.c.thumbUrl() : i.picture();
            page.info(i.c, picture, i.on ? Ui.liveLine(i.c) : when, i.color(Ui.MUTED), i.title().equals(i.c.name) ? "" : i.title(),
                    i.on ? when : Ui.join(startsIn(i.s.at - now), i.s.category, i.reminder ? Icons.BELL_HERE + " " + I18n.t("Reminder set") : ""));
        }
        page.hints(hintLines(i == null ? 0 : action(i, System.currentTimeMillis()), i != null && i.reminder,
                i != null && items.get(items.size() - 1).day != items.get(0).day));
    }

    /** "Starts in 1 h 5 m", for one within a day; "" for one that's begun or is further off. */
    static String startsIn(long ms) {
        long min = (ms + 59_999) / 60_000; // the minute it is in counts
        return ms <= 0 || min >= 24 * 60 ? "" : I18n.f("Starts in %s", Stats.time(min * 60_000));
    }

    static final int WATCH = 1, REMIND = 2, OPEN = 3;

    /** What OK does: watches a stream that's on, reminds of one to come, and opens the channel of one that's late. */
    static int action(Item i, long now) {
        return i.on ? WATCH : i.s.at > now ? REMIND : OPEN;
    }

    /** The keys worth saying, one per line: that OK watches or opens isn't (owner, 2026-12-31). */
    static List<String> hintLines(int action, boolean reminder, boolean moreDays) {
        List<String> out = new ArrayList<>();
        if (action == REMIND) out.add(reminder ? "OK  remove the reminder" : "OK  remind me");
        if (action != 0) out.add("Hold OK  options");
        if (moreDays) out.add("Hold ▲ ▼  jump by date");
        return out;
    }

    // ---------------- keys ----------------

    private void press(Item i) {
        switch (action(i, System.currentTimeMillis())) {
            case WATCH:
                Ui.openLive(this, i.c, store);
                return;
            case REMIND:
                boolean on = remind(this, i);
                Item now = new Item(i.day, i.c, i.s, i.on, on, i.late);
                items.set(items.indexOf(i), now);
                View row = list.getSelectedView();
                if (row instanceof PlanRow) ((PlanRow) row).bind(now);
                showInfo();
                return;
            default:
                ChannelActivity.open(this, i.c);
        }
    }

    /** Sets its reminder, or takes it off again; whether it's set now. */
    static boolean remind(Activity a, Item i) {
        boolean on = Reminders.toggle(i.id());
        Ui.notice(a, I18n.t(on ? "Reminder set" : "Reminder removed"));
        return on;
    }

    private void channelMenu(int position) {
        if (position < 0 || position >= items.size() || items.get(position).c == null) return;
        Ui.channelSheet(this, store, items.get(position).c, this::savedChanged);
    }

    /** The stream {@code dir} (1: down, -1: up) from this row, past a day's heading; -1 when there's none. */
    static int step(List<Item> items, int from, int dir) {
        int to = from + dir;
        while (to >= 0 && to < items.size() && items.get(to).c == null) to += dir;
        return to >= 0 && to < items.size() ? to : -1;
    }

    /** The first stream of the next day listed after this row's; -1 on the last. */
    static int nextDay(List<Item> items, int from) {
        for (int i = Math.max(0, from); i < items.size() - 1; i++) if (items.get(i).c == null) return i + 1;
        return -1;
    }

    /**
     * Where a held ▲ or ▼ goes from this row: the next day's first stream (on the last day, its last stream), or the
     * start of this day and then of the one before.
     */
    static int dayJump(List<Item> items, int from, int dir) {
        if (dir > 0) {
            int next = nextDay(items, from);
            return next > 0 ? next : items.size() - 1;
        }
        int first = from;
        while (first > 1 && items.get(first - 1).c != null) first--;
        if (first < from || first <= 1) return first;
        first -= 2; // past this day's heading: the last stream of the day before
        while (first > 1 && items.get(first - 1).c != null) first--;
        return first;
    }

    /** A held key goes on by a day this often: slow enough to read the dates going by. */
    private static final long DAY_EVERY_MS = 600;
    private long jumpedAt;
    static final int WAIT = 0, BY_STREAM = 1, BY_DAY = 2;

    /** What a ▲ or ▼ does: {@code repeats} as it's held, {@code sinceJump} since the last day gone by. */
    static int held(int repeats, long sinceJump) {
        return repeats == 0 ? BY_STREAM : sinceJump < DAY_EVERY_MS ? WAIT : BY_DAY;
    }

    /** ▲ or ▼: by one stream; held down, by a day at a time. */
    private void upOrDown(int dir, KeyEvent e) {
        int does = held(e.getRepeatCount(), e.getEventTime() - jumpedAt);
        if (does == BY_STREAM) {
            jumpedAt = 0;
            move(dir);
        }
        if (does != BY_DAY) return;
        jumpedAt = e.getEventTime();
        int from = list.getSelectedItemPosition(), to = from < 0 ? -1 : dayJump(items, from, dir);
        if (to > 0) toDay(to);
    }

    private void move(int dir) {
        int from = list.getSelectedItemPosition(), to = step(items, from, dir);
        View v = list.getSelectedView();
        if (to < 0) {
            if (dir < 0 && bar.getChildCount() > 0) bar.getChildAt(0).requestFocus();
            return;
        }
        if (v == null) {
            toTop(to);
            return;
        }
        int gap = list.getDividerHeight(), headings = (Math.abs(to - from) - 1) * (Ui.dp(this, HEADING_DP) + gap);
        list.setSelectionFromTop(to, ChannelPage.rowTop(v.getTop() + dir * headings, dir, v.getHeight() + gap, above(to), page.lowest(v)));
    }

    /** The room a row leaves above it: for its day's heading, when it's the day's first. */
    private int above(int row) {
        return row > 0 && items.get(row - 1).c == null ? Ui.dp(this, HEADING_DP) + list.getDividerHeight() : 0;
    }

    /** A jump to another day: its date shows over the list. */
    private void toDay(int row) {
        if (row != list.getSelectedItemPosition()) toTop(row);
        page.say(Ui.dayAndDate(items.get(row).s.at, items.get(row).day));
    }

    private void toTop(int row) {
        list.setSelectionFromTop(row, above(row));
    }

    private final Press.OnTile rowKeys = new Press.OnTile();

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (Sheet.key(this, e)) return true;
        if (side.secondaryKey(e)) return true;
        int key = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (key == KeyEvent.KEYCODE_DPAD_DOWN && bar.hasFocus()) {
            if (down && !items.isEmpty()) list.requestFocus();
            return true;
        }
        if (list.hasFocus() && !items.isEmpty()) {
            switch (key) {
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (down) upOrDown(key == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1, e);
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    int next = down ? nextDay(items, list.getSelectedItemPosition()) : -1;
                    if (next > 0) toDay(next);
                    return true;
                default:
            }
        }
        if (rowKeys.key(this, e)) return true; // OK, hold OK and Menu on a row
        return super.dispatchKeyEvent(e);
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        images.shutdown();
        super.onDestroy();
    }
}

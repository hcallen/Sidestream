package app.rewind;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/**
 * Chat stats, counted in the background while a stream's chat runs (Settings → Chat → Collect chat stats) and
 * shown in a panel over the video, like Stream health. Live: since chat started here. Past streams: the chat
 * replay as it plays and, for Kick, the whole stream, estimated up front from evenly spaced samples (kept on disk).
 */
final class ChatStats implements Support.Counter {
    /** What a chatter's badges say: Twitch and Kick; YouTube members; Rumble followers, verified and Locals supporters. */
    static final int SUB = 1, MOD = 2, VIP = 4, OG = 8, FOUNDER = 16, GIFTER = 32, MEMBER = 64, FOLLOWER = 128, VERIFIED = 256, SUPPORTER = 512;
    /** In place of roles: a line that shows in chat but isn't counted (a Twitch cheer is support, not chat). */
    static final int NOT_COUNTED = -1;
    private static final String[] ROLE_NAMES = {"Subscribers", "Moderators", "VIPs", "OG", "Founders", "Sub gifters",
            "Members", "Followers", "Verified", "Locals supporters"};
    /** …as saved files name them, and the role each of those names is (made once: a saved session has them for every chatter). */
    private static final String[] ROLE_KEYS = new String[ROLE_NAMES.length];
    private static final Map<String, Integer> ROLE_OF = new HashMap<>();

    static {
        for (int i = 0; i < ROLE_NAMES.length; i++) ROLE_OF.put(ROLE_KEYS[i] = key(ROLE_NAMES[i]), 1 << i);
    }
    /** Each service's support, in the order shown (Twitch's has its own fields). */
    private static final String[] YOUTUBE_SUPPORT = {"Super Chats", "Super Stickers", "Memberships", "Gifted memberships"},
            RUMBLE_SUPPORT = {"Rants"}, ODYSEE_SUPPORT = {"Tips"};
    /**
     * A busy chat over hours: past this many chatters, new names still count as messages, and Chatters shows the
     * number with a "+" ("50,000+"). Each name kept takes about 170 bytes, so a stream holds 9 MB at the most and
     * four of them stay within what a Fire TV Stick has.
     */
    static final int MAX_CHATTERS = 50_000;
    private static final int MAX_EMOTES = 20_000;
    /**
     * Every chatter, emote and minute (the history entry's detail file) is written with a session's first checkpoint,
     * then this often, when the app goes to the background and when the session ends; the checkpoints in between save
     * only the counts shown.
     */
    static final long DETAIL_EVERY_MS = 15 * 60_000L;
    /**
     * A checkpoint comes this long after something new is counted (none while nothing is): each one writes the whole
     * history list. Nothing waits on them to be kept: the session's end and the app going to the background save at once.
     */
    static final long CHECKPOINT_MS = 5 * 60_000L;

    /** Whether a save writes the detail too ({@code lastDetailAt}: when it last did, 0 for never). */
    static boolean detailDue(boolean ending, long lastDetailAt, long now) {
        return ending || lastDetailAt == 0 || now - lastDetailAt >= DETAIL_EVERY_MS;
    }

    /** "1,234" chatters; with a "+" once more have chatted than are kept by name; {@code zero} for none. */
    static String chatters(int counted, boolean more, String zero) {
        return counted == 0 ? zero : Support.num(counted) + (more ? "+" : "");
    }
    /** A chat's first few seconds can be earlier messages it shows on joining: not counted in the pace. */
    private static final long BACKLOG_MS = 5000;
    private static final long TICK_MS = 2000, VIEWERS_MS = 120_000;

    static final class Who {
        final String name;
        int n, roles;

        Who(String name) {
            this.name = name;
        }
    }

    private final Activity a;
    private final Store store;
    private final ExecutorService io;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinearLayout panel;
    private final InfoPanel view;
    private final StreamHealth health;

    // ---- counted (any thread: guarded by this) ----
    private Service service;
    private boolean replay;
    private long began, messages, subs, gifts, bits, kicks, raids, raidViewers;
    /** Of {@link #subs}: renewals; and subs from saved sessions that didn't tell new from renewed. */
    private long resubs, unsplitSubs;
    private long timeouts, bans, deleted, cleared;
    private Who leader;
    /** More people have chatted than {@link #MAX_CHATTERS}: those past it aren't kept by name. */
    private boolean chattersFull;
    /** When the detail was last saved (uptime; 0: not in this session). */
    private long detailAt;
    /** The last save had only the counts: chatters, emotes and roles counted since {@link #detailAt} aren't saved yet. */
    private boolean detailOwed;
    private final PaidChat paidChat = new PaidChat();
    /** Super Stickers' amounts (Super Chats' are in paidChat, which also keeps the ids seen for both). */
    private final PaidChat paidStickers = new PaidChat();
    // Not final: a session's end hands them over to be saved, and new ones take their place (see handOver).
    private Map<String, Who> chatters = new HashMap<>();
    private Map<String, int[]> emotes = new HashMap<>();
    /** Each emote's picture. */
    private Map<String, String> emoteUrl = new HashMap<>();
    /** How many chatters have each role (kept as they come, so showing them never walks every chatter). */
    private final int[] roleCount = new int[ROLE_NAMES.length];
    /** Messages per second over the last minute (live: uptime; replay: the stream's own time). */
    private final int[] perSec = new int[60];
    private long paceSec = -1, paceFrom;
    private int peak;
    /** Replay: how much of the stream's time the counted chat covers, and the newest message's time. */
    private long covered, lastAt;
    /** The newest message came with its send time in the stream (else times are the clock's). */
    private boolean streamTime;

    // ---- shown (main thread) ----
    private Channel channel;
    private long viewersAt, triedStart;
    private String triedVideo = "";
    private boolean checkpointPending;

    // Independent of panel visibility. Idle chats schedule no work.
    private final Runnable checkpoint = () -> {
        synchronized (this) {
            checkpointPending = false;
            retryLive();
            save(false, false);
        }
    };
    private Whole whole;
    private static final ReplayJobs<Whole> jobs = new ReplayJobs<>();
    private Runnable cancelCrunch;
    private boolean crunching;
    /** The past stream being counted, where its chat is read, and whether counting it has begun (not while the setting is off). */
    private Video crunchFor;
    private ChatSource crunchFrom;
    private boolean pastBegun;
    /** The screen is away (Home, or another screen over this one): the panel isn't drawn. */
    private boolean away;
    /** This view's chat is running (only then is the panel shown: in multi-view, the pane with chat). */
    private boolean active;

    /** Told when the stream's viewers or start were asked for again: its bar says them too. */
    private final Runnable factsChanged;

    ChatStats(Activity a, Store store, ExecutorService io, StreamHealth health, Runnable factsChanged) {
        this.factsChanged = factsChanged;
        this.a = a;
        this.store = store;
        this.io = io;
        this.health = health;
        panel = health.extraPanel();
        view = new InfoPanel(panel, this::picture, () -> health.roomPx(store.chatStatsPosition()));
        out = view;
        health.onShown = () -> { // its stream highlighted again (multi-view): counting on screen goes on
            main.removeCallbacks(tick);
            if (shown()) tick.run();
        };
        // Switched on or off elsewhere (Settings, the phone & computer page): the panel follows at once.
        a.getSharedPreferences("settings", Activity.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(prefs);
    }

    /**
     * The app went to the background (where Android may close it; its screen tells, see {@link App.Background}): a
     * checkpoint that's waiting is made now, with everything (the detail too), as it is when the last one saved only the
     * counts; else nothing new was counted.
     */
    void flush() {
        main.removeCallbacks(checkpoint);
        synchronized (this) {
            if (!checkpointPending && !detailOwed) return;
            checkpointPending = false;
            save(false, true);
        }
    }

    private final java.util.EnumSet<ChatMetric> visible = java.util.EnumSet.noneOf(ChatMetric.class);

    private void readMetrics() {
        visible.clear();
        for (ChatMetric metric : ChatMetric.values()) {
            if (metric.availableDuring(service, replay) && store.chatMetricShown(service, metric)) visible.add(metric);
        }
    }

    private final Runnable refreshMetrics = () -> {
        readMetrics();
        sync();
        render();
    };

    private boolean display(ChatMetric metric) {
        return saving ? metric.availableDuring(service, replay) : visible.contains(metric);
    }

    /** Counting or the panel was switched on or off: a hidden chat is read only while the panel is on. */
    Runnable onSwitched;

    /** Held here: preferences keep listeners only weakly. */
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener prefs = (sp, key) -> {
        if ("chatStats".equals(key) || "chatStatsShown".equals(key)) main.post(() -> {
            clock();
            beginPast(); // a past stream opened with counting off: it's saved, and carried on, like the others
            sync();
            if (onSwitched != null) onSwitched.run();
        });
        else if (key != null && key.startsWith(ChatMetric.PREFIX)) {
            main.removeCallbacks(refreshMetrics);
            main.post(refreshMetrics);
        }
    };

    /** Whether chat is being counted (the setting). */
    boolean on() {
        return store.chatStats();
    }

    /** On screen: its panel is on, and its stream's panels show (with several streams, only the highlighted one's). */
    boolean shown() {
        return panel.getVisibility() == View.VISIBLE && health.panelsShown();
    }

    /** Bind to the selected player, independent of the service selected in Settings. */
    Sheet.Row row(Service source, boolean past, Runnable back, Runnable startCounting) {
        return new Sheet.Row("📈  Chat stats", !on() ? "Off" : shown() ? "Shown" : "Hidden",
                () -> menu(source, past, back, startCounting), false).opens();
    }

    private Sheet menu(Service source, boolean past, Runnable back, Runnable startCounting) {
        return Sheet.show(a, "Chat stats", rows -> {
            if (on()) rows.add(new Sheet.Row("Show chat stats", store.chatStatsShown() ? "On" : "Off", () -> {
                store.setChatStatsShown(!store.chatStatsShown());
                sync();
            }, true));
            rows.add(new Sheet.Row("Collect chat stats", on() ? "On" : "Off", () -> {
                store.setChatStats(!on());
                if (on() && active && service == source) startCounting.run();
                sync();
            }, true));
            if (!on()) return;
            if (store.chatStatsShown()) rows.add(StreamHealth.cornerRow(a, "Chat stats position",
                    store.chatStatsPosition(), store::setChatStatsPosition,
                    () -> menu(source, past, back, startCounting).focusRow("📍")));
            // The stats to display: one switch per row for every service, in Settings' groups.
            ChatMetric.grouped(metric -> metric.availableDuring(source, past), title -> rows.add(Sheet.Row.heading(title)), metric -> {
                boolean enabled = store.chatMetricShown(source, metric);
                rows.add(new Sheet.Row(metric.settingLabel(source), enabled ? "On" : "Off",
                        () -> store.setChatMetricShown(metric, !enabled), true));
            });
        }).onBack(back);
    }

    /** Shows or hides the panel to match the settings (call after they may have changed). */
    void sync() {
        boolean want = active && on() && store.chatStatsShown() && !visible.isEmpty();
        if (want == (panel.getVisibility() == View.VISIBLE)) return;
        panel.setVisibility(want ? View.VISIBLE : View.GONE);
        main.removeCallbacks(tick);
        if (want) {
            viewersAt = 0;
            tick.run();
        }
    }

    /**
     * The live channel whose chat this counts (for how many are watching, and what's saved). One that's offline by now
     * isn't taken: it no longer says what stream was counted. Another broadcast of the same channel starts over.
     */
    synchronized void live(Channel c) {
        if (c != null && !c.live) return;
        if (!replay && c != null && channel != null && ChatStatsHistory.anotherBroadcast(channel, c)) reset(c.service, false);
        channel = c;
        if (!replay && c != null && c.liveStartedAt == 0 && c.liveVideoId.isEmpty()
                && on() && store.chatStatsKeep() > 0) refreshViewers();
        retryLive();
    }

    private void retryLive() {
        Channel c = channel;
        if (replay || c == null || stitchedId != 0 || !on() || store.chatStatsKeep() <= 0) return;
        String video = c.service == Service.TWITCH || c.service == Service.YOUTUBE ? c.liveVideoId : "";
        if (c.liveStartedAt == triedStart && video.equals(triedVideo)) return;
        triedStart = c.liveStartedAt;
        triedVideo = video;
        stitch(c.copy(), null);
    }

    private void endSession() {
        main.removeCallbacks(checkpoint);
        waiting = null; // not known yet whether they were counted before
        unsure = false;
        checkpointPending = false;
        save(true, false);
        sessionStart = 0;
    }

    /** A past stream: its replay is counted as it plays; Kick's whole stream is worked out up front. */
    void past(Video v, ChatSource src) {
        if (v == null) return;
        if (v != crunchFor) {
            crunchFor = v; // its views, even without a chat to work out up front
            crunchFrom = src;
            pastBegun = false;
        }
        beginPast();
    }

    /** Begins counting the past stream, once: when it opens, or when counting is switched on later. */
    private void beginPast() {
        final Video v = crunchFor;
        final ChatSource src = crunchFrom;
        if (v == null || pastBegun || !on()) return;
        pastBegun = true;
        stitch(null, v);
        if (src == null || !Hype.possible(v, src)) return;
        crunching = true;
        if (cancelCrunch != null) cancelCrunch.run();
        cancelCrunch = crunch(a, v, src, w -> {
            crunching = false;
            if (crunchFor == v) whole = w;
            render();
        });
    }

    /** The stream's screen went away: the panel's updates (and asking how many are watching) stop. Counting goes on. */
    void pause() {
        away = true;
        main.removeCallbacks(tick);
    }

    /** …and is back: up to date at once. */
    void resume() {
        if (!away) return;
        away = false;
        main.removeCallbacks(tick);
        tick.run();
    }

    /** Whether this view's chat runs (main thread). */
    void active(boolean on) {
        if (active == on) return;
        active = on;
        sync();
    }

    void stop() {
        if (cancelCrunch != null) cancelCrunch.run();
        synchronized (this) {
            endSession();
            messages = 0; // saved once
        }
        a.getSharedPreferences("settings", Activity.MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(prefs);
        active = false;
        onSwitched = null;
        main.removeCallbacks(refreshMetrics);
        main.removeCallbacks(tick);
        panel.setVisibility(View.GONE);
    }

    // ---------------- counting ----------------

    /** Starts over: another channel, or another stream. */
    synchronized void reset(Service s, boolean isReplay) {
        endSession();
        triedStart = 0;
        triedVideo = "";
        channel = null;
        if (cancelCrunch != null) cancelCrunch.run();
        crunchFor = null;
        crunchFrom = null;
        pastBegun = false;
        whole = null;
        crunching = false;
        service = s;
        replay = isReplay;
        began = SystemClock.uptimeMillis();
        leastLag = Long.MAX_VALUE;
        countAfresh();
        readMetrics();
        if (active) main.post(this::sync);
    }

    /** The history's {@link ChatStatsHistory#clearGeneration} when what's counted now began. */
    private long generation;

    /**
     * Saved chat stats were cleared while this chat was being counted: what was counted before goes as well, or the next
     * save would bring it back, earlier sessions too. From here it counts afresh, into a session of its own (caller
     * holds the lock). Not while lines wait for the history's answer: nothing is counted yet, and they come here after it.
     */
    private void sinceClear() {
        if (sessionStart != 0 && waiting == null && generation != ChatStatsHistory.clearGeneration) countAfresh();
    }

    /** Nothing counted, in a session that begins now. */
    private void countAfresh() {
        generation = ChatStatsHistory.clearGeneration;
        messages = subs = gifts = bits = kicks = raids = raidViewers = paidCents = resubs = unsplitSubs = 0;
        timeouts = bans = deleted = cleared = 0;
        support.clear();
        paidChat.clear();
        paidStickers.clear();
        leader = null;
        chattersFull = false;
        detailAt = 0;
        sessionStart = ChatStatsHistory.nextId();
        earlier = new JSONArray();
        earlierCounted = stitchedId = 0;
        watched = new Watched();
        repeat = false;
        minutes.clear();
        spanFrom = spanTo = 0;
        reading = new Clock();
        clock(); // still being read: another broadcast in the same chat
        Arrays.fill(subTier, 0);
        Arrays.fill(giftTier, 0);
        chatters.clear();
        emotes.clear();
        leadEmote = null;
        emoteUrl.clear();
        Arrays.fill(roleCount, 0);
        Arrays.fill(perSec, 0);
        paceSec = -1;
        peak = 0;
        streamTime = false;
        covered = lastAt = 0;
    }

    /**
     * A message. {@code at}: when it was sent, or 0 when that isn't known. A replay's says where in the stream it is; a
     * live one's puts it in its own minute when it comes late (read back after chat was away for a while).
     */
    @Override
    public void message(String user, int roles, long at) {
        if (user == null || user.isEmpty() || !on()) return;
        synchronized (this) {
            if (later(() -> message(user, roles, at))) return;
            repeat = false;
            if (!counts(at)) {
                repeat = true; // counted the last time this part was watched
                return;
            }
            if (sessionStart == 0) return;
            scheduleCheckpoint();
            messages++;
            String k = user.toLowerCase(Locale.ROOT);
            Who w = chatters.get(k);
            if (w == null && chatters.size() < MAX_CHATTERS) chatters.put(k, w = new Who(user));
            if (w == null) chattersFull = true;
            if (w != null) {
                w.n++;
                if (leader == null || w.n > leader.n) leader = w;
                addRoles(w, roles);
            }
            long minute = at > 0 ? at / 60_000 : replay ? -1 : System.currentTimeMillis() / 60_000; // a replay without send times: none
            if (minute >= 0) {
                int[] c = minutes.get(minute);
                if (c == null && minutes.size() < MAX_MINUTES) minutes.put(minute, c = new int[1]);
                if (c != null) c[0]++;
            }
            streamTime = replay && at > 0;
            if (streamTime) {
                spanFrom = spanFrom == 0 ? at : Math.min(spanFrom, at);
                spanTo = Math.max(spanTo, at);
            }
            long t = streamTime ? at : SystemClock.uptimeMillis();
            if (replay) { // a page's replay without send times (Twitch in multi-view) goes by the clock
                if (lastAt > 0 && t > lastAt && t - lastAt < 120_000) covered += t - lastAt;
                lastAt = t;
            }
            advance(t);
            // A late line belongs to when it was said: a few minutes' chat read back at once is no busy minute.
            long said = replay || at <= 0 ? t : t - late(SystemClock.elapsedRealtime() - at);
            if (paceSec - said / 1000 < 60 && (streamTime || t - began >= BACKLOG_MS)) perSec[(int) Math.floorMod(said / 1000, 60L)]++;
        }
    }

    /** Roles a chatter is seen with, counted the first time (caller holds the lock). */
    private void addRoles(Who w, int roles) {
        int fresh = roles & ~w.roles;
        for (int i = 0; fresh != 0 && i < roleCount.length; i++) if ((fresh & (1 << i)) != 0) roleCount[i]++;
        w.roles |= roles;
    }

    /** A live line this much later than the quickest ones is late: the chat lists are read in batches up to this far apart. */
    static final long LATE_MS = 15_000;
    /**
     * The least a live line's time was behind this device's own: the time since it started, which nothing sets and which
     * goes on while it sleeps (what was said meanwhile is read back late). The two clocks needn't agree, only keep pace.
     */
    private long leastLag = Long.MAX_VALUE;

    /** How late a live line {@code lag} behind this device's clock is, in ms; 0 for one that came as chat usually does. */
    private long late(long lag) {
        leastLag = Math.min(leastLag, lag);
        return lag - leastLag < LATE_MS ? 0 : lag - leastLag;
    }

    /** The emotes in a message (each counted once per message, so spam in one line doesn't count twice). */
    /** A part Top emote counts: a named picture someone sent (a support line's badge or Cheer gem is no emote). */
    static boolean isEmote(Emotes.Part p) {
        return !p.support && p.url != null && !p.url.isEmpty() && p.text != null && !p.text.trim().isEmpty();
    }

    @Override
    public void emotes(List<Emotes.Part> parts) {
        if (parts == null || !on()) return;
        synchronized (this) {
            if (later(() -> emotes(parts))) return;
            if (repeat) return;
            // Every use counts: the same emote three times in a message is three.
            for (Emotes.Part p : parts) {
                if (!isEmote(p)) continue;
                String name = p.text.trim();
                int[] n = emotes.get(name);
                if (n == null && emotes.size() < MAX_EMOTES) {
                    emotes.put(name, n = new int[1]);
                    emoteUrl.put(name, p.url);
                }
                if (n != null) n[0]++;
            }
        }
    }

    /** Something is about to be counted: it's saved a while from now. */
    private void scheduleCheckpoint() {
        sinceClear();
        if (!checkpointPending && sessionStart != 0 && store.chatStatsKeep() > 0)
            checkpointPending = main.postDelayed(checkpoint, CHECKPOINT_MS);
    }

    @Override
    public synchronized void bits(int n) {
        if (!on()) return;
        if (notNow(() -> bits(n))) return;
        if (n > 0) scheduleCheckpoint();
        if (n > 0) bits += n;
    }

    /** Kick's support, as it happens: {@code viewers} came along with a host. */
    synchronized void kick(KickSupport.Kind kind, long n, long viewers) {
        if (!on() || sessionStart == 0 || service != Service.KICK || replay) return;
        scheduleCheckpoint();
        switch (kind) {
            case SUB: subs += n; break;
            case RESUB:
                subs += n;
                resubs += n;
                break;
            case GIFT: gifts += n; break;
            case KICKS: kicks += n; break;
            default:
                raids += n;
                raidViewers += viewers;
        }
    }

    /** Support on YouTube, Rumble or Odysee, by its name in {@link #YOUTUBE_SUPPORT} … ; {@code cents}: what it cost in
     *  US dollars (a Rumble rant, an Odysee tip in dollars). */
    synchronized void support(String kind, long n, long cents) {
        if (sessionStart == 0) return;
        scheduleCheckpoint();
        long[] c = support.get(kind);
        if (c == null) support.put(kind, c = new long[1]);
        c[0] += Math.max(0, n);
        paidCents += Math.max(0, cents);
    }

    private final Map<String, long[]> support = new HashMap<>();
    private long paidCents;
    /** For stitching saved sessions together: when this one began (wall clock), messages per minute by when they were
     *  sent (epoch minute: live now, or a replay's own send times), and the part of the stream a replay covered. */
    private long sessionStart, spanFrom, spanTo;
    /** Earlier viewing sessions of this same stream, from the history, added in: their times, how long they counted,
     *  and the history entry they came from (this one takes its place when saved). */
    private JSONArray earlier = new JSONArray();
    private long earlierCounted, stitchedId;
    /** A replay's parts already counted, so watching them again doesn't count twice; and whether the last message was
     *  such a repeat (its emotes, counted next, are skipped too). */
    private Watched watched = new Watched();
    private boolean repeat;
    private Map<Long, int[]> minutes = new HashMap<>();
    private static final int MAX_MINUTES = 10_000;

    /** Whether what was said at {@code at} in the stream counts: not when that part of a replay was counted before (0: not known, it counts). */
    @Override
    public synchronized boolean counts(long at) {
        unsure = waiting != null;
        if (unsure) { // asked again once that's known (see notNow)
            askedAt = at;
            return true;
        }
        sinceClear(); // what was watched before counts again
        return !replay || at <= 0 || watched.first(at);
    }

    /** A replay jumps to another moment: what comes next is another part of it. */
    synchronized void jumped() {
        if (later(this::jumped)) return;
        lastAt = 0; // what was jumped over wasn't watched
        watched.jump();
    }

    /**
     * The parts of a past stream whose chat was counted: those of earlier sessions, and this one's (a jump ends one).
     * Where a line is, in ms: when it was sent, or (YouTube, whose start isn't known to the second) how far into the video.
     */
    static final class Watched {
        /** Lines can come a little out of order: spread out, they're counted as they show, a few seconds of video behind those just read. */
        static final long SLACK_MS = 10_000;
        /** This long without a line may be a jump nobody told of (one read before it, counted after): a part of its own. */
        static final long GAP_MS = 120_000;
        private final List<long[]> before = new ArrayList<>(), mine = new ArrayList<>();
        /** The part being watched (the last of {@link #mine}), or null before its first line. */
        private long[] now;

        /** Parts an earlier session counted. */
        void add(List<long[]> parts) {
            before.addAll(parts);
        }

        /** True for a line in a part not counted before (asked again about the same line, the same answer). */
        boolean first(long at) {
            if (now != null && (at < now[1] - SLACK_MS || at > now[1] + GAP_MS)) jump(); // gone elsewhere, without a word
            for (long[] p : before) if (at >= p[0] && at <= p[1]) return false;
            for (long[] p : mine) if (p != now && at >= p[0] && at <= p[1]) return false;
            if (now == null) mine.add(now = new long[]{at, at});
            else {
                now[0] = Math.min(now[0], at);
                now[1] = Math.max(now[1], at);
            }
            return true;
        }

        void jump() {
            now = null;
        }

        /** This session's first moment and its last. */
        long[] span() {
            long[] out = mine.get(0).clone();
            for (long[] p : mine) {
                out[0] = Math.min(out[0], p[0]);
                out[1] = Math.max(out[1], p[1]);
            }
            return out;
        }

        /** This session's own parts. */
        JSONArray json() {
            JSONArray out = new JSONArray();
            for (long[] p : mine) out.put(new JSONArray().put(p[0]).put(p[1]));
            return out;
        }

        /** The parts a saved session counted; one saved before they were kept apart says only from where to where. */
        static List<long[]> of(JSONObject session) {
            List<long[]> out = new ArrayList<>();
            JSONArray parts = session.optJSONArray("parts");
            for (int i = 0; parts != null && i < parts.length(); i++) {
                JSONArray p = parts.optJSONArray(i);
                if (p != null && p.optLong(0) > 0) out.add(new long[]{p.optLong(0), p.optLong(1)});
            }
            if (parts == null && session.optLong("spanFrom") > 0) out.add(new long[]{session.optLong("spanFrom"), session.optLong("spanTo")});
            return out;
        }
    }

    /** How long chat has been read: the time it wasn't (the screen away) doesn't count. */
    static final class Clock {
        private long total, since = -1;

        void run(boolean on, long now) {
            if (on == (since >= 0)) return;
            total = total(now);
            since = on ? now : -1;
        }

        long total(long now) {
            return since < 0 ? total : total + now - since;
        }
    }

    private Clock reading = new Clock();
    private boolean read;

    /** Live chat is being read from now on, or isn't. */
    synchronized void reading(boolean on) {
        read = on;
        clock();
    }

    /** The time counts while live chat is read and collecting is on (chat can show with it off). */
    private synchronized void clock() {
        reading.run(read && on(), SystemClock.uptimeMillis());
    }

    /**
     * A past stream's lines that came before the history said which parts were counted in earlier sessions: they're
     * counted right after, in order (null: nothing to wait for).
     */
    private List<Runnable> waiting;
    /** The moment last asked about while they wait: a page's notice or Bits come right after it. */
    private long askedAt;
    /** That question got a yes only because the history hadn't answered. */
    private boolean unsure;

    /**
     * Whether a notice or Bits aren't counted now (caller holds the lock): they wait while the history hasn't answered,
     * and what was asked about just before it answered is asked about again, now that it's known.
     */
    private boolean notNow(Runnable count) {
        final long at = askedAt;
        boolean asked = unsure;
        unsure = false;
        if (waiting == null) return asked && !counts(at);
        waiting.add(() -> {
            if (counts(at)) count.run();
        });
        return true;
    }

    /** Keeps this for when the history has answered (caller holds the lock); false when there's nothing to wait for. */
    private boolean later(Runnable count) {
        if (waiting == null) return false;
        waiting.add(count);
        return true;
    }

    /** The history answered ({@code found}: the earlier sessions, or null): they're added in, then what waited is counted. */
    private synchronized boolean answered(long session, long generation, JSONObject[] found, SavedChatters who) {
        if (sessionStart != session) return false; // another stream since
        boolean merged = false;
        if (found != null && generation == ChatStatsHistory.clearGeneration && stitchedId == 0) try { // (else already in)
            merge(found[0], found[1], who);
            merged = true;
        } catch (Exception e) {
            Crashes.warn("Chat stats: Earlier sessions not added", null);
        }
        List<Runnable> now = waiting;
        waiting = null;
        if (now != null) for (Runnable count : now) count.run();
        return merged;
    }

    /** How long live chat was counted, earlier sessions too. */
    private long countedLive() {
        return earlierCounted + reading.total(SystemClock.uptimeMillis());
    }

    /**
     * A line read off YouTube's chat page (live, or a past stream's replay): {u name, t author type, p parts
     * [[text, picture?]…], a Super Chat amount, k kind (sticker, member, gift; none for a message), x its own
     * message, g how many memberships were gifted}. {@code place}: a replay's, how far into the video in ms
     * (0: live, or not known).
     */
    synchronized void youTube(JSONObject m, long place) {
        if (m == null || !on() || sessionStart == 0 || service != Service.YOUTUBE || later(() -> youTube(m, place)) || !counts(place)) return;
        String user = LiveChat.youTubeName(m), type = J.str(m, "t"), kind = J.str(m, "k");
        int roles = "moderator".equals(type) ? MOD : "member".equals(type) ? MEMBER : 0;
        boolean paid = m.optBoolean("paid") || !J.str(m, "a").isEmpty();
        if ((paid || !kind.isEmpty()) && !paidChat.first(J.str(m, "id"))) return;
        if (kind.isEmpty()) {
            List<Emotes.Part> parts = LiveChat.youTubeParts(m); // read the same way as the line chat shows
            boolean said = false;
            for (Emotes.Part p : parts) said |= p.emote() || !p.text.trim().isEmpty();
            if (paid) {
                support("Super Chats", 1, 0);
                paidChat.add(J.str(m, "a"));
            }
            if (!said || user.isEmpty()) return; // a Super Chat with nothing said is support only
            message(user, roles, 0);
            emotes(parts);
            return;
        }
        if (kind.equals("sticker")) {
            support("Super Stickers", 1, 0);
            paidStickers.add(J.str(m, "a"));
        }
        else if (kind.equals("gift")) support("Gifted memberships", Math.max(1, m.optLong("g", 1)), 0);
        else support("Memberships", 1, 0);
        // Support shared with a message of its own counts as a message too.
        if (!J.str(m, "x").trim().isEmpty() && !user.isEmpty()) message(user, kind.equals("member") ? roles | MEMBER : roles, 0);
    }

    /** Rumble's badge names, and whether they follow the channel, as roles. */
    static int rumbleRoles(JSONArray badges, boolean follower) {
        int r = follower ? FOLLOWER : 0;
        for (int i = 0; badges != null && i < badges.length(); i++) {
            switch (badges.optString(i)) {
                case "moderator": r |= MOD; break;
                case "recurring_subscription": r |= SUB; break;
                case "locals_supporter": case "locals": r |= SUPPORTER; break;
                case "verified": r |= VERIFIED; break;
                default:
            }
        }
        return r;
    }

    /** Subs and gifted subs by tier: Prime, Tier 1, 2, 3 (Twitch's msg-param-sub-plan: Prime, 1000, 2000, 3000). */
    private final long[] subTier = new long[4], giftTier = new long[4];
    private static final String[] TIERS = {"Prime", "Tier 1", "Tier 2", "Tier 3"};

    /** The tier a sub counts under: Prime as Prime, read the same way chat names it; no or an unknown plan as Tier 1. */
    static int tier(String plan) {
        int t = Support.tier(plan);
        return t < 0 ? 1 : t;
    }

    /**
     * A sub given to someone, as Twitch's notices name it: by a viewer or anonymously. (A mass gift's own notice isn't:
     * a notice for each of its gifts follows it.)
     */
    static boolean gift(String kind) {
        return "subgift".equals(kind) || "anonsubgift".equals(kind);
    }

    /** A Twitch USERNOTICE: sub, resub, subgift, raid … ; {@code plan}: the sub's tier. */
    @Override
    public synchronized void notice(String kind, int viewers, String plan) {
        if (!on()) return;
        if (notNow(() -> notice(kind, viewers, plan))) return;
        scheduleCheckpoint();
        if ("sub".equals(kind) || "resub".equals(kind)) {
            subs++;
            if ("resub".equals(kind)) resubs++;
            subTier[tier(plan)]++;
        } else if (gift(kind)) {
            gifts++;
            giftTier[tier(plan)]++;
        }
        else if ("raid".equals(kind)) {
            raids++;
            raidViewers += Math.max(0, viewers);
        }
    }

    /** A moderator's action, by its label ("Timed out", "Banned", "Deleted by a moderator", "Chat cleared …"). */
    synchronized void removal(String label) {
        scheduleCheckpoint();
        if ("Timed out".equals(label)) timeouts++;
        else if ("Banned".equals(label)) bans++;
        else if ("Deleted by a moderator".equals(label)) deleted++;
        else cleared++;
    }

    /** Twitch's badges tag ("moderator/1,subscriber/12") as roles. */
    static int twitchRoles(String badges) {
        int r = 0;
        for (String b : badges.split(",")) {
            String k = b.indexOf('/') > 0 ? b.substring(0, b.indexOf('/')) : b;
            switch (k) {
                case "subscriber": r |= SUB; break;
                case "founder": r |= SUB | FOUNDER; break;
                case "moderator": r |= MOD; break;
                case "vip": r |= VIP; break;
                case "sub-gifter": case "sub-gift-leader": r |= GIFTER; break;
                default:
            }
        }
        return r;
    }

    /** A badge picture's name on Twitch's page ("1-Month Subscriber", "Moderator", "VIP", "Sub Gifter" …) as roles. */
    static int badgeRoles(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        int r = 0;
        if (n.contains("founder")) r |= SUB | FOUNDER;
        else if (n.contains("subscriber")) r |= SUB;
        if (n.contains("moderator")) r |= MOD;
        if (n.equals("vip") || n.startsWith("vip ")) r |= VIP;
        if (n.contains("gift")) r |= GIFTER;
        return r;
    }

    /** Kick's sender identity badges as roles. */
    static int kickRoles(JSONObject identity) {
        JSONArray bs = identity == null ? null : identity.optJSONArray("badges");
        int r = 0;
        for (int i = 0; bs != null && i < bs.length(); i++) {
            JSONObject b = bs.optJSONObject(i);
            switch (b == null ? "" : J.str(b, "type")) {
                case "subscriber": r |= SUB; break;
                case "founder": r |= FOUNDER; break;
                case "moderator": r |= MOD; break;
                case "vip": r |= VIP; break;
                case "og": r |= OG; break;
                case "sub_gifter": r |= GIFTER; break;
                default:
            }
        }
        return r;
    }

    /** Moves the last-minute window on to {@code ms}; the peak is the busiest full minute seen. */
    private void advance(long ms) {
        long s = ms / 1000;
        if (paceSec < 0 || s < paceSec - 30 || s > paceSec + 3600) { // the first message, or a seek
            Arrays.fill(perSec, 0);
            paceSec = paceFrom = s;
            return;
        }
        while (paceSec < s) {
            if (paceSec - paceFrom >= 60) peak = Math.max(peak, minute());
            paceSec++;
            perSec[(int) (paceSec % 60)] = 0;
        }
    }

    private int minute() {
        int n = 0;
        for (int x : perSec) n += x;
        return n;
    }

    /** Messages a minute now: the last minute, or what there is of it so far. */
    private int pace() {
        if (paceSec < 0) return 0;
        if (!streamTime) advance(SystemClock.uptimeMillis());
        long secs = Math.max(10, Math.min(60, paceSec - paceFrom + 1));
        int now = (int) (minute() * 60 / secs);
        if (paceSec - paceFrom >= 60) peak = Math.max(peak, now); // a full minute: the peak is never below it
        return now;
    }

    // ---------------- the panel ----------------

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (away || !shown() || a.isFinishing()) return;
            retryLive();
            refreshViewers();
            render();
            main.postDelayed(this, TICK_MS);
        }
    };

    private void refreshViewers() {
        final Channel c = channel;
        long now = SystemClock.uptimeMillis();
        if (replay || c == null || !c.live || (viewersAt != 0 && now - viewersAt < VIEWERS_MS)) return;
        viewersAt = now;
        if (c.recentTwitchLive()) return;
        try {
            io.execute(() -> {
                try {
                    Channel fresh = Provider.of(c.service).channel(c.id);
                    if (fresh.live) main.post(() -> {
                        if (channel != c) return;
                        if (fresh.viewers > 0) c.viewers = fresh.viewers;
                        if (c.liveStartedAt == 0 && c.liveVideoId.isEmpty()) {
                            c.liveStartedAt = fresh.liveStartedAt;
                            c.liveVideoId = fresh.liveVideoId;
                            retryLive();
                        }
                        factsChanged.run();
                    });
                } catch (Exception ignored) { // keeps the count it had
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    // ---- what the panel shows: rows in Stream health's look (InfoPanel) ----

    /** Where the rows go: the panel, or a copy being saved to the history. */
    private InfoPanel out;
    private boolean saving;

    private boolean compact() {
        return !saving && service != Service.TWITCH;
    }

    /**
     * The parts on one line (each kept whole by its own spaces): the panel widens to fit it as far as it can, and only
     * a line still too long wraps, between parts. The overlay's are spaced more tightly.
     */
    static String breakdown(List<String> values, boolean compact) {
        return String.join(compact ? " · " : "  ·  ", values);
    }

    static String roleShare(int index, String amount, boolean compact) {
        String name = ROLE_NAMES[index];
        if (compact) {
            switch (1 << index) {
                case SUB: name = "Subs"; break;
                case MOD: name = "Mods"; break;
                case GIFTER: name = "Gifters"; break;
                case SUPPORTER: name = "Locals"; break;
                default: break;
            }
        }
        return I18n.t(name) + (compact ? "\u00a0" : " ") + amount;
    }

    /**
     * A panel's items as saved rows (History & storage, the phone page), which show plain text: the title left out,
     * pictures taken out of the text, and a line left with nothing else dropped.
     */
    static JSONArray savedRows(List<String[]> items) throws org.json.JSONException {
        JSONArray rows = new JSONArray();
        for (String[] it : items) {
            if (InfoPanel.isTitle(it)) continue;
            if (InfoPanel.isSection(it)) rows.put(new JSONObject().put("section", InfoPanel.plain(it[1])).put("note", InfoPanel.plain(it[2])));
            else if (InfoPanel.isRow(it)) rows.put(new JSONObject().put("label", InfoPanel.plain(it[1])).put("value", InfoPanel.plain(it[2])));
            else if (!InfoPanel.plain(it[1]).trim().isEmpty()) rows.put(new JSONObject().put("line", InfoPanel.plain(it[1])));
        }
        return rows;
    }

    private void title(String text, String note) {
        out.title(text, note, 0);
        if (!saving) health.whoLine(out); // saved: the entry names the streamer itself
    }

    private void section(String text, String note) {
        out.section(text, note);
    }

    private void line(String text) {
        out.line(text);
    }

    private void row(ChatMetric metric, String value) {
        if (display(metric)) out.row(metric.label, value);
    }

    private void row(ChatMetric metric, String value, String picture) {
        if (display(metric)) out.row(metric.label, value, picture);
    }

    private void render() {
        if (!shown()) return;
        synchronized (this) {
            out = view;
            view.begin();
            if (replay) pastRows();
            else liveRows();
        }
        view.end(health.small(), compact());
    }

    /** Which roles each service's chat says (the others would always be 0). */
    private int roleMask() {
        switch (service) {
            case TWITCH: return SUB | MOD | VIP | FOUNDER | GIFTER;
            case KICK: return SUB | MOD | VIP | OG | FOUNDER | GIFTER;
            case YOUTUBE: return MOD | MEMBER;
            case RUMBLE: return SUB | MOD | VERIFIED | SUPPORTER | FOLLOWER;
            default: return 0;
        }
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT).replace(' ', '_');
    }

    /** The counts as plain numbers, one field each, for the JSON download (what the panel shows is kept apart). */
    private JSONObject numbers() throws org.json.JSONException {
        JSONObject d = new JSONObject().put("chatters", chatters.size()).put("messages", messages)
                .put("messages_per_minute_now", pace()).put("peak_messages_per_minute", peak > 0 ? peak : JSONObject.NULL);
        if (chattersFull) d.put("chatters_capped", true); // more chatted than are kept by name
        d.put("top_chatter", leader == null ? JSONObject.NULL : new JSONObject().put("name", leader.name).put("messages", leader.n));
        String top = null;
        int n = 0;
        for (Map.Entry<String, int[]> x : emotes.entrySet()) if (x.getValue()[0] > n) { n = x.getValue()[0]; top = x.getKey(); }
        d.put("top_emote", top == null ? JSONObject.NULL : new JSONObject().put("name", top).put("uses", n).put("picture", J.first(emoteUrl.get(top), "")));
        d.put("emote_uses", sumEmotes());
        int mask = roleMask();
        if (mask != 0) { // how many chatters had each role
            JSONObject r = new JSONObject();
            for (int i = 0; i < ROLE_NAMES.length; i++) if ((mask & (1 << i)) != 0) r.put(key(ROLE_NAMES[i]), roleCount[i]);
            d.put("chatters_with_role", r);
        }
        JSONObject sup = new JSONObject();
        if (service == Service.TWITCH) {
            d.put("moderation", new JSONObject().put("bans", bans).put("timeouts", timeouts).put("deleted_messages", deleted).put("chat_cleared", cleared));
            sup.put("subs", subs).put("resubs", resubs).put("gifted_subs", gifts).put("bits", bits).put("raids", raids).put("raid_viewers", raidViewers);
            JSONObject st = new JSONObject(), gt = new JSONObject();
            for (int i = 0; i < TIERS.length; i++) {
                st.put(key(TIERS[i]), subTier[i]);
                if (i > 0) gt.put(key(TIERS[i]), giftTier[i]); // gifts are never Prime
            }
            sup.put("subs_by_tier", st).put("gifted_subs_by_tier", gt);
        }
        if (service == Service.KICK && !replay)
            sup.put("subs", subs).put("resubs", resubs).put("gifted_subs", gifts).put("kicks", kicks).put("hosts", raids).put("host_viewers", raidViewers);
        String[] kinds = service == Service.YOUTUBE ? YOUTUBE_SUPPORT : service == Service.RUMBLE ? RUMBLE_SUPPORT
                : service == Service.ODYSEE ? ODYSEE_SUPPORT : new String[0];
        for (String k : kinds) {
            long[] c = support.get(k);
            sup.put(key(k), c == null ? 0 : c[0]);
        }
        if (service == Service.YOUTUBE) sup.put("paid_chat_totals", paidChat.json()).put("sticker_totals", paidStickers.json());
        putPaid(sup, service, paidCents);
        if (sup.length() > 0) d.put("support", sup);
        Whole w = whole;
        if (replay && w != null) { // Kick: the whole stream, worked out from samples
            JSONObject x = new JSONObject().put("length_seconds", w.durMs / 1000).put("samples", w.samples)
                    .put("messages_estimate", w.total).put("messages_per_minute_average", w.avg)
                    .put("busiest_messages_per_minute", w.busiest).put("busiest_at_seconds", w.busiestAt / 1000).put("chatters_seen", w.chatters);
            if (!w.top.isEmpty()) x.put("top_chatter", nameShare(w.top.get(0), "share_of_messages_percent"));
            if (!w.emotes.isEmpty()) x.put("top_emote", nameShare(w.emotes.get(0), "uses_per_100_messages").put("picture", w.emoteUrl));
            JSONObject r = new JSONObject();
            for (String ro : w.roles) {
                int c = ro.indexOf(':');
                int i = c > 0 ? (int) J.parseLong(ro.substring(0, c)) : -1;
                if (i >= 0 && i < ROLE_NAMES.length) r.put(key(ROLE_NAMES[i]), percent(ro.substring(c + 1)));
            }
            if (r.length() > 0) x.put("chatters_with_role_percent", r);
            d.put("whole_stream_estimate", x);
        }
        return d;
    }

    /** The site's own pictures for what's counted (support, tiers, roles), by label, once loaded; emoji for the rest. */
    private volatile Map<String, String> sitePics = java.util.Collections.emptyMap();
    private String sitePicsFor = "";

    /**
     * Loads the pictures for the channel being counted, once (off the main thread): Twitch's badges and Cheer gem, Kick's
     * sub badge, and the badges chat draws for roles. The panel shows emoji till then, and keeps them where there's none.
     */
    private void wantPictures() {
        if (saving || (service != Service.TWITCH && service != Service.KICK)) return;
        final Service svc = service;
        Channel c = channel;
        Video v = crunchFor;
        String id = c != null ? c.id : v != null ? v.channelId : "";
        if (id == null || id.isEmpty() || (svc + ":" + id).equals(sitePicsFor)) return;
        sitePicsFor = svc + ":" + id;
        sitePics = java.util.Collections.emptyMap();
        try {
            io.execute(() -> {
                Map<String, String> ready = Support.sitePictures(svc, id);
                if (!ready.isEmpty()) main.post(() -> {
                    if (!(svc + ":" + id).equals(sitePicsFor)) return;
                    sitePics = ready;
                    render();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    /** The {@link Support#STATS_ICONS} label a field starts with ("Bits 1,831" → "Bits"), or null. */
    static String iconKey(String field) {
        String best = null;
        int len = 0;
        for (String k : Support.STATS_ICONS.keySet()) {
            String t = I18n.t(k);
            if (t.length() > len && (field.startsWith(t + " ") || field.startsWith(t + "\u00a0") || field.startsWith(t + ":"))) {
                best = k;
                len = t.length();
            }
        }
        return best;
    }

    /** Each field with its icon in front: Twitch's picture where it has one, else chat's emoji. On screen only: saved stats stay words. */
    private List<String> iconed(List<String> fields) {
        if (saving) return fields;
        Map<String, String> pics = sitePics;
        List<String> out = new ArrayList<>(fields.size());
        for (String f : fields) out.add(iconed(f, pics));
        return out;
    }

    /**
     * A field as shown: its icon ({@code pictures}' for its label, else chat's emoji) in front, and kept on one line
     * with it ("🚀 Raids —", never a dash left on a line of its own).
     */
    static String iconed(String field, Map<String, String> pictures) {
        String k = iconKey(field), pic = k == null ? null : pictures.get(k);
        String whole = field.replace(' ', '\u00a0');
        return k == null ? whole : InfoPanel.icon(pic != null ? pic : Support.STATS_ICONS.get(k)) + "\u00a0" + whole;
    }

    /** "Tier 1: 33 (5 gifted)": the colon keeps a tier's number apart from its count. */
    static String tierField(String tier, String count, long gifted) {
        return I18n.t(tier) + ": " + count + (gifted > 0 ? " (" + I18n.f("%s gifted", Support.num(gifted)) + ")" : "");
    }

    /** "Prime: 1  ·  Tier 1: 13 (10 gifted)  ·  Tier 2: 0  ·  Tier 3: 1" */
    private String tiersText() {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < TIERS.length; i++) {
            long all = subTier[i] + giftTier[i];
            out.add(tierField(TIERS[i], count(all), giftTier[i]));
        }
        return anyData(out) ? String.join("  ·  ", iconed(out)) : NONE;
    }

    /** " · 3 viewing sessions" once this adds up more than one; nothing for one. */
    private String sessionsNote() {
        int n = earlier.length() + 1;
        return n > 1 ? "  ·  " + I18n.f("%d viewing sessions", n) : "";
    }

    /** Looks in the history for earlier sessions of this stream (live: the same broadcast; past: the same video) and adds them in. */
    private void stitch(Channel c, Video v) {
        if (!on() || store.chatStatsKeep() <= 0) return;
        final Service svc = service;
        final long session = sessionStart;
        long generation = ChatStatsHistory.clearGeneration;
        if (v != null) synchronized (this) {
            waiting = new ArrayList<>();
        }
        ChatStatsHistory.worker.execute(() -> {
            JSONObject[] found = null;
            SavedChatters who = null;
            try {
                found = ChatStatsHistory.earlier(svc, c, v, session);
                if (found != null) who = new SavedChatters(found[1]);
            } finally { // whatever happens, what waited is counted
                if (answered(session, generation, found, who)) main.post(this::render);
            }
        });
    }

    /** A saved detail's chatters as plain values, made before the lock is taken: counting and the panel wait on it. */
    static final class SavedChatters {
        final String[] names, keys;
        final int[] counts, roles;

        SavedChatters(JSONObject detail) {
            JSONObject who = detail == null ? null : detail.optJSONObject("chatters");
            int most = who == null ? 0 : who.length(), i = 0;
            names = new String[most];
            keys = new String[most];
            counts = new int[most];
            roles = new int[most];
            for (java.util.Iterator<String> it = who == null ? null : who.keys(); it != null && it.hasNext(); i++) {
                names[i] = it.next();
                keys[i] = names[i].toLowerCase(Locale.ROOT);
                JSONObject x = who.optJSONObject(names[i]);
                if (x == null) continue; // unreadable: left out (it has no messages)
                counts[i] = x.optInt("messages");
                JSONArray r = x.optJSONArray("roles");
                for (int j = 0; r != null && j < r.length(); j++) {
                    Integer role = ROLE_OF.get(r.optString(j));
                    if (role != null) roles[i] |= role;
                }
            }
        }
    }

    /** Adds a saved entry's counts into this session's (caller holds the lock). */
    private void merge(JSONObject e, JSONObject detail, SavedChatters who) {
        JSONObject d = e.optJSONObject("data");
        if (d == null) return;
        stitchedId = e.optLong("id");
        detailAt = 0; // the next save takes that entry's place, and its detail's: written with the detail, whenever the last was
        JSONArray ss = e.optJSONArray("sessions");
        if (ss != null) {
            earlier = new JSONArray();
            for (int i = 0; i < ss.length(); i++) {
                earlier.put(ss.opt(i));
                JSONObject o = ss.optJSONObject(i);
                if (o != null) watched.add(Watched.of(o));
            }
        } else {
            JSONObject one = new JSONObject();
            try {
                one.put("start", e.optLong("sessionStart", e.optLong("savedAt"))).put("end", e.optLong("sessionEnd", e.optLong("savedAt")))
                        .put("counted", e.optLong("counted"));
            } catch (org.json.JSONException ignored) {
            }
            earlier = new JSONArray().put(one);
            watched.add(Watched.of(e));
        }
        earlierCounted = e.optLong("counted");
        if (replay) covered += earlierCounted;
        messages += d.optLong("messages");
        peak = Math.max(peak, d.optInt("peak_messages_per_minute", 0));
        JSONObject mod = d.optJSONObject("moderation");
        if (mod != null) {
            bans += mod.optLong("bans");
            timeouts += mod.optLong("timeouts");
            deleted += mod.optLong("deleted_messages");
            cleared += mod.optLong("chat_cleared");
        }
        JSONObject sup = d.optJSONObject("support");
        if (sup != null) {
            paidChat.merge(sup.optJSONObject("paid_chat_totals"));
            paidStickers.merge(sup.optJSONObject("sticker_totals"));
            subs += sup.optLong("subs");
            if (sup.has("resubs")) resubs += sup.optLong("resubs");
            else unsplitSubs += sup.optLong("subs"); // saved before new and renewed were told apart
            gifts += sup.optLong("gifted_subs");
            bits += sup.optLong("bits");
            kicks += sup.optLong("kicks");
            raids += sup.optLong("raids") + sup.optLong("hosts"); // Kick calls them hosts
            raidViewers += sup.optLong("raid_viewers") + sup.optLong("host_viewers");
            JSONObject st = sup.optJSONObject("subs_by_tier"), gt = sup.optJSONObject("gifted_subs_by_tier");
            for (int i = 0; i < TIERS.length; i++) {
                if (st != null) subTier[i] += st.optLong(key(TIERS[i]));
                if (gt != null) giftTier[i] += gt.optLong(key(TIERS[i]));
            }
            for (String[] kinds : new String[][]{YOUTUBE_SUPPORT, RUMBLE_SUPPORT, ODYSEE_SUPPORT}) {
                for (String k : kinds) {
                    long n = sup.optLong(key(k));
                    if (n <= 0) continue;
                    long[] c = support.get(k);
                    if (c == null) support.put(k, c = new long[1]);
                    c[0] += n;
                }
            }
            paidCents += paidCents(sup);
        }
        if (d.optBoolean("chatters_capped")) chattersFull = true;
        if (e.has("spanFrom")) {
            spanFrom = spanFrom == 0 ? e.optLong("spanFrom") : Math.min(spanFrom, e.optLong("spanFrom"));
            spanTo = Math.max(spanTo, e.optLong("spanTo"));
        }
        if (detail == null) return;
        paidChat.restoreIds(detail.optJSONArray("support_ids"));
        for (int c = 0; c < who.names.length; c++) {
            if (who.counts[c] == 0) continue;
            Who w = chatters.get(who.keys[c]);
            if (w == null && chatters.size() < MAX_CHATTERS) chatters.put(who.keys[c], w = new Who(who.names[c]));
            if (w == null) {
                chattersFull = true;
                continue;
            }
            w.n += who.counts[c];
            if (leader == null || w.n > leader.n) leader = w;
            addRoles(w, who.roles[c]);
        }
        JSONObject em = detail.optJSONObject("emotes"), pics = detail.optJSONObject("emote_pictures");
        for (java.util.Iterator<String> it = em == null ? null : em.keys(); it != null && it.hasNext(); ) {
            String name = it.next();
            int[] n = emotes.get(name);
            if (n == null && emotes.size() < MAX_EMOTES) emotes.put(name, n = new int[1]);
            if (n != null) n[0] += em.optInt(name);
            String u = pics == null ? "" : J.str(pics, name);
            if (!u.isEmpty() && !emoteUrl.containsKey(name)) emoteUrl.put(name, u);
        }
        JSONObject mi = detail.optJSONObject("minutes");
        for (java.util.Iterator<String> it = mi == null ? null : mi.keys(); it != null && it.hasNext(); ) {
            String k = it.next();
            long m = J.parseLong(k);
            int[] c = minutes.get(m);
            if (c == null && minutes.size() < MAX_MINUTES) minutes.put(m, c = new int[1]);
            if (c != null) c[0] += mi.optInt(k);
        }
    }

    /** What was paid in dollars (Rumble's rants, Odysee's tips), saved with a session so it's there when the stream is come back to. */
    static void putPaid(JSONObject support, Service service, long cents) throws org.json.JSONException {
        if (service == Service.RUMBLE) support.put("rant_dollars", cents / 100.0);
        else if (service == Service.ODYSEE) support.put("tip_dollars", cents / 100.0);
    }

    /** …and read back, in cents (a session saved either way). */
    static long paidCents(JSONObject support) {
        return Math.round((support.optDouble("rant_dollars", 0) + support.optDouble("tip_dollars", 0)) * 100);
    }

    /**
     * The counts as they are, ready to be made into the detail on the history's thread (caller holds the lock).
     * {@code handOver}: the session ends and its counts start over, so instead of copying every chatter here (the main
     * thread, as the next stream starts) its maps are given away as they are and new, empty ones take their place.
     */
    private java.util.function.Supplier<Snapshot> snapshot(boolean handOver) {
        int mask = roleMask();
        JSONArray ids = paidChat.ids();
        if (!handOver) return () -> new Snapshot(mask, chatters, emotes, minutes, emoteUrl, ids); // made under the lock
        Map<String, Who> who = chatters;
        Map<String, int[]> used = emotes;
        Map<Long, int[]> mins = minutes;
        Map<String, String> pics = emoteUrl;
        chatters = new HashMap<>();
        emotes = new HashMap<>();
        minutes = new HashMap<>();
        emoteUrl = new HashMap<>();
        leader = null; // it was one of them
        leadEmote = null;
        return () -> new Snapshot(mask, who, used, mins, pics, ids); // nothing else holds them now: no lock needed
    }

    /** Everything needed to add sessions of one stream together: each chatter (messages, roles), each emote's uses, and messages per minute. */
    // Copy mutable counters under the lock. The much larger JSON is written on the history worker.
    static final class Snapshot {
        final String[] names;
        final int[] counts, roles;
        final Map<String, Integer> uses = new HashMap<>();
        final Map<Long, Integer> minutes = new HashMap<>();
        final Map<String, String> pictures;
        final JSONArray supportIds;

        Snapshot(int mask, Map<String, Who> chatters, Map<String, int[]> emotes, Map<Long, int[]> minutes, Map<String, String> pictures, JSONArray supportIds) {
            int i = 0;
            names = new String[chatters.size()];
            counts = new int[names.length];
            roles = new int[names.length];
            for (Who w : chatters.values()) {
                names[i] = w.name;
                counts[i] = w.n;
                roles[i++] = mask & w.roles;
            }
            for (Map.Entry<String, int[]> x : emotes.entrySet()) uses.put(x.getKey(), x.getValue()[0]);
            for (Map.Entry<Long, int[]> x : minutes.entrySet()) this.minutes.put(x.getKey(), x.getValue()[0]);
            this.pictures = new HashMap<>(pictures);
            this.supportIds = supportIds;
        }

        /**
         * {chatters: {name: {messages, roles?}}, emotes, emote_pictures, minutes, support_ids}. A busy chat's chatters are
         * written one by one: as a JSON tree, then text, then bytes, up to 50,000 of them were in memory three times over.
         */
        void write(java.io.Writer out) throws java.io.IOException, org.json.JSONException {
            out.write("{\"chatters\":{");
            for (int n = 0; n < names.length; n++) {
                if (n > 0) out.write(',');
                out.write(JSONObject.quote(names[n]));
                out.write(":{\"messages\":");
                out.write(Integer.toString(counts[n]));
                if (roles[n] != 0) {
                    String before = ",\"roles\":[\"";
                    for (int i = 0; i < ROLE_KEYS.length; i++) {
                        if ((roles[n] & (1 << i)) == 0) continue;
                        out.write(before);
                        out.write(ROLE_KEYS[i]);
                        before = "\",\"";
                    }
                    out.write("\"]");
                }
                out.write('}');
            }
            JSONObject min = new JSONObject();
            for (Map.Entry<Long, Integer> x : minutes.entrySet()) min.put(String.valueOf(x.getKey()), x.getValue());
            java.util.PriorityQueue<String> top = new java.util.PriorityQueue<>(51,
                    (x, y) -> Integer.compare(uses.get(x), uses.get(y)));
            for (String name : uses.keySet()) {
                if (!pictures.containsKey(name)) continue;
                top.offer(name);
                if (top.size() > 50) top.poll();
            }
            JSONObject pics = new JSONObject();
            for (String name : top) pics.put(name, pictures.get(name));
            String rest = new JSONObject().put("emotes", new JSONObject(uses))
                    .put("emote_pictures", pics).put("minutes", min).put("support_ids", supportIds).toString();
            out.write("},");
            out.write(rest, 1, rest.length() - 1); // the same object goes on
        }
    }

    private int sumEmotes() {
        int t = 0;
        for (int[] c : emotes.values()) t += c[0];
        return t;
    }

    /** A stored "name 3%" as {name, field: 3}. */
    private static JSONObject nameShare(String stored, String field) throws org.json.JSONException {
        int sp = stored.lastIndexOf(' ');
        return new JSONObject().put("name", sp > 0 ? stored.substring(0, sp) : stored).put(field, percent(sp > 0 ? stored.substring(sp + 1) : ""));
    }

    /** "3%", "2.9%", "<0.1%" as a number (0.05 for under 0.1). */
    private static double percent(String p) {
        if (p.startsWith("<")) return 0.05;
        try {
            return Double.parseDouble(p.replace("%", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Whether any support was counted: that's kept even when hardly anyone chatted. */
    static boolean supported(Map<String, ?> kinds, long subs, long gifts, long bits, long kicks, long raids) {
        return !kinds.isEmpty() || subs > 0 || gifts > 0 || bits > 0 || kicks > 0 || raids > 0;
    }

    /**
     * Keeps what was counted in the history (Settings → History & storage), with what stream it was. {@code withDetail}:
     * every chatter, emote and minute too, whenever it was last written (see {@link #DETAIL_EVERY_MS}).
     */
    private void save(boolean ending, boolean withDetail) {
        int keep = store.chatStatsKeep();
        boolean supported = supported(support, subs, gifts, bits, kicks, raids);
        if (keep <= 0 || service == null || sessionStart == 0 || (messages == 0 && !supported)) return;
        long counted = replay ? covered : countedLive();
        if (!supported && counted < 30_000 && messages < 20) return; // only a glance: not worth keeping
        InfoPanel copy = new InfoPanel(null, null, null);
        copy.begin();
        out = copy;
        saving = true;
        try {
            if (replay) pastRows();
            else liveRows();
        } catch (Exception e) {
            Crashes.warn("Chat stats: Not saved", e);
            return;
        } finally {
            out = view;
            saving = false;
        }
        try {
            JSONArray rows = savedRows(copy.items());
            long now = System.currentTimeMillis();
            JSONObject e = new JSONObject().put("id", sessionStart).put("service", service.label).put("live", !replay)
                    .put("counted", counted).put("savedAt", now).put("rows", rows).put("data", numbers());
            Video v = crunchFor;
            Channel c = channel;
            e.put("sessionStart", sessionStart).put("sessionEnd", now);
            // Every viewing session it adds up: the earlier ones it was stitched from, then this one.
            JSONArray sessions = new JSONArray();
            for (int i = 0; i < earlier.length(); i++) sessions.put(earlier.opt(i));
            JSONObject me = new JSONObject().put("start", sessionStart).put("end", now)
                    .put("counted", counted - earlierCounted);
            JSONArray parts = watched.json();
            if (parts.length() > 0) me.put("parts", parts);
            if (parts.length() > 0 && spanFrom > 0) { // dated: from its first moment to its last, as ever
                long[] span = watched.span();
                me.put("spanFrom", span[0]).put("spanTo", span[1]);
            }
            e.put("sessions", sessions.put(me));
            if (earlier.length() > 0) e.put("sessionStart", earlier.optJSONObject(0).optLong("start", sessionStart));
            if (spanFrom > 0) e.put("spanFrom", spanFrom).put("spanTo", spanTo);
            if (replay && v != null) {
                e.put("channelLogin", v.channelLogin).put("channelId", v.channelId).put("videoId", v.id);
                e.put("streamer", J.first(v.channelName, v.channelLogin)).put("title", v.title)
                        .put("streamStart", v.startedAt).put("streamLength", v.durationMs).put("url", SiteLinks.link(v, 0));
                if (v.views > 0) e.put("views", v.views);
            } else if (c != null) {
                e.put("channelLogin", c.login).put("channelId", c.id);
                if (!c.liveVideoId.isEmpty()) e.put("videoId", c.liveVideoId);
                e.put("streamer", J.first(c.name, c.login, c.id)).put("title", c.liveTitle).put("streamStart", c.liveStartedAt)
                        .put("streamLength", c.liveStartedAt > 0 ? now - c.liveStartedAt : 0).put("url", SiteLinks.link(c));
                if (c.viewers > 0) e.put("viewers", c.viewers);
            } else return;
            long generation = this.generation; // cleared since: not saved
            long up = SystemClock.uptimeMillis();
            final boolean detail = withDetail || detailDue(ending, detailAt, up);
            if (detail) detailAt = up;
            detailOwed = !detail;
            // Ending: the counts are handed over now (they're about to start over) and made into the detail on the
            // history's own thread. A checkpoint's copy is made there too, under the same lock, so the main thread never
            // walks every chatter.
            final java.util.function.Supplier<Snapshot> atEnd = ending ? snapshot(true) : null;
            final long session = sessionStart;
            long replaces = stitchedId;
            ChatStatsHistory.worker.execute(() -> {
                Snapshot snapshot = atEnd == null ? null : atEnd.get();
                if (snapshot == null && detail) synchronized (ChatStats.this) {
                    if (sessionStart == session) snapshot = snapshot(false).get(); // else its last save follows
                }
                ChatStatsHistory.add(e, snapshot == null ? null : snapshot::write, keep, replaces, generation);
            });
        } catch (Exception e) {
            Crashes.warn("Chat stats: Not saved", e);
        }
    }

    /**
     * The top emote's picture: a still one from memory if chat already drew it; otherwise loaded off the main thread,
     * as is a moving one's own copy (decoded again from its file). The picture it replaces stops moving.
     */
    private void picture(android.widget.ImageView iv, String url) {
        if (url.equals(iv.getTag())) return;
        iv.setTag(url);
        Emotes.Pic p = Emotes.cached(url);
        stop(iv.getDrawable());
        if (p != null && p.still != null) {
            iv.setImageBitmap(p.still);
            return;
        }
        iv.setImageDrawable(null);
        try {
            io.execute(() -> {
                Emotes.Pic got = p != null ? p : Emotes.fetch(url);
                if (got == null) return;
                android.graphics.drawable.Drawable copy = got.still != null ? null : Emotes.ownCopy(url, got);
                main.post(() -> {
                    if (!url.equals(iv.getTag())) {
                        stop(copy); // another emote is on top by now
                        return;
                    }
                    if (got.still != null) iv.setImageBitmap(got.still);
                    else iv.setImageDrawable(copy);
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    private static void stop(android.graphics.drawable.Drawable d) {
        if (d instanceof android.graphics.drawable.Animatable) ((android.graphics.drawable.Animatable) d).stop();
    }

    private void liveRows() {
        wantPictures();
        long counted = countedLive();
        title(I18n.t("Chat stats"), (counted < 60_000 ? I18n.t("Counting for under a minute") : I18n.f("Counted over %s", span(counted))) + sessionsNote());
        // Every row shows from the start ("—" until there's something counted or named), so the panel doesn't jump about.
        long viewers = channel == null ? 0 : channel.viewers;
        int people = chatters.size();
        row(ChatMetric.CHATTERS, people > 0 && viewers > 0 ? I18n.f("%s of %s watching", chatters(people, chattersFull, NONE), Ui.count(viewers)) + "  (" + pct(people, viewers) + ")"
                : chatters(people, chattersFull, saving ? "0" : NONE));
        row(ChatMetric.MESSAGES, messagesText());
        topRows();
        // Each row only for the chats that say it (shown with a dash there, so "none" reads as none).
        rolesRow(roleCount, people);
        row(ChatMetric.BANS, count(bans));
        row(ChatMetric.TIMEOUTS, count(timeouts));
        row(ChatMetric.DELETED, count(deleted));
        row(ChatMetric.CLEARED, count(cleared));
        supportRow();
        earningsRow();
    }

    /** Twitch's: subs, gifted subs, Bits and raids, then its sub tiers. */
    private void twitchSupportRows() {
        List<String> fields = new ArrayList<>();
        if (display(ChatMetric.SUBS)) fields.addAll(subFields(false, " "));
        if (display(ChatMetric.GIFTS)) fields.add(I18n.t("Gifted subs") + " " + count(gifts));
        if (display(ChatMetric.BITS)) fields.add(I18n.t("Bits") + " " + count(bits));
        if (display(ChatMetric.RAIDS)) fields.add(I18n.t("Raids") + " " + count(raids)
                + (raids > 0 ? " (" + I18n.f("%s viewers", Support.num(raidViewers)) + ")" : ""));
        if (!fields.isEmpty()) out.row("Support", anyData(fields) ? String.join("  ·  ", iconed(fields)) : NONE);
        row(ChatMetric.TIERS, tiersText()); // under Support, which it breaks down
    }

    private void pastRows() {
        wantPictures();
        title(I18n.t("Chat stats"), null);
        Whole w = whole;
        long views = crunchFor == null ? 0 : crunchFor.views;
        if (w != null) {
            section(I18n.t("Whole stream") + " · " + span(w.durMs), I18n.f("estimated from %d samples", w.samples));
            row(ChatMetric.CHATTERS, I18n.f("%s seen", count(w.chatters)) + (views > 0 ? "  ·  " + I18n.f("%s views", Ui.count(views)) : ""));
            row(ChatMetric.MESSAGES, w.total > 0 || saving ? I18n.f("About %s", Support.num(w.total)) + "  ·  " + I18n.f("%s/min on average", Support.num(w.avg)) : NONE);
            row(ChatMetric.BUSIEST, w.busiest <= 0 ? NONE : Ui.clock(w.busiestAt) + "  ·  " + Support.num(w.busiest) + "/min"
                    + (w.avg > 0 ? "  (" + I18n.f("%s× the average", String.format(Locale.US, "%.1f", (double) w.busiest / w.avg)) + ")" : ""));
            String best = w.top.isEmpty() ? NONE : w.top.get(0);
            int space = best.lastIndexOf(' ');
            if (space > 0) {
                String share = best.substring(space + 1);
                best = best.substring(0, space) + "  (" + (compact() ? share : I18n.f("%s of messages", share)) + ")";
            }
            row(ChatMetric.TOP_CHATTER, best);
            if (w.emotes.isEmpty()) row(ChatMetric.TOP_EMOTE, NONE);
            else { // stored as "name 30%": its uses per 100 sampled messages, as a count over the whole stream
                String e = w.emotes.get(0);
                int sp = e.lastIndexOf(' ');
                String name = sp > 0 ? e.substring(0, sp) : e, share = sp > 0 ? e.substring(sp + 1) : "";
                double p = share.startsWith("<") ? -1 : J.parseLong(share.replace("%", "").replace(".", "")) / (share.contains(".") ? 10.0 : 1.0);
                emoteRow(name, p > 0 ? I18n.f("About %s", Support.num(Math.round(w.total * p / 100))) : share, w.emoteUrl);
            }
            if (rolesZero() != null) {
                List<String> rs = new ArrayList<>();
                for (String r : w.roles) rs.add(roleLabel(r));
                row(ChatMetric.ROLES, rs.isEmpty() ? noRoles() : breakdown(iconed(rs), compact()));
            }
        } else if (crunching) {
            line(I18n.t("Counting the whole stream's chat…"));
        }
        section(I18n.t("This replay so far"), span(covered) + sessionsNote());
        row(ChatMetric.CHATTERS, chatters(chatters.size(), chattersFull, saving ? "0" : NONE) + (w == null && views > 0 ? "  ·  " + I18n.f("%s views", Ui.count(views)) : ""));
        row(ChatMetric.MESSAGES, messagesText());
        if (w == null) {
            topRows();
            rolesRow(roleCount, chatters.size());
            supportRow();
            earningsRow();
        }
    }

    /** Shown for a stat with nothing to name yet (no emote used). */
    private static final String NONE = "—";

    /** The Support row: its kinds, or a dash while there's none (the overlay leaves out kinds still at 0). */
    static String supportText(List<String> fields, boolean compact) {
        return fields.isEmpty() ? NONE : breakdown(fields, compact);
    }

    /** "412  ·  323/min now  ·  Peak 364/min" (the peak once a whole minute has been counted). */
    private String messagesText() {
        if (messages == 0 && !saving) return NONE;
        return messagesText(messages, pace(), peak);
    }

    /**
     * "1,724 · 230/min now · Peak 230/min". The peak is the busiest full minute, but never shown below the pace now
     * (which, in a minute just begun, is worked out from what there is of it).
     */
    static String messagesText(long messages, int now, int peak) {
        int top = Math.max(peak, now);
        return Support.num(messages) + "  ·  " + I18n.f("%s/min now", Support.num(now)) + "  ·  " + I18n.f("Peak %s/min", top > 0 ? Support.num(top) : NONE);
    }

    /** The top emote: its picture and how many messages had it (its name only when there's no picture). */
    private void emoteRow(String name, String count, String url) {
        boolean pic = url != null && !url.isEmpty() && !saving; // saved: by name, there's no picture
        row(ChatMetric.TOP_EMOTE, pic ? count : name + "  ·  " + count, saving ? "" : url);
    }

    /** Keep the previous top emote on a tie so the picture remains stable. */
    private String leadEmote;

    private void topRows() {
        if (display(ChatMetric.TOP_CHATTER)) {
            String text = NONE;
            if (leader != null && leader.n > 1) {
                String count = compact() ? Support.num(leader.n) : I18n.f("%s messages", Support.num(leader.n));
                text = leader.name + "  ·  " + count + "  (" + pct(leader.n, messages) + ")";
            }
            row(ChatMetric.TOP_CHATTER, text);
        }
        if (!display(ChatMetric.TOP_EMOTE)) return;
        int[] lead = leadEmote == null ? null : emotes.get(leadEmote);
        String top = lead == null ? null : leadEmote;
        int n = lead == null ? 0 : lead[0];
        for (Map.Entry<String, int[]> e : emotes.entrySet()) {
            if (e.getValue()[0] > n) {
                n = e.getValue()[0];
                top = e.getKey();
            }
        }
        leadEmote = top;
        if (top != null) emoteRow(top, Support.num(n), emoteUrl.get(top));
        else row(ChatMetric.TOP_EMOTE, NONE);
    }

    /** What "Chatter roles" shows before anyone has a role; null where the chat doesn't say roles. */
    private String rolesZero() {
        if (service == Service.TWITCH || service == Service.KICK) return roleShare(0, "0%", compact());
        if (service == Service.YOUTUBE) return I18n.t("Members") + " 0%";
        if (service == Service.RUMBLE) return I18n.t("Followers") + " 0%";
        return null;
    }

    /** "Chatter roles" with nobody holding a role yet: a dash on screen, the zero shares in a saved copy. */
    private String noRoles() {
        return saving ? rolesZero() : NONE;
    }

    private void rolesRow(int[] r, int people) {
        String zero = rolesZero();
        if (zero == null) return;
        List<String> rs = roleShares(r, people);
        row(ChatMetric.ROLES, rs.isEmpty() ? noRoles() : breakdown(iconed(rs), compact()));
    }

    /**
     * Subs, new and renewed apart: "New subs 5", "Resubs 7". Saved sessions from before they were told apart
     * leave the split unknown: then "Subs 12 (7 resubs)". {@code skipZero}: leave out a count at 0; {@code gap}: between label and count.
     */
    private List<String> subFields(boolean skipZero, String gap) {
        return subFields(subs, resubs, unsplitSubs, skipZero, gap, saving ? "0" : NONE);
    }

    static List<String> subFields(long subs, long resubs, long unsplitSubs, boolean skipZero, String gap) {
        return subFields(subs, resubs, unsplitSubs, skipZero, gap, "0");
    }

    /** {@code zero}: what a count still at 0 shows. */
    static List<String> subFields(long subs, long resubs, long unsplitSubs, boolean skipZero, String gap, String zero) {
        List<String> out = new ArrayList<>();
        if (unsplitSubs > 0) {
            if (!(skipZero && subs == 0)) out.add(I18n.t("Subs") + gap + count(subs, zero) + (resubs > 0 ? " (" + I18n.f("%s resubs", Support.num(resubs)) + ")" : ""));
            return out;
        }
        long fresh = Math.max(0, subs - resubs);
        if (!(skipZero && fresh == 0)) out.add(I18n.t("New subs") + gap + count(fresh, zero));
        if (!(skipZero && resubs == 0)) out.add(I18n.t("Resubs") + gap + count(resubs, zero));
        return out;
    }

    /** Kick's: subs, gifted subs, Kicks and hosts; the overlay leaves out those at 0. */
    private void kickSupportRow() {
        if (replay) return;
        List<String> fields = new ArrayList<>();
        boolean enabled = false;
        Object[][] all = {{ChatMetric.SUBS, "Subs", subs}, {ChatMetric.GIFTS, "Gifted subs", gifts}, {ChatMetric.KICKS, "Kicks", kicks}, {ChatMetric.RAIDS, "Hosts", raids}};
        for (Object[] x : all) {
            if (!display((ChatMetric) x[0])) continue;
            enabled = true;
            if (x[0] == ChatMetric.SUBS) {
                fields.addAll(subFields(compact(), compact() ? "\u00a0" : " "));
                continue;
            }
            long n = (Long) x[2];
            if (compact() && n == 0) continue;
            fields.add(I18n.t((String) x[1]) + (compact() ? "\u00a0" : " ") + count(n)
                    + (x[0] == ChatMetric.RAIDS && n > 0 ? " (" + I18n.f("%s viewers", Support.num(raidViewers)) + ")" : ""));
        }
        if (enabled) out.row("Support", supportText(iconed(fields), compact()));
    }

    /** The chat's support: each service's own kinds. */
    private void supportRow() {
        if (service == Service.TWITCH) {
            twitchSupportRows();
            return;
        }
        if (service == Service.KICK) {
            kickSupportRow();
            return;
        }
        String[] kinds = service == Service.YOUTUBE ? YOUTUBE_SUPPORT : service == Service.RUMBLE ? RUMBLE_SUPPORT
                : service == Service.ODYSEE ? ODYSEE_SUPPORT : null;
        if (kinds == null) return;
        List<String> fields = new ArrayList<>();
        boolean enabled = false;
        for (String k : kinds) {
            ChatMetric metric = ChatMetric.supportKind(k);
            if (!display(metric)) continue;
            enabled = true;
            long[] c = support.get(k);
            long count = c == null ? 0 : c[0];
            if (compact() && count == 0) continue;
            String label = k;
            if (compact() && k.equals("Super Stickers")) label = "Stickers";
            if (compact() && k.equals("Gifted memberships")) label = "Gifts";
            fields.add(I18n.t(label) + (compact() ? "\u00a0" : " ") + count(count));
        }
        if (!enabled) return;
        out.row("Support", supportText(iconed(fields), compact()));
    }

    /** Support earnings: about what the streamer gets from each kind of paid support, after the cut. */
    private void earningsRow() {
        if (!display(ChatMetric.EARNINGS)) return;
        row(ChatMetric.EARNINGS, supportText(iconed(Earnings.parts(earnings(), compact())), compact())); // with the Support row's icons
    }

    synchronized List<Earnings.Item> earnings() {
        List<Earnings.Item> out = new ArrayList<>();
        switch (service) {
            case TWITCH:
                out.addAll(Earnings.twitch(subTier, giftTier, bits));
                break;
            case KICK:
                out.addAll(Earnings.kick(subs, gifts, kicks));
                break;
            case YOUTUBE:
                Earnings.shares(out, "Super Chats", paidChat.totals(), Earnings.YOUTUBE_SHARE);
                Earnings.shares(out, "Super Stickers", paidStickers.totals(), Earnings.YOUTUBE_SHARE);
                break;
            case RUMBLE:
                out.add(Earnings.cents("Rants", paidCents, Earnings.RUMBLE_SHARE));
                break;
            case ODYSEE:
                out.add(Earnings.cents("Tips", paidCents, Earnings.ODYSEE_SHARE));
                break;
            default:
        }
        out.removeIf(java.util.Objects::isNull);
        return out;
    }

    private List<String> roleShares(int[] r, int of) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < r.length && of > 0; i++) if (r[i] > 0) out.add(roleShare(i, pct(r[i], of), compact()));
        return out;
    }

    /** A count as the panel shows it: a dash until there's any; a saved copy keeps the 0. */
    private String count(long n) {
        return count(n, saving ? "0" : NONE);
    }

    static String count(long n, String zero) {
        return n == 0 ? zero : Support.num(n);
    }

    /** Whether any part of a row has something counted (a part still at nothing ends in the dash). */
    static boolean anyData(List<String> parts) {
        for (String p : parts) if (!p.endsWith(" " + NONE) && !p.endsWith("\u00a0" + NONE)) return true;
        return false;
    }

    /** "45%", "2.9%", "<0.1%". */
    private static String pct(long n, long of) {
        if (of <= 0 || n <= 0) return "0%";
        double p = n * 100.0 / of;
        if (p < 0.1) return "<0.1%";
        return p < 10 ? String.format(Locale.US, "%.1f%%", p) : Math.round(p) + "%";
    }

    /** "under a minute", "12 min", "1 h 5 min". */
    static String span(long ms) {
        long m = Math.max(0, ms) / 60_000;
        return m < 1 ? I18n.t("under a minute") : I18n.span(m);
    }

    // ---------------- a whole past stream, estimated up front ----------------

    /** The whole stream's chat, from evenly spaced samples. */
    static final class Whole {
        long durMs, total, busiestAt;
        int samples, avg, busiest, chatters;
        List<String> top = new ArrayList<>(), emotes = new ArrayList<>(), roles = new ArrayList<>();
        String emoteUrl = "";

        JSONObject json() throws org.json.JSONException {
            return new JSONObject().put("dur", durMs).put("total", total).put("busiestAt", busiestAt).put("samples", samples)
                    .put("avg", avg).put("busiest", busiest).put("chatters", chatters)
                    .put("top", new JSONArray(top)).put("emotes", new JSONArray(emotes)).put("roles", new JSONArray(roles)).put("emoteUrl", emoteUrl);
        }

        static Whole cached(byte[] raw) {
            try {
                Whole w = of(new JSONObject(new String(raw, StandardCharsets.UTF_8)));
                return w.durMs > 0 && w.samples > 0 ? w : null;
            } catch (org.json.JSONException invalid) {
                return null;
            }
        }

        static Whole of(JSONObject o) {
            Whole w = new Whole();
            w.durMs = o.optLong("dur");
            w.total = o.optLong("total");
            w.busiestAt = o.optLong("busiestAt");
            w.samples = o.optInt("samples");
            w.avg = o.optInt("avg");
            w.busiest = o.optInt("busiest");
            w.chatters = o.optInt("chatters");
            w.top = strings(o.optJSONArray("top"));
            w.emotes = strings(o.optJSONArray("emotes"));
            w.roles = strings(o.optJSONArray("roles"));
            w.emoteUrl = o.optString("emoteUrl");
            return w;
        }

        private static List<String> strings(JSONArray a) {
            List<String> out = new ArrayList<>();
            for (int i = 0; a != null && i < a.length(); i++) out.add(a.optString(i));
            return out;
        }
    }

    private static final int MIN_SAMPLES = 30, MAX_SAMPLES = 120, KEEP_FILES = 50;
    private static ExecutorService pool;

    private static synchronized ExecutorService pool() {
        if (pool == null) {
            pool = Executors.newFixedThreadPool(3, r -> {
                Thread t = new Thread(r, "chat-stats");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            });
        }
        return pool;
    }

    /** Works out (or reads back) a past stream's whole-chat estimate; {@code done} runs on the main thread (null: none). */
    static Runnable crunch(Activity c, Video v, ChatSource src, Consumer<Whole> done) {
        File dir = new File(c.getCacheDir(), "chatstats");
        // "_3": the top emote's picture is kept, and each use of it counted (older files are worked out again).
        File f = new File(dir, CacheLimit.nameOf(v) + "_3.json");
        final long dur = v.durationMs, start = v.startedAt;
        final String emoteChannel = J.first(v.channelLogin, v.channelId);
        final Service svc = v.service;
        Handler main = new Handler(Looper.getMainLooper());
        return jobs.join(f, main::post, () -> {
            Whole w = null;
            try {
                if (f.length() > 0 && f.length() <= 1 << 20) try {
                    w = Whole.cached(CacheLimit.read(f, 1 << 20));
                } catch (Exception corrupt) {
                    w = null;
                }
                if (w == null) {
                    Map<String, String> words = null;
                    try {
                        words = Emotes.words(svc, emoteChannel);
                    } catch (RuntimeException ignored) {
                    }
                    w = sample(src, start, dur, words);
                    if (w != null) {
                        dir.mkdirs();
                        File tmp = File.createTempFile("whole", ".tmp", dir);
                        try {
                            try (FileOutputStream out = new FileOutputStream(tmp)) {
                                out.write(w.json().toString().getBytes(StandardCharsets.UTF_8));
                            }
                            if (!tmp.renameTo(f)) return w;
                        } finally {
                            if (tmp.exists()) tmp.delete();
                        }
                        prune(dir);
                    }
                }
            } catch (Exception ignored) { // none this time
            }
            return w;
        }, done);
    }

    /** One batch of the site's chat at each sample point: its pace, and who and what was in it. */
    private static Whole sample(ChatSource src, long start, long dur, Map<String, String> words) throws Exception {
        int n = (int) Math.max(MIN_SAMPLES, Math.min(MAX_SAMPLES, dur / 60_000));
        long slice = dur / n;
        List<Callable<List<ChatSource.Message>>> jobs = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            final long at = start + i * slice + slice / 2;
            jobs.add(() -> {
                for (int tries = 0; tries < 2 && !Thread.currentThread().isInterrupted(); tries++) {
                    try {
                        return src.after(at);
                    } catch (Exception ignored) {
                    }
                }
                return null;
            });
        }
        List<Future<List<ChatSource.Message>>> fs = pool().invokeAll(jobs);
        Whole w = new Whole();
        w.durMs = dur;
        Map<String, Who> who = new HashMap<>();
        Who mostActive = null;
        Map<String, int[]> em = new HashMap<>();
        Map<String, String> emUrl = new HashMap<>();
        int failed = 0, sampled = 0;
        double total = 0;
        for (int i = 0; i < n; i++) {
            List<ChatSource.Message> ms = fs.get(i).get();
            if (ms == null) {
                failed++;
                continue;
            }
            int k = ms.size();
            long lo = Long.MAX_VALUE, hi = Long.MIN_VALUE;
            for (ChatSource.Message m : ms) {
                lo = Math.min(lo, m.at);
                hi = Math.max(hi, m.at);
                sampled++;
                String key = m.user.toLowerCase(Locale.ROOT);
                Who x = who.get(key);
                if (x == null) who.put(key, x = new Who(m.user));
                x.n++;
                if (mostActive == null || x.n > mostActive.n) mostActive = x;
                x.roles |= m.roles;
                List<Emotes.Part> parts = m.parts == null ? null : Emotes.withWords(m.parts, words);
                if (parts != null) for (Emotes.Part p : parts) { // every use counts, like live
                    if (!isEmote(p)) continue;
                    int[] c = em.get(p.text.trim());
                    if (c == null) {
                        em.put(p.text.trim(), c = new int[1]);
                        emUrl.put(p.text.trim(), p.url);
                    }
                    c[0]++;
                }
            }
            // The hype map's own measure: a batch short of full is a few seconds' worth; a full one is scaled by how short a time it covers.
            int perMin = (int) Math.round(ChatSource.perMinute(k, lo, hi));
            total += perMin * (slice / 60_000.0);
            if (perMin > w.busiest) {
                w.busiest = perMin;
                w.busiestAt = i * slice + slice / 2;
            }
        }
        if (failed * 4 > n || sampled == 0) return null;
        w.samples = n - failed;
        w.total = Math.round(total * n / (n - failed));
        w.avg = (int) Math.round(w.total / Math.max(1.0, dur / 60_000.0));
        w.chatters = who.size();
        if (mostActive != null && mostActive.n > 1) w.top.add(mostActive.name + " " + pct(mostActive.n, sampled));
        String mostUsed = null;
        int uses = 1;
        for (Map.Entry<String, int[]> item : em.entrySet()) {
            if (item.getValue()[0] > uses) {
                uses = item.getValue()[0];
                mostUsed = item.getKey();
            }
        }
        if (mostUsed != null) {
            w.emotes.add(mostUsed + " " + pct(uses, sampled));
            w.emoteUrl = J.first(emUrl.get(mostUsed), "");
        }
        int[] r = new int[ROLE_NAMES.length];
        for (Who x : who.values()) for (int i = 0; i < r.length; i++) if ((x.roles & (1 << i)) != 0) r[i]++;
        // Kept untranslated on disk: the names are translated when shown.
        for (int i = 0; i < r.length; i++) if (r[i] > 0) w.roles.add(i + ":" + pct(r[i], who.size()));
        return w;
    }

    private static void prune(File dir) {
        CacheLimit.keepNewest(dir, KEEP_FILES);
    }

    /** A stored role share ("0:41%") for the screen. */
    private String roleLabel(String stored) {
        int c = stored.indexOf(':');
        int i = c > 0 ? (int) J.parseLong(stored.substring(0, c)) : -1;
        return i >= 0 && i < ROLE_NAMES.length ? roleShare(i, stored.substring(c + 1), compact()) : stored;
    }
}

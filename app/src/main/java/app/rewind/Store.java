package app.rewind;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Saved positions, followed channels and settings. All stay on the device. */
final class Store {
    /** A video counts as watched once less than this much is left. */
    static final long FINISHED_REMAINING_MS = 2 * 60 * 1000;
    /** Positions under this aren't worth resuming. */
    static final long MIN_RESUME_MS = 30 * 1000;

    /** Whether a place is as good as the end of a stream that isn't going on: it counts as watched. */
    static boolean atEnd(long positionMs, long durationMs) {
        return durationMs > 0 && durationMs - positionMs < FINISHED_REMAINING_MS;
    }

    /** Every saved position: read through {@link #progress()}, which first brings in what {@link #playing} holds. */
    private final SharedPreferences saved;
    /** The latest position of each stream playing now: a small file, so saving it every few seconds is cheap. */
    private final SharedPreferences playing;
    private final SharedPreferences follows;
    private final SharedPreferences settings;

    Store(Context c) {
        saved = c.getSharedPreferences("progress", Context.MODE_PRIVATE);
        playing = c.getSharedPreferences("playing", Context.MODE_PRIVATE);
        follows = c.getSharedPreferences("follows", Context.MODE_PRIVATE);
        settings = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        if (!migrated) { // one-off moves of old data: looked at once per run, not every time a Store is made
            synchronized (WRITE_LOCK) {
                if (!migrated) {
                    keepAccountFollows();
                    keepEndedLive();
                    trimRecent(); // lists from before they were kept to their row's size
                    oneChatMetricSwitch();
                    chattersByService();
                    ownLastCheckedSwitch();
                    migrated = true; // only now: a Store made meanwhile on another thread waits for the moves to finish
                }
            }
        }
    }

    private static volatile boolean migrated;

    /** One switch was for both the pop-up and the corner note until 2026-12-29: off then keeps both off now. */
    private void ownLastCheckedSwitch() {
        if (!settings.getBoolean("liveRefreshInfo", true) && !settings.contains("liveCheckedInfo")) settings.edit().putBoolean("liveCheckedInfo", false).apply();
    }

    /**
     * Streams watched while live and ended since were dropped from Continue watching as if finished (a live
     * save is always 15 s short of its length). Once: they're marked as ended-live entries, so they show again.
     */
    private void keepEndedLive() {
        if (settings.getBoolean("keptEndedLive", false)) return;
        synchronized (WRITE_LOCK) {
            SharedPreferences.Editor e = progress().edit();
            for (Map.Entry<String, ?> en : progress().getAll().entrySet()) {
                try {
                    JSONObject o = new JSONObject(String.valueOf(en.getValue()));
                    if (o.optBoolean("live") || o.optBoolean("ended") || o.optLong("dur") - o.optLong("pos") != 15_000L) continue;
                    o.put("ended", true);
                    e.putString(en.getKey(), o.toString());
                } catch (JSONException ignored) {
                }
            }
            e.apply();
            progressChanged();
            settings.edit().putBoolean("keptEndedLive", true).apply();
        }
    }

    /**
     * Channels that came from a signed-in account or a username import (before 0.5) become ordinary follows, once.
     * Sign-ins are left alone: an old backup brings these lists back, and restoring one must not sign Twitch out.
     */
    private void keepAccountFollows() {
        boolean old = false;
        for (String k : follows.getAll().keySet()) if (k.startsWith("acct_") || k.startsWith("imp_")) old = true;
        if (!old) return;
        List<Followed> all = allFollowed();
        SharedPreferences.Editor e = putFollowed(all);
        for (String k : follows.getAll().keySet()) if (k.startsWith("acct") || k.startsWith("imp")) e.remove(k);
        e.apply();
    }

    // ---------------- settings ----------------

    /** The service a home row is filtered to (null = all), remembered between launches. */
    Service homeFilter(String row) {
        String v = settings.getString("filter_" + row, "");
        for (Service x : Service.values()) if (x.name().equals(v)) return x;
        return null;
    }

    void setHomeFilter(String row, Service s) {
        settings.edit().putString("filter_" + row, s == null ? "" : s.name()).apply();
    }

    boolean chatVisible() {
        return settings.getBoolean("chat", true);
    }

    void setChatVisible(boolean on) {
        settings.edit().putBoolean("chat", on).apply();
    }

    /** Chat replay drawn over the video with no background, instead of in a panel beside it. */
    boolean chatClear() {
        return settings.getBoolean("chatClear", false);
    }

    void setChatClear(boolean on) {
        settings.edit().putBoolean("chatClear", on).apply();
    }

    /** Multi-view picture height for every stream: -1 automatic (by how many are on), 0 best, else e.g. 720. */
    int multiQuality() {
        int h = settings.getInt("mvQuality", -1);
        return Options.qualityIndex(h) >= 0 ? h : -1; // one no longer offered (540p): Auto, as its menu says
    }

    void setMultiQuality(int h) {
        settings.edit().putInt("mvQuality", h).apply();
    }

    /** Multi-view focus layout: one large stream with the rest stacked beside it. */
    boolean multiFocus() {
        return settings.getBoolean("mvFocus", false);
    }

    void setMultiFocus(boolean on) {
        settings.edit().putBoolean("mvFocus", on).apply();
    }

    /** Multi-view with two streams (Grid): side by side, or (default) stacked one above the other. */
    boolean multiSideBySide() {
        return settings.getBoolean("mvSideBySide", false);
    }

    void setMultiSideBySide(boolean on) {
        settings.edit().putBoolean("mvSideBySide", on).apply();
    }

    /** Multi-view: every stream's chat in one, each line marked with its stream (off: the highlighted stream's chat). */
    boolean multiMergeChat() {
        return settings.getBoolean("mvMergeChat", false);
    }

    void setMultiMergeChat(boolean on) {
        settings.edit().putBoolean("mvMergeChat", on).apply();
    }

    /** Which side of the streams that column is on: "right" or "left". */
    String multiChatSide() {
        return "left".equals(settings.getString("mvChatSide", "right")) ? "left" : "right";
    }

    void setMultiChatSide(String side) {
        settings.edit().putString("mvChatSide", "left".equals(side) ? "left" : "right").apply();
    }

    // ---------------- hidden channels: never suggested in Categories, live lists or zapping ----------------

    private static volatile java.util.Set<String> hiddenCache;
    /** Goes up with every change, so a list worked out while one happened isn't kept. */
    private static final java.util.concurrent.atomic.AtomicInteger hiddenGen = new java.util.concurrent.atomic.AtomicInteger();
    /** Held to change what a list kept in memory ({@link #hiddenCache}, {@link #startedLive}) is from, and to keep one that is still right; never while one is worked out. */
    private static final Object CACHE_LOCK = new Object();
    static final Object WRITE_LOCK = new Object();

    private static void hiddenChanged() {
        synchronized (CACHE_LOCK) {
            hiddenGen.incrementAndGet();
            hiddenCache = null;
        }
    }

    /** Clears in-memory caches after a backup restore or sync. */
    static void invalidateCaches() {
        migrated = false; // an old backup may bring old-style data back
        hiddenChanged();
        unfolded = true;
        progressChanged();
    }

    List<Followed> hiddenChannels() {
        return readList(settings.getString("hidden", "[]"));
    }

    /** The hidden channels as the TV and the website list them: in alphabetical order, like the hidden chatters (owner, 2026-12-29). */
    List<Followed> hiddenByName() {
        List<Followed> list = new ArrayList<>(hiddenChannels());
        list.sort((a, b) -> NameList.ORDER.compare(a.name.toLowerCase(java.util.Locale.ROOT), b.name.toLowerCase(java.util.Locale.ROOT)));
        return list;
    }

    boolean isHidden(Channel c) {
        for (Followed f : hiddenChannels()) if (f.key().equalsIgnoreCase(c.key())) return true;
        return false;
    }

    void setHidden(Channel c, boolean hide) {
        setAllHidden(Collections.singletonList(c), hide);
    }

    /** Hides many at once, or shows them again: the list is read and saved once, not once per channel. */
    void setAllHidden(java.util.Collection<Channel> channels, boolean hide) {
        if (channels.isEmpty()) return;
        java.util.Set<String> these = lowerKeys(channels);
        synchronized (WRITE_LOCK) {
            List<Followed> list = hiddenChannels();
            boolean had = list.removeIf(f -> these.contains(f.key().toLowerCase(java.util.Locale.ROOT)));
            if (!hide && !had) return; // none of them was hidden
            if (hide) for (Channel c : channels) list.add(Followed.of(c));
            settings.edit().putString("hidden", toJson(list, settings.getString("hidden", "[]"))).apply();
            hiddenChanged();
        }
    }

    /** Hidden channels' keys, lower case (cached; safe from any thread). */
    private static java.util.Set<String> hiddenKeys() {
        java.util.Set<String> h = hiddenCache;
        if (h == null) {
            int gen = hiddenGen.get();
            h = new java.util.HashSet<>();
            for (Followed f : new Store(Provider.app).hiddenChannels()) h.add(f.key().toLowerCase(java.util.Locale.ROOT));
            synchronized (CACHE_LOCK) {
                if (gen == hiddenGen.get()) hiddenCache = h;
            }
        }
        return h;
    }

    /** Is this channel hidden? Cheap enough for every card. */
    static boolean hidden(Channel c) {
        return c != null && hiddenKeys().contains(c.key().toLowerCase(java.util.Locale.ROOT));
    }

    /** The list without hidden channels (safe from any thread). */
    static List<Channel> dropHidden(List<Channel> list) {
        java.util.Set<String> h = hiddenKeys();
        if (h.isEmpty() || list == null) return list;
        List<Channel> out = new ArrayList<>();
        for (Channel c : list) if (!h.contains(c.key().toLowerCase(java.util.Locale.ROOT))) out.add(c);
        return out;
    }

    // ---------------- more settings ----------------

    /** "home", "last" (the last live channel, if it's live) or "lineup:<name>". */
    String startScreen() {
        return settings.getString("startScreen", "home");
    }

    void setStartScreen(String s) {
        settings.edit().putString("startScreen", s).apply();
    }

    /** Highest quality for a single stream: 0 = best available, else 1080 / 720 / 480. */
    int maxQuality() {
        int h = settings.getInt("maxQuality", 0);
        return Options.qualityIndex(h) >= 0 ? h : 0; // one no longer offered: the best, as its menu says
    }

    void setMaxQuality(int h) {
        settings.edit().putInt("maxQuality", h).apply();
    }

    /** Search & browse: the one service it lists (null: all). */
    Service categoryService() {
        String raw = settings.getString("catService", "");
        if (raw == null || raw.isEmpty()) return null;
        Service s = Service.tryOf(raw);
        return s != null && Provider.usable(s) ? s : null;
    }

    void setCategoryService(Service s) {
        settings.edit().putString("catService", s == null ? "" : s.name()).apply();
    }

    /** Live now order: "viewers", "newest" or "name". */
    String liveSort() {
        return settings.getString("liveSort", "viewers");
    }

    void setLiveSort(String s) {
        settings.edit().putString("liveSort", s).apply();
    }

    /** Chat text size in sp: 11, 13, 16 or 19. */
    int chatSize() {
        return nearest(Options.CHAT_SIZES, settings.getInt("chatSize", 13));
    }

    void setChatSize(int sp) {
        settings.edit().putInt("chatSize", sp).apply();
    }

    /** What's behind chat over the video: one of {@link Options#CHAT_BACKGROUNDS}. */
    int chatBackground() {
        return settings.getInt("chatBackground", android.graphics.Color.TRANSPARENT);
    }

    void setChatBackground(int color) {
        settings.edit().putInt("chatBackground", color).apply();
    }

    /**
     * How often to check who's live (home Live now and live pop-ups). Never under 2 minutes: a check asks every service
     * about everyone followed (owner, 2026-12-29); a shorter time chosen before reads as 2 minutes.
     */
    static final int[] LIVE_CHECK_SECS = {120, 300, 600, 900, 1800};

    static int liveCheckSec() {
        // Always one of the choices, whatever a backup brought: a time of 0 between checks can't be scheduled, and closed the app at every start.
        return nearest(LIVE_CHECK_SECS, Provider.app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).getInt("liveCheckSec", 300));
    }

    void setLiveCheckSec(int sec) {
        settings.edit().putInt("liveCheckSec", sec).apply();
        Alerts.restart();
    }

    /** Home's pop-up while a check runs that nobody asked for: "Checking who's live…". */
    static boolean liveRefreshInfo() {
        return Provider.app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).getBoolean("liveRefreshInfo", true);
    }

    void setLiveRefreshInfo(boolean on) {
        // The other's value is written beside it: off here alone must not look like the old switch for both.
        settings.edit().putBoolean("liveRefreshInfo", on).putBoolean("liveCheckedInfo", settings.getBoolean("liveCheckedInfo", true)).apply();
    }

    /** Home's note at the top right: when it last checked who's live. */
    static boolean liveCheckedInfo() {
        return Provider.app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).getBoolean("liveCheckedInfo", true);
    }

    void setLiveCheckedInfo(boolean on) {
        settings.edit().putBoolean("liveCheckedInfo", on).apply();
    }

    static String liveCheckLabel(int sec) {
        return I18n.f("Every %d min", sec / 60);
    }

    /** How fast "Catch up to live" plays (1.25× to 2×). */
    float catchUpSpeed() {
        float[] offered = Options.CATCH_UP_SPEEDS; // a player takes no speed of 0 or less, should a backup bring one
        return Math.max(offered[0], Math.min(offered[offered.length - 1], settings.getFloat("catchUpSpeed", 1.5f)));
    }

    void setCatchUpSpeed(float s) {
        settings.edit().putFloat("catchUpSpeed", s).apply();
    }

    /** Where chat sits: right, left, top-right, bottom-right, top-left or bottom-left. */
    String chatPosition() {
        return settings.getString("chatPosition", "right");
    }

    void setChatPosition(String p) {
        settings.edit().putString("chatPosition", p).apply();
    }

    /** How much room chat takes: 0 small … 3 extra large. */
    int chatArea() {
        return chatArea(settings.getInt("chatArea", 1));
    }

    void setChatArea(int s) {
        settings.edit().putInt("chatArea", chatArea(s)).apply();
    }

    private static int chatArea(int s) {
        return Math.max(0, Math.min(ChatLayout.WIDTH.length - 1, s));
    }

    boolean liveChat() {
        return settings.getBoolean("liveChat", false);
    }

    void setLiveChat(boolean on) {
        settings.edit().putBoolean("liveChat", on).apply();
    }

    /** Menu language: "auto" follows the TV, or one of {@link I18n#CODES}. */
    String language() {
        return settings.getString("language", "auto");
    }

    void setLanguage(String code) {
        settings.edit().putString("language", code).apply();
    }

    /** Closed captions on YouTube videos (off by default). */
    boolean captions() {
        return settings.getBoolean("captions", false);
    }

    void setCaptions(boolean on) {
        settings.edit().putBoolean("captions", on).apply();
    }

    /** Off until someone turns it on, whatever the TV (owner, 2026-12-29). */
    boolean lowMemory() {
        return settings.getBoolean("lowMemory", false);
    }

    /** Whether to spare memory now: in low memory mode, or for a while after the TV ran short of it. */
    boolean shortOfMemory() {
        return lowMemory() || mayAdjustMemory() && MemoryWatch.isShort();
    }

    /** Not where someone turned low memory mode off: it's left alone there. */
    boolean mayAdjustMemory() {
        return settings.getBoolean("lowMemory", true);
    }

    void setLowMemory(boolean on) {
        settings.edit().putBoolean("lowMemory", on).apply();
        MemoryWatch.tell(this);
        ImageLoader.configure(on);
    }

    boolean autoRecover() {
        return settings.getBoolean("autoRecover", true);
    }

    void setAutoRecover(boolean on) {
        settings.edit().putBoolean("autoRecover", on).apply();
    }

    boolean autoNext() {
        return settings.getBoolean("autoNext", true);
    }

    void setAutoNext(boolean on) {
        settings.edit().putBoolean("autoNext", on).apply();
    }

    /**
     * What happens when a live stream ends without a raid: one of LiveEnd.MODES. Until 2026-12-29 raids had no setting
     * of their own: "Follow the raid" saved here went to the next live channel when there was none.
     */
    String liveEnd() {
        String m = settings.getString("liveEnd", LiveEnd.NEXT);
        return java.util.Arrays.asList(LiveEnd.MODES).contains(m) ? m : LiveEnd.NEXT;
    }

    /** The raids' setting is saved with it: until then that one is read from the old choice here. */
    void setLiveEnd(String m) {
        settings.edit().putString("liveRaid", liveRaid()).putString("liveEnd", m).apply();
    }

    /** What happens when a streamer raids: one of LiveEnd.RAID_MODES. Not chosen yet: as the old setting had it, which left raids alone unless it followed them or showed the choices. */
    String liveRaid() {
        String m = settings.getString("liveRaid", null);
        if (m == null) {
            String old = settings.getString("liveEnd", LiveEnd.RAID);
            m = LiveEnd.NEXT.equals(old) ? LiveEnd.OFF : old;
        }
        return java.util.Arrays.asList(LiveEnd.RAID_MODES).contains(m) ? m : LiveEnd.RAID;
    }

    void setLiveRaid(String m) {
        settings.edit().putString("liveRaid", m).apply();
    }


    /** First seek step when tapping ◀ / ▶ in a past stream: 10, 15 or 30 seconds. */
    int seekStepSec() {
        int s = settings.getInt("seekStep", 10);
        return s == 15 || s == 30 ? s : 10;
    }

    void setSeekStepSec(int sec) {
        settings.edit().putInt("seekStep", sec).apply();
    }

    /** The chat hype map over past streams' seek bar. */
    boolean hypeMap() {
        return settings.getBoolean("hypeMap", true);
    }

    void setHypeMap(boolean on) {
        settings.edit().putBoolean("hypeMap", on).apply();
    }

    /** Twitch past streams: playing on past the parts muted for copyright (off unless switched on). */
    /** Adding and importing leave out channels that have never streamed live ({@link Inactive}); on unless turned off. */
    /** The order of the Following list: one of {@link FollowFilter#SORTS}. */
    String followSort() {
        return FollowFilter.sort(settings.getString("followSort", FollowFilter.BY_SERVICE));
    }

    /** False when that is the order already (nothing is written). */
    boolean setFollowSort(String sort) {
        if (sort.equals(followSort())) return false;
        settings.edit().putString("followSort", sort).apply();
        return true;
    }

    boolean streamersOnly() {
        return settings.getBoolean("streamersOnly", true);
    }

    void setStreamersOnly(boolean on) {
        settings.edit().putBoolean("streamersOnly", on).apply();
    }

    /**
     * With {@link #streamersOnly}: adding and importing also skip channels whose last stream is older than this many
     * days (the clean-up's choices, {@link Inactive#DAYS}); {@link Inactive#NEVER}, the default: no limit, only never.
     */
    int importDays() {
        return Inactive.days(settings.getInt("importDays", Inactive.NEVER), Inactive.NEVER);
    }

    void setImportDays(int days) {
        settings.edit().putInt("importDays", days).apply();
    }

    /** How many {@link SessionLog}s are kept (0: off). */
    int keepSessions() {
        return keepSessions(settings);
    }

    /** The same without making a Store, which can wait for {@link #WRITE_LOCK}: the log asks at every event. */
    static int keepSessions(SharedPreferences settings) {
        return nearestOrNone(SessionLog.KEEP, settings.getInt("keepSessions", SessionLog.DEFAULT));
    }

    void setKeepSessions(int n) {
        settings.edit().putInt("keepSessions", n).apply();
        Workers.run(SessionLog::prune);
    }

    /** How many crash reports are kept (0: off). */
    int keepCrashes() {
        return nearestOrNone(SessionLog.KEEP, settings.getInt("keepCrashes", SessionLog.DEFAULT));
    }

    void setKeepCrashes(int n) {
        settings.edit().putInt("keepCrashes", n).apply();
        Workers.run(Crashes::prune);
    }

    /** Find inactive channels: how many days without a stream ({@link Inactive#DAYS}). */
    int inactiveDays() {
        return Inactive.days(settings.getInt("inactiveDays", Inactive.DEFAULT_DAYS));
    }

    void setInactiveDays(int days) {
        settings.edit().putInt("inactiveDays", days).apply();
    }

    /** Find inactive channels: a channel that has posted a video in those days isn't inactive (off unless chosen). */
    boolean inactiveVideos() {
        return settings.getBoolean("inactiveVideos", false);
    }

    void setInactiveVideos(boolean on) {
        settings.edit().putBoolean("inactiveVideos", on).apply();
    }

    boolean skipMuted() {
        return settings.getBoolean("skipMuted", false);
    }

    void setSkipMuted(boolean on) {
        settings.edit().putBoolean("skipMuted", on).apply();
    }

    /** Each service's lists of names as last read ({@link NameList}, then service): the saved text, and the entries in it. */
    private final String[][] namesText = new String[NameList.values().length][Service.values().length];
    @SuppressWarnings("unchecked")
    private final java.util.Set<String>[][] names = new java.util.Set[NameList.values().length][Service.values().length];

    String namesText(NameList list, Service service) {
        return settings.getString(list.key(service), "");
    }

    /** The entries on {@code service}'s {@code list}, read again only when the saved text changed (asked for every chat line). */
    synchronized java.util.Set<String> names(NameList list, Service service) {
        if (service == null) return Collections.emptySet();
        String text = namesText(list, service);
        int l = list.ordinal(), i = service.ordinal();
        if (!text.equals(namesText[l][i])) {
            names[l][i] = Collections.unmodifiableSet(new java.util.LinkedHashSet<>(list.read(text))); // looked up for every chat line: hashed, in the same order
            namesText[l][i] = text;
        }
        return names[l][i];
    }

    /**
     * Puts what is {@code typed} (one entry) on {@code service}'s {@code list}, or takes it off. The entry as saved;
     * null when it was so already or nothing was typed, and then nothing is saved.
     */
    String setName(NameList list, Service service, String typed, boolean on) {
        String entry = list.entry(typed);
        if (entry.isEmpty()) return null;
        synchronized (WRITE_LOCK) { // chat's own menu and the phone page both change this
            java.util.Set<String> all = list.read(namesText(list, service));
            if (!(on ? all.add(entry) : all.remove(entry))) return null;
            settings.edit().putString(list.key(service), String.join(", ", all)).apply();
        }
        return entry;
    }

    /** Whose list what's typed in Settings goes on: the service picked there last, or the first of {@code services} while that one isn't among them. */
    Service nameService(List<Service> services) {
        return lastService("nameService", services);
    }

    /** The one channels and categories were last added to by name: apart from the chat lists' own, or a chatter could be hidden on the wrong service. */
    Service addService(List<Service> services) {
        return lastService("addService", services);
    }

    void setAddService(Service s) {
        settings.edit().putString("addService", s.name()).apply();
    }

    private Service lastService(String key, List<Service> services) {
        String last = settings.getString(key, "");
        for (Service s : services) if (s.name().equals(last)) return s;
        return services.get(0);
    }

    void setNameService(Service s) {
        settings.edit().putString("nameService", s.name()).apply();
    }

    /** Hidden chatters are kept by service (owner, 2026-12-25): a name is hidden in one service's chat. */
    static String hiddenChattersKey(Service service) {
        return NameList.HIDDEN.key(service);
    }

    String hiddenChattersText(Service service) {
        return namesText(NameList.HIDDEN, service);
    }

    /**
     * There used to be a list for all services too ("hiddenChatters"). Once, and again after an older backup or TV
     * brings it back: its names go into every chat service's own list, so they stay hidden, and the old list goes.
     */
    private void chattersByService() {
        if (!settings.contains(ALL_CHATTERS)) return;
        java.util.Set<String> all = chatterNames(settings.getString(ALL_CHATTERS, ""));
        SharedPreferences.Editor e = settings.edit().remove(ALL_CHATTERS);
        if (!all.isEmpty()) for (Service s : Service.values()) {
            java.util.Set<String> own = chatterNames(hiddenChattersText(s));
            if (s.liveChat() && own.addAll(all)) e.putString(hiddenChattersKey(s), String.join(", ", own));
        }
        e.apply();
    }

    static final String ALL_CHATTERS = NameList.HIDDEN.saved;

    /** Whether a message that answers a hidden chatter is hidden too (owner, 2026-12-25: on unless switched off). */
    static final String HIDE_HIDDEN_REPLIES = "hideHiddenReplies";

    boolean hideHiddenReplies() {
        return settings.getBoolean(HIDE_HIDDEN_REPLIES, true);
    }

    void setHideHiddenReplies(boolean on) {
        if (hideHiddenReplies() != on) settings.edit().putBoolean(HIDE_HIDDEN_REPLIES, on).apply();
    }

    /**
     * A chatter's name as it is saved and compared: no "@" in front, lower case, and a space where it had a comma
     * (commas part the saved names; a channel's name on YouTube or Rumble can have one). The page scripts do the same
     * ({@link WebStream#CHATTER_NAME_JS}).
     */
    static String chatterName(String name) {
        String n = name;
        if (name.indexOf(',') >= 0) {
            // Part by part, not with a pattern: a name comes from chat, and "\\s*,\\s*" takes ever longer over a long
            // run of spaces (code scanning, 2026-12-25).
            StringBuilder b = new StringBuilder(name.length());
            for (String part : name.split(",", -1)) b.append(b.length() == 0 ? "" : " ").append(part.trim());
            n = b.toString();
        }
        n = n.trim();
        return (n.startsWith("@") ? n.substring(1) : n).trim().toLowerCase(java.util.Locale.ROOT);
    }

    static java.util.Set<String> chatterNames(String text) {
        return NameList.HIDDEN.read(text);
    }

    /** Hides the username {@code typed} (as chat shows it) in {@code service}'s chat, or shows it again ({@link #setName}). */
    String setChatterHidden(Service service, String typed, boolean hidden) {
        return setName(NameList.HIDDEN, service, typed, hidden);
    }

    java.util.Set<String> hiddenChatters(Service service) {
        return names(NameList.HIDDEN, service);
    }

    boolean chatterHidden(Service service, String user) {
        if (user == null || user.isEmpty()) return false;
        java.util.Set<String> hidden = hiddenChatters(service);
        if (hidden.isEmpty()) return false;
        String name = chatterName(user);
        if (hidden.contains(name)) return true;
        synchronized (OTHER_NAMES) {
            java.util.Set<String> theirs = OTHER_NAMES.isEmpty() ? null : OTHER_NAMES.get(service.name() + ' ' + name);
            if (theirs != null) for (String other : theirs) if (hidden.contains(other)) return true;
        }
        return false;
    }

    /**
     * The other names a chatter goes by, for the name chat draws: a Rumble account and every channel it writes as, a
     * Twitch login under a name in other letters. Hiding any one of them hides them all, so writing under another is
     * no way around it. Learned from chat as it comes, kept for this run, for the newest {@link #OTHER_NAMES_KEPT} names.
     */
    static void alsoKnownAs(Service service, String drawn, String other) {
        String a = chatterName(drawn), b = chatterName(other);
        if (a.isEmpty() || b.isEmpty() || a.equals(b)) return;
        String of = service.name() + ' ';
        synchronized (OTHER_NAMES) {
            java.util.Set<String> names = OTHER_NAMES.get(of + a), more = OTHER_NAMES.get(of + b);
            if (names != null && names == more) return; // known: nothing to do for the lines that follow
            if (names == null) names = new java.util.HashSet<>();
            names.add(a);
            names.add(b);
            if (more != null) names.addAll(more);
            for (String n : names) OTHER_NAMES.put(of + n, names); // one set for all their names
        }
    }

    static final int OTHER_NAMES_KEPT = 500;
    private static final java.util.Map<String, java.util.Set<String>> OTHER_NAMES = new java.util.LinkedHashMap<String, java.util.Set<String>>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, java.util.Set<String>> eldest) {
            return size() > OTHER_NAMES_KEPT;
        }
    };

    /** Twitch chat: keep messages a moderator removes, dimmed and labelled (off: they go, as on Twitch). */
    boolean showRemoved() {
        return settings.getBoolean("showRemoved", true);
    }

    /** Twitch chat: a red outline around the messages a moderator removes, which then aren't dimmed (only while they're shown). */
    boolean highlightRemoved() {
        return settings.getBoolean("highlightRemoved", false);
    }

    void setShowRemoved(boolean on) {
        settings.edit().putBoolean("showRemoved", on).apply();
    }

    void setHighlightRemoved(boolean on) {
        settings.edit().putBoolean("highlightRemoved", on).apply();
    }

    /** Count chat in the background while it runs, for Chat stats (off: no counting, and no Chat stats options). */
    boolean chatStats() {
        return settings.getBoolean("chatStats", true);
    }

    void setChatStats(boolean on) {
        settings.edit().putBoolean("chatStats", on).apply();
    }

    /** The Chat stats panel over the video. */
    boolean chatStatsShown() {
        return settings.getBoolean("chatStatsShown", false);
    }

    /** The panel is on: chat is read for it even while chat itself is hidden. */
    boolean chatStatsPanel() {
        return chatStats() && chatStatsShown();
    }

    void setChatStatsShown(boolean on) {
        settings.edit().putBoolean("chatStatsShown", on).apply();
    }

    /** Whether the chat stats panel shows {@code metric} for {@code service}: one switch for every service that has it. */
    boolean chatMetricShown(Service service, ChatMetric metric) {
        return metric.supported(service) && chatMetricShown(metric);
    }

    boolean chatMetricShown(ChatMetric metric) {
        return settings.getBoolean(metric.key(), true);
    }

    void setChatMetricShown(ChatMetric metric, boolean visible) {
        settings.edit().putBoolean(metric.key(), visible).apply();
    }

    /**
     * Chat stats rows were switched per service ("chatMetric_KICK_SUBS"); now one switch covers them all
     * ("chatMetric_SUBS"). Once: a row hidden for any service stays hidden (hiding was the only change anyone made:
     * rows start shown), unless its new switch is already set; the old switches and the service chooser go.
     */
    private void oneChatMetricSwitch() {
        SharedPreferences.Editor e = null;
        java.util.Set<String> hide = new java.util.HashSet<>();
        for (Map.Entry<String, ?> en : settings.getAll().entrySet()) {
            String key = en.getKey();
            if (!key.startsWith(ChatMetric.PREFIX) && !key.equals("chatStatsEditor")) continue;
            ChatMetric metric = oldChatMetric(key);
            if (metric == null && !key.equals("chatStatsEditor")) continue;
            if (metric != null && Boolean.FALSE.equals(en.getValue())) hide.add(metric.key());
            if (e == null) e = settings.edit();
            e.remove(key);
        }
        if (e == null) return;
        for (String key : hide) if (!settings.contains(key)) e.putBoolean(key, false);
        e.apply();
    }

    /** The row an old per-service switch was for ("chatMetric_KICK_SUBS": SUBS); null for any other key. */
    static ChatMetric oldChatMetric(String key) {
        if (!key.startsWith(ChatMetric.PREFIX)) return null;
        String rest = key.substring(ChatMetric.PREFIX.length());
        for (Service s : Service.values()) {
            if (!rest.startsWith(s.name() + "_")) continue;
            try {
                return ChatMetric.valueOf(rest.substring(s.name().length() + 1));
            } catch (IllegalArgumentException unknown) {
                return null;
            }
        }
        return null;
    }

    /** How many streams' chat stats are kept in the history (0: none). */
    int chatStatsKeep() {
        return nearestOrNone(ChatStatsHistory.KEEP, settings.getInt("chatStatsKeep", 10));
    }

    void setChatStatsKeep(int n) {
        settings.edit().putInt("chatStatsKeep", Math.max(0, Math.min(50, n))).apply();
        ChatStatsHistory.worker.execute(() -> ChatStatsHistory.trim(Math.max(0, n))); // file work off the main thread
    }

    /** Where the Chat stats panel sits: one of {@link StreamHealth#CORNERS}. */
    String chatStatsPosition() {
        return StreamHealth.corner(settings.getString("chatStatsPosition", "top-left"));
    }

    void setChatStatsPosition(String corner) {
        settings.edit().putString("chatStatsPosition", StreamHealth.corner(corner)).apply();
    }

    /** Even volume: loud and quiet streams at about the same volume (off unless chosen). */
    boolean evenVolume() {
        boolean on = settings.getBoolean("evenVolume", false);
        EvenVolume.on = on;
        return on;
    }

    void setEvenVolume(boolean on) {
        settings.edit().putBoolean("evenVolume", on).apply();
        EvenVolume.on = on;
    }

    /** Past streams: where people clipped, under the seek bar (Kick, Twitch). */
    boolean clipsShown() {
        return settings.getBoolean("clipsShown", true);
    }

    void setClipsShown(boolean on) {
        settings.edit().putBoolean("clipsShown", on).apply();
    }

    /** YouTube: its Most replayed, under the seek bar. */
    boolean replaysShown() {
        return settings.getBoolean("replaysShown", true);
    }

    void setReplaysShown(boolean on) {
        settings.edit().putBoolean("replaysShown", on).apply();
    }

    /** The Stream health panel over the video. */
    boolean healthShown() {
        return settings.getBoolean("healthShown", false);
    }

    void setHealthShown(boolean on) {
        settings.edit().putBoolean("healthShown", on).apply();
    }

    String healthPosition() {
        return StreamHealth.corner(settings.getString("healthPosition", "top-left"));
    }

    void setHealthPosition(String corner) {
        settings.edit().putString("healthPosition", StreamHealth.corner(corner)).apply();
    }

    /** The Device status panel on the player screen (one per screen). */
    boolean deviceShown() {
        return settings.getBoolean("deviceShown", false);
    }

    void setDeviceShown(boolean on) {
        settings.edit().putBoolean("deviceShown", on).apply();
    }

    String devicePosition() {
        return StreamHealth.corner(settings.getString("devicePosition", "bottom-left")); // clear of the bar along the bottom
    }

    void setDevicePosition(String corner) {
        settings.edit().putString("devicePosition", StreamHealth.corner(corner)).apply();
    }

    /** Hide chat bots (Nightbot, StreamElements…) and !commands. */
    boolean hideBots() {
        return settings.getBoolean("hideBots", false);
    }

    void setHideBots(boolean on) {
        settings.edit().putBoolean("hideBots", on).apply();
    }

    /** Badges before chatters' names (Kick and Twitch). */
    boolean chatBadges() {
        return settings.getBoolean("chatBadges", true);
    }

    void setChatBadges(boolean on) {
        settings.edit().putBoolean("chatBadges", on).apply();
    }

    /** The streamer's @name in chat, and replies to them, stand out. */
    boolean streamerMentions() {
        return settings.getBoolean("streamerMentions", true);
    }

    void setStreamerMentions(boolean on) {
        settings.edit().putBoolean("streamerMentions", on).apply();
    }

    /** Support in chat (subs, gifts, tips) stands out. */
    boolean supportHighlight() {
        return settings.getBoolean("supportHighlight", true);
    }

    void setSupportHighlight(boolean on) {
        settings.edit().putBoolean("supportHighlight", on).apply();
    }

    /** The message a streamer or moderator pinned stays at the top of chat (where the service has them: {@link Service#pins}). */
    boolean pinnedMessages() {
        return settings.getBoolean(PINNED_MESSAGES, true);
    }

    void setPinnedMessages(boolean on) {
        if (pinnedMessages() != on) settings.edit().putBoolean(PINNED_MESSAGES, on).apply();
    }

    static final String PINNED_MESSAGES = "pinnedMessages";

    /** The colour of a highlight's outline: the one picked, or its own. */
    int highlightColor(Highlight h) {
        return h.valid(settings.getInt(h.key, h.byDefault));
    }

    void setHighlightColor(Highlight h, int color) {
        // One that isn't offered (a made-up request to the phone page) changes nothing; nor does picking the one it has.
        if (Highlight.offered(color) && highlightColor(h) != color) settings.edit().putInt(h.key, Highlight.saved(color)).apply();
    }

    /** Chatters' profile pictures before their names, where the chat has them (YouTube, Rumble): shown, like badges. */
    boolean chatAvatars() {
        return settings.getBoolean("chatAvatars", true);
    }

    void setChatAvatars(boolean on) {
        settings.edit().putBoolean("chatAvatars", on).apply();
    }

    boolean hideEmoteOnly() {
        return settings.getBoolean("hideEmoteOnly", false);
    }

    void setHideEmoteOnly(boolean on) {
        settings.edit().putBoolean("hideEmoteOnly", on).apply();
    }

    /**
     * Subs, gifts, raids, Bits, paid messages … in chat. It starts out as "Show emote-only messages" was when first asked,
     * and is kept from then on, so hiding emote-only messages later never hides support.
     */
    boolean showSupport() {
        if (settings.contains("showSupport")) return settings.getBoolean("showSupport", true);
        boolean on = showSupport(null, hideEmoteOnly());
        settings.edit().putBoolean("showSupport", on).apply();
        return on;
    }

    static boolean showSupport(Boolean chosen, boolean hideEmoteOnly) {
        return chosen != null ? chosen : !hideEmoteOnly;
    }

    void setShowSupport(boolean on) {
        settings.edit().putBoolean("showSupport", on).apply();
    }

    // ---------------- positions ----------------

    static final class Progress {
        Video video;
        long positionMs;
        long durationMs;
        long updatedAt;
        boolean live; // saved while the stream was still live, so more may have been added since
        /** Watched while live and ended since: kept (until watched on, or marked watched) even when caught up. */
        boolean endedLive;

        boolean finished() {
            return !live && !endedLive && atEnd(positionMs, durationMs);
        }

        boolean resumable() {
            return positionMs >= MIN_RESUME_MS && !finished();
        }

        Progress copy() {
            Progress p = new Progress();
            p.video = video.copy();
            p.positionMs = positionMs;
            p.durationMs = durationMs;
            p.updatedAt = updatedAt;
            p.live = live;
            p.endedLive = endedLive;
            return p;
        }

        float fraction() {
            return durationMs > 0 ? Math.min(1f, positionMs / (float) durationMs) : 0f;
        }
    }

    // Where they're kept. A playing stream saves its position every few seconds, and saving to a file rewrites all of
    // it: so those go to a small file of their own, and into the big one (hundreds of streams, with titles and
    // pictures) every so often and before anything reads or changes it.

    /** How many position saves go by before they're moved into the big file (20 × 15 s: five minutes of one stream). */
    static final int FOLD_EVERY_SAVES = 20;
    /** The small file may hold positions the big one doesn't have yet (not known until looked at, once per run). */
    private static volatile boolean unfolded = true;
    private static int savesSinceFold;

    /** Every saved position, the playing streams' latest ones included. */
    private SharedPreferences progress() {
        if (unfolded) fold();
        return saved;
    }

    private void fold() {
        synchronized (WRITE_LOCK) {
            Map<String, ?> latest = playing.getAll();
            if (!latest.isEmpty()) {
                SharedPreferences.Editor e = saved.edit();
                for (Map.Entry<String, ?> en : latest.entrySet()) {
                    if (en.getValue() instanceof String) e.putString(en.getKey(), (String) en.getValue());
                }
                e.apply();
                playing.edit().clear().apply();
                progressChanged();
            }
            unfolded = false;
            savesSinceFold = 0;
        }
    }

    /**
     * Forgets the positions not yet moved into the saved ones: a restore replaces the saved positions, and these,
     * from before it, would otherwise be moved in on top of what was restored. Called holding {@link #WRITE_LOCK}.
     */
    static void dropUnsavedPositions() {
        synchronized (WRITE_LOCK) {
            Provider.app.getSharedPreferences("playing", Context.MODE_PRIVATE).edit().clear().commit();
            savesSinceFold = 0;
        }
    }

    /** Moves the playing streams' latest positions into the saved ones now, for whatever reads that file as it is (a backup). */
    static void flushPositions() {
        new Store(Provider.app).fold();
    }

    /** Goes up with every change to a saved position, so what was worked out from them meanwhile isn't kept. */
    private static final java.util.concurrent.atomic.AtomicInteger progressGen = new java.util.concurrent.atomic.AtomicInteger();

    private static void progressChanged() {
        synchronized (CACHE_LOCK) {
            progressGen.incrementAndGet();
            startedLive = null;
        }
    }

    /** One saved entry rewritten (by a caller holding WRITE_LOCK). */
    private void putProgress(String key, JSONObject o) {
        progress().edit().putString(key, o.toString()).apply();
        progressChanged();
    }

    Progress get(Video v) {
        String s = progress().getString(v.key(), null);
        if (s == null) return null;
        try {
            Progress p = parse(new JSONObject(s));
            p.video.service = v.service;
            p.video.id = v.id;
            return p;
        } catch (JSONException e) {
            return null;
        }
    }

    /** A saved stream that was watched while live, as read from its entry. */
    private static final class Started {
        final String key;
        final JSONObject o;

        Started(String key, JSONObject o) {
            this.key = key;
            this.o = o;
        }
    }

    /** Those streams, read once and kept until a saved position changes: every live tile asks about its channel. */
    private static volatile List<Started> startedLive;

    private List<Started> startedLive() {
        SharedPreferences all = progress(); // first: it may bring newer positions in
        List<Started> list = startedLive;
        if (list != null) return list;
        int gen = progressGen.get();
        list = new ArrayList<>();
        for (Map.Entry<String, ?> e : all.getAll().entrySet()) {
            if (!(e.getValue() instanceof String)) continue;
            String s = (String) e.getValue();
            if (!s.contains("\"live\":true") && !s.contains("\"ended\":true")) continue; // never watched live
            try {
                list.add(new Started(e.getKey(), new JSONObject(s)));
            } catch (JSONException ignored) {
            }
        }
        synchronized (CACHE_LOCK) {
            if (gen == progressGen.get()) startedLive = list;
        }
        return list;
    }

    /**
     * Your place in a channel's stream that is live now, if you've started watching it (saved while live,
     * not finished); null if none. The newest when there are several. Only looks: nothing is saved from here.
     */
    Progress liveProgressFor(Channel c) {
        return liveProgress(c, null);
    }

    /** The stream a saved entry calls ended is the one on now (it was marked too early): the entry is live again. */
    void markLiveAgain(Channel c) {
        List<String> ended = new ArrayList<>();
        liveProgress(c, ended);
        if (ended.isEmpty()) return;
        synchronized (WRITE_LOCK) {
            for (String key : ended) {
                try {
                    JSONObject o = new JSONObject(progress().getString(key, ""));
                    if (o.optBoolean("live")) continue;
                    o.put("live", true);
                    o.remove("ended");
                    putProgress(key, o);
                } catch (JSONException ignored) { // gone meanwhile
                }
            }
        }
    }

    /** {@code ended}: gets the keys of this stream's entries that are marked ended (null: not wanted). */
    private Progress liveProgress(Channel c, List<String> ended) {
        if (c == null || !c.live) return null;
        Progress best = null;
        String prefix = c.service.name() + ":";
        for (Started e : startedLive()) {
            if (!e.key.startsWith(prefix)) continue;
            JSONObject o = e.o;
            String cid = o.optString("cid", ""), login = o.optString("clogin", "");
            boolean same = (!cid.isEmpty() && cid.equalsIgnoreCase(c.id)) || (!login.isEmpty() && login.equalsIgnoreCase(J.first(c.login, c.id)));
            if (!same) continue;
            long started = o.optLong("started");
            // A YouTube channel can carry several live videos, often without a start time on its listing.
            boolean byId = c.service == Service.YOUTUBE && !c.liveVideoId.isEmpty();
            if (byId && !e.key.equals(prefix + c.liveVideoId)) continue;
            boolean sameStream = byId || started > 0 && c.liveStartedAt > 0 && Math.abs(started - c.liveStartedAt) <= 15 * 60_000L;
            // Another, earlier stream of this channel isn't the one on now.
            if (started > 0 && c.liveStartedAt > 0 && !sameStream) continue;
            Progress p = parse(o);
            if (!p.live) {
                if (!sameStream) continue;
                // Marked ended, but it's the stream that is on now: live again.
                if (ended != null) ended.add(e.key);
                p.live = true;
                p.video.live = true;
                p.endedLive = false;
            }
            if (p.positionMs < MIN_RESUME_MS) continue;
            p.video.service = c.service;
            p.video.id = e.key.substring(prefix.length());
            if (best == null || p.updatedAt > best.updatedAt) best = p;
        }
        return best;
    }

    /** The channel list knows more than a saved entry: the stream may have ended or grown since. */
    Progress getFor(Video v) {
        Progress p = get(v);
        if (p == null) return null;
        if (v.durationMs > p.durationMs) p.durationMs = v.durationMs;
        if (!v.live) p.live = false;
        return p;
    }

    void save(Video v, long positionMs, long durationMs) {
        if (v == null || v.id.isEmpty() || durationMs <= 0) return;
        // A spot in a live stream that can't be played back any more (further back than YouTube keeps: its player lands
        // there when sent to its start) would replace your place with one Resume can't open.
        if (v.live && !Replays.reachable(v.service, Boolean.TRUE, v.startedAt, positionMs, System.currentTimeMillis())) return;
        try {
            JSONObject o = new JSONObject();
            o.put("live", v.live);
            o.put("pos", Math.max(0, Math.min(positionMs, durationMs)));
            o.put("dur", durationMs);
            o.put("at", System.currentTimeMillis());
            putVideo(o, v);
            synchronized (WRITE_LOCK) {
                // Into the small file only: whoever reads the positions next brings it in first.
                playing.edit().putString(v.key(), o.toString()).apply();
                unfolded = true;
                if (!v.live && atEnd(positionMs, durationMs)) {
                    removeWatchLater(v);
                    LeftAt.forget(v); // finished: out of Continue watching, and so is its picture
                }
                if (++savesSinceFold >= FOLD_EVERY_SAVES) {
                    fold();
                    pruneProgress();
                }
            }
        } catch (JSONException ignored) {
        }
    }

    /** Keeps watch positions from growing forever: past 400, only the 300 most recently watched stay. */
    private void pruneProgress() {
        Map<String, ?> all = progress().getAll();
        if (all.size() <= 400) return;
        List<Map.Entry<String, Long>> at = new ArrayList<>();
        for (Map.Entry<String, ?> e : all.entrySet()) at.add(new java.util.AbstractMap.SimpleEntry<>(e.getKey(), savedAt(String.valueOf(e.getValue()))));
        Collections.sort(at, (x, y) -> Long.compare(y.getValue(), x.getValue()));
        SharedPreferences.Editor ed = progress().edit();
        for (int i = 300; i < at.size(); i++) ed.remove(at.get(i).getKey());
        ed.apply();
        progressChanged();
    }

    /** When a saved position (as stored) was last saved; 0 for none. */
    private static long savedAt(String saved) {
        if (saved == null) return 0;
        try {
            return new JSONObject(saved).optLong("at");
        } catch (JSONException e) {
            return 0;
        }
    }

    /** A saved stream turned out to have ended: it isn't live any more (and may be longer). */
    void markEnded(Video v, long durationMs) {
        synchronized (WRITE_LOCK) { // read, change, save: nothing else may save this entry in between
            String s = progress().getString(v.key(), null);
            if (s == null) return;
            try {
                JSONObject o = new JSONObject(s);
                if (!o.optBoolean("live") && durationMs <= o.optLong("dur")) return;
                // Watched while live: it stays in Continue watching after the stream ends, even if you'd caught up.
                if (o.optBoolean("live")) o.put("ended", true);
                o.put("live", false);
                if (durationMs > o.optLong("dur")) o.put("dur", durationMs);
                putProgress(v.key(), o);
            } catch (JSONException ignored) {
            }
        }
    }

    /** Saved pictures from before: Twitch's size placeholders were left half filled in ("-%480x%270"). */
    static String fixThumb(String t) {
        return t.indexOf('%') < 0 ? t : t.replaceAll("-%(\\d+)x%(\\d+)", "-$1x$2");
    }

    /** A saved stream whose picture was missing or still being processed gets the one it has now. */
    private boolean refreshThumb(Video v) {
        if (v.thumb.isEmpty() || v.thumb.contains("/_404/")) return false;
        synchronized (WRITE_LOCK) {
            String s = progress().getString(v.key(), null);
            if (s == null) return false;
            try {
                JSONObject o = new JSONObject(s);
                String old = o.optString("thumb", "");
                if (!old.isEmpty() && !old.contains("/_404/") && !old.contains("%")) return false;
                o.put("thumb", v.thumb);
                putProgress(v.key(), o);
                return true;
            } catch (JSONException e) {
                return false;
            }
        }
    }

    /** A saved stream marked ended that is in fact still live: live again (so Watch live is offered). */
    private boolean reviveLive(Video v) {
        synchronized (WRITE_LOCK) {
            String s = progress().getString(v.key(), null);
            if (s == null) return false;
            try {
                JSONObject o = new JSONObject(s);
                if (o.optBoolean("live") || !o.optBoolean("ended")) return false;
                o.put("live", true);
                o.remove("ended");
                if (v.durationMs > o.optLong("dur")) o.put("dur", v.durationMs);
                putProgress(v.key(), o);
                return true;
            } catch (JSONException e) {
                return false;
            }
        }
    }

    /** A channel's past streams, freshly loaded: saved entries of them learn they've ended, or their full length. */
    boolean updateFrom(List<Video> videos) {
        boolean changed = false;
        if (videos == null) return false;
        long now = System.currentTimeMillis();
        for (Video v : videos) {
            if (refreshThumb(v)) changed = true;
            if (v.live) {
                if (reviveLive(v)) changed = true;
                continue;
            }
            Progress p = get(v);
            // A list that doesn't know who's live shows a running stream as a past one: one that reached
            // the last few minutes may still be going, so it isn't marked ended from here.
            if (p != null && p.live && v.startedAt > 0 && v.startedAt + v.durationMs > now - 10 * 60_000L) continue;
            if (p != null && (p.live || v.durationMs > p.durationMs)) {
                markEnded(v, v.durationMs);
                changed = true;
            }
        }
        return changed;
    }

    void markWatched(Video v) {
        long d = v.durationMs > 0 ? v.durationMs : 1;
        Progress p = get(v);
        if (p != null && p.durationMs > 0) d = Math.max(d, p.durationMs);
        boolean wasLive = v.live;
        v.live = false;
        save(v, d, d);
        v.live = wasLive;
    }

    void clear(Video v) {
        synchronized (WRITE_LOCK) {
            progress().edit().remove(v.key()).apply();
            progressChanged();
        }
        LeftAt.forget(v);
    }

    /** The Continue watching row: the shown services' unfinished streams, newest first, capped to {@link #continueLimit()}. */
    List<Progress> continueWatching() {
        List<Progress> out = allContinueWatching();
        out.removeIf(p -> !Provider.shown(p.video.service)); // before the cap, or a hidden service's streams use it up
        int max = continueLimit();
        if (max > 0 && out.size() > max) return new ArrayList<>(out.subList(0, max));
        return out;
    }

    /** The saved positions as last read, and what Continue watching was made of them: read again only after a change. */
    private static Map<String, ?> readFrom;
    private static List<Progress> readAs = Collections.emptyList();

    /**
     * Adds to {@code seen} (by channel key, as {@link LiveState#key}) when each channel was last watched live on this
     * TV, from the positions saved while its stream was on: proof that it streamed then, whatever its service still shows.
     */
    Map<String, Long> watchedLive(Map<String, Long> seen) {
        for (Progress p : allContinueWatching()) {
            if (p.live || p.endedLive) seen.merge(LiveState.key(Ui.channelOf(p.video)), p.updatedAt, Math::max);
        }
        return seen;
    }

    /** Every stream started and not finished, newest first: also past what the row shows, and of services turned off. */
    List<Progress> allContinueWatching() {
        return resumable(progress().getAll());
    }

    /** Started and not finished, newest first. The caller's to change: they're copies. */
    static List<Progress> resumable(Map<String, ?> saved) {
        synchronized (Progress.class) {
            if (!saved.equals(readFrom)) { // unchanged texts are the same objects, so this is quick
                readAs = parseResumable(saved);
                readFrom = saved;
            }
            List<Progress> out = new ArrayList<>(readAs.size());
            for (Progress p : readAs) out.add(p.copy());
            return out;
        }
    }

    private static List<Progress> parseResumable(Map<String, ?> saved) {
        List<Progress> out = new ArrayList<>();
        for (Map.Entry<String, ?> e : saved.entrySet()) {
            if (!(e.getValue() instanceof String)) continue;
            int colon = e.getKey().indexOf(':');
            Service s = colon < 0 ? null : Service.tryOf(e.getKey().substring(0, colon));
            if (s == null) continue; // a service only a newer version has: the place stays saved under its key
            try {
                Progress p = parse(new JSONObject((String) e.getValue()));
                p.video.service = s;
                p.video.id = e.getKey().substring(colon + 1);
                if (p.resumable()) out.add(p);
            } catch (JSONException ignored) {
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        return out;
    }

    private static Progress parse(JSONObject o) {
        Progress p = new Progress();
        p.positionMs = o.optLong("pos");
        p.durationMs = o.optLong("dur");
        p.updatedAt = o.optLong("at");
        p.live = o.optBoolean("live");
        p.endedLive = o.optBoolean("ended");
        Video v = videoOf(o);
        v.live = p.live;
        if (v.thumb.contains("/_404/")) v.thumb = v.avatar; // Twitch hadn't made a picture yet
        p.video = v;
        return p;
    }

    /** What a saved stream is kept as, wherever it's kept (a position, Watch later): everything but which stream it is. */
    private static void putVideo(JSONObject o, Video v) throws JSONException {
        o.put("title", v.title);
        o.put("cid", v.channelId);
        o.put("clogin", v.channelLogin);
        o.put("name", v.channelName);
        o.put("avatar", v.avatar);
        o.put("thumb", v.thumb);
        o.put("started", v.startedAt);
        o.put("category", v.category);
        o.put("play", v.playUrl);
    }

    /** And read back, with its length ("dur"). */
    private static Video videoOf(JSONObject o) {
        Video v = new Video();
        v.title = o.optString("title", "");
        v.channelId = o.optString("cid", "");
        v.channelLogin = o.optString("clogin", v.channelId);
        v.channelName = o.optString("name", "");
        v.avatar = o.optString("avatar", "");
        v.thumb = fixThumb(o.optString("thumb", ""));
        v.startedAt = o.optLong("started");
        v.durationMs = o.optLong("dur");
        v.category = o.optString("category", "");
        v.playUrl = o.optString("play", "");
        return v;
    }

    // ---------------- follows ----------------

    static final class Followed {
        Service service = Service.KICK;
        String id = "";
        String name = "";
        String avatar = "";

        String key() {
            return service.name() + ":" + id;
        }

        /** The channel as far as a follow knows it (name and picture), for when no check has said more yet. */
        Channel channel() {
            Channel c = new Channel();
            c.service = service;
            c.id = id;
            c.login = id;
            c.name = name;
            c.avatar = avatar;
            return c;
        }

        static Followed of(Channel c) {
            Followed f = new Followed();
            f.service = c.service;
            f.id = c.id;
            f.name = c.name;
            f.avatar = c.avatar;
            return f;
        }
    }

    /** Channels followed in this app. */
    List<Followed> followed() {
        return readList(follows.getString("local", "[]"));
    }

    /** For saving the list in place of the one there (caller holds the lock). */
    private SharedPreferences.Editor putFollowed(List<Followed> list) {
        return follows.edit().putString("local", toJson(list, follows.getString("local", "[]")));
    }

    boolean isFollowed(Channel c) {
        for (Followed f : followed()) if (f.key().equalsIgnoreCase(c.key())) return true;
        return false;
    }

    /** Every followed channel's key, lower case: for checking many channels at once. */
    java.util.Set<String> followedKeys() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (Followed f : followed()) out.add(f.key().toLowerCase(java.util.Locale.ROOT));
        return out;
    }

    void follow(Channel c) {
        followAll(Collections.singletonList(c));
    }

    /** These channels' keys, lower case, as they're compared. */
    private static java.util.Set<String> lowerKeys(java.util.Collection<Channel> channels) {
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (Channel c : channels) keys.add(c.key().toLowerCase(java.util.Locale.ROOT));
        return keys;
    }

    /**
     * Follows many at once (an import): the list is read and saved once, not once per channel. Ones already followed
     * stay as they are. Says whether any was new.
     */
    boolean followAll(java.util.Collection<Channel> channels) {
        if (channels.isEmpty()) return false;
        synchronized (WRITE_LOCK) {
            List<Followed> list = followed();
            java.util.Set<String> have = new java.util.HashSet<>();
            for (Followed f : list) have.add(f.key().toLowerCase(java.util.Locale.ROOT));
            int before = list.size();
            for (Channel c : channels) if (have.add(c.key().toLowerCase(java.util.Locale.ROOT))) list.add(Followed.of(c));
            if (list.size() > before) putFollowed(list).apply();
            return list.size() > before;
        }
    }

    void unfollow(Channel c) {
        unfollowAll(Collections.singletonList(c));
    }

    /** Unfollows many at once (a clean-up): the list is read once, and saved once if any of them was in it. */
    void unfollowAll(java.util.Collection<Channel> channels) {
        if (channels.isEmpty()) return;
        java.util.Set<String> going = lowerKeys(channels);
        synchronized (WRITE_LOCK) {
            List<Followed> list = followed();
            if (list.removeIf(f -> going.contains(f.key().toLowerCase(java.util.Locale.ROOT)))) putFollowed(list).apply();
        }
    }

    // ---------------- followed categories (games) ----------------

    /** Where {@code name} is in a list of names, whatever its capitals; -1 when it isn't. */
    static int nameAt(List<String> names, String name) {
        for (int i = 0; i < names.size(); i++) if (names.get(i).equalsIgnoreCase(name)) return i;
        return -1;
    }

    /** A saved list of names, once each (whatever its capitals), blanks left out. */
    private static List<String> names(JSONArray a) {
        List<String> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            String n = a.optString(i, "").trim();
            if (!n.isEmpty() && nameAt(out, n) < 0) out.add(n);
        }
        return out;
    }

    /** Saved categories as {@link Category#ref}s, once each: one saved by name alone (by a build before a category had a service) is Twitch's. */
    private static List<String> categoryRefs(JSONArray a) {
        List<String> out = new ArrayList<>();
        for (String n : names(a)) {
            String ref = Category.ref(n);
            if (!ref.isEmpty() && nameAt(out, ref) < 0) out.add(ref);
        }
        return out;
    }

    /** Every category followed ({@link Category#ref} each: its service and its name), in the order they were followed. */
    List<String> allCategories() {
        try {
            return categoryRefs(new JSONArray(follows.getString(CATEGORIES, "[]")));
        } catch (JSONException e) {
            return new ArrayList<>();
        }
    }

    /** The categories followed on the services shown: what the screens list (a hidden service's stay followed, as its channels do). */
    List<String> categories() {
        List<String> out = allCategories();
        out.removeIf(c -> !Provider.shown(Category.service(c)));
        return out;
    }

    /** Follows these categories (one, or an import's): read and saved once. Says how many were new. */
    int followCategories(java.util.Collection<String> names) {
        synchronized (WRITE_LOCK) {
            List<String> list = allCategories();
            int before = list.size();
            for (String n : names) {
                String ref = n == null ? "" : Category.ref(n); // a name alone: Twitch's, as it would be read back
                if (!ref.isEmpty() && nameAt(list, ref) < 0) list.add(ref);
            }
            if (list.size() > before) follows.edit().putString(CATEGORIES, new JSONArray(list).toString()).apply();
            return list.size() - before;
        }
    }

    /** Where the categories followed, and their pictures ({@link Category#key} each, as its service gave it), are saved (in the follows file). */
    private static final String CATEGORIES = "categories", CATEGORY_ART = "categoryArt";

    java.util.Map<String, String> categoryArt() {
        return J.stringMap(follows.getString(CATEGORY_ART, "{}"));
    }

    /** Keeps these categories' pictures: only of ones followed, and only when one is new or different. Says whether any was. */
    boolean keepCategoryArt(java.util.Collection<Category> found) {
        synchronized (WRITE_LOCK) {
            List<String> followed = allCategories();
            java.util.Map<String, String> art = categoryArt();
            boolean changed = art.keySet().removeIf(k -> nameAt(followed, k) < 0); // an unfollowed one's goes
            for (Category c : found) {
                if (c.image.isEmpty() || nameAt(followed, c.ref()) < 0) continue;
                changed |= !c.image.equals(art.put(Category.key(c.ref()), c.image));
            }
            if (changed) follows.edit().putString(CATEGORY_ART, new JSONObject(art).toString()).apply();
            return changed;
        }
    }

    /** Unfollows it; a group it was in remembers it, as it does a channel, and shows it again once followed again. False when it wasn't followed. */
    boolean unfollowCategory(String category) {
        String name = Category.ref(category); // as it's saved, however it was sent in
        synchronized (WRITE_LOCK) {
            List<String> list = allCategories();
            int at = nameAt(list, name);
            if (at < 0) return false;
            list.remove(at);
            android.content.SharedPreferences.Editor e = follows.edit().putString(CATEGORIES, new JSONArray(list).toString());
            java.util.Map<String, String> art = categoryArt(); // its picture goes with it
            if (art.remove(Category.key(name)) != null) e.putString(CATEGORY_ART, new JSONObject(art).toString());
            e.apply();
            return true;
        }
    }

    /** Channels a signed-in account followed (before 0.5); only read to keep them. */
    private List<Followed> accountFollowed(Service s) {
        return readList(follows.getString("acct_" + s.name(), "[]"));
    }

    /** Channels imported from a public follow list (before 0.5); only read to keep them. */
    private List<Followed> importedFollowed(Service s) {
        return readList(follows.getString("imp_" + s.name(), "[]"));
    }

    /** Followed channels, without repeats. */
    List<Followed> allFollowed() {
        List<Followed> out = followed();
        for (Service s : Service.values()) {
            List<Followed> more = accountFollowed(s);
            more.addAll(importedFollowed(s));
            for (Followed k : more) {
                boolean dup = false;
                for (Followed f : out) if (f.key().equalsIgnoreCase(k.key())) dup = true;
                if (!dup) out.add(k);
            }
        }
        return out;
    }

    /** Keeps stored names and pictures current when a channel's page is opened. */
    void refreshFollowed(Channel c) {
        refreshFollowedBatch(Collections.singletonMap(c.key().toLowerCase(java.util.Locale.ROOT), c));
    }

    /**
     * Whether a service's answer names the channel: a name that is only its id says nothing, unless it is the name
     * already kept spelt the service's way (Kick's "chess" for a follow typed "Chess"), so every screen shows one spelling.
     */
    static boolean namesIt(Channel c, String kept) {
        return !c.name.isEmpty() && (!c.name.equals(c.id) || c.name.equalsIgnoreCase(kept));
    }

    /** Home already indexes its results by lower-case channel key. Read and write each list at most once. Says whether either changed. */
    boolean refreshFollowedBatch(Map<String, Channel> fresh) {
        if (fresh.isEmpty()) return false;
        synchronized (WRITE_LOCK) {
            List<Followed> list = followed();
            boolean changed = false;
            for (Followed f : list) {
                Channel c = fresh.get(f.key().toLowerCase(java.util.Locale.ROOT));
                if (c != null) {
                    if (namesIt(c, f.name) && !c.name.equals(f.name)) {
                        f.name = c.name;
                        changed = true;
                    }
                    if (!c.avatar.isEmpty() && !c.avatar.equals(f.avatar)) {
                        f.avatar = c.avatar;
                        changed = true;
                    }
                }
            }
            if (changed) putFollowed(list).apply();
            // Also repair a matching entry in Recently watched if it still shows an ID or lacks a picture.
            List<Channel> rec = recentChannels();
            boolean recChanged = false;
            for (Channel r : rec) {
                Channel c = fresh.get(r.key().toLowerCase(java.util.Locale.ROOT));
                if (c != null) {
                    if (namesIt(c, r.name) && (r.name.isEmpty() || r.name.equals(r.id))) {
                        r.name = c.name;
                        recChanged = true;
                    }
                    if (!c.avatar.isEmpty() && r.avatar.isEmpty()) {
                        r.avatar = c.avatar;
                        recChanged = true;
                    }
                }
            }
            if (recChanged) writeRecentChannels(rec);
            return changed || recChanged;
        }
    }

    /**
     * The service a saved entry is of; null for one this version doesn't have (saved by a newer one, whose backup or
     * settings this TV was given). Such an entry is never shown, and {@link #keepUnknown} keeps it for when it's known.
     */
    private static Service serviceOf(JSONObject entry) {
        return Service.tryOf(entry.optString("service", Service.KICK.name()));
    }

    /** Adds to {@code to}, about to be saved over {@code saved}, the entries there whose service isn't known here, as they are. */
    private static void keepUnknown(JSONArray saved, JSONArray to) {
        for (int i = 0; saved != null && i < saved.length(); i++) {
            JSONObject o = saved.optJSONObject(i);
            if (o != null && serviceOf(o) == null) to.put(o);
        }
    }

    private static void keepUnknown(String saved, JSONArray to) {
        try {
            keepUnknown(new JSONArray(saved), to);
        } catch (JSONException ignored) { // unreadable: nothing in it to keep
        }
    }

    private static List<Followed> readList(String json) {
        List<Followed> out = new ArrayList<>();
        if ("[]".equals(json)) return out;
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Followed f = new Followed();
                f.service = serviceOf(o);
                f.id = o.optString("id", "");
                f.name = o.optString("name", f.id);
                f.avatar = o.optString("avatar", "");
                if (f.service != null && !f.id.isEmpty()) out.add(f);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    /** The list as saved in place of {@code saved}. */
    private static String toJson(List<Followed> list, String saved) {
        JSONArray a = new JSONArray();
        try {
            for (Followed f : list) {
                JSONObject o = new JSONObject();
                o.put("service", f.service.name());
                o.put("id", f.id);
                o.put("name", f.name);
                o.put("avatar", f.avatar);
                a.put(o);
            }
        } catch (JSONException ignored) {
        }
        keepUnknown(saved, a);
        return a.toString();
    }

    // ---------------- multi-view line-ups ----------------

    static final class Lineup {
        String name = "";
        boolean focus;
        /** Which side of the streams chat is on; null for line-ups saved before (they keep the current side). */
        String chatSide;
        /** Two streams side by side (else stacked); null: saved without it (they keep the current choice). */
        Boolean sideBySide;
        List<Channel> channels = new ArrayList<>();
        /** Its channels of services this version doesn't have, as saved ({@link #serviceOf}). */
        final JSONArray unknown = new JSONArray();
    }

    List<Lineup> lineups() {
        List<Lineup> out = savedLineups();
        out.removeIf(l -> l.channels.isEmpty());
        return out;
    }

    /** Also those with nothing in them this version can show: for saving them again. */
    private List<Lineup> savedLineups() {
        List<Lineup> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(settings.getString("lineups", "[]"));
            for (int i = 0; i < a.length(); i++) {
                Lineup l = lineupOf(a.getJSONObject(i));
                if (!l.name.isEmpty() && l.channels.size() + l.unknown.length() > 0) out.add(l);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    void saveLineup(Lineup l) {
        if (l == null || l.name.isEmpty() || l.channels.isEmpty()) return;
        synchronized (WRITE_LOCK) {
            List<Lineup> all = savedLineups();
            all.removeIf(x -> x.name.equalsIgnoreCase(l.name));
            all.add(0, l);
            writeLineups(all);
        }
    }

    void deleteLineup(String name) {
        synchronized (WRITE_LOCK) {
            List<Lineup> all = savedLineups();
            all.removeIf(x -> x.name.equalsIgnoreCase(name));
            writeLineups(all);
        }
    }

    private void writeLineups(List<Lineup> list) {
        JSONArray a = new JSONArray();
        try {
            for (Lineup l : list) a.put(lineupJson(l));
        } catch (JSONException ignored) {
        }
        settings.edit().putString("lineups", a.toString()).apply();
    }

    /** A line-up as saved (a saved one, or the last multi-view). */
    static JSONObject lineupJson(Lineup l) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("name", l.name);
        o.put("focus", l.focus);
        if (l.chatSide != null) o.put("chatSide", l.chatSide);
        if (l.sideBySide != null) o.put("sideBySide", l.sideBySide.booleanValue());
        JSONArray channels = channelsJson(l.channels);
        keepUnknown(l.unknown, channels);
        o.put("channels", channels);
        return o;
    }

    /** A channel as saved wherever one is (Recently watched, a line-up): which it is, its name and picture. */
    static JSONObject channelJson(Channel c) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("service", c.service.name());
        o.put("id", c.id);
        o.put("login", c.login);
        o.put("name", c.name);
        o.put("avatar", c.avatar);
        return o;
    }

    /** And read back; null when it doesn't say which channel, or it's of a service this version doesn't have. */
    static Channel channelOf(JSONObject o) {
        Channel c = new Channel();
        c.service = serviceOf(o);
        c.id = o.optString("id", "");
        c.login = o.optString("login", c.id);
        c.name = o.optString("name", c.id);
        c.avatar = o.optString("avatar", "");
        return c.id.isEmpty() || c.service == null ? null : c;
    }

    private static JSONArray channelsJson(List<Channel> list) throws JSONException {
        JSONArray a = new JSONArray();
        for (Channel c : list) a.put(channelJson(c));
        return a;
    }

    /** A saved list of channels, added to {@code out} one by one (so those before a bad entry are there when it throws). */
    private static void channelsOf(JSONArray a, List<Channel> out) throws JSONException {
        for (int i = 0; a != null && i < a.length(); i++) {
            Channel c = channelOf(a.getJSONObject(i));
            if (c != null) out.add(c);
        }
    }

    static Lineup lineupOf(JSONObject o) throws JSONException {
        Lineup l = new Lineup();
        l.name = o.optString("name", "");
        l.focus = o.optBoolean("focus", false);
        if (o.has("chatSide")) l.chatSide = "left".equals(o.optString("chatSide")) ? "left" : "right";
        if (o.has("sideBySide")) l.sideBySide = o.optBoolean("sideBySide");
        channelsOf(o.optJSONArray("channels"), l.channels);
        keepUnknown(o.optJSONArray("channels"), l.unknown);
        return l;
    }

    /**
     * The streams of the last multi-view (two or more), for "When Sidestream starts: last live channel"; null when the
     * last thing watched was one stream.
     */
    Lineup lastMulti() {
        String s = settings.getString("lastMulti", "");
        if (s.isEmpty()) return null;
        try {
            Lineup l = lineupOf(new JSONObject(s));
            return l.channels.size() > 1 ? l : null;
        } catch (JSONException e) {
            return null;
        }
    }

    void setLastMulti(Lineup l) {
        String s = "";
        try {
            if (l != null && l.channels.size() > 1) s = lineupJson(l).toString();
        } catch (JSONException ignored) {
        }
        if (!s.equals(settings.getString("lastMulti", ""))) settings.edit().putString("lastMulti", s).apply();
    }

    // ---------------- follow groups ----------------

    static final class Group {
        String sort = GroupSort.DEFAULT;
        String name = "";
        List<String> keys = new ArrayList<>();
        /** Categories in the group ({@link Category#ref} each): everyone live in one is in the group's row, after its channels. */
        List<String> cats = new ArrayList<>();
    }

    List<Group> groups() {
        List<Group> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(follows.getString("groups", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Group g = new Group();
                g.name = o.optString("name", "");
                String sort = o.optString("sort");
                if (GroupSort.ALL.contains(sort)) g.sort = sort;
                JSONArray ks = o.optJSONArray("keys");
                if (ks != null) for (int j = 0; j < ks.length(); j++) {
                    String k = ks.optString(j, "").toLowerCase(java.util.Locale.ROOT);
                    if (!k.isEmpty() && !g.keys.contains(k)) g.keys.add(k);
                }
                g.cats = categoryRefs(o.optJSONArray("cats"));
                if (!g.name.isEmpty()) out.add(g);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    /** How many of a group's channels are still followed (an unfollowed one is remembered, but not shown or counted). */
    static int countIn(Group g, List<Followed> list) {
        int n = 0;
        for (Followed f : list) if (g.keys.contains(f.key().toLowerCase(java.util.Locale.ROOT))) n++;
        return n;
    }

    void addGroup(String name) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) return;
        synchronized (WRITE_LOCK) {
            List<Group> all = groups();
            for (Group g : all) if (g.name.equalsIgnoreCase(n)) return;
            Group g = new Group();
            g.name = n;
            all.add(g);
            writeGroups(all);
        }
    }

    boolean setGroupSort(String name, String sort) {
        if (!GroupSort.ALL.contains(sort)) return false;
        return updateGroup(name, g -> {
            if (g.sort.equals(sort)) return false;
            g.sort = sort;
            return true;
        });
    }

    static <T> void moveItem(List<T> items, int from, int to) {
        items.add(to, items.remove(from));
    }

    boolean moveGroupMember(String name, Channel source, Channel destination) {
        return updateGroup(name, g -> {
            if (!GroupSort.OWN.equals(g.sort)) return false;
            int from = g.keys.indexOf(LiveState.key(source)), to = g.keys.indexOf(LiveState.key(destination));
            if (from < 0 || to < 0 || from == to) return false;
            moveItem(g.keys, from, to);
            return true;
        });
    }

    private boolean updateGroup(String name, java.util.function.Predicate<Group> edit) {
        synchronized (WRITE_LOCK) {
            List<Group> all = groups();
            for (Group g : all) {
                if (!g.name.equalsIgnoreCase(name)) continue;
                if (!edit.test(g)) return false;
                writeGroups(all);
                return true;
            }
            return false;
        }
    }

    static String groupFilterKey(String name) {
        return "group_" + name.toLowerCase(java.util.Locale.ROOT);
    }

    boolean renameGroup(String name, String to) {
        String next = to.trim();
        if (next.isEmpty()) return false;
        synchronized (WRITE_LOCK) {
            List<Group> all = groups();
            Group target = null;
            for (Group g : all) {
                if (g.name.equalsIgnoreCase(name)) target = g;
                else if (g.name.equalsIgnoreCase(next)) return false;
            }
            if (target == null || target.name.equals(next)) return false;
            moveGroupFilter(target.name, next);
            target.name = next;
            writeGroups(all);
            return true;
        }
    }

    private void moveGroupFilter(String name, String to) {
        String key = "filter_" + groupFilterKey(name);
        if (name.equalsIgnoreCase(to) || !settings.contains(key)) return;
        SharedPreferences.Editor e = settings.edit().remove(key);
        if (to != null) e.putString("filter_" + groupFilterKey(to), settings.getString(key, ""));
        e.apply();
    }

    boolean deleteGroup(String name) {
        synchronized (WRITE_LOCK) {
            List<Group> all = groups();
            if (!all.removeIf(g -> g.name.equalsIgnoreCase(name))) return false;
            moveGroupFilter(name, null);
            writeGroups(all);
            return true;
        }
    }

    boolean setInGroup(String groupName, Channel c, boolean in) {
        return setAllInGroup(groupName, Collections.singletonList(c), in);
    }

    /**
     * Puts many channels in a group at once, or takes them out: the groups are read and saved once, not once per
     * channel. Ones put in are followed too. False when nothing changed.
     */
    boolean setAllInGroup(String groupName, java.util.Collection<Channel> channels, boolean in) {
        if (channels.isEmpty()) return false;
        synchronized (WRITE_LOCK) {
            boolean[] found = {false};
            boolean changed = updateGroup(groupName, g -> {
                found[0] = true; // no such group: nothing is followed for it either
                java.util.Set<String> keys = new java.util.LinkedHashSet<>(g.keys);
                if (in) for (Channel c : channels) keys.add(c.key().toLowerCase(java.util.Locale.ROOT)); // in the order given
                else keys.removeAll(lowerKeys(channels));
                if (keys.size() == g.keys.size()) return false;
                g.keys = new ArrayList<>(keys);
                return true;
            });
            return in && found[0] && followAll(channels) || changed;
        }
    }

    /** Puts a category in a group or takes it out; one put in is followed too, as a channel is. False when nothing changed. */
    boolean setCategoryInGroup(String groupName, String named, boolean in) {
        String category = named == null ? "" : Category.ref(named); // as it's saved, however it was sent in
        if (category.isEmpty() || group(groupName) == null) return false; // no such group: nothing is followed for it either
        boolean changed = updateGroup(groupName, g -> {
            int at = nameAt(g.cats, category);
            if (in == (at >= 0)) return false;
            if (in) g.cats.add(category);
            else g.cats.remove(at);
            return true;
        });
        return in && followCategories(Collections.singletonList(category)) > 0 || changed;
    }

    /** The group of this name (whatever its capitals), or null. */
    Group group(String name) {
        for (Group g : groups()) if (g.name.equalsIgnoreCase(name)) return g;
        return null;
    }

    /** "3 channels", "3 channels · 2 categories", "2 categories": what a group holds, the same wherever a group is listed. */
    static String holds(int channels, int categories) {
        return channels == 0 && categories > 0 ? Categories.count(categories) : Categories.and(I18n.channels(channels), categories);
    }

    /** {@link #holds(int, int)} for a group: its channels still followed, and its categories still followed. */
    static String holds(Group g, List<Followed> followed, List<String> categories) {
        return holds(countIn(g, followed), shownCats(g, categories).size());
    }

    /** A group's categories that are followed (an unfollowed one is remembered, but not shown), in the group's order. */
    static List<String> shownCats(Group g, List<String> followed) {
        List<String> out = new ArrayList<>();
        for (String c : g.cats) if (nameAt(followed, c) >= 0) out.add(c);
        return out;
    }

    List<String> groupsOf(Channel c) {
        String k = c.key().toLowerCase(java.util.Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (Group g : groups()) if (g.keys.contains(k)) out.add(g.name);
        return out;
    }

    private void writeGroups(List<Group> list) {
        JSONArray a = new JSONArray();
        try {
            for (Group g : list) {
                JSONObject o = new JSONObject();
                o.put("name", g.name);
                if (!GroupSort.DEFAULT.equals(g.sort)) o.put("sort", g.sort);
                JSONArray ks = new JSONArray();
                for (String k : g.keys) ks.put(k);
                o.put("keys", ks);
                if (!g.cats.isEmpty()) o.put("cats", new JSONArray(g.cats));
                a.put(o);
            }
        } catch (JSONException ignored) {
        }
        follows.edit().putString("groups", a.toString()).apply();
    }

    // ---------------- home screen rows: order and which are shown ----------------

    static final String[] HOME_ROWS = {"live", "continue", "groups", "categories", "watchlater", "guide", "past", "following", "recent", "lineups"};

    static String homeRowLabel(String id) {
        switch (id) {
            case "continue": return "Continue watching";
            case "watchlater": return "Watch later";
            case "live": return "Live now";
            case "guide": return "Schedule";
            case "categories": return "Categories";
            case "past": return "Past streams";
            case "following": return "Following";
            case "groups": return "Your groups";
            case "recent": return "Recently watched";
            case "lineups": return "Multi-view line-ups";
            default: return id;
        }
    }

    /** Saved order, plus any row added in a later version, after the one it comes after by default. */
    List<String> homeRows() {
        List<String> out = new ArrayList<>();
        for (String id : settings.getString("homeRows", "").split(",")) {
            for (String known : HOME_ROWS) if (known.equals(id) && !out.contains(id)) out.add(id);
        }
        for (int i = 0; i < HOME_ROWS.length; i++)
            if (!out.contains(HOME_ROWS[i])) out.add(i == 0 ? 0 : out.indexOf(HOME_ROWS[i - 1]) + 1, HOME_ROWS[i]);
        return out;
    }

    void setHomeRows(List<String> order) {
        settings.edit().putString("homeRows", String.join(",", order)).apply();
    }

    /** Moves Home's row {@code id} {@code step} places (up: less than 0) in the order saved now, which the TV or the website may have changed since it was drawn; the new order. */
    List<String> moveHomeRow(String id, int step) {
        synchronized (WRITE_LOCK) { // the TV's settings and the phone page both change this
            List<String> now = homeRows(), o = SettingsActivity.movedRow(now, id, step);
            if (!o.equals(now)) setHomeRows(o);
            return o;
        }
    }

    /** Home's rows as they were at first: all shown, in the original order. */
    void resetHomeRows() {
        synchronized (WRITE_LOCK) { // not between another change's read and its save, which would bring back what was
            settings.edit().putString("homeRows", String.join(",", HOME_ROWS)).remove("homeHidden").apply();
        }
    }

    boolean homeRowShown(String id) {
        return !settings.getStringSet("homeHidden", java.util.Collections.emptySet()).contains(id);
    }

    // ---------------- Past streams row on home ----------------

    // Defaults: a row shows 4–5 tiles at a time, so 10–20 fill a couple of screens without loading lots of pictures
    // (Recently watched also checks each channel for live, so it stays small).
    /** How many tiles a row shows: the same choices for every row (Continue watching, Recently watched, Past streams, groups). */
    static final int[] ROW_COUNTS = {5, 10, 20, 50};
    static final int[] CONTINUE_COUNTS = ROW_COUNTS, RECENT_COUNTS = ROW_COUNTS, PAST_COUNTS = ROW_COUNTS, GROUP_TOTALS = ROW_COUNTS;
    /** Most streams from one streamer in a group row (0 = no limit; 1 = each streamer's newest). */
    static final int[] GROUP_PER_STREAMER = {0, 1, 5, 10};

    /** A saved row size from an older version (15, 30, "no limit"…) as the next choice up, so no row gets shorter and Recently watched forgets no one. */
    static int rowCount(int v) {
        if (v > 0) for (int c : ROW_COUNTS) if (c >= v) return c;
        return ROW_COUNTS[ROW_COUNTS.length - 1];
    }

    /** The choice nearest to a saved number (the smaller of two equally near); a 0 among them means "no limit" and is never it. */
    static int nearest(int[] choices, int v) {
        int best = 0;
        for (int c : choices) if (c > 0 && (best == 0 || Math.abs((long) c - v) < Math.abs((long) best - v))) best = c;
        return best;
    }

    /** The same for choices where 0 means "none" or "no limit": anything not over 0 is that. */
    private static int nearestOrNone(int[] choices, int v) {
        return v <= 0 ? 0 : nearest(choices, v);
    }

    int groupTotal() {
        return rowCount(settings.getInt("groupTotal", 20));
    }

    void setGroupTotal(int n) {
        settings.edit().putInt("groupTotal", rowCount(n)).apply();
    }

    int groupPerStreamer() {
        return nearestOrNone(GROUP_PER_STREAMER, settings.getInt("groupPerStreamer", 1)); // an older version's 2 or 3: the nearest step
    }

    void setGroupPerStreamer(int n) {
        settings.edit().putInt("groupPerStreamer", Math.max(0, n)).apply();
    }

    /** How many streamers the Recently watched row shows. */
    int recentLimit() {
        return rowCount(settings.getInt("recentLimit", 10));
    }

    void setRecentLimit(int n) {
        synchronized (WRITE_LOCK) {
            settings.edit().putInt("recentLimit", rowCount(n)).apply();
            trimRecent(); // the list holds what the row shows, no more
        }
    }

    /** Recently watched keeps only as many streamers as its row shows, so History and the row agree. */
    private void trimRecent() {
        synchronized (WRITE_LOCK) {
            List<Channel> all = recentChannels();
            int max = recentLimit();
            if (all.size() <= max) return;
            writeRecentChannels(new ArrayList<>(all.subList(0, max)));
        }
    }
    static final int[] PAST_DAYS = {0, 1, 3, 7, 14, 30};
    /** Most past streams from one service within the row (0 = no limit): steps like the rows' own counts. */
    static final int[] PAST_PER_SERVICE = {0, 5, 10, 20};

    /** How many unfinished streams the Continue watching row shows (resume points beyond it stay). */
    int continueLimit() {
        return rowCount(settings.getInt("continueLimit", 10));
    }

    void setContinueLimit(int n) {
        synchronized (WRITE_LOCK) {
            settings.edit().putInt("continueLimit", rowCount(n)).apply(); // only how many the row shows; resume points stay
        }
    }

    /** How many past streams the home row shows, from every service together, newest first. */
    int pastCount() {
        return rowCount(settings.getInt("pastCount", 20));
    }

    void setPastCount(int n) {
        settings.edit().putInt("pastCount", rowCount(n)).apply();
    }

    /** Only streams from the last N days; 0 = any age. */
    int pastDays() {
        return nearestOrNone(PAST_DAYS, settings.getInt("pastDays", 0));
    }

    void setPastDays(int d) {
        settings.edit().putInt("pastDays", d).apply();
    }

    /** At most N from each service, so one doesn't crowd out the rest; 0 = no limit. */
    int pastPerService() {
        return nearestOrNone(PAST_PER_SERVICE, settings.getInt("pastPerService", 0)); // an older version's 3, 6 or 12: the nearest step
    }

    void setPastPerService(int n) {
        settings.edit().putInt("pastPerService", n).apply();
    }

    /** "Past streams" settings in one string, so the row reloads when they change. */
    String pastSettingsKey() {
        return pastCount() + "/" + pastDays() + "/" + pastPerService();
    }

    /** Whether the Guide, and its row on Home, leave out planned streams that are on: switched by the pill above the Guide's list. */
    boolean guideHideLive() {
        return settings.getBoolean("guideHideLive", true);
    }

    void setGuideHideLive(boolean on) {
        settings.edit().putBoolean("guideHideLive", on).apply();
    }

    /** One switch for Live now and follow groups. */
    boolean watchTogetherCard() {
        return settings.getBoolean("watchTogetherCard", false);
    }

    void setWatchTogetherCard(boolean on) {
        settings.edit().putBoolean("watchTogetherCard", on).apply();
    }

    void setHomeRowShown(String id, boolean shown) {
        synchronized (WRITE_LOCK) { // the TV's settings and the phone page both change this
            java.util.Set<String> h = new java.util.HashSet<>(settings.getStringSet("homeHidden", java.util.Collections.emptySet()));
            if (shown) h.remove(id);
            else h.add(id);
            settings.edit().putStringSet("homeHidden", h).apply();
        }
    }

    /** Changes whenever the order or a shown/hidden choice changes. */
    String homeLayoutKey() {
        StringBuilder b = new StringBuilder();
        for (String id : homeRows()) b.append(id).append(homeRowShown(id) ? "+" : "-").append(',');
        return b.toString();
    }



    // ---------------- clearing history (Settings → History & storage) ----------------

    /** Sizes on the TV, for History & storage (roughly: the saved text, in bytes). */
    static long textBytes(String s) {
        return s == null ? 0 : s.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }

    /** What {@code cont} (Continue watching, as just read) takes: given, so it isn't read again for this. */
    long continueBytes(List<Progress> cont) {
        long n = 0;
        for (Progress p : cont) n += textBytes(p.video.key()) + textBytes(progress().getString(p.video.key(), ""));
        return n;
    }

    long historyBytes() {
        long n = 0;
        for (Map.Entry<String, ?> e : progress().getAll().entrySet()) n += textBytes(e.getKey()) + textBytes(String.valueOf(e.getValue()));
        return n + recentBytes();
    }

    long recentBytes() {
        return textBytes(settings.getString("recentChannels", ""));
    }

    long watchLaterBytes() {
        return textBytes(settings.getString("watchLater", ""));
    }

    long searchesBytes() {
        return textBytes(settings.getString("recentSearches", ""));
    }

    /** Empties Continue watching: unfinished past streams and live streams you left. "Watched" marks stay. */
    int clearContinueWatching() {
        int n = 0;
        synchronized (WRITE_LOCK) {
            SharedPreferences.Editor ed = progress().edit();
            for (Progress p : allContinueWatching()) { // not only what the row shows: older ones would take their place
                ed.remove(p.video.key());
                n++;
            }
            ed.apply();
            progressChanged();
        }
        LeftAt.forgetAll();
        return n;
    }

    /** Every resume point and "watched" mark. */
    void clearWatchHistory() {
        synchronized (WRITE_LOCK) {
            progress().edit().clear().apply();
            progressChanged();
        }
        LeftAt.forgetAll();
    }

    void clearWatchLater() {
        synchronized (WRITE_LOCK) { // not between another change's read and its save, which would bring the list back
            settings.edit().remove("watchLater").apply();
        }
    }

    // ---------------- recent searches ----------------

    List<String> recentSearches() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(settings.getString("recentSearches", "[]"));
            for (int i = 0; i < a.length(); i++) {
                String s = a.optString(i, "").trim();
                if (!s.isEmpty()) out.add(s);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    void addSearch(String query) {
        String q = query == null ? "" : query.trim();
        if (q.length() < 2) return;
        synchronized (WRITE_LOCK) {
            List<String> all = recentSearches();
            all.removeIf(x -> x.equalsIgnoreCase(q));
            all.add(0, q);
            while (all.size() > 12) all.remove(all.size() - 1);
            writeSearches(all);
        }
    }

    void removeSearch(String query) {
        synchronized (WRITE_LOCK) {
            List<String> all = recentSearches();
            all.removeIf(x -> x.equalsIgnoreCase(query));
            writeSearches(all);
        }
    }

    void clearSearches() {
        synchronized (WRITE_LOCK) {
            settings.edit().remove("recentSearches").apply();
        }
    }

    private void writeSearches(List<String> list) {
        JSONArray a = new JSONArray();
        for (String s : list) a.put(s);
        settings.edit().putString("recentSearches", a.toString()).apply();
    }

    // ---------------- recently watched streamers ----------------

    List<Channel> recentChannels() {
        List<Channel> out = new ArrayList<>();
        try {
            channelsOf(new JSONArray(settings.getString("recentChannels", "[]")), out);
        } catch (JSONException ignored) {
        }
        return out;
    }

    void recordWatched(Channel c) {
        if (c == null || c.id.isEmpty()) return;
        synchronized (WRITE_LOCK) {
            List<Channel> all = recentChannels();
            String existingAvatar = "";
            String existingName = "";
            for (int i = all.size() - 1; i >= 0; i--) {
                if (all.get(i).key().equalsIgnoreCase(c.key())) {
                    existingAvatar = all.get(i).avatar;
                    existingName = all.get(i).name;
                    all.remove(i);
                }
            }
            Channel copy = new Channel();
            copy.service = c.service;
            copy.id = c.id;
            copy.login = c.login.isEmpty() ? c.id : c.login;
            copy.name = c.name.isEmpty() ? (existingName.isEmpty() ? c.id : existingName) : c.name;
            copy.avatar = c.avatar.isEmpty() ? existingAvatar : c.avatar;
            all.add(0, copy);
            int max = recentLimit();
            while (all.size() > max) all.remove(all.size() - 1);
            writeRecentChannels(all);
        }
    }

    void removeRecentChannel(Channel c) {
        if (c == null) return;
        synchronized (WRITE_LOCK) {
            List<Channel> all = recentChannels();
            all.removeIf(x -> x.key().equalsIgnoreCase(c.key()));
            writeRecentChannels(all);
        }
    }

    void clearRecentChannels() {
        synchronized (WRITE_LOCK) {
            settings.edit().remove("recentChannels").apply();
        }
    }

    private void writeRecentChannels(List<Channel> list) {
        JSONArray a = new JSONArray();
        try {
            a = channelsJson(list);
        } catch (JSONException ignored) {
        }
        keepUnknown(settings.getString("recentChannels", "[]"), a);
        settings.edit().putString("recentChannels", a.toString()).apply();
    }

    // ---------------- watch later queue ----------------

    List<Video> watchLater() {
        List<Video> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(settings.getString("watchLater", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Video v = videoOf(o);
                v.service = serviceOf(o);
                v.id = o.optString("id", "");
                if (v.service != null && !v.id.isEmpty()) out.add(v);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    boolean inWatchLater(Video v) {
        if (v == null || v.id.isEmpty()) return false;
        for (Video x : watchLater()) if (x.key().equalsIgnoreCase(v.key())) return true;
        return false;
    }

    /** Watch later keeps this many streams. */
    static final int WATCH_LATER_MAX = 40;

    /** Puts it first in Watch later. Says what happened to make room, in the TV's language: "" unless the list was full. */
    String addWatchLater(Video v) {
        if (v == null || v.id.isEmpty()) return "";
        synchronized (WRITE_LOCK) {
            List<Video> all = watchLater();
            all.removeIf(x -> x.key().equalsIgnoreCase(v.key()));
            all.add(0, v);
            boolean full = all.size() > WATCH_LATER_MAX;
            while (all.size() > WATCH_LATER_MAX) all.remove(all.size() - 1);
            writeWatchLater(all);
            return full ? I18n.f("Watch later keeps %d streams. The oldest one was removed", WATCH_LATER_MAX) : "";
        }
    }

    void removeWatchLater(Video v) {
        if (v == null || v.id.isEmpty()) return;
        synchronized (WRITE_LOCK) {
            List<Video> all = watchLater();
            if (all.removeIf(x -> x.key().equalsIgnoreCase(v.key()))) writeWatchLater(all);
        }
    }

    private void writeWatchLater(List<Video> list) {
        JSONArray a = new JSONArray();
        try {
            for (Video v : list) {
                JSONObject o = new JSONObject();
                o.put("service", v.service.name());
                o.put("id", v.id);
                o.put("dur", v.durationMs);
                putVideo(o, v);
                a.put(o);
            }
        } catch (JSONException ignored) {
        }
        keepUnknown(settings.getString("watchLater", "[]"), a);
        settings.edit().putString("watchLater", a.toString()).apply();
    }

    // ---------------- video bookmarks ----------------

    List<Long> bookmarks(Video v) {
        List<Long> out = new ArrayList<>();
        if (v == null || v.id.isEmpty()) return out;
        try {
            JSONObject all = new JSONObject(settings.getString("bookmarks", "{}"));
            JSONArray a = all.optJSONArray(v.key());
            if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.getLong(i));
            Collections.sort(out);
        } catch (JSONException ignored) {
        }
        return out;
    }

    void addBookmark(Video v, long posMs) {
        if (v == null || v.id.isEmpty() || posMs < 0) return;
        synchronized (WRITE_LOCK) {
            List<Long> list = bookmarks(v);
            for (Long x : list) if (Math.abs(x - posMs) < 5000) return; // avoid near-duplicates
            list.add(posMs);
            Collections.sort(list);
            writeBookmarks(v, list);
        }
    }

    void removeBookmark(Video v, long posMs) {
        if (v == null || v.id.isEmpty()) return;
        synchronized (WRITE_LOCK) {
            List<Long> list = bookmarks(v);
            list.remove(posMs);
            writeBookmarks(v, list);
        }
    }

    void clearBookmarks(Video v) {
        if (v == null || v.id.isEmpty()) return;
        synchronized (WRITE_LOCK) {
            writeBookmarks(v, new ArrayList<>());
        }
    }

    /**
     * At most this many streams keep bookmarks (the text is in the settings file, which is read whole and saved whole):
     * bookmarking one more lets go of those of the stream watched longest ago, ones gone from the watch history first.
     */
    static final int BOOKMARKED_STREAMS = 300;

    /** Every stream's bookmarks are one saved text: read, changed and saved under WRITE_LOCK by the callers. */
    private void writeBookmarks(Video v, List<Long> list) {
        try {
            JSONObject all = new JSONObject(settings.getString("bookmarks", "{}"));
            if (list.isEmpty()) all.remove(v.key());
            else {
                if (!all.has(v.key())) keepNewest(all, BOOKMARKED_STREAMS - 1);
                JSONArray a = new JSONArray();
                for (Long ms : list) a.put(ms);
                all.put(v.key(), a);
            }
            settings.edit().putString("bookmarks", all.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    /** Lets go of streams' bookmarks until {@code keep} are left: those watched longest ago first, unwatched (no saved place) before any. */
    private void keepNewest(JSONObject all, int keep) {
        if (all.length() <= keep) return;
        List<Map.Entry<String, Long>> at = new ArrayList<>();
        for (java.util.Iterator<String> it = all.keys(); it.hasNext(); ) {
            String k = it.next();
            at.add(new java.util.AbstractMap.SimpleEntry<>(k, savedAt(progress().getString(k, null))));
        }
        at.sort(Map.Entry.<String, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey()));
        for (int i = 0; i < at.size() - keep; i++) all.remove(at.get(i).getKey());
    }
}

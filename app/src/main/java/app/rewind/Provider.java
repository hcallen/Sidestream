package app.rewind;

import android.content.Context;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** What Sidestream needs from each streaming site. */
abstract class Provider {
    abstract Service service();

    /** Usable right now (set up, and signed in where the site requires it). */
    boolean ready() {
        return true;
    }

    /** Why it isn't ready, for the Accounts screen. */
    String notReadyReason() {
        return "";
    }

    abstract List<Channel> liveNow() throws IOException;

    /** A category's live streams are listed this many at most by a service: one that gave this many has more ({@link CategoryLive.Counts#more}). */
    static final int PAGE = 20;

    /** Live streams in a category or topic across this service; empty if none. */
    List<Channel> liveInCategory(String category) throws IOException {
        return Collections.emptyList();
    }

    /**
     * The same only to count them and who watches, in any language (the one chosen in Search & browse is for its lists):
     * names and pictures may be missing, where they'd take another request.
     */
    List<Channel> liveToCount(String category) throws IOException {
        return liveInCategory(category);
    }

    /**
     * A past stream's category learned since it was listed ("": not yet): YouTube's comes with the video's page, read
     * as it opens. Null where none ever is: the seek bar stops asking.
     */
    String categoryOf(Video v) {
        return null;
    }

    /**
     * This service's categories (games) named like {@code q}, best first; none where it has none to follow
     * ({@link Service#hasCategories}).
     */
    List<Category> searchCategories(String q) throws IOException {
        return Collections.emptyList();
    }

    /** Popular categories on this service, for its menu of them ({@link Browse.Cats#menu}). */
    List<String> topCategories() throws IOException {
        return Collections.emptyList();
    }

    /** Full channel info, including live status. */
    abstract Channel channel(String id) throws IOException;

    /** The channel for playing {@code c}, a listing's: the very stream it names, where a channel can have several on. */
    Channel playbackChannel(Channel c) throws IOException {
        return channel(c.id);
    }

    /**
     * Whether the stream being watched ({@code c}) is still on, for the check on its end. Throws when that can't be
     * told: a failed request never says it's over.
     */
    boolean stillOn(Channel c) throws IOException {
        return channel(c.id).live;
    }

    /** How long this service's answer about a channel is kept and given again: sooner than this, {@link #stillOn} may only repeat itself. 0: asked anew every time. */
    long answerKeptMs() {
        return 0;
    }

    /** The service answered that it has no such channel or page: not the same as no answer, which says nothing about it. */
    static final class NotFound extends IOException {
        NotFound(String why) {
            super(why);
        }
    }

    /** Whether a failed request means the service doesn't have what was asked for (rather than that it couldn't be asked). */
    static boolean missing(IOException e) {
        return e instanceof NotFound || e instanceof Http.HttpError && ((Http.HttpError) e).code == 404;
    }

    /**
     * The channel was found, but not whether it's live (its service keeps that in a list of its own, which didn't
     * answer): a failure for whoever asks about the stream, while its name, picture and past streams are there.
     */
    static final class LiveUnknown extends IOException {
        /** The channel, with nothing said about a live stream. */
        final Channel channel;

        LiveUnknown(Channel channel, IOException why) {
            super(why.getMessage(), why);
            this.channel = channel;
        }

        /** The channel to show: as it was when it was known to be live, else what was found. */
        Channel or(Channel known) {
            return known.live ? known : channel;
        }
    }

    /** A channel looked up for itself (to follow or open it), whether or not its service could say if it's live. */
    static Channel found(Cached.Fetch<Channel> lookUp) throws IOException {
        try {
            return lookUp.get();
        } catch (LiveUnknown e) {
            return e.channel;
        }
    }

    /** Past streams / videos, newest first; the stream in progress (if any) first and marked live. */
    abstract List<Video> videos(Channel c) throws IOException;

    abstract List<Channel> search(String q) throws IOException;

    /** The recording of the channel's current stream, to watch from the start; null if there isn't one. */
    Video liveRecording(Channel c) throws IOException {
        return null;
    }

    /** How many channels a service is asked about together when each takes a request of its own. */
    static final int AT_ONCE = 4;

    /**
     * Live status for followed channels. Returns only those it could load, and a channel the service says it has no
     * more (renamed, banned, deleted) as offline ({@link #gone}). When none could be loaded the service didn't answer:
     * that throws (the first channel's failure), so it isn't taken for a check that found nobody live.
     */
    List<Channel> refresh(List<Store.Followed> list) throws IOException {
        IOException[] failed = new IOException[list.size()];
        List<java.util.concurrent.Callable<Channel>> asks = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Store.Followed f = list.get(i);
            int at = i;
            asks.add(() -> {
                try {
                    return channel(f.id);
                } catch (IOException e) {
                    if (missing(e)) return gone(f);
                    failed[at] = e;
                    throw e;
                }
            });
        }
        List<Channel> out = Workers.atOnce(AT_ONCE, asks);
        out.removeIf(java.util.Objects::isNull);
        if (out.isEmpty() && !list.isEmpty()) {
            for (IOException e : failed) if (e != null) throw e;
            throw new IOException(service().label + " didn't answer");
        }
        return out;
    }

    /**
     * A followed channel its service says it doesn't have (any more): an answer all the same, offline, so a check
     * that asked about it counts as checked and other screens can share it, instead of it being unknown every time.
     */
    static Channel gone(Store.Followed f) {
        Channel c = f.channel();
        c.gone = true; // kept by the check ({@link LiveState#gone}), for the Following list's "not found" choice
        return c;
    }

    /** Whether {@link #schedules} answers here: not where the live check already says what's planned, or nothing does. */
    boolean hasSchedules() {
        return false;
    }

    /** The streams these channels have planned (by id; one is left out when that can't be told). Network. */
    Map<String, List<Planned.Stream>> schedules(List<Store.Followed> list) throws IOException {
        return new java.util.HashMap<>();
    }

    /** The same for a service asked about one channel at a time: an answer is left out when its request failed. */
    static Map<String, List<Planned.Stream>> eachSchedule(List<Store.Followed> list, Schedule of) throws IOException {
        List<java.util.concurrent.Callable<List<Planned.Stream>>> asks = new ArrayList<>();
        for (Store.Followed f : list) asks.add(() -> of.planned(f.id));
        List<List<Planned.Stream>> got = Workers.atOnce(3, asks);
        Map<String, List<Planned.Stream>> out = new java.util.HashMap<>();
        for (int i = 0; i < list.size(); i++) if (got.get(i) != null) out.put(list.get(i).id, got.get(i));
        return out;
    }

    interface Schedule {
        List<Planned.Stream> planned(String id) throws IOException;
    }

    /**
     * Whether {@link #neverStreamed} answers here: on a service where a channel can be videos only, and that says
     * dependably which ones are. Not where every channel is a stream (Kick, Twitch, Vaughn).
     */
    boolean tellsStreamers() {
        return false;
    }

    /**
     * Of these channels (by id), the ones that have never streamed live: nothing live, planned or kept from a stream
     * on their page. One that can't be told (a request failed) isn't among them. {@code answered} hears how many more
     * channels have been asked about, as the answers come. Network.
     */
    java.util.Set<String> neverStreamed(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        return new java.util.HashSet<>();
    }

    /** The same for a service asked about one channel at a time ({@link #each}): {@code streamed} says whether it ever has. */
    static java.util.Set<String> eachNeverStreamed(List<String> ids, Ask<Boolean> streamed, java.util.function.IntConsumer answered) throws IOException {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (Map.Entry<String, Boolean> e : each(ids, streamed, answered).entrySet()) if (!e.getValue()) out.add(e.getKey());
        return out;
    }

    /** A question about one channel, by id; null for "can't be told". */
    interface Ask<T> {
        T of(String id) throws IOException;
    }

    /**
     * Asks about one channel at a time, {@link Inactive#AT_ONCE} together: each channel's answer, without the ones
     * that can't be told (the answer was null, or its request failed). {@code answered} hears of each as it comes.
     */
    static <T> Map<String, T> each(List<String> ids, Ask<T> ask, java.util.function.IntConsumer answered) throws IOException {
        List<java.util.concurrent.Callable<T>> asks = new ArrayList<>();
        for (String id : ids) asks.add(() -> {
            try {
                return ask.of(id);
            } finally {
                answered.accept(1);
            }
        });
        List<T> got = Workers.atOnce(Inactive.AT_ONCE, asks);
        Map<String, T> out = new java.util.HashMap<>();
        for (int i = 0; i < ids.size(); i++) if (got.get(i) != null) out.put(ids.get(i), got.get(i));
        return out;
    }

    /** Whether {@link #lastStreamed} answers here. */
    boolean tellsLastStream() {
        return false;
    }

    /**
     * When each of these channels (by id) last streamed live, in ms since 1970: its newest stream that the service
     * still shows; the time now (or later) for one that is live or has a stream planned; 0 for one that has never
     * streamed, only where {@link #tellsStreamers}. A channel is left out when that can't be told: a request failed, or
     * it keeps none of its past streams. {@code answered} hears how many more channels have been asked about. Network.
     */
    Map<String, Long> lastStreamed(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        return new java.util.HashMap<>();
    }


    /** Whether {@link #lastPosted} answers here: where a channel also posts videos that were never streams (YouTube, Rumble, Odysee). */
    boolean tellsLastVideo() {
        return false;
    }

    /**
     * When each of these channels (by id) last posted a video, in ms since 1970: the newest one the service lists, a
     * past stream's recording included; 0 for a channel with none. One that can't be told (a request failed) is left
     * out. {@code answered} hears how many more channels have been asked about. Network.
     */
    Map<String, Long> lastPosted(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        return new java.util.HashMap<>();
    }

    /**
     * When a past stream from its channel's list ended, in ms since 1970; 0 when it has no date. Twitch, Kick and Rumble
     * date it by its start; YouTube by when its recording was put up, minutes after its end; Odysee and BitChute by its release.
     */
    static long endedAt(Video v) {
        if (v.startedAt <= 0) return 0;
        boolean byStart = v.service == Service.TWITCH || v.service == Service.KICK || v.service == Service.RUMBLE;
        return byStart ? v.startedAt + Math.max(0, v.durationMs) : v.startedAt;
    }

    /**
     * When the newest of these past streams ended (one still live: now), in ms since 1970; null when none has a date.
     * For a service whose list of past streams says each one's start and length (Twitch, Kick).
     */
    static Long lastEnded(List<Video> past) {
        long last = 0;
        for (Video v : past) last = Math.max(last, endedAt(v));
        return last > 0 ? last : null;
    }

    /** Chat replay for past streams, or null if the site doesn't offer it. */
    ChatSource chat(Video v) {
        return null;
    }

    // ---------------- registry ----------------

    static final Map<Service, Provider> all = new EnumMap<>(Service.class);
    static Context app;

    static synchronized void init(Context c) {
        if (app != null) return;
        app = c.getApplicationContext();
        Crashes.install(app);
        MemoryWatch.started(new Store(app));
        ImageLoader.configure(new Store(app).lowMemory());
        if (app instanceof android.app.Application) App.register((android.app.Application) app);
        final java.io.File httpCache = new java.io.File(app.getCacheDir(), "http");
        new Thread(() -> Http.installCache(httpCache), "http-cache").start();
        I18n.set(app, app.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("language", "auto"));
        all.put(Service.BITCHUTE, new BitChuteProvider());
        all.put(Service.KICK, new KickProvider());
        all.put(Service.TWITCH, new TwitchProvider());
        all.put(Service.YOUTUBE, new YouTubeProvider());
        all.put(Service.RUMBLE, new RumbleProvider());
        all.put(Service.ODYSEE, new OdyseeProvider());
        all.put(Service.VAUGHN, new VaughnProvider());
        ServiceIcons.preloadShown();
    }

    static Provider of(Service s) {
        return all.get(s);
    }

    /** Services the viewer chose to see (Settings → Services); all of them by default. */
    static boolean shown(Service s) {
        return app == null || app.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("show_" + s.name(), true);
    }

    static void setShown(Service s, boolean on) {
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("show_" + s.name(), on).apply();
    }

    /** Ready and shown: the services whose streams appear in lists, search and multi-view. */
    static boolean usable(Service s) {
        return shown(s) && of(s).ready();
    }

    // ---------------- stream language ----------------

    /** Languages offered for live lists: ISO code → name. */
    static final String[] LANGUAGES = {"en", "es", "pt", "fr", "de", "it", "ar", "ru", "tr", "pl", "nl", "sv", "ja", "ko", "zh", "hi", "id", "th", "vi", "uk"};

    /** The language chosen for live lists ("" = any). Kick, Odysee and Twitch say what language a stream is in (Service.languages()). */
    static String language() {
        return app == null ? "" : app.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("streamLanguage", "");
    }

    static void setLanguage(String code) {
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("streamLanguage", code == null ? "" : code).apply();
    }

    /** What the language menu offers, in its order: any ("") first, then each language. */
    static List<String> languageChoices() {
        List<String> out = new ArrayList<>();
        out.add("");
        out.addAll(java.util.Arrays.asList(LANGUAGES));
        return out;
    }

    static String languageName(String code) {
        if (code == null || code.isEmpty()) return "Any language";
        return new java.util.Locale(code).getDisplayLanguage(java.util.Locale.ENGLISH);
    }

    /** Is the stream in the chosen language? Streams that don't say are kept. */
    static boolean speaks(Channel c) {
        return speaks(c, language());
    }

    static boolean speaks(Channel c, String want) {
        if (want.isEmpty() || c.language == null || c.language.isEmpty()) return true;
        String l = c.language.toLowerCase(java.util.Locale.ROOT);
        return l.equals(want) || l.startsWith(want + "-") || l.equalsIgnoreCase(languageName(want));
    }

    static List<Provider> readyOnes() {
        List<Provider> out = new ArrayList<>();
        for (Provider p : all.values()) if (p.ready() && shown(p.service())) out.add(p);
        return out;
    }

    static List<Provider> list() {
        return new ArrayList<>(all.values());
    }
}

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

    /** Live streams in a category or topic across this service; empty if none. */
    List<Channel> liveInCategory(String category) throws IOException {
        return Collections.emptyList();
    }

    /** Popular categories on this service, for the Categories screen. */
    List<String> topCategories() throws IOException {
        return Collections.emptyList();
    }

    /** Full channel info, including live status. */
    abstract Channel channel(String id) throws IOException;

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
        return f.channel();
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
        Store.detectMemory(app);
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

    static String languageName(String code) {
        if (code == null || code.isEmpty()) return "Any language";
        return new java.util.Locale(code).getDisplayLanguage(java.util.Locale.ENGLISH);
    }

    /** Is the stream in the chosen language? Streams that don't say are kept. */
    static boolean speaks(Channel c) {
        String want = language();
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

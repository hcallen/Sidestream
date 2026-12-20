package app.rewind;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.regex.Pattern;

/**
 * YouTube: reads public mobile pages and channel feeds ({@link YouTubeWeb}), so it works with no
 * setup or API key. Channel id = "UC…" id; video id = YouTube video id.
 */
final class YouTubeProvider extends Provider {
    private final Cached<List<Channel>> liveList = new Cached<>(20 * 60_000);

    @Override
    Service service() {
        return Service.YOUTUBE;
    }

    @Override
    boolean ready() {
        return true;
    }

    /** Channels seen live lately: checked again on each refresh even without new videos. */
    private final java.util.Set<String> seenLive = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    /** Whether the channels live at the last saved check have been added to {@link #seenLive} (once a launch). */
    private volatile boolean seeded;
    private final Map<String, YouTubeWeb.Page> pageCache = new HashMap<>();
    private final Map<String, Long> pageCachedAt = new HashMap<>();

    /** Where a channel's pages come from: YouTube, unless a test stands in for it. */
    interface Web {
        /** Whether the channel has a stream on now, or one waiting to begin. */
        boolean hasStream(String channelId) throws IOException;

        /** The channel's "streams" or "videos" page. */
        YouTubeWeb.Page channel(String channelId, String tab) throws IOException;
    }

    Web web = new Web() {
        @Override
        public boolean hasStream(String channelId) throws IOException {
            return YouTubeWeb.hasStream(channelId);
        }

        @Override
        public YouTubeWeb.Page channel(String channelId, String tab) throws IOException {
            return YouTubeWeb.channel(channelId, tab);
        }
    };

    /** The time for page reads and checks: the clock, unless a test moves it on. */
    java.util.function.LongSupplier clock = System::currentTimeMillis;

    private YouTubeWeb.Page page(String id) throws IOException {
        synchronized (pageCache) {
            Long at = pageCachedAt.get(id);
            if (at != null && clock.getAsLong() - at < 60_000) return pageCache.get(id);
        }
        YouTubeWeb.Page p = web.channel(id, "streams");
        if (p.videos.isEmpty() && !p.channel.live) {
            // A channel that hasn't streamed: its uploads instead.
            try {
                addUploads(id, p);
            } catch (IOException e) { // whether it's live is known all the same; videos() asks for them again
                p.uploadsMissing = true;
            }
        }
        if (p.channel.live) seenLive.add(id);
        else seenLive.remove(id);
        long now = clock.getAsLong();
        synchronized (pageCache) {
            if (pageCache.size() > 80) {
                pageCache.clear();
                pageCachedAt.clear();
            }
            pageCache.put(id, p);
            pageCachedAt.put(id, now);
        }
        return p;
    }

    private void addUploads(String id, YouTubeWeb.Page p) throws IOException {
        YouTubeWeb.Page v = web.channel(id, "videos");
        p.videos.addAll(v.videos);
        if (p.channel.name.isEmpty()) p.channel = v.channel;
        p.uploadsMissing = false;
    }

    @Override
    List<Channel> liveInCategory(String category) throws IOException {
        if (category == null || category.trim().isEmpty()) return new ArrayList<>();
        List<Channel> out = YouTubeWeb.liveQuery(category.trim());
        for (Channel c : out) c.liveCategory = category.trim();
        return out;
    }

    @Override
    List<Channel> liveNow() throws IOException {
        return new ArrayList<>(liveList.get(YouTubeWeb::liveNow));
    }

    @Override
    Channel channel(String id) throws IOException {
        return page(id).channel.copy();
    }

    @Override
    List<Video> videos(Channel ch) throws IOException {
        YouTubeWeb.Page p = page(ch.id);
        synchronized (p) { // it's kept, and shared by everyone asking
            if (p.uploadsMissing) addUploads(ch.id, p);
            return new ArrayList<>(p.videos);
        }
    }

    @Override
    Video liveRecording(Channel c) throws IOException {
        Channel fresh = c.liveVideoId.isEmpty() ? channel(c.id) : c;
        if (!fresh.live || fresh.liveVideoId.isEmpty()) return null;
        if (!Boolean.TRUE.equals(YouTubeWeb.liveDvr(fresh.liveVideoId))) return null;
        Video v = new Video();
        v.service = Service.YOUTUBE;
        v.id = fresh.liveVideoId;
        v.title = fresh.liveTitle;
        v.live = true;
        v.startedAt = fresh.liveStartedAt > 0 ? fresh.liveStartedAt : YouTubeWeb.knownStartedAt(fresh.liveVideoId);
        v.durationMs = v.startedAt > 0 ? System.currentTimeMillis() - v.startedAt : 0;
        v.thumb = fresh.liveThumb;
        return v.by(fresh);
    }

    @Override
    List<Channel> search(String q) throws IOException {
        return YouTubeWeb.search(q);
    }

    /** How many channel pages one check reads: they are large, and a TV has many other things to load. */
    static final int PAGES = 15;
    /** Where the last check's turn stopped, among the channels live last time and the others with a stream. */
    private final Turn liveTurn = new Turn(), restTurn = new Turn();

    /** The YouTube channels live at the last saved check, so a check after a restart reads their pages too. */
    java.util.function.Supplier<java.util.Collection<String>> savedLive = () -> {
        List<String> out = new ArrayList<>();
        LiveState.Snapshot s = LiveState.read();
        if (s != null) for (Channel c : s.live.values()) if (c.service == Service.YOUTUBE) out.add(c.id);
        return out;
    };

    /** Whose turn it is: goes round a list a few at a time, carrying on after the last one taken even as the list changes. */
    private static final class Turn {
        private String last;
        private int lastAt;

        /** The next {@code n} of the ids; all of them when there are no more than that. */
        List<String> next(List<String> ids, int n) {
            if (ids.size() <= n) return new ArrayList<>(ids);
            int at = ids.indexOf(last); // gone from the list (unfollowed, or went live): from about where it was
            int from = at >= 0 ? at + 1 : Math.min(lastAt, ids.size());
            List<String> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) out.add(ids.get((from + i) % ids.size()));
            if (n > 0) {
                last = out.get(n - 1);
                lastAt = (from + n - 1) % ids.size();
            }
            return out;
        }
    }

    /**
     * Asks of every channel whether it has a stream on or waiting (about 1 KB each). Those that do, and those live last
     * time, get their page read to see which are live and what's on, {@link #PAGES} a check: with more than that they
     * take turns ({@link #pick}). Channels it couldn't check this time (a request failed, or it wasn't their turn) are
     * left out, so they keep what the last check said.
     */
    @Override
    List<Channel> refresh(List<Store.Followed> list) throws IOException {
        java.util.Set<String> wasLive;
        synchronized (seenLive) {
            // Seeded and copied together: a check starting at the same moment sees the saved channels too.
            if (!seeded) {
                seenLive.addAll(savedLive.get());
                seeded = true;
            }
            wasLive = new java.util.HashSet<>(seenLive);
        }
        List<Store.Followed> others = new ArrayList<>();
        List<Callable<Boolean>> asks = new ArrayList<>();
        for (Store.Followed f : list) {
            if (wasLive.contains(f.id)) continue;
            others.add(f);
            asks.add(() -> web.hasStream(f.id));
        }
        List<Boolean> streams = Workers.atOnce(YouTubeWeb.LOOKS_AT_ONCE, asks);
        java.util.Set<String> unknown = new java.util.HashSet<>();
        List<String> live = new ArrayList<>(), rest = new ArrayList<>();
        for (Store.Followed f : list) if (wasLive.contains(f.id)) live.add(f.id);
        for (int i = 0; i < others.size(); i++) {
            if (streams.get(i) == null) unknown.add(others.get(i).id);
            else if (streams.get(i)) rest.add(others.get(i).id);
        }
        List<String> check = pick(live, rest);
        unknown.addAll(live);
        unknown.addAll(rest);
        unknown.removeAll(check); // not their turn this time
        List<Callable<YouTubeWeb.Page>> pageAsks = new ArrayList<>();
        for (String id : check) pageAsks.add(() -> page(id));
        List<YouTubeWeb.Page> got = Workers.atOnce(AT_ONCE, pageAsks);
        Map<String, YouTubeWeb.Page> read = new HashMap<>();
        for (int i = 0; i < check.size(); i++) {
            if (got.get(i) == null) unknown.add(check.get(i));
            else read.put(check.get(i), got.get(i));
        }
        List<Channel> out = new ArrayList<>();
        for (Store.Followed f : list) {
            if (unknown.contains(f.id)) continue;
            YouTubeWeb.Page p = read.get(f.id);
            Channel c = p == null ? null : p.channel.copy();
            if (c == null || !c.live) {
                c = new Channel();
                c.service = Service.YOUTUBE;
                c.id = f.id;
                c.login = f.id;
                c.planned = p == null ? new ArrayList<>() : p.channel.planned; // a planned stream's page is read too
            }
            String resolvedName = c.name;
            String resolvedAvatar = c.avatar;
            c.name = isChannelId(f.name) && !isChannelId(resolvedName) ? resolvedName : J.first(f.name, resolvedName);
            c.avatar = J.first(f.avatar, resolvedAvatar);
            if ((isChannelId(f.name) && !isChannelId(c.name)) || (f.avatar.isEmpty() && !c.avatar.isEmpty())) {
                Channel fixed = c;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> new Store(Provider.app).refreshFollowed(fixed));
            }
            out.add(c);
        }
        return out;
    }

    /**
     * The channels whose pages this check reads: those live last time first, then the others with a stream. When there
     * are more than a check reads, each group takes turns from where the last check stopped, so every channel comes up.
     */
    synchronized List<String> pick(List<String> live, List<String> rest) {
        List<String> out = liveTurn.next(live, PAGES);
        out.addAll(restTurn.next(rest, PAGES - out.size()));
        return out;
    }

    private static final Pattern CHANNEL_ID = Pattern.compile("UC[\\w-]{22}");
    private static final Pattern SITE_LINK = Pattern.compile("^(?:https?://)?(?:www\\.|m\\.)?youtube\\.com/", Pattern.CASE_INSENSITIVE);

    private static boolean isChannelId(String s) {
        return s == null || s.isEmpty() || CHANNEL_ID.matcher(s).matches();
    }

    /**
     * What names a channel in "@handle", a channel link (with or without https://) or a UC… id: the id, or the
     * channel's page on YouTube ("@handle", "c/Name", "user/Name").
     */
    static String channelPath(String input) {
        String s = J.linkName(input, SITE_LINK, "");
        if (s.startsWith("channel/")) s = s.substring(8);
        String kind = s.startsWith("c/") ? "c/" : s.startsWith("user/") ? "user/" : "";
        s = kind + J.before(s.substring(kind.length()), "/?#");
        return kind.isEmpty() && !CHANNEL_ID.matcher(s).matches() && !s.startsWith("@") ? "@" + s : s;
    }

    /** Resolves "@handle", a channel link or a UC… id to a channel with its real name and picture. */
    Channel resolveChannel(String input) throws IOException {
        String s = channelPath(input);
        return CHANNEL_ID.matcher(s).matches() ? channel(s) : YouTubeWeb.resolveChannel(s);
    }

    /** Resolves "@handle", a channel link or a UC… id to a channel id. */
    String resolve(String input) throws IOException {
        return resolveChannel(input).id;
    }
}

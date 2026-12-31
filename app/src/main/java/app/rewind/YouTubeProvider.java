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

    /** Where a channel's pages come from: YouTube, unless a test stands in for it. */
    interface Web {
        /** What {@link #streamVideo} says when there is a stream but it doesn't say which video. */
        String UNNAMED = "?";

        /** Whether the channel has a stream on now, or one waiting to begin. */
        boolean hasStream(String channelId) throws IOException;

        /** The video of that stream (on now, or waiting to begin); "" when there's none. */
        default String streamVideo(String channelId) throws IOException {
            return hasStream(channelId) ? UNNAMED : "";
        }

        /** The channel's "streams" or "videos" page. */
        YouTubeWeb.Page channel(String channelId, String tab) throws IOException;

        /** Whether this video is a stream that is on now. */
        default boolean stillLive(String videoId) throws IOException {
            return YouTubeWeb.stillLive(videoId);
        }

        /** The channel's feed of live streams; null when it has none ({@link YouTubeWeb#streams}). */
        default String streams(String channelId) throws IOException {
            return YouTubeWeb.streams(channelId);
        }

        /** The channel's feed of everything it posts; null when it has none ({@link YouTubeWeb#uploads}). */
        default String uploads(String channelId) throws IOException {
            return YouTubeWeb.uploads(channelId);
        }
    }

    Web web = new Web() {
        @Override
        public boolean hasStream(String channelId) throws IOException {
            return YouTubeWeb.hasStream(channelId);
        }

        @Override
        public String streamVideo(String channelId) throws IOException {
            return YouTubeWeb.streamVideo(channelId);
        }

        @Override
        public YouTubeWeb.Page channel(String channelId, String tab) throws IOException {
            return YouTubeWeb.channel(channelId, tab);
        }
    };

    /** The time for page reads and checks: the clock, unless a test moves it on. */
    java.util.function.LongSupplier clock = System::currentTimeMillis;

    /**
     * Each channel's page read in the last minute, the least recently used going first. One read of a page at a time:
     * a check asking while another reads it waits and takes that read.
     */
    private final Recent<YouTubeWeb.Page> pages = new Recent<>(80, PAGE_KEPT_MS);
    private static final long PAGE_KEPT_MS = 60_000;

    @Override
    long answerKeptMs() {
        return PAGE_KEPT_MS;
    }

    private YouTubeWeb.Page page(String id) throws IOException {
        return pages.fetch(id, clock, () -> readPage(id));
    }

    /** Reads the channel's page (over 1 MB), to be kept a minute ({@link #pages}). */
    private YouTubeWeb.Page readPage(String id) throws IOException {
        YouTubeWeb.Page p = web.channel(id, "streams");
        if (p.videos.isEmpty() && p.channel.live) p.uploadsMissing = true; // no past streams kept: videos() asks for its uploads, the live check has no use for them
        else if (p.videos.isEmpty()) {
            // A channel that hasn't streamed: its uploads instead.
            try {
                addUploads(id, p);
            } catch (IOException e) { // whether it's live is known all the same; videos() asks for them again
                p.uploadsMissing = true;
            }
        }
        if (p.channel.live) seenLive.add(id);
        else seenLive.remove(id);
        return p;
    }

    private void addUploads(String id, YouTubeWeb.Page p) throws IOException {
        YouTubeWeb.Page v = web.channel(id, "videos");
        p.videos.addAll(v.videos);
        if (p.channel.name.isEmpty() && !p.channel.live) p.channel = v.channel;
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
    String categoryOf(Video v) {
        return YouTubeWeb.category(v.id);
    }

    @Override
    List<Channel> liveNow() throws IOException {
        return new ArrayList<>(liveList.get(YouTubeWeb::liveNow));
    }

    @Override
    Channel channel(String id) throws IOException {
        return page(id).channel.copy();
    }

    /**
     * The channel for a player that opened one of its streams. A channel can have several on at once, and its page puts
     * any of them first: the opened one stays the one playing while it's on (an unlisted one isn't on the channel's page,
     * so it's asked about itself, also when the page has none on). Ended, or none opened: the channel's first stream.
     */
    @Override
    Channel playbackChannel(Channel c) throws IOException {
        YouTubeWeb.Page p = page(c.id);
        Channel first = p.channel.copy();
        if (c.liveVideoId.isEmpty() || first.liveVideoId.equals(c.liveVideoId)) return first;
        for (Channel l : p.alsoLive) if (l.liveVideoId.equals(c.liveVideoId)) return l.copy();
        if (!web.stillLive(c.liveVideoId)) return first;
        first.live = true;
        first.liveVideoId = c.liveVideoId;
        first.liveTitle = c.liveTitle;
        first.liveThumb = c.liveThumb;
        first.liveStartedAt = c.liveStartedAt;
        first.viewers = c.viewers;
        return first;
    }

    /** An unlisted stream isn't on its channel's page: that says it's over only when the stream's own page does too. */
    @Override
    boolean stillOn(Channel c) throws IOException {
        return super.stillOn(c) || !c.liveVideoId.isEmpty() && web.stillLive(c.liveVideoId);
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

    @Override
    boolean tellsStreamers() {
        return true;
    }

    @Override
    java.util.Set<String> neverStreamed(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        return eachNeverStreamed(ids, id -> web.streams(id) != null, answered);
    }

    @Override
    boolean tellsLastStream() {
        return true;
    }

    /** One request for each channel's feed of streams (about 30 KB), and a small one more where its newest is a day old or more. */
    @Override
    Map<String, Long> lastStreamed(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        return each(ids, this::lastStreamed, answered);
    }

    /**
     * When the channel last streamed: its feed's newest stream, unless that is a day old or more and one is on now (a
     * stream that runs for weeks keeps the day it began) or waiting to begin. 0 when it has no feed; null when the feed
     * lists nothing it shows.
     */
    Long lastStreamed(String id) throws IOException {
        String feed = web.streams(id);
        if (feed == null) return 0L;
        long newest = YouTubeWeb.newestStream(feed), now = clock.getAsLong();
        if (newest > now - LiveState.DAY_MS) return newest;
        if (web.hasStream(id)) return now;
        return newest > 0 ? newest : null;
    }

    @Override
    boolean tellsLastVideo() {
        return true;
    }

    /** One small request for each channel: the feed of what it posts, read as the streams' feed is. */
    @Override
    Map<String, Long> lastPosted(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        return each(ids, id -> {
            String feed = web.uploads(id);
            return feed == null ? 0L : YouTubeWeb.newestStream(feed);
        }, answered);
    }

    /** How many channel pages one check reads: they are large, and a TV has many other things to load. */
    static final int PAGES = 15;
    /** How many of those are kept for channels with a stream that weren't live last time, however many were: one that goes live is found. */
    static final int NEW_PAGES = 4;
    /** Where the last check's turn stopped, among the channels live last time and the others with a stream. */
    private final Turn liveTurn = new Turn(), restTurn = new Turn();

    /** A channel's stream that is still to begin, as its page said: its video, the streams planned, and the first's start. */
    private static final class Waiting {
        final String video;
        final List<Planned.Stream> planned;
        final long startsAt;

        Waiting(String video, List<Planned.Stream> planned) {
            this.video = video;
            this.planned = new ArrayList<>(planned);
            long first = Long.MAX_VALUE;
            for (Planned.Stream s : planned) first = Math.min(first, s.at);
            startsAt = first;
        }
    }

    /** How close to a waiting stream's start its page is read again every check, in case it begins. */
    static final long NEAR_MS = 15 * 60_000L;
    /**
     * Channels whose stream waits to begin, by id, kept {@link #WAITING_MS}: while their stream is the same and not near
     * its start, their page isn't read every check (a channel with a stream planned for next week, or a waiting room
     * kept up for months, would otherwise cost a page of over 1 MB each time). Read again after that in any case, in
     * case it began early.
     */
    private final Recent<Waiting> waiting = new Recent<>(200, WAITING_MS);
    static final long WAITING_MS = 30 * 60_000L;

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
        List<Callable<String>> asks = new ArrayList<>();
        for (Store.Followed f : list) {
            if (wasLive.contains(f.id)) continue;
            others.add(f);
            asks.add(() -> web.streamVideo(f.id));
        }
        List<String> streams = Workers.atOnce(YouTubeWeb.LOOKS_AT_ONCE, asks);
        java.util.Set<String> unknown = new java.util.HashSet<>();
        List<String> live = new ArrayList<>(), rest = new ArrayList<>();
        Map<String, String> videoOf = new HashMap<>();
        Map<String, List<Planned.Stream>> stillWaiting = new HashMap<>();
        long now = clock.getAsLong();
        for (Store.Followed f : list) if (wasLive.contains(f.id)) live.add(f.id);
        for (int i = 0; i < others.size(); i++) {
            String id = others.get(i).id, video = streams.get(i);
            if (video == null) unknown.add(id);
            else if (!video.isEmpty()) {
                Waiting w = waiting.get(id, now);
                // The same stream its page said is still to begin, and not about to: as the page said then.
                if (w != null && w.video.equals(video) && w.startsAt - now > NEAR_MS) stillWaiting.put(id, w.planned);
                else {
                    rest.add(id);
                    videoOf.put(id, video);
                }
            }
        }
        List<String> check = pick(live, rest);
        unknown.addAll(live);
        unknown.addAll(rest);
        unknown.removeAll(check); // not their turn this time
        List<Callable<YouTubeWeb.Page>> pageAsks = new ArrayList<>();
        java.util.Set<String> gone = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
        for (String id : check) pageAsks.add(() -> {
            try {
                return page(id);
            } catch (IOException e) {
                if (missing(e)) { // YouTube has no such channel (any more): offline, not unknown
                    seenLive.remove(id);
                    gone.add(id);
                }
                throw e;
            }
        });
        List<YouTubeWeb.Page> got = Workers.atOnce(AT_ONCE, pageAsks);
        Map<String, YouTubeWeb.Page> read = new HashMap<>();
        for (int i = 0; i < check.size(); i++) {
            String id = check.get(i);
            YouTubeWeb.Page p = got.get(i);
            if (p == null) {
                if (!gone.contains(id)) unknown.add(id);
                continue;
            }
            read.put(id, p);
            String video = videoOf.get(id);
            if (video != null && !video.equals(Web.UNNAMED) && !p.channel.live && !p.channel.planned.isEmpty())
                waiting.put(id, new Waiting(video, p.channel.planned), now);
        }
        List<Channel> out = new ArrayList<>();
        for (Store.Followed f : list) {
            if (unknown.contains(f.id)) continue;
            if (gone.contains(f.id)) {
                out.add(gone(f));
                continue;
            }
            YouTubeWeb.Page p = read.get(f.id);
            Channel c = p == null ? null : p.channel.copy();
            if (c == null || !c.live) {
                c = new Channel();
                c.service = Service.YOUTUBE;
                c.id = f.id;
                c.login = f.id;
                List<Planned.Stream> still = stillWaiting.get(f.id);
                // A planned stream's page is read too (or was, and it hasn't changed since).
                c.planned = p != null ? p.channel.planned : still != null ? new ArrayList<>(still) : new ArrayList<>();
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
     * The channels whose pages this check reads: those live last time first, then the others with a stream, which
     * always have {@link #NEW_PAGES} of them (or as many as they need). When there are more than a check reads, each
     * group takes turns from where the last check stopped, so every channel comes up.
     */
    synchronized List<String> pick(List<String> live, List<String> rest) {
        List<String> out = liveTurn.next(live, PAGES - Math.min(NEW_PAGES, rest.size()));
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

package app.rewind;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * BitChute, read from the public API its own site uses (api.bitchute.com, plain JSON requests, no sign-in).
 * Who's live comes from one list of every stream on now; a live stream plays from the HLS address on its
 * public embed page, and past videos from their MP4 files (looked up when played). BitChute has no live chat.
 * Channel id = BitChute's channel id; login = its short name (url slug) when known.
 */
final class BitChuteProvider extends Provider {
    static final String SITE = "https://www.bitchute.com";
    private static final String API = "https://api.bitchute.com/api/beta";
    private static final String LIVE = "https://api.bitchute.com/api/beta9/cache/livestreams";
    private static final Pattern EMBED_HLS = Pattern.compile("media_url\\s*=\\s*'(https://[^'\\s]+)'");
    private static final Pattern ID = Pattern.compile("[\\w-]{1,64}");
    private static final Pattern SITE_LINK = Pattern.compile("(?i)^(https?://)?([a-z]+\\.)?bitchute\\.com/channel/");

    @Override
    Service service() {
        return Service.BITCHUTE;
    }

    private static JSONObject post(String path, JSONObject body) throws IOException {
        return Http.postJson(API + path, body);
    }

    // ---------------- live ----------------

    /** How many streams the live rows and Search get: each is checked to be sending video, a request apiece. */
    static final int SHOWN = 40;
    /** The list, kept for a minute. One fetch at a time: the home screen and Search asking together share it. */
    private final Cached<Live> checkedNow = new Cached<>(LIVE_KEPT_MS);
    private static final long LIVE_KEPT_MS = 60_000;
    /**
     * The same list with no stream looked at yet (one request), for a check of who's live among followed channels:
     * it looks at just theirs, not at the {@link #SHOWN} most watched (two requests apiece) every few minutes.
     */
    private final Cached<Live> bareNow = new Cached<>(LIVE_KEPT_MS);

    @Override
    long answerKeptMs() {
        return LIVE_KEPT_MS;
    }

    /** BitChute's list of every stream on now: BitChute, unless a test stands in for it. */
    Cached.Fetch<JSONArray> onNow = () -> Http.postJson(LIVE, new JSONObject()).optJSONArray("videos");
    /** Where a stream's playlist is: BitChute, unless a test stands in for it. */
    Address address = BitChuteProvider::liveUrl;

    /** BitChute's streams on now. */
    static final class Live {
        /** The most watched ones that are sending video, most watched first. */
        final List<Channel> shown;
        /**
         * Whether a channel is live, by channel id: the shown ones and every other listed stream. The others (past the
         * shown ones, or too slow to tell) aren't known to be sending video yet (no playUrl): {@link #sendingNow} and
         * {@link #followed} look when asked.
         */
        final Map<String, Channel> byChannel = new java.util.concurrent.ConcurrentHashMap<>();

        /** {@code listed}: every stream but the ones found to be sending nothing. */
        Live(List<Channel> listed, List<Channel> shown) {
            this.shown = shown;
            for (Channel c : shown) byChannel.putIfAbsent(c.id, c);
            for (Channel c : listed) byChannel.putIfAbsent(c.id, c);
        }
    }

    /** Everything live on BitChute now (one request, kept for a minute); the most watched first. */
    @Override
    List<Channel> liveNow() throws IOException {
        return new ArrayList<>(live().shown);
    }

    private Live live() throws IOException {
        return checkedNow.get(() -> sending(listed(onNow.get()), address));
    }

    /** Who's live on BitChute, for asking about particular channels: the live rows' list when it's fresh, else the bare list. */
    private Live listedNow() throws IOException {
        Live checked = checkedNow.peek(); // its streams already looked at
        return checked != null ? checked : bareNow.get(() -> new Live(listed(onNow.get()), new ArrayList<>()));
    }

    /** Every stream in BitChute's list that is for everyone, the most watched first. An answer without its list (null) throws: it doesn't say nobody is live. */
    static List<Channel> listed(JSONArray vs) throws IOException {
        if (vs == null) throw new IOException("BitChute didn't answer");
        List<Channel> out = new ArrayList<>();
        for (int i = 0; i < vs.length(); i++) {
            JSONObject v = vs.optJSONObject(i);
            if (v == null || !forEveryone(v)) continue;
            JSONObject ch = v.optJSONObject("channel");
            if (ch == null || !ID.matcher(J.str(ch, "channel_id")).matches()) continue;
            Channel c = new Channel();
            c.service = Service.BITCHUTE;
            c.id = J.str(ch, "channel_id");
            c.login = c.id;
            c.name = J.first(J.str(ch, "channel_name"), c.id);
            c.avatar = J.str(ch, "thumbnail_url");
            markLive(c, v);
            out.add(c);
        }
        java.util.Collections.sort(out, (x, y) -> Long.compare(y.viewers, x.viewers));
        return out;
    }

    /** Where a live stream's playlist is, by video id: {@link #liveUrl}, unless a test stands in for BitChute. */
    interface Address {
        /** Throws {@link NotSending} when it has none; any other failure says nothing about the stream. */
        String of(String videoId) throws IOException;
    }

    /**
     * Checks the most watched streams, a few at a time: BitChute's list also has some that are "live" with nothing to
     * play (its own player can't play them either), which are left out. Each one sending video keeps its playlist
     * address; one that failed or is too slow to tell isn't shown, but stays in the list of who's live, unchecked.
     */
    static Live sending(List<Channel> listed, Address address) throws IOException {
        List<Channel> first = listed.subList(0, Math.min(SHOWN, listed.size()));
        List<java.util.concurrent.Callable<String>> looks = new ArrayList<>();
        for (Channel c : first) looks.add(() -> {
            try {
                return address.of(c.liveVideoId);
            } catch (NotSending none) {
                return "";
            }
        });
        List<String> urls = Workers.atOnce(6, looks, 15_000);
        List<Channel> shown = new ArrayList<>(), all = new ArrayList<>(listed);
        for (int i = 0; i < first.size(); i++) {
            Channel c = first.get(i);
            String u = urls.get(i);
            if (u == null) continue;
            if (u.isEmpty()) all.remove(c);
            else {
                c.playUrl = u;
                shown.add(c);
            }
        }
        if (shown.isEmpty() && urls.contains(null)) throw new IOException("BitChute didn't answer"); // not "nothing is live"
        return new Live(all, shown);
    }

    /** Not marked by BitChute as only for adults or as shocking. */
    private static boolean forEveryone(JSONObject o) {
        String s = J.str(o, "sensitivity_id");
        return s.isEmpty() || s.equals("normal");
    }

    private static void markLive(Channel c, JSONObject v) {
        c.live = true;
        c.liveTitle = J.html(J.str(v, "video_name")).trim();
        c.liveVideoId = J.str(v, "video_id");
        c.liveThumb = J.first(J.str(v, "thumbnail_url"), c.avatar);
        c.viewers = J.parseLong(v.opt("view_count"));
    }

    /**
     * The channel with what it has on now and its playlist address; one listed as live but sending nothing is
     * offline. Throws when the list or the stream's address couldn't be had: then nobody can tell, and a stream that
     * is playing must not be taken as over.
     */
    static Channel withLive(Channel c, Cached.Fetch<Live> list, Address address) throws LiveUnknown {
        try {
            Channel l = list.get().byChannel.get(c.id);
            if (l == null) return c;
            String u = address.of(l.liveVideoId);
            copyLive(c, l);
            c.playUrl = u;
        } catch (NotSending none) { // shown as offline
        } catch (IOException e) {
            throw new LiveUnknown(c, e);
        }
        return c;
    }

    /**
     * The channel's stream on now, with its playlist address; null when it's offline, or listed as live but
     * sending nothing (which is then dropped from the list, so it isn't asked about again this minute).
     */
    private static Channel sendingNow(Live live, String channelId, Address address) {
        Channel l = live.byChannel.get(channelId);
        if (l == null || !l.playUrl.isEmpty()) return l;
        try {
            return sends(live, l, address) ? l : null;
        } catch (IOException couldNotTell) { // a slow or failed answer: not live as far as is known, still listed
            return null;
        }
    }

    /**
     * Whether a listed stream sends video, its playlist address kept when it does. One that doesn't is dropped from
     * the list for the minute; a failed or slow answer throws, as it says nothing about the stream.
     */
    private static boolean sends(Live live, Channel l, Address address) throws IOException {
        try {
            String u = address.of(l.liveVideoId);
            l.playUrl = u;
            return true;
        } catch (NotSending none) {
            live.byChannel.remove(l.id, l);
            return false;
        }
    }

    /** Whether a failed answer means there's no playlist, rather than that it couldn't be asked for (too often, too slow). */
    static boolean noPlaylist(int code) {
        return code >= 400 && code < 500 && code != 408 && code != 429;
    }

    /** A stream BitChute lists as live has no playlist (or none it serves): it isn't sending video. */
    static final class NotSending extends IOException {
        NotSending(String why) {
            super(why);
        }
    }

    /** What's on, copied from the list's entry to a channel. */
    private static void copyLive(Channel c, Channel l) {
        c.live = true;
        c.liveTitle = l.liveTitle;
        c.liveVideoId = l.liveVideoId;
        c.liveThumb = l.liveThumb;
        c.viewers = l.viewers;
    }

    /** Live streams whose title or channel name mentions what was typed. */
    @Override
    List<Channel> liveInCategory(String q) throws IOException {
        String want = q.trim().toLowerCase(Locale.ROOT);
        List<Channel> out = new ArrayList<>();
        if (want.isEmpty()) return out;
        for (Channel c : liveNow()) {
            if (c.name.toLowerCase(Locale.ROOT).contains(want) || c.liveTitle.toLowerCase(Locale.ROOT).contains(want)) out.add(c);
        }
        return out;
    }

    /** A video's category as BitChute names it; "None" (its word for a video put in no category) is none. */
    static String category(String name) {
        String n = J.html(name).trim();
        return "None".equalsIgnoreCase(n) ? "" : n;
    }

    /** The live stream's HLS playlist, from its public embed page (the same one BitChute's player plays). */
    static String liveUrl(String videoId) throws IOException {
        if (!ID.matcher(videoId).matches()) throw new IOException("Not a BitChute video");
        String hls = playlist(Http.getString(SITE + "/embed/" + videoId + "/", null));
        if (hls.isEmpty()) throw new NotSending("BitChute didn't give the stream's address");
        String u = hls.replaceFirst("^(https://[^/]+)/+", "$1/"); // some pages write "…com//id/…"
        // A stream listed as live but sending nothing has no playlist yet: treated as offline, not as an error.
        try {
            Http.getSmall(u, 64 * 1024, 8000);
        } catch (Http.HttpError e) {
            if (noPlaylist(e.code)) throw new NotSending("No playlist (HTTP " + e.code + ")");
            throw e;
        }
        return u;
    }

    /** The playlist's address on an embed page, or "". */
    static String playlist(String page) {
        Matcher m = EMBED_HLS.matcher(page);
        while (m.find()) if (m.group(1).contains(".m3u8")) return m.group(1);
        return "";
    }

    // ---------------- channels ----------------

    /** "omegon", a channel id, or a bitchute.com/channel/… link. */
    static String clean(String s) {
        String n = J.linkName(s, SITE_LINK, "/?#");
        return n.startsWith("@") ? n.substring(1) : n;
    }

    @Override
    Channel channel(String id) throws IOException {
        String want = clean(id);
        if (!ID.matcher(want).matches()) throw new IOException("Not a BitChute channel");
        JSONObject o;
        try {
            o = post("/channel", new JSONObject().put("channel_id", want));
        } catch (JSONException e) {
            throw new IOException(e);
        }
        if (J.str(o, "channel_id").isEmpty()) throw new IOException("Channel not found on BitChute");
        Channel c = new Channel();
        c.service = Service.BITCHUTE;
        c.id = J.str(o, "channel_id");
        c.login = J.first(J.str(o, "url_slug"), c.id);
        c.name = J.first(J.str(o, "channel_name"), c.login);
        c.avatar = J.str(o, "thumbnail_url");
        c.bio = J.html(J.str(o, "description")).replaceAll("\\s+", " ").trim();
        c.followers = J.parseLong(o.opt("subscriber_count"));
        return withLive(c, this::listedNow, address); // withLive looks at its stream itself
    }

    /**
     * Live status for followed channels from the one live list. Each followed stream not looked at yet is looked at
     * (side by side), and only those; one whose answer fails or is slow is left out, so it stays as it was.
     */
    @Override
    List<Channel> refresh(List<Store.Followed> list) throws IOException {
        Live live = listedNow();
        return followed(live, list, l -> sends(live, l, address));
    }

    /** Looks at whether a listed stream sends video: true or false, or throws when it can't tell. */
    interface Look {
        boolean sends(Channel listed) throws IOException;
    }

    /** {@link #refresh}'s answer from a live list, each unchecked followed stream looked at with {@code look}. */
    static List<Channel> followed(Live live, List<Store.Followed> list, Look look) throws IOException {
        List<Channel> unchecked = new ArrayList<>();
        for (Store.Followed f : list) {
            Channel l = live.byChannel.get(f.id);
            if (l != null && l.playUrl.isEmpty() && !unchecked.contains(l)) unchecked.add(l);
        }
        List<java.util.concurrent.Callable<Boolean>> looks = new ArrayList<>();
        for (Channel l : unchecked) looks.add(() -> look.sends(l));
        List<Boolean> sent = Workers.atOnce(6, looks);
        java.util.Set<String> unknown = new java.util.HashSet<>();
        for (int i = 0; i < unchecked.size(); i++) if (sent.get(i) == null) unknown.add(unchecked.get(i).id);
        List<Channel> out = new ArrayList<>(); // offline ones too, so their names and pictures stay current
        for (Store.Followed f : list) {
            if (unknown.contains(f.id)) continue;
            Channel l = live.byChannel.get(f.id);
            Channel c = new Channel();
            c.service = Service.BITCHUTE;
            c.id = f.id;
            c.login = f.id;
            c.name = l != null ? l.name : J.first(f.name, f.id);
            c.avatar = l != null && !l.avatar.isEmpty() ? l.avatar : f.avatar;
            if (l != null) {
                copyLive(c, l);
                c.playUrl = l.playUrl;
            }
            out.add(c);
        }
        return out;
    }

    @Override
    List<Channel> search(String q) throws IOException {
        List<Channel> out = new ArrayList<>();
        String want = q.trim();
        if (want.length() < 2) return out;
        JSONArray chs;
        try {
            chs = post("/search/channels", new JSONObject().put("query", want).put("offset", 0).put("limit", 20)
                    .put("sensitivity_id", "normal")).optJSONArray("channels");
        } catch (JSONException e) {
            throw new IOException(e);
        }
        Live live = null;
        try {
            live = live();
        } catch (IOException ignored) {
        }
        for (int i = 0; chs != null && i < chs.length(); i++) {
            JSONObject o = chs.optJSONObject(i);
            if (o == null || !forEveryone(o) || J.str(o, "channel_id").isEmpty()) continue;
            Channel c = new Channel();
            c.service = Service.BITCHUTE;
            c.id = J.str(o, "channel_id");
            c.login = c.id;
            c.name = J.first(J.str(o, "channel_name"), c.id);
            c.avatar = J.str(o, "thumbnail_url");
            c.bio = J.html(J.str(o, "description")).replaceAll("\\s+", " ").trim();
            c.followers = J.parseLong(o.opt("subscriber_count"));
            Channel l = live == null ? null : sendingNow(live, c.id, address);
            if (l != null) copyLive(c, l);
            out.add(c);
        }
        return out;
    }

    // ---------------- past videos ----------------

    /** The channel's videos, newest first. Each one's file is looked up when it's played ({@link #mediaUrl}). */
    @Override
    List<Video> videos(Channel ch) throws IOException {
        try {
            return videosIn(post("/channel/videos", new JSONObject().put("channel_id", ch.id).put("offset", 0).put("limit", 40)).optJSONArray("videos"), ch);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** The published videos in a channel's list that are for everyone. An answer without its list (null) throws: it doesn't say there are none. */
    static List<Video> videosIn(JSONArray vs, Channel ch) throws IOException {
        if (vs == null) throw new IOException("BitChute didn't list that channel's videos");
        List<Video> out = new ArrayList<>();
        for (int i = 0; i < vs.length(); i++) {
            JSONObject o = vs.optJSONObject(i);
            if (o == null || !forEveryone(o) || !"published".equals(J.str(o, "state_id"))) continue;
            Video v = videoOf(o);
            if (!ID.matcher(v.id).matches()) continue;
            v.category = category(J.str(o, "category_name"));
            v.by(ch).channelLogin = J.first(ch.login, ch.id);
            out.add(v);
        }
        return out;
    }

    /** A past video as BitChute describes it, in a list or by itself; whose it is comes from elsewhere. */
    static Video videoOf(JSONObject o) {
        Video v = new Video();
        v.service = Service.BITCHUTE;
        v.id = J.str(o, "video_id");
        v.title = J.html(J.str(o, "video_name")).trim();
        v.startedAt = J.utc(J.str(o, "date_published"));
        v.durationMs = J.clock(J.str(o, "duration"));
        v.thumb = J.str(o, "thumbnail_url");
        return v;
    }

    /** A past video's file. */
    static String mediaUrl(String videoId) throws IOException {
        if (!ID.matcher(videoId).matches()) throw new IOException("Not a BitChute video");
        String u;
        try {
            u = J.str(post("/video/media", new JSONObject().put("video_id", videoId)), "media_url");
        } catch (JSONException e) {
            throw new IOException(e);
        }
        if (!u.startsWith("https://")) throw new IOException("BitChute didn't give the video's address");
        return u;
    }

    /** What a bitchute.com/video/ID link is: the channel if that video is on live now, else the video. */
    Object open(String videoId) throws IOException {
        if (!ID.matcher(videoId).matches()) throw new IOException("Not a BitChute video");
        JSONObject o;
        try {
            o = post("/video", new JSONObject().put("video_id", videoId));
        } catch (JSONException e) {
            throw new IOException(e);
        }
        JSONObject ch = o.optJSONObject("channel");
        if (ch == null || J.str(o, "video_id").isEmpty()) throw new IOException("Video not found on BitChute");
        if (!forEveryone(o)) throw new IOException("BitChute marks that video as not for everyone");
        if ("live".equals(J.str(o, "state_id"))) {
            String channel = J.str(ch, "channel_id");
            return found(() -> channel(channel)); // the player asks again whether it's sending
        }
        Video v = videoOf(o);
        v.channelId = J.str(ch, "channel_id");
        v.channelLogin = v.channelId;
        v.channelName = J.first(J.str(ch, "channel_name"), v.channelId);
        v.avatar = J.str(ch, "thumbnail_url");
        return v;
    }

    /** A video's page, for links ("/video/ID/"). */
    static String videoLink(String id) {
        return SITE + "/video/" + id + "/";
    }
}

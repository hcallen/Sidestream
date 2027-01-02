package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * YouTube without any key: reads the data YouTube's own mobile pages carry (the same pages a
 * phone browser gets), plus the public channel feeds.
 */
final class YouTubeWeb {
    private static final String SITE = "https://m.youtube.com/";

    private YouTubeWeb() {
    }

    private static final String WEB_VERSION = "2.20250101.00.00";

    /** The start of what YouTube's own pages send with each question. */
    private static org.json.JSONObject question(String clientVersion) throws org.json.JSONException {
        return new org.json.JSONObject().put("context", new org.json.JSONObject().put("client", new org.json.JSONObject()
                .put("clientName", "WEB").put("clientVersion", clientVersion).put("hl", "en")));
    }

    private static Map<String, String> headers() {
        Map<String, String> h = new HashMap<>();
        // Always request English so relative times ("3 days ago"), counts ("17K"), and subscriber text parse reliably on any TV locale.
        h.put("Accept-Language", "en-US,en;q=0.9");
        h.put("Cookie", "SOCS=CAI"); // skip the cookie-consent page
        return h;
    }

    static String html(String path) throws IOException {
        return Http.getString(SITE + path, headers());
    }

    private static final Pattern CHAT_REPLAY = Pattern.compile(
            "\"liveChatRenderer\":\\{\"continuations\":\\[\\{\"reloadContinuationData\":\\{\"continuation\":\"([^\"]+)\"");

    /** Address of a past stream's chat replay page (the one beside the video on YouTube); null when it has none.
     *  Only the desktop page names it. */
    static String chatReplay(String videoId) throws IOException {
        String c = replay(videoId).continuation;
        return c != null ? "https://www.youtube.com/live_chat_replay?continuation=" + c + "&dark_theme=1" : null;
    }

    /**
     * What Sidestream reads off a video's desktop page: its chat replay (null when it has none), its seek bar pictures
     * ("" when none) and how often each hundredth of it was replayed (null when YouTube doesn't say).
     */
    static final class Replay {
        String continuation, clientVersion = WEB_VERSION, storyboard = "";
        int[] heat;
    }

    private static final Pattern STORYBOARD = Pattern.compile("\"playerStoryboardSpecRenderer\":\\{\"spec\":\"([^\"]+)\"");
    /** The page is 1.5 MB: read once for the chat replay, the seek previews and the seek bar's maps (the last few videos). */
    private static final long PAGE_KEPT_MS = 10 * 60_000L;
    private static final Recent<Replay> PAGES = new Recent<>(6, PAGE_KEPT_MS);
    /** Each live stream's DVR flag (null: not said) and start (0: not said), from its page: only those are kept of it. */
    private static final Recent<Object[]> LIVE_INFO = new Recent<>(128, PAGE_KEPT_MS);

    /** Where a video's page comes from: YouTube, unless a test stands in for it. */
    interface Watch {
        String page(String videoId) throws IOException;
    }

    /** The desktop page: the mobile one sends apps on to a list of supported browsers instead. */
    static final Watch YOUTUBE = videoId -> Http.getString("https://www.youtube.com/watch?v=" + Http.enc(videoId) + "&app=desktop&persist_app=0", headers());
    static Watch watch = YOUTUBE;

    private static final Pattern CLIENT_VERSION = Pattern.compile("\"INNERTUBE_CLIENT_VERSION\":\"([0-9.]{6,40})\"");
    private static final Pattern HEAT = Pattern.compile("\"intensityScoreNormalized\":([0-9.eE+-]{1,30})");

    /** The game a video's description links ("Game" row), and YouTube's own category for the video ("Gaming", "Music"). */
    private static final Pattern GAME = Pattern.compile("\"title\":\\{\"content\":\"Game\"\\}.{0,400}?\"trailingLabel\":\\{\"content\":\"((?:[^\"\\\\]|\\\\.){1,120})\"");
    private static final Pattern CATEGORY = Pattern.compile("\"category\":\"((?:[^\"\\\\]|\\\\.){1,80})\"");
    /** What each video's page said it's in: the list of a channel's past streams doesn't, so one opened before says it there too. */
    private static final Recent<String> CATEGORIES = new Recent<>(200);

    /** What a video's page says it's in: the game it links, else YouTube's category; "" when it names neither. */
    static String categoryIn(String html) {
        Matcher m = GAME.matcher(html);
        if (!m.find()) {
            m = CATEGORY.matcher(html);
            if (!m.find()) return "";
        }
        return unescape(m.group(1)).trim();
    }

    /** The category a video's page gave, when it was read lately; "" otherwise. */
    static String category(String videoId) {
        String c = CATEGORIES.get(videoId, 0);
        return c == null ? "" : c;
    }

    /** One read of a video at a time: the chat replay, seek previews and seek bar maps all ask as it opens. Another video's doesn't wait for it. */
    static Replay replay(String videoId) throws IOException {
        return PAGES.fetch(videoId, System::currentTimeMillis, () -> readReplay(watchPage(videoId)));
    }

    private static String watchPage(String videoId) throws IOException {
        String html = watch.page(videoId);
        Boolean dvr = dvrIn(html);
        Matcher started = STARTED.matcher(html);
        long time = started.find() ? J.utc(started.group(1)) : 0;
        if (dvr != null || time > 0) LIVE_INFO.put(videoId, new Object[]{dvr, time}, System.currentTimeMillis());
        String category = categoryIn(html);
        if (!category.isEmpty()) CATEGORIES.put(videoId, category, 0);
        return html;
    }

    private static Replay readReplay(String html) {
        Replay r = new Replay();
        Matcher sb = STORYBOARD.matcher(html);
        if (sb.find()) r.storyboard = sb.group(1).replace("\\u0026", "&").replace("\\/", "/");
        Matcher m = CHAT_REPLAY.matcher(html);
        if (m.find()) r.continuation = m.group(1);
        m = CLIENT_VERSION.matcher(html);
        if (m.find()) r.clientVersion = m.group(1);
        int at = html.indexOf("\"MARKER_TYPE_HEATMAP\"");
        if (at >= 0) {
            int end = html.indexOf("]", at);
            m = HEAT.matcher(html.substring(at, end < 0 ? Math.min(html.length(), at + 20_000) : end));
            List<Integer> hs = new ArrayList<>();
            while (m.find()) {
                try {
                    hs.add(Math.round(Float.parseFloat(m.group(1)) * 1000));
                } catch (NumberFormatException ignored) {
                }
            }
            if (hs.size() >= 40) {
                r.heat = new int[hs.size()];
                for (int i = 0; i < r.heat.length; i++) r.heat[i] = hs.get(i);
            }
        }
        return r;
    }

    /** The chat replay's messages around {@code offMs} into the video, as YouTube sends them (about 100). */
    static String replayBatch(Replay r, long offMs) throws IOException {
        org.json.JSONObject body;
        try {
            body = question(r.clientVersion);
            body.put("continuation", r.continuation);
            body.put("currentPlayerState", new org.json.JSONObject().put("playerOffsetMs", String.valueOf(offMs)));
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        }
        return Http.postJsonString("https://www.youtube.com/youtubei/v1/live_chat/get_live_chat_replay?prettyPrint=false", headers(), body, 2 * 1024 * 1024);
    }

    /** Where a video's seek bar pictures are (see Previews); "" when it has none. Only the desktop page names them. */
    static String storyboard(String videoId) throws IOException {
        return replay(videoId).storyboard;
    }

    /** The page's ytInitialData. */
    static JSONObject data(String html) throws IOException {
        int i = html.indexOf("ytInitialData = ");
        if (i < 0) throw new IOException("YouTube page without data");
        i += "ytInitialData = ".length();
        try {
            if (html.charAt(i) == '{') return Http.object(Http.parse(html.substring(i)));
            if (html.charAt(i) != '\'') throw new IOException("YouTube page without data");
            int end = -1;
            for (int j = i + 1; j < html.length(); j++) {
                char c = html.charAt(j);
                if (c == '\\') {
                    j++;
                } else if (c == '\'') {
                    end = j;
                    break;
                }
            }
            if (end < 0) throw new IOException("YouTube page without data");
            return Http.object(Http.parse(unescape(html.substring(i + 1, end))));
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Couldn't read the YouTube page");
        }
    }

    /** Undoes JavaScript string escapes (\x7b, \', \\, \n …). */
    private static String unescape(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                b.append(c);
                continue;
            }
            char n = s.charAt(++i);
            switch (n) {
                case 'x':
                case 'u': { // hex escapes (x: 2 digits, u: 4); a cut-off or odd one is kept as it is
                    int len = n == 'x' ? 2 : 4;
                    int code = i + len < s.length() ? hex(s, i + 1, i + 1 + len) : -1;
                    if (code < 0) {
                        b.append('\\').append(n);
                    } else {
                        b.append((char) code);
                        i += len;
                    }
                    break;
                }
                case 'n':
                    b.append('\n');
                    break;
                case 't':
                    b.append('\t');
                    break;
                case 'r':
                    b.append('\r');
                    break;
                default:
                    b.append(n);
            }
        }
        return b.toString();
    }

    /** s[from, to) as hex, or -1. */
    private static int hex(String s, int from, int to) {
        int v = 0;
        for (int k = from; k < to; k++) {
            int d = Character.digit(s.charAt(k), 16);
            if (d < 0) return -1;
            v = v * 16 + d;
        }
        return v;
    }

    /** Every object stored under `key`, anywhere in o. */
    static List<JSONObject> find(Object o, String key, List<JSONObject> out) {
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            for (java.util.Iterator<String> it = j.keys(); it.hasNext(); ) {
                String k = it.next();
                Object v = j.opt(k);
                if (k.equals(key) && v instanceof JSONObject) out.add((JSONObject) v);
                else find(v, key, out);
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) find(a.opt(i), key, out);
        }
        return out;
    }

    static String text(JSONObject o) {
        if (o == null) return "";
        if (o.has("simpleText")) return J.str(o, "simpleText");
        JSONArray runs = o.optJSONArray("runs");
        StringBuilder b = new StringBuilder();
        if (runs != null) for (int i = 0; i < runs.length(); i++) b.append(J.str(runs.optJSONObject(i), "text"));
        return b.toString();
    }

    static String lastThumb(JSONObject holder) {
        JSONArray t = holder == null ? null : holder.optJSONArray("thumbnails");
        if (t == null || t.length() == 0) return "";
        String u = J.str(t.optJSONObject(t.length() - 1), "url");
        return u.startsWith("//") ? "https:" + u : u;
    }

    private static String picture(String id, String size) {
        return "https://i.ytimg.com/vi/" + id + "/" + size + ".jpg";
    }

    /** When a stream that's planned begins; 0 when it doesn't say. */
    static long startOf(JSONObject v) {
        JSONObject e = v.optJSONObject("upcomingEventData");
        return e == null ? 0 : J.parseLong(e.opt("startTime")) * 1000;
    }

    private static String overlay(JSONObject v) {
        JSONArray a = v.optJSONArray("thumbnailOverlays");
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject item = a.optJSONObject(i);
            JSONObject s = item == null ? null : item.optJSONObject("thumbnailOverlayTimeStatusRenderer");
            if (s != null) return J.str(s, "style");
        }
        return "";
    }

    private static final Pattern AGO = Pattern.compile("(\\d+)\\s+(second|minute|hour|day|week|month|year)");

    private static final Pattern SUBSCRIBERS = Pattern.compile("\"([\\d.,]+[KMB]?) subscribers\"");
    private static final Pattern BROWSE_ID = Pattern.compile("\"browseId\":\"(UC[\\w-]{22})\"");

    /** "Streamed 3 days ago" → roughly when: the latest it can have been, and by how much it may have been earlier. */
    static void ago(Video x, String s) {
        Matcher m = AGO.matcher(s.toLowerCase(Locale.ROOT));
        if (!m.find() || m.group(1).length() > 6) return;
        long n = Long.parseLong(m.group(1));
        long unit;
        switch (m.group(2)) {
            case "second": unit = 1000L; break;
            case "minute": unit = 60_000L; break;
            case "hour": unit = 3_600_000L; break;
            case "day": unit = 86_400_000L; break;
            case "week": unit = 7 * 86_400_000L; break;
            case "month": unit = 30 * 86_400_000L; break;
            default: unit = 365 * 86_400_000L;
        }
        x.startedAt = System.currentTimeMillis() - n * unit;
        x.roughBy = unit + n * unit / 30; // it says whole ones only; and a month or year may be longer than counted here
    }

    private static String channelIdOf(JSONObject v) {
        JSONObject byline = v.optJSONObject("shortBylineText");
        JSONArray runs = byline == null ? null : byline.optJSONArray("runs");
        JSONObject firstRun = runs == null || runs.length() == 0 ? null : runs.optJSONObject(0);
        JSONObject nav = firstRun == null ? null : firstRun.optJSONObject("navigationEndpoint");
        JSONObject be = nav == null ? null : nav.optJSONObject("browseEndpoint");
        return be == null ? "" : J.str(be, "browseId");
    }

    private static String avatarOf(JSONObject v) {
        JSONObject ct = v.optJSONObject("channelThumbnail");
        JSONObject r = ct == null ? null : ct.optJSONObject("channelThumbnailWithLinkRenderer");
        return r == null ? "" : lastThumb(r.optJSONObject("thumbnail"));
    }

    /** A live stream in a list, as a live channel. */
    private static Channel liveChannel(JSONObject v) {
        Channel c = new Channel();
        c.service = Service.YOUTUBE;
        c.id = channelIdOf(v);
        c.login = c.id;
        c.name = text(v.optJSONObject("shortBylineText"));
        c.avatar = avatarOf(v);
        return onAir(c, v);
    }

    /** The channel, live with this stream of a list. */
    private static Channel onAir(Channel c, JSONObject v) {
        c.live = true;
        c.liveVideoId = J.str(v, "videoId");
        c.liveTitle = text(v.optJSONObject("headline"));
        c.liveThumb = picture(c.liveVideoId, "hqdefault_live");
        c.viewers = J.count(text(v.optJSONObject("shortViewCountText")));
        return c;
    }

    /** The most watched live gaming streams. */
    static List<Channel> liveNow() throws IOException {
        return liveQuery("gaming");
    }

    /** Most watched live streams matching a category or topic. */
    static List<Channel> liveQuery(String query) throws IOException {
        JSONObject d = data(html("results?search_query=" + Http.enc(query) + "&sp=CAMSAkAB"));
        List<Channel> out = new ArrayList<>();
        Map<String, Boolean> seen = new HashMap<>();
        for (JSONObject v : find(d, "videoWithContextRenderer", new ArrayList<>())) {
            if (!"LIVE".equals(overlay(v))) continue;
            Channel c = liveChannel(v);
            if (c.id.isEmpty() || seen.put(c.id, true) != null) continue;
            out.add(c);
        }
        return out;
    }

    /** A channel's page (its past streams tab): details, whether it is live, and its streams. */
    static final class Page {
        Channel channel;
        final List<Video> videos = new ArrayList<>();
        /** The channel with each of its other live streams, when it has several on at once ({@link #channel} has the first). */
        final List<Channel> alsoLive = new ArrayList<>();
        /** Its uploads, shown for a channel that hasn't streamed, didn't load: an empty list says nothing then. */
        boolean uploadsMissing;
    }

    /** The two ways a page writes each <meta> tag Sidestream reads (its name first, or its content first), made once. */
    private static final Map<String, Pattern[]> META = new java.util.concurrent.ConcurrentHashMap<>();

    private static String meta(String html, String prop) {
        Pattern[] ps = META.computeIfAbsent(prop, k -> new Pattern[]{
                Pattern.compile("<meta[^>]+(?:property|name)=[\"']" + Pattern.quote(k) + "[\"'][^>]+content=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE),
                Pattern.compile("<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+(?:property|name)=[\"']" + Pattern.quote(k) + "[\"']", Pattern.CASE_INSENSITIVE)});
        for (Pattern p : ps) {
            Matcher m = p.matcher(html);
            if (m.find()) return J.html(m.group(1)).trim();
        }
        return "";
    }

    private static String pageTitle(String html, JSONObject d) {
        JSONObject header = d.optJSONObject("header");
        if (header != null) {
            JSONObject ph = header.optJSONObject("pageHeaderRenderer");
            if (ph != null) {
                String t = J.str(ph, "pageTitle");
                if (!t.isEmpty()) return t;
            }
            JSONObject c4 = header.optJSONObject("c4TabbedHeaderRenderer");
            if (c4 != null) {
                String t = J.str(c4, "title");
                if (!t.isEmpty()) return t;
            }
        }
        JSONObject mf = d.optJSONObject("microformat") == null ? null : d.optJSONObject("microformat").optJSONObject("microformatDataRenderer");
        if (mf != null) {
            String t = J.str(mf, "title");
            if (!t.isEmpty()) return t;
        }
        String og = meta(html, "og:title");
        if (!og.isEmpty() && !og.equalsIgnoreCase("YouTube")) return og;
        List<String> titles = J.between(html, "<title>", "</title>");
        if (!titles.isEmpty()) {
            String t = withoutSite(J.html(titles.get(0)));
            if (!t.isEmpty() && !t.equalsIgnoreCase("YouTube")) return t;
        }
        return "";
    }

    /** "Name - YouTube" → "Name". */
    static String withoutSite(String title) {
        String t = title.trim();
        if (!t.endsWith("YouTube")) return t;
        String name = t.substring(0, t.length() - 7).trim();
        return name.endsWith("-") ? name.substring(0, name.length() - 1).trim() : t;
    }

    private static String pageAvatar(String html) {
        String og = meta(html, "og:image");
        return og.startsWith("http") && !og.contains("youtube_social_icon") ? og : "";
    }

    /** Fills in the channel's name and picture from its page. Gives what the page says of the channel; null when it says nothing. */
    private static JSONObject named(Channel c, String h, JSONObject d) {
        JSONObject all = d.optJSONObject("metadata"), md = all == null ? null : all.optJSONObject("channelMetadataRenderer");
        if (md != null) {
            c.name = J.str(md, "title");
            c.avatar = lastThumb(md.optJSONObject("avatar"));
        }
        if (c.name.isEmpty()) c.name = pageTitle(h, d);
        if (c.avatar.isEmpty()) c.avatar = pageAvatar(h);
        return md;
    }

    static Page channel(String id, String tab) throws IOException {
        return channelPage(id, html("channel/" + id + "/" + tab));
    }

    /** What a channel's page says. */
    static Page channelPage(String id, String h) throws IOException {
        JSONObject d = data(h);
        Page p = new Page();
        Channel c = new Channel();
        c.service = Service.YOUTUBE;
        c.id = id;
        c.login = id;
        c.planned = new ArrayList<>();
        JSONObject md = named(c, h, d);
        if (md != null) {
            c.bio = J.str(md, "description");
            String vanity = J.str(md, "vanityChannelUrl");
            int at = vanity.lastIndexOf("/@");
            if (at >= 0) c.login = vanity.substring(at + 1);
        }
        Object header = d.opt("header");
        Matcher subs = SUBSCRIBERS.matcher(header == null ? "" : header.toString());
        if (subs.find()) c.followers = J.count(subs.group(1));
        for (JSONObject v : find(d, "videoWithContextRenderer", new ArrayList<>())) {
            String style = overlay(v);
            String vid = J.str(v, "videoId");
            if ("UPCOMING".equals(style) && startOf(v) > 0) c.planned.add(new Planned.Stream(startOf(v), 0, text(v.optJSONObject("headline")), "", picture(vid, "hqdefault")));
            if (vid.isEmpty() || "UPCOMING".equals(style) || "SHORTS".equals(style)) continue;
            if ("LIVE".equals(style)) {
                if (!c.live) onAir(c, v);
                else p.alsoLive.add(onAir(c.copy(), v));
                continue;
            }
            Video x = new Video();
            x.service = Service.YOUTUBE;
            x.id = vid;
            x.title = text(v.optJSONObject("headline"));
            x.thumb = picture(vid, "hqdefault");
            x.durationMs = J.clock(text(v.optJSONObject("lengthText")));
            if (x.durationMs > 0 && x.durationMs < 61_000) continue; // Shorts
            x.category = category(vid); // only one whose page was read: the list doesn't say
            ago(x, text(v.optJSONObject("publishedTimeText")));
            p.videos.add(x);
        }
        p.channel = c;
        for (Video x : p.videos) x.by(c);
        return p;
    }

    /**
     * One video, from its watch page (falling back to YouTube's public oEmbed endpoint when that lacks the details).
     * Without the page nobody can tell whether it's live: that throws, or a stream still on would open as a past one.
     */
    static Video video(String id) throws IOException {
        String h = watchPage(id);
        Video v = videoOn(h, id, System.currentTimeMillis());
        if (v == null) {
            v = videoOembed(id);
            v.live = liveOnPage(h); // oEmbed can't say; the page's own view count does ("watching now")
            return v;
        }
        // A past one is usually opened next: what the seek bar and chat need is on the same page.
        if (!v.live) PAGES.put(id, readReplay(h), System.currentTimeMillis());
        return v;
    }

    /** Whether this video is a stream that is on now, by its own page as it is now. Throws when the page didn't come, or says nothing of it. */
    static boolean stillLive(String id) throws IOException {
        String h = watchPage(id);
        Video v = videoOn(h, id, System.currentTimeMillis());
        if (v != null) return v.live;
        // One taken down or made private has only the reason it won't play; a page of another kind (a robot check) has none of these.
        if (!h.contains(VIEW_COUNT) && !h.contains("\"isLiveNow\":") && !gone(h)) throw new IOException("YouTube didn't say whether that stream is on");
        return liveOnPage(h);
    }

    /**
     * Whether a page without the video's details says why it's gone (private, removed). "Sign in to confirm you're not a
     * bot", or your age, or "try again later" is about this TV, not the video: the pages are asked for in English.
     */
    private static boolean gone(String h) {
        Matcher why = UNPLAYABLE.matcher(h);
        if (!why.find() || why.group(1).endsWith("_CHECK_REQUIRED")) return false;
        String reason = why.group(2).toLowerCase(Locale.ROOT);
        return "LOGIN_REQUIRED".equals(why.group(1)) ? reason.contains("private") : !reason.contains("try again");
    }

    private static final String VIEW_COUNT = "\"videoViewCountRenderer\":{";

    /** Why the page won't play it: a status other than OK, with YouTube's own words for it. */
    private static final Pattern UNPLAYABLE = Pattern.compile("\"playabilityStatus\":\\{\"status\":\"(UNPLAYABLE|ERROR|LOGIN_REQUIRED|CONTENT_CHECK_REQUIRED|AGE_CHECK_REQUIRED)\",\"reason\":\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern STARTED = Pattern.compile("\"startTimestamp\":\"([^\"]+)\"");
    private static final Pattern DVR = Pattern.compile("\"isLiveDvrEnabled\":(true|false)");
    private static final Pattern OWNER_PICTURE = Pattern.compile(
            "\"videoOwnerRenderer\":\\{\"thumbnail\":\\{\"thumbnails\":\\[\\{\"url\":\"(https://[^\"\\\\]+)\"");
    private static final Pattern PUBLISH_DATE = Pattern.compile("\"publishDate\":\"([^\"]+)\"");

    /** Whether a watch page shows its video as live now, from its view count ("8,803 watching now"): for a page without the player's details. */
    static boolean liveOnPage(String h) {
        int i = h.indexOf(VIEW_COUNT);
        if (i < 0) return h.contains("\"isLiveNow\":true");
        try {
            return Http.object(Http.parse(h.substring(i + VIEW_COUNT.length() - 1))).optBoolean("isLive");
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * The video a watch page is about, live or past; null when the page doesn't say. Only the player's own
     * "videoDetails" counts (it names the video): the page's overlay has a block by that name too, and read as the
     * video it made a live stream an untitled past one.
     */
    static Video videoOn(String h, String id, long now) {
        JSONObject d = null;
        for (int i = h.indexOf("\"videoDetails\":{"); i >= 0 && d == null; i = h.indexOf("\"videoDetails\":{", i + 16)) {
            try {
                JSONObject o = Http.object(Http.parse(h.substring(i + 15)));
                if (!J.str(o, "videoId").isEmpty()) d = o;
            } catch (Exception ignored) {
            }
        }
        if (d == null) return null;
        Video v = new Video();
        v.service = Service.YOUTUBE;
        v.id = id;
        v.title = J.str(d, "title");
        v.channelId = J.str(d, "channelId");
        v.channelLogin = v.channelId;
        v.channelName = J.str(d, "author");
        v.thumb = picture(id, "hqdefault");
        Matcher pic = OWNER_PICTURE.matcher(h);
        if (pic.find()) v.avatar = pic.group(1).replaceFirst("=s\\d+-", "=s176-");
        v.live = d.optBoolean("isLive");
        v.category = categoryIn(h);
        v.durationMs = J.parseLong(d.opt("lengthSeconds")) * 1000;
        Matcher m = STARTED.matcher(h);
        if (m.find()) v.startedAt = J.utc(m.group(1));
        else {
            Matcher p = PUBLISH_DATE.matcher(h);
            if (p.find()) v.startedAt = J.utc(p.group(1).length() == 10 ? p.group(1) + "T00:00:00Z" : p.group(1));
        }
        if (v.live && v.startedAt > 0) v.durationMs = now - v.startedAt;
        Matcher u = UNPLAYABLE.matcher(h);
        if (u.find()) {
            try {
                v.unplayable = (String) new JSONTokener("\"" + u.group(2) + "\"").nextValue();
            } catch (Exception e) {
                v.unplayable = u.group(2);
            }
        }
        return v;
    }

    /** Its name, picture and channel only: this can't say whether it's live. */
    static Video videoOembed(String id) throws IOException {
        JSONObject o = Http.getJsonObject("https://www.youtube.com/oembed?url=" + Http.enc("https://www.youtube.com/watch?v=" + id) + "&format=json", null);
        Video v = new Video();
        v.service = Service.YOUTUBE;
        v.id = id;
        v.title = J.str(o, "title");
        v.channelName = J.str(o, "author_name");
        v.thumb = J.first(J.str(o, "thumbnail_url"), picture(id, "hqdefault"));
        String authorUrl = J.str(o, "author_url");
        if (!authorUrl.isEmpty()) {
            try {
                Channel c = ((YouTubeProvider) Provider.of(Service.YOUTUBE)).resolveChannel(authorUrl);
                if (c != null && !c.id.isEmpty()) {
                    v.channelId = c.id;
                    v.channelLogin = c.login;
                    if (v.channelName.isEmpty()) v.channelName = c.name;
                    v.avatar = c.avatar;
                }
            } catch (Exception ignored) {
            }
        }
        if (v.title.isEmpty()) throw new IOException("video not found");
        return v;
    }

    /** When a live stream started (from its watch page), or 0. */
    static long liveStartedAt(String videoId) {
        try {
            Object[] info = liveInfo(videoId);
            return info == null ? 0 : (Long) info[1];
        } catch (IOException e) {
            return 0;
        }
    }

    private static Object[] cachedLiveInfo(String videoId) {
        return LIVE_INFO.get(videoId, System.currentTimeMillis());
    }

    /** A live stream's start and DVR flag come from the same page: read once for those asking together. */
    private static Object[] liveInfo(String videoId) throws IOException {
        return LIVE_INFO.fetch(videoId, System::currentTimeMillis, () -> {
            watchPage(videoId);
            return cachedLiveInfo(videoId);
        });
    }

    static Boolean liveDvr(String videoId) throws IOException {
        Object[] info = liveInfo(videoId);
        return info == null ? null : (Boolean) info[0];
    }

    static Boolean knownDvr(String videoId) {
        Object[] info = cachedLiveInfo(videoId);
        return info == null ? null : (Boolean) info[0];
    }

    static long knownStartedAt(String videoId) {
        Object[] info = cachedLiveInfo(videoId);
        return info == null ? 0 : (Long) info[1];
    }

    static Boolean dvrIn(String html) {
        if (!html.contains("\"isLiveNow\":true")) return null; // ended since: its recording plays whole
        Matcher m = DVR.matcher(html);
        return m.find() ? Boolean.valueOf(m.group(1)) : null;
    }

    static List<Channel> search(String q) throws IOException {
        JSONObject d = data(html("results?search_query=" + Http.enc(q) + "&sp=EgIQAg%253D%253D"));
        List<Channel> out = new ArrayList<>();
        for (JSONObject r : find(d, "compactChannelRenderer", new ArrayList<>())) {
            Channel c = new Channel();
            c.service = Service.YOUTUBE;
            c.id = J.str(r, "channelId");
            c.login = c.id;
            c.name = J.first(text(r.optJSONObject("displayName")), text(r.optJSONObject("title")));
            c.avatar = lastThumb(r.optJSONObject("thumbnail"));
            String handle = text(r.optJSONObject("subscriberCountText"));
            if (handle.startsWith("@")) c.login = handle;
            if (!c.id.isEmpty()) out.add(c);
            if (out.size() >= 15) break;
        }
        return out;
    }

    /** The channel ID behind "@handle" (or "channel/UC…", as it is): about 1 KB, where its page is over 1 MB. */
    static String channelId(String handle) throws IOException {
        return handle.startsWith("channel/") ? handle.substring(8) : channelId(handle, YouTubeWeb::whereTo);
    }

    /** Where an address on YouTube leads, as its own pages ask. */
    interface Leads {
        JSONObject from(String url) throws IOException;
    }

    private static JSONObject whereTo(String url) throws IOException {
        try {
            return Http.postJson("https://www.youtube.com/youtubei/v1/navigation/resolve_url?prettyPrint=false", question(WEB_VERSION).put("url", url));
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        }
    }

    /** How many of these small questions are asked together. */
    static final int LOOKS_AT_ONCE = 6;

    /**
     * The feed YouTube keeps of a channel's live streams (past, on now and planned): there is none, "not found", for a
     * channel that has never streamed. About 30 KB with streams and 2 KB without, against over 1 MB for its page.
     */
    static String streamsFeed(String channelId) throws IOException {
        if (!channelId.startsWith("UC") || channelId.length() < 3) throw new IOException("Not a YouTube channel ID");
        return "https://www.youtube.com/feeds/videos.xml?playlist_id=UULV" + channelId.substring(2); // not the phone site's address: that only leads here
    }

    /**
     * The channel's {@link #streamsFeed}, or null when YouTube says there is none: it has never streamed live. A failed
     * request throws: only "not found" says it hasn't.
     */
    static String streams(String channelId) throws IOException {
        return feed(streamsFeed(channelId));
    }

    /** The feed YouTube keeps of everything a channel posts (videos, Shorts and streams alike), newest first. */
    static String uploadsFeed(String channelId) throws IOException {
        return streamsFeed(channelId).replace("playlist_id=UULV", "playlist_id=UU");
    }

    /** The channel's {@link #uploadsFeed}, or null when YouTube says there is none: it has posted nothing. A failed request throws. */
    static String uploads(String channelId) throws IOException {
        return feed(uploadsFeed(channelId));
    }

    private static String feed(String address) throws IOException {
        try {
            return Http.getString(address, null);
        } catch (IOException e) {
            if (Provider.missing(e)) return null;
            throw e;
        }
    }

    /**
     * When the newest stream in a {@link #streamsFeed} was put up, in ms since 1970; 0 when it lists none. That date
     * is when a stream began (one still on), or about when it ended (its recording put up): never later than it was
     * last live. A page that isn't the feed says nothing, and throws.
     */
    static long newestStream(String feed) throws IOException {
        if (!feed.contains("<feed")) throw new IOException("YouTube didn't send the channel's streams");
        long newest = 0;
        for (String entry : J.between(feed, "<entry>", "</entry>"))
            for (String at : J.between(entry, "<published>", "</published>")) newest = Math.max(newest, J.utc(at.trim()));
        return newest;
    }

    /** Whether the channel has a stream on now, or one waiting to begin: its /live address then leads to that video. */
    static boolean hasStream(String channelId) throws IOException {
        return !streamVideo(channelId).isEmpty();
    }

    /** The video of the channel's stream on now, or of one waiting to begin; "" when there's none. */
    static String streamVideo(String channelId) throws IOException {
        return videoLedTo(whereTo(SITE + "channel/" + channelId + "/live"));
    }

    static boolean leadsToVideo(JSONObject answer) throws IOException {
        return !videoLedTo(answer).isEmpty();
    }

    /** The video an address leads to, "" when it leads elsewhere. */
    static String videoLedTo(JSONObject answer) throws IOException {
        JSONObject to = answer.optJSONObject("endpoint");
        if (to == null) throw new IOException("YouTube didn't say where that leads");
        JSONObject video = to.optJSONObject("watchEndpoint");
        return video == null ? "" : J.str(video, "videoId");
    }

    /** Some handles lead to the channel's older address first, which then leads to the channel. */
    static String channelId(String handle, Leads leads) throws IOException {
        String url = SITE + handle;
        for (int hop = 0; hop < 3 && !url.isEmpty(); hop++) {
            JSONObject to = leads.from(url).optJSONObject("endpoint");
            JSONObject page = to == null ? null : to.optJSONObject("browseEndpoint"), other = to == null ? null : to.optJSONObject("urlEndpoint");
            String id = page == null ? "" : J.str(page, "browseId");
            if (id.startsWith("UC")) return id;
            url = other == null ? "" : J.str(other, "url");
        }
        throw new Provider.NotFound("No YouTube channel called " + handle);
    }

    /** The channel's page ("@handle", "c/Name" or "user/Name") → channel (id, name and picture in one request). */
    static Channel resolveChannel(String handle) throws IOException {
        String h = html(handle);
        JSONObject d = data(h);
        Channel c = new Channel();
        JSONObject md = named(c, h, d);
        String id = md == null ? "" : J.str(md, "externalId");
        if (id.isEmpty()) {
            Matcher m = BROWSE_ID.matcher(h);
            if (m.find()) id = m.group(1);
        }
        if (id.isEmpty()) throw new IOException("No YouTube channel called " + handle);
        c.service = Service.YOUTUBE;
        c.id = id;
        c.login = handle.startsWith("@") ? handle : id; // an old-style link names the page, not the channel's handle
        return c;
    }
}

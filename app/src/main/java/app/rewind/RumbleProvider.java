package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rumble, read from rumble.com's own pages. Channel pages carry their video list as JSON,
 * including direct HLS URLs, so Rumble plays in the app's own player (live with a DVR window).
 * Channel id = page path ("c/name" or "user/name"). Video id = permalink ("v7abcde").
 */
final class RumbleProvider extends Provider {
    static final String SITE = "https://rumble.com";

    private static final Pattern ITEM = Pattern.compile("data-video-id=\"\\d+\"(.*?)(?=data-video-id=\"\\d+\"|$)", Pattern.DOTALL);
    private static final Pattern HREF_VIDEO = Pattern.compile("href=\"/(v[a-z0-9]+)-[^\"]*\\.html");
    private static final Pattern TITLE = Pattern.compile("<h3[^<>]*title=\"([^\"]*)\"");
    private static final Pattern SRC = Pattern.compile("src=\"([^\"]+)\"");
    private static final Pattern CH_HREF = Pattern.compile("class=\"channel__link[^\"]*\"\\s*href=\"/((?:c|user)/[^\"?]+)", Pattern.DOTALL);
    private static final Pattern CH_NAME = Pattern.compile("class=\"channel__name[^\"]*\"\\s*title=\"([^\"]*)\"");
    private static final Pattern CH_AVATAR = Pattern.compile("class=\"channel__image\"\\s*src=\"([^\"]+)\"");
    private static final Pattern VIEWERS = Pattern.compile("videostream__number\">\\s*([0-9.,KMkm]+)");
    private static final Pattern ART_HREF = Pattern.compile("href=\"/((?:c|user)/[^\"?]+)");
    private static final Pattern ART_NAME = Pattern.compile("<span class=\"block truncate\">([^<]*)</span>");
    private static final Pattern ART_FOLLOWERS = Pattern.compile("([0-9,.]{1,15}[KkMm]?)(?:&nbsp;|\\s){0,100}Followers");
    private static final Pattern ART_AVATAR_ID = Pattern.compile("user-image--img--id-(\\d+)");
    private static final Pattern CSS_AVATAR = Pattern.compile("i\\.user-image--img--id-(\\d+)\\s*\\{([^{}]*)");
    private static final Pattern CSS_URL = Pattern.compile("background-image:\\s*url\\(");

    @Override
    Service service() {
        return Service.RUMBLE;
    }

    /** Where Rumble's pages come from: rumble.com, unless a test stands in for it. */
    interface Pages {
        String page(String path) throws IOException;
    }

    Pages pages = path -> Http.getString(SITE + "/" + path, null);

    private String page(String path) throws IOException {
        return pages.page(path);
    }

    @Override
    List<Channel> liveNow() throws IOException {
        String s = page("browse/live");
        List<Channel> out = new ArrayList<>();
        Matcher m = ITEM.matcher(s);
        while (m.find() && out.size() < 30) {
            String b = m.group(1);
            if (!b.contains("--live")) continue;
            Channel c = new Channel();
            c.service = Service.RUMBLE;
            c.id = find(CH_HREF, b);
            if (c.id.isEmpty()) continue;
            c.login = c.id;
            c.name = J.html(find(CH_NAME, b));
            if (c.name.isEmpty()) c.name = c.id.substring(c.id.indexOf('/') + 1);
            c.avatar = find(CH_AVATAR, b);
            c.live = true;
            c.liveVideoId = find(HREF_VIDEO, b);
            c.liveTitle = title(b);
            c.liveThumb = thumb(b);
            c.viewers = J.count(find(VIEWERS, b));
            addOnce(out, c);
        }
        return out;
    }

    /** Where a category's card begins; it runs to its link's end, which is looked for once from there. */
    private static final Pattern CATEGORY = Pattern.compile("class=\"category__link[^\"]*\"\\s*href=\"/category/([^\"?]+)\"");
    private static final Pattern CATEGORY_IMAGE = Pattern.compile("class=\"category__image\"\\s*src=\"([^\"]+)\"");
    /** A card's name, spaces and all (trimmed after); no longer than a name is, so nothing is read over and over. */
    private static final Pattern CATEGORY_TITLE = Pattern.compile("class=\"category__title[^\"]{0,100}\">([^<]{0,300})<");

    /** The categories in Rumble's Browse page as {name, address name, picture}, in its order (the most watched first). */
    static List<String[]> categoriesIn(String html) {
        List<String[]> out = new ArrayList<>();
        Matcher m = CATEGORY.matcher(html);
        for (int at = 0; m.find(at); ) {
            int end = html.indexOf("</a>", m.end());
            if (end < 0) break; // the page was cut off: no card after this one is whole either
            String card = html.substring(m.end(), end);
            String name = J.html(find(CATEGORY_TITLE, card)).trim();
            if (!name.isEmpty()) out.add(new String[]{name, m.group(1), find(CATEGORY_IMAGE, card)});
            at = end;
        }
        return out;
    }

    /** Every category Rumble has: one page lists them all, so it's asked for once an hour at most (and only when a category is looked for). */
    private final Recent<List<String[]>> listed = new Recent<>(1, 60 * 60_000);

    private List<String[]> categories() throws IOException {
        return listed.fetch("", System::currentTimeMillis, () -> {
            List<String[]> all = categoriesIn(page("browse"));
            return all.isEmpty() ? null : all;
        });
    }

    /** Rumble has no search of its categories: the ones in its list named like {@code q}, the one called exactly that first, then the most watched. */
    @Override
    List<Category> searchCategories(String q) throws IOException {
        String words = q == null ? "" : q.trim().toLowerCase(java.util.Locale.ROOT);
        List<Category> out = new ArrayList<>();
        if (words.isEmpty()) return out;
        for (String[] c : categories()) {
            String name = c[0].toLowerCase(java.util.Locale.ROOT);
            if (!name.contains(words)) continue;
            Category found = new Category(Service.RUMBLE, c[0], c[2]);
            if (name.equals(words)) out.add(0, found);
            else if (out.size() < TwitchProvider.CATEGORIES) out.add(found);
        }
        return out.size() > TwitchProvider.CATEGORIES ? new ArrayList<>(out.subList(0, TwitchProvider.CATEGORIES)) : out;
    }

    /** A category's address name as Rumble lists it: from its list when that's here (or, {@code ask}, fetched); null when it isn't in it. */
    private String listedSlug(String category, boolean ask) throws IOException {
        List<String[]> all = ask ? categories() : listed.get("", System.currentTimeMillis());
        if (all != null) for (String[] c : all) if (c[0].equalsIgnoreCase(category.trim())) return c[1];
        return null;
    }

    @Override
    List<Channel> liveInCategory(String category) throws IOException {
        if (category == null || category.trim().isEmpty()) return new ArrayList<>();
        String known = listedSlug(category, false), slug = known != null ? known : J.slug(category);
        if (slug.isEmpty()) return new ArrayList<>();
        JSONArray a;
        try {
            a = items("category/" + slug);
        } catch (IOException e) {
            if (!missing(e)) throw e;
            // Not where its name says ("Finance & Crypto" is at finance): where Rumble's list has it, if it does.
            try {
                String real = known != null ? null : listedSlug(category, true);
                if (real == null || real.equals(slug)) return new ArrayList<>(); // Rumble has no such category
                a = items("category/" + real);
            } catch (IOException again) {
                if (missing(again)) return new ArrayList<>();
                throw again;
            }
        }
        List<Channel> out = new ArrayList<>();
        for (int i = 0; i < a.length() && out.size() < PAGE; i++) {
            JSONObject it = a.optJSONObject(i);
            if (it == null || !it.optBoolean("live")) continue;
            JSONObject by = it.optJSONObject("by");
            String rel = by == null ? "" : J.str(by, "relative_url").replaceFirst("^/", "");
            if (rel.isEmpty()) continue;
            Channel c = new Channel();
            c.service = Service.RUMBLE;
            c.id = rel;
            c.login = rel;
            c.name = J.first(J.str(by, "name"), rel.substring(rel.indexOf('/') + 1));
            c.avatar = J.str(by, "thumb");
            markLive(c, it);
            c.liveCategory = category;
            addOnce(out, c);
        }
        return out;
    }

    /** The channel is live with this item of its page's list. */
    private static void markLive(Channel c, JSONObject it) {
        c.live = true;
        c.liveTitle = J.str(it, "title");
        c.viewers = it.optLong("watching_now");
        c.liveThumb = J.str(it, "thumb");
        c.liveVideoId = J.str(it, "permalink_id");
        c.liveStartedAt = startedAt(it);
        c.playUrl = hls(it);
    }

    /** When an item of a channel page's list began: its stream, or else its upload. */
    private static long startedAt(JSONObject it) {
        return J.utc(J.first(J.str(it, "live_streamed_on"), J.str(it, "upload_date")));
    }

    /** Adds the channel unless it is already in the list (a channel with two streams shows once). */
    private static void addOnce(List<Channel> out, Channel c) {
        for (Channel x : out) if (x.id.equalsIgnoreCase(c.id)) return;
        out.add(c);
    }

    /** The JSON list a category's page carries, or an empty list. */
    private JSONArray items(String path) throws IOException {
        JSONArray a = listIn(page(path));
        return a == null ? new JSONArray() : a;
    }

    /** What a channel's tab ({@code path}) lists. A page that came without its list isn't an empty one: it throws, unless it says so itself. */
    private JSONArray tab(String path) throws IOException {
        String tab = page(path);
        JSONArray a = listIn(tab);
        return a != null ? a : streams(tab);
    }

    /** The JSON list a page carries; null when it has none, or one that can't be read. */
    private static JSONArray listIn(String page) {
        try {
            return new JSONObject(itemsJson(page)).optJSONArray("items");
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    @Override
    boolean tellsStreamers() {
        return true;
    }

    @Override
    java.util.Set<String> neverStreamed(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        return eachNeverStreamed(ids, id -> streamed(page(id + "/livestreams")), answered);
    }

    /**
     * Whether a channel's Live tab lists anything (a stream on now, planned or past). Nothing listed counts as "never
     * streamed" only when the page says so itself ("No videos found" under the tab): one without its list for another
     * reason says nothing, and throws.
     */
    static boolean streamed(String liveTab) throws IOException {
        return streams(liveTab).length() > 0;
    }

    /** What a channel's Live (or Videos) tab lists: nothing only where the page says so itself, else it throws. */
    private static JSONArray streams(String liveTab) throws IOException {
        JSONArray a = listIn(liveTab);
        if (a != null && a.length() > 0) return a;
        if (liveTab.contains("No videos found")) return new JSONArray();
        throw new IOException("Rumble's page doesn't say whether that channel has streamed");
    }

    @Override
    boolean tellsLastStream() {
        return true;
    }

    /** One request for each channel: its Live tab, as {@link #neverStreamed} reads it. */
    @Override
    Map<String, Long> lastStreamed(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        return each(ids, id -> lastStreamed(page(id + "/livestreams"), System.currentTimeMillis()), answered);
    }

    @Override
    boolean tellsLastVideo() {
        return true;
    }

    /** One request for each channel: its Videos tab. */
    @Override
    Map<String, Long> lastPosted(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        return each(ids, id -> lastPosted(page(id + "/videos")), answered);
    }

    /** When the newest video on a channel's Videos tab was put up; 0 when the tab says it has none. A page without its list throws. */
    static Long lastPosted(String videosTab) throws IOException {
        JSONArray a = streams(videosTab);
        long last = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject it = a.optJSONObject(i);
            if (it != null) last = Math.max(last, J.utc(J.str(it, "upload_date")));
        }
        return a.length() > 0 && last == 0 ? null : (Long) last; // listed, but without a date: can't be told
    }

    /**
     * When a channel last streamed, by its Live tab: {@code now} for a stream on now, the time one is planned for (now
     * if it's running late), else when its newest past stream ended; 0 when the tab says it has none; null when what it
     * lists has no date (a waiting room kept up long after its time).
     */
    static Long lastStreamed(String liveTab, long now) throws IOException {
        JSONArray a = streams(liveTab);
        if (a.length() == 0) return 0L;
        long last = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject it = a.optJSONObject(i);
            if (it == null) continue;
            if (it.optBoolean("live")) return now;
            long planned = plannedAt(it);
            last = Math.max(last, Planned.streamsAt(planned, now));
            if (planned > 0 || it.optBoolean("live_placeholder")) continue; // what waits to begin hasn't been streamed
            long began = startedAt(it);
            if (began > 0) last = Math.max(last, began + Math.max(0, it.optLong("duration")) * 1000);
        }
        return last > 0 ? last : null;
    }

    static String itemsJson(String page) {
        for (String blob : J.between(page, "<script type=\"application/json\">", "</script>")) {
            String json = blob.trim();
            if (json.startsWith("{\"items\"")) return json;
        }
        return "";
    }

    /** A live card's picture. */
    static String thumb(String card) {
        Matcher m = J.inTag(card, "class=\"thumbnail__image", SRC);
        return m == null ? "" : m.group(1);
    }

    static String title(String card) {
        return J.html(find(TITLE, card));
    }

    static long followers(String card) {
        return J.count(find(ART_FOLLOWERS, card));
    }

    /** The pictures a search page's styles give its channels: the channel's number → address. */
    static Map<String, String> cssAvatars(String page) {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher m = CSS_AVATAR.matcher(page);
        while (m.find()) {
            String css = m.group(2);
            Matcher u = CSS_URL.matcher(css);
            if (!u.find()) continue;
            int end = css.indexOf(')', u.end());
            if (end < 0) continue;
            String url = css.substring(u.end(), end).trim().replaceAll("^['\"]|['\"]$", "");
            if (!url.isEmpty()) out.put(m.group(1), url);
        }
        return out;
    }

    /**
     * Whose page it is (name, picture, followers), for channels with no streams listed: that takes their videos page
     * too, so it's kept for a few hours rather than read again at every check of who's live.
     */
    private final Recent<JSONObject> owners = new Recent<>(200, 6 * 3_600_000L);

    /** When a stream that hasn't begun is planned for (their status 1; 2 is live, 0 over); 0 for any other. */
    static long plannedAt(JSONObject it) {
        return !it.optBoolean("live") && it.optInt("livestream_status") == 1 ? J.utc(J.str(it, "live_datetime")) : 0;
    }

    @Override
    Channel channel(String path) throws IOException {
        return channel(path, "");
    }

    @Override
    Channel playbackChannel(Channel c) throws IOException {
        return channel(c.id, c.liveVideoId);
    }

    /** Which of a channel's streams that are on is shown: the one {@code wanted} names, else the first. Null: none is on. */
    static JSONObject liveOne(JSONArray streams, String wanted) {
        JSONObject first = null;
        for (int i = 0; i < streams.length(); i++) {
            JSONObject it = streams.optJSONObject(i);
            if (it == null || !it.optBoolean("live")) continue;
            if (sameVideo(J.str(it, "permalink_id"), wanted)) return it;
            if (first == null) first = it;
        }
        return first;
    }

    private Channel channel(String path, String wanted) throws IOException {
        Channel c = new Channel();
        c.service = Service.RUMBLE;
        c.id = path;
        c.login = path;
        c.name = path.substring(path.indexOf('/') + 1);
        c.planned = new ArrayList<>();
        JSONArray live = tab(path + "/livestreams"); // a page without its list isn't "offline": it throws
        JSONObject on = liveOne(live, wanted), by = null;
        if (on != null) markLive(c, on);
        for (int i = 0; i < live.length(); i++) {
            JSONObject it = live.optJSONObject(i);
            if (it == null) continue;
            if (by == null) by = it.optJSONObject("by");
            long at = plannedAt(it);
            if (at > 0) c.planned.add(new Planned.Stream(at, 0, J.str(it, "title"), "", J.str(it, "thumb")));
        }
        if (by == null) by = owners.get(path, System.currentTimeMillis());
        if (by == null) {
            JSONObject firstVid = tab(path + "/videos").optJSONObject(0);
            if (firstVid != null) by = firstVid.optJSONObject("by");
            if (by != null) owners.put(path, by, System.currentTimeMillis());
        }
        if (by != null) {
            c.name = J.first(J.str(by, "name"), c.name);
            c.avatar = J.str(by, "thumb");
            c.followers = by.optLong("followers");
        }
        return c;
    }

    @Override
    List<Video> videos(Channel ch) throws IOException {
        Map<String, Video> byId = new LinkedHashMap<>();
        IOException lastErr = null;
        boolean anyOk = false;
        for (String tab : new String[]{"/livestreams", "/videos"}) {
            JSONArray a;
            try {
                a = tab(ch.id + tab);
                anyOk = true;
            } catch (IOException e) {
                lastErr = e;
                continue;
            }
            for (int i = 0; i < a.length(); i++) {
                JSONObject it = a.optJSONObject(i);
                if (it == null || it.optBoolean("is_short") || it.optBoolean("live_placeholder")) continue;
                Video v = video(it, ch);
                if (v.id.isEmpty() || v.playUrl.isEmpty() || byId.containsKey(v.id)) continue;
                byId.put(v.id, v);
            }
        }
        if (!anyOk && lastErr != null) throw lastErr;
        List<Video> out = new ArrayList<>(byId.values());
        Collections.sort(out, (x, y) -> x.live != y.live ? (x.live ? -1 : 1) : Long.compare(y.startedAt, x.startedAt));
        return out;
    }

    private static Video video(JSONObject it, Channel ch) {
        Video v = new Video();
        v.service = Service.RUMBLE;
        v.id = J.str(it, "permalink_id");
        v.title = J.str(it, "title");
        v.live = it.optBoolean("live");
        v.startedAt = startedAt(it);
        v.durationMs = it.optLong("duration") * 1000;
        if (v.live) v.durationMs = StreamView.liveEdge(v.startedAt, System.currentTimeMillis(), v.durationMs);
        v.thumb = J.str(it, "thumb");
        v.playUrl = hls(it);
        return v.by(ch);
    }

    /** A Rumble link is to what the channel is streaming now. */
    static boolean isOn(Channel ch, String slug) {
        return ch.live && sameVideo(ch.liveVideoId, slug);
    }

    /** A link's "v7izxio-the-title" against a video's id, with or without its "v" and title. */
    static boolean sameVideo(String id, String slug) {
        String a = id.replaceFirst("-.*", "").replaceFirst("^v", ""), b = slug.replaceFirst("-.*", "").replaceFirst("^v", "");
        return !a.isEmpty() && a.equalsIgnoreCase(b);
    }

    private static String hls(JSONObject it) {
        JSONArray vs = it.optJSONArray("videos");
        if (vs == null) return "";
        String any = "";
        for (int i = 0; i < vs.length(); i++) {
            JSONObject x = vs.optJSONObject(i);
            if (x == null) continue;
            String u = J.str(x, "url");
            if ("hls".equals(J.str(x, "type"))) return u;
            if (any.isEmpty()) any = u;
        }
        return any;
    }

    @Override
    Video liveRecording(Channel c) throws IOException {
        Channel fresh = c.playUrl.isEmpty() ? playbackChannel(c) : c;
        if (!fresh.live || fresh.playUrl.isEmpty() || fresh.liveVideoId.isEmpty()) return null;
        Video v = new Video();
        v.service = Service.RUMBLE;
        v.id = fresh.liveVideoId;
        v.title = fresh.liveTitle;
        v.live = true;
        v.startedAt = fresh.liveStartedAt;
        v.durationMs = v.startedAt > 0 ? System.currentTimeMillis() - v.startedAt : 0;
        v.thumb = fresh.liveThumb;
        v.playUrl = fresh.playUrl;
        return v.by(fresh);
    }

    @Override
    List<Channel> search(String q) throws IOException {
        String s = page("search/channel?q=" + Http.enc(q));
        Map<String, String> avatars = cssAvatars(s);
        List<Channel> out = new ArrayList<>();
        for (String b : J.between(s, "<article", "</article>")) {
            Channel c = new Channel();
            c.service = Service.RUMBLE;
            c.id = find(ART_HREF, b);
            if (c.id.isEmpty()) continue;
            c.login = c.id;
            c.name = J.html(find(ART_NAME, b));
            if (c.name.isEmpty()) c.name = c.id.substring(c.id.indexOf('/') + 1);
            String avId = find(ART_AVATAR_ID, b);
            if (!avId.isEmpty() && avatars.containsKey(avId)) c.avatar = avatars.get(avId);
            c.followers = followers(b);
            out.add(c);
        }
        return out;
    }

    private static final Pattern VIDEO_NUMBER = Pattern.compile("\"video_id\":(\\d+)");
    /** Where Rumble's chat answers; its emote list says when that changes. */
    private static volatile String chatApi = "https://web7.rumble.com/chat/api";

    /** The live stream's chat number, from its page; "" when it has none. */
    static String chatId(String liveVideoId) throws IOException {
        String page = liveVideoId.startsWith("http") ? liveVideoId : SITE + (liveVideoId.startsWith("/") ? "" : "/") + liveVideoId;
        return find(VIDEO_NUMBER, Http.getString(page, null));
    }

    /** A live stream's chat as it happens: one "data: {…}" line for each batch of messages. */
    static String chatFeed(String chatId) {
        return chatApi + "/chat/" + chatId + "/stream";
    }

    /** The emotes a chat can use (the channel's and Rumble's own): name → picture. */
    static Map<String, String> chatEmotes(String chatId) throws IOException {
        JSONObject o = Http.getJsonObject(SITE + "/service.php?name=emote.list&chat_id=" + chatId);
        JSONObject user = o.optJSONObject("user"), chat = user == null ? null : user.optJSONObject("chat");
        String api = chat == null ? "" : J.str(chat, "endpoint");
        if (api.matches("https://[a-z0-9-]+\\.rumble\\.com/[a-z0-9/]+")) chatApi = api;
        Map<String, String> out = new LinkedHashMap<>();
        JSONObject data = o.optJSONObject("data");
        JSONArray sets = data == null ? null : data.optJSONArray("items");
        for (int i = 0; sets != null && i < sets.length(); i++) {
            JSONObject set = sets.optJSONObject(i);
            JSONArray list = set == null ? null : set.optJSONArray("emotes");
            for (int k = 0; list != null && k < list.length(); k++) {
                JSONObject e = list.optJSONObject(k);
                String file = e == null ? "" : J.str(e, "file");
                if (file.startsWith("https://")) out.put(J.str(e, "name"), file);
            }
        }
        return out;
    }

    private static String find(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? m.group(1) : "";
    }
}

package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/** Kick, through the same public JSON the kick.com pages read. Channel id = slug. */
class KickProvider extends Provider { // not final: a test answers its searches itself
    static final String SITE = "https://kick.com";

    @Override
    Service service() {
        return Service.KICK;
    }

    /** Where Kick's JSON comes from: the network, unless a test stands in for it. */
    interface Web {
        /** A JSONObject or JSONArray. */
        Object get(String url) throws IOException;
    }

    Web web = Http::getJson;

    private JSONObject json(String url) throws IOException {
        return Http.object(web.get(url));
    }

    @Override
    List<Channel> liveNow() throws IOException {
        return live(24, "", Provider.language());
    }

    /**
     * Live streams, most watched first; `query` is "" or "&category=…" / "&subcategory=…". With a
     * {@code language} ("": any), Kick doesn't filter, so up to three pages are read and filtered here.
     */
    private List<Channel> live(int want, String query, String language) throws IOException {
        String base = SITE + "/stream/livestreams/en?limit=" + (language.isEmpty() ? want : 32) + "&sort=desc" + query + "&page=";
        if (language.isEmpty()) return parseLive(json(base + 1));
        List<Channel> out = new ArrayList<>();
        for (int page = 1; page <= 3 && out.size() < want; page++) {
            List<Channel> got = parseLive(json(base + page));
            for (Channel c : got) if (Provider.speaks(c, language) && out.size() < want) out.add(c);
            if (got.size() < 32) break;
        }
        return out;
    }

    private List<Channel> parseLive(JSONObject o) {
        List<Channel> out = new ArrayList<>();
        JSONArray data = o.optJSONArray("data");
        if (data == null) return out;
        for (int i = 0; i < data.length(); i++) {
            JSONObject s = data.optJSONObject(i);
            JSONObject ch = s == null ? null : s.optJSONObject("channel");
            if (ch == null) continue;
            Channel c = basics(ch);
            c.live = true;
            c.liveTitle = J.str(s, "session_title");
            c.language = J.str(s, "language");
            c.viewers = s.optLong("viewer_count", s.optLong("viewers"));
            c.liveCategory = firstCategory(s.optJSONArray("categories"));
            c.liveStartedAt = J.utc(J.str(s, "start_time"));
            JSONObject th = s.optJSONObject("thumbnail");
            if (th != null) c.liveThumb = J.str(th, "src");
            out.add(c);
        }
        return out;
    }

    private final Map<String, String> catSlugs = new HashMap<>();
    private final Map<String, String> parentCats = new HashMap<>();
    /** How long the two lists are kept: they hardly change. After one that didn't load, how long until they're asked for again. */
    private static final long CATS_MS = 3_600_000L, CATS_AGAIN_MS = 60_000;
    private long catsAskedAt, catsKeepMs;
    /** The time for the categories' lists: the clock, unless a test moves it on. */
    java.util.function.LongSupplier clock = System::currentTimeMillis;

    /** Kick's own categories and its popular ones, with their address names: asked for together, when they're due. */
    private void loadCategories() throws IOException {
        try {
            askingCats.lockInterruptibly(); // whoever waits while Kick is slow can still give up
        } catch (InterruptedException e) {
            throw Workers.cancelled();
        }
        try {
            categoriesIfDue();
        } finally {
            askingCats.unlock();
        }
    }

    private final java.util.concurrent.locks.ReentrantLock askingCats = new java.util.concurrent.locks.ReentrantLock();

    private void categoriesIfDue() throws IOException {
        long now = clock.getAsLong(), age = now - catsAskedAt;
        if (age >= 0 && age < catsKeepMs) return;
        try {
            boolean whole = askCategories();
            catsKeepMs = whole ? CATS_MS : CATS_AGAIN_MS;
        } catch (IOException e) {
            if (Workers.wasCancelled(e)) throw e; // its screen closed: says nothing about Kick
            catsKeepMs = CATS_AGAIN_MS;
        }
        catsAskedAt = now;
    }

    /** Asks for both lists; false when only the popular ones came. */
    private boolean askCategories() throws IOException {
        boolean whole = false;
        try {
            Object raw = web.get(SITE + "/api/v1/categories");
            if (raw instanceof JSONArray) {
                JSONArray pa = (JSONArray) raw;
                Map<String, String> found = new HashMap<>();
                for (int i = 0; i < pa.length(); i++) {
                    JSONObject c = pa.optJSONObject(i);
                    if (c == null) continue;
                    String name = J.str(c, "name"), slug = J.str(c, "slug");
                    if (!name.isEmpty() && !slug.isEmpty()) found.put(name.toLowerCase(Locale.ROOT), slug);
                }
                if (found.containsKey("games")) found.put("gaming", found.get("games"));
                take(parentCats, found);
                whole = true;
            }
        } catch (IOException e) {
            if (Workers.wasCancelled(e)) throw e;
        }
        JSONObject o = json(SITE + "/api/v1/subcategories?limit=60&page=1");
        JSONArray data = o.optJSONArray("data");
        if (data == null) return false;
        Map<String, String> found = new HashMap<>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject sc = data.optJSONObject(i);
            if (sc == null) continue;
            String name = J.str(sc, "name"), slug = J.str(sc, "slug");
            if (name.isEmpty() || slug.isEmpty()) continue;
            found.put(name.toLowerCase(Locale.ROOT), slug);
        }
        take(catSlugs, found);
        return whole;
    }

    /** The new list in the old one's place, in one step for those looking in it. */
    private synchronized void take(Map<String, String> cats, Map<String, String> found) {
        cats.clear();
        cats.putAll(found);
    }

    /**
     * Kick's own address name for a category that isn't among the popular ones it lists: the one a search found it
     * with, or (followed before this start, or typed) the one a search for its name finds now, asked for once. ""
     * when Kick has none called that; no answer isn't remembered.
     */
    String foundSlug(String category, String key) {
        String slug = foundSlugs.get(key, 0);
        if (slug != null) return slug;
        try {
            searchCategories(category);
        } catch (IOException e) {
            return "";
        }
        slug = foundSlugs.get(key, 0);
        if (slug == null) foundSlugs.put(key, slug = "", 0);
        return slug;
    }

    @Override
    List<Channel> liveInCategory(String category) throws IOException {
        return inCategory(category, Provider.language());
    }

    @Override
    List<Channel> liveToCount(String category) throws IOException {
        return inCategory(category, "");
    }

    private List<Channel> inCategory(String category, String language) throws IOException {
        if (category == null || category.trim().isEmpty()) return new ArrayList<>();
        try {
            loadCategories();
        } catch (IOException ignored) {
        }
        String key = category.trim().toLowerCase(Locale.ROOT);
        String parent, slug;
        synchronized (this) {
            parent = parentCats.get(key);
            slug = catSlugs.get(key);
        }
        if (parent != null) {
            return live(PAGE, "&category=" + Http.enc(parent), language);
        }
        if (slug == null) slug = foundSlug(category, key);
        if (!slug.isEmpty()) {
            return live(PAGE, "&subcategory=" + Http.enc(slug), language);
        }
        // Custom topic: try subcategory slug, but verify results match so Kick's fallback doesn't dump unrelated streams.
        String guess = J.slug(key);
        if (guess.isEmpty()) return new ArrayList<>();
        List<Channel> raw = live(20, "&subcategory=" + Http.enc(guess), language);
        List<Channel> filtered = new ArrayList<>();
        for (Channel c : raw) {
            if (c.liveCategory.toLowerCase(Locale.ROOT).contains(key) || c.liveTitle.toLowerCase(Locale.ROOT).contains(key)) {
                filtered.add(c);
            }
        }
        return filtered;
    }

    @Override
    Channel channel(String slug) throws IOException {
        JSONObject o = json(SITE + "/api/v2/channels/" + Http.enc(slug));
        Channel c = basics(o);
        c.gone = banned(o);
        if (c.numericId > 0) numbers.put(slug, c.numericId);
        c.followers = J.parseLong(o.opt("followers_count"));
        c.hasPastStreams = o.optBoolean("vod_enabled", true);
        Replays.rememberKick(slug, c.hasPastStreams);
        if (!c.login.equalsIgnoreCase(slug)) Replays.rememberKick(c.login, c.hasPastStreams);
        JSONObject u = o.optJSONObject("user");
        if (u != null) c.bio = J.str(u, "bio");
        JSONObject ls = o.optJSONObject("livestream");
        if (ls != null && ls.optBoolean("is_live", true)) {
            c.live = true;
            c.liveTitle = J.str(ls, "session_title");
            c.viewers = ls.optLong("viewer_count");
            c.liveCategory = firstCategory(ls.optJSONArray("categories"));
            c.liveStartedAt = J.utc(J.str(ls, "start_time"));
            JSONObject th = ls.optJSONObject("thumbnail");
            if (th != null) c.liveThumb = th.optString("url", th.optString("src", ""));
        }
        return c;
    }

    /** Channels' numbers, as the live check last said (it asks about every one of them). */
    private final Map<String, Long> numbers = new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    boolean hasSchedules() {
        return true;
    }

    @Override
    Map<String, List<Planned.Stream>> schedules(List<Store.Followed> list) throws IOException {
        long now = System.currentTimeMillis();
        String days = "/calendar/events?from_utc=" + Clips.iso(now) + "&to_utc=" + Clips.iso(now + 14 * 86_400_000L);
        return eachSchedule(list, slug -> planned(json("https://web.kick.com/api/v1/channels/" + number(slug) + days)));
    }

    /** A channel's number: the one known, else asked for. */
    private long number(String slug) throws IOException {
        Long known = numbers.get(slug);
        return known != null ? known : channel(slug).numericId;
    }

    /** The streams on a channel's calendar (one that began hours ago and isn't over comes first in it). */
    static List<Planned.Stream> planned(JSONObject answer) {
        JSONObject data = answer.optJSONObject("data");
        JSONArray a = data == null ? null : data.optJSONArray("events");
        List<Planned.Stream> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e != null) out.add(new Planned.Stream(J.utc(J.str(e, "utc_start_datetime")), J.utc(J.str(e, "utc_end_datetime")),
                    J.str(e, "title"), J.str(e.optJSONObject("category"), "name"), ""));
        }
        return out;
    }

    @Override
    List<Video> videos(Channel ch) throws IOException {
        long numeric = ch.numericId != 0 ? ch.numericId : number(ch.id);
        JSONObject o = json("https://web.kick.com/api/v1/channels/" + numeric + "/videos");
        List<Video> out = new ArrayList<>();
        JSONArray a = o.optJSONArray("data");
        if (a == null && !o.has("data")) throw new IOException("Kick didn't list that channel's past streams"); // not "it has none"
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s == null) continue;
            String status = J.str(s, "status");
            if (!status.isEmpty() && !"public".equals(status)) continue;
            Video x = new Video();
            x.service = Service.KICK;
            x.id = J.str(s, "id");
            if (x.id.isEmpty()) continue;
            x.title = J.str(s, "title");
            x.durationMs = s.optLong("duration") * 1000;
            x.startedAt = J.utc(J.str(s, "start_time"));
            x.live = s.optBoolean("is_live");
            x.views = s.optLong("viewer_count", s.optLong("views"));
            if (x.live) x.durationMs = StreamView.liveEdge(x.startedAt, System.currentTimeMillis(), x.durationMs);
            JSONObject cat = s.optJSONObject("category");
            if (cat != null) x.category = J.str(cat, "name");
            JSONObject th = s.optJSONObject("thumbnail");
            if (th != null) x.thumb = J.str(th, "src");
            fill(x, ch, numeric);
            out.add(x);
        }
        return out;
    }

    @Override
    boolean tellsLastStream() {
        return true;
    }

    /** Two requests for each channel: the one the live check makes, then its past streams unless it's live. */
    @Override
    Map<String, Long> lastStreamed(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        return each(ids, slug -> lastStreamed(channel(slug), this::videos, System.currentTimeMillis()), answered);
    }

    /** A channel's past streams, as {@link #videos} reads them. */
    interface Past {
        List<Video> of(Channel c) throws IOException;
    }

    /**
     * When the channel last streamed: now while it's live, else when its newest past stream ended. Null (can't be told)
     * when it lists none, or doesn't keep them: its newest kept one may be older than its last stream.
     */
    static Long lastStreamed(Channel c, Past past, long now) throws IOException {
        if (c.live) return now;
        return c.hasPastStreams ? lastEnded(past.of(c)) : null;
    }

    private static void fill(Video x, Channel ch, long numeric) {
        x.by(ch).playUrl = String.valueOf(numeric); // Kick: numeric channel id, used for chat replay
    }

    @Override
    Video liveRecording(Channel ch) throws IOException {
        if (!ch.hasPastStreams) return null;
        JSONObject o = json("https://web.kick.com/api/v1/channels/" + Http.enc(ch.id) + "/livestream");
        JSONObject data = o.optJSONObject("data");
        JSONObject ls = data == null ? null : data.optJSONObject("livestream");
        if (ls == null || J.str(ls, "id").isEmpty()) return null;
        long numeric = ch.numericId;
        if (numeric == 0) {
            Channel fresh = channel(ch.id);
            if (!fresh.hasPastStreams) return null;
            numeric = fresh.numericId;
        }
        Video v = new Video();
        v.service = Service.KICK;
        v.id = J.str(ls, "id");
        v.title = J.str(ls, "title");
        v.startedAt = J.utc(J.str(ls, "start_time"));
        v.durationMs = v.startedAt > 0 ? Math.max(0, System.currentTimeMillis() - v.startedAt) : 0;
        JSONObject cat = ls.optJSONObject("category");
        if (cat != null) v.category = J.str(cat, "name");
        JSONObject th = ls.optJSONObject("thumbnail");
        if (th != null) v.thumb = J.str(th, "src");
        fill(v, ch, numeric);
        v.live = true;
        return v;
    }

    /**
     * Kick answers a search with channels and categories together: asked once for both lists (each is wanted for the
     * same words at the same moment), and kept a minute.
     */
    private final Recent<JSONObject> searched = new Recent<>(4, 60_000);
    /** The address names of categories a search found: the popular ones' are in {@link #catSlugs}. */
    private final Recent<String> foundSlugs = new Recent<>(64);

    JSONObject searched(String q) throws IOException {
        String words = q.trim();
        return searched.fetch(words.toLowerCase(Locale.ROOT), System::currentTimeMillis, () -> json(SITE + "/api/search?searched_word=" + Http.enc(words)));
    }

    @Override
    List<Category> searchCategories(String q) throws IOException {
        if (q == null || q.trim().isEmpty()) return new ArrayList<>();
        List<String[]> found = categoriesIn(searched(q));
        List<Category> out = new ArrayList<>();
        for (String[] c : found) {
            foundSlugs.put(c[0].toLowerCase(Locale.ROOT), c[1], 0); // every one's, the ones past those listed too
            if (out.size() < TwitchProvider.CATEGORIES) out.add(new Category(Service.KICK, c[0], c[2]));
        }
        return out;
    }

    /** A category's picture at the smallest size Kick lists (about 200 dots wide: a tile's), or the only one it gives. */
    static String banner(JSONObject category) {
        JSONObject b = category.optJSONObject("banner");
        if (b == null) return "";
        String[] sizes = J.str(b, "srcset").split(",");
        String smallest = sizes[sizes.length - 1].trim().split("\\s+")[0];
        return smallest.startsWith("http") ? smallest : J.str(b, "src");
    }

    /** A search answer's categories as {name, address name, picture}, the most watched first (Kick lists them in no such order). */
    static List<String[]> categoriesIn(JSONObject answer) {
        JSONArray a = answer.optJSONArray("categories");
        List<JSONObject> all = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject c = a.optJSONObject(i);
            if (c != null && !J.str(c, "name").isEmpty() && !J.str(c, "slug").isEmpty() && c.isNull("deleted_at")) all.add(c);
        }
        all.sort((x, y) -> Long.compare(J.parseLong(y.opt("viewers")), J.parseLong(x.opt("viewers")))); // stable: Kick's order among equals
        List<String[]> out = new ArrayList<>();
        for (JSONObject c : all) out.add(new String[]{J.str(c, "name"), J.str(c, "slug"), banner(c)});
        return out;
    }

    @Override
    List<Channel> search(String q) throws IOException {
        JSONObject o = searched(q);
        List<Channel> out = new ArrayList<>();
        JSONArray a = o.optJSONArray("channels");
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject ch = a.optJSONObject(i);
            if (ch == null || ch.optBoolean("is_banned")) continue;
            Channel c = basics(ch);
            c.live = ch.optBoolean("isLive", false);
            c.followers = J.parseLong(ch.opt("followers_count"));
            if (c.followers == 0) c.followers = J.parseLong(ch.opt("followersCount"));
            out.add(c);
        }
        return out;
    }

    private static final Pattern RECORDING = Pattern.compile("recording_url\\\\?\"\\s*:\\s*\\\\?\"(https://[^\"\\\\]+?\\.m3u8)");

    /**
     * The recording's HLS playlist (every quality, plays in the app's own player), from Kick's public
     * video page. A recording that is still live gives a snapshot of the stream so far.
     */
    static String recordingUrl(Video v) throws IOException {
        return recordingUrl(() -> Http.getString(videoPageUrl(v, 0), null));
    }

    interface RecordingPage {
        String load() throws IOException;
    }

    static String recordingUrl(RecordingPage page) throws IOException {
        Matcher m = RECORDING.matcher(page.load());
        if (!m.find()) return null;
        return m.group(1).replace("\\u0026", "&");
    }

    static String videoPageUrl(Video v, long startMs) {
        String u = SITE + "/" + Http.enc(v.channelLogin.isEmpty() ? v.channelId : v.channelLogin) + "/videos/" + Http.enc(v.id);
        if (startMs > 0) u += "?t=" + (startMs / 1000);
        return u;
    }

    // ---------------- chat replay ----------------

    @Override
    ChatSource chat(Video v) {
        final String chatId = v.playUrl;
        if (chatId == null || chatId.isEmpty() || "0".equals(chatId)) return null;
        return fromMs -> {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            JSONObject o = Http.getJsonObject("https://web.kick.com/api/v1/chat/" + chatId + "/history?start_time="
                    + Http.enc(f.format(new Date(fromMs))));
            List<ChatSource.Message> out = new ArrayList<>();
            JSONObject data = o.optJSONObject("data");
            JSONArray a = data == null ? null : data.optJSONArray("messages");
            if (a == null) return out;
            for (int i = 0; i < a.length(); i++) {
                ChatSource.Message x = chatLine(a.optJSONObject(i));
                if (x != null) out.add(x);
            }
            return out;
        };
    }

    /**
     * The message pinned in a chat, as Kick's chat list has its lines: from what holds it, the list's
     * {@code data.pinned_message} or the feed's pin event (both {@code {message, duration, …}}); null: nothing is pinned.
     */
    static JSONObject pinned(JSONObject holder) {
        JSONObject m = holder == null ? null : holder.optJSONObject("message");
        return m == null || J.str(m, "id").isEmpty() ? null : m;
    }

    /**
     * One Kick chat message, live or replayed, read the same way for both: null for what isn't a chat line (no sender,
     * or a type other than a message or a reply).
     */
    static ChatSource.Message chatLine(JSONObject m) {
        if (m == null) return null;
        String type = J.str(m, "type");
        if (!type.isEmpty() && !"message".equals(type) && !"reply".equals(type)) return null;
        JSONObject s = m.optJSONObject("sender");
        String user = s == null ? "" : J.str(s, "username");
        if (user.isEmpty()) return null;
        ChatSource.Message x = new ChatSource.Message();
        x.id = J.str(m, "id");
        x.at = J.utc(J.str(m, "created_at"));
        String raw = J.str(m, "content");
        x.parts = Emotes.kickParts(raw);
        x.emoteOnly = Emotes.emoteOnly(x.parts);
        x.text = LiveChat.textOf(x.parts).trim(); // as live chat has it: a word right beside an emote is still a word
        x.user = user;
        JSONObject id = s.optJSONObject("identity");
        x.color = LiveChat.nameColor(id == null ? "" : J.str(id, "color"), user);
        x.badges = Badges.kick(id);
        x.roles = ChatStats.kickRoles(id);
        if ("reply".equals(type)) x.reply = reply(m.opt("metadata"));
        return x;
    }

    /** Who a reply answers, and their message: Kick sends it beside the line, as JSON or as its text. */
    private static ChatReply reply(Object metadata) {
        JSONObject d = null;
        try {
            d = metadata instanceof JSONObject ? (JSONObject) metadata : new JSONObject(String.valueOf(metadata));
        } catch (org.json.JSONException none) { // shown as an ordinary line
        }
        JSONObject to = d == null ? null : d.optJSONObject("original_sender"), said = d == null ? null : d.optJSONObject("original_message");
        return to == null ? null : ChatReply.of(J.str(to, "username"), Emotes.kickParts(said == null ? "" : J.str(said, "content")));
    }

    // ---------------- parsing ----------------

    /** Kick still answers for some banned channels, and says so: counted with the ones it has no more ({@link Provider#gone}). */
    static boolean banned(JSONObject channel) {
        return channel.optBoolean("is_banned", false);
    }

    private static Channel basics(JSONObject ch) {
        Channel c = new Channel();
        c.service = Service.KICK;
        c.numericId = ch.optLong("id");
        c.id = J.str(ch, "slug");
        c.login = c.id;
        c.playUrl = J.str(ch, "playback_url");
        JSONObject u = ch.optJSONObject("user");
        if (u != null) {
            c.name = J.str(u, "username");
            c.avatar = J.first(J.str(u, "profile_pic"), J.str(u, "profilePic"));
        }
        if (c.avatar.isEmpty()) c.avatar = J.first(J.str(ch, "profile_pic"), J.str(ch, "profilePic"));
        if (c.name.isEmpty()) c.name = c.id;
        return c;
    }

    private static String firstCategory(JSONArray cats) {
        if (cats == null || cats.length() == 0) return "";
        JSONObject c = cats.optJSONObject(0);
        return c == null ? "" : J.str(c, "name");
    }
}

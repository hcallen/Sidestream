package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Twitch, through its official Helix API. Twitch's API needs a token: either a sign-in with a code
 * (client ID only), or an app token from a client ID + secret (no account). Channel id = user id.
 */
final class TwitchProvider extends Provider {
    private final AppToken appToken = new AppToken();
    private volatile OAuth auth;
    private final Object authMaking = new Object();

    /**
     * Sign-in with a code: for everything when no client secret is entered, and always for reading
     * the channels your account follows. A secret, when there is one, goes along with the code.
     * Screens ask this while drawing (is Twitch ready?), so it never waits for a request.
     */
    OAuth auth() {
        String id = Keys.get(Keys.TWITCH_CLIENT_ID), secret = Keys.get(Keys.TWITCH_CLIENT_SECRET);
        OAuth a = auth;
        if (a != null && a.clientIs(id, secret.isEmpty() ? null : secret)) return a;
        synchronized (authMaking) {
            a = auth;
            if (a == null || !a.clientIs(id, secret.isEmpty() ? null : secret)) {
                OAuth.Config c = new OAuth.Config();
                c.deviceUrl = "https://id.twitch.tv/oauth2/device";
                c.tokenUrl = "https://id.twitch.tv/oauth2/token";
                c.clientId = id;
                c.clientSecret = secret.isEmpty() ? null : secret;
                c.scope = "user:read:follows";
                c.scopeParam = "scopes";
                auth = a = new OAuth("twitch", c);
            }
            return a;
        }
    }

    boolean hasSecret() {
        return !Keys.get(Keys.TWITCH_CLIENT_SECRET).isEmpty();
    }

    boolean signedIn() {
        return auth().configured() && auth().signedIn();
    }

    void signOut() {
        auth().signOut();
    }

    @Override
    Service service() {
        return Service.TWITCH;
    }

    @Override
    boolean ready() {
        return !Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty() && (hasSecret() || signedIn());
    }

    @Override
    String notReadyReason() {
        if (Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty()) return "Add your Twitch client ID in Settings ▶ Twitch and sign in";
        return "Sign in to Twitch in Settings";
    }

    /**
     * An app token: lasts about two months, renewed when it runs out or the keys change. One request at a time,
     * under a lock of its own: nothing that only reads (is Twitch ready?) ever waits for it.
     */
    static final class AppToken {
        interface Request {
            /** Twitch's answer: "access_token" and "expires_in" (seconds). */
            JSONObject send() throws IOException;
        }

        private static final class Held {
            final String token, forKeys;
            final long until;

            Held(String token, String forKeys, long until) {
                this.token = token;
                this.forKeys = forKeys;
                this.until = until;
            }
        }

        private volatile Held held;
        private final Object renewing = new Object();

        /** The token made for these keys if it is still good at {@code now}, else null. Never waits. */
        String current(String forKeys, long now) {
            Held h = held;
            return h != null && !h.token.isEmpty() && h.forKeys.equals(forKeys) && now < h.until ? h.token : null;
        }

        /** The current token, or a new one. {@code renew}: Twitch refused the current one, so it is replaced. */
        String get(String forKeys, boolean renew, Request request) throws IOException {
            Held refused = held;
            String t = renew ? null : current(forKeys, System.currentTimeMillis());
            if (t != null) return t;
            synchronized (renewing) {
                // Someone else renewed it while this waited: theirs, not one more request.
                if (!renew || held != refused) t = current(forKeys, System.currentTimeMillis());
                if (t != null) return t;
                JSONObject o = request.send();
                Held h = new Held(J.str(o, "access_token"), forKeys,
                        System.currentTimeMillis() + Math.max(60, o.optLong("expires_in", 3600) - 300) * 1000L);
                held = h;
                return h.token;
            }
        }
    }

    /** {@code refused}: the token Twitch just refused, to be replaced (null: none was). */
    private String token(String refused) throws IOException {
        if (!hasSecret()) return auth().token(refused);
        String id = Keys.get(Keys.TWITCH_CLIENT_ID), secret = Keys.get(Keys.TWITCH_CLIENT_SECRET);
        if (id.isEmpty() || secret.isEmpty()) throw new IOException(notReadyReason());
        try {
            return appToken.get(id + "\n" + secret, refused != null, () -> {
                Map<String, String> f = new java.util.LinkedHashMap<>();
                f.put("client_id", id);
                f.put("client_secret", secret);
                f.put("grant_type", "client_credentials");
                return Http.postFormObject("https://id.twitch.tv/oauth2/token", f);
            });
        } catch (Http.HttpError e) {
            throw noToken(e);
        }
    }

    /** Why there's no app token: the keys only when Twitch says so; its own trouble, or being asked too often, says nothing about them. */
    static IOException noToken(Http.HttpError e) {
        if (e.code != 400 && e.code != 401 && e.code != 403) return e;
        return new IOException("Twitch didn't accept the client ID and secret. Check them in Settings ▶ Twitch.");
    }

    /** Twitch's API, for other parts of the app (chat emotes). */
    JSONObject api(String path) throws IOException {
        return helix(path);
    }

    /** Where answers from Twitch's API (with the app's token) come from: Twitch, unless a test stands in for it. */
    interface Web {
        JSONObject get(String path) throws IOException;
    }

    Web web = path -> helix(path, false);

    private JSONObject helix(String path) throws IOException {
        return web.get(path);
    }

    /** {@code own}: with the signed-in account's own token (needed for its follows) rather than the app's. */
    private JSONObject helix(String path, boolean own) throws IOException {
        return signed(own, h -> Http.getJsonObject("https://api.twitch.tv/helix/" + path, h));
    }

    interface Call {
        JSONObject with(Map<String, String> headers) throws IOException;
    }

    /** A request with the token; one Twitch refuses is replaced, once. */
    JSONObject signed(boolean own, Call call) throws IOException {
        String refused = null;
        while (true) {
            Map<String, String> h = new HashMap<>();
            h.put("Client-Id", Keys.get(Keys.TWITCH_CLIENT_ID));
            String t = own ? auth().token(refused) : token(refused);
            h.put("Authorization", "Bearer " + t);
            try {
                return call.with(h);
            } catch (Http.HttpError e) {
                if (e.code != 401 || refused != null) throw e;
                refused = t;
            }
        }
    }

    /** A past stream's link, without https:// and www.: twitch.tv/videos/123 (or …/channel/video/123); group 1 is its number. */
    static final java.util.regex.Pattern VIDEO_LINK = java.util.regex.Pattern.compile("^(?:m\\.)?twitch\\.tv/(?:[\\w]+/)?videos?/(\\d+)");

    private static String size(String template, int w, int h) {
        // Past streams use %{width}, live ones {width}: the longer form first, or a stray % is left behind.
        return template.replace("%{width}", String.valueOf(w)).replace("%{height}", String.valueOf(h))
                .replace("{width}", String.valueOf(w)).replace("{height}", String.valueOf(h));
    }

    /**
     * A past stream's picture: one of the four frames Twitch keeps from it (the same one each time for a
     * stream), rather than always its first. Still being processed: the live picture, or the channel's.
     */
    static String vodThumb(String raw, String videoId, Channel ch) {
        if (raw.isEmpty() || raw.contains("/_404/")) return !ch.liveThumb.isEmpty() ? ch.liveThumb : ch.avatar;
        String u = size(raw, 480, 270).replace("//thumb/", "/thumb/");
        return u.replace("/thumb/thumb0-", "/thumb/thumb" + Math.floorMod(videoId.hashCode(), 4) + "-");
    }

    /** "&language=xx" when a stream language is chosen. */
    private static String lang() {
        return Provider.language().isEmpty() ? "" : "&language=" + Http.enc(Provider.language());
    }

    private static Channel fromStream(JSONObject s) {
        Channel c = new Channel();
        c.service = Service.TWITCH;
        c.id = J.str(s, "user_id");
        c.login = J.str(s, "user_login");
        c.name = J.first(J.str(s, "user_name"), c.login);
        c.live = true;
        c.liveTitle = J.str(s, "title");
        c.liveCategory = J.str(s, "game_name");
        c.language = J.str(s, "language");
        c.viewers = s.optLong("viewer_count");
        c.liveStartedAt = J.utc(J.str(s, "started_at"));
        c.twitchCheckedAt = android.os.SystemClock.elapsedRealtime();
        String rawThumb = size(J.str(s, "thumbnail_url"), 480, 270);
        c.liveThumb = rawThumb.isEmpty() ? "" : rawThumb + "?t=" + (System.currentTimeMillis() / 300_000);
        c.liveVideoId = J.str(s, "id"); // stream id, matched against the archive video's stream_id
        return c;
    }

    /** Looks up which account is signed in and remembers it; returns its display name. */
    String loadUser() throws IOException {
        long generation = auth().generation();
        JSONArray a = helix("users", true).optJSONArray("data");
        JSONObject u = a == null ? null : a.optJSONObject(0);
        if (u == null) throw new IOException("Twitch didn't say which account is signed in.");
        auth().setUser(generation, J.str(u, "id"), J.str(u, "display_name"));
        return J.str(u, "display_name");
    }

    /** The channels the signed-in account follows on Twitch, with names and pictures. */
    List<Channel> myFollows() throws IOException {
        if (!signedIn()) throw new IOException("Sign in to Twitch first (Settings ▶ Twitch).");
        String me = auth().userId();
        if (me.isEmpty()) {
            loadUser();
            me = auth().userId();
        }
        List<Channel> out = new ArrayList<>();
        String cursor = "";
        for (int page = 0; page < 50; page++) {
            JSONObject o = helix("channels/followed?first=100&user_id=" + Http.enc(me) + (cursor.isEmpty() ? "" : "&after=" + Http.enc(cursor)), true);
            JSONArray a = o.optJSONArray("data");
            if (a == null || a.length() == 0) break;
            for (int i = 0; i < a.length(); i++) {
                JSONObject x = a.optJSONObject(i);
                Channel c = new Channel();
                c.service = Service.TWITCH;
                c.id = J.str(x, "broadcaster_id");
                c.login = J.str(x, "broadcaster_login");
                c.name = J.first(J.str(x, "broadcaster_name"), c.login);
                if (!c.id.isEmpty()) out.add(c);
            }
            JSONObject pg = o.optJSONObject("pagination");
            cursor = pg == null ? "" : J.str(pg, "cursor");
            if (cursor.isEmpty()) break;
        }
        addUsers(out);
        return out;
    }

    /** Twitch's accounts for up to 100 logins or ids ({@code by} says which) in one request; null when there's nothing to ask. */
    private JSONArray users(String by, List<String> values) throws IOException {
        StringBuilder q = new StringBuilder();
        for (String v : values) {
            if (v == null || v.isEmpty()) continue;
            q.append(q.length() == 0 ? "?" : "&").append(by).append('=').append(Http.enc(v));
        }
        return q.length() == 0 ? null : helix("users" + q).optJSONArray("data");
    }

    /** Channels by their exact login names (100 a request). Names that don't exist are left out. */
    List<Channel> byLogins(List<String> logins) throws IOException {
        List<Channel> out = new ArrayList<>();
        for (int i = 0; i < logins.size(); i += 100) {
            JSONArray a = users("login", logins.subList(i, Math.min(logins.size(), i + 100)));
            if (a == null) continue;
            for (int k = 0; k < a.length(); k++) {
                JSONObject u = a.optJSONObject(k);
                Channel c = new Channel();
                c.service = Service.TWITCH;
                c.id = J.str(u, "id");
                c.login = J.str(u, "login");
                c.name = J.first(J.str(u, "display_name"), c.login);
                c.avatar = J.str(u, "profile_image_url");
                c.bio = J.str(u, "description");
                if (!c.id.isEmpty()) out.add(c);
            }
        }
        return out;
    }

    /**
     * Names and pictures of channels a check of who's live has asked about, kept for a while: the next checks ask
     * Twitch only about the channels they don't have here, instead of about every followed channel every time.
     */
    static final class Known {
        static final long KEEP_MS = 6 * 3_600_000L;
        private static final int MAX = 2000;
        /** Channel id → login, name, picture, description, then when it was asked. */
        private final Map<String, Object[]> byId = new HashMap<>();

        synchronized void put(String id, String login, String name, String avatar, String bio, long now) {
            if (byId.size() >= MAX) byId.clear();
            byId.put(id, new Object[]{login, name, avatar, bio, now});
        }

        /** Fills in the channels it has; returns the ones Twitch still has to be asked about. */
        synchronized List<Channel> fill(List<Channel> list, long now) {
            List<Channel> ask = new ArrayList<>();
            for (Channel c : list) {
                Object[] u = byId.get(c.id);
                long age = u == null ? -1 : now - (Long) u[4];
                if (age < 0 || age >= KEEP_MS) ask.add(c);
                else apply(c, (String) u[0], (String) u[1], (String) u[2], (String) u[3]);
            }
            return ask;
        }
    }

    private final Known known = new Known();

    private static void apply(Channel c, String login, String name, String avatar, String bio) {
        c.login = J.first(c.login, login);
        c.name = J.first(name, c.name, c.login);
        c.avatar = avatar;
        c.bio = bio;
    }

    private void addUsers(List<Channel> list) throws IOException {
        addUsers(list, false);
    }

    /** Fills in names and pictures, 100 channels a request. {@code keep}: followed channels, remembered for the next check. */
    private void addUsers(List<Channel> list, boolean keep) throws IOException {
        long now = System.currentTimeMillis();
        for (int i = 0; i < list.size(); i += 100) {
            List<Channel> part = list.subList(i, Math.min(list.size(), i + 100));
            List<String> ids = new ArrayList<>();
            for (Channel c : part) ids.add(c.id);
            JSONArray a = users("id", ids);
            if (a == null) continue;
            Map<String, JSONObject> byId = new HashMap<>();
            for (int k = 0; k < a.length(); k++) {
                JSONObject obj = a.optJSONObject(k);
                if (obj != null) byId.put(J.str(obj, "id"), obj);
            }
            for (Channel c : part) {
                JSONObject u = byId.get(c.id);
                if (u == null) {
                    // Twitch answered and left a followed channel out: it has no such user (banned or deleted).
                    if (keep && !c.live) c.gone = true;
                    continue;
                }
                apply(c, J.str(u, "login"), J.str(u, "display_name"), J.str(u, "profile_image_url"), J.str(u, "description"));
                if (keep) known.put(c.id, J.str(u, "login"), J.str(u, "display_name"), c.avatar, c.bio, now);
            }
        }
    }

    /** {@link #addUsers} for channels whose live status has arrived: names and pictures only, so it stands without them. */
    private void tryUsers(List<Channel> list, boolean keep) {
        try {
            addUsers(list, keep);
        } catch (IOException namesOnly) { // each keeps the name it has
        }
    }

    /** The live channels in a "streams" answer. */
    private static List<Channel> streams(JSONObject answer) {
        JSONArray a = answer.optJSONArray("data");
        List<Channel> out = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject obj = a.optJSONObject(i);
            if (obj != null) out.add(fromStream(obj));
        }
        return out;
    }

    @Override
    List<Channel> liveNow() throws IOException {
        List<Channel> out = streams(helix("streams?first=24" + lang()));
        tryUsers(out, false);
        return out;
    }

    /** How many categories one search asks a service for: a row of them on the screen. */
    static final int CATEGORIES = 10;

    @Override
    List<Category> searchCategories(String q) throws IOException {
        if (!ready() || q == null || q.trim().isEmpty()) return new ArrayList<>();
        String words = q.trim();
        return new ArrayList<>(categorySearches.fetch(words.toLowerCase(java.util.Locale.ROOT), System::currentTimeMillis,
                () -> categories(categoriesFound(words, CATEGORIES))));
    }

    /** The last few category searches' answers, kept a minute: a filter changed asks for the same words again. */
    private final Recent<List<Category>> categorySearches = new Recent<>(4, 60_000);

    /** Twitch's answer to a search for categories: the first {@code most} it finds. */
    private JSONArray categoriesFound(String q, int most) throws IOException {
        return helix("search/categories?first=" + most + "&query=" + Http.enc(q)).optJSONArray("data");
    }

    /** A search's categories with their box art, in its order. */
    static List<Category> categories(JSONArray a) {
        List<Category> out = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            String n = J.str(o, "name");
            if (!n.isEmpty()) out.add(new Category(Service.TWITCH, n, boxArt(J.str(o, "box_art_url"))));
        }
        return out;
    }

    /** Twitch gives a search's box art 52 dots wide: the same picture at the size a tile shows it. */
    static String boxArt(String url) {
        return size(url.replaceFirst("-\\d+x\\d+\\.(\\w+)$", "-" + ART_W + "x" + ART_H + ".$1"), ART_W, ART_H);
    }

    static final int ART_W = 198, ART_H = 264;

    @Override
    List<Channel> liveInCategory(String category) throws IOException {
        List<Channel> out = inCategory(category, lang());
        tryUsers(out, false);
        return out;
    }

    /** One request (and one for the category's id, the first time): a stream's own entry says all but the picture. */
    @Override
    List<Channel> liveToCount(String category) throws IOException {
        return inCategory(category, "");
    }

    /** {@code lang}: {@link #lang} for the language chosen, "" for any. */
    private List<Channel> inCategory(String category, String lang) throws IOException {
        if (!ready() || category == null || category.trim().isEmpty()) return new ArrayList<>();
        String gid = gameId(category.trim());
        if (gid.isEmpty()) return new ArrayList<>();
        return streams(helix("streams?first=" + PAGE + "&game_id=" + Http.enc(gid) + lang));
    }

    /** A game's id by its name, kept once found: a followed category is listed at every check of who's live, and its id never changes. */
    private final Recent<String> gameIds = new Recent<>(200);

    /** The id of the game (category) of this name, or of the first one found for the words; "" when there's none. */
    private String gameId(String name) throws IOException {
        String key = name.toLowerCase(java.util.Locale.ROOT), kept = gameIds.get(key, 0);
        if (kept != null) return kept;
        JSONArray g = helix("games?name=" + Http.enc(name)).optJSONArray("data");
        String gid = g != null && g.length() > 0 ? J.str(g.optJSONObject(0), "id") : "";
        if (gid.isEmpty()) {
            JSONArray sc = categoriesFound(name, 1);
            if (sc != null && sc.length() > 0) gid = J.str(sc.optJSONObject(0), "id");
        }
        if (!gid.isEmpty()) gameIds.put(key, gid, 0);
        return gid;
    }

    /** Resolve a live phone link in one request. Fetch profile artwork after playback starts. */
    Channel liveByLogin(String login) throws IOException {
        return streamOf("user_login", login);
    }

    /** The channel with the stream it has on now, null when it has none ({@code by}: what {@code who} is). An answer without its list says neither, and throws. */
    private Channel streamOf(String by, String who) throws IOException {
        JSONArray a = helix("streams?" + by + "=" + Http.enc(who)).optJSONArray("data");
        if (a == null) throw new IOException("Twitch didn't say whether that channel is live");
        JSONObject stream = a.optJSONObject(0);
        return stream == null ? null : fromStream(stream);
    }

    /** One small request, as it's asked every minute: names, pictures and followers are left alone. */
    @Override
    boolean stillOn(Channel c) throws IOException {
        return streamOf("user_id", c.id) != null;
    }

    @Override
    Channel playbackChannel(Channel c) throws IOException {
        if (!c.recentTwitchLive()) return channel(c.id);
        Channel fresh = c.copy();
        if (fresh.avatar.isEmpty()) tryUsers(java.util.Collections.singletonList(fresh), false);
        return fresh;
    }

    @Override
    Channel channel(String id) throws IOException {
        Channel c = streamOf("user_id", id);
        boolean live = c != null;
        if (!live) {
            c = new Channel();
            c.service = Service.TWITCH;
            c.id = id;
        }
        List<Channel> one = new ArrayList<>();
        one.add(c);
        if (live) tryUsers(one, false); // it has its name already
        else addUsers(one);
        try {
            c.followers = helix("channels/followers?first=1&broadcaster_id=" + Http.enc(id)).optLong("total");
        } catch (IOException ignored) {
        }
        return c;
    }

    @Override
    List<Video> videos(Channel ch) throws IOException {
        return videos(ch, 50);
    }

    /** The channel's newest past streams, up to {@code most}. */
    private List<Video> videos(Channel ch, int most) throws IOException {
        JSONArray a = helix("videos?type=archive&first=" + most + "&user_id=" + Http.enc(ch.id)).optJSONArray("data");
        List<Video> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) out.add(videoOf(o, ch));
        }
        return out;
    }

    /** One past stream by its number (a twitch.tv/videos/… link); null when Twitch doesn't have it. */
    Video video(String id) throws IOException {
        JSONArray a = helix("videos?id=" + Http.enc(id)).optJSONArray("data");
        JSONObject o = a == null ? null : a.optJSONObject(0);
        if (o == null) return null;
        return videoOf(o, channel(J.str(o, "user_id")));
    }

    /** A past stream's parts muted for copyright: start and length pairs in ms (none: empty). */
    static long[] muted(JSONObject video) {
        JSONArray a = video.optJSONArray("muted_segments");
        int n = a == null ? 0 : a.length();
        long[] out = new long[n * 2];
        int k = 0;
        for (int i = 0; i < n; i++) {
            JSONObject s = a.optJSONObject(i);
            long len = s == null ? 0 : s.optLong("duration");
            if (len <= 0) continue;
            out[k++] = Math.max(0, s.optLong("offset")) * 1000;
            out[k++] = len * 1000;
        }
        return k == out.length ? out : java.util.Arrays.copyOf(out, k);
    }

    /** {@link #muted} for one past stream by its number, asked of Twitch now. */
    long[] muted(String id) throws IOException {
        JSONArray a = helix("videos?id=" + Http.enc(id.replaceFirst("^v", ""))).optJSONArray("data");
        JSONObject o = a == null ? null : a.optJSONObject(0);
        return o == null ? new long[0] : muted(o);
    }

    private Video videoOf(JSONObject o, Channel ch) {
        Video v = new Video();
        v.service = Service.TWITCH;
        v.id = J.str(o, "id");
        v.title = J.str(o, "title");
        v.startedAt = J.utc(J.str(o, "created_at"));
        v.durationMs = J.duration(J.str(o, "duration"));
        v.views = o.optLong("view_count");
        v.muted = muted(o);
        String thumb = J.str(o, "thumbnail_url");
        v.thumb = vodThumb(thumb, v.id, ch);
        v.live = ch.live && !ch.liveVideoId.isEmpty() && ch.liveVideoId.equals(J.str(o, "stream_id"));
        if (v.live) {
            v.durationMs = Math.max(v.durationMs, StreamView.liveEdge(v.startedAt, System.currentTimeMillis(), v.durationMs));
            v.category = ch.liveCategory;
        } else {
            v.category = StreamCategories.of(J.str(o, "stream_id")); // Twitch's list doesn't say: what it was seen live in
        }
        return v.by(ch);
    }

    @Override
    Video liveRecording(Channel c) throws IOException {
        Channel fresh = c.liveVideoId.isEmpty() ? channel(c.id) : c;
        if (!fresh.live) return null;
        for (Video v : videos(fresh)) if (v.live) return v;
        return null;
    }

    @Override
    List<Channel> search(String q) throws IOException {
        JSONArray a = helix("search/channels?first=20&query=" + Http.enc(q)).optJSONArray("data");
        List<Channel> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Channel c = new Channel();
            c.service = Service.TWITCH;
            c.id = J.str(o, "id");
            c.login = J.str(o, "broadcaster_login");
            c.name = J.first(J.str(o, "display_name"), c.login);
            c.avatar = J.str(o, "thumbnail_url");
            c.live = o.optBoolean("is_live");
            c.liveTitle = J.str(o, "title");
            c.liveCategory = J.str(o, "game_name");
            out.add(c);
        }
        return out;
    }

    @Override
    boolean hasSchedules() {
        return true;
    }

    @Override
    Map<String, List<Planned.Stream>> schedules(List<Store.Followed> list) throws IOException {
        return eachSchedule(list, id -> {
            try {
                return planned(helix("schedule?first=" + Planned.MOST + "&broadcaster_id=" + Http.enc(id)));
            } catch (Http.HttpError e) {
                if (e.code == 404) return new ArrayList<>(); // keeps no schedule
                throw e;
            }
        });
    }

    @Override
    boolean tellsLastStream() {
        return true;
    }

    /**
     * Who's live (one request for every 100 channels), then each other channel's newest past stream (one small request
     * each). Twitch keeps past streams for weeks only, and not for every channel: one with none listed can't be told.
     */
    @Override
    Map<String, Long> lastStreamed(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        Map<String, Channel> live = liveAmong(ids);
        long now = System.currentTimeMillis();
        Map<String, Long> out = new HashMap<>();
        List<String> rest = new ArrayList<>();
        for (String id : ids) {
            if (live.containsKey(id)) out.put(id, now);
            else rest.add(id);
        }
        answered.accept(out.size());
        out.putAll(each(rest, id -> {
            Channel c = new Channel();
            c.service = Service.TWITCH;
            c.id = id;
            return lastEnded(videos(c, 1));
        }, answered));
        return out;
    }

    /** The streams on a channel's schedule that aren't called off, nor during its time away. */
    static List<Planned.Stream> planned(JSONObject answer) {
        JSONObject data = answer.optJSONObject("data"), away = data == null ? null : data.optJSONObject("vacation");
        JSONArray a = data == null ? null : data.optJSONArray("segments");
        long from = away == null ? 0 : J.utc(J.str(away, "start_time")), to = away == null ? 0 : J.utc(J.str(away, "end_time"));
        List<Planned.Stream> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s == null || !J.str(s, "canceled_until").isEmpty()) continue;
            long at = J.utc(J.str(s, "start_time"));
            if (at >= from && at < to) continue;
            out.add(new Planned.Stream(at, J.utc(J.str(s, "end_time")), J.str(s, "title"), J.str(s.optJSONObject("category"), "name"), ""));
        }
        return out;
    }

    /** Which of these channels (by id) are live, with their streams: one request for every 100. */
    private Map<String, Channel> liveAmong(List<String> ids) throws IOException {
        Map<String, Channel> live = new HashMap<>();
        for (int i = 0; i < ids.size(); i += 100) {
            StringBuilder q = new StringBuilder("streams?first=100");
            for (String id : ids.subList(i, Math.min(ids.size(), i + 100))) q.append("&user_id=").append(Http.enc(id));
            for (Channel c : streams(helix(q.toString()))) live.put(c.id, c);
        }
        return live;
    }

    @Override
    List<Channel> refresh(List<Store.Followed> list) throws IOException {
        List<Channel> out = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (Store.Followed f : list) ids.add(f.id);
        Map<String, Channel> live = liveAmong(ids);
        for (Store.Followed f : list) {
            Channel c = live.get(f.id);
            if (c == null) {
                c = new Channel();
                c.service = Service.TWITCH;
                c.id = f.id;
                c.name = f.name;
            }
            out.add(c);
        }
        StreamCategories.seen(out); // their recordings say what they were in (videoOf)
        tryUsers(known.fill(out, System.currentTimeMillis()), true); // only the ones not asked about lately
        return out;
    }
}

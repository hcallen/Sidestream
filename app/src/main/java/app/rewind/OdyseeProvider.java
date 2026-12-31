package app.rewind;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Odysee, read from its public APIs: the LBRY claim API for channels and videos, api.odysee.live for who is
 * live, lighthouse for search. Past videos play in the app's own player (Odysee's HLS); live streams play in
 * Odysee's own embedded player.
 * Channel id = the channel's claim id; login = its link name ("@Name:ab"). Video id = "claimName:claimId",
 * and a live channel's liveVideoId is its live claim the same way.
 */
final class OdyseeProvider extends Provider {
    static final String SITE = "https://odysee.com";
    private static final String RPC = "https://api.na-backend.odysee.com/api/v1/proxy";
    private static final String LIVE_ALL = "https://api.odysee.live/livestream/all";
    /** One channel's stream: on now or not, when it last began, and its stream claims (planned ones too). */
    private static final String LIVE_ONE = "https://api.odysee.live/livestream/is_live?channel_claim_id=";
    private static final String SEARCH = "https://lighthouse.odysee.tv/search";
    private static final String COMMENTS = "https://comments.odysee.tv/api/v2";

    /** Who is live (one list for everything), kept briefly so a home refresh makes one request. */
    private final Cached<List<JSONObject>> live = new Cached<>(LIVE_KEPT_MS);
    private static final long LIVE_KEPT_MS = 30_000;

    @Override
    long answerKeptMs() {
        return LIVE_KEPT_MS;
    }

    /** Where Odysee's answers come from: the network, unless a test stands in for it. */
    interface Web {
        JSONObject post(String url, JSONObject body) throws IOException;

        /** A JSONObject or JSONArray. */
        Object get(String url) throws IOException;
    }

    Web web = new Web() {
        @Override
        public JSONObject post(String url, JSONObject body) throws IOException {
            return Http.postJson(url, body);
        }

        @Override
        public Object get(String url) throws IOException {
            return Http.getJson(url);
        }
    };

    @Override
    Service service() {
        return Service.ODYSEE;
    }

    // ---------------- requests ----------------

    private JSONObject rpc(String method, JSONObject params) throws IOException {
        try {
            JSONObject body = new JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params);
            for (int attempt = 0; ; attempt++) {
                JSONObject r = web.post(RPC + "?m=" + method, body);
                JSONObject res = r.optJSONObject("result");
                if (res != null) return res;
                // Odysee's server sometimes answers with an error instead: once more, after a moment.
                if (attempt >= 1) {
                    // Odysee's own reason, for the log; the screen just says it didn't answer.
                    JSONObject err = r.optJSONObject("error");
                    android.util.Log.w("Sidestream", "Odysee " + method + ": " + (err == null ? "no result" : J.str(err, "message")));
                    Crashes.note("Odysee: " + (err == null ? "No result" : "Error") + " · Asked: " + method); // its reason may name a channel or video
                    throw new IOException("Odysee didn't answer");
                }
                try {
                    Thread.sleep(800);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Odysee didn't answer");
                }
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** Claims asked for in one request. */
    private static final int CLAIMS_PAGE = 50;

    /** The claims a search answered with. An answer without its list doesn't say there are none: it throws. */
    private static JSONArray listed(JSONObject answer) throws IOException {
        JSONArray items = answer.optJSONArray("items");
        if (items == null) throw new IOException("Odysee didn't list those channels' claims");
        return items;
    }

    /** Claims by id (streams or channels), keyed by claim id. */
    private Map<String, JSONObject> claims(List<String> ids) throws IOException {
        Map<String, JSONObject> out = new HashMap<>();
        for (int i = 0; i < ids.size(); i += CLAIMS_PAGE) {
            List<String> part = ids.subList(i, Math.min(ids.size(), i + CLAIMS_PAGE));
            try {
                JSONObject p = new JSONObject().put("claim_ids", new JSONArray(part)).put("page_size", part.size())
                        .put("no_totals", true);
                JSONArray items = listed(rpc("claim_search", p));
                for (int k = 0; k < items.length(); k++) {
                    JSONObject c = items.optJSONObject(k);
                    if (c != null) out.put(J.str(c, "claim_id"), c);
                }
            } catch (JSONException e) {
                throw new IOException(e);
            }
        }
        return out;
    }

    /** Every live stream on Odysee right now (api.odysee.live's list). */
    private List<JSONObject> liveList() throws IOException {
        return live.get(this::fetchLive);
    }

    private List<JSONObject> fetchLive() throws IOException {
        JSONArray a = Http.object(web.get(LIVE_ALL)).optJSONArray("data");
        if (a == null) throw new IOException("Odysee didn't answer"); // not "nobody is live"
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            JSONObject act = o == null ? null : o.optJSONObject("ActiveClaim");
            if (o == null || !o.optBoolean("Live") || act == null || act.optBoolean("Protected")) continue;
            out.add(o);
        }
        Collections.sort(out, (x, y) -> Long.compare(y.optLong("ViewerCount"), x.optLong("ViewerCount")));
        return out;
    }

    /** A smaller copy of a picture from Odysee's own picture service. */
    static String pic(String url, int w, int h) {
        if (url == null || url.isEmpty() || !url.startsWith("http")) return "";
        return "https://thumbnails.odycdn.com/optimize/s:" + w + ":" + h + "/quality:85/plain/" + url;
    }

    private static String thumbOf(JSONObject claim) {
        JSONObject v = claim == null ? null : claim.optJSONObject("value");
        JSONObject t = v == null ? null : v.optJSONObject("thumbnail");
        return t == null ? "" : J.str(t, "url");
    }

    private static List<String> tags(JSONObject claim) {
        List<String> out = new ArrayList<>();
        JSONObject v = claim == null ? null : claim.optJSONObject("value");
        JSONArray t = v == null ? null : v.optJSONArray("tags");
        for (int i = 0; t != null && i < t.length(); i++) out.add(t.optString(i, "").trim());
        return out;
    }

    /** Adult, members-only or paid: left out of lists. */
    private static boolean restricted(JSONObject claim) {
        for (String t : tags(claim)) {
            String l = t.toLowerCase(Locale.ROOT);
            if (l.equals("mature") || l.equals("nsfw") || l.startsWith("c:members-only") || l.startsWith("c:rental")
                    || l.startsWith("c:purchase")) return true;
        }
        JSONObject v = claim == null ? null : claim.optJSONObject("value");
        return v != null && v.has("fee");
    }

    /** A tag worth showing as a category: not Odysee's own markers. */
    private static String category(JSONObject claim) {
        for (String t : tags(claim)) {
            String l = t.toLowerCase(Locale.ROOT);
            if (l.isEmpty() || l.startsWith("c:") || l.equals("livestream") || l.equals("live") || l.equals("mature")) continue;
            return Character.toUpperCase(t.charAt(0)) + t.substring(1);
        }
        return "";
    }

    /** "lbry://@Name#ab" → "@Name:ab", the way odysee.com links write it. */
    private static String linkName(String lbry) {
        return lbry.replaceFirst("^lbry://", "").replace('#', ':');
    }

    /** "claimName:claimId" → claimId. */
    static String claimId(String id) {
        int i = id.lastIndexOf(':');
        return i >= 0 ? id.substring(i + 1) : id;
    }

    /** Odysee's own player page for a claim ("claimName:claimId"). */
    static String embedUrl(String id) {
        int i = id.lastIndexOf(':');
        String name = i > 0 ? id.substring(0, i) : "";
        return SITE + "/$/embed/" + Http.enc(name) + "/" + claimId(id) + "?autoplay=true";
    }

    private static Channel channelOf(JSONObject ch) {
        Channel c = new Channel();
        c.service = Service.ODYSEE;
        c.id = J.str(ch, "claim_id");
        c.login = linkName(J.first(J.str(ch, "canonical_url"), J.str(ch, "short_url"), "@" + J.str(ch, "name")));
        JSONObject v = ch.optJSONObject("value");
        String name = J.str(ch, "name").replaceFirst("^@", "");
        c.name = v == null ? name : J.first(J.str(v, "title").trim(), name);
        c.avatar = pic(thumbOf(ch), 150, 150);
        c.bio = v == null ? "" : J.str(v, "description");
        JSONObject meta = ch.optJSONObject("meta");
        c.hasPastStreams = meta == null || meta.optLong("claims_in_channel", 1) > 0;
        return c;
    }

    /** Fills in the live fields from api.odysee.live's entry and the live claim. */
    private static void setLive(Channel c, JSONObject live, JSONObject claim) {
        c.live = true;
        c.viewers = live.optLong("ViewerCount");
        c.liveStartedAt = J.utc(J.str(live, "Start"));
        JSONObject act = live.optJSONObject("ActiveClaim");
        String claimId = act == null ? "" : J.str(act, "ClaimID");
        c.liveVideoId = (claim == null ? "live" : J.str(claim, "name")) + ":" + claimId;
        JSONObject v = claim == null ? null : claim.optJSONObject("value");
        c.liveTitle = v == null ? "" : J.str(v, "title");
        c.liveCategory = category(claim);
        c.liveThumb = pic(J.first(J.str(live, "ThumbnailURL"), thumbOf(claim)), 480, 270);
        JSONArray langs = v == null ? null : v.optJSONArray("languages");
        if (langs != null && langs.length() > 0) c.language = langs.optString(0, "");
        String hls = J.str(live, "VideoURL");
        if (hls.startsWith("https://")) c.playUrl = hls; // played in the app's own player, with Odysee's page as the referrer
    }

    /** Odysee's video servers only answer requests that come from its own pages. */
    static final String REFERER = SITE + "/";

    // ---------------- Provider ----------------

    @Override
    List<Channel> liveNow() throws IOException {
        return liveChannels(null, 40);
    }

    /** How many live streams are looked at, at most, for those with a tag or in the chosen language: only their claims say which are. */
    static final int LOOKED_AT = 150;

    /**
     * Live channels, the most watched first; only those tagged with `tag` when it's given. With a tag or a language
     * chosen, it goes on down the list ({@link #LOOKED_AT} at most) until there are enough.
     */
    private List<Channel> liveChannels(String tag, int max) throws IOException {
        List<JSONObject> live = liveList();
        int most = Math.min(live.size(), tag == null && Provider.language().isEmpty() ? max + 10 : LOOKED_AT);
        List<Channel> out = new ArrayList<>();
        for (int from = 0; from < most && out.size() < max; from += CLAIMS_PAGE)
            addLive(out, live.subList(from, Math.min(most, from + CLAIMS_PAGE)), tag, max);
        return out;
    }

    /** Adds the channels of these live streams that are for everyone, tagged with `tag` (when given) and in the chosen language, until there are `max`. */
    private void addLive(List<Channel> out, List<JSONObject> some, String tag, int max) throws IOException {
        List<String> ids = new ArrayList<>();
        for (JSONObject o : some) ids.add(J.str(o.optJSONObject("ActiveClaim"), "ClaimID"));
        Map<String, JSONObject> byId = claims(ids);
        for (JSONObject o : some) {
            JSONObject claim = byId.get(J.str(o.optJSONObject("ActiveClaim"), "ClaimID"));
            JSONObject ch = claim == null ? null : claim.optJSONObject("signing_channel");
            if (ch == null || restricted(claim) || restricted(ch)) continue;
            if (tag != null) {
                boolean has = false;
                for (String t : tags(claim)) has |= t.equalsIgnoreCase(tag);
                if (!has) continue;
            }
            Channel c = channelOf(ch);
            setLive(c, o, claim);
            if (speaks(c)) out.add(c);
            if (out.size() >= max) break;
        }
    }

    @Override
    List<Channel> liveInCategory(String category) throws IOException {
        if (category == null || category.trim().isEmpty()) return new ArrayList<>();
        return liveChannels(category.trim(), 30);
    }

    @Override
    List<String> topCategories() throws IOException {
        Map<String, Integer> n = new LinkedHashMap<>();
        for (Channel c : liveChannels(null, 60)) {
            if (!c.liveCategory.isEmpty()) n.merge(c.liveCategory, 1, Integer::sum);
        }
        List<String> out = new ArrayList<>(n.keySet());
        Collections.sort(out, (a, b) -> n.get(b) - n.get(a));
        // A tag only one stream uses (often a name) isn't much of a category, when there are enough others.
        List<String> shared = new ArrayList<>();
        for (String t : out) if (n.get(t) >= 2) shared.add(t);
        if (shared.size() >= 4) out = shared;
        return out.subList(0, Math.min(out.size(), 12));
    }

    @Override
    Channel channel(String id) throws IOException {
        if (id.startsWith("@")) return byName(id);
        JSONObject ch = claims(Collections.singletonList(id)).get(id);
        if (ch == null) throw new NotFound("Channel not found on Odysee");
        return withLive(channelOf(ch));
    }

    private static final java.util.regex.Pattern SITE_LINK = java.util.regex.Pattern.compile("(?i)^(https?://)?(www\\.)?odysee\\.com/");

    /** A channel by its name ("@Name" or "@Name:ab"). */
    Channel byName(String name) throws IOException {
        String n = J.linkName(name, SITE_LINK, "/");
        if (!n.startsWith("@")) n = "@" + n;
        try {
            String url = "lbry://" + n.replace(':', '#');
            JSONObject r = rpc("resolve", new JSONObject().put("urls", new JSONArray().put(url)));
            JSONObject ch = r.optJSONObject(url);
            if (ch == null || ch.has("error") || !"channel".equals(J.str(ch, "value_type"))) throw new NotFound("Channel not found on Odysee");
            return withLive(channelOf(ch));
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** The channel with its live status; {@link LiveUnknown} (with the channel) when Odysee's live list doesn't answer. */
    private Channel withLive(Channel c) throws LiveUnknown {
        try {
            markLive(Collections.singletonList(c));
            return c;
        } catch (IOException e) {
            throw new LiveUnknown(c, e);
        }
    }

    /** Sets live status (with title and picture) on channels from Odysee's live list. */
    private void markLive(List<Channel> list) throws IOException {
        Map<String, JSONObject> live = new HashMap<>();
        for (JSONObject o : liveList()) live.put(J.str(o, "ChannelClaimID"), o);
        List<String> ids = new ArrayList<>();
        for (Channel c : list) {
            JSONObject o = live.get(c.id);
            if (o != null) ids.add(J.str(o.optJSONObject("ActiveClaim"), "ClaimID"));
        }
        Map<String, JSONObject> claims = ids.isEmpty() ? new HashMap<>() : claims(ids);
        for (Channel c : list) {
            JSONObject o = live.get(c.id);
            if (o == null) continue;
            setLive(c, o, claims.get(J.str(o.optJSONObject("ActiveClaim"), "ClaimID")));
        }
    }

    @Override
    List<Channel> refresh(List<Store.Followed> list) throws IOException {
        List<String> ids = new ArrayList<>();
        for (Store.Followed f : list) ids.add(f.id);
        Map<String, JSONObject> byId = claims(ids);
        List<Channel> out = new ArrayList<>(), gone = new ArrayList<>();
        for (Store.Followed f : list) {
            JSONObject ch = byId.get(f.id);
            // Odysee answered and left the channel out: it has no such channel (any more), so it's offline.
            if (ch != null) out.add(channelOf(ch));
            else gone.add(gone(f));
        }
        markLive(out);
        out.addAll(gone);
        return out;
    }

    @Override
    boolean hasSchedules() {
        return true;
    }

    /** The question for these channels' claims, up to {@code pageSize} of them an answer. */
    private static JSONObject claimsOf(JSONArray ids, int pageSize) throws JSONException {
        return new JSONObject().put("channel_ids", ids).put("claim_type", new JSONArray().put("stream")).put("page_size", pageSize).put("no_totals", true);
    }

    @Override
    boolean tellsStreamers() {
        return true;
    }

    /** Channels asked about in one request. */
    static final int STREAMED_PAGE = 50;
    /** The tag a planned stream's claim keeps once its recording is uploaded in its place. */
    private static final String WAS_PLANNED = "c:scheduled-livestream";

    /**
     * A stream is a claim without a video (live now, planned, or kept as it was), or one tagged as having been planned:
     * a channel with neither has never streamed. Two requests for every {@link #STREAMED_PAGE} channels; the ones in a
     * request that failed can't be told, and aren't in the answer.
     */
    @Override
    java.util.Set<String> neverStreamed(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        java.util.Set<String> out = new java.util.HashSet<>();
        paged(ids, answered, some -> {
            JSONArray asked = new JSONArray(some);
            java.util.Set<String> streamed = signers(rpc("claim_search", claimsOf(asked, STREAMED_PAGE).put("limit_claims_per_channel", 1).put("has_no_source", true)));
            streamed.addAll(signers(rpc("claim_search", claimsOf(asked, STREAMED_PAGE).put("limit_claims_per_channel", 1).put("any_tags", new JSONArray().put(WAS_PLANNED)))));
            out.addAll(Inactive.without(some, streamed));
        });
        return out;
    }

    /** What is asked about one page of channels. */
    interface Page {
        void ask(List<String> some) throws IOException, JSONException;
    }

    /**
     * Asks about {@code ids} {@link #STREAMED_PAGE} at a time. The channels in a request that failed can't be told:
     * they are left out of the answer and still counted as gone through. Being stopped ends it.
     */
    static void paged(List<String> ids, java.util.function.IntConsumer answered, Page page) throws IOException {
        for (int i = 0; i < ids.size(); i += STREAMED_PAGE) {
            List<String> some = ids.subList(i, Math.min(ids.size(), i + STREAMED_PAGE));
            try {
                page.ask(some);
            } catch (JSONException e) {
                throw new IOException(e);
            } catch (IOException e) { // these can't be told, one that timed out included
                if (Workers.wasCancelled(e)) throw e;
            }
            answered.accept(some.size());
        }
    }

    @Override
    boolean tellsLastVideo() {
        return true;
    }

    /** One request for every {@link #STREAMED_PAGE} channels: each one's newest upload. */
    @Override
    Map<String, Long> lastPosted(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        Map<String, Long> out = new HashMap<>();
        paged(ids, answered, some -> {
            Map<String, Long> newest = newestBySigner(rpc("claim_search", claimsOf(new JSONArray(some), STREAMED_PAGE).put("limit_claims_per_channel", 1)
                    .put("has_source", true).put("order_by", new JSONArray().put("release_time"))));
            for (String id : some) out.put(id, newest.containsKey(id) ? newest.get(id) : 0L); // answered and left out: it has posted nothing
        });
        return out;
    }

    /** For each channel that signed a claim in an answer: when its newest one there was released. One without its list throws. */
    static Map<String, Long> newestBySigner(JSONObject answer) throws IOException {
        JSONArray items = listed(answer);
        Map<String, Long> out = new HashMap<>();
        for (int k = 0; k < items.length(); k++) {
            JSONObject it = items.optJSONObject(k), by = it == null ? null : it.optJSONObject("signing_channel");
            if (by != null) out.merge(J.str(by, "claim_id"), releasedAt(it), Math::max);
        }
        return out;
    }

    /** The channels that signed the claims in an answer. One without its list says nothing, and throws. */
    static java.util.Set<String> signers(JSONObject answer) throws IOException {
        return new java.util.HashSet<>(newestBySigner(answer).keySet());
    }

    @Override
    boolean tellsLastStream() {
        return true;
    }

    /**
     * One small request for each channel: Odysee's live service says when its stream last began. A stream claim's own
     * date doesn't: a channel may stream on the same claim for years.
     */
    @Override
    Map<String, Long> lastStreamed(List<String> ids, java.util.function.IntConsumer answered) throws IOException {
        return each(ids, id -> lastStreamed(web.get(LIVE_ONE + Http.enc(id)), System.currentTimeMillis()), answered);
    }

    /**
     * When a channel last streamed, by the live service's answer: {@code now} while it's live, the time a stream is
     * planned for (now if it's running late), else when its last stream began. 0 when it has never begun one and has
     * no stream claim either; null when it has claims but no stream on record. An answer without the channel throws.
     */
    static Long lastStreamed(Object answer, long now) throws IOException {
        JSONObject d = answer instanceof JSONObject ? ((JSONObject) answer).optJSONObject("data") : null;
        if (d == null) throw new IOException("Odysee didn't say whether that channel streams");
        if (d.optBoolean("Live")) return now;
        List<JSONObject> claims = new ArrayList<>();
        claims.add(d.optJSONObject("ActiveClaim"));
        for (String list : new String[]{"PastClaims", "FutureClaims"}) {
            JSONArray a = d.optJSONArray(list);
            for (int i = 0; a != null && i < a.length(); i++) claims.add(a.optJSONObject(i));
        }
        long planned = 0;
        boolean any = false;
        for (JSONObject c : claims) {
            if (c == null || J.str(c, "ClaimID").isEmpty()) continue;
            any = true;
            long at = J.utc(J.str(c, "ReleaseTime"));
            if (c.optBoolean("Scheduled")) planned = Math.max(planned, Planned.streamsAt(at, now));
        }
        if (planned > 0) return planned;
        long began = J.utc(J.str(d, "Start")); // "0001-01-01T00:00:00Z" when none ever did
        if (began > 0) return began;
        return any ? null : 0L;
    }

    /** Planned streams a request gives, and how many requests for the same channels at most. */
    private static final int SCHEDULE_PAGE = 50, SCHEDULE_PAGES = 4;

    /** A planned stream is a claim without a video yet, dated when it begins. */
    @Override
    Map<String, List<Planned.Stream>> schedules(List<Store.Followed> list) throws IOException {
        long now = System.currentTimeMillis();
        Map<String, List<Planned.Stream>> out = new HashMap<>();
        for (int i = 0; i < list.size(); i += 50) {
            JSONArray ids = new JSONArray();
            for (Store.Followed f : list.subList(i, Math.min(list.size(), i + 50))) {
                ids.put(f.id);
                out.put(f.id, new ArrayList<>());
            }
            try {
                for (int page = 1, got = SCHEDULE_PAGE; got == SCHEDULE_PAGE && page <= SCHEDULE_PAGES; page++) { // one channel may fill a page alone
                    JSONArray items = listed(rpc("claim_search", claimsOf(ids, SCHEDULE_PAGE)
                            .put("has_no_source", true).put("release_time", ">" + (now - Planned.LATE_MS) / 1000).put("order_by", new JSONArray().put("^release_time"))
                            .put("page", page)));
                    got = items.length();
                    for (int k = 0; k < items.length(); k++) {
                        JSONObject it = items.optJSONObject(k), by = it == null ? null : it.optJSONObject("signing_channel");
                        JSONObject v = it == null ? null : it.optJSONObject("value");
                        if (by == null || v == null || restricted(it) || tags(it).contains("c:unlisted")) continue;
                        String id = J.str(by, "claim_id");
                        List<Planned.Stream> planned = out.get(id);
                        if (planned != null) planned.add(new Planned.Stream(J.parseLong(v.opt("release_time")) * 1000, 0, J.str(v, "title"), "", pic(thumbOf(it), 640, 360)));
                    }
                }
            } catch (JSONException e) {
                throw new IOException(e);
            }
        }
        return out;
    }

    @Override
    List<Video> videos(Channel ch) throws IOException {
        List<Video> out = new ArrayList<>();
        try {
            JSONObject p = new JSONObject().put("channel_ids", new JSONArray().put(ch.id))
                    .put("claim_type", new JSONArray().put("stream")).put("stream_types", new JSONArray().put("video"))
                    .put("has_source", true).put("order_by", new JSONArray().put("release_time"))
                    .put("page_size", 40).put("no_totals", true);
            JSONArray items = listed(rpc("claim_search", p));
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null || restricted(it)) continue;
                Video v = video(it, ch);
                if (v != null) out.add(v);
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
        return out;
    }

    /** When a claim was released (else made), in ms since 1970. */
    private static long releasedAt(JSONObject it) {
        JSONObject val = it.optJSONObject("value"), meta = it.optJSONObject("meta");
        long rt = val == null ? 0 : val.optLong("release_time");
        if (rt <= 0) rt = meta == null ? 0 : meta.optLong("creation_timestamp");
        return rt * 1000;
    }

    private static Video video(JSONObject it, Channel ch) {
        JSONObject val = it.optJSONObject("value");
        JSONObject src = val == null ? null : val.optJSONObject("source");
        String sd = src == null ? "" : J.str(src, "sd_hash");
        if (sd.length() < 6) return null;
        Video v = new Video();
        v.service = Service.ODYSEE;
        String claimId = J.str(it, "claim_id");
        v.id = J.str(it, "name") + ":" + claimId;
        v.title = J.str(val, "title");
        v.startedAt = releasedAt(it);
        JSONObject vid = val.optJSONObject("video");
        v.durationMs = vid == null ? 0 : vid.optLong("duration") * 1000;
        v.thumb = pic(thumbOf(it), 480, 270);
        v.category = category(it);
        v.playUrl = "https://player.odycdn.com/v6/streams/" + claimId + "/" + sd.substring(0, 6) + "/master.m3u8";
        JSONObject sc = it.optJSONObject("signing_channel");
        Channel c = sc != null ? channelOf(sc) : ch;
        v.channelId = J.first(c.id, ch.id);
        v.channelLogin = J.first(c.login, ch.login);
        v.channelName = J.first(c.name, ch.name);
        v.avatar = J.first(c.avatar, ch.avatar);
        return v;
    }

    @Override
    List<Channel> search(String q) throws IOException {
        Object o = web.get(SEARCH + "?s=" + Http.enc(q) + "&size=20&claimType=channel&nsfw=false");
        List<String> ids = new ArrayList<>();
        if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) {
                JSONObject x = a.optJSONObject(i);
                if (x != null && !J.str(x, "claimId").isEmpty()) ids.add(J.str(x, "claimId"));
            }
        }
        if (ids.isEmpty()) return new ArrayList<>();
        Map<String, JSONObject> byId = claims(ids);
        List<Channel> out = new ArrayList<>();
        for (String id : ids) {
            JSONObject ch = byId.get(id);
            if (ch != null && !restricted(ch)) out.add(channelOf(ch));
        }
        try {
            markLive(out);
        } catch (IOException ignored) { // no live list: the channels are found all the same
        }
        return out;
    }

    /**
     * What an odysee.com link points at ("@Chan:a/name:b", "name:b" or "@Chan:a"): a video, or else its
     * channel (live or not). Null if Odysee doesn't know it.
     */
    Object open(String path) throws IOException {
        String p = path.replaceFirst("[?#].*$", "").replaceFirst("/$", "");
        try {
            p = java.net.URLDecoder.decode(p, "UTF-8");
        } catch (Exception ignored) {
        }
        String url = "lbry://" + p.replace(':', '#');
        try {
            JSONObject r = rpc("resolve", new JSONObject().put("urls", new JSONArray().put(url)));
            JSONObject claim = r.optJSONObject(url);
            if (claim == null || claim.has("error")) return null;
            if ("channel".equals(J.str(claim, "value_type"))) {
                return found(() -> withLive(channelOf(claim)));
            }
            JSONObject sc = claim.optJSONObject("signing_channel");
            Channel ch = sc != null ? channelOf(sc) : new Channel();
            Video v = video(claim, ch);
            if (v != null) return v;
            if (sc == null) return null;
            return found(() -> withLive(ch)); // a live stream's link: its channel
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    // ---------------- live chat ----------------

    /** The newest comments on a live claim (Odysee's live chat), newest first. */
    static JSONArray chat(String liveVideoId, int count) throws IOException {
        try {
            JSONObject p = new JSONObject().put("claim_id", claimId(liveVideoId)).put("page", 1).put("page_size", count)
                    .put("sort_by", 0);
            JSONObject body = new JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "comment.List").put("params", p);
            return comments(Http.postJson(COMMENTS + "?m=comment.List", body));
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /**
     * The comments in an answer (none yet: empty). One without a result is a failed read, not an empty chat: taken as
     * empty, the next read's old lines and tips would count as said since chat was joined.
     */
    static JSONArray comments(JSONObject answer) throws IOException {
        JSONObject r = answer.optJSONObject("result");
        if (r == null) throw new IOException("Odysee's chat didn't answer");
        JSONArray items = r.optJSONArray("items");
        return items == null ? new JSONArray() : items;
    }
}

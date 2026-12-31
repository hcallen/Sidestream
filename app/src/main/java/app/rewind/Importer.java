package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Imports followed Kick and Rumble (plus YouTube/Twitch) channels pasted or uploaded from a
 * computer or phone browser: supports Kick's saved Following page, Rumble's and YouTube's saved
 * subscriptions pages, channel URLs, or plain lists of usernames.
 */
final class Importer {
    private static final Pattern RUMBLE_HREF = Pattern.compile(
            "href=[\"'](?:https?://(?:www\\.)?rumble\\.com)?/((?:c|user)/[^\"'/?#&\\s]+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern LINK_END = Pattern.compile("</a>", Pattern.CASE_INSENSITIVE);
    private static final Pattern KICK_CHANNELS_ID = Pattern.compile("\\bid=[\"']channels[\"']");
    // Links in a text: each ends at a comma or semicolon too, so a list of them can be written like a list of names.
    static final Pattern RUMBLE_URL = Pattern.compile(
            "(?:https?://)?(?:www\\.)?rumble\\.com/((?:c|user)/[^\"'/?#&,;\\s]+)", Pattern.CASE_INSENSITIVE);
    static final Pattern KICK_URL = Pattern.compile(
            "(?:https?://)?(?:www\\.)?kick\\.com/([\\w-]{2,})(?:[/?#,;\\s\"']|$)", Pattern.CASE_INSENSITIVE);
    static final Pattern YT_URL = Pattern.compile(
            "(?:https?://)?(?:www\\.|m\\.)?youtube\\.com/((?:@|channel/)[^\"'/?#&,;\\s]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern YT_ID = Pattern.compile("UC[\\w-]{22}");
    static final Pattern ODYSEE_URL = Pattern.compile(
            "(?:https?://)?(?:www\\.)?odysee\\.com/(@[^\"'/?#&,;\\s]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern BITCHUTE_URL = Pattern.compile(
            "(?:https?://)?(?:www\\.|old\\.)?bitchute\\.com/channel/([\\w-]{2,})", Pattern.CASE_INSENSITIVE);
    static final Pattern VAUGHN_URL = Pattern.compile(
            "(?:https?://)?(?:www\\.)?(?:vaughn\\.live|vaughnlive\\.tv)/(\\w{2,})(?:[/?#,;\\s\"']|$)", Pattern.CASE_INSENSITIVE);
    static final Pattern TWITCH_URL = Pattern.compile(
            "(?:https?://)?(?:www\\.)?twitch\\.tv/([\\w]{2,})(?:[/?#,;\\s\"']|$)", Pattern.CASE_INSENSITIVE);

    /** Kick's Following page: every followed channel's card carries its name. */
    private static final Pattern KICK_CARD = Pattern.compile("data-testid=[\"']channel-card-([\\w-]+)[\"']");
    /** A whole link tag (its classes may contain ">"), and the channel it goes to. */
    static final Pattern LINK_TAG = Pattern.compile("<a\\b(?:[^<>\"']|\"[^\"]*\"|'[^']*')*+>");
    private static final Pattern KICK_HREF = Pattern.compile("\\shref=[\"'](?:https?://(?:www\\.)?kick\\.com)?/([\\w-]{2,})/?[\"']");

    private static final String[] KICK_IGNORE = {
            "following", "browse", "categories", "category", "api", "stream", "video", "videos",
            "terms", "privacy", "dmca", "about", "help", "support", "settings", "dashboard", "popout", "auth", "login"
    };

    private Importer() {
    }

    /** Parses text/JSON/HTML and follows every valid channel found. Returns a human summary. */
    static Outcome run(String raw, String defaultService) {
        if ("twitch-account".equalsIgnoreCase(defaultService)) return importTwitchAccount();
        if (Categories.sourced(defaultService)) return Categories.add(new Store(Provider.app), Categories.service(defaultService), raw);
        if (raw == null || raw.trim().isEmpty()) return Outcome.failed(I18n.t("Nothing to import — paste links, usernames, JSON, or HTML first."));
        String text = raw.trim();

        // Saved YouTube "All subscriptions" page (youtube.com/feed/channels): first, as its channels' own texts link anywhere
        if (text.contains(YOUTUBE_PAGE)) return youTubeHandles(parseYouTubeSubscriptionsHtml(text));

        Store store = new Store(Provider.app);
        Map<String, Channel> found = new LinkedHashMap<>();

        // 1. Kick followed-page JSON (or any JSON array/object containing Kick channels)
        if ((text.startsWith("{") || text.startsWith("[")) && parseKickJson(text, found)) {
            return saveAll(store, found, false);
        }

        if (text.startsWith("{") && text.contains("Unauthenticated")) {
            return Outcome.failed(I18n.t("Kick only shows that list on its own site. Save your Following page instead. The steps are under Kick."));
        }

        // 1. Saved Kick "Following" page (kick.com/following, Channels)
        List<String> kickFollows = parseKickFollowingHtml(text);
        for (String slug : kickFollows) {
            Channel c = new Channel();
            c.service = Service.KICK;
            c.id = slug;
            c.login = slug;
            c.name = slug;
            found.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
        }
        if (!found.isEmpty()) return saveAll(store, found, found.size() <= 20);
        if (text.contains("<") && text.contains("kick.com") && text.contains("main-container")) {
            return Outcome.failed(I18n.t("No followed channels in that Kick page. Sign in to Kick, open Following ▶ Channels, scroll to the bottom, then save the page again."));
        }

        // 2. YouTube subscriptions: Google Takeout's subscriptions.csv, or a NewPipe / LibreTube /
        //    FreeTube subscriptions export (JSON, or FreeTube's one-object-per-line .db file).
        if (parseTakeoutCsv(text, found) || parseYouTubeJson(text, found)) {
            return saveAll(store, found, false);
        }

        // 2. Saved Twitch "All channels you follow" page (twitch.tv/directory/following/channels)
        List<String> twitchFollows = parseTwitchFollowingHtml(text);
        if (!twitchFollows.isEmpty()) return twitchNames(store, twitchFollows);

        // 2. Saved Rumble subscriptions HTML (or HTML containing rumble.com/c/... links)
        if (text.contains("<") && (text.contains("rumble.com") || text.contains("/c/") || text.contains("/user/"))) {
            parseRumbleHtml(text, found);
        }

        // 3. Service URLs anywhere in the text
        if (found.isEmpty()) {
            parseUrls(text, found);
        }

        // 4. Plain usernames (one per line or comma-separated) when a service was chosen
        if (found.isEmpty()) {
            Service svc = "kick".equalsIgnoreCase(defaultService) ? Service.KICK
                    : "rumble".equalsIgnoreCase(defaultService) ? Service.RUMBLE : null;
            if ("twitch".equalsIgnoreCase(defaultService)) return twitchNames(store, twitchLogins(text));
            if ("youtube".equalsIgnoreCase(defaultService)) {
                // @handles or UC… ids, one per line: resolve id, real name and picture together.
                YouTubeProvider yt = (YouTubeProvider) Provider.of(Service.YOUTUBE);
                for (String token : names(text)) {
                    String h = token.trim();
                    if (h.length() < 2 || h.contains(" ")) continue;
                    try {
                        Channel c = yt.resolveChannel(h);
                        if (c == null || c.id.isEmpty()) continue;
                        if (c.name.isEmpty() || YT_ID.matcher(c.name).matches()) {
                            try {
                                Channel full = yt.channel(c.id);
                                if (full != null && !full.name.isEmpty()) c = youtube(c.id, full.name, J.first(full.avatar, c.avatar));
                            } catch (Exception ignored) {
                            }
                        }
                        if (c.name.isEmpty()) c.name = c.id;
                        found.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
                    } catch (Exception ignored) {
                    }
                }
                if (found.isEmpty()) return Outcome.failed(I18n.t("Couldn't find those YouTube channels."));
                return saveAll(store, found, false).noting(tooMany(text));
            }
            if ("odysee".equalsIgnoreCase(defaultService) || "vaughn".equalsIgnoreCase(defaultService) || "bitchute".equalsIgnoreCase(defaultService)) {
                // Looked up one by one: Odysee by @name, Vaughn by its exact channel name, BitChute by its short name.
                Service s = "odysee".equalsIgnoreCase(defaultService) ? Service.ODYSEE : "bitchute".equalsIgnoreCase(defaultService) ? Service.BITCHUTE : Service.VAUGHN;
                List<String> missing = new ArrayList<>();
                for (String token : names(text)) {
                    String n = token.trim();
                    if (n.length() < 2 || n.contains(" ")) continue;
                    try {
                        Channel c = Provider.found(() -> s == Service.ODYSEE ? ((OdyseeProvider) Provider.of(s)).byName(n) : Provider.of(s).channel(n));
                        found.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
                    } catch (Exception e) {
                        missing.add(n);
                    }
                }
                if (found.isEmpty()) return Outcome.failed(notFound(s, missing, true));
                return saveAll(store, found, false).noting(tooMany(text)).plus(notFound(s, missing, false));
            }
            if (svc == null) {
                if (TWITCH_URL.matcher(text).find() && twitchSetupNeeded() != null) return Outcome.failed(twitchSetupNeeded());
                return Outcome.failed(I18n.t("Couldn't tell which service those names are from. Pick BitChute, Kick, Odysee, Rumble, Twitch, Vaughn, or YouTube in the list, or paste full links or an export file."));
            }
            for (String token : names(text)) {
                String name = token.trim().replaceFirst("^@", "");
                if (name.length() < 2 || name.contains(" ")) continue;
                Channel c = new Channel();
                c.service = svc;
                if (svc == Service.KICK) {
                    c.id = name;
                    c.login = name;
                    c.name = name;
                } else {
                    String path = (name.startsWith("c/") || name.startsWith("user/")) ? name : "c/" + name;
                    c.id = path;
                    c.login = path;
                    c.name = path.substring(path.indexOf('/') + 1);
                }
                found.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
            }
            if (!found.isEmpty()) return saveAll(store, found, found.size() <= 20).noting(tooMany(text));
        }

        if (found.isEmpty()) return Outcome.failed(I18n.t("No channels found in what you pasted."));
        return saveAll(store, found, found.size() <= 20);
    }

    /** The most names looked up from one pasted list: each costs a request to its service. */
    static final int MAX_NAMES = 500;

    /** A pasted list split at line ends, commas and semicolons (a Chinese or Japanese keyboard's too), no longer than {@link #MAX_NAMES}. */
    static String[] names(String text) {
        String[] all = split(text);
        return all.length > MAX_NAMES ? java.util.Arrays.copyOf(all, MAX_NAMES) : all;
    }

    /** One more than {@link #MAX_NAMES} at most: whether there are more is all that matters then. */
    private static String[] split(String text) {
        return text.trim().split("[\\r\\n,;，、；]+", MAX_NAMES + 1);
    }

    /** Said after an import of pasted names when there were more than are looked up; "" when all were. */
    static String tooMany(String text) {
        String[] all = split(text);
        return all.length > MAX_NAMES && !all[MAX_NAMES].trim().isEmpty() ? I18n.f("Only the first %d names were read.", MAX_NAMES) : "";
    }

    private static boolean parseKickJson(String text, Map<String, Channel> out) {
        try {
            if (PhoneGuard.tooDeep(text)) return false;
            Object r = new JSONTokener(text).nextValue();
            JSONArray items = null;
            if (r instanceof JSONArray) items = (JSONArray) r;
            else if (r instanceof JSONObject) {
                JSONObject o = (JSONObject) r;
                items = o.optJSONArray("channels");
                if (items == null) items = o.optJSONArray("data");
            }
            if (items == null || items.length() == 0) return false;
            int added = 0;
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                JSONObject ch = it.optJSONObject("channel");
                JSONObject user = it.optJSONObject("user");
                if (user == null && ch != null) user = ch.optJSONObject("user");
                String slug = J.first(J.str(it, "channel_slug"), J.str(it, "slug"), ch == null ? "" : J.str(ch, "slug"));
                if (slug.isEmpty()) continue;
                Channel c = new Channel();
                c.service = Service.KICK;
                c.id = slug;
                c.login = slug;
                c.name = J.first(J.str(it, "user_username"), J.str(it, "username"),
                        user == null ? "" : J.str(user, "username"), slug);
                c.avatar = J.first(J.str(it, "profile_picture"), J.str(it, "profile_pic"), J.str(it, "profilePic"),
                        user == null ? "" : J.first(J.str(user, "profile_pic"), J.str(user, "profilePic")));
                out.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
                added++;
            }
            return added > 0;
        } catch (Exception e) {
            return false;
        }
    }

    static void parseRumbleHtml(String html, Map<String, Channel> out) {
        Matcher m = RUMBLE_HREF.matcher(html), end = LINK_END.matcher(html);
        int at = 0;
        while (m.find(at)) {
            int gt = html.indexOf('>', m.end());
            if (gt < 0 || !end.find(gt + 1)) break;
            at = end.end();
            String path = m.group(1);
            if (path.endsWith("/live") || path.endsWith("/videos") || path.endsWith("/livestreams")) {
                path = path.substring(0, path.lastIndexOf('/'));
            }
            if (path.indexOf('/') < 0 || path.length() < 4) continue;
            String label = J.html(J.stripTags(html.substring(gt + 1, end.start())).replaceAll("\\s+", " ").trim());
            String key = ("RUMBLE:" + path).toLowerCase(Locale.ROOT);
            Channel c = out.get(key);
            if (c == null) {
                c = new Channel();
                c.service = Service.RUMBLE;
                c.id = path;
                c.login = path;
                c.name = path.substring(path.indexOf('/') + 1);
                out.put(key, c);
            }
            if (!label.isEmpty() && label.length() < 60 && !label.equalsIgnoreCase("Subscribe") && !label.equalsIgnoreCase("Subscribed")) {
                c.name = label;
            }
        }
    }

    static void parseUrls(String text, Map<String, Channel> out) {
        Matcher rm = RUMBLE_URL.matcher(text);
        while (rm.find()) {
            String path = rm.group(1);
            Channel c = new Channel();
            c.service = Service.RUMBLE;
            c.id = path;
            c.login = path;
            c.name = path.substring(path.indexOf('/') + 1);
            out.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
        }
        Matcher km = KICK_URL.matcher(text);
        while (km.find()) {
            String slug = km.group(1);
            if (isKickNav(slug)) continue;
            Channel c = new Channel();
            c.service = Service.KICK;
            c.id = slug;
            c.login = slug;
            c.name = slug;
            out.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
        }
        Matcher ym = YT_URL.matcher(text);
        YouTubeProvider yt = (YouTubeProvider) Provider.of(Service.YOUTUBE);
        while (ym.find()) {
            Matcher uc = YT_ID.matcher(ym.group(1));
            if (ym.group(1).startsWith("channel/") && uc.find()) {
                String id = uc.group();
                Channel c = youtube(id, "", "");
                try {
                    Channel full = yt.channel(id);
                    if (full != null && !full.name.isEmpty()) c = youtube(id, full.name, full.avatar);
                } catch (Exception ignored) {
                }
                out.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
                continue;
            }
            try {
                Channel c = yt.resolveChannel(ym.group(1));
                if (c != null && !c.id.isEmpty()) out.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
            } catch (Exception ignored) {
            }
        }
        Matcher om = ODYSEE_URL.matcher(text);
        while (om.find()) {
            try {
                Channel c = Provider.found(() -> ((OdyseeProvider) Provider.of(Service.ODYSEE)).byName(om.group(1)));
                out.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
            } catch (Exception ignored) {
            }
        }
        Matcher bm = BITCHUTE_URL.matcher(text);
        while (bm.find()) {
            try {
                Channel c = Provider.found(() -> Provider.of(Service.BITCHUTE).channel(bm.group(1)));
                out.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
            } catch (Exception ignored) {
            }
        }
        Matcher vm = VAUGHN_URL.matcher(text);
        while (vm.find()) {
            try {
                Channel c = Provider.of(Service.VAUGHN).channel(vm.group(1));
                out.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
            } catch (Exception ignored) {
            }
        }
        List<String> twitch = new ArrayList<>();
        Matcher tm = TWITCH_URL.matcher(text);
        while (tm.find()) {
            String login = tm.group(1).toLowerCase(Locale.ROOT);
            if (!twitch.contains(login) && !login.equals("videos") && !login.equals("directory")) twitch.add(login);
        }
        if (!twitch.isEmpty() && Provider.of(Service.TWITCH).ready()) {
            try {
                for (Channel c : ((TwitchProvider) Provider.of(Service.TWITCH)).byLogins(twitch)) out.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
            } catch (Exception ignored) {
            }
        }
    }

    private static Channel youtube(String id, String name, String avatar) {
        Channel c = new Channel();
        c.service = Service.YOUTUBE;
        c.id = id;
        c.login = id;
        c.name = name.isEmpty() ? id : name;
        c.avatar = avatar;
        return c;
    }

    /** Takeout: "Channel Id,Channel Url,Channel Title" (the title may be quoted and hold commas). */
    private static boolean parseTakeoutCsv(String text, Map<String, Channel> out) {
        int before = out.size();
        for (String line : text.split("\\r?\\n")) {
            String[] f = line.split(",", 3);
            if (f.length < 3 || !YT_ID.matcher(f[0].trim()).matches()) continue;
            String title = f[2].trim();
            if (title.length() >= 2 && title.startsWith("\"") && title.endsWith("\"")) title = title.substring(1, title.length() - 1).replace("\"\"", "\"");
            Channel c = youtube(f[0].trim(), title, "");
            out.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
        }
        return out.size() > before;
    }

    static boolean parseYouTubeJson(String text, Map<String, Channel> out) {
        int before = out.size();
        String t = text.trim();
        if (!t.startsWith("{") && !t.startsWith("[")) return false;
        List<Object> lines = new ArrayList<>();
        try {
            // To the end of the text: FreeTube's .db has one JSON object per line.
            for (JSONTokener all = new JSONTokener(t); all.more(); ) lines.add(all.nextValue());
        } catch (Exception e) {
            lines.clear();
            for (String line : t.split("\\r?\\n")) { // a line that isn't JSON: the others still count
                try {
                    lines.add(new JSONTokener(line.trim()).nextValue());
                } catch (Exception ignored) {
                }
            }
        }
        for (Object o : latest(lines)) walk(o, out);
        return out.size() > before;
    }

    /**
     * FreeTube saves a changed profile as a new line under the same "_id", and a deleted one as a line with nothing but
     * its mark: only the last line of each counts, or channels unsubscribed since would come back.
     */
    static List<Object> latest(List<Object> lines) {
        Map<String, Object> last = new LinkedHashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            Object o = lines.get(i);
            JSONObject j = o instanceof JSONObject ? (JSONObject) o : null;
            String id = j == null ? "" : j.optString("_id");
            if (id.isEmpty()) last.put("\n" + i, o); // not a FreeTube line: kept as it is
            else last.put(id, o);
        }
        return new ArrayList<>(last.values());
    }

    /** Any object naming a YouTube channel ID (in url / channelId / id / channel_id) is one subscription. */
    private static void walk(Object o, Map<String, Channel> out) {
        if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) walk(a.opt(i), out);
        } else if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            // NewPipe marks YouTube as service 0; skip its other services.
            boolean otherService = j.has("service_id") && j.optInt("service_id", 0) != 0;
            String ref = J.first(J.str(j, "url"), J.str(j, "channelId"), J.str(j, "channel_id"), J.str(j, "id"));
            Matcher m = YT_ID.matcher(ref);
            if (!otherService && m.find() && (ref.length() == 24 || ref.contains("youtube.com/channel/"))) {
                Channel c = youtube(m.group(), J.first(J.str(j, "name"), J.str(j, "title"), J.str(j, "channelName"), J.str(j, "author")),
                        J.first(J.str(j, "thumbnail"), J.str(j, "avatar"), J.str(j, "avatarUrl")));
                if (!c.avatar.startsWith("http")) c.avatar = "";
                out.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
                return;
            }
            for (java.util.Iterator<String> it = j.keys(); it.hasNext(); ) walk(j.opt(it.next()), out);
        }
    }

    private static boolean filledThisRun;

    /** Once per app start: looks up the picture of any followed channel that has none. */
    static void fillMissingPictures(Store store) {
        if (filledThisRun) return;
        filledThisRun = true;
        List<Channel> list = new ArrayList<>();
        for (Store.Followed f : store.allFollowed()) {
            if (!f.avatar.isEmpty() || !Provider.of(f.service).ready()) continue;
            list.add(f.channel());
        }
        enrichLater(store, list);
    }

    /** When channels named by their ID are asked about: every minute at the soonest, and ever less often while the answers name none of them. */
    static final class Repairs {
        private static final long SOONEST_MS = 60_000, NAMELESS_MS = 600_000;
        private long at, wait = SOONEST_MS;
        /** The channels the last answers left without a name (one YouTube no longer knows never gets one). */
        private java.util.Set<String> nameless = Collections.emptySet();

        /** The soonest it runs again: no use looking for who needs a name before that. */
        synchronized boolean soon(long now) {
            return now >= at && now - at < SOONEST_MS; // (at is later when the clock was ahead)
        }

        /** Whether to ask about {@code ids} now; if so, it counts as asked (as when nobody needs a name). */
        synchronized boolean due(java.util.Set<String> ids, long now) {
            if (soon(now) || (!ids.isEmpty() && now >= at && now - at < wait && nameless.containsAll(ids))) return false;
            at = now;
            return !ids.isEmpty();
        }

        /** What came of it: the ones there was an answer for (no network, no answer: asked again soon), and {@code named}, at least one got its name or picture. */
        synchronized void answered(java.util.Set<String> ids, boolean named) {
            if (ids.isEmpty()) return;
            wait = named ? SOONEST_MS : Math.max(NAMELESS_MS, nameless.containsAll(ids) ? wait * 2 : 0);
            nameless = named ? Collections.emptySet() : ids;
        }
    }

    private static final Repairs repairs = new Repairs();

    /** Followed or recent YouTube channels still named by their ID: fills in real names, retrying sooner if any remain. */
    static synchronized void repairNames() {
        if (repairs.soon(System.currentTimeMillis())) return;
        Store store = new Store(Provider.app);
        Map<String, Channel> need = new LinkedHashMap<>();
        for (Store.Followed f : store.followed()) {
            if (f.service == Service.YOUTUBE && (f.name.isEmpty() || f.name.equals(f.id) || YT_ID.matcher(f.name).matches())) {
                need.put(f.id, youtube(f.id, "", f.avatar));
            }
        }
        for (Channel rc : store.recentChannels()) {
            if (rc.service == Service.YOUTUBE && (rc.name.isEmpty() || rc.name.equals(rc.id) || YT_ID.matcher(rc.name).matches())) {
                need.putIfAbsent(rc.id, youtube(rc.id, "", rc.avatar));
            }
        }
        if (repairs.due(need.keySet(), System.currentTimeMillis())) enrichLater(store, new ArrayList<>(need.values()), repairs::answered);
    }

    static final class FollowBatch {
        private final Map<String, Channel> pending = new LinkedHashMap<>();

        synchronized boolean add(Channel c) {
            boolean schedule = pending.isEmpty();
            pending.put(c.key().toLowerCase(Locale.ROOT), c);
            return schedule;
        }

        synchronized Map<String, Channel> drain() {
            Map<String, Channel> result = new LinkedHashMap<>(pending);
            pending.clear();
            return result;
        }
    }

    private static void enrichLater(Store store, List<Channel> list) {
        enrichLater(store, list, (answered, changed) -> { });
    }

    /**
     * Fills in pictures (and names) of followed channels in the background; there may be hundreds. {@code done} hears,
     * on the main thread, whose service answered and whether anything saved changed: only then are the channel cards drawn again.
     */
    private static void enrichLater(Store store, List<Channel> list, java.util.function.BiConsumer<java.util.Set<String>, Boolean> done) {
        if (list.isEmpty()) return;
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
            FollowBatch batch = new FollowBatch();
            boolean[] changed = {false}; // main thread
            java.util.Set<String> answered = java.util.concurrent.ConcurrentHashMap.newKeySet();
            Runnable flush = () -> {
                Map<String, Channel> updates = batch.drain();
                if (!updates.isEmpty() && store.refreshFollowedBatch(updates)) changed[0] = true;
            };
            for (Channel c : list) pool.execute(() -> {
                try {
                    Channel full = Provider.found(() -> Provider.of(c.service).channel(c.id));
                    answered.add(c.id);
                    // Saved on the main thread, like every other change to follows, so none is lost.
                    if (full != null && !full.name.isEmpty() && batch.add(full)) main.postDelayed(flush, 500);
                } catch (java.io.IOException e) {
                    if (Provider.missing(e)) answered.add(c.id); // it is gone: an answer too
                } catch (Exception ignored) {
                }
            });
            pool.shutdown();
            try {
                pool.awaitTermination(30, java.util.concurrent.TimeUnit.MINUTES);
            } catch (InterruptedException ignored) {
            }
            main.post(() -> {
                main.removeCallbacks(flush);
                flush.run();
                done.accept(answered, changed[0]);
                if (!changed[0]) return;
                android.app.Activity a = App.current();
                if (a instanceof MainActivity) ((MainActivity) a).picturesUpdated();
            });
        }, "import-pictures").start();
    }

    private static boolean isKickNav(String slug) {
        String s = slug.toLowerCase(Locale.ROOT);
        for (String ig : KICK_IGNORE) if (ig.equals(s)) return true;
        return false;
    }

    // ---------------- Twitch names ----------------

    /**
     * Logins from a saved twitch.tv/directory/following/channels page: only the followed-channel
     * cards, not the recommended channels elsewhere on the page.
     */
    private static final Pattern TWITCH_CARD = Pattern.compile(
            "data-a-target=\"user-card-modal\".{0,600}?href=\"https://www\\.twitch\\.tv/([A-Za-z0-9_]{2,25})\"", Pattern.DOTALL);

    /**
     * Channel names from a saved kick.com/following page: the cards, the live channels above them (in Kick's newer
     * design those have no card) and the "Following" list in the sidebar. Never the channels Kick recommends.
     */
    static List<String> parseKickFollowingHtml(String text) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        if (!text.contains("<") || !text.contains("kick.com")) return new ArrayList<>();
        Matcher m = KICK_CARD.matcher(text);
        while (m.find()) out.add(m.group(1).toLowerCase(Locale.ROOT));
        int[] sec = J.section(text, KICK_CHANNELS_ID);
        int from = sec == null ? -1 : sec[0], to = sec == null ? -1 : sec[1];
        Matcher a = LINK_TAG.matcher(text);
        while (a.find()) {
            String tag = a.group();
            if (!(a.start() > from && a.start() < to) && !tag.contains("sidebar-following-channel-")) continue;
            Matcher h = KICK_HREF.matcher(tag);
            if (!h.find()) continue;
            String slug = h.group(1).toLowerCase(Locale.ROOT);
            if (!isKickNav(slug)) out.add(slug);
        }
        return new ArrayList<>(out);
    }

    /** In every page saved from youtube.com in a browser. */
    private static final String YOUTUBE_PAGE = "<ytd-app";
    private static final Pattern YOUTUBE_HREF = Pattern.compile("\\shref=\"(?:https?://(?:www\\.)?youtube\\.com)?/(@[^\"/?#\\s]+|channel/UC[\\w-]{22})[\"/?#]");
    private static final Pattern TITLE = Pattern.compile("\\stitle=\"([^\"]*)\"");

    /**
     * The channels on a saved youtube.com/feed/channels page, "@handle" (or "channel/UC…") to name ("" when the page
     * doesn't say it in the link): those in the sidebar's Subscriptions, and the page's own list as far as it was
     * scrolled. Never the sidebar's other links: your own channel, and YouTube's Music, Live…
     */
    static Map<String, String> parseYouTubeSubscriptionsHtml(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String part : J.between(text, "<ytd-guide-section-renderer", "</ytd-guide-section-renderer>"))
            if (part.contains("/feed/subscriptions\"")) youTubeLinks(part, out);
        for (String list : J.between(text, "<ytd-expanded-shelf-contents-renderer", "</ytd-expanded-shelf-contents-renderer>"))
            for (String card : J.between(list, "<ytd-channel-renderer", "</ytd-channel-renderer>")) youTubeLinks(card, out);
        return out;
    }

    private static void youTubeLinks(String html, Map<String, String> out) {
        Matcher a = LINK_TAG.matcher(html);
        while (a.find()) {
            Matcher h = YOUTUBE_HREF.matcher(a.group()), title = TITLE.matcher(a.group());
            if (h.find()) out.merge(h.group(1), title.find() ? J.html(title.group(1)) : "", J::first);
        }
    }

    /** Follows YouTube channels by their handles: each one's ID is looked up, pictures come afterwards. */
    private static Outcome youTubeHandles(Map<String, String> names) {
        if (names.isEmpty()) return Outcome.failed(I18n.t("No subscriptions in that YouTube page. Sign in to YouTube, open youtube.com/feed/channels, scroll to the bottom, then save the page again."));
        List<java.util.concurrent.Callable<String>> looks = new ArrayList<>();
        for (String h : names.keySet()) looks.add(() -> idOrNone(h, YouTubeWeb::channelId));
        List<String> ids;
        try {
            ids = Workers.atOnce(YouTubeWeb.LOOKS_AT_ONCE, looks);
        } catch (IOException e) {
            return Outcome.failed(e.getMessage());
        }
        Map<String, Channel> found = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        int silent = sortLooks(names, ids, found, missing);
        String again = silent == 0 ? "" : I18n.f("YouTube didn't answer for some channels (%d). Import the page again to add them.", silent);
        if (found.isEmpty()) return Outcome.failed(J.first(again, I18n.t("Couldn't find those YouTube channels.")));
        return saveAll(new Store(Provider.app), found, false).plus(notFound(Service.YOUTUBE, missing, false)).plus(again);
    }

    interface IdOf {
        String of(String handle) throws IOException;
    }

    /** The channel's ID, or "" when its service says there's no such channel. A look that failed still throws. */
    static String idOrNone(String handle, IdOf look) throws IOException {
        try {
            return look.of(handle);
        } catch (IOException e) {
            if (Provider.missing(e)) return "";
            throw e;
        }
    }

    /** Sorts what was looked up, in the names' order: an ID was found, "" is no channel, null wasn't answered. Returns how many weren't. */
    static int sortLooks(Map<String, String> names, List<String> ids, Map<String, Channel> found, List<String> missing) {
        int i = 0, silent = 0;
        for (Map.Entry<String, String> e : names.entrySet()) {
            String id = ids.get(i++);
            if (id == null) silent++;
            else if (id.isEmpty()) missing.add(J.first(e.getValue(), e.getKey()));
            else {
                Channel c = youtube(id, e.getValue(), "");
                found.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
            }
        }
        return silent;
    }

    private static List<String> parseTwitchFollowingHtml(String text) {
        List<String> out = new ArrayList<>();
        if (!text.contains("<") || !text.contains("twitch.tv") || !text.contains("user-card-modal")) return out;
        Matcher m = TWITCH_CARD.matcher(text);
        while (m.find()) {
            String login = m.group(1).toLowerCase(Locale.ROOT);
            if (!out.contains(login)) out.add(login);
        }
        return out;
    }

    /** Login names from "name1, @name2, twitch.tv/name3" (lower case, no repeats). */
    static List<String> twitchLogins(String text) {
        List<String> out = new ArrayList<>();
        for (String token : text.split("[\\r\\n,;\\s]+")) {
            String login = J.before(token.trim().replaceFirst("^@", "").replaceFirst("(?i)^(https?://)?(www\\.|m\\.)?twitch\\.tv/", ""), "/?#")
                    .toLowerCase(Locale.ROOT);
            if (login.matches("\\w{2,25}") && !out.contains(login)) out.add(login);
        }
        return out;
    }

    /** Follows every channel the signed-in Twitch account follows. */
    static Outcome importTwitchAccount() {
        TwitchProvider t = (TwitchProvider) Provider.of(Service.TWITCH);
        if (Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty()) return Outcome.failed(I18n.t("Add your Twitch client ID first (Settings ▶ Twitch), then sign in."));
        if (!t.signedIn()) return Outcome.failed(I18n.t("Sign in to Twitch first (Settings ▶ Twitch), then import the channels you follow."));
        List<Channel> got;
        try {
            got = t.myFollows();
        } catch (Exception e) {
            return Outcome.failed(I18n.f("Couldn't get your Twitch follows: %s", e.getMessage()));
        }
        if (got.isEmpty()) return Outcome.failed(I18n.t("Your Twitch account doesn't follow any channels yet."));
        Map<String, Channel> found = new LinkedHashMap<>();
        for (Channel c : got) found.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
        return saveAll(new Store(Provider.app), found, false);
    }

    /** Why Twitch names can't be added yet, or null when Twitch is set up. */
    static String twitchSetupNeeded() {
        if (Provider.of(Service.TWITCH).ready()) return null;
        return Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty()
                ? I18n.t("Add your Twitch client ID first (Settings ▶ Twitch), then sign in. After that you can add Twitch channels.")
                : I18n.t("Sign in to Twitch first (Settings ▶ Twitch). After that you can add Twitch channels.");
    }

    /** Follows Twitch channels by their exact login names. Twitch needs to be set up first. */
    private static Outcome twitchNames(Store store, List<String> logins) {
        String setup = twitchSetupNeeded();
        if (setup != null) return Outcome.failed(setup);
        if (logins.isEmpty()) return Outcome.failed(I18n.t("Type some Twitch usernames first."));
        List<Channel> got;
        try {
            got = ((TwitchProvider) Provider.of(Service.TWITCH)).byLogins(logins);
        } catch (Exception e) {
            return Outcome.failed(I18n.f("Couldn't reach Twitch: %s", e.getMessage()));
        }
        Map<String, Channel> found = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>(logins);
        for (Channel c : got) {
            found.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c);
            missing.remove(c.login.toLowerCase(Locale.ROOT));
        }
        if (found.isEmpty()) return Outcome.failed(notFound(Service.TWITCH, missing, true));
        return saveAll(store, found, false).plus(notFound(Service.TWITCH, missing, false));
    }

    /** "Couldn't find that Rumble channel." when nothing was found; else "Not found on Rumble: a, b." after what was added. */
    static String notFound(Service s, List<String> missing, boolean nothingFound) {
        String names = String.join(", ", missing);
        if (nothingFound) {
            String none = I18n.f(missing.size() == 1 ? "Couldn't find that %s channel." : "Couldn't find those %s channels.", s.label);
            return missing.isEmpty() ? none : none + " " + I18n.f("Not found on %s: %s.", s.label, names);
        }
        return missing.isEmpty() ? "" : I18n.f("Not found on %s: %s.", s.label, names);
    }

    /** Follows what was found: the follow list is read once and saved once, however many channels there are. */
    private static Outcome saveAll(Store store, Map<String, Channel> found, boolean enrich) {
        int existing = 0;
        java.util.Set<String> followed = store.followedKeys();
        Map<String, Channel> adding = new LinkedHashMap<>(), known = new LinkedHashMap<>();
        List<Channel> pictures = new ArrayList<>();
        Map<Service, List<String>> missing = new java.util.EnumMap<>(Service.class);
        for (Channel c : found.values()) {
            if (followed.contains(c.key().toLowerCase(Locale.ROOT))) {
                if (!c.name.isEmpty() && !c.name.equals(c.id)) known.put(c.key().toLowerCase(Locale.ROOT), c);
                existing++;
                continue;
            }
            if (enrich && (c.service == Service.KICK || c.service == Service.RUMBLE)) {
                Channel full = lookUp(Provider.of(c.service), c);
                if (full == null) {
                    missing.computeIfAbsent(c.service, k -> new ArrayList<>()).add(c.name);
                    continue;
                }
                c = full;
            }
            adding.putIfAbsent(c.key().toLowerCase(Locale.ROOT), c); // two names for one channel: once
        }
        List<String> skipped = new ArrayList<>();
        // "Last streamed within" covers never having streamed too; without it the switch asks only about never.
        int days = SettingGates.offered("importDays") ? store.importDays() : Inactive.NEVER;
        if (days != Inactive.NEVER || store.streamersOnly() && SettingGates.offered("streamersOnly")) {
            try {
                for (Channel c : Inactive.among(new ArrayList<>(adding.values()), days).quiet) if (adding.remove(c.key().toLowerCase(Locale.ROOT)) != null) skipped.add(J.first(c.name, c.id));
            } catch (java.io.InterruptedIOException e) { // the question was given up on: they're added like any that couldn't be asked about
                Thread.currentThread().interrupt();
            }
        }
        for (Channel c : adding.values()) {
            if (c.service == Service.YOUTUBE && (c.avatar.isEmpty() || c.name.isEmpty() || c.name.equals(c.id) || YT_ID.matcher(c.name).matches())) pictures.add(c);
            if (c.service == Service.KICK && c.avatar.isEmpty()) pictures.add(c);
        }
        store.refreshFollowedBatch(known);
        store.followAll(adding.values());
        enrichLater(store, pictures);
        return result(adding.size(), existing, skipped, days, missing);
    }

    /**
     * What an import says at its end: how many were added, how many were already there, how many were skipped for
     * never having streamed live ({@link Inactive}; {@code days}: how long without a stream they were skipped for,
     * {@link Inactive#NEVER}: only for never having streamed), and the names their service doesn't have. Who was
     * skipped is in {@link Outcome#parts} (the page lists them, so one that was wanted can be added by name with the
     * switch off), not in the words the TV's toast shows.
     */
    /** A summary's row for the ones that were followed before (channels, categories): counted, not named. */
    static Outcome.Part alreadyFollowed(int n) {
        return new Outcome.Part(I18n.t("Already followed"), null, n, Collections.emptyList());
    }

    static Outcome result(int added, int existing, List<String> skipped, int days, Map<Service, List<String>> missing) {
        StringBuilder notFound = new StringBuilder();
        boolean nothing = added == 0 && existing == 0 && skipped.isEmpty();
        for (Map.Entry<Service, List<String>> e : missing.entrySet()) {
            String said = notFound(e.getKey(), e.getValue(), nothing);
            if (!said.isEmpty()) notFound.append(notFound.length() == 0 ? "" : " ").append(said); // a service with nothing missing adds no gap
        }
        if (nothing && notFound.length() > 0) return Outcome.failed(notFound.toString());
        String who = I18n.channels(skipped.size());
        // How many and why, without their names (owner, 2026-12-22): the page lists those under its button.
        String left = skipped.isEmpty() ? "" : days == Inactive.NEVER ? I18n.f("Skipped %s that never streamed live.", who)
                : I18n.f("Skipped %s that haven't streamed live in %s.", who, Inactive.label(days));
        Outcome done = added > 0 ? Outcome.done(existing > 0 ? I18n.f("Imported %s (%d already followed).", I18n.channels(added), existing) : I18n.f("Imported %s.", I18n.channels(added)))
                : existing == 0 ? Outcome.done(I18n.t("No channels imported."))
                : Outcome.done(existing == 1 ? I18n.t("That channel was already followed.") : I18n.f("All %d channels were already followed.", existing));
        // For the phone & computer page: the counts as rows with the names they stand for, and a short pop-up beside them.
        List<Outcome.Part> parts = new ArrayList<>();
        parts.add(new Outcome.Part(I18n.t("Imported"), null, added, Collections.emptyList()));
        if (existing > 0) parts.add(alreadyFollowed(existing));
        if (!skipped.isEmpty()) parts.add(new Outcome.Part(I18n.t("Skipped"),
                days == Inactive.NEVER ? Inactive.label(days) : I18n.f("No live stream in %s", Inactive.label(days)), skipped.size(), skipped));
        for (Map.Entry<Service, List<String>> e : missing.entrySet())
            if (!e.getValue().isEmpty()) parts.add(new Outcome.Part(I18n.f("Not found on %s", e.getKey().label), null, e.getValue().size(), e.getValue()));
        return done.plus(left).plus(notFound.toString()).summed(skipped.isEmpty() ? done.text : done.text + " " + I18n.f("Skipped %s.", who), parts);
    }

    /**
     * A Kick or Rumble channel as its service has it, to follow: null when the service says there's none of that name,
     * and {@code c} as it is when it couldn't be asked.
     */
    static Channel lookUp(Provider p, Channel c) {
        try {
            Channel full = p.channel(c.id);
            return full != null && !full.name.isEmpty() ? full : c;
        } catch (Exception e) {
            if (!(e instanceof IOException) || !Provider.missing((IOException) e)) return c;
        }
        if (c.service != Service.RUMBLE || !c.id.startsWith("c/")) return null;
        Channel user = c.copy(); // some Rumble creators live at /user/<name> instead of /c/<name>
        user.id = user.login = "user/" + c.id.substring(2);
        return lookUp(p, user);
    }
}

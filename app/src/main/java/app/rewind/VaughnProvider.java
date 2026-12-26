package app.rewind;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Vaughn Live, read from VaughnSoft's public stream API (api.vaughnsoft.net, documented at
 * developer.vaughnsoft.com). It looks channels up by name: there is no directory or search, and no past
 * streams. Live streams play in vaughn.live's own page; chat comes from Vaughn's chat server as a guest.
 * Channel id = login = the channel name in lower case.
 */
final class VaughnProvider extends Provider {
    static final String SITE = "https://vaughn.live";
    private static final String API = "https://api.vaughnsoft.net/v1/stream/vl/";
    /** Three digits from 0, as Vaughn writes them: "#50" or "#100" in a title is the streamer's own. */
    private static final Pattern ENTITY = Pattern.compile(" ?#(0\\d{2}) ?");

    @Override
    Service service() {
        return Service.VAUGHN;
    }

    /** Who's live, kept for a minute; one fetch at a time (it opens Vaughn's page and asks about every channel on it). */
    private final Cached<List<Channel>> live = new Cached<>(60_000);

    /** Where the names and channels come from: Vaughn, unless a test stands in for it. */
    interface Web {
        /** The channels its own pages list as live. */
        List<String> liveNames() throws IOException;

        /** One channel; with {@code skipMature}, null for one Vaughn marks as for adults. */
        Channel channel(String name, boolean skipMature) throws IOException;
    }

    Web web = new Web() {
        @Override
        public List<String> liveNames() throws IOException {
            return VaughnWeb.channelNames(SITE + "/", 20_000);
        }

        @Override
        public Channel channel(String name, boolean skipMature) throws IOException {
            return load(name, skipMature);
        }
    };

    /** Live streams about what was typed: its name or title mentions it (and the channel of that exact name). */
    @Override
    List<Channel> liveInCategory(String q) throws IOException {
        String want = q.trim().toLowerCase(Locale.ROOT);
        if (want.isEmpty()) return new ArrayList<>();
        return withExact(want, c -> c.live, c -> c.id.toLowerCase(Locale.ROOT).contains(want) || c.liveTitle.toLowerCase(Locale.ROOT).contains(want));
    }

    /**
     * The channel of exactly that name first, then the other live ones {@code match} takes. The name is only asked
     * about when it isn't in the live list, and kept when {@code exact} takes it. When only one of the two could be
     * asked, what it gave; a failure when that is nothing.
     */
    private List<Channel> withExact(String name, Predicate<Channel> exact, Predicate<Channel> match) throws IOException {
        List<Channel> out = new ArrayList<>();
        boolean have = false;
        IOException failed = null;
        try {
            for (Channel c : liveNow()) {
                boolean same = c.id.equals(name);
                have |= same;
                if (same) out.add(0, c);
                else if (match.test(c)) out.add(c);
            }
        } catch (IOException e) {
            if (Thread.currentThread().isInterrupted()) throw e; // cancelled: nothing more to ask
            failed = e;
        }
        if (!have && name.matches("\\w{2,40}")) {
            try {
                Channel c = channel(name);
                if (exact.test(c)) out.add(0, c);
            } catch (NotFound ignored) { // no such channel
            } catch (IOException e) {
                failed = e;
            }
        }
        if (out.isEmpty() && failed != null) throw failed;
        return out;
    }

    /** Who's live: the channels Vaughn's own pages list, each checked with the API; the most watched first. */
    @Override
    List<Channel> liveNow() throws IOException {
        return new ArrayList<>(live.get(this::fetchLive));
    }

    private List<Channel> fetchLive() throws IOException {
        List<String> names = web.liveNames();
        List<java.util.concurrent.Callable<List<Channel>>> asks = new ArrayList<>();
        for (String name : names.subList(0, Math.min(120, names.size()))) asks.add(() -> {
            try {
                Channel c = web.channel(name, true);
                return c != null && c.live ? Collections.singletonList(c) : Collections.emptyList();
            } catch (NotFound notAChannel) { // another page of the site
                return Collections.emptyList();
            }
        });
        List<List<Channel>> got = Workers.atOnce(8, asks, 30_000);
        List<Channel> out = new ArrayList<>();
        for (List<Channel> l : got) if (l != null) out.addAll(l);
        if (out.isEmpty() && got.contains(null)) throw new IOException("Vaughn didn't answer"); // not "nobody is live"
        Collections.sort(out, (x, y) -> Long.compare(y.viewers, x.viewers));
        return out;
    }

    /** Vaughn's live playlists (the same ones its site plays). */
    private static final String HLS = "https://gateway33.vaughnsoft.net/vl/";

    private static final Pattern SITE_LINK = Pattern.compile("(?i)^(https?://)?(www\\.)?(vaughn\\.live|vaughnlive\\.tv)/");

    /** A name Vaughn accepts, from a name, "@name" or a vaughn.live link: in lower case. */
    static String clean(String name) {
        String n = J.linkName(name, SITE_LINK, "/?#");
        return (n.startsWith("@") ? n.substring(1) : n).toLowerCase(Locale.ROOT);
    }

    @Override
    Channel channel(String id) throws IOException {
        return web.channel(id, false);
    }

    /** The channel; with {@code skipMature}, null for one Vaughn marks as for adults. */
    private Channel load(String id, boolean skipMature) throws IOException {
        String name = clean(id);
        if (!name.matches("\\w{1,40}")) throw new IOException("Not a Vaughn channel name");
        JSONObject o = Http.getJsonObject(API + name);
        // An unknown name still answers, with nothing filled in.
        if (o.optInt("status") != 200 || o.isNull("pageviews")) throw new NotFound("Channel not found on Vaughn");
        if (skipMature && o.optBoolean("is_mature")) return null;
        Channel c = new Channel();
        c.service = Service.VAUGHN;
        c.id = name;
        c.login = name;
        c.name = name;
        c.avatar = J.str(o, "profile_img");
        c.followers = J.parseLong(o.opt("followers"));
        c.bio = text(J.str(o, "about_msg"));
        c.hasPastStreams = false;
        c.live = o.optBoolean("live");
        if (c.live) {
            c.viewers = J.parseLong(o.opt("viewers"));
            c.liveTitle = text(J.str(o, "status_msg"));
            long since = J.parseLong(o.opt("lastlive"));
            if (since > 0) c.liveStartedAt = since * 1000;
            c.liveVideoId = name;
            c.liveThumb = c.avatar; // Vaughn's own previews aren't public: the channel's picture stands in
            c.playUrl = HLS + name + ".m3u8"; // played in the app's own player
        }
        return c;
    }

    /**
     * Vaughn's titles and about text: base64, with some characters written as " #039 " (an apostrophe).
     * "0" means none.
     */
    static String text(String b64) {
        if (b64 == null || b64.isEmpty() || b64.equals("0")) return "";
        String s;
        try {
            s = new String(android.util.Base64.decode(b64.replace("\\/", "/"), android.util.Base64.DEFAULT), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return "";
        }
        return plain(s);
    }

    /** The same, out of its base64. */
    static String plain(String s) {
        if (s.equals("0")) return "";
        Matcher m = ENTITY.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            int code = Integer.parseInt(m.group(1));
            String ch = code >= 32 ? String.valueOf((char) code) : m.group();
            m.appendReplacement(out, Matcher.quoteReplacement(ch));
        }
        m.appendTail(out);
        return J.html(out.toString()).replaceAll("\\s+", " ").trim();
    }

    @Override
    List<Video> videos(Channel c) {
        return new ArrayList<>(); // Vaughn keeps no past streams
    }

    /** The channel of that exact name, then live channels whose names contain it. */
    @Override
    List<Channel> search(String q) throws IOException {
        String name = clean(q);
        if (!name.matches("[\\w ]{2,40}")) return new ArrayList<>();
        String want = name.replace(" ", "");
        List<Channel> out = withExact(name, c -> true, c -> c.id.contains(want));
        return out.size() > 20 ? new ArrayList<>(out.subList(0, 20)) : out;
    }

    /** Where this channel's chat server is (chat-ws-….vaughnsoft.net). */
    static String chatServer(String name) throws IOException {
        String s = J.str(Http.getJsonObject(API + clean(name)), "chat_server");
        if (!s.matches("[\\w.-]+\\.vaughnsoft\\.net")) throw new IOException("No chat server");
        return s;
    }
}

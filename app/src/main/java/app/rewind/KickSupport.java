package app.rewind;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * A live Kick channel's subs, gifted subs, Kicks and hosts, as they happen, for Chat stats and for chat. Kick's chat list
 * doesn't have them, so this listens to the live feed Kick's own site uses for its alerts and its chat. Kick says where
 * that feed is each time (no sign-in, no key kept here). Only runs while the channel's chat and Chat stats do. Its chat
 * messages, as they're said, go to live chat ({@code lines}), which reads Kick's chat list only to catch up.
 */
final class KickSupport implements AutoCloseable {
    private static final String WHERE = "https://web.kick.com/api/v1/realtime/connection";
    /** Quiet for this long: ask the server whether it's still there. Quiet again: connect anew. */
    private static final int QUIET_MS = 60_000;

    private static final String RENEWED = "subscription_renewed";
    private static final String CHAT_LINE = "\"App\\\\Events\\\\ChatMessageEvent\"";

    /** What joining a chat takes from a channel's page on Kick: its feed here, its 7TV emotes and its badges in {@link Emotes}. */
    private static final String[] ABOUT = {"id", "user_id", "chatroom", "subscriber_badges"};
    /** Those of the channels just joined: one answer for all who ask. */
    private static final Recent<JSONObject> CHANNELS = new Recent<>(4, 60_000);

    /** What Kick says of a channel ({@link #ABOUT}), asked once for those who want it at about the same time. Off the main thread. */
    static JSONObject channel(String slug) throws java.io.IOException {
        return channel(slug, () -> Http.getJsonObject(KickProvider.SITE + "/api/v2/channels/" + Http.enc(slug)));
    }

    static JSONObject channel(String slug, Cached.Fetch<JSONObject> ask) throws java.io.IOException {
        return CHANNELS.fetch(slug, System::currentTimeMillis, () -> {
            try {
                return new JSONObject(ask.get(), ABOUT);
            } catch (JSONException e) {
                throw new java.io.IOException(e);
            }
        });
    }

    private final String slug;
    private final ChatStats stats;
    private final BooleanSupplier wanted;
    private final Thread thread;
    private volatile boolean closed;
    private volatile WebSocketLite socket;

    /**
     * {@code stats}: may be null; {@code chat}: where each one goes for live chat (off the main thread), or null;
     * {@code lines}: where each chat message goes as it's said (as Kick's chat list has it), or null.
     */
    KickSupport(String slug, ChatStats stats, BooleanSupplier wanted, java.util.function.Consumer<Event> chat,
                java.util.function.Consumer<JSONObject> lines, java.util.function.Consumer<JSONObject> pins) {
        this.slug = slug;
        this.stats = stats;
        this.wanted = wanted;
        this.chat = chat;
        this.lines = lines;
        this.pins = pins;
        thread = new Thread(this::run, "kick-support");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void close() {
        closed = true;
        WebSocketLite ws = socket;
        if (ws != null) ws.close();
        thread.interrupt();
    }

    private final java.util.function.Consumer<Event> chat;
    private final java.util.function.Consumer<JSONObject> lines;
    /** Told each time a message is pinned (as Kick's chat list has it) or the pinned one is taken down (null); may be null. */
    private final java.util.function.Consumer<JSONObject> pins;
    /** The connection whose chat messages come now (counted from 1; a new one after each reconnect), 0 while none do. */
    private volatile int chatFeed;
    private int connections;

    /**
     * Which connection brings the chat's messages now: 0 while none does (not yet, or dropped), else a number that
     * changes each time it connects anew (what was said meanwhile is read off the chat list then).
     */
    int chatFeed() {
        return chatFeed;
    }

    private boolean running() {
        return !closed && wanted.getAsBoolean();
    }

    /** Live chat takes them (a Kicks message is said nowhere else), or Chat stats are counting: else the feed isn't needed. */
    private boolean needed() {
        return chat != null || (stats != null && stats.on());
    }

    private void run() {
        Workers.Backoff backoff = new Workers.Backoff(10_000, 120_000);
        long channel = 0, room = 0;
        Seen seen = new Seen(SEEN);
        while (running()) {
            boolean heard = false;
            try {
                if (needed()) { // switched off: looked at again in a moment
                    if (room == 0) {
                        JSONObject o = channel(slug);
                        JSONObject r = o.optJSONObject("chatroom");
                        channel = o.optLong("id");
                        room = r == null ? 0 : r.optLong("id");
                        if (room == 0 || channel == 0) {
                            CHANNELS.forget(slug); // the next try asks, rather than read the same again
                            throw new java.io.IOException("No chat room");
                        }
                    }
                    heard = listen(channel, room, seen);
                }
            } catch (Exception ignored) {
                // dropped or refused: try again in a moment
            }
            if (!running()) return;
            long waitMs = AGAIN_MS; // it worked (or isn't needed now): a short wait; refused: longer each time
            if (heard || !needed()) backoff.worked();
            else waitMs = backoff.next();
            try {
                Thread.sleep(waitMs);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Listens until the connection drops or it's no longer wanted; true once the feed has answered. */
    private boolean listen(long channel, long room, Seen seen) throws Exception {
        JSONObject ask = new JSONObject()
                .put("client", new JSONObject().put("id", UUID.randomUUID().toString()).put("type", "web"))
                .put("capabilities", new JSONObject().put("accepted_providers", new JSONArray().put(new JSONObject().put("provider", "pusher"))));
        String[] at = address(Http.postJson(WHERE, ask));
        if (at == null) throw new java.io.IOException("Kick's live feed has moved");
        boolean ready = false;
        try (WebSocketLite ws = new WebSocketLite(at[0], at[1], QUIET_MS)) {
            socket = ws;
            if (closed) return false; // closed while it was connecting: close() found no socket to shut
            while (running() && needed()) {
                String msg = ws.receiveOrQuiet();
                if (msg == null) {
                    if (!ws.ask("{\"event\":\"pusher:ping\",\"data\":{}}")) break;
                    continue;
                }
                if (lines == null && msg.contains(CHAT_LINE) && !msg.contains(RENEWED)) continue; // nobody wants chat itself: not worth parsing
                JSONObject o = frame(msg);
                if (o == null) continue; // one unreadable message: the feed itself is fine
                String event = J.str(o, "event");
                if (event.equals("pusher:connection_established")) {
                    for (String ch : new String[]{"chatrooms." + room + ".v2", "chatroom_" + room, "chatrooms." + room, "channel_" + channel})
                        ws.send(new JSONObject().put("event", "pusher:subscribe").put("data", new JSONObject().put("auth", "").put("channel", ch)).toString());
                    ready = true;
                } else if (event.equals("pusher:ping")) {
                    ws.send("{\"event\":\"pusher:pong\",\"data\":{}}");
                } else if (event.equals("pusher:error")) {
                    break;
                } else if (event.equals("pusher_internal:subscription_succeeded")) {
                    if (lines != null && ("chatrooms." + room + ".v2").equals(J.str(o, "channel"))) chatFeed = ++connections;
                } else {
                    Object data = o.opt("data");
                    int pin = pins == null ? 0 : pinEvent(event);
                    if (pin != 0) {
                        pins.accept(pin == PINNED ? KickProvider.pinned(json(data)) : null);
                        continue;
                    }
                    JSONObject said = lines == null ? null : chatMessage(event, data);
                    if (said != null) {
                        lines.accept(said);
                        data = said; // read once
                    }
                    Event e = fresh(parse(event, data), seen);
                    if (e != null) {
                        if (stats != null && !e.wordsOnly) stats.kick(e.kind, e.count, e.viewers);
                        if (chat != null) chat.accept(e);
                    }
                }
            }
        } catch (java.io.IOException e) {
            if (!ready) throw e;
        } finally {
            chatFeed = 0; // the chat list is read again until it's back
            socket = null;
        }
        return ready;
    }

    /**
     * A chat message the feed brought, as Kick's chat list has it (id, content, type, created_at, sender…); null for
     * anything else, or one that can't be read (the chat list, read now and then, has it then).
     */
    static JSONObject chatMessage(String event, Object data) {
        if (!event.endsWith("\\ChatMessageEvent") && !event.equals("ChatMessageEvent")) return null;
        JSONObject d = json(data);
        return d == null || J.str(d, "id").isEmpty() || d.optJSONObject("sender") == null ? null : d;
    }

    /** An event's data, which the feed sends as JSON inside a string; null when it can't be read. */
    static JSONObject json(Object data) {
        try {
            return data instanceof JSONObject ? (JSONObject) data : new JSONObject(String.valueOf(data));
        } catch (JSONException e) {
            return null;
        }
    }

    static final int PINNED = 1, UNPINNED = 2;

    /** Whether an event of the feed says a message was pinned ({@link #PINNED}) or the pinned one taken down ({@link #UNPINNED}); 0 for any other. */
    static int pinEvent(String event) {
        String name = event.substring(event.lastIndexOf('\\') + 1);
        return name.equals("PinnedMessageCreatedEvent") ? PINNED : name.equals("PinnedMessageDeletedEvent") ? UNPINNED : 0;
    }

    /** One message of the feed as JSON; null for one that can't be read (it's skipped, the connection kept). */
    static JSONObject frame(String msg) {
        try {
            return new JSONObject(msg);
        } catch (JSONException e) {
            return null;
        }
    }

    /** {host, path} of the feed in Kick's answer; null when it offers none this can read. */
    static String[] address(JSONObject reply) {
        JSONObject data = reply.optJSONObject("data");
        JSONArray all = data == null ? null : data.optJSONArray("connections");
        for (int i = 0; all != null && i < all.length(); i++) {
            JSONObject c = all.optJSONObject(i), k = c == null ? null : c.optJSONObject("credentials");
            if (k == null || !"pusher".equals(J.str(c, "provider"))) continue;
            String key = J.str(k, "app_key"), cluster = J.str(k, "cluster");
            if (key.matches("[0-9A-Za-z]{8,64}") && cluster.matches("[0-9a-z-]{1,20}"))
                return new String[]{"ws-" + cluster + ".pusher.com", "/app/" + key + "?protocol=7&client=sidestream&version=" + BuildConfig.VERSION_NAME};
        }
        return null;
    }

    /** SUB: a new sub; RESUB: a renewal (another month). */
    enum Kind {SUB, RESUB, GIFT, KICKS, HOST}

    static final class Event {
        final Kind kind;
        /** Subs, gifted subs or Kicks in it. */
        final long count;
        final long viewers;
        /** Tells this one apart from the same one sent again, when Kick says enough; else empty. */
        final String id;
        /** Who: the subscriber, gifter, sender or host; empty when Kick doesn't say. */
        String who = "";
        /** A renewal's month. */
        long months;
        /**
         * What a Kicks sender wrote with them (Kick shows it as the gift's card, not in its chat list), or someone sharing
         * a renewal in chat; else empty.
         */
        String said = "";
        /** The renewal itself was taken already, when Kick sent it without its words: only {@link #said} is new. */
        boolean wordsOnly;

        Event(Kind kind, long count, long viewers, String id) {
            this.kind = kind;
            this.count = count;
            this.viewers = viewers;
            this.id = id;
        }

        Event by(String name, long month) {
            who = name == null ? "" : name;
            months = month;
            return this;
        }
    }

    /**
     * What's new in {@code e}: all of it; or, for a renewal that came before without the words it was shared with, just
     * those words (once); null for one sent again.
     */
    static Event fresh(Event e, Seen seen) {
        if (e == null) return null;
        boolean words = e.kind == Kind.RESUB && !e.said.isEmpty() && seen.first("said/" + e.id);
        if (seen.first(e.id)) return e;
        if (!words) return null;
        e.wordsOnly = true;
        return e;
    }

    /** Support in one of the feed's events; null for anything else. Its data is JSON, usually inside a string. */
    static Event parse(String event, Object data) {
        Kind kind;
        switch (event.substring(event.lastIndexOf('\\') + 1)) {
            case "SubscriptionEvent": // new or renewed
            case "ChatMessageEvent": kind = Kind.SUB; break; // a renewal shared in chat
            case "GiftedSubscriptionsEvent": kind = Kind.GIFT; break;
            case "KicksGifted": kind = Kind.KICKS; break;
            case "StreamHostedEvent": kind = Kind.HOST; break;
            default: return null;
        }
        JSONObject d = json(data);
        if (d == null) return null;
        switch (kind) {
            case GIFT: { // a big gift comes in parts, each with its own names
                JSONArray to = d.optJSONArray("gifted_usernames");
                if (to == null || to.length() == 0) return null;
                String id = J.str(d, "correlation_id");
                JSONObject part = d.optJSONObject("chunk_details");
                return new Event(kind, to.length(), 0, id.isEmpty() ? "" : id + "/" + (part == null ? 0 : part.optInt("chunk_index")))
                        .by(J.str(d, "gifter_username"), 0);
            }
            case KICKS: {
                JSONObject g = d.optJSONObject("gift");
                long n = g == null ? 0 : g.optLong("amount");
                JSONObject from = d.optJSONObject("sender");
                if (n <= 0) return null;
                Event e = new Event(kind, n, 0, J.str(d, "gift_transaction_id")).by(from == null ? "" : J.str(from, "username"), 0);
                e.said = J.str(d, "message").trim();
                return e;
            }
            case HOST: {
                JSONObject m = d.optJSONObject("message");
                JSONObject u = d.optJSONObject("user");
                return new Event(kind, 1, m == null ? 0 : Math.max(0, m.optLong("numberOfViewers")), "").by(u == null ? "" : J.str(u, "username"), 0);
            }
            default: { // a renewal can come both ways: the same person and month is one sub
                String who = J.str(d, "username");
                String said = "";
                long months = d.optLong("months");
                if (event.endsWith("ChatMessageEvent")) {
                    JSONObject m = d.optJSONObject("metadata"), c = m == null ? null : m.optJSONObject("celebration"), from = d.optJSONObject("sender");
                    if (!"celebration".equals(J.str(d, "type")) || c == null || !RENEWED.equals(J.str(c, "type"))) return null;
                    who = from == null ? "" : J.str(from, "username");
                    months = c.optLong("total_months");
                    said = J.str(d, "content").trim();
                    kind = Kind.RESUB; // only renewals are shared
                } else if (months > 1) kind = Kind.RESUB;
                Event e = new Event(kind, 1, 0, who.isEmpty() ? "" : "sub/" + who.toLowerCase(java.util.Locale.ROOT) + "/" + months).by(who, months);
                e.said = said;
                return e;
            }
        }
    }

    /** The last ones counted are remembered ({@link Seen}), so one sent twice counts once. */
    static final int SEEN = 500;
    /** The wait before listening again after the feed worked. */
    private static final long AGAIN_MS = 5000;
}

package app.rewind;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Raids seen in live chat: which channel a streamer sent their viewers to, so "When a live stream ends" can
 * follow them. Kept for half an hour, in memory only.
 */
final class Raids {
    private static final long KEEP_MS = 30 * 60_000L;
    /** "SERVICE:from" → target, and when it was seen. */
    private static final Map<String, String> TO = new HashMap<>();
    private static final Map<String, Long> AT = new HashMap<>();

    private Raids() {
    }

    /** `from` (any of its names or ids) is raiding `to` (a name the service's channel lookup takes). */
    static synchronized void note(Service s, String to, String... from) {
        if (to == null || to.trim().isEmpty()) return;
        long now = System.currentTimeMillis();
        for (String f : from) {
            if (f == null || f.trim().isEmpty()) continue;
            String k = s.name() + ":" + f.trim().toLowerCase(Locale.ROOT);
            TO.put(k, to.trim());
            AT.put(k, now);
        }
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> StreamView.raidSeen(s, from));
    }

    /** Whether {@code c} is the channel on {@code s} that has one of these names or ids. */
    static boolean is(Channel c, Service s, String... names) {
        if (c.service != s) return false;
        for (String n : names) {
            if (n == null || n.trim().isEmpty()) continue;
            String name = n.trim();
            if (name.equalsIgnoreCase(c.login) || name.equalsIgnoreCase(c.id) || name.equalsIgnoreCase(c.name)) return true;
        }
        return false;
    }

    // ---------------- Twitch ----------------

    /**
     * Twitch says where a raid goes through its EventSub service ("channel.raid", which needs no permission,
     * only a signed-in account): one connection for the Twitch channels on screen. A live stream asks again each
     * minute while it's on screen; a channel nobody has asked for in three minutes is dropped, and with none left
     * the connection closes.
     */
    private static final long WANT_MS = 3 * 60_000L;
    private static final Map<String, Long> twitchWanted = new HashMap<>();
    private static Thread twitchThread;

    /** Whether a raid on this service can be heard of now: Twitch alone sends them, and only to a signed-in account. */
    static boolean heard(Service s) {
        if (s != Service.TWITCH) return false;
        TwitchProvider tp = (TwitchProvider) Provider.of(s);
        return tp != null && !tp.hasSecret() && tp.signedIn();
    }

    /** While `c` (a live Twitch channel) is on screen: listen for its raid. */
    static void watch(Channel c) {
        if (c == null || c.service != Service.TWITCH || !c.live || !c.id.matches("\\d+")) return;
        if (!heard(Service.TWITCH)) return;
        synchronized (Raids.class) {
            twitchWanted.put(c.id, System.currentTimeMillis());
            if (twitchThread != null) return;
            twitchThread = new Thread(Raids::runTwitch, "twitch-raids");
            twitchThread.setDaemon(true);
            twitchThread.start();
        }
    }

    /** The channels still wanted, or null (and the thread ends) when there are none. */
    private static synchronized java.util.Set<String> wantedTwitch() {
        long now = System.currentTimeMillis();
        twitchWanted.values().removeIf(at -> now - at > WANT_MS);
        if (twitchWanted.isEmpty()) {
            twitchThread = null;
            return null;
        }
        return new java.util.HashSet<>(twitchWanted.keySet());
    }

    private static void runTwitch() {
        Workers.Backoff backoff = new Workers.Backoff(5000, 60_000);
        while (true) {
            if (wantedTwitch() == null) return;
            java.util.Set<String> subscribed = new java.util.HashSet<>();
            Map<String, Long> retryAt = new HashMap<>();
            try (WebSocketLite ws = new WebSocketLite("eventsub.wss.twitch.tv", "/ws?keepalive_timeout_seconds=30", 75_000)) {
                String session = "";
                while (true) {
                    java.util.Set<String> want = wantedTwitch();
                    if (want == null) return;
                    if (!session.isEmpty()) {
                        for (String id : want) {
                            long now = android.os.SystemClock.elapsedRealtime();
                            if (subscribed.contains(id) || now < retryAt.getOrDefault(id, 0L)) continue;
                            if (subscribe(session, id)) subscribed.add(id);
                            else retryAt.put(id, now + 30_000);
                        }
                    }
                    String message = ws.receive();
                    org.json.JSONObject o = new org.json.JSONObject(message);
                    org.json.JSONObject meta = o.optJSONObject("metadata"), pay = o.optJSONObject("payload");
                    String type = meta == null ? "" : J.str(meta, "message_type");
                    if ("session_welcome".equals(type) && pay != null && pay.optJSONObject("session") != null) {
                        session = J.str(pay.optJSONObject("session"), "id");
                        backoff.worked();
                    } else if ("notification".equals(type) && pay != null && pay.optJSONObject("event") != null) {
                        org.json.JSONObject ev = pay.optJSONObject("event");
                        note(Service.TWITCH, J.str(ev, "to_broadcaster_user_id"), // Twitch looks channels up by id
                                J.str(ev, "from_broadcaster_user_login"), J.str(ev, "from_broadcaster_user_id"));
                    } else if ("session_reconnect".equals(type) || "revocation".equals(type)) {
                        break; // a fresh connection, subscribed again
                    }
                }
            } catch (Exception ignored) {
                // dropped: try again in a moment
            }
            if (!backoff.pause()) {
                synchronized (Raids.class) {
                    twitchThread = null;
                }
                return;
            }
        }
    }

    private static boolean subscribe(String session, String broadcasterId) {
        try {
            TwitchProvider tp = (TwitchProvider) Provider.of(Service.TWITCH);
            Map<String, String> h = new HashMap<>();
            h.put("Client-Id", Keys.get(Keys.TWITCH_CLIENT_ID));
            h.put("Authorization", "Bearer " + tp.auth().token(null));
            org.json.JSONObject body = new org.json.JSONObject()
                    .put("type", "channel.raid").put("version", "1")
                    .put("condition", new org.json.JSONObject().put("from_broadcaster_user_id", broadcasterId))
                    .put("transport", new org.json.JSONObject().put("method", "websocket").put("session_id", session));
            org.json.JSONArray data = Http.postJson("https://api.twitch.tv/helix/eventsub/subscriptions", h, body)
                    .optJSONArray("data");
            return data != null && data.length() > 0 && "enabled".equals(data.getJSONObject(0).optString("status"));
        } catch (Exception e) {
            Crashes.warn("Raids: Twitch subscription failed, will retry", null);
            return false;
        }
    }

    /** Where `c`'s viewers were sent in the last half hour, or null. */
    static synchronized String target(Channel c) {
        long now = System.currentTimeMillis();
        for (String f : new String[]{c.login, c.id, c.name}) {
            if (f == null || f.trim().isEmpty()) continue;
            String k = c.service.name() + ":" + f.trim().toLowerCase(Locale.ROOT);
            Long at = AT.get(k);
            if (at != null && now - at < KEEP_MS) return TO.get(k);
        }
        return null;
    }
}

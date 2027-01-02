package app.rewind;

import java.io.Serializable;

/** A channel on any service. */
final class Channel implements Serializable {
    Service service = Service.KICK;
    /** The service's own id: Kick slug, Twitch user id, YouTube channel id, Rumble path ("c/name"). */
    String id = "";
    /** Handle used in links: Kick slug, Twitch login, YouTube handle, Rumble path. */
    String login = "";
    String name = "";
    String avatar = "";
    String bio = "";
    long followers;
    long numericId; // Kick's numeric channel id

    boolean live;
    /** A live check's answer for a followed channel: its service says it has no such channel (banned, deleted or renamed). */
    boolean gone;
    String liveTitle = "";
    String liveCategory = "";
    /** Language of the live stream, as the service gives it ("en" or "English"); empty if unknown. */
    String language = "";
    long viewers;
    String liveThumb = "";
    long liveStartedAt;
    /** Its planned streams as the service lists them; null: this answer doesn't say. See {@link Planned}. */
    java.util.List<Planned.Stream> planned;
    /** Elapsed realtime of a Twitch streams response. Never persisted in the Home snapshot. */
    long twitchCheckedAt;

    boolean recentTwitchLive() {
        long age = android.os.SystemClock.elapsedRealtime() - twitchCheckedAt;
        return service == Service.TWITCH && live && !liveVideoId.isEmpty() && twitchCheckedAt > 0
                && age >= 0 && age < 30_000;
    }
    /** Kick and Rumble: a live HLS URL the app's own player can play. */
    String playUrl = "";
    /** Twitch / YouTube / Rumble: the id of the live video (YouTube video id, Rumble permalink). */
    String liveVideoId = "";
    boolean hasPastStreams = true;

    String key() {
        return key(service, id);
    }

    static String key(Service service, String id) {
        return service.name() + ":" + id;
    }

    String thumbUrl() {
        if (!liveThumb.isEmpty()) return liveThumb;
        if (service == Service.KICK && numericId > 0)
            return "https://web.kick.com/api/v1/channels/" + numericId + "/thumbnail.jpeg?height=360";
        return "";
    }

    Channel copy() {
        Channel c = new Channel();
        c.service = service;
        c.id = id;
        c.login = login;
        c.name = name;
        c.avatar = avatar;
        c.bio = bio;
        c.followers = followers;
        c.numericId = numericId;
        c.live = live;
        c.gone = gone;
        c.liveTitle = liveTitle;
        c.liveCategory = liveCategory;
        c.language = language;
        c.viewers = viewers;
        c.liveThumb = liveThumb;
        c.liveStartedAt = liveStartedAt;
        c.planned = planned;
        c.twitchCheckedAt = twitchCheckedAt;
        c.playUrl = playUrl;
        c.liveVideoId = liveVideoId;
        c.hasPastStreams = hasPastStreams;
        return c;
    }

    /** Whether {@code typed} is in its name or its link name; nothing typed is in every one. */
    boolean named(String typed) {
        String q = typed.trim().toLowerCase(java.util.Locale.ROOT);
        return name.toLowerCase(java.util.Locale.ROOT).contains(q) || login.toLowerCase(java.util.Locale.ROOT).contains(q);
    }
}

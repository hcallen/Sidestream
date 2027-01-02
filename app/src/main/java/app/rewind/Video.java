package app.rewind;

import java.io.Serializable;

/** A past stream or video on any service (or the recording of a stream that is still live). */
final class Video implements Serializable {
    /** Checked just now that it is still live (not saved). */
    transient boolean liveChecked;
    Service service = Service.KICK;
    String id = "";
    String title = "";
    long durationMs;
    long startedAt; // epoch ms
    /** How much earlier than {@link #startedAt} it may have been, where its list only says "3 years ago"; 0: that's exact. */
    long roughBy;
    String category = "";
    String thumb = "";
    String channelId = "";
    String channelLogin = "";
    String channelName = "";
    String avatar = "";
    /** The recording of a stream that is still live; it keeps growing. */
    boolean live;
    /** Rumble: HLS URL for the app's own player (a DVR playlist while live). */
    String playUrl = "";
    /** How many times it was watched, where the service says (0: unknown). */
    long views;
    /** Twitch: the parts muted for copyright, as start and length pairs in ms; null until known. */
    long[] muted;
    /** YouTube: why its page won't play it ("This live stream recording is not available"), where it says; else "". */
    String unplayable = "";

    /** Whose it is: the channel's id, link name, name and picture. */
    Video by(Channel c) {
        channelId = c.id;
        channelLogin = c.login;
        channelName = c.name;
        avatar = c.avatar;
        return this;
    }

    Video copy() {
        Video v = new Video();
        v.liveChecked = liveChecked;
        v.service = service;
        v.id = id;
        v.title = title;
        v.durationMs = durationMs;
        v.startedAt = startedAt;
        v.roughBy = roughBy;
        v.category = category;
        v.thumb = thumb;
        v.channelId = channelId;
        v.channelLogin = channelLogin;
        v.channelName = channelName;
        v.avatar = avatar;
        v.live = live;
        v.playUrl = playUrl;
        v.views = views;
        v.muted = muted;
        v.unplayable = unplayable;
        return v;
    }

    String key() {
        return service.name() + ":" + id;
    }
}

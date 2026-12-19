package app.rewind;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Whether the part of a live stream already gone by can still be watched: your place in it, or its start. Some
 * streamers don't save their streams (Kick's recordings off, YouTube's rewinding off), and YouTube keeps only the
 * last 12 hours of a longer one. Watching live is never affected.
 */
final class Replays {
    /** How far back YouTube lets you go in a stream longer than this. */
    static final long YOUTUBE_WINDOW_MS = 12 * 3_600_000L;
    /** Rumble's live playlists hold the last 4 h at most (25 real streams, on for up to years, 2026-12-19). */
    private static final long RUMBLE_WINDOW_MS = 4 * 3_600_000L;

    /** How far back a stream can be watched while it's on; 0: all of it (Kick's and Twitch's recordings). */
    static long windowMs(Service s) {
        return s == Service.YOUTUBE ? YOUTUBE_WINDOW_MS : s == Service.RUMBLE ? RUMBLE_WINDOW_MS : 0;
    }
    /** What a choice that can't work says. */
    static final String NOT_AVAILABLE = "Replay not available";
    private static final long SAVED_TTL_MS = 10 * 60_000L;
    private static final Map<String, Object[]> KICK_SAVED = Collections.synchronizedMap(
            new LinkedHashMap<String, Object[]>(8, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) {
                    return size() > 64;
                }
            });

    private Replays() {
    }

    static void rememberKick(String channel, boolean hasPastStreams) {
        if (channel == null || channel.isEmpty()) return;
        KICK_SAVED.put(channel.toLowerCase(Locale.ROOT), new Object[]{System.currentTimeMillis(), hasPastStreams});
    }

    static Boolean knownSaved(Video v) {
        if (v == null || !v.live) return null;
        if (!v.service.liveRecordings()) return Boolean.FALSE;
        if (v.service == Service.YOUTUBE) return v.id == null || v.id.isEmpty() ? null : YouTubeWeb.knownDvr(v.id);
        if (v.service == Service.KICK) {
            String key = J.first(v.channelLogin, v.channelId);
            if (key.isEmpty()) return null;
            Object[] kept = KICK_SAVED.get(key.toLowerCase(Locale.ROOT));
            return kept != null && System.currentTimeMillis() - (Long) kept[0] < SAVED_TTL_MS ? (Boolean) kept[1] : null;
        }
        return null;
    }

    /**
     * {@code saved}: whether the site keeps this stream to watch back (null: it can't tell, so it's tried). {@code fromMs}
     * into a stream that began at {@code startedAt}, at {@code now}.
     */
    static boolean reachable(Service s, Boolean saved, long startedAt, long fromMs, long now) {
        if (Boolean.FALSE.equals(saved)) return false;
        // YouTube's window only while it's known to be live and rewinding (a stream that has ended plays whole)
        return s != Service.YOUTUBE || saved == null || startedAt <= 0 || now - startedAt - Math.max(0, fromMs) <= YOUTUBE_WINDOW_MS;
    }

    /** A past recording plays independently of the channel's current live rewind policy. */
    static boolean canPlay(Video v, Boolean saved, long fromMs, long now) {
        return !v.live || v.service.liveRecordings() && reachable(v.service, saved, v.startedAt, fromMs, now);
    }

    /**
     * Whether a stream with saved progress {@code p} can actually be resumed from that place: not once it's further
     * back than the service keeps a live stream, also while it's not known yet if this one is kept ({@code saved} null).
     */
    static boolean canContinue(Video v, Store.Progress p, Boolean saved, long now) {
        if (v == null || p == null || !p.resumable()) return false;
        if (!v.live) return true;
        if (!canPlay(v, saved, p.positionMs, now)) return false;
        long window = windowMs(v.service);
        long began = v.startedAt > 0 || p.updatedAt <= 0 ? v.startedAt : p.updatedAt - p.durationMs;
        return window == 0 || began <= 0 || now - began - p.positionMs <= window;
    }

    static boolean canContinue(Video v, Store.Progress p) {
        fillStartedAt(v);
        return canContinue(v, p, knownSaved(v), System.currentTimeMillis());
    }

    static boolean canContinue(Channel c, Store.Progress p) {
        if (c == null || p == null || !canRewind(c)) return false;
        Video v = p.video;
        v.live = true;
        if (v.startedAt <= 0 && c.liveStartedAt > 0) v.startedAt = c.liveStartedAt;
        return canContinue(v, p);
    }

    /** Whether a live channel currently allows rewinding or saving a resume point. */
    static boolean canRewind(Channel c) {
        if (c == null || !c.live || !c.service.liveRecordings() || !c.hasPastStreams) return false;
        return c.service != Service.YOUTUBE || !Boolean.FALSE.equals(YouTubeWeb.knownDvr(c.liveVideoId));
    }

    /** The player already looked up this broadcast when it opened. */
    static boolean canStart(Channel c, Video recording) {
        if (!canRewind(c)) return false;
        if ((c.service == Service.TWITCH || c.service == Service.YOUTUBE) && recording == null) return false;
        Boolean saved = c.service == Service.YOUTUBE ? YouTubeWeb.knownDvr(c.liveVideoId) : null;
        long began = recording != null && recording.startedAt > 0 ? recording.startedAt : c.liveStartedAt;
        return reachable(c.service, saved, began, 0, System.currentTimeMillis());
    }

    /** Fill a YouTube live video's start time once its watch page has been cached. */
    static void fillStartedAt(Video v) {
        if (v != null && v.live && v.service == Service.YOUTUBE && v.startedAt <= 0 && !v.id.isEmpty()) {
            long started = YouTubeWeb.knownStartedAt(v.id);
            if (started > 0) v.startedAt = started;
        }
    }

    static Boolean saved(Video v) {
        Boolean saved = saved(v.service, J.first(v.channelLogin, v.channelId), v.id);
        fillStartedAt(v);
        return saved;
    }

    /** Whether the site keeps this live stream to watch back; null when it can't tell (network: not on the main thread). */
    static Boolean saved(Service s, String channel, String videoId) {
        try {
            switch (s) {
                case KICK:
                    return Provider.of(Service.KICK).channel(channel).hasPastStreams;
                case YOUTUBE:
                    return videoId == null || videoId.isEmpty() ? null : YouTubeWeb.liveDvr(videoId);
                default:
                    return s.liveRecordings() ? null : Boolean.FALSE;
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** This live stream's recording to watch from {@code fromMs}, or null when there's none to watch there (network). */
    static Video recording(Channel c, long fromMs) {
        // Without a numeric ID, KickProvider.liveRecording already resolves and checks the channel.
        if (c.service == Service.KICK && c.numericId != 0 && Boolean.FALSE.equals(saved(c.service, J.first(c.login, c.id), null))) return null;
        Video v;
        try {
            v = Provider.of(c.service).liveRecording(c);
        } catch (Exception e) {
            return null;
        }
        if (v == null) return null;
        Boolean saved = c.service == Service.KICK ? Boolean.TRUE : saved(c.service, J.first(c.login, c.id), v.id);
        return reachable(c.service, saved, v.startedAt, fromMs, System.currentTimeMillis()) ? v : null;
    }
}

package app.rewind;


import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The clips viewers made during a past stream (Kick, and Twitch with Sidestream's Twitch keys), placed in the
 * recording: listed to jump to, and drawn under the seek bar as a graph of where people clipped.
 */
final class Clips {
    static final class Clip {
        /** Where it starts in the recording, and how long it is, in ms. */
        long atMs, lengthMs;
        long views, madeAt;
        String title = "", by = "";
    }

    /** Recently read streams' clips: opening a stream again within this long doesn't ask again. */
    private static final long KEPT_MS = 10 * 60_000L;
    private static final Recent<List<Clip>> recent = new Recent<>(20, KEPT_MS);
    /** Pages read at most: Kick lists a channel's clips newest first, 20 a page; Twitch 100 a page. */
    private static final int KICK_PAGES = 40, TWITCH_PAGES = 10;

    private Clips() {
    }

    /** Whether a stream can have its clips listed. */
    static boolean possible(Video v) {
        if (v == null || v.startedAt <= 0 || v.durationMs <= 0) return false;
        if (v.service == Service.KICK) return !J.first(v.channelLogin, v.channelId).isEmpty();
        return v.service == Service.TWITCH && !v.channelId.isEmpty() && Provider.of(Service.TWITCH).ready();
    }

    /** The streams' clips being read: one read however many wait for it, stopped when nobody does any more. */
    private static final ReplayJobs<List<Clip>> jobs = new ReplayJobs<>();

    /**
     * The stream's clips in the order they come in it, read off the main thread; {@code done} runs on it (empty: none
     * or failed). Returns what stops it (the player closed): {@code done} doesn't run then.
     */
    static Runnable load(Video v, Consumer<List<Clip>> done) {
        if (!possible(v)) return () -> {};
        String key = v.service.name() + ":" + v.id;
        List<Clip> kept = recent.get(key, System.currentTimeMillis());
        if (kept != null) {
            done.accept(kept);
            return () -> {};
        }
        return jobs.join(key, r -> App.MAIN.post(r), () -> {
            List<Clip> out = new ArrayList<>();
            boolean whole = v.service == Service.KICK ? kick(v, ((KickProvider) Provider.of(Service.KICK)).web, out) : twitch(v, out);
            Collections.sort(out, (x, y) -> Long.compare(x.atMs, y.atMs));
            if (whole) recent.put(key, out, System.currentTimeMillis()); // cut short: read again when it's next opened
            return out;
        }, got -> done.accept(got == null ? new ArrayList<>() : got));
    }

    /** One page of a service's list of clips. */
    interface Page {
        /** Reads the page at {@code cursor} ("": the first), adding its clips; the next one's cursor, "" after the last wanted. */
        String read(String cursor) throws IOException;
    }

    /**
     * Reads page after page, {@code most} at most. True when it got to the end; false when a page failed after clips
     * were {@code found}, which count all the same (with none found, the failure is thrown). Stops when interrupted.
     */
    static boolean pages(int most, List<Clip> found, Page page) throws IOException {
        String cursor = "";
        for (int i = 0; i < most; i++) {
            if (Thread.currentThread().isInterrupted()) throw Workers.cancelled();
            try {
                cursor = page.read(cursor);
            } catch (IOException e) {
                if (found.isEmpty() || Workers.wasCancelled(e)) throw e;
                return false;
            }
            if (cursor.isEmpty()) break;
        }
        return true;
    }

    /** "2026-01-31T18:05:00Z" (UTC), as Twitch's API and the stats export write a moment. */
    static String iso(long ms) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.ROOT);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new java.util.Date(ms));
    }

    /** Twitch: adds the channel's clips made while it streamed, those in this recording (Twitch says where). As {@link #pages}. */
    private static boolean twitch(Video v, List<Clip> out) throws IOException {
        TwitchProvider tw = (TwitchProvider) Provider.of(Service.TWITCH);
        String vod = v.id.replaceFirst("^v", "");
        long end = v.startedAt + v.durationMs + 3600_000L; // clips can be made a while after the moment
        return pages(TWITCH_PAGES, out, after -> {
            JSONObject o = tw.api("clips?first=100&broadcaster_id=" + Http.enc(v.channelId) + "&started_at=" + Http.enc(iso(v.startedAt))
                    + "&ended_at=" + Http.enc(iso(end)) + (after.isEmpty() ? "" : "&after=" + Http.enc(after)));
            JSONArray a = o.optJSONArray("data");
            if (a == null || a.length() == 0) return "";
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.optJSONObject(i);
                if (c == null || !vod.equals(J.str(c, "video_id")) || c.isNull("vod_offset")) continue;
                Clip x = new Clip();
                x.atMs = Math.max(0, c.optLong("vod_offset", -1) * 1000);
                x.lengthMs = Math.round(c.optDouble("duration", 0) * 1000);
                x.views = c.optLong("view_count");
                x.madeAt = J.utc(J.str(c, "created_at"));
                x.title = J.str(c, "title").trim();
                x.by = J.str(c, "creator_name");
                if (c.optLong("vod_offset", -1) >= 0 && x.atMs <= v.durationMs) out.add(x);
            }
            JSONObject p = o.optJSONObject("pagination");
            return p == null ? "" : J.str(p, "cursor");
        });
    }

    /**
     * Kick: adds the channel's clips, newest first, until those made before the stream began. A clip ends about when
     * it was made, so it's placed that long before. Only those of the stream most of them belong to are kept. As
     * {@link #pages}.
     */
    static boolean kick(Video v, KickProvider.Web web, List<Clip> out) throws IOException {
        String slug = J.first(v.channelLogin, v.channelId);
        long start = v.startedAt, end = v.startedAt + v.durationMs + 5 * 60_000L;
        List<Clip> found = new ArrayList<>();
        List<String> streams = new ArrayList<>();
        boolean whole = pages(KICK_PAGES, found, cursor -> {
            JSONObject o = Http.object(web.get("https://kick.com/api/v2/channels/" + Http.enc(slug) + "/clips?sort=date&time=all"
                    + (cursor.isEmpty() ? "" : "&cursor=" + Http.enc(cursor))));
            JSONArray a = o.optJSONArray("clips");
            if (a == null || a.length() == 0) return "";
            boolean older = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.optJSONObject(i);
                if (c == null) continue;
                long made = J.utc(J.str(c, "created_at"));
                if (made <= 0) continue;
                if (made < start) {
                    older = true;
                    continue;
                }
                if (made > end || !"public".equals(J.first(J.str(c, "privacy"), "public"))) continue;
                Clip x = new Clip();
                x.lengthMs = c.optLong("duration") * 1000;
                long vodAt = c.optLong("vod_starts_at");
                x.atMs = vodAt > 0 ? vodAt * 1000 : Math.max(0, made - start - x.lengthMs);
                if (x.atMs > v.durationMs) continue;
                x.views = c.optLong("views", c.optLong("view_count"));
                x.madeAt = made;
                x.title = J.str(c, "title").trim();
                JSONObject by = c.optJSONObject("creator");
                if (by != null) x.by = J.str(by, "username");
                found.add(x);
                streams.add(J.str(c, "livestream_id"));
            }
            return older ? "" : J.str(o, "nextCursor");
        });
        Map<String, Integer> votes = new HashMap<>();
        String top = "";
        for (String s : streams) {
            int n = votes.merge(s, 1, Integer::sum);
            if (n > votes.getOrDefault(top, 0)) top = s;
        }
        for (int i = 0; i < found.size(); i++) if (streams.get(i).equals(top)) out.add(found.get(i));
        return whole;
    }

    /**
     * Where people clipped, as a graph in the hype map's form: clips per slice (smoothed), and the most clipped
     * slices (2+ clips, apart from each other) as its moments. Null with no clips.
     */
    static Hype.Map graph(List<Clip> clips, long durMs) {
        if (clips == null || clips.isEmpty() || durMs <= 0) return null;
        int n = Hype.slices(durMs);
        float[] c = new float[n];
        for (Clip x : clips) {
            // A clip counts where most of it is.
            int i = (int) Math.min(n - 1, Math.max(0, (x.atMs + x.lengthMs / 2) * n / durMs));
            c[i]++;
        }
        float[] s = Hype.smooth(c); // the hype map's own smoothing and choice of moments
        float max = Hype.max(s);
        if (max <= 0) return null;
        boolean[] peak = Hype.peaks(s, i -> c[i] >= 2, 10);
        float[] levels = new float[n];
        int[] from = new int[n];
        for (int i = 0; i < n; i++) {
            levels[i] = s[i] / max;
            from[i] = i;
        }
        Hype.Map m = new Hype.Map(levels, peak, from);
        m.chat = false;
        return m;
    }
}

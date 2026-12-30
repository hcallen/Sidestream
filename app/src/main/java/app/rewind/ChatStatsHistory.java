package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The last few streams' chat stats, kept to look at later (Settings → History &amp; storage, and the phone &amp;
 * computer page's History &amp; storage, which can also download them as JSON). How many: Settings → History &amp; storage.
 * Each entry (one viewing session): {id, service, streamer, title, live, streamStart, streamLength, counted, savedAt,
 * url, channelLogin, channelId, videoId, sessionStart, sessionEnd, spanFrom/spanTo (a replay's send times), rows (what
 * the panel showed), data (the counts)}; its chatters, emotes and messages per minute are in chatstats/ID.json, so
 * sessions of one stream can be added together.
 */
final class ChatStatsHistory {
    static final int[] KEEP = {0, 5, 10, 25, 50};

    // Keep final saves, checkpoints, retention changes and subsequent lookups in playback order.
    static final java.util.concurrent.ExecutorService worker =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "chat-stats-history"));
    private static long lastId;
    static volatile long clearGeneration;

    static long nextId() {
        synchronized (worker) {
            return lastId = Math.max(lastId + 1, System.currentTimeMillis());
        }
    }

    private ChatStatsHistory() {
    }

    private static File file() {
        return new File(Provider.app.getFilesDir(), "chatstats_history.json");
    }

    /**
     * The list as last read or saved, newest first; null until it's first needed. Only this class writes the file, so
     * it's read once: a checkpoint every few minutes neither reads nor parses the whole list again.
     */
    private static JSONArray index;
    /** The file is there but can't be read: it's left alone rather than written over. */
    private static boolean unreadable;
    /** What the file holds now (null: not known), so a save of the same list isn't written again. */
    private static String written;
    /** The detail files the list names (null: not known yet, the folder is looked through at the next save). */
    private static java.util.Set<String> named;

    private static JSONArray index() {
        if (index != null) return index;
        File f = file();
        unreadable = false;
        index = new JSONArray();
        if (!f.exists()) return index;
        try {
            String text = new String(CacheLimit.read(f, 8 << 20), StandardCharsets.UTF_8);
            index = new JSONArray(text);
            written = text;
        } catch (Exception e) {
            unreadable = f.length() > 2;
        }
        return index;
    }

    /** Newest first (a copy: the entries themselves are never changed once saved). */
    static synchronized JSONArray all() {
        JSONArray in = index(), out = new JSONArray();
        for (int i = 0; i < in.length(); i++) out.put(in.opt(i));
        return out;
    }

    /** How many are saved. */
    static synchronized int count() {
        return index().length();
    }

    /** Whether how many to keep can be chosen: only while chat stats are collected, for a service with chat. */
    static boolean collected(Store store) {
        return store.chatStats() && SettingGates.offered("chatStatsKeep");
    }

    /** Waits for what was asked for before this, such as deleting those over a number just lowered; never on the main thread. */
    static void settle() {
        try {
            worker.submit(() -> {
            }).get(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) { // still at it: the count is told as it is now
        }
    }

    private static File details() {
        return new File(Provider.app.getFilesDir(), "chatstats");
    }

    private static File detail(JSONObject e) {
        return new File(details(), e.optLong("id") + (e.optBoolean("alternate") ? ".alt.json" : ".json"));
    }

    /**
     * Which of an entry's two detail files a save points at: one that writes the detail takes the other one (the old
     * index still points at its matching counters if it's interrupted); one that saves only the index keeps the file
     * the last detail went to. A first save: the plain one.
     */
    static boolean alternate(boolean saved, boolean priorAlternate, boolean writesDetail) {
        return saved && (writesDetail != priorAlternate);
    }

    /**
     * {@code replaces}: the entry this one was stitched from (it now holds that one's sessions too), or 0.
     * {@code detail} null: only the index is saved (a checkpoint between the full ones); its detail stays as last written.
     */
    static synchronized void add(JSONObject entry, Text detail, int keep, long replaces, long generation) {
        if (keep <= 0 || generation != clearGeneration) return;
        //noinspection ResultOfMethodCallIgnored
        details().mkdirs();
        JSONArray old = index(), out = new JSONArray().put(entry);
        if (unreadable) return; // unreadable history
        // Write into the other slot. The old index must still point at its matching counters
        // if a checkpoint is interrupted before the index rename.
        for (int i = 0; i < old.length(); i++) {
            JSONObject prior = old.optJSONObject(i);
            if (prior != null && prior.optLong("id") == entry.optLong("id")) {
                try {
                    entry.put("alternate", alternate(true, prior.optBoolean("alternate"), detail != null));
                } catch (org.json.JSONException invalid) {
                    return;
                }
                break;
            }
        }
        if (detail != null && !write(detail(entry), detail, 32 << 20)) return;
        for (int i = 0; i < old.length() && out.length() < keep; i++) {
            JSONObject o = old.optJSONObject(i);
            if (o != null && o.optLong("id") != entry.optLong("id") && (replaces == 0 || o.optLong("id") != replaces)) out.put(o);
        }
        save(out);
    }

    /**
     * The newest saved entry for the same stream, with its detail ({entry, detail}), or null. Live: the same channel's
     * broadcast (started within 15 minutes of it); a past stream: the same video, counted as a replay.
     */
    static synchronized JSONObject[] earlier(Service service, Channel c, Video v, long currentId) {
        if (service == null || (c == null && v == null)) return null;
        JSONArray a = index();
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e == null || e.optLong("id") == currentId || !service.label.equals(J.str(e, "service"))) continue;
            boolean same;
            if (v != null) same = !v.id.isEmpty() && !e.optBoolean("live") && v.id.equals(J.str(e, "videoId"));
            else {
                String mine = J.first(c.login, c.id).toLowerCase(java.util.Locale.ROOT);
                long start = e.optLong("streamStart");
                String video = J.str(e, "videoId");
                same = e.optBoolean("live") && !mine.isEmpty() && mine.equals(channel(e))
                        && (byId(service, video, c.liveVideoId) ? video.equals(c.liveVideoId) : sameStart(start, c.liveStartedAt));
            }
            if (same) return new JSONObject[]{e, read(detail(e))};
        }
        return null;
    }

    /** Whether live streams are told apart by these ids: Twitch's and YouTube's, when both are known. */
    private static boolean byId(Service service, String video, String other) {
        return (service == Service.TWITCH || service == Service.YOUTUBE) && !video.isEmpty() && !other.isEmpty();
    }

    private static boolean sameStart(long start, long other) {
        return start > 0 && other > 0 && Math.abs(start - other) <= SAME_STREAM_MS;
    }

    /** Two answers about one live channel are of different broadcasts (when that can't be told: of the same one). */
    static boolean anotherBroadcast(Channel was, Channel now) {
        if (byId(was.service, was.liveVideoId, now.liveVideoId)) return !was.liveVideoId.equals(now.liveVideoId);
        // Vaughn's id is the channel's name; elsewhere the same video is the same stream, whatever start it's given.
        if (was.service != Service.VAUGHN && !was.liveVideoId.isEmpty() && was.liveVideoId.equals(now.liveVideoId)) return false;
        return was.liveStartedAt > 0 && now.liveStartedAt > 0 && !sameStart(was.liveStartedAt, now.liveStartedAt);
    }

    /** Keeps only the newest {@code keep} (the setting was lowered). */
    static synchronized void trim(int keep) {
        JSONArray old = index();
        if (old.length() <= keep) return;
        JSONArray out = new JSONArray();
        for (int i = 0; i < keep; i++) out.put(old.opt(i));
        save(out);
    }

    static synchronized void clear() {
        clearGeneration++;
        index = null; // read again (quickly: no file) in case it couldn't be deleted
        written = null;
        named = null;
        //noinspection ResultOfMethodCallIgnored
        file().delete();
        File[] fs = details().listFiles();
        //noinspection ResultOfMethodCallIgnored
        if (fs != null) for (File f : fs) f.delete();
    }

    static long bytes() {
        long n = file().length();
        File[] fs = details().listFiles();
        if (fs != null) for (File f : fs) n += f.length();
        return n;
    }

    /**
     * The list, and only the detail files it still names. A list the file already holds isn't written again, and the
     * folder is looked through only the first time: after that, only the files the list stopped naming are deleted.
     */
    private static void save(JSONArray a) {
        String text = a.toString();
        if (!text.equals(written)) {
            if (!write(file(), out -> out.write(text), 8 << 20)) return;
            written = text;
        }
        index = a;
        unreadable = false;
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) keep.add(detail(o).getName());
        }
        if (keep.equals(named)) return;
        File[] fs;
        if (named == null) fs = details().listFiles();
        else {
            List<File> gone = new ArrayList<>();
            for (String n : named) gone.add(new File(details(), n));
            fs = gone.toArray(new File[0]);
        }
        //noinspection ResultOfMethodCallIgnored
        if (fs != null) for (File f : fs) if (!keep.contains(f.getName())) f.delete();
        named = keep;
    }

    /** What a file is to hold, written out bit by bit (a busy chat's detail is megabytes). */
    interface Text {
        void to(java.io.Writer out) throws Exception;
    }

    /** Writes beside the file, then takes its place; over {@code most} bytes (more than is read back) it's left as it was. */
    private static boolean write(File f, Text text, int most) {
        File tmp = new File(f.getPath() + ".tmp");
        boolean ok = false;
        try (FileOutputStream file = new FileOutputStream(tmp)) {
            java.io.OutputStream bytes = new java.io.BufferedOutputStream(file, 1 << 16) {
                private long n;

                @Override
                public synchronized void write(byte[] b, int off, int len) throws java.io.IOException {
                    if ((n += len) > most) throw new java.io.IOException("Too long to keep");
                    super.write(b, off, len);
                }
            };
            java.io.Writer out = new java.io.BufferedWriter(new java.io.OutputStreamWriter(bytes, StandardCharsets.UTF_8)); // hands on whole arrays only
            text.to(out);
            out.flush();
            file.getFD().sync();
            ok = true;
        } catch (Exception e) {
            // the file stays as it was
        }
        if (ok) return tmp.renameTo(f);
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
        return false;
    }

    private static JSONObject read(File f) {
        if (!f.exists()) return null;
        try {
            return new JSONObject(new String(CacheLimit.read(f, 32 << 20), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    static void export(java.io.Writer writer) throws Exception {
        export(writer, all(), e -> read(detail(e)));
    }

    /** Sessions this far apart in when their stream started are taken to be different streams. */
    private static final long SAME_STREAM_MS = 15 * 60_000L;

    /**
     * Every saved session for the JSON download, made to be analysed and added together:
     * {app, exported, notes, streams: [{stream_key, service, streamer, channel_login, channel_id, title,
     * stream_started, combined: {…}, entries: [{…, viewing_sessions, stitched, chatters_detail, emotes_detail,
     * messages_per_minute}]}]}. Entries of one broadcast (the same channel, started within 15 minutes, or the same
     * video) share a stream; "combined" adds them up. Times are ISO 8601 (UTC).
     */
    static void export(java.io.Writer writer, JSONArray all, java.util.function.Function<JSONObject, JSONObject> details) throws Exception {
        List<JSONObject> sessions = new ArrayList<>();
        for (int i = all.length() - 1; i >= 0; i--) { // oldest first
            JSONObject e = all.optJSONObject(i);
            if (e != null) sessions.add(e);
        }
        List<List<JSONObject>> groups = new ArrayList<>();
        for (JSONObject e : sessions) {
            List<JSONObject> into = null;
            for (List<JSONObject> g : groups) if (sameStream(g.get(0), e)) { into = g; break; }
            if (into == null) groups.add(into = new ArrayList<>());
            into.add(e);
        }
        JSONObject header = new JSONObject().put("app", "Sidestream").put("exported", iso(System.currentTimeMillis()))
                .put("notes", new JSONObject()
                        .put("streams", "Each broadcast once. entries: what Sidestream saved for it, oldest first (live, and past-stream replays); an entry made from several viewing sessions of the stream (stopping and starting again) lists each in viewing_sessions and has stitched: true, its counts already added up.")
                        .put("messages_per_minute", "By when messages were sent (UTC minute). Live sessions and replays of the same minutes overlap: combined takes the larger count for each minute.")
                        .put("combined", "Counts added up over the entries. chatters: different names across all of them. messages: from the per-minute counts when every session has them, else the sessions' totals added. Emote uses, support and moderation are added as they are."));
        String prefix = header.toString();
        writer.write(prefix, 0, prefix.length() - 1);
        writer.write(",\"streams\":[");
        for (int i = 0; i < groups.size(); i++) {
            if (i != 0) writer.write(",");
            writer.write(stream(groups.get(i), details).toString());
        }
        writer.write("]}");
    }

    private static String channel(JSONObject e) {
        return J.first(J.str(e, "channelLogin"), J.str(e, "channelId"), J.str(e, "streamer")).toLowerCase(java.util.Locale.ROOT);
    }

    private static boolean sameStream(JSONObject a, JSONObject b) {
        if (!J.str(a, "service").equals(J.str(b, "service")) || !channel(a).equals(channel(b))) return false;
        String va = J.str(a, "videoId"), vb = J.str(b, "videoId");
        if (!va.isEmpty() && !vb.isEmpty() && a.optBoolean("live") == b.optBoolean("live")
                && (!a.optBoolean("live") || Service.TWITCH.label.equals(J.str(a, "service"))
                || Service.YOUTUBE.label.equals(J.str(a, "service")))) return va.equals(vb);
        return sameStart(a.optLong("streamStart"), b.optLong("streamStart"));
    }

    /** One broadcast: what it was, its sessions, and them added together. */
    private static JSONObject stream(List<JSONObject> g, java.util.function.Function<JSONObject, JSONObject> details) throws org.json.JSONException {
        JSONObject first = g.get(0);
        long start = 0;
        for (JSONObject e : g) if (e.optLong("streamStart") > 0) start = start == 0 ? e.optLong("streamStart") : Math.min(start, e.optLong("streamStart"));
        JSONObject x = new JSONObject()
                .put("stream_key", J.str(first, "service").toLowerCase(java.util.Locale.ROOT) + ":" + channel(first) + ":" + (start > 0 ? iso(start) : J.str(first, "videoId")))
                .put("service", J.str(first, "service")).put("streamer", J.str(first, "streamer"))
                .put("channel_login", J.str(first, "channelLogin")).put("channel_id", J.str(first, "channelId"))
                .put("title", J.str(g.get(g.size() - 1), "title")).put("stream_started", iso(start));
        JSONArray out = new JSONArray();
        // Added together as they're read.
        Map<String, Long> who = new HashMap<>();
        long topCount = 0;
        String topName = null;
        Map<String, java.util.Set<String>> roles = new HashMap<>();
        Map<String, Long> emotes = new HashMap<>();
        java.util.TreeMap<Long, Long> minutes = new java.util.TreeMap<>();
        long messages = 0, counted = 0, viewers = 0, views = 0, length = 0;
        boolean everyMinute = true, everyDetail = true;
        JSONObject sums = new JSONObject();
        List<long[]> spans = new ArrayList<>();
        for (JSONObject e : g) {
            JSONObject s = session(e);
            JSONObject d = details.apply(e);
            JSONObject data = e.optJSONObject("data");
            messages += data == null ? 0 : data.optLong("messages");
            counted += e.optLong("counted");
            viewers = Math.max(viewers, e.optLong("viewers"));
            views = Math.max(views, e.optLong("views"));
            length = Math.max(length, e.optLong("streamLength"));
            if (data != null) {
                if (data.has("moderation")) add(sums, "moderation", data.optJSONObject("moderation"));
                if (data.has("support")) add(sums, "support", data.optJSONObject("support"));
            }
            // What it saw: each viewing session's times live, or the replay's own send times.
            JSONArray vs = e.optJSONArray("sessions");
            if (vs == null) vs = new JSONArray().put(new JSONObject().put("start", e.optLong("sessionStart")).put("end", e.optLong("sessionEnd"))
                    .put("spanFrom", e.optLong("spanFrom")).put("spanTo", e.optLong("spanTo")));
            for (int i = 0; i < vs.length(); i++) {
                JSONObject o = vs.optJSONObject(i);
                if (o == null) continue;
                if (o.optLong("spanFrom") > 0) { // each part it watched, not what it jumped over
                    for (long[] p : ChatStats.Watched.of(o)) if (p[1] >= p[0]) spans.add(p);
                } else if (e.optBoolean("live") && o.optLong("start") > 0 && o.optLong("end") >= o.optLong("start"))
                    spans.add(new long[]{o.optLong("start"), o.optLong("end")});
            }
            if (d == null) {
                everyDetail = false;
                everyMinute = false;
            } else {
                JSONObject c = d.optJSONObject("chatters");
                JSONObject cd = new JSONObject();
                for (java.util.Iterator<String> it = c == null ? null : c.keys(); it != null && it.hasNext(); ) {
                    String name = it.next();
                    JSONObject w = c.optJSONObject(name);
                    if (w == null) continue;
                    String k = name.toLowerCase(java.util.Locale.ROOT);
                    long total = who.getOrDefault(k, 0L) + w.optLong("messages");
                    who.put(k, total);
                    if (total > topCount) {
                        topCount = total;
                        topName = name;
                    }
                    JSONArray r = w.optJSONArray("roles");
                    for (int i = 0; r != null && i < r.length(); i++) {
                        java.util.Set<String> set = roles.get(r.optString(i));
                        if (set == null) roles.put(r.optString(i), set = new java.util.HashSet<>());
                        set.add(k);
                    }
                    cd.put(name, w);
                }
                s.put("chatters_detail", cd);
                JSONObject em = d.optJSONObject("emotes");
                if (em != null) {
                    for (java.util.Iterator<String> it = em.keys(); it.hasNext(); ) {
                        String k = it.next();
                        emotes.put(k, emotes.getOrDefault(k, 0L) + em.optLong(k));
                    }
                    s.put("emotes_detail", em);
                }
                JSONObject mi = d.optJSONObject("minutes");
                JSONArray list = new JSONArray();
                if (mi == null || mi.length() == 0) everyMinute = false;
                else {
                    java.util.TreeMap<Long, Long> sorted = new java.util.TreeMap<>();
                    for (java.util.Iterator<String> it = mi.keys(); it.hasNext(); ) {
                        String k = it.next();
                        sorted.put(J.parseLong(k), mi.optLong(k));
                    }
                    for (Map.Entry<Long, Long> m : sorted.entrySet()) {
                        list.put(new JSONObject().put("minute", iso(m.getKey() * 60_000)).put("messages", m.getValue()));
                        minutes.put(m.getKey(), Math.max(minutes.getOrDefault(m.getKey(), 0L), m.getValue()));
                    }
                }
                s.put("messages_per_minute", list);
            }
            out.put(s);
        }
        int viewings = 0;
        for (JSONObject e : g) viewings += Math.max(1, e.optJSONArray("sessions") == null ? 0 : e.optJSONArray("sessions").length());
        JSONObject c = new JSONObject().put("saved_entries", g.size()).put("viewing_sessions", viewings).put("counted_seconds", counted / 1000);
        if (length > 0) c.put("stream_length_seconds", length / 1000);
        c.put("covered", covered(spans));
        if (viewers > 0) c.put("most_viewers", viewers);
        if (views > 0) c.put("views", views);
        long perMinute = 0, peak = 0;
        for (long n : minutes.values()) {
            perMinute += n;
            peak = Math.max(peak, n);
        }
        c.put("messages", everyMinute ? perMinute : messages);
        c.put("chatters", everyDetail ? who.size() : JSONObject.NULL);
        if (!minutes.isEmpty()) c.put("peak_messages_per_minute", peak);
        c.put("top_chatter", topName == null ? JSONObject.NULL : new JSONObject().put("name", topName).put("messages", topCount));
        String topE = null;
        long topEn = 0, uses = 0;
        for (Map.Entry<String, Long> e : emotes.entrySet()) {
            uses += e.getValue();
            if (e.getValue() > topEn) { topEn = e.getValue(); topE = e.getKey(); }
        }
        c.put("emote_uses", uses).put("top_emote", topE == null ? JSONObject.NULL : new JSONObject().put("name", topE).put("uses", topEn));
        if (!roles.isEmpty()) {
            JSONObject r = new JSONObject();
            for (Map.Entry<String, java.util.Set<String>> e : roles.entrySet()) r.put(e.getKey(), e.getValue().size());
            c.put("chatters_with_role", r);
        }
        for (java.util.Iterator<String> it = sums.keys(); it.hasNext(); ) {
            String k = it.next();
            c.put(k, sums.get(k));
        }
        JSONArray pm = new JSONArray();
        for (Map.Entry<Long, Long> m : minutes.entrySet()) pm.put(new JSONObject().put("minute", iso(m.getKey() * 60_000)).put("messages", m.getValue()));
        c.put("messages_per_minute", pm);
        return x.put("combined", c).put("entries", out);
    }

    /** One viewing session's own fields. */
    private static JSONObject session(JSONObject e) throws org.json.JSONException {
        JSONObject x = new JSONObject().put("id", e.optLong("id")).put("live", e.optBoolean("live"))
                .put("title", J.str(e, "title")).put("url", J.str(e, "url")).put("video_id", J.str(e, "videoId"))
                .put("session_started", iso(e.optLong("sessionStart"))).put("session_ended", iso(e.optLong("sessionEnd", e.optLong("savedAt"))))
                .put("counted_seconds", e.optLong("counted") / 1000).put("stream_length_seconds", e.optLong("streamLength") / 1000);
        if (e.has("spanFrom")) x.put("covered_from", iso(e.optLong("spanFrom"))).put("covered_to", iso(e.optLong("spanTo")));
        // A saved entry can add up several viewing sessions of the stream (it was stitched): each one's times.
        JSONArray ss = e.optJSONArray("sessions");
        JSONArray vs = new JSONArray();
        for (int i = 0; ss != null && i < ss.length(); i++) {
            JSONObject o = ss.optJSONObject(i);
            if (o == null) continue;
            JSONObject y = new JSONObject().put("started", iso(o.optLong("start"))).put("ended", iso(o.optLong("end")))
                    .put("counted_seconds", o.optLong("counted") / 1000);
            if (o.has("spanFrom")) y.put("covered_from", iso(o.optLong("spanFrom"))).put("covered_to", iso(o.optLong("spanTo")));
            vs.put(y);
        }
        x.put("viewing_sessions", vs.length() > 0 ? vs : new JSONArray().put(new JSONObject().put("started", iso(e.optLong("sessionStart")))
                .put("ended", iso(e.optLong("sessionEnd", e.optLong("savedAt")))).put("counted_seconds", e.optLong("counted") / 1000)));
        x.put("stitched", vs.length() > 1);
        if (e.has("viewers")) x.put("viewers", e.optLong("viewers"));
        if (e.has("views")) x.put("views", e.optLong("views"));
        JSONObject d = e.optJSONObject("data");
        if (d != null) for (java.util.Iterator<String> it = d.keys(); it.hasNext(); ) {
            String k = it.next();
            x.put(k, d.get(k));
        }
        return x;
    }

    /** Adds {@code from}'s numbers (nested too) into {@code into.key}. */
    private static void add(JSONObject into, String key, JSONObject from) throws org.json.JSONException {
        if (from == null) return;
        JSONObject to = into.optJSONObject(key);
        if (to == null) into.put(key, to = new JSONObject());
        for (java.util.Iterator<String> it = from.keys(); it.hasNext(); ) {
            String k = it.next();
            Object v = from.get(k);
            if (v instanceof JSONObject) add(to, k, (JSONObject) v);
            else if (v instanceof Number) {
                double sum = to.optDouble(k, 0) + ((Number) v).doubleValue();
                if (sum == Math.rint(sum)) to.put(k, (long) sum);
                else to.put(k, Math.round(sum * 100) / 100.0);
            }
        }
    }

    /** The parts of the stream the sessions saw, overlaps joined: [{from, to}], by when (UTC). */
    private static JSONArray covered(List<long[]> spans) throws org.json.JSONException {
        java.util.Collections.sort(spans, (p, q) -> Long.compare(p[0], q[0]));
        JSONArray out = new JSONArray();
        long[] cur = null;
        for (long[] sp : spans) {
            if (cur != null && sp[0] <= cur[1] + 60_000) cur[1] = Math.max(cur[1], sp[1]);
            else {
                if (cur != null) out.put(new JSONObject().put("from", iso(cur[0])).put("to", iso(cur[1])));
                cur = new long[]{sp[0], sp[1]};
            }
        }
        if (cur != null) out.put(new JSONObject().put("from", iso(cur[0])).put("to", iso(cur[1])));
        return out;
    }

    private static Object iso(long ms) {
        return ms <= 0 ? JSONObject.NULL : Clips.iso(ms);
    }

    /** "starchess · Kick" */
    static String heading(JSONObject e) {
        return J.str(e, "streamer") + " · " + J.str(e, "service");
    }

    /** "Live · 12 Dec 2026, 18:02 · 6 h 27 min · counted over 42 min" */
    static String summary(JSONObject e) {
        StringBuilder b = new StringBuilder(I18n.t(e.optBoolean("live") ? "Live" : "Past stream"));
        long start = e.optLong("streamStart");
        if (start > 0) b.append(" · ").append(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(start)));
        long len = e.optLong("streamLength");
        if (len > 0) b.append(" · ").append(ChatStats.span(len));
        b.append(" · ").append(I18n.f("counted over %s", ChatStats.span(e.optLong("counted"))));
        JSONArray ss = e.optJSONArray("sessions");
        if (ss != null && ss.length() > 1) b.append(" · ").append(I18n.f("%d viewing sessions", ss.length()));
        return b.toString();
    }

    /** When it was saved: "12 Dec 2026, 21:40". */
    static String saved(JSONObject e) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(e.optLong("savedAt")));
    }
}

package app.rewind;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/** Sidestream's follows, places in streams, settings and saved multi-views as one JSON file. */
final class Backup {
    /** Never in a backup: sign-ins and cookies stay on the TV they were made on. */
    private static final String[] FILES = {"settings", "follows", "progress", "stats", "reminders"};

    /**
     * What a backup, and a TV answering another one, says it's from. Still the app's first name: Rewind 1.4.5 and older
     * check for exactly this, and backups saved then carry it.
     */
    static final String APP = "Rewind";

    private Backup() {
    }

    static JSONObject export(boolean withKeys) throws Exception {
        Store.flushPositions(); // the playing stream's place, kept in its own small file until then
        Stats.flush(); // and the last minute's watch time
        JSONObject o = new JSONObject();
        o.put("app", APP);
        o.put("version", BuildConfig.VERSION_NAME);
        o.put("savedAt", System.currentTimeMillis());
        for (String f : FILES) o.put(f, dump(prefs(f)));
        if (withKeys) {
            JSONObject set = keysToSend(dump(prefs("keys")));
            if (set.length() > 0) o.put("keys", set);
        }
        return o;
    }

    /**
     * The saved keys that go into a backup or to another TV: only ones actually set (an empty one would
     * wipe the other TV's key), and never the client secret, which stays on this TV as on the phone page.
     */
    static JSONObject keysToSend(JSONObject saved) throws org.json.JSONException {
        JSONObject set = new JSONObject();
        for (Iterator<String> it = saved.keys(); it.hasNext(); ) {
            String name = it.next();
            if (name.equals(Keys.TWITCH_CLIENT_SECRET)) continue;
            if (!saved.getJSONObject(name).optString("v").trim().isEmpty()) set.put(name, saved.getJSONObject(name));
        }
        return set;
    }

    /** Whether restoring it would set API keys: a blank one never does ({@link #restore}). */
    static boolean hasKeys(JSONObject o) {
        JSONObject saved = o.optJSONObject("keys");
        if (saved == null) return false;
        for (Iterator<String> it = saved.keys(); it.hasNext(); ) {
            JSONObject key = saved.optJSONObject(it.next());
            if (key != null && !key.optString("v").trim().isEmpty()) return true;
        }
        return false;
    }

    /** The backup is good, but this TV couldn't store it (full, say). */
    static final class NotSaved extends Exception {
        NotSaved(Throwable cause) {
            super(I18n.t("The backup couldn't be saved on the TV. Check its free storage."), cause);
        }
    }

    /** Replaces what's on this TV with the backup; returns how many values were restored. */
    static int restore(JSONObject o) throws Exception {
        if (!APP.equals(o.optString("app"))) throw new Exception("not a Sidestream backup");
        int n = 0;
        // Everything is read first; nothing is saved unless the whole file is good (no half-restored TV).
        Map<SharedPreferences, SharedPreferences.Editor> ready = new java.util.LinkedHashMap<>();
        java.util.List<String> files = new java.util.ArrayList<>(java.util.Arrays.asList(FILES));
        files.add("keys");
        for (String f : files) {
            JSONObject d = section(o, f);
            if (d == null) continue;
            SharedPreferences.Editor e = prefs(f).edit();
            if (!f.equals("keys")) e.clear();
            for (Iterator<String> it = d.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject v = d.getJSONObject(k);
                String type = v.getString("t");
                Object raw = v.get("v");
                // Much of the text is JSON itself, read here or by a screen later: nested too deep, it would close Sidestream each time.
                if (!valid(f, k, type, raw) || (raw instanceof String && PhoneGuard.tooDeep((String) raw))) throw new Exception("Invalid value in " + f);
                if (f.equals("stats") && Stats.retired(k)) continue;
                if (f.equals("progress")) new JSONObject((String) raw);
                if (f.equals("follows") && (k.equals("local") || k.equals("groups") || k.equals("categories"))) new JSONArray((String) raw);
                // Never replace a key on this TV with an empty one (older backups saved blanks).
                if (f.equals("keys") && v.optString("v").trim().isEmpty()) continue;
                switch (type) {
                    case "b": e.putBoolean(k, v.getBoolean("v")); break;
                    case "i": e.putInt(k, v.getInt("v")); break;
                    case "l": e.putLong(k, v.getLong("v")); break;
                    case "f": e.putFloat(k, (float) v.getDouble("v")); break;
                    case "set": {
                        JSONArray a = v.getJSONArray("v");
                        java.util.HashSet<String> s = new java.util.HashSet<>();
                        for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
                        e.putStringSet(k, s);
                        break;
                    }
                    default: e.putString(k, f.equals("follows") && k.equals("local") ? once((String) raw) : (String) raw);
                }
                n++;
            }
            ready.put(prefs(f), e);
        }
        synchronized (Store.WRITE_LOCK) {
            synchronized (Stats.class) {
                try {
                    commit(ready);
                    // They'd be laid over the restored ones. Only now: a restore that fails leaves everything as it was.
                    if (ready.containsKey(prefs("progress"))) Store.dropUnsavedPositions();
                } catch (Throwable failure) {
                    Store.invalidateCaches();
                    throw failure;
                }
                Stats.clearPending();
            }
            I18n.set(Provider.app, prefs("settings").getString("language", "auto"));
            Store.invalidateCaches();
            Store now = new Store(Provider.app);
            ImageLoader.configure(now.lowMemory());
            MemoryWatch.tell(now);
            Alerts.startFresh(); // other channels, and maybe another time between checks
            App.MAIN.post(Reminders::restored);
        }
        Workers.run(() -> { // fewer kept there, or none: what is over goes now
            SessionLog.prune();
            Crashes.prune();
        });
        return n;
    }

    /** The channels followed, each once (the first of them): one listed twice would have two rows in every list. */
    static String once(String follows) throws org.json.JSONException {
        JSONArray all = new JSONArray(follows), out = new JSONArray();
        Set<String> keys = new java.util.HashSet<>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject f = all.optJSONObject(i);
            if (f == null || keys.add((f.optString("service") + ":" + f.optString("id")).toLowerCase(java.util.Locale.ROOT))) out.put(all.get(i));
        }
        return out.toString();
    }

    /** One part of the file; null when it may be missing (keys are optional, and older backups had no stats or reminders). */
    static JSONObject section(JSONObject o, String name) throws Exception {
        if (!o.has(name) && (name.equals("keys") || name.equals("stats") || name.equals("reminders"))) return null;
        JSONObject d = o.optJSONObject(name);
        if (d == null) throw new Exception("Missing or invalid " + name);
        return d;
    }

    static void commit(Map<SharedPreferences, SharedPreferences.Editor> ready) throws Exception {
        java.util.List<SharedPreferences.Editor> undo = new java.util.ArrayList<>();
        try {
            for (Map.Entry<SharedPreferences, SharedPreferences.Editor> entry : ready.entrySet()) {
                // commit() may change memory even when the disk write fails.
                undo.add(snapshot(entry.getKey()));
                if (!entry.getValue().commit()) throw new NotSaved(null);
            }
        } catch (Throwable failure) { // out of memory too: never half of it saved
            boolean restored = true;
            for (SharedPreferences.Editor e : undo) {
                try { restored &= e.commit(); } catch (Throwable ex) { restored = false; }
            }
            if (!restored) throw new NotSaved(failure);
            throw failure;
        }
    }

    static boolean valid(String file, String key, String type, Object value) {
        String expected = "s";
        if (file.equals("settings")) {
            if (key.equals("homeHidden")) expected = "set";
            else if (key.equals("catchUpSpeed")) expected = "f";
            else if (key.equals("updateCheckedAt")) expected = "l";
            else if (Highlight.isKey(key) || key.matches("inactiveDays|importDays|keepSessions|keepCrashes|mvQuality|maxQuality|chatSize|chatBackground|liveCheckSec|chatArea|seekStep|chatStatsKeep|groupTotal|groupPerStreamer|recentLimit|continueLimit|pastCount|pastDays|pastPerService|cacheMaxMb")) expected = "i";
            else if (key.startsWith("show_") || key.startsWith(ChatMetric.PREFIX)
                    || key.matches("streamersOnly|inactiveVideos|keptEndedLive|chat|chatClear|mvFocus|mvMergeChat|mvSideBySide|liveRefreshInfo|liveCheckedInfo|liveChat|captions|lowMemory|preload|autoRecover|autoNext|hypeMap|showRemoved|highlightRemoved|chatStats|chatAvatars|streamerMentions|supportHighlight|pinnedMessages|chatStatsShown|evenVolume|clipsShown|replaysShown|skipMuted|healthShown|deviceShown|hideBots|hideHiddenReplies|chatBadges|hideEmoteOnly|showSupport|watchTogetherCard|guideHideLive|liveAlerts|updateCheck")) expected = "b";
            else if (!key.startsWith("filter_") && !NameList.isKey(key)
                    && !key.matches("mvChatSide|nameService|addService|lastMulti|hidden|followSort|startScreen|catService|liveSort|chatPosition|language|liveEnd|liveRaid|chatStatsEditor|chatStatsPosition|healthPosition|devicePosition|lineups|homeRows|recentChannels|watchLater|recentSearches|bookmarks|streamLanguage"))
                expected = type; // preserve settings from newer versions
        } else if (file.equals("stats")) {
            if (key.equals("sessions") || key.equals("remindHours")) expected = "i";
            else if (!key.startsWith("chn:") && !key.equals("remindedOn") && !key.equals("recapFor")) expected = "l";
        }
        if (file.equals("reminders")) expected = "set";
        if (!type.equals(expected)) return false;
        switch (type) {
            case "s": return value instanceof String;
            case "b": return value instanceof Boolean;
            case "i": return value instanceof Integer || value instanceof Long
                    && (Long) value == ((Long) value).intValue();
            case "l": return value instanceof Integer || value instanceof Long;
            case "f": return value instanceof Number && Float.isFinite(((Number) value).floatValue());
            case "set":
                if (!(value instanceof JSONArray)) return false;
                JSONArray a = (JSONArray) value;
                for (int i = 0; i < a.length(); i++) if (!(a.opt(i) instanceof String)) return false;
                return true;
            default: return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static SharedPreferences.Editor snapshot(SharedPreferences p) {
        SharedPreferences.Editor editor = p.edit().clear();
        for (Map.Entry<String, ?> entry : p.getAll().entrySet()) {
            String k = entry.getKey();
            Object v = entry.getValue();
            if (v instanceof Boolean) editor.putBoolean(k, (Boolean) v);
            else if (v instanceof Integer) editor.putInt(k, (Integer) v);
            else if (v instanceof Long) editor.putLong(k, (Long) v);
            else if (v instanceof Float) editor.putFloat(k, (Float) v);
            else if (v instanceof Set) editor.putStringSet(k, (Set<String>) v);
            else editor.putString(k, (String) v);
        }
        return editor;
    }

    private static SharedPreferences prefs(String name) {
        return Provider.app.getSharedPreferences(name, Context.MODE_PRIVATE);
    }

    private static JSONObject dump(SharedPreferences p) throws Exception {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, ?> e : p.getAll().entrySet()) {
            if (Stats.SAMPLE.contains(e.getKey())) continue; // this TV's traffic counter
            Object v = e.getValue();
            JSONObject x = new JSONObject();
            if (v instanceof Boolean) x.put("t", "b");
            else if (v instanceof Integer) x.put("t", "i");
            else if (v instanceof Long) x.put("t", "l");
            else if (v instanceof Float) x.put("t", "f");
            else if (v instanceof Set) {
                x.put("t", "set");
                x.put("v", new JSONArray((Set<?>) v));
                o.put(e.getKey(), x);
                continue;
            } else x.put("t", "s");
            x.put("v", v);
            o.put(e.getKey(), x);
        }
        return o;
    }
}

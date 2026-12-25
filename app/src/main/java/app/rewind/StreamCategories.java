package app.rewind;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * The category each followed channel's stream was last seen live in, by the stream's id. Twitch's list of past
 * streams doesn't say what a stream was in, but it names the stream each recording is of: a recording gets the
 * category its stream had when a check of who's live saw it. The newest {@link #MOST} are kept, and saved only when
 * a check brings something new.
 */
final class StreamCategories {
    private StreamCategories() {
    }

    static final int MOST = 300;
    private static final String PREFS = "stream_categories", KEY = "seen";
    /** Oldest first; null until first needed. */
    private static LinkedHashMap<String, String> seen;

    /**
     * Notes a stream's category in {@code map} (the newest last, at most {@code most} kept). Says whether anything
     * changed: the same category again doesn't.
     */
    static boolean note(LinkedHashMap<String, String> map, String streamId, String category, int most) {
        if (streamId == null || streamId.isEmpty() || category == null || category.isEmpty()) return false;
        if (category.equals(map.get(streamId))) return false;
        map.remove(streamId); // a stream that moved to another category counts as new
        map.put(streamId, category);
        Iterator<String> oldest = map.keySet().iterator();
        while (map.size() > most && oldest.hasNext()) {
            oldest.next();
            oldest.remove();
        }
        return true;
    }

    /** A check of who's live answered: the live ones' categories are kept, in one save, and only when one is new. */
    static synchronized void seen(List<Channel> channels) {
        boolean changed = false;
        for (Channel c : channels) if (c.live) changed |= note(map(), c.liveVideoId, c.liveCategory, MOST);
        if (changed && Provider.app != null) Provider.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, new JSONObject(map()).toString()).apply();
    }

    /** The category the stream with this id was last seen live in; "" when it wasn't seen. */
    static synchronized String of(String streamId) {
        String c = streamId == null || streamId.isEmpty() ? null : map().get(streamId);
        return c == null ? "" : c;
    }

    /** What was saved, oldest first; nothing from a text that isn't a list of them. */
    static LinkedHashMap<String, String> load(String saved) {
        return J.stringMap(saved);
    }

    private static LinkedHashMap<String, String> map() {
        if (seen == null) seen = load(Provider.app == null ? "{}" : Provider.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "{}"));
        return seen;
    }
}

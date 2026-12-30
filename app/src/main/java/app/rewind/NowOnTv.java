package app.rewind;

import android.app.Activity;

import org.json.JSONObject;

import java.util.Collections;

/** What's on the TV, for the phone page's "On your TV": every stream on the screen (several in multi-view). */
final class NowOnTv {
    private static volatile java.lang.ref.WeakReference<Activity> nowOwner = new java.lang.ref.WeakReference<>(null);
    private static volatile java.util.List<Now> nowStreams = Collections.emptyList();
    /** The screen's own telling of the list, on the main thread: {@link #json}. */
    private static volatile Runnable teller;

    /** A stream on the TV, for the phone page: one, or each of several in multi-view ({@code active}: the highlighted one). */
    static final class Now {
        final String title, channel, service, url;
        /** Its page, for the session's log: {@link #url} without the moment a recording plays at. */
        String page;
        final boolean live;
        boolean active;
        /** A recording, whose link names the moment it plays at: it is told again when it's asked for. */
        boolean moves;

        Now(String title, String channel, String service, boolean live, String url) {
            this.title = title == null ? "" : title;
            this.channel = channel == null ? "" : channel;
            this.service = service == null ? "" : service;
            this.live = live;
            this.url = page = url == null ? "" : url;
        }
    }

    /** What's on now: every stream on the screen. {@code again} tells it once more (on the main thread). */
    static void setNow(Activity owner, java.util.List<Now> streams, Runnable again) {
        teller = again;
        nowOwner = new java.lang.ref.WeakReference<>(owner);
        nowStreams = Collections.unmodifiableList(new java.util.ArrayList<>(streams));
        changed();
    }

    static void clearNow(Activity owner) {
        if (nowOwner.get() == owner) {
            teller = null;
            nowOwner = new java.lang.ref.WeakReference<>(null);
            nowStreams = Collections.emptyList();
            changed();
        }
    }

    private static volatile String lastSummary = "", lastPages = "";

    /** A change in what plays goes into the crash reports' trail, and with its link into the session's log (only when it really changed). */
    private static void changed() {
        String s = summary(), pages = Crashes.playingTagged(on());
        if (pages.equals(lastPages)) return;
        Crashes.note(s.equals(lastSummary) ? null : "Playing: " + s, "Playing: " + pages);
        lastSummary = s;
        lastPages = pages;
    }

    private static java.util.List<Now> on() {
        return nowOwner.get() != null ? nowStreams : Collections.<Now>emptyList();
    }

    /** What plays now, for crash reports: services and live or past only, no titles, channels or links. */
    static String summary() {
        return Crashes.playing(on());
    }


    /**
     * The phone page's "On your TV": the highlighted stream's title, channel, service and link at the top (as before),
     * and {@code streams}: every stream on the screen, in order, the highlighted one marked {@code active}.
     */
    static JSONObject nowJson(java.util.List<Now> streams) throws org.json.JSONException {
        Now on = null;
        for (Now n : streams) if (on == null || n.active && !on.active) on = n;
        boolean watching = on != null && !on.title.isEmpty();
        JSONObject o = new JSONObject();
        o.put("watching", watching);
        o.put("title", watching ? on.title : "");
        o.put("channel", watching ? on.channel : "");
        o.put("service", watching ? on.service : "");
        o.put("live", watching && on.live);
        o.put("url", watching ? on.url : "");
        org.json.JSONArray all = new org.json.JSONArray();
        if (watching)
            for (Now n : streams)
                if (!n.title.isEmpty()) all.put(new JSONObject().put("title", n.title).put("channel", n.channel)
                        .put("service", n.service).put("live", n.live).put("url", n.url).put("active", n == on));
        o.put("streams", all);
        return o;
    }

    /**
     * What's on now, as the phone page reads it. The list is told when the streams change, so a recording's link
     * would keep naming the moment it was at then: with one playing, its screen tells the list again first
     * ({@code onMain} runs that on the main thread and waits for it), and the link names the moment it's at now.
     */
    static JSONObject json(java.util.function.Consumer<Runnable> onMain) throws org.json.JSONException {
        Runnable again = teller;
        if (again != null && nowOwner.get() != null && moving(nowStreams)) onMain.accept(again);
        return nowJson(on());
    }

    private static boolean moving(java.util.List<Now> streams) {
        for (Now n : streams) if (n.moves) return true;
        return false;
    }

    private NowOnTv() {
    }
}

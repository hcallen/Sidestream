package app.rewind;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** The phone &amp; computer page's History & storage tab: the same choices as Settings → History & storage on the TV. */
final class WebHistory {
    private WebHistory() {
    }

    /** Does what the page asked ("do=<id>", "cache", "max=<MB>", "keepSessions=<n>", "keepCrashes=<n>", "chatStatsKeep=<n>") in the background, as the TV does; null when it's fine. */
    static String apply(String body) {
        String b = body == null ? "" : body.trim();
        if (b.equals("cache")) {
            CountDownLatch done = new CountDownLatch(1);
            CacheLimit.clearAll(done::countDown);
            await(done, 20);
            told();
            return null;
        }
        if (b.startsWith("max=")) {
            try {
                int mb = Integer.parseInt(b.substring(4));
                for (int s : CacheLimit.SIZES_MB) if (s == mb) {
                    CacheLimit.setMaxMb(mb);
                    CacheLimit.size(); // waits for the trim: the page that answers has the new size
                }
            } catch (NumberFormatException ignored) {
            }
            told();
            return null;
        }
        if (set(new Store(Provider.app), b)) {
            told();
            return null;
        }
        if (b.startsWith("do=")) {
            String id = b.substring(3);
            clear(HistoryActions.find(new Store(Provider.app), id), WebHistory::told);
            return null;
        }
        return "Bad request";
    }

    /** The screen in front may show what was changed here. */
    static void told() {
        PhoneLink.onMainWait(() -> Screens.tell(App.current()), 5);
    }

    /** A setting on that page ("name=value"); false when it's none of them, or not one of its choices. */
    static boolean set(Store store, String b) {
        for (int n : ChatStatsHistory.KEEP) if (b.equals("chatStatsKeep=" + n)) {
            store.setChatStatsKeep(n);
            ChatStatsHistory.settle();
            return true;
        }
        for (int n : SessionLog.KEEP) {
            if (b.equals("keepSessions=" + n)) store.setKeepSessions(n);
            else if (b.equals("keepCrashes=" + n)) store.setKeepCrashes(n);
            else continue;
            SessionLog.prune(); // now: the answer tells the size of what stays
            Crashes.prune();
            return true;
        }
        return false;
    }

    /** Clears it when there's anything to clear, then {@code changed}: the screen in front may still show it. */
    static void clear(HistoryActions.Item it, Runnable changed) {
        if (it == null || !it.any) return;
        it.run.run();
        changed.run();
    }

    private static void await(CountDownLatch l, int seconds) {
        try {
            l.await(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static String pageHtml() {
        Store store = new Store(Provider.app);
        StringBuilder b = new StringBuilder();
        String group = "";
        for (HistoryActions.Item it : HistoryActions.items(store)) {
            if (!it.group.equals(group)) {
                if (!group.isEmpty()) b.append("</div>");
                if (it.group.equals(HistoryActions.DIAGNOSTICS)) storage(b);
                b.append("<div class=grp>").append(J.escHtml(WebWords.t(it.group))).append("</div>");
                if (it.id.equals("chatstats")) b.append(savedChatStats()); // first in Stats and opened to look, as on the TV
                b.append("<div class=card>");
                group = it.group;
            }
            // How many to keep, right above deleting them, as on the TV.
            if (it.id.equals("chatstats") && ChatStatsHistory.collected(store)) pick(b, "chatStatsKeep", "chatStatsKeep", ChatStatsHistory.KEEP, store.chatStatsKeep(), SessionLog::keepLabel);
            if (it.id.equals("sessionlogs")) pick(b, "keepSessions", "keepSessions", SessionLog.KEEP, store.keepSessions(), SessionLog::keepLabel);
            if (it.id.equals("crashes")) pick(b, "keepCrashes", "keepCrashes", SessionLog.KEEP, store.keepCrashes(), SessionLog::keepLabel);
            String label = WebWords.t(it.label), does = WebWords.t(it.does());
            b.append("<div class=hrow><div><b>").append(J.escHtml(label)).append("</b><p class=sub>")
                    .append(J.escHtml(it.any ? WebWords.t(it.note) : WebWords.t("Nothing to clear"))).append("</p></div>")
                    .append("<button class=ghost").append(it.any ? "" : " disabled")
                    .append(" onclick=\"histAsk('do=").append(it.id).append("','").append(WebWords.inAttribute(I18n.asked(label))).append("','").append(WebWords.inAttribute(does)).append("')\">")
                    .append(J.escHtml(does)).append("</button></div>");
        }
        return b.append("</div>").toString();
    }

    private static void storage(StringBuilder b) {
        Diagnostics.Storage storage = new Diagnostics.Storage();
        long size = storage.cache;
        b.append("<div class=grp>").append(J.escHtml(WebWords.t("Storage"))).append("</div>").append(WebPage.box("Storage dashboard", storage.rows)).append("<div class=card>")
                .append("<div class=hrow><div><b>").append(J.escHtml(WebWords.t("Clear cache"))).append(" · ").append(J.escHtml(Stats.bytes(size)))
                .append("</b><p class=sub>").append(J.escHtml(WebWords.t("Saved pictures, emotes, hype maps, and web pages. They download again when needed")))
                .append("</p></div><button class=ghost onclick=\"histAsk('cache','").append(WebWords.inAttribute(I18n.asked(WebWords.t("Clear cache")))).append("','").append(WebWords.inAttribute(WebWords.t("Clear"))).append("')\">")
                .append(J.escHtml(WebWords.t("Clear"))).append("</button></div>");
        pick(b, "max", "cacheMax", CacheLimit.SIZES_MB, CacheLimit.maxMb(), CacheLimit::label);
        b.append("</div>");
    }

    /** A setting with a few numbers to choose from; the one chosen is sent as {@code does=number}. */
    private static void pick(StringBuilder b, String does, String id, int[] steps, int now, java.util.function.IntFunction<String> name) {
        b.append("<div class=hrow><div><b>").append(J.escHtml(WebWords.t(SettingsActivity.label(id)))).append("</b>");
        String note = SettingsActivity.note(id);
        if (note != null) b.append("<p class=sub>").append(J.escHtml(WebWords.t(note))).append("</p>");
        b.append("</div><select aria-label=\"").append(J.escHtml(WebWords.t(SettingsActivity.label(id)))).append("\" onchange=\"histDo('").append(does).append("='+this.value)\">");
        for (int n : steps) b.append("<option value=").append(n).append(n == now ? " selected" : "").append('>').append(J.escHtml(name.apply(n))).append("</option>");
        b.append("</select></div>");
    }

    /** Each saved stream's chat stats, opened one at a time, with a download of them all as JSON: in the Stats group (owner, 2026-12-29). */
    static String savedChatStats() {
        org.json.JSONArray all = ChatStatsHistory.all();
        int kept = all.length();
        if (kept == 0) return "";
        StringBuilder b = new StringBuilder();
        String base = "/" + PhoneLink.KEY + "/chatstats.json";
        b.append("<details class=card id=savedAt data-k=saved><summary>").append(J.escHtml(WebWords.f("Saved chat stats (%d)", kept))).append("</summary><div class=hrow><b>")
                .append(J.escHtml(WebWords.t("Download as JSON"))).append("</b><button class=ghost onclick=\"location.href='").append(base).append("'\">")
                .append(J.escHtml(WebWords.t("Download"))).append("</button></div>");
        for (int i = 0; i < kept; i++) {
            org.json.JSONObject e = all.optJSONObject(i);
            if (e == null) continue;
            b.append("<details data-k=").append(e.optLong("id")).append("><summary>").append(J.escHtml(ChatStatsHistory.heading(e))).append(" — ").append(J.escHtml(J.str(e, "title")))
                    .append("</summary><p class=sub>").append(J.escHtml(ChatStatsHistory.summary(e))).append("</p>");
            org.json.JSONArray rows = e.optJSONArray("rows");
            for (int k = 0; rows != null && k < rows.length(); k++) {
                org.json.JSONObject r = rows.optJSONObject(k);
                if (r == null) continue;
                if (r.has("section")) b.append("<div class=grp>").append(J.escHtml(J.str(r, "section"))).append(" <span class=sub>")
                        .append(J.escHtml(J.str(r, "note"))).append("</span></div>");
                else if (r.has("line")) b.append("<p class=sub>").append(J.escHtml(J.str(r, "line"))).append("</p>");
                else b.append("<div class=hrow><b>").append(J.escHtml(J.str(r, "label"))).append("</b><span>").append(J.escHtml(J.str(r, "value"))).append("</span></div>");
            }
            String url = J.str(e, "url");
            b.append("<div class=hrow><span class=sub>").append(J.escHtml(WebWords.f("Saved %s", ChatStatsHistory.saved(e)))).append("</span><span>");
            if (url.startsWith("https://")) b.append("<a href=\"").append(J.escHtml(url)).append("\" target=_blank rel=noopener>").append(J.escHtml(WebWords.t("Open the stream"))).append("</a>");
            b.append("</span></div></details>");
        }
        return b.append("</details>").toString();
    }
}

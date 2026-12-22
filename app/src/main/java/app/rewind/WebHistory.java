package app.rewind;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** The phone &amp; computer page's History & storage tab: the same choices as Settings → History & storage on the TV. */
final class WebHistory {
    private WebHistory() {
    }

    /** Does what the page asked ("do=<id>", "cache", "max=<MB>") on the TV's main thread; null when it's fine. */
    static String apply(String body) {
        String b = body == null ? "" : body.trim();
        if (b.equals("cache")) {
            CountDownLatch done = new CountDownLatch(1);
            CacheLimit.clearAll(done::countDown);
            await(done, 20);
            return null;
        }
        if (b.startsWith("max=")) {
            try {
                int mb = Integer.parseInt(b.substring(4));
                for (int s : CacheLimit.SIZES_MB) if (s == mb) CacheLimit.setMaxMb(mb);
            } catch (NumberFormatException ignored) {
            }
            return null;
        }
        if (b.startsWith("do=")) {
            String id = b.substring(3);
            CountDownLatch done = new CountDownLatch(1);
            HistoryActions.Item it = HistoryActions.find(new Store(Provider.app), id);
            PhoneLink.onMain(() -> {
                try {
                    clear(it, () -> Screens.tell(App.current()));
                } finally {
                    done.countDown();
                }
            });
            await(done, 5);
            return null;
        }
        return "Bad request";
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
        boolean open = false;
        for (HistoryActions.Item it : HistoryActions.items(store)) {
            String g = it.group == null ? "" : it.group;
            if (!open || !g.equals(group)) {
                if (open) b.append("</div>");
                if (!g.isEmpty()) b.append("<div class=grp>").append(J.escHtml(I18n.t(g))).append("</div>");
                b.append("<div class=card>");
                open = true;
                group = g;
            }
            String label = I18n.t(it.label);
            b.append("<div class=hrow><div><b>").append(J.escHtml(label)).append("</b><p class=sub>")
                    .append(J.escHtml(it.any ? I18n.t(it.note) : I18n.t("Nothing to clear"))).append("</p></div>")
                    .append("<button class=ghost").append(it.any ? "" : " disabled")
                    .append(" onclick=\"histDo('do=").append(it.id).append("','").append(jsq(label)).append("')\">")
                    .append(J.escHtml(I18n.t(it.id.equals("stats") ? "Reset" : "Clear"))).append("</button></div>");
        }
        if (open) b.append("</div>");
        savedChatStats(b);
        Diagnostics.Storage storage = new Diagnostics.Storage();
        long size = storage.cache;
        b.append(WebPage.diagnostics("Storage dashboard", storage.rows, java.util.Collections.emptyMap()));
        b.append("<div class=grp>").append(J.escHtml(I18n.t("Storage"))).append("</div><div class=card>")
                .append("<div class=hrow><div><b>").append(J.escHtml(I18n.t("Clear cache"))).append(" · ").append(J.escHtml(Stats.bytes(size)))
                .append("</b><p class=sub>").append(J.escHtml(I18n.t("Saved pictures, emotes, hype maps and web pages · they download again when needed")))
                .append("</p></div><button class=ghost onclick=\"histDo('cache','").append(jsq(I18n.t("Clear cache"))).append("')\">")
                .append(J.escHtml(I18n.t("Clear"))).append("</button></div>")
                .append("<div class=hrow><div><b>").append(J.escHtml(SettingsActivity.label("cacheMax"))).append("</b><p class=sub>")
                .append(J.escHtml(SettingsActivity.note("cacheMax"))).append("</p></div><select onchange=\"histDo('max='+this.value)\">");
        for (int mb : CacheLimit.SIZES_MB) {
            b.append("<option value=").append(mb).append(mb == CacheLimit.maxMb() ? " selected" : "").append('>')
                    .append(J.escHtml(CacheLimit.label(mb))).append("</option>");
        }
        b.append("</select></div></div>");
        return b.toString();
    }

    /** Each saved stream's chat stats, opened one at a time, with downloads as JSON (all, or one). */
    private static void savedChatStats(StringBuilder b) {
        org.json.JSONArray all = ChatStatsHistory.all();
        if (all.length() == 0) return;
        String base = "/" + PhoneLink.KEY + "/chatstats.json";
        b.append("<div class=card><div class=hrow><div><b>").append(J.escHtml(I18n.t("Saved chat stats"))).append("</b><p class=sub>")
                .append(J.escHtml(I18n.streams(all.length()))).append("</p></div><button class=ghost onclick=\"location.href='").append(base).append("'\">")
                .append(J.escHtml(I18n.t("Download JSON"))).append("</button></div>");
        for (int i = 0; i < all.length(); i++) {
            org.json.JSONObject e = all.optJSONObject(i);
            if (e == null) continue;
            b.append("<details><summary>").append(J.escHtml(ChatStatsHistory.heading(e))).append(" — ").append(J.escHtml(J.str(e, "title")))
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
            b.append("<div class=hrow><span class=sub>").append(J.escHtml(I18n.f("Saved %s", ChatStatsHistory.saved(e)))).append("</span><span>");
            if (url.startsWith("https://")) b.append("<a href=\"").append(J.escHtml(url)).append("\" target=_blank rel=noopener>").append(J.escHtml(I18n.t("Open the stream"))).append("</a>");
            b.append("</span></div></details>");
        }
        b.append("</div>");
    }

    private static String jsq(String s) {
        return J.escHtml(J.escJs(s)); // a JavaScript string inside an HTML attribute: escaped for the script first, then for the page
    }

}

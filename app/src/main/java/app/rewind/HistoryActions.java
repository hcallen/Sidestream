package app.rewind;

import java.util.ArrayList;
import java.util.List;

/** Settings → History & storage's clear-up choices, shared by the TV and the phone &amp; computer page so they always match. */
final class HistoryActions {
    static final class Item {
        final String id, group, label, note;
        final boolean any;
        final Runnable run;

        Item(String id, String group, String label, String note, boolean any, Runnable run) {
            this.id = id;
            this.group = group;
            this.label = label;
            this.note = note;
            this.any = any;
            this.run = run;
        }

        /** The same row on screen (what it does when chosen aside). */
        /** What choosing it does, in one word: its button on the website, and the question's on the TV and there. */
        String does() {
            return id.equals("stats") ? "Reset" : group.equals(DIAGNOSTICS) ? "Delete" : "Clear";
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Item)) return false;
            Item i = (Item) o;
            return any == i.any && id.equals(i.id) && java.util.Objects.equals(group, i.group) && label.equals(i.label) && note.equals(i.note);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(id, group, label, note, any);
        }
    }

    private HistoryActions() {
    }

    /** The group that comes last, under Storage (owner, 2026-12-29). */
    static final String DIAGNOSTICS = "Diagnostics";
    /** Shared description for Clear cache on TV Settings and the companion website. */
    static final String CLEAR_CACHE_NOTE = "Saved images and cached web data. They download again when needed";

    /** In order, each with the heading of its group. */
    static List<Item> items(Store store) {
        return items(store, ChatStatsHistory.count());
    }

    /** Reads saved files: not on the main thread. */
    static List<Item> items(Store store, int saved) {
        List<Store.Progress> resumable = store.allContinueWatching(); // what clearing removes
        int cont = resumable.size(), later = store.watchLater().size(),
                recent = store.recentChannels().size(), searches = store.recentSearches().size();
        List<Item> out = new ArrayList<>();
        // Each with how much room it takes on the TV, so you can see what's worth clearing.
        out.add(new Item("continue", "Watch history", "Clear Continue watching",
                I18n.sentences(I18n.streams(cont) + " · " + Stats.size(store.continueBytes(resumable)), I18n.t("past streams start from the beginning again")), cont > 0, store::clearContinueWatching));
        out.add(new Item("recent", "Watch history", "Clear Recently watched", I18n.channels(recent) + " · " + Stats.size(store.recentBytes()), recent > 0, store::clearRecentChannels));
        out.add(new Item("watchlater", "Watch history", "Clear Watch later", I18n.streams(later) + " · " + Stats.size(store.watchLaterBytes()), later > 0, store::clearWatchLater));
        out.add(new Item("searches", "Watch history", "Clear recent searches", I18n.searches(searches) + " · " + Stats.size(store.searchesBytes()), searches > 0, store::clearSearches));
        out.add(new Item("all", "Watch history", "Clear all watch history",
                I18n.sentences(Stats.size(store.historyBytes()), I18n.t("Clears Continue watching plus all resume points and watched history")), true, () -> {
            store.clearWatchHistory();
            store.clearRecentChannels();
        }));
        out.add(new Item("chatstats", "Stats", "Clear saved chat stats", I18n.streams(saved) + " · " + Stats.size(ChatStatsHistory.bytes()),
                saved > 0, ChatStatsHistory::clear));
        out.add(new Item("stats", "Stats", "Reset stats", I18n.sentences(Stats.size(Stats.storedBytes()), I18n.t("Resets all watch time and viewing stats")), true, Stats::reset));
        long logs = Crashes.bytes(SessionLog.PREFIX), crashes = Crashes.bytes(Crashes.PREFIX);
        out.add(new Item("sessionlogs", DIAGNOSTICS, "Delete session logs", Stats.size(logs), logs > 0, SessionLog::clear));
        out.add(new Item("crashes", DIAGNOSTICS, "Delete crash reports", Stats.size(crashes), crashes > 0, Crashes::clear));
        return out;
    }

    static Item find(Store store, String id) {
        for (Item i : items(store)) if (i.id.equals(id)) return i;
        return null;
    }
}

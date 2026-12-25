package app.rewind;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/**
 * The player's Chat menu, one for every player and service: Chat shown or hidden, then a "Chat options" sub-menu
 * (position, width, text size, filters), chat stats and chat on your phone. Back from each sub-menu returns to the
 * menu it came from, on the row it came from. With chats merged in multi-view, the Chat options are the merged chat's,
 * for every stream at once ({@link #merged}): each stream's own Chat menu keeps only what is its own.
 */
final class ChatMenu {
    private final StreamView v;

    ChatMenu(StreamView v) {
        this.v = v;
    }

    /** The "💬  Chat" row of the live or past options menu. */
    Sheet.Row row(boolean live) {
        return new Sheet.Row("💬  Chat", "Manage chat settings", () -> show(live), false);
    }

    void show(boolean live) {
        Sheet.show(v.a, live ? "Live chat" : "Chat replay", rows -> {
            if (live) liveRows(rows);
            else replayRows(rows);
        }).onBack(() -> v.reopenMenu("💬  Chat"));
    }

    /** The merged chat's options, for every stream in it ({@code all}); back returns to {@code back}. */
    static void merged(List<StreamView> all, Runnable back) {
        if (all.isEmpty()) return;
        all.get(0).chatMenu.options(all.get(0).video() == null, all, back);
    }

    private void options(boolean live) {
        List<StreamView> one = new ArrayList<>();
        one.add(v);
        options(live, one, back(live, false, "⚙"));
    }

    /** Chat options for {@code all} (this stream alone, or every stream in the merged chat). */
    private void options(boolean live, List<StreamView> all, Runnable onBack) {
        boolean several = all.size() > 1;
        Runnable again = () -> options(live, all, onBack);
        // Place, width, background and text size are only saved here: the player follows them (MultiView.placeChat), whoever changed them.
        Sheet.show(v.a, several ? "Merged chat options" : "Chat options", rows -> {
            rows.add(new Sheet.Row("📍  Chat position", ChatLayout.label(ChatLayout.menuPlace(v.store)), () -> Ui.choiceSheet(v.a, "Chat position",
                    ChatLayout.menuLabels(), ChatLayout.menuIcons(), ChatLayout.menuIndex(v.store), i -> ChatLayout.menuSet(v.store, i), back(again, "📍")), false));
            rows.add(new Sheet.Row("↔  Chat width", ChatLayout.sizeLabel(v.store.chatArea()), () -> Ui.choiceSheet(v.a, "Chat width",
                    ChatLayout.sizeLabels(), ChatLayout.sizeIcons(), v.store.chatArea(), v.store::setChatArea, back(again, "↔")), false));
            if (ChatLayout.overVideo(v.store)) rows.add(choiceRow("🎨", "Chat background", Options.CHAT_BACKGROUNDS, Options::chatBackgroundName,
                    v.store.chatBackground(), v.store::setChatBackground, again));
            if (several || live || v.ownReplayPanel()) lookRows(rows, all, again);
            else { // a page's own chat replay (YouTube): only its badges, profile pictures and support
                rows.add(badgesRow(all));
                if (v.hasAvatars()) rows.add(avatarsRow(all));
                supportRow(rows, all);
            }
        }).onBack(onBack);
    }

    /** Back to the options sheet {@code again} reopens, on a row. */
    private Runnable back(Runnable again, String rowStart) {
        return () -> {
            again.run();
            Sheet s = Sheet.current(v.a);
            if (s != null) s.focusRow(rowStart);
        };
    }

    /** Back to the Chat menu, or to Chat options, on a row. */
    private Runnable back(boolean live, boolean toOptions, String rowStart) {
        return () -> {
            if (toOptions) options(live);
            else show(live);
            Sheet s = Sheet.current(v.a);
            if (s != null) s.focusRow(rowStart);
        };
    }

    /** Lays each stream's chat out again (live or replay, whichever it is). */
    static void apply(List<StreamView> all) {
        for (StreamView s : all) {
            if (s.video() == null) s.applyLiveChat();
            else s.applyReplayChat();
        }
    }

    private static void refresh(List<StreamView> all) {
        for (StreamView s : all) s.refreshChatFilters();
    }

    private void liveRows(List<Sheet.Row> rows) {
        Channel c = v.channel();
        LiveChat lc = v.liveChatView();
        if (c.live) rows.add(new Sheet.Row("💬  Live chat", v.chatWanted(true) ? "Shown" : "Hidden", () -> v.toggleChat(true), true));
        if (c.live && lc != null && !v.merging()) rows.add(optionsRow(true)); // merged: under All streams
        ChatStats stats = v.chatStatsView();
        if (lc != null && stats != null && c.live && c.service.liveChat())
            rows.add(stats.row(c.service, false, back(true, false, "📈"), () -> stats.live(c)));
        rows.add(new Sheet.Row("📱  Chat on your phone", "A QR code to open the channel and chat there",
                () -> Sheet.qr(v.a, "Chat on your phone", c.name, SiteLinks.link(c), back(true, false, "📱")), false));
    }

    private void replayRows(List<Sheet.Row> rows) {
        if (!v.replayChatHere()) return;
        rows.add(new Sheet.Row("💬  Chat replay", v.chatWanted(false) ? "Shown" : "Hidden", v::toggleReplayChat, true));
        if (!v.merging()) rows.add(optionsRow(false)); // merged: under All streams
        ChatStats stats = v.chatStatsView();
        Video video = v.video();
        if (stats != null && video != null)
            rows.add(stats.row(video.service, true, back(false, false, "📈"), () -> stats.past(video, v.replayChatSource())));
    }

    private Sheet.Row optionsRow(boolean live) {
        boolean filters = live || v.ownReplayPanel();
        return new Sheet.Row("⚙  Chat options", description(ChatLayout.overVideo(v.store),
                !filters || v.hasBadges(), filters), () -> options(live), false);
    }

    /** Merged chats always sit beside the video, with one set of filters for all streams. */
    static String mergedDescription(List<StreamView> all) {
        return description(false, hasBadges(all), true);
    }

    static String description(boolean background, boolean badges, boolean filters) {
        return Ui.join("Position & size", background ? "Background" : null, badges ? "Badges" : null, filters ? "Filters" : null);
    }

    private static boolean hasBadges(List<StreamView> all) {
        for (StreamView s : all) if (s.hasBadges()) return true;
        return false;
    }

    /**
     * Text size and what chat leaves out, for the app's own chat panels: each row where any of {@code all} can use it,
     * changing it for all of them.
     */
    /** A switch's row: its state in the words given, and OK turns it the other way for every chat shown (the menu stays). */
    private Sheet.Row switchRow(String title, boolean on, String onWord, String offWord, java.util.function.Consumer<Boolean> set, List<StreamView> all) {
        return new Sheet.Row(title, on ? onWord : offWord, () -> {
            set.accept(!on);
            refresh(all);
        }, true);
    }

    private void lookRows(List<Sheet.Row> rows, List<StreamView> all, Runnable again) {
        rows.add(textSizeRow(again));
        rows.add(switchRow("😀  Emote-only messages", !v.store.hideEmoteOnly(), "Shown", "Hidden", on -> v.store.setHideEmoteOnly(!on), all));
        rows.add(switchRow("🤖  Bots & !commands", !v.store.hideBots(), "Shown", "Hidden", on -> v.store.setHideBots(!on), all));
        supportRow(rows, all);
        boolean removals = false, avatars = false;
        for (StreamView s : all) {
            Channel c = s.channel();
            removals |= s.video() == null && s.liveChatView() != null && c != null && c.service == Service.TWITCH;
            avatars |= s.hasAvatars();
        }
        if (removals) rows.add(switchRow("🛡  Messages moderators remove", v.store.showRemoved(), "Shown", "Hidden", v.store::setShowRemoved, all));
        if (removals && v.store.showRemoved()) // only while they're shown
            rows.add(switchRow("🛡  Highlight messages moderators remove", v.store.highlightRemoved(), "On", "Off", v.store::setHighlightRemoved, all));
        if (hasBadges(all)) rows.add(badgesRow(all));
        if (avatars) rows.add(avatarsRow(all));
        rows.add(switchRow("📣  Highlight streamer mentions", v.store.streamerMentions(), "On", "Off", v.store::setStreamerMentions, all));
    }

    /** Support in chat, where any of {@code all} shows it. */
    private static void supportRow(List<Sheet.Row> rows, List<StreamView> all) {
        for (StreamView s : all) {
            Video video = s.video();
            Channel c = s.channel();
            if (video != null ? Support.inChat(video.service, true) : c != null && Support.inChat(c.service, false)) {
                rows.add(new Sheet.Row("💰  Support", s.store.showSupport() ? "Shown" : "Hidden", () -> {
                    s.store.setShowSupport(!s.store.showSupport());
                    refresh(all);
                }, true));
                return;
            }
        }
    }

    private Sheet.Row avatarsRow(List<StreamView> all) {
        return new Sheet.Row("👤  Profile pictures", v.store.chatAvatars() ? "Shown" : "Hidden", () -> {
            v.store.setChatAvatars(!v.store.chatAvatars());
            refresh(all);
            apply(all);
        }, true);
    }

    private Sheet.Row badgesRow(List<StreamView> all) {
        return new Sheet.Row("🏷  Chat badges", v.store.chatBadges() ? "Shown" : "Hidden", () -> {
            v.store.setChatBadges(!v.store.chatBadges());
            refresh(all);
            apply(all);
        }, true);
    }

    private Sheet.Row textSizeRow(Runnable again) {
        return choiceRow("🔠", "Chat text size", Options.CHAT_SIZES, Options::chatSizeName, v.store.chatSize(), v.store::setChatSize, again);
    }

    /** A row that picks one of {@code values} from a list, and comes back to itself in the options {@code again} reopens. */
    private Sheet.Row choiceRow(String icon, String title, int[] values, IntFunction<String> name, int now, IntConsumer pick, Runnable again) {
        return new Sheet.Row(icon + "  " + title, name.apply(now), () -> Ui.choiceSheet(v.a, title,
                SettingsActivity.names(values, name), SettingsActivity.at(values, now), i -> pick.accept(values[i]), back(again, icon)), false);
    }
}

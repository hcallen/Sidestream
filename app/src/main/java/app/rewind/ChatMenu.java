package app.rewind;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/**
 * The player's Chat menu, one for every player and service: Chat shown or hidden, then a "Chat options" sub-menu
 * (position, width, text size, filters), chat stats, hidden chatters and chat on your phone. Back from each sub-menu returns to the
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
            if (several || live || v.ownReplayPanel()) {
                lookRows(rows, all, again);
                if (several) mergedHiddenChattersRow(rows, all, again);
            } else { // a page's own chat replay (YouTube): only its badges, profile pictures and support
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
        if (hidesChatters()) rows.add(hiddenChattersRow(true));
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
        rows.add(hiddenChattersRow(false));
    }

    /** Whether this stream has a chat that hidden chatters are kept out of: a live one, or a past stream's replay shown here. */
    private boolean hidesChatters() {
        return v.video() == null ? v.channel().live && v.channel().service.liveChat() : v.replayChatHere();
    }

    /** "Hidden chatters": how many usernames are hidden in this stream's service, and the pop-up that hides one more. */
    private Sheet.Row hiddenChattersRow(boolean live) {
        java.util.Set<Service> own = java.util.Collections.singleton(v.service());
        return hiddenChattersRow(v.store, own, () -> hiddenChatters(own, back(live, false, "🙈")));
    }

    /** The row itself, for one chat's service or for all those in a merged chat: how many usernames are hidden in them. */
    static Sheet.Row hiddenChattersRow(Store store, java.util.Collection<Service> services, Runnable open) {
        int hidden = 0;
        for (Service s : services) hidden += store.hiddenChatters(s).size();
        return new Sheet.Row("🙈  Hidden chatters", hidden == 0 ? I18n.t("Hide a username's messages") : I18n.f("%d hidden", hidden), open, false);
    }

    /**
     * The merged chat's hidden chatters (owner, 2026-12-25: its options had none), for every service in it: lists are
     * kept by service, so the one pop-up says under the box which chat each name is hidden in. No row when none of
     * the streams has a chat.
     */
    private void mergedHiddenChattersRow(List<Sheet.Row> rows, List<StreamView> all, Runnable again) {
        java.util.Set<Service> services = java.util.EnumSet.noneOf(Service.class);
        for (StreamView s : all) if (s.chatMenu.hidesChatters()) services.add(s.service());
        if (!services.isEmpty()) rows.add(hiddenChattersRow(v.store, services, () -> hiddenChatters(services, back(again, "🙈"))));
    }

    /**
     * A box to type a username in and hide it in a chat's service (the keyboard's Done hides it, as OK on the row
     * under the box does); under it every name hidden there, each shown again with OK. Lines already in chat follow
     * at once ({@link MultiView#chatFilterKey}). A merged chat of several {@code services} has a row for each under
     * the box, so the keyboard's Done goes to those rows, and the name stays in the box until it is hidden in all of them.
     */
    private void hiddenChatters(java.util.Collection<Service> services, Runnable onBack) {
        String[] typed = {""};
        Sheet[] sheet = {null};
        boolean[] clearing = {false};
        java.util.function.BiConsumer<String, Boolean> changed = (name, hidden) -> {
            Ui.saysHidden(v.a, name, hidden);
            if (!hidden || !hiddenInAll(v.store, services, name)) return;
            clearing[0] = true; // the rows are drawn again once, by whoever hid the name
            sheet[0].searchBox().setText("");
            clearing[0] = false;
            sheet[0].focusSearch(); // ready for the next name, and off the names a second OK would show again
        };
        sheet[0] = Sheet.show(v.a, "Hidden chatters", rows -> hiddenChatterRows(rows, v.store, services, typed[0], changed)).entry("Username", text -> {
            typed[0] = text;
            if (!clearing[0] && sheet[0] != null) sheet[0].refresh();
        }, () -> {
            if (services.size() > 1) sheet[0].focusRow("🙈"); // which chat: the rows under the box say
            else if (hideTyped(v.store, services.iterator().next(), typed[0], changed)) sheet[0].refresh();
        }).onBack(onBack);
        sheet[0].focusSearch(); // it opens on the box: OK on a name underneath would show that chatter again
    }

    /** Hides the name {@code typed} in {@code service}'s chat and tells {@code changed} it, as saved; false: nothing typed, or hidden already. */
    static boolean hideTyped(Store store, Service service, String typed, java.util.function.BiConsumer<String, Boolean> changed) {
        String hidden = store.setChatterHidden(service, typed, true);
        if (hidden != null) changed.accept(hidden, true);
        return hidden != null;
    }

    /** Whether {@code name} (as saved) is hidden in every one of {@code services}: nothing is left to hide it in. */
    static boolean hiddenInAll(Store store, java.util.Collection<Service> services, String name) {
        for (Service s : services) if (!store.hiddenChatters(s).contains(name)) return false;
        return true;
    }

    /**
     * The Hidden chatters pop-up's rows, for one chat's service or every service of a merged chat: the name
     * {@code typed}, to hide in each service's chat where it isn't hidden yet (the row says which chat); whether
     * what answers or mentions hidden chatters goes too; then every name hidden there, shown again with OK
     * (with several services, each says whose list it is on). {@code changed} is told each name hidden or shown.
     */
    static void hiddenChatterRows(List<Sheet.Row> rows, Store store, java.util.Collection<Service> services, String typed, java.util.function.BiConsumer<String, Boolean> changed) {
        String fresh = Store.chatterName(typed);
        for (Service service : services) {
            if (!fresh.isEmpty() && !store.hiddenChatters(service).contains(fresh))
                rows.add(new Sheet.Row(I18n.f("🙈  Hide \"%s\"", fresh), I18n.f("Their messages never show in %s chat", service.label),
                        () -> hideTyped(store, service, typed, changed), true));
        }
        // Above the names, as in Settings: whether what answers or mentions them goes too.
        boolean hides = store.hideHiddenReplies();
        rows.add(new Sheet.Row("💬  Replies and mentions of hidden chatters", hides ? "Hidden" : "Shown", () -> store.setHideHiddenReplies(!hides), true));
        // One alphabetical list (owner, 2026-12-25): a name hidden in two of the chats has its rows together.
        java.util.Map<String, List<Service>> names = new java.util.TreeMap<>();
        for (Service service : services)
            for (String hidden : store.hiddenChatters(service)) names.computeIfAbsent(hidden, n -> new ArrayList<>()).add(service);
        for (java.util.Map.Entry<String, List<Service>> name : names.entrySet())
            for (Service service : name.getValue()) {
                String hidden = name.getKey();
                rows.add(new Sheet.Row("👁  " + hidden, services.size() > 1 ? Ui.dots(service.label, I18n.t("Show again")) : "Show again", () -> {
                    if (store.setChatterHidden(service, hidden, false) != null) changed.accept(hidden, false);
                }, true));
            }
        if (names.isEmpty() && fresh.isEmpty())
            rows.add(new Sheet.Row("🙈  No hidden chatters", "Type a username above to hide their messages", () -> {
            }, true));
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
        if (removals) rows.add(choiceRow("🛡", "Messages moderators remove", Options.REMOVED, Options::removedName,
                v.store.removedMessages(), v.store::setRemovedMessages, again));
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

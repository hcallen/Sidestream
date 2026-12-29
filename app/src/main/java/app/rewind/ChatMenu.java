package app.rewind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/**
 * The player's Chat menu, one for every player and service: Chat shown or hidden, then a "Chat options" sub-menu
 * (position, width, text size, highlights, filters), chat stats, hidden chatters and chat on your phone. Back from each sub-menu returns to the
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
        options(live, only(), back(live, false, "⚙"));
    }

    /** This stream alone, where a menu takes the streams it is for. */
    private List<StreamView> only() {
        List<StreamView> one = new ArrayList<>();
        one.add(v);
        return one;
    }

    private static final String HIGHLIGHTS = "🖍  Highlights";

    /**
     * "Highlights", a sub-menu like Chat stats: the boxes chat draws around messages that stand out (the pinned one,
     * @mentions of the streamer, what moderators removed, the words on the viewer's list), a row each, saying how it is
     * set. Each opens a menu of its own ({@link #highlight}; owner, 2026-12-28). Only those a chat of {@code all} can have.
     */
    private Sheet.Row highlightsRow(List<StreamView> all, Runnable onBack) {
        List<String> names = new ArrayList<>();
        for (Highlight h : Highlight.values()) if (offered(h, all)) names.add(h.brief); // one word each: the row's one line
        return new Sheet.Row(HIGHLIGHTS, Ui.join(names.toArray(new String[0])), () -> highlights(all, onBack), false);
    }

    private void highlights(List<StreamView> all, Runnable onBack) {
        Runnable again = () -> highlights(all, onBack);
        Sheet.show(v.a, "Highlights", rows -> {
            for (Highlight h : Highlight.values())
                if (offered(h, all)) rows.add(new Sheet.Row(h.row(), h.state(v.store, chatServices(all)), () -> highlight(h, all, back(again, h.symbol)), false));
        }).onBack(onBack);
    }

    /** One highlight's menu: its switch (for the words, their list), and while its box is drawn the colour of it. */
    private void highlight(Highlight h, List<StreamView> all, Runnable onBack) {
        Runnable again = () -> highlight(h, all, onBack);
        Store store = v.store;
        Sheet.show(v.a, h.title, rows -> {
            switch (h) {
                case PINNED:
                    rows.add(switchRow("📌  Pinned messages", store.pinnedMessages(), "Shown", "Hidden", store::setPinnedMessages));
                    break;
                case MENTION:
                    rows.add(switchRow("📣  Highlight streamer mentions", store.streamerMentions(), "On", "Off", store::setStreamerMentions));
                    break;
                case REMOVED:
                    rows.add(choiceRow("🛡", "Messages moderators remove", Options.REMOVED, Options::removedName,
                            store.removedMessages(), store::setRemovedMessages, again));
                    break;
                default:
                    namesRow(rows, NameList.WORDS, all, again);
            }
            colorRow(rows, h, again);
        }).onBack(onBack);
    }

    /**
     * Whether a chat of {@code all} can have this highlight: a pinned message, a moderator's removal (Twitch), or a box
     * around a line, which only lines Sidestream draws can have.
     */
    private static boolean offered(Highlight h, List<StreamView> all) {
        return h == Highlight.PINNED ? pins(all) : h == Highlight.REMOVED ? removals(all) : boxes(all) && (h != Highlight.WORD || !chatServices(all).isEmpty());
    }

    /** Whether Sidestream draws the chat lines of {@code all}: merged it always does; alone, not on a site's own chat page. */
    private static boolean boxes(List<StreamView> all) {
        return all.size() > 1 || all.get(0).ownChatLines();
    }

    private static boolean anyOffered(List<StreamView> all) {
        for (Highlight h : Highlight.values()) if (offered(h, all)) return true;
        return false;
    }

    /**
     * The colour of a highlight's box: a list of the colours, a swatch before each. Always there, also while that
     * highlight is switched off (owner, 2026-12-28: "I still want to see the option for its color").
     */
    private void colorRow(List<Sheet.Row> rows, Highlight h, Runnable again) {
        String title = "🎨  " + SettingsActivity.label(h.key);
        int now = v.store.highlightColor(h);
        rows.add(new Sheet.Row(title, Highlight.colorName(now), () -> Ui.colorSheet(v.a, h, now, i -> v.store.setHighlightColor(h, Highlight.COLORS[i]), back(again, title)), false));
    }

    /** Whether any of {@code all} is a live chat that says what is pinned ({@link Service#pins}). */
    private static boolean pins(List<StreamView> all) {
        for (StreamView s : all) if (liveChatOn(s) && s.channel().service.pins()) return true;
        return false;
    }

    /** Whether any of {@code all} is a Twitch live chat: only Twitch says when a moderator removes a message. */
    private static boolean removals(List<StreamView> all) {
        for (StreamView s : all) if (liveChatOn(s) && s.channel().service == Service.TWITCH) return true;
        return false;
    }

    private static boolean liveChatOn(StreamView s) {
        return s.video() == null && s.liveChatView() != null && s.channel() != null;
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
                if (several) namesRow(rows, NameList.HIDDEN, all, again);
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

    private void liveRows(List<Sheet.Row> rows) {
        Channel c = v.channel();
        LiveChat lc = v.liveChatView();
        if (c.live) rows.add(new Sheet.Row("💬  Live chat", v.chatWanted(true) ? "Shown" : "Hidden", () -> v.toggleChat(true), true));
        if (c.live && lc != null && !v.merging()) rows.add(optionsRow(true)); // merged: under All streams
        ChatStats stats = v.chatStatsView();
        if (lc != null && stats != null && c.live && c.service.liveChat())
            rows.add(stats.row(c.service, false, back(true, false, "📈"), () -> stats.live(c)));
        namesRow(rows, NameList.HIDDEN, only(), () -> show(true));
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
        namesRow(rows, NameList.HIDDEN, only(), () -> show(false));
    }

    /** Whether this stream has a chat that hidden chatters are kept out of: a live one, or a past stream's replay shown here. */
    private boolean hasChat() {
        return v.video() == null ? v.channel().live && v.channel().service.liveChat() : v.replayChatHere();
    }

    /** The services of the chats in {@code all}: lists of names are kept by service. */
    private static java.util.Set<Service> chatServices(List<StreamView> all) {
        java.util.Set<Service> services = java.util.EnumSet.noneOf(Service.class);
        for (StreamView s : all) if (s.chatMenu.hasChat()) services.add(s.service());
        return services;
    }

    /**
     * The row of a list of names (hidden chatters, highlighted words) for one stream's chat or, merged, every service in
     * it (owner, 2026-12-25: its options had none): the one pop-up says under the box which chat each name is for. No row
     * when none of the streams has a chat. {@code again} reopens the menu the row is in, for Back.
     */
    private void namesRow(List<Sheet.Row> rows, NameList list, List<StreamView> all, Runnable again) {
        java.util.Set<Service> services = chatServices(all);
        if (!services.isEmpty()) rows.add(namesRow(v.store, list, services, () -> names(list, services, back(again, list.symbol))));
    }

    /** The row itself: how many names are on the list in {@code services}. */
    static Sheet.Row namesRow(Store store, NameList list, java.util.Collection<Service> services, Runnable open) {
        int n = list.count(store, services);
        return new Sheet.Row(list.row(), n == 0 ? I18n.t(list.invite) : I18n.f(list.count, n), open, false);
    }

    /**
     * A box to type a name in and put it on a chat service's list (the keyboard's Done adds it, as OK on the row under
     * the box does); under it every name on the list, each taken off with OK. Lines already in chat follow at once
     * ({@link MultiView#chatFilterKey}). A merged chat of several {@code services} has a row for each under the box, so
     * the keyboard's Done goes to those rows, and the name stays in the box until it is on all of their lists.
     */
    private void names(NameList list, java.util.Collection<Service> services, Runnable onBack) {
        String[] typed = {""};
        Sheet[] sheet = {null};
        boolean[] clearing = {false};
        java.util.function.BiConsumer<String, Boolean> changed = (name, on) -> {
            Ui.saysListed(v.a, list, name, on);
            if (!on || !list.without(v.store, services, name).isEmpty()) return;
            clearing[0] = true; // the rows are drawn again once, by whoever added the name
            sheet[0].searchBox().setText("");
            clearing[0] = false;
            sheet[0].focusSearch(); // ready for the next name, and off the names a second OK would take off
        };
        sheet[0] = Sheet.show(v.a, list.title, rows -> nameRows(rows, v.store, list, services, typed[0], changed)).entry(list.hint, text -> {
            typed[0] = text;
            if (!clearing[0] && sheet[0] != null) sheet[0].refresh();
        }, () -> {
            if (services.size() > 1) sheet[0].focusRow(list.symbol); // which chat: the rows under the box say
            else if (addTyped(v.store, list, services.iterator().next(), typed[0], changed)) sheet[0].refresh();
        }).onBack(onBack);
        sheet[0].focusSearch(); // it opens on the box: OK on a name underneath would take it off
    }

    /** Puts the name {@code typed} on {@code service}'s list and tells {@code changed} it, as saved; false: nothing typed, or on it already. */
    static boolean addTyped(Store store, NameList list, Service service, String typed, java.util.function.BiConsumer<String, Boolean> changed) {
        String added = store.setName(list, service, typed, true);
        if (added != null) changed.accept(added, true);
        return added != null;
    }

    /**
     * The pop-up's rows, for one chat's service or every service of a merged chat: the name {@code typed}, to add for
     * each service whose list doesn't have it yet (the row says which chat); for hidden chatters, whether what answers
     * or mentions them goes too; then every name on the list, taken off with OK (with several services, each says
     * whose list it is on). {@code changed} is told each name added or taken off.
     */
    static void nameRows(List<Sheet.Row> rows, Store store, NameList list, java.util.Collection<Service> services, String typed, java.util.function.BiConsumer<String, Boolean> changed) {
        String fresh = list.entry(typed);
        if (!fresh.isEmpty()) for (Service service : list.without(store, services, fresh))
            rows.add(new Sheet.Row(list.symbol + "  " + I18n.f(list.addThis, fresh), I18n.f(list.addsWhere, service.label),
                    () -> addTyped(store, list, service, typed, changed), true));
        if (list == NameList.HIDDEN) { // above the names, as in Settings
            boolean hides = store.hideHiddenReplies();
            rows.add(new Sheet.Row("💬  Replies and mentions of hidden chatters", hides ? "Hidden" : "Shown", () -> store.setHideHiddenReplies(!hides), true));
        }
        // One alphabetical list (owner, 2026-12-25): a name on two of the chats' lists has its rows together.
        java.util.Map<String, List<Service>> names = new java.util.TreeMap<>();
        for (Service service : services)
            for (String name : store.names(list, service)) names.computeIfAbsent(name, n -> new ArrayList<>()).add(service);
        for (java.util.Map.Entry<String, List<Service>> e : names.entrySet())
            for (Service service : e.getValue()) {
                String name = e.getKey();
                rows.add(new Sheet.Row(list.entrySymbol + "  " + name, services.size() > 1 ? Ui.dots(service.label, I18n.t(list.remove)) : list.remove, () -> {
                    if (store.setName(list, service, name, false) != null) changed.accept(name, false);
                }, true));
            }
        if (names.isEmpty() && fresh.isEmpty())
            rows.add(new Sheet.Row(list.symbol + "  " + list.none, list.noneHint, () -> {
            }, true));
    }

    private Sheet.Row optionsRow(boolean live) {
        boolean filters = live || v.ownReplayPanel();
        return new Sheet.Row("⚙  Chat options", description(ChatLayout.overVideo(v.store),
                !filters || v.hasBadges(), filters && anyOffered(Collections.singletonList(v)), filters), () -> options(live), false);
    }

    /** Merged chats always sit beside the video, with one set of filters for all streams. */
    static String mergedDescription(List<StreamView> all) {
        return description(false, hasBadges(all), true, true);
    }

    static String description(boolean background, boolean badges, boolean highlights, boolean filters) {
        return Ui.join("Position & size", background ? "Background" : null, highlights ? "Highlights" : null, badges ? "Badges" : null, filters ? "Filters" : null);
    }

    private static boolean hasBadges(List<StreamView> all) {
        for (StreamView s : all) if (s.hasBadges()) return true;
        return false;
    }

    /** A switch's row: its state in the words given, and OK turns it the other way (the menu stays). Every chat shown follows the setting by itself ({@link MultiView#chatFilterKey}). */
    private Sheet.Row switchRow(String title, boolean on, String onWord, String offWord, java.util.function.Consumer<Boolean> set) {
        return new Sheet.Row(title, on ? onWord : offWord, () -> set.accept(!on), true);
    }

    /**
     * Text size, highlights and what chat leaves out, for the app's own chat panels: each row where any of {@code all}
     * can use it, changing it for all of them. Highlights sits right under the text size (owner, 2026-12-28).
     */
    private void lookRows(List<Sheet.Row> rows, List<StreamView> all, Runnable again) {
        rows.add(textSizeRow(again));
        if (anyOffered(all)) rows.add(highlightsRow(all, back(again, HIGHLIGHTS)));
        rows.add(switchRow("😀  Emote-only messages", !v.store.hideEmoteOnly(), "Shown", "Hidden", on -> v.store.setHideEmoteOnly(!on)));
        rows.add(switchRow("🤖  Bots & !commands", !v.store.hideBots(), "Shown", "Hidden", on -> v.store.setHideBots(!on)));
        supportRow(rows, all);
        boolean avatars = false;
        for (StreamView s : all) avatars |= s.hasAvatars();
        if (hasBadges(all)) rows.add(badgesRow(all));
        if (avatars) rows.add(avatarsRow(all));
    }

    /** Support in chat, where any of {@code all} shows it. */
    private static void supportRow(List<Sheet.Row> rows, List<StreamView> all) {
        for (StreamView s : all) {
            Video video = s.video();
            Channel c = s.channel();
            if (video != null ? Support.inChat(video.service, true) : c != null && Support.inChat(c.service, false)) {
                rows.add(new Sheet.Row("💰  Support", s.store.showSupport() ? "Shown" : "Hidden", () -> s.store.setShowSupport(!s.store.showSupport()), true));
                return;
            }
        }
    }

    private Sheet.Row avatarsRow(List<StreamView> all) {
        return new Sheet.Row("👤  Profile pictures", v.store.chatAvatars() ? "Shown" : "Hidden", () -> {
            v.store.setChatAvatars(!v.store.chatAvatars());
            apply(all);
        }, true);
    }

    private Sheet.Row badgesRow(List<StreamView> all) {
        return new Sheet.Row("🏷  Chat badges", v.store.chatBadges() ? "Shown" : "Hidden", () -> {
            v.store.setChatBadges(!v.store.chatBadges());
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

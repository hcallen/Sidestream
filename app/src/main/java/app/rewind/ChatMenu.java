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
        return new Sheet.Row("💬  Chat", v.chatWanted(live) ? "On" : "Off", () -> show(live), false).opens();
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
     * "Highlights", a sub-menu like Chat stats: the outlines chat draws around messages that stand out (the pinned one,
     * @mentions of the streamer, what moderators removed, the words on the viewer's list), a row each, saying how it is
     * set. Each opens a menu of its own ({@link #highlight}; owner, 2026-12-28). Only those a chat of {@code all} can have.
     */
    private Sheet.Row highlightsRow(List<StreamView> all, Runnable onBack) {
        List<String> names = new ArrayList<>();
        for (Highlight h : Highlight.values()) if (offered(h, all)) names.add(h.brief); // one word each: the row's one line
        return new Sheet.Row(HIGHLIGHTS, Ui.join(names.toArray(new String[0])), () -> highlights(all, onBack), false).opens();
    }

    private void highlights(List<StreamView> all, Runnable onBack) {
        Runnable again = () -> highlights(all, onBack);
        Sheet.show(v.a, "Highlights", rows -> {
            for (Highlight h : Highlight.values())
                if (offered(h, all)) rows.add(new Sheet.Row(h.row(), h.state(v.store, chatServices(all)), () -> highlight(h, all, back(again, h.symbol)), false).opens().swatch(h.swatch(v.store, chatServices(all))));
        }).onBack(onBack);
    }

    /** One highlight's menu: its switch (for the words, their list), and while its outline is drawn the colour of it. */
    private void highlight(Highlight h, List<StreamView> all, Runnable onBack) {
        Runnable again = () -> highlight(h, all, onBack);
        Store store = v.store;
        Sheet.show(v.a, h.title, rows -> {
            switch (h) {
                case PINNED:
                    rows.add(switchRow("📌  Pinned messages", store.pinnedMessages(), "On", "Off", store::setPinnedMessages));
                    break;
                case MENTION:
                    rows.add(switchRow("📣  Highlight streamer mentions", store.streamerMentions(), "On", "Off", store::setStreamerMentions));
                    break;
                case SUPPORT:
                    rows.add(switchRow("💰  Highlight support", store.supportHighlight(), "On", "Off", store::setSupportHighlight));
                    break;
                case REMOVED:
                    rows.add(switchRow("🛡  Highlight removed messages", store.highlightRemoved(), "On", "Off", store::setHighlightRemoved));
                    break;
                default:
                    namesRow(rows, NameList.WORDS, all, again);
            }
            colorRow(rows, h, again);
        }).onBack(onBack);
    }

    /**
     * Whether a chat of {@code all} can have this highlight: a pinned message, a moderator's removal (Twitch), or an outline
     * around a line, which only lines Sidestream draws can have.
     */
    private boolean offered(Highlight h, List<StreamView> all) {
        return h.shown(v.store) && (h == Highlight.PINNED ? pins(all) : h == Highlight.REMOVED ? removals(all) : boxes(all) && (h != Highlight.SUPPORT || hasSupport(all)) && (h != Highlight.WORD || !chatServices(all).isEmpty()));
    }

    /** Whether Sidestream draws the chat lines of {@code all}: merged it always does; alone, not on a site's own chat page. */
    private static boolean boxes(List<StreamView> all) {
        return all.size() > 1 || all.get(0).ownChatLines();
    }

    private boolean anyOffered(List<StreamView> all) {
        for (Highlight h : Highlight.values()) if (offered(h, all)) return true;
        return false;
    }

    /**
     * The colour of a highlight's outline: a list of the colours, a swatch before each. Always there, also while that
     * highlight is switched off (owner, 2026-12-28: "I still want to see the option for its color").
     */
    private void colorRow(List<Sheet.Row> rows, Highlight h, Runnable again) {
        String title = "🎨  " + SettingsActivity.label(h.key);
        int now = v.store.highlightColor(h);
        rows.add(new Sheet.Row(title, Highlight.colorName(now), () -> Ui.colorSheet(v.a, h, now, i -> v.store.setHighlightColor(h, Highlight.COLORS[i]), back(again, title)), false).opens().swatch(now));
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
            boolean own = several || live || v.ownReplayPanel(); // else a page's own chat replay (YouTube): only what that page can do
            rows.add(Sheet.Row.heading(I18n.t("Position & size")));
            rows.add(new Sheet.Row("📍  Chat position", ChatLayout.label(ChatLayout.menuPlace(v.store)), () -> Ui.choiceSheet(v.a, "Chat position",
                    ChatLayout.menuLabels(), ChatLayout.menuIcons(), ChatLayout.menuIndex(v.store), i -> ChatLayout.menuSet(v.store, i), back(again, "📍")), false).opens());
            rows.add(new Sheet.Row("↔  Chat width", ChatLayout.sizeLabel(v.store.chatArea()), () -> Ui.choiceSheet(v.a, "Chat width",
                    ChatLayout.sizeLabels(), ChatLayout.sizeIcons(), v.store.chatArea(), v.store::setChatArea, back(again, "↔")), false).opens());
            if (own) rows.add(textSizeRow(again));
            group(rows, "Messages", messageRows(own, all, again));
            group(rows, "Appearance", appearanceRows(own, all, again));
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
        if (c.live) rows.add(new Sheet.Row("💬  Live chat", v.chatWanted(true) ? "On" : "Off", () -> v.toggleChat(true), true));
        boolean shown = c.live && v.chatWanted(true); // hidden: its options and lists have nothing to act on (owner, 2026-12-29), as in Settings
        if (shown && lc != null && !v.merging()) rows.add(optionsRow(true)); // merged: under All streams
        ChatStats stats = v.chatStatsView();
        if (lc != null && stats != null && c.live && c.service.liveChat())
            rows.add(stats.row(c.service, false, back(true, false, "📈"), () -> stats.live(c)));
        if (shown) namesRow(rows, NameList.HIDDEN, only(), () -> show(true));
        rows.add(new Sheet.Row("📱  Chat on your phone", "A QR code to open the channel and chat there",
                () -> Sheet.qr(v.a, "Chat on your phone", c.name, SiteLinks.link(c), back(true, false, "📱")), false).opens());
    }

    private void replayRows(List<Sheet.Row> rows) {
        if (!v.replayChatHere()) return;
        rows.add(new Sheet.Row("💬  Chat replay", v.chatWanted(false) ? "On" : "Off", v::toggleReplayChat, true));
        boolean shown = v.chatWanted(false); // as for live chat
        if (shown && !v.merging()) rows.add(optionsRow(false)); // merged: under All streams
        ChatStats stats = v.chatStatsView();
        Video video = v.video();
        if (stats != null && video != null)
            rows.add(stats.row(video.service, true, back(false, false, "📈"), () -> stats.past(video, v.replayChatSource())));
        if (shown) namesRow(rows, NameList.HIDDEN, only(), () -> show(false));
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
        return new Sheet.Row(list.row(), n == 0 ? I18n.t(list.invite) : I18n.f(list.count, n), open, false).opens();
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
     * or mentions them goes too; then every name on the list, taken off with OK (with several services, each has the
     * icon of the one whose list it is on, as in Settings). {@code changed} is told each name added or taken off.
     */
    static void nameRows(List<Sheet.Row> rows, Store store, NameList list, java.util.Collection<Service> services, String typed, java.util.function.BiConsumer<String, Boolean> changed) {
        String fresh = list.entry(typed);
        if (!fresh.isEmpty()) for (Service service : list.without(store, services, fresh))
            rows.add(new Sheet.Row(list.symbol + "  " + I18n.f(list.addThis, fresh), I18n.f(list.addsWhere, service.label),
                    () -> addTyped(store, list, service, typed, changed), true));
        List<NameList.Entry> names = list.all(store, services);
        if (list == NameList.HIDDEN && !names.isEmpty()) { // above the names, however many there are; with none, nothing to answer or mention
            boolean hides = store.hideHiddenReplies();
            rows.add(new Sheet.Row("💬  Hide replies and mentions of hidden chatters", hides ? "On" : "Off", () -> store.setHideHiddenReplies(!hides), true));
        }
        for (NameList.Entry e : names) {
            Sheet.Row row = new Sheet.Row(list.entrySymbol + "  " + e.name, list.remove, () -> {
                if (store.setName(list, e.service, e.name, false) != null) changed.accept(e.name, false);
            }, true);
            row.raw = true; // a name or words of the viewer's own
            rows.add(services.size() > 1 ? row.badge(e.service, false) : row);
        }
        if (names.isEmpty() && fresh.isEmpty())
            rows.add(new Sheet.Row(list.symbol + "  " + list.none, list.noneHint, () -> {
            }, true));
    }

    private Sheet.Row optionsRow(boolean live) {
        boolean own = live || v.ownReplayPanel();
        List<StreamView> only = only();
        return new Sheet.Row("⚙  Chat options", description(own && anyOffered(only), own || hasSupport(only),
                ChatLayout.overVideo(v.store) || !own || v.hasBadges() || v.hasAvatars()), () -> options(live), false).opens();
    }

    /** Merged chats always sit beside the video, with one set of options for all streams. */
    static String mergedDescription(List<StreamView> all) {
        return description(true, true, hasBadges(all) || hasAvatars(all));
    }

    /** What the options hold: their groups, by name. */
    static String description(boolean highlights, boolean messages, boolean appearance) {
        return Ui.join("Position & size", highlights ? "Highlights" : null, messages ? "Messages" : null, appearance ? "Appearance" : null);
    }

    private static boolean hasAvatars(List<StreamView> all) {
        for (StreamView s : all) if (s.hasAvatars()) return true;
        return false;
    }

    private static boolean hasBadges(List<StreamView> all) {
        for (StreamView s : all) if (s.hasBadges()) return true;
        return false;
    }

    /** A switch's row: its state in the words given, and OK turns it the other way (the menu stays). Every chat shown follows the setting by itself ({@link MultiView#chatFilterKey}). */
    private Sheet.Row switchRow(String title, boolean on, String onWord, String offWord, java.util.function.Consumer<Boolean> set) {
        return new Sheet.Row(title, on ? onWord : offWord, () -> set.accept(!on), true);
    }

    /** {@code group}'s rows under its name, the page of Settings ▶ Chat that has them too (owner, 2026-12-29); nothing when there are none. */
    private static void group(List<Sheet.Row> rows, String name, List<Sheet.Row> group) {
        if (group.isEmpty()) return;
        rows.add(Sheet.Row.heading(I18n.t(name)));
        rows.addAll(group);
    }

    /**
     * Which messages show and which stand out: each row where any of {@code all} can use it, changing it for all of
     * them. Highlights comes first, right after the text size (owner, 2026-12-28). {@code own}: Sidestream draws the chat.
     */
    private List<Sheet.Row> messageRows(boolean own, List<StreamView> all, Runnable again) {
        List<Sheet.Row> rows = new ArrayList<>();
        if (own) {
            if (anyOffered(all)) rows.add(highlightsRow(all, back(again, HIGHLIGHTS)));
            rows.add(switchRow("😀  Emote-only messages", !v.store.hideEmoteOnly(), "On", "Off", on -> v.store.setHideEmoteOnly(!on)));
            rows.add(switchRow("🤖  Bots & !commands", !v.store.hideBots(), "On", "Off", on -> v.store.setHideBots(!on)));
        }
        if (hasSupport(all)) rows.add(switchRow("💰  Support", v.store.showSupport(), "On", "Off", v.store::setShowSupport));
        if (removals(all)) rows.add(switchRow("🛡  Removed messages", v.store.showRemoved(), "On", "Off", v.store::setShowRemoved));
        if (all.size() > 1) namesRow(rows, NameList.HIDDEN, all, again); // one stream's is in its Chat menu
        return rows;
    }

    /** How the chat looks: what is behind it over the video, and what comes before the names. */
    private List<Sheet.Row> appearanceRows(boolean own, List<StreamView> all, Runnable again) {
        List<Sheet.Row> rows = new ArrayList<>();
        if (ChatLayout.overVideo(v.store)) rows.add(choiceRow("🎨", "Chat background", Options.CHAT_BACKGROUNDS, Options::chatBackgroundName,
                v.store.chatBackground(), v.store::setChatBackground, again));
        if (!own || hasBadges(all)) rows.add(badgesRow(all));
        if (hasAvatars(all)) rows.add(avatarsRow(all));
        return rows;
    }

    /** Whether any of {@code all} shows support in its chat. */
    private static boolean hasSupport(List<StreamView> all) {
        for (StreamView s : all) {
            Video video = s.video();
            Channel c = s.channel();
            if (video != null ? Support.inChat(video.service, true) : c != null && Support.inChat(c.service, false)) return true;
        }
        return false;
    }

    private Sheet.Row avatarsRow(List<StreamView> all) {
        return new Sheet.Row("👤  Profile pictures", v.store.chatAvatars() ? "On" : "Off", () -> {
            v.store.setChatAvatars(!v.store.chatAvatars());
            apply(all);
        }, true);
    }

    private Sheet.Row badgesRow(List<StreamView> all) {
        return new Sheet.Row("🏷  Chat badges", v.store.chatBadges() ? "On" : "Off", () -> {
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
                SettingsActivity.names(values, name), SettingsActivity.at(values, now), i -> pick.accept(values[i]), back(again, icon)), false).opens();
    }
}

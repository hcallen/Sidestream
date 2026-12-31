package app.rewind;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

/**
 * Which settings mean anything with the services that are shown (Settings → Services). Settings on the TV and the
 * phone & computer page both ask here, so a setting is listed on both or on neither.
 */
final class SettingGates {
    private SettingGates() {
    }

    /** With the services shown now. */
    static boolean offered(String id) {
        return offered(id, Provider::shown);
    }

    /** {@code id}: a setting's id in {@link SettingsActivity#TEXT}, "seekBar" for that group, or "add:KICK" for a service's Add channels box. */
    static boolean offered(String id, Predicate<Service> shown) {
        if (id.startsWith("add:")) {
            Service s = Service.tryOf(id.substring(4));
            return s != null && shown.test(s);
        }
        List<Service> of = services(id);
        if (of == null) return true;
        for (Service s : of) if (shown.test(s)) return true;
        return false;
    }

    /** The services a setting does something for; null: it's for all of them. */
    static List<Service> services(String id) {
        switch (id) {
            case "captions":
            case "replaysShown":
                return only(Service.YOUTUBE);
            case "chatReplay":
            case "seekBar":
                return only(Service.KICK, Service.TWITCH, Service.YOUTUBE);
            case "hypeMap":
                return only(Service.KICK, Service.YOUTUBE);
            case "clipsShown":
                return only(Service.KICK, Service.TWITCH);
            case "inactiveVideos": // the same services say when a channel last posted a video ({@link Provider#tellsLastVideo})
            case "streamersOnly": // where a channel can be videos only, and its service says so ({@link Provider#tellsStreamers})
                return only(Service.ODYSEE, Service.RUMBLE, Service.YOUTUBE);
            case "inactiveDays": // where the service says when a channel last streamed ({@link Provider#tellsLastStream})
            case "importDays":
            case "findInactive":
                return only(Service.KICK, Service.ODYSEE, Service.RUMBLE, Service.TWITCH, Service.YOUTUBE);
            case "addCategories": // where a category can be followed
                return where(Service::hasCategories);
            case "skipMuted": // only Twitch mutes parts of past streams, and says where
            case "showRemoved": // only Twitch says when a moderator removes a message
            case "highlightRemoved":
            case "removedColor":
                return only(Service.TWITCH);
            case "liveRaid": // where a raid is heard of
                return where(LiveEnd::raids);
            case Store.PINNED_MESSAGES: // where a chat says what is pinned
            case "pinnedColor":
                return where(Service::pins);
            case "chatBadges": // where the chat's lines carry badges: YouTube's only in its own chat replay ({@link #live})
                return only(Service.KICK, Service.RUMBLE, Service.TWITCH, Service.YOUTUBE);
            case "chatAvatars":
                return where(StreamView::avatarsIn);
            case "maxQuality":
                return where(Service::qualities);
            case "catchUp": // where a live stream can fall behind and catch up
                return where(Service::catchesUp);
            case "seekStep": // where there are past streams or videos
            case "autoNext":
                return where(Service::pastStreams);
            case "showSupport": // where a chat can carry support
            case "supportHighlight":
            case "supportColor":
                return where(s -> Support.inChat(s, false));
            case "liveChat": // everything about chat itself: where there is one (owner, 2026-12-29)
            case "chatPosition":
            case "chatWidth":
            case "chatSize":
            case "chatBackground":
            case "emoteOnly":
            case "bots":
            case "hiddenReplies":
            case Store.HIDE_HIDDEN_REPLIES:
            case "chatStats":
            case "chatStatsShown":
            case "chatStatsPosition":
            case "chatStatsKeep":
            case "streamerMentions": // where there is a chat to find mentions and words in
            case "mentionColor":
            case "highlightWords":
            case "wordColor":
                return where(Service::liveChat);
            default:
                return null;
        }
    }

    /**
     * Whose icons go under a setting's name (owner, 2026-12-29: icons, not the services' names): of those it is for, the
     * ones shown; null for a setting for all of them (or for none that is shown), and for a highlight's colour, whose own switch above it has them.
     */
    static List<Service> icons(String id) {
        List<Service> of = id.endsWith("Color") ? null : services(id);
        if (of == null) return null;
        List<Service> on = where(s -> of.contains(s) && Provider.shown(s));
        return on.isEmpty() ? null : on;
    }

    /** What stands before the icons where a Chat setting works in other services' live chat than chat replay. */
    static final String[] CHATS = {"Live chat", "Chat replay"};

    /**
     * The icons under a setting's name, in rows: one row without words ("") for most; for a Chat setting that a
     * service has in one kind of chat and not in the other, a row for each kind, by its name (owner, 2026-12-29: the
     * descriptions named services beside the icons). Null as {@link #icons}.
     */
    static java.util.Map<String, List<Service>> iconRows(String id) {
        List<Service> all = icons(id);
        if (all == null) return null;
        List<Service> live = live(id), replay = replay(id);
        java.util.Map<String, List<Service>> rows = new java.util.LinkedHashMap<>();
        if (replay != null) {
            List<Service> on = where(s -> all.contains(s) && live.contains(s)), past = where(s -> all.contains(s) && replay.contains(s));
            if (!on.isEmpty()) rows.put(CHATS[0], on);
            if (!past.isEmpty()) rows.put(CHATS[1], past);
        }
        if (rows.isEmpty()) rows.put("", all);
        return rows;
    }

    /** Of the services a Chat setting is for, the ones whose live chat it works in. */
    private static List<Service> live(String id) {
        return "chatBadges".equals(id) ? only(Service.KICK, Service.RUMBLE, Service.TWITCH) : services(id);
    }

    /** The services whose chat replay a Chat setting works in, for those that don't work in the replay of every service they are for; null: any other setting. */
    private static List<Service> replay(String id) {
        switch (id) {
            case "chatSize": // YouTube's replay is its own page, with its own text and nothing taken out but support and hidden chatters
            case "emoteOnly":
            case "bots":
                return only(Service.KICK, Service.TWITCH);
            case "showSupport":
                return where(s -> Support.inChat(s, true));
            case "streamerMentions": // outlines are only drawn where the chat's lines are Sidestream's own ({@link StreamView#ownChatLines})
            case "highlightWords":
                return only(Service.KICK);
            case "chatBadges":
                return only(Service.KICK, Service.TWITCH, Service.YOUTUBE);
            case "chatAvatars": // Rumble has them, and no chat replay here
                return only(Service.YOUTUBE);
            case Store.PINNED_MESSAGES: // told of live only
            case "showRemoved":
            case "highlightRemoved":
            case "supportHighlight": // a replay with support is the site's own page (Twitch's only in multi-view isn't)
                return only();
            default:
                return null;
        }
    }

    private static List<Service> only(Service... these) {
        return Arrays.asList(these);
    }

    private static List<Service> where(Predicate<Service> does) {
        List<Service> out = new ArrayList<>();
        for (Service s : Service.values()) if (does.test(s)) out.add(s);
        return out;
    }
}

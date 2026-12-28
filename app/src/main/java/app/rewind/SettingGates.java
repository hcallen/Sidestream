package app.rewind;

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
        switch (id) {
            case "captions":
            case "replaysShown":
                return shown.test(Service.YOUTUBE);
            case "chatReplay":
            case "seekBar":
                return shown.test(Service.KICK) || shown.test(Service.TWITCH) || shown.test(Service.YOUTUBE);
            case "hypeMap":
                return shown.test(Service.KICK) || shown.test(Service.YOUTUBE);
            case "clipsShown":
                return shown.test(Service.KICK) || shown.test(Service.TWITCH);
            case "inactiveVideos": // the same services say when a channel last posted a video ({@link Provider#tellsLastVideo})
            case "streamersOnly": // where a channel can be videos only, and its service says so ({@link Provider#tellsStreamers})
                return shown.test(Service.ODYSEE) || shown.test(Service.RUMBLE) || shown.test(Service.YOUTUBE);
            case "inactiveDays": // where the service says when a channel last streamed ({@link Provider#tellsLastStream})
            case "importDays":
            case "findInactive":
                return shown.test(Service.KICK) || shown.test(Service.ODYSEE) || shown.test(Service.RUMBLE) || shown.test(Service.TWITCH) || shown.test(Service.YOUTUBE);
            case "addCategories": // where a category can be followed ({@link Service#hasCategories})
                for (Service s : Service.values()) if (s.hasCategories() && shown.test(s)) return true;
                return false;
            case "skipMuted": // only Twitch mutes parts of past streams, and says where
            case "removedMessages": // only Twitch says when a moderator removes a message
            case "removedColor":
                return shown.test(Service.TWITCH);
            case Store.PINNED_MESSAGES: // where a chat says what is pinned ({@link Service#pins})
            case "pinnedColor":
                for (Service s : Service.values()) if (s.pins() && shown.test(s)) return true;
                return false;
            case "wordColor": // where there is a chat to find words in
                for (Service s : Service.values()) if (s.liveChat() && shown.test(s)) return true;
                return false;
            default:
                return true;
        }
    }
}

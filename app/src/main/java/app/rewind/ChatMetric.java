package app.rewind;

import java.util.ArrayList;
import java.util.List;

/**
 * One switch per overlay row, the same for every service (it shows wherever the service has it). The player, TV
 * settings and phone page share these capabilities.
 */
enum ChatMetric {
    CHATTERS("Chatters"), MESSAGES("Messages"), BUSIEST("Busiest moment"),
    TOP_CHATTER("Top chatter"), TOP_EMOTE("Top emote"), ROLES("Chatter roles"),
    BANS("Bans"), TIMEOUTS("Timeouts"), DELETED("Deleted messages"),
    CLEARED("Chat cleared"), SUBS("Subs"), TIERS("Sub tiers"), GIFTS("Gifted subs"), BITS("Bits"), KICKS("Kicks"), RAIDS("Raids"),
    SUPER_CHATS("Super Chats"), STICKERS("Super Stickers"), MEMBERS("Memberships"),
    GIFTED_MEMBERS("Gifted memberships"), SUPPORT("Support"), EARNINGS("Support earnings");

    static final String PREFIX = "chatMetric_";
    final String label;

    ChatMetric(String label) {
        this.label = label;
    }

    /** What the switches are listed under in Settings, on the page and in the player's Chat stats menu. */
    enum Group {
        ACTIVITY("Activity"), MODERATION("Moderation"), SUBS("Subs & memberships"), PAID("Paid messages & tips");

        final String title;

        Group(String title) {
            this.title = title;
        }
    }

    Group group() {
        switch (this) {
            case BANS:
            case TIMEOUTS:
            case DELETED:
            case CLEARED: return Group.MODERATION;
            case SUBS:
            case TIERS:
            case GIFTS:
            case MEMBERS:
            case GIFTED_MEMBERS: return Group.SUBS;
            case BITS:
            case KICKS:
            case SUPER_CHATS:
            case STICKERS:
            case SUPPORT:
            case EARNINGS: return Group.PAID;
            default: return Group.ACTIVITY; // who chats and how much, the tops, raids and hosts
        }
    }

    /**
     * Lists the switches among those {@code offered} by group: a group's title goes to {@code heading}, then its
     * switches to {@code row}, those the most services have first, else in the order they are declared in (Subs
     * before Sub tiers: owner, 2026-12-25); so Support earnings leads its group and Busiest moment ends its own. The order
     * is the same whichever services are shown (owner, 2026-12-29). A group with nothing offered isn't named.
     */
    static void grouped(java.util.function.Predicate<ChatMetric> offered, java.util.function.Consumer<String> heading,
            java.util.function.Consumer<ChatMetric> row) {
        for (Group group : Group.values()) {
            List<ChatMetric> all = new ArrayList<>();
            for (ChatMetric metric : values()) if (metric.group() == group && offered.test(metric)) all.add(metric);
            all.sort(java.util.Comparator.comparingInt(ChatMetric::place));
            if (!all.isEmpty()) heading.accept(group.title);
            for (ChatMetric metric : all) row.accept(metric);
        }
    }

    /** Where it goes in its group: the smaller, the earlier. */
    private int place() {
        int have = 0;
        for (Service s : Service.values()) if (supported(s)) have++; // shown or not
        return -have;
    }

    boolean supported(Service s) {
        if (s == null || !s.liveChat()) return false;
        switch (this) {
            case CHATTERS:
            case MESSAGES:
            case TOP_CHATTER: return true;
            case BUSIEST: return s == Service.KICK; // whole-stream samples on replays
            case TOP_EMOTE: return s != Service.ODYSEE; // plain text only
            case ROLES: return s == Service.KICK || s == Service.TWITCH || s == Service.RUMBLE || s == Service.YOUTUBE;
            case SUPER_CHATS:
            case STICKERS:
            case MEMBERS:
            case GIFTED_MEMBERS: return s == Service.YOUTUBE;
            case EARNINGS: return s == Service.TWITCH || s == Service.KICK || s == Service.YOUTUBE || s == Service.RUMBLE || s == Service.ODYSEE;
            case SUPPORT: return s == Service.ODYSEE || s == Service.RUMBLE;
            case SUBS:
            case GIFTS:
            case RAIDS: return s == Service.TWITCH || s == Service.KICK;
            case KICKS: return s == Service.KICK;
            default: return s == Service.TWITCH;
        }
    }

    boolean availableDuring(Service service, boolean replay) {
        return supported(service) && (this != BUSIEST || replay) && !(replay && liveOnly(service));
    }

    /** Only said as it happens: a past stream doesn't have Kick's support, nor Twitch's raids and what moderators did. */
    private boolean liveOnly(Service s) {
        if (s == Service.KICK) return this == SUBS || this == GIFTS || this == KICKS || this == RAIDS || this == EARNINGS;
        return this == RAIDS || this == BANS || this == TIMEOUTS || this == DELETED || this == CLEARED;
    }

    static ChatMetric supportKind(String name) {
        switch (name) {
            case "Super Chats": return SUPER_CHATS;
            case "Super Stickers": return STICKERS;
            case "Memberships": return MEMBERS;
            case "Gifted memberships": return GIFTED_MEMBERS;
            default: return SUPPORT;
        }
    }

    String key() {
        return PREFIX + name();
    }

    /** The row's name in Settings, where one switch covers every service: "Raids and hosts", not one of them. */
    String settingLabel() {
        if (this == SUPPORT) return "Rants and tips";
        if (this == RAIDS) return "Raids and hosts";
        return label;
    }

    String settingLabel(Service s) {
        if (this == SUPPORT && s == Service.ODYSEE) return "Tips";
        if (this == SUPPORT && s == Service.RUMBLE) return "Rants";
        if (this == RAIDS && s == Service.KICK) return "Hosts";
        return label;
    }

    /** The shown services with a chat that have this row, in order. */
    List<Service> shownIn() {
        List<Service> out = new ArrayList<>();
        for (Service s : services()) if (supported(s)) out.add(s);
        return out;
    }

    /** After the services' icons under the row's switch in Settings: what else there is to say of it, or null. */
    String settingNote() {
        return this == BUSIEST ? "Only on past streams" : null; // never on a live one ({@link #availableDuring})
    }

    static List<Service> services() {
        List<Service> out = new ArrayList<>();
        for (Service s : Service.values()) if (s.liveChat() && Provider.shown(s)) out.add(s);
        return out;
    }
}

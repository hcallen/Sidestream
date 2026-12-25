package app.rewind;

/** A channel's or a past stream's page on its own site, for the QR codes that open it on your phone. */
final class SiteLinks {
    private SiteLinks() {
    }

    /** The page for a past stream at a moment, on its own site. */
    static String link(Video v, long posMs) {
        long s = Math.max(0, posMs / 1000);
        switch (v.service) {
            case KICK:
                return KickProvider.videoPageUrl(v, posMs);
            case TWITCH:
                return "https://www.twitch.tv/videos/" + v.id + (s > 0 ? "?t=" + (s / 3600) + "h" + (s / 60 % 60) + "m" + (s % 60) + "s" : "");
            case YOUTUBE:
                return "https://youtu.be/" + v.id + (s > 0 ? "?t=" + s : "");
            case RUMBLE:
                return v.id.startsWith("v") ? RumbleProvider.SITE + "/" + v.id + (s > 0 ? "?start=" + s : "") : RumbleProvider.SITE + "/" + v.channelLogin;
            case BITCHUTE:
                return BitChuteProvider.videoLink(v.id) + (s > 0 ? "?t=" + s : ""); // the moment is for Sidestream opening it again
            case ODYSEE:
                return OdyseeProvider.SITE + "/" + (v.channelLogin.startsWith("@") ? v.channelLogin + "/" : "") + v.id + (s > 0 ? "?t=" + s : "");
            default:
                return "";
        }
    }

    /** The service's own site icon (its favicon), to tell streams apart across the app. */
    static String favicon(Service s) {
        if (s == null) return "";
        switch (s) {
            case KICK: return KickProvider.SITE + "/favicon.ico";
            case TWITCH: return "https://www.twitch.tv/favicon.ico";
            case YOUTUBE: return "https://www.youtube.com/favicon.ico";
            case RUMBLE: return RumbleProvider.SITE + "/i/favicon-v4.png";
            case ODYSEE: return OdyseeProvider.SITE + "/public/favicon_128.png";
            case BITCHUTE: return BitChuteProvider.SITE + "/static/icons/favicon-96x96.png";
            case VAUGHN: return "https://cdn.vaughnsoft.net/img/vl_favicon_128.png";
            default: return "";
        }
    }

    /** A live channel's page. */
    static String link(Channel c) {
        switch (c.service) {
            case KICK:
                return KickProvider.SITE + "/" + J.first(c.login, c.id);
            case TWITCH:
                return "https://www.twitch.tv/" + c.login;
            case YOUTUBE:
                return c.liveVideoId.isEmpty() ? "https://www.youtube.com/channel/" + c.id + "/live" : "https://youtu.be/" + c.liveVideoId;
            case RUMBLE:
                return RumbleProvider.SITE + "/" + J.first(c.login, c.id);
            case ODYSEE:
                return OdyseeProvider.SITE + "/" + J.first(c.login, c.id) + (c.liveVideoId.isEmpty() ? "" : "/" + c.liveVideoId);
            case VAUGHN:
                return VaughnProvider.SITE + "/" + c.id;
            case BITCHUTE:
                return c.liveVideoId.isEmpty() ? BitChuteProvider.SITE + "/channel/" + J.first(c.login, c.id) + "/" : BitChuteProvider.videoLink(c.liveVideoId);
            default:
                return "";
        }
    }

    private static final java.util.regex.Pattern START = java.util.regex.Pattern.compile("[?&#](?:t|start)=((?:\\d+h)?(?:\\d+m)?(?:\\d+s?)?)(?:[&#]|$)");
    private static final java.util.regex.Pattern START_PART = java.util.regex.Pattern.compile("(\\d+)([hms]?)");

    /** The moment a link names, in ms: "t=3480", "t=3480s", "t=1h2m3s" or "start=90" (the forms Sidestream's own and
     *  the sites' share links use); 0 when it names none. */
    static long startMs(String link) {
        java.util.regex.Matcher m = START.matcher(link == null ? "" : link);
        if (!m.find() || m.group(1).isEmpty()) return 0;
        long s = 0;
        java.util.regex.Matcher p = START_PART.matcher(m.group(1));
        while (p.find()) {
            long n = Long.parseLong(p.group(1));
            s += "h".equals(p.group(2)) ? n * 3600 : "m".equals(p.group(2)) ? n * 60 : n;
        }
        return s * 1000;
    }
}

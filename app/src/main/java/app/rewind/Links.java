package app.rewind;

import android.app.Activity;
import android.content.Intent;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Opens a BitChute, Kick, Odysee, Rumble, Twitch, Vaughn or YouTube link sent from a phone: a channel, a video or a live stream. */
final class Links {
    // Built once: a link is matched against these every time one is opened.
    private static final Pattern YT_VIDEO = Pattern.compile("^(?:youtube\\.com/(?:watch\\?(?:.*&)?v=|live/|shorts/)|youtu\\.be/)([\\w-]{11})");
    private static final Pattern YT_CHANNEL = Pattern.compile("^youtube\\.com/((?:@|channel/|c/|user/)[^/?#]+)");
    private static final Pattern KICK_VIDEO = Pattern.compile("^kick\\.com/([\\w-]+)/videos/([\\w-]+)");
    // A channel's own page or one of its tabs, with whatever the site's share button adds ("?sr=a").
    static final Pattern KICK_CHANNEL = Pattern.compile("^kick\\.com/([\\w-]+)(?:/(?:videos|clips|about)?)?(?:[?#].*)?$");
    private static final Pattern RUMBLE_CHANNEL = Pattern.compile("^rumble\\.com/((?:c|user)/[^/?#]+)");
    private static final Pattern RUMBLE_CHANNEL_HREF = Pattern.compile("href=\"/((?:c|user)/[^\"/?#]+)[\"?#]"); // Rumble adds "?e9s=…" to it
    private static final Pattern ODYSEE = Pattern.compile("^odysee\\.com/([^$?#][^?#]*)");
    private static final Pattern BITCHUTE_VIDEO = Pattern.compile("^(?:old\\.|api\\.)?bitchute\\.com/(?:video|embed)/([\\w-]+)");
    private static final Pattern BITCHUTE_CHANNEL = Pattern.compile("^(?:old\\.)?bitchute\\.com/channel/([\\w-]+)");
    static final Pattern VAUGHN = Pattern.compile("^(?:vaughn\\.live|vaughnlive\\.tv)/(\\w+)/?(?:[?#].*)?$");
    static final Pattern TWITCH_CHANNEL = Pattern.compile("^twitch\\.tv/([\\w]+)(?:/(?:videos|schedule|about|clips|home)?)?(?:[?#].*)?$");
    private static final Pattern RUMBLE_VIDEO = Pattern.compile("^rumble\\.com/(v(?!ideos(?:[/?#]|$))[\\w-]+)"); // not rumble.com/videos, a list
    /** What a Rumble page says its own address is, when that is a channel (rumble.com/Name leads to one). */
    private static final Pattern RUMBLE_OWN = Pattern.compile("<link rel=\"?canonical\"? href=\"?https://rumble\\.com/((?:c|user)/[^\"/?#>\\s]+)");
    private static final ExecutorService io = Executors.newSingleThreadExecutor();

    private Links() {
    }

    static void open(String raw) {
        String u = raw.trim().replaceFirst("^(https?://)?(www\\.|m\\.)?", "");
        if (u.isEmpty()) return;
        ProgressPill[] pill = new ProgressPill[1];
        String key = ProgressPill.key("link", pill); // this link's own: another opened meanwhile can't end it
        App.MAIN.post(() -> { // on the screen in front, like other waits; a toast when Sidestream isn't showing
            Activity a = App.current();
            if (a != null && !a.isFinishing()) {
                pill[0] = ProgressPill.of(a);
                pill[0].begin(key, I18n.t("Opening on the TV…"));
            } else Ui.notice(Provider.app, I18n.t("Opening on the TV…"));
        });
        io.execute(() -> {
            try {
                resolveAndOpen(u);
            } catch (Exception e) {
                PhoneLink.toast(I18n.f("Couldn't open that link (%s)", e.getMessage()));
            } finally {
                App.MAIN.post(() -> {
                    if (pill[0] != null) pill[0].end(key);
                });
            }
        });
    }

    private static void resolveAndOpen(String u) throws Exception {
        Matcher m;
        // YouTube videos and live streams
        if ((m = YT_VIDEO.matcher(u)).find()) {
            Video v = YouTubeWeb.video(m.group(1));
            if (v.live && startOf(v, u) == 0) {
                Channel c = Ui.channelOf(v);
                c.live = true;
                c.liveVideoId = v.id;
                c.liveTitle = v.title;
                c.liveStartedAt = v.startedAt;
                openLive(c);
            } else {
                openVideo(v, u);
            }
            return;
        }
        if ((m = YT_CHANNEL.matcher(u)).find()) {
            String id = ((YouTubeProvider) Provider.of(Service.YOUTUBE)).resolve(m.group(1));
            openChannel(Provider.of(Service.YOUTUBE).channel(id));
            return;
        }
        // Kick
        if ((m = KICK_VIDEO.matcher(u)).find()) {
            Channel c = Provider.of(Service.KICK).channel(m.group(1));
            for (Video v : Provider.of(Service.KICK).videos(c)) {
                if (v.id.equalsIgnoreCase(m.group(2))) {
                    openVideo(v, u);
                    return;
                }
            }
            openChannel(c);
            return;
        }
        if ((m = KICK_CHANNEL.matcher(u)).find()) {
            Channel c = Provider.of(Service.KICK).channel(m.group(1));
            if (c.live) openLive(c);
            else openChannel(c);
            return;
        }
        // Rumble
        if ((m = RUMBLE_CHANNEL.matcher(u)).find()) {
            openChannel(Provider.of(Service.RUMBLE).channel(m.group(1)));
            return;
        }
        if (u.startsWith("rumble.com/")) {
            String html = Http.getString("https://" + u, null);
            String channel = rumbleChannel(u, html);
            if (!channel.isEmpty()) {
                Channel ch = Provider.of(Service.RUMBLE).channel(channel);
                // A video plays; one that isn't among the channel's recent videos opens the channel instead.
                if ((m = RUMBLE_VIDEO.matcher(u)).find()) {
                    // Live, with its chat; a link that names a moment of it plays its recording from there (below).
                    if (RumbleProvider.isOn(ch, m.group(1)) && SiteLinks.startMs(u) == 0) {
                        openLive(ch);
                        return;
                    }
                    for (Video v : Provider.of(Service.RUMBLE).videos(ch)) {
                        if (RumbleProvider.sameVideo(v.id, m.group(1))) {
                            openVideo(v, u);
                            return;
                        }
                    }
                }
                openChannel(ch);
                return;
            }
        }
        // Odysee
        if ((m = ODYSEE.matcher(u)).find()) {
            Object o = ((OdyseeProvider) Provider.of(Service.ODYSEE)).open(m.group(1));
            if (o instanceof Video) {
                openVideo((Video) o, u);
                return;
            }
            if (o instanceof Channel) {
                Channel c = (Channel) o;
                if (c.live) openLive(c);
                else openChannel(c);
                return;
            }
            throw new Exception(I18n.t("Odysee doesn't know that link"));
        }
        // BitChute
        if ((m = BITCHUTE_VIDEO.matcher(u)).find()) {
            Object o = ((BitChuteProvider) Provider.of(Service.BITCHUTE)).open(m.group(1));
            if (o instanceof Video) openVideo((Video) o, u);
            else openLive((Channel) o);
            return;
        }
        if ((m = BITCHUTE_CHANNEL.matcher(u)).find()) {
            String id = m.group(1);
            Channel c = Provider.found(() -> Provider.of(Service.BITCHUTE).channel(id));
            if (c.live) openLive(c);
            else openChannel(c);
            return;
        }
        // Vaughn
        if ((m = VAUGHN.matcher(u)).find()) {
            Channel c = Provider.of(Service.VAUGHN).channel(m.group(1));
            if (c.live) openLive(c);
            else openChannel(c);
            return;
        }
        // Twitch
        if ((m = TwitchProvider.VIDEO_LINK.matcher(u)).find()) {
            if (!Provider.of(Service.TWITCH).ready()) throw new Exception(Provider.of(Service.TWITCH).notReadyReason());
            Video v = ((TwitchProvider) Provider.of(Service.TWITCH)).video(m.group(1));
            if (v == null) throw new Exception(I18n.t("Twitch doesn't have that past stream"));
            openVideo(v, u);
            return;
        }
        if ((m = TWITCH_CHANNEL.matcher(u)).find()) {
            if (!Provider.of(Service.TWITCH).ready()) throw new Exception(Provider.of(Service.TWITCH).notReadyReason());
            TwitchProvider twitch = (TwitchProvider) Provider.of(Service.TWITCH);
            Channel live = twitch.liveByLogin(m.group(1));
            if (live != null) {
                openLive(live);
                return;
            }
            for (Channel c : twitch.byLogins(java.util.Collections.singletonList(m.group(1)))) { // offline
                openChannel(c);
                return;
            }
        }
        throw new Exception(I18n.t("not a BitChute, Kick, Odysee, Rumble, Twitch, Vaughn, or YouTube link Sidestream knows"));
    }

    /**
     * Whose page a rumble.com link's page is ("c/Name"): a video's channel is the first one it links to, any other
     * page counts only when it is a channel's. "" for the rest (a list of what's live, say, links to many channels).
     */
    static String rumbleChannel(String link, String page) {
        Matcher m = (RUMBLE_VIDEO.matcher(link).find() ? RUMBLE_CHANNEL_HREF : RUMBLE_OWN).matcher(page);
        return m.find() ? m.group(1) : "";
    }

    /** Resolves a video link and saves it to the TV's Watch later queue without interrupting playback. */
    static String saveWatchLater(String raw) {
        String u = raw == null ? "" : raw.trim().replaceFirst("^(https?://)?(www\\.|m\\.)?", "");
        if (u.isEmpty()) return WebWords.t("Paste a video link first");
        try {
            Video v = resolveVideo(u);
            if (v == null || v.id.isEmpty()) return WebWords.t("Paste a BitChute, Kick, Odysee, Rumble, Twitch, or YouTube video link to save to Watch later.");
            String dropped = new Store(Provider.app).addWatchLater(v); // here, not on the main thread: the page's answer says it too
            String said = I18n.sentences(I18n.f("Saved to Watch later: %s", J.first(v.title, v.channelName)), dropped);
            App.MAIN.post(() -> {
                Ui.notice(Provider.app, said);
                Screens.tell(activity());
            });
            return said;
        } catch (Exception e) {
            return WebWords.f("Couldn't save that link (%s)", e.getMessage());
        }
    }

    private static Video resolveVideo(String u) throws Exception {
        Matcher m;
        if ((m = YT_VIDEO.matcher(u)).find()) {
            try {
                Video v = YouTubeWeb.video(m.group(1));
                v.live = false;
                return v;
            } catch (IOException e) { // its page didn't come: its name and picture are enough to save it
                return YouTubeWeb.videoOembed(m.group(1));
            }
        }
        if ((m = KICK_VIDEO.matcher(u)).find()) {
            Channel c = Provider.of(Service.KICK).channel(m.group(1));
            for (Video v : Provider.of(Service.KICK).videos(c)) {
                if (v.id.equalsIgnoreCase(m.group(2))) return v;
            }
            throw new Exception(I18n.f("video not found on %s", c.name));
        }
        if ((m = RUMBLE_VIDEO.matcher(u)).find()) {
            String html = Http.getString("https://" + u, null);
            String channel = rumbleChannel(u, html);
            if (!channel.isEmpty()) {
                Channel ch = Provider.of(Service.RUMBLE).channel(channel);
                for (Video v : Provider.of(Service.RUMBLE).videos(ch)) {
                    if (RumbleProvider.sameVideo(v.id, m.group(1))) return v;
                }
            }
            throw new Exception(I18n.t("couldn't read that Rumble video"));
        }
        if ((m = ODYSEE.matcher(u)).find()) {
            Object o = ((OdyseeProvider) Provider.of(Service.ODYSEE)).open(m.group(1));
            if (o instanceof Video) return (Video) o;
            throw new Exception(I18n.t("that Odysee link isn't a video"));
        }
        if ((m = BITCHUTE_VIDEO.matcher(u)).find()) {
            Object o = ((BitChuteProvider) Provider.of(Service.BITCHUTE)).open(m.group(1));
            if (o instanceof Video) return (Video) o;
            throw new Exception(I18n.t("that BitChute video is live now"));
        }
        if ((m = TwitchProvider.VIDEO_LINK.matcher(u)).find()) {
            if (!Provider.of(Service.TWITCH).ready()) throw new Exception(Provider.of(Service.TWITCH).notReadyReason());
            Video v = ((TwitchProvider) Provider.of(Service.TWITCH)).video(m.group(1));
            if (v == null) throw new Exception(I18n.t("Twitch doesn't have that past stream"));
            return v;
        }
        return null;
    }

    private static Activity activity() {
        return App.current();
    }

    private static void openChannel(Channel c) {
        App.MAIN.post(() -> ChannelActivity.open(activity() != null ? activity() : Provider.app, c));
    }

    /** Plays it on the screen in front; with Sidestream behind another app its channel's page opens instead. */
    static void openLive(Channel c) {
        App.MAIN.post(() -> {
            Activity a = activity();
            if (a != null) {
                Sheet.close(a); // a question still up about another stream
                Ui.openLive(a, c);
            } else ChannelActivity.open(Provider.app, c);
        });
    }

    /**
     * Opens a past stream: at the moment the link names ("t=…"), or else as Home would (asking to resume). With no
     * Sidestream screen in front (it's in the background, or another app is), its channel's page opens first, as for
     * a live stream, and the stream on it.
     */
    /**
     * The moment a link names for this stream, in ms (0: none). For one still live it counts only where its recording
     * plays from a spot (not Kick's or Twitch's, nor a YouTube stream without a rewind window): that's where someone
     * watching its past was, so the link the TV gives for it opens there again and not at its live end.
     */
    static long startOf(Video v, String link) {
        return v.live && Ui.openAsLiveChannel(v) ? 0 : SiteLinks.startMs(link);
    }

    private static void openVideo(Video v, String link) {
        long at = startOf(v, link);
        App.MAIN.post(() -> {
            Activity a = activity();
            if (a != null) play(a, v, at);
            else ChannelActivity.openPlaying(Provider.app, v, at);
        });
    }

    /** Plays a past stream on this screen: from {@code at} when over 0, else as Home would (asking to resume). */
    static void play(Activity a, Video v, long at) {
        Sheet.close(a); // a question still up about another stream
        if (at > 0) Ui.startVideo(a, v, at);
        else Ui.openVideo(a, v, new Store(a));
    }

    static Intent newTask(Intent i) {
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static boolean any(List<?> l) {
        return l != null && !l.isEmpty();
    }
}

package app.rewind;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;

/**
 * Chat beside a live stream.
 * - Twitch: Twitch's official TLS IRC chat gateway (irc.chat.twitch.tv:6697), anonymous and read-only.
 * - Kick: the channel's recent chat messages from Kick's site, checked every couple of seconds.
 * They show in a lightweight native panel (same look and controls as past-stream ChatPanel: solid/clear
 * background, text size, emote pictures from Twitch / Kick / 7TV, emote-only filter).
 * - YouTube: its own chat page, out of sight, read for new messages and shown in the same native panel.
 * - Rumble: the feed its own chat page reads, with no sign-in.
 */
final class LiveChat {
    static final int WIDTH_DP = 320;
    /** On joining, up to this many earlier messages (where the site gives them), so chat starts full. */
    static final int JOIN_LINES = 40;
    private static final int[] DEFAULT_COLORS = {
            0xFFFF6B6B, 0xFF5EE37A, 0xFF5EA8E3, 0xFFFFC34A,
            0xFFC792EA, 0xFF4DD0E1, 0xFFFF9E64, 0xFFF78C6C
    };

    private final Activity a;
    private final Handler main;
    private final Store store;
    private WebView web;
    private ChatLines nativePanel;
    private TextView nativeEmpty;
    private View video;
    private String loaded;
    /** Goes up each time chat starts over or stops (main thread, under {@link #seen}'s lock): a reader of an earlier one stops. */
    private volatile int gen;
    /** Chat belongs with this stream (in multi-view, the highlighted one). */
    private boolean here;
    /** It's being read; and its lines are shown too (they aren't when only Chat stats is on). */
    private boolean running, lines;
    private volatile Channel currentChannel;
    /** What its streamer may be called in chat. */
    private java.util.Set<String> streamer = java.util.Collections.emptySet();
    private String ircLogin;
    private volatile boolean ircActive;
    private volatile Socket ircSocket;
    private Thread ircThread;
    /** Emote pictures load here so reading the chat never waits on them. */
    private final ExecutorService render = java.util.concurrent.Executors.newSingleThreadExecutor();
    /** The chat whose lists (emote words, badges) its first lines have waited for, a moment at most. */
    private volatile String listsFor = "";
    /** How long a chat's first lines wait for the channel's lists, so they show with their emotes and badges. */
    private static final long FIRST_LISTS_MS = 1500;
    /**
     * Lines already shown in this chat: reading it again (after a pause, or a lost connection) shows only what's new.
     * Kept while the chat is the same one; cleared where its lines are ({@link #startNative}).
     */
    private final Seen seen = new Seen(SEEN_LINES);
    static final int SEEN_LINES = 500;
    Runnable onVisibilityChanged;
    /** Whether its lines are wanted (set by the stream: in multi-view with merged chats, each stream's own choice). */
    java.util.function.BooleanSupplier wanted;
    /** One of several streams (set by the stream): its chat is counted for Chat stats even while another is highlighted. */
    java.util.function.BooleanSupplier several;
    /** Counts this chat for Chat stats (set by the stream view; may be null). */
    ChatStats stats;
    private String statsKey = "";

    LiveChat(Activity a, ExecutorService io, Handler main) {
        this.a = a;
        this.main = main;
        this.store = new Store(a);
    }

    /** Attaches chat views to `outer`; `video` gets narrower while side chat shows. */
    void attach(FrameLayout outer, View video) {
        video(video);
        nativePanel = new ChatLines(a);
        nativePanel.setOrientation(LinearLayout.VERTICAL);
        nativePanel.setGravity(Gravity.BOTTOM);
        nativePanel.setPadding(Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12));
        nativePanel.setFocusable(false);
        nativePanel.setVisibility(View.GONE);
        nativeEmpty = Ui.text(a, "Live chat", 13, Ui.MUTED, true);
        nativePanel.addView(nativeEmpty);
        outer.addView(nativePanel, new FrameLayout.LayoutParams(Ui.dp(a, WIDTH_DP), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
    }

    /** The video it sits beside is now this view (its player's page was made again, in the same place). */
    void video(View video) {
        this.video = video;
    }

    /** Only YouTube's chat is read off its web page, so only it needs one (a page takes tens of MB). */
    static boolean needsPage(Service s) {
        return s == Service.YOUTUBE;
    }

    /** Makes the page the first time it's needed, behind the chat panel. */
    @SuppressLint("SetJavaScriptEnabled")
    private void makePage() {
        if (web != null || !(nativePanel.getParent() instanceof FrameLayout)) return;
        FrameLayout outer = (FrameLayout) nativePanel.getParent();
        web = WebContext.page(new WebView(new WebContext(a)));
        web.setBackgroundColor(0xFF0E0E10);
        web.setWebViewClient(new RewindWebClient(this::pageGone) {
            @Override
            public void onReceivedError(WebView view, android.webkit.WebResourceRequest request, android.webkit.WebResourceError error) {
                if (view == web && request.isForMainFrame()) pageLoad.failed();
            }

            @Override
            public void onReceivedHttpError(WebView view, android.webkit.WebResourceRequest request, android.webkit.WebResourceResponse answer) {
                if (view == web && request.isForMainFrame()) pageLoad.failed();
            }
        });
        web.setFocusable(false);
        web.setVisibility(View.GONE);
        outer.addView(web, outer.indexOfChild(nativePanel),
                new FrameLayout.LayoutParams(Ui.dp(a, WIDTH_DP), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
    }

    /**
     * The page's renderer went away (it's freed already): a running chat carries on in a new page, as when the screen
     * comes back (lines already shown aren't shown again); a stopped one makes its page when it starts again.
     */
    private void pageGone(WebView dead) {
        if (dead != web) return;
        web = null;
        loaded = null;
        if (!ircActive || currentChannel == null || !needsPage(currentChannel.service)) return;
        stopIrc();
        show(currentChannel, here);
    }

    /** Chat for the channel's current stream, as the settings say: shown, read only for Chat stats, or neither. */
    void show(Channel c, boolean here) {
        if (nativePanel == null) return;
        currentChannel = c;
        streamer = c == null ? java.util.Collections.emptySet() : ChatReply.names(c.name, c.login, c.id);
        this.here = here;
        lines = here && (wanted != null ? wanted.getAsBoolean() : store.liveChat());
        boolean on = runs(lines, here, stats != null, several != null && several.getAsBoolean(), store.chatStats(), store.chatStatsPanel());
        // Already showing this channel's chat: keep it running (a new generation would stop its reader).
        if (on && c != null && c.live && ircActive && ircThread != null && ircThread.isAlive()
                && nativeKey(c).equals(ircLogin)) {
            if (stats != null) stats.live(c);
            applyNativeStyle();
            setVisible(true);
            return;
        }
        final int g = nextGen();
        String sk = c == null ? "" : nativeKey(c);
        if (stats != null && on && c != null && !sk.equals(statsKey)) { // another channel's chat: its stats start over
            statsKey = sk;
            stats.reset(c.service, false);
        }
        if (stats != null && c != null && sk.equals(statsKey)) stats.live(c);
        removedIds.clear(); // another chat: its removals start over
        removedUsers.clear();
        clearedAt = 0;
        if (!on || c == null || !c.live || c.service == Service.BITCHUTE) { // BitChute streams have no chat
            stopIrc();
            setVisible(false);
            return;
        }
        if (c.service == Service.TWITCH) {
            String login = J.first(c.login, c.name).trim().toLowerCase(Locale.ROOT);
            if (login.isEmpty() || login.matches("\\d+")) {
                stopIrc();
                setVisible(false);
                return;
            }
            applyNativeStyle();
            setVisible(true);
            if (c.id.matches("\\d+")) Emotes.preload(Service.TWITCH, c.id, this);
            startIrc(login, g);
            return;
        }
        if (c.service == Service.KICK) {
            applyNativeStyle();
            setVisible(true);
            Emotes.preload(Service.KICK, c.id, this);
            startKick(c, g);
            return;
        }
        if (c.service != Service.VAUGHN && c.liveVideoId.isEmpty()) {
            stopIrc();
            setVisible(false);
            return;
        }
        if (needsPage(c.service)) makePage();
        applyNativeStyle();
        setVisible(true);
        if (c.service == Service.ODYSEE) startNative(nativeKey(c), () -> runOdysee(c, g));
        else if (c.service == Service.YOUTUBE) startNative(nativeKey(c), () -> runYouTube(c, g));
        else if (c.service == Service.RUMBLE) startNative(nativeKey(c), () -> runRumble(c, g));
        else startNative(nativeKey(c), () -> runVaughn(c, g));
    }

    /**
     * Whether a live chat is read: its lines are wanted, or Chat stats counts it. One stream counts while its panel
     * shows; with several, every stream counts while Chat stats collects, highlighted or not, so each one's stats are
     * there when it's picked (its lines then show at once, already read).
     */
    static boolean runs(boolean lines, boolean here, boolean counts, boolean several, boolean collecting, boolean panelShown) {
        if (lines) return true;
        if (!counts) return false;
        return several ? collecting : here && panelShown;
    }

    /** Its own column of lines (null before {@link #attach}). */
    ChatLines panel() {
        return nativePanel;
    }

    boolean visible() {
        return nativePanel != null && nativePanel.getVisibility() == View.VISIBLE;
    }

    /** Chat runs (its lines show only if they're wanted), or not. */
    private void setVisible(boolean on) {
        running = on;
        if (stats != null) stats.active(on);
        if (nativePanel != null) {
            boolean shown = on && lines && !nativePanel.merged(); // merged: its lines show in the one chat for all streams
            nativePanel.setVisibility(shown ? View.VISIBLE : View.GONE);
            ChatLayout.place(nativePanel, video, shown, ChatLayout.overVideo(store), store);
        }
        if (onVisibilityChanged != null) onVisibilityChanged.run();
    }

    void pause(boolean p) {
        if (p) stopIrc();
        else if (currentChannel != null && currentChannel.live) show(currentChannel, here); // it decides: shown, or counted for Chat stats
    }

    /** After the position, size, background or text size changes in options. */
    void relayout() {
        applyNativeStyle();
        setVisible(running);
    }

    // ---------------- native Twitch live chat (official TLS IRC) ----------------

    /** A chat line's tag (flags): only emotes, and/or from a bot or a !command. */
    static final int EMOTE_ONLY = 1, BOT = 2, HIDDEN_USER = 4, REMOVED = 8, SUPPORT = 16;

    /** Well-known chat bots on Twitch and Kick (lower case). */
    private static final java.util.Set<String> BOTS = new java.util.HashSet<>(java.util.Arrays.asList(
            // Twitch: moderation, commands, alerts, loyalty and game bots streamers commonly add
            "nightbot", "streamelements", "streamlabs", "moobot", "fossabot", "wizebot", "deepbot", "coebot",
            "phantombot", "ankhbot", "botisimo", "scorpbot", "vivbot", "sery_bot", "supibot", "streamholics",
            "stay_hydrated_bot", "pretzelrocks", "buttsbot", "titlechange_bot", "kofistreambot", "streamcaptainbot",
            "tangiabot", "soundalerts", "streamstickers", "own3d", "blerp", "creatisbot", "lumiastream",
            "songlistbot", "frostytoolsdotcom", "commanderroot", "streamlootsbot", "pokemoncommunitygame",
            "dixperbro", "timeoutwithbits", "thepositivebot", "streamroutine_bot", "rainmaker", "lattemotte",
            "wzbot", "overrustlelogs", "drapsnatt", "streamkit", "botrixbot", "mixitupbot", "mix_it_up_bot",
            "firebot", "lolrankbot", "fishmoley", "sidearms_bot", "playwithviewersbot", "streamraiders",
            "marbles_on_stream", "jtv", "twitchnotify", "streamdeckerbot", "electricallongboard",
            // Kick
            "botrix", "botrixoficial", "kickbot", "kicklet", "kick_bot", "kicklet_bot", "kickbotapp",
            "streamelements_kick", "fossabot_kick"));


    static String botNamesJson() {
        return new org.json.JSONArray(BOTS).toString();
    }

    /** A bot's line or a !command (or a reply to one starting with it). */
    static boolean isBot(String user, String text) {
        if (user != null && BOTS.contains(user.trim().toLowerCase(java.util.Locale.ROOT))) return true;
        String t = text == null ? "" : text.trim();
        return t.length() > 1 && t.charAt(0) == '!' && Character.isLetterOrDigit(t.codePointAt(1));
    }

    /** The first words said in a line made of pieces. */
    static String textOf(java.util.List<Emotes.Part> parts) {
        if (parts == null) return "";
        StringBuilder b = new StringBuilder();
        for (Emotes.Part p : parts) {
            if (p.text != null && !p.support) b.append(p.text);
            if (b.length() > 40) break;
        }
        return b.toString();
    }

    /** Tags a new line and hides it when a filter that's on matches. */
    static void tag(View line, String user, boolean emoteOnly, boolean bot, Store store, Service service) {
        tag(line, user, emoteOnly, bot, false, store, service);
    }

    static void tag(View line, String user, boolean emoteOnly, boolean bot, boolean support, Store store, Service service) {
        tag(line, user, emoteOnly, bot, support ? SUPPORT_ONLY : NO_SUPPORT, store, service);
    }

    /** A message that @mentions the streamer has a box around it while the setting is on. */
    private static void boxMention(TextView line, Store store) {
        CharSequence s = line.getText();
        boolean mentions = s instanceof android.text.Spanned && ((android.text.Spanned) s).getSpans(0, s.length(), Emotes.StreamerMark.class).length > 0;
        ChatLines.box(line, mentions && store.streamerMentions());
    }

    /** A line's support: none, shown beside what was said, or nothing else (hidden while support isn't shown). */
    static final int NO_SUPPORT = 0, WITH_SUPPORT = 1, SUPPORT_ONLY = 2;

    static void tag(View line, String user, boolean emoteOnly, boolean bot, int support, Store store, Service service) {
        line.setTag(R.id.chat_sender, user);
        if (line instanceof TextView) {
            ChatReply.dropHidden((TextView) line, store, service);
            boxMention((TextView) line, store);
        }
        line.setTag(R.id.chat_service, service); // in the merged chat, lines of several services sit together
        int f = flags(emoteOnly, bot, support, store.chatterHidden(service, user));
        line.setTag(f == 0 ? null : f);
        line.setVisibility(hidden(f, store) ? View.GONE : View.VISIBLE);
        if (support == WITH_SUPPORT && line instanceof TextView) Support.show((TextView) line, store.showSupport());
    }

    /** Support is never emote-only: hiding emote-only messages leaves subs, gifts and paid messages alone. */
    static int flags(boolean emoteOnly, boolean bot, int support, boolean hiddenUser) {
        return (emoteOnly && support == NO_SUPPORT ? EMOTE_ONLY : 0) | (bot ? BOT : 0) | (support == SUPPORT_ONLY ? SUPPORT : 0) | (hiddenUser ? HIDDEN_USER : 0);
    }

    private static boolean hidden(int f, Store store) {
        return hidden(f, store.hideEmoteOnly(), store.hideBots(), store.showSupport(), store.showRemoved());
    }

    static boolean hidden(int f, boolean hideEmoteOnly, boolean hideBots, boolean showSupport, boolean showRemoved) {
        return (f & HIDDEN_USER) != 0 || ((f & EMOTE_ONLY) != 0 && hideEmoteOnly) || ((f & BOT) != 0 && hideBots)
                || ((f & SUPPORT) != 0 && !showSupport)
                || ((f & REMOVED) != 0 && !showRemoved);
    }

    /** Shows or hides the lines already on screen (after a filter setting changes). */
    static void applyFilters(android.view.ViewGroup panel, Store store, Service defaultService) {
        if (panel == null) return;
        for (int i = 0; i < panel.getChildCount(); i++) {
            View v = panel.getChildAt(i);
            if (v instanceof TextView) { // badges switched on or off: the line is laid out again
                CharSequence s = ((TextView) v).getText();
                if (s instanceof android.text.Spanned && ((android.text.Spanned) s).getSpans(0, s.length(), Badges.Span.class).length > 0) {
                    ((TextView) v).setText(s);
                    Emotes.fill((TextView) v, store.chatAvatars()); // profile pictures switched on: those not loaded while hidden
                }
            }
            Object sender = v.getTag(R.id.chat_sender);
            if (!(sender instanceof String)) continue;
            Service service = v.getTag(R.id.chat_service) instanceof Service ? (Service) v.getTag(R.id.chat_service) : defaultService;
            if (v instanceof TextView) {
                ChatReply.dropHidden((TextView) v, store, service);
                boxMention((TextView) v, store);
            }
            int flags = v.getTag() instanceof Integer ? (Integer) v.getTag() : 0;
            flags &= ~HIDDEN_USER;
            if (store.chatterHidden(service, (String) sender)) flags |= HIDDEN_USER;
            v.setTag(flags == 0 ? null : flags);
            v.setVisibility(hidden(flags, store) ? View.GONE : View.VISIBLE);
            if (v instanceof TextView && (flags & SUPPORT) == 0) Support.show((TextView) v, store.showSupport());
        }
    }

    void applyEmoteOnly() {
        applyFilters(nativePanel == null ? null : nativePanel.lines(), store, currentChannel == null ? null : currentChannel.service);
    }

    /** What each column of lines was last styled with (the merged one is shared by its streams). */
    private static final RowKeys<ChatLines> styled = new RowKeys<>();

    /** Every setting that changes how lines already on screen look. */
    static java.util.List<Object> styleKey(Store store, boolean clear) {
        StringBuilder hidden = new StringBuilder(store.hiddenChattersText(null));
        for (Service s : Service.values()) hidden.append('\n').append(s).append(' ').append(store.hiddenChattersText(s));
        return java.util.Arrays.asList(clear + " " + store.chatSize() + " " + store.hideEmoteOnly() + " " + store.hideBots() + " " + store.showSupport()
                + " " + store.showRemoved() + " " + store.chatBadges() + " " + store.chatAvatars() + " " + store.streamerMentions(), hidden.toString());
    }

    /** Lines on screen take on the settings as they are now; those that have them already are left alone. */
    private void applyNativeStyle() {
        if (nativePanel == null) return;
        boolean clear = ChatLayout.seeThrough(store);
        ChatLines at = nativePanel.lines();
        if (styled.same(at, styleKey(store, clear))) return;
        applyEmoteOnly();
        if (!nativePanel.merged()) ChatLayout.background(nativePanel, clear);
        int sz = store.chatSize();
        for (int i = 0; i < at.getChildCount(); i++) {
            View v = at.getChildAt(i);
            if (v instanceof TextView) {
                TextView tv = (TextView) v;
                if (tv != nativeEmpty) tv.setTextSize(sz);
                ChatLines.shadow(tv, clear);
            }
        }
    }

    private void startIrc(String login, int myGen) {
        startNative("twitch:" + login, () -> runIrc(login, myGen));
    }

    /** Kick's subs, gifts, Kicks and hosts, for Chat stats and chat: they aren't in its chat list. */
    private KickSupport kickSupport;

    private void startKick(Channel c, int myGen) {
        startNative("kick:" + c.id, () -> runKick(c, myGen));
        if (kickSupport == null) kickSupport = new KickSupport(c.id, stats, () -> ircActive && !a.isFinishing() && !a.isDestroyed(), e -> {
            if (e.who.isEmpty() || myGen != gen) return;
            // Like every service: support on its own hides with the setting; words sent with Kicks always show.
            int[] kind = new int[1];
            java.util.List<Emotes.Part> parts = Support.line(Support.kick(e), e.said.isEmpty() ? null : Emotes.kickParts(e.said), kind);
            post(e.who, parseColor("", e.who), parts, null, Service.KICK, c.id, myGen, 0, null, ChatStats.NOT_COUNTED, kind[0], null);
        });
    }

    /** The key a channel's own chat reader runs under (see startIrc / startKick). */
    private static String nativeKey(Channel c) {
        if (c.service == Service.TWITCH) return "twitch:" + J.first(c.login, c.name).trim().toLowerCase(Locale.ROOT);
        if (c.service == Service.KICK) return "kick:" + c.id;
        if (c.service == Service.ODYSEE) return "odysee:" + c.liveVideoId;
        if (c.service == Service.VAUGHN) return "vaughn:" + c.id;
        if (c.service == Service.YOUTUBE) return "youtube:" + c.liveVideoId;
        if (c.service == Service.RUMBLE) return "rumble:" + c.liveVideoId;
        return "";
    }

    /**
     * A new start for the readers: one from before stops, and can't mark a line as shown any more ({@link #firstTime}),
     * so none is taken as shown that never was.
     */
    private int nextGen() {
        synchronized (seen) {
            return ++gen;
        }
    }

    /** True for a line this chat hasn't shown yet (it's remembered); false for one seen before, or a reader that was stopped. */
    private boolean firstTime(String id, int myGen) {
        synchronized (seen) {
            return myGen == gen && seen.first(id);
        }
    }

    private void startNative(String key, Runnable loop) {
        stopIrc();
        if (!key.equals(ircLogin)) {
            nativePanel.startOver(nativeEmpty); // its lines in the merged chat go too
            synchronized (seen) {
                seen.clear(); // another chat: none of its lines has been shown
                vaughnShown.clear();
            }
        }
        ircLogin = key;
        ircActive = true;
        if (stats != null) stats.reading(true);
        ircThread = new Thread(loop, "live-chat");
        ircThread.setDaemon(true);
        ircThread.start();
    }

    /**
     * Kick: the newest messages from Kick's site; each shown once, oldest first. Kick's server keeps that list for
     * about 10 s (max-age=10), so new lines come in batches that far apart: each batch is spread evenly
     * over the time until the next one, so chat flows instead of arriving in bursts. The reply says how old the list
     * is, so it's asked for again when the next one is due, not every second in between.
     */
    private static final long KICK_POLL_MS = 1000;
    private static final long KICK_WAIT_MAX_MS = 10_000;
    private static final java.util.regex.Pattern MAX_AGE = java.util.regex.Pattern.compile("(?:^|[\\s,])max-age=(\\d{1,6})");

    /**
     * How long until Kick's server has a newer list: what's left of its {@code max-age} after {@code age} seconds.
     * Without those, every second (every 2 s once chat has been quiet for half a minute).
     */
    static long kickWait(String cacheControl, String age, int quiet) {
        java.util.regex.Matcher m = cacheControl == null ? null : MAX_AGE.matcher(cacheControl);
        if (m == null || !m.find()) return KICK_POLL_MS * (quiet >= 30 ? 2 : 1);
        long old = 0;
        try {
            if (age != null) old = Math.max(0, Long.parseLong(age.trim()));
        } catch (NumberFormatException ignored) {
        }
        return Math.max(KICK_POLL_MS, Math.min(KICK_WAIT_MAX_MS, (Long.parseLong(m.group(1)) - old) * 1000));
    }

    /** A list has the newest 25 lines only; a busy chat writes more in 10 s, so this many lists are read at most. */
    static final int KICK_PAGES = 8;

    interface KickPages {
        /** The newest lines, or those before {@code cursor}. */
        org.json.JSONObject read(String cursor) throws Exception;
    }

    /** Kick's newest lines, oldest first, going back until they meet the ones already {@code seen}, so none is skipped. */
    static java.util.List<org.json.JSONObject> kickLines(KickPages pages, java.util.function.Predicate<String> seen, int most) throws Exception {
        java.util.Map<String, org.json.JSONObject> lines = new java.util.LinkedHashMap<>();
        String cursor = "";
        for (int n = 0; n < most; n++) {
            org.json.JSONObject o;
            try {
                o = pages.read(cursor);
            } catch (Exception e) {
                if (n == 0) throw e;
                break; // the newer ones are still worth showing
            }
            org.json.JSONObject data = o.optJSONObject("data");
            org.json.JSONArray arr = data == null ? null : data.optJSONArray("messages");
            boolean met = false, more = false;
            for (int i = 0; arr != null && i < arr.length(); i++) {
                org.json.JSONObject m = arr.optJSONObject(i);
                if (m == null) continue;
                String id = J.str(m, "id");
                if (seen.test(id)) met = true;
                if (lines.put(id, m) == null) more = true;
            }
            String next = data == null ? "" : J.str(data, "cursor");
            if (met || !more || next.isEmpty() || next.equals(cursor)) break;
            cursor = next;
        }
        java.util.List<org.json.JSONObject> list = new java.util.ArrayList<>(lines.values());
        java.util.Collections.sort(list, (x, y) -> J.str(x, "created_at").compareTo(J.str(y, "created_at")));
        return list;
    }

    /** Kick's lines last this much longer than the usual time between batches: the next one is seldom right on time. */
    static final long KICK_SLACK_MS = 1500;

    /**
     * Time between a batch's lines, the first at {@code base}: spread until just after the next batch is expected, so
     * one runs into the other without a pause. Whatever the last batch had left over is taken off, so it never adds up.
     */
    /** Where a new batch of Kick lines starts: after the last one still due, unless that's more than a batch behind (then now). */
    static long kickBase(long now, long lastDue, long span) {
        long base = Math.max(now, lastDue);
        return base - now > span + KICK_SLACK_MS ? now : base;
    }

    static long kickSpacing(long now, long base, long span, int fresh) {
        return Math.max(0, Math.min(3000, (now + span + KICK_SLACK_MS - base) / fresh));
    }

    /** When the last Kick line is due on screen. */
    private volatile long kickDue;

    private void runKick(Channel c0, int myGen) {
        int failures = 0, quiet = 0;
        long numeric = c0.numericId;
        boolean first = true; // joining, or coming back after a pause: the newest list only, and just what wasn't shown before
        long waitMs = KICK_POLL_MS;
        String[] cacheInfo = new String[2]; // the reply's Cache-Control and Age
        long lastBatch = 0, gapMs = 0; // when the last new lines came, and the usual time between batches
        while (ircActive && myGen == gen && !a.isFinishing() && !a.isDestroyed()) {
            try {
                if (numeric == 0) numeric = Provider.of(Service.KICK).channel(c0.id).numericId;
                String url = KickProvider.SITE + "/api/v2/channels/" + numeric + "/messages";
                java.util.List<org.json.JSONObject> list = kickLines(cursor -> cursor.isEmpty() ? Http.getCachedJson(url, cacheInfo)
                        : Http.getJsonObject(url + "?cursor=" + Http.enc(cursor)), seen::has, first ? 1 : KICK_PAGES);
                int skip = first ? Math.max(0, list.size() - JOIN_LINES) : 0; // on joining, just the last few
                int fresh = 0;
                for (int i = skip; i < list.size(); i++) if (!seen.has(J.str(list.get(i), "id"))) fresh++;
                quiet = fresh == 0 ? quiet + 1 : 0;
                waitMs = kickWait(cacheInfo[0], cacheInfo[1], quiet);
                long now = android.os.SystemClock.uptimeMillis();
                if (fresh > 0 && !first) {
                    long gap = Math.max(KICK_POLL_MS, Math.min(15_000, now - lastBatch));
                    gapMs = gapMs == 0 ? gap : (gapMs * 2 + gap) / 3; // steadied: one late batch doesn't swing it
                }
                if (fresh > 0) lastBatch = now;
                long span = gapMs == 0 ? KICK_POLL_MS : gapMs;
                long base = kickBase(now, kickDue, span);
                long spacing = first || fresh == 0 ? 0 : kickSpacing(now, base, span, fresh);
                int n = 0;
                for (int i = 0; i < list.size(); i++) {
                    org.json.JSONObject m = list.get(i);
                    String id = J.str(m, "id");
                    if (id.isEmpty() || !firstTime(id, myGen)) continue;
                    if (i < skip) continue;
                    ChatSource.Message x = KickProvider.chatLine(m);
                    if (x == null) continue;
                    long due = base + spacing * n++;
                    kickDue = due;
                    post(x.user, x.color, x.parts, x.badges, Service.KICK, c0.id, myGen, due, null, counted(first, x.roles), NO_SUPPORT, x.reply);
                }
                first = false;
                failures = 0;
            } catch (Exception ignored) {
                failures++;
            }
            try {
                Thread.sleep(failures == 0 ? waitMs
                        : Math.min(15_000, KICK_POLL_MS * (1L << Math.min(3, failures))));
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    /** Odysee: its live chat is the live stream's comments, checked every 2 s; each shown once, oldest first. */
    private static final long ODYSEE_POLL_MS = 2000;
    private static final java.util.regex.Pattern LEADING_AT = java.util.regex.Pattern.compile("^@");
    static final java.util.regex.Pattern ODYSEE_STICKER = java.util.regex.Pattern.compile("<stkr>(:[^<]*:)<stkr>"), SPACES = java.util.regex.Pattern.compile("\\s+"),
            HEX6 = java.util.regex.Pattern.compile("[0-9a-fA-F]{6}");

    /** A message on one line: every run of spaces and line breaks is one space, none at the ends. */
    static String oneSpaced(String s) {
        return SPACES.matcher(s).replaceAll(" ").trim();
    }

    /**
     * A chat read every {@code pollMs} (Odysee, YouTube): where a batch's lines start, after the last one still due,
     * unless that has fallen more than two reads behind (then one read from now).
     */
    static long pollBase(long now, long lastDue, long pollMs) {
        long base = Math.max(now, lastDue);
        return base - now > pollMs * 2 ? now + pollMs : base;
    }

    /** …and the time between its {@code fresh} lines: spread over one read's time, {@code most} at the most; nothing to spread for none. */
    static long pollSpacing(long pollMs, int fresh, long most) {
        return fresh <= 0 ? 0 : Math.min(most, pollMs / fresh);
    }

    private void runOdysee(Channel c0, int myGen) {
        int failures = 0;
        boolean first = true;
        long due = 0;
        while (ircActive && myGen == gen && !a.isFinishing() && !a.isDestroyed()) {
            try {
                org.json.JSONArray arr = OdyseeProvider.chat(c0.liveVideoId, 40);
                java.util.List<org.json.JSONObject> list = new java.util.ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject m = arr.optJSONObject(i);
                    if (m != null && !m.optBoolean("is_hidden")) list.add(m);
                }
                java.util.Collections.sort(list, (x, y) -> Long.compare(x.optLong("timestamp"), y.optLong("timestamp")));
                int skip = first ? Math.max(0, list.size() - JOIN_LINES) : 0;
                int fresh = 0;
                for (int i = skip; i < list.size(); i++) if (!seen.has(J.str(list.get(i), "comment_id"))) fresh++;
                long now = android.os.SystemClock.uptimeMillis();
                long base = pollBase(now, due, ODYSEE_POLL_MS);
                long spacing = first ? 0 : pollSpacing(ODYSEE_POLL_MS, fresh, 800);
                int n = 0;
                for (int i = 0; i < list.size(); i++) {
                    org.json.JSONObject m = list.get(i);
                    String id = J.str(m, "comment_id");
                    if (id.isEmpty() || !firstTime(id, myGen) || i < skip) continue;
                    String user = LEADING_AT.matcher(J.str(m, "channel_name")).replaceFirst("");
                    if (user.isEmpty()) user = "Anonymous";
                    ChatStats cs = statsFor(first);
                    double tip = m.optDouble("support_amount", 0);
                    // Tips in dollars count towards Support earnings (LBC tips ended in 2025: counted, not priced)
                    if (cs != null && cs.on() && tip > 0) cs.support("Tips", 1, m.optBoolean("is_fiat") ? Math.round(tip * 100) : 0);
                    // Stickers come as <stkr>:NAME:<stkr>: the code alone, as an emote's.
                    String text = oneSpaced(ODYSEE_STICKER.matcher(J.str(m, "comment")).replaceAll("$1"));
                    String label = Support.odysee(tip, m.optBoolean("is_fiat"));
                    if (text.isEmpty() && label == null) continue;
                    due = base + spacing * n++;
                    int[] kind = new int[1];
                    java.util.List<Emotes.Part> parts = Support.line(label, Emotes.odyseeParts(text), kind);
                    post(user, parseColor("", user), parts, null, Service.ODYSEE, c0.id, myGen, due, null, counted(first, kind[0] == SUPPORT_ONLY ? ChatStats.NOT_COUNTED : 0), kind[0], null);
                }
                first = false;
                failures = 0;
            } catch (Exception ignored) {
                failures++;
            }
            try {
                Thread.sleep(failures == 0 ? ODYSEE_POLL_MS : Math.min(15_000, ODYSEE_POLL_MS * (1L << Math.min(3, failures))));
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    /** A YouTube reply waits this long at most for the message it answers. */
    private static final int YT_REPLY_WAIT_MS = 2500;

    /**
     * YouTube: its own live chat page, kept out of sight, is read for new messages twice a second; they show
     * in Sidestream's chat like every other service. Standard emoji become text, channel emoji pictures.
     */
    static String ytRead(boolean joining, boolean shown) {
        return "window.__rwQ={join:" + joining + ",lines:" + shown + "};" + YT_READ;
    }

    static final String YT_READ = "(function(){var d=document,out=[],Q=window.__rwQ||{},wait=0;"
            // Who and what a line answers: YouTube names the person on a button, and gives their message (a Super Chat:
            // only those can be answered) when asked for the thread. The line waits for it, the others go on.
            + "function answers(e,id){if(e.__rrId===id)return e.__rr;e.__rrId=id;e.__rr=null;"
            + "var D=e.data||(e.polymerController||{}).data||{},bs=D.beforeContentButtons||[],b=null;"
            + "for(var k=0;k<bs.length;k++){var v=bs[k].buttonViewModel;if(v&&v.iconName=='MESSAGE')b=v;}if(!b||!b.title)return null;"
            + "var r=e.__rr={u:b.title,p:[],at:Date.now()};"
            + "try{var ep=b.onTap.innertubeCommand.showEngagementPanelEndpoint;"
            + "fetch('/youtubei/v1/get_panel?prettyPrint=false',{method:'POST',headers:{'Content-Type':'application/json'},"
            + "body:JSON.stringify({context:window.ytcfg.get('INNERTUBE_CONTEXT'),panelId:ep.identifier.tag,params:ep.globalConfiguration.params})})"
            + ".then(function(x){return x.json();}).then(function(o){var m=null;(function look(n){if(m||!n||typeof n!='object')return;"
            + "var s=n.liveChatItemDisplayRenderer;if(s&&s.item){m=s.item[Object.keys(s.item)[0]];return;}for(var k in n)look(n[k]);})(o);"
            + "var runs=m&&m.message&&m.message.runs||[];for(var k=0;k<runs.length;k++){var j=runs[k].emoji,t=j&&j.image&&j.image.thumbnails;"
            + "if(!j)r.p.push([runs[k].text||'']);else if(!j.isCustomEmoji)r.p.push([j.emojiId||'']);else if(t&&t.length)r.p.push([(j.shortcuts||[''])[0],t[t.length-1].url]);}"
            + "if(!runs.length&&m&&m.purchaseAmountText)r.p.push([m.purchaseAmountText.simpleText||'']);r.done=1;}).catch(function(){r.done=1;});}catch(x){r.done=1;}return r;}"
            + "var els=d.querySelectorAll('yt-live-chat-text-message-renderer,yt-live-chat-paid-message-renderer');"
            + "if(Q.lines)for(var i=Q.join?Math.max(0,els.length-" + JOIN_LINES + "):0;i<els.length;i++){var e=els[i];if(e.__rw===(e.id||true))continue;"
            + "var re=answers(e,e.id);e.__wait=!!re&&!re.done&&Date.now()-re.at<" + YT_REPLY_WAIT_MS + ";if(e.__wait)wait++;}"
            + "if(Q.join&&wait)return JSON.stringify({o:[],w:wait,ok:true});" // on joining they all come together, in their order
            + "for(var i=0;i<els.length;i++){var e=els[i],id=e.id;if(e.__rw===(id||true)||(Q.lines&&!Q.join&&e.__wait))continue;e.__rw=id||true;"
            + "var re=e.__rrId===id?e.__rr:null;"
            + "var an=e.querySelector('#author-name'),name='';if(an)for(var n=an.firstChild;n;n=n.nextSibling)if(n.nodeType==3)name+=n.nodeValue;"
            + "var m=e.querySelector('#message'),p=[];if(m)for(var n=m.firstChild;n;n=n.nextSibling){"
            + "if(n.nodeType==3)p.push([n.nodeValue]);else if(n.tagName=='IMG'){var al=n.alt||'';"
            + "if(al&&/^[^a-z0-9:]*$/i.test(al))p.push([al]);else if(n.src&&n.src.indexOf('http')==0)p.push([n.getAttribute('shared-tooltip-text')||al,n.src]);}"
            + "else p.push([n.textContent||'']);}"
            + "var am=e.querySelector('#purchase-amount,#purchase-amount-chip'),ph=e.querySelector('#author-photo img');"
            + "out.push({id:id,u:name.trim(),t:e.getAttribute('author-type')||'',p:p,paid:e.tagName.toLowerCase().indexOf('paid-message')>=0,a:am?am.textContent.trim():'',"
            + "ph:ph&&ph.src&&ph.src.indexOf('https://')==0?ph.src:'',r:re?{u:re.u,p:re.p}:null});}"
            // Support that isn't a chat line (for Chat stats): Super Stickers, memberships and gifted memberships.
            + "var xs=d.querySelectorAll('yt-live-chat-paid-sticker-renderer,yt-live-chat-membership-item-renderer,ytd-sponsorships-live-chat-gift-purchase-announcement-renderer');"
            + "for(var i=0;i<xs.length;i++){var e=xs[i];if(e.__rw===(e.id||true))continue;e.__rw=e.id||true;var tg=e.tagName.toLowerCase();"
            + "var an=e.querySelector('#author-name'),mm=e.querySelector('#message'),am=e.querySelector('#purchase-amount-chip,#purchase-amount'),gt=e.querySelector('#primary-text,#header-primary-text'),g=((gt||mm||e).textContent||'').replace(an?an.textContent:'','').match(/\\b(\\d+)\\b/);"
            + "out.push({id:e.id,k:tg.indexOf('sticker')>=0?'sticker':tg.indexOf('gift')>=0?'gift':'member',u:an?an.textContent.trim():'',"
            + "t:e.getAttribute('author-type')||'',x:mm?mm.textContent.trim():'',a:am?am.textContent.trim():'',g:g?+g[1]:1});}"
            + "return JSON.stringify({o:out,w:wait,ok:!!d.querySelector('yt-live-chat-item-list-renderer')});})()";
    private static final long YOUTUBE_POLL_MS = 500;

    /**
     * A page that has to load before its chat can be read: one that failed to (no network yet as the TV wakes, say) is
     * loaded again after a wait, longer each time, as the other chats connect again.
     */
    static final class PageLoad {
        private final Workers.Backoff backoff = new Workers.Backoff(2000, 30_000);
        private boolean failed;

        /** Loading now: a failure from before is over. */
        synchronized void loading() {
            failed = false;
        }

        synchronized void failed() {
            failed = true;
        }

        /** How long until it's loaded again, or -1 when it didn't fail (said once for each failure). */
        synchronized long again() {
            if (!failed) return -1;
            failed = false;
            return backoff.next();
        }

        synchronized void worked() {
            backoff.worked();
        }
    }

    private final PageLoad pageLoad = new PageLoad();

    /** The chat page can be there a moment before its first lines: this many empty reads, and nothing was said before joining. */
    static final int JOIN_READS = 4;

    /** Whether the next lines are still those from before joining (shown, not counted: {@link #counted}). */
    static boolean stillJoining(boolean first, boolean lines, int emptyReads) {
        return first && !lines && emptyReads < JOIN_READS;
    }

    private void runYouTube(Channel c0, int myGen) {
        String url = "https://www.youtube.com/live_chat?v=" + Http.enc(c0.liveVideoId) + "&dark_theme=1";
        Runnable load = () -> {
            if (web == null || myGen != gen || !ircActive) return;
            loaded = url;
            pageLoad.loading();
            web.loadUrl(url);
        };
        main.post(load);
        boolean first = true;
        long due = 0;
        int quiet = 0;
        while (ircActive && myGen == gen && !a.isFinishing() && !a.isDestroyed()) {
            try {
                // A quiet chat is read less often (up to every 2 s); the first new line brings it back to every half second.
                Thread.sleep(YOUTUBE_POLL_MS * (quiet >= 8 ? 4 : quiet >= 3 ? 2 : 1));
                long again = pageLoad.again();
                if (again >= 0) {
                    Thread.sleep(again);
                    main.post(load);
                    continue;
                }
            } catch (InterruptedException e) {
                break;
            }
            final String[] res = new String[1];
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            final boolean joining = first;
            main.post(() -> {
                if (web == null || myGen != gen || !url.equals(loaded)) {
                    done.countDown();
                    return;
                }
                web.evaluateJavascript(ytRead(joining, lines), r -> {
                    res[0] = r;
                    done.countDown();
                });
            });
            try {
                if (!done.await(5, java.util.concurrent.TimeUnit.SECONDS) || res[0] == null) continue;
            } catch (InterruptedException e) {
                break;
            }
            try {
                org.json.JSONObject o = new org.json.JSONObject(String.valueOf(new org.json.JSONTokener(res[0]).nextValue()));
                if (!o.optBoolean("ok")) continue; // still loading
                pageLoad.worked();
                org.json.JSONArray arr = o.optJSONArray("o");
                if (arr == null || arr.length() == 0) {
                    if (o.optInt("w") > 0) { // a reply waits for what it answers: not a quiet chat
                        quiet = 0;
                        continue;
                    }
                    first = stillJoining(first, false, ++quiet);
                    continue;
                }
                quiet = 0;
                int skip = first ? Math.max(0, arr.length() - JOIN_LINES) : 0; // on joining, just the last few
                long now = android.os.SystemClock.uptimeMillis();
                long base = pollBase(now, due, YOUTUBE_POLL_MS);
                int fresh = arr.length() - skip;
                long spacing = first ? 0 : pollSpacing(YOUTUBE_POLL_MS, fresh, 600);
                int n = 0;
                for (int i = skip; i < arr.length(); i++) {
                    org.json.JSONObject m = arr.optJSONObject(i);
                    if (m == null) continue;
                    // The page was loaded again (after a pause): its lines from before are there again, and were shown.
                    if (!firstTime(J.str(m, "id"), myGen)) continue;
                    ChatStats cs = statsFor(first);
                    if (cs != null && myGen == gen) cs.youTube(m, 0); // counted here: support, roles and all
                    ChatSource.Message line = youTubeMessage(m);
                    if (line == null) continue;
                    due = base + spacing * n++;
                    post(line.user, line.color, line.parts, line.badges, Service.YOUTUBE, c0.id, myGen, due, null, ChatStats.NOT_COUNTED, line.support, line.reply);
                }
                first = stillJoining(first, true, 0);
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * One line read off YouTube's chat page ({@link #YT_READ}), live or replay: name, YouTube's own colours, profile
     * picture, words and emoji pictures, and support; null when there's nothing to show.
     */
    static ChatSource.Message youTubeMessage(org.json.JSONObject m) {
        String user = youTubeName(m);
        if (user.isEmpty()) return null;
        java.util.List<Emotes.Part> parts = new java.util.ArrayList<>();
        String support = Support.youTube(J.str(m, "k"), J.str(m, "a"), m.optLong("g", 1));
        if (!J.str(m, "k").isEmpty() && !J.str(m, "x").isEmpty()) parts.add(new Emotes.Part(J.str(m, "x"), null)); // a member's or sticker's words
        parts.addAll(youTubeParts(m));
        int[] kind = new int[1];
        parts = Support.line(support, parts, kind);
        if (parts.isEmpty()) return null;
        String type = J.str(m, "t");
        ChatSource.Message out = new ChatSource.Message();
        out.id = J.str(m, "id");
        out.user = user;
        // YouTube's own colours for the channel owner, moderators and members.
        out.color = "owner".equals(type) ? 0xFFFFD600 : "moderator".equals(type) ? 0xFF5E84F1
                : "member".equals(type) ? 0xFF2BA640 : parseColor("", user);
        out.parts = parts;
        out.text = textOf(parts);
        out.badges = Badges.withAvatar(J.str(m, "ph"), null, user, out.color);
        out.support = kind[0];
        org.json.JSONObject to = m.optJSONObject("r");
        if (to != null) out.reply = ChatReply.of(J.str(to, "u"), youTubeParts(to));
        return out;
    }

    /** Who wrote a line read off YouTube's chat page, without the @ of a handle. */
    static String youTubeName(org.json.JSONObject m) {
        return LEADING_AT.matcher(J.str(m, "u")).replaceFirst("");
    }

    /** What was said in a line read off YouTube's chat page ({@code p}: [[text, picture?]…]): words, and emoji pictures. */
    static java.util.List<Emotes.Part> youTubeParts(org.json.JSONObject m) {
        java.util.List<Emotes.Part> parts = new java.util.ArrayList<>();
        org.json.JSONArray p = m.optJSONArray("p");
        for (int k = 0; p != null && k < p.length(); k++) {
            org.json.JSONArray q = p.optJSONArray(k);
            if (q == null) continue;
            String text = q.optString(0, "");
            String pic = q.length() > 1 ? q.optString(1, null) : null;
            if (pic != null) parts.add(new Emotes.Part(text, pic));
            else if (!text.isEmpty()) parts.add(new Emotes.Part(text, null));
        }
        return parts;
    }

    /** Rumble: its chat page's feed, one line for each batch of messages. It says something at least every 25 s. */
    private volatile java.net.HttpURLConnection rumbleFeed;
    private static final int RUMBLE_SILENCE_MS = 60_000;

    private void runRumble(Channel c0, int myGen) {
        Workers.Backoff backoff = new Workers.Backoff(2000, 30_000);
        String chatId = null;
        java.util.Map<String, String> badges = new java.util.HashMap<>();
        while (ircActive && myGen == gen && !a.isFinishing() && !a.isDestroyed()) {
            java.net.HttpURLConnection feed = null;
            try {
                if (chatId == null) chatId = RumbleProvider.chatId(c0.liveVideoId);
                if (chatId.isEmpty()) { // no chat on this stream
                    main.post(() -> {
                        if (myGen == gen) setVisible(false);
                    });
                    return;
                }
                Emotes.preload(Service.RUMBLE, chatId, this);
                Emotes.awaitLists(Service.RUMBLE, chatId, FIRST_LISTS_MS); // its emotes, before the feed is opened: nothing waits behind this
                feed = Http.openFeed(RumbleProvider.chatFeed(chatId), RUMBLE_SILENCE_MS);
                rumbleFeed = feed;
                try (BufferedReader in = new BufferedReader(new InputStreamReader(feed.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while (ircActive && myGen == gen && (line = in.readLine()) != null) {
                        Stats.chatBytes(line.length() + 1);
                        if (!line.startsWith("data:")) continue;
                        rumbleLines(new org.json.JSONObject(line.substring(5)), chatId, badges, myGen);
                        backoff.worked();
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (feed != null) feed.disconnect();
                if (rumbleFeed == feed) rumbleFeed = null;
            }
            if (!ircActive || myGen != gen || !backoff.pause()) break;
        }
    }

    private void rumbleLines(org.json.JSONObject event, String chatId, java.util.Map<String, String> badges, int myGen) {
        org.json.JSONObject data = event.optJSONObject("data");
        if (data == null) return;
        org.json.JSONObject config = data.optJSONObject("config"), known = config == null ? null : config.optJSONObject("badges");
        if (known != null) {
            for (java.util.Iterator<String> it = known.keys(); it.hasNext(); ) {
                String name = it.next();
                org.json.JSONObject b = known.optJSONObject(name), icons = b == null ? null : b.optJSONObject("icons");
                String icon = icons == null ? "" : J.first(J.str(icons, "96"), J.str(icons, "48"));
                if (icon.startsWith("/")) badges.put(name, RumbleProvider.SITE + icon);
            }
        }
        org.json.JSONArray messages = data.optJSONArray("messages");
        if (messages == null) return;
        java.util.Map<String, org.json.JSONObject> users = byId(data.optJSONArray("users")), channels = byId(data.optJSONArray("channels"));
        // On joining (or coming back), just the last few lines of what was said before.
        boolean init = "init".equals(J.str(event, "type")), joining;
        int skip = init ? Math.max(0, messages.length() - JOIN_LINES) : 0;
        joining = init && seen.isEmpty(); // coming back (a reconnect) sends them again: only new ones show then
        for (int i = 0; i < messages.length(); i++) {
            org.json.JSONObject m = messages.optJSONObject(i);
            if (m == null || !firstTime(J.str(m, "id"), myGen)) continue;
            if (i < skip) continue;
            org.json.JSONObject user = users.get(m.optString("user_id"));
            org.json.JSONObject as = channels.get(m.optString("channel_id")); // written as one of their channels
            String name = J.first(as == null ? "" : J.str(as, "username"), user == null ? "" : J.str(user, "username"));
            String text = oneSpaced(J.str(m, "text"));
            org.json.JSONObject rant = m.optJSONObject("rant");
            int cents = rant == null ? 0 : rant.optInt("price_cents");
            if (name.isEmpty() || (text.isEmpty() && cents == 0)) continue;
            ChatStats cs = statsFor(joining);
            if (cs != null && cs.on() && cents > 0) cs.support("Rants", 1, cents);
            // A rant with nothing said is support only; with words it's a message too.
            int roles = counted(joining, text.isEmpty() ? ChatStats.NOT_COUNTED
                    : ChatStats.rumbleRoles(user == null ? null : user.optJSONArray("badges"), user != null && user.optBoolean("is_follower")));
            int[] kind = new int[1];
            java.util.List<Emotes.Part> parts = Support.line(Support.dollars(cents), text.isEmpty() ? null : Emotes.rumbleParts(text, chatId), kind);
            String picture = J.first(as == null ? "" : J.str(as, "image.1"), user == null ? "" : J.str(user, "image.1"));
            int color = parseColor(user == null ? "" : J.str(user, "color"), name);
            post(name, color, parts,
                    Badges.withAvatar(picture, Badges.rumble(user == null ? null : user.optJSONArray("badges"), badges), name, color), Service.RUMBLE, chatId, myGen, 0, null, roles, kind[0], null);
        }
    }

    private static java.util.Map<String, org.json.JSONObject> byId(org.json.JSONArray list) {
        java.util.Map<String, org.json.JSONObject> out = new java.util.HashMap<>();
        for (int i = 0; list != null && i < list.length(); i++) {
            org.json.JSONObject o = list.optJSONObject(i);
            if (o != null) out.put(o.optString("id"), o);
        }
        return out;
    }

    /** Vaughn: its chat server over a WebSocket, signed in as a guest (developer.vaughnsoft.com). */
    private volatile WebSocketLite vaughnWs;

    private void runVaughn(Channel c0, int myGen) {
        String chan = "#vl-" + VaughnProvider.clean(c0.id);
        Workers.Backoff backoff = new Workers.Backoff(2000, 15_000);
        while (ircActive && myGen == gen && !a.isFinishing() && !a.isDestroyed()) {
            WebSocketLite ws = null;
            try {
                ws = new WebSocketLite(VaughnProvider.chatServer(c0.id), "/mvn", QUIET_MS);
                vaughnWs = ws;
                ws.send("MVN AUTH guest");
                java.util.List<String[]> history = new java.util.ArrayList<>();
                boolean joined = false;
                backoff.worked();
                while (ircActive && myGen == gen) {
                    String msg = ws.receiveOrQuiet();
                    if (msg == null) { // nobody spoke: is the server there? Only a second silence connects anew.
                        if (!ws.ask(null)) break;
                        continue;
                    }
                    msg = msg.replace("\0", "").trim();
                    for (String line : msg.split("\n")) {
                        line = line.trim();
                        if (line.isEmpty()) continue;
                        if (line.equals("PING")) {
                            ws.send("PONG");
                        } else if (!joined && line.startsWith("ACK")) {
                            ws.send("JOIN " + chan);
                            joined = true;
                        } else if (line.equals("MVN HISTORYEND")) {
                            // On joining, just the last few lines of what was said before; coming back, only those after the last one shown.
                            java.util.List<String> said = new java.util.ArrayList<>();
                            for (String[] h : history) said.add(vaughnKey(h));
                            int from;
                            synchronized (seen) {
                                from = myGen == gen ? newFrom(new java.util.ArrayList<>(vaughnShown), said) : said.size();
                            }
                            for (int i = Math.max(from, history.size() - JOIN_LINES); i < history.size(); i++) vaughnPost(history.get(i), c0, myGen, true);
                            history.clear();
                        } else {
                            String[] m = vaughnLine(line, chan);
                            if (m == null) continue;
                            if (m[2] != null) history.add(m);
                            else vaughnPost(m, c0, myGen, false);
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (ws != null) ws.close();
                if (vaughnWs == ws) vaughnWs = null;
            }
            if (!ircActive || myGen != gen || !backoff.pause()) break;
        }
    }

    /** A chat connection with nothing said for this long is asked whether it's still there (Vaughn, Twitch). */
    private static final int QUIET_MS = 90_000;
    /** Vaughn's lines have no ids: the last few shown, by who said what, tell where its history was left off. */
    private final java.util.ArrayDeque<String> vaughnShown = new java.util.ArrayDeque<>();
    private static final int VAUGHN_CONTEXT = 6;

    private static String vaughnKey(String[] m) {
        return m[0] + "\n" + m[1];
    }

    /**
     * Where the lines not shown yet begin in {@code history} (what a chat says was said before, oldest first), given
     * the last lines {@code shown} (oldest first): after the newest place where history runs the same as the end of
     * what was shown. Nothing shown yet, or history doesn't reach back to it: all of it (0).
     */
    static int newFrom(java.util.List<String> shown, java.util.List<String> history) {
        int n = shown.size();
        if (n == 0) return 0;
        for (int k = history.size() - 1; k >= 0; k--) {
            int same = 0;
            while (same < n && k - same >= 0 && history.get(k - same).equals(shown.get(n - 1 - same))) same++;
            if (same == n || (same > 0 && k - same < 0)) return k + 1; // all of it matched, or as far back as history goes
        }
        return 0;
    }

    /**
     * A Vaughn chat line ("name;color;…;id CHAT #vl-x :text", or a HISTORY line from before joining) as
     * {user, text, history?}; null for anything else.
     */
    private static String[] vaughnLine(String line, String chan) {
        String low = chan.toLowerCase(Locale.ROOT);
        int at = line.indexOf(" CHAT " + low + " :");
        String marker = " CHAT " + low + " :";
        boolean hist = false;
        if (at < 0) {
            at = line.indexOf(" PRIVMSG " + low + " :");
            marker = " PRIVMSG " + low + " :";
        }
        if (at < 0) {
            int h = line.indexOf(" HISTORY ");
            int t = h < 0 ? -1 : line.indexOf(" " + low + " :", h);
            if (t < 0) return null;
            at = h;
            marker = line.substring(h, t + low.length() + 3);
            hist = true;
        }
        String info = line.substring(0, at), text = line.substring(at + marker.length());
        String user = info.split(";", 2)[0].trim();
        if (user.isEmpty() || user.startsWith(":") || user.equalsIgnoreCase("vn")) return null;
        // The site's own notices: who came and went.
        if (user.equalsIgnoreCase("vaughn") && text.trim().startsWith("->")) return null;
        text = text.replace("&semi;", ";").replace("&#034;", "\"").replace("&quot;", "\"").replace("&#039;", "'")
                .replace("&#096;", "`").replace("&#092;", "\\").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim();
        if (text.isEmpty() || text.equals("<purged message>")) return null;
        String[] parts = info.split(";");
        String color = parts.length > 1 ? parts[1].trim() : "";
        return new String[]{user, text, hist ? "h" : null, color};
    }

    private void vaughnPost(String[] m, Channel c0, int myGen, boolean saidBefore) {
        int color;
        try {
            color = m[3].isEmpty() ? parseColor("", m[0]) : Color.parseColor(HEX6.matcher(m[3]).matches() ? "#" + m[3] : m[3]);
        } catch (Exception e) {
            color = parseColor("", m[0]);
        }
        synchronized (seen) {
            if (myGen != gen) return;
            vaughnShown.addLast(vaughnKey(m));
            if (vaughnShown.size() > VAUGHN_CONTEXT) vaughnShown.removeFirst();
        }
        post(m[0], color, Emotes.vaughnParts(m[1]), null, Service.VAUGHN, c0.id, myGen, 0, null, counted(saidBefore, 0));
    }

    /** Turns the channel's emote words into pictures (off the chat thread), then shows the line. */
    /**
     * Lines said before chat was joined (the last few shown on joining) show but aren't counted: Chat stats count from
     * when chat was joined, so they aren't counted twice on coming back to live after a rewind, nor for a raid's
     * channel before you got there. {@code roles}: as for {@link #post}.
     */
    static int counted(boolean saidBefore, int roles) {
        return saidBefore ? ChatStats.NOT_COUNTED : roles;
    }

    /** The stats a line's support (or YouTube's whole line) is counted in: none for one said before joining ({@link #counted}). */
    private ChatStats statsFor(boolean saidBefore) {
        return saidBefore ? null : stats;
    }

    private void post(String user, int color, java.util.List<Emotes.Part> parts, java.util.List<Emotes.Part> badges,
                      Service service, String channelId, int myGen, long dueAt, String[] twitch, int roles) {
        post(user, color, parts, badges, service, channelId, myGen, dueAt, twitch, roles, NO_SUPPORT, null);
    }

    /**
     * {@code twitch}: a Twitch line's {message id, lower-case login, send time}, or null. {@code roles}: see {@link ChatStats}.
     * {@code support}: {@link #NO_SUPPORT}, {@link #WITH_SUPPORT} or {@link #SUPPORT_ONLY} (see {@link Support}).
     * {@code reply}: the message it answers, or null.
     */
    private void post(String user, int color, java.util.List<Emotes.Part> parts, java.util.List<Emotes.Part> badges,
                      Service service, String channelId, int myGen, long dueAt, String[] twitch, int roles, int support, ChatReply reply) {
        ChatStats cs = roles == ChatStats.NOT_COUNTED ? null : stats;
        if (cs != null && myGen == gen) cs.message(user, roles, 0);
        if (pending.get() > MAX_WAITING) return; // hopelessly behind: skip rather than grow forever
        pending.incrementAndGet();
        try {
            render.execute(() -> {
                boolean behind = rushed(pending.getAndDecrement(), dueAt - android.os.SystemClock.uptimeMillis());
                if (myGen != gen) return;
                // Nothing here asks the network: a line is drawn with the lists and pictures already on this device,
                // and what's missing comes into it afterwards (Emotes.fill). Only a chat's very first lines wait, a
                // moment at most, for the channel's lists that are already loading.
                String key = service.name() + ":" + channelId;
                if (!key.equals(listsFor)) {
                    listsFor = key;
                    Emotes.awaitLists(service, channelId, FIRST_LISTS_MS);
                }
                java.util.Map<String, String> w = Emotes.wordsNow(service, channelId);
                java.util.List<Emotes.Part> all = Support.pictured(Emotes.withWords(parts, w), service, channelId);
                if (cs != null) cs.emotes(all);
                Emotes.Rendered r = Emotes.render(all, behind ? Emotes.Load.MEMORY : Emotes.Load.LOCAL, // behind: not even the disk
                        Badges.resolve(badges, channelId, false), store.chatAvatars(), ChatReply.withWords(reply, w));
                Runnable show = () -> {
                    if (myGen != gen || nativePanel == null || a.isFinishing() || a.isDestroyed()) return;
                    appendNative(user, color, r, twitch, support);
                };
                if (dueAt > android.os.SystemClock.uptimeMillis()) main.postAtTime(show, dueAt);
                else main.post(show);
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            pending.decrementAndGet();
        }
    }

    /** Room for two of Kick's largest batches (25 lines a list). */
    static final int MAX_WAITING = 2 * 25 * KICK_PAGES;

    /** No time to wait for new emote pictures: many lines are waiting and this one is due (nearly) now. */
    static boolean rushed(int waiting, long dueInMs) {
        return waiting > 15 && dueInMs < 1000;
    }

    /** Lines waiting to be drawn. */
    private final java.util.concurrent.atomic.AtomicInteger pending = new java.util.concurrent.atomic.AtomicInteger();

    private void stopIrc() {
        ircActive = false;
        if (stats != null) stats.reading(false);
        if (web != null && loaded != null && loaded.contains("youtube.com/live_chat")
                && android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            web.loadUrl("about:blank");
            loaded = null;
        }
        WebSocketLite ws = vaughnWs;
        vaughnWs = null;
        if (ws != null) ws.close();
        if (kickSupport != null) kickSupport.close();
        kickSupport = null;
        java.net.HttpURLConnection feed = rumbleFeed;
        rumbleFeed = null;
        if (feed != null) new Thread(feed::disconnect, "rumble-close").start(); // not on the main thread, like the socket below
        Socket s = ircSocket;
        ircSocket = null;
        if (s != null) {
            // Closing TLS talks to the server, which Android forbids on the main thread.
            new Thread(() -> {
                try {
                    s.close();
                } catch (Exception ignored) {
                }
            }, "irc-close").start();
        }
        Thread t = ircThread;
        ircThread = null;
        if (t != null) t.interrupt();
    }

    private void runIrc(String login, int myGen) {
        Random rnd = new Random();
        Workers.Backoff backoff = new Workers.Backoff(2000, 15_000);
        while (ircActive && myGen == gen && !a.isFinishing() && !a.isDestroyed()) {
            Socket sock = null;
            try {
                sock = WebSocketLite.tls("irc.chat.twitch.tv", 6697, QUIET_MS);
                ircSocket = sock;
                BufferedWriter out = new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8));
                WebSocketLite.Lines in = new WebSocketLite.Lines(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
                out.write("CAP REQ :twitch.tv/tags twitch.tv/commands\r\n"); // commands: moderator removals (CLEARMSG, CLEARCHAT)
                out.write("PASS SCHMOOPIIE\r\n");
                out.write("NICK justinfan" + (10000 + rnd.nextInt(89999)) + "\r\n");
                out.write("JOIN #" + login + "\r\n");
                out.flush();
                backoff.worked();
                // Twitch asks "PING" only every few minutes: a quiet channel is asked instead of connected anew, which
                // would lose what's said while it reconnects.
                WebSocketLite.Quiet quiet = new WebSocketLite.Quiet();
                while (ircActive && myGen == gen) {
                    String line;
                    try {
                        line = in.readLine();
                    } catch (java.net.SocketTimeoutException silent) {
                        if (!quiet.ask()) break; // asked already, and still nothing: gone
                        out.write("PING :sidestream\r\n");
                        out.flush();
                        continue;
                    }
                    if (line == null) break;
                    quiet.heard();
                    Stats.chatBytes(line.length() + 2);
                    if (line.startsWith("PING")) {
                        out.write("PONG" + line.substring(4) + "\r\n");
                        out.flush();
                        continue;
                    }
                    String cmd = ircCommand(line);
                    if (cmd.equals("CLEARMSG") || cmd.equals("CLEARCHAT")) {
                        parseRemoval(line, myGen);
                        continue;
                    }
                    if (cmd.equals("USERNOTICE")) { // subs, gifted subs, raids: for Chat stats, and shown in chat
                        ChatStats cs = stats;
                        if (cs != null && cs.on())
                            cs.notice(tag(line, "msg-id"), (int) J.parseLong(tag(line, "msg-param-viewerCount")), tag(line, "msg-param-sub-plan"));
                        parseAndPost(line, myGen);
                        continue;
                    }
                    if (!cmd.equals("PRIVMSG")) continue;
                    parseAndPost(line, myGen);
                }
            } catch (Exception ignored) {
            } finally {
                if (sock != null) {
                    try {
                        sock.close();
                    } catch (Exception ignored) {
                    }
                }
                if (ircSocket == sock) ircSocket = null;
            }
            if (!ircActive || myGen != gen || !backoff.pause()) break;
        }
    }

    private void parseAndPost(String line, int myGen) {
        String tags = "";
        int pos = 0;
        if (line.startsWith("@")) {
            int sp = line.indexOf(' ');
            if (sp < 0) return;
            tags = line.substring(1, sp);
            pos = sp + 1;
        }
        int priv = line.indexOf(" PRIVMSG #", pos);
        boolean notice = false; // a USERNOTICE: a sub, gift or raid, with what they said if they said something
        if (priv < 0) {
            priv = line.indexOf(" USERNOTICE #", pos);
            notice = priv >= 0;
        }
        if (priv < 0) return;
        int colon = line.indexOf(" :", priv + (notice ? 13 : 10));
        if (colon < 0 && !notice) return;
        String text = colon < 0 ? "" : line.substring(colon + 2).trim();
        if (text.isEmpty() && !notice) return;
        if (text.startsWith("\u0001ACTION ") && text.endsWith("\u0001")) {
            text = text.substring(8, text.length() - 1).trim();
        }
        String user = "";
        String colorHex = "";
        String emotes = "", badges = "", msgId = "", sentAt = "", kind = "", recipient = "", tagLogin = "", plan = "";
        long bits = 0, months = 0, massCount = 0, viewers = 0;
        boolean inMassGift = false;
        for (String kv : tags.split(";")) {
            int eq = kv.indexOf('=');
            if (eq <= 0) continue;
            String k = kv.substring(0, eq), v = kv.substring(eq + 1);
            if (k.equals("id")) msgId = v;
            else if (k.equals("tmi-sent-ts")) sentAt = v;
            else if (k.equals("display-name")) user = v;
            else if (k.equals("color")) colorHex = v;
            else if (k.equals("emotes")) emotes = v;
            else if (k.equals("badges")) badges = v;
            else if (k.equals("bits")) bits = J.parseLong(v);
            else if (k.equals("msg-id")) kind = v;
            else if (k.equals("login")) tagLogin = v;
            else if (k.equals("msg-param-cumulative-months")) months = J.parseLong(v);
            else if (k.equals("msg-param-recipient-display-name")) recipient = v;
            else if (k.equals("msg-param-mass-gift-count")) massCount = J.parseLong(v);
            else if (k.equals("msg-param-viewerCount")) viewers = J.parseLong(v);
            else if (k.equals("msg-param-community-gift-id")) inMassGift = !v.isEmpty();
            else if (k.equals("msg-param-sub-plan")) plan = v;
        }
        String login = "";
        int bang = line.indexOf('!', pos);
        if (bang > pos + 1 && line.charAt(pos) == ':') login = line.substring(pos + 1, bang).toLowerCase(Locale.ROOT);
        if (notice) login = tagLogin.toLowerCase(Locale.ROOT); // a notice comes from the server, not the person
        if (user.isEmpty()) user = login;
        if (user.isEmpty()) return;
        int color = parseColor(colorHex, user);
        Channel c = currentChannel;
        String channelId = c != null && c.service == Service.TWITCH && c.id.matches("\\d+") ? c.id : "";
        ChatStats cs = stats;
        if (cs != null && cs.on() && bits > 0) cs.bits((int) Math.min(Integer.MAX_VALUE, bits));
        // A cheer on its own is support, not chat (its bits count under Support); with words beside it, it's a message too.
        ChatReply reply = twitchReply(line);
        java.util.List<Emotes.Part> said = text.isEmpty() ? null : Support.withoutCheers(
                ChatReply.withoutName(Emotes.twitchParts(text, emotes), reply, tag(line, "reply-parent-user-login")), bits);
        boolean counted = said != null && !said.isEmpty();
        String label = notice ? Support.twitch(kind, months, recipient, massCount, viewers, inMassGift, plan) : Support.bits(bits);
        if (notice && label == null && text.isEmpty()) return; // a notice that isn't support, or a gift its mass gift's line already says
        int[] shape = new int[1];
        java.util.List<Emotes.Part> parts = Support.line(label, said, shape);
        // A notice's words aren't counted as a message, as before: Chat stats count the notice under Support.
        post(user, color, parts, Badges.twitch(badges), Service.TWITCH, channelId, myGen, 0,
                new String[]{msgId, login, sentAt}, counted && !notice ? ChatStats.twitchRoles(badges) : ChatStats.NOT_COUNTED, shape[0], reply);
    }

    // ---------------- lines a Twitch moderator removed: kept, dimmed and labelled ----------------

    /** Removed before their line was drawn (it's drawn marked): message ids, and logins → {time, label}. */
    private final java.util.Set<String> removedIds = new java.util.LinkedHashSet<>();
    private final java.util.Map<String, Object[]> removedUsers = new java.util.LinkedHashMap<String, Object[]>() {
        @Override
        protected boolean removeEldestEntry(Entry<String, Object[]> eldest) {
            return size() > 1000; // a busy chat's timeouts over hours: their lines scrolled away long ago
        }
    };
    /** The whole chat was cleared at this send time (lines sent before it are marked). */
    private long clearedAt;

    /** One tag's value from an IRC line ("" when it has none). */
    static String tag(String line, String key) {
        if (!line.startsWith("@")) return "";
        int sp = line.indexOf(' ');
        for (String kv : line.substring(1, sp < 0 ? line.length() : sp).split(";")) {
            if (kv.startsWith(key + "=")) return kv.substring(key.length() + 1);
        }
        return "";
    }

    /** Who and what a Twitch line answers, from its tags; null for an ordinary line. */
    static ChatReply twitchReply(String line) {
        String login = tag(line, "reply-parent-user-login");
        return login.isEmpty() ? null : ChatReply.of(J.first(untag(tag(line, "reply-parent-display-name")), login),
                java.util.Collections.singletonList(new Emotes.Part(untag(tag(line, "reply-parent-msg-body")), null)));
    }

    /** A tag's value as it was written: IRC tags can't hold a space, a semicolon, a backslash or a new line. */
    static String untag(String v) {
        if (v.indexOf('\\') < 0) return v;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '\\') {
                if (++i == v.length()) break;
                c = v.charAt(i);
                c = c == 's' || c == 'r' || c == 'n' ? ' ' : c == ':' ? ';' : c;
            }
            b.append(c);
        }
        return b.toString();
    }

    /** An IRC line's command (PRIVMSG, CLEARMSG …): the word after the tags and the sender, never the message text. */
    static String ircCommand(String line) {
        int p = 0;
        if (line.startsWith("@")) {
            p = line.indexOf(' ') + 1;
            if (p <= 0) return "";
        }
        if (line.startsWith(":", p)) {
            p = line.indexOf(' ', p) + 1;
            if (p <= 0) return "";
        }
        int e = line.indexOf(' ', p);
        return e < 0 ? line.substring(p) : line.substring(p, e);
    }

    /** CLEARMSG (one message deleted) or CLEARCHAT (someone timed out or banned, or the whole chat cleared). */
    private void parseRemoval(String line, int myGen) {
        if (!line.startsWith("@")) return;
        int sp = line.indexOf(' ');
        if (sp < 0) return;
        String target = "", duration = null;
        long at = System.currentTimeMillis();
        for (String kv : line.substring(1, sp).split(";")) {
            int eq = kv.indexOf('=');
            if (eq <= 0) continue;
            String k = kv.substring(0, eq), v = kv.substring(eq + 1);
            if (k.equals("target-msg-id")) target = v;
            else if (k.equals("ban-duration")) duration = v;
            else if (k.equals("tmi-sent-ts") && J.parseLong(v) > 0) at = J.parseLong(v);
        }
        boolean one = ircCommand(line).equals("CLEARMSG");
        int colon = line.indexOf(" :", line.indexOf(one ? " CLEARMSG #" : " CLEARCHAT #"));
        String who = colon < 0 ? "" : line.substring(colon + 2).trim().toLowerCase(Locale.ROOT);
        final String id = target;
        final long when = at;
        final String label = one ? "Deleted by a moderator" : who.isEmpty() ? "Chat cleared by a moderator"
                : duration != null ? "Timed out" : "Banned";
        ChatStats cs = stats;
        if (cs != null && cs.on() && myGen == gen) cs.removal(label);
        main.post(() -> {
            if (myGen != gen) return;
            if (one) {
                if (id.isEmpty()) return;
                removedIds.add(id);
                if (removedIds.size() > 500) {
                    java.util.Iterator<String> it = removedIds.iterator();
                    it.next();
                    it.remove();
                }
            } else if (who.isEmpty()) clearedAt = when;
            else removedUsers.put(who, new Object[]{when, label});
            if (nativePanel == null) return;
            ChatLines shownIn = nativePanel.lines();
            for (int i = 0; i < shownIn.getChildCount(); i++) {
                View v = shownIn.getChildAt(i);
                if (!(v instanceof TextView) || !(v.getTag(R.id.chat_msg) instanceof String[]) || !nativePanel.owns(v)) continue;
                String[] m = (String[]) v.getTag(R.id.chat_msg);
                boolean hit = one ? id.equals(m[0]) : (who.isEmpty() || who.equals(m[1])) && J.parseLong(m[2]) <= when;
                if (hit) markRemoved((TextView) v, label);
            }
        });
    }

    /** Why a line about to be drawn was already removed, or null. */
    private String removedWhy(String[] m) {
        if (removedIds.contains(m[0])) return "Deleted by a moderator";
        long sent = J.parseLong(m[2]);
        Object[] u = removedUsers.get(m[1]);
        if (u != null && sent <= (Long) u[0]) return (String) u[1];
        if (clearedAt > 0 && sent <= clearedAt) return "Chat cleared by a moderator";
        return null;
    }

    /**
     * Dims the line and adds why (once): it stays readable rather than vanishing; or, with "Show messages
     * moderators remove" off, it goes, as on Twitch.
     */
    private void markRemoved(TextView t, String label) {
        String[] m = (String[]) t.getTag(R.id.chat_msg);
        if (m == null || m.length > 3) return; // already marked
        t.setTag(R.id.chat_msg, new String[]{m[0], m[1], m[2], label});
        SpannableStringBuilder b = new SpannableStringBuilder(t.getText());
        int start = b.length();
        b.append("  ").append(I18n.t(label));
        b.setSpan(new ForegroundColorSpan(0xFFE57373), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(new StyleSpan(Typeface.ITALIC), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(new android.text.style.RelativeSizeSpan(0.8f), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        t.setText(b);
        t.setAlpha(0.55f);
        int f = (t.getTag() instanceof Integer ? (Integer) t.getTag() : 0) | REMOVED;
        t.setTag(f);
        if (hidden(f, store)) t.setVisibility(View.GONE);
    }

    private void appendNative(String user, int color, Emotes.Rendered r, String[] twitch, int support) {
        if (nativeEmpty.getParent() != null) nativePanel.removeView(nativeEmpty);
        r.streamer = streamer;
        SpannableStringBuilder b = Emotes.spannable(a, user, ChatLines.readable(color), r, store);
        TextView t = ChatLines.line(a, b, store.chatSize(), ChatLayout.seeThrough(store));
        // Filtered lines stay in the list, hidden, so switching a setting applies at once both ways.
        tag(t, user, r.emoteOnly, isBot(user, textOf(r.parts)), support, store, currentChannel == null ? null : currentChannel.service);
        if (twitch != null) {
            t.setTag(R.id.chat_msg, twitch);
            String why = removedWhy(twitch);
            if (why != null) markRemoved(t, why);
        }
        nativePanel.addLine(t);
        if (r.pending) Emotes.fill(t, store.chatAvatars()); // pictures it was shown without come in when they've loaded
    }

    /** A chatter's name colour: their own, or one picked from their name, the same live and in replays. */
    static int nameColor(String hex, String user) {
        return parseColor(hex, user);
    }

    private static int parseColor(String hex, String user) {
        if (hex != null && hex.startsWith("#") && hex.length() == 7) {
            try {
                return Color.parseColor(hex);
            } catch (Exception ignored) {
            }
        }
        return DEFAULT_COLORS[Math.abs(user.toLowerCase(Locale.ROOT).hashCode()) % DEFAULT_COLORS.length];
    }

    void release() {
        nextGen();
        stopIrc();
        Emotes.release(this); // its channel's pictures stop loading ahead, unless another open chat uses them
        render.shutdownNow();
        WebContext.destroy(web);
        web = null;
        nativePanel = null;
    }
}

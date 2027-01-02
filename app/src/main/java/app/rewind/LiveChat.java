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
    /** The stream's view, where the chat page belongs (multi-view moves the panel to its chat column), and its place there. */
    private FrameLayout pane;
    private int pageAt;
    private String loaded;
    /** Goes up each time chat starts over or stops (main thread, under {@link #seen}'s lock): a reader of an earlier one stops. */
    private volatile int gen;
    /**
     * The start ({@link #gen}) at which this chat was another one: a line read since then is this chat's, even when its
     * reader was stopped before it showed (chat off and on again, the highlight moved away and back). It's marked seen,
     * so a new reader wouldn't bring it again.
     */
    private volatile int chatGen;
    /** Lines ready to show that wait for their moment. */
    private final Waiting<Runnable> waiting = new Waiting<>();
    /** Chat belongs with this stream (in multi-view, the highlighted one). */
    private boolean here;
    /** It's being read; and its lines are shown too (they aren't when only Chat stats is on). */
    private boolean running;
    private volatile boolean lines;
    private volatile Channel currentChannel;
    /** What its streamer may be called in chat. */
    private java.util.Set<String> streamer = java.util.Collections.emptySet();
    private String ircLogin;
    private volatile boolean ircActive;
    /** The connection chat is read over (Twitch, Vaughn, Rumble), closed when chat stops. */
    private final Connection connection = new Connection();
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
    /** Told when its pinned message comes into view or leaves it ({@link #pinSeen}). */
    Runnable onPinSeen;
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
        nativePanel.setFocusable(false);
        nativePanel.setVisibility(View.GONE);
        nativePanel.onMoved(this::drawPin); // its lines go to the merged chat, or come back: its pinned message with them
        nativeEmpty = ChatLines.hint(a, "Live chat");
        nativePanel.note(nativeEmpty);
        pane = outer;
        pageAt = outer.getChildCount();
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
        if (web != null) return;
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
        pane.addView(web, Math.min(pageAt, pane.getChildCount()),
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
        twitchChannelId = c != null && c.service == Service.TWITCH ? numericId(c.id) : ""; // once, not for every line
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
        if (c == null || !sk.equals(ircLogin)) { // another chat: its removals start over, and its lines kept unshown go
            chatGen = g; // first, before its stats start over: none of the chat before can be kept, shown or counted after this
            waiting.takeAll();
            removedIds.clear();
            removedUsers.clear();
            clearedAt = 0;
            synchronized (held) {
                held.clear();
            }
            pinClosed.forget();
            setPinned(null, ""); // the chat before's
        }
        if (stats != null && on && c != null && !sk.equals(statsKey)) { // another channel's chat: its stats start over
            statsKey = sk;
            stats.reset(c.service, false);
        }
        if (stats != null && c != null && sk.equals(statsKey)) stats.live(c);
        if (!on || c == null || !c.live || c.service == Service.BITCHUTE) { // BitChute streams have no chat
            off();
            return;
        }
        if (c.service == Service.TWITCH) {
            String login = J.first(c.login, c.name).trim().toLowerCase(Locale.ROOT);
            if (login.isEmpty() || login.matches("\\d+")) {
                off();
                return;
            }
            applyNativeStyle();
            setVisible(true);
            if (!twitchChannelId.isEmpty()) Emotes.preload(Service.TWITCH, c.id, this);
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
        if (c.service != Service.VAUGHN && (c.liveVideoId.isEmpty() || c.liveVideoId.equals(noChat))) {
            off();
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

    /** Chat stops. The lines read that waited for their moment go in first, in order: one just drawn would otherwise land above them. */
    private void off() {
        stopIrc();
        showWaiting();
        setVisible(false);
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
            drawHeld(held.shown(on && lines)); // read while hidden: drawn while the panel is still out of sight, in one layout
            boolean shown = on && lines && !nativePanel.merged(); // merged: its lines show in the one chat for all streams
            nativePanel.setVisibility(shown ? View.VISIBLE : View.GONE);
            ChatLayout.place(nativePanel, video, shown, ChatLayout.overVideo(store), store);
            drawPin();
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

    // ---------------- the pinned message ----------------

    /** The chat's pinned message as its reader last found it (null: none). Main thread. */
    private Held pinned;
    /** What its reader calls it ("": nothing is pinned). Main thread. */
    private String pinnedId = "";
    /** The pinned message its viewer closed (hold ▲). Main thread. */
    private final ClosedPin pinClosed = new ClosedPin();

    /**
     * The pinned message a viewer closed, by its id: it stays closed, also when the chat starts again or its reader
     * says for a moment that nothing is pinned, until another message is pinned, pinned messages are switched off, or
     * another chat opens.
     */
    static final class ClosedPin {
        private String id;
        /** What could be seen as the press that may close it began ("": nothing). */
        private String begun = "";

        /** A press that may close it begins, with {@code seen} on show ("": nothing). */
        void begin(String seen) {
            begun = seen;
        }

        /** Whether that press, held, closes {@code shown}: the message it began with, not one that took its place meanwhile. */
        boolean closes(String shown) {
            return !shown.isEmpty() && shown.equals(begun);
        }

        /** The one on show, {@code shown}, is closed. */
        void close(String shown) {
            id = shown;
        }

        /** The reader says {@code now} is pinned ("": nothing): another message, and the closed one is forgotten. */
        void pinned(String now) {
            if (!now.isEmpty() && !now.equals(id)) id = null;
        }

        void forget() {
            id = null;
        }

        /** Whether {@code pinned} ("": nothing) is the message that was closed. */
        boolean is(String pinned) {
            return !pinned.isEmpty() && pinned.equals(id);
        }
    }

    /** Whether its pinned message can be seen now: one is drawn (so pinned messages are wanted and it isn't closed), in a column that shows. */
    boolean pinSeen() {
        return nativePanel != null && nativePanel.pinSeen();
    }

    /** What {@link #onPinSeen} was last told. */
    private boolean pinSeenTold;

    /** A ▲ press begins: held, it closes the pinned message that can be seen now. */
    void beginPinHold() {
        pinClosed.begin(pinSeen() ? pinnedId : "");
    }

    /** Hold ▲: this chat's pinned message, if it can be seen and could as the press began, is closed; false when there was none to close. */
    boolean closePin() {
        if (!pinSeen() || !pinClosed.closes(pinnedId)) return false;
        pinClosed.close(pinnedId);
        drawPin();
        return true;
    }
    /** What it was drawn with ({@link #pinKey}); null: it isn't on show. */
    private java.util.List<Object> pinDrawn;
    /** The id of what the reader last said is pinned ("": nothing; null: it hasn't said yet). Under {@link #seen}'s lock. */
    private String pinRead;

    /** Lines a pinned message may take: it stays while chat goes by under it, so it's kept short (shorter still among several streams'). */
    static final int PIN_LINES = 4, PIN_LINES_MERGED = 2;

    /**
     * What a chat's reader found pinned now: the message {@code id} (told apart from the one before by it), or with an
     * empty {@code id} none. Said again and again by the readers that poll; only a change does anything. {@code answers}:
     * the chatter it answers (null: nobody the service names).
     */
    private void pinned(String id, String user, String answers, int color, java.util.List<Emotes.Part> parts, java.util.List<Emotes.Part> badges,
                        Service service, String channelId, int myGen) {
        synchronized (seen) {
            if (myGen != gen || !pinChanged(pinRead, id)) return;
            pinRead = id;
            try {
                // In the order they were read, like the lines: handed on under the lock, or of two readers (Kick's list and
                // its feed) the one that read first could come last. A pin's words are looked up as a line's are.
                render.execute(() -> {
                    Held line = id.isEmpty() || parts == null || parts.isEmpty() ? null : new Held(user == null ? "" : user, color,
                            Emotes.withWords(parts, wordsOf(service, channelId)), badges, channelId, null, NO_SUPPORT, null, false);
                    if (line != null) line.about = ChatReply.about(answers, textOf(parts));
                    main.post(() -> {
                        if (myGen == gen) setPinned(line, line == null ? "" : id);
                    });
                });
            } catch (java.util.concurrent.RejectedExecutionException ignored) {
            }
        }
    }

    /**
     * A channel's emote words as this device has them now, asked on the render thread. Only a chat's very first words
     * (a line, or its pinned message, which Kick reads before any line) wait, a moment at most, for the channel's lists
     * that are already loading: without them an emote's word would stay a word.
     */
    private java.util.Map<String, String> wordsOf(Service service, String channelId) {
        String key = service.name() + ":" + channelId;
        if (!key.equals(listsFor)) {
            listsFor = key;
            Emotes.awaitLists(service, channelId, FIRST_LISTS_MS);
        }
        return Emotes.wordsNow(service, channelId);
    }

    /** Whether {@code id} is what the reader last said is pinned: nothing more to read of it then. */
    private boolean pinSaid(String id) {
        synchronized (seen) {
            return !pinChanged(pinRead, id);
        }
    }

    /** Nothing is pinned in this chat (any more). */
    private void unpinned(int myGen) {
        pinned("", null, null, 0, null, null, null, null, myGen);
    }

    /**
     * What a pinned message read off a page goes by: its own id, or where the page gives it none, one made from who
     * wrote it and what it says. Never "", which means nothing is pinned: a pinned message without an id would never
     * show, nor the next one after it (review, 2026-12-28).
     */
    static String pinId(String id, String user, Object said) {
        return id != null && !id.isEmpty() ? id : "said:" + Integer.toHexString((user + "\n" + said).hashCode());
    }

    /** Whether what a reader says is pinned ({@code id}; "": nothing) is news, given what it said last ({@code last}; null: nothing yet). */
    static boolean pinChanged(String last, String id) {
        return !id.equals(last);
    }

    private void setPinned(Held line, String id) {
        pinned = line;
        pinnedId = id;
        pinClosed.pinned(id);
        drawPin();
    }

    /** Everything a pinned message's look depends on: drawn again only when one of these is another. */
    static java.util.List<Object> pinKey(Object message, Object column, Object mark, int size, int color, boolean avatars, boolean badges) {
        return java.util.Arrays.asList(message, column, mark, size, color, avatars, badges);
    }

    /** Whether a pinned message goes with a chatter you hid, as a line would: written by them, or answering or @mentioning them while those are hidden too. */
    static boolean pinHidden(Held p, Service service, Store store) {
        return store.chatterHidden(service, p.user) || (store.hideHiddenReplies() && aboutHidden(p.about, store, service));
    }

    /** Whether a pinned message shows: the chat's lines do, pinned messages are wanted, its chatter isn't hidden, and its viewer hasn't closed it. */
    static boolean pinShows(boolean running, boolean lines, boolean wanted, boolean has, boolean chatterHidden, boolean closed) {
        return running && lines && wanted && has && !chatterHidden && !closed;
    }

    /**
     * The pinned message at the top of where this chat's lines are, as the settings say now: a little pin in its top
     * left corner, on a card with an outline in its colour ({@link Highlight#PINNED}), its stream's mark first in the merged chat. One
     * that's drawn so already is left alone. Whoever shows how to dismiss it is told when it comes into view or leaves.
     */
    private void drawPin() {
        if (nativePanel == null) return;
        placePin();
        boolean seen = pinSeen();
        if (seen == pinSeenTold) return;
        pinSeenTold = seen;
        if (onPinSeen != null) onPinSeen.run();
    }

    private void placePin() {
        Held p = pinned;
        Service service = currentChannel == null ? null : currentChannel.service;
        boolean wanted = store.pinnedMessages();
        if (!wanted) pinClosed.forget(); // switched off: on again, it shows whatever is pinned
        boolean shows = pinShows(running, lines, wanted, p != null, p != null && service != null && pinHidden(p, service, store), pinClosed.is(pinnedId));
        boolean avatars = store.chatAvatars();
        int color = store.highlightColor(Highlight.PINNED);
        CharSequence mark = nativePanel.mark();
        java.util.List<Object> key = shows ? pinKey(p, nativePanel.lines(), mark, store.chatSize(), color, avatars, store.chatBadges()) : null;
        if (java.util.Objects.equals(key, pinDrawn) && (key != null) == nativePanel.pinned()) return;
        pinDrawn = key;
        if (!shows) {
            nativePanel.pin(null);
            return;
        }
        Emotes.Rendered r = p.render(Emotes.Load.MEMORY, avatars); // what's on this device now; the rest comes into it (fill)
        r.streamer = streamer;
        SpannableStringBuilder said = Emotes.spannable(a, shownName(p.user, service), ChatLines.readable(p.color), r, store);
        SpannableStringBuilder b = new SpannableStringBuilder("\uFFFC ");
        b.setSpan(new Icons.InText(Icons.PIN), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (mark != null) b.append(mark);
        int from = b.length();
        b.append(said);
        if (p.user.isEmpty()) while (b.length() > from && b.charAt(from) == ' ') b.delete(from, from + 1); // nobody named (Rumble): no gap left for the name
        TextView t = ChatLines.line(a, b, store.chatSize(), false); // on its own card, whatever is behind chat
        t.setMaxLines(nativePanel.merged() ? PIN_LINES_MERGED : PIN_LINES);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ChatLines.card(t, color);
        nativePanel.pin(t);
        if (r.pending) Emotes.fill(t, avatars);
    }

    // ---------------- native Twitch live chat (official TLS IRC) ----------------

    /** A chat line's tag (flags): only emotes, and/or from a bot or a !command. */
    static final int EMOTE_ONLY = 1, BOT = 2, HIDDEN_USER = 4, REMOVED = 8, SUPPORT = 16, HIDDEN_REPLY = 32;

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

    /**
     * What a line made of pieces says, all of it (a name mentioned at its end is still found): an emote by its name,
     * with a space on each side, so the words around a picture stay words of their own.
     */
    static String textOf(java.util.List<Emotes.Part> parts) {
        if (parts == null) return "";
        StringBuilder b = new StringBuilder();
        for (Emotes.Part p : parts) {
            if (p.text == null || p.support) continue;
            boolean apart = p.emote() && b.length() > 0 && b.charAt(b.length() - 1) != ' ';
            b.append(apart ? " " : "").append(p.text).append(p.emote() ? " " : "");
        }
        return b.toString();
    }

    /** The red of a removed message's "Deleted" label: softer than its outline's, to stay readable small and dimmed. */
    static final int DELETED = 0xFFE57373;
    /** A removed message is dimmed; highlighted, it's as bright as the rest so the outline stands out. */
    static final float REMOVED_DIM = 0.55f;

    /**
     * The colour of a line's outline (0: none), each while its highlight is on, the first that applies: one a moderator
     * removed, one with a highlighted word, one that @mentions the streamer, one with support (while that is shown).
     */
    static int boxColor(Store store, boolean removed, boolean word, boolean mentions, boolean support) {
        Highlight h = removed && Highlight.REMOVED.on(store) ? Highlight.REMOVED : word && Highlight.WORD.on(store) ? Highlight.WORD
                : mentions && Highlight.MENTION.on(store) ? Highlight.MENTION
                : support && Highlight.SUPPORT.on(store) ? Highlight.SUPPORT : null;
        return h == null ? 0 : store.highlightColor(h);
    }

    /**
     * Marks a line that stands out ({@link #boxColor}, {@link ChatLines#box}), or takes that off, as the settings and
     * {@code service}'s highlighted words are now. One a moderator removed is dimmed, unless those are highlighted.
     */
    private static void boxLine(TextView line, Store store, Service service) {
        CharSequence s = line.getText();
        boolean mentions = s instanceof android.text.Spanned && ((android.text.Spanned) s).getSpans(0, s.length(), Emotes.StreamerMark.class).length > 0;
        boolean removed = line.getTag() instanceof Integer && ((Integer) line.getTag() & REMOVED) != 0;
        if (removed) {
            float alpha = store.highlightRemoved() ? 1f : REMOVED_DIM;
            if (line.getAlpha() != alpha) line.setAlpha(alpha);
        }
        boolean word = ChatWords.has((String) line.getTag(R.id.chat_said), store.names(NameList.WORDS, service));
        ChatLines.box(line, boxColor(store, removed, word, mentions, store.showSupport() && Support.in(line)));
    }

    /** The service whose chat a line is from (in the merged chat, lines of several sit together); {@code otherwise} for one that doesn't say. */
    private static Service serviceOf(View line, Service otherwise) {
        Object s = line.getTag(R.id.chat_service);
        return s instanceof Service ? (Service) s : otherwise;
    }

    /** A line's support: none, shown beside what was said, or nothing else (hidden while support isn't shown). */
    static final int NO_SUPPORT = 0, WITH_SUPPORT = 1, SUPPORT_ONLY = 2;

    /**
     * Tags a new line and hides it when a filter that's on matches. {@code answers}: the chatter the line answers (null:
     * nobody), {@code said}: its words, where highlighted ones are looked for; a line that answers or @mentions a hidden chatter goes with them ({@link #replyFlag}).
     */
    static void tag(View line, String user, boolean emoteOnly, boolean bot, int support, Store store, Service service, String answers, String said) {
        line.setTag(R.id.chat_sender, user);
        line.setTag(R.id.chat_reply_to, ChatReply.about(answers, said));
        int answersHidden = replyFlag(line, store, service);
        line.setTag(R.id.chat_service, service);
        line.setTag(R.id.chat_said, ChatWords.plain(said)); // kept: the list of highlighted words can change while it's shown
        if (line instanceof TextView) boxLine((TextView) line, store, service);
        int f = flags(emoteOnly, bot, support, store.chatterHidden(service, user)) | answersHidden;
        line.setTag(f == 0 ? null : f);
        line.setVisibility(hidden(f, store) ? View.GONE : View.VISIBLE);
        if (support == WITH_SUPPORT && line instanceof TextView) Support.show((TextView) line, store.showSupport());
    }

    /** Support is never emote-only: hiding emote-only messages leaves subs, gifts and paid messages alone. */
    static int flags(boolean emoteOnly, boolean bot, int support, boolean hiddenUser) {
        return (emoteOnly && support == NO_SUPPORT ? EMOTE_ONLY : 0) | (bot ? BOT : 0) | (support == SUPPORT_ONLY ? SUPPORT : 0) | (hiddenUser ? HIDDEN_USER : 0);
    }

    /**
     * A line that answers or @mentions a chatter you hid: {@link #HIDDEN_REPLY} while replies and mentions are hidden
     * too (owner, 2026-12-25), so the whole line goes and comes back as it was when they're shown again. With that
     * switched off the line stays and only the quote of their words leaves it. 0 for every other line.
     */
    static int replyFlag(View line, Store store, Service service) {
        Object about = line.getTag(R.id.chat_reply_to);
        if (!(about instanceof String[])) return 0; // most lines: about nobody
        if (!aboutHidden((String[]) about, store, service)) return 0;
        if (store.hideHiddenReplies()) return HIDDEN_REPLY;
        if (line instanceof TextView) ChatReply.dropHidden((TextView) line, store, service);
        return 0;
    }

    /** Whether one of the chatters a message is {@code about} ({@link ChatReply#about}; null: nobody) is hidden. */
    private static boolean aboutHidden(String[] about, Store store, Service service) {
        if (about != null) for (String name : about) if (store.chatterHidden(service, name)) return true;
        return false;
    }

    private static boolean hidden(int f, Store store) {
        return hidden(f, store.hideEmoteOnly(), store.hideBots(), store.showSupport(), store.showRemoved());
    }

    static boolean hidden(int f, boolean hideEmoteOnly, boolean hideBots, boolean showSupport, boolean showRemoved) {
        return (f & (HIDDEN_USER | HIDDEN_REPLY)) != 0 || ((f & EMOTE_ONLY) != 0 && hideEmoteOnly) || ((f & BOT) != 0 && hideBots)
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
            Service service = serviceOf(v, defaultService);
            int answersHidden = replyFlag(v, store, service);
            if (v instanceof TextView) boxLine((TextView) v, store, service);
            int flags = v.getTag() instanceof Integer ? (Integer) v.getTag() : 0;
            flags = (flags & ~(HIDDEN_USER | HIDDEN_REPLY)) | answersHidden;
            if (store.chatterHidden(service, (String) sender)) flags |= HIDDEN_USER;
            v.setTag(flags == 0 ? null : flags);
            v.setVisibility(hidden(flags, store) ? View.GONE : View.VISIBLE);
            if (v instanceof TextView && (flags & SUPPORT) == 0) Support.show((TextView) v, store.showSupport());
        }
    }

    /** A setting chat goes by changed: the lines on screen follow, and the pinned message (shown or not, its color, its chatter hidden). */
    void applyEmoteOnly() {
        drawPin();
        filterLines();
    }

    private void filterLines() {
        if (nativePanel != null) filterLines(nativePanel.lines(), store, currentChannel == null ? null : currentChannel.service);
    }

    /** What each column of lines was last filtered and marked with (the merged one is gone over once for all its streams). */
    private static final RowKeys<ChatLines> filtered = new RowKeys<>();

    /** The lines in a column, live or a replay's, filtered and marked as the settings say now: gone over only when one they go by ({@link #filterKey}) changed. */
    static void filterLines(ChatLines at, Store store, Service service) {
        if (!filtered.same(at, filterKey(store))) applyFilters(at, store, service); // (a new line is drawn as the settings are)
    }

    /** What each column of lines was last styled with (the merged one is shared by its streams). */
    private static final RowKeys<ChatLines> styled = new RowKeys<>();

    /** Lines styled for another column came to this one: it is gone over again. */
    static void unstyled(ChatLines column) {
        styled.forget(column);
    }

    /** Every setting {@link #applyFilters} goes by, live and in replays: lines already on screen are gone over again only when one changes. */
    static java.util.List<Object> filterKey(Store store) {
        java.util.List<Object> key = new java.util.ArrayList<>(java.util.Arrays.asList(store.hideEmoteOnly(), store.hideBots(), store.showSupport(),
                store.showRemoved(), store.highlightRemoved(), store.chatBadges(), store.chatAvatars(), store.streamerMentions(), store.supportHighlight(), store.hideHiddenReplies()));
        for (Highlight h : Highlight.values()) if (h != Highlight.PINNED) key.add(store.highlightColor(h)); // the pinned message isn't one of the lines (drawPin)
        for (NameList list : NameList.values()) for (Service s : Service.values()) key.add(store.namesText(list, s));
        return key;
    }

    /** Every setting that changes how lines already on screen look. */
    static java.util.List<Object> styleKey(Store store, boolean clear) {
        java.util.List<Object> key = filterKey(store);
        key.add(clear);
        key.add(store.chatSize());
        return key;
    }

    /** Lines on screen take on the settings as they are now; those that have them already are left alone. */
    private void applyNativeStyle() {
        if (nativePanel == null) return;
        drawPin(); // its own check of what changed: the merged column's style is one stream's to keep, each pinned message its chat's
        boolean clear = ChatLayout.seeThrough(store);
        ChatLines at = nativePanel.lines();
        if (styled.same(at, styleKey(store, clear))) return;
        filterLines();
        if (!nativePanel.merged()) ChatLayout.background(nativePanel, clear);
        for (int i = 0; i < at.getChildCount(); i++) if (at.getChildAt(i) instanceof TextView) ChatLines.shadow((TextView) at.getChildAt(i), clear);
        at.textSize(store.chatSize());
    }

    private void startIrc(String login, int myGen) {
        startNative("twitch:" + login, () -> runIrc(login, myGen));
    }

    /** Kick's live feed: its chat messages as they're said, and its subs, gifts, Kicks and hosts (they aren't in its chat list). */
    private volatile KickSupport kickSupport;
    /** Whether this Kick chat comes over its feed, or is read off its list (see {@link KickFeed}); one for each start. */
    private volatile KickFeed kickFeed = new KickFeed();
    /** Lines the feed brought before the chat list was first read: shown with it, in their order ({@link #kickJoin}). */
    private final java.util.List<org.json.JSONObject> kickEarly = new java.util.ArrayList<>();
    /** The reader (its generation) that has read the chat list on joining: the feed's lines show as they come from then on. */
    private int kickJoined;

    private void startKick(Channel c, int myGen) {
        synchronized (kickEarly) {
            kickEarly.clear();
            kickJoined = 0;
        }
        kickDue = 0; // no line waits any more (startNative): the first ones don't wait behind them
        KickFeed feed = new KickFeed();
        kickFeed = feed;
        startNative("kick:" + c.id, () -> runKick(c, myGen, feed));
        if (kickSupport == null) kickSupport = new KickSupport(c.id, stats, () -> ircActive && !a.isFinishing() && !a.isDestroyed(), e -> {
            if (e.who.isEmpty() || myGen != gen) return;
            // Like every service: support on its own hides with the setting; words sent with it always show.
            int[] kind = new int[1];
            java.util.List<Emotes.Part> parts = Support.line(e.wordsOnly ? null : Support.kick(e), e.said.isEmpty() ? null : Emotes.kickParts(e.said), kind);
            post(e.who, parseColor("", e.who), parts, null, Service.KICK, c.id, myGen, 0, null, ChatStats.NOT_COUNTED, kind[0], null);
        }, m -> kickPushed(m, c.id, myGen, feed), m -> {
            synchronized (feed) { // not between the list's look at what the feed said and its own word
                feed.pinFed(android.os.SystemClock.uptimeMillis());
                kickPin(m, c.id, myGen);
            }
        });
    }

    /**
     * When a chat list read at {@code now} was made at the earliest: Kick says how old its kept copy is in whole
     * seconds ({@code age}), so it can be up to a second older than that.
     */
    static long kickListMadeAt(long now, long age) {
        return now - 1000 * (Math.max(0, age) + 1);
    }

    /** What Kick says is pinned now: {@code m}, as its chat list has a line, or null for nothing. */
    private void kickPin(org.json.JSONObject m, String slug, int myGen) {
        if (m != null && pinSaid(J.str(m, "id"))) return; // the list says it with every read
        ChatSource.Message x = m == null ? null : KickProvider.chatLine(m);
        if (x == null) unpinned(myGen);
        else pinned(J.str(m, "id"), x.user, x.reply == null ? null : x.reply.to, x.color, x.parts, x.badges, Service.KICK, slug, myGen);
    }

    /**
     * A chat message Kick's feed brought as it was said: shown at once, after the lines still due (once: the chat list
     * may have it too). Until the list has been read past where the feed started (on joining, and each time it
     * connects anew), it waits, so the lines said just before come first ({@link #kickJoin}).
     */
    private void kickPushed(org.json.JSONObject m, String slug, int myGen, KickFeed feed) {
        KickSupport ks = kickSupport;
        int conn = ks == null ? 0 : ks.chatFeed();
        synchronized (kickEarly) {
            if (myGen != gen) return; // under the lock: a reader stopped meanwhile can't leave a line here
            if (kickJoined != myGen || feed.holds(conn)) {
                kickEarly.add(m);
                if (kickEarly.size() > KICK_EARLY) kickEarly.remove(0); // the newest are kept: the list has the older ones
                return;
            }
        }
        String id = J.str(m, "id");
        if (id.isEmpty() || !firstTime(id, myGen)) return;
        ChatSource.Message x = KickProvider.chatLine(m);
        if (x == null) return;
        feed.pushed(x.at);
        post(x.user, x.color, x.parts, x.badges, Service.KICK, slug, myGen, kickNext(android.os.SystemClock.uptimeMillis()), null,
                counted(false, x.roles), NO_SUPPORT, x.reply, false, x.at);
    }

    /** Lines the feed brings while they wait for the list, kept at most (a busy chat's for several seconds). */
    static final int KICK_EARLY = 200;

    /** When a Kick line shows: at {@code at}, or after the last one still due, so lines that came either way keep their order. */
    private synchronized long kickNext(long at) {
        long due = kickStep(at, kickDue, kickCameAt);
        kickCameAt = at;
        kickDue = due;
        return due;
    }

    /** When the last line came that {@link #kickNext} placed. */
    private long kickCameAt;

    /** The most time between lines that come while earlier ones are still due. */
    static final long KICK_STEP_MS = 150;

    /**
     * When a line that came at {@code now} shows, with earlier ones due until {@code lastDue}: now, or a little after the
     * last, never all at that one moment. Half the time since the one before it ({@code cameAt}) at most, so however
     * fast they come, the wait only gets shorter.
     */
    static long kickStep(long now, long lastDue, long cameAt) {
        if (now >= lastDue) return now;
        return lastDue + Math.min(KICK_STEP_MS, Math.max(0, (now - cameAt) / 2));
    }

    /** The oldest time (Kick's clock) of these lines; {@link Long#MIN_VALUE} for none. */
    static long oldest(java.util.List<org.json.JSONObject> lines) {
        long min = Long.MIN_VALUE;
        for (org.json.JSONObject m : lines) {
            long at = J.utc(J.str(m, "created_at"));
            if (at > 0 && (min == Long.MIN_VALUE || at < min)) min = at;
        }
        return min;
    }

    /**
     * Joining: the chat list's last lines and those the feed brought meanwhile, each once, in the order they were said
     * (by their own time, Kick's clock).
     */
    static java.util.List<org.json.JSONObject> kickJoin(java.util.List<org.json.JSONObject> listed, java.util.List<org.json.JSONObject> pushed) {
        if (pushed.isEmpty()) return listed;
        java.util.Map<String, org.json.JSONObject> byId = new java.util.LinkedHashMap<>();
        for (org.json.JSONObject m : listed) byId.put(J.str(m, "id"), m);
        for (org.json.JSONObject m : pushed) byId.putIfAbsent(J.str(m, "id"), m);
        java.util.List<org.json.JSONObject> out = new java.util.ArrayList<>(byId.values());
        java.util.Map<org.json.JSONObject, Long> at = new java.util.IdentityHashMap<>();
        for (org.json.JSONObject m : out) at.put(m, J.utc(J.str(m, "created_at")));
        java.util.Collections.sort(out, (x, y) -> Long.compare(at.get(x), at.get(y))); // stable: the list's order for the same second
        return out;
    }

    /**
     * Kick's chat: pushed over its live feed ({@link KickSupport}) as it's said, or read off its chat list. The list is
     * read on joining (the last few lines); each time the feed connects anew, every second until it has been read past
     * where the feed started (what was said while it was away: the feed's lines wait meanwhile, then all show in order);
     * and, while the feed brings the chat, every {@link #CHECK_MS} only, to catch what it missed. While the feed is down,
     * or once it was found to miss lines, the list is read as often as before, until it has missed none for a while
     * again. Lines are shown once whichever way they come (both mark them seen).
     */
    static final class KickFeed {
        static final long CHECK_MS = 15_000;
        /** The list surely has what was said by now this long after the feed connected (it's kept up to 10 s, and slack). */
        static final long SETTLE_MS = KICK_WAIT_MAX_MS + 1500;
        /** A line the list has that the feed didn't bring, this much older than the newest it did bring: it was missed. */
        static final long MISSED_MS = 2000;
        /** Reads in a row that found nothing missed (the feed bringing lines meanwhile) before it's trusted again. */
        static final int CLEAN_READS = 10;
        /** The connection bringing the chat (0: none), and the one whose start the list has been read past. */
        private int feed, covered;
        private int clean;
        private boolean trusted, pushedSinceRead, everPushed, pushedClean;
        private long newestPushed = Long.MIN_VALUE, connectedAt;
        private long pinFedAt = Long.MIN_VALUE;

        /** The feed said at {@code now} (this device's clock) what is pinned: a message, or none any more. */
        synchronized void pinFed(long now) {
            pinFedAt = now;
        }

        /**
         * Whether the chat list's word on what is pinned counts: it's kept for up to 10 s, so one made
         * ({@code listAt}) before the feed last said what is pinned would bring back what the feed just changed.
         */
        synchronized boolean pinFromList(long listAt) {
            return listAt > pinFedAt;
        }

        /** A line came over the feed, said at {@code at} (Kick's clock). */
        synchronized void pushed(long at) {
            pushedSinceRead = everPushed = true;
            if (alone && firstToCome) shownFrom = at;
            firstToCome = false;
            newestPushed = Math.max(newestPushed, at);
        }

        /** Whether the feed's lines wait: {@code conn}, the connection bringing them, started after the list was last read whole. */
        synchronized boolean holds(int conn) {
            return conn != 0 && conn != covered;
        }

        /**
         * Whether the chat list is read now, {@code lastRead} the last time it was, {@code waitMs} how long until it's
         * new while it's read for every line; {@code feedNow} the connection bringing the chat ({@link KickSupport#chatFeed}).
         */
        synchronized boolean readNow(long now, long lastRead, long waitMs, int feedNow) {
            if (feedNow != feed) { // connected anew (what was said while it was away is read now), or dropped
                feed = feedNow;
                trusted = feedNow != 0;
                clean = 0;
                pushedSinceRead = pushedClean = false;
                newestPushed = Long.MIN_VALUE;
                connectedAt = now;
                return true;
            }
            if (feed != 0 && feed != covered) return now - lastRead >= KICK_POLL_MS; // catching up: until the list has it all
            return now - lastRead >= (trusted ? CHECK_MS : waitMs);
        }

        /**
         * A read of the list, made at {@code now} (this device's clock) of what Kick held at {@code listAt}, whose newest
         * line was said at {@code newest} (Kick's clock): whether it reaches where the feed started, the oldest of the
         * feed's lines that wait ({@code oldestWaiting}), or with none, the moment it connected. It surely does
         * {@link #SETTLE_MS} after. From then on, the feed's lines show as they come.
         */
        synchronized boolean covers(long now, long listAt, long newest, long oldestWaiting) {
            if (feed == 0 || feed == covered) return true;
            boolean past = oldestWaiting != Long.MIN_VALUE ? newest >= oldestWaiting : listAt >= connectedAt;
            if (!past && now - connectedAt < SETTLE_MS) return false;
            covered = feed;
            return true;
        }

        /**
         * The list doesn't answer: whether the feed's lines have waited long enough for it. By then it would surely have
         * reached them ({@link #SETTLE_MS}), and a feed that works never stands still for a list that doesn't.
         */
        synchronized boolean overdue(long now) {
            return catchingUp() && now - connectedAt >= SETTLE_MS;
        }

        /** The feed's lines show as they come from now on, whatever the list has: {@code oldest}, the first of those that waited. */
        synchronized boolean without(long oldest) {
            covered = feed;
            if (oldest != Long.MIN_VALUE || !alone) shownFrom = oldest; // connected anew once more, and quiet: what shows already still counts
            alone = feed != 0;
            firstToCome = oldest == Long.MIN_VALUE;
            return true;
        }

        /** The feed's lines show without the list ({@link #without}), and when the first of them was said (MIN_VALUE: none came yet). */
        private boolean alone, firstToCome;
        private long shownFrom = Long.MIN_VALUE;

        /** The list answers again after {@link #without}: true once, for what it held back. */
        synchronized boolean answersLate() {
            boolean was = alone;
            alone = false;
            return was;
        }

        /** Said before the first line the feed showed on its own: shown now, it would come after newer ones. */
        synchronized boolean tooLate(long at) {
            return shownFrom != Long.MIN_VALUE && at < shownFrom;
        }

        /** The feed connected anew and the list hasn't been read past where it started yet. */
        synchronized boolean catchingUp() {
            return feed != 0 && feed != covered;
        }

        /** Whether the feed brings the chat: the list is only checked now and then. */
        synchronized boolean trusted() {
            return trusted && feed != 0 && feed == covered;
        }

        /** The feed has brought lines in this chat: the list holds them too, so it's read back by time, not to the first line seen. */
        synchronized boolean everPushed() {
            return everPushed;
        }

        /** A read of the list found these lines not shown yet (their times, Kick's clock). */
        synchronized void read(java.util.List<Long> unseen) {
            boolean pushed = pushedSinceRead;
            pushedSinceRead = false;
            if (feed == 0 || feed != covered) return; // what was said before it connected: none of it came over the feed
            if (!trusted) { // found missing lines before: trusted again once it misses none for a while, bringing some
                if (!unseen.isEmpty()) {
                    clean = 0;
                    pushedClean = false;
                } else {
                    clean++;
                    pushedClean |= pushed;
                }
                if (clean >= CLEAN_READS && pushedClean) trusted = true;
                return;
            }
            if (unseen.isEmpty()) return;
            // The feed brings lines in order, sooner than the list (it's kept for a few seconds): a line older than one it
            // brought was missed; and lines when it brought none since the last read means it's silent.
            for (long at : unseen) if (newestPushed != Long.MIN_VALUE && at < newestPushed - MISSED_MS) trusted = false;
            if (!pushed) trusted = false;
        }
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
            pinRead = null; // the next reader says what's pinned once more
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
            synchronized (held) { // after nextGen: a line of the chat before can't be kept any more
                held.clear();
            }
            synchronized (seen) {
                seen.clear(); // another chat: none of its lines has been shown
                vaughnShown.clear();
                odyseeNewest = 0;
            }
        } else showWaiting(); // the same chat again: the lines the reader before had read come first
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
    static final long KICK_POLL_MS = 1000;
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
        return kickLinesTo(pages, m -> seen.test(J.str(m, "id")), most);
    }

    /**
     * …going back until a page has a line that {@code reached} says was read before (with the feed bringing lines,
     * those it brought are everywhere in the list: it goes back by time then, to where the list was last read whole).
     */
    static java.util.List<org.json.JSONObject> kickLinesTo(KickPages pages, java.util.function.Predicate<org.json.JSONObject> reached, int most) throws Exception {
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
                if (reached.test(m)) met = true;
                if (lines.put(J.str(m, "id"), m) == null) more = true;
            }
            String next = data == null ? "" : J.str(data, "cursor");
            if (met || !more || next.isEmpty() || next.equals(cursor)) break;
            cursor = next;
        }
        java.util.List<org.json.JSONObject> list = new java.util.ArrayList<>(lines.values());
        java.util.Collections.reverse(list); // Kick lists the newest first, and its times are whole seconds: the sort leaves those of one second as they are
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

    private void runKick(Channel c0, int myGen, KickFeed kickFeed) {
        int failures = 0, quiet = 0;
        long numeric = c0.numericId;
        boolean first = true; // joining, or coming back after a pause: the newest list only, and just what wasn't shown before
        long waitMs = KICK_POLL_MS, lastRead = 0;
        String[] cacheInfo = new String[2]; // the reply's Cache-Control and Age
        long lastBatch = 0, gapMs = 0; // when the last new lines came, and the usual time between batches
        long whole = Long.MIN_VALUE; // the list was read whole up to here (Kick's clock): read back to it next time
        while (ircActive && myGen == gen && !a.isFinishing() && !a.isDestroyed()) {
            KickSupport ks = kickSupport;
            boolean due = kickFeed.readNow(android.os.SystemClock.uptimeMillis(), lastRead, waitMs, ks == null ? 0 : ks.chatFeed());
            if (first || due) {
                boolean fed = !first && kickFeed.trusted(); // the feed brings the lines: the list only catches what it missed
                long now = lastRead = android.os.SystemClock.uptimeMillis();
                java.util.List<org.json.JSONObject> list = null;
                try {
                    if (numeric == 0) numeric = Provider.of(Service.KICK).channel(c0.id).numericId;
                    String url = KickProvider.SITE + "/api/v2/channels/" + numeric + "/messages";
                    long to = whole;
                    org.json.JSONObject[] newest = new org.json.JSONObject[1]; // the first page: it says what is pinned too
                    list = kickLinesTo(cursor -> cursor.isEmpty() ? (newest[0] = Http.getCachedJson(url, cacheInfo))
                                    : Http.getJsonObject(url + "?cursor=" + Http.enc(cursor)),
                            kickFeed.everPushed() && to != Long.MIN_VALUE ? m -> J.utc(J.str(m, "created_at")) < to : m -> seen.has(J.str(m, "id")),
                            first ? 1 : KICK_PAGES);
                    if (!list.isEmpty()) whole = Math.max(whole, J.utc(J.str(list.get(list.size() - 1), "created_at"))); // the newest
                    org.json.JSONObject data = newest[0] == null ? null : newest[0].optJSONObject("data");
                    if (data != null) synchronized (kickFeed) {
                        if (kickFeed.pinFromList(kickListMadeAt(now, J.parseLong(cacheInfo[1]))))
                            kickPin(KickProvider.pinned(data.optJSONObject("pinned_message")), c0.id, myGen);
                    }
                    failures = 0;
                } catch (Exception ignored) {
                    failures++;
                }
                boolean joins = first && (list != null || failures >= 3); // (the list won't answer: the feed's lines show anyway)
                boolean alone = list == null && !first && kickFeed.overdue(now); // joined, and the feed connected anew: the same
                if (list != null || joins || alone) try { // (a list that didn't answer is asked again after the wait below)
                    // Shown under the lock the feed's lines wait on: one that comes meanwhile goes after these.
                    synchronized (kickEarly) {
                        long listAt = now - 1000 * Math.max(0, J.parseLong(cacheInfo[1])); // what the list held, as of then
                        boolean late = list != null && kickFeed.answersLate(); // the feed went ahead without it
                        boolean catchingUp = kickFeed.catchingUp(); // what was said before the feed connected: expected
                        java.util.Set<org.json.JSONObject> early = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
                        if ((joins || kickJoined == myGen) && (list == null ? kickFeed.without(oldest(kickEarly)) : kickFeed.covers(now, listAt, whole, oldest(kickEarly)))) {
                            early.addAll(kickEarly); // the feed's lines that waited: shown with the list's, in order
                            list = kickJoin(list == null ? java.util.Collections.emptyList() : list, kickEarly);
                            kickEarly.clear();
                        }
                        boolean handsOver = !fed && !first && kickFeed.trusted(); // the feed brings the lines from here on
                        int skip = first ? Math.max(0, list.size() - JOIN_LINES) : 0; // on joining, just the last few
                        int fresh = 0;
                        for (int i = skip; i < list.size(); i++) if (!seen.has(J.str(list.get(i), "id"))) fresh++;
                        long base = now, spacing = 0; // caught from the list while the feed brings the chat: at once (after what's due)
                        if (!fed) {
                            quiet = fresh == 0 ? quiet + 1 : 0;
                            waitMs = kickWait(cacheInfo[0], cacheInfo[1], quiet);
                            if (fresh > 0 && !first) {
                                long gap = Math.max(KICK_POLL_MS, Math.min(15_000, now - lastBatch));
                                gapMs = gapMs == 0 ? gap : (gapMs * 2 + gap) / 3; // steadied: one late batch doesn't swing it
                            }
                            if (fresh > 0) lastBatch = now;
                            long span = gapMs == 0 ? KICK_POLL_MS : gapMs;
                            // No batch comes after the one that hands over: it's caught up on quickly, or the feed's lines pile up behind it.
                            base = handsOver ? Math.max(now, kickDue) : kickBase(now, kickDue, span);
                            spacing = first || fresh == 0 ? 0 : handsOver ? kickSpacing(base, base, 0, fresh) : kickSpacing(now, base, span, fresh);
                        }
                        java.util.List<Long> unseen = new java.util.ArrayList<>();
                        int n = 0;
                        for (int i = 0; i < list.size(); i++) {
                            org.json.JSONObject m = list.get(i);
                            String id = J.str(m, "id");
                            if (id.isEmpty() || !firstTime(id, myGen)) continue;
                            if (i < skip) continue;
                            ChatSource.Message x = KickProvider.chatLine(m);
                            if (x == null || late && kickFeed.tooLate(x.at)) continue;
                            if (!early.contains(m)) unseen.add(x.at);
                            long at = fed ? kickNext(now) : base + spacing * n++; // read for every line: spread, as before
                            if (!fed) kickDue = at;
                            post(x.user, x.color, x.parts, x.badges, Service.KICK, c0.id, myGen, at, null,
                                    counted(first && !early.contains(m), x.roles), NO_SUPPORT, x.reply, false, x.at);
                        }
                        if (!first && !catchingUp && !late) kickFeed.read(unseen);
                        if (joins) kickJoined = myGen; // the feed's lines show as they come from now on (once it's read past their start)
                        first = false;
                    }
                } catch (RuntimeException odd) { // a list that can't be read never stops the chat
                    failures++;
                }
            }
            try {
                Thread.sleep(failures == 0 ? KICK_POLL_MS // looked at every second: the feed may drop, or connect anew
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

    /** When the newest comment handled in this Odysee chat was written. Under {@link #seen}'s lock. */
    private long odyseeNewest;

    /**
     * Whether an Odysee comment is a new line of its chat. A pinned one comes with every list, however old: written
     * before lines already handled it is only marked seen, or it would come back once {@link #seen} has forgotten it.
     */
    private boolean odyseeNew(org.json.JSONObject m, int myGen) {
        synchronized (seen) {
            long at = m.optLong("timestamp");
            if (!firstTime(J.str(m, "comment_id"), myGen) || m.optBoolean("is_pinned") && at < odyseeNewest) return false;
            odyseeNewest = Math.max(odyseeNewest, at);
            return true;
        }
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
                org.json.JSONObject pin = odyseePinned(list);
                if (pin == null) unpinned(myGen);
                else if (!pinSaid(J.str(pin, "comment_id")))
                    pinned(J.str(pin, "comment_id"), odyseeName(pin), null, parseColor("", odyseeName(pin)), Emotes.odyseeParts(odyseeSaid(pin)), null, Service.ODYSEE, c0.id, myGen);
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
                    if (id.isEmpty() || !odyseeNew(m, myGen) || i < skip) continue;
                    String user = odyseeName(m);
                    ChatStats cs = statsFor(first);
                    double tip = m.optDouble("support_amount", 0);
                    // Tips in dollars count towards Support earnings (LBC tips ended in 2025: counted, not priced)
                    if (cs != null && cs.on() && tip > 0) cs.support("Tips", 1, m.optBoolean("is_fiat") ? Math.round(tip * 100) : 0);
                    String text = odyseeSaid(m);
                    String label = Support.odysee(tip, m.optBoolean("is_fiat"));
                    if (text.isEmpty() && label == null) continue;
                    due = base + spacing * n++;
                    int[] kind = new int[1];
                    java.util.List<Emotes.Part> parts = Support.line(label, Emotes.odyseeParts(text), kind);
                    post(user, parseColor("", user), parts, null, Service.ODYSEE, c0.id, myGen, due, null, counted(first, kind[0] == SUPPORT_ONLY ? ChatStats.NOT_COUNTED : 0), kind[0], null, false, m.optLong("timestamp") * 1000);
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

    /** Who wrote an Odysee comment: its channel's name without the @. */
    static String odyseeName(org.json.JSONObject m) {
        String user = LEADING_AT.matcher(J.str(m, "channel_name")).replaceFirst("");
        return user.isEmpty() ? NAMELESS : user;
    }

    private static final String NAMELESS = "Anonymous";

    /** The name as drawn. Color, hiding and stats go by the name itself, the same in every language. */
    static String shownName(String user, Service service) {
        return service == Service.ODYSEE && NAMELESS.equals(user) ? I18n.t("Anonymous") : user;
    }

    /** What an Odysee comment says. Stickers come as <stkr>:NAME:<stkr>: the code alone, as an emote's. */
    static String odyseeSaid(org.json.JSONObject m) {
        return oneSpaced(ODYSEE_STICKER.matcher(J.str(m, "comment")).replaceAll("$1"));
    }

    /**
     * The comment pinned in an Odysee chat, among the comments it lists ({@code is_pinned}; they come with every
     * list, however old): the newest of them when there are several, since one box stays at the top; null: none.
     */
    static org.json.JSONObject odyseePinned(java.util.List<org.json.JSONObject> comments) {
        org.json.JSONObject newest = null;
        for (org.json.JSONObject m : comments) {
            if (!m.optBoolean("is_pinned") || J.str(m, "comment_id").isEmpty() || odyseeSaid(m).isEmpty()) continue;
            if (newest == null || m.optLong("timestamp") >= newest.optLong("timestamp")) newest = m;
        }
        return newest;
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

    /** Where YouTube's chat page keeps what stays at its top (the pinned message, a poll, a raid's notice): not among the chat's lines. */
    static final String YT_BANNER = "yt-live-chat-banner-manager,yt-live-chat-banner-renderer,#live-chat-banner";

    static final String YT_READ = "(function(){var d=document,out=[],Q=window.__rwQ||{},wait=0;" + WebStream.YT_AUTHOR
            // Who and what a line answers: YouTube names the person on a button, and gives their message (a Super Chat:
            // only those can be answered) when asked for the thread. The line waits for it, the others go on.
            + WebStream.YT_ANSWERS
            + "function answers(e,id){if(e.__rrId===id)return e.__rr;e.__rrId=id;e.__rr=null;"
            + "var b=answerButton(e);if(!b)return null;"
            + "var r=e.__rr={u:b.title,p:[],at:Date.now()};"
            + "try{var ep=b.onTap.innertubeCommand.showEngagementPanelEndpoint;"
            + "fetch('/youtubei/v1/get_panel?prettyPrint=false',{method:'POST',headers:{'Content-Type':'application/json'},"
            + "body:JSON.stringify({context:window.ytcfg.get('INNERTUBE_CONTEXT'),panelId:ep.identifier.tag,params:ep.globalConfiguration.params})})"
            + ".then(function(x){return x.json();}).then(function(o){var m=null;(function look(n){if(m||!n||typeof n!='object')return;"
            + "var s=n.liveChatItemDisplayRenderer;if(s&&s.item){m=s.item[Object.keys(s.item)[0]];return;}for(var k in n)look(n[k]);})(o);"
            + "var runs=m&&m.message&&m.message.runs||[];for(var k=0;k<runs.length;k++){var j=runs[k].emoji,t=j&&j.image&&j.image.thumbnails;"
            + "if(!j)r.p.push([runs[k].text||'']);else if(!j.isCustomEmoji)r.p.push([j.emojiId||'']);else if(t&&t.length)r.p.push([(j.shortcuts||[''])[0],t[t.length-1].url]);}"
            + "if(!runs.length&&m&&m.purchaseAmountText)r.p.push([m.purchaseAmountText.simpleText||'']);r.done=1;}).catch(function(){r.done=1;});}catch(x){r.done=1;}return r;}"
            // The message pinned at the top is on the page as one more chat message, in the banner: it's read apart
            // (pin), never as a line of the chat.
            // Lines read before are passed over at once: a chat keeps some 200 on the page, and few are new at a read.
            + "var all=d.querySelectorAll('yt-live-chat-text-message-renderer,yt-live-chat-paid-message-renderer'),els=[],pin=null;"
            + "for(var i=0;i<all.length;i++){var e=all[i];if(e.__rw===(e.id||true))continue;"
            + "if(!e.closest('" + YT_BANNER + "'))els.push(e);else if(!pin&&e.tagName.toLowerCase().indexOf('text-message')>=0)pin=e;}"
            + "function line(e,re){var name=authorName(e);"
            + "var m=e.querySelector('#message'),p=[];if(m)for(var n=m.firstChild;n;n=n.nextSibling){"
            + "if(n.nodeType==3)p.push([n.nodeValue]);else if(n.tagName=='IMG'){var al=n.alt||'';"
            + "if(al&&/^[^a-z0-9:]*$/i.test(al))p.push([al]);else if(n.src&&n.src.indexOf('http')==0)p.push([n.getAttribute('shared-tooltip-text')||al,n.src]);}"
            + "else p.push([n.textContent||'']);}"
            + "var am=e.querySelector('#purchase-amount,#purchase-amount-chip'),ph=e.querySelector('#author-photo img');"
            + "return {id:e.id,u:name,t:e.getAttribute('author-type')||'',p:p,paid:e.tagName.toLowerCase().indexOf('paid-message')>=0,a:am?am.textContent.trim():'',"
            + "ph:ph&&ph.src&&ph.src.indexOf('https://')==0?ph.src:'',r:re?{u:re.u,p:re.p}:null};}"
            + "if(Q.lines)for(var i=Q.join?Math.max(0,els.length-" + JOIN_LINES + "):0;i<els.length;i++){var e=els[i];"
            + "var re=answers(e,e.id);e.__wait=!!re&&!re.done&&Date.now()-re.at<" + YT_REPLY_WAIT_MS + ";if(e.__wait)wait++;}"
            + "if(Q.join&&wait)return JSON.stringify({o:[],w:wait,ok:true});" // on joining they all come together, in their order
            + "for(var i=0;i<els.length;i++){var e=els[i],id=e.id;if(Q.lines&&!Q.join&&e.__wait)continue;e.__rw=id||true;"
            + "out.push(line(e,e.__rrId===id?e.__rr:null));}"
            // Support that isn't a chat line (for Chat stats): Super Stickers, memberships and gifted memberships.
            + "var xs=d.querySelectorAll('yt-live-chat-paid-sticker-renderer,yt-live-chat-membership-item-renderer,ytd-sponsorships-live-chat-gift-purchase-announcement-renderer');"
            + "for(var i=0;i<xs.length;i++){var e=xs[i];if(e.__rw===(e.id||true))continue;e.__rw=e.id||true;var tg=e.tagName.toLowerCase();"
            + "var an=e.querySelector('#author-name'),mm=e.querySelector('#message'),am=e.querySelector('#purchase-amount-chip,#purchase-amount'),gt=e.querySelector('#primary-text,#header-primary-text'),g=((gt||mm||e).textContent||'').replace(an?an.textContent:'','').match(/\\b(\\d+)\\b/);"
            + "out.push({id:e.id,k:tg.indexOf('sticker')>=0?'sticker':tg.indexOf('gift')>=0?'gift':'member',u:authorName(e),"
            + "t:e.getAttribute('author-type')||'',x:mm?mm.textContent.trim():'',a:am?am.textContent.trim():'',g:g?+g[1]:1});}"
            + "return JSON.stringify({o:out,w:wait,pin:pin?line(pin,null):null,ok:!!d.querySelector('yt-live-chat-item-list-renderer')});})()";
    private static final long YOUTUBE_POLL_MS = 500;
    /** Reads a page that's still loading takes at the usual pace: a chat that's just loading starts as fast as ever. */
    static final int YT_LOADING_READS = 30;

    /**
     * Time before the next read of the chat page: every half second, less often while the chat is quiet (up to every
     * 2 s); a page that still shows no chat after {@link #YT_LOADING_READS} reads (15 s: a slow TV's page has loaded by
     * then; its chat is off, say) every 2 s, and after half a minute more every 10 s, not twice a second all stream long.
     */
    static long ytWait(int quiet, int notReady) {
        if (notReady >= YT_LOADING_READS + 15) return 10_000;
        if (notReady >= YT_LOADING_READS) return 2000;
        return YOUTUBE_POLL_MS * (quiet >= 8 ? 4 : quiet >= 3 ? 2 : 1);
    }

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

    /** How long a read of the chat page is waited for at a time (a busy TV may take longer: {@link PageReads}). */
    private static final long YT_ANSWER_MS = 5000;

    /**
     * Reads of a page, one at a time. A read marks the lines it takes, so one that answers late (the TV was busy) has the
     * only copy of them: it's waited for, not asked again beside it, and whenever its answer comes, that's the next one.
     */
    static final class PageReads {
        /** Waits in a row without an answer before the page is asked again: the read may be lost (its page went). */
        static final int LOST_AFTER = 3;
        private final java.util.concurrent.LinkedBlockingQueue<Object[]> answers = new java.util.concurrent.LinkedBlockingQueue<>();
        private int asked, answered, waits;

        /**
         * The next answer: {@code ask}, handed where the answer goes, is called unless a read is still under way. Null
         * when none came within {@code waitMs}, or the page couldn't be read.
         */
        String next(java.util.function.Consumer<java.util.function.Consumer<String>> ask, long waitMs) throws InterruptedException {
            if (answered == asked || waits >= LOST_AFTER) {
                waits = 0;
                int n = ++asked;
                ask.accept(r -> answers.add(new Object[]{n, r}));
            }
            Object[] got = answers.poll(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (got == null) {
                waits++;
                return null;
            }
            waits = 0;
            answered = (Integer) got[0]; // the page answers in order: one before it that didn't never will
            return (String) got[1];
        }
    }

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
        int quiet = 0, notReady = 0;
        PageReads reads = new PageReads();
        while (ircActive && myGen == gen && !a.isFinishing() && !a.isDestroyed()) {
            try {
                // A quiet chat is read less often (up to every 2 s); the first new line brings it back to every half second.
                Thread.sleep(ytWait(quiet, notReady));
                long again = pageLoad.again();
                if (again >= 0) {
                    Thread.sleep(again);
                    main.post(load);
                    reads = new PageReads(); // the page as it was is gone, with what was asked of it
                    notReady = 0; // loading anew: read as a page that's just loading
                    continue;
                }
            } catch (InterruptedException e) {
                break;
            }
            final String res;
            final boolean joining = first;
            try {
                res = reads.next(answer -> main.post(() -> {
                    if (web == null || myGen != gen || !url.equals(loaded)) answer.accept(null);
                    else web.evaluateJavascript(ytRead(joining, lines), answer::accept);
                }), YT_ANSWER_MS);
                if (res == null) continue;
            } catch (InterruptedException e) {
                break;
            }
            try {
                org.json.JSONObject o = new org.json.JSONObject(String.valueOf(new org.json.JSONTokener(res).nextValue()));
                if (!o.optBoolean("ok")) { // still loading, or a page with no chat on it: read less often the longer it goes on
                    notReady++;
                    continue;
                }
                notReady = 0;
                pageLoad.worked();
                if (o.has("pin")) { // (a read that waits for a reply's words says nothing of it)
                    org.json.JSONObject pin = o.optJSONObject("pin");
                    // The page says what is pinned with every read, twice a second: its words are only read when it's another.
                    String pinId = pin == null ? "" : pinId(J.str(pin, "id"), J.str(pin, "u"), pin.opt("p"));
                    if (pin == null) unpinned(myGen);
                    else if (!pinSaid(pinId)) {
                        ChatSource.Message top = youTubeMessage(pin);
                        if (top == null) unpinned(myGen); // nothing of it can be shown
                        else pinned(pinId, top.user, null, top.color, top.parts, top.badges, Service.YOUTUBE, c0.id, myGen);
                    }
                }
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
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject m = arr.optJSONObject(i);
                    if (m == null) continue;
                    // The page was loaded again (after a pause): its lines from before are there again, and were shown or passed over.
                    if (!firstTime(J.str(m, "id"), myGen) || i < skip) continue;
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
    private static final int RUMBLE_SILENCE_MS = 60_000;

    /** The Rumble stream whose page has no chat: its page isn't asked again each time the screen is laid out. */
    private String noChat;

    private void runRumble(Channel c0, int myGen) {
        Workers.Backoff backoff = new Workers.Backoff(2000, 30_000);
        String chatId = null;
        java.util.Map<String, String> badges = new java.util.HashMap<>();
        while (ircActive && myGen == gen && !a.isFinishing() && !a.isDestroyed()) {
            AutoCloseable open = null;
            try {
                if (chatId == null) chatId = RumbleProvider.chatId(c0.liveVideoId);
                if (chatId.isEmpty()) { // no chat on this stream
                    main.post(() -> {
                        if (myGen != gen) return;
                        noChat = c0.liveVideoId;
                        off();
                    });
                    return;
                }
                synchronized (seen) { // with release(): a chat closed while its page was read would stay registered for good
                    if (myGen != gen) return;
                    Emotes.preload(Service.RUMBLE, chatId, this);
                }
                Emotes.awaitLists(Service.RUMBLE, chatId, FIRST_LISTS_MS); // its emotes, before the feed is opened: nothing waits behind this
                java.net.HttpURLConnection feed = Http.openFeed(RumbleProvider.chatFeed(chatId), RUMBLE_SILENCE_MS);
                open = feed::disconnect;
                if (!connection.hold(open, () -> reading(myGen))) break;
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
                Connection.close(open);
                connection.letGo(open);
            }
            if (!ircActive || myGen != gen || !backoff.pause()) break;
        }
    }

    private void rumbleLines(org.json.JSONObject event, String chatId, java.util.Map<String, String> badges, int myGen) {
        org.json.JSONObject data = event.optJSONObject("data");
        String type = J.str(event, "type");
        if (rumbleUnpins(type, data)) unpinned(myGen);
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
        java.util.Map<String, org.json.JSONObject> users = byId(data.optJSONArray("users")), channels = byId(data.optJSONArray("channels"));
        org.json.JSONObject pin = rumblePinned(type, data);
        if (pin != null) {
            RumbleAuthor by = new RumbleAuthor(pin, users, channels);
            // Often its writer isn't among the event's users: it shows without a name then.
            pinned(J.str(pin, "id"), by.name, null, by.color, Emotes.rumbleParts(oneSpaced(J.str(pin, "text")), chatId), by.badges(badges), Service.RUMBLE, chatId, myGen);
        }
        org.json.JSONArray messages = data.optJSONArray("messages");
        if (messages == null) return;
        // On joining (or coming back), just the last few lines of what was said before.
        boolean init = "init".equals(type), joining;
        int skip = init ? Math.max(0, messages.length() - JOIN_LINES) : 0;
        joining = init && seen.isEmpty(); // coming back (a reconnect) sends them again: only new ones show then
        for (int i = 0; i < messages.length(); i++) {
            org.json.JSONObject m = messages.optJSONObject(i);
            if (m == null || !firstTime(J.str(m, "id"), myGen)) continue;
            if (i < skip) continue;
            RumbleAuthor by = new RumbleAuthor(m, users, channels);
            org.json.JSONObject user = by.user;
            String name = by.name;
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
            post(name, by.color, parts, by.badges(badges), Service.RUMBLE, chatId, myGen, 0, null, roles, kind[0], null,
                    false, J.utc(J.str(m, "time"))); // sent again after a reconnect, some are from before
        }
    }

    /** Who wrote a Rumble message, from the users and channels its event came with: the account, the channel it was written as, and what shows of them. */
    static final class RumbleAuthor {
        final org.json.JSONObject user, as;
        /** The channel's name, or the account's; empty when the event names neither. */
        final String name;
        final int color;

        RumbleAuthor(org.json.JSONObject m, java.util.Map<String, org.json.JSONObject> users, java.util.Map<String, org.json.JSONObject> channels) {
            user = users.get(m.optString("user_id"));
            as = channels.get(m.optString("channel_id")); // written as one of their channels
            // Hidden under one of their names (the account's, a channel's), they stay hidden writing as another, also in a pinned message.
            if (as != null && user != null) Store.alsoKnownAs(Service.RUMBLE, J.str(as, "username"), J.str(user, "username"));
            name = J.first(as == null ? "" : J.str(as, "username"), user == null ? "" : J.str(user, "username"));
            color = parseColor(user == null ? "" : J.str(user, "color"), name);
        }

        /** Their profile picture and badges ({@code known}: the chat's badge pictures); none for somebody the event doesn't name. */
        java.util.List<Emotes.Part> badges(java.util.Map<String, String> known) {
            if (name.isEmpty()) return null;
            String picture = J.first(as == null ? "" : J.str(as, "image.1"), user == null ? "" : J.str(user, "image.1"));
            return Badges.withAvatar(picture, Badges.rumble(user == null ? null : user.optJSONArray("badges"), known), name, color);
        }
    }

    /**
     * The message a Rumble chat event says is pinned: on joining ({@code init}) the one that is, in
     * {@code pinned_message}; later the one a {@code pin_message} event brings ({@code message}). null: the event
     * says nothing new is pinned.
     */
    static org.json.JSONObject rumblePinned(String type, org.json.JSONObject data) {
        org.json.JSONObject m = "init".equals(type) ? data.optJSONObject("pinned_message")
                : "pin_message".equals(type) ? (data.has("message") ? data.optJSONObject("message") : data.optJSONObject("pinned_message")) : null;
        return m == null || J.str(m, "id").isEmpty() || J.str(m, "text").trim().isEmpty() ? null : m;
    }

    /**
     * Whether a Rumble chat event says nothing is pinned (any more): {@code unpin_message}, joining a chat that has
     * none, or a newly pinned message that can't be shown (the one before it is no longer pinned either way).
     */
    static boolean rumbleUnpins(String type, org.json.JSONObject data) {
        return "unpin_message".equals(type) || (("init".equals(type) || "pin_message".equals(type)) && (data == null || rumblePinned(type, data) == null));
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
    private void runVaughn(Channel c0, int myGen) {
        String chan = "#vl-" + VaughnProvider.clean(c0.id);
        Workers.Backoff backoff = new Workers.Backoff(2000, 15_000);
        while (ircActive && myGen == gen && !a.isFinishing() && !a.isDestroyed()) {
            WebSocketLite ws = null;
            try {
                ws = new WebSocketLite(VaughnProvider.chatServer(c0.id), "/mvn", QUIET_MS);
                if (!connection.hold(ws, () -> reading(myGen))) break;
                ws.send("MVN AUTH guest");
                java.util.List<String[]> history = new java.util.ArrayList<>();
                boolean joined = false;
                while (ircActive && myGen == gen) {
                    String msg = ws.receiveOrQuiet();
                    if (msg == null) { // nobody spoke: is the server there? Only a second silence connects anew.
                        if (!ws.ask(null)) break;
                        continue;
                    }
                    backoff.worked(); // it answers: one that takes the connection and drops it is tried less and less often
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
                connection.letGo(ws);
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
     * what was shown. Lines a moderator took away since are gone from history: without them, two or more in a row will
     * do. Nothing shown yet, or history doesn't reach back to it: all of it (0).
     */
    static int newFrom(java.util.List<String> shown, java.util.List<String> history) {
        int from = after(shown, history);
        if (from > 0) return from;
        java.util.List<String> left = new java.util.ArrayList<>(shown);
        left.retainAll(new java.util.HashSet<>(history));
        return left.size() < 2 || left.size() == shown.size() ? 0 : after(left, history);
    }

    private static int after(java.util.List<String> shown, java.util.List<String> history) {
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
     * {user, text, history?, color, /me?}; null for anything else. Its chat is IRC's: a /me comes as Twitch's does.
     */
    static String[] vaughnLine(String line, String chan) {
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
        String action = actionText(text);
        if (action != null) text = action;
        String user = info.split(";", 2)[0].trim();
        if (user.isEmpty() || user.startsWith(":") || user.equalsIgnoreCase("vn")) return null;
        // The site's own notices: who came and went.
        if (user.equalsIgnoreCase("vaughn") && text.trim().startsWith("->")) return null;
        text = text.replace("&semi;", ";").replace("&#034;", "\"").replace("&quot;", "\"").replace("&#039;", "'")
                .replace("&#096;", "`").replace("&#092;", "\\").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim();
        if (text.isEmpty() || text.equals("<purged message>")) return null;
        String[] parts = info.split(";");
        String color = parts.length > 1 ? parts[1].trim() : "";
        return new String[]{user, text, hist ? "h" : null, color, action != null ? "me" : null};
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
        post(m[0], color, Emotes.vaughnParts(m[1]), null, Service.VAUGHN, c0.id, myGen, 0, null, counted(saidBefore, 0), NO_SUPPORT, null, m[4] != null, 0);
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
                      Service service, String channelId, int myGen, long dueAt, String[] twitch, int roles, int support, ChatReply reply) {
        post(user, color, parts, badges, service, channelId, myGen, dueAt, twitch, roles, support, reply, false, 0);
    }

    /**
     * {@code twitch}: a Twitch line's {message id, lower-case login, send time}, or null. {@code roles}: see {@link ChatStats}.
     * {@code support}: {@link #NO_SUPPORT}, {@link #WITH_SUPPORT} or {@link #SUPPORT_ONLY} (see {@link Support}).
     * {@code reply}: the message it answers, or null. {@code action}: a /me ({@link Emotes.Rendered#action}).
     * {@code sentAt}: when it was sent (epoch ms), where a chat can bring lines late; 0: just now, or not known.
     */
    private void post(String user, int color, java.util.List<Emotes.Part> parts, java.util.List<Emotes.Part> badges,
                      Service service, String channelId, int myGen, long dueAt, String[] twitch, int roles, int support, ChatReply reply,
                      boolean action, long sentAt) {
        ChatStats cs = roles == ChatStats.NOT_COUNTED ? null : stats;
        if (cs != null && myGen == gen) cs.message(user, roles, sentAt);
        if (pending.get() > MAX_WAITING) return; // hopelessly behind: skip rather than grow forever
        pending.incrementAndGet();
        try {
            render.execute(() -> {
                boolean behind = rushed(pending.getAndDecrement(), dueAt - android.os.SystemClock.uptimeMillis());
                if (myGen < chatGen) return; // another chat's
                // Nothing here asks the network: a line is drawn with the lists and pictures already on this device,
                // and what's missing comes into it afterwards (Emotes.fill). Only a chat's very first lines wait, a
                // moment at most, for the channel's lists that are already loading.
                java.util.Map<String, String> w = wordsOf(service, channelId);
                java.util.List<Emotes.Part> all = Support.pictured(Emotes.withWords(parts, w), service, channelId);
                if (cs != null) cs.emotes(all);
                Held line = new Held(user, color, all, badges, channelId, twitch, support, ChatReply.withWords(reply, w), action);
                synchronized (held) { // not shown (only Chat stats counts it): kept, and drawn if it shows (drawHeld)
                    if (myGen < chatGen || held.keep(line)) return;
                }
                Emotes.Rendered r = line.render(behind ? Emotes.Load.MEMORY : Emotes.Load.LOCAL, store.chatAvatars()); // behind: not even the disk
                Runnable show = () -> {
                    if (myGen < chatGen || nativePanel == null || a.isFinishing() || a.isDestroyed()) return;
                    appendNative(line, r);
                };
                // Read by a reader stopped since: not kept back, or the new one's lines would show before it.
                if (dueAt > android.os.SystemClock.uptimeMillis() && waiting.add(show, () -> myGen == gen)) main.postAtTime(() -> {
                    if (waiting.take(show)) show.run();
                }, dueAt);
                else main.post(show);
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            pending.decrementAndGet();
        }
    }

    /**
     * Lines waiting for their moment, in the order they show: each is taken once, when its moment comes or with all the
     * others before that. Added on the render thread, taken on the main thread.
     */
    static final class Waiting<T> {
        private final java.util.ArrayDeque<T> lines = new java.util.ArrayDeque<>();

        /** False when {@code still} says no: it doesn't wait. (Asked under the lock: none is added once they were all taken.) */
        synchronized boolean add(T line, java.util.function.BooleanSupplier still) {
            if (!still.getAsBoolean()) return false;
            lines.addLast(line);
            return true;
        }

        /** Its moment came: false when it was taken already. */
        synchronized boolean take(T line) {
            return lines.remove(line);
        }

        synchronized java.util.List<T> takeAll() {
            java.util.List<T> out = new java.util.ArrayList<>(lines);
            lines.clear();
            return out;
        }
    }

    /** The lines waiting for their moment show now, before those read after them: the last of them, as on joining (more would push each other off the top at once). */
    private void showWaiting() {
        java.util.List<Runnable> all = waiting.takeAll();
        for (Runnable show : all.subList(Math.max(0, all.size() - ChatLines.MAX_LINES), all.size())) show.run();
    }

    /** A line read and counted, with its words looked up, before its pictures are loaded and its view made. */
    static final class Held {
        final String user, channelId;
        final int color, support;
        final java.util.List<Emotes.Part> parts, badges;
        final String[] twitch;
        final ChatReply reply;
        final boolean action;
        /** A pinned message's: who it answers and @mentions (null: nobody). A line says it in its tag ({@link #tag}). */
        String[] about;

        Held(String user, int color, java.util.List<Emotes.Part> parts, java.util.List<Emotes.Part> badges, String channelId,
             String[] twitch, int support, ChatReply reply, boolean action) {
            this.user = user;
            this.color = color;
            this.parts = parts;
            this.badges = badges;
            this.channelId = channelId;
            this.twitch = twitch;
            this.support = support;
            this.reply = reply;
            this.action = action;
        }

        /** Its pictures, looked for as far as {@code how} says. */
        Emotes.Rendered render(Emotes.Load how, boolean avatars) {
            Emotes.Rendered r = Emotes.render(parts, how, Badges.resolve(badges, channelId, false), avatars, reply);
            r.action = action;
            return r;
        }
    }

    /**
     * The last lines read while they don't show (only Chat stats counts the chat: another stream is highlighted, or chat
     * is off): no view is made for them, nor their pictures loaded, until they show; then the last {@link ChatLines#MAX_LINES}
     * are drawn together. Filled on the render thread, taken on the main thread.
     */
    static final class HeldLines<T> {
        private final java.util.ArrayDeque<T> lines = new java.util.ArrayDeque<>();
        private final int most;
        private boolean shown;

        HeldLines(int most) {
            this.most = most;
        }

        /** Keeps {@code line} while lines don't show (the oldest go past the last {@code most}); false when it's to be shown now. */
        synchronized boolean keep(T line) {
            if (shown) return false;
            lines.addLast(line);
            if (lines.size() > most) lines.removeFirst();
            return true;
        }

        /** Lines show from now on (or not); the ones kept meanwhile, oldest first, to be drawn now. */
        synchronized java.util.List<T> shown(boolean on) {
            shown = on;
            if (!on || lines.isEmpty()) return java.util.Collections.emptyList();
            java.util.List<T> out = new java.util.ArrayList<>(lines);
            lines.clear();
            return out;
        }

        synchronized void clear() {
            lines.clear();
        }
    }

    private final HeldLines<Held> held = new HeldLines<>(ChatLines.MAX_LINES);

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
        if (kickSupport != null) kickSupport.close();
        kickSupport = null;
        AutoCloseable open = connection.take();
        // Closing TLS talks to the server, which Android forbids on the main thread.
        if (open != null) new Thread(() -> Connection.close(open), "chat-close").start();
        Thread t = ircThread;
        ircThread = null;
        if (t != null) t.interrupt();
    }

    /** Whether the reader started as {@code myGen} is still the one that reads chat. */
    private boolean reading(int myGen) {
        return ircActive && myGen == gen;
    }

    /**
     * The open connection of the reader that runs now. A reader stopped while it was still connecting can't put its own
     * in place of the new reader's, which would then stay open when chat stops.
     */
    static final class Connection {
        private AutoCloseable open;

        /** {@code c} is what {@link #take} closes from now on; false when its reader was stopped meanwhile (it closes it itself). */
        synchronized boolean hold(AutoCloseable c, java.util.function.BooleanSupplier current) {
            if (!current.getAsBoolean()) return false;
            open = c;
            return true;
        }

        /** Its reader has closed {@code c}; another reader's stays. */
        synchronized void letGo(AutoCloseable c) {
            if (open == c) open = null;
        }

        /** The one to close as chat stops, or null. */
        synchronized AutoCloseable take() {
            AutoCloseable c = open;
            open = null;
            return c;
        }

        static void close(AutoCloseable c) {
            if (c == null) return;
            try {
                c.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void runIrc(String login, int myGen) {
        Random rnd = new Random();
        Workers.Backoff backoff = new Workers.Backoff(2000, 15_000);
        while (ircActive && myGen == gen && !a.isFinishing() && !a.isDestroyed()) {
            Socket sock = null;
            try {
                sock = WebSocketLite.tls("irc.chat.twitch.tv", 6697, QUIET_MS);
                if (!connection.hold(sock, () -> reading(myGen))) break;
                BufferedWriter out = new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8));
                WebSocketLite.Lines in = new WebSocketLite.Lines(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
                out.write("CAP REQ :twitch.tv/tags twitch.tv/commands\r\n"); // commands: moderator removals (CLEARMSG, CLEARCHAT)
                out.write("PASS SCHMOOPIIE\r\n");
                out.write("NICK justinfan" + (10000 + rnd.nextInt(89999)) + "\r\n");
                out.write("JOIN #" + login + "\r\n");
                out.flush();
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
                    backoff.worked(); // it answers: one that takes the connection and drops it is tried less and less often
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
                    // USERNOTICE: subs, gifted subs, raids: for Chat stats, and shown in chat
                    if (cmd.equals("PRIVMSG") || cmd.equals("USERNOTICE")) parseAndPost(line, myGen);
                }
            } catch (Exception ignored) {
            } finally {
                Connection.close(sock);
                connection.letGo(sock);
            }
            if (!ircActive || myGen != gen || !backoff.pause()) break;
        }
    }

    /**
     * A Twitch chat line (PRIVMSG) or notice (USERNOTICE), read in one pass over its tags: what the line shows and what
     * Chat stats count. Tags' values are as sent (escaped), except the quoted reply's, which {@link #reply} reads.
     */
    static final class TwitchLine implements IrcTags {
        /** A USERNOTICE: a sub, gift or raid, with what they said if they said something. */
        boolean notice;
        /** A /me: shown as Twitch does, the name and then what they did ({@link #actionText}). */
        boolean action;
        String text = "", user = "", login = "", colorHex = "", emotes = "", badges = "", msgId = "", sentAt = "";
        String kind = "", recipient = "", plan = "", tagLogin = "", replyLogin = "", replyName = "", replyBody = "";
        long bits, months, massCount, viewers;
        boolean inMassGift;

        @Override
        public void tag(String k, String v) {
            switch (k) {
                case "id": msgId = v; break;
                case "tmi-sent-ts": sentAt = v; break;
                case "display-name": user = v; break;
                case "color": colorHex = v; break;
                case "emotes": emotes = v; break;
                case "badges": badges = v; break;
                case "bits": bits = J.parseLong(v); break;
                case "msg-id": kind = v; break;
                case "login": tagLogin = v; break;
                case "msg-param-cumulative-months": months = J.parseLong(v); break;
                case "msg-param-recipient-display-name": recipient = v; break;
                case "msg-param-mass-gift-count": massCount = J.parseLong(v); break;
                case "msg-param-viewerCount": viewers = J.parseLong(v); break;
                case "msg-param-community-gift-id": inMassGift = !v.isEmpty(); break;
                case "msg-param-sub-plan": plan = v; break;
                case "reply-parent-user-login": replyLogin = v; break;
                case "reply-parent-display-name": replyName = v; break;
                case "reply-parent-msg-body": replyBody = v; break;
                default:
            }
        }

        /** Whether there's a line to show: someone said it, and it says something (a notice may say nothing itself). */
        boolean shown() {
            return !user.isEmpty() && (notice || !text.isEmpty());
        }

        /** Who and what it answers, from its tags; null for an ordinary line. */
        ChatReply reply() {
            return replyLogin.isEmpty() ? null : ChatReply.of(J.first(untag(replyName), replyLogin),
                    java.util.Collections.singletonList(new Emotes.Part(untag(replyBody), null)));
        }
    }

    /** Where an IRC line's tags go as {@link #readTags} reads them: each key with its value as sent (escaped). */
    interface IrcTags {
        void tag(String key, String value);
    }

    /**
     * An IRC line's tags ({@code @key=value;key=value … } before the rest), each handed to {@code into} as it's read, in
     * one pass over the line (it runs for every chat line): where the rest of the line starts, 0 with no tags, or -1 for a
     * line that's only tags. A tag with no '=' is left out; a value keeps any '=' after the first.
     */
    static int readTags(String line, IrcTags into) {
        if (!line.startsWith("@")) return 0;
        int sp = line.indexOf(' ');
        if (sp < 0) return -1;
        for (int i = 1; i < sp; ) {
            int semi = line.indexOf(';', i);
            if (semi < 0 || semi > sp) semi = sp;
            int eq = line.indexOf('=', i);
            if (eq > i && eq < semi) into.tag(line.substring(i, eq), line.substring(eq + 1, semi));
            i = semi + 1;
        }
        return sp + 1;
    }

    /** One IRC line read as a Twitch chat line or notice; {@link TwitchLine#shown} is false for one with nothing to show. */
    static TwitchLine twitchLine(String line) {
        TwitchLine t = new TwitchLine();
        int pos = readTags(line, t); // a notice's are read even when it shows nothing: Chat stats count it
        if (pos < 0) return t;
        int priv = line.indexOf(" PRIVMSG #", pos);
        if (priv < 0) {
            priv = line.indexOf(" USERNOTICE #", pos);
            t.notice = priv >= 0;
        }
        if (priv < 0) return t;
        int colon = line.indexOf(" :", priv + (t.notice ? 13 : 10));
        if (colon < 0 && !t.notice) return t;
        String said = colon < 0 ? "" : line.substring(colon + 2);
        String action = actionText(said);
        t.action = action != null;
        // A /me keeps its words as sent: Twitch counts its emotes' places in them.
        t.text = action == null ? said.trim() : action.trim().isEmpty() ? "" : action;
        int bang = line.indexOf('!', pos);
        if (bang > pos + 1 && line.charAt(pos) == ':') t.login = line.substring(pos + 1, bang).toLowerCase(Locale.ROOT);
        if (t.notice) t.login = t.tagLogin.toLowerCase(Locale.ROOT); // a notice comes from the server, not the person
        if (t.user.isEmpty()) t.user = t.login;
        return t;
    }

    /**
     * A /me, as IRC writes it ("\u0001ACTION waves\u0001"): what it says, as sent (with no trimming, since Twitch counts its
     * emotes' places in these words); null for an ordinary message. A chat that drops the closing mark still counts.
     */
    static String actionText(String said) {
        if (!said.startsWith("\u0001ACTION")) return null;
        String rest = said.substring(7);
        if (rest.endsWith("\u0001")) rest = rest.substring(0, rest.length() - 1);
        if (rest.isEmpty()) return "";
        return rest.charAt(0) == ' ' ? rest.substring(1) : null; // "\u0001ACTIONS…" isn't one
    }

    /** The channel's numeric Twitch id, worked out once when its chat starts (its badges and cheers are looked up by it). */
    private volatile String twitchChannelId = "";

    /** A Twitch channel id as its badges and cheers are looked up by: Twitch's number, or "" for a login. */
    static String numericId(String id) {
        if (id == null || id.isEmpty()) return "";
        for (int i = 0; i < id.length(); i++) if (id.charAt(i) < '0' || id.charAt(i) > '9') return "";
        return id;
    }

    private void parseAndPost(String line, int myGen) {
        TwitchLine t = twitchLine(line);
        ChatStats cs = stats;
        if (t.notice && cs != null && cs.on()) cs.notice(t.kind, (int) t.viewers, t.plan); // subs, gifted subs, raids
        if (!t.shown()) return;
        // A name drawn in other letters than the login: hiding the login hides them too.
        if (!t.login.isEmpty() && !t.login.equalsIgnoreCase(t.user)) Store.alsoKnownAs(Service.TWITCH, t.user, t.login);
        int color = parseColor(t.colorHex, t.user);
        if (cs != null && cs.on() && t.bits > 0) cs.bits((int) Math.min(Integer.MAX_VALUE, t.bits));
        // A cheer on its own is support, not chat (its bits count under Support); with words beside it, it's a message too.
        ChatReply reply = t.reply();
        // The one answered is known by both names too: hiding either hides what answers them.
        if (reply != null && !t.replyLogin.equalsIgnoreCase(reply.to)) Store.alsoKnownAs(Service.TWITCH, reply.to, t.replyLogin);
        java.util.List<Emotes.Part> said = t.text.isEmpty() ? null : Support.withoutCheers(
                ChatReply.withoutName(Emotes.twitchParts(t.text, t.emotes), reply, t.replyLogin), t.bits);
        boolean counted = said != null && !said.isEmpty();
        String label = t.notice ? Support.twitch(t.kind, t.months, t.recipient, t.massCount, t.viewers, t.inMassGift, t.plan) : Support.bits(t.bits);
        if (t.notice && label == null && t.text.isEmpty()) return; // a notice that isn't support, or a gift its mass gift's line already says
        int[] shape = new int[1];
        java.util.List<Emotes.Part> parts = Support.line(label, said, shape);
        // A notice's words aren't counted as a message, as before: Chat stats count the notice under Support.
        post(t.user, color, parts, Badges.twitch(t.badges), Service.TWITCH, twitchChannelId, myGen, 0,
                new String[]{t.msgId, t.login, t.sentAt}, counted && !t.notice ? ChatStats.twitchRoles(t.badges) : ChatStats.NOT_COUNTED, shape[0], reply, t.action, 0);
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

    /** Who and what a Twitch line answers, from its tags; null for an ordinary line. */
    static ChatReply twitchReply(String line) {
        return twitchLine(line).reply();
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

    /** A CLEARMSG's or CLEARCHAT's tags: the message removed, how long a timeout is (none for a ban), and when. */
    static final class RemovalTags implements IrcTags {
        String target = "", duration;
        long at;

        RemovalTags(long now) {
            at = now;
        }

        @Override
        public void tag(String k, String v) {
            if (k.equals("target-msg-id")) target = v;
            else if (k.equals("ban-duration")) duration = v;
            else if (k.equals("tmi-sent-ts") && J.parseLong(v) > 0) at = J.parseLong(v);
        }
    }

    /** CLEARMSG (one message deleted) or CLEARCHAT (someone timed out or banned, or the whole chat cleared). */
    private void parseRemoval(String line, int myGen) {
        if (!line.startsWith("@")) return;
        RemovalTags tags = new RemovalTags(System.currentTimeMillis());
        if (readTags(line, tags) < 0) return;
        String target = tags.target, duration = tags.duration;
        long at = tags.at;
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
            if (myGen < chatGen) return;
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
     * Dims the line and adds why (once): it stays readable rather than vanishing; or, with "Show
     * removed messages" off, it goes, as on Twitch.
     */
    private void markRemoved(TextView t, String label) {
        String[] m = (String[]) t.getTag(R.id.chat_msg);
        if (m == null || m.length > 3) return; // already marked
        t.setTag(R.id.chat_msg, new String[]{m[0], m[1], m[2], label});
        SpannableStringBuilder b = new SpannableStringBuilder(t.getText());
        int start = b.length();
        b.append("  ").append(I18n.t(label));
        b.setSpan(new ForegroundColorSpan(DELETED), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(new StyleSpan(Typeface.ITALIC), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(new android.text.style.RelativeSizeSpan(0.8f), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        t.setText(b);
        int f = (t.getTag() instanceof Integer ? (Integer) t.getTag() : 0) | REMOVED;
        t.setTag(f);
        boxLine(t, store, serviceOf(t, null)); // dimmed, or marked while those are highlighted
        if (hidden(f, store)) t.setVisibility(View.GONE);
    }

    private void appendNative(Held line, Emotes.Rendered r) {
        TextView t = lineView(line, r);
        nativePanel.addLine(t);
        if (r.pending) Emotes.fill(t, store.chatAvatars()); // pictures it was shown without come in when they've loaded
    }

    /**
     * The lines kept while this chat didn't show ({@link HeldLines}), drawn together as it shows, before what comes
     * next: their pictures from memory now, the rest coming into them as they load (as for any line drawn in a hurry).
     */
    private void drawHeld(java.util.List<Held> back) {
        if (back.isEmpty() || nativePanel == null) return;
        showWaiting(); // read before them
        boolean avatars = store.chatAvatars();
        nativePanel.addHeld(back, h -> h.render(Emotes.Load.MEMORY, avatars), this::lineView, avatars);
    }

    /** A line's view, tagged for the filters and moderator removals. */
    private TextView lineView(Held line, Emotes.Rendered r) {
        r.streamer = streamer;
        SpannableStringBuilder b = Emotes.spannable(a, shownName(line.user, currentChannel == null ? null : currentChannel.service), ChatLines.readable(line.color), r, store);
        TextView t = ChatLines.line(a, b, store.chatSize(), ChatLayout.seeThrough(store));
        // Filtered lines stay in the list, hidden, so switching a setting applies at once both ways.
        String said = textOf(r.parts);
        tag(t, line.user, r.emoteOnly, isBot(line.user, said), line.support, store, currentChannel == null ? null : currentChannel.service, line.reply == null ? null : line.reply.to, said);
        if (line.twitch != null) {
            t.setTag(R.id.chat_msg, line.twitch);
            String why = removedWhy(line.twitch);
            if (why != null) markRemoved(t, why);
        }
        return t;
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

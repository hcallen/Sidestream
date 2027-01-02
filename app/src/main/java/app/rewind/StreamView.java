package app.rewind;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One stream on the player screen, live or past, with everything that goes with it: its player,
 * bars, chat, options and saving. The player screen ({@link MultiView}) holds one to four of these;
 * a single stream is simply one of them filling the screen, so a stream works the same however many
 * are showing.
 */
abstract class StreamView {
    /** The player screen around the streams. */
    interface Host {
        boolean started();

        /** How many streams are showing. */
        int count();

        /** The highlighted stream: the one with the sound, the keys and the chat. */
        boolean isActive(StreamView s);

        /** Closes this stream (the last one closes the player). */
        void closeStream(StreamView s);

        /** Back with nothing left to hide: with several streams, keeps this one; else leaves. */
        void back(StreamView s);

        /** Rows for the whole screen that go at the top of a stream's options. */
        void topRows(StreamView s, List<Sheet.Row> rows);

        /** Rows for the whole screen that go at the end of a stream's options. */
        void bottomRows(StreamView s, List<Sheet.Row> rows);

        /** Picks a stream to add beside this one. */
        void addStream(StreamView s);

        /** The picture height for this stream when nobody chose one for it. */
        int autoQuality(StreamView s);

        /** Several streams with their chats merged into one: that chat, which every stream's lines go to; else null. */
        ChatLines mergedChat();

        /** A stream's bar came up, went, or is another height. */
        void barMoved();

        /** A pinned message came into view in a stream's chat, or left it. */
        void pinSeenChanged();

        /** In the merged chat, the start of this stream's handle that tells it from the others ({@link ChatLines#shortHandles}). */
        String chatLetters(StreamView s);

        /** Something the badges show changed (title, quality). */
        void changed(StreamView s);

        /** Plays this live channel in this stream's place (its stream ended). */
        void switchTo(StreamView s, Channel c);

        /** Plays this past stream (or recording) in this stream's place, wherever the highlight is. */
        void replaceWith(StreamView s, Video v, long startMs);

        /** This sitting in the player, for the stats: one for every stream in it. */
        Stats.Session session();

        /** Tells the phone page what's on: every stream, the highlighted one marked. */
        void reportNow();
        int paneIndex(StreamView s);
    }

    /**
     * Opens the right kind of stream view: the app's own player for BitChute, Kick, Odysee, Rumble and Vaughn live, the
     * site's player for Twitch and YouTube.
     */
    static StreamView create(Activity a, Host host, FrameLayout box, Store store, Channel c, Video v, long startMs, boolean atLive) {
        Service s = v != null ? v.service : c.service;
        MemoryWatch.check(a, store, s == Service.TWITCH);
        StreamView view = s == Service.BITCHUTE || s == Service.KICK || s == Service.RUMBLE || s == Service.ODYSEE || (s == Service.VAUGHN && v == null)
                ? new NativeStream(a, host, box, store, c, v, startMs, atLive)
                : new WebStream(a, host, box, store, c, v, startMs, atLive);
        if (v == null) {
            ON_SCREEN.add(view);
            view.updateEndChecks();
        }
        return view;
    }

    final Activity a;
    final Host host;
    /** The pane the stream draws into. */
    final FrameLayout box;
    final Store store;
    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService io = Executors.newSingleThreadExecutor();
    boolean released;
    boolean muted;
    /** True once the stream's recording has taken over from this live stream (its live spot isn't saved then). */
    boolean handedOff;
    /** -1: automatic (Settings → Highest quality alone; shared with the others when several show); else a height, 0 = best. */
    int qualityOverride = -1;

    StreamView(Activity a, Host host, FrameLayout box, Store store) {
        this.a = a;
        this.host = host;
        this.box = box;
        this.store = store;
    }

    // ---------------- when a live stream ends ----------------

    /** How often a live stream on screen checks that it's still live; a "no" is checked again sooner ({@link #recheckAfter}). */
    private static final long END_CHECK_MS = 60_000, RECHECK_MS = 15_000;
    /** A result must belong to the current uninterrupted stretch of visible playback. */
    static final class EndChecks {
        private int generation;
        private boolean active;
        private int notLive;

        boolean change(boolean started, String mode, boolean sleepAtEnd) {
            boolean enabled = started && LiveEnd.looked(mode, sleepAtEnd);
            if (enabled == active) return false;
            active = enabled;
            generation++;
            notLive = 0;
            return true;
        }

        int ticket() { return generation; }
        boolean accepts(int ticket) { return active && ticket == generation; }
        int record(boolean live) { return notLive = live ? 0 : notLive + 1; }
    }

    private final EndChecks checks = new EndChecks();
    private boolean pendingEnd;

    void updateEndChecks() {
        if (released || endSeen || video() != null) return;
        if (!checks.change(host.started(), LiveEnd.watched(store, channel()), SleepTimer.atEnd())) return;
        if (!checks.active) main.removeCallbacks(endCheck);
        else if (pendingEnd) liveEnded();
        else main.postDelayed(endCheck, 5000);
    }

    private boolean endSeen, checkedOnce;
    private final Runnable endCheck = this::checkLiveEnd;
    /** Streams that may be showing, for raid news. */
    private static final java.util.Set<StreamView> ON_SCREEN = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /** {@code from} (any of its names or ids) just raided someone: its live stream on screen moves on now, no other one. */
    static void raidSeen(Service on, String... from) {
        for (StreamView s : new java.util.ArrayList<>(ON_SCREEN)) {
            Channel c = s.channel();
            if (!s.released && c != null && s.video() == null && Raids.is(c, on, from) && Raids.target(c) != null && !LiveEnd.OFF.equals(s.store.liveRaid())) s.liveEnded();
        }
    }

    /**
     * Asks the service whether the live channel is still live: two "no"s in a row and it has ended. (A player
     * can't always tell: a site's player may just show its own offline screen.) Only while Sidestream is on screen.
     */
    private void checkLiveEnd() {
        if (released || endSeen || !checks.active) return;
        final Channel c = channel();
        if (c == null || !c.live || !a.hasWindowFocus() || !LiveEnd.looked(LiveEnd.watched(store, c), SleepTimer.atEnd())) {
            checks.record(true);
            main.postDelayed(endCheck, END_CHECK_MS);
            return;
        }
        if (!LiveEnd.OFF.equals(store.liveRaid())) Raids.watch(c);
        if (!checkedOnce) {
            checkedOnce = true;
            // The first look comes early only for Twitch (a small request), so its raid can be heard from the start.
            if (c.service != Service.TWITCH) {
                main.postDelayed(endCheck, checkEvery(c));
                return;
            }
        }
        int ticket = checks.ticket();
        io.execute(() -> {
            final boolean stillLive = stillLive(c);
            main.post(() -> {
                if (!checks.accepts(ticket)) return;
                if (released || endSeen || channel() != c) {
                    if (!released && !endSeen) main.postDelayed(endCheck, checkEvery(c));
                    return;
                }
                int notLive = checks.record(stillLive);
                if (notLive >= 2) liveEnded();
                else main.postDelayed(endCheck, notLive > 0 ? recheckAfter(Provider.of(c.service).answerKeptMs()) : checkEvery(c));
            });
        });
    }

    /** Asks the service whether {@code c} is still live; true too when it couldn't tell (asked again later). On a worker thread. */
    static boolean stillLive(Channel c) {
        return !Boolean.FALSE.equals(liveNow(c));
    }

    /** What the service says of {@code c} now: live or not, or null when it couldn't tell. On a worker thread. */
    static Boolean liveNow(Channel c) {
        try {
            return Provider.of(c.service).stillOn(c);
        } catch (Exception e) {
            return null;
        }
    }

    /** How long after a "no" the service is asked again: past the time it keeps an answer, or the second "no" would be the first one read again. */
    static long recheckAfter(long keptMs) {
        return Math.max(RECHECK_MS, keptMs + 5000);
    }

    /** YouTube's check reads the channel's page, so it's done less often. */
    private static long checkEvery(Channel c) {
        return c.service == Service.YOUTUBE ? 3 * END_CHECK_MS : END_CHECK_MS;
    }

    /** The live stream on screen has ended (the player saw it, or the check did): what's next, once. */
    void liveEnded() {
        Channel c = channel();
        if (released || endSeen || c == null || video() != null) return;
        if (!host.started()) {
            pendingEnd = !LiveEnd.OFF.equals(LiveEnd.watched(store, c));
            return;
        }
        endSeen = true;
        main.removeCallbacks(endCheck);
        LiveEnd.offer(this, c);
    }

    /** Its live stream has ended, and hasn't come back since. */
    final boolean over() {
        return endSeen;
    }

    /** OK on a live stream that says it couldn't load tries again (true: it did): one that had ended may be back. */
    final boolean retried() {
        if (!retryOnOk()) return false;
        triedAgain();
        return true;
    }

    /**
     * An ended live stream was tried again: when the service says the streamer is back, its next end counts like its
     * first. Only then, and only when asked for like this: what was loaded can play on after an end, and a stream that
     * ended in a raid stays ended, whatever still plays.
     */
    private void triedAgain() {
        final Channel c = channel();
        if (released || !endSeen || c == null || Raids.target(c) != null) return;
        io.execute(() -> {
            final boolean back = Boolean.TRUE.equals(liveNow(c));
            main.post(() -> {
                Channel now = channel();
                if (back && !released && endSeen && now != null && now.key().equals(c.key())) liveAgain();
            });
        });
    }

    /** The streamer is back: this stream's next end is looked for, and acted on, like its first. */
    private void liveAgain() {
        endSeen = pendingEnd = false;
        checks.change(false, LiveEnd.OFF, false); // starts over, from no "not live" answers
        updateEndChecks();
    }

    // ---------------- what each kind of stream provides ----------------

    /** The live channel, or null for a past stream. */
    abstract Channel channel();

    /** The past stream (or recording), or null when live. */
    abstract Video video();

    /** Starts loading and playing. */
    abstract void begin();

    /** The screen came back: carry on. */
    abstract void resume();

    /** The screen went away: save and pause. */
    abstract void pause();

    /**
     * Sidestream went to the background (paused already): let go of the TV's decoders, which other apps need;
     * {@link #resume} takes them again. A site player's WebView lets go of its own once it's paused and hidden.
     */
    void freeDecoders() {
    }

    /** Saves, stops and frees everything. */
    abstract void release();

    /**
     * The waits this stream put on its screen's pill: ended when it closes (its threads stop, so their own end never
     * comes; in multi-view the screen stays).
     */
    final void endWaits() {
        ProgressPill p = ProgressPill.of(a);
        p.end(ProgressPill.key("carryOn", this));
        p.end(Ui.fromStartWait(io));
        endOwn("jump");
    }

    /** Keys for this stream; false lets the screen handle it. */
    abstract boolean key(KeyEvent e);

    abstract void setMuted(boolean m);

    abstract void refreshChatFilters();

    abstract void applyQuality();

    /**
     * A past stream's own synchronized chat replay, if its service has one (Kick): the same set-up in every player.
     * {@code place} keeps and places the panel before it starts looking for chat; {@code relayout} runs once it knows.
     */
    final ChatPanel replayChat(Video video, java.util.function.Consumer<ChatPanel> place, Runnable relayout) {
        ChatSource src = Provider.of(video.service).chat(video);
        if (src == null || video.startedAt <= 0) return null;
        ChatPanel p = new ChatPanel(a, src, store);
        p.chatOf(video, J.first(video.channelLogin, video.channelId));
        place.accept(p);
        p.lookForChat(video.startedAt, video.live ? System.currentTimeMillis() - video.startedAt : video.durationMs, relayout);
        return p;
    }

    /** Chat replay's width beside a past stream, dp. */
    static final int CHAT_W = 300;
    /** How long the live bar stays up after a key. */
    static final long LIVE_OVERLAY_MS = 6000;
    /** The key under a stream's bar: only the one nobody would guess (owner, 2026-12-31: OK, the arrows, and Back speak for themselves). */
    static final String OPTIONS_HINT = "Hold OK  options";
    /** ▲ held down closes the pinned message in chat, or with chats merged every stream's (owner's words, 2026-12-28). */
    static final String PIN_HINT = "Hold ▲  Dismiss pinned message", PINS_HINT = "Hold ▲  Dismiss pinned messages";

    /**
     * How to dismiss a pinned message, said only while one can be seen ({@code seen}: how many show in chat, which
     * takes pinned messages being switched on; owner, 2026-12-28): one, or several in a merged chat; null with none,
     * for {@link KeyHints#of} to leave out.
     */
    static String pinHint(int seen) {
        return seen <= 0 ? null : seen == 1 ? PIN_HINT : PINS_HINT;
    }

    /** Whether a pinned message can be seen in this stream's chat. */
    final boolean pinSeen() {
        LiveChat chat = liveChatView();
        return chat != null && chat.pinSeen();
    }

    /** A live stream's chat, set up the same in every player: it asks this stream whether chat is wanted and how many streams there are. */
    final LiveChat newLiveChat(Runnable onVisibilityChanged) {
        LiveChat chat = new LiveChat(a, io, main);
        chat.onVisibilityChanged = onVisibilityChanged;
        chat.wanted = () -> chatWanted(true);
        chat.several = this::several;
        chat.onPinSeen = () -> { // its bar says how to dismiss one only while it can be seen; so does the screen's, with several streams
            if (liveBar != null) liveBar.setPin(chat.pinSeen());
            host.pinSeenChanged();
        };
        return chat;
    }

    /** What a stream's own bar says of the keys: nothing with several streams, whose screen says it once for all. */
    static String barHint(boolean several) {
        return several ? null : OPTIONS_HINT;
    }

    /**
     * With several streams, whether an arrow moves between them: yes unless the stream's own bar uses it (buttons,
     * going back in a live one), and ◀ ▶ never seek a past stream (as for live ones: Rewind & fast-forward in its options).
     */
    static boolean arrowMovesBetween(int keyCode, boolean streamTakes, boolean past) {
        return !streamTakes || (past && sideways(keyCode));
    }
    /** A jump still loading after this long shows "Jumping to …" (a quick one shows nothing). */
    static final long JUMP_PILL_AFTER_MS = 500;

    /** A jump that has waited this long shows "Jumping to …"; a quicker one shows nothing. */
    static boolean jumpPillDue(long waitedMs) {
        return waitedMs >= JUMP_PILL_AFTER_MS;
    }

    /**
     * The options menu's "Open on your phone" row: a QR code for the past stream at that moment, or ({@code posMs} null)
     * for the channel of a live stream whose Chat menu doesn't have one; shown the same way as every other QR code. Back
     * returns to the menu, on this row.
     */
    final Sheet.Row phoneRow(Long posMs) {
        Video v = video();
        boolean past = posMs != null && v != null;
        return new Sheet.Row("📱  Open on your phone", past ? "A QR code for this stream at this moment" : "A QR code for this channel", () -> {
            Channel c = channel();
            if (past) Sheet.qr(a, "Open on your phone", v.title, SiteLinks.link(v, posMs), () -> reopenMenu("📱"));
            else Sheet.qr(a, "Open on your phone", c.name, SiteLinks.link(c), () -> reopenMenu("📱"));
        }, false).opens();
    }

    /** The Chat menu, the same in every player. */
    final ChatMenu chatMenu = new ChatMenu(this);

    /** Its live chat panel, if it has one. */
    LiveChat liveChatView() {
        return null;
    }

    /** Its chat stats, if any. */
    ChatStats chatStatsView() {
        return null;
    }

    /** A chat replay shows (or can show) for this past stream. */
    boolean replayChatHere() {
        return false;
    }

    /** The chat replay is the app's own panel (not a page's), so all its filters work. */
    boolean ownReplayPanel() {
        return true;
    }

    /** Whether Sidestream draws this stream's chat lines itself, so it can mark them; not a site's own chat page (Twitch's past streams). */
    boolean ownChatLines() {
        return true;
    }

    /** Where the chat replay comes from, for chat stats. */
    ChatSource replayChatSource() {
        return null;
    }

    /** Chat replay shown or hidden. */
    void toggleReplayChat() {
        toggleChat(false);
    }

    /** Live chat's place or look changed. */
    void applyLiveChat() {
        LiveChat lc = liveChatView();
        if (lc != null) lc.relayout();
    }

    /** The chat replay's place or look changed. */
    void applyReplayChat() {
        relayout();
    }

    /** The chat text size changed. */
    void chatTextSizeChanged() {
    }

    // ---------------- its options menus ----------------

    /** Hold OK is down and has opened the options: its release does nothing more. */
    boolean centerLongPressed;
    private long okDownAt;

    /** OK is down ({@code e}): true once, when it has been down long enough to be a hold (the options). */
    final boolean okHeld(KeyEvent e) {
        if (e.getRepeatCount() == 0) okDownAt = e.getEventTime();
        if (centerLongPressed || !Press.longEnough(true, e.getRepeatCount(), e.getEventTime() - okDownAt)) return false;
        centerLongPressed = true;
        return true;
    }

    /** A live stream's options (Menu or hold OK), the same in every player. */
    final void liveOptions() {
        menuLive = true;
        if (released || channel() == null) return;
        centerLongPressed = false;
        main.removeCallbacks(hideOverlay);
        openMenu(channel().name, rows -> {
            Channel channel = channel(); // as it is now: it's filled in after the stream opens
            if (qualityAdjustable()) rows.add(qualityRow());
            moreLiveRows(rows);
            rows.add(audioOnlyRow(this::audioOnlyOn));
            if (!several() && channel.live && behindFromPause() > 8000) rows.add(new Sheet.Row("🔴  Jump to live", "The stream is still live. Go to where it is now", this::playAtLive, false));
            if (Replays.canStart(channel, liveRec)) rows.add(new Sheet.Row("⏮  Watch from the start", null, this::watchFromStart, false));
            boolean chat = channel.live && channel.service.liveChat();
            if (chat) rows.add(chatMenu.row(true));
            rows.add(Ui.channelRow(a, channel.name, this::channel));
            // The Chat menu has the channel's code already: here only for a stream without that menu (owner, 2026-12-25).
            if (!chat) rows.add(phoneRow(null));
            rows.add(health().row(a, backTo(true, "📊")));
            if (!several()) rows.add(sleepRow(a, backTo(true, "🌙")));
        }, this::liveMenuClosed);
    }

    /**
     * The live options closed: a bar that was up when they opened goes after its usual time, as a past stream's does.
     * (It stayed until the next key, its clock drawn every second; review, 2026-12-28.) An offline channel's bar,
     * which has the buttons, stays.
     */
    private void liveMenuClosed() {
        Channel c = channel();
        if (!released && barTimed(c)) scheduleHide(LIVE_OVERLAY_MS);
    }

    /** Rows only this player's live streams have (YouTube's closed captions). */
    void moreLiveRows(List<Sheet.Row> rows) {
    }

    /** A past stream's options. */
    abstract void showOptions();

    /** The options menu last opened was the live one. */
    boolean menuLive;

    /** Opens this stream's options menu again (the one last shown: live or past), focused on a row. */
    final void reopenMenu(String rowStart) {
        backTo(menuLive, rowStart).run();
    }

    /** From a sub-menu: the live or past options menu again, on the row it came from. */
    final Runnable backTo(boolean live, String rowStart) {
        return () -> {
            if (released) return; // closed while the sub-menu was up: there's no menu to go back to
            returnTo = Fold.of(rowStart);
            if (live) liveOptions();
            else showOptions();
            returnTo = null;
            Sheet s = Sheet.current(a);
            if (s != null) s.focusRow(rowStart);
        };
    }

    /** From a sub-menu: the options menu again, on the Bookmarks row. */
    final void backToOptions() {
        backTo(false, "📑").run();
    }

    /** The Sleep timer row, the same in every menu; Back from its choices goes to {@code back}. */
    static Sheet.Row sleepRow(Activity a, Runnable back) {
        return new Sheet.Row("🌙  Sleep timer", SleepTimer.label(), () -> Ui.choiceSheet(a, "Sleep timer", SleepTimer.choices(), SleepTimer.choiceIndex(), SleepTimer::set, back), false).opens();
    }

    /** The channel being watched: a live stream's, or whose past stream it is. */
    private Channel watched(boolean live) {
        return live || video() == null ? channel() : Ui.channelOf(video());
    }

    /**
     * Follow or Unfollow the channel being watched, the same row in a live stream's menu and a past one's (owner,
     * 2026-12-23). It stays open and turns into the other; a live stream's bar shows the change too.
     */
    private Sheet.Row followRow() {
        final boolean live = menuLive;
        return Ui.followRow(store, () -> watched(live), c -> {
            if (live) liveBar.show(c);
        }, true);
    }

    /** This stream is the one the remote goes to now: the highlight is on its bar's buttons. {@code picked}: just now, so an offline channel's bar, hidden as another one was picked, comes back. */
    final void takeHighlight(boolean picked) {
        if (liveBar == null || !liveBar.hasButtons()) return;
        if (picked) showOverlay();
        else liveBar.focusFirst();
    }

    // ---------------- the paused sign ----------------

    /** The big sign over a paused stream ({@link PausedSign}); each player makes its own and says when it shows. */
    PausedSign pausedSign;

    /** Makes the paused sign over the picture ({@code over}, in {@code root}), standing in for {@code under} while it shows. */
    final void addPausedSign(FrameLayout root, java.util.function.Supplier<View> over, View... under) {
        pausedSign = new PausedSign(a, over, under);
        root.addView(pausedSign, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    /**
     * Says whether a chat lies over the picture ({@code chatOver}; beside it, the picture itself is narrower): the paused
     * sign and the play symbol then sit in the middle of what the chat leaves free (owner, 2026-12-23).
     */
    final void signClearOfChat(boolean chatOver) {
        if (pausedSign != null) pausedSign.covered(ChatLayout.sideRoom(box, store, chatOver));
    }

    /** Puts the paused sign up or takes it down; {@code played}: it is down because the stream plays again ({@link #playsAgain}). */
    final void showPaused(boolean on, boolean played) {
        if (pausedSign == null || pausedSign.shown() == (on && !released)) return;
        pausedSign.show(on && !released, played && !released);
    }

    /**
     * Whether a paused sign that comes down does so because the stream plays again, which gets the play symbol: you
     * are no longer pausing it, and it hasn't ended or failed (those take the sign away without one).
     */
    static boolean playsAgain(boolean pausedByYou, boolean ended, boolean failed) {
        return !pausedByYou && !ended && !failed;
    }

    // ---------------- audio only ----------------

    /** The black screen Audio only shows (each player puts it over its picture). */
    FrameLayout dimOverlay;
    private boolean eatDimUp;

    final void audioOnlyOn() {
        hideOverlays(); // under the black screen a bar would go on drawing its clock and its title unseen
        dimOverlay.setVisibility(View.VISIBLE);
        setAudioOnly(true);
    }

    /** Puts a stream's bar up, but not under Audio only's black screen, where it would be drawn unseen ({@link #dimKey} brings it back). */
    final void raise(View bar) {
        if (!audioOnlyShows()) bar.setVisibility(View.VISIBLE);
    }

    /** While Audio only is on, any key turns it off and does nothing else (its release too); true when the key was taken. */
    final boolean dimKey(KeyEvent e) {
        if (audioOnlyShows()) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                dimOverlay.setVisibility(View.GONE);
                setAudioOnly(false);
                if (!playingNow()) showOverlay(); // paused or ended meanwhile: the bar such a stream keeps
                eatDimUp = true;
            }
            return true;
        }
        if (eatDimUp) {
            if (e.getAction() == KeyEvent.ACTION_UP) eatDimUp = false;
            return true;
        }
        return false;
    }

    /** Whether a key now only turns Audio only off, or belongs to the press that just did: such a press does nothing else. */
    final boolean dimTakesKeys() {
        return eatDimUp || audioOnlyShows();
    }

    final boolean audioOnlyShows() {
        return dimOverlay != null && dimOverlay.getVisibility() == View.VISIBLE;
    }

    // ---------------- a live stream's bar, keys and saved spot ----------------

    /** The pictures of its bars and menus. */
    ImageLoader images;
    /** A live stream's channel bar (null for a past stream). */
    LiveBar liveBar;
    /** The live stream's recording, once found: quitting saves your spot in it to Continue watching. */
    Video liveRec;
    /** When the live stream first played (uptime ms; 0: not yet), and when its spot was last saved. */
    long livePlayStartMs, lastSave;

    /**
     * The bar's time is up: hides what should hide now (a paused stream keeps its bar). Nothing puts it off, a long title
     * still going by neither (owner, 2026-12-31: "just have a flat rule to dismiss always").
     */
    abstract void overlayTimedOut();

    final Runnable hideOverlay = this::overlayTimedOut;

    final void scheduleHide() {
        scheduleHide(OVERLAY_MS);
    }

    /** The bar's time starts over: {@code ms} from now it is up (a past stream's bar {@link #OVERLAY_MS}, a live stream's {@link #LIVE_OVERLAY_MS}). */
    final void scheduleHide(long ms) {
        main.removeCallbacks(hideOverlay);
        main.postDelayed(hideOverlay, ms);
    }

    /** Pauses the live stream, or plays on from the pause. */
    abstract void toggleLive();

    /** OK on a live stream that says it couldn't load tries again (true: it did). */
    boolean retryOnOk() {
        return false;
    }

    /**
     * Where the live stream is as its own player tells it ({position, length} ms), or null to go by when the stream
     * started ({@code startKnown}: the recording says when that was).
     */
    abstract long[] playerLiveSpot(boolean startKnown);

    /** Saves where you left off in a live stream so Continue watching resumes from that spot. */
    final void saveLive() {
        if (handedOff || !leads()) return;
        if (video() != null || liveRec == null || livePlayStartMs == 0) return;
        Channel ch = channel();
        if (ch != null && !Replays.canRewind(ch)) return;
        if (android.os.SystemClock.uptimeMillis() - livePlayStartMs < 5_000) return;
        long dur, pos;
        long[] own = playerLiveSpot(liveRec.startedAt > 0);
        if (own != null) {
            pos = own[0];
            dur = own[1];
        } else if (liveRec.startedAt > 0) {
            dur = Math.max(0, System.currentTimeMillis() - liveRec.startedAt);
            pos = livePaused && livePausedAt >= 0 ? livePausedAt : Math.max(0, dur - 15_000L - liveLagMs);
        } else {
            return;
        }
        if (dur <= 0 || pos < Store.MIN_RESUME_MS) return;
        lastSave = android.os.SystemClock.uptimeMillis();
        liveRec.durationMs = dur;
        Channel channel = channel();
        if (channel != null) {
            if (!channel.liveTitle.isEmpty()) liveRec.title = channel.liveTitle;
            if (!channel.liveThumb.isEmpty() && liveRec.thumb.isEmpty()) liveRec.thumb = channel.liveThumb;
        }
        store.save(liveRec, pos, dur);
        pictureFor(liveRec, pos, dur);
    }

    /** A live stream's keys: any key shows the channel bar; hold OK or Menu opens the options; Back hides the bar, then leaves. */
    final boolean liveKey(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean visible = liveBar.getVisibility() == View.VISIBLE;
        Channel channel = channel();
        if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) {
            if (down) {
                if (okHeld(e)) {
                    liveOptions();
                    return true;
                }
                // Still down, not yet a hold: nothing more to do (the first down showed the bar and pressed its button).
                if (e.getRepeatCount() > 0 || !visible || !liveBar.hasButtons()) return true;
            } else {
                if (centerLongPressed) {
                    centerLongPressed = false;
                    return true;
                }
                if (retried()) return true;
                if (channel != null && channel.live) {
                    toggleLive();
                    return true;
                }
                if (!visible) {
                    showOverlay();
                    return true;
                }
            }
            if (visible) showOverlay();
            return false;
        }
        if (!down) return false;
        if (k == KeyEvent.KEYCODE_BACK && visible) { // Back hides the bar first, as on every player
            main.removeCallbacks(hideOverlay);
            liveBar.setVisibility(View.GONE);
            return true;
        }
        if (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            if (e.getRepeatCount() == 0) {
                if (k == KeyEvent.KEYCODE_MEDIA_PLAY && !livePaused) return true;
                if (k == KeyEvent.KEYCODE_MEDIA_PAUSE && livePaused) return true;
                toggleLive();
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_MENU) {
            if (e.getRepeatCount() == 0) liveOptions();
            return true;
        }
        if (k == KeyEvent.KEYCODE_CHANNEL_UP || k == KeyEvent.KEYCODE_CHANNEL_DOWN) {
            if (e.getRepeatCount() == 0) MultiView.zap(this, k == KeyEvent.KEYCODE_CHANNEL_UP ? 1 : -1);
            return true;
        }
        if (!visible && (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
                || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            showOverlay();
            return true;
        }
        if (visible) showOverlay(); // keep it up while moving between buttons
        return false;
    }

    // ---------------- moving through a stream ----------------

    /** How long a past stream's bar stays up after a key. */
    static final long OVERLAY_MS = 4000;
    /** A spot chosen with ◀ ▶ is gone to once no key has followed for this long. */
    static final long SEEK_APPLY_MS = 700;
    /** While playing (pausing, seeking and leaving save at once): each save rewrites the positions file. */
    static final long SAVE_EVERY_MS = 15_000;

    /**
     * When a past stream's place is saved again as it plays: every {@link #SAVE_EVERY_MS}, and only once it has moved
     * since the last save. Paused or ended it stays put, so nothing is written; a spot chosen while paused still is.
     */
    static final class Autosave {
        /** Less than this isn't moving: a pause saves at once, a moment past where the player was last seen. */
        static final long MOVED_MS = 2000;
        private long seen = -MOVED_MS, movedAt;

        /** Asked as it goes, with where it is ({@code pos}); {@code lastSave}: when it was last saved, whatever for. */
        boolean due(long pos, long now, long lastSave) {
            if (Math.abs(pos - seen) >= MOVED_MS) {
                seen = pos;
                movedAt = now;
            }
            return movedAt > lastSave && now - lastSave > SAVE_EVERY_MS;
        }
    }

    private final Autosave autosave = new Autosave();

    final boolean autosaveDue(long posMs) {
        return autosave.due(posMs, android.os.SystemClock.uptimeMillis(), lastSave);
    }

    /**
     * How far one ◀ or ▶ moves ({@code repeat}: how long the key has been held, in repeats): the chosen step, then
     * at least 30 s, then two minutes.
     */
    static long seekStep(int repeat, long baseMs) {
        return repeat < 6 ? baseMs : repeat < 20 ? Math.max(30_000, baseMs * 2) : 120_000;
    }

    /** A past stream that was playing when the screen went away (a QR code, the phone page) carries on when it's back… */
    boolean playOnResume;
    long pausedAt;
    /** …if that's within this long. */
    static final long RESUME_WITHIN_MS = 30 * 60_000L;

    final boolean resumesPlaying() {
        return resumeDue(playOnResume, android.os.SystemClock.uptimeMillis(), pausedAt);
    }

    static boolean resumeDue(boolean wasPlaying, long now, long pausedAt) {
        return wasPlaying && now - pausedAt < RESUME_WITHIN_MS;
    }

    /** Shows its bar (title, position) for a moment. */
    abstract void showOverlay();

    /** Hides its bars (it is no longer highlighted). */
    abstract void hideOverlays();

    /** True while its own bar takes this arrow key (seeking, buttons, page pointer); otherwise arrows move between streams. */
    abstract boolean usesArrow(int keyCode);

    static boolean sideways(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
    }

    /** Chat, layout or highlight changed: places chat again (only the highlighted stream shows chat when several show). */
    abstract void relayout();

    private float barScale = 1;

    /**
     * The window's share of the screen ({@link BarSize#of}): this stream's bars are drawn to suit, smaller in a
     * multi-view window (owner, 2026-12-23). Bars made later take it as they're made ({@link #sizeBars()}).
     */
    final void sizeBars(float k) {
        if (k == barScale) return;
        barScale = k;
        sizeBars();
    }

    /** Gives the bars there are the size for this stream's window. */
    final void sizeBars() {
        StreamHealth h = health(); // the rewind bar of a live stream too, while it's up
        if (h != null) for (View bar : h.bottomBars) ((StreamBar) bar).size(barScale);
    }

    /** A bar over this stream came up, went, or moved: its own message and the screen's sit above it. */
    final void barMoved() {
        if (ownPill != null) liftOwn();
        host.barMoved();
    }

    /** The one message over this stream alone ("Jumping to…", "Going back to…"), made when it is first needed. */
    final ProgressPill ownPill() {
        if (ownPill == null) {
            ownPill = new ProgressPill(a, health().root);
            liftOwn();
        }
        return ownPill;
    }

    private ProgressPill ownPill;

    private void liftOwn() {
        StreamHealth h = health();
        if (h != null) ownPill.over(h.footTaken(Ui.dp(a, 8)));
    }

    /** That wait is over, if it was ever said. */
    final void endOwn(String key) {
        if (ownPill != null) ownPill.end(key);
    }

    /** Whether a live bar goes by itself: also over a stream that plays while its channel isn't known to be live (a line-up's, looked up only once open). */
    final boolean barTimed(Channel c) {
        return c != null && barTimed(c.live, playingNow());
    }

    static boolean barTimed(boolean live, boolean playing) {
        return live || playing;
    }

    /** A bar was made: it takes the size for this stream's window, and says what is set here. */
    final <B extends StreamBar> B newBar(B bar) {
        bar.facts = () -> facts(barSpeed(), SleepTimer.on() ? SleepTimer.label() : null, pictureHeight());
        bar.size(barScale);
        bar.moved = this::barMoved;
        return bar;
    }

    /** Something its chips say is another: a live stream's bar looks again (a past stream's looks every second). */
    final void factsChanged() {
        if (liveBar != null) liveBar.factsChanged();
    }

    /** The options menu as last opened: it says the quality. */
    private java.lang.ref.WeakReference<Sheet> optionsMenu;

    /** The picture has another size: the bar says so, and the options while they are open (just after Auto was chosen, too). */
    final void pictureChanged() {
        factsChanged();
        Sheet open = Sheet.current(a);
        if (open != null && optionsMenu != null && optionsMenu.get() == open) open.refresh();
    }

    /** What a bar's chips say: a speed other than the usual, the sleep timer once it's set, and the picture's quality once it's known (0: not yet). */
    static List<String> facts(float speed, String sleep, int height) {
        List<String> out = new ArrayList<>();
        if (speed != 1f) out.add(speedLabel(speed));
        if (sleep != null) out.add("🌙  " + I18n.t(sleep));
        if (height > 0) out.add(height + "p");
        return out;
    }

    /** How fast it plays (1: as usual), and how tall the picture it plays is (px; 0: not known). */
    abstract float barSpeed();

    abstract int pictureHeight();

    /** A place to go to is being chosen (◀ ▶), and nothing went there yet: Back calls it off. */
    abstract boolean choosing();

    /** A past stream's bar; null for a live one, or before it's made. */
    abstract SeekBar seekBar();

    /** This stream's panels (Stream health; the screen's Device status when its corner holds it). */
    abstract StreamHealth health();

    /** It has a timeline to move through: a past stream, a recording, or a live stream that can be rewound. */
    final boolean canSeek() {
        Channel c = channel();
        return video() != null || (Replays.canRewind(c) && c.liveStartedAt > 0);
    }

    /** Goes to where the stream is now, for a live stream that's behind; null when it's at live or not live. */
    final Runnable liveJump() {
        Video v = video();
        if (v != null) return v.live ? this::jumpToLive : null;
        Channel c = channel();
        return c != null && c.live && behindFromPause() > 8000 ? this::playAtLive : null;
    }

    /**
     * Whether a spot chosen on the bar of a recording means the live stream itself: the recording is of a stream that
     * is still going ({@code live}) and the spot is as far forward as the bar goes ({@code max}). The live stream then
     * takes over at once, rather than the recording's last seconds playing out first (owner, 2026-12-22).
     */
    static boolean seekGoesLive(long target, long max, boolean live) {
        return live && target >= 0 && target >= max;
    }

    /**
     * Whether the bar says "Finished" at a recording's end: never while its stream is still going. Then it is carrying
     * on (a newer copy, or the live stream), not over (owner, 2026-12-22: it said "finished" on a live stream).
     */
    static boolean saysFinished(boolean ended, boolean live) {
        return ended && !live;
    }

    /**
     * How far a stream that began at {@code startedAt} has got by the clock ({@code now}); when its start isn't known,
     * {@code loaded}: the length of what the player holds. Never before its start (a TV clock that runs behind).
     */
    static long liveEdge(long startedAt, long now, long loaded) {
        return Math.max(0, startedAt > 0 ? now - startedAt : loaded);
    }

    /**
     * Whether the bar of a stream still going says how far behind live it is: while it plays, at the end of its copy,
     * and while you hold it paused, when the gap grows by the second (owner, 2026-12-23). Not while it loads.
     */
    static boolean saysBehind(boolean live, boolean playing, boolean ended, boolean pausedByYou) {
        return live && (playing || ended || pausedByYou);
    }

    /** A recording of a stream that's still live: its live stream takes over. */
    final void jumpToLive() {
        if (isFinishing()) return;
        save();
        host.switchTo(this, liveOf(video()));
    }

    /** The live stream this recording is of. */
    static Channel liveOf(Video v) {
        Channel c = Ui.channelOf(v);
        c.live = true;
        if (v.service == Service.YOUTUBE || v.service == Service.RUMBLE) c.liveVideoId = v.id; // the recording is the live video itself
        return c;
    }

    /** Keeps the place in what's playing. */
    abstract void save();

    /** A live stream that's behind (it was paused) goes to where the stream is now. */
    abstract void playAtLive();

    /** Chat that is part of the stream's own page (Twitch past streams), so it can't sit in multi-view's chat column. */
    boolean chatInPage() {
        return false;
    }

    /** Tells the phone page what's on (every stream on the screen). */
    final void reportNow() {
        host.reportNow();
    }

    /** Where a past stream plays now (ms), for its link on the phone page. */
    abstract long playedMs();

    /** Set while {@link #leaving} saves: the one save a picture is taken with. */
    private boolean leaving;

    /**
     * The screen is about to go behind another, or close (its picture is still there to take; once it has stopped,
     * it isn't): where the stream's service has no pictures of its own for the Continue watching tile
     * ({@link LeftAt}), the place is saved now and the player's picture taken with it. Never as it plays: a copy
     * every few seconds cost dropped frames, CPU and memory.
     */
    final void leaving() {
        Video v = video() != null ? video() : liveRec;
        if (released || v == null || !takesPictures() || Previews.has(v)) return;
        leaving = true;
        try {
            save();
        } finally {
            leaving = false;
        }
    }

    /** Whether this player can take {@link #takePicture its own picture}; a service's page can't. */
    boolean takesPictures() {
        return false;
    }

    /** {@code saved} was just saved at {@code ms} of {@code durationMs}: its picture is taken, if this is the time for one. */
    final void pictureFor(Video saved, long ms, long durationMs) {
        if (!leaving || released || Previews.has(saved) || !inContinue(saved.live, ms, durationMs)) return;
        LeftAt.Ticket t = LeftAt.ticket(saved, ms);
        if (t != null) takePicture(t);
    }

    /** Whether a stream left there is in Continue watching: not one barely begun, and not one as good as finished. */
    static boolean inContinue(boolean live, long ms, long durationMs) {
        return ms >= Store.MIN_RESUME_MS && (live || !Store.atEnd(ms, durationMs));
    }

    /** Takes the picture the player shows now, for {@code t}. */
    void takePicture(LeftAt.Ticket t) {
    }

    /** Where a past stream carries on when it has to load again: where it plays, or where it was to start if it isn't there yet. */
    abstract long resumeMs();

    /** Where a stream still going is now, by the clock (ms from its start). */
    abstract long liveEdgeMs();

    /** How near its live end a stream still going counts as watched live. */
    static final long AT_LIVE_MS = 3 * 60_000;

    /**
     * The moment a stream's link names (ms; 0: none). One still going, watched at its live end, names none, so the
     * link opens it live again; watched further back, it names where that is.
     */
    static long linkMoment(boolean live, long playedMs, long liveEdgeMs) {
        return live && liveEdgeMs - playedMs < AT_LIVE_MS ? 0 : playedMs;
    }

    /** This stream for the phone page; null before it's known. */
    final NowOnTv.Now now() {
        Video v = video();
        if (v != null) {
            NowOnTv.Now n = new NowOnTv.Now(J.first(v.title, v.channelName), v.channelName, v.service.label, v.live,
                    SiteLinks.link(v, linkMoment(v.live, playedMs(), v.live ? liveEdgeMs() : 0)));
            n.moves = true;
            n.page = SiteLinks.link(v, 0);
            return n;
        }
        Channel c = channel();
        return c == null ? null : new NowOnTv.Now(J.first(c.liveTitle, c.name), c.name, c.service.label, c.live, SiteLinks.link(c));
    }

    /** True when it should be playing right now (not paused by you, not ended, not waiting on you). */
    abstract boolean expectPlaying();

    /**
     * Whether a stream that isn't moving has stalled, in every player: only one that has played before (a first load
     * is still loading, however slow: reloading it would only throw that load away), is meant to be playing, hasn't
     * ended, and isn't showing a message that it can't play (that one waits for OK, not for another try).
     */
    static boolean stallCounts(boolean everPlayed, boolean wantsToPlay, boolean ended, boolean saysItCantPlay) {
        return everPlayed && wantsToPlay && !ended && !saysItCantPlay;
    }

    /** Its picture or sound is playing right now (an ad too): what keeps the TV from going to sleep. */
    abstract boolean playingNow();

    /** Reloads it where it was (it stopped moving). */
    abstract void recover();

    /** It kept stalling through every reload ({@link Stall#spent}): the stream says so, and OK tries again. */
    abstract void stopped();

    /** "Press OK to try again.", on a line of its own under what went wrong. */
    static String tryAgain() {
        return "\n" + I18n.t("Press OK to try again.");
    }

    /** What a stream that has stopped says: the site's own reason ({@code why}) where it gave one, and how to try again. */
    static String stoppedSays(String why) {
        return (why == null || why.isEmpty() ? I18n.t("Playback stopped") : why) + tryAgain();
    }

    /** OK on a stream that said it stopped: three new reloads, starting with one now. */
    final void tryStalledAgain() {
        stall.again(android.os.SystemClock.uptimeMillis());
    }

    // ---------------- pausing live ----------------

    /** Paused by you while live; playing again carries on from there. */
    boolean livePaused;
    /** When it was paused (clock time), and where in the stream (ms from its start; -1 = not known). */
    long livePausedWall, livePausedAt = -1;
    /** How far behind its usual distance from live it plays, from earlier pauses. */
    long liveLagMs;
    /** The recording is being fetched, to carry on from the pause. */
    boolean carryingOn;

    /** Where the recording carries on: a moment before the pause, so nothing is missed. */
    long carryOnAt() {
        return Math.max(0, livePausedAt - 2000);
    }

    /** How far behind live the picture is because of pausing. */
    long behindFromPause() {
        return liveLagMs + (livePaused ? Math.max(0, System.currentTimeMillis() - livePausedWall) : 0);
    }

    /**
     * Paused for longer than the live player can go back: the stream's own recording carries on from there.
     * {@code known} is the recording found earlier, for when the stream has ended meanwhile; {@code none} runs
     * when there is no recording.
     */
    void carryOnFromPause(Channel c, Video known, Runnable none) {
        if (carryingOn) return;
        carryingOn = true;
        final long at = carryOnAt();
        ProgressPill.of(a).begin(ProgressPill.key("carryOn", this), I18n.t("Carrying on from where you paused…"));
        io.execute(() -> {
            Video rec = null;
            try {
                rec = Provider.of(c.service).liveRecording(c);
            } catch (Exception ignored) {
            }
            final Video v = rec != null ? rec : known;
            main.post(() -> {
                carryingOn = false;
                ProgressPill.of(a).end(ProgressPill.key("carryOn", this));
                if (isFinishing() || !livePaused || !host.isActive(this)) return; // still paused: OK tries again
                if (v == null) {
                    none.run();
                    return;
                }
                playInPlace(v, at);
            });
        });
    }

    /**
     * This stream's own recording takes its place (Watch from the start, going back through a live stream, carrying on
     * after a pause). The answer comes later: by then the highlight may be on another stream, which stays as it is,
     * and a stream that has closed meanwhile opens nothing.
     */
    final void playInPlace(Video v, long startMs) {
        if (released) return;
        handedOff = true; // its live spot isn't saved over where you are in the recording
        host.replaceWith(this, v, startMs);
    }

    /** Watch from the start: the live stream's recording, from its start or where you left off, takes its place. */
    final void watchFromStart() {
        if (released) return;
        Ui.watchFromStart(a, channel(), store, io, main, this::playInPlace);
    }

    /**
     * Which pane a stream's own recording goes in: the one the stream is in now ({@code panes}: each pane's stream),
     * never the highlighted one for being highlighted; -1 when the stream has closed or been replaced meanwhile.
     */
    static int ownPane(List<?> panes, Object stream, boolean released) {
        if (released || stream == null) return -1;
        for (int i = 0; i < panes.size(); i++) if (panes.get(i) == stream) return i;
        return -1;
    }

    // ---------------- stall watchdog ----------------

    /**
     * One stream's stall count: when it last played on, and how often it was reloaded in a row without playing since.
     * Only a position that goes forward about as fast as the clock is playing: a frozen live page still jumps from 0
     * to where the stream is now after every reload, and to it again later, without showing a second picture.
     */
    static final class Stall {
        /** Reloads in a row before it's left alone: it's likely really gone (it starts again once it plays). */
        private static final int TRIES = 3;
        /** Readings that must play on after a reload before the tries start over. */
        private static final int STEADY = 3;
        private long progressAt, lastPos = Long.MIN_VALUE, lastAt, recoveredAt;
        private int recoveries, steady;
        /** Its reloads are used up and it was said so ({@link #spent}): until it plays on or is tried again. */
        private boolean told;

        Stall(long now) {
            progressAt = lastAt = now;
        }

        /** The position at each reading while it should be playing. */
        void at(long posMs, long now) {
            long moved = lastPos == Long.MIN_VALUE ? -1 : posMs - lastPos, waited = now - lastAt;
            lastPos = posMs;
            lastAt = now;
            // Up to 2× speed, with room for a late reading; anything further is a jump (a seek, a resync), not playing.
            // (A live stream in the built-in player also steps back a little whenever its window moves on: not a stall.)
            if (moved <= 0 || moved > waited * 3 + 5_000) return;
            progressAt = now;
            if (++steady >= STEADY) {
                recoveries = 0;
                told = false;
            }
        }

        /** Waiting is expected (loading, paused): the clock restarts. */
        void waiting(long now) {
            progressAt = now;
        }

        /** Whether to reload it now: it hasn't played for stallMs, and the reload before this one had retryMs to work. */
        boolean due(long now, long stallMs, long retryMs) {
            return recoveries < TRIES && stalled(now, stallMs, retryMs);
        }

        private boolean stalled(long now, long stallMs, long retryMs) {
            return now - progressAt > stallMs && (recoveries == 0 || now - recoveredAt > retryMs);
        }

        /**
         * Whether to say it has stopped: its reloads are used up and the last one had its time too (owner, 2026-12-23:
         * until then the site's spinner turned for good with no word). True once, until it plays on or is tried again.
         */
        boolean spent(long now, long stallMs, long retryMs) {
            if (told || recoveries < TRIES || !stalled(now, stallMs, retryMs)) return false;
            told = true;
            return true;
        }

        /** It was said to have stopped, and hasn't played on since. */
        boolean stopped() {
            return told;
        }

        /** Tried again by the viewer: the reloads start over. */
        void again(long now) {
            recoveries = steady = 0;
            told = false;
            progressAt = now;
        }

        /** It can't go on: as when its reloads are used up. */
        void gaveUp() {
            recoveries = TRIES;
            told = true;
        }

        void reloaded(long now) {
            recoveredAt = progressAt = now;
            recoveries++;
            steady = 0;
        }
    }

    final Stall stall = new Stall(android.os.SystemClock.uptimeMillis());

    /** Called with the current position as it plays. */
    void noteProgress(long posMs) {
        stall.at(posMs, android.os.SystemClock.uptimeMillis());
    }

    /** Waiting is expected (loading, paused): the clock restarts. */
    void resetProgress() {
        stall.waiting(android.os.SystemClock.uptimeMillis());
    }

    /** Saving a live stream's spot and Up next belong to the highlighted stream. */
    boolean leads() {
        return host.count() <= 1 || host.isActive(this);
    }

    // ---------------- shared ----------------

    boolean isFinishing() {
        return released || a.isFinishing();
    }

    boolean isDestroyed() {
        return released || a.isDestroyed();
    }

    /** Closes this stream. */
    void finish() {
        host.closeStream(this);
    }

    /** In multi-view with other streams (some options then sit with the ones for all streams). */
    boolean several() {
        return host.count() > 1;
    }

    /** Chat runs for a single stream, for the highlighted one of several, or for every one while their chats are merged. */
    /** Chat stats counts this stream's chat even while its lines don't show (the rule live chat follows: {@link LiveChat#runs}). */
    final boolean statsCount() {
        return LiveChat.runs(false, chatHere(), true, several(), store.chatStats(), store.chatStatsPanel());
    }

    boolean chatHere() {
        return host.count() <= 1 || host.isActive(this) || merging();
    }

    /** Several streams with their chats merged into one: this stream's lines go there, not to its own chat. */
    boolean merging() {
        return host.count() > 1 && host.mergedChat() != null;
    }

    /** With chats merged: this stream's own choice to show its chat there (null: as the setting says). */
    private Boolean ownChat;

    /** Its chat is wanted: with chats merged, this stream's own choice; else the setting for live chat or chat replay. */
    boolean chatWanted(boolean live) {
        return wantedChat(merging(), ownChat, live ? store.liveChat() : store.chatVisible());
    }

    static boolean wantedChat(boolean merging, Boolean own, boolean setting) {
        return merging && own != null ? own : setting;
    }

    /** Shows or hides its chat: with chats merged, only this stream's (in the merged chat); else the setting. */
    void toggleChat(boolean live) {
        boolean on = !chatWanted(live);
        if (merging()) ownChat = on;
        else if (live) store.setLiveChat(on);
        else store.setChatVisible(on);
        relayout();
        host.changed(this);
    }

    /** This stream's own chat panels (live chat, chat replay, a page's lines read into one); none may be null. */
    abstract java.util.List<ChatLines> chatPanels();

    /** Its chat panels send their lines to the merged chat (when merging and its chat is wanted), or keep them. */
    void routeChat() {
        if (released) { // closing (pausing on the way can lay it out again): it never joins the merged chat again
            leaveMergedChat();
            return;
        }
        boolean can = chatCanShow();
        if (couldChat != null && couldChat != can) host.changed(this); // chat came (or went): the column comes or goes
        couldChat = can;
        ChatLines to = merging() && can && chatWanted(video() == null) ? host.mergedChat() : null;
        CharSequence mark = to == null ? null : chatMark();
        for (ChatLines p : chatPanels()) p.mergeInto(to, mark);
    }

    /** Whether its chat could show when last routed (null: not yet). */
    private Boolean couldChat;

    /** It has a chat to show: a live stream on a service with live chat, or a past stream with its chat replay. */
    boolean chatCanShow() {
        Video v = video();
        if (v != null) return replayChatHere();
        Channel c = channel(); // a live stream (its live mark may come later) on a service with live chat
        return c != null && c.service.liveChat();
    }

    /** Its bar's hint, now that there is one stream, or several. */
    void rehint() {
    }

    /** Its mark in the merged chat, and what it was made from. */
    private CharSequence chatMark;
    private String chatMarkKey = "";

    /**
     * The mark before its lines in the merged chat: the streamer's profile picture, small and round, or without one (or
     * until it loads) a circle with the start of their handle ({@link Host#chatLetters}) in a colour of its own.
     */
    private CharSequence chatMark() {
        String pic = picture();
        String letters = host.chatLetters(this);
        int color = LiveChat.nameColor("", name());
        float textPx = store.chatSize() * a.getResources().getDisplayMetrics().scaledDensity;
        int size = Emotes.badgeHigh(textPx, true), gap = Emotes.badgeGap(textPx, true);
        String key = pic + "|" + letters + "|" + color + "|" + size;
        if (key.equals(chatMarkKey)) return chatMark;
        chatMarkKey = key;
        Emotes.Pic got = Emotes.cached(pic.isEmpty() ? Badges.drawnText(letters, color) : pic); // letters: drawn at once
        chatMark = got == null || got.still == null ? ChatLines.mark(letters, color) : ChatLines.mark(Emotes.round(a, got.still, size), gap);
        return chatMark;
    }

    /** A picture that loaded can be asked for again: chat's push it out of memory while this stream's panels are hidden. */
    private final Asks<String> pictureAsks = new Asks<>();

    /** The streamer's profile picture once it's in memory (its address), else "" (see {@link #loaded}). */
    String picture() {
        Video v = video();
        Channel c = channel();
        String pic = loaded(J.first(v != null ? v.avatar : "", c != null ? c.avatar : ""));
        if (!pic.equals(pictureShown)) { // known later (a stream opened from a link) or already in memory: the mark follows
            pictureShown = pic;
            main.post(() -> {
                if (!released) routeChat();
            });
        }
        return pic;
    }

    /** The picture {@link #picture} last gave. */
    private volatile String pictureShown = "";

    /**
     * A picture's address once it's in memory, else "": it starts loading (off the main thread), and the merged
     * chat's mark and the panels show it from then on.
     */
    private String loaded(String pic) {
        if (pic == null || !pic.startsWith("https://")) return "";
        Emotes.Pic got = Emotes.cached(pic);
        if (got != null) return got.still != null ? pic : ""; // a moving one isn't drawn here: no use asking again
        if (!pictureAsks.ask(pic, android.os.SystemClock.uptimeMillis())) return "";
        try {
            io.execute(() -> {
                boolean loaded = Emotes.fetch(pic) != null;
                pictureAsks.done(pic, loaded, android.os.SystemClock.uptimeMillis());
                if (loaded) main.post(() -> {
                    if (!released) routeChat();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
        return "";
    }

    /** Its lines leave the merged chat (the stream is closing). */
    void leaveMergedChat() {
        for (ChatLines p : chatPanels()) p.leaveMerged();
    }

    /** Whether this stream's chat has badges before names (see {@link Badges}). */
    boolean hasBadges() {
        return service() == Service.KICK || service() == Service.TWITCH || service() == Service.RUMBLE;
    }

    /** Chats that show who's talking with their profile picture. */
    boolean hasAvatars() {
        return avatarsIn(service());
    }

    static boolean avatarsIn(Service s) {
        return s == Service.YOUTUBE || s == Service.RUMBLE;
    }

    Service service() {
        Video v = video();
        return v != null ? v.service : channel().service;
    }

    /** Whose stream this is, for its panels: "Name · Service". */
    String whoLabel() {
        Video v = video();
        Channel c = channel();
        if (v == null && c == null) return "";
        if (host.count() <= 1) return ""; // one stream: whose it is is plain
        return StreamHealth.who(name(), picture(), service(), loaded(SiteLinks.favicon(service())));
    }

    String name() {
        Video v = video();
        if (v != null) return J.first(v.channelName, v.channelLogin);
        Channel c = channel();
        return c == null ? "" : c.name;
    }

    /** The channel, also for a past stream (for line-ups and badges). */
    Channel channelForLineup() {
        Video v = video();
        return v != null ? Ui.channelOf(v) : channel();
    }

    /** What the stream is, for telling streams apart in pickers. */
    String key() {
        Video v = video();
        return (v != null ? v.key() : channel().key()).toLowerCase(java.util.Locale.ROOT);
    }

    /** The picture height to play at; 0 = best available. */
    int quality() {
        if (audioOnly) return AUDIO_ONLY_HEIGHT;
        if (qualityOverride >= 0) return qualityOverride;
        if (dropCapFor != host.count()) dropCap = 0; // lowered for dropping frames at another number of streams: fresh
        if (host.count() <= 1) return capped(Math.max(0, store.maxQuality()), dropCap);
        int chosen = store.multiQuality();
        return capped(chosen >= 0 ? chosen : host.autoQuality(this), dropCap);
    }

    // ---------------- Auto quality steps down when the picture keeps dropping frames ----------------

    /** The quality Auto was lowered to here for dropping frames (0: not lowered), and at how many streams on screen. */
    private int dropCap, dropCapFor;
    private final FrameDrops drops = new FrameDrops();

    /** {@code q} (0: best), kept to {@code cap} (0: none). */
    static int capped(int q, int cap) {
        return cap > 0 && (q <= 0 || q > cap) ? cap : q;
    }

    /** The next quality down from {@code height} (0 or less: from the best); 0 when there's none lower. */
    static int lower(int height) {
        for (int q : Options.QUALITIES) if (q > 0 && (height <= 0 || q < height)) return q; // highest first
        return 0;
    }

    /** Quality is left to Sidestream here (Auto, or Best available on its own): only then does it go down by itself. */
    private boolean autoQualityHere() {
        if (audioOnly || qualityOverride >= 0 || !qualityAdjustable()) return false;
        return host.count() <= 1 ? store.maxQuality() <= 0 : store.multiQuality() < 0;
    }

    /** Whether {@link #quality} is a height the viewer chose: for this stream, or in Settings or the multi-view menu. */
    final boolean qualityChosen() {
        return !audioOnly && qualityAdjustable() && !autoQualityHere() && quality() > 0;
    }

    /** Auto chosen again (here, or for all streams): it starts from the full Auto quality. */
    final void clearDropCap() {
        dropCap = 0;
        drops.reset();
    }

    /** Whether the player's dropped-frame count is worth reading now (every few seconds, with Auto quality). */
    final boolean dropsDue() {
        return autoQualityHere() && drops.due(android.os.SystemClock.uptimeMillis());
    }

    /**
     * The player's dropped-frame count so far (-1: unknown) and the picture's height now (0: unknown). Too many for a
     * while: one step lower, said in a notice.
     */
    final void noteDrops(long total, boolean playing, int height) {
        if (!autoQualityHere()) {
            drops.reset();
            return;
        }
        if (!drops.sample(total, playing, android.os.SystemClock.uptimeMillis())) return;
        int now = quality();
        if (now <= 0 && height <= 0) return; // the best, at a size it doesn't say: no step that would surely be lower
        int next = lower(now > 0 ? now : height);
        if (next <= 0) return; // already at the lowest
        dropCap = next;
        dropCapFor = host.count();
        applyQuality();
        host.changed(this);
        Ui.notice(a, I18n.f("%s was dropping frames: lowered to %s", name(), Options.qualityName(next)));
    }

    /** Audio only: a black screen, and the picture at its lowest so little data is used. */
    static final int AUDIO_ONLY_HEIGHT = 160;
    boolean audioOnly;

    void setAudioOnly(boolean on) {
        if (audioOnly == on) return;
        audioOnly = on;
        applyQuality();
    }

    /** False where the stream comes in one quality only, or the site's player can't be told which. */
    boolean qualityAdjustable() {
        return service().qualities();
    }

    /** The Audio only row; it saves data only where the quality can be lowered. */
    Sheet.Row audioOnlyRow(Runnable on) {
        return new Sheet.Row("🎧  Audio only", qualityAdjustable() ? "Black screen and the lowest picture quality, to save data" : "Black screen, sound only", on, false);
    }

    Sheet.Row qualityRow() {
        String value = qualityOverride < 0 ? Options.autoName(autoHeight(pictureHeight(), quality())) : Options.qualityName(qualityOverride);
        return new Sheet.Row("🎚  Quality", value, () -> {
            Ui.choiceSheet(a, "Quality", Options.qualityNames(), Options.autoIndex(qualityOverride), i -> {
                qualityOverride = Options.withAuto(i);
                if (qualityOverride < 0) clearDropCap();
                applyQuality();
                host.changed(this);
            }, () -> reopenMenu("🎚"));
        }, false).opens();
    }

    /** What the Quality row says Auto comes to (owner, 2027-01-01): the picture's height as it plays ({@code playing}), or, before that's known (0), the highest Auto allows. */
    static int autoHeight(int playing, int most) {
        return playing > 0 ? playing : most;
    }

    /** The rows for the whole screen at the top of the options. */
    /**
     * The order of a stream's own rows in its options menu, most used first, the same on every player, live or past
     * (by each row's icon). The screen's rows (Add stream, Change stream, and multi-view's) stay where they are.
     */
    static final String[] MENU_ORDER = {
            "🔴", // Jump to live
            "💬", // Chat
            "🎚", // Quality
            "⏩", // Speed
            "🏃", // Catch up to live
            "⏮", // Watch from the start / Start from the beginning
            "✓", // Mark as watched and close (owner, 2026-12-23: right below Start from the beginning)
            "📑", // Bookmarks
            "🎬", "🔥", "🔁", "⏳", // Clips, Hype moments, Most replayed (and while they load)
            "🔇", // Skip muted portions (Twitch past streams)
            "🔤", // Closed captions
            "🎧", // Audio only
            "🌙", // Sleep timer
            "📱", // Open on your phone
            "📊", // Stream health
            "☆", // Follow: from here on, the channel's
            "★", // Unfollow
            "📁", // Its groups, right below (owner, 2027-01-01)
            "👤", // The channel: its page has its past streams, so they have no row here (owner, 2026-12-23)
    };

    /** Where a row goes in {@link #MENU_ORDER}; one it doesn't name goes after them, in the order it was added. */
    static int menuRank(String title) {
        for (int i = 0; i < MENU_ORDER.length; i++) if (title != null && title.startsWith(MENU_ORDER[i])) return i;
        return MENU_ORDER.length;
    }

    /**
     * An options menu: the screen's rows first and last, this stream's own ({@code own}) between, most used first.
     * Live or past, the same rows sit in the same order: Follow or Unfollow, its groups, then the channel row (not a
     * Past streams row), which opens the channel's page.
     */
    private List<Sheet.Row> menuRows(java.util.function.Consumer<List<Sheet.Row>> own) {
        List<Sheet.Row> rows = new java.util.ArrayList<>();
        host.topRows(this, rows);
        List<Sheet.Row> mine = new java.util.ArrayList<>();
        own.accept(mine);
        mine.add(followRow());
        final boolean live = menuLive;
        Channel c = watched(live);
        Ui.addGroupsRow(mine, a, store, c, live ? () -> {
            if (!released) liveBar.show(watched(true)); // as it is by then: it is filled in after the stream opens
        } : null);
        mostUsedFirst(mine);
        rows.addAll(mine);
        host.bottomRows(this, rows);
        for (int i = 0; i < rows.size(); i++) rows.set(i, whileOpen(rows.get(i), () -> released));
        return rows;
    }

    /**
     * Rows of the options that share one, which opens them as a menu of its own: a past stream's options, and multi-view's,
     * had grown to 15 to 22 rows (owner, 2026-12-29). The same in every options menu.
     */
    enum Fold {
        /** Everything that goes to a moment of a past stream, or past one. */
        JUMP("🕒", "Jump to a moment", "📑", "🎬", "🔥", "🔁", "⏳", "🔇  Skip muted parts"),
        /** What is seldom changed; last in the menu. */
        MORE("⋯", "More options", "🎧", "🌙", "📱", "📊", "🖥");

        final String title, name;
        private final String[] starts;

        Fold(String symbol, String name, String... starts) {
            this.title = symbol + "  " + name;
            this.name = name;
            this.starts = starts;
        }

        private boolean has(String title) {
            for (String s : starts) if (title != null && title.startsWith(s)) return true;
            return false;
        }

        /** The one a row is in, by its title or its symbol; null: none, it stands in the options themselves. */
        static Fold of(String title) {
            for (Fold f : values()) if (f.has(title)) return f;
            return null;
        }

        /** Its rows among all the options, under the headings that part them there (multi-view: this stream's, all streams'). */
        List<Sheet.Row> of(List<Sheet.Row> all) {
            List<Sheet.Row> out = new java.util.ArrayList<>();
            Sheet.Row heading = null;
            int headings = 0;
            for (Sheet.Row r : all) {
                if (r.heading) heading = r;
                else if (has(r.title)) {
                    if (heading != null) {
                        out.add(heading);
                        headings++;
                    }
                    heading = null;
                    out.add(r);
                }
            }
            if (headings == 1) out.removeIf(r -> r.heading); // nothing to tell apart
            return out;
        }

        /** What is in it, under its name. */
        static String says(List<Sheet.Row> rows) {
            List<String> names = new java.util.ArrayList<>();
            for (Sheet.Row r : rows) if (!r.heading) names.add(I18n.t(r.title.substring(r.title.indexOf("  ") + 2).replaceFirst(" \\(\\d+\\)$", "")));
            return I18n.list(names);
        }

        /** All the options with each fold's rows behind one, which {@code open}s them, however few: every service's options have the same rows in the same place (owner, 2026-12-29). */
        static List<Sheet.Row> fold(List<Sheet.Row> all, java.util.function.Consumer<Fold> open) {
            List<Sheet.Row> out = new java.util.ArrayList<>(all);
            for (Fold f : values()) {
                List<Sheet.Row> in = f.of(all);
                if (in.isEmpty()) continue;
                int first = out.indexOf(in.get(0).heading ? in.get(1) : in.get(0));
                out.removeIf(r -> !r.heading && f.has(r.title));
                out.add(f == MORE ? moreAt(out) : first, new Sheet.Row(f.title, says(in), () -> open.accept(f), false).opens());
            }
            return labelled(out);
        }

        /** Where More options goes: last, but before the channel's rows when they end the menu, since it isn't about the channel. */
        private static int moreAt(List<Sheet.Row> rows) {
            int at = rows.size();
            while (at > 0 && ofChannel(rows.get(at - 1))) at--;
            return at;
        }

        private static boolean ofChannel(Sheet.Row r) {
            return !r.heading && (r.title.startsWith("☆") || r.title.startsWith("★") || r.title.startsWith("📁") || r.title.startsWith("👤"));
        }

        /** The options with the channel's rows under a label of their own, and no label left with nothing under it. */
        private static List<Sheet.Row> labelled(List<Sheet.Row> rows) {
            List<Sheet.Row> out = new java.util.ArrayList<>();
            boolean channel = false;
            for (Sheet.Row r : rows) {
                boolean opens = !channel && ofChannel(r);
                if ((r.heading || opens) && !out.isEmpty() && out.get(out.size() - 1).heading) out.remove(out.size() - 1);
                if (opens) out.add(Sheet.Row.heading(I18n.t("Channel")));
                channel |= opens;
                out.add(r);
            }
            return out;
        }
    }

    /** The fold a sub-menu's Back goes to, while the options are opened again for it. */
    private Fold returnTo;

    /** Opens the options with this stream's {@code own} rows among the screen's, or the fold that Back returns to. */
    final void openMenu(String title, java.util.function.Consumer<List<Sheet.Row>> own, Runnable closed) {
        if (returnTo != null) {
            openFold(returnTo, own, closed);
            return;
        }
        Sheet.showNamed(a, title, "", rows -> rows.addAll(Fold.fold(menuRows(own), f -> {
            if (!released) openFold(f, own, closed);
        }))).options(this::reopenMenu).onClose(closed);
        Sheet menu = Sheet.current(a);
        optionsMenu = new java.lang.ref.WeakReference<>(menu);
        Video v = menuLive ? null : video();
        Channel c = v == null ? channel() : Ui.channelOf(v);
        if (menu == null || c == null) return;
        menu.about(images, c.name, v == null ? c.avatar : v.avatar, v == null ? c.live : v.live, c.service,
                v != null ? c.name : c.live && c.viewers > 0 ? I18n.f("%s watching", Ui.count(c.viewers)) : I18n.t(c.live ? "LIVE" : "Offline"));
    }

    private Sheet openFold(Fold f, java.util.function.Consumer<List<Sheet.Row>> own, Runnable closed) {
        return Sheet.show(a, f.name, rows -> rows.addAll(f.of(menuRows(own)))).options(this::reopenMenu).onClose(closed).onBack(() -> reopenMenu(f.title));
    }

    /**
     * The same row, doing nothing once its stream has closed: a menu can outlive the stream it was opened for (the
     * stream's recording or its live stream takes its place while the menu is up), and its rows would then act on a
     * player that is gone.
     */
    static Sheet.Row whileOpen(Sheet.Row r, java.util.function.BooleanSupplier closed) {
        if (r.heading) return r;
        Sheet.Row g = new Sheet.Row(r.title, r.value, () -> {
            if (!closed.getAsBoolean() && r.action != null) r.action.run();
        }, r.keepOpen);
        final Runnable hold = r.hold;
        if (hold != null) g.hold = () -> {
            if (!closed.getAsBoolean()) hold.run();
        };
        g.off = r.off;
        g.service = r.service;
        g.live = r.live;
        g.iconFirst = r.iconFirst;
        g.icon = r.icon;
        g.tint = r.tint;
        g.swatch = r.swatch;
        g.about = r.about;
        g.raw = r.raw;
        g.rawValue = r.rawValue;
        g.holdStays = r.holdStays;
        g.again = r.again;
        g.opens = r.opens;
        g.wraps = r.wraps;
        g.key = r.key;
        g.images = r.images;
        g.picture = r.picture;
        g.wide = r.wide;
        g.large = r.large;
        g.faces = r.faces;
        g.viewers = r.viewers;
        return g;
    }

    /** A stream's own rows in {@link #MENU_ORDER}; the sort is stable, so rows of one kind keep their order. */
    static void mostUsedFirst(List<Sheet.Row> rows) {
        rows.sort(java.util.Comparator.comparingInt(r -> menuRank(r.title)));
    }

    /** The web players (Twitch's, YouTube's) draw their video 16:9 in their page. */
    static final float WEB_RATIO = 16f / 9;

    /** The video's box in a view {@code w} × {@code h} at its shape ({@code ratio}: width / height), as big as fits: {left, top, width, height}. */
    static int[] fit(int w, int h, float ratio) {
        int vw = w, vh = Math.round(w / ratio);
        if (vh > h) {
            vh = h;
            vw = Math.round(h * ratio);
        }
        return new int[]{(w - vw) / 2, (h - vh) / 2, vw, vh};
    }

    static final float[] SPEEDS = {1f, 1.25f, 1.5f, 1.75f, 2f};

    static String[] speedNames() {
        String[] out = new String[SPEEDS.length];
        for (int i = 0; i < out.length; i++) out[i] = SPEEDS[i] == 1f ? "Normal" : speedLabel(SPEEDS[i]);
        return out;
    }

    static int speedIndex(float s) {
        for (int i = 0; i < SPEEDS.length; i++) if (Math.abs(SPEEDS[i] - s) < 0.01f) return i;
        return 0;
    }

    static String speedLabel(float s) {
        return (s == (int) s ? String.valueOf((int) s) : String.valueOf(s)) + "×";
    }
}

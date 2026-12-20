package app.rewind;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Chat replay beside a past stream: messages appear as the video reaches the moment they were sent.
 * Fetches a little ahead of the playback position, and starts over after a seek.
 */
final class ChatPanel extends ChatLines {
    private static final long CONTEXT_MS = 30_000; // after a seek, show the half minute before it
    private static final long AHEAD_MS = 20_000;

    private final ChatSource source;
    private final Store store;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Reader read = new Reader();
    /** A request that failed is made again (its lines aren't stepped over): after a wait that grows, counted here. */
    private final Workers.Backoff retry = new Workers.Backoff(1000, 15_000);
    private int failures;
    private long retryAt;
    /** The same moment failing this many times in a row is given up on, so chat goes on after it. */
    static final int GIVE_UP = 5;

    /**
     * Where reading goes on after a request for {@code from} failed for the {@code failures}-th time in a row: the
     * same moment again, so no line is lost to a network blip; only after {@link #GIVE_UP} tries past what one answer covers.
     */
    static long afterFailure(long from, int failures) {
        return failures < GIVE_UP ? from : from + ChatSource.WINDOW_MS;
    }

    /** What has been read of the replay, and what waits for its moment. */
    static final class Reader {
        /** Lines waiting for their moment: past this many, reading ahead can wait. */
        static final int ENOUGH = 40;
        private final ArrayDeque<ChatSource.Message> pending = new ArrayDeque<>();
        private final Seen seen = new Seen(5000);
        /** Read up to here, and the moment being watched (-1: nothing yet). */
        long until = -1, now = -1;

        void startAt(long from) {
            pending.clear();
            seen.clear();
            until = Math.max(0, from);
        }

        /**
         * Whether going on to {@code to} starts the chat over: gone back, far ahead, or jumped so far past what was read
         * that a fresh start is nearer.
         */
        boolean startsOver(long to) {
            return until < 0 || to < now - 5000 || to > now + 90_000 || (to > now + 5000 && to - CONTEXT_MS > until);
        }

        /** More is read until the video is a good way behind what was read, or enough lines wait for it. */
        boolean wantsMore() {
            if (until >= now + AHEAD_MS) return false;
            int ahead = 0;
            for (java.util.Iterator<ChatSource.Message> it = pending.descendingIterator(); it.hasNext() && it.next().at > now; )
                if (++ahead >= ENOUGH) return false;
            return true;
        }

        /** An answer to what was asked from {@code from}. True when the next one is to be read at once (not a second later). */
        boolean got(long from, List<ChatSource.Message> list) {
            long last = from;
            for (ChatSource.Message m : list) {
                if (m.at > last) last = m.at;
                if (seen.first(m.id)) pending.addLast(m);
            }
            until = ChatSource.next(from, list.isEmpty(), last);
            return wantsMore();
        }

        /** The lines whose moment has come. */
        List<ChatSource.Message> due() {
            List<ChatSource.Message> out = new java.util.ArrayList<>();
            while (!pending.isEmpty() && pending.peekFirst().at <= now) out.add(pending.pollFirst());
            return out;
        }
    }

    private volatile int generation;
    private boolean fetching;
    private final TextView empty;
    /** The channel's emote words (Twitch / 7TV), loaded with the first batch. */
    private Service emoteService;
    private String emoteChannel = "";

    /** Where its messages come from (null for a feed a page fills). */
    ChatSource source() {
        return source;
    }

    ChatPanel(Context c, ChatSource source, Store store) {
        super(c);
        this.source = source;
        this.store = store;
        setOrientation(VERTICAL);
        setGravity(Gravity.BOTTOM);
        ChatLayout.background(this, false);
        setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12));
        empty = Ui.text(c, "Chat replay", 13, Ui.MUTED, true);
        addView(empty);
    }

    /** What the streamer may be called in this chat. */
    private java.util.Set<String> streamer = java.util.Collections.emptySet();

    /** Whose chat it is: emotes shown as pictures by {@code channel} (Twitch's numeric user id, or Kick's channel slug), and mentions of them. */
    void chatOf(Video video, String channel) {
        Service service = video.service;
        streamer = ChatReply.names(video.channelName, video.channelLogin, video.channelId);
        emoteService = service;
        emoteChannel = channel == null ? "" : channel;
        Emotes.preload(service, emoteChannel, this);
    }

    private boolean available;
    private Runnable onAvailable;

    /** Whether this stream has any recorded chat, as far as is known (see {@link #lookForChat}). */
    boolean available() {
        return available;
    }

    private void setAvailable() {
        if (available) return;
        available = true;
        if (onAvailable != null) onAvailable.run();
    }

    /**
     * Some past streams have no recorded chat at all. Looks for a message at moments spread over the stream and
     * runs {@code found} on the main thread at the first one (or when the site can't be asked: better to offer
     * chat than to hide it). Nothing happens when there's none.
     */
    void lookForChat(long startMs, long durMs, Runnable found) {
        onAvailable = found;
        final int points = 24;
        io.execute(() -> {
            int failed = 0;
            boolean any = false;
            for (int i = 0; i < points && !any && !Thread.currentThread().isInterrupted(); i++) {
                long at = startMs + Math.round(durMs * ((0.1 + i * 0.618) % 1) * 0.98); // evenly spread, in a mixed order
                try {
                    any = !source.after(at).isEmpty();
                } catch (Exception e) {
                    if (++failed >= 3) any = true;
                }
            }
            if (any) main.post(() -> {
                if (!io.isShutdown()) setAvailable();
            });
        });
    }

    /** How often {@link #update} is called. */
    private static final long UPDATE_MS = 1000;

    /** Call about once a second with the moment being watched (epoch ms). */
    void update(long nowMs) {
        if (nowMs <= 0) return;
        if (read.startsOver(nowMs)) reset(nowMs - CONTEXT_MS);
        read.now = nowMs;
        if (filters() != shownFilters) applyEmoteOnly();
        showAll(read.due(), UPDATE_MS);
        if (read.until >= nowMs) joining = false; // read up to here: from now on, lines come as they're said
        if (!fetching && read.wantsMore() && android.os.SystemClock.uptimeMillis() >= retryAt) fetch();
    }

    /** The chat just started (over): what was said before shows at once, as on joining live chat. */
    private boolean joining = true;
    /** When the last line is due on screen (uptime). */
    private long due;

    /** In place of when a line shows: it doesn't, it's only counted. */
    static final long UNSHOWN = -1;

    /**
     * When lines that came together show: spread evenly over the {@code everyMs} until the next ones, as live chat does;
     * all at once on joining. Lines that would be pushed off the top again at once are {@link #UNSHOWN}.
     */
    static long[] times(int lines, boolean joining, long now, long lastDue, long everyMs) {
        long over = joining ? 0 : everyMs;
        int skip = Math.max(0, lines - (joining ? MAX_LINES : MAX_LINES * 2));
        long base = LiveChat.pollBase(now, lastDue, over), spacing = LiveChat.pollSpacing(over, lines - skip, 600);
        long[] out = new long[lines];
        for (int i = 0; i < lines; i++) out[i] = i < skip ? UNSHOWN : base + spacing * (i - skip);
        return out;
    }

    private void showAll(List<ChatSource.Message> list, long everyMs) {
        long now = android.os.SystemClock.uptimeMillis();
        long[] times = times(list.size(), joining, now, due, everyMs);
        final int gen = generation;
        for (int i = 0; i < times.length; i++) {
            ChatSource.Message m = list.get(i);
            long at = times[i];
            if (at == UNSHOWN) {
                count(m);
                continue;
            }
            if (at <= now) {
                show(m);
                continue;
            }
            due = at;
            main.postAtTime(() -> {
                if (gen == generation) show(m);
            }, at);
        }
    }

    private void reset(long from) {
        generation++;
        fetching = false;
        failures = 0;
        retryAt = 0;
        retry.worked();
        joining = true;
        due = 0;
        startOver(empty);
        read.startAt(from);
        if (stats != null) stats.jumped();
    }

    private void fetch() {
        if (io.isShutdown()) return;
        fetching = true;
        final int gen = generation;
        final long from = read.until;
        final boolean behind = from < read.now; // catching up: pictures come into the lines afterwards
        io.execute(() -> {
            List<ChatSource.Message> got = null;
            try {
                got = source.after(from);
            } catch (Exception ignored) {
            }
            if (got != null) {
                // Read ahead of the video there's time: the channel's lists are waited for, and pictures downloaded.
                if (emoteService != null) Emotes.awaitLists(emoteService, emoteChannel, 10_000);
                java.util.Map<String, String> words = emoteService == null ? null : Emotes.wordsNow(emoteService, emoteChannel);
                for (ChatSource.Message m : got) {
                    if (Thread.currentThread().isInterrupted()) break;
                    List<Emotes.Part> parts = m.parts != null ? m.parts : java.util.Collections.singletonList(new Emotes.Part(m.text, null));
                    m.rendered = rendered(parts, words, m, behind ? Emotes.Load.LOCAL : Emotes.Load.ALL);
                    m.emoteOnly = m.rendered.emoteOnly;
                }
            }
            final List<ChatSource.Message> list = got;
            main.post(() -> {
                if (gen != generation) return;
                fetching = false;
                if (list == null) { // asked again in a moment: skipping ahead would lose the lines said there
                    read.until = afterFailure(from, ++failures);
                    if (read.until != from) failures = 0;
                    retryAt = android.os.SystemClock.uptimeMillis() + retry.next();
                    return;
                }
                failures = 0;
                retryAt = 0;
                retry.worked();
                if (read.got(from, list)) fetch();
            });
        });
    }

    /** Counts the replay for Chat stats as it plays (set by the stream view; may be null). */
    ChatStats stats;

    private void count(ChatSource.Message m) {
        ChatStats cs = stats;
        if (cs == null) return;
        if (m.support != LiveChat.SUPPORT_ONLY) cs.message(m.user, m.roles, m.at); // a cheer alone is support, not a message
        if (m.rendered != null) cs.emotes(m.rendered.parts);
    }

    private void show(ChatSource.Message m) {
        count(m);
        setAvailable();
        if (empty.getParent() != null) removeView(empty);
        SpannableStringBuilder b;
        if (m.rendered != null) {
            m.rendered.streamer = streamer;
            b = Emotes.spannable(getContext(), m.user, readable(m.color), m.rendered, store);
        } else {
            b = new SpannableStringBuilder();
            b.append(m.user);
            b.setSpan(new ForegroundColorSpan(readable(m.color)), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setSpan(new StyleSpan(Typeface.BOLD), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.append("  ").append(m.text);
        }
        TextView t = line(getContext(), b, store.chatSize(), clear);
        // Filtered lines stay in the list, hidden, so switching a setting applies at once both ways.
        LiveChat.tag(t, m.user, m.emoteOnly, LiveChat.isBot(m.user, m.text), m.support, store, emoteService);
        addLine(t);
        if (m.rendered != null && m.rendered.pending) Emotes.fill(t, store.chatAvatars()); // pictures it was shown without
    }

    /**
     * Messages read off a page that plays its own chat replay in step (Twitch past streams in multi-view):
     * shown as they come, in this panel's look, with emotes as pictures and the chat filters applied. {@code everyMs}:
     * how often the page is read.
     */
    void push(List<ChatSource.Message> list, long everyMs) {
        if (list.isEmpty() || io.isShutdown()) return;
        final int gen = generation;
        try {
            io.execute(() -> {
                // These lines show as they come: nothing here asks the network. Only the first ones wait, a moment
                // at most, for the channel's lists that are already loading.
                if (emoteService != null && !listsAwaited) {
                    listsAwaited = true;
                    Emotes.awaitLists(emoteService, emoteChannel, 1500);
                }
                java.util.Map<String, String> words = emoteService == null ? null : Emotes.wordsNow(emoteService, emoteChannel);
                java.util.Set<String> cheers = emoteService == Service.TWITCH ? Emotes.cheerNames(emoteChannel, false) : null;
                for (ChatSource.Message m : list) {
                    if (gen != generation || Thread.currentThread().isInterrupted()) return;
                    try {
                        prepare(m, words, cheers);
                    } catch (RuntimeException odd) { // one line that can't be read never takes the others with it
                        m.rendered = null;
                    }
                }
                main.post(() -> {
                    if (gen != generation) return;
                    if (filters() != shownFilters) applyEmoteOnly();
                    showAll(list, everyMs);
                    joining = false;
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    private volatile boolean listsAwaited;

    /** One line read off a page, made ready to show: its support counted and said as live chat says it, its pictures looked up. */
    private void prepare(ChatSource.Message m, java.util.Map<String, String> words, java.util.Set<String> cheers) {
        List<Emotes.Part> parts = m.parts != null ? m.parts : java.util.Collections.singletonList(new Emotes.Part(m.text, null));
        Support.countPage(stats, m.user, m.text, m.at, parts, cheers);
        // A sub, resub or gift: Twitch's page writes it as a line from the person, starting with their own name.
        // It says it as live chat does ("⭐ Resubscribed · 39 months · Tier 1"), the name only once.
        if (cheers != null && Support.pageNotice(m.user, m.text)) {
            int[] kind = new int[1];
            m.text = Support.pageSub(m.user, m.text);
            parts = Support.line(m.text, null, kind);
            m.support = kind[0];
        } else if (cheers != null) { // Twitch's page writes a cheer as words: shown as support, like live chat
            List<List<Emotes.Part>> said = new java.util.ArrayList<>();
            long bits = Support.pageCheers(parts, cheers, said);
            if (bits > 0) {
                int[] kind = new int[1];
                m.text = LiveChat.textOf(said.get(0)).trim();
                parts = Support.line(Support.bits(bits), said.get(0).isEmpty() ? null : said.get(0), kind);
                m.support = kind[0];
            }
        }
        m.rendered = rendered(parts, words, m, Emotes.Load.LOCAL);
        m.emoteOnly = m.rendered.emoteOnly;
    }

    /** After a seek: the page starts its chat over, so this does too. */
    void clearLines() {
        reset(0);
    }

    /** A line's pictures loaded (off the main thread): its emotes, badges, and the channel's own pictures in its support. */
    private Emotes.Rendered rendered(List<Emotes.Part> said, java.util.Map<String, String> words, ChatSource.Message m, Emotes.Load how) {
        List<Emotes.Part> parts = Emotes.withWords(said, words);
        return Emotes.render(Support.pictured(parts, emoteService, emoteChannel), how,
                Badges.resolve(m.badges, emoteChannel, how == Emotes.Load.ALL), store.chatAvatars(), ChatReply.withWords(m.reply, words));
    }

    private int shownFilters;

    private int filters() {
        return (store.hideEmoteOnly() ? 1 : 0) | (store.hideBots() ? 2 : 0) | (store.chatBadges() ? 4 : 0) | (store.showSupport() ? 8 : 0)
                | (store.chatAvatars() ? 16 : 0) | (store.streamerMentions() ? 32 : 0);
    }

    /** Shows or hides the filtered lines already on screen (after a filter setting changes). */
    void applyEmoteOnly() {
        shownFilters = filters();
        LiveChat.applyFilters(lines(), store, emoteService);
    }

    /** After the text size changes: resize the lines already shown. */
    void applyTextSize() {
        ChatLines at = lines();
        for (int i = 0; i < at.getChildCount(); i++) {
            View v = at.getChildAt(i);
            if (v instanceof TextView && v != empty) ((TextView) v).setTextSize(store.chatSize());
        }
    }

    private boolean clear;

    /** Clear: the video shows through, and text gets a shadow; otherwise a black panel (see {@link ChatLayout#seeThrough}). */
    void setClear(boolean on) {
        clear = on;
        ChatLayout.background(this, on);
        ChatLines at = lines();
        for (int i = 0; i < at.getChildCount(); i++) if (at.getChildAt(i) instanceof TextView) shadow((TextView) at.getChildAt(i), on);
    }

    /** Very dark name colours are hard to read on the dark panel. */
    void release() {
        generation++;
        io.shutdownNow();
        Emotes.release(this);
        main.removeCallbacksAndMessages(null);
    }
}

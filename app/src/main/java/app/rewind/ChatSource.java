package app.rewind;

import java.io.IOException;
import java.util.List;

/** Chat messages of a past stream, fetched in order from a point in time. */
interface ChatSource {
    final class Message {
        String id = "";
        long at; // epoch ms
        String user = "";
        int color = 0xFFB0B8BD;
        String text = "";
        /** Nothing but emotes and emoji (hidden when that setting is on). */
        boolean emoteOnly;
        /** The message in pieces (text and emote pictures); null: just {@link #text}. */
        java.util.List<Emotes.Part> parts;
        /** Shown before the name (see {@link Badges}); null: none. */
        java.util.List<Emotes.Part> badges;
        /** {@link LiveChat#NO_SUPPORT}, {@link LiveChat#WITH_SUPPORT} or {@link LiveChat#SUPPORT_ONLY} (see {@link Support}). */
        int support;
        /** Who and what it answers; null for an ordinary line. */
        ChatReply reply;
        /** What the sender's badges say, for Chat stats (see {@link ChatStats}). */
        int roles;
        /** Filled in off the main thread before showing: pieces with their pictures loaded. */
        Emotes.Rendered rendered;
        /** Read while its chat didn't show: {@link #rendered} has only the pictures that were in memory. */
        boolean light;
    }

    /** True when the text has no letters or digits once the site's emotes are taken out (only emoji, symbols, spaces). */
    static boolean onlyEmoji(String textWithoutEmotes) {
        String t = textWithoutEmotes;
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    /**
     * How much of the stream one answer of {@link #after} covers at least: Kick's chat history answers with the messages
     * of about the next 5 seconds, up to a full batch of {@link #FULL_BATCH} (a busy chat fills one in less). An empty
     * answer says only that nothing was said in this long after the moment asked for; a batch short of full is this
     * long's worth of chat.
     */
    long WINDOW_MS = 5000;
    int FULL_BATCH = 25;

    /**
     * Messages a minute in one answer of {@link #after}, of {@code count} messages sent between {@code firstAt} and
     * {@code lastAt}: a batch short of full is a window's worth; a full one covers less, so it counts for the time
     * its messages span (a second more, and never under a second).
     */
    static double perMinute(int count, long firstAt, long lastAt) {
        return perWindow(count, firstAt, lastAt) * 60_000 / WINDOW_MS;
    }

    /** The same measure for one window's time (what the hype map counts in). */
    static double perWindow(int count, long firstAt, long lastAt) {
        return count < FULL_BATCH ? count : count * (double) WINDOW_MS / Math.max(1000, lastAt - firstAt + 1000);
    }

    /** {@link #perWindow} of a batch (0 for none). */
    static double perWindow(List<Message> batch) {
        long lo = Long.MAX_VALUE, hi = Long.MIN_VALUE;
        for (Message m : batch) {
            lo = Math.min(lo, m.at);
            hi = Math.max(hi, m.at);
        }
        return batch.isEmpty() ? 0 : perWindow(batch.size(), lo, hi);
    }

    /**
     * Where a replay goes on reading after an answer to {@link #after}{@code (from)}: at the newest message it had
     * ({@code newest}; a batch stuck on one moment moves on by a second), and after an empty answer only as far as
     * that answer covers, so a slow chat's lines aren't stepped over.
     */
    static long next(long from, boolean empty, long newest) {
        if (empty) return from + WINDOW_MS;
        return newest <= from ? from + 1000 : newest;
    }

    /** Messages sent at or after {@code fromMs} (epoch ms), oldest first; a small batch per call. */
    List<Message> after(long fromMs) throws IOException;
}

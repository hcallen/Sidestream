package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/**
 * Looking for a past stream's chat (some have none) asks one moment at a time on the replay's reading thread: the
 * replay's own first reading doesn't wait behind 24 looks, and once it has found lines the looking stops.
 */
public class ChatLookTest {
    /** One thread's queue, run by hand. */
    private static final class Queue implements java.util.concurrent.Executor {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();

        @Override
        public void execute(Runnable r) {
            tasks.add(r);
        }

        void runOne() {
            tasks.poll().run();
        }
    }

    /** A replay's chat: empty at every moment, failing, or with a line from {@code from} on; it counts what it was asked. */
    private static final class Source implements ChatSource {
        final List<Long> asked = new ArrayList<>();
        long from = Long.MAX_VALUE;
        boolean fails;

        @Override
        public List<Message> after(long fromMs) throws IOException {
            asked.add(fromMs);
            if (fails) throw new IOException("offline");
            return fromMs >= from ? Collections.singletonList(new Message()) : Collections.emptyList();
        }
    }

    @Test
    public void theReplaysOwnReadingGoesBeforeTheNextLook() {
        Queue io = new Queue();
        Source chat = new Source();
        boolean[] stop = new boolean[1];
        List<String> order = new ArrayList<>();
        ChatPanel.look(io, chat, 0, 3_600_000, () -> stop[0], () -> order.add("found"));
        io.runOne(); // the first look
        io.execute(() -> order.add("read")); // the replay asks for its first lines meanwhile
        assertEquals("one look before it, not all the others", 2, io.tasks.size());
        io.runOne(); // that one look
        io.runOne();
        assertEquals(List.of("read"), order);
        assertEquals(2, chat.asked.size());
        stop[0] = true; // that reading found lines
        while (!io.tasks.isEmpty()) io.runOne();
        assertEquals("no look after it found chat", 2, chat.asked.size());
    }

    @Test
    public void stopsAtTheFirstMessage() {
        Queue io = new Queue();
        Source chat = new Source();
        chat.from = 0; // every moment has chat
        int[] found = new int[1];
        ChatPanel.look(io, chat, 0, 3_600_000, () -> false, () -> found[0]++);
        while (!io.tasks.isEmpty()) io.runOne();
        assertEquals(1, found[0]);
        assertEquals(1, chat.asked.size());
    }

    @Test
    public void noChatAtAllIsLookedForAtMost24Times() {
        Queue io = new Queue();
        Source chat = new Source();
        int[] found = new int[1];
        ChatPanel.look(io, chat, 1000, 3_600_000, () -> false, () -> found[0]++);
        while (!io.tasks.isEmpty()) io.runOne();
        assertEquals(0, found[0]);
        assertEquals(ChatPanel.LOOK_POINTS, chat.asked.size());
        for (long at : chat.asked) assertTrue(at >= 1000 && at <= 1000 + 3_600_000);
        assertEquals("spread over the stream", ChatPanel.LOOK_POINTS, new java.util.HashSet<>(chat.asked).size());
    }

    /** When the site can't be asked, chat is offered rather than hidden: after three failures. */
    @Test
    public void offeredWhenTheSiteWontAnswer() {
        Queue io = new Queue();
        Source chat = new Source();
        chat.fails = true;
        int[] found = new int[1];
        ChatPanel.look(io, chat, 0, 3_600_000, () -> false, () -> found[0]++);
        while (!io.tasks.isEmpty()) io.runOne();
        assertEquals(1, found[0]);
        assertEquals(3, chat.asked.size());
    }

    @Test
    public void aReadingThatFindsLinesStopsIt() throws Exception {
        String panel = Sources.main("ChatPanel");
        assertTrue(Sources.method(panel, "    void lookForChat(long startMs, long durMs, Runnable found) {").contains("() -> available || gotLines || io.isShutdown()"));
        assertTrue(Sources.method(panel, "    private void fetch() {").contains("if (!got.isEmpty()) gotLines = true;"));
    }
}

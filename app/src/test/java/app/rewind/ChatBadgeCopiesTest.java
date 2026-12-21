package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * A moving badge (a subscriber badge that plays) is one playing copy for each picture and size, shared by every line
 * that shows it, as emotes share theirs: not one decoded again from disk for each line on the main thread.
 */
public class ChatBadgeCopiesTest {
    /** Stands in for a playing copy: where it was sized. */
    private static final class Copy {
        int size;
    }

    /** As badgeSpan keys them: the size, then the picture. */
    private static Copy copyOf(Recent<Copy> copies, String url, int size, java.util.function.Supplier<Copy> make) {
        return copies.keep(size + " " + url, () -> {
            Copy c = make.get();
            if (c != null) c.size = size;
            return c;
        });
    }

    @Test
    public void oneCopyForEachPictureAndSize() {
        Recent<Copy> copies = new Recent<>(4);
        int[] made = new int[1];
        List<Copy> lines = new ArrayList<>();
        for (int i = 0; i < 45; i++) // a column of lines with the same badge
            lines.add(copyOf(copies, "https://x/sub.webp", 30, () -> {
                made[0]++;
                return new Copy();
            }));
        assertEquals("decoded once, not for every line", 1, made[0]);
        for (Copy c : lines) assertSame(lines.get(0), c);
        assertEquals(30, lines.get(0).size);
        Copy bigger = copyOf(copies, "https://x/sub.webp", 40, Copy::new);
        assertNotSame("another size: its own", lines.get(0), bigger);
        assertEquals(40, bigger.size);
        assertNotSame("another picture: its own", lines.get(0), copyOf(copies, "https://x/mod.webp", 30, Copy::new));
    }

    @Test
    public void fewAreKeptAndNoneIsMadeOfNothing() {
        Recent<Copy> copies = new Recent<>(2);
        Copy a = copyOf(copies, "a", 30, Copy::new);
        copyOf(copies, "b", 30, Copy::new);
        assertSame("used again: kept", a, copyOf(copies, "a", 30, Copy::new));
        copyOf(copies, "c", 30, Copy::new); // the least used (b) goes
        assertSame(a, copyOf(copies, "a", 30, Copy::new));
        boolean[] madeAgain = new boolean[1];
        copyOf(copies, "b", 30, () -> {
            madeAgain[0] = true;
            return new Copy();
        });
        assertTrue(madeAgain[0]);
        assertNull("can't be made (older Android, no file): none", copyOf(copies, "d", 30, () -> null));
        boolean[] tried = new boolean[1];
        copyOf(copies, "d", 30, () -> {
            tried[0] = true;
            return null;
        });
        assertTrue("not kept as missing: tried again later", tried[0]);
        assertSame("nothing made pushed none out", a, copies.get("30 a", 0));
    }

    /** Never too old: a copy stays until newer ones push it out, whatever the time. */
    @Test
    public void keptHoweverOld() {
        Recent<Copy> copies = new Recent<>(2);
        Copy a = copyOf(copies, "a", 30, Copy::new);
        assertSame(a, copies.get("30 a", Long.MAX_VALUE - 1));
    }

    /** Lines and pictures that load later both get their badge from the shared copies; the old per-line copy is gone. */
    @Test
    public void everyBadgeGoesThroughThem() throws Exception {
        String emotes = Sources.main("Emotes");
        String span = Sources.method(emotes, "    private static Badges.Span badgeSpan(");
        assertTrue(span.contains("d = badgeCopies.keep(size + \" \" + p.url, () -> badgeSized(ownCopy(p.url, pic), pic, size));"));
        assertFalse(span.contains(": ownCopy(p.url, pic);"));
        // Review, 2026-12-21: its own least-recently-used map was a copy of Recent's.
        assertTrue(emotes.contains("private static final Recent<Drawable> badgeCopies = new Recent<>(24);"));
        assertFalse(emotes.contains("class Copies"));
    }
}

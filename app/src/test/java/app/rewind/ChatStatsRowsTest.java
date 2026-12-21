package app.rewind;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Chat stats' and Stream health's panels refresh every 2 s: only the rows that changed are filled again (each fill
 * measures and styles its text anew), and the moving pictures the other rows still show keep playing.
 */
public class ChatStatsRowsTest {
    private static String[] row(String label, String value) {
        return new String[]{"3", label, value, "", "0"};
    }

    @Test
    public void onlyChangedRowsAreFilledAgain() {
        String[] messages = row("Messages", "1,204"), chatters = row("Chatters", "310");
        assertFalse(InfoPanel.refill(false, messages, row("Messages", "1,204"), false)); // the same: left as it is
        assertTrue(InfoPanel.refill(false, messages, row("Messages", "1,205"), false)); // one more message
        assertFalse(InfoPanel.refill(false, chatters, row("Chatters", "310"), false));
        assertTrue(InfoPanel.refill(false, null, chatters, false)); // a row that wasn't there
        assertTrue(InfoPanel.refill(true, messages, row("Messages", "1,204"), false)); // new rows, size or width: all of them
        assertTrue(InfoPanel.refill(false, messages, row("Messages", "1,204"), true)); // its picture was still loading
    }

    @Test
    public void picturesTheRowsShow() {
        List<String[]> items = Arrays.asList(
                new String[]{"0", "Chat stats " + InfoPanel.icon("https://p/title"), "", "", "0"}, // a title shows no pictures
                new String[]{"2", InfoPanel.icon(InfoPanel.ROUND + "https://p/streamer") + " Demo", "", "", "0"},
                row("Support", InfoPanel.icon("https://p/bits") + "\u00a0Bits 5  ·  " + InfoPanel.icon("⭐") + "\u00a0Subs 2"),
                row("Top emote", "12"));
        List<java.util.Set<String>> rows = new java.util.ArrayList<>();
        java.util.BitSet every = new java.util.BitSet();
        every.set(0, items.size());
        assertEquals(new HashSet<>(Arrays.asList("https://p/streamer", "https://p/bits", "⭐")), InfoPanel.pictures(rows, items, every));
        assertEquals(items.size(), rows.size());
        assertTrue(InfoPanel.pictures(items.get(3)).isEmpty());
    }

    /**
     * Each row's pictures are kept: a refresh reads only the rows it filled again, the others count with what they
     * showed, and rows that went away no longer count.
     */
    @Test
    public void onlyRefilledRowsAreReadAgain() {
        List<String[]> items = new java.util.ArrayList<>(Arrays.asList(
                row("Top emote", InfoPanel.icon("https://p/kappa") + " 12"),
                row("Support", InfoPanel.icon("https://p/bits") + " Bits 5")));
        List<java.util.Set<String>> rows = new java.util.ArrayList<>();
        java.util.BitSet both = new java.util.BitSet();
        both.set(0, 2);
        InfoPanel.pictures(rows, items, both);
        items.set(0, row("Top emote", InfoPanel.icon("https://p/lul") + " 13"));
        // Row 0 not filled again (the panel left it alone): what it showed still counts, and it isn't read.
        assertEquals(new HashSet<>(Arrays.asList("https://p/kappa", "https://p/bits")), InfoPanel.pictures(rows, items, new java.util.BitSet()));
        java.util.BitSet first = new java.util.BitSet();
        first.set(0);
        assertEquals(new HashSet<>(Arrays.asList("https://p/lul", "https://p/bits")), InfoPanel.pictures(rows, items, first));
        items.remove(1);
        java.util.BitSet none = new java.util.BitSet();
        assertEquals(new HashSet<>(Arrays.asList("https://p/lul")), InfoPanel.pictures(rows, items, none));
        assertEquals(1, rows.size());
    }

    /** The panel fills only the rows {@link InfoPanel#refill} picks, and frees only the moving pictures no row shows. */
    @Test
    public void endFillsOnlyWhatChanged() throws Exception {
        String end = Sources.method(Sources.main("InfoPanel"), "    void end(boolean small, boolean compact) {");
        ScreensTest.inOrder(end, "List<String[]> was = shownItems;", "all |= width != filledWidth;",
                "if (!refill(all, i < was.size() ? was.get(i) : null, items.get(i), loadingRows.contains(i))) continue;",
                "fill(box.getChildAt(i), items.get(i), width);", "refilled.set(i);",
                "if (refilled.isEmpty()) return;", "dropUnused(moving, pictures(rowPictures, items, refilled))");
        assertFalse(end.contains("pictures(items)"));
        assertEquals(1, Sources.count(end, "fill(box.getChildAt(i)"));
    }
}

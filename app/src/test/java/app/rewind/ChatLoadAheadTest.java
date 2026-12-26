package app.rewind;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Loading a channel's pictures ahead runs again every half hour. A channel with more pictures than the disk cache keeps
 * had them trimmed away and downloaded again each time; now each is loaded ahead once a run of the app (trimmed ones
 * load when a line uses them), and one go saves at most half of what the cache is trimmed to.
 */
public class ChatLoadAheadTest {

    @Test
    public void aPictureIsLoadedAheadOnce() {
        Emotes.Ahead ahead = new Emotes.Ahead(1 << 19);
        String a = "https://cdn.7tv.app/emote/01A/1x.webp", b = "https://cdn.7tv.app/emote/01B/1x.webp";
        assertTrue(ahead.wanted(a));
        assertTrue(ahead.wanted(b));
        ahead.done(a);
        assertFalse("half an hour later: not again", ahead.wanted(a));
        assertTrue("a new one in the list: loaded", ahead.wanted(b));
        // a thousand pictures, then the same thousand again: none is fetched twice
        int again = 0;
        for (int i = 0; i < 1000; i++) ahead.done("https://cdn.example/e/" + i);
        for (int i = 0; i < 1000; i++) if (ahead.wanted("https://cdn.example/e/" + i)) again++;
        assertTrue(again == 0);
    }

    @Test
    public void oneGoFitsWellInTheCache() throws Exception {
        String emotes = Sources.main("Emotes");
        assertTrue(emotes.contains("static final long AHEAD_BUDGET = DISK_KEEP / 2;"));
        String run = Sources.method(emotes, "    private static void loadAhead(Service service, String id, String key, Workers.Batch batch) {");
        assertTrue(run.contains("if (ahead.wanted(u) && pictures.get(u) == null && moving.get(u) == null) todo.add(u);"));
        assertTrue(run.contains("saved.get() < AHEAD_BUDGET"));
        assertTrue(run.contains("if (n >= 0) ahead.done(u);"));
    }

    /** Pictures nobody has used yet go to the disk only: in memory they'd push out the ones lines show now. */
    @Test
    public void loadingAheadLeavesTheMemoryToPicturesInUse() throws Exception {
        String emotes = Sources.main("Emotes");
        String save = Sources.method(emotes, "    private static long saveNow(String url) {");
        assertTrue(save.contains("saveStill(still, b);"));
        assertFalse(save.contains("pictures.put("));
        // a line's own download still keeps it in memory
        assertTrue(Sources.method(emotes, "    private static Pic download(String url) {").contains("pictures.put(url, b);"));
    }
}

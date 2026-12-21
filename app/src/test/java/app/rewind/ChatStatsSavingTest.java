package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Chat stats' saves: the history list is read once and kept, a list the file already holds isn't written again, the
 * detail folder isn't looked through at every checkpoint, checkpoints come minutes apart, and a session's end hands its
 * counts over to be saved on the history's thread instead of copying them on the main one.
 */
public class ChatStatsSavingTest {
    private android.content.Context before;
    private File dir;

    @Before
    public void folders() throws Exception {
        before = Provider.app;
        dir = Files.createTempDirectory("chatstats-saving").toFile();
        Provider.app = new FakePrefs.App(dir);
        ChatStatsHistory.clear(); // nothing kept from another test
    }

    @After
    public void back() {
        ChatStatsHistory.clear();
        Provider.app = before;
    }

    private static JSONObject entry(long id, long savedAt) throws Exception {
        return new JSONObject().put("id", id).put("service", "Twitch").put("live", true).put("savedAt", savedAt)
                .put("data", new JSONObject().put("messages", 12));
    }

    private static JSONObject detail() throws Exception {
        return new JSONObject().put("chatters", new JSONObject().put("Demo", new JSONObject().put("messages", 12)));
    }

    private File index() {
        return new File(new File(dir, "files"), "chatstats_history.json");
    }

    private File details() {
        return new File(new File(dir, "files"), "chatstats");
    }

    private static void add(JSONObject e, JSONObject detail, int keep) {
        ChatStatsHistory.add(e, detail, keep, 0, ChatStatsHistory.clearGeneration);
    }

    /** A checkpoint whose list is what the file holds already writes nothing (no write, no fsync). */
    @Test
    public void theSameListIsNotWrittenAgain() throws Exception {
        add(entry(1, 100), detail(), 5);
        add(entry(1, 100), null, 5); // marked as pointing at the detail last written: the list changed
        assertTrue(index().setLastModified(1_000_000L));
        add(entry(1, 100), null, 5); // nothing new
        assertEquals(1_000_000L, index().lastModified());
        add(entry(1, 200), null, 5); // a newer save: written
        assertNotEquals(1_000_000L, index().lastModified());
        assertEquals(200, new JSONArray(new String(Files.readAllBytes(index().toPath()), StandardCharsets.UTF_8)).getJSONObject(0).getLong("savedAt"));
    }

    /** The list is read and parsed once: a checkpoint works from what it kept, not from reading the file again. */
    @Test
    public void theListIsReadOnce() throws Exception {
        add(entry(1, 100), detail(), 5);
        // Only this class writes the file; something else written there behind its back isn't read again.
        Files.write(index().toPath(), new JSONArray().put(entry(7, 50)).toString().getBytes(StandardCharsets.UTF_8));
        add(entry(2, 300), null, 5);
        JSONArray all = ChatStatsHistory.all();
        assertEquals(2, all.length());
        assertEquals(2, all.getJSONObject(0).getLong("id"));
        assertEquals(1, all.getJSONObject(1).getLong("id"));
        assertEquals(2, ChatStatsHistory.count());
        // What's handed out is a copy: changing it doesn't change what's kept.
        all.remove(0);
        assertEquals(2, ChatStatsHistory.all().length());
    }

    /**
     * The detail folder is looked through once; after that only the files the list stops naming are deleted, so a
     * checkpoint that keeps the same files never lists the folder.
     */
    @Test
    public void aCheckpointDoesNotListTheDetailFolder() throws Exception {
        add(entry(1, 100), detail(), 2);
        assertTrue(new File(details(), "1.json").exists());
        File stray = new File(details(), "stray.json");
        Files.write(stray.toPath(), "{}".getBytes(StandardCharsets.UTF_8));
        add(entry(1, 150), null, 2); // the index alone: the same detail file
        assertTrue(stray.exists());
        add(entry(1, 160), detail(), 2); // the detail into the other file: the old one goes
        assertTrue(new File(details(), "1.alt.json").exists());
        assertFalse(new File(details(), "1.json").exists());
        add(entry(2, 200), detail(), 2);
        add(entry(3, 300), detail(), 2); // only two kept: the oldest one's detail goes too
        assertFalse(new File(details(), "1.alt.json").exists());
        assertTrue(new File(details(), "2.json").exists());
        assertTrue(new File(details(), "3.json").exists());
    }

    /** Clearing forgets the kept list too; a history that can't be read is still never written over. */
    @Test
    public void clearingForgetsAndAnUnreadableListIsLeftAlone() throws Exception {
        add(entry(1, 100), detail(), 5);
        ChatStatsHistory.clear();
        assertEquals(0, ChatStatsHistory.count());
        assertEquals(0, ChatStatsHistory.all().length());
        add(entry(2, 200), detail(), 5);
        assertEquals(1, ChatStatsHistory.count());
        assertEquals(2, ChatStatsHistory.all().getJSONObject(0).getLong("id"));
        ChatStatsHistory.clear();
        Files.write(index().toPath(), "not a list at all".getBytes(StandardCharsets.UTF_8));
        add(entry(3, 300), detail(), 5);
        assertEquals("not a list at all", new String(Files.readAllBytes(index().toPath()), StandardCharsets.UTF_8));
        assertEquals(0, ChatStatsHistory.count());
    }

    /**
     * Checkpoints come minutes apart, and the app going to the background saves at once, the detail too: told by the
     * screen's own to-background hook (no Sidestream screen shows), not by its screen merely being covered by another of
     * Sidestream's (no lifecycle listener of its own); closing a stream still saves through stop().
     */
    @Test
    public void checkpointsAreSpacedAndTheBackgroundSavesAtOnce() throws Exception {
        assertTrue(ChatStats.CHECKPOINT_MS >= 5 * 60_000L);
        assertTrue(ChatStats.CHECKPOINT_MS < ChatStats.DETAIL_EVERY_MS);
        String s = Sources.main("ChatStats");
        assertTrue(Sources.method(s, "private void scheduleCheckpoint() {").contains("main.postDelayed(checkpoint, CHECKPOINT_MS)"));
        assertFalse(s.contains("ActivityLifecycleCallbacks"));
        assertFalse(s.contains("onActivityStopped"));
        ScreensTest.inOrder(Sources.method(s, "    void flush() {"), "main.removeCallbacks(checkpoint);",
                "if (!checkpointPending) return;", "save(false, true);");
        ScreensTest.inOrder(Sources.method(s, "    void stop() {"), "endSession();");
        ScreensTest.inOrder(Sources.method(s, "    private void endSession() {"), "save(true, false);");
        // The one screen streams (and so chat stats) live on: every pane's stats are saved as the app leaves the screen.
        assertTrue(Sources.main("MultiView").contains("class MultiView extends Activity implements StreamView.Host, App.Background {"));
        ScreensTest.inOrder(Sources.method(Sources.main("MultiView"), "    public void toBackground() {"),
                "if (started) return;", "for (Pane p : panes) {", "ChatStats stats = p.s.chatStatsView();", "if (stats != null) stats.flush();");
        for (java.io.File f : Sources.mainFiles())
            if (!f.getName().equals("MultiView.java") && !f.getName().equals("StreamView.java"))
                assertFalse(f.getName() + " hosts streams, so it would need to save their chat stats too",
                        Sources.text(f).contains("implements StreamView.Host"));
    }

    /**
     * A session's end hands its counts over as they are and starts empty ones; the detail is made from them on the
     * history's thread, not on the main one as the next stream starts.
     */
    @Test
    public void aSessionsEndHandsItsCountsOver() throws Exception {
        String s = Sources.main("ChatStats");
        ScreensTest.inOrder(Sources.method(s, "private java.util.function.Supplier<Snapshot> snapshot(boolean handOver) {"),
                "Map<String, Who> who = chatters;", "chatters = new HashMap<>();", "emotes = new HashMap<>();",
                "minutes = new HashMap<>();", "emoteUrl = new HashMap<>();", "return () -> new Snapshot(mask, who, used, mins, pics, ids);");
        String save = Sources.method(s, "private void save(boolean ending, boolean withDetail) {");
        ScreensTest.inOrder(save, "ending ? snapshot(true) : null", "ChatStatsHistory.worker.execute(() -> {", "atEnd.get()");
        assertFalse(save.contains("new Snapshot("));
        assertEquals(1, Sources.count(save, "atEnd.get()"));
    }

    /** What's saved of each chatter, emote and minute: the same whichever way the counts got to the history's thread. */
    @Test
    public void theDetailSavesEveryCount() throws Exception {
        Map<String, ChatStats.Who> who = new HashMap<>();
        ChatStats.Who ann = new ChatStats.Who("Ann");
        ann.n = 3;
        ann.roles = ChatStats.SUB | ChatStats.OG; // OG isn't one of this service's roles
        who.put("ann", ann);
        ChatStats.Who bob = new ChatStats.Who("bob");
        bob.n = 1;
        who.put("bob", bob);
        Map<String, int[]> emotes = new HashMap<>();
        emotes.put("Kappa", new int[]{2});
        emotes.put("hi", new int[]{5});
        Map<Long, int[]> minutes = new HashMap<>();
        minutes.put(29_000_000L, new int[]{4});
        Map<String, String> pictures = new HashMap<>();
        pictures.put("Kappa", "https://p/kappa");
        ChatStats.Snapshot snap = new ChatStats.Snapshot(ChatStats.SUB | ChatStats.MOD, who, emotes, minutes, pictures, new JSONArray().put("x1"));
        // Counting goes on in the maps it was made from (a checkpoint's): what it holds stays as it was.
        ann.n = 99;
        emotes.get("Kappa")[0] = 99;
        minutes.put(29_000_001L, new int[]{1});
        pictures.put("hi", "https://p/hi");
        JSONObject d = snap.detail();
        JSONObject c = d.getJSONObject("chatters");
        assertEquals(2, c.length());
        assertEquals(3, c.getJSONObject("Ann").getInt("messages"));
        assertEquals("[\"subscribers\"]", c.getJSONObject("Ann").getJSONArray("roles").toString());
        assertEquals(1, c.getJSONObject("bob").getInt("messages"));
        assertFalse(c.getJSONObject("bob").has("roles"));
        assertEquals(2, d.getJSONObject("emotes").getInt("Kappa"));
        assertEquals(5, d.getJSONObject("emotes").getInt("hi"));
        assertEquals("{\"Kappa\":\"https://p/kappa\"}", d.getJSONObject("emote_pictures").toString());
        assertEquals("{\"29000000\":4}", d.getJSONObject("minutes").toString());
        assertEquals("[\"x1\"]", d.getJSONArray("support_ids").toString());
    }
}

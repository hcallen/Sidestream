package app.rewind;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

import static org.junit.Assert.*;

/** The player screen made again by Android, its saving, its line-ups and its layers (audit, 2026-12-26). */
public class PlayerScreenTest {
    private static Channel channel(String id) {
        Channel c = new Channel();
        c.id = id;
        return c;
    }

    /** What Android keeps for the screen comes back as it was: each stream, where it is, and which one is highlighted. */
    @Test public void aScreenMadeAgainOpensWhatWasPlaying() throws Exception {
        Video v = new Video();
        v.id = "past";
        MultiView.Kept k = new MultiView.Kept();
        k.add(channel("one"), null, 5000);
        k.add(channel("its channel"), v, 3_600_000);
        k.active = 1;
        k.focus = true;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new ObjectOutputStream(out).writeObject(k);
        MultiView.Kept got = (MultiView.Kept) new ObjectInputStream(new ByteArrayInputStream(out.toByteArray())).readObject();
        assertEquals("one", got.channels.get(0).id);
        assertNull(got.videos.get(0));
        assertEquals("a live stream has no spot", Long.valueOf(0), got.at.get(0));
        assertNull("a past stream is opened as one", got.channels.get(1));
        assertEquals("past", got.videos.get(1).id);
        assertEquals(Long.valueOf(3_600_000), got.at.get(1));
        assertEquals(1, got.active);
        assertTrue(got.focus);

        String mv = Sources.main("MultiView");
        ScreensTest.inOrder(Sources.method(mv, "    protected void onSaveInstanceState(Bundle out) {"),
                "for (Pane p : panes) k.add(p.s.channel(), p.s.video(), p.s.video() == null ? 0 : p.s.resumeMs());", "out.putSerializable(KEPT, k);");
        ScreensTest.inOrder(Sources.method(mv, "    protected void onCreate(Bundle b) {"), "b.getSerializable(KEPT)", "reopen(kept);", "return;", "getSerializableExtra(EXTRA_CHANNELS)");
        ScreensTest.inOrder(Sources.method(mv, "    private void reopen(Kept k) {"), "newPane(k.channels.get(i), k.videos.get(i), k.at.get(i), false);", "active = k.active;", "beginAll();");
        // Not there yet: where it was to start, not 0.
        assertTrue(Sources.method(Sources.main("NativeStream"), "    long resumeMs() {").contains("return startApplied ? streamPos() : startMs;"));
        String web = Sources.main("WebStream");
        assertTrue("the same spot a reload goes by", Sources.method(web, "    long resumeMs() {").contains("return leftBeyond >= 0 ? leftBeyond : resumeSpot();"));
        // A spot chosen past what was loaded is only saved as the screen goes: the screen made again opens there.
        ScreensTest.inOrder(Sources.method(web, "    void pause() {"), "long at = stepFrom(pendingSeekMs, -1, posMs);", "if (beyondLoaded()) {", "leftBeyond = at;", "save(at);");
        ScreensTest.inOrder(Sources.method(web, "    void resume() {"), "resumed = true;", "leftBeyond = -1;");
    }

    @Test public void aPlaceIsSavedAgainOnlyOnceItHasMoved() throws Exception {
        StreamView.Autosave save = new StreamView.Autosave();
        long t = 1_000_000, last = t;
        for (int i = 1; i <= 15; i++) assertFalse("too soon", save.due(60_000 + i * 1000, t + i * 1000, last));
        assertTrue("playing: every 15 s", save.due(76_000, t + 16_000, last));
        // Paused half a second later, which saves at once.
        last = t + 16_500;
        for (int i = 17; i < 100; i++) assertFalse("paused: nothing new to write", save.due(76_500, t + i * 1000, last));
        // Moved while paused: saved, once.
        assertTrue(save.due(300_000, t + 100_000, last));
        last = t + 100_000;
        for (int i = 101; i < 200; i++) assertFalse(save.due(300_000, t + i * 1000, last));
        // Both players ask it.
        assertTrue(Sources.main("NativeStream").contains("if (startApplied && autosaveDue(streamPos())) save();"));
        assertTrue(Sources.main("WebStream").contains("if (positionTrusted && autosaveDue(posMs)) save();"));
    }

    @Test public void theFirstChannelDownOpensTheLastLineUp() throws Exception {
        assertEquals(2, MultiView.nextLineup(-1, -1, 3));
        assertEquals(0, MultiView.nextLineup(-1, 1, 3));
        assertEquals(0, MultiView.nextLineup(2, 1, 3));
        assertEquals(2, MultiView.nextLineup(0, -1, 3));
        assertEquals(0, MultiView.nextLineup(1, -1, 3));
        assertEquals("only one saved", 0, MultiView.nextLineup(-1, -1, 1));
        assertTrue(Sources.main("MultiView").contains("lineupIdx = nextLineup(lineupIdx, dir, all.size());"));
    }

    /** The rewind bar is told where it is before it has a width: it's drawn again once it has one. */
    @Test public void aBarThatGetsAWidthShowsWhatItWasTold() throws Exception {
        String bar = Sources.main("SeekBar");
        ScreensTest.inOrder(Sources.method(bar, "    SeekBar(Activity a, ImageLoader images, Video v, String hintText) {"), "bar.addOnLayoutChangeListener(", "if (r - l != or - ol) post(again);");
        ScreensTest.inOrder(Sources.method(bar, "    void update(long pos, long pending, long total, String stateText, boolean live, String length) {"),
                "last = () -> update(pos, pending, total, stateText, live, length);", "if (w <= 0 || total <= 0) return;");
    }

    /** One black behind the streams, not several on top of each other. */
    @Test public void oneBlackLayerIsBehindTheStreams() throws Exception {
        String mv = Sources.main("MultiView");
        ScreensTest.inOrder(Sources.method(mv, "    protected void onCreate(Bundle b) {"), "getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF000000));", "setContentView(root);");
        assertEquals("the window's is enough", 0, Sources.count(mv, "setBackgroundColor("));
        assertEquals(0, Sources.count(Sources.main("NativeStream"), "setBackgroundColor("));
    }

    /** A system message over a playing stream pauses the screen, not the stream: the timer still stops it. */
    @Test public void theSleepTimerStopsAStreamUnderASystemMessage() throws Exception {
        String timer = Sources.main("SleepTimer");
        ScreensTest.inOrder(timer.substring(timer.indexOf("Runnable fire = () -> {"), timer.indexOf("private SleepTimer()")),
                "App.showing(MultiView.class)", "if (a != null) {", "a.finish();");
        assertTrue(Sources.method(Sources.main("App"), "    static <T extends Activity> T showing(Class<T> kind) {").contains("for (Activity a : shown)"));
    }
}

package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/** Seek previews let go of everything they opened; the seek bar's maps start once Kick and Rumble's player knows the length. */
public class PlaybackPreviewsAndMapsTest {
    /**
     * Previews posts each result to its own handler: release() used to drop them all, so a list of levels (a small video
     * player each, with its connection) posted just before was never closed. Now only the next fetch is called off, and a
     * result from before the release is closed when it comes.
     */
    @Test
    public void releaseLetsResultsOnTheirWayCloseThemselves() throws Exception {
        String src = Sources.main("Previews");
        String release = Sources.method(src, "    void release() {");
        ScreensTest.inOrder(release, "generation++;", "main.removeCallbacks(pump);", "if (levels != null) close(levels);");
        assertFalse("results already posted aren't dropped", src.contains("removeCallbacksAndMessages"));
        ScreensTest.inOrder(Sources.method(src, "    private void pump() {"), "final int g = generation;", "got = source.load();", "main.post(() -> {",
                "if (g != generation) {", "close(l);", "return;");
    }

    /**
     * Opened without its length (a link), SeekMaps waits for the player to say it: the web player does each poll; Kick and
     * Rumble's player now does as it gets ready (SeekMaps.duration does nothing once it has it).
     */
    @Test
    public void theNativePlayerTellsTheMapsTheLength() throws Exception {
        String src = Sources.main("NativeStream");
        ScreensTest.inOrder(src, "public void onPlaybackStateChanged(int state) {", "if (state == Player.STATE_READY) {", "if (maps != null) maps.duration(streamDur());");
        assertEquals("once, as it gets ready (not on every tick)", 1, Sources.count(src, "maps.duration("));
        String duration = Sources.method(Sources.main("SeekMaps"), "    void duration(long dur) {");
        ScreensTest.inOrder(duration, "if (!waitingForLength || dur <= 0) return;", "waitingForLength = false;", "start();");
    }
}

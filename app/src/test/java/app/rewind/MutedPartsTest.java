package app.rewind;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

/** Twitch past streams' parts muted for copyright: read from Twitch, then placed on the seek bar in Twitch's red. */
public class MutedPartsTest {
    /** Twitch's answer for a video gives muted_segments in seconds: {duration, offset}. */
    @Test
    public void readsTwitchsMutedSegments() throws Exception {
        JSONObject v = new JSONObject("{\"id\":\"1\",\"muted_segments\":[{\"duration\":180,\"offset\":0},"
                + "{\"duration\":30,\"offset\":7200},{\"duration\":0,\"offset\":9000}]}");
        // 0:00 for 3 minutes, 2:00:00 for 30 s; a part with no length is left out
        assertArrayEquals(new long[]{0, 180_000, 7_200_000, 30_000}, TwitchProvider.muted(v));
        // Nothing muted: Twitch sends null (or leaves it out), which is known and empty, not unknown
        assertEquals(0, TwitchProvider.muted(new JSONObject("{\"id\":\"1\",\"muted_segments\":null}")).length);
        assertEquals(0, TwitchProvider.muted(new JSONObject("{\"id\":\"1\"}")).length);
    }

    @Test
    public void placesThemAlongTheBar() {
        long hour = 3_600_000;
        // A 10-hour stream: 0:00 for 3 minutes, 5:00:00 for 6 minutes, one running past the end, one after it
        float[] s = SeekBar.spans(new long[]{0, 180_000, 5 * hour, 360_000, 10 * hour - 60_000, 120_000, 11 * hour, 1000}, 10 * hour);
        assertArrayEquals(new float[]{0f, 0.005f, 0.5f, 0.51f, 59f / 60 / 10 + 0.9f, 1f}, s, 1e-5f);
        assertEquals(0, SeekBar.spans(null, hour).length);
        assertEquals(0, SeekBar.spans(new long[]{0, 1000}, 0).length); // length not known yet
    }

    /** Twitch draws them as rgba(212, 73, 73, 0.5) on its own bar. */
    @Test
    public void inTwitchsRed() {
        int c = SeekBar.MUTED_RED;
        assertEquals(212, (c >> 16) & 0xFF);
        assertEquals(73, (c >> 8) & 0xFF);
        assertEquals(73, c & 0xFF);
        assertEquals(128, (c >>> 24)); // 0.5
    }

    /** Asked of Twitch for past streams that came without them, drawn on the bar, and told once in a toast. */
    @Test
    public void shownOnTheBarWithOneToast() throws Exception {
        String maps = DriftTest.src("SeekMaps.java");
        assertTrue(maps.contains("withMuted();\n        apply();"));
        assertTrue(maps.contains("b.setMuted(video.muted);"));
        assertTrue(maps.contains("if (!mutedTold && hasMuted()) {\n            mutedTold = true;"));
        assertTrue(maps.contains("I18n.t(\"Portions are muted due to copyright\")"));
        assertTrue(DriftTest.src("TwitchProvider.java").contains("v.muted = muted(o);")); // lists bring them along
        assertTrue(DriftTest.src("Video.java").contains("v.muted = muted;")); // and copies keep them
    }

    // ---------------- Skip muted portions ----------------

    private static final long MIN = 60_000, HOUR = 3_600_000;
    /** Like Twitch's: 3-minute parts, two of them back to back, in an hour-long stream. */
    private static final long[] PARTS = {0, 3 * MIN, 10 * MIN, 3 * MIN, 13 * MIN, 3 * MIN, 40 * MIN, MIN};
    /** The same joined: 0:00-3:00, 10:00-16:00, 40:00-41:00. */
    private static final long[] R = SeekMaps.runs(PARTS);

    /** Stop at the player's jump, before the Android notice is shown. */
    private static final class Jump extends RuntimeException {
        final long to;

        Jump(long to) {
            this.to = to;
        }
    }

    private static final SeekMaps.Player PLAYER = new SeekMaps.Player() {
        public long pos() { throw new AssertionError(); }
        public void jump(long ms) { throw new Jump(ms); }
        public SeekBar bar() { throw new AssertionError(); }
        public Runnable back(String rowStart) { throw new AssertionError(); }
    };

    private static SeekMaps skipping(Video video) {
        Store store = FakePrefs.store(new FakePrefs.App());
        store.setSkipMuted(true);
        return new SeekMaps(null, store, video, null, PLAYER);
    }

    private static Video mutedTwitchVideo() {
        Video video = new Video();
        video.service = Service.TWITCH;
        video.muted = PARTS;
        return video;
    }

    @Test
    public void skipSettingLeavesVideosWithoutMutedDataAlone() {
        Video video = new Video();
        video.service = Service.YOUTUBE;
        SeekMaps maps = skipping(video);
        maps.playedTo(1000);
        assertEquals(11_000, maps.seekOver(1000, 11_000));
    }

    @Test
    public void seekUsesTwitchDataWhenItArrivesLater() {
        Video video = new Video();
        video.service = Service.TWITCH;
        SeekMaps maps = skipping(video);
        assertEquals(605_000, maps.seekOver(595_000, 605_000));
        video.muted = PARTS;
        assertEquals(965_000, maps.seekOver(595_000, 605_000));
    }

    @Test
    public void firstSecondAfterASeekCanCrossIntoAMutedPortion() {
        SeekMaps maps = skipping(mutedTwitchVideo());
        // A step from 9:49 to 9:59, then the next playback reading at 10:00.1.
        long target = maps.seekOver(589_000, 599_000);
        assertEquals(599_000, target);
        maps.jumped(target);
        assertEquals(960_000, assertThrows(Jump.class, () -> maps.playedTo(600_100)).to);
        // A bookmark explicitly chosen inside the same portion still plays.
        maps.jumped(660_000);
        maps.playedTo(661_000);
    }

    /** Playing into a muted portion goes on from where the sound is back, past parts that follow straight on. */
    @Test
    public void playingIntoAMutedPortionSkipsIt() {
        assertEquals(3 * MIN, SeekMaps.pastMuted(R, -1, 1000, HOUR)); // the very start, before the first reading
        assertEquals(16 * MIN, SeekMaps.pastMuted(R, 10 * MIN - 1000, 10 * MIN + 500, HOUR)); // 10:00 to 16:00 as one
        assertEquals(41 * MIN, SeekMaps.pastMuted(R, 40 * MIN - 1000, 40 * MIN + 1000, HOUR)); // at 2× speed
        assertEquals(-1, SeekMaps.pastMuted(R, 10 * MIN - 2000, 10 * MIN - 1000, HOUR)); // not there yet
        assertEquals(-1, SeekMaps.pastMuted(R, 20 * MIN, 21 * MIN, HOUR)); // nothing muted there
        assertEquals(-1, SeekMaps.pastMuted(SeekMaps.runs(null), -1, 1000, HOUR));
    }

    /** Getting there by a jump (or resuming there) plays it: the viewer chose that spot. */
    @Test
    public void aJumpIntoAMutedPortionPlaysIt() {
        assertEquals(-1, SeekMaps.pastMuted(R, 5 * MIN, 11 * MIN, HOUR)); // a jump
        assertEquals(-1, SeekMaps.pastMuted(R, 40 * MIN - 5000, 40 * MIN + 5000, HOUR)); // one 10-second step
        assertEquals(-1, SeekMaps.pastMuted(R, 45 * MIN, 40 * MIN + 1000, HOUR)); // back into it
        assertEquals(-1, SeekMaps.pastMuted(R, -1, 11 * MIN, HOUR)); // resumed inside it
        assertEquals(-1, SeekMaps.pastMuted(R, 11 * MIN, 11 * MIN + 1000, HOUR)); // playing on inside it
        assertEquals(-1, SeekMaps.pastMuted(R, 13 * MIN - 1000, 13 * MIN + 500, HOUR)); // and on where Twitch's next part starts
        // Twitch's own list is unordered here and there, and parts can overlap: joined all the same
        assertArrayEquals(new long[]{0, 3 * MIN, 10 * MIN, 16 * MIN},
                SeekMaps.runs(new long[]{13 * MIN, 3 * MIN, 0, 3 * MIN, 10 * MIN, 4 * MIN}));
    }

    /** Where the sound is back: parts a moment apart count as one; never past the last second of the video. */
    @Test
    public void whereTheSoundIsBack() {
        assertEquals(16 * MIN, SeekMaps.mutedEnd(R, 11 * MIN, HOUR));
        assertEquals(-1, SeekMaps.mutedEnd(R, 16 * MIN, HOUR)); // sound again there
        assertEquals(4 * MIN + 1500, SeekMaps.mutedEnd(SeekMaps.runs(new long[]{0, 3 * MIN, 3 * MIN + 1500, MIN}), 1000, 0)); // 1.5 s apart
        assertEquals(3 * MIN, SeekMaps.mutedEnd(SeekMaps.runs(new long[]{0, 3 * MIN, 3 * MIN + 5000, MIN}), 1000, 0)); // 5 s of sound between
        assertEquals(HOUR - 1000, SeekMaps.mutedEnd(SeekMaps.runs(new long[]{HOUR - MIN, MIN}), HOUR - 30_000, HOUR)); // muted to the end
    }

    /** Seeking counts muted portions as no time: a step lands as far past (or before) them as it would have gone. */
    @Test
    public void seekingGoesOverMutedPortions() {
        long s = 1000;
        assertEquals(16 * MIN + 5 * s, SeekMaps.seekOver(R, 10 * MIN - 5 * s, 10 * MIN + 5 * s)); // 5 s before 10:00, 10 s on: 5 s past 16:00
        assertEquals(10 * MIN - 5 * s, SeekMaps.seekOver(R, 16 * MIN + 5 * s, 16 * MIN - 5 * s)); // and back again
        assertEquals(20 * MIN, SeekMaps.seekOver(R, 19 * MIN, 20 * MIN)); // nothing muted on the way
        assertEquals(17 * MIN, SeekMaps.seekOver(R, 8 * MIN, 11 * MIN)); // 2 min to 10:00, then 1 min after 16:00
        assertEquals(16 * MIN + 10 * s, SeekMaps.seekOver(R, 11 * MIN, 11 * MIN + 10 * s)); // from inside one: out first
        assertEquals(10 * MIN - 10 * s, SeekMaps.seekOver(R, 11 * MIN, 11 * MIN - 10 * s));
        assertEquals(3 * MIN, SeekMaps.seekOver(R, 3 * MIN + 5 * s, 3 * MIN - 5 * s)); // muted from the start: the sound
        assertEquals(16 * MIN, SeekMaps.seekOver(R, 16 * MIN + 5 * s, 16 * MIN)); // back to just where the sound is back
        assertEquals(10 * MIN, SeekMaps.seekOver(R, 10 * MIN, 10 * MIN)); // no step: as it was
        assertEquals(42 * MIN, SeekMaps.seekOver(R, 39 * MIN, 41 * MIN)); // a one-minute part
        assertEquals(11 * MIN, SeekMaps.seekOver(SeekMaps.runs(null), 5 * MIN, 11 * MIN));
        // Twitch's real list for a 6-hour stream: 33:05 for 3 min, then 39:05 to 51:05 as four parts back to back
        long[] real = {1985_000, 180_000, 2345_000, 180_000, 2525_000, 180_000, 2705_000, 180_000, 2885_000, 180_000};
        assertArrayEquals(new long[]{1985_000, 2165_000, 2345_000, 3065_000}, SeekMaps.runs(real));
        assertEquals(3065_000 + 10_000, SeekMaps.seekOver(SeekMaps.runs(real), 2335_000, 2355_000)); // 39:05 to 51:05 in one step
    }

    /** Off unless switched on; a switch in the options (with the other jumps) only where portions are muted; readings only while playing. */
    @Test
    public void offByDefaultAndAmongTheJumps() throws Exception {
        Store store = FakePrefs.store(new FakePrefs.App());
        assertFalse(store.skipMuted());
        SeekMaps disabled = new SeekMaps(null, store, mutedTwitchVideo(), null, PLAYER);
        disabled.playedTo(1000); // muted from the start, no jump
        assertEquals(605_000, disabled.seekOver(595_000, 605_000));
        store.setSkipMuted(true);
        assertTrue(store.skipMuted());
        assertEquals(StreamView.Fold.JUMP, StreamView.Fold.of("🔇  Skip muted parts"));
        assertNull("multi-view's own switch is no jump", StreamView.Fold.of("🔇  Mute all streams"));
        String maps = DriftTest.src("SeekMaps.java");
        assertTrue(maps.contains("if (hasMuted())\n            rows.add(new Sheet.Row(\"🔇  Skip muted parts\", store.skipMuted() ? \"On\" : \"Off\", this::toggleSkipMuted, true));"));
        String web = DriftTest.src("WebStream.java");
        assertTrue(web.contains("if (pageTimeCounts(pendingSeekMs, jumpTo, readyState)) {\n                posMs = now;\n                if (maps != null && positionTrusted && !paused && !ended && readyState >= 2) maps.playedTo(now);"));
        assertTrue(web.contains("pendingSeekMs = Math.max(0, Math.min(max, base + deltaMs));\n        if (maps != null) pendingSeekMs = Math.min(max, maps.seekOver(base, pendingSeekMs));"));
        // every seek counts as a jump, not as playing into a part; switched on in the menu, it waits for playback
        assertTrue(web.contains("private void seekTo(long ms) {\n        if (maps != null) maps.jumped(ms);"));
        assertTrue(maps.contains("store.setSkipMuted(on);\n        skipWhereItIs = on;\n    }"));
        assertTrue(Backup.valid("settings", "skipMuted", "b", true));
    }
}

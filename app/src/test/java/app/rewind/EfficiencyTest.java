package app.rewind;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.*;

/** What keeps Sidestream light: memory a closed screen held, and work that isn't done twice. */
public class EfficiencyTest {
    // ---------------- web pages ----------------

    @Test public void onlyYouTubeChatGetsAWebPage() {
        for (Service s : Service.values()) assertEquals(s.name(), s == Service.YOUTUBE, LiveChat.needsPage(s));
    }

    @Test public void onlyTheUiModeServiceIsAskedForAsTheApp() {
        assertTrue(WebContext.asApp("uimode"));
        for (String other : new String[]{"window", "layout_inflater", "input_method", "audio", "accessibility", ""})
            assertFalse(other, WebContext.asApp(other));
    }

    /** A page made straight on a screen keeps that screen in memory for good on Android 14. */
    @Test public void noWebPageIsMadeStraightOnAScreen() throws Exception {
        Pattern made = Pattern.compile("new (?:android\\.webkit\\.)?WebView\\(([^;]*);");
        int found = 0;
        for (File f : Sources.mainFiles()) {
            Matcher m = made.matcher(Sources.text(f));
            while (m.find()) {
                found++;
                assertTrue(f.getName() + ": " + m.group(), m.group(1).startsWith("new WebContext(") || m.group(1).startsWith("Provider.app)"));
            }
        }
        assertTrue("web pages found: " + found, found >= 5);
    }

    // ---------------- Kick chat ----------------

    @Test public void kickChatWaitsForTheNextListOnly() {
        String ten = "public, max-age=10";
        assertEquals(10_000, LiveChat.kickWait(ten, null, 0)); // just made
        assertEquals(10_000, LiveChat.kickWait(ten, "0", 0));
        assertEquals(6_000, LiveChat.kickWait(ten, "4", 0));
        assertEquals(1_000, LiveChat.kickWait(ten, "9", 0));
        assertEquals(1_000, LiveChat.kickWait(ten, "10", 0)); // due, or late: never sooner than a second
        assertEquals(1_000, LiveChat.kickWait(ten, "500", 0));
        assertEquals(6_000, LiveChat.kickWait(ten, "4", 100)); // quiet chats too
    }

    @Test public void kickChatNeverWaitsLongOnOddAnswers() {
        assertEquals(1_000, LiveChat.kickWait(null, null, 0)); // as before
        assertEquals(1_000, LiveChat.kickWait("no-store", "3", 29));
        assertEquals(2_000, LiveChat.kickWait("no-store", null, 30));
        assertEquals(1_000, LiveChat.kickWait("max-age=0", null, 0));
        assertEquals(10_000, LiveChat.kickWait("max-age=86400", null, 0)); // chat can't stop for a day
        assertEquals(10_000, LiveChat.kickWait("max-age=10", "soon", 0));
        assertEquals(10_000, LiveChat.kickWait("max-age=10", "-5", 0));
        assertEquals(10_000, LiveChat.kickWait("s-maxage=60, max-age=10", null, 0));
        assertEquals(1_000, LiveChat.kickWait("s-maxage=60", null, 0));
    }

    // ---------------- home ----------------

    @Test public void longTitlesScrollToTheEndButNotForGood() throws Exception {
        assertTrue(Ui.SCROLL_TIMES >= 2 && Ui.SCROLL_TIMES <= 5);
        // The marquee stops after that many runs (a TextView needs a device: its use is checked in the source).
        assertTrue(Sources.main("Ui").contains("setMarqueeRepeatLimit(SCROLL_TIMES)"));
    }

    private static Channel channel(String id) {
        Channel c = new Channel();
        c.id = id;
        return c;
    }

    @Test public void aRowIsRedrawnWhenAnythingItShowsChanges() {
        RowKeys<String> rows = new RowKeys<>();
        Channel a = channel("a"), b = channel("b");
        assertFalse(rows.same("following", Arrays.asList(a, "A", "LIVE · 10")));
        assertTrue(rows.same("following", Arrays.asList(a, new String("A"), new String("LIVE · 10"))));
        assertFalse(rows.same("following", Arrays.asList(a, "A", "LIVE · 11")));
        assertFalse(rows.same("following", Arrays.asList(a, "A", "LIVE · 11", b, "B", "")));
        assertFalse(rows.same("following", Arrays.asList(b, "B", "", a, "A", "LIVE · 11"))); // another order
        assertFalse(rows.same("following", Collections.emptyList()));
        assertTrue(rows.same("following", Collections.emptyList()));
    }

    /** Tiles act on the channel they were made with, so a newer one (each live check) must replace them. */
    @Test public void aNewLiveCheckRedrawsTheRow() {
        RowKeys<String> rows = new RowKeys<>();
        Channel a = channel("a");
        assertFalse(rows.same("following", Arrays.asList(a, "A")));
        assertFalse(rows.same("following", Arrays.asList(a.copy(), "A")));
    }

    @Test public void rowsAreRememberedApartAndCanBeForgotten() {
        RowKeys<String> rows = new RowKeys<>();
        List<Object> now = Arrays.asList("A", "");
        assertFalse(rows.same("following", now));
        assertFalse(rows.same("recent", now));
        rows.forget("following");
        assertFalse(rows.same("following", now));
        assertTrue(rows.same("recent", now));
    }

    @Test public void anotherScreensCachedPictureOverridesLocalDownloadBackoff() {
        assertTrue(ImageLoader.deferRetry(false, 1000L, 2000L));
        assertFalse(ImageLoader.deferRetry(true, 1000L, 2000L));
        assertFalse(ImageLoader.deferRetry(false, 1000L, 61000L));
        assertFalse(ImageLoader.deferRetry(false, null, 2000L));
    }

    /**
     * Owner, 2026-12-24: Kick's category pictures "don't seem to be loading reliably". A picture that fails once (a
     * dropped connection) is tried again by itself within seconds, not left blank for the minute; and pictures of
     * tiles a redrawn list removed aren't fetched ahead of the ones that replaced them.
     */
    @Test public void aPictureThatFailedOnceIsTriedAgainSoon() throws Exception {
        long soon = ImageLoader.retryIn(1);
        assertTrue("within a few seconds: " + soon, soon > 0 && soon <= 5000);
        assertTrue("a second failure in a row waits for whoever still wants it", ImageLoader.retryIn(2) < 0);
        assertTrue(ImageLoader.retryIn(3) < 0);
        assertTrue("that try isn't the one a minute's wait puts off", ImageLoader.deferRetry(false, 1000L, 1000L + soon));
        String src = Sources.main("ImageLoader");
        ScreensTest.inOrder(src, "if (result == null) {", "int now1 = before == null ? 1 : before + 1;", "failures.put(url, now1);", "long again = retryIn(now1);",
                "if (again >= 0) main.postDelayed(() -> {", "failed.remove(url);", "if (key.equals(v.getTag()) && v.isAttachedToWindow()) load(url, v, requested, true);", "}, again);",
                "failures.remove(url);");
        // Tiles that go: taken out of what's waited for (the worker skips a download nobody waits for).
        String forget = Sources.method(src, "    void forget(android.view.View root) {");
        ScreensTest.inOrder(forget, "Map<ImageView, Boolean> waiting = loading.get(tag);", "if (waiting != null) waiting.remove(root);", "root.setTag(null);", "missing.remove(root);",
                "for (int i = 0; i < group.getChildCount(); i++) forget(group.getChildAt(i));");
        assertTrue(src.contains("if (waiting.isEmpty()) {"));
        ScreensTest.inOrder(Sources.method(Sources.main("CategoryRow"), "    boolean show(List<Category> found, Runnable lost) {"), "images.forget(row);", "row.removeAllViews();");
        ScreensTest.inOrder(Sources.method(Sources.main("SearchActivity"), "    private void empty(GridLayout grid) {"), "images.forget(grid);", "grid.removeAllViews();");
        assertTrue("tiles kept while another screen was in front", Sources.method(Sources.main("SearchActivity"), "    protected void onResume() {").contains("images.retryMissing();"));
    }

    @Test public void picturesThatFailedAreRetriedOnlyWhereStillWanted() {
        assertTrue(ImageLoader.belongs("https://example.com/a.jpg@240", "https://example.com/a.jpg"));
        assertTrue(ImageLoader.belongs("https://example.com/a.jpg@240s", "https://example.com/a.jpg")); // low memory
        assertFalse(ImageLoader.belongs("https://example.com/b.jpg@240", "https://example.com/a.jpg")); // another picture by now
        assertFalse(ImageLoader.belongs(null, "https://example.com/a.jpg"));
    }


    @Test public void aGroupIsFilteredOnlyWhenItHasPills() {
        Map<Service, Integer> one = Collections.singletonMap(Service.KICK, 3), two = new HashMap<>(one);
        two.put(Service.RUMBLE, 1);
        assertNull(MainActivity.groupFilter(two, null));
        assertEquals(Service.KICK, MainActivity.groupFilter(two, Service.KICK));
        assertNull(MainActivity.groupFilter(two, Service.YOUTUBE));
        assertNull(MainActivity.groupFilter(one, Service.KICK));
        assertNull(MainActivity.groupFilter(Collections.emptyMap(), Service.KICK));
    }

    private static String saved(long pos, long at, String title) throws Exception {
        return new JSONObject().put("pos", pos).put("dur", 7_200_000).put("at", at).put("title", title).toString();
    }

    @Test public void continueWatchingFollowsEverySave() throws Exception {
        Map<String, Object> m = new HashMap<>();
        m.put("KICK:one", saved(600_000, 1, "One"));
        m.put("TWITCH:two", saved(600_000, 2, "Two"));
        m.put("KICK:done", saved(7_199_000, 3, "Watched"));
        m.put("KICK:bad", "{");
        m.put("other", 5);
        List<Store.Progress> l = Store.resumable(new HashMap<>(m));
        assertEquals(2, l.size());
        assertEquals("Two", l.get(0).video.title);
        assertEquals("KICK:one", l.get(1).video.key());

        m.put("KICK:one", saved(900_000, 4, "One")); // watched on: first now, at its new place
        l = Store.resumable(new HashMap<>(m));
        assertEquals("One", l.get(0).video.title);
        assertEquals(900_000, l.get(0).positionMs);

        m.remove("TWITCH:two"); // cleared
        assertEquals(1, Store.resumable(new HashMap<>(m)).size());
        assertEquals(0, Store.resumable(new HashMap<>()).size());
    }

    @Test public void changingWhatHomeGotNeverChangesTheNextRead() throws Exception {
        Map<String, Object> m = new HashMap<>();
        m.put("KICK:one", saved(600_000, 1, "One"));
        List<Store.Progress> l = Store.resumable(new HashMap<>(m));
        l.get(0).positionMs = 5;
        l.get(0).video.title = "Changed";
        l.get(0).video.live = true;
        l.clear();
        Store.Progress again = Store.resumable(new HashMap<>(m)).get(0);
        assertEquals(600_000, again.positionMs);
        assertEquals("One", again.video.title);
        assertFalse(again.video.live);
    }

    /** A field added later must be copied too. */
    @Test public void copiesCarryEveryField() throws Exception {
        for (Object o : new Object[]{new Video(), new Store.Progress()}) {
            for (java.lang.reflect.Field f : o.getClass().getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) continue;
                f.setAccessible(true);
                if (f.getType() == long.class) f.setLong(o, 42);
                else if (f.getType() == boolean.class) f.setBoolean(o, true);
                else if (f.getType() == String.class) f.set(o, f.getName());
                else if (f.getType() == Service.class) f.set(o, Service.RUMBLE);
                else if (f.getType() == Video.class) f.set(o, new Video());
                else if (f.getType() == long[].class) f.set(o, new long[]{42, 7}); // never written into, only replaced: shared
                else fail("how is " + f + " copied?");
            }
            Object c = o instanceof Video ? ((Video) o).copy() : ((Store.Progress) o).copy();
            for (java.lang.reflect.Field f : o.getClass().getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) continue;
                f.setAccessible(true);
                if (f.getType() == Video.class) assertNotSame(f.get(o), f.get(c));
                else if (f.getType() == long[].class) assertArrayEquals(f.getName(), (long[]) f.get(o), (long[]) f.get(c));
                else assertEquals(f.getName(), f.get(o), f.get(c));
            }
        }
    }

    // ---------------- multi-view sound ----------------

    /** Muted streams beside others don't decode their sound; one stream on its own keeps it ready. */
    @Test public void multiViewDecodesSoundOnlyForTheHeardStream() {
        assertTrue(NativeStream.decodesAudio(false, true));
        assertFalse(NativeStream.decodesAudio(true, true));
        assertTrue(NativeStream.decodesAudio(true, false));
        assertTrue(NativeStream.decodesAudio(false, false));

        androidx.media3.common.TrackSelectionParameters start = new androidx.media3.common.TrackSelectionParameters.Builder()
                .setMaxVideoSize(1288, 720).setMaxVideoBitrate(2_000_000).build();
        assertSame(start, NativeStream.decoding(start, false, false, true)); // heard: nothing to change, no new selection
        androidx.media3.common.TrackSelectionParameters off = NativeStream.decoding(start, false, true, true);
        assertTrue(off.disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_AUDIO));
        assertFalse(off.disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_VIDEO)); // the picture still plays
        assertEquals(720, off.maxVideoHeight); // the pane's quality limits stay
        assertEquals(2_000_000, off.maxVideoBitrate);
        assertSame(off, NativeStream.decoding(off, false, true, true));
        assertEquals(start, NativeStream.decoding(off, false, false, true));
    }

    // ---------------- decoders ----------------

    private static androidx.media3.exoplayer.mediacodec.MediaCodecInfo codec(String name, String mime, boolean hardware) {
        return androidx.media3.exoplayer.mediacodec.MediaCodecInfo.newInstance(name, mime, mime, null, hardware, !hardware, hardware, false, false);
    }

    private static List<String> names(List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> l) {
        List<String> out = new java.util.ArrayList<>();
        for (androidx.media3.exoplayer.mediacodec.MediaCodecInfo i : l) out.add(i.name);
        return out;
    }

    /**
     * Hardware decoders are tried first, whatever order the system lists them in; the software ones stay after them
     * as the fallback for when every hardware decoder is taken (each group keeps the system's own order).
     */
    @Test public void hardwareDecodersFirstSoftwareAfter() {
        List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> listed = Arrays.asList(
                codec("c2.android.avc.decoder", "video/avc", false), codec("c2.vendor.avc.decoder", "video/avc", true),
                codec("OMX.google.h264.decoder", "video/avc", false), codec("c2.vendor.avc.decoder.low_latency", "video/avc", true));
        assertEquals(Arrays.asList("c2.vendor.avc.decoder", "c2.vendor.avc.decoder.low_latency", "c2.android.avc.decoder", "OMX.google.h264.decoder"),
                names(NativeStream.decodersInOrder("video/avc", listed)));
        assertTrue(NativeStream.decodersInOrder("video/avc", Collections.emptyList()).isEmpty());
        // Sound decoders keep the order the system and Media3 gave (a vendor's sound decoder isn't pushed first).
        List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> sound = Arrays.asList(
                codec("c2.android.aac.decoder", "audio/mp4a-latm", false), codec("OMX.vendor.aac.decoder", "audio/mp4a-latm", true));
        assertEquals(Arrays.asList("c2.android.aac.decoder", "OMX.vendor.aac.decoder"), names(NativeStream.decodersInOrder("audio/mp4a-latm", sound)));
    }

    /**
     * A lower quality asked for (or stepped down to for dropped frames) is loaded next even with plenty loaded already: a
     * past stream keeps its buffer full, so it stayed at the old quality for good. A slower connection still uses up
     * what's loaded first.
     */
    @Test public void aLowerQualityDoesNotWaitForTheBuffer() {
        long[] speed = {50_000_000};
        boolean[] little = {false};
        androidx.media3.common.TrackGroup group = new androidx.media3.common.TrackGroup("video", picture(1920, 1080, 8_000_000), picture(852, 480, 1_000_000));
        PaneSelection.Limit limit = new PaneSelection.Limit();
        androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection chosen = new PaneSelection(limit, () -> little[0]).createAdaptiveTrackSelection(
                group, new int[]{0, 1}, 0, speed(speed), com.google.common.collect.ImmutableList.of());
        assertEquals(1080, after(chosen, 0));
        assertEquals(1080, after(chosen, 50));
        limit.set(480, 2_500_000, false);
        assertEquals("with 50 s loaded", 480, after(chosen, 50));
        limit.set(0, Integer.MAX_VALUE, false);
        assertEquals(1080, after(chosen, 50));
        speed[0] = 2_000_000;
        assertEquals("slower, with 50 s loaded", 1080, after(chosen, 50));
        assertEquals("slower, with 5 s loaded", 480, after(chosen, 5));
        // Low memory mode, or several streams at once: at most 15 s is loaded, and a last piece of 10 s doesn't count, so
        // the 10 s Media3 waits for never came and the picture stayed blurry (a Kick past stream, 2026-12-29).
        speed[0] = 50_000_000;
        assertEquals("the usual buffer waits for more", 480, after(chosen, 4));
        little[0] = true;
        assertEquals("the small one goes up", 1080, after(chosen, 4));
        speed[0] = 2_000_000;
        assertEquals("and down again on a slow connection", 480, after(chosen, 4));
        speed[0] = 50_000_000;
        assertEquals("not while playback is about to run out", 480, after(chosen, 2));
    }

    /**
     * A taller picture that takes no more than a smaller one is the better of the two: a Kick stream's own 1080p at
     * 2.8 Mb/s beside the 720p Kick makes of it at 3.4 Mb/s always played at 720p, as Media3 goes by the rate (owner, 2027-01-01).
     */
    @Test public void theTallerPictureWinsWhenItTakesLess() {
        long[] speed = {50_000_000};
        PaneSelection.Limit limit = new PaneSelection.Limit();
        // As that stream lists them; Media3 has them by rate, highest first.
        androidx.media3.common.TrackGroup kick = new androidx.media3.common.TrackGroup("video", picture(1280, 720, 3_422_999), picture(1920, 1080, 2_802_834),
                picture(852, 480, 1_427_999), picture(640, 360, 630_000), picture(284, 160, 230_000));
        androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection chosen = new PaneSelection(limit, () -> false).createAdaptiveTrackSelection(
                kick, new int[]{0, 1, 2, 3, 4}, 0, speed(speed), com.google.common.collect.ImmutableList.of());
        assertEquals("best available", 1080, after(chosen, 0));
        limit.set(720, 4_500_000, false);
        assertEquals("a pane worth 720p still gets 720p", 720, after(chosen, 12));
        limit.set(1080, 8_000_000, true);
        assertEquals("1080p chosen by hand, with plenty loaded", 1080, after(chosen, 50));
        speed[0] = 4_200_000; // 70% of it is counted on: enough for 1080p, not for 720p
        assertEquals(1080, after(chosen, 5));
        speed[0] = 2_500_000;
        assertEquals("a slow connection still goes down", 480, after(chosen, 5));
        speed[0] = 50_000_000;
        assertEquals("and up again", 1080, after(chosen, 12));
        chosen.excludeTrack(1, 60_000);
        assertEquals("1080p doesn't load: the next best, not 480p", 720, after(chosen, 12));
        // The usual way round nothing changes, and a list without sizes goes by its rates.
        assertFalse(PaneSelection.beats(picture(1920, 1080, 6_000_000), picture(1280, 720, 3_000_000)));
        assertFalse(PaneSelection.beats(picture(1280, 720, 3_422_999), picture(1920, 1080, 2_802_834)));
        androidx.media3.common.Format noSize = new androidx.media3.common.Format.Builder().setAverageBitrate(3_000_000).build();
        assertFalse(PaneSelection.beats(picture(1280, 720, 2_000_000), noSize));
        assertFalse(PaneSelection.beats(noSize, picture(1280, 720, 3_000_000)));
        androidx.media3.common.Format noRate = new androidx.media3.common.Format.Builder().setWidth(1920).setHeight(1080).build();
        assertFalse(PaneSelection.beats(noRate, picture(1280, 720, 3_000_000)));
    }

    /** A connection as fast as {@code now} says. */
    private static androidx.media3.exoplayer.upstream.BandwidthMeter speed(long[] now) {
        return new androidx.media3.exoplayer.upstream.BandwidthMeter() {
            @Override public long getBitrateEstimate() { return now[0]; }
            @Override public androidx.media3.datasource.TransferListener getTransferListener() { return null; }
            @Override public void addEventListener(android.os.Handler h, EventListener l) { }
            @Override public void removeEventListener(EventListener l) { }
        };
    }

    private static androidx.media3.common.Format picture(int w, int h, int bitrate) {
        return new androidx.media3.common.Format.Builder().setSampleMimeType("video/avc").setWidth(w).setHeight(h).setAverageBitrate(bitrate).build();
    }

    /** The height chosen for what loads next, with this many seconds loaded. */
    private static int after(androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection chosen, int loadedSec) {
        androidx.media3.exoplayer.source.chunk.MediaChunkIterator[] none = new androidx.media3.exoplayer.source.chunk.MediaChunkIterator[chosen.length()];
        Arrays.fill(none, androidx.media3.exoplayer.source.chunk.MediaChunkIterator.EMPTY);
        chosen.updateSelectedTrack(0, loadedSec * 1_000_000L, 3_600_000_000L, Collections.emptyList(), none);
        return chosen.getSelectedFormat().height;
    }

    // ---------------- background ----------------

    /**
     * With Sidestream in the background a native player decodes neither picture nor sound, so the TV's decoders are free
     * for other apps (it kept both before); back on screen it decodes as it did, at the same quality limits.
     */
    @Test public void inTheBackgroundNothingIsDecoded() {
        androidx.media3.common.TrackSelectionParameters start = new androidx.media3.common.TrackSelectionParameters.Builder()
                .setMaxVideoSize(1288, 720).setMaxVideoBitrate(2_000_000).build();
        androidx.media3.common.TrackSelectionParameters away = NativeStream.decoding(start, true, false, false); // one stream, heard
        assertTrue(away.disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_VIDEO));
        assertTrue(away.disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_AUDIO));
        assertEquals(720, away.maxVideoHeight);
        assertEquals(2_000_000, away.maxVideoBitrate);
        // Muted or not, beside others or not: nothing.
        assertSame(away, NativeStream.decoding(away, true, true, true));
        assertSame(away, NativeStream.decoding(away, true, false, true));
        // Back on screen: picture and sound again, exactly as before.
        assertEquals(start, NativeStream.decoding(away, false, false, false));
        // A muted stream beside others comes back with its picture only.
        androidx.media3.common.TrackSelectionParameters muted = NativeStream.decoding(away, false, true, true);
        assertFalse(muted.disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_VIDEO));
        assertTrue(muted.disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_AUDIO));
    }

    // ---------------- multi-view quality ----------------

    /** Auto quality follows the pane's size in both layouts; web players stay a step lower. */
    @Test public void multiViewQualityFollowsThePaneSize() {
        // Grid
        assertEquals(720, MultiView.autoQuality(false, 2, false, false));
        assertEquals(480, MultiView.autoQuality(false, 3, false, false));
        assertEquals(480, MultiView.autoQuality(false, 4, false, false));
        assertEquals(480, MultiView.autoQuality(true, 2, false, false));
        assertEquals(360, MultiView.autoQuality(true, 4, false, false));
        // Focus: the main view is large, the side views small, however many there are
        for (int n = 2; n <= 4; n++) {
            assertEquals(720, MultiView.autoQuality(false, n, true, true));
            assertEquals(480, MultiView.autoQuality(true, n, true, true));
            assertEquals(360, MultiView.autoQuality(false, n, true, false));
            assertEquals(360, MultiView.autoQuality(true, n, true, false));
        }
    }

    /** A pane's limit is kept by the quality choice, so changing it doesn't throw the buffer away. */
    @Test public void paneLimitPicksWithinThePaneSize() throws Exception {
        androidx.media3.common.Format p1080 = new androidx.media3.common.Format.Builder().setWidth(1920).setHeight(1080).setAverageBitrate(6_000_000).build();
        androidx.media3.common.Format p480 = new androidx.media3.common.Format.Builder().setWidth(854).setHeight(480).setAverageBitrate(1_500_000).build();
        androidx.media3.common.Format rateOnly = new androidx.media3.common.Format.Builder().setAverageBitrate(3_000_000).build();
        androidx.media3.common.Format unknown = new androidx.media3.common.Format.Builder().build();
        // Each pane height's rate cap, written out: 720p 4.5 Mb/s, 480p 2 Mb/s, 360p 1.2 Mb/s, 1080p 8 Mb/s.
        assertEquals(8_000_000, MultiView.bitrateFor(1080));
        assertEquals(4_500_000, MultiView.bitrateFor(720));
        assertEquals(2_000_000, MultiView.bitrateFor(480));
        assertEquals(1_200_000, MultiView.bitrateFor(360));
        assertTrue(PaneSelection.fits(p1080, 0, Integer.MAX_VALUE, false)); // no limit
        assertFalse(PaneSelection.fits(p1080, 720, 4_500_000, false));
        assertTrue(PaneSelection.fits(p480, 720, 4_500_000, false));
        assertFalse(PaneSelection.fits(p480, 360, 1_200_000, false)); // too tall
        assertFalse(PaneSelection.fits(rateOnly, 480, 2_000_000, false)); // listed without a size: its rate counts
        assertTrue(PaneSelection.fits(rateOnly, 720, 4_500_000, false));
        assertTrue(PaneSelection.fits(unknown, 360, 1_200_000, false));
        // 1080p chosen by hand on a stream whose 1080p takes more than the usual 8 Mb/s: it gave 720p (Kick, 2026-12-31).
        androidx.media3.common.Format rich = new androidx.media3.common.Format.Builder().setWidth(1920).setHeight(1080).setAverageBitrate(9_500_000).build();
        assertTrue("its height is what was chosen", PaneSelection.fits(rich, 1080, 8_000_000, true));
        assertFalse(PaneSelection.fits(rich, 720, 4_500_000, true));
        assertFalse("Auto's limit for a pane is one for the connection too", PaneSelection.fits(rich, 1080, 8_000_000, false));
        assertFalse("no height listed: the rate is all there is to go by", PaneSelection.fits(rateOnly, 480, 2_000_000, true));
        String view = Sources.main("StreamView");
        assertTrue(Sources.method(view, "    final boolean qualityChosen() {").contains("return !audioOnly && qualityAdjustable() && !autoQualityHere() && quality() > 0;"));
        assertTrue(Sources.main("NativeStream").contains("MultiView.bitrateFor(q) : Integer.MAX_VALUE, qualityChosen());"));

        PaneSelection.Limit l = new PaneSelection.Limit();
        assertEquals(0, l.height);
        assertEquals(Integer.MAX_VALUE, l.rate);
        assertTrue(l.set(480, 2_000_000, false));
        assertFalse(l.set(480, 2_000_000, false)); // the same again changes nothing
        assertTrue("now chosen by hand", l.set(480, 2_000_000, true));
        assertTrue(l.set(0, Integer.MAX_VALUE, false));
    }

    /** Native players take the pane's limit in the quality choice, never in their track settings. */
    @Test public void paneQualityNeverResetsTheBuffer() throws Exception {
        String src = Sources.main("NativeStream");
        assertTrue(src.contains("new PaneSelection(limit, this::loadsLittle)"));
        assertFalse(src.contains("setMaxVideoSize("));
        assertFalse(src.contains("setMaxVideoBitrate(MultiView"));
    }

    // ---------------- seeking ----------------

    /** Jumps land where a part of the stream (and its first whole picture) starts, never the wrong way. */
    @Test public void jumpsLandOnAPartStart() {
        long[] starts = {0, 10_000, 20_000, 30_000};
        assertEquals(10_000, NativeStream.partStart(starts, 14_000, true)); // back: the part holding it
        assertEquals(20_000, NativeStream.partStart(starts, 14_000, false)); // forward: the next part
        assertEquals(20_000, NativeStream.partStart(starts, 20_000, true)); // already on a start
        assertEquals(20_000, NativeStream.partStart(starts, 20_000, false));
        assertEquals(35_000, NativeStream.partStart(starts, 35_000, false)); // past the last start: as asked
        assertEquals(30_000, NativeStream.partStart(starts, 35_000, true));
        assertEquals(0, NativeStream.partStart(starts, 0, true));
        assertEquals(5_000, NativeStream.partStart(new long[0], 5_000, true)); // no parts known: as asked
        // From anywhere, a step back never lands later and a step forward never earlier.
        for (long from = 0; from <= 35_000; from += 700)
            for (long step : new long[]{5_000, 10_000, 30_000}) {
                assertTrue(NativeStream.partStart(starts, Math.max(0, from - step), true) <= Math.max(0, from - step));
                assertTrue(NativeStream.partStart(starts, from + step, false) >= from + step);
            }
    }

    /** A web player's start spot counts only once it plays there: a page still loading there can move itself on to live. */
    @Test public void startSpotCountsOnceItPlays() throws Exception {
        assertTrue(WebStream.startTrusted(60_000, 60_000, 3));
        assertTrue(WebStream.startTrusted(74_900, 60_000, 4));
        assertFalse(WebStream.startTrusted(75_000, 60_000, 4)); // moved on 15 s: the page went somewhere else (live)
        assertFalse(WebStream.startTrusted(60_000, 60_000, 2)); // there, but not enough loaded to play yet
        // Loading right at the spot is no miss (owner's report, 2026-12-31: "can't be rewound that far" on a stream that could be).
        assertFalse(WebStream.startMissed(60_000, 60_000, 2));
        assertTrue(WebStream.startMissed(500_000, 60_000, 2)); // at live instead: sent there again
        assertFalse(WebStream.startMissed(0, 60_000, 1)); // the page has nothing yet
        assertFalse(WebStream.startMissed(500_000, 0, 4)); // no spot asked for
        ScreensTest.inOrder(DriftTest.src("WebStream.java"), "if (startTrusted(now, startMs, readyState)) positionTrusted = true;", "else if (startMissed(now, startMs, readyState) && seekRetries < 5) {",
                "} else if (seekRetries >= 5 && startMissed(now, startMs, readyState) && now >= Store.MIN_RESUME_MS) {");
    }

    /**
     * Seek steps pressed while a web player's jump still loads count from that jump, not from the old time the page
     * still reports (on the Fire TV: twelve steps back from 6:49:12 got to 6:48:04, the next five back only to 6:48:07).
     */
    @Test public void stepsDuringAJumpCountFromIt() {
        long page = 24_552_000, jump = 24_420_000; // the page still at 6:49:12 while a jump to 6:47:00 loads
        assertEquals(jump, WebStream.stepFrom(-1, jump, page));
        assertFalse(WebStream.pageTimeCounts(-1, jump, 4)); // its old time doesn't move the bar back meanwhile
        assertEquals(24_400_000, WebStream.stepFrom(24_400_000, jump, page)); // a spot still being chosen comes first
        assertEquals(page, WebStream.stepFrom(-1, -1, page)); // nothing in flight: from where it plays
        assertTrue(WebStream.pageTimeCounts(-1, -1, 4));
        assertFalse(WebStream.pageTimeCounts(24_400_000, -1, 4));
    }

    /** Home pressed, or the screensaver: back within a minute, pictures load in full. Only a shortage while in use makes them small. */
    @Test public void leavingTheAppIsNotAShortageOfMemory() throws Exception {
        for (int level : new int[]{20, 40, 60, 80}) assertFalse("UI_HIDDEN, BACKGROUND, MODERATE, COMPLETE: " + level, ImageLoader.whileInUse(level));
        for (int level : new int[]{5, 10, 15}) assertTrue("RUNNING_MODERATE, _LOW, _CRITICAL: " + level, ImageLoader.whileInUse(level));
        String images = Sources.main("ImageLoader"), left = Sources.method(images, "static void trim(int level)");
        ScreensTest.inOrder(left, "if (whileInUse(level)) trim(level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL);", "else cache.trimToSize(0);");
        assertEquals("only a shortage makes the next pictures small", 1, Sources.count(images, "pressureUntil = "));
        assertTrue(Sources.method(images, "static void trim(boolean critical)").contains("pressureUntil = "));
        ScreensTest.inOrder(Sources.method(Sources.main("App"), "@Override public void onTrimMemory(int level)"), "if (level < TRIM_MEMORY_RUNNING_LOW) return;", "ImageLoader.trim(level);");
    }
}

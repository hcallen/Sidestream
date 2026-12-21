package app.rewind;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Device status: its readings, and one panel per screen in the stream at its corner. */
public class DevicePanelTest {
    /** Sidestream's CPU is its share of all the cores over the span, never above 100%; no span, no reading. */
    @Test
    public void cpuShareOfAllCores() {
        assertEquals(10, Diagnostics.Device.cpuPercent(800, 2000, 4)); // 0.8 s of CPU in 2 s on 4 cores
        assertEquals(40, Diagnostics.Device.cpuPercent(800, 2000, 1));
        assertEquals(100, Diagnostics.Device.cpuPercent(9000, 2000, 4));
        assertEquals(-1, Diagnostics.Device.cpuPercent(800, 0, 4));
    }

    /** The device's load is the last minute's number from /proc/loadavg (the Fire TV's real line); unreadable: left out. */
    @Test
    public void loadFromLoadavg() {
        assertEquals("Load 6.7", Diagnostics.Device.load("6.66 7.68 8.89 2/3039 13139\n", 4));
        assertEquals("", Diagnostics.Device.load(null, 4));
        assertEquals("", Diagnostics.Device.load("nonsense", 4));
    }

    /** A TV that refuses /proc/loadavg (logging each refusal) isn't asked again. */
    @Test
    public void loadAskedUntilRefused() throws Exception {
        String src = DriftTest.src("Diagnostics.java");
        assertTrue(src.contains("String avg = noLoad ? null : read(\"/proc/loadavg\");\n            if (avg == null) noLoad = true;"));
        assertEquals(1, src.split("read\\(\"/proc/loadavg\"\\)", -1).length - 1);
    }

    /** The app's memory in use is VmRSS (kB) from /proc/self/status. */
    @Test
    public void memoryFromStatus() {
        assertEquals(210_000L * 1024, Diagnostics.Device.vmRss("Name:\tapp.rewind\nVmHWM:\t  250000 kB\nVmRSS:\t  210000 kB\nRssAnon:\t 90000 kB\n"));
        assertEquals(0, Diagnostics.Device.vmRss(null));
    }

    @Test
    public void downloadRate() {
        assertEquals("6.4 Mbps", Diagnostics.Device.rate(800_000, 1000));
        assertEquals("320 kbps", Diagnostics.Device.rate(40_000, 1000));
        assertEquals("", Diagnostics.Device.rate(40_000, 0));
    }

    /** The title's state is the worst: hot, then low on memory, then warm, else normal. */
    @Test
    public void worstStateFirst() {
        String[] s = Diagnostics.Device.STATES;
        assertEquals("Normal", s[Diagnostics.Device.state(false, 0)]);
        assertEquals("Normal", s[Diagnostics.Device.state(false, -1)]); // a TV that can't tell its heat
        assertEquals("Warm", s[Diagnostics.Device.state(false, 1)]);
        assertEquals("Low on memory", s[Diagnostics.Device.state(true, 1)]);
        assertEquals("Hot", s[Diagnostics.Device.state(true, 2)]);
        assertEquals(s.length, Diagnostics.Device.STATE_COLORS.length);
        assertEquals("12% · Load 6.7 · 4 cores", Diagnostics.Device.join("12%", "", "Load 6.7", null, "4 cores"));
    }

    /** Heat: how near the TV is to slowing itself down, when it can tell (its temperatures aren't open to apps). */
    @Test
    public void heatNearItsLimit() {
        assertEquals("48% of its limit", Diagnostics.Device.nearLimit(0.48f));
        assertEquals("100% of its limit", Diagnostics.Device.nearLimit(1f));
        assertEquals("", Diagnostics.Device.nearLimit(Float.NaN)); // asked too soon, or the TV can't tell
        assertEquals("", Diagnostics.Device.nearLimit(0f));
    }

    /**
     * Multi-view: only the highlighted stream's panels show (one stream: always), at the corners of the whole screen;
     * the stream's own chat is kept clear of only when the stream reaches that side of the screen (or of the chat column).
     */
    @Test
    public void highlightedStreamsPanelsAtTheScreenCorners() throws Exception {
        assertTrue(StreamHealth.panelsShow(false, false)); // one stream
        assertTrue(StreamHealth.panelsShow(true, true)); // several: the highlighted one
        assertFalse(StreamHealth.panelsShow(true, false)); // several: the others
        int[] left = {0, 270, 960, 540}, right = {960, 270, 960, 540}; // two side by side on 1920 x 1080
        assertTrue(StreamHealth.atSide(right, 1920, 0, 0, true));
        assertFalse(StreamHealth.atSide(right, 1920, 0, 0, false));
        assertTrue(StreamHealth.atSide(left, 1920, 0, 0, false));
        assertFalse(StreamHealth.atSide(left, 1920, 0, 0, true));
        int[] beforeColumn = {768, 0, 768, 1080}; // a 384 px chat column on the right: the stream ends where it starts
        assertTrue(StreamHealth.atSide(beforeColumn, 1920, 0, 384, true));
        int[] afterColumn = {1152, 0, 768, 1080}; // the column on the left
        assertTrue(StreamHealth.atSide(afterColumn, 1920, 384, 0, true));
        assertFalse(StreamHealth.atSide(afterColumn, 1920, 384, 0, false));
        // a bottom corner rises over the stream's bars only on the side the stream reaches (not across the screen)
        assertTrue(DriftTest.src("StreamHealth.java").contains("int barsHere = onScreen && !atSide(pane, w, insetL, insetR, right) ? 0 : bars;"));
        assertTrue(DriftTest.src("StreamHealth.java").contains("bottomGap(vt + edge, barsHere + edge, h,"));
    }

    /**
     * With several streams each screen corner keeps its size when another stream is highlighted: it only grows, and
     * starts afresh when the panels or the number of streams change.
     */
    @Test
    public void cornersKeepTheirSize() throws Exception {
        assertArrayEquals(new int[]{300, 200}, StreamHealth.steady(new int[]{0, 0}, 300, 200, true));
        assertArrayEquals(new int[]{300, 240}, StreamHealth.steady(new int[]{300, 200}, 260, 240, true)); // narrower: kept wide
        assertArrayEquals(new int[]{320, 200}, StreamHealth.steady(new int[]{300, 200}, 320, 120, true)); // shorter: kept tall
        // a bottom corner keeps its width but not its height: shorter panels still sit on the screen's corner
        assertArrayEquals(new int[]{320, 0}, StreamHealth.steady(new int[]{300, 0}, 320, 120, false));
        assertArrayEquals(new int[]{300, 0}, StreamHealth.steady(new int[]{300, 0}, 260, 340, false));
        assertTrue(DriftTest.src("StreamHealth.java").contains("steady(kept[i], col.getWidth(), col.getHeight(), i < 2);")); // 0, 1: the top corners
        String h = DriftTest.src("StreamHealth.java");
        assertTrue(h.contains("this.kept = s != null ? kept : null;")); // a stream's own view: its own size
        // at the screen's corners the top panels sit as close to the top as the bottom ones to the bottom
        assertTrue(h.contains("int topT = onScreen ? edge : Math.max(vt + edge, small ? Ui.dp(c, 54) : 0);"));
        assertTrue(h.contains("holdAt(col, kept == null ? 0 : kept[i][0], kept == null ? 0 : kept[i][1]);"));
        assertTrue(h.contains("col.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> keep(i, v));"));
        // the panel's background too: the corner's last panel takes the height the corner is held at
        assertTrue(Sources.method(h, "    private static void holdAt(LinearLayout col, int w, int h) {").contains("fillTo(col, h);"));
        assertTrue(h.contains("int min = h <= 0 ? 0 : Math.max(0, h - used);"));
        String mv = DriftTest.src("MultiView.java");
        assertTrue(mv.contains("insetL, insetR, cornerSizes);"));
        assertTrue(mv.contains("if (n != laidCount) resizeCorners();"));
        assertTrue(mv.contains("resizeCorners(); // the streams moved: each corner sizes itself afresh"));
        assertTrue(mv.contains("key.matches(\"(health|chatStats|device)(Position|Shown)|chatStats(Panel)?\")"));
    }

    /** Two panels side by side in one row (top or bottom) each take at most half the width, so they never overlap. */
    @Test
    public void panelsInOneRowShareIt() throws Exception {
        java.util.List<String> two = java.util.Arrays.asList("top-left", "top-right", "bottom-left");
        assertTrue(StreamHealth.rowShared("top-left", two));
        assertTrue(StreamHealth.rowShared("top-right", two));
        assertFalse(StreamHealth.rowShared("bottom-left", two)); // alone in its row: the whole width
        assertFalse(StreamHealth.rowShared("top-left", java.util.Arrays.asList("top-left", "bottom-right")));
        assertFalse(StreamHealth.rowShared("top-left", java.util.Arrays.asList("top-left", "top-left"))); // stacked in one corner
        assertTrue(StreamHealth.rowShared(null, two));
        String h = DriftTest.src("StreamHealth.java");
        assertTrue(h.contains("return rowShared(corner, shown) ? Math.max(Ui.dp(c, 160), (full - Ui.dp(c, 12)) / 2) : full;"));
        assertTrue(h.contains("view = new InfoPanel(panel, null, () -> roomPx(store.healthPosition()));"));
        assertTrue(DriftTest.src("ChatStats.java").contains("() -> health.roomPx(store.chatStatsPosition())"));
        assertTrue(DriftTest.src("DevicePanel.java").contains("host.roomPx(store.devicePosition())"));
    }

    /** With the streamer's profile picture: the picture (round) and the service, in place of the name. */
    @Test
    public void streamPanelsShowThePicture() throws Exception {
        String url = "https://example.com/a.png", site = "https://kick.com/favicon.ico";
        // A picture inside a panel row is its address between the marks \u0001 and \u0002; "round:" draws it round.
        assertEquals("\u0001round:" + url + "\u0002  \u0001" + site + "\u0002", StreamHealth.who("Moon Lofi", url, Service.KICK, site));
        assertEquals("\u0001round:" + url + "\u0002  Kick", StreamHealth.who("Moon Lofi", url, Service.KICK, "")); // no site icon: its name
        assertEquals("Moon Lofi  \u0001" + site + "\u0002", StreamHealth.who("Moon Lofi", "", Service.KICK, site)); // no picture (yet): the name
        assertEquals("Moon Lofi · Kick", StreamHealth.who("Moon Lofi", "", Service.KICK, ""));
        // each service's own site icon
        assertEquals("https://kick.com/favicon.ico", SiteLinks.favicon(Service.KICK));
        assertEquals("https://www.twitch.tv/favicon.ico", SiteLinks.favicon(Service.TWITCH));
        assertEquals("https://www.youtube.com/favicon.ico", SiteLinks.favicon(Service.YOUTUBE));
        assertEquals("https://rumble.com/i/favicon-v4.png", SiteLinks.favicon(Service.RUMBLE));
        assertEquals("https://odysee.com/public/favicon_128.png", SiteLinks.favicon(Service.ODYSEE));
        assertEquals("https://www.bitchute.com/static/icons/favicon-96x96.png", SiteLinks.favicon(Service.BITCHUTE));
        assertEquals("https://cdn.vaughnsoft.net/img/vl_favicon_128.png", SiteLinks.favicon(Service.VAUGHN));
        String sv = DriftTest.src("StreamView.java");
        assertTrue(sv.contains("return StreamHealth.who(name(), picture(), service(), loaded(SiteLinks.favicon(service())));"));
        assertTrue(sv.contains("if (host.count() <= 1) return \"\";")); // one stream: no name line
        String ip = DriftTest.src("InfoPanel.java");
        assertTrue(ip.contains("round && pic.still != null ? Emotes.round(c, pic.still, picPx)"));
        assertTrue(ip.contains("new android.text.SpannableStringBuilder(type == LINE ? styled(v.getContext(), it[1]) : it[1]);"));
    }

    /** The per-stream panels (Stream health, Chat stats) name whose stream they're about; Device status doesn't. */
    @Test
    public void streamPanelsNameTheStreamer() throws Exception {
        assertEquals("Sky Watcher · Twitch", StreamHealth.who("Sky Watcher", "", Service.TWITCH, ""));
        assertEquals("Kick", StreamHealth.who("", "", Service.KICK, ""));
        assertEquals("", StreamHealth.who(null, "", null, ""));
        String sh = DriftTest.src("StreamHealth.java");
        assertTrue(sh.contains("view.title(I18n.t(\"Stream health\"), \"●  \" + I18n.t(state.label), state.color);\n        whoLine(view);"));
        assertTrue(DriftTest.src("ChatStats.java").contains("out.title(text, note, 0);\n        if (!saving) health.whoLine(out);"));
        assertFalse(DriftTest.src("DevicePanel.java").contains("whoLine"));
        assertTrue(DriftTest.src("NativeStream.java").contains("health.who = this::whoLabel;"));
        assertTrue(DriftTest.src("WebStream.java").contains("health.who = this::whoLabel;"));
    }

    /** One panel per screen: made by the player screen alone (never by each stream), and placed at each layout. */
    @Test
    public void madeOncePerScreen() throws Exception {
        int made = 0;
        for (File f : Sources.mainFiles()) {
            String src = Sources.text(f);
            int n = src.split("new DevicePanel\\(", -1).length - 1;
            if (n > 0) assertEquals(f.getName(), "MultiView.java", f.getName());
            made += n;
        }
        assertEquals(1, made);
        String mv = DriftTest.src("MultiView.java");
        assertTrue(mv.contains("        placePanels(r);\n    }")); // at the end of every layout
        // every stream told whether it's the highlighted one; Device status with the highlighted stream's panels
        assertTrue(mv.contains("s.health().onScreen(n > 1 && r.length == n ? root : null, i == active,"));
        assertTrue(mv.contains("Pane p = activePane();\n        device.hostIn(p == null || p.s.released ? null : p.s.health());"));
        assertFalse(DriftTest.src("StreamHealth.java").contains("new DevicePanel"));
    }

    /** The maker and model as other TVs and the phone page name this TV: the maker once, however the model is written. */
    @Test
    public void theModelNamesItsMakerOnce() {
        assertEquals("Amazon AFTMM", TvSync.model("Amazon", "AFTMM"));
        assertEquals("TiVo Stream 4K", TvSync.model("TIVO", "TiVo Stream 4K"));
    }

    /** With several streams the panels sit right at the screen's edges, like chat; a stream's own view keeps its gaps. */
    @Test
    public void severalStreamsPanelsSitAtTheEdges() throws Exception {
        assertArrayEquals(new int[]{0, 0}, StreamHealth.gaps(true, true));
        assertArrayEquals(new int[]{0, 0}, StreamHealth.gaps(true, false));
        for (boolean small : new boolean[]{true, false}) for (int gap : StreamHealth.gaps(false, small)) assertTrue(gap > 0);
        String h = DriftTest.src("StreamHealth.java"); // both what places them and what says how wide they may be
        assertTrue(Sources.method(h, "private void margins()").contains("int pad = pad(c), edge = Ui.dp(c, gaps(onScreen, small)[1])"));
        assertTrue(Sources.method(h, "private int pad(Context c)").contains("gaps(screen != null && pane != null, small)[0]"));
        assertTrue(Sources.method(h, "int roomPx(String corner)").contains("room(in.getWidth() - insetL - insetR, 0, pad(c), 0,"));
    }

    /** A bottom corner lifts over the bar along the bottom only while that keeps it off the panels in the top corner above. */
    @Test
    public void bottomPanelsKeepOffTheTop() {
        assertEquals(150, StreamHealth.bottomGap(10, 150, 1080, 300, 0)); // nothing above: over the bar
        assertEquals(150, StreamHealth.bottomGap(10, 150, 1080, 300, 500)); // room enough: 1080-150-300 = 630 > 500
        assertEquals(10, StreamHealth.bottomGap(10, 150, 1080, 300, 700)); // lifting would run into it: stays down
        assertEquals(10, StreamHealth.bottomGap(10, 0, 1080, 300, 700)); // no bar: the usual gap
    }
}

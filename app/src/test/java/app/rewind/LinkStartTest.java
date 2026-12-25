package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/** A link that names a moment ("t=…") opens the past stream at that moment, on every service's link form. */
public class LinkStartTest {
    @Test public void readsEveryFormOfMoment() {
        assertEquals(3_480_000, SiteLinks.startMs("youtube.com/watch?v=abcdefghijk&t=3480"));
        assertEquals(3_480_000, SiteLinks.startMs("youtu.be/abcdefghijk?t=3480s"));
        assertEquals(3_723_000, SiteLinks.startMs("twitch.tv/videos/123?t=1h2m3s"));
        assertEquals(120_000, SiteLinks.startMs("twitch.tv/videos/123?t=2m"));
        assertEquals(90_000, SiteLinks.startMs("rumble.com/v7demo-a-demo.html?start=90"));
        assertEquals(45_000, SiteLinks.startMs("odysee.com/@demo/a-demo?t=45&lang=en"));
    }

    @Test public void noMomentMeansNone() {
        assertEquals(0, SiteLinks.startMs("youtube.com/watch?v=abcdefghijk"));
        assertEquals(0, SiteLinks.startMs("youtube.com/watch?v=abcdefghijk&list=xyz"));
        assertEquals(0, SiteLinks.startMs("example.com/?at=99")); // another parameter ending in t
        assertEquals(0, SiteLinks.startMs("twitch.tv/videos/123?t="));
        assertEquals(0, SiteLinks.startMs(null));
    }

    /**
     * A stream still live, watched at a moment of its past: the link the TV gives for it opens there again where the
     * recording plays from a spot, and live where it doesn't (owner, 2026-12-24: back at a far-off place after an install).
     */
    @Test public void aLiveStreamsPastOpensAtTheMomentWhereItCanBeRewound() throws Exception {
        Video v = new Video();
        v.service = Service.RUMBLE;
        v.id = "v7demo";
        v.live = true;
        v.startedAt = System.currentTimeMillis() - 7_200_000;
        assertEquals(600_000, Links.startOf(v, "rumble.com/v7demo?start=600"));
        assertEquals("no moment named: live", 0, Links.startOf(v, "rumble.com/v7demo"));
        v.startedAt = 0;
        assertEquals("its start isn't known: live", 0, Links.startOf(v, "rumble.com/v7demo?start=600"));
        v.startedAt = System.currentTimeMillis() - 7_200_000;
        v.service = Service.KICK;
        assertEquals("Kick's recording ends short of live", 0, Links.startOf(v, "kick.com/demo/videos/abc?t=600"));
        v.service = Service.TWITCH;
        assertEquals(0, Links.startOf(v, "twitch.tv/videos/123?t=10m"));
        v.live = false;
        assertEquals("a past stream: as before", 600_000, Links.startOf(v, "twitch.tv/videos/123?t=10m"));
        // The link the TV gives names a moment only for one watched back from its live end: at the end, it opens live again.
        long edge = 5 * 3_600_000;
        assertEquals("a minute and a half behind: live", 0, StreamView.linkMoment(true, edge - 90_000, edge));
        assertEquals("half an hour back", edge - 1_800_000, StreamView.linkMoment(true, edge - 1_800_000, edge));
        assertEquals("a past stream: always where it is", edge - 90_000, StreamView.linkMoment(false, edge - 90_000, edge));
        assertTrue(Sources.method(Sources.main("StreamView"), "    final NowOnTv.Now now() {").contains("SiteLinks.link(v, linkMoment(v.live, playedMs(), v.live ? liveEdgeMs() : 0))"));
        // The two services that opened a live stream's link live whatever it said ask the same thing first.
        String links = Sources.main("Links");
        assertTrue(links.contains("if (v.live && startOf(v, u) == 0) {"));
        assertTrue(links.contains("if (RumbleProvider.isOn(ch, m.group(1)) && SiteLinks.startMs(u) == 0) {"));
        assertTrue(Sources.method(links, "    private static void openVideo(Video v, String link) {").contains("long at = startOf(v, link);"));
    }

    /** The links Sidestream's own "Open on your phone" codes make open back at the same second. */
    @Test public void sidestreamsOwnLinksComeBackAtTheSameMoment() {
        long at = 3_723_000;
        for (Service s : new Service[]{Service.TWITCH, Service.YOUTUBE, Service.KICK, Service.RUMBLE, Service.ODYSEE, Service.BITCHUTE}) {
            Video v = new Video();
            v.service = s;
            v.id = s == Service.RUMBLE ? "v7demo-a-demo" : "abcdefghijk";
            v.channelLogin = "@demo";
            String link = SiteLinks.link(v, at);
            assertEquals(s + ": " + link, at, SiteLinks.startMs(link));
        }
    }
}

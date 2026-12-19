package app.rewind;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.*;

/** Reading pages and pasted text: the right parts found, and no text that takes forever. */
public class PageTextTest {
    private static final String QUOTE = "\"";

    private static String many(String s) {
        StringBuilder b = new StringBuilder();
        while (b.length() < 2 << 20) b.append(s);
        return b.toString();
    }

    @Test
    public void linksAndNames() {
        assertEquals("demo", J.before("demo/live?x#y", "/?#"));
        assertEquals("demo", J.before("demo", "/?#"));
        assertEquals("", J.before("", "/?#"));
        assertEquals("demo", BitChuteProvider.clean(" https://www.bitchute.com/channel/demo/?a=1 "));
        assertEquals("demo", VaughnProvider.clean("https://vaughn.live/Demo#chat"));
        assertEquals(Arrays.asList("demo_one", "demo_two"), Importer.twitchLogins("@Demo_One, https://www.twitch.tv/demo_two/videos?x=1 demo_one"));
    }

    @Test
    public void popUpsStayShort() {
        assertEquals("Imported 1 channel.", J.brief("Imported 1 channel."));
        assertEquals(301, J.brief(many("#")).length());
    }

    @Test
    public void tags() {
        assertEquals(" Demo  <> end", J.stripTags("<b class='x'>Demo</b> <> end"));
        assertEquals("a < b", J.stripTags("a < b"));
        assertEquals("a<", J.stripTags("a<"));
        assertEquals(Arrays.asList("1", "2"), J.between("<i>1</i><i>2</i><i>3", "<i>", "</i>"));
    }

    @Test
    public void rumblePages() {
        Map<String, Channel> out = new LinkedHashMap<>();
        Importer.parseRumbleHtml("<a href=\"/c/DemoOne\" class=\"x\"><img src='a'> <b>Demo  One</b></A>"
                + "<a href='https://rumble.com/user/demo2'>Demo &amp; Two</a><a href=\"/c/cut", out);
        assertEquals(2, out.size());
        assertEquals("Demo One", out.get("rumble:c/demoone").name);
        assertEquals("Demo & Two", out.get("rumble:user/demo2").name);
        assertEquals("{\"items\":[1]}", RumbleProvider.itemsJson("<script type=\"application/json\">{\"a\":1}</script>"
                + "<script type=\"application/json\">\n {\"items\":[1]} \n</script>"));
        assertEquals("", RumbleProvider.itemsJson("<html></html>"));
        assertEquals("https://x/a.jpg", RumbleProvider.thumb("<img class=\"thumbnail__image a\" alt=\"b\" src=\"https://x/a.jpg\">"));
        assertEquals("", RumbleProvider.thumb("<img class=\"thumbnail__image\"><img src=\"https://x/other.jpg\">"));
        assertEquals("Demo & live", RumbleProvider.title("<h3 class=\"a\" title=\"Demo &amp; live\">"));
        assertEquals(12_300, RumbleProvider.followers("<span>12.3K&nbsp;\n   Followers</span>"));
        assertEquals(Collections.singletonMap("12", "https://x/a.jpg"),
                RumbleProvider.cssAvatars("i.user-image--img--id-9 { color: red } i.user-image--img--id-12 { color: red; background-image: url('https://x/a.jpg'); }"));
    }

    @Test
    public void kickPage() {
        assertEquals(Arrays.asList("demo-one"), Importer.parseKickFollowingHtml("kick.com <a href=\"/outside\">x</a>"
                + "<section class=\"a\" id=\"channels\"><a class=\"[&>b]:c\" href=\"/Demo-One\">x</a></section><a href=\"/after\">y</a>"));
    }

    @Test
    public void bitChutePlaylist() {
        assertEquals("https://x/a.m3u8?b=1", BitChuteProvider.playlist("var media_url = 'https://x/a.mp4'; media_url = 'https://x/a.m3u8?b=1';"));
        assertEquals("", BitChuteProvider.playlist("var media_url = '';"));
    }

    @Test
    public void youTube() {
        assertEquals("Demo", YouTubeWeb.withoutSite(" Demo - YouTube "));
        assertEquals("Demo YouTube", YouTubeWeb.withoutSite("Demo YouTube"));
        assertEquals("", YouTubeWeb.withoutSite(" - YouTube"));
    }

    /** 2 MB of each text that used to take minutes or hours. */
    @Test(timeout = 20_000)
    public void hostileTextStaysQuick() {
        Map<String, Channel> out = new LinkedHashMap<>();
        BitChuteProvider.clean(many("#") + " x");
        VaughnProvider.clean(many("/") + " x");
        Importer.twitchLogins(many("#") + " x");
        Importer.parseRumbleHtml(many("href=\"/c/!\""), out);
        Importer.parseRumbleHtml(many("href=\"/c/!\">a"), out);
        Importer.parseRumbleHtml("href=\"/c/demo\">" + many("<") + "</a>", out);
        Importer.parseKickFollowingHtml("kick.com " + many("<section b"));
        Importer.parseKickFollowingHtml("kick.com " + many("<a b"));
        Importer.parseKickFollowingHtml("kick.com " + many("<a b" + QUOTE));
        RumbleProvider.itemsJson("<script type=\"application/json\">{\"items\"" + many("\t"));
        RumbleProvider.itemsJson(many("<script type=\"application/json\">"));
        RumbleProvider.thumb(many("class=\"thumbnail__image\""));
        RumbleProvider.cssAvatars(many("i.user-image--img--id-0{background-image:url(("));
        RumbleProvider.cssAvatars("i.user-image--img--id-0{" + many("background-image:url(("));
        RumbleProvider.title(many("<h3"));
        RumbleProvider.followers(many(","));
        RumbleProvider.followers(many("1 "));
        YouTubeWeb.withoutSite(many("\t") + "x");
        BitChuteProvider.playlist(many("media_url='https://!.m3u8"));
        BitChuteProvider.playlist("media_url='https://!" + many(".m3u8"));
    }

    private static String guide(String feed, String... links) {
        StringBuilder b = new StringBuilder("<ytd-guide-section-renderer class=\"x\"><a id=\"endpoint\" href=\"https://www.youtube.com/feed/" + feed + "\" title=\"T\">");
        for (String l : links) b.append("<ytd-guide-entry-renderer><a id=\"endpoint\" ").append(l).append("><span>x</span></a></ytd-guide-entry-renderer>");
        return b.append("</ytd-guide-section-renderer>").toString();
    }

    /** A saved youtube.com/feed/channels: the sidebar's Subscriptions and the page's list, and none of the sidebar's other channels. */
    @Test
    public void youTubeSubscriptionsPage() {
        String subscriptions = guide("subscriptions", "href=\"https://www.youtube.com/@DemoOne\" title=\"Demo &amp; One > all\"",
                "href=\"/@demo.two\" title=\"Demo Two\"", "href=\"https://www.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa\" title=\"No handle\"");
        String others = guide("history", "href=\"https://www.youtube.com/@MyOwnChannel\" title=\"Me\"")
                + guide("storefront", "href=\"https://www.youtube.com/channel/UCbbbbbbbbbbbbbbbbbbbbbb\" title=\"Music\"");
        String list = "<ytd-expanded-shelf-contents-renderer><ytd-channel-renderer><a class=\"channel-link\" href=\"https://www.youtube.com/@DemoOne\"></a></ytd-channel-renderer>"
                + "<ytd-channel-renderer><a href=\"https://www.youtube.com/@OnlyInTheList\"></a></ytd-channel-renderer></ytd-expanded-shelf-contents-renderer>";
        String suggested = "<ytd-channel-renderer><a href=\"https://www.youtube.com/@Suggested\"></a></ytd-channel-renderer><a href=\"https://www.youtube.com/@InAText\">";
        Map<String, String> want = new LinkedHashMap<>();
        want.put("@DemoOne", "Demo & One > all");
        want.put("@demo.two", "Demo Two");
        want.put("channel/UCaaaaaaaaaaaaaaaaaaaaaa", "No handle");
        want.put("@OnlyInTheList", "");
        assertEquals(want, Importer.parseYouTubeSubscriptionsHtml("<ytd-app>" + others + subscriptions + list + suggested + "</ytd-app>"));
        assertTrue("signed out, or the sidebar closed and nothing listed", Importer.parseYouTubeSubscriptionsHtml("<ytd-app>" + others + suggested).isEmpty());
    }

    /** Links to Kick, Rumble or other YouTube channels in a YouTube page are never what's imported from it. */
    @Test
    public void aYouTubePageIsNeverReadAsAnotherSites() {
        String page = "<ytd-app>" + guide("history", "href=\"https://www.youtube.com/@MyOwnChannel\"")
                + "<a href=\"https://rumble.com/c/DemoOne\">a</a><a href=\"https://kick.com/demo\">b</a></ytd-app>";
        Outcome o = Importer.run(page, "RUMBLE");
        assertTrue(o.text, o.text.startsWith("No subscriptions in that YouTube page."));
    }

    @Test(timeout = 20_000)
    public void aBrokenYouTubePageDoesNotTakeForever() {
        for (String s : new String[]{"<ytd-guide-section-renderer", "<ytd-expanded-shelf-contents-renderer><ytd-channel-renderer", "<a b" + QUOTE, "<a href=" + QUOTE + "/@x"})
            assertTrue(Importer.parseYouTubeSubscriptionsHtml("<ytd-app>" + many(s)).isEmpty());
        Importer.parseYouTubeSubscriptionsHtml("<ytd-guide-section-renderer /feed/subscriptions" + QUOTE + many("<a b" + QUOTE) + "</ytd-guide-section-renderer>");
    }

    @Test
    public void youTubeHandlesLeadToTheirChannel() throws Exception {
        String id = "UCaaaaaaaaaaaaaaaaaaaaaa";
        assertEquals(id, YouTubeWeb.channelId("channel/" + id));
        String old = "https://www.youtube.com/c/DemoOld", channel = "{\"endpoint\":{\"browseEndpoint\":{\"browseId\":\"" + id + "\"}}}";
        String forward = "{\"endpoint\":{\"urlEndpoint\":{\"url\":\"" + old + "\"}}}";
        assertEquals(id, YouTubeWeb.channelId("@demo", url -> json(url.endsWith("youtube.com/@demo") ? channel : "{}")));
        assertEquals("by way of its older address", id, YouTubeWeb.channelId("@demo", url -> json(url.equals(old) ? channel : forward)));
        assertThrows("a page that's no channel", Provider.NotFound.class, () -> YouTubeWeb.channelId("@demo", url -> json(channel.replace(id, "FEwhat_to_watch"))));
        assertThrows("round and round", Provider.NotFound.class, () -> YouTubeWeb.channelId("@demo", url -> json(forward)));
        assertThrows(Provider.NotFound.class, () -> YouTubeWeb.channelId("@demo", url -> json("{}")));
    }

    /** A channel's /live address leads to its stream, or back to the channel when it has none; no answer is neither. */
    @Test
    public void whereAChannelsLiveAddressLeads() throws Exception {
        assertTrue(YouTubeWeb.leadsToVideo(json("{\"endpoint\":{\"watchEndpoint\":{\"videoId\":\"abcdefghijk\"}}}")));
        assertFalse(YouTubeWeb.leadsToVideo(json("{\"endpoint\":{\"browseEndpoint\":{\"browseId\":\"UCaaaaaaaaaaaaaaaaaaaaaa\"}}}")));
        assertThrows(java.io.IOException.class, () -> YouTubeWeb.leadsToVideo(json("{}")));
    }

    private static org.json.JSONObject json(String s) {
        try {
            return new org.json.JSONObject(s);
        } catch (org.json.JSONException e) {
            throw new AssertionError(e);
        }
    }

    /** A channel YouTube doesn't have is named; one it didn't answer for is only counted, never called missing. */
    @Test
    public void aYouTubeLookThatFailedIsNotAMissingChannel() throws Exception {
        assertEquals("", Importer.idOrNone("@gone", h -> { throw new Provider.NotFound("none"); }));
        assertThrows(java.net.SocketTimeoutException.class, () -> Importer.idOrNone("@slow", h -> { throw new java.net.SocketTimeoutException("timeout"); }));
        Map<String, String> names = new LinkedHashMap<>();
        names.put("@here", "Demo Here");
        names.put("@gone", "Demo Gone");
        names.put("@slow", "Demo Slow");
        names.put("@unnamed", "");
        Map<String, Channel> found = new LinkedHashMap<>();
        java.util.List<String> missing = new java.util.ArrayList<>();
        assertEquals(1, Importer.sortLooks(names, Arrays.asList("UCaaaaaaaaaaaaaaaaaaaaaa", "", null, ""), found, missing));
        assertEquals(1, found.size());
        assertEquals("Demo Here", found.values().iterator().next().name);
        assertEquals(Arrays.asList("Demo Gone", "@unnamed"), missing);
    }
}

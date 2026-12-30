package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** A YouTube video its page won't play (an ended live stream's recording taken down): YouTube's own reason is shown. */
public class YouTubeUnplayableTest {

    private static final String DETAILS = "\"videoDetails\":{\"videoId\":\"abcdefghijk\",\"title\":\"Moon radio\",\"lengthSeconds\":\"0\",\"channelId\":\"UC1\",\"author\":\"Moon Lofi\",\"isLiveContent\":true}";

    @Test
    public void readsTheReason() {
        String page = "{\"playabilityStatus\":{\"status\":\"UNPLAYABLE\",\"reason\":\"This live stream recording is not available.\",\"errorScreen\":{}}," + DETAILS + "}";
        Video v = YouTubeWeb.videoOn(page, "abcdefghijk", 0);
        assertEquals("This live stream recording is not available.", v.unplayable);
        assertFalse(v.live);
        // escaped characters in the reason come out as written
        String quoted = "{\"playabilityStatus\":{\"status\":\"ERROR\",\"reason\":\"Video \\\"unavailable\\\" \\u0026 gone\"}," + DETAILS + "}";
        assertEquals("Video \"unavailable\" & gone", YouTubeWeb.videoOn(quoted, "abcdefghijk", 0).unplayable);
        // a page that plays: no reason
        String ok = "{\"playabilityStatus\":{\"status\":\"OK\",\"reason\":\"fine\"}," + DETAILS + "}";
        assertEquals("", YouTubeWeb.videoOn(ok, "abcdefghijk", 0).unplayable);
        assertEquals("", new Video().copy().unplayable);
        v.service = Service.YOUTUBE;
        assertEquals("This live stream recording is not available.", v.copy().unplayable); // kept when copied
    }

    @Test
    public void shownOnTheStream() throws Exception {
        String ws = DriftTest.src("WebStream.java");
        assertTrue(ws.contains("video.service.label + \": \" + video.unplayable"));
        assertTrue(ws.contains("Ui.setText(coverText, why.isEmpty() ? I18n.t(\"This stream isn't starting. Hold OK for options\") : I18n.sentences(why, I18n.t(\"Hold OK for options\")));"));
    }
}

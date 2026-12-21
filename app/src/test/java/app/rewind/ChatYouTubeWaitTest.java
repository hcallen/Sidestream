package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * YouTube's chat page with no chat on it (chat off for the stream) never shows its list of messages: it's read less
 * and less often, not twice a second for the whole stream; a page that's just loading starts as fast as ever.
 */
public class ChatYouTubeWaitTest {

    @Test
    public void aPageThatsLoadingIsReadAsFastAsEver() {
        for (int n = 0; n < LiveChat.YT_LOADING_READS; n++) assertEquals(500, LiveChat.ytWait(0, n));
        assertEquals("a quiet chat, as before", 1000, LiveChat.ytWait(3, 0));
        assertEquals(2000, LiveChat.ytWait(8, 0));
    }

    @Test
    public void aPageWithNoChatIsReadLessAndLessOften() {
        assertEquals(2000, LiveChat.ytWait(0, LiveChat.YT_LOADING_READS));
        assertEquals(2000, LiveChat.ytWait(0, LiveChat.YT_LOADING_READS + 14));
        assertEquals(10_000, LiveChat.ytWait(0, LiveChat.YT_LOADING_READS + 15));
        assertEquals(10_000, LiveChat.ytWait(0, 100_000));
        // a slow TV's page may take a while to load: read as fast as ever for 15 s
        assertEquals(15_000, 500L * LiveChat.YT_LOADING_READS);
        // reads in the first minute: twice a second for 15 s, then 2 s apart, then 10 s apart (was 120)
        long t = 0;
        int reads = 0;
        while (t < 60_000) t += LiveChat.ytWait(0, reads++);
        assertTrue("reads in a minute: " + reads, reads <= 50);
    }

    @Test
    public void countedWhereThePageIsRead() throws Exception {
        String run = Sources.method(Sources.main("LiveChat"), "    private void runYouTube(Channel c0, int myGen) {");
        ScreensTest.inOrder(run, "Thread.sleep(ytWait(quiet, notReady));", "notReady = 0; // loading anew",
                "if (!o.optBoolean(\"ok\")) {", "notReady++;", "continue;", "notReady = 0;", "pageLoad.worked();");
    }
}

package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** The phone page's "On your TV" lists every stream on the screen; the top fields stay the highlighted one's. */
public class PhoneNowTest {
    private static NowOnTv.Now now(String title, String channel, String service, boolean live, boolean active) {
        NowOnTv.Now n = new NowOnTv.Now(title, channel, service, live, "https://example.com/" + channel);
        n.active = active;
        return n;
    }

    @Test
    public void everyStreamOfSeveral() throws Exception {
        JSONObject o = NowOnTv.nowJson(Arrays.asList(
                now("Night sky tour", "StarWatch", "Kick", true, false),
                now("Chess finals", "QueenSide", "Twitch", true, true),
                now("Rain sounds", "CalmRain", "YouTube", false, false)));
        assertTrue(o.getBoolean("watching"));
        assertEquals("Chess finals", o.getString("title")); // the highlighted one, as before
        assertEquals("https://example.com/QueenSide", o.getString("url"));
        JSONArray all = o.getJSONArray("streams");
        assertEquals(3, all.length());
        assertEquals("StarWatch", all.getJSONObject(0).getString("channel")); // in the screen's order
        assertEquals("CalmRain", all.getJSONObject(2).getString("channel"));
        assertFalse(all.getJSONObject(0).getBoolean("active"));
        assertTrue(all.getJSONObject(1).getBoolean("active"));
        assertFalse(all.getJSONObject(2).getBoolean("live"));
        assertEquals("https://example.com/CalmRain", all.getJSONObject(2).getString("url"));
    }

    @Test
    public void oneStreamAndNothing() throws Exception {
        JSONObject o = NowOnTv.nowJson(Collections.singletonList(now("Lofi beats", "LofiRoom", "Kick", true, true)));
        assertEquals(1, o.getJSONArray("streams").length());
        assertEquals("Lofi beats", o.getString("title"));
        // nothing highlighted yet (a stream still loading): the first one leads
        o = NowOnTv.nowJson(Arrays.asList(now("Lofi beats", "LofiRoom", "Kick", true, false), now("", "", "Twitch", true, false)));
        assertEquals("Lofi beats", o.getString("title"));
        assertEquals(1, o.getJSONArray("streams").length()); // the one not known yet isn't listed
        o = NowOnTv.nowJson(Collections.<NowOnTv.Now>emptyList());
        assertFalse(o.getBoolean("watching"));
        assertEquals(0, o.getJSONArray("streams").length());
    }

    /**
     * A recording's link names the moment it plays at when it's asked for, not the one it was at when the list was
     * last told (owner, 2026-12-24: reopened after an install, a past stream came back far from where it was left).
     */
    @Test
    public void aRecordingsLinkNamesTheMomentItIsAtNow() throws Exception {
        android.app.Activity screen = new android.app.Activity();
        int[] told = {0};
        long[] at = {60};
        Runnable[] tell = {null};
        tell[0] = () -> {
            told[0]++;
            NowOnTv.Now n = new NowOnTv.Now("Rain sounds", "CalmRain", "Rumble", false, "https://example.com/v1?start=" + at[0]);
            n.moves = true;
            NowOnTv.setNow(screen, Collections.singletonList(n), tell[0]);
        };
        tell[0].run();
        at[0] = 3725; // an hour on, nothing about the streams changed, so nothing was told
        assertEquals("https://example.com/v1?start=3725", NowOnTv.json(Runnable::run).getString("url"));
        assertEquals("asked of its screen once", 2, told[0]);
        // Live streams' links name no moment: nothing is asked of the screen for them.
        NowOnTv.setNow(screen, Collections.singletonList(now("Lofi beats", "LofiRoom", "Kick", true, true)), tell[0]);
        assertEquals("https://example.com/LofiRoom", NowOnTv.json(Runnable::run).getString("url"));
        assertEquals(2, told[0]);
        // The player closed: nothing is on, and its screen isn't asked.
        tell[0].run();
        NowOnTv.clearNow(screen);
        assertFalse(NowOnTv.json(Runnable::run).getBoolean("watching"));
        assertEquals(3, told[0]);
        // A recording is the kind that moves, and the phone page's request asks on the main thread.
        assertTrue(Sources.method(Sources.main("StreamView"), "    final NowOnTv.Now now() {").contains("n.moves = true;"));
        assertTrue(Sources.main("PhoneLink").contains("JSONObject o = NowOnTv.json(again -> onMainWait(again, 1));"));
    }

    /**
     * A stream's answer that comes after its screen went away (it was still loading) doesn't put it back on the list,
     * nor keep the closed screen in memory; back on screen, it's told again.
     */
    @Test
    public void aScreenThatIsGoneTellsNothing() throws Exception {
        MultiView player = (MultiView) PlaybackPaneBufferTest.bare(MultiView.class); // it can't be made without a screen: only what telling uses is filled in
        java.util.List<Object> panes = new java.util.ArrayList<>();
        panes.add(PlaybackPaneBufferTest.bare(Class.forName("app.rewind.MultiView$Pane"))); // a pane whose stream isn't known yet
        field(MultiView.class, "panes").set(player, panes);
        Runnable again = () -> { };
        field(MultiView.class, "tellNow").set(player, again);
        java.lang.reflect.Field started = field(MultiView.class, "started"), teller = field(NowOnTv.class, "teller");
        java.lang.reflect.Method tell = MultiView.class.getDeclaredMethod("publishNow"); // what reportNow comes down to
        tell.setAccessible(true);
        try {
            started.set(player, true);
            tell.invoke(player);
            org.junit.Assert.assertSame("on screen: the list is this player's to tell", again, teller.get(null));
            started.set(player, false);
            NowOnTv.clearNow(player); // as onStop does
            tell.invoke(player); // the late answer
            org.junit.Assert.assertNull("it's gone, and nothing holds on to it", teller.get(null));
            started.set(player, true);
            tell.invoke(player);
            org.junit.Assert.assertSame("back on screen", again, teller.get(null));
        } finally {
            NowOnTv.clearNow(player);
        }
        ScreensTest.inOrder(Sources.method(Sources.main("MultiView"), "    protected void onStop() {"), "started = false;", "NowOnTv.clearNow(this);");
        ScreensTest.inOrder(Sources.method(Sources.main("MultiView"), "    protected void onStart() {"), "started = true;", "updates.resumeAll(");
    }

    private static java.lang.reflect.Field field(Class<?> of, String name) throws Exception {
        java.lang.reflect.Field f = of.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /** The page draws a row per stream from the list (redrawn only when it changes), and multi-view reports them all. */
    @Test
    public void pageAndScreenUseTheList() throws Exception {
        String page = Sources.page();
        assertTrue(page.contains("var list=o.streams&&o.streams.length?o.streams:[o],rows=$('nowRows'),k=JSON.stringify(list.map(function(s){return[s.title,s.channel,s.service,s.live,s.active,(s.url||'').split('?')[0]]}));"));
        assertTrue(page.contains("if(k!=nowKey){nowKey=k;"));
        // A recording's moment in its link is new at each asking: the row stays, only its link is set (and only when it changed).
        assertTrue(page.contains("else list.forEach(function(s,i){var a=rows.children[i]&&rows.children[i].querySelector('a[data-u]');if(a&&s.url&&a.dataset.u!=s.url){a.dataset.u=s.url;a.href=s.url}})}"));
        assertTrue(page.contains("op.dataset.u=u;"));
        assertTrue(page.contains("list.forEach(function(s){rows.appendChild(nowRow(s,list.length>1))})"));
        String mv = DriftTest.src("MultiView.java");
        assertTrue(mv.contains("for (Pane p : panes) {\n            if (p.s == null || p.s.released) continue;\n            NowOnTv.Now n = p.s.now();"));
        assertTrue(mv.contains("NowOnTv.setNow(this, now, tellNow);"));
    }
}

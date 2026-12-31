package app.rewind;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The Following lists say who is live now and when each of the others was last live (owner, 2026-12-22). Where a
 * check needs Android views or the network, it reads the source instead, so it relies on those exact lines.
 */
public class LastLiveTest {
    private static final long NOW = 1_800_000_000_000L, DAY = 86_400_000L;

    private static Channel channel(Service s, String id) {
        Channel c = new Channel();
        c.service = s;
        c.id = id;
        return c;
    }

    @Test public void whatAServiceSaysIsKeptWithTheTimeItWasAsked() {
        Map<String, long[]> kept = new HashMap<>();
        Map<String, Long> said = new HashMap<>();
        said.put("Streamer", NOW - 3 * DAY);
        said.put("never", 0L);
        said.put("onNow", NOW); // live, or a stream is planned: not a time it was live
        said.put("planned", NOW + 5 * DAY);
        LastLive.note(kept, Service.KICK, Arrays.asList("Streamer", "never", "onNow", "planned", "untold"), said, NOW);
        assertArrayEquals("by the key the live check uses, lower case", new long[]{NOW - 3 * DAY, NOW}, kept.get("kick:streamer"));
        assertArrayEquals(new long[]{0, NOW}, kept.get("kick:never"));
        assertArrayEquals(new long[]{LastLive.UNTOLD, NOW}, kept.get("kick:onnow"));
        assertArrayEquals(new long[]{LastLive.UNTOLD, NOW}, kept.get("kick:planned"));
        assertArrayEquals("asked, so not again today", new long[]{LastLive.UNTOLD, NOW}, kept.get("kick:untold"));
        assertEquals(5, kept.size());

        // A day later: an older answer (its newest stream was deleted) doesn't take the time back, a newer one moves it on,
        // and one that can't be told now, or is live, keeps what it had.
        Map<String, Long> later = new HashMap<>();
        later.put("Streamer", NOW - 9 * DAY);
        later.put("never", NOW - DAY / 2);
        later.put("planned", NOW + DAY + 1000);
        LastLive.note(kept, Service.KICK, Arrays.asList("Streamer", "never", "planned"), later, NOW + DAY);
        assertArrayEquals(new long[]{NOW - 3 * DAY, NOW + DAY}, kept.get("kick:streamer"));
        assertArrayEquals(new long[]{NOW - DAY / 2, NOW + DAY}, kept.get("kick:never"));
        assertArrayEquals(new long[]{LastLive.UNTOLD, NOW + DAY}, kept.get("kick:planned"));
        assertArrayEquals("not asked about this time", new long[]{LastLive.UNTOLD, NOW}, kept.get("kick:untold"));
        LastLive.note(kept, Service.KICK, Collections.singletonList("Streamer"), new HashMap<>(), NOW + 2 * DAY);
        assertArrayEquals(new long[]{NOW - 3 * DAY, NOW + 2 * DAY}, kept.get("kick:streamer"));
    }

    @Test public void whatThisTvSawCountsOverAnOlderAnswer() {
        Map<String, long[]> kept = new HashMap<>();
        kept.put("kick:a", new long[]{NOW - 9 * DAY, NOW});
        kept.put("kick:b", new long[]{0, NOW});
        kept.put("kick:c", new long[]{LastLive.UNTOLD, NOW});
        kept.put("kick:d", new long[]{0, NOW});
        kept.put("kick:e", new long[]{NOW - DAY, NOW});
        Map<String, Long> seen = new HashMap<>();
        seen.put("kick:a", NOW - 2 * DAY);
        seen.put("kick:d", NOW - 4 * DAY); // its service lists no stream, but it was found live here
        seen.put("kick:e", NOW - 6 * DAY);
        seen.put("twitch:t", NOW - 7 * DAY); // keeps no past streams: only this TV knows
        Map<String, Long> known = LastLive.known(kept, seen);
        assertEquals(Long.valueOf(NOW - 2 * DAY), known.get("kick:a"));
        assertEquals("never, by its service", Long.valueOf(0), known.get("kick:b"));
        assertFalse("nothing known: nothing said", known.containsKey("kick:c"));
        assertEquals(Long.valueOf(NOW - 4 * DAY), known.get("kick:d"));
        assertEquals("the service's newer answer", Long.valueOf(NOW - DAY), known.get("kick:e"));
        assertEquals(Long.valueOf(NOW - 7 * DAY), known.get("twitch:t"));
        assertEquals(5, known.size());
    }

    @Test public void aChannelIsAskedAboutOnceADayAndNotWhileItIsLive() throws Exception {
        List<Channel> all = Arrays.asList(channel(Service.KICK, "New"), channel(Service.KICK, "fresh"), channel(Service.KICK, "old"),
                channel(Service.TWITCH, "live"), channel(Service.KICK, "ahead"), channel(Service.KICK, "edge"));
        Map<String, long[]> kept = new HashMap<>();
        kept.put("kick:fresh", new long[]{LastLive.UNTOLD, NOW - DAY + 1});
        kept.put("kick:old", new long[]{NOW - 30 * DAY, NOW - DAY - 1});
        kept.put("kick:edge", new long[]{0, NOW - DAY});
        kept.put("kick:ahead", new long[]{0, NOW + 5 * DAY}); // asked "in the future": the TV's clock was wrong then
        List<String> due = new java.util.ArrayList<>();
        for (Channel c : LastLive.due(all, kept, new HashSet<>(Collections.singletonList("twitch:live")), NOW)) due.add(c.id);
        assertEquals(Arrays.asList("New", "old", "ahead", "edge"), due);
        assertEquals(DAY, LastLive.KEEP_MS);
        // The list's own ask: the due ones only, one ask at a time, and whoever isn't followed any more is forgotten.
        String last = Sources.main("LastLive");
        assertTrue(Sources.method(last, "static boolean ask(Store store)").contains("return !asking.get() && ask(due(store.followed(), LiveState.liveNow().keySet()), true);"));
        ScreensTest.inOrder(Sources.method(last, "private static boolean ask(List<Channel> due, boolean say)"), "if (due.isEmpty() || !asking.compareAndSet(false, true)) return false;",
                "if (say) Inactive.among(due, Inactive.DEFAULT_DAYS);", "else Inactive.quietly(due, Inactive.DEFAULT_DAYS);",
                "if (retryLater(kept, due, began, System.currentTimeMillis())) save();", "asking.set(false);");
        // Only the services that can say are asked (BitChute's channels would be due for ever), and who isn't followed any more is forgotten.
        ScreensTest.inOrder(Sources.method(last, "private static List<Channel> due(List<Store.Followed> followed, Set<String> live)"), "if (tells.computeIfAbsent(f.service, LastLive::tells)) all.add(f.channel());",
                "if (kept.keySet().retainAll(keys)) save();", "return due(all, kept, live, System.currentTimeMillis());");
        assertTrue(Sources.method(last, "static boolean tells(Service s)").contains("return p != null && p.tellsLastStream();"));
        // The clean-up and the TV's own list share the pill, and the newest of them speaks (InactiveTest); the page's list asks without a word on the TV.
        String inactive = Sources.main("Inactive");
        assertTrue(Sources.method(inactive, "static Found among(Collection<Channel> channels, int days, boolean videos)").contains("return aloud(channels, tellers(days, videos), Inactive::say);"));
        String quietly = Sources.method(inactive, "static Found quietly(Collection<Channel> channels, int days)");
        assertTrue(quietly.contains("new Tally((done, total) -> { }, System::currentTimeMillis)"));
        assertFalse(quietly.contains("say("));
        // A service that failed left no answer for its channels: they're asked about again in a quarter of an hour, not at every look.
        Map<String, long[]> after = new HashMap<>();
        after.put("kick:answered", new long[]{NOW - 2 * DAY, NOW + 500});
        after.put("kick:failed", new long[]{NOW - 8 * DAY, NOW - 3 * DAY});
        List<Channel> asked = Arrays.asList(channel(Service.KICK, "answered"), channel(Service.KICK, "failed"), channel(Service.KICK, "FailedNew"));
        assertTrue("something to save", LastLive.retryLater(after, asked, NOW, NOW + 4000));
        assertArrayEquals(new long[]{NOW - 2 * DAY, NOW + 500}, after.get("kick:answered"));
        assertArrayEquals("what it had is kept", new long[]{NOW - 8 * DAY, NOW + 4000 - DAY + 15 * 60_000}, after.get("kick:failed"));
        assertArrayEquals(new long[]{LastLive.UNTOLD, NOW + 4000 - DAY + 15 * 60_000}, after.get("kick:failednew"));
        assertTrue("not due a minute later", LastLive.due(asked, after, new HashSet<>(), NOW + 64_000).isEmpty());
        // Every answer came (each was saved as it did): nothing is marked, so nothing is written a second time.
        Map<String, long[]> allTold = new HashMap<>();
        allTold.put("kick:answered", new long[]{NOW - 2 * DAY, NOW + 500});
        assertFalse(LastLive.retryLater(allTold, Arrays.asList(channel(Service.KICK, "answered")), NOW, NOW + 4000));
        assertArrayEquals(new long[]{NOW - 2 * DAY, NOW + 500}, allTold.get("kick:answered"));
        assertEquals("due once the quarter of an hour is over", 2, LastLive.due(asked, after, new HashSet<>(), NOW + 4000 + 15 * 60_000).size());
        // Whatever asks a service when its channels last streamed (the clean-up, an import, this) leaves the answers here.
        assertTrue(Sources.main("Inactive").contains("since(ids, LastLive.noted(s, ids, p.lastStreamed(ids, answered), System.currentTimeMillis()), cutoff)"));
    }

    @Test public void theLineSaysWhenOrNeverOrNothing() {
        assertEquals("", LastLive.line(null, null));
        assertEquals("Never streamed live", LastLive.line(null, 0L));
        long now = System.currentTimeMillis();
        assertEquals("Last live: Today", LastLive.line(null, now));
        assertEquals("a time ahead of now (a day's doubt in its favour) is today", "Last live: Today", LastLive.line(null, now + 3 * DAY));
        // Counted in calendar days where the TV is: from noon, so a clock change in between can't move the day.
        java.util.Calendar noon = java.util.Calendar.getInstance();
        noon.set(java.util.Calendar.HOUR_OF_DAY, 12);
        long at = noon.getTimeInMillis();
        assertEquals("Last live: Yesterday", LastLive.line(null, at - DAY));
        assertEquals("Last live: 5 days ago", LastLive.line(null, at - 5 * DAY));
    }

    @Test public void theTvsListMarksWhoIsLiveAndTouchesOnlyWhatChanged() throws Exception {
        String settings = Sources.main("SettingsActivity");
        String list = Sources.method(settings, "private void followed()");
        ScreensTest.inOrder(list, "Follows now = new Follows();", "followLines.put(e.key, line);", "faces.addTo(row, e.key, e.name);", "followShown(e, now.live.get(e.key));", "followCheck();");
        assertTrue(Sources.method(settings, "    private void followShown(").contains("followLine(followLines.get(e.key), live, e);"));
        String line = Sources.method(settings, "private void followLine(TextView line, Channel live, FollowFilter.Entry e)");
        assertTrue("live: the line Groups shows, in red", line.contains("String text = J.first(FollowFilter.labelled(live != null ? Ui.liveLine(live) : FollowFilter.line(this, e), e.hidden), e.service.label);")
                && line.contains("int color = live != null ? Ui.LIVE : Ui.MUTED"));
        assertTrue(line.contains("if (!text.contentEquals(line.getText())) line.setText(text);"));
        assertTrue(line.contains("if (line.getCurrentTextColor() != color) line.setTextColor(color);"));
        // Who's live comes from the check every screen shares (the saved one while it is fresh), never one of its own.
        String check = Sources.method(settings, "private void followCheck()");
        ScreensTest.inOrder(check, "long drawn = followsAt;", "LiveState.check(store.allFollowed(), null, LiveState.freshMs(), 0, null);",
                "if (!r.interrupted && LiveState.checkedAt() > drawn) main.post(this::followsNow);", "Workers.run(() -> {",
                "if (LastLive.ask(store)) main.post(this::followsNow);");
        // Back from a channel's screen the rows stay: what changed is taken out or touched, and the checks are asked for again.
        ScreensTest.inOrder(Sources.method(settings, "protected void onResume()"), "if (!built) {",
                "if (FOLLOWED.equals(section) && followCount != null && followCount.getParent() == pane) {",
                "if (!followsNow()) followCheck();", "} else build();");
        assertEquals(1, Sources.count(Sources.method(settings, "protected void onResume()"), "build();"));
        assertTrue(Sources.method(settings, "private boolean followsNow()").contains("followLines.remove(key);"));
    }

    @Test public void thePagesListSaysTheSame() throws Exception {
        String follows = Sources.main("WebFollows");
        assertTrue(follows.contains(".put(\"live\", e.live).put(\"last\", FollowFilter.line(Provider.app, e))"));
        // The reply's own list of follows and of who's live is what the ask goes by: neither is read a second time for it.
        assertTrue(follows.contains(".put(\"checking\", LastLive.inBackground(all, live.keySet()))"));
        assertEquals(1, Sources.count(Sources.method(follows, "static JSONObject list()"), "s.followed()"));
        assertEquals(1, Sources.count(Sources.method(follows, "static JSONObject list()"), "LiveState.liveNow()"));
        // Asking whether a newer check exists doesn't copy everyone who's live.
        String at = Sources.method(Sources.main("LiveState"), "static synchronized long checkedAt()");
        assertTrue(at.contains("return at > System.currentTimeMillis() ? 0 : at;"));
        assertFalse(at.contains("copy"));
        ScreensTest.inOrder(Sources.method(Sources.main("LastLive"), "static boolean inBackground(List<Store.Followed> followed, Set<String> live)"), "if (asking.get()) return true;", "List<Channel> due = due(followed, live);",
                "if (due.isEmpty()) return false;", "Workers.run(() -> ask(due, false));", "return true;");
        String page = Sources.page();
        assertTrue(page.contains("(f.live?\"<span class='tag on-air'>Live now</span>\":\"\")"));
        assertTrue(page.contains("(!f.live&&f.last?\"<p class=fl>\"+esc(f.last)+\"</p>\":\"\")"));
        assertTrue("it looks again while the services are asked, on its Following tab only", page.contains("if(o.checking&&location.hash=='#following')againF=setTimeout(function(){loadF(true)},4000)"));
        // Looking again draws the list only when something changed, and never under a group name being typed.
        assertTrue(page.contains("typing=again===true&&e&&e.type=='text'&&e.closest('#flist');"));
        assertTrue(page.contains("if(!typing&&!(again===true&&t===rawF)){rawF=t;F=o;F.groups=F.groups||[];renderF()}"));
        // A hidden page doesn't keep asking: the look-again waits, and goes on when the page is back.
        assertTrue(page.contains("function loadF(again){clearTimeout(againF);if(again===true&&document.hidden){waitF=1;return}waitF=0;fetch("));
        assertTrue(page.contains("document.addEventListener('visibilitychange',function(){if(!document.hidden&&waitF)loadF(true)});"));
        assertTrue("nor does the clean-up's progress", page.contains("chkT=setInterval(function(){if(document.hidden)return;fetch(K+'/follows/checking'"));
    }
}

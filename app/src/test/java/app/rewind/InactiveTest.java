package app.rewind;

import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Channels that don't stream make every check of who's live longer. Adding and importing leave out the ones that
 * never streamed (owner, 2026-12-22: a switch, on unless turned off, for every way of adding; a summary at the end; how
 * far the check is meanwhile), and Find inactive channels lists the followed ones without a stream for a time chosen.
 */
public class InactiveTest {
    private static Channel channel(Service s, String id) {
        Channel c = new Channel();
        c.service = s;
        c.id = id;
        c.name = id;
        return c;
    }

    private static List<String> ids(List<Channel> channels) {
        List<String> out = new ArrayList<>();
        for (Channel c : channels) out.add(c.service + ":" + c.id);
        return out;
    }

    private static Inactive.Tally quietly() {
        return new Inactive.Tally((done, total) -> {
        }, () -> 0);
    }

    // ---- Who is asked, and who stays

    @Test public void onlyTheOnesTheirServiceSaysNeverStreamedAreFound() throws Exception {
        List<Channel> all = Arrays.asList(channel(Service.YOUTUBE, "UCvideos"), channel(Service.KICK, "streamer"), channel(Service.YOUTUBE, "UCstreams"),
                channel(Service.RUMBLE, "c/Clips"), channel(Service.BITCHUTE, "uploads"), channel(Service.ODYSEE, "abc"));
        Map<Service, List<String>> asked = new EnumMap<>(Service.class);
        Function<Service, Inactive.Teller> tellers = s -> s == Service.KICK || s == Service.BITCHUTE ? null : (ids, answered) -> {
            asked.put(s, new ArrayList<>(ids));
            if (s == Service.ODYSEE) throw new IOException("Odysee is down"); // can't be told: they stay
            return new Inactive.Answer(new HashSet<>(Arrays.asList("UCvideos", "c/Clips", "not asked about")),
                    s == Service.RUMBLE ? Collections.emptySet() : Collections.singleton("UCstreams"));
        };
        Inactive.Found found = Inactive.among(all, tellers, quietly());
        assertEquals(Arrays.asList("YOUTUBE:UCvideos", "RUMBLE:c/Clips"), ids(found.quiet));
        assertEquals("one YouTube couldn't say for, and Odysee's one", Arrays.asList("YOUTUBE:UCstreams", "ODYSEE:abc"), ids(found.unknown));
        assertEquals("one question for a service's channels together", Arrays.asList("UCvideos", "UCstreams"), asked.get(Service.YOUTUBE));
        assertFalse("where every channel is a stream, nothing is asked", asked.containsKey(Service.KICK));
        assertFalse("nor where the service can't say", asked.containsKey(Service.BITCHUTE));
    }

    @Test(expected = java.io.InterruptedIOException.class)
    public void aCheckGivenUpOnSaysSo() throws Exception {
        Inactive.among(Collections.singletonList(channel(Service.YOUTUBE, "UCa")), s -> (ids, answered) -> {
            throw new java.io.InterruptedIOException();
        }, quietly());
    }

    /** The three that can say are the ones the switch is offered for; the providers and the gate agree. */
    @Test public void onlyServicesThatHostVideosAreAsked() throws Exception {
        for (Service s : Service.values()) {
            boolean tells = s == Service.YOUTUBE || s == Service.RUMBLE || s == Service.ODYSEE;
            String name = s.name().charAt(0) + s.name().substring(1).toLowerCase(java.util.Locale.ROOT);
            String provider = Sources.main((s == Service.YOUTUBE ? "YouTube" : s == Service.BITCHUTE ? "BitChute" : name) + "Provider");
            assertEquals(s.name(), tells, provider.contains("boolean tellsStreamers() {\n        return true;"));
            assertEquals(s.name(), tells, SettingGates.offered("streamersOnly", x -> x == s));
        }
        assertFalse(SettingGates.offered("streamersOnly", x -> x == Service.KICK || x == Service.TWITCH || x == Service.VAUGHN || x == Service.BITCHUTE));
    }

    // ---- What each service's answer means

    @Test public void youTubeIsAskedForTheChannelsFeedOfLiveStreams() throws Exception {
        assertEquals("https://www.youtube.com/feeds/videos.xml?playlist_id=UULVabcdefghijklmnopqrstuv", YouTubeWeb.streamsFeed("UCabcdefghijklmnopqrstuv"));
        try {
            YouTubeWeb.streamsFeed("@handle");
            fail("not a channel ID: it can't be asked about, so it stays");
        } catch (IOException expected) {
        }
        assertTrue(Sources.method(Sources.main("YouTubeWeb"), "static String streams(String channelId)").contains("return feed(streamsFeed(channelId));"));
        String has = Sources.method(Sources.main("YouTubeWeb"), "private static String feed(String address)");
        assertTrue("only 'not found' says it never streamed", has.contains("if (Provider.missing(e)) return null;"));
        assertTrue("any other failure is no answer", has.contains("throw e;"));
        assertTrue(Sources.method(Sources.main("YouTubeProvider"), "java.util.Set<String> neverStreamed(").contains("id -> web.streams(id) != null"));
    }

    @Test public void rumblesLiveTabSaysIt() throws Exception {
        String list = "<script type=\"application/json\">{\"items\":[{\"title\":\"Morning show\",\"live\":false}]}</script>";
        assertTrue(RumbleProvider.streamed("<html>" + list + "</html>"));
        assertFalse(RumbleProvider.streamed("<html><a class=\"active\">Live</a> No videos found </html>"));
        try {
            RumbleProvider.streamed("<html>Just a moment…</html>");
            fail("a page that says nothing either way is no answer");
        } catch (IOException expected) {
        }
        RumbleProvider p = new RumbleProvider();
        List<String> read = Collections.synchronizedList(new ArrayList<>());
        p.pages = path -> {
            read.add(path);
            if (path.startsWith("c/Down")) throw new IOException("HTTP 503");
            return path.startsWith("c/Videos") ? "No videos found" : list;
        };
        List<Integer> counted = Collections.synchronizedList(new ArrayList<>());
        assertEquals(Collections.singleton("c/Videos"), p.neverStreamed(Arrays.asList("c/Streams", "c/Videos", "c/Down"), counted::add));
        assertTrue(read.containsAll(Arrays.asList("c/Streams/livestreams", "c/Videos/livestreams", "c/Down/livestreams")));
        assertEquals("each one counted as it's answered, a failed one too", Arrays.asList(1, 1, 1), counted);
    }

    @Test public void odyseeAnswersWithTheChannelsThatHaveStreamed() throws Exception {
        JSONObject answer = new JSONObject("{\"items\":[{\"signing_channel\":{\"claim_id\":\"aaa\"}},{\"signing_channel\":{\"claim_id\":\"ccc\"}},{\"name\":\"unsigned\"}]}");
        Set<String> streamed = OdyseeProvider.signers(answer);
        assertEquals(new HashSet<>(Arrays.asList("aaa", "ccc")), streamed);
        assertEquals(Collections.singleton("bbb"), Inactive.without(Arrays.asList("aaa", "bbb", "ccc"), streamed));
        try {
            OdyseeProvider.signers(new JSONObject("{\"error\":\"too many requests\"}"));
            fail("an answer without its list isn't 'nobody streamed'");
        } catch (IOException expected) {
        }
        String never = Sources.method(Sources.main("OdyseeProvider"), "java.util.Set<String> neverStreamed(");
        assertTrue("streams still as they were", never.contains(".put(\"has_no_source\", true)"));
        assertTrue("and planned ones replaced by their recording", never.contains(".put(\"any_tags\", new JSONArray().put(WAS_PLANNED))"));
        assertEquals("one busy channel can't fill the answer", 2, Sources.count(never, ".put(\"limit_claims_per_channel\", 1)"));
        assertTrue("gone through a page at a time, each counted", never.contains("paged(ids, answered, some -> {"));
        assertTrue(Sources.method(Sources.main("OdyseeProvider"), "static void paged(").contains("answered.accept(some.size());"));
    }

    // ---- Inactive after a number of days

    @Test public void inactiveMeansNoStreamSinceTheDaysChosen() {
        long now = 1_800_000_000_000L, day = 86_400_000L;
        long cutoff = Inactive.cutoff(90, now);
        assertEquals(now - 90 * day, cutoff);
        Map<String, Long> last = new HashMap<>();
        last.put("yesterday", now - day);
        last.put("89 days", now - 89 * day);
        last.put("91 days", now - 91 * day);
        last.put("never", 0L);
        last.put("live now", now);
        last.put("planned", now + 3 * day);
        assertEquals(new HashSet<>(Arrays.asList("91 days", "never")), Inactive.older(last, cutoff));
        assertEquals("one that couldn't be told isn't in the answer, so it stays", Collections.emptySet(), Inactive.older(new HashMap<>(), cutoff));
        Inactive.Answer a = Inactive.since(Arrays.asList("yesterday", "91 days", "never", "keeps no past streams", "request failed"), last, cutoff);
        assertEquals(new HashSet<>(Arrays.asList("91 days", "never")), a.quiet);
        assertEquals("and it is among those it couldn't tell for", new HashSet<>(Arrays.asList("keeps no past streams", "request failed")), a.unknown);
        assertEquals("Couldn't tell for 2 channels.", Inactive.untold(2));
        assertEquals("Couldn't tell for 1 channel.", Inactive.untold(1));
        assertEquals("", Inactive.untold(0));
    }

    @Test public void theChoiceOfDays() {
        assertEquals(90, Inactive.DEFAULT_DAYS);
        assertEquals(90, Inactive.days(90));
        assertEquals(Inactive.NEVER, Inactive.days(Inactive.NEVER));
        assertEquals("a number that isn't a choice", 90, Inactive.days(7));
        boolean usual = false;
        for (int d : Inactive.DAYS) usual |= d == Inactive.DEFAULT_DAYS;
        assertTrue(usual);
        assertEquals("90 days", Inactive.label(90));
        assertEquals("6 months", Inactive.label(180));
        assertEquals("1 year", Inactive.label(365));
        assertEquals("Never streamed live", Inactive.label(Inactive.NEVER));
    }

    @Test public void findInactiveChannelsIsOfferedWhereAServiceSaysWhenItLastStreamed() throws Exception {
        for (String id : new String[]{"inactiveDays", "findInactive"}) {
            assertTrue(SettingGates.offered(id, x -> x == Service.TWITCH));
            assertTrue(SettingGates.offered(id, x -> x == Service.KICK));
            assertFalse(SettingGates.offered(id, x -> x == Service.VAUGHN || x == Service.BITCHUTE));
        }
        String settings = Sources.main("SettingsActivity");
        String find = Sources.method(settings, "private void findInactive()");
        assertTrue("shows them before unfollowing any", find.contains("CleanUp.show(this, store, days, found, last);"));
        assertEquals("one Keep it row, in the shared question", 1, Sources.count(settings, "\"✕  Keep it\"") + Sources.count(Sources.main("Ui"), "\"✕  Keep it\""));
        ScreensTest.inOrder(find, "if (finding) return;", "finding = true;", "Inactive.followed(store, days)", "finding = false;"); // a second press doesn't replace the list
        // What was found is said once, for the TV's list and the page alike.
        assertEquals("No inactive channels found.", Inactive.said(90, 0));
        assertEquals("Inactive (90 days): 1 channel", Inactive.said(90, 1));
        assertEquals("Inactive (1 year): 15 channels", Inactive.said(365, 15));
        assertEquals("Inactive (Never streamed live): 2 channels", Inactive.said(Inactive.NEVER, 2));
        assertTrue(Sources.main("CleanUp").contains("Inactive.said(days, found.quiet.size())") && find.contains("Inactive.said(days, found.quiet.size())"));
        // Another menu opened while it looked stays, and a notice says what was found.
        ScreensTest.inOrder(find, "Sheet before = Sheet.current(this);", "Workers.run(", "boolean busy = Sheet.current(this) != before;", "if (busy || found.quiet.isEmpty()) Ui.notice(", "if (!busy) CleanUp.show(");
        assertTrue(Sources.main("WebFollows").contains(".put(\"said\", Inactive.said(days, keys.length()))"));
        assertTrue(Sources.page().contains("var m=o.said;say(m);"));
        assertFalse("the page doesn't put the sentence together itself", Sources.page().contains("'Inactive ('"));
        // The clean-up's description is written once, and so is the rule for when posted videos are a choice.
        assertEquals(1, Sources.count(settings, "Find channels that have stopped streaming."));
        assertFalse(Sources.main("WebPage").contains("Find channels that have stopped streaming"));
        assertTrue(Sources.main("WebPage").contains("<p class=sub>{{CLEAN_NOTE}}</p>"));
        assertTrue(Sources.main("WebPage").contains("vars.put(\"CLEAN_NOTE\", J.escHtml(WebWords.t(SettingsActivity.CLEANUP_NOTE)));"));
        assertTrue(Sources.method(settings, "private void cleanUp()").contains("if (Inactive.videosOffered(store.inactiveDays()))"));
        assertTrue(Sources.main("WebSettings").contains(".only(Inactive.videosOffered(s.inactiveDays())));"));
        assertEquals("only Inactive spells the rule out", 1, Sources.count(settings + Sources.main("WebSettings") + Sources.main("Inactive"), "SettingGates.offered(\"inactiveVideos\")"));
        assertTrue(Sources.main("CleanUp").contains("unfollowTheRest();"));
        assertTrue("nothing found says so", find.contains("if (busy || found.quiet.isEmpty()) Ui.notice(this, Outcome.done(Inactive.said(days, found.quiet.size())).text);"));
        // Many unfollowed at once: one save, and none when none of them was followed.
        String all = Sources.method(Sources.main("Store"), "void unfollowAll(java.util.Collection<Channel> channels)");
        assertTrue(all.contains("if (list.removeIf(f -> going.contains(f.key().toLowerCase(java.util.Locale.ROOT)))) follows.edit().putString(\"local\", toJson(list)).apply();"));
        assertTrue(Sources.method(Sources.main("WebFollows"), "private static String apply(JSONObject o, Store s)").contains("s.unfollowAll(chosen);"));
    }

    // ---- How far a check is

    @Test public void theCountIsSaidAtTheStartTheEndAndNowAndThen() {
        List<String> said = new ArrayList<>();
        long[] clock = {1000};
        Inactive.Tally t = new Inactive.Tally((done, total) -> said.add(done + "/" + total), () -> clock[0]);
        t.begin(400);
        for (int i = 0; i < 100; i++) t.more(1); // all within the same moment
        assertEquals(Collections.singletonList("0/400"), said);
        clock[0] += Inactive.Tally.SAY_MS;
        t.more(1);
        assertEquals(Arrays.asList("0/400", "101/400"), said);
        t.more(50); // an answer for a whole batch
        clock[0] += 10;
        t.reached(120); // already further than that
        assertEquals(2, said.size());
        t.reached(400);
        assertEquals("the end is always said", Arrays.asList("0/400", "101/400", "400/400"), said);
        t.more(5);
        assertEquals("never more than there are", 3, said.size());
    }

    @Test public void nothingToAskSaysNothing() {
        List<String> said = new ArrayList<>();
        new Inactive.Tally((done, total) -> said.add(done + "/" + total), () -> 0).begin(0);
        assertTrue(said.isEmpty());
        assertEquals("", Inactive.words(0, 0));
        assertEquals("the message, and under it how far it is", "Checking who has streamed live…\n120 of 400 channels", Inactive.words(120, 400));
    }

    /** A service that failed part-way still brings the count to its channels' end, so it reaches the total. */
    @Test public void aServiceThatFailsStillCountsItsChannels() throws Exception {
        List<String> said = new ArrayList<>();
        Inactive.Tally t = new Inactive.Tally((done, total) -> said.add(done + "/" + total), () -> 0);
        Inactive.among(Arrays.asList(channel(Service.YOUTUBE, "UCa"), channel(Service.YOUTUBE, "UCb"), channel(Service.RUMBLE, "c/x")), s -> (ids, answered) -> {
            if (s == Service.YOUTUBE) throw new IOException("down");
            answered.accept(ids.size());
            return new Inactive.Answer(new HashSet<>(), Collections.emptySet());
        }, t);
        assertEquals("0/3", said.get(0));
        assertEquals("3/3", said.get(said.size() - 1));
    }

    @Test public void theTvAndThePageAreToldHowFarItIs() throws Exception {
        String say = Sources.method(Sources.main("Inactive"), "private static void say(int done, int total)");
        assertTrue("the same words aren't set again", say.contains("if (text.equals(doing)) return;"));
        assertTrue("the count is the smaller line under the message, as under Checking who's live…", say.contains("ProgressPill.detail(message(), line);"));
        // The pill is put up once; after that only the count line changes (putting it up again at every count would
        // bring it in front of any other note shown since, and draw it twice).
        ScreensTest.inOrder(say, "ProgressPill.detail(message(), line);", "if (on != null || a == null || a.isFinishing() || a.isDestroyed()) return;",
                "pill = new java.lang.ref.WeakReference<>(on = ProgressPill.of(a));", "on.begin(PILL, message());");
        assertEquals(1, Sources.count(say, "on.begin("));
        assertTrue("the page shows the two lines as two", Sources.page().contains(".out{color:var(--muted);margin:12px 0 0;font-size:15px;white-space:pre-line}"));
        assertTrue("and it goes when the check is over", say.contains("if (on != null) on.end(PILL);"));
        assertTrue(Sources.main("PhoneLink").contains("case \"/follows/checking\": // how far an import's or a clean-up's check of who has streamed live is\n                send(out, \"200 OK\", \"text/plain; charset=utf-8\", Inactive.doing());"));
        String page = Sources.page();
        assertTrue("asked each second, only while a check runs", page.contains("chkT=setInterval(function(){if(document.hidden)return;fetch(K+'/follows/checking'"));
        assertTrue(page.contains("function endCheck(){clearInterval(chkT);chkT=0}"));
        assertEquals("its own line, then adding (by name or an import, one piece) and the clean-up", 3, Sources.count(page, "watchCheck("));
        assertTrue("how far it is shows under the button, not in a pop-up over it each second", page.contains(".then(function(t){if(t&&chkT)to(t)})"));
    }

    // ---- Importing

    /** Every way of adding channels ends in saveAll, which is where the switch is looked at. */
    @Test public void everyWayOfImportingGoesThroughTheSwitch() throws Exception {
        String importer = Sources.main("Importer");
        String save = Sources.method(importer, "private static Outcome saveAll(Store store, Map<String, Channel> found, boolean enrich)");
        ScreensTest.inOrder(save, "int days = SettingGates.offered(\"importDays\") ? store.importDays() : Inactive.NEVER;",
                "if (days != Inactive.NEVER || store.streamersOnly() && SettingGates.offered(\"streamersOnly\")) {", "Inactive.among(new ArrayList<>(adding.values()), days).quiet",
                "skipped.add(J.first(c.name, c.id));", "store.followAll(adding.values());", "return result(adding.size(), existing, skipped, days, missing);");
        assertFalse("nothing is followed any other way", importer.replace("store.followAll(adding.values());", "").contains(".followAll("));
        assertEquals(1, Sources.count(importer, ".followAll("));
        // Kick's JSON, Kick's saved page, YouTube's exports, Rumble's page / links, Kick or Rumble names, YouTube names, Odysee-Vaughn-BitChute names, YouTube's saved page.
        String run = Sources.method(importer, "static Outcome run(String raw, String defaultService)");
        assertEquals(7, Sources.count(run, "return saveAll("));
        assertTrue(run.contains("return youTubeHandles(parseYouTubeSubscriptionsHtml(text));"));
        assertTrue(Sources.method(importer, "private static Outcome youTubeHandles(Map<String, String> names)").contains("return saveAll("));
        assertTrue("the Twitch account's follows", Sources.method(importer, "static Outcome importTwitchAccount()").contains("return saveAll("));
        assertTrue("and Twitch names", Sources.method(importer, "private static Outcome twitchNames(Store store, List<String> logins)").contains("return saveAll("));
        assertEquals("run's seven, the saved YouTube page's and Twitch's two", 10, Sources.count(importer, "return saveAll("));
        // On unless turned off, and shown on the TV and the page.
        assertTrue(Sources.method(Sources.main("Store"), "boolean streamersOnly()").contains("settings.getBoolean(\"streamersOnly\", true)"));
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "private void channels()")
                .contains("if (streamers) toggle(\"streamersOnly\", store.streamersOnly(), store::setStreamersOnly);"));
        assertTrue("it says what is skipped, and when", SettingsActivity.note("streamersOnly").equals("Skips channels that never streamed live when you add or import"));
        assertTrue(Sources.main("WebSettings").contains(".bool(\"streamersOnly\", SettingsActivity.label(\"streamersOnly\"), SettingsActivity.note(\"streamersOnly\"), s::streamersOnly, s::setStreamersOnly)"));
    }

    @Test public void theSummarySaysHowManyWereImportedAndHowManySkipped() {
        Map<Service, List<String>> none = new EnumMap<>(Service.class);
        List<String> nobody = Collections.emptyList(), two = Arrays.asList("Clips Daily", "Video Essays"), one = Collections.singletonList("Clips Daily");
        assertEquals("Imported 12 channels. Skipped 2 channels that never streamed live.", Importer.result(12, 0, two, Inactive.NEVER, none).text);
        assertEquals("Imported 1 channel (3 already followed). Skipped 1 channel that never streamed live.", Importer.result(1, 3, one, Inactive.NEVER, none).text);
        assertEquals("with the switch off, or nothing to skip", "Imported 12 channels.", Importer.result(12, 0, nobody, Inactive.NEVER, none).text);
        Outcome all = Importer.result(0, 0, two, Inactive.NEVER, none);
        assertTrue("they were found, and left out on purpose", all.ok);
        assertEquals("No channels imported. Skipped 2 channels that never streamed live.", all.text);
        assertEquals("All 4 channels were already followed. Skipped 1 channel that never streamed live.", Importer.result(0, 4, one, Inactive.NEVER, none).text);
        Map<Service, List<String>> missing = new EnumMap<>(Service.class);
        missing.put(Service.RUMBLE, Collections.singletonList("typo"));
        assertTrue(Importer.result(3, 0, one, Inactive.NEVER, missing).text.startsWith("Imported 3 channels. Skipped 1 channel that never streamed live. Not found on Rumble: typo"));
    }

    /** A streamer who keeps no past streams looks inactive to its service: one this TV saw live lately isn't even asked about. */
    @Test public void aChannelSeenLiveHereSinceThenIsNotListed() throws Exception {
        long now = 1_800_000_000_000L, day = 86_400_000L, cutoff = Inactive.cutoff(90, now);
        Map<String, Long> seen = new HashMap<>();
        seen.put("kick:lastweek", now - 7 * day);
        seen.put("kick:lastyear", now - 365 * day);
        List<Channel> all = Arrays.asList(channel(Service.KICK, "LastWeek"), channel(Service.KICK, "lastyear"), channel(Service.KICK, "never"), channel(Service.TWITCH, "lastweek"));
        assertEquals(Arrays.asList("KICK:lastyear", "KICK:never", "TWITCH:lastweek"), ids(Inactive.notSeenLive(all, seen, cutoff)));
        assertEquals("for 'never streamed', any time counts", Arrays.asList("KICK:never", "TWITCH:lastweek"), ids(Inactive.notSeenLive(all, seen, 1)));
        String followed = Sources.method(Sources.main("Inactive"), "static Found followed(Store store, int days)");
        ScreensTest.inOrder(followed, "Map<String, Long> seen = store.watchedLive(LiveState.seenLive());",
                "among(notSeenLive(all, seen, days == NEVER ? 1 : cutoff(days, System.currentTimeMillis())), days, ");
        String watched = Sources.method(Sources.main("Store"), "Map<String, Long> watchedLive(Map<String, Long> seen)");
        assertTrue("only positions saved while the stream was on", watched.contains("if (p.live || p.endedLive) seen.merge(LiveState.key(Ui.channelOf(p.video)), p.updatedAt, Math::max);"));
    }

    /** The check of who's live notes the day it found a channel live, and saves that only when it is news. */
    @Test public void theLiveCheckNotesTheDayAChannelWasLive() throws Exception {
        Map<String, Integer> seen = new HashMap<>();
        Map<String, Channel> checked = new HashMap<>();
        Channel on = channel(Service.KICK, "on"), off = channel(Service.KICK, "off");
        on.live = true;
        checked.put("kick:on", on);
        checked.put("kick:off", off);
        checked.put("kick:unanswered", null);
        assertTrue("the first time that day: saved", LiveState.seenAfter(seen, checked, 20_000));
        assertEquals(Collections.singletonMap("kick:on", 20_000), seen);
        assertFalse("the next check that day changes nothing, so nothing is written", LiveState.seenAfter(seen, checked, 20_000));
        assertTrue("the next day it is news again", LiveState.seenAfter(seen, checked, 20_001));
        assertEquals(Integer.valueOf(20_001), seen.get("kick:on"));
        on.live = false;
        assertFalse("offline since: the day stays", LiveState.seenAfter(seen, checked, 20_050));
        assertEquals(Integer.valueOf(20_001), seen.get("kick:on"));
        assertFalse(LiveState.seenAfter(seen, checked, 20_001 + LiveState.SEEN_DAYS));
        assertTrue("past every choice of days: forgotten, so the list stays small", LiveState.seenAfter(seen, checked, 20_002 + LiveState.SEEN_DAYS));
        assertTrue(seen.isEmpty());
        assertTrue("longer than the longest choice", LiveState.SEEN_DAYS > 365);
        for (int d : Inactive.DAYS) assertTrue(d < LiveState.SEEN_DAYS);
        String save = Sources.method(Sources.main("LiveState"), "private static synchronized long save(");
        ScreensTest.inOrder(save, "boolean newlySeen = seenAfter(seen, checked, (int) (now / DAY_MS));", "if (newlySeen) e.putString(\"seen\", new JSONObject(seen).toString());");
        assertEquals("one write for the check, with or without it", 1, Sources.count(save, ".apply()"));
    }

    @Test public void thePageShowsTheSwitchTheSummaryAndTheCleanUp() {
        String page = Sources.page();
        assertTrue("the switch, on the Add channels tab", page.contains("<div id=sChan class=card hidden></div>"));
        assertTrue("with how lately they must have streamed under it", page.contains("add=g.items.filter(function(i){return i.id=='streamersOnly'||i.id=='importDays'})"));
        assertTrue("the summary stays under the button after the pop-up has gone", page.contains("<div class=out id=impOut hidden></div>"));
        assertTrue("and under the names typed", page.contains("<div id=box_add></div><div class=out id=addOut hidden></div>"));
        assertTrue(page.contains("<button class=go onclick='findInactive(this)'>Find inactive channels</button></div><div class=out id=cleanOut hidden></div>"));
        assertTrue("one piece keeps both the import's and the clean-up's words", page.contains("var impSaid=keeps('impOut'),addSaid=keeps('addOut'),twSaid=keeps('twOut'),cleanSaid=keeps('cleanOut'),catSaid=keeps('catOut'),catImpSaid=keeps('catImpOut');"));
        assertTrue("the pop-up says what was found; what to do with them, and how many couldn't be told, stays under the button",
                page.contains("say(m);cleanF=[m+(n?'. Unfollow the ticked ones in the bar below, or untick the ones to keep.':'')+(o.untold?' '+o.untold:''),o.untold];cleanSaid(cleanF[0])})"));
        assertTrue("while it checks, only the line under the button says so", page.contains("function findInactive(b){b.disabled=true;untoldF=null;if(onlyF){onlyF=null;renderF()}sayUntold();cleanSaid('Checking who has streamed live…');watchCheck(cleanSaid);"));
        assertTrue(page.contains("watchCheck(cleanSaid);"));
        assertTrue("the ones found are ticked, to unfollow or keep", page.contains("fsel={};o.keys.forEach(function(k){fsel[k]=1});"));
        assertTrue("and come first in the list", page.contains("var x=ftop?!fsel[a.key]-!fsel[b.key]:0;"));
        assertNull("the page's own unfollow asks first, as before", page.contains("if(keys.length>1)ask(fmt('Unfollow %d channels?',keys.length),'Unfollow',function(){unFNow(keys)});") ? null : "changed");
    }

    /** Dragging the scrollbar flashed white: the dark colour was only a gradient picture on the body (owner, 2026-12-22). */
    @Test public void thePageHasASolidDarkColourOfItsOwn() {
        String page = Sources.page();
        int html = page.indexOf("html{");
        String rule = page.substring(html, page.indexOf('}', html));
        assertTrue(rule, rule.contains("background-color:var(--bg)"));
        assertTrue(rule, rule.contains("color-scheme:dark"));
        assertTrue(page.contains("<meta name=color-scheme content=dark>"));
    }

    /** Adding and importing can also leave out channels whose last stream is too long ago: the clean-up's choices of days (owner, 2026-12-22). */
    @Test public void importingCanLeaveOutChannelsThatHaveNotStreamedLately() throws Exception {
        assertEquals("the clean-up's own choices, where never means no limit", "Any time", Inactive.within(Inactive.NEVER));
        for (int d : Inactive.DAYS) if (d != Inactive.NEVER) assertEquals(Inactive.label(d), Inactive.within(d));
        assertEquals("90 days", Inactive.within(90));
        assertEquals("a number that isn't a choice: no limit for an import, the usual for the clean-up", Inactive.NEVER, Inactive.days(45, Inactive.NEVER));
        assertEquals(90, Inactive.days(45));
        assertEquals(180, Inactive.days(180, Inactive.NEVER));
        String store = Sources.main("Store");
        assertTrue("off until chosen", store.contains("return Inactive.days(settings.getInt(\"importDays\", Inactive.NEVER), Inactive.NEVER);"));
        String settings = Sources.main("SettingsActivity");
        ScreensTest.inOrder(Sources.method(settings, "private void channels()"), "toggle(\"streamersOnly\",",
                "if (SettingGates.offered(\"importDays\")) days(\"importDays\", Inactive::within, store.importDays(), store::setImportDays);", "addByName(addServices(), false);");
        assertTrue(Sources.method(settings, "private void cleanUp()").contains("days(\"inactiveDays\", Inactive::label, store.inactiveDays(), store::setInactiveDays);"));
        assertEquals("one piece draws both choices of days", 1, Sources.count(settings, "int[] days = Inactive.DAYS;"));
        assertTrue(Sources.main("WebSettings").contains(".ints(\"importDays\", SettingsActivity.label(\"importDays\"), SettingsActivity.note(\"importDays\"), Inactive.DAYS, Inactive::within, s::importDays, s::setImportDays)\n"
                + "                .only(SettingGates.offered(\"importDays\"))"));
        // Kick and Twitch say when a channel last streamed, so the choice is there for them too; the switch is for never, which they can't tell.
        assertTrue(SettingGates.offered("importDays", s -> s == Service.TWITCH));
        assertTrue(SettingGates.offered("importDays", s -> s == Service.KICK));
        assertFalse(SettingGates.offered("streamersOnly", s -> s == Service.TWITCH));
        assertFalse("where no service can tell, it isn't offered", SettingGates.offered("importDays", s -> s == Service.BITCHUTE || s == Service.VAUGHN));

        Map<Service, List<String>> none = new EnumMap<>(Service.class);
        List<String> two = Arrays.asList("Old Hand", "Gone Quiet");
        assertEquals("Imported 5 channels. Skipped 2 channels that haven't streamed live in 90 days.", Importer.result(5, 0, two, 90, none).text);
        assertEquals("Imported 5 channels. Skipped 2 channels that haven't streamed live in 6 months.", Importer.result(5, 0, two, 180, none).text);
    }

    /** The page gets the summary as rows, and short words for its pop-up, so the two don't say the same thing twice (owner, 2026-12-22). */
    @Test public void thePagesSummaryIsRowsWithAShortPopUp() throws Exception {
        Map<Service, List<String>> missing = new EnumMap<>(Service.class);
        missing.put(Service.KICK, Arrays.asList("nobodyhere"));
        missing.put(Service.RUMBLE, Collections.emptyList());
        Outcome out = Importer.result(12, 3, Arrays.asList("Clips Daily", "Video Essays"), Inactive.NEVER, missing);
        assertEquals("the pop-up: the counts, no names", "Imported 12 channels (3 already followed). Skipped 2 channels.", out.brief);
        assertEquals("the TV's toast: how many and why, without the skipped names (owner, 2026-12-22)", "Imported 12 channels (3 already followed). Skipped 2 channels that never streamed live."
                + " Not found on Kick: nobodyhere.", out.text);
        assertFalse(out.text.contains("Clips Daily") || out.text.contains("Video Essays"));
        assertEquals(4, out.parts.size());
        assertEquals("Imported", out.parts.get(0).label);
        assertEquals(12, out.parts.get(0).count);
        assertEquals("Already followed", out.parts.get(1).label);
        assertEquals(3, out.parts.get(1).count);
        assertEquals("Skipped", out.parts.get(2).label);
        assertEquals("Never streamed live", out.parts.get(2).note);
        assertEquals(Arrays.asList("Clips Daily", "Video Essays"), out.parts.get(2).names);
        assertEquals(2, out.parts.get(2).count);
        assertEquals("a service with nothing missing has no row", "Not found on Kick", out.parts.get(3).label);
        assertEquals(Arrays.asList("nobodyhere"), out.parts.get(3).names);
        assertEquals("No live stream in 90 days", Importer.result(1, 0, Arrays.asList("Old Hand"), 90, new EnumMap<>(Service.class)).parts.get(2 - 1).note);
        Outcome plain = Importer.result(4, 0, Collections.emptyList(), Inactive.NEVER, new EnumMap<>(Service.class));
        assertEquals("Imported 4 channels.", plain.brief);
        assertEquals(1, plain.parts.size());
        assertEquals("a failure has only its words", 0, Outcome.failed("Couldn't read that file.").parts.size());
        assertEquals("Couldn't read that file.", Outcome.failed("Couldn't read that file.").brief);

        org.json.JSONObject sent = new org.json.JSONObject(out.json());
        assertEquals(out.brief, sent.getString("brief"));
        assertEquals(out.text, sent.getString("text"));
        assertTrue(sent.getBoolean("ok"));
        assertEquals("Video Essays", sent.getJSONArray("parts").getJSONObject(2).getJSONArray("names").getString(1));
        assertEquals(2, sent.getJSONArray("parts").getJSONObject(2).getInt("count"));
        assertEquals("Never streamed live", sent.getJSONArray("parts").getJSONObject(2).getString("note"));
        assertEquals("", sent.getJSONArray("parts").getJSONObject(0).getString("note"));

        ScreensTest.inOrder(Sources.main("PhoneLink"), "Outcome imported = Importer.run(text, svc);", "reply = imported.json();", "final String toastMsg = imported.text;");
        String page = Sources.page();
        String importing = page.substring(page.indexOf("function importing(svc,body,out){"), page.indexOf("var chkT;"));
        ScreensTest.inOrder(importing, "watchCheck(out);", "endCheck();", "say(o.brief);", "if(!o.parts.length){out(o.text);return o.ok}",
                "<div class=hrow><div><b>\"+esc(p.label)+\"</b>", "<p class=sub>\"+esc(p.note)+\"</p>", "<span>\"+p.count+\"</span>", "<ul class=names>", "<li>\"+esc(n)+\"</li>");
        assertTrue("an import and adding by name go the one way", page.contains("d=slim(d);if(tooBig(d))return;out('Importing…');importing(svc,d,out).then(")
                && page.contains("out('Adding…');importing(svc,t,out)"));
        assertTrue("channels and categories are sent by the one piece", page.contains("function runImport(){sendImport($('impSvc').value,$('impFile').files[0],$('imp').value.trim(),impSaid,")
                && page.contains("function runCatImport(){sendImport('categories',$('catFile').files[0],'',catImpSaid,"));
        assertEquals(1, Sources.count(page, "function sendImport("));
        assertEquals("neither reads the file for itself", 0, Sources.count(page.substring(page.indexOf("function runImport()"), page.indexOf("function runCatImport()") + 200), "FileReader"));
        assertTrue("and so do Twitch's own follows", Sources.main("WebPage").contains("twSaid('{{a:Getting your Twitch follows…}}');importing('twitch-account','',twSaid)")
                && Sources.main("WebPage").contains("<div class=out id=twOut hidden></div>"));
        assertEquals("no other caller is left to show the reply as it was sent", 0, Sources.count(Sources.main("WebPage"), "go('import"));
        assertEquals("nothing says Importing… or Adding… in a pop-up over the same words below", 0, Sources.count(page, "say('Importing…')") + Sources.count(page, "say('Adding…')"));
    }

    /** A service that says who streamed but not who posted: the channels that streamed lately stay off both lists, or "Unfollow" on the ones it couldn't tell for would take them too. */
    @Test public void noAnswerAboutVideosLeavesActiveChannelsAlone() throws Exception {
        Inactive.Answer quiet = new Inactive.Answer(new HashSet<>(Arrays.asList("silent")), new HashSet<>(Arrays.asList("no answer")));
        List<String> asked = new ArrayList<>();
        Inactive.Answer left = Inactive.notPosting(quiet, ids -> {
            asked.addAll(ids);
            throw new java.io.IOException("down");
        }, 5L);
        assertEquals("the one that streamed lately isn't asked about", Arrays.asList("silent"), asked);
        assertTrue(left.quiet.isEmpty());
        assertEquals(new HashSet<>(Arrays.asList("silent", "no answer")), left.unknown);
        try {
            Inactive.notPosting(quiet, ids -> {
                throw new java.io.InterruptedIOException();
            }, 5L);
            org.junit.Assert.fail("a check that was stopped went on");
        } catch (java.io.InterruptedIOException stopped) {
            // as it should
        }
        Inactive.Answer none = new Inactive.Answer(Collections.emptySet(), Collections.emptySet());
        assertTrue("nobody to ask about: nothing is asked", none == Inactive.notPosting(none, ids -> {
            throw new java.io.IOException("asked");
        }, 5L));
    }

    /** With "Posted videos count too", a channel without a stream in the days chosen stays off the list if it has posted a video since (owner, 2026-12-22). */
    @Test public void aChannelThatStillPostsVideosIsNotInactiveWhenVideosCount() throws Exception {
        long cutoff = 1_000_000L;
        Inactive.Answer quiet = new Inactive.Answer(new HashSet<>(Arrays.asList("posts", "stopped", "nothing", "untold")), new HashSet<>(Arrays.asList("no answer")));
        Map<String, Long> posted = new HashMap<>();
        posted.put("posts", cutoff + 5);
        posted.put("stopped", cutoff - 1);
        posted.put("nothing", 0L);
        posted.put("someoneElse", cutoff + 9);
        Inactive.Answer left = Inactive.notPosting(quiet, posted, cutoff);
        assertEquals("neither streaming nor posting", new HashSet<>(Arrays.asList("stopped", "nothing")), left.quiet);
        assertEquals("one whose videos can't be told isn't listed, and joins the others that couldn't", new HashSet<>(Arrays.asList("no answer", "untold")), left.unknown);
        Inactive.Answer onTheDay = Inactive.notPosting(new Inactive.Answer(new HashSet<>(Arrays.asList("a")), Collections.emptySet()), Collections.singletonMap("a", cutoff), cutoff);
        assertTrue("posted on the very day: still active", onTheDay.quiet.isEmpty());

        String since = Sources.method(Sources.main("Inactive"), "private static Function<Service, Teller> since(long cutoff, boolean videos)");
        assertTrue("without the switch, or where a service has no videos apart from streams, nothing more is asked",
                since.contains("if (streams == null || !videos || !p.tellsLastVideo()) return streams;"));
        assertTrue("only the channels without a stream are asked about their videos",
                since.contains("return notPosting(quiet, silent -> p.lastPosted(silent, n -> {}), cutoff);"));
        assertTrue("not for Never streamed live, which asks only whether a channel ever has", Sources.method(Sources.main("Inactive"),
                "private static Function<Service, Teller> tellers(int days, boolean videos)").contains("return days == NEVER ? NEVER_STREAMED : since(cutoff(days, System.currentTimeMillis()), videos);"));
        assertTrue(Sources.method(Sources.main("Inactive"), "static Found followed(Store store, int days)").contains("store.inactiveVideos() && videosOffered(days));"));
        assertTrue("a skipped channel without a name is named by its id", Sources.main("Importer").contains("skipped.add(J.first(c.name, c.id));"));
        assertTrue("importing asks about streams only", Sources.main("Importer").contains("Inactive.among(new ArrayList<>(adding.values()), days).quiet"));
        assertTrue("off unless chosen", Sources.main("Store").contains("return settings.getBoolean(\"inactiveVideos\", false);"));
        String channels = Sources.method(Sources.main("SettingsActivity"), "private void cleanUp()");
        ScreensTest.inOrder(channels, "days(\"inactiveDays\",", "if (Inactive.videosOffered(store.inactiveDays()))",
                "toggle(\"inactiveVideos\", store.inactiveVideos(), store::setInactiveVideos);", "row(name(label(\"findInactive\")),");
        assertTrue(Sources.main("WebSettings").contains("s::setInactiveVideos)\n                .only(Inactive.videosOffered(s.inactiveDays()))"));
        assertTrue("not for Never streamed live", Sources.method(Sources.main("Inactive"), "static boolean videosOffered(int days)").contains("return days != NEVER && SettingGates.offered(\"inactiveVideos\");"));
        assertTrue(Sources.page().contains("cl=g.items.filter(function(i){return i.id=='inactiveDays'||i.id=='inactiveVideos'});"));
        assertTrue(SettingGates.offered("inactiveVideos", x -> x == Service.YOUTUBE));
        assertFalse("Kick and Twitch have no videos apart from streams", SettingGates.offered("inactiveVideos", x -> x == Service.KICK || x == Service.TWITCH));
    }

    /** A stream planned for soon (or begun no more than half an hour late) counts as streaming now, on Rumble and Odysee alike. */
    @Test public void aPlannedStreamCountsUntilItIsHalfAnHourLate() throws Exception {
        long now = 1_800_000_000_000L;
        assertEquals("ahead: the time planned", now + 3_600_000, Planned.streamsAt(now + 3_600_000, now));
        assertEquals("a little late: now", now, Planned.streamsAt(now - 29 * 60_000, now));
        assertEquals("later than that: it didn't happen", 0, Planned.streamsAt(now - 31 * 60_000, now));
        assertEquals("none planned", 0, Planned.streamsAt(0, now));
        assertTrue(Sources.main("RumbleProvider").contains("last = Math.max(last, Planned.streamsAt(planned, now));"));
        assertTrue(Sources.main("OdyseeProvider").contains("if (c.optBoolean(\"Scheduled\")) planned = Math.max(planned, Planned.streamsAt(at, now));"));
    }

    /** Odysee is asked a page of channels at a time, the same way for streams and for videos. */
    @Test public void odyseeAsksAPageAtATimeAndAFailedPageCantBeTold() throws Exception {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 2 * OdyseeProvider.STREAMED_PAGE + 3; i++) ids.add("c" + i);
        List<Integer> sizes = new ArrayList<>(), counted = new ArrayList<>();
        OdyseeProvider.paged(ids, counted::add, some -> {
            sizes.add(some.size());
            if (sizes.size() == 2) throw new IOException("that request failed");
        });
        assertEquals(Arrays.asList(OdyseeProvider.STREAMED_PAGE, OdyseeProvider.STREAMED_PAGE, 3), sizes);
        assertEquals("the failed page is gone through too, so the count still reaches the end", sizes, counted);
        // Being stopped ends it at once; an answer that can't be read is an error.
        List<Integer> afterStop = new ArrayList<>();
        try {
            OdyseeProvider.paged(ids, afterStop::add, some -> {
                throw new java.io.InterruptedIOException("stopped");
            });
            fail("stopping goes through");
        } catch (java.io.InterruptedIOException expected) {
            assertTrue(afterStop.isEmpty());
        }
        try {
            OdyseeProvider.paged(ids, afterStop::add, some -> {
                throw new org.json.JSONException("not JSON");
            });
            fail();
        } catch (IOException expected) {
            assertFalse(expected instanceof java.io.InterruptedIOException);
        }
        String odysee = Sources.main("OdyseeProvider");
        assertEquals("both questions page through it", 2, Sources.count(odysee, "paged(ids, answered, "));
        assertEquals("the paging is written once", 1, Sources.count(odysee, "i += STREAMED_PAGE"));
        assertTrue("who signed is read by the one walk over an answer", Sources.method(odysee, "static java.util.Set<String> signers(JSONObject answer)").contains("return new java.util.HashSet<>(newestBySigner(answer).keySet());"));
        // One day's length is written once (YouTube's "streamed in the last day" goes by the shared one).
        assertFalse(Sources.main("YouTubeProvider").contains("86_400_000L"));
        // A single service's check with nobody newly seen writes nothing.
        assertTrue(Sources.main("LiveState").contains("if (newlySeen || goneChanged || only == null) e.apply();"));
    }

    /**
     * Adding a channel asks whether it ever streamed. That answer comes while the Following list's own check of
     * hundreds of channels is still waiting on a slow service, and the count goes only once both are over.
     */
    @Test(timeout = 20_000)
    public void addingAChannelDoesNotWaitForAnotherCheck() throws Exception {
        java.util.concurrent.CountDownLatch asking = new java.util.concurrent.CountDownLatch(1), answers = new java.util.concurrent.CountDownLatch(1);
        List<Channel> list = Arrays.asList(channel(Service.YOUTUBE, "UCa"), channel(Service.YOUTUBE, "UCb"));
        List<String> said = Collections.synchronizedList(new ArrayList<>());
        Inactive.Progress say = (done, total) -> said.add(done + "/" + total);
        List<Throwable> broken = Collections.synchronizedList(new ArrayList<>());
        Thread following = new Thread(() -> {
            try {
                Inactive.aloud(list, s -> (ids, answered) -> {
                    asking.countDown();
                    try {
                        answers.await();
                    } catch (InterruptedException e) {
                        throw new java.io.InterruptedIOException();
                    }
                    return new Inactive.Answer(new HashSet<>(), Collections.emptySet());
                }, say);
            } catch (Throwable e) {
                broken.add(e);
            }
        });
        following.setDaemon(true);
        following.start();
        try {
            asking.await();
            assertEquals(Collections.singletonList("0/2"), said);
            Inactive.Found[] added = {null};
            Thread adding = new Thread(() -> {
                try {
                    added[0] = Inactive.aloud(Collections.singletonList(channel(Service.RUMBLE, "c/new")), s -> (ids, answered) -> new Inactive.Answer(new HashSet<>(ids), Collections.emptySet()), say);
                } catch (Throwable e) {
                    broken.add(e);
                }
            });
            adding.setDaemon(true);
            adding.start();
            adding.join(5000);
            assertFalse("still waiting for the list's check", adding.isAlive());
            assertEquals(Collections.singletonList("RUMBLE:c/new"), ids(added[0].quiet));
            assertEquals("the newest says how far it is, and the list's check still runs: the count isn't over", Arrays.asList("0/2", "0/1", "1/1"), said);
        } finally {
            answers.countDown();
        }
        following.join();
        assertTrue(broken.toString(), broken.isEmpty());
        assertEquals("the older one carries on, and the count goes with the last", Arrays.asList("0/2", "0/1", "1/1", "2/2", "0/0"), said);
    }
}

package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** When a channel you follow next goes live: what each service says, what's kept of it, and where it shows. */
public class PlannedTest {
    private static final long MIN = 60_000L, H = 60 * MIN, DAY = 24 * H;
    /** 2027-01-15 08:00 UTC. */
    private static final long NOW = 1_800_000_000_000L;

    private static Store.Followed follow(Service s, String id) {
        Store.Followed f = new Store.Followed();
        f.service = s;
        f.id = id;
        f.name = "Demo " + id;
        f.avatar = "https://example.com/" + id + ".jpg";
        return f;
    }

    private static Channel channel(Service s, String id, boolean live, long next) {
        Channel c = new Channel();
        c.service = s;
        c.id = id;
        c.live = live;
        c.planned = next < 0 ? null : streams(next); // -1: this answer doesn't say
        return c;
    }

    private static Map<String, Channel> checked(Channel... list) {
        Map<String, Channel> m = new HashMap<>();
        for (Channel c : list) m.put(LiveState.key(c), c);
        return m;
    }

    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    /** Streams without an end planned for these times (0: none). */
    private static List<Planned.Stream> streams(long... at) {
        List<Planned.Stream> out = new ArrayList<>();
        for (long t : at) if (t > 0) out.add(new Planned.Stream(t, 0, "Demo stream", "Music", ""));
        return out;
    }

    private static Planned.Plan plan(long at, long askedAt) {
        return new Planned.Plan(streams(at), askedAt, 0);
    }

    private static List<Long> times(List<Planned.Stream> streams) {
        List<Long> out = new ArrayList<>();
        for (Planned.Stream s : streams) out.add(s.at);
        return out;
    }

    /** The first time kept for a channel; 0 without any. */
    private static long at(Map<String, Planned.Plan> m, String key) {
        return m.get(key) == null || m.get(key).streams.isEmpty() ? 0 : m.get(key).streams.get(0).at;
    }

    @Test
    public void theSoonestStillToCome() {
        assertEquals(NOW + H, Planned.sooner(0, NOW + H, NOW));
        assertEquals(NOW + H, Planned.sooner(NOW + 2 * H, NOW + H, NOW));
        assertEquals(NOW + H, Planned.sooner(NOW + H, NOW + 2 * H, NOW));
        assertEquals("one that never began", NOW + H, Planned.sooner(NOW - 5 * H, NOW + H, NOW));
        assertEquals("nor does it come first", NOW + H, Planned.sooner(NOW + H, NOW - 5 * H, NOW));
        assertEquals("dated years ahead", 0, Planned.sooner(0, NOW + 4000 * DAY, NOW));
        assertTrue("a little late", Planned.coming(NOW - 10 * MIN, NOW));
        assertFalse("no longer expected", Planned.coming(NOW - 40 * MIN, NOW));
        assertFalse("nothing planned", Planned.coming(0, NOW));
    }

    @Test
    public void aLiveCheckUpdatesWhatIsPlanned() {
        Map<String, Planned.Plan> before = new HashMap<>();
        before.put("youtube:kept", plan(NOW + H, 0));
        before.put("youtube:gone", plan(NOW + H, 0));
        before.put("youtube:off", plan(NOW + H, 0));
        before.put("youtube:begun", plan(NOW + 5 * MIN, 0));
        before.put("youtube:later", plan(NOW + DAY, 0));
        before.put("twitch:t", plan(NOW + H, NOW - MIN));
        Map<String, Channel> got = checked(channel(Service.YOUTUBE, "off", false, 0), channel(Service.YOUTUBE, "new", false, NOW + 3 * H),
                channel(Service.YOUTUBE, "begun", true, 0), channel(Service.YOUTUBE, "later", true, -1), channel(Service.TWITCH, "t", false, -1));
        Map<String, Planned.Plan> after = Planned.after(before, got,
                set("youtube:kept", "youtube:off", "youtube:new", "youtube:begun", "youtube:later", "twitch:t"), null, NOW);
        assertEquals("no answer this time", NOW + H, at(after, "youtube:kept"));
        assertFalse("unfollowed", after.containsKey("youtube:gone"));
        assertEquals("called off", 0, at(after, "youtube:off"));
        assertEquals(NOW + 3 * H, at(after, "youtube:new"));
        assertEquals("it began, a little early", NOW + 5 * MIN, after.get("youtube:begun").begun);
        assertEquals("tomorrow's hasn't", 0, after.get("youtube:later").begun);
        assertEquals("live now, with another one planned", NOW + DAY, at(after, "youtube:later"));
        assertEquals("Twitch's live check doesn't say", NOW + H, at(after, "twitch:t"));
        assertTrue("a check of YouTube alone leaves Twitch's", Planned.after(before, new HashMap<>(), set(), Service.YOUTUBE, NOW).containsKey("twitch:t"));
    }

    /** Home's checks also cover recently watched channels, other screens' don't: their schedules aren't fetched again for that. */
    @Test
    public void aScheduleJustAskedForIsKeptWhenAnotherCheckLeavesItOut() {
        Map<String, Planned.Plan> before = new HashMap<>();
        before.put("twitch:recent", plan(NOW + H, NOW - 10 * MIN));
        before.put("twitch:old", plan(NOW + H, NOW - 2 * H));
        Map<String, Planned.Plan> after = Planned.after(before, new HashMap<>(), set(), null, NOW);
        assertTrue(after.containsKey("twitch:recent"));
        assertFalse("due again anyway", after.containsKey("twitch:old"));
    }

    /** Planned for 9:00 without an end: over at 10:00, and live again at 14:00 isn't that stream. */
    @Test
    public void aLaterStreamIsntTheOnePlannedEarlier() {
        android.content.Context was = Provider.app;
        try {
            Provider.app = new FakePrefs.App();
            long now = System.currentTimeMillis(), at = now - 5 * H;
            Map<String, Planned.Plan> kept = new HashMap<>();
            kept.put("twitch:a", new Planned.Plan(java.util.Collections.singletonList(new Planned.Stream(at, 0, "", "", "")), now, at));
            Provider.app.getSharedPreferences("planned", 0).edit().putString("plans", Planned.toJson(kept)).apply();
            Planned.reload();
            Channel c = channel(Service.TWITCH, "a", true, -1);
            c.liveStartedAt = at + 10 * MIN;
            assertEquals("still on, hours later", at, Planned.on(c));
            assertEquals(1, Planned.streams(c, now).size());
            c.liveStartedAt = now - MIN;
            assertEquals(0, Planned.on(c));
            assertTrue(Planned.streams(c, now).isEmpty());
        } finally {
            Provider.app = was;
            Planned.reload();
        }
    }

    /**
     * A check read back after a restart has no plans with it: a YouTube channel that's live with something else hasn't
     * begun the one planned in 20 minutes. Where schedules are asked for on their own, no plans is all a check ever says.
     */
    @Test
    public void aSavedCheckDoesntBeginAPlannedStream() {
        Map<String, Planned.Plan> before = new HashMap<>();
        before.put("youtube:a", plan(NOW + 20 * MIN, 0));
        before.put("kick:b", plan(NOW + 20 * MIN, NOW - MIN));
        Map<String, Planned.Plan> after = Planned.after(before, checked(channel(Service.YOUTUBE, "a", true, -1), channel(Service.KICK, "b", true, -1)),
                set("youtube:a", "kick:b"), null, NOW);
        assertEquals(0, after.get("youtube:a").begun);
        assertEquals("still planned", NOW + 20 * MIN, at(after, "youtube:a"));
        assertEquals(NOW + 20 * MIN, after.get("kick:b").begun);
    }

    /** A service that gives an end but no start: not a stream from 1970 that's on now. */
    @Test
    public void aStreamWithoutAStartIsntListed() {
        assertFalse(new Planned.Stream(0, NOW + H, "Demo", "", "").current(NOW));
        assertTrue(new Planned.Stream(NOW - H, NOW + H, "Demo", "", "").current(NOW));
        assertTrue(Planned.tidy(Arrays.asList(new Planned.Stream(0, NOW + H, "Demo", "", "")), NOW, 0).isEmpty());
    }

    /** One Odysee channel may fill a whole answer: the next ones are read too, and no more once an answer isn't full. */
    @Test
    public void aBusyOdyseeChannelDoesntHideTheOthers() throws Exception {
        OdyseeProvider p = new OdyseeProvider();
        List<Integer> pages = new ArrayList<>();
        long soon = System.currentTimeMillis() + H;
        p.web = new OdyseeProvider.Web() {
            @Override public JSONObject post(String url, JSONObject body) throws IOException {
                try {
                    int page = body.getJSONObject("params").getInt("page");
                    pages.add(page);
                    JSONArray items = new JSONArray();
                    for (int i = 0; i < (page == 1 ? 50 : 1); i++)
                        items.put(new JSONObject().put("claim_id", page + "-" + i).put("signing_channel", new JSONObject().put("claim_id", page == 1 ? "busy" : "quiet"))
                                .put("value", new JSONObject().put("title", "Demo").put("release_time", String.valueOf(soon / 1000 + i * 60))));
                    return new JSONObject().put("result", new JSONObject().put("items", items));
                } catch (org.json.JSONException e) {
                    throw new IOException(e);
                }
            }

            @Override public Object get(String url) {
                throw new AssertionError(url);
            }
        };
        Map<String, List<Planned.Stream>> got = p.schedules(Arrays.asList(follow(Service.ODYSEE, "busy"), follow(Service.ODYSEE, "quiet")));
        assertEquals(50, got.get("busy").size());
        assertEquals(1, got.get("quiet").size());
        assertEquals(Arrays.asList(1, 2), pages);
    }

    /** Refresh while some schedules are being asked for isn't forgotten: the next check asks for them all. */
    @Test
    public void refreshIsntLostWhileAsking() throws Exception {
        String m = Sources.method(Sources.main("Planned"), "static void askDue(");
        assertTrue(m.indexOf("if (asking) return;") > 0);
        assertTrue(m.indexOf("if (asking) return;") < m.indexOf("askAll = false;"));
    }

    @Test
    public void schedulesAreAskedForOnceAnHour() {
        assertTrue("never asked", Planned.due(null, NOW));
        assertFalse(Planned.due(plan(0, NOW - 59 * MIN), NOW));
        assertTrue(Planned.due(plan(0, NOW - 60 * MIN), NOW));
        assertTrue("the TV's clock went back", Planned.due(plan(0, NOW + DAY), NOW));
        assertTrue("that stream is over: the next one", Planned.due(plan(NOW - 31 * MIN, NOW - 40 * MIN), NOW));
        assertFalse("asked since", Planned.due(plan(NOW - 31 * MIN, NOW - MIN / 2), NOW));
        List<Store.Followed> asked = Arrays.asList(follow(Service.TWITCH, "a"), follow(Service.TWITCH, "b"), follow(Service.TWITCH, "c"));
        Map<String, Planned.Plan> before = Collections.singletonMap("twitch:b", plan(NOW + H, NOW - 2 * H));
        Map<String, List<Planned.Stream>> got = new HashMap<>();
        got.put("a", streams(NOW + 2 * H));
        got.put("c", streams());
        Map<String, Planned.Plan> after = Planned.answered(before, asked, got, new HashMap<>(), NOW);
        assertEquals(NOW + 2 * H, at(after, "twitch:a"));
        assertEquals("its request failed: as it was", NOW + H, at(after, "twitch:b"));
        assertFalse(Planned.due(after.get("twitch:a"), NOW + 11 * MIN));
        assertFalse(Planned.due(after.get("twitch:c"), NOW + 11 * MIN));
        assertFalse("not at every check", Planned.due(after.get("twitch:b"), NOW + 5 * MIN));
        assertTrue("but sooner than the others", Planned.due(after.get("twitch:b"), NOW + 11 * MIN));
    }

    @Test
    public void keptBetweenLaunches() {
        android.content.Context appBefore = Provider.app;
        Provider was = Provider.all.put(Service.YOUTUBE, new YouTubeProvider());
        try {
            FakePrefs.App app = new FakePrefs.App();
            Provider.app = app;
            Planned.reload();
            long soon = System.currentTimeMillis() + H;
            Map<Service, List<Store.Followed>> by = Collections.singletonMap(Service.YOUTUBE, Collections.singletonList(follow(Service.YOUTUBE, "UCa")));
            Planned.checked(checked(channel(Service.YOUTUBE, "UCa", false, soon)), by, null);
            FakePrefs file = app.file("planned");
            int writes = file.writes, changes = Planned.changes();
            assertTrue(writes > 0);
            Planned.reload(); // the next launch
            assertEquals(soon, Planned.next(channel(Service.YOUTUBE, "UCa", false, -1)));
            assertEquals("not while it's live", 0, Planned.next(channel(Service.YOUTUBE, "UCa", true, -1)));
            assertEquals("offline: the same", soon, Planned.nextAfterNow(channel(Service.YOUTUBE, "UCa", false, -1)));
            assertEquals(0, Planned.next(channel(Service.YOUTUBE, "UCb", false, -1)));
            Planned.checked(checked(channel(Service.YOUTUBE, "UCa", false, soon)), by, null);
            assertEquals("nothing new: nothing saved", writes, file.writes);
            assertEquals("and no screen reads its rows again", changes, Planned.changes());
            Planned.checked(checked(channel(Service.YOUTUBE, "UCa", false, soon + H)), by, null);
            assertEquals("moved an hour: they do", changes + 1, Planned.changes());
            Channel named = channel(Service.YOUTUBE, "UCa", false, -1);
            named.planned = Arrays.asList(new Planned.Stream(soon + DAY, soon + DAY + H, "Second", "Music", "https://example.com/2.jpg"), new Planned.Stream(soon + H, 0, "First", "", ""));
            Planned.checked(checked(named), by, null);
            Planned.reload();
            List<Planned.Stream> kept = Planned.streams(channel(Service.YOUTUBE, "UCa", false, -1), System.currentTimeMillis());
            assertEquals("every stream, with all that's known of it", Arrays.asList(named.planned.get(1), named.planned.get(0)), kept);
            // It goes live for the first one. YouTube lists it as live then, no longer as planned.
            long first = System.currentTimeMillis() + MIN;
            named.planned = streams(first, first + DAY);
            Planned.checked(checked(named), by, null);
            Channel live = channel(Service.YOUTUBE, "UCa", true, first + DAY);
            Planned.checked(checked(live), by, null);
            assertEquals("on now: the Guide still lists it", Arrays.asList(first, first + DAY), times(Planned.streams(live, System.currentTimeMillis())));
            assertEquals(first, Planned.on(live));
            assertEquals("the channel page says when it is on after this one", first + DAY, Planned.nextAfterNow(live));
            Planned.checked(checked(live), by, null);
            assertEquals("two hours on, with no end given", Arrays.asList(first, first + DAY), times(Planned.streams(live, first + 2 * H)));
            assertEquals("not half a day on", Collections.singletonList(first + DAY), times(Planned.streams(live, first + 13 * H)));
            // It ends early: not expected again, though the second one is.
            assertEquals(Collections.singletonList(first + DAY), times(Planned.streams(channel(Service.YOUTUBE, "UCa", false, -1), System.currentTimeMillis())));
            named.planned = streams(first + DAY);
            Planned.checked(checked(named), by, null);
            assertEquals("not live", 0, Planned.on(named));
            Planned.reload();
            assertEquals(Collections.singletonList(first + DAY), times(Planned.streams(channel(Service.YOUTUBE, "UCa", false, -1), System.currentTimeMillis())));
            assertEquals(first + DAY, Planned.next(channel(Service.YOUTUBE, "UCa", false, -1)));
        } finally {
            if (was == null) Provider.all.remove(Service.YOUTUBE);
            else Provider.all.put(Service.YOUTUBE, was);
            Provider.app = appBefore;
            Planned.reload();
        }
    }

    /** From a channel's real "streams" page, 2026-12-19. */
    @Test
    public void youTubeSaysWhenAPlannedStreamBegins() throws Exception {
        assertEquals(1_797_699_600_000L, YouTubeWeb.startOf(new JSONObject("{\"videoId\":\"demo\",\"upcomingEventData\":{\"startTime\":\"1797699600\",\"isReminderSet\":false}}")));
        assertEquals(0, YouTubeWeb.startOf(new JSONObject("{\"videoId\":\"demo\"}")));
        assertTrue(Sources.method(Sources.main("YouTubeWeb"), "    static Page channelPage(String id, String h)")
                .contains("if (\"UPCOMING\".equals(style) && startOf(v) > 0) c.planned.add(new Planned.Stream(startOf(v), 0, text(v.optJSONObject(\"headline\")), "));
    }

    @Test
    public void youTubesLiveCheckPassesItOn() throws Exception {
        YouTubeProvider p = new YouTubeProvider();
        p.web = new YouTubeProvider.Web() {
            @Override
            public boolean hasStream(String id) {
                return id.equals("UCplanned");
            }

            @Override
            public YouTubeWeb.Page channel(String id, String tab) {
                YouTubeWeb.Page page = new YouTubeWeb.Page();
                page.channel = PlannedTest.channel(Service.YOUTUBE, id, false, NOW);
                return page;
            }
        };
        Map<String, Channel> got = new HashMap<>();
        for (Channel c : p.refresh(Arrays.asList(follow(Service.YOUTUBE, "UCplanned"), follow(Service.YOUTUBE, "UCnothing")))) got.put(c.id, c);
        assertEquals(Collections.singletonList(NOW), times(got.get("UCplanned").planned));
        assertEquals("looked at: nothing planned", streams(), got.get("UCnothing").planned);
    }

    /** Fields as on real pages, 2026-12-19: status 1 is planned, 2 live, 0 over. */
    @Test
    public void rumbleSaysWhenAPlannedStreamBegins() throws Exception {
        assertEquals(NOW, RumbleProvider.plannedAt(new JSONObject("{\"live\":false,\"live_placeholder\":true,\"live_datetime\":\"2027-01-15T08:00:00Z\",\"livestream_status\":1}")));
        assertEquals("live", 0, RumbleProvider.plannedAt(new JSONObject("{\"live\":true,\"live_datetime\":\"2027-01-15T08:00:00Z\",\"livestream_status\":2}")));
        assertEquals("over", 0, RumbleProvider.plannedAt(new JSONObject("{\"live\":false,\"live_datetime\":\"2027-01-15T08:00:00Z\",\"livestream_status\":0}")));
        String soon = java.time.Instant.ofEpochMilli(System.currentTimeMillis() / 1000 * 1000 + H).toString();
        RumbleProvider p = new RumbleProvider();
        p.pages = path -> "<script type=\"application/json\">{\"items\":[{\"live\":false,\"live_datetime\":\"" + soon
                + "\",\"livestream_status\":1,\"title\":\"Demo talk\",\"thumb\":\"https://example.com/t.jpg\",\"by\":{\"name\":\"Demo\"}}]}</script>";
        assertEquals(Collections.singletonList(new Planned.Stream(java.time.Instant.parse(soon).toEpochMilli(), 0, "Demo talk", "", "https://example.com/t.jpg")),
                p.channel("c/Demo").planned);
    }

    @Test
    public void twitchLeavesOutCancelledStreamsAndTimeAway() throws Exception {
        String seg = "{\"start_time\":\"2027-01-15T07:00:00Z\",\"canceled_until\":null},"
                + "{\"start_time\":\"2027-01-16T08:00:00Z\",\"canceled_until\":\"2027-01-16T12:00:00Z\"},"
                + "{\"start_time\":\"2027-01-17T08:00:00Z\",\"end_time\":\"2027-01-17T10:00:00Z\",\"title\":\"Demo run\",\"category\":{\"id\":\"1\",\"name\":\"Retro\"},\"canceled_until\":null},"
                + "{\"start_time\":\"2027-01-20T08:00:00Z\",\"end_time\":null,\"title\":\"\",\"category\":null,\"canceled_until\":null}";
        List<Planned.Stream> got = TwitchProvider.planned(new JSONObject("{\"data\":{\"segments\":[" + seg + "],\"vacation\":null}}"));
        assertEquals("not the cancelled one", Arrays.asList(NOW - H, NOW + 2 * DAY, NOW + 5 * DAY), times(got));
        assertEquals(new Planned.Stream(NOW + 2 * DAY, NOW + 2 * DAY + 2 * H, "Demo run", "Retro", ""), got.get(1));
        assertEquals("neither end, title nor category given", new Planned.Stream(NOW + 5 * DAY, 0, "", "", ""), got.get(2));
        assertEquals("away until the 19th", Arrays.asList(NOW - H, NOW + 5 * DAY), times(TwitchProvider.planned(new JSONObject("{\"data\":{\"segments\":[" + seg
                + "],\"vacation\":{\"start_time\":\"2027-01-16T00:00:00Z\",\"end_time\":\"2027-01-19T00:00:00Z\"}}}"))));
        assertEquals(streams(), TwitchProvider.planned(new JSONObject("{\"data\":{\"segments\":null,\"vacation\":null}}")));
    }

    /** As Kick's calendar answered, 2026-12-20: an event that's on comes first; a repeated one keeps its first date beside its next. */
    @Test
    public void kicksCalendarGivesEveryStream() throws Exception {
        assertEquals(Arrays.asList(new Planned.Stream(NOW - H, NOW + H, "Demo talk", "Just Chatting", ""), new Planned.Stream(NOW + DAY, 0, "", "", "")),
                KickProvider.planned(new JSONObject("{\"data\":{\"events\":["
                + "{\"event_type\":\"RECURRING\",\"event_utc_start_datetime\":\"2027-01-15T06:00:00Z\",\"utc_start_datetime\":\"2027-01-15T07:00:00Z\","
                + "\"utc_end_datetime\":\"2027-01-15T09:00:00Z\",\"title\":\"Demo talk\",\"category\":{\"id\":15,\"name\":\"Just Chatting\"}},"
                + "{\"event_type\":\"RECURRING\",\"event_utc_start_datetime\":\"2027-01-09T08:00:00Z\",\"utc_start_datetime\":\"2027-01-16T08:00:00Z\"}]},\"message\":\"success\"}")));
        assertEquals(streams(), KickProvider.planned(new JSONObject("{\"data\":{\"events\":[]},\"message\":\"success\"}")));
    }

    @Test
    public void whatIsKeptIsInOrderAndNotOver() {
        Planned.Stream on = new Planned.Stream(NOW - 5 * H, NOW + H, "On now", "", ""), over = new Planned.Stream(NOW - 5 * H - 1, NOW, "Over", "", "");
        List<Planned.Stream> got = new ArrayList<>(streams(NOW + DAY, NOW + H, NOW + H, NOW - H));
        got.add(on);
        got.add(over);
        assertEquals("one for each time; the one that never began is gone", Arrays.asList(NOW - 5 * H, NOW + H, NOW + DAY), times(Planned.tidy(got, NOW, 0)));
        List<Planned.Stream> daily = new ArrayList<>();
        for (int i = 60; i > 0; i--) daily.addAll(streams(NOW + i * DAY));
        List<Long> kept = times(Planned.tidy(daily, NOW, 0));
        assertEquals(20, kept.size());
        assertEquals("the soonest of them", Long.valueOf(NOW + 20 * DAY), kept.get(19));
        assertEquals("an end before the start is no end", 0, new Planned.Stream(NOW, NOW - H, "", "", "").end);
    }

    /** A stream that runs over isn't the next one begun early: that one stays planned when it ends. */
    @Test
    public void aStreamRunningOverLeavesTheNextOnePlanned() {
        Map<String, Planned.Plan> before = new HashMap<>();
        before.put("twitch:a", new Planned.Plan(streams(NOW + 20 * MIN), NOW - MIN, NOW - 2 * H));
        before.put("youtube:b", new Planned.Plan(streams(NOW + 20 * MIN), 0, 0));
        Channel over = channel(Service.TWITCH, "a", true, -1), other = channel(Service.YOUTUBE, "b", true, NOW + 20 * MIN);
        over.liveStartedAt = NOW - 2 * H;
        Map<String, Planned.Plan> after = Planned.after(before, checked(over, other), set("twitch:a", "youtube:b"), null, NOW);
        assertEquals(NOW - 2 * H, after.get("twitch:a").begun);
        assertEquals("live with something else: YouTube still lists this one as planned", 0, after.get("youtube:b").begun);
        over.liveStartedAt = NOW - MIN;
        assertEquals("went live for it", NOW + 20 * MIN, Planned.after(before, checked(over), set("twitch:a"), Service.TWITCH, NOW).get("twitch:a").begun);
    }

    /** Twitch may give no end: once begun, the hourly schedule doesn't take the stream that's on out of the Guide. */
    @Test
    public void theOneThatsOnStaysListedWhenItsScheduleIsAskedForAgain() {
        Map<String, Planned.Plan> before = Collections.singletonMap("twitch:a", new Planned.Plan(streams(NOW - 2 * H), NOW - H, NOW - 2 * H));
        Map<String, Planned.Plan> after = Planned.answered(before, Collections.singletonList(follow(Service.TWITCH, "a")),
                Collections.singletonMap("a", streams(NOW + DAY)), new HashMap<>(), NOW);
        assertEquals(Arrays.asList(NOW - 2 * H, NOW + DAY), times(after.get("twitch:a").streams));
    }

    @Test
    public void theOneThatsOn() {
        assertEquals("begun a little early", NOW + 20 * MIN, Planned.begun(streams(NOW + 20 * MIN, NOW + DAY), NOW - MIN, NOW));
        assertEquals("not known since when", NOW + 20 * MIN, Planned.begun(streams(NOW + 20 * MIN, NOW + DAY), 0, NOW));
        assertEquals("live for two hours: the one before runs over", 0, Planned.begun(streams(NOW + 20 * MIN, NOW + DAY), NOW - 2 * H, NOW));
        assertEquals("its time has come", NOW - MIN, Planned.begun(streams(NOW - MIN, NOW + DAY), NOW - 2 * H, NOW));
        assertEquals("live, but not for the one planned later", 0, Planned.begun(streams(NOW + 2 * H), NOW, NOW));
        List<Planned.Stream> two = Arrays.asList(new Planned.Stream(NOW - 2 * H, NOW + 10 * MIN, "First", "", ""), new Planned.Stream(NOW + 10 * MIN, NOW + 3 * H, "Second", "", ""));
        assertEquals("still the first", NOW - 2 * H, Planned.begun(two, NOW - 2 * H, NOW));
        assertEquals("then the second", NOW + 10 * MIN, Planned.begun(two, NOW - 2 * H, NOW + 11 * MIN));
        assertEquals(0, Planned.begun(streams(), NOW, NOW));
    }

    @Test
    public void odyseeAnswersForAllAtOnce() throws Exception {
        long soon = System.currentTimeMillis() / 1000 + 3600;
        JSONObject[] sent = {null};
        OdyseeProvider p = new OdyseeProvider();
        p.web = new OdyseeProvider.Web() {
            @Override
            public JSONObject post(String url, JSONObject body) throws IOException {
                sent[0] = body;
                try {
                    JSONArray items = new JSONArray();
                    Object[][] claims = {{"hidden", soon - 60, "c:unlisted"}, {"a", soon, "music"}, {"a", soon + 60, "music"}, {"far", soon + 4000 * 86_400L, "x"}};
                    for (Object[] c : claims)
                        items.put(new JSONObject().put("signing_channel", new JSONObject().put("claim_id", c[0]))
                                .put("value", new JSONObject().put("title", "Demo " + c[0]).put("thumbnail", new JSONObject().put("url", "https://example.com/a.jpg")).put("release_time", String.valueOf(c[1])).put("tags", new JSONArray().put(c[2]))));
                    return new JSONObject().put("result", new JSONObject().put("items", items));
                } catch (org.json.JSONException e) {
                    throw new IOException(e);
                }
            }

            @Override
            public Object get(String url) {
                return null;
            }
        };
        Map<String, List<Planned.Stream>> got = p.schedules(Arrays.asList(follow(Service.ODYSEE, "a"), follow(Service.ODYSEE, "hidden"), follow(Service.ODYSEE, "far"), follow(Service.ODYSEE, "none")));
        assertEquals(Arrays.asList(soon * 1000, (soon + 60) * 1000), times(got.get("a")));
        assertEquals("Demo a", got.get("a").get(0).title);
        assertTrue(got.get("a").get(0).picture.endsWith("https://example.com/a.jpg"));
        assertEquals(streams(), got.get("hidden"));
        assertEquals("dated years ahead", streams(), Planned.tidy(got.get("far"), System.currentTimeMillis(), 0));
        assertEquals("looked at: nothing planned", streams(), got.get("none"));
        JSONObject asked = sent[0].getJSONObject("params");
        assertEquals(4, asked.getJSONArray("channel_ids").length());
        assertEquals("one that's up to half an hour late counts too", soon - 3600 - 1800, Long.parseLong(asked.getString("release_time").substring(1)), 5);
    }

    @Test
    public void onlyServicesWithTheirOwnScheduleAreAsked() {
        Set<Service> own = new HashSet<>();
        for (Provider p : new Provider[]{new KickProvider(), new TwitchProvider(), new YouTubeProvider(), new RumbleProvider(), new OdyseeProvider(),
                new BitChuteProvider(), new VaughnProvider()}) if (p.hasSchedules()) own.add(p.service());
        assertEquals(new HashSet<>(Arrays.asList(Service.KICK, Service.TWITCH, Service.ODYSEE)), own);
    }

    @Test
    public void daysAreTheCalendars() {
        java.util.TimeZone before = java.util.TimeZone.getDefault();
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/New_York")); // NOW is 3:00 there
            assertEquals(0, Ui.days(NOW, NOW + 20 * H));
            assertEquals("22 hours on, but tomorrow", 1, Ui.days(NOW, NOW + 22 * H));
            assertEquals("yesterday, 4 hours ago", 1, Ui.days(NOW - 4 * H, NOW));
            assertEquals(-1, Ui.days(NOW, NOW - 4 * H));
            long march13 = java.time.Instant.parse("2027-03-13T17:00:00Z").toEpochMilli(); // the clocks go forward on the 14th
            assertEquals(2, Ui.days(march13, march13 + 2 * DAY));
        } finally {
            java.util.TimeZone.setDefault(before);
        }
    }

    @Test
    public void aPlanAWeekOnSaysItsDate() {
        assertEquals("EEE", Ui.plannedDay(6));
        assertEquals("the same weekday next week needs its date", "MMMd", Ui.plannedDay(7));
    }

    /** Where a live channel says LIVE, on every row that does (a tile says none); drawn again when it changes. */
    @Test
    public void itStandsWhereLiveWould() throws Exception {
        String ui = Sources.main("Ui");
        String card = Sources.method(ui, "    static LinearLayout channelCard(Context c, ImageLoader images, Channel ch, String status, Store store)");
        // Tiles say no time (owner, 2026-12-26: off Following and Recently watched, and "any other tiles that have it"): Home's and Search's.
        String tile = Sources.method(Sources.main("MainActivity"), "    private Tile channelTileOf(Channel c, String status, Runnable hold)");
        String found = Sources.method(Sources.main("SearchActivity"), "    private void showChannels(String q, List<Channel> res, String title)");
        for (String drawn : new String[]{card, tile, found}) {
            assertFalse(drawn.toLowerCase(java.util.Locale.ROOT).contains("planned"));
            assertFalse("nor by another name", drawn.contains("Ui.offline(") || drawn.contains("PLANNED_HERE"));
        }
        assertTrue("the tile's last line is the status it was given", card.contains("pictureCard(c, avatarView(c, images, ch.name, ch.avatar, 80, ch.live), ch.service, ch.name, ch.live, status)"));
        assertTrue(tile.contains("Ui.channelCard(this, images, c, status, store)") && found.contains("Ui.channelCard(this, images, c, st, store)"));
        for (String screen : new String[]{"GroupActivity", "LiveBar"}) assertTrue(screen, Sources.main(screen).contains("Ui.offline(c)"));
        ScreensTest.inOrder(Sources.method(Sources.main("ChannelActivity"), "    void fillHeader()"), "String next = nextStream(c);", "if (!next.isEmpty()) top.addView(fact(\"Next stream\", next)");
        assertTrue("in words, which change at midnight, not the time alone", Sources.method(Sources.main("ChannelActivity"), "    private static String nextStream(Channel c)").contains("Ui.plannedAt(at)"));
        assertTrue(Sources.method(Sources.main("ChannelActivity"), "    private List<Object> headerFrom()").contains("nextStream(c)"));
        assertTrue(Sources.method(Sources.main("GroupActivity"), "    private String shownFrom()").contains("Planned.changes()"));
        String groups = Sources.main("GroupActivity");
        assertTrue("the row and the pane: a planned time stands without the last stream's day", Sources.method(groups, "    static String infoLine(").contains("Planned.next(c) > 0 ? Ui.offline(c)"));
        assertTrue("and the row without its title", Sources.method(groups, "    static String rowLine(").contains("Planned.next(c) > 0 ? null : lastTitle(last, known)"));
        assertTrue("1.5.7 kept one time without a title: asked for again", Planned.fromJson("{\"kick:a\":[" + NOW + "," + NOW + "]}").isEmpty());
        assertNull("a saved answer isn't the live check's", Planned.fromJson("not json").get("x"));
    }

    /** A channel already live when its schedule first comes in is on with the stream planned for about now, without waiting for the next check. */
    @Test
    public void aScheduleThatComesInFindsWhatsOn() {
        List<Planned.Stream> week = Arrays.asList(new Planned.Stream(NOW - 100 * MIN, NOW + 60 * MIN, "", "", ""), new Planned.Stream(NOW + 300 * MIN, 0, "", "", ""));
        List<Store.Followed> asked = Arrays.asList(follow(Service.KICK, "a"), follow(Service.KICK, "b"), follow(Service.KICK, "c"));
        Map<String, List<Planned.Stream>> got = new HashMap<>();
        for (String id : new String[]{"a", "b", "c"}) got.put(id, week);
        Channel live = channel(Service.KICK, "a", true, -1), off = channel(Service.KICK, "b", false, -1);
        live.liveStartedAt = NOW - 60 * MIN; // later than planned, as many are
        Map<String, Planned.Plan> after = Planned.answered(new HashMap<>(), asked, got, checked(live, off), NOW);
        assertEquals(NOW - 100 * MIN, after.get("kick:a").begun);
        assertEquals("not live", 0, after.get("kick:b").begun);
        assertEquals("not in the check", 0, after.get("kick:c").begun);
        assertEquals(2, after.get("kick:a").streams.size());
    }

    /**
     * Home checks who you follow and the channels watched lately; the pop-ups then use that saved check for the ones
     * you follow alone. That is no news about the others: their plans stay, and nothing is saved or drawn again.
     */
    @Test(timeout = 20_000)
    public void aSavedCheckForFewerChannelsLeavesTheOthersPlans() throws Exception {
        android.content.Context appBefore = Provider.app;
        long soon = System.currentTimeMillis() + H;
        boolean[] schedules = {false};
        List<String> asked = Collections.synchronizedList(new ArrayList<>());
        Provider was = Provider.all.put(Service.KICK, new KickProvider() {
            @Override boolean hasSchedules() {
                return schedules[0]; // false: as on YouTube, where the plans come with the live check
            }

            @Override Map<String, List<Planned.Stream>> schedules(List<Store.Followed> list) {
                for (Store.Followed f : list) asked.add(f.id);
                return new HashMap<>();
            }
        });
        try {
            FakePrefs.App app = new FakePrefs.App();
            Provider.app = app;
            Planned.reload();
            LiveState.reload();
            Store.Followed followed = follow(Service.KICK, "followed"), recent = follow(Service.KICK, "recent");
            LiveState.Source kick = (s, list) -> {
                List<Channel> out = new ArrayList<>();
                for (Store.Followed f : list) out.add(channel(s, f.id, false, soon));
                return out;
            };
            Map<Service, List<Store.Followed>> both = Collections.singletonMap(Service.KICK, Arrays.asList(followed, recent)),
                    one = Collections.singletonMap(Service.KICK, Collections.singletonList(followed));
            LiveState.plans(LiveState.check(both.get(Service.KICK), null, 0, 0, null, kick, s -> true), both, null);
            int writes = app.file("planned").writes, changes = Planned.changes();
            assertEquals(soon, Planned.next(channel(Service.KICK, "recent", false, -1)));

            assertTrue(LiveState.check(Collections.singletonList(followed), null, H, 0, null).saved);
            assertEquals("still planned", soon, Planned.next(channel(Service.KICK, "recent", false, -1)));
            assertEquals("nothing saved", writes, app.file("planned").writes);
            assertEquals("no screen reads its rows again", changes, Planned.changes());

            schedules[0] = true; // asked for on their own: a saved check still asks for those that are due
            LiveState.check(Collections.singletonList(followed), null, H, 0, null);
            java.util.concurrent.CountDownLatch over = new java.util.concurrent.CountDownLatch(1);
            Planned.whenAsked(over::countDown);
            over.await();
            assertEquals(Collections.singletonList("followed"), asked);

            schedules[0] = false; // unfollowed and no longer watched lately: the next check of its own drops it
            LiveState.plans(LiveState.check(one.get(Service.KICK), null, 0, 0, null, kick, s -> true), one, null);
            assertEquals(0, Planned.next(channel(Service.KICK, "recent", false, -1)));
            assertTrue(Sources.main("LiveState").contains("if (!r.interrupted && r.answered) plans(r, byService(channels, only, Provider::usable), only);"));
        } finally {
            if (was == null) Provider.all.remove(Service.KICK);
            else Provider.all.put(Service.KICK, was);
            Provider.app = appBefore;
            Planned.reload();
            LiveState.reload();
            Store.invalidateCaches();
        }
    }
}

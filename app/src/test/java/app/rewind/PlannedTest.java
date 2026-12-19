package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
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
        c.nextLiveAt = next;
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

    private static long at(Map<String, Planned.Plan> m, String key) {
        return m.get(key) == null ? 0 : m.get(key).at;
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
        before.put("youtube:kept", new Planned.Plan(NOW + H, 0));
        before.put("youtube:gone", new Planned.Plan(NOW + H, 0));
        before.put("youtube:off", new Planned.Plan(NOW + H, 0));
        before.put("youtube:begun", new Planned.Plan(NOW + 5 * MIN, 0));
        before.put("youtube:later", new Planned.Plan(NOW + DAY, 0));
        before.put("twitch:t", new Planned.Plan(NOW + H, NOW - MIN));
        Map<String, Channel> got = checked(channel(Service.YOUTUBE, "off", false, 0), channel(Service.YOUTUBE, "new", false, NOW + 3 * H),
                channel(Service.YOUTUBE, "begun", true, -1), channel(Service.YOUTUBE, "later", true, -1), channel(Service.TWITCH, "t", false, -1));
        Map<String, Planned.Plan> after = Planned.after(before, got,
                set("youtube:kept", "youtube:off", "youtube:new", "youtube:begun", "youtube:later", "twitch:t"), null, NOW);
        assertEquals("no answer this time", NOW + H, at(after, "youtube:kept"));
        assertFalse("unfollowed", after.containsKey("youtube:gone"));
        assertEquals("called off", 0, at(after, "youtube:off"));
        assertEquals(NOW + 3 * H, at(after, "youtube:new"));
        assertEquals("it began, a little early", 0, at(after, "youtube:begun"));
        assertEquals("live now, with another one planned", NOW + DAY, at(after, "youtube:later"));
        assertEquals("Twitch's live check doesn't say", NOW + H, at(after, "twitch:t"));
        assertTrue("a check of YouTube alone leaves Twitch's", Planned.after(before, new HashMap<>(), set(), Service.YOUTUBE, NOW).containsKey("twitch:t"));
    }

    @Test
    public void schedulesAreAskedForOnceAnHour() {
        assertTrue("never asked", Planned.due(null, NOW));
        assertFalse(Planned.due(new Planned.Plan(0, NOW - 59 * MIN), NOW));
        assertTrue(Planned.due(new Planned.Plan(0, NOW - 60 * MIN), NOW));
        assertTrue("the TV's clock went back", Planned.due(new Planned.Plan(0, NOW + DAY), NOW));
        assertTrue("that stream is over: the next one", Planned.due(new Planned.Plan(NOW - 31 * MIN, NOW - 40 * MIN), NOW));
        assertFalse("asked since", Planned.due(new Planned.Plan(NOW - 31 * MIN, NOW - MIN / 2), NOW));
        List<Store.Followed> asked = Arrays.asList(follow(Service.TWITCH, "a"), follow(Service.TWITCH, "b"), follow(Service.TWITCH, "c"));
        Map<String, Planned.Plan> before = Collections.singletonMap("twitch:b", new Planned.Plan(NOW + H, NOW - 2 * H));
        Map<String, Long> got = new HashMap<>();
        got.put("a", NOW + 2 * H);
        got.put("c", 0L);
        Map<String, Planned.Plan> after = Planned.answered(before, asked, got, NOW);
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
            assertEquals(0, Planned.next(channel(Service.YOUTUBE, "UCb", false, -1)));
            Planned.checked(checked(channel(Service.YOUTUBE, "UCa", false, soon)), by, null);
            assertEquals("nothing new: nothing saved", writes, file.writes);
            assertEquals("and no screen reads its rows again", changes, Planned.changes());
            Planned.checked(checked(channel(Service.YOUTUBE, "UCa", false, soon + H)), by, null);
            assertEquals("moved an hour: they do", changes + 1, Planned.changes());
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
        assertTrue(Sources.method(Sources.main("YouTubeWeb"), "    static Page channel(String id, String tab)")
                .contains("if (\"UPCOMING\".equals(style)) c.nextLiveAt = Planned.sooner(c.nextLiveAt, startOf(v), System.currentTimeMillis());"));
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
        assertEquals(NOW, got.get("UCplanned").nextLiveAt);
        assertEquals("looked at: nothing planned", 0, got.get("UCnothing").nextLiveAt);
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
                + "\",\"livestream_status\":1,\"by\":{\"name\":\"Demo\"}}]}</script>";
        assertEquals(java.time.Instant.parse(soon).toEpochMilli(), p.channel("c/Demo").nextLiveAt);
    }

    @Test
    public void twitchLeavesOutCancelledStreamsAndTimeAway() throws Exception {
        String seg = "{\"start_time\":\"2027-01-15T07:00:00Z\",\"canceled_until\":null},"
                + "{\"start_time\":\"2027-01-16T08:00:00Z\",\"canceled_until\":\"2027-01-16T12:00:00Z\"},"
                + "{\"start_time\":\"2027-01-17T08:00:00Z\",\"canceled_until\":null},{\"start_time\":\"2027-01-20T08:00:00Z\",\"canceled_until\":null}";
        assertEquals("neither the one on now nor the cancelled one", NOW + 2 * DAY,
                TwitchProvider.planned(new JSONObject("{\"data\":{\"segments\":[" + seg + "],\"vacation\":null}}"), NOW));
        assertEquals("away until the 19th", NOW + 5 * DAY, TwitchProvider.planned(new JSONObject("{\"data\":{\"segments\":[" + seg
                + "],\"vacation\":{\"start_time\":\"2027-01-16T00:00:00Z\",\"end_time\":\"2027-01-19T00:00:00Z\"}}}"), NOW));
        assertEquals("ten minutes late: still the one to expect", NOW - 10 * MIN, TwitchProvider.planned(new JSONObject(
                "{\"data\":{\"segments\":[{\"start_time\":\"2027-01-15T07:50:00Z\"},{\"start_time\":\"2027-01-16T08:00:00Z\"}]}}"), NOW));
        assertEquals(0, TwitchProvider.planned(new JSONObject("{\"data\":{\"segments\":null,\"vacation\":null}}"), NOW));
    }

    /** As Kick's calendar answered, 2026-12-19: an event that's on comes first; a repeated one keeps its first date beside its next. */
    @Test
    public void kicksCalendarGivesTheNextStart() throws Exception {
        assertEquals(NOW + DAY, KickProvider.planned(new JSONObject("{\"data\":{\"events\":["
                + "{\"event_type\":\"RECURRING\",\"event_utc_start_datetime\":\"2027-01-15T06:00:00Z\",\"utc_start_datetime\":\"2027-01-15T07:00:00Z\"},"
                + "{\"event_type\":\"RECURRING\",\"event_utc_start_datetime\":\"2027-01-09T08:00:00Z\",\"utc_start_datetime\":\"2027-01-16T08:00:00Z\"}]},\"message\":\"success\"}"), NOW));
        assertEquals("ten minutes late: still the one to expect", NOW - 10 * MIN, KickProvider.planned(new JSONObject("{\"data\":{\"events\":["
                + "{\"utc_start_datetime\":\"2027-01-15T07:50:00Z\"},{\"utc_start_datetime\":\"2027-01-16T08:00:00Z\"}]}}"), NOW));
        assertEquals(0, KickProvider.planned(new JSONObject("{\"data\":{\"events\":[]},\"message\":\"success\"}"), NOW));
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
                                .put("value", new JSONObject().put("release_time", String.valueOf(c[1])).put("tags", new JSONArray().put(c[2]))));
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
        Map<String, Long> got = p.schedules(Arrays.asList(follow(Service.ODYSEE, "a"), follow(Service.ODYSEE, "hidden"), follow(Service.ODYSEE, "far"), follow(Service.ODYSEE, "none")));
        assertEquals(Long.valueOf(soon * 1000), got.get("a"));
        assertEquals(Long.valueOf(0), got.get("hidden"));
        assertEquals(Long.valueOf(0), got.get("far"));
        assertEquals(Long.valueOf(0), got.get("none"));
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
    public void theTimeFitsItsTile() {
        assertEquals("fits already", 22f, Ui.fitted(22, 200, 220), 0);
        assertEquals("a tenth too wide", 20f, Ui.fitted(22, 242, 220), 0);
        assertEquals("still readable", 16.5f, Ui.fitted(22, 900, 220), 0);
        assertEquals("EEE", Ui.plannedDay(6));
        assertEquals("the same weekday next week needs its date", "MMMd", Ui.plannedDay(7));
    }

    /** Where a live channel says LIVE, on every tile and row that does; drawn again when it changes. */
    @Test
    public void itStandsWhereLiveWould() throws Exception {
        String ui = Sources.main("Ui");
        String card = Sources.method(ui, "    static LinearLayout channelCard(Context c, ImageLoader images, Channel ch, String status, Store store)");
        assertTrue(card.contains("String planned = planned(ch);") && card.contains("planned.isEmpty() ? status : planned"));
        assertTrue(Sources.method(Sources.main("MainActivity"), "    private void drawnFrom(List<Object> to, Channel c, String status)").contains("to.add(Ui.planned(c));"));
        for (String screen : new String[]{"GroupsActivity", "ChannelActivity", "LiveBar"}) assertTrue(screen, Sources.main(screen).contains("Ui.offline(c)"));
        assertTrue(Sources.method(Sources.main("ChannelActivity"), "    private List<Object> headerFrom()").contains("Ui.planned(c)"));
        assertTrue(Sources.method(Sources.main("GroupsActivity"), "    private String shownFrom()").contains("Planned.changes()"));
        String groups = Sources.main("GroupsActivity"), alone = "last == null || Planned.next(c) > 0 ? Ui.offline(c)";
        assertEquals("the row and the pane: a planned time stands without the last stream's title or day", 3, groups.split(java.util.regex.Pattern.quote(alone), -1).length);
        assertNull("a saved answer isn't the live check's", Planned.fromJson("not json").get("x"));
    }
}

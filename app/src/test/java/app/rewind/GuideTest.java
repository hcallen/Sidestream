package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The Guide: which planned streams it lists and in what order, where the keys go, and the reminders set in it. */
public class GuideTest {
    private static final long MIN = 60_000L, H = 60 * MIN, DAY = 24 * H;
    /** 2027-01-15 08:00 UTC, a Friday. */
    private static final long NOW = 1_800_000_000_000L;
    private final TimeZone zone = TimeZone.getDefault();
    private final Map<Channel, List<Planned.Stream>> planned = new HashMap<>();

    @Before
    public void utc() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @After
    public void zoneBack() {
        TimeZone.setDefault(zone);
    }

    private Channel channel(String name, boolean live, long... at) {
        Channel c = new Channel();
        c.id = c.name = name;
        c.live = live;
        List<Planned.Stream> streams = new ArrayList<>();
        for (long t : at) streams.add(new Planned.Stream(t, t + 2 * H, "Demo", "", ""));
        planned.put(c, streams);
        return c;
    }

    /** As the Guide lists them; a live channel is on with its first stream if that's planned for now. */
    private List<GuideActivity.Item> items(Channel... c) {
        return GuideActivity.items(Arrays.asList(c), planned, x -> x.live ? NOW : 0, reminders::contains, x -> NOW, NOW);
    }

    private final Set<String> reminders = new HashSet<>();

    private List<GuideActivity.Item> one(Planned.Stream s) {
        Channel c = channel("dee", false);
        planned.put(c, Collections.singletonList(s));
        return items(c);
    }

    private static String read(List<GuideActivity.Item> items) {
        StringBuilder b = new StringBuilder();
        for (GuideActivity.Item i : items)
            b.append(i.c == null ? "[" + i.day + "]" : i.c.name + "+" + (i.s.at - NOW) / H + (i.on ? "*" : "")).append(' ');
        return b.toString().trim();
    }

    @Test
    public void onlyChannelsWithAPlannedStreamByDaySoonestFirst() {
        assertEquals("[0] ann+-1 bob+3 [1] ann+20 [3] bob+72 cat+72",
                read(items(channel("bob", false, NOW + 3 * H, NOW + 3 * DAY), channel("nothing", false), channel("nothing live", true),
                        channel("cat", false, NOW + 3 * DAY), channel("ann", false, NOW - H, NOW + 20 * H))));
        assertEquals("", read(items(channel("nobody", false))));
        assertEquals("begun yesterday and still on: under today", "[0] dee+-9",
                read(one(new Planned.Stream(NOW - 9 * H, NOW + H, "", "", ""))));
    }

    @Test
    public void aLiveChannelsStreamIsOnOnlyWhenItsTheOneItWentLiveFor() {
        assertEquals("[0] ann+0* ann+5", read(items(channel("ann", true, NOW, NOW + 5 * H))));
        assertEquals("live for something else", "[0] bob+5", read(items(channel("bob", true, NOW + 5 * H))));
        assertEquals("not live", "[0] cat+0", read(items(channel("cat", false, NOW))));
    }

    @Test
    public void theHighlightStepsOverTheDays() {
        List<GuideActivity.Item> l = items(channel("ann", false, NOW + H, NOW + 2 * H, NOW + DAY, NOW + 2 * DAY));
        assertEquals("[0] ann+1 ann+2 [1] ann+24 [2] ann+48", read(l));
        assertEquals(2, GuideActivity.step(l, 1, 1));
        assertEquals(4, GuideActivity.step(l, 2, 1));
        assertEquals(2, GuideActivity.step(l, 4, -1));
        assertEquals("the first: up to the pills", -1, GuideActivity.step(l, 1, -1));
        assertEquals("the last", -1, GuideActivity.step(l, 6, 1));
        assertEquals("▶: the next day's first", 4, GuideActivity.nextDay(l, 1));
        assertEquals(4, GuideActivity.nextDay(l, 2));
        assertEquals(6, GuideActivity.nextDay(l, 4));
        assertEquals("no later day", -1, GuideActivity.nextDay(l, 6));
        assertEquals(4, GuideActivity.at(l, l.get(4).id()));
        assertEquals(-1, GuideActivity.at(l, "kick:gone@1"));
    }

    @Test
    public void okWatchesRemindsOrOpens() {
        Channel ann = channel("ann", true, NOW, NOW + 3 * H), late = channel("late", false, NOW - 10 * MIN);
        List<GuideActivity.Item> l = items(ann, late);
        assertEquals("[0] late+0 ann+0* ann+3", read(l));
        List<List<String>> first = new ArrayList<>();
        for (int i = 1; i <= 3; i++) first.add(GuideActivity.hintLines(GuideActivity.action(l.get(i), NOW), false, false));
        // That OK opens or watches is what anyone expects; that it sets a reminder isn't (owner, 2026-12-31).
        assertEquals(Collections.singletonList("Hold OK  options"), first.get(0));
        assertEquals(Collections.singletonList("Hold OK  options"), first.get(1));
        assertEquals(Arrays.asList("OK  remind me", "Hold OK  options"), first.get(2));
        int remind = GuideActivity.action(l.get(3), NOW);
        assertEquals(Arrays.asList("OK  remove the reminder", "Hold OK  options", "Hold ▲ ▼  jump by date"),
                GuideActivity.hintLines(remind, true, true));
        assertEquals("nothing listed", Collections.emptyList(), GuideActivity.hintLines(0, false, false));
    }

    @Test
    public void theListIsDrawnAgainOnlyWhenItLooksDifferent() {
        Channel ann = channel("ann", true, NOW), again = channel("ann", true, NOW);
        assertTrue("the same, read again", GuideActivity.look(items(ann), items(again)));
        again.viewers = 5;
        again.liveStartedAt = System.currentTimeMillis() - H;
        assertTrue("its viewers and how long are said beside the picture, not in its row", GuideActivity.look(items(ann), items(again)));
        again.liveTitle = "Now playing";
        assertFalse("its title is", GuideActivity.look(items(ann), items(again)));
        Channel off = channel("ann", false, NOW), more = channel("ann", false, NOW);
        more.viewers = 5;
        assertTrue("but not otherwise", GuideActivity.look(items(off), items(more)));
        assertFalse(GuideActivity.look(items(ann), items(off)));
        List<GuideActivity.Item> without = items(off);
        reminders.add(Reminders.id(off, NOW));
        assertFalse("its reminder was set, or has gone off", GuideActivity.look(without, items(off)));
        reminders.clear();
        assertFalse(GuideActivity.look(items(off), items(channel("ann", false, NOW + H))));
        assertFalse(GuideActivity.look(items(off), items(off, channel("bob", false, NOW))));
    }

    @Test
    public void itIsReadAgainWhenAStreamBeginsOrItOrTheDayIsOver() {
        List<GuideActivity.Item> l = items(channel("ann", false, NOW - H, NOW + 5 * H));
        assertEquals("the one that's on ends", NOW + H, GuideActivity.changesAt(l, NOW, NOW + 16 * H));
        assertEquals("midnight comes first", NOW + 10 * MIN, GuideActivity.changesAt(l, NOW, NOW + 10 * MIN));
        assertEquals("one begins: OK no longer sets a reminder", NOW + 5 * H, GuideActivity.changesAt(l, NOW + 2 * H, NOW + 16 * H));
        List<GuideActivity.Item> open = one(new Planned.Stream(NOW - 10 * MIN, 0, "", "", ""));
        assertEquals("no end given: half an hour late is too late", NOW + 20 * MIN, GuideActivity.changesAt(open, NOW, NOW + DAY));
        assertEquals(NOW + 16 * H, Ui.nextDay(NOW));
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
        long march14 = java.time.Instant.parse("2027-03-14T12:00:00Z").toEpochMilli(); // 23 hours long there
        assertEquals(java.time.Instant.parse("2027-03-15T04:00:00Z").toEpochMilli(), Ui.nextDay(march14));
        long november7 = java.time.Instant.parse("2027-11-07T04:30:00Z").toEpochMilli(); // 25 hours long
        assertEquals(java.time.Instant.parse("2027-11-08T05:00:00Z").toEpochMilli(), Ui.nextDay(november7));
    }

    private static long at(String utc) {
        return java.time.Instant.parse(utc).toEpochMilli();
    }

    /**
     * Owner, 2026-12-24: the Schedule keeps to the clock where the TV is across both clock changes, north and south
     * of the equator: a day with 23 or 25 hours is one day, and a weekly stream stays a week of days away.
     */
    @Test
    public void daysFollowTheClockThroughBothChanges() throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
        // 14 March 2027 has 23 hours there: 01:30 before the change, and 23:30 after it.
        long springEarly = at("2027-03-14T06:30:00Z"), springLate = at("2027-03-15T03:30:00Z");
        assertEquals("the short day is one day", 0, Ui.days(springEarly, springLate));
        assertEquals("Today", Ui.dayName(springLate, Ui.days(springEarly, springLate)));
        assertEquals("an hour on it's the 15th", 1, Ui.days(springEarly, springLate + H));
        assertEquals("Tomorrow", Ui.dayName(springLate + H, Ui.days(springEarly, springLate + H)));
        assertEquals("Saturday 20:00 to the next Saturday 20:00: 167 hours, a week of days", 7, Ui.days(at("2027-03-14T01:00:00Z"), at("2027-03-21T00:00:00Z")));
        // 7 November 2027 has 25: 00:30 and 23:30 are 24 hours apart, on the same day.
        long fallEarly = at("2027-11-07T04:30:00Z"), fallLate = at("2027-11-08T04:30:00Z");
        assertEquals("the long day is one day", 0, Ui.days(fallEarly, fallLate));
        assertEquals(1, Ui.days(fallEarly, fallLate + H));
        assertEquals("169 hours, a week of days", 7, Ui.days(at("2027-11-07T00:00:00Z"), at("2027-11-14T01:00:00Z")));
        assertEquals(-7, Ui.days(at("2027-11-14T01:00:00Z"), at("2027-11-07T00:00:00Z")));
        // Sydney's go the other way round: back on 4 April 2027 (25 hours), forward on 3 October (23).
        TimeZone.setDefault(TimeZone.getTimeZone("Australia/Sydney"));
        assertEquals(0, Ui.days(at("2027-04-03T13:30:00Z"), at("2027-04-04T13:30:00Z")));
        assertEquals("the day after begins 25 hours after this one did", at("2027-04-04T14:00:00Z"), Ui.nextDay(at("2027-04-03T13:30:00Z")));
        assertEquals("and 23 hours after, in October", at("2027-10-03T13:00:00Z"), Ui.nextDay(at("2027-10-02T15:00:00Z")));
        assertEquals(1, Ui.days(at("2027-10-02T15:00:00Z"), at("2027-10-03T13:00:00Z")));
        assertEquals(0, Ui.days(at("2027-10-02T15:00:00Z"), at("2027-10-03T12:59:00Z")));
        // Times are written for where the TV is now, and nothing counts with an offset of its own.
        assertTrue(Sources.main("Ui").contains("f.setTimeZone(java.util.TimeZone.getDefault());"));
        for (String name : new String[]{"GuideActivity", "Planned", "Ui"}) {
            String src = Sources.main(name);
            assertEquals(name, 0, Sources.count(src, "getRawOffset") + Sources.count(src, "ZoneOffset") + Sources.count(src, "getDSTSavings"));
        }
    }

    @Test
    public void itIsBelowGroupsInTheMenu() throws Exception {
        String menu = Sources.method(Sources.main("SideBar"), "private void entries(");
        int groups = menu.indexOf("GroupsActivity.class"), guide = menu.indexOf("destination(Icons.GUIDE, \"Schedule\", GuideActivity.class);");
        assertTrue(groups > 0 && guide > groups);
        assertEquals("right below", 1, menu.substring(groups, guide).split("destination\\(", -1).length);
        assertTrue(Sources.manifest().contains("android:name=\".GuideActivity\""));
        // Owner, 2026-12-24: it's called Schedule, in the menu, on its own screen, on Home and in Home's settings.
        assertTrue(Sources.main("GuideActivity").contains("new ChannelPage(this, \"Schedule\", \"Loading the schedule…\", images);"));
        assertTrue(Sources.main("MainActivity").contains("guideRow = Ui.row(this, section(\"guide\"), \"Schedule\");"));
        assertEquals("Schedule", Store.homeRowLabel("guide"));
        assertTrue(Sources.i18n().contains("\nSchedule\tProgramación\t"));
        assertFalse(Sources.i18n().contains("\nGuide\t"));
        assertFalse(Sources.i18n().contains("Loading the guide…"));
    }

    @Test
    public void oldFaceIsKeptOnlyForTheSameChannel() {
        Channel a = channel("ann", false), same = channel("ann", true), other = channel("bob", false);
        assertTrue(ChannelPage.sameFace(a, same));
        assertFalse(ChannelPage.sameFace(a, other));
        assertFalse(ChannelPage.sameFace(null, a));
        same.avatar = "https://example.com/new.jpg";
        assertFalse("a new picture", ChannelPage.sameFace(a, same));
    }

    // ---- Reminders

    @Test
    public void remindersComeUpAtTheirTimeAndOnce() {
        Channel ann = channel("ann", false), bob = channel("bob", false);
        Set<String> ids = new HashSet<>(Arrays.asList(Reminders.id(ann, NOW + H), Reminders.id(ann, NOW), Reminders.id(bob, NOW - 20 * MIN), Reminders.id(bob, NOW - 2 * H)));
        assertEquals(NOW - 2 * H, Reminders.soonest(ids));
        List<String> due = Reminders.due(ids, NOW);
        Collections.sort(due);
        assertEquals("not the one from two hours ago", Arrays.asList("kick:ann@" + NOW, "kick:bob@" + (NOW - 20 * MIN)), due);
        assertEquals("only the one to come is left", Collections.singleton("kick:ann@" + (NOW + H)), ids);
        assertTrue(Reminders.due(ids, NOW).isEmpty());
        assertEquals(0, Reminders.soonest(new HashSet<>()));
        assertEquals("an id with an @ in it", 5, Reminders.timeOf("odysee:@demo:a@5"));
    }

    @Test
    public void remindersRunOnlyWhileAScreenShows() throws Exception {
        String app = Sources.main("App");
        assertTrue(Sources.method(app, "private static void show(Activity a)").contains("Reminders.start();"));
        assertTrue(app.substring(app.indexOf("Runnable stopAll"), app.indexOf("static boolean visible()")).contains("Reminders.stop();"));
    }

    /** With the streams kept for two followed channels: one called off, moved or of a channel no longer followed stays quiet. */
    @Test
    public void onlyAStreamStillPlannedIsRemindedOf() {
        android.content.Context appBefore = Provider.app;
        Provider was = Provider.all.put(Service.YOUTUBE, new YouTubeProvider());
        try {
            Provider.app = new FakePrefs.App();
            Planned.reload();
            long now = System.currentTimeMillis();
            List<Store.Followed> follows = new ArrayList<>();
            Map<String, Channel> checked = new HashMap<>();
            for (String id : new String[]{"ann", "bob"}) {
                Store.Followed f = new Store.Followed();
                f.service = Service.YOUTUBE;
                f.id = f.name = id;
                f.avatar = "";
                follows.add(f);
                Channel c = f.channel();
                c.planned = Collections.singletonList(new Planned.Stream(now + MIN, 0, "Talk by " + id, "", ""));
                checked.put(LiveState.key(c), c);
            }
            Planned.checked(checked, Collections.singletonMap(Service.YOUTUBE, follows), null);
            List<String> due = Arrays.asList("youtube:ann@" + (now + MIN), "youtube:bob@" + (now + 2 * MIN), "youtube:gone@" + (now + MIN));
            List<String> shown = new ArrayList<>();
            Reminders.remind(due, follows, new HashMap<>(), true, now + MIN, (c, s) -> shown.add(c.name + " " + c.live + " " + s.title));
            assertEquals(Collections.singletonList("ann false Talk by ann"), shown);
            Channel live = checked.get("youtube:ann");
            live.live = true;
            shown.clear();
            Map<String, Channel> on = Collections.singletonMap("youtube:ann", live);
            Reminders.Show note = (c, s) -> shown.add(c.name + " " + c.live);
            Reminders.remind(due, follows, on, true, now + MIN, note);
            assertEquals("already on", Collections.singletonList("ann true"), shown);
            shown.clear();
            Reminders.remind(due, follows, on, false, now + MIN, note);
            assertEquals("an old check found it live with something else", Collections.singletonList("ann false"), shown);
            live.planned = new ArrayList<>(); // YouTube leaves it out once it has begun, here a minute early
            Planned.checked(on, Collections.singletonMap(Service.YOUTUBE, follows), null);
            shown.clear();
            Reminders.remind(due, follows, on, false, now + MIN, note);
            assertEquals("an old check found this very stream on", Collections.singletonList("ann true"), shown);
            new Store(Provider.app).setHidden(live, true);
            shown.clear();
            Reminders.remind(due, follows, on, true, now + MIN, note);
            assertEquals("hidden since", Collections.emptyList(), shown);
            assertTrue("a check a minute ago", Reminders.recent(MIN));
            assertFalse("yesterday's says nothing of now", Reminders.recent(DAY));
        } finally {
            if (was == null) Provider.all.remove(Service.YOUTUBE);
            else Provider.all.put(Service.YOUTUBE, was);
            Provider.app = appBefore;
            Planned.reload();
            Store.invalidateCaches();
        }
    }

    /** A streamer's title stays as they wrote it, also when the app has that word translated. */
    @Test
    public void titlesArentTranslated() throws Exception {
        try {
            I18n.use(Collections.singletonMap("Music", "Música"), "es");
            assertEquals("Music · 9:00", Ui.dots("Music", null, "", "9:00"));
            assertEquals("Música · 9:00", Ui.join("Music", null, "", "9:00"));
        } finally {
            I18n.use(Collections.emptyMap(), "en");
        }
        assertTrue(Sources.main("GuideActivity").contains("i.title().equals(i.c.name) ? \"\" : i.title(),"));
        assertTrue(Sources.main("PlanRow").contains("Ui.setText(title, i.title());") && Sources.main("PlanRow").contains("Ui.setText(name, Ui.dots(i.c.name, I18n.t(i.s.category)));"));
        assertTrue(Sources.main("Alerts").contains("Ui.dots(Ui.plannedAt(s.at), s.title)"));
    }

    /** A bell shown for a reminder that went off since (or none for one just set) has the list read again. */
    @Test
    public void theBellGoesWhenItsReminderHasRung() throws Exception {
        Channel ann = channel("ann", false, NOW + H);
        List<GuideActivity.Item> none = items(ann);
        assertFalse(GuideActivity.bellsChanged(none, id -> false));
        assertTrue(GuideActivity.bellsChanged(none, id -> true));
        reminders.add(Reminders.id(ann, NOW + H));
        List<GuideActivity.Item> set = items(ann);
        assertFalse(GuideActivity.bellsChanged(set, reminders::contains));
        assertTrue(GuideActivity.bellsChanged(set, id -> false));
        assertTrue(Sources.method(Sources.main("GuideActivity"), "private void catchUp()").contains("bellsChanged(items, Reminders::has)"));
    }

    /** Its time comes just after you left Sidestream: it isn't used up unseen, and shows when Sidestream does. */
    @Test
    public void aReminderIsntLostWhileNothingShows() throws Exception {
        String ring = Sources.method(Sources.main("Reminders"), "private static void ring()");
        int left = ring.indexOf("if (!App.visible()) return;");
        assertTrue(left > 0 && left < ring.indexOf("due(set, now)"));
    }

    /** The service is its logo, left of the streamer's name, in the rows and beside the picture: not spelled out. */
    @Test
    public void theServiceIsALogoBeforeTheName() throws Exception {
        String page = Sources.main("ChannelPage"), beside = Sources.method(page, "LinearLayout beside(");
        assertTrue(beside.indexOf("l.addView(logo);") > 0 && beside.indexOf("l.addView(logo);") < beside.indexOf("l.addView(name);"));
        assertTrue(page.contains("beside(infoLogo, infoName)") && page.contains("beside(logo, name)"));
        assertTrue("drawn again only for another service", Sources.method(page, "void info(").contains("if (infoShown == null || infoShown.service != c.service) logo("));
        assertTrue(Sources.method(page, "void bind(").contains("if (bound == null || bound.service != c.service) logo("));
        for (String screen : new String[]{"GuideActivity", "GroupActivity"}) assertFalse(screen, Sources.main(screen).contains("service.label"));
    }

    /** Held ▼: each next day's first stream, then the very last one. Held ▲: the start of this day, then of the days before. */
    @Test
    public void aHeldKeyJumpsByDate() throws Exception {
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = c.name = "ann";
        Planned.Stream s = new Planned.Stream(NOW + 60_000, 0, "x", "", "");
        java.util.List<GuideActivity.Item> l = new java.util.ArrayList<>();
        for (int streams : new int[]{3, 2, 1}) { // rows: heading 0, 1-3; heading 4, 5-6; heading 7, 8
            l.add(new GuideActivity.Item(l.size(), null, null, false, false, false));
            for (int i = 0; i < streams; i++) l.add(new GuideActivity.Item(0, c, s, false, false, false));
        }
        int[] down = {2, 5, 8, 8}, up = {6, 5, 1, 1};
        for (int i = 1; i < down.length; i++) assertEquals("▼ from " + down[i - 1], down[i], GuideActivity.dayJump(l, down[i - 1], 1));
        for (int i = 1; i < up.length; i++) assertEquals("▲ from " + up[i - 1], up[i], GuideActivity.dayJump(l, up[i - 1], -1));
        assertEquals("to the last stream of the last day", 6, GuideActivity.dayJump(l.subList(0, 7), 5, 1));
        assertEquals("a single press goes to the next stream", GuideActivity.BY_STREAM, GuideActivity.held(0, 10_000));
        assertEquals("held: a day at a time", GuideActivity.BY_DAY, GuideActivity.held(1, 10_000));
        assertEquals("with time to read the date", GuideActivity.WAIT, GuideActivity.held(5, 100));
        assertEquals(GuideActivity.BY_DAY, GuideActivity.held(20, 1_000));
    }

    /** Every jump to another day, by a held key or ▶, shows its date over the middle of the list, and it goes by itself. */
    @Test
    public void aJumpShowsItsDateOverTheList() throws Exception {
        String guide = Sources.main("GuideActivity"), page = Sources.main("ChannelPage");
        assertTrue("held ▲ or ▼, also where there's no further day", Sources.method(guide, "private void upOrDown(").contains("if (to > 0) toDay(to);"));
        assertTrue("▶", Sources.method(guide, "public boolean dispatchKeyEvent(").contains("if (next > 0) toDay(next);"));
        assertTrue(Sources.method(guide, "private void toDay(").contains("page.say(Ui.dayAndDate(items.get(row).s.at, items.get(row).day));"));
        assertTrue("not left up on another screen", Sources.method(guide, "protected void onPause()").contains("page.unsay();"));
        assertTrue("over the list, not the whole screen", page.contains("over.addView(said, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));"));
        assertTrue("stands out from the dark list (owner, 2026-12-20)", page.contains("said.setBackground(Ui.rounded(Ui.ACCENT, "));
        assertTrue("dark on the green", page.contains("said = Ui.rawText(a, \"\", Sp.HEAD, Ui.INK, true);"));
        String say = Sources.method(page, "void say(");
        assertTrue("each jump starts its time again", say.indexOf("removeCallbacks(unsay)") > 0 && say.indexOf("removeCallbacks(unsay)") < say.indexOf("postDelayed(unsay, SAID_MS)"));
    }

    /** Home's Guide row: the same list without the days, what's on included; drawn again tile by tile. */
    @Test
    public void homeHasARowOfTheGuide() throws Exception {
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = c.name = "ann";
        Planned.Stream on = new Planned.Stream(NOW - 60_000, 0, "Now", "", ""), later = new Planned.Stream(NOW + 3_600_000, 0, "Later", "", "pic");
        java.util.List<GuideActivity.Item> all = Arrays.asList(new GuideActivity.Item(0, null, null, false, false, false),
                new GuideActivity.Item(0, c, on, true, false, false), new GuideActivity.Item(0, c, later, false, true, false));
        java.util.List<GuideActivity.Item> row = GuideActivity.withoutDays(all);
        assertEquals("what's on first", Arrays.asList(all.get(1), all.get(2)), row);
        assertEquals("pic", row.get(1).picture());
        c.avatar = "face";
        assertEquals("no picture of its own", "face", all.get(1).picture());
        String home = Sources.main("MainActivity"), fill = Sources.method(home, "private void fillGuide(");
        assertTrue("a tile that's the same is left alone", fill.contains("if (tiles.get(n).looksLike(guideDrawn.get(n)) && live.get(n).equals(guideLive.get(n))) continue;"));
        assertTrue("hidden: nothing is worked out", fill.contains("store.homeRowShown(\"guide\") ? GuideActivity.forHome(follows, store.guideHideLive(), now)"));
        assertTrue("one that's on is Live now's tile", Sources.method(home, "private View guideTile(").contains("if (i.on) return tagged(liveTile(i.c), \"g:\" + i.id());"));
        assertTrue(Sources.method(home, "private void fillFollowing(boolean liveOnly)").contains("fillGuide(list);"));
        assertTrue("when a stream begins or the day is over, without a live check",
                home.substring(home.indexOf("Runnable clockTick"), home.indexOf("boolean manualRefresh;")).contains("if (System.currentTimeMillis() >= guideChangesAt) steady(() -> fillGuide("));
    }

    /** Streams that are on are left out at first: only the stream that's on goes, from the Guide and Home's row alike. */
    @Test
    public void liveStreamersCanBeLeftOut() throws Exception {
        Channel ann = channel("ann", true, NOW, NOW + 5 * H), bob = channel("bob", false, NOW, NOW + 2 * H);
        GuideActivity.Schedule schedule = new GuideActivity.Schedule();
        schedule.add(ann, planned.get(ann), NOW);
        schedule.add(bob, planned.get(bob), 0);
        assertEquals(planned, schedule.listed);
        assertEquals("[0] bob+0 bob+2 ann+5", read(items(ann, bob)));
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        assertTrue(store.guideHideLive());
        store.setGuideHideLive(false);
        assertFalse(FakePrefs.store(app).guideHideLive());
        String guide = Sources.main("GuideActivity");
        assertTrue(Sources.method(guide, "planned(List<Store.Followed> follows").contains("hideLive ? Planned.on(c) : 0"));
        assertTrue("changed by a restored backup while the Guide shows", Sources.method(guide, "private String readFrom()").contains("store.guideHideLive()"));
    }

    /**
     * Owner, 2026-12-24: the choice is a pill above the Guide's list, not a row in Settings. It says how it is now,
     * is there whenever a channel is followed, and switching it builds nothing again.
     */
    @Test
    public void liveStreamsAreSwitchedInTheGuide() throws Exception {
        assertEquals("Live streams: hidden", GuideActivity.liveLabel(true));
        assertEquals("Live streams: shown", GuideActivity.liveLabel(false));
        java.util.List<Service> one = Arrays.asList(Service.TWITCH), two = Arrays.asList(Service.KICK, Service.TWITCH);
        assertEquals("no channel followed: no pill at all", "", GuideActivity.barSig(new java.util.ArrayList<>(), null, false));
        assertNotEquals("the first follow brings the pill", GuideActivity.barSig(one, null, false), GuideActivity.barSig(one, null, true));
        assertEquals("one service: only the live pill, whichever it is", GuideActivity.barSig(new java.util.ArrayList<>(), null, true), GuideActivity.barSig(one, null, true));
        assertNotEquals("a second service brings its pill", GuideActivity.barSig(one, null, true), GuideActivity.barSig(two, null, true));
        assertNotEquals("the service pill names the one picked", GuideActivity.barSig(two, null, true), GuideActivity.barSig(two, Service.KICK, true));

        String guide = Sources.main("GuideActivity"), pills = Sources.method(guide, "private void pills(List<Service> services, boolean follows, boolean hideLive)");
        assertTrue("the same pills: only what the live one says is set, in place",
                pills.contains("if (sig.equals(barSig)) {\n            liveLook(hideLive);\n            return;"));
        assertTrue("lit while they're listed", pills.contains("GroupBar.action(this, Icons.LIVE, I18n.t(liveLabel(hideLive)), !hideLive, v -> {"));
        assertTrue("OK gives the other, and the list follows", pills.contains("store.setGuideHideLive(!store.guideHideLive());\n                reload();"));
        assertTrue("built again around it (a service's pill comes or goes), the highlight stays on it", pills.contains("livePill.setTag(LIVE_PILL);"));
        assertEquals(1, FocusHold.target(Arrays.asList((Object) null, "live"), "live"));
        assertTrue(Sources.method(guide, "private void liveLook(boolean hideLive)").contains("CompactChip.action(livePill, I18n.t(liveLabel(hideLive)), !hideLive)"));
        assertTrue(Sources.method(guide, "private void reload()").contains("pills(services, followsAny, hideLive);"));

        String settings = Sources.main("SettingsActivity") + Sources.main("WebSettings") + Sources.main("WebPage");
        assertEquals("no row in Settings, on the TV or the page", 0, Sources.count(settings, "guideHideLive"));
        assertEquals(0, Sources.count(settings, "live streams from the guide"));
        assertEquals(0, Sources.count(settings, "group(\"Guide\")") + Sources.count(settings, "heading(\"Guide\")"));
        assertTrue("a backup still carries the choice", Sources.main("Backup").contains("|guideHideLive|"));
        I18n.use(I18n.parse(Sources.i18n().getBytes(java.nio.charset.StandardCharsets.UTF_8), 0), "es");
        try {
            assertEquals("Directos: ocultos", I18n.t(GuideActivity.liveLabel(true)));
            assertEquals("Directos: visibles", I18n.t(GuideActivity.liveLabel(false)));
        } finally {
            I18n.use(java.util.Collections.emptyMap(), "en");
        }
    }

    @Test
    public void anEmptyGuideReadsTheSchedulesOnlyOnce() throws Exception {
        String reload = Sources.method(Sources.main("GuideActivity"), "private void reload()");
        assertEquals("the empty message must reuse the first pass", 1, Sources.count(reload, "planned(follows,"));
        assertTrue(reload.contains("schedule.hidLive ? \"Every stream planned is on now\""));
        GuideActivity.Schedule schedule = new GuideActivity.Schedule();
        assertFalse("nothing planned", schedule.hidLive);
        Channel only = channel("only", true, NOW);
        schedule.add(only, planned.get(only), NOW);
        assertTrue("the only stream was filtered out", schedule.listed.isEmpty());
        assertTrue("nothing left to list isn't nothing planned", schedule.hidLive);
    }

    /** Late only when the channel was looked at five minutes or more after the time it gave, and wasn't live. */
    @Test
    public void aStreamThatHasntBegunIsLate() {
        long at = 1_800_000_000_000L, minute = 60_000;
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = c.name = "ann";
        Planned.Stream s = new Planned.Stream(at, 0, "Talk", "", "");
        assertFalse("a little late is usual", GuideActivity.late(c, s, at + 5 * minute - 1));
        assertTrue(GuideActivity.late(c, s, at + 5 * minute));
        assertFalse("still to come", GuideActivity.late(c, s, at - minute));
        assertFalse("its service didn't answer", GuideActivity.late(c, s, 0));
        c.live = true;
        assertFalse(GuideActivity.late(c, s, at + 60 * minute));
        c.live = false;

        LiveState.Snapshot last = new LiveState.Snapshot(new java.util.HashMap<>(), at + 10 * minute, java.util.Collections.singleton("kick:ann"));
        assertEquals(at + 10 * minute, last.answeredAt(c));
        c.id = "bob";
        assertEquals("not known of", 0, last.answeredAt(c));
        c.id = "ann";

        java.util.Map<Channel, List<Planned.Stream>> planned = java.util.Collections.singletonMap(c, java.util.Collections.singletonList(s));
        List<GuideActivity.Item> before = GuideActivity.items(java.util.Collections.singletonList(c), planned, x -> 0, x -> false, x -> at + minute, at + 10 * minute);
        List<GuideActivity.Item> after = GuideActivity.items(java.util.Collections.singletonList(c), planned, x -> 0, x -> false, x -> at + 10 * minute, at + 10 * minute);
        assertFalse(before.get(1).late);
        assertTrue(after.get(1).late);
        assertFalse("its row is drawn again", GuideActivity.look(before, after));
        assertTrue("but not once it says so", GuideActivity.look(after, GuideActivity.items(java.util.Collections.singletonList(c), planned, x -> 0, x -> false, x -> at + 12 * minute, at + 12 * minute)));
    }

    /** A reminder's bell and a planned stream's calendar are simple white icons like the menu's, not colour emoji; a streamer's own emoji stays. */
    @Test
    public void theBellIsDrawnLikeTheOtherIcons() throws Exception {
        assertEquals(Icons.BELL, Icons.inText(Icons.BELL_HERE));
        assertEquals("the menu's own Guide icon", Icons.GUIDE, Icons.inText(Icons.PLANNED_HERE));
        for (char ch : "aÉ▶ 🔔🗓".toCharArray()) assertNull(String.valueOf(ch), Icons.inText(ch));
        String guide = Sources.main("GuideActivity"), alerts = Sources.main("Alerts"), ui = Sources.main("Ui");
        for (String s : new String[]{guide, alerts, ui}) assertFalse(s.contains("🔔") || s.contains("🗓"));
        assertEquals("the row, and beside the picture", 2, Sources.count(guide, "Icons.BELL_HERE"));
        assertTrue("where a long name can't push it out", Sources.main("PlanRow").contains("ChannelPage.textOrGone(state, i.state());"));
        assertEquals("the pop-up", 1, Sources.count(alerts, "Icons.BELL_HERE"));
        assertTrue(Sources.method(Sources.main("TriText"), "static CharSequence centred(").contains("out.setSpan(icon != null ? new Icons.InText(icon) : new Centre(ch), i, i + 1,"));
        assertTrue(Sources.method(ui, "static TextView rawText(").contains("new TriText(c)"));
    }

    /** Without an answer from any service the Guide says so, not that nothing is planned. */
    @Test
    public void noAnswerIsntNothingPlanned() throws Exception {
        String g = Sources.main("GuideActivity");
        assertTrue(g.contains("if (none != null && followsAny && !checking && !reached) none = Ui.couldntReach(null);"));
        assertTrue(g.contains("reached = r.answered;"));
    }

    /** OK on a planned stream sets its reminder; OK again removes that one only. */
    @Test
    public void choosingAgainRemovesTheReminder() {
        java.util.Set<String> on = new java.util.HashSet<>(java.util.Collections.singleton("kick:ann@1"));
        assertTrue(Reminders.flip(on, "kick:bob@2"));
        assertEquals(new java.util.HashSet<>(java.util.Arrays.asList("kick:ann@1", "kick:bob@2")), on);
        assertFalse(Reminders.flip(on, "kick:bob@2"));
        assertEquals(java.util.Collections.singleton("kick:ann@1"), on);
    }

    /** Schedules come in one after another as the Guide first opens: the highlight isn't carried down by them. */
    @Test
    public void theHighlightKeepsItsStreamButStaysAtTheTopWhileLoading() {
        Channel ann = channel("ann", false, NOW + H, NOW + 25 * H), bob = channel("bob", false, NOW + 2 * H);
        List<GuideActivity.Item> was = items(bob), next = items(ann, bob);
        assertEquals("[0] ann+1 bob+2 [1] ann+25", read(next));
        assertEquals("loading, at the top: the new first stream", 1, GuideActivity.place(next, was.get(1), 1, true));
        assertEquals("loaded: the same stream", 2, GuideActivity.place(next, was.get(1), 1, false));
        assertEquals("moved down already: the same stream", 2, GuideActivity.place(next, next.get(2), 2, true));
        assertEquals("gone: the same place, never a heading", 4, GuideActivity.place(next, items(channel("eve", false, NOW + 3 * H)).get(1), 3, false));
        assertEquals("nothing was highlighted", 1, GuideActivity.place(next, null, -1, false));
    }

    /** Android gives a hidden view's highlight to the first one it finds: the menu, which would open. */
    @Test
    public void theHighlightMovesBeforeItsViewGoes() throws Exception {
        String swap = Sources.method(Sources.main("ChannelPage"), "void empty(String message)");
        int shown = swap.indexOf("show.setVisibility(View.VISIBLE)"), moved = swap.indexOf("if (hide.hasFocus()) show.requestFocus();"), gone = swap.indexOf("hide.setVisibility(View.GONE)");
        assertTrue(shown > 0 && moved > shown && gone > moved);
        String reload = Sources.method(Sources.main("GuideActivity"), "private void reload()");
        int message = reload.indexOf("if (none != null) page.empty(none);"), rows = reload.indexOf("show(next);"), list = reload.indexOf("if (none == null) page.empty(null);");
        assertTrue("an emptied list lets go of the highlight; a filled one can take it", message > 0 && rows > message && list > rows);
    }

    /** The owner's mock-up: what it is first, whose it is under it, and how it stands at the end of the row. */
    @Test
    public void aRowSaysHowItsStreamStands() {
        Channel c = new Channel();
        c.name = "Lofi Girl";
        Planned.Stream s = new Planned.Stream(NOW, 0, "Winter mix", "Music", "");
        assertEquals("Winter mix", new GuideActivity.Item(0, c, s, false, false, false).title());
        assertEquals("", new GuideActivity.Item(0, c, s, false, false, false).state());
        assertEquals(Icons.BELL_HERE + " Reminder set", new GuideActivity.Item(0, c, s, false, true, false).state());
        assertEquals("Late", new GuideActivity.Item(0, c, s, false, false, true).state());
        c.liveTitle = "Winter mix, day 2";
        assertEquals("its own words while it's on", "Winter mix, day 2", new GuideActivity.Item(0, c, s, true, false, false).title());
        assertEquals("on early: the reminder stays", Icons.BELL_HERE + " LIVE", new GuideActivity.Item(0, c, s, true, true, false).state());
        assertEquals("no title: whose it is", "Lofi Girl", new GuideActivity.Item(0, c, new Planned.Stream(NOW, 0, "", "", ""), false, false, false).title());
    }

    @Test
    public void thePanelSaysHowLongTillItStarts() {
        assertEquals("Starts in 1 h 5 m", GuideActivity.startsIn(65 * MIN));
        assertEquals("the minute it is in counts", "Starts in 1 m", GuideActivity.startsIn(1_000));
        assertEquals("begun", "", GuideActivity.startsIn(0));
        assertEquals("a day away: the date says it", "", GuideActivity.startsIn(24 * 60 * MIN));
        assertEquals("nor \"24 h 0 m\"", "", GuideActivity.startsIn(24 * 60 * MIN - 1_000));
    }

    /** A Thai "10:58 หลังเที่ยง" was cut: the column is as wide as the TV writes its times, for the rows and the highlight alike. */
    @Test
    public void theTimesHaveTheRoomTheyNeed() throws Exception {
        String row = Sources.main("PlanRow"), guide = Sources.main("GuideActivity");
        assertTrue(Sources.method(row, "    static int timeWidth(").contains("measureText(Ui.time("));
        assertTrue(row.contains("addView(time, new LayoutParams(timeWidth, -2));") && row.contains("over.setLayerInset(0, timeWidth + "));
        assertTrue(guide.contains("PlanRow.selector(this, timeWidth)") && guide.contains("new PlanRow(GuideActivity.this, page, timeWidth)"));
    }

    /** The pills are the filters alone: one for each day made it unclear where ▲ ▼ go (owner, 2026-12-31). The days are headings in the list, and held ▲ ▼ go from day to day. */
    @Test
    public void theDaysHaveNoPills() throws Exception {
        String pills = Sources.method(Sources.main("GuideActivity"), "    private void pills(");
        assertEquals("the service, and live streams", 2, Sources.count(pills, "bar.addView("));
        assertTrue(GuideActivity.hintLines(GuideActivity.REMIND, false, true).contains("Hold ▲ ▼  jump by date"));
    }
}

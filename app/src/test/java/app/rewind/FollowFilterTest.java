package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The Following list's pills (owner, 2026-12-22: "add pills to filter by service and to sort with options like there
 * are for groups", "filters for stuff like who hasn't streamed live and who hasn't streamed live in x days", "and any
 * others that make sense").
 */
public class FollowFilterTest {
    private static final long NOW = 1_800_000_000_000L, DAY = 86_400_000L;

    private static FollowFilter.Entry e(Service s, String name, boolean live, Long last, boolean grouped, boolean hidden) {
        return new FollowFilter.Entry(s, name, s.name().toLowerCase() + ":" + name.toLowerCase(), live, last, grouped, hidden);
    }

    /** Live now; streamed 10 days ago; 100 days ago; never; nothing known; a hidden one in a group, 400 days ago. */
    private static List<FollowFilter.Entry> six() {
        return new ArrayList<>(Arrays.asList(
                e(Service.TWITCH, "Onair", true, NOW - 200 * DAY, false, false),
                e(Service.KICK, "recent", false, NOW - 10 * DAY, false, false),
                e(Service.YOUTUBE, "Stale", false, NOW - 100 * DAY, false, false),
                e(Service.YOUTUBE, "videosOnly", false, 0L, false, false),
                e(Service.KICK, "Mystery", false, null, false, false),
                e(Service.TWITCH, "ancient", false, NOW - 400 * DAY, true, true)));
    }

    private static List<String> names(List<FollowFilter.Entry> l) {
        List<String> out = new ArrayList<>();
        for (FollowFilter.Entry x : l) out.add(x.name);
        return out;
    }

    private static List<String> in(String show, Service service) {
        return names(FollowFilter.filtered(six(), service, show, NOW));
    }

    @Test public void eachChoiceShowsWhoItSays() {
        assertEquals(6, in(FollowFilter.ALL, null).size());
        assertEquals(Arrays.asList("Onair"), in(FollowFilter.LIVE, null));
        assertEquals(Arrays.asList("videosOnly"), in(FollowFilter.NEVER, null));
        assertEquals(Arrays.asList("Mystery"), in(FollowFilter.UNKNOWN, null));
        assertEquals(Arrays.asList("ancient"), in(FollowFilter.HIDDEN, null));
        assertEquals("everyone but the one in a group", 5, in(FollowFilter.NO_GROUP, null).size());
        // No live stream in 90 days: the old ones and the one that never has; not the live one (its service's last
        // word is 200 days old), not the one from 10 days ago, not the one nothing is known of.
        assertEquals(Arrays.asList("Stale", "videosOnly", "ancient"), in(FollowFilter.quiet(90), null));
        assertEquals("30 days: the same three (10 days ago is within it)", Arrays.asList("Stale", "videosOnly", "ancient"), in(FollowFilter.quiet(30), null));
        assertEquals("a week: the one from 10 days ago too", Arrays.asList("recent", "Stale", "videosOnly", "ancient"), in(FollowFilter.quiet(7), null));
        assertEquals("a year: only the one from 400 days ago, and the one that never has", Arrays.asList("videosOnly", "ancient"), in(FollowFilter.quiet(365), null));
        // The day itself is the edge the clean-up uses.
        FollowFilter.Entry edge = e(Service.KICK, "edge", false, NOW - 90 * DAY, false, false);
        assertFalse("exactly 90 days ago is still within 90 days", FollowFilter.shown(FollowFilter.quiet(90), edge, NOW));
        assertTrue(FollowFilter.shown(FollowFilter.quiet(90), e(Service.KICK, "past", false, NOW - 90 * DAY - 1, false, false), NOW));
        // With a service picked too.
        assertEquals(Arrays.asList("Stale", "videosOnly"), in(FollowFilter.quiet(90), Service.YOUTUBE));
        assertEquals(Arrays.asList("Onair", "ancient"), in(FollowFilter.ALL, Service.TWITCH));
        assertTrue(in(FollowFilter.LIVE, Service.KICK).isEmpty());
        // A choice that isn't one shows everyone rather than nobody.
        assertEquals(6, in("nonsense", null).size());
        assertEquals(6, in(null, null).size());
    }

    @Test public void theChoicesAreThreeLengthsAndOnlyWhatCanApply() throws Exception {
        List<String> plain = FollowFilter.shows(false, false, false);
        assertEquals(Arrays.asList("all", "live", "quiet:30", "quiet:90", "quiet:365", "never", "unknown"), plain);
        for (String show : plain) if (FollowFilter.days(show) > 0) assertEquals("a length the clean-up has too", FollowFilter.days(show), Inactive.days(FollowFilter.days(show), -1));
        assertFalse("no groups, nobody hidden: neither is offered", plain.contains(FollowFilter.NO_GROUP) || plain.contains(FollowFilter.HIDDEN));
        assertTrue(FollowFilter.shows(false, true, false).contains(FollowFilter.NO_GROUP));
        assertFalse(FollowFilter.shows(false, true, false).contains(FollowFilter.HIDDEN));
        assertTrue(FollowFilter.shows(false, false, true).contains(FollowFilter.HIDDEN));
        // Offered by what the follows themselves are: a hidden channel that isn't followed, or a group none of them is in, offers nothing.
        List<FollowFilter.Entry> six = six();
        assertEquals("one is hidden and in a group, five aren't", Arrays.asList(FollowFilter.HIDDEN, FollowFilter.NO_GROUP), FollowFilter.shows(six, true).subList(2, 4));
        assertEquals("the page has its own group chips", 8, FollowFilter.shows(six, false).size());
        assertFalse(FollowFilter.shows(six, false).contains(FollowFilter.NO_GROUP));
        List<FollowFilter.Entry> plainFive = six.subList(0, 5);
        assertEquals("nobody hidden or grouped among them", plain, FollowFilter.shows(plainFive, true));
        assertEquals("everyone is in a group: nobody to show as not in one", Arrays.asList(FollowFilter.HIDDEN), FollowFilter.shows(six.subList(5, 6), true).subList(2, 3));
        assertEquals(8, FollowFilter.shows(six.subList(5, 6), true).size());
        assertEquals(90, FollowFilter.days("quiet:90"));
        assertEquals(0, FollowFilter.days("live"));
        assertEquals(0, FollowFilter.days("quiet:abc"));
        assertEquals(0, FollowFilter.days(null));
        assertEquals("Everyone", FollowFilter.showLabel(FollowFilter.ALL));
        assertEquals("Live now", FollowFilter.showLabel(FollowFilter.LIVE));
        // A hidden channel says so in the list, live or not, also when nothing else is known of it (owner, 2026-12-29).
        assertEquals("Hidden · Last live 2 days ago", FollowFilter.labelled("Last live 2 days ago", true));
        assertEquals("Hidden", FollowFilter.labelled("", true));
        assertEquals("Last live 2 days ago", FollowFilter.labelled("Last live 2 days ago", false));
        assertTrue(Sources.main("SettingsActivity").contains("FollowFilter.labelled(live != null ? Ui.liveLine(live) : FollowFilter.line(this, e), e.hidden);"));
        assertTrue(Sources.main("WebPage").contains("(f.hidden?\"<span class=tag>{{q:Hidden}}</span>\":\"\")"));
        assertEquals("Never streamed live", FollowFilter.showLabel(FollowFilter.NEVER));
        assertEquals("No live stream in 90 days", FollowFilter.showLabel(FollowFilter.quiet(90)));
        assertEquals("No live stream in 6 months", FollowFilter.showLabel(FollowFilter.quiet(180)));
        assertEquals("Last live not known", FollowFilter.showLabel(FollowFilter.UNKNOWN));
    }

    @Test public void theOrders() {
        List<FollowFilter.Entry> l = six();
        FollowFilter.order(l, FollowFilter.BY_SERVICE);
        assertEquals("by service, then by name whatever its case", Arrays.asList("Mystery", "recent", "ancient", "Onair", "Stale", "videosOnly"), names(l));
        FollowFilter.order(l, GroupSort.A_TO_Z);
        assertEquals(Arrays.asList("ancient", "Mystery", "Onair", "recent", "Stale", "videosOnly"), names(l));
        FollowFilter.order(l, GroupSort.RECENT);
        assertEquals("live, then newest first, then never, then not known", Arrays.asList("Onair", "recent", "Stale", "ancient", "videosOnly", "Mystery"), names(l));
        FollowFilter.order(l, FollowFilter.QUIETEST);
        assertEquals("never, then the oldest, with the live one and the unknown last", Arrays.asList("videosOnly", "ancient", "Stale", "recent", "Onair", "Mystery"), names(l));
        // A saved order that isn't one (any more) is the first.
        assertEquals(FollowFilter.BY_SERVICE, FollowFilter.sort("nonsense"));
        assertEquals(FollowFilter.BY_SERVICE, FollowFilter.sort(null));
        assertEquals(GroupSort.RECENT, FollowFilter.sort(GroupSort.RECENT));
        // Groups' own names for the orders they share; the two of its own.
        assertEquals("A to Z", FollowFilter.sortLabel(GroupSort.A_TO_Z));
        assertEquals("Watched most often", FollowFilter.sortLabel(GroupSort.OFTEN));
        assertEquals("Watched longest", FollowFilter.sortLabel(GroupSort.LONGEST));
        assertEquals("Most recently live", FollowFilter.sortLabel(GroupSort.RECENT));
        assertEquals("By service", FollowFilter.sortLabel(FollowFilter.BY_SERVICE));
        assertEquals("Longest since last live", FollowFilter.sortLabel(FollowFilter.QUIETEST));
        assertEquals(Arrays.asList("service", "az", "recent", "quietest", "often", "longest"), FollowFilter.SORTS);
        // For the page: each channel's place in each order.
        List<String> sorts = Arrays.asList(FollowFilter.BY_SERVICE, GroupSort.A_TO_Z, GroupSort.RECENT, FollowFilter.QUIETEST);
        Map<String, int[]> ranks = FollowFilter.ranks(six(), sorts);
        assertArrayEquals(new int[]{3, 2, 0, 4}, ranks.get("twitch:onair"));
        assertArrayEquals(new int[]{5, 5, 4, 0}, ranks.get("youtube:videosonly"));
        assertEquals(6, ranks.size());
    }

    @Test public void theTvsListHasThePillsAndKeepsItsRowsUnderAFilter() throws Exception {
        String settings = Sources.main("SettingsActivity");
        String list = Sources.method(settings, "private void followed()");
        ScreensTest.inOrder(list, "Follows now = new Follows();", "link(\"Add channels\"", "if (followTotal > 0) followPills(now.shows, now.sort);", "for (FollowFilter.Entry e : now.shown) {");
        ScreensTest.inOrder(Sources.method(settings, "    private final class Follows {"), "shows = FollowFilter.shows(entries, true);",
                "shown = FollowFilter.filtered(entries, followService, followShow, System.currentTimeMillis());", "FollowFilter.order(shown, sort);");
        ScreensTest.inOrder(list, "boolean headed = FollowFilter.BY_SERVICE.equals(now.sort);", "if (headed && e.service != under) {"); // headings only in the order that keeps services together
        assertTrue("a choice that can't apply any more falls back", settings.contains("if (!shows.contains(followShow)) followShow = FollowFilter.ALL;"));
        assertTrue(settings.contains("if (followService != null && !FollowFilter.counts(all).containsKey(followService)) followService = null;"));
        assertTrue("nobody matches: it says so", list.contains("if (now.shown.isEmpty() && followTotal > 0) pane.addView(Ui.text(this, \"No channels match.\", 15, Ui.MUTED, false));"));
        // The same pills Groups has: the shared service pill and its sheet, icon pills for Show and Sort.
        String pills = Sources.method(settings, "private void followPills(");
        ScreensTest.inOrder(pills, "TextView first = GroupBar.servicePill(this, followService, v -> {", "Ui.serviceSheet(this, v, new ArrayList<>(counts.keySet()), counts, all.size(), followService, s -> {",
                "followsAgain(0);",
                "GroupBar.action(this, Icons.SHOW, I18n.f(\"Show: %s\", FollowFilter.showLabel(followShow)) + \" ▾\", !FollowFilter.ALL.equals(followShow),",
                "if (shows.get(i).equals(followShow)) return;", "followsAgain(1);",
                "GroupBar.sortPill(this, FollowFilter.sortLabel(sort), !FollowFilter.BY_SERVICE.equals(sort),",
                "if (store.setFollowSort(FollowFilter.SORTS.get(i))) followsAgain(2);");
        // One Sort pill for Groups and Following, and picking the choice already ticked draws nothing.
        String bar = Sources.main("GroupBar");
        assertEquals("the pill's text is written once", 1, Sources.count(bar, "\"Sort: %s\""));
        assertTrue(bar.contains("if (several) bar.addView(sortPill(a, GroupSort.label(g.sort), !GroupSort.DEFAULT.equals(g.sort), v -> Ui.sortGroup(a, v, store, g, refresh)));"));
        assertEquals(0, Sources.count(settings, "\"Sort: %s\""));
        // Down from "Add channels" lands on the first pill and Up from the first channel too (seen on the TV: it went to the nearest one, Sort).
        ScreensTest.inOrder(pills, "first.setId(View.generateViewId());", "pane.getChildAt(pane.getChildCount() - 1).setNextFocusDownId(first.getId());", "followBar.addView(first);");
        assertTrue(list.contains("firstToPills();"));
        ScreensTest.inOrder(Sources.method(settings, "private void followsAgain(int at)"), "build(true);", "View again = followBar.getParent() == pane ? followBar.getChildAt(at) : null;", "if (again != null) again.requestFocus();");
        // The count says how many of all are shown; an unfollow under a filter still takes one row out, not the whole list.
        assertEquals("207 channels. Press OK on one to open it or unfollow it.", SettingsActivity.followSaid(207, 207));
        assertEquals("12 of 207 channels. Press OK on one to open it or unfollow it.", SettingsActivity.followSaid(12, 207));
        assertEquals("0 of 207 channels. Press OK on one to open it or unfollow it.", SettingsActivity.followSaid(0, 207));
        assertEquals("You don't follow any channels yet.", SettingsActivity.followSaid(0, 0));
        // The order is saved (as a group's is), and only when it changes. (What the list does when things change: FollowingScreenTest.)
        ScreensTest.inOrder(Sources.method(Sources.main("Store"), "boolean setFollowSort(String sort)"), "if (sort.equals(followSort())) return false;", "settings.edit().putString(\"followSort\", sort).apply();");
    }

    @Test public void thePageHasTheSameChoicesByTheSameRules() throws Exception {
        String follows = Sources.method(Sources.main("WebFollows"), "static JSONObject list()");
        assertTrue(follows.contains("if (!FollowFilter.ALL.equals(show) && FollowFilter.shown(show, e, now)) in.put(show);"));
        assertTrue(follows.contains(".put(\"in\", in).put(\"rank\", new JSONArray(ranks.get(e.key)))"));
        assertTrue("Not in a group is a group chip there already", follows.contains("List<String> shows = FollowFilter.shows(entries, false);"));
        assertTrue("what the TV's list shows of each, not worked out a second time", follows.contains(".put(\"hidden\", e.hidden)") && follows.contains(".put(\"live\", e.live)") && follows.contains("FollowFilter.line(Provider.app, e)"));
        assertEquals("the hidden channels are read once", 1, Sources.count(follows, "s.hiddenChannels()"));
        String page = Sources.page();
        assertTrue(page.contains("<select id=fshow title='Show' aria-label='Show' onchange='renderF()'></select><select id=fsort title='Sort' aria-label='Sort' onchange='renderF()'></select>"));
        assertTrue("the page compares what it is sent; the rules stay on the TV", page.contains("(show=='all'||(f.in||[]).indexOf(show)>=0)"));
        assertTrue(page.contains("a.rank[si]-b.rank[si]"));
        assertTrue("A to Z at first, as the page's list always was", page.contains("indexOf(pickF('fsort',F.sorts||[],'az'))"));
        assertTrue("the options are written again only when they changed", page.contains("if(e._m!==m){var v=e._m==null?first:e.value;e.innerHTML=m;e._m=m;e.value=v;if(e.value!==v)e.value=first}return e.value}"));
        assertFalse("no days or dates worked out in the page", page.contains("quiet:"));
    }

    /** What is known of each follow is found whatever the case of its key: follows keep the service's own spelling, the rest is lower-case. */
    @Test public void aFollowIsMatchedToWhatIsKnownOfItWhateverItsCase() {
        Store.Followed mixed = follow(Service.TWITCH, "SomeOne", "Some One"), nameless = follow(Service.KICK, "quiet_one", ""), plain = follow(Service.YOUTUBE, "UCabc", "Videos");
        Store.Group g = new Store.Group();
        g.name = "Favourites";
        g.keys.add("twitch:someone");
        Map<String, Long> last = new java.util.HashMap<>();
        last.put("twitch:someone", 5L);
        last.put("youtube:ucabc", 0L);
        List<FollowFilter.Entry> all = FollowFilter.entries(Arrays.asList(mixed, nameless, plain), new java.util.HashSet<>(Arrays.asList("twitch:someone")), new java.util.HashSet<>(Arrays.asList("kick:quiet_one", "twitch:someone", "rumble:notfollowed")), last,
                Arrays.asList(g), Arrays.asList(follow(Service.YOUTUBE, "UCabc", "Videos"), follow(Service.RUMBLE, "NotFollowed", "x")));
        assertEquals(Arrays.asList("twitch:someone", "kick:quiet_one", "youtube:ucabc"), FollowFilter.keys(all));
        FollowFilter.Entry a = all.get(0), b = all.get(1), c = all.get(2);
        assertTrue(a.live && a.grouped && !a.hidden);
        assertFalse("found live is found, whatever an older check was told", a.gone);
        assertTrue("its service said it has no such channel", b.gone);
        assertFalse(c.gone);
        assertEquals(Long.valueOf(5), a.last);
        assertEquals("Some One", a.name);
        assertSame(mixed, a.follow);
        assertTrue(!b.live && !b.grouped && !b.hidden);
        assertNull("nothing known of it", b.last);
        assertEquals("a follow without a name goes by its id", "quiet_one", b.name);
        assertTrue(c.hidden && !c.live && !c.grouped);
        assertEquals("its service says never", Long.valueOf(0), c.last);
        // How many each service has, for the service pill.
        Map<Service, Integer> counts = FollowFilter.counts(Arrays.asList(mixed, nameless, plain, follow(Service.KICK, "other", "Other")));
        assertEquals(3, counts.size());
        assertEquals(Integer.valueOf(2), counts.get(Service.KICK));
        assertEquals(Integer.valueOf(1), counts.get(Service.TWITCH));
        assertNull(counts.get(Service.RUMBLE));
    }

    /** Owner, 2026-12-22: "add a filter to following for potentially banned/deleted channels" (their page answers 404, at least on Kick). */
    @Test public void channelsTheirServiceSaysItDoesNotHaveCanBeShown() throws Exception {
        FollowFilter.Entry banned = new FollowFilter.Entry(Service.KICK, "Banned", "kick:banned", false, null, false, false, true, null);
        FollowFilter.Entry there = e(Service.KICK, "there", false, NOW - DAY, false, false);
        List<FollowFilter.Entry> two = new ArrayList<>(Arrays.asList(banned, there));
        assertEquals(Arrays.asList("Banned"), names(FollowFilter.filtered(two, null, FollowFilter.GONE, NOW)));
        assertTrue(FollowFilter.filtered(two, Service.TWITCH, FollowFilter.GONE, NOW).isEmpty());
        assertEquals("Possibly banned or deleted", FollowFilter.showLabel(FollowFilter.GONE));
        // Offered only when a check was told so of one of the follows, right after "Last live not known".
        assertEquals(Arrays.asList("unknown", "gone"), FollowFilter.shows(two, true).subList(6, 8));
        assertEquals(8, FollowFilter.shows(two, true).size());
        assertFalse(FollowFilter.shows(six(), true).contains(FollowFilter.GONE));
        assertEquals("the everyday ones first, then the clean-up's from quiet for a while to not there at all (owner, 2026-12-29)",
                Arrays.asList("all", "live", "hidden", "nogroup", "quiet:30", "quiet:90", "quiet:365", "never", "unknown", "gone"), FollowFilter.shows(true, true, true));
        // Its row says so instead of when it was last live.
        assertEquals("Channel not found", FollowFilter.line(null, banned));
        assertEquals("", FollowFilter.line(null, e(Service.KICK, "x", false, null, false, false)));
        assertEquals("Never streamed live", FollowFilter.line(null, e(Service.KICK, "x", false, 0L, false, false)));
        // What a check is told is kept: not found goes in, found comes out, not answered stays; a check of everything drops the unfollowed.
        java.util.Set<String> gone = new java.util.HashSet<>(Arrays.asList("kick:old", "kick:back", "kick:unfollowed"));
        Map<String, Channel> checked = new java.util.HashMap<>();
        Channel missing = Provider.gone(follow(Service.KICK, "Banned", "Banned")), back = follow(Service.KICK, "back", "Back").channel();
        assertTrue(missing.gone);
        assertFalse(back.gone);
        assertTrue("a copy keeps it", missing.copy().gone);
        checked.put("kick:banned", missing);
        checked.put("kick:back", back);
        checked.put("kick:failed", null);
        assertTrue(LiveState.goneAfter(gone, checked, null));
        assertEquals("one service's check: the others stay as they were", new java.util.HashSet<>(Arrays.asList("kick:old", "kick:banned", "kick:unfollowed")), gone);
        assertFalse("the same answers again change nothing (nothing is written)", LiveState.goneAfter(gone, checked, null));
        assertTrue(LiveState.goneAfter(gone, checked, new java.util.HashSet<>(Arrays.asList("kick:old", "kick:banned", "kick:back"))));
        assertEquals(new java.util.HashSet<>(Arrays.asList("kick:old", "kick:banned")), gone);
        // Where the checks learn it: a 404 for the channel (Kick, Rumble, Vaughn), Odysee leaving it out, Twitch having no such user.
        assertTrue(Provider.missing(new Http.HttpError(404, "")));
        assertFalse("no answer says nothing about it", Provider.missing(new Http.HttpError(500, "")));
        assertFalse(Provider.missing(new java.io.IOException("timeout")));
        assertTrue(Sources.method(Sources.main("Provider"), "    List<Channel> refresh(List<Store.Followed> list) throws IOException {").contains("if (missing(e)) return gone(f);"));
        assertTrue(Sources.main("OdyseeProvider").contains("else gone.add(gone(f));"));
        assertTrue("Kick answers for some banned channels and says so", KickProvider.banned(new org.json.JSONObject("{\"slug\":\"x\",\"is_banned\":true}")));
        assertFalse(KickProvider.banned(new org.json.JSONObject("{\"slug\":\"x\",\"is_banned\":false}")));
        assertFalse(KickProvider.banned(new org.json.JSONObject("{\"slug\":\"x\"}")));
        ScreensTest.inOrder(Sources.method(Sources.main("KickProvider"), "    Channel channel(String slug) throws IOException {"), "Channel c = basics(o);", "c.gone = banned(o);");
        ScreensTest.inOrder(Sources.main("TwitchProvider"), "JSONArray a = users(\"id\", ids);", "if (a == null) continue;", "if (u == null) {", "if (keep && !c.live) c.gone = true;");
        // Saved with the check, only when it changed, and read by the TV's list and the page alike.
        String save = Sources.method(Sources.main("LiveState"), "    private static synchronized long save(");
        ScreensTest.inOrder(save, "boolean goneChanged = goneAfter(gone, checked, only == null ? wanted : null);", "if (goneChanged) e.putString(\"gone\", new JSONArray(gone).toString());",
                "if (newlySeen || goneChanged || only == null) e.apply();");
        assertTrue(Sources.main("LiveState").contains("JSONArray g = new JSONArray(p.getString(\"gone\", \"[]\"));"));
        assertEquals(1, Sources.count(Sources.main("SettingsActivity"), "LiveState.gone()"));
        assertEquals(1, Sources.count(Sources.main("WebFollows"), "LiveState.gone()"));
        assertTrue(Sources.main("WebFollows").contains(".put(\"last\", FollowFilter.line(Provider.app, e))"));
        assertTrue(Sources.main("SettingsActivity").contains("String text = FollowFilter.labelled(live != null ? Ui.liveLine(live) : FollowFilter.line(this, e), e.hidden);"));
    }

    private static Store.Followed follow(Service s, String id, String name) {
        Store.Followed f = new Store.Followed();
        f.service = s;
        f.id = id;
        f.name = name;
        return f;
    }

    /** Two checks at once: the newest says how far it is, and when it ends first the older one carries on; the count ends with the last. */
    @Test public void theCountIsSaidByOneCheckAtATime() throws Exception {
        LiveState.Voices v = new LiveState.Voices();
        Object first = v.begin();
        assertTrue(v.speaks(first));
        Object second = v.begin();
        assertFalse("the newer one says it now", v.speaks(first));
        assertTrue(v.speaks(second));
        assertFalse("the newer one is over while the older still runs: the count isn't over", v.end(second));
        assertTrue("and the older one says it again", v.speaks(first));
        assertTrue("the last one over: the count is over", v.end(first));
        assertFalse(v.speaks(first));
        // The older one over first changes nothing for the newer.
        Object a = v.begin(), b = v.begin();
        assertFalse(v.end(a));
        assertTrue(v.speaks(b));
        assertTrue(v.end(b));
        // What each one tells: only the one that speaks is heard, and the end only once the last is over.
        List<String> said = new ArrayList<>();
        Inactive.Progress older = v.begin((done, total) -> said.add("older " + done + "/" + total));
        older.at(1, 10);
        Inactive.Progress newer = v.begin((done, total) -> said.add("newer " + done + "/" + total));
        older.at(2, 10);
        newer.at(3, 20);
        newer.at(0, 0);
        older.at(4, 10);
        older.at(0, 0);
        older.at(5, 10);
        assertEquals(Arrays.asList("older 1/10", "newer 3/20", "older 4/10", "older 0/0"), said);
        assertTrue(Sources.method(Sources.main("LiveState"), "private static Inactive.Progress onPills()").contains("return VOICES.begin((done, total) -> {"));
        assertTrue("a pill on a screen that was closed says nothing", Sources.main("ProgressPill").contains("if (p.shown && p.view.isAttachedToWindow() && message.equals(p.waits.current())) return true;"));
    }

    /** A check ending while a count of it is on its way: the end still comes last, or the line would stay under the next message. */
    @Test public void theEndOfACountIsTheLastWordOfIt() throws Exception {
        LiveState.Voices v = new LiveState.Voices();
        List<String> said = java.util.Collections.synchronizedList(new ArrayList<>());
        Thread[] end = {null};
        Inactive.Progress[] check = {null};
        check[0] = v.begin((done, total) -> {
            if (total > 0) { // it may speak, and hasn't said it yet: the check ends now, on another thread
                end[0] = new Thread(() -> check[0].at(0, 0));
                end[0].start();
                try {
                    end[0].join(300);
                } catch (InterruptedException ignored) {
                }
            }
            said.add(done + "/" + total);
        });
        check[0].at(6, 10);
        end[0].join();
        assertEquals(Arrays.asList("6/10", "0/0"), said);
    }

    /** The count sits centred under the message in every pill that has one (owner, 2026-12-22). */
    @Test public void theCountLineIsCentredUnderTheMessage() throws Exception {
        String pill = Sources.main("ProgressPill");
        ScreensTest.inOrder(pill, "words.setOrientation(LinearLayout.VERTICAL);", "words.addView(text);", "text.setGravity(Gravity.CENTER_HORIZONTAL);", "detail.setGravity(Gravity.CENTER_HORIZONTAL);", "words.addView(detail);");
    }
}

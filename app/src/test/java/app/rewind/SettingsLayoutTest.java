package app.rewind;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Where each setting is (owner, 2026-12-29: "make your suggested updates to the settings organization"), on the TV and on the website. */
public class SettingsLayoutTest {
    private android.content.Context before;
    private java.util.Map<Service, Provider> providers;
    private Store store;

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Before
    public void aTv() throws Exception {
        before = Provider.app;
        providers = new java.util.HashMap<>(Provider.all);
        FakePrefs.App app = new FakePrefs.App(folder.getRoot());
        Provider.app = app;
        ChatStatsHistory.clear(); // read again, from there
        for (Provider p : new Provider[]{new YouTubeProvider(), new BitChuteProvider(), new OdyseeProvider(), new VaughnProvider(), new TwitchProvider(), new KickProvider(), new RumbleProvider()})
            Provider.all.put(p.service(), p);
        store = FakePrefs.store(app);
    }

    @After
    public void asItWas() {
        Provider.app = before;
        Provider.all.clear();
        Provider.all.putAll(providers);
    }

    /** What the website is sent for a section, in order: a heading as "# name", a title inside a box as "## name". */
    private static List<String> website(String section) throws Exception {
        JSONArray groups = WebSettings.json().getJSONArray("groups");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.getJSONObject(i);
            if (!g.getString("id").equals(section)) continue;
            JSONArray items = g.getJSONArray("items");
            for (int k = 0; k < items.length(); k++) {
                JSONObject it = items.getJSONObject(k);
                String type = it.getString("type");
                out.add(type.equals("heading") ? "# " + it.getString("label") : type.equals("sub") ? "## " + it.getString("label") : it.getString("id"));
            }
        }
        return out;
    }

    private static String tv(String method) throws Exception {
        return Sources.method(Sources.main("SettingsActivity"), "    private void " + method + "() {");
    }

    @Test
    public void whatPlaysNextIsAllInWatching() throws Exception {
        assertEquals(Arrays.asList("maxQuality", "evenVolume", "captions", "seekStep", "catchUp", "autoRecover", "lowMemory", "# When a stream ends", "autoNext", "liveRaid", "liveEnd",
                "# Seek bar", "hypeMap", "clipsShown", "replaysShown", "skipMuted", "# Stream health & device status", "healthShown", "deviceShown"), website("watching"));
        ScreensTest.inOrder(tv("watching"), "\"maxQuality\"", "\"evenVolume\"", "\"captions\"", "\"seekStep\"", "\"catchUp\"", "\"autoRecover\"", "group(\"When a stream ends\");",
                "\"autoNext\"", "\"liveRaid\"", "\"liveEnd\"", "group(\"Seek bar\");", "group(\"Stream health & device status\");");
    }

    /** Whether the website offers {@code id} in {@code group}. */
    private static boolean offered(String group, String id) throws Exception {
        org.json.JSONArray groups = WebSettings.json().getJSONArray("groups");
        for (int g = 0; g < groups.length(); g++) {
            if (!groups.getJSONObject(g).getString("id").equals(group)) continue;
            org.json.JSONArray items = groups.getJSONObject(g).getJSONArray("items");
            for (int i = 0; i < items.length(); i++)
                if (items.getJSONObject(i).getString("id").equals(id)) return true;
        }
        return false;
    }

    /**
     * Owner, 2026-12-29: "settings that rely on each other, like the stream health visibility needs to be on to set the
     * stream health position": each comes and goes with the switch it relies on, on the TV and the
     * website, and is drawn like any other: not set in ("i don't like how ... they are indented").
     */
    @Test
    public void settingsThatRelyOnAnotherComeAndGoWithIt() throws Exception {
        store.setHealthShown(false);
        store.setDeviceShown(false);
        store.setChatStats(false);
        for (String[] x : new String[][]{{"watching", "healthPosition"}, {"watching", "devicePosition"}, {"chat", "chatStatsShown"}, {"chat", "chatStatsPosition"}, {"chat", Store.HIDE_HIDDEN_REPLIES}})
            assertFalse(x[1] + " while what it relies on is off", offered(x[0], x[1]));
        store.setHealthShown(true);
        store.setDeviceShown(true);
        store.setChatStats(true);
        store.setChatStatsShown(false);
        assertFalse("no panel, no corner for it", offered("chat", "chatStatsPosition"));
        store.setChatStatsShown(true);
        for (String[] x : new String[][]{{"watching", "healthPosition"}, {"watching", "devicePosition"}, {"chat", "chatStatsShown"}, {"chat", "chatStatsPosition"}})
            assertTrue(x[1], offered(x[0], x[1]));
        store.setChatterHidden(Service.KICK, "someone", true);
        assertTrue(offered("chat", Store.HIDE_HIDDEN_REPLIES));
        // A row of Home: its options go while it is hidden; Live now's order (groups follow it) and Recent's number (how many are kept) reach further.
        assertTrue(offered("home", "pastDays"));
        for (String row : Store.HOME_ROWS) store.setHomeRowShown(row, false);
        for (String gone : new String[]{"continueLimit", "pastCount", "pastDays", "pastPerService", "groupTotal", "groupPerStreamer"}) assertFalse(gone, offered("home", gone));
        for (String gone : new String[]{"liveSort", "recentLimit"}) assertFalse(gone, offered("home", gone));
        for (String row : Store.HOME_ROWS) assertTrue("on the TV too (owner, 2026-12-29)", RowOption.of(store, row).isEmpty());
        // The TV.
        ScreensTest.inOrder(tv("watching"), "if (store.healthShown()) cornerRow(\"healthPosition\",", "if (store.deviceShown()) cornerRow(\"devicePosition\",");
        ScreensTest.inOrder(tv("chat"), "if (NameList.HIDDEN.count(store, ChatMetric.services()) == 0) break;", "\"hiddenReplies\"", "if (stats) toggle(\"chatStatsShown\",",
                "if (stats && store.chatStatsShown()) cornerRow(\"chatStatsPosition\",");
        // The player's menu of a panel.
        assertTrue(Sources.method(Sources.main("StreamHealth"), "    static Sheet.Row panelRow(").contains("if (shown.getAsBoolean()) rows.add(cornerRow("));
        String page = Sources.main("WebPage");
        assertTrue(page.contains("<label class='check sitem'>") && page.contains("<div class='sitem one'>"));
        assertTrue("a question's buttons are in the middle (owner, 2026-12-29)", page.contains("#ask .btns{justify-content:center}"));
        assertTrue("a drop-down is as wide as its choices", page.contains("\nselect{width:auto;"));
        assertFalse("none is set in", page.contains(".sitem.under") || page.contains("it.under") || Sources.main("SettingsActivity").contains("leftMargin +="));
    }

    @Test
    public void howManyLogsAreKeptIsInHistoryAndStorage() throws Exception {
        assertEquals("not a settings group of its own", Arrays.asList(), website("diagnostics"));
        String html = Sources.method(Sources.main("WebHistory"), "    static String pageHtml() {");
        ScreensTest.inOrder(html, "if (it.id.equals(\"sessionlogs\")) pick(b, \"keepSessions\"", "if (it.id.equals(\"crashes\")) pick(b, \"keepCrashes\"", "\"histAsk('do=\"");
        // The saved chat stats too ("does it makes sense to move keep chat stats history to history and data?", owner, 2026-12-29), named and drawn like the others.
        ScreensTest.inOrder(html, "if (it.id.equals(\"chatstats\") && ChatStatsHistory.collected(store)) pick(b, \"chatStatsKeep\"", "if (it.id.equals(\"sessionlogs\"))");
        ScreensTest.inOrder(tv("history"), "this::savedChatStats);", "if (it.id.equals(\"chatstats\") && ChatStatsHistory.collected(store)) keep(\"chatStatsKeep\", ChatStatsHistory.KEEP,", "clearRow(");
        for (String id : new String[]{"chatStatsKeep", "keepSessions", "keepCrashes"}) {
            assertTrue(id, SettingsActivity.label(id).endsWith(" to keep"));
            assertNull(id, SettingsActivity.note(id));
        }
        assertFalse("not in Chat too", website("chat").contains("chatStatsKeep"));
        store.setChatStats(false);
        assertFalse("nothing collected: nothing to keep", ChatStatsHistory.collected(store));
        store.setChatStats(true);
        assertTrue(ChatStatsHistory.collected(store));
        assertTrue(WebHistory.set(store, "chatStatsKeep=25"));
        assertEquals(25, store.chatStatsKeep());
        assertFalse("not one of the choices", WebHistory.set(store, "chatStatsKeep=20"));
        assertEquals(25, store.chatStatsKeep());
        store.setKeepSessions(5);
        store.setKeepCrashes(5);
        assertTrue(WebHistory.set(store, "keepSessions=20"));
        assertEquals(20, store.keepSessions());
        assertEquals("the other one stays", 5, store.keepCrashes());
        assertTrue(WebHistory.set(store, "keepCrashes=0"));
        assertEquals(0, store.keepCrashes());
        assertFalse("not one of the choices", WebHistory.set(store, "keepCrashes=7"));
        assertFalse(WebHistory.set(store, "keepSessions="));
        assertEquals(0, store.keepCrashes());
        assertEquals(20, store.keepSessions());
    }

    /** History & storage leads to the website's saved chat stats and Diagnostics, on the TV, by a code (owner, 2026-12-29). */
    @Test
    public void historyAndStorageLeadsToTheChatStatsAndDiagnosticsOnTheWebsite() throws Exception {
        ScreensTest.inOrder(tv("history"), "this::savedChatStats);", "clearRow(", "if (it.id.equals(\"stats\") && shown.saved > 0) onWebsite(\"Chat stats on a phone or computer\", STATS_THERE, PhoneActivity.CHAT_STATS);",
                "if (it.id.equals(\"crashes\")) onWebsite(\"Diagnostics on a phone or computer\", LOGS_THERE, PhoneActivity.DIAGNOSTICS);");
        List<String> stats = PhoneActivity.steps(PhoneActivity.CHAT_STATS, false), logs = PhoneActivity.steps(PhoneActivity.DIAGNOSTICS, false);
        assertEquals(Arrays.asList("Choose “History & storage” in the website's menu. The QR code takes you directly there", "Go down to “Saved chat stats”"), stats.subList(1, stats.size()));
        assertEquals(Arrays.asList("Choose “Diagnostics” in the website's menu. The QR code takes you directly there"), logs.subList(1, logs.size()));
        String page = Sources.page();
        assertTrue("the address in the code opens a page there is", page.contains("<section class=tab id=t_" + PhoneActivity.DIAGNOSTICS + ">"));
        assertTrue(page.contains("TOSAVED=h=='" + PhoneActivity.CHAT_STATS + "';if(TOSAVED)h='history';"));
        // Not on the website itself (owner, 2026-12-29): its menu has Diagnostics, and the saved chat stats are right here, first in their group.
        String html = Sources.method(Sources.main("WebHistory"), "    static String pageHtml() {");
        assertFalse(html.contains("<a ") || html.contains("page(b,"));
        ScreensTest.inOrder(html, "if (it.id.equals(\"chatstats\")) b.append(savedChatStats());", "histAsk('do=");
        // Like the rows around it, "Saved chat stats to keep" has no icons.
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "    private void keep(String id, int[] steps, int now, java.util.function.IntConsumer set) {").contains("choose(label(id), note(id), SessionLog.keepLabel(now),"));
    }

    /** The house is Home's in the main menu; Home screen in Settings has its own icon, as every section does (owner, 2026-12-29). */
    @Test
    public void noSectionSharesHomesIconOrAnothers() throws Exception {
        assertTrue(Sources.main("SideBar").contains("item(Icons.HOME, \"Home\", home)"));
        java.util.Set<String> seen = new java.util.HashSet<>(java.util.Collections.singleton(Icons.HOME));
        for (String[] sec : SettingsActivity.SECTIONS) assertTrue(sec[2], seen.add(sec[1]));
    }

    /** Watch history, Stats, Storage, then Diagnostics (owner, 2026-12-29), on the TV and the website; clearing everything comes last in its group. */
    @Test
    public void historyAndStorageHasFourGroups() throws Exception {
        List<String> rows = new ArrayList<>();
        for (HistoryActions.Item it : HistoryActions.items(store, 0)) rows.add(it.group + ": " + it.id);
        assertEquals(Arrays.asList("Watch history: continue", "Watch history: recent", "Watch history: watchlater", "Watch history: searches", "Watch history: all",
                "Stats: chatstats", "Stats: stats", "Diagnostics: sessionlogs", "Diagnostics: crashes"), rows);
        ScreensTest.inOrder(tv("history"), "if (it.group.equals(HistoryActions.DIAGNOSTICS)) storage(shown.cache);", "group(it.group);", "Saved chat stats (%d)", "clearRow(");
        ScreensTest.inOrder(tv("history"), "group(it.group);", "if (it.group.equals(HistoryActions.DIAGNOSTICS)) link(\"Load times\", null,", "values(\"Load times\", Diagnostics.rows(about), about);", "keep(\"keepSessions\""); // the first of Diagnostics (owner, 2026-12-29)
        ScreensTest.inOrder(Sources.method(Sources.main("WebHistory"), "    static String pageHtml() {"), "if (it.group.equals(HistoryActions.DIAGNOSTICS)) storage(b);", "<div class=grp>", "histAsk('do=");
    }

    @Test
    public void howOftenItChecksIsWithTheLivePopUps() throws Exception {
        assertEquals(Arrays.asList("liveCheck", "liveRefreshInfo", "liveCheckedInfo", "alerts"), website("live"));
        ScreensTest.inOrder(tv("live"), "\"liveCheck\"", "\"liveRefreshInfo\"", "\"liveCheckedInfo\"", "\"alerts\"");
        for (String gone : new String[]{"\"catchUp\"", "\"liveRaid\"", "\"liveEnd\""}) assertFalse(gone, tv("live").contains(gone));
        for (String gone : new String[]{"\"liveCheck\"", "\"liveRefreshInfo\"", "\"liveCheckedInfo\""}) assertFalse(gone, tv("home").contains(gone));
    }

    @Test
    public void hiddenChannelsAreUnderTheServices() throws Exception {
        List<String> services = website("services");
        assertEquals(Service.values().length + 1, services.size());
        assertEquals("unhide", services.get(services.size() - 1));
        ScreensTest.inOrder(tv("services"), "badged(r, s);", "hiddenChannels();");
        assertFalse(tv("watching").contains("hiddenChannels"));
        // "Settings ▶ Twitch" in a service's note stays on its line: only the setting's own name is a line by itself, not an arrow's box in it.
        String page = Sources.main("WebPage");
        assertTrue(page.contains(".stx b,.list>b{display:block}"));
        assertFalse(page.contains(".stx span{") || page.contains("label.sitem span{"));
        // A drop-down's name stands out as a switch's does (owner, 2026-12-29: "it's hard to read settings on the website for chat").
        assertTrue(page.contains("<span class='stx\"+(it.note?'':' nn')+\"'><b>") && page.contains("<label class=stx for='sel_\"+id+\"'><b>"));
        assertTrue("one shown again from the website is taken off the list", Sources.main("SettingsActivity").contains("else if (SERVICES.equals(section) && store.hiddenChannels().size() != hiddenShown) build(false);"));
    }

    /** Low memory mode is in Playback, right below Recover frozen streams, and nowhere in History & storage, whose group is just Storage (owner, 2026-12-29). */
    @Test
    public void lowMemoryIsBelowRecoverFrozenStreams() throws Exception {
        List<String> watching = website("watching");
        assertEquals("lowMemory", watching.get(watching.indexOf("autoRecover") + 1));
        ScreensTest.inOrder(tv("watching"), "toggle(\"autoRecover\"", "toggle(\"lowMemory\", store.lowMemory(), store::setLowMemory);", "group(\"When a stream ends\");");
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void storage(String cache) {"), "group(\"Storage\");", "\"Clear cache\"", "\"cacheMax\"");
        ScreensTest.inOrder(Sources.method(Sources.main("WebHistory"), "    private static void storage(StringBuilder b) {"), "WebWords.t(\"Storage\")", "\"Clear cache\"", "\"cacheMax\"");
        assertEquals("one place on the TV", 1, Sources.count(Sources.main("SettingsActivity"), "toggle(\"lowMemory\""));
        assertFalse("one place on the website", Sources.main("WebHistory").contains("lowMemory"));
        String page = Sources.main("WebPage");
        assertTrue("read when the tab opens", page.contains("if(h=='history')loadHist();"));
        String web = Sources.main("WebHistory");
        ScreensTest.inOrder(Sources.method(web, "    static String apply(String body) {"), "if (set(new Store(Provider.app), b)) {", "told();", "return null;");
        // A changed check reaches Home at once, as before; a channel shown again builds no screen anew.
        assertTrue(Sources.main("WebSettings").contains("if (g.id.equals(\"language\") || g.id.equals(\"services\") && !it.id.equals(\"unhide\") || g.id.equals(\"home\") || it.id.equals(\"liveCheck\") || it.id.equals(\"liveRefreshInfo\") || it.id.equals(\"liveCheckedInfo\")) restart = true;"));
    }

    /** Each line under a row's settings says what is on that row (owner, 2026-12-29): "Leave out older streams" didn't say of what. */
    @Test
    public void aRowsOptionsSayWhatIsOnIt() {
        String[][] on = {{"continue", "unfinished streams"}, {"live", "live streams"}, {"past", "past streams"}, {"groups", "group"}, {"recent", "recently watched channels"}};
        for (String[] row : on) {
            List<RowOption> options = RowOption.of(store, row[0]);
            assertFalse(row[0], options.isEmpty());
            for (RowOption o : options) {
                assertTrue(o.id + ": " + o.note, o.note.contains(row[1]));
                assertFalse("short, without a comma (owner, 2026-12-29): " + o.note, !row[0].equals("live") && o.note.contains(","));
            }
        }
    }

    /** The rows come right after what opens first; each has its own options, in its menu on the TV and under its switch on the website. */
    @Test
    public void eachHomeRowHasItsOwnOptions() throws Exception {
        List<String> home = website("home");
        assertEquals(Arrays.asList("startScreen", "watchTogether", "# Rows"), home.subList(0, 3));
        assertEquals(Arrays.asList("row_live", "liveSort", "row_continue", "continueLimit", "row_groups", "groupTotal", "groupPerStreamer", "row_categories", "row_watchlater", "row_guide",
                "row_past", "pastCount", "pastDays", "pastPerService", "row_following", "row_recent", "recentLimit", "row_lineups", "homeMove"), home.subList(3, home.size()));
        ScreensTest.inOrder(tv("home"), "\"When Sidestream starts\"", "\"watchTogether\"", "group(\"Rows\");", "homeRow(order.get(i), i, count);", "\"Reset to default order\"");
        assertEquals("no other groups", 1, Sources.count(tv("home"), "group("));
        // OK on a row turns it on or off; the icons beside it open its settings under it, set in a little, and move it (owner, 2026-12-29).
        String row = Sources.method(Sources.main("SettingsActivity"), "    private void homeRow(String id, int pos, int count) {");
        ScreensTest.inOrder(row, "if (options.isEmpty() && id.equals(homeOpen)) homeOpen = null;", "View row = switched(row(", "store.setHomeRowShown(id, !shown);", "rebuild(at);",
                "Icons.SETTINGS, \"Settings\", at + GEAR, !options.isEmpty(), () -> {", "homeOpen = open ? null : id;", "Icons.UP, \"Move up\", at + UP, pos > 0, () -> moveHome(id, -1)",
                "Icons.DOWN, \"Move down\", at + DOWN, pos < count - 1, () -> moveHome(id, 1)", "if (!open) return;", "for (RowOption o : options) choose(o.label, o.note,", "o.set.accept(o.values[i])", ".setMarginStart(Ui.dp(this, 24));");
        assertFalse(row.contains("Sheet.show("));
        assertTrue("closed again on leaving the page", Sources.main("SettingsActivity").contains("if (!HOME.equals(section)) homeOpen = null;"));
    }

    /** The website's handle sends how many places a row went, and its button puts them all back (owner, 2026-12-29). */
    @Test
    public void theWebsiteMovesARowOfHomeAndResetsThem() throws Exception {
        store.setHomeRows(Arrays.asList("past", "continue", "live"));
        List<String> all = store.homeRows();
        assertEquals("past", all.get(0));
        assertTrue("Home is drawn again", WebSettings.set(store, new JSONObject().put("homeMove", "past:2")));
        assertEquals(2, store.homeRows().indexOf("past"));
        assertEquals(all.get(1), store.homeRows().get(0));
        WebSettings.set(store, new JSONObject().put("homeMove", "past:-1"));
        assertEquals(1, store.homeRows().indexOf("past"));
        List<String> kept = store.homeRows();
        for (String nonsense : new String[]{"gone:1", "past", "past:x", ""}) WebSettings.set(store, new JSONObject().put("homeMove", nonsense));
        assertEquals(kept, store.homeRows());
        store.setHomeRowShown("guide", false);
        WebSettings.set(store, new JSONObject().put("homeMove", "reset"));
        assertEquals(Arrays.asList(Store.HOME_ROWS), store.homeRows());
        assertTrue(store.homeRowShown("guide"));
        EmbedTest.runScript("/home-rows.js", Sources.page());
    }

    @Test
    public void aRowsOptionsReadAndSetWhatIsSaved() {
        Set<String> ids = new HashSet<>();
        for (String row : Store.HOME_ROWS) {
            List<RowOption> options = RowOption.of(store, row);
            assertEquals(row + ": said what its menu can change exactly when it can", options.isEmpty(), RowOption.summary(row) == null);
            for (RowOption o : options) {
                assertTrue(o.id, ids.add(o.id));
                assertEquals(o.id, o.values.length, o.names.length);
                assertTrue(o.id + " has its present choice", o.current() >= 0);
                for (int i = 0; i < o.values.length; i++) {
                    o.set.accept(o.values[i]);
                    assertEquals(o.id, i, o.current());
                }
            }
        }
        assertEquals(8, ids.size());
        RowOption.of(store, "past").get(1).set.accept(String.valueOf(Store.PAST_DAYS[1]));
        assertEquals(Store.PAST_DAYS[1], store.pastDays());
        RowOption.of(store, "live").get(0).set.accept("name");
        assertEquals("name", store.liveSort());
    }

    /** The website sends one change or several: each is set once, those only offered once another is on too, however many deep. */
    @Test
    public void changesFromTheWebsiteAreSetHoweverDeepTheyAre() throws Exception {
        store.setChatStats(false);
        store.setChatStatsShown(false);
        store.setChatStatsPosition("topleft");
        String corner = StreamHealth.CORNERS[StreamHealth.CORNERS.length - 1];
        assertFalse("the start corner is another one", corner.equals(store.chatStatsPosition()));
        assertFalse("nothing Home has to start over for", WebSettings.set(store, new JSONObject().put("chatStats", true).put("chatStatsShown", true).put("chatStatsPosition", corner)));
        assertTrue(store.chatStats() && store.chatStatsShown());
        assertEquals("two switches deep", corner, store.chatStatsPosition());
        // A title has nothing to set.
        assertFalse(WebSettings.set(store, new JSONObject().put("h_0", "x").put("g_0", "x").put("h_1", "x").put("h_2", "x").put("h_3", "x")));
        assertTrue("a row of Home hidden", WebSettings.set(store, new JSONObject().put("row_live", false)));
        store.setLiveChat(true);
        assertFalse(WebSettings.set(store, new JSONObject().put(NameList.HIDDEN.saved, "+RUMBLE:Mossy_Owl")));
        assertTrue(store.chatterHidden(Service.RUMBLE, "mossy_owl"));
        assertEquals(Service.RUMBLE, store.nameService(ChatMetric.services()));
        // Each once: the settings are gone through again after each round, for those that only came in with it.
        ScreensTest.inOrder(Sources.method(Sources.main("WebSettings"), "    static boolean set(Store s, JSONObject in) {"), "before < done.size()", "if (it.set == null || !in.has(it.id) || !done.add(it.id)) continue;", "it.set.accept(v);");
    }

    /** What a service still needs is said under its switch only while it is on, as on the TV. */
    @Test
    public void aServiceThatIsOffSaysNothingOfItsSetup() throws Exception {
        for (boolean on : new boolean[]{true, false}) {
            Provider.setShown(Service.TWITCH, on);
            assertFalse(Provider.of(Service.TWITCH).ready());
            JSONArray groups = WebSettings.json().getJSONArray("groups");
            int seen = 0;
            for (int i = 0; i < groups.length(); i++) {
                JSONArray items = groups.getJSONObject(i).getJSONArray("items");
                for (int k = 0; k < items.length(); k++) if (items.getJSONObject(k).getString("id").equals("svc_TWITCH")) {
                    seen++;
                    assertEquals("on: " + on, on, items.getJSONObject(k).has("note"));
                }
            }
            assertEquals(1, seen);
        }
    }

    /** The website is sent the rows of icons with the words before them. */
    @Test
    public void theWebsiteGetsTheRowsOfIcons() throws Exception {
        List<String> seen = new ArrayList<>();
        store.setLiveChat(true);
        JSONArray groups = WebSettings.json().getJSONArray("groups");
        for (int i = 0; i < groups.length(); i++) {
            JSONArray items = groups.getJSONObject(i).getJSONArray("items");
            for (int k = 0; k < items.length(); k++) if (items.getJSONObject(k).getString("id").equals("bots")) {
                JSONArray rows = items.getJSONObject(k).getJSONArray("services");
                assertEquals(2, rows.length());
                assertEquals("Live chat", rows.getJSONObject(0).getString("said"));
                assertEquals("Chat replay", rows.getJSONObject(1).getString("said"));
                assertEquals("[\"Kick\",\"Twitch\"]", rows.getJSONObject(1).getJSONArray("of").toString());
                seen.add("bots");
            } else if (items.getJSONObject(k).getString("label").equals("Highlighted words") && items.getJSONObject(k).getString("type").equals("sub")) { // its page on the TV has them too
                assertEquals("[\"Kick\"]", items.getJSONObject(k).getJSONArray("services").getJSONObject(1).getJSONArray("of").toString());
                seen.add("words");
            }
        }
        assertEquals(Arrays.asList("words", "bots"), seen);
    }

    /** Each setting on the website is one row, as on the TV ("not such a jumbled mess", owner, 2026-12-29): see settings-rows.js. */
    @Test
    public void theWebsitesSettingsAreRowsWithTheirSwitchOrChoiceAtTheRight() throws Exception {
        EmbedTest.runScript("/settings-rows.js", Sources.page());
        String page = Sources.page();
        assertTrue(page.contains(".sitem{display:flex;align-items:center;justify-content:space-between;") && page.contains("border-top:1px solid var(--line);"));
        assertTrue("on a phone a drop-down goes under its words, a switch stays beside them", page.contains("@media(max-width:560px){.sitem.one{display:block}"));
        ScreensTest.inOrder(Sources.method(Sources.main("WebSettings"), "        Group option(String row, RowOption o) {"), "choice(o.id,", ".fold = WebWords.t(RowOption.summary(row));");
        assertTrue(Sources.main("WebSettings").contains("if (it.fold != null) o.put(\"of\", it.fold);"));
    }

    /** What the website draws, and when: see settings-draw.js. */
    @Test
    public void theWebsiteDrawsOnlyTheSectionThatIsOpen() throws Exception {
        EmbedTest.runScript("/settings-draw.js", Sources.page());
        String page = Sources.page();
        assertEquals("watching, a channel and a category", 3, Sources.count(page, "onTv({action:"));
        assertTrue("Add categories asks what is shown now too", page.contains("if(h=='channels'||h=='addcategories'||h=='following')loadS();"));
        String made = WebPage.madeFor();
        assertEquals("the page and what it is told later say it alike", made, WebSettings.json().getString("made"));
        assertTrue(Sources.main("WebPage").contains("vars.put(\"MADE\", madeFor());"));
        Provider.setShown(Service.KICK, false);
        assertFalse(made.equals(WebPage.madeFor()));
    }

    /** Refresh in Settings draws again only what changed; it built the whole page anew, and checked the follows twice. */
    @Test
    public void refreshInSettingsLeavesThePageAlone() throws Exception {
        String made = Sources.main("SettingsActivity");
        ScreensTest.inOrder(made, "side = SideBar.secondary(this, () -> {\n            savedChanged();", "LiveRefresh.run(this, java.util.Collections.emptyList(), r -> followsNow());");
        // Only the services a check asks: one that isn't set up left the pill waiting for a count that never came.
        ScreensTest.inOrder(Sources.main("LiveRefresh"), "list.removeIf(f -> !Provider.usable(f.service));", "== 0) part.run();");
        ScreensTest.inOrder(Sources.main("PhoneLink"), "case \"/twitch/signout\":", "((MultiView) a).updateEndChecks();", "case \"/twitch/player-login\":");
    }

    /** Chat on the website is in the order of the TV's section and its pages. */
    @Test
    public void chatIsInTheTvsOrder() throws Exception {
        store.setChatStats(false);
        store.setChatterHidden(Service.TWITCH, "someone", true);
        List<String> chat = website("chat"), headings = new ArrayList<>(), pages = new ArrayList<>();
        assertEquals("chat's own switches first, in no group", Arrays.asList("liveChat", "chatReplay", "# Position & size"), chat.subList(0, 3));
        for (String c : chat) if (c.startsWith("# ")) headings.add(c.substring(2));
        for (String[] p : SettingsActivity.CHAT_PAGES) pages.add(p[1]);
        assertEquals(pages, headings);
        int at = chat.indexOf("# Messages");
        assertEquals(Arrays.asList("emoteOnly", "bots", "showSupport", "showRemoved", "## Hidden chatters", NameList.HIDDEN.saved, Store.HIDE_HIDDEN_REPLIES), chat.subList(at + 1, at + 8));
        List<String> look = chat.subList(chat.indexOf("# Appearance"), chat.indexOf("# Chat stats"));
        assertTrue(look.toString(), look.contains("chatBadges") && look.contains("chatAvatars") && !look.contains("bots"));
    }

    /** Owner, 2026-12-29: "shouldn't turning off chat collapse all the chat options?" With live chat and chat replay both hidden, only their switches and Chat stats (which counts without a chat on screen) are left. */
    @Test
    public void withNoChatShownItsOptionsGo() throws Exception {
        store.setChatStats(false);
        store.setLiveChat(true);
        store.setChatVisible(false);
        List<String> all = website("chat");
        assertTrue(all.contains("# Messages") && all.contains("chatPosition"));
        store.setLiveChat(false);
        assertEquals(Arrays.asList("liveChat", "chatReplay", "# Chat stats", "chatStats"), website("chat"));
        for (String[] p : SettingsActivity.CHAT_PAGES) assertEquals(p[0], p[0].equals("stats"), SettingsActivity.chatPageOffered(p[0], store));
        store.setChatVisible(true);
        assertEquals("either one brings them back", all, website("chat"));
        // Chat replay is on, but no service shown has any: its switch isn't there to turn it off with.
        for (Service service : Service.values()) Provider.setShown(service, service == Service.ODYSEE);
        assertEquals(Arrays.asList("liveChat", "# Chat stats", "chatStats"), website("chat"));
        assertFalse(SettingsActivity.chatPageOffered("messages", store));
        // The player's Chat menu: a hidden chat's options and list of hidden chatters go too, its stats stay.
        String menu = Sources.main("ChatMenu");
        ScreensTest.inOrder(Sources.method(menu, "    private void liveRows("), "boolean shown = c.live && v.chatWanted(true);", "if (shown && lc != null && !v.merging()) rows.add(optionsRow(true));", "rows.add(stats.row(", "if (shown) namesRow(rows, NameList.HIDDEN,");
        ScreensTest.inOrder(Sources.method(menu, "    private void replayRows("), "boolean shown = v.chatWanted(false);", "if (shown && !v.merging()) rows.add(optionsRow(false));", "rows.add(stats.row(", "if (shown) namesRow(rows, NameList.HIDDEN,");
    }

    /** With only services whose chat has no badges or pictures, and chat beside the video, Appearance had nothing on it and the remote was stuck there. */
    @Test
    public void appearanceIsLeftOutWhenNothingIsOnIt() throws Exception {
        store.setLiveChat(true); // with no chat shown every page but Chat stats goes ({@link #withNoChatShownItsOptionsGo})
        assertTrue(website("chat").contains("# Appearance"));
        for (Service service : Service.values()) Provider.setShown(service, service == Service.ODYSEE || service == Service.VAUGHN || service == Service.BITCHUTE);
        assertFalse(ChatLayout.placedOver(store));
        assertFalse(SettingsActivity.chatPageOffered("look", store));
        assertFalse(website("chat").contains("# Appearance"));
        for (String[] p : SettingsActivity.CHAT_PAGES) if (!p[0].equals("look")) assertTrue(p[0], SettingsActivity.chatPageOffered(p[0], store));
        for (Service service : Service.values()) Provider.setShown(service, service == Service.BITCHUTE);
        assertFalse("nothing to highlight without a chat", SettingsActivity.chatPageOffered("highlights", store));
        assertFalse("no Chat section either", SettingsActivity.sectionOffered(SettingsActivity.CHAT, false));
        assertTrue(website("chat").isEmpty());
        Provider.setShown(Service.ODYSEE, true);
        ChatLayout.setPlace(store, ChatLayout.PLACES[ChatLayout.PLACES.length - 1]);
        assertTrue("over the video it has the background", ChatLayout.placedOver(store) && SettingsActivity.chatPageOffered("look", store));
        assertTrue(website("chat").contains("chatBackground"));
        assertTrue("an open page that emptied goes back to the list", Sources.main("SettingsActivity").contains("page == null || !chatPageOffered(page, store) ? null : pageOf(CHAT_PAGES, page)"));
    }

    /** "indicate that the settings with a service icon will only affect that service" (owner, 2026-12-29): once per page, only where there are icons. */
    @Test
    public void pagesWithServiceIconsSayWhatTheyMean() throws Exception {
        JSONArray groups = WebSettings.json().getJSONArray("groups");
        Set<String> told = new HashSet<>();
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.getJSONObject(i);
            boolean icons = false;
            for (int k = 0; k < g.getJSONArray("items").length(); k++) icons |= g.getJSONArray("items").getJSONObject(k).has("services");
            assertEquals(g.getString("id"), icons, g.has("icons"));
            if (icons) assertEquals("Settings with service icons only affect those services.", g.getString("icons"));
            if (icons) told.add(g.getString("id"));
        }
        assertEquals(new HashSet<>(Arrays.asList("watching", "chat", "channels")), told);
        String page = Sources.main("WebPage"), tv = Sources.main("SettingsActivity");
        assertTrue(page.contains("$('sDesc').innerHTML=esc(g.desc||'')+(g.icons?'<br>'+esc(g.icons):'');"));
        ScreensTest.inOrder(Sources.method(tv, "    private View about(java.util.Map<String, List<Service>> services, String said) {"), "if (services == null) return small(said);", "sayIcons();", "return servicesLines(services, said);");
        ScreensTest.inOrder(Sources.method(tv, "    private void sayIcons() {"), "if (iconsAt < 0) return;", "pane.addView(line, iconsAt);", "iconsAt = -1;");
        assertTrue("every page starts afresh", Sources.method(tv, "    private void title(String t, String sub) {").contains("iconsAt = pane.getChildCount();"));
    }

    /** Every switch says On or Off, in Settings and in the player's menus (owner, 2026-12-29); Shown and Hidden are left where there are three choices. */
    @Test
    public void everySwitchSaysOnOrOff() throws Exception {
        java.util.Map<String, Integer> three = new java.util.TreeMap<>();
        for (java.io.File f : Sources.mainFiles()) {
            String src = Sources.text(f);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"Shown( ›)?\"").matcher(src);
            while (m.find()) three.merge(f.getName(), 1, Integer::sum);
        }
        java.util.Map<String, Integer> left = new java.util.TreeMap<>();
        left.put("ChatStats.java", 1); // not collected, collected and shown, or collected only
        assertEquals(left, three);
        assertEquals("a name that says what On does", "Hide replies and mentions of hidden chatters", SettingsActivity.label("hiddenReplies"));
        String chat = Sources.main("ChatMenu"), maps = Sources.main("SeekMaps"), stats = Sources.main("ChatStats");
        for (String row : new String[]{"store.pinnedMessages(), \"On\", \"Off\"", "!v.store.hideEmoteOnly(), \"On\", \"Off\"", "!v.store.hideBots(), \"On\", \"Off\"", "v.store.showSupport(), \"On\", \"Off\"", "v.store.showRemoved(), \"On\", \"Off\"", "store.highlightRemoved(), \"On\", \"Off\"",
                "v.store.chatAvatars() ? \"On\" : \"Off\"", "v.store.chatBadges() ? \"On\" : \"Off\"", "v.chatWanted(true) ? \"On\" : \"Off\"", "v.chatWanted(false) ? \"On\" : \"Off\"",
                "hides ? \"On\" : \"Off\"", "store.streamerMentions(), \"On\", \"Off\""}) assertTrue(row, chat.contains(row));
        for (String row : new String[]{"store.hypeMap() ? \"On\" : \"Off\"", "store.replaysShown() ? \"On\" : \"Off\"", "store.clipsShown() ? \"On\" : \"Off\"", "store.skipMuted() ? \"On\" : \"Off\""}) assertTrue(row, maps.contains(row));
        assertTrue(stats.contains("store.chatStatsShown() ? \"On\" : \"Off\"") && stats.contains("on() ? \"On\" : \"Off\"") && stats.contains("enabled ? \"On\" : \"Off\""));
        assertEquals("a panel's row and its switch", 2, Sources.count(Sources.main("StreamHealth"), "shown.getAsBoolean() ? \"On\" : \"Off\""));
        assertTrue(Sources.main("WebStream").contains("store.captions() ? \"On\" : \"Off\""));
        // A highlight's row says what its own switch is set to.
        for (boolean on : new boolean[]{false, true}) {
            store.setPinnedMessages(on);
            assertEquals(on ? "On" : "Off", Highlight.PINNED.state(store, ChatMetric.services()));
            store.setHighlightRemoved(on);
            assertEquals(on ? "On" : "Off", Highlight.REMOVED.state(store, ChatMetric.services()));
            store.setStreamerMentions(on);
            assertEquals(on ? "On" : "Off", Highlight.MENTION.state(store, ChatMetric.services()));
        }
        String tv = Sources.main("SettingsActivity");
        // In Settings it is a switch, the same one for every setting, service, and row of Home; a screen reader says On or Off.
        ScreensTest.inOrder(Sources.method(tv, "    private View toggle(View label, View note, boolean value, Setter setter) {"), "return switched(row(label, note, null, () -> {", "setter.set(!value);", "}), value);");
        assertTrue(Sources.method(tv, "    private View switched(View row, boolean on) {").contains("Ui.onOff(this, on)"));
        assertTrue(Sources.method(Sources.main("Ui"), "    static View onOff(Context c, boolean on) {").contains("v.setContentDescription(I18n.t(on ? \"On\" : \"Off\"));"));
        assertTrue("a service too, said once", tv.contains("toggle(name(s.label), small(note), shown,"));
    }

    /** Two or three short choices stand in the row and OK moves on to the next; more, or long ones, stay a list. */
    @Test
    public void aFewShortChoicesStandInTheRow() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void choose(String label, View note, String value, String[] names, String[] icons, int current, java.util.function.IntConsumer pick) {"),
                "Ui.segments(this, names, current) : null;", "pick.accept((current + 1) % names.length);", "rebuild(my);", "return;", "Ui.choiceSheet(this,");
        ScreensTest.inOrder(Sources.method(Sources.main("Ui"), "    static View segments(Context c, String[] names, int current) {"), "if (names.length < 2 || names.length > 3) return null;",
                "if (track.getMeasuredWidth() > dp(c, SEGMENTS_W)) return null;", "I18n.t(names[current])");
    }

    /** Showing or hiding a service brings or takes the sections that are only for some, in the menu of the TV and the website, without opening either anew. */
    @Test
    public void theMenusFollowTheServicesShown() throws Exception {
        Provider.setShown(Service.BITCHUTE, true);
        assertTrue(WebPage.sections().contains("chat") && WebPage.sections().contains("addcategories") && WebPage.sections().contains("homescreen"));
        assertTrue(WebPage.nav().contains("<a href='#chat' data-s=''>"));
        for (Service s : Service.values()) if (s != Service.BITCHUTE) Provider.setShown(s, false);
        assertFalse(WebPage.sections().contains("chat") || WebPage.sections().contains("addcategories"));
        assertTrue(WebPage.sections().contains("services"));
        assertTrue("there to come back", WebPage.nav().contains("<a href='#chat' hidden data-s=''>"));
        assertFalse("the page's own links always show", WebPage.nav().contains("<a href='#stats' hidden"));
        String page = Sources.main("WebPage");
        ScreensTest.inOrder(page, "function renderS(o){", "a.hidden=o.sections.indexOf(a.getAttribute('href').slice(1))<0", "if(open&&open.hidden){location.hash='#services';return}", "o.groups.forEach");
        assertTrue(Sources.main("WebSettings").contains(".put(\"sections\", new JSONArray(WebPage.sections()))"));
        String tv = Sources.main("SettingsActivity");
        ScreensTest.inOrder(Sources.method(tv, "    private void services() {"), "Provider.setShown(s, on);", "listSections();");
        assertTrue("a page is only restored with its section", tv.contains("if (b != null && section.equals(s)) {"));
        // Switches kept the other way round say what is on the screen, and are named by it.
        assertTrue(tv.contains("toggle(\"emoteOnly\", !store.hideEmoteOnly(), on -> store.setHideEmoteOnly(!on));") && tv.contains("toggle(\"bots\", !store.hideBots(), on -> store.setHideBots(!on));"));
        assertTrue(tv.contains("toggle(\"hiddenReplies\", store.hideHiddenReplies(), store::setHideHiddenReplies)"));
    }

    /** A Chinese or Japanese keyboard types its own comma: names parted by it are several, not one long one. */
    @Test
    public void namesArePartedByAnyComma() {
        assertEquals(Arrays.asList("one", "two", "three", "four"), Arrays.asList(Importer.names("one，two、three；four")));
        // Not in what is saved: such a comma can be part of a chatter's name or a phrase, which would come back as two others (review, 2026-12-29).
        for (NameList list : NameList.values()) for (String name : new String[]{"山田、太郎", "你好，世界"}) {
            assertEquals(name, store.setName(list, Service.YOUTUBE, name, true));
            assertTrue(list + " " + name, store.names(list, Service.YOUTUBE).contains(name));
        }
        assertTrue(store.chatterHidden(Service.YOUTUBE, "山田、太郎"));
        assertFalse("another chatter", store.chatterHidden(Service.YOUTUBE, "山田"));
    }

    /** "update the description of hidden channels to be clearer on what it does" (owner, 2026-12-29): what it does, that follows are included, and how; the same with some hidden and on the website. */
    @Test
    public void hiddenChannelsSaysWhatHidingDoes() throws Exception {
        assertTrue(SettingsActivity.HIDDEN_CHANNELS.startsWith("Channels that never appear in lists or pop-ups. "));
        assertTrue(SettingsActivity.HIDDEN_CHANNELS.endsWith("Hold OK on a channel's tile to hide it"));
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "    private void hiddenChannels() {").contains("hidden.isEmpty() ? HIDDEN_CHANNELS : I18n.sentences(I18n.t(HIDDEN_CHANNELS), I18n.t(\"Choose one to unhide it\"))"));
        assertTrue(Sources.main("WebSettings").contains("new Item(\"unhide\", \"Hidden channels\", SettingsActivity.HIDDEN_CHANNELS,"));
        // Each place it names leaves them out.
        assertTrue(Sources.main("Browse").contains("Store.dropHidden(ask.of(p))"));
        assertTrue(Sources.main("GuideActivity").contains("Store.dropHidden(Ui.followedAlphabetical("));
        assertTrue(Sources.main("Alerts").contains("for (Channel c : Store.dropHidden(fresh)) {"));
    }

    /** Descriptions say only what is needed, without commas where that can be helped (owner, 2026-12-29). */
    @Test
    public void descriptionsAreShort() {
        for (String id : SettingsActivity.TEXT.keySet()) {
            String note = SettingsActivity.note(id);
            if (note == null) continue;
            assertFalse(id + ": " + note, note.contains(","));
            assertTrue(id + " is long: " + note, note.length() <= 110);
        }
    }

    /** "Zapping" said nothing to the owner (2026-12-29): hiding a channel is explained in plain words. */
    @Test
    public void nothingIsCalledZapping() throws Exception {
        assertFalse(Sources.i18n().toLowerCase(java.util.Locale.ROOT).contains("zapp"));
    }

    /** Live now's order by the channels' names is called A to Z, as the groups' is (owner, 2026-12-29), on the TV and the website. */
    @Test
    public void theOrderByNameIsCalledAToZ() {
        assertEquals("A to Z", SettingsActivity.liveSortLabel("name"));
        assertTrue(java.util.Arrays.asList(RowOption.of(store, "live").get(0).names).contains("A to Z"));
    }

    /** The menus' panels have an edge and throw a shadow on what is beside them, each drawn once (owner, 2026-12-29). */
    @Test
    public void panelsHaveDepthAndAreDrawnOnce() throws Exception {
        String bar = Sources.main("SideBar"), settings = Sources.main("SettingsActivity");
        assertTrue(bar.contains("view = panel(a, col, Ui.paneBg(a, Ui.PANEL, false, true));"));
        assertTrue(bar.contains("if (content.getBackground() == null && !makesRoom) content.setBackground(Ui.paneBg(a, 0, true, false));"));
        assertTrue("not its list too: one panel over another is drawn for nothing", settings.contains("SideBar.panel(this, list, null);"));
        assertTrue(settings.contains("left.setBackground(Ui.paneBg(this, Ui.SECTION_PANEL, true, true));") && settings.contains("right.setBackground(Ui.paneBg(this, 0, true, false));"));
        assertTrue("the website's too", Sources.main("WebPage").contains("#2a3035 calc(var(--edge) + 1px)"));
    }
}

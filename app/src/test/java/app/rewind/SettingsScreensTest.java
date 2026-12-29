package app.rewind;

import org.junit.After;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.AbstractMap;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

import static org.junit.Assert.*;

/** Settings and Stats, on the TV and on the phone & computer page: what's offered, what's counted, what's kept. */
public class SettingsScreensTest {
    private final Locale deviceLocale = Locale.getDefault();

    /** Another class may have left it worked out: each test here starts from nothing. */
    @org.junit.Before public void fresh() {
        Stats.OldCategories.reset();
    }

    @After public void restore() {
        Locale.setDefault(deviceLocale);
        I18n.use(Collections.emptyMap(), "en");
        Stats.OldCategories.reset();
    }

    @Test public void heldVerticalKeysStopAtBothEndsOfTheSettingsMenu() {
        int row = 1;
        assertEquals(2, SideBar.nextEntry(row, 4, true));
        for (int i = 0; i < 20; i++) row = SideBar.nextEntry(row, 4, true);
        assertEquals(3, row);
        assertEquals(2, SideBar.nextEntry(row, 4, false));
        for (int i = 0; i < 20; i++) row = SideBar.nextEntry(row, 4, false);
        assertEquals(0, row);
        assertEquals(0, SideBar.nextEntry(0, 1, true));
    }

    @Test public void closingChoiceOrSelectingCheckedValueLeavesPaneAndSettingAlone() {
        StringBuilder calls = new StringBuilder();
        SettingsActivity.Choice choice = new SettingsActivity.Choice(2,
                index -> calls.append("set ").append(index), () -> calls.append(" refresh"));
        choice.close();
        assertEquals("", calls.toString());
        choice.select(2);
        choice.close();
        assertEquals("", calls.toString());
        choice.select(0);
        choice.close();
        assertEquals("set 0 refresh", calls.toString());
    }

    // ---------------- settings only where a shown service can use them ----------------

    private static boolean offered(String id, Service... shown) {
        Set<Service> on = shown.length == 0 ? EnumSet.noneOf(Service.class) : EnumSet.copyOf(Arrays.asList(shown));
        return SettingGates.offered(id, on::contains);
    }

    @Test public void captionsOnlyWithYouTube() {
        assertTrue(offered("captions", Service.YOUTUBE));
        assertFalse(offered("captions", Service.KICK, Service.TWITCH, Service.RUMBLE, Service.ODYSEE, Service.BITCHUTE, Service.VAUGHN));
    }

    @Test public void chatReplayOnlyWithKickTwitchOrYouTube() {
        assertTrue(offered("chatReplay", Service.KICK));
        assertTrue(offered("chatReplay", Service.TWITCH));
        assertTrue(offered("chatReplay", Service.YOUTUBE));
        assertFalse(offered("chatReplay", Service.RUMBLE, Service.ODYSEE, Service.BITCHUTE, Service.VAUGHN));
    }

    /** Only Twitch mutes portions of past streams for copyright and says where. */
    @Test public void skipMutedOnlyWithTwitch() {
        assertTrue(offered("skipMuted", Service.TWITCH));
        assertFalse(offered("skipMuted", Service.KICK, Service.YOUTUBE, Service.RUMBLE, Service.ODYSEE, Service.BITCHUTE, Service.VAUGHN));
    }

    @Test public void addChannelsBoxOnlyForShownServices() {
        assertTrue(offered("add:RUMBLE", Service.RUMBLE));
        assertFalse(offered("add:RUMBLE", Service.KICK, Service.TWITCH));
        assertFalse(offered("add:NOSUCH", Service.values()));
    }

    @Test public void settingsForEveryServiceAreAlwaysOffered() {
        assertTrue(offered("lowMemory"));
        assertTrue(offered("liveChat", Service.VAUGHN));
    }

    /** The TV's Settings and the page's ask the same question, so neither lists a row the other leaves out. */
    @Test public void tvAndPageGateTheSameSettings() throws Exception {
        String tv = Sources.main("SettingsActivity"), page = Sources.main("WebSettings");
        for (String id : new String[]{"captions", "chatReplay", "hypeMap", "clipsShown", "replaysShown", "skipMuted", "seekBar"}) {
            assertTrue("TV " + id, tv.contains("SettingGates.offered(\"" + id + "\")"));
            assertTrue("page " + id, page.contains("SettingGates.offered(\"" + id + "\")"));
        }
        // The highlights (removed messages among them: only Twitch has those) ask one question of their own on both.
        assertTrue(tv.contains("for (Highlight h : Highlight.values()) if (h.offered(Provider::shown)) {"));
        assertTrue(page.contains("if (!h.offered(Provider::shown)) continue;"));
        assertTrue(Highlight.REMOVED.offered(s -> s == Service.TWITCH));
        assertFalse(Highlight.REMOVED.offered(s -> s == Service.KICK));
        assertTrue(tv.contains("if (SettingGates.offered(\"add:\" + s.name())) namesRow(s)"));
    }

    // ---------------- the last two weeks, by the calendar ----------------

    private static List<String> days(String now, int n) throws Exception {
        TimeZone tz = TimeZone.getTimeZone("America/New_York");
        SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        in.setTimeZone(tz);
        long[] t = Stats.Days.last(n, in.parse(now).getTime(), tz);
        String[] out = new String[t.length];
        for (int i = 0; i < t.length; i++) out[i] = Stats.Days.key(t[i], tz);
        return Arrays.asList(out);
    }

    /** 8 March 2026 was 23 hours long in New York: counting back in 24-hour steps from just after midnight skips it. */
    @Test public void noDayIsSkippedWhenClocksGoForward() throws Exception {
        assertEquals(Arrays.asList("2026-03-02", "2026-03-03", "2026-03-04", "2026-03-05", "2026-03-06", "2026-03-07", "2026-03-08",
                "2026-03-09", "2026-03-10", "2026-03-11", "2026-03-12", "2026-03-13", "2026-03-14", "2026-03-15"), days("2026-03-15 00:30", 14));
    }

    /** 1 November 2026 was 25 hours long there: 24-hour steps from late evening land on it twice. */
    @Test public void noDayComesTwiceWhenClocksGoBack() throws Exception {
        assertEquals(Arrays.asList("2026-10-26", "2026-10-27", "2026-10-28", "2026-10-29", "2026-10-30", "2026-10-31", "2026-11-01",
                "2026-11-02", "2026-11-03", "2026-11-04", "2026-11-05", "2026-11-06", "2026-11-07", "2026-11-08"), days("2026-11-08 23:30", 14));
    }

    @Test public void theTvAndThePageTakeTheirDaysFromOnePlace() throws Exception {
        String stats = Sources.main("Stats"), tv = Sources.main("StatsActivity");
        assertFalse(stats.contains("(13 - i) * 86_400_000L"));
        assertFalse(tv.contains("86_400_000L"));
        assertTrue(tv.contains("Stats.blocks()"));
        assertTrue(Sources.method(stats, "    static String pageHtml() {").contains("blocks()"));
    }

    @Test public void statsRefreshSamplesBeforeCheckingIfRedrawIsNeeded() throws Exception {
        String tv = Sources.method(Sources.main("StatsActivity"), "private void build() {");
        int sample = tv.indexOf("Stats.sampleData()");
        assertTrue(sample >= 0 && sample < tv.indexOf("Stats.get(\"net:total\")"));
        String stats = Sources.main("Stats");
        assertFalse(Sources.method(stats, "static List<Block> blocks()").contains("sampleData()"));
        assertTrue(Sources.method(stats, "static String pageHtml()").contains("sampleData()"));
    }

    // ---------------- stats ----------------

    /** A total kept under a name that isn't a service (one since removed) used to be drawn as a Kick bar on the TV. */
    @Test public void aTotalOfNoServiceGetsNoBar() {
        List<Map.Entry<String, Long>> totals = Arrays.asList(new AbstractMap.SimpleEntry<>("TWITCH", 600_000L),
                new AbstractMap.SimpleEntry<>("GONE", 300_000L));
        List<Stats.Block> bars = Stats.serviceBars(totals, 600_000L, 1_200_000L, false);
        assertEquals(1, bars.size());
        assertEquals(Service.TWITCH, bars.get(0).service);
        assertEquals("Twitch", bars.get(0).text);
        assertEquals(600_000L, bars.get(0).value);
        assertEquals("10 m · 50%", bars.get(0).shown);
    }

    /** Saved stats of an hour on Twitch and one on Kick, with the channel and category watched there. */
    private static void withStats(Runnable test) {
        android.content.Context before = Provider.app;
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        Stats.clearPending();
        try {
            String today = Stats.day(System.currentTimeMillis());
            app.file("stats").edit().putLong("total", 7_200_000L).putLong("day:" + today, 7_200_000L)
                    .putLong("svc:TWITCH", 3_600_000L).putLong("svc:KICK", 3_600_000L)
                    .putLong("dsvc:" + today + "|TWITCH", 3_600_000L).putLong("dsvc:" + today + "|KICK", 3_600_000L)
                    .putLong("net:total", 3_000_000L).putLong("net:svc:TWITCH", 2_000_000L).putLong("net:chat", 1_000_000L)
                    .putLong("ch:TWITCH:7", 3_600_000L).putString("chn:TWITCH:7", "Chess Hall")
                    .putLong("cats:KICK|Music", 3_600_000L).putLong("cat:Old", 60_000L).apply();
            test.run();
        } finally {
            Stats.clearPending();
            Provider.app = before;
        }
    }

    private static Stats.Block barNamed(String text) {
        for (Stats.Block k : Stats.blocks()) if (k.kind == Stats.Block.BAR && k.text.equals(text)) return k;
        throw new AssertionError("no bar named " + text);
    }

    /** A service's own bars say its name beside its icon; a channel's or category's keep theirs, with the icon of where it was. */
    @Test public void statsBarsCarryTheServiceAndItsName() {
        withStats(() -> {
            java.util.List<String> own = new java.util.ArrayList<>();
            for (Stats.Block k : Stats.blocks()) {
                if (k.kind != Stats.Block.BAR) continue;
                assertFalse("every bar has a name", k.text.isEmpty());
                for (Service s : Service.values()) if (k.text.equals(s.label)) {
                    assertEquals(s, k.service);
                    own.add(k.text);
                }
            }
            java.util.Collections.sort(own);
            assertEquals("data used on Twitch, time on Twitch and on Kick", java.util.Arrays.asList("Kick", "Twitch", "Twitch"), own);
            assertEquals(Service.TWITCH, barNamed("Chess Hall").service);
            assertEquals(Service.KICK, barNamed("Music").service);
            assertNull("time saved before services were kept", barNamed("Old").service);
            assertNull(barNamed("Chat").service);
        });
    }

    /** The website's legend and bars show the icon and then the name, once: a failed icon leaves just the name. */
    @Test public void theWebsiteStatsShowIconAndServiceName() {
        withStats(() -> {
            String html = Stats.html(Stats.blocks()), twitch = "/favicon/TWITCH' alt='' onerror='this.remove()'>Twitch</span>";
            assertTrue(html.contains("<span class=n><img class=sv-ic src='/sidestream" + twitch));
            assertTrue("a channel keeps its own name after its icon, which names the service if it can't load",
                    html.contains("title='Twitch' data-l='Twitch' data-c='#9146FF' data-t='#FFFFFF' onerror='svErr(this)'>Chess Hall</span>"));
            assertTrue(Sources.page().contains("function svErr(img)"));
            // The page answers at both addresses; every icon, with or without its service's name, has to be found from either.
            java.util.regex.Matcher src = java.util.regex.Pattern.compile("<img class=sv-ic src='([^']*)/([A-Z]+)'").matcher(html);
            int icons = 0;
            while (src.find()) {
                icons++;
                for (String page : new String[]{"http://192.168.1.20:13390/sidestream", "http://192.168.1.20:13390/sidestream/"})
                    assertEquals("http://192.168.1.20:13390/sidestream/favicon/" + src.group(2),
                            java.net.URI.create(page).resolve(src.group(1) + "/" + src.group(2)).toString());
            }
            assertTrue("bars, legends and the channel's", icons >= 6);
            String legend = html.substring(html.indexOf("<div class=st-legend>"));
            legend = legend.substring(0, legend.indexOf("</div>"));
            assertTrue(legend.contains(twitch));
            assertTrue(legend.contains("/favicon/KICK' alt='' onerror='this.remove()'>Kick</span>"));
        });
    }

    /** The TV draws what each bar and legend part carries: the shared icon and the name for a service, words for the rest. */
    @Test public void theTvStatsDrawIconAndServiceName() throws Exception {
        String tv = Sources.main("StatsActivity"), bar = Sources.method(tv, "    private void bar(Stats.Block k) {");
        assertTrue(bar.contains("k.service != null ? Ui.serviceNamed(this, k.service, name) : name"));
        String chart = Sources.method(tv, "    private void columns(Stats.Stacks st, String[] labels) {");
        assertTrue(chart.contains("s != null ? Ui.serviceLabel(this, s, 13, Ui.MUTED, false)"));
        assertTrue("on one line when it fits", chart.contains("Flow legend = new Flow(this, ") && chart.contains("legend.addView(part);"));
    }

    /** A chart's legend takes another line only when even small gaps don't keep it on one. */
    @Test public void aLegendStaysOnOneLineWhenItFits() {
        int[] three = {100, 100, 100};
        assertEquals("room to spare: the usual gap", 18, Flow.gap(three, 400, 8, 18));
        assertEquals("just fits", 18, Flow.gap(three, 336, 8, 18));
        assertEquals("drawn in to fit", 12, Flow.gap(three, 325, 8, 18));
        assertEquals("as small as it gets", 8, Flow.gap(three, 316, 8, 18));
        assertEquals("no gap is enough: the usual one, on more lines", 18, Flow.gap(three, 315, 8, 18));
        assertEquals("wider than the room even without gaps", 18, Flow.gap(three, 250, 8, 18));
        assertEquals(18, Flow.gap(new int[]{100}, 50, 8, 18));
        assertArrayEquals("the last one ends right at the edge", new int[]{0, 0, 0}, Flow.lines(three, 316, 8));
        assertArrayEquals(new int[]{0, 0, 1}, Flow.lines(three, 315, 18));
        assertArrayEquals(new int[]{0, 1, 2}, Flow.lines(three, 200, 18));
        assertArrayEquals("one too wide for any line still gets one", new int[]{0, 1}, Flow.lines(new int[]{300, 100}, 200, 18));
    }

    /** Every line of a legend is in the middle under its chart, on the TV and on the phone page. */
    @Test public void aLegendIsCentred() throws Exception {
        assertArrayEquals("40 left on each side", new int[]{40, 150, 260}, Flow.starts(new int[]{100, 100, 100}, new int[]{0, 0, 0}, 400, 10));
        assertArrayEquals("the second line on its own", new int[]{20, 130, 75}, Flow.starts(new int[]{100, 100, 100}, new int[]{0, 0, 1}, 250, 10));
        assertArrayEquals("too wide: from the edge", new int[]{0}, Flow.starts(new int[]{300}, new int[]{0}, 200, 10));
        assertTrue(Sources.method(Sources.main("Flow"), "    protected void onLayout(boolean changed, int l, int t, int r, int b)").contains("getPaddingLeft() + start[i]"));
        assertTrue(Sources.page().contains(".st-legend{display:flex;flex-wrap:wrap;justify-content:center;"));
    }

    private static Map<String, Object> progress() {
        Map<String, Object> p = new HashMap<>();
        p.put("KICK:1", "{\"category\":\"Chess\"}");
        p.put("TWITCH:2", "{\"category\":\"Just Chatting\"}");
        p.put("KICK:3", "{\"category\":\"Just Chatting\"}");
        return p;
    }

    @Test public void oldCategoriesMoveToTheOnlyServiceTheyWereSeenOn() {
        Map<String, String> moves = Stats.OldCategories.moves(Arrays.asList("cat:Chess", "cat:Just Chatting", "cat:Unknown", "total"), SettingsScreensTest::progress);
        assertEquals(Collections.singletonMap("cat:Chess", "cats:KICK|Chess"), moves);
    }

    /** "Just Chatting" stays an old entry for good: the saved positions aren't all read again for it on every visit. */
    /** The positions they're looked up in include the playing streams' newest, not yet moved into the big file. */
    @Test public void oldCategoriesSeeTheNewestPositions() {
        android.content.Context before = Provider.app;
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        try {
            app.file("progress").edit().putString("twitch:1", "old").putString("kick:2", "kept").commit();
            app.file("playing").edit().putString("twitch:1", "newer").putString("youtube:3", "new").commit();
            Map<String, ?> all = Stats.positions();
            assertEquals(3, all.size());
            assertEquals("newer", all.get("twitch:1"));
            assertEquals("kept", all.get("kick:2"));
            assertEquals("new", all.get("youtube:3"));
        } finally {
            Provider.app = before;
        }
    }

    @Test public void savedPositionsAreReadOncePerRunForOldCategories() {
        int[] reads = {0};
        java.util.function.Supplier<Map<String, ?>> counting = () -> {
            reads[0]++;
            return progress();
        };
        List<String> keys = Arrays.asList("cat:Just Chatting", "total");
        Stats.OldCategories.moves(keys, counting);
        Stats.OldCategories.moves(keys, counting);
        Stats.OldCategories.moves(keys, counting);
        assertEquals(1, reads[0]);
        Stats.OldCategories.reset(); // a backup was restored
        Stats.OldCategories.moves(keys, counting);
        assertEquals(2, reads[0]);
    }

    @Test public void noOldCategoriesNoRead() {
        int[] reads = {0};
        Stats.OldCategories.moves(Arrays.asList("cats:KICK|Chess", "total"), () -> {
            reads[0]++;
            return progress();
        });
        assertEquals(0, reads[0]);
    }

    // ---------------- typed text ----------------

    /** Flipping a switch draws the settings again: a name typed under Hidden chatters and not saved yet is still there. */
    @Test public void typedTextOutlivesARebuild() {
        SettingsActivity.Drafts d = new SettingsActivity.Drafts();
        assertEquals("alice", d.show("hiddenChatters", "alice")); // as saved
        d.keep("hiddenChatters", "alice, bo");                    // typed, then a switch is flipped
        assertEquals("alice, bo", d.show("hiddenChatters", "alice"));
        assertEquals("", d.show("add:KICK", ""));                 // other boxes are their own
    }

    @Test public void savedTextIsNoDraft() {
        SettingsActivity.Drafts d = new SettingsActivity.Drafts();
        d.show("hiddenChatters", "alice");
        d.keep("hiddenChatters", "alice"); // nothing typed
        assertEquals("alice, carol", d.show("hiddenChatters", "alice, carol")); // changed from the phone meanwhile
        d.keep("hiddenChatters", "x");
        d.done("hiddenChatters"); // Save pressed
        assertEquals("alice, carol", d.show("hiddenChatters", "alice, carol"));
    }

    // ---------------- background work ----------------

    /** Imports wait on the services: on the screen's single thread they held up History & storage's "Loading…". */
    @Test public void importsDoNotQueueOnTheSettingsThread() throws Exception {
        String tv = Sources.main("SettingsActivity");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\w+(?:\\.\\w+)?)\\(\\(\\) -> \\{[^\\n]*\\n\\s*(?:String msg|Outcome done) = Importer\\.").matcher(tv);
        int found = 0;
        while (m.find()) {
            found++;
            assertEquals("Workers.run", m.group(1));
        }
        assertEquals(2, found); // names typed in, and the Twitch account's follows
    }

    // ---------------- translations ----------------

    private static byte[] tsv(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test public void oneLanguageIsReadFromTheFile() {
        byte[] file = tsv("# English, then es fr de\nHome\tInicio\tAccueil\tStart\n\nSearch & browse\tBuscar\t\tSuchen & entdecken\r\n"
                + "Stats\tEstadísticas\nMulti-view · 字\tMulti-vista · 字\tMulti-vue\tMulti-View · 字");
        Map<String, String> es = new HashMap<>();
        es.put("Home", "Inicio");
        es.put("Search & browse", "Buscar");
        es.put("Stats", "Estadísticas");
        es.put("Multi-view · 字", "Multi-vista · 字");
        assertEquals(es, I18n.parse(file, 0));
        Map<String, String> fr = new HashMap<>();
        fr.put("Home", "Accueil"); // an empty cell and a short line keep the English
        fr.put("Multi-view · 字", "Multi-vue");
        assertEquals(fr, I18n.parse(file, 1));
        Map<String, String> de = new HashMap<>();
        de.put("Home", "Start");
        de.put("Search & browse", "Suchen & entdecken"); // without the line's \r
        de.put("Multi-view · 字", "Multi-View · 字");
        assertEquals(de, I18n.parse(file, 2));
        assertTrue(I18n.parse(file, 3).isEmpty());
        assertTrue(I18n.parse(new byte[0], 0).isEmpty());
    }

    /** The real file: every row has all 12 languages, so each column gives as many entries as there are rows. */
    @Test public void everyColumnOfTheRealFileIsRead() throws Exception {
        String text = Sources.i18n();
        int rows = 0;
        String thai = null;
        for (String line : text.split("\n")) {
            if (line.isEmpty() || line.startsWith("#")) continue;
            rows++;
            if (line.startsWith("Home\t")) thai = line.split("\t", -1)[11];
        }
        assertTrue(rows > 500);
        for (int col = 0; col < 12; col++) assertEquals("column " + col, rows, I18n.parse(tsv(text), col).size());
        assertEquals(thai, I18n.parse(tsv(text), 10).get("Home"));
    }

    /** A heading in capitals: translated first (the table has "Streams", not "STREAMS"), then by the menu language's rules, not the TV's. */
    @Test public void headingsAreTranslatedThenCapitalised() throws Exception {
        Locale.setDefault(new Locale("tr")); // a TV set to Turkish, where i becomes İ
        I18n.use(Collections.singletonMap("Streams", "Flux directs"), "fr");
        assertEquals("FLUX DIRECTS", I18n.upper("Streams"));
        assertEquals("THIS STREAM · DEMO", I18n.upper("This stream · Demo")); // no row: English, in capitals all the same
        String sheet = Sources.main("Sheet");
        assertFalse(sheet.contains("toUpperCase(java.util.Locale.getDefault())"));
        assertTrue(sheet.contains("Ui.caps(a, r.title)")); // menu headings go through the shared label…
        assertTrue(Sources.main("Ui").contains("TextView t = rawText(c, I18n.upper(en), 13, MUTED, true);")); // …which capitalises this way
    }

    // ---------------- the menu ----------------

    /** Every D-pad step on Home reports the focus to the menu: closed and staying closed, it has nothing to lay out. */
    @Test public void theMenuIsOnlyLaidOutWhenItOpensOrCloses() throws Exception {
        String body = Sources.method(Sources.main("SideBar"), "    void focusChanged(View now) {");
        assertTrue(body.contains("if (on != open) setOpen(on);"));
        assertEquals(1, Sources.count(body, "setOpen("));
    }

    /** Held ▼ on the last row (or ▲ on the first) leaves the highlight there: it used to flash on the section list. */
    @Test
    public void aHeldKeyPastTheLastRowStaysInTheSettings() throws Exception {
        String keys = Sources.method(Sources.main("SettingsActivity"), "public boolean dispatchKeyEvent(");
        int inPane = keys.indexOf("Ui.isInside(f, pane)"), look = keys.indexOf(".findNextFocus(pane, f, k == KeyEvent.KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN : View.FOCUS_UP) == null) {");
        assertTrue(inPane > 0 && look > inPane);
        String past = keys.substring(look, keys.indexOf("}", look));
        int scrolls = past.indexOf("super.dispatchKeyEvent(e);");
        assertTrue("a note below the last row still scrolls in", scrolls > 0 && !past.contains("return super"));
        assertTrue("and Android looks no further", past.indexOf("return true;") > scrolls);
    }

    /** Under its title, About & updates says which Sidestream this is and nothing more, on the TV and on the page alike (owner, 2026-12-26). */
    @Test public void aboutShowsOnlyTheVersionUnderItsTitle() throws Exception {
        String page = WebPage.render(Collections.singletonMap("VERSION", "2031.4.2"));
        int at = page.indexOf("<section class=tab id=t_about>");
        assertEquals("the page: the title, the version, then the first group",
                "<section class=tab id=t_about><h1>About &amp; updates</h1><p class=desc>Sidestream 2031.4.2</p>",
                page.substring(at, page.indexOf("<div class=grp>", at)).trim());
        String about = Sources.method(Sources.main("SettingsActivity"), "private void about()");
        String top = about.substring(0, about.indexOf("link(\"Check for updates\""));
        assertTrue("the TV: a title with no line of its own", top.contains("title(\"About & updates\", null);"));
        assertTrue("then the version, as it is in every language", top.contains("under(Ui.rawText(this, \"Sidestream \" + BuildConfig.VERSION_NAME,"));
        assertEquals("and no other text above the first row", 0, Sources.count(top, "I18n."));
        assertEquals(1, Sources.count(top, "Ui.rawText(") + Sources.count(top, "Ui.text("));
        for (String row : Sources.i18n().split("\n"))
            assertFalse("no translations kept for a text that's gone: " + row.split("\t")[0], row.startsWith("Sidestream %s ·"));
    }

    /** About & updates links to the project's page: a code to scan on the TV, a link to follow on the phone page (owner, 2026-12-28). */
    @Test public void aboutLinksToTheProjectOnGitHub() throws Exception {
        assertEquals("github.com/hcallen/Sidestream", Updater.PROJECT);
        String about = Sources.method(Sources.main("SettingsActivity"), "private void about()").replaceAll("\\s+", " ");
        assertTrue("the TV: what it is for under its name, OK shows its address and code", about.contains("link(\"Sidestream on GitHub\", \"Report a problem or suggest a feature\", "
                + "() -> Sheet.qr(this, \"Sidestream on GitHub\", Updater.PROJECT, \"https://\" + Updater.PROJECT, null));"));
        String page = WebPage.render(Collections.singletonMap("PROJECT", Updater.PROJECT));
        String tab = page.substring(page.indexOf("<section class=tab id=t_about>"));
        tab = tab.substring(0, tab.indexOf("</section>"));
        assertTrue("the page: opens beside it, in a new tab", tab.contains("<a class=rowi href='https://github.com/hcallen/Sidestream' target=_blank rel=noopener>"
                + "<span><b>Sidestream on GitHub</b><small>Report a problem or suggest a feature</small></span>"));
        assertTrue("and the address is filled in when the TV makes the page", Sources.main("WebPage").contains("vars.put(\"PROJECT\", Updater.PROJECT);"));
    }
}

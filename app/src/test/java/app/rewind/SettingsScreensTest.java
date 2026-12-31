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

    /**
     * "incorporate the service icons for settings that are only applicable to a few services or just one service instead of
     * writing the service names" (owner, 2026-12-29): on the TV and the website, from the list that says where it's offered.
     */
    @Test public void settingsForAFewServicesShowTheirIcons() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        try {
            assertEquals(Arrays.asList(Service.YOUTUBE), SettingGates.icons("captions"));
            assertEquals(Arrays.asList(Service.TWITCH), SettingGates.icons("liveRaid"));
            assertEquals(Arrays.asList(Service.KICK, Service.TWITCH, Service.YOUTUBE), SettingGates.icons("chatReplay"));
            assertEquals(Arrays.asList(Service.KICK, Service.ODYSEE, Service.RUMBLE, Service.YOUTUBE), SettingGates.icons(Store.PINNED_MESSAGES));
            assertNull("for every service: no icons", SettingGates.icons("lowMemory"));
            // Streamer mentions had none (owner, 2026-12-29): they are found in every chat, and BitChute has no chat.
            for (String id : new String[]{"liveChat", "chatPosition", "chatWidth", "chatSize", "chatBackground", "emoteOnly", "bots", "hiddenReplies", "chatStats", "chatStatsShown", "chatStatsPosition", "chatStatsKeep", "streamerMentions", "highlightWords"})
                assertEquals(id, Arrays.asList(Service.KICK, Service.ODYSEE, Service.RUMBLE, Service.TWITCH, Service.VAUGHN, Service.YOUTUBE), SettingGates.icons(id));
            for (Highlight h : Highlight.values()) assertTrue(h.name(), Sources.method(Sources.main("SettingsActivity"), "    private View about(Highlight h) {")
                    .contains(h == Highlight.WORD ? "about(SettingGates.iconRows(\"highlightWords\"), highlightNote(h))" : "case " + h.name() + ": return about("));
            // "see which ones should have service icons that are currently missing" (owner, 2026-12-29).
            List<Service> notVaughn = Arrays.asList(Service.BITCHUTE, Service.KICK, Service.ODYSEE, Service.RUMBLE, Service.TWITCH, Service.YOUTUBE);
            for (String id : new String[]{"maxQuality", "seekStep", "autoNext"}) assertEquals(id, notVaughn, SettingGates.icons(id));
            assertEquals("a live Kick recording stops where it was opened", Arrays.asList(Service.RUMBLE, Service.TWITCH, Service.YOUTUBE), SettingGates.icons("catchUp"));
            assertTrue(Sources.main("NativeStream").contains("snapshot = video.live && video.service == Service.KICK;") && Sources.main("NativeStream").contains("if (growing() && !atLiveEdge()) rows.add(new Sheet.Row(\"🏃  Catch up to live\""));
            assertEquals(Arrays.asList(Service.KICK, Service.ODYSEE, Service.RUMBLE, Service.TWITCH, Service.YOUTUBE), SettingGates.icons("showSupport"));
            for (String id : new String[]{"evenVolume", "autoRecover", "liveEnd", "healthShown", "deviceShown", "liveCheck", "liveRefreshInfo", "liveCheckedInfo", "alerts", "watchTogether", "liveSort", "cacheMax", "autoUpdate"})
                assertNull(id + " is for every service", SettingGates.icons(id));
            assertNull("its switch above it has them", SettingGates.icons("removedColor"));
            Provider.setShown(Service.KICK, false);
            assertEquals("only of services that are shown", Arrays.asList(Service.TWITCH, Service.YOUTUBE), SettingGates.icons("chatReplay"));
        } finally {
            Provider.app = before;
        }
        // No description names a service: the icons do (owner, 2026-12-29: "remove any service names if they don't have to be there"). Kicks are what viewers send.
        List<String> said = new java.util.ArrayList<>();
        for (String id : SettingsActivity.TEXT.keySet()) said.add(SettingsActivity.note(id));
        for (String[] p : SettingsActivity.CHAT_PAGES) said.add(p[2]);
        for (ChatMetric m : ChatMetric.values()) said.add(m.settingNote());
        for (Highlight h : Highlight.values()) said.add(SettingsActivity.highlightNote(h));
        for (NameList l : NameList.values()) said.add(l.note);
        said.addAll(Arrays.asList(SettingsActivity.STAT_ROWS[2], SettingsActivity.HIDDEN_CHATTERS[2], SettingsActivity.HIDDEN_CHANNELS));
        for (String text : said) for (Service s : Service.values())
            if (text != null) assertFalse(text, text.replace("Kicks", "").contains(s.label));
        String tv = Sources.main("SettingsActivity");
        ScreensTest.inOrder(Sources.method(tv, "    private View about(String id) {"), "return about(SettingGates.iconRows(id), note(id));");
        for (String id : new String[]{"captions", "chatReplay", "hypeMap", "clipsShown", "replaysShown", "skipMuted", "chatBadges", "chatAvatars", "streamersOnly", "inactiveVideos"})
            assertTrue(id, tv.contains("toggle(\"" + id + "\", "));
        assertTrue(tv.contains("choose(\"liveRaid\", ") && tv.contains("choose(\"removedMessages\", ") && tv.contains("toggle(Store.PINNED_MESSAGES, ") && tv.contains("about(\"findInactive\")"));
        assertTrue(Sources.main("WebSettings").contains("services = SettingGates.iconRows(id);"));
    }

    /**
     * "Maybe say which services it works in live chat and which work in replays?" (owner, 2026-12-29): a row of icons for
     * each where they differ, one row without words where every service has the setting wherever it has the chat.
     */
    @Test public void chatSettingsSayWhereTheyWorkInARowForEachKindOfChat() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        try {
            String every = "[KICK, ODYSEE, RUMBLE, TWITCH, VAUGHN, YOUTUBE]";
            for (String id : new String[]{"chatSize", "emoteOnly", "bots"}) assertEquals(id, "{Live chat=" + every + ", Chat replay=[KICK, TWITCH]}", SettingGates.iconRows(id).toString());
            assertEquals("{Live chat=[KICK, ODYSEE, RUMBLE, TWITCH, YOUTUBE], Chat replay=[TWITCH, YOUTUBE]}", SettingGates.iconRows("showSupport").toString());
            for (String id : new String[]{"streamerMentions", "highlightWords"}) assertEquals(id, "{Live chat=" + every + ", Chat replay=[KICK]}", SettingGates.iconRows(id).toString());
            assertEquals("YouTube's own chat replay has them, its live chat here doesn't", "{Live chat=[KICK, RUMBLE, TWITCH], Chat replay=[KICK, TWITCH, YOUTUBE]}", SettingGates.iconRows("chatBadges").toString());
            assertEquals("Rumble has no chat replay here", "{Live chat=[RUMBLE, YOUTUBE], Chat replay=[YOUTUBE]}", SettingGates.iconRows("chatAvatars").toString());
            assertEquals("told of live only", "{Live chat=[TWITCH]}", SettingGates.iconRows("removedMessages").toString());
            assertEquals("{Live chat=[KICK, ODYSEE, RUMBLE, YOUTUBE]}", SettingGates.iconRows(Store.PINNED_MESSAGES).toString());
            for (String id : new String[]{"liveChat", "chatPosition", "chatWidth", "chatBackground", "hiddenReplies", "chatStats"}) assertEquals(id, "{=" + every + "}", SettingGates.iconRows(id).toString());
            assertEquals("{=[KICK, TWITCH, YOUTUBE]}", SettingGates.iconRows("chatReplay").toString());
            assertNull(SettingGates.iconRows("lowMemory"));
            // What the player offers says the same: badges by the stream, support by the chat's own words.
            for (Service s : Service.values()) {
                assertEquals(s.label, Support.inChat(s, true), SettingGates.iconRows("showSupport").get("Chat replay").contains(s));
                assertEquals(s.label, Support.inChat(s, false), SettingGates.iconRows("showSupport").get("Live chat").contains(s));
            }
            assertTrue(Sources.method(Sources.main("StreamView"), "    boolean hasBadges() {").contains("service() == Service.KICK || service() == Service.TWITCH || service() == Service.RUMBLE;"));
            for (Service s : new Service[]{Service.KICK, Service.TWITCH}) Provider.setShown(s, false);
            assertEquals("no row without an icon in it", "{Live chat=[ODYSEE, RUMBLE, VAUGHN, YOUTUBE]}", SettingGates.iconRows("bots").toString());
        } finally {
            Provider.app = before;
        }
        String tv = Sources.method(Sources.main("SettingsActivity"), "    private View servicesLines(");
        ScreensTest.inOrder(tv, "for (java.util.Map.Entry<String, List<Service>> e : services.entrySet()) {", "if (!e.getKey().isEmpty()) {", "Ui.text(this, e.getKey(), Sp.SMALL,", "for (String s : SettingGates.CHATS) widest", "for (Service s : e.getValue()) {", "lines.addView(icons);", "lines.addView(said);");
        for (String words : SettingGates.CHATS) assertTrue(words, Sources.i18n().contains("\n" + words + "\t"));
    }

    /** A setting that does something in past streams alone says so within its sentence, not in brackets before it (owner, 2026-12-29). */
    @Test public void settingsForPastStreamsSaySoInTheirSentence() throws Exception {
        for (String id : new String[]{"chatReplay", "hypeMap", "clipsShown", "skipMuted"}) assertTrue(id, SettingsActivity.note(id).contains("a past stream"));
        // Posted videos end and are moved through too (owner, 2026-12-29: "Yes").
        assertTrue(SettingsActivity.note("autoNext").startsWith("When a past stream or video ends"));
        assertTrue(SettingsActivity.note("seekStep").endsWith("in past streams and videos"));
        for (String id : SettingsActivity.TEXT.keySet()) if (SettingsActivity.note(id) != null) assertFalse(id, SettingsActivity.note(id).startsWith("("));
        // The TV and the website show the description as it is, with nothing put in front of it.
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "    private View about(String id) {").contains("return about(SettingGates.iconRows(id), note(id));"));
        assertTrue(Sources.main("WebSettings").contains("if (it.note != null) o.put(\"note\", WebWords.t(it.note));"));
    }

    /** Where to find a setting while watching isn't said in Settings, nor on the website (owner, 2026-12-29). */
    @Test public void descriptionsDontPointToTheOptions() throws Exception {
        for (String[] t : SettingsActivity.TEXT.values()) assertFalse(t[1], t[1] != null && t[1].contains("(Hold OK)"));
        assertFalse(Sources.main("SettingsActivity").contains("(Hold OK)") || Sources.main("WebSettings").contains("(Hold OK)"));
    }

    /** The TV's Settings and the page's ask the same question, so neither lists a row the other leaves out. */
    @Test public void tvAndPageGateTheSameSettings() throws Exception {
        String tv = Sources.main("SettingsActivity"), page = Sources.main("WebSettings");
        for (String id : new String[]{"captions", "chatReplay", "hypeMap", "clipsShown", "replaysShown", "skipMuted", "seekBar", "chatBadges", "chatAvatars", "liveRaid"}) {
            assertTrue("TV " + id, tv.contains("SettingGates.offered(\"" + id + "\")"));
            assertTrue("page " + id, page.contains("SettingGates.offered(\"" + id + "\")"));
        }
        // The highlights (removed messages among them: only Twitch has those) ask one question of their own on both.
        assertTrue(tv.contains("for (Highlight h : Highlight.values()) if (h.offered(store)) {"));
        assertTrue(page.contains("if (!h.offered(s)) continue;"));
        assertTrue(Highlight.REMOVED.offered(s -> s == Service.TWITCH));
        assertFalse(Highlight.REMOVED.offered(s -> s == Service.KICK));
        assertTrue(Sources.method(tv, "    static List<Service> addServices() {").contains("if (SettingGates.offered(\"add:\" + s.name())) out.add(s);"));
    }

    /** Badges are offered where a service has them, and a stream's end speaks of raids only while Twitch is shown. */
    @Test public void badgesAndRaidsFollowTheServicesShown() throws Exception {
        assertFalse(SettingGates.offered("chatBadges", s -> s == Service.ODYSEE || s == Service.VAUGHN || s == Service.BITCHUTE));
        for (Service has : new Service[]{Service.KICK, Service.RUMBLE, Service.TWITCH, Service.YOUTUBE}) assertTrue(has.label, SettingGates.offered("chatBadges", s -> s == has));
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        try {
            assertTrue(SettingsActivity.note(LiveEnd.noteId()).contains("no raid"));
            Provider.setShown(Service.TWITCH, false);
            String alone = SettingsActivity.note(LiveEnd.noteId());
            assertTrue(alone, !alone.isEmpty() && !alone.contains("raid"));
        } finally {
            Provider.app = before;
        }
        assertTrue(Sources.main("SettingsActivity").contains("note(LiveEnd.noteId())") && Sources.main("WebSettings").contains("note(LiveEnd.noteId())"));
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
        assertTrue(chart.contains("s != null ? Ui.serviceLabel(this, s, Sp.SMALL, Ui.MUTED, false)"));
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
        assertTrue(Sources.main("Ui").contains("TextView t = rawText(c, I18n.upper(en), Sp.SMALL, MUTED, true);")); // …which capitalises this way
    }

    // ---------------- the menu ----------------

    /** Every D-pad step on Home reports the focus to the menu: closed and staying closed, it has nothing to lay out. */
    @Test public void theMenuIsOnlyLaidOutWhenItOpensOrCloses() throws Exception {
        String body = Sources.method(Sources.main("SideBar"), "    void focusChanged(View now) {");
        assertTrue(body.contains("if (on != open) setOpen(on);"));
        assertEquals(1, Sources.count(body, "setOpen("));
    }

    /**
     * Held ▼ on the last row (or ▲ on the first) leaves the highlight there: it used to flash on the section list.
     * Both menus beside the settings refuse ▲▼ from the page, so Android finds nothing past the last row, and Settings
     * doesn't look for the next row a second time for every key (207 follows were gone through twice).
     */
    @Test
    public void aHeldKeyPastTheLastRowStaysInTheSettings() throws Exception {
        String src = Sources.main("SettingsActivity"), keys = Sources.method(src, "public boolean dispatchKeyEvent(");
        for (int way : new int[]{android.view.View.FOCUS_UP, android.view.View.FOCUS_DOWN}) assertFalse(SideBar.offered(true, way));
        // All there is beside the settings: the sections in one such panel, the main menu in the other.
        assertTrue(src.contains("navScroll = SideBar.panel(this, list, null);") && src.contains("list.addView(nav);") && src.contains("left.addView(navScroll, "));
        assertTrue(Sources.main("SideBar").contains("view = panel(a, col, "));
        assertEquals("only ◀ is looked up here", 1, Sources.count(keys, "findNextFocus("));
        assertTrue(keys.contains("f, View.FOCUS_LEFT);"));
        assertTrue("a note below the last row still scrolls in", keys.endsWith("return super.dispatchKeyEvent(e);"));
    }

    /**
     * With two services shown, Add channels fits the screen: ▼ from its last box went to the section list (nearer than
     * the row past the More ways heading), which sent the highlight back to the top, round and round (owner, 2026-12-29).
     */
    @Test
    public void upAndDownOnAPageNeverGoToAMenuBesideIt() throws Exception {
        assertFalse(SideBar.offered(true, android.view.View.FOCUS_DOWN));
        assertFalse(SideBar.offered(true, android.view.View.FOCUS_UP));
        assertTrue("the way into a menu", SideBar.offered(true, android.view.View.FOCUS_LEFT));
        assertTrue("moving within the menu", SideBar.offered(false, android.view.View.FOCUS_DOWN));
        String panel = Sources.method(Sources.main("SideBar"), "    static ScrollView panel(Activity a, View content, android.graphics.drawable.Drawable on) {");
        ScreensTest.inOrder(panel, "addFocusables(", "getRootView().findFocus()", "if (offered(at != null && !hasFocus(), direction)) super.addFocusables(views, direction, mode);");
        assertTrue("Settings' section list lies on the same panel", Sources.main("SettingsActivity").contains("navScroll = SideBar.panel(this, list, null);"));
        assertTrue("and every screen's side menu", Sources.main("SideBar").contains("view = panel(a, col, Ui.paneBg("));
    }

    /** Laid out as WorldTV's (owner, 2026-12-29): Updates, Feedback, Privacy, and License (no Sources: owner, 2026-12-31), the version under Check for updates, and cards of titles with their texts. */
    @Test public void aboutHasItsFourGroupsOnTheTvAndTheWebsite() throws Exception {
        java.util.Map<String, String> vars = new java.util.HashMap<>();
        vars.put("VERSION", "2031.4.2");
        vars.put("PRIVACY", WebPage.notes(SettingsActivity.PRIVACY));
        assertTrue(Sources.main("WebPage").contains("vars.put(\"PRIVACY\", notes(SettingsActivity.PRIVACY));"));
        vars.put("K", "/key");
        vars.put("LICENSE", WebPage.notes(SettingsActivity.LICENSE));
        assertTrue(Sources.main("WebPage").contains("vars.put(\"LICENSE\", notes(SettingsActivity.LICENSE));"));
        String page = WebPage.render(vars);
        String tab = page.substring(page.indexOf("<section class=tab id=t_about>"));
        tab = tab.substring(0, tab.indexOf("</section>"));
        ScreensTest.inOrder(tab, "<h1>About &amp; updates</h1>\n<div class=grp>Updates</div>", "<h2>Check for updates</h2><p class=sub>Version 2031.4.2 is installed</p>",
                "<div class=grp>Feedback</div>", "<div class=grp>Privacy</div>\n<div class=card>",
                "<b>Nothing is tracked</b><p class=sub>No ads or tracking. Sidestream has no servers. Any ads you see come straight from the streaming services.</p>",
                "<b>Kept on this TV</b>", "<b>Over the internet</b>", "<b>On your home network</b>",
                "<div class=grp>License</div>", "<b>Sidestream</b><p class=sub>Copyright 2026 hcallen. Free for noncommercial use", "<b>Open-source parts</b>", "<a class=rowi href='/key/licenses.txt' target=_blank rel=noopener><span><b>Read the licenses</b>");
        String about = Sources.method(Sources.main("SettingsActivity"), "private void about()");
        assertEquals("the website's groups, no other", 4, Sources.count(tab, "<div class=grp>"));
        assertEquals("the TV's", 4, Sources.count(about, "group(\""));
        ScreensTest.inOrder(about, "title(\"About & updates\", null);", "group(\"Updates\");", "row(name(\"Check for updates\"), updateNote, Updater.checked(), () -> Updater.checkAndOffer(this));", "toggle(\"autoUpdate\"", "group(\"Feedback\");", "link(\"Sidestream on GitHub\"",
                "group(\"Privacy\");", "notes(PRIVACY);", "group(\"License\");", "notes(LICENSE);", "link(\"Read the licenses\"");
        assertTrue("after a check, only that row is written again", Sources.method(Sources.main("SettingsActivity"), "    public void savedChanged() {").contains("else if (ABOUT.equals(section)) updateNow();"));
        ScreensTest.inOrder(Sources.method(Sources.main("Updater"), "    static void checkAndOffer(Activity a) {"), "Release r = check();", "checkedNow();", "Screens.tell(App.current());");
        assertTrue(Sources.method(Sources.main("Updater"), "    static Release check() throws IOException {").contains("newest = r == null ? \"\" : r.version;"));
    }

    /** The full license texts are in the app (owner, 2026-12-29): Sidestream's own as in LICENSE.md, word for word, and one for each named in the card. */
    @Test public void theFullLicenseTextsAreInTheApp() throws Exception {
        String all = Sources.asset("licenses.txt");
        java.util.Map<String, String> each = Licenses.each(all);
        assertEquals(java.util.Arrays.asList("PolyForm Noncommercial License 1.0.0", "Apache License 2.0", "MIT License"), new java.util.ArrayList<>(each.keySet()));
        String card = SettingsActivity.said(SettingsActivity.LICENSE[0], t -> t) + SettingsActivity.said(SettingsActivity.LICENSE[1], t -> t);
        for (String name : each.keySet()) assertTrue("named in the card: " + name, card.contains(name));
        java.io.File md = new java.io.File("../LICENSE.md");
        String own = new String(java.nio.file.Files.readAllBytes((md.exists() ? md : new java.io.File("LICENSE.md")).toPath()), java.nio.charset.StandardCharsets.UTF_8);
        String marks = "(\\]\\(#[^)]*\\)|[^\\p{L}\\p{N}])+"; // links inside the page, and everything that isn't a word
        assertEquals(own.replaceAll(marks, " ").trim(), each.get("PolyForm Noncommercial License 1.0.0").replaceAll(marks, " ").trim());
        assertTrue(each.get("Apache License 2.0").contains("END OF TERMS AND CONDITIONS") && each.get("Apache License 2.0").contains("9. Accepting Warranty or Additional Liability."));
        assertTrue(each.get("MIT License").contains("Copyright (c) Project Nayuki. (MIT License)") && each.get("MIT License").contains("Permission is hereby granted, free of charge,"));
        assertTrue("a link in a browser tab, which can't carry the page's mark", PhoneGuard.download("/licenses.txt"));
        assertTrue("Back from a text is back on the list of them", Sources.main("SettingsActivity").contains(".note(e.getKey(), e.getValue()).onBack(() -> licenses(texts))"));
        assertTrue(Sources.main("PhoneLink").contains("send(out, \"200 OK\", \"text/plain; charset=utf-8\", Licenses.all(Provider.app));"));
    }

    /** What the row says before a check, after one that found nothing, on a later day, and with a newer version out. */
    @Test public void checkForUpdatesSaysWhatTheLastCheckFound() {
        android.content.Context before = Provider.app;
        String was = Updater.newest;
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        try {
            Updater.newest = null;
            app.file("settings").edit().putLong("updateCheckedAt", System.currentTimeMillis()).apply();
            assertEquals("Version " + BuildConfig.VERSION_NAME + " is installed", Updater.installed());
            assertEquals("not known", "›", Updater.checked());
            Updater.newest = "";
            assertEquals("Up to date ›", Updater.checked());
            app.file("settings").edit().putLong("updateCheckedAt", System.currentTimeMillis() - 3 * 86_400_000L).apply();
            assertEquals("said days ago", "›", Updater.checked());
            Updater.newest = "2031.4.2";
            assertEquals("Version " + BuildConfig.VERSION_NAME + " is installed and 2031.4.2 is available", Updater.installed());
            assertEquals("›", Updater.checked());
        } finally {
            Updater.newest = was;
            Provider.app = before;
        }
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
        // Updates first, then the link in a section of its own (owner, 2026-12-29).
        ScreensTest.inOrder(tab, "<div class=grp>Updates</div>", "<div class=grp>Feedback</div>\n<a class=rowi href=", "<div class=grp>Privacy</div>");
        assertFalse("This TV is on the Diagnostics page (owner, 2026-12-29)", tab.contains("<div class=grp>This TV</div>"));
        assertTrue("and the address is filled in when the TV makes the page", Sources.main("WebPage").contains("vars.put(\"PROJECT\", Updater.PROJECT);"));
    }

    /** Diagnostics is a page of its own on the website, with the times and the crash reports (owner, 2026-12-29); the TV's list of the same times has the same name. */
    @Test public void diagnosticsIsAPageOfItsOwnOnTheWebsite() throws Exception {
        assertTrue("in the menu, before the settings", WebPage.nav().indexOf(">Settings</span>") > WebPage.nav().indexOf("<a href='#diagnostics'><i>" + Icons.svg(Icons.DIAGNOSTICS) + "</i>Diagnostics</a>"));
        ScreensTest.inOrder(WebPage.nav(), "<a href='#diagnostics'>", "<a href='#stats'>"); // above Stats (owner, 2026-12-29)
        String page = WebPage.render(Collections.singletonMap("PROJECT", Updater.PROJECT));
        String own = page.substring(page.indexOf("<section class=tab id=t_diagnostics>"));
        own = own.substring(0, own.indexOf("</section>"));
        ScreensTest.inOrder(own, "<h1>Diagnostics</h1>", "/diagnostics.txt", "<details class=card><summary>Load times</summary><div id=d_diagnostics>", "<div class=grp>Session logs</div>", "id=d_sessions",
                "<div class=grp>Crash reports</div>", "id=d_crashes", "<div class=grp>This TV</div>", "id=d_tv");
        for (String part : new String[]{"id=d_diagnostics", "id=d_sessions", "id=d_crashes", "id=d_tv"}) assertEquals("nowhere else: " + part, 1, Sources.count(page, part));
        assertTrue("long lines of This TV and of a log wrap inside their box", page.contains(".crash pre,#d_tv pre{white-space:pre-wrap;word-break:break-word;"));
        String tab = page.substring(page.indexOf("function tab()"), page.indexOf("function loadHist()"));
        assertTrue("read only when it is opened", tab.contains("if(h=='diagnostics'){loadPart('diagnostics');loadPart('tv');loadLogs()}if(h=='about')loadS();"));
    }

    /** The client ID opens in a window of its own, large enough to read, and never stays on the page (owner, 2026-12-29). */
    @Test
    public void theTwitchClientIdOpensInAWindowLargeEnoughToRead() throws Exception {
        String twitch = Sources.method(Sources.main("SettingsActivity"), "    private void twitch() {");
        assertTrue(twitch.contains("Sheet.large(this, \"Your Twitch client ID\", null, Keys.get(Keys.TWITCH_CLIENT_ID))"));
        assertEquals("shown nowhere else on the page", 1, Sources.count(twitch.replace("Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty()", ""), "Keys.get(Keys.TWITCH_CLIENT_ID)"));
        String sheet = Sources.main("Sheet");
        ScreensTest.inOrder(Sources.method(sheet, "    static void large("), "box(a, title, line, 680);", "Ui.rawText(a, what, 30,", "Typeface.MONOSPACE", "s.open();");
        ScreensTest.inOrder(Sources.method(sheet, "    private void open() {"), "setOnClickListener(v -> back());", "attach();", "requestFocus();");
        // Change and Add say what to do, not that a website opens.
        assertEquals(2, Sources.count(twitch, "\"Paste it in from your phone or computer\""));
        assertFalse(twitch.contains("Shows how to open the companion website"));
    }

    /** Seven tiles in rows of five left the second row nearly empty (owner, 2026-12-29: one even row, the best streak under the streak). */
    @Test public void theFirstTilesAreOneEvenRow() throws Exception {
        withStats(() -> {
            assertEquals("without sessions", 5, Stats.blocks().get(0).tiles.size());
            Stats.prefs().edit().putInt("sessions", 3).apply();
            java.util.List<Stats.Block> blocks = Stats.blocks();
            assertEquals(Stats.Block.TILES, blocks.get(0).kind);
            assertEquals("nothing but the one row before the charts", Stats.Block.HEADING, blocks.get(1).kind);
            java.util.List<String[]> tiles = blocks.get(0).tiles;
            assertEquals("what fits across", 6, tiles.size());
            assertEquals("Streak", tiles.get(5)[0]);
            assertEquals("the best one under it", I18n.f("Best %s", I18n.days(1)), tiles.get(5)[2]);
        });
        assertTrue("with the sessions' it is six, what fits across", Sources.main("StatsActivity").contains("private static final int TILES_PER_ROW = 6;"));
        assertTrue(Sources.method(Sources.main("Stats"), "    static List<Block> blocks() {").contains("st[1] > 0 ? I18n.f(\"Best %s\", I18n.days(st[1])) : null"));
    }
}

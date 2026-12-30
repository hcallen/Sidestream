package app.rewind;

import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Raids and other endings of a live stream each have a setting (owner, 2026-12-29: "maybe separate settings?"). */
public class RaidSettingTest {
    private FakePrefs.App app;

    @Before
    public void setUp() {
        app = new FakePrefs.App();
    }

    private Store with(String end, String raid) {
        app.file("settings").edit().clear().apply();
        if (end != null) app.file("settings").edit().putString("liveEnd", end).apply();
        if (raid != null) app.file("settings").edit().putString("liveRaid", raid).apply();
        return FakePrefs.store(app);
    }

    private static Channel on(Service s) {
        Channel c = new Channel();
        c.service = s;
        return c;
    }

    @Test
    public void theOldChoiceGoesOnDoingWhatItDid() {
        String[][] was = {{null, "next", "raid"}, {"raid", "next", "raid"}, {"next", "next", "off"}, {"ask", "ask", "ask"}, {"off", "off", "off"}};
        for (String[] w : was) {
            Store s = with(w[0], null);
            assertEquals("end, from " + w[0], w[1], s.liveEnd());
            assertEquals("raid, from " + w[0], w[2], s.liveRaid());
        }
    }

    @Test
    public void choosingOneLeavesTheOtherAsItWas() {
        Store s = with("raid", null);
        s.setLiveEnd("off");
        assertEquals("off", s.liveEnd());
        assertEquals("raids are still followed", "raid", s.liveRaid());
        s = with("ask", null);
        s.setLiveRaid("off");
        assertEquals("ask", s.liveEnd());
        assertEquals("off", s.liveRaid());
        assertEquals("what isn't a choice", "raid", with("next", "junk").liveRaid());
    }

    /** With nothing to do at an ordinary end, a Twitch stream is still watched for a raid; other services have none. */
    @Test
    public void anEndIsLookedForWhereSomethingCanFollow() throws Exception {
        Store raidsOnly = with("off", "raid");
        assertTrue(LiveEnd.looked(LiveEnd.watched(raidsOnly, on(Service.TWITCH), LiveEnd::raids), false));
        assertFalse(LiveEnd.looked(LiveEnd.watched(raidsOnly, on(Service.KICK), LiveEnd::raids), false));
        assertFalse(LiveEnd.looked(LiveEnd.watched(with("off", "off"), on(Service.TWITCH), LiveEnd::raids), false));
        assertFalse("not signed in to Twitch: no raid is heard of, so nothing is asked", LiveEnd.looked(LiveEnd.watched(with("off", "raid"), on(Service.TWITCH), x -> false), false));
        // Signed in from the website while a stream plays: its end is looked for from then on.
        assertTrue(Sources.main("WebTwitch").contains("else if (a instanceof MultiView) ((MultiView) a).updateEndChecks();"));
        assertTrue(Sources.method(Sources.main("Raids"), "    static boolean heard(Service s) {").contains("!tp.hasSecret() && tp.signedIn();"));
        assertTrue(LiveEnd.looked(LiveEnd.watched(with("next", "off"), on(Service.KICK), LiveEnd::raids), false));
    }

    @Test
    public void aRaidIsActedOnOnlyAsItsOwnSettingSays() throws Exception {
        String offer = Sources.method(Sources.main("LiveEnd"), "    static void offer(");
        ScreensTest.inOrder(offer, "if (!OFF.equals(s.store.liveRaid())) {", "Raids.target(ended)", "mode = mode(s.store, raid);", "if (OFF.equals(mode)) return;", "liveFollowed(");
        String stream = Sources.main("StreamView");
        assertTrue(Sources.method(stream, "    static void raidSeen(Service on, String... from) {").contains("Raids.is(c, on, from) && Raids.target(c) != null && !LiveEnd.OFF.equals(s.store.liveRaid())) s.liveEnded();"));
        assertTrue(Sources.method(stream, "    private void checkLiveEnd() {").contains("if (!LiveEnd.OFF.equals(store.liveRaid())) Raids.watch(c);"));
        assertTrue("a change while watching counts at once", Sources.main("MultiView").contains("\"liveRaid\".equals(key)"));
    }

    @Test
    public void itIsOfferedOnlyWithTwitch() throws Exception {
        assertTrue(SettingGates.offered("liveRaid", s -> s == Service.TWITCH));
        assertFalse(SettingGates.offered("liveRaid", s -> s != Service.TWITCH));
        assertTrue(Sources.main("SettingsActivity").contains("if (SettingGates.offered(\"liveRaid\")) choose("));
        ScreensTest.inOrder(Sources.main("WebSettings"), ".choice(\"liveRaid\"", ".only(SettingGates.offered(\"liveRaid\"))", ".choice(\"liveEnd\"");
        assertEquals("Ignore the raid", LiveEnd.raidLabel(LiveEnd.OFF));
        assertEquals("Do nothing", LiveEnd.label(LiveEnd.OFF));
        assertFalse("no raid among the endings", Arrays.asList(LiveEnd.MODES).contains(LiveEnd.RAID));
    }

    /** "elaborate on what Show the choices are" (owner, 2026-12-29): each description says what its menu lists, as {@link LiveEnd} fills it. */
    @Test
    public void theDescriptionsSayWhatTheChoicesAre() throws Exception {
        // Short: the choices say the rest themselves (owner, 2026-12-29).
        assertTrue(SettingsActivity.note("liveRaid").startsWith("What to do when a streamer sends their viewers to another channel."));
        assertTrue("it can't work signed out", SettingsActivity.note("liveRaid").endsWith("Needs you to be signed in"));
        assertTrue(SettingsActivity.note("liveEnd").contains("no raid"));
        assertFalse("no raids among the services shown", SettingsActivity.note("liveEndAlone").contains("raid"));
        String menu = Sources.main("LiveEnd");
        assertTrue("up to four", menu.contains("MAX_FOLLOWED = 4;") && menu.contains("out.size() > MAX_FOLLOWED ?"));
        ScreensTest.inOrder(menu, "if (raid != null) {", "Follow the raid to %s", "for (Channel c : mine) {", "I18n.t(\"Stay here\")", "if (auto != null) s.main.postDelayed(start, AFTER_MS);");
    }

    /** With a raid to go to its own setting decides, without one the end's: neither stands in for the other. */
    @Test public void theRaidsSettingDecidesOnlyWhenThereIsARaid() {
        Store s = with("next", "off");
        assertEquals("the raid is left alone", "off", LiveEnd.mode(s, on(Service.TWITCH)));
        assertEquals("next", LiveEnd.mode(s, null));
        s = with("off", "raid");
        assertEquals("raid", LiveEnd.mode(s, on(Service.TWITCH)));
        assertEquals("no raid came: nothing happens", "off", LiveEnd.mode(s, null));
    }
}

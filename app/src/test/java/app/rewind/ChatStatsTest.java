package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class ChatStatsTest {
    @Test
    public void playbackMenuMatchesSourceAndReplay() {
        // Busiest moment needs the whole replay: past streams only.
        assertTrue(ChatMetric.BUSIEST.availableDuring(Service.KICK, true));
        assertFalse(ChatMetric.BUSIEST.availableDuring(Service.KICK, false));
        // Kick's past streams carry no alerts: subs, gifts, Kicks and raids are live only there.
        for (ChatMetric m : new ChatMetric[]{ChatMetric.SUBS, ChatMetric.GIFTS, ChatMetric.KICKS, ChatMetric.RAIDS}) {
            assertTrue(m.name(), m.availableDuring(Service.KICK, false));
            assertFalse(m.name(), m.availableDuring(Service.KICK, true));
        }
        // Nor do Twitch's say who raided or what moderators did; its subs, gifts and Bits are there, as lines.
        for (ChatMetric m : new ChatMetric[]{ChatMetric.RAIDS, ChatMetric.BANS, ChatMetric.TIMEOUTS, ChatMetric.DELETED, ChatMetric.CLEARED}) {
            assertTrue(m.name(), m.availableDuring(Service.TWITCH, false));
            assertFalse(m.name(), m.availableDuring(Service.TWITCH, true));
        }
        for (ChatMetric m : new ChatMetric[]{ChatMetric.SUBS, ChatMetric.GIFTS, ChatMetric.BITS, ChatMetric.TIERS, ChatMetric.EARNINGS})
            assertTrue(m.name(), m.availableDuring(Service.TWITCH, true));
        assertTrue(ChatMetric.BITS.availableDuring(Service.TWITCH, false));
        assertFalse(ChatMetric.KICKS.availableDuring(Service.TWITCH, false));
        assertFalse(ChatMetric.SUPER_CHATS.availableDuring(Service.KICK, false));
        for (ChatMetric m : ChatMetric.values()) assertFalse(m.name(), m.availableDuring(Service.BITCHUTE, false)); // no chat there
    }

    /** A Twitch past stream's support is counted, so its rows show there too: the same ones as live, its sub tiers with them. */
    @Test
    public void twitchReplaysShowTheirSupport() throws Exception {
        String s = Sources.main("ChatStats");
        assertTrue(Sources.method(s, "    private void pastRows() {").contains("supportRow();"));
        assertTrue(Sources.method(s, "    private void liveRows() {").contains("supportRow();"));
        assertTrue(Sources.method(s, "    private void supportRow() {").contains("if (service == Service.TWITCH) {\n            twitchSupportRows();"));
        assertTrue(Sources.method(s, "    private void twitchSupportRows() {").contains("row(ChatMetric.TIERS, tiersText());"));
        // YouTube's replay says where each line is, so a part watched again counts once
        assertTrue(DriftTest.src("WebStream.java").contains("if (cs != null) cs.youTube(m, lineAt);"));
    }

    @Test
    public void subTiersAreCountedAsChatNamesThem() {
        assertEquals(0, ChatStats.tier("Prime"));
        assertEquals(0, ChatStats.tier("prime"));
        assertEquals(2, ChatStats.tier("2000"));
        assertEquals(3, ChatStats.tier("3000"));
        assertEquals(1, ChatStats.tier("1000"));
        assertEquals(1, ChatStats.tier(null)); // not said: the usual tier
        assertEquals(1, ChatStats.tier("4000"));
    }

    @Test
    public void kickShowsEveryBadgeOnOneLine() {
        List<String> roles = new ArrayList<>();
        for (int i = 0; i < 6; i++) roles.add(ChatStats.roleShare(i, "5%", true));
        // One line: the panel widens to fit it, and only wraps (between parts) when it can't.
        assertEquals("Subs 5% · Mods 5% · VIPs 5% · OG 5% · Founders 5% · Gifters 5%",
                ChatStats.breakdown(roles, true).replace('\u00a0', ' '));
        assertFalse(ChatStats.breakdown(roles, true).contains("\n"));
    }

    @Test
    public void fullLabelsAndSpacingForTwitchAndSavedRows() {
        List<String> roles = Arrays.asList(ChatStats.roleShare(0, "35%", false),
                ChatStats.roleShare(1, "2%", false), ChatStats.roleShare(5, "<0.1%", false));
        assertEquals("Subscribers 35%  ·  Moderators 2%  ·  Sub gifters <0.1%",
                ChatStats.breakdown(roles, false));
    }

    @Test
    public void fourItemsOnOneLineAndCountsKeptWithLabels() {
        assertEquals("a · b · c · d", ChatStats.breakdown(Arrays.asList("a", "b", "c", "d"), true));
        assertEquals("Locals\u00a03%", ChatStats.roleShare(9, "3%", true));
    }

    @Test
    public void serviceCapabilitiesMatchChatReaders() {
        for (ChatMetric metric : ChatMetric.values()) assertFalse(metric.supported(Service.BITCHUTE));
        for (Service s : Service.values()) {
            assertEquals(s != Service.BITCHUTE, ChatMetric.TOP_CHATTER.supported(s)); // every service with a chat: all but BitChute
            assertEquals(s == Service.KICK, ChatMetric.BUSIEST.supported(s));
            assertEquals(s == Service.TWITCH, ChatMetric.TIMEOUTS.supported(s));
            assertEquals(s == Service.YOUTUBE, ChatMetric.SUPER_CHATS.supported(s));
            // Support earnings wherever support has a price: not Vaughn (no paid chat) or BitChute (no chat)
            assertEquals(s != Service.VAUGHN && s != Service.BITCHUTE, ChatMetric.EARNINGS.supported(s));
        }
        assertFalse(ChatMetric.TOP_EMOTE.supported(Service.ODYSEE));
        assertFalse(ChatMetric.ROLES.supported(Service.VAUGHN));
        assertTrue(ChatMetric.ROLES.supported(Service.RUMBLE));
    }

    /** Totals saved by an earlier build, written out by hand: amounts kept as text add up exactly, per currency. */
    @Test
    public void paidChatReadsTotalsAsSaved() throws Exception {
        PaidChat paid = new PaidChat();
        paid.merge(new org.json.JSONObject("{\"USD\":\"10.10\",\"EUR\":2.5,\"bad\":\"x\"}"));
        paid.merge(new org.json.JSONObject("{\"USD\":\"0.20\"}"));
        assertEquals("10.30", paid.json().get("USD").toString());
        assertEquals("2.5", paid.json().get("EUR").toString());
        assertFalse(paid.json().has("bad"));
    }

    @Test
    public void paidChatTotalsRoundTripWithoutMixingCurrencies() throws Exception {
        PaidChat paid = new PaidChat();
        assertTrue(paid.add("US$1,249.99"));
        assertTrue(paid.add("USD 0.01"));
        assertTrue(paid.add("1.234,50 €"));
        assertTrue(paid.add("₹ 10.50"));
        assertTrue(paid.add("¥1,000"));
        assertTrue(paid.add("$9.99"));
        assertFalse(paid.add("10"));
        assertFalse(paid.add("USD 12.34.56"));
        assertFalse(paid.add("USD 12 EUR"));
        PaidChat copy = new PaidChat();
        assertTrue(paid.first("card1"));
        assertFalse(paid.first("card1"));
        copy.restoreIds(paid.ids());
        assertFalse(copy.first("card1"));
        assertTrue(copy.first("card2"));
        copy.merge(new org.json.JSONObject(paid.json().toString()));
        copy.add("USD 0.50");
        assertEquals(1250.5, copy.json().getDouble("USD"), 0);
        assertEquals(1234.50, copy.json().getDouble("EUR"), 0);
        assertEquals(1000, copy.json().getInt("¥"));
        assertEquals(9.99, copy.json().getDouble("$"), 0);
        assertEquals(10.50, copy.json().getDouble("INR"), 0);
        copy.clear();
        assertEquals(0, copy.json().length());
    }

    /** A few currencies have three decimals (Kuwaiti dinars): the last three digits are part of one, not thousands. */
    @Test
    public void threeDecimalAmountsAreNotThousands() throws Exception {
        PaidChat paid = new PaidChat();
        assertTrue(paid.add("KWD 1.500"));
        assertEquals(1.5, paid.json().getDouble("KWD"), 0);
        assertTrue(paid.add("KWD 1,200.250"));
        assertEquals(1201.75, paid.json().getDouble("KWD"), 0);
        assertTrue(paid.add("EUR 1.500")); // two decimals: thousands, as ever
        assertEquals(1500, paid.json().getDouble("EUR"), 0);
    }

    @Test
    public void chatterNamesRespectScopeAndDisplayNames() {
        assertEquals("hiddenChatters_TWITCH", Store.hiddenChattersKey(Service.TWITCH));
        assertNotEquals(Store.hiddenChattersKey(Service.TWITCH), Store.hiddenChattersKey(Service.KICK));
        assertEquals(Arrays.asList("demo", "example name"), new ArrayList<>(
                Store.chatterNames(" @DEMO, demo, Example Name\n @Demo ")));
    }

    /** Subs show new and renewed apart; sessions saved before that was known show the total with the renewals counted since. */
    @Test public void subsAndResubsApart() {
        assertEquals(Arrays.asList("New subs 5", "Resubs 7"), ChatStats.subFields(12, 7, 0, false, " "));
        assertEquals(Arrays.asList("New subs 0", "Resubs 0"), ChatStats.subFields(0, 0, 0, false, " "));
        assertEquals(Arrays.asList("Resubs 7"), ChatStats.subFields(7, 7, 0, true, " ")); // the overlay leaves out 0
        assertEquals(Arrays.asList("Subs 12 (3 resubs)"), ChatStats.subFields(12, 3, 4, false, " "));
        assertEquals(Arrays.asList("Subs 12"), ChatStats.subFields(12, 0, 12, false, " "));
        assertTrue(ChatStats.subFields(0, 0, 5, true, " ").isEmpty());
    }

    /** With no support counted yet the Support row shows a dash, like every other row with nothing to show, not "0". */
    @Test public void noSupportShowsADash() {
        assertEquals("—", ChatStats.supportText(new ArrayList<>(), true));
        assertEquals("—", ChatStats.supportText(new ArrayList<>(), false));
        assertEquals("Kicks\u00a05", ChatStats.supportText(Arrays.asList("Kicks\u00a05"), true));
        assertEquals("Subs 2  ·  Kicks 5", ChatStats.supportText(Arrays.asList("Subs 2", "Kicks 5"), false));
    }

    /** On screen a count with nothing yet is a dash; a saved copy keeps the 0. A row with every part empty is one dash. */
    @Test public void nothingYetShowsADash() {
        assertEquals("—", ChatStats.count(0, "—"));
        assertEquals("0", ChatStats.count(0, "0"));
        assertEquals("1,234", ChatStats.count(1234, "—"));
        assertEquals(Arrays.asList("New subs —", "Resubs —"), ChatStats.subFields(0, 0, 0, false, " ", "—"));
        assertEquals(Arrays.asList("New subs 2", "Resubs —"), ChatStats.subFields(2, 0, 0, false, " ", "—"));
        assertFalse(ChatStats.anyData(Arrays.asList("New subs —", "Resubs —", "Bits —")));
        assertFalse(ChatStats.anyData(Arrays.asList("Kicks\u00a0—")));
        assertTrue(ChatStats.anyData(Arrays.asList("New subs —", "Bits 500")));
        assertTrue(ChatStats.anyData(Arrays.asList("Raids 1 (12 viewers)")));
    }

    /**
     * Lines said before chat was joined (the last few shown on joining) aren't counted, so coming back to live after a
     * rewind doesn't count them again on top of the session it carries on, and a raid's channel starts from arrival.
     */
    @Test
    public void linesFromBeforeJoiningArentCounted() throws Exception {
        assertEquals(ChatStats.NOT_COUNTED, LiveChat.counted(true, 0));
        assertEquals(ChatStats.NOT_COUNTED, LiveChat.counted(true, 6));
        assertEquals(6, LiveChat.counted(false, 6));
        assertEquals(ChatStats.NOT_COUNTED, LiveChat.counted(false, ChatStats.NOT_COUNTED)); // support only stays uncounted
        // Every chat that shows lines from before joining goes through it: Kick, Odysee and YouTube on their first
        // read, Rumble on joining, Vaughn's history. (Twitch's chat has none.)
        String s = DriftTest.src("LiveChat.java");
        for (String use : new String[]{
                "counted(first && !early.contains(m), x.roles), NO_SUPPORT, x.reply, false, x.at);", // Kick
                "ChatStats cs = statsFor(first);\n                    double tip", // Odysee's tips
                "myGen, due, null, counted(first, kind[0] == SUPPORT_ONLY", // Odysee's messages
                "ChatStats cs = statsFor(first);\n                    if (cs != null && myGen == gen) cs.youTube(m, 0);", // YouTube
                "joining = init && seen.isEmpty();", "ChatStats cs = statsFor(joining);", "int roles = counted(joining,", // Rumble
                "vaughnPost(history.get(i), c0, myGen, true);", "vaughnPost(m, c0, myGen, false);", "counted(saidBefore, 0), NO_SUPPORT, null, m[4] != null, 0);"}) // Vaughn
            assertTrue(use, s.contains(use));
    }

    /**
     * A Twitch past stream's page chat is counted with when each line was sent (the stream's start plus where it
     * plays), so a part watched again isn't counted twice, and the counter is told the video, so it's saved and carried
     * on (as a rewind from live to an earlier moment is): before, it had neither and was never saved.
     */
    @Test
    public void twitchPageReplaysAreDatedAndSaved() throws Exception {
        long start = 1_765_000_000_000L; // a stream that began at some moment (epoch ms)
        assertEquals(start + 90_000, WebStream.pageLineAt(start, 90_000, -1, true)); // 1:30 in
        assertEquals(start, WebStream.pageLineAt(start, 0, -1, true));
        assertEquals(0, WebStream.pageLineAt(start, 90_000, -1, false)); // still seeking: not known
        assertEquals(0, WebStream.pageLineAt(0, 90_000, -1, true)); // no start time
        assertEquals(0, WebStream.pageLineAt(start, -1, -1, true));
        String s = DriftTest.src("WebStream.java");
        assertTrue(s.contains("} else chatStats.past(video, null);"));
        assertTrue(s.contains("Support.countPageLine(chatStats, pageMessage(j, lineAt), twitchCheers);"));
        assertTrue(s.contains("got.add(pageMessage(j, lineAt));"));
    }

    /** Twitch's own pictures for the stats: the Prime crown, the channel's sub badges (tiers only when each has its own), gifter, Bits. */
    @Test
    public void twitchPicturesForSupport() {
        java.util.Map<String, String> badges = new java.util.HashMap<>();
        badges.put("premium/1", "https://p/crown");
        badges.put("subscriber/0", "https://p/t1");
        badges.put("subscriber/2000", "https://p/t2");
        badges.put("subscriber/3000", "https://p/t3");
        badges.put("sub-gifter/1", "https://p/gift");
        badges.put("bits/1", "https://p/bits");
        java.util.Map<String, String> all = Support.twitchPictures(badges::get, null);
        assertEquals("https://p/crown", all.get("Prime"));
        assertEquals("https://p/t1", all.get("Tier 1"));
        assertEquals("https://p/t2", all.get("Tier 2"));
        assertEquals("https://p/t3", all.get("Tier 3"));
        assertEquals("https://p/t1", all.get("New subs"));
        assertEquals("https://p/gift", all.get("Gifted subs"));
        assertEquals("https://p/bits", all.get("Bits"));
        assertNull(all.get("Resubs")); // Twitch has no picture for a renewal: chat's emoji
        assertNull(all.get("Raids"));
        // A channel with no Tier 3 badge: the tiers all keep their emoji, so none looks like another.
        badges.remove("subscriber/3000");
        java.util.Map<String, String> some = Support.twitchPictures(badges::get, null);
        assertNull(some.get("Tier 1"));
        assertNull(some.get("Tier 2"));
        assertEquals("https://p/t1", some.get("New subs"));
        // The same picture for two tiers: emoji too.
        badges.put("subscriber/3000", "https://p/t2");
        assertNull(Support.twitchPictures(badges::get, null).get("Tier 2"));
        // Not signed in: no pictures at all.
        assertTrue(Support.twitchPictures(b -> null, null).isEmpty());
        // The Cheer gem, when Twitch gives it, stands for Bits rather than the Bits badge.
        assertEquals("https://p/gem", Support.twitchPictures(badges::get, "https://p/gem").get("Bits"));
    }

    /** Each support and tier field finds its own icon, the longest label first ("Gifted subs" isn't "Subs"). */
    @Test
    public void fieldsFindTheirIcons() {
        assertEquals("Bits", ChatStats.iconKey("Bits 1,831"));
        assertEquals("Gifted subs", ChatStats.iconKey("Gifted subs 5"));
        assertEquals("Gifted memberships", ChatStats.iconKey("Gifted memberships 2"));
        assertEquals("New subs", ChatStats.iconKey("New subs 13"));
        assertEquals("Subs", ChatStats.iconKey("Subs\u00a03"));
        assertEquals("Tier 1", ChatStats.iconKey("Tier 1 31 (5 gifted)"));
        assertEquals("Tier 1", ChatStats.iconKey("Tier 1: 31 (5 gifted)")); // as the tiers row writes it
        assertEquals("Prime", ChatStats.iconKey("Prime: 42"));
        assertEquals("Super Stickers", ChatStats.iconKey("Super Stickers 1"));
        assertEquals("Raids", ChatStats.iconKey("Raids —"));
        assertNull(ChatStats.iconKey("Messages 5"));
        assertNull(ChatStats.iconKey("Bitsy 4"));
        assertEquals("👑", Support.STATS_ICONS.get("Prime"));
        assertEquals("🥇", Support.STATS_ICONS.get("Tier 3"));
        assertEquals("🔁", Support.STATS_ICONS.get("Resubs"));
    }

    /** The stats show the same emoji chat shows for each kind of support. */
    @Test
    public void statsIconsMatchChat() {
        assertTrue(Support.twitch("sub", 0, null, 0, 0, false, "1000").startsWith(Support.STATS_ICONS.get("New subs") + " "));
        assertTrue(Support.twitch("subgift", 0, "x", 0, 0, false, "1000").startsWith(Support.STATS_ICONS.get("Gifted subs") + " "));
        assertTrue(Support.twitch("raid", 0, null, 0, 40, false, null).startsWith(Support.STATS_ICONS.get("Raids") + " "));
        assertTrue(Support.bits(5).startsWith(Support.STATS_ICONS.get("Bits") + " "));
        assertTrue(Support.kick(new KickSupport.Event(KickSupport.Kind.KICKS, 3, 0, "")).startsWith(Support.STATS_ICONS.get("Kicks") + " "));
        assertTrue(Support.kick(new KickSupport.Event(KickSupport.Kind.HOST, 1, 5, "")).startsWith(Support.STATS_ICONS.get("Hosts") + " "));
        assertTrue(Support.youTube("", "$5.00", 1).startsWith(Support.STATS_ICONS.get("Super Chats") + " "));
        assertTrue(Support.dollars(250).startsWith(Support.STATS_ICONS.get("Rants") + " "));
        assertTrue(Support.youTube("gift", "", 2).startsWith(Support.STATS_ICONS.get("Gifted memberships") + " "));
    }

    /** A value's icons come apart from its words in order, and a value with none stays whole. */
    @Test
    public void valueIconsComeApart() {
        String v = InfoPanel.icon("⭐") + "\u00a0New subs 13  ·  " + InfoPanel.icon("https://p/bits") + "\u00a0Bits 5";
        List<String[]> p = InfoPanel.pieces(v);
        assertEquals(4, p.size());
        assertArrayEquals(new String[]{"icon", "⭐"}, p.get(0));
        assertArrayEquals(new String[]{"text", "\u00a0New subs 13  ·  "}, p.get(1));
        assertArrayEquals(new String[]{"icon", "https://p/bits"}, p.get(2));
        assertArrayEquals(new String[]{"text", "\u00a0Bits 5"}, p.get(3));
        List<String[]> plain = InfoPanel.pieces("Prime 36");
        assertEquals(1, plain.size());
        assertArrayEquals(new String[]{"text", "Prime 36"}, plain.get(0));
    }

    /** A field on screen: its icon in front (Twitch's picture when there is one) and the whole of it kept on one line. */
    @Test
    public void fieldsKeepTheirIconsAndStayWhole() {
        java.util.Map<String, String> pics = new java.util.HashMap<>();
        pics.put("Bits", "https://p/bits");
        assertEquals(InfoPanel.icon("🚀") + "\u00a0Raids\u00a0—", ChatStats.iconed("Raids —", pics));
        assertEquals(InfoPanel.icon("https://p/bits") + "\u00a0Bits\u00a01,831", ChatStats.iconed("Bits 1,831", pics));
        assertEquals(InfoPanel.icon("🥉") + "\u00a0Tier\u00a01\u00a033\u00a0(5\u00a0gifted)", ChatStats.iconed("Tier 1 33 (5 gifted)", pics));
        assertEquals(InfoPanel.icon("🛡") + "\u00a0Moderators\u00a00.1%", ChatStats.iconed("Moderators 0.1%", pics));
        assertEquals("Messages\u00a05", ChatStats.iconed("Messages 5", pics)); // no icon for it: just kept whole
    }

    /** Twitch's cheermotes answer: the plain Cheer's 1-Bit gem, still (never the moving one), on a dark background, largest first. */
    @Test
    public void cheerGemIsTheOneBitTier() throws Exception {
        org.json.JSONObject cheer = new org.json.JSONObject("{\"prefix\":\"Cheer\",\"tiers\":["
                + "{\"min_bits\":100,\"images\":{\"dark\":{\"static\":{\"4\":\"https://c/100-4\"}}}},"
                + "{\"min_bits\":1,\"images\":{\"dark\":{\"animated\":{\"4\":\"https://c/1-anim\"},\"static\":{\"1\":\"https://c/1-1\",\"4\":\"https://c/1-4\"}},"
                + "\"light\":{\"static\":{\"4\":\"https://c/1-light\"}}}}]}");
        assertEquals("https://c/1-4", Emotes.firstTier(cheer));
        org.json.JSONObject small = new org.json.JSONObject("{\"prefix\":\"Cheer\",\"tiers\":[{\"min_bits\":1,\"images\":{\"dark\":{\"static\":{\"2\":\"https://c/s-2\"}}}}]}");
        assertEquals("https://c/s-2", Emotes.firstTier(small)); // the largest it has
        assertNull(Emotes.firstTier(new org.json.JSONObject("{\"prefix\":\"Cheer\",\"tiers\":[]}")));
        assertNull(Emotes.firstTier(null));
    }

    /** "Chatter roles" roles wear chat's badges: the site's own, else the icon chat draws (Twitch, Kick); other sites keep emoji. */
    @Test
    public void rolesWearChatsBadges() {
        java.util.Map<String, String> twitch = Support.rolePictures(Service.TWITCH, t -> t.equals("moderator") ? "https://p/mod" : null);
        assertEquals("https://p/mod", twitch.get("Moderators"));
        assertEquals("https://p/mod", twitch.get("Mods"));
        assertEquals(Badges.drawn("vip", Service.TWITCH), twitch.get("VIPs"));
        assertEquals(Badges.drawn("sub-gifter", Service.TWITCH), twitch.get("Sub gifters"));
        java.util.Map<String, String> kick = Support.rolePictures(Service.KICK, t -> t.equals("subscriber") ? "https://k/sub" : null);
        assertEquals("https://k/sub", kick.get("Subscribers"));
        assertEquals(Badges.drawn("og", Service.KICK), kick.get("OG"));
        assertTrue(Support.rolePictures(Service.YOUTUBE, t -> null).isEmpty());
        assertEquals("Moderators", ChatStats.iconKey("Moderators 0.1%"));
        assertEquals("Sub gifters", ChatStats.iconKey("Sub gifters 0.3%"));
        assertEquals("Locals supporters", ChatStats.iconKey("Locals supporters 2%"));
        assertEquals("Locals", ChatStats.iconKey("Locals\u00a02%"));
    }

    /** A panel grows only into the room beside its view's sides and any chat drawn in the view, so it never runs under chat. */
    @Test
    public void panelRoomLeavesChatFree() {
        assertEquals(1880, StreamHealth.room(1920, 0, 20, 0, 160)); // full screen, no chat in the view
        assertEquals(1384, StreamHealth.room(1920, 0, 20, 496, 160)); // chat over the video on the right
        assertEquals(944, StreamHealth.room(960, 0, 8, 0, 160)); // a multi-view pane, chat in its own column
        assertEquals(704, StreamHealth.room(960, 0, 8, 240, 160)); // a pane with its own chat over its video
        assertEquals(1400, StreamHealth.room(1920, 240, 20, 0, 160)); // a 4:3 video: from its edge, not the screen's
        assertEquals(160, StreamHealth.room(300, 0, 8, 400, 160)); // never squeezed to nothing
    }

    /** A tier's number and its count don't run together: "Tier 1: 33", not "Tier 1 33". */
    @Test
    public void tierNumbersStandApartFromCounts() {
        assertEquals("Tier 1: 33 (5 gifted)", ChatStats.tierField("Tier 1", "33", 5));
        assertEquals("Tier 2: —", ChatStats.tierField("Tier 2", "—", 0));
        assertEquals("Prime: 42", ChatStats.tierField("Prime", "42", 0));
        assertTrue(ChatStats.anyData(Arrays.asList("Tier 1: 33", "Tier 2: —")));
        assertFalse(ChatStats.anyData(Arrays.asList("Tier 1: —", "Tier 2: —"))); // still a dash for the row when none
    }

    /** The peak is never shown below the pace now (a minute just begun is worked out from its first seconds). */
    @Test
    public void peakNeverBelowNow() {
        assertEquals("1,724  ·  230/min now  ·  Peak 230/min", ChatStats.messagesText(1724, 230, 189));
        assertEquals("1,724  ·  50/min now  ·  Peak 189/min", ChatStats.messagesText(1724, 50, 189));
        assertEquals("3  ·  0/min now  ·  Peak —/min", ChatStats.messagesText(3, 0, 0));
    }

    /** A row too long for its panel breaks between parts, with no dot left at a line's end; one that fits stays one line. */
    @Test
    public void longRowsBreakBetweenParts() throws Exception {
        java.util.function.ToIntFunction<String> chars = String::length;
        assertEquals("Subs 85% · VIPs 0.8%", InfoPanel.fitLines("Subs 85% · VIPs 0.8%", chars, 40));
        assertEquals("Subs 85% · VIPs 0.8%\nOG 0.6% · Gifters 18%", InfoPanel.fitLines("Subs 85% · VIPs 0.8% · OG 0.6% · Gifters 18%", chars, 22));
        assertEquals("New subs 21  ·  Resubs 65\nBits 1,931", InfoPanel.fitLines("New subs 21  ·  Resubs 65  ·  Bits 1,931", chars, 26));
        assertEquals("a\nb\nc", InfoPanel.fitLines("a · b · c", chars, 2)); // each part on its own line, never cut
        assertEquals("one long part", InfoPanel.fitLines("one long part", chars, 4)); // nothing to break it at
        // On screen a row is measured as drawn (badges at their own widths, emoji enlarged): guessed, a row that
        // seemed to fit was wrapped by Android mid-part, leaving a dot at a line's end (seen in multi-view).
        assertTrue(DriftTest.src("InfoPanel.java").contains("return (int) Math.ceil(android.text.Layout.getDesiredWidth(styled(c, value), paint));"));
    }

    /** The video's box in its view: as big as it fits at its shape, the black bars split either side. */
    @Test
    public void videoFitsItsView() {
        assertArrayEquals(new int[]{0, 0, 1920, 1080}, StreamView.fit(1920, 1080, 16f / 9));
        assertArrayEquals(new int[]{0, 270, 960, 540}, StreamView.fit(960, 1080, 16f / 9)); // a tall pane: bars above and below
        assertArrayEquals(new int[]{240, 0, 1440, 1080}, StreamView.fit(1920, 1080, 4f / 3)); // a 4:3 video: bars at the sides
    }

    /** Both players put the panels where their video starts (the web player's 16:9 page video too), not above its black bars. */
    @Test
    public void panelsStartWhereTheVideoDoes() throws Exception {
        String web = DriftTest.src("WebStream.java"), app = DriftTest.src("NativeStream.java");
        assertTrue(web.contains("    void relayout() {\n        placePanels();"));
        assertTrue(web.contains("int[] box = fit(w.getWidth(), w.getHeight(), WEB_RATIO);"));
        assertTrue(web.contains("int left = w.getLeft() + box[0], top = w.getTop() + box[1];\n        health.place(several(), left, top, "));
        assertTrue(app.contains("health.place(several(), box[0], box[1], "));
    }

    /**
     * Animated pictures (the moving Cheer gem, animated badges) have no Android copy (getConstantState() is null), so
     * every copy goes through Emotes.ownCopy, which decodes one of its own: the stats panel and chat badges alike.
     */
    @Test
    public void movingPicturesCopiedOneWay() throws Exception {
        for (java.io.File f : Sources.mainFiles()) {
            String src = Sources.text(f);
            int n = src.split("getConstantState\\(", -1).length - 1;
            assertEquals(f.getName(), f.getName().equals("Emotes.java") ? 1 : 0, n);
        }
        assertTrue(DriftTest.src("InfoPanel.java").contains("Emotes.ownCopy(url, pic)"));
        // …and wrapped, so it's centred on the text like a still picture (bare, it sat low on the Fire TV).
        assertTrue(DriftTest.src("InfoPanel.java").contains("moving.put(url, d = new android.graphics.drawable.InsetDrawable(d, 0));"));
        assertTrue(DriftTest.src("InfoPanel.java").contains("ImageSpan(d, PIC_ALIGN)"));
        assertTrue(DriftTest.src("InfoPanel.java").contains("PIC_ALIGN = android.os.Build.VERSION.SDK_INT >= 29 ? ImageSpan.ALIGN_CENTER : ImageSpan.ALIGN_BOTTOM;"));
        assertTrue(DriftTest.src("Emotes.java").contains("badgeSized(ownCopy(p.url, pic), pic, size)")); // chat badges (one copy for each size: ChatBadgeCopiesTest)
        assertTrue(DriftTest.src("Emotes.java").contains("if (anim != null && anim.isFile()) return animate(ImageDecoder.createSource(anim));"));
    }

    /**
     * A saved copy (History & storage, the phone page) shows plain text: the multi-view line under the title that
     * names the stream by its round picture and site icon is left out, and a picture inside a value is taken out of it.
     */
    @Test
    public void savedRowsHoldNoPictures() throws Exception {
        String pic = InfoPanel.icon(InfoPanel.ROUND + "https://img.example/streamer.png");
        String site = InfoPanel.icon("https://kick.example/favicon.ico");
        InfoPanel p = new InfoPanel(null, null, null);
        p.begin();
        p.title("Chat stats", "live", 0);
        p.line(pic + "  " + site); // whose stream it is, as multi-view shows it
        p.line("Sample streamer · Kick"); // a line in words stays
        p.row("Messages", "About 120");
        p.row("Top emote", site + " 12");
        org.json.JSONArray rows = ChatStats.savedRows(p.items());
        assertEquals(3, rows.length());
        assertEquals("Sample streamer · Kick", rows.getJSONObject(0).getString("line"));
        assertEquals("About 120", rows.getJSONObject(1).getString("value"));
        assertEquals("12", rows.getJSONObject(2).getString("value"));
    }

    /** The player's Chat stats menu: Show first, Collect right below it; with collecting off, Collect is the only row. */
    @Test
    public void showComesBeforeCollectInThePlayersMenu() throws Exception {
        String menu = Sources.method(Sources.main("ChatStats"), "private Sheet menu(");
        List<String> rows = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:new Sheet\\.Row|cornerRow|heading)\\((?:a, )?\"([^\"]+)\"|if \\(!on\\(\\)\\) (return);").matcher(menu);
        while (m.find()) rows.add(m.group(1) != null ? m.group(1) : m.group(2));
        assertEquals(Arrays.asList("Show chat stats", "Collect chat stats", "return", "Chat stats position"), rows);
        // …then the stats to display, under their groups' headings as in Settings.
        ScreensTest.inOrder(menu, "\"Chat stats position\"", "ChatMetric.grouped(metric -> metric.availableDuring(source, past), title -> rows.add(Sheet.Row.heading(title)), metric -> {",
                "() -> store.setChatMetricShown(metric, !enabled), true));");
        assertTrue(menu.contains("if (on()) rows.add(new Sheet.Row(\"Show chat stats\""));
        assertFalse("how many to keep is in Settings only (owner, 2026-12-29)", menu.contains("hatStatsKeep"));
    }
}

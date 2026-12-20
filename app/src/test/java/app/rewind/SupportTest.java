package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** Support in chat: where the setting is offered, its default, and how a line shows it. */
public class SupportTest {
    @Test
    public void offeredOnlyWhereChatHasSupport() {
        for (Service s : new Service[]{Service.TWITCH, Service.KICK, Service.YOUTUBE, Service.RUMBLE, Service.ODYSEE})
            assertTrue(s + " live", Support.inChat(s, false));
        assertFalse(Support.inChat(Service.VAUGHN, false)); // its chat has no support
        assertFalse(Support.inChat(Service.BITCHUTE, false));
        assertFalse(Support.inChat(null, false));
        // Past streams: YouTube's chat replay keeps paid messages and memberships, Twitch's keeps cheers; Kick's is only messages.
        assertTrue(Support.inChat(Service.YOUTUBE, true));
        assertTrue(Support.inChat(Service.TWITCH, true));
        assertFalse(Support.inChat(Service.KICK, true));
        assertFalse(Support.inChat(Service.RUMBLE, true));
    }

    @Test
    public void followsEmoteOnlyUntilChosen() {
        assertTrue(Store.showSupport(null, false));
        assertFalse(Store.showSupport(null, true));
        assertTrue(Store.showSupport(true, true));
        assertFalse(Store.showSupport(false, false));
    }

    /** A cheer's words as chat shows them: the line already says how many Bits. */
    private static String cheer(String said, String emotes, long bits) {
        return text(Support.withoutCheers(Emotes.twitchParts(said, emotes), bits));
    }

    @Test
    public void cheerCodesLeaveTheWords() {
        assertEquals("play the slow one", cheer("Cheer500 play the slow one", "", 500));
        assertEquals("play the slow one", cheer("play the Cheer500 slow one", "", 500));
        assertEquals("play the slow one", cheer("play the slow one cheer500", "", 500));
        for (long bits : new long[]{1, 7, 50, 99, 100, 123, 1000, 1234, 5000, 10000, 100000, 1000000}) // any amount, any cheer's name
            for (String name : new String[]{"Cheer", "cheer", "Party", "Kappa", "HolidayCheer", "4Head"}) {
                assertEquals("so good", cheer(name + bits + " so good", "", bits));
                assertEquals("so good", cheer("so " + name + bits + " good " + name + bits, "", 2 * bits));
            }
        assertEquals("", cheer("Cheer100", "", 100));
        assertEquals("", cheer("Cheer100 cheer100 Party50", "", 250)); // several, of more than one kind
        assertEquals("nice", cheer("4Head100 nice", "", 100)); // a name may start with a digit
        // Words that only look like one stay: the Bits sent tell them apart.
        assertEquals("level3 done", cheer("Cheer100 level3 done", "", 100));
        assertEquals("level100 done", cheer("level100 Cheer100 done", "", 100));
        assertEquals("level3 done", cheer("level3 done", "", 0));
        assertEquals("level3 done", cheer("level3 done", "", 100));
        // Emotes keep their places: Twitch counts them from the start of the whole message.
        List<Emotes.Part> parts = Support.withoutCheers(Emotes.twitchParts("Cheer100 Kappa Kappa hi", "25:9-13,15-19"), 100);
        assertEquals("Kappa Kappa hi", text(parts));
        assertTrue(parts.get(0).emote());
        // A cheer with nothing else said is support only; with words, they stay when support is hidden.
        int[] kind = new int[1];
        assertEquals("💎\u00a0100\u00a0Bits", text(Support.line(Support.bits(100), Support.withoutCheers(Emotes.twitchParts("Cheer100", ""), 100), kind)));
        assertEquals(LiveChat.SUPPORT_ONLY, kind[0]);
        List<Emotes.Part> line = Support.line(Support.bits(100), Support.withoutCheers(Emotes.twitchParts("Cheer100 hi", ""), 100), kind);
        assertEquals("💎\u00a0100\u00a0Bits\nhi", text(line)); // what they said on its own line
        assertEquals("hi", said(line));
        assertEquals(LiveChat.WITH_SUPPORT, kind[0]);
    }

    /** A past stream's Twitch page writes cheers as words, without the Bits: the cheers' names tell them apart. */
    @Test
    public void pageCheersCountByName() {
        java.util.Set<String> names = new java.util.HashSet<>(java.util.Arrays.asList(Emotes.GLOBAL_CHEERS));
        names.add("mychannelcheer");
        List<List<Emotes.Part>> said = new ArrayList<>();
        // The shapes of real cheers read off Twitch's page (2026-12-14), with other words.
        assertEquals(4, Support.pageCheers(Emotes.twitchParts("Cheer1 Cheer1 Cheer1 Cheer1 take it to them", ""), names, said));
        assertEquals("take it to them", text(said.get(0)));
        said.clear();
        assertEquals(5, Support.pageCheers(Emotes.twitchParts("WOW Cheer1 Cheer1 Cheer1 Cheer1 Cheer1", ""), names, said));
        assertEquals("WOW", text(said.get(0)));
        said.clear();
        assertEquals(1100, Support.pageCheers(Emotes.twitchParts("MyChannelCheer1000 party100 nice", ""), names, said));
        assertEquals("nice", text(said.get(0)));
        said.clear();
        assertEquals(1, Support.pageCheers(Emotes.twitchParts("Cheer1", ""), names, said));
        assertTrue(said.get(0).isEmpty());
        said.clear();
        assertEquals(0, Support.pageCheers(Emotes.twitchParts("reached level3 at minute5", ""), names, said)); // not cheers' names
        assertEquals("reached level3 at minute5", text(said.get(0)));
    }

    @Test
    public void wordsStayWhenSupportIsHidden() {
        int[] kind = new int[1];
        List<Emotes.Part> said = new ArrayList<>();
        said.add(new Emotes.Part("hello", null));
        List<Emotes.Part> line = Support.line("💰 $5", said, kind);
        assertEquals("💰\u00a0$5\nhello", text(line));
        assertEquals(LiveChat.WITH_SUPPORT, kind[0]);
        // Support hidden, chat on: what they said still shows. The label part is marked as support, which is what
        // Support.show takes off the line on screen (that step needs Android's text classes, so a device checks it).
        assertTrue(line.get(0).support);
        assertEquals("hello", said(line));
        assertFalse(LiveChat.hidden(LiveChat.flags(false, false, kind[0], false), false, false, false, false));
        // The label's words are never taken for emotes, nor for what was said (a bot's "!command", emote-only).
        assertEquals("💰\u00a0$5\nhello", text(Emotes.withWords(line, java.util.Collections.singletonMap("$5", "https://example.invalid/e.png"))));
        assertEquals("hello", LiveChat.textOf(line));
        assertEquals("⭐\u00a0Subscribed", text(Support.line("⭐ Subscribed", null, kind)));
        assertEquals(LiveChat.SUPPORT_ONLY, kind[0]); // support on its own: a line the setting hides
        assertEquals("hello", text(Support.line(null, said, kind)));
        assertEquals(LiveChat.NO_SUPPORT, kind[0]);
        assertEquals(1, said.size()); // the caller's list isn't changed
    }

    @Test
    public void supportOnlyLinesHideWithTheSetting() {
        assertTrue(LiveChat.hidden(LiveChat.SUPPORT, false, false, false, false));
        assertFalse(LiveChat.hidden(LiveChat.SUPPORT, true, true, true, false));
        assertFalse(LiveChat.hidden(0, false, false, false, false));
        assertTrue(LiveChat.hidden(LiveChat.SUPPORT | LiveChat.HIDDEN_USER, false, false, true, false));
    }

    /** Support, with or without words, is never an emote-only message: hiding those never hides it. */
    @Test
    public void supportIsNeverEmoteOnly() {
        for (int kind : new int[]{LiveChat.WITH_SUPPORT, LiveChat.SUPPORT_ONLY}) {
            int f = LiveChat.flags(true, false, kind, false);
            assertEquals(0, f & LiveChat.EMOTE_ONLY);
            assertFalse(LiveChat.hidden(f, true, false, true, false)); // emote-only hidden, support shown
        }
        // Words with support, support hidden: still not emote-only, so emote-only words from a resub stay.
        assertFalse(LiveChat.hidden(LiveChat.flags(true, false, LiveChat.WITH_SUPPORT, false), true, false, false, false));
        // An ordinary emote-only message still hides.
        assertTrue(LiveChat.hidden(LiveChat.flags(true, false, LiveChat.NO_SUPPORT, false), true, false, true, false));
    }

    /** Twitch's sub notices read as one short line; a gift that's part of a mass gift says nothing (its mass gift's line does). */
    @Test
    public void twitchNotices() {
        assertEquals("⭐ Subscribed", Support.twitch("sub", 1, "", 0, 0, false, ""));
        assertEquals("🔁 Resubscribed · 14 months", Support.twitch("resub", 14, "", 0, 0, false, ""));
        assertEquals("🎁 Gifted a sub to Demo", Support.twitch("subgift", 0, "Demo", 0, 0, false, ""));
        assertNull(Support.twitch("subgift", 0, "Demo", 0, 0, true, "")); // its mass gift's line says it
        assertEquals("🎁 Gifted 1,000 subs", Support.twitch("submysterygift", 0, "", 1000, 0, false, ""));
        assertEquals("🚀 Raided with 42 viewers", Support.twitch("raid", 0, "", 0, 42, false, ""));
        assertNull(Support.twitch("announcement", 0, "", 0, 0, false, "")); // not support
        assertNull(Support.twitch(null, 0, "", 0, 0, false, ""));
        assertEquals("💎 100 Bits", Support.bits(100));
        assertEquals("💎 1 Bit", Support.bits(1));
        assertEquals("🚀 Raided with 1 viewer", Support.twitch("raid", 0, "", 0, 1, false, ""));
        assertNull(Support.bits(0));
    }

    /** Twitch's kinds of sub, as its chat sends them (the plans seen in real chats, 2026-12-14: Prime, 1000, 2000, 3000). */
    @Test
    public void twitchSubKinds() {
        assertEquals("⭐ Subscribed · 👑 Prime", Support.twitch("sub", 1, "", 0, 0, false, "Prime"));
        assertEquals("⭐ Subscribed · 🥉 Tier 1", Support.twitch("sub", 1, "", 0, 0, false, "1000"));
        assertEquals("⭐ Subscribed · 🥈 Tier 2", Support.twitch("sub", 1, "", 0, 0, false, "2000"));
        assertEquals("🔁 Resubscribed · 14 months · 🥇 Tier 3", Support.twitch("resub", 14, "", 0, 0, false, "3000"));
        assertEquals("🔁 Resubscribed · 3 months · 👑 Prime", Support.twitch("resub", 3, "", 0, 0, false, "Prime"));
        assertEquals("🎁 Gifted a sub to Demo · 🥉 Tier 1", Support.twitch("subgift", 1, "Demo", 0, 0, false, "1000"));
        assertEquals("🎁 Gifted 5 subs · 🥈 Tier 2", Support.twitch("submysterygift", 0, "", 5, 0, false, "2000"));
        assertEquals("⭐ Upgraded from Prime · 🥉 Tier 1", Support.twitch("primepaidupgrade", 0, "", 0, 0, false, "1000"));
        assertEquals("⭐ Continued a gifted sub", Support.twitch("giftpaidupgrade", 0, "", 0, 0, false, ""));
        assertEquals("⭐ Subscribed", Support.twitch("sub", 1, "", 0, 0, false, "odd")); // a plan it doesn't know: nothing said
        // A past stream's page writes subs as the person's own line, starting with their name.
        assertTrue(Support.pageNotice("Demo", "demo subscribed at Tier 2."));
        assertFalse(Support.pageNotice("Demo", "hello demo"));
        assertFalse(Support.pageNotice("", " subscribed"));
        // Only Twitch's own wording after the name: someone starting a message with their own name is chatting.
        assertFalse(Support.pageNotice("Demo", "Demo is here, good game"));
        assertFalse(Support.pageNotice("Demo", "demo subscribers rule"));
        assertTrue(Support.pageNotice("Demo", "Demo gifted a Tier 1 sub to PineWarbler!"));
        assertTrue(Support.pageNotice("Demo", "Demo is gifting 5 Tier 1 Subs to Chan's community!"));
        assertTrue(Support.pageNotice("Demo", "Demo converted from a Prime sub to a Tier 1 sub!"));
    }

    /**
     * Found on the Google TV (2026-12-15, a real Twitch past stream in multi-view): its resubs showed as plain chat and
     * Chat stats said "Support earnings —". The reader got the page's rewritten words; it now gets Twitch's (__rwRaw),
     * and page subs count as live chat's notices for them, in both ways the replay is shown.
     */
    @Test
    public void pastStreamSubsCountLikeLiveOnes() throws Exception {
        assertArrayEquals(new String[]{"sub", "2000"}, Support.pageNoticeKind("Demo", "Demo subscribed at Tier 2."));
        assertArrayEquals(new String[]{"resub", "Prime"}, Support.pageNoticeKind("Demo",
                "Demo subscribed with Prime. They've subscribed for 74 months, currently on a 3 month streak!"));
        assertArrayEquals(new String[]{"resub", "1000"}, Support.pageNoticeKind("demo", "Demo subscribed at Tier 1. They've subscribed for 79 months!"));
        assertArrayEquals(new String[]{"subgift", "3000"}, Support.pageNoticeKind("Demo", "Demo gifted a Tier 3 sub to PineWarbler!"));
        assertNull("each gift has its own line", Support.pageNoticeKind("Demo", "Demo is gifting 5 Tier 1 Subs to Chan's community!"));
        assertNull("not counted live either", Support.pageNoticeKind("Demo", "Demo is continuing the Gift Sub they got from Chan!"));
        assertNull(Support.pageNoticeKind("Demo", "Demo is here, good game"));
        assertNull(Support.pageNoticeKind("Demo", "subscribed at Tier 2."));
        // Live chat's notice handling takes these as they are
        assertEquals(2, ChatStats.tier(Support.pageNoticeKind("Demo", "Demo subscribed at Tier 2.")[1]));
        assertEquals(0, ChatStats.tier(Support.pageNoticeKind("Demo", "Demo subscribed with Prime.")[1]));
        // Counted where the lines are read, in both ways: Sidestream's panel (multi-view) and the page's own chat
        assertTrue(DriftTest.src("ChatPanel.java").contains("Support.countPage(stats, m.user, m.text, m.at, parts, cheers);"));
        assertTrue(DriftTest.src("WebStream.java").contains("Support.countPageLine(chatStats, pageMessage(j, lineAt), twitchCheers);"));
        String web = DriftTest.src("WebStream.java");
        assertTrue(web.contains("var ps=[],rw=li.__rwRaw,st=!!rw,tw=d.createTreeWalker(rw||li,5)"));
    }

    @Test
    public void otherServices() {
        assertEquals("💰 $2.50", Support.dollars(250));
        assertEquals("💰 $5", Support.dollars(500));
        assertNull(Support.dollars(0));
        assertEquals("💰 $3", Support.odysee(3, true));
        assertEquals("💰 12.50 LBC", Support.odysee(12.5, false));
        assertNull(Support.odysee(0, false));
        assertEquals("💰 $100000000000000000000", Support.odysee(1e20, true)); // every digit, not cut to the largest long
        assertEquals("💰 US$4.99", Support.youTube("", "US$4.99", 1));
        assertNull(Support.youTube("", "", 1)); // a plain message
        assertEquals("💰 ₹100 · Super Sticker", Support.youTube("sticker", "₹100", 1));
        assertEquals("⭐ New member", Support.youTube("member", "", 1));
        assertEquals("🎁 Gifted 5 memberships", Support.youTube("gift", "", 5));
        KickSupport.Event e = KickSupport.parse("App\\Events\\SubscriptionEvent", "{\"username\":\"demo\",\"months\":3}");
        assertEquals("🔁 Resubscribed · 3 months", Support.kick(e));
        e = KickSupport.parse("App\\Events\\StreamHostedEvent", "{\"message\":{\"numberOfViewers\":42},\"user\":{\"username\":\"demo\"}}");
        assertEquals("🚀 Hosted with 42 viewers", Support.kick(e));
    }

    /** Every kind of Twitch sub notice, the anonymous ones and the edge cases too. */
    @Test
    public void twitchSubEdgeCases() {
        assertEquals("🎁 Gifted a sub · 🥉 Tier 1", Support.twitch("anonsubgift", 0, "", 0, 0, false, "1000"));
        assertEquals("🎁 Gifted a sub to CedarLoop · 👑 Prime", Support.twitch("subgift", 0, "CedarLoop", 0, 0, false, "Prime"));
        assertEquals("🎁 Gifted a sub", Support.twitch("subgift", 0, "", 0, 0, false, "")); // no recipient said
        assertNull(Support.twitch("subgift", 0, "CedarLoop", 0, 0, true, "1000")); // one of a mass gift: the gift line says it
        assertEquals("🎁 Gifted 5 subs · 🥈 Tier 2", Support.twitch("anonsubmysterygift", 0, "", 5, 0, false, "2000"));
        assertEquals("🎁 Gifted a sub", Support.twitch("submysterygift", 0, "", 1, 0, false, ""));
        assertEquals("⭐ Continued a gifted sub · 🥉 Tier 1", Support.twitch("anongiftpaidupgrade", 0, "", 0, 0, false, "1000"));
        assertEquals("🔁 Resubscribed · 🥇 Tier 3", Support.twitch("resub", 1, "", 0, 0, false, "3000")); // a first month again
        assertEquals("⭐ Subscribed · 👑 Prime", Support.twitch("sub", 0, "", 0, 0, false, "prime"));
        assertEquals("⭐ Subscribed", Support.twitch("sub", 0, "", 0, 0, false, "4000")); // a plan we don't know: no tier
        assertEquals("🚀 Raided with 12 viewers", Support.twitch("raid", 0, "", 0, 12, false, "1000")); // a raid has no plan
        assertNull(Support.twitch("bitsbadgetier", 0, "", 0, 0, false, ""));
        assertEquals(0, Support.tier("PRIME"));
        assertEquals(-1, Support.tier(""));
    }

    /** Only cheers adding up to the Bits sent go: another word that looks like one ("Party100") stays. */
    @Test
    public void cheerRemovalEdgeCases() {
        assertEquals("Party100 hi", said(Support.withoutCheers(parts("Cheer100 Party100 hi"), 100)));
        assertEquals("hi", said(Support.withoutCheers(parts("Cheer100 Party100 hi"), 200))); // both were cheers
        assertEquals("level3 gg", said(Support.withoutCheers(parts("level3 gg"), 50))); // nothing adds up: all stay
        // Past ten kinds of cheer in one message the search stops: everything stays rather than guessing.
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 11; i++) many.append("Kind").append((char) ('a' + i)).append("1 ");
        assertEquals(many.toString().trim(), said(Support.withoutCheers(parts(many.toString().trim()), 11)));
    }

    private static List<Emotes.Part> parts(String text) {
        List<Emotes.Part> p = new ArrayList<>();
        p.add(new Emotes.Part(text, null));
        return p;
    }

    private static String said(List<Emotes.Part> parts) {
        StringBuilder b = new StringBuilder();
        for (Emotes.Part p : parts) if (!p.support) b.append(p.text);
        return b.toString();
    }

    private static String text(List<Emotes.Part> parts) {
        StringBuilder b = new StringBuilder();
        for (Emotes.Part p : parts) b.append(p.text);
        return b.toString();
    }

    /** A past-stream page's sub lines say it as live chat does, with the name once (real wording from Twitch's page). */
    @Test
    public void pageSubLinesSayItAsLiveChatDoes() {
        assertEquals("🔁\u00a0Resubscribed · 39\u00a0months · 🥉\u00a0Tier\u00a01", Support.pageSub("eddy_peanut",
                "eddy_peanut subscribed at Tier 1. They've subscribed for 39 months, currently on a 39 month streak!"));
        assertEquals("🔁\u00a0Resubscribed · 5\u00a0months · 👑\u00a0Prime", Support.pageSub("Loppers03",
                "loppers03 subscribed with Prime. They've subscribed for 5 months, currently on a 3 month streak!"));
        assertEquals("⭐\u00a0Subscribed · 🥇\u00a0Tier\u00a03", Support.pageSub("NewFan", "NewFan subscribed at Tier 3."));
        assertEquals("🔁\u00a0Resubscribed · 👑\u00a0Prime", Support.pageSub("a", "a subscribed with Prime. They've subscribed for 1 month!"));
        // The same words live chat shows for the same sub (its label kept together in Support.line too).
        assertEquals(Support.keep(Support.twitch("resub", 39, null, 0, 0, false, "1000")), Support.pageSub("x",
                "x subscribed at Tier 1. They've subscribed for 39 months, currently on a 39 month streak!"));
        // Written another way (a gift, another language): only the repeated name goes.
        assertEquals("gifted a Tier 1 sub to PineWarbler!", Support.pageSub("QuietHarbor", "QuietHarbor gifted a Tier 1 sub to PineWarbler!"));
        assertEquals("s'est abonné au niveau 1.", Support.pageSub("Remi", "Remi s'est abonné au niveau 1."));
    }

    /**
     * Owner: a tier's number ran into what was said ("· Tier 1  love the stream"): the label ends its own line, so the
     * words start under it, on every service's chat.
     */
    @Test
    public void wordsStartUnderTheLabel() {
        int[] kind = new int[1];
        List<Emotes.Part> said = new ArrayList<>();
        said.add(new Emotes.Part("love the stream", null));
        List<Emotes.Part> line = Support.line(Support.twitch("resub", 5, "", 0, 0, false, "1000"), said, kind);
        assertEquals("🔁\u00a0Resubscribed · 5\u00a0months · 🥉\u00a0Tier\u00a01\nlove the stream", text(line));
        assertEquals("love the stream", said(line));
        assertEquals("💰\u00a0$5", text(Support.line("💰 $5", null, kind))); // nothing said: no empty line under it
    }

    /** Chat says support with Chat stats' icons: 🔁 for a resub, a medal per tier, the crown for Prime. */
    @Test
    public void sameIconsAsChatStats() {
        assertEquals("🔁", Support.STATS_ICONS.get("Resubs"));
        assertTrue(Support.twitch("resub", 2, "", 0, 0, false, "").startsWith("🔁 "));
        assertTrue(Support.twitch("sub", 1, "", 0, 0, false, "Prime").endsWith(" · 👑 Prime"));
        String[] medals = {"🥉", "🥈", "🥇"};
        for (int t = 1; t <= 3; t++) {
            assertEquals(medals[t - 1], Support.STATS_ICONS.get("Tier " + t));
            assertTrue(Support.twitch("sub", 1, "", 0, 0, false, t + "000").endsWith(" · " + medals[t - 1] + " Tier " + t));
        }
    }

    /** Where the channel has its own pictures (Twitch, Kick), the label shows them in place of the emoji, as Chat stats does. */
    @Test
    public void channelPicturesInTheLabel() {
        java.util.Map<String, String> pics = new java.util.HashMap<>();
        pics.put("New subs", "https://example.invalid/sub.png");
        pics.put("Tier 1", "https://example.invalid/t1.png");
        int[] kind = new int[1];
        List<Emotes.Part> said = new ArrayList<>();
        said.add(new Emotes.Part("hi", null));
        List<Emotes.Part> line = Support.line("⭐ Subscribed · 🥉 Tier 1", said, kind);
        List<Emotes.Part> out = Support.pictured(line, pics);
        assertEquals(5, out.size());
        assertEquals("https://example.invalid/sub.png", out.get(0).url);
        assertEquals("⭐", out.get(0).text); // the emoji kept as its text, shown if the picture can't be
        assertEquals("\u00a0Subscribed · ", out.get(1).text);
        assertEquals("https://example.invalid/t1.png", out.get(2).url);
        assertEquals("\u00a0Tier\u00a01\n", out.get(3).text);
        for (int i = 0; i < 4; i++) assertTrue(out.get(i).support); // all of it goes when support is hidden
        assertFalse(out.get(4).support);
        assertEquals("hi", out.get(4).text);
        assertEquals("hi", said(out));
        // No picture for it (a resub's 🔁; Prime without the crown): the line as it was, the same list
        List<Emotes.Part> resub = Support.line("🔁 Resubscribed · 👑 Prime", said, kind);
        assertSame(resub, Support.pictured(resub, pics));
        assertSame(line, Support.pictured(line, java.util.Collections.emptyMap()));
        // Words someone said are never changed, emoji and all
        List<Emotes.Part> plain = new ArrayList<>();
        plain.add(new Emotes.Part("⭐ nice 🥉", null));
        assertSame(plain, Support.pictured(plain, pics));
        // Other sites have none to look up; a line without support never asks
        assertTrue(Support.sitePictures(Service.YOUTUBE, "x").isEmpty());
        assertSame(plain, Support.pictured(plain, Service.TWITCH, "123"));
    }

    /** One lookup for the channel's pictures, shared by Chat stats and chat; drawn at badge size, hidden with the label. */
    @Test
    public void picturesSharedAndHiddenWithTheLabel() throws Exception {
        assertTrue(DriftTest.src("ChatStats.java").contains("Map<String, String> ready = Support.sitePictures(svc, id);"));
        assertTrue(DriftTest.src("LiveChat.java").contains("Support.pictured(Emotes.withWords(parts, w), service, channelId)"));
        assertTrue(DriftTest.src("ChatPanel.java").contains("Emotes.render(Support.pictured(parts, emoteService, emoteChannel), how,"));
        String em = DriftTest.src("Emotes.java");
        assertTrue(em.contains("if (supportFrom >= 0 && !p.support) {"));
        // …drawn as a badge is (badgeSpan: not a profile picture, no gap, always shown: the label hides it), over the picture's place
        assertTrue(em.contains("if (p.kind == Pending.SUPPORT) return badgeSpan(c, new Part(\"\", p.url), pic, false, textPx, 0, () -> true);"));
        assertTrue(em.contains("if (span != null && b.length() > start) b.setSpan(span, start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);"));
        assertTrue(DriftTest.src("Support.java").contains("l.text = b.subSequence(l.at, end); // pictures and all"));
    }

    /** A support line's picture (the sub badge, the Cheer gem) is never counted as an emote in Top emote. */
    @Test
    public void supportPicturesAreNoEmotes() {
        assertTrue(ChatStats.isEmote(new Emotes.Part("KEKW", "https://example.invalid/e.png")));
        assertFalse(ChatStats.isEmote(new Emotes.Part("⭐", "https://example.invalid/sub.png", true)));
        assertFalse(ChatStats.isEmote(new Emotes.Part("hello", null)));
        assertFalse(ChatStats.isEmote(new Emotes.Part(" ", "https://example.invalid/e.png")));
        java.util.Map<String, String> pics = java.util.Collections.singletonMap("Bits", "https://example.invalid/gem.png");
        int[] kind = new int[1];
        for (Emotes.Part p : Support.pictured(Support.line(Support.bits(100), null, kind), pics))
            assertFalse(p.text, ChatStats.isEmote(p));
    }

    /**
     * Chat never waits for the channel's pictures (that held every later line, then let them out in a burst): the first
     * support line shows emoji while they load in the background, and the load holds no lock others wait on.
     */
    @Test
    public void chatNeverWaitsForPictures() throws Exception {
        String sup = DriftTest.src("Support.java");
        int at = sup.indexOf("static List<Emotes.Part> pictured(List<Emotes.Part> parts, Service svc, String id)");
        String body = sup.substring(at, sup.indexOf("}", sup.indexOf("return parts;", at)));
        assertTrue(body.contains("sitePicturesNow(svc, id)"));
        assertFalse(body.contains("sitePictures(svc, id)"));
        String now = sup.substring(sup.indexOf("static Map<String, String> sitePicturesNow("), sup.indexOf("return java.util.Collections.emptyMap();\n    }\n", sup.indexOf("static Map<String, String> sitePicturesNow(")));
        assertTrue(now.contains("Workers.IMAGES.execute("));
        String load = sup.substring(sup.indexOf("static Map<String, String> sitePictures(Service svc"), sup.indexOf("static Map<String, String> sitePicturesNow("));
        int lock = load.indexOf("synchronized (sitePics)"), fetch = load.indexOf("Emotes.fetch(");
        assertTrue(lock > fetch); // only around putting the result away, after the downloads
        assertTrue(Support.sitePicturesNow(Service.RUMBLE, "x").isEmpty());
    }

    /**
     * Seen on the Google TV (2026-12-15): a real resub wrapped as "… · 👑" / "Prime", its icon apart from its word. A
     * support label now wraps only between its pieces, in Sidestream's chat and on Twitch's own replay page alike.
     */
    @Test
    public void labelsWrapOnlyBetweenPieces() throws Exception {
        assertEquals("🔁\u00a0Resubscribed · 32\u00a0months · 👑\u00a0Prime", Support.keep("🔁 Resubscribed · 32 months · 👑 Prime"));
        assertEquals(Support.keep("💎 100 Bits"), Support.keep(Support.keep("💎 100 Bits"))); // the same however often
        assertNull(Support.keep(null));
        int[] kind = new int[1];
        assertEquals("🎁\u00a0Gifted\u00a0a\u00a0sub · 🥉\u00a0Tier\u00a01", Support.line("🎁 Gifted a sub · 🥉 Tier 1", null, kind).get(0).text);
        for (java.util.Map<String, String> byPlan : Support.pageSubLabels().values())
            for (String label : byPlan.values()) assertEquals(label, Support.keep(label)); // the page's labels too
        assertTrue(DriftTest.src("WebStream.java").contains("JSONObject.quote(Support.keep(Support.bits(1)))"));
    }

    /**
     * Cheer names are looked for in time that grows only with the line, even in long runs of digits or letters that
     * never make a cheer: a name only starts after a space, so no run is tried again from inside itself.
     */
    @Test(timeout = 3000)
    public void cheerNamesFoundQuickly() {
        String zeros = "0".repeat(400_000), letterThenZeros = "a" + "0".repeat(400_000);
        assertEquals(zeros + " hi", cheer(zeros + " Cheer100 hi", "", 100));
        assertEquals(letterThenZeros, cheer(letterThenZeros + " Cheer100", "", 100));
        assertEquals("1".repeat(400_000), cheer("1".repeat(400_000) + " Cheer100", "", 100));
    }

    /** A cheer line's words end without trailing spaces, quickly even after a long run of spaces (it was time squared). */
    @Test(timeout = 3000)
    public void cheerWordsTrimmedQuickly() {
        assertEquals("hi there", Support.trimEnd("hi there \t \n"));
        assertEquals("", Support.trimEnd(" \t"));
        assertEquals(" a", Support.trimEnd(" a"));
        String many = "\t".repeat(200_000) + "x";
        assertEquals(many, Support.trimEnd(many));
        assertEquals("hi", cheer("Cheer100 hi     ", "", 100));
        String said = "hi" + " \t".repeat(100_000) + "x Cheer100";
        assertTrue(cheer(said, "", 100).endsWith("x"));
    }
}

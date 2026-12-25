package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Hidden chatters (owner, 2026-12-25): a username is typed and joins its service's list, in the player's Chat menu,
 * in Settings and on the page; each name on the list can be shown again by itself. There is no list for all services.
 */
public class HiddenChattersTest {
    private static List<String> names(Store store, Service service) {
        return new ArrayList<>(store.hiddenChatters(service));
    }

    @Test
    public void aNameJoinsItsServicesListAndLeavesItAlone() {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        assertEquals("the name as saved", "troll", store.setChatterHidden(Service.TWITCH, " @Troll ", true));
        assertTrue(store.chatterHidden(Service.TWITCH, "TROLL"));
        assertFalse("another service's chat still shows that name", store.chatterHidden(Service.KICK, "troll"));
        assertEquals("spam bot", store.setChatterHidden(Service.TWITCH, "Spam Bot", true));
        assertEquals("x", store.setChatterHidden(Service.TWITCH, "x", true));
        assertEquals("in the order hidden", Arrays.asList("troll", "spam bot", "x"), names(store, Service.TWITCH));
        assertEquals("a new Store reads the same list", Arrays.asList("troll", "spam bot", "x"), names(new Store(app), Service.TWITCH));

        int writes = app.file("settings").writes;
        assertNull("hidden already: nothing changes", store.setChatterHidden(Service.TWITCH, "troll", true));
        assertNull("never hidden: nothing to show again", store.setChatterHidden(Service.TWITCH, "nobody", false));
        assertNull("nothing typed", store.setChatterHidden(Service.TWITCH, " , ", true));
        assertNull(store.setChatterHidden(Service.TWITCH, " @ ", true));
        assertEquals("and nothing is saved", writes, app.file("settings").writes);

        assertEquals("spam bot", store.setChatterHidden(Service.TWITCH, "spam bot", false));
        assertEquals("one name goes, the others stay", Arrays.asList("troll", "x"), names(store, Service.TWITCH));
        assertEquals("one save for it", writes + 1, app.file("settings").writes);
        assertFalse(store.chatterHidden(Service.TWITCH, "Spam Bot"));
        assertTrue(store.chatterHidden(Service.TWITCH, "x"));
        assertFalse("no service, no list", store.chatterHidden(null, "x"));
    }

    /**
     * What is typed is one name, commas and all (a channel's name on YouTube or Rumble can have one): it used to be cut
     * at the comma into two names, which never matched that chatter and hid anybody called by one half.
     */
    @Test
    public void aNameWithACommaIsOneName() {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        assertEquals("smith john", store.setChatterHidden(Service.RUMBLE, "Smith, John", true));
        assertEquals(Collections.singletonList("smith john"), names(store, Service.RUMBLE));
        assertTrue("as chat draws it", store.chatterHidden(Service.RUMBLE, "Smith, John"));
        assertTrue(store.chatterHidden(Service.RUMBLE, "smith,john"));
        assertFalse("not everybody called John", store.chatterHidden(Service.RUMBLE, "John"));
        assertFalse(store.chatterHidden(Service.RUMBLE, "Smith"));
        assertEquals("a second name stays apart from it in what's saved", "other", store.setChatterHidden(Service.RUMBLE, "other", true));
        assertEquals(Arrays.asList("smith john", "other"), names(new Store(app), Service.RUMBLE));
        assertEquals("shown again the way it was typed", "smith john", store.setChatterHidden(Service.RUMBLE, "Smith, John", false));
        assertEquals(Collections.singletonList("other"), names(store, Service.RUMBLE));
    }

    /** The names each service's chat draws, as a viewer would type them from the screen. */
    private static String drawnName(Service s) {
        switch (s) {
            case TWITCH: return LiveChat.twitchLine("@display-name=RiverAtlas;color=#1E90FF :riveratlas!riveratlas@riveratlas.tmi.twitch.tv PRIVMSG #demo :hello").user;
            case KICK: return "River_Atlas99"; // sender.username
            case YOUTUBE: return "@RiverAtlas-x7k"; // a handle; the page gives it with its @, chat draws it without
            case ODYSEE: return "@RiverAtlas"; // channel_name
            case RUMBLE: return "River Atlas, Live"; // a channel's name, when they post as one
            default: return "RiverAtlas"; // Vaughn: the IRC nick
        }
    }

    /** Owner, 2026-12-25: "make sure the hidden chatters feature works for all services". */
    @Test
    public void everyServicesChatHidesTheNameItDraws() throws Exception {
        assertEquals("the display name Twitch sent", "RiverAtlas", drawnName(Service.TWITCH));
        List<Service> withChat = ChatMetric.services();
        assertEquals("Kick, Odysee, Rumble, Twitch, Vaughn and YouTube", 6, withChat.size());
        for (Service s : withChat) {
            FakePrefs.App app = new FakePrefs.App();
            Store store = FakePrefs.store(app);
            String drawn = drawnName(s);
            assertFalse(s.name(), LiveChat.hidden(LiveChat.flags(false, false, LiveChat.NO_SUPPORT, store.chatterHidden(s, drawn)), false, false, true, true));
            assertNotNull(s.name(), store.setChatterHidden(s, drawn, true));
            int line = LiveChat.flags(false, false, LiveChat.NO_SUPPORT, store.chatterHidden(s, drawn));
            assertTrue(s.name() + ": their line goes", LiveChat.hidden(line, false, false, true, true));
            int paid = LiveChat.flags(false, false, LiveChat.WITH_SUPPORT, store.chatterHidden(s, drawn));
            assertTrue(s.name() + ": their support too", LiveChat.hidden(paid, false, false, true, true));
            assertTrue(s.name() + ": whatever the capitals", store.chatterHidden(s, drawn.toUpperCase(java.util.Locale.ROOT)));
            assertFalse(s.name() + ": nobody else", LiveChat.hidden(LiveChat.flags(false, false, LiveChat.NO_SUPPORT, store.chatterHidden(s, "SomeoneElse")), false, false, true, true));
            for (Service other : withChat)
                if (other != s) assertFalse(s + " list, " + other + " chat", store.chatterHidden(other, drawn));
            assertNotNull(store.setChatterHidden(s, drawn, false));
            assertFalse(s.name() + ": shown again", store.chatterHidden(s, drawn));
            // Typed on the TV's keyboard: small letters, no @ in front.
            String typed = drawn.toLowerCase(java.util.Locale.ROOT).replaceFirst("^@", "");
            assertNotNull(store.setChatterHidden(s, typed, true));
            assertTrue(s.name() + ": typed in small letters, without the @", store.chatterHidden(s, drawn));
            assertNotNull(store.setChatterHidden(s, typed, false));
        }
        // Every chat drawn by the app itself (live, and Kick's and the multi-view's replay) asks with the name it draws and its service…
        String live = Sources.main("LiveChat"), panel = Sources.main("ChatPanel"), web = Sources.main("WebStream");
        assertTrue(live.contains("tag(t, line.user, r.emoteOnly, isBot(line.user, textOf(r.parts)), line.support, store, currentChannel == null ? null : currentChannel.service);"));
        assertTrue(panel.contains("LiveChat.tag(t, m.user, m.emoteOnly, LiveChat.isBot(m.user, m.text), m.support, store, emoteService);"));
        assertTrue(Sources.method(live, "    static void tag(View line, String user, boolean emoteOnly, boolean bot, int support, Store store, Service service) {")
                .contains("int f = flags(emoteOnly, bot, support, store.chatterHidden(service, user));"));
        // …and the two chats that are pages (YouTube's and Twitch's replays) are sent their own service's list.
        assertTrue(web.contains("hiddenChattersJson(Service.YOUTUBE)") && web.contains("hiddenChattersJson(Service.TWITCH)"));
    }

    /**
     * Owner, 2026-12-25: no way around it. Writing under their other name doesn't get a hidden chatter through: a
     * Rumble account as its channel (and back), a Twitch chatter whose name is drawn in other letters than the login.
     */
    @Test
    public void writingUnderTheirOtherNameDoesNotGetThemThrough() throws Exception {
        Store store = FakePrefs.store(new FakePrefs.App());
        store.setChatterHidden(Service.RUMBLE, "akaAccount", true);
        assertFalse("not known as that account yet", store.chatterHidden(Service.RUMBLE, "Aka Channel"));
        Store.alsoKnownAs(Service.RUMBLE, "Aka Channel", "akaAccount"); // chat brought a line the account wrote as its channel
        assertTrue(store.chatterHidden(Service.RUMBLE, "Aka Channel"));
        assertFalse("the same names on another service are other people", store.chatterHidden(Service.KICK, "Aka Channel"));
        assertFalse(store.chatterHidden(Service.RUMBLE, "Someone Else"));
        store.setChatterHidden(Service.RUMBLE, "akaAccount", false);
        assertFalse("shown again: under both names", store.chatterHidden(Service.RUMBLE, "Aka Channel"));
        // …and back: the channel hidden, they write as the account (told once, whichever way round).
        store.setChatterHidden(Service.RUMBLE, "Aka Channel", true);
        assertTrue(store.chatterHidden(Service.RUMBLE, "akaAccount"));
        // A second channel of theirs is no way around it either, and learning it forgets none of the others.
        assertFalse(store.chatterHidden(Service.RUMBLE, "Second Channel"));
        Store.alsoKnownAs(Service.RUMBLE, "Second Channel", "akaAccount");
        assertTrue("the first channel is hidden: so is the second", store.chatterHidden(Service.RUMBLE, "Second Channel"));
        assertTrue(store.chatterHidden(Service.RUMBLE, "akaAccount"));
        assertTrue(store.chatterHidden(Service.RUMBLE, "Aka Channel"));
        store.setChatterHidden(Service.RUMBLE, "Aka Channel", false);
        store.setChatterHidden(Service.RUMBLE, "second channel", true);
        assertTrue("hidden by the second, writing as the first", store.chatterHidden(Service.RUMBLE, "Aka Channel"));
        Store.alsoKnownAs(Service.RUMBLE, "Other Person", "otherAccount");
        assertFalse("someone else's names stay their own", store.chatterHidden(Service.RUMBLE, "Other Person"));
        store.setChatterHidden(Service.RUMBLE, "second channel", false);
        Store.alsoKnownAs(Service.RUMBLE, "same", " @SAME "); // one name: nothing to keep
        Store.alsoKnownAs(Service.RUMBLE, "", "x");

        LiveChat.TwitchLine t = LiveChat.twitchLine("@display-name=\u30ea\u30d0\u30fc;color=#1E90FF :river_jp!river_jp@river_jp.tmi.twitch.tv PRIVMSG #demo :hello");
        assertEquals("the name chat draws", "\u30ea\u30d0\u30fc", t.user);
        assertEquals("river_jp", t.login);
        store.setChatterHidden(Service.TWITCH, "river_jp", true); // typed with the TV's keyboard
        Store.alsoKnownAs(Service.TWITCH, t.user, t.login);
        assertTrue(store.chatterHidden(Service.TWITCH, t.user));

        // Only the newest are kept.
        for (int i = 0; i < Store.OTHER_NAMES_KEPT + 50; i++) Store.alsoKnownAs(Service.VAUGHN, "nick" + i, "other" + i);
        store.setChatterHidden(Service.VAUGHN, "other0", true);
        store.setChatterHidden(Service.VAUGHN, "other" + (Store.OTHER_NAMES_KEPT + 49), true);
        assertFalse("the oldest is forgotten", store.chatterHidden(Service.VAUGHN, "nick0"));
        assertTrue(store.chatterHidden(Service.VAUGHN, "nick" + (Store.OTHER_NAMES_KEPT + 49)));

        // Chat tells the other name before it draws the line.
        String live = Sources.main("LiveChat");
        ScreensTest.inOrder(live, "if (as != null && user != null) Store.alsoKnownAs(Service.RUMBLE, J.str(as, \"username\"), J.str(user, \"username\"));",
                "post(name, color, parts,");
        ScreensTest.inOrder(Sources.method(live, "    private void parseAndPost(String line, int myGen) {"),
                "if (!t.login.isEmpty() && !t.login.equalsIgnoreCase(t.user)) Store.alsoKnownAs(Service.TWITCH, t.user, t.login);", "post(t.user, color, parts,");
    }

    /** The pages read a name the way the app saves it, so a name hidden on the TV is found in a replay's page too. */
    @Test
    public void thePagesReadNamesAsTheAppDoes() throws Exception {
        org.json.JSONArray pairs = new org.json.JSONArray();
        for (String drawn : new String[]{"RiverAtlas", " @RiverAtlas-x7k ", "River Atlas, Live", "smith,john", "@ Spaced", "ÀÉÎ Name", "plain_name99",
                "a ,\tb", ",Lead", "Trail ,", "one,,two", "x , , y", "@a,b , c"})
            pairs.put(new org.json.JSONArray().put(drawn).put(Store.chatterName(drawn)));
        assertEquals("river atlas live", Store.chatterName("River Atlas, Live"));
        assertEquals("riveratlas-x7k", Store.chatterName(" @RiverAtlas-x7k "));
        assertEquals("the spaces around a comma go with it", "a b", Store.chatterName("a ,\tb"));
        assertEquals("lead", Store.chatterName(",Lead"));
        assertEquals("trail", Store.chatterName("Trail ,"));
        assertEquals("a b c", Store.chatterName("@a,b , c"));
        assertEquals("spaces inside a part stay", "two  words x", Store.chatterName("Two  Words,x"));
        EmbedTest.runScript("/chatter-name.js", WebStream.CHATTER_NAME_JS, pairs.toString());
    }

    /**
     * Code scanning, 2026-12-25 (java/polynomial-redos): a name comes from chat, and the pattern that took the commas
     * out of it grew slower with the square of a run of spaces. A long one is read at once now, by the pages too.
     */
    @Test(timeout = 4000)
    public void aLongNameIsReadAtOnce() {
        // The slow case: a long run of spaces with no comma after it (each place in it was tried, to its end), then one.
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < 200_000; i++) name.append('\t');
        for (int i = 0; i < 20; i++) assertEquals("x b", Store.chatterName(name + "x,b"));
        assertFalse("no pattern with spaces repeated around the comma", WebStream.CHATTER_NAME_JS.contains("\\s*"));
        assertTrue(WebStream.CHATTER_NAME_JS.contains("n.split(',').map(function(p){return p.trim();}).join(' ')"));
    }

    /** Lines already in chat follow a name hidden or shown again, without the stream being opened again. */
    @Test
    public void chatOnScreenFollows() {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        List<Object> before = LiveChat.styleKey(store, false);
        store.setChatterHidden(Service.RUMBLE, "troll", true);
        List<Object> hidden = LiveChat.styleKey(store, false);
        assertNotEquals(before, hidden);
        store.setChatterHidden(Service.RUMBLE, "troll", false);
        assertEquals(before, LiveChat.styleKey(store, false));
        for (Service s : Service.values()) assertTrue(s.name(), MultiView.chatFilterKey(Store.hiddenChattersKey(s)));
    }

    /** Names once saved for all services stay hidden: they move into each chat service's own list, once, and again after an older backup. */
    @Test
    public void theOldListForAllServicesMovesIntoEachService() throws Exception {
        FakePrefs.App app = new FakePrefs.App();
        FakePrefs saved = app.file("settings");
        saved.edit().putString("hiddenChatters", "Spam, bot1").putString("hiddenChatters_KICK", "bot1, own").apply();
        Store store = FakePrefs.store(app);
        assertFalse("the old list is gone", saved.contains("hiddenChatters"));
        assertEquals("its own names first, none twice", Arrays.asList("bot1", "own", "spam"), names(store, Service.KICK));
        assertEquals(Arrays.asList("spam", "bot1"), names(store, Service.TWITCH));
        for (Service s : Service.values()) {
            assertEquals(s.name(), s.liveChat(), store.chatterHidden(s, "spam"));
            assertEquals("no list for a service without chat", s.liveChat(), saved.contains(Store.hiddenChattersKey(s)));
        }

        int writes = saved.writes;
        FakePrefs.store(app);
        assertEquals("nothing left to move: nothing saved", writes, saved.writes);

        store.setChatterHidden(Service.TWITCH, "spam", false); // shown again on Twitch since
        saved.edit().putString("hiddenChatters", "late").apply(); // an older backup, or a TV with an older copy, brings the list back
        Store.invalidateCaches();
        Store again = new Store(app);
        assertFalse(saved.contains("hiddenChatters"));
        assertEquals(Arrays.asList("bot1", "late"), names(again, Service.TWITCH));
        assertEquals(Arrays.asList("bot1", "own", "spam", "late"), names(again, Service.KICK));
        assertTrue("a backup still brings these lists", Sources.main("Backup").contains("!key.startsWith(\"hiddenChatters\")"));
    }

    @Test
    public void thePopUpHidesWhatIsTypedAndListsTheNamesToShowAgain() throws Exception {
        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        List<String> heard = new ArrayList<>();
        java.util.function.BiConsumer<String, Boolean> hear = (name, hidden) -> heard.add(name + (hidden ? " hidden" : " shown"));

        List<Sheet.Row> rows = new ArrayList<>();
        ChatMenu.hiddenChatterRows(rows, store, Service.TWITCH, "", hear);
        assertEquals(1, rows.size());
        assertEquals("🙈  No hidden chatters", rows.get(0).title);
        rows.get(0).action.run();
        assertTrue(heard.isEmpty());

        store.setChatterHidden(Service.KICK, "kicker", true); // another service's: not listed here
        rows.clear();
        ChatMenu.hiddenChatterRows(rows, store, Service.TWITCH, " @Troll", hear);
        assertEquals(1, rows.size());
        assertEquals("🙈  Hide \"troll\"", rows.get(0).title);
        assertEquals("Their messages never show in Twitch chat", rows.get(0).value);
        assertTrue("the pop-up stays for the next name", rows.get(0).keepOpen);
        rows.get(0).action.run();
        assertTrue(store.chatterHidden(Service.TWITCH, "Troll"));
        assertFalse(store.chatterHidden(Service.KICK, "Troll"));
        assertEquals(Collections.singletonList("troll hidden"), heard);

        rows.clear();
        ChatMenu.hiddenChatterRows(rows, store, Service.TWITCH, "Other, Name", hear);
        assertEquals("one name, whatever is in it", "🙈  Hide \"other name\"", rows.get(0).title);
        assertEquals(2, rows.size());
        assertEquals("👁  troll", rows.get(1).title);
        assertEquals("Show again", rows.get(1).value);

        rows.clear();
        ChatMenu.hiddenChatterRows(rows, store, Service.TWITCH, "troll", hear);
        assertEquals("hidden already: only listed", 1, rows.size());
        rows.get(0).action.run();
        assertFalse(store.chatterHidden(Service.TWITCH, "troll"));
        assertEquals(Arrays.asList("troll hidden", "troll shown"), heard);
        assertTrue("the other service's name was left alone", store.chatterHidden(Service.KICK, "kicker"));
    }

    /** Owner: the row sits above "Chat on your phone" in a live stream's Chat menu; a past stream with chat replay has it too. */
    @Test
    public void theChatMenuHasItAboveChatOnYourPhone() throws Exception {
        String menu = Sources.main("ChatMenu");
        ScreensTest.inOrder(Sources.method(menu, "    private void liveRows(List<Sheet.Row> rows) {"), "stats.row(c.service, false,",
                "if (c.live && c.service.liveChat()) rows.add(hiddenChattersRow(true));", "\"📱  Chat on your phone\"");
        ScreensTest.inOrder(Sources.method(menu, "    private void replayRows(List<Sheet.Row> rows) {"), "if (!v.replayChatHere()) return;", "rows.add(hiddenChattersRow(false));");
        String row = Sources.method(menu, "    private Sheet.Row hiddenChattersRow(boolean live) {");
        assertTrue(row.contains("new Sheet.Row(\"🙈  Hidden chatters\", hidden == 0 ? I18n.t(\"Hide a username's messages\") : I18n.f(\"%d hidden\", hidden),"));
        String popUp = Sources.method(menu, "    private void hiddenChatters(boolean live) {");
        assertTrue("a box to type the name in, as the owner asked: no \"(or type from phone)\"", popUp.contains(".entry(\"Username\", text -> {"));
        assertTrue("Back returns to the Chat menu, on its row", popUp.contains(".onBack(back(live, false, \"🙈\"));"));
        assertTrue("its icon is drawn like the others", Icons.of("🙈") != null && Icons.of("👁") != null);
    }

    /** Settings on the TV and the page: a box and Hide per service, the names under it with Show again; no list for all services. */
    @Test
    public void settingsListTheNamesByService() throws Exception {
        String tv = Sources.main("SettingsActivity"), web = Sources.main("WebSettings"), page = Sources.main("WebPage");
        String box = Sources.method(tv, "    private void hiddenChattersRow(Service service) {");
        ScreensTest.inOrder(box, "TextView hide = Ui.button(this, \"Hide\");", "store.setChatterHidden(service, field.getText().toString(), true);", "Ui.onEntered(field, hide::performClick);",
                "for (String name : store.hiddenChatters(service)) {", "I18n.t(\"Show again\") + \" ›\"", "store.setChatterHidden(service, name, false);");
        assertFalse(box.contains("All services"));
        assertTrue(tv.contains("for (Service service : ChatMetric.services()) hiddenChattersRow(service);"));
        assertFalse(tv.contains("hiddenChattersRow(null)"));
        assertTrue(web.contains("for (Service service : ChatMetric.services()) chat.names(s, service);"));
        assertFalse("the page has no list for all services either", Sources.method(web, "        Group names(Store s, Service service) {").contains("All services"));
        assertTrue("the note is said once, under the heading", web.contains("chat.heading(\"Hidden chatters\", SettingsActivity.HIDDEN_CHATTERS_NOTE);")
                && page.contains("if(it.note)cur=\"<p class=sub>\"+esc(it.note)+\"</p>\""));
        // A name's row is laid out as the box's: the name where the box is, Show again where Hide is, at one width.
        assertTrue(page.contains("\"<div class=addn><div class=nm>\"+esc(n)+\"</div><button class=ghost data-id='\"+id+\"' data-n='\"+esc(n)+\"' onclick='showN(this)'>Show again</button></div>\""));
        assertTrue(page.contains(".addn input,.addn .nm{flex:1;min-width:0}.addn button{margin:0;flex:none;width:132px;"));
        assertTrue(page.contains("onclick='hideN(this)'>Hide</button>"));
        assertTrue(page.contains("function hideN(el){") && page.contains("o[id]='+'+b.value;"));
        assertTrue(page.contains("function showN(el){") && page.contains("='-'+el.getAttribute('data-n');"));
        assertTrue("a name being typed isn't wiped when the settings are read again", page.contains("if(a&&a.tagName=='INPUT'&&a.type=='text'&&$('sAll').contains(a))return;"));

        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        WebSettings.hideOrShow(store, Service.YOUTUBE, "+Some Name");
        WebSettings.hideOrShow(store, Service.YOUTUBE, "+@other");
        assertEquals(Arrays.asList("some name", "other"), names(store, Service.YOUTUBE));
        WebSettings.hideOrShow(store, Service.YOUTUBE, "-some name");
        assertEquals(Collections.singletonList("other"), names(store, Service.YOUTUBE));
        WebSettings.hideOrShow(store, Service.YOUTUBE, "[\"other\"]"); // the list as the page was sent it: not a change
        WebSettings.hideOrShow(store, Service.YOUTUBE, "");
        assertEquals(Collections.singletonList("other"), names(store, Service.YOUTUBE));
        WebSettings.hideOrShow(store, Service.YOUTUBE, "+-dash"); // a name may begin with a sign
        assertTrue(store.chatterHidden(Service.YOUTUBE, "-dash"));
    }
}

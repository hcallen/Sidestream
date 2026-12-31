package app.rewind;

import android.view.ViewGroup;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Highlighted words (owner, 2026-12-28): "by service people can set words to highlight in chat", and pick the box's
 * color. A list kept, listed and changed as the hidden chatters are ({@link NameList}).
 */
public class HighlightedWordsTest {
    private static final int YELLOW = 0xFFFFD54A, GREEN = 0xFF5EE37A, RED = 0xFFE57373, BLUE = 0xFF5EA8E3;

    private final FakePrefs.App app = new FakePrefs.App(new java.io.File(System.getProperty("java.io.tmpdir"), "highlighted-words-test"));
    private final Store store = FakePrefs.store(app);

    private void highlight(Service service, String word) {
        assertNotNull(word, store.setName(NameList.WORDS, service, word, true));
    }

    private List<String> words(Service service) {
        return new ArrayList<>(store.names(NameList.WORDS, service));
    }

    private static boolean has(String said, String... typed) {
        List<String> words = new ArrayList<>();
        for (String t : typed) words.add(ChatWords.entry(t));
        return ChatWords.has(ChatWords.plain(said), words);
    }

    // ---------------- the list ----------------

    @Test
    public void anEntryIsTidiedBeforeItIsSaved() {
        assertEquals("good game", ChatWords.entry("  Good \t  GAME "));
        assertEquals("a comma would part it from itself", "well played all", ChatWords.entry("well,played , all"));
        assertEquals("a mention keeps its @", "@riveratlas", ChatWords.entry(" @RiverAtlas"));
        assertEquals("", ChatWords.entry(" , ,"));
        assertEquals("", ChatWords.entry(""));
        String forty = "abcdefghijabcdefghijabcdefghijabcdefghij";
        assertEquals(forty, ChatWords.entry(forty));
        assertEquals(forty, ChatWords.entry(forty + "klm"));
        assertEquals("not ending in the space it was cut at", forty.substring(0, 39), ChatWords.entry(forty.substring(0, 39) + " more"));
        assertEquals("never half an emoji", forty.substring(0, 39), ChatWords.entry(forty.substring(0, 39) + "\uD83D\uDE02"));
        for (String typed : new String[]{" Good, Game ", forty + "x", "ÉTÉ İzmir"})
            assertEquals("read back as it was saved", ChatWords.entry(typed), ChatWords.entry(ChatWords.entry(typed)));
    }

    @Test
    public void eachServiceHasItsOwnListSavedInOrder() {
        highlight(Service.KICK, "Wow");
        highlight(Service.KICK, "good, game");
        highlight(Service.TWITCH, "raid");
        assertEquals("good game, wow", app.file("settings").getString("highlightWords_KICK", null));
        assertEquals("raid", app.file("settings").getString("highlightWords_TWITCH", null));
        assertEquals(Arrays.asList("good game", "wow"), words(Service.KICK));
        int writes = app.file("settings").writes;
        assertNull("on the list already", store.setName(NameList.WORDS, Service.KICK, "WOW", true));
        assertNull("nothing typed", store.setName(NameList.WORDS, Service.KICK, " , ", true));
        assertNull("not on it", store.setName(NameList.WORDS, Service.KICK, "raid", false));
        assertEquals(writes, app.file("settings").writes);
        assertEquals("good game", store.setName(NameList.WORDS, Service.KICK, "Good Game", false));
        assertEquals(Collections.singletonList("wow"), words(Service.KICK));
        assertTrue("nobody is hidden by it", store.hiddenChatters(Service.KICK).isEmpty());
        assertFalse(store.chatterHidden(Service.KICK, "wow"));
        store.setChatterHidden(Service.KICK, "troll", true);
        assertEquals("and hiding somebody highlights nothing", Collections.singletonList("wow"), words(Service.KICK));
    }

    @Test
    public void bothListsAreBackedUpAsTextAndRedrawChat() {
        for (Service s : Service.values()) {
            assertEquals("highlightWords_" + s.name(), NameList.WORDS.key(s));
            assertEquals("hiddenChatters_" + s.name(), NameList.HIDDEN.key(s));
            for (NameList list : NameList.values()) {
                assertTrue(Backup.valid("settings", list.key(s), "s", "one, two"));
                assertFalse(Backup.valid("settings", list.key(s), "b", true));
                assertTrue(MultiView.chatFilterKey(list.key(s)));
            }
        }
        assertFalse(NameList.isKey("highlightRemoved"));
        assertFalse(NameList.isKey("hidden"));
    }

    // ---------------- finding a word ----------------

    @Test
    public void aWordIsFoundWholeWhateverItsCase() {
        assertTrue(has("gg", "gg"));
        assertTrue(has("GG wp", "gg"));
        assertTrue(has("that was it, gg!", "GG"));
        assertTrue(has("(gg)", "gg"));
        assertFalse("inside another word", has("eggs", "gg"));
        assertFalse(has("ggs", "gg"));
        assertFalse(has("egg", "gg"));
        assertFalse(has("gg2 gg_x", "gg"));
        assertTrue("a later one stands alone", has("eggs and gg", "gg"));
        assertTrue("an emoji parts words", has("\uD83D\uDE02gg\uD83D\uDE02", "gg"));
        assertTrue(has("ÉTÉ", "été"));
        assertFalse("not the start of a longer word", has("étéx", "été"));
        assertTrue("any of the list", has("nice clip", "gg", "clip"));
        assertFalse(has("nice clip"));
        assertFalse(has("", "gg"));
        assertFalse(ChatWords.has(null, Collections.singletonList("gg")));
    }

    @Test
    public void aPhraseIsFoundAsItIsWritten() {
        assertTrue(has("What a GOOD game!", "good game"));
        assertTrue("however many spaces", has("good \u00A0 game", "good game"));
        assertTrue("typed with its comma", has("hello, world", "Hello, world"));
        assertFalse(has("good games", "good game"));
        assertFalse(has("game good", "good game"));
        assertFalse(has("a good old game", "good game"));
        assertTrue("a mention", has("hey @RiverAtlas!", "@riveratlas"));
        assertFalse(has("hey RiverAtlas", "@riveratlas"));
        assertTrue(has("!drop now", "!drop"));
        assertTrue("an emoji, wherever it stands", has("lol\uD83D\uDE02ok", "\uD83D\uDE02"));
        assertTrue("one with a variation selector", has("i\u2764\uFE0Fyou", "\u2764\uFE0F"));
    }

    /** Words run on without spaces in these scripts; Hindi has spaces, and its vowels are marks on the letters. */
    @Test
    public void scriptsWithoutSpacesNeedNoBoundary() {
        assertTrue("Chinese", has("今天比赛很好看", "比赛"));
        assertTrue("Hiragana", has("これはすごいです", "すごい"));
        assertTrue("Katakana, with its long vowel", has("ゲームー", "ゲーム"));
        assertTrue("Hangul with a particle", has("게임이", "게임"));
        assertTrue("Thai", has("เกมนี้สนุกมาก", "สนุก"));
        assertTrue("Lao", has("ສະບາຍດີ", "ບາຍ"));
        assertTrue("Khmer", has("សួស្តីអ្នក", "អ្នក"));
        assertTrue("Myanmar", has("မင်္ဂလာပါ", "ပါ"));
        assertTrue("Latin letters beside Japanese ones", has("ggです", "gg"));
        assertFalse("still whole among Latin ones", has("eggです", "gg"));
        assertTrue(has("यह खेल अच्छा है", "खेल"));
        assertFalse("a vowel sign goes on with the word", has("खेलो", "खेल"));
    }

    // ---------------- the box ----------------

    @Test
    public void aRemovedMessageComesBeforeAWordAndAWordBeforeAMention() {
        assertEquals("yellow until picked", YELLOW, LiveChat.boxColor(store, false, true, false, false));
        assertEquals(YELLOW, LiveChat.boxColor(store, false, true, true, false));
        assertEquals("removed, not highlighted: the word's", YELLOW, LiveChat.boxColor(store, true, true, true, false));
        store.setRemovedMessages(Options.REMOVED_HIGHLIGHTED);
        assertEquals(RED, LiveChat.boxColor(store, true, true, true, false));
        assertEquals("another message", YELLOW, LiveChat.boxColor(store, false, true, true, false));
        store.setHighlightColor(Highlight.WORD, BLUE);
        assertEquals(BLUE, LiveChat.boxColor(store, false, true, true, false));
        assertEquals(GREEN, LiveChat.boxColor(store, false, false, true, false));
        store.setStreamerMentions(false);
        assertEquals("mentions off: words still", BLUE, LiveChat.boxColor(store, false, true, true, false));
    }

    /** A chat line that ends the drawing of its box once its colour is known: the box itself takes a real view. */
    private static final class Line extends HiddenChatterNoWayAroundTest.Line {
        Line(String text) {
            super(text);
        }

        @Override public void setTag(int key, Object v) {
            super.setTag(key, v);
            if (key == R.id.chat_box) throw new Drawn();
        }
    }

    private static final class Drawn extends RuntimeException {
    }

    /** Does {@code change}, which may draw {@code line}'s box anew; the box's colour after it. */
    private static int boxAfter(Line line, Runnable change) {
        try {
            change.run();
        } catch (Drawn ignored) {
        }
        return line.box();
    }

    private Line line(Service service, String text, int box) {
        Line l = new Line(text);
        assertEquals(service + ": " + text, box, boxAfter(l, () -> LiveChat.tag(l, "RiverAtlas", false, false, LiveChat.NO_SUPPORT, store, service, null, text)));
        return l;
    }

    /** The lines on screen gone over again, as the merged chat's are: for whichever of its services. */
    private int boxAgain(Line line) {
        ViewGroup column = HiddenChatterNoWayAroundTest.column(line);
        return boxAfter(line, () -> LiveChat.applyFilters(column, store, Service.VAUGHN));
    }

    /** New lines, then the same ones as the lists and the colour change under them, each by its own service's list. */
    @Test
    public void linesAreBoxedAsTheyComeAndAsTheListChanges() {
        highlight(Service.KICK, "gg");
        Line kick = line(Service.KICK, "GG everyone", YELLOW), twitch = line(Service.TWITCH, "GG everyone", 0);
        line(Service.KICK, "eggs", 0);

        highlight(Service.TWITCH, "everyone");
        store.setName(NameList.WORDS, Service.KICK, "gg", false);
        assertEquals("taken off the list", 0, boxAgain(kick));
        assertEquals("put on its own service's", YELLOW, boxAgain(twitch));
        store.setHighlightColor(Highlight.WORD, BLUE);
        assertEquals(BLUE, boxAgain(twitch));
        assertEquals("a line's own word goes on being boxed", BLUE, boxAgain(twitch));
    }

    /** Live chat and the app's replay panels go by the same settings: any change goes over the lines on screen, and nothing else does. */
    @Test
    public void liveChatAndReplaysSeeEveryChange() throws Exception {
        List<Object> live = LiveChat.styleKey(store, false), replay = LiveChat.filterKey(store);
        assertEquals("nothing changed", replay, LiveChat.filterKey(new Store(app)));
        List<Runnable> changes = Arrays.asList(
                () -> highlight(Service.ODYSEE, "gg"),
                () -> store.setHighlightColor(Highlight.WORD, BLUE),
                () -> store.setHighlightColor(Highlight.MENTION, BLUE),
                () -> store.setHighlightColor(Highlight.REMOVED, BLUE),
                () -> store.setHighlightColor(Highlight.SUPPORT, BLUE),
                () -> store.setSupportHighlight(false),
                () -> store.setChatterHidden(Service.KICK, "troll", true));
        for (int i = 0; i < changes.size(); i++) {
            changes.get(i).run();
            assertNotEquals("live, change " + i, live, live = LiveChat.styleKey(store, false));
            assertNotEquals("replay, change " + i, replay, replay = LiveChat.filterKey(store));
        }
        store.setHighlightColor(Highlight.PINNED, BLUE); // drawn over the lines, by its own key
        store.setPinnedMessages(false);
        assertEquals("no line is gone over for the pinned message", replay, LiveChat.filterKey(store));
        String panel = Sources.main("ChatPanel");
        assertEquals("looked at each second, with each batch of lines and as it leaves the merged chat", 3, Sources.count(panel, "applyEmoteOnly();"));
        // Both chats go over their lines only when that key is another: a change to the pinned message alone passes them by.
        // What it was gone over with is kept for each column, so a replay's own lines, back from the merged chat, are looked at anew.
        assertTrue(Sources.method(panel, "    void applyEmoteOnly() {").contains("LiveChat.filterLines(lines(), store, emoteService);"));
        ScreensTest.inOrder(Sources.method(panel, "    void mergeInto(ChatLines target, CharSequence mark) {"), "super.mergeInto(target, mark);", "applyEmoteOnly();", "checkShown();");
        String liveChat = Sources.main("LiveChat");
        ScreensTest.inOrder(Sources.method(liveChat, "    private void filterLines() {"),
                "if (nativePanel != null) filterLines(nativePanel.lines(), store,");
        assertTrue(Sources.method(liveChat, "    static void filterLines(ChatLines at, Store store, Service service) {")
                .contains("if (!filtered.same(at, filterKey(store))) applyFilters(at, store, service);"));
        RowKeys<Object> columns = new RowKeys<>();
        Object own = new Object(), merged = new Object();
        List<Object> before = Arrays.asList("a"), after = Arrays.asList("b");
        assertFalse(columns.same(own, before));
        assertFalse(columns.same(merged, before));
        assertFalse("changed while merged", columns.same(merged, after));
        assertFalse("its own column hasn't had the change", columns.same(own, after));
        assertTrue(columns.same(own, after));
        ScreensTest.inOrder(Sources.method(liveChat, "    void applyEmoteOnly() {"), "drawPin();", "filterLines();");
    }

    // ---------------- where it is set ----------------

    @Test
    public void thePopUpHighlightsWhatIsTypedForEachServiceOfAMergedChat() {
        List<Service> both = Arrays.asList(Service.KICK, Service.TWITCH);
        Sheet.Row row = ChatMenu.namesRow(store, NameList.WORDS, both, () -> { });
        assertEquals("❝  Highlighted words", row.title);
        assertEquals("Highlight messages with a word you pick", row.value);
        assertEquals("its symbol is drawn", Icons.QUOTE, Icons.of(NameList.WORDS.symbol));
        assertNotNull(Icons.of(NameList.WORDS.entrySymbol));

        assertEquals("no replies switch here", Collections.singletonList("❝  No highlighted words | Type a word or phrase above to highlight it"), rows(both, ""));
        assertEquals(Arrays.asList("❝  Highlight \"good game\" | Messages with it stand out in Kick chat",
                "❝  Highlight \"good game\" | Messages with it stand out in Twitch chat"), rows(both, " Good,  GAME"));

        List<String> heard = new ArrayList<>();
        List<Sheet.Row> rows = new ArrayList<>();
        ChatMenu.nameRows(rows, store, NameList.WORDS, both, "GG", (word, on) -> heard.add(word + " " + on));
        rows.get(1).action.run();
        assertEquals(Collections.singletonList("gg"), words(Service.TWITCH));
        assertTrue("only where it was chosen", words(Service.KICK).isEmpty());
        highlight(Service.KICK, "raid");
        highlight(Service.RUMBLE, "elsewhere");
        assertEquals(Arrays.asList("🗑  gg | Remove", "🗑  raid | Remove"), rows(both, ""));
        assertEquals("2 highlighted", ChatMenu.namesRow(store, NameList.WORDS, both, () -> { }).value);
        assertEquals("one stream's own chat", Collections.singletonList("🗑  gg | Remove"), rows(Collections.singletonList(Service.TWITCH), ""));

        rows.clear();
        ChatMenu.nameRows(rows, store, NameList.WORDS, both, "", (word, on) -> heard.add(word + " " + on));
        rows.get(0).action.run();
        assertTrue(words(Service.TWITCH).isEmpty());
        assertEquals(Collections.singletonList("raid"), words(Service.KICK));
        assertEquals(Arrays.asList("gg true", "gg false"), heard);
    }

    private List<String> rows(List<Service> services, String typed) {
        List<Sheet.Row> rows = new ArrayList<>();
        ChatMenu.nameRows(rows, store, NameList.WORDS, services, typed, (word, on) -> { });
        List<String> out = new ArrayList<>();
        for (Sheet.Row r : rows) out.add(r.title + " | " + r.value);
        return out;
    }

    /**
     * It is one of the highlights, the last on their list: in the player's menu and in Settings its own menu has the
     * list and the color, on the page its part of Highlights has them. Offered alike on all three.
     */
    @Test
    public void itIsOfferedOnAllThreeScreens() throws Exception {
        assertEquals("the last of the highlights", Highlight.WORD, Highlight.values()[Highlight.values().length - 1]);
        assertEquals(NameList.WORDS.title, Highlight.WORD.title);
        ScreensTest.inOrder(Sources.method(Sources.main("ChatMenu"), "    private void highlight(Highlight h, List<StreamView> all, Runnable onBack) {"),
                "default:", "namesRow(rows, NameList.WORDS, all, again);", "colorRow(rows, h, again);");
        assertTrue("its color can be picked before the first word, as in Settings and on the page", Highlight.WORD.on(store));
        for (String[] p : SettingsActivity.CHAT_PAGES) assertNotEquals("not a page beside Highlights any more: a menu in it", "words", p[0]);
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void highlight(Highlight h) {"),
                "default:", "listNote(NameList.WORDS);", "colorRow(h);", "if (h == Highlight.WORD) nameList(NameList.WORDS);");
        ScreensTest.inOrder(Sources.main("WebSettings"), "chat.heading(\"Highlights\");", "chat.sub(h.title, h == Highlight.WORD ? NameList.WORDS.note : null);", "color(chat, s, h);",
                "if (h == Highlight.WORD) chat.names(s, NameList.WORDS, chatServices);", "chat.heading(\"Chat stats\")");
        assertTrue("with a service that has chat", Highlight.WORD.offered(s -> s == Service.VAUGHN));
        assertFalse("BitChute has no chat: no words to find", Highlight.WORD.offered(s -> s == Service.BITCHUTE));
        assertTrue("its color is always offered", Highlight.WORD.on(store));
        assertTrue(SettingGates.offered("wordColor", s -> s == Service.VAUGHN));
        assertFalse("BitChute has no chat", SettingGates.offered("wordColor", s -> s == Service.BITCHUTE));
        assertEquals("Highlighted word color", SettingsActivity.label("wordColor"));
    }

    /** What a list says is read from it by every screen, so nothing else checks that its words have their row. */
    @Test
    public void everyWordOfBothListsIsTranslated() throws Exception {
        Set<String> rows = new HashSet<>();
        for (String row : Sources.i18n().split("\n")) rows.add(row.split("\t", -1)[0]);
        for (NameList l : NameList.values())
            for (String said : new String[]{l.title, l.note, l.hint, l.add, l.remove, l.invite, l.count, l.addThis, l.addsWhere, l.none, l.noneHint, l.added, l.removed})
                assertTrue(said, rows.contains(said));
    }

    /** Owner, 2026-12-29: Add channels and Add categories have one row too, with a drop-down of the services, not a box for each. */
    @Test
    public void thePageAddsChannelsAndCategoriesInOneRow() throws Exception {
        android.content.Context was = Provider.app;
        java.util.Map<Service, Provider> before = new java.util.EnumMap<>(Provider.all);
        Provider.app = app;
        for (Provider p : new Provider[]{new BitChuteProvider(), new KickProvider(), new TwitchProvider(), new YouTubeProvider(), new RumbleProvider(), new OdyseeProvider(), new VaughnProvider()})
            Provider.all.put(p.service(), p);
        try {
            Provider.setShown(Service.ODYSEE, false); // hidden services aren't offered
            Provider.setShown(Service.VAUGHN, false);
            store.setAddService(Service.RUMBLE);
            EmbedTest.runScript("/add-rows.js", Sources.page(), WebPage.adds());
        } finally {
            Provider.setShown(Service.ODYSEE, true);
            Provider.setShown(Service.VAUGHN, true);
            Provider.app = was;
            Provider.all.clear();
            Provider.all.putAll(before);
        }
    }

    /** The page's box and buttons say what the list says, and what they send changes that list. */
    @Test
    public void thePageAddsAndRemovesWords() throws Exception {
        android.content.Context was = Provider.app;
        java.util.Map<Service, Provider> before = new java.util.EnumMap<>(Provider.all);
        Provider.app = app;
        for (Provider p : new Provider[]{new BitChuteProvider(), new KickProvider(), new TwitchProvider(), new YouTubeProvider(), new RumbleProvider(), new OdyseeProvider(), new VaughnProvider()})
            Provider.all.put(p.service(), p);
        try {
            highlight(Service.KICK, "gg");
            org.json.JSONObject words = item(NameList.WORDS.saved), hidden = item(NameList.HIDDEN.saved);
            assertEquals("names", words.getString("type"));
            assertEquals("[[\"KICK\",\"gg\"]]", words.getString("value"));
            assertEquals("Word or phrase, Highlight, Remove", words.getString("hint") + ", " + words.getString("add") + ", " + words.getString("remove"));
            assertEquals("names", hidden.getString("type"));
            assertEquals("Username, Hide, Unhide", hidden.getString("hint") + ", " + hidden.getString("add") + ", " + hidden.getString("remove"));
            assertEquals(String.valueOf(YELLOW), item("wordColor").getString("value"));
            EmbedTest.runScript("/names-item.js", Sources.page(), words.toString(), hidden.toString());
        } finally {
            Provider.app = was;
            Provider.all.clear();
            Provider.all.putAll(before);
        }
        WebSettings.addOrRemove(store, NameList.WORDS, "+KICK:Good Game");
        assertEquals(Arrays.asList("gg", "good game"), words(Service.KICK));
        WebSettings.addOrRemove(store, NameList.WORDS, "-KICK:gg");
        WebSettings.addOrRemove(store, NameList.WORDS, "KICK:raid"); // no sign: not a change
        assertEquals(Collections.singletonList("good game"), words(Service.KICK));
        assertTrue(store.hiddenChatters(Service.KICK).isEmpty());
    }

    private static org.json.JSONObject item(String id) throws Exception {
        org.json.JSONArray groups = WebSettings.json().getJSONArray("groups");
        for (int g = 0; g < groups.length(); g++) {
            org.json.JSONArray items = groups.getJSONObject(g).getJSONArray("items");
            for (int i = 0; i < items.length(); i++) if (items.getJSONObject(i).getString("id").equals(id)) return items.getJSONObject(i);
        }
        throw new AssertionError("the page has no " + id);
    }

    /** Each list's note names its two buttons as they are written on them, in every language. */
    @Test
    public void theNoteNamesTheButtonsAsTheyAre() throws Exception {
        java.util.Map<String, String[]> rows = new java.util.HashMap<>();
        for (String line : Sources.asset("i18n.tsv").split("\n")) rows.put(line.split("\t")[0], line.split("\t"));
        for (NameList list : NameList.values()) {
            String[] note = rows.get(list.note), add = rows.get(list.add), remove = rows.get(list.remove);
            for (int lang = 0; lang < 13; lang++) {
                assertTrue(note[lang] + ": " + add[lang], note[lang].contains(add[lang]));
                assertTrue(note[lang] + ": " + remove[lang], note[lang].contains(remove[lang]));
            }
        }
    }
}

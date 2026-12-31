package app.rewind;

import org.junit.Before;
import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

/** The color of each box chat draws (Settings → Chat → Highlights): what it is until picked, what can be picked, how it is saved. */
public class HighlightColorsTest {
    private static final int WHITE = 0xFFF2F4F5, GREEN = 0xFF5EE37A, RED = 0xFFE57373, YELLOW = 0xFFFFD54A, BLUE = 0xFF5EA8E3;

    private FakePrefs.App app;
    private Store store;

    @Before
    public void firstRun() {
        app = new FakePrefs.App();
        store = FakePrefs.store(app);
    }

    /** The owner's order: "Leave the defaults to be the colors they currently are" (mentions green, removed red); the pin is white. */
    @Test
    public void untilPickedEachBoxHasTheColorItAlwaysHad() {
        assertEquals(GREEN, store.highlightColor(Highlight.MENTION));
        assertEquals(RED, store.highlightColor(Highlight.REMOVED));
        assertEquals(WHITE, store.highlightColor(Highlight.PINNED));
        assertEquals("the accent the app draws mentions in", Ui.ACCENT, GREEN);
        assertEquals(LiveChat.REMOVED_BOX, RED);
        assertEquals(Ui.TEXT, WHITE);
    }

    @Test
    public void aPickedColorIsKeptForThatBoxAlone() {
        store.setHighlightColor(Highlight.MENTION, BLUE);
        Store again = new Store(app);
        assertEquals(BLUE, again.highlightColor(Highlight.MENTION));
        assertEquals("the others keep theirs", RED, again.highlightColor(Highlight.REMOVED));
        assertEquals(WHITE, again.highlightColor(Highlight.PINNED));
        store.setHighlightColor(Highlight.PINNED, YELLOW);
        store.setHighlightColor(Highlight.REMOVED, WHITE);
        again = new Store(app);
        assertEquals(YELLOW, again.highlightColor(Highlight.PINNED));
        assertEquals(WHITE, again.highlightColor(Highlight.REMOVED));
        assertEquals(BLUE, again.highlightColor(Highlight.MENTION));
    }

    @Test
    public void pickingTheColorItHasSavesNothing() {
        int writes = app.file("settings").writes;
        store.setHighlightColor(Highlight.MENTION, GREEN); // what it is already, though never saved
        assertEquals(writes, app.file("settings").writes);
        store.setHighlightColor(Highlight.MENTION, BLUE);
        assertEquals(writes + 1, app.file("settings").writes);
        store.setHighlightColor(Highlight.MENTION, BLUE);
        assertEquals(writes + 1, app.file("settings").writes);
    }

    /** A color that isn't offered (from a newer version's backup, or a made-up request to the phone page) is that box's own. */
    @Test
    public void aColorThatIsNotOfferedIsTheBoxesOwn() {
        store.setHighlightColor(Highlight.REMOVED, 0xFF123456);
        assertEquals(RED, new Store(app).highlightColor(Highlight.REMOVED));
        store.setHighlightColor(Highlight.MENTION, BLUE);
        int writes = app.file("settings").writes;
        store.setHighlightColor(Highlight.MENTION, 7); // asked of the phone page: skipped, the picked color stays
        assertEquals(BLUE, new Store(app).highlightColor(Highlight.MENTION));
        assertEquals(writes, app.file("settings").writes);
        assertTrue(Highlight.offered(BLUE));
        assertFalse(Highlight.offered(7));
        app.file("settings").edit().putInt("pinnedColor", 0x00000000).apply(); // as an older or edited backup could bring
        assertEquals(WHITE, new Store(app).highlightColor(Highlight.PINNED));
        assertEquals(GREEN, Highlight.MENTION.valid(7));
        assertEquals(BLUE, Highlight.MENTION.valid(BLUE));
    }

    @Test
    public void theOfferedColorsAreAllDifferentNamedAndSolid() {
        Set<Integer> colors = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (int c : Highlight.COLORS) {
            assertTrue("twice: " + Integer.toHexString(c), colors.add(c));
            assertEquals("see-through: " + Integer.toHexString(c), 0xFF, c >>> 24);
            assertTrue("two colors called " + Highlight.colorName(c), names.add(Highlight.colorName(c)));
        }
        assertEquals("Green", Highlight.colorName(GREEN));
        assertEquals("Red", Highlight.colorName(RED));
        assertEquals("White", Highlight.colorName(WHITE));
        assertEquals("Yellow", Highlight.colorName(YELLOW));
        assertEquals("Blue", Highlight.colorName(BLUE));
        for (Highlight h : Highlight.values()) assertTrue(h + "'s own color can be picked again", colors.contains(h.byDefault));
    }

    @Test
    public void eachColorIsBackedUpAndRedrawsChatAtOnce() {
        Set<String> keys = new HashSet<>();
        for (Highlight h : Highlight.values()) {
            assertTrue(h.key + " saved under a key of its own", keys.add(h.key));
            assertTrue(h.key, Highlight.isKey(h.key));
            assertTrue(h.key + " restores as a number", Backup.valid("settings", h.key, "i", BLUE));
            assertFalse(h.key + " not as text", Backup.valid("settings", h.key, "s", "blue"));
            assertTrue(h.key + ": lines on screen change with it", MultiView.chatFilterKey(h.key));
            assertNotNull(h.key + " has its words in Settings", SettingsActivity.label(h.key));
        }
        assertEquals("pinnedColor", Highlight.PINNED.key);
        assertEquals("mentionColor", Highlight.MENTION.key);
        assertEquals("removedColor", Highlight.REMOVED.key);
        assertFalse(Highlight.isKey("chatSize"));
        assertFalse(Highlight.isKey(null));
    }

    /**
     * The Highlights row of Chat options says what is inside on its one line (owner, 2026-12-28: "make the description
     * for highlights shorter so it fits on one line"): one word for each highlight, in every language. The four full
     * names took 73 letters and wrapped; "Position & size · Background · Highlights · Filters" (51) is a line that fits.
     */
    @Test
    public void theHighlightsRowNamesEachInOneWordToFitItsLine() throws Exception {
        assertEquals("Pinned", Highlight.PINNED.brief);
        assertEquals("Mentions", Highlight.MENTION.brief);
        assertEquals("Removed", Highlight.REMOVED.brief);
        assertEquals("Paid", Highlight.SUPPORT.brief);
        assertEquals("Words", Highlight.WORD.brief);
        assertTrue(Sources.method(Sources.main("ChatMenu"), "    private Sheet.Row highlightsRow(List<StreamView> all, Runnable onBack) {")
                .contains("if (offered(h, all)) names.add(h.brief);"));
        // Boxes around lines only where Sidestream draws them: a Twitch past stream by itself shows Twitch's own chat page.
        String menu = Sources.main("ChatMenu");
        assertTrue(Sources.method(menu, "    private boolean offered(Highlight h, List<StreamView> all) {").contains(": boxes(all) && (h != Highlight.SUPPORT || v.store.showSupport() && hasSupport(all)) && (h != Highlight.WORD"));
        assertTrue(Sources.method(menu, "    private static boolean boxes(List<StreamView> all) {").contains("return all.size() > 1 || all.get(0).ownChatLines();"));
        assertTrue(Sources.method(Sources.main("WebStream"), "    boolean ownChatLines() {").contains("return !pageChat();"));
        assertTrue("no row that opens an empty menu", menu.contains("if (anyOffered(all)) rows.add(highlightsRow("));
        java.util.Map<String, String[]> rows = new java.util.HashMap<>();
        for (String line : Sources.asset("i18n.tsv").split("\n")) rows.put(line.split("\t")[0], line.split("\t"));
        for (int lang = 0; lang < 13; lang++) { // English, then the 12 translations
            StringBuilder all = new StringBuilder();
            for (Highlight h : Highlight.values()) {
                String[] row = rows.get(h.brief);
                assertNotNull("translated: " + h.brief, row);
                assertEquals(h.brief, 13, row.length);
                all.append(all.length() > 0 ? " · " : "").append(row[lang]);
            }
            assertTrue("fits a line in language " + lang + ": " + all, all.length() <= 51); // as long as the line above it that fits
        }
    }

    /** Each highlight's row says how it is set: what its switch says, with a swatch of the color picked for it in front, not the color's name (owner, 2026-12-29), on or off. */
    @Test
    public void aHighlightsRowSaysHowItIsSet() throws Exception {
        java.util.List<Service> kick = java.util.Collections.singletonList(Service.KICK);
        assertEquals("On", Highlight.PINNED.state(store, kick));
        assertEquals("On", Highlight.MENTION.state(store, kick));
        assertEquals("Shown", Highlight.REMOVED.state(store, kick));
        assertEquals("No highlighted words", Highlight.WORD.state(store, kick));
        store.setPinnedMessages(false);
        store.setStreamerMentions(false);
        store.setRemovedMessages(Options.REMOVED_HIGHLIGHTED);
        store.setHighlightColor(Highlight.REMOVED, BLUE);
        store.setName(NameList.WORDS, Service.KICK, "gg", true);
        store.setName(NameList.WORDS, Service.KICK, "good game", true);
        store.setName(NameList.WORDS, Service.TWITCH, "hello", true);
        assertEquals("Off", Highlight.PINNED.state(store, kick));
        assertEquals("Off", Highlight.MENTION.state(store, kick));
        assertEquals("Highlighted", Highlight.REMOVED.state(store, kick));
        assertEquals("this chat's words, not another service's", "2 highlighted", Highlight.WORD.state(store, kick));
        assertEquals("3 highlighted", Highlight.WORD.state(store, java.util.Arrays.asList(Service.KICK, Service.TWITCH)));
        // The swatch: in Settings and the player's menu, whatever the switch says; a new color makes the row anew.
        String settings = Sources.main("SettingsActivity"), sheet = Sources.main("Sheet");
        assertTrue(settings.contains("row(h.title, about(h), h.state(store, ChatMetric.services()), store.highlightColor(h), () -> openSub(h.id, my));"));
        ScreensTest.inOrder(Sources.method(settings, "    private void row(String label, View note, String value, int color, Runnable run) {"), "row(name(label), note, value + \" ›\", run);", "Ui.swatch(this, color,", "r.addView(dot, 1);");
        assertTrue(Sources.main("ChatMenu").contains("h.state(v.store, chatServices(all)), () -> highlight(h, all, back(again, h.symbol)), false).swatch(v.store.highlightColor(h)));"));
        ScreensTest.inOrder(Sources.method(sheet, "    private static LinearLayout option(Activity a, Row r) {"), "if (r.swatch != 0) {", "Ui.swatch(a, r.swatch,", "both.addView(v);");
        Sheet.Row green = new Sheet.Row("Pinned messages", "Shown", () -> { }, false).swatch(GREEN), again = new Sheet.Row("Pinned messages", "Shown", () -> { }, false).swatch(GREEN);
        assertTrue(green.sameView(again));
        assertFalse(green.sameView(again.swatch(BLUE)));
        assertEquals("📌  Pinned messages", Highlight.PINNED.row());
    }

    /** A highlight is listed only where a service shown can have it. */
    @Test
    public void aHighlightIsListedOnlyWhereItCanShow() {
        assertTrue(Highlight.PINNED.offered(s -> s == Service.RUMBLE));
        assertFalse("Twitch tells only moderators what is pinned", Highlight.PINNED.offered(s -> s == Service.TWITCH));
        assertTrue(Highlight.REMOVED.offered(s -> s == Service.TWITCH));
        assertFalse(Highlight.REMOVED.offered(s -> s == Service.YOUTUBE));
        assertTrue("every chat can mention its streamer", Highlight.MENTION.offered(s -> s == Service.VAUGHN));
        assertFalse("BitChute has no chat", Highlight.MENTION.offered(s -> s == Service.BITCHUTE));
        assertTrue(Highlight.WORD.offered(s -> s == Service.ODYSEE));
        assertFalse(Highlight.WORD.offered(s -> false));
    }

    /**
     * A message that stands out has a stripe and a dark patch, see-through over the video (owner, 2026-12-31: option 3),
     * and its words stay where they are: the room for it is at every line's sides, so none is broken anew when a
     * highlight comes, goes, or gets another color.
     */
    @Test
    public void aHighlightNeverMovesTheWords() throws Exception {
        String lines = Sources.main("ChatLines"), box = Sources.method(lines, "    static void box(View line, int color) {"), patch = Sources.method(lines, "    private static void patch(View line) {");
        ScreensTest.inOrder(box, "if (color == (has instanceof Integer ? (Integer) has : 0)) return;", "line.setTag(R.id.chat_box,", "patch(line);");
        ScreensTest.inOrder(patch, "seeThrough(line) ? PATCH : Ui.CARD", "line.setBackground(null);", "line.setClipToOutline(false);");
        String stripe = Sources.method(lines, "    private static void stripe(View line, int color, int ground, int cornersDp, int gapPx) {");
        for (String s : new String[]{box, patch, stripe}) assertFalse(s, s.contains("pad(") || s.contains("setPadding") || s.contains("Inset" + "Drawable"));
        assertTrue("room at every line's sides", Sources.method(lines, "    static android.widget.TextView line(Context c, CharSequence text, int sizeSp, boolean seeThrough) {").contains("pad(t, LEFT_DP, 2, RIGHT_DP);"));
        // Chat moved over the video or back beside it: the patch goes with the shadow.
        ScreensTest.inOrder(Sources.method(lines, "    static void shadow(android.widget.TextView t, boolean seeThrough) {"), "if (seeThrough == seeThrough(t)) return;", "if (t.getTag(R.id.chat_box) != null) patch(t);");
        // Every column leaves the same room: none sets its own.
        for (String at : new String[]{"LiveChat", "ChatPanel"}) assertEquals(at, 0, Sources.count(Sources.main(at), "setPadding("));
    }

    /** Subs, gifts, and tips stand out (owner, 2026-12-31, from the mock-ups), after what a viewer or moderator marked, and only while support is shown. */
    @Test
    public void supportStandsOut() throws Exception {
        assertTrue("until switched off", Highlight.SUPPORT.on(store));
        assertEquals("orange until picked", 0xFFFF9E64, LiveChat.boxColor(store, false, false, false, true));
        assertEquals("a highlighted word first", YELLOW, LiveChat.boxColor(store, false, true, false, true));
        assertEquals("then a mention", GREEN, LiveChat.boxColor(store, false, false, true, true));
        store.setHighlightColor(Highlight.SUPPORT, BLUE);
        assertEquals(BLUE, LiveChat.boxColor(store, false, false, false, true));
        store.setSupportHighlight(false);
        assertEquals(0, LiveChat.boxColor(store, false, false, false, true));
        assertTrue(Highlight.SUPPORT.offered(s -> s == Service.RUMBLE));
        assertTrue(Highlight.SUPPORT.offered(store));
        store.setShowSupport(false);
        assertFalse("nothing to highlight while support is hidden", Highlight.SUPPORT.offered(store));
        assertTrue("the others stay", Highlight.MENTION.offered(store));
        assertFalse("no support in its chat", Highlight.SUPPORT.offered(s -> s == Service.VAUGHN));
        assertTrue("lines on screen change with it", MultiView.chatFilterKey("supportHighlight"));
        assertTrue(Backup.valid("settings", "supportHighlight", "b", false));
        assertFalse(Backup.valid("settings", "supportHighlight", "s", "false"));
        String tag = Sources.method(Sources.main("LiveChat"), "    private static void boxLine(TextView line, Store store, Service service) {");
        assertTrue("words sent with support aren't marked while it isn't shown", tag.contains("store.showSupport() && Support.in(line)"));
    }

    /** A box is drawn only while its highlight is on, as the settings are. */
    @Test
    public void aBoxIsDrawnOnlyWhileItsHighlightIsOn() {
        assertTrue(Highlight.PINNED.on(store));
        assertTrue("mentions are highlighted until switched off", Highlight.MENTION.on(store));
        assertFalse("removed messages are only dimmed until Highlighted is chosen", Highlight.REMOVED.on(store));
        store.setStreamerMentions(false);
        store.setRemovedMessages(Options.REMOVED_HIGHLIGHTED);
        assertFalse(Highlight.MENTION.on(store));
        assertTrue(Highlight.REMOVED.on(store));
    }

    /**
     * A highlight's color can be picked while that highlight is switched off too (owner, 2026-12-28: "if pinned
     * messages are currently hidden, I still want to see the option for its color"): the player's menu, Settings and the
     * page all list the color row whatever the switch says, and a color picked then is kept for when it's on again.
     */
    @Test
    public void aColorIsOfferedWhileItsHighlightIsOffToo() throws Exception {
        String menu = Sources.method(Sources.main("ChatMenu"), "    private void colorRow(List<Sheet.Row> rows, Highlight h, Runnable again) {");
        String tv = Sources.method(Sources.main("SettingsActivity"), "    private void colorRow(Highlight h) {");
        String page = Sources.method(Sources.main("WebSettings"), "    private static void color(Group chat, Store s, Highlight h) {");
        for (String rows : new String[]{menu, tv, page}) assertFalse("not only while it's on", rows.contains(".on("));
        assertTrue(menu.contains("rows.add(new Sheet.Row(title, Highlight.colorName(now),"));
        assertTrue("still only where its service is shown", tv.contains("if (!SettingGates.offered(h.key)) return;"));
        assertTrue(page.contains("if (!SettingGates.offered(h.key)) return;"));
        store.setPinnedMessages(false);
        assertFalse(Highlight.PINNED.on(store));
        store.setHighlightColor(Highlight.PINNED, Highlight.COLORS[5]);
        assertEquals("picked while hidden", Highlight.COLORS[5], store.highlightColor(Highlight.PINNED));
        store.setPinnedMessages(true);
        assertEquals("and kept", Highlight.COLORS[5], store.highlightColor(Highlight.PINNED));
    }

    /**
     * Lines on screen are gone over again only when a setting that changes their look did (review, 2026-12-28: the
     * box colors, numbers that are a new object each time they are read, were compared as objects, so every show,
     * relayout and refresh went over every line again). Read twice with nothing changed, the settings are the same.
     */
    @Test
    public void linesAreLeftAloneWhileNoSettingOfTheirLookChanges() {
        RowKeys<Object> filtered = new RowKeys<>(), styled = new RowKeys<>();
        Object column = new Object();
        assertFalse("the first time", filtered.same(column, LiveChat.filterKey(store)));
        assertTrue("nothing changed", filtered.same(column, LiveChat.filterKey(store)));
        assertFalse(styled.same(column, LiveChat.styleKey(store, false)));
        assertTrue(styled.same(column, LiveChat.styleKey(store, false)));
        store.setHighlightColor(Highlight.MENTION, BLUE);
        assertFalse("another color for a box on the lines", filtered.same(column, LiveChat.filterKey(store)));
        assertFalse(styled.same(column, LiveChat.styleKey(store, false)));
        assertTrue(filtered.same(column, LiveChat.filterKey(store)));
        store.setHighlightColor(Highlight.PINNED, BLUE);
        assertTrue("the pinned message isn't one of the lines", filtered.same(column, LiveChat.filterKey(store)));
        assertTrue("a number by what it says", RowKeys.sameItem(Integer.valueOf(0xFF5EE37A), Integer.valueOf(0xFF5EE37A)));
        assertFalse(RowKeys.sameItem(Integer.valueOf(0xFF5EE37A), Integer.valueOf(0xFFE57373)));
        assertFalse("anything else only as the very same object", RowKeys.sameItem(new Object(), new Object()));
    }
}

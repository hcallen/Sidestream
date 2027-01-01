package app.rewind;

import org.junit.Before;
import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

/** The color of each box chat draws (Settings → Chat → Highlights): what it is until picked, what can be picked, how it is saved. */
public class HighlightColorsTest {
    private static final int WHITE = 0xFFF2F4F5, GREEN = 0xFF00D936, RED = 0xFFFF2020, YELLOW = 0xFFFFE600, BLUE = 0xFF2B7BFF, PURPLE = 0xFF9D3DFF;

    private FakePrefs.App app;
    private Store store;

    @Before
    public void firstRun() {
        app = new FakePrefs.App();
        store = FakePrefs.store(app);
    }

    /** Mentions green, removed red, the pin white, words yellow, and support blue, far from the red and yellow its orange was between. */
    @Test
    public void untilPickedEachBoxHasItsOwnColor() {
        assertEquals(GREEN, store.highlightColor(Highlight.MENTION));
        assertEquals(RED, store.highlightColor(Highlight.REMOVED));
        assertEquals(WHITE, store.highlightColor(Highlight.PINNED));
        assertEquals(YELLOW, store.highlightColor(Highlight.WORD));
        assertEquals(BLUE, store.highlightColor(Highlight.SUPPORT));
    }

    /** How far apart two colors look (CIE76, in Lab): 2 is just visible side by side, and across a room it takes far more. */
    private static double apart(int a, int b) {
        double[] x = lab(a), y = lab(b);
        return Math.sqrt(Math.pow(x[0] - y[0], 2) + Math.pow(x[1] - y[1], 2) + Math.pow(x[2] - y[2], 2));
    }

    private static double[] lab(int color) {
        double[] c = new double[3], f = new double[3];
        for (int i = 0; i < 3; i++) {
            double v = (color >> (16 - 8 * i) & 0xFF) / 255.0;
            c[i] = v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
        }
        double[] xyz = {(0.4124 * c[0] + 0.3576 * c[1] + 0.1805 * c[2]) / 0.95047, 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2],
                (0.0193 * c[0] + 0.1192 * c[1] + 0.9505 * c[2]) / 1.08883};
        for (int i = 0; i < 3; i++) f[i] = xyz[i] > 0.008856 ? Math.cbrt(xyz[i]) : 7.787 * xyz[i] + 16 / 116.0;
        return new double[]{116 * f[1] - 16, 500 * (f[0] - f[1]), 200 * (f[1] - f[2])};
    }

    /** Owner, 2026-12-31: "easier to tell the difference between at a distance. some of them are too pastel". Before, the closest two were 30 apart. */
    @Test
    public void theColorsAreEasyToTellApart() {
        assertEquals("the measure itself: black and white", 100, apart(0xFF000000, 0xFFFFFFFF), 0.1);
        for (int a : Highlight.COLORS) for (int b : Highlight.COLORS)
            if (a != b) assertTrue(Highlight.colorName(a) + " and " + Highlight.colorName(b) + ": " + apart(a, b), apart(a, b) >= 45);
        for (Highlight a : Highlight.values()) for (Highlight b : Highlight.values())
            if (a != b) assertTrue(a + " and " + b + ": " + apart(a.byDefault, b.byDefault), apart(a.byDefault, b.byDefault) >= 70);
    }

    /** A color picked before they changed, or on a TV or in a backup that still has the old ones, stays the color of that name. */
    @Test
    public void anOldColorIsTheNewOneOfThatName() {
        int[] old = {0xFF5EE37A, 0xFFE57373, 0xFFF2F4F5, 0xFFFFD54A, 0xFFFF9E64, 0xFF5EA8E3, 0xFFC792EA, 0xFFFF8AC4, 0xFF4DD0E1};
        String[] names = {"Green", "Red", "White", "Yellow", "Orange", "Blue", "Purple", "Pink", "Turquoise"};
        for (int i = 0; i < old.length; i++) {
            app.file("settings").edit().putInt("mentionColor", old[i]).apply();
            int now = new Store(app).highlightColor(Highlight.MENTION);
            assertEquals(names[i], Highlight.colorName(now));
            assertTrue(names[i], Highlight.offered(now));
            // Picked in this version it is saved as before, so a TV that still has the older one shows it, not its own.
            app.file("settings").edit().remove("mentionColor").putInt("mentionColor", 7).apply();
            store = new Store(app);
            store.setHighlightColor(Highlight.MENTION, now);
            assertEquals(names[i], now, new Store(app).highlightColor(Highlight.MENTION));
            if (now != GREEN) assertEquals(names[i], old[i], app.file("settings").getInt("mentionColor", 0)); // green: its own already, nothing to save
        }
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
        assertTrue(Sources.method(menu, "    private boolean offered(Highlight h, List<StreamView> all) {").contains(": boxes(all) && (h != Highlight.SUPPORT || hasSupport(all)) && (h != Highlight.WORD"));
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
        assertEquals("Off", Highlight.REMOVED.state(store, kick));
        assertEquals("No highlighted words", Highlight.WORD.state(store, kick));
        store.setPinnedMessages(false);
        store.setStreamerMentions(false);
        store.setHighlightRemoved(true);
        store.setHighlightColor(Highlight.REMOVED, BLUE);
        store.setName(NameList.WORDS, Service.KICK, "gg", true);
        store.setName(NameList.WORDS, Service.KICK, "good game", true);
        store.setName(NameList.WORDS, Service.TWITCH, "hello", true);
        assertEquals("Off", Highlight.PINNED.state(store, kick));
        assertEquals("Off", Highlight.MENTION.state(store, kick));
        assertEquals("On", Highlight.REMOVED.state(store, kick));
        assertEquals("this chat's words, not another service's", "2 highlighted", Highlight.WORD.state(store, kick));
        assertEquals("3 highlighted", Highlight.WORD.state(store, java.util.Arrays.asList(Service.KICK, Service.TWITCH)));
        // The swatch: in Settings and the player's menu, while the highlight is on; a new color makes the row anew.
        String settings = Sources.main("SettingsActivity"), sheet = Sources.main("Sheet");
        assertTrue(settings.contains("row(h.title, about(h), h.state(store, ChatMetric.services()), h.swatch(store, ChatMetric.services()), () -> openSub(h.id, my));"));
        ScreensTest.inOrder(Sources.method(settings, "    private void row(String label, View note, String value, int color, Runnable run) {"), "row(name(label), note, value + \" ›\", run);", "if (color == 0) return;", "Ui.swatch(this, color,", "r.addView(dot, 1);");
        assertTrue(Sources.main("ChatMenu").contains("h.state(v.store, chatServices(all)), () -> highlight(h, all, back(again, h.symbol)), false).opens().swatch(h.swatch(v.store, chatServices(all))));"));
        ScreensTest.inOrder(Sources.method(sheet, "    private static LinearLayout option(Activity a, Row r) {"), "if (r.swatch != 0 || r.faces != null) {", "Ui.swatch(a, r.swatch,", "both.addView(v);");
        Sheet.Row green = new Sheet.Row("Pinned messages", "Shown", () -> { }, false).swatch(GREEN), again = new Sheet.Row("Pinned messages", "Shown", () -> { }, false).swatch(GREEN);
        assertTrue(green.sameView(again));
        assertFalse(green.sameView(again.swatch(BLUE)));
        assertEquals("📌  Pinned messages", Highlight.PINNED.row());
    }

    /** Owner, 2026-12-31: "you don't need to put a colored dot next to a highlighted chat message type if the highlight is disabled". */
    @Test
    public void theDotShowsOnlyWhileTheHighlightIsOn() {
        java.util.List<Service> kick = java.util.Collections.singletonList(Service.KICK);
        assertEquals(WHITE, Highlight.PINNED.swatch(store, kick));
        assertEquals(GREEN, Highlight.MENTION.swatch(store, kick));
        assertEquals(BLUE, Highlight.SUPPORT.swatch(store, kick));
        assertEquals("off until switched on", 0, Highlight.REMOVED.swatch(store, kick));
        assertEquals("no words yet", 0, Highlight.WORD.swatch(store, kick));
        store.setPinnedMessages(false);
        store.setStreamerMentions(false);
        store.setSupportHighlight(false);
        store.setHighlightRemoved(true);
        store.setName(NameList.WORDS, Service.KICK, "gg", true);
        for (Highlight h : new Highlight[]{Highlight.PINNED, Highlight.MENTION, Highlight.SUPPORT}) assertEquals(h + " is off", 0, h.swatch(store, kick));
        assertEquals(RED, Highlight.REMOVED.swatch(store, kick));
        assertEquals(YELLOW, Highlight.WORD.swatch(store, kick));
        assertEquals("another service's words", 0, Highlight.WORD.swatch(store, java.util.Collections.singletonList(Service.TWITCH)));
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
     * A message that stands out has an outline all the way around it and a dark patch, see-through over the video (owner,
     * 2026-12-31: option 2 of five), and its words are never broken anew when a highlight comes, goes, or gets another
     * color: the room for it is at every line's sides, and only over and under them does a box take a little more.
     */
    @Test
    public void aHighlightNeverMovesTheWords() throws Exception {
        String lines = Sources.main("ChatLines"), box = Sources.method(lines, "    static void box(View line, int color) {"), patch = Sources.method(lines, "    private static void patch(View line) {");
        ScreensTest.inOrder(box, "if (color == (has instanceof Integer ? (Integer) has : 0)) return;", "line.setTag(R.id.chat_box,", "patch(line);", "pad(line, SIDE_DP, color != 0 ? BOX_ENDS_DP : ENDS_DP, SIDE_DP);");
        ScreensTest.inOrder(patch, "line.setBackground(color instanceof Integer ? outline(", "seeThrough(line) ? PATCH : Ui.CARD", ": null);");
        String outline = Sources.method(lines, "    private static android.graphics.drawable.Drawable outline(Context c, int color, int ground, int cornersDp, int gapDp) {");
        ScreensTest.inOrder(outline, "Ui.rounded(ground,", "g.setStroke(Ui.dp(c, OUTLINE_DP), color);", "d.setLayerInset(0, 0, Ui.dp(c, gapDp), 0, Ui.dp(c, gapDp));");
        for (String s : new String[]{patch, outline}) assertFalse(s, s.contains("pad(") || s.contains("setPadding") || s.contains("Inset" + "Drawable"));
        assertTrue("room at every line's sides", Sources.method(lines, "    static android.widget.TextView line(Context c, CharSequence text, int sizeSp, boolean seeThrough) {").contains("pad(t, SIDE_DP, ENDS_DP, SIDE_DP);"));
        // Chat moved over the video or back beside it: the patch goes with the shadow.
        ScreensTest.inOrder(Sources.method(lines, "    static void shadow(android.widget.TextView t, boolean seeThrough) {"), "if (seeThrough == seeThrough(t)) return;", "if (t.getTag(R.id.chat_box) != null) patch(t);");
        // Every column leaves the same room: none sets its own.
        for (String at : new String[]{"LiveChat", "ChatPanel"}) assertEquals(at, 0, Sources.count(Sources.main(at), "setPadding("));
    }

    /** Subs, gifts, and tips stand out (owner, 2026-12-31, from the mock-ups), after what a viewer or moderator marked, and only while support is shown. */
    @Test
    public void supportStandsOut() throws Exception {
        assertTrue("until switched off", Highlight.SUPPORT.on(store));
        assertEquals("blue until picked", BLUE, LiveChat.boxColor(store, false, false, false, true));
        assertEquals("a highlighted word first", YELLOW, LiveChat.boxColor(store, false, true, false, true));
        assertEquals("then a mention", GREEN, LiveChat.boxColor(store, false, false, true, true));
        store.setHighlightColor(Highlight.SUPPORT, PURPLE);
        assertEquals(PURPLE, LiveChat.boxColor(store, false, false, false, true));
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
        assertFalse("removed messages are only dimmed until their switch is on", Highlight.REMOVED.on(store));
        store.setStreamerMentions(false);
        store.setHighlightRemoved(true);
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

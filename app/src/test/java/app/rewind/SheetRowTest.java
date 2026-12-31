package app.rewind;

import org.junit.Test;
import static org.junit.Assert.*;

public class SheetRowTest {
    @Test public void returnTracksTheOpeningRowWhenEarlierOptionsChange() {
        java.util.List<Sheet.Row> rows = java.util.Arrays.asList(
                new Sheet.Row("Groups", null, null, false), new Sheet.Row("Unfollow", null, null, false));
        assertEquals(0, Sheet.returnIndex(rows, "Groups", 1));
        assertEquals(1, Sheet.returnIndex(rows, "Deleted group", 1));
    }

    /** A row switched in an open menu keeps the focus: where it moved to, and not on another row that reads the same. */
    @Test public void focusFollowsTheRowThatWasPressed() throws Exception {
        Sheet.Row show = new Sheet.Row("Show chat stats", null, null, true), collect = new Sheet.Row("Collect chat stats", null, null, true);
        assertEquals("a row came in above it", 1, Sheet.returnIndex(java.util.Arrays.asList(show, collect), "Collect chat stats", 0));
        assertEquals("that row went again", 0, Sheet.returnIndex(java.util.Collections.singletonList(collect), "Collect chat stats", 1));
        assertEquals("two alike: the one pressed", 2, Sheet.returnIndex(java.util.Arrays.asList(show, collect, show), "Show chat stats", 2));
        assertEquals("no row asked for", 1, Sheet.returnIndex(java.util.Arrays.asList(show, collect), null, 1));
        String sheet = Sources.main("Sheet");
        assertTrue(Sources.method(sheet, "    private void inPlace(int i, Row r, Runnable action)").contains("refill(i, now -> returnIndex(now, r.title, i), true, true);"));
        assertTrue(Sources.method(sheet, "    private void choose(int i)").contains("inPlace(i, r, r.action);"));
        // Holding OK on a row that stays draws only what changed, and the list keeps its place.
        ScreensTest.inOrder(Sources.method(sheet, "    private void hold(int i)"), "if (r.holdStays) inPlace(i, r, r.hold);", "else openFrom(r, r.hold);");
        assertTrue("nowhere before the first row, nor in an empty list", Sources.method(sheet, "    Sheet focusAt(int i)").contains("if (!rows.isEmpty()) setFocus(Math.max(0, Math.min(i, rows.size() - 1)));"));
        assertTrue(sheet.contains("Math.min(place == null ? focusIndex : place.applyAsInt(rows), rows.size() - 1)"));
    }

    private static Sheet.Row past(String channel, String title, String key) {
        return new Sheet.Row("🎞  " + channel, title, null, false).badge(Service.KICK, false).key(key);
    }

    /** New rows come in above the highlighted one (who's live answered): it stays on the same stream, which OK then opens. */
    @Test public void theHighlightStaysOnItsStreamWhenTheListIsRefreshed() throws Exception {
        Sheet.Row on = past("Ann", "Monday", "v1");
        java.util.List<Sheet.Row> now = java.util.Arrays.asList(past("Bea", "Friday", "v3"), past("Ann", "Sunday", "v2"), past("Ann", "Monday", "v1"));
        assertEquals("not the channel's other past stream, which reads the same", 2, Sheet.find(now, on::sameChoice, 0));
        assertEquals("gone", -1, Sheet.find(now.subList(0, 2), on::sameChoice, 0));
        assertTrue("its viewers changed, not the choice", new Sheet.Row("★  Ann", "10 watching", null, false).key("kick:ann")
                .sameChoice(new Sheet.Row("Ann", "12 watching", null, false).key("kick:ann")));
        Sheet.Row plain = new Sheet.Row("Ann", null, null, false).badge(Service.KICK, true);
        assertTrue("with no key: its words and service", plain.sameChoice(new Sheet.Row("Ann", "live", null, false).badge(Service.KICK, true)));
        assertFalse(plain.sameChoice(new Sheet.Row("Ann", null, null, false).badge(Service.TWITCH, true)));
        assertFalse(plain.sameChoice(new Sheet.Row("Ann", null, null, false).badge(Service.KICK, true).key("kick:ann")));
        ScreensTest.inOrder(Sources.method(Sources.main("Sheet"), "    void refresh() {"), "rows.get(focus)", "find(now, on::sameChoice, focus)", "if (at < 0) ok.reset();");
        String mv = Sources.main("MultiView");
        assertEquals("yours, and any streamer's", 2, Sources.count(mv, ".badge(c.service, c.live).key(LiveState.key(c))"));
        assertEquals(1, Sources.count(mv, ".badge(v.service, false).key(v.key())"));
    }

    private static java.util.List<Sheet.Row> rows(String... titles) {
        java.util.List<Sheet.Row> out = new java.util.ArrayList<>();
        for (String t : titles) out.add(new Sheet.Row(t, null, null, false));
        return out;
    }

    /** Only what came in is drawn; the rows around it keep their views. */
    @Test public void aRowThatComesInLeavesTheOthersAlone() {
        assertArrayEquals("one in at the top", new int[]{-1, 0, 1, 2}, Sheet.keeps(rows("a", "b", "c"), rows("x", "a", "b", "c")));
        assertArrayEquals("one gone", new int[]{0, 2}, Sheet.keeps(rows("a", "b", "c"), rows("a", "c")));
        assertArrayEquals("one changed", new int[]{0, -1, 2}, Sheet.keeps(rows("a", "b", "c"), rows("a", "B", "c")));
        assertArrayEquals("the first moved to the end", new int[]{1, 2, 3, -1}, Sheet.keeps(rows("a", "b", "c", "d"), rows("b", "c", "d", "a")));
        assertArrayEquals("the last moved to the top", new int[]{-1, 0, 1, 2}, Sheet.keeps(rows("a", "b", "c", "d"), rows("d", "a", "b", "c")));
        assertArrayEquals("changed, with one in above it", new int[]{-1, -1, 1}, Sheet.keeps(rows("a", "b"), rows("x", "A", "b")));
        assertArrayEquals("the first fill", new int[]{-1, -1}, Sheet.keeps(rows(), rows("a", "b")));
        assertArrayEquals(new int[0], Sheet.keeps(rows("a"), rows()));
    }

    @Test public void backReturnsOneLevelAtATimeToTheOpeningRow() {
        java.util.List<String> visits = new java.util.ArrayList<>();
        Runnable groups = Sheet.parentAction(visits::add, "Groups", null);
        Runnable sort = Sheet.parentAction(visits::add, "Sort a group", null);
        assertTrue(visits.isEmpty());
        sort.run();
        assertEquals(java.util.Collections.singletonList("Sort a group"), visits);
        groups.run();
        assertEquals(java.util.Arrays.asList("Sort a group", "Groups"), visits);
    }

    @Test public void standalonePickersCloseAndExplicitReturnsTakePrecedence() {
        assertNull(Sheet.parentAction(null, "Add stream", null));
        Runnable explicit = () -> {};
        assertSame(explicit, Sheet.parentAction(title -> fail(title), "Chat", explicit));
    }

    @Test public void dropdownAlignsWithPillWithoutClippingAtScreenEdges() {
        assertEquals(120, Sheet.dropdownLeft(120, 260, 960));
        assertEquals(700, Sheet.dropdownLeft(830, 260, 960));
        assertEquals(0, Sheet.dropdownLeft(-10, 260, 960));
    }

    @Test public void reuseOnlyUnchangedDisplayAndGestureBindings() {
        Sheet.Row before = new Sheet.Row("Jazz", "3", () -> {}, true);
        assertTrue(before.sameView(new Sheet.Row("Jazz", "3", () -> {}, false)));
        assertFalse(before.sameView(new Sheet.Row("Jazz", "4", null, true)));
        assertFalse(before.sameView(new Sheet.Row("Pop", "3", null, true)));
        assertFalse(before.sameView(new Sheet.Row("Jazz", "3", null, true).off("Unavailable")));
        assertFalse(before.sameView(new Sheet.Row("Jazz", "3", null, true).hold(() -> {})));
        assertFalse(before.sameView(new Sheet.Row("Jazz", "3", null, true).badge(Service.YOUTUBE, false)));
        Sheet.Row liveYt = new Sheet.Row("Jazz", "3", null, true).badge(Service.YOUTUBE, true);
        assertTrue(liveYt.sameView(new Sheet.Row("Jazz", "3", () -> {}, false).badge(Service.YOUTUBE, true)));
        assertFalse(liveYt.sameView(new Sheet.Row("Jazz", "3", null, true).badge(Service.YOUTUBE, false)));
        assertFalse(liveYt.sameView(new Sheet.Row("Jazz", "3", null, true).badge(Service.KICK, true)));
        assertFalse(Sheet.Row.heading("Music").sameView(new Sheet.Row("Music", null, null, true)));
    }

    /** Home, Search, Groups and the stream pickers all list their services with these rows. */
    @Test public void aServiceChoiceHasItsIconBeforeItsName() throws Exception {
        java.util.List<Sheet.Row> rows = new java.util.ArrayList<>();
        java.util.List<Service> picked = new java.util.ArrayList<>();
        Ui.serviceFilterRows(rows, java.util.Arrays.asList(Service.KICK, Service.TWITCH),
                java.util.Collections.singletonMap(Service.KICK, 3), 3, Service.TWITCH, picked::add);
        assertEquals(3, rows.size());
        for (Sheet.Row r : rows) assertTrue(r.title, r.iconFirst);
        assertNull("all of them: the TV icon", rows.get(0).service);
        assertEquals(Service.KICK, rows.get(1).service);
        assertEquals("Kick (3)", Sheet.unticked(rows.get(1).title));
        assertEquals("Twitch (0)", Sheet.unticked(rows.get(2).title));
        assertFalse(Sheet.ticked(rows.get(0).title));
        assertFalse(Sheet.ticked(rows.get(1).title));
        assertTrue("the one picked now", Sheet.ticked(rows.get(2).title));
        rows.get(1).action.run();
        rows.get(2).action.run();
        assertEquals("picking the same one again does nothing", java.util.Collections.singletonList(Service.KICK), picked);
        String option = Sources.method(Sources.main("Sheet"), "    private static LinearLayout option(Activity a, Row r)");
        String first = option.substring(option.indexOf("if (r.iconFirst) {"), option.indexOf("} else if (r.service != null) {"));
        int tick = first.indexOf("ticked(title)"), icon = first.indexOf("Ui.serviceIcon(a, r.service)"), name = first.indexOf("top.addView(t, name)");
        assertTrue("tick, icon, name", tick >= 0 && tick < icon && icon < name);
    }

    /** What a row is set to sits at its right; a sentence about the row, or one that wouldn't fit beside a long name, goes under it. */
    @Test public void aShortValueGoesBesideTheRowsName() throws Exception {
        assertTrue(Sheet.beside(100, 60, 12, 300));
        assertTrue("just fits", Sheet.beside(180, 108, 12, 300));
        assertFalse("one too many", Sheet.beside(181, 108, 12, 300));
        assertFalse("a sentence, however short the name", Sheet.beside(20, 200, 12, 300));
        ScreensTest.inOrder(Sources.method(Sources.main("Sheet"), "        protected void onMeasure(int widthSpec, int heightSpec) {"),
                "beside = oneLine && beside(words.getMeasuredWidth(), value.getMeasuredWidth(),", "if (!beside) {");
    }

    /** Owner, 2026-12-31: a name too long for the pop-up menu scrolls by while its row is highlighted; so does the menu's title, a few times, not for good. */
    @Test public void aLongNameScrollsWhileItsRowIsHighlighted() throws Exception {
        String sheet = Sources.main("Sheet"), ui = Sources.main("Ui");
        ScreensTest.inOrder(Sources.method(sheet, "    private static LinearLayout option(Activity a, Row r)"), "Ui.scrollWhenFocused(t);", "row.setOnFocusChangeListener(Ui.scrollsLines(row));");
        assertEquals("nothing takes its place", 1, Sources.count(sheet, "row.setOnFocusChangeListener("));
        assertTrue(sheet.contains("Ui.scrollOnceShown(t);"));
        ScreensTest.inOrder(Sources.method(ui, "    static View.OnFocusChangeListener scrollsLines(View v) {"), "scrollLines(v, true);", "view.removeCallbacks(marquee);", "else scrollLines(view, false);");
        assertTrue(Sources.method(ui, "    static void scrollWhenFocused(TextView t) {").contains("t.setMarqueeRepeatLimit(SCROLL_TIMES);"));
    }

    /** File by file, so that a name called "title" somewhere else isn't taken for one of these. */
    private static final java.util.List<String> OWN_TITLES = java.util.Arrays.asList("CleanUp title", "MultiView title", "SeekMaps title", "SettingsActivity title", "TvSync title", "Ui title", "Ui question", "Next heading", "StreamHealth name",
            "ChatMenu h.title", "ChatMenu list.title", "StreamView f.name", // the app's own, given by its callers
            "ChatMenu live ? \"Live chat\" : \"Chat replay\"", "ChatMenu several ? \"Merged chat options\" : \"Chat options\"",
            "SettingsActivity ChatStatsHistory.heading(e)", "Ui Categories.label(name)", "TvSync p.device + \" (\" + p.ip + \")\""); // a name and its service, or its address

    /** A menu named after a channel, a stream or a group shows that name: "Music" was translated in other languages (review, 2026-12-31). */
    @Test public void namesInMenusAreNotTranslated() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("Sheet"), "    static Sheet showNamed("), "return show(a, otherwise, rows).named(name);");
        for (java.io.File f : Sources.mainFiles()) {
            // Each title that isn't written out there: one of the app's own texts, or put together with more than a name.
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Sheet\\.show\\([\\w.]+, (?!\")(.*?), \\w*(?: ->|::|\\);)").matcher(Sources.text(f));
            while (m.find()) assertTrue(f.getName() + ": " + m.group(1), OWN_TITLES.contains(f.getName().replace(".java", " ") + m.group(1)) || m.group(1).startsWith("I18n.f("));
        }
        assertTrue(Sources.method(Sources.main("StreamView"), "    final void openMenu(").contains("Sheet.showNamed(a, title, \"\","));
        assertTrue(Ui.channelRow(null, "Music", () -> null).raw);
        // What you searched for is yours too (independent review, 2026-12-31).
        ScreensTest.inOrder(Sources.method(Sources.main("SearchActivity"), "    private void recentSheet() {"), "new Sheet.Row(term, null, () -> runTerm(term), false).named().hold(", "Sheet.showNamed(this, term, \"\",");
    }

    /** Put together from two texts, so neither the row nor the menu translates it: "Best available" stayed English (seen in German, 2026-12-31). */
    @Test public void whatAutoQualityComesToIsTranslated() throws Exception {
        try {
            java.util.Map<String, String> de = new java.util.HashMap<>();
            de.put("Auto", "Automatisch");
            de.put("Best available", "Beste verfügbare");
            I18n.use(de, "de");
            assertEquals("Automatisch · Beste verfügbare", Options.autoName(0));
            assertEquals("Automatisch · 720p", Options.autoName(720));
        } finally {
            I18n.use(java.util.Collections.emptyMap(), "en");
        }
        assertEquals("the row and its list", 2, Sources.count(Sources.main("StreamView"), "Options.autoName("));
    }

    /** What goes under a row's words starts where they do, whatever is in front of them. */
    @Test public void aRowsWordsStartAfterItsIcon() {
        assertEquals("💬  ".length(), Sheet.wordsFrom("💬  Chat"));
        assertEquals("✓  ".length(), Sheet.wordsFrom(Sheet.tick(true) + "Auto"));
        assertEquals("     ".length(), Sheet.wordsFrom(Sheet.tick(false) + "720p"));
        assertEquals(0, Sheet.wordsFrom("Position & size"));
        assertEquals("a name with two spaces in it", 0, Sheet.wordsFrom("River  Cam"));
    }

    @Test public void aRowIsDrawnAgainWhenItsIconMoves() {
        Sheet.Row after = new Sheet.Row("Kick", null, null, false).badge(Service.KICK, false);
        assertFalse(after.sameView(new Sheet.Row("Kick", null, null, false).iconFirst(Service.KICK)));
        assertTrue(new Sheet.Row("Kick", null, null, false).iconFirst(Service.KICK).sameView(new Sheet.Row("Kick", null, null, false).iconFirst(Service.KICK)));
    }
}

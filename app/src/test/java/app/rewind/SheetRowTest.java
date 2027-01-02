package app.rewind;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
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
        Channel ann = live("Ann", 10), later = live("Ann", 12);
        assertTrue("the picker's streams", Sheet.Row.stream(null, ann, "", null, false).sameChoice(Sheet.Row.stream(null, later, "", null, false)));
        assertFalse(Sheet.Row.stream(null, ann, "", null, false).sameChoice(Sheet.Row.stream(null, live("Bea", 10), "", null, false)));
    }

    private static Channel live(String name, long viewers) {
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = c.login = c.name = name;
        c.liveTitle = "Music";
        c.viewers = viewers;
        return c;
    }

    /** Owner, 2026-12-31: Add stream and Change stream list people by their picture, with the service on it, a viewers icon, and no live icon or star. */
    @Test public void aStreamsRowShowsItsPictureTitleAndViewers() throws Exception {
        Sheet.Row r = Sheet.Row.stream(null, live("Ann", 10), "a.jpg", null, false);
        assertEquals("Ann", r.title);
        assertEquals("Music", r.value);
        assertTrue("names, not put into the TV's language", r.raw && r.rawValue);
        assertTrue("nothing new: its view stays", r.sameView(Sheet.Row.stream(null, live("Ann", 10), "a.jpg", null, false)));
        assertFalse("its viewers changed", r.sameView(Sheet.Row.stream(null, live("Ann", 12), "a.jpg", null, false)));
        assertFalse("its picture changed", r.sameView(Sheet.Row.stream(null, live("Ann", 10), "b.jpg", null, false)));
        String drawn = Sources.method(Sources.main("Sheet"), "    private static LinearLayout stream(Activity a, Row r) {");
        ScreensTest.inOrder(drawn, "Ui.avatarOn(a, r.images, r.title, r.picture, 38, r.service, r.live)", "r.title, Sp.TEXT", "r.value, Sp.SMALL", "if (r.viewers > 0) {", "Icons.SHOW", "Ui.count(r.viewers)");
        assertFalse("everyone here is live", drawn.contains("liveIcon"));
        assertTrue(Sources.main("StreamPicker").contains("Sheet.Row.stream(images, c, picture.apply(c), opens ? open : () -> onPick.accept(c, null, 0), opens)"));
    }

    /** Owner, 2026-12-31: ◀ closed the pop-up (Add stream, from the first pill or a row); only Back goes back now, in every menu. */
    @Test public void onlyBackGoesBackInAMenu() throws Exception {
        String sheet = Sources.main("Sheet"), keys = Sources.method(sheet, "    static boolean key(Activity a, KeyEvent e) {");
        assertEquals("◀ only moves: in the box, in a pill's box, among the pills, and between the tabs (the key, and which way)", 5, Sources.count(sheet, "KEYCODE_DPAD_LEFT"));
        ScreensTest.inOrder(keys, "KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) return true;", "case KeyEvent.KEYCODE_DPAD_LEFT:", "if (down) s.focusChip(chipToward(s.chipsVisible(), s.chipFocus, -1));", "return true;", "case KeyEvent.KEYCODE_DPAD_RIGHT:");
        assertEquals("nothing before the first pill", -1, Sheet.chipToward(new boolean[]{true, true}, 0, -1));
        assertTrue("and that is no move", Sources.method(sheet, "    private void focusChip(int idx) {").contains("if (idx < 0 || idx >= chipViews.size()) return;"));
    }

    /** The pop-up without a search box: Clear hides itself, so the highlight goes to the first pill before, not to the stream underneath. */
    @Test public void clearKeepsTheHighlightInAMenuWithNoBox() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("Sheet"), "    private void clear() {"), "if (search != null) search.requestFocus();", "else if (!filterList.isEmpty()) focusChip(0);", "forgetSearch();", "f.reset.run();", "clearShown();");
    }

    /** A menu still loading highlights its first pill, not the stream underneath, and its first row once there is one, unless a key was pressed. */
    @Test public void theHighlightWaitsOnAPillWhileTheRowsLoad() throws Exception {
        String sheet = Sources.main("Sheet");
        ScreensTest.inOrder(Sources.method(sheet, "    Sheet filters(List<Filter> filters) {"), "panel.addView(head, 0, lp);", "if (rows.isEmpty()) {", "requestFocus();", "waitOnPill();", "lent = true;");
        ScreensTest.inOrder(Sources.method(sheet, "    void refresh() {"), "pills();", "boolean inChips = hasChipFocus();", "refill(focus,", "else if (lent && !rows.isEmpty()) {", "lent = false;", "setFocus(0);", "else if (inChips && hasChipFocus()) focusChip(chipFocus);");
        assertTrue(Sources.method(sheet, "    static boolean key(Activity a, KeyEvent e) {").contains("if (down) s.lent = false;"));
    }

    /** Owner, 2027-01-01: Change stream and Add stream have a tab for everyone live and one for the groups; ◀ ▶ turn from any row. */
    @Test public void leftAndRightTurnTheTabs() throws Exception {
        int[] two = {6, 3};
        assertTrue("▶ from the first", Sheet.turns(two, 0, 1));
        assertTrue("◀ from the second", Sheet.turns(two, 1, 0));
        assertFalse("◀ from the first goes nowhere, and never back", Sheet.turns(two, 0, -1));
        assertFalse("nothing after the last", Sheet.turns(two, 1, 2));
        assertFalse("already there: nothing is drawn again", Sheet.turns(two, 1, 1));
        assertFalse("no tabs now (a group is open, or no group has anyone live)", Sheet.turns(null, 0, 1));
        String sheet = Sources.main("Sheet"), keys = Sources.method(sheet, "    static boolean key(Activity a, KeyEvent e) {");
        ScreensTest.inOrder(keys, "if (s.hasChipFocus()) {", "if (down && e.getRepeatCount() == 0 && s.tabBar != null) s.turnTab(s.tabAt.getAsInt() + (k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1));", "return true;");
        ScreensTest.inOrder(keys, "s.focusChip(s.nextChip(s.chipFocus));", "else if (down && e.getRepeatCount() == 0 && s.rows.isEmpty() && s.tabBar != null) s.turnTab(s.tabAt.getAsInt() + 1);");
        ScreensTest.inOrder(Sources.method(sheet, "    private void turnTab(int to) {"), "if (!turns(counts, at, to)) return;", "ok.reset();", "onTab.accept(to);", "turn(null);");
        ScreensTest.inOrder(Sources.method(sheet, "    private void turn(String on) {"), "pills();", "scroll.scrollTo(0, 0);", "refill(0,");
    }

    /** Both names with their counts fit beside each other in every language: one too long took the room, and the counts with it. */
    @Test public void theTabsNamesAreShort() throws Exception {
        int found = 0;
        for (String line : Sources.i18n().split("\n")) if (line.startsWith("Following\t") || line.startsWith("Groups\t")) {
            String[] all = line.split("\t");
            assertEquals(13, all.length);
            for (String name : all) assertTrue(name, name.replaceAll("\\p{M}", "").length() <= 18);
            found++;
        }
        assertEquals("both tabs are translated", 2, found);
    }

    /** The tabs follow what is listed, and one that says the same isn't drawn again. */
    @Test public void onlyATabThatChangedIsDrawn() throws Exception {
        String sheet = Sources.main("Sheet"), sync = Sources.method(sheet, "    private void syncTabs() {");
        ScreensTest.inOrder(Sources.method(sheet, "    private void refill(int focusIndex, java.util.function.ToIntFunction<List<Row>> place,"), "source.fill(rows);", "syncTabs();");
        ScreensTest.inOrder(sync, "tabBar.setVisibility(counts == null ? GONE : VISIBLE);", "Ui.setText(t, said);", "if (t.isSelected() == shown) continue;", "t.setTextColor(", "t.setBackground(");
        assertFalse("its text only through setText, which leaves the same words alone", sync.contains("t.setText("));
    }

    /** What an empty list says is a whole sentence: read at once, on more lines, not as it goes by (it was cut in the pop-up, 2026-12-31). */
    @Test public void whatAnEmptyListSaysWraps() throws Exception {
        assertTrue(Sources.main("StreamPicker").contains("return new Sheet.Row(text, null, ok, true).named().wraps();"));
        assertTrue(Sources.method(Sources.main("Sheet"), "    static LinearLayout option(Activity a, Row r) {").contains("if (!r.wraps) Ui.scrollWhenFocused(t);"));
        assertTrue(new Sheet.Row("Nobody", null, null, true).wraps().wraps);
        assertFalse(new Sheet.Row("Nobody", null, null, true).wraps);
    }

    /** A pill with nothing to offer goes, and hands the highlight on before it does. */
    @Test public void aPillWithNothingToChooseIsNotShown() throws Exception {
        String sheet = Sources.main("Sheet");
        ScreensTest.inOrder(Sources.method(sheet, "    private void syncFilters() {"), "if (label == null) {", "hideChip(tv, i);", "continue;", "tv.setVisibility(VISIBLE);");
        ScreensTest.inOrder(Sources.method(sheet, "    private void hideChip(View chip, int idx) {"), "if (chip.hasFocus()) {", "left[idx] = false;", "focusChip(to);", "setFocus(0);", "chip.setVisibility(GONE);");
        ScreensTest.inOrder(Sources.method(sheet, "    private void hideChip(View chip, int idx) {"), "if (chip.hasFocus()) {", "ok.reset();", "focusChip(to);");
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
        Runnable sort = Sheet.parentAction(visits::add, "🗑  Delete a group", null);
        assertTrue(visits.isEmpty());
        sort.run();
        assertEquals(java.util.Collections.singletonList("🗑  Delete a group"), visits);
        groups.run();
        assertEquals(java.util.Arrays.asList("🗑  Delete a group", "Groups"), visits);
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
        String option = Sources.method(Sources.main("Sheet"), "    static LinearLayout option(Activity a, Row r)");
        String first = option.substring(option.indexOf("if (r.iconFirst) {"), option.indexOf("} else if (r.service != null) {"));
        int tick = first.indexOf("ticked(title)"), icon = first.indexOf("Ui.serviceIcon(a, r.service)"), name = first.indexOf("top.addView(t, rest)");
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
        ScreensTest.inOrder(Sources.method(sheet, "    static LinearLayout option(Activity a, Row r)"), "Ui.scrollWhenFocused(t);", "row.setOnFocusChangeListener(Ui.scrollsLines(row));");
        ScreensTest.inOrder(Sources.method(sheet, "    private static LinearLayout stream(Activity a, Row r) {"), "Ui.scrollWhenFocused(name);", "Ui.scrollWhenFocused(title);", "row.setOnFocusChangeListener(Ui.scrollsLines(row));");
        assertEquals("nothing takes its place (one for each kind of row)", 2, Sources.count(sheet, "row.setOnFocusChangeListener("));
        assertTrue(sheet.contains("Ui.scrollOnceShown(t);"));
        ScreensTest.inOrder(Sources.method(ui, "    static View.OnFocusChangeListener scrollsLines(View v) {"), "scrollLines(v, true);", "view.removeCallbacks(marquee);", "else scrollLines(view, false);");
        assertTrue(Sources.method(ui, "    static void scrollWhenFocused(TextView t) {").contains("t.setMarqueeRepeatLimit(SCROLL_TIMES);"));
    }

    /** File by file, so that a name called "title" somewhere else isn't taken for one of these. */
    private static final java.util.List<String> OWN_TITLES = java.util.Arrays.asList("CleanUp title", "StreamPicker title", "SeekMaps title", "SettingsActivity title", "TvSync title", "Ui title", "Ui question", "Next heading", "StreamHealth name",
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
        String view = Sources.main("StreamView");
        assertEquals(1, Sources.count(view, "Options.autoName("));
    }

    /** Owner, 2027-01-01: a channel's Groups menu doesn't sort groups; their own rows and pages do. */
    @Test public void theGroupsMenuOnlyPicksMakesAndDeletes() throws Exception {
        String ui = Sources.main("Ui"), menu = Sources.method(ui, "    static void groupSheet(Activity a, Store store, Channel c, Runnable onChange) {");
        assertFalse(menu.contains("Sort"));
        ScreensTest.inOrder(menu, "createGroupRow(q,", "membershipRow(store, c, g,", "if (!all.isEmpty()) rows.add(new Sheet.Row(\"🗑  Delete a group\"");
        assertTrue("still in the group's own menu", ui.contains("new Sheet.Row(\"Sort\", GroupSort.label(g.sort), () -> sortGroup(a, store, g, onChange), false)"));
    }

    /** Owner, 2027-01-01: with Auto on, the Quality row says which quality is playing, not "Best available". */
    @Test public void autoSaysTheQualityItPlaysAt() throws Exception {
        assertEquals("Auto · 1080p", Options.autoName(StreamView.autoHeight(1080, 0)));
        assertEquals("lower than the most it may be", "Auto · 480p", Options.autoName(StreamView.autoHeight(480, 720)));
        assertEquals("not known yet", "Auto · Best available", Options.autoName(StreamView.autoHeight(0, 0)));
        assertEquals("Auto · 720p", Options.autoName(StreamView.autoHeight(0, 720)));
        String view = Sources.main("StreamView");
        assertTrue("the row", Sources.method(view, "    Sheet.Row qualityRow() {").contains("qualityOverride < 0 ? Options.autoName(autoHeight(pictureHeight(), quality())) : Options.qualityName(qualityOverride)"));
        // Just after Auto is chosen the old picture still plays: the open menu says the new one once it's there, in every player.
        ScreensTest.inOrder(Sources.method(view, "    final void pictureChanged() {"), "factsChanged();", "optionsMenu.get() == open) open.refresh();");
        ScreensTest.inOrder(Sources.main("NativeStream"), "public void onVideoSizeChanged(VideoSize size) {", "lastSize = size;", "pictureChanged();");
        ScreensTest.inOrder(Sources.main("WebStream"), "pictureHeight = tall;", "pictureChanged();");
        // The list it opens says just Auto, in multi-view's for all streams too (owner, 2027-01-01).
        assertArrayEquals(new String[]{"Auto", "Best available", "1080p", "720p", "480p", "360p"}, Options.qualityNames());
        assertTrue(Sources.method(view, "    Sheet.Row qualityRow() {").contains("Ui.choiceSheet(a, \"Quality\", Options.qualityNames(),"));
        assertTrue(Sources.main("MultiView").contains("Ui.choiceSheet(this, \"Quality, all streams\", Options.qualityNames(),"));
    }

    /** Back from Groups, far down a player's options, left the highlight below what showed (seen on the emulator, 2027-01-01). */
    @Test public void aMenuComingBackShowsItsHighlightedRow() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("Sheet"), "    Sheet focusRow(String titleStart) {"), "setFocus(i);", "intoSight();", "break;");
        // Opening on the first row asked for its section title to be scrolled to, and that came after the move to the row it was left from.
        ScreensTest.inOrder(Sources.method(Sources.main("Sheet"), "    private void setFocus(int i) {"), "focus = i;", "int at = i;", "scroll.post(() -> {", "if (focus == at && h.getTop() < scroll.getScrollY()) scroll.smoothScrollTo(0, h.getTop());");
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

    /** "you can remove the 'where the stream is now' helper text for watch live" (owner, 2027-01-01). */
    @Test public void watchLiveSaysNothingMore() {
        Sheet.Row r = Ui.watchLiveRow(() -> {});
        assertEquals("🔴  Watch live", r.title);
        org.junit.Assert.assertNull(r.value);
    }

    /** "the new group pop-up could be alot smaller and in the center of the screen" (owner, 2027-01-01): every menu that only asks for a name is that box. */
    @Test public void aMenuThatOnlyAsksForANameIsASmallBoxInTheMiddle() throws Exception {
        String sheet = Sources.main("Sheet"), ui = Sources.main("Ui");
        assertTrue(Sources.method(sheet, "    private Sheet middle(int widthDp) {").contains("new LayoutParams(Ui.dp(a, widthDp), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)"));
        assertTrue(Sources.method(sheet, "    Sheet small() {").contains("return middle(380);"));
        assertTrue("New group", Sources.method(ui, "    static void newGroup(").contains("}).small().entry("));
        assertTrue("Rename, with Done on its keyboard as the others", Sources.method(ui, "    static void editGroup(").contains(".small().entry("));
        assertTrue("Save line-up", Sources.method(Sources.main("MultiView"), "    private void saveLineupSheet() {").contains("}).small().entry("));
        assertFalse("the list of a channel's groups stays a panel", Sources.method(ui, "    static void groupSheet(").contains(".small()"));
    }

    /** "make the streamers who are live in the change/add stream pop-up a bit more obvious" (owner, 2027-01-01): the red ring, which those not live don't have. The viewers are as on Home's tiles, a white eye and a gray number (owner, the same day). */
    @Test public void whoIsLiveHasTheRedRing() throws Exception {
        String drawn = Sources.method(Sources.main("Sheet"), "    private static LinearLayout stream(Activity a, Row r) {");
        ScreensTest.inOrder(drawn, "38, r.service, r.live)", "if (r.viewers > 0) {", "Ui.icon(a, Icons.SHOW, 16, Ui.TEXT)", "Ui.count(r.viewers), Sp.SMALL, Ui.MUTED, true)");
        assertTrue(Sources.method(Sources.main("Ui"), "    static FrameLayout avatarOn(").contains("avatarView(c, images, name, avatar, sizeDp, live)"));
        Channel c = live("Ann", 10);
        assertTrue(Sheet.Row.stream(null, c, "", null, true).live);
        Sheet.Row off = Sheet.Row.channel(null, c, "", "Last live: Today", null);
        assertFalse(off.live);
        assertEquals(0, off.viewers);
    }

    /** "it should be collapsed until you enter it, then it expands, and collapses again when you exit" (owner, 2027-01-01); the one Search & browse has. */
    @Test public void theSearchPillOpensOnlyWhileTheHighlightIsInIt() throws Exception {
        String pill = Sources.main("SearchPill"), sheet = Sources.main("Sheet"), keys = Sources.method(sheet, "    static boolean key(Activity a, KeyEvent e) {");
        ScreensTest.inOrder(pill, "field.setVisibility(View.GONE);", "chip.setOnFocusChangeListener((v, focused) -> {", "if (focused) focus();", "field.setOnFocusChangeListener((v, focused) -> {", "if (focused) return;", "lit();", "field.setVisibility(View.GONE);", "chip.setVisibility(View.VISIBLE);");
        ScreensTest.inOrder(Sources.method(pill, "    void focus() {"), "field.setVisibility(View.VISIBLE);", "field.requestFocus();", "chip.setVisibility(View.GONE);"); // the pill last: taken away with the highlight it would hand it to the screen underneath
        for (String user : new String[]{"Sheet", "SearchActivity"}) assertEquals(user, 1, Sources.count(Sources.main(user), "new SearchPill("));
        ScreensTest.inOrder(keys, "if (s.finding()) {", "KEYCODE_BACK:", "if (Ui.keyboardShowing(a)) Ui.hideKeyboard(s.find.field);", "else if (!s.rows.isEmpty()) s.setFocus(0);", "KEYCODE_DPAD_DOWN:", "s.setFocus(0);", "KEYCODE_DPAD_RIGHT:", "s.focusChip(s.nextChip(0));", "if (s.hasChipFocus()) {");
        ScreensTest.inOrder(Sources.method(sheet, "    private int defaultChip() {"), "if (find != null) return 0;", "f", "return 0;"); // "if you press up … it should go to the search pill" (owner, 2027-01-01), whatever filter is on
        ScreensTest.inOrder(keys, "k == KeyEvent.KEYCODE_DPAD_UP && atFirstRow(s.rows, s.focus)", "s.focusChip(s.defaultChip());");
        ScreensTest.inOrder(Sources.method(sheet, "    private View findBox(Filter f) {"), "e.length() > 0 ? 176 : 222", "if (find.field.getLayoutParams().width != wide) {", "find.field.requestLayout();", "removeCallbacks(searchNow);", "postDelayed(searchNow, Ui.TYPING_MS);");
        String[] typed = {"x"};
        boolean[] there = {true};
        Sheet.Filter f = Sheet.Filter.find("Search by name…", () -> there[0], () -> typed[0], text -> typed[0] = text);
        assertTrue("Clear has something to reset", f.clears());
        f.reset.run();
        assertEquals("", typed[0]);
        assertFalse(f.clears());
        assertEquals("", f.label.get());
        there[0] = false;
        org.junit.Assert.assertNull("not where there is nothing to search", f.label.get());
        typed[0] = "x";
        assertFalse("nor Clear there: it took the highlight on the page of someone found", f.clears());
    }

    /** With nobody listed yet and no other pill showing, the highlight went to the search, which opened by itself and kept it there. */
    @Test public void theSearchNeverOpensByItself() throws Exception {
        String sheet = Sources.main("Sheet");
        ScreensTest.inOrder(Sources.method(sheet, "    private void waitOnPill() {"), "find == null ? chipShown(chipsVisible(), chipSelected) : nextChip(0);", "if (to >= 0) focusChip(to);", "else requestFocus();");
        assertEquals("no pill beside the search", -1, Sheet.chipToward(new boolean[]{true, false, false, false}, 0, 1));
        String refill = Sources.method(sheet, "    private void refill(int focusIndex, java.util.function.ToIntFunction<List<Row>> place, boolean allowDismiss, boolean moveFocus) {");
        assertTrue(refill.contains("else if (moveFocus && !chipViews.isEmpty()) waitOnPill();"));
        ScreensTest.inOrder(Sources.method(sheet, "    private void hideChip(View chip, int idx) {"), "left[idx] = false;", "if (find != null) left[0] = false;", "int to = chipShown(left, idx);");
    }

    /** Each letter drew the whole list again: it waits until you stop typing, as in Search, or go on to the list. Clear draws it once. */
    @Test public void aSearchInAMenuWaitsForTheTyping() throws Exception {
        String sheet = Sources.main("Sheet"), keys = Sources.method(sheet, "    static boolean key(Activity a, KeyEvent e) {");
        ScreensTest.inOrder(Sources.method(sheet, "    private void searchNow() {"), "removeCallbacks(searchNow);", "if (f == null || find.query().equals(f.query.get())) return;", "f.typed.accept(find.query());", "refresh();");
        ScreensTest.inOrder(keys, "if (s.finding()) {", "k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_RIGHT)) s.searchNow();", "switch (k) {");
        ScreensTest.inOrder(Sources.method(sheet, "    private View findBox(Filter f) {"), "Ui.onKeyboardAction(find.field,", "searchNow.run();", "if (!rows.isEmpty()) setFocus(0);");
        assertFalse("the sheet draws, once", Sources.method(Sources.main("StreamPicker"), "    private List<Sheet.Filter> pills() {").contains("sheet.refresh("));
        assertEquals(1, Sources.count(Sources.method(sheet, "    private void clear() {"), "refresh();"));
    }

    /** A page's long title (a past stream's) stayed cut off: only the menu's first one scrolled. */
    @Test public void aNewPagesTitleScrollsToo() throws Exception {
        assertTrue(Sources.method(Sources.main("Sheet"), "    void page(String name, String on) {").contains("if (Ui.setText(title, name)) Ui.scrollOnceShown(title);"));
    }
}

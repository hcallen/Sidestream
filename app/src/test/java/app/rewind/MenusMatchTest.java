package app.rewind;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

/**
 * One look for the same kind of thing: Settings' section list is built like Home's menu, the phone & computer page
 * shows the same icons, and rows, chips and titles share one style each.
 */
public class MenusMatchTest {

    /** Every icon in the shared table, by its path. */
    private static Set<String> icons() throws Exception {
        Set<String> all = new HashSet<>();
        for (Field f : Icons.class.getDeclaredFields())
            if (f.getType() == String.class && Modifier.isStatic(f.getModifiers())) all.add((String) f.get(null));
        return all;
    }

    @Test public void settingsSectionsUseTheSharedIconsNotEmoji() throws Exception {
        Set<String> icons = icons(), used = new HashSet<>();
        for (String[] sec : SettingsActivity.SECTIONS) {
            assertTrue(sec[2] + " has an icon from the table (as Home's menu does)", icons.contains(sec[1]));
            assertTrue(sec[2] + " has its own icon", used.add(sec[1]));
        }
    }

    @Test public void phonePageListsTheSectionsWithTheSameIcons() {
        String nav = WebPage.nav();
        for (String[] sec : SettingsActivity.SECTIONS)
            assertEquals(sec[2] + " is listed once, with the TV's icon (but for who may use the page: only the TV says that)", sec[0].equals("website") ? 0 : 1, Sources.count(nav, Icons.svg(sec[1]) + "</i>" + J.escHtml(sec[2]) + "</a>"));
        // The page's own sections (Remote & keyboard, Following, Stats) are drawn the same way: no emoji left anywhere.
        assertTrue(nav, nav.codePoints().noneMatch(cp -> cp > 0x2000));
        assertTrue(nav.contains(Icons.svg(Icons.REMOTE)) && nav.contains(Icons.svg(Icons.STAR) + "</i>Following") && nav.contains(Icons.svg(Icons.STATS)));
    }

    /** Owner, 2026-12-29: on the page, Following comes right below Add channels and Add categories; the settings keep the TV's order under their heading. */
    @Test public void phonePageHasFollowingBelowAddCategories() {
        java.util.List<String> shown = new java.util.ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<a href='#([a-z]+)'(?: data-s='')?><i>.*?</i>([^<]+)</a>|<span class=navsep>([^<]+)</span>").matcher(WebPage.nav());
        while (m.find()) shown.add(m.group(3) != null ? "-- " + m.group(3) : m.group(1) + ": " + m.group(2));
        assertEquals(java.util.Arrays.asList("home: Remote &amp; keyboard", "channels: Add channels", "addcategories: Add categories", "following: Following", "diagnostics: Diagnostics", "stats: Stats", "-- Settings",
                "language: Language", "services: Services", "homescreen: Home screen", "watching: Playback", "live: Live streams", "chat: Chat",
                "twitch: Twitch", "backup: Backup &amp; sync", "history: History &amp; storage", "about: About &amp; updates"), shown);
    }

    @Test public void svgDrawsThePathInTheTextColour() {
        String svg = Icons.svg(Icons.PLAY);
        assertEquals("<svg viewBox='0 0 24 24' aria-hidden='true'><path fill='currentColor' d='M8,5v14l11,-7z'/></svg>", svg);
    }

    @Test public void textOnAFillIsDarkOnlyOnTheLightOnes() {
        int white = 0xFFFFFFFF;
        assertEquals(Ui.INK, Ui.inkOn(Ui.ACCENT));
        assertEquals(Ui.INK, Ui.inkOn(0xFF53FC18)); // Kick green
        assertEquals(Ui.INK, Ui.inkOn(0xFF85C742)); // Rumble green
        assertEquals(white, Ui.inkOn(0xFF9146FF)); // Twitch purple
        assertEquals(white, Ui.inkOn(0xFFFF0033)); // YouTube red
        assertEquals(white, Ui.inkOn(0xFF123456)); // anything else
    }

    private static String method(String src, String signature) {
        int a = src.indexOf(signature);
        assertTrue(signature, a >= 0);
        int b = src.indexOf("\n    }\n", a);
        return src.substring(a, b);
    }

    @Test public void settingsListIsBuiltFromHomesMenu() throws Exception {
        String s = Sources.main("SettingsActivity");
        assertTrue("the same panel", s.contains("SideBar.panel(this, list, null)"));
        assertTrue("the same column", s.contains("SideBar.column(this)"));
        assertTrue("the same heading", s.contains("SideBar.header(this, gear, heading()[1])") && s.contains("return new String[]{Icons.SETTINGS, \"Settings\"};"));
        assertTrue("the same entries", method(s, "private View navItem(").contains("SideBar.entry(this, icon, label, Ui.CARD_FOCUS)"));
        assertTrue(Sources.main("SideBar").contains("LinearLayout row = entry(a, icon, label, Ui.CARD, Ui.MUTED);"));
    }

    /** Average step between two colours' red, green and blue, 0-255: how far apart they look on a dark screen. */
    static int step(int a, int b) {
        int sum = 0;
        for (int shift = 0; shift <= 16; shift += 8) sum += Math.abs(((a >> shift) & 0xFF) - ((b >> shift) & 0xFF));
        return sum / 3;
    }

    @Test public void settingsSectionsStandApartFromTheMainMenu() throws Exception {
        // The section list sits right beside the main menu (and under it when it opens), so it gets its own lighter
        // surface, and the open section a chip that still shows up on that surface.
        String s = Sources.main("SettingsActivity");
        assertTrue(s.contains("left.setBackground(Ui.paneBg(this, Ui.SECTION_PANEL, true, true));"));
        assertTrue(method(s, "private View navItem(").contains("Ui.CARD_FOCUS"));
        assertTrue("sections vs main menu", step(Ui.SECTION_PANEL, Ui.PANEL) >= 12);
        assertTrue("open section vs sections", step(Ui.CARD_FOCUS, Ui.SECTION_PANEL) >= 12);
        assertTrue("main menu's current screen vs main menu", step(Ui.CARD, Ui.PANEL) >= 12);
    }

    @Test public void movingThroughSettingsSectionsDrawsNothingNew() throws Exception {
        // Focus and the open section are drawn by state lists: a step only flips "selected", it builds no drawables.
        String style = method(Sources.main("SettingsActivity"), "private void styleNav()");
        assertTrue(style.contains("setSelected("));
        assertFalse(style.contains("rounded(") || style.contains("Drawable") || style.contains("setTextColor"));
    }

    @Test public void dropdownWaitsForPillLayoutBeforeReadingPosition() throws Exception {
        String sheet = Sources.main("Sheet");
        String open = method(sheet, "private static void dropdown(");
        assertTrue(open.contains("isLayoutRequested()"));
        assertTrue(open.contains("OneShotPreDrawListener.add(anchor"));
        assertTrue(method(sheet, "private static void showDropdown(").contains("anchor.getLocationInWindow(pos)"));
    }

    private static int px(String css, String rule, String property) {
        int at = css.indexOf(rule);
        assertTrue(rule, at >= 0);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[{;]" + property + ":(?:\\d+(?:px)? )?(\\d+)px").matcher(css.substring(at, css.indexOf('}', at)));
        assertTrue(rule + " " + property, m.find());
        return Integer.parseInt(m.group(1));
    }

    /**
     * The page's "Connected" line sits under the menu: its dot under the middle of the menu's icons, its word under the
     * menu's words (owner, 2026-12-24), on a computer and on a phone, where the menu is smaller.
     */
    @Test public void thePagesConnectedLineLinesUpWithItsMenu() throws Exception {
        String page = Sources.main("WebPage"), phone = page.substring(page.indexOf("@media(max-width:820px)"));
        String[][] both = {{page, "\nnav a{", "nav a i{", "\n.hint{", "\n.dot{"}, {phone, "nav a{", "nav a i{", ".hint{", ".dot{"}};
        for (String[] w : both) {
            int edge = px(w[0], w[1], "padding") + px(page, "\nnav a{", "border"); // where a menu row's icon starts
            int icon = px(w[0], w[2], "width"), dot = px(page, "\n.dot{", "width");
            int words = edge + icon + px(w[0], w[1], "gap");
            int dotAt = px(w[0], w[3], "padding-left") + px(w[0], w[4], "margin");
            assertEquals("the dot's middle is the icons' middle", edge + icon / 2, dotAt + dot / 2);
            assertEquals("the word starts where the menu's words do", words, dotAt + dot + px(w[0], w[4], "margin") + px(w[0], w[3], "gap"));
        }
    }

    @Test public void unchangedPlayerBadgesSkipLayerMovesAndDrawableCreation() throws Exception {
        String style = method(Sources.main("MultiView"), "private void styleBadges()");
        assertFalse(style.contains("bringToFront"));
        int guard = style.indexOf("if (sig.equals(p.badge.getTag())) continue;");
        assertTrue(guard >= 0 && style.indexOf("ServiceIcons.drawable") > guard && style.indexOf("setText(") > guard);
        assertFalse("its look is the same for every stream: set once", style.contains("setBackground("));
    }

    /** A stream's tag says whose it is and whether it is a past one; its quality is in the options (the owner's mock-up, 2026-12-29). */
    @Test public void aStreamsTagIsItsName() throws Exception {
        assertEquals("NASA", MultiView.tag("NASA", "", false).toString());
        ScreensTest.inOrder(Sources.method(Sources.main("MultiView"), "    static CharSequence tag("), "Ui.dots(service, past ? I18n.t(\"Past\") : \"\")", "name + \" · \" + more", "new android.text.style.ForegroundColorSpan(Ui.MUTED), name.length()");
        assertTrue("a long name is cut in the middle, not the word after it", Sources.main("MultiView").contains("s.video() != null ? TextUtils.TruncateAt.MIDDLE"));
        String style = method(Sources.main("MultiView"), "private void styleBadges()");
        assertFalse(style.contains("quality"));
        assertFalse("a service's own picture is far larger than the words", style.contains("WithIntrinsicBounds"));
        assertTrue("green is the one you hear, and none while all are muted", style.contains("boolean heard = i == active && !allMuted;") && style.contains("sound.setTint(heard ? Ui.ACCENT : Ui.MUTED);"));
    }

    /** Every loading circle is the same one (a player's was the system's teal, 2026-12-31). */
    @Test public void everyLoadingCircleIsTheSame() throws Exception {
        for (String screen : new String[]{"MainActivity", "ProgressPill", "NativeStream", "WebStream"}) {
            assertTrue(screen, Sources.main(screen).contains("Ui.spinner("));
            assertFalse(screen, Sources.main(screen).contains("new ProgressBar(") || Sources.main(screen).contains("new android.widget.ProgressBar("));
        }
        assertTrue(method(Sources.main("Ui"), "    static android.widget.ProgressBar spinner(Context c) {").contains("valueOf(ACCENT)"));
    }

    /** What floats over a playing picture has the player's dark card, not one of its own. */
    @Test public void whatFloatsOverThePictureLooksTheSame() throws Exception {
        String multi = Sources.main("MultiView");
        assertEquals("the tags and the rewind banner", 2, Sources.count(multi, "Ui.rounded(Ui.FLOAT, "));
        assertTrue(Sources.main("Alerts").contains("box.setBackground(Sheet.panelBg(ctx, Ui.FLOAT));"));
        assertTrue("who went live, with their picture", Sources.main("Alerts").contains("Ui.avatarView(ctx, images, c.name, c.avatar, 46, c.live)"));
    }

    @Test public void rowsChipsAndTitlesShareOneStyle() throws Exception {
        String settings = Sources.main("SettingsActivity"), sheet = Sources.main("Sheet");
        assertTrue(method(settings, "private View row(View label").contains("Ui.rowBg(this)"));
        assertTrue(method(sheet, "private View rowView(").contains("option(a, r)"));
        assertTrue(method(sheet, "private static void showDropdown(").contains("option(a, r)"));
        assertTrue(method(sheet, "private static LinearLayout option(").contains("Ui.optionBg(a)"));
        assertTrue(method(Sources.main("GroupBar"), "static TextView iconPill(").contains("Ui.chip(tv, Ui.ACCENT, false, false)"));
        assertTrue(method(sheet, "private void styleChips()").contains("Ui.chip("));
        assertTrue(method(Sources.main("CompactChip"), "static void active(").contains("Ui.chip(chip, Ui.ACCENT, active, false)"));
        for (String screen : new String[]{"StatsActivity", "PhoneActivity", "CodeLogin", "SettingsActivity", "ChannelPage"})
            assertTrue(screen + " uses the shared title", Sources.main(screen).matches("(?s).*Ui\\.title\\((this|a), .*"));
        for (String f : new String[]{"SettingsActivity", "Sheet", "MainActivity", "SearchActivity", "SideBar"})
            assertFalse(f + " builds no focus drawables of its own", Sources.main(f).contains("new StateListDrawable()")
                    || Sources.main(f).contains("new android.graphics.drawable.StateListDrawable()"));
    }

    /** A section says the same of itself on the TV and on the website; Playback's names all it holds, not only past streams (owner, 2026-12-29). */
    @Test
    public void aSectionsDescriptionIsTheSameOnTheWebsite() throws Exception {
        String tv = Sources.main("SettingsActivity"), web = Sources.main("WebSettings");
        for (String section : new String[]{"\"Playback\", \"How streams play and what shows over the video.\"", "\"Live streams\", \"How often Sidestream checks who's live and how it tells you.\""}) {
            assertTrue(section, tv.contains("title(" + section + ");"));
            assertTrue(section, web.contains(section + ")"));
        }
    }

    /** A hidden channel's service is its icon, not its name written out as well (owner, 2026-12-29), on the TV and on the website. */
    @Test
    public void aHiddenChannelsServiceIsItsIcon() throws Exception {
        ScreensTest.inOrder(Sources.main("SettingsActivity"), "Sheet.show(this, \"Hidden channels\"", "new Sheet.Row(\"👁  \" + f.name, \"Unhide\", () -> {", "store.setHidden(f.channel(), false);", ".badge(f.service, false)");
        String page = Sources.main("WebPage"), list = page.substring(page.indexOf("if(it.type=='hidden')"));
        ScreensTest.inOrder(list.substring(0, list.indexOf('\n')), "<b>\"+svIcon(c.service,true)+esc(c.name)+\"</b></div>", "{{q:Unhide}}");
        assertTrue("its name only where the icon can't be loaded", page.contains("data-l='\"+esc(s)+\"' onerror='\"+(named?\"svErr(this)\":\"this.remove()\")+\"'>\"}"));
    }

    /** Stream health and Device status share one heading in Playback (owner, 2026-12-29), with all four rows under it, on the TV and on the website. */
    @Test
    public void thePanelsShareOneHeading() throws Exception {
        String heading = "(\"Stream health & device status\")";
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void watching() {"), "group(\"Seek bar\");", "group" + heading, "\"healthShown\"", "\"healthPosition\"", "\"deviceShown\"", "\"devicePosition\"");
        ScreensTest.inOrder(Sources.main("WebSettings"), "watching.heading(\"Seek bar\");", "watching.heading" + heading, "\"healthShown\"", "\"healthPosition\"", "watching.bool(\"deviceShown\"", "\"devicePosition\"");
        assertFalse(Sources.main("SettingsActivity").contains("group(\"Device status\")") || Sources.main("WebSettings").contains("heading(\"Device status\")"));
    }

    /** What a list is for is said on the website too, and Hidden chatters, as on the TV, only where a service shown has chat (owner's review of the descriptions, 2026-12-29). */
    @Test
    public void theWebsiteSaysWhatTheWordAndChatterListsDo() throws Exception {
        String web = Sources.main("WebSettings");
        assertTrue(web.contains("chat.sub(SettingsActivity.STAT_ROWS[1], SettingsActivity.STAT_ROWS[2]);"));
        assertTrue(web.contains("chat.sub(h.title, h == Highlight.WORD ? NameList.WORDS.note : null);"));
        assertTrue(web.matches("(?s).*if \\(!chatServices\\.isEmpty\\(\\)\\) \\{[^\n]*\n\\s*chat\\.sub\\(NameList\\.HIDDEN\\.title, NameList\\.HIDDEN\\.note\\);.*"));
        assertTrue(Sources.main("WebPage").contains("(it.note?\"<p class=sub>\"+noteS(it.note)+\"</p>\":\"\")"));
    }

    /** "don't use colons or semi-colons in descriptions" (owner, 2026-12-29): in no language. */
    @Test
    public void descriptionsHaveNoColonsOrSemicolons() throws Exception {
        java.util.Map<String, String[]> rows = new java.util.HashMap<>();
        for (String row : (Sources.i18n() + "\n" + Sources.asset("i18n-web.tsv")).split("\n")) rows.put(row.split("\t", -1)[0], row.split("\t", -1));
        java.util.List<String> said = new java.util.ArrayList<>();
        for (String[] t : SettingsActivity.TEXT.values()) said.add(t[1]);
        for (String[] p : SettingsActivity.CHAT_PAGES) said.add(p[2]);
        said.add(SettingsActivity.STAT_ROWS[2]);
        said.add(SettingsActivity.HIDDEN_CHATTERS[2]);
        for (String row : Store.HOME_ROWS) said.add(RowOption.summary(row));
        for (String[][] card : new String[][][]{SettingsActivity.PRIVACY, SettingsActivity.LICENSE}) for (String[] note : card) said.addAll(java.util.Arrays.asList(note));
        for (NameList l : NameList.values()) said.add(l.note);
        for (ChatMetric m : ChatMetric.values()) said.add(m.settingNote());
        said.addAll(java.util.Arrays.asList(SettingsActivity.HIDDEN_CHANNELS, SettingsActivity.CLEANUP_NOTE, SettingsActivity.ICONS_NOTE));
        for (Highlight h : Highlight.values()) said.add(SettingsActivity.highlightNote(h));
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        try {
            Store store = FakePrefs.store((FakePrefs.App) Provider.app);
            for (String row : Store.HOME_ROWS) for (RowOption o : RowOption.of(store, row)) said.add(o.note);
        } finally {
            Provider.app = before;
        }
        // The rows a screen writes out itself: link("Name", "Description", …), row(…) with a value that isn't put together, and the page of the Twitch steps.
        java.util.regex.Matcher own = java.util.regex.Pattern.compile("(?:\\blink|\\brow|\\bonWebsite|\\btoggle)\\(\"[^\"]+\", \"((?:[^\"\\\\]|\\\\.)+)\"").matcher(Sources.main("SettingsActivity"));
        while (own.find()) said.add(own.group(1).replace("\\\"", "\""));
        java.util.regex.Matcher step = java.util.regex.Pattern.compile("String step = (.*?);").matcher(Sources.main("SettingsActivity"));
        assertTrue(step.find());
        java.util.regex.Matcher steps = java.util.regex.Pattern.compile("\"([^\"]+)\"").matcher(step.group(1));
        while (steps.find()) said.add(steps.group(1));
        java.util.regex.Matcher section = java.util.regex.Pattern.compile("new Group\\(\"\\w+\", \"[^\"]+\", \"([^\"]+)\"\\)|title\\(\"[^\"]+\", \"([^\"]+)\"\\)")
                .matcher(Sources.main("WebSettings") + Sources.main("SettingsActivity"));
        while (section.find()) said.add(section.group(1) != null ? section.group(1) : section.group(2));
        // A line that changes while the website is off: WebAccess.words("on", "off") or WebAccess.words("on", WebAccess.HOW).
        java.util.regex.Matcher either = java.util.regex.Pattern.compile(", WebAccess\\.words\\(\"([^\"]+)\",\\s*(?:\"([^\"]+)\"|WebAccess\\.HOW)\\)").matcher(Sources.main("SettingsActivity"));
        int lines = 0;
        for (; either.find(); lines++) {
            said.add(either.group(1));
            if (either.group(2) != null) said.add(either.group(2));
        }
        assertEquals("every such line", Sources.count(Sources.main("SettingsActivity"), ", WebAccess.words(\""), lines);
        assertTrue("both switches of the website", said.stream().filter(s -> s != null && s.contains("**")).count() == 2);
        assertTrue("found only " + said.size(), said.size() > 70);
        for (String text : said) {
            if (text == null) continue;
            assertFalse(text, text.matches(".*[;:].*"));
            assertFalse("nor a dot between two pieces of information (owner, the same day): " + text, text.contains(" · "));
            assertFalse("with an Oxford comma: " + text, text.matches(".*\\b\\w+, \\w+ and \\w+.*"));
            String[] row = rows.get(text);
            assertNotNull("no translations to look at: " + text, row);
            if (row != null) for (String t : row) assertFalse(t, t.matches(".*[;:\uff1a\uff1b].*") || t.contains(" · "));
            assertFalse("nor anything in brackets, which goes in the sentence (owner, the same day): " + text, text.matches(".*[(\\[].*"));
            if (row != null) for (String t : row) assertFalse("in brackets in one language: " + t, t.matches(".*[(\\[\uff08\uff3b\u3010].*"));
        }
    }

    /** Names in a sentence end with "and", with the comma before it in English (owner, 2026-12-29), as each language writes it. */
    @Test
    public void namesInASentenceEndWithAnd() throws Exception {
        java.util.List<String> two = java.util.Arrays.asList("Kick", "YouTube"), three = java.util.Arrays.asList("Kick", "Rumble", "YouTube");
        String[][] expected = {{"en", "Kick and YouTube", "Kick, Rumble, and YouTube"}, {"es", "Kick y YouTube", "Kick, Rumble y YouTube"},
                {"fr", "Kick et YouTube", "Kick, Rumble et YouTube"}, {"de", "Kick und YouTube", "Kick, Rumble und YouTube"},
                {"pt", "Kick e YouTube", "Kick, Rumble e YouTube"}, {"it", "Kick e YouTube", "Kick, Rumble e YouTube"},
                {"zh", "Kick和YouTube", "Kick、Rumble和YouTube"}, {"ja", "Kick、YouTube", "Kick、Rumble、YouTube"},
                {"ko", "Kick 및 YouTube", "Kick, Rumble 및 YouTube"}, {"hi", "Kick और YouTube", "Kick, Rumble और YouTube"},
                {"vi", "Kick và YouTube", "Kick, Rumble và YouTube"}, {"th", "Kick และ YouTube", "Kick, Rumble และ YouTube"},
                {"id", "Kick dan YouTube", "Kick, Rumble, dan YouTube"}};
        assertEquals("every language the app has, but not its own 'auto'", I18n.CODES.length - 1, expected.length);
        try {
            for (String[] e : expected) {
                I18n.use(java.util.Collections.emptyMap(), e[0]);
                assertEquals(e[0], e[1], I18n.and(two));
                assertEquals(e[0], e[2], I18n.and(three));
                assertEquals("Kick", I18n.and(java.util.Collections.singletonList("Kick")));
            }
        } finally {
            I18n.use(java.util.Collections.emptyMap(), "en");
        }
    }

    /** Two pieces of information are two sentences, stopped as each language does (owner, 2026-12-29: no dot between them). */
    @Test
    public void piecesPutTogetherReadAsSentences() throws Exception {
        assertEquals("You have 1.2 · 900 KB. Your follows stay", I18n.sentencesIn("en", "You have 1.2 · 900 KB", "your follows stay"));
        assertEquals("Shown. Sign in first.", I18n.sentencesIn("en", "Shown", "", null, "Sign in first."));
        assertEquals("Done! OK goes now", I18n.sentencesIn("en", "Done!", "OK goes now"));
        // The words' own language says how, also when they are given with it.
        I18n.use(java.util.Collections.emptyMap(), "zh");
        try {
            assertEquals("甲、乙", I18n.list(java.util.Arrays.asList("甲", "乙")));
            assertEquals("甲。乙", I18n.sentences("甲", "乙"));
            assertEquals("清除缓存？", I18n.asked("清除缓存"));
            I18n.use(java.util.Collections.emptyMap(), "es");
            assertEquals("a, b", I18n.list(java.util.Arrays.asList("a", "b")));
            assertEquals("¿Borrar caché?", I18n.asked("Borrar caché"));
            I18n.use(java.util.Collections.emptyMap(), "fr");
            assertEquals("Vider le cache\u00a0?", I18n.asked("Vider le cache"));
            I18n.use(java.util.Collections.emptyMap(), "th");
            assertEquals("ล้างแคชหรือไม่", I18n.asked("ล้างแคช"));
        } finally {
            I18n.use(java.util.Collections.emptyMap(), "en");
        }
        assertEquals("Clear cache?", I18n.asked("Clear cache"));
        assertFalse("no question mark put on by itself", Sources.allMain().contains(") + \"?\"") || Sources.page().contains("+'?'"));
        assertEquals("one alone is left as it is", "kicking", I18n.sentencesIn("en", "", "kicking"));
        assertEquals("已显示。请先登录", I18n.sentencesIn("zh", "已显示", "请先登录"));
        assertEquals("दिखाया गया। पहले साइन इन करें", I18n.sentencesIn("hi", "दिखाया गया", "पहले साइन इन करें"));
        assertEquals("แสดงอยู่ ลงชื่อเข้าใช้ก่อน", I18n.sentencesIn("th", "แสดงอยู่", "ลงชื่อเข้าใช้ก่อน"));
        assertTrue(Sources.main("Updater").contains("I18n.t(\"your follows, settings, and keys stay\"))"));
        for (String row : Sources.i18n().split("\n")) { // no text of its own joins sentences with a dot either: only key hints, layouts and values
            String en = row.split("\t", -1)[0];
            if (en.contains(" · ") && !en.contains("  ·  ")) assertTrue(en, en.matches("(Grid|Focus|Resubscribed|On|Groups|LIVE) · .*"));
        }
    }

    /** What points at the website's first section calls it as its menu and its title do (owner, 2026-12-29). */
    @Test
    public void theRemotesSectionHasOneName() throws Exception {
        String page = Sources.main("WebPage"), name = "Remote & keyboard";
        assertTrue(page.contains("navLink(nav, \"home\", Icons.REMOTE, \"" + name + "\");"));
        assertTrue(page.contains("<section class=tab id=t_home><h1>{{h:" + name + "}}</h1>"));
        assertTrue("the Twitch steps", page.contains("<i>[[" + name + "]]</i>"));
        assertTrue("the button beside them", page.contains("{{h:Type on TV (" + name + ")}}"));
        assertTrue("the hint on the TV's sign-in", Sources.main("TwitchPlayerLogin").contains("Type from %s (" + name + " tab)"));
        assertTrue("the website's reply", Sources.main("PhoneLink").contains("You can type into it from " + name + " here."));
    }

    /** The steps beside the QR code are a list: none ends with a full stop, also where a step is two sentences. */
    @Test public void phoneStepsEndWithoutAFullStop() throws Exception {
        java.util.Map<String, String> rows = new java.util.HashMap<>();
        for (String row : Sources.i18n().split("\n")) rows.put(row.split("\t", -1)[0], row);
        String src = Sources.main("PhoneActivity");
        for (String list : new String[]{"    static List<String> steps(", "    private static String choose(", "    private LinearLayout off("}) {
            String made = Sources.method(src, list);
            java.util.regex.Matcher step = java.util.regex.Pattern.compile("I18n\\.[tf]\\(\"((?:[^\"\\\\]|\\\\.)+)\"").matcher(made);
            int n = 0;
            for (; step.find(); n++) {
                String row = rows.get(step.group(1).replace("\\\"", "\""));
                assertNotNull("no translations to look at: " + step.group(1), row);
                for (String said : row.split("\t", -1)) assertFalse(said, said.trim().matches("(?s).*[.。।]"));
            }
            assertTrue(list, n > 0);
            assertEquals("each of them was looked at: " + list, Sources.count(made, "I18n."), n);
        }
    }

    /** Catching up is offered where it can work: live, at a speed that can change, and not there already. */
    @Test public void catchUpIsOfferedOnlyBehindLive() throws Exception {
        String web = Sources.main("WebStream");
        assertEquals("one row", 1, Sources.count(web, "\"🏃  Catch up to live\""));
        assertTrue(web.contains("if (video.live && speedable() && !caughtUp()) rows.add(new Sheet.Row(\"🏃  Catch up to live\""));
        assertTrue("Twitch's own live player has no speeds", Sources.method(web, "    private boolean speedable() {").contains("video.service != Service.TWITCH || twitchVodPage"));
    }
}

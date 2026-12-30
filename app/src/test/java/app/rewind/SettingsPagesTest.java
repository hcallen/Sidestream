package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Owner, 2026-12-25: Chat's settings had grown long, so each group of them has a page of its own, listed by the
 * section; and the section list is a rail of icons while the highlight is in the settings, as the main menu is.
 */
public class SettingsPagesTest {
    @Test
    public void chatListsAPagePerGroup() throws Exception {
        List<String> ids = new ArrayList<>(), names = new ArrayList<>();
        for (String[] p : SettingsActivity.CHAT_PAGES) {
            assertEquals("id, name, what's on it", 3, p.length);
            ids.add(p[0]);
            names.add(p[1]);
        }
        assertEquals("each group of Chat's settings, in order", Arrays.asList("Position & size", "Highlights", "Messages", "Appearance", "Chat stats"), names);
        assertEquals("no id twice", ids.size(), new HashSet<>(ids).size());
        Set<String> rows = new HashSet<>();
        for (String row : Sources.i18n().split("\n")) rows.add(row.split("\t", -1)[0]);
        for (String[] p : SettingsActivity.CHAT_PAGES) {
            assertTrue(p[1] + " is translated", rows.contains(p[1]));
            assertTrue(p[2] + " is translated", rows.contains(p[2]));
        }
        assertArrayEquals(SettingsActivity.CHAT_PAGES[3], SettingsActivity.pageOf(SettingsActivity.CHAT_PAGES, "look"));
        assertNull(SettingsActivity.pageOf(SettingsActivity.CHAT_PAGES, "gone"));
    }

    /** No stats rows to pick while stats aren't collected, or with no chat service shown. */
    @Test
    public void onlyPagesWithSomethingOnThem() {
        assertTrue(SettingsActivity.statRowsOffered(true, true));
        assertFalse("not collected: no rows to pick", SettingsActivity.statRowsOffered(false, true));
        assertFalse(SettingsActivity.statRowsOffered(true, false));
    }

    /** "shouldn't stats to display be within the chat stats setting menu?" (owner, 2026-12-29): a menu of it on the TV, a part of its box on the website. */
    @Test
    public void statsToDisplayIsInsideChatStats() throws Exception {
        for (String[] p : SettingsActivity.CHAT_PAGES) assertNotEquals("no page beside Chat stats", SettingsActivity.STAT_ROWS[1], p[1]);
        String chat = Sources.method(Sources.main("SettingsActivity"), "    private void chat() {");
        ScreensTest.inOrder(chat, "boolean statRows = \"stats\".equals(page) && STAT_ROWS[0].equals(sub) && statRowsOffered(stats, chatServices);", "if (menu == null && !statRows && !chatters) sub = null;",
                "I18n.t(statRows ? STAT_ROWS[1] : chatters ? HIDDEN_CHATTERS[1] : menu.title)", "default: // \"stats\"", "if (statRows) {", "ChatMetric.grouped(", "break;", "(\"chatStatsShown\",",
                "if (statRowsOffered(stats, chatServices)) {", "final int my = idx;", "link(STAT_ROWS[1], STAT_ROWS[2], () -> openSub(STAT_ROWS[0], my));");
        String web = Sources.main("WebSettings");
        String part = web.substring(web.indexOf("chat.heading(\"Chat stats\")"), web.indexOf("out.add(chat);"));
        assertEquals("one box", 1, Sources.count(part, "chat.heading("));
        ScreensTest.inOrder(part, "\"chatStatsPosition\"", "if (SettingsActivity.statRowsOffered(s.chatStats(), !chatServices.isEmpty())) {",
                "chat.sub(SettingsActivity.STAT_ROWS[1], SettingsActivity.STAT_ROWS[2]);", "ChatMetric.grouped(");
    }

    /** Every setting Chat had is on exactly one page, and chat's own two switches are above the list of them (owner, 2026-12-29). */
    @Test
    public void everyChatSettingIsOnOnePage() throws Exception {
        String chat = Sources.method(Sources.main("SettingsActivity"), "    private void chat() {");
        ScreensTest.inOrder(chat, "if (open == null) {", "page = null;", "(\"liveChat\",", "toggle(\"chatReplay\",",
                "for (String[] p : CHAT_PAGES) if (chatPageOffered(p[0], store)) {", "link(p[1], p[2], () -> openPage(p[0], my));", "return;");
        ScreensTest.inOrder(chat, "return;", "case \"place\":", "label(\"chatPosition\")", "label(\"chatWidth\")", "(\"chatSize\",",
                "case \"highlights\":", "if (menu != null) highlight(menu);", "else for (Highlight h : Highlight.values()) if (h.offered(Provider::shown)) {",
                "row(h.title, about(h), h.state(store, ChatMetric.services()), store.highlightColor(h), () -> openSub(h.id, my));",
                "case \"messages\":", "if (chatters) {", "listNote(NameList.HIDDEN);", "nameList(NameList.HIDDEN);", "(\"hiddenReplies\",", "break;",
                "(\"emoteOnly\",", "(\"bots\",", "(\"showSupport\",", "if (chatServices) {", "link(HIDDEN_CHATTERS[1], HIDDEN_CHATTERS[2], () -> openSub(HIDDEN_CHATTERS[0], my));",
                "case \"look\":", "(\"chatBackground\",", "toggle(\"chatBadges\",", "toggle(\"chatAvatars\",",
                "default: // \"stats\"", "about(metric.shownIn(), metric.settingNote()),", "(\"chatStats\",", "(\"chatStatsShown\",", "cornerRow(\"chatStatsPosition\"");
        for (String id : new String[]{"liveChat", "chatPosition", "chatWidth", "chatSize", "chatBackground", "emoteOnly", "bots", "showSupport", "chatStats", "chatStatsShown"})
            assertEquals(id + " once, with its icons", 1, Sources.count(chat, "toggle(\"" + id + "\", ") + Sources.count(chat, "choose(\"" + id + "\", ") + Sources.count(chat, "about(\"" + id + "\")"));
        for (String id : new String[]{"chatReplay", "chatBadges", "chatAvatars"}) assertEquals(id + " once", 1, Sources.count(chat, "toggle(\"" + id + "\", "));
        assertFalse("in History & storage", chat.contains("chatStatsKeep"));
        // The highlights' own settings are in the menu each of them opens, once, and nowhere on Chat's pages.
        String menu = Sources.method(Sources.main("SettingsActivity"), "    private void highlight(Highlight h) {");
        assertEquals(1, Sources.count(menu, "toggle(\"streamerMentions\", "));
        assertEquals(1, Sources.count(menu, "choose(\"removedMessages\", "));
        for (String id : new String[]{"streamerMentions", "removedMessages"}) assertFalse(id, chat.contains("\"" + id + "\""));
        ScreensTest.inOrder(menu, "case PINNED:", "toggle(Store.PINNED_MESSAGES, store.pinnedMessages(), store::setPinnedMessages);",
                "case MENTION:", "store.streamerMentions(), store::setStreamerMentions);", "case REMOVED:", "i -> store.setRemovedMessages(Options.REMOVED[i]));",
                "default:", "listNote(NameList.WORDS);", "colorRow(h);");
        assertFalse("no group headings left on one long page", chat.contains("group(\""));
        for (String[] p : SettingsActivity.CHAT_PAGES)
            assertTrue(p[0], "stats".equals(p[0]) || chat.contains("case \"" + p[0] + "\":"));
    }

    /** OK on a page's row opens it; Back or ◀ returns to the section's list on that row, and from there to the sections. */
    @Test
    public void backLeavesAPageBeforeTheSection() throws Exception {
        String src = Sources.main("SettingsActivity");
        ScreensTest.inOrder(Sources.method(src, "    private void openPage(String id, int from) {"), "page = id;", "pageRow = from;", "focusAfter = 0;", "build(true);", "focusPane();");
        ScreensTest.inOrder(Sources.method(src, "    private void closePage() {"), "page = null;", "focusAfter = pageRow;", "build(true);", "focusPane();");
        ScreensTest.inOrder(Sources.method(src, "    private void leavePane() {"), "if (page != null) closePage();", "else focusNav();");
        String keys = Sources.method(src, "    public boolean dispatchKeyEvent(KeyEvent e) {");
        ScreensTest.inOrder(keys, "if (k == KeyEvent.KEYCODE_DPAD_LEFT && atStart) {", "if (down && e.getRepeatCount() == 0) leavePane();",
                "if (k == KeyEvent.KEYCODE_BACK) {", "if (Ui.keyboardShowing(this)) Ui.hideKeyboard(f);", "else leavePane();");
        assertEquals("the pane's Left and Back, and both on a long text; ▶ into it and the Twitch link stay as they were", 3, keys.split("leavePane\\(\\)", -1).length - 1);
        ScreensTest.inOrder(Sources.method(src, "    private View navItem(String id, String icon, String label) {"), "if (has && !id.equals(section)) {", "section = id;", "page = null;");
        assertTrue("the same page after the TV makes the screen again", src.contains("out.putString(EXTRA_PAGE, page);") && src.contains("page = b.getString(EXTRA_PAGE);"));
    }

    /**
     * Highlights lists the highlights; OK on one opens its own menu, with its switch and its color (owner,
     * 2026-12-28: "when I select pinned messages, I should be brought to a sub-menu that I can turn pinned messages off
     * and on and select the color"). Back returns one step at a time, each on the row it came from.
     */
    @Test
    public void eachHighlightOpensAMenuOfItsOwn() throws Exception {
        String src = Sources.main("SettingsActivity");
        ScreensTest.inOrder(Sources.method(src, "    private void openSub(String id, int from) {"), "sub = id;", "subRow = from;", "focusAfter = 0;", "build(true);", "focusPane();");
        ScreensTest.inOrder(Sources.method(src, "    private void closePage() {"), "if (sub != null) {", "sub = null;", "focusAfter = subRow;", "} else {", "page = null;", "focusAfter = pageRow;");
        ScreensTest.inOrder(Sources.method(src, "    private void openPage(String id, int from) {"), "page = id;", "sub = null;");
        String chat = Sources.method(src, "    private void chat() {");
        ScreensTest.inOrder(chat, "Highlight menu = \"highlights\".equals(page) ? Highlight.of(sub) : null;", "if (menu != null && !menu.offered(Provider::shown)) menu = null;",
                "if (menu == null && !statRows && !chatters) sub = null;", "(sub == null ? \"\" : \"  ▶  \" + I18n.t(statRows ? STAT_ROWS[1] : chatters ? HIDDEN_CHATTERS[1] : menu.title))");
        assertTrue("the same menu after the TV makes the screen again", src.contains("out.putString(EXTRA_SUB, sub);") && src.contains("sub = b.getString(EXTRA_SUB);"));
        // One menu each, found by its id; no two alike.
        Set<String> ids = new HashSet<>();
        for (Highlight h : Highlight.values()) {
            assertTrue(h.id, ids.add(h.id));
            assertSame(h, Highlight.of(h.id));
        }
        assertNull(Highlight.of(null));
        assertNull(Highlight.of("gone"));
        // The player's menu does the same: a row each, which opens that highlight's menu.
        String menu = Sources.main("ChatMenu");
        ScreensTest.inOrder(Sources.method(menu, "    private void highlights(List<StreamView> all, Runnable onBack) {"), "for (Highlight h : Highlight.values())",
                "if (offered(h, all)) rows.add(new Sheet.Row(h.row(), h.state(v.store, chatServices(all)), () -> highlight(h, all, back(again, h.symbol)), false).swatch(v.store.highlightColor(h)));");
        ScreensTest.inOrder(Sources.method(menu, "    private void highlight(Highlight h, List<StreamView> all, Runnable onBack) {"), "Sheet.show(v.a, h.title, rows -> {",
                "case PINNED:", "switchRow(\"📌  Pinned messages\"", "case MENTION:", "case REMOVED:", "default:", "colorRow(rows, h, again);", "}).onBack(onBack);");
        // Every text of it is in the TV's languages.
        Set<String> rows = new HashSet<>();
        for (String row : Sources.i18n().split("\n")) rows.add(row.split("\t", -1)[0]);
        for (Highlight h : Highlight.values()) {
            assertTrue(h.title, rows.contains(h.title));
            assertTrue(SettingsActivity.highlightNote(h), rows.contains(SettingsActivity.highlightNote(h)));
        }
    }

    /** The section list shrinks to its icons when the highlight goes into the settings and opens out when it comes back: once per side, not per key press. */
    @Test
    public void theSectionListIsARailWhileInTheSettings() throws Exception {
        String src = Sources.main("SettingsActivity"), bar = Sources.main("SideBar");
        ScreensTest.inOrder(Sources.method(src, "    private void focusPane() {"), "inNav = false;", "navOpen(false);", "v.requestFocus();");
        ScreensTest.inOrder(Sources.method(src, "    private void focusNav() {"), "inNav = true;", "navOpen(true);", "n.requestFocus();");
        ScreensTest.inOrder(Sources.method(src, "    private void navOpen(boolean on) {"), "if (navOpened == on) return;", "navOpened = on;",
                "SideBar.open(this, navPanel, navLabels, on);");
        assertEquals("only where the side changes", 3, src.split("navOpen\\(", -1).length - 1);
        // Its heading and every section's name go.
        assertTrue(src.contains("navLabels.add(head.getChildAt(1));") && src.contains("View label = ((ViewGroup) item).getChildAt(1);") && src.contains("navLabels.add(label);"));
        // One way to do it, for the main menu too.
        ScreensTest.inOrder(Sources.method(bar, "    static void open(Activity a, View panel, List<? extends View> labels, boolean on) {"),
                "for (View t : labels) t.setVisibility(on ? View.VISIBLE : View.GONE);", "int width = Ui.dp(a, on ? OPEN_DP : RAIL_DP);", "if (lp != null && lp.width != width) {");
        assertTrue(Sources.method(bar, "    private void setOpen(boolean on) {").contains("open(a, view, labels, on);"));
        assertTrue("a rail is narrower than the open list", SideBar.RAIL_DP < SideBar.OPEN_DP);
    }

    /** A box for a name has Done on its keyboard, not Search; for a hidden chatter Done hides the name. */
    @Test
    public void aNameBoxHasDoneOnItsKeyboard() throws Exception {
        String entry = Sources.method(Sources.main("Sheet"), "    Sheet entry(String hint, java.util.function.Consumer<String> onChange, Runnable entered) {");
        ScreensTest.inOrder(entry, "search(hint, onChange);", "search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);", "if (entered != null) Ui.onEntered(search, entered);");
        // The key closes the keyboard and enters the name; the highlight stays in the box (Android would move it on).
        ScreensTest.inOrder(Sources.method(Sources.main("Ui"), "    static void onEntered(TextView field, Runnable entered) {"),
                "onKeyboardAction(field, null, (v, id, e) -> {", "hideKeyboard(v);", "entered.run();", "return true;");
        assertTrue(Sources.method(Sources.main("Sheet"), "    Sheet search(String hint, java.util.function.Consumer<String> onChange) {").contains("IME_ACTION_SEARCH"));
        String popUp = Sources.method(Sources.main("ChatMenu"), "    private void names(NameList list, java.util.Collection<Service> services, Runnable onBack) {");
        ScreensTest.inOrder(popUp, ".entry(list.hint, text -> {", "else if (addTyped(v.store, list, services.iterator().next(), typed[0], changed)) sheet[0].refresh();",
                ".onBack(onBack);", "sheet[0].focusSearch();");
        assertTrue(Sources.main("Ui").contains("}).entry(WebAccess.words(\"New group name (or type from phone)\", \"New group name\"), text -> {"));
        assertTrue(Sources.main("MultiView").contains("}).entry(WebAccess.words(\"Name (optional — or type from phone)\", \"Name (optional)\"), text -> {"));

        FakePrefs.App app = new FakePrefs.App();
        Store store = FakePrefs.store(app);
        List<String> heard = new ArrayList<>();
        assertTrue(ChatMenu.addTyped(store, NameList.HIDDEN, Service.KICK, " @One ", (name, hidden) -> heard.add(name + " " + hidden)));
        assertEquals(Arrays.asList("one true"), heard);
        assertTrue(store.chatterHidden(Service.KICK, "one"));
        assertFalse("nothing new typed: nothing said", ChatMenu.addTyped(store, NameList.HIDDEN, Service.KICK, "one", (names, hidden) -> heard.add("again")));
        assertFalse(ChatMenu.addTyped(store, NameList.HIDDEN, Service.KICK, "", (names, hidden) -> heard.add("again")));
        assertEquals(1, heard.size());
    }

    /**
     * Owner, 2026-12-25: the Stats to display switches sit in groups (what chat does, what moderators do, subs and
     * memberships, paid messages and tips) in Settings, on the page and in the player's Chat stats menu alike.
     */
    @Test
    public void statsToDisplayAreInGroups() throws Exception {
        List<String> listed = new ArrayList<>();
        ChatMetric.grouped(m -> true, title -> listed.add("# " + title), m -> listed.add(m.settingLabel()));
        assertEquals(Arrays.asList(
                "# Activity", "Chatters", "Messages", "Top chatter", "Top emote", "Chatter roles", "Raids and hosts", "Busiest moment", // the most services first, Busiest moment last (owner, 2026-12-29)
                "# Moderation", "Bans", "Timeouts", "Deleted messages", "Chat cleared",
                "# Subs & memberships", "Subs", "Gifted subs", "Sub tiers", "Memberships", "Gifted memberships", // owner, 2026-12-25: "put subs before sub tiers"
                "# Paid messages & tips", "Support earnings", "Rants and tips", "Bits", "Kicks", "Super Chats", "Super Stickers"), listed); // earnings on top (owner, 2026-12-29)
        assertEquals("every switch once", ChatMetric.values().length + ChatMetric.Group.values().length, listed.size());

        // A group with nothing to offer isn't named: Odysee's chat has no moderation rows and no subs.
        listed.clear();
        ChatMetric.grouped(m -> m.supported(Service.ODYSEE), title -> listed.add("# " + title), m -> listed.add(m.settingLabel(Service.ODYSEE)));
        assertEquals(Arrays.asList("# Activity", "Chatters", "Messages", "Top chatter", "# Paid messages & tips", "Support earnings", "Tips"), listed);

        // The same order whichever services are shown (owner, 2026-12-29): with Twitch alone, one service has each of these.
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        try {
            for (Service s : Service.values()) if (s != Service.TWITCH) Provider.setShown(s, false);
            listed.clear();
            ChatMetric.grouped(m -> !m.shownIn().isEmpty(), title -> listed.add("# " + title), m -> listed.add(m.settingLabel()));
            assertEquals(Arrays.asList("# Activity", "Chatters", "Messages", "Top chatter", "Top emote", "Chatter roles", "Raids and hosts",
                    "# Moderation", "Bans", "Timeouts", "Deleted messages", "Chat cleared",
                    "# Subs & memberships", "Subs", "Gifted subs", "Sub tiers", "# Paid messages & tips", "Support earnings", "Bits"), listed);
        } finally {
            Provider.app = before;
        }
        // The player's pop-up lists what its stream has in Settings' order (owner, 2026-12-29), Twitch's Subs above its Sub tiers.
        List<ChatMetric> settings = new ArrayList<>();
        ChatMetric.grouped(m -> true, title -> { }, settings::add);
        for (Service s : Service.values()) for (boolean past : new boolean[]{false, true}) {
            List<ChatMetric> popUp = new ArrayList<>(), same = new ArrayList<>(settings);
            ChatMetric.grouped(m -> m.availableDuring(s, past), title -> { }, popUp::add);
            same.removeIf(m -> !m.availableDuring(s, past));
            assertEquals(s + (past ? ", past" : ", live"), same, popUp);
        }
        assertTrue(settings.indexOf(ChatMetric.SUBS) < settings.indexOf(ChatMetric.TIERS));
        listed.clear();
        ChatMetric.grouped(m -> false, listed::add, m -> listed.add(m.label));
        assertTrue(listed.isEmpty());

        Set<String> rows = new HashSet<>();
        for (String row : Sources.i18n().split("\n")) rows.add(row.split("\t", -1)[0]);
        for (ChatMetric.Group g : ChatMetric.Group.values()) assertTrue(g.title + " is translated", rows.contains(g.title));

        // The three places list them through that one lister.
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "    private void chat() {").contains("ChatMetric.grouped(metric -> !metric.shownIn().isEmpty(), this::group,"));
        assertTrue(Sources.main("WebSettings").contains("ChatMetric.grouped(metric -> !metric.shownIn().isEmpty(), chat::sub,"));
        assertTrue(Sources.main("ChatStats").contains("ChatMetric.grouped(metric -> metric.availableDuring(source, past), title -> rows.add(Sheet.Row.heading(title)), metric -> {"));
        for (String src : new String[]{"SettingsActivity", "WebSettings"})
            assertFalse(src + " has no list of its own", Sources.main(src).contains("ChatMetric.values()"));
        assertFalse(Sources.method(Sources.main("ChatStats"), "private Sheet menu(").contains("ChatMetric.values()"));
        assertTrue("the page draws a group's title inside the box", Sources.main("WebPage").contains("if(it.type=='sub')return \"<div class='lbl glbl'>\"+esc(it.label)+\"</div>\"+"));
    }

    /**
     * Owner, 2026-12-25: "the icons in the left panes aren't lined up". The sections stand on the main menu's rows:
     * the same heading, the sections right under it (no line about the keys: owner, 2026-12-29), a line (no room of its own) where the list is set apart, and the list
     * scrolls by whole rows.
     */
    @Test
    public void theSectionsStandOnTheMainMenusRows() throws Exception {
        String src = Sources.main("SettingsActivity"), bar = Sources.main("SideBar");
        assertEquals("an entry (44) and the room under it (4), as measured on the main menu", 48, SideBar.PITCH_DP);
        assertEquals(44, SideBar.ENTRY_DP);
        // Every entry is exactly that tall, whatever its label: nothing above or under the icon can make it taller.
        String entry = Sources.method(bar, "    private static LinearLayout entry(Activity a, String icon, String label, int selectedFill, int iconColor) {"); // the one both menus' entries are made by
        assertTrue(entry.contains("new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, ENTRY_DP));") && entry.contains("lp.bottomMargin = Ui.dp(a, ENTRY_GAP_DP);"));
        assertTrue(entry.contains("row.setPadding(Ui.dp(a, ENTRY_PAD_DP), 0, Ui.dp(a, ENTRY_PAD_DP), 0);"));
        assertFalse(entry.contains("WRAP_CONTENT"));
        // A label too long for one line (French "Sauvegarde et synchronisation") is set on two, in letters that fit the row.
        assertEquals("270 wide, less the column's and the row's edges, the icon and the gap", 178, SideBar.LABEL_DP);
        assertEquals(17, SideBar.labelSp(178f, 178f));
        assertEquals(17, SideBar.labelSp(60f, 178f));
        assertEquals(14, SideBar.labelSp(178.5f, 178f));
        assertTrue(entry.contains("t.setTextSize(labelSp(t.getPaint().measureText(t.getText().toString()), Ui.dp(a, LABEL_DP)));"));
        assertFalse("the heading is the main menu's, as tall", src.contains("head.setPadding("));
        assertEquals("nothing above the sections in their list", 1, Sources.count(src.substring(src.indexOf("left.addView(head);"), src.indexOf("navScroll = SideBar.panel(")), "list.addView("));
        assertFalse("no line about the keys over the sections", src.contains("switch sides") || Sources.main("FollowingActivity").contains("switch sides"));
        // Owner, 2026-12-25: no big gap between Add categories and Language, a line instead. It takes no room of
        // its own (it is drawn in the 4 dp every row has under it), so the sections under it stay on the menu's rows.
        assertFalse("no room added under a section", src.contains("bottomMargin +="));
        assertFalse(src.contains("APART_DP"));
        String list = src.substring(src.indexOf("private static final class SectionList extends LinearLayout {"), src.indexOf("static final int RULE_DP"));
        ScreensTest.inOrder(list, "super.dispatchDraw(c);", "View above = lineUnder < 0 ? null : getChildAt(lineUnder);", "if (above == null) return;",
                "int top = ruleTop(above.getBottom(), Ui.dp(getContext(), SideBar.ENTRY_GAP_DP), thick);", "c.drawRect(edge, top, getWidth() - edge, top + thick, line);");
        assertFalse("not a view in the list: the list's places are the sections'", list.contains("addView("));
        assertEquals("on a TV with 2 px to the dp: 3 px under the row, 2 px of line, 3 px above the next", 179, SettingsActivity.ruleTop(176, 8, 2));
        assertEquals(89, SettingsActivity.ruleTop(88, 4, 1));
        assertEquals(1, SettingsActivity.RULE_DP);
        assertEquals("the whole of it inside the room under the row", 4, SideBar.ENTRY_GAP_DP);
        assertTrue("seen on the section list's panel", MenusMatchTest.step(Ui.RULE, Ui.SECTION_PANEL) >= 25);
        // Opened on a section far down (the screen made again): on its row once the list's room is known.
        ScreensTest.inOrder(src, "list.setPadding(0, 0, 0, under);", "View open = nav.findViewWithTag(section);",
                "if (open != null && nav.indexOfChild(open) > 0) SideBar.snapToRows(navScroll, open);");
        assertTrue(src.contains("else if (has) SideBar.snapToRows(navScroll, v);"));

        // Scrolled to wherever the entry just shows, the list goes on to a whole row…
        assertEquals(96, SideBar.rowScroll(58, 400, 48, 1000));
        assertEquals(480, SideBar.rowScroll(433, 900, 48, 1000));
        // …or back to one, when going on would cut off the entry at the top…
        assertEquals(96, SideBar.rowScroll(122, 122, 48, 1000));
        assertEquals(0, SideBar.rowScroll(30, 30, 48, 1000));
        // …and never past the end of the list.
        assertEquals(70, SideBar.rowScroll(58, 400, 48, 70));
        // The heading stays put above the list, which is all that scrolls; its end is on a whole row too.
        ScreensTest.inOrder(src, "left.addView(head);", "list.addView(nav);", "navScroll = SideBar.panel(this, list, null);",
                "int under = (y1 - y0) % pitch;", "left.addView(navScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));", "navPanel = left;");
        ScreensTest.inOrder(Sources.method(bar, "    static void snapToRows(ScrollView panel, View entry) {"), "if (y % pitch == 0 || panel.getChildCount() == 0) return;",
                "panel.scrollTo(0, rowScroll(y, top, pitch,");
    }

    /** Review, 2026-12-25: the highlight and Back inside Chat's pages. */
    @Test
    public void theHighlightKeepsItsPlaceInAPage() throws Exception {
        String src = Sources.main("SettingsActivity");
        // The last name on a list shown again: the highlight goes to the row above, not to the top of the page.
        assertEquals(7, SettingsActivity.rowToFocus(7, 12));
        assertEquals("its row is gone: the last one left", 11, SettingsActivity.rowToFocus(12, 12));
        assertEquals(0, SettingsActivity.rowToFocus(-1, 12));
        assertEquals(0, SettingsActivity.rowToFocus(3, 0));
        assertTrue(Sources.method(src, "    private void focusPane() {").contains("View v = pane.findViewWithTag(rowToFocus(want, idx));"));
        // The screen made again with a page open (a sync, a restore): Back still lands on the page's row.
        assertTrue(Sources.method(src, "    protected void onSaveInstanceState(Bundle out) {").contains("out.putInt(EXTRA_PAGE_ROW, pageRow);"));
        assertTrue(src.contains("            pageRow = b.getInt(EXTRA_PAGE_ROW);"));
        ScreensTest.inOrder(Sources.method(src, "    private void closePage() {"), "page = null;", "focusAfter = pageRow;", "build(true);");
        // ◀ held (to reach the start of a name) leaves one level, not the page and then the section.
        ScreensTest.inOrder(Sources.method(src, "    public boolean dispatchKeyEvent(KeyEvent e) {"), "if (next == null || !Ui.isInside(next, pane) || inOpenRow(f)) {",
                "if (down && e.getRepeatCount() == 0) leavePane();", "return true;");
    }

    /** Owner, 2026-12-29: "can you make the settings pane just disappear instead of collapse? when moving to the left pane". */
    @Test
    public void theSectionsAreGoneWhileTheMainMenuIsOpen() throws Exception {
        String src = Sources.main("SettingsActivity");
        ScreensTest.inOrder(src, "side.toContent = this::focusNav;", "root.getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {",
                "if (now == null) return;", "navPanel.setVisibility(side.contains(now) ? View.GONE : View.VISIBLE);");
        // Out of the menu the list is back before the highlight goes to it: a hidden one can't take it.
        ScreensTest.inOrder(Sources.method(src, "    private void focusNav() {"), "navPanel.setVisibility(View.VISIBLE);", "n.requestFocus();");
        ScreensTest.inOrder(Sources.method(Sources.main("SideBar"), "    private void returnToContent() {"), "if (toContent != null) {", "toContent.run();", "return;");
    }

    /**
     * Owner, 2026-12-25: "I don't like how the setting sub-menu is overlapped by the main left pane". Settings (and
     * Following, the same screen) move over while the main menu is open; the other screens stay under it as before.
     */
    @Test
    public void theSectionsStandBesideTheOpenMainMenu() throws Exception {
        assertEquals("past the slim rail", 76, SideBar.contentLeftDp(false, true));
        assertEquals("past the whole open menu", 270, SideBar.contentLeftDp(true, true));
        assertEquals("a screen with no menu of its own stays put", 76, SideBar.contentLeftDp(true, false));
        assertEquals(76, SideBar.contentLeftDp(false, false));
        String bar = Sources.main("SideBar"), src = Sources.main("SettingsActivity");
        ScreensTest.inOrder(src, "side = SideBar.secondary(this, () -> {", "side.makesRoom = true;", "setContentView(side.wrap(root));");
        assertEquals("only this screen (Following is it too)", 1, Sources.count(Sources.allMain(), "makesRoom = true"));
        // Moved once as the menu opens or shuts, and only then: never set to where it already is.
        ScreensTest.inOrder(Sources.method(bar, "    private void setOpen(boolean on) {"), "if (makesRoom && content != null) {",
                "int left = Ui.dp(a, contentLeftDp(on, true));", "if (lp.leftMargin != left) {", "lp.leftMargin = left;", "content.setLayoutParams(lp);");
        assertTrue(Sources.method(bar, "    FrameLayout wrap(View content) {").contains("clp.leftMargin = Ui.dp(a, contentLeftDp(false, makesRoom));"));
        assertTrue("the menu opens and shuts only when the highlight goes in or out of it",
                Sources.method(bar, "    void focusChanged(View now) {").contains("if (on != open) setOpen(on);"));
    }

    /** What the keys do stands over the settings, as in WorldTV (owner, 2026-12-29), and says what they do where the highlight is. */
    @Test public void theKeysOverTheSettingsFollowTheHighlight() throws Exception {
        assertEquals("OK Open, ◀ Show the menu", said(SettingsActivity.keysAt(false, true, false)));
        assertEquals("OK Choose, ◀ or BACK Back", said(SettingsActivity.keysAt(false, false, true)));
        assertEquals("OK Open, ▶ or BACK Close the menu", said(SettingsActivity.keysAt(true, false, false)));
        assertNull("a pop-up has its own line: this one stays as it was", SettingsActivity.keysAt(false, false, false));
        String src = Sources.main("SettingsActivity");
        ScreensTest.inOrder(src, "keys.setSingleLine(true);", "right.addView(keys,", "right.addView(paneScroll,", "root.addView(right, plp);",
                "if (now == null) return;", "showKeys(keysAt(side.contains(now), Ui.isInside(now, nav), Ui.isInside(now, pane)));");
        assertFalse("not in what scrolls", src.contains("pane.addView(keys"));
        ScreensTest.inOrder(Sources.method(src, "    private void showKeys(String[] now) {"), "if (now == null || now == keysShown) return;", "keys.setText(");
    }

    private static String said(String[] keys) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String[] k : KeyHints.items(keys)) out.add(k[0] + " " + k[1]);
        return String.join(", ", out);
    }
}

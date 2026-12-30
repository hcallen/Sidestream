package app.rewind;

import static app.rewind.TestChannels.ids;
import static app.rewind.TestChannels.live;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Categories (games) are searched by name, followed, put in groups and imported, on Twitch and Kick alike; their
 * tiles show a picture and how many are live; a check of who's live counts them. A category is one service's: its
 * tile carries that service's badge, and it is added and found service by service (owner, 2026-12-24).
 */
public class CategoriesTest {
    private final android.content.Context appBefore = Provider.app;
    private FakePrefs.App app;
    private Store store;

    @Before public void setUp() {
        app = new FakePrefs.App();
        Provider.app = app;
        store = FakePrefs.store(app);
    }

    private final long wholeBefore = LiveRefresh.wholeAt;

    @After public void putBack() {
        LiveRefresh.wholeAt = wholeBefore;
        Provider.app = appBefore;
    }

    /** Twitch's category of this name, as it's followed. */
    private boolean follows(String ref) {
        return Store.nameAt(store.allCategories(), ref) >= 0;
    }

    private static String t(String name) {
        return Category.ref(Service.TWITCH, name);
    }

    /** Kick's. */
    private static String k(String name) {
        return Category.ref(Service.KICK, name);
    }

    /** Twitch's categories of these names. */
    private static List<String> T(String... names) {
        List<String> out = new ArrayList<>();
        for (String n : names) out.add(t(n));
        return out;
    }

    // ---------------- a category is one service's ----------------

    /** A followed category is its service and its name; one saved by name alone (a build from before) is Twitch's. */
    @Test public void aCategoryBelongsToOneService() throws Exception {
        assertEquals("TWITCH|Chess", t(" Chess "));
        assertNotEquals("the same name on two services is two categories", t("Chess"), k("Chess"));
        assertEquals(Service.KICK, Category.service(k("Slots & Casino")));
        assertEquals("Slots & Casino", Category.name(k("Slots & Casino")));
        Category c = Category.of(k("Chess"), null);
        assertEquals(Service.KICK, c.service);
        assertEquals("Chess", c.name);
        assertEquals("", c.image);
        assertEquals(k("Chess"), c.ref());
        assertEquals("a name alone is Twitch's", t("Chess"), Category.ref("Chess"));
        assertEquals("one already whole stays as it is", k("Chess"), Category.ref(" " + k("Chess") + " "));
        assertEquals("a bar in a game's own name isn't a service", "TWITCH|Left|Right", Category.ref("Left|Right"));
        assertEquals("Left|Right", Category.name("Left|Right"));
        assertEquals(Service.TWITCH, Category.service("Left|Right"));
        assertEquals("Chess · Kick", Categories.label(k("Chess")));
        // Saved by name alone, by a build from before: read as Twitch's, once each.
        app.getSharedPreferences("follows", 0).edit().putString("categories", "[\"Chess\",\"KICK|Slots\",\"TWITCH|chess\"]").apply();
        assertEquals(Arrays.asList(t("Chess"), k("Slots")), new Store(app).categories());
        assertEquals("a name alone is followed as Twitch's too", 0, store.followCategories(Arrays.asList("CHESS")));
        // An import says whose its names are; a saved page says it itself.
        assertEquals("categories:kick", Categories.source(Service.KICK));
        assertEquals(Service.KICK, Categories.service("categories:kick"));
        assertNull(Categories.service("categories"));
        assertNull(Categories.service("categories:nobody"));
        assertTrue(Categories.sourced("categories") && Categories.sourced("Categories:Twitch"));
        assertFalse(Categories.sourced("kick") || Categories.sourced(null) || Categories.sourced("category"));
    }

    /** A hidden service's categories stay followed, as its channels do, and aren't listed while it's hidden. */
    @Test public void aHiddenServicesCategoriesAreNotListed() throws Exception {
        store.followCategories(Arrays.asList(t("Chess"), k("Chess"), k("Slots")));
        Provider.setShown(Service.KICK, false);
        try {
            assertEquals(T("Chess"), store.categories());
            assertEquals(3, store.allCategories().size());
            assertTrue("still followed", follows(k("Slots")));
            assertEquals("another followed meanwhile doesn't lose them", 1, store.followCategories(T("Music")));
            assertTrue(Categories.services().contains(Service.TWITCH));
            assertFalse(Categories.services().contains(Service.KICK));
        } finally {
            Provider.setShown(Service.KICK, true);
        }
        assertEquals(Arrays.asList(t("Chess"), k("Chess"), k("Slots"), t("Music")), store.categories());
        assertEquals("the services whose categories can be followed", Arrays.asList(Service.KICK, Service.TWITCH, Service.RUMBLE), sorted(Categories.services()));
    }

    private static List<Service> sorted(List<Service> services) {
        List<Service> out = new ArrayList<>();
        for (Service s : new Service[]{Service.KICK, Service.TWITCH, Service.RUMBLE}) if (services.contains(s)) out.add(s);
        assertEquals(out.size(), services.size());
        return out;
    }

    // ---------------- the saved pages ----------------

    private static String times(String piece, int n) {
        StringBuilder b = new StringBuilder(piece.length() * n);
        for (int i = 0; i < n; i++) b.append(piece);
        return b.toString();
    }

    /**
     * A page that is cut off, or isn't what it seems (thousands of tags that never close), is read once through: each
     * of these took the readers many seconds, going over the rest of the page again from every tag (the repository's
     * code scanning alerts 15 and 30 to 32, 2026-12-24).
     */
    @Test(timeout = 4000) public void aTwitchPageOfUnclosedHeadingsIsReadOnce() throws Exception {
        String card = "<a class=\"game-card__link\" href=\"/directory/category/star-garden\"></a>";
        assertTrue(Categories.inPage(card + times("<h2 ", 60_000)).isEmpty());
        assertEquals("a whole one after them is still read", T("Star Garden"), Categories.inPage(card + times("<h2 x", 50) + "<h2 dir=\"auto\" title=\"Star Garden\">Star Garden</h2>"));
    }

    @Test(timeout = 4000) public void aKickPageOfUnclosedLinksIsReadOnce() throws Exception {
        String open = "<section data-testid=\"following-categories\">";
        assertTrue(Categories.inPage(open + times("<a ", 60_000)).isEmpty());
        assertTrue(Categories.inPage(open + times("<a data-testid=\"category-card-link-x\" ", 30_000)).isEmpty());
        assertEquals("a card needs its name and its end", Arrays.asList(k("Pond Life")), Categories.inPage(open
                + "<a data-testid=\"category-card-link-no-name\"></a><a data-testid=\"category-card-link-sky\">Sky <b>Atlas</b></a>"
                + "<a data-testid='category-card-link-pond-life' href=\"/category/pond-life\">Pond Life</a></section>"));
    }

    @Test(timeout = 4000) public void aRumbleListOfUnclosedCardsIsReadOnce() throws Exception {
        assertTrue(RumbleProvider.categoriesIn(times("class=\"category__link\"href=\"/category/x\"", 20_000)).isEmpty());
        // A card whose name is followed by nothing but spaces.
        assertTrue(RumbleProvider.categoriesIn("class=\"category__link\" href=\"/category/x\"><h3 class=\"category__title\">" + times(" ", 5_000) + "</a>").isEmpty());
        assertTrue(RumbleProvider.categoriesIn("class=\"category__link\" href=\"/category/x\">" + times("class=\"category__title\">", 40_000) + "</a>").isEmpty());
        List<String[]> spaced = RumbleProvider.categoriesIn("<a class=\"category__link x\" href=\"/category/sky-atlas\"><img class=\"category__image\" src=\"https://example.com/s.jpg\"><h3 class=\"category__title\">\n   Sky Atlas \n </h3></a>");
        assertEquals(1, spaced.size());
        assertArrayEquals("the spaces around a name aren't part of it", new String[]{"Sky Atlas", "sky-atlas", "https://example.com/s.jpg"}, spaced.get(0));
    }

    /** Twitch's Following ▶ Categories page: the cards are the ones followed; the side menu's category links are suggestions. */
    @Test public void aSavedTwitchPageGivesTheCardsOnly() throws Exception {
        String page = "<nav><a class=\"side-nav-card__link\" href=\"/directory/category/chess\"><p title=\"Chess\">Chess</p></a>"
                + "<a class=\"side-nav-card__link\" href=\"/directory/category/poker\"><h2 title=\"Side Menu Game\">x</h2></a></nav>"
                + "<div><a class=\"ScCoreLink game-card__link tw-link\" data-a-target=\"tw-box-art-card-link\" href=\"/directory/category/star-garden\"><img alt=\"x\"></a>"
                + "<div><h2 dir=\"auto\" title=\"Star Garden\">Star Garden</h2></div></div>"
                + "<div><a class=\"game-card__link\" href=\"/directory/category/tom\"></a><h2 dir=\"auto\" title=\"Tom &amp; Jerry Racing\">Tom…</h2></div>"
                + "<div><a class=\"game-card__link\" href=\"/directory/category/star-garden\"></a><h2 dir=\"auto\" title=\"star garden\">again</h2></div>";
        assertEquals("Twitch's page: Twitch's categories", T("Star Garden", "Tom & Jerry Racing"), Categories.inPage(page));
    }

    /** Kick's Following page: only the part that lists the categories followed; its other category cards and its streams aren't. */
    @Test public void aSavedKickPageGivesItsFollowedPartOnly() throws Exception {
        String page = "<a data-testid=\"category-card-link-other\" href=\"/category/other\">Other Game</a>"
                + "<a data-testid=\"stream-card-link\" href=\"/someone\">Someone Live</a>"
                + "<section id=\"categories\" data-testid=\"following-categories\"><h2>Categories</h2>"
                + "<a data-testid=\"category-card-link-sky-atlas\" href=\"/category/sky-atlas\">Sky Atlas</a>"
                + "<a class=\"x\" data-testid=\"category-card-link-pond-life\" href=\"/category/pond-life\">Pond Life</a></section>"
                + "<section data-testid=\"recommended\"><a data-testid=\"category-card-link-zzz\" href=\"/category/zzz\">Not Followed</a></section>";
        assertEquals("Kick's page: Kick's categories", Arrays.asList(k("Sky Atlas"), k("Pond Life")), Categories.inPage(page));
        assertTrue("any other page has none", Categories.inPage("<html><a href='/category/x'>X</a><h2 title=\"Y\">Y</h2></html>").isEmpty());
        assertEquals("no categories in it: said so, and nothing followed",
                "No followed categories in that page. Sign in, open Following ▶ Categories on Twitch or Following on Kick, then save the page again.",
                Categories.add(store, null, "<html><body>nothing</body></html>").text);
        assertFalse(Categories.add(store, Service.KICK, "  ").ok);
        assertTrue(store.categories().isEmpty());
    }

    /** A page's categories are followed in one go, and the summary says how many were new, already followed and not found. */
    @Test public void followingSaysWhatWasNewAndWhatWasnt() throws Exception {
        Outcome first = Categories.followed(store, T("Chess", "Music"), Collections.emptyList());
        assertTrue(first.ok);
        assertEquals("Followed 2 categories.", first.text);
        assertEquals(T("Chess", "Music"), store.categories());
        Outcome second = Categories.followed(store, T("chess", "Poker"), Arrays.asList("Zzz", "Qqq"));
        assertEquals("Followed 1 category (1 already followed). No category is called Zzz, Qqq.", second.text);
        assertEquals("the one already there keeps its spelling", T("Chess", "Music", "Poker"), store.categories());
        JSONArray parts = new JSONObject(second.json()).getJSONArray("parts");
        assertEquals(3, parts.length());
        assertEquals("Followed", parts.getJSONObject(0).getString("label"));
        assertEquals(1, parts.getJSONObject(0).getInt("count"));
        assertEquals("by its name: the page shows it under its service's box", "Poker", parts.getJSONObject(0).getJSONArray("names").getString(0));
        assertEquals("Kick's Chess is another category than Twitch's", "Followed 1 category.", Categories.followed(store, Arrays.asList(k("Chess")), Collections.emptyList()).text);
        assertEquals("Already followed", parts.getJSONObject(1).getString("label"));
        assertEquals("Not found", parts.getJSONObject(2).getString("label"));
        assertEquals(2, parts.getJSONObject(2).getInt("count"));
        Outcome none = Categories.followed(store, Collections.emptyList(), Arrays.asList("Zzz"));
        assertFalse(none.ok);
        assertEquals("No category is called Zzz.", none.text);
        assertEquals("1 category", Categories.count(1));
        assertEquals("0 categories", Categories.count(0));
        // The page's and the TV's Add categories go through the import's one door, which says whose the names are.
        assertTrue(Sources.main("Importer").contains("if (Categories.sourced(defaultService)) return Categories.add(new Store(Provider.app), Categories.service(defaultService), raw);"));
    }

    // ---------------- the store ----------------

    @Test public void followedCategoriesAreKeptOnceEach() throws Exception {
        assertEquals(2, store.followCategories(Arrays.asList(t("Chess"), " " + t("Music") + " ", t("chess"), "", null)));
        assertEquals(T("Chess", "Music"), new Store(app).categories());
        int writes = app.file("follows").writes;
        assertEquals("nothing new: nothing saved", 0, store.followCategories(T("MUSIC")));
        assertEquals(writes, app.file("follows").writes);
        assertTrue(follows(t("music")));
        assertFalse(follows(t("Poker")));
        assertFalse("another service's of that name isn't", follows(k("Music")));
        assertTrue(store.unfollowCategory(t("CHESS")));
        assertFalse("not followed any more", store.unfollowCategory(t("Chess")));
        assertEquals(T("Music"), new Store(app).categories());
        assertEquals(1, Store.nameAt(Arrays.asList("a", "Bee"), "BEE"));
        assertEquals(-1, Store.nameAt(Arrays.asList("a", "Bee"), "c"));
    }

    /** The pictures the services gave are kept for the categories followed, saved only when one is new, and go with an unfollow. */
    @Test public void picturesAreKeptForTheOnesFollowed() throws Exception {
        store.followCategories(T("Chess", "Music"));
        assertTrue(store.keepCategoryArt(Arrays.asList(new Category(Service.TWITCH, "chess", "https://x/chess.jpg"), new Category(Service.TWITCH, "Poker", "https://x/poker.jpg"),
                new Category(Service.TWITCH, "Music", ""), new Category(Service.KICK, "Chess", "https://k/chess.jpg"))));
        assertEquals("Twitch's Chess, the one followed: not Kick's", Collections.singletonMap("twitch|chess", "https://x/chess.jpg"), new Store(app).categoryArt());
        int writes = app.file("follows").writes;
        assertFalse("the same picture again: nothing saved", store.keepCategoryArt(Arrays.asList(new Category(Service.TWITCH, "Chess", "https://x/chess.jpg"))));
        assertEquals(writes, app.file("follows").writes);
        assertTrue("another picture is", store.keepCategoryArt(Arrays.asList(new Category(Service.TWITCH, "Chess", "https://x/chess2.jpg"))));
        List<Category> shown = Categories.pictured(store, T("Chess", "Music"));
        assertEquals("https://x/chess2.jpg", shown.get(0).image);
        assertEquals(Service.TWITCH, shown.get(0).service);
        assertEquals("Chess", shown.get(0).name);
        assertEquals("", shown.get(1).image);
        long at = 50_000_000L;
        assertEquals("only the one without a picture is looked up", T("Music"), Categories.toPicture(shown, at));
        assertTrue("and not at every draw", Categories.toPicture(shown, at + Categories.RETRY_MS - 1).isEmpty());
        assertEquals("one not found (the TV was offline) is looked for again later", T("Music"), Categories.toPicture(shown, at + Categories.RETRY_MS));
        assertTrue(Categories.toPicture(shown, at + Categories.RETRY_MS + 1).isEmpty());
        assertEquals("ten minutes", 600_000L, Categories.RETRY_MS);
        store.unfollowCategory(t("Chess"));
        assertTrue(new Store(app).categoryArt().isEmpty());
    }

    /** A category put in a group is followed too; unfollowed, the group remembers it without showing it. */
    @Test public void aGroupHoldsCategories() throws Exception {
        assertFalse("no such group: nothing changes, and nothing is followed for it", store.setCategoryInGroup("Evening", t("Chess"), true));
        assertTrue(store.categories().isEmpty());
        store.addGroup("Evening");
        assertTrue(store.setCategoryInGroup("evening", t("Chess"), true));
        assertFalse("in it already", store.setCategoryInGroup("Evening", t("chess"), true));
        assertEquals(T("Chess"), store.categories());
        Store.Group g = new Store(app).group("EVENING");
        assertEquals(T("Chess"), g.cats);
        assertEquals(T("Chess"), Store.shownCats(g, store.categories()));
        assertEquals("0 channels · 1 category", Store.holds(g, Collections.emptyList(), store.categories()));
        assertEquals("3 channels", Store.holds(3, 0));
        assertEquals("1 channel · 2 categories", Store.holds(1, 2));
        store.unfollowCategory(t("Chess"));
        g = new Store(app).group("Evening");
        assertEquals("remembered", T("Chess"), g.cats);
        assertTrue("but not shown", Store.shownCats(g, store.categories()).isEmpty());
        assertEquals("0 channels", Store.holds(g, Collections.emptyList(), store.categories()));
        store.followCategories(T("Chess"));
        assertEquals("followed again: back in its group", T("Chess"), Store.shownCats(g, store.categories()));
        assertTrue(store.setCategoryInGroup("Evening", t("Chess"), false));
        assertTrue(new Store(app).group("Evening").cats.isEmpty());
        assertTrue("taking it out doesn't unfollow it", follows(t("Chess")));
        assertNull(store.group("Nope"));
    }

    /** A category followed changes what Following, Search and Home show, and nothing the Schedule shows. */
    @Test public void aCategoryChangeIsNewsOnlyWhereCategoriesShow() throws Exception {
        store.addGroup("Evening");
        String all = Screens.follows(store), channels = Screens.channels(store);
        store.followCategories(T("Chess"));
        assertNotEquals(all, all = Screens.follows(store));
        store.setCategoryInGroup("Evening", t("Chess"), true);
        assertNotEquals(all, Screens.follows(store));
        assertEquals(channels, Screens.channels(store));
        assertTrue(Sources.method(Sources.main("GuideActivity"), "    private String readFrom() {").contains("Screens.channels(store)"));
        assertTrue(Sources.method(Sources.main("GroupsActivity"), "    private String shownFrom() {").contains("Screens.follows(store)"));
        // Following ▶ Categories and Search hear of a change made on the page.
        String settingsNow = Sources.main("SettingsActivity");
        assertTrue(Sources.method(settingsNow, "    public void savedChanged() {").contains("else if (CATEGORIES.equals(section)) categoriesNow();"));
        assertTrue(Sources.method(settingsNow, "    private void categoriesNow() {").contains("if (CATEGORIES.equals(section) && !store.categories().equals(categoriesShown)) build(false);"));
        assertTrue("a group ticked in a category's menu doesn't draw the list again or send it to its top", settingsNow.contains("() -> Ui.categorySheet(this, store, ref, this::categoriesNow))"));
        String search = Sources.main("SearchActivity");
        assertTrue(search.contains("public class SearchActivity extends Activity implements Screens.Told {"));
        ScreensTest.inOrder(Sources.method(search, "    public void savedChanged() {"), "if (now.equals(cats.mine)) return;", "cats.mine = now;", "categoryLabel();", "findCategories();");
        ScreensTest.inOrder(Sources.main("PhoneLink"), "if (Categories.sourced(source)) Screens.tell(a);", "else if (a instanceof MainActivity) a.recreate();");
    }

    /** The page: its Following tab lists the categories with their groups, and can unfollow one or put it in a group. */
    @Test public void thePageListsAndChangesThem() throws Exception {
        store.addGroup("Evening");
        store.followCategories(Arrays.asList(t("Chess"), k("Music")));
        store.setCategoryInGroup("Evening", k("Music"), true);
        JSONObject list = WebFollows.list();
        JSONArray cats = list.getJSONArray("categories");
        assertEquals(2, cats.length());
        assertEquals("Chess", cats.getJSONObject(0).getString("name"));
        assertEquals("whose it is: the page shows that service's icon", "TWITCH", cats.getJSONObject(0).getString("service"));
        assertEquals("what the page sends back to change it", t("Chess"), cats.getJSONObject(0).getString("ref"));
        assertEquals("KICK", cats.getJSONObject(1).getString("service"));
        assertEquals(0, cats.getJSONObject(0).getJSONArray("groups").length());
        assertEquals("Evening", cats.getJSONObject(1).getJSONArray("groups").getString(0));
        assertEquals("0 channels · 1 category", list.getJSONArray("groups").getJSONObject(0).getString("holds"));
        int[] told = {0};
        assertEquals("Added to \"Evening\"", WebFollows.edit(new JSONObject().put("action", "category_group").put("category", t("Chess")).put("group", "Evening").put("in", true).toString(), () -> told[0]++));
        assertEquals(1, told[0]);
        assertEquals(Arrays.asList(k("Music"), t("Chess")), new Store(app).group("Evening").cats);
        WebFollows.edit(new JSONObject().put("action", "category_group").put("category", t("Chess")).put("group", "Evening").put("in", false).toString(), () -> told[0]++);
        assertEquals(Arrays.asList(k("Music")), new Store(app).group("Evening").cats);
        assertEquals("That category isn't followed any more", WebFollows.edit(new JSONObject().put("action", "category_open").put("category", k("Gone")).toString(), () -> told[0]++));
        assertEquals("nothing changed by one that is gone", 2, told[0]);
        ScreensTest.inOrder(Sources.main("WebFollows"), "case \"category_open\"", "Store.nameAt(followed, ", "if (at < 0) return", "SearchActivity.browse(Provider.app, followed.get(at))", "return WebWords.f(\"Opening %s on the TV\", Category.name(followed.get(at)));", "case \"category_group\"");
        ScreensTest.inOrder(Sources.page(), "onTv({action:'category_open',category:this.dataset.c})", "Open on TV", "action:'category_group'", "action:'category_unfollow'");
        assertEquals("Unfollowed Music", WebFollows.edit(new JSONObject().put("action", "category_unfollow").put("category", k("Music")).toString(), () -> told[0]++));
        assertEquals(3, told[0]);
        assertEquals("That category isn't followed any more", WebFollows.edit(new JSONObject().put("action", "category_unfollow").put("category", k("Music")).toString(), () -> told[0]++));
        assertEquals("nothing changed: nobody told", 3, told[0]);
        assertEquals(T("Chess"), new Store(app).categories());
        String page = Sources.page();
        assertTrue(page.contains("<section class=tab id=t_addcategories><h1>Add categories</h1>"));
        assertTrue(page.contains("<div id=box_cat></div><div class=out id=catOut hidden></div></div>"));
        assertTrue(page.contains("<div id=fcats></div>"));
        assertTrue(page.contains("editF({action:'category_unfollow',category:this.dataset.c})"));
        assertEquals("12 channels", Store.holds(12, 0));
        assertEquals("1 channel · 1 category", Store.holds(1, 1));
        assertEquals("0 channels · 3 categories", Store.holds(0, 3));
    }

    // ---------------- finding them by name ----------------

    /** What a service finds for a name: the one of exactly that name first, each once (the one with a picture kept), a row's part at most. */
    @Test public void aServicesFoundCategoriesStartWithTheExactOne() throws Exception {
        List<Category> twitch = Arrays.asList(new Category(Service.TWITCH, "Chess Boxing", "t1"), new Category(Service.TWITCH, "Chess", ""),
                new Category(Service.TWITCH, "Chess Ultra", "t3"), new Category(Service.TWITCH, "chess", "t4"));
        List<Category> got = Browse.named("chess", twitch, 8);
        assertEquals(Arrays.asList("Chess", "Chess Boxing", "Chess Ultra"), Category.names(got));
        assertEquals("the picture comes from the listing that had one", "t4", got.get(0).image);
        assertEquals(Service.TWITCH, got.get(0).service);
        List<Category> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) many.add(new Category(Service.KICK, "Game " + i, ""));
        assertEquals(5, Browse.named("game", many, 5).size());
        // A row of eight on the screen, shared out: every service's are in sight, not the first one's alone.
        assertEquals(8, Browse.categoriesEach(1));
        assertEquals(4, Browse.categoriesEach(2));
        assertEquals("never fewer than three a service", 3, Browse.categoriesEach(3));
        assertEquals(8, Browse.categoriesEach(0));
        assertEquals(1, Category.at(got, t("CHESS BOXING")));
        assertEquals("another service's of that name isn't it", -1, Category.at(got, k("Chess Boxing")));
        assertEquals(-1, Category.at(got, t("Poker")));
    }

    /** A category as Rumble's Browse page has it (copied from the page, 2026-12-24). */
    private static String rumbleCategory(String address, String title, String picture) {
        return "<li class=\"category\">\n\t\t\t<a\n\t\t\t\tclass=\"category__link link\"\n\t\t\t\thref=\"/category/" + address + "\"\n\t\t\t>\n\t\t\t\t<img\n\t\t\t\t\tclass=\"category__image\"\n\t\t\t\t\tsrc=\"" + picture + "\"\n"
                + "\t\t\t\t\talt=\"\"\n\t\t\t\t\tonerror=\"this.onerror=null;this.src=&#34;data:image/svg+xml,%3Csvg width=&#39;500&#39; height=&#39;750&#39; xmlns=&#39;http://www.w3.org/2000/svg&#39;/%3E&#34;\"\n\t\t\t\t\tloading=\"lazy\"\n\t\t\t\t\taria-hidden=\"true\"\n\t\t\t\t>\n"
                + "\t\t\t\t<strong class=\"category__title truncate\">\n\t\t\t\t\t" + title + "\t\t\t\t</strong>\n\t\t\t\t<br>\n\t\t\t</a>\n\t\t\t\t\t\t\t<small class=\"category__views\">\n\t\t\t\t\t3.16K viewers\t\t\t\t</small>\n\t\t\t\t\t</li>\n";
    }

    /**
     * Owner, 2026-12-24: Rumble's categories had no pictures. They're read, with their pictures and address names,
     * from the one page where Rumble lists them all: asked for once, and any of them is found by name.
     */
    @Test public void rumblesCategoriesComeFromItsListWithTheirPictures() throws Exception {
        String cdn = "https://hugh.cdn.rumble.cloud/video/";
        StringBuilder page = new StringBuilder("<ol class=\"categories\">\n");
        page.append(rumbleCategory("news", "News", cdn + "z13/f/a/a/a/faaaa.aaa.3.jpeg"));
        page.append(rumbleCategory("gaming-news", "Gaming News", cdn + "z14/x/gn.jpeg"));
        page.append(rumbleCategory("entertainment", "Entertainment", cdn + "z13/p/a/a/a/paaaa.aaa.3.jpeg"));
        page.append(rumbleCategory("gaming", "Gaming", cdn + "z13/e/a/a/a/eaaaa.aaa.4.jpeg"));
        page.append(rumbleCategory("finance", "Finance &amp; Crypto", cdn + "z13/q/a/a/a/qaaaa.aaa.3.jpeg"));
        for (int i = 0; i < 14; i++) page.append(rumbleCategory("grand-game-" + i, "Grand Game " + i, cdn + "g" + i + ".jpeg"));
        page.append("</ol>");
        List<String[]> all = RumbleProvider.categoriesIn(page.toString());
        assertEquals(19, all.size());
        assertArrayEquals(new String[]{"Entertainment", "entertainment", cdn + "z13/p/a/a/a/paaaa.aaa.3.jpeg"}, all.get(2));
        assertArrayEquals("the name as it reads, not as the page writes it", new String[]{"Finance & Crypto", "finance", cdn + "z13/q/a/a/a/qaaaa.aaa.3.jpeg"}, all.get(4));
        assertTrue(RumbleProvider.categoriesIn("<html>Just a moment…</html>").isEmpty());

        RumbleProvider rumble = new RumbleProvider();
        List<String> asked = new ArrayList<>();
        String live = "<script type=\"application/json\">{\"items\":[{\"live\":true,\"title\":\"Markets\",\"watching_now\":7,\"permalink_id\":\"v1\",\"by\":{\"relative_url\":\"/c/Ledger\",\"name\":\"Ledger\"}}]}</script>";
        rumble.pages = path -> {
            asked.add(path);
            if (path.equals("browse")) return page.toString();
            if (path.equals("category/finance")) return live;
            throw new Http.HttpError(404, "");
        };
        // Who's live in one whose address isn't its name: found where the list has it, and from then on asked for there at once.
        List<Channel> in = rumble.liveInCategory("Finance & Crypto");
        assertEquals(Arrays.asList("category/finance-crypto", "browse", "category/finance"), asked);
        assertEquals(1, in.size());
        assertEquals("Ledger", in.get(0).name);
        asked.clear();
        assertEquals(1, rumble.liveInCategory("finance & crypto").size());
        assertEquals("the list is kept: its address is known", Arrays.asList("category/finance"), asked);
        asked.clear();
        assertTrue("Rumble has none called that", rumble.liveInCategory("Nonesuch").isEmpty());
        assertEquals("and the list isn't fetched again to say so", Arrays.asList("category/nonesuch"), asked);
        asked.clear();
        // Found by name: the one called exactly that first, then in the page's order (the most watched); each with its picture.
        List<Category> found = rumble.searchCategories(" GAMING ");
        assertEquals(Arrays.asList(Category.ref(Service.RUMBLE, "Gaming"), Category.ref(Service.RUMBLE, "Gaming News")), Category.refs(found));
        assertEquals(cdn + "z13/e/a/a/a/eaaaa.aaa.4.jpeg", found.get(0).image);
        assertEquals("a row of them, not every one", TwitchProvider.CATEGORIES, rumble.searchCategories("grand game").size());
        assertTrue(rumble.searchCategories("chess").isEmpty());
        assertTrue(rumble.searchCategories("  ").isEmpty());
        assertTrue("the page was asked for once", asked.isEmpty());
        // In Search's row, as Kick's and Twitch's are; YouTube only searches words: no categories of its own.
        List<Category> row = Browse.categoriesNamed(" enter ", Arrays.asList(new YouTubeProvider(), rumble));
        assertEquals(Arrays.asList(Category.ref(Service.RUMBLE, "Entertainment")), Category.refs(row));
        assertEquals("with its picture", cdn + "z13/p/a/a/a/paaaa.aaa.3.jpeg", row.get(0).image);
        // A service that doesn't answer has none, and nothing is kept of it: the next search asks again.
        RumbleProvider down = new RumbleProvider();
        int[] tries = {0};
        down.pages = path -> {
            tries[0]++;
            throw new java.io.IOException("offline");
        };
        assertTrue(Browse.categoriesNamed("gaming", Arrays.asList(down)).isEmpty());
        assertTrue(Browse.categoriesNamed("gaming", Arrays.asList(down)).isEmpty());
        assertEquals(2, tries[0]);
        // One rule says which services have categories, and every one of those searches them.
        assertEquals("no second rule for who searches", 0, Sources.count(Sources.main("Service") + Sources.main("Browse"), "findsCategories"));
        for (Service s : new Service[]{Service.KICK, Service.RUMBLE, Service.TWITCH})
            assertEquals(s.label, 1, Sources.count(Sources.main(s.label + "Provider"), "    List<Category> searchCategories(String q) throws IOException {"));
    }

    /** The row of found categories is a service's after the other's, each one's own; a service whose categories can't be followed has none in it. */
    @Test public void foundCategoriesAreSeparatedByService() throws Exception {
        // Nothing typed: nothing is asked. YouTube only searches words: no categories of its own, and it isn't asked.
        assertTrue(Browse.categoriesNamed("  ", Arrays.asList(new RumbleProvider())).isEmpty());
        assertTrue(Browse.categoriesNamed("gaming", Arrays.asList(new YouTubeProvider(), new BitChuteProvider())).isEmpty());
        String src = Sources.method(Sources.main("Browse"), "    static List<Category> categoriesNamed(String q, List<Provider> providers) {");
        ScreensTest.inOrder(src, "if (p.service().hasCategories()) asked.add(p);", "List<List<Category>> searched = searched(asked, q);",
                "if (!found.isEmpty()) lists.add(found);", "int each = categoriesEach(lists.size());",
                "for (List<Category> found : lists) out.addAll(named(words, found, each));");
        assertTrue(Service.TWITCH.hasCategories() && Service.KICK.hasCategories() && Service.RUMBLE.hasCategories());
        for (Service s : new Service[]{Service.YOUTUBE, Service.ODYSEE, Service.BITCHUTE, Service.VAUGHN}) assertFalse(s.name(), s.hasCategories());
        // Search: a tile is its service's category: choosing it lists that service's streams, and the star follows that one.
        String search = Sources.main("SearchActivity");
        ScreensTest.inOrder(Sources.method(search, "    private void browseCategory(String ref) {"), "boolean moved = toService(Category.service(ref));", "cats.forService(Browse.categoryService(filter));",
                "if (!cats.choose(Category.name(ref)) && !moved && q.isEmpty()) {");
        ScreensTest.inOrder(search, "String c = cats.ref(cats.selected);", "if (!store.unfollowCategory(c)) {", "store.followCategories(java.util.Collections.singletonList(c));",
                "store.keepCategoryArt(java.util.Collections.singletonList(Category.of(c, art)));");
        ScreensTest.inOrder(Sources.method(search, "    private void categoryLabel() {"), "String ref = cats.ref(cats.selected);", "boolean followable = query().isEmpty() && ref != null;", "boolean followed = Store.nameAt(cats.mine, ref) >= 0;");
        ScreensTest.inOrder(Sources.method(search, "    protected void onCreate(Bundle b) {"), "toService(Category.service(cat));", "cats.forService(Browse.categoryService(filter));", "cats.choose(Category.name(cat));");
        // The pop-up's rows: each with its service's icon, and choosing one goes to that service.
        String multi = Sources.main("MultiView");
        assertTrue(multi.contains("return new Sheet.Row(Category.name(ref), categoryValue(counts), choose, true).iconFirst(Category.service(ref));"));
        ScreensTest.inOrder(multi, "final java.util.function.Consumer<String> enterCategory = ref -> {", "if (Browse.categoryService(filterRef[0]) != its) {", "filterRef[0] = its;", "loadCats.run();", "at.cats.choose(Category.name(ref));",
                "rows.add(categoryRow(ref, () -> enterCategory.accept(ref)));");
    }

    /** A tile carries its service's icon beside its name (as a channel's tile does); a followed category's rows show whose it is. */
    @Test public void aCategorysTileAndRowsSayWhoseItIs() throws Exception {
        String ui = Sources.main("Ui");
        ScreensTest.inOrder(Sources.method(ui, "    static LinearLayout categoryCard(Context c, ImageLoader images, Category cat, CategoryLive.Counts n) {"), "LinearLayout card = pictureCard(c, pic, cat.service, cat.name, false, categoryCounts(n));", "categoryPicture(card, images, cat.image);", "return card;");
        // The icon a channel's tile has, in the same place and built by the same piece.
        assertTrue(Sources.method(ui, "    static LinearLayout channelCard(Context c, ImageLoader images, Channel ch, String status, Store store) {").contains("pictureCard(c, avatarView(c, images, ch.name, ch.avatar, 80, ch.live), ch.service, ch.name, ch.live, status)"));
        assertTrue(Sources.method(ui, "    private static LinearLayout pictureCard(Context c, View picture, Service service, String name, boolean live, String status) {").contains("card.addView(tileLine(c, service, n), lp);"));
        assertEquals("written once", 1, Sources.count(ui, "ServiceIcons.badge(c, s, TILE_ICON_DP, false)"));
        assertTrue("its counts are still the tile's last line", Sources.method(ui, "    static void categoryCounts(View card, CategoryLive.Counts n) {").contains("getChildAt(((ViewGroup) card).getChildCount() - 1)"));
        assertTrue(ui.contains("return categoryTick(store, followed, category, g, Category.name(category), onChange).badge(Category.service(category), false);"));
        assertTrue(ui.contains("Sheet.show(a, Categories.label(name), rows -> {"));
        String settings = Sources.main("SettingsActivity");
        assertTrue(settings.contains("badged(row(Ui.rawText(this, Category.name(ref), 17, Ui.TEXT, true), null, \"›\", () -> Ui.categorySheet(this, store, ref, this::categoriesNow)), Category.service(ref));"));
        assertEquals("the badge in front of a row is built once", 1, Sources.count(settings, "ServiceIcons.badge(this, s, 22, false)"));
        // Add categories and Add channels: one row, with a dropdown of the services (owner, 2026-12-29), on the TV and on the page.
        assertTrue(Sources.method(settings, "    private void addCategories() {").contains("addByName(Categories.services(), true);"));
        ScreensTest.inOrder(Sources.method(settings, "    private void addByName(List<Service> services, boolean categories) {"), "Service service = store.addService(services);",
                "serviceBox(services, service, store::setAddService, key, addHint(service, categories), setup ? \"Set up Twitch\" : \"Add\", setup, field -> {", "section = TWITCH;",
                "Importer.run(names, addSource(service, categories));", "if (!done.ok) return;", ".trim().equals(names)) return;", "drafts.done(key);", "box.setText(\"\");");
        String page = Sources.main("WebPage");
        assertTrue(page.contains("function isCats(svc){return svc.indexOf('categories')==0}"));
    }

    /** Twitch's and Kick's search answers: names, the picture at a tile's size, Kick's most watched first without its deleted ones. */
    @Test public void theServicesAnswersAreRead() throws Exception {
        JSONArray helix = new JSONArray()
                .put(new JSONObject().put("id", "1").put("name", "Star Garden").put("box_art_url", "https://static.example/ttv-boxart/1-52x72.jpg"))
                .put(new JSONObject().put("id", "2").put("name", "").put("box_art_url", "x"))
                .put(new JSONObject().put("id", "3").put("name", "Sky Atlas").put("box_art_url", "https://static.example/ttv-boxart/3-{width}x{height}.jpg"));
        List<Category> t = TwitchProvider.categories(helix);
        assertEquals(Arrays.asList("Star Garden", "Sky Atlas"), Category.names(t));
        assertEquals(Service.TWITCH, t.get(0).service);
        assertEquals("https://static.example/ttv-boxart/1-198x264.jpg", t.get(0).image);
        assertEquals("https://static.example/ttv-boxart/3-198x264.jpg", t.get(1).image);
        assertTrue(TwitchProvider.categories(null).isEmpty());

        JSONObject banner = new JSONObject().put("src", "https://files.example/big.webp")
                .put("srcset", "https://files.example/b_285_380.webp 285w, https://files.example/b_238_317.webp 238w, https://files.example/b_199_265.webp 199w");
        JSONObject answer = new JSONObject().put("categories", new JSONArray()
                .put(new JSONObject().put("name", "Pond Life").put("slug", "pond-life").put("viewers", 10).put("banner", banner))
                .put(new JSONObject().put("name", "Gone Game").put("slug", "gone").put("viewers", 900).put("deleted_at", "2026-01-01"))
                .put(new JSONObject().put("name", "Sky Atlas").put("slug", "sky-atlas").put("viewers", 500).put("banner", new JSONObject().put("src", "https://files.example/only.webp"))));
        List<String[]> k = KickProvider.categoriesIn(answer);
        assertEquals(2, k.size());
        assertEquals(Arrays.asList("Sky Atlas", "sky-atlas", "https://files.example/only.webp"), Arrays.asList(k.get(0)));
        assertEquals("the smallest of the sizes Kick lists", Arrays.asList("Pond Life", "pond-life", "https://files.example/b_199_265.webp"), Arrays.asList(k.get(1)));
        assertEquals("", KickProvider.banner(new JSONObject()));
        // One search answer serves the channels and the categories of what was typed.
        String kick = Sources.main("KickProvider");
        assertEquals(1, Sources.count(kick, "/api/search?searched_word="));
        String twitchSrc = Sources.main("TwitchProvider");
        assertTrue(twitchSrc.contains("() -> categories(categoriesFound(words, CATEGORIES))));"));
        assertEquals("Twitch's category search is written once", 1, Sources.count(twitchSrc, "search/categories?first="));
    }

    /** The category menu: yours first (the service chosen's), then the service's; the star follows the service chosen's category. */
    @Test public void theMenuListsYoursFirst() throws Exception {
        Browse.Cats cats = new Browse.Cats();
        cats.forService(null);
        cats.mine = Arrays.asList(t("Star Garden"), k("Music"), t("Music"));
        List<String> choices = cats.choices();
        assertEquals("by name", "Star Garden", choices.get(0));
        assertEquals("Music", choices.get(1));
        assertEquals("two services' Music, and the one listed: there once", 1, Collections.frequency(choices, "Music"));
        assertEquals(Arrays.asList(t("Star Garden")), cats.mineNamed(" star "));
        assertEquals("all services: all of yours", cats.mine, cats.mineNamed(""));
        assertTrue("a service's name isn't a category's", cats.mineNamed("twitch").isEmpty());
        assertNull("all services: nothing for the star to follow", cats.ref("Star Garden"));
        assertTrue(cats.choose("Sky Atlas"));
        assertEquals("Sky Atlas", cats.selected);
        assertFalse("the one already picked stays picked", cats.choose("sky atlas"));
        assertEquals("Sky Atlas", cats.selected);
        cats.forService(Service.RUMBLE);
        assertFalse("Twitch's isn't Rumble's", cats.offers(t("Star Garden")));
        assertTrue(cats.offers(Category.ref(Service.RUMBLE, "Gaming")));
        assertTrue(cats.mineNamed("").isEmpty());
        assertEquals(Category.ref(Service.RUMBLE, "Music"), cats.ref("Music"));
        cats.forService(Service.KICK);
        assertEquals("Kick's own", Arrays.asList(k("Music")), cats.mineNamed(""));
        assertEquals(k("Sky Atlas"), cats.ref("Sky Atlas"));
        assertNull(cats.ref(null));
        cats.forService(Service.YOUTUBE);
        assertNull("YouTube's categories are searches: not followed", cats.ref("Music"));
        assertEquals("✓ Following category", Browse.followCategoryLabel(true));
        assertEquals("Follow category", Browse.followCategoryLabel(false));
    }

    /** In a group's list of categories: yours with nothing typed; with a name, yours like it, then what was found. */
    @Test public void aGroupsCategoryListStartsWithYours() throws Exception {
        List<String> mine = T("Chess", "Music");
        assertEquals(mine, Ui.groupCategoryChoices(mine, "  ", T("Poker")));
        assertEquals("another service's Chess is another category", Arrays.asList(t("Chess"), k("Chess"), t("Chess Boxing")),
                Ui.groupCategoryChoices(mine, "che", Arrays.asList(t("chess"), k("Chess"), t("Chess Boxing"))));
        assertTrue("a service's name isn't a category's", Ui.groupCategoryChoices(mine, "twitch", Collections.emptyList()).isEmpty());
    }

    // ---------------- who's live in them ----------------

    /** A tile's counts: everyone the services listed, nobody twice; a plus when a service had a full page (it has more). */
    @Test public void aTileCountsWhoIsLiveAndWatching() throws Exception {
        List<Channel> kick = Arrays.asList(live(Service.KICK, "a", 100), live(Service.KICK, "b", 50));
        List<Channel> twitch = Arrays.asList(live(Service.TWITCH, "a", 1150), live(Service.TWITCH, "c", -5));
        CategoryLive.Counts n = CategoryLive.counts(Arrays.asList(kick, null, twitch, kick));
        assertEquals("a on Kick and a on Twitch are two; Kick's list twice is one", 4, n.channels);
        assertEquals("a count below nothing counts as none", 1300, n.viewers);
        assertFalse(n.more);
        assertEquals("both, on one line (owner, 2026-12-24)", "4 live · 1.3K watching", Ui.categoryCounts(n));
        List<Channel> page = new ArrayList<>();
        assertEquals(20, Provider.PAGE);
        for (int i = 0; i < 20; i++) page.add(live(Service.TWITCH, "s" + i, 10));
        CategoryLive.Counts full = CategoryLive.counts(Collections.singletonList(page));
        assertTrue(full.more);
        assertEquals("20+ live · 200+ watching", Ui.categoryCounts(full));
        page.remove(0);
        assertFalse("one short of a page: that's all of them", CategoryLive.counts(Collections.singletonList(page)).more);
        assertEquals("Nobody live", Ui.categoryCounts(CategoryLive.counts(Collections.singletonList(new ArrayList<>()))));
        assertEquals("not known yet: nothing said", "", Ui.categoryCounts((CategoryLive.Counts) null));
    }

    /** A category whose service didn't answer isn't "nobody live": its counts are unknown, or the ones known before. It isn't asked again until it's due. */
    @Test public void aCategoryThatCouldNotBeAskedIsNotEmpty() throws Exception {
        android.content.Context appBefore = Provider.app;
        java.util.Map<Service, Provider> before = new java.util.EnumMap<>(Provider.all);
        Provider.app = new FakePrefs.App();
        int[] asked = {0};
        try {
            Provider.all.clear();
            Provider.all.put(Service.KICK, new KickProvider() {
                @Override List<Channel> liveInCategory(String category) throws java.io.IOException {
                    asked[0]++;
                    if (category.equals("No Answer")) throw new Http.HttpError(503, "");
                    if (category.equals("Stopped")) throw new java.io.InterruptedIOException("cancelled");
                    return category.equals("Quiet") ? new ArrayList<>() : Arrays.asList(live(Service.KICK, "a", 70));
                }
            });
            assertNull(CategoryLive.countsNow(k("No Answer")));
            assertNull("and it isn't asked again right away", CategoryLive.countsNow(k("No Answer")));
            assertEquals(1, asked[0]);
            assertNull(CategoryLive.known(k("No Answer")));
            // A search for other words stops the one before it: that isn't the service failing, so it's asked the next time.
            assertNull(CategoryLive.countsNow(k("Stopped")));
            assertNull(CategoryLive.countsNow(k("Stopped")));
            assertEquals("asked both times", 3, asked[0]);
            assertTrue(CategoryLive.stopped(new java.io.InterruptedIOException("cancelled")));
            assertFalse("a slow service is a failure", CategoryLive.stopped(new java.net.SocketTimeoutException()));
            assertFalse(CategoryLive.stopped(new Http.HttpError(503, "")));
            assertEquals("it answered: nobody is live", 0, CategoryLive.countsNow(k("Quiet")).channels);
            CategoryLive.Counts busy = CategoryLive.countsNow(k("Busy"));
            assertEquals(70, busy.viewers);
            assertSame("no answer this time: what was known stays", busy, CategoryLive.after(new ArrayList<>(), busy));
        } finally {
            Provider.all.clear();
            Provider.all.putAll(before);
            Provider.app = appBefore;
        }
        assertTrue("the same when the asking itself went wrong", Sources.method(Sources.main("CategoryLive"), "    private static void turn(String category, String key) {")
                .contains("new Listed(had == null ? null : had.counts, System.currentTimeMillis())"));
    }

    /**
     * A group's categories are among its channels: on Home, in the pop-up and on the Groups screen each is one tile
     * or row that lists who's live in it (owner, 2026-12-24: "only show that category and not all the streamers in
     * that category"), in the group's order with them, one service's when filtered.
     */
    @Test public void aGroupsCategoriesAreOneTileOrRowAmongItsChannels() throws Exception {
        // The Groups screen: its list is the group's rows, the categories' among the channels' (GroupSortTest has the order).
        String groupsSrc = Sources.main("GroupsActivity");
        ScreensTest.inOrder(Sources.method(groupsSrc, "    private void select(String name, boolean focusBar) {"), "full = ordered();", "List<Category> its = Categories.pictured(store, Store.shownCats(group, store.categories()));",
                "rowsNow = GroupSort.withCategories(store, full, refs, group.sort, MainActivity.groupVideos, ref -> CategoryLive.counts(ref, asked, catsIn));",
                "for (Channel c : rowsNow) if (!groupServices.contains(c.service)) groupServices.add(c.service);",
                "int rows = updateChannels(channels, filterService(rowsNow, serviceFilter));", "showInfoAt(list.getSelectedItemPosition());",
                "boolean showEmpty = group != null && channels.isEmpty();", "actions(focusBar, full, GroupSort.channels(channels));");
        ScreensTest.inOrder(groupsSrc, "String cat = GroupSort.category(c);", "row.bind(drawn(c), String.valueOf(i + 1), c.name, categoryLine(cat), c.live, color(c));");
        ScreensTest.inOrder(groupsSrc, "String cat = GroupSort.category(channels.get(position));", "if (cat != null) SearchActivity.browse(this, cat);", "else openStream(channels.get(position));",
                "if (cat != null) Ui.categorySheet(this, store, cat, () -> reload(false));", "else channelMenu(position);");
        assertTrue("the row says what the pop-up's does", groupsSrc.contains("return MultiView.categoryValue(CategoryLive.known(ref));"));
        // What's played together, picked at random and counted is the channels alone.
        assertTrue(groupsSrc.contains("String nextCount = Store.holds(shown.size(), channels.size() - shown.size());"));
        assertEquals(2, Sources.count(groupsSrc, "GroupSort.channels(channels))"));
        // The channels are sorted on their own first (owner, 2026-12-24: "the sorting doesn't work properly when you have a
        // category in a group"): nobody from a category is added among them, here or on Home.
        String orderedSrc = Sources.method(groupsSrc, "    private List<Channel> ordered() {");
        ScreensTest.inOrder(orderedSrc, "List<Channel> list = members(group, followed);", "GroupSort.order(store, list, group.sort, MainActivity.groupVideos);", "return list;");
        assertFalse(orderedSrc.contains("addAll("));
        // Who is live in a category isn't kept any more, only how many: nothing lists them but Search, which asks itself.
        assertEquals(0, Sources.count(Sources.main("CategoryLive"), "List<Channel> channels"));
        String home = Sources.method(Sources.main("MainActivity"), "    private void fillGroups(List<Store.Followed> allFollowed) {");
        // Home: the group's categories as tiles among its channels' ones, with the Categories row's OK and Hold OK,
        // counted for the service pills and filtered by them; each is counted once a drawing.
        ScreensTest.inOrder(home, "List<String> followedCats = store.categories();", "List<String> inGroups = groupCategories(groups, followedCats);",
                "List<Category> cats = Categories.pictured(store, Store.shownCats(g, followedCats));", "for (Category c : cats) counts.merge(c.service, 1, Integer::sum);",
                "if (members.isEmpty() && cats.isEmpty()) continue;", "cats.removeIf(c -> c.service != sel);", "GroupSort.order(store, members, g.sort, groupVideos);",
                "for (Category c : cats) counted.put(c.ref(), CategoryLive.counts(c.ref(), inGroups, groupsAgain));",
                "List<Channel> rowOf = GroupSort.withCategories(store, members, Category.refs(cats), g.sort, groupVideos, counted::get);", "for (GroupCard card : GroupCard.row(rowOf, groupVideos, g.sort, total, per)) {",
                "if (cat != null) tiles.add(categoryTileOf(cats.get(Category.at(cats, cat)), counted.get(cat)));",
                "else tiles.add(channelTileOf(c, channelStatus(c), null));", "List<Integer> changed = drawn.changed(section, head, looks(tiles));");
        assertFalse("nobody from a category among the group's own tiles", home.contains("liveIn("));
        String mainSrc = Sources.main("MainActivity");
        // One tile for a category wherever it's shown (owner, 2026-12-24: "update the tiles for categories to all be the
        // same size and to also all show the number of live streams and the number of people watching", "the same size
        // as the channel tiles", "Don't do a circle"): a channel tile's size, built on the piece that builds theirs.
        ScreensTest.inOrder(Sources.method(mainSrc, "    private Tile categoryTileOf(Category c, CategoryLive.Counts counts) {"),
                "return new Tile(java.util.Arrays.<Object>asList(\"cat:\" + c.ref(), c.image, Ui.categoryCounts(counts)),",
                "() -> CategoryRow.tile(this, images, c, openCategory, categoryMenu), Ui.CHANNEL_W);");
        String uiSrc = Sources.main("Ui");
        ScreensTest.inOrder(Sources.method(uiSrc, "    static LinearLayout categoryCard(Context c, ImageLoader images, Category cat, CategoryLive.Counts n) {"), "FrameLayout pic = tileFrame(c);",
                "pic.setLayoutParams(new LinearLayout.LayoutParams(dp(c, CATEGORY_PIC_W), dp(c, CATEGORY_PIC_H)));", "LinearLayout card = pictureCard(c, pic, cat.service, cat.name, false, categoryCounts(n));",
                "card.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 12));",
                // one line, scrolling by when it doesn't fit: three times at most, as a long title does
                "scrollWhenFocused((TextView) card.getChildAt(card.getChildCount() - 1));");
        assertEquals(3, Ui.SCROLL_TIMES);
        assertTrue(Sources.method(uiSrc, "    static void scrollWhenFocused(TextView t) {").contains("t.setMarqueeRepeatLimit(SCROLL_TIMES);"));
        assertEquals("its picture reaches the tile's edges, left and right", Ui.CHANNEL_W - 16, Ui.CATEGORY_PIC_W);
        // As tall as a channel's tile: its picture and the space over it are what a round one (80) and its space (14) take.
        ScreensTest.inOrder(Sources.method(uiSrc, "    private static LinearLayout pictureCard(Context c, View picture, Service service, String name, boolean live, String status) {"), "card.setPadding(dp(c, 8), dp(c, 14), dp(c, 8), dp(c, 12));", "card.addView(picture);");
        assertTrue(uiSrc.contains("pictureCard(c, avatarView(c, images, ch.name, ch.avatar, 80, ch.live), ch.service, ch.name, ch.live, status)"));
        assertEquals(14 + 80, 8 + Ui.CATEGORY_PIC_H);
        assertTrue("every tile in a row is that wide", Sources.main("CategoryRow").contains("new LinearLayout.LayoutParams(Ui.dp(a, Ui.CHANNEL_W), ViewGroup.LayoutParams.WRAP_CONTENT);"));
        assertEquals("20+ live · 4.0K+ watching", Ui.categoryCounts(new CategoryLive.Counts(20, 4000, true)));
        assertEquals("one line", -1, Ui.categoryCounts(new CategoryLive.Counts(3, 12, false)).indexOf('\n'));
        assertEquals("Nobody live", Ui.categoryCounts(new CategoryLive.Counts(0, 0, false)));
        assertEquals("a row says both too", "Category · 3 live · 12 watching", MultiView.categoryValue(new CategoryLive.Counts(3, 12, false)));
        assertTrue(mainSrc.contains("catTiles = new CategoryRow(this, catsRow, images, openCategory, categoryMenu);"));
        assertEquals("a category's tile is built in one place", 1, Sources.count(Sources.main("CategoryRow") + mainSrc + Sources.main("SearchActivity"), "Ui.categoryCard("));
        ScreensTest.inOrder(Sources.method(Sources.main("CategoryRow"), "    boolean show(List<Category> found, Runnable lost) {"), "LinearLayout card = tile(a, images, c, press, hold);", "row.addView(card, lp);");
        assertTrue(Sources.main("CategoryRow").contains("return pressed(Ui.categoryCard(a, images, c, CategoryLive.known(c.ref())), c.ref(), press, hold);"));
        String main = Sources.main("MainActivity");
        ScreensTest.inOrder(main, "if (stopped) groupsDue = true;", "else if (!isFinishing() && !isDestroyed()) fillGroups(Ui.shownFollowed(store));");
        ScreensTest.inOrder(Sources.method(main, "    protected void onStart() {"), "stopped = false;", "if (groupsDue) {", "groupsDue = false;", "fillGroups(Ui.shownFollowed(store));");
        assertEquals("nowhere", 0, Sources.count(String.join("", Sources.main("MainActivity"), Sources.main("GroupsActivity"), Sources.main("MultiView"), Sources.main("CategoryLive")), "liveIn("));
        // The pop-up (owner, 2026-12-24: "only show one entry for the category and allow the person to enter the category
        // to select a stream"): a row for each of the group's categories, with how many watch; entered as a found one is.
        ScreensTest.inOrder(Sources.main("MultiView"), "if (g != null && q.isEmpty() && kind.live() && cat == null) {", "for (String ref : CategoryLive.first(Store.shownCats(g, at.cats.mine))) if (at.cats.offers(ref)) itsCats.add(ref);",
                "itsCats, ref -> categoryRow(ref, CategoryLive.counts(ref, groupCats[0]), () -> enterCategory.accept(ref)), onPickLive, onPickVideo);");
        // They're rows among the group's channels, in its order, before any past stream.
        ScreensTest.inOrder(Sources.method(Sources.main("MultiView"), "    private static int followedRows("), "GroupSort.order(store, live, group.sort, MainActivity.groupVideos);",
                "live = GroupSort.withCategories(store, live, groupCats, group.sort, MainActivity.groupVideos, CategoryLive::known);", "if (f != null && c.service != f) continue;",
                "String ref = GroupSort.category(c);", "rows.add(categoryRow.apply(ref));", "if (past == null || cat != null || !kind.past()) return shown;");
        assertEquals("one way in, for a found category, one of yours and a group's", 2, Sources.count(Sources.main("MultiView"), "() -> enterCategory.accept(ref)"));
    }

    /** One list per category, shared: asked one at a time, once however many ask, and not when nobody waits any more. */
    @Test public void categoryListsAreSharedAndAskedOnce() throws Exception {
        String src = Sources.main("CategoryLive");
        assertTrue(src.contains("private static final Recent<Listed> SEEN = new Recent<>(KEPT);"));
        assertTrue("one at a time, on the app's own kind of background thread", src.contains("ONE = Workers.make(1, \"category-live\", Integer.MAX_VALUE, 30);"));
        String ask = Sources.method(src, "    private static void ask(String category, String key, Runnable changed) {");
        ScreensTest.inOrder(ask, "if (waiting != null) { // already on its way", "if (changed != null && !waiting.contains(changed)) waiting.add(changed);", "return;",
                "ASKING.put(key, waiting);", "ONE.execute(() -> turn(category, key));");
        ScreensTest.inOrder(Sources.method(src, "    private static void turn(String category, String key) {"),
                "if (waiting != null && waiting.isEmpty()) { // nobody waits for it any more", "ASKING.remove(key);", "return;",
                "try {", "got = list(category, had);", "} finally {", "SEEN.put(key, got != null ? got : new Listed(", "tell = ASKING.remove(key);", "App.MAIN.post(r);");
        assertTrue("kept as long as who's live is", Sources.method(src, "    private static Listed listed(String category, Runnable changed) {")
                .contains("if (LiveState.due(had == null ? 0 : had.at, System.currentTimeMillis(), LiveState.freshMs())) ask(category, key, changed);"));
        assertEquals("whatever its capitals or the room around it", CategoryLive.key(" " + t("Chess") + " "), CategoryLive.key(t("chess")));
        assertTrue("the language is part of what was asked", CategoryLive.key(t("Chess")).endsWith("|" + Provider.language()));
        assertNotEquals("each service's is its own list", CategoryLive.key(t("Chess")), CategoryLive.key(k("Chess")));
        assertEquals("never asked about: due, once each", Arrays.asList("Never Asked A", "Never Asked B"),
                CategoryLive.due(Arrays.asList("Never Asked A", "Never Asked B", "never asked a"), false, 1_000_000L, 60_000L));
        // The tiles: one row for Search and Home, drawn only when its categories change, counts set in place.
        String row = Sources.main("CategoryRow");
        ScreensTest.inOrder(Sources.method(row, "    boolean show(List<Category> found, Runnable lost) {"), "if (looks.equals(shown)) {", "return false;",
                // a picture that came in for the same tiles: only its tile is set
                "Category.refs(found).equals(refs())) {", "if (!looks.get(i).equals(shown.get(i))) Ui.categoryPicture(row.getChildAt(i), images, found.get(i).image);", "return false;",
                "row.removeAllViews();", "CategoryLive.forget(countsIn);", "count();");
        assertTrue("the picture is set in one place", Sources.method(Sources.main("Ui"), "    static LinearLayout categoryCard(Context c, ImageLoader images, Category cat, CategoryLive.Counts n) {").contains("categoryPicture(card, images, cat.image);"));
        assertTrue(Sources.method(Sources.main("Ui"), "    static void categoryCounts(View card, CategoryLive.Counts n) {").contains("setText((TextView)"));
        assertEquals("a service's tile isn't another's of that name", Arrays.asList(t("a") + "\nx", k("a") + "\n"),
                CategoryRow.looks(Arrays.asList(new Category(Service.TWITCH, "a", "x"), new Category(Service.KICK, "a", null))));
        for (String screen : new String[]{"SearchActivity", "MainActivity"}) {
            assertEquals(screen, 1, Sources.count(Sources.main(screen), "catTiles = new CategoryRow(this, "));
            assertTrue(screen, Sources.method(Sources.main(screen), "    protected void onDestroy() {").contains("catTiles.close();"));
            assertTrue(screen + ": behind another screen nothing is asked or drawn", Sources.method(Sources.main(screen), "    protected void onStop() {").contains("catTiles.close();"));
            assertEquals(screen + ": the pictures still missing are looked up by the one shared piece", 1, Sources.count(Sources.main(screen), "CategoryRow.pictures(store, own, io, main, () -> {"));
            assertEquals(screen, 0, Sources.count(Sources.main(screen), "Categories.toPicture("));
        }
    }

    /** The check of who's live asks about Home's categories too, and its pill says how many. */
    @Test public void theLiveCheckCountsCategories() throws Exception {
        assertEquals("38 of 207 channels · 2 of 3 categories", LiveState.count(new int[]{38, 207}, 2, 3));
        assertEquals("none asked about: the channels alone", "38 of 207 channels", LiveState.count(new int[]{38, 207}, 0, 0));
        assertEquals("nobody followed: the categories alone", "1 of 3 categories", LiveState.count(null, 1, 3));
        assertNull(LiveState.count(null, 0, 0));
        Store.Group a = new Store.Group(), b = new Store.Group();
        a.cats.addAll(Arrays.asList("Chess", "Unfollowed"));
        b.cats.addAll(Arrays.asList("chess", "Music"));
        List<String> followed = Arrays.asList("Poker", "Chess", "Music");
        assertEquals("the groups' ones that are followed, once each", Arrays.asList("Chess", "Music"), MainActivity.homeCategories(Arrays.asList(a, b), followed, false, true));
        assertEquals("with the Categories row on: every one followed", followed, MainActivity.homeCategories(Arrays.asList(a, b), followed, true, true));
        assertTrue("neither shown: nothing is asked", MainActivity.homeCategories(Arrays.asList(a, b), followed, false, false).isEmpty());
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) many.add("Game " + i);
        assertEquals(CategoryLive.MOST, MainActivity.homeCategories(Collections.emptyList(), many, true, false).size());
        String home = Sources.main("MainActivity");
        ScreensTest.inOrder(Sources.method(home, "    private void loadFollowing() {"), "boolean everyCategory = everyCategory(manualRefresh, lastFollowLoad, liveCheckDue());", "lastFollowLoad = System.currentTimeMillis();", "for (Store.Followed c : list) asked |= Provider.usable(c.service);", "for (Store.Followed c : extra) asked |= Provider.usable(c.service);", "checkCategories(everyCategory, asked);", "if (list.isEmpty() && extra.isEmpty()) {");
        ScreensTest.inOrder(Sources.method(home, "    private void checkCategories(boolean all, boolean channelsToo) {"), "catsChecking = LiveRefresh.categories(store, java.util.Collections.emptyList(), all, channelsToo, () -> {",
                "catsChecking = false;", "showLiveClock();", "}) > 0;");
        ScreensTest.inOrder(Sources.method(Sources.main("LiveRefresh"), "    static int categories("), "ask.isEmpty() ? 0 : CategoryLive.refresh(ask, whole(all, System.currentTimeMillis(), LiveState.freshMs()), done);", "if (n > 0 && !channelsToo) {", "int[] at = CategoryLive.progress();", "LiveState.categoriesCounted(at[0], at[1]);");
        assertArrayEquals("nothing is asked about", new int[]{0, 0}, CategoryLive.progress());
    }

    /**
     * Refresh in the menu asks about every category again, the ones just asked about too: Home said so only after
     * the check had started, so they were left out and the pill had no categories to count.
     */
    @Test public void aRefreshAskedForChecksEveryCategoryAgain() throws Exception {
        long now = 10_000_000L, fresh = 60_000L;
        java.util.function.ToLongFunction<String> askedAt = c -> c.equals("Chess") ? now - 1_000 : c.equals("Music") ? now - 5 * fresh : 0;
        List<String> followed = Arrays.asList("Chess", "Music", "Slots");
        assertEquals("on its own: only the ones not asked about lately", Arrays.asList("Music", "Slots"), CategoryLive.due(followed, false, now, fresh, askedAt));
        assertEquals("asked for: all of them", followed, CategoryLive.due(followed, true, now, fresh, askedAt));
        String home = Sources.main("MainActivity");
        ScreensTest.inOrder(Sources.method(home, "    private void refresh() {"), "manualRefresh = true;", "if (!followLoading) loadFollowing();");
        // The timed check too: a category that answered 20 s into the last one isn't due by its own age when the next begins.
        assertEquals(Collections.emptyList(), CategoryLive.due(Arrays.asList("Chess"), false, now, fresh, c -> now - fresh + 10_000));
        // So the time between checks goes by when all of them were last asked about.
        long t = 50_000_000_000_000L; // past any check another test made
        assertTrue(LiveRefresh.whole(false, t, fresh));
        assertFalse("Home opened again a moment later: only the ones due", LiveRefresh.whole(false, t + fresh - 1, fresh));
        assertTrue("the next timed check", LiveRefresh.whole(false, t + fresh, fresh));
        assertTrue("asked for", LiveRefresh.whole(true, t + fresh + 1, fresh));
        assertFalse("which counts as the last one", LiveRefresh.whole(false, t + 2 * fresh, fresh));
        // Home's own timed check asks about all of them even when they were asked about since (back from a stream, say):
        // it was of the channels only then, and its pill listed no categories.
        assertTrue(MainActivity.everyCategory(false, t, true));
        assertTrue(LiveRefresh.whole(MainActivity.everyCategory(false, t, true), t + fresh + 2, fresh));
        assertFalse("not due: a channel was just followed", MainActivity.everyCategory(false, t, false));
        assertFalse("Home just opened", MainActivity.everyCategory(false, 0, true));
        assertTrue("asked for", MainActivity.everyCategory(true, 0, false));
        // Using the pop-ups' check, which is of the channels only, doesn't leave the categories out.
        ScreensTest.inOrder(Sources.method(home, "    private boolean adoptShared() {"), "if (!snap.covers(mine)) return false;", "checkCategories(false, false);", "showLiveClock();");
        assertTrue(Sources.method(Sources.main("CategoryLive"), "    static int refresh(List<String> categories, boolean all, Runnable done) {")
                .contains("List<String> due = due(categories, all, System.currentTimeMillis(), LiveState.freshMs());"));
    }

    // ---------------- Settings ----------------

    /** Add channels and Add categories lead Settings, set apart from the settings; on the page they sit above Following. */
    @Test public void theAddingSectionsComeFirst() throws Exception {
        assertEquals(Arrays.asList(SettingsActivity.CHANNELS, Icons.ADD_PERSON, "Add channels"), Arrays.asList(SettingsActivity.SECTIONS[0]));
        assertEquals(Arrays.asList(SettingsActivity.ADD_CATEGORIES, Icons.GRID, "Add categories"), Arrays.asList(SettingsActivity.SECTIONS[1]));
        assertEquals(2, SettingsActivity.setApart(SettingsActivity.SECTIONS));
        assertTrue(SettingsActivity.adds(SettingsActivity.CHANNELS) && SettingsActivity.adds(SettingsActivity.ADD_CATEGORIES));
        assertFalse(SettingsActivity.adds(SettingsActivity.SECTIONS[2][0]));
        assertEquals("only the adding ones: nothing to set them apart from", 0, SettingsActivity.setApart(new String[][]{SettingsActivity.SECTIONS[0], SettingsActivity.SECTIONS[1]}));
        assertEquals(0, SettingsActivity.setApart(new String[][]{SettingsActivity.SECTIONS[2], SettingsActivity.SECTIONS[0]}));
        String settings = Sources.main("SettingsActivity");
        assertTrue("a line under the last of them", settings.contains("nav.lineUnder = setApart(sections()) - 1;"));
        assertTrue(settings.contains("case ADD_CATEGORIES:") && settings.contains("case CATEGORIES:"));
        assertTrue(Sources.main("WebPage").contains("SettingsActivity.adds(sec[0]) != withFollowing) continue;"));
        // A category's menu: its live streams, a tick for each group, unfollow.
        ScreensTest.inOrder(Sources.method(Sources.main("Ui"), "    static void categorySheet(Activity a, Store store, String name, Runnable changed) {"),
                "\"🔴  Live streams\"", "java.util.List<String> followed = store.categories();", "for (Store.Group g : store.groups()) rows.add(categoryGroupRow(store, followed, name, g, changed));", "\"★  Unfollow\"");
        assertEquals("Categories", Store.homeRowLabel("categories"));
    }

    // ---------------- past streams' categories ----------------

    /** Twitch's list of past streams names no category: a recording gets the one its stream was last seen live in. */
    @Test public void aTwitchRecordingGetsWhatItsStreamWasSeenIn() throws Exception {
        LinkedHashMap<String, String> seen = new LinkedHashMap<>();
        assertTrue(StreamCategories.note(seen, "100", "Chess", 3));
        assertFalse("the same again: nothing to save", StreamCategories.note(seen, "100", "Chess", 3));
        assertFalse(StreamCategories.note(seen, "", "Chess", 3));
        assertFalse(StreamCategories.note(seen, "101", "", 3));
        assertTrue(StreamCategories.note(seen, "101", "Music", 3));
        assertTrue(StreamCategories.note(seen, "102", "Poker", 3));
        assertTrue("it moved to another category", StreamCategories.note(seen, "100", "Just Chatting", 3));
        assertTrue(StreamCategories.note(seen, "103", "Art", 3));
        assertEquals("the newest three: the oldest went, the one that moved counts as new", Arrays.asList("102", "100", "103"), new ArrayList<>(seen.keySet()));
        assertEquals("Just Chatting", seen.get("100"));
        assertEquals(seen, StreamCategories.load(new JSONObject(seen).toString()));
        assertTrue(StreamCategories.load("not a list").isEmpty());

        Channel live = live(Service.TWITCH, "1", 10);
        live.liveVideoId = "stream-900";
        live.liveCategory = "Star Garden";
        Channel off = new Channel();
        off.service = Service.TWITCH;
        off.liveVideoId = "stream-901";
        off.liveCategory = "Old";
        StreamCategories.seen(Arrays.asList(live, off));
        assertEquals("Star Garden", StreamCategories.of("stream-900"));
        assertEquals("only what was live", "", StreamCategories.of("stream-901"));
        assertEquals("", StreamCategories.of(""));
        int writes = app.file("stream_categories").writes;
        assertTrue(writes > 0);
        StreamCategories.seen(Arrays.asList(live));
        assertEquals("nothing new: nothing saved", writes, app.file("stream_categories").writes);
        String twitch = Sources.main("TwitchProvider");
        assertTrue(Sources.method(twitch, "    private Video videoOf(JSONObject o, Channel ch) {").contains("v.category = StreamCategories.of(J.str(o, \"stream_id\"));"));
        assertEquals("the followed channels' check only: not every stream browsed", 1, Sources.count(twitch, "StreamCategories.seen("));
    }

    /** BitChute's list names each video's category; YouTube's page names the game, or its own category. */
    @Test public void bitChuteAndYouTubeSayWhatAVideoIsIn() throws Exception {
        assertEquals("", BitChuteProvider.category("None"));
        assertEquals("News & Politics", BitChuteProvider.category(" News &amp; Politics "));
        assertTrue(Sources.main("BitChuteProvider").contains("v.category = category(J.str(o, \"category_name\"));"));

        String game = "{\"title\":{\"content\":\"Game\"},\"x\":1,\"trailingLabel\":{\"content\":\"Star Garden\"}} … \"category\":\"Gaming\",";
        assertEquals("the game it links, before YouTube's own category", "Star Garden", YouTubeWeb.categoryIn(game));
        assertEquals("Science & Technology", YouTubeWeb.categoryIn("\"isUnlisted\":false,\"category\":\"Science \\u0026 Technology\",\"publishDate\""));
        assertEquals("", YouTubeWeb.categoryIn("<html>nothing of the kind</html>"));
        assertEquals("not read yet", "", YouTubeWeb.category("never-opened"));
        String yt = Sources.main("YouTubeWeb");
        ScreensTest.inOrder(Sources.method(yt, "    private static String watchPage(String videoId) throws IOException {"), "String category = categoryIn(html);", "if (!category.isEmpty()) CATEGORIES.put(videoId, category, 0);");
        assertTrue("one opened before says it in the list too", yt.contains("x.category = category(vid);"));
        // The player: a category learned as the stream opened is shown, and kept on the stream (so its progress has it).
        ScreensTest.inOrder(Sources.method(Sources.main("SeekBar"), "    private void learnCategory() {"), "if (categoryKnown) return;",
                "String c = video.category.isEmpty() ? Provider.of(video.service).categoryOf(video) : null;", "categoryKnown = c == null;", "if (c == null || c.isEmpty()) return;",
                "categoryKnown = true;", "video.category = c;", "Ui.setText(sub, described(getContext(), video));");
        // Asked every second only where one can still come: YouTube says "" until its page is read, the others never tell one.
        Video v = new Video();
        v.id = "never-opened";
        assertEquals("", new YouTubeProvider().categoryOf(v));
        for (Provider p : new Provider[]{new KickProvider(), new RumbleProvider(), new OdyseeProvider(), new BitChuteProvider(), new VaughnProvider()}) assertNull(p.service().label, p.categoryOf(v));
    }

    // ---------------- after the audits (2026-12-24) ----------------

    private static List<String> games(int n) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add("Game " + i);
        return out;
    }

    /**
     * A screen shows no more categories than lists are kept: more would push each other's lists out as they came in,
     * find them gone when their answer was drawn, and ask about them without end (25 followed, one in a group).
     */
    @Test public void aScreenAsksAboutNoMoreCategoriesThanAreKept() throws Exception {
        List<String> many = games(70);
        assertEquals(many.subList(0, CategoryLive.MOST), CategoryLive.first(many));
        assertEquals(many.subList(0, 3), CategoryLive.first(many.subList(0, 3)));
        assertEquals(24, CategoryLive.MOST);
        Store.Group all = new Store.Group(), tail = new Store.Group();
        all.cats.addAll(many);
        tail.cats.addAll(Arrays.asList("game 69", "Game 68", "Game 2"));
        assertEquals("the groups' own, the first 24, once each", CategoryLive.MOST, MainActivity.groupCategories(Arrays.asList(all, tail), many).size());
        assertEquals(Arrays.asList("game 69", "Game 68", "Game 2"), MainActivity.groupCategories(Collections.singletonList(tail), many));
        List<String> home = MainActivity.homeCategories(Arrays.asList(tail, all), many, true, true);
        assertEquals("the 24 tiles, then the groups' other ones", "game 69", home.get(CategoryLive.MOST));
        assertEquals("Game 2 is a tile already: once", 1, Collections.frequency(home, "Game 2"));
        assertTrue("never more than are kept: " + home.size(), home.size() <= CategoryLive.KEPT);
        assertEquals(48, CategoryLive.KEPT);
        String src = Sources.main("CategoryLive");
        assertTrue(src.contains("private static final Recent<Listed> SEEN = new Recent<>(KEPT);"));
        assertTrue("a row of tiles counts its first ones only", Sources.method(Sources.main("CategoryRow"), "    void count() {").contains("for (int i = 0; i < row.getChildCount() && i < CategoryLive.MOST; i++) {"));
        // The group rows show only the ones the check of who's live asks about.
        // The group rows draw every category of theirs, and ask only about the ones the check of who's live asks about.
        assertTrue(Sources.method(Sources.main("MainActivity"), "    private void fillGroups(List<Store.Followed> allFollowed) {").contains("counted.put(c.ref(), CategoryLive.counts(c.ref(), inGroups, groupsAgain));"));
        assertTrue(src.contains("return Store.nameAt(asked, category) >= 0 ? counts(category, changed) : known(category);"));
    }

    /** A category's own service is the one asked who's live in it, by the category's name; a service without categories of its own never is. */
    @Test public void aCategorysOwnServiceIsTheOneAsked() throws Exception {
        List<Provider> ready = Arrays.asList(new YouTubeProvider(), new KickProvider(), new VaughnProvider(), new RumbleProvider(), new BitChuteProvider(), new OdyseeProvider());
        assertEquals(Arrays.asList(Service.KICK), services(CategoryLive.asked(ready, k("Chess"))));
        assertEquals(Arrays.asList(Service.RUMBLE), services(CategoryLive.asked(ready, Category.ref(Service.RUMBLE, "Gaming"))));
        assertTrue("its service isn't ready: nobody else is asked instead", CategoryLive.asked(ready, t("Chess")).isEmpty());
        assertTrue("YouTube would search titles for the words", CategoryLive.asked(ready, Category.ref(Service.YOUTUBE, "Music")).isEmpty());
        assertTrue(CategoryLive.asked(ready, Category.ref(Service.ODYSEE, "music")).isEmpty());
        String list = Sources.method(Sources.main("CategoryLive"), "    private static Listed list(String category, Listed had) {");
        ScreensTest.inOrder(list, "List<Provider> services = asked(Provider.readyOnes(), category);", "Browse.counting(services, Category.name(category))");
        // Twitch is asked for a game's id once, not at every check.
        String twitch = Sources.main("TwitchProvider");
        ScreensTest.inOrder(Sources.method(twitch, "    private String gameId(String name) throws IOException {"), "kept = gameIds.get(key, 0);", "if (kept != null) return kept;",
                "helix(\"games?name=\"", "if (!gid.isEmpty()) gameIds.put(key, gid, 0);");
        assertTrue(Sources.method(twitch, "    List<Channel> liveToCount(String category) throws IOException {").contains("String gid = gameId(category.trim());"));
        // A check that's already asking about a category counts it once.
        String src = Sources.main("CategoryLive");
        assertTrue(src.contains("private static final Round CHECKING = new Round();"));
        ScreensTest.inOrder(Sources.method(src, "    static int refresh(List<String> categories, boolean all, Runnable done) {"), "CHECKING.began(key);", "int[] at = CHECKING.ended(key);",
                "LiveState.categoriesCounted(at[0], at[1]);", "if (--left[0] == 0) done.run();");
    }

    private static List<Service> services(List<Provider> providers) {
        List<Service> out = new ArrayList<>();
        for (Provider p : providers) out.add(p.service());
        return out;
    }

    /** In a Custom group a channel moves among the channels: not past them into the rows of the group's categories. */
    @Test public void movingStaysAmongTheGroupsOwnChannels() throws Exception {
        assertEquals("the last channel stays put", 1, GroupsActivity.stepTo(1, 1, 2));
        assertEquals(0, GroupsActivity.stepTo(1, -1, 2));
        assertNull("one channel: nothing to move past", GroupsActivity.moveRow(GroupSort.OWN, 1, null));
        String groups = Sources.main("GroupsActivity");
        assertTrue(Sources.method(groups, "    private void step(int direction) {").contains("int to = stepTo(at, direction, GroupSort.channels(channels).size());"));
        assertTrue("another group's categories aren't waited for", Sources.method(groups, "    private void select(String name, boolean focusBar) {").contains("if (!sameGroup) CategoryLive.forget(catsIn);"));
        // A count that came in can change a category's place: the list is read again (the same rows are only told).
        ScreensTest.inOrder(groups, "if (stopped) catsDue = true;", "else if (!isFinishing() && !isDestroyed()) select(group == null ? \"\" : group.name, false);");
        ScreensTest.inOrder(groups, "if (rows == CHANGED) {", "((Rows) list.getAdapter()).notifyDataSetChanged();", "} else if (rows == REBIND) rebindShown();");
        // The pop-up tells a group's category streams apart as it does the followed ones ("GTA" finds "Grand Theft Auto V (GTA)").
        assertTrue(Sources.main("MultiView").contains("if (cat != null && !Browse.matches(c.liveCategory, cat)) continue;"));
        assertTrue(Browse.matches("Grand Theft Auto V (GTA)", "GTA"));
    }

    /** Add categories, and Following's Categories, only where a service shown has categories to follow (or one is followed, to unfollow it). */
    @Test public void categorySectionsAreOfferedWhereTheyWork() throws Exception {
        assertTrue(SettingGates.offered("addCategories", s -> s == Service.KICK));
        assertTrue(SettingGates.offered("addCategories", s -> s == Service.TWITCH));
        assertTrue(SettingGates.offered("addCategories", s -> s == Service.RUMBLE));
        assertFalse(SettingGates.offered("addCategories", s -> s == Service.YOUTUBE || s == Service.ODYSEE || s == Service.BITCHUTE || s == Service.VAUGHN));
        assertTrue(SettingsActivity.sectionOffered(SettingsActivity.ADD_CATEGORIES, false));
        for (Service s : new Service[]{Service.KICK, Service.TWITCH, Service.RUMBLE}) Provider.setShown(s, false);
        try {
            assertFalse(SettingsActivity.sectionOffered(SettingsActivity.ADD_CATEGORIES, true));
            assertFalse(SettingsActivity.sectionOffered(SettingsActivity.CATEGORIES, false));
            assertTrue("one followed can still be unfollowed", SettingsActivity.sectionOffered(SettingsActivity.CATEGORIES, true));
            String[][] settings = SettingsActivity.offered(SettingsActivity.SECTIONS, false);
            assertEquals(SettingsActivity.SECTIONS.length - 1, settings.length);
            assertEquals(SettingsActivity.CHANNELS, settings[0][0]);
            assertEquals(SettingsActivity.LANGUAGE, settings[1][0]);
            assertEquals("Add channels alone is still set apart", 1, SettingsActivity.setApart(settings));
            assertEquals(SettingsActivity.FOLLOWED, SettingsActivity.offered(SettingsActivity.FOLLOWING, false)[0][0]);
            assertNotEquals(SettingsActivity.CATEGORIES, SettingsActivity.offered(SettingsActivity.FOLLOWING, false)[1][0]);
        } finally {
            for (Service s : new Service[]{Service.KICK, Service.TWITCH, Service.RUMBLE}) Provider.setShown(s, true);
        }
        assertEquals(SettingsActivity.SECTIONS.length, SettingsActivity.offered(SettingsActivity.SECTIONS, false).length);
        String settings = Sources.main("SettingsActivity");
        assertTrue(Sources.method(settings, "    String[][] sections() {").contains("return offered(SECTIONS, false);"));
        assertTrue(Sources.main("FollowingActivity").contains("return offered(FOLLOWING, !store.categories().isEmpty());"));
        assertTrue(settings.contains("if (sectionOffered(ADD_CATEGORIES, false)) link(\"Add categories\","));
        String page = Sources.main("WebPage");
        ScreensTest.inOrder(page, "boolean cats = SettingsActivity.sectionOffered(SettingsActivity.CATEGORIES, categories > 0);", "vars.put(\"CATS\", cats ? \"\" : \" hidden\");");
        assertTrue(page.contains("<div{{CATS}}><div class=grp>{{h:Categories}}</div>"));
    }

    /** The page: a category's chips wrap on a phone, its list is drawn only when it changed, and adding one doesn't show the channels' check. */
    @Test public void thePagesCategoryListIsQuietAndFits() throws Exception {
        String page = Sources.main("WebPage");
        assertTrue(page.contains(".gl.cat{flex-wrap:wrap}"));
        assertTrue("its service's icon before its name", page.contains("return \"<div class='gl cat'><span><b>\"+svIcon(c.service)+esc(c.name)"));
        assertEquals("what's sent back is the category whole, not its name", 3, Sources.count(page, "data-c=\\\\\"\"+esc(c.ref)+"));
        assertTrue(page.contains("cs=JSON.stringify([cats,F.groups.map(function(g){return g.name}),C.length]);if(cl&&cl.sig!==cs){cl.sig=cs;cl.innerHTML="));
        ScreensTest.inOrder(page, "function importing(svc,body,out){var chk=!isCats(svc);if(chk)watchCheck(out);", "if(chk)endCheck();var o;", ".catch(function(){if(chk)endCheck();out('');lost();return false})}");
        assertEquals("12 channels · 1 category", Store.holds(12, 1));
        assertEquals("1 channel", Store.holds(1, 0));
        store.addGroup("Evening");
        store.setCategoryInGroup("Evening", t("Chess"), true);
        JSONObject group = WebFollows.list().getJSONArray("groups").getJSONObject(0);
        assertEquals("0 channels · 1 category", group.getString("holds"));
        // What the page hears back.
        assertEquals("Pick a category first", WebFollows.edit(new JSONObject().put("action", "category_group").put("category", "").put("group", "Evening").put("in", true).toString(), () -> { }));
        assertEquals("Pick a group first", WebFollows.edit(new JSONObject().put("action", "category_group").put("category", t("Chess")).put("group", "").put("in", true).toString(), () -> { }));
        assertEquals("That group isn't there any more", WebFollows.edit(new JSONObject().put("action", "category_group").put("category", t("Chess")).put("group", "Deleted On The TV").put("in", true).toString(), () -> { }));
        assertEquals("Removed from \"Evening\"", WebFollows.edit(new JSONObject().put("action", "category_group").put("category", t("Chess")).put("group", "Evening").put("in", false).toString(), () -> { }));
    }

    /** The pieces the audits merged: each written once, and doing what the copies did. */
    @Test public void sharedPiecesDoWhatTheirCopiesDid() throws Exception {
        List<String> order = new ArrayList<>();
        Browse.inTurn(Arrays.asList(Arrays.asList("a1", "a2", "a3"), null, Collections.<String>emptyList(), Arrays.asList("b1")), order::add);
        assertEquals("each list's first, then each one's second; one still to answer is passed over", Arrays.asList("a1", "b1", "a2", "a3"), order);
        Channel k = live(Service.KICK, "Same", 1), again = live(Service.KICK, "same", 1), t = live(Service.TWITCH, "same", 1);
        assertEquals("a channel once, whatever its capitals", Arrays.asList("Same", "same", "z"),
                ids(Browse.interleave(Arrays.asList(Arrays.asList(k, live(Service.KICK, "z", 1)), Arrays.asList(t, again)))));
        assertEquals(1, Sources.count(Sources.main("Browse") + Sources.main("MultiView"), "for (int i = 0; ; i++) {"));
        LinkedHashMap<String, String> map = J.stringMap("{\"b\":\"2\",\"a\":\"1\"}");
        assertEquals(2, map.size());
        assertEquals("1", map.get("a"));
        assertEquals("2", map.get("b"));
        assertTrue(J.stringMap("not a map").isEmpty());
        java.util.regex.Pattern tagged = java.util.regex.Pattern.compile("data-x=\"1\"");
        String html = "<section data-x=\"0\">no</section><section class=a data-x=\"1\">yes</section>tail";
        int[] sec = J.section(html, tagged);
        assertEquals("yes", html.substring(html.indexOf('>', sec[0]) + 1, sec[1]));
        assertEquals("cut off: to the text's end", "<section data-x=\"1\">cut".length(), J.section("<section data-x=\"1\">cut", tagged)[1]);
        assertNull(J.section("<section>none</section>", tagged));
        assertEquals("✓  ", Sheet.tick(true));
        assertEquals("the same room without the tick", "     ", Sheet.tick(false));
        assertTrue(Sheet.ticked(Sheet.tick(true) + "Kick"));
        assertEquals("Kick", Sheet.unticked(Sheet.tick(false) + "Kick"));
        assertEquals("☑  ", Sheet.box(true));
        assertEquals("☐  ", Sheet.box(false));
        for (String name : new String[]{"Browse", "MultiView", "Ui"}) {
            assertEquals(name, 0, Sources.count(Sources.main(name), "\"✓  \""));
            assertEquals(name, 0, Sources.count(Sources.main(name), "\"☑  \""));
        }
        assertEquals("chess boxing", Category.key("  Chess Boxing "));
        assertEquals("3 channels · 2 categories", Categories.and("3 channels", 2));
        assertEquals("none: the line alone", "3 channels", Categories.and("3 channels", 0));
        assertEquals(Categories.and(I18n.channels(3), 2), Store.holds(3, 2));
        assertEquals(0, Sources.count(Sources.main("Ui"), "currentGroup("));
        assertEquals("the red of a removed message is written once", 1, Sources.count(Sources.main("LiveChat"), "0xFFE57373"));
        // A group's picked category keeps the picture it was found with.
        ScreensTest.inOrder(Sources.method(Sources.main("Ui"), "    static void groupCategories(Activity a, Store store, String name, Runnable onChange) {"),
                "store.keepCategoryArt(pictured[0]);", "pictured[0] = cats;", "rows.add(categoryRow(store, followed, c, group, changed));");
    }

    /** A service's search answers, or its failure, as a test sets them; {@code gate}: every search waits there for the other one. */
    private static final class Searches extends Provider {
        final Service service;
        final List<String> names;
        final java.util.concurrent.CyclicBarrier gate;
        int asked;

        Searches(Service service, java.util.concurrent.CyclicBarrier gate, String... names) {
            this.service = service;
            this.gate = gate;
            this.names = names == null ? null : Arrays.asList(names);
        }

        @Override Service service() {
            return service;
        }

        @Override List<Channel> liveNow() {
            return new ArrayList<>();
        }

        @Override Channel channel(String id) {
            return null;
        }

        @Override List<Video> videos(Channel c) {
            return new ArrayList<>();
        }

        @Override List<Channel> search(String q) {
            return new ArrayList<>();
        }

        @Override List<Category> searchCategories(String q) throws java.io.IOException {
            asked++;
            try {
                if (gate != null) gate.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new java.io.IOException("the other search never started");
            }
            if (names == null) throw new java.io.IOException("no answer");
            List<Category> out = new ArrayList<>();
            for (String n : names) out.add(new Category(service, n, "pic of " + n));
            return out;
        }
    }

    /** Two services' searches run at once (each waits for the other to have started), and the row is shared between them. */
    @Test public void theServicesSearchesRunAtOnceAndShareTheRow() {
        java.util.concurrent.CyclicBarrier both = new java.util.concurrent.CyclicBarrier(2);
        Searches twitch = new Searches(Service.TWITCH, both, "Zed Six", "Zed One", "Zed Two", "Zed Three", "Zed Four", "Zed");
        Searches kick = new Searches(Service.KICK, both, "Zed", "Zed Arena", "Zed Pit");
        List<Category> found = Browse.categoriesNamed("zed", Arrays.asList(twitch, kick));
        assertEquals("four each of a row of eight, the exact one first; then the other service's",
                Arrays.asList(t("Zed"), t("Zed Six"), t("Zed One"), t("Zed Two"), k("Zed"), k("Zed Arena"), k("Zed Pit")), Category.refs(found));
        assertEquals("pic of Zed", found.get(0).image);
        assertEquals(1, twitch.asked);
        assertEquals(1, kick.asked);
        // One alone has the whole row, and is asked on the thread that asks (nothing to wait for).
        List<Category> alone = Browse.categoriesNamed("zed", Arrays.asList(new Searches(Service.TWITCH, null, "Zed Six", "Zed One", "Zed Two", "Zed Three", "Zed Four", "Zed")));
        assertEquals(6, alone.size());
        assertEquals(t("Zed"), alone.get(0).ref());
    }

    /** Owner, 2026-12-24: "have the category search result sort by viewers instead of service". */
    @Test public void foundCategoriesShowTheMostWatchedFirst() throws Exception {
        List<Category> found = Arrays.asList(new Category(Service.TWITCH, "Zed", "a"), new Category(Service.TWITCH, "Zed Six", "b"), new Category(Service.TWITCH, "Zed One", "c"),
                new Category(Service.KICK, "Zed", "d"), new Category(Service.KICK, "Zed Arena", "e"), new Category(Service.RUMBLE, "Zed Run", "f"));
        java.util.Map<String, Long> watching = new java.util.HashMap<>();
        watching.put(t("Zed"), 400L);
        watching.put(t("Zed Six"), 20L);
        watching.put(t("Zed One"), 0L);
        watching.put(k("Zed"), 9000L);
        watching.put(k("Zed Arena"), 20L);
        int[] asked = {0};
        List<Category> row = Browse.byViewers(found, all -> {
            asked[0]++;
            long[] n = new long[all.size()];
            for (int i = 0; i < n.length; i++) n[i] = watching.getOrDefault(all.get(i).ref(), -1L);
            return n;
        });
        assertEquals("whichever service; as many watching: as found; nobody watching before not known",
                Arrays.asList(k("Zed"), t("Zed"), t("Zed Six"), k("Zed Arena"), t("Zed One"), Category.ref(Service.RUMBLE, "Zed Run")), Category.refs(row));
        assertEquals("with its picture", "d", row.get(0).image);
        assertEquals("asked about all of them at once", 1, asked[0]);
        List<Category> one = Arrays.asList(new Category(Service.KICK, "Zed", ""));
        assertSame("one alone: nothing to ask", one, Browse.byViewers(one, all -> {
            throw new AssertionError("asked");
        }));
        // The counts are the tiles' own, asked at once and kept for the tiles; lists to add from stay as the service has them.
        String browse = Sources.main("Browse");
        assertTrue(Sources.method(browse, "    static List<Category> categoriesByViewers(String q, List<Provider> providers) {").contains("return byViewers(categoriesNamed(q, providers), Browse::watching);"));
        ScreensTest.inOrder(Sources.method(browse, "    private static long[] watching(List<Category> found) {"), "asks.add(() -> CategoryLive.countsNow(c.ref()));", "Workers.asTheyFinish(asks,");
        ScreensTest.inOrder(Sources.method(Sources.main("CategoryLive"), "    static Counts countsNow(String category) {"), "Listed had = SEEN.get(key, 0);",
                "if (had != null && !LiveState.due(had.at, System.currentTimeMillis(), LiveState.freshMs())) return had.counts;", "Listed got = list(category, had);", "SEEN.put(key, got, 0);");
        assertTrue(Sources.main("SearchActivity").contains("List<Category> found = Browse.categoriesByViewers(q, providers);"));
        // The pop-up's rows say how many watch, from what was counted to sort them: nothing more is asked.
        assertEquals("Category · 20+ live · 1.2K+ watching", MultiView.categoryValue(new CategoryLive.Counts(20, 1200, true)));
        assertEquals("Category · 2 live · 14 watching", MultiView.categoryValue(new CategoryLive.Counts(2, 14, false)));
        assertEquals("nobody live", "Category", MultiView.categoryValue(new CategoryLive.Counts(0, 0, false)));
        assertEquals("not counted", "Category", MultiView.categoryValue(null));
        assertTrue(Sources.main("MultiView").contains("return categoryRow(ref, CategoryLive.known(ref), choose);"));
        assertFalse("kept ones only", Sources.method(Sources.main("CategoryLive"), "    static Counts known(String category) {").contains("ask("));
        assertTrue(Sources.main("MultiView").contains("Category.refs(Browse.categoriesByViewers(q, ps));"));
        assertEquals("only what shows them as results", 2, Sources.count(Sources.main("SearchActivity") + Sources.main("MultiView") + Sources.main("Ui") + Sources.main("WebFollows"), "categoriesByViewers("));
    }

    /** A service that fails to answer leaves the others' categories in the row, with the whole row theirs. */
    @Test public void aServiceThatDoesNotAnswerKeepsTheOthersCategories() {
        Searches twitch = new Searches(Service.TWITCH, null, (String[]) null);
        Searches kick = new Searches(Service.KICK, null, "Zed", "Zed Arena", "Zed Pit", "Zed Four", "Zed Five");
        List<Category> found = Browse.categoriesNamed("zed", Arrays.asList(twitch, kick));
        assertEquals(Arrays.asList(k("Zed"), k("Zed Arena"), k("Zed Pit"), k("Zed Four"), k("Zed Five")), Category.refs(found));
        assertEquals("it was asked", 1, twitch.asked);
        assertTrue(Browse.categoriesNamed("zed", Arrays.asList(twitch)).isEmpty());
        // A service whose categories can't be followed isn't asked at all.
        Searches youtube = new Searches(Service.YOUTUBE, null, "Zed");
        assertTrue(Browse.categoriesNamed("zed", Arrays.asList(youtube)).isEmpty());
        assertEquals(0, youtube.asked);
    }

    /** A category is written one way however it comes in: the page, a backup or an older build can't make a second or an empty one. */
    @Test public void aCategoryIsWrittenOneWayHoweverItComesIn() {
        assertEquals("TWITCH|Chess", Category.ref(" twitch| Chess "));
        assertEquals("KICK|Chess", Category.ref("kick|Chess"));
        assertEquals("a name alone is Twitch's", "TWITCH|Chess", Category.ref(" Chess "));
        assertEquals("no name: no category", "", Category.ref("TWITCH|"));
        assertEquals("", Category.ref("KICK|  "));
        assertEquals("", Category.ref("  "));
        assertEquals(Service.KICK, Category.service("Kick|Chess"));
        assertEquals("not a service's name in front: part of the name", "TWITCH|Left|Right", Category.ref("Left|Right"));
        assertEquals("only the first bar parts them", "Left|Right", Category.name("KICK|Left|Right"));
        // Followed: the empty one isn't, and the small letters make no second one.
        assertEquals(1, store.followCategories(Arrays.asList("TWITCH|", "kick|Slots", "KICK|slots", "KICK| ")));
        assertEquals(Arrays.asList("KICK|Slots"), store.allCategories());
        // In a group: no empty one; by its name alone it is Twitch's, to put in and to take out.
        store.addGroup("Evening");
        assertFalse(store.setCategoryInGroup("Evening", "TWITCH|", true));
        assertFalse(store.setCategoryInGroup("Evening", null, true));
        assertTrue(store.setCategoryInGroup("Evening", "Chess", true));
        assertEquals(Arrays.asList("TWITCH|Chess"), store.group("Evening").cats);
        assertEquals(Arrays.asList("KICK|Slots", "TWITCH|Chess"), store.allCategories());
        assertTrue(store.setCategoryInGroup("Evening", "twitch|chess", false));
        assertTrue(store.group("Evening").cats.isEmpty());
        // Unfollowed by its name alone (a page left open from before a category had a service).
        assertTrue(store.unfollowCategory("chess"));
        assertFalse(store.unfollowCategory("TWITCH|"));
        assertEquals(Arrays.asList("KICK|Slots"), store.allCategories());
        // One that was saved empty or twice by an earlier build is read as none and as one.
        app.getSharedPreferences("follows", 0).edit().putString("categories", "[\"TWITCH|\",\"Music\",\"twitch|music\",\"KICK|Music\"]").apply();
        assertEquals(Arrays.asList("TWITCH|Music", "KICK|Music"), new Store(app).allCategories());
    }

    /** The followed categories named like what's typed: by their names, never their service's. */
    @Test public void followedCategoriesAreMatchedByName() throws Exception {
        List<String> refs = Arrays.asList(t("Chess"), k("Chess Pit"), t("Music"), k("Twitch Plays"));
        assertEquals(Arrays.asList(t("Chess"), k("Chess Pit")), Category.like(refs, " CHESS "));
        assertEquals("the service isn't part of the name", Arrays.asList(k("Twitch Plays")), Category.like(refs, "twitch"));
        assertEquals("nothing typed: all of them", refs, Category.like(refs, " "));
        assertTrue(Category.like(refs, "poker").isEmpty());
        // Search's own and a group's list both use it.
        Browse.Cats cats = new Browse.Cats();
        cats.mine = refs;
        cats.forService(Service.KICK);
        assertEquals("the service chosen's only", Arrays.asList(k("Chess Pit")), cats.mineNamed("chess"));
        assertEquals(Arrays.asList(t("Chess"), k("Chess Pit"), "KICK|Chess Arena"), Ui.groupCategoryChoices(refs, "chess", Arrays.asList(k("chess pit"), "KICK|Chess Arena")));
        assertEquals("nothing typed: the ones followed, whatever was found before", refs, Ui.groupCategoryChoices(refs, "", Arrays.asList("KICK|Chess Arena")));
        assertEquals("written once", 1, Sources.count(Sources.main("Browse") + Sources.main("Ui") + Sources.main("Category"), ".toLowerCase(java.util.Locale.ROOT).contains(w)"));
    }

    /** What the review of the per-service change found, kept fixed. */
    @Test public void aCategorysAddressPictureAndSearchAreNotAskedForTwice() throws Exception {
        // Kick: a category followed before this start is listed by Kick's own address name for it, asked for once.
        String kick = Sources.main("KickProvider");
        final int[] asked = {0};
        KickProvider k = new KickProvider() {
            @Override JSONObject searched(String q) throws java.io.IOException {
                asked[0]++;
                if (q.contains("Down")) throw new java.io.IOException("no answer");
                try {
                    JSONArray found = new JSONArray();
                    found.put(new JSONObject().put("name", "Slots & Casino").put("slug", "slots").put("viewers", 5));
                    for (int i = 0; i < 30; i++) found.put(new JSONObject().put("name", "Slots " + i).put("slug", "slots-no-" + i).put("viewers", 100 - i));
                    return new JSONObject().put("categories", found);
                } catch (org.json.JSONException e) {
                    throw new java.io.IOException(e);
                }
            }
        };
        assertEquals("not the name made into an address (slots-casino)", "slots", k.foundSlug("Slots & Casino", "slots & casino"));
        assertEquals(1, asked[0]);
        assertEquals("slots", k.foundSlug("Slots & Casino", "slots & casino"));
        assertEquals("the last one of thirty-one found is known too, past the ones a search lists", "slots-no-29", k.foundSlug("Slots 29", "slots 29"));
        assertEquals("known now: not asked again", 1, asked[0]);
        assertEquals("Kick has none called that", "", k.foundSlug("Nonesuch", "nonesuch"));
        assertEquals("", k.foundSlug("Nonesuch", "nonesuch"));
        assertEquals("asked once", 2, asked[0]);
        assertEquals("", k.foundSlug("Down", "down"));
        assertEquals("", k.foundSlug("Down", "down"));
        assertEquals("no answer isn't remembered: asked again", 4, asked[0]);
        ScreensTest.inOrder(Sources.method(kick, "    List<Channel> liveInCategory(String category) throws IOException {"),
                "slug = catSlugs.get(key);", "if (slug == null) slug = foundSlug(category, key);", "if (!slug.isEmpty()) {",
                "return live(PAGE, \"&subcategory=\" + Http.enc(slug));", "String guess = J.slug(key);");
        // Twitch: the same words again within a minute (a filter changed) are answered from what it said.
        String twitch = Sources.main("TwitchProvider");
        assertTrue(Sources.method(twitch, "    List<Category> searchCategories(String q) throws IOException {").contains("categorySearches.fetch(words.toLowerCase(java.util.Locale.ROOT), System::currentTimeMillis,"));
        assertTrue(twitch.contains("private final Recent<List<Category>> categorySearches = new Recent<>(4, 60_000);"));
        // Search: the picture of the tile chosen is kept with the category when it's followed.
        String search = Sources.main("SearchActivity");
        ScreensTest.inOrder(Sources.method(search, "    private void browseCategory(String ref) {"), "picked = Category.of(ref, catTiles.image(ref));", "boolean moved = toService(", "refreshAll();");
        assertTrue(search.contains("String art = picked != null && Category.key(picked.ref()).equals(Category.key(c)) ? picked.image : catTiles.image(c);"));
        assertTrue(search.contains("store.keepCategoryArt(java.util.Collections.singletonList(Category.of(c, art)));"));
        // A group's picker asks where look-ups someone waits on run: the services' searches are on the shared threads.
        ScreensTest.inOrder(Sources.method(Sources.main("Ui"), "    static void groupCategories(Activity a, Store store, String name, Runnable onChange) {"),
                "Workers.asked(() -> {", "Browse.categoriesNamed(q, services);");
        // Choosing another service's tile moves the service filter to it, and keeps that for next time.
        ScreensTest.inOrder(Sources.method(search, "    private boolean toService(Service svc) {"), "if (Browse.categoryService(filter) == svc) return false;",
                "filter = svc;", "store.setCategoryService(svc);", "return true;");
        // Every search waits the same after the last letter.
        assertEquals(0, Sources.count(Sources.main("MultiView"), "postDelayed(runSearch, 350)"));
        assertTrue(Sources.main("MultiView").contains("main.postDelayed(runSearch, Ui.TYPING_MS);"));
    }

    /** The pill counts a check's categories as it counts its channels: "2 of 3", each once, from none to all of them. */
    @Test public void theLiveCheckCountsCategoriesAsItCountsChannels() throws Exception {
        CategoryLive.Round r = new CategoryLive.Round();
        assertArrayEquals(new int[]{0, 0}, r.progress());
        r.began("a");
        r.began("b");
        r.began("a"); // a second check asks about it too
        r.began("c");
        assertArrayEquals("asked about by two checks: counted once", new int[]{0, 3}, r.progress());
        assertArrayEquals(new int[]{1, 3}, r.ended("b"));
        assertArrayEquals("answered already: nothing changes", new int[]{1, 3}, r.ended("b"));
        r.began("d"); // another check joins while this one runs
        assertArrayEquals(new int[]{1, 4}, r.progress());
        assertArrayEquals(new int[]{2, 4}, r.ended("a"));
        assertArrayEquals(new int[]{3, 4}, r.ended("c"));
        assertArrayEquals("the last one says all of them", new int[]{4, 4}, r.ended("d"));
        assertArrayEquals("nothing is asked about any more", new int[]{0, 0}, r.progress());
        r.began("e");
        assertArrayEquals("the next check starts over", new int[]{0, 1}, r.progress());

        // The line, whichever finish first. Channels first:
        LiveState.Counted c = new LiveState.Counted();
        assertEquals("0 of 11 channels · 0 of 6 categories", c.channels(new int[]{0, 11}, new int[]{0, 6}));
        assertEquals("0 of 11 channels · 1 of 6 categories", c.categories(1, 6));
        assertFalse(c.ended);
        assertEquals("11 of 11 channels · 1 of 6 categories", c.channels(new int[]{11, 11}, new int[]{1, 6}));
        assertNull("the channels' count is over: the line stays as it is", c.channels(null, new int[]{1, 6}));
        assertEquals("the channels stay in the line while the categories still answer", "11 of 11 channels · 4 of 6 categories", c.categories(4, 6));
        assertFalse(c.ended);
        assertEquals("11 of 11 channels · 6 of 6 categories", c.categories(6, 6));
        assertTrue("all counted: the line goes with the pill", c.ended);
        // Nobody followed: the categories alone, with no channels left over from the check before.
        assertEquals("0 of 3 categories", c.categories(0, 3));
        assertFalse(c.ended);
        assertEquals("3 of 3 categories", c.categories(3, 3));
        assertTrue(c.ended);
        // The categories first (owner, 2026-12-24: their count "disappears at the end and only the channel count remains"):
        // they stay in the line, all counted, while the channels are still counted.
        assertEquals("0 of 11 channels · 0 of 2 categories", c.channels(new int[]{0, 11}, new int[]{0, 2}));
        assertEquals("0 of 11 channels · 2 of 2 categories", c.categories(2, 2));
        assertFalse("the channels are still being counted", c.ended);
        assertEquals("5 of 11 channels · 2 of 2 categories", c.channels(new int[]{5, 11}, new int[]{0, 0}));
        assertEquals("11 of 11 channels · 2 of 2 categories", c.channels(new int[]{11, 11}, new int[]{0, 0}));
        assertNull(c.channels(null, new int[]{0, 0}));
        // The check after it has nothing of that one's: channels alone when no category is asked about, and categories alone.
        assertEquals("1 of 11 channels", c.channels(new int[]{1, 11}, new int[]{0, 0}));
        assertNull(c.channels(null, new int[]{0, 0}));
        assertEquals("a later check's categories alone", "0 of 1 categories", c.categories(0, 1));
        assertEquals("1 of 1 categories", c.categories(1, 1));
        assertTrue(c.ended);
        assertEquals("and none of them in the check after", "2 of 11 channels", c.channels(new int[]{2, 11}, new int[]{0, 0}));
        assertNull(c.channels(null, new int[]{0, 0}));
        // The first check after opening (owner, 2026-12-24: "it doesn't show the category count in the toast"): its
        // categories can all answer before the first channel is counted. Their count waits beside the channels'.
        c.channelsComing();
        assertEquals("1 of 1 categories", c.categories(1, 1));
        assertFalse("the channels are still to be counted", c.ended);
        assertEquals("0 of 11 channels · 1 of 1 categories", c.channels(new int[]{0, 11}, new int[]{0, 0}));
        assertEquals("11 of 11 channels · 1 of 1 categories", c.channels(new int[]{11, 11}, new int[]{0, 0}));
        assertNull(c.channels(null, new int[]{0, 0}));
        assertEquals("gone with that check", "3 of 11 channels", c.channels(new int[]{3, 11}, new int[]{0, 0}));
        // The check before ends just as this one begins: its end isn't this one's.
        c.channelsComing();
        assertNull(c.channels(null, new int[]{0, 1}));
        assertEquals("1 of 1 categories", c.categories(1, 1));
        assertFalse("this check's channels are still to be counted", c.ended);
        assertEquals("0 of 11 channels · 1 of 1 categories", c.channels(new int[]{0, 11}, new int[]{0, 0}));
        assertNull(c.channels(null, new int[]{0, 0}));
        assertEquals("1 of 2 categories", c.categories(1, 2));
        assertEquals("2 of 2 categories", c.categories(2, 2));
        assertTrue("its own end is one", c.ended);
        // A refresh asked for: the tiles hear of the categories that weren't due (nothing was waiting for those).
        ScreensTest.inOrder(Sources.method(Sources.main("MainActivity"), "    private void checkCategories(boolean all, boolean channelsToo) {"), "catsChecking = false;", "showLiveClock();", "catTiles.count();", "drawGroupsAgain.run();");
        // Answers that come together are drawn once, on each screen that waits for them.
        assertTrue(Sources.main("MainActivity").contains("private final Runnable groupsAgain = CategoryLive.gathered(drawGroupsAgain);"));
        assertTrue(Sources.main("GroupsActivity").contains("private final Runnable catsIn = CategoryLive.gathered(catsDraw);"));
        assertTrue(Sources.main("MultiView").contains("groupCats[0] = CategoryLive.gathered(() -> {"));
        ScreensTest.inOrder(Sources.method(Sources.main("CategoryLive"), "    static Runnable gathered(Runnable draw) {"), "App.MAIN.removeCallbacks(draw);", "App.MAIN.postDelayed(draw, GATHER_MS);");
        ScreensTest.inOrder(Sources.method(Sources.main("LiveRefresh"), "    static int categories("), "CategoryLive.refresh(", "if (n > 0 && channelsToo) LiveState.channelsComing();");

        String live = Sources.main("LiveState");
        ScreensTest.inOrder(Sources.method(live, "    static void categoriesCounted(int done, int total) {"),
                "ProgressPill.detail(I18n.t(\"Checking who's live…\"), COUNTED.categories(done, total));", "if (COUNTED.ended) ProgressPill.detailOver(I18n.t(\"Checking who's live…\"));");
        assertEquals("the plain count of categories isn't in the pill any more", 0, Sources.count(Sources.main("MainActivity") + live, "Categories.count("));
    }

    /** Search's category tiles sit in the strip Home's rows are, so the highlighted tile is drawn whole (it was cut off at the strip's edges). */
    @Test public void theHighlightedCategoryTileIsDrawnWhole() throws Exception {
        String ui = Sources.main("Ui"), search = Sources.main("SearchActivity");
        String strip = Sources.method(ui, "    static LinearLayout tileStrip(Context c, int padDp) {");
        // Neither the strip nor the row of tiles cuts a tile at its own edges, and the strip's padding isn't cut either.
        ScreensTest.inOrder(strip, "hs.setClipToPadding(false);", "hs.setClipChildren(false);", "hs.setPadding(pad, dp(c, 6), dp(c, 36), dp(c, 6));",
                "items.setClipChildren(false);", "hs.addView(items);", "return items;");
        ScreensTest.inOrder(Sources.method(ui, "    static LinearLayout row(Context c, LinearLayout parent, String title) {"),
                "LinearLayout items = tileStrip(c, 16);", "parent.addView((View) items.getParent());", "items.setTag(t);");
        assertEquals("one strip for every row of tiles", 1, Sources.count(ui, "hs.setClipChildren(false);"));
        ScreensTest.inOrder(Sources.method(search, "    protected void onCreate(Bundle b) {"), "catRow = Ui.tileStrip(this, 8);", "catRow.setTag(catTitle);",
                "col.addView((View) catRow.getParent());", "Ui.setRowVisible(catRow, false);");
        assertEquals("no strip of its own", 0, Sources.count(search, "catStrip"));
        // With no tiles the strip is hidden with its title: nothing empty to stop on.
        assertTrue(Sources.method(search, "    private void showCategories(List<Category> found, String title) {").contains("if (catTiles.show(found, this::focusSearch)) Ui.setRowVisible(catRow, !found.isEmpty());"));
        // The room a grown tile needs is the column's too.
        assertTrue(search.contains("col.setClipChildren(false);"));
    }

    /** Owner, 2026-12-24: "the following only filter should turn on/off categories you're following". */
    @Test public void followingOnlyTurnsYourCategoriesOnAndOff() throws Exception {
        String find = Sources.method(Sources.main("SearchActivity"), "    private void findCategories() {");
        // On: yours (named like what's typed). Off: none with nothing typed, the ones found by name otherwise.
        ScreensTest.inOrder(find, "if (followingOnly) {", "Categories.pictured(store, cats.mineNamed(q));", "showCategories(own, \"Categories you follow\");", "return;",
                "if (q.isEmpty()) {", "showCategories(java.util.Collections.emptyList(), \"Categories\");", "return;", "Browse.categoriesByViewers(q, providers);");
        assertEquals("yours aren't listed whenever nothing is typed any more", 0, Sources.count(find, "q.isEmpty() || followingOnly"));
        // The pop-up: one list of category rows, yours while Following only is on, with nothing typed too.
        String mv = Sources.main("MultiView");
        assertEquals("built once", 1, Sources.count(mv, "at.mine ? at.cats.mineNamed(at.q) : catsFound[0]"));
        assertTrue(mv.contains("if (at.mine && g == null && cat == null) listed += yourCategories.applyAsInt(rows);"));
        assertTrue(mv.contains("shown += yourCategories.applyAsInt(rows);"));
        // What Following only lists is the service chosen's, named like what's typed.
        Browse.Cats cats = new Browse.Cats();
        cats.mine = Arrays.asList(t("Chess"), k("Chess Pit"), t("Music"));
        cats.forService(Service.TWITCH);
        assertEquals(Arrays.asList(t("Chess"), t("Music")), cats.mineNamed(""));
        assertEquals(Arrays.asList(t("Chess")), cats.mineNamed("che"));
    }

    /** Owner, 2026-12-24: the search hints name categories where categories are found; a chosen category has its name over the pop-up's list. */
    @Test public void theSearchHintsNameCategories() throws Exception {
        String search = Sources.main("SearchActivity"), mv = Sources.main("MultiView"), texts = Sources.i18n();
        assertTrue(search.contains("field.setHint(I18n.t(\"Search channels, categories, or topics\"));"));
        assertTrue(mv.contains("}).search(\"Search streamers or categories…\", text -> {"));
        assertTrue(mv.contains("\"Press OK or ▲ to search streamers or categories\""));
        assertTrue(mv.contains("\"Followed live & past streams, or search streamers and categories\""));
        for (String gone : new String[]{"Search channels, games or topics", "Press OK or ▲ to search any streamer", "Followed live & past streams, or search any streamer"}) {
            assertFalse(gone, texts.contains("\n" + gone + "\t"));
            assertEquals(gone, 0, Sources.count(search + mv, "\"" + gone + "\""));
        }
        assertTrue("the box that only filters the channels you follow keeps its words", Sources.main("Ui").contains("}).search(\"Search any streamer…\", text -> {"));
        assertTrue(mv.contains("if (cat != null && !at.cats.menu()) rows.add(Sheet.Row.heading(I18n.f(\"%s on %s\", I18n.t(cat), Browse.categoryService(f).label)));"));
    }

    /** Owner, 2026-12-24: "when you search and select a category and press return, it should go to your previous screen". */
    @Test public void backReturnsToTheSearchACategoryWasChosenFrom() throws Exception {
        Browse.Trail trail = new Browse.Trail();
        assertNull("nothing was chosen: Back is the screen's own", trail.back("", Service.KICK, "Chess"));
        // "chess" typed with all services listed, Kick's Chess chosen: its streams show, with nothing typed.
        trail.chose("chess", null, null, k("Chess"));
        Browse.Chosen from = trail.back("", Service.KICK, "chess");
        assertEquals("chess", from.query);
        assertNull("all services again", from.filter);
        assertNull(from.category);
        assertEquals("the tile the highlight goes back to", k("Chess"), from.ref);
        assertNull("only once: the next Back leaves", trail.back("", Service.KICK, "Chess"));
        // One after the other: each Back undoes the last.
        trail.chose("chess", null, null, k("Chess"));
        trail.chose("", Service.KICK, "Chess", k("Slots"));
        assertEquals("Chess", trail.back("", Service.KICK, "Slots").category);
        assertEquals("chess", trail.back("", Service.KICK, "Chess").query);
        // Something else by now (another search, another service, the category dropped): nothing to go back to, now or later.
        trail.chose("chess", null, null, k("Chess"));
        assertNull("something is typed", trail.back("poker", Service.KICK, "Chess"));
        assertNull("and the way here is forgotten", trail.back("", Service.KICK, "Chess"));
        trail.chose("chess", null, null, k("Chess"));
        assertNull("another service's", trail.back("", Service.TWITCH, "Chess"));
        trail.chose("chess", null, null, k("Chess"));
        assertNull("cleared", trail.back("", Service.KICK, null));
        trail.chose("chess", null, null, k("Chess"));
        assertNull("another category", trail.back("", Service.KICK, "Slots"));

        String search = Sources.main("SearchActivity");
        ScreensTest.inOrder(Sources.method(search, "    private void browseCategory(String ref) {"), "final Service was = filter;", "final String had = cats.selected;", "boolean moved = toService(Category.service(ref));",
                "trail.chose(q, was, had, ref);", "if (!q.isEmpty()) field.setText(\"\");");
        ScreensTest.inOrder(Sources.method(search, "    private boolean backToSearch() {"), "Browse.Chosen from = trail.back(query(), Browse.categoryService(filter), cats.selected);", "if (from == null) return false;",
                "filter = from.filter;", "cats.forService(Browse.categoryService(filter));", "if (from.category != null) cats.choose(from.category);", "wantTile = from.ref;",
                "field.setText(from.query);", "main.removeCallbacks(runSearch);", "refreshAll();", "return true;");
        ScreensTest.inOrder(Sources.method(search, "    public boolean dispatchKeyEvent(KeyEvent e) {"), "if (Sheet.key(this, e)) return true;", "if (side.secondaryKey(e)) return true;", "hideKeyboard();",
                "if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0 && backToSearch()) {", "eatBackUp = true;", "return true;");
        ScreensTest.inOrder(Sources.method(search, "    private void showCategories(List<Category> found, String title) {"), "String want = wantTile;", "wantTile = null;", "catRow.findViewWithTag(want)", "tile.requestFocus();");
        // Chosen from a group's rows (the pop-up): Back picks the group again.
        Store.Group relax = new Store.Group();
        trail.chose("", null, null, relax, k("Chess"));
        assertSame(relax, trail.back("", Service.KICK, "Chess").group);
        trail.chose("chess", null, null, k("Chess"));
        assertNull("no group there", trail.back("", Service.KICK, "Chess").group);
        // The pop-up: Back undoes the category first, and only then closes.
        String mv = Sources.main("MultiView"), sheet = Sources.main("Sheet");
        ScreensTest.inOrder(Sources.method(sheet, "    private void back() {"), "if (backFirst != null && backFirst.getAsBoolean()) return;", "dismiss();");
        ScreensTest.inOrder(mv, "trail.chose(at.q, filterRef[0], at.cats.selected, groupRef[0], ref);", "groupRef[0] = null;", "at.cats.choose(Category.name(ref));", "listAgain.accept(\"\");",
                "})).backFirst(() -> {", "Browse.Chosen from = trail.back(at.q, Browse.categoryService(filterRef[0]), at.cats.selected);", "if (from == null) return false;", "filterRef[0] = from.filter;", "groupRef[0] = from.group;", "loadCats.run();",
                "if (from.category != null) at.cats.choose(from.category);", "listAgain.accept(from.query);", "return true;");
        // With the same words in the box nothing is typed to list again: it's listed there.
        ScreensTest.inOrder(mv, "final java.util.function.Consumer<String> listAgain = words -> {", "if (!words.contentEquals(s.searchBox().getText())) {", "s.searchBox().setText(words);", "return;", "runBrowse.run();", "s.refresh();");
    }

    /**
     * Owner, 2026-12-24: "followed cetegories don't show in groups on the website", "the following filters on the
     * website don't work for categories". The page's box and chips filter "Categories you follow" as they do the
     * channels: a name typed, a service, a group (or none).
     */
    @Test public void thePagesFiltersWorkForCategoriesToo() throws Exception {
        String page = Sources.page();
        ScreensTest.inOrder(page.substring(page.indexOf("function renderF(){")), "F.shown=list;",
                "var C=F.categories||[],cats=C.filter(function(c){return show=='all'&&!onlyF&&(!fsvc||c.service==fsvc)&&inGrp(c)&&(!q||c.name.toLowerCase().indexOf(q)>=0)});",
                // the line over the list counts both, and says when the filters leave fewer
                "$('fcount').textContent=of(list.length,F.follows.length,chans(F.follows.length))+(C.length?' · '+of(cats.length,C.length,many(C.length,'1 category','%d categories')):'');",
                "cl.innerHTML=cats.length?cats.map(function(c){", "editF({action:'category_group',category:this.dataset.c,group:this.dataset.g,in:\"+(!has)+\"})",
                ":C.length?\"<p class=muted>No categories match.</p>\":");
        assertTrue(page.contains("function of(n,all,said){return n==all?said:fmt('%1$s of %2$s',n,said)}"));
        // A service only categories are followed on has its chip, to filter to.
        assertTrue(page.contains("(F.categories||[]).forEach(function(c){if(!n[c.service])n[c.service]=[c.service,c.label,0]});"));
        store.followCategories(Arrays.asList(t("Chess")));
        assertEquals("Twitch", WebFollows.list().getJSONArray("categories").getJSONObject(0).getString("label"));
        // A category in a group passes the group's chip as a channel does: the same piece asks.
        assertTrue(page.contains("function inGrp(f){var g=f.groups||[];return !fgrp||(fgrp==NOGRP?!g.length:g.indexOf(fgrp)>=0)}"));
        // The box says it finds both, where categories are offered.
        assertTrue(page.contains("placeholder='{{F_SEARCH}}' oninput='renderF()'"));
        assertTrue(Sources.main("WebPage").contains("vars.put(\"F_SEARCH\", J.escHtml(WebWords.t(cats ? \"Search your channels and categories…\" : \"Search your channels…\")));"));
        // What the page reads them from: each category says its service as the channels do, and the groups it's in.
        assertTrue(Sources.main("WebFollows").contains("cats.put(new JSONObject().put(\"ref\", ref).put(\"name\", Category.name(ref)).put(\"service\", Category.service(ref).name()).put(\"label\", Category.service(ref).label).put(\"groups\", in));"));
        assertTrue(Sources.main("WebFollows").contains(".put(\"service\", f.service.name())"));
    }

    /** Typing with pauses on a remote: each pause's search of categories ran to its end, holding up the one for what's typed now. */
    @Test public void anEarlierTextsCategorySearchIsCancelled() throws Exception {
        String find = Sources.method(Sources.main("SearchActivity"), "    private void findCategories() {");
        ScreensTest.inOrder(find, "if (catJob != null) catJob.cancel(true);", "if (followingOnly) {", "catJob = io.submit(() -> {", "if (gen != catFindGen) return;", "Browse.categoriesByViewers(q, providers);");
        // Cancelled while the services are asked: how many watch isn't asked any more.
        int[] asked = {0};
        Thread.currentThread().interrupt();
        boolean went = Workers.asTheyFinish(Arrays.<java.util.concurrent.Callable<Integer>>asList(() -> asked[0]++, () -> asked[0]++), (sofar, failures, last) -> true);
        assertTrue("still marked as cancelled, so the next step stops too", Thread.interrupted());
        assertFalse(went);
    }

    /** Nothing on Home to ask about: the check counts none, and whoever waits for the categories isn't told twice. */
    @Test public void aCheckWithoutCategoriesAsksNobody() {
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        Store store = FakePrefs.store(app);
        int[] done = {0};
        LiveRefresh.wholeAt = 0;
        assertEquals(0, LiveRefresh.categories(store, Collections.emptyList(), true, false, () -> done[0]++));
        assertEquals("the caller goes on by itself", 0, done[0]);
        assertEquals("nothing was asked, so the next check still asks about all", 0, LiveRefresh.wholeAt);
    }
}

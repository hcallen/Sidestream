package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Website favicon discovery, fallback coverage across all 7 services, and app-wide badge wiring. */
public class ServiceIconsTest {
    @Test public void faviconLoadsRespectRetryWindowAndPixelBudget() throws Exception {
        ServiceIcons.Loads loads = new ServiceIcons.Loads();
        assertTrue(loads.start(Service.KICK, null, 1_000));
        loads.asks.done(Service.KICK, false, 1_000);
        assertFalse("failed a moment ago", loads.start(Service.KICK, null, 31_000));
        assertTrue("another service isn't held back", loads.start(Service.TWITCH, null, 31_000));
        assertTrue("a minute later", loads.start(Service.KICK, null, 61_000));
        String src = Sources.main("ServiceIcons");
        assertTrue(src.contains("ImageLoader.decode(data, 128, true)"));
        assertFalse(src.contains("!target.isAttachedToWindow()"));
        assertFalse(src.contains("!p.isAttachedToWindow()"));
    }

    @Test
    public void incompleteLinkTagsCannotBorrowAttributesFromTheNextTag() {
        String base = "https://example.com/";
        String malformed = "<link rel=icon href='/broken.png' ";
        assertNull(ServiceIcons.discoverIconUrl(malformed + "<meta charset=utf-8>", base));
        StringBuilder page = new StringBuilder();
        for (int i = 0; i < 10000; i++) page.append(malformed);
        page.append("<LINK rel=icon href='/working.png'>");
        assertEquals(base + "working.png", ServiceIcons.discoverIconUrl(page.toString(), base));
    }

    @Test
    public void discoversSharpestPngIconAndSkipsSvgOrData() {
        String html = "<html><head>"
                + "<link rel=\"shortcut icon\" href=\"/favicon.ico\">"
                + "<link rel=\"icon\" type=\"image/svg+xml\" href=\"/logo.svg\">"
                + "<link rel=\"icon\" href=\"data:image/png;base64,AAAA\">"
                + "<link rel=\"icon\" type=\"image/png\" sizes=\"32x32\" href=\"/icons/fav-32.png\">"
                + "<link rel=\"apple-touch-icon\" sizes=\"144x144\" href=\"/icons/touch-144.png\">"
                + "<link rel=\"icon\" type=\"image/png\" sizes=\"512x512\" href=\"/icons/huge-512.png\">"
                + "</head></html>";
        assertEquals("https://example.com/icons/touch-144.png",
                ServiceIcons.discoverIconUrl(html, "https://example.com/watch"));
    }

    @Test
    public void discoversRelativeAndSingleQuotedIconLinks() {
        String html = "<head><link rel='icon' href='assets/site.png' sizes='64x64'></head>";
        assertEquals("https://site.test/sub/assets/site.png",
                ServiceIcons.discoverIconUrl(html, "https://site.test/sub/page"));
    }

    @Test
    public void ignoresNonIconLinksAndEmptyHtml() {
        String html = "<head><link rel=\"stylesheet\" href=\"/app.css\"><link rel=\"icon\" href=\"/vec.svg\"></head>";
        assertNull(ServiceIcons.discoverIconUrl(html, "https://example.com/"));
        assertNull(ServiceIcons.discoverIconUrl("", "https://example.com/"));
        assertNull(ServiceIcons.discoverIconUrl(null, "https://example.com/"));
    }

    @Test
    public void everyServiceHasAWebsiteFaviconUrl() {
        for (Service s : Service.values()) {
            String url = SiteLinks.favicon(s);
            assertNotNull(s.name(), url);
            assertTrue(s.name() + " favicon must be https", url.startsWith("https://"));
        }
        // Services whose static fallback is .ico discover their sharper PNG from their homepage.
        assertNotNull(ServiceIcons.discoveryPage(Service.YOUTUBE));
        assertNotNull(ServiceIcons.discoveryPage(Service.TWITCH));
        assertNotNull(ServiceIcons.discoveryPage(Service.KICK));
        // Services with direct high-res PNG URLs skip homepage scraping.
        assertNull(ServiceIcons.discoveryPage(Service.RUMBLE));
        assertNull(ServiceIcons.discoveryPage(Service.BITCHUTE));
        assertNull(ServiceIcons.discoveryPage(Service.ODYSEE));
        assertNull(ServiceIcons.discoveryPage(Service.VAUGHN));
    }

    @Test
    public void appWideServiceBadgesUseFavicons() throws Exception {

        String ui = DriftTest.src("Ui.java");
        assertFalse("text serviceChip should be retired in favor of website favicons", ui.contains("serviceChip("));
        assertTrue(ui.contains("ServiceIcons.badge(c, s, TILE_ICON_DP, false)") && ui.contains("static final int TILE_ICON_DP = 14"));
        // 20 dp, by its name: the seek bar sizes its own from the same number (BarSizeTest).
        assertTrue(ui.contains("ServiceIcons.badge(c, s, SERVICE_ICON_DP, false)") && ui.contains("static final int SERVICE_ICON_DP = 20;"));
        assertTrue(DriftTest.src("SeekBar.java").contains("ServiceIcons.badge(c, video.service, Math.round(BarSize.sp(Ui.SERVICE_ICON_DP, k)), false)"));
        assertTrue(DriftTest.src("MainActivity.java").contains("GroupBar.servicePill(this, selected, "));
        assertTrue(DriftTest.src("GuideActivity.java").contains("GroupBar.servicePill(this, serviceFilter, "));
        assertTrue(DriftTest.src("GroupBar.java").contains("ServiceIcons.applyFilterIcon(pill, service, 16)"));
        assertTrue(DriftTest.src("SearchActivity.java").contains("ServiceIcons.applyFilterIcon(serviceBtn, filter, 16)"));
        assertTrue(DriftTest.src("GroupsActivity.java").contains("GroupBar.servicePill(this, serviceFilter, "));
        assertTrue(DriftTest.src("Sheet.java").contains("ServiceIcons.applyFilterIcon(tv, f.serviceIcon.get(), 16)"));
        assertTrue(DriftTest.src("PhoneLink.java").contains("route.startsWith(\"/favicon/\")"));
    }

    @Test public void startupOnlyPreloadsVisibleServices() throws Exception {
        assertTrue(Sources.main("Provider").contains("ServiceIcons.preloadShown()"));
        assertTrue(Sources.method(Sources.main("ServiceIcons"), "static void preloadShown()")
                .contains("Provider.shown(s) && cached(s) == null"));
    }

    @Test public void phoneFilterUsesFollowServiceLabelsAndSharedIcon() {
        String filter = Sources.page().substring(Sources.page().indexOf("function renderF()"), Sources.page().indexOf("var gc=$('fgchips')"));
        assertTrue(filter.contains("f.label"));
        assertTrue(filter.contains("svIcon(c[0])"));
        assertFalse(filter.contains("/favicon/"));
    }
}

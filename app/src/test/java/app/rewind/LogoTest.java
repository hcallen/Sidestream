package app.rewind;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The app's mark: with its tile for launchers and browser tabs, alone on the app's own dark screens and pages. */
public class LogoTest {
    /**
     * Owner, 2026-12-31: "the new logo isn't centered correctly". The icon's tile fades into the dark menu, and what
     * was left of it made the mark look too low.
     */
    @Test public void theLogoStandsWithoutItsTileOnDarkScreens() throws Exception {
        for (String file : new String[]{"SideBar", "MainActivity"}) {
            String src = Sources.main(file);
            assertTrue(file, src.contains("logo.setImageResource(R.drawable.logo);"));
            assertFalse(file, src.contains("R.mipmap.ic_launcher"));
        }
        String page = Sources.main("WebPage");
        assertEquals("on the page, while it reconnects, and where the code is asked for", 3, Sources.count(page, "src='{{K}}/logo.png'"));
        assertFalse("the tile is for the browser's tab only", page.contains("src='{{K}}/icon.png'"));
        assertTrue(page.contains("<link rel=icon type='image/png' href='{{K}}/icon.png'>"));
    }

    /** In the middle of its square, so whatever shows it (a menu, a launcher's circle) has it in the middle too. */
    @Test public void theMarkIsInTheMiddle() throws Exception {
        String mark = Sources.text(Sources.under("src/main/res/drawable/logo.xml"));
        float size = number(mark, "viewportWidth"), dx = number(mark, "translateX"), dy = number(mark, "translateY");
        assertEquals(size, number(mark, "viewportHeight"), 0);
        // Its big part starts at the left edge and is as tall as the mark; its small ones end at the right edge.
        Matcher big = Pattern.compile("pathData=\"M([\\d.]+),([\\d.]+) H[\\d.]+ a3,3 0 0 1 3,3 V([\\d.]+) .*? a(\\d+),").matcher(mark);
        Matcher small = Pattern.compile("pathData=\"M67,28 H([\\d.]+) a(\\d+),").matcher(mark);
        assertTrue(big.find() && small.find());
        float left = f(big, 1) - f(big, 4) + dx, right = f(small, 1) + f(small, 2) + dx, top = f(big, 2) + dy, bottom = f(big, 3) + 3 + dy;
        assertEquals("as much room on both sides", left, size - right, 0.01f);
        assertEquals("as much above as below", top, size - bottom, 0.01f);
        assertTrue(left > 0 && top > 0);
        // Launchers get it as a layer of its own over the tile's colours, to cut to their shape.
        String icon = Sources.text(Sources.under("src/main/res/mipmap-anydpi-v26/ic_launcher.xml"));
        ScreensTest.inOrder(icon, "<adaptive-icon", "<background android:drawable=\"@drawable/icon_back\"", "<foreground>", "android:drawable=\"@drawable/logo\"");
    }

    /**
     * Owner, 2026-12-31: on the website the logo is to the left of the title, the TV's lines under both, and all of it
     * lines up with the menu: it was "further left than the menu items".
     */
    @Test public void onTheWebsiteItLinesUpWithTheMenu() throws Exception {
        String page = Sources.main("WebPage"), wide = page.substring(0, page.indexOf("@media(max-width:820px)")), phone = page.substring(page.indexOf("@media(max-width:820px)"));
        assertTrue(wide.contains(".brand{display:flex;align-items:center;"));
        ScreensTest.inOrder(phone, "<div class=brand><img class=logo", "<b>Sidestream</b></div>", "<small class=dev>{{I_TV}} {{DEVICE}}</small>", "<small class='dev mi'>", "<div class=hint>");
        float border = css(wide, "nav a{", "border");
        for (String at : new String[]{wide, phone}) {
            String where = at == wide ? "computer" : "phone";
            float icons = border + sides(at, "nav a{");
            assertEquals(where + ": the mark, which starts 5/86 into its picture", icons, css(at, ".logo{", "margin-left") + css(at, ".logo{", "width") * 5 / 86, 0.5f);
            assertEquals(where + ": the TV's lines", icons, css(at, ".dev{", "padding-left"), 0);
        }
        assertEquals("the title is over the menu's names", border + sides(wide, "nav a{") + css(wide, "nav a i{", "width") + css(wide, "nav a{", "gap"),
                css(wide, ".logo{", "margin-left") + css(wide, ".logo{", "width") + css(wide, ".brand{", "gap"), 0.01f);
    }

    /** A length (px) in the page's rule that starts with {@code rule}. */
    private static float css(String page, String rule, String name) {
        Matcher m = Pattern.compile("(?:^|[}\\n])" + Pattern.quote(rule) + "[^}]*?\\b" + name + ":(\\d+)px").matcher(page);
        assertTrue(rule + name, m.find());
        return Float.parseFloat(m.group(1));
    }

    /** The padding at the sides, of "padding:9px 14px". */
    private static float sides(String page, String rule) {
        Matcher m = Pattern.compile("(?:^|[}\\n])" + Pattern.quote(rule) + "[^}]*?padding:\\d+px (\\d+)px").matcher(page);
        assertTrue(rule + "padding", m.find());
        return Float.parseFloat(m.group(1));
    }

    private static float number(String xml, String name) {
        Matcher m = Pattern.compile("android:" + name + "=\"(-?[\\d.]+)\"").matcher(xml);
        assertTrue(name, m.find());
        return Float.parseFloat(m.group(1));
    }

    private static float f(Matcher m, int group) {
        return Float.parseFloat(m.group(group));
    }
}

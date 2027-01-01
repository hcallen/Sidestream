package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** A picture before each Chat position and Chat width choice, so what it does shows at a glance (owner, 2026-12-21). */
public class ChatPicturesTest {
    private static final String N = "(-?[0-9.]+)";
    /** A solid rectangle (clockwise), optionally followed by its hole (the other way round): an outline. */
    private static final Pattern RECT = Pattern.compile("M" + N + "," + N + "H" + N + "V" + N + "H" + N + "z(M" + N + "," + N + "V" + N + "H" + N + "V" + N + "z)?");

    /** {left, top, right, bottom, 1 if it's an outline (the video), 0 if solid (chat)}. */
    private static List<float[]> shapes(String path) {
        List<float[]> out = new ArrayList<>();
        Matcher m = RECT.matcher(path);
        int at = 0;
        while (m.find()) {
            assertEquals("nothing but rectangles in " + path, at, m.start());
            at = m.end();
            out.add(new float[]{Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3)),
                    Float.parseFloat(m.group(4)), m.group(6) != null ? 1 : 0});
        }
        assertEquals(path.length(), at);
        return out;
    }

    private static float[] chat(String place) {
        float[] found = null;
        for (float[] s : shapes(Icons.chatPlace(place))) {
            if (s[4] == 0) {
                assertTrue("one chat block in " + place, found == null);
                found = s;
            }
        }
        assertTrue("a chat block in " + place, found != null);
        return found;
    }

    private static List<float[]> video(String place) {
        List<float[]> out = new ArrayList<>();
        for (float[] s : shapes(Icons.chatPlace(place))) if (s[4] == 1) out.add(s);
        return out;
    }

    @Test
    public void besideTheVideoChatIsOutsideItsOutline() {
        float[] c = chat("right"), v = video("right").get(0);
        assertTrue(c[0] > v[2]); // right of the video
        c = chat("left");
        v = video("left").get(0);
        assertTrue(c[2] < v[0]);
        for (String col : new String[]{"column-right", "column-left"}) {
            assertEquals(col + ": two streams stacked", 2, video(col).size());
            assertTrue(video(col).get(0)[3] <= video(col).get(1)[1]);
        }
        assertTrue(chat("column-right")[0] > video("column-right").get(0)[2]);
        assertTrue(chat("column-left")[2] < video("column-left").get(0)[0]);
    }

    @Test
    public void overTheVideoChatIsInsideTheWholeScreenWhereItFloats() {
        for (String p : ChatLayout.PLACES) {
            if (ChatLayout.isSide(p)) continue;
            List<float[]> v = video(p);
            assertEquals(p, 1, v.size());
            float[] screen = v.get(0), c = chat(p);
            assertTrue(p, c[0] > screen[0] && c[2] < screen[2] && c[1] > screen[1] && c[3] < screen[3]);
            float midX = (screen[0] + screen[2]) / 2, midY = (screen[1] + screen[3]) / 2, cx = (c[0] + c[2]) / 2, cy = (c[1] + c[3]) / 2;
            assertEquals(p, p.contains("right"), cx > midX);
            if (p.startsWith("top")) assertTrue(p, cy < midY);
            if (p.startsWith("bottom")) assertTrue(p, cy > midY);
        }
        // A side over the video is the full height; a corner about half.
        assertTrue(chat("right-over")[3] - chat("right-over")[1] > 1.5f * (chat("top-right")[3] - chat("top-right")[1]));
    }

    @Test
    public void everyChoiceLooksDifferent() {
        Set<String> seen = new HashSet<>();
        for (String p : ChatLayout.PLACES) assertTrue(p, seen.add(Icons.chatPlace(p)));
        assertTrue(seen.add(Icons.chatPlace("column-right")));
        assertTrue(seen.add(Icons.chatPlace("column-left")));
        float last = 0;
        for (String w : ChatLayout.sizeIcons()) {
            assertTrue(seen.add(w));
            float[] c = null;
            for (float[] s : shapes(w)) if (s[4] == 0) c = s;
            assertTrue("wider each step", c[2] - c[0] > last + 1.5f);
            last = c[2] - c[0];
        }
    }

    /** The TV's menus, its Settings and the phone page all show them, in their choices' order. */
    @Test
    public void shownWhereverChatPlaceAndWidthArePicked() throws Exception {
        String menu = Sources.main("ChatMenu");
        assertTrue(menu.contains("ChatLayout.menuLabels(), ChatLayout.menuIcons(), ChatLayout.menuIndex(v.store)"));
        assertTrue(menu.contains("ChatLayout.sizeLabels(), ChatLayout.sizeIcons(), v.store.chatArea()"));
        String tv = Sources.main("SettingsActivity");
        assertTrue(tv.contains("ChatLayout.labels(), ChatLayout.icons(ChatLayout.PLACES),"));
        assertTrue(tv.contains("ChatLayout.sizeLabels(), ChatLayout.sizeIcons(), store.chatArea()"));
        String page = Sources.main("WebSettings");
        assertTrue(page.contains("new String[]{ChatLayout.PLACES[i], posLabels[i], posIcons[i]}"));
        assertTrue(page.contains("new String[]{String.valueOf(i), sizeLabels[i], sizeIcons[i]}"));
        assertTrue(page.contains("if (op.length > 2) one.put(op.length > 3 ? Icons.svg(op[2], op[3]) : Icons.svg(op[2]));"));
        String js = Sources.main("WebPage");
        assertTrue("the picture follows the choice", js.contains("p.innerHTML=op.getAttribute('data-ic')"));
        // One choice list draws them: its rows put the picture after the tick.
        String ui = Sources.method(DriftTest.src("Ui.java"), "    private static Sheet choiceSheet(Activity a, View anchor,");
        assertTrue(ui.contains("rows.add(swatches != null ? r.iconFirst(Icons.DOT).tint(swatches[i]) : icons == null ? r : r.iconFirst(icons[i]));"));
        assertEquals(ChatLayout.menuLabels().length, ChatLayout.menuIcons().length);
    }

    /**
     * Every other position choice has its picture too (Stream health, Chat stats, Device status: owner, 2026-12-22): a
     * panel in the corner it names, wherever a corner is picked (Settings, the menu while watching, the phone page).
     */
    @Test
    public void everyCornerChoiceShowsItsCorner() throws Exception {
        String[] icons = StreamHealth.cornerIcons();
        assertEquals(StreamHealth.CORNERS.length, icons.length);
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < icons.length; i++) {
            String corner = StreamHealth.CORNERS[i];
            assertTrue(corner + " has its own picture", seen.add(icons[i]));
            float[] screen = null, panel = null;
            for (float[] s : shapes(icons[i])) {
                if (s[4] == 1) screen = s;
                else panel = s;
            }
            assertEquals("the screen and one panel", 2, shapes(icons[i]).size());
            float midX = (screen[0] + screen[2]) / 2, midY = (screen[1] + screen[3]) / 2;
            assertTrue(corner + ": inside the screen", panel[0] > screen[0] && panel[2] < screen[2] && panel[1] > screen[1] && panel[3] < screen[3]);
            assertEquals(corner, corner.endsWith("left"), (panel[0] + panel[2]) / 2 < midX);
            assertEquals(corner, corner.startsWith("top"), (panel[1] + panel[3]) / 2 < midY);
        }
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "private void cornerRow(").contains("StreamHealth.CORNER_NAMES, StreamHealth.cornerIcons(),"));
        assertTrue("while watching", Sources.method(Sources.main("StreamHealth"), "static Sheet.Row cornerRow(").contains("Ui.choiceSheet(a, title, CORNER_NAMES, cornerIcons(),"));
        assertTrue("the phone page", Sources.method(Sources.main("WebSettings"), "private static String[][] cornerOpts()").contains("new String[]{StreamHealth.CORNERS[i], StreamHealth.CORNER_NAMES[i], icons[i]}"));
        // Each of the three corner settings is offered through those: none lists its corners by itself.
        assertEquals(3, Sources.count(Sources.main("SettingsActivity"), "cornerRow(\""));
        assertEquals(3, Sources.count(Sources.main("WebSettings"), "cornerOpts(), s::"));
    }

    /**
     * Multi-view's Layout choices have pictures too (owner, 2026-12-22): every stream an outline where that layout
     * puts it, by the rectangles the layout itself uses.
     */
    @Test
    public void everyMultiViewLayoutShowsWhereTheStreamsGo() throws Exception {
        for (int n = 2; n <= MultiView.MAX; n++) { // every count the Layout row is offered for
            String[] icons = MultiView.layoutIcons(n);
            assertEquals(n + " streams: one picture for each choice", MultiView.layouts(n).length, icons.length);
            Set<String> seen = new HashSet<>();
            for (String icon : icons) {
                assertTrue(n + ": each looks different", seen.add(icon));
                List<float[]> tiles = shapes(icon);
                assertEquals("every stream is drawn", n, tiles.size());
                for (float[] t : tiles) {
                    assertEquals("a stream is an outline, as the video is in the chat pictures", 1f, t[4], 0);
                    assertTrue("on the screen", t[0] >= 1 && t[2] <= 23 && t[1] >= 4 && t[3] <= 20);
                    assertTrue("big enough to show as an outline (its line is 1.6 wide on each side)", t[2] - t[0] > 4 && t[3] - t[1] > 4);
                }
                for (int i = 0; i < n; i++)
                    for (int j = i + 1; j < n; j++) {
                        float[] a = tiles.get(i), b = tiles.get(j);
                        assertTrue("no two overlap", a[2] <= b[0] || b[2] <= a[0] || a[3] <= b[1] || b[3] <= a[1]);
                    }
            }
            // Focus, the last choice: the first stream large on the left, the others in a column to its right.
            List<float[]> focus = shapes(icons[icons.length - 1]);
            float[] large = focus.get(0);
            for (int i = 1; i < n; i++) {
                float[] small = focus.get(i);
                assertTrue(small[0] >= large[2] && small[2] - small[0] < (large[2] - large[0]) / 2);
            }
        }
        // Two streams: stacked first, then side by side.
        List<float[]> stacked = shapes(MultiView.layoutIcons(2)[0]), beside = shapes(MultiView.layoutIcons(2)[1]);
        assertTrue("one above the other", stacked.get(1)[1] >= stacked.get(0)[3] && stacked.get(0)[0] == stacked.get(1)[0]);
        assertTrue("side by side", beside.get(1)[0] >= beside.get(0)[2] && beside.get(0)[1] == beside.get(1)[1]);
        // Four in a grid: two rows of two equal tiles.
        List<float[]> four = shapes(MultiView.layoutIcons(4)[0]);
        assertEquals(four.get(0)[1], four.get(1)[1], 0.01f);
        assertEquals(four.get(0)[0], four.get(2)[0], 0.01f);
        assertEquals(four.get(0)[2] - four.get(0)[0], four.get(3)[2] - four.get(3)[0], 0.11f);
        // The pictures and the screen go by the same rectangles, and the menu shows them.
        String mv = Sources.main("MultiView");
        assertTrue(Sources.method(mv, "private int[][] rectsIn(int rw, int rh)").contains("return gridRects(n, store.multiSideBySide(), rw, rh);"));
        assertTrue(mv.contains("Ui.choiceSheet(this, \"Layout\", layouts, layoutIcons(n), layoutIndex(), i -> {"));
        // OK on Layout opens its own list of every choice (owner, 2026-12-22): the row never flips the layout in place,
        // so it isn't one of the rows that act and stay (their last argument is true), and Back returns to the menu.
        String row = mv.substring(mv.indexOf("rows.add(new Sheet.Row(\"📐  Layout\", layouts[layoutIndex()], () -> Ui.choiceSheet("));
        row = row.substring(0, row.indexOf("if (mergingChats()"));
        assertTrue(row.trim().endsWith("}, () -> s.reopenMenu(\"📐\")), false).opens());"));
        assertEquals("the layout is set in one place, by the choice picked", 1, Sources.count(mv, "store.setMultiFocus(focus);"));
        assertFalse(mv.contains("focusLayout = !focusLayout"));
    }

    /** A row whose picture changed is drawn again; the same picture isn't. */
    @Test
    public void aRowIsRedrawnOnlyWhenItsPictureChanges() {
        Sheet.Row a = new Sheet.Row("✓  Small", null, null, false).iconFirst(Icons.chatWidth(0.20f));
        Sheet.Row same = new Sheet.Row("✓  Small", null, null, false).iconFirst(Icons.chatWidth(0.20f));
        Sheet.Row other = new Sheet.Row("✓  Small", null, null, false).iconFirst(Icons.chatWidth(0.40f));
        assertTrue(a.sameView(same));
        assertFalse(a.sameView(other));
    }
}

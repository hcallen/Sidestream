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
        assertTrue(page.contains("if (op.length > 2) one.put(Icons.svg(op[2]));"));
        String js = Sources.main("WebPage");
        assertTrue("the picture follows the choice", js.contains("p.innerHTML=op.getAttribute('data-ic')"));
        // One choice list draws them: its rows put the picture after the tick.
        String ui = Sources.method(DriftTest.src("Ui.java"), "    private static void choiceSheet(Activity a, View anchor,");
        assertTrue(ui.contains("rows.add(icons == null ? r : r.iconFirst(icons[i]));"));
        assertEquals(ChatLayout.menuLabels().length, ChatLayout.menuIcons().length);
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

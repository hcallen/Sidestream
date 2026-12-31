package app.rewind;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The app's texts came in eighteen sizes, from 9 to 44. They share six now (owner, 2026-12-29: five or six): {@link Sp}. */
public class SizesTest {
    /** The size given to each text the app makes, in one file's code. */
    private static List<String> sizes(String source, boolean ui) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile((ui ? "(?<![\\w.])" : "\\bUi\\.") + "(?:text|rawText|keys|value|initial|serviceLabel)\\(").matcher(source);
        while (m.find()) {
            List<String> given = given(source, m.end());
            if (given.size() > 2) out.add(given.get(2));
        }
        m = Pattern.compile("\\.setTextSize\\(").matcher(source);
        while (m.find()) {
            List<String> given = given(source, m.end());
            out.add(given.get(given.size() - 1)); // after its unit, if it has one
        }
        return out;
    }

    /** What a call is given, from after its opening bracket; commas inside brackets and quotes don't part anything. */
    private static List<String> given(String s, int from) {
        List<String> out = new ArrayList<>();
        int depth = 0, start = from;
        boolean quoted = false;
        for (int i = from; ; i++) {
            char c = s.charAt(i);
            if (quoted) {
                if (c == '\\') i++;
                else if (c == '"') quoted = false;
            } else if (c == '"') quoted = true;
            else if (c == '\'') i = s.indexOf('\'', s.charAt(i + 1) == '\\' ? i + 3 : i + 2);
            else if (c == '(' || c == '{' || c == '[') depth++;
            else if (depth > 0 && (c == ')' || c == '}' || c == ']')) depth--;
            else if (depth == 0 && (c == ',' || c == ')')) {
                out.add(s.substring(start, i).trim());
                if (c == ')') return out;
                start = i + 1;
            }
        }
    }

    @Test public void aSizeGivenWithItsUnitIsSeenToo() {
        assertEquals(java.util.Arrays.asList("19", "Sp.TEXT"), sizes("t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19); t.setTextSize(Sp.TEXT);", false));
    }

    @Test public void everyTextHasOneOfTheSixSizes() throws Exception {
        List<String> loose = new ArrayList<>();
        TreeSet<String> used = new TreeSet<>();
        for (File f : Sources.mainFiles()) {
            String file = f.getName().replace(".java", "");
            for (String size : sizes(Sources.text(f), file.equals("Ui"))) {
                Matcher named = Pattern.compile("\\bSp\\.([A-Z]+)").matcher(size);
                while (named.find()) used.add(named.group(1));
                if (size.replaceAll("\\bSp\\.[A-Z]+", "").matches(".*(?<![\\w.])\\d.*")) loose.add(file + " " + size);
            }
        }
        // What is read as a picture: two codes to copy off the TV, the letters in a missing picture's place, and the
        // signs Badges and ServiceIcons draw, as big as the picture they stand for.
        assertEquals(Arrays.asList("Badges px * (n <= 1 ? 0.55f : n == 2 ? 0.42f : 0.32f)", "Badges text.length() > 1 ? 14 : 18", "ChannelPage 72", "CodeLogin 44", "GroupsActivity i == 0 ? 40 : 22",
                "ServiceIcons Math.max(9, sizeDp * 0.5f)", "Sheet 30", "Ui sizeDp / 2.6f"), loose);
        assertEquals("none is there for nothing", new TreeSet<>(Arrays.asList("LABEL", "SMALL", "TEXT", "NAME", "HEAD", "TITLE")), used);
    }

    /** Far enough apart to tell one from the next across a room, and none smaller than the smallest was meant to be read. */
    @Test public void theSizesAreTellableApart() {
        int[] all = {Sp.LABEL, Sp.SMALL, Sp.TEXT, Sp.NAME, Sp.HEAD, Sp.TITLE};
        assertEquals(11, all[0]);
        for (int i = 1; i < all.length; i++) assertTrue(all[i] - all[i - 1] >= 2);
    }

    @Test public void theSizeIsFoundAmongWhatACallIsGiven() {
        assertEquals(Arrays.asList("17", "Sp.TEXT", "9"), sizes("Ui.text(this, f(1, 2), 17, c); Ui.keys(a, \"x, (y\", Sp.TEXT, d); t.setTextSize(9); text(a, b, 5)", false));
    }
}

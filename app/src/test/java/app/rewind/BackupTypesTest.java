package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * A backup may only bring a setting back as the kind of value Sidestream reads it as. One saved as text
 * where the app reads an on/off or a number would be restored fine and then crash every screen that
 * reads it, until the app's data is cleared.
 */
public class BackupTypesTest {
    /** Every setting read or written anywhere as an on/off, a number, text or a list, with the kind the code uses. */
    private static Map<String, String> typedSettings() throws Exception {
        Map<String, String> kinds = new TreeMap<>();
        Matcher m = Pattern.compile("(?:\\bsettings|getSharedPreferences\\(\"settings\",[^)]*\\))(?:\\.edit\\(\\))?"
                + "\\.(?:get|put)(Boolean|Int|Long|Float|StringSet|String)\\(\"([A-Za-z_]+)\"").matcher(Sources.allMain());
        while (m.find()) {
            String kind = m.group(1).equals("Boolean") ? "b" : m.group(1).equals("Int") ? "i" : m.group(1).equals("Long") ? "l"
                    : m.group(1).equals("Float") ? "f" : m.group(1).equals("String") ? "s" : "set";
            String before = kinds.put(m.group(2), kind);
            assertTrue(m.group(2) + " is read as two kinds", before == null || before.equals(kind));
        }
        return kinds;
    }

    private static Object sample(String kind) {
        switch (kind) {
            case "b": return Boolean.TRUE;
            case "i": return 3;
            case "l": return 3L;
            case "f": return 1.5;
            case "s": return "a";
            default: return new JSONArray().put("a");
        }
    }

    @Test
    public void everyTypedSettingIsRestoredOnlyAsItsOwnKind() throws Exception {
        Map<String, String> kinds = typedSettings();
        assertTrue("found only " + kinds.size(), kinds.size() >= 40); // the scan itself still works
        assertTrue(kinds.containsKey("chatAvatars") && kinds.containsKey("homeHidden") && kinds.containsKey("catchUpSpeed")
                && "s".equals(kinds.get("followSort")));
        for (Map.Entry<String, String> e : kinds.entrySet()) {
            String key = e.getKey(), kind = e.getValue();
            assertTrue(key + " as itself", Backup.valid("settings", key, kind, sample(kind)));
            if (!kind.equals("s")) assertFalse(key + " as text", Backup.valid("settings", key, "s", "true"));
            String other = kind.equals("b") ? "i" : "b";
            assertFalse(key + " as another kind", Backup.valid("settings", key, other, sample(other)));
        }
    }

    /**
     * Saved lists are JSON as text inside the backup's own JSON, so the check of the whole file doesn't see into them:
     * one nested too deep closed Sidestream while restoring, or each time a screen read it afterwards.
     */
    @Test
    public void aSavedListNestedTooDeepIsRefused() throws Exception {
        android.content.Context before = Provider.app;
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        try {
            app.file("settings").edit().putString("language", "de").apply();
            String deep = "[".repeat(100_000);
            for (String[] at : new String[][]{{"follows", "local"}, {"follows", "groups"}, {"progress", "TWITCH:1"}, {"settings", "bookmarks"}}) {
                JSONObject o = new JSONObject().put("app", Backup.APP).put("settings", new JSONObject()).put("follows", new JSONObject()).put("progress", new JSONObject());
                o.getJSONObject(at[0]).put(at[1], new JSONObject().put("t", "s").put("v", at[0].equals("progress") ? "{\"a\":" + deep : deep));
                assertFalse("not seen from outside", PhoneGuard.tooDeep(o.toString()));
                Exception e = assertThrows(at[1], Exception.class, () -> Backup.restore(o));
                assertEquals("Invalid value in " + at[0], e.getMessage());
            }
            assertEquals("nothing was restored", "de", app.file("settings").getString("language", ""));
        } finally {
            Provider.app = before;
        }
    }
}

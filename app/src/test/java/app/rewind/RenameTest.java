package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.util.regex.Pattern;

/** Rewind became Sidestream in 1.5.0: nothing shown says the old name, and TVs, bookmarks and backups from before still work. */
public class RenameTest {
    /** Saved bookmarks, and TVs still on Rewind, open the page under its first path; the new one answers the same. */
    @Test
    public void thePhonePageAnswersUnderBothNames() throws Exception {
        for (String name : new String[]{"/sidestream", "/rewind"}) {
            assertEquals("", PhoneGuard.route(name));
            assertEquals("/", PhoneGuard.route(name + "/"));
            assertEquals("/now", PhoneGuard.route(name + "/now"));
            assertEquals("/favicon/kick", PhoneGuard.route(name + "/favicon/kick"));
        }
        assertEquals("the page gives out the new address", "sidestream", PhoneLink.KEY);
        assertTrue("the server asks it", Sources.method(Sources.main("PhoneLink"), "    private static void respond(").contains("String route = PhoneGuard.route(path);"));
        String page = Sources.main("WebPage"); // "Open" beside another TV, which may be on an older version
        assertTrue(page.contains("p.port+\"/{{FIRST_KEY}}'") && page.contains("vars.put(\"FIRST_KEY\", PhoneLink.FIRST_KEY)"));
        assertNull(PhoneGuard.route("/"));
        assertNull(PhoneGuard.route("/rewinder"));
        assertNull(PhoneGuard.route("/sidestreams/now"));
        assertNull(PhoneGuard.route("/other/rewind/now"));
    }

    /** Rewind 1.4.5 and older refuse a backup, or a TV, that doesn't say exactly "Rewind"; their own backups say it too. */
    @Test
    public void backupsAndTvSyncStillMatchOlderVersions() throws Exception {
        assertEquals("Rewind", Backup.APP);
        String backup = Sources.main("Backup"), sync = Sources.main("TvSync");
        assertEquals("a backup says so", 1, Sources.count(backup, "put(\"app\", APP)"));
        assertEquals("restoring checks it", 1, Sources.count(backup, "!APP.equals(o.optString(\"app\"))"));
        assertEquals("hello says so", 1, Sources.count(sync, "put(\"app\", Backup.APP)"));
        assertEquals("finding a TV and taking its offer check it", 2, Sources.count(sync, "!Backup.APP.equals("));
        // An older TV only knows the page's first path, so that's the one asked of another TV.
        assertEquals("rewind", PhoneLink.FIRST_KEY);
        assertEquals("hello", 1, Sources.count(sync, "port + \"/\" + PhoneLink.FIRST_KEY + \"/hello\""));
        assertEquals("an offer and a request to copy", 1, Sources.count(sync, "port + \"/\" + PhoneLink.FIRST_KEY + route"));
        assertEquals("and no other address", 2, Sources.count(sync, "\"http://\""));
    }

    /** The old name is left only where it means going back ("Rewind & fast-forward"), or where older versions look for it. */
    @Test
    public void nothingShownSaysTheOldName() throws Exception {
        Pattern old = Pattern.compile("\\bRewind\\b");
        int looked = 0;
        for (File f : Sources.mainFiles()) {
            for (String line : Sources.text(f).split("\n")) {
                String t = line.trim();
                if (t.startsWith("*") || t.startsWith("//") || t.startsWith("/*")) continue;
                looked++;
                String rest = t.replace("Rewind & fast-forward", "");
                if (f.getName().equals("Backup.java")) rest = rest.replace("String APP = \"Rewind\"", "");
                assertFalse(f.getName() + ": " + t, old.matcher(rest).find());
            }
        }
        assertTrue("the code was read", looked > 10_000);
        for (String row : Sources.i18n().split("\n"))
            if (!row.startsWith("Rewind & fast-forward\t")) assertFalse(row, row.contains("Rewind"));
        assertTrue(Sources.manifest().contains("android:label=\"Sidestream\""));
    }
}

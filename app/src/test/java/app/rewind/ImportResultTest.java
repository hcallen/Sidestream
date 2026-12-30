package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

/**
 * What an import or a transfer says when it ends: built from translated templates (so every part has a row),
 * and whether it worked travels beside the words, so a translated message still clears the box or reloads.
 */
public class ImportResultTest {
    @Test
    public void namesNotFound() {
        assertEquals("Couldn't find that Rumble channel. Not found on Rumble: nobody.",
                Importer.notFound(Service.RUMBLE, Collections.singletonList("nobody"), true));
        assertEquals("Couldn't find those Twitch channels. Not found on Twitch: a, b.",
                Importer.notFound(Service.TWITCH, Arrays.asList("a", "b"), true));
        assertEquals("Not found on Kick: x.", Importer.notFound(Service.KICK, Collections.singletonList("x"), false));
        assertEquals("", Importer.notFound(Service.KICK, Collections.emptyList(), false)); // all found: nothing added
    }

    @Test
    public void addedSentenceKeepsTheResult() {
        Outcome done = Outcome.done("Imported 2 channels.");
        Outcome more = done.plus("Not found on Kick: x.");
        assertEquals("Imported 2 channels. Not found on Kick: x.", more.text);
        assertTrue(more.ok); // some were added: the box is cleared even though one name was missing
        assertSame(done, done.plus(""));
        assertFalse(Outcome.failed("No channels found in what you pasted.").plus("x").ok);
    }

    /** Success is read from the flag, never from the English words a translation replaces. */
    @Test
    public void noCallerReadsTheWords() throws Exception {
        String all = Sources.allMain();
        assertFalse(all.contains("startsWith(\"Imported\")"));
        assertFalse(all.contains("startsWith(\"All\")"));
        assertFalse(all.contains("startsWith(\"Copied\")"));
        assertFalse(all.contains("indexOf('Copied')")); // the phone page's script
        // Each caller goes by the flag: the TV's add box, the TV's transfer, the phone page's copy.
        assertTrue(Sources.main("SettingsActivity").contains("if (!done.ok) return;"));
        assertTrue(Sources.main("TvSync").contains("done.ok"));
        String sync = Sources.main("PhoneLink");
        sync = sync.substring(sync.indexOf("case \"/sync\":"), sync.indexOf("default:", sync.indexOf("case \"/sync\":")));
        assertTrue(sync.contains("if (!copied.ok) status = \"502 Bad Gateway\";"));
        // …which the page reads from the answer's status, and reloads only then.
        assertTrue(Sources.main("WebPage").contains("if(!push&&r.ok)setTimeout(function(){location.reload()},1200)"));
    }

    @Test
    public void everyPieceHasARow() throws Exception {
        String tsv = Sources.i18n();
        for (String key : new String[]{"Imported %s.", "Imported %s (%d already followed).", "All %d channels were already followed.",
                "Couldn't find that %s channel.", "Couldn't find those %s channels.", "Not found on %s: %s.",
                "Copied %d items from %s. Sidestream will reload.", "Transfer declined on %s.", "another TV"})
            assertTrue(key, tsv.contains("\n" + key + "\t"));
    }

    /** FreeTube's .db has one JSON object per line, a profile each: a channel only a later line has is imported too. */
    @Test
    public void everyLineOfAFreeTubeFileIsRead() {
        String a = "UCaaaaaaaaaaaaaaaaaaaaaa", b = "UCbbbbbbbbbbbbbbbbbbbbbb", c = "UCcccccccccccccccccccccc";
        String first = "{\"_id\":\"allChannels\",\"name\":\"All Channels\",\"subscriptions\":[{\"id\":\"" + a + "\",\"name\":\"Ann\",\"thumbnail\":\"https://example.com/a.jpg\"}]}";
        String second = "{\"_id\":\"x1\",\"name\":\"Music\",\"subscriptions\":[{\"id\":\"" + a + "\",\"name\":\"Ann again\"},{\"id\":\"" + b + "\",\"name\":\"Bob\"}]}";
        String third = "{\"_id\":\"x2\",\"name\":\"Chess\",\"subscriptions\":[{\"id\":\"" + c + "\",\"name\":\"Cy\"}]}";
        assertEquals(Arrays.asList("Ann", "Bob", "Cy"), youTubeNames(first + "\n" + second + "\r\n\n" + third + "\n"));
        assertEquals("a broken line leaves the others", Arrays.asList("Ann", "Cy"), youTubeNames(first + "\n{\"subscriptions\":[{\n" + third));
        assertEquals("one object over several lines, as other apps write it", Arrays.asList("Ann"), youTubeNames(first.replace(",", ",\n  ")));
        assertEquals("a list", Arrays.asList("Ann", "Cy"), youTubeNames("[" + first + ",\n" + third + "]"));
        // FreeTube adds a changed profile as a new line and a deleted one as a marked line: the last word counts.
        String secondNow = "{\"_id\":\"x1\",\"name\":\"Music\",\"subscriptions\":[{\"id\":\"" + a + "\",\"name\":\"Ann\"}]}";
        assertEquals("Bob was unsubscribed since", Arrays.asList("Ann", "Cy"), youTubeNames(first + "\n" + second + "\n" + third + "\n" + secondNow));
        assertEquals("the Chess profile was deleted", Arrays.asList("Ann", "Bob"), youTubeNames(first + "\n" + second + "\n" + third + "\n{\"$$deleted\":true,\"_id\":\"x2\"}"));
        assertEquals("and with a broken line among them", Arrays.asList("Ann"), youTubeNames(first + "\n" + second + "\n{\"subscriptions\":[{\n" + secondNow));
    }

    private static java.util.List<String> youTubeNames(String text) {
        java.util.Map<String, Channel> found = new java.util.LinkedHashMap<>();
        assertTrue(Importer.parseYouTubeJson(text, found));
        java.util.List<String> names = new java.util.ArrayList<>();
        for (Channel c : found.values()) names.add(c.name);
        return names;
    }
}

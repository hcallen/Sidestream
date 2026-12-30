package app.rewind;

import org.junit.Test;

/** The phone page's script runs: one syntax slip (a Java rename reaching it) would kill the remote, settings and sync. */
public class PhonePageScriptTest {
    @Test public void cachedTemplateNeverReusesOrExpandsUserValues() {
        String first = WebPage.render(java.util.Collections.singletonMap("K", "demo$1{{DEVICE}}"));
        String second = WebPage.render(java.util.Collections.singletonMap("K", "other"));
        org.junit.Assert.assertTrue(first.contains("demo$1{{DEVICE}}/icon.png"));
        org.junit.Assert.assertTrue(second.contains("other/icon.png"));
        org.junit.Assert.assertFalse(second.contains("demo$1"));
    }

    @Test public void pageScriptParsesAndEscapes() throws Exception {
        // The sites Links knows, by its patterns ("^kick\\.com/…") and Twitch's own for a past stream.
        java.util.Set<String> sites = new java.util.TreeSet<>();
        java.util.regex.Matcher pattern = java.util.regex.Pattern.compile("Pattern\\.compile\\(\"\\^(.*)\"\\)").matcher(Sources.main("Links") + Sources.main("TwitchProvider"));
        while (pattern.find()) {
            java.util.regex.Matcher site = java.util.regex.Pattern.compile("(\\w+)\\\\\\\\\\.(com|tv|be|live)\\b").matcher(pattern.group(1));
            while (site.find()) sites.add(site.group(1) + "." + site.group(2));
        }
        org.junit.Assert.assertTrue(sites.toString(), sites.containsAll(java.util.Arrays.asList("bitchute.com", "kick.com", "odysee.com", "rumble.com", "twitch.tv", "vaughn.live", "vaughnlive.tv", "youtu.be", "youtube.com")));
        EmbedTest.runScript("/phone-page.js", Sources.page(), new org.json.JSONArray(sites).toString());
    }
}

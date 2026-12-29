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
        EmbedTest.runScript("/phone-page.js", Sources.page());
    }
}

package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.After;
import org.junit.Test;

/** Who may use the companion website: off until it's turned on on the TV, which then asks for a code unless that's turned off (owner, 2026-12-29). */
public class WebAccessTest {
    private final FakePrefs saved = new FakePrefs();
    private final AtomicLong now = new AtomicLong(1_000_000);
    private final WebAccess web = new WebAccess(saved, now::get);
    private final android.content.Context appBefore = Provider.app;

    @After
    public void appBack() {
        Provider.app = appBefore;
        WebWords.forget();
    }

    /** One that lets everybody in: turned on, no code. */
    static WebAccess open() {
        WebAccess w = new WebAccess(new FakePrefs(), () -> 0);
        w.turnSite(true);
        w.turnCode(false);
        return w;
    }

    private String wrongCode() {
        return web.code.equals("123456") ? "654321" : "123456";
    }

    /** What a browser sends back of a cookie it was given. */
    private static String cookie(String given) {
        return given.substring(0, given.indexOf(';'));
    }

    // ---------------- the switches and the code ----------------

    @Test
    public void offAtFirstAndTurnedOnItAsksForTheCode() {
        assertFalse(web.siteOn());
        assertEquals(WebAccess.Door.OFF, web.door(null));
        web.turnSite(true);
        assertTrue(web.codeOn());
        assertEquals(WebAccess.Door.LOCKED, web.door(null));
        web.turnCode(false);
        assertEquals("no code when that's turned off", WebAccess.Door.OPEN, web.door(null));
        web.turnSite(false);
        assertEquals(WebAccess.Door.OFF, web.door(null));
        web.turnSite(true);
        assertEquals("and that choice stays", WebAccess.Door.OPEN, web.door(null));
    }

    @Test
    public void theCodeIsEnteredOncePerBrowser() {
        web.turnSite(true);
        web.turnCode(true);
        assertTrue(web.code, web.code.matches("\\d{6}"));
        assertEquals(WebAccess.Door.LOCKED, web.door(null));
        assertNull(web.enter(wrongCode()));
        String phone = cookie(web.enter(web.code));
        assertEquals(WebAccess.Door.OPEN, web.door(phone));
        assertEquals("among other cookies", WebAccess.Door.OPEN, web.door("a=b; " + phone + "; c=d"));
        assertEquals("another browser", WebAccess.Door.LOCKED, web.door("sidestream=0123456789abcdef0123456789abcdef"));
        assertEquals("the code itself is no key", WebAccess.Door.LOCKED, web.door("sidestream=" + web.code));
        assertNotEquals("each browser has its own", phone, cookie(web.enter(web.code)));

        WebAccess restarted = new WebAccess(saved, now::get);
        assertEquals("remembered when Sidestream starts again", WebAccess.Door.OPEN, restarted.door(phone));
        assertFalse("the TV keeps no key a browser could be imitated with", saved.getAll().toString().contains(phone.substring("sidestream=".length())));

        web.turnSite(false);
        assertEquals("off is off, for known browsers too", WebAccess.Door.OFF, web.door(phone));
        web.turnSite(true);
        web.turnCode(false);
        web.turnCode(true);
        assertEquals("turned on anew, every browser enters it anew", WebAccess.Door.LOCKED, web.door(phone));
    }

    @Test
    public void guessingIsStoppedForAMinute() {
        web.turnSite(true);
        web.turnCode(true);
        for (int i = 0; i < 4; i++) assertNull(web.enter(wrongCode()));
        assertFalse(web.waiting());
        assertNotNull("four slips are forgiven", web.enter(web.code));
        for (int i = 0; i < 5; i++) assertNull(web.enter(wrongCode()));
        assertTrue(web.waiting());
        assertNull("not even the right one now", web.enter(web.code));
        now.addAndGet(59_999);
        assertNull(web.enter(web.code));
        now.addAndGet(1);
        assertFalse(web.waiting());
        assertNotNull(web.enter(web.code));
    }

    /** Turning the code off and on is how a device that knows it is shut out: the old one was still the code, so it came right back. */
    @Test
    public void turnedOnAgainThereIsAnotherCode() {
        web.turnSite(true);
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 4; i++) {
            web.turnCode(false);
            web.turnCode(true);
            assertTrue(web.code, web.code.matches("\\d{6}"));
            codes.add(web.code);
        }
        assertTrue("the same code each time: " + codes.size(), codes.size() > 1);
        for (int i = 0; i < 5; i++) web.enter(wrongCode());
        assertTrue(web.waiting());
        web.turnCode(false);
        web.turnCode(true);
        assertFalse("wrong tries at the old code don't hold up the new one", web.waiting());
        assertEquals(WebAccess.Door.OPEN, web.door(cookie(web.enter(web.code))));
    }

    @Test
    public void theOldestBrowserMakesRoom() {
        web.turnSite(true);
        web.turnCode(true);
        String first = cookie(web.enter(web.code)), second = cookie(web.enter(web.code));
        for (int i = 0; i < 19; i++) web.enter(web.code);
        assertEquals("the 21st took its place", WebAccess.Door.LOCKED, web.door(first));
        assertEquals(WebAccess.Door.OPEN, web.door(second));
    }

    /** A backup, which is also what another TV gets, holds neither the switches nor the browsers let in. */
    @Test
    public void noBackupHoldsOrChangesIt() throws Exception {
        FakePrefs.App app = new FakePrefs.App();
        Provider.app = app;
        app.file("settings").edit().putBoolean("lowMemory", true).apply();
        WebAccess tv = new WebAccess(app.file(WebAccess.FILE), now::get);
        tv.turnSite(true);
        tv.turnCode(true);
        assertNotNull(tv.enter(tv.code));
        org.json.JSONObject backup = Backup.export(true);
        assertTrue("a setting is in it", backup.getJSONObject("settings").has("lowMemory"));
        Set<String> parts = new HashSet<>();
        for (java.util.Iterator<String> it = backup.keys(); it.hasNext(); ) parts.add(it.next());
        assertFalse(parts.toString(), parts.contains(WebAccess.FILE));
        assertFalse(backup.toString().contains("browsers"));
    }

    // ---------------- what the server answers ----------------

    private static final String HOST = "192.168.1.20:13390";

    /** The whole answer to one request, and whether it was handed on to be answered. */
    private Object[] ask(String request, String... headers) throws Exception {
        StringBuilder b = new StringBuilder(request).append(" HTTP/1.1\r\nHost: ").append(HOST).append("\r\n");
        for (String h : headers) b.append(h).append("\r\n");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean[] asked = {false};
        PhoneGuard.serve(new ByteArrayInputStream(b.append("\r\n").toString().getBytes(StandardCharsets.UTF_8)), out, () -> 0, () -> "192.168.1.20",
                web, WebPage::closed, (method, path, query, body, o) -> {
                    asked[0] = true;
                    PhoneGuard.send(o, "200 OK", "text/plain", "the website");
                });
        return new Object[]{out.toString("UTF-8"), asked[0]};
    }

    private void refused(String status, String request, String... headers) throws Exception {
        Object[] got = ask(request, headers);
        assertTrue(request + ": " + got[0], ((String) got[0]).startsWith("HTTP/1.1 " + status));
        assertEquals(request, false, got[1]);
    }

    private void answered(String request, String... headers) throws Exception {
        assertEquals(request, true, ask(request, headers)[1]);
    }

    private static final String[] TELLS = {"GET /sidestream/now", "GET /sidestream/status", "GET /rewind/backup?keys=1", "GET /sidestream/chatstats.json",
            "GET /sidestream/keys?show=1", "GET /sidestream/settings", "GET /sidestream/history", "GET /sidestream/follows"};
    private static final String[] DOES = {"POST /rewind/restore", "POST /sidestream/settings", "POST /sidestream/key", "POST /sidestream/link",
            "POST /sidestream/keys", "POST /sidestream/sync", "POST /sidestream/import", "POST /sidestream/update", "POST /sidestream/peers"};

    @Test
    public void offNothingIsToldOrDone() throws Exception {
        for (String r : TELLS) refused("410 ", r);
        for (String r : DOES) refused("410 ", r);
        refused("410 ", "POST /sidestream/unlock");
        for (String address : new String[]{"GET /sidestream", "GET /sidestream/", "GET /rewind"}) {
            Object[] page = ask(address);
            assertEquals(address, false, page[1]);
            assertTrue(((String) page[0]).startsWith("HTTP/1.1 200 OK"));
            assertTrue((String) page[0], ((String) page[0]).contains("The companion website is turned off") && ((String) page[0]).contains("<b>Use the companion website</b>"));
        }
        answered("GET /"); // sent on to the page
        answered("GET /sidestream/icon.png");
        answered("GET /sidestream/logo.png");
    }

    /** Other TVs still find this one and ask: it asks on its own screen before anything goes either way. */
    @Test
    public void otherTvsAreAnsweredWhateverIsSet() throws Exception {
        for (int i = 0; i < 2; i++) {
            answered("GET /rewind/hello");
            answered("POST /rewind/sync-offer");
            answered("POST /rewind/sync-request");
            // Older versions copied this way, without this TV asking.
            refused(i == 0 ? "410 " : "401 ", "GET /rewind/backup", "User-Agent: Dalvik/2.1.0 (Linux; U; Android 12; AFTMM Build/X)");
            web.turnSite(true);
            web.turnCode(true);
        }
        web.turnCode(false);
        refused("403 ", "GET /rewind/backup?keys=1", "User-Agent: Dalvik/2.1.0 (Linux; U; Android 12; AFTMM Build/X)");
        answered("GET /sidestream/backup", "User-Agent: Mozilla/5.0 (Linux; Android 14) Chrome/131.0"); // the website's own download
    }

    /**
     * An address that is nothing of the website's ("/x/restore") passed as "the page", so its 8 MB were read, and every
     * other big file kept waiting for it, with the website off too. Now it's turned away before any of that.
     */
    @Test
    public void whatIsntTheWebsitesIsTurnedAwayUnread() throws Exception {
        for (int i = 0; i < 3; i++) {
            for (String r : new String[]{"POST /x/restore", "GET /x/restore", "POST /import", "POST /x/sync-offer", "GET /sidestreams", "GET /favicon.ico"}) refused("404 ", r);
            answered("GET /"); // sent on to the page
            if (i == 0) web.turnSite(true);
            else web.turnCode(false);
        }
        // Only what's sent to the real addresses may be big: not a GET, not a longer address that ends the same.
        for (String r : new String[]{"GET /sidestream/restore", "POST /sidestream/x/restore", "POST /sidestream/x/import"}) refused("413 ", r, "Content-Length: 300000");
        for (String r : new String[]{"POST /sidestream/restore", "POST /rewind/sync-offer", "POST /sidestream/import?service=KICK"})
            refused("400 ", r, "Content-Length: 300000"); // taken, and found cut short
    }

    @Test
    public void lockedOnlyTheCodeIsTaken() throws Exception {
        web.turnSite(true);
        web.turnCode(true);
        for (String r : TELLS) refused("401 ", r);
        for (String r : DOES) refused("401 ", r);
        answered("POST /sidestream/unlock");
        String page = (String) ask("GET /sidestream")[0];
        assertTrue(page, page.startsWith("HTTP/1.1 200 OK") && page.contains("Enter the code from the TV"));
        assertFalse("the code is on the TV only", page.contains(web.code));
        String download = (String) ask("GET /sidestream/chatstats.json")[0];
        assertTrue("a link scanned from the TV leads to the question too", download.contains("Content-Type: text/html") && download.contains("Enter the code from the TV"));

        String known = "Cookie: " + cookie(web.enter(web.code));
        for (String r : TELLS) answered(r, known);
        for (String r : DOES) answered(r, known);
        answered("GET /sidestream", known);
        // Known or not, another website still gets nothing.
        refused("403 ", "GET /sidestream/backup", known, "Referer: https://evil.example/");
        refused("403 ", "POST /sidestream/restore", known, "Origin: https://evil.example");
    }

    @Test
    public void theAnswerToACodeSaysWhy() throws Exception {
        web.turnSite(true);
        web.turnCode(true);
        assertTrue(unlock(wrongCode()).startsWith("HTTP/1.1 403 "));
        String right = unlock(" " + web.code + "\n");
        assertTrue(right, right.startsWith("HTTP/1.1 200 OK\r\n") && right.endsWith("\r\n\r\nok"));
        String line = right.substring(right.indexOf("Set-Cookie: "), right.indexOf("\r\n", right.indexOf("Set-Cookie: ")));
        assertTrue(line, line.contains("; HttpOnly") && line.contains("; Path=/;")); // the page has two names
        assertEquals(WebAccess.Door.OPEN, web.door(cookie(line.substring("Set-Cookie: ".length()))));
        for (int i = 0; i < 4; i++) unlock(wrongCode());
        assertTrue("the fifth wrong one in a row", unlock(wrongCode()).startsWith("HTTP/1.1 429 "));
        assertTrue(unlock(web.code).startsWith("HTTP/1.1 429 "));
        web.turnCode(false);
        assertTrue("turned off meanwhile: nothing to enter", unlock("").startsWith("HTTP/1.1 200 "));
    }

    private String unlock(String entered) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        web.unlock(entered, out);
        return out.toString("UTF-8");
    }

    // ---------------- the pages ----------------

    private static String script(String page) {
        return page.substring(page.lastIndexOf("<script>") + 8, page.lastIndexOf("</script>"));
    }

    /** Neither the browser nor a password manager is to save the code (owner, 2026-12-29). */
    @Test
    public void noBrowserSavesTheCode() {
        String page = WebPage.closed(WebAccess.Door.LOCKED);
        String form = page.substring(page.indexOf("<form"), page.indexOf("</form>"));
        assertTrue(form, form.startsWith("<form id=form autocomplete=off>"));
        String box = form.substring(form.indexOf("<input"), form.indexOf(">", form.indexOf("<input")));
        for (String no : new String[]{" autocomplete=off ", " data-1p-ignore ", " data-lpignore=true ", " data-bwignore=true ", " data-form-type=other "}) assertTrue(no + " in " + box, box.contains(no));
        assertFalse("a password box is offered for saving whatever it says", box.contains("password"));
    }

    /** Both pages look again by themselves, and the code's says what went wrong; in every language their scripts still run. */
    @Test
    public void thePagesAtTheDoorWork() throws Exception {
        String off = WebPage.closed(WebAccess.Door.OFF), locked = WebPage.closed(WebAccess.Door.LOCKED);
        EmbedTest.runScript("/web-door.js", script(off), script(locked));
        assertFalse(off + locked, (off + locked).contains("{{") || (off + locked).contains("[["));
        ScreensTest.inOrder(off, "<ol", "Open Sidestream on the TV", "side menu", "Companion website", "Use the companion website", "Enter the code the TV shows", "</ol>", "loads automatically once it&#39;s on.");
        // What to do to see the code, not only where it is (owner, 2026-12-29).
        ScreensTest.inOrder(locked, "Enter the code from the TV</h1>", "Open <b>Phone &amp; computer</b> in the TV&#39;s side menu to see the code.", "<form");
        String[] langs = {"es", "fr", "de", "pt", "it", "zh", "ja", "ko", "hi", "vi", "th", "id"};
        byte[] tv = Sources.i18n().getBytes(StandardCharsets.UTF_8), own = Sources.asset("i18n-web.tsv").getBytes(StandardCharsets.UTF_8);
        try {
            for (int i = 0; i < langs.length; i++) {
                I18n.use(I18n.parse(tv, i), langs[i]);
                WebWords.use(I18n.parse(own, i), I18n.generation());
                String o = WebPage.closed(WebAccess.Door.OFF), l = WebPage.closed(WebAccess.Door.LOCKED);
                for (String english : Arrays.asList("turned off", "side menu", "Choose", "automatically", "Enter the code", "Try again"))
                    assertFalse(langs[i] + ": " + english, (o + l).contains(english));
                EmbedTest.runScript("/web-door.js", script(o), script(l));
            }
        } finally {
            I18n.use(java.util.Collections.emptyMap(), "en");
        }
    }

    /** An open website whose TV turns it off, or asks for a code now, loads itself again: the address then says which. */
    @Test
    public void anOpenPageLeavesWhenTurnedAway() throws Exception {
        String page = Sources.page();
        EmbedTest.runScript("/web-turned-away.js", page.substring(page.indexOf("var sending=0;"), page.indexOf("function loadS()")));
    }

    /** Remote & keyboard, where things are typed, says in red that what's typed travels unencrypted (owner, 2026-12-29). */
    @Test
    public void homeWarnsThatNothingIsEncrypted() {
        String page = Sources.page(), home = page.substring(page.indexOf("<section class=tab id=t_home>"), page.indexOf("</section>", page.indexOf("<section class=tab id=t_home>")));
        ScreensTest.inOrder(home, "<p class='warn danger'>", "isn&#39;t encrypted", "<input id=v ");
        // Right above "Send to …", which the page starts with, then the remote; what's playing comes below them in a section of its own, heading and all gone while nothing is (owner, 2026-12-29).
        ScreensTest.inOrder(home, "isn&#39;t encrypted", "including passwords.</p>\n<div class=grp>", "<input id=v ", "onclick=\"key('up')\"", "<div id=nowBox hidden><div class=grp>Currently watching</div><div class=card><div id=nowRows ", "</div></div></div>\n<div class=grp>At a glance");
        assertTrue("in the page's red", page.contains(".warn.danger{color:var(--bad);"));
    }

    // ---------------- the TV's screens ----------------

    /** The section is the TV's alone, right above About & updates (owner, 2026-12-29). */
    @Test
    public void theSwitchesAreOnTheTvOnly() throws Exception {
        int n = SettingsActivity.SECTIONS.length;
        assertEquals(Arrays.asList(SettingsActivity.WEBSITE, Icons.PHONE, "Companion website"), Arrays.asList(SettingsActivity.SECTIONS[n - 2]));
        assertEquals(SettingsActivity.ABOUT, SettingsActivity.SECTIONS[n - 1][0]);
        assertFalse(WebPage.nav().contains("Companion website"));
        for (String f : new String[]{"WebSettings", "WebPage", "WebHistory", "Backup"}) {
            String src = Sources.main(f);
            assertFalse(f, src.contains("turnSite") || src.contains("turnCode") || src.contains("WebAccess.get()"));
        }
        String section = Sources.method(Sources.main("SettingsActivity"), "    private void website() {");
        ScreensTest.inOrder(section, "web.siteOn(), web::turnSite);", "if (!web.siteOn()) return;", "web.codeOn(), web::turnCode);", "if (web.codeOn()) row(I18n.f(\"Code: %s\", web.code), ", "onWebsite(\"Open on a phone or computer\"");
    }

    /** Both switches say what's at risk, partly in bold, in every language: open to the network, and not encrypted (owner, 2026-12-29). */
    @Test
    public void theSwitchesWarnPartlyInBold() throws Exception {
        String site = "People on your home network may be able to **see your watch history** and **change your settings** unless you **require a code**";
        String code = "New browsers must **enter the code shown below**. The website **isn't encrypted**. Someone on your home network could still intercept the code";
        String settings = Sources.main("SettingsActivity");
        assertTrue(settings.contains("toggle(\"Use the companion website\", \"" + site + "\", web.siteOn(), web::turnSite);"));
        assertTrue(settings.contains("toggle(\"Require a code for the website\", \"" + code + "\", web.codeOn(), web::turnCode);"));
        assertTrue(Sources.method(settings, "    private TextView small(String note) {")
                .contains("if (small != null) small.setText(KeyHints.inText(note.contains(\"**\") ? Ui.bold(I18n.t(note), false) : small.getText()));"));
        int rows = 0;
        for (String r : (Sources.i18n() + "\n" + Sources.asset("i18n-web.tsv")).split("\n")) {
            String[] said = r.split("\t");
            int marks = said[0].equals(site) ? 6 : said[0].equals(code) ? 4 : 0; // and none where nothing draws them
            if (marks > 0) rows++;
            for (String s : said) assertEquals(s, marks, Sources.count(s, "**"));
        }
        assertEquals(2, rows);
    }

    /** Phone & computer in the left menu says how to turn it on while it's off, and shows no address that wouldn't open (owner, 2026-12-29). */
    @Test
    public void phoneAndComputerSaysHowToTurnItOn() throws Exception {
        String src = Sources.main("PhoneActivity");
        assertTrue(src.contains("if (WebAccess.get().siteOn()) address(row);\n        else row.addView(off());"));
        String off = Sources.method(src, "    private LinearLayout off() {");
        ScreensTest.inOrder(off, "\"The companion website is turned off\"", "quoted(\"Settings\")", "quoted(\"Companion website\")", "quoted(\"Use the companion website\")");
        assertFalse(off.contains("PhoneLink"));
        assertTrue("Refresh and coming back to it show a new code", Sources.method(src, "    private static String shown() {").contains("(web.codeOn() ? web.code : \"\")")
                && Sources.method(src, "    protected void onRestart() {").contains("lookAgain();")
                && Sources.method(src, "    private void lookAgain() {").contains("if (!shown.equals(nowBeside(shown, shown()))) recreate();"));
        String drawn = "http://192.0.2.7:13390/rewind 123456";
        assertEquals("a TV just woken up, not on its network yet: the QR code stays", drawn, PhoneActivity.nowBeside(drawn, "null 123456"));
        assertNotEquals("another code meanwhile", drawn, PhoneActivity.nowBeside(drawn, "null 654321"));
        for (String now : new String[]{"off", "http://192.0.2.8:13390/rewind 123456"}) assertEquals(now, PhoneActivity.nowBeside(drawn, now));
        assertEquals("turned on where it was off", "null 123456", PhoneActivity.nowBeside("off", "null 123456"));
        assertEquals("the rows that lead there say where, not to press OK (owner, 2026-12-29)", "The companion website is off. Turn it on in Settings ▶ Companion website", WebAccess.HOW);
        assertTrue(Sources.method(src, "    private void address(LinearLayout row) {").contains("if (web.codeOn()) left.addView(Ui.rawText(this, I18n.f(\"Code: %s\", web.code)"));
        assertTrue("nor do the other screens", Sources.method(Sources.main("PhoneLink"), "    static synchronized String address() {").contains("if (!WebAccess.get().siteOn()) return \"\";"));
    }

    /** What the TV says about the website elsewhere changes with the switch (owner, 2026-12-29: "review everywhere in the app that may reference the companion website"). */
    @Test
    public void otherScreensSpeakOfTheWebsiteOnlyWhileItsOn() throws Exception {
        java.util.regex.Pattern about = java.util.regex.Pattern.compile("\"[^\"\\n]*((from|on|[Oo]pens?) the companion website|from (your )?phone|[Uu]se your phone or computer\\.|:13390)[^\"\\n]*\"");
        int found = 0;
        // The website itself, and the screens with its address. WebStream and WebSocketLite are the TV's own.
        java.util.List<String> website = Arrays.asList("WebAccess", "WebFollows", "WebHistory", "WebPage", "WebSettings", "WebTwitch", "WebWords", "PhoneActivity", "PhoneGuard", "PhoneLink");
        for (java.io.File f : Sources.mainFiles()) {
            String name = f.getName().replace(".java", "");
            if (website.contains(name)) continue;
            String src = Sources.main(name);
            if (name.equals("TwitchGuide")) src = src.substring(src.indexOf("static void show("), src.indexOf("static String html()")); // its steps: below
            java.util.regex.Matcher m = about.matcher(src);
            while (m.find()) {
                String before = src.substring(src.lastIndexOf(";\n", m.start()) + 1, m.start());
                assertTrue(name + ": " + m.group(), before.endsWith("WebAccess.words(") || before.matches("(?s).*onWebsite\\(\"[^\"]*\", "));
                found++;
            }
        }
        assertTrue("found " + found, found >= 9);
        String settings = Sources.main("SettingsActivity");
        assertTrue(Sources.method(settings, "    private void onWebsite(String label, String note, String section) {").contains("link(label, WebAccess.words(note, WebAccess.HOW), () -> PhoneActivity.open(this, section, label));"));
        assertEquals("every way there from Settings says when it's off", 1, Sources.count(settings, "PhoneActivity.open("));
    }

    /** It is a website wherever it's named, never a page (owner, 2026-12-29); a page saved from another site stays one. */
    @Test
    public void itIsCalledAWebsiteNotAPage() throws Exception {
        java.util.regex.Pattern page = java.util.regex.Pattern.compile("(?i)computer page|companion page|\\bthis page\\b|the page works|between (this|the) page");
        int read = 0;
        for (String table : new String[]{"i18n.tsv", "i18n-web.tsv"})
            for (String row : Sources.asset(table).split("\n")) {
                if (row.startsWith("#")) continue;
                String said = row.split("\t")[0];
                assertFalse(said, page.matcher(said).find());
                read++;
            }
        assertTrue("read " + read, read > 1000);
    }

    /** Set up Twitch: the step that needs the website says to turn it on first while it's off; the website's own copy of the steps doesn't. */
    @Test
    public void settingUpTwitchSaysToTurnTheWebsiteOn() throws Exception {
        assertTrue(TwitchGuide.what(3, true).startsWith("Open the companion website on your computer"));
        assertTrue(TwitchGuide.what(3, false).startsWith("Turn on Settings ▶ Companion website ▶ Use the companion website on the TV."));
        for (int i = 0; i < TwitchGuide.STEPS.length; i++) {
            if (i != 3) assertEquals(TwitchGuide.STEPS[i][1], TwitchGuide.what(i, false));
        }
        String guide = Sources.main("TwitchGuide");
        // Its row says what Settings' own row says, not an address with a placeholder in it (owner, 2026-12-29).
        assertTrue(guide.contains("WebAccess.words(WebAccess.shows(), WebAccess.HOW)") && !guide.contains("tv-ip"));
        assertTrue(Sources.main("SettingsActivity").contains("onWebsite(\"Open on a phone or computer\", WebAccess.shows(), null);"));
        assertFalse(Sources.i18n().contains("tv-ip"));
        assertTrue(Sources.method(guide, "    static void show(Activity a) {").contains("I18n.t(what(i, WebAccess.get().siteOn()))"));
        assertFalse(Sources.method(guide, "    static String html() {").contains("GIVE_OFF"));
    }

    /** Only the words between the marks are bold, and the marks are gone; a heading of the release notes is bold all through. */
    @Test
    public void onlyTheMarkedWordsAreBold() {
        assertEquals("may [change your settings] unless you [require a code]", bold("may **change your settings** unless you **require a code**", false));
        assertEquals("[First] then plain", bold("**First** then plain", false));
        assertEquals("nothing marked", bold("nothing marked", false));
        assertEquals("[A heading]", bold("A heading", true));
    }

    private static String bold(String marked, boolean all) {
        StringBuilder b = new StringBuilder();
        Ui.boldParts(marked, all, (part, bold) -> b.append(part.isEmpty() ? "" : bold ? "[" + part + "]" : part));
        return b.toString();
    }

    /** Save or restore a backup, and the other rows done on the website, say where it is there, by the names the website uses (owner, 2026-12-29). */
    @Test
    public void aRowDoneOnTheWebsiteSaysWhereThere() throws Exception {
        String page = Sources.page();
        java.util.List<String> backup = PhoneActivity.steps(SettingsActivity.BACKUP, true);
        assertEquals(5, backup.size());
        assertTrue(backup.get(1).startsWith("Enter the code shown on the left"));
        assertEquals("Choose “Backup & sync” in the website's menu. The QR code takes you directly there", backup.get(2));
        assertEquals("To save a backup, choose “Download backup”", backup.get(3));
        assertEquals("To restore one, go to “Restore” and choose its file", backup.get(4));
        String there = page.substring(page.indexOf("<section class=tab id=t_backup>"), page.indexOf("</section>", page.indexOf("<section class=tab id=t_backup>")));
        assertTrue(there, there.contains(">Download backup</a>") && there.contains("<div class=grp>Restore</div>"));
        assertEquals("no code to enter when none is asked for", 4, PhoneActivity.steps(SettingsActivity.BACKUP, false).size());
        for (String section : new String[]{SettingsActivity.CHANNELS, SettingsActivity.ADD_CATEGORIES}) {
            java.util.List<String> steps = PhoneActivity.steps(section, false);
            assertEquals("Follow the steps under “Import”", steps.get(steps.size() - 1));
            int at = page.indexOf("<section class=tab id=t_" + section + ">");
            assertTrue(section, at >= 0 && page.substring(at, page.indexOf("</section>", at)).contains("<div class=grp>Import</div>"));
        }
        java.util.List<String> twitch = PhoneActivity.steps(SettingsActivity.TWITCH, false);
        assertEquals("Choose “Twitch” in the website's menu. The QR code takes you directly there", twitch.get(1));
        assertEquals("Paste your client ID and choose “Save”", twitch.get(2));
        int at = page.indexOf("<section class=tab id=t_" + SettingsActivity.TWITCH + ">");
        assertTrue(at >= 0);
        String web = Sources.main("WebPage");
        for (String button : new String[]{"saveId()", "saveKeys()"}) // without an ID, and to change it
            assertTrue(button, web.matches("(?s).*onclick=\\\\?['\"]" + java.util.regex.Pattern.quote(button) + "\\\\?['\"]>\\{\\{h:Save}}</button>.*"));
        assertTrue("the menu's own row shows everything again", Sources.method(Sources.main("SideBar"), "    private void destination(").contains("if (a instanceof PhoneActivity) ((PhoneActivity) a).everything();"));
        assertTrue("the QR code goes straight there", Sources.main("PhoneActivity").contains("PhoneLink.qr(section == null ? url : url + \"#\" + section, "));
        assertTrue(Sources.main("SettingsActivity").contains("onWebsite(\"Save or restore a backup\", \"Use your phone or computer\", BACKUP);"));
    }

    /** A password typed from the website, and a backup with keys in it, come with a warning (owner, 2026-12-29). */
    @Test
    public void typingAPasswordAndSavingKeysAreWarnedAbout() throws Exception {
        String login = Sources.main("TwitchPlayerLogin"), typed = "Typing from the website isn't encrypted. For extra precaution, use the TV's remote to enter your password";
        ScreensTest.inOrder(login, "TextView hint = Ui.rawText(this, tip,", "if (!addr.isEmpty()) hint.setText(", "Ui.bold(I18n.t(\"" + typed + "\"), true)", "root.addView(hint,", "root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));");
        assertTrue("the page is below the bar, not under it", login.contains("root.setOrientation(LinearLayout.VERTICAL);"));
        String page = Sources.main("WebPage");
        String turbo = Sources.method(page, "    private static String twitchTurbo() {");
        ScreensTest.inOrder(turbo, "enter your details with %s checked", "<p class='warn danger'>", "{{h:The remote & keyboard on this website isn't encrypted. Use the TV remote to enter your password for extra safety.}}", "Open Twitch player sign-in on TV");
        String keys = Sources.method(page, "    private static String keysChoice(String k) {");
        ScreensTest.inOrder(keys, "$('bakWarn').hidden=!this.checked", "<p id=bakWarn class='warn danger' hidden>", "{{h:Anyone with this file can use your keys. Don't share it}}");
    }

    /** Both places that offer a sync say it has to be let through on the other TV, by the names its question's rows have (owner, 2026-12-29). */
    @Test
    public void syncingSaysTheOtherTvHasToAgree() throws Exception {
        String agree = "You'll need to select Allow or Accept on the other TV";
        ScreensTest.inOrder(Sources.main("WebPage"), "{{h:Other TVs on your home network}}", "<b>{{h:" + agree + "}}</b>", "{{h:Find other TVs}}");
        ScreensTest.inOrder(Sources.method(Sources.main("SettingsActivity"), "    private void backup() {"), "link(\"Sync with another TV\"", "I18n.t(\"" + agree + "\")", "TvSync.openSheet(");
        String asks = Sources.main("TvSync");
        assertTrue(asks.contains("\"✓  Allow\"") && asks.contains("\"✓  Accept and replace this TV's setup\""));
        java.util.Map<String, String[]> rows = new java.util.HashMap<>();
        for (String l : Sources.i18n().split("\n")) rows.put(l.split("\t")[0], l.split("\t"));
        for (int i = 1; i <= 12; i++) {
            String said = rows.get(agree)[i], allow = rows.get("✓  Allow")[i].substring(3), accept = rows.get("Accept and replace this TV's setup")[i];
            assertTrue(said + ": " + allow, said.contains(allow));
            assertTrue(said + ": " + accept, java.util.Arrays.stream(said.split("[\\s“”「」]+")).anyMatch(w -> w.length() > 1 && !w.equals(allow) && accept.startsWith(w)) || said.contains(accept.substring(0, 2)));
        }
    }
}

package app.rewind;

import org.junit.Test;


import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.*;

/**
 * Progress that takes a moment looks the same everywhere: Home's "Checking who's live…" pill. Where it needs Android
 * views, a check reads the source instead, so it relies on those exact lines.
 */
public class ProgressPillTest {
    private static String src(String name) throws Exception {
        return DriftTest.src(name + ".java");
    }

    @Test
    public void everyWaitUsesTheSamePill() throws Exception {
        assertTrue(src("MainActivity").contains("new ProgressPill(this, root)"));
        assertTrue(src("MainActivity").contains("livePopup.begin(\"live\", I18n.t(\"Checking who's live…\"))"));
        String scrub = src("LiveScrub");
        assertTrue(scrub.contains("pill.get().begin(\"scrub\", I18n.f(\"Going back to %s…\""));
        assertFalse("no plain toast for going back", scrub.matches("(?s).*Toast\\.makeText\\([^;]*Going back to.*"));
        for (String player : new String[]{"NativeStream", "WebStream"}) {
            String s = src(player);
            assertFalse(player + ": a stream has one pill, which clears its bar", s.contains("new ProgressPill("));
            assertTrue(player, s.contains("this::playInPlace, this::ownPill);"));
            assertTrue(player, s.contains("ownPill().begin(\"jump\", I18n.f(\"Jumping to %s…\""));
        }
    }

    /**
     * Something on its way ("…") shows the pill, never a plain toast. Allowed: notices that aren't waits, and the
     * link toast for when Sidestream isn't on screen.
     */
    @Test
    public void noWaitingToasts() throws Exception {
        java.util.List<String> allowed = java.util.Arrays.asList("trying anyway…",
                "Switching to the live stream…", "Ui.notice(Provider.app, I18n.t(\"Opening on the TV…\")");
        java.util.regex.Pattern toast = java.util.regex.Pattern.compile("(?:Toast\\.makeText|Ui\\.notice|\\btoast)\\([^;]*…[^;]*;");
        StringBuilder bad = new StringBuilder();
        {
            for (java.io.File f : Sources.mainFiles()) {
                java.util.regex.Matcher m = toast.matcher(Sources.text(f));
                while (m.find()) {
                    String hit = m.group();
                    if (allowed.stream().noneMatch(hit::contains)) bad.append(f.getName()).append(": ").append(hit).append('\n');
                }
            }
        }
        assertEquals("", bad.toString());
        for (String[] w : new String[][]{{"Updater", "\"download\", I18n.f(\"Downloading Sidestream %s…\""},
                {"TvSync", "\"transfer\", I18n.f(\"Waiting for confirmation on %s…"}, {"Ui", "key, I18n.t(\"Checking the stream…"},
                {"SettingsActivity", "wait, I18n.t(\"Adding…"}, {"Links", "key, I18n.t(\"Opening on the TV…"}})
            assertTrue(w[0] + " " + w[1], src(w[0]).contains(".begin(" + w[1]));
    }

    /** Several waits on one screen (Search's channels and live streams): up while any is on, saying the latest. */
    @Test
    public void waitsShareTheScreensPill() {
        ProgressPill.Waits w = new ProgressPill.Waits();
        assertNull(w.current());
        w.begin("live", "Loading live streams…");
        w.begin("channels", "Searching channels…");
        assertEquals("Searching channels…", w.current()); // the latest
        assertTrue(w.end("channels"));
        assertEquals("Loading live streams…", w.current()); // back to the one still on
        w.begin("channels", "Searching Kick…");
        w.begin("live", "Loading live streams…"); // again: becomes the latest
        assertEquals("Loading live streams…", w.current());
        assertTrue(w.end("live"));
        assertFalse(w.end("live")); // already over
        assertTrue(w.end("channels"));
        assertNull(w.current()); // none left: the pill goes
    }

    /** Home's pill: a slow first check says so once the loading screen goes, even with the pop-up off. */
    @Test
    public void homeSaysSoWhenTheFirstCheckIsSlow() throws Exception {
        assertTrue(MainActivity.livePill(false, false, true, false, false)); // first check still going, loading screen gone
        assertFalse(MainActivity.livePill(false, false, true, true, false)); // the loading screen says so itself
        assertFalse(MainActivity.livePill(false, false, true, false, true)); // later checks: only with the pop-up on
        assertTrue(MainActivity.livePill(true, false, true, false, true));
        assertTrue(MainActivity.livePill(false, true, true, false, true)); // Refresh from the menu
        assertFalse(MainActivity.livePill(true, true, false, false, false)); // nothing being checked
        String home = src("MainActivity");
        assertTrue("the corner note has a switch of its own", home.contains("if (!Store.liveCheckedInfo() || liveRefreshedAt == 0) {"));
        ScreensTest.inOrder(Sources.method(home, "    protected void onResume() {"), "main.postDelayed(clockTick, 30_000);", "showLiveClock();"); // back from Settings: hidden or shown at once
        // The groups' and the Categories row's categories are part of the check: the pill stays until they've answered too.
        assertTrue(home.contains("if (livePill(Store.liveRefreshInfo(), manualRefresh, followLoading || catsChecking, holdKeys, liveRefreshedAt != 0)) livePopup.begin(\"live\", "));
        assertTrue(home.matches("(?s).*holdKeys = false;\\s*showLiveClock\\(\\);.*")); // taken over as the loading screen goes
    }

    /**
     * Waits that used to be a row, a status line or a waiting menu now say so on the pill, and it goes again when the
     * wait ends, fails or is given up.
     */
    @Test
    public void loadingRowsAreNowThePill() throws Exception {
        String[][] begins = {
                {"SearchActivity", "pill.begin(\"live\", I18n.t(\"Loading live streams…\"))"},
                {"SearchActivity", "begin(\"channels\", only == null ? I18n.t(\"Searching channels…\") : I18n.f(\"Searching %s…\", only.label))"},
                {"MultiView", "pickerWait(a, searching[0] ? (f == null ? I18n.t(\"Searching channels…\") : I18n.f(\"Searching %s…\", f.label))"},
                {"SeekMaps", "ProgressPill.of(a).begin(key, I18n.t(what));"},
                {"SettingsActivity", "pill.begin(key, I18n.t(\"Loading…\"));"},
                {"SettingsActivity", "ProgressPill.of(this).begin(wait, I18n.t(\"Loading…\"));"},
                {"TvSync", "ProgressPill.of(a).begin(wait, I18n.t(\"Looking for other TVs running Sidestream…\"));"},
                {"CodeLogin", "pill.begin(\"code\", I18n.t(\"Getting a code…\"));"},
                {"ChannelActivity", "pill.begin(\"channel\", I18n.t(\"Loading…\"));"},
                {"StreamView", "ProgressPill.of(a).begin(ProgressPill.key(\"carryOn\", this), I18n.t(\"Carrying on from where you paused…\"));"},
                {"Ui", "pill.begin(wait, I18n.t(\"Checking the stream…\"));"},
                {"Updater", "pill.begin(\"update\", I18n.t(\"Checking for updates…\"));"}};
        for (String[] b : begins) assertTrue(b[0] + ": " + b[1], src(b[0]).contains(b[1]));
        // ...and each ends it (on every way out of the wait)
        String[][] ends = {
                {"SearchActivity", "if (last) liveLoading(false);"}, {"SearchActivity", "if (last) ProgressPill.of(this).end(\"channels\");"},
                {"SearchActivity", "ProgressPill.of(this).end(\"channels\"); // an earlier search's"},
                {"MultiView", "pickerWait(a, null);"}, {"SeekMaps", "if (pillWaits.remove(key)) ProgressPill.of(a).end(key);"},
                {"SeekMaps", "for (String key : pillWaits) ProgressPill.of(a).end(key);"},
                {"SettingsActivity", "pill.end(key);"}, {"SettingsActivity", "readHistory(null, () -> ProgressPill.of(this).end(wait), -1);"},
                {"TvSync", "ProgressPill.of(a).end(wait);"}, {"StreamView", "ProgressPill.of(a).end(ProgressPill.key(\"carryOn\", this));"},
                {"Ui", "pill.end(wait);"}};
        for (String[] e : ends) assertTrue(e[0] + ": " + e[1], src(e[0]).contains(e[1]));
        assertEquals("CodeLogin ends it on every answer", 3, count(src("CodeLogin"), "pill.end(\"code\");"));
        assertEquals("Updater ends it on both answers", 2, count(src("Updater"), "pill.end(\"update\");"));
        assertTrue(src("ChannelActivity").contains("main.post(() -> {\n                pill.end(\"channel\");"));
        // Settings checks for updates the same way as the phone page: one copy
        assertTrue(src("SettingsActivity").contains("() -> Updater.checkAndOffer(this));"));
        assertFalse(src("SettingsActivity").contains("Updater.check()"));
    }

    /** No row, status line or menu says "Loading…", "Searching…" and the like any more: that's the pill's. */
    @Test
    public void noWaitingRows() throws Exception {
        java.util.regex.Pattern wait = java.util.regex.Pattern.compile(
                "(?:new Sheet\\.Row|link|Ui\\.message|Ui\\.text|loadingRow|setText)\\(\"[^\"]*(?:Loading|Searching|Checking|Finding|Looking|Getting)[^\"]*…");
        StringBuilder bad = new StringBuilder();
        {
            for (java.io.File f : Sources.mainFiles()) {
                java.util.regex.Matcher m = wait.matcher(Sources.text(f));
                while (m.find()) bad.append(f.getName()).append(": ").append(m.group()).append('\n');
            }
        }
        assertEquals("", bad.toString());
    }

    private static int count(String s, String part) {
        int n = 0;
        for (int i = s.indexOf(part); i >= 0; i = s.indexOf(part, i + 1)) n++;
        return n;
    }

    /** Both players say the same thing, with the same spinner, while a stream starts. */
    @Test
    public void streamsStartTheSameWay() throws Exception {
        assertEquals("Loading…", NativeStream.startLabel(false, 0));
        assertEquals("Joining where the stream is now…", NativeStream.startLabel(true, 5000));
        assertTrue(NativeStream.startLabel(false, 95_000).startsWith("Resuming at "));
        assertTrue(src("WebStream").contains("Ui.text(a, NativeStream.startLabel(atLive, startMs)"));
        assertTrue(src("WebStream").contains("Ui.dp(a, NativeStream.SPINNER_DP)"));
        assertTrue(src("NativeStream").contains("Ui.dp(a, SPINNER_DP), Ui.dp(a, SPINNER_DP)"));
    }

    /** During a jump the pill is the one sign of waiting: the player's spinner stays hidden, and comes back once it lands. */
    @Test
    public void oneSignOfWaitingPerJump() throws Exception {
        String s = src("NativeStream");
        assertTrue(s.contains("spinner.setVisibility(state == Player.STATE_BUFFERING && !jumping ? View.VISIBLE : View.GONE);"));
        assertTrue(s.matches("(?s).*private void jumpLanded\\(\\) \\{\\s*jumping = false;.*"));
        // A jump that never waited (already buffered) still ends, so the spinner works again afterwards.
        assertTrue(s.matches("(?s).*getPlaybackState\\(\\) != Player.STATE_BUFFERING\\) \\{[^}]*jumpLanded\\(\\);.*"));
    }

    /** A jump that lands quickly shows nothing; a slow one says so after half a second. */
    @Test
    public void onlySlowJumpsShowIt() throws Exception {
        assertFalse(StreamView.jumpPillDue(0));
        assertFalse(StreamView.jumpPillDue(499)); // a quick jump: nothing
        assertTrue(StreamView.jumpPillDue(500));
        assertTrue(StreamView.jumpPillDue(5_000));
        assertFalse(WebStream.jumpGivenUp(20_000));
        assertTrue("it goes at last, whatever the page says", WebStream.jumpGivenUp(20_001));
        ScreensTest.inOrder(Sources.main("WebStream"), "jumpGivenUp(SystemClock.uptimeMillis() - jumpAt)) jumpLanded();", "if (video != null && found && !ad && d > 0) {");
        // The web player asks it on each poll; the app's own player waits that long, and a landing cancels the wait.
        String web = Sources.main("WebStream"), nat = Sources.main("NativeStream");
        assertTrue(web.contains("else if (jumpPillDue(waited)) {"));
        assertTrue(nat.contains("main.postDelayed(jumpSlow, JUMP_PILL_AFTER_MS);"));
        assertTrue(nat.contains("main.removeCallbacks(jumpSlow);"));
    }

    /** Messages use the app's pill too ("Watching live", the muted parts): Android's own toast only when no Sidestream screen shows. */
    @Test
    public void messagesUseThePill() throws Exception {
        StringBuilder bad = new StringBuilder();
        {
            for (java.io.File f : Sources.mainFiles()) {
                String code = Sources.text(f);
                int n = code.split("Toast\\.makeText", -1).length - 1;
                int allowed = f.getName().equals("Ui.java") ? 1 : 0; // Ui.notice's own fallback
                if (n != allowed) bad.append(f.getName()).append(' ').append(n).append('\n');
            }
        }
        assertEquals("", bad.toString());
        String ui = src("Ui");
        int at = ui.indexOf("private static void notice(String text, int tries)");
        assertTrue(at > 0);
        String body = ui.substring(at, ui.indexOf("static long noticeMs", at));
        assertTrue(body.indexOf("ProgressPill.of(a).note(text, noticeMs(text))") < body.indexOf("Toast.makeText"));
        assertTrue(body.contains("Activity a = App.current();"));
        assertTrue(src("SeekMaps").contains("Ui.notice(a, I18n.t(\"Portions are muted due to copyright\"));"));
    }

    /** A message has no spinner; a wait does, again once the message goes. */
    @Test
    public void messagesHaveNoSpinner() throws Exception {
        ProgressPill.Waits w = new ProgressPill.Waits();
        w.begin("live", "Checking who's live…");
        assertEquals(false, ProgressPill.Waits.isNote(w.currentKey()));
        w.begin(ProgressPill.Waits.NOTE + "Watching live", "Watching live");
        assertEquals("Watching live", w.current());
        assertTrue(ProgressPill.Waits.isNote(w.currentKey()));
        assertTrue(w.end(ProgressPill.Waits.NOTE + "Watching live"));
        assertEquals("Checking who's live…", w.current());
        assertEquals(false, ProgressPill.Waits.isNote(w.currentKey()));
        assertEquals(false, ProgressPill.Waits.isNote(null));
        assertEquals(false, ProgressPill.Waits.isNote("note:x"));
        String pill = src("ProgressPill");
        assertTrue(pill.contains("spin.setVisibility(Waits.isNote(waits.currentKey()) ? View.GONE : View.VISIBLE);"));
    }

    /** Up long enough to read: 3 s for a short one, longer with length, never over 7 s. */
    @Test
    public void messageTime() {
        assertEquals(3000, Ui.noticeMs("Saved"));
        assertEquals(3000, Ui.noticeMs("Portions are muted"));      // 18 characters: 2.4 s, so 3 s
        assertEquals(3500, Ui.noticeMs("Portions are muted due to copyright…!!!!"));      // 40: 1.5 + 2.0 s
        assertEquals(7000, Ui.noticeMs(new String(new char[200]).replace('\0', 'x')));
    }

    /**
     * Review (2026-12-15): two pills in one place covered each other (a stream's own and its screen's); a pill now
     * sits above any other showing in the same place. Places are what each pill sits in: bottoms meet, centres over.
     */
    @Test
    public void pillsInTheSamePlaceDontCover() throws Exception {
        int[] screen = {0, 0, 1920, 1080}, stream = {0, 0, 1920, 1080}, homeList = {300, 0, 1920, 1080};
        assertTrue(ProgressPill.sameSpot(screen, stream, 16, 400)); // two 400 px pills, half widths 400
        assertTrue(ProgressPill.sameSpot(screen, homeList, 16, 400)); // Home's beside its side menu: centres 150 apart
        int[] leftPane = {0, 0, 960, 540}, rightPane = {960, 0, 1920, 540}, bottomLeft = {0, 540, 960, 1080};
        assertFalse(ProgressPill.sameSpot(leftPane, rightPane, 16, 400)); // multi-view panes: centres 960 apart
        assertFalse(ProgressPill.sameSpot(leftPane, bottomLeft, 16, 400)); // different heights
        // The bottom-left pane and the whole screen: centres 480 apart, so it depends on how wide the pills are
        assertFalse(ProgressPill.sameSpot(bottomLeft, screen, 16, 400));
        assertTrue(ProgressPill.sameSpot(bottomLeft, screen, 16, 500));
        assertTrue(src("ProgressPill").contains("up.get(i).view.setTranslationY(-at[i]);"));
    }

    /**
     * Review: waits must not end each other. Pills are used only through keyed waits and notices, each wait has a key
     * of its own where two can run at once, and a stream's waits end when the stream closes.
     */
    @Test
    public void waitsEndOnlyThemselves() throws Exception {
        assertTrue(src("ProgressPill").contains("private void display(String shownText)"));
        assertTrue(src("ProgressPill").contains("private void conceal()"));
        Object one = new Object(), two = new Object();
        assertNotEquals(ProgressPill.key("carryOn", one), ProgressPill.key("carryOn", two));
        assertEquals(ProgressPill.key("carryOn", one), ProgressPill.key("carryOn", one));
        assertTrue(src("SettingsActivity").contains("final String wait = \"history#\" + request;"));
        assertTrue(src("TvSync").contains("String wait = \"tvsync#\" + (++scans[0]);"));
        assertTrue(src("Links").contains("String key = ProgressPill.key(\"link\", pill);"));
        assertTrue(src("Ui").contains("String key = ProgressPill.key(\"open\", mine);"));
        String view = src("StreamView");
        assertTrue(view.contains("p.end(ProgressPill.key(\"carryOn\", this));"));
        assertTrue(view.contains("p.end(Ui.fromStartWait(io));"));
        for (String player : new String[]{"NativeStream", "WebStream"})
            assertTrue(player, src(player).matches("(?s).*void release\\(\\) \\{\\s*if \\(released\\) return;[^}]*released = true;\\s*endWaits\\(\\);.*"));
        String scrub = src("LiveScrub");
        assertTrue(scrub.contains("if (goingBack) pill.get().end(\"scrub\");"));
        assertTrue("closed while it was being found", Sources.method(scrub, "    void release() {").contains("endGoingBack();"));
        assertTrue(scrub.contains("main.post(() -> {\n                endGoingBack();\n                if (released || a.isFinishing()) return;"));
    }

    /** Review: a message shown just before a screen opens ("Back to …", "Synced from …") carries on there for the rest of its time. */
    @Test
    public void messagesCarryOnToTheNextScreen() throws Exception {
        assertEquals(4000, Ui.noticeLeft(10_000, 6_000));
        assertEquals(1000, Ui.noticeLeft(10_000, 9_000));
        assertEquals(0, Ui.noticeLeft(10_000, 9_500)); // too little left to read
        assertEquals(0, Ui.noticeLeft(10_000, 12_000));
        assertTrue(src("App").contains("Ui.carryNotice(a);"));
        String ui = src("Ui");
        String carry = ui.substring(ui.indexOf("static void carryNotice(Activity a)"), ui.indexOf("static long noticeLeft("));
        assertTrue(carry.contains("if (noticeOn.get() == a) return;"));
        assertTrue(carry.contains("ProgressPill.of(a).note(noticeText, left);"));
    }

    /**
     * After an import, Home is drawn again: the summary is carried onto it and Home's own "Checking who's live…" comes
     * up in the same moment. The summary wasn't laid out yet, so its height read 0 and Home's pill sat half behind it
     * for as long as it showed (seen on the TiVo, 2026-12-22).
     */
    @Test public void aPillSitsAboveOneThatOnlyJustCameUp() throws Exception {
        assertEquals("laid out: as it is", 52, ProgressPill.size(52, () -> 99));
        assertEquals("not laid out yet: as it measures", 44, ProgressPill.size(0, () -> 44));
        String place = Sources.method(Sources.main("ProgressPill"), "private static void placeAll()");
        assertTrue(place.contains("heights[i] = size(p.view.getHeight(), () -> measured(p.view).getMeasuredHeight());"));
    }

    /** In multi-view a message ("lowered to 480p") lay on the key bar's words (Dec 31): it sits above the bar, and goes along when that comes or goes. */
    @Test public void aMessageSitsAboveTheKeyBar() throws Exception {
        assertEquals("no bar: where it always was", 0, ProgressPill.above(0, 48));
        assertEquals("a bar 100 tall: from 48 to 100 off the bottom", 52, ProgressPill.above(100, 48));
        assertEquals("one lower than the pill sits anyway", 0, ProgressPill.above(30, 48));
        String pill = Sources.main("ProgressPill");
        ScreensTest.inOrder(Sources.method(pill, "    void over(int barHeight) {"), "if (now == raised) return;", "raised = now;", "if (shown) placeAll();");
        assertTrue("a stream closed mid-jump takes its message along", Sources.method(Sources.main("StreamView"), "    final void endWaits() {").contains("endOwn(\"jump\");"));
        boolean[][] same = {{false, false}, {true, false}}, apart = new boolean[2][2];
        assertArrayEquals("the later one sits over the earlier", new int[]{0, 44 + 8}, ProgressPill.places(new int[]{0, 0}, new int[]{44, 60}, same, 8));
        assertArrayEquals("both go up with a bar", new int[]{90, 90 + 44 + 8}, ProgressPill.places(new int[]{90, 90}, new int[]{44, 60}, same, 8));
        assertArrayEquals("only the lower one's bar came", new int[]{90, 142}, ProgressPill.places(new int[]{90, 0}, new int[]{44, 60}, same, 8));
        assertArrayEquals("the upper one's bar is higher than both", new int[]{0, 200}, ProgressPill.places(new int[]{0, 200}, new int[]{44, 60}, same, 8));
        assertArrayEquals("the lower one got a second line", new int[]{0, 70 + 8}, ProgressPill.places(new int[]{0, 0}, new int[]{70, 60}, same, 8));
        assertArrayEquals("in two windows", new int[]{0, 30}, ProgressPill.places(new int[]{0, 30}, new int[]{44, 60}, apart, 8));
        ScreensTest.inOrder(Sources.method(pill, "private static void placeAll()"), "if (p.shown) up.add(p);", "Integer.compare(a.turn, b.turn)", "places(raised, heights, meets,");
        ScreensTest.inOrder(pill, "view.addOnLayoutChangeListener(", "if (b - t != wasB - wasT) placeAll();");
        ScreensTest.inOrder(Sources.method(pill, "private void conceal()"), "view.setVisibility(View.GONE);", "placeAll();");
        String screen = Sources.main("MultiView");
        ScreensTest.inOrder(Sources.method(screen, "    private void liftBars() {"), "int h = hintsTall = hintsTall();", "liftMessages(h);");
        // A stream's own bar too ("lowered to 720p" covered its key hints), alone on the screen or one of several at its foot.
        ScreensTest.inOrder(Sources.method(screen, "    private void liftMessages(int hints) {"), "int over = hints;", "atBottom(r[i], root.getHeight())", "over = Math.max(over, s.health().footTaken(Ui.dp(this, 8)));", "ProgressPill.of(this).over(over);");
        assertEquals("nothing there", 0, StreamHealth.footTaken(0, 0, 16));
        assertEquals("only the key bar, which has room of its own over its words", 90, StreamHealth.footTaken(90, 0, 16));
        assertEquals("a bar 210 high, with a gap", 226, StreamHealth.footTaken(0, 210, 16));
        assertEquals("a bar lifted over the key bar: its height has that in it", 316, StreamHealth.footTaken(90, 300, 16));
        assertTrue(Sources.method(screen, "    public void barMoved() {").contains("liftMessages(hintsTall);"));
        String bar = Sources.main("StreamBar"), stream = Sources.main("StreamView"), health = Sources.main("StreamHealth"), scrub = Sources.main("LiveScrub");
        ScreensTest.inOrder(Sources.method(bar, "    public void setVisibility(int to) {"), "boolean other = to != getVisibility();", "super.setVisibility(to);", "if (other) tellMoved();");
        // Told once the card is laid out: a seek bar's room over its card made it seem 100 dp higher while it was being laid out.
        ScreensTest.inOrder(bar, "card.addOnLayoutChangeListener(", "if (b - t != wasB - wasT) tellMoved();");
        assertTrue(Sources.method(bar, "    int reach() {").contains("return card.getMeasuredHeight() + getPaddingBottom();"));
        assertFalse(Sources.method(bar, "    protected void onSizeChanged(int w, int h, int oldW, int oldH) {").contains("oved()"));
        // The stream's own message ("Jumping to…") goes along, one made while the bar is up too.
        ScreensTest.inOrder(Sources.method(stream, "    final void barMoved() {"), "if (ownPill != null) liftOwn();", "host.barMoved();");
        ScreensTest.inOrder(Sources.method(stream, "    final ProgressPill ownPill() {"), "ownPill = new ProgressPill(", "liftOwn();");
        assertTrue(stream.contains("bar.moved = this::barMoved;"));
        for (String player : new String[]{"NativeStream", "WebStream"}) assertTrue(player, src(player).contains("health.moved = this::barMoved;"));
        // A bar that only moves, and the rewind bar, which is made and thrown away.
        ScreensTest.inOrder(Sources.method(health, "    private void placeBars() {"), "bar.setLayoutParams(lp);", "if (bar.getVisibility() == View.VISIBLE && moved != null) moved.run();");
        ScreensTest.inOrder(Sources.method(health, "    void liftBars(int px) {"), "boolean other = lift != px;", "placeBars();", "if (other && moved != null) moved.run();");
        assertTrue(Sources.method(scrub, "    private void start(Channel c) {").contains("bar.moved = channelBar.moved;"));
        ScreensTest.inOrder(Sources.method(scrub, "    private void cancel() {"), "root.removeView(bar);", "bars.remove(bar);", "bar.tellMoved();");
    }

    /** A message can have a smaller line under it saying how far it is ("38 of 207 channels"), on whichever pill says it (owner, 2026-12-22). */
    @Test
    public void aMessageCanHaveALineUnderIt() throws Exception {
        ProgressPill.Details d = new ProgressPill.Details();
        assertNull(d.of("Checking who's live…"));
        assertNull("no message, no line", d.of(null));
        assertTrue(d.set("Checking who's live…", "38 of 207 channels"));
        assertEquals("38 of 207 channels", d.of("Checking who's live…"));
        assertFalse("the same line again changes nothing, so nothing is drawn", d.set("Checking who's live…", "38 of 207 channels"));
        assertTrue(d.set("Checking who's live…", "90 of 207 channels"));
        assertNull("another message has none", d.of("Loading…"));
        assertTrue("over: the line goes", d.set("Checking who's live…", null));
        assertNull(d.of("Checking who's live…"));
        assertFalse(d.set("Checking who's live…", ""));
        String pill = src("ProgressPill");
        String detail = Sources.method(pill, "static void detail(String message, String line)");
        ScreensTest.inOrder(detail, "if (!DETAILS.set(message, line)) return;", "for (ProgressPill p : all) if (p.shown && message.equals(p.waits.current())) p.showDetail();");
        ScreensTest.inOrder(Sources.method(pill, "private void display(String shownText)"), "Ui.setText(text, shownText);", "showDetail();", "if (shown) return;");
        String show = Sources.method(pill, "private void showDetail()");
        assertTrue(show.contains("String line = DETAILS.of(waits.current());"));
        assertTrue("shown or hidden only when that changes", show.contains("if (detail.getVisibility() != want) detail.setVisibility(want);"));
        assertTrue("smaller and lighter than the message", pill.contains("detail = Ui.rawText(c, \"\", Sp.SMALL, Ui.MUTED, false);"));
        // The shared check says it under the message every screen's pill already shows: no screen has to ask.
        String said = Sources.method(src("LiveState"), "private static Inactive.Progress onPills()");
        ScreensTest.inOrder(said, "int[] at = total <= 0 ? null : new int[]{Math.min(done, total), total};", "App.MAIN.post(() -> channelsCounted(at));");
        ScreensTest.inOrder(Sources.method(src("LiveState"), "private static void channelsCounted(int[] at)"), "String line = COUNTED.channels(at, CategoryLive.progress());",
                "if (line == null) ProgressPill.detailOver(I18n.t(\"Checking who's live…\"));", "else ProgressPill.detail(I18n.t(\"Checking who's live…\"), line);");
        assertTrue("one check says it at a time (FollowFilterTest.theCountIsSaidByOneCheckAtATime)", said.contains("return VOICES.begin((done, total) -> {"));
        assertEquals("38 of 207 channels", LiveState.count(38, 207));
    }

    /**
     * The pill doesn't lose its count before it goes (owner, 2026-12-22: "at the end of checking who's live, there was
     * a toast that showed checking who's live without the channel count"): a check that has looked at every channel,
     * or is over, leaves the line for as long as a pill still says the message.
     */
    @Test
    public void theCountStaysUntilThePillGoes() throws Exception {
        String m = "Checking who's live…";
        ProgressPill.Details d = new ProgressPill.Details();
        d.set(m, "207 of 207 channels");
        d.over(m, true); // the check is over while Home's pill is still up
        assertEquals("still under the message", "207 of 207 channels", d.of(m));
        d.unsaid(m, true); // one of two pills saying it went: the other keeps it
        assertEquals("207 of 207 channels", d.of(m));
        d.unsaid(m, false); // the last pill stopped saying it
        assertNull("gone with the pill, so the next one doesn't start with an old count", d.of(m));
        // Over with no pill up (a check in the background): the line goes at once.
        d.set(m, "12 of 207 channels");
        d.over(m, false);
        assertNull(d.of(m));
        // The next check's first count starts afresh: a pill ending afterwards doesn't take the new line with it.
        d.set(m, "207 of 207 channels");
        d.over(m, true);
        assertTrue(d.set(m, "0 of 210 channels"));
        d.unsaid(m, false);
        assertEquals("0 of 210 channels", d.of(m));
        // A line that isn't over stays when a pill stops saying its message (another screen's pill will say it).
        d.unsaid(m, false);
        assertEquals("0 of 210 channels", d.of(m));
        d.over("Loading…", true);
        assertNull("nothing to keep for a message without a line", d.of("Loading…"));
        // Every channel looked at is still a count, not none: "207 of 207 channels".
        String said = Sources.method(src("LiveState"), "private static Inactive.Progress onPills()");
        assertFalse(said.contains("done >= total ? null"));
        String pill = src("ProgressPill");
        assertTrue(Sources.method(pill, "static void detailOver(String message)").contains("DETAILS.over(message, said(message));"));
        ScreensTest.inOrder(Sources.method(pill, "void end(String key)"), "String was = waits.current();", "if (!waits.end(key)) return;", "if (waits.current() == null) conceal();",
                "DETAILS.unsaid(was, said(was));");
        ScreensTest.inOrder(Sources.method(pill, "void begin(String key, String shownText)"), "if (!(shown && shownText.equals(waits.current()))) DETAILS.unsaid(shownText, said(shownText));",
                "waits.begin(key, shownText);");
    }
}

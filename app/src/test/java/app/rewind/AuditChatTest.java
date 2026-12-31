package app.rewind;

import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadPoolExecutor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/** What the audit of chat and multi-view before the release of 2026-12-31 found, each kept from coming back. */
public class AuditChatTest {

    // ---------------- lines that come back from the merged chat ----------------

    /** A screen with one pixel to a dp. */
    private static final class Screen extends ContextWrapper {
        Screen() {
            super(null);
        }

        @Override
        public Resources getResources() {
            return new Resources(null, null, null) {
                @Override
                public DisplayMetrics getDisplayMetrics() {
                    DisplayMetrics m = new DisplayMetrics();
                    m.density = 1;
                    return m;
                }
            };
        }
    }

    /** A chat line as far as a column uses it: what it says, its tags, its text size. */
    private static final class Line extends TextView {
        final CharSequence said;
        private final Map<Integer, Object> tags = new LinkedHashMap<>();
        final List<Float> sizes = new ArrayList<>();

        Line(CharSequence said, float size) {
            super(null);
            this.said = said;
            sizes.add(size);
        }

        Line(String said) {
            this(said, 14);
        }

        @Override public CharSequence getText() { return said; }
        @Override public void setTag(int key, Object v) { tags.put(key, v); }
        @Override public Object getTag(int key) { return tags.get(key); }
        @Override public int getVisibility() { return View.VISIBLE; }
        @Override public int getPaddingLeft() { return 0; }
        @Override public int getPaddingRight() { return 0; }
        @Override public float getTextSize() { return sizes.get(sizes.size() - 1); }
        @Override public void setTextSize(float sp) { sizes.add(sp); }
    }

    /** The column itself, with only what Android does for it (keeping its views) done here. */
    private static class Column extends ChatLines {
        private List<View> views;

        Column() {
            super(new Screen());
        }

        private List<View> views() {
            if (views == null) views = new ArrayList<>();
            return views;
        }

        @Override public void setOrientation(int o) { }
        @Override public void setClipToPadding(boolean clip) { }
        @Override public void setPadding(int l, int t, int r, int b) { }
        @Override public int getPaddingLeft() { return 0; }
        @Override public int getPaddingRight() { return 0; }
        @Override public int getChildCount() { return views().size(); }
        @Override public View getChildAt(int i) { return views().get(i); }
        @Override public void addView(View v) { views().add(v); }
        @Override public void removeView(View v) { views().remove(v); }
        @Override public void removeViewAt(int i) { views().remove(i); }

        String said() {
            StringBuilder b = new StringBuilder();
            for (View v : views()) b.append(b.length() == 0 ? "" : " ").append(((Line) v).said);
            return b.toString();
        }
    }

    /** The merged chat: a line joins at its foot (Android's own measuring of it, for the slide, is left out). */
    private static final class Merged extends Column {
        View hint;

        Merged(Line hint) {
            note(this.hint = hint);
        }

        @Override
        void addLine(TextView t) {
            removeView(hint);
            addView(t);
        }
    }

    private static Column chat() {
        Column c = new Column();
        c.note(new Line("(note)"));
        return c;
    }

    @Test
    public void linesComeBackFromTheMergedChatInTheirOrder() {
        Merged merged = new Merged(new Line("(merged)"));
        Column a = chat(), b = chat();
        a.mergeInto(merged, null);
        b.mergeInto(merged, null);
        assertEquals("(merged)", merged.said());
        a.addLine(new Line("a1"));
        b.addLine(new Line("b1"));
        a.addLine(new Line("a2"));
        a.addLine(new Line("a3"));
        b.addLine(new Line("b2"));
        assertEquals("a1 b1 a2 a3 b2", merged.said());
        a.mergeInto(null, null);
        assertEquals("not a blank chat until somebody writes", "a1 a2 a3", a.said());
        assertEquals("b1 b2", merged.said());
        b.mergeInto(b, null); // itself: back here, the same
        assertEquals("b1 b2", b.said());
        assertEquals("(merged)", merged.said());
    }

    @Test
    public void theNoteStaysWhenNothingComesBack() {
        Merged merged = new Merged(new Line("(merged)"));
        Column a = chat();
        a.mergeInto(merged, null);
        a.mergeInto(null, null);
        assertEquals("(note)", a.said());
    }

    @Test
    public void linesFromBeforeMergingStayAboveAndTheOldestGo() {
        Merged merged = new Merged(new Line("(merged)"));
        Column a = chat();
        a.removeViewAt(0); // its note went with its first line
        a.addView(new Line("before"));
        a.mergeInto(merged, null);
        a.addLine(new Line("after"));
        a.mergeInto(null, null);
        assertEquals("before after", a.said());

        a.mergeInto(merged, null);
        for (int i = 1; i <= 44; i++) a.addLine(new Line("n" + i));
        a.mergeInto(null, null);
        assertEquals("45 lines, as ever", 45, a.getChildCount());
        assertTrue(a.said(), a.said().startsWith("after n1 n2 ") && a.said().endsWith(" n43 n44"));
    }

    /** A stream that closes takes its lines out of the merged chat, and moves none into a panel about to go. */
    @Test
    public void aClosingStreamMovesNothing() throws Exception {
        Merged merged = new Merged(new Line("(merged)"));
        Column a = chat(), b = chat();
        a.mergeInto(merged, null);
        b.mergeInto(merged, null);
        a.addLine(new Line("a1"));
        b.addLine(new Line("b1"));
        a.leaveMerged();
        assertEquals("b1", merged.said());
        assertEquals("(note)", a.said());
        assertFalse(a.merged());
        assertTrue(Sources.method(Sources.main("StreamView"), "    void leaveMergedChat() {").contains("p.leaveMerged();"));
        assertTrue(Sources.method(Sources.main("WebStream"), "    private void feedYtChat() {").contains("ytFeed.leaveMerged();"));
    }

    /** Text with spans, each where it is said to be. */
    private static final class Spans implements Spanned {
        final String text;
        final Map<Object, int[]> spans = new LinkedHashMap<>();

        Spans(String text) {
            this.text = text;
        }

        Spans with(Object span, int from, int to) {
            spans.put(span, new int[]{from, to});
            return this;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T[] getSpans(int start, int end, Class<T> type) {
            List<T> out = new ArrayList<>();
            for (Object s : spans.keySet()) if (type.isInstance(s)) out.add((T) s);
            return out.toArray((T[]) java.lang.reflect.Array.newInstance(type, 0));
        }

        @Override public int getSpanStart(Object s) { return spans.get(s)[0]; }
        @Override public int getSpanEnd(Object s) { return spans.get(s)[1]; }
        @Override public int getSpanFlags(Object s) { return 0; }
        @Override public int nextSpanTransition(int start, int limit, Class type) { return limit; }
        @Override public int length() { return text.length(); }
        @Override public char charAt(int i) { return text.charAt(i); }
        @Override public CharSequence subSequence(int from, int to) { return text.substring(from, to); }
        @Override public String toString() { return text; }
    }

    /** Each line loses the mark it was given, letters or a picture, whatever the stream's mark is by then. */
    @Test
    public void theMarkComesOff() throws Exception {
        assertEquals("CH  ".length(), ChatLines.markEnd(new Spans("CH  Comet  hi").with(new ChatLines.Mark(), 0, 4)));
        assertEquals("a picture and a space", 2, ChatLines.markEnd(new Spans("\uFFFC Comet  hi").with(new ChatLines.Mark(), 0, 2)));
        assertEquals("sent before it had one", 0, ChatLines.markEnd(new Spans("Comet  hi").with("other", 0, 5)));
        assertEquals(0, ChatLines.markEnd("Comet  hi"));
        String lines = Sources.main("ChatLines");
        for (String made : new String[]{"    static CharSequence mark(String letters, int color) {", "    static CharSequence mark(android.graphics.drawable.Drawable d, int gap) {"})
            ScreensTest.inOrder(Sources.method(lines, made), "m.setSpan(new Mark(), 0, m.length(),", "return m;");
        ScreensTest.inOrder(Sources.method(lines, "    private static void unmark(android.widget.TextView line) {"),
                "int end = markEnd(text);", "line.setText(text.subSequence(end, text.length()));", "Support.shift(line, -end);");
        ScreensTest.inOrder(Sources.method(lines, "    private void comeBack(ChatLines from) {"), "from.dropLinesOf(this);", "unmark(line);", "addLines(mine);", "LiveChat.unstyled(this);");
    }

    /** Live chat and replays leave their note to the column, which keeps it while the lines go elsewhere; a replay's older lines take a size chosen meanwhile. */
    @Test
    public void bothChatsKeepTheirNoteWhileMerged() throws Exception {
        String live = Sources.main("LiveChat"), replay = Sources.main("ChatPanel");
        assertTrue(live.contains("nativePanel.note(nativeEmpty);"));
        assertFalse(Sources.method(live, "    private TextView lineView(Held line, Emotes.Rendered r) {").contains("removeView("));
        assertTrue(replay.contains("        note(empty);"));
        assertFalse(Sources.method(replay, "    private TextView lineView(ChatSource.Message m) {").contains("removeView("));
        ScreensTest.inOrder(Sources.method(replay, "    void mergeInto(ChatLines target, CharSequence mark) {"),
                "boolean was = merged();", "super.mergeInto(target, mark);", "if (was && !merged()) applyTextSize();");
    }

    // ---------------- a player behind another one ----------------

    /**
     * A player can open over another one (from a channel's page). A chat setting changed then reaches both: the one behind
     * must leave the chat column and the last line-up to the one in front, and lay itself out as it comes back.
     */
    @Test
    public void aPlayerBehindAnotherWaitsToLayItselfOut() throws Exception {
        String player = Sources.main("MultiView");
        assertFalse("none lays out whatever the screen is doing", player.contains("main.post(this::settle);"));
        assertTrue(player.contains("&& columnShown()) main.post(this::settleWhenSeen);"));
        assertTrue(player.contains("\"chat\".equals(key)) main.post(this::settleWhenSeen);"));
        ScreensTest.inOrder(Sources.method(player, "    private void settleWhenSeen() {"), "if (stopped) settleDue = true;", "else settle();");
        String place = player.substring(player.indexOf("    private final Runnable placeChat = () -> {"), player.indexOf("    private final Runnable refreshFilters = () -> {"));
        ScreensTest.inOrder(place, "s.chatTextSizeChanged();", "if (stopped) settleDue = true;", "else ChatMenu.apply(on);");
        assertTrue(Sources.method(player, "    private void layout() {").contains("if (!stopped) ChatLayout.setColumn(n > 1 ? chatColumn : null);"));
        ScreensTest.inOrder(Sources.method(player, "    private void settle() {"), "if (stopped) settleDue = true;", "else rememberStreams();");
        assertEquals("the only place that saves it", 1, Sources.count(player, "setLastMulti("));
        ScreensTest.inOrder(Sources.method(player, "    protected void onStop() {"), "stopped = true;", "ChatLayout.clearColumn(chatColumn);");
        ScreensTest.inOrder(Sources.method(player, "    protected void onStart() {"), "stopped = false;", "layout();", "p.s.resume();", "if (settleDue) {", "settleDue = false;", "settle();", "} else rememberStreams();");
    }

    /** Merged chat in its place already: no new layout is asked for. */
    @Test
    public void theMergedChatIsPlacedOnlyWhenItMoves() throws Exception {
        String place = Sources.method(Sources.main("MultiView"), "    private void placeMerged() {");
        ScreensTest.inOrder(place, "if (lp.width == width && lp.gravity == gravity) return;", "lp.width = width;", "lp.gravity = gravity;", "merged.setLayoutParams(lp);");
        assertFalse("black once, as it is made", place.contains("background("));
        assertTrue(Sources.method(Sources.main("MultiView"), "    private void makeMerged() {").contains("ChatLayout.background(merged, false);"));
    }

    // ---------------- Kick's order ----------------

    private static JSONObject said(String id, String at) throws Exception {
        return new JSONObject().put("id", id).put("created_at", "2027-01-15T08:00:" + at + "Z");
    }

    private static String ids(List<JSONObject> lines) throws Exception {
        StringBuilder b = new StringBuilder();
        for (JSONObject m : lines) b.append(m.getString("id"));
        return b.toString();
    }

    /** Kick's list is newest first with whole seconds: lines of one second came out the wrong way round. */
    @Test
    public void kickLinesOfOneSecondKeepTheirOrder() throws Exception {
        LiveChat.KickPages pages = cursor -> {
            boolean first = cursor.isEmpty(); // said in the order a, b, c, d, e, f; the list answers the other way round, in two pages
            JSONArray page = first ? new JSONArray(Arrays.asList(said("f", "03"), said("e", "02"), said("d", "02")))
                    : new JSONArray(Arrays.asList(said("c", "02"), said("b", "02"), said("a", "01")));
            return new JSONObject().put("data", new JSONObject().put("messages", page).put("cursor", first ? "older" : ""));
        };
        List<JSONObject> list = LiveChat.kickLinesTo(pages, m -> false, 5);
        assertEquals("abcdef", ids(list));
        // The feed's lines, in the order they were said: e and f are on the list too, g and h came after it.
        List<JSONObject> pushed = Arrays.asList(said("e", "02"), said("f", "03"), said("g", "03"), said("h", "03"));
        assertEquals("abcdefgh", ids(LiveChat.kickJoin(list, pushed)));
    }

    // ---------------- a picture is saved whole ----------------

    @Test
    public void aPictureIsNeverSeenHalfWritten() throws Exception {
        File dir = Files.createTempDirectory("audit-chat").toFile(), f = new File(dir, "emote.png");
        try {
            assertFalse("the write broke off", Emotes.writeFile(f, out -> {
                out.write(new byte[]{1, 2, 3});
                out.flush();
                assertFalse("a line looking for it now finds none", f.exists());
                throw new IOException("full");
            }));
            assertEquals("nothing left behind", 0, dir.list().length);
            assertTrue(Emotes.writeFile(f, out -> out.write("whole".getBytes(StandardCharsets.UTF_8))));
            assertEquals("whole", new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            assertEquals(1, dir.list().length);
        } finally {
            for (File left : dir.listFiles()) assertTrue(left.delete());
            assertTrue(dir.delete());
        }
        String still = Sources.method(Sources.main("Emotes"), "    private static void saveStill(File f, Bitmap b) {");
        assertTrue(still.contains("writeFile(f, out -> {"));
        assertFalse(still.contains("FileOutputStream"));
    }

    // ---------------- another text size ----------------

    /** A picture that remembers how big it was made. */
    private static class Picture extends Drawable {
        final int w, h;
        String bounds = "";

        Picture(int w, int h) {
            this.w = w;
            this.h = h;
        }

        @Override public int getIntrinsicWidth() { return w; }
        @Override public int getIntrinsicHeight() { return h; }
        @Override public void setBounds(int l, int t, int r, int b) { bounds = (r - l) + "x" + (b - t); }
        @Override public void draw(android.graphics.Canvas c) { }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { }
        @Override public int getOpacity() { return 0; }
    }

    private static final class Moving extends Picture implements Animatable {
        Moving(int w, int h) {
            super(w, h);
        }

        @Override public void start() { }
        @Override public void stop() { }
        @Override public boolean isRunning() { return true; }
    }

    private static ImageSpan emote(Drawable d) {
        return new ImageSpan(d) {
            @Override public Drawable getDrawable() { return d; }
        };
    }

    private static Badges.Span badge(Drawable d, int gap) throws Exception {
        Badges.Span s = new Badges.Span(d, gap, () -> true);
        Field shown = Badges.Span.class.getDeclaredField("taken"); // Android's own holder of it does nothing in a test
        shown.setAccessible(true);
        shown.set(s, d);
        return s;
    }

    private static int gap(Badges.Span s) throws Exception {
        Field gap = Badges.Span.class.getDeclaredField("gap");
        gap.setAccessible(true);
        return gap.getInt(s);
    }

    @Test
    public void picturesTakeTheNewTextSize() throws Exception {
        Moving shared = new Moving(56, 28);
        Picture still = new Picture(72, 72), badge = new Picture(18, 18), gift = new Picture(36, 18);
        Moving movingBadge = new Moving(18, 18);
        Badges.Span spaced = badge(badge, 5), close = badge(gift, 0);
        Line one = new Line(new Spans("one").with(spaced, 0, 1).with(emote(shared), 1, 2).with(emote(still), 2, 3), 20);
        Line two = new Line(new Spans("two").with(close, 0, 1).with(badge(movingBadge, 5), 1, 2).with(emote(shared), 2, 3), 20);
        Line note = new Line("(note)", 13);
        Column chat = new Column();
        chat.note(note);
        chat.addView(one);
        chat.addView(two);
        Picture hidden = new Picture(36, 18);
        Support.Label out = new Support.Label();
        out.text = new Spans("gift").with(badge(hidden, 0), 0, 1);
        two.setTag(R.id.chat_support, out);

        chat.textSize(30);
        assertEquals("1.6 of the text, twice as wide as tall: the same however many lines share it", "96x48", shared.bounds);
        assertEquals("48x48", still.bounds);
        assertEquals("1.1 of the text", "33x33", badge.bounds);
        assertEquals("66x33", gift.bounds);
        assertEquals("a quarter of the text (7.5)", 8, gap(spaced));
        assertEquals("one without a gap keeps none", 0, gap(close));
        assertEquals("its copy belongs to every line at that size", "", movingBadge.bounds);
        assertEquals("support that isn't shown, for when it is again", "66x33", hidden.bounds);
        assertEquals("the note keeps its own size", Arrays.asList(13f), note.sizes);

        shared.bounds = "untouched";
        chat.textSize(30);
        assertEquals("the same size again", "untouched", shared.bounds);
        chat.textSize(20);
        assertEquals("64x32", shared.bounds);
        assertEquals("22x22", badge.bounds);
        assertEquals("back as it was", 5, gap(spaced));
    }

    /** A new line's pictures and those of a line whose text changed go by the same sizes. */
    @Test
    public void newLinesAreSizedTheSame() throws Exception {
        assertEquals(26, Emotes.badgeHigh(20, true)); // a profile picture: 1.3 of the text
        assertEquals(7, Emotes.badgeGap(20, true));
        String emotes = Sources.main("Emotes");
        assertTrue(Sources.method(emotes, "    private static ImageSpan emoteSpan(").contains("int h = emoteHigh(textPx);"));
        assertTrue(Sources.method(emotes, "    private static Badges.Span badgeSpan(").contains("int size = badgeHigh(textPx, avatar);"));
    }

    // ---------------- a Rumble stream without chat ----------------

    /** Its page was asked again, and an empty panel shown meanwhile, each time the screen was laid out. */
    @Test
    public void aRumbleStreamWithoutChatIsAskedOnce() throws Exception {
        String live = Sources.main("LiveChat");
        ScreensTest.inOrder(Sources.method(live, "    private void runRumble(Channel c0, int myGen) {"), "if (chatId.isEmpty()) {", "if (myGen != gen) return;", "noChat = c0.liveVideoId;", "off();");
        ScreensTest.inOrder(Sources.method(live, "    void show(Channel c, boolean here) {"), "c.liveVideoId.equals(noChat)", "off();", "applyNativeStyle();", "runRumble(c, g)");
        assertEquals("only that says so: a page that didn't answer is asked again", 1, Sources.count(live, "noChat = "));
    }

    // ---------------- settings that change shown lines ----------------

    /**
     * A replay no longer looks at every setting each second, so each one its lines go by has to reach them as it is
     * changed: the player is told of each, and passes it on to every chat it has.
     */
    @Test
    public void everySettingALineGoesByIsFollowedAtOnce() throws Exception {
        FakePrefs.App app = new FakePrefs.App(new File(System.getProperty("java.io.tmpdir"), "audit-chat-test"));
        Store store = FakePrefs.store(app);
        List<Object> before = LiveChat.filterKey(store);
        Set<String> told = new HashSet<>();
        android.content.SharedPreferences.OnSharedPreferenceChangeListener ear = (sp, key) -> told.add(key);
        app.file("settings").registerOnSharedPreferenceChangeListener(ear);
        store.setHideEmoteOnly(!store.hideEmoteOnly());
        store.setHideBots(!store.hideBots());
        store.setShowSupport(!store.showSupport());
        boolean removedShown = store.showRemoved(), removedMarked = store.highlightRemoved();
        app.file("settings").edit().putBoolean("showRemoved", !removedShown).putBoolean("highlightRemoved", !removedMarked).apply();
        store.setChatBadges(!store.chatBadges());
        store.setChatAvatars(!store.chatAvatars());
        store.setStreamerMentions(!store.streamerMentions());
        store.setSupportHighlight(!store.supportHighlight());
        store.setHideHiddenReplies(!store.hideHiddenReplies());
        for (Highlight h : Highlight.values()) store.setHighlightColor(h, 0xFF9D3DFF);
        for (NameList list : NameList.values()) for (Service s : Service.values()) store.setName(list, s, "comet", true);

        List<Object> after = LiveChat.filterKey(store);
        assertEquals(before.size(), after.size());
        for (int i = 0; i < after.size(); i++) assertNotEquals("setting " + i + " wasn't changed here", before.get(i), after.get(i));
        for (String key : told) assertTrue(key, MultiView.chatFilterKey(key));
        assertTrue("one for each at least: " + told, told.size() >= after.size());

        assertEquals("not each second, nor with each batch of lines", 1, Sources.count(Sources.main("ChatPanel"), "applyEmoteOnly();"));
        String web = Sources.method(Sources.main("WebStream"), "    void refreshChatFilters() {");
        for (String chat : new String[]{"liveChat", "chat", "feed", "ytFeed"}) assertTrue(chat, web.contains("if (" + chat + " != null) " + chat + ".applyEmoteOnly();"));
        assertTrue(Sources.method(Sources.main("NativeStream"), "    void refreshChatFilters() {").contains("if (chat != null) chat.applyEmoteOnly();"));
        assertTrue("where its lines are, the merged chat too", Sources.method(Sources.main("ChatPanel"), "    void applyEmoteOnly() {").contains("filterLines(lines(),"));
    }

    // ---------------- the hype map's threads ----------------

    @Test
    public void theHypeMapsThreadsGoWhenIdle() throws Exception {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) Hype.pool();
        assertTrue(pool.allowsCoreThreadTimeOut());
        assertEquals(30, pool.getKeepAliveTime(java.util.concurrent.TimeUnit.SECONDS));
        assertEquals("four at once, as before", 4, pool.getCorePoolSize());
        assertEquals("behind everything else", Thread.MIN_PRIORITY, (int) pool.submit(() -> Thread.currentThread().getPriority()).get());
    }
}

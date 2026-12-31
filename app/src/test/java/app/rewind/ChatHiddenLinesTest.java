package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * A chat that's read only for Chat stats (another stream is highlighted in multi-view, or chat is off) makes no views
 * and loads no pictures for its lines: it counts them and keeps the last few, which are drawn together, in order, as
 * soon as it shows. None is lost or drawn twice across the switch.
 */
public class ChatHiddenLinesTest {

    @Test
    public void hiddenLinesAreKeptAndDrawnOnceInOrder() {
        LiveChat.HeldLines<Integer> held = new LiveChat.HeldLines<>(3);
        assertTrue("hidden at first: kept", held.keep(1));
        assertTrue(held.keep(2));
        assertEquals("still hidden: nothing to draw", List.of(), held.shown(false));
        assertTrue(held.keep(3));
        assertTrue(held.keep(4)); // past the last 3: the oldest goes
        assertEquals(Arrays.asList(2, 3, 4), held.shown(true));
        assertEquals("drawn once", List.of(), held.shown(true));
        assertFalse("shown: drawn at once, not kept", held.keep(5));
        assertEquals(List.of(), held.shown(true));
        held.shown(false);
        assertTrue(held.keep(6));
        held.clear(); // another chat
        assertEquals(List.of(), held.shown(true));
    }

    /** Lines kept and lines drawn at once come out in the order they came, whatever the moment it starts to show. */
    @Test
    public void noLineLostOrDoubledAcrossTheSwitch() {
        LiveChat.HeldLines<Integer> held = new LiveChat.HeldLines<>(ChatLines.MAX_LINES);
        List<Integer> drawn = new ArrayList<>();
        boolean shown = false;
        for (int i = 1; i <= 30; i++) {
            if (i == 11 || i == 21) { // it shows (then hides at 21: highlighted elsewhere)
                shown = !shown;
                drawn.addAll(held.shown(shown));
            }
            if (!held.keep(i)) drawn.add(i);
        }
        drawn.addAll(held.shown(true));
        List<Integer> all = new ArrayList<>();
        for (int i = 1; i <= 30; i++) all.add(i);
        assertEquals(all, drawn);
    }

    /** Live chat: a hidden line is kept before its pictures load or a view is made; kept ones are drawn as it shows, before it's made visible. */
    @Test
    public void liveChatMakesNothingForHiddenLines() throws Exception {
        String live = Sources.main("LiveChat");
        String post = Sources.method(live, "    private void post(String user, int color, java.util.List<Emotes.Part> parts, java.util.List<Emotes.Part> badges,\n"
                + "                      Service service, String channelId, int myGen, long dueAt, String[] twitch, int roles, int support, ChatReply reply,\n"
                + "                      boolean action, long sentAt) {");
        ScreensTest.inOrder(post, "if (cs != null) cs.emotes(all);", "synchronized (held) {", "if (myGen < chatGen || held.keep(line)) return;",
                "Emotes.Rendered r = line.render(", "appendNative(line, r);");
        String visible = Sources.method(live, "    private void setVisible(boolean on) {");
        ScreensTest.inOrder(visible, "drawHeld(held.shown(on && lines));", "nativePanel.setVisibility(shown ? View.VISIBLE : View.GONE);");
        String draw = Sources.method(live, "    private void drawHeld(java.util.List<Held> back) {");
        ScreensTest.inOrder(draw, "nativePanel.addHeld(back, h -> h.render(Emotes.Load.MEMORY, avatars), this::lineView, avatars);");
        // moderator removals that came meanwhile still apply: the drawn lines go through the same view as every line
        assertTrue(Sources.method(live, "    private TextView lineView(Held line, Emotes.Rendered r) {").contains("String why = removedWhy(line.twitch);"));
        // another chat: what was kept for the one before goes (after its readers were stopped)
        ScreensTest.inOrder(Sources.method(live, "    private void startNative(String key, Runnable loop) {"), "stopIrc();",
                "nativePanel.startOver(nativeEmpty);", "held.clear();");
    }

    /** Replays: the same, and lines read ahead while hidden don't look for their pictures (they get them as it shows). */
    @Test
    public void replaysToo() throws Exception {
        String replay = Sources.main("ChatPanel");
        String show = Sources.method(replay, "    private void show(ChatSource.Message m) {");
        ScreensTest.inOrder(show, "count(m);", "checkShown();", "if (held.keep(m)) return;", "TextView t = lineView(m);", "addLine(t);");
        String check = Sources.method(replay, "    private void checkShown() {");
        ScreensTest.inOrder(check, "addHeld(held.shown(on), m -> m.rendered, (m, r) -> lineView(m), store.chatAvatars());", "if (on) picturesAhead();");
        assertTrue(Sources.method(replay, "    public void setVisibility(int visibility) {").contains("checkShown();"));
        String fetch = Sources.method(replay, "    private void fetch() {");
        assertTrue(fetch.contains("final boolean light = hiddenForNow();"));
        // waiting out of sight for its chat to be found isn't hidden: those lines are about to show, pictures loaded ahead
        assertTrue(Sources.method(replay, "    private boolean hiddenForNow() {").contains("return available && !shown();"));
        // lines read while hidden get their pictures as any read ahead, downloaded if need be, once it shows
        assertTrue(Sources.method(replay, "    private void picturesAhead() {").contains("Emotes.again(m.rendered, Emotes.Load.ALL, avatars)"));
        assertTrue(fetch.contains("light ? Emotes.Load.MEMORY : behind ? Emotes.Load.LOCAL : Emotes.Load.ALL"));
        assertTrue(Sources.method(replay, "    private void prepare(").contains("light ? Emotes.Load.MEMORY : Emotes.Load.LOCAL"));
        assertTrue(Sources.method(replay, "    private void reset(long from) {").contains("held.clear();"));
    }

    /**
     * Live chat and replays draw their kept lines the same way, through the one helper: views made, put in together,
     * then the pictures they were drawn without loaded into them; no copy of those steps elsewhere.
     */
    @Test
    public void heldLinesAreDrawnByOneHelper() throws Exception {
        String lines = Sources.main("ChatLines");
        String held = Sources.method(lines, "    <T> void addHeld(java.util.List<T> back,");
        ScreensTest.inOrder(held, "if (back.isEmpty()) return;", "Emotes.Rendered r = render.apply(line);",
                "android.widget.TextView t = view.apply(line, r);", "if (r != null && r.pending) waiting.add(t);",
                "addLines(views);", "for (android.widget.TextView t : waiting) Emotes.fill(t, avatars);");
        assertTrue(lines.contains("    private void addLines("));
        for (java.io.File f : Sources.mainFiles()) {
            if (f.getName().equals("ChatLines.java")) continue;
            String s = Sources.text(f);
            assertFalse(f.getName() + " puts kept lines in itself", s.contains("addLines("));
        }
        assertEquals(1, Sources.count(Sources.main("ChatPanel"), "addHeld("));
        assertEquals(1, Sources.count(Sources.main("LiveChat"), "addHeld("));
    }

    /** All the kept lines go in with one layout and one trim, and no slide (they're not new). */
    @Test
    public void addedTogether() throws Exception {
        String add = Sources.method(Sources.main("ChatLines"), "    private void addLines(java.util.List<? extends View> lines) {");
        ScreensTest.inOrder(add, "for (View t : lines) {", "addView(t);", "trim(MAX_LINES, MAX_LINES * 4);");
        assertFalse(add.contains("slideUp"));
        assertFalse(add.contains("measure("));
    }
}

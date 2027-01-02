package app.rewind;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Chat flows without waits, gaps, lost or repeated lines: a line never asks the network, lines already shown aren't
 * shown again, a failed read is made again, a quiet connection is asked before it's given up, and the smaller fixes
 * around them (lists, pictures, Chat stats' saves).
 */
public class ChatFlowTest {
    // ---------------- lines already shown ----------------

    /** The one set of ids every chat uses: an id is new once, the oldest are forgotten past the limit, an empty id is always new. */
    @Test
    public void anIdIsNewOnce() {
        Seen seen = new Seen(3);
        assertTrue(seen.isEmpty());
        assertTrue(seen.first("a"));
        assertFalse(seen.first("a"));
        assertTrue(seen.has("a"));
        assertFalse(seen.has("b"));
        assertFalse(seen.has(null));
        assertTrue(seen.first("b"));
        assertTrue(seen.first("c"));
        assertTrue(seen.first("d")); // a fourth: the oldest ("a") is forgotten
        assertEquals(Arrays.asList("b", "c", "d"), seen.ids());
        assertTrue(seen.first("a"));
        assertTrue(seen.first(""));
        assertTrue(seen.first(""));
        assertTrue(seen.first(null));
        assertEquals(3, seen.ids().size());
        seen.clear();
        assertTrue(seen.isEmpty());
        assertTrue(seen.first("b"));
    }

    /**
     * Pausing and coming back reads the chat again: the lines shown before aren't shown twice. Each reader asks the
     * chat's own set (kept over the pause, cleared only with the lines), and a reader that was stopped can't mark any.
     */
    @Test
    public void comingBackShowsOnlyNewLines() throws Exception {
        String s = DriftTest.src("LiveChat.java");
        assertTrue(s.contains("private final Seen seen = new Seen(SEEN_LINES);"));
        assertTrue(s.contains("return myGen == gen && seen.first(id);"));
        // Kick, Odysee, YouTube and Rumble
        assertTrue(s.contains("if (id.isEmpty() || !firstTime(id, myGen)) continue;"));
        assertTrue(s.contains("if (id.isEmpty() || !odyseeNew(m, myGen) || i < skip) continue;"));
        assertTrue(s.contains("if (!firstTime(J.str(m, \"comment_id\"), myGen) || "));
        assertTrue(s.contains("if (!firstTime(J.str(m, \"id\"), myGen) || i < skip) continue;"));
        assertTrue(s.contains("if (m == null || !firstTime(J.str(m, \"id\"), myGen)) continue;"));
        // No reader keeps a set of its own that a pause would empty.
        assertFalse(s.contains("LinkedHashSet<String> seen = new"));
        assertFalse(s.contains("rumbleSeen"));
        // Forgotten only where the lines go (another chat), in startNative.
        assertEquals(1, s.split("seen\\.clear\\(\\)", -1).length - 1);
        int start = s.indexOf("private void startNative(String key, Runnable loop) {");
        int clear = s.indexOf("seen.clear();");
        assertTrue(clear > start && clear < s.indexOf("\n    }\n", start));
        assertTrue(s.substring(start, clear).contains("if (!key.equals(ircLogin)) {"));
        // The same class everywhere ids are remembered.
        for (String f : new String[]{"KickSupport.java", "PaidChat.java", "ChatPanel.java"}) {
            String src = DriftTest.src(f);
            assertTrue(f, src.contains("new Seen("));
            assertFalse(f, src.contains("LinkedHashSet"));
        }
    }

    /** Vaughn's lines have no ids: coming back, its history is taken up after the last lines shown. */
    @Test
    public void vaughnHistoryGoesOnAfterWhatWasShown() {
        List<String> none = Collections.emptyList();
        List<String> history = Arrays.asList("a\nhi", "b\nyo", "a\nhi", "c\nlol", "d\nnew", "e\nnewer");
        assertEquals(0, LiveChat.newFrom(none, history)); // joining: all of it (the caller keeps the last few)
        assertEquals(4, LiveChat.newFrom(Arrays.asList("b\nyo", "a\nhi", "c\nlol"), history));
        assertEquals(6, LiveChat.newFrom(Arrays.asList("c\nlol", "d\nnew", "e\nnewer"), history)); // nothing new
        // The same words said twice: the place is found by the lines before it, the newest that fits.
        assertEquals(3, LiveChat.newFrom(Arrays.asList("b\nyo", "a\nhi"), history));
        assertEquals(1, LiveChat.newFrom(Arrays.asList("zz\nolder", "a\nhi"), Arrays.asList("a\nhi", "q\nafter")));
        // History that no longer reaches back to what was shown: all of it is new.
        assertEquals(0, LiveChat.newFrom(Arrays.asList("x\n1", "y\n2"), history));
        assertEquals(0, LiveChat.newFrom(Arrays.asList("x\n1"), none));
    }

    // ---------------- a line never waits for the network ----------------

    /** A live line is drawn with what's on this device; lists and pictures load beside it and come into the line after. */
    @Test
    public void aLineNeverAsksTheNetwork() throws Exception {
        String s = DriftTest.src("LiveChat.java");
        int post = s.indexOf("render.execute(() -> {");
        String body = s.substring(post, s.indexOf("main.postAtTime(", post));
        assertTrue(body.contains("Emotes.wordsNow(service, channelId)"));
        assertFalse(body.contains("Emotes.words("));
        assertTrue(body.contains("behind ? Emotes.Load.MEMORY : Emotes.Load.LOCAL"));
        assertTrue(body.contains("ChatReply.withWords(reply, w), action);"));
        assertTrue(s.contains("Emotes.render(parts, how, Badges.resolve(badges, channelId, false), avatars, reply);")); // the line's own render, never waiting
        assertFalse(s.contains("Emotes.words("));
        assertTrue(s.contains("if (r.pending) Emotes.fill(t, store.chatAvatars());"));
        // The replay panel's lines read off a page show as they come, the same way.
        String p = DriftTest.src("ChatPanel.java");
        assertTrue(p.contains("m.rendered = rendered(parts, words, m, light ? Emotes.Load.MEMORY : Emotes.Load.LOCAL);"));
        assertTrue(p.contains("Emotes.cheerNames(emoteChannel, false)"));
        assertFalse(p.contains("Emotes.words("));
        assertTrue(p.contains("if (m.rendered != null && m.rendered.pending) Emotes.fill(t, store.chatAvatars());"));
    }

    /** Which pictures a line may load: a profile picture is never downloaded for it, and not even read while they're hidden. */
    @Test
    public void profilePicturesNeverHoldALine() {
        for (Emotes.Load asked : Emotes.Load.values()) {
            assertEquals(asked, Emotes.loadFor(false, asked, true)); // an emote or badge: as asked
            assertEquals(asked, Emotes.loadFor(false, asked, false));
            assertEquals(Emotes.Load.MEMORY, Emotes.loadFor(true, asked, false)); // hidden: nothing is read for it
            assertNotEquals(Emotes.Load.ALL, Emotes.loadFor(true, asked, true)); // shown: never the network
        }
        assertEquals(Emotes.Load.LOCAL, Emotes.loadFor(true, Emotes.Load.ALL, true));
        assertEquals(Emotes.Load.MEMORY, Emotes.loadFor(true, Emotes.Load.MEMORY, true));
        // …and afterwards one is loaded for a line on screen only while they're shown.
        assertTrue(Emotes.wanted(Emotes.Pending.AVATAR, true));
        assertFalse(Emotes.wanted(Emotes.Pending.AVATAR, false));
        assertTrue(Emotes.wanted(Emotes.Pending.EMOTE, false));
        assertTrue(Emotes.wanted(Emotes.Pending.BADGE, false));
    }

    /** One download for a picture however many lines wait for it; past the limit a line keeps its words. */
    @Test
    public void linesWaitingForOnePictureShareItsDownload() {
        Emotes.Waiting<String> w = new Emotes.Waiting<>(2);
        assertTrue(w.add("u1", "line1"));
        assertFalse(w.add("u1", "line2")); // already loading
        assertFalse(w.add("u1", "line2"));
        assertTrue(w.add("u2", "line3"));
        assertFalse(w.add("u3", "line4")); // too many at once: not started
        assertEquals(Arrays.asList("line1", "line2"), w.take("u1"));
        assertTrue(w.take("u1").isEmpty());
        assertTrue(w.take("u3").isEmpty());
        assertTrue(w.add("u3", "line4")); // room again
    }

    /** Emote words for a line come at once: empty until the lists are here, never a wait. Old lists are put together again. */
    @Test
    public void wordsForALineComeAtOnce() {
        long t0 = System.nanoTime();
        assertTrue(Emotes.wordsNow(Service.YOUTUBE, "x").isEmpty());
        assertTrue(Emotes.wordsNow(Service.TWITCH, "").isEmpty());
        assertTrue(Emotes.awaitLists(Service.YOUTUBE, "x", 60_000)); // nothing to wait for
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 2000);
        long now = 10_000_000_000L, min = 60_000;
        assertFalse(Emotes.stale(now - 29 * min, true, now));
        assertTrue(Emotes.stale(now - 30 * min, true, now)); // the channel added an emote: seen within half an hour
        assertFalse(Emotes.stale(now - 4 * min, false, now));
        assertTrue(Emotes.stale(now - 5 * min, false, now)); // a list that didn't answer: asked again sooner
    }

    // ---------------- lists ----------------

    /** Two who want the same list at once make one request; a list that fails keeps what was had and is asked again later. */
    @Test
    public void oneRequestForAListAtATime() throws Exception {
        String key = "test:single:" + System.nanoTime();
        AtomicInteger loads = new AtomicInteger();
        CountDownLatch inside = new CountDownLatch(1), go = new CountDownLatch(1);
        Emotes.Loader slow = () -> {
            loads.incrementAndGet();
            inside.countDown();
            go.await(5, TimeUnit.SECONDS);
            return Collections.singletonMap("Kappa", "https://e/kappa");
        };
        List<Map<String, String>> got = Collections.synchronizedList(new ArrayList<>());
        Thread a = new Thread(() -> got.add(Emotes.cached(key, slow))), b = new Thread(() -> got.add(Emotes.cached(key, slow)));
        a.start();
        assertTrue(inside.await(5, TimeUnit.SECONDS));
        b.start();
        Thread.sleep(150); // b is at the door by now
        go.countDown();
        a.join(5000);
        b.join(5000);
        assertEquals(1, loads.get());
        assertEquals(2, got.size());
        assertEquals("https://e/kappa", got.get(0).get("Kappa"));
        assertEquals(got.get(0), got.get(1));
        assertEquals("https://e/kappa", Emotes.cached(key, () -> {
            throw new AssertionError("still fresh: not asked again");
        }).get("Kappa"));
    }

    /** A global list that answers with nothing is kept for its time, like any other: it isn't asked for with every line. */
    @Test
    public void anEmptyDailyListIsNotAskedForAgain() {
        String key = "test:global:" + System.nanoTime();
        AtomicInteger loads = new AtomicInteger();
        Emotes.Loader empty = () -> {
            loads.incrementAndGet();
            return new HashMap<>();
        };
        assertTrue(Emotes.cachedDaily(key, empty).isEmpty());
        assertTrue(Emotes.cachedDaily(key, empty).isEmpty());
        assertTrue(Emotes.cachedDaily(key, empty).isEmpty());
        assertEquals(1, loads.get());
        // One that fails is asked again only after a while, too.
        String bad = "test:global:bad:" + System.nanoTime();
        AtomicInteger tries = new AtomicInteger();
        Emotes.Loader failing = () -> {
            tries.incrementAndGet();
            throw new java.io.IOException("down");
        };
        assertTrue(Emotes.cachedDaily(bad, failing).isEmpty());
        assertTrue(Emotes.cachedDaily(bad, failing).isEmpty());
        assertEquals(1, tries.get());
    }

    /** Pictures loaded ahead belong to the chats that are open: closing the last one that uses a channel stops them. */
    @Test
    public void loadingAheadStopsWithItsLastChat() {
        Emotes.Holders h = new Emotes.Holders();
        Object chat = new Object(), other = new Object();
        assertNull(h.hold(chat, "TWITCH:1"));
        assertNull(h.hold(chat, "TWITCH:1")); // the same channel again
        assertNull(h.hold(other, "TWITCH:1"));
        assertNull(h.hold(chat, "KICK:a")); // moved on, but the other chat still uses it
        assertEquals("TWITCH:1", h.hold(other, "KICK:a")); // nobody does now: its loading stops
        assertNull(h.drop(chat));
        assertEquals("KICK:a", h.drop(other));
        assertNull(h.drop(other));
        // A channel is marked loaded when its loading finished: when lists didn't answer, only for a few minutes.
        long now = 50_000_000L;
        assertEquals(now, Emotes.preloadStamp(now, true));
        long early = Emotes.preloadStamp(now, false);
        assertTrue(early < now);
        assertFalse(Emotes.stale(early, true, now + 4 * 60_000));
        assertTrue(Emotes.stale(early, true, now + 5 * 60_000));
    }

    /** Each file being written has a name of its own, so two writers of one picture can't write into each other's. */
    @Test
    public void filesAreWrittenUnderTheirOwnNames() throws Exception {
        File dir = Files.createTempDirectory("rw-pics").toFile();
        try {
            File f = new File(dir, "x.png");
            File a = Emotes.partOf(f), b = Emotes.partOf(f);
            assertNotEquals(a, b);
            assertTrue(a.getName().startsWith("x.png.") && a.getName().endsWith(".part"));
            assertEquals(dir, a.getParentFile());
            assertTrue(Emotes.writeFile(f, "abc".getBytes(StandardCharsets.UTF_8)));
            assertArrayEquals(new String[]{"x.png"}, dir.list()); // nothing half-written left beside it
            assertEquals("abc", new String(CacheLimit.read(f, 100), StandardCharsets.UTF_8));
            assertEquals("ab", new String(CacheLimit.read(f, 2), StandardCharsets.UTF_8)); // never more than asked
            // Where it can't be put in place (a folder is in the way), nothing is left behind.
            File blocked = new File(dir, "sub");
            assertTrue(new File(blocked, "inner").mkdirs());
            assertFalse(Emotes.writeFile(blocked, "abc".getBytes(StandardCharsets.UTF_8)));
            String[] left = dir.list();
            Arrays.sort(left);
            assertArrayEquals(new String[]{"sub", "x.png"}, left);
        } finally {
            new File(dir, "sub/inner").delete();
            new File(dir, "sub").delete();
            new File(dir, "x.png").delete();
            for (File f : dir.listFiles()) f.delete();
            dir.delete();
        }
        String em = DriftTest.src("Emotes.java");
        assertTrue(em.contains("return downloading.run(url, () -> {")); // one download per picture at a time
        assertTrue(em.contains("            return downloading.run(url, () -> saveNow(url));")); // loading ahead waits for a line's download, and the other way
    }

    private static String kickSaid(String content) throws Exception {
        return KickProvider.chatLine(new org.json.JSONObject().put("id", "a").put("type", "message").put("content", content)
                .put("sender", new org.json.JSONObject().put("username", "Demo"))).text;
    }

    /** Kick's emote codes as words, compiled once and shared; Rumble's codes become pictures from the list already loaded. */
    @Test
    public void emoteCodesAsWords() throws Exception {
        assertEquals("hello KEKW there", kickSaid("hello [emote:37226:KEKW] there").replace("  ", " "));
        assertEquals("a b", kickSaid("[emote:1:a] [emote:22:b]").replace("  ", " "));
        assertEquals("[emote:x:bad] plain", kickSaid("[emote:x:bad] plain"));
        assertEquals("", kickSaid(""));
        // A word right beside an emote is still a word, in a replay as in live chat: a highlighted "gg" is found.
        assertEquals("gg Wave", kickSaid("gg[emote:1:Wave]"));
        assertEquals("Wave gg", kickSaid("[emote:1:Wave]gg"));
        assertTrue(ChatWords.has(ChatWords.plain(kickSaid("gg[emote:1:Wave]")), Collections.singleton("gg")));
        List<Emotes.Part> none = Emotes.codeParts("hi :r+smh: there", Collections.emptyMap());
        assertEquals(1, none.size());
        assertEquals("hi :r+smh: there", none.get(0).text);
        List<Emotes.Part> some = Emotes.codeParts("hi :r+smh: there", Collections.singletonMap("r+smh", "https://e/smh"));
        assertEquals(3, some.size());
        assertEquals("https://e/smh", some.get(1).url);
        assertEquals(":r+smh:", some.get(1).text);
    }

    /** Odysee's codes: an emoji's is the emoji itself, in the text; its own emotes' and stickers' are pictures; any other stays. */
    @Test
    public void odyseeCodesAreEmojiAndPictures() throws Exception {
        java.util.Map<String, String> m = new java.util.HashMap<>();
        m.put("black_heart", "🖤");
        m.put("+1", "👍");
        m.put("alien", "https://e/alien.png");
        List<Emotes.Part> emoji = Emotes.codeParts("@Ann:5 :black_heart: :+1::+1: at 10:30:15", m);
        assertEquals(1, emoji.size());
        assertEquals("@Ann:5 🖤 👍👍 at 10:30:15", emoji.get(0).text);
        assertFalse(emoji.get(0).emote());
        List<Emotes.Part> mixed = Emotes.codeParts(":+1: :alien::alien: yes", m);
        assertEquals(4, mixed.size());
        assertEquals("👍 ", mixed.get(0).text);
        assertEquals("https://e/alien.png", mixed.get(1).url);
        assertEquals("https://e/alien.png", mixed.get(2).url);
        assertEquals(" yes", mixed.get(3).text);
        // the list that comes with the app
        int pictures = 0, n = 0;
        for (String line : Sources.asset("odysee_emotes.tsv").split("\n")) {
            String[] f = line.split("\t");
            assertEquals(line, 2, f.length);
            assertTrue(line, f[0].matches("[\\w+-]+")); // what the splitter can find
            boolean picture = f[1].endsWith(".png");
            assertTrue(line, picture ? f[1].matches("(emoticons|stickers)/[\\w%./$-]+") : f[1].codePoints().anyMatch(c -> c > 127 || Character.isDigit(c)));
            if (picture) pictures++;
            n++;
        }
        assertTrue(pictures + " of " + n, pictures > 100 && n > 800);
        assertTrue(DriftTest.src("LiveChat.java").contains("Support.line(label, Emotes.odyseeParts(text), kind)"));
        assertTrue(Sources.method(DriftTest.src("Emotes.java"), "static List<Part> odyseeParts(String text)").contains("is.endsWith(\".png\") ? ODYSEE_PICS + is : is"));
    }

    // ---------------- connections ----------------

    /** A reconnect waits longer each time it fails, up to a cap, and the short time again once it worked. One helper for all. */
    @Test
    public void reconnectsWaitLongerEachTime() throws Exception {
        Workers.Backoff b = new Workers.Backoff(2000, 15_000);
        assertEquals(2000, b.next());
        assertEquals(4000, b.next());
        assertEquals(8000, b.next());
        assertEquals(15_000, b.next());
        assertEquals(15_000, b.next());
        b.worked();
        assertEquals(2000, b.next());
        Workers.Backoff quick = new Workers.Backoff(1, 2);
        assertTrue(quick.pause());
        Thread.currentThread().interrupt();
        assertFalse(new Workers.Backoff(5000, 5000).pause()); // being stopped: no wait
        assertFalse(Thread.interrupted());
        for (String f : new String[]{"LiveChat.java", "KickSupport.java", "Raids.java"}) {
            String s = DriftTest.src(f);
            assertTrue(f, s.contains("new Workers.Backoff("));
            assertFalse(f, s.contains("backoffMs"));
        }
    }

    /** One piece of work per key at a time; other keys aren't held up; a failure is the caller's and frees the key. */
    @Test
    public void oneAtATimePerKey() throws Exception {
        Workers.PerKey k = new Workers.PerKey();
        AtomicInteger together = new AtomicInteger(), most = new AtomicInteger();
        CountDownLatch otherRan = new CountDownLatch(1), hold = new CountDownLatch(1);
        Runnable same = () -> {
            try {
                k.run("a", () -> {
                    most.accumulateAndGet(together.incrementAndGet(), Math::max);
                    Thread.sleep(40);
                    together.decrementAndGet();
                    return null;
                });
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        };
        Thread[] ts = new Thread[6];
        for (int i = 0; i < ts.length; i++) (ts[i] = new Thread(same)).start();
        for (Thread t : ts) t.join(5000);
        assertEquals(1, most.get());
        Thread holder = new Thread(() -> {
            try {
                k.run("a", () -> hold.await(5, TimeUnit.SECONDS));
            } catch (Exception ignored) {
            }
        });
        holder.start();
        Thread.sleep(50);
        assertEquals("b", k.run("b", () -> {
            otherRan.countDown();
            return "b";
        }));
        assertEquals(0, otherRan.getCount());
        hold.countDown();
        holder.join(5000);
        try {
            k.run("a", () -> {
                throw new java.io.IOException("down");
            });
            fail();
        } catch (java.io.IOException expected) {
        }
        assertEquals("again", k.run("a", () -> "again"));
    }

    /** A quiet connection is asked once whether it's there; only silence after that ends it. Anything heard starts over. */
    @Test
    public void aQuietConnectionIsAskedBeforeItIsGivenUp() throws Exception {
        WebSocketLite.Quiet q = new WebSocketLite.Quiet();
        assertTrue(q.ask()); // the first silence: ask
        assertFalse(q.ask()); // the second in a row: gone
        q.heard();
        assertTrue(q.ask());
        q.heard();
        q.heard();
        assertTrue(q.ask());
        // Twitch's and Vaughn's chats do this instead of connecting anew after 90 quiet seconds (lines said meanwhile were lost).
        String s = DriftTest.src("LiveChat.java");
        assertTrue(s.contains("} catch (java.net.SocketTimeoutException silent) {\n                        if (!quiet.ask()) break;"));
        assertTrue(s.contains("out.write(\"PING :sidestream\\r\\n\");"));
        assertTrue(s.contains("quiet.heard();\n                    Stats.chatBytes(line.length() + 2);"));
        assertTrue(s.contains("String msg = ws.receiveOrQuiet();"));
        assertTrue(s.contains("if (!ws.ask(null)) break;"));
        assertTrue(DriftTest.src("KickSupport.java").contains("ws.ask(\"{\\\"event\\\":\\\"pusher:ping\\\",\\\"data\\\":{}}\")"));
    }

    /** A quiet chat's read timeout part-way through a line keeps the line: the next read finishes it, nothing is lost or split. */
    @Test
    public void aLineCutByATimeoutIsFinishedNotLost() throws Exception {
        java.util.Iterator<Object> parts = Arrays.<Object>asList("@id=1 PRIVMSG #demo :hel", new java.net.SocketTimeoutException(),
                "lo there\r\nPI", new java.net.SocketTimeoutException(), "NG :tmi\r\nlast").iterator();
        java.io.Reader r = new java.io.Reader() {
            @Override
            public int read(char[] b, int off, int len) throws java.io.IOException {
                if (!parts.hasNext()) return -1;
                Object p = parts.next();
                if (p instanceof java.io.IOException) throw (java.io.IOException) p;
                String t = (String) p;
                t.getChars(0, t.length(), b, off);
                return t.length();
            }

            @Override
            public void close() {
            }
        };
        WebSocketLite.Lines lines = new WebSocketLite.Lines(r);
        int timeouts = 0;
        List<String> got = new ArrayList<>();
        while (true) {
            String line;
            try {
                line = lines.readLine();
            } catch (java.net.SocketTimeoutException quiet) {
                timeouts++;
                continue;
            }
            if (line == null) break;
            got.add(line);
        }
        assertEquals(2, timeouts);
        assertEquals(Arrays.asList("@id=1 PRIVMSG #demo :hello there", "PING :tmi", "last"), got);
    }

    /** A server that takes the connection and then says nothing can't hold a chat thread: the greeting has a time limit. */
    @Test(timeout = 10_000)
    public void aSilentServerCannotHangTheConnection() throws Exception {
        try (java.net.ServerSocket silent = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            long t0 = System.nanoTime();
            try {
                WebSocketLite.tls("127.0.0.1", silent.getLocalPort(), 400, 90_000).close();
                fail("no greeting came");
            } catch (java.io.IOException expected) {
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assertTrue("gave up after " + ms + " ms", ms >= 300 && ms < 5000);
        }
        // Twitch's chat and the WebSocket chats connect through it: one place checks whose certificate it is.
        assertTrue(DriftTest.src("LiveChat.java").contains("sock = WebSocketLite.tls(\"irc.chat.twitch.tv\", 6697, QUIET_MS);"));
        assertFalse(DriftTest.src("LiveChat.java").contains("getDefaultHostnameVerifier"));
        assertEquals(1, DriftTest.src("WebSocketLite.java").split("getDefaultHostnameVerifier\\(", -1).length - 1);
    }

    /** One message of Kick's feed that isn't JSON is skipped; the connection isn't thrown away for it. */
    @Test
    public void anUnreadableFeedMessageIsSkipped() throws Exception {
        assertNull(KickSupport.frame("not json"));
        assertNull(KickSupport.frame(""));
        assertEquals("pusher:pong", KickSupport.frame("{\"event\":\"pusher:pong\"}").getString("event"));
        String s = DriftTest.src("KickSupport.java");
        // Closed while it was still connecting: the socket just made is closed, not left open.
        int made = s.indexOf("socket = ws;");
        assertTrue(made > 0 && s.indexOf("if (closed) return false;", made) - made < 40);
    }

    // ---------------- replays ----------------

    /** A replay read that fails is made again from the same moment; only a moment that keeps failing is stepped over. */
    @Test
    public void aFailedReplayReadLosesNoLines() throws Exception {
        long from = 1_000_000;
        for (int n = 1; n < ChatPanel.GIVE_UP; n++) assertEquals(from, ChatPanel.afterFailure(from, n));
        assertEquals(from + ChatSource.WINDOW_MS, ChatPanel.afterFailure(from, ChatPanel.GIVE_UP));
        assertTrue(ChatPanel.GIVE_UP >= 3);
        String s = DriftTest.src("ChatPanel.java");
        assertTrue(s.contains("read.until = afterFailure(from, ++failures);"));
        assertTrue(s.contains("retryAt = android.os.SystemClock.uptimeMillis() + retry.next();")); // …and not at once, over and over
        assertTrue(s.contains("until = ChatSource.next(from, list.isEmpty(), last);"));
    }

    /** An empty answer covers only its own few seconds: a slow chat's lines aren't stepped over (it used to skip 15 s). */
    @Test
    public void anEmptyAnswerSkipsOnlyWhatItCovers() {
        long from = 2_000_000;
        assertEquals(from + ChatSource.WINDOW_MS, ChatSource.next(from, true, from));
        assertEquals(5000, ChatSource.WINDOW_MS);
        assertEquals(from + 3200, ChatSource.next(from, false, from + 3200)); // on from the newest line read
        assertEquals(from + 1000, ChatSource.next(from, false, from)); // a batch stuck on one moment moves on a second
        assertEquals(from + 1000, ChatSource.next(from, false, from - 50));
    }

    /** How busy chat is, measured one way for the hype map and for a past stream's Chat stats. */
    @Test
    public void chatRateOfABatch() throws Exception {
        assertEquals(0, ChatSource.perWindow(0, 0, 0), 0);
        assertEquals(10, ChatSource.perWindow(10, 0, 4000), 0); // short of full: a window's worth
        assertEquals(120, ChatSource.perMinute(10, 0, 4000), 0);
        assertEquals(24, ChatSource.perWindow(24, 0, 100), 0);
        // A full batch covers less than the window: 25 lines in 1.5 s (+1 s) are 50 in 5 s, 600 a minute.
        assertEquals(50, ChatSource.perWindow(25, 10_000, 11_500), 1e-9);
        assertEquals(600, ChatSource.perMinute(25, 10_000, 11_500), 1e-9);
        assertEquals(125, ChatSource.perWindow(25, 10_000, 10_000), 1e-9); // all in one moment: never under a second
        List<ChatSource.Message> batch = new ArrayList<>();
        assertEquals(0, ChatSource.perWindow(batch), 0);
        for (int i = 0; i < 25; i++) {
            ChatSource.Message m = new ChatSource.Message();
            m.at = 10_000 + i * 62; // the last at 11,488
            batch.add(m);
        }
        assertEquals(25 * 5000.0 / 2488, ChatSource.perWindow(batch), 1e-9);
        assertTrue(DriftTest.src("Hype.java").contains("ChatSource.perWindow(src.after(at))"));
        assertTrue(DriftTest.src("ChatStats.java").contains("ChatSource.perMinute(k, lo, hi)"));
        assertFalse(DriftTest.src("Hype.java").contains("FULL_BATCH"));
        assertFalse(DriftTest.src("ChatStats.java").contains("FULL_BATCH"));
    }

    /** A page sub line with an absurd number of months is words, not a crash that took the rest of its batch with it. */
    @Test
    public void aSubLineWithAnAbsurdNumberIsJustWords() throws Exception {
        String huge = "MossyLantern subscribed with Prime. They've subscribed for 99999999999999999999999 months!";
        assertTrue(Support.pageNotice("MossyLantern", huge));
        assertEquals("subscribed with Prime. They've subscribed for 99999999999999999999999 months!", Support.pageSub("MossyLantern", huge));
        String real = Support.pageSub("MossyLantern", "MossyLantern subscribed with Prime. They've subscribed for 5 months, currently on a 3 month streak!");
        assertTrue(real, real.contains("5") && !real.contains("They've"));
        String most = Support.pageSub("MossyLantern", "MossyLantern subscribed at Tier 1. They've subscribed for 9999 months!");
        assertTrue(most, most.contains("9,999"));
        // …and whatever else goes wrong in one line, the others still show.
        String s = DriftTest.src("ChatPanel.java");
        assertTrue(s.contains("prepare(m, words, cheers, light);\n                    } catch (RuntimeException odd) {"));
    }

    // ---------------- pacing, parsing ----------------

    /** Lines of a polled chat are spread over the time until the next read, and catch up when they've fallen behind. */
    @Test
    public void polledLinesAreSpreadEvenly() {
        assertEquals(1000, LiveChat.pollBase(1000, 0, 2000)); // nothing due: from now
        assertEquals(3000, LiveChat.pollBase(1000, 3000, 2000)); // after the last one still due
        assertEquals(5000, LiveChat.pollBase(1000, 5000, 2000)); // two reads behind is still in order
        assertEquals(3000, LiveChat.pollBase(1000, 5001, 2000)); // further behind: one read from now
        assertEquals(0, LiveChat.pollSpacing(2000, 0, 800));
        assertEquals(800, LiveChat.pollSpacing(2000, 1, 800));
        assertEquals(500, LiveChat.pollSpacing(2000, 4, 800));
        assertEquals(50, LiveChat.pollSpacing(500, 10, 600));
        assertEquals(0, LiveChat.pollSpacing(500, -3, 600));
    }

    /** YouTube's lines are read one way for chat and for Chat stats; text is tidied with patterns compiled once. */
    @Test
    public void youTubeLinesReadOneWay() throws Exception {
        JSONObject m = new JSONObject().put("u", "@OakAndEmber").put("p", new JSONArray()
                .put(new JSONArray().put("hello "))
                .put(new JSONArray().put(":wave:").put("https://e/wave"))
                .put(new JSONArray().put(""))
                .put("not a part"));
        assertEquals("OakAndEmber", LiveChat.youTubeName(m));
        assertEquals("Oak@Ember", LiveChat.youTubeName(new JSONObject().put("u", "Oak@Ember")));
        List<Emotes.Part> parts = LiveChat.youTubeParts(m);
        assertEquals(2, parts.size());
        assertEquals("hello ", parts.get(0).text);
        assertFalse(parts.get(0).emote());
        assertEquals("https://e/wave", parts.get(1).url);
        assertTrue(LiveChat.youTubeParts(new JSONObject()).isEmpty());
        assertEquals("a b c", LiveChat.oneSpaced("  a \n\t b   c "));
        String cs = DriftTest.src("ChatStats.java");
        assertTrue(cs.contains("List<Emotes.Part> parts = LiveChat.youTubeParts(m);"));
        assertTrue(cs.contains("String user = LiveChat.youTubeName(m)"));
        // No pattern is compiled per line any more.
        String lc = DriftTest.src("LiveChat.java");
        for (String perLine : new String[]{".replaceFirst(\"^@\"", ".replaceAll(\"\\\\s+\"", ".matches(\"[0-9a-fA-F]{6}\")"})
            assertFalse(perLine, lc.contains(perLine));
        assertFalse(cs.contains(".replaceFirst(\"^@\""));
        assertFalse(DriftTest.src("PaidChat.java").contains(".replaceAll(\"["));
        assertFalse(DriftTest.src("PaidChat.java").contains("digits.matches("));
        assertTrue(DriftTest.src("WebStream.java").contains("java.util.regex.Matcher x = CSS_RGB.matcher(css == null ? \"\" : css);"));
        assertEquals(1, Support.tier("1000"));
        assertEquals(3, Support.tier("3000"));
        assertEquals(-1, Support.tier("4000"));
        assertEquals(-1, Support.tier("0000"));
        assertEquals(-1, Support.tier("10000"));
        assertEquals(0, Support.tier("prime"));
        // Amounts still read the same with the patterns compiled once.
        PaidChat paid = new PaidChat();
        assertTrue(paid.add("$ 1,234.50"));
        assertTrue(paid.add("€2,00"));
        assertFalse(paid.add("$1,23,4"));
        assertEquals(new java.math.BigDecimal("1234.50"), paid.totals().get("$"));
        assertTrue(paid.first("id1"));
        assertFalse(paid.first("id1"));
        assertEquals("[\"id1\"]", paid.ids().toString());
    }

    /** The clips map and the hype map smooth and pick their moments one way. */
    @Test
    public void momentsPickedOneWay() throws Exception {
        float[] s = Hype.smooth(new float[]{0, 4, 0, 0, 8, 0});
        assertArrayEquals(new float[]{1, 2, 1, 2, 4, 2}, s, 1e-6f);
        assertEquals(4f, Hype.max(s), 0);
        assertEquals(0f, Hype.max(new float[0]), 0);
        assertArrayEquals(new boolean[]{false, true, false, false, true, false}, Hype.peaks(s, i -> true, 10));
        assertArrayEquals(new boolean[]{false, false, false, false, true, false}, Hype.peaks(s, i -> true, 1)); // the highest first
        assertArrayEquals(new boolean[]{false, true, false, false, false, false}, Hype.peaks(s, i -> s[i] < 3, 10)); // only those that are enough
        float[] near = {0, 5, 4, 6, 0, 0};
        assertArrayEquals(new boolean[]{false, false, false, true, false, false}, Hype.peaks(near, i -> true, 10)); // none within three of a higher one
        String clips = DriftTest.src("Clips.java");
        assertTrue(clips.contains("Hype.smooth(c)") && clips.contains("Hype.peaks(s, i -> c[i] >= 2, 10)"));
        assertEquals("2026-01-31T18:05:00Z", Clips.iso(1769882700000L));
        assertEquals(1, (DriftTest.src("Clips.java") + DriftTest.src("ChatStatsHistory.java")).split("yyyy-MM-dd'T'HH:mm:ss'Z'", -1).length - 1);
    }

    // ---------------- Chat stats ----------------

    /** A checkpoint saves the counts every minute, but every chatter and emote only now and then, and when the session ends. */
    @Test
    public void checkpointsWriteTheDetailOnlyNowAndThen() throws Exception {
        long min = 60_000, t = 100 * min;
        assertTrue(ChatStats.detailDue(false, 0, t)); // a session's first save
        assertFalse(ChatStats.detailDue(false, t, t + min));
        assertFalse(ChatStats.detailDue(false, t, t + 14 * min));
        assertTrue(ChatStats.detailDue(false, t, t + 15 * min));
        assertTrue(ChatStats.detailDue(true, t, t + 1)); // ending: always
        // A save of the index alone keeps pointing at the detail last written; one with the detail takes the other file.
        assertFalse(ChatStatsHistory.alternate(false, false, true)); // a first save: the plain file
        assertFalse(ChatStatsHistory.alternate(false, true, false));
        assertTrue(ChatStatsHistory.alternate(true, false, true));
        assertFalse(ChatStatsHistory.alternate(true, true, true));
        assertFalse(ChatStatsHistory.alternate(true, false, false));
        assertTrue(ChatStatsHistory.alternate(true, true, false));
        String s = DriftTest.src("ChatStats.java");
        // The checkpoint's copy of everything is made on the history's thread, not on the main one while chat runs.
        assertTrue(s.contains("final java.util.function.Supplier<Snapshot> atEnd = ending ? snapshot(true) : null;"));
        assertTrue(s.contains("if (sessionStart == session) snapshot = snapshot(false).get();"));
        assertTrue(s.contains("retryLive();\n            save(false, false);"));
        assertTrue(s.contains("checkpointPending = false;\n        save(true, false);"));
        assertTrue(DriftTest.src("ChatStatsHistory.java").contains("entry.put(\"alternate\", alternate(true, prior.optBoolean(\"alternate\"), detail != null));"));
    }

    /** Past the most chatters kept by name the count says so with a "+", instead of standing still as if nobody new came. */
    @Test
    public void chattersPastTheLimitShowAPlus() {
        assertTrue(ChatStats.MAX_CHATTERS <= 50_000); // about 170 bytes each: 9 MB at the most for one stream
        assertEquals("1,234", ChatStats.chatters(1234, false, "—"));
        assertEquals("50,000+", ChatStats.chatters(50_000, true, "—"));
        assertEquals("—", ChatStats.chatters(0, false, "—"));
        assertEquals("0", ChatStats.chatters(0, false, "0"));
        assertEquals("12,345", Support.num(12345));
    }

    /** What was paid on Odysee is saved with the session like Rumble's, so it's still there when the stream is come back to. */
    @Test
    public void odyseeTipsAreSavedLikeRants() throws Exception {
        JSONObject odysee = new JSONObject(), rumble = new JSONObject(), twitch = new JSONObject();
        ChatStats.putPaid(odysee, Service.ODYSEE, 1250);
        ChatStats.putPaid(rumble, Service.RUMBLE, 999);
        ChatStats.putPaid(twitch, Service.TWITCH, 500);
        assertEquals(1250, ChatStats.paidCents(odysee));
        assertEquals(12.5, odysee.getDouble("tip_dollars"), 0);
        assertEquals(999, ChatStats.paidCents(rumble));
        assertEquals(0, twitch.length());
        assertEquals(0, ChatStats.paidCents(twitch));
        // A file saved before this, with Rumble's name for it, reads as it did.
        assertEquals(350, ChatStats.paidCents(new JSONObject("{\"rant_dollars\":3.5}")));
        String s = DriftTest.src("ChatStats.java");
        assertTrue(s.contains("putPaid(sup, service, paidCents);"));
        assertTrue(s.contains("paidCents += paidCents(sup);"));
    }

    /**
     * Chat stats' top emote shows a copy of a moving picture of its own (chat's is sized for its lines), decoded off the
     * main thread (a busy chat's top emote changes often), and the one it replaces stops moving.
     */
    @Test
    public void topEmoteShowsItsOwnCopy() throws Exception {
        String s = DriftTest.src("ChatStats.java");
        String picture = Sources.method(s, "    private void picture(android.widget.ImageView iv, String url) {");
        int off = picture.indexOf("io.execute(() -> {"), copy = picture.indexOf("Emotes.ownCopy(url, got)");
        assertTrue("the copy is decoded on the worker", off > 0 && copy > off);
        assertEquals(1, Sources.count(s, "Emotes.ownCopy("));
        assertTrue(picture.contains("else iv.setImageDrawable(copy);"));
        int stop = picture.indexOf("stop(iv.getDrawable());");
        assertTrue("the old picture stops before it's replaced", stop >= 0 && stop < picture.indexOf("iv.setImageDrawable(null);"));
        assertFalse(s.contains("setImageDrawable(p.moving)"));
    }

    // ---------------- built once ----------------

    /** What the audit found written twice is written once, and what nothing used is gone. */
    @Test
    public void builtOnce() throws Exception {
        String lc = DriftTest.src("LiveChat.java"), cp = DriftTest.src("ChatPanel.java"), cl = DriftTest.src("ChatLines.java");
        // A chat line's view and its shadow
        assertTrue(lc.contains("TextView t = ChatLines.line(a, b, store.chatSize(), ChatLayout.seeThrough(store));"));
        assertTrue(cp.contains("TextView t = line(getContext(), b, store.chatSize(), clear);"));
        assertEquals(1, (lc + cp + cl).split("setShadowLayer\\(0, 0, 0, 0\\)", -1).length - 1);
        // How many lines from before joining
        assertEquals(40, LiveChat.JOIN_LINES);
        assertFalse(DriftTest.src("WebStream.java").contains("YT_JOIN_LINES"));
        assertTrue(DriftTest.src("WebStream.java").contains("lines.size() > LiveChat.JOIN_LINES"));
        // Reading a whole file
        for (String f : new String[]{"Emotes.java", "ChatStats.java", "ChatStatsHistory.java", "Hype.java"}) {
            String s = DriftTest.src(f);
            assertTrue(f, s.contains("CacheLimit.read("));
            assertFalse(f, s.contains("new FileInputStream("));
        }
        // Thousands apart
        assertFalse(DriftTest.src("ChatStats.java").contains("String num(long n)"));
        // Nothing left that nothing calls
        assertFalse(lc.contains("private final ExecutorService io;"));
        assertFalse(DriftTest.src("PaidChat.java").contains("String display()"));
        assertFalse(DriftTest.src("ChatLayout.java").contains("boolean side(String pos)"));
        assertFalse(cl.contains("int lineW"));
        assertFalse(DriftTest.src("Earnings.java").contains("static String line("));
        assertFalse(DriftTest.src("ChatStats.java").contains("private static void add(List<String> out, String label, long n)"));
        // State the chat's threads read is safe to read from them.
        assertTrue(lc.contains("private volatile int gen;"));
        assertTrue(lc.contains("private volatile Channel currentChannel;"));
        assertFalse(lc.contains("wordsFor"));
    }
}

package app.rewind;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Session logs (owner, 2026-12-29, as WorldTV has): what Sidestream did, a file for each time it was opened, read on the
 * website's Diagnostics page. The newest few are kept, on this TV only, or none when that is switched off.
 * <p>
 * Every line is a time and an event that starts with a tag, each detail with its own ("Service: ", "Stream URL: "), so
 * what one looks for is found by searching for its tag. They hold what the crash reports' trail does ({@link Crashes#note}), and the page of each stream played (owner,
 * 2026-12-29: "include the links"). A player's own addresses stay out: those can hold a key to the stream.
 */
final class SessionLog {
    /** How many can be kept, of these and of the crash reports; 0: off. */
    static final int[] KEEP = {0, 5, 10, 20, 30};
    static final int DEFAULT = 5;
    /** No log gets larger, however long Sidestream stays open (owner, 2026-12-29): it goes on with its newest events, half as large. */
    static final int MAX_BYTES = 64 * 1024;
    /** Nor is one event longer: a stream's link or an error can be any length. */
    static final int MAX_EVENT = 1000;
    /** Back on screen sooner than this, it's still the same session. */
    static final long SAME_MS = 10 * 60_000;
    static final String PREFIX = "session-";
    private static final String DAY_AND_TIME = "yyyy-MM-dd HH:mm:ss";

    /** One time Sidestream was open: its file, and the events not in it yet. */
    private static final class Session {
        final long start;
        final Crashes.Trail waiting = new Crashes.Trail(200);

        Session(long start) {
            this.start = start;
        }
    }

    /** The one going on is the last; those before it still have events to write. */
    private static final ArrayDeque<Session> sessions = new ArrayDeque<>();
    private static long leftAt;
    /** Held while the files are written or deleted, never while an event is noted. */
    private static final Object FILES = new Object();

    private SessionLog() {
    }

    static String keepLabel(int n) {
        return n == 0 ? I18n.t("Off") : String.valueOf(n);
    }

    static synchronized void add(long now, String event) {
        if (off()) return;
        if (sessions.isEmpty()) sessions.addLast(new Session(now));
        String line = event.replaceAll("\\s+", " ").trim();
        sessions.getLast().waiting.add(now, line.length() > MAX_EVENT ? line.substring(0, MAX_EVENT) + "…" : line);
    }

    /** No Sidestream screen shows any more. */
    static synchronized void left(long now) {
        leftAt = now;
    }

    /** A Sidestream screen shows again: a new session (true), unless it was gone only for a moment. */
    static synchronized boolean back(long now) {
        boolean fresh = leftAt > 0 && now - leftAt > SAME_MS;
        if (fresh && !sessions.isEmpty()) sessions.addLast(new Session(Math.max(now, sessions.getLast().start + 1)));
        leftAt = 0;
        return fresh;
    }

    /** Writes the events noted since the last time. Not on the main thread, but for a crash. */
    static void flush() {
        synchronized (FILES) {
            while (true) {
                Session s;
                List<String> lines;
                boolean last;
                synchronized (SessionLog.class) {
                    if (sessions.isEmpty()) return;
                    s = sessions.getFirst();
                    lines = s.waiting.take(DAY_AND_TIME);
                    last = sessions.size() == 1;
                    if (!last) sessions.removeFirst();
                }
                int keep = keep(); // after they were taken: what was noted since it was switched on isn't dropped
                if (keep > 0 && !lines.isEmpty()) try {
                    append(s, lines, keep);
                } catch (IOException ignored) {
                }
                if (last) return;
            }
        }
    }

    private static void append(Session s, List<String> lines, int keep) throws IOException {
        File dir = Crashes.dir;
        if (dir == null || !dir.isDirectory() && !dir.mkdirs()) return;
        File file = new File(dir, PREFIX + s.start + ".txt");
        String text = String.join("\n", lines) + "\n";
        if (!file.exists()) {
            Crashes.prune(PREFIX, keep - 1); // room for this one
            text = Crashes.version() + text;
        }
        if (file.length() + text.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES) write(file, text, true);
        else replace(file, Crashes.version() + Crashes.SHORTENED + newest((file.exists() ? Crashes.read(file) : "") + text, MAX_BYTES / 2));
    }

    /**
     * A log made again, shorter: beside it first, then in its place at once. So one being read (on the website, or for a
     * download, which hold no lock) is never empty or cut, and Sidestream closing meanwhile leaves the log as it was.
     */
    private static void replace(File file, String text) throws IOException {
        File part = part(file.getParentFile());
        try {
            write(part, text, false);
            if (!part.renameTo(file)) throw new IOException("The log couldn't be replaced");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            part.delete(); // still there only when that failed
        }
    }

    /** Where a shorter log is made: not a name {@link Crashes#list} takes for one. */
    private static File part(File dir) {
        return new File(dir, "session.tmp");
    }

    /** The last whole lines of a text, within so many bytes. */
    static String newest(String text, int bytes) {
        byte[] all = text.getBytes(StandardCharsets.UTF_8);
        if (all.length <= bytes) return text;
        int from = all.length - bytes;
        while (from < all.length && all[from - 1] != '\n') from++;
        return new String(all, from, all.length - from, StandardCharsets.UTF_8);
    }

    private static void write(File f, String text, boolean add) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f, add)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static int keep() {
        return Provider.app == null ? DEFAULT : Store.keepSessions(Provider.app.getSharedPreferences("settings", Context.MODE_PRIVATE));
    }

    /** Whether it's switched off: then nothing waits to be written either, and once on again a new log begins. */
    private static synchronized boolean off() {
        if (keep() > 0) return false;
        sessions.clear();
        return true;
    }

    /** Deletes the oldest beyond so many (holding {@link #FILES}), and what a rewrite cut short left. */
    private static void delete(int beyond) {
        Crashes.prune(PREFIX, beyond);
        File dir = Crashes.dir;
        //noinspection ResultOfMethodCallIgnored
        if (dir != null) part(dir).delete();
    }

    /** Deletes the oldest beyond those to keep; all of them when it's off. */
    static void prune() {
        synchronized (FILES) {
            off();
            delete(keep());
        }
    }

    /** Deletes them all, with what isn't written yet: what comes next begins a new log. */
    static void clear() {
        synchronized (FILES) {
            synchronized (SessionLog.class) {
                sessions.clear();
            }
            delete(0);
        }
    }

    /** The website's list: each opens to its events, the newest first. */
    static String pageHtml() {
        flush();
        prune();
        File[] files = Crashes.list(PREFIX), crashes = Crashes.list(Crashes.PREFIX);
        if (files.length == 0) return "<p class=muted style='margin:0'>" + J.escHtml(WebWords.t(keep() == 0 ? "Session logs are off." : "No session logs saved.")) + "</p>" + Crashes.buttons("sessions", null);
        StringBuilder b = new StringBuilder();
        long next = Long.MAX_VALUE; // when the session after this one began
        for (File f : files) {
            long start = Crashes.stamp(f);
            String text;
            try {
                text = Crashes.read(f).trim();
            } catch (IOException e) {
                continue;
            }
            int events = 0, crashed = 0;
            for (String line : text.split("\n")) if (!line.isEmpty() && Character.isDigit(line.charAt(0))) events++; // not the version, nor that it was shortened
            for (File c : crashes) if (Crashes.stamp(c) >= start && Crashes.stamp(c) < next) crashed++;
            next = start;
            b.append("<details class=crash data-k=").append(start).append("><summary><b>") // its start: the time and count change while it goes on
                    .append(J.escHtml(span(start, Math.max(start, f.lastModified())))).append("</b> <span class=muted>")
                    .append(J.escHtml(WebWords.f("Events: %s", events)))
                    .append("</span>").append(crashed == 0 ? "" : " <span style='color:var(--bad)'>" + J.escHtml(WebWords.f("Crashes: %s", crashed)) + "</span>")
                    .append("</summary><pre>").append(J.escHtml(text)).append("</pre></details>");
        }
        return b.append(Crashes.buttons("sessions", "Delete session logs")).toString();
    }

    /** "29 Dec 2026, 10:31 – 11:02"; with its own day at the end when it ended on another. */
    static String span(long start, long end) {
        SimpleDateFormat day = new SimpleDateFormat("d MMM yyyy", Locale.getDefault()), time = new SimpleDateFormat("HH:mm", Locale.getDefault());
        String from = day.format(new Date(start)), to = day.format(new Date(end));
        return from + ", " + time.format(new Date(start)) + " – " + (from.equals(to) ? "" : to + ", ") + time.format(new Date(end));
    }
}

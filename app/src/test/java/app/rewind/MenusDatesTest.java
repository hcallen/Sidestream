package app.rewind;

import org.junit.After;
import org.junit.Test;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiFunction;

import static org.junit.Assert.*;

/**
 * Dates and times on Guide rows and Home tiles ("Dec 21", "9:00 AM"): each format is made once per menu language,
 * not looked up and made again for every row, and says exactly what a format made on the spot would.
 */
public class MenusDatesTest {
    private final TimeZone zoneBefore = TimeZone.getDefault();

    @After public void putBack() {
        TimeZone.setDefault(zoneBefore);
    }

    /** 21 Dec 2026, 15:30 UTC. */
    private static final long AT = 1_797_867_000_000L;

    /** What Android's best pattern gives for these skeletons in English, standing in for it (not in these tests). */
    private static final Map<String, String> PATTERNS = new HashMap<>();

    static {
        PATTERNS.put("MMMd", "MMM d");
        PATTERNS.put("hm", "h:mm a");
        PATTERNS.put("Hm", "HH:mm");
    }

    private final List<String> made = new ArrayList<>();
    private final BiFunction<Locale, String, DateFormat> make = (loc, skeleton) -> {
        made.add(loc + " " + skeleton);
        return new SimpleDateFormat(PATTERNS.getOrDefault(skeleton, "MMM d"), loc);
    };

    @Test public void oneFormatPerLanguageAndParts() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Ui.DateFormats dates = new Ui.DateFormats(make);
        assertEquals("Dec 21", dates.format(Locale.ENGLISH, "MMMd", AT));
        assertEquals("Dec 22", dates.format(Locale.ENGLISH, "MMMd", AT + 86_400_000L));
        assertEquals("3:30 PM", dates.format(Locale.ENGLISH, "hm", AT));
        assertEquals("the 24-hour clock is a format of its own", "15:30", dates.format(Locale.ENGLISH, "Hm", AT));
        assertEquals("3:30 PM", dates.format(Locale.ENGLISH, "hm", AT));
        assertEquals(java.util.Arrays.asList("en MMMd", "en hm", "en Hm"), made);
    }

    /** Each language has its formats: going back to one uses its own again, not one made for another. */
    @Test public void eachLanguageHasItsOwn() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Ui.DateFormats dates = new Ui.DateFormats(make);
        String en = dates.format(Locale.ENGLISH, "MMMd", AT);
        String fr = dates.format(Locale.FRENCH, "MMMd", AT);
        assertEquals(new SimpleDateFormat("MMM d", Locale.FRENCH).format(new java.util.Date(AT)), fr);
        assertNotEquals("written in the new language", en, fr);
        assertEquals(en, dates.format(Locale.ENGLISH, "MMMd", AT));
        assertEquals(fr, dates.format(Locale.FRENCH, "MMMd", AT));
        assertEquals("one made for each", java.util.Arrays.asList("en MMMd", "fr MMMd"), made);
    }

    @Test public void keepsNoMoreThanItsBound() {
        Ui.DateFormats dates = new Ui.DateFormats(make);
        for (int i = 0; i <= Ui.DateFormats.MOST; i++) dates.format(Locale.ENGLISH, "s" + i, AT);
        assertEquals(Ui.DateFormats.MOST + 1, made.size());
        dates.format(Locale.ENGLISH, "s" + Ui.DateFormats.MOST, AT); // the latest: still kept
        assertEquals(Ui.DateFormats.MOST + 1, made.size());
        dates.format(Locale.ENGLISH, "s0", AT); // the oldest made way for it
        assertEquals(Ui.DateFormats.MOST + 2, made.size());
    }

    /** The TV moved to another time zone: a kept format says the time there, as one made now would. */
    @Test public void followsTheTvsTimeZone() {
        Ui.DateFormats dates = new Ui.DateFormats(make);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        assertEquals("15:30", dates.format(Locale.ENGLISH, "Hm", AT));
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
        assertEquals("00:30", dates.format(Locale.ENGLISH, "Hm", AT));
        assertEquals(1, made.size());
    }

    /** The phone page and reminders write dates off the main thread too: a shared format mustn't mix up two at once. */
    @Test public void severalThreadsAtOnce() throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Ui.DateFormats dates = new Ui.DateFormats(make);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<String>> work = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                final int day = t;
                work.add(() -> {
                    SimpleDateFormat own = new SimpleDateFormat("MMM d", Locale.ENGLISH);
                    for (int i = 0; i < 3000; i++) {
                        long at = AT + (day * 40L + i % 40) * 86_400_000L;
                        String got = dates.format(Locale.ENGLISH, "MMMd", at), want = own.format(new java.util.Date(at));
                        if (!got.equals(want)) return got + " instead of " + want;
                    }
                    return "";
                });
            }
            for (Future<String> f : pool.invokeAll(work)) assertEquals("", f.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test public void theAppsDatesGoThroughIt() throws Exception {
        String ui = Sources.main("Ui");
        assertTrue(Sources.method(ui, "    private static String date(long epochMs, String skeleton) {").contains("return DATES.format(I18n.locale(), skeleton, epochMs);"));
        assertEquals("made in one place only", 1, Sources.count(ui, "new java.text.SimpleDateFormat("));
        // Review, 2026-12-21: its own least-recently-used map was a copy of Recent's; formatting stays under its lock.
        String format = Sources.method(ui, "        synchronized String format(Locale loc, String skeleton, long epochMs) {");
        assertTrue(format.contains("made.keep(loc + \" \" + skeleton, () -> make.apply(loc, skeleton));"));
        assertTrue(ui.contains("private final Recent<java.text.DateFormat> made = new Recent<>(MOST);"));
        assertFalse(ui.contains("removeEldestEntry"));
    }
}

package app.rewind;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * Who may use the companion website (the phone & computer page): nobody until it's turned on on the TV, and then only
 * browsers where the code shown on the TV was entered once, unless asking for one is turned off (owner, 2026-12-29: off
 * at first, with the code on). Both are changed only on the TV. They're saved in a file of their own, which no backup or
 * transfer holds ({@link Backup}): neither can open the website.
 */
final class WebAccess {
    static final int DIGITS = 6;
    /** Wrong codes, from all browsers together, before none is taken for a while. */
    static final int TRIES = 5;
    static final long WAIT_MS = 60_000;
    /** Browsers remembered; one more takes the oldest one's place. */
    static final int MOST_BROWSERS = 20;
    static final String FILE = "web";
    private static final String SITE = "site", CODE = "code", BROWSERS = "browsers", COOKIE = "sidestream";

    /** What a request finds: the website, or a page saying it's off or asking for the code. */
    enum Door {OPEN, OFF, LOCKED}

    private final SharedPreferences prefs;
    private final LongSupplier clock;
    private final SecureRandom random = new SecureRandom();
    /** The same while Sidestream runs, so it can be read on the TV and then entered, until asking for one is turned off and on. */
    volatile String code = newCode();
    private int wrong;
    private long wrongAt;

    /** @param clock milliseconds that only go forward (not the time of day, which may be set back) */
    WebAccess(SharedPreferences prefs, LongSupplier clock) {
        this.prefs = prefs;
        this.clock = clock;
    }

    private static WebAccess tv;

    /** This TV's. */
    static synchronized WebAccess get() {
        if (tv == null) tv = new WebAccess(Provider.app.getSharedPreferences(FILE, Context.MODE_PRIVATE), () -> System.nanoTime() / 1_000_000);
        return tv;
    }

    /** What opening it from a menu shows (the QR code's screen), said the same everywhere. */
    static String shows() {
        return get().codeOn() ? "Shows the QR code, the address, and the code to enter" : "Shows the QR code and the address";
    }

    /** The small line of a menu row that leads to the website, while it's off. */
    static final String HOW = "The companion website is off. Turn it on in Settings ▶ Companion website";

    /** This TV's words for something the website can do too: what's said {@code off} leaves the website out, or says how to turn it on. */
    static String words(String on, String off) {
        return get().siteOn() ? on : off;
    }

    boolean siteOn() {
        return prefs.getBoolean(SITE, false);
    }

    void turnSite(boolean on) {
        prefs.edit().putBoolean(SITE, on).apply();
    }

    boolean codeOn() {
        return prefs.getBoolean(CODE, true);
    }

    private String newCode() {
        return String.format(Locale.ROOT, "%0" + DIGITS + "d", random.nextInt(1_000_000));
    }

    /**
     * Either way the browsers are forgotten: when it's turned on again, each has to enter the code anew. It's another
     * one then, so nobody who knew the old one gets back in, and the wrong tries at that one don't count.
     */
    synchronized void turnCode(boolean on) {
        if (on) {
            code = newCode();
            wrong = 0;
        }
        prefs.edit().putBoolean(CODE, on).remove(BROWSERS).apply();
    }

    /** @param cookies the request's Cookie header, or null */
    Door door(String cookies) {
        if (!siteOn()) return Door.OFF;
        return !codeOn() || known(cookies) ? Door.OPEN : Door.LOCKED;
    }

    private boolean known(String cookies) {
        if (cookies == null) return false;
        for (String cookie : cookies.split(";")) {
            String c = cookie.trim();
            if (c.startsWith(COOKIE + "=") && browsers().contains(hash(c.substring(COOKIE.length() + 1)))) return true;
        }
        return false;
    }

    /** Whether there were too many wrong codes just now: even the right one isn't taken. */
    synchronized boolean waiting() {
        if (wrong < TRIES) return false;
        if (clock.getAsLong() - wrongAt < WAIT_MS) return true;
        wrong = 0;
        return false;
    }

    /** @return the cookie that makes the browser a known one; null when the code is wrong, or none is taken now */
    synchronized String enter(String entered) {
        if (waiting()) return null;
        if (!code.equals(entered)) {
            wrong++;
            wrongAt = clock.getAsLong();
            return null;
        }
        wrong = 0;
        byte[] key = new byte[16];
        random.nextBytes(key);
        String browser = hex(key);
        List<String> known = browsers();
        known.add(hash(browser));
        while (known.size() > MOST_BROWSERS) known.remove(0);
        prefs.edit().putString(BROWSERS, new JSONArray(known).toString()).apply();
        // For every path: the page answers under two names. Lax: a link to this page from another TV's still finds it
        // known; what another site may ask for at all is PhoneGuard's to say.
        return COOKIE + "=" + browser + "; Path=/; Max-Age=31536000; HttpOnly; SameSite=Lax";
    }

    /** Answers a browser that sent this code. */
    void unlock(String entered, OutputStream out) throws IOException {
        // The code turned off since the page asked for it: nothing to enter.
        String cookie = codeOn() ? enter(entered.trim()) : null;
        if (cookie != null || !codeOn()) PhoneGuard.send(out, "200 OK", "text/plain", cookie, "ok");
        else if (waiting()) PhoneGuard.send(out, "429 Too Many Requests", "text/plain", "Wait");
        else PhoneGuard.send(out, "403 Forbidden", "text/plain", "Wrong code");
    }

    /** Only a hash of each browser's key is kept. */
    private List<String> browsers() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString(BROWSERS, "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        } catch (JSONException damaged) {
            // none is known: each enters the code again
        }
        return out;
    }

    private static String hash(String key) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every Android has it
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder b = new StringBuilder();
        for (byte x : bytes) b.append(String.format(Locale.ROOT, "%02x", x));
        return b.toString();
    }
}

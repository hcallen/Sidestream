package app.rewind;

import java.lang.ref.SoftReference;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The phone & computer page's words in the TV's menu language. A text the TV shows too comes from the TV's own table
 * ({@link I18n}); the ones only the page says are in assets/i18n-web.tsv (same columns), read when the page asks for
 * one and given back when memory runs short: a TV whose page is never opened never holds them.
 */
final class WebWords {
    private static final String FILE = "i18n-web.tsv";
    private static SoftReference<Map<String, String>> kept = new SoftReference<>(null);
    private static int keptFor = -1;

    private WebWords() {
    }

    private static synchronized Map<String, String> table() {
        int now = I18n.generation();
        Map<String, String> m = keptFor == now ? kept.get() : null;
        if (m == null) {
            m = I18n.load(Provider.app, FILE);
            use(m, now);
        }
        return m;
    }

    /** Nothing read yet, as when Sidestream starts. */
    static synchronized void forget() {
        kept = new SoftReference<>(null);
        keptFor = -1;
    }

    /** The page's own words for one choice of language ({@link I18n#generation}). */
    static synchronized void use(Map<String, String> words, int generation) {
        kept = new SoftReference<>(words);
        keptFor = generation;
    }

    static String t(String en) {
        if (en == null || en.isEmpty() || I18n.english()) return en;
        String r = I18n.t(en);
        return r.equals(en) ? I18n.t(en, table()) : r;
    }

    /** A template with its %s / %d filled in. */
    static String f(String en, Object... args) {
        return I18n.fill(t(en), en, args);
    }

    /**
     * {{NAME}} is one of the page's values. {{h:words}} are words among the page's HTML, {{j:words}} in a script's
     * '…' or "…", {{q:words}} HTML inside a script's "…", {{a:words}} a script's '…' inside an attribute. The words
     * may hold %s, filled in with what follows, as it is: {{h:Open %s.|<b>[[Settings]]</b>}} ([[…]]: words too),
     * {{h:Send to %s|@DEVICE}} (@: one of the values).
     */
    static final Pattern MARK = Pattern.compile("\\{\\{(?:([A-Z_]+)|([hjqa]):((?:(?!\\}\\}).)+))\\}\\}");
    static final Pattern INNER = Pattern.compile("\\[\\[(.+?)\\]\\]");

    /** The marks filled in, in one pass: a value or a name holding {{…}} is never read as a mark. */
    static String fill(String page, Map<String, String> vars) {
        Matcher m = MARK.matcher(page);
        StringBuffer out = new StringBuffer(page.length() + 1024);
        while (m.find()) {
            String val = m.group(1) != null ? vars.get(m.group(1)) : words(m.group(2).charAt(0), m.group(3), vars);
            m.appendReplacement(out, Matcher.quoteReplacement(val == null ? "" : val));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** A piece of the page written in the code, without values of its own. */
    static String fill(String piece) {
        return fill(piece, Collections.emptyMap());
    }

    /** Words for a script's '…' inside an HTML attribute: made safe for the script first, then for the page. */
    static String inAttribute(String said) {
        return J.escHtml(J.escJs(said));
    }

    private static String words(char where, String mark, Map<String, String> vars) {
        String[] parts = mark.split("\\|");
        String said = t(parts[0]);
        switch (where) {
            case 'j': return J.escJs(said);
            case 'q': return J.escJs(J.escHtml(said));
            case 'a': return inAttribute(said);
            default:
        }
        said = J.escHtml(said);
        if (parts.length == 1) return said;
        Object[] args = new Object[parts.length - 1];
        for (int i = 0; i < args.length; i++) {
            String p = parts[i + 1];
            if (p.startsWith("@")) args[i] = J.first(vars.get(p.substring(1)), "");
            else {
                Matcher in = INNER.matcher(p);
                StringBuffer b = new StringBuffer();
                while (in.find()) in.appendReplacement(b, Matcher.quoteReplacement(J.escHtml(t(in.group(1)))));
                args[i] = in.appendTail(b).toString();
            }
        }
        return String.format(Locale.ROOT, said, args);
    }
}

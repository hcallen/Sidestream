package app.rewind;

import android.content.Context;

import java.util.LinkedHashMap;
import java.util.Map;

/** The full texts of Sidestream's license and of those its open-source parts come under (owner, 2026-12-29): in the app, so they read without a connection. */
final class Licenses {
    private static final String FILE = "licenses.txt";

    private Licenses() {
    }

    /** All of them, one after another: what the website's link opens. */
    static String all(Context c) {
        try {
            return new String(I18n.asset(c, FILE), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            Crashes.warn("Licenses: not read", e);
            return "";
        }
    }

    /** Each license's name and its text, in order. */
    static Map<String, String> each(String all) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String part : all.split("(?m)^==== ")) {
            int end = part.indexOf(" ====\n");
            if (end > 0) out.put(part.substring(0, end), part.substring(end + 6).trim());
        }
        return out;
    }
}

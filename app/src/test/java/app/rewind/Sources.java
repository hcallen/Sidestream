package app.rewind;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The app's own files as text, for the few tests that have to read them (every text has a translation,
 * every screen uses the shared pill…). One place, so each test finds the files the same way whether
 * it runs from the project folder or from app/, and always reads them as UTF-8.
 */
final class Sources {
    private Sources() {
    }

    /** A file of the project, wherever the tests are run from. */
    static File under(String path) {
        File f = new File(path);
        return f.exists() ? f : new File("app/" + path);
    }

    /** A file's text, read as UTF-8. */
    static String text(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /** The app's AndroidManifest.xml. */
    static String manifest() throws Exception {
        return text(under("src/main/AndroidManifest.xml"));
    }

    /** One main source file's text: "MultiView" or "MultiView.java". */
    static String main(String name) throws Exception {
        return text(new File(under("src/main/java/app/rewind"), name.endsWith(".java") ? name : name + ".java"));
    }

    /** Every main source file, by name. */
    static List<File> mainFiles() {
        File[] all = under("src/main/java/app/rewind").listFiles((dir, name) -> name.endsWith(".java"));
        if (all == null || all.length == 0) throw new IllegalStateException("Main sources not found");
        Arrays.sort(all);
        return new ArrayList<>(Arrays.asList(all));
    }

    /** All main sources as one text. */
    static String allMain() throws Exception {
        StringBuilder b = new StringBuilder();
        for (File f : mainFiles()) b.append(text(f)).append('\n');
        return b.toString();
    }

    /** The translations table (i18n.tsv) as text. */
    static String i18n() throws Exception {
        return asset("i18n.tsv");
    }

    /** A file that comes with the app, as text. */
    static String asset(String name) throws Exception {
        return text(under("src/main/assets/" + name));
    }

    /** The phone page in English, as the TV sends it, with its values' names ({{K}}) left where each goes. */
    static String page() {
        return WebPage.render(new java.util.HashMap<String, String>() {
            @Override
            public String get(Object name) {
                return "{{" + name + "}}";
            }
        });
    }

    /** How many times `what` occurs in `text` (overlapping ones included). */
    static int count(String text, String what) {
        int n = 0;
        for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + 1)) n++;
        return n;
    }

    /** A method's text from its first line to the next method or field at the same depth: what "inside this method" means in a test. */
    static String method(String source, String firstLine) {
        int from = source.indexOf(firstLine);
        if (from < 0) throw new IllegalArgumentException("Not found: " + firstLine);
        int end = source.indexOf("\n    }\n", from);
        if (end < 0) throw new IllegalArgumentException("No end for: " + firstLine);
        return source.substring(from, end);
    }
}

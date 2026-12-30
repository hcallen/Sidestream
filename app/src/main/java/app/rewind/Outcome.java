package app.rewind;

/**
 * What a longer job (an import, a transfer between TVs) says when it ends, already in the TV's
 * language, and whether it changed anything. Callers check {@link #ok} rather than the words.
 */
final class Outcome {
    final String text;
    final boolean ok;
    /** For a pop-up that has the whole summary beside it ({@link #parts}): the counts only. The same as {@link #text} without parts. */
    final String brief;
    /** The summary as rows, for a page to lay out (an import: imported, already followed, skipped, not found); empty: only {@link #text}. */
    final java.util.List<Part> parts;

    /** One row: what it counts, a line under that saying why (null: none), how many, and their names (may be empty). */
    static final class Part {
        final String label, note;
        final int count;
        final java.util.List<String> names;

        Part(String label, String note, int count, java.util.List<String> names) {
            this.label = label;
            this.note = note;
            this.count = count;
            this.names = names;
        }
    }

    private Outcome(String text, boolean ok) {
        this(text, ok, text, java.util.Collections.emptyList());
    }

    private Outcome(String text, boolean ok, String brief, java.util.List<Part> parts) {
        this.text = text;
        this.ok = ok;
        this.brief = brief;
        this.parts = parts;
    }

    /** The same result with its summary as rows, and the short words for a pop-up beside them. */
    Outcome summed(String brief, java.util.List<Part> parts) {
        return new Outcome(text, ok, brief, parts);
    }

    /** For the phone & computer page: {"ok", "text", "brief", "parts": [{"label", "note", "count", "names"}]}. */
    String json() {
        try {
            org.json.JSONArray rows = new org.json.JSONArray();
            for (Part p : parts) {
                rows.put(new org.json.JSONObject().put("label", p.label).put("note", p.note == null ? "" : p.note)
                        .put("count", p.count).put("names", new org.json.JSONArray(p.names)));
            }
            return new org.json.JSONObject().put("ok", ok).put("text", text).put("brief", brief).put("parts", rows).toString();
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static Outcome done(String text) {
        return new Outcome(text, true);
    }

    static Outcome failed(String text) {
        return new Outcome(text, false);
    }

    /** The same result with a sentence added after it ("Not found on Twitch: …"). */
    Outcome plus(String more) {
        return more == null || more.isEmpty() ? this : new Outcome(text + " " + more, ok);
    }

    /** The same result with this said first, for something that would be missed at the end; its rows stay. */
    Outcome noting(String first) {
        return first.isEmpty() ? this : new Outcome(first + " " + text, ok, first + " " + brief, parts);
    }

    @Override
    public String toString() {
        return text;
    }
}

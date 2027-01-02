package app.rewind;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The look Stream health and Chat stats share: a title with a note, then rows with the labels in a muted column
 * as wide as the widest label and the values beside them. Fill it with {@link #begin}, the items, then {@link #end};
 * views are only rebuilt when the rows themselves change, otherwise only their texts are updated.
 */
final class InfoPanel {
    interface Pictures {
        void load(ImageView iv, String url);
    }

    static final int MUTED = 0xFF9AA6B2;
    private static final int TITLE = 0, SECTION = 1, LINE = 2, ROW = 3;
    /** A row's pictures (a value's icons and the picture before it) are this many text lines tall; its emoji match them. */
    static final float PIC_LINES = 1.25f;
    private static final char ICON = '\u0001', ICON_END = '\u0002';
    private int picPx;

    /** An icon in a row's value: a picture's address (one already loaded), a drawn badge's, or an emoji, drawn as tall as the row's pictures. */
    /** Before an icon's address: drawn round (a profile picture). */
    static final String ROUND = "round:";

    static String icon(String pictureOrEmoji) {
        return ICON + pictureOrEmoji + ICON_END;
    }

    /** A value's pieces in order: {@code {"text", …}} and {@code {"icon", picture address or emoji}}. */
    static List<String[]> pieces(String value) {
        List<String[]> out = new ArrayList<>();
        int at = 0;
        while (at < value.length()) {
            int open = value.indexOf(ICON, at), close = open < 0 ? -1 : value.indexOf(ICON_END, open);
            if (open < 0 || close < 0) {
                out.add(new String[]{"text", value.substring(at)});
                break;
            }
            if (open > at) out.add(new String[]{"text", value.substring(at, open)});
            out.add(new String[]{"icon", value.substring(open + 1, close)});
            at = close + 1;
        }
        return out;
    }

    /** A value's text without its icons (trimmed where they were taken out: "" when it was only icons). */
    static String plain(String value) {
        if (value.indexOf(ICON) < 0) return value;
        StringBuilder b = new StringBuilder();
        for (String[] p : pieces(value)) if (p[0].equals("text")) b.append(p[1]);
        return b.toString().trim();
    }

    private static final java.util.regex.Pattern PARTS = java.util.regex.Pattern.compile("\\s+·\\s+");

    /**
     * A value too wide for {@code max} broken into lines between its parts ("a · b · c" → "a · b\nc"), the dot left
     * out where a line ends, each line as full as it goes. {@code width}: how wide a piece shows. A value that fits stays one line.
     */
    static String fitLines(String value, java.util.function.ToIntFunction<String> width, int max) {
        if (max <= 0 || value.indexOf('\n') >= 0 || width.applyAsInt(value) <= max) return value;
        java.util.regex.Matcher m = PARTS.matcher(value);
        if (!m.find()) return value;
        String sep = m.group();
        String[] parts = PARTS.split(value);
        StringBuilder out = new StringBuilder(parts[0]);
        String line = parts[0];
        for (int i = 1; i < parts.length; i++) {
            String longer = line + sep + parts[i];
            if (width.applyAsInt(longer) <= max) {
                out.append(sep).append(parts[i]);
                line = longer;
            } else {
                out.append('\n').append(parts[i]);
                line = parts[i];
            }
        }
        return out.toString();
    }

    /** How wide a value shows in {@code paint}, measured as it's drawn: its pictures at their own widths, its emoji enlarged. */
    private int shownWidth(Context c, String value, android.text.TextPaint paint) {
        return (int) Math.ceil(android.text.Layout.getDesiredWidth(styled(c, value), paint));
    }

    /** Pictures sit centred on the text beside them (the Cheer gem's triangle too), where Android can (10 and up). */
    static final int PIC_ALIGN = android.os.Build.VERSION.SDK_INT >= 29 ? ImageSpan.ALIGN_CENTER : ImageSpan.ALIGN_BOTTOM;

    /** A value as shown: its pictures {@link #picPx} tall, its emoji scaled to the same height. */
    private CharSequence styled(Context c, String value) {
        if (value.indexOf(ICON) < 0) return value;
        SpannableStringBuilder b = new SpannableStringBuilder();
        for (String[] p : pieces(value)) {
            int from = b.length();
            if (!p[0].equals("icon")) {
                b.append(p[1]);
                continue;
            }
            boolean round = p[1].startsWith(ROUND);
            String url = round ? p[1].substring(ROUND.length()) : p[1];
            Emotes.Pic pic = Emotes.cached(url); // a picture, or a badge chat draws
            Drawable d = pic == null ? null : round && pic.still != null ? Emotes.round(c, pic.still, picPx)
                    : pic.moving == null ? new BitmapDrawable(c.getResources(), pic.still) : moving(url, pic);
            if (d != null) {
                d.setBounds(0, 0, round ? picPx : Math.max(1, Math.round(picPx * (pic.w / (float) pic.h))), picPx);
                b.append("\uFFFC");
                b.setSpan(new ImageSpan(d, PIC_ALIGN), from, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (p[1].indexOf(':') < 0) { // an emoji
                b.append(p[1]);
                b.setSpan(new RelativeSizeSpan(PIC_LINES), from, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else { // a picture still loading shows nothing yet
                loading = true;
                missing.add(url);
            }
        }
        return b;
    }

    /** A picture a value shows was still loading when it was styled: its row is filled again next time, to show it. */
    private boolean loading;
    /** Those pictures: a panel whose rows say the same is filled again only once one of them is here. */
    private final java.util.Set<String> missing = new java.util.HashSet<>();

    /** Every picture an item shows in its text (a profile picture's without its {@link #ROUND} mark). */
    static java.util.Set<String> pictures(String[] it) {
        int type = Integer.parseInt(it[0]);
        String text = type == LINE ? it[1] : type == ROW ? it[2] : ""; // only these show pictures in their text
        if (text.indexOf(ICON) < 0) return java.util.Collections.emptySet();
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String[] p : pieces(text))
            if (p[0].equals("icon")) out.add(p[1].startsWith(ROUND) ? p[1].substring(ROUND.length()) : p[1]);
        return out;
    }

    /**
     * The pictures each row shows, kept per row ({@code rows}): only the rows filled again ({@code refilled}, by index)
     * are read anew, the others show what they did. What every row shows together; {@code rows} is made as long as {@code items}.
     */
    static java.util.Set<String> pictures(List<java.util.Set<String>> rows, List<String[]> items, java.util.BitSet refilled) {
        while (rows.size() > items.size()) rows.remove(rows.size() - 1);
        while (rows.size() < items.size()) rows.add(java.util.Collections.emptySet());
        java.util.Set<String> all = new java.util.HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            if (refilled.get(i)) rows.set(i, pictures(items.get(i)));
            all.addAll(rows.get(i));
        }
        return all;
    }

    /**
     * Whether a row is filled again: every one is after new rows, another text size or width ({@code all}); otherwise
     * only one that isn't what it showed ({@code was}), or one whose picture was still loading.
     */
    static boolean refill(boolean all, String[] was, String[] now, boolean loading) {
        return all || loading || was == null || !Arrays.equals(was, now);
    }

    /** This panel's own copies of moving pictures (chat's are shared at emote size), kept so each keeps playing between refreshes. */
    private final Map<String, Drawable> moving = new HashMap<>();

    /** Drops what's kept under keys no longer in use, and gives back what was dropped (to stop it). */
    static <V> List<V> dropUnused(Map<String, V> kept, java.util.Set<String> used) {
        List<V> gone = new ArrayList<>();
        for (java.util.Iterator<Map.Entry<String, V>> it = kept.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, V> e = it.next();
            if (used.contains(e.getKey())) continue;
            gone.add(e.getValue());
            it.remove();
        }
        return gone;
    }

    private Drawable moving(String url, Emotes.Pic pic) {
        Drawable d = moving.get(url);
        // Played by the screen's own thread. Wrapped: drawn bare, an animated picture skips the span's centring and
        // sits low (seen on the Fire TV); in a plain wrapper it's placed like a still one.
        if (d == null && (d = Emotes.ownCopy(url, pic)) != null) moving.put(url, d = new android.graphics.drawable.InsetDrawable(d, 0));
        return d;
    }

    final LinearLayout box;
    private final Pictures pictures;
    /**
     * The width it may take (px): the stream's view (the whole screen or one multi-view pane) beside any chat in it.
     * It's only as wide as its rows need, and grows up to this before a row would wrap.
     */
    private final java.util.function.IntSupplier room;
    private int labelPx;
    private boolean builtCompact;
    /** {type, text, value, picture url, note colour} */
    private List<String[]> items = new ArrayList<>(), shownItems = new ArrayList<>();
    private float builtSp;
    /** The width the rows were last filled for (px); and the rows with a picture that was still loading then. */
    private int filledWidth = -1;
    private final java.util.Set<Integer> loadingRows = new java.util.HashSet<>();
    /** The pictures each row showed when last filled ({@link #pictures(List, List, java.util.BitSet)}). */
    private final List<java.util.Set<String>> rowPictures = new ArrayList<>();

    InfoPanel(LinearLayout box, Pictures pictures, java.util.function.IntSupplier room) {
        this.box = box;
        this.pictures = pictures;
        this.room = room;
    }

    /** How wide it may grow (px): its room, or before that's known, most of the screen. */
    private int widest() {
        int r = room == null ? 0 : room.getAsInt();
        return r > 0 ? r : box.getResources().getDisplayMetrics().widthPixels * 9 / 10;
    }

    void begin() {
        items = new ArrayList<>();
    }

    /** What was added since {@link #begin}: {type, text, value, picture url, note colour} (for saving it). */
    List<String[]> items() {
        return items;
    }

    static boolean isRow(String[] it) {
        return Integer.parseInt(it[0]) == ROW;
    }

    static boolean isSection(String[] it) {
        return Integer.parseInt(it[0]) == SECTION;
    }

    static boolean isTitle(String[] it) {
        return Integer.parseInt(it[0]) == TITLE;
    }

    /** The title, with a note after it (in {@code noteColor}, or muted when 0). */
    void title(String text, String note, int noteColor) {
        items.add(new String[]{String.valueOf(TITLE), text, note == null ? "" : note, "", String.valueOf(noteColor)});
    }

    void section(String text, String note) {
        items.add(new String[]{String.valueOf(SECTION), text, note == null ? "" : note, "", "0"});
    }

    void line(String text) {
        items.add(new String[]{String.valueOf(LINE), text, "", "", "0"});
    }

    /** A row: {@code label} is translated; an empty value leaves the row out. */
    void row(String label, String value, String picture) {
        if (value != null && !value.isEmpty())
            items.add(new String[]{String.valueOf(ROW), I18n.t(label), value, picture == null ? "" : picture, "0"});
    }

    void row(String label, String value) {
        row(label, value, "");
    }

    /** Shows what was added since {@link #begin}; {@code small}: a multi-view pane. */
    void end(boolean small) {
        end(small, false);
    }

    void end(boolean small, boolean compact) {
        float sp = compact ? (small ? 9.5f : 11) : (small ? 10 : 12);
        int width = widest();
        boolean arrived = missing.removeIf(url -> Emotes.cached(url) != null);
        if (same(items, shownItems) && builtSp == sp && width == filledWidth && !arrived) return;
        boolean layoutSame = items.size() == shownItems.size();
        for (int i = 0; layoutSame && i < items.size(); i++) {
            String[] a = items.get(i), b = shownItems.get(i);
            layoutSame = a[0].equals(b[0]) && a[1].equals(b[1]) && a[3].isEmpty() == b[3].isEmpty();
        }
        List<String[]> was = shownItems;
        shownItems = items;
        boolean all = !layoutSame || sp != builtSp;
        if (all) build(sp, compact); // new rows, or the pane changed size
        builtSp = sp;
        all |= width != filledWidth; // a multi-view pane can change size without new rows
        filledWidth = width;
        if (all) {
            loadingRows.clear();
            missing.clear();
        }
        // Only the rows that changed are filled again (each is measured and styled anew): most refreshes change one or two.
        java.util.BitSet refilled = new java.util.BitSet(items.size());
        for (int i = 0; i < items.size(); i++) {
            if (!refill(all, i < was.size() ? was.get(i) : null, items.get(i), loadingRows.contains(i))) continue;
            loading = false;
            fill(box.getChildAt(i), items.get(i), width);
            refilled.set(i);
            if (loading) loadingRows.add(i);
            else loadingRows.remove(i);
        }
        if (refilled.isEmpty()) return; // every row shows what it did: the same pictures
        // A picture no row shows any more (the top emotes change as chat goes) stops playing and is freed.
        for (Drawable d : dropUnused(moving, pictures(rowPictures, items, refilled))) {
            Drawable in = d instanceof android.graphics.drawable.InsetDrawable ? ((android.graphics.drawable.InsetDrawable) d).getDrawable() : d;
            if (in instanceof android.graphics.drawable.Animatable) ((android.graphics.drawable.Animatable) in).stop();
        }
    }

    private static boolean same(List<String[]> x, List<String[]> y) {
        if (x.size() != y.size()) return false;
        for (int i = 0; i < x.size(); i++) if (!Arrays.equals(x.get(i), y.get(i))) return false;
        return true;
    }

    private void build(float sp, boolean compact) {
        box.removeAllViews();
        Context c = box.getContext();
        Paint paint = new Paint();
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, c.getResources().getDisplayMetrics()));
        float labelW = 0;
        for (String[] it : items) if (Integer.parseInt(it[0]) == ROW) labelW = Math.max(labelW, paint.measureText(it[1]));
        labelPx = Math.round(labelW) + Ui.dp(c, 14);
        builtCompact = compact;
        int gap = Ui.dp(c, compact ? 1 : 2);
        picPx = Math.round(paint.getFontSpacing() * PIC_LINES);
        for (String[] it : items) {
            int type = Integer.parseInt(it[0]);
            if (type != ROW) {
                TextView t = Ui.text(c, "", sp, Ui.TEXT, false);
                if (compact) t.setIncludeFontPadding(false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.topMargin = type == SECTION ? Ui.dp(c, 10) : type == LINE ? gap : 0;
                lp.bottomMargin = type == TITLE ? Ui.dp(c, 4) : 0;
                box.addView(t, lp);
                continue;
            }
            LinearLayout r = new LinearLayout(c);
            r.setOrientation(LinearLayout.HORIZONTAL);
            TextView label = Ui.text(c, "", sp, MUTED, false);
            if (compact) label.setIncludeFontPadding(false);
            r.addView(label, new LinearLayout.LayoutParams(labelPx, -2));
            if (!it[3].isEmpty()) {
                ImageView pic = new ImageView(c);
                pic.setScaleType(ImageView.ScaleType.FIT_CENTER);
                int h = picPx;
                pic.setAdjustViewBounds(true); // a wide emote keeps its shape
                pic.setMaxWidth(h * 3);
                pic.setMaxHeight(h);
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, h);
                plp.rightMargin = Ui.dp(c, 6);
                plp.gravity = Gravity.CENTER_VERTICAL;
                r.addView(pic, plp);
            }
            TextView value = Ui.text(c, "", sp, Ui.TEXT, false);
            if (compact) value.setIncludeFontPadding(false);
            r.addView(value, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = gap;
            box.addView(r, lp);
        }
    }

    private void fill(View v, String[] it, int width) {
        int type = Integer.parseInt(it[0]);
        if (type != ROW) {
            ((TextView) v).setMaxWidth(width);
            // a line may hold a picture (the streamer's, under a panel's title)
            android.text.SpannableStringBuilder s = new android.text.SpannableStringBuilder(type == LINE ? styled(v.getContext(), it[1]) : it[1]);
            if (!it[2].isEmpty()) s.append("   ").append(it[2]);
            int n = it[1].length();
            if (type == TITLE || type == SECTION) s.setSpan(new StyleSpan(Typeface.BOLD), 0, n, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (type == LINE) s.setSpan(new ForegroundColorSpan(MUTED), 0, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (!it[2].isEmpty()) {
                int color = Integer.parseInt(it[4]);
                s.setSpan(new ForegroundColorSpan(color != 0 ? color : MUTED), n, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            ((TextView) v).setText(s);
            return;
        }
        LinearLayout r = (LinearLayout) v;
        int label = builtCompact ? Math.min(labelPx, width * 2 / 5) : labelPx;
        r.getChildAt(0).getLayoutParams().width = label;
        int value = Math.max(1, width - label - (r.getChildCount() == 3 ? picPx * 3 + Ui.dp(r.getContext(), 6) : 0));
        TextView shown = (TextView) r.getChildAt(r.getChildCount() - 1);
        shown.setMaxWidth(value);
        ((TextView) r.getChildAt(0)).setText(it[1]);
        // Too long for one line: broken between its parts, not mid-way with a dot left at a line's end.
        android.text.TextPaint paint = shown.getPaint();
        Context c = r.getContext();
        shown.setText(styled(c, fitLines(it[2], v1 -> shownWidth(c, v1, paint), value - Ui.dp(c, 4))));
        if (r.getChildCount() == 3 && pictures != null) pictures.load((ImageView) r.getChildAt(1), it[3]);
    }
}

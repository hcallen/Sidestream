package app.rewind;

import android.app.Activity;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.List;

/**
 * What Groups and the Guide are made of: a title with a count, a strip of pills and a list of channels, and beside
 * them the highlighted one's picture, details and keys.
 */
final class ChannelPage {
    private final Activity a;
    private final ImageLoader images;
    final LinearLayout root, bar;
    final ListView list;
    final TextView count, empty;
    private final LinearLayout infoBox, infoLogo, hints;
    private final ImageView infoPicture;
    private final TextView said, infoInitial, infoName, infoLine, infoTitle, infoFoot;
    private Channel infoShown;
    private String hintsSig = "";

    ChannelPage(Activity a, String title, String emptyText, ImageLoader images) {
        this.a = a;
        this.images = images;
        LinearLayout page = column();
        int pad = Ui.dp(a, 22);
        page.setPadding(pad, pad, 0, 0);
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.title(a, title), new LinearLayout.LayoutParams(0, -2, 1));
        count = Ui.text(a, "", 14, Ui.MUTED, true);
        head.addView(count);
        page.addView(head);
        HorizontalScrollView strip = new HorizontalScrollView(a);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setFocusable(false);
        strip.setClipToPadding(false);
        bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 16));
        strip.addView(bar);
        page.addView(strip);
        empty = Ui.text(a, emptyText, 15, Ui.MUTED, false);
        empty.setPadding(0, Ui.dp(a, 16), 0, 0);
        empty.setVisibility(View.GONE);
        page.addView(empty);
        list = new ListView(a);
        list.setDivider(new android.graphics.drawable.ColorDrawable(0));
        list.setDividerHeight(Ui.dp(a, 6));
        list.setSelector(Ui.rowBg(a));
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, Ui.dp(a, 24));
        FrameLayout over = new FrameLayout(a);
        over.addView(list, new FrameLayout.LayoutParams(-1, -1));
        said = Ui.rawText(a, "", 24, Ui.INK, true); // the colours of Home's notes: nothing else in the list is filled green
        said.setGravity(Gravity.CENTER);
        said.setPadding(Ui.dp(a, 28), Ui.dp(a, 16), Ui.dp(a, 28), Ui.dp(a, 16));
        said.setBackground(Ui.rounded(Ui.ACCENT, Ui.dp(a, 14)));
        said.setVisibility(View.GONE);
        over.addView(said, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        page.addView(over, new LinearLayout.LayoutParams(-1, 0, 1));
        root = new LinearLayout(a);
        root.addView(page, new LinearLayout.LayoutParams(0, -1, 1.3f));

        LinearLayout panel = column();
        panel.setPadding(0, Ui.dp(a, 30), Ui.dp(a, 36), Ui.dp(a, 24));
        infoBox = column();
        FrameLayout frame = new FrameLayout(a) {
            @Override protected void onMeasure(int w, int h) {
                int width = MeasureSpec.getSize(w);
                int height = width * 9 / 16; // a 16:9 picture, whatever the panel's width
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            }
        };
        frame.setBackground(Ui.rounded(Ui.CARD, Ui.dp(a, 12)));
        frame.setClipToOutline(true);
        // The channel's initial shows behind the picture, so a channel without one isn't an empty box.
        infoInitial = Ui.initial(a, "", 72);
        frame.addView(infoInitial, new FrameLayout.LayoutParams(-1, -1));
        infoPicture = new ImageView(a);
        infoPicture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(infoPicture, new FrameLayout.LayoutParams(-1, -1));
        infoBox.addView(frame, new LinearLayout.LayoutParams(-1, -2));
        infoName = Ui.rawText(a, "", 22, Ui.TEXT, true);
        infoName.setSingleLine(true);
        infoName.setEllipsize(TextUtils.TruncateAt.END);
        infoLogo = new LinearLayout(a);
        LinearLayout named = beside(infoLogo, infoName);
        named.setPadding(0, Ui.dp(a, 16), 0, Ui.dp(a, 4));
        infoBox.addView(named);
        infoLine = Ui.rawText(a, "", 15, Ui.MUTED, false);
        infoLine.setSingleLine(true);
        infoLine.setEllipsize(TextUtils.TruncateAt.END);
        infoBox.addView(infoLine);
        infoTitle = Ui.rawText(a, "", 14, Ui.MUTED, false);
        infoTitle.setMaxLines(2);
        infoTitle.setEllipsize(TextUtils.TruncateAt.END);
        infoTitle.setPadding(0, Ui.dp(a, 4), 0, 0);
        infoBox.addView(infoTitle);
        infoFoot = Ui.rawText(a, "", 14, Ui.MUTED, false);
        infoFoot.setPadding(0, Ui.dp(a, 4), 0, 0);
        infoBox.addView(infoFoot);
        infoBox.setVisibility(View.GONE);
        panel.addView(infoBox);
        hints = column();
        hints.setPadding(0, Ui.dp(a, 22), 0, 0);
        panel.addView(hints);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, -1, 1f);
        ilp.leftMargin = Ui.dp(a, 32);
        root.addView(panel, ilp);
    }

    private static final long SAID_MS = 1200;
    private final Runnable unsay = this::unsay;

    /** A pop-up in the middle of the list, up for a moment after the last thing said. */
    void say(String text) {
        Ui.setText(said, text);
        if (said.getVisibility() != View.VISIBLE) said.setVisibility(View.VISIBLE);
        App.MAIN.removeCallbacks(unsay);
        App.MAIN.postDelayed(unsay, SAID_MS);
    }

    /** Takes the pop-up down now (the screen is left). */
    void unsay() {
        App.MAIN.removeCallbacks(unsay);
        if (said.getVisibility() != View.GONE) said.setVisibility(View.GONE);
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** A channel's name with its service's logo to the left ({@link #logo}). */
    private LinearLayout beside(LinearLayout logo, TextView name) {
        LinearLayout l = new LinearLayout(a);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.addView(logo);
        name.setPadding(Ui.dp(a, 8), 0, 0, 0);
        l.addView(name);
        return l;
    }

    private void logo(LinearLayout at, Service s, int dp) {
        at.removeAllViews();
        at.addView(Ui.serviceIcon(a, s), new LinearLayout.LayoutParams(Ui.dp(a, dp), Ui.dp(a, dp)));
    }

    /** The highlighted channel's picture and details ({@code color}: the line's); nothing is redrawn while they stay the same. */
    void info(Channel c, String picture, String line, int color, String title, String foot) {
        if (infoBox.getVisibility() != View.VISIBLE) infoBox.setVisibility(View.VISIBLE);
        if (!sameFace(infoShown, c) || !ImageLoader.belongs(infoPicture.getTag(), picture)) {
            infoPicture.setImageDrawable(null);
            images.load(picture, infoPicture, Ui.dp(a, 480));
        }
        if (infoShown == null || infoShown.service != c.service) logo(infoLogo, c.service, 22);
        infoShown = c;
        Ui.setText(infoInitial, Ui.initialOf(c.name));
        Ui.setText(infoName, c.name);
        Ui.setText(infoLine, line);
        color(infoLine, color);
        textOrGone(infoTitle, title);
        textOrGone(infoFoot, foot);
    }

    void noInfo() {
        if (infoBox.getVisibility() != View.GONE) infoBox.setVisibility(View.GONE);
        infoShown = null;
    }

    /** The message where the list would be; null: the list. */
    void empty(String message) {
        if (message != null) Ui.setText(empty, message);
        View show = message != null ? empty : list, hide = message != null ? list : empty;
        if (show.getVisibility() != View.VISIBLE) show.setVisibility(View.VISIBLE);
        if (hide.hasFocus()) show.requestFocus(); // before it goes: Android would give the highlight to the menu
        if (hide.getVisibility() != View.GONE) hide.setVisibility(View.GONE);
    }

    private static void textOrGone(TextView t, String s) {
        Ui.setText(t, s);
        int visible = s.isEmpty() ? View.GONE : View.VISIBLE;
        if (t.getVisibility() != visible) t.setVisibility(visible);
    }

    /** Set only when it changes. */
    private static void color(TextView t, int color) {
        if (t.getCurrentTextColor() != color) t.setTextColor(color);
    }

    /** The keys, one per line; built again only when they change. */
    void hints(List<String> lines) {
        String sig = String.join("\n", lines);
        if (sig.equals(hintsSig)) return;
        hintsSig = sig;
        hints.removeAllViews();
        for (String line : lines) {
            TextView t = Ui.keys(a, line, 15, Ui.MUTED, false);
            t.setPadding(0, Ui.dp(a, 5), 0, Ui.dp(a, 5));
            hints.addView(t);
        }
    }

    /**
     * Highlights row {@code to} at the highlighted row's place on screen, moved {@code rows} rows (setSelection alone
     * scrolls the highlighted row to the top on a TV).
     */
    void selectInPlace(int to, int rows) {
        View v = list.getSelectedView();
        if (to < 0) return;
        if (v == null) {
            list.setSelection(to);
            return;
        }
        list.setSelectionFromTop(to, rowTop(v.getTop(), rows, v.getHeight() + list.getDividerHeight(),
                list.getPaddingTop(), lowest(v)));
    }

    /** How far down a row as high as this one can be and still be whole. */
    int lowest(View row) {
        return list.getHeight() - list.getPaddingBottom() - row.getHeight();
    }

    /** Where a row moved {@code rows} rows from {@code top} goes, kept between {@code min} and {@code max}. */
    static int rowTop(int top, int rows, int rowStep, int min, int max) {
        return Math.max(min, Math.min(top + rows * rowStep, Math.max(min, max)));
    }

    /** One row: its number or time, the avatar, the service and the name, and its live state and what it's doing. */
    final class Row extends LinearLayout {
        private final TextView lead, name, meta;
        private final LinearLayout logo, dot;
        private Channel bound;
        private boolean boundLive;

        Row(int leadDp) {
            super(a);
            setGravity(Gravity.CENTER_VERTICAL);
            int pad = Ui.dp(a, 10);
            setPadding(pad, pad, Ui.dp(a, 16), pad);
            lead = Ui.rawText(a, "", 16, Ui.MUTED, false);
            lead.setGravity(Gravity.CENTER);
            lead.setSingleLine(true);
            addView(lead, new LinearLayout.LayoutParams(Ui.dp(a, leadDp), -2));
            LinearLayout labels = column();
            labels.setPadding(Ui.dp(a, 14), 0, 0, 0);
            name = Ui.rawText(a, "", 17, Ui.TEXT, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            logo = new LinearLayout(a);
            labels.addView(beside(logo, name));
            LinearLayout line = new LinearLayout(a);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, Ui.dp(a, 4), 0, 0);
            dot = new LinearLayout(a);
            line.addView(dot);
            meta = Ui.rawText(a, "", 13, Ui.MUTED, false);
            meta.setSingleLine(true);
            meta.setEllipsize(TextUtils.TruncateAt.END);
            line.addView(meta);
            labels.addView(line);
            addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        }

        void bind(Channel c, String leadText, String nameText, String metaText, boolean live, int color) {
            Ui.setText(lead, leadText);
            Ui.setText(name, nameText);
            Ui.setText(meta, metaText);
            color(meta, color);
            if (sameFace(bound, c) && boundLive == live) return;
            if (bound == null || bound.service != c.service) logo(logo, c.service, 18);
            if (bound == null || boundLive != live) { // its ring and the dot beside the line: built for that
                if (bound != null) removeViewAt(1);
                addView(Ui.avatarView(a, images, c.name, c.avatar, AVATAR_DP, live), 1);
                dot.removeAllViews();
                if (live) {
                    ImageView liveDot = Ui.liveIcon(a);
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(a, 14), Ui.dp(a, 14));
                    dlp.rightMargin = Ui.dp(a, 8);
                    dot.addView(liveDot, dlp);
                }
            } else face((ViewGroup) getChildAt(1), c.name, c.avatar); // another channel scrolled in: the same view shows it
            bound = c;
            boundLive = live;
        }

        /**
         * Shows another channel in an avatar Ui.avatarView made (its initial under its picture): the picture is asked
         * for only when it's another one, so scrolling back and forth doesn't load or redraw it again.
         */
        private void face(ViewGroup avatar, String name, String picture) {
            Ui.setText((TextView) avatar.getChildAt(0), Ui.initialOf(name));
            ImageView iv = (ImageView) avatar.getChildAt(1);
            if (avatarChanged(iv.getTag(), picture)) images.load(picture, iv, Ui.dp(a, AVATAR_DP)); // the old one goes meanwhile
        }
    }

    private static final int AVATAR_DP = 48;

    /** Whether an avatar showing the picture loaded as {@code tag} (ImageLoader's) must load {@code picture} instead. */
    static boolean avatarChanged(Object tag, String picture) {
        if (picture == null || picture.isEmpty()) return tag instanceof String && !((String) tag).startsWith("@"); // a picture to take away
        return !ImageLoader.belongs(tag, picture);
    }

    /** Whether two channels' pictures and icons are the same, so a row keeps the ones it has. */
    static boolean sameFace(Channel a, Channel b) {
        return a == b || a != null && b != null && a.service == b.service && a.avatar.equals(b.avatar) && a.name.equals(b.name);
    }
}

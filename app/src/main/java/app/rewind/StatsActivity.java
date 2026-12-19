package app.rewind;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** How much you've watched: totals, streaks, the last two weeks, services, channels, categories, hours. */
public class StatsActivity extends Activity {
    private LinearLayout col;
    private SideBar side;
    private String shownDay;
    private long watched, bytes;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Provider.init(this);
        Ui.fullScreenBg(this);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 48), Ui.dp(this, 24), Ui.dp(this, 48), Ui.dp(this, 40));
        side = SideBar.secondary(this, this::build);
        side.readingPage(col);
        build();
    }

    private void build() {
        Stats.sampleData();
        String today = Stats.day(System.currentTimeMillis());
        if (today.equals(shownDay) && watched == Stats.get("total") && bytes == Stats.get("net:total")) return;
        col.removeAllViews();
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.title(this, "Your stats"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        col.addView(head); // resetting is in Settings → History & storage
        // The same pieces, in the same order, as the Stats tab of the phone & computer page.
        boolean first = true;
        for (Stats.Block k : Stats.blocks()) {
            switch (k.kind) {
                case Stats.Block.HEADING:
                    heading(k.text);
                    break;
                case Stats.Block.TILES:
                    LinearLayout tiles = new LinearLayout(this);
                    if (first) tiles.setPadding(0, Ui.dp(this, 14), 0, 0);
                    for (String[] t : k.tiles) tile(tiles, t[0], t[1], t[2]);
                    addTiles(tiles);
                    break;
                case Stats.Block.COLUMNS:
                    columns(k.stacks, k.labels);
                    break;
                case Stats.Block.BAR:
                    bar(k);
                    break;
                default:
                    col.addView(Ui.text(this, k.text, k.alone ? 15 : 14, Ui.MUTED, false));
            }
            first = false;
        }
        shownDay = today;
        watched = Stats.get("total");
        bytes = Stats.get("net:total");
    }

    private void heading(String t) {
        TextView h = Ui.text(this, t, 20, Ui.TEXT, true);
        h.setPadding(0, Ui.dp(this, 24), 0, Ui.dp(this, 8));
        col.addView(h);
    }

    /** Tiles per row everywhere, so every tile is the same width. */
    private static final int TILES_PER_ROW = 5;

    /** A tile; every tile keeps room for a second line, so all are the same height. */
    private void tile(LinearLayout row, String label, String value, String sub) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setBackground(Ui.rounded(Ui.CARD, Ui.dp(this, 10)));
        t.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        t.addView(Ui.text(this, label, 13, Ui.MUTED, false));
        t.addView(Ui.text(this, value, 19, Ui.TEXT, true));
        TextView s = Ui.rawText(this, sub == null ? " " : sub, 12, Ui.MUTED, false);
        if (sub == null) s.setVisibility(View.INVISIBLE);
        t.addView(s);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1); // tiles in a row are as tall as the tallest
        lp.setMargins(0, 0, Ui.dp(this, 10), Ui.dp(this, 8));
        row.addView(t, lp);
    }

    /** Adds the row, with empty slots after its tiles so they're as wide as in a full row. */
    private void addTiles(LinearLayout row) {
        // One empty slot per missing tile, spaced exactly like a tile, so the columns line up row to row.
        for (int i = row.getChildCount(); i < TILES_PER_ROW; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(0, 0, Ui.dp(this, 10), Ui.dp(this, 8));
            row.addView(new View(this), lp);
        }
        col.addView(row);
    }

    /** A labelled horizontal bar (not focusable: the page scrolls past it). */
    private void bar(Stats.Block k) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        LinearLayout who = new LinearLayout(this);
        who.setGravity(Gravity.CENTER_VERTICAL);
        if (k.service != null) who.addView(Ui.serviceIcon(this, k.service));
        TextView name = Ui.text(this, k.text, 15, Ui.TEXT, false);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (k.service != null) name.setPadding(Ui.dp(this, 8), 0, 0, 0);
        who.addView(name);
        row.addView(who, new LinearLayout.LayoutParams(Ui.dp(this, 220), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout track = new LinearLayout(this);
        View fill = new View(this);
        fill.setBackground(Ui.rounded(k.color, Ui.dp(this, 4)));
        float frac = k.max > 0 && k.value > 0 ? Math.max(0.01f, k.value / (float) k.max) : 0;
        track.addView(fill, new LinearLayout.LayoutParams(0, Ui.dp(this, 14), frac));
        track.addView(new View(this), new LinearLayout.LayoutParams(0, Ui.dp(this, 14), 1 - frac));
        row.addView(track, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView v = Ui.rawText(this, k.shown, 14, Ui.MUTED, false);
        v.setGravity(Gravity.END);
        row.addView(v, new LinearLayout.LayoutParams(Ui.dp(this, 170), ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(row);
    }

    /** Parts of a chart named on one line: all seven services and the rest don't fit across the screen. */
    private static final int LEGEND_PER_LINE = 6;

    /** Vertical bars with labels underneath, each split by service in its colour, and a legend. */
    private void columns(Stats.Stacks st, String[] labels) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.BOTTOM);
        int h = Ui.dp(this, 110);
        for (int i = 0; i < st.parts.length; i++) {
            LinearLayout c = new LinearLayout(this);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            long sum = 0;
            for (long v : st.parts[i]) sum += v;
            LinearLayout b = new LinearLayout(this);
            b.setOrientation(LinearLayout.VERTICAL);
            b.setBackground(Ui.rounded(Ui.CARD_FOCUS, Ui.dp(this, 3)));
            b.setClipToOutline(true); // the parts get the bar's rounded corners
            for (int k = st.keys.size() - 1; k >= 0; k--) { // first service at the bottom
                if (st.parts[i][k] <= 0) continue;
                View part = new View(this);
                part.setBackgroundColor(st.colors.get(k));
                b.addView(part, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, st.parts[i][k]));
            }
            c.addView(b, new LinearLayout.LayoutParams(Ui.dp(this, 18), Math.max(Ui.dp(this, 2), (int) (h * sum / st.max))));
            TextView l = Ui.text(this, labels[i], 11, Ui.MUTED, false);
            l.setGravity(Gravity.CENTER);
            c.addView(l, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(c, new LinearLayout.LayoutParams(0, h + Ui.dp(this, 20), 1));
        }
        col.addView(row);
        if (st.keys.isEmpty()) return;
        LinearLayout legend = new LinearLayout(this), line = null;
        legend.setOrientation(LinearLayout.VERTICAL);
        legend.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), 0, Ui.dp(this, 2)); // clear of a bar right under it
        for (int k = 0; k < st.keys.size(); k++) {
            if (k % LEGEND_PER_LINE == 0) {
                line = new LinearLayout(this);
                line.setGravity(Gravity.CENTER_VERTICAL);
                line.setPadding(0, 0, 0, Ui.dp(this, 6));
                legend.addView(line);
            }
            View dot = new View(this);
            dot.setBackground(Ui.rounded(st.colors.get(k), Ui.dp(this, 3)));
            LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(Ui.dp(this, 10), Ui.dp(this, 10));
            dp.setMargins(0, 0, Ui.dp(this, 6), 0);
            line.addView(dot, dp);
            Service s = st.services.get(k);
            View n = s != null ? Ui.serviceLabel(this, s, 13, Ui.MUTED, false) : Ui.text(this, st.names.get(k), 13, Ui.MUTED, false);
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            np.setMargins(0, 0, Ui.dp(this, 18), 0);
            line.addView(n, np);
        }
        col.addView(legend);
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        return Sheet.key(this, e) || side.secondaryKey(e) || super.dispatchKeyEvent(e);
    }
}

package app.rewind;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One planned stream on the Schedule's time line: its time, a dot on the line, and a card with whose it is, what it is, and how it stands (owner's mock-up, 2026-12-29). */
final class PlanRow extends LinearLayout {
    private static final int RAIL_DP = 26, GAP_DP = 3, RADIUS_DP = 12;
    private static final int LINE = 0xFF2A3035, DOT = 0xFF59646B;

    private final ChannelPage page;
    private final TextView time, title, name, state;
    private final LinearLayout card, logo;
    private final Rail rail;
    private Channel bound;
    private boolean boundLive;

    /** How wide the times are, px: as the TV's clock and language write them ("10:30 PM", "22:30", "10:30 หลังเที่ยง"). */
    static int timeWidth(Activity a) {
        TextView t = Ui.rawText(a, "", Sp.SMALL, Ui.MUTED, false);
        long day = Ui.midnight(System.currentTimeMillis());
        float widest = Ui.dp(a, 44);
        for (int h : new int[]{10, 22}) widest = Math.max(widest, t.getPaint().measureText(Ui.time(day + h * 3_600_000L + 58 * 60_000L)));
        return (int) Math.ceil(widest) + Ui.dp(a, 4);
    }

    PlanRow(Activity a, ChannelPage page, int timeWidth) {
        super(a);
        this.page = page;
        setGravity(Gravity.CENTER_VERTICAL);
        time = line(Sp.SMALL, Ui.MUTED, false);
        time.setGravity(Gravity.END);
        addView(time, new LayoutParams(timeWidth, -2));
        rail = new Rail(a);
        addView(rail, new LayoutParams(Ui.dp(a, RAIL_DP), -1));
        card = new LinearLayout(a);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(Ui.rounded(Ui.CARD, Ui.dp(a, RADIUS_DP)));
        card.setPadding(Ui.dp(a, 12), Ui.dp(a, 8), Ui.dp(a, 14), Ui.dp(a, 8));
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(VERTICAL);
        words.setPadding(Ui.dp(a, 12), 0, Ui.dp(a, 10), 0);
        title = line(Sp.TEXT, Ui.TEXT, true);
        words.addView(title);
        logo = new LinearLayout(a);
        name = line(Sp.SMALL, Ui.MUTED, false);
        LinearLayout whose = page.beside(logo, name);
        whose.setPadding(0, Ui.dp(a, 3), 0, 0);
        words.addView(whose);
        card.addView(words, new LayoutParams(0, -2, 1));
        state = line(Sp.SMALL, Ui.MUTED, true);
        card.addView(state);
        LayoutParams lp = new LayoutParams(0, -2, 1);
        lp.setMargins(0, Ui.dp(a, GAP_DP), 0, Ui.dp(a, GAP_DP));
        addView(card, lp);
    }

    private TextView line(int sp, int color, boolean bold) {
        TextView t = Ui.rawText(getContext(), "", sp, color, bold);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    void bind(GuideActivity.Item i) {
        Ui.setText(time, Ui.time(i.s.at));
        Ui.setText(title, i.title());
        Ui.setText(name, Ui.dots(i.c.name, I18n.t(i.s.category)));
        ChannelPage.textOrGone(state, i.state());
        ChannelPage.color(state, i.color(Ui.ACCENT)); // the last: a reminder is on
        rail.dot(i.color(DOT));
        if (ChannelPage.sameFace(bound, i.c) && boundLive == i.on) return;
        if (bound == null || bound.service != i.c.service) page.logo(logo, i.c.service, 16);
        page.avatar(card, 0, bound != null, boundLive, i.c, i.on);
        bound = i.c;
        boundLive = i.on;
    }

    /** The list's highlight: over the card alone, not over the time and the line beside it. */
    static Drawable selector(Activity a, int timeWidth) {
        Drawable ring = Ui.focusRing(a, 0x14FFFFFF, 3, RADIUS_DP); // over the card, which has its own fill
        LayerDrawable over = new LayerDrawable(new Drawable[]{Ui.focusBg(ring, Ui.rounded(0, 0))});
        over.setLayerInset(0, timeWidth + Ui.dp(a, RAIL_DP), Ui.dp(a, GAP_DP), 0, Ui.dp(a, GAP_DP));
        return over;
    }

    /** The line down the page, with this stream's dot on it. */
    private static final class Rail extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int dot = DOT;

        Rail(Activity a) {
            super(a);
        }

        void dot(int color) {
            if (dot == color) return;
            dot = color;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f, y = getHeight() / 2f, half = Math.max(1, Ui.dp(getContext(), 1)) / 2f + 0.5f;
            paint.setColor(LINE);
            canvas.drawRect(x - half, 0, x + half, getHeight(), paint);
            paint.setColor(dot);
            canvas.drawCircle(x, y, Ui.dp(getContext(), 4.5f), paint);
        }
    }
}

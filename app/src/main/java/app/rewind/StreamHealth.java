package app.rewind;

import android.content.Context;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Per-pane diagnostics. Only samples while visible, on the player's normal update cycle. Its corner panels (Stream
 * health, Chat stats, Device status) sit in the stream's corners; in multi-view with several streams, only the
 * highlighted stream's show, at the corners of the whole screen.
 */
final class StreamHealth {
    enum State {
        LOADING("Loading…", Ui.LOADING), PLAYING("Playing", Ui.ACCENT),
        BUFFERING("Buffering", Ui.WAIT), PAUSED("Paused", 0xFF9CCEFF),
        ENDED("The stream has ended.", Ui.MUTED), ERROR("Playback error", 0xFFFF7878);

        final String label;
        final int color;

        State(String label, int color) {
            this.label = label;
            this.color = color;
        }
    }

    private static final Pattern RESOLUTION = Pattern.compile("[1-9][0-9]{0,4}x[1-9][0-9]{0,4}");
    /** Where the panels can sit, and their names. */
    static final String[] CORNERS = {"top-left", "top-right", "bottom-left", "bottom-right"};
    static final String[] CORNER_NAMES = {"Top left", "Top right", "Bottom left", "Bottom right"};
    private final Store store;
    FrameLayout root; // not final: the listeners below read it once it's set
    private final LinearLayout panel;
    private final InfoPanel view;
    /** Chat stats' panel, if any. */
    private LinearLayout extra;
    /** Device status' panel while this stream's corner holds it (one per screen), else null. */
    private LinearLayout device;
    /** One column per corner, made when first used. When both panels share a corner they stack in its column,
     *  Stream health first, both as wide as the wider one. */
    private final LinearLayout[] columns = new LinearLayout[CORNERS.length];
    private boolean small;
    private int left, top;
    /** Multi-view with several streams: the whole screen the corners are at, else null (the stream's own view). */
    private FrameLayout screen;
    /** On the screen: this stream is the highlighted one (the only one whose panels show). */
    private boolean picked = true;
    /** On the screen: this stream's place {left, top, width, height}, and the chat column's width at each side. */
    private int[] pane;
    private int insetL, insetR;
    /**
     * On the screen: each corner's size {width, height} so far, shared by every stream's panels there (from
     * multi-view), so a corner keeps its size when another stream is highlighted; null in a stream's own view.
     */
    private int[][] kept;
    private State previous;
    /** Even volume's gain now ("+4.5 dB", "Off"), set by the player before each render; null: not shown. */
    String evenVolume;
    private long lastSample, bufferedMs;
    private long lastDrops = -1;

    StreamHealth(FrameLayout root, Store store) {
        this.root = root;
        this.store = store;
        Context c = root.getContext();
        panel = box(c);
        view = new InfoPanel(panel, null, () -> roomPx(store.healthPosition()));
        place(false, 0, 0, 0, 0);
        sync();
        // Chat shown, hidden or moved, or a panel grew: check the panels still keep clear of it.
        root.addOnLayoutChangeListener(relaid);
        // Shown, hidden or moved elsewhere (Settings, the phone & computer page): the panels follow at once.
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(prefs);
    }

    private final View.OnLayoutChangeListener relaid = (v, l, t, r, b, ol, ot, or, ob) -> v.post(this::margins);

    /** Held here: preferences keep listeners only weakly. */
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener prefs = (sp, key) -> {
        if ("healthShown".equals(key) || "healthPosition".equals(key) || "chatStatsPosition".equals(key) || "devicePosition".equals(key)
                || "chatPosition".equals(key) || "chatArea".equals(key))
            this.root.post(this::sync);
    };

    /** Stops following the settings (the view is closing). */
    void release() {
        if (device != null) dropDevice(device);
        if (screen != null) for (LinearLayout col : columns) if (col != null && col.getParent() == screen) screen.removeView(col);
        root.getContext().getSharedPreferences("settings", Context.MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(prefs);
        root.removeOnLayoutChangeListener(relaid);
    }

    static String corner(String place) {
        for (String c : CORNERS) if (c.equals(place)) return c;
        return CORNERS[0];
    }

    /**
     * A picture for each of {@link #CORNERS}, in their order: a panel in that corner of the screen, the ones chat
     * floating in a corner has (owner, 2026-12-22: every position choice shows where it puts things).
     */
    static String[] cornerIcons() {
        return ChatLayout.icons(CORNERS);
    }

    static String cornerName(String place) {
        return CORNER_NAMES[java.util.Arrays.asList(CORNERS).indexOf(corner(place))];
    }

    static LinearLayout box(Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.rounded(0x800D1117, Ui.dp(c, 8)));
        box.setVisibility(View.GONE);
        return box;
    }

    /** Another panel in the same look (Chat stats fills it with rows). */
    LinearLayout extraPanel() {
        extra = box(root.getContext());
        pad(extra);
        arrange();
        return extra;
    }

    /** Holds Device status' panel in its corner, after this stream's own panels there. */
    void holdDevice(LinearLayout box) {
        device = box;
        pad(box);
        arrange();
    }

    /** Gives it up (another stream's corner holds it now, or this one is closing). */
    void dropDevice(LinearLayout box) {
        if (box.getParent() != null && java.util.Arrays.asList(columns).contains(box.getParent())) ((android.view.ViewGroup) box.getParent()).removeView(box);
        if (device == box) device = null;
    }

    /**
     * The width the panel in {@code corner} may take (null: any of them): the view's (on the screen: the screen's, less
     * the chat column), and half of it where another panel shows in the other corner of its row, so they never overlap.
     */
    int roomPx(String corner) {
        boolean onScreen = screen != null && pane != null;
        View in = onScreen ? screen : root;
        if (in == null || in.getWidth() == 0) return 0;
        Context c = in.getContext();
        String pos = store.chatPosition();
        int chatW = onScreen || !chatInView() ? 0 : ChatLayout.widthIn(root, store);
        if (ChatLayout.isSide(pos)) chatW = offChat(chatW, given(pos.endsWith("right"))); // as in margins()
        int full = onScreen ? room(in.getWidth() - insetL - insetR, 0, pad(c), 0, Ui.dp(c, 160))
                : room(in.getWidth(), inside(chatBeside(), left), pad(c), chatW, Ui.dp(c, 160));
        java.util.List<String> shown = new java.util.ArrayList<>();
        if (store.healthShown()) shown.add(store.healthPosition());
        if (store.chatStatsPanel()) shown.add(store.chatStatsPosition());
        if (store.deviceShown()) shown.add(store.devicePosition());
        return rowShared(corner, shown) ? Math.max(Ui.dp(c, 160), (full - Ui.dp(c, 12)) / 2) : full;
    }

    /** A panel in {@code corner} (null: any) has another, in the other corner of its row, among those {@code shown}. */
    static boolean rowShared(String corner, java.util.List<String> shown) {
        for (String a : shown) {
            if (corner != null && !corner.equals(a)) continue;
            for (String b : shown) if (!a.equals(b) && a.startsWith("top") == b.startsWith("top")) return true;
        }
        return false;
    }

    /**
     * The width a panel may take in a view {@code width} wide whose video starts {@code left} in: less its side gaps
     * ({@code pad}) and any chat drawn in the view ({@code chat}), and never under {@code least}.
     */
    static int room(int width, int left, int pad, int chat, int least) {
        return Math.max(least, width - 2 * (left + pad) - chat);
    }

    /**
     * The gaps (dp) the panels leave: {at the sides, at the top and bottom}. With several streams none: they sit right
     * at the screen's edges and the chat column, as chat does, and their own padding keeps the words off them.
     */
    static int[] gaps(boolean onScreen, boolean small) {
        return onScreen ? new int[]{0, 0} : small ? new int[]{8, 6} : new int[]{20, 10};
    }

    /** The gap between the panels and the view's side. */
    private int pad(Context c) {
        return Ui.dp(c, gaps(screen != null && pane != null, small)[0]);
    }

    /** Chat is drawn in this view (over or beside the video), not in multi-view's own chat column. */
    private boolean chatInView() {
        return chatShown != null && chatShown.getAsBoolean() && !ChatLayout.columnOn();
    }

    /** Small panes (multi-view): smaller text. */
    boolean small() {
        return small;
    }

    private LinearLayout column(int i) {
        if (columns[i] != null) return columns[i];
        Context c = root.getContext();
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        // A gap between two panels in one corner; none beside a hidden one.
        android.graphics.drawable.GradientDrawable gap = new android.graphics.drawable.GradientDrawable();
        gap.setSize(0, Ui.dp(c, 8));
        col.setDividerDrawable(gap);
        col.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        int g = (i < 2 ? Gravity.TOP : Gravity.BOTTOM) | (i % 2 == 0 ? Gravity.START : Gravity.END);
        col.setGravity(i < 2 ? Gravity.TOP : Gravity.BOTTOM); // held larger (on the screen): the panels stay at the edge
        col.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> keep(i, v));
        frame().addView(col, new FrameLayout.LayoutParams(-2, -2, g));
        columns[i] = col;
        return col;
    }

    /** What the corner columns sit in: the whole screen in multi-view, else the stream's own view. */
    private FrameLayout frame() {
        return screen != null ? screen : root;
    }

    /** Only the highlighted stream's panels show when several share the screen. */
    static boolean panelsShow(boolean several, boolean picked) {
        return !several || picked;
    }

    /**
     * Multi-view: {@code s} is the whole screen when there are several streams (null: one), {@code picked} whether
     * this one is highlighted, {@code at} its place on the screen, {@code left}/{@code right} the chat column's width there.
     */
    void onScreen(FrameLayout s, boolean picked, int[] at, int left, int right, int[][] kept) {
        this.kept = s != null ? kept : null;
        if (s != screen) {
            for (LinearLayout col : columns) {
                if (col == null) continue;
                if (col.getParent() != null) ((android.view.ViewGroup) col.getParent()).removeView(col);
                (s != null ? s : root).addView(col, col.getLayoutParams());
            }
            screen = s;
        }
        boolean was = shown();
        if (s != null && !small) { // several streams: the panels' smaller size, even before the stream places itself
            small = true;
            pad(panel);
            if (extra != null) pad(extra);
            if (device != null) pad(device);
        }
        boolean back = picked && !this.picked;
        this.picked = picked;
        pane = at;
        insetL = left;
        insetR = right;
        arrange();
        if (shown() && !was) previous = null; // sampling starts over (its gaps aren't buffering)
        if (back && onShown != null) onShown.run();
    }

    /**
     * A corner's column laid out on the screen: it never gets narrower there, whichever stream's panels it holds; at
     * the top, never shorter either (at the bottom its panels sit on the screen's corner, as tall as they are).
     */
    private void keep(int i, View col) {
        if (kept == null || col.getVisibility() != View.VISIBLE || col.getWidth() <= 0) return;
        int[] k = steady(kept[i], col.getWidth(), col.getHeight(), i < 2);
        if (k[0] == kept[i][0] && k[1] == kept[i][1]) return;
        kept[i] = k;
        holdAt((LinearLayout) col, k[0], k[1]);
    }

    /** Holds a corner's column at least {@code w} × {@code h} (0: no hold); the same size again lays nothing out again. */
    private static void holdAt(LinearLayout col, int w, int h) {
        if (col.getMinimumWidth() != w) col.setMinimumWidth(w);
        if (col.getMinimumHeight() != h) col.setMinimumHeight(h);
        fillTo(col, h);
    }

    /** The corner's last panel takes the height its column is held at, so the panels' backgrounds keep their size too. */
    private static void fillTo(LinearLayout col, int h) {
        View last = null;
        int used = 0, shown = 0;
        for (int j = 0; j < col.getChildCount(); j++) {
            View v = col.getChildAt(j);
            if (v.getVisibility() != View.VISIBLE) continue;
            if (last != null) {
                if (last.getMinimumHeight() != 0) last.setMinimumHeight(0); // only the last one is held
                used += last.getHeight();
            }
            last = v;
            shown++;
        }
        if (last == null) return;
        android.graphics.drawable.Drawable gap = col.getDividerDrawable();
        used += (shown - 1) * (gap == null ? 0 : gap.getIntrinsicHeight());
        int min = h <= 0 ? 0 : Math.max(0, h - used);
        if (last.getMinimumHeight() != min) last.setMinimumHeight(min); // (a new value lays it out again)
    }

    /** A corner's size so far, grown to fit {@code w} × {@code h}; a bottom corner ({@code top} false) holds no height. */
    static int[] steady(int[] kept, int w, int h, boolean top) {
        return new int[]{Math.max(kept[0], w), top ? Math.max(kept[1], h) : 0};
    }

    /** Its panels can show: one stream, or the highlighted one of several. */
    boolean panelsShown() {
        return panelsShow(screen != null, picked);
    }

    /** Runs when its panels come back (its stream is highlighted again): Chat stats counts on screen again. */
    Runnable onShown;

    /** The view's left and right edge (on the screen: its place) touch the screen's usable edge on that side. */
    static boolean atSide(int[] pane, int width, int insetL, int insetR, boolean right) {
        return right ? pane[0] + pane[2] >= width - insetR - 2 : pane[0] <= insetL + 2;
    }

    /** Puts each panel in its corner's column: Stream health first. */
    private void arrange() {
        int h = java.util.Arrays.asList(CORNERS).indexOf(store.healthPosition());
        int x = java.util.Arrays.asList(CORNERS).indexOf(store.chatStatsPosition());
        move(panel, h, 0);
        if (extra != null) move(extra, x, x == h ? 1 : 0);
        if (device != null) {
            int d = java.util.Arrays.asList(CORNERS).indexOf(store.devicePosition());
            move(device, d, (d == h ? 1 : 0) + (extra != null && d == x ? 1 : 0));
        }
        int vis = panelsShow(screen != null, picked) ? View.VISIBLE : View.GONE;
        for (int i = 0; i < columns.length; i++) {
            LinearLayout col = columns[i];
            if (col == null) continue;
            if (col.getVisibility() != vis) col.setVisibility(vis);
            holdAt(col, kept == null ? 0 : kept[i][0], kept == null ? 0 : kept[i][1]);
        }
        margins();
    }

    private void move(LinearLayout box, int corner, int at) {
        LinearLayout col = column(corner);
        if (box.getParent() == col && col.indexOfChild(box) == at) return;
        if (box.getParent() != null) ((android.view.ViewGroup) box.getParent()).removeView(box);
        col.addView(box, Math.min(at, col.getChildCount()), new LinearLayout.LayoutParams(-1, -2));
    }

    /**
     * A bottom corner's gap from the bottom ({@code base}), lifted above the bar along the bottom ({@code bar}) while
     * it shows, but only where that keeps it clear of the panels in the top corner above (ending at {@code aboveEnd},
     * 0 for none) in a view {@code height} tall: else it stays down, over the bar, which soon hides.
     */
    static int bottomGap(int base, int bar, int height, int colHeight, int aboveEnd) {
        int lifted = Math.max(base, bar);
        return aboveEnd > 0 && height - lifted - colHeight < aboveEnd ? base : lifted;
    }

    private void pad(View v) {
        Context c = v.getContext();
        int p = Ui.dp(c, small ? 8 : 12), q = Ui.dp(c, small ? 5 : 8);
        v.setPadding(p, q, p, q);
    }

    /** {@code left, top}: where the video starts in the view (black bars); {@code right, bottom}: the black bars at its other sides. */
    void place(boolean small, int left, int top, int right, int bottom) {
        this.small = small;
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        placeBars();
        arrange();
        pad(panel);
        if (extra != null) pad(extra);
        if (device != null) pad(device);
        if (shown()) view.end(small); // the text size follows at once
    }

    /** Whose stream it is (set by the stream): named under the title of each of its panels. */
    java.util.function.Supplier<String> who;

    /**
     * Whose stream it is: the streamer's picture ({@code picture}, an address; round) in place of their name, and the
     * service's site icon ({@code icon}) in place of its name, where they're loaded.
     */
    static String who(String name, String picture, Service service, String icon) {
        boolean pic = picture != null && !picture.isEmpty(), site = icon != null && !icon.isEmpty();
        String who = pic ? InfoPanel.icon(InfoPanel.ROUND + picture) : name == null ? "" : name;
        String where = site ? InfoPanel.icon(icon) : service == null ? "" : service.label;
        if (who.isEmpty() || where.isEmpty()) return who + where;
        return who + (pic || site ? "  " : " · ") + where; // a dot only between two words
    }

    /** Under a panel's title: whose stream it's about (Stream health, Chat stats). */
    void whoLine(InfoPanel v) {
        String w = who == null ? "" : who.get();
        if (w != null && !w.isEmpty()) v.line(w);
    }

    /** Whether this view's chat is on screen (set by the stream): the panels keep clear of it. */
    java.util.function.BooleanSupplier chatShown;
    /** Bars along the bottom (seek bar, channel bar): panels in the bottom corners sit above them while they show. */
    final List<View> bottomBars = new ArrayList<>();

    /** Multi-view's key bar shows along the screen's bottom, over this stream's (px; 0 when it's gone): its bars sit above it. */
    void liftBars(int px) {
        boolean other = lift != px;
        lift = px;
        placeBars();
        if (other && moved != null) moved.run();
    }

    /** Told when what covers the stream's foot is another height for a reason the bars don't know of themselves: what lifts them, the picture's edge. */
    Runnable moved;

    private int lift, right, bottom;

    /**
     * The bars along the bottom sit on the picture: in a multi-view window inside the black bars beside and under it
     * (owner, 2026-12-23: only over the video, not the whole window), and above multi-view's key bar.
     */
    private void placeBars() {
        int[] at = barInsets(small, left, right, bottom, root.getWidth(), lift);
        for (View bar : bottomBars) {
            if (!(bar.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams)) continue;
            ChatLayout.sideInset(bar, at[0], at[1]);
            android.view.ViewGroup.MarginLayoutParams lp = (android.view.ViewGroup.MarginLayoutParams) bar.getLayoutParams();
            if (lp.bottomMargin == at[2]) continue; // laid out again only when it moves
            lp.bottomMargin = at[2];
            bar.setLayoutParams(lp);
            if (bar.getVisibility() == View.VISIBLE && moved != null) moved.run();
        }
    }

    /**
     * {left, right, bottom} px a bottom bar keeps clear of in a view {@code width} wide: for one stream of several,
     * the black bars at the picture's {@code left}, {@code right} and {@code bottom} (the two sides together no more
     * than half the width, shared as the black bars are, so a tall picture's bar still has room for its words); and at
     * the bottom at least {@code lift}, multi-view's key bar. A stream alone keeps its bar across the screen.
     */
    static int[] barInsets(boolean several, int left, int right, int bottom, int width, int lift) {
        lift = Math.max(0, lift);
        if (!several) return new int[]{0, 0, lift};
        int l = Math.max(0, left), r = Math.max(0, right), most = Math.max(0, width / 2);
        if (l + r > most) {
            l = Math.round((float) most * l / (l + r));
            r = most - l;
        }
        return new int[]{l, r, Math.max(lift, bottom)};
    }

    /** How high the bars that show reach over the stream's foot (px; 0 when none does). */
    int barsTop() {
        int top = 0;
        for (View bar : bottomBars) if (bar.getVisibility() == View.VISIBLE && bar.getParent() == root) top = Math.max(top, reach(bar));
        return top;
    }

    /** What a message in this stream has to clear at its foot (px): multi-view's key bar, and a bar that shows, with {@code gap} over it. */
    int footTaken(int gap) {
        return footTaken(lift, barsTop(), gap);
    }

    static int footTaken(int lift, int barsTop, int gap) {
        return Math.max(lift, barsTop > 0 ? barsTop + gap : 0);
    }

    /** How far a bar's card reaches up from the bottom: its height without the room over it for the seek picture, and what lifts it. */
    private static int reach(View bar) {
        android.view.ViewGroup.LayoutParams lp = bar.getLayoutParams();
        return ((StreamBar) bar).reach() + (lp instanceof android.view.ViewGroup.MarginLayoutParams ? ((android.view.ViewGroup.MarginLayoutParams) lp).bottomMargin : 0);
    }

    /**
     * The black bar the panels stay inside of at one edge of a stream's own view: the video's, so they sit on the
     * picture's corners. With chat beside the video (one stream) the picture is smaller than the room it has, and the
     * panels go in that room's corners instead, outside the video frame (owner, 2026-12-28): no bar to stay inside of.
     */
    static int inside(boolean chatBeside, int bar) {
        return chatBeside ? 0 : bar;
    }

    /**
     * How far a corner at the chat's side moves off a chat {@code chatW} wide: nothing where the view itself already
     * ends at the chat ({@code given}: the room it leaves there, as the app's own player does for a chat beside the
     * video; a page's player keeps its whole view and only its video makes room).
     */
    static int offChat(int chatW, int given) {
        return given > 0 ? 0 : chatW;
    }

    /** One stream with its chat beside the video, not over it: the picture is smaller than the room it has. */
    private boolean chatBeside() {
        return (screen == null || pane == null) && chatInView() && !ChatLayout.placedOver(store);
    }

    /** The room this view itself leaves at a side (for a chat beside the video, in the app's own player); 0: it keeps its whole width. */
    private int given(boolean right) {
        android.view.ViewGroup.LayoutParams own = root.getLayoutParams();
        if (!(own instanceof android.view.ViewGroup.MarginLayoutParams)) return 0;
        android.view.ViewGroup.MarginLayoutParams m = (android.view.ViewGroup.MarginLayoutParams) own;
        return right ? m.rightMargin : m.leftMargin;
    }

    /** Each column at its corner, moved sideways off the chat when they'd overlap. */
    private void margins() {
        Context c = root.getContext();
        boolean onScreen = screen != null && pane != null;
        int pad = pad(c), edge = Ui.dp(c, gaps(onScreen, small)[1]), h = onScreen ? screen.getHeight() : root.getHeight();
        int w = onScreen ? screen.getWidth() : root.getWidth();
        // On the screen the corners are the screen's: no black bars to keep inside; the stream's chat is at its place.
        boolean chat = chatInView() && h > 0;
        String pos = store.chatPosition();
        boolean chatRight = pos.endsWith("right"), chatSide = ChatLayout.isSide(pos);
        boolean beside = chatBeside();
        int vl = onScreen ? 0 : inside(beside, left), vt = onScreen ? 0 : inside(beside, top), py = onScreen ? pane[1] : 0, ph = onScreen ? pane[3] : h;
        int chatW = chat ? ChatLayout.widthIn(root, store) : 0;
        int chatH = Math.round(ph * ChatLayout.CORNER_HEIGHT);
        int chatTop = py + (pos.startsWith("top") ? 0 : ph - chatH);
        int bars = !onScreen || py + ph >= h - 2 ? barsTop() : 0; // the stream's bars run along the screen's bottom only when it's at the bottom
        // in a small pane, below its name; on the screen, right at its top
        int topT = onScreen ? edge : Math.max(vt + edge, small ? Ui.dp(c, 54) : 0);
        for (int i = 0; i < columns.length; i++) {
            LinearLayout col = columns[i];
            if (col == null) continue;
            boolean topCorner = i < 2, right = i % 2 == 1;
            // The same gap from the top and the bottom edge (or the bar along the bottom, while it shows).
            LinearLayout above = topCorner ? null : columns[i - 2]; // the top corner on the same side
            int aboveEnd = above == null || above.getMeasuredHeight() == 0 ? 0 : topT + above.getMeasuredHeight();
            // On the screen, the stream's bars are under this corner only when the stream reaches this side.
            int barsHere = onScreen && !atSide(pane, w, insetL, insetR, right) ? 0 : bars;
            int t = topCorner ? topT : 0, bm = topCorner ? 0 : bottomGap(vt + edge, barsHere + edge, h, col.getMeasuredHeight(), aboveEnd);
            int away = 0; // how far to move off the chat
            if (chat && chatRight == right && (!onScreen || atSide(pane, w, insetL, insetR, right))) {
                if (chatSide) away = offChat(chatW, onScreen ? 0 : given(right));
                else {
                    int ch = col.getMeasuredHeight(), y = topCorner ? t : h - bm - ch;
                    if (ch == 0 || (y < chatTop + chatH && y + ch > chatTop)) away = chatW;
                }
            }
            if (onScreen) away += right ? insetR : insetL; // never over the chat column
            int l = vl + pad + (right ? 0 : away), r = vl + pad + (right ? away : 0);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) col.getLayoutParams();
            if (lp.leftMargin == l && lp.topMargin == t && lp.rightMargin == r && lp.bottomMargin == bm) continue;
            lp.setMargins(l, t, r, bm);
            col.setLayoutParams(lp);
        }
    }

    /** Stream health shows (and samples): set on, and on the screen only for the highlighted stream. */
    boolean shown() {
        return panel.getVisibility() == View.VISIBLE && panelsShow(screen != null, picked);
    }

    /** Shows, hides and places the panel to match the settings. */
    void sync() {
        arrange();
        boolean want = store.healthShown();
        if (want == (panel.getVisibility() == View.VISIBLE)) return;
        if (want) {
            previous = null;
            bufferedMs = 0;
            panel.setVisibility(View.VISIBLE);
            render(State.LOADING, new String[0][], -1, -1, -1);
        } else panel.setVisibility(View.GONE);
    }

    /** The options row: opens the Stream health page; {@code back} returns to the options. */
    Sheet.Row row(android.app.Activity a, Runnable back) {
        return panelRow(a, "📊", "Stream health", "Show stream health", store::healthShown, store::setHealthShown, store::healthPosition, store::setHealthPosition, back);
    }

    /**
     * A panel's options row ({@code icon}, {@code name}: "Stream health", "Device status"), opening its own page: show
     * it ({@code show}: that row's title), and where it sits. The panels follow the settings as they change.
     */
    static Sheet.Row panelRow(android.app.Activity a, String icon, String name, String show, java.util.function.BooleanSupplier shown,
                              java.util.function.Consumer<Boolean> setShown, java.util.function.Supplier<String> place,
                              java.util.function.Consumer<String> setPlace, Runnable back) {
        Runnable[] page = new Runnable[1];
        page[0] = () -> Sheet.show(a, name, rows -> {
            rows.add(new Sheet.Row(icon + "  " + show, shown.getAsBoolean() ? "On" : "Off",
                    () -> setShown.accept(!shown.getAsBoolean()), true));
            if (shown.getAsBoolean()) rows.add(cornerRow(a, name + " position", place.get(), setPlace, () -> { // as in Settings: only while it is shown
                page[0].run();
                Sheet s = Sheet.current(a);
                if (s != null) s.focusRow("📍");
            }));
        }).onBack(back);
        return new Sheet.Row(icon + "  " + name, shown.getAsBoolean() ? "On" : "Off", page[0], false).opens();
    }

    /** A position row: four corners, so a page listing them all. */
    static Sheet.Row cornerRow(android.app.Activity a, String title, String now, java.util.function.Consumer<String> set, Runnable back) {
        return new Sheet.Row("📍  " + title, cornerName(now), () -> Ui.choiceSheet(a, title, CORNER_NAMES, cornerIcons(),
                java.util.Arrays.asList(CORNERS).indexOf(corner(now)), i -> set.accept(CORNERS[i]), back), false).opens();
    }

    void suspend() {
        previous = null;
    }

    static String format(String resolution, double fps, double kbps) {
        StringBuilder b = new StringBuilder(resolution);
        if (fps > 0) {
            if (b.length() > 0) b.append(" · ");
            b.append(Math.round(fps)).append(" fps");
        }
        if (kbps > 0) {
            if (b.length() > 0) b.append(" · ");
            b.append(String.format(Locale.ROOT, "%.2f Mbps", kbps / 1000));
        }
        return b.toString();
    }

    void web(State state, JSONObject stats, boolean live) {
        if (stats == null) {
            render(state, new String[0][], -1, -1, -1);
            return;
        }
        String resolution = stats.optString("videoResolution", "");
        if (!RESOLUTION.matcher(resolution).matches()) resolution = "";
        String video = format(resolution.replace('x', '×'), stats.optDouble("fps", -1), stats.optDouble("playbackRate", -1));
        double speed = stats.optDouble("speed", -1);
        render(state, new String[][]{{"Video", video}, {"Speed", speed > 0 ? StreamView.speedLabel((float) speed) : ""}},
                stats.optDouble("bufferSize", -1), live ? stats.optDouble("hlsLatencyBroadcaster", -1) : -1, stats.optLong("skippedFrames", -1));
    }

    /** The height in a "852x480" resolution, a tall (phone) picture's by its narrow side, as its quality is named; 0 when there's none. */
    static int height(String resolution) {
        if (resolution == null || !RESOLUTION.matcher(resolution).matches()) return 0;
        int x = resolution.indexOf('x');
        return (int) Math.min(J.parseLong(resolution.substring(0, x)), J.parseLong(resolution.substring(x + 1)));
    }

    // Player counters include earlier playback. Only compare consecutive playing samples.
    static String droppedFrames(long total, long prior, long elapsedMs) {
        if (prior < 0 || total < prior || elapsedMs < 250 || elapsedMs > 2500)
            return String.valueOf(total);
        return String.format(Locale.ROOT, "%d (%.1f/s)", total, (total - prior) * 1000.0 / elapsedMs);
    }

    /** {@code info}: {label, value} rows about the video and audio (empty values are left out). */
    void render(State state, String[][] info, double buffer, double delay, long drops) {
        long now = SystemClock.uptimeMillis();
        // Ignore gaps from a suspended player or WebView. Buffering time starts when the panel opens.
        if (previous == State.BUFFERING && now - lastSample <= 2500) bufferedMs += now - lastSample;
        long prior = previous == State.PLAYING && state == State.PLAYING ? lastDrops : -1;
        long elapsedMs = now - lastSample;
        lastDrops = drops;
        previous = state;
        lastSample = now;
        view.begin();
        view.title(I18n.t("Stream health"), "●  " + I18n.t(state.label), state.color);
        whoLine(view);
        for (String[] r : info) view.row(r[0], r[1]);
        if (evenVolume != null) view.row("Even volume", evenVolume);
        if (buffer >= 0) view.row("Buffer", seconds(buffer));
        if (delay >= 0) view.row("Live delay", seconds(delay));
        if (drops >= 0) view.row("Dropped frames", droppedFrames(drops, prior, elapsedMs));
        view.row("Time buffering", seconds(bufferedMs / 1000.0));
        view.end(small);
    }

    private static String seconds(double s) {
        return String.format(Locale.ROOT, "%.1f s", s);
    }
}

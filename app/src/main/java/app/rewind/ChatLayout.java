package app.rewind;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * Where chat sits and how much room it takes. At the left or right side the video gets narrower
 * to make room; in a corner the chat floats over the video.
 */
final class ChatLayout {
    /** The choices in the Chat position list: a side beside or over ("-over") the video, or a corner (always over it). */
    static final String[] PLACES = {"right", "right-over", "left", "left-over", "top-right", "bottom-right", "top-left", "bottom-left"};
    static final float[] WIDTH = {0.20f, 0.25f, 0.32f, 0.40f};
    static final float CORNER_HEIGHT = 0.50f;

    private ChatLayout() {
    }

    // ---------------- multi-view: chat in a column of its own beside the streams ----------------

    /** The column multi-view keeps for chat, or null when chat sits with its stream. */
    private static FrameLayout column;
    /** Each chat moved into the column, and the pane it came from. */
    private static final java.util.Map<View, java.lang.ref.WeakReference<ViewGroup>> homes = new java.util.WeakHashMap<>();
    private static final java.util.Map<View, Integer> homeIndex = new java.util.WeakHashMap<>();

    private static ViewGroup homeOf(View chat) {
        java.lang.ref.WeakReference<ViewGroup> ref = homes.get(chat);
        return ref == null ? null : ref.get();
    }

    static void setColumn(FrameLayout c) {
        column = c;
        if (c != null) dropOrphans(c);
    }

    /** A stream that was replaced or closed leaves its chat behind in the column: it goes. */
    private static void dropOrphans(FrameLayout col) {
        for (int i = col.getChildCount() - 1; i >= 1; i--) { // child 0 is the placeholder
            View chat = col.getChildAt(i);
            ViewGroup home = homeOf(chat);
            if (home == null || !home.isAttachedToWindow()) {
                col.removeViewAt(i);
                homes.remove(chat);
                homeIndex.remove(chat);
            }
        }
        showPlaceholder(col);
    }

    /** Only the screen that set the column takes it away (a new multi-view may already have its own). */
    static void clearColumn(FrameLayout c) {
        if (column == c) column = null;
    }

    /** Chat sits on the picture, rather than beside it (one stream, with a place over the video picked). */
    static boolean overVideo(Store store) {
        return !columnOn() && placedOver(store);
    }

    /** The saved Chat position is over the video: Chat background has something to show through. */
    static boolean placedOver(Store store) {
        return !isSide(store.chatPosition()) || store.chatClear();
    }

    /** The video shows behind the chat: it's over the video, with the transparent background. Anywhere else it's on black. */
    static boolean seeThrough(Store store) {
        return overVideo(store) && store.chatBackground() == Color.TRANSPARENT;
    }

    static void background(View panel, boolean seeThrough) {
        if (seeThrough) panel.setBackground(null);
        else panel.setBackgroundColor(Color.BLACK);
    }

    static boolean columnOn() {
        return column != null;
    }

    /** The places the stream menus offer: with a chat column, only which side of the streams it is on. */
    private static final String[] COLUMN_PLACES = {"column-right", "column-left"};

    static String[] menuPlaces() {
        return columnOn() ? COLUMN_PLACES : PLACES;
    }

    static String menuPlace(Store store) {
        return columnOn() ? "column-" + store.multiChatSide() : place(store);
    }

    static String[] menuLabels() {
        String[] p = menuPlaces(), out = new String[p.length];
        for (int i = 0; i < p.length; i++) out[i] = label(p[i]);
        return out;
    }

    /** {@link #menuLabels}' pictures, in the same order. */
    static String[] menuIcons() {
        return icons(menuPlaces());
    }

    /** Each place's picture ({@link Icons#chatPlace}). */
    static String[] icons(String[] places) {
        String[] out = new String[places.length];
        for (int i = 0; i < places.length; i++) out[i] = Icons.chatPlace(places[i]);
        return out;
    }

    /** {@link #sizeLabels}' pictures: chat as wide as each size makes it. */
    static String[] sizeIcons() {
        String[] out = new String[WIDTH.length];
        for (int i = 0; i < out.length; i++) out[i] = Icons.chatWidth(WIDTH[i]);
        return out;
    }

    static int menuIndex(Store store) {
        return Math.max(0, java.util.Arrays.asList(menuPlaces()).indexOf(menuPlace(store)));
    }

    static void menuSet(Store store, int i) {
        String p = menuPlaces()[Math.max(0, Math.min(menuPlaces().length - 1, i))];
        if (p.startsWith("column-")) store.setMultiChatSide(p.substring("column-".length()));
        else setPlace(store, p);
    }

    /** The column's first child says where chat will show; it hides while a chat is there. */
    private static void showPlaceholder(FrameLayout col) {
        if (col.getChildCount() == 0) return;
        col.getChildAt(0).setVisibility(col.getChildCount() > 1 ? View.GONE : View.VISIBLE);
    }

    /** Puts a chat in the column, or back in its own pane. */
    private static boolean toColumn(View chat, boolean on) {
        ViewGroup parent = chat.getParent() instanceof ViewGroup ? (ViewGroup) chat.getParent() : null;
        boolean in = column != null && on && WebContext.screen(chat.getContext()) == column.getContext();
        if (in) {
            if (parent != column) {
                if (parent != null) {
                    homes.put(chat, new java.lang.ref.WeakReference<>(parent));
                    homeIndex.put(chat, parent.indexOfChild(chat));
                    parent.removeView(chat);
                }
                column.addView(chat, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            showPlaceholder(column);
            return true;
        }
        ViewGroup home = homeOf(chat);
        if (home != null && parent != home) {
            if (parent != null) parent.removeView(chat);
            homes.remove(chat);
            if (parent instanceof FrameLayout) showPlaceholder((FrameLayout) parent);
            Integer at = homeIndex.remove(chat);
            home.addView(chat, Math.min(at == null ? 1 : Math.max(0, at), home.getChildCount()),
                    new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        return false;
    }

    /** The saved position and background as one of {@link #PLACES}. */
    static String place(Store store) {
        String pos = store.chatPosition();
        return isSide(pos) && store.chatClear() ? pos + "-over" : pos;
    }

    /** Saves one of {@link #PLACES}. */
    static void setPlace(Store store, String place) {
        boolean over = place.endsWith("-over");
        String pos = over ? place.substring(0, place.length() - "-over".length()) : place;
        store.setChatPosition(pos);
        if (isSide(pos)) store.setChatClear(over);
    }

    static String label(String place) {
        switch (place) {
            case "column-right": return "Right of the streams";
            case "column-left": return "Left of the streams";
            case "right-over": return "Right side, over the video";
            case "left": return "Left side, beside the video";
            case "left-over": return "Left side, over the video";
            case "top-right": return "Top right, over the video";
            case "bottom-right": return "Bottom right, over the video";
            case "top-left": return "Top left, over the video";
            case "bottom-left": return "Bottom left, over the video";
            default: return "Right side, beside the video";
        }
    }

    static String sizeLabel(int s) {
        return s <= 0 ? "Small" : s == 1 ? "Medium" : s == 2 ? "Large" : "Extra large";
    }

    /** Every place's label, in {@link #PLACES} order. */
    static String[] labels() {
        String[] out = new String[PLACES.length];
        for (int i = 0; i < out.length; i++) out[i] = label(PLACES[i]);
        return out;
    }

    static int indexOf(String place) {
        return Math.max(0, java.util.Arrays.asList(PLACES).indexOf(place));
    }

    /** Every chat size's label, in {@link #WIDTH} order. */
    static String[] sizeLabels() {
        String[] out = new String[WIDTH.length];
        for (int i = 0; i < out.length; i++) out[i] = sizeLabel(i);
        return out;
    }

    static boolean isSide(String pos) {
        return pos.equals("left") || pos.equals("right");
    }

    private static int width(Context c, int size) {
        return Math.round(c.getResources().getDisplayMetrics().widthPixels * WIDTH[Math.max(0, Math.min(3, size))]);
    }

    /** The chat's width inside `within` (a pane beside other streams keeps chat to part of the pane). */
    static int widthIn(View within, Store store) {
        Context c = within.getContext();
        int w = width(c, store.chatArea());
        int pw = within.getWidth();
        if (pw > 0 && pw < c.getResources().getDisplayMetrics().widthPixels * 0.9f) w = Math.min(w, Math.round(pw * 0.4f));
        return w;
    }

    /** A corner chat's height: half of what it sits in (in multi-view, its pane, not the whole screen). */
    private static int height(Context c, View parent) {
        int h = c.getResources().getDisplayMetrics().heightPixels;
        if (parent != null && parent.getHeight() > 0) h = Math.min(h, parent.getHeight() - parent.getPaddingTop() - parent.getPaddingBottom());
        return Math.round(h * CORNER_HEIGHT);
    }

    /**
     * Places `chat` in its FrameLayout. When it's shown at a side and not over the video, `video`
     * gets a margin on that side.
     */
    static void place(View chat, View video, boolean on, boolean overVideo, Store store) {
        boolean column = toColumn(chat, on);
        if (chat instanceof ChatLines) ((ChatLines) chat).fromTop(!column && store.chatPosition().startsWith("top"));
        if (column) {
            chat.setAlpha(1f);
            noChatBeside(video);
            return;
        }
        Context c = chat.getContext();
        String pos = store.chatPosition();
        View parent = chat.getParent() instanceof View ? (View) chat.getParent() : null;
        int w = parent != null ? widthIn(parent, store) : width(c, store.chatArea());
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) chat.getLayoutParams();
        int[] was = lp == null ? null : spot(lp);
        if (lp == null) lp = new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.width = w;
        if (isSide(pos)) {
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            lp.gravity = (pos.equals("left") ? Gravity.START : Gravity.END) | Gravity.TOP;
        } else {
            lp.height = height(c, parent);
            lp.gravity = (pos.startsWith("top") ? Gravity.TOP : Gravity.BOTTOM) | (pos.endsWith("left") ? Gravity.START : Gravity.END);
        }
        lp.setMargins(0, 0, 0, 0); // right at the edges, in a corner as at a side: the panel's own padding keeps the text off them
        if (!java.util.Arrays.equals(was, spot(lp))) chat.setLayoutParams(lp); // laid out again only when it moves
        chat.setAlpha(isSide(pos) || overVideo ? 1f : 0.92f);
        boolean push = on && !overVideo && isSide(pos);
        beside(video, push && pos.equals("left") ? w : 0, push && pos.equals("right") ? w : 0);
    }

    /** Everything that says where a chat sits. */
    private static int[] spot(FrameLayout.LayoutParams lp) {
        return new int[]{lp.width, lp.height, lp.gravity, lp.leftMargin, lp.topMargin, lp.rightMargin, lp.bottomMargin};
    }

    /** The room `video` leaves at its sides. */
    private static void beside(View video, int left, int right) {
        if (video == null) return;
        ViewGroup.MarginLayoutParams v = (ViewGroup.MarginLayoutParams) video.getLayoutParams();
        if (v.leftMargin == left && v.rightMargin == right) return;
        v.leftMargin = left;
        v.rightMargin = right;
        video.setLayoutParams(v);
    }

    /** `video` fills its width again: no chat at its side takes room from it. */
    static void noChatBeside(View video) {
        beside(video, 0, 0);
    }

    /**
     * Keeps a bar along the bottom clear of the chat ({@code on}: chat shows). With the chat drawn over the bar
     * ({@code chatOnTop}) only what the bar says moves aside: its shade runs on behind the chat, instead of ending at it and
     * leaving a strip of bright picture there. A chat in a site's own page is under the bar, which then ends beside it.
     */
    static void keepBarClear(View bar, View within, Store store, boolean on, boolean chatOnTop) {
        if (bar == null) return;
        int[] chat = barMargins(within, store, on), p = place(bar);
        p[0] = chat[0];
        p[1] = chat[1];
        p[2] = chatOnTop ? 1 : 0;
        settle(bar);
    }

    /**
     * The black bars at the picture's {@code left} and {@code right} in a multi-view window (px; 0 for none): a bar
     * along the bottom ends at the picture's edges (owner, 2026-12-23: over the video, not the whole window).
     */
    static void sideInset(View bar, int left, int right) {
        int[] p = place(bar);
        if (p[3] == left && p[4] == right) return;
        p[3] = left;
        p[4] = right;
        settle(bar);
    }

    /**
     * A bar was sized for another window ({@link BarSize}) and set its own side padding again: that's what making room
     * for chat starts from now, and the room it had made is added back.
     */
    static void ownPadding(View bar) {
        if (bar.getTag(R.id.bar_padding) == null) return; // it never made room
        bar.setTag(R.id.bar_padding, bar.getPaddingLeft());
        settle(bar);
    }

    /** What a bar keeps clear of: {chat at its left, at its right, chat drawn over it (1), black bar at its left, at its right}. */
    private static int[] place(View bar) {
        Object p = bar.getTag(R.id.bar_place);
        if (p == null) bar.setTag(R.id.bar_place, p = new int[]{0, 0, 1, 0, 0});
        return (int[]) p;
    }

    /** Gives the bar its margins and side padding, the one place both are set: only when they change. */
    private static void settle(View bar) {
        Object kept = bar.getTag(R.id.bar_padding);
        if (kept == null) bar.setTag(R.id.bar_padding, kept = bar.getPaddingLeft()); // its own, the same at both sides
        int[] p = place(bar), r = barRoom(new int[]{p[0], p[1]}, (Integer) kept, p[2] == 1, new int[]{p[3], p[4]});
        if (bar.getPaddingLeft() != r[2] || bar.getPaddingRight() != r[3]) bar.setPadding(r[2], bar.getPaddingTop(), r[3], bar.getPaddingBottom());
        if (!(bar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) bar.getLayoutParams();
        if (lp.leftMargin == r[0] && lp.rightMargin == r[1]) return; // laid out again only when it moves
        lp.leftMargin = r[0];
        lp.rightMargin = r[1];
        bar.setLayoutParams(lp);
    }

    /**
     * Gives a bar that hasn't been placed yet ({@code lp}: the place it will get) the room {@code like} leaves for chat
     * drawn over it, and its margins: the picture's edges in a multi-view window, and multi-view's key bar under it.
     */
    static void sameRoom(View bar, ViewGroup.MarginLayoutParams lp, View like) {
        if (lp != null && like != null && like.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams from = (ViewGroup.MarginLayoutParams) like.getLayoutParams();
            lp.leftMargin = from.leftMargin;
            lp.rightMargin = from.rightMargin;
            lp.bottomMargin = from.bottomMargin;
        }
        Object own = like == null ? null : like.getTag(R.id.bar_padding);
        if (own == null) return; // it never had to make room
        int l = like.getPaddingLeft() - (Integer) own, r = like.getPaddingRight() - (Integer) own;
        bar.setPadding(bar.getPaddingLeft() + l, bar.getPaddingTop(), bar.getPaddingRight() + r, bar.getPaddingBottom());
    }

    /**
     * {left margin, right margin, left padding, right padding} of a bar with {@code own} padding that leaves {@code chat}
     * {left, right} free and ends at the picture's edges, {@code inset} {left, right} in from the window's. Chat lies
     * over the black bars too, so the two overlap: the bar keeps clear of whichever reaches further in.
     */
    static int[] barRoom(int[] chat, int own, boolean chatOnTop, int[] inset) {
        if (chatOnTop) return new int[]{inset[0], inset[1], own + Math.max(0, chat[0] - inset[0]), own + Math.max(0, chat[1] - inset[1])};
        return new int[]{Math.max(chat[0], inset[0]), Math.max(chat[1], inset[1]), own, own};
    }

    /** {left, right} room bars along the bottom leave, so they stay clear of the chat. */
    private static int[] barMargins(View within, Store store, boolean on) {
        return room(store.chatPosition(), on && !columnOn() ? widthIn(within, store) : 0, true);
    }

    /**
     * {left, right} px of the picture a chat at its side lies over ({@code on}: it shows, over the picture), which the
     * paused sign keeps out of to stay in the middle of what you can see. A corner chat leaves the middle free.
     */
    static int[] sideRoom(View within, Store store, boolean on) {
        return room(store.chatPosition(), on && !columnOn() ? widthIn(within, store) : 0, false);
    }

    /**
     * {left, right} px a chat w px wide (0: none showing) takes at position {@code pos}: one at a side over its whole
     * height; {@code alongBottom}: also one in a bottom corner, which a bar along the bottom would run into.
     */
    static int[] room(String pos, int w, boolean alongBottom) {
        if (w <= 0 || !(isSide(pos) || (alongBottom && pos.startsWith("bottom")))) return new int[]{0, 0};
        return pos.endsWith("left") ? new int[]{w, 0} : new int[]{0, w};
    }
}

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
        if (toColumn(chat, on)) {
            chat.setAlpha(1f);
            noChatBeside(video);
            return;
        }
        Context c = chat.getContext();
        String pos = store.chatPosition();
        View parent = chat.getParent() instanceof View ? (View) chat.getParent() : null;
        int w = parent != null ? widthIn(parent, store) : width(c, store.chatArea()), m = Ui.dp(c, 18);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) chat.getLayoutParams();
        int[] was = lp == null ? null : spot(lp);
        if (lp == null) lp = new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.width = w;
        if (isSide(pos)) {
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            lp.gravity = (pos.equals("left") ? Gravity.START : Gravity.END) | Gravity.TOP;
            lp.setMargins(0, 0, 0, 0);
        } else {
            lp.height = height(c, parent);
            lp.gravity = (pos.startsWith("top") ? Gravity.TOP : Gravity.BOTTOM) | (pos.endsWith("left") ? Gravity.START : Gravity.END);
            lp.setMargins(m, m, m, m);
        }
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

    /** {left, right} margins for bars along the bottom, so they stay clear of the chat. */
    static int[] barMargins(View within, Store store, boolean on) {
        if (!on || columnOn()) return new int[]{0, 0};
        Context c = within.getContext();
        String pos = store.chatPosition();
        int w = widthIn(within, store) + (isSide(pos) ? 0 : Ui.dp(c, 18));
        boolean bottomOrSide = isSide(pos) || pos.startsWith("bottom");
        if (!bottomOrSide) return new int[]{0, 0};
        return pos.endsWith("left") ? new int[]{w, 0} : new int[]{0, w};
    }
}

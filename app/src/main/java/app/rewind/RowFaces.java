package app.rewind;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The round profile pictures in front of a long list's rows (Following), with a red ring round the ones that are live.
 * Such a list has a row for everyone followed, hundreds maybe, so a picture is loaded when its row comes near the
 * screen and let go of when it is far from it. Main thread only.
 */
final class RowFaces {
    /** The picture with the room for its ring, which is always there: going live changes nobody's size. */
    static final int SIZE_DP = 48;
    private static final int RING_DP = 2, ROOM_DP = 3;

    private static final class Face {
        FrameLayout view;
        final GradientDrawable ring = Ui.oval(0);
        String picture = "";
        boolean live;

        ImageView image() {
            return (ImageView) view.getChildAt(1);
        }
    }

    private final Context c;
    private final ScrollView scroll;
    private final ImageLoader images = new ImageLoader();
    private final Map<String, Face> faces = new LinkedHashMap<>(); // in the list's order: the top ones load first
    /** Where the list stood when it was last gone through. */
    private int lookedAt;

    /** {@code list}: what scrolls in {@code scroll}, the rows directly in it. */
    RowFaces(Context c, ScrollView scroll, View list) {
        this.c = c;
        this.scroll = scroll;
        list.addOnLayoutChangeListener((v, x0, y0, x1, y1, ox0, oy0, ox1, oy1) -> look());
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            if (farEnough(lookedAt, y, v.getHeight())) look();
        });
    }

    /** Puts a channel's place in front of a row, with the first letter of its name in it until its picture is there. */
    void addTo(LinearLayout row, String key, String name) {
        Face f = new Face();
        f.view = Ui.face(c, name, SIZE_DP);
        int room = Ui.dp(c, ROOM_DP);
        f.view.setPadding(room, room, room, room);
        f.view.setBackground(f.ring);
        f.view.getChildAt(0).setBackground(Ui.oval(Ui.FACE));
        faces.put(key, f);
        ((LinearLayout.LayoutParams) f.view.getLayoutParams()).setMarginEnd(Ui.dp(c, 12));
        row.addView(f.view, 0);
    }

    /** What a channel's picture is and whether it is live now. Its picture comes with the next {@link #look}. */
    void show(String key, String picture, boolean live) {
        Face f = faces.get(key);
        if (f == null) return;
        f.picture = picture;
        if (f.live == live) return;
        f.live = live;
        f.ring.setStroke(Ui.dp(c, RING_DP), live ? Ui.LIVE : 0); // drawn again, nothing laid out
    }

    /** Loads what is near the screen now and lets go of what is far from it. What already shows is left alone. */
    void look() {
        int height = scroll.getHeight();
        if (faces.isEmpty() || height == 0) return;
        int top = lookedAt = scroll.getScrollY();
        for (Face f : faces.values()) {
            View row = (View) f.view.getParent();
            if (row.getHeight() == 0) continue; // just added: gone through once it has its place
            int far = away(row.getTop(), row.getBottom(), top, top + height);
            ImageView image = f.image();
            if (loads(far, height)) {
                // On the screen without its picture yet: asked again, for what was put off while it was under the edge.
                boolean waits = far == 0 && !f.picture.isEmpty() && image.getDrawable() == null;
                if (waits || ImageLoader.changed(image.getTag(), f.picture)) images.load(f.picture, image, Ui.dp(c, SIZE_DP));
            } else if (goes(far, height) && image.getTag() != null) drop(f);
        }
    }

    private void drop(Face f) {
        images.forget(f.view);
        f.image().setImageDrawable(null);
    }

    /** Its row is gone. */
    void remove(String key) {
        Face f = faces.remove(key);
        if (f != null) images.forget(f.view);
    }

    /** The list is drawn again, or something else in its place. */
    void clear() {
        for (Face f : faces.values()) images.forget(f.view);
        faces.clear();
    }

    /** Back on the screen: the ones that didn't load are tried again. */
    void retry() {
        images.retryMissing();
    }

    void close() {
        faces.clear();
        images.shutdown();
    }

    // ---------------- which ones ----------------

    /** How far a row is from what the screen shows of the list: 0 on it, even in part. */
    static int away(int top, int bottom, int seenTop, int seenBottom) {
        return Math.max(0, Math.max(seenTop - bottom, top - seenBottom));
    }

    /** Within half a screen: there before the row is. */
    static boolean loads(int away, int screen) {
        return away <= screen / 2;
    }

    /** More than two screens off. In between it stays as it is, so going back and forth over an edge loads nothing twice. */
    static boolean goes(int away, int screen) {
        return away > 2 * screen;
    }

    /** Whether the list has moved enough since it was last gone through: not for every frame of a scroll. */
    static boolean farEnough(int from, int to, int screen) {
        return Math.abs(to - from) >= screen / 8;
    }
}

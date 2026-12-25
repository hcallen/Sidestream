package app.rewind;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * A row of category tiles (Search &amp; browse, Home): drawn only when its categories or their pictures change, each
 * tile with its service's badge, saying how many are live in it and how many watch. The counts are
 * {@link CategoryLive}'s, asked for when due.
 */
final class CategoryRow {
    interface Chosen {
        /** {@code ref}: the tile's category, {@link Category#ref}. */
        void category(String ref);
    }

    private final Activity a;
    private final LinearLayout row;
    private final ImageLoader images;
    private final Chosen press, hold;
    /** What the row shows, as "service and name\npicture" each: the same again draws nothing. */
    private List<String> shown = new ArrayList<>();
    /** A tile's counts came in: each tile is set to what's known (the same again draws nothing). */
    private final Runnable countsIn = this::count;

    /** {@code hold}: what holding OK on a tile does; null: the same as a press. */
    CategoryRow(Activity a, LinearLayout row, ImageLoader images, Chosen press, Chosen hold) {
        this.a = a;
        this.row = row;
        this.images = images;
        this.press = press;
        this.hold = hold;
    }

    static List<String> looks(List<Category> categories) {
        List<String> out = new ArrayList<>();
        for (Category c : categories) out.add(c.ref() + "\n" + c.image);
        return out;
    }

    /**
     * Shows these. The same ones again draw nothing; otherwise the highlight stays on the tile it was on, and
     * {@code lost} runs when that one is gone. True when the row was drawn.
     */
    boolean show(List<Category> found, Runnable lost) {
        List<String> looks = looks(found);
        if (looks.equals(shown)) {
            count(); // asked again when due, as on every look at the row
            return false;
        }
        if (looks.size() == shown.size() && row.getChildCount() == shown.size() && Category.refs(found).equals(refs())) {
            // The same tiles: only a picture came in, and only its tile is set.
            for (int i = 0; i < looks.size(); i++) if (!looks.get(i).equals(shown.get(i))) Ui.categoryPicture(row.getChildAt(i), images, found.get(i).image);
            shown = looks;
            count();
            return false;
        }
        View f = a.getCurrentFocus();
        Object held = f != null && f.getParent() == row ? f.getTag() : null;
        shown = looks;
        images.forget(row); // the tiles going: their pictures aren't fetched ahead of the new ones
        row.removeAllViews();
        for (Category c : found) {
            LinearLayout card = tile(a, images, c, press, hold);
            String ref = c.ref();
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(a, Ui.CHANNEL_W), ViewGroup.LayoutParams.WRAP_CONTENT); // a channel tile's size
            lp.rightMargin = Ui.dp(a, 6);
            row.addView(card, lp);
            if (ref.equals(held)) card.requestFocus();
        }
        if (held != null && a.getCurrentFocus() == null && lost != null) lost.run();
        CategoryLive.forget(countsIn); // the tiles that left aren't asked about
        count();
        return true;
    }

    /** A category's tile, saying what's known of it already: {@link #pressed}. */
    static LinearLayout tile(Activity a, ImageLoader images, Category c, Chosen press, Chosen hold) {
        return pressed(Ui.categoryCard(a, images, c, CategoryLive.known(c.ref())), c.ref(), press, hold);
    }

    /** Makes a card a category's tile, tagged with its {@link Category#ref}: what OK does, and holding OK ({@code hold} null: nothing). */
    static LinearLayout pressed(LinearLayout card, String ref, Chosen press, Chosen hold) {
        card.setTag(ref);
        card.setOnClickListener(v -> press.category(ref));
        if (hold != null) card.setOnLongClickListener(v -> {
            hold.category(ref);
            return true;
        });
        return card;
    }

    /**
     * How many are live in each tile's category, and how many watch: as last listed, asked for when that's due. The
     * first {@link CategoryLive#MOST} tiles: a longer row's others say nothing rather than ask about every one.
     */
    void count() {
        if (a.isFinishing() || a.isDestroyed()) return;
        for (int i = 0; i < row.getChildCount() && i < CategoryLive.MOST; i++) {
            View card = row.getChildAt(i);
            Ui.categoryCounts(card, CategoryLive.counts((String) card.getTag(), countsIn));
        }
    }

    /** The categories the row shows, in its order. */
    private List<String> refs() {
        List<String> out = new ArrayList<>();
        for (String look : shown) out.add(look.substring(0, look.indexOf('\n')));
        return out;
    }

    /**
     * Looks up, once and in the background, the pictures of the followed categories shown without one (a saved
     * page's, a backup's); {@code found} runs on the main thread when one was kept, to draw them.
     */
    static void pictures(Store store, List<Category> shown, java.util.concurrent.ExecutorService io, android.os.Handler main, Runnable found) {
        List<String> without = Categories.toPicture(shown, System.currentTimeMillis());
        if (without.isEmpty() || io.isShutdown()) return;
        io.execute(() -> {
            if (Categories.picture(store, without)) main.post(found);
        });
    }

    /** The picture the row shows for this category; "" when it shows none, or not the category. */
    String image(String ref) {
        for (String look : shown) if (look.startsWith(ref + "\n")) return look.substring(ref.length() + 1);
        return "";
    }

    /** The screen is closing, or behind another: nothing waits for counts any more (coming back, {@link #count} asks for what's due). */
    void close() {
        CategoryLive.forget(countsIn);
    }
}

package app.rewind;

import android.app.Activity;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Your groups as cards, each with pictures of who is in it (owner's mock-up, 2026-12-29). OK opens a group ({@link GroupActivity}), holding OK changes it, and the last card makes a new one. */
public final class GroupsActivity extends Activity implements Screens.Told {
    private static final int COLUMNS = 3, GAP_DP = 8, SIDE_DP = 22;
    private static final String NEW = "new";

    private Store store;
    private SideBar side;
    private GridLayout grid;
    private TextView empty;
    private final ImageLoader images = new ImageLoader();
    private final Press.OnTile tileKeys = new Press.OnTile();
    /** What the cards were drawn from: the same again isn't built again. */
    private final RowKeys<View> drawn = new RowKeys<>();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Provider.init(this);
        Ui.fullScreenBg(this);
        store = new Store(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        int pad = Ui.dp(this, SIDE_DP), gap = Ui.dp(this, GAP_DP);
        col.setPadding(pad - gap, pad, pad - gap, pad);
        TextView title = Ui.title(this, "Groups");
        title.setPadding(gap, 0, gap, gap);
        col.addView(title);
        empty = Ui.text(this, Ui.lines("Put channels and categories that belong together in a group",
                "Each group gets its own row on Home and can play in multi-view"), Sp.TEXT, Ui.MUTED, false); // for who has none yet (owner, 2026-12-31)
        empty.setPadding(gap, 0, gap, gap);
        col.addView(empty);
        grid = new GridLayout(this);
        grid.setColumnCount(COLUMNS);
        grid.setClipChildren(false);
        col.addView(grid);
        TileScroll scroll = new TileScroll(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.setFocusable(false);
        scroll.addView(col);
        // The first cards come with the title above them, the others with their own top.
        scroll.showsFrom(y -> grid.getChildCount() > 0 && y < grid.getTop() + grid.getChildAt(0).getBottom() ? 0 : y);
        side = SideBar.secondary(this, () -> {
            fill();
            LiveRefresh.run(this, CategoryLive.first(MainActivity.groupCategories(store.groups(), store.categories())), r -> {
                if (!stopped) fill(); // behind another screen: coming back does
            });
        });
        setContentView(side.wrap(scroll));
        fill();
        grid.getChildAt(0).requestFocus();
    }

    private boolean stopped;

    @Override protected void onStart() {
        super.onStart();
        stopped = false;
    }

    @Override protected void onStop() {
        stopped = true;
        super.onStop();
    }

    /** Back from a group, or from any other screen: only the cards that show something else now are drawn. */
    @Override protected void onRestart() {
        super.onRestart();
        fill();
        images.retryMissing(); // cards that show the same are kept
    }

    @Override public void savedChanged() {
        fill();
    }

    private void fill() {
        List<GroupFace> faces = new ArrayList<>();
        Map<String, Channel> followed = GroupActivity.followed(store);
        List<String> categories = store.categories();
        for (Store.Group g : store.groups()) {
            List<Channel> members = GroupActivity.members(g, followed);
            GroupSort.order(store, members, g.sort, MainActivity.groupVideos);
            List<Category> its = Categories.pictured(store, Store.shownCats(g, categories));
            Map<String, String> art = new HashMap<>();
            for (Category c : its) art.put(c.ref(), c.image);
            // The counts are the ones known: the group's own page asks for them.
            faces.add(new GroupFace(g.name, GroupSort.withCategories(store, members, Category.refs(its), g.sort, MainActivity.groupVideos, CategoryLive::known),
                    art, MainActivity.groupVideos));
        }
        List<List<Object>> looks = new ArrayList<>();
        for (GroupFace f : faces) looks.add(f.look());
        List<Integer> changed = drawn.changed(grid, Collections.emptyList(), looks);
        if (changed != RowKeys.ALL) {
            for (int i : changed) {
                images.forget(grid.getChildAt(i));
                FocusHold.swap(grid, i, card(faces.get(i)), place());
            }
        } else {
            FocusHold.take(grid);
            images.forget(grid);
            grid.removeAllViews();
            for (GroupFace f : faces) grid.addView(card(f), place());
            grid.addView(newCard(), place());
            FocusHold.giveInPlace(grid); // deleted or renamed: the card in its place, not the first one
            empty.setVisibility(faces.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private int cardWidth() {
        return Ui.dp(this, Ui.gridTileDp(this, COLUMNS, SIDE_DP, GAP_DP));
    }

    private GridLayout.LayoutParams place() {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = cardWidth();
        lp.setGravity(Gravity.FILL_VERTICAL);
        int gap = Ui.dp(this, GAP_DP);
        lp.setMargins(gap, gap, gap, gap);
        return lp;
    }

    private View card(GroupFace f) {
        LinearLayout card = Ui.tile(this);
        FrameLayout pictures = pictures(f);
        if (!f.lit) pictures.setAlpha(0.45f); // nobody is live in it
        card.addView(pictures);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6), 0);
        TextView name = Ui.rawText(this, f.name, Sp.NAME, Ui.TEXT, true);
        Ui.scrollWhenFocused(name);
        head.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        for (Service s : f.services.subList(0, Math.min(GroupFace.ICONS, f.services.size()))) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16));
            lp.setMarginStart(Ui.dp(this, 5));
            head.addView(Ui.serviceIcon(this, s), lp);
        }
        card.addView(head);
        SpannableStringBuilder line = new SpannableStringBuilder(f.holds);
        if (f.live > 0) {
            line.append(" · ").append(I18n.f("%s live", String.valueOf(f.live)));
            line.setSpan(new android.text.style.ForegroundColorSpan(Ui.LIVE), f.holds.length() + 3, line.length(), 0);
        }
        TextView holds = Ui.rawText(this, "", Sp.SMALL, Ui.MUTED, false);
        holds.setText(line);
        holds.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2));
        Ui.scrollWhenFocused(holds);
        card.addView(holds);
        card.setTag(GroupFace.tag(f.name));
        card.setOnClickListener(v -> GroupActivity.open(this, f.name));
        card.setOnLongClickListener(v -> {
            Store.Group g = store.group(f.name);
            if (g != null) Ui.editGroup(this, store, g, this::fill); // the menu goes back to the card by itself
            return true;
        });
        return card;
    }

    /** Up to three pictures side by side: a large one, and the others one above the other at its right. With none, the group's icon. */
    private FrameLayout pictures(GroupFace f) {
        FrameLayout frame = Ui.tileFrame(this);
        int w = cardWidth() - 2 * Ui.dp(this, 5), h = w * 9 / 16, gap = Ui.dp(this, 2), n = f.pictures.size();
        frame.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        if (n == 0) {
            ImageView none = new ImageView(this);
            none.setImageDrawable(Icons.drawable(this, Icons.FOLDER, 34));
            none.setScaleType(ImageView.ScaleType.CENTER);
            frame.addView(none, new FrameLayout.LayoutParams(-1, -1));
        }
        int large = n == 1 ? w : (w - gap) * 2 / 3, small = (h - gap) / 2;
        for (int i = 0; i < n; i++) {
            FrameLayout.LayoutParams lp = i == 0 ? new FrameLayout.LayoutParams(large, h)
                    : new FrameLayout.LayoutParams(w - large - gap, n == 2 ? h : small, (i == 1 ? Gravity.TOP : Gravity.BOTTOM) | Gravity.END);
            GroupFace.Picture p = f.pictures.get(i);
            FrameLayout place = new FrameLayout(this);
            // Whose it is, until the picture is there (or where there is none).
            place.addView(Ui.initial(this, p.name, i == 0 ? 40 : 22), new FrameLayout.LayoutParams(-1, -1));
            ImageView picture = Ui.tilePicture(this);
            int wide = p.stream ? Math.max(lp.width, lp.height * 16 / 9) : lp.width; // past the sides of its place, which cuts it
            place.addView(picture, new FrameLayout.LayoutParams(wide, lp.height, Gravity.CENTER));
            if (!p.url.isEmpty()) images.load(p.url, picture, wide);
            frame.addView(place, lp);
        }
        return frame;
    }

    private View newCard() {
        LinearLayout card = Ui.tile(this);
        card.setBackground(Ui.dashedBg(this));
        card.setGravity(Gravity.CENTER);
        card.setMinimumHeight(cardWidth() * 9 / 16);
        ImageView add = new ImageView(this);
        add.setImageDrawable(Icons.drawable(this, Icons.ADD, 28));
        card.addView(add);
        TextView words = Ui.text(this, "New group", Sp.TEXT, Ui.TEXT, true);
        words.setGravity(Gravity.CENTER);
        words.setPadding(0, Ui.dp(this, 8), 0, 0);
        card.addView(words);
        card.setTag(NEW);
        card.setOnClickListener(v -> Ui.newGroup(this, store, name -> GroupActivity.open(this, name)));
        return card;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (Sheet.key(this, e)) return true;
        if (side.secondaryKey(e)) return true;
        if (tileKeys.key(this, e)) return true;
        return super.dispatchKeyEvent(e);
    }

    @Override protected void onDestroy() {
        images.shutdown();
        super.onDestroy();
    }
}

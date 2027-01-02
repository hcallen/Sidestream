package app.rewind;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Your groups, a row each, as the Groups tab of Change stream lists them (owner, 2027-01-01; cards with large pictures before).
 * OK opens a group ({@link GroupActivity}), holding OK changes it, and the last row makes a new one.
 */
public final class GroupsActivity extends Activity implements Screens.Told {
    private static final int SIDE_DP = 22;

    private Store store;
    private SideBar side;
    private LinearLayout list;
    private TextView empty;
    private final ImageLoader images = new ImageLoader();
    private final Press.OnTile tileKeys = new Press.OnTile();
    /** What the rows were drawn from: the same again isn't built again. */
    private final RowKeys<View> drawn = new RowKeys<>();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Provider.init(this);
        Ui.fullScreenBg(this);
        store = new Store(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, SIDE_DP), gap = Ui.dp(this, 8);
        col.setPadding(pad, pad, pad, pad);
        TextView title = Ui.title(this, "Groups");
        title.setPadding(0, 0, 0, 2 * gap);
        col.addView(title);
        empty = Ui.text(this, Ui.lines("Put channels and categories that belong together in a group",
                "Each group gets its own row on Home and can play in multi-view"), Sp.TEXT, Ui.MUTED, false); // for who has none yet (owner, 2026-12-31)
        empty.setPadding(0, 0, 0, 2 * gap);
        col.addView(empty);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list);
        TileScroll scroll = new TileScroll(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.setFocusable(false);
        scroll.addView(col);
        // The first row comes with the title above it, the others with their own top.
        scroll.showsFrom(y -> list.getChildCount() > 0 && y < list.getTop() + list.getChildAt(0).getBottom() ? 0 : y);
        side = SideBar.secondary(this, () -> {
            fill();
            LiveRefresh.run(this, CategoryLive.first(MainActivity.groupCategories(store.groups(), store.categories())), r -> {
                if (!stopped) fill(); // behind another screen: coming back does
            });
        });
        setContentView(side.wrap(scroll));
        fill();
        list.getChildAt(0).requestFocus();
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

    /** Back from a group, or from any other screen: only the rows that show something else now are drawn. */
    @Override protected void onRestart() {
        super.onRestart();
        fill();
        images.retryMissing(); // rows that show the same are kept
    }

    @Override public void savedChanged() {
        fill();
    }

    private void fill() {
        List<GroupFace> groups = new ArrayList<>();
        Map<String, Channel> followed = GroupActivity.followed(store);
        List<String> categories = store.categories();
        Function<Channel, String> picture = Ui.avatars(store);
        Map<String, Long> known = LastLive.known(store);
        for (Store.Group g : store.groups()) {
            List<Channel> members = GroupActivity.members(g, followed);
            GroupSort.order(store, members, g.sort, MainActivity.groupVideos, known);
            List<Category> its = Categories.pictured(store, Store.shownCats(g, categories));
            Map<String, String> art = new HashMap<>();
            for (Category c : its) art.put(c.ref(), c.image);
            // The counts are the ones known: the group's own page asks for them.
            groups.add(new GroupFace(g.name, GroupSort.withCategories(store, members, Category.refs(its), g.sort, MainActivity.groupVideos, known, CategoryLive::known),
                    c -> GroupSort.category(c) == null ? picture.apply(c) : J.first(art.get(GroupSort.category(c)), "")));
        }
        List<List<Object>> looks = new ArrayList<>();
        for (GroupFace g : groups) looks.add(g.look());
        List<Integer> changed = drawn.changed(list, Collections.emptyList(), looks);
        if (changed != RowKeys.ALL) {
            for (int i : changed) {
                images.forget(list.getChildAt(i));
                FocusHold.swap(list, i, row(groups.get(i)), Sheet.rowParams(this));
            }
        } else {
            FocusHold.take(list);
            images.forget(list);
            list.removeAllViews();
            for (GroupFace g : groups) list.addView(row(g), Sheet.rowParams(this));
            list.addView(newRow(), Sheet.rowParams(this));
            FocusHold.giveInPlace(list); // deleted or renamed: the row in its place, not the first one
            empty.setVisibility(groups.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private View row(GroupFace g) {
        View row = Sheet.option(this, Sheet.Row.group(images, g.name, g.says, g.faces, null).large());
        row.setTag(GroupFace.tag(g.name));
        row.setOnClickListener(v -> GroupActivity.open(this, g.name));
        row.setOnLongClickListener(v -> {
            Store.Group now = store.group(g.name);
            if (now != null) Ui.editGroup(this, store, now, this::fill); // the menu goes back to the row by itself
            return true;
        });
        return row;
    }

    private View newRow() {
        View row = Sheet.option(this, new Sheet.Row("➕  " + I18n.t("New group"), null, null, true).named().large());
        row.setTag("new");
        row.setOnClickListener(v -> Ui.newGroup(this, store, name -> GroupActivity.open(this, name)));
        return row;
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

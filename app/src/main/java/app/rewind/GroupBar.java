package app.rewind;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** Shared group actions on Home and the Groups screen. */
final class GroupBar {
    private GroupBar() {
    }

    static TextView iconPill(Activity a, String icon) {
        TextView tv = Ui.text(a, "", 12, Ui.TEXT, true);
        tv.setGravity(android.view.Gravity.CENTER);
        tv.setSingleLine(true);
        Ui.evenLines(tv); // as tall with its name (and its ▾) as with only its icon: the rows under it stay put
        tv.setPadding(Ui.dp(a, 12), Ui.dp(a, 5), Ui.dp(a, 12), Ui.dp(a, 5));
        Ui.chip(tv, Ui.ACCENT, false, false);
        if (icon != null) {
            tv.setCompoundDrawablesRelative(Icons.drawable(a, icon, 16), null, null, null);
            tv.setCompoundDrawablePadding(0);
            tv.setCompoundDrawableTintList(tv.getTextColors());
        }
        return tv;
    }

    /** The filter that says which service is shown (null: all), with its icon. */
    static TextView servicePill(Activity a, Service service, View.OnClickListener action) {
        return servicePill(a, service, (service == null ? I18n.t("All services") : service.label) + " ▾", action);
    }

    static TextView servicePill(Activity a, Service service, String label, View.OnClickListener action) {
        TextView pill = action(a, Icons.TV, label, service != null, action);
        ServiceIcons.applyFilterIcon(pill, service, 16);
        return pill;
    }

    /** A pill that's only its icon until it's highlighted. */
    static TextView action(Activity a, String icon, String label, boolean active, View.OnClickListener action) {
        TextView pill = iconPill(a, icon);
        CompactChip.action(pill, label, active);
        return inBar(pill, action);
    }

    private static TextView inBar(TextView pill, View.OnClickListener action) {
        pill.setOnClickListener(action);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(pill.getContext(), 8);
        pill.setLayoutParams(lp);
        return pill;
    }

    /** A pill that always says what it is, beside its icon (the group shown). */
    static TextView named(Activity a, String icon, String label, View.OnClickListener action) {
        TextView pill = iconPill(a, icon);
        CompactChip.active(pill, true);
        pill.setText("  " + label);
        return inBar(pill, action);
    }

    /** The Sort pill, on a group and on the Following list: the order's name (not yet translated), lit when it isn't the usual one. */
    static TextView sortPill(Activity a, String order, boolean changed, View.OnClickListener open) {
        return action(a, Icons.SORT, I18n.f("Sort: %s", I18n.t(order)) + " ▾", changed, open);
    }

    static int randomIndex(int size) {
        return java.util.concurrent.ThreadLocalRandom.current().nextInt(size);
    }

    static void add(Activity a, LinearLayout bar, Store store, Store.Group g, boolean several,
                    List<Channel> together, List<GroupCard> choices, Runnable refresh) {
        if (several) bar.addView(sortPill(a, GroupSort.label(g.sort), !GroupSort.DEFAULT.equals(g.sort), v -> Ui.sortGroup(a, v, store, g, refresh)));
        bar.addView(action(a, Icons.EDIT, I18n.t("Edit") + " ▾", false, v -> Ui.editGroup(a, store, g, refresh)));
        if (GroupCard.multi(together.size())) bar.addView(action(a, Icons.GRID, I18n.t("Multi-view"), false,
                v -> MultiView.openChannels(a, together, store.multiFocus())));
        if (choices.size() > 1) bar.addView(action(a, Icons.DICE, I18n.t("Random"), false, v -> {
            GroupCard pick = choices.get(randomIndex(choices.size()));
            if (pick.video == null) Ui.openLive(a, pick.channel, store);
            else Ui.openVideo(a, pick.video, store);
        }));
    }
}

package app.rewind;

import android.view.View;
import android.widget.TextView;

/** An action's accessible name stays available when the remote moves away. */
final class CompactChip implements View.OnFocusChangeListener {
    private final String expanded;

    CompactChip(String name) {
        expanded = "  " + name;
    }

    /** A chip with its icon ({@link GroupBar#iconPill}): its name shows beside it while it's highlighted. */
    static void action(TextView chip, String name, boolean active) {
        active(chip, active);
        bind(chip, name);
    }

    static void active(TextView chip, boolean active) {
        if (chip.isSelected() != active) {
            chip.setSelected(active);
            Ui.chip(chip, Ui.ACCENT, active, false);
            chip.setCompoundDrawableTintList(chip.getTextColors());
        }
    }

    private static void bind(TextView chip, String name) {
        if (name.equals(chip.getContentDescription())
                && chip.getOnFocusChangeListener() instanceof CompactChip) return;
        chip.setContentDescription(name);
        chip.setSingleLine(true);
        if (chip.getCompoundDrawablePadding() != 0) chip.setCompoundDrawablePadding(0);
        CompactChip listener = new CompactChip(name);
        chip.setOnFocusChangeListener(listener);
        listener.onFocusChange(chip, chip.hasFocus());
    }

    String display(boolean focused) {
        return focused ? expanded : "";
    }

    @Override public void onFocusChange(View view, boolean focused) {
        TextView chip = (TextView) view;
        String next = display(focused);
        if (!next.contentEquals(chip.getText())) chip.setText(next);
    }
}

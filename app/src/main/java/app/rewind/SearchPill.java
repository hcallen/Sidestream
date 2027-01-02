package app.rewind;

import android.app.Activity;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A search box that is a pill at rest, lit while something is searched for: the highlight coming to it opens the box in
 * its place, and the highlight leaving closes it again. Search &amp; browse has one, and a menu's pills can
 * ({@link Sheet.Filter#find}). OK in the box opens the keyboard.
 */
final class SearchPill {
    final TextView chip;
    final EditText field;

    /** {@code open}: told when the box takes the pill's place, and when the pill is back (null: nobody). */
    SearchPill(Activity a, String hint, String name, int textSize, java.util.function.Consumer<Boolean> open) {
        field = Ui.textBox(a, hint, textSize, 2, 12, 6);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setShowSoftInputOnFocus(false);
        field.setOnClickListener(v -> showKeyboard());
        field.setCompoundDrawablesRelative(Icons.drawable(a, Icons.SEARCH, 18), null, null, null);
        field.setCompoundDrawablePadding(Ui.dp(a, 6));
        field.setVisibility(View.GONE);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                lit();
            }
        });
        chip = GroupBar.iconPill(a, Icons.SEARCH);
        chip.setContentDescription(I18n.t(name));
        chip.setOnFocusChangeListener((v, focused) -> {
            if (focused) focus();
        });
        chip.setOnClickListener(v -> focus());
        field.setOnFocusChangeListener((v, focused) -> {
            if (focused) return;
            lit();
            field.setVisibility(View.GONE);
            chip.setVisibility(View.VISIBLE);
            if (open != null) open.accept(false);
        });
        opened = open;
    }

    private final java.util.function.Consumer<Boolean> opened;

    /** Puts both in a row, the one in the other's place. */
    void addTo(LinearLayout row, LinearLayout.LayoutParams pill, LinearLayout.LayoutParams box) {
        row.addView(chip, pill);
        row.addView(field, box);
    }

    /** Opens the box, with the highlight in it. */
    void focus() {
        if (opened != null && !isOpen()) opened.accept(true);
        field.setVisibility(View.VISIBLE);
        field.requestFocus();
        chip.setVisibility(View.GONE);
    }

    boolean isOpen() {
        return field.getVisibility() == View.VISIBLE;
    }

    void showKeyboard() {
        InputMethodManager imm = (InputMethodManager) field.getContext().getSystemService(Activity.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(field, 0);
    }

    /** What is searched for; "": nothing. */
    String query() {
        return field.getText().toString().trim();
    }

    private void lit() {
        CompactChip.active(chip, !query().isEmpty());
    }
}

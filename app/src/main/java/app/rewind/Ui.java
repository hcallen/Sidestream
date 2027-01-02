package app.rewind;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** Shared look: colours, cards and rows built in code (no XML layouts). */
final class Ui {
    static final int BG = 0xFF0E1012;
    static final int CARD = 0xFF1B1F22;
    static final int CARD_FOCUS = 0xFF2A3035;
    static final int ACCENT = 0xFF5EE37A;
    static final int TEXT = 0xFFF2F4F5;
    static final int MUTED = 0xFF9AA3A8;
    static final int LIVE = 0xFFE5383B;
    /** Something that should be going and isn't: a stream that's buffering, or late. */
    static final int LOADING = 0xFFEBC16B, WAIT = 0xFFFFB454;
    /** Docked menus: Home's menu and Settings' sections. */
    static final int PANEL = 0xFF0A0C0D;
    /** Settings' section list: a step lighter than the main menu (PANEL) beside it, so the two read apart. */
    static final int SECTION_PANEL = 0xFF171B1E;
    /** The light a panel's edge catches, and the shadow it throws on what is beside it (owner, 2026-12-29: a bit of depth). */
    static final int EDGE = 0xFF2A3035, SHADE = 0x80000000;

    /**
     * What a docked menu or the page beside one lies on: {@code color} (0: nothing of its own), the shadow of the panel
     * left of it ({@code shaded}), and its own right edge ({@code edge}). Drawn with the view, so nothing moves or is drawn again for it.
     */
    static android.graphics.drawable.Drawable paneBg(Context c, int color, boolean shaded, boolean edge) {
        java.util.List<android.graphics.drawable.Drawable> of = new java.util.ArrayList<>();
        if (color != 0) of.add(new android.graphics.drawable.ColorDrawable(color));
        int shade = of.size();
        if (shaded) of.add(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{SHADE, 0}));
        int line = of.size();
        if (edge) of.add(new android.graphics.drawable.ColorDrawable(EDGE));
        android.graphics.drawable.LayerDrawable d = new android.graphics.drawable.LayerDrawable(of.toArray(new android.graphics.drawable.Drawable[0]));
        if (shaded) {
            d.setLayerGravity(shade, Gravity.LEFT | Gravity.FILL_VERTICAL);
            d.setLayerWidth(shade, dp(c, 14));
        }
        if (edge) {
            d.setLayerGravity(line, Gravity.RIGHT | Gravity.FILL_VERTICAL);
            d.setLayerWidth(line, dp(c, 1));
        }
        return d;
    }

    /** A thin line between two parts of a list on that panel. */
    static final int RULE = 0xFF3A4147;
    /** Text and icons on the accent (or another light fill). */
    static final int INK = 0xFF0B0D0E;
    /** Behind a label on a picture ("In progress", a planned time): dark, whatever the picture. */
    static final int LABEL = 0xCC000000;
    /** What floats over a playing picture (a stream's bar, a menu): it lets just enough through to belong to it, and little enough to read on. */
    static final int FLOAT = 0xF8101316;

    static final int WIDE_W = 216; // dp, 16:9 cards
    static final int CHANNEL_W = 136; // dp, round avatar cards

    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        return rawText(c, I18n.t(s), sp, color, bold);
    }

    /** Whether the on-screen keyboard is up (Android 11+ says so; before that, false). */
    static boolean keyboardShowing(Activity a) {
        if (android.os.Build.VERSION.SDK_INT < 30) return false;
        android.view.WindowInsets in = a.getWindow().getDecorView().getRootWindowInsets();
        return in != null && in.isVisible(android.view.WindowInsets.Type.ime());
    }

    static void hideKeyboard(View box) {
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager) box.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(box.getWindowToken(), 0);
    }

    /**
     * A text box's keyboard action. Back on the Fire TV's keyboard sends the box "Previous" and leaves the rest to it:
     * Android would move focus backward out of the box (often into the side menu), which is what closed the keyboard.
     * Instead the box keeps focus, the keyboard is closed here and {@code closedByBack} (may be null) runs.
     */
    static void onKeyboardAction(TextView field, Runnable closedByBack, TextView.OnEditorActionListener action) {
        field.setOnEditorActionListener((v, id, e) -> {
            if (closedByBack(id)) {
                hideKeyboard(field);
                if (closedByBack != null) closedByBack.run();
                return true;
            }
            return action.onEditorAction(v, id, e);
        });
    }

    /**
     * A box for something to enter (a name) rather than look for: its keyboard's key closes the keyboard and runs
     * {@code entered}, the highlight staying in the box.
     */
    static void onEntered(TextView field, Runnable entered) {
        onKeyboardAction(field, null, (v, id, e) -> {
            if (e != null && e.getAction() != android.view.KeyEvent.ACTION_DOWN) return true; // a real Enter key: once, as it goes down
            hideKeyboard(v); // first: entered may draw the screen again, without this box
            entered.run();
            return true; // handled here, or Android would move the highlight on, onto the first name
        });
    }

    static boolean closedByBack(int actionId) {
        return actionId == android.view.inputmethod.EditorInfo.IME_ACTION_PREVIOUS;
    }

    /**
     * Shows a text unless it already does: setText lays the screen out again even for the same words (a clock that
     * ticks faster than its text changes). True when it changed.
     */
    static boolean setText(TextView t, CharSequence s) {
        if (android.text.TextUtils.equals(t.getText(), s)) return false;
        t.setText(s);
        return true;
    }

    /** Like {@link #text}, without translating — for user-authored names and stream titles. */
    static TextView rawText(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TriText(c);
        t.setText(s == null ? "" : s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** A text whose **marked words** are bold ({@code all}: all of it). */
    static CharSequence bold(String marked, boolean all) {
        android.text.SpannableStringBuilder out = new android.text.SpannableStringBuilder();
        boldParts(marked, all, (part, bold) -> {
            int at = out.length();
            out.append(part);
            if (bold) out.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), at, out.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        });
        return out;
    }

    /** Its pieces in order, without the marks, and whether each is bold. */
    static void boldParts(String marked, boolean all, java.util.function.BiConsumer<String, Boolean> each) {
        String[] parts = marked.split("\\*\\*", -1);
        for (int i = 0; i < parts.length; i++) each.accept(parts[i], all || i % 2 == 1);
    }

    /** What the remote's keys do here, each key in bold white ({@link KeyHints}). */
    static TextView keys(Context c, String hint, float sp, int color, boolean bold) {
        TextView t = rawText(c, "", sp, color, bold);
        t.setText(KeyHints.of(hint));
        return t;
    }

    static GradientDrawable rounded(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    /** A one-line text box as every screen has it; what it is for, its keyboard, and who hears what's typed are the caller's. */
    static android.widget.EditText textBox(Context c, String hint, float size, int strokeDp, int sideDp, int topDp) {
        android.widget.EditText t = new android.widget.EditText(c);
        t.setHint(I18n.t(hint));
        t.setHintTextColor(MUTED);
        t.setTextColor(TEXT);
        t.setTextSize(size);
        t.setSingleLine(true);
        t.setBackground(fieldBg(c, CARD, strokeDp));
        t.setPadding(dp(c, sideDp), dp(c, topDp), dp(c, sideDp), dp(c, topDp));
        return t;
    }

    /** A text box's background: its fill, with an accent outline (strokeDp wide) while it has focus. */
    static StateListDrawable fieldBg(Context c, int fill, int strokeDp) {
        return ringBg(c, fill, fill, strokeDp, 10);
    }

    /** Card background that shows an accent ring when focused. */
    static StateListDrawable cardBg(Context c) {
        return ringBg(c, CARD, CARD_FOCUS, 3, 10);
    }

    private static final int[] FOCUSED = {android.R.attr.state_focused}, SELECTED = {android.R.attr.state_selected}, ANY = {};

    /** Colours that follow focus: {@code focused} while focused, {@code selected} while selected (the open section), else {@code normal}. */
    static ColorStateList stateColors(int focused, int selected, int normal) {
        return new ColorStateList(new int[][]{FOCUSED, SELECTED, ANY}, new int[]{focused, selected, normal});
    }

    /** A menu entry's text and icon colours (Home's menu, Settings' sections, buttons): dark on the accent while focused. */
    static ColorStateList menuColors() {
        return menuColors(TEXT);
    }

    /** The same, {@code normal} while it is neither highlighted nor the open one. */
    static ColorStateList menuColors(int normal) {
        return stateColors(INK, ACCENT, normal);
    }

    /** A menu entry's background (Home's menu, Settings' sections): solid accent while focused; the open section a card. */
    static StateListDrawable menuBg(Context c, int selectedFill) {
        StateListDrawable s = new StateListDrawable();
        s.addState(FOCUSED, rounded(ACCENT, dp(c, 12)));
        s.addState(SELECTED, rounded(selectedFill, dp(c, 12)));
        s.addState(ANY, rounded(0x00000000, dp(c, 12)));
        return s;
    }

    /** A row's background (Settings rows): a card, lighter with an accent ring while focused. */
    static StateListDrawable rowBg(Context c) {
        return ringBg(c, CARD, CARD_FOCUS, 3, 12);
    }

    /** A menu row's background: nothing, and that same highlight while focused. */
    static StateListDrawable optionBg(Context c) {
        return ringBg(c, 0, CARD_FOCUS, 3, 12);
    }

    /** Text boxes, cards and rows: {@code fill}, turning {@code focusFill} with an accent ring (strokeDp wide) while focused. */
    private static StateListDrawable ringBg(Context c, int fill, int focusFill, int strokeDp, int radiusDp) {
        return focusBg(focusRing(c, focusFill, strokeDp, radiusDp), rounded(fill, dp(c, radiusDp)));
    }

    static GradientDrawable focusRing(Context c, int fill, int strokeDp, int radiusDp) {
        GradientDrawable on = rounded(fill, dp(c, radiusDp));
        on.setStroke(dp(c, strokeDp), ACCENT);
        return on;
    }

    static StateListDrawable focusBg(android.graphics.drawable.Drawable focused, android.graphics.drawable.Drawable otherwise) {
        StateListDrawable s = new StateListDrawable();
        s.addState(FOCUSED, focused);
        s.addState(ANY, otherwise);
        return s;
    }

    /** A screen's title: the same size and colour on every screen (Settings' sections, Stats, Phone & computer, sign-in). */
    static TextView title(Context c, String en) {
        return text(c, en, Sp.TITLE, TEXT, true);
    }

    /**
     * What a setting or a menu row is set to: green only for On, so that green always means the highlight, what is
     * chosen, or something switched on (owner, 2026-12-29); anything else grey, and the "›" after it always.
     */
    static TextView value(Context c, String en, float sp) {
        TextView t = text(c, en, sp, valueColor(en), true);
        CharSequence shown = t.getText();
        int arrow = shown.toString().lastIndexOf('›');
        if (arrow > 0 && t.getCurrentTextColor() != MUTED) {
            android.text.SpannableString s = new android.text.SpannableString(shown);
            s.setSpan(new android.text.style.ForegroundColorSpan(MUTED), arrow, arrow + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            t.setText(s);
        }
        return t;
    }

    /** A setting's switch, the website's too ({@code input.sw}): green with its knob at the end while on, else grey. */
    static View onOff(Context c, boolean on) {
        int w = dp(c, 40), h = dp(c, 23), gap = dp(c, 3), knob = h - 2 * gap;
        android.graphics.drawable.LayerDrawable d = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                rounded(on ? ACCENT : SWITCH_OFF, h / 2), oval(on ? INK : KNOB_OFF)});
        d.setLayerInset(1, on ? w - gap - knob : gap, gap, on ? gap : w - gap - knob, gap);
        View v = new View(c);
        v.setBackground(d);
        v.setContentDescription(I18n.t(on ? "On" : "Off"));
        v.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        return v;
    }

    private static final int SWITCH_OFF = 0xFF3A4145, KNOB_OFF = 0xFFC4CBD0;
    /** The most room (dp) a setting's choices may take beside its name. */
    private static final int SEGMENTS_W = 250;

    /**
     * Two or three short choices side by side, the current one on green; null where there are more, or where their
     * words are too long in the TV's language (their row then says the current one, and opens a list).
     */
    static View segments(Context c, String[] names, int current) {
        if (names.length < 2 || names.length > 3) return null;
        LinearLayout track = new LinearLayout(c);
        int pad = dp(c, 3);
        track.setPadding(pad, pad, pad, pad);
        track.setBackground(rounded(BG, dp(c, 10)));
        for (int i = 0; i < names.length; i++) {
            TextView t = text(c, names[i], Sp.SMALL, i == current ? INK : MUTED, true);
            t.setSingleLine(true);
            t.setPadding(dp(c, 11), dp(c, 5), dp(c, 11), dp(c, 5));
            if (i == current) t.setBackground(rounded(ACCENT, dp(c, 8)));
            track.addView(t);
        }
        int free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        track.measure(free, free);
        if (track.getMeasuredWidth() > dp(c, SEGMENTS_W)) return null;
        track.setContentDescription(I18n.t(names[current])); // a screen reader says what is set, not all there is
        for (int i = 0; i < names.length; i++) track.getChildAt(i).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return track;
    }

    /** {@link #value}'s colour, for a value in English or already in the TV's language; "On · 1.5× until …" is on too. */
    static int valueColor(String en) {
        String word = en.endsWith(" ›") ? en.substring(0, en.length() - 2) : en;
        int more = word.indexOf(" · ");
        if (more > 0) word = word.substring(0, more);
        return word.equals("On") || word.equals(I18n.t("On")) ? ACCENT : MUTED;
    }

    /** The small upper-case label over a group of rows (Settings, menu sheets). */
    static TextView caps(Context c, String en) {
        TextView t = rawText(c, I18n.upper(en), Sp.SMALL, MUTED, true);
        t.setLetterSpacing(0.1f);
        return t;
    }

    /** Text on a filled colour: dark on the light ones (the accent, Kick, Rumble), else white. */
    static int inkOn(int fill) {
        if (fill == ACCENT) return INK;
        for (Service s : Service.values()) if (s.color == fill) return s.textColor;
        return 0xFFFFFFFF;
    }

    /** Buttons and chips: a pill filled with {@code focusFill} while focused, {@code idle} otherwise. */
    private static StateListDrawable pillBg(Context c, int focusFill, GradientDrawable idle) {
        StateListDrawable s = new StateListDrawable();
        s.addState(FOCUSED, rounded(focusFill, dp(c, 22)));
        s.addState(ANY, idle);
        return s;
    }

    /**
     * A filter chip, the same on Home, in Search and in menus: filled with its colour while focused; the chosen one
     * ringed and written in its colour; the others plain (tintIdle: a faint ring in their colour).
     */
    static void chip(TextView t, int color, boolean active, boolean tintIdle) {
        Context c = t.getContext();
        GradientDrawable idle = rounded(active ? CARD_FOCUS : CARD, dp(c, 22));
        if (active) idle.setStroke(dp(c, 2), color);
        else if (tintIdle) idle.setStroke(dp(c, 1), (color & 0x00FFFFFF) | 0x77000000);
        t.setBackground(pillBg(c, color, idle));
        t.setTextColor(stateColors(inkOn(color), active ? color : TEXT, active ? color : TEXT));
        t.setFocusable(true);
        t.setClickable(true);
    }

    static void makeFocusable(View v) {
        v.setFocusable(true);
        v.setFocusableInTouchMode(false);
        v.setClickable(true);
        View.OnFocusChangeListener lines = scrollsLines(v);
        v.setOnFocusChangeListener((view, has) -> {
            view.animate().scaleX(has ? FOCUS_SCALE : 1f).scaleY(has ? FOCUS_SCALE : 1f).setDuration(120).start();
            lines.onFocusChange(view, has);
        });
    }

    /** While {@code v} is focused its cut-short lines ({@link #scrollWhenFocused}) scroll by. */
    static View.OnFocusChangeListener scrollsLines(View v) {
        // Focus often moves several times during layout or a held arrow. Only start the
        // marquee after it settles, and avoid measuring short lines a second time.
        Runnable marquee = () -> {
            if (v.isFocused() && v.isShown()) scrollLines(v, true);
        };
        return (view, has) -> {
            view.removeCallbacks(marquee);
            if (has) view.postDelayed(marquee, 500);
            else scrollLines(view, false);
        };
    }

    /** A line that never has the focus itself (a menu's title) scrolls by once it is up, if it is cut short. */
    static void scrollOnceShown(TextView t) {
        scrollWhenFocused(t);
        t.postDelayed(() -> {
            if (t.isShown()) scrollLines(t, true);
        }, 1000);
    }

    private static final Object SCROLLS = "scrolls";

    /** Times a long title scrolls by: enough to read it. Going on for good would redraw the whole screen for good. */
    static final int SCROLL_TIMES = 3;

    /** A one-line text that, when its card is focused, scrolls sideways so all of it can be read. */
    static void scrollWhenFocused(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setHorizontalFadingEdgeEnabled(true);
        t.setFadingEdgeLength(dp(t.getContext(), 14));
        t.setMarqueeRepeatLimit(SCROLL_TIMES);
        t.setTag(SCROLLS);
    }

    /** Keeps every line the same height: emoji and other scripts would otherwise make a tile taller than its neighbours. */
    static void evenLines(TextView t) {
        if (android.os.Build.VERSION.SDK_INT >= 28) t.setFallbackLineSpacing(false);
    }

    /** A one-line text moves sideways (Android's marquee), or is cut short with "…" again. */
    static void marquee(TextView t, boolean on) {
        t.setEllipsize(on ? TextUtils.TruncateAt.MARQUEE : TextUtils.TruncateAt.END);
        t.setSelected(on); // a marquee runs while selected
    }

    private static void scrollLines(View v, boolean on) {
        if (v.getTag() == SCROLLS && v instanceof TextView) {
            TextView t = (TextView) v;
            android.text.Layout layout = t.getLayout();
            if (on && layout != null && layout.getLineCount() == 1 && layout.getEllipsisCount(0) == 0
                    && layout.getLineWidth(0) <= t.getWidth() - t.getCompoundPaddingLeft() - t.getCompoundPaddingRight()) return;
            marquee(t, on);
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) scrollLines(g.getChildAt(i), on);
        }
    }

    static TextView button(Context c, String label) {
        TextView b = text(c, label, Sp.TEXT, TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 18), dp(c, 8), dp(c, 18), dp(c, 8));
        b.setBackground(pillBg(c, ACCENT, rounded(CARD_FOCUS, dp(c, 22))));
        b.setFocusable(true);
        b.setClickable(true);
        b.setTextColor(menuColors()); // follows focus by itself: a caller's own focus listener can't undo it
        return b;
    }

    /** A button with a small icon before its label; the icon turns dark with the text when focused. */
    static TextView button(Context c, String label, String icon) {
        TextView b = button(c, label);
        b.setCompoundDrawablesRelative(Icons.drawable(c, icon, 18), null, null, null);
        b.setCompoundDrawablePadding(dp(c, 7));
        b.setCompoundDrawableTintList(menuColors());
        b.setPadding(dp(c, 14), dp(c, 8), dp(c, 18), dp(c, 8));
        return b;
    }

    /** A titled horizontal row. Cards go into the returned LinearLayout; the title's line has room at its right for the row's buttons (Home). */
    static LinearLayout row(Context c, LinearLayout parent, String title) {
        return namedRow(c, parent, I18n.t(title));
    }

    /** The same under a title that is shown as it is (a group's name). */
    static LinearLayout namedRow(Context c, LinearLayout parent, String title) {
        TextView t = rawText(c, title, Sp.NAME, TEXT, true);
        t.setPadding(dp(c, 22), dp(c, 12), 0, dp(c, 8));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout line = new LinearLayout(c);
        line.setBaselineAligned(false);
        // As wide as what is in it, so the buttons stand right beside the title; too long for the screen, the title gives way (its weight).
        line.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        parent.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout items = tileStrip(c, 16);
        parent.addView((View) items.getParent());
        items.setTag(t); // title, so callers can hide an empty row
        return items;
    }

    /**
     * A strip of tiles that scrolls sideways, as every row of them is (Home's rows, Search's categories): the tile
     * with the highlight grows a little and is drawn whole, over the strip's edges and its neighbours. Returns where
     * the tiles go; its parent is the strip to put on the screen. {@code padDp}: the room left of the first tile.
     */
    static LinearLayout tileStrip(Context c, int padDp) {
        final int pad = dp(c, padDp);
        final int breathe = dp(c, 24);
        HorizontalScrollView hs = new HorizontalScrollView(c) {
            @Override
            protected int computeScrollDeltaToGetChildRectOnScreen(android.graphics.Rect rect) {
                if (getChildCount() == 0) return 0;
                int width = getWidth();
                int screenLeft = getScrollX() + pad;
                int screenRight = getScrollX() + width - pad;
                if (rect.left <= pad + breathe) return -getScrollX(); // snap cleanly all the way to the first tile
                if (rect.right > screenRight && rect.left > screenLeft) {
                    return Math.min(rect.right - screenRight + breathe, rect.left - screenLeft);
                }
                if (rect.left < screenLeft && rect.right < screenRight) {
                    return -Math.min(screenLeft - rect.left + breathe, screenRight - rect.right);
                }
                return 0;
            }
        };
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        hs.setClipChildren(false);
        hs.setPadding(pad, dp(c, 6), dp(c, 36), dp(c, 6));
        LinearLayout items = new LinearLayout(c);
        items.setOrientation(LinearLayout.HORIZONTAL);
        items.setClipChildren(false);
        hs.addView(items);
        return items;
    }

    /** How much larger a highlighted tile is drawn. */
    static final float FOCUS_SCALE = 1.06f;

    /** How far a highlighted tile {@code height} tall reaches past its resting edge, above and below (px). */
    static int focusGrowth(int height) {
        return (int) Math.ceil(height * (FOCUS_SCALE - 1) / 2);
    }

    /** Is {@code v} this view or somewhere inside it? */
    static boolean isInside(View v, View parent) {
        for (View x = v; x != null; x = x.getParent() instanceof View ? (View) x.getParent() : null) {
            if (x == parent) return true;
        }
        return false;
    }

    static void setRowVisible(LinearLayout items, boolean visible) {
        int vis = visible ? View.VISIBLE : View.GONE;
        ((View) items.getParent()).setVisibility(vis);
        if (items.getTag() instanceof View) ((View) items.getTag()).setVisibility(vis);
    }

    static LinearLayout.LayoutParams cardParams(Context c, int widthDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, widthDp), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(c, 6), dp(c, 6), dp(c, 6), dp(c, 6));
        return lp;
    }

    /** One picture, badge and text layout for live, recorded and partially watched streams. */
    private static LinearLayout streamCard(Context c, int width, ImageLoader images, Service service,
                                           String thumbnail, String title, String channel, String details,
                                           boolean live, long duration, float progress, boolean started) {
        String heading = title == null ? "" : title.trim();
        if (heading.isEmpty()) heading = channel;
        String subtitle = streamSubtitle(heading, channel, details);
        LinearLayout card = wideCard(c, width, images, service, thumbnail == null ? "" : thumbnail,
                live ? "LIVE" : clock(duration), live ? LIVE : LABEL, progress, heading, subtitle);
        return inProgress(card, started);
    }

    /** Subtitle under a stream tile: channel name first, or just details when the heading already is the channel's name. */
    static String streamSubtitle(String heading, String channel, String details) {
        return heading.equalsIgnoreCase(channel) ? details
                : channel.isEmpty() ? details : details.isEmpty() ? channel : channel + " · " + details;
    }

    static LinearLayout liveCard(Context c, int width, ImageLoader images, Channel ch, Store store) {
        LinearLayout card = streamCard(c, width, images, ch.service, ch.thumbUrl(), ch.liveTitle, J.first(ch.name, ch.login),
                join(ch.liveCategory), true, 0, 0, liveStarted(store, ch));
        TextView numbers = liveNumbers(c, ch);
        if (numbers == null) return card;
        // At the end of the name's line, always in full: the name and category give way, and scroll by while highlighted.
        View who = card.getChildAt(card.getChildCount() - 1);
        int wide = who.getLayoutParams().width;
        card.removeView(who);
        LinearLayout line = new LinearLayout(c);
        line.setBaselineAligned(false); // both are one line of the same size
        line.addView(who, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        line.addView(numbers);
        card.addView(line, new LinearLayout.LayoutParams(wide, ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    /** How many watch a live tile's stream and how long it's been on (owner, 2026-12-31); null when neither is known. */
    private static TextView liveNumbers(Context c, Channel ch) {
        String said = liveDetails(ch);
        if (said.isEmpty()) return null;
        TextView t = rawText(c, "", Sp.LABEL, MUTED, false);
        sayNumbers(t, ch, said);
        evenLines(t);
        t.setPaddingRelative(dp(c, 6), dp(c, 2), dp(c, 4), 0);
        return t;
    }

    /** A live stream's numbers ({@link #liveDetails}), looking the same on its wide and its round tile, and in words for a screen reader. */
    private static void sayNumbers(TextView t, Channel ch, String said) {
        t.setText(iconed(said));
        t.setTextColor(MUTED);
        t.setTypeface(Typeface.DEFAULT);
        t.setSingleLine(true);
        t.setContentDescription(join(ch.viewers > 0 ? I18n.f("%s watching", count(ch.viewers)) : null, liveFor(ch)));
    }

    /** What a live channel's round tile says under its name: the numbers its wide one has (owner, 2027-01-01), or only that it's live while neither is known. */
    static String liveStatus(Channel ch) {
        String numbers = liveDetails(ch);
        return numbers.isEmpty() ? "LIVE" : numbers;
    }

    /** A text with the app's own icons drawn over its symbols ("👁  1.2K"). */
    static CharSequence iconed(String s) {
        android.text.SpannableString words = new android.text.SpannableString(s);
        Icons.draw(words, 0, words.length());
        return words;
    }

    /** Whether you've started the stream this channel has on now, and can resume it: its tiles say "In progress". */
    static boolean liveStarted(Store store, Channel ch) {
        return Replays.canContinue(ch, store.liveProgressFor(ch));
    }

    /** "👁  1.2K   🕒  2:13": the numbers on a live tile; empty when neither is known. */
    static String liveDetails(Channel ch) {
        return String.join("   ", LiveBar.counts(ch, false));
    }

    /** Tile progress bar fraction: omitted on live streams that cannot be continued. */
    static float tileProgress(Video v, Store.Progress p, Boolean saved, long now) {
        return p == null || (v != null && v.live && !Replays.canContinue(v, p, saved, now)) ? 0f : p.fraction();
    }

    static float tileProgress(Video v, Store.Progress p) {
        if (p == null) return 0f;
        if (v != null && v.live && !Replays.canContinue(v, p)) return 0f;
        return p.fraction();
    }

    static boolean tileStarted(Video v, Store.Progress p) {
        return started(p) && (v == null || !v.live || Replays.canContinue(v, p));
    }

    static LinearLayout videoCard(Context c, int width, ImageLoader images, Video v, Store.Progress p) {
        return streamCard(c, width, images, v.service, v.thumb, v.title, J.first(v.channelName, v.channelLogin),
                videoSubtitle(c, v, p), v.live, v.durationMs, tileProgress(v, p), tileStarted(v, p));
    }

    /** A past stream on its channel's own page: whose it is goes without saying, and its bar and the time left say it was started. */
    static LinearLayout ownVideoCard(Context c, int width, ImageLoader images, Video v, Store.Progress p) {
        return streamCard(c, width, images, v.service, v.thumb, J.first(v.title == null ? "" : v.title.trim(), v.channelName, v.channelLogin), "",
                videoSubtitle(c, v, p), v.live, v.durationMs, tileProgress(v, p), false);
    }

    /** How wide a tile is, in dp, in a grid with this many columns beside the menu: {@code sideDp} is left free at its sides, {@code gapDp} around each tile. */
    static int gridTileDp(Context c, int columns, int sideDp, int gapDp) {
        android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
        return gridTileDp(Math.round(m.widthPixels / m.density), columns, sideDp, gapDp);
    }

    static int gridTileDp(int screenDp, int columns, int sideDp, int gapDp) {
        return (screenDp - SideBar.RAIL_DP - 2 * (sideDp - gapDp)) / columns - 2 * gapDp;
    }

    /** A Continue watching tile; {@code picture}: what the stream showed where it was left ({@link LeftAt#address}), null for its own. */
    static LinearLayout resumeCard(Context c, ImageLoader images, Store.Progress p, String details, String picture) {
        Video v = p.video;
        return streamCard(c, WIDE_W, images, v.service, picture != null ? picture : v.thumb, v.title, J.first(v.channelName, v.channelLogin),
                details, p.live, p.durationMs, tileProgress(v, p), tileStarted(v, p));
    }

    /** 16:9 card: picture, optional badge, optional progress bar, a title and a line under it (each scrolls while focused if too long). */
    static LinearLayout wideCard(Context c, ImageLoader images, String imageUrl, String badge, int badgeColor,
                                 float progress, String title, String subtitle) {
        return wideCard(c, WIDE_W, images, null, imageUrl, badge, badgeColor, progress, title, subtitle);
    }

    static LinearLayout wideCard(Context c, ImageLoader images, Service service, String imageUrl, String badge, int badgeColor,
                                 float progress, String title, String subtitle) {
        return wideCard(c, WIDE_W, images, service, imageUrl, badge, badgeColor, progress, title, subtitle);
    }

    static LinearLayout wideCard(Context c, int widthDp, ImageLoader images, Service service, String imageUrl, String badge, int badgeColor,
                                 float progress, String title, String subtitle) {
        LinearLayout card = tile(c);

        int w = dp(c, widthDp - 10);
        if (imageUrl == null) {
            // Text-only card (hints, "More").
            card.setMinimumHeight(dp(c, 90));
            card.setGravity(Gravity.CENTER_VERTICAL);
        } else {
        FrameLayout pic = tileFrame(c);
        ImageView iv = tilePicture(c);
        pic.addView(iv, new FrameLayout.LayoutParams(w, w * 9 / 16));
        if (!imageUrl.isEmpty()) images.load(imageUrl, iv, dp(c, 240));
        boolean hasBadge = badge != null && !badge.isEmpty();
        if (service != null || hasBadge) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
            lp.setMarginEnd(dp(c, 6));
            lp.bottomMargin = dp(c, 8);
            if (service != null && hasBadge) {
                LinearLayout corner = new LinearLayout(c);
                corner.setGravity(Gravity.CENTER_VERTICAL);
                corner.setBaselineAligned(false);
                LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                ip.setMarginEnd(dp(c, 4));
                corner.addView(servicePill(c, service), ip);
                corner.addView(badgeView(c, badge, badgeColor));
                pic.addView(corner, lp);
            } else {
                pic.addView(service != null ? servicePill(c, service) : badgeView(c, badge, badgeColor), lp);
            }
        }
        if (progress > 0) {
            View track = new View(c);
            track.setBackgroundColor(0x99000000);
            pic.addView(track, new FrameLayout.LayoutParams(w, dp(c, 5), Gravity.BOTTOM));
            View bar = new View(c);
            bar.setBackgroundColor(ACCENT);
            pic.addView(bar, new FrameLayout.LayoutParams(Math.max(dp(c, 4), Math.round(w * Math.min(1f, progress))), dp(c, 5), Gravity.BOTTOM | Gravity.START));
        }
        card.addView(pic);
        }

        TextView t = rawText(c, title, Sp.SMALL, TEXT, true); // a name or a title mostly: what the app says itself comes translated
        // One line each, and always both on picture tiles, so every tile is the same size; long ones scroll.
        scrollWhenFocused(t);
        evenLines(t);
        t.setPadding(dp(c, 4), dp(c, 8), dp(c, 4), 0);
        card.addView(t, new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (imageUrl != null || (subtitle != null && !subtitle.isEmpty())) {
            TextView s = rawText(c, subtitle, Sp.LABEL, MUTED, false);
            scrollWhenFocused(s);
            evenLines(s);
            s.setPadding(dp(c, 4), dp(c, 2), dp(c, 4), 0);
            card.addView(s, new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return card;
    }

    private static TextView badgeView(Context c, String badge, int badgeColor) {
        TextView b = text(c, badge, Sp.LABEL, Color.WHITE, true);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        evenLines(b);
        b.setBackground(rounded(badgeColor, dp(c, 4)));
        b.setPadding(dp(c, 6), dp(c, 2), dp(c, 6), dp(c, 2));
        return b;
    }

    /** Compact translucent dark pill holding a tile's service favicon beside LIVE or the duration. */
    private static FrameLayout servicePill(Context c, Service s) {
        FrameLayout pill = new FrameLayout(c);
        pill.setBackground(rounded(LABEL, dp(c, 4)));
        pill.setPadding(dp(c, 4), dp(c, 2), dp(c, 4), dp(c, 2));
        pill.addView(tileIcon(c, s), new FrameLayout.LayoutParams(dp(c, TILE_ICON_DP), dp(c, TILE_ICON_DP), Gravity.CENTER));
        return pill;
    }

    /** A picture tile's shell (a stream's, a category's): the card, its padding, and the highlight when it's chosen. */
    static LinearLayout tile(Context c) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(cardBg(c));
        card.setPadding(dp(c, 5), dp(c, 5), dp(c, 5), dp(c, 8));
        makeFocusable(card);
        return card;
    }

    /** The circle that turns while something loads, in the app's green everywhere. */
    static android.widget.ProgressBar spinner(Context c) {
        android.widget.ProgressBar p = new android.widget.ProgressBar(c);
        p.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        return p;
    }

    /** Cuts what a view draws to rounded corners, whatever its background is made of. */
    static void roundCorners(View v, int dp) {
        float r = dp(v.getContext(), dp);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
        v.setClipToOutline(true);
    }

    /** The frame a tile's picture sits in: dark until it's loaded, its corners rounded. */
    static FrameLayout tileFrame(Context c) {
        FrameLayout pic = new FrameLayout(c);
        pic.setBackground(rounded(0xFF101315, dp(c, 6)));
        pic.setClipToOutline(true);
        return pic;
    }

    /** A tile's picture: it fills its frame, cut to fit. */
    static ImageView tilePicture(Context c) {
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return iv;
    }

    /**
     * The room a category's picture has in its tile: a channel tile's width between its edges, and as tall as a
     * channel's round picture with the space over it, so both tiles are one size (owner, 2026-12-24: "the largest
     * possible while still having them the same size. Don't do a circle").
     */
    static final int CATEGORY_PIC_W = CHANNEL_W - 2 * 8, CATEGORY_PIC_H = 86;

    /**
     * A category's tile, the same wherever one is shown (Home's Categories row, a group's row, Search): the size of a
     * channel's, its picture a rectangle that fills the tile's width (the grid icon where the service gave none), its
     * service's icon beside its name as on a channel's tile, and one line saying how many are live in it and how
     * many watch, which scrolls by while the tile is highlighted when it doesn't fit.
     */
    static LinearLayout categoryCard(Context c, ImageLoader images, Category cat, CategoryLive.Counts n) {
        FrameLayout pic = tileFrame(c);
        ImageView none = new ImageView(c);
        none.setImageDrawable(Icons.drawable(c, Icons.GRID, 30));
        none.setScaleType(ImageView.ScaleType.CENTER);
        none.setAlpha(0.35f);
        pic.addView(none, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pic.addView(tilePicture(c), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pic.setLayoutParams(new LinearLayout.LayoutParams(dp(c, CATEGORY_PIC_W), dp(c, CATEGORY_PIC_H)));
        LinearLayout card = pictureCard(c, pic, cat.service, cat.name, false, categoryCounts(n)); // a game's own name: not translated
        card.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 12)); // the picture has the space a round one leaves over it
        scrollWhenFocused((TextView) card.getChildAt(card.getChildCount() - 1));
        categoryPicture(card, images, cat.image);
        return card;
    }

    /** Sets a {@link #categoryCard}'s picture ("": the grid icon behind it shows). */
    static void categoryPicture(View card, ImageLoader images, String image) {
        ViewGroup pic = (ViewGroup) ((ViewGroup) card).getChildAt(0);
        ImageView iv = (ImageView) pic.getChildAt(pic.getChildCount() - 1);
        if (image.isEmpty()) iv.setImageDrawable(null);
        else images.load(image, iv, dp(card.getContext(), CATEGORY_PIC_W));
    }

    /** What a category's row says: that it is one, and how many watch it when that's known. */
    static String categoryValue(CategoryLive.Counts n) {
        return join("Category", n == null || n.channels == 0 ? null : categoryCounts(n));
    }

    /**
     * What a category's tile and rows say of it, in one line: how many are live in it and how many watch them, or that
     * nobody's live ("": not known yet).
     */
    static String categoryCounts(CategoryLive.Counts n) {
        if (n == null) return "";
        if (n.channels == 0) return I18n.t("Nobody live");
        return dots(I18n.f("%s live", n.shown(n.channels)), I18n.f("%s watching", n.shown(n.viewers)));
    }

    /** Sets a {@link #categoryCard}'s counts; the same ones again draw nothing. */
    static void categoryCounts(View card, CategoryLive.Counts n) {
        setText((TextView) ((ViewGroup) card).getChildAt(((ViewGroup) card).getChildCount() - 1), categoryCounts(n));
    }

    /** A channel's round tile with {@code status} under its name. When it next goes live isn't said on tiles (owner, 2026-12-26): rows and the Schedule say it. */
    static LinearLayout channelCard(Context c, ImageLoader images, Channel ch, String status, Store store) {
        LinearLayout card = pictureCard(c, avatarView(c, images, ch.name, ch.avatar, 80, ch.live), ch.service, ch.name, ch.live, status);
        if (ch.live && !status.equals("LIVE")) sayNumbers((TextView) card.getChildAt(card.getChildCount() - 1), ch, status);
        return inProgress(card, liveStarted(store, ch));
    }

    /** A channel's tile, and a category's the same size: a picture, its service's icon beside its name, and a status line. */
    private static LinearLayout pictureCard(Context c, View picture, Service service, String name, boolean live, String status) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(cardBg(c));
        card.setPadding(dp(c, 8), dp(c, 14), dp(c, 8), dp(c, 12));
        makeFocusable(card);
        card.addView(picture);
        TextView n = rawText(c, name, Sp.SMALL, TEXT, true);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        evenLines(n);
        if (service != null) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(c, 10);
            card.addView(tileLine(c, service, n), lp);
        } else {
            n.setGravity(Gravity.CENTER);
            n.setPadding(0, dp(c, 10), 0, 0);
            card.addView(n, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        TextView s = text(c, status, Sp.LABEL, live ? LIVE : MUTED, live);
        s.setGravity(Gravity.CENTER);
        s.setMaxLines(2);
        s.setEllipsize(TextUtils.TruncateAt.END);
        s.setPadding(0, dp(c, 2), 0, 0);
        card.addView(s, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    /** Behind a profile picture, until it is there. */
    static final int FACE = 0xFF2D3439;

    static FrameLayout avatarView(Context c, ImageLoader images, String name, String avatar, int sizeDp, boolean liveRing) {
        FrameLayout f = face(c, name, sizeDp);
        GradientDrawable ring = oval(FACE);
        if (liveRing) ring.setStroke(dp(c, 3), LIVE);
        f.setBackground(ring);
        int pad = liveRing ? dp(c, 5) : 0;
        f.setPadding(pad, pad, pad, pad);
        if (avatar != null && !avatar.isEmpty()) images.load(avatar, (ImageView) f.getChildAt(1), dp(c, sizeDp));
        return f;
    }

    /** The round picture with its service's icon on the corner (a menu's rows of streams); {@code live}: in the red ring. */
    static FrameLayout avatarOn(Context c, ImageLoader images, String name, String avatar, int sizeDp, Service service, boolean live) {
        FrameLayout f = new FrameLayout(c);
        f.addView(avatarView(c, images, name, avatar, sizeDp, live), new FrameLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        FrameLayout corner = new FrameLayout(c);
        corner.setBackground(rounded(PANEL, dp(c, 5))); // a thin edge between the two
        corner.setPadding(dp(c, 2), dp(c, 2), dp(c, 2), dp(c, 2));
        corner.addView(ServiceIcons.badge(c, service, 14, false));
        f.addView(corner, new FrameLayout.LayoutParams(dp(c, 18), dp(c, 18), Gravity.BOTTOM | Gravity.END));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp + 4), dp(c, sizeDp + 2)));
        return f;
    }

    /** Small round pictures, each over the edge of the one before. {@code who}: {name, picture}. */
    static LinearLayout faces(Context c, ImageLoader images, String[][] who, int sizeDp) {
        LinearLayout row = new LinearLayout(c);
        int edge = dp(c, 2);
        for (String[] w : who) {
            FrameLayout f = avatarView(c, images, w[0], w[1], sizeDp, false);
            f.setPadding(edge, edge, edge, edge);
            f.setBackground(oval(PANEL)); // an edge between them
            f.getChildAt(0).setBackground(oval(FACE));
            if (row.getChildCount() > 0) ((LinearLayout.LayoutParams) f.getLayoutParams()).setMarginStart(-dp(c, 8));
            row.addView(f);
        }
        row.setPaddingRelative(0, 0, dp(c, 8), 0);
        return row;
    }

    static GradientDrawable oval(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    /** A profile picture's place: the name's first letter, and over it the round picture, still empty. */
    static FrameLayout face(Context c, String name, int sizeDp) {
        FrameLayout f = new FrameLayout(c);
        f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS); // the name is beside it: a screen reader doesn't say its first letter too
        f.addView(initial(c, name, sizeDp / 2.6f), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageView iv = new FixedPicture(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        iv.setClipToOutline(true);
        f.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return f;
    }

    /** A picture whose place has a size of its own: when another one comes into it only that is drawn, nothing is laid out again. */
    static final class FixedPicture extends ImageView {
        private boolean swapping;

        FixedPicture(Context c) {
            super(c);
        }

        @Override public void setImageDrawable(android.graphics.drawable.Drawable d) {
            swapping = isLaidOut() && !isLayoutRequested();
            super.setImageDrawable(d);
            swapping = false;
        }

        @Override public void requestLayout() {
            if (!swapping) super.requestLayout();
        }
    }

    /** A name's first letter, centred: what shows until (or instead of) a channel's picture. */
    static TextView initial(Context c, String name, float sizeSp) {
        TextView t = text(c, initialOf(name), sizeSp, TEXT, true);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    /** A name's first letter (a whole character, emoji included), upper case; "?" without a name. */
    static String initialOf(String name) {
        String t = name == null ? "" : name.trim();
        return t.isEmpty() ? "?" : new String(Character.toChars(Character.toUpperCase(t.codePointAt(0))));
    }

    static TextView message(Context c, String s) {
        TextView t = text(c, s, Sp.TEXT, MUTED, false);
        t.setPadding(dp(c, 48), dp(c, 8), dp(c, 48), dp(c, 8));
        return t;
    }

    // ---------------- formatting ----------------

    static String clock(long ms) {
        return clock(ms, false);
    }

    /** {@code hours}: always h:mm:ss ("0:43:05"), for how long it's been live and the time left (owner, 2026-12-21). */
    static String clock(long ms, boolean hours) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600, m = (s / 60) % 60, sec = s % 60;
        return h > 0 || hours ? String.format(Locale.US, "%d:%02d:%02d", h, m, sec) : String.format(Locale.US, "%d:%02d", m, sec);
    }

    /** "2:41", hours and minutes: for a tile, which isn't drawn again every second. */
    static String hoursMinutes(long ms) {
        long m = Math.max(0, ms / 60_000);
        return String.format(Locale.US, "%d:%02d", m / 60, m % 60);
    }

    static String count(long n) {
        if (n >= 1_000_000) return String.format(Locale.US, "%.1fM", n / 1e6);
        if (n >= 10_000) return (n / 1000) + "K";
        if (n >= 1000) return String.format(Locale.US, "%.1fK", n / 1e3);
        return String.valueOf(n);
    }

    static String when(Context c, long epochMs) {
        if (epochMs <= 0) return "";
        // Calendar days between then and today, in Sidestream's menu language (not the TV's).
        java.util.Calendar b = java.util.Calendar.getInstance();
        int days = days(epochMs, b.getTimeInMillis());
        if (days <= 0) return I18n.t("Today");
        if (days == 1) return I18n.t("Yesterday");
        if (days < 7) return I18n.f("%d days ago", days);
        return date(epochMs, dateSkeleton(epochMs, b));
    }

    /** Calendar days from one moment to another, where the TV is: 0 on the same day, 1 for tomorrow. */
    static int days(long from, long to) {
        return (int) Math.round((midnight(to) - midnight(from)) / 86_400_000.0); // a day may have 23 or 25 hours
    }

    static long midnight(long at) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(at);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** A date or time written the way the menu language does, with the parts in {@code skeleton}. */
    private static String date(long epochMs, String skeleton) {
        return DATES.format(I18n.locale(), skeleton, epochMs);
    }

    private static final DateFormats DATES = new DateFormats((loc, skeleton) ->
            new java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(loc, skeleton), loc));

    /**
     * The formats {@link #date} writes with, each made once for its language and skeleton (a Guide row or a tile's line
     * no longer looks the pattern up and makes a new one each time); the 24-hour clock is in the skeleton ("Hm" or
     * "hm"). One at a time, as a format can't be shared by two threads at once.
     */
    static final class DateFormats {
        /** More than the skeletons {@link #date} is ever asked for in one language: the least used go first. */
        static final int MOST = 16;
        private final java.util.function.BiFunction<Locale, String, java.text.DateFormat> make;
        private final Recent<java.text.DateFormat> made = new Recent<>(MOST);

        DateFormats(java.util.function.BiFunction<Locale, String, java.text.DateFormat> make) {
            this.make = make;
        }

        synchronized String format(Locale loc, String skeleton, long epochMs) {
            java.text.DateFormat f = made.keep(loc + " " + skeleton, () -> make.apply(loc, skeleton));
            f.setTimeZone(java.util.TimeZone.getDefault()); // where the TV is now, as a format made now would be
            return f.format(new java.util.Date(epochMs));
        }
    }


    /** When an offline channel next goes live: "Today 9:00 AM", "Tomorrow …", "Sat …", "Dec 28, …"; "" when nothing is planned. */
    static String planned(Channel c) {
        long at = Planned.next(c);
        return at <= 0 ? "" : plannedAt(at);
    }

    /** "Today 9:00 AM", "Tomorrow …", "Sat …", "Dec 28, …". */
    static String plannedAt(long at) {
        int days = days(System.currentTimeMillis(), at);
        if (days == 0 || days == 1) return I18n.t(days == 0 ? "Today" : "Tomorrow") + " " + time(at);
        return date(at, plannedDay(days) + timeSkeleton());
    }

    private static String timeSkeleton() {
        return android.text.format.DateFormat.is24HourFormat(Provider.app) ? "Hm" : "hm"; // as the TV's clock
    }

    /** "9:00 AM". */
    static String time(long at) {
        return date(at, timeSkeleton());
    }

    /** A day {@code days} from today, as a heading: "Today", "Tomorrow", "Wednesday, Dec 23". */
    static String dayName(long at, int days) {
        return days <= 1 ? I18n.t(days <= 0 ? "Today" : "Tomorrow") : date(at, "EEEEMMMd");
    }

    /** The same with today's and tomorrow's date too: "Tomorrow · Monday, December 21". */
    static String dayAndDate(long at, int days) {
        return days <= 1 ? dots(dayName(at, days), date(at, "EEEEMMMd")) : dayName(at, days);
    }

    /** When the day after this moment's begins, where the TV is. */
    static long nextDay(long at) {
        return midnight(midnight(at) + 36 * 3_600_000L); // a day may have 23 or 25 hours
    }

    /** The day, or the date from a week on; no year, as plans are months ahead at most. */
    static String plannedDay(int days) {
        return days < 7 ? "EEE" : "MMMd";
    }

    /** What a line says where a live channel's says LIVE: when it next goes live, or that it's offline. */
    static String offline(Channel c) {
        String planned = planned(c);
        return planned.isEmpty() ? I18n.t("Offline") : Icons.PLANNED_HERE + " " + planned;
    }

    /** "Dec 15" this year; "Dec 15, 2022" from another year, so an old stream never reads like this week's. */
    static String dateSkeleton(long epochMs, java.util.Calendar now) {
        java.util.Calendar a = (java.util.Calendar) now.clone();
        a.setTimeInMillis(epochMs);
        return a.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR) ? "MMMd" : "yMMMd";
    }

    /** "Name, Name, Name". */
    static String names(java.util.List<Channel> list) {
        java.util.List<String> names = new java.util.ArrayList<>();
        for (Channel c : list) names.add(c.name);
        return String.join(", ", names);
    }

    /** The parts in the TV's language, with dots between. */
    static String join(String... parts) {
        String[] t = new String[parts.length];
        for (int i = 0; i < t.length; i++) t[i] = I18n.t(parts[i]);
        return dots(t);
    }

    /** What an empty page says, each sentence on a line of its own, in the TV's language. */
    static String lines(String... sentences) {
        String[] t = new String[sentences.length];
        for (int i = 0; i < t.length; i++) t[i] = I18n.t(sentences[i]);
        return String.join("\n", t);
    }

    /** The parts as they are (a streamer's title may be a word the app translates), with dots between; empty ones left out. */
    static String dots(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            if (b.length() > 0) b.append(" · ");
            b.append(p);
        }
        return b.toString();
    }

    /** {@code s} null: none of the services. */
    static String couldntReach(Service s) {
        return I18n.f("Couldn't reach %s. Choose Refresh to try again.", s == null ? I18n.t("the services") : s.label);
    }

    /** The same where there's no Refresh to choose (the stream picker: its list is asked for again when it next opens). */
    static String unreachable(Service s) {
        return I18n.f("Couldn't reach %s.", s == null ? I18n.t("the services") : s.label);
    }

    /** The same for some of them, by name. */
    static String unreachable(java.util.Collection<Service> some) {
        java.util.List<String> names = new java.util.ArrayList<>();
        for (Service s : some) names.add(s.label);
        return I18n.f("Couldn't reach %s.", I18n.and(names));
    }

    /** Subtitle under a past-stream card, including where you left off. */
    static String videoSubtitle(Context c, Video v, Store.Progress p) {
        if (v.live) {
            return Replays.canContinue(v, p) ? join("Live now", I18n.f("you're at %s", clock(p.positionMs))) : join("Live now. Joins where it is now", v.category);
        }
        if (p != null && p.finished()) return join("Watched", when(c, v.startedAt), v.category);
        if (p != null && p.resumable()) return join(I18n.f("%s left", clock(p.durationMs - p.positionMs)), when(c, v.startedAt));
        // Not opened yet and from the last day.
        boolean fresh = p == null && v.startedAt > 0 && System.currentTimeMillis() - v.startedAt < 86_400_000L;
        return join(fresh ? Icons.NEW_HERE + " NEW" : "", when(c, v.startedAt), v.category);
    }

    // ---------------- service badges ----------------

    /** Compact square website favicon badge (with monogram fallback until loaded). */
    static View serviceIcon(Context c, Service s) {
        return ServiceIcons.badge(c, s, SERVICE_ICON_DP, false);
    }

    static final int SERVICE_ICON_DP = 20;

    /** A service's favicon in front of a name (a channel's in a list, a bar's in Stats), on one line. */
    static LinearLayout serviceNamed(Context c, Service s, TextView name) {
        return serviceNamed(c, s, name, SERVICE_ICON_DP, 8);
    }

    /** The same in front of a name of another size (a followed channel's, the channel page's), with an icon and a gap to fit it. */
    static LinearLayout serviceNamed(Context c, Service s, TextView name, int iconDp, int gapDp) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(ServiceIcons.badge(c, s, iconDp, false));
        name.setPaddingRelative(dp(c, gapDp), 0, 0, 0);
        row.addView(name);
        return row;
    }

    /** Website favicon paired with the service's name (for headers and setup rows). */
    static LinearLayout serviceLabel(Context c, Service s, float sp) {
        return serviceLabel(c, s, sp, TEXT, true);
    }

    static LinearLayout serviceLabel(Context c, Service s, float sp, int color, boolean bold) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(ServiceIcons.badge(c, s, 18, false));
        TextView t = rawText(c, s.label, sp, color, bold);
        t.setSingleLine(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(c, 6);
        row.addView(t, lp);
        return row;
    }

    /** Compact red broadcast icon indicating a channel is live right now. */
    static ImageView liveIcon(Context c) {
        ImageView iv = icon(c, Icons.LIVE, 14, LIVE);
        iv.setContentDescription(I18n.t("LIVE"));
        return iv;
    }

    /** One of {@link Icons} in a colour, {@code sizeDp} square. */
    static ImageView icon(Context c, String icon, int sizeDp, int color) {
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(Icons.drawable(c, icon, sizeDp));
        iv.setImageTintList(android.content.res.ColorStateList.valueOf(color));
        return iv;
    }

    /** A colour's swatch ({@link Highlight#COLORS}), {@code gapDp} before the words it stands in front of (owner, 2026-12-29); TalkBack says the colour's name. */
    static ImageView swatch(Context c, int color, int sizeDp, int gapDp) {
        ImageView dot = icon(c, Icons.DOT, sizeDp, color);
        dot.setContentDescription(I18n.t(Highlight.colorName(color)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp));
        lp.setMarginEnd(dp(c, gapDp));
        dot.setLayoutParams(lp);
        return dot;
    }

    /** Small service favicon for tiles (14 dp, matching 10–13 sp tile text and badges). */
    static final int TILE_ICON_DP = 14, TILE_ICON_GAP_DP = 5;

    private static FrameLayout tileIcon(Context c, Service s) {
        return ServiceIcons.badge(c, s, TILE_ICON_DP, false);
    }

    /** Width left for a centred tile's name beside its service icon: -1 when it fits without shrinking. */
    static int fitBeside(int avail, int taken, int measured) {
        int rest = Math.max(0, avail - taken);
        return measured > rest ? rest : -1;
    }

    /**
     * A round channel or category tile's name with its service's favicon at the start: centred when short and
     * ellipsized to the remaining width when long.
     */
    private static LinearLayout tileLine(Context c, Service s, TextView text) {
        int icon = dp(c, TILE_ICON_DP), gap = dp(c, TILE_ICON_GAP_DP);
        LinearLayout row = new LinearLayout(c) {
            @Override
            protected void onMeasure(int wSpec, int hSpec) {
                super.onMeasure(wSpec, hSpec);
                if (MeasureSpec.getMode(wSpec) == MeasureSpec.UNSPECIFIED) return;
                int max = MeasureSpec.getSize(wSpec);
                int rest = fitBeside(max - getPaddingLeft() - getPaddingRight(), icon + gap, text.getMeasuredWidth());
                if (rest < 0) return;
                text.measure(MeasureSpec.makeMeasureSpec(rest, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(text.getMeasuredHeight(), MeasureSpec.EXACTLY));
                setMeasuredDimension(max, getMeasuredHeight());
            }
        };
        row.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(icon, icon);
        lp.setMarginEnd(gap);
        row.addView(tileIcon(c, s), lp);
        row.addView(text, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    static LinearLayout.LayoutParams gap(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(c, 12);
        return lp;
    }

    // ---------------- playing ----------------

    /** The shade under every bar and hint at the foot of a player: solid black at the bottom, fading out upwards, so
     *  the text reads over any picture and a site player's own strip there (YouTube's paused "More videos") is covered. */
    static final int[] BOTTOM_SHADE = {0xFF000000, 0xF2000000, 0x00000000};

    static GradientDrawable bottomShade() {
        return new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, BOTTOM_SHADE);
    }

    /** What each screen (a tile's stream) or playing stream (its recording) is checking before it opens it. */
    static final Pending CHECKING = new Pending();

    /**
     * The answer {@code who} waited for came: true when it still opens something. Not when another stream was picked (or
     * opened) meanwhile, nor when the screen that asked was closed or left for another one, which it would open over,
     * nor while a menu is open there (a stream's own check is kept by its threads, which a menu doesn't forget).
     */
    static boolean stillOpens(Object who, Object ticket, Activity a) {
        return CHECKING.answered(who, ticket) && !a.isFinishing() && !a.isDestroyed() && a.hasWindowFocus() && !Sheet.isOpen(a);
    }

    /** Opens a video; if there is a saved position, asks whether to resume. */
    static void openVideo(Activity a, Video v, Store store) {
        Store.Progress p = store.get(v);
        if (v.live && !v.liveChecked) {
            // Saved as live: check it still is (it may have ended since), then open it. One check at a time:
            // OK pressed again while it runs starts no second one, which would open the stream twice.
            Object mine = CHECKING.ask(a, v.key());
            if (mine == null) return;
            ProgressPill pill = ProgressPill.of(a);
            String key = ProgressPill.key("open", mine); // this check's own: one asked again after a menu forgot it has its own
            pill.begin(key, I18n.t("Checking the stream…"));
            if (!Workers.asked(() -> {
                boolean live = true;
                long dur = v.durationMs;
                try {
                    // The channel first: a list asked for without knowing who's live shows every stream as past.
                    Provider pr = Provider.of(v.service);
                    Channel ch = pr.channel(v.service == Service.KICK ? J.first(v.channelLogin, v.channelId) : v.channelId);
                    if (ch != null && !ch.live) live = false;
                    if (ch != null) {
                        for (Video x : pr.videos(ch)) {
                            if (x.id.equals(v.id)) {
                                if (ch.live) live = x.live;
                                dur = Math.max(dur, x.durationMs);
                                break;
                            }
                        }
                    }
                } catch (Exception ignored) { // unknown: treated as still live
                }
                final boolean stillLive = live;
                final long d = dur;
                a.runOnUiThread(() -> {
                    pill.end(key);
                    if (!stillOpens(a, mine, a)) return;
                    if (!stillLive) {
                        store.markEnded(v, d);
                        v.live = false;
                        v.durationMs = d;
                    }
                    v.liveChecked = true;
                    openVideo(a, v, store);
                });
            })) {
                pill.end(key);
                if (stillOpens(a, mine, a)) tryAgain(a);
            }
            return;
        }
        if (v.live) {
            // Still live: join where the stream is now; once you've started it, your place and the start are offered too.
            v.liveChecked = false;
            if (p != null && p.resumable()) liveChoices(a, v.title, () -> startVideoAtLive(a, v), v, p, true); // picked as the stream you left: on Resume
            else startVideoAtLive(a, v);
            return;
        }
        openFromStart(a, v, store);
    }

    /** From the beginning, or where you left off (asks which). Also for "From the start" on a live stream. */
    static void openFromStart(Activity a, Video v, Store store) {
        openFromStart(a, v, store, null);
    }

    /** {@code start}: where it opens, for a stream whose own recording this is (null: as usual, see {@link #startVideo}). */
    static void openFromStart(Activity a, Video v, Store store, java.util.function.ObjLongConsumer<Video> start) {
        Store.Progress p = store.get(v);
        if (p != null && p.resumable()) {
            Sheet.showNamed(a, v.title, "Video", rows -> {
                rows.add(resumeRow(a, v, p, start));
                rows.add(startOverRow(a, v, start));
            });
        } else startVideo(a, v, 0, start);
    }

    /** Opens it with {@code start} when there is one (a stream putting its own recording in its place), else as usual. */
    private static void startVideo(Activity a, Video v, long startMs, java.util.function.ObjLongConsumer<Video> start) {
        if (start != null) start.accept(v, startMs);
        else startVideo(a, v, startMs);
    }

    /** Live videos without a known start time or rewind window open directly as a live stream. */
    static boolean openAsLiveChannel(Video v, Boolean knownDvr) {
        return v.service == Service.KICK || v.service == Service.TWITCH
                || v.startedAt <= 0
                || (v.service == Service.YOUTUBE && Boolean.FALSE.equals(knownDvr));
    }

    /** The same, with what is known of a YouTube stream's rewind window looked up. */
    static boolean openAsLiveChannel(Video v) {
        return openAsLiveChannel(v, v.service == Service.YOUTUBE ? YouTubeWeb.knownDvr(v.id) : null);
    }

    /** A stream that's still live, from its newest point (the player's options can go back to the start). */
    static void startVideoAtLive(Activity a, Video v) {
        if (openAsLiveChannel(v)) {
            // Kick's recording is a snapshot that ends short of live, Twitch's plays its chat replay,
            // and a YouTube live stream without a start time or DVR opens straight as a live stream.
            openLive(a, StreamView.liveOf(v));
            return;
        }
        play(a, null, v, Math.max(0, System.currentTimeMillis() - v.startedAt - LiveScrub.MIN_BEHIND_MS), true);
    }

    /** A past stream (or a live stream's recording) from a spot. */
    static void startVideo(Activity a, Video v, long startMs) {
        play(a, null, v, startMs, false);
    }

    /** "LIVE · Just Chatting · 1.2K watching · Live for 2 h": a live channel's line. */
    static String liveLine(Channel c) {
        return join("LIVE", liveFacts(c));
    }

    /** "Just Chatting · 1.2K watching · Live for 2 h 13 min": what is known of a stream that's live. */
    static String liveFacts(Channel c) {
        return join(c.liveCategory, c.viewers > 0 ? I18n.f("%s watching", count(c.viewers)) : null, liveFor(c));
    }

    /** "Live for 2 h 13 min", or null when the start isn't known. */
    static String liveFor(Channel c) {
        long ms = liveMs(c, System.currentTimeMillis());
        if (ms < 0) return null;
        return I18n.f("Live for %s", I18n.span(Math.max(1, ms / 60_000)));
    }

    /** How long it's been live; -1 when the start isn't known, or so long ago that it says nothing (a 24/7 channel). */
    static long liveMs(Channel c, long now) {
        if (c == null || !c.live || c.liveStartedAt <= 0) return -1;
        long ms = Math.max(0, now - c.liveStartedAt);
        return ms > 7 * 24 * 3_600_000L ? -1 : ms;
    }

    /** A live stream. */
    static void openLive(Activity a, Channel c) {
        play(a, c, null, 0, false);
    }

    /**
     * A live channel picked from a list: Watch live, or Watch from the start (greyed out when the stream can't be
     * rewound); once you've started it, Resume too.
     */
    static void openLive(Activity a, Channel c, Store store) {
        Store.Progress p = store.liveProgressFor(c);
        Runnable live = () -> openLive(a, c);
        if (p == null) {
            // Its recording is looked up meanwhile; the start is offered once it's found.
            Video v = new Video().by(c);
            v.service = c.service;
            v.live = true;
            v.startedAt = c.liveStartedAt;
            boolean rewinds = Replays.canRewind(c);
            liveChoices(a, J.first(c.liveTitle, c.name), live, v, null, false, rewinds ? null : Boolean.FALSE, !rewinds ? null : () -> {
                Video rec = Replays.recording(c, 0);
                return rec == null ? new Found(v, Boolean.FALSE) : new Found(rec, null);
            });
            return;
        }
        if (c.service == Service.KICK) Replays.rememberKick(J.first(c.login, c.id), c.hasPastStreams);
        Video v = p.video;
        v.live = true;
        if (v.startedAt <= 0 && c.liveStartedAt > 0) v.startedAt = c.liveStartedAt;
        liveChoices(a, J.first(c.liveTitle, v.title, c.name), live, v, p, false);
    }

    /** Where you left off ({@code atClock}); in a round-the-clock stream, where 892:34:55 means nothing, when that was. */
    static String spot(Store.Progress p, String atClock) {
        return p.positionMs < 24 * 3_600_000L ? atClock : I18n.f("watched %s", MainActivity.since(p.updatedAt));
    }

    /** Resume where you left off: the same row everywhere a video can be opened. */
    static Sheet.Row resumeRow(Activity a, Video v, Store.Progress p, java.util.function.ObjLongConsumer<Video> start) {
        return new Sheet.Row("▶  Resume", spot(p, I18n.f("From %s", clock(p.positionMs))), () -> startVideo(a, v, p.positionMs, start), false);
    }

    /** From the very start: "Watch from the start" for a stream still live, "Start from the beginning" for a past one. */
    static Sheet.Row startOverRow(Activity a, Video v, java.util.function.ObjLongConsumer<Video> start) {
        return new Sheet.Row(v.live ? "⏮  Watch from the start" : "⏮  Start from the beginning", null, () -> startVideo(a, v, 0, start), false);
    }

    private static Sheet.Row replayRow(Sheet.Row r, String off) {
        return off == null ? r : r.off(off);
    }

    /** A stream you've started: whether the site keeps it (Kick, YouTube) is asked while the choices are up. */
    private static void liveChoices(Activity a, String title, Runnable live, Video v, Store.Progress p, boolean resume) {
        Boolean known = Replays.knownSaved(v);
        boolean ask = known == null && (v.service == Service.KICK || v.service == Service.YOUTUBE);
        if (!ask) Replays.fillStartedAt(v);
        liveChoices(a, title, live, v, p, resume, known, ask ? () -> new Found(v, Replays.saved(v)) : null); // saved() also fills in when it started
    }

    /**
     * The row a stream's choices open on. One picked as the stream you left (Continue watching: {@code resume}) opens on
     * Resume (owner, 2026-12-23), also while it is still being checked ({@code checking}); a Resume that can't play, and
     * a live tile, open on the first row, Watch live.
     */
    static String firstChoice(java.util.List<Sheet.Row> rows, boolean resume, boolean checking) {
        if (resume) for (Sheet.Row r : rows) if (r.title.startsWith("▶") && (r.off == null || checking)) return r.title;
        return rows.isEmpty() ? "" : rows.get(0).title;
    }

    /** What a look-up found: the stream to start, and whether the site keeps it (null: not known). */
    private static final class Found {
        final Video v;
        final Boolean saved;

        Found(Video v, Boolean saved) {
            this.v = v;
            this.saved = saved;
        }
    }

    /**
     * Watch live, Resume where you left off, Watch from the start. Watch live is there at once; what {@code ask} looks
     * up (null: nothing) comes meanwhile, on threads a check of who's live doesn't fill, and until then the other rows
     * say so (owner, 2026-12-21: on Live now during a refresh, Watch live didn't come). {@code resume}: it opens on
     * Resume ({@link #firstChoice}).
     */
    private static void liveChoices(Activity a, String title, Runnable live, Video v, Store.Progress p, boolean resume, Boolean saved,
                                    java.util.function.Supplier<Found> ask) {
        CHECKING.forget(a); // this menu takes over from a saved live video still being checked on the same screen
        if (ask != null && Workers.askedFull()) { // no menu that would close again at once
            tryAgain(a);
            return;
        }
        Found[] now = {new Found(v, saved)};
        boolean[] checking = {ask != null};
        Sheet s = Sheet.showNamed(a, title, "Live stream",
                rows -> replayRows(rows, a, now[0].v, p, now[0].saved, System.currentTimeMillis(), live, checking[0]));
        if (resume) s.focusRow(firstChoice(s.rows(), true, checking[0]));
        if (ask == null) return;
        ProgressPill pill = ProgressPill.of(a);
        String key = ProgressPill.key("replay", s);
        pill.begin(key, I18n.t("Checking the stream…"));
        java.util.function.Consumer<Found> finish = answer -> {
            pill.end(key);
            now[0] = answer;
            checking[0] = false;
            if (Sheet.current(a) != s) return;
            s.refresh(); // only the rows that changed are drawn again
            Sheet.Row on = s.focused();
            // Still on the Resume it opened on, which turned out not to play: on to Watch live, as a live tile's menu.
            if (resume && on != null && on.off != null && on.title.startsWith("▶")) s.focusRow(firstChoice(s.rows(), true, false));
        };
        // A slow request can still supply the player. Release the sheet and its activity as soon as it closes.
        java.util.concurrent.atomic.AtomicReference<java.util.function.Consumer<Found>> waiting =
                new java.util.concurrent.atomic.AtomicReference<>(finish);
        Runnable task = () -> {
            if (waiting.get() == null) return;
            Found got;
            try {
                got = ask.get();
            } catch (RuntimeException e) { // the menu still settles, with nothing offered that may not play
                got = new Found(v, Boolean.FALSE);
            }
            Found answer = got;
            if (waiting.get() != null) App.MAIN.post(() -> {
                java.util.function.Consumer<Found> accept = waiting.getAndSet(null);
                if (accept != null) accept.accept(answer);
            });
        };
        s.onClose(() -> {
            waiting.set(null);
            Workers.withdraw(task);
            pill.end(key);
        });
        if (!Workers.asked(task)) { // too many look-ups waiting: the same answer as a saved live video's check
            s.dismiss();
            tryAgain(a);
        }
    }

    /** Every look-up still waiting on a slow network: nothing is started, and pressing OK again asks once more. */
    private static void tryAgain(Activity a) {
        notice(a, I18n.t("Press OK to try again."));
    }

    /** "Watch live", at the top of a menu: where a stream that's on is now. */
    static Sheet.Row watchLiveRow(Runnable live) {
        return new Sheet.Row("🔴  Watch live", null, live, false);
    }

    /** The same choices for a live tile and a video's long-press menu: unavailable live options stay shown greyed out. */
    static void replayRows(java.util.List<Sheet.Row> rows, Activity a, Video v, Store.Progress p, Boolean saved, long now, Runnable live, boolean checking) {
        if (v.live) rows.add(watchLiveRow(live));
        String wait = checking ? "Checking the stream…" : null;
        if (p != null && p.resumable()) rows.add(replayRow(resumeRow(a, v, p, null), wait != null ? wait : Replays.canContinue(v, p, saved, now) ? null : Replays.NOT_AVAILABLE));
        rows.add(replayRow(startOverRow(a, v, null), wait != null ? wait : Replays.canPlay(v, saved, 0, now) ? null : Replays.NOT_AVAILABLE));
    }

    /** Puts an "In progress" badge in the top-right corner of a card's picture, or on top of a round one (a stream you've started), or takes it away. */
    static <T extends View> T inProgress(T card, boolean on) {
        if (!(card instanceof ViewGroup) || ((ViewGroup) card).getChildCount() == 0) return card;
        View first = ((ViewGroup) card).getChildAt(0);
        if (!(first instanceof FrameLayout)) return card;
        View there = first.findViewWithTag(IN_PROGRESS);
        if (on == (there != null)) return card;
        if (!on) {
            ((FrameLayout) first).removeView(there);
            return card;
        }
        Context c = card.getContext();
        TextView t = text(c, "In progress", Sp.LABEL, TEXT, true);
        t.setTag(IN_PROGRESS);
        t.setBackground(rounded(LABEL, dp(c, 4)));
        t.setPadding(dp(c, 6), dp(c, 1), dp(c, 6), dp(c, 1));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        ViewGroup.LayoutParams size = first.getLayoutParams();
        if (size.width > 0 && size.width == size.height) { // a channel's round picture has no corner: on its top edge, clear of the face
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            // On one line, over the room its ring has at the sides too.
            t.setSingleLine(true);
            t.setPadding(dp(c, 4), dp(c, 1), dp(c, 4), dp(c, 1));
            lp.setMargins(-first.getPaddingLeft(), -first.getPaddingTop(), -first.getPaddingRight(), 0);
            ((FrameLayout) first).setClipToPadding(false);
        } else lp.setMargins(0, dp(c, 4), dp(c, 4), 0);
        ((FrameLayout) first).addView(t, lp);
        return card;
    }

    private static final String IN_PROGRESS = "in-progress";

    /** Started and not finished. */
    static boolean started(Store.Progress p) {
        return p != null && p.resumable();
    }

    /** From inside the player, the highlighted stream changes in place; elsewhere the player opens. */
    private static void play(Activity a, Channel c, Video v, long startMs, boolean atLive) {
        CHECKING.forget(a); // a stream still being checked for this screen isn't opened over this one
        if (a instanceof MultiView && !a.isFinishing()) ((MultiView) a).playHere(c, v, startMs, atLive);
        else MultiView.play(a, c, v, startMs, atLive);
    }

    /** The wait {@link #watchFromStart} puts up for the stream whose threads are {@code io}. */
    static String fromStartWait(java.util.concurrent.ExecutorService io) {
        return ProgressPill.key("fromStart", io);
    }

    /**
     * Fetches the recording of a live stream and opens it from the start (or where you left off). {@code start} puts it
     * in the place of the stream that asked ({@link StreamView#playInPlace}), which may no longer be the highlighted one
     * when the answer comes.
     */
    static void watchFromStart(Activity a, Channel c, Store store, java.util.concurrent.ExecutorService io, android.os.Handler main,
                               java.util.function.ObjLongConsumer<Video> start) {
        Object mine = CHECKING.ask(io, c.key()); // this stream's own: chosen again while it looks, it looks once
        if (mine == null) return;
        ProgressPill pill = ProgressPill.of(a);
        String wait = fromStartWait(io);
        pill.begin(wait, I18n.t("Checking the stream…"));
        io.execute(() -> {
            final Video v = Replays.recording(c, 0);
            main.post(() -> {
                pill.end(wait);
                if (!stillOpens(io, mine, a)) return;
                if (v == null) {
                    notice(a, I18n.t(Replays.NOT_AVAILABLE));
                    return;
                }
                openFromStart(a, v, store, start);
            });
        });
    }

    static Channel channelOf(Video v) {
        Channel c = new Channel();
        c.service = v.service;
        c.id = v.channelId;
        c.login = v.channelLogin;
        c.name = v.channelName;
        c.avatar = v.avatar;
        return c;
    }

    /**
     * Follow or Unfollow a channel: the one row every menu uses. {@code c} is asked when the menu is built and again on
     * the press (a playing stream's channel is filled in after it opens); {@code then} hears which channel changed.
     */
    static Sheet.Row followRow(Store store, java.util.function.Supplier<Channel> c, java.util.function.Consumer<Channel> then, boolean keepOpen) {
        Channel shown = c.get();
        return new Sheet.Row(shown != null && store.isFollowed(shown) ? "★  Unfollow" : "☆  Follow", null, () -> {
            Channel ch = c.get();
            if (ch == null) return;
            if (store.isFollowed(ch)) store.unfollow(ch);
            else store.follow(ch);
            then.accept(ch);
        }, keepOpen);
    }

    /**
     * A stream's or video's channel in a menu, by its name: opens the channel's page, where following, groups and
     * past streams are. {@code c} is asked on the press, since a playing stream's channel is filled in after it opens.
     */
    static Sheet.Row channelRow(Activity a, String name, java.util.function.Supplier<Channel> c) {
        Sheet.Row row = new Sheet.Row("👤  " + name, "Open the channel", () -> ChannelActivity.open(a, c.get()), false).opens();
        return row.named();
    }

    /** Hold OK on a video: watch later, mark watched, forget position, its channel (OK itself offers Resume and the start). */
    static void videoOptions(Activity a, Video v, Store store, Runnable changed) {
        Sheet.showNamed(a, v.title, "Video", rows -> {
            Store.Progress p = store.get(v);
            boolean queued = store.inWatchLater(v);
            if (!v.live) rows.add(new Sheet.Row(queued ? "✓  Remove from Watch later" : "🕒  Add to Watch later",
                    queued ? "In your Watch later row on home" : "Save to Watch later on home", () -> {
                if (queued) store.removeWatchLater(v);
                else notice(a, store.addWatchLater(v));
                changed.run();
            }, false));
            if (p == null || !p.finished()) rows.add(new Sheet.Row("✓  Mark as watched", null, () -> {
                store.markWatched(v);
                changed.run();
            }, false));
            if (p != null) rows.add(new Sheet.Row("✕  Forget my position", null, () -> {
                store.clear(v);
                changed.run();
            }, false));
            Channel c = channelOf(v);
            rows.add(channelRow(a, v.channelName, () -> c));
            addGroupsRow(rows, a, store, c);
            rows.add(hideRow(a, store, c, changed));
        }).options();
    }

    /**
     * Hold OK on a channel, wherever it shows (Home's rows, recently watched, search): the same rows everywhere, then
     * the place's own ones ({@code extra}). {@code changed} runs after following, groups or hiding change.
     */
    static void channelSheet(Activity a, Store store, Channel c, Runnable changed, Sheet.Row... extra) {
        channelSheet(a, store, c, changed, null, extra);
    }

    /** The same, with {@code first} (when there is one) at the top: what only this screen can do. */
    static void channelSheet(Activity a, Store store, Channel c, Runnable changed, Sheet.Row first, Sheet.Row[] extra) {
        channelSheet(a, store, c, changed, first, extra, true);
    }

    /** {@code groups} false: without the row for its groups (the Following screen: the Groups screen is where those are kept). */
    static void channelSheet(Activity a, Store store, Channel c, Runnable changed, Sheet.Row first, Sheet.Row[] extra, boolean groups) {
        Sheet.showNamed(a, c.name, "", rows -> {
            if (first != null) rows.add(first);
            rows.add(new Sheet.Row("👤  Open channel", "Past streams and info", () -> ChannelActivity.open(a, c), false).opens());
            if (groups) addGroupsRow(rows, a, store, c);
            rows.add(followRow(store, () -> c, x -> {
                if (changed != null) changed.run();
            }, false));
            rows.add(hideRow(a, store, c, changed));
            java.util.Collections.addAll(rows, extra);
        }).options();
    }

    /**
     * "Hide channel" for a hold-OK menu: it's no longer suggested or shown in live lists and past streams. For a channel
     * that is hidden already, the way back: "Unhide".
     */
    static Sheet.Row hideRow(Activity a, Store store, Channel c, Runnable changed) {
        boolean hidden = store.isHidden(c);
        String title = hidden ? "👁  " + I18n.t("Unhide") : "🚫  " + I18n.t("Hide channel");
        String note = hidden ? I18n.t("Hidden") : I18n.t("Not shown in lists or pop-ups") + "\n" + I18n.t("Unhide in Settings ▶ Services"); // on a line of its own (owner, 2026-12-29)
        return new Sheet.Row(title, note, () -> {
            store.setHidden(c, !hidden);
            saysHidden(a, c.name == null || c.name.isEmpty() ? c.id : c.name, !hidden);
            if (changed != null) changed.run();
        }, false);
    }

    /**
     * For a list that drops a tile when its channel is hidden: what to run after each change made from the tile's menu.
     * {@code gone} runs when the channel has just been hidden, not for other changes to one that was hidden already
     * (following it, its groups).
     */
    static Runnable whenHidden(Store store, Channel c, Runnable gone) {
        boolean[] was = {store.isHidden(c)};
        return () -> {
            boolean now = store.isHidden(c);
            if (now && !was[0]) gone.run();
            was[0] = now;
        };
    }

    /** Pure-black OLED-friendly dim screen overlay for audio-only listening; any key wakes it. */
    static FrameLayout dimOverlay(Context c, String label) {
        FrameLayout f = new FrameLayout(c);
        f.setBackgroundColor(0xFF000000);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView title = label == null || label.isEmpty() ? text(c, "Audio playing", Sp.NAME, 0xFF555E66, true)
                : rawText(c, label, Sp.NAME, 0xFF555E66, true);
        title.setGravity(Gravity.CENTER);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(title);
        TextView hint = text(c, "Audio only. Lowest picture quality. Press any key for the picture", Sp.SMALL, 0xFF3E464D, false);
        hint.setPadding(0, dp(c, 8), 0, 0);
        box.addView(hint);
        f.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        f.setVisibility(View.GONE);
        return f;
    }

    /**
     * A past stream's bookmarks: add one here, jump to one, hold OK on one to delete it, or delete them all.
     * Back returns to {@code back} (the options menu).
     */
    static void bookmarksSheet(Activity a, Video v, Store store, java.util.function.LongSupplier now,
                               java.util.function.LongConsumer onJump, Runnable onChanged, Runnable back) {
        Runnable reopen = () -> bookmarksSheet(a, v, store, now, onJump, onChanged, back);
        Sheet.show(a, "Bookmarks", rows -> {
            long at = now.getAsLong();
            rows.add(new Sheet.Row("🔖  Bookmark this spot", I18n.f("Save %s", clock(at)), () -> {
                store.addBookmark(v, at);
                if (onChanged != null) onChanged.run();
                notice(a, I18n.f("Bookmarked at %s", clock(at)));
            }, true));
            java.util.List<Long> bms = store.bookmarks(v);
            for (Long ms : bms) {
                rows.add(new Sheet.Row(I18n.f("📍  Jump to %s", clock(ms)), null, () -> onJump.accept(ms), false)
                        .hold(() -> confirm(a, I18n.f("Bookmark at %s", clock(ms)), "🗑  Delete", () -> {
                            store.removeBookmark(v, ms);
                            if (onChanged != null) onChanged.run();
                            reopen.run();
                        }).onBack(reopen)));
            }
            if (!bms.isEmpty()) {
                rows.add(new Sheet.Row("🗑  Delete all bookmarks", I18n.bookmarks(bms.size()), () ->
                        confirm(a, "Delete all bookmarks?", "🗑  Delete all", () -> {
                            store.clearBookmarks(v);
                            if (onChanged != null) onChanged.run();
                            reopen.run();
                        }).onBack(reopen), false));
            }
        }).hint("Hold OK  delete").onBack(back);
    }

    /**
     * A setting with several choices as a sub-menu: every choice listed, the current one ticked. Choosing one
     * applies it and goes {@code back} (to the options menu), as Back does.
     */
    static void choiceSheet(Activity a, String title, String[] labels, int current, java.util.function.IntConsumer pick, Runnable back) {
        choiceSheet(a, null, title, labels, null, current, pick, back);
    }

    /** With a picture before each choice ({@link Icons} paths, in the labels' order). */
    static void choiceSheet(Activity a, String title, String[] labels, String[] icons, int current, java.util.function.IntConsumer pick, Runnable back) {
        choiceSheet(a, null, title, labels, icons, current, pick, back);
    }

    /**
     * The colours a highlight's outline can have ({@link Highlight#COLORS}), a swatch of each before its name, the one it
     * has now ({@code now}) ticked; {@code pick} is given the place of the one chosen.
     */
    static void colorSheet(Activity a, Highlight h, int now, java.util.function.IntConsumer pick, Runnable back) {
        choiceSheet(a, null, SettingsActivity.label(h.key), SettingsActivity.names(Highlight.COLORS, Highlight::colorName), null, Highlight.COLORS,
                SettingsActivity.at(Highlight.COLORS, now), pick, back);
    }

    /** {@code anchor}: the pill it drops down from (no title then); null for a sheet of its own. */
    static void choiceSheet(Activity a, View anchor, String title, String[] labels, String[] icons, int current,
                                    java.util.function.IntConsumer pick, Runnable back) {
        choiceSheet(a, anchor, title, labels, icons, null, current, pick, back);
    }

    /** {@code swatches}: a colour for each choice, drawn as a dot before its name (then no {@code icons}); null: none. */
    private static Sheet choiceSheet(Activity a, View anchor, String title, String[] labels, String[] icons, int[] swatches, int current,
                                    java.util.function.IntConsumer pick, Runnable back) {
        Sheet.Rows options = rows -> {
            for (int i = 0; i < labels.length; i++) {
                final int k = i;
                Sheet.Row r = new Sheet.Row(Sheet.tick(i == current) + I18n.t(labels[i]), null, () -> {
                    pick.accept(k);
                    if (back != null) back.run();
                }, false);
                rows.add(swatches != null ? r.iconFirst(Icons.DOT).tint(swatches[i]) : icons == null ? r : r.iconFirst(icons[i]));
            }
        };
        if (anchor != null) {
            Sheet.dropdown(a, anchor, options);
            return null;
        }
        Sheet s = Sheet.show(a, title, options).onBack(back);
        s.focusRow("✓");
        return s;
    }

    /** Asks before something is removed or cleared: {@code yes} does it; Keep it leaves it, and goes where Back goes. */
    static Sheet confirm(Activity a, String question, String yes, Runnable run) {
        Sheet[] asked = {null};
        asked[0] = Sheet.show(a, question, rows -> {
            rows.add(new Sheet.Row(yes, null, run, false));
            rows.add(new Sheet.Row("✕  Keep it", null, () -> asked[0].wentBack(), false));
        });
        return asked[0];
    }

    /** Follow / Following button. */
    static TextView followButton(Activity a, Store store, Channel c, Runnable onChange) {
        TextView b = button(a, "", Icons.STAR);
        Runnable label = () -> {
            boolean on = store.isFollowed(c);
            b.setText(on ? I18n.t("Following ✓").replace(" ✓", "") : I18n.t("Follow")); // the star says it; "Following" alone is the menu's list, another word in some languages
            b.setCompoundDrawablesRelative(Icons.drawable(a, on ? Icons.STAR : Icons.STAR_EMPTY, 18), null, null, null);
        };
        label.run();
        b.setOnClickListener(v -> {
            if (store.isFollowed(c)) store.unfollow(c);
            else store.follow(c);
            label.run();
            if (onChange != null) onChange.run();
        });
        return b;
    }



    /** A channel's Groups row, for one that is known by its id: which home rows it is in, or how to add it to one. */
    static void addGroupsRow(java.util.List<Sheet.Row> rows, Activity a, Store store, Channel c) {
        addGroupsRow(rows, a, store, c, null);
    }

    /** The same; {@code after} (when there is one) runs after each change too: adding to a group also follows, which the place may show. */
    static void addGroupsRow(java.util.List<Sheet.Row> rows, Activity a, Store store, Channel c, Runnable after) {
        if (c == null || c.id == null || c.id.isEmpty()) return;
        boolean followed = store.isFollowed(c);
        java.util.List<String> groups = store.groupsOf(c);
        String note = !followed ? I18n.t("Adding to a group also follows the channel")
                : groups.isEmpty() ? I18n.t("Add to a home row") : dots(groups.toArray(new String[0]));
        rows.add(new Sheet.Row("📁  Groups", note, () -> {
            Runnable tell = groupsChanged(a, store, c, followed);
            groupSheet(a, store, c, after == null ? tell : () -> {
                tell.run();
                after.run();
            });
        }, false).opens().namedValue());
    }

    /** After each change to a channel's groups from a menu: the screen under the menu shows it. */
    static Runnable groupsChanged(Activity a, Store store, Channel c, boolean followed) {
        return new Runnable() {
            boolean wasFollowed = followed;

            public void run() {
                if (a instanceof MainActivity) {
                    boolean added = !wasFollowed && store.isFollowed(c);
                    ((MainActivity) a).onGroupChange(added);
                    wasFollowed |= added;
                } else Screens.tell(a);
            }
        };
    }

    static Sheet.Row membershipRow(Store store, Channel c, Store.Group g, String holds, Runnable onChange) {
        boolean in = g.keys.contains(LiveState.key(c));
        return new Sheet.Row(Sheet.box(in) + (holds == null ? c.name : g.name),
                holds, () -> {
            if (store.setInGroup(g.name, c, !in) && onChange != null) onChange.run();
        }, true).named();
    }

    /** Makes a new group, then does {@code made} with its name. */
    static void newGroup(Activity a, Store store, java.util.function.Consumer<String> made) {
        String[] typed = {""};
        Sheet[] ref = {null};
        ref[0] = Sheet.show(a, "New group", rows -> {
            String q = typed[0].trim();
            if (q.isEmpty()) return;
            rows.add(store.group(q) != null ? new Sheet.Row("A group with this name already exists", null, () -> {}, true) : createGroupRow(q, null, () -> {
                store.addGroup(q);
                made.accept(q);
            }));
        }).small().entry(WebAccess.words("New group name (or type from phone)", "New group name"), text -> {
            typed[0] = text;
            if (ref[0] != null) ref[0].refresh();
        }, null);
        ref[0].focusSearch();
    }

    private static Sheet.Row createGroupRow(String name, String note, Runnable create) {
        return new Sheet.Row(I18n.f("➕  Create \"%s\"", name), note, create, false);
    }

    /** Assign a channel to follow groups, create new groups, or delete empty/old ones. */
    static void groupSheet(Activity a, Store store, Channel c, Runnable onChange) {
        final String[] typed = {""};
        final Sheet[] ref = {null};
        ref[0] = Sheet.show(a, I18n.f("Groups · %s", c.name), rows -> {
            String q = typed[0].trim();
            java.util.List<Store.Group> all = store.groups();
            java.util.List<Store.Followed> followed = shownFollowed(store);
            java.util.List<String> categories = store.categories();
            boolean exists = false;
            for (Store.Group g : all) if (g.name.equalsIgnoreCase(q)) exists = true;
            if (!q.isEmpty() && !exists) {
                rows.add(createGroupRow(q, I18n.f("Adds %s to a new home row", c.name), () -> {
                    store.addGroup(q);
                    store.setInGroup(q, c, true);
                    typed[0] = "";
                    if (onChange != null) onChange.run();
                }));
            }
            for (Store.Group g : all) rows.add(membershipRow(store, c, g, Store.holds(g, followed, categories), onChange));
            if (all.isEmpty() && q.isEmpty()) {
                rows.add(new Sheet.Row("📁  No groups yet", WebAccess.words("Type a name above or from your phone to create one", "Type a name above to create one"), () -> {}, true));
            }
            if (!all.isEmpty()) rows.add(new Sheet.Row("🗑  Delete a group", null, () -> deleteGroupSheet(a, store, onChange), false).opens());
        }).entry(WebAccess.words("New group name (or type from phone)", "New group name"), text -> {
            typed[0] = text;
            if (ref[0] != null) ref[0].refresh();
        }, null);
    }

    /** Shared Services dropdown sheet for Home, Search & browse, and Groups. */
    static void serviceSheet(Activity a, View anchor, java.util.List<Service> services, Service current,
                             java.util.function.Consumer<Service> onPick) {
        serviceSheet(a, anchor, services, null, -1, current, onPick);
    }

    static void serviceSheet(Activity a, View anchor, java.util.List<Service> services, java.util.Map<Service, Integer> counts,
                             int allTotal, Service current, java.util.function.Consumer<Service> onPick) {
        Sheet.dropdown(a, anchor, rows -> serviceFilterRows(rows, services, counts, allTotal, current, onPick));
    }

    /** Shared service choice rows for standalone dropdown sheets and inline Sheet filter pickers. */
    static void serviceFilterRows(java.util.List<Sheet.Row> rows, java.util.List<Service> services,
                                  java.util.Map<Service, Integer> counts, int allTotal, Service current,
                                  java.util.function.Consumer<Service> onPick) {
        String allLabel = I18n.t("All services") + (allTotal >= 0 ? " (" + allTotal + ")" : "");
        rows.add(new Sheet.Row(Sheet.tick(current == null) + allLabel, null, () -> {
            if (current != null) onPick.accept(null);
        }, false).iconFirst((Service) null));
        serviceRows(rows, services, counts, current, onPick);
    }

    /** A dropdown of these services alone, one always picked: whose list a name goes on. */
    static void servicePicker(Activity a, View anchor, java.util.List<Service> services, Service current, java.util.function.Consumer<Service> onPick) {
        Sheet.dropdown(a, anchor, rows -> serviceRows(rows, services, null, current, onPick));
    }

    private static void serviceRows(java.util.List<Sheet.Row> rows, java.util.List<Service> services, java.util.Map<Service, Integer> counts, Service current,
                                    java.util.function.Consumer<Service> onPick) {
        for (Service s : services) {
            Integer n = counts == null ? null : counts.get(s);
            String label = s.label + (counts != null ? " (" + (n == null ? 0 : n) + ")" : "");
            rows.add(new Sheet.Row(Sheet.tick(current == s) + label, null, () -> {
                if (current != s) onPick.accept(s);
            }, false).iconFirst(s));
        }
    }

    /** Collapsible service dropdown filter pill for Sheet pickers. */
    static Sheet.Filter serviceFilter(java.util.List<Service> services, Service[] selected) {
        return serviceFilter(services, selected, null);
    }

    /** {@code counts}: how many each service has in the list now, said beside its name as on Home (null: not said). */
    static Sheet.Filter serviceFilter(java.util.List<Service> services, Service[] selected, java.util.function.Supplier<java.util.Map<Service, Integer>> counts) {
        return new Sheet.Filter(Icons.TV,
                () -> (selected[0] == null ? I18n.t("All services") : selected[0].label) + " ▾",
                () -> selected[0] != null,
                rows -> {
                    java.util.Map<Service, Integer> n = counts == null ? null : counts.get();
                    int all = n == null ? -1 : 0;
                    if (n != null) for (int one : n.values()) all += one;
                    serviceFilterRows(rows, services, n, all, selected[0], s -> selected[0] = s);
                },
                () -> selected[0] = null,
                () -> selected[0]);
    }

    /** The names of a list of choices, for {@link #choiceSheet}. */
    static String[] labels(java.util.List<String> choices, java.util.function.Function<String, String> name) {
        String[] out = new String[choices.size()];
        for (int i = 0; i < out.length; i++) out[i] = name.apply(choices.get(i));
        return out;
    }

    static void sortGroup(Activity a, Store store, Store.Group g, Runnable onChange) {
        sortGroup(a, null, store, g, onChange);
    }

    static void sortGroup(Activity a, View anchor, Store store, Store.Group g, Runnable onChange) {
        Sheet s = choiceSheet(a, anchor, "", labels(GroupSort.ALL, GroupSort::label), null, null, GroupSort.ALL.indexOf(g.sort), i -> {
            String sort = GroupSort.ALL.get(i);
            if (store.setGroupSort(g.name, sort) && onChange != null) onChange.run();
        }, null);
        if (anchor == null) s.named(g.name);
    }

    /** Each followed channel's profile picture: the one saved with the follow, else the one it came with (a live check doesn't always bring it). */
    static java.util.function.Function<Channel, String> avatars(Store store) {
        java.util.Map<String, String> saved = new java.util.HashMap<>();
        for (Store.Followed f : shownFollowed(store)) saved.put(LiveState.key(f), f.avatar);
        return c -> J.first(saved.get(LiveState.key(c)), c.avatar);
    }

    static java.util.List<Store.Followed> shownFollowed(Store store) {
        java.util.List<Store.Followed> follows = store.allFollowed();
        follows.removeIf(f -> !Provider.shown(f.service));
        return follows;
    }

    /** Followed channels resolved with live state and sorted alphabetically by name. */
    static java.util.List<Channel> followedAlphabetical(java.util.List<Store.Followed> follows,
                                                        java.util.Map<String, Channel> live) {
        java.util.List<Channel> out = new java.util.ArrayList<>(follows.size());
        for (Store.Followed f : follows) {
            Channel l = live == null ? null : live.get(LiveState.key(f));
            out.add(l != null ? l : f.channel());
        }
        out.sort((a, b) -> {
            int cmp = a.name.compareToIgnoreCase(b.name);
            return cmp != 0 ? cmp : a.service.label.compareToIgnoreCase(b.service.label);
        });
        return out;
    }


    /** Alphabetical picker of all followed streams to add/remove from a group, with service & live icons. */
    static void groupMembers(Activity a, Store store, String name, Runnable onChange) {
        java.util.List<Channel> all = followedAlphabetical(shownFollowed(store), LiveState.liveNow());
        java.util.List<Service> present = new java.util.ArrayList<>();
        for (Channel ch : all) if (!present.contains(ch.service)) present.add(ch.service);
        present.sort((x, y) -> x.label.compareToIgnoreCase(y.label));
        final String[] query = {""};
        final Service[] svcFilter = {null};
        final Sheet[] ref = {null};
        ref[0] = Sheet.show(a, "Add stream", rows -> {
            Store.Group group = store.group(name);
            if (group == null) return;
            for (Channel ch : all) {
                if (svcFilter[0] != null && ch.service != svcFilter[0]) continue;
                if (!ch.named(query[0])) continue;
                rows.add(membershipRow(store, ch, group, null, onChange).badge(ch.service, ch.live));
            }
            if (rows.isEmpty()) {
                rows.add(new Sheet.Row(all.isEmpty() ? "Follow channels to see them here" : "No channels found", null, () -> {}, true));
            }
        }).search("Search channels you follow…", text -> {
            query[0] = text;
            if (ref[0] != null) ref[0].refresh();
        });
        if (present.size() > 1) {
            ref[0].filters(java.util.Collections.singletonList(serviceFilter(present, svcFilter)));
        }
    }

    /** A followed category's menu (the Following screen): its live streams, the groups it's in, or unfollow it. {@code name}: {@link Category#ref}. */
    static void categorySheet(Activity a, Store store, String name, Runnable changed) {
        Sheet.show(a, Categories.label(name), rows -> {
            rows.add(new Sheet.Row("🔴  Live streams", "In Search & browse", () -> SearchActivity.browse(a, name), false).opens());
            // The groups it's in, ticked: everyone live in it is in those groups' rows on Home.
            java.util.List<String> followed = store.categories();
            for (Store.Group g : store.groups()) rows.add(categoryGroupRow(store, followed, name, g, changed));
            rows.add(new Sheet.Row("★  Unfollow", null, () -> {
                if (store.unfollowCategory(name) && changed != null) changed.run();
            }, false));
        });
    }

    /** A category's row in a group's list of them: ticked while it's in the group. */
    static Sheet.Row categoryRow(Store store, java.util.List<String> followed, String category, Store.Group g, Runnable onChange) {
        return categoryTick(store, followed, category, g, Category.name(category), onChange).badge(Category.service(category), false);
    }

    /** A group's row in a category's menu: ticked while the category is in it. */
    static Sheet.Row categoryGroupRow(Store store, java.util.List<String> followed, String category, Store.Group g, Runnable onChange) {
        return categoryTick(store, followed, category, g, "📁  " + g.name, onChange);
    }

    /**
     * A tick for a category being in a group, called {@code title}: pressing it puts it in or takes it out, and the
     * menu stays. {@code followed}: the categories followed, read once for all the rows of a menu.
     */
    private static Sheet.Row categoryTick(Store store, java.util.List<String> followed, String category, Store.Group g, String title, Runnable onChange) {
        boolean in = Store.nameAt(Store.shownCats(g, followed), category) >= 0;
        return new Sheet.Row(Sheet.box(in) + title, null, () -> {
            if (store.setCategoryInGroup(g.name, category, !in) && onChange != null) onChange.run();
        }, true).named();
    }

    /** A search waits this long after the last letter typed before it asks the services. */
    static final int TYPING_MS = 450;

    /** What the categories in a group's list are ({@link Category#ref} each), with nothing typed: the ones followed; with a name typed: those like it, then what the services found. */
    static java.util.List<String> groupCategoryChoices(java.util.List<String> followed, String typed, java.util.List<String> found) {
        java.util.List<String> out = Category.like(followed, typed);
        if (!typed.trim().isEmpty()) for (String c : found) if (Store.nameAt(out, c) < 0) out.add(c);
        return out;
    }

    /**
     * The categories (games) in a group: everyone live in one is in the group's row after its channels. Lists the ones
     * followed; a name typed finds any category, and one put in the group is followed too.
     */
    static void groupCategories(Activity a, Store store, String name, Runnable onChange) {
        final String[] query = {""};
        final java.util.List<String>[] found = new java.util.List[]{new java.util.ArrayList<String>()};
        final java.util.List<Category>[] pictured = new java.util.List[]{new java.util.ArrayList<Category>()};
        // One found by name and put in the group is followed: the picture it came with is kept, not looked up again.
        final Runnable changed = () -> {
            store.keepCategoryArt(pictured[0]);
            if (onChange != null) onChange.run();
        };
        final int[] gen = {0};
        final Sheet[] ref = {null};
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable find = () -> {
            final String q = query[0].trim();
            final int mine = ++gen[0];
            java.util.List<Provider> services = Provider.readyOnes();
            Workers.asked(() -> { // someone is waiting on it; the services' own searches run on the shared threads
                java.util.List<Category> cats = Browse.categoriesNamed(q, services);
                java.util.List<String> got = Category.refs(cats);
                main.post(() -> {
                    if (mine != gen[0] || ref[0] == null || ref[0].getParent() == null || got.equals(found[0])) return;
                    found[0] = got;
                    pictured[0] = cats;
                    ref[0].refresh();
                });
            });
        };
        ref[0] = Sheet.show(a, "Add category", rows -> {
            Store.Group group = store.group(name);
            if (group == null) return;
            java.util.List<String> followed = store.categories();
            for (String c : groupCategoryChoices(followed, query[0], found[0])) rows.add(categoryRow(store, followed, c, group, changed));
            if (rows.isEmpty()) {
                rows.add(new Sheet.Row(query[0].trim().isEmpty() ? "Type a game or category's name above" : "No categories found", null, () -> {
                    if (ref[0] != null) ref[0].focusSearch();
                }, true));
            }
        }).search("Search games and categories…", text -> {
            query[0] = text;
            main.removeCallbacks(find);
            gen[0]++; // an answer for what was typed before isn't shown
            if (text.trim().isEmpty()) found[0] = new java.util.ArrayList<>();
            else main.postDelayed(find, TYPING_MS);
            if (ref[0] != null) ref[0].refresh();
        }).onClose(() -> {
            gen[0]++;
            main.removeCallbacks(find);
        });
    }

    static void editGroup(Activity a, Store store, Store.Group selected, Runnable onChange) {
        // The action strip can be reused across membership changes.
        Store.Group g = store.group(selected.name);
        if (g == null) return;
        Sheet.showNamed(a, g.name, "", rows -> {
            java.util.List<Store.Followed> follows = shownFollowed(store);
            int count = Store.countIn(g, follows);
            if (!follows.isEmpty()) rows.add(new Sheet.Row("Add stream", I18n.channels(count),
                    () -> groupMembers(a, store, g.name, onChange), false).opens());
            Store.Group now = store.group(g.name); // its categories as they are now: the list of them stays open over this one
            rows.add(new Sheet.Row("Add category", Categories.count(now == null ? 0 : Store.shownCats(now, store.categories()).size()),
                    () -> groupCategories(a, store, g.name, onChange), false).opens());
            if (!(a instanceof GroupActivity)) { // there it has a pill
                rows.add(new Sheet.Row("Sort", GroupSort.label(g.sort), () -> sortGroup(a, store, g, onChange), false).opens());
            }
            rows.add(new Sheet.Row("Rename", null, () -> {
                String[] name = {g.name};
                Sheet sheet = Sheet.show(a, "Rename", choices -> choices.add(new Sheet.Row("Save", null, () -> {
                    String trimmed = name[0].trim();
                    if (trimmed.isEmpty() || g.name.equals(trimmed)) return;
                    if (!renameGroup(store, trimmed, g, selected)) notice(a, I18n.t("A group with this name already exists"));
                    else if (onChange != null) onChange.run();
                }, false))).small().entry(WebAccess.words("New group name (or type from phone)", "New group name"), text -> name[0] = text, null);
                sheet.searchBox().setText(g.name);
                sheet.searchBox().selectAll();
                sheet.focusSearch();
            }, false).opens());
            rows.add(deleteGroupRow(a, store, g, "Delete", null, onChange));
        }).options(row -> { // Back from one of its lists comes here, not out of both
            editGroup(a, store, selected, onChange);
            Sheet again = Sheet.current(a);
            if (again != null) again.focusRow(row);
        });
    }

    /** Renames the group in the store and in the copies of it read before: a screen finds the group it shows by its copy's name. */
    static boolean renameGroup(Store store, String to, Store.Group... copies) {
        if (!store.renameGroup(copies[0].name, to)) return false;
        for (Store.Group g : copies) g.name = to;
        return true;
    }

    private static Sheet.Row deleteGroupRow(Activity a, Store store, Store.Group g, String title, String note, Runnable onChange) {
        return new Sheet.Row(title, note, () -> confirm(a, I18n.f("Delete the group “%s”?", g.name), "🗑  Delete", () -> {
            if (store.deleteGroup(g.name) && onChange != null) onChange.run();
        }), false);
    }

    private static void deleteGroupSheet(Activity a, Store store, Runnable onChange) {
        Sheet.show(a, "Delete group", rows -> {
            java.util.List<Store.Followed> followed = store.allFollowed();
            java.util.List<String> categories = store.categories();
            for (Store.Group g : store.groups()) {
                rows.add(deleteGroupRow(a, store, g, "🗑  " + g.name, Store.holds(g, followed, categories), onChange).named());
            }
        });
    }

    static void fullScreenBg(Activity a) {
        a.getWindow().setBackgroundDrawable(new ColorDrawable(BG));
    }

    /**
     * The message on returning to where a live stream is now, the same from every player. It says what's on, in
     * words that can't be taken for a button to press (owner, 2026-12-23: it was "Back to live"; 2026-12-24: without "again").
     */
    static void liveAgain(Context c) {
        notice(c, I18n.t("Watching live"));
    }

    /** The message after a channel is hidden, or shown again. */
    static void saysHidden(Context a, String name, boolean hidden) {
        saysListed(a, NameList.HIDDEN, name, hidden);
    }

    /** The message after {@code entry} is put on one of chat's lists, or taken off it. */
    static void saysListed(Context a, NameList list, String entry, boolean on) {
        notice(a, I18n.f(on ? list.added : list.removed, entry));
    }

    /**
     * A short message ("Watching live", "Saved"): the app's pill on the screen in front, without the spinner. Any thread.
     * Between screens it waits for the next one; with no Sidestream screen showing (the sleep timer, the phone page) it's
     * Android's toast, the only kind that shows over other apps.
     */
    static void notice(Context c, CharSequence text) {
        if (text == null || text.length() == 0) return;
        App.MAIN.post(() -> notice(text.toString(), 2));
    }

    private static void notice(String text, int tries) {
        Activity a = App.current();
        if (a != null && !a.isFinishing() && !a.isDestroyed()) {
            long ms = noticeMs(text);
            ProgressPill.of(a).note(text, ms);
            noticeText = text;
            noticeUntil = android.os.SystemClock.uptimeMillis() + ms;
            noticeOn = new java.lang.ref.WeakReference<>(a);
            return;
        }
        if (tries > 0) {
            App.MAIN.postDelayed(() -> notice(text, tries - 1), 400);
            return;
        }
        android.widget.Toast.makeText(Provider.app, text, text.length() > 40 ? android.widget.Toast.LENGTH_LONG : android.widget.Toast.LENGTH_SHORT).show();
    }

    /** The notice up now, so a screen opened right after it ("Back to …", then the stream) shows the rest of it. Main thread. */
    private static String noticeText;
    private static long noticeUntil;
    private static java.lang.ref.WeakReference<Activity> noticeOn = new java.lang.ref.WeakReference<>(null);

    /** A screen came to the front (App's tracker): the notice still up on the one before carries on here. */
    static void carryNotice(Activity a) {
        if (noticeText == null) return;
        long left = noticeLeft(noticeUntil, android.os.SystemClock.uptimeMillis());
        if (left == 0) {
            noticeText = null;
            return;
        }
        if (noticeOn.get() == a) return; // back on the screen it's on
        ProgressPill.of(a).note(noticeText, left);
        noticeOn = new java.lang.ref.WeakReference<>(a);
    }

    /** What's left of a notice to show on the next screen; 0 when too little is left to read. */
    static long noticeLeft(long until, long now) {
        long left = until - now;
        return left < 1000 ? 0 : left;
    }

    /** Long enough to read: 3 s, more for longer messages, at most 7 s. */
    static long noticeMs(String text) {
        return Math.max(3000, Math.min(7000, 1500 + 50L * text.length()));
    }
}

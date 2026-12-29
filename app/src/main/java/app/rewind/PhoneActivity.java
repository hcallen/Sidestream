package app.rewind;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** The QR code for the companion website (the phone & computer page) and what it can do; how to turn it on while it's off. */
public class PhoneActivity extends Activity {
    private SideBar side;

    private static final String SECTION = "section", TITLE = "title";

    /** For one thing done on the website: says where it is there. {@code section}: its place in the website's menu, as in Settings; null: no place in particular. */
    static void open(Context c, String section, String title) {
        c.startActivity(new Intent(c, PhoneActivity.class).putExtra(SECTION, section).putExtra(TITLE, title));
    }

    /** Phone & computer chosen in the menu while it's open for one thing: back to all the website is for. */
    void everything() {
        if (getIntent().getStringExtra(SECTION) == null) return;
        getIntent().removeExtra(SECTION);
        recreate();
    }

    /** What to do on the website for something in that section, after opening it. */
    static List<String> steps(String section, boolean code) {
        List<String> steps = new ArrayList<>();
        steps.add(I18n.t("Scan the code with your phone, or open the address on the left in any browser on your computer (same network)."));
        if (code) steps.add(I18n.t("Enter the code shown on the left if the website asks for it"));
        for (String[] s : SettingsActivity.SECTIONS)
            if (s[0].equals(section)) steps.add(I18n.f("Choose %s in the website's menu (the QR code opens it for you)", quoted(s[2])));
        if (SettingsActivity.BACKUP.equals(section)) {
            steps.add(I18n.f("To save a backup, choose %s", quoted("Download backup")));
            steps.add(I18n.f("To restore one, go to %s and choose its file", quoted("Restore")));
        } else if (SettingsActivity.TWITCH.equals(section)) steps.add(I18n.f("Paste your client ID and choose %s", quoted("Save")));
        else steps.add(I18n.f("Follow the steps under %s", quoted("Import")));
        return steps;
    }

    private static String quoted(String name) {
        return "“" + I18n.t(name) + "”";
    }

    /** What this screen shows, to draw it again only when that changed: the address, and whether a code is asked for. */
    private static String shown() {
        WebAccess web = WebAccess.get();
        return web.siteOn() ? PhoneLink.url() + " " + web.codeOn() : "off";
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Provider.init(this);
        Ui.fullScreenBg(this);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setPadding(Ui.dp(this, 48), Ui.dp(this, 32), Ui.dp(this, 48), Ui.dp(this, 32));

        String shown = shown();
        side = SideBar.secondary(this, () -> {
            PhoneLink.startGlobal();
            if (!shown.equals(shown())) recreate();
        });
        if (WebAccess.get().siteOn()) address(row);
        else row.addView(off());
        side.readingPage(row);
    }

    /** While it's off: only that, and how to turn it on (owner, 2026-12-29). */
    private LinearLayout off() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(Ui.title(this, "The companion website is turned off"));
        TextView what = Ui.text(this, "Change settings, add channels, back up and more with a phone or computer", 15, Ui.MUTED, false);
        what.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 14));
        page.addView(what);
        numbered(page, java.util.Arrays.asList(
                I18n.f("Open %s in the side menu", quoted("Settings")),
                I18n.f("Choose %s", quoted("Companion website")),
                I18n.f("Turn on %s", quoted("Use the companion website")),
                I18n.t("Come back here to scan the QR code or see the address")));
        return page;
    }

    private void numbered(LinearLayout page, List<String> steps) {
        for (int i = 0; i < steps.size(); i++) {
            TextView t = Ui.rawText(this, (i + 1) + ".  " + steps.get(i), 17, Ui.TEXT, false);
            t.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            page.addView(t);
        }
    }

    private void address(LinearLayout row) {
        String url = PhoneLink.url(), section = getIntent().getStringExtra(SECTION);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        if (url != null) {
            ImageView qr = new ImageView(this);
            qr.setImageBitmap(PhoneLink.qr(section == null ? url : url + "#" + section, Ui.dp(this, 240)));
            left.addView(qr, new LinearLayout.LayoutParams(Ui.dp(this, 240), Ui.dp(this, 240)));
            TextView addr = Ui.text(this, url.replaceFirst("^http://", ""), 15, Ui.TEXT, true);
            addr.setPadding(0, Ui.dp(this, 10), 0, 0);
            left.addView(addr);
            WebAccess web = WebAccess.get();
            if (web.codeOn()) left.addView(Ui.rawText(this, I18n.f("Code: %s", web.code), 20, Ui.ACCENT, true));
        } else {
            left.addView(Ui.text(this, "Connect the TV to your home network to use your phone.", 16, Ui.MUTED, false));
        }
        row.addView(left);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(Ui.dp(this, 48), 0, 0, 0);
        if (section == null) uses(right);
        else {
            TextView title = Ui.title(this, getIntent().getStringExtra(TITLE));
            title.setPadding(0, 0, 0, Ui.dp(this, 8));
            right.addView(title);
            numbered(right, steps(section, WebAccess.get().codeOn()));
        }
        TextView note = Ui.text(this, "This page runs only on your home network while Sidestream is open — nothing is tracked or sent anywhere.", 13, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(this, 14), 0, 0);
        right.addView(note);
        row.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    }

    /** Everything the website is for. */
    private void uses(LinearLayout right) {
        right.addView(Ui.title(this, "Use your phone or computer"));
        TextView how = Ui.text(this, "Scan the code with your phone, or open the address on the left in any browser on your computer (same network).", 15, Ui.MUTED, false);
        how.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 14));
        right.addView(how);
        for (String s : new String[]{
                "⌨  Type into the TV: searches, group names, line-up names",
                "🔗  Open a stream or channel link on the TV",
                "🔎  Search on the TV",
                "⚙  Change languages, services and chat filters, like hidden chatters",
                "🔑  Paste your Twitch client ID (easiest from a computer)",
                "📥  Import followed channels from Kick, Rumble & YouTube",
                "💾  Back up Sidestream, or restore it here or on another TV"}) {
            TextView t = Ui.rawText(this, "", 17, Ui.TEXT, false);
            t.setText(Sheet.iconSlot(I18n.t(s)));
            t.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            right.addView(t);
        }
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        return Sheet.key(this, e) || side.secondaryKey(e) || super.dispatchKeyEvent(e);
    }
}

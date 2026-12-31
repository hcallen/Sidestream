package app.rewind;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkRequest;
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
        if (!getIntent().hasExtra(SECTION)) return;
        getIntent().removeExtra(SECTION);
        recreate();
    }

    /** Pages of the website that aren't a section of Settings: the saved chat stats (in History & storage) and Diagnostics. */
    static final String CHAT_STATS = "chatstats", DIAGNOSTICS = "diagnostics";

    /** What to do on the website for something in that section, after opening it. */
    static List<String> steps(String section, boolean code) {
        List<String> steps = new ArrayList<>();
        steps.add(I18n.t("Scan the code with your phone, or open the address on the left in any browser on a computer on the same network"));
        if (code) steps.add(I18n.t("Enter the code shown on the left if the website asks for it"));
        for (String[] s : SettingsActivity.SECTIONS)
            if (s[0].equals(section)) steps.add(choose(s[2]));
        if (DIAGNOSTICS.equals(section)) steps.add(choose("Diagnostics"));
        else if (CHAT_STATS.equals(section)) {
            steps.add(choose("History & storage"));
            steps.add(I18n.f("Go down to %s", quoted("Saved chat stats")));
        } else if (SettingsActivity.BACKUP.equals(section)) {
            steps.add(I18n.f("To save a backup, choose %s", quoted("Download backup")));
            steps.add(I18n.f("To restore one, go to %s and choose its file", quoted("Restore")));
        } else if (SettingsActivity.TWITCH.equals(section)) steps.add(I18n.f("Paste your client ID and choose %s", quoted("Save")));
        else steps.add(I18n.f("Follow the steps under %s", quoted("Import")));
        return steps;
    }

    /** The step for a section of the website, by its name in the menu. */
    private static String choose(String section) {
        return I18n.f("Choose %s in the website's menu. The QR code takes you directly there", quoted(section));
    }

    private static String quoted(String name) {
        return "“" + I18n.t(name) + "”";
    }

    /** What this screen shows, to draw it again only when that changed: the address, and the code when one is asked for. */
    private static String shown() {
        WebAccess web = WebAccess.get();
        return web.siteOn() ? PhoneLink.url() + " " + (web.codeOn() ? web.code : "") : "off";
    }

    private String shown;

    /** Back from a screen on top of it (opened from the website, say), where the code may have been turned off and on: never an old one. */
    @Override
    protected void onRestart() {
        super.onRestart();
        lookAgain();
    }

    private void lookAgain() {
        if (!shown.equals(nowBeside(shown, shown()))) recreate();
    }

    /** The network came up (a TV just woken), went, or gave the TV another address: looked at once for what is told together. */
    private final Runnable look = this::lookAgain;
    private final ConnectivityManager.NetworkCallback network = new ConnectivityManager.NetworkCallback() {
        @Override public void onLinkPropertiesChanged(Network n, LinkProperties p) { changed(); }
        @Override public void onLost(Network n) { changed(); }

        private void changed() {
            App.MAIN.removeCallbacks(look);
            App.MAIN.post(look);
        }
    };
    private boolean listening;

    @Override
    protected void onResume() {
        super.onResume();
        try {
            getSystemService(ConnectivityManager.class).registerNetworkCallback(new NetworkRequest.Builder().build(), network);
            listening = true;
        } catch (RuntimeException ignored) { // Android won't say: Refresh still looks
        }
    }

    @Override
    protected void onPause() {
        if (listening) getSystemService(ConnectivityManager.class).unregisterNetworkCallback(network);
        listening = false;
        App.MAIN.removeCallbacks(look);
        super.onPause();
    }

    /** What to show now beside what is {@code drawn}: with no network for the moment (a TV just woken up) the address drawn stays, QR code and all. */
    static String nowBeside(String drawn, String now) {
        int address = drawn.indexOf(' ');
        return address > 0 && now.startsWith("null ") ? drawn.substring(0, address) + now.substring(4) : now;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Provider.init(this);
        Ui.fullScreenBg(this);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setPadding(Ui.dp(this, 48), Ui.dp(this, 32), Ui.dp(this, 48), Ui.dp(this, 32));

        shown = shown();
        side = SideBar.secondary(this, () -> {
            PhoneLink.startGlobal();
            if (shown.equals(shown())) checkLive();
            else {
                getIntent().putExtra(CHECK, true); // drawn anew first, then checked there
                recreate();
            }
        });
        if (WebAccess.get().siteOn()) address(row);
        else row.addView(off());
        side.readingPage(row);
        if (getIntent().getBooleanExtra(CHECK, false)) {
            getIntent().removeExtra(CHECK);
            checkLive();
        }
    }

    /** Refresh was chosen as the address had changed: the page drawn anew still checks who's live. */
    private static final String CHECK = "check";

    private void checkLive() {
        LiveRefresh.run(this, java.util.Collections.emptyList(), r -> {
        });
    }

    /** While it's off: only that, and how to turn it on (owner, 2026-12-29). */
    private LinearLayout off() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(Ui.title(this, "The companion website is turned off"));
        TextView what = Ui.text(this, "Control Sidestream from a phone or computer", Sp.TEXT, Ui.MUTED, false);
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
            TextView t = Ui.rawText(this, (i + 1) + ".  " + steps.get(i), Sp.NAME, Ui.TEXT, false);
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
            TextView addr = Ui.text(this, url.replaceFirst("^http://", ""), Sp.TEXT, Ui.TEXT, true);
            addr.setPadding(0, Ui.dp(this, 10), 0, 0);
            left.addView(addr);
            WebAccess web = WebAccess.get();
            if (web.codeOn()) left.addView(Ui.rawText(this, I18n.f("Code: %s", web.code), Sp.HEAD, Ui.TEXT, true));
        } else {
            left.addView(Ui.text(this, "Connect the TV to your home network to use your phone.", Sp.NAME, Ui.MUTED, false));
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
        TextView note = Ui.text(this, "This website runs only on your home network while Sidestream is open — nothing is tracked or sent anywhere.", Sp.SMALL, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(this, 14), 0, 0);
        right.addView(note);
        row.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    }

    /** Everything the website is for. */
    private void uses(LinearLayout right) {
        right.addView(Ui.title(this, "Use your phone or computer"));
        TextView how = Ui.text(this, "Scan the code with your phone, or open the address on the left in any browser on a computer on the same network", Sp.TEXT, Ui.MUTED, false);
        how.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 14));
        right.addView(how);
        for (String s : new String[]{
                "⌨  Type searches, group names, and line-up names into the TV",
                "🔗  Open a stream or channel link on the TV",
                "🔎  Search on the TV",
                "⚙  Change languages, services, and chat filters, like hidden chatters",
                "🔑  Paste your Twitch client ID, which is easiest from a computer",
                "📥  Import followed channels from Kick, Rumble, and YouTube",
                "💾  Back up Sidestream, or restore it here or on another TV"}) {
            TextView t = Ui.rawText(this, "", Sp.NAME, Ui.TEXT, false);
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

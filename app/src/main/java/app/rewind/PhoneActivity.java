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

/** The QR code for Sidestream's phone page, and what it can do. */
public class PhoneActivity extends Activity {
    private SideBar side;

    static void open(Context c) {
        c.startActivity(new Intent(c, PhoneActivity.class));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Provider.init(this);
        Ui.fullScreenBg(this);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setPadding(Ui.dp(this, 48), Ui.dp(this, 32), Ui.dp(this, 48), Ui.dp(this, 32));

        String url = PhoneLink.url();
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        if (url != null) {
            ImageView qr = new ImageView(this);
            qr.setImageBitmap(PhoneLink.qr(url, Ui.dp(this, 240)));
            left.addView(qr, new LinearLayout.LayoutParams(Ui.dp(this, 240), Ui.dp(this, 240)));
            TextView addr = Ui.text(this, url.replaceFirst("^http://", ""), 15, Ui.TEXT, true);
            addr.setPadding(0, Ui.dp(this, 10), 0, 0);
            left.addView(addr);
        } else {
            left.addView(Ui.text(this, "Connect the TV to your home network to use your phone.", 16, Ui.MUTED, false));
        }
        row.addView(left);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(Ui.dp(this, 48), 0, 0, 0);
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
        TextView note = Ui.text(this, "This page runs only on your home network while Sidestream is open — nothing is tracked or sent anywhere.", 13, Ui.MUTED, false);
        note.setPadding(0, Ui.dp(this, 14), 0, 0);
        right.addView(note);
        row.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        side = SideBar.secondary(this, () -> {
            PhoneLink.startGlobal();
            if (!java.util.Objects.equals(url, PhoneLink.url())) recreate();
        });
        side.readingPage(row);
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        return Sheet.key(this, e) || side.secondaryKey(e) || super.dispatchKeyEvent(e);
    }
}

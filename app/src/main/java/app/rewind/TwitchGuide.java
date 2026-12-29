package app.rewind;

import android.app.Activity;

/** Step-by-step Twitch setup: registering a client ID, then signing in at twitch.tv/activate. */
final class TwitchGuide {
    /** Each step: a title and what to do. Shared by the TV and the phone & computer page. */
    static final String[][] STEPS = {
            {"1. Open the Twitch developer console", "On a computer, go to dev.twitch.tv/console and sign in with your Twitch account. Your account needs a verified email and two-factor authentication turned on; refresh the page if you've only just turned it on."},
            {"2. Register an application", "Choose Applications ▶ Register Your Application. Name: something unique, like YourName-Sidestream (Twitch won't accept a name that's taken). OAuth Redirect URL: http://localhost, then Add. Category: Application Integration. Client Type: Public. Tick I'm not a robot, then Create."},
            {"3. Copy the Client ID", "Under Applications, choose Manage next to your app and copy the Client ID. Sidestream only needs the ID, not a client secret."},
            {"4. Give it to Sidestream", "On the computer, open the phone & computer page (Phone & computer in the TV's side menu shows the address), go to Twitch, paste the Client ID and choose Save."},
            {"5. Start the sign-in", "Either on the TV (Settings ▶ Twitch ▶ Sign in to Twitch: it shows a short code and a QR code), or on the phone & computer page (Twitch ▶ Sign in with Twitch: it shows the code and a button to Twitch)."},
            {"6. Link Sidestream at twitch.tv/activate", "Scan the QR code, use the button on the phone & computer page (the code is filled in for you), or go to twitch.tv/activate and type the code. Sign in to Twitch if asked. Twitch then shows your app's name and asks to let it see the channels you follow: choose Authorize."},
            {"7. Done", "Within a few seconds Sidestream says you're signed in, and Twitch works in search, live lists and channels. Sidestream renews the sign-in by itself and keeps it when it updates, but Twitch may ask you to sign in again if you don't use Sidestream for 30 days. To follow the same channels as on Twitch, choose Import my follows."},
    };


    /** The step the companion website is needed for, and what it says on the TV while that's off. */
    private static final int GIVE = 3;
    private static final String GIVE_OFF = "On the TV, turn on Settings ▶ Companion website ▶ Use the companion website. Then open the website on the computer (Phone & computer in the TV's side menu shows the address), go to Twitch, paste the Client ID and choose Save.";

    private TwitchGuide() {
    }

    /** What to do in a step. */
    static String what(int step, boolean siteOn) {
        return step == GIVE && !siteOn ? GIVE_OFF : STEPS[step][1];
    }

    static void show(Activity a) {
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder();
        for (int i = 0; i < STEPS.length; i++) {
            String[] s = STEPS[i];
            if (b.length() > 0) b.append("\n\n");
            int at = b.length();
            b.append(I18n.t(s[0])).setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at, b.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.append('\n').append(I18n.t(what(i, WebAccess.get().siteOn())));
        }
        Sheet.show(a, "Set up Twitch", rows -> rows.add(new Sheet.Row("📱  Phone & computer page", WebAccess.words("Shows the QR code and address (http://<tv-ip>:13390/sidestream)", WebAccess.HOW),
                () -> PhoneActivity.open(a, SettingsActivity.TWITCH, "Set up Twitch"), false))).note("Step by step", b).hint("▲ ▼  read  ·  OK  choose  ·  BACK  close");
    }

    /** The same steps for the phone & computer page. */
    static String html() {
        StringBuilder b = new StringBuilder(WebWords.fill("<details><summary>{{h:How to set up Twitch (about 5 minutes)}}</summary><ol class=steps>"));
        for (String[] s : STEPS) {
            b.append("<li><b>").append(J.escHtml(I18n.t(s[0]).replaceFirst("^\\d+\\. ?", ""))).append("</b><br>")
                    .append(linked(J.escHtml(I18n.t(s[1])))).append("</li>");
        }
        return b.append("</ol></details>").toString();
    }

    /** The two addresses a step names, to follow from the page: written the same in every language. */
    private static String linked(String html) {
        return html.replaceAll("(dev\\.)?twitch\\.tv/(console|activate)", "<a style='color:#5ee37a' href='https://$0' target='_blank' rel=noopener>$0</a>");
    }
}

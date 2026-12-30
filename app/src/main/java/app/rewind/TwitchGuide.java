package app.rewind;

import android.app.Activity;

/** Step-by-step Twitch setup: registering a client ID, then signing in at twitch.tv/activate. */
final class TwitchGuide {
    /** Each step: a title and what to do. Shared by the TV and the phone & computer page. */
    static final String[][] STEPS = {
            {"1. Open the Twitch developer console", "Go to dev.twitch.tv/console on a computer and sign in with your Twitch account. Your account needs a verified email and two-factor authentication turned on. Refresh the page if you just turned it on."},
            {"2. Register an application", "Choose Applications ▶ Register Your Application. Enter a unique Name like YourName-Sidestream (Twitch won't accept a taken name). Set OAuth Redirect URL to http://localhost and choose Add. Set Category to Application Integration and Client Type to Public. Check I'm not a robot and choose Create."},
            {"3. Copy the Client ID", "Open Applications and choose Manage next to your app to copy the Client ID. Sidestream only needs the ID and not a client secret."},
            {"4. Give it to Sidestream", "Open the companion website on your computer using the address under Phone & computer in the TV's side menu. Go to Twitch and paste the Client ID then choose Save."},
            {"5. Start the sign-in", "Open Settings ▶ Twitch ▶ Sign in to Twitch on the TV for a short code and QR code. Or use Twitch ▶ Sign in with Twitch on the companion website."},
            {"6. Link Sidestream at twitch.tv/activate", "Scan the QR code or use the button on the companion website. You can also open twitch.tv/activate and type the code. Sign in to Twitch if asked and choose Authorize."},
            {"7. Done", "Within a few seconds Sidestream shows you're signed in. Sidestream renews the sign-in automatically and keeps it across updates. Twitch may ask you to sign in again after 30 days without use. Choose Import my follows to follow your Twitch channels."},
    };


    /** The step the companion website is needed for, and what it says on the TV while that's off. */
    private static final int GIVE = 3;
    private static final String GIVE_OFF = "Turn on Settings ▶ Companion website ▶ Use the companion website on the TV. Open the website on your computer using the address under Phone & computer. Go to Twitch and paste the Client ID then choose Save.";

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
        Sheet.show(a, "Set up Twitch", rows -> rows.add(new Sheet.Row("📱  Companion website", WebAccess.words(WebAccess.shows(), WebAccess.HOW),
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

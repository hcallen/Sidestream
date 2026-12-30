package app.rewind;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * Optional Twitch player sign-in: signs in to twitch.tv inside Android's local WebView cookie jar
 * so Twitch Turbo and channel subscriptions play ad-free in Sidestream's Twitch player. Cookies stay
 * only on this TV and are never included in backups or sent anywhere else.
 */
public class TwitchPlayerLogin extends Activity {
    private static final String LOGIN_URL = "https://www.twitch.tv/login";
    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView web;
    /**
     * Moves a highlight through the page's fields, buttons and links ({@code d} -1 / +1), or uses the highlighted
     * one ({@code d} 0: a field gets the typing, anything else is clicked). No pointer to steer.
     */
    /**
     * Moves the green highlight on Twitch's page, over what's on screen: d = 1 / -1 steps to the next / previous item,
     * 0 presses the one highlighted. With f (the phone's Next box) it goes to the next box to type in, or to what comes
     * after the last box (the sign-in or Submit button). Starts from the box being typed in when there is one.
     */
    static final String NAV_JS = "(function(d,f){var D=document,w=window;"
            + "var els=[].slice.call(D.querySelectorAll('input:not([type=hidden]),button,a[href],[role=button],select,textarea')).filter(function(e){"
            + "var r=e.getBoundingClientRect();return r.width>0&&r.height>0&&getComputedStyle(e).visibility!=='hidden'&&!e.disabled;});"
            + "if(!els.length)return;var F=function(e){return e.tagName==='INPUT'||e.tagName==='TEXTAREA';};"
            + "var a=D.activeElement,c=F(a||{})&&els.indexOf(a)>=0?a:w.__rwEl,i=els.indexOf(c);"
            + "if(d===0){if(c&&i>=0){if(F(c))c.focus();else c.click();}return;}"
            + "if(f){var j=-1;for(var k=i+1;k<els.length;k++)if(F(els[k])){j=k;break;}i=j>=0?j:(i+1)%els.length;}"
            + "else i=i<0?0:(i+d+els.length)%els.length;var o=w.__rwEl;if(o){o.style.outline=o.__rwO||'';}"
            + "var e=els[i];e.__rwO=e.style.outline;e.style.outline='3px solid #53fc18';e.style.outlineOffset='2px';"
            + "e.scrollIntoView({block:'center'});w.__rwEl=e;if(F(e))e.focus();else if(D.activeElement)D.activeElement.blur();})";
    private boolean done;
    /** On screen: behind another one, its page rests and the sign-in isn't looked for. */
    private boolean shown;

    static void open(Context c) {
        Intent i = new Intent(c, TwitchPlayerLogin.class);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    private static android.content.SharedPreferences prefs() {
        return Provider.app.getSharedPreferences("twitch_player", Context.MODE_PRIVATE);
    }

    /** True when Android's WebView cookie jar holds a Twitch sign-in session. */
    static boolean signedIn() {
        try {
            CookieManager cm = CookieManager.getInstance();
            for (String url : new String[]{"https://www.twitch.tv", "https://twitch.tv", "https://player.twitch.tv"}) {
                if (hasAuth(cm.getCookie(url))) {
                    if (!prefs().getBoolean("signed", false)) prefs().edit().putBoolean("signed", true).apply();
                    return true;
                }
            }
            if (prefs().getBoolean("signed", false)) prefs().edit().putBoolean("signed", false).apply();
            return false;
        } catch (Exception ignored) {
            return prefs().getBoolean("signed", false);
        }
    }

    private static boolean hasAuth(String cookies) {
        return cookies != null && (cookies.contains("auth-token=") || cookies.contains("twilight-user=")
                || cookies.contains("login=") || cookies.contains("persistent="));
    }

    /** Clears Twitch player sign-in cookies on this TV. */
    static void signOut() {
        prefs().edit().putBoolean("signed", false).apply();
        try {
            CookieManager cm = CookieManager.getInstance();
            for (String url : new String[]{"https://www.twitch.tv", "https://twitch.tv", "https://player.twitch.tv"}) {
                String c = cm.getCookie(url);
                if (c == null) continue;
                for (String part : c.split(";")) {
                    String name = part.split("=", 2)[0].trim();
                    if (!name.isEmpty()) {
                        cm.setCookie(url, name + "=; Max-Age=0; path=/; domain=.twitch.tv");
                        cm.setCookie(url, name + "=; Max-Age=0; path=/");
                    }
                }
            }
            cm.flush();
        } catch (Exception ignored) {
        }
    }

    private final Runnable check = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || done || !shown) return;
            try {
                if (signedIn()) {
                    done = true;
                    CookieManager.getInstance().flush();
                    Ui.notice(TwitchPlayerLogin.this, I18n.t("Twitch player signed in — Turbo & subs now apply"));
                    finish();
                    return;
                }
            } catch (Exception ignored) {
            }
            main.postDelayed(this, 1500);
        }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Provider.init(this);
        LinearLayout root = new LinearLayout(this); // the page starts below the bar: over it, a bar of three lines hid the first box's name
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0E0E10);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);

        web = WebContext.page(new WebView(new WebContext(this)));
        WebSettings s = web.getSettings();
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        cm.setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new RewindWebClient(dead -> { // its page can't go on: the sign-in closes, as BACK does
            web = null;
            ProgressPill.of(this).end("page");
            finish();
        }) {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                ProgressPill.of(TwitchPlayerLogin.this).begin("page", I18n.t("Loading…")); // Twitch's page, each step
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                ProgressPill.of(TwitchPlayerLogin.this).end("page");
                main.removeCallbacks(check);
                main.post(check);
                // The first field is ready to type in (a page that loads again keeps its highlight).
                view.evaluateJavascript("(window.__rwEl&&document.contains(window.__rwEl))||" + NAV_JS + "(1)", null);
            }
        });

        String addr = PhoneLink.address().replaceFirst("^http://", "");
        String tip = addr.isEmpty()
                ? "Sign in for Twitch Turbo / ad-free  ·  ▲ ▼  move  ·  OK  choose  ·  BACK  close"
                : I18n.f("Sign in for Twitch Turbo · Type from %s (Remote & keyboard tab)  ·  ▲ ▼  move  ·  OK  choose  ·  BACK  close", addr);
        TextView hint = Ui.keys(this, tip, 14, 0xFFFFFFFF, false);
        if (!addr.isEmpty()) hint.setText(android.text.TextUtils.concat(KeyHints.of(tip), "\n", Ui.bold(I18n.t("Typing from the website isn't encrypted. For extra precaution, use the TV's remote to enter your password"), true)));
        hint.setBackgroundColor(0xFF11161D);
        hint.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));
        hint.setGravity(Gravity.CENTER);
        root.addView(hint, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        web.loadUrl(LOGIN_URL);
    }

    @Override
    protected void onStart() {
        super.onStart();
        shown = true;
        if (web != null) web.onResume();
        main.removeCallbacks(check);
        main.postDelayed(check, 2000);
    }

    @Override
    protected void onStop() {
        shown = false;
        main.removeCallbacks(check);
        if (web != null) web.onPause();
        super.onStop();
    }

    /** Lets the phone & computer page type into the Twitch login / 2FA fields (React-safe, auto-focuses if needed). */
    void typeFromPhone(String what, String text) {
        if (web == null) return;
        if ("text".equals(what)) {
            String js = "(function(v){"
                    + "function setVal(el,val){var p=el.tagName==='TEXTAREA'?window.HTMLTextAreaElement.prototype:window.HTMLInputElement.prototype;"
                    + "var d=Object.getOwnPropertyDescriptor(p,'value');if(d&&d.set)d.set.call(el,val);else el.value=val;"
                    + "el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));}"
                    + "var ins=Array.prototype.slice.call(document.querySelectorAll('input:not([type=hidden]):not([type=checkbox]):not([type=radio]):not([disabled])'));"
                    // Handle Twitch's 6 single-character verification code inputs when a 6-digit code is sent
                    + "var codeIns=ins.filter(function(x){return x.maxLength===1;});"
                    + "if(codeIns.length>=6&&/^\\d{6}$/.test(v.trim())){var d=v.trim();for(var i=0;i<6;i++){codeIns[i].focus();setVal(codeIns[i],d.charAt(i));}return;}"
                    + "var e=document.activeElement;"
                    + "if(!e||(e.tagName!=='INPUT'&&e.tagName!=='TEXTAREA')){"
                    + "e=ins.find(function(x){return !x.value;})||ins[0];"
                    + "if(e)e.focus();}"
                    + "if(e)setVal(e,v);})(" + JSONObject.quote(text) + ")";
            web.evaluateJavascript(js, null);
        } else if ("next".equals(what)) {
            web.evaluateJavascript(NAV_JS + "(1,1)", null); // the D-pad's own list and highlight, so the TV shows where it went
        } else if ("enter".equals(what)) {
            String js = "(function(){var b=document.querySelector('button[data-a-target=\"passport-login-button\"],button[type=submit]');if(b)b.click();})()";
            web.evaluateJavascript(js, null);
        }
    }

    /** Held down, the arrows (-1, 1) step on; OK (0) presses once, so nothing is sent to Twitch twice. */
    static boolean acts(int dir, int repeat) {
        return dir != 0 || repeat == 0;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                if (web != null && web.canGoBack()) web.goBack();
                else finish();
            }
            return true;
        }
        int k = e.getKeyCode();
        int dir = k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_LEFT ? -1
                : k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1
                : k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER ? 0 : 2;
        if (dir != 2 && web != null) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && acts(dir, e.getRepeatCount())) web.evaluateJavascript(NAV_JS + "(" + dir + ")", null);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        WebContext.destroy(web);
        web = null;
        super.onDestroy();
    }
}

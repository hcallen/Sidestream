package app.rewind;

import android.text.Html;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The phone & computer page: tabs for Home (remote), Channels, Twitch, Keys, Backup and Stats,
 * so each part stays short. Built fresh on every load from the TV's current state.
 */
final class WebPage {
    private WebPage() {
    }

    /** A box that opens to {label, value} rows. */
    static String box(String title, java.util.Map<String, String> data) {
        return "<details class=card><summary>" + J.escHtml(I18n.t(title)) + "</summary>" + rows(data) + "</details>";
    }

    static String rows(java.util.Map<String, String> data) {
        return rows(data, java.util.Collections.emptyMap());
    }

    /** {label, value} rows, a label on the left (with what it is under it, where {@code about} says) and its value on the right (Load times, Storage). */
    static String rows(java.util.Map<String, String> data, java.util.Map<String, String> about) {
        StringBuilder b = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : data.entrySet()) {
            String label = "<b>" + J.escHtml(I18n.t(e.getKey())) + "</b>", what = about.get(e.getKey());
            if (what != null) label = "<div>" + label + "<p class=sub>" + J.escHtml(I18n.t(what)) + "</p></div>";
            b.append("<div class=hrow>").append(label).append("<span>").append(J.escHtml(e.getValue())).append("</span></div>");
        }
        return b.toString();
    }

    /** A card to read, as on the TV: titles, each with its text. */
    static String notes(String[][] notes) {
        StringBuilder b = new StringBuilder("<div class=card>");
        for (String[] note : notes)
            b.append("<div class=hrow><div><b>").append(J.escHtml(WebWords.t(note[0]))).append("</b><p class=sub>").append(J.escHtml(SettingsActivity.said(note, WebWords::t))).append("</p></div></div>");
        return b.append("</div>").toString();
    }

    /** Escapes JSON text safely for embedding directly inside a <script> block. */
    private static String scriptJson(String json) {
        if (json == null || json.isEmpty()) return "{}";
        return json.replace("<", "\\u003c").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
    }

    private static byte[] icon, logo;

    /** The app's icon with its tile, as a PNG for the browser's tab (which may be light). */
    static synchronized byte[] icon() {
        if (icon == null) icon = png(R.mipmap.ic_launcher);
        return icon;
    }

    /** The mark alone, as a PNG for the page, which is as dark as the TV's menu. */
    static synchronized byte[] logo() {
        if (logo == null) logo = png(R.drawable.logo);
        return logo;
    }

    /** One of the app's own pictures as a PNG, big enough for a sharp logo. */
    private static byte[] png(int picture) {
        try {
            int size = 192;
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.drawable.Drawable d = Provider.app.getResources().getDrawableForDensity(picture, android.util.DisplayMetrics.DENSITY_XXXHIGH, null);
            d.setBounds(0, 0, size, size);
            d.draw(new android.graphics.Canvas(b));
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
            return out.toByteArray();
        } catch (Exception e) {
            return new byte[0];
        }
    }

    /** An icon among words, in their colour. */
    private static String inline(String icon) {
        return "<i class=ic>" + Icons.svg(icon) + "</i>";
    }

    /**
     * The page's sections: its own first, then the TV's Settings list in the same order, names and icons. Add channels
     * and Add categories sit right above Following, whose lists they fill, and so not among the settings (owner,
     * 2026-12-23, 2026-12-24, and 2026-12-29).
     */
    static String nav() {
        // Icons from the same table as the TV's menus (Icons), so the TV and this page show the same pictures.
        StringBuilder nav = new StringBuilder();
        navLink(nav, "home", Icons.REMOTE, "Remote & keyboard");
        navSections(nav, true);
        navLink(nav, "following", Icons.STAR, "Following"); // below what fills its lists (owner, 2026-12-29)
        navLink(nav, "diagnostics", Icons.DIAGNOSTICS, "Diagnostics"); // a page of its own, as on WorldTV's website (owner, 2026-12-29)
        navLink(nav, "stats", Icons.STATS, "Stats");
        nav.append(WebWords.fill("<span class=navsep>{{h:Settings}}</span>"));
        navSections(nav, false);
        return nav.toString();
    }

    /** The TV's Settings sections that go above Following ({@code withFollowing}), or all the others. */
    private static void navSections(StringBuilder nav, boolean withFollowing) {
        for (String[] sec : SettingsActivity.SECTIONS) {
            if (SettingsActivity.tvOnly(sec[0]) || SettingsActivity.adds(sec[0]) != withFollowing) continue;
            // Every one, the ones not offered now hidden: renderS shows or hides them as the services change.
            navLink(nav, hash(sec[0]) + (SettingsActivity.sectionOffered(sec[0], false) ? "' data-s='" : "' hidden data-s='"), sec[1], sec[2]);
        }
    }

    /** A TV section's address on the page: #home is Remote & keyboard. */
    private static String hash(String section) {
        return SettingsActivity.HOME.equals(section) ? "homescreen" : section;
    }

    /** What the page is made for when it's sent: the services shown, whether Twitch is set up, whether a category is followed. With these changed, its Add channels, Add categories and Following tabs are out of date. */
    static String madeFor() {
        StringBuilder b = new StringBuilder();
        for (Service s : Service.values()) if (Provider.shown(s)) b.append(s.name()).append(' ');
        return b.append(Importer.twitchSetupNeeded() == null).append(' ').append(!new Store(Provider.app).categories().isEmpty()).toString();
    }

    /** The TV's sections offered now, by their address on the page. */
    static List<String> sections() {
        List<String> out = new ArrayList<>();
        for (String[] sec : SettingsActivity.offered(SettingsActivity.SECTIONS, false)) if (!SettingsActivity.tvOnly(sec[0])) out.add(hash(sec[0]));
        return out;
    }

    private static void navLink(StringBuilder nav, String hash, String icon, String name) {
        nav.append("<a href='#").append(hash).append("'><i>").append(Icons.svg(icon)).append("</i>").append(J.escHtml(WebWords.t(name))).append("</a>");
    }

    static String html(String key) {
        String k = "/" + key;
        String device = PhoneLink.deviceName();
        TwitchProvider tw = (TwitchProvider) Provider.of(Service.TWITCH);
        boolean hasId = !Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty(), signed = hasId && tw.signedIn(), secret = tw.hasSecret();
        String user = signed ? tw.auth().userName() : "";
        int follows = new Store(Provider.app).followed().size();
        String twState = !hasId ? "Not set up" : signed ? "Signed in" : secret ? "Ready" : "Needs sign-in";
        String initial;
        try {
            initial = WebTwitch.state().toString();
        } catch (Exception e) {
            initial = "{}";
        }

        java.util.Map<String, String> vars = new java.util.HashMap<>();
        vars.put("K", k);
        vars.put("LANG", I18n.locale().toLanguageTag());
        vars.put("FIRST_KEY", PhoneLink.FIRST_KEY); // another TV may be on a version that only knows this path
        vars.put("DEVICE", J.escHtml(device));
        vars.put("DEVICE_JS", J.escJs(device));
        vars.put("MODEL", J.escHtml(TvSync.model(android.os.Build.MANUFACTURER, android.os.Build.MODEL)));
        vars.put("IP", J.escHtml(PhoneLink.localIp()));
        vars.put("VERSION", J.escHtml(BuildConfig.VERSION_NAME));
        vars.put("PROJECT", Updater.PROJECT);
        vars.put("NAV", nav());
        vars.put("I_TV", inline(Icons.TV));
        vars.put("I_WARNING", inline(Icons.WARNING));
        vars.put("I_FOLDER", inline(Icons.FOLDER));
        vars.put("I_GRID", inline(Icons.GRID));
        vars.put("I_SOUND", inline(Icons.SOUND));
        vars.put("I_MOON", inline(Icons.MOON));
        vars.put("I_SEARCH", inline(Icons.SEARCH));
        vars.put("I_BACK", inline(Icons.BACK));
        vars.put("I_PLAY", inline(Icons.PLAY_PAUSE));
        vars.put("I_MENU", inline(Icons.MENU));
        vars.put("PRIVACY", notes(SettingsActivity.PRIVACY));
        vars.put("LICENSE", notes(SettingsActivity.LICENSE));
        int categories = new Store(Provider.app).categories().size();
        vars.put("FOLLOWS", J.escHtml(Store.holds(follows, categories)));
        // Following's Categories card, as on the TV: where one can be found by name, or while any is followed.
        boolean cats = SettingsActivity.sectionOffered(SettingsActivity.CATEGORIES, categories > 0);
        vars.put("CATS", cats ? "" : " hidden");
        vars.put("MADE", madeFor());
        vars.put("F_SEARCH", J.escHtml(WebWords.t(cats ? "Search your channels and categories…" : "Search your channels…"))); // the box filters both lists
        vars.put("TODAY", J.escHtml(Stats.time(Stats.today())));
        vars.put("TW_STATE", J.escHtml(WebWords.t(twState)));
        vars.put("TW_CLASS", signed || secret ? "ok" : "warn");
        vars.put("HANDLE", Icons.svg(Icons.HANDLE));
        vars.put("ADDS", scriptJson(adds()));
        vars.put("CLEAN_NOTE", J.escHtml(WebWords.t(SettingsActivity.CLEANUP_NOTE)));
        vars.put("IMPORT_OPTIONS", importOptions());
        vars.put("TWITCH", twitch(hasId, signed, secret, user));
        vars.put("TWITCH_TURBO", twitchTurbo());
        vars.put("GUIDE", TwitchGuide.html().replace("<details>", hasId ? "<details>" : "<details open>"));
        // Like Settings → Twitch on the TV: once there's a client ID, it can be seen, changed or removed here.
        vars.put("TWITCH_ID", hasId ? WebWords.fill("<div class=grp>{{h:Twitch client ID}}</div><div class=card><p class=sub>{{h:Stays on this TV across updates unless you include it in a backup or sync. A saved ID shows as dots and the eye toggles it. Clear the box to remove it.}}</p><div id=kf>")
                + keyInputs() + WebWords.fill("<div class=btns><button type=button class=go onclick='saveKeys()'>{{h:Save}}</button></div></div></div>") : "");
        vars.put("KEYS_CHOICE", keysChoice(k));
        vars.put("TW_INITIAL", scriptJson(initial));

        return render(vars);
    }

    /** The whole page with these values. */
    static String render(java.util.Map<String, String> vars) {
        return WebWords.fill(PAGE, vars);
    }

    /** A service's site icon in place of its name, which shows on hover, or as a coloured tag if the icon can't load. */
    static String serviceIcon(Service s) {
        return "<img class=sv-ic src='/" + PhoneLink.KEY + "/favicon/" + s.name() + "' alt='" + s.label + "' title='" + s.label
                + "' data-l='" + s.label + "' data-c='" + J.color(s.color) + "' data-t='" + J.color(s.textColor) + "' onerror='svErr(this)'>";
    }

    /** A service's site icon and its name (alone if the icon can't load). */
    static String serviceName(Service s) {
        return "<img class=sv-ic src='/" + PhoneLink.KEY + "/favicon/" + s.name() + "' alt='' onerror='this.remove()'>" + s.label;
    }

    /**
     * What the rows for names on Add channels and Add categories are drawn from (addsS): by its id, which service was
     * last added to, and for each one that can be picked what its names are sent as, its name, what the empty box says,
     * and whether it waits for Twitch to be set up.
     */
    static String adds() {
        try {
            JSONObject o = new JSONObject();
            for (boolean categories : new boolean[]{false, true}) {
                List<Service> services = categories ? Categories.services() : SettingsActivity.addServices();
                JSONArray of = new JSONArray();
                for (Service s : services) of.put(new JSONArray().put(SettingsActivity.addSource(s, categories)).put(s.label)
                        .put(WebWords.t(SettingsActivity.addHint(s, categories))).put(SettingsActivity.twitchFirst(s)));
                o.put(categories ? "cat" : "add", new JSONObject().put("label", WebWords.t(categories ? "Add categories by name" : "Add channels by name")).put("of", of)
                        .put("to", services.isEmpty() ? "" : SettingsActivity.addSource(new Store(Provider.app).addService(services), categories)));
            }
            return o.toString();
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String importOptions() {
        boolean tw = Importer.twitchSetupNeeded() == null;
        return WebWords.fill("<option value='auto'>{{h:Find them automatically (links and files)}}</option><option value='kick'>{{h:Kick usernames}}</option>"
                + "<option value='rumble'>{{h:Rumble channels}}</option>"
                + (tw ? "<option value='twitch'>{{h:Twitch usernames}}</option>" : "<option value='twitch' disabled>{{h:Twitch usernames (set up Twitch first)}}</option>")
                + "<option value='youtube'>{{h:YouTube channels}}</option>");
    }

    /** The three Twitch steps, each marked done or not. */
    private static String twitch(boolean hasId, boolean signed, boolean secret, String user) {
        StringBuilder b = new StringBuilder("<ol class=steps3>");
        // 1. client ID
        b.append("<li class='").append(hasId ? "done" : "now").append("'><div class=sn>").append(hasId ? "✓" : "1").append("</div><div class=sb><b>{{h:Client ID}}</b>");
        if (hasId) {
            b.append("<p>{{h:Added.}} <a href='#twitch' onclick=\"var k=document.getElementById('kf');if(k)k.scrollIntoView({behavior:'smooth'});return false\">{{h:Change it}}</a></p>");
        } else {
            b.append("<p>{{h:Register an app at dev.twitch.tv using the steps below and paste its Client ID here.}}</p>")
                    .append("<div class=row><input type=text id=twid placeholder='{{h:Twitch client ID}}' autocomplete=off autocapitalize=none autocorrect=off>")
                    .append("<button class=go onclick='saveId()'>{{h:Save}}</button></div>");
        }
        b.append("</div></li>");
        // 2. sign in
        b.append("<li class='").append(signed ? "done" : hasId ? "now" : "later").append("'><div class=sn>").append(signed ? "✓" : "2").append("</div><div class=sb><b>{{h:Sign in to Twitch}}</b>");
        if (signed) {
            b.append("<p>").append(user.isEmpty() ? "{{h:Signed in}}" : "{{h:Signed in as %s|@USER}}").append("</p>")
                    .append("<button class=ghost onclick=\"ask('{{a:Sign out of Twitch on this TV?}}','{{a:Sign out}}',function(){go('twitch/signout','','{{a:Signed out}}').then(function(){location.reload()})})\">{{h:Sign out}}</button>");
        } else {
            b.append("<p>").append(secret ? "{{h:Twitch already works. Sign in to import the channels you follow.}}"
                            : "{{h:Links this TV to your Twitch account. You'll get a short code to enter at twitch.tv/activate.}}").append("</p>")
                    .append("<button class='go tw' id=twbtn ").append(hasId ? "onclick='twStart()'" : "disabled").append(">")
                    .append(TWITCH_GLYPH).append(" {{h:Sign in with Twitch}}</button>")
                    .append("<div id=twbox class=codebox hidden><div class=cl>{{h:Your code}}</div><div id=twcode class=code></div>")
                    .append("<a id=twopen class='b go tw' target=_blank rel=noopener>{{h:Open twitch.tv/activate}} ↗</a>")
                    .append("<button class=ghost onclick='copyCode()'>{{h:Copy code}}</button>")
                    .append("<p id=twmsg class=muted></p><p class=muted>{{h:Sign in on Twitch if asked. Check the code and choose %s. This website and the TV update automatically.|<b>Authorize</b>}}</p></div>");
        }
        b.append("</div></li>");
        // 3. import
        b.append("<li class='").append(signed ? "now" : "later").append("'><div class=sn>3</div><div class=sb><b>{{h:Import the channels you follow}}</b><p>{{h:Optional. Follow the same channels here as on Twitch.}}</p>")
                .append("<button ").append(signed ? "class=go onclick=\"twSaid('{{a:Getting your Twitch follows…}}');importing('twitch-account','',twSaid)\"" : "disabled").append(">{{h:Import my Twitch follows}}</button>")
                .append("<div class=out id=twOut hidden></div></div></li>");
        return WebWords.fill(b.append("</ol>").toString(), java.util.Collections.singletonMap("USER", "<b>" + J.escHtml(user) + "</b>"));
    }

    private static String twitchTurbo() {
        boolean on = TwitchPlayerLogin.signedIn();
        return WebWords.fill("<div id=twTurboDone" + (on ? "" : " hidden") + "><div class=grp>{{h:Ad-free (Twitch Turbo & subs)}}</div><div class=card style='display:flex;align-items:center;gap:12px;flex-wrap:wrap'>"
                + "<div style='flex:1;min-width:180px'><h2 style='color:var(--acc)'>✓ {{h:Ad-free player signed in}}</h2><p class=sub style='margin:2px 0 0'>{{h:Your Twitch Turbo and channel subscriptions apply to playback on this TV.}}</p></div>"
                + "<button class=ghost style='margin:0' onclick=\"ask('{{a:Sign out of the Twitch player on this TV?}}','{{a:Sign out}}',function(){go('twitch/player-signout','','{{a:Signed out}}').then(poll)})\">{{h:Sign out}}</button></div></div>"
                + "<div id=twTurboWrap" + (on ? " hidden" : "") + "><div class=grp>{{h:Ad-free (Twitch Turbo & subs)}}</div><div class=card><h2>{{h:Twitch Turbo & ad-free playback}}</h2>"
                + "<p class=sub>{{h:Optional. Sign in to the TV's Twitch player once so your Twitch Turbo and channel subs play ad-free. After the sign-in screen opens on the TV you can enter your details with %s checked on the %s tab.|<i>[[Hide what I type (for passwords)]]</i>|<i>[[Remote & keyboard]]</i>}}</p>"
                + "<p class='warn danger'>" + inline(Icons.WARNING) + " {{h:The remote & keyboard on this website isn't encrypted. Use the TV remote to enter your password for extra safety.}}</p>"
                + "<div class=btns><button class='go tw' onclick=\"go('twitch/player-login','','{{a:Opened on the TV}}').then(function(){var b=$('twTypeBtn');if(b)b.hidden=false})\">{{h:Open Twitch player sign-in on TV}}</button>"
                + "<a id=twTypeBtn class='b ghost' hidden href='#home' onclick=\"setTimeout(function(){$('v').focus()},80)\">" + inline(Icons.KEYBOARD) + " {{h:Type on TV (Remote & keyboard)}} →</a></div></div></div>");
    }

    /** On a box for a code or a key: no browser and no password manager offers to save what's typed, or fills it in. */
    private static final String NOT_SAVED = "autocomplete=off autocorrect=off autocapitalize=none spellcheck=false data-1p-ignore data-lpignore=true data-bwignore=true data-form-type=other";

    private static String keyInputs() {
        StringBuilder b = new StringBuilder();
        for (String n : Keys.ALL) {
            if (n.equals(Keys.TWITCH_CLIENT_SECRET)) continue; // not needed: Twitch uses the client ID and a sign-in
            boolean set = !Keys.get(n).isEmpty();
            String ph = !set ? "Not set"
                    : Keys.entered(n) ? "Saved. Use the eye to view or paste a new one"
                    : "Built into the app — paste to override";
            b.append("<label class=lbl for=k_").append(n).append(">").append(J.escHtml(WebWords.t(Keys.label(n)))).append(" <span class=ks id='s_").append(n).append("'></span></label>")
                    .append("<div class=pw><input type=text id=k_").append(n).append(" data-key=").append(n)
                    .append(" oninput=\"this.dataset.dirty='1'\"")
                    .append(" " + NOT_SAVED + " placeholder='").append(J.escHtml(WebWords.t(ph))).append("'>")
                    .append("<button type=button class=eye onclick=\"eye('").append(n).append(WebWords.fill("')\" aria-label='{{h:Show or hide}}'>")).append(EYE).append("</button></div>")
                    .append(Keys.entered(n) ? "<div style='margin:4px 0 8px'><button type=button class=ghost style='margin:0;padding:5px 10px;font-size:13px' onclick=\"clearKey('" + n + "')\">" + WebWords.fill("{{h:Remove saved key}}</button></div>") : "");
        }
        return b.toString();
    }


    private static String keysChoice(String k) {
        List<String> set = new ArrayList<>();
        for (String n : Keys.ALL) if (Keys.entered(n)) set.add(WebWords.t(Keys.label(n)));
        if (set.isEmpty()) return WebWords.fill("<p class=muted>{{h:No API keys are saved on this TV.}}</p>");
        return "<label class=check><input type=checkbox id=bakKeys onchange=\"$('dl').href='" + k + "/backup'+(this.checked?'?keys=1':'');$('bakWarn').hidden=!this.checked\"> " + WebWords.fill("{{h:Include my API keys}}") + " ("
                + J.escHtml(android.text.TextUtils.join(", ", set)) + ")</label><p id=bakWarn class='warn danger' hidden>" + inline(Icons.WARNING) + WebWords.fill(" {{h:Anyone with this file can use your keys. Don't share it}}</p>");
    }

    private static final String EYE = "<svg width=22 height=22 viewBox='0 0 24 24' fill=none stroke=currentColor stroke-width=2 stroke-linecap=round stroke-linejoin=round><path d='M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z'/><circle cx=12 cy=12 r=3 /><path class=slash d='M4 4l16 16'/></svg>";

    private static final String TWITCH_GLYPH = "<svg width=18 height=18 viewBox='0 0 24 24' fill='currentColor' style='vertical-align:-3px'><path d='M4 2 2.5 6v14h5v2.5h3L13 20h4l5-5V2H4zm16 12-3 3h-5l-2.5 2.5V17H5.5V4H20v10zM15 7.5h2v5.5h-2zm-5 0h2v5.5h-2z'/></svg>";

    /** The page: its looks and sections, then its script. Two texts, put together as the app runs: Java takes at most 64 KB in one. */
    private static final String LOOKS = """
<!DOCTYPE html><html lang={{LANG}}><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>
<meta name=theme-color content='#0e1012'><meta name=color-scheme content=dark><link rel=icon type='image/png' href='{{K}}/icon.png'><link rel=apple-touch-icon href='{{K}}/icon.png'><title>Sidestream · {{DEVICE}}</title><style>
:root{--bg:#0e1012;--panel:#0a0c0d;--ink:#0b0d0e;--card:#1b1f22;--card2:#2a3035;--sel:#1e3224;--line:#262c31;--text:#f2f4f5;--muted:#9aa3a8;--acc:#5ee37a;--accd:#06210d;--warn:#f0b429;--tw:#9146ff;--bad:#ff6b6b}
html{overflow-y:scroll;scrollbar-color:#3a4248 var(--bg);background-color:var(--bg);color-scheme:dark} /* a solid colour of its own: what shows where the browser hasn't painted yet (dragging the scrollbar flashed white) */
*{box-sizing:border-box}[hidden]{display:none!important}
.navsep{font-size:11px;font-weight:700;letter-spacing:.12em;text-transform:uppercase;color:var(--muted);padding:14px 14px 2px}
.shead{font-size:12px;font-weight:700;letter-spacing:.1em;text-transform:uppercase;color:var(--muted);margin:26px 0 0 4px}
.hrow{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:10px 0;border-top:1px solid var(--line)}.hrow:first-child{border-top:0;padding-top:0}.hrow:last-child{padding-bottom:0}.hrow .sub{margin:2px 0 0}.hrow button{margin:0;flex:none}.hrow select{flex:none;max-width:65%}summary+.hrow{border-top:0;margin-top:6px}
.crash{padding:8px 14px}.crash summary{cursor:pointer;line-height:1.4}.crash pre,#d_tv pre{white-space:pre-wrap;word-break:break-word;font-size:12px;background:#0b0d0e;padding:10px;border-radius:8px;max-height:420px;overflow:auto}
.st-tiles{display:grid;grid-template-columns:repeat(auto-fill,minmax(130px,1fr));grid-auto-rows:1fr;gap:10px}.st-tiles div{background:var(--card2);border-radius:10px;padding:10px 14px}.st-tiles small{display:block;color:var(--muted);font-size:13px}.st-tiles b{font-size:18px}
.st-bar{display:grid;grid-template-columns:minmax(70px,40%) 1fr minmax(56px,auto);gap:12px;align-items:center;margin:7px 0}.st-bar .n{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.st-bar .t{height:12px;border-radius:4px;background:var(--card2);overflow:hidden}.st-bar .t i{display:block;height:100%;border-radius:4px}.st-bar .v{color:var(--muted);font-size:14px;text-align:right}
.st-cols{display:flex;gap:4px;margin:14px 0 4px}.st-cols div{flex:1;height:130px;padding-bottom:18px;position:relative;display:flex;align-items:flex-end;justify-content:center}.st-cols b{display:flex;flex-direction:column-reverse;width:70%;max-width:22px;min-height:2px;border-radius:3px;overflow:hidden;background:var(--card2)}.st-cols b i{display:block;min-height:1px}
.st-legend{display:flex;flex-wrap:wrap;justify-content:center;gap:4px 14px;margin:8px 0 12px;font-size:13px;color:var(--muted)}.st-legend span{display:flex;align-items:center;gap:6px}.st-legend i{width:10px;height:10px;border-radius:3px;display:inline-block}.st-cols small{position:absolute;bottom:0;left:-6px;right:-6px;text-align:center;font-size:11px;color:var(--muted);white-space:nowrap}
@media(max-width:700px){.st-days div:nth-child(odd) small{visibility:hidden}}
/* The browser's own file box says "Choose file" in the browser's language: it lies unseen over the page's own words, and still takes the click, the keyboard and a dropped file. */
.file{position:relative;display:flex;align-items:center;gap:14px;padding:6px 0;font-size:16px;color:#c9d1d9}
.file input{position:absolute;inset:0;width:100%;height:100%;opacity:0;font-size:0;cursor:pointer}.file input::file-selector-button{cursor:pointer}
.file b{flex:none;font-weight:600;font-size:17px;padding:14px 26px;border-radius:10px;background:#5ee37a;color:#0e1012}.file:hover b{filter:brightness(1.1)}.file:focus-within b{outline:2px solid var(--text);outline-offset:2px}
.file span{min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
#ask{max-width:min(92vw,480px);margin:auto;color:var(--text);border:2px solid var(--line)}#ask::backdrop{background:rgba(0,0,0,.6)}#ask p{margin:0;font-size:17px;line-height:1.45;white-space:pre-line}#ask .btns{justify-content:center}#ask .btns button{margin:16px 5px 0}
body{margin:0;font:16px/1.45 system-ui,-apple-system,'Segoe UI',Roboto,sans-serif;color:var(--text);background:var(--bg);--edge:max(300px,calc(50% - 305px));background:linear-gradient(90deg,var(--panel) var(--edge),#2a3035 0,#2a3035 calc(var(--edge) + 1px),#07080a 0,var(--bg) calc(var(--edge) + 15px))}
a{color:var(--acc)}
.app{display:grid;grid-template-columns:300px minmax(0,1fr);max-width:1210px;margin:0 auto;min-height:100vh}
aside{position:sticky;top:0;align-self:start;height:100vh;overflow:hidden auto;scrollbar-width:thin;padding:26px 18px 20px 26px}
/* The mark and the TV's lines start where the menu's icons do (16 px in; on a narrow screen 14), the name where their names do (52 px in). */
.brand{display:flex;align-items:center;gap:4px}.brand b{font-size:24px}.dev{display:block;padding-left:16px;color:var(--muted);font-size:12px;line-height:1.5;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.mi{display:flex;gap:4px}.mi span{overflow:hidden;text-overflow:ellipsis}.mi i{flex:none;font-style:normal}
.logo{width:34px;height:34px;margin-left:14px;flex:none;display:block} /* the mark starts 2 px into its picture */
.hint{color:var(--muted);font-size:13px;margin:8px 0 16px;padding-left:16px;display:flex;align-items:center;gap:12px;flex-wrap:wrap}
.dot{width:8px;height:8px;margin:0 8px;border-radius:50%;background:var(--acc);display:inline-block}
nav{display:flex;flex-direction:column;gap:4px}
nav a{display:flex;align-items:center;gap:12px;padding:9px 14px;border-radius:12px;border:2px solid transparent;color:var(--text);text-decoration:none;font-weight:700;font-size:17px}
.ic{display:inline-block;width:1.2em;height:1.2em;vertical-align:-.25em}.pick{display:flex;align-items:center;gap:.6em}.pick select{flex:1}.pick .ic{width:1.8em;height:1.8em;flex:none}.ic svg{width:100%;height:100%;display:block}
nav a i{font-style:normal;width:24px;height:24px;flex:none}nav a i svg{width:100%;height:100%;display:block}
nav a:hover{background:var(--card2)}
nav a.on{background:var(--card);color:var(--acc)}
nav a:focus-visible{background:var(--acc);color:var(--ink);outline:none}
main{padding:26px 30px 80px;min-width:0}.tab{max-width:760px}#t_following{max-width:none}
h1{font-size:30px;margin:4px 0 6px}
.desc{color:var(--muted);margin:0 0 6px;font-size:15px}
.grp{color:var(--muted);font-weight:700;font-size:13px;letter-spacing:1.4px;text-transform:uppercase;margin:24px 4px 8px}
.tab{display:none}.tab.on{display:block}
.card{background:var(--card);border:2px solid transparent;border-radius:14px;padding:16px 20px 18px;margin-top:10px}
.card:focus-within{border-color:var(--acc)}
h2{margin:0 0 2px;font-size:18px}.sub{color:var(--muted);margin:0 0 10px;font-size:15px}.out{color:var(--muted);margin:12px 0 0;font-size:15px;white-space:pre-line}.out .hrow b{color:var(--text)}
.names{display:flex;flex-wrap:wrap;gap:6px;list-style:none;margin:0 0 10px;padding:0}.names li{background:var(--card2);color:var(--text);border-radius:999px;padding:3px 10px;font-size:14px}
.rowi{display:flex;align-items:center;gap:14px;background:var(--card);border:2px solid transparent;border-radius:14px;padding:14px 20px;margin-top:10px;color:var(--text);text-decoration:none}
.rowi:hover,.rowi:focus{border-color:var(--acc);background:var(--sel);outline:none}
.rowi span{flex:1;min-width:0}.rowi b{font-size:17px;display:block}.rowi small{color:var(--muted);font-size:14px}
.rowi em{font-style:normal;color:var(--muted);font-weight:700;white-space:nowrap}.rowi em.warn{color:var(--warn)}
.muted{color:var(--muted);font-size:14px;margin:8px 0 0}.warn{color:var(--warn);font-size:14px;margin:6px 0 0}.warn.danger{color:var(--bad);font-size:15px;margin:10px 0 0}
input[type=text],input[type=password],input[type=url],input[type=search],textarea,select{width:100%;font:inherit;font-size:17px;padding:12px 14px;border-radius:10px;border:1px solid var(--line);background:#121518;color:var(--text);outline:none}
/* A drop-down is as wide as its longest choice, with an arrow of its own (owner, 2026-12-29). */
select{width:auto;min-width:92px;max-width:100%;padding-right:40px;cursor:pointer;-webkit-appearance:none;appearance:none;background:#121518 url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 12 8'%3E%3Cpath d='M1 1.5l5 5 5-5' fill='none' stroke='%23a0a7ab' stroke-width='1.8'/%3E%3C/svg%3E") no-repeat right 14px center/12px}
select:hover{border-color:#4a5257}.sitem>.pick select{flex:0 1 auto}
input:focus,textarea:focus,select:focus{border-color:var(--acc)}
textarea{resize:vertical}
.row{display:flex;gap:8px;align-items:stretch}.row input{flex:1;min-width:0}.row button{margin:0}
.lbl{display:block;margin:14px 0 6px;color:var(--muted);font-size:14px;font-weight:600}.ks{color:var(--acc);font-weight:400}
.check{display:flex;gap:12px;align-items:center;color:var(--muted);font-size:16px;line-height:1.4;margin-top:12px;cursor:pointer}
input[type=checkbox]{flex:none;width:22px;height:22px;margin:0;accent-color:#5ee37a;cursor:pointer;position:relative;top:-3px} /* level with the middle of the letters, not the line */
/* A setting is one row, as on the TV: what it is on the left, its switch or its choice at the right edge, a line between two (owner, 2026-12-29). */
.sitem{display:flex;align-items:center;justify-content:space-between;gap:28px;margin:0;padding:14px 0;border-top:1px solid var(--line);color:var(--text);font-size:16px;line-height:24px}
.sitem:first-child{border-top:0;padding-top:2px}.sitem:last-child{padding-bottom:0}.sitem.list{display:block}#sAbout{margin-top:16px}#sAbout .sitem:first-child{border-top:1px solid var(--line);padding-top:14px}
.stx{flex:1;min-width:0}.stx b,.list>b{display:block}.stx.nn{display:flex;align-items:center;flex-wrap:wrap;gap:2px 14px}.nn .snote,.nn .snote .svs{margin:0}.fold{margin:-4px 0 14px;padding:0;background:none}.fold>summary{font-weight:400;font-size:14px;color:var(--muted)}.fold>summary:hover,.fold[open]>summary{color:var(--text)}.fold>summary+.sitem{border-top:0}
/* A row of Home: the handle it is moved by, its switch, and what it shows, set in a little under it. */
.mv{display:grid;grid-template-columns:auto minmax(0,1fr);column-gap:10px;border-top:1px solid var(--line)}.mv:first-child{border-top:0}.mv>.sitem{border:0;padding:14px 0}.mv>.fold{grid-column:2;margin-left:18px}.mv.held{background:var(--card2);border-radius:10px;opacity:.85}
.grip{align-self:center;margin:0;padding:8px 6px;background:none;color:var(--muted);cursor:grab;touch-action:none}.grip:hover,.grip:focus-visible{color:var(--text)}.held .grip{cursor:grabbing}.grip svg{width:22px;height:22px;display:block;pointer-events:none}.sitem>.pick,.sitem>.stx+div{flex:none;max-width:50%}
input.sw{-webkit-appearance:none;appearance:none;width:44px;height:26px;border-radius:13px;background:#3a4145;top:0;transition:background .15s}.sw::after{content:'';position:absolute;left:3px;top:3px;width:20px;height:20px;border-radius:50%;background:#e8ecee;transition:transform .15s}
input.sw:checked{background:var(--acc)}.sw:checked::after{transform:translateX(18px);background:var(--accd)}.sw:focus-visible{outline:2px solid var(--text);outline-offset:2px}
@media(max-width:560px){.sitem.one{display:block}.sitem.one>.stx{display:block;margin-bottom:8px}.sitem>.pick,.sitem>.stx+div{max-width:none}.sitem{gap:16px}.sitem select{font-size:16px;padding:12px 32px 12px 12px;background-position:right 11px center}}
.check:not(.sitem) input{top:-1px}
kbd{color:var(--text);font:inherit;font-weight:700}.snote{display:block;color:var(--muted);font-size:14px;line-height:1.45;margin-top:2px}.chip{cursor:pointer}
button,.b{display:inline-flex;align-items:center;justify-content:center;gap:6px;font:inherit;font-size:16px;font-weight:700;padding:11px 16px;border-radius:10px;border:2px solid transparent;margin:12px 8px 0 0;background:var(--card2);color:var(--text);text-decoration:none;cursor:pointer}
button:hover,.b:hover{border-color:var(--acc)}
.go{background:var(--acc);color:var(--accd)}.go.tw{background:var(--tw);color:#fff}.go.tw:hover{border-color:#c9b0ff}
.ghost{background:transparent;border-color:var(--line)}
button:disabled{opacity:.4;cursor:default;border-color:transparent}
.btns{display:flex;flex-wrap:wrap}.glbl{margin:0 0 12px;color:var(--muted);font-size:15px}.sub+.glbl{margin-top:18px}
.snote .svs{display:block;margin-bottom:3px}.snote .svt{display:grid;grid-template-columns:max-content 1fr;column-gap:14px}.snote .sv-ic{margin-top:3px}label.sitem .snote .sv{display:inline-block;margin-right:6px}.svl{flex:none;font-weight:600;align-self:center}.addto .pick{flex:none;width:210px;position:relative}.addto .pick select{width:100%;padding-left:42px}.pick>.svl{position:absolute;left:14px;top:50%;transform:translateY(-50%);line-height:0;pointer-events:none}.pick>.svl img{margin:0!important}.addn{display:flex;gap:10px;align-items:stretch}.addn+.addn{margin-top:6px}.addn input,.addn .nm{flex:1;min-width:0}.addn input{text-overflow:ellipsis}.addn button{margin:0;flex:none;min-width:132px;padding-left:10px;padding-right:10px;white-space:nowrap}
@media(max-width:480px){.addn{gap:6px}.addto{flex-wrap:wrap}.addto>.pick,.addto>.svl,.addto>input,.addto>button{width:100%;flex:none}.addn input{padding-left:10px;padding-right:6px;font-size:15px}.addn button{min-width:112px;font-size:15px}}
.nm{padding:12px 14px;border-radius:10px;border:1px solid var(--line);font-size:17px;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
details{margin-top:10px;background:#15191c;border-radius:10px;padding:12px 14px}
summary{cursor:pointer;font-weight:700;color:var(--text)}
.steps{padding-left:20px;color:#cfd6da;font-size:15px}.steps li{margin:10px 0}
ol.steps3{list-style:none;padding:0;margin:0}
.steps3 li{display:flex;gap:14px;padding:14px 0;border-top:1px solid var(--line)}.steps3 li:first-child{border-top:0;padding-top:4px}
.sn{width:30px;height:30px;border-radius:50%;display:grid;place-items:center;font-weight:700;flex:none;background:var(--card2);color:var(--muted)}
.done .sn{background:var(--acc);color:var(--accd)}.now .sn{box-shadow:inset 0 0 0 2px var(--acc);color:var(--acc);background:transparent}
.later{opacity:.55}.sb{flex:1;min-width:0}.sb p{margin:4px 0 0;color:var(--muted);font-size:15px}
.codebox{margin-top:14px;padding:16px;border-radius:12px;background:#121518;border:2px solid var(--tw);text-align:center}
.cl{color:var(--muted);font-size:13px;text-transform:uppercase;letter-spacing:1px}
.code{font:700 34px/1.2 ui-monospace,Menlo,Consolas,monospace;letter-spacing:5px;margin:6px 0 4px}
.svc{display:grid;gap:8px;margin-top:6px}.svc details{margin:0}.svc p{margin:8px 0 0;color:#cfd6da;font-size:15px}
#toast{position:fixed;left:50%;bottom:22px;transform:translate(-50%,140%);opacity:0;background:var(--card2);border:2px solid var(--acc);color:var(--text);padding:12px 18px;border-radius:12px;transition:.25s;max-width:min(92vw,560px);z-index:20}
#toast.show{transform:translate(-50%,0);opacity:1}
#off{position:fixed;inset:0;z-index:30;background:#0e1012;display:none;align-items:center;justify-content:center;padding:24px}
body.off #off{display:flex}body.off .dot{background:var(--bad)}
.offc{max-width:440px;text-align:center}.offc h2{font-size:22px;margin:18px 0 6px}.offc ol{text-align:left;color:#cfd6da;padding-left:22px;margin:18px 0}.offc li{margin:8px 0}
.spin{width:44px;height:44px;margin:0 auto;border-radius:50%;border:4px solid var(--card2);border-top-color:var(--acc);animation:sp 1s linear infinite}@keyframes sp{to{transform:rotate(360deg)}}
.pw{position:relative}.pw input{padding-right:52px;font-family:ui-monospace,Menlo,Consolas,monospace;letter-spacing:.5px;-webkit-text-security:disc}
.pw.shown input{-webkit-text-security:none}
.masked{-webkit-text-security:disc}
.eye{position:absolute;right:6px;top:50%;transform:translateY(-50%);margin:0;padding:6px 8px;background:transparent;border:0;color:var(--muted)}.eye:hover{color:var(--acc);border:0}
.pw.shown .eye{color:var(--acc)}.pw.shown .slash{display:none}
.chips{display:flex;gap:8px;flex-wrap:wrap;margin-top:12px}
.chip{margin:0;padding:7px 12px;font-size:14px;border-radius:20px}.chip.on{background:var(--sel);border-color:var(--acc);color:var(--acc)}.chip small{color:var(--muted);font-weight:600}
.fr{display:flex;align-items:center;gap:12px;flex-wrap:wrap;background:var(--card);border:2px solid transparent;border-radius:14px;padding:10px 14px;margin-top:8px}
.fr.sel{border-color:var(--acc);background:var(--sel)}.fc{display:flex}.fc input{width:22px;height:22px;accent-color:#5ee37a;margin:0;top:0}
.av{width:44px;height:44px;border-radius:50%;object-fit:cover;background:var(--card2);flex:none;display:grid;place-items:center;font-weight:800;color:var(--muted)}
.fm{flex:1;min-width:150px}.fm b{font-size:16px;margin-right:8px;word-break:break-word}
.sv{font-size:11px;font-weight:800;padding:2px 7px;border-radius:6px;vertical-align:2px;margin-right:4px}
.sv-ic{width:16px;height:16px;border-radius:3px;vertical-align:-3px;object-fit:contain;margin-right:4px;flex:none}
.lbl .sv-ic{margin-right:6px}.chip .sv-ic{width:14px;height:14px;vertical-align:-2px;margin-right:2px}
.st-bar .sv-ic{width:20px;height:20px;vertical-align:-4px;margin-right:8px}.st-legend .sv-ic{margin-right:0}
.tag.on-air{color:#fff;background:#e5383b}.av.on-air{outline:2px solid #e5383b;outline-offset:1px}.fl{color:var(--muted);font-size:13px;margin:4px 0 0}.fsel{display:flex;flex-wrap:wrap;gap:8px;margin-top:10px}
.tag{display:inline-block;font-size:12px;color:var(--muted);background:var(--card2);padding:2px 8px;border-radius:10px;margin:4px 4px 0 0}
.fa{display:flex;gap:6px;flex-wrap:wrap}.fr>.fa{justify-content:flex-end;max-width:calc(100% - 256px)}@media(max-width:1200px){.fr>.fa{flex:0 0 100%;max-width:none;justify-content:flex-start}}.fa button{margin:0;padding:8px 12px;font-size:14px}
.gp{width:100%;border-top:1px solid var(--line);padding-top:8px}.gp .chips{margin-top:0}.gp .row{margin-top:10px}
.bulk{position:sticky;bottom:12px;z-index:4;display:flex;align-items:center;gap:8px;flex-wrap:wrap;background:var(--card2);border:2px solid var(--acc);border-radius:14px;padding:10px 14px;margin-top:12px;box-shadow:0 8px 24px rgba(0,0,0,.5)}
.bulk b{margin-right:auto}.bulk button{margin:0;padding:8px 12px;font-size:14px}.bulk select{font-size:14px;padding:8px 34px 8px 10px}
.gl{display:flex;align-items:center;gap:10px;padding:10px 0;border-top:1px solid var(--line)}.gl:first-child{border-top:0}.gl span{flex:1}.gl small{color:var(--muted)}.gl button{margin:0;padding:6px 12px;font-size:14px}.gl.cat{flex-wrap:wrap}.gl.cat span{min-width:9em}
#toast{display:flex;align-items:center;gap:12px}#toast button{margin:0;padding:6px 12px;font-size:14px}
.pad{display:grid;grid-template-columns:repeat(3,72px);grid-template-rows:repeat(3,64px);gap:8px;justify-content:center;margin:4px 0 4px}.pad button{margin:0;font-size:20px;border-radius:14px}
code{background:var(--card2);padding:2px 6px;border-radius:6px;font-size:14px;word-break:break-all}
.tri{display:inline-block;position:relative}
@media(max-width:820px){body{background:var(--bg)}.app{display:block}aside{position:sticky;height:auto;z-index:5;background:rgba(14,16,18,.94);backdrop-filter:blur(10px);-webkit-backdrop-filter:blur(10px);padding:14px 16px 10px;border-bottom:1px solid var(--line)}
.brand{gap:6px}.logo{width:32px;height:32px;margin-left:12px}.dev{padding-left:14px}.brand b{font-size:20px}.hint{margin:4px 0 8px;padding-left:14px;gap:6px}.dot{margin:0 6px}nav{flex-direction:row;overflow-x:auto;scrollbar-width:none}nav::-webkit-scrollbar{display:none}
nav a{flex:none;padding:8px 12px;font-size:15px;gap:6px}nav a i{width:20px;height:20px}main{padding:12px 16px 70px}h1{font-size:26px}}
</style></head><body>
<div class=app><aside>
<div class=brand><img class=logo src='{{K}}/logo.png' alt='' onerror="this.style.visibility='hidden'">
<b>Sidestream</b></div>
<small class=dev>{{I_TV}} {{DEVICE}}</small><small class='dev mi'><span>{{MODEL}}</span><i>· {{IP}}</i></small>
<div class=hint><span class=dot></span><span id=cs>{{h:Connected}}</span></div>
<nav>{{NAV}}</nav>
</aside><main>

<section class=tab id=t_home><h1>{{h:Remote & keyboard}}</h1><p class=desc>{{h:Type text or send links and control Sidestream on %s from here.|@DEVICE}}</p>
<p class='warn danger'>{{I_WARNING}} {{h:Traffic between this website and the TV isn't encrypted. Someone on your home network could see everything you type including passwords.}}</p>
<div class=grp>{{h:Send to %s|@DEVICE}}</div>
<div class=card><h2>{{h:Send text or links to the TV}}</h2><p class=sub>{{h:Type into any open box on the TV for searches or logins. Paste a stream link to open it or save a video to Watch later.}}</p>
<input id=v type=text placeholder='{{h:Paste a link or type text…}}' autocomplete=off autocapitalize=none autocorrect=off enterkeyhint=send>
<div class=btns><button class=go onclick='sendSmart()'>{{h:Send}}</button><button onclick="sendAs('search')">{{h:Search}}</button><button onclick="sendAs('watchlater')">{{h:+ Watch later}}</button><button onclick="go('next','','{{a:Next box}}')">{{h:Next box}} ⇥</button><button onclick="go('enter','','{{a:Pressed Enter}}')">{{h:Enter}} ↵</button></div>
<label class=check><input type=checkbox onchange="$('v').classList.toggle('masked',this.checked)"> {{h:Hide what I type (for passwords)}}</label></div>
<div class=grp>{{h:Remote}}</div>
<div class=card><div class=pad>
<span></span><button onclick="key('up')" aria-label='{{h:Up}}'>▲</button><span></span>
<button onclick="key('left')" aria-label='{{h:Left}}'>◀</button><button class=go onclick="key('ok')">OK</button><button onclick="key('right')" aria-label='{{h:Right}}'>▶</button>
<span></span><button onclick="key('down')" aria-label='{{h:Down}}'>▼</button><span></span></div>
<div class=btns style='justify-content:center'><button onclick="key('back')">{{I_BACK}} {{h:Back}}</button><button onclick="key('play')">{{I_PLAY}} {{h:Play / pause}}</button><button onclick="key('menu')">{{I_MENU}} {{h:Options}}</button><button id=sleepBtn onclick='cycleSleep()'>{{I_MOON}} <span>{{h:Sleep timer: %s|[[Off]]}}</span></button></div>
<p class=muted style='text-align:center'>{{h:Your computer's arrow keys plus Enter and Backspace also work when you aren't typing in a box.}}</p></div>
<div id=nowBox hidden><div class=grp>{{h:Currently watching}}</div><div class=card><div id=nowRows style='display:grid;gap:12px'></div></div></div>
<div class=grp>{{h:At a glance}}</div>
<a class=rowi href='#following'><span><b>{{h:Following}}</b><small>{{h:View and organize your followed channels}}</small></span><em>{{FOLLOWS}} ›</em></a>
<a class=rowi href='#twitch'><span><b>Twitch</b><small>{{h:Client ID and sign-in}}</small></span><em class='{{TW_CLASS}}'>{{TW_STATE}} ›</em></a>
<a class=rowi href='#stats'><span><b>{{h:Watched today}}</b><small>{{h:Your stats}}</small></span><em>{{TODAY}} ›</em></a>
<a class=rowi href='#backup'><span><b>{{h:Backup & sync}}</b><small>{{h:Sync with another TV on your home network or save a backup}}</small></span><em>›</em></a>
</section>

<section class=tab id=t_settings><h1 id=sTitle>{{h:Settings}}</h1><p class=desc id=sDesc></p>
<div id=sAll><p class=muted>{{h:Loading…}}</p></div>
</section>

<section class=tab id=t_following><h1>{{h:Following}}</h1><p class=desc>{{h:Everyone you follow on this TV. Organize channels into groups that each show as a row on the home screen. Check channels to change several at once.}}</p>
<div class=card><input id=fq type=search placeholder='{{F_SEARCH}}' oninput='renderF()' autocomplete=off autocapitalize=none><div class=chips id=fchips></div><div class=chips id=fgchips></div><div class=fsel><select id=fshow title='{{h:Show}}' aria-label='{{h:Show}}' onchange='renderF()'></select><select id=fsort title='{{h:Sort}}' aria-label='{{h:Sort}}' onchange='renderF()'></select></div></div>
<div class=card id=fclean hidden><h2>{{h:Clean up}}</h2><p class=sub>{{CLEAN_NOTE}}</p><div id=sClean></div>
<div class=btns><button class=go onclick='findInactive(this)'>{{h:Find inactive channels}}</button></div><div class=out id=cleanOut hidden></div><div class=btns id=cleanMore hidden><button class=ghost onclick='onlyUntold()'></button></div></div>
<div class=grp id=fcount>{{h:Loading…}}</div>
<div id=flist></div>
<div id=fbulk class=bulk hidden><b id=fbn></b><button class=ghost onclick='selAll()'>{{h:Select all shown}}</button><select id=fbgrp onchange='addSelToGroup(this)'></select><span id=fbnew class=row hidden style='max-width:260px'><input type=text id=fbnewIn placeholder='{{h:Group name…}}' onkeydown='if(event.key=="Enter")saveBulkNewG()'><button class=go onclick='saveBulkNewG()'>{{h:Add}}</button></span><button onclick='hideSel()'>{{h:Hide}}</button><button onclick="unF(Object.keys(fsel))">{{h:Unfollow}}</button><button class=ghost onclick='fsel={};ftop=false;renderF()'>{{h:Clear}}</button></div>
<div{{CATS}}><div class=grp>{{h:Categories}}</div>
<div class=card><h2>{{h:Categories you follow}}</h2><p class=sub>{{h:Open one on the TV to see everyone live in it. Put one in a group and its tile is in that group's row too.}}</p>
<div id=fcats></div></div></div>
<div class=grp>{{h:Your groups}}</div>
<div class=card><h2>{{h:Home screen groups}}</h2><p class=sub>{{h:Each group shows as its own row on the TV's home screen.}}</p>
<div class=row><input type=text id=newGrp placeholder='{{h:New group name (like Gaming or News)}}' autocomplete=off><button class=go onclick='createGrp()'>{{h:Create}}</button></div>
<div id=fglist style='margin-top:10px'></div></div>
</section>

<section class=tab id=t_channels><h1>{{h:Add channels}}</h1><p class=desc>{{h:Follow channels on the TV by name or import them from another app or site.}}</p>
<div id=sChan class=card hidden></div>
<div class=grp>{{h:Add by name}}</div>
<div class=card><h2>{{h:Add channels by name}}</h2><p class=sub>{{h:Separate names with commas. They're followed on the TV.}}</p><div id=box_add></div><div class=out id=addOut hidden></div></div>
<div class=grp>{{h:Import}}</div>
<div class=card><h2>{{h:Import from another app or site}}</h2><p class=sub>{{h:Bring over the channels you follow elsewhere. Pick a source to see the steps.}}</p>
<div class=svc>
<details><summary>Kick</summary><p>{{h:Open %s on a computer while signed in and choose %s. Scroll to the bottom until every channel loads. Save the page (Ctrl+S) and choose the .html file below.|<a href='https://kick.com/following' target=_blank rel=noopener>kick.com/following</a>|<b>Channels</b>}}</p></details>
<details><summary>Rumble</summary><p>{{h:Open %s while signed in. Save the page (Ctrl+S) and choose the .html file below.|<a href='https://rumble.com/account/subscriptions' target=_blank rel=noopener>rumble.com/account/subscriptions</a>}}</p></details>
<details><summary>Twitch</summary><p>{{h:The easiest way is to sign in on the %s and import your follows. You can also open %s and scroll until every channel loads. Save the page (Ctrl+S) and choose the .html file below. Set up Twitch first.|<a href='#twitch'>[[Twitch tab]]</a>|<a href='https://www.twitch.tv/directory/following/channels' target=_blank rel=noopener>twitch.tv/directory/following/channels</a>}}</p></details>
<details><summary>YouTube</summary><p>{{h:Open %s on a computer while signed in. Scroll to the bottom until every channel loads. Save the page (Ctrl+S) and choose the .html file below.|<a href='https://www.youtube.com/feed/channels' target=_blank rel=noopener>youtube.com/feed/channels</a>}}</p><p>{{h:Or open %s and choose %s ▶ %s only. Export and choose %s below. Exports from NewPipe or LibreTube or FreeTube also work.|<a href='https://takeout.google.com/takeout/custom/youtube' target=_blank rel=noopener>takeout.google.com</a>|<i>All YouTube data included</i>|<i>subscriptions</i>|<i>subscriptions.csv</i>}}</p></details>
</div>
<label class=lbl>{{h:What's in it}}</label><select id=impSvc>{{IMPORT_OPTIONS}}</select>
<label class=lbl>{{h:Paste links or names}}</label><textarea id=imp rows=4 placeholder='{{h:One per line…}}'></textarea>
<label class=lbl>{{h:Or choose a file}}</label><div class=file><b>{{h:Choose file}}</b><span></span><input type=file id=impFile accept='.csv,.json,.db,.html,.htm,.txt'></div>
<div class=btns><button class=go onclick='runImport()'>{{h:Import follows}}</button></div><div class=out id=impOut hidden></div></div>
</section>

<section class=tab id=t_addcategories><h1>{{h:Add categories}}</h1><p class=desc>{{h:Follow a game or category to see who's live in it from Home.}}</p>
<div class=grp>{{h:Add by name}}</div>
<div class=card><h2>{{h:Add categories by name}}</h2><p class=sub>{{h:Pick a service and type the category name. Separate names with commas. They're followed on the TV.}}</p>
<div id=box_cat></div><div class=out id=catOut hidden></div></div>
<div class=grp>{{h:Import}}</div>
<div class=card><h2>{{h:Import the categories you follow}}</h2><p class=sub>{{h:Bring over the categories you follow elsewhere. Pick a source to see the steps.}}</p>
<div class=svc>
<details><summary>Kick</summary><p>{{h:Open %s on a computer while signed in. Save the page (Ctrl+S) and choose the .html file below.|<a href='https://kick.com/following' target=_blank rel=noopener>kick.com/following</a>}}</p></details>
<details><summary>Twitch</summary><p>{{h:Open %s on a computer while signed in. Scroll to the bottom until every category loads. Save the page (Ctrl+S) and choose the .html file below.|<a href='https://www.twitch.tv/directory/following/games' target=_blank rel=noopener>twitch.tv/directory/following/games</a>}}</p></details>
</div>
<label class=lbl>{{h:Choose the saved page}}</label><div class=file><b>{{h:Choose file}}</b><span></span><input type=file id=catFile accept='.html,.htm,.txt'></div>
<div class=btns><button class=go onclick='runCatImport()'>{{h:Import categories}}</button></div><div class=out id=catImpOut hidden></div></div>
</section>

<section class=tab id=t_twitch><h1>Twitch</h1><p class=desc>{{h:A one-time setup that takes about 5 minutes. Add your Twitch client ID and sign in with a short code at twitch.tv/activate. Your client ID stays on this TV unless you include it in a backup or sync.}}</p>
<div class=grp>{{h:Set up}}</div>
<div class=card>{{TWITCH}}</div>
{{TWITCH_TURBO}}
{{TWITCH_ID}}
<div class=grp>{{h:Help}}</div>
<div class=card><h2>{{h:How to get a client ID}}</h2>{{GUIDE}}</div>
</section>

<section class=tab id=t_backup><h1>{{h:Backup & sync}}</h1><p class=desc>{{h:Sync with another TV running Sidestream on your home network or save a backup file.}}</p>
<div class=grp>{{h:Sync with another TV}}</div>
<div class=card><h2>{{h:Other TVs on your home network}}</h2><p class=sub>{{h:Works over Wi-Fi or Ethernet.}}</p><p class=sub>{{h:Keep both TVs awake with Sidestream open on screen. You can copy your full setup directly from one TV to the other.}}</p><p class=sub><b>{{h:You'll need to select Allow or Accept on the other TV}}</b></p><p class=sub>{{h:Sign-ins like Twitch and the Twitch Turbo player stay private on each TV. Sign in again on the other TV.}}</p>
<div class=btns><button class=go onclick='findPeers(true)'>{{I_SEARCH}} {{h:Find other TVs}}</button></div>
<label class=check><input type=checkbox id=syncKeys> {{h:Also transfer my API keys}}</label>
<div id=peerList style='margin-top:10px'><p class=muted>{{h:Click Find other TVs to scan your home network.}}</p></div></div>
<div class=grp>{{h:Save}}</div>
<div class=card><h2>{{h:Download a backup}}</h2><p class=sub>{{h:Saves your full Sidestream setup including follows and line-ups and stats. Sign-ins stay private on each TV and aren't included.}}</p>
<a class='b go' id=dl href='{{K}}/backup'>{{h:Download backup}}</a>{{KEYS_CHOICE}}</div>
<div class=grp>{{h:Restore}}</div>
<div class=card><h2>{{h:Restore}}</h2><p class=sub>{{h:From a backup of this TV or another one. Replaces what's on this TV.}}</p>
<div class=file><b>{{h:Choose file}}</b><span></span><input type=file id=f accept='.json,application/json'></div><div class=btns><button onclick='restore()'>{{h:Restore}}</button></div></div>
</section>

<section class=tab id=t_stats><h1>{{h:Stats}}</h1><p class=desc>{{h:Your watch time and viewing stats. Everything stays on this TV.}}</p>
<div id=statsBody><p class=muted>{{h:Loading…}}</p></div>
</section>

<section class=tab id=t_history><h1>{{h:History & storage}}</h1><p class=desc>{{h:What Sidestream remembers and the storage it uses.}}</p><div id=histBody><p class=muted>{{h:Loading…}}</p></div></section>

<section class=tab id=t_diagnostics><h1>{{h:Diagnostics}}</h1><p class=desc>{{h:Load times plus session logs and crash reports. Everything stays on this TV.}}</p>
<div class=card><h2>{{h:Download diagnostics}}</h2><p class=sub>{{h:Everything here and about this TV in one text file to attach when reporting a problem. It includes links to what you played while session logs are on.}}</p><div class=btns><button class=go onclick="location.href=K+'/diagnostics.txt'">{{h:Download}}</button></div></div>
<details class=card><summary>{{h:Load times}}</summary><div id=d_diagnostics><p class=muted>{{h:Loading…}}</p></div></details>
<div class=grp>{{h:Session logs}}</div>
<div class=card><div class=out id=d_sessions><p class=muted>{{h:Loading…}}</p></div></div>
<div class=grp>{{h:Crash reports}}</div>
<div class=card><div class=out id=d_crashes><p class=muted>{{h:Loading…}}</p></div></div>
<div class=grp>{{h:This TV}}</div>
<div class=card id=d_tv style='padding:12px'><p class=muted>{{h:Loading…}}</p></div>
</section>

<section class=tab id=t_about><h1>{{h:About & updates}}</h1>
<div class=grp>{{h:Updates}}</div>
<div class=card><h2>{{h:Check for updates}}</h2><p class=sub>{{h:Version %s is installed|@VERSION}}</p><div class=btns><button class=go onclick="go('update','','{{a:Checking for updates on the TV}}')">{{h:Check on the TV}}</button></div><div id=sAbout></div></div>
<div class=grp>{{h:Feedback}}</div>
<a class=rowi href='https://{{PROJECT}}' target=_blank rel=noopener><span><b>{{h:Sidestream on GitHub}}</b><small>{{h:Report a problem or suggest a feature}}</small></span><em>↗</em></a>
<div class=grp>{{h:Privacy}}</div>
{{PRIVACY}}
<div class=grp>{{h:License}}</div>
{{LICENSE}}
<a class=rowi href='{{K}}/licenses.txt' target=_blank rel=noopener><span><b>{{h:Read the licenses}}</b><small>{{h:The full texts in English}}</small></span><em>↗</em></a>
</section>
</main></div>

<div id=off><div class=offc><img src='{{K}}/logo.png' alt='' onerror="this.style.display='none'" style='width:72px;height:72px;display:block;margin:0 auto 18px'><div class=spin></div><h2>{{h:Reconnecting to %s…|@DEVICE}}</h2><p class=sub>{{h:The TV isn't answering. This website reconnects automatically.}}</p>
<ol><li>{{h:Turn on the TV and open %s.|<b>Sidestream</b>}}</li><li>{{h:Keep Sidestream open. The website works only while it's open.}}</li><li>{{h:Make sure this phone or computer is on the same network as the TV.}}</li><li>{{h:Still nothing? Open the side menu ▶ %s on the TV and scan the code again (the TV's address may have changed).|<b>[[Phone & computer]]</b>}}</li></ol>
<p class=muted id=offt></p><button class=go onclick='poll()'>{{h:Try now}}</button></div></div>
<dialog id=ask class=card><p id=askQ></p><div class=btns><button id=askY class=go></button><button class=ghost onclick="$('ask').close()">{{h:Cancel}}</button></div></dialog>
<div id=toast><span id=tt></span><button id=tu class=go hidden>{{h:Undo}}</button></div>

""";

    private static final String SCRIPT = """
<script>
var K='{{K}}',DEV='{{DEVICE_JS}}',LANG='{{LANG}}';
function $(i){return document.getElementById(i)}
// Everything this page asks for carries a mark the TV looks for (PhoneGuard.MARK): another site's pictures and links can't send one.
// 410 and 401: the website was turned off on the TV, or asks for its code now. Loaded again, the address says which.
var sending=0; // what's on its way to the TV and not answered yet: an import, a change
(function(f){window.fetch=function(u,o){o=o||{};o.headers={'X-Sidestream':'1'};var p=f.call(window,u,o);p.then(function(r){if(r.status==401||r.status==410)location.reload()},function(){});if(o.method){sending++;var d=function(){sending--};p.then(d,d)}return p}})(window.fetch);
function loadS(){fetch(K+'/settings',{cache:'no-store'}).then(function(r){return r.json()}).then(function(o){if(o.made!=MADE&&/^#(channels|addcategories|following)$/.test(location.hash)&&!unsaved())location.reload();else renderS(o)}).catch(lost)}
// A description, with the keys it names in bold white, as the TV draws them (KeyHints.named); a ▶ without a ◀ is a path.
function noteS(t){return esc(t).replace(String(t).indexOf('◀')<0?/\\bOK\\b|[▲▼]/g:/\\bOK\\b|[◀▲▼▶]/g,'<kbd>$&</kbd>')}
function itemS(it){var id=esc(it.id),note=it.note||it.services?"<small class=snote>"+iconsS(it)+noteS(it.note||'')+"</small>":"";
 if(it.type=='heading')return "<div class=shead>"+esc(it.label)+"</div>";
 if(it.type=='sub')return "<div class='lbl glbl'>"+esc(it.label)+"</div>"+(it.services?"<div class=snote>"+iconsS(it)+"</div>":"")+(it.note?"<p class=sub>"+noteS(it.note)+"</p>":"");
 if(it.type=='hidden'){var l=JSON.parse(it.value||'[]');return "<div class='sitem list'><b>"+esc(it.label)+" ("+l.length+")</b>"+note+l.map(function(c){return "<div class=hrow><div><b>"+svIcon(c.service,true)+esc(c.name)+"</b></div><button class=ghost data-k='"+esc(c.key)+"' onclick='unhideS(this)'>{{q:Unhide}}</button></div>"}).join('')+"</div>"}
 if(it.type=='bool'){var ic=it.id.indexOf('svc_')==0?svIcon(it.id.slice(4)):'';return "<label class='check sitem'><span class='stx"+(it.note?'':' nn')+"'><b>"+ic+esc(it.label)+"</b>"+note+"</span><input type=checkbox class=sw data-id='"+id+"'"+(it.value=='true'?' checked':'')+" onchange='setB(this)'></label>"}
 if(it.type=='choice')return "<div class='sitem one'><label class=stx for='sel_"+id+"'><b>"+esc(it.label)+"</b>"+note+"</label>"+(it.options.some(function(o){return o[2]})?"<div class=pick><i class=ic id='pi_"+id+"'>"+((it.options.filter(function(o){return o[0]==it.value})[0]||it.options[0])[2]||'')+"</i>":"<div>")+"<select id='sel_"+id+"' data-id='"+id+"' onchange='setC(this)'>"+it.options.map(function(o){return "<option value='"+esc(o[0])+"'"+(o[2]?" data-ic='"+esc(o[2])+"'":'')+(o[0]==it.value?' selected':'')+">"+esc(o[1])+"</option>"}).join('')+"</select></div></div>";
 if(it.type=='reset')return "<div class=sitem><span class=stx><b>"+esc(it.label)+"</b>"+note+"</span><button class=ghost style='margin:0' data-id='reset_"+id+"' onclick='resetRows()'>{{q:Reset}}</button></div>";
 // A list of names: one box, with whose chat beside it, then every service's names in one list, its icon in front of each.
 var l=JSON.parse(it.value||'[]'),of=it.options,to=of.filter(function(o){return o[0]==forN[it.id]})[0]||of.filter(function(o){return o[0]==it.to})[0]||of[0],named=function(k){return of.filter(function(o){return o[0]==k})[0][1]};
 return "<div class='sitem list names'>"+boxS(id,of,to,it.label,it.hint,it.add,'addN','pickN')+"<div class=lbl>"+esc(it.count)+"</div>"+l.map(function(n){return "<div class=addn><div class=nm>"+svIcon(named(n[0]),true)+esc(n[1])+"</div><button class=ghost data-id='"+id+"' data-k='"+esc(n[0])+"' data-n='"+esc(n[1])+"' onclick='removeN(this)'>"+esc(it.remove)+"</button></div>"}).join('')+"</div>"}
// One row that adds what's typed to one service: a drop-down of them (pick), its icon in front (just its name with nothing to pick), the box and its button (fn).
function boxS(id,of,to,label,hint,add,fn,pick){return "<div class='addn addto'>"+(of.length>1?"<div class=pick><span class=svl id='ni_"+id+"'>"+svIcon(to[1])+"</span><select id='ns_"+id+"' onchange='"+pick+"(this)'>"+of.map(function(o){return "<option value='"+esc(o[0])+"'"+(o==to?' selected':'')+">"+esc(o[1])+"</option>"}).join('')+"</select></div>":"<div class=svl>"+svIcon(to[1])+esc(to[1])+"</div>")+"<input type=text id='si_"+id+"' aria-label='"+esc(label+' '+hint)+"' autocomplete=off autocapitalize=none autocorrect=off spellcheck=false placeholder='"+esc(hint)+"' onkeydown='enterN(event,this)'><button class=go data-id='"+id+"' data-k='"+esc(to[0])+"' onclick='"+fn+"(this)'>"+esc(add)+"</button></div>"}
// The services a setting is for: a row of icons, or one for live chat and one for chat replay, by their names, where those differ.
function iconsS(it){if(!it.services)return '';var said=it.services[0].said;return "<span class='svs"+(said?' svt':'')+"'>"+it.services.map(function(r){return (said?"<span>"+esc(r.said)+"</span>":'')+"<span>"+r.of.map(function(s){return svIcon(s,true)}).join('')+"</span>"}).join('')+"</span>"}
/* A section's settings in boxes: each sub-heading (like the TV's) starts a new box under it, and each small title one that it heads.
   What belongs to the row above it (of: the words said for it) is folded away under that row. */
function cardsS(items){var h='',cur='',full=false,fold='',mv=false;
 function shut(){if(fold)cur+='</details>';if(mv)cur+='</div>';fold='';mv=false}
 function flush(){shut();if(cur)h+="<div class=card>"+cur+"</div>";cur='';full=false}
 items.forEach(function(it){if(!it.of)shut();else if(!fold){fold=it.of;cur+="<details class=fold data-k='of_"+esc(it.id)+"'><summary>"+esc(fold)+"</summary>"}
  if(it.type=='heading'){flush();h+=itemS(it);if(it.note)cur="<p class=sub>"+noteS(it.note)+"</p>"}else{if(it.type=='sub'){if(full)flush()}else full=true;
   if(it.move){mv=true;cur+="<div class=mv data-id='"+esc(it.id)+"'><button type=button class=grip data-id='move_"+esc(it.id)+"' title='"+esc(it.move)+"' aria-label='"+esc(it.move+' '+it.label)+"' onpointerdown='dragS(event,this)' onkeydown='keyMv(event,this)'>{{HANDLE}}</button>"}
   cur+=itemS(it)}});flush();return h}
function rowsS(p){return [].filter.call(p.children,function(x){return x.dataset.id&&x.classList.contains('mv')})}
/* A row of Home is dragged by its handle: its neighbours step over it as it passes their middle (it stays put itself, or the browser would
   let go of it), and the TV is told how many places it went. ▲▼ move it one place while the handle has the keyboard. */
function dragS(e,g){if(e.button)return;var m=g.parentNode,p=m.parentNode,all=function(){return rowsS(p)},
  mid=function(x){var r=x.getBoundingClientRect();return r.top+r.height/2},from=all().indexOf(m);
 e.preventDefault();g.setPointerCapture(e.pointerId);m.classList.add('held');
 g.onpointermove=function(v){var o=all(),i=o.indexOf(m),y=v.clientY;while(i>0&&y<mid(o[i-1])){p.insertBefore(o[i-1],m.nextSibling);o=all();i--}while(i<o.length-1&&y>mid(o[i+1])){p.insertBefore(o[i+1],m);o=all();i++}
  if(y<70)scrollBy(0,-14);else if(y>innerHeight-50)scrollBy(0,14)};
 g.onpointerup=function(){end();var by=all().indexOf(m)-from;if(by)moveS(m,by)};g.onpointercancel=function(){end();loadS()};
 function end(){g.onpointermove=g.onpointerup=g.onpointercancel=null;m.classList.remove('held')}}
function resetRows(){saveS({homeMove:'reset'})}
function moveS(m,by){saveS({homeMove:m.dataset.id.slice(4)+':'+by})}
function keyMv(e,g){var by=e.key=='ArrowUp'?-1:e.key=='ArrowDown'?1:0;if(!by)return;e.preventDefault();var m=g.parentNode,l=rowsS(m.parentNode);if(l[l.indexOf(m)+by])moveS(m,by)}
// The page's own boxes were made for the services shown when it was sent: with others now, the tabs that have them are loaded again, once
// nothing there would be lost by it. Asked only as a tab is opened: a setting just saved here still says so.
var MADE='{{MADE}}',TOSAVED=false;
function renderS(o){var h='';
 document.querySelectorAll('nav a[data-s]').forEach(function(a){a.hidden=o.sections.indexOf(a.getAttribute('href').slice(1))<0});
 // The section open here is gone with the services it was for: back to where those are chosen.
 var open=document.querySelector('nav a.on');if(open&&open.hidden){location.hash='#services';return}
 o.groups.forEach(function(g){
 if(g.id=='about'){partS('sAbout',g.items.map(itemS).join(''));return}
 if(g.id=='channels'){var add=g.items.filter(function(i){return i.id=='streamersOnly'||i.id=='importDays'}),cl=g.items.filter(function(i){return i.id=='inactiveDays'||i.id=='inactiveVideos'});
  var ic=g.icons?"<p class=sub>"+esc(g.icons)+"</p>":'';partS('sChan',ic+add.map(itemS).join(''));$('sChan').hidden=!add.length;partS('sClean',ic+cl.map(itemS).join(''));$('fclean').hidden=!cl.length;return}
 if(g.id==sGroup){$('sTitle').textContent=g.title;$('sDesc').innerHTML=esc(g.desc||'')+(g.icons?'<br>'+esc(g.icons):'');h=cardsS(g.items)}});
 if(!sGroup)return; // another tab is open: its settings went in above
 // A name half typed in one of the boxes stays in it; the box that has the keyboard isn't touched at all.
 var all=$('sAll'),a=document.activeElement,typed={},typing=a&&a.tagName=='INPUT'&&a.type=='text'&&all.contains(a);
 document.querySelectorAll('#sAll input[type=text]').forEach(function(i){if(i!=a&&i.value!=i.defaultValue)typed[i.id]=i.value});
 var back=hold(all);if(typing)aroundS(all,a,h);else all.innerHTML=h;back();Object.keys(typed).forEach(function(id){if($(id))$(id).value=typed[id]})}
// Draws all of it again but the box being typed in, which stays where it is: taken out, a phone would close its keyboard.
function aroundS(all,box,h){var d=document.createElement('div');d.innerHTML=h;var n=d.querySelector("[id='"+box.id+"']");if(!n){all.innerHTML=h;return}
 for(var o=box;o!=all;o=o.parentNode,n=n.parentNode){var p=o.parentNode,q=n.parentNode;while(p.firstChild!=o)p.removeChild(p.firstChild);while(p.lastChild!=o)p.removeChild(p.lastChild);
  while(q.firstChild!=n)p.insertBefore(q.firstChild,o);while(q.lastChild!=n)p.appendChild(n.nextSibling)}}
// The settings on the other tabs, drawn only when they changed.
function partS(id,h){var e=$(id);if(e._markup===h)return;var back=hold(e);put(e,h);back()}
function put(e,h){if(e._markup!==h){e.innerHTML=h;e._markup=h}}
function unhideS(el){saveS({unhide:el.getAttribute('data-k')})}
function setB(el){var o={};o[el.getAttribute('data-id')]=el.checked;saveS(o)}
function setC(el){var o={};o[el.getAttribute('data-id')]=el.value;var p=document.getElementById('pi_'+el.getAttribute('data-id')),op=el.options[el.selectedIndex];if(p&&op)p.innerHTML=op.getAttribute('data-ic')||'';saveS(o)}
function addN(el){var id=el.getAttribute('data-id'),b=$('si_'+id),o={};if(!b.value.trim()){b.focus();return}o[id]='+'+el.getAttribute('data-k')+':'+b.value;b.value='';delete forN[id];el.focus();saveS(o)}
function removeN(el){var o={};o[el.getAttribute('data-id')]='-'+el.getAttribute('data-k')+':'+el.getAttribute('data-n');el.focus();saveS(o)}
// The service picked beside each list's box, until something is added: from then on the TV says which was last.
var forN={};
function pickN(el){var id=el.id.slice(3);forN[id]=el.value;var i=$('ni_'+id),b=el.closest('.addn');i.innerHTML=svIcon(el.options[el.selectedIndex].text);b.querySelector('button').setAttribute('data-k',el.value);b.querySelector('input').focus()}
// Add channels' and Add categories' own such rows. A service waiting for Twitch to be set up has a button that goes there.
var ADDS={{ADDS}};
function addsS(id){var a=ADDS[id],of=a.of,to=of.filter(function(o){return o[0]==(forN[id]||a.to)})[0]||of[0];if(!to)return;
 $('box_'+id).innerHTML=boxS(id,of,to,a.label,to[2],to[3]?'{{j:Set up Twitch}}':'{{j:Add}}','addNames','pickA');$('si_'+id).disabled=to[3]}
function pickA(el){var id=el.id.slice(3),typed=$('si_'+id).value;forN[id]=el.value;addsS(id);var b=$('si_'+id);b.value=typed;(b.disabled?b.nextSibling:b).focus()}
function enterN(e,el){if(e.key=='Enter')el.nextSibling.click()}
function saveS(b){return fetch(K+'/settings',{method:'POST',body:JSON.stringify(b)}).then(function(r){return r.text().then(function(t){
 ['sAbout','sChan','sClean'].forEach(function(i){$(i)._markup=null}); // what was pressed there shows its new choice, saved or not
 if(!r.ok){say(t||'{{j:Not saved}}');loadS();return}renderS(JSON.parse(t));say('{{j:Saved on the TV}}');if('lang' in b)poll()})}).catch(lost)}
function say(s,undo){var t=$('toast'),u=$('tu');$('tt').textContent=s;u.hidden=!undo;u.onclick=function(){t.classList.remove('show');undo()};t.classList.add('show');clearTimeout(t._h);t._h=setTimeout(function(){t.classList.remove('show')},undo?9000:4500)}
function sayUndo(s,fn){say(s,fn)}
function go(a,x,ok){return fetch(K+'/'+a,{method:'POST',body:x}).then(function(r){return r.text().then(function(t){say(t&&t!='ok'?t:ok);return r.ok?t:''})}).catch(function(){lost()})}
var SG={language:'language',services:'services',homescreen:'home',watching:'watching',live:'live',chat:'chat'},sGroup=null;
function tab(){var h=(location.hash||'#home').slice(1);if(h=='keys')h='twitch';if(h=='settings')h='language';TOSAVED=h=='chatstats';if(TOSAVED)h='history';var page=SG[h]?'settings':h;sGroup=SG[h]||null;if(!$('t_'+page))h=page='home';
 document.querySelectorAll('.tab').forEach(function(e){e.classList.toggle('on',e.id=='t_'+page)});
 document.querySelectorAll('nav a').forEach(function(a){a.classList.toggle('on',a.getAttribute('href')=='#'+h)});window.scrollTo(0,0);
 var on=document.querySelector('nav a.on');if(on)on.scrollIntoView({block:'nearest',inline:'center'});if(h=='following')loadF();if(sGroup)loadS();if(h=='backup')findPeers(false);if(h=='stats')loadStats();if(h=='diagnostics'){loadPart('diagnostics');loadPart('tv');loadLogs()}if(h=='about')loadS();if(h=='channels'||h=='addcategories'||h=='following')loadS();if(h=='history')loadHist();}
function loadHist(){fetch(K+'/history',{cache:'no-store'}).then(function(r){return r.text()}).then(function(t){$('histBody').innerHTML=t;
 var at=TOSAVED&&$('savedAt'),m=document.querySelector('aside');TOSAVED=false;if(!at)return; // from the TV's code: down to the saved chat stats, once
 if(m&&m.offsetHeight<innerHeight)at.style.scrollMarginTop=m.offsetHeight+8+'px'; // on a phone the menu is a bar over the top
 at.open=true;at.scrollIntoView()}).catch(lost)}
// Asks first, in the TV's language: a browser's own confirm() has its buttons in the browser's.
function ask(q,yes,then){var d=$('ask');$('askQ').textContent=q;$('askY').textContent=yes;$('askY').onclick=function(){d.close();then()};d.showModal()}
function histAsk(x,q,yes){ask(q,yes,function(){histDo(x,true)})}
// Before a part of the page is drawn again: what puts back the boxes open in it and the keyboard's place (the same one, or the nearest that can be used).
function hold(h){var q='select,input,button',all=function(x){return Array.prototype.slice.call(h.querySelectorAll(x))},name=function(d){return d.dataset.k||d.firstChild.textContent},
 same=function(b){var n=b.dataset.id||b.getAttribute('aria-label')||b.getAttribute('onclick')||b.id;return n&&[n,b.dataset.k,b.dataset.n].join()}, // which name a Remove is for
 open=all('details').filter(function(d){return d.open}).map(name),now=all(q),at=now.indexOf(document.activeElement),was=at<0?'':same(now[at]),
  list=function(b){return b.dataset.id||b.getAttribute('onclick')},of=at>=0&&(now[at].dataset.k||now[at].dataset.n)?list(now[at]):'';
 return function(){all('details').forEach(function(d){if(open.indexOf(name(d))>=0)d.open=true});if(at<0||h.contains(document.activeElement))return;
  var can=function(b){return !b.disabled},is=all(q),// A name's button that went: the next name's, or after the last one the one before it, not a switch under the list.
   near=[is[at],is[at-1]].filter(function(b){return of&&b&&can(b)&&list(b)==of})[0],e=is.filter(function(b){return can(b)&&was&&same(b)==was})[0]||near||is.slice(at).filter(can)[0]||is.filter(can).pop();
  if(e)e.focus({preventScroll:true})}}
function histDraw(t){var h=$('histBody'),back=hold(h);h.innerHTML=t;back()}
function histDo(x,cleared){fetch(K+'/history',{method:'POST',body:x}).then(function(r){return r.text()}).then(function(t){histDraw(t);say(cleared?'{{j:Cleared}}':'{{j:Saved}}')}).catch(lost)}
function loadPart(p,body){return fetch(K+'/'+p,body?{method:'POST',body:body}:{cache:'no-store'}).then(function(r){if(!r.ok)throw r;return r.text()}).then(function(t){var d=$('d_'+p);if(d){var back=hold(d);d.innerHTML=t;back()}return true}).catch(function(){lost()})}
function loadLogs(){loadPart('sessions');loadPart('crashes')}
function clearLogs(p){var s=p=='sessions';ask(s?'{{j:Delete all session logs on the TV?}}':'{{j:Delete all crash reports on the TV?}}','{{j:Delete}}',function(){loadPart(p,'clear').then(function(done){if(done&&!$('d_'+p).querySelector('details'))say(s?'{{j:Session logs deleted}}':'{{j:Crash reports deleted}}')})})}
function loadStats(){fetch(K+'/stats',{cache:'no-store'}).then(function(r){return r.text()}).then(function(t){$('statsBody').innerHTML=t}).catch(lost)}
window.addEventListener('hashchange',tab);tab();
function key(k){fetch(K+'/key',{method:'POST',body:k}).catch(lost)}
// A button or link clicked with the mouse doesn't keep the keyboard: Enter and Space go to the TV again (a keyboard's own click has no detail).
document.addEventListener('click',function(e){var b=e.detail&&e.target.closest('a,button,summary');if(b)b.blur()});
document.addEventListener('keydown',function(e){var t=e.target.tagName;if($('ask').open||t=='INPUT'||t=='TEXTAREA'||t=='SELECT'||!$('t_home').classList.contains('on'))return;
 // The browser's own keys (Alt+Left goes back a page), and a press of the button or link the keyboard is on, aren't for the TV.
 if(e.ctrlKey||e.altKey||e.metaKey||(e.key=='Enter'||e.key==' ')&&e.target.closest('a,button,summary'))return;
 var m={ArrowUp:'up',ArrowDown:'down',ArrowLeft:'left',ArrowRight:'right',Enter:'ok',Backspace:'back',Escape:'back',' ':'play'}[e.key];if(m){e.preventDefault();key(m)}});
// The sites the TV opens links of (Links): each works without its https:// too.
function isLink(v){return /^https?:\\/\\//i.test(v)||/^(www\\.|m\\.)?((old\\.|api\\.)?bitchute\\.com|kick\\.com|odysee\\.com|rumble\\.com|twitch\\.tv|vaughn\\.live|vaughnlive\\.tv|youtube\\.com|youtu\\.be)\\//i.test(v)}
function sendSmart(){var e=$('v'),v=e.value;if(!v.trim()){say('{{j:Type or paste something first}}');return}
 if(isLink(v.trim()))go('link',v.trim(),'{{j:Opening on the TV}}');else go('type',v,'{{j:Sent to the TV}}');e.value=''}
function sendAs(a){var e=$('v'),v=e.value.trim();if(!v){say(a=='watchlater'?'{{j:Paste a video link first}}':'{{j:Type a search first}}');return}
 go(a,v,a=='watchlater'?'{{j:Saved to Watch later}}':'{{j:Searching on the TV}}');e.value=''}
function cycleSleep(){go('sleep','','{{j:Sleep timer updated}}').then(poll)}
function svIcon(s,named){if(!s)return '';return "<img class=sv-ic src='"+K+"/favicon/"+esc(String(s).toUpperCase())+"' alt='"+(named?esc(s)+"' title='"+esc(s):"")+"' style='margin-right:6px' data-l='"+esc(s)+"' onerror='"+(named?"svErr(this)":"this.remove()")+"'>"}
function svErr(img){var s=document.createElement('span');s.className='sv';s.style.background=img.dataset.c;s.style.color=img.dataset.t;s.textContent=img.dataset.l;img.replaceWith(s)}
// One row per stream on the TV (each of several in multi-view, the one with the sound marked): what it is, and a link to open it here.
function nowRow(s,several){var d=document.createElement('div'),top=document.createElement('div');top.style.cssText='display:flex;align-items:center;gap:10px;flex-wrap:wrap';
 if(s.service){var ic=document.createElement('img');ic.className='sv-ic';ic.src=K+'/favicon/'+encodeURIComponent(String(s.service).toUpperCase());ic.alt=s.service;ic.title=s.service;ic.style.marginRight='0';ic.onerror=function(){this.remove()};top.appendChild(ic)}
 if(s.live){var bg=document.createElement('span');bg.className='sv';bg.textContent='{{j:LIVE}}';bg.style.background='#e03e3e';bg.style.color='#fff';top.appendChild(bg)}
 var t=document.createElement('b');t.style.cssText='flex:1;min-width:140px';t.textContent=s.title;if(several&&s.active)t.insertAdjacentHTML('afterbegin',"{{I_SOUND}} ");top.appendChild(t);
 var u=s.url&&/^https?:\\/\\//i.test(s.url)?s.url:'';
 if(u){var op=document.createElement('a');op.dataset.u=u;op.className='b ghost';op.target='_blank';op.rel='noopener';op.style.cssText='margin:0;padding:7px 12px;font-size:14px';op.textContent='{{j:Open here}} ↗';op.href=u;top.appendChild(op)}
 var sub=document.createElement('p');sub.className='muted';sub.style.margin='4px 0 0';sub.textContent=(s.channel&&s.channel!=s.title?s.channel+' · ':'')+s.service+(s.live?' · {{j:LIVE}}':'');
 d.appendChild(top);d.appendChild(sub);return d}
// Something typed, chosen, ticked, on its way or still to be undone that making the page again would lose.
function unsaved(){var a=document.activeElement;return sending>0||$('ask').open||$('toast').classList.contains('show')&&!$('tu').hidden||Object.keys(fsel).length>0||!!(a&&/^(text|search|textarea)$/.test(a.type))
 ||[].some.call(document.querySelectorAll('input,textarea'),function(e){return e.type=='file'?e.files.length>0:/^(text|search|textarea)$/.test(e.type)&&e.value!=(e.dataset.orig||e.defaultValue)})}
var nowKey='';
function setVisible(id,on){var el=$(id);if(el&&el.hidden!==!on)el.hidden=!on}
function showNow(o){
 // The TV's menu language changed since this page was made: it's made again, once nothing here would be lost by that.
 // LANG, not the page's own lang: a browser that translates the page changes that one.
 if(o.lang&&o.lang!=LANG&&!unsaved()){location.reload();return}
 setVisible('nowBox',o.watching);
 // A recording's link names the moment it plays at, new at each asking: only the link is set then, the rows stay.
 if(o.watching){var list=o.streams&&o.streams.length?o.streams:[o],rows=$('nowRows'),k=JSON.stringify(list.map(function(s){return[s.title,s.channel,s.service,s.live,s.active,(s.url||'').split('?')[0]]}));
  if(k!=nowKey){nowKey=k;rows.textContent='';list.forEach(function(s){rows.appendChild(nowRow(s,list.length>1))})}
  else list.forEach(function(s,i){var a=rows.children[i]&&rows.children[i].querySelector('a[data-u]');if(a&&s.url&&a.dataset.u!=s.url){a.dataset.u=s.url;a.href=s.url}})}
 else nowKey='';
 var sb=$('sleepBtn').lastElementChild,label=fmt('{{j:Sleep timer: %s}}',o.sleep);if(sb&&sb.textContent!=label)sb.textContent=label;
 if(typeof o.twitchPlayer=='boolean'){setVisible('twTurboWrap',!o.twitchPlayer);setVisible('twTurboDone',o.twitchPlayer)}
 if(typeof o.twitchLoginOpen=='boolean')setVisible('twTypeBtn',o.twitchLoginOpen);
}
$('v').addEventListener('keydown',function(e){if(e.key=='Enter'){e.preventDefault();sendSmart()}});
function keyState(){fetch(K+'/keys',{cache:'no-store'}).then(function(r){return r.json()}).then(function(o){for(var n in o){var e=$('s_'+n);if(e)e.textContent=o[n]?'· '+(o[n]=='entered'?'{{j:entered}}':'{{j:built in}}'):'';var inp=$('k_'+n);if(inp&&!inp.value){inp.placeholder=o[n]=='entered'?'{{j:Saved. Use the eye to view or paste a new one}}':o[n]=='built in'?'{{j:Built into the app — paste to override}}':'{{j:Not set}}'}}}).catch(function(){})}
function saveKeys(){var p=[],els=document.querySelectorAll('#kf input[data-key]');for(var i=0;i<els.length;i++){var e=els[i],k=e.dataset.key,v=e.value.trim(),o=e.dataset.orig||'';
 if(v==o)continue;p.push(encodeURIComponent(k)+'='+encodeURIComponent(v||'-'))}
 if(!p.length){say('{{j:Nothing changed}}');return false}
 fetch(K+'/keys',{method:'POST',body:p.join('&')}).then(function(){say('{{j:Keys saved on the TV}}');setTimeout(function(){location.reload()},900)}).catch(lost);return false}
var F={follows:[],groups:[]},fsel={},fsvc='',fgrp='',fopen='',NOGRP=' none',ftop=false; // ftop: the ticked ones first (after Find inactive channels)
// Words with their %s, %d and %2$s filled in, in the order given; and a count in the one or the many form ("%d channels").
function fmt(s){var a=arguments,i=1;return s.replace(/%(?:(\\d)\\$)?[sd]/g,function(_,n){return a[n?+n:i++]})}
function many(n,one,more){return n==1?one:fmt(more,n)}
function chans(n){return many(n,'{{j:1 channel}}','{{j:%d channels}}')}
function of(n,all,said){return n==all?said:fmt('{{j:%1$s of %2$s}}',n,said)}
function inGrp(f){var g=f.groups||[];return !fgrp||(fgrp==NOGRP?!g.length:g.indexOf(fgrp)>=0)}
function esc(s){return String(s==null?'':s).replace(/[&<>"']/g,function(c){return{'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]})}
function kOf(el){return el.closest('[data-k]').dataset.k}
// Its look-again waits while the page is hidden, and goes on when it's back.
document.addEventListener('visibilitychange',function(){if(!document.hidden&&waitF)loadF(true)});
var againF,rawF,waitF;function loadF(again){clearTimeout(againF);if(again===true&&document.hidden){waitF=1;return}waitF=0;fetch(K+'/follows',{cache:'no-store'}).then(function(r){return r.text()}).then(function(t){var o=JSON.parse(t),e=document.activeElement,typing=again===true&&e&&e.type=='text'&&e.closest('#flist');
 if(!typing&&!(again===true&&t===rawF)){rawF=t;gotF(o)}
 if(o.checking&&location.hash=='#following')againF=setTimeout(function(){loadF(true)},4000)}).catch(lost)}
// One change, or a list of them sent one after another; the list is loaded again once, after the last. One that's refused
// ends it, and what the TV said is shown; done isn't called then (what was ticked or typed stays).
function editF(body,done){var all=[].concat(body),ok=true;rawF=null; // what loadF last read isn't what's shown from here on
 function send(i){return fetch(K+'/follows/edit',{method:'POST',body:JSON.stringify(all[i])}).then(function(r){ok=r.ok;return r.text()}).then(function(t){return ok&&i+1<all.length?send(i+1):t})}
 return send(0).then(function(t){if(!ok)done=null;
 return fetch(K+'/follows',{cache:'no-store'}).then(function(r){return r.json()}).then(function(o){gotF(o);if(done)done(t);else say(t)})}).catch(lost)}
// The list as the TV has it now. Ticks stay only on channels still in it.
function gotF(o){F=o;F.groups=F.groups||[];
 Object.keys(fsel).forEach(function(k){if(!F.follows.some(function(f){return f.key==k&&(fgrp!=NOGRP||inGrp(f))}))delete fsel[k]});renderF()}
// Something for the TV to show, which changes no list: that is loaded again only when the TV doesn't have it any more.
function onTv(b){go('follows/edit',JSON.stringify(b)).then(function(t){if(t=='{{j:That channel isn't followed any more}}'||t=='{{j:That category isn't followed any more}}')loadF()})}
function setGrp(g){fgrp=g||'';renderF()}
function togOpen(el){var k=kOf(el);fopen=fopen==k?'':k;renderF()}
function keyNewG(ev,inp){if(ev.key=='Enter'){ev.preventDefault();addNewG(kOf(inp),inp)}}
/* A bulk action is done: nothing stays selected (else it would count, and be acted on again, out of sight). */
function bulkDone(t){fsel={};renderF();say(t)}
function saveBulkNewG(){var inp=$('fbnewIn'),g=(inp.value||'').trim();if(!g){say('{{j:Type a group name first}}');return}
 inp.value='';$('fbnew').hidden=true;editF({action:'group_create',keys:Object.keys(fsel),group:g},bulkDone)}
// A choice list filled from what the TV offers; its options are written again only when they changed, keeping what was picked (at first: the one named).
function pickF(id,opts,first){var e=$(id),m=opts.map(function(x){return "<option value='"+esc(x.id)+"'>"+esc(x.label)+"</option>"}).join('');
 if(e._m!==m){var v=e._m==null?first:e.value;e.innerHTML=m;e._m=m;e.value=v;if(e.value!==v)e.value=first}return e.value}
function renderF(){var q=($('fq').value||'').trim().toLowerCase(),n=Object.create(null);
 F.follows.forEach(function(f){if(!n[f.service])n[f.service]=[f.service,f.label,0];n[f.service][2]++});
 (F.categories||[]).forEach(function(c){if(!n[c.service])n[c.service]=[c.service,c.label,0]}); // a service only categories are followed on has its chip too
 // A service or group filtered to that is gone now (its last channel unfollowed, deleted on the TV): everyone again.
 if(!n[fsvc])fsvc='';if(fgrp!=NOGRP&&!F.groups.some(function(g){return g.name==fgrp}))fgrp='';
 var ch=[['','{{j:All}}',F.follows.length]];Object.keys(n).sort().forEach(function(s){ch.push(n[s])});
 var chips=ch.map(function(c){return "<button class='chip"+(fsvc==c[0]?" on":"")+"' data-s='"+esc(c[0])+"' onclick='fsvc=this.dataset.s;renderF()'>"+svIcon(c[0])+esc(c[1])+" <small>"+c[2]+"</small></button>"}).join('');
 put($('fchips'),chips);
 var gc=$('fgchips');
 if(F.groups.length){gc.hidden=false;put(gc,"<button class='chip"+(!fgrp?" on":"")+"' onclick='setGrp(this.dataset.g)' data-g=''>{{q:Everyone}}</button>"
  +"<button class='chip"+(fgrp==NOGRP?" on":"")+"' onclick='setGrp(NOGRP)'>{{q:Not in a group}} <small>"+F.follows.filter(function(f){return !(f.groups||[]).length}).length+"</small></button>"
  +F.groups.map(function(g){return "<button class='chip"+(fgrp==g.name?" on":"")+"' data-g=\\""+esc(g.name)+"\\" onclick='setGrp(this.dataset.g)'>{{I_FOLDER}} "+esc(g.name)+" <small>"+g.count+"</small></button>"}).join(''))}
 else{gc.hidden=true;fgrp=''}
 // Who is shown and the order: the TV's own choices (FollowFilter); each channel says what it is in and where it sorts.
 var show=pickF('fshow',F.shows||[],'all'),si=(F.sorts||[]).map(function(x){return x.id}).indexOf(pickF('fsort',F.sorts||[],'az'));
 var list=F.follows.filter(function(f){return(!onlyF||onlyF[f.key])&&(!fsvc||f.service==fsvc)&&inGrp(f)&&(show=='all'||(f.in||[]).indexOf(show)>=0)&&(!q||f.name.toLowerCase().indexOf(q)>=0||f.id.toLowerCase().indexOf(q)>=0)})
  .sort(function(a,b){var x=ftop?!fsel[a.key]-!fsel[b.key]:0;return x||(si>=0&&a.rank&&b.rank?a.rank[si]-b.rank[si]:(a.name.toLowerCase()<b.name.toLowerCase()?-1:1))});
 F.shown=list;
 // The categories followed answer to the same box and chips (owner, 2026-12-24): a name typed, a service, a group.
 // "Show" picks channels by what they do (live, hidden, inactive): with one of those chosen, no category is listed.
 var C=F.categories||[],cats=C.filter(function(c){return show=='all'&&!onlyF&&(!fsvc||c.service==fsvc)&&inGrp(c)&&(!q||c.name.toLowerCase().indexOf(q)>=0)});
 $('fcount').textContent=of(list.length,F.follows.length,chans(F.follows.length))+(C.length?' \u00b7 '+of(cats.length,C.length,many(C.length,'{{j:1 category}}','{{j:%d categories}}')):'');
 var emptyMsg=!F.follows.length?"{{q:You don't follow any channels yet.}} <a href='#channels'>{{q:Add channels}}</a>"
  :fgrp==NOGRP&&!q&&!fsvc?"{{q:Everyone you follow is in a group.}}"
  :fgrp&&fgrp!=NOGRP&&!q&&!fsvc?fmt("{{q:No channels in “%s” yet.}}",esc(fgrp))+" <button class=ghost style='margin:0 0 0 8px;padding:6px 12px;font-size:14px' onclick='setGrp(this.dataset.g)' data-g=''>{{q:Show all channels}}</button>"
  :"{{q:No channels match.}}";
 rowsF(list,"<div class=card><p class=sub style='margin:0'>"+emptyMsg+"</p></div>");bulkF();
 put($('fbgrp'),"<option value=''>{{q:Add to group…}}</option>"+F.groups.map(function(g){return "<option value=\\""+esc(g.name)+"\\">"+esc(g.name)+"</option>"}).join('')+"<option value='__new__'>＋ {{q:New group…}}</option>");
 put($('fglist'),F.groups.length?F.groups.map(function(g){return "<div class=gl><span><b>{{I_FOLDER}} "+esc(g.name)+"</b> <small>"+esc(g.holds)+"</small></span><button class=ghost data-g=\\""+esc(g.name)+"\\" onclick='delGrp(this.dataset.g)'>{{q:Delete}}</button></div>"}).join(''):"<p class=muted>{{q:No groups yet. Create one above to add a custom row to the TV home screen.}}</p>");
 // The categories followed, the ones the filters leave: opening it on the TV, a chip for each group (lit: it's in it), and Unfollow.
 // Drawn only when they or the groups changed: not for each letter typed that leaves the same ones.
 var cl=$('fcats'),cs=JSON.stringify([cats,F.groups.map(function(g){return g.name}),C.length]);if(cl&&cl.sig!==cs){cl.sig=cs;cl.innerHTML=cats.length?cats.map(function(c){return "<div class='gl cat'><span><b>"+svIcon(c.service)+esc(c.name)+"</b></span>"
  +"<button class=ghost data-c=\\""+esc(c.ref)+"\\" onclick=\\"onTv({action:'category_open',category:this.dataset.c})\\">{{q:Open on TV}}</button>"
  +F.groups.map(function(g){var has=(c.groups||[]).indexOf(g.name)>=0;return "<button class='chip"+(has?" on":"")+"' data-c=\\""+esc(c.ref)+"\\" data-g=\\""+esc(g.name)+"\\" onclick=\\"editF({action:'category_group',category:this.dataset.c,group:this.dataset.g,in:"+(!has)+"})\\">{{I_FOLDER}} "+esc(g.name)+"</button>"}).join('')
  +"<button class=ghost data-c=\\""+esc(c.ref)+"\\" onclick=\\"editF({action:'category_unfollow',category:this.dataset.c})\\">{{q:Unfollow}}</button></div>"}).join('')
  :C.length?"<p class=muted>{{q:No categories match.}}</p>":"<p class=muted>{{q:You don't follow any categories yet}} <a href='#addcategories'>{{q:Add categories}}</a></p>"}
}
// The bar for the ticked ones.
function bulkF(){var sel=Object.keys(fsel).length;$('fbulk').hidden=!sel;$('fbn').textContent=fmt('{{j:%d selected}}',sel)}
function avErr(img){var d=document.createElement('div');d.className=img.className;d.textContent=img.dataset.ch||'?';img.replaceWith(d)}
// The channels' rows (or `none`, said when there are none): each is made again only when it says something else, so the others keep
// their picture and the keyboard. Who is ticked and a group name half typed aren't part of what a row says: they are put in it after.
var newG={}; // by channel
function rowsF(list,none){var h=$('flist'),back=h.contains(document.activeElement)?hold(h):null,was={},d=document.createElement('div'),
  all=function(x,q){return Array.prototype.slice.call(q?x.querySelectorAll(q):x.children)},
  rows=list.length?list.map(function(f){return{k:f.key,m:rowF(f)}}):[{k:'',m:none}];
 all(h).forEach(function(e){was[e.dataset.k||'']=e});
 rows.forEach(function(r){var e=was[r.k];if(e&&e._m===r.m){r.e=e;delete was[r.k]}});
 Object.keys(was).forEach(function(k){h.removeChild(was[k])});
 d.innerHTML=rows.map(function(r){return r.e?'':r.m}).join('');
 var made=all(d),at=h.firstChild;
 rows.forEach(function(r){var e=r.e;
  if(!e){e=made.shift();e._m=r.m;if(r.k)all(e,'button,input').forEach(function(b){b.dataset.k=r.k;if(b.type=='text')b.value=newG[r.k]||''})} // whose it is, for hold()
  if(e===at)at=at.nextSibling;else h.insertBefore(e,at);
  if(r.k)tickF(e)});
 if(back)back()}
function tickF(e){var on=!!fsel[e.dataset.k],b=e.querySelector('input');if(b.checked!=on)b.checked=on;if(e.classList.contains('sel')!=on)e.classList.toggle('sel')}
function rowF(f){var open=fopen==f.key,gs=f.groups||[],ch=(f.name||'?').charAt(0).toUpperCase();
 var gp=open?"<div class=gp><div class=chips>"+(F.groups.length?F.groups.map(function(g){var has=gs.indexOf(g.name)>=0;
  return "<button class='chip"+(has?" on":"")+"' data-id=in data-n=\\""+esc(g.name)+"\\" onclick='togG(kOf(this),this.dataset.n,"+(has?"false":"true")+")'>"+(has?"✓ ":"＋ ")+esc(g.name)+"</button>"}).join(''):"<span class=muted>{{q:No groups yet — create one below}}</span>")
  +"</div><div class=row><input type=text data-id=new placeholder='{{q:New group name…}}' oninput='newG[kOf(this)]=this.value' onkeydown='keyNewG(event,this)'><button onclick='addNewG(kOf(this),this.previousElementSibling)'>{{q:Add}}</button></div></div>":"";
 return "<div class=fr data-k=\\""+esc(f.key)+"\\"><label class=fc><input type=checkbox data-id=tick onchange='selF(kOf(this),this.checked,this)'></label>"
 +(f.avatar?"<img class='av"+(f.live?" on-air":"")+"' src=\\""+esc(f.avatar)+"\\" alt='' referrerpolicy=no-referrer loading=lazy data-ch=\\""+esc(ch)+"\\" onerror='avErr(this)'>":"<div class='av"+(f.live?" on-air":"")+"'>"+esc(ch)+"</div>")
 +"<div class=fm><img class=sv-ic src='"+K+"/favicon/"+esc(f.service)+"' alt='"+esc(f.label)+"' title='"+esc(f.label)+"' data-l='"+esc(f.label)+"' data-c='"+esc(f.color)+"' data-t='"+esc(f.text)+"' onerror='svErr(this)'><b>"+esc(f.name)+"</b>"+(f.live?"<span class='tag on-air'>{{q:Live now}}</span>":"")+(f.hidden?"<span class=tag>{{q:Hidden}}</span>":"")
 +gs.map(function(g){return "<span class=tag>{{I_FOLDER}} "+esc(g)+"</span>"}).join('')+(!f.live&&f.last?"<p class=fl>"+esc(f.last)+"</p>":"")+"</div>"
 +"<div class=fa>"+(f.live?"<button class=ghost onclick=\\"onTv({action:'watch',keys:[kOf(this)]})\\">{{q:Watch live on TV}}</button>":"")+"<button class=ghost onclick=\\"onTv({action:'open',keys:[kOf(this)]})\\">{{q:Open on TV}}</button>"
 +"<button class=ghost onclick='togOpen(this)'>{{q:Groups}}"+(gs.length?" ("+gs.length+")":"")+"</button>"
 +"<button class=ghost onclick=\\"editF({action:(F.follows.filter(function(f){return f.key==kOf(this)},this)[0]||{}).hidden?'unhide':'hide',keys:[kOf(this)]})\\">"+(f.hidden?"{{q:Unhide}}":"{{q:Hide}}")+"</button>"
 +"<button class=ghost onclick='unF([kOf(this)])'>{{q:Unfollow}}</button></div>"+gp+"</div>"}
function togG(k,g,add){editF({action:add?'group_add':'group_remove',keys:[k],group:g})}
function addNewG(k,inp){var g=(inp.value||'').trim();if(!g){say('{{j:Type a group name first}}');return}inp.value='';delete newG[k];editF({action:'group_create',keys:[k],group:g})}
function createGrp(){var e=$('newGrp'),g=(e.value||'').trim();if(!g){say('{{j:Type a group name first}}');return}e.value='';editF({action:'group_create',keys:[],group:g})}
function delGrp(g){ask(fmt('{{j:Delete group "%s"? Channels stay followed.}}',g),'{{j:Delete}}',function(){if(fgrp==g)fgrp='';editF({action:'group_delete',group:g})})}
function addSelToGroup(sel){var g=sel.value;sel.value='';if(!g)return;
 if(g=='__new__'){$('fbnew').hidden=false;$('fbnewIn').focus();return}
 $('fbnew').hidden=true;editF({action:'group_add',keys:Object.keys(fsel),group:g},bulkDone)}
// One ticked: only its row and the bar under the list.
function selF(k,on,b){if(on)fsel[k]=1;else delete fsel[k];tickF(b.closest('.fr'));bulkF()}
function selAll(){(F.shown||[]).forEach(function(f){fsel[f.key]=1});renderF()}
// Ticks the followed channels that haven't streamed for the time chosen (the TV asks their services): Unfollow, or untick the ones to keep.
// The channels the clean-up couldn't tell for (untoldF): the list shows only them (onlyF) until the button is pressed again, none of them ticked.
// What the check said of each (cleanF) stands above the list it is about; the ticks of the inactive ones (tickedF) come back with everyone.
var untoldF=null,onlyF=null,tickedF={},cleanF=['',''];
function sayUntold(){$('cleanMore').hidden=!untoldF;$('cleanMore').firstChild.textContent=onlyF?'{{j:Show everyone}}':'{{j:Show the ones it couldn't tell for}}'}
function everyoneF(){$('fq').value='';fsvc='';fgrp='';$('fshow').value='all'}
function onlyUntold(){onlyF=onlyF?null:untoldF;if(onlyF){tickedF=fsel;fsel={};everyoneF()}else{fsel={};F.follows.forEach(function(f){if(tickedF[f.key])fsel[f.key]=1})}cleanSaid(cleanF[onlyF?1:0]);sayUntold();renderF()}
function findInactive(b){b.disabled=true;untoldF=null;if(onlyF){onlyF=null;renderF()}sayUntold();cleanSaid('{{j:Checking who has streamed live…}}');watchCheck(cleanSaid);fetch(K+'/follows/inactive',{method:'POST'}).then(function(r){return r.json()}).then(function(o){
 endCheck();b.disabled=false;var n=o.keys.length;fsel={};o.keys.forEach(function(k){fsel[k]=1});everyoneF();ftop=n>0;if(o.unknown.length){untoldF={};o.unknown.forEach(function(k){untoldF[k]=1})}sayUntold();renderF();
 var m=o.said;say(m);cleanF=[m+(n?'. {{j:Unfollow the selected channels below or uncheck any you want to keep.}}':'')+(o.untold?' '+o.untold:''),o.untold];cleanSaid(cleanF[0])}).catch(function(){endCheck();cleanSaid('');b.disabled=false;lost()})}
function unF(keys){if(keys.length>1)ask(fmt('{{j:Unfollow %d channels?}}',keys.length),'{{j:Unfollow}}',function(){unFNow(keys)});else if(keys.length)unFNow(keys)}
function unFNow(keys){var items=F.follows.filter(function(f){return keys.indexOf(f.key)>=0});
 editF({action:'unfollow',keys:keys},function(t){keys.forEach(function(k){delete fsel[k]});renderF();sayUndo(t,function(){undoUnF(items)})})}
// Follows them again with only what that needs, some at a time: thousands in one go are more than the TV takes.
function undoUnF(items){var parts=[];for(var i=0;i<items.length;i+=200)parts.push({action:'follow',items:items.slice(i,i+200).map(function(f){
  return{service:f.service,id:f.id,name:f.name,avatar:f.avatar,groups:f.groups}})});
 return editF(parts,parts.length>1?function(){say(fmt('{{j:Following %d channels again}}',items.length))}:null)}
function hideSel(){editF({action:'hide',keys:Object.keys(fsel)},bulkDone)}
function loadKeys(){fetch(K+'/keys?show=1',{cache:'no-store'}).then(function(r){if(!r.ok)throw 0;return r.json()}).then(function(o){
 keysLoaded=true;for(var n in o){var e=$('k_'+n);if(e&&e.dataset.dirty!='1'){e.value=o[n];e.dataset.orig=o[n]}}}).catch(function(){})}
var keysLoaded=false;
function eye(n){var e=$('k_'+n);e.parentNode.classList.toggle('shown');if(!keysLoaded)loadKeys()}
function clearKey(n){ask('{{j:Remove this saved key from the TV?}}','{{j:Remove}}',function(){
 fetch(K+'/keys',{method:'POST',body:encodeURIComponent(n)+'=-'}).then(function(){say('{{j:Key removed}}');setTimeout(function(){location.reload()},700)}).catch(lost)})}
function saveId(){var v=$('twid').value.trim();if(!v){say('{{j:Paste your client ID first}}');return}
 fetch(K+'/keys',{method:'POST',body:'TWITCH_CLIENT_ID='+encodeURIComponent(v)}).then(function(){say('{{j:Client ID saved. Now sign in.}}');setTimeout(function(){location.reload()},900)}).catch(lost)}
// The most the TV takes in one go (PhoneLink.MAX_BODY_BYTES): more isn't sent at all, and is said here.
function tooBig(d){if(new Blob([d]).size<=8388608)return false;say("{{j:That's too large (8 MB at most)}}");return true}
function restore(){var file=$('f').files[0];if(!file){say('{{j:Choose a backup file first}}');return}if(tooBig(file))return;ask('{{j:Replace what's on this TV with this backup? This can't be undone.}}','{{j:Restore}}',function(){var r=new FileReader();r.onload=function(){go('restore',r.result,'{{j:Restored}}').then(function(t){if(t)noFile('f')})};r.readAsText(file)})}
function findPeers(force){var el=$('peerList');if(!el)return;el.innerHTML="<p class=muted>{{q:Scanning your home network…}}</p>";
 fetch(K+'/peers'+(force?'?force=1':''),{method:'POST'}).then(function(r){return r.json()}).then(function(list){
  if(!list.length){el.innerHTML="<p class=muted>{{q:No other TVs running Sidestream found. Make sure the other TV is awake with Sidestream open and try again.}}</p>";return}
  el.innerHTML=list.map(function(p){return "<div class=gl><span><b>{{I_TV}} "+esc(p.device)+"</b><br><small>"+esc(p.model)+" · "+esc(p.ip)+" · "+esc(chans(p.follows))+(p.groups?" · "+esc(many(p.groups,"{{j:1 group}}","{{j:%d groups}}")):"")+"</small></span>"
   +"<div class=fa><button class=go data-ip=\\""+esc(p.ip)+"\\" data-p=\\""+p.port+"\\" data-n=\\""+esc(p.device)+"\\" onclick='syncTv(this,true)'>{{q:Send}} →</button>"
   +"<button class=ghost data-ip=\\""+esc(p.ip)+"\\" data-p=\\""+p.port+"\\" data-n=\\""+esc(p.device)+"\\" onclick='syncTv(this,false)'>← {{q:Copy here}}</button>"
   +"<a class='b ghost' style='margin:0;padding:8px 12px;font-size:14px' href='http://"+esc(p.ip)+":"+p.port+"/{{FIRST_KEY}}' target=_blank rel=noopener>{{q:Open}} ↗</a></div></div>"}).join('');
 }).catch(function(){el.innerHTML="<p class=muted>{{q:Couldn't scan the network.}}</p>"})}
function syncTv(btn,push){var ip=btn.dataset.ip,port=+btn.dataset.p||13390,name=btn.dataset.n,keys=!!($('syncKeys')&&$('syncKeys').checked);
 var msg=fmt(push?'{{j:Send this TV's follows, groups, settings, watch history, and stats to %s?}}':'{{j:Replace this TV's follows, groups, settings, watch history, and stats with the ones from %s?}}',name)+(keys?' ({{j:includes API keys}})':'')+'\\n\\n'
  +(push?fmt('{{j:%s will also ask to confirm on screen before replacing anything.}}',name)+' ':fmt('{{j:%s will ask to confirm on screen}}',name)+'\\n')+'{{j:Sign-ins like Twitch stay on each TV and are never copied.}}';
 ask(msg,push?'{{j:Send}}':'{{j:Copy here}}',function(){
 say(fmt(push?'{{j:Sent to %s — confirm on that TV screen…}}':'{{j:Waiting for confirmation on %s…}}',name));
 fetch(K+'/sync',{method:'POST',body:JSON.stringify({dir:push?'push':'pull',ip:ip,port:port,keys:keys})}).then(function(r){return r.text().then(function(t){
  say(t);if(!push&&r.ok)setTimeout(function(){location.reload()},1200)})}).catch(lost)})}
function addNames(el){var id='si_'+el.getAttribute('data-id'),svc=el.getAttribute('data-k'),out=isCats(svc)?catSaid:addSaid,e=$(id),t=e.value.trim();if(e.disabled){location.hash='#twitch';return}
 if(!t){say('{{j:Type some names first}}');e.focus();return}out('{{j:Adding…}}');importing(svc,t,out).then(function(ok){if(!ok)return;e=$(id);if(e.value.trim()==t)e.value='';if(isCats(svc))loadF()})}
// An import's source is categories: a saved page's ('categories'), or names for one service ('categories:twitch').
function isCats(svc){return svc.indexOf('categories')==0}
// What an import or a clean-up said stays under its button after the toast has gone.
function keeps(id){return function(t,html){var o=$(id);o[html?'innerHTML':'textContent']=t||'';o.hidden=!t}}
var impSaid=keeps('impOut'),addSaid=keeps('addOut'),twSaid=keeps('twOut'),cleanSaid=keeps('cleanOut'),catSaid=keeps('catOut'),catImpSaid=keeps('catImpOut');
/* Adding channels, by name or from an import: how far it is shows under its button (out); at the end a short pop-up, and under the
   button the counts as rows with the names they stand for. Ends with whether it worked: if not, what was typed or chosen stays. */
function importing(svc,body,out){var chk=!isCats(svc);if(chk)watchCheck(out);return fetch(K+'/import?service='+encodeURIComponent(svc),{method:'POST',body:body}).then(function(r){return r.text()}).then(function(t){
 if(chk)endCheck();var o;try{o=JSON.parse(t)}catch(e){o={ok:false,text:t,brief:t,parts:[]}}
 say(o.brief);if(!o.parts.length){out(o.text);return o.ok}
 out(o.parts.map(function(p){return "<div class=hrow><div><b>"+esc(p.label)+"</b>"+(p.note?"<p class=sub>"+esc(p.note)+"</p>":'')+"</div><span>"+p.count+"</span></div>"
  +(p.names.length?"<ul class=names>"+p.names.map(function(n){return "<li>"+esc(n)+"</li>"}).join('')+"</ul>":'')}).join(''),true);return o.ok}).catch(function(){if(chk)endCheck();out('');lost();return false})}
// While the TV checks who has streamed live (an import, or the clean-up), it's asked each second how far it is; `to` shows it.
var chkT;function watchCheck(to){clearInterval(chkT);chkT=setInterval(function(){if(document.hidden)return;fetch(K+'/follows/checking',{cache:'no-store'}).then(function(r){return r.text()}).then(function(t){if(t&&chkT)to(t)}).catch(function(){})},1000)}
function endCheck(){clearInterval(chkT);chkT=0}
// A saved YouTube page is over 10 MB, more than the TV takes: only its links are sent, with the parts of the page they're in.
function slim(t){return t.indexOf('<ytd-app')<0?t:(t.match(/<\\/?ytd-(?:app|guide-section-renderer|expanded-shelf-contents-renderer|channel-renderer)\\b[^>]*>|<a\\b(?:[^<>"']|"[^"]*"|'[^']*')*>/g)||[]).join('\\n')}
/* A file chosen (or a text pasted) goes to the TV as `svc`; what it said stays under the button (out). */
// A file box in the page's own words: which file it has, or none.
function fileSaid(e){var n=e.files[0]?e.files[0].name:'{{j:No file chosen}}';e.previousSibling.textContent=n;e.title=n}
function noFile(id){var e=$(id);e.value='';fileSaid(e)}
document.querySelectorAll('.file input').forEach(function(e){e.onchange=function(){fileSaid(e)};fileSaid(e)});
function sendImport(svc,file,txt,out,none,done){
 function send(d){d=slim(d);if(tooBig(d))return;out('{{j:Importing…}}');importing(svc,d,out).then(function(ok){if(ok)done()})}
 if(file){var r=new FileReader();r.onload=function(){send(r.result)};r.readAsText(file)}else if(txt)send(txt);else say(none)}
function runImport(){sendImport($('impSvc').value,$('impFile').files[0],$('imp').value.trim(),impSaid,'{{j:Paste channels or choose a file first}}',function(){$('imp').value='';noFile('impFile')})}
function runCatImport(){sendImport('categories',$('catFile').files[0],'',catImpSaid,'{{j:Choose a saved page first}}',function(){noFile('catFile');loadF()})}
// twOn: a code is waiting, so the TV is asked whether it was entered; not while this page is hidden, and one question at a time.
var twT,twOn=false,twAsking=false;
function twShow(o){$('twbox').hidden=false;$('twcode').textContent=o.code;var lnk=o.link&&/^https?:\\/\\//i.test(o.link)?o.link:'https://www.twitch.tv/activate';$('twopen').href=lnk;$('twbtn').textContent='{{j:Get a new code}}';
 $('twmsg').textContent='{{j:Waiting for you to enter the code on Twitch…}}'}
function twStart(){say('{{j:Getting a code from Twitch…}}');fetch(K+'/twitch/start',{method:'POST'}).then(function(r){return r.json()}).then(function(o){
 if(o.error){say(o.error);return}twShow(o);twPoll()}).catch(lost)}
function twPoll(){clearTimeout(twT);twOn=true;if(document.hidden||twAsking)return;twAsking=true;
 fetch(K+'/twitch/state',{cache:'no-store'}).then(function(r){return r.json()}).then(function(o){twAsking=false;twOn=o.state=='waiting';
 if(o.state=='done'){$('twmsg').textContent='✓ '+o.message;say(o.message);setTimeout(function(){location.reload()},1500);return}
 if(o.state=='error'){$('twmsg').textContent=o.message+' ';say(o.message);return}
 if(twOn)twT=setTimeout(twPoll,2000)}).catch(function(){twAsking=false;twT=setTimeout(twPoll,5000)})}
document.addEventListener('visibilitychange',function(){if(twOn)twPoll()});
function copyCode(){var c=$('twcode').textContent;if(navigator.clipboard)navigator.clipboard.writeText(c).then(function(){say('{{j:Code copied}}')});else say(c)}
Object.keys(ADDS).forEach(addsS);
(function(o){if(o&&o.state=='waiting'&&$('twbox')){twShow(o);twPoll()}})({{TW_INITIAL}});
var offline=false,next=0,pollTimer,polling=false;
function schedulePoll(){
 clearTimeout(pollTimer);
 if(document.hidden)return;
 if(!offline){pollTimer=setTimeout(poll,5000);return}
 var left=Math.max(0,Math.ceil((next-Date.now())/1000));
 if(!left){poll();return}
 var label=fmt('{{j:Trying again in %d s}}',left);
 if($('offt').textContent!=label)$('offt').textContent=label;
 pollTimer=setTimeout(schedulePoll,1000)
}
function lost(){if(!offline){offline=true;document.body.classList.add('off');$('cs').textContent='{{j:Reconnecting…}}';next=Date.now()+5000;schedulePoll()}}
function poll(){
 clearTimeout(pollTimer);
 if(document.hidden||polling)return;
 polling=true;
 fetch(K+'/now',{cache:'no-store'}).then(function(r){if(!r.ok)throw 0;return r.json()}).then(function(o){
 if(document.hidden)return;
 // Back again: the page is made anew, but never over something typed or ticked and not sent yet.
 if(offline&&!unsaved()){location.reload();return}
 if(offline){offline=false;document.body.classList.remove('off');$('cs').textContent='{{j:Connected}}'}showNow(o)
 }).catch(function(){lost();next=Date.now()+5000}).then(function(){polling=false;schedulePoll()})
}
document.addEventListener('visibilitychange',poll);
// ◀ ▶ ▲ ▼ sit low in most fonts: move each so its middle is at the middle of the capitals, measured in this font.
var TRI=/[◀▶▲▼](?!\\uFE0F)/,triOff={};
(function(){var c=document.createElement('canvas').getContext('2d');if(!c||!c.measureText)return;c.font='100px '+getComputedStyle(document.body).fontFamily;
 function mid(t){var m=c.measureText(t);return m.actualBoundingBoxAscent==null?null:(m.actualBoundingBoxAscent-m.actualBoundingBoxDescent)/2}
 var h=mid('H');if(h!=null)'◀▶▲▼'.split('').forEach(function(t){triOff[t]=((mid(t)-h)/100).toFixed(3)+'em'})})();
function triFix(root){if(!triOff['▶']||!root)return;if(root.nodeType==3){if(root.parentNode)triNode(root);return}
 if(root.nodeType!=1||/^(SCRIPT|STYLE|TEXTAREA|INPUT)$/.test(root.tagName))return;
 var w=document.createTreeWalker(root,NodeFilter.SHOW_TEXT),n,all=[];while(n=w.nextNode())if(TRI.test(n.data))all.push(n);all.forEach(triNode)}
function triNode(n){var p=n.parentNode;if(!p||p.classList&&p.classList.contains('tri')||/^(SCRIPT|STYLE|TEXTAREA|OPTION)$/.test(p.tagName)||!TRI.test(n.data))return;
 if(p.textContent.trim().length==1)return; // a triangle by itself (a remote button) stays in the middle of its box
 var f=document.createDocumentFragment(),s=n.data,i=0,m,re=/[◀▶▲▼](?!\\uFE0F)/g;
 while(m=re.exec(s)){if(m.index>i)f.appendChild(document.createTextNode(s.slice(i,m.index)));var e=document.createElement('span');e.className='tri';e.style.top=triOff[m[0]];e.textContent=m[0];f.appendChild(e);i=m.index+1}
 if(i<s.length)f.appendChild(document.createTextNode(s.slice(i)));p.replaceChild(f,n)}
triFix(document.body);
if(window.MutationObserver)new MutationObserver(function(ms){ms.forEach(function(m){if(m.type=='characterData')triFix(m.target);else m.addedNodes.forEach(triFix)})}).observe(document.body,{childList:true,subtree:true,characterData:true});
keyState();poll();
</script></body></html>
""";

    static final String PAGE = LOOKS.concat(SCRIPT);

    /**
     * What the address opens while the website is turned off on the TV, or before its code was entered in this browser
     * (owner, 2026-12-29). It says nothing of this TV, and looks again by itself: turned on, the website opens.
     */
    static String closed(WebAccess.Door door) {
        java.util.Map<String, String> vars = new java.util.HashMap<>();
        vars.put("K", "/" + PhoneLink.KEY);
        vars.put("LANG", I18n.locale().toLanguageTag());
        vars.put("DIGITS", String.valueOf(WebAccess.DIGITS));
        vars.put("NOT_SAVED", NOT_SAVED);
        return WebWords.fill(DOOR_LOOKS + (door == WebAccess.Door.OFF ? OFF : LOCKED) + DOOR_SCRIPT, vars);
    }

    private static final String DOOR_LOOKS = """
<!DOCTYPE html><html lang={{LANG}}><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>
<meta name=theme-color content='#0e1012'><meta name=color-scheme content=dark><link rel=icon type='image/png' href='{{K}}/icon.png'><title>Sidestream</title><style>
*{box-sizing:border-box}html{background:#0e1012;color-scheme:dark}
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;padding:24px;text-align:center;font:17px/1.5 system-ui,-apple-system,'Segoe UI',Roboto,sans-serif;color:#f2f4f5}
main{max-width:460px}img{width:72px;height:72px;border-radius:18px}h1{font-size:24px;margin:18px 0 6px}p{color:#9aa3a8;margin:0 0 14px}b{color:#f2f4f5}
ol{display:inline-block;text-align:left;color:#9aa3a8;margin:4px 0 0;padding-left:22px}li{margin:8px 0}
input,button{display:block;width:100%;font:inherit;border-radius:10px;padding:12px 14px;margin-top:12px}
input{font-size:26px;letter-spacing:.2em;text-align:center;border:1px solid #262c31;background:#121518;color:#f2f4f5;outline:none}input:focus{border-color:#5ee37a}
button{border:0;background:#5ee37a;color:#06210d;font-weight:700;cursor:pointer}button:disabled{opacity:.6}#said{color:#f0b429;margin-top:12px;min-height:26px}
</style></head><body><main><img src='{{K}}/logo.png' alt=''>
""";

    private static final String OFF = """
<h1>{{h:The companion website is turned off}}</h1><p>{{h:Turn it on from the TV to use it.}}</p>
<ol><li>{{h:Open Sidestream on the TV}}</li><li>{{h:Open %s in the side menu|<b>[[Settings]]</b>}}</li><li>{{h:Choose %s|<b>[[Companion website]]</b>}}</li><li>{{h:Turn on %s|<b>[[Use the companion website]]</b>}}</li><li>{{h:Enter the code the TV shows when the website asks for it}}</li></ol>
<p style='margin-top:16px'>{{h:The companion website loads automatically once it's on.}}</p></main><script>var MINE=410;
""";

    private static final String LOCKED = """
<h1>{{h:Enter the code from the TV}}</h1><p>{{h:Open %s in the TV's side menu to see the code.|<b>[[Phone & computer]]</b>}}</p>
<form id=form autocomplete=off><input id=code inputmode=numeric {{NOT_SAVED}} maxlength={{DIGITS}} aria-label='{{h:Enter the code from the TV}}' autofocus><button id=go>{{h:Continue}}</button></form><p id=said role=status></p></main><script>var MINE=401;
var code=document.getElementById('code'),go=document.getElementById('go'),said=document.getElementById('said');
document.getElementById('form').onsubmit=function(e){e.preventDefault();var c=code.value.trim();if(!c||go.disabled)return;go.disabled=true;said.textContent='';
 fetch('{{K}}/unlock',{method:'POST',headers:{'X-Sidestream':'1'},body:c}).then(function(r){if(r.ok||r.status==410){code.value='';again();return}go.disabled=false;code.value='';code.focus();
  said.textContent=r.status==429?'{{j:Too many wrong codes. Wait a minute and try again.}}':"{{j:That code isn't right. Try again.}}"}).catch(function(){go.disabled=false;said.textContent="{{j:The TV isn't answering. This website reconnects automatically.}}"})};
""";

    /** Looks every few seconds whether the TV still says the same. A download's address leaves this page here once it's let through: on to the website then. */
    private static final String DOOR_SCRIPT = """
var timer=setInterval(look,5000);
function again(){clearInterval(timer);location.reload();setTimeout(function(){location.href='{{K}}'},3000)}
function look(){if(!document.hidden)fetch('{{K}}/status',{cache:'no-store',headers:{'X-Sidestream':'1'}}).then(function(r){if(r.status!=MINE&&(r.ok||r.status==401||r.status==410))again()}).catch(function(){})}
document.addEventListener('visibilitychange',look);
</script></body></html>
""";
}

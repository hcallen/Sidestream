package app.rewind;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BulletSpan;
import android.text.style.RelativeSizeSpan;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Checks GitHub for a newer Sidestream release and installs it: the APK is downloaded and handed to
 * Android's installer, which asks you to confirm. Settings and keys are kept, as with any update.
 */
final class Updater {
    private static final String REPO = "hcallen/Sidestream";
    static final String RELEASES = "https://api.github.com/repos/" + REPO + "/releases/latest";
    /** The project's page as people read it, linked in About & updates on the TV and on the phone & computer page. */
    static final String PROJECT = "github.com/" + REPO;
    private static final String ACTION = "app.rewind.INSTALL_RESULT";
    // Before Android 13 a runtime receiver can be reached by any app; only the installer's reply carries this secret.
    private static final String TOKEN = java.util.UUID.randomUUID().toString();
    private static final java.util.concurrent.ExecutorService BG = java.util.concurrent.Executors.newSingleThreadExecutor();

    /** Checks for an update on a dedicated background thread and offers it on the TV if newer. */
    static void checkAndOffer(Activity a) {
        Handler main = new Handler(Looper.getMainLooper());
        ProgressPill pill = ProgressPill.of(a);
        pill.begin("update", I18n.t("Checking for updates…"));
        BG.execute(() -> {
            try {
                Release r = check();
                checkedNow(); // today's automatic check isn't needed any more
                main.post(() -> {
                    pill.end("update");
                    Screens.tell(App.current()); // About & updates says what was found
                    if (r == null) Ui.notice(Provider.app, I18n.f("Sidestream %s is the latest version.", BuildConfig.VERSION_NAME));
                    else {
                        Activity on = a.isFinishing() || a.isDestroyed() ? App.current() : a; // the screen it was asked on may have closed, or been made anew
                        if (on != null && !on.isFinishing() && !on.isDestroyed()) offer(on, r, BG);
                        else Ui.notice(Provider.app, installed());
                    }
                });
            } catch (Exception e) {
                main.post(() -> {
                    pill.end("update");
                    Ui.notice(Provider.app, I18n.f("Couldn't check for updates: %s", e.getMessage()));
                });
            }
        });
    }

    /** The newer version the last check found; empty: none, null: not checked since Sidestream started. */
    static volatile String newest;

    /** Under Check for updates: the version here, and a newer one that was found. */
    static String installed() {
        String n = newest;
        return n == null || n.isEmpty() ? I18n.f("Version %s is installed", BuildConfig.VERSION_NAME) : I18n.f("Version %s is installed and %s is available", BuildConfig.VERSION_NAME, n);
    }

    /** Beside it: up to date, if a check said so today. */
    static String checked() {
        boolean today = !due(prefs().getLong("updateCheckedAt", 0), System.currentTimeMillis(), java.util.TimeZone.getDefault());
        return "".equals(newest) && today ? I18n.t("Up to date") + " ›" : "›";
    }

    /** A newer release, or null. */
    static final class Release {
        String version = "", notes = "", apkUrl = "";
        long size;
    }

    private Updater() {
    }

    private static SharedPreferences prefs() {
        return Provider.app.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static boolean autoCheck() {
        return prefs().getBoolean("updateCheck", true);
    }

    static void setAutoCheck(boolean on) {
        prefs().edit().putBoolean("updateCheck", on).apply();
    }

    /** Asks GitHub for the latest release; null when this is already the newest. */
    static Release check() throws IOException {
        Object raw;
        try {
            raw = Http.getJson(RELEASES);
        } catch (Http.HttpError e) {
            if (e.code == 404) throw new IOException(I18n.t("GitHub has no release to install right now"));
            throw e;
        }
        if (!(raw instanceof JSONObject)) throw new IOException(I18n.t("GitHub has no release to install right now"));
        Release r = releaseFrom((JSONObject) raw, BuildConfig.VERSION_NAME);
        newest = r == null ? "" : r.version;
        return r;
    }

    /**
     * The release GitHub describes, or null when it isn't newer than `current`. Its APK is the one named
     * Sidestream.apk; any other .apk (Rewind.apk is the same app under its first name) only when there's none.
     */
    static Release releaseFrom(JSONObject o, String current) throws IOException {
        String tag = J.str(o, "tag_name").replaceFirst("^[vV]", "");
        if (tag.isEmpty() || compare(tag, current) <= 0) return null;
        Release r = new Release();
        r.version = tag;
        r.notes = J.str(o, "body");
        JSONArray assets = o.optJSONArray("assets");
        JSONObject pick = null;
        for (int i = 0; assets != null && i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            String name = a == null ? "" : J.str(a, "name").toLowerCase(java.util.Locale.ROOT);
            if (J.str(a == null ? new JSONObject() : a, "browser_download_url").isEmpty()) continue;
            if (name.equals("sidestream.apk")) {
                pick = a;
                break;
            }
            if (pick == null && name.endsWith(".apk")) pick = a;
        }
        if (pick == null) throw new IOException(I18n.f("Sidestream %s is out but can't be installed yet", tag));
        r.apkUrl = J.str(pick, "browser_download_url");
        r.size = pick.optLong("size");
        return r;
    }

    /** "0.10" > "0.9": compares numbers part by part. */
    static int compare(String a, String b) {
        String[] x = a.split("[.\\-]"), y = b.split("[.\\-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    private static int num(String s) {
        try {
            return Integer.parseInt(s.replaceAll("\\D", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void checkedNow() {
        prefs().edit().putLong("updateCheckedAt", System.currentTimeMillis()).apply();
    }

    /** Whether the last check was on another date than today's: one check a date, however often Sidestream opens. */
    static boolean due(long checkedAt, long now, java.util.TimeZone tz) {
        return !Stats.Days.key(checkedAt, tz).equals(Stats.Days.key(now, tz));
    }

    /** Once a day, on start: a quiet check that offers the update when there is one. */
    static void checkDaily(Activity a, java.util.concurrent.ExecutorService io) {
        if (!autoCheck()) return;
        if (!due(prefs().getLong("updateCheckedAt", 0), System.currentTimeMillis(), java.util.TimeZone.getDefault())) return;
        checkedNow(); // before asking: opening again while GitHub is slow, or after it failed, doesn't ask twice
        io.execute(() -> {
            try {
                Release r = check();
                new Handler(Looper.getMainLooper()).post(() -> {
                    Activity front = App.current();
                    if (front instanceof SettingsActivity) Screens.tell(front); // About & updates says what was found; no other screen shows it
                    if (r != null && !a.isFinishing() && !a.isDestroyed()) offer(a, r, io);
                });
            } catch (Exception ignored) { // tomorrow again
            }
        });
    }

    /** "Sidestream X is available": install now or later. */
    static void offer(Activity a, Release r, java.util.concurrent.ExecutorService io) {
        CharSequence notes = readable(a, r.notes);
        Sheet s = Sheet.show(a, I18n.f("Sidestream %s is available", r.version), rows -> {
            rows.add(new Sheet.Row("⬇  Install now", I18n.sentences(I18n.f("You have %s", BuildConfig.VERSION_NAME) + (r.size > 0 ? " · " + (r.size / 1024) + " KB" : ""), I18n.t("your follows, settings, and keys stay")), () -> install(a, r, io), false));
            rows.add(new Sheet.Row("✕  Not now", null, () -> {
            }, false));
        });
        if (notes.length() > 0) s.note("What's new", notes).noteRolls(); // too long for the panel: they move up by themselves
    }

    /** GitHub's release notes as text for the TV: bold and bullets shown, without the title and how to install. */
    private static CharSequence readable(Context c, String md) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        boolean first = true;
        for (String raw : md.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.matches("(?i)(#+\\s*|\\*\\*)?install\\b.*")) break;
            boolean heading = line.startsWith("#") || line.matches("\\*\\*[^*]+\\*\\*:?");
            if (first && heading) { // "New in 0.9.8": the panel says so already
                first = false;
                continue;
            }
            first = false;
            boolean bullet = line.matches("[-*+]\\s+.*");
            line = line.replaceFirst(bullet ? "^[-*+]\\s+" : "^#+\\s*", "")
                    .replaceAll("\\[([^\\]]+)\\]\\([^)]+\\)", "$1").replace("`", "")
                    .replaceAll("(?<!\\*)\\*([^*]+)\\*(?!\\*)", "$1");
            if (line.isEmpty()) continue;
            if (out.length() > 0) { // a small gap between points
                out.append("\n");
                int gap = out.length();
                out.append("\n");
                out.setSpan(new RelativeSizeSpan(0.45f), gap, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            int start = out.length();
            out.append(Ui.bold(line, heading));
            if (bullet) out.setSpan(new BulletSpan(Ui.dp(c, 9), Ui.MUTED), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
    }

    /** Downloads the APK and asks Android to install it. */
    static void install(Activity a, Release r, java.util.concurrent.ExecutorService io) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            Ui.notice(a, I18n.t("Allow Sidestream to install apps, then choose Install now again."));
            try {
                a.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
            } catch (Exception e) {
                Ui.notice(a, I18n.t("Turn on \"Install unknown apps\" for Sidestream in the TV's settings."));
            }
            return;
        }
        ProgressPill pill = ProgressPill.of(a);
        pill.begin("download", I18n.f("Downloading Sidestream %s…", r.version));
        Context app = a.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        BG.execute(() -> {
            PackageInstaller pi = app.getPackageManager().getPackageInstaller();
            int id = -1;
            boolean committed = false;
            HttpURLConnection c = null;
            try {
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(app.getPackageName());
                id = pi.createSession(params);
                try (PackageInstaller.Session session = pi.openSession(id)) {
                    c = (HttpURLConnection) new URL(r.apkUrl).openConnection();
                    c.setUseCaches(false);
                    c.setRequestProperty("User-Agent", Http.UA);
                    c.setConnectTimeout(15_000);
                    c.setReadTimeout(30_000);
                    c.setInstanceFollowRedirects(true);
                    if (c.getResponseCode() != 200) throw new IOException(I18n.f("the download failed (HTTP %d)", c.getResponseCode()));
                    long len = c.getContentLengthLong();
                    try (InputStream in = c.getInputStream(); OutputStream out = session.openWrite("sidestream.apk", 0, len > 0 ? len : -1)) {
                        byte[] buf = new byte[64 * 1024];
                        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                        session.fsync(out);
                    }
                    listen(app);
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                    PendingIntent done = PendingIntent.getBroadcast(app, id, new Intent(ACTION).setPackage(app.getPackageName()).putExtra("token", TOKEN), flags);
                    ReopenAfterUpdate.updating(app.getFilesDir()); // the installer's screen takes Sidestream off screen: it reopens anyway
                    session.commit(done.getIntentSender());
                    committed = true;
                    main.post(() -> pill.end("download")); // the installer takes over from here
                }
            } catch (Exception e) {
                if (id >= 0 && !committed) {
                    ReopenAfterUpdate.notUpdating(app.getFilesDir()); // or an update put on another way would open Sidestream
                    try { pi.abandonSession(id); } catch (Exception ignored) {}
                }
                main.post(() -> {
                    pill.end("download");
                    Ui.notice(app, I18n.f("Couldn't install the update: %s", e.getMessage()));
                });
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    private static boolean listening;

    /** The installer reports back here: it needs you to confirm, or it failed. */
    private static synchronized void listen(Context app) {
        if (listening) return;
        listening = true;
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (!TOKEN.equals(i.getStringExtra("token"))) return;
                int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        c.startActivity(confirm);
                    }
                } else if (status != PackageInstaller.STATUS_SUCCESS) {
                    ReopenAfterUpdate.notUpdating(c.getFilesDir()); // cancelled or failed
                    String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                    Ui.notice(c, msg == null ? I18n.t("The update wasn't installed.") : I18n.f("The update wasn't installed: %s", msg));
                }
            }
        };
        IntentFilter f = new IntentFilter(ACTION);
        androidx.core.content.ContextCompat.registerReceiver(app, r, f, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
    }
}

package app.rewind;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;

import static app.rewind.PhoneGuard.send;

import io.nayuki.qrcodegen.QrCode;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.ExecutorService;

/**
 * Sidestream's phone page: a small page on the home network, opened by scanning the QR code on the TV.
 * From it you can type into the TV, open a link, search, enter your API keys, and back up or
 * restore Sidestream. It runs only while Sidestream is on screen.
 */
final class PhoneLink {
    private static final Handler main = App.MAIN;
    /** The page's path name (/sidestream). */
    static final String KEY = "sidestream";
    /** The page's first path name, still answered: saved bookmarks use it, and it's the one other TVs not updated yet know. */
    static final String FIRST_KEY = "rewind";
    /** The page takes the first free port of these ten. */
    static final int FIRST_PORT = 13390, LAST_PORT = 13399;
    private static ServerSocket server;
    private static volatile boolean running;
    private static String url;
    private PhoneLink() {
    }

    /** The address to open on a phone, or null when there's no network. */
    static synchronized String url() {
        if (!up()) startGlobal();
        else readdress();
        return url;
    }

    private static boolean up() {
        return running && server != null && !server.isClosed();
    }

    /** The page's address again from the TV's own: it may have changed (a new one from the router) while the page stayed up. */
    private static void readdress() {
        String ip = localIp();
        if (ip != null) url = "http://" + ip + ":" + server.getLocalPort() + "/" + KEY;
    }

    /**
     * Starts the page's server, or checks it's still up (safe to call often: it runs every 10 s on the main thread,
     * so the TV's addresses are only looked through when it starts; the screens that show the address ask for it fresh).
     * That check also lets go of phones that stopped taking their answer (gone part-way through a download, say).
     */
    static synchronized void startGlobal() {
        CALLERS.closeStuck(WRITE_TIMEOUT_MS);
        if (up()) return;
        stopGlobal(); // stopped by itself (e.g. the Wi-Fi dropped): start again
        String ip = localIp();
        if (ip == null) return;
        try {
            server = PhoneGuard.firstFree(FIRST_PORT, LAST_PORT, ServerSocket::new);
            if (server == null) server = new ServerSocket(0);
            running = true;
            WebTwitch.resume(); // a Twitch sign-in started from the page before Sidestream restarted
            url = "http://" + ip + ":" + server.getLocalPort() + "/" + KEY;
            Thread t = new Thread(PhoneLink::serve, "phone-link");
            t.setDaemon(true);
            t.start();
        } catch (Exception e) {
            stopGlobal();
        }
    }

    // Kept up while Sidestream is on screen by App's own check every 10 s (one check, not two).

    static synchronized void stopGlobal() {
        running = false;
        url = null;
        try {
            if (server != null) server.close();
        } catch (Exception ignored) {
        }
        server = null;
        CALLERS.closeAll(); // or one that never reads its answer would keep its thread for good
    }

    private static void serve() {
        ServerSocket s = server;
        // A failed accept that keeps failing (no file handles left, say) waits up to 2 s between tries rather than spinning.
        if (s != null) PhoneGuard.accept(s, () -> running, c -> {
            if (!PhoneGuard.fromHome(c.getInetAddress(), c.getLocalAddress())) { // the page is for the TV's own network only
                c.close();
                return;
            }
            CALLERS.add(c);
            try {
                POOL.execute(() -> {
                    // Throwable: a request must never close Sidestream (a stack overflow or a body too big for memory included).
                    try (Socket cc = c) {
                        cc.setSoTimeout(READ_TIMEOUT_MS);
                        String from = PhoneGuard.unmapped(cc.getInetAddress()).getHostAddress();
                        PhoneGuard.serve(cc.getInputStream(), CALLERS.out(cc), CLOCK, PhoneLink::localIp, WebAccess.get(), WebPage::closed,
                                (method, path, query, text, out) -> answer(from, method, path, query, text, out));
                    } catch (Throwable ignored) {
                    } finally {
                        CALLERS.done(c);
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException busy) {
                CALLERS.done(c);
                c.close(); // every worker taken and the queue full
            }
        }, new Workers.Backoff(50, 2000));
        synchronized (PhoneLink.class) {
            if (server == s) stopGlobal();
        }
        // Still on screen (the network dropped, say): start again shortly.
        main.postDelayed(() -> {
            if (App.visible()) startGlobal();
        }, 3000);
    }

    // ---------------- requests ----------------

    static final int MAX_BODY_BYTES = 8 << 20;
    /** No single read waits longer than this ({@link PhoneGuard#serve} has the times for a whole request), and no write longer than the second. */
    private static final int READ_TIMEOUT_MS = 15_000, WRITE_TIMEOUT_MS = 60_000;
    private static final java.util.function.LongSupplier CLOCK = android.os.SystemClock::elapsedRealtime;
    /** Everyone being answered or in line: let go when the page stops, or when they stop taking their answer. */
    private static final PhoneGuard.Callers CALLERS = new PhoneGuard.Callers(CLOCK);

    /** What changes the settings or follows directly: one at a time. */
    private static final java.util.List<String> ONE_AT_A_TIME = java.util.Arrays.asList("/follows/edit", "/keys", "/restore", "/settings", "/twitch/signout", "/twitch/player-signout");

    /** @param from the address the request really came from */
    private static void answer(String from, String method, String path, String query, String text, OutputStream out) throws Exception {
        boolean serializeEdit = method.equals("POST") && ONE_AT_A_TIME.contains(PhoneGuard.route(path));
        try {
            if (serializeEdit) {
                synchronized (EDITS) { // serialize direct config/follow mutations without blocking remote keys or slow imports
                    respond(from, method, path, query, text, out);
                }
            } else respond(from, method, path, query, text, out);
        } catch (Exception e) {
            if (!PhoneGuard.badRequest(e)) throw e;
            send(out, "400 Bad Request", "text/plain", "Bad request");
        }
    }

    private static final Object EDITS = new Object();

    static void onMain(Runnable r) {
        main.post(r);
    }

    /** Runs it on the main thread and waits for it, for at most {@code seconds}: a request's answer needs what it does. */
    static void onMainWait(Runnable r, int seconds) {
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        main.post(() -> {
            try {
                r.run();
            } finally {
                done.countDown();
            }
        });
        try {
            done.await(seconds, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
    /** Twelve requests at once and a short queue; more than that are turned away rather than piling up. Gone after 30 s idle. */
    private static final ExecutorService POOL = PhoneGuard.pool(12, 24, 30, "phone-page");

    private static void respond(String from, String method, String path, String query, String text, OutputStream out) throws Exception {
        String base = "/" + KEY;
        if (path.equals("/")) {
            out.write(("HTTP/1.1 302 Found\r\nLocation: " + base + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            return;
        }
        String route = PhoneGuard.route(path); // one of this website's: PhoneGuard turns away the rest
        boolean post = method.equals("POST");
        switch (route) {
            case "":
            case "/":
                send(out, "200 OK", "text/html; charset=utf-8", WebPage.html(KEY));
                return;
            case "/status":
                send(out, "200 OK", "text/plain; charset=utf-8", ""); // the page asks only whether the TV still answers
                return;
            case "/hello":
                send(out, "200 OK", "application/json; charset=utf-8", TvSync.hello().toString());
                return;
            case "/peers": // POST only, as whatever makes the TV work: a picture on another site can only ask with GET
                if (!post) break;
                send(out, "200 OK", "application/json; charset=utf-8", TvSync.discoverJson(query.contains("force=1")).toString());
                return;
            case "/now": {
                JSONObject o = NowOnTv.json(again -> onMainWait(again, 1));
                o.put("sleep", I18n.t(SleepTimer.label()));
                o.put("lang", I18n.locale().toLanguageTag()); // the page is made again when it changes
                o.put("twitchPlayer", TwitchPlayerLogin.signedIn());
                o.put("twitchLoginOpen", App.current() instanceof TwitchPlayerLogin);
                send(out, "200 OK", "application/json; charset=utf-8", o.toString());
                return;
            }
            case "/keys":
                if (post) {
                    for (String pair : text.split("&")) {
                        String[] kv = pair.split("=", 2);
                        if (kv.length < 2) continue;
                        String k = URLDecoder.decode(kv[0], "UTF-8"), v = URLDecoder.decode(kv[1], "UTF-8").trim();
                        for (String known : Keys.ALL) if (known.equals(k) && !v.isEmpty()) Keys.set(k, v.equals("-") ? "" : v);
                    }
                    main.post(() -> {
                        toast("Keys saved");
                        Activity a = App.current();
                        if (a instanceof SettingsActivity) a.recreate();
                    });
                }
                JSONObject o = new JSONObject();
                boolean show = query.contains("show=1");
                for (String k : Keys.ALL) {
                    String v = Keys.get(k);
                    // The values only when you press the eye button, and only ones typed in on this TV:
                    // keys built into the app and the client secret (which the page never shows) stay on the TV.
                    if (show) o.put(k, Keys.entered(k) && !k.equals(Keys.TWITCH_CLIENT_SECRET) ? v : "");
                    else o.put(k, v.isEmpty() ? "" : (Keys.entered(k) ? "entered" : "built in"));
                }
                send(out, "200 OK", "application/json", o.toString());
                return;
            case "/stats":
                send(out, "200 OK", "text/html; charset=utf-8", Stats.pageHtml());
                return;
            case "/chatstats.json": { // every saved stream's chat stats, as a file to keep or analyse
                java.io.Writer writer = file(out, "application/json; charset=utf-8", "sidestream-chat-stats.json");
                ChatStatsHistory.export(writer);
                writer.flush();
                return;
            }
            case "/history": {
                String err = post ? WebHistory.apply(text) : null;
                if (err != null) {
                    send(out, "400 Bad Request", "text/plain; charset=utf-8", err);
                    return;
                }
                send(out, "200 OK", "text/html; charset=utf-8", WebHistory.pageHtml());
                return;
            }
            case "/diagnostics": {
                java.util.Map<String, String> about = new java.util.HashMap<>();
                send(out, "200 OK", "text/html; charset=utf-8", WebPage.rows(Diagnostics.rows(about), about));
                return;
            }
            case "/diagnostics.txt": { // all of that page, as a file to keep or add to a problem report
                java.io.Writer writer = file(out, "text/plain; charset=utf-8", "sidestream-diagnostics.txt");
                Crashes.export(Provider.app, writer);
                writer.flush();
                return;
            }
            case "/licenses.txt":
                send(out, "200 OK", "text/plain; charset=utf-8", Licenses.all(Provider.app));
                return;
            case "/tv":
                send(out, "200 OK", "text/html; charset=utf-8", "<pre tabindex=0 translate=no style='margin:0'>" + J.escHtml(TvSpecs.text(TvSpecs.system(Provider.app)).trim()) + "</pre>");
                return;
            case "/sessions":
                if (post) {
                    SessionLog.clear();
                    WebHistory.told();
                }
                send(out, "200 OK", "text/html; charset=utf-8", SessionLog.pageHtml());
                return;
            case "/crashes":
                if (post) {
                    Crashes.clear();
                    WebHistory.told();
                }
                send(out, "200 OK", "text/html; charset=utf-8", Crashes.pageHtml());
                return;
            case "/settings": {
                String err = post ? WebSettings.apply(text) : null;
                if (err != null) {
                    send(out, "400 Bad Request", "text/plain; charset=utf-8", err);
                    return;
                }
                send(out, "200 OK", "application/json; charset=utf-8", WebSettings.json().toString());
                return;
            }
            case "/icon.png": {
                sendPng(out, WebPage.icon());
                return;
            }
            case "/logo.png": {
                sendPng(out, WebPage.logo());
                return;
            }
            case "/follows":
                send(out, "200 OK", "application/json; charset=utf-8", WebFollows.list().toString());
                return;
            case "/follows/edit":
                if (!post) break;
                send(out, "200 OK", "text/plain; charset=utf-8", WebFollows.edit(text));
                return;
            case "/follows/inactive":
                if (!post) break;
                send(out, "200 OK", "application/json; charset=utf-8", WebFollows.inactive().toString());
                return;
            case "/follows/checking": // how far an import's or a clean-up's check of who has streamed live is
                send(out, "200 OK", "text/plain; charset=utf-8", Inactive.doing());
                return;
            case "/twitch/state":
                send(out, "200 OK", "application/json", WebTwitch.state().toString());
                return;
            case "/twitch/start":
                if (!post) break;
                send(out, "200 OK", "application/json", WebTwitch.start().toString());
                return;
            case "/backup": {
                sendBackup(out, Backup.export(query.contains("keys=1")).toString());
                return;
            }
            default:
        }
        if (!post && route.startsWith("/favicon/")) {
            Service svc = Service.tryOf(route.substring(9).toUpperCase(java.util.Locale.ROOT));
            byte[] png = svc == null ? null : ServiceIcons.pngBytes(svc);
            if (png == null || png.length == 0) send(out, "404 Not Found", "text/plain", "Not found");
            else sendPng(out, png);
            return;
        }
        if (!post) {
            send(out, "404 Not Found", "text/plain", "Not found");
            return;
        }
        if (route.equals("/unlock")) {
            WebAccess.get().unlock(text, out);
            return;
        }
        if (route.equals("/sync-request")) { // another TV asks for this one's setup: sent only once allowed here
            Outcome asked = TvSync.handleRequest(text, from);
            if (asked.ok) sendBackup(out, asked.text);
            else send(out, "403 Forbidden", "text/plain; charset=utf-8", asked.text);
            return;
        }
        String reply = "ok";
        String status = "200 OK"; // the page goes by it, not by the words (they're in the TV's language)
        switch (route) {
            case "/type":
                main.post(() -> type("text", text));
                break;
            case "/next":
                main.post(() -> type("next", ""));
                break;
            case "/enter":
                main.post(() -> type("enter", ""));
                break;
            case "/key":
                main.post(() -> press(text.trim()));
                break;
            case "/link":
                main.post(() -> Links.open(text.trim()));
                break;
            case "/watchlater":
                reply = Links.saveWatchLater(text.trim());
                break;
            case "/sleep": {
                String[] lbl = {""};
                onMainWait(() -> {
                    SleepTimer.next();
                    lbl[0] = SleepTimer.label();
                    toast(I18n.f("Sleep timer: %s", I18n.t(lbl[0])));
                }, 2);
                reply = I18n.f("Sleep timer: %s", I18n.t(lbl[0]));
                break;
            }
            case "/search":
                main.post(() -> SearchActivity.open(Provider.app, text.trim()));
                break;
            case "/import": {
                String svc = "";
                for (String part : query.split("&")) {
                    if (part.startsWith("service=")) svc = URLDecoder.decode(part.substring(8), "UTF-8");
                }
                final String source = svc;
                Service addedTo = Categories.sourced(svc) ? Categories.service(svc) : Service.tryOf(svc.toUpperCase(java.util.Locale.ROOT));
                if (addedTo != null) new Store(Provider.app).setAddService(addedTo); // picked again next time, here and on the TV
                Outcome imported = Importer.run(text, svc);
                reply = imported.json(); // the page lays the summary out; the TV says it in a sentence
                final String toastMsg = imported.text;
                main.post(() -> {
                    toast(toastMsg);
                    Activity a = App.current();
                    // Categories: the screen in front shows what's saved now. Channels: Home starts over, to check who's live.
                    if (Categories.sourced(source)) Screens.tell(a);
                    else if (a instanceof MainActivity) a.recreate();
                });
                break;
            }
            case "/twitch/signout":
                WebTwitch.cancel();
                ((TwitchProvider) Provider.of(Service.TWITCH)).signOut();
                TwitchPlayerLogin.signOut();
                reply = WebWords.t("Signed out of Twitch");
                main.post(() -> {
                    Activity a = App.current();
                    if (a instanceof SettingsActivity) a.recreate();
                    else if (a instanceof MultiView) ((MultiView) a).updateEndChecks(); // no raid can be heard of any more
                });
                break;
            case "/twitch/player-login":
                main.post(() -> TwitchPlayerLogin.open(Provider.app));
                reply = WebWords.t("Opened the Twitch player sign-in on the TV. You can type into it from Remote & keyboard here.");
                break;
            case "/twitch/player-signout":
                TwitchPlayerLogin.signOut();
                reply = WebWords.t("Signed out of the Twitch player");
                main.post(() -> {
                    Activity a = App.current();
                    if (a instanceof SettingsActivity) a.recreate();
                });
                break;
            case "/update":
                main.post(() -> {
                    Activity a = App.current();
                    if (a == null || a.isFinishing()) return;
                    Updater.checkAndOffer(a);
                });
                reply = WebWords.t("Checking for updates on the TV. If there's one, the TV asks to install it.");
                break;
            case "/restore":
                try {
                    int n = Backup.restore(PhoneGuard.json(text));
                    reply = WebWords.f("Restored %d items. Sidestream will reload.", n);
                    main.post(() -> {
                        toast("Restored from a backup");
                        Activity a = App.current();
                        if (a != null) a.recreate();
                    });
                } catch (Backup.NotSaved full) {
                    reply = full.getMessage();
                    status = "500 Internal Server Error"; // the page keeps the chosen file
                } catch (Exception e) {
                    reply = WebWords.t("That file isn't a Sidestream backup.");
                }
                break;
            case "/sync-offer":
                reply = TvSync.handleOffer(text, from);
                break;
            case "/sync":
                try {
                    JSONObject o = PhoneGuard.json(text);
                    String dir = o.optString("dir");
                    String ip = o.optString("ip");
                    int port = o.optInt("port", FIRST_PORT);
                    boolean withKeys = o.optBoolean("keys", false);
                    if ("push".equals(dir)) {
                        reply = TvSync.pushTo(ip, port, withKeys);
                    } else if ("pull".equals(dir)) {
                        Outcome copied = TvSync.pullFrom(ip, port, withKeys);
                        reply = copied.text;
                        if (!copied.ok) status = "502 Bad Gateway"; // the other TV couldn't be copied
                        else {
                            main.post(() -> {
                                toast(I18n.f("Synced from %s", ip));
                                Activity a = App.current();
                                if (a != null) a.recreate();
                            });
                        }
                    } else {
                        reply = "Unknown sync direction.";
                    }
                } catch (Exception e) {
                    reply = WebWords.f("Sync failed: %s", e.getMessage());
                    status = "500 Internal Server Error";
                }
                break;
            default:
                reply = "Not found";
        }
        send(out, status, "text/plain; charset=utf-8", reply);
    }

    /** Begins a file for the browser to save; its text goes to what this returns. */
    private static java.io.Writer file(OutputStream out, String type, String name) throws java.io.IOException {
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: " + type + "\r\nContent-Disposition: attachment; filename=\"" + name + "\""
                + "\r\nCache-Control: no-store\r\n" + PhoneGuard.HEADERS + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        return new java.io.BufferedWriter(new java.io.OutputStreamWriter(out, StandardCharsets.UTF_8));
    }

    /** A setup as a file, sent as it's encoded: never a second copy as bytes. */
    private static void sendBackup(OutputStream out, String b) throws java.io.IOException {
        long size = PhoneGuard.utf8Length(b);
        if (size > MAX_BODY_BYTES) {
            send(out, "413 Payload Too Large", "text/plain", "Backup exceeds 8 MiB");
            return;
        }
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Disposition: attachment; filename=\"sidestream-backup.json\"\r\n"
                + "Content-Length: " + size + "\r\nCache-Control: no-store\r\n" + PhoneGuard.HEADERS + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        PhoneGuard.writeUtf8(b, out);
        out.flush();
    }

    private static void sendPng(OutputStream out, byte[] png) throws Exception {
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: " + png.length
                + "\r\nCache-Control: max-age=86400\r\n" + PhoneGuard.HEADERS + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(png);
        out.flush();
    }

    /** A remote button from the page, pressed in the Sidestream screen that's showing. */
    private static void press(String name) {
        int code;
        switch (name) {
            case "up": code = android.view.KeyEvent.KEYCODE_DPAD_UP; break;
            case "down": code = android.view.KeyEvent.KEYCODE_DPAD_DOWN; break;
            case "left": code = android.view.KeyEvent.KEYCODE_DPAD_LEFT; break;
            case "right": code = android.view.KeyEvent.KEYCODE_DPAD_RIGHT; break;
            case "ok": code = android.view.KeyEvent.KEYCODE_DPAD_CENTER; break;
            case "back": code = android.view.KeyEvent.KEYCODE_BACK; break;
            case "play": code = android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE; break;
            case "menu": code = android.view.KeyEvent.KEYCODE_MENU; break;
            default: return;
        }
        Activity a = App.current();
        if (a == null) {
            toast("Open Sidestream on the TV to use the remote");
            return;
        }
        long t = android.os.SystemClock.uptimeMillis();
        View list = Sheet.openDropdown(a); // open under a pill, in its own window: the keys are for it
        View to = list != null ? list : a.getWindow().getDecorView();
        android.view.inputmethod.InputMethodManager keys =
                (android.view.inputmethod.InputMethodManager) a.getSystemService(Activity.INPUT_METHOD_SERVICE);
        // As a key from the remote reaches the window, so Android moves the highlight too (a screen handed one doesn't).
        for (int action : new int[]{android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP})
            keys.dispatchKeyEventFromInputMethod(to, new android.view.KeyEvent(t, action == android.view.KeyEvent.ACTION_DOWN ? t : t + 40, action, code, 0));
    }

    /** A short message on the TV (translated here, kept brief), from any thread. */
    static void toast(String s) {
        Ui.notice(Provider.app, J.brief(I18n.t(s)));
    }

    /** Typing from the phone: into the focused box, Twitch login WebView, or a search. */
    private static void type(String what, String text) {
        Activity a = App.current();
        if (a instanceof TwitchPlayerLogin) {
            ((TwitchPlayerLogin) a).typeFromPhone(what, text);
            return;
        }
        View f = a == null ? null : a.getCurrentFocus();
        if (!(f instanceof EditText)) {
            Sheet s = a == null ? null : Sheet.current(a);
            if (s != null && s.searchBox() != null) f = s.searchBox();
        }
        if (f instanceof EditText) {
            EditText e = (EditText) f;
            if (what.equals("text")) {
                e.setText(text);
                e.setSelection(e.length());
            } else if (what.equals("enter")) {
                int action = e.getImeOptions() & EditorInfo.IME_MASK_ACTION;
                e.onEditorAction(action == EditorInfo.IME_ACTION_UNSPECIFIED || action == EditorInfo.IME_ACTION_NONE ? EditorInfo.IME_ACTION_DONE : action);
            } else {
                View next = e.focusSearch(View.FOCUS_DOWN);
                if (next != null) next.requestFocus();
            }
            return;
        }
        if (what.equals("text") && !text.trim().isEmpty()) SearchActivity.open(a != null ? a : Provider.app, text.trim());
    }

    /** The TV's name as set in its own settings (e.g. "Living room Fire TV"), else its model. */
    static String deviceName() {
        android.content.ContentResolver r = Provider.app.getContentResolver();
        String n = null;
        try {
            n = android.provider.Settings.Global.getString(r, "device_name");
            if (n == null || n.trim().isEmpty()) n = android.provider.Settings.Secure.getString(r, "bluetooth_name");
        } catch (Exception ignored) {
        }
        if (n == null || n.trim().isEmpty()) n = android.os.Build.MODEL;
        return n.trim();
    }






    // ---------------- helpers ----------------

    /** The TV's address on the home network (Wi-Fi or Ethernet). */
    /** This page's port, e.g. 13390. */
    static synchronized int port() {
        return server != null && !server.isClosed() ? server.getLocalPort() : FIRST_PORT;
    }

    /** This page's address, e.g. http://192.168.1.20:13390/sidestream; "" while it isn't up or turned off in Settings. Doesn't start it. */
    static synchronized String address() {
        if (!WebAccess.get().siteOn()) return "";
        if (up()) readdress();
        return url == null ? "" : url;
    }

    static String localIp() {
        try {
            String fallback = null;
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual() || PhoneGuard.vpn(ni.getName())) continue; // over a VPN nothing is answered
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    if (a.isSiteLocalAddress()) return a.getHostAddress();
                    if (fallback == null) fallback = a.getHostAddress();
                }
            }
            return fallback;
        } catch (Exception e) {
            return null;
        }
    }

    /** A QR code picture for text, about `px` pixels square, dark modules on white. */
    static Bitmap qr(String text, int px) {
        QrCode q = QrCode.encodeText(text, QrCode.Ecc.MEDIUM);
        int border = 2, n = q.size + border * 2;
        int scale = Math.max(1, px / n);
        int size = n * scale;
        int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                pixels[y * size + x] = q.getModule(x / scale - border, y / scale - border) ? Color.BLACK : Color.WHITE;
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }
}

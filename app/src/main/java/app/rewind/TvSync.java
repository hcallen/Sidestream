package app.rewind;

import android.app.Activity;
import android.os.Handler;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Finds other TVs running Sidestream on the same home network and transfers follows, groups,
 * watch history, settings, line-ups, stats and (optionally) API keys directly TV-to-TV — always
 * requiring explicit user confirmation before replacing any TV's setup.
 */
final class TvSync {
    static final int CONFIRM_SECONDS = 45, RESTORE_SECONDS = 15;
    static final int OFFER_TIMEOUT_MS = (CONFIRM_SECONDS + RESTORE_SECONDS + 10) * 1000;
    private static final int DEFAULT_PORT = PhoneLink.FIRST_PORT;

    static final class Peer {
        String device = "", model = "", ip = "", version = "";
        int port = DEFAULT_PORT, follows, groups, lineups;

        JSONObject toJson() throws Exception {
            return new JSONObject()
                    .put("device", device)
                    .put("model", model)
                    .put("ip", ip)
                    .put("port", port)
                    .put("version", version)
                    .put("follows", follows)
                    .put("groups", groups)
                    .put("lineups", lineups);
        }
    }

    private TvSync() {
    }

    /** "Amazon AFTMM": the maker, then the model, without saying the maker twice when the model starts with it. */
    static String model(String maker, String model) {
        return model.toLowerCase(Locale.ROOT).startsWith(maker.toLowerCase(Locale.ROOT)) ? model : maker + " " + model;
    }

    /** Identity JSON served at GET /hello so other TVs on the LAN can recognize this TV. */
    static JSONObject hello() throws Exception {
        Store s = new Store(Provider.app);
        return new JSONObject()
                .put("app", Backup.APP)
                .put("version", BuildConfig.VERSION_NAME)
                .put("device", PhoneLink.deviceName())
                .put("model", model(android.os.Build.MANUFACTURER, android.os.Build.MODEL))
                .put("ip", J.first(PhoneLink.localIp(), ""))
                .put("port", PhoneLink.port())
                .put("follows", s.followed().size())
                .put("groups", s.groups().size())
                .put("lineups", s.lineups().size());
    }

    /** Scans the TV's local /24 subnet for other TVs running Sidestream on ports 13390 to 13399 (~1.5 s). */
    private static List<Peer> lastScan;
    private static long lastScanAt;
    private static String lastScanSelf = "";

    static List<Peer> discover() {
        return discover(false);
    }

    /** One network scan at a time, reused for 10 s unless forced: each scan opens up to 64 connections at once. */
    static synchronized List<Peer> discover(boolean force) {
        String self = J.first(PhoneLink.localIp(), "");
        if (!force && lastScan != null && self.equals(lastScanSelf) && System.currentTimeMillis() - lastScanAt < 10_000) {
            return new ArrayList<>(lastScan);
        }
        lastScan = scan();
        lastScanSelf = self;
        lastScanAt = System.currentTimeMillis();
        return new ArrayList<>(lastScan);
    }

    private static List<Peer> scan() {
        List<Peer> out = new ArrayList<>();
        String self = PhoneLink.localIp();
        if (self == null || !self.matches("\\d+\\.\\d+\\.\\d+\\.\\d+")) return out;
        String prefix = self.substring(0, self.lastIndexOf('.') + 1);
        java.util.LinkedHashSet<String> order = new java.util.LinkedHashSet<>();
        android.content.SharedPreferences sp = Provider.app.getSharedPreferences("tv_sync", android.content.Context.MODE_PRIVATE);
        for (String prev : sp.getString("recent", "").split(",")) {
            String ip = prev.trim();
            if (isLocalLanIp(ip)) order.add(ip);
        }
        for (int i = 1; i <= 254; i++) {
            String ip = prefix + i;
            if (!ip.equals(self)) order.add(ip);
        }
        ExecutorService pool = Executors.newFixedThreadPool(64);
        List<Future<Peer>> tasks = new ArrayList<>(order.size());
        for (String ip : order) tasks.add(pool.submit(() -> find(ip, NETWORK)));
        pool.shutdown();
        try {
            pool.awaitTermination(5000, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }
        pool.shutdownNow();
        StringBuilder seen = new StringBuilder();
        for (Future<Peer> f : tasks) {
            if (!f.isDone() || f.isCancelled()) continue;
            try {
                Peer p = f.get();
                if (p != null) {
                    out.add(p);
                    if (seen.length() > 0) seen.append(',');
                    seen.append(p.ip);
                }
            } catch (Exception ignored) {
            }
        }
        if (seen.length() > 0) sp.edit().putString("recent", seen.toString()).apply();
        Collections.sort(out, Comparator.comparing(p -> p.device.toLowerCase(Locale.ROOT)));
        return out;
    }

    /** What knocking on one port of an address found. */
    enum Knock {
        /** Nothing answered in time: no device at this address (or it ignores callers). */
        NOBODY,
        /** The device is there and said no at once: nothing listens on this port. */
        CLOSED,
        /** Something listens on this port. */
        OPEN
    }

    /** How the scan reaches an address: the network for real, something else in tests. */
    interface Prober {
        Knock knock(String ip, int port);

        /** The Sidestream answering on that port, or null when it's something else. */
        Peer hello(String ip, int port);
    }

    /**
     * Sidestream on one address, or null. It takes the first free port of ten, so it's usually on the first; the next
     * ones are only tried on a device that's there (it said no at once, or something else holds the port), never on an
     * address where nobody answered, so the scan costs about what it did with one port.
     */
    static Peer find(String ip, Prober net) {
        for (int port = PhoneLink.FIRST_PORT; port <= PhoneLink.LAST_PORT; port++) {
            Knock k = net.knock(ip, port);
            if (k == Knock.NOBODY) return null;
            if (k == Knock.OPEN) {
                Peer p = net.hello(ip, port);
                if (p != null) return p;
            }
        }
        return null;
    }

    private static final Prober NETWORK = new Prober() {
        @Override
        public Knock knock(String ip, int port) {
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(ip, port), 400);
                return Knock.OPEN;
            } catch (java.net.ConnectException refused) {
                return Knock.CLOSED;
            } catch (Exception e) {
                return Knock.NOBODY;
            }
        }

        @Override
        public Peer hello(String ip, int port) {
            return TvSync.hello(ip, port);
        }
    };

    static JSONArray discoverJson() throws Exception {
        return discoverJson(false);
    }

    static JSONArray discoverJson(boolean force) throws Exception {
        JSONArray a = new JSONArray();
        for (Peer p : discover(force)) a.put(p.toJson());
        return a;
    }

    static Peer hello(String ip, int port) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("http://" + ip + ":" + port + "/" + PhoneLink.FIRST_KEY + "/hello").openConnection();
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(700);
            c.setReadTimeout(1000);
            if (c.getResponseCode() != 200) return null;
            JSONObject o = new JSONObject(readUtf8(c, 64 * 1024));
            if (!Backup.APP.equals(o.optString("app"))) return null;
            Peer p = new Peer();
            p.device = J.first(o.optString("device"), ip);
            p.model = o.optString("model");
            p.ip = ip;
            p.port = port; // the one it answered on, whatever it says: transfers go there
            p.version = o.optString("version");
            p.follows = o.optInt("follows");
            p.groups = o.optInt("groups");
            p.lineups = o.optInt("lineups");
            return p;
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Whether this TV may sync with that address: another device on its own network, no address of a VPN (owner, 2026-12-29). */
    static boolean isLocalLanIp(String ip) {
        return PhoneGuard.homeIp(ip);
    }

    /**
     * Copies everything from another Sidestream TV on the home network onto this TV (after local confirmation). That
     * TV asks on its screen first and sends nothing until it's allowed there.
     */
    static Outcome pullFrom(String ip, int port, boolean withKeys) {
        if (!isLocalLanIp(ip) || port < 1024 || port > 65535) return Outcome.failed(I18n.t("Invalid local TV address."));
        try {
            return copy(ip, port, about(withKeys));
        } catch (org.json.JSONException e) {
            return Outcome.failed(I18n.f("Couldn't copy from %s: %s", ip, e.getMessage()));
        }
    }

    /** @param asking what the other TV's question says ({@link #about}) */
    static Outcome copy(String ip, int port, JSONObject asking) {
        HttpURLConnection c = null;
        try {
            String request = asking.toString();
            c = post(ip, port, "/sync-request", PhoneGuard.utf8Length(request));
            try (OutputStream out = c.getOutputStream()) {
                PhoneGuard.writeUtf8(request, out);
            }
            int code = c.getResponseCode();
            if (code == 403) return Outcome.failed(PhoneGuard.readAll(c.getErrorStream(), c.getContentLengthLong(), 64 * 1024));
            if (code != 200) return Outcome.failed(I18n.f("Couldn't reach the other TV (HTTP %d).", code));
            // A version that can't be asked yet says "Not found", as text.
            if (!J.first(c.getContentType(), "").startsWith("application/json")) return Outcome.failed(I18n.t("Update Sidestream on the other TV, then try again."));
            JSONObject data = PhoneGuard.json(readUtf8(c, PhoneLink.MAX_BODY_BYTES));
            if (!asking.optBoolean("withKeys")) data.remove("keys"); // not asked for: a TV that sends them anyway replaces none here
            int n = Backup.restore(data);
            return Outcome.done(I18n.f(asking.optBoolean("withKeys") ? "Copied %d items from %s (including API keys). Sidestream will reload." : "Copied %d items from %s. Sidestream will reload.", n, ip));
        } catch (Exception e) {
            return Outcome.failed(I18n.f("Couldn't copy from %s: %s", ip, e.getMessage()));
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** A connection to another TV that sends it {@code size} bytes of JSON and waits while the question there is answered. */
    private static HttpURLConnection post(String ip, int port, String route, long size) throws java.io.IOException {
        HttpURLConnection c = (HttpURLConnection) new URL("http://" + ip + ":" + port + "/" + PhoneLink.FIRST_KEY + route).openConnection();
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(4000);
        c.setReadTimeout(OFFER_TIMEOUT_MS);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setFixedLengthStreamingMode(size);
        return c;
    }

    /**
     * Offers this TV's backup to another Sidestream TV on the home network.
     * The receiving TV displays an on-screen confirmation sheet and waits up to 45 s for Accept or Decline.
     */
    static String pushTo(String ip, int port, boolean withKeys) {
        if (!isLocalLanIp(ip) || port < 1024 || port > 65535) return I18n.t("Invalid local TV address.");
        HttpURLConnection c = null;
        try {
            String payload = offer(withKeys); // sent as it's encoded: never a second copy as bytes
            long size = PhoneGuard.utf8Length(payload);
            if (size > PhoneLink.MAX_BODY_BYTES) throw new java.io.IOException("Backup exceeds 8 MiB");
            c = post(ip, port, "/sync-offer", size);
            try (OutputStream out = c.getOutputStream()) {
                PhoneGuard.writeUtf8(payload, out);
            }
            if (c.getResponseCode() != 200) return I18n.f("The other TV couldn't accept the transfer (HTTP %d).", c.getResponseCode());
            return readUtf8(c, 64 * 1024);
        } catch (Exception e) {
            return I18n.f("Couldn't send to %s: %s", ip, e.getMessage());
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** What's sent to another TV, as text: the setup itself (a backup) and what the question there says about it. */
    private static String offer(boolean withKeys) throws Exception {
        Store s = new Store(Provider.app);
        return about(withKeys)
                .put("follows", s.followed().size())
                .put("groups", s.groups().size())
                .put("data", Backup.export(withKeys))
                .toString();
    }

    /** What the question on the other TV says of this one, and whether the API keys are to go along. */
    private static JSONObject about(boolean withKeys) throws org.json.JSONException {
        return new JSONObject()
                .put("from", PhoneLink.deviceName())
                .put("ip", J.first(PhoneLink.localIp(), ""))
                .put("withKeys", withKeys);
    }

    /**
     * Called on the receiving TV by POST /sync-offer: shows a confirmation sheet on screen
     * and only restores the incoming setup if the user explicitly chooses Accept.
     *
     * @param ip the address it really came from (what the offer itself says is only a claim)
     */
    static String handleOffer(String body, String ip) {
        JSONObject offer;
        JSONObject data;
        try {
            offer = PhoneGuard.json(body);
            data = offer.getJSONObject("data");
            if (!Backup.APP.equals(data.optString("app"))) return I18n.t("That isn't a valid Sidestream backup.");
        } catch (Exception e) {
            return I18n.t("Invalid sync request.");
        }
        String from = senderName(offer.optString("from"), ip);
        return ask(ip, I18n.f("Transfer from %s?", from), "✓  Accept and replace this TV's setup",
                offered(data, ip),
                "Keep this TV's current setup", () -> {
                    int n = Backup.restore(data);
                    App.MAIN.post(() -> {
                        Ui.notice(Provider.app, I18n.f("Synced from %s", from));
                        Activity a = App.current();
                        if (a != null && !a.isFinishing() && !a.isDestroyed()) a.recreate();
                    });
                    return I18n.f("Accepted on %s (%d items synced).", PhoneLink.deviceName(), n);
                }).text;
    }

    /**
     * Called on this TV by another one's POST /sync-request: shows a confirmation sheet on screen, and only once it's
     * allowed there is this TV's setup the answer (its text); otherwise why there's none.
     *
     * @param ip the address it really came from
     */
    static Outcome handleRequest(String body, String ip) {
        JSONObject request;
        try {
            request = PhoneGuard.json(body);
        } catch (Exception e) {
            return Outcome.failed(I18n.t("Invalid sync request."));
        }
        boolean withKeys = request.optBoolean("withKeys", false);
        Store s = new Store(Provider.app);
        return ask(ip, I18n.f("Let %s copy this TV's setup?", senderName(request.optString("from"), ip)), "✓  Allow",
                contents(ip, s.followed().size(), s.groups().size(), withKeys), "Nothing is sent", () -> Backup.export(withKeys).toString());
    }

    /**
     * What an offered setup holds, read from the setup itself: what the offer says beside it may not be true, and API
     * keys in it would replace this TV's without a word.
     */
    static String offered(JSONObject data, String ip) {
        return contents(ip, listed(data, "local"), listed(data, "groups"), Backup.hasKeys(data));
    }

    /** How many entries one of the lists in a setup's follows has. */
    private static int listed(JSONObject data, String list) {
        JSONObject follows = data.optJSONObject("follows"), saved = follows == null ? null : follows.optJSONObject(list);
        String text = saved == null ? "" : saved.optString("v");
        if (text.isEmpty() || PhoneGuard.tooDeep(text)) return 0;
        try {
            return new JSONArray(text).length();
        } catch (org.json.JSONException damaged) {
            return 0; // restoring it says so
        }
    }

    /** Where the other TV is and what a transfer holds, for the question about it. A TV can call itself anything, but not choose its address. */
    private static String contents(String ip, int follows, int groups, boolean withKeys) {
        return withSignIns(ip + " · " + I18n.channels(follows)
                + (groups > 0 ? " · " + I18n.groups(groups) : "")
                + " · " + I18n.t("settings & stats")
                + (withKeys ? " · " + I18n.t("includes API keys") : ""));
    }

    /** What a transfer does or holds, and on a line of its own, never cut short by it, what no transfer can do. */
    static String withSignIns(String text) {
        return text + "\n" + KeyHints.capital(I18n.t("sign-ins like Twitch must be done separately on each TV"));
    }

    /** One transfer question on the screen at a time: each holds its whole setup in memory while it waits. */
    private static final java.util.concurrent.atomic.AtomicBoolean OFFERING = new java.util.concurrent.atomic.AtomicBoolean();

    /** The addresses told no in the last minute: they can't put the question over the stream again at once. */
    private static final Recent<Boolean> DECLINED = new Recent<>(50, 60_000);

    /** The sender's name for the question on the TV: one short line, whatever was sent. */
    static String senderName(String from, String ip) {
        String name = J.first(from, ip, I18n.t("another TV")).replaceAll("\\s+", " ").trim();
        return name.length() <= 40 ? name : name.substring(0, 40) + "…";
    }

    /**
     * Asks on this TV's screen, up to 45 s, what another TV wants: {@code yes} runs {@code then}, whose text is the
     * answer sent. Anything else (no, no answer, no screen, one asked already) fails with the reason.
     */
    private static Outcome ask(String ip, String title, String yes, String what, String otherwise, java.util.concurrent.Callable<String> then) {
        if (DECLINED.get(ip, android.os.SystemClock.elapsedRealtime()) != null) return Outcome.failed(I18n.f("%s declined a moment ago. Try again in a minute.", PhoneLink.deviceName()));
        if (!OFFERING.compareAndSet(false, true)) return Outcome.failed(I18n.f("Another transfer is waiting for an answer on %s.", PhoneLink.deviceName()));
        try {
            return asked(ip, title, yes, what, otherwise, then);
        } finally {
            OFFERING.set(false);
        }
    }

    private static Outcome asked(String ip, String title, String yes, String what, String otherwise, java.util.concurrent.Callable<String> then) {
        Handler main = App.MAIN;
        Answer answer = new Answer(Outcome.failed(I18n.f("No response on %s (timed out).", PhoneLink.deviceName())));
        final Sheet[] question = {null};
        Runnable declined = () -> {
            if (answer.end(Outcome.failed(I18n.f("Transfer declined on %s.", PhoneLink.deviceName())))) DECLINED.put(ip, true, android.os.SystemClock.elapsedRealtime());
        };

        main.post(() -> {
            Activity a = App.current();
            if (a == null || a.isFinishing() || a.isDestroyed()) {
                answer.end(Outcome.failed(I18n.f("Open Sidestream on %s to confirm the transfer.", PhoneLink.deviceName())));
                return;
            }
            question[0] = Sheet.show(a, title, rows -> {
                rows.add(new Sheet.Row(yes, what, () -> {
                    if (answer.accept()) new Thread(() -> answer.work(then), "tv-sync").start();
                }, false));
                rows.add(new Sheet.Row("✕  Decline", I18n.sentences(I18n.t(otherwise), I18n.t("Decline if you didn't start this on the other TV")), declined, false));
                // Sheet calls dismiss() (and onClose) synchronously BEFORE the clicked row's action runs.
                // Posting defers the decline fallback until after the answer has run on this frame.
            }).focusRow("✕").onClose(() -> main.post(declined)); // it opens by itself: an OK meant for the screen under it allows nothing
        });

        return answer.await(CONFIRM_SECONDS * 1000L, RESTORE_SECONDS * 1000L, () -> main.post(() -> {
            if (question[0] != null) question[0].dismiss();
        }));
    }

    /** What becomes of one question: the first of yes, no and the time running out counts, and nothing after it. */
    static final class Answer {
        private enum At {OPEN, WORKING, ENDED}

        /** One value, so there's no moment when it's accepted but doesn't look it: the time running out just then would say "timed out" and still restore. */
        private final java.util.concurrent.atomic.AtomicReference<At> at = new java.util.concurrent.atomic.AtomicReference<>(At.OPEN);
        private final CountDownLatch over = new CountDownLatch(1);
        private volatile Outcome outcome;

        /** @param none what it comes to when nobody answers */
        Answer(Outcome none) {
            outcome = none;
        }

        /** Ends it with this, unless it was answered already (false). */
        boolean end(Outcome with) {
            if (!at.compareAndSet(At.OPEN, At.ENDED)) return false;
            outcome = with;
            over.countDown();
            return true;
        }

        /** Whether the yes counts; {@link #work} follows then. */
        boolean accept() {
            return at.compareAndSet(At.OPEN, At.WORKING);
        }

        /** Does what was accepted; its text is the answer. */
        void work(java.util.concurrent.Callable<String> then) {
            try {
                outcome = Outcome.done(then.call());
            } catch (Throwable e) { // an Error too (out of memory with a big setup): it fails the transfer, and never closes Sidestream
                outcome = Outcome.failed(I18n.f("Transfer failed: %s", e.getMessage()));
            } finally {
                over.countDown();
            }
        }

        /** Waits for the answer and, once it's a yes, for what follows; {@code late} runs when nobody answered in time. */
        Outcome await(long answerMs, long workMs, Runnable late) {
            try {
                if (!over.await(answerMs, TimeUnit.MILLISECONDS)) {
                    if (at.compareAndSet(At.OPEN, At.ENDED)) late.run();
                    else over.await(workMs, TimeUnit.MILLISECONDS); // accepted just before the time was up
                }
            } catch (InterruptedException ignored) {
                at.compareAndSet(At.OPEN, At.ENDED);
            }
            return outcome;
        }
    }

    /** An answer from another TV as text, at most {@code maxBytes}, read into a buffer as long as it says it is. */
    private static String readUtf8(HttpURLConnection c, int maxBytes) throws Exception {
        return PhoneGuard.readAll(c.getInputStream(), c.getContentLengthLong(), maxBytes);
    }

    /**
     * TV UI sheet: scans the home network for other Sidestream TVs and lets you copy in either direction. The scan and
     * the transfers run on the shared threads, never on a screen's own: a transfer can wait over a minute for an
     * answer, and Settings' sections would show "Loading…" all that time.
     */
    static void openSheet(Activity a, Handler main) {
        final boolean[] scanning = {true};
        final List<Peer>[] found = new List[]{new ArrayList<>()};
        final Sheet[] ref = {null};

        final int[] scans = {0};
        java.util.function.Consumer<Boolean> scan = force -> {
            scanning[0] = true;
            String wait = "tvsync#" + (++scans[0]); // this scan's own: a rescan's wait isn't ended by the one before
            ProgressPill.of(a).begin(wait, I18n.t("Looking for other TVs running Sidestream…"));
            if (ref[0] != null) ref[0].refresh();
            Workers.run(() -> {
                List<Peer> peers = discover(force);
                main.post(() -> {
                    ProgressPill.of(a).end(wait);
                    scanning[0] = false;
                    found[0] = peers;
                    if (!a.isFinishing() && ref[0] != null) ref[0].refresh();
                });
            });
        };

        ref[0] = Sheet.show(a, "Sync with another TV", rows -> {
            if (scanning[0]) { // the pill says it's looking; meanwhile, what helps it find them
                rows.add(new Sheet.Row("💡  Keep Sidestream open and awake on the other TV", "On the same home network", () -> {}, true));
                return;
            }
            if (found[0].isEmpty()) {
                rows.add(new Sheet.Row("📺  No other TVs found", "Wake the other TV from sleep or its screensaver, open Sidestream on it, then scan again", () -> {}, true));
            } else {
                for (Peer p : found[0]) {
                    String sub = Ui.join(p.model, p.ip, I18n.channels(p.follows),
                            p.groups > 0 ? I18n.groups(p.groups) : null);
                    rows.add(new Sheet.Row("📺  " + p.device, sub, () -> peerActions(a, p, main), false).opens().named());
                }
            }
            rows.add(new Sheet.Row("🔄  Scan again", null, () -> scan.accept(true), true));
        });
        scan.accept(false);
    }

    private static void peerActions(Activity a, Peer p, Handler main) {
        Sheet.show(a, p.device + " (" + p.ip + ")", rows -> {
            rows.add(new Sheet.Row(I18n.f("📥  Copy from %s", p.device), "Replaces this TV's follows, groups, settings, watch history, line-ups, and stats",
                    () -> confirmTransfer(a, main, false, p, false), false));
            rows.add(new Sheet.Row(I18n.f("📥  Copy from %s (with API keys)", p.device), "Also copies your Twitch client ID from that TV",
                    () -> confirmTransfer(a, main, false, p, true), false));
            rows.add(new Sheet.Row(I18n.f("📤  Send to %s", p.device), I18n.f("Asks %s to confirm before replacing its setup", p.device),
                    () -> confirmTransfer(a, main, true, p, false), false));
            rows.add(new Sheet.Row(I18n.f("📤  Send to %s (with API keys)", p.device), I18n.f("Asks %s to confirm. API keys are included", p.device),
                    () -> confirmTransfer(a, main, true, p, true), false));
        });
    }

    private static void confirmTransfer(Activity a, Handler main, boolean push, Peer p, boolean withKeys) {
        String title = push ? I18n.f("Send setup to %s?", p.device) : "Replace this TV's setup?";
        String detail = push
                ? withSignIns(I18n.f(withKeys ? "%s will ask to confirm on screen. API keys are included" : "%s will ask to confirm on screen", p.device))
                : withSignIns(I18n.f(withKeys ? "Copies %d channels, groups, settings, watch history, stats, and API keys from %s" : "Copies %d channels, groups, settings, watch history, and stats from %s", p.follows, p.device) + "\n" + I18n.f("%s will ask to confirm on screen", p.device));
        Sheet.show(a, title, rows -> {
            rows.add(new Sheet.Row(push ? I18n.f("✓  Yes, send to %s", p.device) : "✓  Yes, copy to this TV", detail,
                    () -> runTransfer(a, main, push, p, withKeys), false));
            rows.add(new Sheet.Row("✕  Cancel", null, () -> {}, false));
        });
    }

    private static void runTransfer(Activity a, Handler main, boolean push, Peer p, boolean withKeys) {
        ProgressPill pill = ProgressPill.of(a);
        pill.begin("transfer", I18n.f("Waiting for confirmation on %s…", p.device));
        oneAtATime(() -> {
            Outcome done = push ? Outcome.failed(pushTo(p.ip, p.port, withKeys)) : pullFrom(p.ip, p.port, withKeys);
            main.post(() -> {
                pill.end("transfer");
                Ui.notice(Provider.app, J.brief(done.text));
                if (done.ok && !a.isFinishing()) a.recreate();
            });
        });
    }

    /** Transfers go one after another, as they did when they waited in line on Settings' own thread. */
    private static final Object TRANSFER = new Object();

    /** Runs a transfer on a shared thread, after any transfer already running there has finished. */
    static void oneAtATime(Runnable transfer) {
        Workers.run(() -> {
            synchronized (TRANSFER) {
                transfer.run();
            }
        });
    }
}

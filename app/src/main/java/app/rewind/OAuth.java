package app.rewind;

import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.FutureTask;

/**
 * Sign-in with a code (OAuth device flow), as TV apps do: the TV shows a short code, you enter it
 * on your phone or computer, and the TV is signed in. Tokens are kept on the device.
 */
final class OAuth {
    static final class DeviceCode {
        String deviceCode, userCode, verifyUrl, verifyUrlComplete;
        int intervalSec = 5;
        long expiresAt, generation;
        boolean cancelled;

        boolean current(long expected) {
            return !cancelled && generation == expected;
        }

        void cancel() {
            synchronized (this) { cancelled = true; }
        }
    }

    /** Endpoints and client for one service. */
    static final class Config {
        String deviceUrl, tokenUrl, clientId, clientSecret, scope, scopeParam = "scope";
    }

    private final SharedPreferences p;
    private final Config cfg;

    OAuth(String name, Config cfg) {
        this.p = Provider.app.getSharedPreferences("auth_" + name, 0);
        this.cfg = cfg;
    }

    /** Made with these credentials (keys can change in Settings). */
    boolean clientIs(String id, String secret) {
        return eq(cfg.clientId, id) && eq(cfg.clientSecret, secret);
    }

    private static boolean eq(String a, String b) {
        return (a == null ? "" : a).equals(b == null ? "" : b);
    }

    boolean configured() {
        return cfg.clientId != null && !cfg.clientId.isEmpty();
    }

    boolean signedIn() {
        return !p.getString("refresh", "").isEmpty() || !p.getString("access", "").isEmpty();
    }

    String userName() {
        return p.getString("user", "");
    }

    String userId() {
        return p.getString("userId", "");
    }

    long generation() {
        return p.getLong("generation", 0);
    }

    void setUser(long expected, String id, String name) {
        synchronized (p) {
            if (generation() == expected && signedIn())
                p.edit().putString("userId", id).putString("user", name).apply();
        }
    }

    void signOut() {
        synchronized (p) {
            p.edit().clear().putLong("generation", generation() + 1).apply();
        }
    }

    DeviceCode start() throws IOException {
        long expected = generation();
        Map<String, String> f = new LinkedHashMap<>();
        f.put("client_id", cfg.clientId);
        f.put(cfg.scopeParam, cfg.scope);
        JSONObject o = Http.postFormObject(cfg.deviceUrl, f);
        DeviceCode d = new DeviceCode();
        d.generation = expected;
        d.deviceCode = J.str(o, "device_code");
        d.userCode = J.str(o, "user_code");
        d.verifyUrl = J.first(J.str(o, "verification_uri"), J.str(o, "verification_url"));
        d.verifyUrlComplete = J.str(o, "verification_uri_complete");
        d.intervalSec = Math.max(2, o.optInt("interval", 5));
        d.expiresAt = System.currentTimeMillis() + o.optLong("expires_in", 600) * 1000;
        return d;
    }

    /** Sends a form and gives the JSON answer: {@link Http#postFormObject}, unless a test stands in for the service. */
    interface Ask {
        JSONObject post(String url, Map<String, String> form) throws IOException;
    }

    /**
     * True once signed in; false while still waiting for the code to be entered, or when the service couldn't be asked
     * this time (the code is still good). Throws if refused or expired.
     */
    boolean poll(DeviceCode d) throws IOException {
        return poll(d, Http::postFormObject);
    }

    boolean poll(DeviceCode d, Ask ask) throws IOException {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("client_id", cfg.clientId);
        boolean hasSecret = cfg.clientSecret != null && !cfg.clientSecret.isEmpty();
        if (hasSecret) f.put("client_secret", cfg.clientSecret);
        f.put(cfg.scopeParam, cfg.scope);
        f.put("device_code", d.deviceCode);
        f.put("grant_type", "urn:ietf:params:oauth:grant-type:device_code");
        JSONObject response;
        try {
            response = ask.post(cfg.tokenUrl, f);
        } catch (Http.HttpError e) {
            if (e.code >= 500 || e.code == 429) return false; // its trouble, not an answer
            String b = e.body;
            if (b.contains("authorization_pending") || b.contains("slow_down")) return false;
            if (b.contains("expired")) throw new IOException(I18n.t("The code expired."));
            if (b.contains("denied")) throw new IOException(I18n.t("Sign-in was declined."));
            throw new IOException(friendlyError(e));
        } catch (IOException couldNotAsk) { // the network, for a moment: asked again until the code expires
            return false;
        }
        synchronized (d) {
            synchronized (p) {
                if (!d.current(generation())) throw new IOException(I18n.t("Sign-in was canceled."));
                d.generation++;
                save(response, d.generation, true);
            }
        }
        return true;
    }

    static String friendlyError(Http.HttpError e) {
        try {
            JSONObject o = new JSONObject(e.body);
            String desc = J.first(J.str(o, "error_description"), J.str(o, "message"), J.str(o, "error"));
            if (!desc.isEmpty()) return desc;
        } catch (Exception ignored) {
        }
        return e.getMessage();
    }

    private void save(JSONObject o, long generation, boolean login) {
        SharedPreferences.Editor e = p.edit();
        if (login) e.clear();
        e.putLong("generation", generation);
        e.putString("access", J.str(o, "access_token"));
        String refresh = J.str(o, "refresh_token");
        if (!refresh.isEmpty()) e.putString("refresh", refresh);
        e.putLong("expiresAt", System.currentTimeMillis() + Math.max(60, o.optLong("expires_in", 3600) - 60) * 1000);
        e.apply();
    }

    /**
     * A current access token, refreshed when it has expired or is the one the service just {@code refused} (null: none
     * was). Several requests refused at once refresh it once: the later ones find another token here, and take it.
     */
    String token(String refused) throws IOException {
        return token(refused, Http::postFormObject);
    }

    String token(String refused, Ask ask) throws IOException {
        FutureTask<String> on;
        synchronized (this) {
            long expected = generation();
            String access = p.getString("access", "");
            if (!access.equals(refused) && !access.isEmpty() && System.currentTimeMillis() < p.getLong("expiresAt", 0)) return access;
            String refresh = p.getString("refresh", "");
            if (refresh.isEmpty()) {
                if (access.isEmpty()) throw new Http.HttpError(401, "not signed in");
                return access;
            }
            if (refreshing == null || refreshing.isDone() || refreshingFor != expected) {
                refreshing = new FutureTask<>(() -> refreshed(expected, refresh, ask));
                refreshingFor = expected;
                Thread t = new Thread(refreshing, "sign-in");
                t.setDaemon(true);
                t.start();
            }
            on = refreshing;
        }
        try {
            return on.get();
        } catch (InterruptedException e) {
            throw Workers.cancelled();
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof IOException) throw (IOException) e.getCause();
            throw new IOException(e.getCause());
        }
    }

    /**
     * The refresh on its way, for everyone who needs it, and the sign-in it is for. On a thread of its own: a service may
     * take each refresh token only once, so an answer lost because its asker's screen closed meant signing in again.
     */
    private FutureTask<String> refreshing;
    private long refreshingFor;

    private String refreshed(long expected, String refresh, Ask ask) throws IOException {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("client_id", cfg.clientId);
        if (cfg.clientSecret != null && !cfg.clientSecret.isEmpty()) f.put("client_secret", cfg.clientSecret);
        f.put("grant_type", "refresh_token");
        f.put("refresh_token", refresh);
        try {
            JSONObject response = ask.post(cfg.tokenUrl, f);
            synchronized (p) {
                if (expected != generation()) throw new IOException("Account changed");
                save(response, expected, false);
            }
        } catch (Http.HttpError e) {
            synchronized (p) {
                if (expected == generation() && (e.code == 400 || e.code == 401)) signOut();
            }
            throw e;
        }
        return p.getString("access", "");
    }
}

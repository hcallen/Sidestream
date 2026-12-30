package app.rewind;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Twitch sign-in started from the phone & computer page: the TV asks Twitch for a code, the page
 * shows it with a button to twitch.tv/activate, and the TV waits here until it's entered.
 */
final class WebTwitch {
    private static OAuth.DeviceCode code;
    private static String state = "idle", message = "";
    private static volatile int gen;

    private WebTwitch() {
    }

    private static TwitchProvider tw() {
        return (TwitchProvider) Provider.of(Service.TWITCH);
    }

    /** Goes up with each start and cancel: a code that arrives after either is no longer wanted. */
    private static int asks;

    /** Asks Twitch for a new code and starts waiting for it. */
    static JSONObject start() throws JSONException {
        if (Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty()) return new JSONObject().put("error", WebWords.t("Add your Twitch client ID first"));
        TwitchProvider t = tw();
        return start(() -> t.auth().start(), d -> begin(t, d));
    }

    /**
     * {@code ask} goes to Twitch outside the lock: on a slow network, holding it would freeze the TV when signing out
     * there (which cancels on the main thread) and the page's polls. The code it brings is kept ({@code waitFor} starts
     * waiting for it) only when nothing was cancelled or started meanwhile; else it's dropped.
     */
    static JSONObject start(java.util.concurrent.Callable<OAuth.DeviceCode> ask, java.util.function.Consumer<OAuth.DeviceCode> waitFor)
            throws JSONException {
        int mine;
        synchronized (WebTwitch.class) {
            mine = ++asks;
        }
        try {
            OAuth.DeviceCode d = ask.call();
            synchronized (WebTwitch.class) {
                if (mine != asks) {
                    d.cancel();
                    return state();
                }
                if (code != null) code.cancel();
                save(d);
                waitFor.accept(d);
                return state();
            }
        } catch (Http.HttpError e) {
            return new JSONObject().put("error", WebWords.f("Couldn't start sign-in: %s", OAuth.friendlyError(e)));
        } catch (Exception e) {
            return new JSONObject().put("error", WebWords.f("Couldn't start sign-in: %s", e.getMessage()));
        }
    }

    private static void begin(TwitchProvider t, OAuth.DeviceCode d) {
        code = d;
        state = "waiting";
        message = "";
        int my = ++gen;
        Thread th = new Thread(() -> wait(t, d, my), "twitch-web-sign-in");
        th.setDaemon(true);
        th.start();
    }

    private static android.content.SharedPreferences prefs() {
        return Provider.app.getSharedPreferences("webTwitch", 0);
    }

    /** The code waiting to be entered is kept, so a restart or update of Sidestream doesn't lose it. */
    private static void save(OAuth.DeviceCode d) {
        prefs().edit().putLong("generation", d.generation).putString("device", d.deviceCode).putString("user", d.userCode).putString("url", d.verifyUrl)
                .putString("urlComplete", d.verifyUrlComplete).putInt("interval", d.intervalSec).putLong("expires", d.expiresAt).apply();
    }

    private static void forget() {
        prefs().edit().clear().apply();
    }

    /** After Sidestream starts: carries on waiting for a code that was started before and is still valid. */
    static synchronized void resume() {
        if (code != null) return;
        android.content.SharedPreferences p = prefs();
        long exp = p.getLong("expires", 0);
        String dev = p.getString("device", "");
        if (dev.isEmpty() || exp < System.currentTimeMillis() || Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty()) {
            if (!dev.isEmpty()) forget();
            return;
        }
        OAuth.DeviceCode d = new OAuth.DeviceCode();
        d.generation = p.getLong("generation", 0);
        d.deviceCode = dev;
        d.userCode = p.getString("user", "");
        d.verifyUrl = p.getString("url", "");
        d.verifyUrlComplete = p.getString("urlComplete", "");
        d.intervalSec = Math.max(2, p.getInt("interval", 5));
        d.expiresAt = exp;
        begin(tw(), d);
    }

    /** idle, waiting (with the code and link), done or error, with a message. */
    static synchronized JSONObject state() throws JSONException {
        resume();
        JSONObject o = new JSONObject().put("state", state).put("message", message);
        if (state.equals("waiting") && code != null) {
            o.put("code", code.userCode).put("link", J.first(code.verifyUrlComplete, code.verifyUrl, "https://www.twitch.tv/activate"))
                    .put("expiresIn", Math.max(0, (code.expiresAt - System.currentTimeMillis()) / 1000));
        }
        return o;
    }

    static synchronized void cancel() {
        asks++; // a code still on its way is dropped when it comes
        if (code != null) code.cancel();
        forget();
        gen++;
        state = "idle";
        code = null;
    }

    private static void wait(TwitchProvider t, OAuth.DeviceCode d, int my) {
        try {
            for (boolean first = true; ; first = false) {
                if (!first) Thread.sleep(d.intervalSec * 1000L);
                else Thread.sleep(500);
                synchronized (WebTwitch.class) {
                    if (my != gen) return;
                }
                if (System.currentTimeMillis() > d.expiresAt) {
                    finish(my, "error", WebWords.t("The code expired. Get a new one."));
                    return;
                }
                if (t.auth().poll(d)) {
                    if (my != gen || d.generation != t.auth().generation()) return;
                    String name = "";
                    try {
                        name = t.loadUser();
                    } catch (Exception ignored) {
                    }
                    finish(my, "done", name.isEmpty() ? WebWords.t("Signed in to Twitch") : WebWords.f("Signed in to Twitch as %s", name));
                    new Handler(Looper.getMainLooper()).post(() -> {
                        if (my != gen || d.generation != t.auth().generation()) return;
                        Ui.notice(Provider.app, I18n.t("Signed in to Twitch from the companion website"));
                        Activity a = App.current();
                        if (a instanceof SettingsActivity || a instanceof MainActivity) a.recreate();
                        else if (a instanceof MultiView) ((MultiView) a).updateEndChecks(); // a raid can be heard of now
                    });
                    return;
                }
            }
        } catch (InterruptedException ignored) {
        } catch (Exception e) {
            finish(my, "error", e.getMessage());
        }
    }

    private static synchronized void finish(int my, String s, String msg) {
        if (my != gen) return;
        state = s;
        message = msg == null ? "" : msg;
        code = null;
        forget();
    }
}

package app.rewind;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.lang.ref.WeakReference;

/** Knows when Sidestream is on screen: the phone page and go-live alerts run only then. */
final class App implements Application.ActivityLifecycleCallbacks {
    private static volatile WeakReference<Activity> current = new WeakReference<>(null);
    /** Sidestream screens that are started (on screen or about to be); a set can't drift like a count. */
    private static final java.util.Set<Activity> shown = java.util.Collections.synchronizedSet(
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));
    /** A screen that lets go of the TV's decoders (other apps need them) once no Sidestream screen shows. */
    interface Background {
        void toBackground();
    }

    /** No Sidestream screen shows any more: Home was pressed, another app opened, or the screensaver came on. */
    private static final Runnable toBackground = () -> {
        if (!shown.isEmpty()) return; // one came back meanwhile
        for (Activity a : open()) if (a instanceof Background && !a.isDestroyed()) ((Background) a).toBackground();
        if (Provider.app != null) ReopenAfterUpdate.mark(Provider.app.getFilesDir(), false); // an update now leaves the app in front alone
        Crashes.note("App: To the background");
        SessionLog.left(System.currentTimeMillis());
    };
    /** The main thread's one shared handler. */
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Handler main = MAIN;
    private static final Runnable stopAll = () -> {
        if (visible()) return; // back on screen meanwhile
        PhoneLink.stopGlobal();
        Alerts.stop();
        Reminders.stop();
        Stats.sampleData(); // what was used up to now goes on today's data
        Stats.flush();
    };

    /** Some Sidestream screen is showing. */
    static boolean visible() {
        if (!shown.isEmpty() || current.get() != null) return true;
        // Asks Android too, so a screen that was never counted still keeps things running.
        android.app.ActivityManager.RunningAppProcessInfo i = new android.app.ActivityManager.RunningAppProcessInfo();
        android.app.ActivityManager.getMyMemoryState(i);
        return Importance.onScreen(i.importance, android.os.Build.VERSION.SDK_INT);
    }

    static final class Importance {
        /** What Android says of the app, as "a screen of it shows". Before Android 9, 150 is the app on top of a TV that's asleep. */
        static boolean onScreen(int importance, int sdk) {
            if (sdk < 28 && importance == 150) return false;
            return importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE;
        }
    }

    static void register(Application a) {
        a.registerActivityLifecycleCallbacks(new App());
        a.registerComponentCallbacks(new android.content.ComponentCallbacks2() {
            @Override public void onConfigurationChanged(android.content.res.Configuration config) {}
            @Override public void onLowMemory() {
                Crashes.note("Memory: Very low");
                MemoryWatch.low();
                ImageLoader.trim(true);
                TwitchWarm.drop();
                TwitchReady.trim();
            }
            @Override public void onTrimMemory(int level) {
                // Short of memory, or Sidestream went to the background: let the kept Twitch player go.
                if (level < TRIM_MEMORY_RUNNING_LOW) return;
                boolean inUse = ImageLoader.whileInUse(level); // else it only left the screen: no shortage
                if (inUse) Crashes.note("Memory: Low · Trim level: " + level);
                TwitchWarm.drop();
                TwitchReady.trim();
                ImageLoader.trim(level);
                if (inUse) MemoryWatch.low();
            }
        });
    }

    /**
     * Another screen was chosen in {@code from}'s menu: going round the menu never piles screens up. One of each kind is
     * kept for Back, the newest: {@code from}, the chosen one, and for any other kind (a player, which has no menu and
     * so is never either) the last one opened.
     */
    static void closeOthers(Activity from, Class<? extends Activity> chosen) {
        java.util.List<Activity> open = open();
        open.removeIf(a -> a == from || a.isFinishing() || a.isDestroyed());
        java.util.List<Class<?>> kinds = new java.util.ArrayList<>();
        for (Activity a : open) kinds.add(a.getClass());
        for (int i : SideBar.surplus(kinds, from.getClass(), chosen)) open.get(i).finish();
    }

    /** Every open Sidestream screen, also those behind another, in the order they were opened. */
    private static final java.util.List<Activity> open = new java.util.concurrent.CopyOnWriteArrayList<>();

    private static java.util.List<Activity> open() {
        return new java.util.ArrayList<>(open);
    }

    /** Whether a screen of this kind is open, in front or behind. */
    static boolean has(Class<? extends Activity> kind) {
        for (Activity a : open) if (a.getClass() == kind && !a.isFinishing()) return true;
        return false;
    }

    /** The activity on screen, or null. */
    static Activity current() {
        return current.get();
    }

    /** The Sidestream screen of this kind that is showing (also with another app's window over it, when none is {@link #current}), or null. */
    static <T extends Activity> T showing(Class<T> kind) {
        synchronized (shown) {
            for (Activity a : shown) if (kind.isInstance(a)) return kind.cast(a);
        }
        return null;
    }

    @Override
    public void onActivityStarted(Activity a) {
        show(a);
    }

    /** Back on screen: a new session in the log when it was away for long. */
    private static void session(Activity a) {
        if (SessionLog.back(System.currentTimeMillis())) MemoryWatch.started(new Store(a));
    }

    private static void show(Activity a) {
        if (!open.contains(a)) open.add(a); // the first screen opens before this tracker starts
        boolean first = shown.isEmpty();
        shown.add(a);
        main.removeCallbacks(stopAll);
        PhoneLink.startGlobal();
        if (first) {
            session(a);
            ReopenAfterUpdate.mark(a.getFilesDir(), true); // so an update now opens Sidestream again
            Alerts.start();
            Reminders.start();
            main.removeCallbacks(watch);
            main.postDelayed(watch, 10_000);
        }
    }

    /** While Sidestream is on screen: keeps the phone & computer page up (e.g. after the Wi-Fi drops). */
    private static final Runnable watch = new Runnable() {
        @Override
        public void run() {
            if (shown.isEmpty()) return;
            PhoneLink.startGlobal();
            main.postDelayed(this, 10_000);
        }
    };

    private static void gone(Activity a) {
        shown.remove(a);
        if (shown.isEmpty()) {
            main.removeCallbacks(stopAll);
            main.postDelayed(stopAll, 20_000);
            main.removeCallbacks(toBackground);
            main.post(toBackground); // after the screen's own onStop (it pauses first)
        }
    }

    @Override
    public void onActivityStopped(Activity a) {
        gone(a);
    }

    @Override
    public void onActivityResumed(Activity a) {
        current = new WeakReference<>(a);
        Crashes.note("Screen: " + Crashes.screenName(a.getClass()));
        Ui.carryNotice(a); // a message shown just before this screen opened
        show(a); // also counts a screen whose start was missed
        Stats.startDataSampling();
        CacheLimit.trim(false, a instanceof MainActivity); // now and then; the web pages' cache only from home
        // A screen drawn before the menu language changed redraws itself in the new language.
        Integer drawnIn = language.get(a);
        if (drawnIn == null) language.put(a, I18n.generation()); // the first screen opens before this tracker starts
        else if (drawnIn != I18n.generation()) {
            language.put(a, I18n.generation());
            main.post(() -> {
                if (!a.isFinishing() && !a.isDestroyed()) a.recreate();
            });
        }
    }

    /** The language generation each open screen was drawn in. */
    private static final java.util.Map<Activity, Integer> language = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    @Override
    public void onActivityPaused(Activity a) {
        if (current.get() == a) current = new WeakReference<>(null);
    }

    @Override
    public void onActivityCreated(Activity a, Bundle b) {
        if (shown.isEmpty()) session(a); // before it makes its streams: what they say belongs to the new session
        I18n.followTv(a);
        language.put(a, I18n.generation());
        open.add(a);
    }

    @Override
    public void onActivitySaveInstanceState(Activity a, Bundle b) {
    }

    @Override
    public void onActivityDestroyed(Activity a) {
        if (shown.contains(a)) gone(a);
        open.remove(a);
        Sheet.closeDropdown(a);
    }
}

package app.rewind;

import android.app.Activity;
import android.content.Context;
import android.content.MutableContextWrapper;

/**
 * The context every web page on a screen is made with. Android 14's UI mode service keeps whoever asks for it for
 * good, and a web page asks with its own context: asking as the app keeps closed screens from staying in memory.
 * (It can also be moved to another screen, for Twitch's kept player.)
 */
final class WebContext extends MutableContextWrapper {
    WebContext(Activity a) {
        super(a);
    }

    @Override
    public Object getSystemService(String name) {
        Context app = Provider.app;
        return app != null && asApp(name) ? app.getSystemService(name) : super.getSystemService(name);
    }

    /** The screen a view is on: a page's own context (this class) wraps it, any other view has the screen itself. */
    static Context screen(Context c) {
        return c instanceof android.content.ContextWrapper && !(c instanceof Activity) ? ((android.content.ContextWrapper) c).getBaseContext() : c;
    }

    static boolean asApp(String service) {
        return Context.UI_MODE_SERVICE.equals(service);
    }

    /**
     * What every page Sidestream opens is set up with, in one place: the site's scripts and its own storage on, and no
     * reading the device's files or other apps' content (no page needs them: the players' own pages come from
     * https://localhost/). Each page adds what only it needs.
     */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    static android.webkit.WebView page(android.webkit.WebView w) {
        android.webkit.WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        return w;
    }

    /** Lets a page go for good: off the screen, stopped, emptied and freed. */
    static void destroy(android.webkit.WebView w) {
        if (w == null) return;
        unparent(w);
        w.stopLoading();
        w.loadUrl("about:blank");
        w.destroy();
    }

    /** A page whose renderer went away ({@link RewindWebClient}): off the screen and freed, and nothing else asked of it. */
    static void gone(android.webkit.WebView w) {
        markGone(w);
        unparent(w);
        w.destroy();
    }

    /** Pages whose renderer went (forgotten with the page): a cache asked for one before its owner heard hands out none. */
    private static final java.util.Set<Object> GONE = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    static synchronized void markGone(Object page) {
        GONE.add(page);
    }

    static synchronized boolean isGone(Object page) {
        return page != null && GONE.contains(page);
    }

    /** Takes a page off the screen, if it's on one. */
    static void unparent(android.webkit.WebView w) {
        if (w.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) w.getParent()).removeView(w);
    }
}

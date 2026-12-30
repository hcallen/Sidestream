package app.rewind;

import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.util.function.Consumer;

/**
 * The client every web page Sidestream makes is given (pages that need more extend it). A page's renderer can go away
 * (it crashed, or Android closed it to free memory), and a page that doesn't say it dealt with that takes the whole
 * app down with it. Here the page is taken off the screen and freed (it can't be used again), the loss is noted for
 * crash reports, and whoever owns the page hears of it, to carry on with a new page or without one.
 */
class RewindWebClient extends WebViewClient {
    private final Consumer<WebView> gone;

    /** A page that just goes when its renderer does (nobody needs to hear of it). */
    RewindWebClient() {
        this(null);
    }

    /** {@code gone} hears of the page whose renderer went away, after it was freed (main thread, a moment later: see {@link #after}). */
    RewindWebClient(Consumer<WebView> gone) {
        this.gone = gone;
    }

    @android.annotation.TargetApi(android.os.Build.VERSION_CODES.O) // only ever called from Android 8 on
    @Override
    public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
        Crashes.warn("Web page: Renderer " + (detail.didCrash() ? "crashed" : "was closed for memory"), null); // no address: it could be private
        after(view, WebContext::gone, gone, App.MAIN::post);
        return true;
    }

    /**
     * A page whose renderer went: {@code free}d at once (nothing more is asked of it), and its owner hears of it
     * ({@code gone}) only through {@code later}, the main thread's queue. Since Android 8 all of an app's pages share
     * one renderer, so every page is being told of the same loss: a new page loaded while that goes on could get the
     * dying renderer, or be told too. Posted, its owner carries on once every page has been told.
     */
    static <P> void after(P page, Consumer<P> free, Consumer<P> gone, Consumer<Runnable> later) {
        free.accept(page);
        if (gone == null) return;
        later.accept(() -> {
            try {
                gone.accept(page);
            } catch (RuntimeException e) { // carrying on failed: the page is still dealt with, so the app stays up
                Crashes.warn("Web page: Failed after its renderer went", e);
            }
        });
    }
}

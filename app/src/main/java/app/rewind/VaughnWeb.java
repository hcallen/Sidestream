package app.rewind;

import android.annotation.SuppressLint;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;

import org.json.JSONArray;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Vaughn's list of who's live is only on its website (behind a browser check that plain requests don't pass),
 * so it is read the way a browser reads it: the page opens in an invisible WebView and the channel links are
 * taken from it. Each name is then checked with VaughnSoft's API.
 */
final class VaughnWeb {
    /** Site sections that look like channel names. */
    private static final Set<String> NOT_CHANNELS = new java.util.HashSet<>(java.util.Arrays.asList(
            "browse", "login", "signup", "register", "help", "howto", "about", "terms", "privacy", "tos", "dmca", "contact",
            "search", "settings", "account", "profile", "following", "followers", "home", "news", "blog", "store", "shop",
            "vip", "embed", "chat", "faq", "jobs", "advertise", "partners", "support", "logout", "directory", "live", "app",
            "apps", "download", "mobile", "api", "developer", "developers", "featured", "popular", "new", "random", "all"));

    private VaughnWeb() {
    }

    /**
     * Channel names linked from a vaughn.live page, in page order (waits up to `timeoutMs`). Throws when the page gave
     * none (it always links some, so it didn't load) and when cancelled: neither means that nobody is live.
     */
    @SuppressLint("SetJavaScriptEnabled")
    static List<String> channelNames(String url, long timeoutMs) throws IOException {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>("[]");
        AtomicReference<WebView> holder = new AtomicReference<>();
        String js = "(function(){var o=[];[].slice.call(document.querySelectorAll('a[href]')).forEach(function(a){"
                + "var h=a.getAttribute('href')||'';var m=h.match(/^(?:https?:\\/\\/(?:www\\.)?vaughn\\.live)?\\/([A-Za-z0-9_]{2,40})\\/?$/);"
                + "if(m)o.push(m[1]);});return JSON.stringify(o);})()";
        App.MAIN.post(() -> {
            try {
                WebView w = WebContext.page(new WebView(Provider.app));
                holder.set(w);
                w.getSettings().setMediaPlaybackRequiresUserGesture(true); // nothing plays
                w.getSettings().setBlockNetworkImage(true); // the links are all that's wanted
                w.setWebViewClient(new RewindWebClient(dead -> { // no page to read: no names, as when it can't load
                    holder.compareAndSet(dead, null);
                    done.countDown();
                }) {
                    private boolean looking;

                    @Override
                    public void onPageFinished(WebView view, String u) {
                        if (looking) return; // the page after the browser check: the looks carry on in it
                        looking = true;
                        App.MAIN.postDelayed(() -> look(view), 1500);
                    }

                    /**
                     * Lists are often filled in by script after the page loads, and the browser check can take its time:
                     * looks again until there are names, or the wait is over and the page closed.
                     */
                    private void look(WebView view) {
                        if (holder.get() != view) return;
                        view.evaluateJavascript(js, r -> {
                            if (r != null && !read(r).isEmpty()) {
                                result.set(r);
                                done.countDown();
                            } else App.MAIN.postDelayed(() -> look(view), 3000);
                        });
                    }

                    @Override
                    public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                        if (request.isForMainFrame()) done.countDown(); // no connection: nothing will come
                    }
                });
                w.loadUrl(url);
            } catch (Exception e) {
                done.countDown();
            }
        });
        await(done, timeoutMs, () -> App.MAIN.post(() -> WebContext.destroy(holder.getAndSet(null))));
        return names(result.get());
    }

    /** Waits for the page and then closes it, also when cancelled: that is thrown, rather than read as a page with no names. */
    static void await(CountDownLatch done, long timeoutMs, Runnable close) throws InterruptedIOException {
        try {
            done.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            throw Workers.cancelled();
        } finally {
            close.run();
        }
    }

    /** The channel names in what the page's script handed back; a page that gave none didn't load. */
    static List<String> names(String r) throws IOException {
        List<String> out = read(r);
        if (out.isEmpty()) throw new IOException("Vaughn's page didn't load");
        return out;
    }

    /** The channel names in it, none for a page that has only links to the site's own sections (yet). */
    static List<String> read(String r) {
        Set<String> out = new LinkedHashSet<>();
        try {
            // evaluateJavascript hands back a JSON string holding the JSON list.
            if (r.startsWith("\"")) r = new org.json.JSONTokener(r).nextValue().toString();
            JSONArray a = new JSONArray(r);
            for (int i = 0; i < a.length(); i++) {
                String n = a.optString(i, "").toLowerCase(Locale.ROOT);
                if (!n.isEmpty() && !NOT_CHANNELS.contains(n)) out.add(n);
            }
        } catch (Exception ignored) {
        }
        return new ArrayList<>(out);
    }
}

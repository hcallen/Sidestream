package app.rewind;

import org.json.JSONException;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

final class Http {
    static final String UA = "Sidestream/" + BuildConfig.VERSION_NAME + " (Android TV)";

    private Http() {}

    static final class HttpError extends IOException {
        final int code;
        final String body;

        HttpError(int code, String body) {
            super("HTTP " + code);
            this.code = code;
            this.body = body == null ? "" : body;
        }
    }

    private static HttpURLConnection open(String url, Map<String, String> headers, String method, byte[] body, String contentType) throws IOException {
        return open(url, headers, method, body, contentType, false);
    }

    /**
     * Pictures may come from the disk cache ({@link #installCache}) when their server allows it; everything else
     * (live status, chat, lists) is always fetched fresh.
     */
    private static HttpURLConnection open(String url, Map<String, String> headers, String method, byte[] body, String contentType,
                                          boolean cached) throws IOException {
        String u = url;
        URL origUrl = new URL(url);
        for (int i = 0; i < 6; i++) {
            URL curUrl = new URL(u);
            boolean sameOrigin = origUrl.getProtocol().equalsIgnoreCase(curUrl.getProtocol())
                    && origUrl.getHost().equalsIgnoreCase(curUrl.getHost())
                    && origUrl.getPort() == curUrl.getPort();
            HttpURLConnection c = (HttpURLConnection) curUrl.openConnection();
            try {
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setInstanceFollowRedirects(false);
                c.setUseCaches(cached);
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Accept", "application/json, text/html;q=0.9, */*;q=0.5");
                if (headers != null) {
                    for (Map.Entry<String, String> h : headers.entrySet()) {
                        String k = h.getKey();
                        if (!sameOrigin && k != null && (k.equalsIgnoreCase("Authorization")
                                || k.equalsIgnoreCase("Client-Id") || k.equalsIgnoreCase("Cookie"))) continue;
                        c.setRequestProperty(k, h.getValue());
                    }
                }
                if (body != null) {
                    c.setRequestMethod(method);
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", contentType);
                    try (OutputStream out = c.getOutputStream()) {
                        out.write(body);
                    }
                }
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && body == null) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null) throw new IOException("Redirect without location");
                    u = redirect(curUrl, loc);
                    continue;
                }
                if (code >= 400) {
                    String err = "";
                    try (InputStream in = c.getErrorStream()) {
                        if (in != null) err = readAll(in, 64 * 1024, -1).toString("UTF-8");
                    } catch (IOException ignored) {
                    }
                    c.disconnect();
                    throw new HttpError(code, err);
                }
                return c;
            } catch (IOException e) {
                c.disconnect();
                throw e;
            }
        }
        throw new IOException("Too many redirects");
    }

    /** A response over the size asked for. */
    static final class TooLarge extends IOException {
        TooLarge() {
            super("Response too large");
        }
    }

    /**
     * The response body. A connection read to the end and closed goes back to the pool, so the next request to
     * that host skips the TLS handshake (chat polls twice a second; emote pictures come in hundreds): it's only
     * torn down when reading fails.
     */
    private static byte[] body(HttpURLConnection c, int maxBytes) throws IOException {
        boolean ok = false;
        try (InputStream in = c.getInputStream()) {
            byte[] b = readAll(in, maxBytes, c.getContentLength()).toByteArray();
            ok = true;
            countChat(c, b.length);
            return b;
        } finally {
            if (!ok) c.disconnect();
        }
    }

    /** Chat messages, emotes and badges, by where they come from (for "Data used"). */
    private static final java.util.regex.Pattern CHAT_URL = java.util.regex.Pattern.compile(
            "^https?://(?:[^/]*\\.)?(?:7tv\\.io|7tv\\.app|betterttv\\.net|frankerfacez\\.com)/"
                    + "|^https?://comments\\.odysee\\.tv/|static-cdn\\.jtvnw\\.net/(?:emoticons|badges)/|files\\.kick\\.com/(?:emotes|badges)/"
                    + "|kick\\.com/api/v1/chat/|kick\\.com/api/v2/channels/[^/]+/messages|rumble\\.com/chat/"
                    + "|youtube\\.com/(?:live_chat|youtubei/v1/live_chat)|vaughnsoft\\.net/(?:img/emoticons|klipy)/");

    /** A chat download that came over the network (not from the picture cache) counts as chat. */
    private static void countChat(HttpURLConnection c, int n) {
        if (n <= 0) return;
        String src = c.getHeaderField("X-Android-Response-Source");
        if (src != null && src.startsWith("CACHE")) return;
        if (CHAT_URL.matcher(c.getURL().toString()).find()) Stats.chatBytes(n);
    }

    /**
     * Everything up to the end of {@code in}, refused past {@code maxBytes} ({@link TooLarge}). {@code sizeHint} is the
     * length the sender gave (-1: none): the buffer starts at that size, so it isn't copied as it grows. Handed back as
     * the buffer, so text is decoded straight from it ({@code toString("UTF-8")}) without another copy of the bytes.
     */
    static ByteArrayOutputStream readAll(InputStream in, int maxBytes, long sizeHint) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(sizeHint > 0 && sizeHint <= maxBytes ? (int) sizeHint : 8192);
        byte[] buf = new byte[16384];
        int n, total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > maxBytes) throw new TooLarge();
            out.write(buf, 0, n);
        }
        return out;
    }

    static byte[] getBytes(String url, int maxBytes) throws IOException {
        return getBytes(url, maxBytes, null);
    }

    static byte[] getBytes(String url, int maxBytes, Map<String, String> headers) throws IOException {
        return body(open(url, headers, "GET", null, null), maxBytes);
    }

    /** A thumbnail or avatar: from the disk cache when its server says it's still good. */
    static byte[] getImage(String url, int maxBytes) throws IOException {
        return body(open(url, null, "GET", null, null, true), maxBytes);
    }

    /** Keeps pictures between launches (thumbnails and avatars aren't downloaded again each time). */
    static void installCache(java.io.File dir) {
        try {
            if (android.net.http.HttpResponseCache.getInstalled() == null)
                android.net.http.HttpResponseCache.install(dir, CacheLimit.httpBytes());
        } catch (IOException ignored) {
        }
    }

    /** A small file (an emote picture) with short timeouts, so one slow host can't hold chat up. */
    static byte[] getSmall(String url, int maxBytes, int timeoutMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setUseCaches(false); // emotes keep their own pictures on disk
        try {
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setRequestProperty("User-Agent", UA);
            int code = c.getResponseCode();
            if (code >= 400) throw new HttpError(code, "");
            if (c.getContentLengthLong() > maxBytes) throw new TooLarge();
        } catch (IOException e) {
            c.disconnect();
            throw e;
        }
        return body(c, maxBytes);
    }

    /** A feed that stays open and sends lines as things happen (server-sent events); the caller reads and disconnects it. */
    static HttpURLConnection openFeed(String url, int silenceMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setUseCaches(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(silenceMs);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "text/event-stream");
            c.setRequestProperty("Accept-Encoding", "identity"); // packed, lines would wait for each other
            int code = c.getResponseCode();
            if (code != 200) throw new HttpError(code, "");
            return c;
        } catch (IOException e) {
            c.disconnect();
            throw e;
        }
    }

    /** Where a redirect leads; one from a protected (https) address to an open (http) one is refused. */
    static String redirect(URL from, String location) throws IOException {
        URL to = new URL(from, location);
        if ("https".equalsIgnoreCase(from.getProtocol()) && !"https".equalsIgnoreCase(to.getProtocol()))
            throw new IOException("Redirect to an unprotected address refused");
        return to.toString();
    }

    static String getString(String url, Map<String, String> headers) throws IOException {
        return new String(getBytes(url, 12 * 1024 * 1024, headers), StandardCharsets.UTF_8);
    }

    /** Returns a JSONObject or JSONArray. */
    static Object getJson(String url) throws IOException {
        return getJson(url, null);
    }

    static Object getJson(String url, Map<String, String> headers) throws IOException {
        return parse(getString(url, headers));
    }

    static org.json.JSONObject getJsonObject(String url) throws IOException {
        return getJsonObject(url, null);
    }

    /** As {@link #getJsonObject(String)}; {@code cacheInfo} gets the reply's Cache-Control and Age (null when absent). */
    static org.json.JSONObject getCachedJson(String url, String[] cacheInfo) throws IOException {
        HttpURLConnection c = open(url, null, "GET", null, null);
        cacheInfo[0] = c.getHeaderField("Cache-Control");
        cacheInfo[1] = c.getHeaderField("Age");
        Object o = parse(new String(body(c, 12 * 1024 * 1024), StandardCharsets.UTF_8));
        if (o instanceof org.json.JSONObject) return (org.json.JSONObject) o;
        throw new IOException("Unexpected response");
    }

    static org.json.JSONObject getJsonObject(String url, Map<String, String> headers) throws IOException {
        return object(getJson(url, headers));
    }

    /** An answer that has to be a JSON object: anything else is a failure. */
    static org.json.JSONObject object(Object answer) throws IOException {
        if (answer instanceof org.json.JSONObject) return (org.json.JSONObject) answer;
        throw new IOException("Unexpected response");
    }

    /** POSTs a form and returns the JSON reply. */
    static Object postForm(String url, Map<String, String> form) throws IOException {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (b.length() > 0) b.append('&');
            b.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        }
        HttpURLConnection c = open(url, null, "POST", b.toString().getBytes(StandardCharsets.UTF_8), "application/x-www-form-urlencoded");
        return parse(new String(body(c, 1024 * 1024), StandardCharsets.UTF_8));
    }

    /** POSTs JSON and returns the JSON reply (an object). */
    static org.json.JSONObject postJson(String url, org.json.JSONObject json) throws IOException {
        return postJson(url, null, json);
    }

    /** POSTs JSON with these headers and returns the JSON reply (an object). */
    static org.json.JSONObject postJson(String url, Map<String, String> headers, org.json.JSONObject json) throws IOException {
        HttpURLConnection c = open(url, headers, "POST", json.toString().getBytes(StandardCharsets.UTF_8), "application/json");
        Object o = parse(new String(body(c, 4 * 1024 * 1024), StandardCharsets.UTF_8));
        if (o instanceof org.json.JSONObject) return (org.json.JSONObject) o;
        throw new IOException("Unexpected response");
    }

    /** POSTs JSON with these headers and returns the reply as text, unparsed (up to {@code maxBytes}). */
    static String postJsonString(String url, Map<String, String> headers, org.json.JSONObject json, int maxBytes) throws IOException {
        HttpURLConnection c = open(url, headers, "POST", json.toString().getBytes(StandardCharsets.UTF_8), "application/json");
        return new String(body(c, maxBytes), StandardCharsets.UTF_8);
    }

    static org.json.JSONObject postFormObject(String url, Map<String, String> form) throws IOException {
        Object o = postForm(url, form);
        if (o instanceof org.json.JSONObject) return (org.json.JSONObject) o;
        throw new IOException("Unexpected response");
    }

    static Object parse(String s) throws IOException {
        try {
            return new JSONTokener(s).nextValue();
        } catch (JSONException | StackOverflowError e) { // nested without end: bad, and no reason to close the app
            throw new IOException("Bad response");
        }
    }

    static String enc(String s) {
        try {
            return URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }
}

package app.rewind;

import android.content.Context;
import android.os.SystemClock;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/** Anonymous local measurements. No channel, device, or file names leave the app. */
final class Diagnostics {
    private static volatile Diagnostics latest;
    private final long start = SystemClock.uptimeMillis();
    private volatile long init = -1, layout = -1, live = -1, ready = -1;
    private long checkStart;

    static Diagnostics begin() {
        Diagnostics d = new Diagnostics();
        latest = d;
        return d;
    }

    void initialized() {
        init = SystemClock.uptimeMillis() - start;
    }

    void firstLayout() {
        layout = SystemClock.uptimeMillis() - start;
        if (ready >= 0 && ready < layout) ready = layout;
    }

    void checking() {
        if (live < 0) checkStart = SystemClock.uptimeMillis();
    }

    void checked() {
        if (live < 0) live = SystemClock.uptimeMillis() - checkStart;
    }

    /** How long each service took in the most recent check of who's live (-1: it didn't answer). */
    private static final Map<Service, Long> SERVICE_MS = java.util.Collections.synchronizedMap(new java.util.EnumMap<>(Service.class));

    static void serviceChecked(Service s, long ms) {
        SERVICE_MS.put(s, ms);
    }

    void ready() {
        if (ready < 0) ready = SystemClock.uptimeMillis() - start;
    }

    // Elapsed time to the first poll that observes Twitch PLAYING. No stream identifiers.
    private static volatile String twitchPlayback;

    static void twitchPlayed(long ms, boolean reused, boolean retry) {
        String mode = retry ? "Fresh retry" : reused ? "Reused player" : "Fresh player";
        twitchPlayback = I18n.t(mode) + " · " + ms + " ms";
    }

    /**
     * The Diagnostics box: the last start's steps, then the newest Twitch playback and live check (not only the start's).
     * {@code about} gets, for each row's name, the line shown under it saying what it measures.
     */
    static Map<String, String> rows(Map<String, String> about) {
        Map<String, String> rows = new LinkedHashMap<>();
        Diagnostics d = latest;
        if (d != null) {
            timing(rows, about, "App setup", d.init, "From opening Sidestream until its own setup was done");
            timing(rows, about, "First layout", d.layout, "From opening Sidestream until the home screen was first drawn");
            timing(rows, about, "Live check", d.live, "How long the first check of who's live took");
            timing(rows, about, "Remote ready", d.ready, "From opening Sidestream until the home screen answered the remote");
        }
        String playback = twitchPlayback;
        if (playback != null) {
            rows.put(I18n.t("Twitch playback"), playback);
            about.put(I18n.t("Twitch playback"), I18n.t("How long the latest Twitch stream took to start playing"));
        }
        // Each service in the latest check of who's live (they run side by side).
        synchronized (SERVICE_MS) {
            for (Map.Entry<Service, Long> e : SERVICE_MS.entrySet()) {
                String name = I18n.f("%s check", e.getKey().label);
                rows.put(name, e.getValue() < 0 ? I18n.t("No answer") : e.getValue() + " ms");
                about.put(name, I18n.f("How long %s took in the latest check of who's live", e.getKey().label));
            }
        }
        return rows;
    }

    private static void timing(Map<String, String> rows, Map<String, String> about, String label, long ms, String what) {
        about.put(label, what);
        rows.put(label, ms < 0 ? "…" : ms + " ms");
    }

    // ---------------- the device's specs: the phone page's "This TV" and every crash report ----------------

    private static final SpecCache fixedSpecs = new SpecCache();

    /** Cache a single translation of the stable rows. Crash reports must never wait for codec discovery. */
    static final class SpecCache {
        private static final class Snapshot {
            final java.util.Locale language = I18n.locale();
            final Map<String, String> rows;

            Snapshot(java.util.function.Function<Boolean, Map<String, String>> read) {
                rows = read.apply(true);
            }
        }

        private volatile Snapshot snapshot;

        Map<String, String> get(boolean quick, java.util.function.Function<Boolean, Map<String, String>> read) {
            Snapshot known = snapshot;
            if (quick) return known != null && known.language.equals(I18n.locale()) ? known.rows : read.apply(false);
            synchronized (this) {
                if (snapshot == null || !snapshot.language.equals(I18n.locale())) snapshot = new Snapshot(read);
                return snapshot.rows;
            }
        }
    }

    /** Hardware capabilities survive language changes. Only a full lookup initializes this class. */
    private static final class Decoders {
        static final Map<String, Integer> heights = hardwareDecoders();
    }

    /**
     * The TV's specs as {label, value}: model, Android, processor, memory, storage, display, video decoders, web
     * engine, network and Sidestream. {@code quick}: leave out what isn't known yet rather than look it up (in a crash).
     */
    static Map<String, String> specs(Context c, boolean quick) {
        Map<String, String> rows = new LinkedHashMap<>(fixedSpecs.get(quick, full -> fixedSpecs(c, full)));
        // Read each time: matching a stream's frame rate changes the TV's mode while Sidestream runs.
        rows.put("Display", Device.join(Device.display(c), c.getResources().getDisplayMetrics().densityDpi + " dpi"));
        File data = c.getFilesDir();
        rows.put("Storage", I18n.f("%1$s free of %2$s", Stats.bytes(data.getUsableSpace()), Stats.bytes(data.getTotalSpace())));
        rows.put("Network", Device.network(c));
        rows.put("Sidestream", BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")");
        rows.values().removeIf(v -> v == null || v.isEmpty());
        return rows;
    }

    private static Map<String, String> fixedSpecs(Context c, boolean decoders) {
        Map<String, String> rows = new LinkedHashMap<>();
        rows.put("Model", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL + " (" + android.os.Build.DEVICE + ")");
        rows.put("Android", android.os.Build.VERSION.RELEASE + " · API " + android.os.Build.VERSION.SDK_INT
                + (android.os.Build.VERSION.SECURITY_PATCH.isEmpty() ? "" : " · " + I18n.f("security patch %s", android.os.Build.VERSION.SECURITY_PATCH)));
        String soc = android.os.Build.VERSION.SDK_INT >= 31 && !android.os.Build.SOC_MODEL.equals(android.os.Build.UNKNOWN)
                ? android.os.Build.SOC_MANUFACTURER + " " + android.os.Build.SOC_MODEL : android.os.Build.HARDWARE;
        rows.put("Processor", Device.join(soc, I18n.f("%s cores", String.valueOf(Runtime.getRuntime().availableProcessors())),
                android.os.Build.SUPPORTED_ABIS.length > 0 ? android.os.Build.SUPPORTED_ABIS[0] : ""));
        android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            android.app.ActivityManager.MemoryInfo mem = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mem);
            rows.put("Memory", Device.join(Stats.bytes(mem.totalMem), I18n.f("Sidestream may use %s", Stats.bytes(Runtime.getRuntime().maxMemory())),
                    am.isLowRamDevice() ? I18n.t("Low-memory device") : ""));
        }
        if (decoders) rows.put("Video decoders", videoDecoders(Decoders.heights));
        try {
            android.content.pm.PackageInfo web = androidx.webkit.WebViewCompat.getCurrentWebViewPackage(c);
            if (web != null) rows.put("Web engine", web.packageName + " " + web.versionName);
        } catch (RuntimeException ignored) {
        }
        return rows;
    }

    /** The codecs Sidestream's streams use, with the tallest picture each hardware decoder takes. */
    private static final String[][] CODECS = {{"video/avc", "H.264"}, {"video/hevc", "H.265"}, {"video/x-vnd.on2.vp9", "VP9"}, {"video/av01", "AV1"}};

    /** {codec name, tallest height} of the TV's hardware video decoders, in {@link #CODECS} order. */
    private static Map<String, Integer> hardwareDecoders() {
        Map<String, Integer> tallest = new LinkedHashMap<>();
        try {
            for (android.media.MediaCodecInfo info : new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (info.isEncoder() || !hardware(info)) continue;
                for (String[] codec : CODECS) {
                    for (String type : info.getSupportedTypes()) {
                        if (!type.equalsIgnoreCase(codec[0])) continue;
                        int h = info.getCapabilitiesForType(type).getVideoCapabilities().getSupportedHeights().getUpper();
                        Integer was = tallest.get(codec[1]);
                        if (was == null || h > was) tallest.put(codec[1], h);
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }
        Map<String, Integer> ordered = new LinkedHashMap<>();
        for (String[] codec : CODECS) if (tallest.containsKey(codec[1])) ordered.put(codec[1], tallest.get(codec[1]));
        return ordered;
    }

    private static boolean hardware(android.media.MediaCodecInfo info) {
        if (android.os.Build.VERSION.SDK_INT >= 29) return info.isHardwareAccelerated();
        String n = info.getName().toLowerCase(java.util.Locale.ROOT);
        return !n.startsWith("omx.google.") && !n.startsWith("c2.android.") && !n.contains(".sw.");
    }

    /** "H.264 up to 2160p · H.265 up to 2160p"; "None in hardware" when there are none. */
    static String videoDecoders(Map<String, Integer> tallest) {
        if (tallest.isEmpty()) return I18n.t("None in hardware");
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Integer> e : tallest.entrySet()) {
            if (b.length() > 0) b.append(" · ");
            b.append(I18n.f("%1$s up to %2$s", e.getKey(), standard(e.getValue()) + "p"));
        }
        return b.toString();
    }

    private static final int[] HEIGHTS = {4320, 2160, 1440, 1080, 720, 576, 480, 360};

    /** A decoder's limit as the picture size it plays: 2176 (rounded up to its blocks) is 2160p, 4096 is still 2160p. */
    static int standard(int height) {
        for (int h : HEIGHTS) if (height >= h) return h;
        return height;
    }

    /** Built on a worker thread by both History screens. Values are sizes on disk. */
    static final class Storage {
        final Map<String, String> rows = new LinkedHashMap<>();
        long cache;

        Storage() {
            Context c = Provider.app;
            File root = c.getCacheDir();
            long images = 0, web = 0, other = 0;
            File[] files = root.listFiles();
            if (files != null) for (File f : files) {
                long bytes = CacheLimit.bytesIn(f);
                switch (f.getName()) {
                    case "http": case "emotes": case "left": images += bytes; break;
                    case "WebView": web += bytes; break;
                    default: other += bytes;
                }
            }
            cache = images + web + other;
            rows.put("Cache", Stats.bytes(cache) + " / " + CacheLimit.label(CacheLimit.maxMb()));
            rows.put("Pictures and emotes", Stats.bytes(images));
            rows.put("Web pages", Stats.bytes(web));
            rows.put("Other cache", Stats.bytes(other));
            File prefs = new File(c.getDataDir(), "shared_prefs");
            rows.put("History and stats", Stats.bytes(new File(prefs, "progress.xml").length() + new File(prefs, "stats.xml").length()));
            rows.put("Follows and settings", Stats.bytes(new File(prefs, "follows.xml").length() + new File(prefs, "settings.xml").length()));
            rows.put("Free space", Stats.bytes(root.getUsableSpace()));
        }
    }

    /**
     * The device now, for the Device status panel: its state, then {label, value} rows. Sidestream's CPU share and download
     * rate compare with the sample before, so they show from the second sample on. Rows the TV can't tell are left out.
     */
    static final class Device {
        static final String[] STATES = {"Normal", "Warm", "Low on memory", "Hot"};
        static final int[] STATE_COLORS = {Ui.ACCENT, Ui.LOADING, Ui.WAIT, 0xFFFF7878};
        private long cpuMs = -1, cpuAt, rx = -1, rxAt, storageAt = -1;
        /** The TV refused /proc/loadavg once: not asked again (each refusal is logged by the system). */
        private static volatile boolean noLoad;
        private String storage = "";
        int state;
        final Map<String, String> rows = new LinkedHashMap<>();

        void sample(Context c) {
            rows.clear();
            long now = SystemClock.uptimeMillis();
            int cores = Runtime.getRuntime().availableProcessors();
            android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mem = new android.app.ActivityManager.MemoryInfo();
            if (am != null) am.getMemoryInfo(mem);
            int thermal = -1;
            float headroom = Float.NaN;
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.os.PowerManager pm = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
                if (pm != null) thermal = pm.getCurrentThermalStatus();
                // How near the TV is to slowing itself down (1 = there); its temperatures themselves aren't open to apps.
                if (pm != null && android.os.Build.VERSION.SDK_INT >= 30) headroom = pm.getThermalHeadroom(0);
            }
            state = state(mem.lowMemory, thermal);

            rows.put("Device", android.os.Build.MODEL + " · Android " + android.os.Build.VERSION.RELEASE);
            long cpu = android.os.Process.getElapsedCpuTime();
            int share = cpuMs < 0 ? -1 : cpuPercent(cpu - cpuMs, now - cpuAt, cores);
            cpuMs = cpu;
            cpuAt = now;
            String avg = noLoad ? null : read("/proc/loadavg");
            if (avg == null) noLoad = true;
            String load = load(avg, cores);
            rows.put("CPU", join(share < 0 ? "" : share + "%", load, I18n.f("%s cores", String.valueOf(cores))));
            long rss = vmRss(read("/proc/self/status"));
            rows.put("Memory", join(rss > 0 ? I18n.f("Using %s", Stats.bytes(rss)) : "",
                    mem.totalMem > 0 ? I18n.f("%1$s free of %2$s", Stats.bytes(mem.availMem), Stats.bytes(mem.totalMem)) : ""));
            Runtime rt = Runtime.getRuntime();
            rows.put("Java heap", I18n.f("%1$s of %2$s", Stats.bytes(rt.totalMemory() - rt.freeMemory()), Stats.bytes(rt.maxMemory())));
            long got = android.net.TrafficStats.getUidRxBytes(android.os.Process.myUid());
            String down = rx < 0 || got < 0 ? "" : I18n.f("%s down", rate(got - rx, now - rxAt));
            rx = got;
            rxAt = now;
            rows.put("Network", join(network(c), down));
            if (storageAt < 0 || now - storageAt > 30_000) { // free space barely moves: looked up every half minute
                storage = I18n.f("%s free", Stats.bytes(c.getFilesDir().getUsableSpace()));
                storageAt = now;
            }
            rows.put("Storage", storage);
            rows.put("Display", display(c));
            if (thermal >= 0) rows.put("Heat", join(I18n.t(heat(thermal)), nearLimit(headroom)));
            rows.values().removeIf(String::isEmpty);
        }

        /** Worst first: too hot, low on memory, warm, else normal (an index into {@link #STATES}). */
        static int state(boolean lowMemory, int thermal) {
            if (thermal >= 2) return 3;
            if (lowMemory) return 2;
            return thermal == 1 ? 1 : 0;
        }

        /** Android's thermal status (0 none … 6 shutdown) in words. */
        static String heat(int thermal) {
            switch (thermal) {
                case 0: return "Normal";
                case 1: return "Warm";
                case 2: return "Hot";
                case 3: return "Very hot";
                default: return "Too hot";
            }
        }

        /** Thermal headroom (0 cool … 1 at the point the TV slows itself down) as "48% of its limit"; "" when the TV can't tell. */
        static String nearLimit(float headroom) {
            if (Float.isNaN(headroom) || headroom <= 0) return "";
            return I18n.f("%s of its limit", Math.min(999, Math.round(headroom * 100)) + "%");
        }

        /** Sidestream's share of all the cores (0–100) over a span: {@code cpuMs} of CPU time in {@code wallMs}; -1 for no span. */
        static int cpuPercent(long cpuMs, long wallMs, int cores) {
            if (wallMs <= 0 || cpuMs < 0 || cores <= 0) return -1;
            return (int) Math.min(100, Math.round(100.0 * cpuMs / ((double) wallMs * cores)));
        }

        /** "Load 6.7" from /proc/loadavg's first number (the last minute's), or "" when it can't be read. */
        static String load(String loadavg, int cores) {
            if (loadavg == null) return "";
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*(\\d+(?:\\.\\d+)?)\\s").matcher(loadavg);
            return m.find() ? I18n.f("Load %s", String.format(java.util.Locale.ROOT, "%.1f", Double.parseDouble(m.group(1)))) : "";
        }

        /** The memory the app holds now (its resident set), from /proc/self/status; 0 when it isn't there. */
        static long vmRss(String status) {
            if (status == null) return 0;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^VmRSS:\\s+(\\d+)\\s+kB").matcher(status);
            return m.find() ? Long.parseLong(m.group(1)) * 1024 : 0;
        }

        /** {@code bytes} over {@code ms} as "6.4 Mbps", "320 kbps". */
        static String rate(long bytes, long ms) {
            if (ms <= 0 || bytes < 0) return "";
            double kbps = bytes * 8.0 / ms; // bits per ms = kbit/s
            return kbps >= 1000 ? String.format(java.util.Locale.ROOT, "%.1f Mbps", kbps / 1000) : String.format(java.util.Locale.ROOT, "%.0f kbps", kbps);
        }

        /** The parts that have something, " · " between. */
        static String join(String... parts) {
            StringBuilder b = new StringBuilder();
            for (String p : parts) {
                if (p == null || p.isEmpty()) continue;
                if (b.length() > 0) b.append(" · ");
                b.append(p);
            }
            return b.toString();
        }

        static String network(Context c) {
            try {
                android.net.ConnectivityManager cm = (android.net.ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
                android.net.NetworkCapabilities n = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
                if (n == null) return I18n.t("Not connected");
                if (n.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)) return I18n.t("Ethernet");
                if (n.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) {
                    int dbm = android.os.Build.VERSION.SDK_INT >= 29 ? n.getSignalStrength() : Integer.MIN_VALUE;
                    return dbm > -127 && dbm < 0 ? "Wi-Fi · " + dbm + " dBm" : "Wi-Fi";
                }
                return I18n.t("Connected");
            } catch (RuntimeException e) {
                return "";
            }
        }

        static String display(Context c) {
            android.view.WindowManager wm = (android.view.WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return "";
            android.view.Display d = wm.getDefaultDisplay();
            android.view.Display.Mode m = d.getMode();
            return m.getPhysicalWidth() + "×" + m.getPhysicalHeight() + " · " + Math.round(d.getRefreshRate()) + " Hz";
        }

        /** A small file's text, or null when the app may not read it. */
        private static String read(String path) {
            try (java.io.FileInputStream in = new java.io.FileInputStream(path)) {
                byte[] b = new byte[4096];
                int n = in.read(b);
                return n <= 0 ? null : new String(b, 0, n, java.nio.charset.StandardCharsets.UTF_8);
            } catch (Exception e) {
                return null;
            }
        }
    }
}

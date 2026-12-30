package app.rewind;

import android.content.Context;

import java.util.LinkedHashMap;
import java.util.Map;

/** What this TV is, for the website's Diagnostics page and every crash report: its labels in English, as all of a report is. */
final class TvSpecs {
    private TvSpecs() {
    }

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
     * The TV as {label, value}: Sidestream's version, the device, its build, chip, memory, screen, video decoders, web
     * engine, network and storage, in English as every report is. {@code quick}: leave out what isn't known yet rather
     * than look it up (in a crash).
     */
    static Map<String, String> specs(Context c, boolean quick) {
        Map<String, String> rows = new LinkedHashMap<>(fixedSpecs.get(quick, full -> fixedSpecs(c, full)));
        // Read each time: matching a stream's frame rate changes the TV's mode while Sidestream runs.
        android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
        String output = Diagnostics.Device.display(c);
        rows.put("Screen", m.widthPixels + "×" + m.heightPixels + ", density " + m.densityDpi + (output.isEmpty() ? "" : ", output " + output));
        rows.put("Network", Diagnostics.Device.network(c));
        for (String memory : new String[]{"App memory", "TV memory", "Low-memory device"}) { // below what never changes
            String known = rows.remove(memory);
            if (known != null) rows.put(memory, known);
        }
        rows.put("Free storage", Stats.bytes(c.getFilesDir().getUsableSpace()) + " of " + Stats.bytes(c.getFilesDir().getTotalSpace()));
        rows.values().removeIf(v -> v == null || v.isEmpty());
        return rows;
    }

    /** Settings worth knowing with a report: what plays, how, and how often it checks. Nothing personal. */
    private static final String[] TOLD = {"language", "maxQuality", "mvQuality", "lowMemory", "captions", "evenVolume", "autoRecover", "liveCheckSec", "liveChat", "chatPosition"};

    /** {@link #specs} with the memory as it is now and the settings: "This TV" on the website and in the download. */
    static Map<String, String> system(Context c) {
        Map<String, String> rows = specs(c, false);
        Runtime r = Runtime.getRuntime();
        rows.put("App memory", Stats.bytes(r.totalMemory() - r.freeMemory()) + " of " + Stats.bytes(r.maxMemory()));
        android.app.ActivityManager.MemoryInfo mem = memory(c);
        if (mem != null) rows.put("TV memory", Stats.bytes(mem.availMem) + " free of " + Stats.bytes(mem.totalMem) + (mem.lowMemory ? " (low)" : ""));
        rows.put("Settings", settings(c.getSharedPreferences("settings", Context.MODE_PRIVATE).getAll()));
        return rows;
    }

    /** "language=auto maxQuality=default …": each as saved, "default" where it was never changed. */
    static String settings(Map<String, ?> saved) {
        StringBuilder b = new StringBuilder();
        for (String key : TOLD) b.append(b.length() == 0 ? "" : " ").append(key).append('=').append(saved.containsKey(key) ? saved.get(key) : "default");
        return b.toString();
    }

    /** One "Label: value" per line, as plain text (owner, 2026-12-29: "make it just text like worldtv has it"). */
    static String text(Map<String, String> rows) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> r : rows.entrySet()) b.append(r.getKey()).append(": ").append(r.getValue()).append('\n');
        return b.toString();
    }

    /** The TV's memory as it is now, or null. */
    static android.app.ActivityManager.MemoryInfo memory(Context c) {
        android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return null;
        android.app.ActivityManager.MemoryInfo mem = new android.app.ActivityManager.MemoryInfo();
        am.getMemoryInfo(mem);
        return mem;
    }

    private static Map<String, String> fixedSpecs(Context c, boolean decoders) {
        Map<String, String> rows = new LinkedHashMap<>();
        rows.put("Sidestream", BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")");
        rows.put("Device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL + " (" + android.os.Build.DEVICE + "), Android "
                + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")");
        rows.put("Build", android.os.Build.DISPLAY + (android.os.Build.VERSION.SECURITY_PATCH.isEmpty() ? "" : ", security patch " + android.os.Build.VERSION.SECURITY_PATCH));
        String soc = android.os.Build.VERSION.SDK_INT >= 31 && !android.os.Build.SOC_MODEL.equals(android.os.Build.UNKNOWN)
                ? android.os.Build.SOC_MANUFACTURER + " " + android.os.Build.SOC_MODEL : android.os.Build.HARDWARE;
        rows.put("Chip", soc + ", " + Runtime.getRuntime().availableProcessors() + " cores, " + String.join(" / ", android.os.Build.SUPPORTED_ABIS));
        android.app.ActivityManager.MemoryInfo mem = memory(c);
        if (mem != null) rows.put("TV memory", Stats.bytes(mem.totalMem));
        android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null && am.isLowRamDevice()) rows.put("Low-memory device", "yes");
        rows.put("App memory", "up to " + Stats.bytes(Runtime.getRuntime().maxMemory()));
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
}

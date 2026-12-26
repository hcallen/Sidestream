package android.os;

/** Android's own, for tests: the player library times its quality choices by it, and the test android.jar only throws. */
public final class SystemClock {
    private SystemClock() {
    }

    /** How long the device has been asleep, for a test to set (and put back): only {@link #elapsedRealtime} counts it. */
    public static volatile long slept;

    public static long elapsedRealtime() {
        return uptimeMillis() + slept;
    }

    public static long uptimeMillis() {
        return System.nanoTime() / 1_000_000;
    }
}

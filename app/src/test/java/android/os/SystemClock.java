package android.os;

/** Android's own, for tests: the player library times its quality choices by it, and the test android.jar only throws. */
public final class SystemClock {
    private SystemClock() {
    }

    public static long elapsedRealtime() {
        return System.nanoTime() / 1_000_000;
    }

    public static long uptimeMillis() {
        return elapsedRealtime();
    }
}

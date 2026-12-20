package android.text;

/** Android's own, for tests: the player library asks it about formats, and the test android.jar only throws. */
public final class TextUtils {
    private TextUtils() {
    }

    public static boolean isEmpty(CharSequence s) {
        return s == null || s.length() == 0;
    }

    public static boolean equals(CharSequence a, CharSequence b) {
        return a == b || a != null && b != null && a.toString().contentEquals(b);
    }
}

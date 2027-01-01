package app.rewind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * What each row on the home screen was last drawn from, so a row that would come out the same isn't built again.
 * Text, numbers and yes/no are compared by what they say (a colour is a new object each time it is asked for);
 * anything else has to be the very same object. A channel's tile is compared by
 * what it shows ({@link #liveLook}, {@link #channelLook}), never by the channel object: every live check brings new
 * ones, and comparing those would build every row again after each check.
 */
final class RowKeys<R> {
    private final Map<R, List<Object>> drawn = new WeakHashMap<>();

    /** {@link #changed}: the row has to be built again whole. Told apart by being this very list (it holds no place). */
    static final List<Integer> ALL = Collections.unmodifiableList(new ArrayList<>(Collections.singletonList(-1)));

    /** Remembers what the row is drawn from now; true when that's what it already shows. */
    boolean same(R row, List<Object> now) {
        return sameList(drawn.put(row, new ArrayList<>(now)), now);
    }

    /**
     * Remembers what a row of tiles is drawn from now: {@code head} (what isn't one of the tiles) and each tile's part,
     * its tag first. {@link #ALL} when it has to be built again (the first time, its head changed, or the tiles are
     * others or in another order); else the places of the tiles that show something else now (none: nothing to do).
     */
    List<Integer> changed(R row, List<Object> head, List<List<Object>> tiles) {
        List<Object> now = new ArrayList<>(tiles.size() + 1);
        now.add(new ArrayList<>(head));
        for (List<Object> t : tiles) now.add(new ArrayList<>(t));
        List<Object> was = drawn.put(row, now);
        if (was == null || was.size() != now.size() || !(was.get(0) instanceof List) || !sameList((List<?>) was.get(0), head)) return ALL;
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < tiles.size(); i++) {
            Object w = was.get(i + 1);
            List<Object> t = tiles.get(i);
            if (!(w instanceof List) || ((List<?>) w).isEmpty() || t.isEmpty() || !sameItem(((List<?>) w).get(0), t.get(0))) return ALL;
            if (!sameList((List<?>) w, t)) out.add(i);
        }
        return out;
    }

    /** The row was emptied or filled with something else. */
    void forget(R row) {
        drawn.remove(row);
    }

    private static boolean sameList(List<?> was, List<?> now) {
        if (was == null || was.size() != now.size()) return false;
        for (int i = 0; i < now.size(); i++) if (!sameItem(was.get(i), now.get(i))) return false;
        return true;
    }

    static boolean sameItem(Object a, Object b) {
        return a == b || (a instanceof String || a instanceof Number || a instanceof Boolean) && a.equals(b);
    }

    /**
     * Everything a live channel's tile shows ({@link Ui#liveCard}): its picture, title, name, category, the
     * numbers beside them ({@code details}: viewers and how long it's been on) and "In progress" ({@code started}). Its tag first.
     */
    static List<Object> liveLook(Channel c, String details, boolean started) {
        List<Object> out = new ArrayList<>();
        Collections.addAll(out, "c:" + c.key(), "live", c.thumbUrl(), c.liveTitle, J.first(c.name, c.login), c.liveCategory, details, started ? "started" : "");
        return out;
    }

    /**
     * Everything a channel's round tile shows ({@link Ui#channelCard}): its picture, name and live ring, the line
     * under it ({@code status}) and "In progress" ({@code started}). Its tag first.
     */
    static List<Object> channelLook(Channel c, String status, boolean started) {
        List<Object> out = new ArrayList<>();
        Collections.addAll(out, "c:" + c.key(), c.live ? "live" : "", c.avatar, c.name, status, started ? "started" : "");
        return out;
    }
}

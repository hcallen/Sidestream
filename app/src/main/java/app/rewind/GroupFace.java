package app.rewind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** What a group's row on the Groups screen shows: what it holds, how many are live, and the first of its channels and categories by their pictures. */
final class GroupFace {
    /** The most faces in front of what a group's row says, in Change stream's too. */
    static final int FACES = 3;

    final String name;
    /** "12 channels · 1 category · 3 live". */
    final String says;
    /** {name, picture} each, in the group's own order. */
    final String[][] faces;

    /** {@code rows}: the group's channels and categories, in its order ({@link GroupSort#withCategories}); {@code picture}: each one's. */
    GroupFace(String name, List<Channel> rows, Function<Channel, String> picture) {
        this.name = name;
        int channels = 0, live = 0;
        for (Channel c : rows) {
            if (GroupSort.category(c) != null) continue;
            channels++;
            if (c.live) live++;
        }
        String holds = Store.holds(channels, rows.size() - channels);
        says = live == 0 ? holds : holds + " · " + I18n.f("%s live", String.valueOf(live));
        faces = faces(rows, picture);
    }

    /** The first few of them, {name, picture} each. */
    static String[][] faces(List<Channel> who, Function<Channel, String> picture) {
        String[][] out = new String[Math.min(FACES, who.size())][];
        for (int i = 0; i < out.length; i++) out[i] = new String[]{who.get(i).name, picture.apply(who.get(i))};
        return out;
    }

    /** A channel's picture where there is room for a wide one: its live stream's, else its last stream's, else its own. */
    static String picture(Channel c, Map<String, List<Video>> videos) {
        if (c.live && !c.thumbUrl().isEmpty()) return c.thumbUrl();
        Video last = c.live ? null : GroupSort.latest(c, videos);
        return last != null && !last.thumb.isEmpty() ? last.thumb : c.avatar;
    }

    /** Everything the row shows, its tag first: the same again isn't drawn again ({@link RowKeys#changed}). */
    List<Object> look() {
        List<Object> out = new ArrayList<>();
        Collections.addAll(out, tag(name), says);
        for (String[] f : faces) Collections.addAll(out, f[0], f[1]);
        return out;
    }

    static String tag(String name) {
        return "g:" + name;
    }
}

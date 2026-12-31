package app.rewind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** What a group's card on the Groups screen shows: up to three of its pictures, its services, what it holds and how many are live. */
final class GroupFace {
    /** The most pictures and service icons a card has room for. */
    static final int PICTURES = 3, ICONS = 4;

    final String name;
    /** "12 channels · 1 category". */
    final String holds;
    /** How many of its channels are live. */
    final int live;
    /** Somebody is live in it, in one of its categories too: the others' cards are dimmed. */
    final boolean lit;
    final List<Service> services = new ArrayList<>();
    /** In the group's own order. */
    final List<Picture> pictures = new ArrayList<>();

    static final class Picture {
        /** Its address ("": none), and whose it is. */
        final String url, name;
        /** Of a stream, so 16:9 whatever its file is: YouTube's has black bars above and below, which are cut off. */
        final boolean stream;

        Picture(String url, String name, boolean stream) {
            this.url = url;
            this.name = name;
            this.stream = stream;
        }
    }

    /** {@code rows}: the group's channels and categories, in its order ({@link GroupSort#withCategories}); {@code art}: its categories' pictures. */
    GroupFace(String name, List<Channel> rows, Map<String, String> art, Map<String, List<Video>> videos) {
        this.name = name;
        int channels = 0, live = 0;
        boolean lit = false;
        for (Channel c : rows) {
            String cat = GroupSort.category(c);
            lit |= c.live;
            if (cat == null) {
                channels++;
                if (c.live) live++;
            }
            if (!services.contains(c.service)) services.add(c.service);
            if (pictures.size() == PICTURES) continue;
            String url = cat == null ? picture(c, videos) : J.first(art.get(cat), "");
            pictures.add(new Picture(url, c.name, cat == null && !url.equals(c.avatar)));
        }
        services.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
        this.holds = Store.holds(channels, rows.size() - channels);
        this.live = live;
        this.lit = lit;
    }

    /** A channel's picture where there is room for a wide one: its live stream's, else its last stream's, else its own. */
    static String picture(Channel c, Map<String, List<Video>> videos) {
        if (c.live && !c.thumbUrl().isEmpty()) return c.thumbUrl();
        Video last = c.live ? null : GroupSort.latest(c, videos);
        return last != null && !last.thumb.isEmpty() ? last.thumb : c.avatar;
    }

    /** Everything the card shows, its tag first: the same again isn't drawn again ({@link RowKeys#changed}). */
    List<Object> look() {
        List<Object> out = new ArrayList<>();
        Collections.addAll(out, tag(name), holds, live, lit);
        for (Service s : services) out.add(s.name());
        for (Picture p : pictures) Collections.addAll(out, p.url, p.name);
        return out;
    }

    static String tag(String name) {
        return "g:" + name;
    }
}

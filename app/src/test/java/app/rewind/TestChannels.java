package app.rewind;

import java.util.ArrayList;
import java.util.List;

/** Channels for tests that list live streams, and the ids of a list of them: made the same way everywhere. */
final class TestChannels {
    private TestChannels() {
    }

    /** A live channel called by its id, in a category ("": none), with this many watching. */
    static Channel live(Service s, String id, String category, long viewers) {
        Channel c = new Channel();
        c.service = s;
        c.id = id;
        c.name = id;
        c.live = true;
        c.liveCategory = category;
        c.viewers = viewers;
        return c;
    }

    static Channel live(Service s, String id, long viewers) {
        return live(s, id, "", viewers);
    }

    static List<String> ids(List<Channel> list) {
        List<String> out = new ArrayList<>();
        for (Channel c : list) out.add(c.id);
        return out;
    }
}

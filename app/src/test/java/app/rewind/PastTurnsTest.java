package app.rewind;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

/** Past streams asks 16 followed channels per load; with more follows they take turns, and earlier answers stay in the row. */
public class PastTurnsTest {
    private static List<String> names(String prefix, int n) {
        List<String> l = new ArrayList<>();
        for (int i = 0; i < n; i++) l.add(prefix + i);
        return l;
    }

    @Test
    public void oneFromEachServiceInTurn() {
        int[] start = {0, 0};
        List<String> got = MainActivity.takeTurns(Arrays.asList(names("k", 3), names("t", 30)), start, 8);
        // k0 t0 k1 t1 k2 t2, then Kick has run out and Twitch takes the rest of the places.
        assertEquals(Arrays.asList("k0", "t0", "k1", "t1", "k2", "t2", "t3", "t4"), got);
        assertArrayEquals(new int[]{0, 5}, start); // Kick went all the way round; Twitch carries on at t5
    }

    /** Thirty channels on one service: every one is asked within two loads, none twice in one. */
    @Test
    public void everyChannelGetsItsTurn() {
        List<List<String>> lists = Collections.singletonList(names("t", 30));
        int[] start = {0};
        Set<String> asked = new HashSet<>();
        List<String> first = MainActivity.takeTurns(lists, start, MainActivity.PAST_CHANNELS);
        List<String> second = MainActivity.takeTurns(lists, start, MainActivity.PAST_CHANNELS);
        assertEquals(16, new HashSet<>(first).size());
        assertEquals(16, new HashSet<>(second).size());
        asked.addAll(first);
        asked.addAll(second);
        assertEquals(30, asked.size());
        assertEquals("t16", second.get(0));
        assertEquals("t1", second.get(15)); // wrapped round after t29
    }

    @Test
    public void fewFollowsAreAllAskedEveryTime() {
        int[] start = {2};
        assertEquals(Arrays.asList("a2", "a0", "a1"), MainActivity.takeTurns(Collections.singletonList(names("a", 3)), start, 16));
        assertArrayEquals(new int[]{2}, start);
        assertEquals(Collections.emptyList(), MainActivity.takeTurns(Collections.singletonList(new ArrayList<String>()), new int[]{0}, 16));
    }

    private static Video video(String title) {
        Video v = new Video();
        v.title = title;
        return v;
    }

    /** Channels not asked this time keep the streams found last time; unfollowed ones are dropped. */
    @Test
    public void channelsNotAskedKeepTheirStreams() {
        Map<String, List<Video>> cache = new HashMap<>();
        Map<String, Long> retry = new HashMap<>();
        cache.put("kick:a", Collections.singletonList(video("A old")));
        cache.put("kick:gone", Collections.singletonList(video("unfollowed")));
        List<Video> all = MainActivity.keepLoaded(cache, retry, Arrays.asList("kick:a", "kick:b"),
                Collections.singletonList("kick:b"), Collections.singletonList(Collections.singletonList(video("B new"))), 1000);
        Set<String> titles = new HashSet<>();
        for (Video v : all) titles.add(v.title);
        assertEquals(new HashSet<>(Arrays.asList("A old", "B new")), titles);
        assertTrue(!cache.containsKey("kick:gone"));
    }

    /**
     * Thirty follows, 16 asked a load: on the second turn, the next load is due five minutes after it, not at once
     * because the channels asked the first time are already past their five minutes.
     */
    @Test
    public void theNextLoadWaitsForTheChannelsJustAsked() {
        Map<String, List<Video>> cache = new HashMap<>();
        Map<String, Long> retry = new HashMap<>();
        List<String> all = names("twitch:c", 30);
        long t0 = 1_000_000L, five = 300_000L;
        List<String> first = all.subList(0, 16), second = new ArrayList<>(all.subList(16, 30));
        second.addAll(all.subList(0, 2));
        List<List<Video>> answers = new ArrayList<>();
        for (int i = 0; i < 16; i++) answers.add(Collections.singletonList(video("v" + i)));
        MainActivity.keepLoaded(cache, retry, all, first, answers, t0);
        long t1 = t0 + five; // the second turn, five minutes later
        MainActivity.keepLoaded(cache, retry, all, second, answers, t1);
        assertEquals(t1 + five, MainActivity.earliest(retry, second, -1));
        // Over every channel it would be the first round's time, already gone by: a reload at every check.
        assertEquals(t0 + five, MainActivity.earliest(retry, -1));
    }

    /** Follows are grouped by service in the services' own order, each keeping its follows in the order given. */
    @Test
    public void followsGroupedByService() {
        List<Store.Followed> list = new ArrayList<>();
        String[][] given = {{"TWITCH", "t1"}, {"KICK", "k1"}, {"TWITCH", "t2"}, {"RUMBLE", "r1"}};
        for (String[] g : given) {
            Store.Followed f = new Store.Followed();
            f.service = Service.valueOf(g[0]);
            f.id = g[1];
            list.add(f);
        }
        Map<Service, List<Store.Followed>> by = LiveState.byService(list, null, s -> true);
        assertEquals(Arrays.asList(Service.KICK, Service.RUMBLE, Service.TWITCH), new ArrayList<>(by.keySet()));
        assertEquals("t1", by.get(Service.TWITCH).get(0).id);
        assertEquals("t2", by.get(Service.TWITCH).get(1).id);
    }
}

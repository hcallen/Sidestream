package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The lists a clean-up opens on the TV (owner, 2026-12-29: "have a way to see all the channels that it couldn't tell if
 * they have streamed and also have hold down ok on the resulting list to unfollow the channel"; "make sure the clean up
 * on the website and inside the app have feature parity").
 */
public class CleanUpTest {
    private static Channel channel(String id) {
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = id;
        c.name = id;
        return c;
    }

    private static List<Sheet.Row> rows(CleanUp list) {
        List<Sheet.Row> out = new ArrayList<>();
        list.rows(out);
        return out;
    }

    /** Each row as "title" or "title: value". */
    private static List<String> says(CleanUp list) {
        List<String> out = new ArrayList<>();
        for (Sheet.Row r : rows(list)) out.add(r.title + (r.value == null ? "" : ": " + r.value));
        return out;
    }

    private final Store store = FakePrefs.store(new FakePrefs.App());
    private final Channel a = channel("a"), b = channel("b"), c = channel("c");

    private CleanUp found(Channel... channels) {
        store.followAll(Arrays.asList(a, b, c));
        return new CleanUp(null, store, "Inactive (90 days): 3 channels", Arrays.asList(channels), new HashMap<>());
    }

    @Test public void holdingOkUnfollowsOneAndAgainFollowsItAgain() throws Exception {
        CleanUp list = found(a, b, c);
        assertEquals(Arrays.asList("Unfollow 3 channels", "✕  Close", "a", "b", "c"), says(list));
        for (Sheet.Row r : rows(list).subList(2, 5)) assertNotNull("each channel can be held", r.hold);
        list.follow(b);
        assertTrue(store.isFollowed(a) && !store.isFollowed(b) && store.isFollowed(c));
        assertEquals("it stays on the list, in its place", Arrays.asList("Unfollow 2 channels", "✕  Close", "a", "b: Unfollowed", "c"), says(list));
        list.follow(b);
        assertTrue(store.isFollowed(b));
        assertEquals(Arrays.asList("Unfollow 3 channels", "✕  Close", "a", "b", "c"), says(list));
        for (Sheet.Row r : rows(list).subList(2, 5)) assertTrue("the list stays as it is around it", r.holdStays);
        rows(list).get(4).hold.run();
        assertFalse(store.isFollowed(c));
        rows(list).get(4).hold.run();
        assertTrue(store.isFollowed(c));
        assertTrue(Sources.main("CleanUp").contains("\"OK  choose  ·  Hold OK  unfollow or undo  ·  ◀ or BACK  back\""));
    }

    /** Its page on Following is drawn again when the website changed what is on it: a setting, or a service with its icon there. */
    @Test public void itsPageFollowsTheWebsite() {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        try {
            Store s = FakePrefs.store((FakePrefs.App) Provider.app);
            String at = SettingsActivity.cleanUpHas(s);
            assertEquals("nothing changed, nothing drawn", at, SettingsActivity.cleanUpHas(s));
            for (Service of : SettingGates.services("inactiveDays")) {
                Provider.setShown(of, false);
                assertNotEquals(of.label, at, SettingsActivity.cleanUpHas(s));
                Provider.setShown(of, true);
            }
            assertEquals(at, SettingsActivity.cleanUpHas(s));
            s.setInactiveVideos(!s.inactiveVideos());
            assertNotEquals(at, SettingsActivity.cleanUpHas(s));
        } finally {
            Provider.app = before;
        }
    }

    /** As unticking does on the website. */
    @Test public void aKeptChannelStaysWhenTheRestGoes() throws Exception {
        CleanUp list = found(a, b, c);
        list.kept.add(LiveState.key(b));
        assertEquals(Arrays.asList("Unfollow 2 channels", "✕  Close", "a", "b: Kept", "c"), says(list));
        assertEquals(Arrays.asList(a, c), CleanUp.going(Arrays.asList(a, b, c), store.followedKeys(), list.kept));
        list.unfollowTheRest();
        assertTrue("only the kept one is still followed", !store.isFollowed(a) && store.isFollowed(b) && !store.isFollowed(c));
        store.followAll(Arrays.asList(a, c));
        list.kept.addAll(Arrays.asList(LiveState.key(a), LiveState.key(c)));
        assertNotNull("nobody left to unfollow", rows(list).get(0).off);
    }

    /** "Keep it" goes back to the list, as Back does: closing it lost what was found and who was kept. */
    @Test public void keepItGoesBackToTheList() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("Ui"), "    static Sheet confirm(Activity a, String question, String yes, Runnable run) {"), "\"✕  Keep it\", null, () -> asked[0].wentBack(), false", "return asked[0];");
        ScreensTest.inOrder(Sources.method(Sources.main("Sheet"), "    private void back() {"), "dismiss();", "wentBack();");
    }

    /** Some kept, some gone already: nobody left for "Unfollow", so the row undoes; one more still to go, and it unfollows. */
    @Test public void undoComesOnceNobodyIsLeftToUnfollow() throws Exception {
        CleanUp list = found(a, b, c);
        list.kept.add(LiveState.key(a));
        store.unfollow(b);
        assertEquals(Arrays.asList("Unfollow 1 channel", "✕  Close", "a: Kept", "b: Unfollowed", "c"), says(list));
        store.unfollow(c);
        assertEquals(Arrays.asList("Undo", "✕  Close", "a: Kept", "b: Unfollowed", "c: Unfollowed"), says(list));
        rows(list).get(0).action.run();
        assertTrue(store.isFollowed(b) && store.isFollowed(c));
    }

    /** One press never unfollows them all: the list opens on a channel, and the row asks first, as the website does. */
    @Test public void unfollowingThemAllAsksFirst() throws Exception {
        String code = Sources.main("CleanUp");
        assertTrue(Sources.method(code, "static void show(").contains("quiet.open(quiet.first());"));
        ScreensTest.inOrder(code, "Ui.confirm(a, I18n.f(\"Unfollow %s?\", who), \"Unfollow\", () -> {", "unfollowTheRest();", "open(0);", ".onBack(() -> open(0))");
        assertEquals("where the channels begin", "a", rows(found(a, b)).get(2).title);
        assertTrue("a channel's name isn't translated", rows(found(a, b)).get(2).raw);
    }

    /** A group keeps its channels through an unfollow and its undo. */
    @Test public void undoKeepsTheGroups() throws Exception {
        CleanUp list = found(a, b);
        store.addGroup("Music");
        assertTrue(store.setInGroup("Music", a, true));
        list.unfollowTheRest();
        assertTrue(!store.isFollowed(a));
        rows(list).get(0).action.run();
        assertTrue(store.isFollowed(a));
        assertTrue("still in its group", store.groups().get(0).keys.toString().toLowerCase().contains(LiveState.key(a)));
    }

    /** As the website's Undo does; only for the ones on this list. */
    @Test public void unfollowingThemAllCanBeUndone() throws Exception {
        CleanUp list = found(a, b);
        store.unfollowAll(Arrays.asList(a, b));
        assertEquals(Arrays.asList("Undo", "✕  Close", "a: Unfollowed", "b: Unfollowed"), says(list));
        store.unfollow(c);
        rows(list).get(0).action.run();
        assertTrue(store.isFollowed(a) && store.isFollowed(b));
        assertTrue(!store.isFollowed(c));
        assertEquals(Arrays.asList("Unfollow 2 channels", "✕  Close", "a", "b"), says(list));
    }

    @Test public void theOnesItCouldNotTellForHaveARowOfTheirOwn() throws Exception {
        CleanUp list = found(a);
        list.untold = new CleanUp(null, store, Inactive.untold(2), Arrays.asList(b, c), Collections.emptyMap());
        assertEquals(Arrays.asList("Unfollow 1 channel", "✕  Close", "🔎  Couldn't tell for 2 channels.", "a"), says(list));
        assertEquals(Arrays.asList("Unfollow 2 channels", "✕  Close", "b", "c"), says(list.untold));
        String show = Sources.method(Sources.main("CleanUp"), "static void show(");
        ScreensTest.inOrder(show, "if (found.quiet.isEmpty()) {", "if (untold != null) untold.open(untold.first());", "return;"); // none inactive: straight to them
        assertTrue("the highlight begins on a channel, not on Unfollow", Sources.main("CleanUp").contains("() -> untold.open(untold.first())"));
        assertTrue(Sources.method(Sources.main("SettingsActivity"), "private void findInactive()").contains("CleanUp.show(this, store, days, found, last);"));
    }

    @Test public void eachSaysWhenItWasLastLive() throws Exception {
        store.followAll(Arrays.asList(a, b));
        Map<String, Long> last = new HashMap<>();
        last.put(LiveState.key(a), 0L);
        List<Sheet.Row> rows = rows(new CleanUp(null, store, "", Arrays.asList(a, b), last));
        assertEquals("Never streamed live", rows.get(2).about);
        assertEquals("Last live not known", rows.get(3).about);
        assertNull(rows.get(0).about);
    }

    /** The website's side: which ones they are, shown alone and unticked by a button under what was found. */
    @Test public void theWebsiteShowsThemToo() throws Exception {
        assertTrue(Sources.method(Sources.main("WebFollows"), "static JSONObject inactive()").contains("for (Channel c : found.unknown) unknown.put(c.key());"));
        EmbedTest.runScript("/clean-up.js", Sources.page());
    }
}

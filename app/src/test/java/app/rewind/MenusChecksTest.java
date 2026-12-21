package app.rewind;

import android.app.Activity;
import android.view.View;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

/**
 * "Checking the stream…": OK on a saved live video in Continue watching asks whether it's still live. Opening another
 * menu on that screen before the answer comes (hold OK, MENU, OK on a past stream you've started) is the viewer going on
 * to something else: the late answer must not replace that menu, nor start the first stream.
 */
public class MenusChecksTest {
    private final android.content.Context appBefore = Provider.app;
    @Rule public final TemporaryFolder dir = new TemporaryFolder();
    private Store store;

    @Before public void setUp() {
        FakePrefs.App app = new FakePrefs.App(dir.getRoot());
        Provider.app = app;
        store = FakePrefs.store(app);
    }

    @After public void putBack() {
        Provider.app = appBefore;
        Store.invalidateCaches();
    }

    /** Stops where a menu would be put on screen (the Android views aren't there in these tests). */
    private static final class OpeningMenu extends RuntimeException {
    }

    /** A screen in front with its window focused; {@code content} is what's on it (null: nothing, so no menu). */
    private static class Screen extends Activity {
        View content;
        boolean stopAtMenu;

        @Override public boolean isFinishing() { return false; }
        @Override public boolean isDestroyed() { return false; }
        @Override public boolean hasWindowFocus() { return true; }

        @SuppressWarnings("unchecked")
        @Override public <T extends View> T findViewById(int id) {
            assertEquals(android.R.id.content, id);
            if (stopAtMenu) throw new OpeningMenu();
            return (T) content;
        }
    }

    private static Video video(String id) {
        Video v = new Video();
        v.service = Service.TWITCH;
        v.id = id;
        v.title = "Chess finals";
        v.channelId = "chess";
        v.channelName = "Chess";
        return v;
    }

    @Test public void holdingOkOnAnotherVideoForgetsTheCheck() {
        Screen home = new Screen();
        home.stopAtMenu = true;
        Object ticket = Ui.CHECKING.ask(home, "saved");
        assertThrows(OpeningMenu.class, () -> Ui.videoOptions(home, video("v2"), store, () -> { }));
        assertFalse("the answer would replace the video's options", Ui.CHECKING.answered(home, ticket));
    }

    @Test public void aChannelsMenuForgetsTheCheck() {
        Screen home = new Screen();
        home.stopAtMenu = true;
        Object ticket = Ui.CHECKING.ask(home, "saved");
        Channel c = new Channel();
        c.service = Service.KICK;
        c.id = "music";
        c.name = "Music";
        assertThrows(OpeningMenu.class, () -> Ui.channelSheet(home, store, c, () -> { }));
        assertFalse(Ui.CHECKING.answered(home, ticket));
    }

    @Test public void resumeOrStartOverOnAPastStreamForgetsTheCheck() {
        Video past = video("v3");
        store.save(past, 20 * 60_000L, 60 * 60_000L); // a past stream you've started: OK asks Resume or From the start
        assertTrue(store.get(past).resumable());
        Screen home = new Screen();
        home.stopAtMenu = true;
        Object ticket = Ui.CHECKING.ask(home, "saved");
        assertThrows(OpeningMenu.class, () -> Ui.openFromStart(home, past, store));
        assertFalse(Ui.CHECKING.answered(home, ticket));
    }

    /** Another screen's check is its own: a menu here leaves it be. */
    @Test public void aMenuForgetsOnlyItsOwnScreensCheck() {
        Screen home = new Screen(), other = new Screen();
        home.stopAtMenu = true;
        Object theirs = Ui.CHECKING.ask(other, "saved");
        assertThrows(OpeningMenu.class, () -> Sheet.show(home, "Menu", rows -> { }));
        assertTrue(Ui.CHECKING.answered(other, theirs));
    }

    /**
     * A playing stream's "Watch from the start" is kept by the stream's threads, not the screen, so a menu doesn't
     * forget it: the answer still opens nothing while the player's options are open again.
     */
    @Test public void aStreamsOwnAnswerOpensNothingOverAMenu() throws Exception {
        Screen player = new Screen();
        Object io = new Object();
        assertTrue("nothing open: it opens", Ui.stillOpens(io, Ui.CHECKING.ask(io, "twitch:chess"), player));
        player.content = withMenu();
        assertFalse("the options menu is open again", Ui.stillOpens(io, Ui.CHECKING.ask(io, "twitch:chess"), player));
    }

    /** A screen's content with a menu on top. The menu itself is made without its views, which these tests don't have. */
    private static View withMenu() throws Exception {
        java.lang.reflect.Field f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        f.setAccessible(true);
        Object unsafe = f.get(null);
        Object menu = unsafe.getClass().getMethod("allocateInstance", Class.class).invoke(unsafe, Sheet.class);
        return new FrameLayout(null) {
            @Override public int getChildCount() { return 1; }
            @Override public View getChildAt(int i) { return (View) menu; }
        };
    }

    /** Each check has its own wait on the pill, ended as its answer comes whether or not it still opens. */
    @Test public void eachCheckEndsItsOwnWait() throws Exception {
        String open = Sources.method(Sources.main("Ui"), "static void openVideo(Activity a, Video v, Store store) {");
        ScreensTest.inOrder(open, "Object mine = CHECKING.ask(a, v.key());", "String key = ProgressPill.key(\"open\", mine);",
                "pill.begin(key,", "pill.end(key);", "if (!stillOpens(a, mine, a)) return;", "pill.end(key);", "if (stillOpens(a, mine, a)) tryAgain(a);");
    }
}

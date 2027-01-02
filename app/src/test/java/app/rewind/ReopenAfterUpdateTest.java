package app.rewind;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;

/**
 * An update reopens Sidestream after its own update, or when Sidestream was the app on screen: it never jumps in front of
 * another app.
 */
public class ReopenAfterUpdateTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private static final int NO_RECORD = -1, USER_REQUESTED = 10, ANR = 6, CRASH = 4, NATIVE = 5, LOW_MEMORY = 3;

    @Test public void onlyAnUpdateWhileSidestreamWasOnScreenReopensIt() throws Exception {
        File dir = tmp.newFolder();
        assertFalse("never shown (a fresh install, or updated in the background)", ReopenAfterUpdate.onScreenWhenUpdated(dir, NO_RECORD));
        Files.write(new File(dir, "in-front").toPath(), "4242".getBytes());
        assertTrue("on screen when the update came", ReopenAfterUpdate.onScreenWhenUpdated(dir, NO_RECORD));
        assertTrue("an end Android doesn't count as a fault", ReopenAfterUpdate.onScreenWhenUpdated(dir, USER_REQUESTED));
        assertEquals(4242, ReopenAfterUpdate.inFrontPid(dir));
        ReopenAfterUpdate.mark(dir, false);
        assertFalse("another app in front when the update came: left alone", ReopenAfterUpdate.onScreenWhenUpdated(dir, NO_RECORD));
        assertEquals(-1, ReopenAfterUpdate.inFrontPid(dir));
    }

    @Test public void aRunThatDiedOnScreenDoesNotCountAsOnScreen() throws Exception {
        File dir = tmp.newFolder();
        Files.write(new File(dir, "in-front").toPath(), "4242".getBytes()); // left behind: it never got to say it left
        for (int died : new int[]{ANR, CRASH, NATIVE, LOW_MEMORY})
            assertFalse("ended by " + died + ", then another app was used", ReopenAfterUpdate.onScreenWhenUpdated(dir, died));
    }

    @Test public void itsOwnUpdateReopensItEvenWithTheInstallerInFront() throws Exception {
        File dir = tmp.newFolder();
        long now = System.currentTimeMillis();
        assertFalse(ReopenAfterUpdate.ownUpdate(dir, now));
        ReopenAfterUpdate.updating(dir);
        assertTrue("About & updates started it", ReopenAfterUpdate.ownUpdate(dir, now));
        assertFalse("never finished (the TV turned off at the question): not counted hours later",
                ReopenAfterUpdate.ownUpdate(dir, now + ReopenAfterUpdate.UPDATE_WAITS_MS + 1000));
        ReopenAfterUpdate.notUpdating(dir);
        assertFalse("cancelled or failed", ReopenAfterUpdate.ownUpdate(dir, now));
    }

    @Test public void theMarksFollowSidestreamAndItsUpdates() throws Exception {
        String app = Sources.main("App.java");
        assertTrue("shown", Sources.method(app, "private static void show(Activity a)").contains("ReopenAfterUpdate.mark(a.getFilesDir(), true);"));
        assertTrue("to the background", app.contains("ReopenAfterUpdate.mark(Provider.app.getFilesDir(), false);"));
        assertTrue("a crash closed it", Sources.main("Crashes.java").contains("ReopenAfterUpdate.mark(c.getFilesDir(), false);"));
        String up = Sources.main("Updater.java");
        assertTrue("marked before the installer takes over", up.indexOf("ReopenAfterUpdate.updating(") > 0
                && up.indexOf("ReopenAfterUpdate.updating(") < up.indexOf("session.commit("));
        assertTrue("unmarked when it fails or is cancelled", up.contains("ReopenAfterUpdate.notUpdating("));
    }

    @Test public void asksToBeAllowedOnlyOnTvsThatBlockItAndHaveTheScreen() {
        String tvSettings = "com.android.tv.settings.device.apps.specialaccess.SystemAlertActivity";
        assertTrue("TiVo, Android 12, not allowed: offered", ReopenAfterUpdate.offerAllow(31, false, tvSettings));
        assertTrue("not looked up yet: worth looking up", ReopenAfterUpdate.offerAllow(34, false, null));
        assertFalse("allowed already (Fire TV, Google TV)", ReopenAfterUpdate.offerAllow(34, true, tvSettings));
        assertFalse("Android 9 and earlier open it anyway", ReopenAfterUpdate.offerAllow(28, false, tvSettings));
        assertFalse("no screen for it", ReopenAfterUpdate.offerAllow(31, false, ""));
        assertFalse("Fire OS only has a stand-in", ReopenAfterUpdate.offerAllow(30, false,
                "com.amazon.tv.settings.v2.compliance.CTSDummyIntentHandler"));
    }

    @Test public void aboutAndUpdatesShowsTheRowOnlyWhenItCanWorkAndSettingsCanFindTheScreen() throws Exception {
        String about = Sources.method(Sources.main("SettingsActivity"), "private void about(");
        assertTrue(about.contains("Intent allow = ReopenAfterUpdate.allowScreen(this);"));
        assertTrue(about.contains("if (allow != null) link(\"Open again after updates\""));
        String manifest = Sources.manifest();
        int queries = manifest.indexOf("<queries>");
        assertTrue("Android 11+ only finds the screen when it's declared",
                queries > 0 && manifest.indexOf("android.settings.action.MANAGE_OVERLAY_PERMISSION", queries) > queries);
        assertTrue(manifest.contains("android.permission.SYSTEM_ALERT_WINDOW"));
    }

    /** An install that couldn't be handed over left the mark: for an hour, an update put on another way opened Sidestream over whatever was on. */
    @Test public void anInstallThatFailedLeavesNoMark() throws Exception {
        ScreensTest.inOrder(Sources.main("Updater"), "if (id >= 0 && !committed) {", "ReopenAfterUpdate.notUpdating(app.getFilesDir());", "pi.abandonSession(id);");
    }
}

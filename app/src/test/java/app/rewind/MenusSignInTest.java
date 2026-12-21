package app.rewind;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/**
 * A Twitch sign-in started from the phone page asks Twitch for a code, which on a slow network takes a while. Signing
 * out on the TV meanwhile (on its main thread) must not wait for that answer, and the code it brings is dropped.
 */
public class MenusSignInTest {
    private final android.content.Context appBefore = Provider.app;
    @Rule public final TemporaryFolder dir = new TemporaryFolder();
    private final ExecutorService phone = Executors.newCachedThreadPool();
    private final List<OAuth.DeviceCode> kept = Collections.synchronizedList(new ArrayList<>());

    @Before public void setUp() {
        Provider.app = new FakePrefs.App(dir.getRoot()); // where the code waiting to be entered is kept
    }

    @After public void putBack() throws Exception {
        phone.shutdownNow();
        WebTwitch.cancel();
        Provider.app = appBefore;
    }

    /** A code from Twitch; already expired, so a restart wouldn't take it up again. */
    private static OAuth.DeviceCode code(String user) {
        OAuth.DeviceCode d = new OAuth.DeviceCode();
        d.userCode = user;
        d.deviceCode = "device-" + user;
        d.expiresAt = 1;
        return d;
    }

    /** Twitch answering only once {@code go} is opened; {@code asked} opens as the request goes out. */
    private Future<JSONObject> start(OAuth.DeviceCode answer, CountDownLatch asked, CountDownLatch go) {
        return phone.submit(() -> WebTwitch.start(() -> {
            asked.countDown();
            assertTrue(go.await(10, TimeUnit.SECONDS));
            return answer;
        }, kept::add));
    }

    @Test public void signingOutDoesntWaitForTwitch() throws Exception {
        CountDownLatch asked = new CountDownLatch(1), go = new CountDownLatch(1);
        OAuth.DeviceCode late = code("LATE");
        Future<JSONObject> started = start(late, asked, go);
        assertTrue(asked.await(5, TimeUnit.SECONDS));
        Future<?> signOut = phone.submit(WebTwitch::cancel); // as the TV's Settings does
        signOut.get(2, TimeUnit.SECONDS); // before the fix: waits for Twitch, and times out
        go.countDown();
        JSONObject page = started.get(5, TimeUnit.SECONDS);
        assertEquals("idle", page.getString("state"));
        assertTrue("signed out meanwhile: its code isn't waited for", kept.isEmpty());
        assertTrue("and is let go", late.cancelled);
    }

    @Test public void theLatestStartWins() throws Exception {
        CountDownLatch firstAsked = new CountDownLatch(1), firstGo = new CountDownLatch(1);
        OAuth.DeviceCode first = code("FIRST"), second = code("SECOND");
        Future<JSONObject> one = start(first, firstAsked, firstGo);
        assertTrue(firstAsked.await(5, TimeUnit.SECONDS));
        CountDownLatch open = new CountDownLatch(0);
        start(second, new CountDownLatch(1), open).get(5, TimeUnit.SECONDS); // pressed again; Twitch answers this one first
        firstGo.countDown();
        one.get(5, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList(second), kept);
        assertTrue("the earlier code is let go", first.cancelled);
        assertFalse(second.cancelled);
    }

    @Test public void aStartWithNothingInTheWayIsKept() throws Exception {
        OAuth.DeviceCode d = code("ONLY");
        start(d, new CountDownLatch(1), new CountDownLatch(0)).get(5, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList(d), kept);
        assertFalse(d.cancelled);
    }

    @Test public void twitchFailingSaysSo() throws Exception {
        JSONObject page = WebTwitch.start(() -> {
            throw new java.io.IOException("timed out");
        }, kept::add);
        assertEquals("Couldn't start sign-in: timed out", page.getString("error"));
        assertTrue(kept.isEmpty());
    }
}

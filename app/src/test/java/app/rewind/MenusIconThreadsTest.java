package app.rewind;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.concurrent.ExecutorService;

import static org.junit.Assert.*;

/** Service logos load on the shared picture threads, which end when idle, rather than two threads kept for good. */
public class MenusIconThreadsTest {
    @Test public void keepsNoThreadsOfItsOwn() throws Exception {
        for (Field f : ServiceIcons.class.getDeclaredFields())
            assertFalse(f.getName() + " is a pool of its own",
                    Modifier.isStatic(f.getModifiers()) && ExecutorService.class.isAssignableFrom(f.getType()));
        String icons = Sources.main("ServiceIcons");
        assertTrue(Sources.method(icons, "    private static void loadAsync(Service s, Runnable onReady) {").contains("Workers.IMAGES.execute(() -> {"));
        assertFalse(icons.contains("Executors."));
    }

    /** The shared picture threads don't keep Sidestream running, and end when there's nothing to load. */
    @Test public void theSharedPictureThreadsEndWhenIdle() throws Exception {
        assertTrue(Workers.IMAGES instanceof java.util.concurrent.ThreadPoolExecutor);
        java.util.concurrent.ThreadPoolExecutor p = (java.util.concurrent.ThreadPoolExecutor) Workers.IMAGES;
        assertTrue(p.allowsCoreThreadTimeOut());
        Thread[] t = new Thread[1];
        p.submit(() -> t[0] = Thread.currentThread()).get();
        assertTrue(t[0].isDaemon());
    }
}

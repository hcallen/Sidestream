package app.rewind;

import java.util.Collections;
import java.util.Map;
import java.util.function.Function;
import org.junit.Test;
import static org.junit.Assert.*;

public class SpecCacheTest {
    @Test public void languageChangeRefreshesFixedRowsAndQuickLookupsNeverStartDecoderDiscovery() {
        TvSpecs.SpecCache cache = new TvSpecs.SpecCache();
        int[] full = {0};
        Function<Boolean, Map<String, String>> read = decoders -> {
            if (decoders) full[0]++;
            return Collections.singletonMap("Processor", I18n.t("cores"));
        };
        try {
            I18n.use(Collections.emptyMap(), "en");
            assertEquals("cores", cache.get(true, read).get("Processor"));
            assertEquals(0, full[0]);
            Map<String, String> english = cache.get(false, read);
            assertSame(english, cache.get(false, read));
            assertSame(english, cache.get(true, read));
            assertEquals(1, full[0]);

            I18n.use(Collections.singletonMap("cores", "núcleos"), "es");
            assertEquals("núcleos", cache.get(true, read).get("Processor"));
            assertEquals(1, full[0]);
            assertEquals("núcleos", cache.get(false, read).get("Processor"));
            assertEquals(2, full[0]);
        } finally {
            I18n.use(Collections.emptyMap(), "en");
        }
    }
}

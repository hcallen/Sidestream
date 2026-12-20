package app.rewind;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class CompactChipTest {
    @Test public void focusRevealsNameAndLeavingRestoresIconOnly() {
        CompactChip drawable = new CompactChip("Refresh");
        assertEquals("  Refresh", drawable.display(true));
        assertEquals("", drawable.display(false));
    }
}

package app.rewind;

import org.junit.Test;
import static org.junit.Assert.*;

public class SheetRowTest {
    @Test public void returnTracksTheOpeningRowWhenEarlierOptionsChange() {
        java.util.List<Sheet.Row> rows = java.util.Arrays.asList(
                new Sheet.Row("Groups", null, null, false), new Sheet.Row("Unfollow", null, null, false));
        assertEquals(0, Sheet.returnIndex(rows, "Groups", 1));
        assertEquals(1, Sheet.returnIndex(rows, "Deleted group", 1));
    }

    @Test public void backReturnsOneLevelAtATimeToTheOpeningRow() {
        java.util.List<String> visits = new java.util.ArrayList<>();
        Runnable groups = Sheet.parentAction(visits::add, "Groups", null);
        Runnable sort = Sheet.parentAction(visits::add, "Sort a group", null);
        assertTrue(visits.isEmpty());
        sort.run();
        assertEquals(java.util.Collections.singletonList("Sort a group"), visits);
        groups.run();
        assertEquals(java.util.Arrays.asList("Sort a group", "Groups"), visits);
    }

    @Test public void standalonePickersCloseAndExplicitReturnsTakePrecedence() {
        assertNull(Sheet.parentAction(null, "Add stream", null));
        Runnable explicit = () -> {};
        assertSame(explicit, Sheet.parentAction(title -> fail(title), "Chat", explicit));
    }

    @Test public void dropdownAlignsWithPillWithoutClippingAtScreenEdges() {
        assertEquals(120, Sheet.dropdownLeft(120, 260, 960));
        assertEquals(700, Sheet.dropdownLeft(830, 260, 960));
        assertEquals(0, Sheet.dropdownLeft(-10, 260, 960));
    }

    @Test public void reuseOnlyUnchangedDisplayAndGestureBindings() {
        Sheet.Row before = new Sheet.Row("Jazz", "3", () -> {}, true);
        assertTrue(before.sameView(new Sheet.Row("Jazz", "3", () -> {}, false)));
        assertFalse(before.sameView(new Sheet.Row("Jazz", "4", null, true)));
        assertFalse(before.sameView(new Sheet.Row("Pop", "3", null, true)));
        assertFalse(before.sameView(new Sheet.Row("Jazz", "3", null, true).off("Unavailable")));
        assertFalse(before.sameView(new Sheet.Row("Jazz", "3", null, true).hold(() -> {})));
        assertFalse(before.sameView(new Sheet.Row("Jazz", "3", null, true).badge(Service.YOUTUBE, false)));
        Sheet.Row liveYt = new Sheet.Row("Jazz", "3", null, true).badge(Service.YOUTUBE, true);
        assertTrue(liveYt.sameView(new Sheet.Row("Jazz", "3", () -> {}, false).badge(Service.YOUTUBE, true)));
        assertFalse(liveYt.sameView(new Sheet.Row("Jazz", "3", null, true).badge(Service.YOUTUBE, false)));
        assertFalse(liveYt.sameView(new Sheet.Row("Jazz", "3", null, true).badge(Service.KICK, true)));
        assertFalse(Sheet.Row.heading("Music").sameView(new Sheet.Row("Music", null, null, true)));
    }

    /** Home, Search, Groups and the stream pickers all list their services with these rows. */
    @Test public void aServiceChoiceHasItsIconBeforeItsName() throws Exception {
        java.util.List<Sheet.Row> rows = new java.util.ArrayList<>();
        java.util.List<Service> picked = new java.util.ArrayList<>();
        Ui.serviceFilterRows(rows, java.util.Arrays.asList(Service.KICK, Service.TWITCH),
                java.util.Collections.singletonMap(Service.KICK, 3), 3, Service.TWITCH, picked::add);
        assertEquals(3, rows.size());
        for (Sheet.Row r : rows) assertTrue(r.title, r.iconFirst);
        assertNull("all of them: the TV icon", rows.get(0).service);
        assertEquals(Service.KICK, rows.get(1).service);
        assertEquals("Kick (3)", Sheet.unticked(rows.get(1).title));
        assertEquals("Twitch (0)", Sheet.unticked(rows.get(2).title));
        assertFalse(Sheet.ticked(rows.get(0).title));
        assertFalse(Sheet.ticked(rows.get(1).title));
        assertTrue("the one picked now", Sheet.ticked(rows.get(2).title));
        rows.get(1).action.run();
        rows.get(2).action.run();
        assertEquals("picking the same one again does nothing", java.util.Collections.singletonList(Service.KICK), picked);
        String option = Sources.method(Sources.main("Sheet"), "    private static LinearLayout option(Activity a, Row r)");
        String first = option.substring(option.indexOf("if (r.iconFirst) {"), option.indexOf("} else if (r.service != null) {"));
        int tick = first.indexOf("ticked(title)"), icon = first.indexOf("Ui.serviceIcon(a, r.service)"), name = first.indexOf("top.addView(t, name)");
        assertTrue("tick, icon, name", tick >= 0 && tick < icon && icon < name);
    }

    @Test public void aRowIsDrawnAgainWhenItsIconMoves() {
        Sheet.Row after = new Sheet.Row("Kick", null, null, false).badge(Service.KICK, false);
        assertFalse(after.sameView(new Sheet.Row("Kick", null, null, false).iconFirst(Service.KICK)));
        assertTrue(new Sheet.Row("Kick", null, null, false).iconFirst(Service.KICK).sameView(new Sheet.Row("Kick", null, null, false).iconFirst(Service.KICK)));
    }
}

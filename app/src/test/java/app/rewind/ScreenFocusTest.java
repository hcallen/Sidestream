package app.rewind;

import android.app.Activity;
import android.view.View;
import android.widget.PopupWindow;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

/** The highlight stays where it was when a screen redraws, and keys go to what's on top. */
public class ScreenFocusTest {
    // ---- A list open under a pill

    private static PopupWindow list(View content, boolean[] showing) {
        return new PopupWindow() {
            @Override public boolean isShowing() { return showing[0]; }
            @Override public View getContentView() { return content; }
        };
    }

    @Test public void thePhoneRemotesKeysGoToTheOpenList() throws Exception {
        Activity home = new Activity(), search = new Activity();
        View content = new View(home);
        boolean[] showing = {true};
        PopupWindow open = list(content, showing);
        Sheet.opened(home, open);
        assertSame(content, Sheet.openDropdown(home));
        assertNull("another screen's", Sheet.openDropdown(search));
        showing[0] = false;
        assertNull("closed", Sheet.openDropdown(home));
        assertTrue(Sources.method(Sources.main("Sheet"), "private static void showDropdown(").contains("opened(a, popup);"));
        String press = Sources.method(Sources.main("PhoneLink"), "private static void press(");
        assertTrue(press.contains("View list = Sheet.openDropdown(a);"));
        assertTrue(press.contains("View to = list != null ? list : a.getWindow().getDecorView();"));
        assertTrue(press.contains("keys.dispatchKeyEventFromInputMethod(to, "));
        assertFalse("handed to the screen, Android doesn't move the highlight", press.contains("a.dispatchKeyEvent("));
    }

    // ---- A channel's page

    @Test public void comingBackToAButtonDoesNotJumpToThePastStreamOpenedBefore() {
        assertEquals("9", ChannelActivity.focusedId(true, "v:9", "4"));
        assertNull("on Watch live", ChannelActivity.focusedId(true, "primary", "4"));
        assertNull("on something without a name", ChannelActivity.focusedId(true, null, "4"));
        assertEquals("nothing highlighted yet", "4", ChannelActivity.focusedId(false, null, "4"));
    }

    /** Ticking a group redraws the header under the menu: Back from it went to the first button, not to Groups. */
    @Test public void aMenuGoesBackToTheButtonDrawnAgainUnderIt() throws Exception {
        String header = Sources.method(Sources.main("ChannelActivity"), "void fillHeader()");
        assertTrue(header.contains("} else Sheet.returnTo(this, header, header.findViewWithTag(\"primary\"));"));
        String back = Sources.method(Sources.main("Sheet"), "static void returnTo(");
        assertTrue(back.contains("in.findViewWithTag(tag)"));
        assertTrue(back.contains("s.from = again != null ? again : otherwise;"));
        String grid = Sources.method(Sources.main("ChannelActivity"), "private void fillGrid()");
        assertTrue("a past stream's own menu", grid.contains("Sheet.returnTo(this, grid, grid.getChildAt(0));"));
    }

    /** A change to any other channel on the phone page built the whole top of this one's page again. */
    @Test public void theTopOfTheChannelPageIsBuiltAgainOnlyWhenItChanged() throws Exception {
        String src = Sources.main("ChannelActivity");
        assertTrue(Sources.method(src, "public void savedChanged()").contains("if (!drawn.same(header, headerFrom())) fillHeader();"));
        assertTrue("and it's remembered", Sources.method(src, "void fillHeader()").contains("drawn.same(header, headerFrom());"));
    }

    @Test public void theChannelPageKeepsItsButtonAndUnchangedTiles() throws Exception {
        String src = Sources.main("ChannelActivity");
        String header = Sources.method(src, "void fillHeader()");
        assertTrue(header.contains("if (inHeader) {"));
        assertTrue("every button can be found again", header.contains("start.setTag(\"start\");"));
        String grid = Sources.method(src, "private void fillGrid()");
        int same = grid.indexOf("if (drawn.same(grid, from) && !videos.isEmpty()) return;");
        assertTrue(same > 0 && same < grid.indexOf("grid.removeAllViews();"));
    }

    // ---- Groups

    /** A change from a row's menu leaves the highlight in the list: only opening or refreshing gives it to the pills. */
    @Test public void aChangeFromTheListDoesNotMoveToThePills() throws Exception {
        String src = Sources.main("GroupsActivity");
        assertTrue(Sources.method(src, "private void channelMenu(").contains("Ui.channelSheet(this, store, c, () -> reload(false),"));
        assertTrue(Sources.method(src, "private void reload(boolean focusBar)").contains("select(group == null ? \"\" : group.name, focusBar);"));
        assertTrue(Sources.method(src, "public void savedChanged()").contains("reload(false)"));
        String select = Sources.method(src, "private void select(String name, boolean focusBar)");
        int pills = select.indexOf("if (channels.isEmpty() && list.hasFocus() && bar.getChildCount() > 0) bar.getChildAt(0).requestFocus();");
        assertTrue("the last row gone: the pills, before the list lets go", pills > 0 && pills < select.indexOf("notifyDataSetChanged()"));
    }

    // ---- Search

    @Test public void hidingATileMovesToTheOneThatTakesItsPlace() {
        assertEquals(1, SearchActivity.tileAfter(0, 5));
        assertEquals(4, SearchActivity.tileAfter(3, 5));
        assertEquals("the last: the one before it", 3, SearchActivity.tileAfter(4, 5));
        assertEquals("the only one: none", -1, SearchActivity.tileAfter(0, 1));
    }

    // ---- Settings

    /** Back from a text box goes to the section list as from every other row; with the keyboard up it closes that first. */
    @Test public void backFromASettingsTextBoxGoesToTheSections() throws Exception {
        String keys = Sources.method(Sources.main("SettingsActivity"), "public boolean dispatchKeyEvent(");
        String back = keys.substring(keys.indexOf("KeyEvent.KEYCODE_BACK"));
        assertFalse("text boxes are no exception", back.contains("EditText"));
        assertTrue(back.contains("if (Ui.keyboardShowing(this)) Ui.hideKeyboard(f);\n                    else focusNav();"));
        assertTrue("Search asks the same way", Sources.method(Sources.main("SearchActivity"), "private boolean keyboardShowing()").contains("Ui.keyboardShowing(this)"));
    }

    // ---- Line-ups on Home

    private static Store.Lineup lineup() {
        Store.Lineup l = new Store.Lineup();
        l.name = "Evening";
        for (String id : new String[]{"chess", "music"}) {
            Channel c = new Channel();
            c.service = Service.KICK;
            c.id = c.login = c.name = id;
            l.channels.add(c);
        }
        return l;
    }

    private static List<Object> from(Store.Lineup l) {
        List<Object> out = new ArrayList<>();
        MainActivity.drawnFrom(out, l);
        return out;
    }

    /** Read from the saved settings again on every return to home: the same line-ups, though never the same objects. */
    @Test public void lineUpsAreDrawnAgainOnlyWhenOneChanged() throws Exception {
        RowKeys<String> drawn = new RowKeys<>();
        assertFalse("first time", drawn.same("row", from(lineup())));
        assertTrue(drawn.same("row", from(lineup())));
        Store.Lineup side = lineup();
        side.chatSide = "left"; // saved again with chat on the other side: says the same, opens differently
        assertFalse(drawn.same("row", from(side)));
        Store.Lineup fewer = lineup();
        fewer.channels.remove(1);
        assertFalse(drawn.same("row", from(fewer)));
        assertFalse("deleted", drawn.same("row", Collections.emptyList()));
        String fill = Sources.method(Sources.main("MainActivity"), "private void fillLineups()");
        assertTrue(fill.contains("boolean same = drawn.same(lineupsRow, from);\n        if (!same) lineupsRow.removeAllViews();"));
    }
}

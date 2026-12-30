package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Settings descriptions avoid commas, colons, and semicolons, share copy between TV and website, and keep a consistent voice (owner, 2026-12-30).
 */
public class SettingsCopyTest {

    @Test public void settingsDescriptionsHaveNoCommasColonsOrSemicolons() throws Exception {
        List<String> notes = new ArrayList<>();
        for (String id : SettingsActivity.TEXT.keySet()) notes.add(SettingsActivity.note(id));
        for (String[] p : SettingsActivity.CHAT_PAGES) notes.add(p[2]);
        for (ChatMetric m : ChatMetric.values()) notes.add(m.settingNote());
        for (Highlight h : Highlight.values()) notes.add(SettingsActivity.highlightNote(h));
        for (NameList l : NameList.values()) notes.add(l.note);
        notes.addAll(Arrays.asList(
                SettingsActivity.STAT_ROWS[2], SettingsActivity.HIDDEN_CHATTERS[2], SettingsActivity.HIDDEN_CHANNELS,
                SettingsActivity.LANGUAGE_NOTE, SettingsActivity.SERVICES_NOTE, SettingsActivity.CHAT_NOTE,
                SettingsActivity.STATS_THERE, SettingsActivity.LOGS_THERE, HistoryActions.CLEAR_CACHE_NOTE,
                WebAccess.HOW));
        for (String[] card : SettingsActivity.PRIVACY) {
            for (int i = 1; i < card.length; i++) notes.add(card[i]);
        }
        notes.add(SettingsActivity.LICENSE[0][2]);
        for (int i = 0; i < TwitchGuide.STEPS.length; i++) {
            notes.add(TwitchGuide.what(i, true));
            notes.add(TwitchGuide.what(i, false));
        }
        for (String text : notes) {
            if (text == null) continue;
            assertFalse("comma in: " + text, text.contains(","));
            assertFalse("semicolon in: " + text, text.contains(";"));
            assertFalse("colon outside URL in: " + text, text.replace("http://", "").replace("https://", "").contains(":"));
        }
    }

    @Test public void tvAndWebsiteShareSectionAndCacheDescriptions() throws Exception {
        String web = Sources.main("WebSettings");
        assertTrue(web.contains("SettingsActivity.LANGUAGE_NOTE"));
        assertTrue(web.contains("SettingsActivity.SERVICES_NOTE"));
        assertTrue(web.contains("SettingsActivity.CHAT_NOTE"));
        assertTrue(Sources.main("WebHistory").contains("HistoryActions.CLEAR_CACHE_NOTE"));
        assertTrue(Sources.main("SettingsActivity").contains("HistoryActions.CLEAR_CACHE_NOTE"));
    }

    @Test public void historyResetNotesUseSentencesInsteadOfMiddleDot() throws Exception {
        String history = Sources.main("HistoryActions");
        assertFalse(history.contains("Continue watching, resume points"));
        assertFalse(history.contains("Watch time, streaks"));
        assertTrue(history.contains("I18n.sentences(Stats.size(store.historyBytes()), I18n.t("));
        assertTrue(history.contains("I18n.sentences(Stats.size(Stats.storedBytes()), I18n.t("));
    }
}

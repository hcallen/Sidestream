package app.rewind;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Settings in two panes: sections on the left, the chosen section's settings on the right.
 * ▲▼ choose · ▶ into the settings · OK change · ◀ back to the sections · Back closes.
 */
public class SettingsActivity extends Activity implements Screens.Told {
    static final String EXTRA_SECTION = "section";

    static final String LANGUAGE = "language", SERVICES = "services", HOME = "home", WATCHING = "watching", LIVE = "live", CHAT = "chat",
            CHANNELS = "channels", TWITCH = "twitch", BACKUP = "backup", HISTORY = "history", ABOUT = "about";
    /** {id, icon (an {@link Icons} path), name}: the TV's Settings list, in order (the phone & computer page lists the same). */
    static final String[][] SECTIONS = {
            {LANGUAGE, Icons.LANGUAGE, "Language"},
            {SERVICES, Icons.TV, "Services"},
            {HOME, Icons.HOME, "Home screen"},
            {WATCHING, Icons.PLAY, "Watching"},
            {LIVE, Icons.LIVE, "Live streams"},
            {CHAT, Icons.CHAT, "Chat"},
            {CHANNELS, Icons.ADD_PERSON, "Add channels"},
            {TWITCH, Icons.KEY, "Twitch"},
            {BACKUP, Icons.BACKUP, "Backup & sync"},
            {HISTORY, Icons.HISTORY, "History & storage"},
            {ABOUT, Icons.INFO, "About & updates"},
    };

    /** Opens Settings at a section (SERVICES, TWITCH, …). */
    static void open(Context c, String section) {
        Intent i = new Intent(c, SettingsActivity.class).putExtra(EXTRA_SECTION, section);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    /** Short reads of what's on the TV (saved stats, cache size) and TV sync; anything that waits on a service goes to {@link Workers}. */
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private Store store;
    private SideBar side;
    private LinearLayout nav, pane;
    private ScrollView paneScroll, navScroll;
    private String section = LANGUAGE;
    /** Where focus goes after the next rebuild of the settings (-1: the first one). */
    private int focusAfter = -1;
    private static boolean languageJustChanged;
    private int lastPaneIdx;
    private boolean started;
    /** True only while the user is actually navigating the left section list (never when a Sheet closes or pane rebuilds). */
    private boolean inNav = true;
    /** True while rebuilding the right pane so removing its focused row never switches sections on the left. */
    private boolean building;
    /** Twitch: show the client ID itself (off each time Settings opens). */
    private boolean showId;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Provider.init(this);
        Ui.fullScreenBg(this);
        store = new Store(this);
        String s = b != null ? b.getString(EXTRA_SECTION) : getIntent().getStringExtra(EXTRA_SECTION);
        if (s != null) section = s;

        LinearLayout root = new LinearLayout(this);

        // The sections: the same panel, heading and entries as Home's menu (SideBar), so the two menus match.
        LinearLayout left = SideBar.column(this);
        android.widget.ImageView gear = new android.widget.ImageView(this);
        gear.setImageDrawable(Icons.drawable(this, Icons.SETTINGS, 28));
        gear.setImageTintList(ColorStateList.valueOf(Ui.ACCENT));
        gear.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        LinearLayout head = SideBar.header(this, gear, "Settings");
        head.setPadding(head.getPaddingLeft(), 0, 0, Ui.dp(this, 4));
        left.addView(head);
        TextView hint = Ui.keys(this, "OK  change  ·  ◀ ▶  switch sides", 13, Ui.MUTED, false);
        hint.setPadding(Ui.dp(this, 14), 0, 0, Ui.dp(this, 14));
        left.addView(hint);
        nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.VERTICAL);
        left.addView(nav);
        // A lighter panel than the main menu, so the section list stands apart from it.
        navScroll = SideBar.panel(this, left, Ui.SECTION_PANEL);
        root.addView(navScroll, new LinearLayout.LayoutParams(Ui.dp(this, SideBar.OPEN_DP), ViewGroup.LayoutParams.MATCH_PARENT));

        paneScroll = new ScrollView(this);
        paneScroll.setVerticalScrollBarEnabled(false);
        paneScroll.setClipToPadding(false);
        paneScroll.setPadding(0, Ui.dp(this, 22), 0, Ui.dp(this, 32));
        pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        paneScroll.addView(pane);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        plp.leftMargin = Ui.dp(this, 36);
        plp.rightMargin = Ui.dp(this, 40);
        root.addView(paneScroll, plp);
        side = SideBar.secondary(this, this::build);
        setContentView(side.wrap(root));

        for (String[] sec : SECTIONS) nav.addView(navItem(sec[0], sec[1], sec[2]));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(EXTRA_SECTION, section); // back on the same section after the TV recreates the screen
    }

    @Override
    protected void onResume() {
        super.onResume();
        View f = getCurrentFocus();
        if (f != null && f.getTag() instanceof Integer) focusAfter = (Integer) f.getTag();
        boolean inPane = started && f != null && Ui.isInside(f, pane);
        build();
        if (!started && languageJustChanged) {
            // Reopened in the new language: stay on the Language row (the first row of Language).
            languageJustChanged = false;
            started = true;
            inNav = false;
            focusAfter = 0;
            focusPane();
        } else if (!started) {
            started = true;
            inNav = true;
            View n = nav.findViewWithTag(section);
            if (n != null) n.requestFocus();
        } else if (inPane || !inNav) focusPane();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }

    // ---------------- layout ----------------

    private View navItem(String id, String icon, String label) {
        View t = SideBar.entry(this, icon, label, Ui.CARD_FOCUS);
        t.setTag(id);
        t.setOnFocusChangeListener((v, has) -> {
            // The first section: back to the very top, so the heading shows again (as on Home's menu).
            if (has && nav.indexOfChild(v) == 0) SideBar.revealHeading(navScroll);
            if (building) return;
            if (has && !inNav && !side.isOpen()) {
                // Focus fell onto the left list when a Sheet closed or a row rebuilt: stay in this section's right pane.
                main.post(() -> {
                    if (!inNav && !side.isOpen() && !Sheet.isOpen(this)) focusPane();
                });
                return;
            }
            if (has && !id.equals(section)) {
                section = id;
                focusAfter = -1;
                lastPaneIdx = 0;
                main.removeCallbacks(buildPane);
                paneStale = true;
                // One step: at once. A held ▲▼ passes sections by: only the one it stops on is built.
                if (held) main.postDelayed(buildPane, 150);
                else buildPane.run();
            }
            styleNav();
        });
        t.setOnClickListener(v -> {
            inNav = false;
            focusPane();
        });
        return t;
    }

    /** The open section is marked (a card, accent label) while you're in its settings; focus draws itself. Nothing is allocated per move. */
    private void styleNav() {
        for (int i = 0; i < nav.getChildCount(); i++) {
            View t = nav.getChildAt(i);
            t.setSelected(section.equals(t.getTag()));
        }
    }

    private boolean held, paneStale; // ▲▼ held down; the right side not yet built for the section shown as open
    private final Runnable buildPane = () -> {
        if (!paneStale) return;
        paneStale = false;
        build(true);
    };

    private void focusPane() {
        buildPane.run(); // ▶ or OK before a held key's section was built
        inNav = false;
        int want = focusAfter >= 0 ? focusAfter : lastPaneIdx;
        View v = pane.findViewWithTag(Math.max(0, want));
        if (v == null) v = pane.findViewWithTag(0);
        focusAfter = -1;
        if (v != null) {
            lastPaneIdx = v.getTag() instanceof Integer ? (Integer) v.getTag() : 0;
            v.requestFocus();
        }
        styleNav();
    }

    private void focusNav() {
        inNav = true;
        View n = nav.findViewWithTag(section);
        if (n != null) n.requestFocus();
        styleNav();
    }

    /**
     * What's typed in the settings' text boxes and not saved yet. The settings are drawn again after every change
     * (a switch flipped, a choice made), with new boxes: each shows what was typed, not what was last saved.
     */
    static final class Drafts {
        private final java.util.Map<String, String> saved = new java.util.HashMap<>(), typed = new java.util.HashMap<>();

        /** What a box shows when it's made: the text typed in it before, else what is saved. */
        String show(String key, String savedNow) {
            saved.put(key, savedNow);
            String t = typed.get(key);
            return t == null ? savedNow : t;
        }

        /** Before the boxes are thrown away: what this one holds, kept when it isn't just what was saved. */
        void keep(String key, String text) {
            if (text.equals(saved.get(key))) typed.remove(key);
            else typed.put(key, text);
        }

        /** Saved or sent: nothing typed is left over. */
        void done(String key) {
            typed.remove(key);
        }
    }

    private final Drafts drafts = new Drafts();
    /** The text boxes on screen now, by what they're for. */
    private final java.util.Map<String, EditText> boxes = new java.util.HashMap<>();

    /** A text box, looking the same wherever Settings has one; what's typed in it outlives a rebuild ({@link Drafts}). */
    private EditText textBox(String key, String hint, String saved) {
        EditText field = new EditText(this);
        field.setText(drafts.show(key, saved));
        field.setHint(I18n.t(hint));
        field.setHintTextColor(Ui.MUTED);
        field.setTextColor(Ui.TEXT);
        field.setSingleLine(true);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setBackground(Ui.fieldBg(this, Ui.CARD, 2));
        field.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        boxes.put(key, field);
        return field;
    }

    /** Asks before something is removed or cleared: {@code yes} does it, Keep it (or Back) leaves it. */
    private void confirm(String question, String yes, Runnable run) {
        Sheet.show(this, question, rows -> {
            rows.add(new Sheet.Row(yes, null, run, false));
            rows.add(new Sheet.Row("✕  Keep it", null, () -> {
            }, false));
        });
    }

    /** Rebuilds the right side for the chosen section. */
    private void build() {
        build(false);
    }

    private void build(boolean resetScroll) {
        boolean refocus = getCurrentFocus() != null && Ui.isInside(getCurrentFocus(), pane);
        int keep = focusAfter;
        building = true;
        try {
            for (java.util.Map.Entry<String, EditText> e : boxes.entrySet()) drafts.keep(e.getKey(), e.getValue().getText().toString());
            boxes.clear();
            pane.removeAllViews();
            idx = 0;
            switch (section) {
                case LANGUAGE: language(); break;
                case SERVICES: services(); break;
                case HOME: home(); break;
                case WATCHING: watching(); break;
                case LIVE: live(); break;
                case CHAT: chat(); break;
                case CHANNELS: channels(); break;
                case TWITCH: twitch(); break;
                case BACKUP: backup(); break;
                case HISTORY: history(); break;
                case ABOUT: about(); break;
            }
            styleNav();
            if (refocus) {
                focusAfter = keep;
                focusPane();
            }
            if (resetScroll) paneScroll.scrollTo(0, 0);
        } finally {
            building = false;
            styleNav();
        }
    }

    /** Rebuild after a change, keeping focus on the setting that changed. */
    private void rebuild(int keepIdx) {
        lastPaneIdx = keepIdx;
        focusAfter = keepIdx;
        build(false);
        if (!inNav && !Sheet.isOpen(this)) {
            focusAfter = keepIdx;
            focusPane();
        }
    }

    private int idx;

    private void title(String t, String sub) {
        TextView h = Ui.title(this, t);
        pane.addView(h);
        if (sub != null) {
            TextView s = Ui.text(this, sub, 14, Ui.MUTED, false);
            s.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 6));
            pane.addView(s);
        }
    }

    private void group(String t) {
        TextView g = Ui.caps(this, t);
        g.setPadding(Ui.dp(this, 4), Ui.dp(this, 18), 0, Ui.dp(this, 6));
        pane.addView(g);
    }

    /** A setting: title and note on the left, its value on the right; OK runs it. */
    private View row(String label, String note, String value, Runnable run) {
        final int my = idx++;
        LinearLayout r = new LinearLayout(this);
        r.setTag(my);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 12));
        r.setFocusable(true);
        r.setClickable(true);
        r.setBackground(Ui.rowBg(this));
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.addView(Ui.text(this, label, 17, Ui.TEXT, true));
        if (note != null && !note.isEmpty()) text.addView(Ui.text(this, note, 13, Ui.MUTED, false));
        r.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (value != null) {
            TextView v = Ui.text(this, value, 16, Ui.ACCENT, true);
            v.setPadding(Ui.dp(this, 16), 0, 0, 0);
            r.addView(v);
        }
        r.setOnFocusChangeListener((v, has) -> {
            if (has) {
                inNav = false;
                lastPaneIdx = my;
            }
        });
        r.setOnClickListener(x -> {
            inNav = false;
            lastPaneIdx = my;
            focusAfter = my;
            run.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 8);
        pane.addView(r, lp);
        return r;
    }

    private interface Setter {
        void set(boolean on);
    }

    /**
     * Each setting's name and description, shared by this screen and the phone & computer page so both say the same.
     * Switches read "on = it shows".
     */
    static final java.util.Map<String, String[]> TEXT = new java.util.HashMap<>();

    static {
        String chatAll = "Kick, Odysee, Twitch, Vaughn and YouTube chat";
        String[][] t = {
                {"streamLang", "Live stream language", "For live lists in Search and multi-view (Kick, Odysee and Twitch say a stream's language)"},
                {"watchTogether", "Watch together in Live now and groups", "Show a one-click multi-view card when 2+ followed channels are live"},
                {"guideHideLive", "Hide live streamers from the guide", "The Guide and its row on the home screen list only streams that haven't started"},
                {"lowMemory", "Low memory mode", "Use smaller thumbnails, a smaller picture cache and shorter video buffers"},
                {"autoRecover", "Recover frozen streams", "Retry a stalled player up to three times"},
                {"autoNext", "Play the next past stream", "When one ends"},
                {"captions", "Closed captions", "Subtitles on YouTube videos and streams, in your TV's language when there are some"},
                {"seekStep", "Seek step", "How far each tap of ◀ or ▶ jumps in a past stream"},
                {"maxQuality", "Highest quality", "For a single stream; lower it on a slow connection"},
                {"catchUp", "Catch-up speed", "How fast \"Catch up to live\" plays until you reach live"},
                {"alerts", "Pop-up when a channel you follow goes live", "A small card in the corner that says who just went live. While you're watching, press OK to switch to them or hold OK to add them beside your stream."},
                {"liveSort", "Order", "Which live streams come first"},
                {"liveEnd", "When a live stream ends", "Follow a Twitch raid to where the streamer sent their viewers, or go to the live channel you follow with the most viewers, after a 10-second countdown"},
                {"cacheMax", "Max cache size", "When it's full, the oldest saved files are deleted first"},
                {"liveRefreshInfo", "Show when it checks who's live", "On the home screen: when it last checked (top right), and a pop-up at the bottom while it checks"},
                {"liveCheck", "Check who's live", "How often Live now and live pop-ups look for channels going live"},
                {"liveChat", "Live chat", "Show chat on live streams; with chats merged in multi-view, each stream has its own choice"},
                {"chatReplay", "Chat replay on past streams", "Show synchronized chat replay on past streams (Kick, Twitch and YouTube); with chats merged in multi-view, each stream has its own choice"},
                {"hypeMap", "Hype map", "Past streams on Kick and YouTube: how busy chat was, drawn above the seek bar; its busiest moments are in the options (Hold OK)"},
                {"clipsShown", "Clips", "Past streams on Kick and Twitch: where people made clips, drawn under the seek bar; the clips are listed in the options (Hold OK)"},
                {"skipMuted", "Skip muted portions", "Twitch past streams: playing and seeking go past the portions muted for copyright; also in the options (Hold OK)"},
                {"replaysShown", "Most replayed", "YouTube: the parts people watch again most, drawn under the seek bar; also listed in the options (Hold OK)"},
                {"evenVolume", "Even volume", "Loud and quiet streams play at about the same volume; Stream health shows how much it turns them up or down"},
                {"chatPosition", "Chat position", "At a side, beside or over the video; or floating in a corner (half height). With several streams, always beside them"},
                {"chatWidth", "Chat width", "How wide the chat panel is (all services), and the chat column with several streams"},
                {"chatSize", "Chat text size", chatAll},
                {"chatBackground", "Chat background", "Behind chat over the video: black, or transparent so the video shows through"},
                {"chatBadges", "Show chat badges", "Moderator, VIP, subscriber and other badges before names · Kick, Twitch and Rumble chat, and YouTube chat replay"},
                {"chatAvatars", "Show profile pictures", "Chatters' pictures before their names · YouTube and Rumble chat"},
                {"streamerMentions", "Highlight streamer mentions", "A green box around messages that @mention the streamer · all chats"},
                {"emoteOnly", "Show emote-only messages", "Messages with only emotes or emoji · Kick, Odysee, Twitch, Vaughn and YouTube chat"},
                {"showSupport", "Show support", "Subs, gifts, raids, Bits, Kicks, Super Chats, rants and tips · live chat, and Twitch and YouTube chat replay"},
                {"bots", "Show bots & !commands", "Chat bots like Nightbot and StreamElements, and messages starting with ! · Kick, Odysee, Twitch, Vaughn and YouTube chat"},
                {"showRemoved", "Show messages moderators remove", "Twitch chat: kept, dimmed and labelled Deleted, Timed out or Banned; off: they disappear"},
                {"chatStats", "Collect chat stats", "Counts chat in the background while it runs: messages, chatters, top emotes, moderator actions and more"},
                {"chatStatsShown", "Show chat stats", "A panel over the video, like Stream health; also in the chat menu (Hold OK)"},
                {"chatStatsPosition", "Chat stats position", "The corner it sits in: of the video, or of the screen with several streams (for the selected one); it moves aside to keep clear of the chat"},
                {"chatStatsKeep", "Keep chat stats history", "Saves each stream's chat stats when you leave it, to look at again in History & storage (or download as JSON from your phone)"},
                {"healthShown", "Show stream health", "A panel over the video: playing or buffering, the video's size and bitrate, buffer, delay and dropped frames; also in the options (Hold OK)"},
                {"healthPosition", "Stream health position", "The corner it sits in: of the video, or of the screen with several streams (for the selected one); with Chat stats in the same corner, it sits above it"},
                {"deviceShown", "Show device status", "A panel over the video: the TV's memory, CPU, network, storage and heat, shown once in multi-view too; also in the options (Hold OK)"},
                {"devicePosition", "Device status position", "The corner of the screen it sits in; with other panels in the same corner, it sits below them"},
                {"reminder", "Watch-time reminder", "A pop-up once a day when you've watched that long"},
                {"autoUpdate", "Check for updates automatically", "Once a day when Sidestream opens"},
        };
        for (String[] r : t) TEXT.put(r[0], new String[]{r[1], r[2]});
    }

    /** The privacy notice, a point per line: here and on the phone & computer page. */
    static final String[] PRIVACY = {
            "Nothing is tracked. No ads, no analytics, no Sidestream servers.",
            "Ads you see come from the streaming services, inside their streams.",
            "Your follows, history, stats, settings and keys stay on this TV.",
            "The phone & computer page only works on your home network.",
            "Sidestream only connects to BitChute, Kick, Odysee, Rumble, Twitch, Vaughn Live and YouTube; to 7TV, BetterTTV and FrankerFaceZ for emotes; and to GitHub for updates.",
            "Those services may keep their own records, like your IP address and what you watch.",
    };

    static String label(String id) {
        return TEXT.get(id)[0];
    }

    static String note(String id) {
        return TEXT.get(id)[1];
    }

    private View toggle(String label, String note, boolean value, Setter setter) {
        final int my = idx;
        return row(label, note, value ? "On ›" : "Off ›", () -> {
            setter.set(!value);
            rebuild(my);
        });
    }

    static String pastDaysLabel(int d) {
        return d == 0 ? I18n.t("Any age") : d == 1 ? I18n.t("Last day") : I18n.f("Last %d days", d);
    }

    /** A setting with a few choices: OK moves to the next one. */
    private void cycle(String label, String note, String value, Runnable next) {
        final int my = idx;
        row(label, note, value + " ›", () -> {
            next.run();
            rebuild(my);
        });
    }

    /** A setting with more than two choices: a sub-menu lists them all (current one ticked). */
    private void choose(String label, String note, String value, String[] names, int current, java.util.function.IntConsumer pick) {
        choose(label, note, value, names, null, current, pick);
    }

    /** With a picture before each choice ({@link Icons} paths, in the names' order). */
    private void choose(String label, String note, String value, String[] names, String[] icons, int current, java.util.function.IntConsumer pick) {
        final int my = idx;
        Choice choice = new Choice(current, pick, () -> rebuild(my));
        row(label, note, value + " ›", () -> Ui.choiceSheet(this, label.replaceAll("^[^\\p{L}]+", ""), names, icons, current, choice::select, choice::close));
    }

    static final class Choice {
        private final int current;
        private final java.util.function.IntConsumer pick;
        private final Runnable refresh;
        private boolean changed;

        Choice(int current, java.util.function.IntConsumer pick, Runnable refresh) {
            this.current = current;
            this.pick = pick;
            this.refresh = refresh;
        }

        void select(int index) {
            if (index == current) return;
            changed = true;
            pick.accept(index);
        }

        void close() {
            // Sheet.dismiss already restores focus when nothing changed.
            if (changed) {
                changed = false;
                refresh.run();
            }
        }
    }

    static int at(int[] steps, int v) {
        for (int i = 0; i < steps.length; i++) if (steps[i] == v) return i;
        return -1;
    }

    static String[] names(int[] steps, java.util.function.IntFunction<String> name) {
        String[] out = new String[steps.length];
        for (int i = 0; i < steps.length; i++) out[i] = name.apply(steps[i]);
        return out;
    }

    private void link(String label, String note, Runnable run) {
        row(label, note, "›", run);
    }

    // ---------------- sections ----------------

    private void language() {
        boolean streamLang = SettingGates.offered("streamLang");
        title("Language", streamLang ? "The language of Sidestream's menus, and of the live streams in your lists." : "The language of Sidestream's menus");
        String[] langNames = new String[I18n.CODES.length];
        for (int k = 0; k < langNames.length; k++) langNames[k] = I18n.name(I18n.CODES[k]);
        choose("Menu language", "The language of Sidestream's menus", I18n.name(store.language()), langNames,
                Arrays.asList(I18n.CODES).indexOf(store.language()), i -> {
            String next = I18n.CODES[i];
            store.setLanguage(next);
            I18n.set(this, next);
            languageJustChanged = true;
            recreate();
        });
        if (!streamLang) return; // no service shown says what language its streams are in
        final int liveLangIdx = idx;
        row(label("streamLang"), note("streamLang"),
                Provider.languageName(Provider.language()) + " ›", () -> SearchActivity.languageSheet(this, () -> rebuild(liveLangIdx)));
    }

    private void services() {
        title("Services", "Choose whose streams appear in Continue watching, Following, Live now, Search and multi-view.");
        for (Service s : Service.values()) {
            boolean shown = Provider.shown(s);
            String note = shown ? (Provider.of(s).ready() ? "Shown" : I18n.t("Shown") + " · " + I18n.t(Provider.of(s).notReadyReason())) : "Hidden";
            LinearLayout r = (LinearLayout) toggle(s.label, note, shown, on -> {
                if (!on) {
                    int count = 0;
                    for (Service x : Service.values()) if (Provider.shown(x)) count++;
                    if (count <= 1) {
                        Ui.notice(this, I18n.t("Keep at least one service"));
                        return;
                    }
                }
                Provider.setShown(s, on);
            });
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22));
            ilp.rightMargin = Ui.dp(this, 12);
            r.addView(ServiceIcons.badge(this, s, 22, false), 0, ilp);
        }
    }

    private void home() {
        title("Home screen", "The rows on the home screen, in order. Choose one to move it or hide it.");
        List<String> starts = new ArrayList<>(Arrays.asList("home", "last"));
        for (Store.Lineup l : store.lineups()) starts.add("lineup:" + l.name);
        String[] startNames = new String[starts.size()];
        for (int k = 0; k < startNames.length; k++) startNames[k] = startLabel(starts.get(k));
        if (starts.size() > 2) choose("When Sidestream starts", "What opens first", startLabel(store.startScreen()), startNames,
                starts.indexOf(store.startScreen()), i -> store.setStartScreen(starts.get(i)));
        else cycle("When Sidestream starts", "What opens first", startLabel(store.startScreen()), () -> {
            int i = starts.indexOf(store.startScreen());
            store.setStartScreen(starts.get((i + 1) % starts.size()));
        });
        toggle(label("watchTogether"), note("watchTogether"), store.watchTogetherCard(), store::setWatchTogetherCard);
        group("Continue watching row");
        java.util.function.IntFunction<String> limitName = n -> n == 0 ? I18n.t("No limit") : I18n.streams(n);
        choose("How many", "Most recently watched first", limitName.apply(store.continueLimit()),
                names(Store.CONTINUE_COUNTS, limitName), at(Store.CONTINUE_COUNTS, store.continueLimit()), i -> store.setContinueLimit(Store.CONTINUE_COUNTS[i]));
        group("Live now row");
        String[] sorts = {"viewers", "newest", "name"};
        String[] sortNames = new String[sorts.length];
        for (int k = 0; k < sorts.length; k++) sortNames[k] = liveSortLabel(sorts[k]);
        choose(label("liveSort"), note("liveSort"), liveSortLabel(store.liveSort()), sortNames,
                Arrays.asList(sorts).indexOf(store.liveSort()), i -> store.setLiveSort(sorts[i]));
        choose(label("liveCheck"), note("liveCheck"), Store.liveCheckLabel(Store.liveCheckSec()),
                names(Store.LIVE_CHECK_SECS, Store::liveCheckLabel), at(Store.LIVE_CHECK_SECS, Store.liveCheckSec()),
                i -> store.setLiveCheckSec(Store.LIVE_CHECK_SECS[i]));
        toggle(label("liveRefreshInfo"), note("liveRefreshInfo"), Store.liveRefreshInfo(), store::setLiveRefreshInfo);
        group("Guide");
        toggle(label("guideHideLive"), note("guideHideLive"), store.guideHideLive(), store::setGuideHideLive);
        group("Past streams row");
        choose("How many", "Newest first, from every service together", I18n.streams(store.pastCount()),
                names(Store.PAST_COUNTS, I18n::streams), at(Store.PAST_COUNTS, store.pastCount()), i -> store.setPastCount(Store.PAST_COUNTS[i]));
        choose("How far back", "Leave out older streams", pastDaysLabel(store.pastDays()),
                names(Store.PAST_DAYS, SettingsActivity::pastDaysLabel), at(Store.PAST_DAYS, store.pastDays()), i -> store.setPastDays(Store.PAST_DAYS[i]));
        choose("Most from one service", "So one service doesn't crowd out the others", limitName.apply(store.pastPerService()),
                names(Store.PAST_PER_SERVICE, limitName), at(Store.PAST_PER_SERVICE, store.pastPerService()), i -> store.setPastPerService(Store.PAST_PER_SERVICE[i]));
        group("Group rows");
        choose("How many", "Each group's newest streams, live first", limitName.apply(store.groupTotal()),
                names(Store.GROUP_TOTALS, limitName), at(Store.GROUP_TOTALS, store.groupTotal()), i -> store.setGroupTotal(Store.GROUP_TOTALS[i]));
        choose("Per streamer", "So one streamer doesn't fill the row", limitName.apply(store.groupPerStreamer()),
                names(Store.GROUP_PER_STREAMER, limitName), at(Store.GROUP_PER_STREAMER, store.groupPerStreamer()), i -> store.setGroupPerStreamer(Store.GROUP_PER_STREAMER[i]));
        group("Recently watched row");
        choose("How many", "Most recently watched first", I18n.channels(store.recentLimit()),
                names(Store.RECENT_COUNTS, I18n::channels), at(Store.RECENT_COUNTS, store.recentLimit()), i -> store.setRecentLimit(Store.RECENT_COUNTS[i]));
        group("Rows");
        List<String> order = store.homeRows();
        for (int i = 0; i < order.size(); i++) {
            String id = order.get(i);
            final int pos = i, my = idx;
            boolean shown = store.homeRowShown(id);
            row((i + 1) + ".  " + Store.homeRowLabel(id), null, shown ? "Shown ›" : "Hidden ›", () -> Sheet.show(this, Store.homeRowLabel(id), rows -> {
                if (pos > 0) rows.add(new Sheet.Row("▲  Move up", null, () -> moveRow(id, -1, my - pos), false));
                if (pos < order.size() - 1) rows.add(new Sheet.Row("▼  Move down", null, () -> moveRow(id, 1, my - pos), false));
                if (pos > 0) rows.add(new Sheet.Row("⏫  Move to the top", null, () -> moveRow(id, -order.size(), my - pos), false));
                if (pos < order.size() - 1) rows.add(new Sheet.Row("⏬  Move to the bottom", null, () -> moveRow(id, order.size(), my - pos), false));
                rows.add(new Sheet.Row(shown ? "🙈  Hide this row" : "👁  Show this row", null, () -> {
                    store.setHomeRowShown(id, !shown);
                    rebuild(my);
                }, false));
            }));
        }
        final int my = idx;
        link("Reset to default order", "All rows shown, in the original order", () -> {
            store.setHomeRows(new ArrayList<>(Arrays.asList(Store.HOME_ROWS)));
            for (String id : Store.HOME_ROWS) store.setHomeRowShown(id, true);
            rebuild(my);
        });
    }

    /** How many hidden channels Watching says there are. */
    private int hiddenShown;

    private void watching() {
        title("Watching", "Playing past streams and how video looks.");
        toggle(label("lowMemory"), note("lowMemory"), store.lowMemory(), store::setLowMemory);
        toggle(label("autoRecover"), note("autoRecover"), store.autoRecover(), store::setAutoRecover);
        toggle(label("autoNext"), note("autoNext"), store.autoNext(), store::setAutoNext);
        if (SettingGates.offered("captions")) toggle(label("captions"), note("captions"), store.captions(), store::setCaptions);
        toggle(label("evenVolume"), note("evenVolume"), store.evenVolume(), store::setEvenVolume);
        int[] seekSteps = Options.SEEK_STEPS;
        choose(label("seekStep"), note("seekStep"), Options.seekName(store.seekStepSec()),
                names(seekSteps, Options::seekName), at(seekSteps, store.seekStepSec()), i -> store.setSeekStepSec(seekSteps[i]));
        int[] qualitySteps = Options.QUALITIES;
        choose(label("maxQuality"), note("maxQuality"), Options.qualityName(store.maxQuality()),
                names(qualitySteps, Options::qualityName), at(qualitySteps, store.maxQuality()), i -> store.setMaxQuality(qualitySteps[i]));
        int rh = Stats.reminderHours();
        choose(label("reminder"), note("reminder"), Options.reminderName(rh),
                names(Options.REMINDER_HOURS, Options::reminderName), at(Options.REMINDER_HOURS, rh), i -> Stats.setReminderHours(Options.REMINDER_HOURS[i]));
        List<Store.Followed> hidden = store.hiddenChannels();
        hiddenShown = hidden.size();
        final int hiddenIdx = idx;
        link(I18n.f("Hidden channels (%d)", hidden.size()), hidden.isEmpty() ? "Hide a channel from its page, or hold OK on its tile, to stop it being suggested" : "Choose one to show it again", () -> {
            if (store.hiddenChannels().isEmpty()) return;
            Sheet.show(this, "Hidden channels", rows -> {
                for (Store.Followed f : store.hiddenChannels()) {
                    rows.add(new Sheet.Row("👁  " + f.name, I18n.f("%s · show again", f.service.label), () -> {
                        store.setHidden(f.channel(), false);
                        rebuild(hiddenIdx);
                    }, false).badge(f.service, false));
                }
            });
        });
        if (SettingGates.offered("seekBar")) group("Seek bar");
        if (SettingGates.offered("hypeMap")) toggle(label("hypeMap"), note("hypeMap"), store.hypeMap(), store::setHypeMap);
        if (SettingGates.offered("clipsShown")) toggle(label("clipsShown"), note("clipsShown"), store.clipsShown(), store::setClipsShown);
        if (SettingGates.offered("replaysShown")) toggle(label("replaysShown"), note("replaysShown"), store.replaysShown(), store::setReplaysShown);
        if (SettingGates.offered("skipMuted")) toggle(label("skipMuted"), note("skipMuted"), store.skipMuted(), store::setSkipMuted);
        group("Stream health");
        toggle(label("healthShown"), note("healthShown"), store.healthShown(), store::setHealthShown);
        if (store.healthShown()) cornerRow("healthPosition", store.healthPosition(), store::setHealthPosition);
        group("Device status");
        toggle(label("deviceShown"), note("deviceShown"), store.deviceShown(), store::setDeviceShown);
        if (store.deviceShown()) cornerRow("devicePosition", store.devicePosition(), store::setDevicePosition);
    }

    /** A choice of corner (Stream health, Chat stats). */
    private void cornerRow(String key, String now, java.util.function.Consumer<String> set) {
        choose(label(key), note(key), StreamHealth.cornerName(now), StreamHealth.CORNER_NAMES,
                java.util.Arrays.asList(StreamHealth.CORNERS).indexOf(now), i -> set.accept(StreamHealth.CORNERS[i]));
    }

    /** The saved chat stats, newest first; each opens on its own page. */
    private void savedChatStats() {
        loadThenShow("saved", ChatStatsHistory::all, all -> {
            if (all.length() > 0) showSavedChatStats(all);
        });
    }

    /**
     * Something read in the background before its page opens: the pill says "Loading…" meanwhile, and the page opens
     * only if nothing else was opened in between.
     */
    private <T> void loadThenShow(String key, java.util.function.Supplier<T> load, java.util.function.Consumer<T> show) {
        Sheet before = Sheet.current(this);
        ProgressPill pill = ProgressPill.of(this);
        pill.begin(key, I18n.t("Loading…"));
        io.execute(() -> {
            T got = load.get();
            main.post(() -> {
                pill.end(key);
                if (!isFinishing() && !isDestroyed() && Sheet.current(this) == before) show.accept(got);
            });
        });
    }

    private void showSavedChatStats(org.json.JSONArray all) {
        Sheet.show(this, "Saved chat stats", rows -> {
            for (int i = 0; i < all.length(); i++) {
                org.json.JSONObject e = all.optJSONObject(i);
                if (e == null) continue;
                rows.add(new Sheet.Row("📈  " + ChatStatsHistory.heading(e), Ui.join(J.str(e, "title"), ChatStatsHistory.summary(e)),
                        () -> savedChatStats(e), false));
            }
            String page = PhoneLink.address();
            if (!page.isEmpty()) rows.add(new Sheet.Row("⬇  Download as JSON", "On your phone or computer: scan the code, or open History there",
                    () -> Sheet.qr(this, "Download as JSON", "Saved chat stats", page + "/chatstats.json", this::savedChatStats), false));
        });
    }

    private void savedChatStats(org.json.JSONObject e) {
        Sheet.show(this, ChatStatsHistory.heading(e), rows -> {
            rows.add(new Sheet.Row(J.first(J.str(e, "title"), ChatStatsHistory.heading(e)), ChatStatsHistory.summary(e), () -> {
            }, true));
            org.json.JSONArray list = e.optJSONArray("rows");
            for (int k = 0; list != null && k < list.length(); k++) {
                org.json.JSONObject r = list.optJSONObject(k);
                if (r == null) continue;
                if (r.has("section")) rows.add(Sheet.Row.heading(Ui.join(J.str(r, "section"), J.str(r, "note"))));
                else rows.add(new Sheet.Row(r.has("line") ? J.str(r, "line") : J.str(r, "label"), r.has("line") ? null : J.str(r, "value"), () -> {
                }, true));
            }
            rows.add(new Sheet.Row(I18n.f("Saved %s", ChatStatsHistory.saved(e)), J.str(e, "url"), () -> {
            }, true));
        }).onBack(this::savedChatStats);
    }

    private void live() {
        title("Live streams", "Catching up, live pop-ups and what happens when a stream ends.");
        float[] catchUps = Options.CATCH_UP_SPEEDS;
        String[] catchUpNames = new String[catchUps.length];
        int catchUpNow = 0;
        for (int k = 0; k < catchUps.length; k++) {
            catchUpNames[k] = StreamView.speedLabel(catchUps[k]);
            if (Math.abs(catchUps[k] - store.catchUpSpeed()) < 0.01f) catchUpNow = k;
        }
        choose(label("catchUp"), note("catchUp"), StreamView.speedLabel(store.catchUpSpeed()),
                catchUpNames, catchUpNow, i -> store.setCatchUpSpeed(catchUps[i]));
        toggle(label("alerts"), note("alerts"), Alerts.enabled(), Alerts::setEnabled);
        choose(label("liveEnd"), note("liveEnd"), LiveEnd.label(store.liveEnd()), liveEndNames(),
                Arrays.asList(LiveEnd.MODES).indexOf(store.liveEnd()), i -> store.setLiveEnd(LiveEnd.MODES[i]));
    }

    static String[] liveEndNames() {
        String[] n = new String[LiveEnd.MODES.length];
        for (int k = 0; k < n.length; k++) n[k] = LiveEnd.label(LiveEnd.MODES[k]);
        return n;
    }

    private void chat() {
        title("Chat", "Configure live chat and past-stream chat replay. Hold OK while watching to change these for the stream you're on.");
        group("When to show");
        toggle(label("liveChat"), note("liveChat"), store.liveChat(), store::setLiveChat);
        if (SettingGates.offered("chatReplay")) toggle(label("chatReplay"), note("chatReplay"), store.chatVisible(), store::setChatVisible);
        group("Position & size");
        choose(label("chatPosition"), note("chatPosition"), ChatLayout.label(ChatLayout.place(store)),
                ChatLayout.labels(), ChatLayout.icons(ChatLayout.PLACES), ChatLayout.indexOf(ChatLayout.place(store)), i -> ChatLayout.setPlace(store, ChatLayout.PLACES[i]));
        choose(label("chatWidth"), note("chatWidth"), ChatLayout.sizeLabel(store.chatArea()),
                ChatLayout.sizeLabels(), ChatLayout.sizeIcons(), store.chatArea(), store::setChatArea);
        int[] textSteps = Options.CHAT_SIZES;
        choose(label("chatSize"), note("chatSize"), Options.chatSizeName(store.chatSize()),
                names(textSteps, Options::chatSizeName), at(textSteps, store.chatSize()), i -> store.setChatSize(textSteps[i]));
        group("Appearance");
        if (ChatLayout.placedOver(store)) choose(label("chatBackground"), note("chatBackground"), Options.chatBackgroundName(store.chatBackground()),
                names(Options.CHAT_BACKGROUNDS, Options::chatBackgroundName), at(Options.CHAT_BACKGROUNDS, store.chatBackground()),
                i -> store.setChatBackground(Options.CHAT_BACKGROUNDS[i]));
        toggle(label("chatBadges"), note("chatBadges"), store.chatBadges(), store::setChatBadges);
        if (StreamView.avatarsShown())
            toggle(label("chatAvatars"), note("chatAvatars"), store.chatAvatars(), store::setChatAvatars);
        toggle(label("streamerMentions"), note("streamerMentions"), store.streamerMentions(), store::setStreamerMentions);
        toggle(label("emoteOnly"), note("emoteOnly"), !store.hideEmoteOnly(), on -> store.setHideEmoteOnly(!on));
        toggle(label("bots"), note("bots"), !store.hideBots(), on -> store.setHideBots(!on));
        if (Support.anyShown()) toggle(label("showSupport"), note("showSupport"), store.showSupport(), store::setShowSupport);
        if (SettingGates.offered("showRemoved")) toggle(label("showRemoved"), note("showRemoved"), store.showRemoved(), store::setShowRemoved);
        group("Chat stats");
        toggle(label("chatStats"), note("chatStats"), store.chatStats(), store::setChatStats);
        if (store.chatStats()) toggle(label("chatStatsShown"), note("chatStatsShown"), store.chatStatsShown(), store::setChatStatsShown);
        if (store.chatStats() && store.chatStatsShown()) cornerRow("chatStatsPosition", store.chatStatsPosition(), store::setChatStatsPosition);
        if (store.chatStats()) choose(label("chatStatsKeep"), note("chatStatsKeep"), ChatStatsHistory.keepLabel(store.chatStatsKeep()),
                names(ChatStatsHistory.KEEP, ChatStatsHistory::keepLabel), at(ChatStatsHistory.KEEP, store.chatStatsKeep()), i -> store.setChatStatsKeep(ChatStatsHistory.KEEP[i]));
        if (store.chatStats() && !ChatMetric.services().isEmpty()) {
            group("Stats to display"); // one switch per row for every service: noted with the services that have it
            for (ChatMetric metric : ChatMetric.values()) if (!metric.shownIn().isEmpty())
                toggle(metric.settingLabel(), metric.servicesNote(), store.chatMetricShown(metric), on -> store.setChatMetricShown(metric, on));
        }
        group("Hidden chatters");
        hiddenChattersRow(null);
        for (Service service : ChatMetric.services()) hiddenChattersRow(service);
    }

    /** A box of chat usernames whose messages never show, with Save. */
    private void hiddenChattersRow(Service service) {
        if (service == null) {
            TextView note = Ui.text(this, "Messages from these usernames never show. Type names separated by commas, then Save.", 13, Ui.MUTED, false);
            note.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 6));
            pane.addView(note);
        }
        TextView label = Ui.text(this, service == null ? "All services" : service.label, 14, Ui.TEXT, true);
        label.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), 0, 0);
        pane.addView(label);
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        String key = Store.hiddenChattersKey(service);
        EditText field = textBox(key, "username, username", store.hiddenChattersText(service));
        field.setTag(idx++);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        flp.setMargins(0, 0, Ui.dp(this, 12), 0);
        r.addView(field, flp);
        TextView save = Ui.button(this, "Save");
        save.setOnClickListener(v -> {
            store.setHiddenChatters(service, field.getText().toString());
            drafts.done(key);
            field.setText(drafts.show(key, store.hiddenChattersText(service)));
            Ui.notice(this, I18n.t(store.hiddenChattersText(service).isEmpty() ? "No hidden chatters" : "Saved"));
        });
        Ui.onKeyboardAction(field, null, (v, id, e) -> {
            save.requestFocus();
            return false;
        });
        save.setTag(idx++);
        r.addView(save);
        pane.addView(r);
    }

    private void channels() {
        title("Add channels", "Type names separated by commas (for example channelname, anotherchannel), then Add. Easier to type on the phone & computer page.");
        for (Service s : Service.values()) if (SettingGates.offered("add:" + s.name())) namesRow(s);
        group("More ways");
        link("Import from a computer or phone", "Lists, links, Google Takeout for YouTube, saved Kick, Rumble, Twitch and YouTube pages", () -> PhoneActivity.open(this));
        if (((TwitchProvider) Provider.of(Service.TWITCH)).signedIn()) link("Import my Twitch follows", "Follow the channels your Twitch account follows", this::importTwitch);
    }

    /** One service's name box with its Add button (Twitch's says what's needed until it's set up). */
    private void namesRow(Service s) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        View chip = Ui.serviceLabel(this, s, 14);
        r.addView(chip, new LinearLayout.LayoutParams(Ui.dp(this, 116), ViewGroup.LayoutParams.WRAP_CONTENT));
        String setup = s == Service.TWITCH ? Importer.twitchSetupNeeded() : null;
        EditText field = textBox("add:" + s.name(), setup != null ? (Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty() ? "Add your Twitch client ID first" : "Sign in to Twitch first")
                : s == Service.YOUTUBE || s == Service.ODYSEE ? "@handle, @handle" : s == Service.RUMBLE || s == Service.BITCHUTE ? "ChannelName, ChannelName" : "username, username", "");
        field.setTextSize(16);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        flp.setMargins(Ui.dp(this, 8), 0, Ui.dp(this, 12), 0);
        r.addView(field, flp);
        TextView go;
        if (setup != null) {
            field.setEnabled(false);
            field.setFocusable(false);
            field.setAlpha(0.6f);
            go = Ui.button(this, "Set up Twitch");
            go.setOnClickListener(v -> {
                section = TWITCH;
                build(true);
                focusNav();
            });
        } else {
            field.setTag(idx++);
            go = Ui.button(this, "Add");
            go.setOnClickListener(v -> {
                String names = field.getText().toString().trim();
                if (names.isEmpty()) {
                    field.requestFocus();
                    return;
                }
                ProgressPill pill = ProgressPill.of(this);
                String wait = ProgressPill.key("import", new Object()); // this press's own: another Add still running keeps the pill up
                pill.begin(wait, I18n.t("Adding…"));
                Workers.run(() -> { // not on io: History & storage's counts would wait behind a long import
                    Outcome done = Importer.run(names, s.name().toLowerCase(Locale.ROOT));
                    main.post(() -> {
                        pill.end(wait);
                        if (isFinishing() || isDestroyed()) return;
                        Ui.notice(this, J.brief(done.text));
                        if (done.ok) {
                            drafts.done("add:" + s.name());
                            EditText box = boxes.get("add:" + s.name()); // the one on screen now, if the settings were drawn again meanwhile
                            if (box != null) box.setText("");
                        }
                    });
                });
            });
            Ui.onKeyboardAction(field, null, (v, id, e) -> {
                go.requestFocus();
                return false;
            });
        }
        go.setTag(idx++);
        r.addView(go);
        pane.addView(r);
    }

    private void importTwitch() {
        ProgressPill pill = ProgressPill.of(this);
        pill.begin("twitchFollows", I18n.t("Getting the channels you follow on Twitch…"));
        Workers.run(() -> {
            String msg = Importer.importTwitchAccount().text;
            main.post(() -> {
                pill.end("twitchFollows");
                if (!isFinishing() && !isDestroyed()) Ui.notice(this, J.brief(msg));
            });
        });
    }

    private void twitch() {
        title("Twitch", "A one-time setup, about 5 minutes: add your Twitch client ID, then sign in with a short code at twitch.tv/activate. You can sign in here or from the phone & computer page.");
        TwitchProvider p = (TwitchProvider) Provider.of(Service.TWITCH);
        boolean hasId = !Keys.get(Keys.TWITCH_CLIENT_ID).isEmpty();
        group("Status");
        String status = !hasId ? "Not set up" : p.signedIn() ? (p.auth().userName().isEmpty() ? "Signed in" : I18n.f("Signed in as %s", p.auth().userName()))
                : p.hasSecret() ? "Ready" : "Ready to sign in";
        String step = !hasId ? "Step 1: add your Twitch client ID" : p.signedIn() || p.hasSecret() ? "Twitch works in search, live lists and channels" : "Step 2: sign in with a code";
        row(status, step, null, () -> {
        });
        boolean playerSigned = TwitchPlayerLogin.signedIn();
        if (playerSigned) {
            row("Ad-free player (Turbo & subs)", "Signed in on this TV · your Twitch Turbo and channel subs apply to playback", "Signed in ✓", () -> {
            });
        }
        group("Set up");
        link("How to set up Twitch", "Step by step: get a client ID, then link Sidestream at twitch.tv/activate", () -> TwitchGuide.show(this));
        if (!hasId) link("Add your Twitch client ID", "Opens the phone & computer page to paste it in", () -> PhoneActivity.open(this));
        if (hasId && !p.signedIn()) {
            link(p.hasSecret() ? "Sign in to import your follows" : "Sign in to Twitch", "Shows a code to enter at twitch.tv/activate", () -> CodeLogin.open(this, Service.TWITCH));
        }
        if (p.signedIn()) {
            link("Import my follows", "Follow the channels your Twitch account follows", this::importTwitch);
            final int my = idx;
            link("Sign out of Twitch", null, () -> {
                WebTwitch.cancel();
                p.signOut();
                TwitchPlayerLogin.signOut();
                Ui.notice(this, I18n.t("Signed out of Twitch"));
                rebuild(my);
            });
        }
        if (!TwitchPlayerLogin.signedIn()) {
            group("Ad-free (Twitch Turbo & subs)");
            link("Sign in to Twitch player", "Optional: sign in so your Twitch Turbo and channel subs play ad-free",
                    () -> TwitchPlayerLogin.open(this));
        }
        if (!hasId) return;
        group("Twitch client ID");
        toggle("Show your Twitch client ID", showId ? Keys.get(Keys.TWITCH_CLIENT_ID)
                : Keys.entered(Keys.TWITCH_CLIENT_ID) ? "Entered on this TV" : "Built into the app", showId, on -> showId = on);
        link("Change your Twitch client ID", "Opens the phone & computer page to paste it in", () -> PhoneActivity.open(this));
        if (Keys.entered(Keys.TWITCH_CLIENT_ID)) {
            final int my = idx;
            link("Remove your Twitch client ID", "Twitch stops working until you add one again", () -> confirm("Remove your Twitch client ID?", "🗑  Yes, remove it", () -> {
                for (String k : Keys.ALL) Keys.set(k, "");
                rebuild(my);
            }));
        }
    }

    private void backup() {
        title("Backup & sync", "Copy your follows, groups and settings to another TV, or save them to a file.");
        link("Sync with another TV", "Find other TVs running Sidestream on your network and transfer follows, groups, settings and keys directly",
                () -> TvSync.openSheet(this, main));
        link("Save or restore a backup", "Opens the phone & computer page: choose Backup & sync there", () -> PhoneActivity.open(this));
    }

    private void diagnostics(String title, java.util.Map<String, String> data) {
        Sheet.show(this, title, rows -> {
            for (java.util.Map.Entry<String, String> e : data.entrySet())
                rows.add(new Sheet.Row(e.getKey(), e.getValue(), () -> {}, false));
        });
    }

    /**
     * What a section read off the main thread, kept on screen while it's read again, so the rows (and the cursor on
     * them) stay put; "Loading…" shows only before the first read.
     */
    static final class Loaded<T> {
        T shown;
        private boolean fresh;

        /** Whether to read again: not for the redraw a new read itself causes. */
        boolean stale() {
            boolean s = !fresh;
            fresh = false;
            return s;
        }

        /** A read came in; true when the rows need redrawing. */
        boolean loaded(T now) {
            fresh = !java.util.Objects.equals(now, shown);
            shown = now;
            return fresh;
        }
    }

    /** What History & storage shows from the TV's saved files: the clear-up rows, the saved chat stats, the cache's size. */
    static final class HistoryRows {
        final java.util.List<HistoryActions.Item> items;
        final int saved;
        final String cache;

        HistoryRows(java.util.List<HistoryActions.Item> items, int saved, String cache) {
            this.items = items;
            this.saved = saved;
            this.cache = cache;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof HistoryRows)) return false;
            HistoryRows r = (HistoryRows) o;
            return saved == r.saved && cache.equals(r.cache) && items.equals(r.items);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(items, saved, cache);
        }
    }

    private final Loaded<HistoryRows> historyRows = new Loaded<>();
    private int historyRequest;

    private void history() {
        title("History & storage", "What Sidestream remembers about your watching, and the space its saved files take, kept only on this TV. Clear any of it here.");
        final int request = ++historyRequest;
        final HistoryRows shown = historyRows.shown;
        final String wait = "history#" + request; // this read's own: an earlier one ending can't take its pill down
        if (historyRows.stale()) readHistory(null, () -> ProgressPill.of(this).end(wait), -1);
        if (shown == null) { // the first read: the pill says so, the rows come with it
            ProgressPill.of(this).begin(wait, I18n.t("Loading…"));
            return;
        }
        String lastGroup = null;
        for (HistoryActions.Item it : shown.items) { // the phone page shows the same list
            if (it.group != null && !it.group.equals(lastGroup)) group(it.group);
            lastGroup = it.group;
            clearRow(it.label, it.note, it.any, it.run);
        }
        link(I18n.f("Saved chat stats (%d)", shown.saved), shown.saved == 0 ? "Each stream's chat stats are saved when you leave it (Settings ▶ Chat ▶ Chat stats)"
                : "Choose one to see its stats", this::savedChatStats);
        group("Storage");
        link("Storage dashboard", null, () -> loadThenShow("storage", Diagnostics.Storage::new,
                storage -> diagnostics("Storage dashboard", storage.rows)));
        final int my = idx;
        row("Clear cache", "Saved pictures, emotes, hype maps and web pages · they download again when needed", shown.cache + " ›", () ->
                confirm(I18n.t("Clear cache") + "?", "🗑  Yes, clear it", () -> CacheLimit.clearAll(() -> {
                    if (!isDestroyed()) readHistory(null, this::cleared, my);
                })));
        choose(label("cacheMax"), note("cacheMax"), CacheLimit.label(CacheLimit.maxMb()),
                names(CacheLimit.SIZES_MB, CacheLimit::label), at(CacheLimit.SIZES_MB, CacheLimit.maxMb()), i -> CacheLimit.setMaxMb(CacheLimit.SIZES_MB[i]));
    }

    /**
     * Reads History & storage's rows in the background ({@code first}, e.g. a clear, runs there before), then on the
     * main thread runs {@code then} and redraws the section if anything changed: keeping {@code keepIdx} focused, or
     * where it was (-1).
     */
    private void readHistory(Runnable first, Runnable then, int keepIdx) {
        final int request = historyRequest;
        io.execute(() -> {
            if (first != null) try {
                first.run();
            } catch (RuntimeException e) { // nothing was cleared (or not all of it): say so, not "Cleared"
                Crashes.warn("History & storage: clear failed", e);
                main.post(() -> {
                    if (!isDestroyed()) Ui.notice(this, I18n.f("Couldn't clear it: %s", e.getClass().getSimpleName()));
                });
                return;
            }
            int saved = ChatStatsHistory.count();
            HistoryRows now = new HistoryRows(HistoryActions.items(store, saved), saved, Stats.bytes(CacheLimit.size()));
            main.post(() -> {
                if (then != null) then.run();
                if (isDestroyed() || isFinishing() || request != historyRequest || !HISTORY.equals(section)) return;
                if (!historyRows.loaded(now)) return;
                if (keepIdx < 0) build(false);
                else rebuild(keepIdx);
            });
        });
    }

    /** Cleared or shown again from the phone page: the section that lists it is drawn again if it now says something else. */
    @Override
    public void savedChanged() {
        if (HISTORY.equals(section)) readHistory(null, null, -1);
        else if (WATCHING.equals(section) && store.hiddenChannels().size() != hiddenShown) build(false);
    }

    private void cleared() {
        if (!isDestroyed()) Ui.notice(this, I18n.t("Cleared"));
    }

    /** A row that asks first, then clears (in the background) and shows the section again. */
    private void clearRow(String label, String note, boolean any, Runnable clear) {
        final int my = idx;
        link(label, any ? note : I18n.t("Nothing to clear"), () -> {
            if (!any) return;
            confirm(I18n.t(label) + "?", "🗑  Yes, clear it", () -> readHistory(clear, this::cleared, my));
        });
    }

    private void about() {
        title("About & updates", I18n.f("Sidestream %s · a lightweight TV app for BitChute, Kick, Odysee, Rumble, Twitch, Vaughn Live and YouTube.", BuildConfig.VERSION_NAME));
        final int my = idx;
        link("Check for updates", "Looks for a newer Sidestream on GitHub; your follows, settings and keys stay when it updates",
                () -> Updater.checkAndOffer(this)); // the same check as from the phone page
        toggle(label("autoUpdate"), note("autoUpdate"), Updater.autoCheck(), Updater::setAutoCheck);
        // Only on a TV that blocks it until allowed; gone once allowed (this section is built again on return).
        Intent allow = ReopenAfterUpdate.allowScreen(this);
        if (allow != null) link("Open again after updates", "Allow Sidestream here, so it comes back by itself after it updates", () -> {
            try {
                startActivity(allow);
            } catch (RuntimeException e) {
                Ui.notice(this, I18n.t("The TV's settings didn't open"));
            }
        });
        link("Startup diagnostics", null, () -> diagnostics("Startup diagnostics", Diagnostics.startup()));
        group("Privacy");
        // Short points, one per line (each translated on its own); the phone & computer page shows the same.
        LinearLayout priv = new LinearLayout(this);
        priv.setOrientation(LinearLayout.VERTICAL);
        priv.setBackground(Ui.rounded(Ui.CARD, Ui.dp(this, 12)));
        priv.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 12));
        for (String line : PRIVACY) {
            TextView t = Ui.rawText(this, "•  " + I18n.t(line), 15, Ui.MUTED, false);
            t.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            priv.addView(t);
        }
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Ui.dp(this, 6);
        pane.addView(priv, plp);
    }

    // ---------------- helpers ----------------

    static String startLabel(String s) {
        if (s.equals("last")) return "Last live channel";
        if (s.startsWith("lineup:")) return I18n.f("Line-up \"%s\"", s.substring(7));
        return "Home";
    }

    static String liveSortLabel(String s) {
        return s.equals("newest") ? "Most recently started" : s.equals("name") ? "By name" : "Most viewers";
    }

    /** Moves Home's row {@code id} in the order saved now: the phone page may have changed it since this was drawn. */
    private void moveRow(String id, int step, int firstIdx) {
        List<String> now = store.homeRows(), o = movedRow(now, id, step);
        if (!o.equals(now)) store.setHomeRows(o);
        rebuild(firstIdx + o.indexOf(id));
    }

    /** {@code order} with {@code id} moved {@code step} places (up: less than 0), no further than the top or bottom. */
    static List<String> movedRow(List<String> order, String id, int step) {
        List<String> o = new ArrayList<>(order);
        int from = o.indexOf(id);
        if (from >= 0) Store.moveItem(o, from, Math.max(0, Math.min(o.size() - 1, from + step)));
        return o;
    }

    // ---------------- keys ----------------

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (Sheet.key(this, e)) return true;
        if (side.secondaryKey(e, false)) return true;
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN) {
            held = down && e.getRepeatCount() > 0;
            if (inNav) {
                if (!down) {
                    main.removeCallbacks(buildPane);
                    buildPane.run();
                } else {
                    int i = nav.indexOfChild(getCurrentFocus());
                    int to = SideBar.nextEntry(i, nav.getChildCount(), k == KeyEvent.KEYCODE_DPAD_DOWN);
                    if (to != i) nav.getChildAt(to).requestFocus();
                }
                return true;
            }
        }
        View f = getCurrentFocus();
        if (f != null && Ui.isInside(f, nav)) {
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down) focusPane();
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down && e.getRepeatCount() == 0) side.focus();
                return true;
            }
        } else if (f != null && Ui.isInside(f, pane)) {
            boolean atStart = !(f instanceof EditText) || ((EditText) f).getSelectionStart() == 0;
            if (k == KeyEvent.KEYCODE_DPAD_LEFT && atStart) {
                View next = android.view.FocusFinder.getInstance().findNextFocus((ViewGroup) f.getRootView(), f, View.FOCUS_LEFT);
                if (next == null || !Ui.isInside(next, pane)) {
                    if (down) focusNav();
                    return true;
                }
            }
            if ((k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN) && android.view.FocusFinder.getInstance()
                    .findNextFocus(pane, f, k == KeyEvent.KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN : View.FOCUS_UP) == null) {
                // The first or last row: what's past it may still scroll in, but the highlight stays. Android would
                // take it to the section list, which hands it back: a flash there for every repeat of a held key.
                super.dispatchKeyEvent(e);
                return true;
            }
            if (k == KeyEvent.KEYCODE_BACK) {
                // Back from the settings goes to the section list first (a text box's keyboard closes before that).
                if (down && e.getRepeatCount() == 0) {
                    if (Ui.keyboardShowing(this)) Ui.hideKeyboard(f);
                    else focusNav();
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }
}

package app.rewind;

import android.app.Activity;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * The settings the phone & computer page shows and changes, the same choices as Settings on the TV.
 * Left on the TV: row order, hidden channels, clearing history, and Twitch & keys (which have their own tabs).
 */
final class WebSettings {
    private WebSettings() {
    }

    /** One setting: a switch, a list of choices, or a list of names. */
    private static final class Item {
        final String id, label, note, type;
        final Supplier<String> get;
        final Consumer<String> set;
        /** The list of names it is one service's part of, for the page's words; null for every other setting. */
        NameList list;
        final String[][] options; // {value, label}, {value, label, icon path} or {value, label, icon path, the icon's colour}

        Item(String id, String label, String note, String type, Supplier<String> get, Consumer<String> set, String[][] options) {
            this.id = id;
            this.label = label;
            this.note = note;
            this.type = type;
            this.get = get;
            this.set = set;
            this.options = options;
        }
    }

    private static final class Group {
        final String id, title, desc;
        final List<Item> items = new ArrayList<>();

        Group(String id, String title, String desc) {
            this.id = id;
            this.title = title;
            this.desc = desc;
        }

        Group bool(String id, String label, String note, Supplier<Boolean> get, Consumer<Boolean> set) {
            items.add(new Item(id, label, note, "bool", () -> String.valueOf(get.get()), v -> set.accept(Boolean.parseBoolean(v)), null));
            return this;
        }

        Group choice(String id, String label, String note, String[][] options, Supplier<String> get, Consumer<String> set) {
            items.add(new Item(id, label, note, "choice", get, v -> {
                for (String[] o : options) if (o[0].equals(v)) { set.accept(v); return; }
            }, options));
            return this;
        }

        Group ints(String id, String label, String note, int[] steps, IntFunction<String> name, Supplier<Integer> get, Consumer<Integer> set) {
            String[][] o = new String[steps.length][];
            for (int i = 0; i < steps.length; i++) o[i] = new String[]{String.valueOf(steps[i]), name.apply(steps[i])};
            return choice(id, label, note, o, () -> String.valueOf(get.get()), v -> set.accept(Integer.parseInt(v)));
        }

        /** Keeps the setting just added only when it's offered (see {@link SettingGates}). */
        Group only(boolean offered) {
            if (!offered) items.remove(items.size() - 1);
            return this;
        }

        /** A sub-heading inside the section, like the TV's (e.g. "Position & size"). */
        Group heading(String title) {
            return heading(title, null);
        }

        /** {@code note}: said at the top of the box under the heading, for all that's in it. */
        Group heading(String title, String note) {
            items.add(new Item("h_" + items.size(), title, note, "heading", () -> "", null, null));
            return this;
        }

        /** A small title inside the box, over the settings that follow it (a group among Stats to display). */
        Group sub(String title) {
            items.add(new Item("g_" + items.size(), title, null, "sub", () -> "", null, null));
            return this;
        }

        /** Hidden channels, each with Show again (like Watching → Hidden channels on the TV). */
        Group hidden(Store s) {
            items.add(new Item("unhide", "Hidden channels", "Hide a channel from its page, or hold OK on its tile, to stop it being suggested", "hidden", () -> {
                JSONArray a = new JSONArray();
                for (Store.Followed f : s.hiddenChannels()) {
                    try {
                        a.put(new JSONObject().put("key", f.key()).put("name", f.name).put("service", f.service.label));
                    } catch (JSONException ignored) {
                    }
                }
                return a.toString();
            }, key -> {
                for (Store.Followed f : s.hiddenChannels()) {
                    if (!f.key().equalsIgnoreCase(key)) continue;
                    s.setHidden(f.channel(), false);
                }
            }, null));
            return this;
        }

        /**
         * One service's part of a list of names, like the TV's: the page lists its entries, each with a button that takes
         * it off, under a box that adds one more. It sends "+name" to add and "-name" to take off.
         */
        Group names(Store s, NameList list, Service service) {
            Item it = new Item(list.key(service), service.label, null, "names",
                    () -> new JSONArray(s.names(list, service)).toString(), v -> addOrRemove(s, list, service, v), null);
            it.list = list;
            items.add(it);
            return this;
        }
    }

    /** What the page sends for a service's list: "+name" adds it, "-name" takes it off; anything else is left alone. */
    static void addOrRemove(Store s, NameList list, Service service, String sent) {
        if (sent.startsWith("+") || sent.startsWith("-")) s.setName(list, service, sent.substring(1), sent.charAt(0) == '+');
    }

    /** A highlight's colour, like the TV: where its service is shown, also while that highlight is switched off; a swatch before each colour's name. */
    private static void color(Group chat, Store s, Highlight h) {
        if (!SettingGates.offered(h.key)) return;
        String[][] o = new String[Highlight.COLORS.length][];
        for (int i = 0; i < o.length; i++)
            o[i] = new String[]{String.valueOf(Highlight.COLORS[i]), Highlight.colorName(Highlight.COLORS[i]), Icons.DOT, String.format("#%06X", Highlight.COLORS[i] & 0xFFFFFF)};
        chat.choice(h.key, SettingsActivity.label(h.key), SettingsActivity.note(h.key), o, () -> String.valueOf(s.highlightColor(h)), v -> s.setHighlightColor(h, Integer.parseInt(v)));
    }

    /** The corners Stream health and Chat stats can sit in. */
    private static String[][] cornerOpts() {
        String[][] o = new String[StreamHealth.CORNERS.length][];
        String[] icons = StreamHealth.cornerIcons();
        for (int i = 0; i < o.length; i++) o[i] = new String[]{StreamHealth.CORNERS[i], StreamHealth.CORNER_NAMES[i], icons[i]};
        return o;
    }

    private static List<Group> groups(Store s) {
        List<Group> out = new ArrayList<>();

        String[][] menuLangs = new String[I18n.CODES.length][];
        for (int i = 0; i < I18n.CODES.length; i++) menuLangs[i] = new String[]{I18n.CODES[i], I18n.name(I18n.CODES[i])};
        Group language = new Group("language", "Language", "The language of Sidestream's menus")
                .choice("lang", "Menu language", "The language of Sidestream's menus on the TV", menuLangs, s::language, v -> {
                    s.setLanguage(v);
                    I18n.set(Provider.app, v);
                });
        out.add(language);

        Group services = new Group("services", "Services", "Choose whose streams appear in Continue watching, Following, Live now, Search and multi-view.");
        for (Service x : Service.values()) {
            String note = Provider.of(x).ready() ? null : Provider.of(x).notReadyReason();
            services.bool("svc_" + x.name(), x.label, note, () -> Provider.shown(x), on -> Provider.setShown(x, on));
        }
        out.add(services);

        IntFunction<String> limitName = n -> n == 0 ? "No limit" : I18n.streams(n);
        List<String> starts = new ArrayList<>(Arrays.asList("home", "last"));
        for (Store.Lineup l : s.lineups()) starts.add("lineup:" + l.name);
        String[][] startOpts = new String[starts.size()][];
        for (int i = 0; i < starts.size(); i++) startOpts[i] = new String[]{starts.get(i), SettingsActivity.startLabel(starts.get(i))};
        // The same sub-headings and order as Settings → Home screen on the TV.
        String[] sorts = {"viewers", "newest", "name"};
        String[][] sortOpts = new String[sorts.length][];
        for (int i = 0; i < sorts.length; i++) sortOpts[i] = new String[]{sorts[i], SettingsActivity.liveSortLabel(sorts[i])};
        Group home = new Group("home", "Home screen", "The rows on the home screen, in order. Show or hide them here; move them in Settings on the TV.")
                .choice("startScreen", "When Sidestream starts", "What opens first", startOpts, s::startScreen, s::setStartScreen)
                .bool("watchTogether", SettingsActivity.label("watchTogether"), SettingsActivity.note("watchTogether"), s::watchTogetherCard, s::setWatchTogetherCard)
                .heading("Continue watching row")
                .ints("continueLimit", "How many", "Most recently watched first", Store.CONTINUE_COUNTS, limitName, s::continueLimit, s::setContinueLimit)
                .heading("Live now row")
                .choice("liveSort", SettingsActivity.label("liveSort"), SettingsActivity.note("liveSort"), sortOpts, s::liveSort, s::setLiveSort)
                .ints("liveCheck", SettingsActivity.label("liveCheck"), SettingsActivity.note("liveCheck"), Store.LIVE_CHECK_SECS, Store::liveCheckLabel, Store::liveCheckSec, s::setLiveCheckSec)
                .bool("liveRefreshInfo", SettingsActivity.label("liveRefreshInfo"), SettingsActivity.note("liveRefreshInfo"), Store::liveRefreshInfo, s::setLiveRefreshInfo)
                .heading("Past streams row")
                .ints("pastCount", "How many", "Newest first, from every service together", Store.PAST_COUNTS, I18n::streams, s::pastCount, s::setPastCount)
                .ints("pastDays", "How far back", "Leave out older streams", Store.PAST_DAYS, SettingsActivity::pastDaysLabel, s::pastDays, s::setPastDays)
                .ints("pastPerService", "Most from one service", "So one service doesn't crowd out the others", Store.PAST_PER_SERVICE, limitName, s::pastPerService, s::setPastPerService)
                .heading("Group rows")
                .ints("groupTotal", "How many", "Each group's newest streams, live first", Store.GROUP_TOTALS, limitName, s::groupTotal, s::setGroupTotal)
                .ints("groupPerStreamer", "Per streamer", "So one streamer doesn't fill the row", Store.GROUP_PER_STREAMER, limitName, s::groupPerStreamer, s::setGroupPerStreamer)
                .heading("Recently watched row")
                .ints("recentLimit", "How many", "Most recently watched first", Store.RECENT_COUNTS, I18n::channels, s::recentLimit, s::setRecentLimit)
                .heading("Rows");
        List<String> rowOrder = s.homeRows();
        for (int i = 0; i < rowOrder.size(); i++) {
            String row = rowOrder.get(i);
            home.bool("row_" + row, (i + 1) + ".  " + WebWords.t(Store.homeRowLabel(row)), null, () -> s.homeRowShown(row), on -> s.setHomeRowShown(row, on));
        }
        out.add(home);

        out.add(new Group("watching", "Watching", "Playing past streams and how video looks.")
                .bool("lowMemory", SettingsActivity.label("lowMemory"), SettingsActivity.note("lowMemory"), s::lowMemory, s::setLowMemory)
                .bool("autoRecover", SettingsActivity.label("autoRecover"), SettingsActivity.note("autoRecover"), s::autoRecover, s::setAutoRecover)
                .bool("autoNext", SettingsActivity.label("autoNext"), SettingsActivity.note("autoNext"), s::autoNext, s::setAutoNext)
                .bool("captions", SettingsActivity.label("captions"), SettingsActivity.note("captions"), s::captions, s::setCaptions)
                .only(SettingGates.offered("captions"))
                .bool("evenVolume", SettingsActivity.label("evenVolume"), SettingsActivity.note("evenVolume"), s::evenVolume, s::setEvenVolume)
                .ints("seekStep", SettingsActivity.label("seekStep"), SettingsActivity.note("seekStep"), Options.SEEK_STEPS, Options::seekName, s::seekStepSec, s::setSeekStepSec)
                .ints("maxQuality", SettingsActivity.label("maxQuality"), SettingsActivity.note("maxQuality"), Options.QUALITIES,
                        Options::qualityName, s::maxQuality, s::setMaxQuality)
                .ints("reminder", SettingsActivity.label("reminder"), SettingsActivity.note("reminder"), Options.REMINDER_HOURS,
                        Options::reminderName, Stats::reminderHours, Stats::setReminderHours)
                .hidden(s));
        Group watching = out.get(out.size() - 1);
        // Like the TV: the seek bar's pictures for the services shown.
        if (SettingGates.offered("seekBar")) watching.heading("Seek bar");
        if (SettingGates.offered("hypeMap")) watching.bool("hypeMap", SettingsActivity.label("hypeMap"), SettingsActivity.note("hypeMap"), s::hypeMap, s::setHypeMap);
        if (SettingGates.offered("clipsShown")) watching.bool("clipsShown", SettingsActivity.label("clipsShown"), SettingsActivity.note("clipsShown"), s::clipsShown, s::setClipsShown);
        if (SettingGates.offered("replaysShown")) watching.bool("replaysShown", SettingsActivity.label("replaysShown"), SettingsActivity.note("replaysShown"), s::replaysShown, s::setReplaysShown);
        if (SettingGates.offered("skipMuted")) watching.bool("skipMuted", SettingsActivity.label("skipMuted"), SettingsActivity.note("skipMuted"), s::skipMuted, s::setSkipMuted);
        watching.heading("Stream health")
                .bool("healthShown", SettingsActivity.label("healthShown"), SettingsActivity.note("healthShown"), s::healthShown, s::setHealthShown);
        // Like the TV: where it sits only while it's shown.
        if (s.healthShown()) out.get(out.size() - 1).choice("healthPosition", SettingsActivity.label("healthPosition"), SettingsActivity.note("healthPosition"),
                cornerOpts(), s::healthPosition, s::setHealthPosition);
        watching.heading("Device status")
                .bool("deviceShown", SettingsActivity.label("deviceShown"), SettingsActivity.note("deviceShown"), s::deviceShown, s::setDeviceShown);
        if (s.deviceShown()) out.get(out.size() - 1).choice("devicePosition", SettingsActivity.label("devicePosition"), SettingsActivity.note("devicePosition"),
                cornerOpts(), s::devicePosition, s::setDevicePosition);

        float[] catchUps = Options.CATCH_UP_SPEEDS;
        String[][] catchOpts = new String[catchUps.length][];
        for (int i = 0; i < catchUps.length; i++) catchOpts[i] = new String[]{String.valueOf(catchUps[i]), StreamView.speedLabel(catchUps[i])};
        String[][] endOpts = new String[LiveEnd.MODES.length][];
        for (int i = 0; i < endOpts.length; i++) endOpts[i] = new String[]{LiveEnd.MODES[i], LiveEnd.label(LiveEnd.MODES[i])};
        out.add(new Group("live", "Live streams", "Catching up, live pop-ups and what happens when a stream ends.")
                .choice("catchUp", SettingsActivity.label("catchUp"), SettingsActivity.note("catchUp"), catchOpts, () -> {
                    float now = s.catchUpSpeed();
                    for (float f : catchUps) if (Math.abs(f - now) < 0.01f) return String.valueOf(f);
                    return String.valueOf(now);
                }, v -> s.setCatchUpSpeed(Float.parseFloat(v)))
                .bool("alerts", SettingsActivity.label("alerts"), SettingsActivity.note("alerts"), Alerts::enabled, Alerts::setEnabled)
                .choice("liveEnd", SettingsActivity.label("liveEnd"), SettingsActivity.note("liveEnd"), endOpts, s::liveEnd, s::setLiveEnd));

        String[] posLabels = ChatLayout.labels();
        String[][] posOpts = new String[ChatLayout.PLACES.length][];
        String[] posIcons = ChatLayout.icons(ChatLayout.PLACES);
        for (int i = 0; i < posOpts.length; i++) posOpts[i] = new String[]{ChatLayout.PLACES[i], posLabels[i], posIcons[i]};
        String[] sizeLabels = ChatLayout.sizeLabels();
        String[][] sizeOpts = new String[sizeLabels.length][];
        String[] sizeIcons = ChatLayout.sizeIcons();
        for (int i = 0; i < sizeOpts.length; i++) sizeOpts[i] = new String[]{String.valueOf(i), sizeLabels[i], sizeIcons[i]};
        Group chat = new Group("chat", "Chat", "Configure live chat and past-stream chat replay. Hold OK while watching to change these for the stream you're on.")
                .heading("When to show")
                .bool("liveChat", SettingsActivity.label("liveChat"), SettingsActivity.note("liveChat"), s::liveChat, s::setLiveChat)
                .bool("chatReplay", SettingsActivity.label("chatReplay"), SettingsActivity.note("chatReplay"), s::chatVisible, s::setChatVisible)
                .only(SettingGates.offered("chatReplay"));
        chat.heading("Position & size")
                .choice("chatPosition", SettingsActivity.label("chatPosition"), SettingsActivity.note("chatPosition"), posOpts, () -> ChatLayout.place(s), v -> ChatLayout.setPlace(s, v))
                .choice("chatWidth", SettingsActivity.label("chatWidth"), SettingsActivity.note("chatWidth"), sizeOpts, () -> String.valueOf(s.chatArea()), v -> s.setChatArea(Integer.parseInt(v)))
                .ints("chatSize", SettingsActivity.label("chatSize"), SettingsActivity.note("chatSize"), Options.CHAT_SIZES, Options::chatSizeName, s::chatSize, s::setChatSize)
                .heading("Appearance")
                .ints("chatBackground", SettingsActivity.label("chatBackground"), SettingsActivity.note("chatBackground"), Options.CHAT_BACKGROUNDS,
                        Options::chatBackgroundName, s::chatBackground, s::setChatBackground)
                .only(ChatLayout.placedOver(s)) // like the TV: only with chat over the video
                .bool("chatBadges", SettingsActivity.label("chatBadges"), SettingsActivity.note("chatBadges"), s::chatBadges, s::setChatBadges);
        // Like the TV: only when a chat that shows profile pictures is in use.
        if (StreamView.avatarsShown())
            chat.bool("chatAvatars", SettingsActivity.label("chatAvatars"), SettingsActivity.note("chatAvatars"), s::chatAvatars, s::setChatAvatars);
        chat.bool("emoteOnly", SettingsActivity.label("emoteOnly"), SettingsActivity.note("emoteOnly"), () -> !s.hideEmoteOnly(), on -> s.setHideEmoteOnly(!on))
                .bool("bots", SettingsActivity.label("bots"), SettingsActivity.note("bots"), () -> !s.hideBots(), on -> s.setHideBots(!on));
        // Like the TV: only when a service that's shown can put support in its chat.
        if (Support.anyShown()) chat.bool("showSupport", SettingsActivity.label("showSupport"), SettingsActivity.note("showSupport"), s::showSupport, s::setShowSupport);
        // Like the TV's Highlights page: a part for each highlight (there a menu of its own), with its switch and, while
        // it's on, the colour of its box; for the words, the colour and each service's list.
        chat.heading("Highlights");
        List<Service> chatServices = ChatMetric.services();
        for (Highlight h : Highlight.values()) {
            if (!h.offered(Provider::shown)) continue;
            chat.sub(h.title);
            switch (h) {
                case PINNED:
                    chat.bool(Store.PINNED_MESSAGES, SettingsActivity.label(Store.PINNED_MESSAGES), SettingsActivity.note(Store.PINNED_MESSAGES), s::pinnedMessages, s::setPinnedMessages);
                    break;
                case MENTION:
                    chat.bool("streamerMentions", SettingsActivity.label("streamerMentions"), SettingsActivity.note("streamerMentions"), s::streamerMentions, s::setStreamerMentions);
                    break;
                case REMOVED: // only Twitch says when a moderator removes a message
                    chat.ints("removedMessages", SettingsActivity.label("removedMessages"), SettingsActivity.note("removedMessages"),
                            Options.REMOVED, Options::removedName, s::removedMessages, s::setRemovedMessages);
                    break;
                default:
            }
            color(chat, s, h);
            if (h == Highlight.WORD) for (Service service : chatServices) chat.names(s, NameList.WORDS, service);
        }
        chat.heading("Chat stats")
                .bool("chatStats", SettingsActivity.label("chatStats"), SettingsActivity.note("chatStats"), s::chatStats, s::setChatStats);
        // Like the TV: its other option only while collecting is on.
        if (s.chatStats()) chat.bool("chatStatsShown", SettingsActivity.label("chatStatsShown"), SettingsActivity.note("chatStatsShown"), s::chatStatsShown, s::setChatStatsShown);
        if (s.chatStats() && s.chatStatsShown()) chat.choice("chatStatsPosition", SettingsActivity.label("chatStatsPosition"), SettingsActivity.note("chatStatsPosition"),
                cornerOpts(), s::chatStatsPosition, s::setChatStatsPosition);
        if (s.chatStats()) chat.ints("chatStatsKeep", SettingsActivity.label("chatStatsKeep"), SettingsActivity.note("chatStatsKeep"), ChatStatsHistory.KEEP,
                ChatStatsHistory::keepLabel, s::chatStatsKeep, s::setChatStatsKeep);
        if (s.chatStats() && !ChatMetric.services().isEmpty()) {
            chat.heading("Stats to display"); // one switch per row for every service, in the TV's groups
            ChatMetric.grouped(metric -> !metric.shownIn().isEmpty(), chat::sub,
                    metric -> chat.bool(metric.key(), metric.settingLabel(), metric.servicesNote(), () -> s.chatMetricShown(metric), on -> s.setChatMetricShown(metric, on)));
        }
        chat.heading(NameList.HIDDEN.title, NameList.HIDDEN.note); // said once, above the services' boxes
        chat.bool(Store.HIDE_HIDDEN_REPLIES, SettingsActivity.label("hiddenReplies"), SettingsActivity.note("hiddenReplies"), s::hideHiddenReplies, s::setHideHiddenReplies);
        for (Service service : chatServices) chat.names(s, NameList.HIDDEN, service);
        out.add(chat);

        // Shown in the About tab, like About & updates on the TV.
        // On the page's Add channels tab, like Settings ▶ Add channels on the TV.
        out.add(new Group("channels", "Add channels", null)
                .bool("streamersOnly", SettingsActivity.label("streamersOnly"), SettingsActivity.note("streamersOnly"), s::streamersOnly, s::setStreamersOnly)
                .only(SettingGates.offered("streamersOnly"))
                .ints("importDays", SettingsActivity.label("importDays"), SettingsActivity.note("importDays"), Inactive.DAYS, Inactive::within, s::importDays, s::setImportDays)
                .only(SettingGates.offered("importDays"))
                .ints("inactiveDays", SettingsActivity.label("inactiveDays"), SettingsActivity.note("inactiveDays"), Inactive.DAYS, Inactive::label, s::inactiveDays, s::setInactiveDays)
                .only(SettingGates.offered("inactiveDays"))
                .bool("inactiveVideos", SettingsActivity.label("inactiveVideos"), SettingsActivity.note("inactiveVideos"), s::inactiveVideos, s::setInactiveVideos)
                .only(Inactive.videosOffered(s.inactiveDays())));
        out.add(new Group("about", "About & updates", null)
                .bool("autoUpdate", SettingsActivity.label("autoUpdate"), SettingsActivity.note("autoUpdate"), Updater::autoCheck, Updater::setAutoCheck));
        return out;
    }

    /** Every group with its settings and their current values. */
    static JSONObject json() throws JSONException {
        Store s = new Store(Provider.app);
        JSONArray gs = new JSONArray();
        for (Group g : groups(s)) {
            JSONArray items = new JSONArray();
            for (Item it : g.items) {
                JSONObject o = new JSONObject().put("id", it.id).put("label", WebWords.t(it.label)).put("type", it.type).put("value", it.get.get());
                if (it.note != null) o.put("note", WebWords.t(it.note));
                if (it.list != null) o.put("hint", WebWords.t(it.list.hint)).put("add", WebWords.t(it.list.add)).put("remove", WebWords.t(it.list.remove));
                if (it.options != null) {
                    JSONArray opts = new JSONArray();
                    for (String[] op : it.options) { // a third part: the choice's picture, as on the TV
                        JSONArray one = new JSONArray().put(op[0]).put(WebWords.t(op[1]));
                        if (op.length > 2) one.put(op.length > 3 ? Icons.svg(op[2], op[3]) : Icons.svg(op[2]));
                        opts.put(one);
                    }
                    o.put("options", opts);
                }
                items.put(o);
            }
            JSONObject go = new JSONObject().put("id", g.id).put("title", WebWords.t(g.title)).put("items", items);
            if (g.desc != null) go.put("desc", WebWords.t(g.desc));
            gs.put(go);
        }
        return new JSONObject().put("groups", gs);
    }

    /** Applies {id: value} pairs from the page; an error message, or null. */
    static String apply(String body) {
        JSONObject in;
        try {
            in = PhoneGuard.json(body);
        } catch (JSONException e) {
            return "Bad request";
        }
        Store s = new Store(Provider.app);
        // At least one service stays on.
        int on = 0;
        for (Service x : Service.values()) {
            String k = "svc_" + x.name();
            if (in.has(k) ? in.optBoolean(k) : Provider.shown(x)) on++;
        }
        if (on == 0) return WebWords.t("Keep at least one service");
        boolean restart = false;
        final int words = I18n.generation();
        // Twice: an item listed only once another is on (Chat stats position, once Show chat stats is) can come in the same change.
        for (int pass = 0; pass < 2; pass++) for (Group g : groups(s)) {
            for (Item it : g.items) {
                if (!in.has(it.id)) continue;
                String v = String.valueOf(in.opt(it.id));
                if (v.equals(it.get.get())) continue;
                try {
                    it.set.accept(v);
                } catch (RuntimeException ignored) { // a value that doesn't fit is skipped
                }
                if (g.id.equals("language") || g.id.equals("services") || g.id.equals("home")) restart = true;
            }
        }
        final boolean redraw = restart, unhid = in.has("unhide");
        PhoneLink.onMain(() -> {
            Activity a = App.current();
            if (a == null || a.isFinishing()) return;
            if (redrawn(a.getClass(), redraw, words != I18n.generation())) a.recreate();
            else if (redraw || unhid) Screens.tell(a); // a service shown or hidden, a channel shown again
        });
        return null;
    }

    /**
     * Whether a screen in front is built again after a change here: Settings always, the home screen and Search when their
     * lists changed, and every other screen with words from the menus when those are in another language ({@code words}).
     * Never a playing stream, nor a sign-in: they take the new language the next time they open.
     */
    static boolean redrawn(Class<? extends Activity> screen, boolean lists, boolean words) {
        if (screen == SettingsActivity.class) return true;
        if (screen == MainActivity.class || screen == SearchActivity.class) return lists;
        return words && (screen == PhoneActivity.class || screen == StatsActivity.class || screen == GroupsActivity.class || screen == GuideActivity.class || screen == ChannelActivity.class);
    }
}

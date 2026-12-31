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
        /** The list of names it is, for the page's words; null for every other setting. */
        NameList list;
        /** The services it is for: their icons go under its name, in the rows {@link SettingGates#iconRows} makes; null for a setting for all of them. */
        java.util.Map<String, List<Service>> services;
        /** For what the row above it shows: the words it is folded away under there, as the TV keeps it in that row's menu; else null. */
        String fold;
        /** One of Home's rows: the page draws a handle before it to move it by, and sends "past:-2" (its id, how many places) to {@link #HOME_MOVE}. */
        boolean moves;
        /** The services a list of names can be for, as they were when the group was made. */
        List<Service> chats;
        final String[][] options; // {value, label}, {value, label, icon path} or {value, label, icon path, the icon's colour}

        Item(String id, String label, String note, String type, Supplier<String> get, Consumer<String> set, String[][] options) {
            this.id = id;
            this.label = label;
            this.note = note;
            this.type = type;
            this.get = get;
            this.set = set;
            this.options = options;
            services = SettingGates.iconRows(id);
        }
    }

    /** What the page sends a moved row of Home under, and "reset" for the order they came in. */
    static final String HOME_MOVE = "homeMove";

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

        /** What Home's row {@code row} shows, folded away under that row's switch (owner, 2026-12-29: the page looked to have a lot more settings than the TV). */
        Group option(String row, RowOption o) {
            String[][] options = new String[o.values.length][];
            for (int i = 0; i < options.length; i++) options[i] = new String[]{o.values[i], o.names[i]};
            choice(o.id, o.label, o.note, options, o.get, o.set);
            items.get(items.size() - 1).fold = WebWords.t(RowOption.summary(row));
            return this;
        }

        /** Which services the setting just added is for. */
        Group in(List<Service> services) {
            items.get(items.size() - 1).services = java.util.Collections.singletonMap("", services);
            return this;
        }

        /** The title just added stands for the setting {@code id}, whose icons go under it. */
        Group about(String id) {
            items.get(items.size() - 1).services = SettingGates.iconRows(id);
            return this;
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
            return sub(title, null);
        }

        /** {@code note}: said under the title, for all the settings that follow it. */
        Group sub(String title, String note) {
            items.add(new Item("g_" + items.size(), title, note, "sub", () -> "", null, null));
            return this;
        }

        /** Hidden channels, each with Unhide (like Services → Hidden channels on the TV). */
        Group hidden(Store s) {
            items.add(new Item("unhide", "Hidden channels", SettingsActivity.HIDDEN_CHANNELS, "hidden", () -> {
                JSONArray a = new JSONArray();
                for (Store.Followed f : s.hiddenByName()) {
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
         * A list of names, like the TV's: one box that adds to the list of the service picked beside it, then every
         * service's entries in one list, each with a button that takes it off. It sends "+KICK:name" to add and "-KICK:name" to take off.
         */
        Group names(Store s, NameList list, List<Service> services) {
            if (services.isEmpty()) return this;
            String[][] of = new String[services.size()][];
            for (int i = 0; i < of.length; i++) of[i] = new String[]{services.get(i).name(), services.get(i).label};
            Item it = new Item(list.saved, list.title, null, "names", () -> {
                JSONArray a = new JSONArray();
                for (NameList.Entry e : list.all(s, services)) a.put(new JSONArray().put(e.service.name()).put(e.name));
                return a.toString();
            }, v -> addOrRemove(s, list, v), of);
            it.list = list;
            it.services = null; // each name says its own
            it.chats = services;
            items.add(it);
            return this;
        }
    }

    /** What the page sends for a list: "+KICK:name" adds a name to that service's, "-KICK:name" takes it off; anything else is left alone. */
    static void addOrRemove(Store s, NameList list, String sent) {
        int colon = sent.indexOf(':');
        if (colon < 0 || !sent.startsWith("+") && !sent.startsWith("-")) return;
        for (Service service : ChatMetric.services())
            if (service.name().equals(sent.substring(1, colon))) {
                boolean add = sent.charAt(0) == '+';
                if (add) s.setNameService(service); // picked first the next time, as on the TV
                s.setName(list, service, sent.substring(colon + 1), add);
            }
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
        Group language = new Group("language", "Language", SettingsActivity.LANGUAGE_NOTE)
                .choice("lang", "Menu language", null, menuLangs, s::language, v -> {
                    s.setLanguage(v);
                    I18n.set(Provider.app, v);
                });
        out.add(language);

        Group services = new Group("services", "Services", SettingsActivity.SERVICES_NOTE);
        for (Service x : Service.values()) {
            String note = Provider.shown(x) && !Provider.of(x).ready() ? Provider.of(x).notReadyReason() : null; // as on the TV: not under one that is off
            services.bool("svc_" + x.name(), x.label, note, () -> Provider.shown(x), on -> Provider.setShown(x, on));
        }
        out.add(services.hidden(s)); // as on the TV: under the services

        List<String> starts = new ArrayList<>(Arrays.asList("home", "last"));
        for (Store.Lineup l : s.lineups()) starts.add("lineup:" + l.name);
        String[][] startOpts = new String[starts.size()][];
        for (int i = 0; i < starts.size(); i++) startOpts[i] = new String[]{starts.get(i), SettingsActivity.startLabel(starts.get(i))};
        Group home = new Group("home", "Home screen", "Choose what opens first and which rows appear. Drag a row by its handle to move it.")
                .choice("startScreen", "When Sidestream starts", "What opens first", startOpts, s::startScreen, s::setStartScreen)
                .bool("watchTogether", SettingsActivity.label("watchTogether"), SettingsActivity.note("watchTogether"), s::watchTogetherCard, s::setWatchTogetherCard)
                .heading("Rows");
        List<String> rowOrder = s.homeRows();
        for (int i = 0; i < rowOrder.size(); i++) {
            String row = rowOrder.get(i);
            home.bool("row_" + row, (i + 1) + ".  " + WebWords.t(Store.homeRowLabel(row)), null, () -> s.homeRowShown(row), on -> s.setHomeRowShown(row, on));
            home.items.get(home.items.size() - 1).moves = true;
            for (RowOption o : RowOption.of(s, row)) home.option(row, o); // what opens under the row on the TV
        }
        home.items.add(new Item(HOME_MOVE, "Reset to default order", "Turns every row on and restores the original order", "reset", () -> "", v -> {
            if (v.equals("reset")) s.resetHomeRows();
            else s.moveHomeRow(v.substring(0, v.indexOf(':')), Integer.parseInt(v.substring(v.indexOf(':') + 1)));
        }, null));
        out.add(home);

        float[] catchUps = Options.CATCH_UP_SPEEDS;
        String[][] catchOpts = new String[catchUps.length][];
        for (int i = 0; i < catchUps.length; i++) catchOpts[i] = new String[]{String.valueOf(catchUps[i]), StreamView.speedLabel(catchUps[i])};
        Group watching = new Group("watching", "Playback", "How streams play and what shows over the video.")
                .ints("maxQuality", SettingsActivity.label("maxQuality"), SettingsActivity.note("maxQuality"), Options.QUALITIES,
                        Options::qualityName, s::maxQuality, s::setMaxQuality)
                .only(SettingGates.offered("maxQuality"))
                .bool("evenVolume", SettingsActivity.label("evenVolume"), SettingsActivity.note("evenVolume"), s::evenVolume, s::setEvenVolume)
                .bool("captions", SettingsActivity.label("captions"), SettingsActivity.note("captions"), s::captions, s::setCaptions)
                .only(SettingGates.offered("captions"))
                .ints("seekStep", SettingsActivity.label("seekStep"), SettingsActivity.note("seekStep"), Options.SEEK_STEPS, Options::seekName, s::seekStepSec, s::setSeekStepSec)
                .only(SettingGates.offered("seekStep"))
                .choice("catchUp", SettingsActivity.label("catchUp"), SettingsActivity.note("catchUp"), catchOpts, () -> {
                    float now = s.catchUpSpeed();
                    for (float f : catchUps) if (Math.abs(f - now) < 0.01f) return String.valueOf(f);
                    return String.valueOf(now);
                }, v -> s.setCatchUpSpeed(Float.parseFloat(v)))
                .only(SettingGates.offered("catchUp"))
                .bool("autoRecover", SettingsActivity.label("autoRecover"), SettingsActivity.note("autoRecover"), s::autoRecover, s::setAutoRecover)
                .bool("lowMemory", SettingsActivity.label("lowMemory"), SettingsActivity.note("lowMemory"), s::lowMemory, s::setLowMemory)
                .heading("When a stream ends")
                .bool("autoNext", SettingsActivity.label("autoNext"), SettingsActivity.note("autoNext"), s::autoNext, s::setAutoNext)
                .only(SettingGates.offered("autoNext"))
                .choice("liveRaid", SettingsActivity.label("liveRaid"), SettingsActivity.note("liveRaid"), named(LiveEnd.RAID_MODES, LiveEnd::raidLabel), s::liveRaid, s::setLiveRaid)
                .only(SettingGates.offered("liveRaid"))
                .choice("liveEnd", SettingsActivity.label("liveEnd"), SettingsActivity.note(LiveEnd.noteId()), named(LiveEnd.MODES, LiveEnd::label), s::liveEnd, s::setLiveEnd);
        out.add(watching);
        // Like the TV: the seek bar's pictures for the services shown.
        if (SettingGates.offered("seekBar")) watching.heading("Seek bar");
        if (SettingGates.offered("hypeMap")) watching.bool("hypeMap", SettingsActivity.label("hypeMap"), SettingsActivity.note("hypeMap"), s::hypeMap, s::setHypeMap);
        if (SettingGates.offered("clipsShown")) watching.bool("clipsShown", SettingsActivity.label("clipsShown"), SettingsActivity.note("clipsShown"), s::clipsShown, s::setClipsShown);
        if (SettingGates.offered("replaysShown")) watching.bool("replaysShown", SettingsActivity.label("replaysShown"), SettingsActivity.note("replaysShown"), s::replaysShown, s::setReplaysShown);
        if (SettingGates.offered("skipMuted")) watching.bool("skipMuted", SettingsActivity.label("skipMuted"), SettingsActivity.note("skipMuted"), s::skipMuted, s::setSkipMuted);
        watching.heading("Stream health & device status")
                .bool("healthShown", SettingsActivity.label("healthShown"), SettingsActivity.note("healthShown"), s::healthShown, s::setHealthShown);
        // Like the TV: where it sits only while it's shown.
        if (s.healthShown()) watching.choice("healthPosition", SettingsActivity.label("healthPosition"), SettingsActivity.note("healthPosition"),
                cornerOpts(), s::healthPosition, s::setHealthPosition);
        watching.bool("deviceShown", SettingsActivity.label("deviceShown"), SettingsActivity.note("deviceShown"), s::deviceShown, s::setDeviceShown);
        if (s.deviceShown()) watching.choice("devicePosition", SettingsActivity.label("devicePosition"), SettingsActivity.note("devicePosition"),
                cornerOpts(), s::devicePosition, s::setDevicePosition);

        out.add(new Group("live", "Live streams", "How often Sidestream checks who's live and how it tells you.")
                .ints("liveCheck", SettingsActivity.label("liveCheck"), SettingsActivity.note("liveCheck"), Store.LIVE_CHECK_SECS, Store::liveCheckLabel, Store::liveCheckSec, s::setLiveCheckSec)
                .bool("liveRefreshInfo", SettingsActivity.label("liveRefreshInfo"), SettingsActivity.note("liveRefreshInfo"), Store::liveRefreshInfo, s::setLiveRefreshInfo)
                .bool("liveCheckedInfo", SettingsActivity.label("liveCheckedInfo"), SettingsActivity.note("liveCheckedInfo"), Store::liveCheckedInfo, s::setLiveCheckedInfo)
                .bool("alerts", SettingsActivity.label("alerts"), SettingsActivity.note("alerts"), Alerts::enabled, Alerts::setEnabled));

        String[] posLabels = ChatLayout.labels();
        String[][] posOpts = new String[ChatLayout.PLACES.length][];
        String[] posIcons = ChatLayout.icons(ChatLayout.PLACES);
        for (int i = 0; i < posOpts.length; i++) posOpts[i] = new String[]{ChatLayout.PLACES[i], posLabels[i], posIcons[i]};
        String[] sizeLabels = ChatLayout.sizeLabels();
        String[][] sizeOpts = new String[sizeLabels.length][];
        String[] sizeIcons = ChatLayout.sizeIcons();
        for (int i = 0; i < sizeOpts.length; i++) sizeOpts[i] = new String[]{String.valueOf(i), sizeLabels[i], sizeIcons[i]};
        Group chat = new Group("chat", "Chat", SettingsActivity.CHAT_NOTE)
                .bool("liveChat", SettingsActivity.label("liveChat"), SettingsActivity.note("liveChat"), s::liveChat, s::setLiveChat)
                .bool("chatReplay", SettingsActivity.label("chatReplay"), SettingsActivity.note("chatReplay"), s::chatVisible, s::setChatVisible)
                .only(SettingGates.offered("chatReplay"));
        List<Service> chatServices = ChatMetric.services();
        if (SettingsActivity.chatShown(s)) { // like the TV: with no chat shown only Chat stats is left
            chat.heading("Position & size")
                    .choice("chatPosition", SettingsActivity.label("chatPosition"), SettingsActivity.note("chatPosition"), posOpts, () -> ChatLayout.place(s), v -> ChatLayout.setPlace(s, v))
                    .choice("chatWidth", SettingsActivity.label("chatWidth"), SettingsActivity.note("chatWidth"), sizeOpts, () -> String.valueOf(s.chatArea()), v -> s.setChatArea(Integer.parseInt(v)))
                    .ints("chatSize", SettingsActivity.label("chatSize"), SettingsActivity.note("chatSize"), Options.CHAT_SIZES, Options::chatSizeName, s::chatSize, s::setChatSize);
            // Like the TV's Highlights page: a part for each highlight (there a menu of its own), with its switch and, while
            // it's on, the colour of its outline; for the words, the colour and each service's list.
            if (SettingsActivity.chatPageOffered("highlights", s)) chat.heading("Highlights");
            for (Highlight h : Highlight.values()) {
                if (!h.offered(s)) continue;
                chat.sub(h.title, h == Highlight.WORD ? NameList.WORDS.note : null); // as above its boxes on the TV
                if (h == Highlight.WORD) chat.about("highlightWords"); // the others' switches have their own
                switch (h) {
                    case PINNED:
                        chat.bool(Store.PINNED_MESSAGES, SettingsActivity.label(Store.PINNED_MESSAGES), SettingsActivity.note(Store.PINNED_MESSAGES), s::pinnedMessages, s::setPinnedMessages);
                        break;
                    case MENTION:
                        chat.bool("streamerMentions", SettingsActivity.label("streamerMentions"), SettingsActivity.note("streamerMentions"), s::streamerMentions, s::setStreamerMentions);
                        break;
                    case SUPPORT:
                        chat.bool("supportHighlight", SettingsActivity.label("supportHighlight"), SettingsActivity.note("supportHighlight"), s::supportHighlight, s::setSupportHighlight);
                        break;
                    case REMOVED:
                        chat.bool("highlightRemoved", SettingsActivity.label("highlightRemoved"), SettingsActivity.note("highlightRemoved"), s::highlightRemoved, s::setHighlightRemoved);
                        break;
                    default:
                }
                color(chat, s, h);
                if (h == Highlight.WORD) chat.names(s, NameList.WORDS, chatServices);
            }
            chat.heading("Messages");
            chat.bool("emoteOnly", SettingsActivity.label("emoteOnly"), SettingsActivity.note("emoteOnly"), () -> !s.hideEmoteOnly(), on -> s.setHideEmoteOnly(!on))
                    .bool("bots", SettingsActivity.label("bots"), SettingsActivity.note("bots"), () -> !s.hideBots(), on -> s.setHideBots(!on));
            // Like the TV: only when a service that's shown can put support in its chat.
            if (Support.anyShown()) chat.bool("showSupport", SettingsActivity.label("showSupport"), SettingsActivity.note("showSupport"), s::showSupport, s::setShowSupport);
            if (SettingGates.offered("showRemoved", Provider::shown)) chat.bool("showRemoved", SettingsActivity.label("showRemoved"), SettingsActivity.note("showRemoved"), s::showRemoved, s::setShowRemoved);
            if (!chatServices.isEmpty()) { // as on the TV: only where a service shown has chat
                chat.sub(NameList.HIDDEN.title, NameList.HIDDEN.note); // said above the box
                chat.names(s, NameList.HIDDEN, chatServices);
                if (NameList.HIDDEN.count(s, chatServices) > 0) chat.bool(Store.HIDE_HIDDEN_REPLIES, SettingsActivity.label("hiddenReplies"), SettingsActivity.note("hiddenReplies"), s::hideHiddenReplies, s::setHideHiddenReplies);
            }
            if (SettingsActivity.chatPageOffered("look", s)) chat.heading("Appearance"); // as on the TV: no name over nothing
            chat.ints("chatBackground", SettingsActivity.label("chatBackground"), SettingsActivity.note("chatBackground"), Options.CHAT_BACKGROUNDS,
                            Options::chatBackgroundName, s::chatBackground, s::setChatBackground)
                    .only(ChatLayout.placedOver(s)) // like the TV: only with chat over the video
                    .bool("chatBadges", SettingsActivity.label("chatBadges"), SettingsActivity.note("chatBadges"), s::chatBadges, s::setChatBadges)
                    .only(SettingGates.offered("chatBadges"));
            // Like the TV: only when a chat that shows profile pictures is in use.
            if (SettingGates.offered("chatAvatars"))
                chat.bool("chatAvatars", SettingsActivity.label("chatAvatars"), SettingsActivity.note("chatAvatars"), s::chatAvatars, s::setChatAvatars);
        }
        chat.heading("Chat stats")
                .bool("chatStats", SettingsActivity.label("chatStats"), SettingsActivity.note("chatStats"), s::chatStats, s::setChatStats);
        // Like the TV: its other option only while collecting is on.
        if (s.chatStats()) chat.bool("chatStatsShown", SettingsActivity.label("chatStatsShown"), SettingsActivity.note("chatStatsShown"), s::chatStatsShown, s::setChatStatsShown);
        if (s.chatStats() && s.chatStatsShown()) chat.choice("chatStatsPosition", SettingsActivity.label("chatStatsPosition"), SettingsActivity.note("chatStatsPosition"),
                cornerOpts(), s::chatStatsPosition, s::setChatStatsPosition);
        if (SettingsActivity.statRowsOffered(s.chatStats(), !chatServices.isEmpty())) {
            chat.sub(SettingsActivity.STAT_ROWS[1], SettingsActivity.STAT_ROWS[2]); // in Chat stats, as on the TV: one switch per row for every service, in the TV's groups
            ChatMetric.grouped(metric -> !metric.shownIn().isEmpty(), chat::sub,
                    metric -> chat.bool(metric.key(), metric.settingLabel(), metric.settingNote(), () -> s.chatMetricShown(metric), on -> s.setChatMetricShown(metric, on)).in(metric.shownIn()));
        }
        if (SettingsActivity.sectionOffered(SettingsActivity.CHAT, false)) out.add(chat);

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
        // Shown in the About tab, like About & updates on the TV.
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
            boolean icons = false;
            for (Item it : g.items) {
                JSONObject o = new JSONObject().put("id", it.id).put("label", WebWords.t(it.label)).put("type", it.type).put("value", it.get.get());
                if (it.note != null) o.put("note", WebWords.t(it.note));
                if (it.fold != null) o.put("of", it.fold);
                if (it.moves) o.put("move", WebWords.t("Move up or down"));
                if (it.services != null) {
                    JSONArray in = new JSONArray();
                    for (java.util.Map.Entry<String, List<Service>> row : it.services.entrySet()) {
                        JSONArray of = new JSONArray();
                        for (Service x : row.getValue()) of.put(x.label);
                        in.put(new JSONObject().put("said", WebWords.t(row.getKey())).put("of", of));
                    }
                    o.put("services", in);
                    icons = true;
                }
                if (it.list != null) o.put("hint", WebWords.t(it.list.hint)).put("add", WebWords.t(it.list.add)).put("remove", WebWords.t(it.list.remove))
                        .put("to", s.nameService(it.chats).name()).put("count", it.list.howMany(s, it.chats));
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
            if (icons) go.put("icons", WebWords.t(SettingsActivity.ICONS_NOTE)); // as at the top of the TV's pages
            gs.put(go);
        }
        return new JSONObject().put("groups", gs).put("sections", new JSONArray(WebPage.sections())).put("made", WebPage.madeFor());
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
        final int words = I18n.generation();
        final boolean redraw = set(s, in), unhid = in.has("unhide"), cleanUp = in.has("inactiveDays") || in.has("inactiveVideos");
        PhoneLink.onMain(() -> {
            Activity a = App.current();
            if (a == null || a.isFinishing()) return;
            if (redrawn(a.getClass(), redraw, words != I18n.generation())) a.recreate();
            else if (redraw || unhid || cleanUp) Screens.tell(a); // a service shown or hidden, a channel shown again, Following's clean-up
        });
        return null;
    }

    /** Sets what {@code in} has a new value for; whether Home has to start over with it. */
    static boolean set(Store s, JSONObject in) {
        boolean restart = false;
        // Again while something was new: an item listed only once another is on (Chat stats position, once Show chat stats
        // is) can come in the same change. Each is set once: a name to add or take off never reads as what is saved.
        java.util.Set<String> done = new java.util.HashSet<>();
        for (int before = -1; before < done.size(); ) {
            before = done.size();
            for (Group g : groups(s)) for (Item it : g.items) {
                if (it.set == null || !in.has(it.id) || !done.add(it.id)) continue;
                String v = String.valueOf(in.opt(it.id));
                if (v.equals(it.get.get())) continue;
                try {
                    it.set.accept(v);
                } catch (RuntimeException ignored) { // a value that doesn't fit is skipped
                }
                // The lists changed, how often they are asked for, or whether Home says so; a channel shown again is only told to the screen (below).
                if (g.id.equals("language") || g.id.equals("services") && !it.id.equals("unhide") || g.id.equals("home") || it.id.equals("liveCheck") || it.id.equals("liveRefreshInfo") || it.id.equals("liveCheckedInfo")) restart = true;
            }
        }
        return restart;
    }

    /**
     * Whether a screen in front is built again after a change here: Settings always, the home screen and Search when their
     * lists changed, and every other screen with words from the menus when those are in another language ({@code words}).
     * Following only then too: told of any other change, it keeps its place in a long list, its filters and an open menu.
     * Never a playing stream, nor a sign-in: they take the new language the next time they open.
     */
    static boolean redrawn(Class<? extends Activity> screen, boolean lists, boolean words) {
        if (screen == SettingsActivity.class) return true;
        if (screen == MainActivity.class || screen == SearchActivity.class) return lists;
        return words && (screen == FollowingActivity.class || screen == PhoneActivity.class || screen == StatsActivity.class || screen == GroupsActivity.class || screen == GroupActivity.class || screen == GuideActivity.class || screen == ChannelActivity.class);
    }

    /** The choices of a list setting as the website takes them: {value, name}. */
    private static String[][] named(String[] values, java.util.function.UnaryOperator<String> name) {
        String[][] n = new String[values.length][];
        for (int k = 0; k < n.length; k++) n[k] = new String[]{values[k], name.apply(values[k])};
        return n;
    }
}

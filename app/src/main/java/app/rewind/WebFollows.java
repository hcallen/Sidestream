package app.rewind;


import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The Following section of the phone & computer page: every followed channel, to edit in place. */
final class WebFollows {
    private WebFollows() {
    }

    /**
     * {follows: [{key, service, label, name, id, avatar, hidden, groups, live, last, in: [show ids], rank: [place in each sort]}],
     * groups: [{name, count}], categories: [{ref, name, service, groups}], shows: [{id, label}], sorts: [{id, label}], checking}
     */
    static JSONObject list() throws JSONException {
        Importer.repairNames();
        Store s = new Store(Provider.app);
        List<Store.Group> groups = s.groups();
        JSONArray out = new JSONArray();
        List<Store.Followed> all = s.followed();
        java.util.Map<String, Channel> live = LiveState.liveNow();
        // What each is in and where it sorts, by the TV's own rules (FollowFilter): the page only compares what it is sent.
        // "Not in a group" is one of the page's group chips already, so it isn't offered a second time.
        List<FollowFilter.Entry> entries = FollowFilter.entries(all, live.keySet(), LiveState.gone(), LastLive.known(s), groups, s.hiddenChannels());
        List<String> shows = FollowFilter.shows(entries, false);
        java.util.Map<String, int[]> ranks = FollowFilter.ranks(entries, FollowFilter.SORTS);
        long now = System.currentTimeMillis();
        for (FollowFilter.Entry e : entries) {
            Store.Followed f = e.follow;
            JSONArray gs = new JSONArray(), in = new JSONArray();
            for (String show : shows) if (!FollowFilter.ALL.equals(show) && FollowFilter.shown(show, e, now)) in.put(show);
            for (Store.Group g : groups) if (g.keys.contains(e.key)) gs.put(g.name);
            out.put(new JSONObject().put("key", f.key()).put("service", f.service.name()).put("label", f.service.label)
                    .put("color", J.color(f.service.color)).put("text", J.color(f.service.textColor))
                    .put("name", e.name).put("id", f.id).put("avatar", f.avatar)
                    .put("hidden", e.hidden).put("groups", gs)
                    .put("live", e.live).put("last", FollowFilter.line(Provider.app, e))
                    .put("in", in).put("rank", new JSONArray(ranks.get(e.key))));
        }
        JSONArray ga = new JSONArray();
        List<String> followedCats = s.categories();
        for (Store.Group g : groups) ga.put(new JSONObject().put("name", g.name).put("count", Store.countIn(g, all)).put("holds", Store.holds(g, all, followedCats)));
        // The services are asked when the others last streamed, for the ones not asked about in the last day: the page looks again while that runs.
        JSONArray showList = new JSONArray(), sortList = new JSONArray();
        for (String show : shows) showList.put(new JSONObject().put("id", show).put("label", FollowFilter.showLabel(show)));
        for (String sort : FollowFilter.SORTS) sortList.put(new JSONObject().put("id", sort).put("label", I18n.t(FollowFilter.sortLabel(sort))));
        // The categories followed, each with the groups it's in (Following ▶ Categories on the TV).
        JSONArray cats = new JSONArray();
        for (String ref : followedCats) {
            JSONArray in = new JSONArray();
            for (Store.Group g : groups) if (Store.nameAt(g.cats, ref) >= 0) in.put(g.name);
            // ref: what the page sends back to change it; its name and its service are what it shows.
            cats.put(new JSONObject().put("ref", ref).put("name", Category.name(ref)).put("service", Category.service(ref).name()).put("label", Category.service(ref).label).put("groups", in));
        }
        return new JSONObject().put("follows", out).put("groups", ga).put("categories", cats).put("shows", showList).put("sorts", sortList).put("checking", LastLive.inBackground(all, live.keySet()));
    }

    /**
     * The keys of the followed channels that haven't streamed for the days chosen in "Inactive after" ({@link Inactive}):
     * the page ticks them, to unfollow or keep; and of those it couldn't tell for, which it ticks when asked. Network.
     */
    static JSONObject inactive() throws JSONException {
        Store s = new Store(Provider.app);
        int days = s.inactiveDays();
        JSONArray keys = new JSONArray();
        Inactive.Found found = Inactive.followed(s, days);
        for (Channel c : found.quiet) keys.put(c.key());
        JSONArray unknown = new JSONArray();
        for (Channel c : found.unknown) unknown.put(c.key());
        return new JSONObject().put("keys", keys).put("said", Inactive.said(days, keys.length())).put("untold", Inactive.untold(found.unknown.size())).put("unknown", unknown);
    }

    /** A change that can't be made, and why: the page keeps what was ticked or typed for it. */
    static final class Refused extends RuntimeException {
        Refused(String why) {
            super(why);
        }
    }

    /**
     * One change: {action, keys, group, items}. Actions: unfollow, follow (items: to undo an unfollow),
     * hide, unhide, open (the channel's page on the TV), group_add, group_remove, group_create, group_delete.
     */
    static String edit(String body) throws JSONException {
        return edit(body, Screens::changed);
    }

    /** {@code changed} runs once when something did change, not for what was so already. */
    static String edit(String body, Runnable changed) throws JSONException {
        JSONObject o = PhoneGuard.json(body);
        Store s = new Store(Provider.app);
        String before = Screens.follows(s);
        String reply = apply(o, s);
        if (!before.equals(Screens.follows(s))) changed.run();
        return reply;
    }

    /** What the page says after putting channels or a category in a group, or taking them out. */
    private static String inGroup(boolean in, String group) {
        return WebWords.f(in ? "Added to \"%s\"" : "Removed from \"%s\"", group);
    }

    private static String apply(JSONObject o, Store s) {
        String action = o.optString("action");
        String group = o.optString("group", "").trim();
        List<Channel> chosen = new ArrayList<>();
        JSONArray keys = o.optJSONArray("keys");
        if (keys != null) {
            java.util.Set<String> asked = new java.util.HashSet<>();
            for (int i = 0; i < keys.length(); i++) asked.add(keys.optString(i).toLowerCase(Locale.ROOT));
            for (Store.Followed f : s.followed()) if (asked.contains(f.key().toLowerCase(Locale.ROOT))) chosen.add(f.channel());
        }
        String reply;
        switch (action) {
            case "unfollow":
                s.unfollowAll(chosen);
                reply = chosen.size() == 1 ? WebWords.f("Unfollowed %s", chosen.get(0).name) : WebWords.f("Unfollowed %s", I18n.channels(chosen.size()));
                break;
            case "follow": {
                JSONArray items = o.optJSONArray("items");
                Map<Channel, JSONArray> back = new java.util.LinkedHashMap<>();
                if (items != null) for (int i = 0; i < items.length(); i++) {
                    JSONObject it = items.optJSONObject(i);
                    if (it == null) continue;
                    Channel c = new Channel();
                    c.service = Service.of(it.optString("service"));
                    c.id = it.optString("id");
                    c.login = c.id;
                    c.name = it.optString("name");
                    c.avatar = it.optString("avatar");
                    if (c.id.isEmpty()) continue;
                    back.put(c, it.optJSONArray("groups"));
                }
                s.followAll(back.keySet()); // the follow list saved once, not once per channel
                Map<String, List<Channel>> in = new java.util.LinkedHashMap<>(); // and each group once, with all of its channels
                for (Map.Entry<Channel, JSONArray> e : back.entrySet()) {
                    JSONArray gs = e.getValue();
                    if (gs != null) for (int j = 0; j < gs.length(); j++) {
                        String g = gs.optString(j, "").trim();
                        if (!g.isEmpty()) in.computeIfAbsent(g, x -> new ArrayList<>()).add(e.getKey());
                    }
                }
                for (Map.Entry<String, List<Channel>> e : in.entrySet()) {
                    s.addGroup(e.getKey());
                    s.setAllInGroup(e.getKey(), e.getValue(), true);
                }
                int n = back.size();
                reply = n == 1 ? WebWords.t("Following again") : WebWords.f("Following %d channels again", n);
                break;
            }
            case "hide":
            case "unhide":
                s.setAllHidden(chosen, action.equals("hide"));
                reply = WebWords.t(action.equals("hide") ? "Hidden from live lists and suggestions" : "Shown again");
                break;
            case "group_create":
                if (group.isEmpty()) throw new Refused(WebWords.t("Type a group name first"));
                s.addGroup(group);
                s.setAllInGroup(group, chosen, true);
                reply = chosen.isEmpty() ? WebWords.f("Created group \"%s\"", group) : inGroup(true, group);
                break;
            case "group_delete":
                if (group.isEmpty()) throw new Refused(WebWords.t("Pick a group first"));
                s.deleteGroup(group);
                reply = WebWords.f("Deleted group \"%s\"", group);
                break;
            case "group_add":
            case "group_remove":
                if (group.isEmpty()) throw new Refused(WebWords.t("Pick a group first"));
                boolean add = action.equals("group_add");
                if (add && s.group(group) == null) throw new Refused(WebWords.t("That group isn't there any more")); // deleted meanwhile: not made again
                s.setAllInGroup(group, chosen, add);
                reply = inGroup(add, group);
                break;
            case "category_unfollow": {
                String category = o.optString("category", "").trim();
                if (!s.unfollowCategory(category)) return WebWords.t("That category isn't followed any more");
                reply = WebWords.f("Unfollowed %s", Category.name(category));
                break;
            }
            case "category_open": { // everyone live in it, as choosing it on the TV shows (owner, 2026-12-29)
                List<String> followed = s.categories();
                int at = Store.nameAt(followed, o.optString("category", "").trim());
                if (at < 0) return WebWords.t("That category isn't followed any more");
                App.MAIN.post(() -> SearchActivity.browse(Provider.app, followed.get(at)));
                return WebWords.f("Opening %s on the TV", Category.name(followed.get(at)));
            }
            case "category_group": {
                String category = o.optString("category", "").trim();
                if (category.isEmpty()) throw new Refused(WebWords.t("Pick a category first"));
                if (group.isEmpty()) throw new Refused(WebWords.t("Pick a group first"));
                if (s.group(group) == null) throw new Refused(WebWords.t("That group isn't there any more"));
                boolean in = o.optBoolean("in");
                s.setCategoryInGroup(group, category, in);
                reply = inGroup(in, group);
                break;
            }
            case "watch":
            case "open":
                if (chosen.isEmpty()) return WebWords.t("That channel isn't followed any more");
                Channel c0 = chosen.get(0), live = "watch".equals(action) ? LiveState.liveNow().get(LiveState.key(c0.service, c0.id)) : null;
                if (live != null) Links.openLive(live);
                else App.MAIN.post(() -> ChannelActivity.open(Provider.app, c0)); // ended meanwhile: its page
                return WebWords.f("Opening %s on the TV", c0.name);
            default:
                throw new Refused("Unknown change");
        }
        return reply;
    }
}

package app.rewind;

import android.os.Handler;
import android.os.Looper;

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

    /** {follows: [{key, service, label, name, id, avatar, hidden, groups}], groups: [{name, count}]} */
    static JSONObject list() throws JSONException {
        Importer.repairNames();
        Store s = new Store(Provider.app);
        java.util.Set<String> hidden = new java.util.HashSet<>();
        for (Store.Followed h : s.hiddenChannels()) hidden.add(h.key().toLowerCase(Locale.ROOT));
        List<Store.Group> groups = s.groups();
        JSONArray out = new JSONArray();
        List<Store.Followed> all = s.followed();
        for (Store.Followed f : all) {
            String k = f.key().toLowerCase(Locale.ROOT);
            JSONArray gs = new JSONArray();
            for (Store.Group g : groups) if (g.keys.contains(k)) gs.put(g.name);
            out.put(new JSONObject().put("key", f.key()).put("service", f.service.name()).put("label", f.service.label)
                    .put("color", J.color(f.service.color)).put("text", J.color(f.service.textColor))
                    .put("name", f.name.isEmpty() ? f.id : f.name).put("id", f.id).put("avatar", f.avatar)
                    .put("hidden", hidden.contains(k)).put("groups", gs));
        }
        JSONArray ga = new JSONArray();
        for (Store.Group g : groups) ga.put(new JSONObject().put("name", g.name).put("count", Store.countIn(g, all)));
        return new JSONObject().put("follows", out).put("groups", ga);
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

    private static String apply(JSONObject o, Store s) {
        String action = o.optString("action");
        String group = o.optString("group", "").trim();
        List<Channel> chosen = new ArrayList<>();
        JSONArray keys = o.optJSONArray("keys");
        if (keys != null) {
            for (Store.Followed f : s.followed()) {
                for (int i = 0; i < keys.length(); i++) {
                    if (f.key().equalsIgnoreCase(keys.optString(i))) {
                        chosen.add(f.channel());
                        break;
                    }
                }
            }
        }
        String reply;
        switch (action) {
            case "unfollow":
                for (Channel c : chosen) s.unfollow(c);
                reply = chosen.size() == 1 ? "Unfollowed " + chosen.get(0).name : "Unfollowed " + chosen.size() + " channels";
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
                for (Map.Entry<Channel, JSONArray> e : back.entrySet()) {
                    JSONArray gs = e.getValue();
                    if (gs != null) for (int j = 0; j < gs.length(); j++) {
                        String g = gs.optString(j, "").trim();
                        if (!g.isEmpty()) {
                            s.addGroup(g);
                            s.setInGroup(g, e.getKey(), true);
                        }
                    }
                }
                int n = back.size();
                reply = n == 1 ? "Following again" : "Following " + n + " channels again";
                break;
            }
            case "hide":
            case "unhide":
                for (Channel c : chosen) s.setHidden(c, action.equals("hide"));
                reply = action.equals("hide") ? "Hidden from live lists and suggestions" : "Shown again";
                break;
            case "group_create":
                if (group.isEmpty()) return "Type a group name first";
                s.addGroup(group);
                for (Channel c : chosen) s.setInGroup(group, c, true);
                reply = chosen.isEmpty() ? "Created group \"" + group + "\"" : "Added to \"" + group + "\"";
                break;
            case "group_delete":
                if (group.isEmpty()) return "Pick a group first";
                s.deleteGroup(group);
                reply = "Deleted group \"" + group + "\"";
                break;
            case "group_add":
            case "group_remove":
                if (group.isEmpty()) return "Pick a group first";
                boolean add = action.equals("group_add");
                if (add) s.addGroup(group);
                for (Channel c : chosen) s.setInGroup(group, c, add);
                reply = add ? "Added to \"" + group + "\"" : "Removed from \"" + group + "\"";
                break;
            case "open":
                if (chosen.isEmpty()) return "That channel isn't followed any more";
                Channel c0 = chosen.get(0);
                new Handler(Looper.getMainLooper()).post(() -> ChannelActivity.open(Provider.app, c0));
                return "Opening " + c0.name + " on the TV";
            default:
                return "Unknown change";
        }
        return reply;
    }
}

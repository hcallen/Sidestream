package app.rewind;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Support in chat (subs, gifts, raids, Bits, Kicks, Super Chats, rants, tips): where it can show, and its words.
 * It shows the way paid messages always have: on the person's line, before anything they said ("💰 $5  hi");
 * support with nothing said is a line of its own, hidden while "Show support" is off.
 */
final class Support {
    private Support() {
    }

    /** Whether a chat can show support: what each site's chat says, live or in a past stream's replay. */
    static boolean inChat(Service s, boolean pastStream) {
        if (s == null) return false;
        // Replays: YouTube's keeps Super Chats, stickers and memberships; Twitch's keeps cheers (Bits) and subs. Kick's has only messages.
        if (pastStream) return s == Service.YOUTUBE || s == Service.TWITCH;
        return s == Service.TWITCH || s == Service.KICK || s == Service.YOUTUBE || s == Service.RUMBLE || s == Service.ODYSEE;
    }

    /** Whether any of the services shown in the app can show support (for the setting). */
    static boolean anyShown() {
        for (Service s : Service.values()) if (Provider.shown(s) && inChat(s, false)) return true;
        return false;
    }

    /**
     * A line's pieces with its support: before what was said, or the support on its own. While support isn't shown the
     * first kind loses its label ({@link #show}) and the second is hidden.
     * {@code kind[0]}: the line's {@link LiveChat#NO_SUPPORT}, {@link LiveChat#WITH_SUPPORT} (words came with support, shown
     * or not: never emote-only) or {@link LiveChat#SUPPORT_ONLY}. {@code label} null: no support, the words as they are.
     */
    static List<Emotes.Part> line(String label, List<Emotes.Part> said, int[] kind) {
        List<Emotes.Part> out = said == null ? new ArrayList<>() : new ArrayList<>(said);
        kind[0] = LiveChat.NO_SUPPORT;
        if (label == null || label.isEmpty()) return out;
        label = keep(label);
        if (out.isEmpty()) {
            kind[0] = LiveChat.SUPPORT_ONLY;
            out.add(new Emotes.Part(label, null, true));
        } else {
            kind[0] = LiveChat.WITH_SUPPORT;
            out.add(0, new Emotes.Part(label + "\n", null, true)); // what they said starts on its own line, never run into the label
        }
        return out;
    }

    /** Where a line's support is in its text; kept beside the line while it's taken out. */
    static final class Label {
        CharSequence text;
        private int at;
    }

    /** Whether a line came with support, shown now or taken out ({@link #show}). */
    static boolean in(TextView line) {
        if (line.getTag(R.id.chat_support) instanceof Label) return true;
        CharSequence text = line.getText();
        return text instanceof Spanned && ((Spanned) text).getSpans(0, text.length(), Label.class).length > 0;
    }

    /** What a line says of support while support isn't shown, to be put back later; null when nothing is taken out. */
    static CharSequence takenOut(TextView line) {
        Object out = line.getTag(R.id.chat_support);
        return out instanceof Label ? ((Label) out).text : null;
    }

    /** The line's text got {@code by} characters in front (the merged chat's mark): support taken out goes back after them. */
    static void shift(TextView line, int by) {
        Object out = line.getTag(R.id.chat_support);
        if (out instanceof Label) ((Label) out).at += by;
    }

    /**
     * Words sent with support, while support is shown or not: without it nothing says it was support, only who and what
     * they said. Lines already on screen change too.
     */
    static void show(TextView line, boolean on) {
        Object out = line.getTag(R.id.chat_support);
        if (on == !(out instanceof Label)) return;
        CharSequence text = line.getText();
        // Most lines have no support: looked at, not copied.
        if (!on && (!(text instanceof Spanned) || ((Spanned) text).getSpans(0, text.length(), Label.class).length == 0)) return;
        SpannableStringBuilder b = new SpannableStringBuilder(text);
        if (on) {
            Label l = (Label) out;
            b.insert(l.at, l.text);
            b.setSpan(l, l.at, l.at + l.text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            line.setTag(R.id.chat_support, null);
        } else {
            Label[] all = b.getSpans(0, b.length(), Label.class);
            if (all.length == 0) return;
            Label l = all[0];
            l.at = b.getSpanStart(l);
            int end = b.getSpanEnd(l);
            l.text = b.subSequence(l.at, end); // pictures and all
            b.removeSpan(l);
            b.delete(l.at, end);
            line.setTag(R.id.chat_support, l);
        }
        line.setText(b);
    }

    /**
     * Twitch's notices ({@code msg-id}); null for one that isn't support, or a gift already said in a mass gift's line.
     * {@code plan}: the sub's kind ({@code msg-param-sub-plan}: Prime, 1000, 2000, 3000), said after it.
     */
    static String twitch(String kind, long months, String recipient, long massCount, long viewers, boolean partOfMassGift, String plan) {
        String tier = plan(plan);
        switch (kind == null ? "" : kind) {
            case "sub":
                return subscribed() + tier;
            case "primepaidupgrade":
                return SUB_ICON + " " + I18n.t("Upgraded from Prime") + tier;
            case "giftpaidupgrade":
            case "anongiftpaidupgrade":
                return SUB_ICON + " " + I18n.t("Continued a gifted sub") + tier;
            case "resub":
                return resubscribed(months > 1 ? num(months) : null) + tier;
            case "subgift":
            case "anonsubgift":
                if (partOfMassGift) return null;
                return (recipient == null || recipient.isEmpty() ? GIFT_ICON + " " + I18n.t("Gifted a sub") : GIFT_ICON + " " + I18n.f("Gifted a sub to %s", recipient)) + tier;
            case "submysterygift":
            case "anonsubmysterygift":
                return (massCount <= 1 ? GIFT_ICON + " " + I18n.t("Gifted a sub") : GIFT_ICON + " " + I18n.f("Gifted %s subs", num(massCount))) + tier;
            case "raid":
                return RAID_ICON + " " + (viewers == 1 ? I18n.t("Raided with 1 viewer") : I18n.f("Raided with %s viewers", num(viewers)));
            default:
                return null;
        }
    }

    /** The icon chat and Chat stats show for each kind of support (stats with Twitch's own pictures where it has them). */
    static final String SUB_ICON = "⭐", GIFT_ICON = "🎁", BITS_ICON = "💎", RAID_ICON = "🚀", PAID_ICON = "💰", KICKS_ICON = "💚",
            RESUB_ICON = "🔁", PRIME_ICON = "👑";
    /** A medal per sub tier, 1 to 3. */
    static final String[] TIER_ICONS = {"🥉", "🥈", "🥇"};

    /** Chat stats' icon for each kind it counts, by its English label: the one chat shows for it, and a medal per sub tier. */
    static final Map<String, String> STATS_ICONS = new LinkedHashMap<>();

    static {
        String[][] all = {{"Prime", PRIME_ICON}, {"Tier 1", TIER_ICONS[0]}, {"Tier 2", TIER_ICONS[1]}, {"Tier 3", TIER_ICONS[2]},
                {"New subs", SUB_ICON}, {"Subs", SUB_ICON}, {"Resubs", RESUB_ICON}, {"Gifted subs", GIFT_ICON}, {"Bits", BITS_ICON},
                {"Raids", RAID_ICON}, {"Hosts", RAID_ICON}, {"Kicks", KICKS_ICON}, {"Super Chats", PAID_ICON},
                {"Super Stickers", PAID_ICON}, {"Stickers", PAID_ICON}, {"Memberships", SUB_ICON}, {"Gifted memberships", GIFT_ICON},
                {"Gifts", GIFT_ICON}, {"Rants", PAID_ICON}, {"Tips", PAID_ICON}, {"Total", "💰"},
                // Who chats ("Chatter roles"): where a site has no picture for a role.
                {"Subscribers", SUB_ICON}, {"Members", SUB_ICON}, {"Moderators", "🛡"}, {"Mods", "🛡"}, {"VIPs", "💠"},
                {"OG", "🏅"}, {"Founders", "🏅"}, {"Sub gifters", GIFT_ICON}, {"Gifters", GIFT_ICON}, {"Followers", "👥"},
                {"Verified", "✅"}, {"Locals supporters", "🏠"}, {"Locals", "🏠"}};
        for (String[] x : all) STATS_ICONS.put(x[0], x[1]);
    }

    /**
     * Twitch's own pictures for what Chat stats counts, by label, from its badges ({@code badge}: "subscriber/0" → its
     * picture's address, or null): the Prime crown, the channel's sub badges, the sub-gifter badge, and for Bits the
     * Cheer gem ({@code gem}, or the Bits badge without it). The tiers
     * get pictures only when the channel has one for each (else they'd look alike); the rest keep their emoji.
     */
    static Map<String, String> twitchPictures(java.util.function.Function<String, String> badge, String gem) {
        Map<String, String> out = new LinkedHashMap<>();
        String prime = badge.apply("premium/1"), gifter = badge.apply("sub-gifter/1"), bits = gem != null ? gem : badge.apply("bits/1");
        String t1 = badge.apply("subscriber/0");
        if (t1 == null) t1 = badge.apply("subscriber/1");
        String t2 = badge.apply("subscriber/2000"), t3 = badge.apply("subscriber/3000");
        if (prime != null) out.put("Prime", prime);
        if (t1 != null) out.put("Tier 1", t1);
        if (t2 != null) out.put("Tier 2", t2);
        if (t3 != null) out.put("Tier 3", t3);
        if (t1 != null) out.put("New subs", t1);
        if (gifter != null) out.put("Gifted subs", gifter);
        if (bits != null) out.put("Bits", bits);
        return tiersTogether(out);
    }

    /** Twitch's version of each role's badge, as chat asks for it. */
    private static String twitchRoleBadge(String type) {
        switch (type) {
            case "subscriber": return "subscriber/0";
            case "founder": return "founder/0";
            case "verified": return "partner/1";
            case "og": return null;
            default: return type + "/1";
        }
    }

    private static final long SITE_PICS_MS = 30 * 60_000L, SITE_PICS_FAILED_MS = 2 * 60_000L;
    /** Recent channels' pictures: {loaded at, pictures}. A few only. */
    private static final Map<String, Object[]> sitePics = new LinkedHashMap<String, Object[]>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) {
            return size() > 6;
        }
    };

    /** Channels whose pictures are being loaded. */
    private static final java.util.Set<String> loadingPics = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    @SuppressWarnings("unchecked")
    private static Map<String, String> cachedPictures(String key, long now) {
        synchronized (sitePics) {
            Object[] had = sitePics.get(key);
            if (had == null) return null;
            Map<String, String> m = (Map<String, String>) had[1];
            return now - (Long) had[0] < (m.isEmpty() ? SITE_PICS_FAILED_MS : SITE_PICS_MS) ? m : null;
        }
    }

    /**
     * A channel's own pictures for what Chat stats counts and chat's support lines say, by stats label, loaded and ready
     * to draw: Twitch's badges and Cheer gem, Kick's sub badge, and the badges chat draws for roles. Empty for other
     * sites. Shared by both and kept a while. Blocks (no lock held while it loads): off the main thread.
     */
    static Map<String, String> sitePictures(Service svc, String id) {
        if ((svc != Service.TWITCH && svc != Service.KICK) || id == null || id.isEmpty()) return java.util.Collections.emptyMap();
        String key = svc + ":" + id;
        long now = System.currentTimeMillis();
        Map<String, String> had = cachedPictures(key, now);
        if (had != null) return had;
        Map<String, String> got = new LinkedHashMap<>(), ready = new LinkedHashMap<>();
        try {
            if (svc == Service.TWITCH) {
                got.putAll(twitchPictures(b -> Emotes.twitchBadge(b, id), Emotes.cheerGem(id)));
                got.putAll(rolePictures(svc, t -> {
                    String b = twitchRoleBadge(t);
                    String pic = b == null ? null : Emotes.twitchBadge(b, id);
                    return pic == null && t.equals("subscriber") ? Emotes.twitchBadge("subscriber/1", id) : pic;
                }));
            } else {
                String sub = Badges.kickSubscriber(id, 1);
                got.putAll(rolePictures(svc, t -> t.equals("subscriber") ? sub : null));
                got.put("New subs", sub);
                got.put("Subs", sub);
            }
        } catch (Exception e) {
            // not signed in, or the site didn't answer: what was found so far, and emoji for the rest
        }
        for (Map.Entry<String, String> e : got.entrySet())
            if (e.getValue() != null && (Badges.isDrawn(e.getValue()) || Emotes.fetch(e.getValue()) != null)) ready.put(e.getKey(), e.getValue());
        Map<String, String> out = java.util.Collections.unmodifiableMap(tiersTogether(ready));
        synchronized (sitePics) {
            sitePics.put(key, new Object[]{now, out});
        }
        return out;
    }

    /**
     * For chat, which never waits: the pictures already loaded, else none (emoji) while they load in the background
     * for the lines after.
     */
    static Map<String, String> sitePicturesNow(Service svc, String id) {
        if ((svc != Service.TWITCH && svc != Service.KICK) || id == null || id.isEmpty()) return java.util.Collections.emptyMap();
        String key = svc + ":" + id;
        Map<String, String> had = cachedPictures(key, System.currentTimeMillis());
        if (had != null) return had;
        if (loadingPics.add(key)) {
            try {
                Workers.IMAGES.execute(() -> {
                    try {
                        sitePictures(svc, id);
                    } finally {
                        loadingPics.remove(key);
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                loadingPics.remove(key);
            }
        }
        return java.util.Collections.emptyMap();
    }

    /** The stats label whose picture stands in for each icon a support line says. */
    private static final String[][] LINE_PICTURES = {{SUB_ICON, "New subs"}, {GIFT_ICON, "Gifted subs"}, {BITS_ICON, "Bits"},
            {PRIME_ICON, "Prime"}, {TIER_ICONS[0], "Tier 1"}, {TIER_ICONS[1], "Tier 2"}, {TIER_ICONS[2], "Tier 3"}};

    /**
     * A line's support label with the channel's own pictures where Chat stats shows them ({@code pictures}: from
     * {@link #sitePictures}), in place of the emoji; the rest stays as it was.
     */
    static List<Emotes.Part> pictured(List<Emotes.Part> parts, Map<String, String> pictures) {
        if (pictures == null || pictures.isEmpty() || parts == null) return parts;
        List<Emotes.Part> out = null;
        for (int i = 0; i < parts.size(); i++) {
            Emotes.Part p = parts.get(i);
            List<Emotes.Part> split = p.support && !p.emote() ? split(p.text, pictures) : null;
            if (split == null) {
                if (out != null) out.add(p);
                continue;
            }
            if (out == null) out = new ArrayList<>(parts.subList(0, i));
            out.addAll(split);
        }
        return out == null ? parts : out;
    }

    /** The label's text cut around the icons that have a picture; null when none has. */
    private static List<Emotes.Part> split(String text, Map<String, String> pictures) {
        List<Emotes.Part> out = null;
        int from = 0;
        while (true) {
            int at = -1;
            String icon = null, pic = null;
            for (String[] lp : LINE_PICTURES) {
                String url = pictures.get(lp[1]);
                if (url == null) continue;
                int k = text.indexOf(lp[0], from);
                if (k >= 0 && (at < 0 || k < at)) {
                    at = k;
                    icon = lp[0];
                    pic = url;
                }
            }
            if (at < 0) break;
            if (out == null) out = new ArrayList<>();
            if (at > from) out.add(new Emotes.Part(text.substring(from, at), null, true));
            out.add(new Emotes.Part(icon, pic, true));
            from = at + icon.length();
        }
        if (out != null && from < text.length()) out.add(new Emotes.Part(text.substring(from), null, true));
        return out;
    }

    /** {@link #pictured} for a line on that site's channel, with the pictures already loaded (never waits; see {@link #sitePicturesNow}). */
    static List<Emotes.Part> pictured(List<Emotes.Part> parts, Service svc, String id) {
        if (parts == null) return null;
        for (Emotes.Part p : parts) if (p.support) return pictured(parts, sitePicturesNow(svc, id));
        return parts;
    }

    /** The badge each "Chatter roles" role wears in chat, by its label (full and short). */
    private static final String[][] ROLE_BADGES = {{"Subscribers", "subscriber"}, {"Subs", "subscriber"}, {"Moderators", "moderator"},
            {"Mods", "moderator"}, {"VIPs", "vip"}, {"OG", "og"}, {"Founders", "founder"}, {"Sub gifters", "sub-gifter"},
            {"Gifters", "sub-gifter"}, {"Verified", "verified"}};

    /**
     * The roles' pictures, by label, as chat shows their badges: the site's own ({@code own}: a badge's name → its
     * picture, or null), else the icon chat draws for it on Twitch and Kick. Other sites keep the emoji.
     */
    static Map<String, String> rolePictures(Service service, java.util.function.Function<String, String> own) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String[] r : ROLE_BADGES) {
            String pic = own.apply(r[1]);
            if (pic == null && (service == Service.TWITCH || service == Service.KICK)) pic = Badges.drawn(r[1], service);
            if (pic != null) out.put(r[0], pic);
        }
        return out;
    }

    /** The tiers keep their pictures only when each has its own (else they'd look alike): otherwise all three use emoji. */
    static Map<String, String> tiersTogether(Map<String, String> pictures) {
        String t1 = pictures.get("Tier 1"), t2 = pictures.get("Tier 2"), t3 = pictures.get("Tier 3");
        if (t1 == null || t2 == null || t3 == null || t1.equals(t2) || t2.equals(t3) || t1.equals(t3)) {
            pictures.remove("Tier 1");
            pictures.remove("Tier 2");
            pictures.remove("Tier 3");
        }
        return pictures;
    }

    private static String subscribed() {
        return SUB_ICON + " " + I18n.t("Subscribed");
    }

    /** "⭐ Resubscribed · 5 months", or without the months when {@code months} is null. */
    private static String resubscribed(String months) {
        return months == null ? RESUB_ICON + " " + I18n.t("Resubscribed") : RESUB_ICON + " " + I18n.f("Resubscribed · %s months", months);
    }

    /**
     * How Twitch's past-stream page writes a sub or resub after the person's name (in English): "subscribed at Tier 1."
     * or "subscribed with Prime.", then " They've subscribed for 39 months, currently on…" for a resub. Group 1: the
     * tier (none: Prime); group 2: the months. Read here and, as is, by the page's own script (WebStream.TWITCH_EMOTES_JS).
     */
    static final String PAGE_SUB = "^subscribed (?:at Tier ([1-3])|with Prime)\\.(?:\\s+They've subscribed for (\\d{1,4}) months?\\b.*)?$";
    private static final Pattern PAGE_SUB_RE = Pattern.compile(PAGE_SUB, Pattern.CASE_INSENSITIVE);

    /**
     * The words a past-stream page's sub line becomes, the same as live chat's ("⭐ Resubscribed · 39 months · Tier 1"),
     * by kind ({@code sub}; {@code resub}; {@code resubN}, its months as %s) and plan ({@code Prime}, {@code 1} to {@code 3}).
     * The page's script picks from them as {@link #pageSub} does.
     */
    /**
     * A label that wraps only between its pieces (" · "): an icon stays with its word ("👑 Prime") and a number with
     * its unit ("32 months"), never one at the end of a line and the other on the next.
     */
    static String keep(String label) {
        if (label == null) return null;
        String[] pieces = label.split(" · ", -1);
        for (int i = 0; i < pieces.length; i++) pieces[i] = pieces[i].replace(' ', '\u00a0');
        return String.join(" · ", pieces);
    }

    static Map<String, Map<String, String>> pageSubLabels() {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        for (String kind : new String[]{"sub", "resub", "resubN"}) {
            Map<String, String> byPlan = new LinkedHashMap<>();
            for (String p : new String[]{"Prime", "1", "2", "3"}) {
                String plan = plan(p.equals("Prime") ? p : p + "000");
                byPlan.put(p, keep((kind.equals("sub") ? subscribed() : resubscribed(kind.equals("resub") ? null : "%s")) + plan));
            }
            out.put(kind, byPlan);
        }
        return out;
    }

    /**
     * A past-stream page's sub, resub or gift line ({@link #pageNotice}) as live chat says it, so the name isn't said twice
     * and Twitch's own sentence goes: a label from {@link #pageSubLabels}, or the words after the name for one it writes
     * otherwise (a gift, another language).
     */
    static String pageSub(String user, String text) {
        String rest = text.trim().substring(Math.min(text.trim().length(), user.trim().length())).trim();
        Matcher m = PAGE_SUB_RE.matcher(rest);
        if (!m.matches()) return rest;
        String plan = m.group(1) == null ? "Prime" : m.group(1);
        long months = m.group(2) == null ? 0 : Long.parseLong(m.group(2));
        Map<String, Map<String, String>> labels = pageSubLabels();
        if (months == 0) return labels.get("sub").get(plan);
        return months > 1 ? labels.get("resubN").get(plan).replace("%s", num(months)) : labels.get("resub").get(plan);
    }

    /** " · 👑 Prime", " · 🥉 Tier 1"… for a sub's plan, with Chat stats' icons; empty when Twitch doesn't say. */
    static String plan(String plan) {
        int t = tier(plan);
        return t < 0 ? "" : t == 0 ? " · " + PRIME_ICON + " " + I18n.t("Prime")
                : " · " + TIER_ICONS[t - 1] + " " + I18n.f("Tier %s", String.valueOf(t));
    }

    /** A Twitch sub plan ({@code msg-param-sub-plan}): 0 for Prime, 1 to 3 for the tiers, -1 for none or unknown. */
    static int tier(String plan) {
        if (plan == null || plan.isEmpty()) return -1;
        if (plan.equalsIgnoreCase("Prime")) return 0;
        return plan.length() == 4 && plan.endsWith("000") && plan.charAt(0) >= '1' && plan.charAt(0) <= '3' ? plan.charAt(0) - '0' : -1;
    }

    static String bits(long bits) {
        return bits <= 0 ? null : BITS_ICON + " " + (bits == 1 ? I18n.t("1 Bit") : I18n.f("%s Bits", num(bits)));
    }

    /** A word that may be a cheer: its name, then its Bits ("Cheer500"). */
    private static final Pattern CHEER = Pattern.compile("(?<!\\S)([A-Za-z0-9]*[A-Za-z])([1-9]\\d{0,6})(?!\\S)\\s*");

    /**
     * What was said with a Twitch cheer, without the cheers themselves: the line already says how many Bits. Other words
     * can look the same ("level3"), so only the names whose amounts add up to the Bits sent are taken out.
     */
    static List<Emotes.Part> withoutCheers(List<Emotes.Part> said, long bits) {
        if (bits <= 0) return said;
        Map<String, Long> amounts = new LinkedHashMap<>();
        for (Emotes.Part p : said) {
            if (p.emote()) continue;
            Matcher m = CHEER.matcher(p.text);
            while (m.find()) amounts.merge(m.group(1).toLowerCase(Locale.ROOT), Long.parseLong(m.group(2)), Long::sum);
        }
        Set<String> cheers = addingUpTo(amounts, bits);
        if (cheers.isEmpty()) return said;
        return strip(said, cheers);
    }

    /**
     * A past stream's Twitch chat line (its page writes cheers as words, without the Bits sent): the Bits in it, counted
     * from the cheers' names ({@link Emotes#cheerNames}); 0 when there's no cheer. {@code said[0]}: the words without them.
     */
    static long pageCheers(List<Emotes.Part> parts, Set<String> names, List<List<Emotes.Part>> said) {
        long bits = 0;
        Set<String> found = new HashSet<>();
        for (Emotes.Part p : parts) {
            if (p.emote()) continue;
            Matcher m = CHEER.matcher(p.text);
            while (m.find()) {
                String name = m.group(1).toLowerCase(Locale.ROOT);
                if (!names.contains(name)) continue;
                found.add(name);
                bits += Long.parseLong(m.group(2));
            }
        }
        said.add(bits > 0 ? strip(parts, found) : parts);
        return bits;
    }

    /**
     * What Twitch's past-stream page writes after the person's name for a sub, resub or gift ("subscribed at Tier 1.",
     * "gifted a Tier 1 sub to …", "is gifting 5 Tier 1 Subs…", "is continuing the Gift Sub…", "converted from a Prime
     * sub…", "is paying forward the Gift…"). Read here and, as is, by the page's own script.
     */
    static final String PAGE_NOTICE = "^(?:subscribed|gifted|is gifting|is continuing|converted from|is paying forward)\\b";
    private static final Pattern PAGE_NOTICE_RE = Pattern.compile(PAGE_NOTICE, Pattern.CASE_INSENSITIVE);

    /**
     * A past stream's Twitch line that's a sub, resub or gift: the page writes those from the person, starting with their
     * name, then one of {@link #PAGE_NOTICE}'s words (someone who just starts with their own name is only chatting).
     */
    static boolean pageNotice(String user, String text) {
        if (user == null || user.trim().isEmpty() || text == null) return false;
        String t = text.trim(), u = user.trim();
        if (!t.toLowerCase(Locale.ROOT).startsWith(u.toLowerCase(Locale.ROOT) + " ")) return false;
        return PAGE_NOTICE_RE.matcher(t.substring(u.length()).trim()).find();
    }

    private static final Pattern PAGE_GIFT_RE = Pattern.compile("^gifted a Tier ([1-3]) sub to ", Pattern.CASE_INSENSITIVE);

    /**
     * A past stream's Twitch sub line as live chat's notice for it ({msg-id, sub plan}), so Chat stats counts both alike:
     * "subscribed at Tier 2." is {"sub", "2000"}, "subscribed with Prime. They've subscribed for 5 months…" {"resub",
     * "Prime"}, "gifted a Tier 1 sub to …" {"subgift", "1000"}. Null for any other line, and for notices live chat
     * doesn't count either ("is gifting 5 …" comes with a line for each gift).
     */
    static String[] pageNoticeKind(String user, String text) {
        if (!pageNotice(user, text)) return null;
        String rest = text.trim().substring(user.trim().length()).trim();
        Matcher m = PAGE_SUB_RE.matcher(rest);
        if (m.matches()) return new String[]{m.group(2) == null ? "sub" : "resub", m.group(1) == null ? "Prime" : m.group(1) + "000"};
        Matcher g = PAGE_GIFT_RE.matcher(rest);
        return g.find() ? new String[]{"subgift", g.group(1) + "000"} : null;
    }

    /** Where a past stream's lines are counted ({@link ChatStats}). */
    interface Counter {
        /** False for a moment of the stream whose chat was counted before. */
        boolean counts(long at);

        void message(String user, int roles, long at);

        void emotes(List<Emotes.Part> parts);

        void notice(String kind, int viewers, String plan);

        void bits(int n);
    }

    /**
     * Counts a Twitch past stream's whole line where the page shows it itself: its support, then what was said. A sub or
     * gift notice, or a cheer on its own, isn't a message, as in live chat.
     */
    static void countPageLine(Counter cs, ChatSource.Message m, Set<String> cheers) {
        countPage(cs, m.user, m.text, m.at, m.parts, cheers);
        if (pageNotice(m.user, m.text)) return;
        if (cheers != null) {
            List<List<Emotes.Part>> said = new ArrayList<>();
            if (pageCheers(m.parts, cheers, said) > 0 && said.get(0).isEmpty()) return;
        }
        cs.message(m.user, m.roles, m.at);
        cs.emotes(m.parts);
    }

    /**
     * Counts a Twitch past stream's line read off its page in Chat stats, as live chat counts the same support: a sub
     * or gift ({@link #pageNoticeKind}), or the Bits cheered in it. Both ways the page's replay is shown use this.
     * {@code at}: when it was sent (0: not known); a part watched again counts once.
     */
    static void countPage(Counter cs, String user, String text, long at, List<Emotes.Part> parts, Set<String> cheers) {
        if (cs == null || cheers == null || user == null || text == null || !cs.counts(at)) return;
        String[] k = pageNoticeKind(user, text);
        if (k != null) cs.notice(k[0], 0, k[1]);
        else if (!pageNotice(user, text)) {
            long bits = pageCheers(parts, cheers, new java.util.ArrayList<>());
            if (bits > 0) cs.bits((int) Math.min(Integer.MAX_VALUE, bits));
        }
    }

    /** The words without the cheers with these names, and the spaces after them. */
    private static List<Emotes.Part> strip(List<Emotes.Part> said, Set<String> cheers) {
        List<Emotes.Part> out = new ArrayList<>();
        for (Emotes.Part p : said) {
            if (p.emote()) {
                out.add(p);
                continue;
            }
            Matcher m = CHEER.matcher(p.text);
            StringBuilder b = new StringBuilder();
            int last = 0;
            while (m.find()) {
                if (!cheers.contains(m.group(1).toLowerCase(Locale.ROOT))) continue;
                b.append(p.text, last, m.start());
                last = m.end();
            }
            String left = b.append(p.text, last, p.text.length()).toString();
            if (out.isEmpty()) left = left.replaceFirst("^\\s+", "");
            if (!left.isEmpty()) out.add(new Emotes.Part(left, null));
        }
        int end = out.size() - 1;
        if (end >= 0 && !out.get(end).emote()) {
            String left = trimEnd(out.remove(end).text);
            if (!left.isEmpty()) out.add(new Emotes.Part(left, null));
        }
        return out;
    }

    /** Without the spaces at its end (a loop: "\\s+$" tries every space in a long run, so it takes time squared). */
    static String trimEnd(String s) {
        int e = s.length();
        while (e > 0 && Character.isWhitespace(s.charAt(e - 1))) e--;
        return s.substring(0, e);
    }

    /** The names whose amounts make up the Bits sent, trying those called a cheer first; empty when none do. */
    private static Set<String> addingUpTo(Map<String, Long> amounts, long bits) {
        List<String> names = new ArrayList<>(amounts.keySet());
        names.sort((x, y) -> Boolean.compare(y.contains("cheer"), x.contains("cheer")));
        int n = Math.min(names.size(), 10); // more kinds than that in one message: not worth the search
        for (int pick = 1; pick < 1 << n; pick++) {
            long sum = 0;
            for (int i = 0; i < n; i++) if ((pick & 1 << i) != 0) sum += amounts.get(names.get(i));
            if (sum != bits) continue;
            Set<String> out = new HashSet<>();
            for (int i = 0; i < n; i++) if ((pick & 1 << i) != 0) out.add(names.get(i));
            return out;
        }
        return Collections.emptySet();
    }

    /** Kick's alerts. */
    static String kick(KickSupport.Event e) {
        switch (e.kind) {
            case SUB: return subscribed();
            case RESUB: return resubscribed(e.months > 1 ? num(e.months) : null);
            case GIFT: return e.count <= 1 ? GIFT_ICON + " " + I18n.t("Gifted a sub") : GIFT_ICON + " " + I18n.f("Gifted %s subs", num(e.count));
            case KICKS: return KICKS_ICON + " " + (e.count == 1 ? I18n.t("1 Kick") : I18n.f("%s Kicks", num(e.count)));
            default: return RAID_ICON + " " + (e.viewers == 1 ? I18n.t("Hosted with 1 viewer") : I18n.f("Hosted with %s viewers", num(e.viewers)));
        }
    }

    /** YouTube's: {@code kind} sticker, member or gift (see LiveChat's reader); a Super Chat is just its amount. */
    static String youTube(String kind, String amount, long count) {
        switch (kind == null ? "" : kind) {
            case "sticker": return amount.isEmpty() ? PAID_ICON + " " + I18n.t("Super Sticker") : PAID_ICON + " " + amount + " · " + I18n.t("Super Sticker");
            case "member": return SUB_ICON + " " + I18n.t("New member");
            case "gift": return count <= 1 ? GIFT_ICON + " " + I18n.t("Gifted a membership") : GIFT_ICON + " " + I18n.f("Gifted %s memberships", num(count));
            default: return amount == null || amount.isEmpty() ? null : PAID_ICON + " " + amount;
        }
    }

    /** A paid message's amount in cents of a dollar: "💰 $5", "💰 $2.50". */
    static String dollars(long cents) {
        if (cents <= 0) return null;
        return PAID_ICON + " $" + (cents % 100 == 0 ? String.valueOf(cents / 100) : String.format(Locale.US, "%.2f", cents / 100f));
    }

    /** An Odysee tip: in dollars, or in its own credits (LBC). */
    static String odysee(double amount, boolean dollars) {
        if (amount <= 0) return null;
        String n = String.format(Locale.US, amount == Math.rint(amount) ? "%.0f" : "%.2f", amount); // whole: every digit, however large
        return dollars ? PAID_ICON + " $" + n : PAID_ICON + " " + n + " LBC";
    }

    /** A count with thousands apart, the same in chat and in Chat stats: "12,345". */
    static String num(long n) {
        return String.format(Locale.US, "%,d", n);
    }
}

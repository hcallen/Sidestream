package app.rewind;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.style.ImageSpan;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * The little pictures before a chatter's name (moderator, VIP, subscriber…). A badge is an {@link Emotes.Part}
 * whose picture is a web address (Kick's level and event badges, a channel's own subscriber badges) or one of the
 * simple icons drawn here: "badge:KIND:SERVICE".
 */
final class Badges {
    private Badges() {
    }

    private static final String DRAWN = "badge:", KICK_SUB = "kicksub:", TWITCH_BADGE = "twitch:";

    // ---------------- which badges a chatter has ----------------

    /** From a Kick message's {@code sender.identity}; null when there are none. See {@link #resolve}. */
    static List<Emotes.Part> kick(JSONObject identity) {
        if (identity == null) return null;
        List<Object[]> found = new ArrayList<>(); // {order, picture}
        JSONArray own = identity.optJSONArray("badges");
        for (int i = 0; own != null && i < own.length(); i++) {
            JSONObject b = own.optJSONObject(i);
            if (b == null) continue;
            String type = J.str(b, "type");
            String pic = "subscriber".equals(type) ? KICK_SUB + b.optInt("count", 1) : drawn(type, Service.KICK);
            if (pic != null) found.add(new Object[]{b.optInt("sort_order", 10), pic});
        }
        JSONArray global = identity.optJSONArray("badges_v2");
        for (int i = 0; global != null && i < global.length(); i++) {
            JSONObject b = global.optJSONObject(i);
            if (b == null || !b.optBoolean("selected", true)) continue;
            String url = J.str(b, "image_url");
            if (url.startsWith("https://")) found.add(new Object[]{b.optInt("sort_order", 4), url});
        }
        if (found.isEmpty()) return null;
        Collections.sort(found, (x, y) -> Integer.compare((Integer) x[0], (Integer) y[0]));
        List<Emotes.Part> out = new ArrayList<>();
        for (Object[] f : found) out.add(new Emotes.Part("", (String) f[1]));
        return out;
    }

    /** From Twitch's {@code badges} tag ("moderator/1,subscriber/12"); null when there are none. See {@link #resolve}. */
    static List<Emotes.Part> twitch(String tag) {
        if (tag == null || tag.isEmpty()) return null;
        List<Emotes.Part> out = new ArrayList<>();
        for (String b : tag.split(",")) if (b.indexOf('/') > 0) out.add(new Emotes.Part("", TWITCH_BADGE + b));
        return out.isEmpty() ? null : out;
    }

    /** From a Rumble chatter's badge names, with the pictures Rumble has for them (name → address); null when there are none. */
    static List<Emotes.Part> rumble(JSONArray names, Map<String, String> pictures) {
        List<Emotes.Part> out = new ArrayList<>();
        for (int i = 0; names != null && i < names.length(); i++) {
            String url = pictures.get(names.optString(i));
            if (url != null) out.add(new Emotes.Part("", url));
        }
        return out.isEmpty() ? null : out;
    }

    /** Marks a chatter's profile picture among a line's badges: drawn round, first, under its own setting. */
    static final String AVATAR = "\u0000avatar";
    private static final String INITIAL = "initial";

    /** The line's badges with the chatter's profile picture in front (none: the badges as they are). */
    static List<Emotes.Part> withAvatar(String pictureUrl, List<Emotes.Part> badges) {
        if (pictureUrl == null || !(pictureUrl.startsWith("https://") || pictureUrl.startsWith(DRAWN + INITIAL + ":"))) return badges;
        List<Emotes.Part> out = new ArrayList<>(badges == null ? 1 : badges.size() + 1);
        out.add(new Emotes.Part(AVATAR, pictureUrl));
        if (badges != null) out.addAll(badges);
        return out;
    }

    /** As above; a chatter with no picture gets their initial on a circle in their name's colour, as the sites show it. */
    static List<Emotes.Part> withAvatar(String pictureUrl, List<Emotes.Part> badges, String name, int color) {
        boolean has = pictureUrl != null && pictureUrl.startsWith("https://");
        return withAvatar(has ? pictureUrl : initial(name, color), badges);
    }

    /** The drawn picture for a name's initial in a colour; null without a name. */
    static String initial(String name, int color) {
        if (name == null || name.trim().isEmpty()) return null;
        return drawnText(Ui.initialOf(name), color);
    }

    /** The drawn picture for a few letters (one to three) on a circle in a colour. */
    static String drawnText(String letters, int color) {
        return DRAWN + INITIAL + ":" + String.format(java.util.Locale.ROOT, "%06X", color & 0xFFFFFF) + ":" + letters.replace(":", "");
    }

    /**
     * The pictures to show (may load the channel's lists: not on the main thread). Kick subscriber badges become the
     * channel's own picture for that many months, Twitch's the ones Twitch has for them; without those, a drawn icon.
     * {@code channel}: Kick's slug, or Twitch's numeric user id.
     */
    static List<Emotes.Part> resolve(List<Emotes.Part> badges, String channel) {
        return resolve(badges, channel, true);
    }

    /** {@code wait} false (for a line of live chat, which never waits): with the channel's lists as far as they're loaded. */
    static List<Emotes.Part> resolve(List<Emotes.Part> badges, String channel, boolean wait) {
        if (badges == null) return null;
        List<Emotes.Part> out = new ArrayList<>(badges.size());
        for (Emotes.Part p : badges) {
            if (p.url.startsWith(TWITCH_BADGE)) {
                String b = p.url.substring(TWITCH_BADGE.length());
                String pic = Emotes.twitchBadge(b, channel, wait);
                if (pic == null) pic = drawn(b.substring(0, b.indexOf('/')), Service.TWITCH);
                if (pic != null) out.add(new Emotes.Part("", pic));
                continue;
            }
            if (!p.url.startsWith(KICK_SUB)) {
                out.add(p);
                continue;
            }
            out.add(new Emotes.Part("", kickSubscriber(channel, Integer.parseInt(p.url.substring(KICK_SUB.length())), wait)));
        }
        return out;
    }

    /** A Kick channel's own subscriber badge for that many months ({@code slug}: the channel's), else the drawn one (may load: not on the main thread). */
    static String kickSubscriber(String slug, int months) {
        return kickSubscriber(slug, months, true);
    }

    static String kickSubscriber(String slug, int months, boolean wait) {
        int best = 0;
        String url = drawn("subscriber", Service.KICK);
        for (Map.Entry<String, String> e : Emotes.kickSubBadges(slug, wait).entrySet()) {
            int m = Integer.parseInt(e.getKey());
            if (m <= months && m > best) {
                best = m;
                url = e.getValue();
            }
        }
        return url;
    }

    /** The drawn icon for a badge's name on its site; null for one we have no icon for. */
    static String drawn(String type, Service service) {
        String kind;
        switch (type) {
            case "broadcaster":
            case "moderator":
            case "vip":
            case "og":
            case "founder":
            case "subscriber":
            case "verified":
            case "staff":
                kind = type;
                break;
            case "lead_moderator":
                kind = "moderator";
                break;
            case "partner":
                kind = "verified";
                break;
            case "admin":
            case "global_mod":
                kind = "staff";
                break;
            case "sub_gifter":
            case "sub-gifter":
                kind = "gifter";
                break;
            default:
                return null;
        }
        return DRAWN + kind + ":" + service.name();
    }

    // ---------------- drawing ----------------

    static boolean isDrawn(String url) {
        return url.startsWith(DRAWN);
    }

    /** Draws an icon on a 24 × 24 grid: a coloured square with a white sign. */
    static Bitmap draw(String url) {
        String[] k = url.split(":", 4);
        if (k.length == 4 && INITIAL.equals(k[1])) return drawInitial(0xFF000000 | Integer.parseInt(k[2], 16), k[3]);
        boolean kick = k.length > 2 && k[2].equals(Service.KICK.name());
        int px = 72;
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(px / 24f, px / 24f);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        fg.setColor(0xFFFFFFFF);
        Path p = new Path();
        int color;
        switch (k[1]) {
            case "broadcaster": // a camera
                color = 0xFFE5383B;
                p.addRoundRect(new RectF(4, 7.5f, 14.5f, 16.5f), 1.6f, 1.6f, Path.Direction.CW);
                poly(p, 15.5f, 11, 20, 8, 20, 16, 15.5f, 13);
                break;
            case "moderator": // a shield
                color = kick ? 0xFF1E88E5 : 0xFF00AD03;
                p.moveTo(12, 4);
                p.lineTo(18.5f, 6.3f);
                p.cubicTo(18.5f, 13, 17, 17, 12, 20);
                p.cubicTo(7, 17, 5.5f, 13, 5.5f, 6.3f);
                p.close();
                break;
            case "vip": // a gem
                color = 0xFFE005B9;
                poly(p, 7.5f, 6, 16.5f, 6, 20, 10.5f, 12, 19, 4, 10.5f);
                break;
            case "founder":
                color = 0xFFF08C00;
                label(c, color, fg, "1");
                return b;
            case "og":
                color = 0xFF0F9D8A;
                label(c, color, fg, "OG");
                return b;
            case "staff": // a spanner's simple stand-in: a bolt
                color = 0xFF3A3F45;
                poly(p, 13.5f, 3.5f, 6, 13.5f, 11, 13.5f, 10, 20.5f, 18, 10, 12.7f, 10);
                break;
            case "gifter": // a present
                color = 0xFF2F6FED;
                p.addRect(5, 8.5f, 11.2f, 11.5f, Path.Direction.CW);
                p.addRect(12.8f, 8.5f, 19, 11.5f, Path.Direction.CW);
                p.addRect(6, 12.7f, 11.2f, 19, Path.Direction.CW);
                p.addRect(12.8f, 12.7f, 18, 19, Path.Direction.CW);
                poly(p, 12, 8, 7.5f, 7, 8.5f, 4);
                poly(p, 12, 8, 16.5f, 7, 15.5f, 4);
                break;
            case "verified": // a tick
                color = kick ? 0xFF2EA80F : 0xFF9147FF;
                poly(p, 5, 12.5f, 7.2f, 10.3f, 10.5f, 13.6f, 16.8f, 7, 19, 9.2f, 10.5f, 18);
                break;
            default: // subscriber: a star
                color = kick ? 0xFF2EA80F : 0xFF8205B4;
                for (int i = 0; i < 10; i++) {
                    double at = Math.PI * i / 5 - Math.PI / 2;
                    float r = i % 2 == 0 ? 8.6f : 3.9f, x = 12 + (float) Math.cos(at) * r, y = 12.6f + (float) Math.sin(at) * r;
                    if (i == 0) p.moveTo(x, y);
                    else p.lineTo(x, y);
                }
                p.close();
        }
        bg.setColor(color);
        c.drawRoundRect(new RectF(0, 0, 24, 24), 4.5f, 4.5f, bg);
        c.drawPath(p, fg);
        return b;
    }

    /** A chatter's initial: white on their colour, filling the square (the chat draws it round). */
    private static Bitmap drawInitial(int color, String letter) {
        int px = 72;
        Bitmap b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(color);
        Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        fg.setColor(0xFFFFFFFF);
        fg.setTypeface(Typeface.DEFAULT_BOLD);
        fg.setTextAlign(Paint.Align.CENTER);
        int n = letter.codePointCount(0, letter.length()); // two or three letters (streams in a merged chat) fit the circle
        fg.setTextSize(px * (n <= 1 ? 0.55f : n == 2 ? 0.42f : 0.32f));
        c.drawText(letter, px / 2f, px / 2f - (fg.ascent() + fg.descent()) / 2, fg);
        return b;
    }

    private static void poly(Path p, float... xy) {
        p.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) p.lineTo(xy[i], xy[i + 1]);
        p.close();
    }

    private static void label(Canvas c, int color, Paint fg, String text) {
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(color);
        c.drawRoundRect(new RectF(0, 0, 24, 24), 4.5f, 4.5f, bg);
        fg.setTypeface(Typeface.DEFAULT_BOLD);
        fg.setTextAlign(Paint.Align.CENTER);
        fg.setTextSize(text.length() > 1 ? 14 : 18);
        c.drawText(text, 12, 12 - (fg.ascent() + fg.descent()) / 2, fg);
    }

    /** A badge in a line: centred on the name, with a gap after it; takes no room while badges are switched off. */
    static final class Span extends ImageSpan {
        private int gap;
        private final BooleanSupplier on;
        /** The picture it shows now, once it has taken another's place ({@link #take}). */
        private android.graphics.drawable.Drawable taken;

        Span(android.graphics.drawable.Drawable d, int gap, BooleanSupplier on) {
            super(d);
            this.gap = gap;
            this.on = on;
        }

        @Override
        public android.graphics.drawable.Drawable getDrawable() {
            return taken != null ? taken : super.getDrawable();
        }

        /**
         * Shows {@code other}'s picture from now on where it takes the same room, so the line only has to be drawn again,
         * not laid out; false (and nothing changes) where it doesn't.
         */
        boolean take(Span other) {
            android.graphics.Rect mine = getDrawable().getBounds(), its = other.getDrawable().getBounds();
            if (!sameRoom(mine.width(), mine.height(), gap, its.width(), its.height(), other.gap)) return false;
            taken = other.getDrawable();
            return true;
        }

        /** The gap after it, beside text of this size now (one without a gap stays so). */
        void gapFor(float textPx, boolean round) {
            if (gap > 0) gap = Emotes.badgeGap(textPx, round);
        }

        static boolean sameRoom(int width, int height, int gap, int otherWidth, int otherHeight, int otherGap) {
            return width == otherWidth && height == otherHeight && gap == otherGap;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) paint.getFontMetricsInt(fm); // never makes a line taller
            return on.getAsBoolean() ? getDrawable().getBounds().width() + gap : 0;
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            if (!on.getAsBoolean()) return;
            Paint.FontMetricsInt fm = paint.getFontMetricsInt();
            android.graphics.drawable.Drawable d = getDrawable();
            canvas.save();
            canvas.translate(x, y + (fm.ascent + fm.descent - d.getBounds().height()) / 2f);
            d.draw(canvas);
            canvas.restore();
        }
    }
}

package app.rewind;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Who a chat line answers and what they had said, shown small above it on one line ({@link #fit}) ("↩ @name  their message"), the same on every
 * service that says so; and the @names in what people say. The quote's place in a line is marked with this object.
 */
final class ChatReply {
    /** How big it is, beside the line's own text. */
    static final float SIZE = 0.8f;
    /**
     * Its words: nearly as bright as the line's own, so they read over the video (with the shadow every line has there)
     * and on black alike, with no background (owner, 2026-12-20); smaller and a little dimmer, so it's still the quote.
     */
    static final int COLOR = 0xFFE1E6E9;

    /** Without its @. */
    final String to;
    /** In pieces, as a line's; empty when the service names only the person. */
    final List<Emotes.Part> said;

    private ChatReply(String to, List<Emotes.Part> said) {
        this.to = to;
        this.said = said;
    }

    /** Null when nobody is named: an ordinary line. */
    static ChatReply of(String to, List<Emotes.Part> said) {
        String name = to == null ? "" : to.trim();
        if (name.startsWith("@")) name = name.substring(1);
        return name.isEmpty() ? null : new ChatReply(name, said == null ? Collections.emptyList() : oneLine(said));
    }

    /** The same, with the channel's emote words as pictures. */
    static ChatReply withWords(ChatReply r, java.util.Map<String, String> words) {
        return r == null || r.said.isEmpty() ? r : new ChatReply(r.to, Emotes.withWords(r.said, words));
    }

    /** The same, its line breaks as spaces. */
    private static List<Emotes.Part> oneLine(List<Emotes.Part> said) {
        List<Emotes.Part> out = new ArrayList<>();
        for (Emotes.Part p : said) out.add(p.emote() ? p : new Emotes.Part(LiveChat.SPACES.matcher(p.text).replaceAll(" "), null));
        return out;
    }

    /**
     * What's said without the "@name" a site puts before an answer, since the quote above says who it is for. Left as
     * it is when nothing else was said. {@code login}: the name it's written with when {@code reply}'s is in another script.
     */
    static List<Emotes.Part> withoutName(List<Emotes.Part> said, ChatReply reply, String login) {
        if (reply == null || said.isEmpty() || said.get(0).emote()) return said;
        String t = said.get(0).text;
        for (String n : new String[]{reply.to, login}) {
            if (n.isEmpty() || !t.toLowerCase(Locale.ROOT).startsWith("@" + n.toLowerCase(Locale.ROOT) + " ")) continue;
            String rest = t.substring(n.length() + 2).trim();
            if (rest.isEmpty() && said.size() == 1) return said;
            List<Emotes.Part> out = new ArrayList<>(said);
            if (rest.isEmpty()) out.remove(0);
            else out.set(0, new Emotes.Part(t.substring(n.length() + 2), null));
            return out;
        }
        return said;
    }

    private static final Pattern MENTION = Pattern.compile("(?<![\\p{L}\\p{N}_.@/])@[\\p{L}\\p{N}_](?:[\\p{L}\\p{N}\\p{M}_.-]*[\\p{L}\\p{N}\\p{M}_])?(?![\\p{L}\\p{N}_@])(?::[0-9a-f]{1,4}\\b)?");

    /** Where the @names are in {@code text}: {start, end} each (an e-mail or web address has none); Odysee's end in ":5". */
    static List<int[]> mentions(String text) {
        if (text.indexOf('@') < 0) return Collections.emptyList(); // most lines
        List<int[]> out = new ArrayList<>();
        Matcher m = MENTION.matcher(text);
        while (m.find()) out.add(new int[]{m.start(), m.end()});
        return out;
    }

    private static final Pattern ODYSEE_END = Pattern.compile(":[0-9a-f]{1,4}$"), NOT_IN_NAMES = Pattern.compile("[^\\p{L}\\p{N}\\p{M}]+");

    /** A name as it's compared: written with or without its @, capitals, "_" or spaces, it's the same one. */
    private static String plain(String name) {
        return NOT_IN_NAMES.matcher(ODYSEE_END.matcher(name.toLowerCase(Locale.ROOT)).replaceFirst("")).replaceAll("");
    }

    /** What a streamer may be called in chat, from their name, login and link ({@link #isStreamer}). */
    static Set<String> names(String... all) {
        Set<String> out = new HashSet<>();
        for (String n : all) if (n != null && !plain(n).isEmpty()) out.add(plain(n));
        return out;
    }

    static boolean isStreamer(String name, Set<String> streamer) {
        return !streamer.isEmpty() && streamer.contains(plain(name));
    }

    /**
     * Whom a line is about, as written: the chatter it answers ({@code answers}; null: nobody) and every name
     * {@code said} @mentions (Odysee's without its ":5"). Null for most lines. A line about a chatter you hid goes with
     * them while replies and mentions are hidden too ({@link LiveChat#replyFlag}).
     */
    static String[] about(String answers, String said) {
        boolean answered = answers != null && !answers.isEmpty();
        List<int[]> at = said == null ? Collections.<int[]>emptyList() : mentions(said);
        if (at.isEmpty()) return answered ? new String[]{answers} : null;
        List<String> out = new ArrayList<>();
        if (answered) out.add(answers);
        for (int[] m : at) out.add(ODYSEE_END.matcher(said.substring(m[0] + 1, m[1])).replaceFirst(""));
        return out.toArray(new String[0]);
    }

    /**
     * Cuts a line's quote off with "…" where it no longer fits {@code room} pixels, so it takes one line however much they
     * had said (owner, 2026-12-31: chat is to be compact). What is cut is gone: a line made wider later stays as it is.
     */
    static void fit(TextView line, int room) {
        CharSequence text = line.getText();
        if (room <= 0 || !(text instanceof Spanned)) return;
        ChatReply[] all = ((Spanned) text).getSpans(0, text.length(), ChatReply.class);
        if (all.length == 0) return; // most lines answer nobody
        int end = ((Spanned) text).getSpanEnd(all[0]) - 1; // its line break
        if (end <= 0) return;
        CharSequence quote = text.subSequence(0, end);
        CharSequence cut = android.text.TextUtils.ellipsize(quote, line.getPaint(), room, android.text.TextUtils.TruncateAt.END);
        if (cut == quote || cut.length() == 0) return; // it fits, or nothing would
        int keep = cut.length() - 1;
        SpannableStringBuilder b = new SpannableStringBuilder(text);
        // The pictures cut off go too: one that covers just what "…" replaces would be drawn in its place.
        // An emote still loading goes also when only its end is cut: its picture would come for half a name.
        for (Object o : b.getSpans(keep, end, Object.class))
            if (o instanceof Emotes.Pending || o instanceof android.text.style.ReplacementSpan && b.getSpanStart(o) >= keep) b.removeSpan(o);
        b.replace(keep, end, "…");
        Support.shift(line, cut.length() - end); // support taken out goes back where it was
        line.setText(b);
    }

    /** Takes the quote of a chatter you hid out of a line, new or already shown: their words leave the line that answers them. */
    static void dropHidden(TextView line, Store store, Service service) {
        CharSequence text = line.getText();
        if (!(text instanceof Spanned)) return;
        ChatReply[] all = ((Spanned) text).getSpans(0, text.length(), ChatReply.class);
        if (all.length == 0 || !store.chatterHidden(service, all[0].to)) return;
        SpannableStringBuilder b = new SpannableStringBuilder(text);
        int from = b.getSpanStart(all[0]), to = b.getSpanEnd(all[0]);
        b.removeSpan(all[0]);
        b.delete(from, to);
        Support.shift(line, from - to); // support taken out goes back where it was
        line.setText(b);
    }
}

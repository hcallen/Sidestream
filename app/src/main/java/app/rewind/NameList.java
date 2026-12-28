package app.rewind;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * A list a viewer types up for chat, kept by service (owner, 2026-12-25): what is hidden or highlighted in one
 * service's chat is only so there. Both lists are saved ({@link Store#names}), listed and changed the same way in
 * Settings, the player's Chat menu and the phone page; what differs between them is here.
 */
enum NameList {
    /** Usernames whose messages never show. */
    HIDDEN("hiddenChatters", "Hidden chatters",
            "Messages from these usernames never show. Type a username, then Hide; Show again brings a name back.",
            "Username", "Hide", "Show again", "🙈", "👁",
            "Hide a username's messages", "%d hidden",
            "Hide \"%s\"", "Their messages never show in %s chat",
            "No hidden chatters", "Type a username above to hide their messages",
            "%s is hidden", "%s is shown again"),
    /** Words and phrases that put a box around the messages they are in ({@link ChatWords}, {@link Highlight#WORD}). */
    WORDS("highlightWords", "Highlighted words",
            "A message with one of these words or phrases gets a box around it. Type a word, then Highlight; Remove takes it off the list.",
            "Word or phrase", "Highlight", "Remove", "❝", "🗑",
            "Put a box around messages with a word you pick", "%d highlighted",
            "Highlight \"%s\"", "Messages with it get a box in %s chat",
            "No highlighted words", "Type a word or phrase above to highlight it",
            "Highlighting \"%s\"", "No longer highlighting \"%s\"");

    /** What the names it is saved under start with; a service's own is {@link #key}. */
    final String saved;
    /** Its name, and what is said once above its boxes in Settings and on the page. */
    final String title, note;
    /** The empty box's hint, the button that adds what's typed, and what takes an entry off again. */
    final String hint, add, remove;
    /** The symbols of its rows in the Chat menu, and of an entry's row there. */
    final String symbol, entrySymbol;
    /** Its row in the Chat menu: with nothing on the list, and with how many are. */
    final String invite, count;
    /** The Chat menu's row that adds what's typed ("%s"), and what that does in a service's chat ("%s"). */
    final String addThis, addsWhere;
    /** The Chat menu's row while nothing is on the list. */
    final String none, noneHint;
    /** Said after an entry ("%s") was added or removed. */
    final String added, removed;

    NameList(String saved, String title, String note, String hint, String add, String remove, String symbol, String entrySymbol,
             String invite, String count, String addThis, String addsWhere, String none, String noneHint, String added, String removed) {
        this.saved = saved;
        this.title = title;
        this.note = note;
        this.hint = hint;
        this.add = add;
        this.remove = remove;
        this.symbol = symbol;
        this.entrySymbol = entrySymbol;
        this.invite = invite;
        this.count = count;
        this.addThis = addThis;
        this.addsWhere = addsWhere;
        this.none = none;
        this.noneHint = noneHint;
        this.added = added;
        this.removed = removed;
    }

    /** Where a service's list is saved, also its box's id on the phone page. */
    String key(Service service) {
        return saved + "_" + service.name();
    }

    /** Whether {@code key} holds one of these lists (or the one for all services there used to be: {@link Store#ALL_CHATTERS}). */
    static boolean isKey(String key) {
        for (NameList list : values()) if (key.startsWith(list.saved)) return true;
        return false;
    }

    /** What is typed as this list saves and compares it; empty: nothing to add. */
    String entry(String typed) {
        return this == HIDDEN ? Store.chatterName(typed) : ChatWords.entry(typed);
    }

    /** The entries in a saved list, parted by commas (or lines), in alphabetical order (owner, 2026-12-25): as they are listed everywhere and saved. */
    Set<String> read(String text) {
        Set<String> set = new TreeSet<>();
        for (String one : text.split("[,\\r\\n]+")) {
            String entry = entry(one);
            if (!entry.isEmpty()) set.add(entry);
        }
        return set;
    }

    /** Its row's title in the Chat menu. */
    String row() {
        return symbol + "  " + title;
    }

    /** How many entries {@code services}' lists have together. */
    int count(Store store, Collection<Service> services) {
        int n = 0;
        for (Service s : services) n += store.names(this, s).size();
        return n;
    }

    /** Which of {@code services} don't have {@code entry} on their list yet. */
    List<Service> without(Store store, Collection<Service> services, String entry) {
        List<Service> out = new ArrayList<>();
        for (Service s : services) if (!store.names(this, s).contains(entry)) out.add(s);
        return out;
    }
}

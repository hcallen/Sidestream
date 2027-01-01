package app.rewind;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * What one of Home's rows can be set to show (how many streams, their order, …), declared once: the TV lists them under the
 * row (Settings → Home screen → Rows) and so does the website, folded away until asked for (owner, 2026-12-29).
 */
final class RowOption {
    final String id, label, note;
    final String[] values, names;
    final Supplier<String> get;
    final Consumer<String> set;

    private RowOption(String id, String label, String note, String[] values, String[] names, Supplier<String> get, Consumer<String> set) {
        this.id = id;
        this.label = label;
        this.note = note;
        this.values = values;
        this.names = names;
        this.get = get;
        this.set = set;
    }

    private static RowOption ints(String id, String label, String note, int[] steps, IntFunction<String> name, Supplier<Integer> get, IntConsumer set) {
        return new RowOption(id, label, note, SettingsActivity.names(steps, String::valueOf), SettingsActivity.names(steps, name),
                () -> String.valueOf(get.get()), v -> set.accept(Integer.parseInt(v)));
    }

    /** Where the choice made now is in {@link #values}; -1: it isn't one of them. */
    int current() {
        return java.util.Arrays.asList(values).indexOf(get.get());
    }

    /** The order of live streams: one setting for Home, the lists that go by it, and the player's stream picker. */
    static RowOption liveSort(Store s) {
        String[] sorts = {"viewers", "newest", "name"};
        String[] names = new String[sorts.length];
        for (int i = 0; i < sorts.length; i++) names[i] = SettingsActivity.liveSortLabel(sorts[i]);
        return new RowOption("liveSort", SettingsActivity.label("liveSort"), SettingsActivity.note("liveSort"), sorts, names, s::liveSort, s::setLiveSort);
    }

    /**
     * The options of Home's row {@code row} (its id in {@link Store#HOME_ROWS}); none for a row that has nothing to
     * choose, nor for one that is off (owner, 2026-12-29: settings that rely on another show only while that one is on).
     */
    static List<RowOption> of(Store s, String row) {
        if (!s.homeRowShown(row)) return new ArrayList<>();
        IntFunction<String> limit = n -> n == 0 ? I18n.t("No limit") : I18n.streams(n);
        List<RowOption> out = new ArrayList<>();
        switch (row) {
            case "continue":
                out.add(ints("continueLimit", "How many", "How many unfinished streams to show", Store.CONTINUE_COUNTS, limit, s::continueLimit, s::setContinueLimit));
                break;
            case "live":
                out.add(liveSort(s));
                break;
            case "past":
                out.add(ints("pastCount", "How many", "How many past streams to show", Store.PAST_COUNTS, I18n::streams, s::pastCount, s::setPastCount));
                out.add(ints("pastDays", "How far back", "How old past streams can be", Store.PAST_DAYS, SettingsActivity::pastDaysLabel, s::pastDays, s::setPastDays));
                out.add(ints("pastPerService", "Most from one service", "How many past streams to show from each service", Store.PAST_PER_SERVICE, limit, s::pastPerService, s::setPastPerService));
                break;
            case "groups":
                out.add(ints("groupTotal", "How many", "How many streams to show in each group", Store.GROUP_TOTALS, limit, s::groupTotal, s::setGroupTotal));
                out.add(ints("groupPerStreamer", "Per streamer", "How many streams to show from each streamer in a group", Store.GROUP_PER_STREAMER, limit, s::groupPerStreamer, s::setGroupPerStreamer));
                break;
            case "recent":
                out.add(ints("recentLimit", "How many", "How many recently watched channels to keep. A lower number forgets the older ones", Store.RECENT_COUNTS, I18n::channels, s::recentLimit, s::setRecentLimit));
                break;
            default:
        }
        return out;
    }

    /** What can be changed about the row, said under its name in Settings; null: only its place and whether it shows. */
    static String summary(String row) {
        switch (row) {
            case "continue": case "past": case "groups": return "Choose how many streams it shows";
            case "live": return "Choose how its streams are sorted";
            case "recent": return "Choose how many channels it keeps";
            default: return null;
        }
    }
}

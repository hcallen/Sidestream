package app.rewind;

/**
 * Following, under Search & browse in the menu: everyone followed, to open or unfollow, and the clean-up of channels
 * that have stopped streaming (owner, 2026-12-22). Laid out as Settings is, sections on the left and rows on the right,
 * so it is that screen with its own sections ({@link SettingsActivity#FOLLOWING}).
 */
public final class FollowingActivity extends SettingsActivity {
    @Override
    String[][] sections() {
        // Categories and the clean-up only where the services shown have them ({@link SettingsActivity#sectionOffered}).
        return offered(FOLLOWING, !store.categories().isEmpty());
    }

    @Override
    String[] heading() {
        return new String[]{Icons.STAR, "Following", "OK  choose  ·  ◀ ▶  switch sides"};
    }
}

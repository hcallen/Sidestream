package app.rewind;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One channel: watch live, follow, and its past streams with where you left off. */
public class ChannelActivity extends Activity implements Screens.Told {
    static final String EXTRA_CHANNEL = "channel";
    private SideBar side;
    private static final int COLUMNS = 4, SIDE_DP = 22, GAP_DP = 6;
    /** How far down the picture behind the top reaches: to the buttons' foot, faded out by then. */
    private static final int BEHIND_DP = 220;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private ImageLoader images;
    private Store store;

    private Channel channel;
    private List<Video> videos;
    private Boolean liveSaved;
    private LinearLayout header;
    private ImageView behind;
    private String behindShows = "";
    private GridLayout grid;
    private TextView status;
    private String focusId;

    static final String EXTRA_PLAY = "play", EXTRA_AT = "at";

    static void open(Context c, Channel ch) {
        c.startActivity(intent(c, ch));
    }

    /**
     * A past stream sent from the phone while no Sidestream screen is in front: its channel's page opens (as a live
     * stream's does then), and the stream on it: from {@code atMs} when over 0, else as Home would (asking to resume).
     */
    static void openPlaying(Context c, Video v, long atMs) {
        c.startActivity(intent(c, Ui.channelOf(v)).putExtra(EXTRA_PLAY, v).putExtra(EXTRA_AT, atMs));
    }

    private static Intent intent(Context c, Channel ch) {
        Intent i = new Intent(c, ChannelActivity.class).putExtra(EXTRA_CHANNEL, ch);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Provider.init(this);
        Ui.fullScreenBg(this);
        images = new ImageLoader();
        store = new Store(this);
        channel = (Channel) getIntent().getSerializableExtra(EXTRA_CHANNEL);
        if (channel == null) {
            finish();
            return;
        }

        TileScroll scroll = new TileScroll(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.setFocusable(false);
        FrameLayout page = new FrameLayout(this);
        page.setClipChildren(false);
        scroll.addView(page);
        behind = new Ui.FixedPicture(this);
        behind.setScaleType(ImageView.ScaleType.CENTER_CROP);
        behind.setForeground(new LayerDrawable(new Drawable[]{
                new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xBC0E1012, 0xCC0E1012, Ui.BG}),
                Ui.paneBg(this, 0, true, false)})); // the menu's shade goes on over it
        behind.setCropToPadding(true); // cut to its place: the page draws past its views' edges for the highlighted tile
        behind.setVisibility(View.GONE);
        page.addView(behind, new FrameLayout.LayoutParams(-1, Ui.dp(this, BEHIND_DP)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, SIDE_DP - GAP_DP), Ui.dp(this, 32), Ui.dp(this, SIDE_DP - GAP_DP), Ui.dp(this, 32));
        col.setClipChildren(false);
        page.addView(col);

        header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(Ui.dp(this, GAP_DP), 0, Ui.dp(this, GAP_DP), Ui.dp(this, 8));
        col.addView(header);

        TextView title = Ui.text(this, "Past streams", Sp.NAME, Ui.TEXT, true);
        title.setPadding(Ui.dp(this, GAP_DP), Ui.dp(this, 12), 0, Ui.dp(this, 4));
        if (channel.service.pastStreams()) col.addView(title);
        status = Ui.message(this, ""); // what went wrong, or that there are none (the wait is the pill's)
        status.setPadding(Ui.dp(this, GAP_DP), Ui.dp(this, 8), 0, 0);
        status.setVisibility(View.GONE);
        col.addView(status);
        grid = new GridLayout(this);
        grid.setColumnCount(COLUMNS);
        grid.setClipChildren(false);
        col.addView(grid);
        scroll.showsFrom(y -> showFrom(y, grid.getTop(), grid.getChildCount() == 0 ? 0 : grid.getTop() + grid.getChildAt(0).getBottom(), Ui.dp(this, 40)));

        // The menu on the left, as on every other screen: Left from the left edge steps into it (owner, 2026-12-22).
        side = SideBar.secondary(this, this::load);
        setContentView(side.wrap(scroll));
        fillHeader(); // what we know already, while the rest loads
        header.findViewWithTag("primary").requestFocus();
        load();
        if (b == null) playSent();
    }

    /** The past stream the page was opened for ({@link #openPlaying}), once: not again when the page is made anew. */
    private void playSent() {
        Video v = (Video) getIntent().getSerializableExtra(EXTRA_PLAY);
        if (v == null) return;
        long at = getIntent().getLongExtra(EXTRA_AT, 0);
        getIntent().removeExtra(EXTRA_PLAY);
        main.post(() -> {
            if (!isFinishing() && !isDestroyed()) Links.play(this, v, at); // once the page is up: its menu can ask
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        images.retryMissing(); // the top and the tiles stay while another screen is in front
        if (videos == null) return;
        savedChanged(); // positions may have changed while watching: the top is built again only if something it shows did
    }

    @Override
    public void savedChanged() {
        if (videos != null) fillGrid();
        if (!drawn.same(header, headerFrom())) fillHeader();
    }

    /** What of the top can change from outside this page: the same again isn't built again. */
    private List<Object> headerFrom() {
        Channel c = channel;
        Video rec = c.live ? liveVideo(videos) : null;
        Store.Progress p = rec == null ? null : store.get(rec);
        long now = System.currentTimeMillis();
        // The live line ("Live for 2 h 13 min") and whether the start can still be reached change as time goes by.
        String buttons = rec == null ? "" : Replays.canContinue(rec, p, liveSaved, now) + " " + Replays.canPlay(rec, liveSaved, 0, now);
        return java.util.Arrays.asList(c, rec, store.isFollowed(c) + " " + store.isHidden(c) + " " + store.groupsOf(c)
                + " " + (videos != null) + " " + nextStream(c) + " " + Stats.time(Stats.channel(c)) + " " + (p == null ? "" : p.positionMs + " " + p.resumable())
                + " " + (c.live ? Ui.liveLine(c) : "") + " " + buttons);
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        images.shutdown();
        super.onDestroy();
    }

    private void load() {
        Provider p = Provider.of(channel.service);
        if (!p.ready()) {
            say(p.notReadyReason());
            return;
        }
        final Channel known = channel;
        ProgressPill pill = ProgressPill.of(this);
        pill.begin("channel", I18n.t("Loading…"));
        io.execute(() -> {
            Channel c = null;
            List<Video> v = null;
            Exception err = null;
            try {
                try {
                    c = p.channel(known.id);
                } catch (Provider.LiveUnknown e) { // its past streams are there all the same
                    c = e.or(known);
                }
                if (c.liveVideoId.isEmpty()) c.liveVideoId = known.liveVideoId;
                v = p.videos(c);
            } catch (Exception e) {
                err = e;
            }
            Video recording = liveVideo(v);
            Boolean saved = recordingSaved(c, recording);
            final Channel ch = c;
            final List<Video> vs = v;
            final Exception error = err;
            main.post(() -> {
                pill.end("channel");
                if (isFinishing()) return;
                if (ch == null) {
                    String msg = error == null || error.getMessage() == null ? "" : error.getMessage();
                    say(I18n.f("Couldn't load this channel (%s).", msg));
                    return;
                }
                channel = ch;
                store.refreshFollowed(ch);
                store.updateFrom(vs);
                if (vs != null) { // no answer for its past streams: the ones shown stay, and so what their menus redraw from
                    videos = vs;
                    liveSaved = saved;
                }
                fillHeader();
                if (getCurrentFocus() == null) header.findViewWithTag("primary").requestFocus();
                if (vs == null) {
                    String msg = error == null || error.getMessage() == null ? "" : error.getMessage();
                    say(I18n.f("Couldn't load past streams (%s).", msg));
                    return;
                }
                fillGrid();
            });
        });
    }

    /**
     * Whether the site keeps this live stream to watch back; null when there's none or it can't tell (Twitch). Not
     * a yes/no: an unknown answer unboxed to one stopped the page loading (a live Twitch channel stayed "Loading…").
     */
    static Boolean recordingSaved(Channel c, Video recording) {
        if (recording == null) return null;
        return recording.service == Service.KICK ? Boolean.valueOf(c.hasPastStreams) : Replays.saved(recording);
    }

    private void say(String text) {
        status.setText(text);
        status.setVisibility(View.VISIBLE);
    }

    void fillHeader() {
        View curFocus = getCurrentFocus();
        boolean inHeader = Ui.isInside(curFocus, header);
        Object restoreTag = inHeader ? curFocus.getTag() : null;
        FocusHold.take(header); // the highlight on a button waits on the header, not anywhere else
        header.removeAllViews();
        drawn.same(header, headerFrom()); // remembered, for the next change from outside
        Channel c = channel;
        showBehind();
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(top);
        top.addView(Ui.avatarView(this, images, c.name, c.avatar, 96, c.live));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
        TextView nm = Ui.rawText(this, c.name, Sp.TITLE, Ui.TEXT, true);
        nm.setSingleLine(true);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(Ui.serviceNamed(this, c.service, nm, 24, 10));
        // When it's next on has a card of its own; whether it's offline isn't known before the page is loaded.
        String line = c.live ? Ui.liveLine(c)
                : Ui.join(c.followers > 0 ? I18n.f("%s followers", Ui.count(c.followers)) : null, videos != null ? "Offline" : null);
        TextView state = Ui.rawText(this, line, Sp.TEXT, c.live ? Ui.LIVE : Ui.TEXT, c.live);
        state.setPadding(0, Ui.dp(this, 4), 0, 0);
        info.addView(state);
        String desc = c.live ? c.liveTitle : c.bio;
        if (!desc.isEmpty()) {
            TextView d = Ui.rawText(this, desc, Sp.TEXT, Ui.MUTED, false);
            d.setPadding(0, Ui.dp(this, 4), 0, 0);
            d.setMaxLines(2);
            d.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(d);
        }
        top.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        long watched = Stats.channel(c);
        if (watched >= 60_000) top.addView(fact("You've watched", Stats.time(watched)));
        String next = nextStream(c);
        if (!next.isEmpty()) top.addView(fact("Next stream", next), Ui.gap(this));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(0, Ui.dp(this, 16), 0, 0);
        boolean primarySet = false;
        if (c.live) {
            TextView watch = Ui.button(this, "Watch live", Icons.PLAY);
            watch.setTag("primary");
            primarySet = true;
            watch.setOnClickListener(v -> Ui.openLive(this, c)); // the start and your place have buttons of their own here
            actions.addView(watch);
            Video rec = liveVideo(videos);
            if (rec != null) {
                Replays.fillStartedAt(rec);
                Store.Progress p = store.get(rec);
                long now = System.currentTimeMillis();
                boolean canResume = Replays.canContinue(rec, p, liveSaved, now);
                boolean canStart = Replays.canPlay(rec, liveSaved, 0, now);
                if (canResume || canStart) {
                    TextView start = Ui.button(this, canResume ? I18n.f("Resume at %s", Ui.clock(p.positionMs)) : "From the start", canResume ? Icons.HISTORY : Icons.TO_START);
                    start.setTag("start");
                    start.setOnClickListener(v -> {
                        if (canResume && canStart) Ui.openFromStart(this, rec, store);
                        else Ui.startVideo(this, rec, canResume ? p.positionMs : 0);
                    });
                    actions.addView(start, Ui.gap(this));
                }
            }
        }
        TextView follow = Ui.followButton(this, store, c, this::fillHeader);
        follow.setTag(primarySet ? "follow" : "primary");
        actions.addView(follow, c.live ? Ui.gap(this) : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView groups = Ui.button(this, "", Icons.FOLDER);
        groups.setText(groupsLabel(store.groupsOf(c)));
        groups.setEllipsize(TextUtils.TruncateAt.END);
        groups.setMaxWidth(Ui.dp(this, 220));
        groups.setTag("groups");
        groups.setOnClickListener(v -> Ui.groupSheet(this, store, c, this::fillHeader));
        LinearLayout.LayoutParams gives = Ui.gap(this);
        gives.weight = 1; // too many long words for the page: the group's name gives way (the row is as wide as what's in it, so it never grows)
        actions.addView(groups, gives);
        boolean hidden = store.isHidden(c);
        TextView hide = Ui.button(this, hidden ? "Unhide" : "Hide", hidden ? Icons.SHOW : Icons.HIDE);
        hide.setTag("hide");
        hide.setOnClickListener(v -> {
            store.setHidden(c, !store.isHidden(c));
            Ui.notice(this, I18n.f(store.isHidden(c) ? "%s won't appear in lists or pop-ups" : "%s is shown again", c.name));
            fillHeader();
        });
        actions.addView(hide, Ui.gap(this));
        for (int i = 0; i < actions.getChildCount(); i++) ((TextView) actions.getChildAt(i)).setSingleLine(true);
        header.addView(actions, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (inHeader) { // on the same button, or the first when that one's gone
            View target = restoreTag == null ? null : header.findViewWithTag(restoreTag);
            (target != null ? target : header.findViewWithTag("primary")).requestFocus();
            FocusHold.release(header, () -> { });
        } else Sheet.returnTo(this, header, header.findViewWithTag("primary")); // its Groups menu is open over it
    }

    /** What the Groups button says: the group it is in, "+1" for one more, or only "Groups". */
    static String groupsLabel(List<String> in) {
        return in.isEmpty() ? I18n.t("Groups") : in.get(0) + (in.size() > 1 ? " +" + (in.size() - 1) : "");
    }

    /** A small card at the top's right: what it is, and under it how much or when. */
    private LinearLayout fact(String what, String value) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.rounded(0xE61B1F22, Ui.dp(this, 10)));
        card.setPadding(Ui.dp(this, 14), Ui.dp(this, 9), Ui.dp(this, 14), Ui.dp(this, 9));
        card.addView(Ui.text(this, what, Sp.SMALL, Ui.MUTED, false));
        card.addView(Ui.rawText(this, value, Sp.TEXT, Ui.TEXT, true));
        return card;
    }

    /** When it is next on, in words ("Tomorrow 9:00 AM", which is "Today" once it is midnight); "" when nothing is planned. */
    private static String nextStream(Channel c) {
        long at = Planned.nextAfterNow(c);
        return at > 0 ? Ui.plannedAt(at) : "";
    }

    /** The picture behind the top: what is on now, else the newest past stream; none while neither is known. */
    static String behind(Channel c, List<Video> videos) {
        if (c.live && !c.thumbUrl().isEmpty()) return c.thumbUrl();
        if (videos != null) for (Video v : videos) if (v.thumb != null && !v.thumb.isEmpty()) return v.thumb;
        return "";
    }

    private void showBehind() {
        String picture = behind(channel, videos);
        behind.setVisibility(picture.isEmpty() ? View.GONE : View.VISIBLE);
        if (still(picture).equals(still(behindShows))) {
            images.retryMissing(); // one that didn't load has another chance
            return;
        }
        behindShows = picture;
        images.load(picture, behind, Ui.dp(this, 240)); // as large as the tiles': the same one is shared
    }

    /** A picture's address without the time Twitch's have in them: a newer still of the same stream isn't worth the blank while it loads. */
    static String still(String url) {
        return url.replaceFirst("\\?t=\\d+$", "");
    }

    /** What the page shows from for a view at {@code y}: the buttons come on with everything above them, the first past streams with their title. */
    static int showFrom(int y, int gridTop, int firstRowEnd, int titleRoom) {
        return y < gridTop ? 0 : y < firstRowEnd ? gridTop - titleRoom : y;
    }

    private final Press.OnTile tileKeys = new Press.OnTile();

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (Sheet.key(this, e)) return true;
        if (side != null && side.secondaryKey(e)) return true; // none when it closed before it was built
        if (tileKeys.key(this, e)) return true;
        // Down from the buttons at the top always goes to the first past stream.
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN && e.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
            View f = getCurrentFocus();
            if (Ui.isInside(f, header) && grid.getChildCount() > 0) {
                grid.getChildAt(0).requestFocus();
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    private static Video liveVideo(List<Video> videos) {
        if (videos != null) for (Video v : videos) if (v.live) return v;
        return null;
    }

    /** The highlighted past stream by its tile's tag; {@code last} while nothing is highlighted, null when it's on anything else. */
    static String focusedId(boolean focused, Object tag, String last) {
        if (!focused) return last;
        return tag instanceof String && ((String) tag).startsWith("v:") ? ((String) tag).substring(2) : null;
    }

    private int tileWdp() {
        return Ui.gridTileDp(this, COLUMNS, SIDE_DP, GAP_DP);
    }

    private GridLayout.LayoutParams tileParams() {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = Ui.dp(this, tileWdp());
        lp.setMargins(Ui.dp(this, GAP_DP), Ui.dp(this, GAP_DP), Ui.dp(this, GAP_DP), Ui.dp(this, GAP_DP));
        return lp;
    }

    private LinearLayout tile(Video v, Store.Progress p) {
        LinearLayout card = Ui.ownVideoCard(this, tileWdp(), images, v, p);
        card.setTag("v:" + v.id);
        card.setOnClickListener(x -> Ui.openVideo(this, latest(v), store));
        card.setOnLongClickListener(x -> {
            Ui.videoOptions(this, latest(v), store, this::fillGrid);
            return true;
        });
        return card;
    }

    /** The stream as last read: a tile that stays because it shows the same acts on the newest. */
    private Video latest(Video v) {
        for (Video now : videos) if (now.id.equals(v.id)) return now;
        return v;
    }

    /** What the past streams were drawn from: the same again isn't built again. */
    private final RowKeys<View> drawn = new RowKeys<>();

    private void fillGrid() {
        View f = getCurrentFocus();
        focusId = focusedId(f != null, f == null ? null : f.getTag(), focusId);
        List<List<Object>> looks = new java.util.ArrayList<>();
        List<Store.Progress> places = new java.util.ArrayList<>(); // looked up once: compared, then drawn
        for (Video v : videos) {
            Store.Progress p = store.getFor(v);
            places.add(p);
            List<Object> look = new java.util.ArrayList<>();
            MainActivity.drawnFrom(look, v, p, Ui.videoSubtitle(this, v, p));
            looks.add(look);
        }
        List<Integer> changed = drawn.changed(grid, java.util.Collections.emptyList(), looks);
        if (changed != RowKeys.ALL && !videos.isEmpty()) { // the same streams: only the tiles that show something else
            for (int i : changed) FocusHold.swap(grid, i, tile(videos.get(i), places.get(i)), tileParams());
            if (!changed.isEmpty()) Sheet.returnTo(this, grid, grid.getChildAt(0)); // a tile's menu may be open over it
            return;
        }
        FocusHold.take(grid); // the highlight on a tile waits on the grid, then goes to the same one
        grid.removeAllViews();
        if (videos.isEmpty()) {
            FocusHold.release(grid, () -> header.findViewWithTag("primary").requestFocus());
            status.setVisibility(channel.service.pastStreams() ? View.VISIBLE : View.GONE);
            status.setText(I18n.t(channel.hasPastStreams ? "No past streams yet." : "This channel doesn't keep past streams."));
            return;
        }
        status.setVisibility(View.GONE);
        View toFocus = null;
        for (int i = 0; i < videos.size(); i++) {
            Video v = videos.get(i);
            LinearLayout card = tile(v, places.get(i));
            grid.addView(card, tileParams());
            if (v.id.equals(focusId)) toFocus = card;
        }
        if (toFocus != null) toFocus.requestFocus();
        FocusHold.give(grid);
        Sheet.returnTo(this, grid, grid.getChildAt(0)); // a tile's menu may be open over it
    }
}

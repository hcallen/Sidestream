package app.rewind;

import android.app.Activity;
import android.os.Handler;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.util.concurrent.ExecutorService;

/**
 * ◀ on a live stream: move back through what has been streamed so far, then play the stream's
 * recording from that point (Back on it returns to live). ▶ moves forward again; reaching the end
 * goes back to live.
 */
final class LiveScrub {
    private static final long COMMIT_AFTER_MS = 1500;
    /** Recordings run about a minute behind live, so the nearest point offered is this far back. */
    static final long MIN_BEHIND_MS = 90_000;
    private final Activity a;
    private final ImageLoader images;
    private final FrameLayout root;
    private final Store store;
    private final ExecutorService io;
    private final Handler main;
    /** Plays the recording from the chosen point, in the live stream's place. */
    private final java.util.function.ObjLongConsumer<Video> play;
    private final Runnable commit = this::commit;
    private Channel channel;
    private SeekBar bar;
    private long pending = -1; // from the stream's start
    /** How far behind live the stream plays (it was paused): going back starts from there. */
    java.util.function.LongSupplier behind = () -> 0;
    /** The stream's channel bar, which keeps clear of chat: this bar takes the same place. */
    StreamBar channelBar;
    /** Shows that bar again, with its time started over. */
    Runnable showBar;
    /** It was up when this one took its place. */
    private boolean barWasUp;
    /** The stream was closed: an answer still on its way is for nobody. */
    private boolean released;
    /**
     * The stream's bars along the bottom ({@link StreamHealth#bottomBars}): the rewind bar is one of them while it's up,
     * so it's lifted over multi-view's key bar, kept on the picture and sized with the rest when the window changes.
     */
    java.util.List<android.view.View> bars;

    /** "Going back to …" while the recording is found and opened. */
    private final java.util.function.Supplier<ProgressPill> pill;
    /** It was said, and its end isn't yet. */
    private boolean goingBack;

    LiveScrub(Activity a, ImageLoader images, FrameLayout root, Store store, ExecutorService io, Handler main, java.util.function.ObjLongConsumer<Video> play,
              java.util.function.Supplier<ProgressPill> pill) {
        this.a = a;
        this.images = images;
        this.root = root;
        this.store = store;
        this.io = io;
        this.main = main;
        this.play = play;
        this.pill = pill;
    }

    /** The start is the one YouTube's page gave: the player's own place, once it plays, is what seeking lines up with. */
    boolean startFromPage;

    /** Whether the stream is still opening (null: its player knows when it started before that). */
    java.util.function.BooleanSupplier opening;

    boolean active() {
        return pending >= 0;
    }

    /** Handles keys while scrubbing, and ◀ / Rewind to start; false for everything else. */
    boolean key(KeyEvent e, Channel c) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean back = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_MEDIA_REWIND;
        boolean fwd = k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
        if (!active()) {
            if (!back || !down || !Replays.canRewind(c)) return false;
            if (Replays.fillStartedAt(c)) startFromPage = true;
            if (c.liveStartedAt <= 0) {
                if (opening != null && opening.getAsBoolean()) return true; // it is known once the stream plays
                Ui.notice(a, I18n.t("This stream's start time isn't known, so it can't be rewound."));
                return true;
            }
            start(c);
        }
        if (back || fwd) {
            if (down) step(back ? -1 : 1, e.getRepeatCount());
            return true;
        }
        if (k == KeyEvent.KEYCODE_BACK) {
            if (down) {
                cancel();
                barAgain();
                Ui.liveAgain(a);
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) {
            if (!down) commit();
            return true;
        }
        if (k == KeyEvent.KEYCODE_MENU && down) { // the options open, and going back is called off: its timer would change the stream under them
            cancel();
            barAgain();
            return false;
        }
        return doesNothing(k);
    }

    /** Keys with nothing to do while a place is chosen: a pause would be of the live stream, which is about to go. */
    static boolean doesNothing(int k) {
        return k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE;
    }

    /** The furthest back the stream's recording reaches. */
    private long earliest() {
        long window = Replays.windowMs(channel.service);
        return window > 0 ? Math.max(0, liveEdge() - window + 60_000) : 0;
    }

    private long liveEdge() {
        return StreamView.liveEdge(channel.liveStartedAt, System.currentTimeMillis(), 0);
    }

    private void start(Channel c) {
        channel = c;
        Video v = new Video();
        v.service = c.service;
        v.title = c.liveTitle.isEmpty() ? c.name : c.liveTitle;
        v.channelName = c.name;
        v.avatar = c.avatar;
        v.startedAt = c.liveStartedAt;
        v.live = true;
        bar = new SeekBar(a, images, v, "BACK  return to live");
        bar.setPreviews(Previews.ofLive(c));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        bar.facts = channelBar.facts; // the size of the bar it takes the place of, and what is set there
        bar.size(channelBar.scale());
        bar.moved = channelBar.moved;
        ChatLayout.sameRoom(bar, lp, channelBar);
        root.addView(bar, lp);
        if (bars != null) bars.add(bar);
        barWasUp |= channelBar.getVisibility() == android.view.View.VISIBLE; // or still from the time before, whose recording is being looked up
        channelBar.setVisibility(android.view.View.GONE); // not under this one, its clock and title still going
        pending = liveEdge() - Math.max(MIN_BEHIND_MS, behind.getAsLong()) + 10_000; // the first step lands there
    }

    private void step(int dir, int repeat) {
        long step = StreamView.seekStep(repeat, 10_000);
        long edge = liveEdge();
        pending = Math.max(earliest(), Math.min(edge - MIN_BEHIND_MS + 1, pending + dir * step));
        if (dir > 0 && pending > edge - MIN_BEHIND_MS) {
            cancel();
            barAgain();
            Ui.liveAgain(a);
            return;
        }
        bar.update(edge, pending, edge, "◀◀ " + I18n.f("%s behind live", Ui.clock(edge - pending)), true, Ui.clock(edge));
        main.removeCallbacks(commit);
        main.postDelayed(commit, COMMIT_AFTER_MS);
    }

    private void cancel() {
        main.removeCallbacks(commit);
        if (bar != null) {
            root.removeView(bar);
            if (bars != null) bars.remove(bar);
            bar.tellMoved(); // gone, not hidden
        }
        bar = null;
        pending = -1;
    }

    /** Still live after all: the bar that was up comes back (a paused stream keeps its bar). */
    private void barAgain() {
        if (barWasUp) showBar.run();
        barWasUp = false;
    }

    /** Plays the stream's recording from the chosen point, over the live player. */
    private void commit() {
        if (!active()) return;
        final long at = pending;
        final Channel ch = channel;
        cancel();
        goingBack = true;
        pill.get().begin("scrub", I18n.f("Going back to %s…", Ui.clock(at)));
        io.execute(() -> {
            final Video v = Replays.recording(ch, at);
            main.post(() -> {
                endGoingBack();
                if (released || a.isFinishing()) return;
                if (v == null) {
                    if (!active()) barAgain(); // going back again already: that bar has its place
                    Ui.notice(a, I18n.t(Replays.NOT_AVAILABLE));
                } else play.accept(v, at); // in the place of the stream that went back, wherever the highlight is now
            });
        });
    }

    void release() {
        released = true;
        cancel();
        endGoingBack(); // closed mid-check: its answer never comes
    }

    private void endGoingBack() {
        if (goingBack) pill.get().end("scrub");
        goingBack = false;
    }
}

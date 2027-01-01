package app.rewind;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A Kick or Rumble stream, live or past, in the app's own player (ExoPlayer). A Rumble stream still in
 * progress plays from its recording window, so it can be watched from the start, saved, and followed
 * right up to live; a Kick recording still in progress plays as a snapshot of the stream so far.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class NativeStream extends StreamView {
    /** Buffer kept by a stream beside others (or on a TV low on memory): both the least and the most. */
    static final int MULTI_BUFFER_MS = 15_000;
    /** How many streams are on the screen (read on the player's own thread as it loads). */
    private volatile int streams = 1;

    /** The status the stream's server refused it with (404: not there); 0 when that isn't why it stopped. */
    static int refusedWith(Throwable error) {
        Throwable why = error.getCause();
        return why instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
                ? ((androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) why).responseCode : 0;
    }

    /** The small buffer: beside other streams, or on a TV low on memory. */
    static boolean smallBuffer(int streams, boolean lowMemory) {
        return streams > 1 || lowMemory;
    }

    /** Whether this stream has the small buffer now. Asked on the player's thread, as it loads. */
    private boolean loadsLittle() {
        return smallBuffer(streams, MemoryWatch.adjusting());
    }

    /** Whether the player may load more: with the small buffer, not past {@link #MULTI_BUFFER_MS} ahead. */
    static boolean keepsLoading(boolean small, long bufferedUs, boolean wouldLoad) {
        return wouldLoad && !(small && bufferedUs >= MULTI_BUFFER_MS * 1000L);
    }

    /**
     * Media3's usual buffer (50 s) on its own, the small one ({@link #MULTI_BUFFER_MS}) while {@code small} says so.
     * Kept topped up rather than drained to a few seconds first: a slow server then can't stall it. Going small
     * doesn't throw away what's loaded: it plays down to the new size. It starts playing as Media3's does (1 s, 2 s
     * after running out), whichever the size.
     */
    static final class PaneLoadControl extends androidx.media3.exoplayer.DefaultLoadControl {
        private final java.util.function.BooleanSupplier small;

        PaneLoadControl(java.util.function.BooleanSupplier small) {
            this.small = small;
        }

        @Override
        public boolean shouldContinueLoading(Parameters p) {
            return keepsLoading(small.getAsBoolean(), p.bufferedDurationUs, super.shouldContinueLoading(p));
        }
    }


    private Channel channel; // live mode
    private Video video;     // video mode
    private long startMs;
    private TextView startText;

    /** The loading spinner's size, the same in both players. */
    static final int SPINNER_DP = 56;

    /** What a stream says while it starts, in both players. */
    static String startLabel(boolean atLive, long startMs) {
        return atLive ? "Joining where the stream is now…" : startMs > 0 ? I18n.f("Resuming at %s…", Ui.clock(startMs)) : "Loading…";
    }

    private ExoPlayer player;
    private FrameLayout outer;
    private FrameLayout root;
    private SurfaceView surface;
    private ProgressBar spinner;
    private TextView message;
    /** Highest picture height for this stream; 0 = best available. */
    private int quality;
    private LiveScrub scrub;
    /** Watch time for Settings → Stats. */
    private final Stats.Ticker stats = new Stats.Ticker(host.session(), new Stats.Source() {
        @Override
        public Stats.Item item() {
            return Stats.Item.of(video, channel, host.count());
        }

        @Override
        public boolean playing() {
            return player != null && player.isPlaying() && host.isActive(NativeStream.this);
        }

        @Override
        public long dataWeight() {
            return 0; // counts its own downloads
        }

        @Override
        public long takeBytes() {
            return downloaded.getAndSet(0);
        }
    });
    /** Bytes the player downloaded since the stats ticker last asked. */
    private final java.util.concurrent.atomic.AtomicLong downloaded = new java.util.concurrent.atomic.AtomicLong();
    private SeekBar seekBar;
    private LiveChat liveChat;
    /** Kick past streams: synchronized chat replay. */
    private ChatPanel chat;
    private final StreamHealth health;
    private ChatStats chatStats;
    /** Past streams: the hype map, clips and their lists. */
    private SeekMaps maps;
    /** The player's renderers, with Even volume in the audio path. */
    private EvenVolume.Renderers evenVolume;
    private ChatSource chatSrc;

    private VideoSize lastSize;
    private float speed = 1f;
    private boolean catchUp;
    /** Kick: a recording that is still live plays as a snapshot of the stream so far, refreshed when it runs out. */
    private boolean snapshot;
    private long snapshotDur;
    static final class Recovery {
        private int attempts, stableSeconds;

        boolean retry() {
            stableSeconds = 0;
            if (attempts >= 3) return false;
            attempts++;
            return true;
        }

        void second(boolean playing) {
            if (!playing) stableSeconds = 0;
            else if (++stableSeconds == 30) reset();
        }

        void reset() {
            stableSeconds = attempts = 0;
        }
    }

    private final Recovery recovery = new Recovery();

    private boolean startApplied;
    /** The start position was moved to where a picture starts (or, for a growing stream, applied) once the playlist was in. */
    private boolean startOnPicture;
    /** After a reload that carries on (a retry, a newer Kick snapshot): start exactly where it was. */
    private boolean exactStart;
    private boolean started;
    private long pendingSeekMs = -1;
    private final Runnable retryLoad = () -> {
        if (!started || isFinishing() || isDestroyed()) return;
        if (video == null) loadLive();
        else {
            startMs = resumeMs();
            startApplied = false;
            exactStart = true; // carry on where it was
            playVideo();
        }
    };

    @Override
    void overlayTimedOut() {
        if (liveBar != null && !livePaused) liveBar.setVisibility(View.GONE);
        if (seekBar != null && player != null && player.getPlayWhenReady() && pendingSeekMs < 0) seekBar.setVisibility(View.GONE);
    }

    /** With no start time for the stream, its place is where the player says it is. */
    @Override
    long[] playerLiveSpot(boolean startKnown) {
        if (startKnown) return null;
        long p = player == null ? 0 : Math.max(0, player.getCurrentPosition());
        long d = player == null ? 0 : Math.max(0, player.getDuration());
        return new long[]{p, Math.max(p, d)};
    }

    /** A stream that couldn't be loaded says so: OK tries again. */
    @Override
    boolean retryOnOk() {
        if (!okRetries(message.getVisibility() == View.VISIBLE, saysOffline, liveBar.buttonsUp())) return false;
        recovery.reset();
        tryStalledAgain();
        loadLive();
        return true;
    }

    /** The message says the channel is offline: nothing failed, and its bar has buttons. */
    private boolean saysOffline;

    /** Whether OK tries again: under any message, but an offline channel's bar has buttons, and while they are up OK presses those. (Live, only without an address to play: there are none.) */
    static boolean okRetries(boolean message, boolean saysOffline, boolean buttonsUp) {
        return message && !(saysOffline && buttonsUp);
    }

    /** Kick: the bar was put all the way forward in a recording of a stream still going; Kick is being asked whether it still is. */
    private boolean goingLive;

    private final Runnable applySeek = () -> {
        if (pendingSeekMs < 0) return;
        if (seekGoesLive(pendingSeekMs, seekMax(), snapshot && video.live)) {
            pendingSeekMs = -1;
            goingLive = true;
            updateSeekBar();
            caughtUpOrEnded();
            return;
        }
        seekStream(pendingSeekMs, pendingSeekMs > streamPos());
        pendingSeekMs = -1;
        updateSeekBar();
        scheduleHide();
    };
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!started || player == null) return;
            main.postDelayed(this, 1000);
            recovery.second(player.isPlaying());
            if (player.isPlaying()) noteProgress(player.getCurrentPosition());
            else if (!expectPlaying()) resetProgress();
            if (started && health.shown()) updateHealth();
            if (dropsDue()) {
                androidx.media3.exoplayer.DecoderCounters dc = player.getVideoDecoderCounters();
                if (dc != null) dc.ensureUpdated();
                androidx.media3.common.Format vf = player.getVideoFormat();
                noteDrops(dc == null ? -1 : dc.droppedBufferCount, player.isPlaying() && speed == 1f, vf == null ? 0 : vf.height);
            }
            if (video == null) {
                if (liveRec != null && livePlayStartMs > 0 && SystemClock.uptimeMillis() - lastSave > SAVE_EVERY_MS) saveLive();
                return;
            }
            if (startApplied && autosaveDue(streamPos())) save();
            if (chat != null && startApplied && (chat.getVisibility() == View.VISIBLE || (chatWanted(false) && chatHere()) || statsCount())) chat.update(video.startedAt + streamPos());
            if (catchUp && video.live && reachedLive()) {
                catchUp = false;
                setSpeed(1f);
                Ui.notice(a, I18n.t("Caught up with live"));
            }
            if (seekBar.getVisibility() == View.VISIBLE) updateSeekBar();
        }
    };

    NativeStream(Activity a, Host host, FrameLayout box, Store store, Channel c, Video v, long startMs, boolean atLive) {
        super(a, host, box, store);
        images = new ImageLoader();
        channel = v == null ? c : null;
        video = v;
        this.startMs = startMs;

        outer = new FrameLayout(a);
        root = new FrameLayout(a); // no black of their own: the window's shows around the picture (MultiView.onCreate)
        root.addOnLayoutChangeListener((vw, l, t, r, bot, ol, ot, or, ob) -> {
            if (lastSize != null && (r - l != or - ol || bot - t != ob - ot)) fitVideo(lastSize);
        });
        outer.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        surface = new SurfaceView(a);
        root.addView(surface, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        spinner = Ui.spinner(a);
        root.addView(spinner, new FrameLayout.LayoutParams(Ui.dp(a, SPINNER_DP), Ui.dp(a, SPINNER_DP), Gravity.CENTER));
        // Under the spinner until the picture first shows: the same words the web player's loading cover uses.
        startText = Ui.text(a, startLabel(atLive, startMs), Sp.NAME, Ui.TEXT, false);
        startText.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams stl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        stl.topMargin = Ui.dp(a, SPINNER_DP / 2 + 14 + 12); // half the spinner, the web cover's gap, half a line
        root.addView(startText, stl);
        message = Ui.text(a, "", Sp.NAME, Ui.TEXT, false);
        message.setGravity(Gravity.CENTER);
        // Over a picture that froze (a stream that stopped), not only over black: the paused sign's backing keeps it readable.
        message.setBackground(Ui.rounded(PausedSign.BACKING, Ui.dp(a, 12)));
        message.setPadding(Ui.dp(a, 20), Ui.dp(a, 12), Ui.dp(a, 20), Ui.dp(a, 12));
        message.setVisibility(View.GONE);
        root.addView(message, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        addPausedSign(root, () -> surface, spinner, startText);

        FrameLayout.LayoutParams bottom = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        if (video == null) {
            liveChat = newLiveChat(this::syncLiveBarMargin);
            liveChat.attach(outer, root);
            liveBar = newBar(new LiveBar(a, images, store, channel.service, this::leads, () -> host.addStream(this), this::showOverlay));
            scrub = new LiveScrub(a, images, root, store, io, main, this::playInPlace, this::ownPill);
            scrub.behind = this::behindFromPause;
            scrub.channelBar = liveBar;
            scrub.showBar = this::showOverlay;
            liveBar.show(channel);
            liveBar.setVisibility(View.GONE);
            root.addView(liveBar, bottom);
        } else {
            seekBar = newBar(new SeekBar(a, images, video, barHint(several())));
            seekBar.setBookmarks(store.bookmarks(video));
            seekBar.setVisibility(View.GONE);
            root.addView(seekBar, bottom);
            // Synchronized chat replay (Kick), with the channel's emotes.
            replayChat(video, p -> {
                chat = p;
                chatSrc = p.source();
                outer.addView(p, new FrameLayout.LayoutParams(Ui.dp(a, CHAT_W), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
            }, this::relayout);
            maps = new SeekMaps(a, store, video, chatSrc, new SeekMaps.Player() {
                @Override
                public long pos() {
                    return streamPos();
                }

                @Override
                public void jump(long ms) {
                    seekStream(ms);
                    player.play();
                    updateSeekBar();
                }

                @Override
                public SeekBar bar() {
                    return seekBar;
                }

                @Override
                public Runnable back(String rowStart) {
                    return backTo(false, rowStart);
                }
            });
            maps.start();
        }
        health = new StreamHealth(root, store);
        health.moved = this::barMoved;
        if (liveBar != null) health.bottomBars.add(liveBar);
        if (seekBar != null) health.bottomBars.add(seekBar);
        if (scrub != null) scrub.bars = health.bottomBars;
        health.who = this::whoLabel;
        health.chatShown = () -> (liveChat != null && liveChat.visible()) || (chat != null && chat.getVisibility() == View.VISIBLE);
        chatStats = new ChatStats(a, store, io, health, this::factsChanged);
        chatStats.onSwitched = this::relayout;
        if (liveChat != null) liveChat.stats = chatStats;
        if (chat != null && video != null) {
            chat.stats = chatStats;
            chatStats.reset(video.service, true);
            chatStats.active(true);
            chatStats.past(video, chatSrc);
        }

        dimOverlay = Ui.dimOverlay(a, video != null ? video.title : channel.name);
        outer.addView(dimOverlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        box.addView(outer, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        store.evenVolume(); // read now: the audio thread only reads EvenVolume.on
        evenVolume = new EvenVolume.Renderers(a);
        // Hardware decoders first; when they're all taken (other streams, other apps) or one fails to start, the next
        // on the list is tried, down to the software ones, instead of the stream failing.
        evenVolume.setMediaCodecSelector((mime, secure, tunneling) -> {
            List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> all =
                    androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling);
            return decodersInOrder(mime, all);
        });
        evenVolume.setEnableDecoderFallback(true);
        ExoPlayer.Builder pb = new ExoPlayer.Builder(a, evenVolume)
                .setTrackSelector(new androidx.media3.exoplayer.trackselection.DefaultTrackSelector(a, new PaneSelection(limit, this::loadsLittle)));
        // Data used: the player counts what it downloads as it arrives (the stats ticker collects it).
        androidx.media3.datasource.DefaultHttpDataSource.Factory http = new androidx.media3.datasource.DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true);
        // Odysee's video servers answer only requests from its own pages.
        if ((video != null ? video.service : channel.service) == Service.ODYSEE)
            http.setDefaultRequestProperties(java.util.Collections.singletonMap("Referer", OdyseeProvider.REFERER));
        pb.setMediaSourceFactory(new androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                new androidx.media3.datasource.DefaultDataSource.Factory(a, http).setTransferListener(new androidx.media3.datasource.TransferListener() {
                    @Override
                    public void onTransferInitializing(androidx.media3.datasource.DataSource s, androidx.media3.datasource.DataSpec d, boolean net) {
                    }

                    @Override
                    public void onTransferStart(androidx.media3.datasource.DataSource s, androidx.media3.datasource.DataSpec d, boolean net) {
                    }

                    @Override
                    public void onBytesTransferred(androidx.media3.datasource.DataSource s, androidx.media3.datasource.DataSpec d, boolean net, int n) {
                        if (net) downloaded.addAndGet(n);
                    }

                    @Override
                    public void onTransferEnd(androidx.media3.datasource.DataSource s, androidx.media3.datasource.DataSpec d, boolean net) {
                    }
                })));
        // Smaller buffers while it's beside other streams: several players share a TV with little memory. Asked as it
        // loads, so a stream others join (or that's left on its own) changes its buffer without a new player.
        streams = host.count();
        // Said where it applies: beside other streams the buffer is small anyway. Not in the crash reports' short list.
        if (host.count() == 1 && store.shortOfMemory())
            Crashes.note(null, "Loading: In low memory mode · Service: " + (video != null ? video.service : channel.service).label + " · At most: " + MULTI_BUFFER_MS / 1000 + " s ahead");
        pb.setLoadControl(new PaneLoadControl(this::loadsLittle));
        pb.setBandwidthMeter(LineSpeed.meter(a));
        player = pb.build();
        applyQuality();
        player.setVolume(muted ? 0f : 1f);
        soundAskedAt = 0; // a stream starting isn't a pane being chosen
        decode();
        player.addAnalyticsListener(soundTimer);
        player.setVideoSurfaceView(surface);
        player.setPlayWhenReady(true);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                spinner.setVisibility(state == Player.STATE_BUFFERING && !jumping ? View.VISIBLE : View.GONE);
                if (state == Player.STATE_BUFFERING && player.getCurrentPosition() > 0) Crashes.log("Buffering: Waiting for data");
                if (state == Player.STATE_READY || state == Player.STATE_ENDED || state == Player.STATE_IDLE) jumpLanded();
                if (state == Player.STATE_READY) {
                    everPlayed = true;
                    // Opened without its length (from a link): the seek bar's maps were waiting for it (only the first time counts).
                    if (maps != null) maps.duration(streamDur());
                    startText.setVisibility(View.GONE); // playing: it's not needed again (later waits show the spinner or the pill)
                    player.setVolume(muted ? 0f : 1f);
                    message.setVisibility(View.GONE);
                    if (video == null && livePlayStartMs == 0) {
                        livePlayStartMs = SystemClock.uptimeMillis();
                    }
                    if (video != null && !startApplied) {
                        startApplied = true;
                        long d = player.getDuration();
                        // It was live when it was saved and has ended since: not past its end.
                        long at = NativeStream.this.startMs; // where it was, when this is another try after an error
                        if (startAfterLoad && !startOnPicture) seekStream(video.live || d == C.TIME_UNSET ? at : Math.min(at, Math.max(0, windowOffset() + d - 10_000)));
                        if (snapshot && d != C.TIME_UNSET && at > d - 10_000) player.seekTo(onPicture(Math.max(0, d - 10_000), false));
                        if (!growing() && speed != 1f) setSpeed(speed);
                        showOverlay();
                        if (!player.getPlayWhenReady()) main.removeCallbacks(hideOverlay); // paused while it loaded: the bar stays, as for any pause
                    }
                }
                if (state == Player.STATE_ENDED) {
                    if (video == null) {
                        showMessage(I18n.t("The stream has ended."));
                        liveEnded();
                    }
                    else if (snapshot && video.live) {
                        if (!refreshSnapshot()) caughtUpOrEnded();
                    } else finished();
                }
            }

            @Override
            public void onEvents(Player p, Player.Events events) {
                syncPaused();
            }

            @Override
            public void onTimelineChanged(Timeline timeline, int reason) {
                if (video != null && !startOnPicture && !timeline.isEmpty() && player.getCurrentManifest() != null) {
                    Timeline.Window w0 = timeline.getWindow(player.getCurrentMediaItemIndex(), new Timeline.Window());
                    if (!w0.isPlaceholder) {
                        startOnPicture = true;
                        if (startAfterLoad) { // a growing stream: go there now, not once its live end has loaded
                            long d = w0.getDurationMs(), at = NativeStream.this.startMs;
                            seekStream(video.live || d == C.TIME_UNSET ? at : Math.min(at, Math.max(0, windowOffset() + d - 10_000)));
                        } else if (!exactStart && player.getCurrentPosition() > 0) {
                            long at = player.getCurrentPosition(), to = onPicture(at, false);
                            if (to < at) player.seekTo(to);
                        }
                        exactStart = false;
                    }
                }
                // Rumble closes the playlist when a stream ends: from then on it's a past stream, with no live to jump to.
                if (video == null || !growing() || timeline.isEmpty()) return;
                Timeline.Window w = timeline.getWindow(player.getCurrentMediaItemIndex(), new Timeline.Window());
                if (w.isPlaceholder || w.isDynamic) return;
                video.live = false;
                if (catchUp) {
                    catchUp = false;
                    setSpeed(1f);
                }
                updateSeekBar();
            }

            @Override
            public void onIsPlayingChanged(boolean playing) {
                stats.changed();
                if (seekBar == null) return;
                if (!playing) {
                    boolean wasUp = seekBar.getVisibility() == View.VISIBLE;
                    raise(seekBar);
                    // up by itself while the stream loads on: not to be read, so a long title stays put
                    if (!wasUp && player != null && player.getPlayWhenReady()) seekBar.roll.sit();
                    main.removeCallbacks(hideOverlay);
                    updateSeekBar();
                } else scheduleHide();
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                if (livePaused) return; // playing again takes care of it
                // Odysee makes HLS only for some videos; the others are a plain MP4 at the same address.
                if (video != null && video.service == Service.ODYSEE && video.playUrl.endsWith("/master.m3u8")
                        && refusedWith(error) == 404) {
                    video.playUrl = video.playUrl.substring(0, video.playUrl.length() - "/master.m3u8".length()) + ".mp4";
                    main.removeCallbacks(retryLoad);
                    main.post(retryLoad);
                    return;
                }
                // Live playlists sometimes fall behind; reload a few times before giving up.
                if (recovery.retry()) {
                    main.removeCallbacks(retryLoad);
                    main.postDelayed(retryLoad, 1500);
                } else {
                    Crashes.stopped(error.getErrorCodeName(), refusedWith(error), now());
                    showMessage(I18n.f("Playback stopped: %s", error.getErrorCodeName()) + tryAgain());
                    if (video == null && channel != null) askIfEnded(channel, liveLoads, 0);
                }
            }

            @Override
            public void onVideoSizeChanged(VideoSize size) {
                lastSize = size;
                pictureChanged();
                fitVideo(size);
            }
        });
        if (video != null) snapshot = video.live && video.service == Service.KICK;
        relayout();
    }

    @Override
    Channel channel() {
        return channel;
    }

    @Override
    Video video() {
        return video;
    }

    @Override
    void begin() {
        started = true;
        stats.start();
        if (video == null) {
            store.recordWatched(channel);
            loadLive();
        } else {
            store.recordWatched(Ui.channelOf(video));
            playVideo();
        }
        main.postDelayed(tick, 1000);
    }

    @Override
    void setMuted(boolean m) {
        stats.changed();
        muted = m;
        if (player == null) return;
        decode();
        player.setVolume(m ? 0f : 1f);
    }

    /**
     * Streams beside others that aren't heard leave their sound undecoded. Muted, each still kept an
     * audio decoder and a silent track in the TV's mixer busy, which with four streams slowed the whole TV.
     * One stream on its own keeps its sound ready, even muted.
     */
    static boolean decodesAudio(boolean muted, boolean several) {
        return !muted || !several;
    }

    /**
     * The same parameters, decoding what's needed: nothing while Sidestream is in the background ({@code away}: its
     * decoders are let go, for other apps), else the picture, and the sound as {@link #decodesAudio} says. The very
     * same object when nothing changes.
     */
    static androidx.media3.common.TrackSelectionParameters decoding(androidx.media3.common.TrackSelectionParameters p,
                                                                   boolean away, boolean muted, boolean several) {
        boolean audio = !away && decodesAudio(muted, several), video = !away;
        if (p.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO) != audio && p.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO) != video) return p;
        return p.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !audio).setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !video).build();
    }

    /** Sidestream is in the background: nothing is decoded until the screen comes back ({@link #freeDecoders}). */
    private boolean away;

    private void decode() {
        androidx.media3.common.TrackSelectionParameters now = player.getTrackSelectionParameters(), next = decoding(now, away, muted, several());
        if (next == now) return;
        boolean soundOn = now.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO) && !next.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO),
                screenBack = now.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO) && !next.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO);
        soundAskedAt = soundOn && !screenBack ? SystemClock.elapsedRealtime() : 0; // timed when a muted stream is chosen, not on coming back
        player.setTrackSelectionParameters(next);
    }

    /** When a muted stream's sound was switched on, until it plays; 0 otherwise. */
    private long soundAskedAt;

    /** Picture decoders hardware first, each group in the system's own order; sound keeps the system's (and Media3's) order. */
    static List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> decodersInOrder(String mime, List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> all) {
        if (!MimeTypes.isVideo(mime)) return all;
        List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> out = new ArrayList<>(all.size());
        for (androidx.media3.exoplayer.mediacodec.MediaCodecInfo i : all) if (i.hardwareAccelerated) out.add(i);
        for (androidx.media3.exoplayer.mediacodec.MediaCodecInfo i : all) if (!i.hardwareAccelerated) out.add(i);
        return out;
    }

    /** For checking: how long a stream chosen in multi-view takes to be heard, the picture size it plays at and its decoder. */
    private final androidx.media3.exoplayer.analytics.AnalyticsListener soundTimer = new androidx.media3.exoplayer.analytics.AnalyticsListener() {
        @Override
        public void onVideoInputFormatChanged(androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime t, androidx.media3.common.Format f,
                                              androidx.media3.exoplayer.DecoderReuseEvaluation reuse) {
            Crashes.log("Video: " + f.width + "x" + f.height + " · Limit: " + limit.height + "p");
            // Another quality means the measure moved, and the app may be closed without a word.
            if (everPlayed) LineSpeed.keep(a, LineSpeed.meter(a).getBitrateEstimate());
        }

        @Override
        public void onVideoDecoderInitialized(androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime t, String name, long at, long tookMs) {
            Crashes.log("Video decoder: " + name);
        }

        @Override
        public void onAudioPositionAdvancing(androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime t, long playoutStartSystemTimeMs) {
            if (soundAskedAt == 0) return;
            Crashes.log("Sound: After " + (SystemClock.elapsedRealtime() - soundAskedAt) + " ms");
            soundAskedAt = 0;
        }
    };

    @Override
    StreamHealth health() {
        return health;
    }

    @Override
    SeekBar seekBar() {
        return seekBar;
    }

    @Override
    float barSpeed() {
        return speed;
    }

    @Override
    int pictureHeight() {
        return lastSize == null ? 0 : Math.min(lastSize.width, lastSize.height); // a tall (phone) picture goes by its narrow side
    }

    @Override
    void relayout() {
        routeChat();
        if (liveChat != null && channel != null && started) liveChat.show(channel, chatHere());
        if (chat != null) {
            boolean on = chatWanted(false) && chatHere() && chat.available() && !chat.merged();
            chat.setVisibility(on ? View.VISIBLE : View.GONE);
            boolean over = ChatLayout.overVideo(store);
            chat.setClear(ChatLayout.seeThrough(store));
            ChatLayout.place(chat, root, on, over, store); // what chat beside the video pushes aside
            ChatLayout.keepBarClear(seekBar, box, store, on && over); // beside the video, the bar moves with it
            signClearOfChat(on && over);
        }
        if (lastSize != null) root.post(() -> fitVideo(lastSize));
    }

    /** Chat over the video: the channel bar stays clear of it. (Beside the video, the bar moves with the video.) */
    private void syncLiveBarMargin() {
        boolean over = liveChat != null && liveChat.visible() && ChatLayout.overVideo(store);
        ChatLayout.keepBarClear(liveBar, box, store, over);
        signClearOfChat(over);
    }

    /** It has had a picture at least once (before that, a slow start is still its first load). */
    private boolean everPlayed;

    @Override
    boolean expectPlaying() {
        if (!started || player == null) return false;
        return stallCounts(everPlayed, player.getPlayWhenReady(), player.getPlaybackState() == Player.STATE_ENDED, message.getVisibility() == View.VISIBLE)
                && (video != null || (channel != null && channel.live));
    }

    @Override
    boolean playingNow() {
        return player != null && player.isPlaying();
    }

    @Override
    void recover() {
        if (!started) return;
        if (!recovery.retry()) {
            stopped();
            return;
        }
        main.removeCallbacks(retryLoad);
        retryLoad.run();
    }

    /** It keeps stalling: say so (hidden again if it starts moving by itself). */
    @Override
    void stopped() {
        if (!started) return;
        showMessage(stoppedSays(null));
        if (video == null && channel != null) askIfEnded(channel, liveLoads, 0);
    }

    @Override
    boolean usesArrow(int keyCode) {
        if (video == null) return (liveBar != null && liveBar.usesArrow(keyCode))
                || (scrub != null && scrub.active() && sideways(keyCode));
        boolean barUp = pendingSeekMs >= 0 || seekBar.getVisibility() == View.VISIBLE;
        return barUp && sideways(keyCode);
    }

    @Override
    boolean choosing() {
        return pendingSeekMs >= 0 || scrub != null && scrub.active();
    }

    @Override
    void hideOverlays() {
        main.removeCallbacks(hideOverlay);
        if (liveBar != null) liveBar.setVisibility(View.GONE);
        if (seekBar != null && pendingSeekMs < 0) seekBar.setVisibility(View.GONE);
    }

    // ---------------- live ----------------

    private void loadLive() {
        loadLive(++liveLoads, 0);
    }

    /** Counts live loads: a newer one (OK pressed again) ends the older one's retries. */
    private int liveLoads;
    private Runnable liveRetry;

    private void loadLive(int load, int attempt) {
        if (liveRetry != null) main.removeCallbacks(liveRetry);
        spinner.setVisibility(View.VISIBLE);
        message.setVisibility(View.GONE);
        if (attempt == 0) { // a retry while it loads keeps a pause pressed meanwhile
            livePaused = false;
        }
        liveLagMs = 0;
        syncPaused();
        final Channel c0 = channel;
        io.execute(() -> {
            Channel c = null;
            Exception err = null;
            try {
                c = load == 1 && attempt == 0 ? Replays.channelForStart(c0) : Provider.of(c0.service).playbackChannel(c0); // the same stream again, not another one the channel has on
            } catch (Exception e) {
                err = e;
                Crashes.warn("Live stream: " + c0.service.label + " didn't answer", e);
                // The service didn't answer, but the list it came from already gave the stream's address: play that.
                if (c0.live && !c0.playUrl.isEmpty()) c = c0;
            }
            final Channel ch = c;
            final Exception error = err;
            main.post(() -> {
                if (isFinishing() || load != liveLoads) return;
                if (ch == null) {
                    // Asked again before saying so: with several streams starting at once, a busy TV or service can
                    // be slow to answer one of them, which loads fine a moment later. The wait is here, on the main
                    // thread's clock, so the stream's own thread (chat, Chat stats) isn't held up.
                    long wait = loadRetryDelay(attempt);
                    if (wait >= 0) {
                        liveRetry = () -> {
                            if (!isFinishing() && load == liveLoads) loadLive(load, attempt + 1);
                        };
                        main.postDelayed(liveRetry, wait);
                        return;
                    }
                    String why = error == null || error.getMessage() == null ? "" : error.getMessage().trim();
                    showMessage((why.isEmpty() ? I18n.t("Couldn't load the stream.") : I18n.f("Couldn't load the stream (%s).", why)) + tryAgain());
                    return;
                }
                channel = ch;
                store.recordWatched(ch);
                reportNow();
                liveBar.show(ch);
                if (liveChat != null) liveChat.show(ch, chatHere());
                if (!ch.live || ch.playUrl.isEmpty()) {
                    showMessage(I18n.f("%s is offline.", ch.name));
                    saysOffline = true;
                    showOverlay();
                    if (c0.live && !ch.live) liveEnded(); // it was live a moment ago
                    return;
                }
                player.setMediaItem(mediaItem(ch.playUrl));
                player.prepare();
                if (started && !livePaused) player.play(); // paused while it loaded: it loads, and waits for OK
                if (recovery.attempts == 0) showOverlay();
                fetchLiveRec(ch);
            });
        });
    }

    @Override
    void toggleLive() {
        if (livePaused) playLive();
        else pauseLive();
    }

    private void pauseLive() {
        if (livePaused || player == null || channel == null || !channel.live || message.getVisibility() == View.VISIBLE) {
            showOverlay();
            return;
        }
        long began = channel.liveStartedAt > 0 ? channel.liveStartedAt : liveRec != null ? liveRec.startedAt : 0;
        long behind = player.getCurrentLiveOffset();
        if (behind == C.TIME_UNSET || behind < 0) behind = 15_000 + liveLagMs;
        livePausedWall = System.currentTimeMillis();
        // Also while it still loads: the spot is where live was then (worked out from the clock), so playing carries on from there.
        livePausedAt = began > 0 ? Math.max(0, livePausedWall - began - behind) : -1;
        livePaused = true;
        player.pause();
        saveLive();
        showOverlay();
        syncPaused();
    }

    /** Carries on from the pause: from what the player still has, else from the stream's recording, else at live. */
    private void playLive() {
        if (!livePaused || carryingOn || player == null) return;
        int st = player.getPlaybackState();
        // What comes after the buffered part must still be in the live playlist (it moves on while paused).
        boolean has = (st == Player.STATE_READY || st == Player.STATE_BUFFERING) && player.getBufferedPosition() > 6000;
        if (has) {
            liveLagMs = behindFromPause();
            endPause();
            player.play();
        } else if (livePausedAt >= 0 && Replays.canRewind(channel)) {
            carryOnFromPause(channel, liveRec, this::playAtLive);
        } else playAtLive();
    }

    private void endPause() {
        livePaused = false;
        showOverlay();
        syncPaused();
    }

    @Override
    void playAtLive() {
        if (released || player == null) return;
        boolean gone = player.getPlaybackState() == Player.STATE_IDLE;
        liveLagMs = 0;
        endPause();
        Ui.liveAgain(a);
        if (gone) {
            loadLive();
            return;
        }
        player.seekToDefaultPosition();
        player.play();
    }

    /** Fetches the stream's recording metadata so quitting saves your spot to Continue watching. */
    private void fetchLiveRec(Channel ch) {
        if (ch == null) return;
        io.execute(() -> {
            try {
                Video rec = Replays.liveRecording(ch);
                if (rec != null) main.post(() -> {
                    if (!isFinishing()) liveRec = rec;
                });
            } catch (Exception ignored) {
            }
        });
    }

    private static MediaItem mediaItem(String url) {
        MediaItem.Builder b = new MediaItem.Builder().setUri(Uri.parse(url));
        if (url.contains(".m3u8")) b.setMimeType(MimeTypes.APPLICATION_M3U8);
        return b.build();
    }

    private void updateHealth() {
        StreamHealth.State state = player.getPlayerError() != null ? StreamHealth.State.ERROR
                : player.getPlaybackState() == Player.STATE_ENDED ? StreamHealth.State.ENDED
                : !player.getPlayWhenReady() ? StreamHealth.State.PAUSED
                : player.getPlaybackState() == Player.STATE_BUFFERING ? StreamHealth.State.BUFFERING
                : player.isPlaying() ? StreamHealth.State.PLAYING : StreamHealth.State.LOADING;
        androidx.media3.common.Format vf = player.getVideoFormat();
        androidx.media3.common.Format af = player.getAudioFormat();
        String[][] info = {
                {"Video", vf == null ? "" : StreamHealth.format(vf.width > 0 && vf.height > 0 ? vf.width + "×" + vf.height : "", vf.frameRate, vf.bitrate / 1000.0)},
                {"Codec", vf == null || vf.codecs == null ? "" : vf.codecs},
                {"Audio", af == null || af.sampleRate <= 0 ? "" : af.sampleRate / 1000 + " kHz" + (af.bitrate > 0 ? " · " + af.bitrate / 1000 + " kbps" : "")}};
        long offset = video == null ? player.getCurrentLiveOffset() : C.TIME_UNSET;
        androidx.media3.exoplayer.DecoderCounters counters = player.getVideoDecoderCounters();
        if (counters != null) counters.ensureUpdated();
        health.evenVolume = !store.evenVolume() ? null : evenVolume == null ? "—" : EvenVolume.label(evenVolume.processor.shownDb); // off: no row
        health.render(state, info, player.getTotalBufferedDuration() / 1000.0,
                offset < 0 ? -1 : offset / 1000.0, counters == null ? -1 : counters.droppedBufferCount);
    }

    // ---------------- video ----------------

    private void playVideo() {
        spinner.setVisibility(View.VISIBLE);
        message.setVisibility(View.GONE);
        if (video.service == Service.KICK) {
            // Kick's recording playlist comes from its video page (video.playUrl holds the channel's number, for chat replay).
            final Video v = video;
            io.execute(() -> {
                String u = null;
                try {
                    u = KickProvider.recordingUrl(v);
                } catch (Exception ignored) {
                }
                final String url = u;
                main.post(() -> {
                    if (isFinishing() || isDestroyed() || player == null || video != v) return;
                    if (url == null) showMessage(I18n.t("This video can't be played."));
                    else start(url);
                });
            });
            return;
        }
        if (video.service == Service.BITCHUTE && video.playUrl.isEmpty()) {
            // A BitChute video's file is looked up when it's played (one request, not one per video listed).
            final Video v = video;
            io.execute(() -> {
                String u = null;
                try {
                    u = BitChuteProvider.mediaUrl(v.id);
                } catch (Exception ignored) {
                }
                final String url = u;
                main.post(() -> {
                    if (isFinishing() || isDestroyed() || player == null || video != v) return;
                    if (url == null) showMessage(I18n.t("This video can't be played."));
                    else {
                        v.playUrl = url;
                        start(url);
                    }
                });
            });
            return;
        }
        if (video.playUrl.isEmpty()) {
            showMessage(I18n.t("This video can't be played."));
            return;
        }
        start(video.playUrl);
    }

    private void start(String url) {
        startOnPicture = false;
        jumping = false;
        startAfterLoad = growing();
        if (startAfterLoad) player.setMediaItem(mediaItem(url));
        else player.setMediaItem(mediaItem(url), startMs);
        player.setPlaybackSpeed(speed);
        player.prepare();
        // Plays as it was told: it starts out playing, and a pause pressed while the address was looked up, or
        // before a retry after an error, holds.
    }

    /** The start is set once the playlist is in: only then is it known which part of the stream it holds. */
    private boolean startAfterLoad;

    /** A live stream whose playlist grows as it goes (Rumble); Kick's snapshot plays like a finished recording. */
    private boolean growing() {
        return video.live && !snapshot;
    }

    /** A past stream reached its end: save, then Up next (or the sleep timer) for the highlighted stream. */
    private void finished() {
        save();
        showOverlay();
        if (!leads()) return;
        if (SleepTimer.onVideoEnded(a)) return;
        if (store.autoNext()) Next.offer(this, video, () -> player != null && pendingSeekMs < 0 && player.getPlaybackState() == Player.STATE_ENDED, store, io, main);
    }

    /** A snapshot of a stream that was still going has played to its end. */
    static boolean ranOut(boolean snapshot, boolean live, int state) {
        return snapshot && live && state == Player.STATE_ENDED;
    }

    /** Kick couldn't be asked whether the stream is still going: asked again this much later. */
    private static final long LIVE_ASK_AGAIN_MS = 5000;

    /** What to do with Kick's word on a stream whose recording is at its end. */
    enum AtEnd { GO_LIVE, FINISH, SEEK_TO_END, ASK_AGAIN }

    /**
     * {@code stillLive}: Kick's answer, null when it couldn't be asked. A failed call is not "the stream is over": the
     * recording isn't marked finished for it (no "Finished", no next video, no sleep timer); it is asked again when
     * the recording has run out, and when the bar was only put all the way forward ({@code asked}) the recording
     * plays its end as it used to.
     */
    static AtEnd atEnd(Boolean stillLive, boolean asked) {
        if (stillLive == null) return asked ? AtEnd.SEEK_TO_END : AtEnd.ASK_AGAIN;
        if (stillLive) return AtEnd.GO_LIVE;
        return asked ? AtEnd.SEEK_TO_END : AtEnd.FINISH;
    }

    /**
     * Kick: the snapshot ran out and nothing newer came, or the bar was put all the way forward ({@link #goingLive}).
     * Still live: carry on with the live stream; over: it has ended ({@link #atEnd}).
     */
    private void caughtUpOrEnded() {
        final Video v = video;
        if (v == null || isFinishing()) return;
        io.execute(() -> {
            Boolean live;
            try {
                // The live stream's own first question, kept a few seconds: going live asks Kick once, not twice.
                Channel c = Replays.channelForStart(liveOf(v));
                live = c != null && c.live;
            } catch (Exception e) {
                live = null;
            }
            final Boolean stillLive = live;
            main.post(() -> {
                if (isFinishing() || video != v) return;
                boolean asked = goingLive;
                if (!started || pendingSeekMs >= 0 || player == null || !(asked || ranOut(snapshot, v.live, player.getPlaybackState()))) return;
                goingLive = false;
                switch (atEnd(stillLive, asked)) {
                    case GO_LIVE:
                        if (!asked) Ui.notice(a, I18n.t("Caught up with live")); // one who put the bar there needn't be told
                        jumpToLive();
                        break;
                    case FINISH:
                        video.live = false;
                        finished();
                        break;
                    case SEEK_TO_END:
                        if (stillLive != null) video.live = false; // over: its end is the end
                        seekStream(seekMax(), true);
                        updateSeekBar();
                        scheduleHide();
                        break;
                    default:
                        main.postDelayed(this::caughtUpOrEnded, LIVE_ASK_AGAIN_MS);
                }
            });
        });
    }

    /**
     * Kick: the snapshot ran out while the stream is still going. Fetches a fresh one and carries on from
     * here; false when nothing new came (the stream is over).
     */
    private boolean refreshSnapshot() {
        long d = player.getDuration();
        if (d == C.TIME_UNSET || d <= snapshotDur + 15_000) {
            snapshotDur = Math.max(snapshotDur, d == C.TIME_UNSET ? 0 : d);
            return false;
        }
        snapshotDur = d;
        save(); // before the new copy is loaded: until it plays there is no place to save
        startMs = Math.max(0, d - 2000);
        startApplied = false;
        exactStart = true; // carry on where it was
        playVideo();
        return true;
    }

    private void setSpeed(float s) {
        speed = s;
        if (player != null) player.setPlaybackSpeed(s);
    }

    /** For a stream in progress, or one that has just ended: where the player's window starts, measured from the start of the stream. */
    private long windowOffset() {
        if ((!growing() && !startAfterLoad) || player.getCurrentTimeline().isEmpty()) return 0;
        Timeline.Window w = player.getCurrentTimeline().getWindow(player.getCurrentMediaItemIndex(), new Timeline.Window());
        if (w.windowStartTimeMs != C.TIME_UNSET && video.startedAt > 0) return Math.max(0, w.windowStartTimeMs - video.startedAt);
        if (!growing()) return 0;
        long winDur = w.getDurationMs();
        return winDur == C.TIME_UNSET ? 0 : Math.max(0, liveEdgeMs() - winDur);
    }

    @Override
    long liveEdgeMs() {
        long d = player.getDuration();
        return liveEdge(video.startedAt, System.currentTimeMillis(), d == C.TIME_UNSET ? video.durationMs : d);
    }

    /** Position in the stream (from its start). */
    private long streamPos() {
        return windowOffset() + Math.max(0, player.getCurrentPosition());
    }

    private long streamDur() {
        if (growing()) return Math.max(liveEdgeMs(), streamPos());
        long d = player.getDuration();
        return d == C.TIME_UNSET ? video.durationMs : windowOffset() + d;
    }

    /** Jumps to {@code ms}; a step forward may land a little further on, a step back a little further back. */
    private void seekStream(long ms, boolean forward) {
        if (startApplied) { // a jump (not the start): say so if the picture takes a moment
            jumpTo = ms;
            jumping = true;
            spinner.setVisibility(View.GONE);
            main.removeCallbacks(jumpSlow);
            main.postDelayed(jumpSlow, JUMP_PILL_AFTER_MS);
        }
        long off = windowOffset();
        if (ms < off) {
            Ui.notice(a, I18n.f("Rumble keeps the last %s of a live stream. Starting at the earliest point.", Ui.clock(streamDur() - off)));
        }
        long to = Math.max(0, ms - off);
        player.seekTo(onPicture(to, forward));
    }

    /** Where a jump is going, while it loads (see JUMP_PILL_AFTER_MS). */
    private long jumpTo;
    /** A jump is loading: the pill (after a moment) says so, not the spinner, so there's one sign of waiting, as on Home. */
    private boolean jumping;
    private final Runnable jumpSlow = () -> {
        if (player == null) return;
        if (player.getPlaybackState() != Player.STATE_BUFFERING) { // landed without waiting (it was buffered)
            jumpLanded();
            return;
        }
        ownPill().begin("jump", I18n.f("Jumping to %s…", Ui.clock(jumpTo)));
    };

    private void jumpLanded() {
        jumping = false;
        main.removeCallbacks(jumpSlow);
        endOwn("jump");
    }

    /** Jumps to a chosen point (a bookmark, a chapter, the start): landing on or just before it, never after. */
    private void seekStream(long ms) {
        seekStream(ms, false);
    }

    /**
     * Where to land for a jump to {@code ms}: the nearest point at which a whole picture starts, back
     * from it when going back and on from it when going forward. Landing anywhere else means fetching and
     * decoding everything from the picture before it first (up to a whole 10 s part of a Kick recording),
     * which made rewinding and jumping ahead take seconds.
     */
    private long onPicture(long ms, boolean forward) {
        long at = player.getCurrentPosition();
        // Already downloaded: the player lands exactly there without fetching anything.
        if (ms >= at && ms < player.getBufferedPosition() - 1000) {
            player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT);
            return ms;
        }
        boolean back = !forward;
        Object m = player.getCurrentManifest();
        if (m instanceof androidx.media3.exoplayer.hls.HlsManifest) {
            List<androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist.Segment> parts = ((androidx.media3.exoplayer.hls.HlsManifest) m).mediaPlaylist.segments;
            long[] starts = new long[parts.size()];
            for (int i = 0; i < starts.length; i++) starts[i] = parts.get(i).relativeStartTimeUs / 1000;
            return partStart(starts, ms, back);
        }
        // Other kinds: the player finds its pictures itself.
        player.setSeekParameters(back ? androidx.media3.exoplayer.SeekParameters.PREVIOUS_SYNC : androidx.media3.exoplayer.SeekParameters.NEXT_SYNC);
        return ms;
    }

    /** The start of the part holding {@code ms} going back, or of the next one going forward; {@code ms} when there is none. */
    static long partStart(long[] starts, long ms, boolean back) {
        int i = java.util.Arrays.binarySearch(starts, ms);
        if (i >= 0) return ms;
        int next = -i - 1; // the first part starting after ms
        if (back) return next == 0 ? ms : starts[next - 1];
        return next >= starts.length ? ms : starts[next];
    }

    /**
     * Catch-up is done once the player is as close to live as it normally plays (the stream's own target
     * distance, plus a little), or it runs out of stream ahead while near it.
     */
    private boolean reachedLive() {
        if (!growing() || !player.isCurrentMediaItemLive()) return false;
        long off = player.getCurrentLiveOffset();
        if (off == C.TIME_UNSET) return false;
        long target = 12_000;
        Timeline tl = player.getCurrentTimeline();
        if (!tl.isEmpty()) {
            Timeline.Window w = tl.getWindow(player.getCurrentMediaItemIndex(), new Timeline.Window());
            if (w.liveConfiguration != null && w.liveConfiguration.targetOffsetMs != C.TIME_UNSET) target = w.liveConfiguration.targetOffsetMs;
        }
        return off <= target + 3000 || (player.getPlaybackState() == Player.STATE_BUFFERING && off <= target + 15_000);
    }

    private boolean atLiveEdge() {
        return growing() && player.isCurrentMediaItemLive() && player.getCurrentLiveOffset() != C.TIME_UNSET
                && player.getCurrentLiveOffset() < 60_000;
    }

    @Override
    void save() {
        if (video == null) {
            saveLive();
            return;
        }
        if (!startApplied) return;
        long dur = streamDur();
        if (dur <= 0) return;
        lastSave = SystemClock.uptimeMillis();
        video.durationMs = dur;
        boolean done = player.getPlaybackState() == Player.STATE_ENDED && !video.live;
        if (snapshot && video.live && done) done = false;
        long at = done ? dur : streamPos();
        store.save(video, at, dur);
        if (!done) pictureFor(video, at, dur);
    }

    @Override
    boolean takesPictures() {
        return true;
    }

    /** The player's own picture, copied small from where it's drawn: only when it shows the place it was sent to. */
    @Override
    void takePicture(LeftAt.Ticket t) {
        if (surface == null || player == null || player.getPlaybackState() != Player.STATE_READY || pendingSeekMs >= 0) return;
        android.view.Surface from = surface.getHolder().getSurface();
        if (from != null && from.isValid()) LeftAt.copy(from, surface.getWidth(), surface.getHeight(), t);
    }

    private void updateSeekBar() {
        if (seekBar == null) return;
        // A copy of a stream still going (Kick) is as long as it was when it loaded: the stream's own length is by the clock.
        long pos = streamPos(), dur = SeekBar.total(streamDur(), liveEdgeMs(), video.live);
        boolean playing = player.isPlaying(), ended = player.getPlaybackState() == Player.STATE_ENDED;
        // At the end of a recording of a stream still going it is carrying on (a newer copy, or the live stream): not "Finished".
        boolean behind = pendingSeekMs < 0 && !goingLive && saysBehind(video.live, playing, ended, !player.getPlayWhenReady());
        boolean atLive = pendingSeekMs < 0 && atLiveEdge() || behind;
        String state = pendingSeekMs >= 0 ? SeekBar.seeking(pos, pendingSeekMs)
                : atLiveEdge() ? I18n.t("LIVE") : goingLive ? I18n.upper("Caught up with live")
                : behind ? SeekBar.behind(liveEdgeMs() - pos)
                : saysFinished(ended, video.live) ? I18n.upper("Finished") : ""; // paused: the big sign says so (PausedSign)
        seekBar.update(pos, pendingSeekMs, dur, state, atLive, Ui.clock(dur)); // a stream still going: its time alone, no words after it (owner, 2026-12-23)
    }

    /** As far forward as the bar goes: a little short of live in a recording that grows, else of its end. */
    private long seekMax() {
        return growing() ? liveEdgeMs() - 10_000 : streamDur() - 1000;
    }

    private void nudge(long delta) {
        if (!startApplied) return;
        long base = pendingSeekMs >= 0 ? pendingSeekMs : streamPos();
        goingLive = false; // another spot is being chosen
        pendingSeekMs = Math.max(windowOffset(), Math.min(seekMax(), base + delta));
        raise(seekBar);
        main.removeCallbacks(hideOverlay);
        updateSeekBar();
        main.removeCallbacks(applySeek);
        main.postDelayed(applySeek, SEEK_APPLY_MS);
    }

    private void togglePlay() {
        if (player.getPlaybackState() == Player.STATE_ENDED) {
            seekStream(0);
            player.play();
            return;
        }
        if (player.getPlayWhenReady()) {
            player.pause();
            save();
        } else player.play();
    }

    @Override
    void showOptions() {
        menuLive = false;
        if (released) return;
        centerLongPressed = false; // the release of this press goes to the panel
        main.removeCallbacks(hideOverlay);
        openMenu(video.title.isEmpty() ? I18n.t("Past stream") : video.title, rows -> {
            rows.add(new Sheet.Row("⏩  Speed", speed == 1f ? "Normal" : speedLabel(speed), () -> Ui.choiceSheet(a, "Speed", speedNames(), speedIndex(speed), i -> {
                catchUp = false;
                setSpeed(SPEEDS[i]);
            }, backTo(false, "⏩")), false).opens());
            if (qualityAdjustable()) rows.add(qualityRow());
            rows.add(audioOnlyRow(this::audioOnlyOn));
            if (!several() && video.live) rows.add(new Sheet.Row("🔴  Jump to live", "The stream is still live. Go to where it is now", this::jumpToLive, false));
            if (growing() && !atLiveEdge()) rows.add(new Sheet.Row("🏃  Catch up to live", I18n.f(catchUp ? "On · %s until you reach live" : "Plays at %s until you reach live", speedLabel(store.catchUpSpeed())), () -> {
                catchUp = !catchUp;
                setSpeed(catchUp ? store.catchUpSpeed() : 1f);
            }, true));
            rows.add(new Sheet.Row("⏮  Start from the beginning", null, () -> {
                seekStream(0);
                player.play();
            }, false));
            if (maps != null) maps.rows(rows);
            List<Long> bms = store.bookmarks(video);
            rows.add(new Sheet.Row(bms.isEmpty() ? "📑  Bookmarks" : "📑  Bookmarks (" + bms.size() + ")", "Manage bookmarks", () -> Ui.bookmarksSheet(a, video, store, this::streamPos, ms -> {
                seekStream(ms);
                updateSeekBar();
            }, () -> seekBar.setBookmarks(store.bookmarks(video)), this::backToOptions), false).opens());
            if (chat != null && chat.available()) rows.add(chatMenu.row(false));
            rows.add(Ui.channelRow(a, video.channelName, () -> Ui.channelOf(video)));
            rows.add(phoneRow(streamPos()));
            rows.add(health.row(a, backTo(false, "📊")));
            if (!several()) rows.add(sleepRow(a, backTo(false, "🌙")));
            rows.add(new Sheet.Row("✓  Mark as watched and close", null, () -> {
                store.markWatched(video);
                startApplied = false; // keep the watched mark
                finish();
            }, false));
        }, this::scheduleHide);
    }

    @Override
    LiveChat liveChatView() {
        return liveChat;
    }

    @Override
    ChatStats chatStatsView() {
        return chatStats;
    }

    @Override
    boolean replayChatHere() {
        return chat != null && chat.available();
    }

    @Override
    ChatSource replayChatSource() {
        return chatSrc;
    }

    @Override
    void rehint() {
        if (seekBar != null) seekBar.hint(barHint(several()));
        if (liveBar != null) liveBar.setSeveral(several());
    }

    @Override
    void chatTextSizeChanged() {
        if (chat != null) chat.applyTextSize();
    }

    @Override
    void refreshChatFilters() {
        if (chat != null) chat.applyEmoteOnly();
        if (liveChat != null) liveChat.applyEmoteOnly();
    }

    @Override
    void applyQuality() {
        streams = host.count(); // streams came or went (MultiView.settle)
        if (player == null) return;
        int q = quality();
        // The limit goes to the quality choice itself (PaneSelection), not to the player's settings, so
        // the quality follows at the next segment instead of the buffer being thrown away.
        limit.set(q > 0 ? q : 0, q > 0 ? MultiView.bitrateFor(q) : Integer.MAX_VALUE, qualityChosen());
    }

    /** What this stream's quality choice keeps to: the pane's size, or the chosen quality. */
    private final PaneSelection.Limit limit = new PaneSelection.Limit();

    // ---------------- overlay ----------------

    @Override
    void showOverlay() {
        if (audioOnlyShows()) return; // no bar comes up now (raise): nothing to time or to draw
        if (liveBar != null) {
            if (channel == null) return;
            raise(liveBar);
            liveBar.focusFirst();
            main.removeCallbacks(hideOverlay);
            if (barTimed(channel) && !livePaused) main.postDelayed(hideOverlay, LIVE_OVERLAY_MS);
            return;
        }
        seekBar.hint(barHint(several()));
        raise(seekBar);
        seekBar.roll.asked();
        updateSeekBar();
        scheduleHide();
    }

    /** How long to wait before asking for a live stream again ({@code attempt}: 0 after the first try); -1: say it failed. */
    static long loadRetryDelay(int attempt) {
        return attempt == 0 ? 1000 : attempt == 1 ? 2500 : -1;
    }

    /**
     * The player gave up on a live stream. Often it has just ended, and the service says so a little after its
     * address stops answering: asked a few times, and then it says the stream has ended instead of the error.
     */
    private void askIfEnded(Channel c, int load, int n) {
        long wait = endedAskDelay(n);
        if (wait < 0) return;
        main.postDelayed(() -> {
            if (!started || isFinishing() || load != liveLoads || message.getVisibility() != View.VISIBLE) return; // tried again, or gone
            io.execute(() -> {
                boolean live = stillLive(c);
                main.post(() -> {
                    if (isFinishing() || load != liveLoads || message.getVisibility() != View.VISIBLE) return;
                    if (live) {
                        askIfEnded(c, load, n + 1);
                        return;
                    }
                    showMessage(I18n.t("The stream has ended."));
                    liveEnded();
                });
            });
        }, wait);
    }

    /** How long after the player gave up (and after each "still live") the service is asked whether the stream ended: -1 once it's asked enough. */
    static long endedAskDelay(int n) {
        return n < 4 ? 15_000L << n : -1; // 15 s, 30 s, 1 min, 2 min: by then it has said so
    }

    /** The line under a message that OK tries again. */
    /** A message over the picture (already translated). */
    private void showMessage(String s) {
        spinner.setVisibility(View.GONE);
        startText.setVisibility(View.GONE);
        message.setText(s);
        saysOffline = false;
        message.setVisibility(View.VISIBLE);
        syncPaused();
    }

    /** The big paused sign: up while paused by you (also while it loads), down once it ended or failed. */
    private void syncPaused() {
        if (player == null) return;
        // A paused live stream's player error is left for playing again (onPlayerError): it's still paused, not failed.
        boolean failed = message.getVisibility() == View.VISIBLE || (player.getPlayerError() != null && !livePaused);
        boolean ended = player.getPlaybackState() == Player.STATE_ENDED;
        showPaused(signShown(video == null, player.getPlayWhenReady(), livePaused, ended, failed),
                playsAgain(video == null ? livePaused : !player.getPlayWhenReady(), ended, failed));
    }

    /**
     * Whether the paused sign shows: a live stream while you paused it (its player is also stopped while it loads again
     * after you pressed play), a past stream while told not to play; neither once ended or failed.
     */
    static boolean signShown(boolean live, boolean playWhenReady, boolean livePaused, boolean ended, boolean failed) {
        return (live ? livePaused : !playWhenReady) && !ended && !failed;
    }

    private void fitVideo(VideoSize s) {
        if (s.width == 0 || s.height == 0) return;
        float ratio = s.width * s.pixelWidthHeightRatio / s.height;
        int w = root.getWidth(), h = root.getHeight();
        if (w == 0 || h == 0) return;
        int[] box = fit(w, h, ratio);
        ViewGroup.LayoutParams lp = surface.getLayoutParams();
        if (lp == null || lp.width != box[2] || lp.height != box[3]) // the same size again (a relayout): no new layout
            surface.setLayoutParams(new FrameLayout.LayoutParams(box[2], box[3], Gravity.CENTER));
        health.place(several(), box[0], box[1], w - box[0] - box[2], h - box[1] - box[3]);
    }

    // ---------------- keys ----------------

    @Override
    boolean key(KeyEvent e) {
        if (dimKey(e)) return true;
        // ◀ on a live stream rewinds through it (while the channel bar is up, ◀ moves between its buttons).
        if (video == null && scrub != null && (scrub.active() || !liveBar.buttonsUp()) && scrub.key(e, channel)) return true;
        if (video != null) return videoKey(e);
        return liveKey(e);
    }

    private boolean videoKey(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (down && e.getRepeatCount() == 0) seekBar.roll.asked(); // a bar that came up by itself is being used now: its title goes by
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (down) {
                    if (okHeld(e)) showOptions();
                } else {
                    if (!centerLongPressed) {
                        if (message.getVisibility() == View.VISIBLE) {
                            recovery.reset();
                            tryStalledAgain();
                            player.play(); // OK to try again: it plays
                            playVideo();
                        } else togglePlay();
                    }
                    centerLongPressed = false;
                }
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (down && e.getRepeatCount() == 0) {
                    if (k == KeyEvent.KEYCODE_MEDIA_PLAY && player.getPlayWhenReady()) return true;
                    if (k == KeyEvent.KEYCODE_MEDIA_PAUSE && !player.getPlayWhenReady()) return true;
                    togglePlay();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down) {
                    long step = seekStep(e.getRepeatCount(), store.seekStepSec() * 1000L);
                    nudge(k == KeyEvent.KEYCODE_DPAD_LEFT ? -step : step);
                }
                return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                if (down) nudge(k == KeyEvent.KEYCODE_MEDIA_REWIND ? -60_000 : 60_000);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) showOverlay();
                return true;
            case KeyEvent.KEYCODE_MENU:
                if (down && e.getRepeatCount() == 0) showOptions();
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (down && e.getRepeatCount() == 0) {
                    if (pendingSeekMs >= 0) {
                        main.removeCallbacks(applySeek);
                        pendingSeekMs = -1;
                        updateSeekBar();
                        scheduleHide();
                    } else if (seekBar.getVisibility() == View.VISIBLE && player.getPlayWhenReady()) {
                        seekBar.setVisibility(View.GONE);
                    } else host.back(this);
                }
                return true;
        }
        return false;
    }

    @Override
    long playedMs() {
        return streamPos();
    }

    @Override
    long resumeMs() {
        return startApplied ? streamPos() : startMs;
    }

    // ---------------- lifecycle ----------------

    /**
     * Whether a stream loads again as the screen comes back: its player stopped on an error ({@code failed}) and the
     * retry that was due was dropped as the screen went away (playing a stopped player does nothing). One that says it
     * couldn't play waits for OK.
     */
    static boolean reloadOnResume(boolean failed, boolean saysItCantPlay) {
        return failed && !saysItCantPlay;
    }

    @Override
    void resume() {
        started = true;
        boolean back = away && player != null;
        away = false;
        // Its picture and sound decoders again: from where it was, or (live, playing) from live, after the jump below.
        boolean atLive = video == null && channel != null && channel.live && !livePaused;
        if (back && !atLive) decode();
        main.removeCallbacks(tick);
        main.postDelayed(tick, 1000);
        stats.start();
        reportNow();
        chatStats.resume();
        if (liveChat != null) liveChat.pause(false);
        if (livePaused) {
            showOverlay(); // still paused, where you left it
            return;
        }
        if (player != null && video != null && ranOut(snapshot, video.live, player.getPlaybackState())) {
            caughtUpOrEnded(); // it ran out as the screen went away: that was left for now
            return;
        }
        if (goingLive) caughtUpOrEnded(); // Kick's answer came while the screen was away and was left: asked again
        if (player != null && reloadOnResume(player.getPlaybackState() == Player.STATE_IDLE && player.getPlayerError() != null, message.getVisibility() == View.VISIBLE)) {
            if (back && atLive) decode();
            main.removeCallbacks(retryLoad);
            retryLoad.run(); // a live one plays once it's loaded; a past one as below
            if (video == null) return;
        }
        if (player != null && video != null && resumesPlaying()) {
            playOnResume = false;
            player.play();
        }
        if (player != null && video == null && channel != null && channel.live) {
            boolean ended = player.getPlaybackState() == Player.STATE_ENDED; // it says so: going to live would only play its last seconds again
            if (!ended) {
                liveLagMs = 0;
                player.seekToDefaultPosition();
            }
            if (back) decode();
            if (!ended) player.play();
        }
    }

    @Override
    void pause() {
        health.suspend();
        chatStats.pause();
        started = false;
        recovery.second(false);
        main.removeCallbacks(tick);
        main.removeCallbacks(retryLoad);
        stats.stop();
        if (liveChat != null) liveChat.pause(true);
        if (player == null) return;
        if (pendingSeekMs >= 0) {
            main.removeCallbacks(applySeek);
            applySeek.run();
        }
        save();
        playOnResume = video != null && player.getPlayWhenReady();
        pausedAt = android.os.SystemClock.uptimeMillis();
        player.pause();
    }

    @Override
    void freeDecoders() {
        if (started || released) return;
        if (seekBar != null) seekBar.freePreviews();
        if (player == null || away) return;
        away = true;
        decode();
    }

    @Override
    java.util.List<ChatLines> chatPanels() {
        java.util.List<ChatLines> out = new java.util.ArrayList<>(2);
        if (liveChat != null && liveChat.panel() != null) out.add(liveChat.panel());
        if (chat != null) out.add(chat);
        return out;
    }

    @Override
    void release() {
        if (released) return;
        leaveMergedChat();
        if (everPlayed) LineSpeed.keep(a, LineSpeed.meter(a).getBitrateEstimate());
        if (started) pause();
        released = true;
        endWaits();
        if (maps != null) maps.release();
        if (scrub != null) scrub.release();
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        if (images != null) images.shutdown();
        chatStats.stop();
        health.release();
        if (liveChat != null) liveChat.release();
        if (chat != null) chat.release();
        if (player != null) player.release();
        player = null;
        box.removeView(outer);
    }
}

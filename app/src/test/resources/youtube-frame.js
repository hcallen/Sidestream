// The real script (argv[2]), run in a YouTube frame whose MediaSource says no to any frame rate over 30, as the
// Fire TV's WebView does, and in other sites' frames; then its Stream health answer to the embed page.
const assert = require('node:assert/strict');
let clock = 1_000_000;
const vm = require('node:vm');
function frame(hostname, opts = {}) {
    const asked = [];
    const MediaSource = {
        isTypeSupported(t) {
            asked.push(t);
            const r = /framerate=([\d.]+)/.exec(t);
            if (r && +r[1] > 30) return false;
            return !/codecs="bogus"/.test(t);
        }
    };
    const listeners = [], docListeners = {}, timers = [], styles = [];
    const page = {location: {hostname}, window: {}, document: {querySelector: q => q === 'video' ? opts.video || null : null,
        getElementById: id => id === 'movie_player' ? opts.player || null : null,
        createElement: tag => ({tag, textContent: ''}), documentElement: {appendChild: el => styles.push(el.tag + ' ' + el.textContent)},
        addEventListener: (type, fn, capture) => { if (capture) docListeners[type] = fn; }},
        setTimeout: (fn, ms) => { timers.push({fn, ms}); return timers.length; }, clearTimeout: id => { if (timers[id - 1]) timers[id - 1].fn = null; },
        Date: {now: () => clock}};
    page.window.MediaSource = MediaSource;
    page.window.parent = opts.parent || page.window;
    page.window.addEventListener = (type, fn) => { if (type === 'message') listeners.push(fn); };
    vm.runInNewContext(process.argv[2], page);
    return {MS: page.window.MediaSource, asked, listeners, docListeners, timers, styles};
}
const yt = frame('www.youtube.com');
const avc1080p60 = 'video/mp4; codecs="avc1.4D402A"; width=1920; height=1080; framerate=60';
assert.equal(yt.MS.isTypeSupported(avc1080p60), true); // 1080p60 offered again
assert.equal(yt.MS.isTypeSupported('video/mp4; codecs="avc1.4D401F"; width=854; height=480; framerate=30'), true);
assert.equal(yt.MS.isTypeSupported('video/mp4; codecs="bogus"; width=1920; height=1080; framerate=60'), false); // a codec it can't play stays no
assert.equal(yt.MS.isTypeSupported('video/mp4; codecs="avc1.4D402A"; width=1920; height=1080; framerate=120'), false); // over 60 stays no
assert.equal(yt.MS.isTypeSupported('video/mp4; codecs="bogus"'), false);
// Asked twice at most: as YouTube asked, then without the frame rate.
yt.asked.length = 0;
yt.MS.isTypeSupported(avc1080p60);
assert.deepEqual(yt.asked, [avc1080p60, 'video/mp4; codecs="avc1.4D402A"; width=1920; height=1080']);
// YouTube's other hosts too.
assert.equal(frame('m.youtube.com').MS.isTypeSupported(avc1080p60), true);
assert.equal(frame('www.youtube-nocookie.com').MS.isTypeSupported(avc1080p60), true);
// Other sites' frames are left alone.
for (const h of ['player.twitch.tv', 'localhost', 'www.youtube.com.example.org', 'notyoutube.com'])
    assert.equal(frame(h).MS.isTypeSupported(avc1080p60), false, h);

// Stream health: the embed page (the frame's parent) asks, and gets the video's resolution, buffer and dropped frames.
const replies = [];
const parent = {postMessage(m, origin) { replies.push([m, origin]); }};
const frames = {droppedVideoFrames: 7, totalVideoFrames: 100};
const video = {videoWidth: 1920, videoHeight: 1080, playbackRate: 1, currentTime: 10, paused: false,
    buffered: {length: 1, start: () => 4, end: () => 16}, getVideoPlaybackQuality: () => ({...frames})};
const f = frame('www.youtube.com', {parent, video});
assert.equal(f.listeners.length, 1);
f.listeners[0]({source: parent, data: {rwHealth: 1}});
assert.equal(replies.length, 1);
assert.deepEqual(JSON.parse(JSON.stringify(replies[0][0])), {rwYt: {videoResolution: '1920x1080', speed: 1, bufferSize: 6, skippedFrames: 7}});
// A second later, 60 more frames of which 3 dropped: 57 shown, so 57 fps
clock += 1000; frames.totalVideoFrames += 60; frames.droppedVideoFrames += 3;
f.listeners[0]({source: parent, data: {rwHealth: 1}});
assert.equal(replies[1][0].rwYt.fps, 57);
assert.equal(replies[1][0].rwYt.skippedFrames, 10);
// Paused, or asked again too soon or too late to count: no frame rate shown rather than a wrong one
video.paused = true; clock += 1000; f.listeners[0]({source: parent, data: {rwHealth: 1}});
video.paused = false; clock += 100; frames.totalVideoFrames += 6; f.listeners[0]({source: parent, data: {rwHealth: 1}});
clock += 9000; frames.totalVideoFrames += 540; f.listeners[0]({source: parent, data: {rwHealth: 1}});
assert.deepEqual(replies.slice(2).map(r => r[0].rwYt.fps), [undefined, undefined, undefined]);
replies.length = 1;
// Anyone else asking, or other messages (YouTube's own), get nothing.
f.listeners[0]({source: {postMessage() { throw new Error('answered a stranger'); }}, data: {rwHealth: 1}});
f.listeners[0]({source: parent, data: '{"event":"listening"}'});
assert.equal(replies.length, 1);
// The top-level page (not in a frame) doesn't listen.
assert.equal(frame('www.youtube.com', {video}).listeners.length, 0);

// Quality: the embed page sends the most asked for (0: best there is); YouTube's player in the frame is pinned there.
function ytPlayer(levels) {
    return {levels, now: 'auto', ranges: [], getAvailableQualityLevels() { return this.levels; },
        getPlaybackQuality() { return this.now; }, setPlaybackQualityRange(a, b) { this.ranges.push([a, b]); this.now = a; }};
}
const yp = ytPlayer(['hd1080', 'hd720', 'large', 'medium', 'small', 'tiny', 'auto']);
const q = frame('www.youtube.com', {parent, video, player: yp});
q.listeners[0]({source: parent, data: {rwQuality: 0}}); // Best available
assert.deepEqual(yp.ranges, [['hd1080', 'hd1080']]);
q.listeners[0]({source: parent, data: {rwQuality: 720}});
assert.deepEqual(yp.ranges.at(-1), ['hd720', 'hd720']);
q.listeners[0]({source: parent, data: {rwQuality: 600}}); // between steps: the one under it
assert.deepEqual(yp.ranges.at(-1), ['large', 'large']);
q.docListeners.playing(); // already there: not set again
assert.equal(yp.ranges.length, 3);
q.listeners[0]({source: {}, data: {rwQuality: 1080}}); // from anyone but the embed page: ignored
assert.equal(yp.ranges.length, 3);
// Stalled on the pinned quality for 6 s: back to YouTube's own choice, and left there for this video.
// Each second the frame looks once: tick() lets one go by, and says whether it still watches.
function tick(fr, times = 1) {
    let ran = 0;
    for (; ran < times; ran++) {
        const t = fr.timers.filter(x => x.fn).at(-1);
        if (!t) break;
        assert.equal(t.ms, 1000);
        const fn = t.fn; t.fn = null; fn();
    }
    return ran;
}
const running = fr => fr.timers.filter(t => t.fn).length;
/** A video whose pictures come only while {@code moving}. */
function clip(readyState) {
    const c = {readyState, paused: false, moving: false, frames: 0, getVideoPlaybackQuality() { if (this.moving) this.frames += 30; return {totalVideoFrames: this.frames}; }};
    return c;
}
Object.keys(video).forEach(k => delete video[k]);
Object.assign(video, clip(4), {moving: true});
q.listeners[0]({source: parent, data: {rwQuality: 0}});
assert.deepEqual(yp.ranges.at(-1), ['hd1080', 'hd1080']);
tick(q, 2); // pictures come: watched no longer
assert.equal(running(q), 0);
q.docListeners.waiting();
video.moving = false; video.readyState = 2;
tick(q, 3);
video.moving = true; video.readyState = 4; // it got going again in time
tick(q, 2);
assert.equal(running(q), 0);
assert.deepEqual(yp.ranges.at(-1), ['hd1080', 'hd1080']);
video.moving = false; video.readyState = 2;
q.docListeners.waiting();
q.docListeners.waiting(); // said again: no longer for it
assert.equal(tick(q, 20), 6);
assert.deepEqual(yp.ranges.at(-1), ['auto', 'auto']);
const n = yp.ranges.length;
q.docListeners.playing();
assert.equal(yp.ranges.length, n, 'not pinned again after giving up');
// The embed page says the same quality again each time playback starts: still not pinned again (it would stall
// again, give up again, over and over)…
q.listeners[0]({source: parent, data: {rwQuality: 0}});
assert.equal(yp.ranges.length, n, 'the same choice again keeps it given up');
// …but a new choice in the menu is tried again.
q.listeners[0]({source: parent, data: {rwQuality: 720}});
assert.deepEqual(yp.ranges.at(-1), ['hd720', 'hd720']);
// Asked for as soon as the sizes are known, before the first picture: the change makes the player load anew, which
// showed as a picture and then black.
const early = ytPlayer([]), ev = {readyState: 0, paused: false};
const eq = frame('www.youtube.com', {parent, video: ev, player: early});
eq.listeners[0]({source: parent, data: {rwQuality: 0}}); // the sizes aren't known yet
assert.equal(early.ranges.length, 0);
early.levels = ['hd1080', 'hd720', 'auto'];
eq.docListeners.loadedmetadata();
assert.deepEqual(early.ranges, [['hd1080', 'hd1080']]);
/** A player that has just been pinned at 1080p, with {@code v} as its video. */
function pinned(v) {
    const p = ytPlayer(['hd1080', 'hd720', 'large', 'auto']), fr = frame('www.youtube.com', {parent, video: v, player: p});
    fr.listeners[0]({source: parent, data: {rwQuality: 0}});
    assert.deepEqual(p.ranges, [['hd1080', 'hd1080']]);
    return [p, fr];
}
// Loading anew got stuck: YouTube's own choice is back, after 12 s (a slow start is no reason to give up).
const [stuckP, stuckF] = pinned(clip(0));
assert.equal(tick(stuckF, 11), 11);
assert.equal(stuckP.ranges.length, 1);
assert.equal(tick(stuckF, 20), 1);
assert.deepEqual(stuckP.ranges.at(-1), ['auto', 'auto']);
// Black with the sound going on (owner's report, 2026-12-31): the player says it plays, but no picture comes. Within
// 6 s it gets another format, which makes it load again: the step under the one it was pinned to, whatever it says it has.
for (const says of ['hd1080', 'unknown', 'large']) {
    const [blackP, blackF] = pinned(clip(4));
    blackP.now = says;
    blackF.docListeners.playing();
    blackP.ranges.length = 0;
    assert.equal(tick(blackF, 6), 6);
    assert.deepEqual(blackP.ranges, [['hd720', 'hd720']], says);
    // Not pinned higher again meanwhile, and black there too: YouTube's own choice.
    blackF.docListeners.playing();
    blackF.listeners[0]({source: parent, data: {rwQuality: 0}});
    assert.equal(blackP.ranges.length, 1);
    assert.equal(tick(blackF, 20), 6);
    assert.deepEqual(blackP.ranges.at(-1), ['auto', 'auto']);
    assert.equal(running(blackF), 0);
}
// Lower and playing, then a stall there: YouTube's own choice as well.
const lv = clip(4), [stepP, stepF] = pinned(lv);
tick(stepF, 6);
lv.moving = true;
tick(stepF, 3);
assert.equal(running(stepF), 0);
lv.moving = false; lv.readyState = 2;
stepF.docListeners.waiting();
tick(stepF, 20);
assert.deepEqual(stepP.ranges, [['hd1080', 'hd1080'], ['hd720', 'hd720'], ['auto', 'auto']]);
// Seeking over and over, two seconds of loading and one of playing each time, isn't being stuck.
const sv = clip(4), [seekP, seekF] = pinned(sv);
sv.moving = true;
tick(seekF, 3);
for (let n = 0; n < 8; n++) {
    sv.moving = false; sv.readyState = 1;
    seekF.docListeners.waiting();
    tick(seekF, 2);
    sv.moving = true; sv.readyState = 4;
    seekF.docListeners.playing();
    tick(seekF, 1);
}
assert.deepEqual(seekP.ranges, [['hd1080', 'hd1080']]);
// The lowest there is, black: YouTube's own choice.
const lowP = ytPlayer(['tiny', 'auto']), lowF = frame('www.youtube.com', {parent, video: clip(4), player: lowP});
lowF.listeners[0]({source: parent, data: {rwQuality: 0}});
tick(lowF, 20);
assert.deepEqual(lowP.ranges.at(-1), ['auto', 'auto']);
// Paused before the picture came: not watched until it plays, and the quality stays.
const pv = clip(1), [pauseP, pauseF] = pinned(pv);
pv.paused = true;
assert.equal(tick(pauseF, 40), 1);
assert.equal(running(pauseF), 0);
pv.paused = false; pv.readyState = 4; pv.moving = true;
pauseF.docListeners.playing();
tick(pauseF, 2);
assert.equal(running(pauseF), 0);
assert.equal(pauseP.ranges.length, 1);
// A new choice is watched from the start: the time an earlier one took doesn't count.
const [newP, newF] = pinned(clip(0));
tick(newF, 11);
newF.listeners[0]({source: parent, data: {rwQuality: 720}});
assert.equal(running(newF), 1);
tick(newF, 11);
assert.deepEqual(newP.ranges.at(-1), ['hd720', 'hd720']);
// Nothing asked yet (the embed page hasn't sent one): YouTube's own choice is left alone.
const yp2 = ytPlayer(['hd720', 'auto']);
frame('www.youtube.com', {parent, video, player: yp2}).docListeners.playing();
assert.equal(yp2.ranges.length, 0);

// No focus ring in the embedded player: its hidden "Show player controls" button can take the focus, and drew a small
// blue square (a box-shadow) in the picture's corner. YouTube's own pages and other sites' frames keep theirs.
// One style sheet: no focus ring, and nothing of YouTube's own drawn over the picture (the title, "More videos" and
// logo it shows when paused; owner, 2026-12-23). The rule is read as a browser would: selectors, then what they get.
assert.equal(f.styles.length, 1);
const rules = f.styles[0].replace(/^style /, '').split('}').filter(Boolean).map(r => r.split('{'));
assert.deepEqual(rules[0], [':focus-visible', 'outline:none!important;box-shadow:none!important']);
assert.equal(rules.length, 2);
assert.equal(rules[1][1], 'display:none!important');
const hidden = rules[1][0].split(',');
// The element holding the whole pause overlay in the player the TVs get, as read on a Fire TV.
assert.ok(hidden.includes('#player-control-overlay'));
// Never the player, its video or its error message: hiding those would leave a black window.
for (const kept of ['#player', '#movie_player', '.html5-video-player', 'video', '.html5-video-container', '.ytp-error', 'body', 'html', '*'])
    assert.ok(!hidden.includes(kept), kept);
for (const sel of hidden) assert.ok(/^[#.][\w-]+$/.test(sel), 'one plain element each: ' + sel);
assert.deepEqual(frame('www.youtube.com', {video}).styles, []);
assert.deepEqual(frame('player.twitch.tv', {parent, video}).styles, []);

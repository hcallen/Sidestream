const assert = require('node:assert/strict');
const vm = require('node:vm');

// Twitch's past-stream page with its videos: the real poll script run on it with the sound Sidestream wants (mu).
function poll(videos, mu, minSeconds = Number(process.argv[3])) {
    const list = () => ({add() {}, remove() {}, toggle() {}, contains: () => false});
    const R = {classList: list(), style: {setProperty() {}, removeProperty() {}}};
    const document = {
        documentElement: R, head: {appendChild() {}}, body: {},
        getElementById: () => null, createElement: () => ({}), querySelector: () => null,
        querySelectorAll: q => q === 'video' ? videos : [],
    };
    const page = {document, innerWidth: 1920, innerHeight: 1080, getComputedStyle: () => ({})};
    page.window = page;
    const f = vm.runInNewContext(process.argv[2], page);
    return JSON.parse(f(true, false, '0', '100vw', '0', 'auto', '0', 'auto', '30vw', '100vh', '1', '#000', '14px', 'none', true, false, null, false, mu, minSeconds));
}
const video = (o) => Object.assign({duration: 22035, currentTime: 6908, paused: false, ended: false, readyState: 4, muted: false,
    volume: 1, videoWidth: 1920, videoHeight: 1080, controls: false, parentElement: null, classList: {toggle() {}}}, o);

// The page muted its own video after it started: Sidestream wants sound, so it's back after one poll.
let v = video({muted: true});
assert.equal(poll([v], false).f, true);
assert.equal(v.muted, false);

// Muted with its volume at nothing: the volume comes back too.
v = video({muted: true, volume: 0});
poll([v], false);
assert.equal(v.muted, false);
assert.equal(v.volume, 1);

// A pane that should be silent (beside other streams, or loading to its first picture) stays muted.
v = video({muted: false});
poll([v], true);
assert.equal(v.muted, true);

// A page held behind a paused picture (null): left as it is.
v = video({muted: true});
poll([v], null);
assert.equal(v.muted, true);

// During an ad (another video playing, shorter than the stream): Twitch's own, the stream isn't touched.
v = video({muted: true, paused: true});
const ad = video({duration: 30, muted: false});
assert.equal(poll([v, ad], false).ad, true);
assert.equal(v.muted, true);

// Before a long recording appears, Twitch may expose just a short pre-roll. Leave its sound alone.
const pre = video({duration: 30, muted: true, volume: 0});
poll([pre], false);
// The page may turn only the volume down after playback starts, without setting the mute bit.
const silent = video({muted: false, volume: 0});
poll([silent], false);
assert.deepEqual([pre.muted, pre.volume, silent.volume], [true, 0, 1]);

// A recording that is itself short still gets sound.
v = video({duration: 30, muted: true, volume: 0});
poll([v], false, Number(process.argv[4]));
assert.equal(v.muted, false);
assert.equal(v.volume, 1);

// Ordinary nonzero volume should survive a poll without rewriting either field.
v = video({});
for (const [key, value] of [['muted', false], ['volume', 0.4]]) {
    Object.defineProperty(v, key, {get: () => value, set: () => assert.fail('redundant write to ' + key)});
}
poll([v], false);

// A muted pane (multi-view, not highlighted) stays muted through a lone pre-roll and before the duration is known.
for (const o of [{duration: 30, muted: false}, {duration: NaN, muted: false}]) {
    v = video(o);
    poll([v], true);
    assert.equal(v.muted, true);
}

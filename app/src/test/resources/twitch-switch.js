const assert = require('node:assert/strict');
const vm = require('node:vm');
const events = {};
const timers = [];
let channel = 'first', paused = false, changes = 0, muted = false, at = null;

class Player {
    addEventListener(key, callback) { events[key] = callback; }
    getChannel() { return channel; }
    setChannel() { changes++; }
    setMuted(value) { muted = value; }
    setVolume() {}
    getQuality() { return 'auto'; }
    getDuration() { return 10; }
    getCurrentTime() { return 2; }
    isPaused() { return paused; }
    pause() { paused = true; }
    play() { paused = false; }
    seek(s) { at = s; }
}
for (const key of ['READY', 'ONLINE', 'ENDED', 'PLAYING']) Player[key] = key;
const page = { Twitch: {Player}, setTimeout: fn => timers.push(fn), setInterval() {}, innerWidth: 960, innerHeight: 540,
    addEventListener() {} }; // the page's own events (its size changing): not part of switching
page.window = page;
vm.runInNewContext(process.argv[2], page);
timers.splice(0).forEach(fn => fn()); // a full-size frame: the player is made (after its size is checked)
const player = page.__rw;
events.READY();
events.PLAYING();
player.pause();
assert(paused);

// Reopen the same channel directly. No extra channel request or premature ready state.
player.channel('first', false, 0);
assert.equal(changes, 0);
assert(!paused && !player.state().f && player.state().resume);
player.pause();
assert(!player.state().resume);
player.play();
events.PLAYING();
assert(player.state().played);

// The previous channel's late events must not signal playback of the next channel.
player.channel('second', true, 0);
assert.equal(changes, 1);
events.READY();
events.PLAYING();
assert(!player.state().f);
channel = 'second';
events.PLAYING();
assert(player.state().f && muted);

player.channel('third', false, 0);
for (const callback of timers) callback();
assert(!player.state().f);
player.pause();
channel = 'third';
events.PLAYING();
assert(paused);
player.play();
events.PLAYING();
assert(player.state().played && !paused && !muted);

// A source stream can have a non-numeric group. Reopening must clear the last cap.
let quality = 'auto', choices = [];
Player.prototype.getQualities = () => choices;
Player.prototype.getQuality = () => quality;
Player.prototype.setQuality = value => { quality = value; };
player.quality(0);
choices = [{group:'auto', name:'Auto (1080p)'}, {group:'chunked', name:'1080p60 (Source)'},
    {group:'720p60'}, {group:'360p30'}, {group:'audio_only'}];
events.PLAYING();
assert.equal(quality, 'chunked');
for (const [cap, expected] of [[720,'720p60'],[480,'360p30'],[160,'360p30'],[1080,'chunked']]) {
    player.quality(cap);
    assert.equal(quality, expected);
}
player.quality(360);
player.channel('third', false, 0);
events.PLAYING();
assert.equal(quality, 'chunked');

// Ended, then played again from the start: no longer ended at once, not only when Twitch says it plays.
events.ENDED();
assert.equal(player.state().e, true);
player.seek(0);
assert.equal(at, 0);
assert(!player.state().e);
events.ENDED(); // at its end again
assert.equal(player.state().e, true);

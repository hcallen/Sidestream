// Twitch's past-stream page: how often the real scripts go over its chat. WebStream.TWITCH_EMOTES_JS (argv[2], its
// last three values in argv[4..6]) goes over a chat list's lines once, as the list is found, and again only when it's
// sent anew (settings changed); WebStream.TWITCH_VOD_POLL_JS (argv[3]) looks for times beside the lines once per chat,
// then only in what's added. Both run every second, so a pass on each poll costs a walk of the whole chat each second.
const assert = require('node:assert/strict');
const vm = require('node:vm');

// ---------------- the emote script ----------------

let list = null; // the chat's list as the page has it now (null: not there yet)
const watchers = []; // what each MutationObserver was made with
const document = {querySelector: s => (s.includes(' ul') ? list : null)};
const ctx = {window: {}, document, MutationObserver: class { constructor(f) { watchers.push(f); } observe() {} }};

/** A chat line that counts how often it's gone over (its shown state is set on each pass). */
function line() {
    const li = {nodeType: 1, tagName: 'LI', querySelectorAll: () => [], querySelector: () => null, passes: 0, style: {}};
    Object.defineProperty(li.style, 'display', {set() { li.passes++; }, get() { return ''; }});
    return li;
}
const ul = (...lines) => ({children: lines});

// The script is a format string: its thirteen %s filled as WebStream.sendTwitchEmotes does.
function sendEmotes() {
    const args = ['{}', false, false, '[]', '[]', false, '[]', JSON.stringify('1 Bit'), JSON.stringify('%s Bits'),
        process.argv[4], process.argv[5], process.argv[6], true];
    let i = 0;
    const js = process.argv[2].replace(/%%|%s/g, m => (m === '%%' ? '%' : args[i++]));
    assert.equal(i, 13);
    return vm.runInNewContext(js, ctx);
}
const poll = () => vm.runInNewContext('window.__rwFix&&window.__rwFix()', ctx); // as WebStream's poll asks

// Sent before the page has its chat list: the words are in all the same, so they aren't sent again each second.
assert.equal(sendEmotes(), true, 'the words are taken without a list');
assert.ok(ctx.window.__rwE, 'and installed');
assert.equal(poll(), false, 'no list yet');

// The list comes: the poll goes over its lines once.
const a = line(), b = line();
list = ul(a, b);
assert.equal(poll(), true);
assert.deepEqual([a.passes, b.passes], [1, 1]);
// Later polls on the same list leave its lines alone.
for (let k = 0; k < 5; k++) poll();
assert.deepEqual([a.passes, b.passes], [1, 1], 'not gone over again each poll');
// A line added later goes through the list's watcher, once.
const c = line();
list.children.push(c);
watchers[watchers.length - 1]([{addedNodes: [c]}]);
poll();
assert.deepEqual([a.passes, b.passes, c.passes], [1, 1, 1]);
// Settings changed: sent anew, every line is gone over again (what's hidden may have changed).
assert.equal(sendEmotes(), true);
assert.deepEqual([a.passes, b.passes, c.passes], [2, 2, 2]);
// Twitch rebuilt the list (a seek): the new one is gone over once, then left to its watcher.
const d = line();
list = ul(d);
poll();
poll();
assert.equal(d.passes, 1);
assert.equal(a.passes, 2, 'the old list is not touched');

// ---------------- the poll script ----------------

const classes = () => {
    const s = new Set();
    return {add: x => s.add(x), remove: x => s.delete(x), contains: x => s.has(x), toggle() {}};
};
/** An element whose text is a time, as Twitch writes one beside a line. */
const time = (t, parent) => ({tagName: 'SPAN', classList: classes(), children: [], textContent: t, parentElement: parent,
    querySelectorAll: () => [], matches: sel => sel.split(',').includes('span')});
/** The chat box, counting how often it's searched through for times. */
function chatBox(...times) {
    const box = {classList: classes(), scrollHeight: 0, clientHeight: 0, parentElement: null, searched: 0,
        querySelector: () => ({}), // it has had a line
        querySelectorAll: sel => {
            if (sel === 'a,button,span,div') box.searched++;
            return times;
        }};
    times.forEach(t => (t.parentElement = box));
    return box;
}
let box = chatBox(time('1:23'));
const R = {classList: {add() {}, remove() {}, toggle() {}, contains: () => false}, style: {setProperty() {}, removeProperty() {}}};
const pageWatchers = [];
const video = {duration: 22035, currentTime: 6908, paused: false, ended: false, readyState: 4, muted: false, volume: 1,
    videoWidth: 1920, videoHeight: 1080, controls: false, parentElement: null, classList: {toggle() {}}};
const page = {
    document: {documentElement: R, head: {appendChild() {}}, body: {}, getElementById: () => null, createElement: () => ({}),
        querySelector: s => (s === '.video-chat__message-list-wrapper' ? box : null), querySelectorAll: s => (s === 'video' ? [video] : [])},
    innerWidth: 1920, innerHeight: 1080, getComputedStyle: () => ({}),
    MutationObserver: class { constructor(f) { pageWatchers.push(f); } observe() {} },
};
page.window = page;
const vodPoll = vm.runInNewContext(process.argv[3], page);
// The page's own chat shown (showChat), nothing read off it.
const pollPage = () => JSON.parse(vodPoll(true, true, '0', '70vw', '70vw', 'auto', '0', 'auto', '30vw', '100vh', '1', '#000', '14px', 'none',
    true, false, null, false, false, 0));

assert.equal(pollPage().ch, true);
assert.equal(box.searched, 1, 'the chat is searched as its watcher starts');
assert.ok(box.querySelectorAll('x')[0].classList.contains('__tw_ts'), 'and its time hidden');
for (let k = 0; k < 5; k++) pollPage();
assert.equal(box.searched, 1, 'not searched again on each poll');
// What's added is looked at: a time on its own, and one inside a new line.
const lone = time('0:45', box), inner = time('2:10:05', null);
const added = {tagName: 'DIV', classList: classes(), children: [time('hi', null), inner], textContent: 'hi 2:10:05', parentElement: box,
    querySelectorAll: () => [inner], matches: () => true};
inner.parentElement = added;
pageWatchers[pageWatchers.length - 1]([{addedNodes: [lone, added]}]);
assert.ok(lone.classList.contains('__tw_ts'), 'an added time is hidden');
assert.ok(inner.classList.contains('__tw_ts'), 'a time inside an added line is hidden');
assert.ok(!added.classList.contains('__tw_ts'), 'the line itself stays');
// Twitch put up a new chat box (after a seek): it's searched once too.
box = chatBox(time('3:00'));
pollPage();
pollPage();
assert.equal(box.searched, 1);

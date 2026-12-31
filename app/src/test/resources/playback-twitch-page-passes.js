// Twitch's past-stream page, with the real scripts. How often they go over its chat: WebStream.TWITCH_EMOTES_JS
// (argv[2], its last three values in argv[4..6]) goes over a chat list's lines once, as the list is found, and again
// only when it's sent anew (settings changed); WebStream.TWITCH_VOD_POLL_JS (argv[3]) looks for times beside the lines
// once per chat, then only in what's added. Both run every second, so a pass on each poll costs a walk of the whole
// chat each second. With "recording" as argv[7]: a stream that is still going keeps its chat where Sidestream put it.
// With "filter": each poll has the page's filter look for a new list. With "quality": the page's settings menu, which can be slow to come, used by WebStream.TWITCH_QUALITY_JS (argv[8]).
const assert = require('node:assert/strict');
const vm = require('node:vm');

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

/**
 * A page with one video and the chat box {@code box()} gives, as Twitch builds them. {@code set} gets what the script
 * sets on the page, {@code watchers} what each MutationObserver was made with; the page's clock is {@code w.clock}.
 */
function twitchPage(box, video) {
    const set = {}, watchers = [], count = {sets: 0, watching: 0};
    const R = {classList: {add() {}, remove() {}, toggle() {}, contains: () => false},
        style: {setProperty: (k, v) => { set[k] = v; count.sets++; }, removeProperty: k => delete set[k]}};
    const w = {
        document: {documentElement: R, head: {appendChild() {}}, body: {}, getElementById: () => null, createElement: () => ({}),
            querySelector: s => (s === '.video-chat__message-list-wrapper' ? box() : null), querySelectorAll: s => (s === 'video' ? [video] : [])},
        innerWidth: 1920, innerHeight: 1080, getComputedStyle: () => ({}),
        MutationObserver: class { constructor(f) { watchers.push(f); } observe() { count.watching++; } disconnect() { count.watching--; } },
        Date: {now: () => w.clock},
        clock: 1_000_000,
    };
    w.window = w;
    const run = vm.runInNewContext(process.argv[3], w);
    // The page's own chat shown (showChat), nothing read off it; the chat's box as WebStream.twitchVodArgs gives it.
    const poll = (cl, cr, ct, cb, cw, ch, show = true) => JSON.parse(run(true, show, '0', '70vw', cl, cr, ct, cb, cw, ch, '1', '#000', '14px', 'none',
        true, false, null, false, false, 0));
    return {w, set, watchers, count, poll};
}
const aVideo = (duration, currentTime) => ({duration, currentTime, paused: false, ended: false, readyState: 4, muted: false, volume: 1,
    videoWidth: 1920, videoHeight: 1080, controls: false, parentElement: null, classList: {toggle() {}}});
const RIGHT = ['70vw', 'auto', '0', 'auto', '30vw', '100vh'];

function emotePasses() {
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
    const poll = () => vm.runInNewContext('window.__rwFix&&window.__rwFix()', ctx); // as the poll script does (filterRunsWithThePoll)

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
}

function pollPasses() {
    let box = chatBox(time('1:23'));
    const page = twitchPage(() => box, aVideo(22035, 6908)), pageWatchers = page.watchers;
    const pollPage = () => page.poll(...RIGHT);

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
}

/** The page's root is given the places of the video and the chat only when one changed (the size nudges come first). */
function placesSetOnce() {
    const page = twitchPage(() => null, aVideo(22035, 6908));
    for (let k = 0; k < 6; k++) page.poll(...RIGHT);
    assert.equal(page.set['--tw-vh'], '1080px');
    const before = page.count.sets;
    assert.ok(before > 0);
    for (let k = 0; k < 5; k++) page.poll(...RIGHT);
    assert.equal(page.count.sets, before, 'nothing set while nothing changed');
    page.poll('0', 'auto', '0', 'auto', '30vw', '100vh');
    assert.equal(page.set['--tw-cl'], '0', 'a new place is set');
}

/** The chat's watcher (work and a layout for each new line) stops while the chat isn't shown, and starts again with it. */
function hiddenChatNotWatched() {
    const box = chatBox(time('1:23')), page = twitchPage(() => box, aVideo(22035, 6908));
    page.poll(...RIGHT);
    assert.equal(page.count.watching, 1);
    page.poll(...RIGHT, false);
    page.poll(...RIGHT, false);
    assert.equal(page.count.watching, 0, 'hidden: not watched');
    page.poll(...RIGHT);
    assert.equal(page.count.watching, 1, 'shown again');
    assert.equal(box.searched, 2, 'and gone over for what came meanwhile');
}

/** The poll itself runs the page's filter (__rwFix), once each time, also with no chat found, and answers whatever becomes of it. */
function filterRunsWithThePoll() {
    let box = null, ran = 0;
    const page = twitchPage(() => box, aVideo(22035, 6908));
    assert.equal(page.poll(...RIGHT).f, true, 'a page the filter was never sent to');
    page.w.__rwFix = () => { ran++; };
    assert.equal(page.poll(...RIGHT).ch, false, 'no chat on the page');
    assert.equal(ran, 1, 'looked for all the same');
    box = chatBox(time('1:23'));
    assert.equal(page.poll(...RIGHT).ch, true);
    assert.equal(ran, 2);
    page.poll(...RIGHT, false);
    assert.equal(ran, 3, 'its chat drawn by Sidestream');
    page.w.__rwFix = () => { throw new Error('the page changed'); };
    assert.equal(page.poll(...RIGHT).t, 6908, 'the poll still says where the stream is');
}

/** The player's menu: {@code comes} says when its options are there. Which were picked, and how often it was opened. */
function qualityMenu(comes) {
    const timers = [], picked = [], menu = {open: false, opened: 0}, w = {setTimeout: (f, ms) => timers.push([f, ms])};
    const options = ['Auto', '1080p60 (Source)', '720p60', '160p'].map((t, i) => ({id: 'o' + i, t, click: () => picked.push(t)}));
    const button = {click() { menu.open = !menu.open; if (menu.open) menu.opened++; }};
    w.window = w;
    w.document = {
        querySelector: s => s.startsWith('label') ? {textContent: options.find(o => s.includes('"' + o.id + '"')).t}
            : s.includes('settings-button') ? button : !menu.open ? null : s.includes('item-quality') ? {click() {}} : {},
        querySelectorAll: () => (menu.open && comes(menu.opened) ? options : []),
    };
    const run = () => { let n = 0; while (timers.length) { assert.ok(++n < 200, 'it stops trying'); timers.shift()[0](); } };
    return {picked, menu, run, ask: h => vm.runInNewContext(process.argv[8].replace('%d', h).replace(/%%/g, '%'), w)};
}

function quality() {
    // There at once: picked once, and asked for the same again the menu stays shut.
    let m = qualityMenu(() => true);
    m.ask(720); m.run();
    assert.deepEqual(m.picked, ['720p60']);
    assert.equal(m.menu.open, false, 'the menu is closed again');
    m.ask(720); m.run();
    assert.equal(m.menu.opened, 1);
    m.ask(0); m.run();
    assert.deepEqual(m.picked, ['720p60', '1080p60 (Source)'], 'another one is set');
    // Slow to come: looked for again until it's there.
    m = qualityMenu(n => n >= 4);
    m.ask(160); m.run();
    assert.deepEqual(m.picked, ['160p']);
    assert.equal(m.menu.opened, 4);
    // Another one asked for meanwhile: that one, and only that.
    m = qualityMenu(n => n >= 2);
    m.ask(160); m.ask(720); m.run();
    assert.deepEqual(m.picked, ['720p60']);
    // Never there: given up after ten looks, tried anew when asked again.
    m = qualityMenu(n => n > 10);
    m.ask(160); m.run();
    assert.deepEqual([m.menu.opened, m.menu.open, m.picked.length], [10, false, 0]);
    m.ask(160); m.run();
    assert.deepEqual(m.picked, ['160p']);
}

/**
 * A live stream watched from earlier on: its recording keeps growing, and the script asks the page for the messages that
 * came since. The chat stays where it was put, at the sides and in every corner. (The script used to keep the video's
 * time under the name of the chat's top, so the chat started somewhere below the top of the screen.)
 */
function stillRecording() {
    // Where WebStream.twitchVodArgs puts the chat: left, right, top, bottom, width, height.
    const PLACES = {
        'right, beside the video': RIGHT,
        'left, over the video': ['0', 'auto', '0', 'auto', '30vw', '100vh'],
        'top right': ['70vw', 'auto', '0', 'auto', '30vw', '45vh'],
        'top left': ['0', 'auto', '0', 'auto', '30vw', '45vh'],
        'bottom right': ['70vw', 'auto', 'auto', '0', '30vw', '45vh'],
        'bottom left': ['0', 'auto', 'auto', '0', '30vw', '45vh'],
    };

    for (const [name, [cl, cr, ct, cb, cw, ch]] of Object.entries(PLACES)) {
        // What Twitch's chat piece has: the part of the recording its messages cover, and how to ask for another part.
        const asked = [];
        const chatProps = {hasFetchedComments: true, offsetRange: {startSec: 0, endSec: 900}, cursor: {next: ''},
            onUpdateBegan: next => asked.push(next.currentVideoTime)};
        const box = Object.assign(chatBox(), {'__reactFiber$x1': {stateNode: {}, return: {stateNode: null, return: {stateNode: {props: chatProps}, return: null}}}});
        const video = aVideo(1000, 100);
        const p = Object.assign(twitchPage(() => box, video), {asked, video});
        const poll = () => p.poll(cl, cr, ct, cb, cw, ch);
        // Every value Sidestream passed in is the one the page gets: the video's place, the chat's box and its look.
        const placed = why => assert.deepEqual(
            ['vl', 'vw', 'cl', 'cr', 'ct', 'cb', 'cw', 'ch', 'co', 'cbg', 'cfs', 'csh'].map(k => p.set['--tw-' + k]),
            ['0', '70vw', cl, cr, ct, cb, cw, ch, '1', '#000', '14px', 'none'], name + ': ' + why);

        assert.equal(poll().ch, true, name + ': the chat shows');
        placed('as the page opens');
        assert.deepEqual(p.asked, [], 'nothing is asked for while the recording is as long as it was');

        // The stream goes on: the recording is longer now, and the chat already has all there is for where it plays.
        p.video.duration = 1030;
        p.w.clock += 1000;
        poll();
        placed('once the recording has grown');
        assert.deepEqual(p.asked, [], 'the chat covers where it plays');

        // Playback passes the end of what the chat has: the page is asked for the messages from there on.
        p.video.duration = 1060;
        p.video.currentTime = 905;
        p.w.clock += 1000;
        poll();
        placed('while more messages are asked for');
        assert.deepEqual(p.asked, [901], 'from just after what it has');

        // Not again within a few seconds; the chat stays put through every poll.
        for (let k = 0; k < 5; k++) {
            p.video.currentTime += 1;
            p.video.duration += 1;
            p.w.clock += 1000;
            poll();
            placed('on a later poll');
        }
        assert.deepEqual(p.asked, [901], 'one request, not one per poll');

        // Further on, after the pause between requests: from half a minute before where it plays.
        p.video.currentTime = 1000;
        p.w.clock += 9000;
        poll();
        placed('on the next request');
        assert.deepEqual(p.asked, [901, 970]);
    }
}

if (process.argv[7] === 'recording') stillRecording();
else if (process.argv[7] === 'quality') quality();
else if (process.argv[7] === 'filter') filterRunsWithThePoll();
else if (process.argv[7] === 'places') placesSetOnce();
else if (process.argv[7] === 'hidden') hiddenChatNotWatched();
else {
    emotePasses();
    pollPasses();
}

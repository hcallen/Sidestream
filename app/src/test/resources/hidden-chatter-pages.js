// A hidden chatter on the two replay chats that are web pages, run through the app's real scripts: nothing they send
// (a mention of the streamer, a cheer, a sub, a Super Chat) shows, whatever else is switched, and the line readers that
// Chat stats count from still give each of their lines once.
// argv: part, hidden names (as saved), then the part's scripts.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const part = process.argv[3], names = JSON.parse(process.argv[4]), scripts = process.argv.slice(5);
// (argv[2] is the first script, as EmbedTest.runScript passes it)
const first = process.argv[2];

class Node {
    constructor(type, value) { this.nodeType = type; this.nodeValue = value; this.childNodes = []; this.parentNode = null; }
    get parentElement() { return this.parentNode; }
    get children() { return this.childNodes.filter(n => n.nodeType === 1); }
    get firstChild() { return this.childNodes[0] || null; }
    get nextSibling() { const s = this.parentNode ? this.parentNode.childNodes : []; return s[s.indexOf(this) + 1] || null; }
    get textContent() { return this.nodeType === 3 ? this.nodeValue : this.childNodes.map(c => c.textContent).join(''); }
    set textContent(t) { this.childNodes = []; if (t) this.appendChild(text(t)); }
    remove() { const s = this.parentNode && this.parentNode.childNodes; if (s) s.splice(s.indexOf(this), 1); this.parentNode = null; }
    appendChild(n) { return this.insertBefore(n, null); }
    insertBefore(n, ref) {
        if (n.nodeType === 11) { [...n.childNodes].forEach(c => this.insertBefore(c, ref)); return n; }
        n.remove();
        this.childNodes.splice(ref ? this.childNodes.indexOf(ref) : this.childNodes.length, 0, n);
        n.parentNode = this;
        return n;
    }
    contains(n) { for (; n; n = n.parentNode) if (n === this) return true; return false; }
    cloneNode() {
        const c = this.nodeType === 3 ? text(this.nodeValue) : el(this.tagName, this.attrs);
        this.childNodes.forEach(n => c.appendChild(n.cloneNode()));
        return c;
    }
}
/** One simple selector (tag, .class, [attr], [attr=v], [attr*=v]) on one element. */
function simple(e, sel) {
    return (sel.match(/^[\w-]+|\.[\w-]+|#[\w-]+|\[[^\]]+\]/g) || []).every(p => {
        if (p[0] === '.') return (e.attrs.class || '').split(' ').includes(p.slice(1));
        if (p[0] === '#') return e.attrs.id === p.slice(1);
        if (p[0] !== '[') return e.tagName === p.toUpperCase();
        const [, k, star, v] = p.match(/^\[([\w-]+)(?:(\*?)=["']?([^"'\]]*)["']?)?\]$/), has = e.attrs[k];
        return has !== undefined && (v === undefined || (star ? has.includes(v) : has === v));
    });
}
class El extends Node {
    constructor(tag, attrs) {
        super(1);
        this.tagName = tag.toUpperCase(); this.attrs = {...attrs}; this.style = {}; this.src = this.attrs.src || ''; this.alt = this.attrs.alt || '';
        const own = () => (this.attrs.class || '').split(' ').filter(Boolean);
        this.classList = {add: c => { this.attrs.class = [...own(), c].join(' '); }, remove: c => { this.attrs.class = own().filter(x => x !== c).join(' '); },
            contains: c => own().includes(c), toggle() {}};
    }
    get id() { return this.attrs.id || ''; }
    getAttribute(k) { return k in this.attrs ? this.attrs[k] : null; }
    setAttribute(k, v) { this.attrs[k] = v; }
    removeAttribute(k) { delete this.attrs[k]; }
    matches(sel) {
        return sel.split(',').some(one => {
            const path = one.trim().split(/\s+/);
            if (!simple(this, path.pop())) return false;
            let up = this.parentNode;
            for (; path.length && up; up = up.parentNode) if (up.nodeType === 1 && simple(up, path[path.length - 1])) path.pop();
            return !path.length;
        });
    }
    closest(sel) { for (let e = this; e; e = e.parentNode) if (e.nodeType === 1 && e.matches(sel)) return e; return null; }
    querySelectorAll(sel) { return this.children.flatMap(c => [...(c.matches(sel) ? [c] : []), ...c.querySelectorAll(sel)]); }
    querySelector(sel) { return this.querySelectorAll(sel)[0] || null; }
}
const text = t => new Node(3, t);
const el = (tag, attrs = {}, ...kids) => { const e = new El(tag, attrs); kids.forEach(k => e.appendChild(typeof k === 'string' ? text(k) : k)); return e; };

const root = el('html'), watchers = [];
root.style = {setProperty() {}, removeProperty() {}};
const everything = n => [n, ...n.childNodes.flatMap(everything)];
const document = {
    documentElement: root, body: root, head: el('head'), getElementById: () => null,
    querySelector: s => root.querySelector(s), querySelectorAll: s => root.querySelectorAll(s),
    createElement: t => el(t), createTextNode: text, createDocumentFragment: () => new Node(11),
    createTreeWalker: r => { const all = everything(r).slice(1); return {nextNode: () => all.shift() || null}; },
};
const page = {document, innerWidth: 1920, innerHeight: 1080, getComputedStyle: () => ({color: 'rgb(1, 2, 3)'}),
    MutationObserver: class {
        constructor(f) { this.f = f; }
        observe(on) { this.on = on; watchers.push(this); }
        disconnect() { watchers.splice(watchers.indexOf(this), 1); }
    }};
page.window = page;
/** A row the page adds: whoever watches that list is told. */
function add(list, row) {
    list.appendChild(row);
    [...watchers].forEach(w => { if (w.on === list || w.on === root) w.f([{target: list, addedNodes: [row]}]); });
}

/** Twitch's replay chat with the app's script on it. {@code replies}: replies to hidden chatters are hidden too (the setting's default). */
function twitchPage() {
    const [poll, subRe, subs, noticeRe] = scripts;
    const line = (user, ...said) => el('li', {}, el('span', {class: 'chat-author__display-name'}, user),
        el('div', {class: 'video-chat__message'}, ...said));
    const words = t => el('span', {class: 'text-fragment'}, t);
    const theirs = () => [
        line('TrollName', el('span', {class: 'mention-fragment'}, '@DemoStreamer'), words(' look at me')),
        line('TrollName', words('Cheer100 take it')),
        line('TrollName', words('Cheer5')),
        line('TrollName', words('TrollName subscribed at Tier 1.')),
        line('TrollName', words('Kappa')),
        line('TROLLNAME', words('!hello')),
    ];
    const chat = (...rows) => el('ul', {}, ...rows);
    const box = el('div', {class: 'video-chat__message-list-wrapper'});
    root.appendChild(box);
    const send = (users, hide, bots, nosup, replies = true) => {
        const args = [JSON.stringify({Kappa: 'https://e/kappa'}), hide, bots, '["nightbot"]', JSON.stringify(users), nosup, '["Cheer"]',
            '"1 Bit"', '"%s Bits"', subRe, subs, noticeRe, replies];
        vm.runInNewContext(first.replace(/%%|%s/g, m => (m === '%%' ? '%' : args.shift())), page);
    };
    const raw = () => JSON.parse(vm.runInNewContext(poll, page)(true, true, '0', '70vw', '70vw', 'auto', '0', 'auto', '30vw', '100vh', '1',
        '#000', '14px', 'none', true, false, null, true, false, 0)).ms;
    const read = () => raw().map(m => m.u + ': ' + m.p.map(p => p[1]).join(''));
    const shown = list => list.children.filter(l => l.style.display !== 'none').map(l => l.children[0].textContent);
    return {line, words, theirs, chat, box, send, read, raw, shown};
}

function twitch() {
    const {line, words, theirs, chat, box, send, read, shown} = twitchPage();
    let list = chat(...theirs(), line('RiverAtlas', words('hi @DemoStreamer')));
    box.appendChild(list);
    send(names, false, false, false);
    assert.deepEqual(shown(list), ['RiverAtlas'], 'only the other chatter is left');
    // Chat stats: read off the page all the same, once each, in Twitch's own words.
    const said = ['TrollName: @DemoStreamer look at me', 'TrollName: Cheer100 take it', 'TrollName: Cheer5',
        'TrollName: TrollName subscribed at Tier 1.', 'TrollName: Kappa', 'TROLLNAME: !hello'];
    assert.deepEqual(read(), [...said, 'RiverAtlas: hi @DemoStreamer'], 'hidden lines are counted');
    // Every mix of the other filters, sent again over the same lines: still gone, and never read twice.
    for (let mix = 0; mix < 8; mix++) {
        send(names, !!(mix & 1), !!(mix & 2), !!(mix & 4));
        assert.deepEqual(shown(list), ['RiverAtlas'], 'filters ' + mix);
        assert.deepEqual(read(), [], 'counted once');
    }
    send(names, false, false, false);
    // Said later: hidden as they come, and counted.
    theirs().forEach(l => add(list, l));
    assert.deepEqual(shown(list), ['RiverAtlas']);
    assert.deepEqual(read(), said);
    // After a seek Twitch puts up another list: gone from it as it comes (the chat box's watcher sees it, no poll
    // in between), and from what's added then.
    list.remove();
    box.appendChild(list = chat(...theirs()));
    const boxWatchers = watchers.filter(w => w.on === box);
    assert.equal(boxWatchers.length, 1, 'the page watches its chat box');
    boxWatchers[0].f([{target: box, addedNodes: [list]}]);
    assert.deepEqual(shown(list), [], 'the new list, before any poll');
    add(list, theirs()[0]);
    assert.deepEqual(shown(list), []);
    // A name in other letters: hidden by the login Twitch gives beside it, in either of the two places it gives it.
    send(['river_jp'], false, false, false);
    const intl = (attrs, ...more) => el('li', {}, el('span', {class: 'chat-author__display-name', ...attrs}, '\u30ea\u30d0\u30fc'), ...more,
        el('div', {class: 'video-chat__message'}, words('hello')));
    add(list, intl({'data-a-user': 'River_JP'}));
    add(list, intl({}, el('span', {class: 'chat-author__intl-login'}, ' (river_jp)')));
    add(list, intl({'data-a-user': 'someone_else'}));
    assert.deepEqual(shown(list).slice(-1), ['\u30ea\u30d0\u30fc'], 'only the one with another login shows');
    assert.equal(shown(list).length, 8, 'and the others are back: they are not on this list');
    list.children.slice(-3).forEach(l => l.remove());
    send(names, false, false, false);
    // Shown again: all of it is back.
    send([], false, false, false);
    assert.equal(shown(list).length, 7);
}

/** An answer is a line that starts with "@name": gone with a hidden chatter while replies are hidden too, read for Chat stats all the same. */
function twitchReplies() {
    const {line, words, chat, box, send, read, raw, shown} = twitchPage();
    const at = n => el('span', {class: 'mention-fragment'}, '@' + n);
    const emote = () => el('img', {class: 'chat-line__message--emote', alt: 'LUL', src: 'https://e/lul'});
    const stays = ['MossyOwl', 'HazelWren', 'AlderPond', 'BirchLane'];
    const about = ['RiverAtlas', 'CometKid', 'PineFern', 'FernGully', 'BrookTrout', 'ElmHollow', 'WillowTarn', 'JuniperBay', 'SorrelGlen', 'LarchMoor'];
    const rows = () => [
        line('RiverAtlas', at('TrollName'), words(' calm down')),         // answers them
        line('CometKid', words(' '), at('TROLLNAME'), words(' Kappa')),   // however the name is written, a space before it
        line('MossyOwl', at('RiverAtlas'), words(' well said')),          // answers someone else
        line('PineFern', words('hi '), at('TrollName')),                  // names them further on
        line('FernGully', words('Kappa '), at('TrollName'), words(' lol')), // after an emote word (a picture once the words load)
        line('BrookTrout', emote(), at('TrollName'), words(' lol')),      // after Twitch's own emote
        line('ElmHollow', words('Cheer100 '), at('TrollName'), words(' take it')), // after a cheer (taken out of the line)
        line('WillowTarn', words('ok @trollname, enough')),               // in plain words, a comma after it
        line('JuniperBay', at('CometKid'), words(' and '), at('TrollName')), // the second of two names
        line('SorrelGlen', words('@trollname\u2019s right')),              // a phone keyboard's apostrophe after it
        line('LarchMoor', words('hey @trollname\ud83d\udc4b')),            // an emoji right after it
        line('HazelWren', at('TrollNameFan'), words(' hello')),           // a longer name: someone else
        line('AlderPond', words('write to owl@trollname today')),         // an address, not a mention
        line('BirchLane', words('trollname is here')),                    // the bare word
        line('TrollName', words('hello')),
    ];
    const list = chat(...rows());
    box.appendChild(list);
    send(names, false, false, false);
    assert.deepEqual(shown(list), stays, 'what answers or mentions them is gone with their own line');
    // The line reader (several streams: Sidestream draws these lines) hands over the words; the app finds the names in them.
    const readNow = raw();
    assert.equal(readNow.length, 15, 'all read for Chat stats');
    assert.ok(readNow.every(m => !('r' in m)) && readNow[3].p.map(p => p[1]).join('').includes('@TrollName'));
    rows().forEach(l => add(list, l)); // said later
    assert.deepEqual(shown(list), [...stays, ...stays]);
    assert.equal(read().length, 15, 'all still read for Chat stats');
    send(names, false, false, false, false); // the switch off: they show, their own lines do not
    assert.deepEqual(shown(list).filter(n => !stays.includes(n)), [...about, ...about]);
    send(names, false, false, false, true);
    assert.equal(shown(list).length, 8, 'on again');
    send([], false, false, false, true); // nobody hidden: everything shows
    assert.equal(shown(list).length, 30);
    assert.deepEqual(read(), [], 'nothing read twice');
    // A name in other letters and its login, learnt from a line they wrote: what answers or mentions either goes when the other is hidden.
    const jp = '\u30ea\u30d0\u30fc';
    add(list, el('li', {}, el('span', {class: 'chat-author__display-name', 'data-a-user': 'River_JP'}, jp), el('div', {class: 'video-chat__message'}, words('hello'))));
    add(list, line('OakMoss', at('river_jp'), words(' welcome')));
    add(list, line('AshGrove', words('welcome '), at(jp)));
    assert.deepEqual(raw().map(m => [m.u, m.l]), [[jp, 'river_jp'], ['OakMoss', ''], ['AshGrove', '']], 'the reader gives the login too');
    send([jp], false, false, false, true);
    assert.equal(shown(list).length, 30, 'hidden by the name: the answer written to the login goes too');
    assert.ok(!shown(list).some(n => [jp, 'OakMoss', 'AshGrove'].includes(n)));
    send(['river_jp'], false, false, false, true);
    assert.equal(shown(list).length, 30, 'hidden by the login: the mention of the name goes too');
    send(['river_jp'], false, false, false, false);
    assert.deepEqual(shown(list).slice(-2), ['OakMoss', 'AshGrove'], 'the switch off');
}

const YT = {
    text: 'yt-live-chat-text-message-renderer', paid: 'yt-live-chat-paid-message-renderer', sticker: 'yt-live-chat-paid-sticker-renderer',
    member: 'yt-live-chat-membership-item-renderer', gift: 'ytd-sponsorships-live-chat-gift-purchase-announcement-renderer',
};
let ids = 0;
const row = (kind, user, said, amount) => el(YT[kind], {id: 'r' + ids++}, el('span', {id: 'author-name'}, user),
    ...(said ? [el('span', {id: 'message'}, said)] : []), ...(amount ? [el('span', {id: 'purchase-amount'}, amount)] : []));
const theirRows = () => [row('text', '@TrollName', '@DemoStreamer look at me'), row('paid', '@TrollName', 'hi @DemoStreamer', '$5.00'),
    row('paid', '@TrollName', '', '$2.00'), row('sticker', '@TrollName', '', '$1.00'), row('member', '@TrollName', 'a year already'),
    row('member', '@TrollName'), row('gift', '@TrollName')];
const rowHidden = r => 'data-rw-hidden' in r.attrs;
const filter = (users, nosup, replies = true) => vm.runInNewContext(first + '(' + JSON.stringify(users) + ',' + nosup + ',' + replies + ')', page);
/** A row that answers {@code to}, as YouTube marks it: a button with a message icon, titled with who it is for. */
const answer = (r, to, icon = 'MESSAGE') => { r.data = {beforeContentButtons: [{buttonViewModel: {iconName: icon, title: to}}]}; return r; };

function youtube() {
    const list = el('div', {id: 'items'}, ...theirRows(), row('text', '@RiverAtlas', 'hi @DemoStreamer'));
    root.appendChild(list);
    root.appendChild(el('yt-live-chat-item-list-renderer'));
    const read = () => JSON.parse(vm.runInNewContext(scripts[0], page)).o.map(m => m.u + ' ' + (m.k || (m.paid ? 'paid' : 'text')) + ' ' + m.a);
    const left = () => list.children.filter(r => !rowHidden(r)).map(r => r.children[0].textContent);
    filter(names, false);
    assert.deepEqual(left(), ['@RiverAtlas'], 'only the other chatter is left');
    const counted = ['@TrollName text ', '@TrollName paid $5.00', '@TrollName paid $2.00', '@RiverAtlas text ',
        '@TrollName sticker $1.00', '@TrollName member ', '@TrollName member ', '@TrollName gift '];
    assert.deepEqual(read(), counted, 'hidden rows are counted');
    for (const nosup of [true, false, true]) {
        filter(names, nosup);
        assert.deepEqual(left(), ['@RiverAtlas']);
        assert.deepEqual(read(), [], 'counted once');
    }
    theirRows().forEach(r => add(list, r)); // said later
    assert.deepEqual(left(), ['@RiverAtlas']);
    assert.equal(read().length, 7);
    // YouTube puts another chatter's words in a row it already has, then theirs in another one.
    const again = list.children[0], other = list.children.find(r => r.textContent.includes('@RiverAtlas'));
    const rename = (r, to) => {
        const name = r.children[0].firstChild;
        name.nodeValue = to;
        [...watchers].forEach(w => w.f([{target: name, addedNodes: []}]));
    };
    rename(again, '@CometKid');
    rename(other, '@TrollName');
    assert.deepEqual(left(), ['@CometKid']);
    filter([], false);
    assert.equal(left().length, list.children.length, 'shown again');
}

/** A row that answers or @mentions a hidden chatter goes with them while the switch is on; it is read for Chat stats either way. */
function youtubeReplies() {
    const stays = ['@MossyOwl', '@PineFern', '@HazelWren', '@AlderPond', '@ElmHollow'], about = ['@RiverAtlas', '@CometKid', '@BirchLane', '@WillowTarn', '@JuniperBay', '@SorrelGlen', '@LarchMoor'];
    const rows = () => [answer(row('text', '@RiverAtlas', 'calm down'), '@TrollName'), answer(row('paid', '@CometKid', 'easy now', '$5.00'), '@trollname'),
        answer(row('text', '@MossyOwl', 'well said'), '@RiverAtlas'), answer(row('text', '@PineFern', 'look'), '@TrollName', 'HEART'),
        row('text', '@BirchLane', 'hi @TrollName'), row('paid', '@WillowTarn', 'enough, @trollname.', '$2.00'), row('text', '@JuniperBay', 'hi @CometKid and @TrollName'),
        row('text', '@SorrelGlen', '@trollname\u2019s right'), row('text', '@LarchMoor', 'ok @trollname\u2026'),
        row('text', '@HazelWren', 'hi @TrollNameFan'), row('text', '@AlderPond', 'write to owl@trollname today'), row('text', '@ElmHollow', 'trollname is here'),
        row('text', '@TrollName', 'hello')];
    const list = el('div', {id: 'items'}, ...rows());
    root.appendChild(list);
    root.appendChild(el('yt-live-chat-item-list-renderer'));
    const left = () => list.children.filter(r => !rowHidden(r)).map(r => r.children[0].textContent);
    filter(names, false);
    assert.deepEqual(left(), stays, 'what answers or mentions them is gone with their own row');
    filter(names, true); // support not shown: a hidden Super Chat is not drawn as a plain message either
    assert.deepEqual(list.children.filter(r => rowHidden(r) && 'data-rw-plain' in r.attrs), []);
    rows().forEach(r => add(list, r)); // said later
    assert.deepEqual(left(), [...stays, ...stays]);
    filter(names, false, false); // the switch off: they show, their own rows do not
    assert.deepEqual(left().filter(n => !stays.includes(n)), [...about, ...about]);
    filter(names, false, true);
    assert.equal(left().length, 10, 'on again');
    filter([], false, true);
    assert.equal(left().length, 26, 'nobody hidden');
}

/** The page's style draws [data-rw-plain] as a block after it hides [data-rw-hidden], equally strong: a row with both shows. */
function youtubePlain() {
    const list = el('div', {id: 'items'}, ...theirRows(), row('paid', '@RiverAtlas', 'thanks', '$3.00'));
    root.appendChild(list);
    filter(names, true);
    theirRows().forEach(r => add(list, r));
    const both = list.children.filter(r => rowHidden(r) && 'data-rw-plain' in r.attrs).map(r => r.tagName.toLowerCase());
    assert.deepEqual(both, [], 'hidden rows drawn all the same');
    assert.equal(list.children.filter(r => 'data-rw-plain' in r.attrs).length, 1, "another chatter's Super Chat is still drawn plain");
}

/** YouTube fills a row in several steps, told of all at once: the row is checked once for them, a new row beside it too. */
function youtubeOnce() {
    const list = el('div', {id: 'items'}, row('text', '@RiverAtlas', 'hi'));
    root.appendChild(list);
    filter(names, false);
    const looks = r => { const q = r.querySelector.bind(r); r.looked = 0; r.querySelector = s => { if (s === '#author-name') r.looked++; return q(s); }; return r; };
    const old = looks(list.children[0]), fresh = looks(row('text', '@TrollName', 'hello'));
    old.children[0].firstChild.nodeValue = '@TrollName';
    list.appendChild(fresh);
    watchers[0].f([{target: list, addedNodes: [fresh]}, {target: old.children[0].firstChild, addedNodes: []},
        ...[old, fresh].flatMap(r => r.children.map(c => ({target: r, addedNodes: [c]})))]);
    assert.deepEqual([old, fresh].map(rowHidden), [true, true]);
    assert.deepEqual([old.looked, fresh.looked], [1, 1], 'each checked once');
}
({twitch, twitchReplies, youtube, youtubeReplies, youtubePlain, youtubeOnce})[part]();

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

function twitch() {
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
    const send = (users, hide, bots, nosup) => {
        const args = [JSON.stringify({Kappa: 'https://e/kappa'}), hide, bots, '["nightbot"]', JSON.stringify(users), nosup, '["Cheer"]',
            '"1 Bit"', '"%s Bits"', subRe, subs, noticeRe];
        vm.runInNewContext(first.replace(/%%|%s/g, m => (m === '%%' ? '%' : args.shift())), page);
    };
    const read = () => JSON.parse(vm.runInNewContext(poll, page)(true, true, '0', '70vw', '70vw', 'auto', '0', 'auto', '30vw', '100vh', '1',
        '#000', '14px', 'none', true, false, null, true, false, 0)).ms.map(m => m.u + ': ' + m.p.map(p => p[1]).join(''));
    const shown = list => list.children.filter(l => l.style.display !== 'none').map(l => l.children[0].textContent);

    let list = chat(...theirs(), line('RiverAtlas', words('hi @TrollName')));
    box.appendChild(list);
    send(names, false, false, false);
    assert.deepEqual(shown(list), ['RiverAtlas'], 'only the other chatter is left');
    // Chat stats: read off the page all the same, once each, in Twitch's own words.
    const said = ['TrollName: @DemoStreamer look at me', 'TrollName: Cheer100 take it', 'TrollName: Cheer5',
        'TrollName: TrollName subscribed at Tier 1.', 'TrollName: Kappa', 'TROLLNAME: !hello'];
    assert.deepEqual(read(), [...said, 'RiverAtlas: hi @TrollName'], 'hidden lines are counted');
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
const filter = (users, nosup) => vm.runInNewContext(first + '(' + JSON.stringify(users) + ',' + nosup + ')', page);

function youtube() {
    const list = el('div', {id: 'items'}, ...theirRows(), row('text', '@RiverAtlas', 'hi @TrollName'));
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
({twitch, youtube, youtubePlain})[part]();

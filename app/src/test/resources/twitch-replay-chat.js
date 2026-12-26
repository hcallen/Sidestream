// WebStream.TWITCH_EMOTES_JS on Twitch's past-stream chat: cheers become "💎 N Bits", support hides with support off,
// emote-only lines and bots hide when asked, and only the channel's cheer names count as cheers.
const assert = require('node:assert/strict');

class Node {
    constructor(type) { this.nodeType = type; this.parentNode = null; this.childNodes = []; }
    get children() { return this.childNodes.filter(n => n.nodeType === 1); }
    appendChild(n) {
        if (n.nodeType === 11) { [...n.childNodes].forEach(c => this.appendChild(c)); return n; }
        if (n.parentNode) n.remove();
        n.parentNode = this; this.childNodes.push(n); return n;
    }
    insertBefore(n, ref) {
        if (n.parentNode) n.remove();
        n.parentNode = this; this.childNodes.splice(this.childNodes.indexOf(ref), 0, n); return n;
    }
    remove() { if (this.parentNode) { const p = this.parentNode; p.childNodes.splice(p.childNodes.indexOf(this), 1); this.parentNode = null; } }
    get textContent() { return this.nodeType === 3 ? this.nodeValue : this.childNodes.map(c => c.textContent).join(''); }
    set textContent(t) { if (this.nodeType === 3) { this.nodeValue = t; return; } this.childNodes = []; if (t) this.appendChild(text(t)); }
}
class Text extends Node {
    constructor(t) { super(3); this.nodeValue = t; }
    cloneNode() { return new Text(this.nodeValue); }
}
class El extends Node {
    constructor(tag, cls = '', attrs = {}) { super(1); this.tagName = tag.toUpperCase(); this.className = cls; this.attrs = attrs; this.style = {}; this.src = attrs.src || ''; }
    matches(sel) {
        return sel.split(',').some(s => {
            s = s.trim();
            if (s.startsWith('.')) return this.className.split(' ').includes(s.slice(1));
            const a = s.match(/^\[([\w-]+)=([\w-]+)\]$/);
            if (a) return this.attrs[a[1]] === a[2];
            return this.tagName === s.toUpperCase();
        });
    }
    querySelectorAll(sel) {
        const out = [];
        const walk = n => n.children.forEach(c => { if (c.matches(sel)) out.push(c); walk(c); });
        walk(this);
        return out;
    }
    querySelector(sel) { return this.querySelectorAll(sel)[0] || null; }
    cloneNode() {
        const c = new El(this.tagName, this.className, {...this.attrs});
        this.childNodes.forEach(n => c.appendChild(n.cloneNode(true)));
        return c;
    }
}
const text = t => new Text(t);
const el = (tag, cls, kids = [], attrs) => { const e = new El(tag, cls, attrs); kids.forEach(k => e.appendChild(k)); return e; };

/** One chat line as Twitch writes it: the name, then the message's fragments. */
function line(user, ...fragments) {
    return el('li', '', [
        el('span', 'chat-author__display-name', [text(user)], {'data-a-target': 'chat-message-username'}),
        el('div', 'video-chat__message', fragments.map(f => el('span', 'text-fragment', [text(f)]))),
    ]);
}
const ul = el('ul', '');
const lines = {
    cheerWithWords: line('GraniteFox', 'Cheer100 take it'),
    cheerAlone: line('StillHarvest', 'Cheer1'),
    subNotice: line('AmberCanoe', 'AmberCanoe subscribed at Tier 2.'),
    // A resub worded as a real past-stream page wrote it (name made up), and a gift worded another way.
    resubNotice: line('MossyLantern', 'MossyLantern subscribed with Prime. They\'ve subscribed for 5 months, currently on a 3 month streak!'),
    giftNotice: line('QuietHarbor', 'QuietHarbor gifted a Tier 1 sub to PineWarbler!'),
    emoteOnly: line('OakAndEmber', 'Kappa'),
    bot: line('Nightbot', 'hello there'),
    otherName: line('CedarLoop', 'Party100 nice'),
    plain: line('RiverAtlas', 'good game'),
    ownName: line('BirchKite', 'BirchKite is here, good game'), // starts with their own name, but only chatting
    // Words every JavaScript object has something under: they're words, not emotes.
    objectWords: line('TealOrchard', 'constructor toString valueOf hasOwnProperty __proto__'),
};
Object.values(lines).forEach(l => ul.appendChild(l));
const document = {
    querySelector: s => (s.includes(' ul') ? ul : null),
    createElement: t => new El(t),
    createTextNode: t => text(t),
    createDocumentFragment: () => new Node(11),
};
const ctx = {window: {}, document, MutationObserver: class { observe() {} }};

// The script is a format string: fill its twelve %s as WebStream.sendTwitchEmotes does.
function run(o) {
    // Until the words are loaded it sends null for them, and no cheer names.
    const args = [o.early ? 'null' : JSON.stringify({Kappa: 'https://e/kappa', ...o.words}), o.hide, o.bots, JSON.stringify(['nightbot']),
        JSON.stringify(o.users || []), o.nosup, JSON.stringify(o.early ? [] : ['Cheer']), JSON.stringify('💎 1 Bit'), JSON.stringify('💎 %s Bits'), process.argv[3], process.argv[4], process.argv[5], true];
    let js = process.argv[2], i = 0;
    js = js.replace(/%%|%s/g, m => (m === '%%' ? '%' : args[i++])); // as Java's String.format reads it
    assert.equal(i, 13, 'thirteen values');
    return require('node:vm').runInNewContext(js, ctx);
}
const shown = l => l.style.display !== 'none';
const said = l => l.querySelector('.video-chat__message').querySelectorAll('.text-fragment').map(f => f.textContent).join('');

assert.equal(run({hide: false, bots: false, nosup: false}), true);
// Cheers: the code leaves the words, and the amount shows as Bits on its own line above them (never run into them).
assert.equal(lines.cheerWithWords.__rwBits.textContent, '💎 100 Bits');
assert.equal(lines.cheerWithWords.__rwBits.style.display, 'block');
assert.equal(said(lines.cheerWithWords), 'take it');
assert.equal(lines.cheerAlone.__rwBits.textContent, '💎 1 Bit');
assert.equal(lines.cheerAlone.__rwOnly, false, 'a cheer is support, never emote-only');
// Only the channel's cheer names are cheers.
assert.equal(lines.otherName.__rwBits, undefined);
assert.equal(said(lines.otherName), 'Party100 nice');
// Sub lines say it as live chat does, with Chat stats' icons, the name only once: "⭐ Subscribed · 🥈 Tier 2",
// "🔁 Resubscribed · 5 months · 👑 Prime";
// one written another way loses only the repeated name.
assert.equal(said(lines.subNotice), '\u200b⭐\u00a0Subscribed · 🥈\u00a0Tier\u00a02'); // may wrap before the label and between pieces, never inside one
assert.equal(said(lines.resubNotice), '\u200b🔁\u00a0Resubscribed · 5\u00a0months · 👑\u00a0Prime');
assert.equal(said(lines.giftNotice), '\u200bgifted a Tier 1 sub to PineWarbler!');
assert.ok(lines.resubNotice.__rwSup && lines.giftNotice.__rwSup, 'sub lines are support');
assert.ok(!lines.ownName.__rwSup, 'saying your own name first is chatting, not support');
// Lines the page rewrites keep Twitch's own words for the line reader (multi-view), which counts them as support from those.
assert.equal(lines.subNotice.__rwRaw.textContent, 'AmberCanoe subscribed at Tier 2.');
assert.ok(lines.resubNotice.__rwRaw.textContent.includes("They've subscribed for 5 months"));
assert.ok(lines.cheerWithWords.__rwRaw.textContent.includes('Cheer100 take it'));
assert.equal(lines.plain.__rwRaw, undefined, 'a line left as it was keeps no copy');
assert.equal(lines.ownName.__rwRaw, undefined);
assert.equal(said(lines.ownName), 'BirchKite is here, good game');
// Emote words become pictures; a line of nothing else is emote-only.
assert.equal(lines.emoteOnly.querySelectorAll('img').length, 1);
assert.equal(lines.emoteOnly.__rwOnly, true);
assert.equal(lines.objectWords.querySelectorAll('img').length, 0, 'no picture for a word that only JavaScript knows');
assert.equal(said(lines.objectWords), 'constructor toString valueOf hasOwnProperty __proto__');
assert.ok(!lines.objectWords.__rwOnly);
assert.ok(Object.values(lines).every(shown), 'nothing hidden while nothing is asked');

run({hide: true, bots: true, nosup: true});
// Support off: a cheer with words keeps its words but loses its label; support alone and sub notices go.
assert.ok(shown(lines.cheerWithWords));
assert.equal(lines.cheerWithWords.__rwBits.style.display, 'none');
assert.ok(!shown(lines.cheerAlone));
assert.ok(!shown(lines.subNotice) && !shown(lines.resubNotice) && !shown(lines.giftNotice));
assert.ok(!shown(lines.emoteOnly));
assert.ok(!shown(lines.bot));
assert.ok(shown(lines.plain) && shown(lines.otherName) && shown(lines.ownName));

run({hide: false, bots: false, nosup: false}); // switched back: everything again, labels too, still on their own line
assert.ok(Object.values(lines).every(shown));
assert.equal(lines.cheerWithWords.__rwBits.style.display, 'block');

// Hidden chatters: typed "@RiverAtlas, TROLLNAME", sent as the app saves them (argv[6]).
const typed = JSON.parse(process.argv[6]);
run({hide: false, bots: false, nosup: false, users: typed});
assert.deepEqual(Object.keys(lines).filter(k => !shown(lines[k])), ['plain'], 'only the hidden chatter goes');
run({hide: false, bots: false, nosup: false});
assert.ok(shown(lines.plain), 'and is back when shown again');

// The page before the emote words are loaded: chatters, bots and subs are hidden all the same.
ul.childNodes = [];
const early = {
    troll: line(' @TrollName ', 'Kappa hello'),
    emote: line('OakAndEmber', 'Kappa'),
    bot: line('Nightbot', 'hello there'),
    sub: line('AmberCanoe', 'AmberCanoe subscribed at Tier 2.'),
    cheer: line('StillHarvest', 'Cheer100 take it'),
};
Object.values(early).forEach(l => ul.appendChild(l));
const hiddenEarly = () => Object.keys(early).filter(k => !shown(early[k]));
run({early: true, hide: true, bots: true, nosup: true, users: typed});
assert.deepEqual(hiddenEarly(), ['troll', 'bot', 'sub']);
assert.equal(early.emote.querySelectorAll('img').length, 0, 'no words yet');
// The words come: the lines already there get their emotes and cheers, and what depends on those is hidden too.
run({hide: true, bots: true, nosup: true, users: typed, words: {Tier: 'https://e/tier'}});
assert.deepEqual(hiddenEarly(), ['troll', 'emote', 'bot', 'sub']);
assert.equal(early.emote.querySelectorAll('img').length, 1);
assert.equal(early.troll.querySelectorAll('img').length, 1);
assert.equal(early.cheer.__rwBits.textContent, '💎 100 Bits');
assert.equal(said(early.sub), '\u200b⭐\u00a0Subscribed · 🥈\u00a0Tier\u00a02', "a sub line keeps Sidestream's words: no emote put in them");
assert.ok(early.sub.__rwSup);
// Sent again later (settings changed): a line that has had the words isn't worked through again, even for another word.
run({hide: false, bots: false, nosup: false, words: {hello: 'https://e/hello'}});
assert.deepEqual(hiddenEarly(), []);
assert.deepEqual(early.troll.querySelectorAll('img').map(i => i.alt), ['Kappa']);
assert.equal(early.emote.querySelectorAll('img').length, 1);
assert.equal(early.cheer.querySelector('.video-chat__message').childNodes.length, 2, 'one Bits label');

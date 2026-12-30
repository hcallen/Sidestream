// The website's settings (argv: the page) are drawn for the section that is open only, and the tabs made for other
// services than those shown now are loaded again; showing something on the TV loads no list.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const html = process.argv[2];
const src = html.slice(html.lastIndexOf('<script>') + 8, html.lastIndexOf('</script>')).replace("'{{MADE}}'", "'KICK true false'").replace(/\{\{[A-Z_]+\}\}/g, '0').replace(/\{\{j:([^}]*)\}\}/g, (m, w) => w.replace(/[\\']/g, '\\$&'));
const line = start => { const i = src.indexOf(start); assert.ok(i >= 0, start); return src.slice(i, src.indexOf('\n', i)); };
const until = (from, to) => { const i = src.indexOf(from), j = src.indexOf(to, i); assert.ok(i >= 0 && j > i, from); return src.slice(i, j); };
const writes = {}, els = {savedAt: null}, asked = [];
const $ = id => id in els ? els[id] : (els[id] = {set innerHTML(v) { (writes[id] = writes[id] || []).push(v); if (id === 'sAll') boxes.forEach(b => b.value = b.defaultValue); }, contains: () => false, querySelectorAll: () => [],
    classList: {contains: c => id === 'toast' && toast}, get open() { return id === 'ask' && question; }, hidden: false});
let reloads = 0, toast = false, question = false, answer = null, reply = 'Opening';
const box = {id: 'si_hidden', type: 'text', value: '', defaultValue: '', dataset: {}}, file = {id: 'imp', type: 'file', files: []}, boxes = [box];
els.si_hidden = box;
const location = {hash: '#chat', reload() { reloads++; }};
let scrolled = 0;
const document = {activeElement: null, querySelector: q => q === 'aside' ? {offsetHeight: 90} : null, querySelectorAll: q => q.startsWith('#sAll') ? boxes : q.includes('input') ? [box, file] : []};
const page = {$, document, location, K: '', itemS: i => '<' + i.id + '>', noteS: t => t, esc: t => String(t), sGroup: 'chat', fsel: {}, innerHeight: 700, sending: 0, loads: 0, loadF() { page.loads++; }, say() {}, lost(e) { throw e; },
    fetch: (u, o) => { asked.push([u, o && o.method]); return Promise.resolve({ok: true, text: async () => reply, json: async () => answer}); }};
vm.runInNewContext([until("function cardsS(", "function renderS("), until("var MADE=", "function unhideS("), line('function loadS('), until('function saveS(', 'function say('), until('function unsaved(', "var nowKey="), until('function loadHist(', '// Asks first'), until('function hold(', 'function histDo('), line('function loadPart('), line('function go('), line('function onTv(')].join('\n').replace(/^\/\/.*$/gm, ''), page);
const o = made => ({made, sections: [], groups: [{id: 'chat', title: 'Chat', items: [{id: 'bots'}]}, {id: 'watching', title: 'Playback', items: [{id: 'captions'}]}, {id: 'channels', items: []}]});

page.renderS(o('KICK true false'));
assert.deepEqual(writes.sAll, ['<div class=card><bots></div>']); // this section's, and no other's
page.sGroup = null; // Following, Add channels, History, About: no section is drawn behind them
location.hash = '#history';
page.renderS(o('KICK true false'));
assert.equal(writes.sAll.length, 1);

const settle = () => new Promise(done => setTimeout(done, 5));
const load = async made => { answer = o(made); page.loadS(); await settle(); };
(async () => {
    // Kick turned off meanwhile: Services itself goes on, and the tabs with a box for each service are loaded again.
    page.renderS(o(' true false')); // a setting saved on such a tab: it says so, and nothing is loaded again under it
    await load(' true false');
    assert.equal(reloads, 0);
    for (const tab of ['#channels', '#addcategories', '#following']) { location.hash = tab; await load(' true false'); }
    assert.equal(reloads, 3);
    // Not while something there would be lost: typed, ticked, on its way, still to be undone, asked, or a file chosen.
    const kept = async (what, set, unset) => { set(); await load(' true false'); assert.equal(reloads, 3, what); unset(); };
    await kept('typed', () => box.value = 'half a na', () => box.value = '');
    await kept('ticked', () => page.fsel['kick:a'] = 1, () => page.fsel = {});
    await kept('on its way', () => page.sending = 1, () => page.sending = 0);
    await kept('to undo', () => toast = true, () => toast = false);
    await kept('asked', () => question = true, () => question = false);
    await kept('a file', () => file.files = ['f'], () => file.files = []);
    await load('KICK true false'); // nothing changed
    assert.equal(reloads, 3);
    await load(' true false');
    assert.equal(reloads, 4);

    // The TV's code for the saved chat stats: down to them once they are there, and only that once.
    const saved = els.savedAt = {style: {}, scrollIntoView() { scrolled++; }};
    reply = '<list>';
    page.TOSAVED = true;
    page.loadHist();
    assert.equal(scrolled, 0, 'not before they are there');
    await settle();
    assert.deepEqual(writes.histBody, ['<list>']);
    assert.equal(scrolled, 1);
    assert.equal(saved.open, true);
    assert.equal(saved.style.scrollMarginTop, '98px'); // below a phone's menu bar
    page.loadHist();
    await settle();
    assert.equal(scrolled, 1);
    els.savedAt = null; // none saved
    page.TOSAVED = true;
    page.loadHist();
    await settle();
    assert.equal(page.TOSAVED, false);
    reply = 'Opening';

    // A name half typed in Chat is still there after a switch beside it was pressed.
    location.hash = '#chat';
    page.sGroup = 'chat';
    box.value = 'mossy';
    page.renderS(o('KICK true false'));
    assert.equal(writes.sAll.length, 2);
    assert.equal(box.value, 'mossy');

    // The box being typed in stays where it is while all around it is drawn anew: taken out, a phone would close its keyboard.
    let drawnNow = 0;
    const node = (tag, kids, more) => { const n = {tag, kids: [], parentNode: null, drawn: drawnNow, dataset: {}, ...more,
        get firstChild() { return n.kids[0] || null; }, get lastChild() { return n.kids[n.kids.length - 1] || null; },
        get nextSibling() { return n.parentNode.kids[n.parentNode.kids.indexOf(n) + 1] || null; },
        removeChild(x) { assert.equal(x.parentNode, n); assert.ok(x !== document.activeElement && !x.contains(document.activeElement), 'the box is never taken out'); n.kids.splice(n.kids.indexOf(x), 1); x.parentNode = null; },
        insertBefore(x, at) { if (x.parentNode) x.parentNode.removeChild(x); n.kids.splice(at ? n.kids.indexOf(at) : n.kids.length, 0, x); x.parentNode = n; },
        appendChild(x) { n.insertBefore(x, null); }, contains: x => x === n || n.kids.some(k => k.contains(x)),
        all: () => [n, ...n.kids.flatMap(k => k.all())], querySelectorAll: () => [], querySelector: q => n.all().find(k => q === "[id='" + k.id + "']") || null,
        set innerHTML(v) { drawnNow++; n.kids = []; (v.includes('<names>') ? [node('card', [node('switch', [])]), node('card', [node('title', []), node('list', [node('row', [node('pick', []), node('INPUT', [], {id: 'si_x', tagName: 'INPUT', type: 'text', value: '', defaultValue: ''}), node('add', [])]),
            node('count', []), ...names.map(x => node(x, []))]), node('after', [])]), node('card', [])] : [node('card', [])]).forEach(n.appendChild); }};
        (kids || []).forEach(k => n.appendChild(k)); return n; };
    let names = ['one'];
    const was = els.sAll, looked = document.querySelectorAll, withNames = {made: 'KICK true false', sections: [], groups: [{id: 'chat', title: 'Chat', items: [{id: 'names'}]}]};
    const all = els.sAll = node('all', []), tags = () => all.all().map(n => n.tag);
    document.createElement = tag => node(tag, []);
    page.renderS(withNames);
    const typedIn = all.querySelector("[id='si_x']");
    document.querySelectorAll = q => q.startsWith('#sAll') ? [typedIn] : [];
    document.activeElement = typedIn;
    let puts = 0, value = 'half a na'; // set again, the cursor would jump to its end
    Object.defineProperty(typedIn, 'value', {get: () => value, set(v) { value = v; puts++; }});
    names = ['one', 'two', 'three'];
    page.renderS(withNames);
    assert.deepEqual(tags(), ['all', 'card', 'switch', 'card', 'title', 'list', 'row', 'pick', 'INPUT', 'add', 'count', 'one', 'two', 'three', 'after', 'card']);
    assert.ok(all.querySelector("[id='si_x']") === typedIn, 'the same box');
    assert.equal(puts, 0);
    assert.equal(value, 'half a na');
    const stayed = all.all().filter(n => n.drawn < drawnNow).map(n => n.tag);
    assert.deepEqual(stayed, ['all', 'card', 'list', 'row', 'INPUT'], 'only it and what it is in');
    page.renderS({...withNames, groups: [{id: 'chat', title: 'Chat', items: []}]}); // its list is gone: drawn without it
    assert.ok(!tags().includes('INPUT'));
    document.activeElement = null;
    document.querySelectorAll = looked;
    els.sAll = was;

    // What the other tabs show of the settings: drawn when it changed, the keyboard staying where it was; and after each save, also one the TV refused.
    page.sGroup = null;
    const on = {drawn: 0, querySelectorAll: q => q === 'details' ? [] : on.fields, contains: x => on.fields.includes(x), set innerHTML(v) { on.drawn++; on.html = v; on.fields = ['first', 'autoUpdate'].map(id => { const f = {dataset: {id}, id: '', getAttribute: () => null, focus() { on.at = f; }}; return f; }); }, fields: []};
    els.sAbout = on;
    const about = id => ({made: 'KICK true false', sections: [], groups: [{id: 'about', items: [{id}]}, {id: 'channels', items: [{id: 'importDays'}, {id: 'inactiveDays'}]}]});
    page.renderS(about('on'));
    const drawnParts = () => [on.drawn, writes.sChan.length, writes.sClean.length], first = drawnParts();
    page.renderS(about('on'));
    assert.deepEqual(drawnParts(), first, 'nothing changed: nothing drawn');
    document.activeElement = on.fields[1];
    page.renderS(about('off'));
    assert.equal(on.html, '<off>');
    assert.equal(on.drawn, first[0] + 1);
    assert.equal(on.at, on.fields[1]);
    document.activeElement = null;
    const fetched = page.fetch, before = drawnParts();
    page.fetch = (u, o) => Promise.resolve(o.method ? {ok: false, text: async () => 'No'} : {json: async () => about('off')});
    await page.saveS({autoUpdate: true}); // refused: the switch pressed goes back
    await settle();
    assert.deepEqual(drawnParts(), before.map(n => n + 1));
    page.fetch = fetched;
    page.sGroup = 'chat';

    // History & storage drawn again after a change: its dashboard stays open, and the keyboard where it was.
    const details = name => ({open: false, dataset: {}, firstChild: {textContent: name}});
    const body = els.histBody = {querySelectorAll: q => q === 'details' ? body.boxes : body.fields, contains: x => body.fields.includes(x), set innerHTML(v) { body.boxes = v.map(details); body.fields = body.names.map(n => ({dataset: {}, id: '', getAttribute: a => a === 'aria-label' ? n : null, focus() { body.at = n; }})); }, names: ['keep', 'clear']};
    body.innerHTML = ['Stream A', 'Storage dashboard'];
    page.histDraw(['Stream A', 'Storage dashboard']);
    assert.deepEqual(body.boxes.map(d => d.open), [false, false]);
    assert.equal(body.at, undefined);
    body.boxes[1].open = true;
    document.activeElement = body.fields[1];
    page.histDraw(['Stream B', 'Stream A', 'Storage dashboard']);
    assert.deepEqual(body.boxes.map(d => d.open), [false, false, true]);
    assert.equal(body.at, 'clear');
    body.names = ['new', 'keep', 'clear']; // a row more above it: still the same one
    document.activeElement = body.fields[0];
    page.histDraw([]);
    assert.equal(body.at, 'keep');
    body.names = ['keep']; // the last button is gone: the one before it
    document.activeElement = body.fields[2];
    page.histDraw([]);
    assert.equal(body.at, 'keep');
    body.names = ['keep', 'clear'];
    page.histDraw([]);
    document.activeElement = body.fields[0]; // Clear, with nothing left to clear: on to the next that can be used
    const set = Object.getOwnPropertyDescriptor(body, 'innerHTML').set;
    Object.defineProperty(body, 'innerHTML', {set(v) { set.call(body, v); body.fields[0].disabled = true; }});
    body.at = undefined;
    page.histDraw([]);
    assert.equal(body.at, 'clear');
    document.activeElement = null;

    // Refresh on Diagnostics: the session still going stays open though its time and count changed, below a newer one too.
    const logs = els.d_sessions = {boxes: [], querySelectorAll: q => q === 'details' ? logs.boxes : [], set innerHTML(v) { logs.boxes = v.split('|').map(x => ({open: false, dataset: {k: x.split('=')[0]}, firstChild: {textContent: x.split('=')[1]}})); }};
    logs.innerHTML = '100=10:31 – 11:02|50=Older';
    logs.boxes[0].open = true;
    reply = '200=New|100=10:31 – 11:09|50=Older';
    asked.length = 0;
    assert.equal(await page.loadPart('sessions'), true);
    assert.deepEqual(asked, [['/sessions', undefined]]); // read, not cleared
    assert.deepEqual(logs.boxes.map(d => d.open), [false, true, false]);
    reply = 'Opening';

    asked.length = 0;
    page.onTv({action: 'open', keys: ['kick:a']});
    await settle();
    assert.deepEqual(asked, [['/follows/edit', 'POST']]);
    assert.equal(page.loads, 0);
    reply = "That channel isn't followed any more"; // unfollowed on the TV meanwhile: its row goes
    page.onTv({action: 'open', keys: ['kick:a']});
    await settle();
    assert.equal(page.loads, 1);
})().catch(e => { console.error(e); process.exitCode = 1; });

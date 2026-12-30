// The phone page's own script (WebPage.PAGE, argv[2]) parses, and its HTML escaper escapes.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const html = process.argv[2];
const a = html.lastIndexOf('<script>'), b = html.lastIndexOf('</script>');
assert.ok(a > 0 && b > a, 'the page has its script');
const src = html.slice(a + 8, b).replace(/\{\{[A-Z_]+\}\}/g, '0'); // placeholders as the TV fills them
new vm.Script(src); // throws a SyntaxError if the script can't run at all
const m = src.match(/function esc\(s\)\{[^\n]*\}/);
assert.ok(m, 'the page defines esc()');
const ctx = {};
vm.runInNewContext(m[0] + ';out=esc("<a href=\'x\'>\\"&</a>");none=esc(null);', ctx);
assert.equal(ctx.out, '&lt;a href=&#39;x&#39;&gt;&quot;&amp;&lt;/a&gt;');
assert.equal(ctx.none, '');

// A second identical playback snapshot must leave the DOM alone.
const nodes = {};
let writes = 0;
function element(id) {
    if (!nodes[id]) nodes[id] = new Proxy({hidden:true, children:[], appendChild(row){writes++;this.children.push(row)}}, {
        set(target,key,value){writes++;if(key=='textContent')target.children.length=0;target[key]=value;return true}
    });
    return nodes[id];
}
// A row as the page makes it: its "Open here" link is found again by its mark.
let built = 0;
function row(s) {
    built++;
    const link = new Proxy({dataset:{u:s.url}, href:s.url}, {set(target,key,value){writes++;target[key]=value;return true}});
    return {s, link, querySelector:q => q == 'a[data-u]' && s.url ? link : null};
}
const page = {$:element,nowRow:row};
const fmt = src.match(/function fmt\(s\)\{[^\n]*\}/)[0];
vm.runInNewContext(fmt + '\n' + src.slice(src.indexOf('var nowKey='),src.indexOf("$('v').addEventListener('keydown'")),page);
const state = {watching:true,streams:[{title:'Demo'}],twitchPlayer:false,twitchLoginOpen:false};
page.showNow(state);
assert.equal(element('nowBox').hidden,false);
assert.equal(element('twTurboWrap').hidden,false);
assert.equal(element('twTurboDone').hidden,true);
writes=0;
page.showNow(state);
assert.equal(writes,0);
// A recording's link names the moment it plays at, new at each asking: the row stays, only its link is set.
const rec = at => ({...state,streams:[{title:'Rain sounds',channel:'CalmRain',service:'Rumble',live:false,active:true,url:'https://example.com/v1?start='+at}]});
page.showNow(rec(60));
const rows = element('nowRows'), was = rows.children[0];
built = 0; writes = 0;
page.showNow(rec(60));
assert.equal(writes,0,'nothing set for the same moment');
page.showNow(rec(95));
assert.equal(built,0,'the row is not made again for a later moment');
assert.equal(rows.children[0],was);
assert.equal(was.link.href,'https://example.com/v1?start=95');
assert.equal(writes,1,'only the link is set');
page.showNow({...state,streams:[{...rec(95).streams[0],url:'https://example.com/v2?start=5'}]});
assert.equal(built,1,'another stream: its row is made');
page.showNow({...state,watching:false,twitchPlayer:true});
assert.equal(element('nowBox').hidden,true);
assert.equal(element('twTurboDone').hidden,false);

// A saved YouTube page is sent as its links and the parts they're in; any other file as it is.
const yt = vm.createContext({});
vm.runInContext(src.match(/function slim\(t\)\{[^\n]*\}/)[0], yt);
assert.equal(yt.slim('<html><a href="https://kick.com/demo">x</a>'), '<html><a href="https://kick.com/demo">x</a>');
assert.equal(yt.slim('<!-- saved --><ytd-app class="a"><script>var a="' + 'x'.repeat(99) + '"</script><ytd-guide-section-renderer b><svg></svg>'
    + '<a href="/@demo" title="a > b">Demo</a></ytd-guide-section-renderer></ytd-app>'),
    '<ytd-app class="a">\n<ytd-guide-section-renderer b>\n<a href="/@demo" title="a > b">\n</ytd-guide-section-renderer>\n</ytd-app>');

// The question "was the Twitch code entered?" stops while the page is hidden and goes on when it shows again, one at a time.
(async () => {
    const asked = [], timers = new Set(), seen = [];
    let answer, code = 'waiting';
    const document = {hidden: false, addEventListener(name, fn) { if (name === 'visibilitychange') seen.push(fn); }};
    const tw = vm.createContext({
        document, K: '', say() {}, $: () => ({}), location: {reload() {}},
        fetch(path) { asked.push(path); return new Promise(done => { answer = () => done({json: async () => ({state: code, message: ''})}); }); },
        setTimeout(fn) { timers.add(fn); return fn; }, clearTimeout(fn) { timers.delete(fn); },
    });
    const settle = () => new Promise(done => setImmediate(done));
    const show = hidden => { document.hidden = hidden; seen.forEach(fn => fn()); };
    const tick = () => { const due = [...timers]; timers.clear(); due.forEach(fn => fn()); };
    vm.runInContext(src.slice(src.indexOf('var twT'), src.indexOf('function copyCode()')), tw);
    show(false);
    assert.equal(asked.length, 0, 'no code waiting: nothing to ask');
    vm.runInContext('twPoll()', tw);
    show(true);
    show(false);
    assert.equal(asked.length, 1, 'still waiting for the first answer');
    answer(); await settle();
    assert.equal(timers.size, 1);
    tick();
    assert.equal(asked.length, 2);
    answer(); await settle();
    show(true);
    tick();
    assert.equal(asked.length, 2, 'hidden: not asked');
    assert.equal(timers.size, 0);
    show(false);
    assert.equal(asked.length, 3, 'shown again: asked at once');
    code = 'done';
    answer(); await settle();
    timers.clear(); // the page reloads itself after a moment
    show(false);
    assert.equal(asked.length, 3, 'signed in: no more questions');
})().catch(e => { console.error(e); process.exitCode = 1; });

// Following, imports and the remote's keys: the page's own functions, over a TV that answers as told.
(async () => {
    const from = (a, b) => { const i = src.indexOf(a), j = src.indexOf(b, i); assert.ok(i >= 0 && j > i, a); return src.slice(i, j); };
    const sent = [], said = [], els = {};
    let status = () => 200, reply = () => 'ok', gone = false, keyed, clicked;
    const c = vm.createContext({
        window: {}, K: '', F: {follows: [], groups: []}, fsel: {}, fgrp: '', NOGRP: ' none', location: {hash: ''}, Blob,
        $: id => els[id] = els[id] || {value: '', files: [], classList: {contains: () => true}},
        say: t => said.push(t), sayUndo: (t, fn) => { c.undo = fn; }, ask: (q, yes, then) => then(), renderF() {}, loadF() {}, lost: () => said.push('lost'),
        isCats: s => s.startsWith('categories'), esc: String, watchCheck() {}, endCheck() {}, addSaid() {}, key: k => said.push('key ' + k),
        document: {querySelectorAll: () => [], addEventListener: (name, fn) => { if (name === 'keydown') keyed = fn; else if (name === 'click') clicked = fn; }},
        FileReader: class { readAsText(f) { this.result = f.text; this.onload(); } },
    });
    c.window.fetch = async (path, o) => {
        if (gone) throw new Error('no network');
        sent.push({path, o});
        const n = sent.length, st = status(n);
        return {ok: st === 200, text: async () => reply(n), json: async () => ({follows: [], groups: []})};
    };
    vm.runInContext(fmt + ';' + from('var sending=0;', 'function loadS()') + 'var fetch=window.fetch;' + from('function editF(', 'function setGrp(')
        + from('function unF(', 'function hideSel(') + from('function tooBig(', 'function findPeers(') + from('function addNames(', '// An import')
        + from('function importing(', '// While the TV checks') + from('function slim(', 'function runImport(')
        + from('function go(', 'var SG=') + from("document.addEventListener('click'", 'function isLink('), c);
    const settle = () => new Promise(done => setTimeout(done, 20));

    // Undo of a big unfollow: in parts the TV takes, with only what following again needs, and the list loaded once after.
    const follows = [...Array(1234)].map((x, i) => ({key: 'k' + i, service: 'KICK', id: 'id' + i, name: 'Name ' + i, avatar: 'https://example.com/' + 'a'.repeat(150),
        groups: ['Evening'], label: 'Kick', in: ['all'], rank: [1, 2, 3], last: 'Live 3 days ago'}));
    c.F.follows = follows;
    c.unF(follows.map(f => f.key));
    await settle();
    sent.length = 0;
    c.undo();
    await settle();
    const edits = sent.filter(s => s.path === '/follows/edit').map(s => JSON.parse(s.o.body));
    assert.equal(sent.length, edits.length + 1, 'the list is loaded once, at the end');
    for (const s of sent) {
        assert.ok(!s.o.body || Buffer.byteLength(s.o.body) < 256 * 1024, 'each part is one the TV takes');
        assert.equal(s.o.headers['X-Sidestream'], '1');
    }
    const back = edits.flatMap(e => { assert.equal(e.action, 'follow'); return e.items; });
    assert.deepEqual(back.map(f => f.id), follows.map(f => f.id));
    assert.deepEqual(back[0], {service: 'KICK', id: 'id0', name: 'Name 0', avatar: follows[0].avatar, groups: ['Evening']});
    assert.equal(said.pop(), 'Following 1234 channels again');
    // One part refused: the rest isn't sent, what the TV said is shown, and it isn't taken for done.
    sent.length = 0;
    status = n => n === 2 ? 413 : 200;
    reply = n => n === 2 ? 'Too large' : 'ok';
    let done = 0;
    await c.editF([{action: 'a'}, {action: 'b'}, {action: 'c'}], () => done++);
    assert.deepEqual(sent.map(s => s.path), ['/follows/edit', '/follows/edit', '/follows']);
    assert.equal(done, 0);
    assert.equal(said.pop(), 'Too large');
    status = () => 200;

    // What was typed or chosen is only cleared once it worked.
    const out = () => {};
    const answers = {worked: JSON.stringify({ok: true, text: 't', brief: 'b', parts: []}), failed: JSON.stringify({ok: false, text: 't', brief: 'b', parts: []}), busy: 'Busy with another file.'};
    for (const [how, cleared] of [['worked', true], ['failed', false], ['busy', false], ['gone', false]]) {
        gone = how === 'gone';
        reply = () => answers[how];
        c.$('si_add').value = 'someone';
        c.addNames({getAttribute: n => n === 'data-id' ? 'add' : 'kick'});
        let emptied = false;
        c.sendImport('kick', null, 'someone', out, '', () => { emptied = true; });
        await settle();
        assert.equal(c.$('si_add').value, cleared ? '' : 'someone', how);
        assert.equal(emptied, cleared, how);
    }
    gone = false;

    // A file over the TV's limit isn't sent, and that's what is said; a saved YouTube page counts by what is sent of it.
    sent.length = 0;
    c.sendImport('auto', {text: 'x'.repeat(8388609)}, '', out, '', out);
    assert.equal(said.pop(), "That's too large (8 MB at most)");
    c.$('f').files = [new Blob(['x'.repeat(8388609)])];
    c.restore();
    assert.equal(said.pop(), "That's too large (8 MB at most)");
    await settle();
    assert.equal(sent.length, 0);
    // Once the TV has answered a restore, its file is let go (or a new language would wait for it); not when the TV can't be reached.
    const before = reply;
    reply = () => 'Restored 3 items. Sidestream will reload.';
    c.$('f').previousSibling = {};
    for (const away of [true, false]) {
        c.$('f').value = 'backup.json';
        c.$('f').files = [{text: '{}', size: 2}];
        gone = away;
        c.restore();
        await settle();
        assert.equal(c.$('f').value, away ? 'backup.json' : '', 'TV away: ' + away);
    }
    // It asks first, and nothing is sent unless that's answered with Restore.
    const yes = c.ask, questions = [];
    c.ask = (q, label) => questions.push(q, label);
    c.$('f').files = [{text: '{}', size: 2}];
    sent.length = 0;
    c.restore();
    await settle();
    assert.deepEqual(questions, ["Replace what's on this TV with this backup? This can't be undone.", 'Restore']);
    assert.equal(sent.length, 0, 'only asked so far');
    c.ask = yes;
    c.restore();
    await settle();
    assert.equal(sent.length, 1);
    reply = before;
    said.length = sent.length = 0;
    c.sendImport('auto', {text: '<ytd-app><a href="/@demo">' + 'x'.repeat(9000000)}, '', out, '', out);
    c.sendImport('auto', {text: 'x'.repeat(8388608)}, '', out, '', out);
    await settle();
    assert.equal(sent.length, 2);

    // Keys on the Home tab: the TV's, except the browser's own and a press of what the keyboard is on.
    said.length = 0;
    const press = (key, on, held) => {
        let stopped = false;
        keyed({key, target: {tagName: on || 'BODY', closest: q => q.split(',').includes((on || 'BODY').toLowerCase()) ? {} : null}, preventDefault() { stopped = true; }, ...held});
        const k = said.pop();
        assert.equal(stopped, !!k, 'kept from the browser only when it goes to the TV');
        return k;
    };
    assert.equal(press('Enter'), 'key ok');
    assert.equal(press(' '), 'key play');
    assert.equal(press('ArrowLeft'), 'key left');
    assert.equal(press('ArrowLeft', 'A'), 'key left', 'arrows still steer the TV');
    for (const on of ['A', 'BUTTON', 'SUMMARY']) for (const k of ['Enter', ' ']) assert.equal(press(k, on), undefined, k + ' on ' + on);
    for (const held of ['altKey', 'ctrlKey', 'metaKey']) assert.equal(press('ArrowLeft', 'BODY', {[held]: true}), undefined, held);
    assert.equal(press('Enter', 'INPUT'), undefined);

    // A mouse click on a button or link (anywhere on the page) gives the keyboard back to the TV; a keyboard's click keeps its place.
    const click = (on, detail) => {
        let blurred = 0;
        const el = {blur() { blurred++; }};
        clicked({detail, target: {closest: q => q.split(',').includes(on) ? el : null}});
        return blurred;
    };
    for (const on of ['a', 'button', 'summary']) assert.equal(click(on, 1), 1, on);
    assert.equal(click('button', 0), 0, 'pressed with the keyboard');
    assert.equal(click('div', 1), 0);
    assert.ok(!html.includes('activeElement.blur()'), 'one listener for the whole page, not one per card');
})().catch(e => { console.error(e); process.exitCode = 1; });

// A link pasted without its https:// is opened on the TV, from every site the TV knows links of (argv: them); anything else is typed.
{
    const at = src.indexOf('function isLink('), c = vm.createContext({});
    vm.runInContext(src.slice(at, src.indexOf('\n', at)), c);
    const sites = JSON.parse(process.argv[3]);
    for (const site of sites) for (const start of ['', 'www.', 'm.', 'https://', 'http://www.']) assert.ok(c.isLink(start + site + '/something'), start + site);
    for (const link of ['old.bitchute.com/channel/a', 'api.bitchute.com/video/a', 'www.old.bitchute.com/video/a']) assert.ok(c.isLink(link), link);
    for (const text of ['chess', 'odysee.com', 'notkick.com/a', 'old.kick.com/a', 'odyseeXcom/a', 'see kick.com/a', 'example.com/a']) assert.ok(!c.isLink(text), text);
}

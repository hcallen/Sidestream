// Add channels' and Add categories' rows for names (argv: the page, and what the TV sends for them: WebPage.adds()):
// one box with a drop-down of the services, and what's typed goes to the one picked.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const html = process.argv[2], adds = JSON.parse(process.argv[3]);
const src = html.slice(html.lastIndexOf('<script>') + 8, html.lastIndexOf('</script>')).replace(/\{\{j:([^}]*)\}\}/g, '$1');
const line = start => { const i = src.indexOf(start); assert.ok(i >= 0, start); return src.slice(i, src.indexOf('\n', i)); };
const until = (from, to) => { const i = src.indexOf(from), j = src.indexOf(to, i); assert.ok(i >= 0 && j > i, from); return src.slice(i, j); };
const els = {}, sent = [], said = [];
let focused = '', loads = 0, worked = true;
// Drawing a row makes its box and button anew, as the browser does.
const el = id => els[id] || (els[id] = {id, set innerHTML(h) {
    this.html = h;
    const box = 'si_' + id.slice(4), at = n => h.match(new RegExp('<button[^>]*' + n + "='([^']*)'"))[1];
    els[box] = {id: box, value: '', disabled: false, focus() { focused = 'box'; }, nextSibling: {getAttribute: at, focus() { focused = 'button'; }}};
}, get innerHTML() { return this.html; }});
const location = {hash: '#channels'};
const page = {$: el, location, forN: {}, ADDS: adds, svIcon: s => '[' + s + ']', say: t => said.push(t), loadF() { loads++; }, addSaid() {}, catSaid() {},
    importing: (svc, names) => { sent.push([svc, names]); return Promise.resolve(worked); }};
vm.runInNewContext([line('function esc('), line('function boxS('), until('function addsS(', 'function enterN('), until('function addNames(', '// An import'), line('function isCats(')].join('\n'), page);
const button = id => els['si_' + id].nextSibling, settle = () => new Promise(done => setTimeout(done, 5));

(async () => {
    Object.keys(adds).forEach(page.addsS);
    // Channels: every service in one drop-down, one box and one button; the one last added to is picked.
    const h = els.box_add.html;
    assert.equal(h.split('<input').length, 2);
    assert.equal(h.split('<button').length, 2);
    assert.deepEqual([...h.matchAll(/<option value='(\w+)'/g)].map(m => m[1]), ['bitchute', 'kick', 'rumble', 'twitch', 'youtube']);
    assert.ok(h.includes("<option value='rumble' selected>Rumble</option>") && h.includes("placeholder='ChannelName, ChannelName'"));
    // Categories: only the services that have them.
    assert.deepEqual([...els.box_cat.html.matchAll(/<option value='([\w:]+)'/g)].map(m => m[1]), ['categories:kick', 'categories:rumble', 'categories:twitch']);

    // Another service: what was typed stays, the box says how its names look, and the names go there.
    els.si_add.value = ' someone, other ';
    page.pickA({id: 'ns_add', value: 'youtube'});
    assert.equal(els.si_add.value, ' someone, other ');
    assert.equal(focused, 'box');
    assert.ok(els.box_add.html.includes("placeholder='@Handle, @Handle'") && els.box_add.html.includes('[YouTube]'));
    page.addNames(button('add'));
    await settle();
    assert.deepEqual(sent.pop(), ['youtube', 'someone, other']);
    assert.equal(els.si_add.value, '');
    assert.equal(loads, 0);
    // One that failed keeps what was typed, and so does one with the next names typed meanwhile.
    worked = false;
    els.si_add.value = 'nobody';
    page.addNames(button('add'));
    await settle();
    assert.equal(els.si_add.value, 'nobody');
    worked = true;
    page.addNames(button('add'));
    els.si_add.value = 'the next';
    await settle();
    assert.equal(els.si_add.value, 'the next');
    // A category goes to the service picked beside it, and Following is read again.
    page.pickA({id: 'ns_cat', value: 'categories:kick'});
    els.si_cat.value = 'Chess';
    page.addNames(button('cat'));
    await settle();
    assert.deepEqual(sent.pop(), ['categories:kick', 'Chess']);
    assert.equal(loads, 1);
    // Nothing typed: said, not sent.
    sent.length = 0;
    page.addNames(button('cat'));
    assert.equal(sent.length, 0);
    assert.equal(said.pop(), 'Type some names first');

    // Twitch before it is set up: nothing can be typed, and the button goes to its setup.
    page.pickA({id: 'ns_add', value: 'twitch'});
    assert.equal(els.si_add.disabled, true);
    assert.equal(focused, 'button');
    assert.ok(els.box_add.html.includes("placeholder='Add your Twitch client ID first'") && els.box_add.html.includes('>Set up Twitch</button>'));
    page.addNames(button('add'));
    assert.equal(location.hash, '#twitch');
    assert.equal(sent.length, 0);

    // A single service: its name, nothing to pick. None: no row.
    page.ADDS = {add: {...adds.add, of: adds.add.of.filter(o => o[0] === 'kick')}};
    page.addsS('add');
    assert.ok(!els.box_add.html.includes('<select') && els.box_add.html.includes('[Kick]Kick') && els.box_add.html.includes("data-k='kick'"));
    page.ADDS = {none: {...adds.add, of: []}};
    page.addsS('none');
    assert.ok(!els.box_none);
})().catch(e => { console.error(e); process.exit(1); });

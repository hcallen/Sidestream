// The phone page's box for a list of names (argv: the page, a highlighted words item, a hidden chatters item) draws
// each list's own words, and its buttons send "+name" and "-name" under the list's id.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const html = process.argv[2], words = JSON.parse(process.argv[3]), hidden = JSON.parse(process.argv[4]);
const src = html.slice(html.lastIndexOf('<script>') + 8, html.lastIndexOf('</script>')).replace(/\{\{[A-Z_]+\}\}/g, '0');
const line = start => { const i = src.indexOf(start); assert.ok(i >= 0, start); return src.slice(i, src.indexOf('\n', i)); };
const item = src.slice(src.indexOf('function itemS('), src.indexOf("/* A section's settings in boxes"));
const sent = [], box = {value: 'Good Game', focus() {}};
const page = {svIcon: s => '[' + s + ']', forN: {}, $: () => box, saveS: o => sent.push(o)};
vm.runInNewContext([line('function esc('), item, line('function addN('), line('function removeN('), line('function pickN(')].join('\n'), page);

const w = page.itemS(words), h = page.itemS(hidden);
assert.ok(w.includes("placeholder='Word or phrase'") && w.includes('>Highlight</button>'));
assert.ok(w.includes('<div class=nm>[Kick]gg</div>') && w.includes('>Remove</button>'));
assert.ok(!w.includes('Hide') && !w.includes('Show again'));
assert.ok(h.includes("placeholder='Username'") && h.includes('>Hide</button>') && !h.includes('Remove'));

// One box with a drop-down of the services, whatever their number; the one picked stays picked when the page is drawn again.
assert.equal(w.split('<input').length, 2);
assert.equal(w.split('<option').length - 1, words.options.length);
page.forN[words.id] = 'KICK';
const again = page.itemS(words);
assert.ok(again.includes("<option value='KICK' selected>") && again.includes("data-k='KICK' onclick='addN(this)'"));
// The other list keeps its own: what was picked for the words isn't picked for the chatters.
assert.ok(page.itemS({...hidden, to: 'TWITCH'}).includes("<option value='TWITCH' selected>"));
// A single service: nothing to pick.
const alone = page.itemS({...words, options: words.options.filter(o => o[0] == 'KICK')});
assert.ok(!alone.includes('<select') && alone.includes("data-k='KICK' onclick='addN(this)'"));

// Unhide or Remove pressed with the keyboard: that name is gone, and the keyboard goes on to the next one, not to the first button of the list.
let fields = [], held = null;
const place = {querySelectorAll: q => q === 'details' ? [] : fields, contains: x => fields.includes(x)};
const drawn = html => { fields = [...html.matchAll(/<(?:select|input|button)([^>]*)>([^<]*)/g)].map(([, a, text]) => {
    const at = Object.fromEntries([...a.matchAll(/([\w-]+)='([^']*)'/g)].map(m => [m[1], m[2]])), f = {text, at, id: at.id || '', dataset: {}, getAttribute: n => n in at ? at[n] : null, focus() { held = f; }};
    for (const n in at) if (n.startsWith('data-')) f.dataset[n.slice(5)] = at[n];
    return f; }); };
const focus = {document: {get activeElement() { return held; }}};
vm.runInNewContext(src.slice(src.indexOf('function hold('), src.indexOf('function histDraw(')), focus);
const redraw = (before, press, after) => { drawn(before); held = fields.find(press); assert.ok(held); const back = focus.hold(place); drawn(after); back(); assert.ok(fields.includes(held)); return held; };
const list = (...names) => page.itemS({...words, value: JSON.stringify(names)}), a = ['KICK', 'a'], b = ['KICK', 'b'], a2 = ['TWITCH', 'a'];
const removes = (k, n) => f => f.at['data-n'] === n && f.at['data-k'] === k;
assert.ok(removes('KICK', 'b')(redraw(list(a, b, a2), removes('KICK', 'a'), list(b, a2))));
assert.ok(removes('TWITCH', 'a')(redraw(list(a, b, a2), removes('KICK', 'b'), list(a, a2))));
assert.ok(removes('TWITCH', 'a')(redraw(list(a, a2), removes('TWITCH', 'a'), list(a, b, a2))), 'the same one, a name more above it');
assert.equal(redraw(list(a), f => f.text === 'Highlight', list(a, b)).text, 'Highlight', 'Add stays on Add');
const off = (...keys) => page.itemS({id: 'unhide', type: 'hidden', label: 'Hidden channels', value: JSON.stringify(keys.map(key => ({key, name: key, service: 'Kick'})))});
assert.equal(redraw(off('kick:a', 'kick:b', 'kick:c'), f => f.at['data-k'] === 'kick:b', off('kick:a', 'kick:c')).at['data-k'], 'kick:c');

// The last name of a list gone: back to the one before it, or to Add, never on to a switch under the list, where a second press would turn it over.
const under = "<input type='checkbox' data-id='hiddenReplies'>";
assert.ok(removes('KICK', 'a')(redraw(list(a, b) + under, removes('KICK', 'b'), list(a) + under)));
assert.equal(redraw(list(a) + under, removes('KICK', 'a'), list() + under).text, 'Highlight');
assert.equal(redraw(off('kick:a', 'kick:b') + under, f => f.at['data-k'] === 'kick:b', off('kick:a') + under).at['data-k'], 'kick:a');

const button = at => ({getAttribute: n => at[n], focus() {}});
page.addN(button({'data-id': words.id, 'data-k': 'TWITCH'}));
// Added: from here the TV says whose list was last.
assert.ok(!(words.id in page.forN));
assert.ok(page.itemS({...words, to: 'TWITCH'}).includes("<option value='TWITCH' selected>"));
page.removeN(button({'data-id': words.id, 'data-k': 'KICK', 'data-n': 'gg'}));
assert.equal(JSON.stringify(sent), JSON.stringify([{highlightWords: '+TWITCH:Good Game'}, {highlightWords: '-KICK:gg'}]));

// Picking a service: its icon beside the drop-down, Hide sends to it, and the cursor goes on to the box.
const at = {}, icon = {innerHTML: ''}; let focused = false;
const add = {setAttribute: (n, v) => { at[n] = v; }}, row = {querySelector: q => q == 'button' ? add : {focus() { focused = true; }}};
page.$ = id => { assert.equal(id, 'ni_' + words.id); return icon; };
page.pickN({id: 'ns_' + words.id, value: 'RUMBLE', options: [{text: 'Kick'}, {text: 'Rumble'}], selectedIndex: 1, closest: () => row});
assert.equal(JSON.stringify([page.forN[words.id], icon.innerHTML, at, focused]), JSON.stringify(['RUMBLE', '[Rumble]', {'data-k': 'RUMBLE'}, true]));

// The services a setting is for: one row of icons, or a named one for each kind of chat.
const icons = page.iconsS({services: [{said: 'Live chat', of: ['Kick', 'Rumble']}, {said: 'Chat replay', of: ['Kick']}]});
assert.equal(icons, "<span class='svs svt'><span>Live chat</span><span>[Kick][Rumble]</span><span>Chat replay</span><span>[Kick]</span></span>");
assert.equal(page.iconsS({services: [{said: '', of: ['YouTube']}]}), "<span class='svs'><span>[YouTube]</span></span>");
assert.equal(page.iconsS({}), '');

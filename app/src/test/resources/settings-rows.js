// The website's settings (argv: the page), drawn by the page's own code: what each is on the left, then its switch or its
// choice, and which of them share a box.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const html = process.argv[2];
const from = html.indexOf('function noteS('), to = html.indexOf("// The page's own boxes were made", from);
assert.ok(from > 0 && to > from);
const page = {esc: t => String(t), svIcon: s => '(' + s + ')', forN: {}};
vm.runInNewContext(html.slice(from, to), page);
const order = (text, ...parts) => { let at = -1; for (const p of parts) { const i = text.indexOf(p, at + 1); assert.ok(i > at, p + ' in ' + text); at = i; } };

const on = page.itemS({id: 'captions', type: 'bool', label: 'Closed captions', note: 'Subtitles', value: 'true', services: [{said: '', of: ['YouTube']}]});
order(on, '<label', 'Closed captions', '(YouTube)', 'Subtitles', '<input type=checkbox', "data-id='captions'", 'checked', '</label>');
assert.ok(!page.itemS({id: 'captions', type: 'bool', label: 'x', value: 'false'}).includes('checked'));

const pick = page.itemS({id: 'seekStep', type: 'choice', label: 'Seek step', note: 'How far', value: '30', options: [['10', '10 s'], ['30', '30 s']]});
order(pick, "for='sel_seekStep'", 'Seek step', 'How far', '</label>', "<select id='sel_seekStep' data-id='seekStep'", "value='10'>", "value='30' selected>");

// Home's rows: what each shows is folded away under its own switch, as the TV keeps it in the row's menu, and the next row isn't in it.
const opt = (id, of) => ({id, type: 'choice', label: id, value: 'a', options: [['a', 'A']], of}), sw = id => ({id, type: 'bool', label: id, value: 'true'});
const home = page.cardsS([sw('row_groups'), opt('groupTotal', 'How many'), opt('groupPerStreamer', 'How many'), sw('row_categories'), sw('row_past'), opt('pastDays', 'How far')]);
order(home, 'row_groups', '<details', '<summary>How many</summary>', 'sel_groupTotal', 'sel_groupPerStreamer', '</details>', 'row_categories', 'row_past', '<details', '<summary>How far</summary>', 'sel_pastDays', '</details></div>');
assert.equal(home.split('<details').length, 3);
assert.equal(home.split('</details>').length, 3);
assert.ok(!home.includes('<details class=fold open') && !/<details[^>]* open/.test(home)); // folded at first

// A heading and a small title each start a box; a small title right after another shares its box, so none is left empty.
const row = id => ({id, type: 'bool', label: id, value: 'true'}), sub = label => ({id: label, type: 'sub', label});
const boxes = page.cardsS([row('collect'), sub('Display'), sub('Activity'), row('chatters'), sub('Moderation'), row('bans'), {id: 'h', type: 'heading', label: 'Look'}, row('badges')]).split('<div class=card>').slice(1);
assert.equal(boxes.length, 4);
order(boxes[0], 'collect');
order(boxes[1], 'Display', 'Activity', 'chatters');
order(boxes[2], 'Moderation', 'bans');
order(boxes[3], 'badges');

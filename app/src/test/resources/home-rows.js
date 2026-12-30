// Home's rows on the website (argv: the page): each has a handle before its switch, what it shows is inside its box, and dragging
// the handle past the middle of its neighbours tells the TV how many places the row went.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const html = process.argv[2];
const from = html.indexOf('function noteS('), to = html.indexOf("// The page's own boxes were made", from);
assert.ok(from > 0 && to > from);
const sent = [];
let loads = 0, scrolled = 0;
const page = {esc: t => String(t), svIcon: s => s, forN: {}, saveS: o => sent.push(o.homeMove), loadS() { loads++; }, innerHeight: 1000, scrollBy(x, y) { scrolled += y; }};
vm.runInNewContext(html.slice(from, to), page);

const sw = id => ({id: 'row_' + id, type: 'bool', label: id, value: 'true', move: 'Move up or down'});
const drawn = page.cardsS([sw('past'), {id: 'pastDays', type: 'choice', label: 'x', value: 'a', options: [['a', 'A']], of: 'How far'}, sw('live'), {id: 'homeMove', type: 'reset', label: 'Reset order', value: ''}]);
const boxes = drawn.split('<div class=mv ');
assert.equal(boxes.length, 3);
assert.ok(boxes[1].startsWith("data-id='row_past'><button") && boxes[1].includes('dragS(event,this)') && boxes[1].includes("sel_pastDays") && boxes[1].endsWith('</details></div>'));
assert.ok(boxes[2].indexOf('</label></div>') > 0 && boxes[2].indexOf('Reset order') > boxes[2].indexOf('</label></div>'), 'the button is under the rows, in none of them');
assert.ok(boxes[2].includes("onclick='resetRows()'"));
page.resetRows();
assert.deepEqual(sent.pop(), 'reset');

// Rows 50 high, the third with its options open: 150.
const high = {a: 50, b: 50, c: 150, d: 50};
const card = {children: [], insertBefore(x, before) { const l = this.children; l.splice(l.indexOf(x), 1); l.splice(before ? l.indexOf(before) : l.length, 0, x); }};
const rows = {};
for (const id of Object.keys(high)) {
    const held = new Set(['mv']);
    rows[id] = {dataset: {id: 'row_' + id}, parentNode: card, classList: {add: c => held.add(c), remove: c => held.delete(c), contains: c => held.has(c)},
        get nextSibling() { return card.children[card.children.indexOf(this) + 1] || null; },
        getBoundingClientRect() { let top = 100; for (const r of card.children) { if (r === this) break; top += r.high; } return {top, height: high[id]}; }, high: high[id]};
    rows[id].grip = {parentNode: rows[id], setPointerCapture() {}};
}
const start = () => { card.children = Object.values(rows); sent.length = 0; }, order = () => card.children.map(r => r.dataset.id.slice(4)).join('');
const press = id => page.dragS({button: 0, pointerId: 1, preventDefault() {}}, rows[id].grip);

start();
press('a');
const a = rows.a.grip;
a.onpointermove({clientY: 170}); // not past the middle of the next one (175)
assert.equal(order(), 'abcd');
a.onpointermove({clientY: 180});
assert.equal(order(), 'bacd');
a.onpointermove({clientY: 180}); // held still: it stays
assert.equal(order(), 'bacd');
a.onpointermove({clientY: 390}); // quickly, past two
assert.equal(order(), 'bcda');
assert.ok(rows.a.classList.contains('held'));
a.onpointerup();
assert.deepEqual(sent, ['a:3']);
assert.ok(!rows.a.classList.contains('held') && !a.onpointermove);
start();
press('d');
rows.d.grip.onpointermove({clientY: 120});
assert.equal(order(), 'dabc');
rows.d.grip.onpointerup();
assert.deepEqual(sent, ['d:-3']);
// Back where it was: nothing to tell. Taken away by the browser: drawn again as the TV has it.
start();
press('b');
rows.b.grip.onpointermove({clientY: 110});
rows.b.grip.onpointermove({clientY: 180});
assert.equal(order(), 'abcd');
rows.b.grip.onpointerup();
assert.equal(sent.length, 0);
press('b');
rows.b.grip.onpointercancel();
assert.equal(loads, 1);
// Near an edge of the window the page goes along.
press('b');
rows.b.grip.onpointermove({clientY: 990});
assert.ok(scrolled > 0);
rows.b.grip.onpointercancel();
// The keyboard: ▲▼, and no other key.
sent.length = 0;
let stopped = 0;
for (const key of ['ArrowUp', 'ArrowDown', 'Tab']) page.keyMv({key, preventDefault() { stopped++; }}, rows.c.grip);
assert.deepEqual(sent, ['c:-1', 'c:1']);
assert.equal(stopped, 2);
// The first has nowhere to go up to, the last nowhere down: nothing is sent, and the page doesn't scroll for it either.
page.keyMv({key: 'ArrowUp', preventDefault() { stopped++; }}, rows[card.children[0].dataset.id.slice(4)].grip);
page.keyMv({key: 'ArrowDown', preventDefault() { stopped++; }}, rows[card.children[3].dataset.id.slice(4)].grip);
assert.deepEqual(sent, ['c:-1', 'c:1']);
assert.equal(stopped, 4);
page.keyMv({key: 'ArrowDown', preventDefault() {}}, rows[card.children[0].dataset.id.slice(4)].grip);
assert.equal(sent.length, 3);

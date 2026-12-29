// The page's own file box and question (the page's own script, run).
const assert = require('node:assert/strict');
const els = {ask: {open: false, showModal() { this.open = true; }, close() { this.open = false; }}, askQ: {}, askY: {}};
const box = els.f = {files: [{name: 'kept-by-the-browser.json'}], previousSibling: {}, set value(v) { assert.equal(v, ''); this.files = []; }};
const c = require('node:vm').createContext({$: id => els[id], document: {querySelectorAll: q => { assert.equal(q, '.file input'); return [box]; }}});
require('node:vm').runInContext(process.argv[2], c);
const says = () => { assert.equal(box.title, box.previousSibling.textContent, 'the tooltip too'); return box.title; };
assert.equal(says(), 'kept-by-the-browser.json', 'a file the browser kept through a reload');
box.files = [{name: 'backup.json'}];
box.onchange();
assert.equal(says(), 'backup.json');
c.noFile('f');
assert.equal(says(), 'No file chosen');

let done = 0;
c.ask('Unfollow 2 channels?', 'Unfollow', () => { assert.equal(els.ask.open, false, 'closed first'); done++; });
assert.deepEqual([els.ask.open, els.askQ.textContent, els.askY.textContent, done], [true, 'Unfollow 2 channels?', 'Unfollow', 0], 'nothing is done before the answer');
els.askY.onclick();
assert.equal(done, 1);

// The page and the TV's language (the page's own script, run): when it's made again, and when that waits.
const assert = require('node:assert/strict');
let reloads = 0, boxes = [], answer, toast = false;
const el = () => ({hidden: true, addEventListener() {}, textContent: '', appendChild() {}, classList: {contains: () => toast, add() {}, remove() {}, toggle() {}}});
const els = {};
const c = require('node:vm').createContext({
    window: {fetch: () => new Promise(done => { answer = done; })}, LANG: 'en', K: '', fsel: {}, $: id => els[id] = els[id] || el(),
    document: {addEventListener() {}, activeElement: null, documentElement: {lang: 'en'}, querySelectorAll: () => boxes}, location: {reload() { reloads++; }}, nowRow: el, fmt: String,
});
require('node:vm').runInContext(process.argv[2], c);
const box = (type, value, defaultValue = '', orig) => ({type, value, defaultValue, files: [], dataset: orig === undefined ? {} : {orig}});
const now = lang => { const was = reloads; c.showNow({lang, watching: false}); return reloads - was; };
const quiet = () => { boxes = []; toast = false; c.$('ask').open = false; c.fsel = {}; c.document.activeElement = null; };
(async () => {
    assert.equal(now('en'), 0, 'same language');
    c.document.documentElement.lang = 'es';
    assert.equal(now('en'), 0, 'the browser translated the page: the TV did not change');
    assert.equal(now('es'), 1, 'the TV changed');

    for (const [why, set] of [
        ['text left in a box', () => { boxes = [box('textarea', 'one, two')]; }],
        ['a changed key', () => { boxes = [box('text', 'new', '', 'old')]; }],
        ['a chosen file', () => { boxes = [{...box('file', ''), files: [{}]}]; }],
        ['ticked channels', () => { c.fsel = {k1: 1}; }],
        ['an unfollow that can still be undone', () => { c.$('tu').hidden = false; toast = true; }],
        ['a question on screen', () => { c.$('ask').open = true; }],
        ['a box about to be typed in', () => { c.document.activeElement = box('text', ''); }],
    ]) {
        set();
        assert.equal(now('es'), 0, why);
        quiet();
        assert.equal(now('es'), 1, why + ', gone');
    }
    boxes = [box('text', 'key', '', 'key'), box('search', ''), box('checkbox', 'on')];
    c.document.activeElement = box('checkbox', 'on');
    assert.equal(now('es'), 1, 'nothing changed in the boxes, and a ticked setting is saved already');
    quiet();
    toast = true;
    c.$('tu').hidden = true;
    assert.equal(now('es'), 1, 'a message with nothing to undo');
    quiet();

    c.window.fetch('/now', {cache: 'no-store'});
    assert.equal(now('es'), 1, 'only reading');
    const sent = c.window.fetch('/import', {method: 'POST'});
    assert.equal(now('es'), 0, 'an import on its way');
    answer({});
    await sent;
    assert.equal(now('es'), 1, 'answered');
})().catch(e => { console.error(e); process.exitCode = 1; });

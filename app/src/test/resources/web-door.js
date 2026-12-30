// The pages the address opens while the website is off (argv 2) or asks for its code (argv 3).
const assert = require('node:assert/strict'), vm = require('node:vm');
const settle = () => new Promise(r => setImmediate(r));
function open(script) {
    const p = {intervals: new Set(), reloads: 0, asked: [], status: 0, down: false, els: {}, on: {}};
    const el = id => p.els[id] = p.els[id] || {value: '', textContent: '', focus() {}};
    const document = {hidden: false, getElementById: el, addEventListener: (n, f) => p.on[n] = f};
    const location = {reload() {p.reloads++}, href: 'here'};
    p.document = document; p.location = location; p.later = [];
    vm.runInNewContext(script, {document, location,
        setInterval: f => {p.intervals.add(f); return f}, clearInterval: f => p.intervals.delete(f), setTimeout: f => p.later.push(f),
        fetch(path, o) {p.asked.push([path, o.method || 'GET', o.body]); return p.down ? Promise.reject(new Error('gone')) : Promise.resolve({status: p.status, ok: p.status == 200})}});
    p.look = async () => {for (const f of [...p.intervals]) f(); await settle()};
    return p;
}
(async () => {
    for (const [script, mine, other] of [[process.argv[2], 410, 401], [process.argv[3], 401, 410]]) {
        const p = open(script);
        assert.equal(p.intervals.size, 1);
        p.status = mine; await p.look();
        assert.match(p.asked[0][0], /\/status$/);
        assert.equal(p.reloads, 0, 'still the same: it stays');
        p.down = true; await p.look(); p.down = false;
        p.status = 503; await p.look();
        assert.equal(p.reloads, 0, 'no answer, or a busy TV, changes nothing');
        p.document.hidden = true; const n = p.asked.length; await p.look();
        assert.equal(p.asked.length, n, 'nothing is asked while hidden');
        p.document.hidden = false;
        p.status = other; await p.look();
        assert.equal(p.reloads, 1, 'the other page now');
        const q = open(script);
        q.status = 200; q.on.visibilitychange(); await settle();
        assert.equal(q.reloads, 1, 'the website is open');
        assert.equal(q.intervals.size, 0, 'and looked for no more: a download would start again each time');
        q.later.forEach(f => f());
        assert.match(q.location.href, /^\/sidestream$/);
    }
    const p = open(process.argv[3]), code = p.els.code, said = p.els.said, submit = async () => {p.els.form.onsubmit({preventDefault() {}}); await settle()};
    await submit();
    assert.equal(p.asked.length, 0, 'nothing typed');
    code.value = '111111'; p.status = 403; await submit();
    assert.deepEqual(p.asked[0].slice(1), ['POST', '111111']);
    const wrong = said.textContent;
    assert.ok(wrong); assert.equal(code.value, ''); assert.equal(p.reloads, 0);
    code.value = '111111'; p.status = 429; await submit();
    assert.ok(said.textContent && said.textContent != wrong, 'too many is said differently');
    code.value = '222222'; p.down = true; await submit(); p.down = false;
    assert.ok(said.textContent); assert.equal(code.value, '222222', 'kept to try again');
    assert.equal(p.els.go.disabled, false);
    p.status = 200; await submit();
    assert.equal(p.reloads, 1);
    assert.equal(code.value, '', 'nothing left in the box for the browser to save');
})().catch(e => {console.error(e); process.exitCode = 1});

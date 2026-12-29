// The website's own fetch: a TV that turned it off (410) or asks for its code (401) makes it load itself again; nothing else does.
const assert = require('node:assert/strict'), vm = require('node:vm');
(async () => {
    for (const [status, reloads] of [[200, 0], [400, 0], [403, 0], [404, 0], [410, 1], [401, 1]]) {
        let n = 0;
        const window = {fetch: () => Promise.resolve({status})};
        vm.runInNewContext(process.argv[2], {window, location: {reload() {n++}}});
        await window.fetch('/x');
        await new Promise(r => setImmediate(r));
        assert.equal(n, reloads, 'status ' + status);
    }
    const window = {fetch: () => Promise.reject(new Error('gone'))};
    vm.runInNewContext(process.argv[2], {window, location: {reload() {assert.fail('no answer is no reason')}}});
    await assert.rejects(window.fetch('/x'));
})().catch(e => {console.error(e); process.exitCode = 1});

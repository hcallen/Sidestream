// The phone page's script in each language (argv[2] on): it parses, and its counting and filling-in work.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const all = process.argv.slice(2);
assert.equal(all.length, 12);
all.forEach((page, i) => {
    const src = page.replace(/\{\{[A-Z_]+\}\}/g, '0'); // values as the TV fills them
    new vm.Script(src, {filename: 'language ' + i});
    const c = vm.createContext({});
    vm.runInContext(src.slice(src.indexOf('function fmt('), src.indexOf('function inGrp(')), c);
    assert.equal(c.fmt('%2$s: %1$s', 'a', 'b'), 'b: a');
    assert.equal(c.fmt('%s, %d', 'a', 2), 'a, 2');
    assert.match(c.chans(12), /12/);
    assert.ok(!/%/.test(c.chans(1) + c.of(3, 12, c.chans(12))), c.of(3, 12, c.chans(12)));
    assert.equal(c.of(12, 12, 'all'), 'all');
});

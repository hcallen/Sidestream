// A description's keys on the page (argv: the page, the texts, each text's keys as the TV finds them) are the TV's.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const html = process.argv[2], texts = JSON.parse(process.argv[3]), keys = JSON.parse(process.argv[4]);
const src = html.slice(html.lastIndexOf('<script>') + 8, html.lastIndexOf('</script>'));
const line = start => { const i = src.indexOf(start); assert.ok(i >= 0, start); return src.slice(i, src.indexOf('\n', i)); };
const page = {};
vm.runInNewContext([line('function esc('), line('function noteS(')].join('\n'), page);
assert.ok(texts.length > 0);
texts.forEach((t, i) => assert.equal(JSON.stringify([...page.noteS(t).matchAll(/<kbd>(.*?)<\/kbd>/g)].map(m => m[1])), JSON.stringify(keys[i]), t));
assert.equal(page.noteS('<b> OK'), '&lt;b&gt; <kbd>OK</kbd>');

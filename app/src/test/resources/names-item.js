// The phone page's box for a list of names (argv: the page, a highlighted words item, a hidden chatters item) draws
// each list's own words, and its buttons send "+name" and "-name" under the list's id.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const html = process.argv[2], words = JSON.parse(process.argv[3]), hidden = JSON.parse(process.argv[4]);
const src = html.slice(html.lastIndexOf('<script>') + 8, html.lastIndexOf('</script>')).replace(/\{\{[A-Z_]+\}\}/g, '0');
const line = start => { const i = src.indexOf(start); assert.ok(i >= 0, start); return src.slice(i, src.indexOf('\n', i)); };
const item = src.slice(src.indexOf('function itemS('), src.indexOf("/* A section's settings in boxes"));
const sent = [], box = {value: 'Good Game', focus() {}};
const page = {svIcon: () => '', $: () => box, saveS: o => sent.push(o)};
vm.runInNewContext([line('function esc('), item, line('function addN('), line('function removeN(')].join('\n'), page);

const w = page.itemS(words), h = page.itemS(hidden);
assert.ok(w.includes("placeholder='Word or phrase'") && w.includes('>Highlight</button>'));
assert.ok(w.includes('<div class=nm>gg</div>') && w.includes('>Remove</button>'));
assert.ok(!w.includes('Hide') && !w.includes('Show again'));
assert.ok(h.includes("placeholder='Username'") && h.includes('>Hide</button>') && !h.includes('Remove'));

const button = at => ({getAttribute: n => at[n], focus() {}});
page.addN(button({'data-id': words.id}));
page.removeN(button({'data-id': words.id, 'data-n': 'gg'}));
assert.equal(JSON.stringify(sent), JSON.stringify([{highlightWords_KICK: '+Good Game'}, {highlightWords_KICK: '-gg'}]));

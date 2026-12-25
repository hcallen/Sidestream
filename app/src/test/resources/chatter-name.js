// argv[2]: the page's chatterName function (WebStream.CHATTER_NAME_JS); argv[3]: [[name as drawn, name as the app saves it], ...]
const assert = require('assert');
const chatterName = new Function(process.argv[2] + 'return chatterName;')();
const pairs = JSON.parse(process.argv[3]);
assert.ok(pairs.length >= 6);
for (const [drawn, saved] of pairs) assert.strictEqual(chatterName(drawn), saved, JSON.stringify(drawn));

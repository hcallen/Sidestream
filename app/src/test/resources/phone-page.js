// The phone page's own script (WebPage.PAGE, argv[2]) parses, and its HTML escaper escapes.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const html = process.argv[2];
const a = html.lastIndexOf('<script>'), b = html.lastIndexOf('</script>');
assert.ok(a > 0 && b > a, 'the page has its script');
const src = html.slice(a + 8, b).replace(/\{\{[A-Z_]+\}\}/g, '0'); // placeholders as the TV fills them
new vm.Script(src); // throws a SyntaxError if the script can't run at all
const m = src.match(/function esc\(s\)\{[^\n]*\}/);
assert.ok(m, 'the page defines esc()');
const ctx = {};
vm.runInNewContext(m[0] + ';out=esc("<a href=\'x\'>\\"&</a>");none=esc(null);', ctx);
assert.equal(ctx.out, '&lt;a href=&#39;x&#39;&gt;&quot;&amp;&lt;/a&gt;');
assert.equal(ctx.none, '');

// A second identical playback snapshot must leave the DOM alone.
const nodes = {};
let writes = 0;
function element(id) {
    if (!nodes[id]) nodes[id] = new Proxy({hidden:true, appendChild(){writes++}}, {
        set(target,key,value){writes++;target[key]=value;return true}
    });
    return nodes[id];
}
const page = {$:element,nowRow:s=>s};
vm.runInNewContext(src.slice(src.indexOf('var nowKey='),src.indexOf("$('v').addEventListener('keydown'")),page);
const state = {watching:true,streams:[{title:'Demo'}],twitchPlayer:false,twitchLoginOpen:false};
page.showNow(state);
assert.equal(element('nowBox').hidden,false);
assert.equal(element('twTurboWrap').hidden,false);
assert.equal(element('twTurboDone').hidden,true);
writes=0;
page.showNow(state);
assert.equal(writes,0);
page.showNow({...state,watching:false,twitchPlayer:true});
assert.equal(element('nowBox').hidden,true);
assert.equal(element('twTurboDone').hidden,false);

// A saved YouTube page is sent as its links and the parts they're in; any other file as it is.
const yt = vm.createContext({});
vm.runInContext(src.match(/function slim\(t\)\{[^\n]*\}/)[0], yt);
assert.equal(yt.slim('<html><a href="https://kick.com/demo">x</a>'), '<html><a href="https://kick.com/demo">x</a>');
assert.equal(yt.slim('<!-- saved --><ytd-app class="a"><script>var a="' + 'x'.repeat(99) + '"</script><ytd-guide-section-renderer b><svg></svg>'
    + '<a href="/@demo" title="a > b">Demo</a></ytd-guide-section-renderer></ytd-app>'),
    '<ytd-app class="a">\n<ytd-guide-section-renderer b>\n<a href="/@demo" title="a > b">\n</ytd-guide-section-renderer>\n</ytd-app>');

// The question "was the Twitch code entered?" stops while the page is hidden and goes on when it shows again, one at a time.
(async () => {
    const asked = [], timers = new Set(), seen = [];
    let answer, code = 'waiting';
    const document = {hidden: false, addEventListener(name, fn) { if (name === 'visibilitychange') seen.push(fn); }};
    const tw = vm.createContext({
        document, K: '', say() {}, $: () => ({}), location: {reload() {}},
        fetch(path) { asked.push(path); return new Promise(done => { answer = () => done({json: async () => ({state: code, message: ''})}); }); },
        setTimeout(fn) { timers.add(fn); return fn; }, clearTimeout(fn) { timers.delete(fn); },
    });
    const settle = () => new Promise(done => setImmediate(done));
    const show = hidden => { document.hidden = hidden; seen.forEach(fn => fn()); };
    const tick = () => { const due = [...timers]; timers.clear(); due.forEach(fn => fn()); };
    vm.runInContext(src.slice(src.indexOf('var twT'), src.indexOf('function copyCode()')), tw);
    show(false);
    assert.equal(asked.length, 0, 'no code waiting: nothing to ask');
    vm.runInContext('twPoll()', tw);
    show(true);
    show(false);
    assert.equal(asked.length, 1, 'still waiting for the first answer');
    answer(); await settle();
    assert.equal(timers.size, 1);
    tick();
    assert.equal(asked.length, 2);
    answer(); await settle();
    show(true);
    tick();
    assert.equal(asked.length, 2, 'hidden: not asked');
    assert.equal(timers.size, 0);
    show(false);
    assert.equal(asked.length, 3, 'shown again: asked at once');
    code = 'done';
    answer(); await settle();
    timers.clear(); // the page reloads itself after a moment
    show(false);
    assert.equal(asked.length, 3, 'signed in: no more questions');
})().catch(e => { console.error(e); process.exitCode = 1; });

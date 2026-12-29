const assert = require('node:assert/strict');
const read = new (require('node:vm').Script)(process.argv[2]);
let asks = 0; // how often a line is asked whether it sits in the banner
function card(id, kind, fields) {
    return {id, tagName: kind.toUpperCase(), getAttribute() { return ''; },
        closest() { asks++; return this.inBanner ? this : null; }, // the pinned message's element sits in the page's banner
        querySelector(selector) {
            for (const key of selector.split(',')) {
                const textContent = key === '#author-name' ? 'Demo 42' : fields[key];
                if (textContent) return {textContent, firstChild: {nodeType: 3, nodeValue: textContent}};
            }
        }};
}
const lines = [
    card('a', 'yt-live-chat-text-message-renderer', {'#message': 'hello'}),
    card('b', 'yt-live-chat-paid-message-renderer', {'#purchase-amount': 'US$4.99'}),
    card('c', 'yt-live-chat-paid-message-renderer', {'#purchase-amount-chip': '2,50 €', '#message': 'hi'})
];
const support = [
    card('d', 'yt-live-chat-paid-sticker-renderer', {'#purchase-amount-chip': '₹100'}),
    card('e', 'yt-live-chat-membership-item-renderer', {}),
    card('f', 'ytd-sponsorships-live-chat-gift-purchase-announcement-renderer',
        {'#header-primary-text': 'Demo 42 gifted 5 memberships'})
];
const env = {window: {}, document: {
    querySelector() { return {}; },
    querySelectorAll(selector) { return selector.includes('text-message') ? lines : support; }
}};
const poll = () => JSON.parse(read.runInNewContext(env)).o;
const events = poll();
assert.deepEqual(events.map(e => e.k || (e.paid ? 'paid' : 'text')),
    ['text', 'paid', 'paid', 'sticker', 'member', 'gift']);
assert.deepEqual(events.map(e => e.a), ['', 'US$4.99', '2,50 €', '₹100', '', '']);
assert.equal(events[5].g, 5);
asks = 0;
assert.deepEqual(poll(), []);
assert.equal(asks, 0, 'lines read before are passed over at once');

// A reply: the person is on a button (the points crown is one too, and isn't a reply), their message comes when asked for.
function reply(id, icon, said) {
    const c = card(id, 'yt-live-chat-text-message-renderer', {'#message': said});
    c.data = {beforeContentButtons: [{buttonViewModel: {iconName: icon, title: '@Comet-Kid', onTap: {innertubeCommand:
        {showEngagementPanelEndpoint: {identifier: {tag: 'PAreply_thread'}, globalConfiguration: {params: 'p-' + id}}}}}}]};
    return c;
}
const paid = message => ({a: [{liveChatItemDisplayListRenderer: {items: [{liveChatTextMessageRenderer: {message: {runs: [{text: 'the reply'}]}}}]}},
    {liveChatItemDisplayRenderer: {item: {liveChatPaidMessageRenderer: message}}}]});
const settle = () => new Promise(resolve => setImmediate(resolve));
(async () => {
    let now = 1000, answer, asked = [];
    env.window.__rwQ = {join: false, lines: true};
    env.Date = {now: () => now};
    env.window.ytcfg = {get: key => key};
    env.fetch = (url, o) => { asked.push(JSON.parse(o.body)); return new Promise((resolve, reject) => { answer = {give: v => resolve({json: () => v}), fail: reject}; }); };
    lines.push(reply('r1', 'MESSAGE', 'thanks'), reply('r2', 'CROWN_FILLED', 'first'));
    const all = JSON.parse(read.runInNewContext(env));
    let got = all.o;
    assert.equal(all.w, 1, 'one is waited for: not a quiet chat');
    assert.deepEqual(got.map(e => e.id), ['r2'], 'the others go on while the reply waits for what it answers');
    assert.equal(got[0].r, null);
    assert.deepEqual(asked, [{context: 'INNERTUBE_CONTEXT', panelId: 'PAreply_thread', params: 'p-r1'}]);
    answer.give(paid({message: {runs: [{text: 'great show '}, {emoji: {emojiId: '🎉'}},
        {emoji: {isCustomEmoji: true, shortcuts: [':wave:'], image: {thumbnails: [{url: 'small'}, {url: 'https://pics.example/w'}]}}}]}}));
    await settle();
    got = poll();
    assert.deepEqual(got.map(e => [e.id, e.r]), [['r1', {u: '@Comet-Kid', p: [['great show '], ['🎉'], [':wave:', 'https://pics.example/w']]}]]);
    assert.deepEqual(poll(), []);
    assert.equal(asked.length, 1, 'asked once');

    lines.push(reply('r3', 'MESSAGE', 'wow'));
    assert.deepEqual(poll(), []);
    answer.give(paid({purchaseAmountText: {simpleText: '$5.00'}})); // a Super Chat without words: how much
    await settle();
    assert.deepEqual(poll()[0].r.p, [['$5.00']]);

    lines.push(reply('r4', 'MESSAGE', 'hey'));
    assert.deepEqual(poll(), []);
    answer.fail(new Error('offline'));
    await settle();
    assert.deepEqual(poll().map(e => e.r), [{u: '@Comet-Kid', p: []}], 'not to be had: still who it answers');

    lines.push(reply('r5', 'MESSAGE', 'slow'));
    now += 2400;
    assert.deepEqual(poll(), []);
    now += 2400;
    assert.deepEqual(poll(), []);
    now += 200;
    assert.deepEqual(poll().map(e => e.id), ['r5'], 'no longer than two and a half seconds');

    // Joining: nothing until the replies have what they answer (none is asked for past the last 40 lines), then all in order.
    env.window.__rwQ.join = true;
    asked = [];
    lines.length = 0;
    lines.push(reply('old', 'MESSAGE', 'too old to show'), ...Array.from({length: 38}, (_, i) => card('n' + i, 'yt-live-chat-text-message-renderer', {'#message': 'hi'})),
        reply('r6', 'MESSAGE', 'before'), card('r7', 'yt-live-chat-text-message-renderer', {'#message': 'last'}));
    assert.deepEqual(JSON.parse(read.runInNewContext(env)), {o: [], w: 1, ok: true});
    answer.give(paid({message: {runs: [{text: 'hello'}]}}));
    await settle();
    got = poll();
    assert.deepEqual(asked.map(a => a.params), ['p-r6']);
    assert.deepEqual(got.slice(-3).map(e => [e.id, e.r && e.r.p]), [['n37', null], ['r6', [['hello']]], ['r7', null]]);
    assert.equal(got.length, 41);

    // A reply still waiting as new lines push it out of the last 40: it comes with the rest, in its place, not at the end later.
    lines.length = 0;
    lines.push(reply('r9', 'MESSAGE', 'pushed out'), ...Array.from({length: 39}, (_, i) => card('p' + i, 'yt-live-chat-text-message-renderer', {'#message': 'hi'})));
    assert.equal(JSON.parse(read.runInNewContext(env)).w, 1);
    lines.push(card('new', 'yt-live-chat-text-message-renderer', {'#message': 'newer'}));
    got = poll();
    assert.deepEqual([got.length, got[0].id, got[0].r.u, got[40].id], [41, 'r9', '@Comet-Kid', 'new']);
    asked = ['p-r6'];

    // Only counted for Chat stats, its lines not shown: nothing is asked for, nothing waits.
    env.window.__rwQ = {join: false, lines: false};
    lines.push(reply('r8', 'MESSAGE', 'unseen'));
    assert.deepEqual(poll().map(e => [e.id, e.r]), [['r8', null]]);
    assert.equal(asked.length, 1);

    // The pinned message: on the page as one more chat message, inside the banner. It's told apart (pin), never a
    // line of the chat, read after read, and gone from the answer once the banner is.
    env.window.__rwQ = {join: false, lines: true};
    const pinned = card('pin1', 'yt-live-chat-text-message-renderer', {'#message': 'Rules: be kind'});
    pinned.inBanner = true;
    lines.unshift(pinned); // the banner comes before the list on the page
    let whole = JSON.parse(read.runInNewContext(env));
    assert.deepEqual(whole.o, [], 'not a chat line');
    assert.deepEqual([whole.pin.id, whole.pin.u, whole.pin.p], ['pin1', 'Demo 42', [['Rules: be kind']]]);
    lines.push(card('after', 'yt-live-chat-text-message-renderer', {'#message': 'hello again'}));
    whole = JSON.parse(read.runInNewContext(env));
    assert.deepEqual(whole.o.map(e => e.id), ['after']);
    assert.equal(whole.pin.id, 'pin1', 'still pinned: said with every read');
    lines.shift();
    assert.equal(JSON.parse(read.runInNewContext(env)).pin, null, 'unpinned');
    // A Super Chat in the banner isn't a pinned message.
    const ticker = card('paid1', 'yt-live-chat-paid-message-renderer', {'#purchase-amount': '$5.00'});
    ticker.inBanner = true;
    lines.unshift(ticker);
    whole = JSON.parse(read.runInNewContext(env));
    assert.deepEqual([whole.o, whole.pin], [[], null]);
    lines.shift();
    // On joining, only the chat's own last lines count: the banner's message doesn't take one of their places.
    lines.length = 0;
    lines.push(pinned, ...Array.from({length: 41}, (_, i) => card('j' + i, 'yt-live-chat-text-message-renderer', {'#message': 'hi'})));
    env.window.__rwQ = {join: true, lines: true};
    whole = JSON.parse(read.runInNewContext(env));
    assert.deepEqual([whole.o.length, whole.o[0].id, whole.o[40].id, whole.pin.id], [41, 'j0', 'j40', 'pin1']);
    lines.length = 0;

    // Switched off while a reply waits: it's still read (and counted) at once.
    env.window.__rwQ.lines = true;
    lines.push(reply('r10', 'MESSAGE', 'waiting'));
    assert.deepEqual(poll(), []);
    env.window.__rwQ.lines = false;
    assert.deepEqual(poll().map(e => e.id), ['r10']);
})().catch(e => { console.error(e); process.exit(1); });

// WebStream.YT_FILTER on a replay page's rows: with support hidden, support with words is drawn plain, without it hidden.
const assert = require('node:assert/strict');
/** An element with these children, linked as a page's are: text, or another element. */
function holding(...kids) {
    const nodes = kids.map(k => (typeof k === 'string' ? {nodeType: 3, nodeValue: k, textContent: k} : k));
    nodes.forEach((n, i) => { n.nextSibling = nodes[i + 1] || null; });
    return {nodeType: 1, tagName: 'SPAN', firstChild: nodes[0] || null, textContent: nodes.map(n => n.textContent).join('')};
}
/** {@code user}: what's in its #author-name. */
function row(tag, user, message) {
    const attrs = {};
    return {
        tagName: tag.toUpperCase(), nodeType: 1, attrs,
        querySelector(s) {
            if (s === '#author-name') return holding(...[].concat(user));
            if (s === '#message') return message === undefined ? null : holding(message);
            return null;
        },
        getAttribute() { return ''; },
        closest() { return null; }, // none of these is in the page's banner
        setAttribute(k) { attrs[k] = true; },
        removeAttribute(k) { delete attrs[k]; },
    };
}
const rows = [
    row('yt-live-chat-text-message-renderer', 'a', 'hello'),
    row('yt-live-chat-paid-message-renderer', 'b', 'thanks for the stream'),
    row('yt-live-chat-paid-message-renderer', 'c', ''),
    row('yt-live-chat-membership-item-renderer', 'd', 'a year already'),
    row('yt-live-chat-membership-item-renderer', 'e'),
    row('yt-live-chat-paid-sticker-renderer', 'f'),
    row('ytd-sponsorships-live-chat-gift-redemption-announcement-renderer', 'g'),
];
const doc = {body: {}, querySelectorAll: () => rows};
const ctx = {window: {}, document: doc, MutationObserver: class { observe() {} disconnect() {} }};
const run = (names, nosup) => require('node:vm').runInNewContext(process.argv[2] + '(' + JSON.stringify(names) + ',' + nosup + ')', ctx);
const state = () => rows.map(r => r.attrs['data-rw-hidden'] ? 'hidden' : r.attrs['data-rw-plain'] ? 'plain' : 'as is').join(',');
run([], true);
// Words with support: drawn like any message. Support with nothing said (a Super Chat too, as in live chat): hidden.
assert.equal(state(), 'as is,plain,hidden,plain,hidden,hidden,hidden');
run(['d'], true);
assert.equal(state(), 'as is,plain,hidden,hidden,hidden,hidden,hidden');
run([], false); // support shown: every row as YouTube draws it
assert.equal(state(), 'as is,as is,as is,as is,as is,as is,as is');
run(['b'], false);
assert.equal(state(), 'as is,hidden,as is,as is,as is,as is,as is');

// Hidden chatters are found by the name alone: not its "@" or capitals, nor the words of a badge beside it.
rows.length = 0;
rows.push(row('yt-live-chat-text-message-renderer', ['\n  @TrollName ', holding('Moderator')], 'hi'),
    row('yt-live-chat-text-message-renderer', ['Comet Kid', holding('TrollName')], 'hi'));
run(JSON.parse(process.argv[4]), false); // typed "@TROLLName", as the app saves it
assert.equal(state(), 'hidden,as is');
// The line reader (LiveChat.YT_READ, argv[3]) says the same names.
doc.querySelector = () => ({});
doc.querySelectorAll = s => (s.includes('text-message') ? rows : []);
const read = JSON.parse(require('node:vm').runInNewContext(process.argv[3], ctx)).o;
assert.deepEqual(read.map(l => l.u), ['@TrollName', 'Comet Kid']);

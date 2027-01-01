// The website's Following list (argv: the page), drawn by the page's own script over a small stand-in for the browser's
// page: what is ticked, typed or pressed there leaves the other rows and the keyboard alone, and what is gone lets go.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const html = process.argv[2];
const src = html.slice(html.lastIndexOf('<script>') + 8, html.lastIndexOf('</script>')).replace(/\{\{[A-Z_]+\}\}/g, '0');
const cut = (from, to) => { const i = src.indexOf(from), j = src.indexOf(to, i); assert.ok(i >= 0 && j > i, from); return src.slice(i, j); };

let active = null, made = 0;
const plain = s => s.replace(/&(amp|lt|gt|quot|#39);/g, (m, w) => ({amp: '&', lt: '<', gt: '>', quot: '"', '#39': "'"}[w]));
class El {
    constructor(tag, at = {}) {
        made++;
        Object.assign(this, {tagName: tag.toUpperCase(), at, kids: [], parentNode: null, text: '', hidden: 'hidden' in at, value: at.value || '', checked: 'checked' in at, type: at.type || (tag === 'button' ? 'submit' : '')});
        this.dataset = {};
        for (const n in at) if (n.startsWith('data-')) this.dataset[n.slice(5)] = at[n];
        const names = new Set((at.class || '').split(' ').filter(Boolean));
        this.classList = {contains: c => names.has(c), toggle: c => { if (!names.delete(c)) names.add(c); }};
    }
    get id() { return this.at.id || ''; }
    getAttribute(n) { return n in this.at ? this.at[n] : null; }
    get children() { return this.kids; }
    get firstChild() { return this.kids[0] || null; }
    get nextSibling() { const l = this.parentNode.kids; return l[l.indexOf(this) + 1] || null; }
    get textContent() { return this.text + this.kids.map(k => k.textContent).join(''); }
    set textContent(t) { this.kids = []; this.text = t; }
    set innerHTML(h) {
        this.kids.forEach(k => { if (k.contains(active)) active = null; k.parentNode = null; });
        this.kids = []; this.text = '';
        let on = this;
        for (const [, end, tag, more, words] of h.matchAll(/<(\/?)([a-z][\w-]*)((?:\s+[\w-]+(?:=(?:"[^"]*"|'[^']*'|[^\s>"'][^\s>]*))?)*)\s*>|([^<]+)/g)) {
            if (words) on.text += plain(words);
            else if (end) { assert.equal(on.tagName, tag.toUpperCase()); on = on.parentNode; }
            else {
                const at = {};
                for (const [, n, v = ''] of more.matchAll(/([\w-]+)(?:=("[^"]*"|'[^']*'|[^\s>"'][^\s>]*))?/g)) at[n] = plain(v.replace(/^(["'])(.*)\1$/s, '$2'));
                const e = on.insertBefore(new El(tag, at), null);
                if (!['input', 'img', 'br'].includes(tag)) on = e;
            }
        }
        assert.equal(on, this, 'every element is closed');
    }
    // As in a browser: what is taken out, also to go elsewhere, loses the keyboard.
    removeChild(x) { assert.equal(x.parentNode, this); if (x.contains(active)) active = null; this.kids.splice(this.kids.indexOf(x), 1); x.parentNode = null; }
    insertBefore(x, at) { if (x.parentNode) x.parentNode.removeChild(x); this.kids.splice(at ? this.kids.indexOf(at) : this.kids.length, 0, x); x.parentNode = this; return x; }
    contains(x) { for (; x; x = x.parentNode) if (x === this) return true; return false; }
    matches(q) { return q.split(',').some(one => one[0] === '.' ? this.classList.contains(one.slice(1)) : one[0] === '[' ? one.slice(1, -1) in this.at : one.toUpperCase() === this.tagName); }
    closest(q) { for (let e = this; e; e = e.parentNode) if (e.matches(q)) return e; return null; }
    querySelectorAll(q) { return this.kids.flatMap(k => [...(k.matches(q) ? [k] : []), ...k.querySelectorAll(q)]); }
    querySelector(q) { return this.querySelectorAll(q)[0] || null; }
    focus() { active = this; }
    /** What the page's own on… attribute does. */
    on(what, event) { return vm.runInContext('(function(event){' + this.at['on' + what] + '})', page).call(this, event); }
}
const els = {}, $ = id => els[id] || (els[id] = new El('div', {id})), sent = [], said = [];
let tv, refuse = null;
const page = vm.createContext({$, document: {get activeElement() { return active; }, createElement: t => new El(t), addEventListener() {}}, location: {hash: '#following'}, K: '',
    svIcon: () => '', say: t => said.push(t), lost(e) { throw e; }, onlyF: null, clearTimeout() {}, setTimeout() {},
    fetch: async (u, o) => { if (o && o.body) sent.push(JSON.parse(o.body)); const t = JSON.stringify(tv); const no = o && o.body && refuse; return {ok: !no, text: async () => no || (o && o.body ? 'Saved' : t), json: async () => JSON.parse(t)}; }});
vm.runInContext([cut('function hold(', 'function histDraw('), cut('function put(', '\n'), cut('var F={follows', '// Ticks the followed channels')].join('\n'), page);

const follow = (id, service = 'KICK', groups = []) => ({key: service.toLowerCase() + ':' + id, id, name: id, service, label: service, avatar: 'https://example.com/' + id + '.png', in: [], groups});
const have = (follows, groups = []) => { tv = {follows, groups: groups.map(name => ({name, count: 1, holds: '1 channel'})), categories: [], shows: [{id: 'all', label: 'Everyone'}], sorts: [{id: 'az', label: 'A-Z'}]}; };
const settle = () => new Promise(done => setTimeout(done, 5));
const load = async () => { page.loadF(); await settle(); };
const rows = () => $('flist').kids.filter(e => e.dataset.k), keys = () => rows().map(e => e.dataset.k), row = k => rows().find(e => e.dataset.k === k);
const part = (k, tag, words) => row(k).querySelectorAll(tag).find(b => b.textContent.includes(words));
const box = k => row(k).querySelector('input'), nameBox = k => row(k).querySelectorAll('input')[1];
const bar = () => [$('fbulk').hidden, $('fbn').textContent];
const lit = id => $(id).kids.filter(c => c.classList.contains('on')).map(c => c.textContent);

(async () => {
    // One ticked: its own look and the bar, with nothing made anew and the keyboard still on the box.
    have([follow('ash'), follow('birch'), follow('cedar', 'RUMBLE')], ['Evening']);
    await load();
    assert.deepEqual(keys(), ['kick:ash', 'kick:birch', 'rumble:cedar']);
    let was = rows();
    const tick = (k, on) => { box(k).checked = on; box(k).focus(); box(k).on('change'); };
    made = 0;
    tick('kick:birch', true);
    assert.equal(made, 0, 'nothing is made for a tick');
    assert.deepEqual(rows(), was);
    assert.deepEqual(rows().map(e => e.classList.contains('sel')), [false, true, false]);
    assert.deepEqual(bar(), [false, '1 selected']);
    assert.equal(active, box('kick:birch'));
    tick('kick:birch', false);
    assert.equal(row('kick:birch').classList.contains('sel'), false);
    assert.equal(bar()[0], true);

    // All ticked, then none, by the bar's buttons: the same rows.
    page.selAll();
    assert.deepEqual(rows().map(e => [e.classList.contains('sel'), box(e.dataset.k).checked]), [[true, true], [true, true], [true, true]]);
    page.bulkDone('Hidden');
    assert.deepEqual(rows().map(e => [e.classList.contains('sel'), box(e.dataset.k).checked]), [[false, false], [false, false], [false, false]]);
    assert.deepEqual(rows(), was);

    // Its groups opened with the keyboard: only that row is made again, and the keyboard is on the same button.
    part('kick:birch', 'button', 'Groups').focus();
    active.on('click');
    assert.equal(active, part('kick:birch', 'button', 'Groups'));
    assert.deepEqual([rows()[0] === was[0], rows()[1] === was[1], rows()[2] === was[2]], [true, false, true]);

    // A group name half typed there outlives a tick, a search that leaves the row out, and a group pressed beside it.
    const type = (k, t) => { nameBox(k).focus(); nameBox(k).value = t; nameBox(k).on('input'); };
    type('kick:birch', 'Late ni');
    tick('kick:ash', true);
    assert.equal(nameBox('kick:birch').value, 'Late ni');
    was = rows();
    $('fq').focus();
    $('fq').value = 'b';
    page.renderF();
    assert.deepEqual(keys(), ['kick:birch']);
    assert.equal(rows()[0], was[1], 'a row still listed is not made again for a letter typed');
    assert.equal(active, $('fq'));
    $('fq').value = 'as';
    page.renderF();
    assert.deepEqual(keys(), ['kick:ash']);
    $('fq').value = 'zzz';
    page.renderF();
    assert.ok($('flist').textContent.includes('No channels match.'));
    $('fq').value = '';
    page.renderF();
    assert.deepEqual(keys(), ['kick:ash', 'kick:birch', 'rumble:cedar']);
    assert.ok(!$('flist').textContent.includes('No channels match.'));
    assert.equal(nameBox('kick:birch').value, 'Late ni');
    assert.equal(box('kick:ash').checked, true, 'still ticked');
    part('kick:birch', 'button', 'Evening').focus();
    active.on('click');
    assert.deepEqual({...sent.pop()}, {action: 'group_add', keys: ['kick:birch'], group: 'Evening'});
    have([follow('ash'), follow('birch', 'KICK', ['Evening']), follow('cedar', 'RUMBLE')], ['Evening']);
    await settle();
    assert.equal(active, part('kick:birch', 'button', '✓ Evening'));
    assert.equal(nameBox('kick:birch').value, 'Late ni');

    // Added: the box is empty from then on, and a new group for the ticked ones is asked for as a new one.
    nameBox('kick:birch').on('keydown', {key: 'Enter', preventDefault() {}});
    assert.deepEqual({...sent.pop()}, {action: 'group_create', keys: ['kick:birch'], group: 'Late ni'});
    have([follow('ash'), follow('birch', 'KICK', ['Evening', 'Late ni']), follow('cedar', 'RUMBLE')], ['Evening', 'Late ni']);
    await settle();
    assert.equal(nameBox('kick:birch').value, '');
    $('fbnewIn').value = 'Trees';
    page.saveBulkNewG();
    assert.deepEqual({...sent.pop()}, {action: 'group_create', keys: ['kick:ash'], group: 'Trees'});
    await settle();

    // Unfollowed with the keyboard: it goes on to the next channel's Unfollow.
    part('kick:ash', 'button', 'Unfollow').focus();
    have([follow('birch'), follow('cedar', 'RUMBLE')], ['Evening', 'Late ni']);
    await load();
    assert.equal(active, part('kick:birch', 'button', 'Unfollow'));

    // Another order: each row goes to its place, none is made again.
    was = rows();
    tv.follows = [{...follow('birch'), rank: [2]}, {...follow('cedar', 'RUMBLE'), rank: [1]}];
    await load();
    assert.deepEqual(rows(), [was[1], was[0]]);

    // Filtered to a service whose last channel goes, or to a group deleted on the TV: everyone again, with that chip lit.
    page.fsvc = 'RUMBLE';
    page.renderF();
    assert.deepEqual(keys(), ['rumble:cedar']);
    have([follow('ash'), follow('birch', 'KICK', ['Evening'])], ['Evening', 'Late ni']);
    await load();
    assert.deepEqual(keys(), ['kick:ash', 'kick:birch']);
    assert.equal(lit('fchips').length, 1);
    assert.ok(lit('fchips')[0].startsWith('All'));
    page.setGrp('Evening');
    assert.deepEqual(keys(), ['kick:birch']);
    await load();
    assert.deepEqual(keys(), ['kick:birch'], 'a group still there stays chosen');
    have([follow('ash'), follow('birch')], ['Late ni']);
    await load();
    assert.deepEqual(keys(), ['kick:ash', 'kick:birch']);
    assert.deepEqual(lit('fgchips'), ['Everyone']);
    page.setGrp(' none');
    await load();
    assert.ok(lit('fgchips')[0].startsWith('Not in a group'), 'Not in a group is a choice of its own');
    page.setGrp('');

    // Ticked here, then unfollowed on the TV: not counted any more once the list is loaded again.
    tick('kick:ash', true);
    tick('kick:birch', true);
    assert.deepEqual(bar(), [false, '2 selected']);
    have([follow('birch')], ['Late ni']);
    await load();
    assert.deepEqual(bar(), [false, '1 selected']);
    assert.deepEqual(Object.keys(page.fsel), ['kick:birch']);

    // Refused by the TV (the group was deleted there meanwhile): what it says is shown, and the ticks stay for another try.
    refuse = 'Not there any more';
    page.addSelToGroup({value: 'Late ni'});
    await settle();
    assert.deepEqual({...sent.pop()}, {action: 'group_add', keys: ['kick:birch'], group: 'Late ni'});
    assert.equal(said.pop(), 'Not there any more');
    assert.deepEqual(Object.keys(page.fsel), ['kick:birch']);
    refuse = null;
    page.addSelToGroup({value: 'Late ni'});
    await settle();
    assert.equal(said.pop(), 'Saved');
    assert.deepEqual(Object.keys(page.fsel), [], 'done: nothing stays ticked');

    // Changed here and changed back on the TV: the list looked at again says what it did before, but the page doesn't.
    page.loadF(true);
    await settle();
    tv.follows[0].hidden = true;
    page.editF({action: 'hide', keys: ['kick:birch']});
    await settle();
    assert.ok(row('kick:birch').textContent.includes('Hidden'));
    delete tv.follows[0].hidden;
    page.loadF(true);
    await settle();
    assert.ok(!row('kick:birch').textContent.includes('Hidden'));
})().catch(e => { console.error(e); process.exitCode = 1; });

// The page's clean-up (argv: the page): the inactive channels are ticked, the ones it couldn't tell for are shown alone,
// unticked, by a button that also brings everyone back.
const assert = require('node:assert/strict');
const vm = require('node:vm');
const html = process.argv[2];
const src = html.slice(html.lastIndexOf('<script>') + 8, html.lastIndexOf('</script>')).replace(/\{\{[A-Z_]+\}\}/g, '0');
const cut = (from, to) => { const i = src.indexOf(from), j = src.indexOf(to, i); assert.ok(i >= 0 && j > i, from); return src.slice(i, j); };
const els = {}, $ = id => els[id] || (els[id] = {value: '', hidden: false, innerHTML: '', textContent: '', firstChild: {textContent: ''}});
const said = [], page = {$, svIcon: () => '', say: t => said.push(t), cleanSaid: t => { $('cleanOut').textContent = t; }, watchCheck() {}, endCheck() {}, lost() { throw Error('lost'); }, K: '', setTimeout, JSON, Object,
    answer: null, fetch: () => Promise.resolve({json: () => page.answer})};
vm.createContext(page);
vm.runInContext([cut('var F={follows', '\n'), cut('function fmt(', "document.addEventListener('visibilitychange'"), cut('function put(', '\n'), cut('function pickF(', 'function avErr('), cut('function selF(', '\n'), cut('function setGrp(', '\n'), cut('var untoldF=', 'function unF('),
    "var drawnF=[];function rowsF(l){drawnF=l}function tickF(){}"].join('\n'), page);
const follow = key => ({key, id: key, name: key, service: 'KICK', label: 'Kick', in: key == 'live' ? ['live'] : [], groups: []});
page.F = {follows: ['live', 'quiet', 'untold1', 'untold2'].map(follow), groups: [], shows: [{id: 'all', label: 'Everyone'}, {id: 'live', label: 'Live now'}], sorts: [{id: 'az', label: 'A-Z'}],
    categories: [{ref: 'c', name: 'Chess', service: 'KICK', label: 'Kick', groups: []}]};
const list = () => page.drawnF.map(f => '<' + f.key + (page.fsel[f.key] ? '+' : '') + '>').join(''), button = $('cleanMore'), press = () => page.onlyUntold();
const find = async answer => { page.answer = answer; page.findInactive({}); await new Promise(r => setTimeout(r, 5)); };
(async () => {
    page.renderF();
    $('fshow').value = 'live'; // another choice was on: the ones found would have been out of sight
    await find({keys: ['quiet'], unknown: ['untold1', 'untold2'], said: 'Inactive', untold: "Couldn't tell for 2 channels."});
    assert.equal(list(), '<quiet+><live><untold1><untold2>');
    assert.equal(button.hidden, false);
    assert.equal(button.firstChild.textContent, "Show the ones it couldn't tell for");
    press();
    assert.equal(list(), '<untold1><untold2>', 'only those, none ticked');
    assert.equal($('cleanOut').textContent, "Couldn't tell for 2 channels.", 'nothing said of ticks');
    assert.equal($('fbulk').hidden, true);
    assert.ok(!$('fcats').innerHTML.includes('Chess'), 'channels only');
    assert.equal(button.firstChild.textContent, 'Show everyone');
    press();
    assert.equal(list(), '<quiet+><live><untold1><untold2>', 'the ones found are ticked again');
    assert.ok($('cleanOut').textContent.includes('Unfollow the selected channels'));
    // The TV can't be reached at the next check: everyone is back, since the button that would do it is gone.
    press();
    const answers = page.fetch;
    page.fetch = () => Promise.reject(Error());
    page.lost = () => said.push('lost');
    await find(null);
    assert.equal(said.pop(), 'lost');
    assert.ok(list().includes('<live>') && button.hidden);
    page.fetch = answers;
    await find({keys: ['quiet'], unknown: ['untold1', 'untold2'], said: 'Inactive', untold: "Couldn't tell for 2 channels."});
    // None inactive: still a way to see the ones it couldn't tell for; all told: no button, and everyone is back.
    press();
    await find({keys: [], unknown: ['untold1'], said: 'No inactive channels found.', untold: "Couldn't tell for 1 channel."});
    assert.equal(button.hidden, false);
    press();
    assert.equal(list(), '<untold1>');
    await find({keys: [], unknown: [], said: 'No inactive channels found.', untold: ''});
    assert.equal(button.hidden, true);
    assert.equal(list(), '<live><quiet><untold1><untold2>');

    // The groups' chips, list and choices are drawn when they change, not for each letter typed or channel ticked.
    const drawn = {};
    for (const id of ['fchips', 'fgchips', 'fbgrp', 'fglist']) { drawn[id] = 0; els[id] = {html: '', set innerHTML(v) { this.html = v; drawn[id]++; }, get innerHTML() { return this.html; }}; }
    page.F.groups = [{name: 'Evening', count: 1, holds: '1 channel'}];
    page.renderF();
    assert.deepEqual(drawn, {fchips: 1, fgchips: 1, fbgrp: 1, fglist: 1});
    assert.ok(['fgchips', 'fbgrp', 'fglist'].every(id => $(id).innerHTML.includes('Evening')));
    $('fq').value = 'qui';
    page.renderF();
    page.selF('quiet', true, {closest() {}});
    assert.equal(list(), '<quiet+>');
    assert.deepEqual(drawn, {fchips: 1, fgchips: 1, fbgrp: 1, fglist: 1});
    page.F.groups = [{name: 'Evening', count: 2, holds: '2 channels'}];
    page.renderF();
    assert.deepEqual(drawn, {fchips: 1, fgchips: 2, fbgrp: 1, fglist: 2});
    page.setGrp('Evening');
    assert.deepEqual(drawn, {fchips: 1, fgchips: 3, fbgrp: 1, fglist: 2});
})().catch(e => { console.error(e); process.exit(1); });

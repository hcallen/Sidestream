const assert = require('node:assert/strict');
const timers = new Set(), requests = [], updates=[];
let visibility, ok=true, reloads=0, unsent=false, off=false;
const document = {hidden:true, body:{classList:{add(){off=true},remove(){off=false}}},addEventListener(name, fn){if(name==='visibilitychange') visibility=fn}};
function schedule(fn){timers.add(fn); return fn}
function fetch(path){requests.push(path);return Promise.resolve({ok,text:async()=>'',json:async()=>({watching:true})})}
require('node:vm').runInNewContext(process.argv[2]+'\npoll()', {
    document, fetch, K:'', setInterval:schedule, setTimeout:schedule,
    clearTimeout:fn=>timers.delete(fn),clearInterval:fn=>timers.delete(fn), unsaved:()=>unsent,
    showNow:o=>updates.push(o.watching), location:{reload(){reloads++}}, $:()=>({})
});
const settle=()=>new Promise(resolve=>setImmediate(resolve));
(async()=>{
    for(const fn of [...timers]) fn();
    await settle();
    assert.deepEqual(requests, []);
    document.hidden=false;
    visibility();
    await settle();
    assert.deepEqual(requests, ['/now']);
    assert.deepEqual(updates,[true]);
    assert.equal(timers.size,1);
    document.hidden=true;
    visibility();
    assert.equal(timers.size,0);
    document.hidden=false;
    visibility();
    document.hidden=true;
    visibility();
    await settle();
    assert.deepEqual(requests,['/now','/now']);
    assert.equal(updates.length,1);
    assert.equal(timers.size,0);
    document.hidden=false;
    ok=false;
    visibility();
    await settle();
    assert.equal(timers.size,1);
    assert.equal(updates.length,1);
    // Back while something is typed or ticked and not sent: it stays, and the page goes on as before.
    assert.equal(off,true);
    ok=unsent=true;
    visibility();
    await settle();
    assert.equal(reloads,0,'nothing unsaved is lost');
    assert.equal(off,false,'connected again');
    assert.equal(updates.length,2);
    ok=unsent=false;
    visibility();
    await settle();
    assert.equal(off,true);
    ok=true;
    visibility();
    await settle();
    assert.equal(reloads,1);
})().catch(e=>{console.error(e);process.exitCode=1});

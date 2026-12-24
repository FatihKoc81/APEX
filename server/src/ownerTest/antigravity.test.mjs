import test from 'node:test';
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {createOwnerAntigravity,mountOwnerAntigravity,ANTIGRAVITY_AGENT,ANTIGRAVITY_MODEL} from './antigravity.mjs';
import {createEncryptedMultiStore} from './multi-engine.mjs';
const fakeKey='A'.repeat(39),hash=s=>createHash('sha256').update(s).digest('hex');
const clone=x=>JSON.parse(JSON.stringify(x));
function db(){let entries={},q=Promise.resolve();return {get:async p=>entries[p]??null,transaction:fn=>{const n=q.then(()=>fn({get:async p=>entries[p]??null,set:(p,v)=>{entries[p]=clone(v);}}));q=n.catch(()=>{});return n;},raw:()=>JSON.stringify(entries)};}
const clock0=Date.UTC(2026,11,24,12);
const settings=()=>({APEX_ANTIGRAVITY_ENABLED:'true',APEX_ANTIGRAVITY_API_KEY:fakeKey,APEX_ANTIGRAVITY_FREE_PROJECT:'apex-ag-free',APEX_ANTIGRAVITY_FREE_KEY_SHA256:hash(fakeKey),APEX_ANTIGRAVITY_BILLING_DISABLED_VERIFIED:'true',APEX_ANTIGRAVITY_OWNER_REGION:'TR',APEX_ANTIGRAVITY_FREE_VERIFIED_AT_MS:String(clock0-10000),APEX_ANTIGRAVITY_FREE_VERIFIED_UNTIL_MS:String(clock0+300000)});
const prompt='Örnek sayı dizisini yerel çalışma alanında hesapla.';
const request=(id='request_abcdef123456',p=prompt)=>({provider:'antigravity',requestId:id,prompt:p,acknowledgeGoogleStorage:true});
function fixture({env=settings(),database=db(),sub='owner_fixture',fetcher}={}){
 let now=clock0,remoteStatus='in_progress',calls=[];
 const storage=createEncryptedMultiStore({db:database,key:Buffer.alloc(32,7),ownerSub:sub});
 const defaultFetch=async(url,opt)=>{if(opt.method==='POST'&&!url.endsWith('/cancel'))return Response.json({id:'v1_mock_123456789',status:'in_progress',agent:ANTIGRAVITY_AGENT,model:ANTIGRAVITY_MODEL});
 if(url.endsWith('/cancel')){remoteStatus='cancelled';return new Response('',{status:200});}
 return Response.json({id:'v1_mock_123456789',status:remoteStatus,usage:{total_tokens:331},steps:[{type:'thought',content:[{type:'text',text:'secret-thought'}]},{type:'model_output',content:[{type:'text',text:'Sonuç: 42'}]}]});};
 const fetchImpl=async(url,opt)=>{calls.push({url,method:opt.method,headers:opt.headers,body:opt.body?JSON.parse(opt.body):null});return (fetcher??defaultFetch)(url,opt);};
 const agent=createOwnerAntigravity({storage,env,now:()=>now,fetchImpl});
 return {agent,storage,database,env,calls,advance:n=>now+=n,setRemote:s=>remoteStatus=s,restart:()=>createOwnerAntigravity({storage,env,now:()=>now,fetchImpl})};
}
test('locked, missing, wrong key/project, wrong region, expired or billing not verified causes zero outbound requests',async()=>{
 for(const mutate of [e=>delete e.APEX_ANTIGRAVITY_ENABLED,e=>delete e.APEX_ANTIGRAVITY_API_KEY,e=>e.APEX_ANTIGRAVITY_FREE_KEY_SHA256='f'.repeat(64),e=>e.APEX_ANTIGRAVITY_OWNER_REGION='DE',e=>e.APEX_ANTIGRAVITY_FREE_VERIFIED_UNTIL_MS=String(clock0-1),e=>e.APEX_ANTIGRAVITY_BILLING_DISABLED_VERIFIED='false',e=>e.APEX_ANTIGRAVITY_FREE_VERIFIED_UNTIL_MS=String(clock0+3*86400000)]){
  let env=settings();mutate(env);let f=fixture({env});assert.equal((await f.agent.status()).available,false);assert.equal((await f.agent.start(request())).status,503);assert.equal(f.calls.length,0);
 }
});
test('explicit agent only; privacy consent, no external requests, no client-config or keys',async()=>{
 let f=fixture();for(let r of [{...request(),provider:'auto'},{...request(),acknowledgeGoogleStorage:false},{...request(),agent_config:{model:'paid'}},{...request(),prompt:'API_KEY = AAAAAAAA'},{...request(),prompt:'git push origin main'}])assert.equal((await f.agent.start(r)).status,400);assert.equal(f.calls.length,0);
 const v=await f.agent.start(request());assert.equal(v.status,201);assert.equal(v.body.state,'in_progress');assert.equal(f.calls.length,1);
 const call=f.calls[0];assert.equal(call.url,'https://generativelanguage.googleapis.com/v1beta/interactions');assert.equal(call.headers['x-goog-api-key'],fakeKey);assert.equal(call.body.agent,ANTIGRAVITY_AGENT);assert.equal(call.body.agent_config.model,ANTIGRAVITY_MODEL);assert.equal(call.body.agent_config.max_total_tokens,12000);assert.equal(call.body.environment,'remote');assert.equal(call.body.background,true);assert.equal(call.body.store,true);assert.deepEqual(call.body.tools,[{type:'code_execution'}]);assert.equal(call.body.input,prompt);assert(!JSON.stringify(v.body).includes('v1_mock'));assert(!f.database.raw().includes(prompt));assert(!f.database.raw().includes(fakeKey));assert(!JSON.stringify(await f.storage.read()).includes(prompt));f.agent.stopMonitor();
});
test('atomic request id, concurrency, changed prompt and daily quota on exact same owner storage',async()=>{
 const f=fixture(),r=request(),[a,b]=await Promise.all([f.agent.start(r),f.agent.start(r)]);assert.equal(a.body.id,b.body.id);assert.equal(f.calls.filter(c=>c.method==='POST').length,1);
 assert.equal((await f.agent.start(request(r.requestId,'başka örnek'))).status,409);
 assert.equal((await f.agent.start(request('request_abcdef777777'))).status,409);
 f.setRemote('completed');await f.agent.detail(a.body.id);assert.equal((await f.agent.detail(a.body.id)).body.state,'completed');assert.equal((await f.agent.start(request('request_abcdef777777'))).status,201);
 f.setRemote('completed');let l=await f.agent.list();await f.agent.detail(l.jobs[0].id);assert.equal((await f.agent.start(request('request_abcdef888888'))).status,429);
 assert.equal((await f.agent.status()).remainingToday,0);f.agent.stopMonitor();
});
test('provider errors/429 no fallback or resubmit; network uncertainty is durable and blocks new create',async()=>{
 const q=fixture({fetcher:async()=>new Response(null,{status:429})});let a=await q.agent.start(request());assert.equal(a.body.state,'failed');assert.equal(a.body.error,'antigravity_quota');await q.agent.start(request());assert.equal(q.calls.length,1);q.agent.stopMonitor();
 const f=fixture({fetcher:async()=>{throw Error('secret upstream');}});let b=await f.agent.start(request());assert.equal(b.body.state,'unknown_start');const restarted=f.restart();assert.equal((await restarted.start(request())).body.id,b.body.id);assert.equal((await restarted.start(request('request_abcdef222222'))).status,409);assert.equal(f.calls.length,1);assert(!JSON.stringify(await restarted.list()).includes('secret upstream'));f.agent.stopMonitor();restarted.stopMonitor();
});
test('restart status, no raw thought, exact cancel, provider confirmed terminal only',async()=>{
 let f=fixture();let a=await f.agent.start(request());let r=f.restart();f.setRemote('completed');let done=await r.detail(a.body.id);assert.equal(done.body.state,'completed');assert.equal(done.body.result,'Sonuç: 42');assert.equal(done.body.totalTokens,331);assert(!JSON.stringify(done).includes('secret-thought'));f.agent.stopMonitor();r.stopMonitor();
 f=fixture();a=await f.agent.start(request());r=f.restart();const c=await r.cancel(a.body.id);assert.equal(c.body.state,'cancelled');assert(c.body.cancelRequested);assert.deepEqual(f.calls.map(x=>[x.method,x.url.endsWith('/cancel')]),[['POST',false],['POST',true],['GET',false]]);await r.cancel(a.body.id);assert.equal(f.calls.length,3);f.agent.stopMonitor();r.stopMonitor();
});
test('server storage scoping and cancellation after gate expires, wrong key never sent',async()=>{
 const f=fixture();const a=await f.agent.start(request());const other=fixture({database:f.database,sub:'other_owner'});assert.equal((await other.agent.detail(a.body.id)).status,404);assert.equal(other.calls.length,0);
 f.advance(300001);let c=await f.agent.detail(a.body.id);assert.equal(c.body.state,'cancelled');assert.equal((await f.agent.status()).available,false);f.agent.stopMonitor();
 const g=fixture();let b=await g.agent.start(request());g.env.APEX_ANTIGRAVITY_API_KEY='B'.repeat(39);const z=await g.agent.cancel(b.body.id);assert.equal(z.body.state,'in_progress');assert.equal(z.body.error,'antigravity_key_changed');assert.equal(g.calls.length,1);g.agent.stopMonitor();other.agent.stopMonitor();
});
test('asynchronous quota failure, incomplete and unconfirmed cancellation do not report success',async()=>{
 for(const v of [{status:'failed',errors:[{code:'RESOURCE_EXHAUSTED'}]},{status:'incomplete'}]){
  let f=fixture({fetcher:async(u,o)=>Response.json(o.method==='POST'?{id:'v1_mock_123456789',status:'in_progress'}:{id:'v1_mock_123456789',...v})});let a=await f.agent.start(request());let r=await f.agent.detail(a.body.id);assert.equal(r.body.state,v.status);assert.equal(r.body.error,v.status==='failed'?'antigravity_quota':'antigravity_budget_incomplete');f.agent.stopMonitor();
 }
 const f=fixture({fetcher:async(u,o)=>u.endsWith('/cancel')?new Response(null,{status:503}):Response.json({id:'v1_mock_123456789',status:'in_progress'})});let a=await f.agent.start(request());let r=await f.agent.cancel(a.body.id);assert.equal(r.body.state,'in_progress');assert(r.body.cancelRequested);assert.equal(r.body.error,'antigravity_cancel_unconfirmed');f.agent.stopMonitor();
});
test('owner-only route entry denies member, invalid or revoked sessions before creation',async()=>{
 const routes=new Map(),router={get:(p,...h)=>routes.set('GET '+p,h.at(-1)),post:(p,...h)=>routes.set('POST '+p,h.at(-1))};let auth=true,callCount=0;
 const token='apxownertest1.'+'A'.repeat(43);const ownerStore={auth:async x=>x===token&&auth,sessionIdentity:async()=>auth?'fixture-owner':null}, agent={start:async()=>{callCount++;return {status:201,body:{id:'local'}}}};
 mountOwnerAntigravity({router,parser:()=>{},ownerStore,agent});const action=routes.get('POST /owner-test/antigravity/jobs');
 async function attempt(v){let status,body;await action({header:()=>v,body:request()},{set(){return this},status(s){status=s;return this},json(b){body=b;return this}});return {status,body};}
 for(let h of ['', 'Bearer apxplay1.'+'A'.repeat(43),'Bearer wrong'])assert.equal((await attempt(h)).status,401);
 assert.equal(callCount,0);assert.equal((await attempt('Bearer '+token)).status,201);auth=false;assert.equal((await attempt('Bearer '+token)).status,401);assert.equal(callCount,1);
});

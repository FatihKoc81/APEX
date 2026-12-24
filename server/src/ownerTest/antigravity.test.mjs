import test from 'node:test';
import assert from 'node:assert/strict';
import {createOwnerAntigravity,verifiedFreeGeminiKey,mountOwnerAntigravity,ANTIGRAVITY_AGENT,ANTIGRAVITY_MODEL} from './antigravity.mjs';
import {createEncryptedMultiStore} from './multi-engine.mjs';
const fakeKey='A'.repeat(39),liveKey='L'.repeat(35)+'v-pA',ENV_ID='env_mock_12345678';
const clone=x=>JSON.parse(JSON.stringify(x));
function db(){let entries={},q=Promise.resolve();return {get:async p=>entries[p]??null,transaction:fn=>{const n=q.then(()=>fn({get:async p=>entries[p]??null,set:(p,v)=>{entries[p]=clone(v);}}));q=n.catch(()=>{});return n;},raw:()=>JSON.stringify(entries)};}
const clock0=Date.UTC(2026,11,24,12);
const settings=()=>({APEX_ANTIGRAVITY_API_KEY:fakeKey});
const prompt='Örnek sayı dizisini yerel çalışma alanında hesapla.';
const request=(id='request_abcdef123456',p=prompt,more={})=>({provider:'antigravity',requestId:id,prompt:p,acknowledgeGoogleStorage:true,...more});
const rid=n=>'request_abcdef'+String(n).padStart(6,'0');
function fixture({env=settings(),database=db(),sub='owner_fixture',fetcher}={}){
 let now=clock0,remoteStatus='in_progress',calls=[],n=0;
 const storage=createEncryptedMultiStore({db:database,key:Buffer.alloc(32,7),ownerSub:sub});
 const defaultFetch=async(url,opt)=>{if(opt.method==='POST'&&!url.endsWith('/cancel'))return Response.json({id:'v1_mock_12345678'+(++n),status:'in_progress',agent:ANTIGRAVITY_AGENT,environment_id:ENV_ID});
 if(url.endsWith('/cancel')){remoteStatus='cancelled';return new Response('',{status:200});}
 return Response.json({id:url.split('/').pop(),status:remoteStatus,environment_id:ENV_ID,usage:{total_tokens:331},steps:[{type:'thought',content:[{type:'text',text:'secret-thought'}]},{type:'model_output',content:[{type:'text',text:'Sonuç: 42'}]}]});};
 const fetchImpl=async(url,opt)=>{calls.push({url,method:opt.method,headers:opt.headers,redirect:opt.redirect,body:opt.body?JSON.parse(opt.body):null});return (fetcher??defaultFetch)(url,opt);};
 const agent=createOwnerAntigravity({storage,env,now:()=>now,fetchImpl,diagnostic:()=>{}});
 return {agent,storage,database,env,calls,advance:n=>now+=n,setRemote:s=>remoteStatus=s,restart:()=>createOwnerAntigravity({storage,env,now:()=>now,fetchImpl,diagnostic:()=>{}})};
}
const finish=async(f,id)=>{f.setRemote('completed');f.advance(16000);const v=await f.agent.detail(id);f.setRemote('in_progress');return v.body;};
test('no key, switched off, or an unverified ordinary Gemini key causes zero outbound requests',async()=>{
 for(const [env,reason] of [[{},'key_missing'],[{GEMINI_API_KEY:fakeKey},'key_missing'],[{GEMINI_API_KEY:liveKey},'key_missing'],[{GEMINI_API_KEY:fakeKey,APEX_GEMINI_LIVE_FREE_VERIFIED:'true'},'key_missing'],[{APEX_ANTIGRAVITY_API_KEY:'short'},'key_missing'],[{...settings(),APEX_ANTIGRAVITY_ENABLED:'false'},'disabled']]){
  const f=fixture({env}),s=await f.agent.status();assert.equal(s.available,false);assert.equal(s.reason,reason);assert.equal((await f.agent.start(request())).status,503);assert.equal(f.calls.length,0);
 }
});
test('the key already verified as Free tier for Gemini Live is accepted; a dedicated key wins',async()=>{
 const env={GEMINI_API_KEY:liveKey,APEX_GEMINI_LIVE_FREE_VERIFIED:'true'};let f=fixture({env});assert.equal((await f.agent.status()).available,true);await f.agent.start(request());assert.equal(f.calls[0].headers['x-goog-api-key'],liveKey);f.agent.stopMonitor();
 f=fixture({env:{...env,...settings()}});await f.agent.start(request());assert.equal(f.calls[0].headers['x-goog-api-key'],fakeKey);f.agent.stopMonitor();
});
test('exact request: official agent, fixed model and cap, rules before the order; client cannot change them',async()=>{
 let f=fixture();for(let r of [{...request(),provider:'auto'},{...request(),acknowledgeGoogleStorage:false},{...request(),agent_config:{model:'paid'}},{...request(),environment:'env_other'},{...request(),prompt:'API_KEY = AAAAAAAA'},{...request(),prompt:'x'.repeat(6001)}])assert.equal((await f.agent.start(r)).status,400);assert.equal(f.calls.length,0);
 const v=await f.agent.start(request());assert.equal(v.status,201);assert.equal(v.body.state,'in_progress');assert.equal(f.calls.length,1);
 const call=f.calls[0];assert.equal(call.url,'https://generativelanguage.googleapis.com/v1beta/interactions');assert.equal(call.headers['x-goog-api-key'],fakeKey);
 assert.deepEqual(Object.keys(call.body).sort(),['agent','agent_config','background','environment','input']);assert.equal(call.body.agent,ANTIGRAVITY_AGENT);assert.deepEqual(call.body.agent_config,{type:'antigravity',model:ANTIGRAVITY_MODEL,max_total_tokens:1000000});assert.equal(call.body.environment,'remote');assert.equal(call.body.background,true);assert(call.body.input.startsWith('APEX kuralları')&&call.body.input.endsWith('Emir:\n'+prompt));
 assert(!JSON.stringify(v.body).includes('v1_mock')&&!JSON.stringify(v.body).includes(ENV_ID));assert(!f.database.raw().includes(prompt));assert(!f.database.raw().includes(fakeKey));f.agent.stopMonitor();
});
test('ordinary coding words such as buy, publish or deploy do not block an order',async()=>{
 const f=fixture();assert.equal((await f.agent.start(request(rid(1),'Oyundaki "buy" düğmesini düzelt, deploy betiğini oku.'))).status,201);f.agent.stopMonitor();
});
test('a public GitHub repository is mounted by name only; no token leaves APEX',async()=>{
 const f=fixture({env:{...settings(),GITHUB_TOKEN:'ghp_'+'x'.repeat(30)}});
 for(const repo of ['APEX','https://github.com/a/b','a/b/c','a/..','../b','a b/c',5])assert.equal((await f.agent.start(request(rid(1),prompt,{repo}))).status,400);assert.equal(f.calls.length,0);
 const v=await f.agent.start(request(rid(2),prompt,{repo:'FatihKoc81/APEX'}));assert.equal(v.body.repo,'FatihKoc81/APEX');
 assert.deepEqual(f.calls[0].body.environment,{type:'remote',sources:[{type:'repository',source:'https://github.com/FatihKoc81/APEX',target:'/workspace/APEX'}]});assert(f.calls[0].body.input.includes('/workspace/APEX'));assert(!JSON.stringify(f.calls).includes('ghp_'));f.agent.stopMonitor();
});
test('a finished job can be continued in the same conversation and sandbox, an unfinished or foreign one cannot',async()=>{
 const f=fixture(),a=await f.agent.start(request(rid(1),prompt,{repo:'a/b'}));assert.equal(a.body.continuable,false);
 assert.equal((await f.agent.start(request(rid(2),'Devam',{continueId:a.body.id}))).status,409);
 const done=await finish(f,a.body.id);assert.equal(done.state,'completed');assert.equal(done.continuable,true);
 assert.equal((await f.agent.start(request(rid(3),'Devam',{continueId:'ag_'+'z'.repeat(32)}))).body.error,'antigravity_cannot_continue');
 assert.equal((await f.agent.start(request(rid(3),'Devam',{continueId:a.body.id,repo:'a/b'}))).status,400);
 const b=await f.agent.start(request(rid(4),'Testi de ekle',{continueId:a.body.id}));assert.equal(b.status,201);assert.equal(b.body.repo,'a/b');
 const body=f.calls.at(-1).body;assert.equal(body.previous_interaction_id,'v1_mock_123456781');assert.equal(body.environment,ENV_ID);f.agent.stopMonitor();
});
test('atomic request id, one job at a time, daily limit and old jobs making room',async()=>{
 const f=fixture(),r=request(),[a,b]=await Promise.all([f.agent.start(r),f.agent.start(r)]);assert.equal(a.body.id,b.body.id);assert.equal(f.calls.filter(c=>c.method==='POST').length,1);
 assert.equal((await f.agent.start(request(r.requestId,'başka örnek'))).status,409);
 assert.equal((await f.agent.start(request(rid(1)))).body.error,'antigravity_active_job');await finish(f,a.body.id);
 for(let i=2;i<=10;i++){const v=await f.agent.start(request(rid(i)));assert.equal(v.status,201);await finish(f,v.body.id);}
 const over=await f.agent.start(request(rid(11)));assert.equal(over.status,429);assert.equal(over.body.error,'antigravity_daily_limit');assert.equal((await f.agent.status()).remainingToday,0);
 f.advance(12.5*3600000);assert.equal((await f.agent.start(request(rid(12)))).status,201);assert((await f.agent.list()).jobs.length<=10);f.agent.stopMonitor();
});
test('provider errors: no fallback or resubmit; a lost answer blocks new work only while it could still run',async()=>{
 for(const [status,error] of [[429,'antigravity_quota'],[400,'antigravity_rejected'],[403,'antigravity_auth'],[402,'antigravity_billing_required']]){const q=fixture({fetcher:async()=>new Response(null,{status})});const a=await q.agent.start(request());assert.equal(a.body.state,'failed');assert.equal(a.body.error,error);await q.agent.start(request());assert.equal(q.calls.length,1);q.agent.stopMonitor();}
 const f=fixture({fetcher:async()=>{throw Error('secret upstream');}});let b=await f.agent.start(request());assert.equal(b.body.state,'unknown_start');const restarted=f.restart();assert.equal((await restarted.start(request())).body.id,b.body.id);assert.equal((await restarted.start(request(rid(2)))).status,409);assert.equal(f.calls.length,1);assert(!JSON.stringify(await restarted.list()).includes('secret upstream'));
 f.advance(31*60000);assert.equal((await restarted.start(request(rid(3)))).status,202);assert.equal(f.calls.length,2);f.agent.stopMonitor();restarted.stopMonitor();
});
test('restart status, no raw thought, exact cancel, provider confirmed terminal only',async()=>{
 let f=fixture();let a=await f.agent.start(request());let r=f.restart();f.setRemote('completed');let done=await r.detail(a.body.id);assert.equal(done.body.state,'completed');assert.equal(done.body.result,'Sonuç: 42');assert.equal(done.body.totalTokens,331);assert(!JSON.stringify(done).includes('secret-thought'));f.agent.stopMonitor();r.stopMonitor();
 f=fixture();a=await f.agent.start(request());r=f.restart();const c=await r.cancel(a.body.id);assert.equal(c.body.state,'cancelled');assert(c.body.cancelRequested);assert.deepEqual(f.calls.map(x=>[x.method,x.url.endsWith('/cancel')]),[['POST',false],['POST',true],['GET',false]]);await r.cancel(a.body.id);assert.equal(f.calls.length,3);f.agent.stopMonitor();r.stopMonitor();
});
test('owner scoping, 30 minute stop, and a changed key is never sent for an old job',async()=>{
 const f=fixture();const a=await f.agent.start(request());const other=fixture({database:f.database,sub:'other_owner'});assert.equal((await other.agent.detail(a.body.id)).status,404);assert.equal(other.calls.length,0);
 f.advance(30*60000+1);assert.equal((await f.agent.detail(a.body.id)).body.state,'cancelled');f.agent.stopMonitor();
 const g=fixture();let b=await g.agent.start(request());g.env.APEX_ANTIGRAVITY_API_KEY='B'.repeat(39);const z=await g.agent.cancel(b.body.id);assert.equal(z.body.state,'in_progress');assert.equal(z.body.error,'antigravity_key_changed');assert.equal(g.calls.length,1);g.agent.stopMonitor();other.agent.stopMonitor();
});
test('asynchronous quota failure, incomplete and unconfirmed cancellation do not report success',async()=>{
 for(const v of [{status:'failed',errors:[{code:'RESOURCE_EXHAUSTED'}]},{status:'incomplete'}]){
  let f=fixture({fetcher:async(u,o)=>Response.json(o.method==='POST'?{id:'v1_mock_123456789',status:'in_progress'}:{id:'v1_mock_123456789',...v})});let a=await f.agent.start(request());let r=await f.agent.detail(a.body.id);assert.equal(r.body.state,v.status);assert.equal(r.body.error,v.status==='failed'?'antigravity_quota':'antigravity_budget_incomplete');assert.equal(r.body.continuable,false);f.agent.stopMonitor();
 }
 const f=fixture({fetcher:async(u,o)=>u.endsWith('/cancel')?new Response(null,{status:503}):Response.json({id:'v1_mock_123456789',status:'in_progress'})});let a=await f.agent.start(request());let r=await f.agent.cancel(a.body.id);assert.equal(r.body.state,'in_progress');assert(r.body.cancelRequested);assert.equal(r.body.error,'antigravity_cancel_unconfirmed');f.agent.stopMonitor();
});
test('a round that hits its token budget goes on by itself in the same sandbox, three rounds at most, as one job and one daily order',async()=>{
 const run=async(ends,more={})=>{let n=0;const f=fixture({fetcher:async(u,o)=>{
   if(o.method==='POST'&&!u.endsWith('/cancel')){if(more.fail&&n===1)return new Response(null,{status:more.fail});n++;return Response.json({id:'v1_round_0000000'+n,status:'in_progress',agent:ANTIGRAVITY_AGENT,environment_id:ENV_ID});}
   if(u.endsWith('/cancel'))return new Response('',{status:200});
   const k=Number(u.at(-1));return Response.json({id:'v1_round_0000000'+k,status:ends[k-1],environment_id:ENV_ID,usage:{total_tokens:100*k},steps:ends[k-1]==='completed'?[{type:'model_output',content:[{type:'text',text:'Bitti.'}]}]:[]});}});
  const a=await f.agent.start(request());const views=[a.body];for(let i=0;i<5;i++){f.advance(16000);views.push((await f.agent.detail(a.body.id)).body);}f.agent.stopMonitor();return {f,views,posts:f.calls.filter(c=>c.method==='POST')};};
 let r=await run(['incomplete','completed']);assert.deepEqual(r.views.map(v=>v.state+v.round).slice(0,3),['in_progress1','in_progress2','completed2']);
 assert.equal(r.views.at(-1).result,'Bitti.');assert.equal(r.views.at(-1).totalTokens,300);assert.equal(r.posts.length,2);
 assert.equal(r.posts[1].body.previous_interaction_id,'v1_round_00000001');assert.equal(r.posts[1].body.environment,ENV_ID);assert(r.posts[1].body.input.includes('kaldığın yerden devam et'));assert.equal((await r.f.agent.status()).remainingToday,9);
 r=await run(['incomplete','incomplete','incomplete']);assert.equal(r.posts.length,3);assert.equal(r.views.at(-1).state,'incomplete');assert.equal(r.views.at(-1).round,3);assert.equal(r.views.at(-1).continuable,true);assert.equal(r.views.at(-1).error,'antigravity_budget_incomplete');
 r=await run(['incomplete'],{fail:429});assert.equal(r.posts.length,2);assert.equal(r.views.at(-1).state,'incomplete');assert.equal(r.views.at(-1).error,'antigravity_quota');
 r=await run(['incomplete'],{fail:503});assert.equal(r.posts.length,2);assert.equal(r.views.at(-1).state,'incomplete');
});
test('a stopped job is never continued by itself',async()=>{
 let n=0;const f=fixture({fetcher:async(u,o)=>{if(o.method==='POST'&&!u.endsWith('/cancel')){n++;return Response.json({id:'v1_stop_00000001',status:'in_progress',environment_id:ENV_ID});}
  if(u.endsWith('/cancel'))return new Response('',{status:200});return Response.json({id:'v1_stop_00000001',status:'incomplete',environment_id:ENV_ID});}});
 const a=await f.agent.start(request()),c=await f.agent.cancel(a.body.id);assert.equal(c.body.state,'incomplete');assert.equal(n,1);f.agent.stopMonitor();
});
test('result zip: fixed path, key only to the API host, zip check, size limit, clear absence',async()=>{
 const zip=Buffer.concat([Buffer.from('PK\x03\x04'),Buffer.alloc(40)]);let mode='redirect';
 const f=fixture({fetcher:async(u,o)=>{
  if(o.method==='POST')return Response.json({id:'v1_mock_123456789',status:'in_progress',environment_id:ENV_ID});
  if(u.includes('/interactions/'))return Response.json({id:'v1_mock_123456789',status:'completed',environment_id:ENV_ID});
  if(u.startsWith('https://storage.googleapis.com/'))return new Response(zip);
  if(mode==='redirect')return new Response(null,{status:302,headers:{location:'https://storage.googleapis.com/x?sig=1'}});
  if(mode==='evil')return new Response(null,{status:302,headers:{location:'https://googleapis.com.evil.test/x'}});
  if(mode==='missing')return new Response(null,{status:404});
  if(mode==='big')return new Response(zip,{headers:{'content-length':String(21*1024*1024)}});
  return new Response('{"not":"a zip, only some json text"}');}});
 const a=await f.agent.start(request());assert.equal((await f.agent.file(a.body.id)).body.error,'antigravity_file_not_ready');await f.agent.detail(a.body.id);f.calls.length=0;
 const ok=await f.agent.file(a.body.id);assert.equal(ok.status,200);assert.deepEqual(ok.file,zip);
 assert.equal(f.calls[0].url,'https://generativelanguage.googleapis.com/v1beta/environments/'+ENV_ID+'/files/workspace/cikti/sonuc.zip?alt=media');assert.equal(f.calls[0].headers['x-goog-api-key'],fakeKey);assert.deepEqual(f.calls[1].headers,{});assert(f.calls.every(c=>c.redirect==='manual'));
 for(const [m,status,error] of [['evil',503,'antigravity_protocol'],['missing',404,'antigravity_no_file'],['big',413,'antigravity_file_too_large'],['json',404,'antigravity_no_file']]){mode=m;const r=await f.agent.file(a.body.id);assert.equal(r.status,status);assert.equal(r.body.error,error);}
 assert(!f.calls.some(c=>c.url.includes('evil.test')));assert.equal((await f.agent.file('ag_'+'z'.repeat(32))).status,404);f.agent.stopMonitor();
});
test('owner-only route entry denies member, invalid or revoked sessions before creation, and sends files as zip',async()=>{
 const routes=new Map(),router={get:(p,...h)=>routes.set('GET '+p,h.at(-1)),post:(p,...h)=>routes.set('POST '+p,h.at(-1))};let auth=true,callCount=0;
 const token='apxownertest1.'+'A'.repeat(43);const ownerStore={auth:async x=>x===token&&auth,sessionIdentity:async()=>auth?'fixture-owner':null}, agent={start:async()=>{callCount++;return {status:201,body:{id:'local'}}},file:async()=>({status:200,file:Buffer.from('PK')})};
 mountOwnerAntigravity({router,parser:()=>{},ownerStore,agent});
 async function attempt(route,v){let status,body,headers={};await routes.get(route)({header:()=>v,body:request(),params:{id:'x'}},{set(h){Object.assign(headers,h);return this},status(s){status=s;return this},json(b){body=b;return this},send(b){body=b;return this}});return {status,body,headers};}
 const create='POST /owner-test/antigravity/jobs',file='GET /owner-test/antigravity/jobs/:id/file';
 for(let h of ['', 'Bearer apxplay1.'+'A'.repeat(43),'Bearer wrong'])for(const route of [create,file])assert.equal((await attempt(route,h)).status,401);
 assert.equal(callCount,0);assert.equal((await attempt(create,'Bearer '+token)).status,201);
 const got=await attempt(file,'Bearer '+token);assert.equal(got.status,200);assert(Buffer.isBuffer(got.body));assert.equal(got.headers['Content-Type'],'application/zip');
 auth=false;assert.equal((await attempt(create,'Bearer '+token)).status,401);assert.equal(callCount,1);
});
test('log lines carry state, error and tokens on change only; never the order, result, repository, id or key',async()=>{
 const logs=[],storage=createEncryptedMultiStore({db:db(),key:Buffer.alloc(32,7),ownerSub:'owner_log'});let state='in_progress',now=clock0;
 const agent=createOwnerAntigravity({storage,env:settings(),now:()=>now,diagnostic:v=>logs.push(v),fetchImpl:async()=>Response.json({id:'v1_mock_123456789',status:state,usage:{total_tokens:331},steps:[{type:'model_output',content:[{type:'text',text:'Sonuç: 42'}]}]})});
 const a=await agent.start(request('request_abcdef123456',prompt,{repo:'a/b'}));now+=16000;await agent.detail(a.body.id);state='completed';now+=16000;await agent.detail(a.body.id);await agent.detail(a.body.id);agent.stopMonitor();
 assert.deepEqual(logs,[{state:'in_progress',error:null,tokens:331},{state:'completed',error:null,tokens:331}]);
});
test('only the key the Live gate holds as verified Free tier may be reused for free chat',()=>{
 assert.equal(verifiedFreeGeminiKey({GEMINI_API_KEY:liveKey,APEX_GEMINI_LIVE_FREE_VERIFIED:'true'}),liveKey);
 for(const env of [{},{GEMINI_API_KEY:liveKey},{GEMINI_API_KEY:fakeKey,APEX_GEMINI_LIVE_FREE_VERIFIED:'true'},{APEX_ANTIGRAVITY_API_KEY:fakeKey,APEX_GEMINI_LIVE_FREE_VERIFIED:'true'}])assert.equal(verifiedFreeGeminiKey(env),'');
});

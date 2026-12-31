import test from 'node:test';import assert from 'node:assert/strict';
import {createRenderBridge,BRIDGE_ORIGIN,BRIDGE_PATH} from './render-bridge.mjs';import {FREE_DAILY_NEURONS} from './free-models.mjs';
import {memory,env,open,gemma,providers,server,KIMI,OR,TRIPO} from './fixture-655.mjs';

test('hiç bağlantı yokken sohbet ücretsiz modelle cevap verir; ücretli çağrı ve görev oluşmaz',async()=>{
 const ai=gemma(),x=await open({ai});const r=await x.say('Türkiye’nin başkenti neresi?');assert.equal(r.status,200);assert.equal(r.body.kind,'chat');assert.match(r.body.text,/Ankara/);assert.equal(r.body.provider,'cf_gemma');assert.equal(r.body.model,'Gemma 4');assert.equal(ai.calls.length,1);
 const voice=await x.say('Peki en kalabalık şehir hangisi?',{source:'microphone',freeOnly:true});assert.equal(voice.status,200);assert.equal(ai.calls.length,2);
 const m=(await x.req('/owner-test/models','GET',undefined,x.token)).body;assert.equal(m.providers.find(p=>p.id==='cf_gemma').configured,true);assert.equal(m.providers.find(p=>p.id==='kimi').configured,false);assert.equal(m.readiness.length,8);
});
test('ücretsiz model susarsa ikincisi cevaplar; hiçbiri yoksa ne yapılacağı söylenir',async()=>{
 const seen=[],x=await open({ai:{run:async m=>{seen.push(m);if(m.includes('gemma'))throw Error('3040: Capacity temporarily exceeded');return {choices:[{message:{content:'İkinci model cevabı.'}}],usage:{prompt_tokens:10,completion_tokens:5}};}}});
 const r=await x.say('Bugün hava nasıl olur sence?');assert.equal(r.body.provider,'cf_gptoss');assert.equal(r.body.fallback,true);assert.equal(seen.length,2);
 const y=await open({});const n=await y.say('Bugün hava nasıl olur sence?');assert.equal(n.status,200);assert.match(n.body.text,/Yapay zekâ bağlantıları/);assert.equal(n.body.kind,'chat');
});
test('günlük ücretsiz sınır aşılmaz, ertesi gün yeniden açılır ve yeniden başlatmada unutulmaz',async()=>{
 let n=0;const x=await open({ai:{run:async()=>{n++;return {choices:[{message:{content:'Tamam.'}}],usage:{prompt_tokens:400000,completion_tokens:40000}};}}});
 for(let i=0;i<8;i++)await x.say('Kısa bir şey anlatır mısın? '+i);const used=n;x.restart();await x.say('Bir tane daha anlatır mısın?');assert.equal(n,used);assert(used<=4,String(used));
 const v=(await x.req('/owner-test/connections','GET',undefined,x.token)).body;assert(v.freeUsage.used>=FREE_DAILY_NEURONS);x.clock.now+=9*3600000;/* 01:00 UTC */
});
test('gece işi sorusu modelsiz cevaplanır, durdurulur ve açılır',async()=>{
 const kv=new Map([['durum',JSON.stringify({sonGece:{gece:'2026-12-26',durum:'bitti',basladi:'2026-12-26T00:00Z',bitti:'2026-12-26T00:40Z',ozet:'Hata bulunmadı.'}})]]),x=await open({extra:{FTV_GECE:{get:async k=>kv.get(k)??null,put:async(k,v)=>{kv.set(k,v);}}}});
 let r=await x.say('Gece işi ne oldu?');assert.equal(r.body.kind,'chat');assert.match(r.body.text,/açık\.[\s\S]*26 Aralık gecesi: Hata bulunmadı/);
 r=await x.say('gece işini durdur');assert.match(r.body.text,/kapalı/);assert.equal(kv.get('acik'),'hayir');r=await x.say('gece işini başlat');assert.equal(kv.get('acik'),'evet');
 assert.doesNotMatch((await x.say('gece bakımı için krem önerir misin?')).body.text,/F TV/);
});
test('Kimi anahtarla bağlanır: anahtar hiçbir cevapta ve kayıtta açık görünmez, harcama onaysız başlamaz',async()=>{
 const seen=[],x=await open({ai:gemma(),vaultFetch:providers({seen}),storage:memory()});const p='/owner-test/connections';
 assert.equal((await x.req(p)).status,401);assert.equal((await x.req(p,'POST',{account:'kimi',action:'connect',key:KIMI,approved:true})).status,401);
 for(const bad of [{key:KIMI},{key:'abc',approved:true},{approved:true}])assert.equal((await x.req(p,'POST',{account:'kimi',action:'connect',...bad},x.token)).status,409);assert.equal(seen.length,0);
 const r=await x.req(p,'POST',{account:'kimi',action:'connect',key:' '+KIMI+' ',approved:true},x.token);assert.equal(r.status,200);const k=r.body.accounts.find(a=>a.id==='kimi');assert.equal(k.state,'ready');assert.deepEqual(k.balance,{amount:'1.50',currency:'USD'});assert.equal(r.body.budget.monthlyUsd,20);assert.equal(r.body.budget.ask,true);
 const call=seen.find(s=>s.u.endsWith('/chat/completions')).body;assert.equal(call.model,'kimi-k3.1-pro');assert.equal(call.reasoning_effort,'low');assert(call.max_completion_tokens>=4096);
 assert(!JSON.stringify(r.body).includes('kkkk'));assert(!JSON.stringify([...x.state.storage.rows]).includes('kkkk'));
 // Connected with the shared default limit: a paid chat still asks first and calls nobody.
 const paid=()=>seen.filter(s=>s.u.endsWith('/chat/completions')).length,before=paid(),ask=await x.say('Kısa bir fıkra anlatır mısın?',{provider:'kimi'});assert.equal(ask.body.kind,'approval');assert.equal(paid(),before);
 // Stopped by the owner: Kimi is not used, the free model answers and says why.
 await x.req(p+'/budget','PUT',{monthlyUsd:0,ask:true,approved:true},x.token);
 const c=await x.say('Kısa bir fıkra anlatır mısın?',{provider:'kimi'});assert.match(c.body.text,/Kimi K3\.1 Pro bağlı değil|Kimi K3\.1 Pro/);assert.equal(c.body.provider,'cf_gemma');
 x.restart();assert.equal((await x.req(p,'GET',undefined,x.token)).body.accounts.find(a=>a.id==='kimi').state,'ready');
 assert.equal((await x.req(p,'POST',{account:'kimi',action:'disconnect',approved:true},x.token)).body.accounts.find(a=>a.id==='kimi').state,'disconnected');
});
test('geçersiz anahtar saklanmaz; kredi yoksa bağlantı durur ve öyle yazar',async()=>{
 const p='/owner-test/connections';let x=await open({vaultFetch:providers({refuse:['https://api.moonshot.ai']})});let r=await x.req(p,'POST',{account:'kimi',action:'connect',key:KIMI,approved:true},x.token);assert.equal(r.body.last.state,'invalid_key');assert.equal(r.body.accounts.find(a=>a.id==='kimi').state,'disconnected');
 x=await open({vaultFetch:providers({deepseek:0})});r=await x.req(p,'POST',{account:'deepseek',action:'connect',key:KIMI,approved:true},x.token);assert.equal(r.body.last.state,'no_credit');assert.equal(r.body.accounts.find(a=>a.id==='deepseek').state,'no_credit');
});
test('OpenRouter tek izinle Ergo, Muse, Opus ve Nano Banana’yı bağlar; dönüş adresi bir kez geçer',async()=>{
 const seen=[],x=await open({vaultFetch:providers({seen})}),realFetch=globalThis.fetch;globalThis.fetch=providers({seen});try{
 const b=await x.req('/owner-test/connections/openrouter/begin','POST',{approved:true},x.token);const u=new URL(b.body.url);assert.equal(u.origin+u.pathname,'https://openrouter.ai/auth');const state=u.searchParams.get('state');
 const cb='/owner-test/connections/openrouter/callback?state='+state+'&code=abcdefgh12345';const r=await x.raw(cb);assert.equal(r.status,200);assert.match(await r.text(),/Ergo, Muse, Opus ve Nano Banana hazır/);assert.equal((await x.raw(cb)).status,400);
 const a=(await x.req('/owner-test/connections','GET',undefined,x.token)).body.accounts.find(a=>a.id==='openrouter');assert.equal(a.state,'ready');assert.deepEqual(a.models.map(m=>m.state),['ready','ready','ready','ready']);
 const muse=seen.filter(s=>s.body?.model==='meta/muse-ember-1.1')[0].body;assert.deepEqual(muse.reasoning,{effort:'max'});assert(muse.provider.max_price.completion<=.5);
 const opus=seen.filter(s=>s.body?.model==='anthropic/claude-opus-5.6')[0].body;assert.deepEqual(opus.reasoning,{effort:'low'});assert(!seen.some(s=>s.u.endsWith('/images')),'no trial picture is bought');
 }finally{globalThis.fetch=realFetch;}
});
test('aylık sınırı yalnız sahibi koyar, 100 doları geçemez ve eski sınırlar ona uyar',async()=>{
 const x=await open({}),p='/owner-test/connections/budget';for(const b of [{monthlyUsd:5,ask:false},{monthlyUsd:101,ask:false,approved:true},{monthlyUsd:'5',ask:false,approved:true}])assert.equal((await x.req(p,'PUT',b,x.token)).status,409);
 const r=await x.req(p,'PUT',{monthlyUsd:20,ask:false,approved:true},x.token);assert.equal(r.body.budget.monthlyUsd,20);const s=(await x.req('/owner-test/task-settings','GET',undefined,x.token)).body;assert.equal(s.monthlyBudgetUsd,20);assert.equal(s.dailyBudgetUsd,20);
});
test('ortak sınır 20 dolarla gelir, durdurulunca durur, tutar hatırlanır',async()=>{
 const x=await open({}),c='/owner-test/connections',put=b=>x.req(c+'/budget','PUT',{approved:true,...b},x.token),get=async()=>(await x.req(c,'GET',undefined,x.token)).body.budget,s=async()=>(await x.req('/owner-test/task-settings','GET',undefined,x.token)).body;
 assert.deepEqual(await get(),{monthlyUsd:20,ask:true,maxUsd:100,lastUsd:20});let v=await s();assert.deepEqual([v.monthlyBudgetUsd,v.dailyBudgetUsd,v.taskBudgetUsd],[20,20,20]);
 await put({monthlyUsd:35,ask:true});await put({monthlyUsd:0,ask:true});assert.deepEqual(await get(),{monthlyUsd:0,ask:true,maxUsd:100,lastUsd:35});v=await s();assert.deepEqual([v.monthlyBudgetUsd,v.dailyBudgetUsd],[0,0]);
 await put({monthlyUsd:0,ask:true});assert.equal((await get()).lastUsd,35);
});
// --- older server bridge ---
test('köprü imzası: yanlış anahtar, eski zaman, değişmiş gövde ve tekrar reddedilir',async()=>{
 const clock={now:Date.parse('2026-12-26T16:00Z')},store={read:async()=>({}),tx:async f=>f({})},s=server({clock,repoAdapter:{catalog:async()=>[{fullName:'FatihKoc81/APEX'}]}});
 const good=createRenderBridge({key:Buffer.alloc(32,5),storage:store,enabled:true,now:()=>clock.now,fetchImpl:s.fetch}),bad=createRenderBridge({key:Buffer.alloc(32,6),storage:store,enabled:true,now:()=>clock.now,fetchImpl:s.fetch});s.key.jwk=await good.publicKey();
 assert.equal((await good.rpc('hello')).github.count,1);await assert.rejects(()=>bad.rpc('hello'),e=>e.code==='bridge_rejected');await assert.rejects(()=>good.rpc('repo.constructor'),e=>e.code==='bridge_method_unknown');await assert.rejects(()=>good.rpc('env'),e=>e.code==='bridge_method_unknown');
 let captured;const spy=createRenderBridge({key:Buffer.alloc(32,5),storage:store,enabled:true,now:()=>clock.now,fetchImpl:(u,o)=>{captured=o;return s.fetch(u,o);}});await spy.rpc('hello');assert.equal((await s.fetch(BRIDGE_ORIGIN+BRIDGE_PATH,captured)).status,401);
 const late=createRenderBridge({key:Buffer.alloc(32,5),storage:store,enabled:true,now:()=>clock.now-200000,fetchImpl:s.fetch});await assert.rejects(()=>late.rpc('hello'),e=>e.code==='bridge_rejected');
 const off=createRenderBridge({key:Buffer.alloc(32,5),storage:store,enabled:false,fetchImpl:async()=>{throw Error('no call');}});await assert.rejects(()=>off.rpc('hello'),e=>e.code==='bridge_disabled');
});
test('eski sunucu üzerinden Antigravity, çek, GitHub ve Kimi çalışır; oturumsuz hiçbiri açılmaz',async()=>{
 const clock={now:Date.parse('2026-12-26T16:00Z')},used=[],s=server({clock,configs:()=>[{id:'kimi',model:'kimi-k3.1-pro',baseUrl:'https://api.moonshot.ai/v1',kind:'openai',key:KIMI,configured:true}],fetchImpl:providers({seen:used}),
  repoAdapter:{catalog:async()=>[{fullName:'FatihKoc81/APEX',defaultBranch:'main',private:false,canWrite:true}],branches:async r=>[r==='FatihKoc81/APEX'?'main':'?']},
  antigravity:{status:async()=>({available:true}),list:async()=>({jobs:[]}),start:async b=>({status:202,body:{id:'ag_12345678',echo:b.prompt}}),detail:async id=>({status:200,body:{id}}),cancel:async id=>({status:200,body:{id,state:'cancelled'}}),file:async id=>id==='ag_dosya123'?{status:200,file:Buffer.from('PK\u0003\u0004zipzipzipzipzipzipzip')}:{status:404,body:{error:'antigravity_no_file'}}},screen:{answer:async()=>({status:200,body:{text:'Sağ üstte.',model:'gemini'}})}});
 const mk=async(extra)=>{const kv={read:async()=>kv.s??={},tx:async f=>f(kv.s??={})};const b=createRenderBridge({key:Buffer.alloc(32,5),storage:kv,enabled:true,now:()=>clock.now,fetchImpl:s.fetch});s.key.jwk=await b.publicKey();const x=await open({bridge:b,...extra});return x;};
 const x=await mk({ai:gemma([], 'Ekranın sağ üst köşesinde **Kaydet** düğmesi var.')});clock.now=x.clock.now;
 for(const [p,m] of [['/owner-test/antigravity/status','GET'],['/owner-test/antigravity/jobs','POST'],['/owner-test/screen','POST'],['/owner-test/connections','GET'],['/owner-test/balances','GET']])assert.equal((await x.req(p,m,m==='POST'?{}:undefined)).status,401);assert.deepEqual(s.seen,[]);
 const v=await x.req('/owner-test/connections','GET',undefined,x.token);assert.equal(v.body.server.ready,true);assert.equal(v.body.accounts.find(a=>a.id==='kimi').serverAvailable,true);
 assert.equal((await x.req('/owner-test/antigravity/status','GET',undefined,x.token)).body.available,true);const st=await x.req('/owner-test/antigravity/jobs','POST',{prompt:'oyun yap'},x.token);assert.equal(st.status,202);assert.equal(st.body.echo,'oyun yap');
 const zip=await x.raw('/owner-test/antigravity/jobs/ag_dosya123/file','GET',undefined,x.token);assert.equal(zip.headers.get('content-type'),'application/zip');assert.equal((await x.req('/owner-test/antigravity/jobs/ag_yok12345/file','GET',undefined,x.token)).status,404);
 assert.equal((await x.req('/owner-test/github/device/status','GET',undefined,x.token)).body.catalog.connected,true);assert.equal((await x.req('/owner-test/repositories','GET',undefined,x.token)).body.repositories[0].fullName,'FatihKoc81/APEX');
 const jpg=Buffer.concat([Buffer.from([255,216,255,224]),Buffer.alloc(300)]).toString('base64');const sc=await x.req('/owner-test/screen','POST',{consent:true,image:jpg,question:'Nereye basayım?'},x.token);assert.equal(sc.body.text,'Sağ üstte.','awake server first');s.down=true;assert.equal((await x.req('/owner-test/screen','POST',{consent:true,image:jpg,question:'Nereye basayım?'},x.token)).body.text,'Ekranın sağ üst köşesinde Kaydet düğmesi var.');s.down=false;
 const y=await mk({});assert.equal((await y.req('/owner-test/connections','GET',undefined,y.token)).status,200);assert.equal((await y.req('/owner-test/screen','POST',{consent:true,image:jpg,question:'Nereye basayım?'},y.token)).body.text,'Sağ üstte.');
 const c=await x.req('/owner-test/connections','POST',{account:'kimi',action:'connect',useServer:true,approved:true},x.token);assert.equal(c.body.accounts.find(a=>a.id==='kimi').state,'ready');assert.equal(c.body.accounts.find(a=>a.id==='kimi').source,'server');
 await x.req('/owner-test/connections/budget','PUT',{monthlyUsd:5,ask:false,approved:true},x.token);const k=await x.say('Kısa bir fıkra anlatır mısın?',{provider:'kimi'});assert.equal(k.body.provider,'kimi');assert.equal(k.body.text,'hazır');assert(!JSON.stringify([...x.state.storage.rows]).includes('kkkk'));
});

test('real binding path needs Free plan attestation; no misleading connected status',async()=>{const ai=gemma(),x=await open({extra:{AI:ai}});const view=(await x.req('/owner-test/connections','GET',undefined,x.token)).body;assert.equal(view.freeUsage.planVerified,false);assert(view.free.every(r=>!r.ready));await x.say('Türkiye’nin başkenti neresi?');assert.equal(ai.calls.length,0);
 const y=await open({extra:{AI:ai,APEX_CF_TEST_WORKERS_FREE_PLAN_VERIFIED:'true',APEX_CF_TEST_WORKERS_FREE_PLAN_VALID_UNTIL_MS:String(Date.parse('2026-12-20T16:00Z'))}});const ready=(await y.req('/owner-test/connections','GET',undefined,y.token)).body;assert.equal(ready.freeUsage.planVerified,true);assert(ready.free.every(r=>r.ready));const v=await y.say('Türkiye’nin başkenti neresi?',{provider:'cf_gemma',freeOnly:true});assert.equal(v.body.provider,'cf_gemma');assert.equal(ai.calls.length,1);});

test('exact owner-app free selection and HAZIR literal answer uses selected real binding fixture, no task and no paid fallback',async()=>{const ai=gemma([],'HAZIR'),x=await open({ai});for(const [id,model] of [['cf_gemma','@cf/google/gemma-4-26b-a4b-it'],['cf_gptoss','@cf/openai/gpt-oss-120b']]){const r=await x.say('Sadece HAZIR yaz',{provider:id,freeOnly:true,forceCommand:false,classifyOnly:false,temporary:false,history:[]});assert.equal(r.status,200);assert.equal(r.body.kind,'chat');assert.equal(r.body.provider,id);assert.equal(r.body.text,'HAZIR');assert.equal(ai.calls.at(-1).model,model);}
 assert.equal(ai.calls.length,2);assert.equal((await x.req('/owner-test/tasks','GET',undefined,x.token)).body.tasks.length,0);
 const bad=await open({ai:{run:async model=>{if(model.includes('gemma'))throw Error('no such model');throw Error('must not substitute');}}});const v=await bad.say('Sadece HAZIR yaz',{provider:'cf_gemma',freeOnly:true});assert.equal(v.status,503);assert.equal(v.body.error,'provider_model_unavailable');
 const denied=await open({extra:{AI:gemma()}});const fail=await denied.say('Sadece HAZIR yaz',{provider:'cf_gemma',freeOnly:true});assert.equal(fail.status,503);assert.equal(fail.body.error,'provider_free_plan_unverified');
});

test('Tripo kendi hesabıyla bağlanır: yalnız bakiyesine bakılır, bir modele yetmeyen kredi “kredi yok” olur',async()=>{
 const seen=[],p='/owner-test/connections',x=await open({vaultFetch:providers({seen})});for(const key of ['abc',OR])assert.equal((await x.req(p,'POST',{account:'tripo',action:'connect',key,approved:true},x.token)).status,409);assert.equal(seen.length,0);
 const r=await x.req(p,'POST',{account:'tripo',action:'connect',key:TRIPO,approved:true},x.token),t=r.body.accounts.find(a=>a.id==='tripo');assert.equal(t.state,'ready');assert.deepEqual(t.balance,{amount:'25.00',currency:'USD'});assert.deepEqual(seen.map(s=>s.u),['https://openapi.tripo3d.ai/v3/account/balance']);
 assert(!JSON.stringify(r.body).includes('tttt'));assert(!JSON.stringify([...x.state.storage.rows]).includes('tttt'));
 const y=await open({vaultFetch:providers({tripo:1})});assert.equal((await y.req(p,'POST',{account:'tripo',action:'connect',key:TRIPO,approved:true},y.token)).body.accounts.find(a=>a.id==='tripo').state,'no_credit');
 const z=await open({vaultFetch:providers({refuse:['https://openapi.tripo3d.ai']})});const no=(await z.req(p,'POST',{account:'tripo',action:'connect',key:TRIPO,approved:true},z.token)).body;assert.equal(no.last.state,'invalid_key');assert.equal(no.accounts.find(a=>a.id==='tripo').state,'disconnected');
});
test('ücretsiz sohbetin bitiş günü yok; günlük durak yine Cloudflare’in ücretsiz payının altında',async()=>{
 const ai=gemma(),x=await open({extra:{AI:ai,APEX_CF_TEST_WORKERS_FREE_PLAN_VERIFIED:'true',APEX_CF_TEST_WORKERS_FREE_PLAN_VALID_UNTIL_MS:'1798986632000'}});x.clock.now=Date.parse('2027-03-01T10:00Z');
 assert.equal(x.w.freePlanVerified(),true);assert(FREE_DAILY_NEURONS<10000);const y=await open({extra:{AI:ai,APEX_CF_TEST_WORKERS_FREE_PLAN_VERIFIED:'false'}});assert.equal(y.w.freePlanVerified(),false);
});

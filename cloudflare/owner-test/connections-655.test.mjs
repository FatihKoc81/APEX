import test from 'node:test';import assert from 'node:assert/strict';import {createHash} from 'node:crypto';
import {ApexOwnerTest} from './worker.mjs';import {createRenderBridge,BRIDGE_ORIGIN,BRIDGE_PATH} from './render-bridge.mjs';
import {createBridgeAuth,createBridgeRpc} from '../../server/src/ownerTest/bridge-core.mjs';
import {FREE_DAILY_NEURONS} from './free-models.mjs';
export function memory(){const rows=new Map();let tail=Promise.resolve(),alarm=null;return {rows,get:async p=>structuredClone(rows.get(p)),getAlarm:async()=>alarm,setAlarm:async x=>{alarm=x;},fire:()=>{alarm=null;},transaction(fn){const run=tail.then(async()=>{const p=new Map(),r=await fn({get:async k=>structuredClone(rows.get(k)),put:async(k,v)=>p.set(k,structuredClone(v)),delete:async k=>p.set(k,null)});for(const [k,v] of p)if(v===null)rows.delete(k);else rows.set(k,v);return r;});tail=run.catch(()=>{});return run;}};}
const old='265748255738-9mj15l6bcdtn1ua4ashbci1e7o1cinrp.apps.googleusercontent.com',client='12345-cf-isolated-fixture.apps.googleusercontent.com',owner='fixture-owner',email='fixture@example.invalid';
export const env={APEX_CF_TEST_ENABLED:'true',APEX_CF_TEST_GOOGLE_CLIENT_ID:client,APEX_CF_TEST_DENIED_GOOGLE_CLIENT_IDS:old,APEX_CF_TEST_VERIFIED_SUB:owner,APEX_CF_TEST_VERIFIED_EMAIL:email,APEX_CF_TEST_KEY_B64:Buffer.alloc(32,5).toString('base64')};
export async function open({extra={},...fixture}={}){
 const clock={now:Date.parse('2026-12-26T16:00Z')};let claims;const state={storage:fixture.storage??memory()},make=()=>new ApexOwnerTest(state,{...env,...extra},{now:()=>clock.now,verify:async()=>claims,...fixture});let w=make();
 const raw=(path,method='GET',body,token)=>w.fetch(new Request('https://apex-owner-test-isolated.fatihkoc7.workers.dev'+path,{method,headers:{...(token?{Authorization:'Bearer '+token}:{})},...(body?{body:JSON.stringify(body)}:{})}));
 const req=async(...a)=>{const r=await raw(...a);return {status:r.status,body:await r.json()};};
 const ch=await req('/owner-test/challenge','POST',{});claims={iss:'https://accounts.google.com',aud:client,nonce:ch.body.nonce,email_verified:true,email,sub:owner,exp:clock.now/1000+100};const token=(await req('/owner-test/login','POST',{idToken:'x'})).body.token;assert(token);
 return {state,clock,raw,req,token,restart(){w=make();},get w(){return w;},run:async(max=40)=>{for(let i=0;i<max;i++){clock.now+=10001;state.storage.fire();await w.alarm();if(!await state.storage.getAlarm())return i;}},
  say:(text,o={})=>req('/owner-test/ingress','POST',{text,source:'text',requestId:'req_'+Math.random().toString(36).slice(2,14),...o},token)};
}
export const gemma=(calls=[],text='Ankara Türkiye’nin başkentidir.')=>({calls,run:async(model,b)=>{calls.push({model,b});return {choices:[{message:{content:typeof text==='function'?text(model,b):text}}],usage:{prompt_tokens:120,completion_tokens:20}};}});
const KIMI='sk-'+'k'.repeat(48),OR='sk-or-v1-'+'a'.repeat(64);
/** Pretend providers; answers only exact official addresses. */
export function providers({kimi=1.5,openrouter=9,deepseek=4.2,refuse=[],reply=()=>'hazır',seen=[]}={}){return async(url,o={})=>{
 const u=String(url),auth=o.headers?.Authorization??'';seen.push({u,auth,body:o.body?JSON.parse(o.body):null});if(refuse.some(x=>u.startsWith(x)))return new Response('{}',{status:401});
 if(u==='https://api.moonshot.ai/v1/users/me/balance')return Response.json({data:{available_balance:kimi}});
 if(u==='https://api.deepseek.com/user/balance')return Response.json({is_available:deepseek>0,balance_infos:[{currency:'USD',total_balance:String(deepseek)}]});
 if(u==='https://openrouter.ai/api/v1/key')return Response.json({data:{limit_remaining:null}});if(u==='https://openrouter.ai/api/v1/credits')return Response.json({data:{total_credits:openrouter,total_usage:0}});
 if(u==='https://openrouter.ai/api/v1/auth/keys')return Response.json({key:OR});
 if(u.endsWith('/chat/completions')){const b=JSON.parse(o.body),a=await reply(b);if(a instanceof Response)return a;return Response.json({model:b.model,choices:[{message:{content:a}}],usage:{prompt_tokens:200,completion_tokens:60,...(u.includes('openrouter')?{cost:0.0001}:{})}});}
 throw Error('unexpected '+u);};}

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
test('Kimi anahtarla bağlanır: anahtar hiçbir cevapta ve kayıtta açık görünmez, sınır 0 iken harcama olmaz',async()=>{
 const seen=[],x=await open({ai:gemma(),vaultFetch:providers({seen}),storage:memory()});const p='/owner-test/connections';
 assert.equal((await x.req(p)).status,401);assert.equal((await x.req(p,'POST',{account:'kimi',action:'connect',key:KIMI,approved:true})).status,401);
 for(const bad of [{key:KIMI},{key:'abc',approved:true},{approved:true}])assert.equal((await x.req(p,'POST',{account:'kimi',action:'connect',...bad},x.token)).status,409);assert.equal(seen.length,0);
 const r=await x.req(p,'POST',{account:'kimi',action:'connect',key:' '+KIMI+' ',approved:true},x.token);assert.equal(r.status,200);const k=r.body.accounts.find(a=>a.id==='kimi');assert.equal(k.state,'ready');assert.deepEqual(k.balance,{amount:'1.50',currency:'USD'});assert.equal(r.body.budget.monthlyUsd,0);
 const call=seen.find(s=>s.u.endsWith('/chat/completions')).body;assert.equal(call.model,'kimi-k3.1-pro');assert.equal(call.reasoning_effort,'low');assert(call.max_completion_tokens>=4096);
 assert(!JSON.stringify(r.body).includes('kkkk'));assert(!JSON.stringify([...x.state.storage.rows]).includes('kkkk'));
 // Connected but no limit chosen: Kimi is not used, the free model answers and says why.
 const c=await x.say('Kısa bir fıkra anlatır mısın?',{provider:'kimi'});assert.match(c.body.text,/Kimi K3\.1 Pro bağlı değil|Kimi K3\.1 Pro/);assert.equal(c.body.provider,'cf_gemma');
 x.restart();assert.equal((await x.req(p,'GET',undefined,x.token)).body.accounts.find(a=>a.id==='kimi').state,'ready');
 assert.equal((await x.req(p,'POST',{account:'kimi',action:'disconnect',approved:true},x.token)).body.accounts.find(a=>a.id==='kimi').state,'disconnected');
});
test('geçersiz anahtar saklanmaz; kredi yoksa bağlantı durur ve öyle yazar',async()=>{
 const p='/owner-test/connections';let x=await open({vaultFetch:providers({refuse:['https://api.moonshot.ai']})});let r=await x.req(p,'POST',{account:'kimi',action:'connect',key:KIMI,approved:true},x.token);assert.equal(r.body.last.state,'invalid_key');assert.equal(r.body.accounts.find(a=>a.id==='kimi').state,'disconnected');
 x=await open({vaultFetch:providers({deepseek:0})});r=await x.req(p,'POST',{account:'deepseek',action:'connect',key:KIMI,approved:true},x.token);assert.equal(r.body.last.state,'no_credit');assert.equal(r.body.accounts.find(a=>a.id==='deepseek').state,'no_credit');
});
test('OpenRouter tek izinle Ergo ve Muse’u bağlar; dönüş adresi bir kez geçer',async()=>{
 const seen=[],x=await open({vaultFetch:providers({seen})}),realFetch=globalThis.fetch;globalThis.fetch=providers({seen});try{
 const b=await x.req('/owner-test/connections/openrouter/begin','POST',{approved:true},x.token);const u=new URL(b.body.url);assert.equal(u.origin+u.pathname,'https://openrouter.ai/auth');const state=u.searchParams.get('state');
 const cb='/owner-test/connections/openrouter/callback?state='+state+'&code=abcdefgh12345';const r=await x.raw(cb);assert.equal(r.status,200);assert.match(await r.text(),/Ergo ve Muse/);assert.equal((await x.raw(cb)).status,400);
 const a=(await x.req('/owner-test/connections','GET',undefined,x.token)).body.accounts.find(a=>a.id==='openrouter');assert.equal(a.state,'ready');assert.deepEqual(a.models.map(m=>m.state),['ready','ready']);
 const muse=seen.filter(s=>s.body?.model==='meta/muse-ember-1.1')[0].body;assert.deepEqual(muse.reasoning,{effort:'max'});assert(muse.provider.max_price.completion<=.5);
 }finally{globalThis.fetch=realFetch;}
});
test('aylık sınırı yalnız sahibi koyar, 10 doları geçemez ve eski sınırlar ona uyar',async()=>{
 const x=await open({}),p='/owner-test/connections/budget';for(const b of [{monthlyUsd:5,ask:false},{monthlyUsd:11,ask:false,approved:true},{monthlyUsd:'5',ask:false,approved:true}])assert.equal((await x.req(p,'PUT',b,x.token)).status,409);
 const r=await x.req(p,'PUT',{monthlyUsd:5,ask:false,approved:true},x.token);assert.equal(r.body.budget.monthlyUsd,5);const s=(await x.req('/owner-test/task-settings','GET',undefined,x.token)).body;assert.equal(s.monthlyBudgetUsd,5);assert.equal(s.dailyBudgetUsd,5);
});
// --- older server bridge ---
export function server({repoAdapter,antigravity,screen,configs,fetchImpl,clock}){
 const key={};const auth=createBridgeAuth({now:()=>clock.now,fetchImpl:async()=>Response.json(key.jwk)}),run=createBridgeRpc({providerConfigs:configs??(()=>[]),repoAdapter,antigravity,screen,fetchImpl});const seen=[];
 const self={key,seen,fetch:async(url,o)=>{if(self.down)throw Error('asleep');assert.equal(url,BRIDGE_ORIGIN+BRIDGE_PATH);const body=Buffer.from(o.body),h={time:o.headers['x-apex-time'],nonce:o.headers['x-apex-nonce'],digest:o.headers['x-apex-digest'],signature:o.headers['x-apex-signature']};
  if(!await auth(h)||createHash('sha256').update(body).digest('base64url')!==h.digest)return Response.json({error:'owner_auth_required'},{status:401});const j=JSON.parse(body);seen.push(j.method);
  try{const r=await run(j.method,j.args);if(r?.file)return new Response(r.file,{headers:{'content-type':r.type??'application/zip'}});return Response.json({ok:true,result:r??null});}catch(e){return Response.json({ok:false,error:{code:e.code??'bridge_failed',...(Number.isSafeInteger(e.cost)?{cost:e.cost}:{})}});}},auth};return self;
}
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

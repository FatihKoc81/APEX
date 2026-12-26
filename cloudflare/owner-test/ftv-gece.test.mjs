import test from 'node:test';import assert from 'node:assert/strict';
import {createFtvGece,geceGorevi,GECE_ID} from './ftv-gece.mjs';
const kv=ilk=>{const m=new Map(Object.entries(ilk));return {m,get:async k=>m.get(k)??null,put:async(k,v)=>{m.set(k,v);}};};
const now=Date.parse('2026-12-27T09:00:00+03:00');
const son={gece:'2026-12-27',basladi:'2026-12-27T03:00+03:00',bitti:'2026-12-27T04:10+03:00',durum:'bitti',ozet:'1 hata düzeldi (Home ekranında çökme). F TV ve İBRAHİM 1.0.378 yayında.',hatalar:[{yer:'Home',tur:'cokme',durum:'yayinlandi',aciklama:'Boş liste okunuyordu.',surum:378},{yer:'Canli',tur:'donma',durum:'duzeltilemedi',neden:'bağımsız denetim uygun bulmadı'}]};
const durum=JSON.stringify({sonGece:son,gecmis:[son,{gece:'2026-12-26',ozet:'Yeni hata yok, hiçbir şey değişmedi.'}]});
test('uygulamanın kabul ettiği biçim; liste hızlı yenilemeyi tetiklemez, ayrıntıda Durdur çıkar',async()=>{
 assert.match(GECE_ID,/^multi_[A-Za-z0-9_-]{32}$/);
 const g=createFtvGece({kv:kv({durum}),now:()=>now}),l=await g.ekle({tasks:[{id:'x'}],nextCursor:null});
 assert.equal(l.tasks.length,2);assert.equal(l.tasks[0].status,'completed');assert.match(l.tasks[0].prompt,/^F TV gece bakımı: 1 hata düzeldi/);
 const d=await g.detail();assert.equal(d.status,'queued');assert.match(d.result,/27 Aralık gecesi: 1 hata düzeldi/);assert.match(d.result,/26 Aralık: Yeni hata yok/);
 assert.deepEqual(d.steps.map(s=>[s.status,s.text,s.error]),[['completed','Home: Boş liste okunuyordu.',undefined],['failed','Canli','bağımsız denetim uygun bulmadı']]);assert.equal(d.spentUsd,0);
});
test('durdurulur, açılır; tekrar basmak ve bilinmeyen işlem değiştirmez',async()=>{
 const k=kv({}),g=createFtvGece({kv:k,now:()=>now});assert.equal((await g.detail()).status,'queued');assert.match((await g.detail()).result,/Henüz bir gece çalışmadı/);
 assert.equal((await g.control({action:'pause'})).status,'paused');assert.equal(k.m.get('acik'),'hayir');assert.equal(await g.control({action:'pause'}),null);
 const l=await g.ekle({tasks:[]});assert.equal(l.tasks[0].status,'paused');assert.equal(l.tasks[0].prompt,'F TV gece bakımı kapalı');
 assert.equal((await g.control({action:'resume'})).status,'queued');assert.equal(k.m.get('acik'),'evet');assert.equal(await g.control({action:'approve'}),null);
});
test('sürerken çalışıyor görünür, yarıda kalmışsa söyler, KV okunamazsa görev listesi yine gelir',async()=>{
 const s={gece:'2026-12-27',basladi:'2026-12-27T03:00+03:00',durum:'calisiyor',ozet:''};
 assert.equal(geceGorevi({acik:true,durum:{sonGece:s}},{now}).status,'running');
 const eski=geceGorevi({acik:true,durum:{sonGece:s}},{now:now+20*3600000});assert.equal(eski.status,'completed');assert.match(eski.prompt,/yarıda kaldı/);
 const g=createFtvGece({kv:{get:async()=>{throw Error('kv')},put:async()=>{}},now:()=>now});assert.deepEqual(await g.ekle({tasks:[{id:'x'}]}),{tasks:[{id:'x'}]});
 for(const bozuk of ['{','null','[]','{"sonGece":3}','{"sonGece":{"hatalar":[null]}}'])assert.equal((await createFtvGece({kv:kv({durum:bozuk}),now:()=>now}).detail()).id,GECE_ID);
});
import {ApexOwnerTest} from './worker.mjs';
function memory(){const rows=new Map();let tail=Promise.resolve(),alarm=null;return {get:async p=>structuredClone(rows.get(p)),getAlarm:async()=>alarm,setAlarm:async x=>{alarm=x;},transaction(fn){const run=tail.then(async()=>{const p=new Map(),r=await fn({get:async k=>structuredClone(rows.get(k)),put:async(k,v)=>p.set(k,structuredClone(v)),delete:async k=>p.set(k,null)});for(const [k,v] of p)if(v===null)rows.delete(k);else rows.set(k,v);return r;});tail=run.catch(()=>{});return run;}};}
test('sunucu: oturumsuz ne okunur ne kapatılır; bağ yoksa eskisi gibi çalışır',async()=>{
 const client='12345-cf-isolated-fixture.apps.googleusercontent.com',owner='fixture-owner',email='fixture@example.invalid',env={APEX_CF_TEST_ENABLED:'true',APEX_CF_TEST_GOOGLE_CLIENT_ID:client,APEX_CF_TEST_DENIED_GOOGLE_CLIENT_IDS:'265748255738-9mj15l6bcdtn1ua4ashbci1e7o1cinrp.apps.googleusercontent.com',APEX_CF_TEST_VERIFIED_SUB:owner,APEX_CF_TEST_VERIFIED_EMAIL:email,APEX_CF_TEST_KEY_B64:Buffer.alloc(32,5).toString('base64')};
 const gir=async ek=>{let claims;const w=new ApexOwnerTest({storage:memory()},{...env,...ek},{now:()=>now,verify:async()=>claims,catalog:{catalog:async()=>[],listBranches:async()=>[]}});
  const req=async(path,method='GET',body,token)=>{const r=await w.fetch(new Request('https://test.invalid'+path,{method,headers:{...(token?{Authorization:'Bearer '+token}:{})},...(body?{body:JSON.stringify(body)}:{})}));return {status:r.status,body:await r.json()};};
  const n=(await req('/owner-test/challenge','POST',{})).body.nonce;claims={iss:'https://accounts.google.com',aud:client,nonce:n,email_verified:true,email,sub:owner,exp:now/1000+100};
  return {req,token:(await req('/owner-test/login','POST',{idToken:'fixture'})).body.token};};
 const k=kv({durum}),yol='/owner-test/tasks/'+GECE_ID,a=await gir({FTV_GECE:k});
 assert.equal((await a.req(yol)).status,401);assert.equal((await a.req(yol+'/control','POST',{action:'pause'})).status,401);assert.equal(k.m.has('acik'),false);
 assert.equal((await a.req('/owner-test/tasks','GET',undefined,a.token)).body.tasks[0].id,GECE_ID);assert.equal((await a.req(yol,'GET',undefined,a.token)).body.status,'queued');
 assert.equal((await a.req(yol+'/control','POST',{action:'pause'},a.token)).body.status,'paused');assert.equal(k.m.get('acik'),'hayir');assert.equal((await a.req(yol+'/control','POST',{action:'pause'},a.token)).status,409);
 const b=await gir({});assert.deepEqual((await b.req('/owner-test/tasks','GET',undefined,b.token)).body.tasks,[]);assert.equal((await b.req(yol,'GET',undefined,b.token)).status,404);
});

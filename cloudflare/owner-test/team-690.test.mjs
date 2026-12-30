// The owner's drawing of 2026-12-29: Kimi leads, Ergo writes, DeepSeek tries, Muse researches, Opus takes what Ergo could not solve,
// Nano Banana makes pictures, Tripo makes 3D models. One broken step never stops the others. All providers are pretend here.
import test from 'node:test';import assert from 'node:assert/strict';
import {open,gemma,providers,server,TRIPO,PNG,glb} from './fixture-655.mjs';import {createRenderBridge} from './render-bridge.mjs';
const J=o=>JSON.stringify(o),KEY='sk-'+'k'.repeat(48),OPUS='anthropic/claude-opus-5.6',ERGO='amazon/ergo-1.0';
const role=b=>/ekibinin (\w+) ajanısın/.exec(b.messages[0].content)?.[1]??'chat';
async function team({budget=5,ask=false,repo,tripoOn=true,...p}={}){
 const seen=[],clock={now:0},fetchImpl=providers({seen,...p}),real=globalThis.fetch;globalThis.fetch=fetchImpl;
 const s=server({clock,repoAdapter:repo??{catalog:async()=>[]},antigravity:{status:async()=>({available:false})}}),kv={},b=createRenderBridge({key:Buffer.alloc(32,5),storage:{read:async()=>kv,tx:async f=>f(kv)},enabled:true,now:()=>clock.now,fetchImpl:s.fetch});s.key.jwk=await b.publicKey();
 const x=await open({ai:gemma([],J({done:true,answer:'ücretsiz sonuç'})),bridge:b,vaultFetch:fetchImpl});Object.defineProperty(clock,'now',{get:()=>x.clock.now});
 const c='/owner-test/connections';await x.req(c,'GET',undefined,x.token);
 for(const [account,key] of [['kimi',KEY],['deepseek',KEY],['openrouter','sk-or-v1-'+'a'.repeat(64)],...(tripoOn?[['tripo',TRIPO]]:[])])await x.req(c,'POST',{account,action:'connect',key,approved:true},x.token);
 await x.req(c+'/budget','PUT',{monthlyUsd:budget,ask,approved:true},x.token);if(repo)await x.req('/owner-test/permissions/control','POST',{id:'github_candidate_write',scope:'FatihKoc81/F_TV',action:'grant',revision:0,approved:true},x.token);seen.length=0;
 return {x,seen,done:()=>{globalThis.fetch=real;},hits:end=>seen.filter(r=>r.u.endsWith(end)).length,task:async id=>(await x.req('/owner-test/tasks/'+id,'GET',undefined,x.token)).body,
  async order(text,rounds){const r=await x.say(text);assert.equal(r.status,202,J(r.body));await x.run(rounds);return (await x.req('/owner-test/tasks/'+r.body.id,'GET',undefined,x.token)).body;},
  async file(a){const parts=[];for(let i=0;i<a.chunks;i++)parts.push(Buffer.from((await x.req(a.downloadPath+'/'+i,'GET',undefined,x.token)).body.data,'base64'));return Buffer.concat(parts);}};
}
const code=log=>({catalog:async()=>[{fullName:'FatihKoc81/F_TV',defaultBranch:'main',private:false,canWrite:true}],branches:async()=>['main'],resolveTarget:async()=>({kind:'matched',repo:'FatihKoc81/F_TV',sourceRef:{sourceBranch:'main',sourceSha:'a'.repeat(40)}}),list:async()=>['src/a.js'],read:async(r,b,f)=>f.map(path=>({path,content:'eski'})),resumeWrite:async()=>null,write:async w=>{log.push('write');return {repo:w.repo,branch:w.branch,sha:'b'.repeat(40)};},review:async()=>[{diff:'-eski +yeni'}],integrate:async()=>{log.push('ci');return {sha:'c'.repeat(40),testsPassed:true,checks:[{name:'test',status:'success'}],apks:[]};}});
const codePlan=J({mode:'write_review',steps:[{id:'kod',role:'writer',prompt:'düğmeyi düzelt',dependsOn:[],files:['src/a.js']},{id:'inceleme',role:'review',prompt:'incele',dependsOn:['kod'],files:[]}]}),patch=J({patch:[{path:'src/a.js',old:'eski',new:'yeni'}],summary:'değişti'}),CODE='F TV uygulamasında kumanda düğmesini düzelt kod yaz';

test('Ergo’nun kodu iki kez geri dönerse iş Opus’a geçer; Opus’unki geçince Kimi bitirir',async()=>{
 const log=[],t=await team({repo:code(log),reply:b=>{const r=role(b);log.push(r+'='+b.model);if(r==='manager')return codePlan;if(r==='writer')return patch;if(r==='review')return J({approved:log.includes('writer='+OPUS),summary:'uzun basma çalışmıyor'});return J({done:true,answer:'Düğme düzeldi.'});}});
 try{const d=await t.order(CODE);assert.equal(d.status,'completed',J(d));assert.deepEqual(log.filter(l=>l.startsWith('writer=')),['writer='+ERGO,'writer='+ERGO,'writer='+OPUS]);
 const e=d.events.find(e=>e.type==='escalate');assert.equal(e.from,'amazon_ergo');assert.equal(e.to,'claude_opus');assert.equal(d.steps.find(s=>s.id==='kod').provider,'claude_opus');assert.equal(d.events.filter(e=>e.type==='sent_back').length,2);
 const opus=t.seen.find(r=>r.body?.model===OPUS).body;assert.deepEqual(opus.reasoning,{effort:'low'});assert.match(opus.messages[1].content,/uzun basma çalışmıyor/);}finally{t.done();}
});
test('dosyaya uymayan yama bir kez Ergo’ya nedeniyle döner, ikincide Opus yazar',async()=>{
 const log=[],asks=[],t=await team({repo:code(log),reply:b=>{const r=role(b);if(r==='manager')return codePlan;if(r==='writer'){asks.push([b.model,JSON.parse(b.messages[1].content).instruction]);return b.model===OPUS?patch:J({patch:[{path:'src/baska.js',old:'a',new:'b'}]});}if(r==='review')return J({approved:true});return J({done:true,answer:'Bitti.'});}});
 try{const d=await t.order(CODE);assert.equal(d.status,'completed',J(d));assert.deepEqual(asks.map(a=>a[0]),[ERGO,ERGO,OPUS]);assert.match(asks[1][1],/önceki yama dosyayla eşleşmedi/);assert(d.events.some(e=>e.type==='escalate'));}finally{t.done();}
});
test('Ergo yalnız cevap vermezse iş DeepSeek’e geçer, pahalı Opus’a dokunulmaz',async()=>{
 const log=[],t=await team({repo:code(log),reply:b=>{if(b.model===ERGO)return new Response('{}',{status:503});const r=role(b);log.push(r+'='+b.model);return r==='manager'?codePlan:r==='writer'?patch:r==='review'?J({approved:true}):J({done:true,answer:'Bitti.'});}});
 try{const d=await t.order(CODE);assert.equal(d.status,'completed',J(d));assert.deepEqual(log.filter(l=>l.startsWith('writer=')),['writer=deepseek-flash']);assert.equal(d.events.find(e=>e.type==='takeover').to,'deepseek_v41');assert(!t.seen.some(r=>r.body?.model===OPUS));}finally{t.done();}
});
const both=J({mode:'parallel',steps:[{id:'logo',role:'image',prompt:'A golden crescent logo on navy',dependsOn:[]},{id:'kale',role:'model3d',prompt:'A stylized medieval castle',dependsOn:[]},{id:'yazi',role:'analysis',prompt:'tanıtım yaz',dependsOn:[]}]}),ASK='Oyunum için bir logo görseli ve bir 3D kale modeli hazırla, kısa tanıtım yaz';
const plain=plan=>b=>{const r=role(b);return r==='manager'?plan:r==='final'?J({done:true,answer:'Logo, kale ve yazı hazır.'}):'Kısa tanıtım.';};
test('görseli Nano Banana, 3D modeli Tripo yapar; ikisi de telefona iner, harcama işin üstünde yazar',async()=>{
 let looks=0;const model=glb(700000),t=await team({model,status:()=>++looks<3?{status:'running'}:{status:'success'},reply:plain(both)});
 try{const d=await t.order(ASK);assert.equal(d.status,'completed',J(d));assert.equal(d.result,'Logo, kale ve yazı hazır.');assert.deepEqual(d.artifacts.map(a=>a.name).sort(),['nano-banana.png','tripo.glb']);
 for(const a of d.artifacts)assert((await t.file(a)).equals(a.name==='tripo.glb'?model:PNG),a.name);
 assert.equal(t.hits('/images'),1);assert.equal(t.hits('/text-to-model'),1);assert(looks>=3);const img=t.seen.find(r=>r.u.endsWith('/images')).body;assert.equal(img.model,'google/gemini-nano-banana-3');assert.equal(img.prompt,'A golden crescent logo on navy');
 const o=t.seen.find(r=>r.u.endsWith('/text-to-model')).body;assert.equal(o.model,'P2-20260801');assert.equal(o.prompt,'A stylized medieval castle');assert(d.spentUsd>1.134&&d.spentUsd<1.2,String(d.spentUsd));assert.equal(d.reservedUsd,0);
 const v=(await t.x.req('/owner-test/connections','GET',undefined,t.x.token)).body;assert(v.spentUsd>=1.134);assert.equal(v.ledgerComplete,true);}finally{t.done();}
});
test('Tripo yapamazsa parası geri yazılır, öbür işler biter, Kimi eksiği söyler; ikinci sipariş verilmez',async()=>{
 let told;const t=await team({status:()=>({status:'failed'}),reply:b=>{if(role(b)==='final')told=JSON.parse(b.messages[1].content);return plain(both)(b);}});
 try{const d=await t.order(ASK);assert.equal(d.status,'completed',J(d));const k=d.steps.find(s=>s.id==='kale');assert.equal(k.gap,'creative_refused');assert.match(k.text,/3D model yapılamadı/);assert(d.spentUsd<.1,String(d.spentUsd));assert.equal(t.hits('/text-to-model'),1);assert.deepEqual(d.artifacts.map(a=>a.name),['nano-banana.png']);
 assert.equal(d.events.find(e=>e.type==='gap').role,'model3d');assert(J(told).includes('creative_refused'));}finally{t.done();}
});
test('görselin cevabı yolda kaybolursa ikinci kez para verilmez, iş onsuz sürer',async()=>{
 const t=await team({image:()=>{throw Error('reset');},reply:plain(both)});try{const d=await t.order(ASK);assert.equal(d.status,'completed',J(d));assert.equal(d.steps.find(s=>s.id==='logo').gap,'provider_network');assert.equal(t.hits('/images'),1);assert(d.steps.find(s=>s.id==='logo').spentUsd>=.12);}finally{t.done();}
});
test('sunucu 3D model beklerken yeniden başlarsa aynı sipariş sürer',async()=>{
 let ready=false;const t=await team({status:()=>({status:ready?'success':'queued'}),reply:plain(both)});try{const r=await t.x.say(ASK);await t.x.run(6);assert.equal((await t.x.req('/owner-test/team','GET',undefined,t.x.token)).body.work[0].steps.find(s=>s.role==='model3d').status,'running','Tripo is working, the drawing says so');assert.equal((await t.task(r.body.id)).status,'running');ready=true;t.x.restart();await t.x.run();const d=await t.task(r.body.id);assert.equal(d.status,'completed',J(d));assert.equal(t.hits('/text-to-model'),1);assert.equal(d.artifacts.length,2);}finally{t.done();}
});
test('istenmeyen görsel ya da 3D model yapılmaz, plan yazsa bile para gitmez',async()=>{
 const t=await team({reply:plain(both)});try{const d=await t.order('Bana kısa bir tanıtım yazısı hazırla');assert.equal(d.status,'completed',J(d));assert.equal(t.hits('/images')+t.hits('/text-to-model'),0);assert.deepEqual(d.steps.filter(s=>['image','model3d'].includes(s.role)),[]);}finally{t.done();}
});
test('Tripo bağlı değilse öbür işler yapılır ve sebep yazar; yalnız 3D istenmişse nereden bağlanacağı söylenir',async()=>{
 let plan=both,asked;const t=await team({tripoOn:false,reply:b=>{if(role(b)==='manager')asked=JSON.parse(b.messages[1].content).askedButNotConnected;return plain(plan)(b);}});
 try{const d=await t.order(ASK);assert.equal(d.status,'completed',J(d));assert.deepEqual(asked,['model3d']);assert.equal(d.steps.find(s=>s.id==='kale').gap,'no_provider');assert.equal(d.artifacts.length,1);
 plan=J({mode:'single',steps:[{id:'kale',role:'model3d',prompt:'castle',dependsOn:[]}]});const e=await t.order('Bana bir 3D kale modeli üret');assert.equal(e.status,'failed');assert.match(e.error,/bağlı değil.*Yapay zekâ bağlantıları/);assert.equal(e.spentUsd<.01,true);}finally{t.done();}
});
test('her seferinde sor açıksa tek onay görselin ve 3D modelin tutarını da söyler; sınır 0 iken bağlı modeller ayrıca bildirilir',async()=>{
 const t=await team({ask:true,reply:plain(both)});try{const r=await t.x.say(ASK);await t.x.run(4);let d=await t.task(r.body.id);assert.equal(d.status,'waiting_approval');assert.match(d.approval.description,/Görsel için en çok 0\.12 USD.*3D model için en çok 1\.10 USD/);assert.equal(t.seen.filter(s=>s.body?.model).length,0);
 await t.x.req('/owner-test/connections/budget','PUT',{monthlyUsd:0,ask:true,approved:true},t.x.token);const v=(await t.x.req('/owner-test/team','GET',undefined,t.x.token)).body;assert.equal(v.lanes.model3d,null);for(const id of ['kimi','amazon_ergo','claude_opus','nano_banana','tripo'])assert(v.linked.includes(id),id);}finally{t.done();}
});
test('aylık sınır 3D modele yetmezse model alınmaz, gerisi biter',async()=>{
 const t=await team({budget:.8,reply:plain(both)});try{const d=await t.order(ASK);assert.equal(d.status,'completed',J(d));assert.equal(d.steps.find(s=>s.id==='kale').gap,'budget');assert.equal(t.hits('/text-to-model'),0);assert(d.spentUsd<=.8);}finally{t.done();}
});
test('araştırma adımı hiçbir modelle olmazsa iş durmaz, eksik yazılır',async()=>{
 const plan=J({mode:'parallel',steps:[{id:'bak',role:'research',prompt:'rakipleri ara',dependsOn:[]},{id:'yaz',role:'analysis',prompt:'yaz',dependsOn:[]}]});
 const x=await team({reply:b=>role(b)==='research'?new Response('{}',{status:503}):plain(plan)(b)});try{
 // The free models are asked too; they are pretend-silent for this step only.
 const run=x.x.w.ai.run;x.x.w.ai.run=async(m,b)=>{if(b.messages[1]?.content.includes('"role":"research"'))throw Error('3040 capacity');return run(m,b);};
 const d=await x.order('Rakipleri araştır ve kısa bir yazı hazırla',60);assert.equal(d.status,'completed',J(d));assert(d.steps.find(s=>s.id==='bak').gap);assert(d.events.some(e=>e.type==='gap'));}finally{x.done();}
});
test('OpenRouter eski sunucudan bağlanınca Opus ve görsel de oradan çalışır; anahtar Worker’a hiç gelmez, güncellenmemiş sunucuda açıkça yazar',async()=>{
 const seen=[],clock={now:0},fetchImpl=providers({seen,reply:plain(J({mode:'single',steps:[{id:'logo',role:'image',prompt:'logo',dependsOn:[]}]}))}),OR='sk-or-v1-'+'z'.repeat(64);
 const s=server({clock,fetchImpl,repoAdapter:{catalog:async()=>[]},antigravity:{status:async()=>({available:false})},configs:()=>[['kimi','kimi-k3.1-pro','https://api.moonshot.ai/v1',KEY],['amazon_ergo','amazon/ergo-1.0','https://openrouter.ai/api/v1',OR],['muse_ember','meta/muse-ember-1.1:free','https://openrouter.ai/api/v1',OR]].map(([id,model,baseUrl,key])=>({id,model,baseUrl,key,kind:'openai',configured:true}))}),mk=async old=>{const kv={},b=createRenderBridge({key:Buffer.alloc(32,5),storage:{read:async()=>kv,tx:async f=>f(kv)},enabled:true,now:()=>clock.now,fetchImpl:async(u,o)=>{const r=await s.fetch(u,o);if(!old||JSON.parse(Buffer.from(o.body)).method!=='hello')return r;const j=await r.json();delete j.result.image;j.result.models=j.result.models.filter(m=>m.id!=='claude_opus');return Response.json(j);}});s.key.jwk=await b.publicKey();return b;};
 const go=async old=>{const x=await open({ai:gemma(),bridge:await mk(old),vaultFetch:async()=>{throw Error('no direct call');}});Object.defineProperty(clock,'now',{configurable:true,get:()=>x.clock.now});await x.req('/owner-test/connections','GET',undefined,x.token);let v;for(const account of ['kimi','openrouter'])v=(await x.req('/owner-test/connections','POST',{account,action:'connect',useServer:true,approved:true},x.token)).body;return {x,models:Object.fromEntries(v.accounts.find(a=>a.id==='openrouter').models.map(m=>[m.id,m.state]))};};
 const {x,models}=await go(false);assert.deepEqual(models,{amazon_ergo:'ready',muse_ember:'ready',claude_opus:'ready',nano_banana:'ready'});assert(!seen.some(r=>r.u.endsWith('/images')));
 await x.req('/owner-test/connections/budget','PUT',{monthlyUsd:2,ask:false,approved:true},x.token);const r=await x.say('Bana bir logo çiz');assert.equal(r.status,202,J(r.body));await x.run();const d=(await x.req('/owner-test/tasks/'+r.body.id,'GET',undefined,x.token)).body;
 assert.equal(d.status,'completed',J(d));assert.equal(d.artifacts[0].name,'nano-banana.png');assert.equal(seen.find(r=>r.u.endsWith('/images')).auth,'Bearer '+OR);assert(!JSON.stringify([...x.state.storage.rows]).includes('zzzz'));assert(s.seen.includes('image'));
 assert.deepEqual((await go(true)).models,{amazon_ergo:'ready',muse_ember:'ready',claude_opus:'unreachable',nano_banana:'unreachable'});
});

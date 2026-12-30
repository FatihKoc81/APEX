// The owner's order from one sentence to a proven result: Kimi leads, Ergo writes, DeepSeek tests, Muse reviews.
// Providers and GitHub are pretend here; real calls need the owner's connections and limit.
import test from 'node:test';import assert from 'node:assert/strict';
import {open,gemma,providers,server,memory} from './fixture-655.mjs';import {createRenderBridge} from './render-bridge.mjs';
const J=o=>JSON.stringify(o),KIMI='sk-'+'k'.repeat(48);
async function team({reply,repo,budget=5,ask=false,ai=gemma([],J({done:true,answer:'ücretsiz sonuç'})),...p}={}){
 const seen=[],clock={now:0},fetchImpl=providers({seen,reply,...p}),real=globalThis.fetch;globalThis.fetch=fetchImpl;
 const s=server({clock,repoAdapter:repo??{catalog:async()=>[]},antigravity:{status:async()=>({available:false})}}),kv={};const b=createRenderBridge({key:Buffer.alloc(32,5),storage:{read:async()=>kv,tx:async f=>f(kv)},enabled:true,now:()=>clock.now,fetchImpl:s.fetch});s.key.jwk=await b.publicKey();
 const x=await open({ai,bridge:b,vaultFetch:fetchImpl});Object.defineProperty(clock,'now',{get:()=>x.clock.now});
 const c='/owner-test/connections';await x.req(c,'GET',undefined,x.token);
 for(const [account,key] of [['kimi',KIMI],['deepseek',KIMI],['openrouter','sk-or-v1-'+'a'.repeat(64)]])await x.req(c,'POST',{account,action:'connect',key,approved:true},x.token);
 await x.req(c+'/budget','PUT',{monthlyUsd:budget,ask,approved:true},x.token);seen.length=0;
 return {x,seen,server:s,done:()=>{globalThis.fetch=real;},models:()=>seen.filter(r=>r.body?.model).map(r=>r.body.model),task:async id=>(await x.req('/owner-test/tasks/'+id,'GET',undefined,x.token)).body};
}
const role=b=>/ekibinin (\w+) ajanısın/.exec(b.messages[0].content)?.[1]??'chat';
test('tek cümleden kanıtlı sonuca: Kimi böler, Ergo yazar, DeepSeek test ekler, Muse inceler, Kimi bitirir; maliyet görünür',async()=>{
 const log=[],repo={catalog:async()=>[{fullName:'FatihKoc81/F_TV',defaultBranch:'main',private:false,canWrite:true}],branches:async()=>['main'],resolveTarget:async()=>({kind:'matched',repo:'FatihKoc81/F_TV',sourceRef:{sourceBranch:'main',sourceSha:'a'.repeat(40)}}),list:async()=>['src/a.js','test/a.test.js'],read:async(r,br,f)=>f.map(path=>({path,content:'eski'})),resumeWrite:async()=>null,write:async w=>{log.push('write:'+w.branch.split('-').at(-1)+':'+w.patch[0].path);return {repo:w.repo,branch:w.branch,sha:'b'.repeat(40)};},review:async()=>[{diff:'-eski +yeni'}],integrate:async()=>{log.push('ci');return {sha:'c'.repeat(40),testsPassed:true,checks:[{name:'test',status:'success'}],apks:[]};}};
 const t=await team({repo,reply:b=>{const r=role(b);log.push(r+'='+b.model);if(r==='manager')return J({mode:'parallel',steps:[{id:'kod',role:'writer',prompt:'düğmeyi düzelt',dependsOn:[],files:['src/a.js']},{id:'deneme',role:'test_writer',prompt:'test yaz',dependsOn:[],files:['test/a.test.js']},{id:'inceleme',role:'review',prompt:'incele',dependsOn:['kod','deneme'],files:[]}]});if(r==='writer'||r==='test_writer'){const f=JSON.parse(b.messages[1].content).files[0].path;return J({patch:[{path:f,old:'eski',new:'yeni'}],summary:'değişti'});}if(r==='review')return J({approved:true,summary:'uygun'});return J({done:true,answer:'Düğme düzeldi, testler geçti.'});}});
 try{const x=t.x;await x.req('/owner-test/permissions/control','POST',{id:'github_candidate_write',scope:'FatihKoc81/F_TV',action:'grant',revision:0,approved:true},x.token);
 const r=await x.say('F TV uygulamasında kumanda düğmesini düzelt kod yaz');assert.equal(r.status,202,J(r.body));const rounds=await x.run();const d=await t.task(r.body.id);
 assert.equal(d.status,'completed',J(d));assert.equal(d.result,'Düğme düzeldi, testler geçti.');assert(rounds<=2,'one wake-up is enough, got '+rounds);
 assert(log.includes('manager=kimi-k3.1-pro'));assert(log.includes('writer=amazon/ergo-1.0'));assert(log.includes('test_writer=deepseek-flash'));assert(log.includes('review=meta/muse-ember-1.1'));assert(log.includes('final=kimi-k3.1-pro'));assert(log.indexOf('ci')<log.indexOf('final=kimi-k3.1-pro'));
 const w=d.steps.find(s=>s.id==='kod'),i=d.steps.find(s=>s.role==='review');assert.notEqual(w.provider,i.provider);assert(d.spentUsd>0&&d.spentUsd<.05,String(d.spentUsd));assert.equal(d.reservedUsd,0);
 const v=(await x.req('/owner-test/connections','GET',undefined,x.token)).body;assert(v.spentUsd>=d.spentUsd);
 }finally{t.done();}
});
test('Kimi eksik bulursa aynı adıma nedeniyle geri gönderir, kullanıcı bir şey yazmaz; en çok üç tur',async()=>{
 let finals=0,prompts=[];const t=await team({reply:b=>{const r=role(b);if(r==='manager')return J({mode:'pipeline',steps:[{id:'arastir',role:'research',prompt:'üç rakibi araştır',dependsOn:[]},{id:'yaz',role:'analysis',prompt:'özetle',dependsOn:['arastir']}]});if(r==='final')return ++finals<2?J({done:false,redo:[{id:'arastir',reason:'fiyatlar eksik'}]}):J({done:true,answer:'Üç rakip ve fiyatları.'});prompts.push(b.messages[1].content);return 'bulgu '+prompts.length;}});
 try{const r=await t.x.say('Üç rakip uygulamayı araştır ve karşılaştır');await t.x.run();const d=await t.task(r.body.id);assert.equal(d.status,'completed');assert.equal(d.result,'Üç rakip ve fiyatları.');assert.equal(finals,2);assert(prompts.some(p=>p.includes('fiyatlar eksik')));assert.equal(d.rounds,1);assert.equal(d.events.find(e=>e.type==='sent_back').by,'kimi');
 finals=-9;const r2=await t.x.say('Üç rakip uygulamayı daha araştır ve karşılaştır');await t.x.run();assert.equal((await t.task(r2.body.id)).status,'completed');}finally{t.done();}
});
test('kod işinde de Kimi eksik bulursa geri gönderir: Ergo düzeltir, Muse yeniden inceler, testler yeniden geçer, sonra biter',async()=>{
 const log=[];let finals=0;const repo={catalog:async()=>[{fullName:'FatihKoc81/F_TV',defaultBranch:'main',private:false,canWrite:true}],branches:async()=>['main'],resolveTarget:async()=>({kind:'matched',repo:'FatihKoc81/F_TV',sourceRef:{sourceBranch:'main',sourceSha:'a'.repeat(40)}}),list:async()=>['src/a.js'],read:async(r,br,f)=>f.map(path=>({path,content:'eski'})),resumeWrite:async()=>null,write:async w=>{log.push('write');return {repo:w.repo,branch:w.branch,sha:'b'.repeat(40)};},review:async()=>[{diff:'-eski +yeni'}],integrate:async()=>{log.push('ci');return {sha:'c'.repeat(40),testsPassed:true,checks:[{name:'test',status:'success'}],apks:[]};}};
 let note='';const t=await team({repo,reply:b=>{const r=role(b);if(r==='manager')return J({mode:'write_review',steps:[{id:'kod',role:'writer',prompt:'düğmeyi düzelt',dependsOn:[],files:['src/a.js']},{id:'inceleme',role:'review',prompt:'incele',dependsOn:['kod'],files:[]}]});if(r==='writer'){note=JSON.parse(b.messages[1].content).instruction;return J({patch:[{path:'src/a.js',old:'eski',new:'yeni'}],summary:'değişti'});}if(r==='review'){log.push('review');return J({approved:true,summary:'uygun'});}if(r!=='final')return 'hazır';log.push('kimi');return ++finals<2?J({done:false,redo:[{id:'kod',reason:'uzun basma eksik'}]}):J({done:true,answer:'Düğme ve uzun basma çalışıyor.'});}});
 try{const x=t.x;await x.req('/owner-test/permissions/control','POST',{id:'github_candidate_write',scope:'FatihKoc81/F_TV',action:'grant',revision:0,approved:true},x.token);
 const r=await x.say('F TV uygulamasında kumanda düğmesini düzelt kod yaz');await x.run();const d=await t.task(r.body.id);assert.equal(d.status,'completed',J(d));assert.equal(d.result,'Düğme ve uzun basma çalışıyor.');assert.deepEqual(log,['write','review','ci','kimi','write','review','ci','kimi']);assert.match(note,/uzun basma eksik/);assert.equal(d.rounds,1);const e=d.events.find(e=>e.type==='sent_back');assert.equal(e.by,'kimi');assert.equal(e.role,'writer');assert(d.spentUsd>0);
 }finally{t.done();}
});
test('Kimi’nin kredisi biterse iş durmaz: DeepSeek devralır, görünür; bakiye ekranı “kredi yok” der',async()=>{
 let ready=true;const t=await team({reply:b=>{if(b.model.startsWith('kimi')&&!ready)return Response.json({error:{type:'exceeded_current_quota_error'}},{status:429});const r=role(b);return r==='manager'?J({mode:'single',steps:[{id:'yaz',role:'analysis',prompt:'yaz',dependsOn:[]}]}):'Uzun ve düzgün bir cevap.';}});
 ready=false;
 try{const r=await t.x.say('Bana kısa bir tanıtım yazısı hazırla');await t.x.run();const d=await t.task(r.body.id);assert.equal(d.status,'completed',J(d));assert.equal(d.result,'Uzun ve düzgün bir cevap.');const e=d.events.find(e=>e.type==='takeover');assert.equal(e.from,'kimi');assert.equal(e.to,'deepseek_v41');assert.equal(e.reason,'provider_balance');
 const a=(await t.x.req('/owner-test/connections','GET',undefined,t.x.token)).body.accounts.find(a=>a.id==='kimi');assert.equal(a.state,'no_credit');}finally{t.done();}
});
test('aylık sınır dolunca iş ücretsiz modelle sürer; sınır hiç aşılmaz',async()=>{
 const calls=[],t=await team({budget:0.02,ai:gemma(calls,(m,b)=>/ekibinin manager/.test(b.messages[0].content)||b.messages[1].content.includes('"role":"manager"')?J({mode:'single',steps:[{id:'yaz',role:'analysis',prompt:'yaz',dependsOn:[]}]}):'Ücretsiz cevap.'),reply:()=>'x'});
 try{const r=await t.x.say('Bana kısa bir tanıtım yazısı hazırla');await t.x.run();const d=await t.task(r.body.id);assert.equal(d.status,'completed',J(d));assert.equal(d.events[0].type,'limit');assert.equal(t.models().filter(m=>m.startsWith('kimi')).length,0);assert(calls.length>=1);}finally{t.done();}
});
test('basit sohbet tek model çağırır; “sorma” kapalıyken ücretsiz kalır',async()=>{
 const calls=[],t=await team({ai:gemma(calls),ask:true});try{const r=await t.x.say('Türkiye’nin başkenti neresi?');assert.equal(r.body.provider,'cf_gemma');assert.equal(calls.length,1);assert.equal(t.seen.length,0);}finally{t.done();}
 // Allowed to spend: still the free model first; Kimi only when the free share is gone.
 const u=await team({reply:()=>'Ankara.'});try{const r=await u.x.say('Türkiye’nin başkenti neresi?');assert.equal(r.body.provider,'cf_gemma');assert.equal(u.models().length,0);}finally{u.done();}
 const w=await team({ai:null,reply:()=>'Ankara.'});try{const r=await w.x.say('Türkiye’nin başkenti neresi?');assert.equal(r.body.provider,'kimi');assert.equal(w.models().length,1);}finally{w.done();}
});
test('botlar: ücretsiz ikisi açık gelir ve gerçekten çalışır, para harcatabilecek olan kapalı gelir; sohbette sorulur',async()=>{
 const kv=new Map(),health=[{repo:'F_TV',run:'Android derleme',ok:false,at:'2026-12-26T14:00:00Z'},{repo:'APEX',run:'Build',ok:true,at:'2026-12-26T15:00:00Z'}],t=await team({repo:{catalog:async()=>[{fullName:'FatihKoc81/F_TV'}],health:async()=>health},reply:()=>'x'});
 try{const x=t.x,p='/owner-test/team';assert.equal((await x.req(p)).status,401);let v=(await x.req(p,'GET',undefined,x.token)).body;const by=id=>v.bots.find(b=>b.id===id);
 assert.equal(by('repo_health').on,true);assert.equal(by('credit_watch').on,true);assert.equal(by('task_finisher').on,false);assert.equal(v.lanes.manager,'kimi');assert.equal(v.lanes.writer,'amazon_ergo');assert.equal(v.lanes.review,'muse_ember');
 t.seen.length=0;for(let i=0;i<4;i++){x.clock.now+=60001;x.state.storage.fire();await x.w.alarm();}v=(await x.req(p,'GET',undefined,x.token)).body;
 assert.match(by('repo_health').last.text,/bozuk: F_TV/);assert.match(by('credit_watch').last.text,/Krediler yeterli\. Kimi 1\.50 USD/);assert.equal(t.models().length,0,'watching never calls a model');
 assert.match((await x.say('botlar ne yaptı?')).body.text,/Depo Nöbetçisi \(açık\): Son derlemesi bozuk: F_TV/);
 assert.equal((await x.req(p,'POST',{id:'repo_health',on:false},x.token)).status,409);v=(await x.req(p,'POST',{id:'repo_health',on:false,approved:true},x.token)).body;assert.equal(by('repo_health').on,false);v=(await x.req(p,'GET',undefined,x.token)).body;assert.equal(by('repo_health').on,false,'stays off');
 v=(await x.req(p,'POST',{id:'task_finisher',on:true,approved:true},x.token)).body;assert.equal(by('task_finisher').on,true);
 }finally{t.done();}
});

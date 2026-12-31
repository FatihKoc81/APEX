import test from 'node:test';import assert from 'node:assert/strict';import {createOwnerMultiEngine,createEncryptedMultiStore,classifyMessage,explicitModel} from './multi-engine.mjs';
const clone=x=>JSON.parse(JSON.stringify(x));function database(){let rows={},q=Promise.resolve();return {get:async p=>rows[p]??null,transaction:fn=>{const next=q.then(()=>fn({get:async p=>rows[p]??null,set:(p,v)=>{rows[p]=clone(v);}}));q=next.catch(()=>{});return next;},rows:()=>rows};}
function fixture(opts={}){const db=opts.db??database(),storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,4),ownerSub:'synthetic'}),calls=[];const adapter={repo:p=>p.includes('APEX')?'FatihKoc81/APEX':undefined,configured:()=>true,estimate:()=>opts.cost??0,call:async(p,c)=>{calls.push([p,c.role]);if(opts.failure&&opts.failure(p,c))throw {code:'provider_rate_limit',cost:0};if(c.role==='manager')return {text:'plan',data:{mode:'parallel',steps:[{id:'a',role:'research',prompt:'araştır',dependsOn:[]},{id:'b',role:'analysis',prompt:'analiz',dependsOn:[]},{id:'c',role:'security',prompt:'incele',dependsOn:['a','b']}]},cost:opts.cost??0};return {text:'done',cost:opts.cost??0};}};const engine=createOwnerMultiEngine({storage,adapter,now:opts.now});return {engine,db,storage,calls};}
const drain=async e=>{for(let i=0;i<20;i++){await e.tick();await e.waitIdle();if((await e.list()).tasks.every(t=>['completed','failed','waiting_approval'].includes(t.status)))return;}};
const order=(id)=>({text:'Araştır ve analiz yap',source:'text',requestId:id});
test('three ingress sources and clarification; override',()=>{assert.equal(classifyMessage('Selam').kind,'chat');assert.equal(classifyMessage('APEX kodunu düzelt').kind,'command');assert.equal(classifyMessage('Yap').kind,'clarify');assert.equal(explicitModel('Amazon ile yap'),'amazon_ergo');});
test('parallel DAG and Kimi fallback, persistent deduplicated multi-task',async()=>{const f=fixture({failure:(p,c)=>p==='kimi'&&c.role==='manager'});try{const a=await f.engine.ingress(order('request_a')),b=await f.engine.ingress({...order('request_b'),source:'microphone'});assert.notEqual(a.body.id,b.body.id);assert.equal((await f.engine.ingress(order('request_a'))).body.id,a.body.id);await drain(f.engine);const tasks=(await f.engine.list()).tasks;assert.ok(tasks.every(t=>t.status==='completed'),JSON.stringify(tasks));assert.ok(f.calls.some(([p,r])=>p==='openai'&&r==='manager'));assert.ok(f.calls.findIndex(([,r])=>r==='security')>f.calls.findIndex(([,r])=>r==='analysis'));assert.ok(!JSON.stringify(f.db.rows()).includes('Araştır'));const restored=fixture({db:f.db});assert.equal((await restored.engine.list()).tasks.length,2);restored.engine.close();}finally{f.engine.close();}});
test('paid task needs approval and actual budget; deny temporary persisted work',async()=>{const f=fixture({cost:5000});try{const r=await f.engine.ingress(order('request_paid'));await drain(f.engine);let t=await f.engine.detail(r.body.id);assert.equal(t.approval.action,'paid_task');assert.equal(f.calls.length,0);await f.engine.control(t.id,{action:'approve',approvalId:t.approval.id});await drain(f.engine);t=await f.engine.detail(t.id);assert.equal(t.approval.action,'budget');assert.equal(f.calls.length,0);const x=await f.engine.ingress({...order('request_private'),temporary:true});assert.equal(x.body.kind,'clarify');}finally{f.engine.close();}});

test('real Git adapter contract: writer branches, separate reviewer, test gate and no fabricated APK',async()=>{const db=database(),storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,7),ownerSub:'git-synthetic'});const calls=[],ops=[];const adapter={repo:()=> 'FatihKoc81/APEX',configured:()=>true,estimate:()=>0,call:async(p,c)=>{calls.push([p,c.role]);if(c.role==='manager')return {text:'plan',data:{mode:'write_review',steps:[{id:'code',role:'writer',prompt:'fix',dependsOn:[],files:['src/a.ts']},{id:'tests',role:'test_writer',prompt:'test',dependsOn:['code'],files:['test/a.test.ts']}]},cost:0};if(['writer','test_writer'].includes(c.role))return {text:'patch',data:{patch:[{path:c.files[0].path,old:'old',new:'new'}]},cost:0};if(c.role==='review')return {text:'review',data:{approved:true},cost:0};return {text:'done',cost:0};}};const repoAdapter={list:async()=>['src/a.ts','test/a.test.ts'],read:async(r,b,paths)=>paths.map(path=>({path,content:'old'})),write:async({repo,branch})=>{ops.push(['write',branch]);return {repo,branch,sha:'a'.repeat(40)};},review:async(r,p)=>{ops.push(['review',p[0].branch]);return [{files:[{path:'src/a.ts',patch:'-old +new'}]}];},integrate:async({proofs})=>{ops.push(['ci',proofs.length]);return {sha:'b'.repeat(40),testsPassed:true,apks:[]};}};const engine=createOwnerMultiEngine({storage,adapter,repoAdapter});try{const r=await engine.ingress({text:'APEX kodunu düzelt',source:'text',requestId:'git_case_1'});await drain(engine);const row=await engine.detail(r.body.id);assert.equal(row.status,'completed',JSON.stringify(row));assert.equal(ops.filter(x=>x[0]==='write').length,2);assert.notEqual(ops[0][1],ops.filter(x=>x[0]==='write')[1][1]);for(const w of row.steps.filter(x=>['writer','test_writer'].includes(x.role))){const reviewer=row.steps.find(x=>x.role==='review'&&x.dependsOn.includes(w.id));assert.notEqual(w.provider,reviewer.provider);}assert.ok(ops.some(x=>x[0]==='ci'));assert.deepEqual(row.apks,[]);}finally{engine.close();}});

test('narrow notification receipt is opaque, replay stable and revocable',async()=>{const db=database(),storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,9),ownerSub:'receipt-owner'}),adapter={repo:()=>undefined,configured:()=>true,estimate:()=>100};const engine=createOwnerMultiEngine({storage,adapter,receiptSecret:Buffer.alloc(32,5)});try{const a=await engine.ingress(order('receipt_one'),'sessionhash'),b=await engine.ingress(order('receipt_one'),'sessionhash');assert.equal(a.body.receipt,b.body.receipt);assert.equal(a.body.receipt.length,43);assert.deepEqual(await engine.notification(a.body.id,a.body.receipt),{status:'pending'});assert.equal(await engine.notification(a.body.id,'x'.repeat(43)),null);assert.ok(!JSON.stringify(db.rows()).includes(a.body.receipt));await engine.revokeNotifications('sessionhash');assert.equal(await engine.notification(a.body.id,a.body.receipt),null);}finally{engine.close();}});

const until=async(fn)=>{for(let i=0;i<100;i++){if(await fn())return;await new Promise(r=>setTimeout(r,5));}assert.fail("condition never reached");};
test('expired in-flight lease resumes after process restart; stale completion ignored',async()=>{
 let now=1000000,unblock;const pending=new Promise(r=>unblock=r),db=database(),storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,8),ownerSub:'restart-owner'});
 const common={repo:()=>undefined,configured:()=>true,estimate:()=>0};
 const old=createOwnerMultiEngine({storage,now:()=>now,adapter:{...common,call:async()=>pending}});
 const next=createOwnerMultiEngine({storage,now:()=>now,adapter:{...common,call:async(p,c)=>c.role==='manager'?{text:'new plan',data:{mode:'single',steps:[{id:'research',role:'research',prompt:'test',dependsOn:[]}]},cost:0}:{text:'new completed',cost:0}}});
 try{const a=await old.ingress(order('restart_one'));await until(async()=>((await old.detail(a.body.id)).steps??[]).some(x=>x.status==='running'));old.close();now+=181000;next.start();await until(async()=>{await next.tick();return (await next.detail(a.body.id)).status==='completed';});unblock({text:'stale old plan',data:{mode:'single',steps:[]},cost:0});await old.waitIdle();assert.equal((await next.detail(a.body.id)).result,'new completed');}finally{unblock({text:'stale',cost:0});old.close();next.close();}
});
test('same-file writer lock across simultaneous tasks, different branches and independent reviewers',async()=>{
 const db=database(),storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,10),ownerSub:'overlap-owner'});let writers=0,peak=0,started=0,release;const barrier=new Promise(r=>release=r);
 const adapter={repo:()=> 'FatihKoc81/APEX',configured:()=>true,estimate:()=>0,call:async(p,c)=>{if(c.role==='manager')return {text:'plan',data:{mode:'write_review',steps:[{id:'w',role:'writer',prompt:'fix',files:['src/a.ts'],dependsOn:[]}]},cost:0};if(c.role==='writer'){started++;writers++;peak=Math.max(peak,writers);await barrier;writers--;return {text:'patch',data:{patch:[{path:'src/a.ts',old:'old',new:'new'}]},cost:0};}if(c.role==='review')return {text:'ok',data:{approved:true},cost:0};return {text:'done',cost:0};}};
 const branches=[];const repoAdapter={list:async()=>['src/a.ts'],read:async()=>[{path:'src/a.ts',content:'old'}],write:async({repo,branch})=>{branches.push(branch);return {repo,branch,sha:'a'.repeat(40)};},review:async()=>[{files:[{patch:'-old +new'}]}],integrate:async()=>({sha:'b'.repeat(40),testsPassed:true,apks:[]})};
 const engine=createOwnerMultiEngine({storage,adapter,repoAdapter});
 try{const a=await engine.ingress({text:'APEX kodunu düzelt',source:'text',requestId:'overlap_a'}),b=await engine.ingress({text:'APEX kodunu düzelt',source:'text',requestId:'overlap_b'});await until(async()=>{await engine.tick();const rows=(await engine.list()).tasks;return started===1&&rows.every(t=>t.steps.some(s=>s.role==='writer'));});assert.equal(started,1);release();await until(async()=>{await engine.tick();return (await engine.list()).tasks.every(x=>x.status==='completed');});assert.equal(peak,1);assert.equal(new Set(branches).size,2);assert.notEqual(a.body.id,b.body.id);}finally{release();engine.close();}
});

test('competition: explicit model override and quota fallback, distinct writer branches, independent reviews, Kimi integrates winner only',async()=>{
 const db=database(),storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,12),ownerSub:'competition-owner'});
 const calls=[],writes=[],reviews=[],integrations=[];let active=0,peak=0,firstFailure=true;
 const adapter={repo:()=> 'FatihKoc81/APEX',configured:()=>true,estimate:()=>0,call:async(p,c)=>{
  calls.push({provider:p,role:c.role,instruction:c.instruction,mode:c.mode});
  if(c.role==='manager')return {text:'competition plan',data:{mode:'competition',steps:[{id:'alternative1',role:'writer',prompt:'solution one',files:['src/a.ts'],dependsOn:[]},{id:'alternative2',role:'writer',prompt:'solution two',files:['src/a.ts'],dependsOn:[]}]},cost:0};
  if(c.role==='writer'){if(c.instruction==='solution one'&&p==='deepseek_v41'&&firstFailure){firstFailure=false;throw {code:'provider_rate_limit',cost:0};}active++;peak=Math.max(peak,active);await new Promise(r=>setTimeout(r,10));active--;return {text:'patch',data:{patch:[{path:'src/a.ts',old:'old',new:p}]},cost:0};}
  if(c.role==='review')return {text:'reviewed independently',data:{approved:true},cost:0};
  if(c.role==='final'&&String(c.instruction).includes('Yarışan'))return {text:'winner selected',data:{winner:'alternative2'},cost:0};
  return {text:'final verified',cost:0};
 }};
 const repoAdapter={list:async()=>['src/a.ts'],read:async()=>[{path:'src/a.ts',content:'old'}],write:async({repo,branch,patch})=>{const proof={repo,branch,sha:patch[0].new==='deepseek_v41'?'d'.repeat(40):'a'.repeat(40)};writes.push(proof);return proof;},review:async(r,proofs)=>{reviews.push(...proofs);return [{files:[{patch:'-old +new'}]}];},integrate:async({proofs})=>{integrations.push(proofs);return {sha:'b'.repeat(40),testsPassed:true,apks:[]};}};
 const engine=createOwnerMultiEngine({storage,adapter,repoAdapter});
 try{const r=await engine.ingress({text:'APEX kodunu DeepSeek ile düzelt',source:'text',provider:'deepseek_v41',requestId:'competition_case'});await until(async()=>{await engine.tick();return ['completed','failed'].includes((await engine.detail(r.body.id)).status);});const task=await engine.detail(r.body.id);
 assert.equal(task.status,'completed',JSON.stringify(task));assert.equal(task.mode,'competition');assert.equal(calls.find(c=>c.role==='writer').provider,'deepseek_v41');assert.ok(calls.some(c=>c.role==='writer'&&c.instruction==='solution one'&&c.provider==='amazon_ergo'));assert.equal(writes.length,2);assert.equal(new Set(writes.map(x=>x.branch)).size,2);assert.equal(peak,1);const ws=task.steps.filter(x=>x.role==='writer');assert.equal(new Set(ws.map(w=>w.provider)).size,2);
 for(const w of ws){const reviewer=task.steps.find(x=>x.role==='review'&&x.dependsOn.includes(w.id));assert.ok(reviewer);assert.notEqual(reviewer.provider,w.provider);}assert.equal(reviews.length,2);assert.ok(calls.some(c=>c.role==='final'&&c.provider==='kimi'&&String(c.instruction).includes('Yarışan')));assert.equal(integrations.length,1);assert.equal(integrations[0].length,1);assert.ok(integrations[0][0].branch.endsWith('-alternative2'));}finally{engine.close();}
});

test('encrypted archive preserves history, cursor, replay, failed retry, APK and revoked receipt beyond 12 active rows',async()=>{
 let rows={},q=Promise.resolve();const db={get:async p=>rows[p]??null,transaction:fn=>{const next=q.then(async()=>{let wrote=false;const staged={};const result=await fn({get:async p=>{if(wrote)throw Error('read_after_write');return rows[p]??null;},set:(p,v)=>{wrote=true;staged[p]=clone(v);}});Object.assign(rows,staged);return result;});q=next.catch(()=>{});return next;}};
 const storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,14),ownerSub:'archive-owner'}),other=createEncryptedMultiStore({db,key:Buffer.alloc(32,14),ownerSub:'different-owner'});
 const ids=Array.from({length:12},(_,i)=>'multi_'+String(i).padStart(2,'0')+'a'.repeat(30));
 await storage.tx(s=>{for(const [i,id] of ids.entries()){s.tasks.push({id,prompt:'Kayıt '+i,status:i===1?'failed':'completed',priority:5,budget:0,spent:0,reserved:0,created:i,updated:i,apks:i===0?[{artifactId:7,name:'fixture.apk',sha256:'a'.repeat(64),verified:true,repo:'FatihKoc81/APEX'}]:[]});s.requests['archive_req_'+String(i).padStart(2,'0')]=id;}return null;});
 const downloads=[];const adapter={repo:()=>undefined,configured:()=>true,estimate:()=>0,call:async(p,c)=>c.role==='manager'?{text:'plan',data:{mode:'single',steps:[{id:'r',role:'research',prompt:'research',dependsOn:[]}]},cost:0}:{text:'done',cost:0}};
 const engine=createOwnerMultiEngine({storage,adapter,receiptSecret:Buffer.alloc(32,15),repoAdapter:{downloadVerifiedApk:async a=>{downloads.push(a);return {name:a.name};}}});
 try{
 const before=await engine.ingress({...order('archive_req_00')},'archive_session');assert.equal(before.body.id,ids[0]);const receipt=before.body.receipt;
 for(let i=0;i<11;i++){const r=await engine.ingress(order('new_archive_'+i));assert.equal(r.status,202,JSON.stringify(r));await until(async()=>{await engine.tick();return (await engine.detail(r.body.id)).status==='completed';});}
 const recent=await engine.list();assert.equal(recent.tasks.length,12);assert.ok(recent.nextCursor);const first=await engine.list(recent.nextCursor);assert.equal(first.tasks.length,8);assert.ok(first.nextCursor);const second=await engine.list(first.nextCursor);assert.equal(second.tasks.length,3);assert.equal(second.nextCursor,null);assert.equal(new Set([...recent.tasks,...first.tasks,...second.tasks].map(t=>t.id)).size,23);
 assert.equal((await engine.detail(ids[0])).status,'completed');assert.equal((await engine.apk(ids[0],0)).name,'fixture.apk');assert.equal(downloads[0].artifactId,7);
 assert.equal((await engine.notification(ids[0],receipt)).status,'completed');assert.equal((await engine.ingress(order('archive_req_00'),'archive_session')).body.receipt,receipt);
 await engine.revokeNotifications('archive_session');assert.equal(await engine.notification(ids[0],receipt),null);
 assert.equal(await other.getTask(ids[0]),null);assert.equal((await other.read()).tasks.length,0);assert.ok(!JSON.stringify(rows).includes('Kayıt 0'));assert.ok(!JSON.stringify(rows).includes(receipt));
 const retried=await engine.control(ids[1],{action:'retry'},'retry_session');assert.ok(retried?.receipt);await until(async()=>{await engine.tick();return (await engine.detail(ids[1])).status==='completed';});assert.equal((await engine.notification(ids[1],retried.receipt)).status,'completed');
 const after=await engine.list();let curs=after.nextCursor,all=after.tasks;while(curs){const page=await engine.list(curs);all=all.concat(page.tasks);curs=page.nextCursor;}assert.equal(all.length,23);assert.equal(new Set(all.map(x=>x.id)).size,23);
 // Re-archived task retains its existing linked archive slot, not a duplicate or cycle.
 for(let i=11;i<13;i++){const r=await engine.ingress(order('new_archive_'+i));assert.equal(r.status,202);await until(async()=>{await engine.tick();return (await engine.detail(r.body.id)).status==='completed';});}
 assert.equal((await engine.detail(ids[1])).status,'completed');
 }finally{engine.close();}
});

test('device receipt guard denies revoked/expired family even when separate revocation storage is unavailable',async()=>{
 const db=database(),storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,10),ownerSub:'receipt-device-fixture'}),adapter={repo:()=>undefined,configured:()=>true,estimate:()=>100};
 let alive=true;const family='devf_'+'a'.repeat(64);const engine=createOwnerMultiEngine({storage,adapter,receiptSecret:Buffer.alloc(32,6),receiptAllowed:async id=>!id.startsWith('devf_')||alive});
 try{
  const d=await engine.ingress(order('device_receipt'),family),l=await engine.ingress(order('legacy_receipt'),'b'.repeat(64));
  assert.deepEqual(await engine.notification(d.body.id,d.body.receipt),{status:'pending'});
  alive=false; // Family revocation committed, simulate independent receipt revocation transaction not committing.
  assert.equal(await storage.revoked(family,Date.now()),false);
  assert.equal(await engine.notification(d.body.id,d.body.receipt),null);
  assert.deepEqual(await engine.notification(l.body.id,l.body.receipt),{status:'pending'});
 }finally{engine.close();}
});

test('Turkish colloquial greetings route to conversation without swallowing attached commands',()=>{
 const chat=["Naber","NABER?","n'aber","n’aber?","ne haber","Naber nasılsın","Selam","Nasılsın?","Nasilsin","Ne yapıyorsun","Napıyorsun","İyiyim","Yorgunum","Süper","Görüşürüz","Merhaba APEX","Naber bugün hava nasıl?","Ne durumda APEX?","Nasıl APK derlenir?"];
 for(const prompt of chat)assert.equal(classifyMessage(prompt).kind,'chat',prompt);
 for(const prompt of ["Naber, APEX kodunu düzelt","Selam APK oluştur","Merhaba APEX'i güncelleyebilir misin?","Naber, GitHub deposunu düzeltir misin?","Selam, mesaj gönder","APEX V2'yi yükle"])assert.equal(classifyMessage(prompt).kind,'command',prompt);
 for(const prompt of ["Yap","Düzelt","APEX","Bu",""])assert.equal(classifyMessage(prompt).kind,'clarify',prompt);
 assert.equal(classifyMessage('Devam et',[{role:'user',content:'APEX kodunu düzelt'}]).kind,'command');
 assert.equal(classifyMessage('Tamam',[{role:'user',content:'Bugün nasılsın?'}]).kind,'chat');
 assert.equal(classifyMessage('Devam et',[{role:'user',content:'APEX kodunu düzelt'},{role:'user',content:'Selam'}]).kind,'clarify');
});
test('shared real ingress handles Naber text, mic and native realtime without task or paid calls',async()=>{
 const f=fixture();try{
 const salutation=await f.engine.ingress({text:'selamünaleyküm',source:'text',provider:'auto',requestId:'greeting_first'});
 assert.deepEqual(salutation,{status:200,body:{kind:'chat',provider:'apex_local',text:'Aleyküm selam.'}});
 const history=[{role:'user',content:'selamünaleyküm'},{role:'assistant',content:salutation.body.text}];
 for(const [i,source] of ['text','microphone','realtime'].entries()){const r=await f.engine.ingress({source,text:i===0?'Naber':i===1?"n’aber":'Selam',provider:'auto',requestId:'greeting_'+i,history,...(source==='realtime'?{classifyOnly:true}:{})});assert.equal(r.status,200,JSON.stringify(r));assert.equal(r.body.kind,'chat');assert.equal(r.body.provider,source==='realtime'?'openai':'apex_local');if(source!=='realtime')assert.equal(r.body.text,'İyiyim, sen nasılsın?');else assert.equal(r.body.text,'');}
 const follow=await f.engine.ingress({text:'İyiyim, sen?',source:'text',provider:'auto',requestId:'greeting_follow',history:[...history,{role:'user',content:'Naber'},{role:'assistant',content:'İyiyim, sen nasılsın?'}]});assert.equal(follow.body.text,'Ben de iyiyim, teşekkür ederim.');
 assert.deepEqual(f.calls,[]);assert.equal((await f.engine.list()).tasks.length,0);assert.equal((await f.engine.settings()).dailySpentUsd,0);
 const explicit=await f.engine.ingress({text:'Naber',source:'text',provider:'muse_ember',requestId:'greeting_explicit_real'});assert.equal(explicit.body.provider,'muse_ember');assert.deepEqual(f.calls,[['muse_ember','chat']]);
 const command=await f.engine.ingress({text:'Naber, APEX kodunu düzelt',source:'text',provider:'auto',requestId:'greet_cmd_01'});assert.equal(command.body.kind,'command');assert.equal(command.status,202);
 const clarification=await f.engine.ingress({text:'Yap',source:'microphone',requestId:'greet_clarify'});assert.equal(clarification.body.kind,'clarify');
 }finally{f.engine.close();}
});
test('auto chat uses only verified free fallback on missing consent, quota failure or budget; explicit model remains selected',async()=>{
 const db=database(),storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,21),ownerSub:'greeting-fallback'}),calls=[];
 let failOpenAI=false,available=true;
 const adapter={repo:()=>undefined,configured:p=>p==='openai'?available:p==='muse_ember',estimate:p=>p==='openai'?5000:p==='muse_ember'?0:null,call:async(p,c)=>{calls.push(p);if(p==='openai'&&failOpenAI)throw {code:'provider_rate_limit',cost:3000};return {text:p==='openai'?'GPT':'Muse',cost:p==='openai'?3000:0};}};
 const engine=createOwnerMultiEngine({storage,adapter,monthlyBudgetUsd:1});const chat=(requestId,extra={})=>engine.ingress({text:'Fotosentez nedir?',source:'text',provider:'auto',requestId,...extra});
 try{
 const unapproved=await chat('greeting_free_1');assert.equal(unapproved.body.provider,'muse_ember');assert.equal(unapproved.body.fallback,true);assert.deepEqual(calls,['muse_ember']);
 const explicit=await chat('greeting_explicit',{provider:'openai'});assert.equal(explicit.body.kind,'approval');assert.equal(calls.length,1);
 const budget=await chat('greeting_budget',{approvePaid:true});assert.equal(budget.body.provider,'muse_ember');assert.equal(calls.length,2);
 await engine.settings({taskBudgetUsd:1,dailyBudgetUsd:1});const paid=await chat('greeting_paid',{approvePaid:true});assert.equal(paid.body.provider,'openai');assert.equal((await engine.settings()).dailySpentUsd,.003);
 failOpenAI=true;const failed=await chat('greeting_failed',{approvePaid:true});assert.equal(failed.body.provider,'muse_ember');assert.equal(failed.body.fallback,true);assert.equal((await engine.settings()).dailySpentUsd,.006);
 const explicitFail=await chat('greeting_explicit_fail',{provider:'openai',approvePaid:true});assert.equal(explicitFail.status,429);assert.equal(explicitFail.body.error,'provider_rate_limit');assert.equal((await engine.settings()).dailySpentUsd,.009);
 available=false;const missing=await chat('greeting_missing');assert.equal(missing.body.provider,'muse_ember');assert.equal(missing.body.fallback,true);
 assert.equal((await engine.list()).tasks.length,0);assert.deepEqual(calls,['muse_ember','muse_ember','openai','openai','muse_ember','openai','muse_ember']);
 }finally{engine.close();}
});

test('freeOnly voice never spends even with paid consent or misconfigured provider quote',async()=>{
 const db=database(),storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,22),ownerSub:'strict-free-fixture'}),calls=[];
 const adapter={repo:()=>undefined,configured:()=>true,estimate:()=>1000,call:async p=>{calls.push(p);return {text:'unexpected',cost:1000}}};
 const engine=createOwnerMultiEngine({storage,adapter});try{await engine.settings({taskBudgetUsd:1,dailyBudgetUsd:1});const r=await engine.ingress({text:'Fotosentez nedir?',source:'realtime',provider:'auto',freeOnly:true,approvePaid:true,requestId:'free_voice_guard'});assert.equal(r.status,409);assert.equal(r.body.error,'free_provider_unavailable');assert.deepEqual(calls,[]);assert.equal((await engine.settings()).dailySpentUsd,0);}finally{engine.close();}
});
test('questions using verbs with a second meaning are answered, real orders stay orders',()=>{
 for(const q of ['mavi ve kırmızı birleşirse hangi renk ortaya çıkar','Hangi renk ortaya çıkar?','bu işin sonunda ne çıkar','yaz ne zaman başlar','dolar kur kaç lira','insan neden aç kalır'])assert.equal(classifyMessage(q).kind,'chat',q);
 for(const c of ['şu listeden adresleri çıkar','APEX uygulamasından hangi buton fazlaysa çıkar','bunun nasıl yapılacağını yaz','listede kaç dosya varsa bul','orada ne varsa sil'])assert.equal(classifyMessage(c).kind,'command',c);
});


test('monthly owner model cap spans days and blocks concurrent reservations, then resets; free remains usable',async()=>{
 let now=Date.parse('2026-12-25T10:00:00Z'),calls=0;const db=database(),storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,21),ownerSub:'monthly-cap-test'});
 const adapter={repo:()=>undefined,configured:p=>['openai','muse_ember'].includes(p),estimate:p=>p==='openai'?6000:0,call:async p=>{calls++;return {text:'verified model reply',cost:p==='openai'?6000:0}}};
 const create=()=>createOwnerMultiEngine({storage,adapter,now:()=>now,monthlyBudgetUsd:.01});let engine=create();
 const request=(id,provider='openai')=>engine.ingress({text:'Fotosentez nedir?',source:'text',provider,approvePaid:true,requestId:id});
 try{await engine.settings({taskBudgetUsd:1,dailyBudgetUsd:1});const results=await Promise.all([request('month_concurrency_a'),request('month_concurrency_b')]);assert.equal(results.filter(x=>x.body.kind==='chat').length,1);assert.equal(calls,1);assert.equal((await engine.settings()).monthlySpentUsd,.006);
 now+=86400000;engine.close();engine=create();assert.equal((await request('month_other_day')).body.kind,'approval');assert.equal(calls,1);assert.equal((await request('month_free','muse_ember')).body.kind,'chat');assert.equal(calls,2);
 await engine.settings({taskBudgetUsd:10,dailyBudgetUsd:10,monthlyBudgetUsd:10});assert.equal((await engine.settings()).monthlyBudgetUsd,.01);assert.equal((await request('month_override')).body.kind,'approval');
 now=Date.parse('2027-01-01T10:00:00Z');assert.equal((await request('month_next')).body.kind,'chat');assert.equal((await engine.settings()).monthlySpentUsd,.006);
 }finally{engine.close();}
});
test('legacy partial month ledger fails closed; invalid or absent ceiling denies paid calls',async()=>{
 let now=Date.parse('2026-12-25T10:00:00Z'),calls=0;const storage=createEncryptedMultiStore({db:database(),key:Buffer.alloc(32,22),ownerSub:'monthly-legacy-test'});
 await storage.tx(s=>{s.daily={'2026-12-24':{spent:10,reserved:0}};return null});const adapter={repo:()=>undefined,configured:p=>p==='openai',estimate:()=>100,call:async()=>{calls++;return {text:'paid',cost:100}}};
 let engine=createOwnerMultiEngine({storage,adapter,now:()=>now,monthlyBudgetUsd:10});const req=id=>engine.ingress({text:'Fotosentez nedir?',source:'text',provider:'openai',approvePaid:true,requestId:id});
 try{await engine.settings({taskBudgetUsd:1,dailyBudgetUsd:1});assert.equal((await engine.settings()).monthlyLedgerComplete,false);assert.equal((await req('month_legacy_first')).body.kind,'approval');now=Date.parse('2027-01-01T10:00:00Z');assert.equal((await req('month_legacy_next')).body.kind,'chat');engine.close();engine=createOwnerMultiEngine({storage,adapter,now:()=>now,monthlyBudgetUsd:101});assert.equal((await engine.settings()).monthlyBudgetUsd,0);assert.equal((await req('month_invalid_cap')).body.kind,'approval');assert.equal(calls,1);}finally{engine.close();}
});

test('old Antigravity failure explains real scope; retry only verified same-provider read-only task',async()=>{
 const db=database(),storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,8),ownerSub:'antigravity-retry-fixture'});let enabled=false,calls=[];const oldId='multi_'+'A'.repeat(32),safeId='multi_'+'B'.repeat(32),now=Date.now();
 const common={status:'failed',priority:5,budget:0,spent:0,reserved:0,created:now,updated:now,apks:[],override:'antigravity',steps:[{id:'antigravity',role:'research',override:'antigravity',status:'failed',attempts:1,prompt:'Araştır',dependsOn:[],files:[]}],error:'provider_model_unavailable'};
 await storage.tx(s=>{s.tasks.push({...common,id:oldId,prompt:'Antigravity ile oyun yaptır'},{...common,id:safeId,prompt:'Antigravity ile araştır',antigravityOnly:true});return null});
 const adapter={repo:()=>undefined,configured:p=>p==='antigravity'?enabled:true,estimate:()=>0,call:async(p,c)=>{calls.push(p);return {text:'synthetic verified result',cost:0}}};
 const engine=createOwnerMultiEngine({storage,adapter,autoSchedule:false,modelRegistry:()=>enabled?[{id:'antigravity',roles:['research','analysis']}]:[]});
 assert.match((await engine.detail(oldId)).error,/kapsamı doğrulanamadı/);assert.match((await engine.detail(safeId)).error,/Antigravity bağlantısı/);
 assert.equal((await engine.control(safeId,{action:'retry'})).status,'failed');assert.equal(calls.length,0);
 enabled=true;assert.equal((await engine.control(oldId,{action:'retry'})).status,'failed');assert.equal(calls.length,0);assert.equal((await engine.control(safeId,{action:'retry'})).status,'queued');await drain(engine);assert.equal((await engine.detail(safeId)).status,'completed');assert.deepEqual(calls,['antigravity']);engine.close();
});

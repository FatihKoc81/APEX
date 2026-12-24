import test from 'node:test';import assert from 'node:assert/strict';import {createOwnerMultiAdapter} from './multi-adapter.mjs';import {createEncryptedMultiStore,createOwnerMultiEngine} from './multi-engine.mjs';
const muse='meta/muse-ember-1.1:free',router='openrouter/free',actual='fixture/free-model:free',phrase='selam ne haber duyuyor musun';
const providerConfigs=()=>[{id:'openai',model:'gpt-4.1-mini',baseUrl:'https://api.openai.com/v1',configured:true,kind:'openai',key:'synthetic-openai-key'},{id:'muse_ember',model:muse,baseUrl:'https://openrouter.ai/api/v1',configured:true,kind:'openai',key:'synthetic-router-key'}];
const row=(id,pricing={prompt:'0',completion:'0',request:'0',image:'0'})=>({id,pricing});
const success=(model,text='Merhaba, seni duyuyorum.')=>({model,choices:[{message:{content:text}}],usage:{cost:0}});
function fixture({freeGeminiKey,catalog=[row(muse),row(router),row(actual)],answer=model=>model===muse?{status:404}:{status:200,data:success(actual)}}={}){
 const calls=[],logs=[];const adapter=createOwnerMultiAdapter({providerConfigs,...(freeGeminiKey?{freeGeminiKey}:{}),diagnostic:v=>logs.push(v),fetchImpl:async(url,init)=>{
  if(init.method==='GET'){calls.push({kind:'catalog',url,auth:!!init.headers.Authorization});return new Response(JSON.stringify({data:catalog}),{status:200,headers:{'content-type':'application/json'}});}
  const body=JSON.parse(init.body);calls.push({kind:'chat',url,model:body.model,provider:body.provider,tools:body.tools,plugins:body.plugins,models:body.models,messages:body.messages});const result=answer(body.model,body);return new Response(JSON.stringify(result.data??{error:{code:result.status}}),{status:result.status,headers:{'content-type':'application/json'}});
 }});let rows={},q=Promise.resolve();const db={get:async p=>rows[p]??null,transaction:fn=>{const next=q.then(()=>fn({get:async p=>rows[p]??null,set:(p,v)=>{rows[p]=JSON.parse(JSON.stringify(v));}}));q=next.catch(()=>{});return next;}};
 const storage=createEncryptedMultiStore({db,key:Buffer.alloc(32,25),ownerSub:'owner-chat-fixture'}),engine=createOwnerMultiEngine({storage,adapter});return {engine,calls,logs};
}
const ingress=(f,requestId,options={})=>f.engine.ingress({text:phrase,source:'text',provider:'auto',requestId,...options});
test('exact reported Turkish chat falls back to verified free router when Muse fails; no paid provider or tools',async()=>{const f=fixture();try{
 const r=await ingress(f,'reported_01');assert.equal(r.status,200,JSON.stringify(r));assert.equal(r.body.kind,'chat');assert.equal(r.body.provider,'openrouter_free');assert.equal(r.body.model,actual);assert.equal(r.body.fallback,true);assert.equal(r.body.text,'Merhaba, seni duyuyorum.');
 assert.deepEqual(f.calls.map(x=>x.kind==='catalog'?'catalog':x.model),['catalog',muse,router]);assert.equal(f.calls[0].auth,false);
 for(const c of f.calls.filter(x=>x.kind==='chat')){assert.equal(c.url,'https://openrouter.ai/api/v1/chat/completions');assert.deepEqual(c.provider.max_price,{prompt:0,completion:0,request:0,image:0});assert.equal(c.models,undefined);assert.equal(c.tools,undefined);assert.equal(c.plugins,undefined);}
 assert.deepEqual(f.logs,[{provider:'muse_ember',route:'configured',code:'provider_model_unavailable',status:404}]);assert.ok(!JSON.stringify(f.logs).includes(phrase));assert.equal((await f.engine.settings()).dailySpentUsd,0);assert.equal((await f.engine.list()).tasks.length,0);
 }finally{f.engine.close();}});
test('both free routes fail with actionable status and bounded attempts, not generic error',async()=>{const f=fixture({answer:()=>({status:429})});try{const r=await ingress(f,'reported_02');assert.equal(r.status,429);assert.equal(r.body.error,'provider_rate_limit');assert.equal(f.calls.filter(c=>c.kind==='chat').length,2);assert.equal((await f.engine.settings()).dailySpentUsd,0);}finally{f.engine.close();}});
test('unknown or nonzero server catalog prices fail closed before any inference',async()=>{const f=fixture({catalog:[row(muse,{prompt:'0.1',completion:'0'}),row(actual)]});try{const r=await ingress(f,'reported_03');assert.equal(r.status,409);assert.equal(r.body.error,'provider_price_unknown');assert.equal(f.calls.filter(c=>c.kind==='chat').length,0);assert.equal((await f.engine.settings()).dailySpentUsd,0);}finally{f.engine.close();}});
test('explicit Muse choice does not silently substitute; native freeOnly never invokes paid routes',async()=>{const f=fixture();try{const explicit=await ingress(f,'reported_04',{provider:'muse_ember'});assert.equal(explicit.status,503);assert.equal(explicit.body.error,'provider_model_unavailable');assert.deepEqual(f.calls.filter(x=>x.kind==='chat').map(x=>x.model),[muse]);const voice=await ingress(f,'reported_05',{source:'realtime',freeOnly:true,approvePaid:true});assert.equal(voice.body.provider,'openrouter_free');assert.ok(f.calls.filter(x=>x.kind==='chat').every(x=>x.model===muse||x.model===router));}finally{f.engine.close();}});
test('contradictory positive charge is not accepted or retried, is conservatively recorded',async()=>{const f=fixture({answer:()=>({status:200,data:{...success(muse),usage:{cost:.002}}})});try{const r=await ingress(f,'reported_06');assert.equal(r.status,502);assert.equal(r.body.error,'provider_price_mismatch');assert.equal(f.calls.filter(x=>x.kind==='chat').length,1);assert.equal((await f.engine.settings()).dailySpentUsd,.002);}finally{f.engine.close();}});
test('returned model with unknown catalog price rejected even for free router, no task',async()=>{const f=fixture({answer:model=>model===muse?{status:404}:{status:200,data:success('unknown/model')}});try{const r=await ingress(f,'reported_07');assert.equal(r.status,502);assert.equal(r.body.error,'provider_model_mismatch');assert.equal((await f.engine.list()).tasks.length,0);}finally{f.engine.close();}});

test('explicit model must match its exact zero-price catalog identity; freeOnly cannot override an explicit provider',async()=>{const f=fixture({answer:()=>({status:200,data:success(actual)})});try{
 const explicit=await ingress(f,'explicit_identity_01',{provider:'muse_ember'});assert.equal(explicit.status,502);assert.equal(explicit.body.error,'provider_model_mismatch');assert.equal(f.calls.filter(x=>x.kind==='chat').length,1);
 const explicitFree=await ingress(f,'explicit_identity_02',{provider:'muse_ember',freeOnly:true});assert.equal(explicitFree.body.error,'provider_model_mismatch');assert.equal(f.calls.filter(x=>x.kind==='chat').length,2);
 const forbiddenPaid=await ingress(f,'explicit_identity_03',{provider:'openai',freeOnly:true,approvePaid:true});assert.equal(forbiddenPaid.status,409);assert.equal(forbiddenPaid.body.error,'free_provider_unavailable');assert.ok(f.calls.filter(x=>x.kind==='chat').every(x=>x.model===muse));
 }finally{f.engine.close();}});
test('configured Muse may return only canonical alias paired to its own verified catalog entry',async()=>{const canonical='meta/muse-ember-1.1-20261208:free';const f=fixture({catalog:[{...row(muse),canonical_slug:canonical},row(router),row(actual)],answer:()=>({status:200,data:success(canonical)})});try{const r=await ingress(f,'explicit_alias_01',{provider:'muse_ember'});assert.equal(r.status,200);assert.equal(r.body.provider,'muse_ember');assert.equal(r.body.model,canonical);assert.equal(f.calls.filter(x=>x.kind==='chat').length,1);}finally{f.engine.close();}});


test('real free HTTP chat request sends system and actual conversation roles, never the old JSON task envelope',async()=>{
 const f=fixture({answer:model=>({status:200,data:success(model,'Ankara, Türkiye’nin başkentidir.')})});try{
  const history=[{role:'user',content:'Selamünaleyküm'},{role:'assistant',content:'Aleyküm selam.'},{role:'user',content:'Naber'},{role:'assistant',content:'İyiyim, sen nasılsın?'}];
  const r=await ingress(f,'actual_chat_roles',{text:'Türkiye’nin başkenti neresi?',history});
  assert.equal(r.body.text,'Ankara, Türkiye’nin başkentidir.');assert.equal(r.body.provider,'muse_ember');
  const call=f.calls.find(x=>x.kind==='chat');assert.ok(call);assert.equal(call.messages[0].role,'system');
  assert.match(call.messages[0].content,/doğal, akıcı, doğru Türkçe/u);assert.match(call.messages[0].content,/Naber\?" bir isim değil/u);
  assert.doesNotMatch(call.messages[0].content,/Sen APEX ekibinin chat ajanısın/u);
  assert.deepEqual(call.messages.slice(1),[...history,{role:'user',content:'Türkiye’nin başkenti neresi?'}]);assert.equal(call.tools,undefined);
  assert.equal((await f.engine.settings()).dailySpentUsd,0);
 }finally{f.engine.close();}
});
const broken='Selam Naber! Ben APEX ekibi için burada. Ne sorakınız ya da işi yapmanızı bekliyorum.';
test('observed malformed Turkish answer is rejected before display; one verified-free fallback only',async()=>{
 const f=fixture({answer:model=>({status:200,data:model===muse?success(muse,broken):success(actual,'İyiyim, teşekkür ederim. Seni duyuyorum.')})});try{
  const r=await ingress(f,'turkish_quality_free');assert.equal(r.status,200);assert.equal(r.body.text,'İyiyim, teşekkür ederim. Seni duyuyorum.');assert.equal(r.body.provider,'openrouter_free');
  assert.deepEqual(f.calls.filter(x=>x.kind==='chat').map(x=>x.model),[muse,router]);
  assert.deepEqual(f.logs,[{provider:'muse_ember',route:'configured',code:'provider_response_quality',status:200}]);assert.ok(!JSON.stringify(f.logs).includes('sorakınız'));
  for(const c of f.calls.filter(x=>x.kind==='chat'))assert.deepEqual(c.provider.max_price,{prompt:0,completion:0,request:0,image:0});
  assert.equal((await f.engine.settings()).dailySpentUsd,0);
 }finally{f.engine.close();}
});
test('repeated malformed reply never leaks to UI, explicit model does not substitute, no additional paid call',async()=>{
 const f=fixture({answer:model=>({status:200,data:success(model===router?actual:muse,broken)})});try{
  const automatic=await ingress(f,'quality_both_bad');assert.deepEqual(automatic,{status:200,body:{kind:'chat',provider:'apex_local',text:'Yanıtı düzgün oluşturamadım. Tekrar dener misin?'}});
  assert.deepEqual(f.calls.filter(x=>x.kind==='chat').map(x=>x.model),[muse,router]);
  const explicit=await ingress(f,'quality_explicit_bad',{text:'Naber',provider:'muse_ember'});assert.equal(explicit.body.text,automatic.body.text);assert.deepEqual(f.calls.filter(x=>x.kind==='chat').map(x=>x.model),[muse,router,muse]);
  assert.equal((await f.engine.settings()).dailySpentUsd,0);
 }finally{f.engine.close();}
});
test('correct discussion of a quoted misspelling is not hidden; secret checks keep rejecting credential-like input',async()=>{
 const good='“Sorakınız” yazımı hatalıdır. Doğru kullanım “soracaksınız” olabilir.';
 const f=fixture({answer:model=>({status:200,data:success(model,good)})});try{
  const r=await ingress(f,'quoted_spelling',{text:'“Sorakınız” mı, doğru yazılışı nedir?'});assert.equal(r.body.text,good);
  const before=f.calls.filter(x=>x.kind==='chat').length;
  const denied=await ingress(f,'blocked_credentials',{text:'Bu anahtarın anlamı nedir? sk-'+ 'x'.repeat(24)});assert.equal(denied.status,400);assert.equal(denied.body.error,'input_too_large_or_secret');
  assert.equal(f.calls.filter(x=>x.kind==='chat').length,before);
 }finally{f.engine.close();}
});
const geminiKey='G'.repeat(35)+'v-pA',geminiUrl='https://generativelanguage.googleapis.com/v1beta/openai/chat/completions';
const question='mavi ve kırmızı birleşirse hangi renk ortaya çıkar';
test('Muse gone from the free catalog: verified free Gemini answers the exact reported question, no paid call and no task',async()=>{
 const f=fixture({freeGeminiKey:()=>geminiKey,catalog:[row(router),row(actual)],answer:()=>({status:200,data:success('gemini-3.8-flash','Mor renk ortaya çıkar.')})});try{
  const r=await ingress(f,'gemini_free_01',{text:question});assert.equal(r.status,200,JSON.stringify(r));assert.equal(r.body.kind,'chat');assert.equal(r.body.text,'Mor renk ortaya çıkar.');assert.equal(r.body.provider,'gemini_free');assert.equal(r.body.fallback,true);
  const chats=f.calls.filter(x=>x.kind==='chat');assert.deepEqual(chats.map(x=>[x.url,x.model]),[[geminiUrl,'gemini-3.8-flash']]);assert.equal(chats[0].tools,undefined);assert.equal(chats[0].messages[0].role,'system');
  assert.equal((await f.engine.settings()).dailySpentUsd,0);assert.equal((await f.engine.list()).tasks.length,0);assert.ok(!JSON.stringify(f.logs).includes(geminiKey));
 }finally{f.engine.close();}
});
test('busy Gemini tries the lighter free model, then the free router; each step bounded to one call',async()=>{
 const f=fixture({freeGeminiKey:()=>geminiKey,answer:model=>model===router?{status:200,data:success(actual)}:{status:model===muse?404:503}});try{
  const r=await ingress(f,'gemini_free_02');assert.equal(r.status,200);assert.equal(r.body.provider,'openrouter_free');
  assert.deepEqual(f.calls.filter(x=>x.kind==='chat').map(x=>x.model),[muse,'gemini-3.8-flash','gemini-3.5-flash-lite',router]);
 }finally{f.engine.close();}
});
test('Gemini never replaces an explicitly chosen model and is skipped without a verified free key',async()=>{
 const f=fixture({freeGeminiKey:()=>geminiKey});try{assert.equal((await ingress(f,'gemini_free_03',{provider:'muse_ember'})).status,503);assert.ok(f.calls.every(x=>!x.url.includes('googleapis')));}finally{f.engine.close();}
 const g=fixture({freeGeminiKey:()=>''});try{assert.equal((await ingress(g,'gemini_free_04')).body.provider,'openrouter_free');assert.ok(g.calls.every(x=>!x.url.includes('googleapis')));}finally{g.engine.close();}
});
test('time running out while a slow free answer is read is a connection problem, not a malformed answer',async()=>{
 const logs=[],adapter=createOwnerMultiAdapter({providerConfigs,diagnostic:v=>logs.push(v),fetchImpl:async(url,init)=>init.method==='GET'?Response.json({data:[row(router)]}):{ok:true,status:200,json:async()=>{throw new DOMException('late','TimeoutError');}}});
 await assert.rejects(adapter.call('muse_ember',{role:'chat',prompt:'Selam',history:[]},100,{automatic:true}),{code:'provider_network'});
 assert.deepEqual(logs.map(x=>x.code),['provider_price_unknown','provider_network']);
});

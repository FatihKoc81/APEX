import test from 'node:test';import assert from 'node:assert/strict';import {createResidentAdapter,OwnerProviderError} from './resident-adapter.mjs';
const cfg=[{id:'muse_ember',configured:true,key:'fixture-only',kind:'openai',baseUrl:'https://openrouter.ai/api/v1',model:'meta/muse-ember-1.1:free'},{id:'deepseek_v41',configured:true,key:'fixture-deep',kind:'openai',baseUrl:'https://api.deepseek.com/v1',model:'deepseek-flash'}];
const reply=t=>Response.json({model:'fixture-free',choices:[{message:{content:t}}]});
test('auto free fallback uses same configured key, no paid model, bounded one attempt',async()=>{const seen=[];const diagnostics=[];const a=createResidentAdapter({providerConfigs:()=>cfg,diagnostic:x=>diagnostics.push(x),modelFetch:async(url,opt)=>{seen.push({url,model:JSON.parse(opt.body).model});return seen.length===1?new Response('{}',{status:503}):reply('fixture response');}});const r=await a.textDetailed({provider:'muse_ember',prompt:'synthetic',maxTokens:1024,automatic:true});assert.equal(r.text,'fixture response');assert.equal(r.fallback,true);assert.deepEqual(seen.map(x=>x.model),['meta/muse-ember-1.1:free','openrouter/free']);assert.equal(diagnostics[0].code,'provider_upstream');assert(!JSON.stringify(diagnostics).includes('fixture-only'));});
test('explicit selection and paid or auth/quota errors are never retried',async()=>{for(const [provider,autom,status,expected]of [['muse_ember',false,503,'provider_upstream'],['deepseek_v41',true,503,'provider_upstream'],['muse_ember',true,402,'provider_balance'],['muse_ember',true,429,'provider_rate_limit'],['muse_ember',true,401,'provider_auth']]){let count=0;const a=createResidentAdapter({providerConfigs:()=>cfg,diagnostic:()=>{},modelFetch:async()=>{count++;return new Response('{}',{status});}});await assert.rejects(()=>a.textDetailed({provider,prompt:'synthetic',maxTokens:1024,automatic:autom}),e=>e instanceof OwnerProviderError&&e.code===expected);assert.equal(count,1);}});
const kimi={id:'kimi',configured:true,key:'fixture-kimi',kind:'openai',baseUrl:'https://api.moonshot.ai/v1',model:'kimi-k3.1-pro'};
const amazon={id:'amazon_ergo',configured:true,key:'fixture-only',kind:'openai',baseUrl:'https://openrouter.ai/api/v1',model:'amazon/ergo-1.0'};
const openai={id:'openai',configured:true,key:'fixture-openai',kind:'openai',baseUrl:'https://api.openai.com/v1',model:'gpt-fixture'};
test('read-only account balances: fixed endpoints, shared-key deduplication, cache, no raw data',async()=>{
 const seen=[];const a=createResidentAdapter({providerConfigs:()=>[...cfg,kimi,amazon,openai],diagnostic:()=>{},modelFetch:async(url,opt)=>{
  seen.push([url,opt.method,opt.redirect]);assert.ok(opt.headers.Authorization.startsWith('Bearer fixture-'));
  if(url.endsWith('/credits'))return Response.json({data:{total_credits:4,total_usage:2.75,label:'private'}});
  if(url.includes('moonshot.ai'))return Response.json({code:0,status:true,data:{available_balance:0,cash_balance:0}});
  if(url.includes('deepseek.com'))return Response.json({balance_infos:[{currency:'CNY',total_balance:'70.00'},{currency:'USD',total_balance:'2.75'}]});
  throw Error('unexpected URL');
 }});
 const r=await a.listCredits();
 assert.deepEqual(r,[{id:'muse_ember',credit:{kind:'account_balance',amount:'1.25',currency:'USD'}},{id:'deepseek_v41',credit:{kind:'account_balance',amount:'2.75',currency:'USD'}},{id:'kimi',credit:{kind:'account_balance',amount:'0.00',currency:'USD'}},{id:'amazon_ergo',credit:{kind:'account_balance',amount:'1.25',currency:'USD'}},{id:'openai',credit:null,creditStatus:'access_denied'}]);
 await a.listCredits();assert.deepEqual(seen,[['https://openrouter.ai/api/v1/credits','GET','error'],['https://api.deepseek.com/user/balance','GET','error'],['https://api.moonshot.ai/v1/users/me/balance','GET','error']]);
 assert(!JSON.stringify(r).includes('private'));assert(!JSON.stringify(r).includes('fixture-'));
});
test('OpenRouter standard key 403: distinguishes zero key cap from no cap and denied',async()=>{
 for(const [response,wanted]of [[Response.json({data:{limit:10,limit_remaining:0}}),{credit:{kind:'key_limit',amount:'0.00',currency:'USD'}}],[Response.json({data:{limit:null,limit_remaining:null}}),{credit:null,creditStatus:'no_limit'}],[new Response('{}',{status:403}),{credit:null,creditStatus:'access_denied'}]]){
  const seen=[];const a=createResidentAdapter({providerConfigs:()=>[cfg[0]],modelFetch:async(u,o)=>{seen.push([u,o.method]);return u.endsWith('/credits')?new Response('{}',{status:403}):response;}});
  assert.deepEqual(await a.listCredits(),[{id:'muse_ember',...wanted}]);assert.deepEqual(seen,[['https://openrouter.ai/api/v1/credits','GET'],['https://openrouter.ai/api/v1/key','GET']]);
 }
});
test('no made-up credit for malformed, network, wrong platform or inaccessible balances',async()=>{
 for(const response of [Response.json({data:{total_credits:'5',total_usage:0}}),new Response('{}',{status:503})]){
  let requests=0;const a=createResidentAdapter({providerConfigs:()=>[cfg[0],{...kimi,baseUrl:'https://api.kimi.ai/v1'}],modelFetch:async()=>{requests++;return response;}});
  assert.deepEqual(await a.listCredits(),[{id:'muse_ember',credit:null,creditStatus:'unavailable'},{id:'kimi',credit:null,creditStatus:'access_denied'}]);assert.equal(requests,1);
 }
});
test('negative account balance is real, not silently converted to a zero limit',async()=>{
 const a=createResidentAdapter({providerConfigs:()=>[cfg[0]],modelFetch:async()=>Response.json({data:{total_credits:1,total_usage:1.25}})});
 assert.deepEqual(await a.listCredits(),[{id:'muse_ember',credit:{kind:'account_balance',amount:'-0.25',currency:'USD'}}]);
});

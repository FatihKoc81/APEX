import test from 'node:test';import assert from 'node:assert/strict';import {createBridgeRpc} from './bridge-core.mjs';
const OR='sk-or-v1-'+'z'.repeat(64),repoAdapter={catalog:async()=>[]},antigravity={status:async()=>({available:false})};
const config=(id,model,baseUrl,key)=>({id,model,baseUrl,key,kind:'openai',configured:true});
test('köprü: Opus ve görsel, sunucudaki OpenRouter anahtarıyla çalışır; anahtar hiçbir cevapta görünmez',async()=>{
 const seen=[],fetchImpl=async(u,o)=>{seen.push([String(u),o.headers.Authorization,JSON.parse(o.body)]);return Response.json(String(u).endsWith('/images')?{data:[{b64_json:'aGF6xLFy'}],usage:{cost:.034}}:{model:JSON.parse(o.body).model,choices:[{message:{content:'hazır'}}],usage:{prompt_tokens:20,completion_tokens:4,cost:.0002}});};
 const run=createBridgeRpc({providerConfigs:()=>[config('kimi','kimi-k3.1-pro','https://api.moonshot.ai/v1','sk-'+'k'.repeat(48)),config('muse_ember','meta/muse-ember-1.1:free','https://openrouter.ai/api/v1',OR)],repoAdapter,antigravity,fetchImpl});
 const hello=await run('hello',{});assert.equal(hello.image,true);assert.deepEqual(hello.models.find(m=>m.id==='claude_opus').rates,[4,20]);
 const r=await run('image',{prompt:'Kale logosu'});assert.equal(r.b64,'aGF6xLFy');assert.equal(r.cost,34000);assert.deepEqual([seen[0][0],seen[0][1],seen[0][2].model],['https://openrouter.ai/api/v1/images','Bearer '+OR,'google/gemini-nano-banana-3']);
 const c=await run('call',{provider:'claude_opus',ctx:{role:'chat',prompt:'hazır mısın',history:[]},limit:64});assert.equal(c.text,'hazır');assert.equal(seen[1][2].model,'anthropic/claude-opus-5.6');assert(!JSON.stringify([hello,r,c]).includes('zzzz'));
 const without=createBridgeRpc({providerConfigs:()=>[config('kimi','kimi-k3.1-pro','https://api.moonshot.ai/v1','sk-'+'k'.repeat(48))],repoAdapter,antigravity,fetchImpl});const h=await without('hello',{});assert.equal(h.image,false);assert(!h.models.some(m=>m.id==='claude_opus'));await assert.rejects(()=>without('image',{prompt:'x'}),e=>e.code==='provider_not_configured'&&e.cost===0);
});

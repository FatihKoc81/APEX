// Shared pretend world of the 655 tests and of qa/655/host.mjs: storage, model providers, the older server. No real account or key.
import assert from 'node:assert/strict';import {createHash} from 'node:crypto';
import {ApexOwnerTest} from './worker.mjs';import {BRIDGE_ORIGIN,BRIDGE_PATH} from './render-bridge.mjs';
import {createBridgeAuth,createBridgeRpc} from '../../server/src/ownerTest/bridge-core.mjs';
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
export const KIMI='sk-'+'k'.repeat(48),OR='sk-or-v1-'+'a'.repeat(64);
/** Pretend providers; answers only exact official addresses. */
export function providers({kimi=1.5,openrouter=9,deepseek=4.2,refuse=[],reply=()=>'hazır',seen=[]}={}){return async(url,o={})=>{
 const u=String(url),auth=o.headers?.Authorization??'';seen.push({u,auth,body:o.body?JSON.parse(o.body):null});if(refuse.some(x=>u.startsWith(x)))return new Response('{}',{status:401});
 if(u==='https://api.moonshot.ai/v1/users/me/balance')return Response.json({data:{available_balance:kimi}});
 if(u==='https://api.deepseek.com/user/balance')return Response.json({is_available:deepseek>0,balance_infos:[{currency:'USD',total_balance:String(deepseek)}]});
 if(u==='https://openrouter.ai/api/v1/key')return Response.json({data:{limit_remaining:null}});if(u==='https://openrouter.ai/api/v1/credits')return Response.json({data:{total_credits:openrouter,total_usage:0}});
 if(u==='https://openrouter.ai/api/v1/auth/keys')return Response.json({key:OR});
 if(u.endsWith('/chat/completions')){const b=JSON.parse(o.body),a=await reply(b);if(a instanceof Response)return a;return Response.json({model:b.model,choices:[{message:{content:a}}],usage:{prompt_tokens:200,completion_tokens:60,...(u.includes('openrouter')?{cost:0.0001}:{})}});}
 throw Error('unexpected '+u);};}

export function server({repoAdapter,antigravity,screen,configs,fetchImpl,clock}){
 const key={};const auth=createBridgeAuth({now:()=>clock.now,fetchImpl:async()=>Response.json(key.jwk)}),run=createBridgeRpc({providerConfigs:configs??(()=>[]),repoAdapter,antigravity,screen,fetchImpl});const seen=[];
 const self={key,seen,fetch:async(url,o)=>{if(self.down)throw Error('asleep');assert.equal(url,BRIDGE_ORIGIN+BRIDGE_PATH);const body=Buffer.from(o.body),h={time:o.headers['x-apex-time'],nonce:o.headers['x-apex-nonce'],digest:o.headers['x-apex-digest'],signature:o.headers['x-apex-signature']};
  if(!await auth(h)||createHash('sha256').update(body).digest('base64url')!==h.digest)return Response.json({error:'owner_auth_required'},{status:401});const j=JSON.parse(body);seen.push(j.method);
  try{const r=await run(j.method,j.args);if(r?.file)return new Response(r.file,{headers:{'content-type':r.type??'application/zip'}});return Response.json({ok:true,result:r??null});}catch(e){return Response.json({ok:false,error:{code:e.code??'bridge_failed',...(Number.isSafeInteger(e.cost)?{cost:e.cost}:{})}});}},auth};return self;
}

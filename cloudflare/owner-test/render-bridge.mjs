// The owner's older server (Render) already holds a working Antigravity, "çek", GitHub access and model accounts. This client
// lets the Worker use them without reading or copying a single key: every call is signed with an Ed25519 key that is derived
// from the Worker's own secret, and the server checks it against the public half published at /owner-test/bridge/key.
// Only code that runs after the owner's session check may call it.
import {createHash,hkdfSync,randomBytes} from 'node:crypto';
export const BRIDGE_ORIGIN='https://apex-oknl.onrender.com',BRIDGE_PATH='/owner-test/bridge/rpc';
const err=(code,cost)=>Object.assign(Error(code),{code,...(cost===undefined?{}:{cost})});
const PKCS8=Buffer.from('302e020100300506032b657004220420','hex');
export function createRenderBridge({key,storage,enabled=false,now=Date.now,fetchImpl=fetch}){
 let pair=null,models={},github=null,githubOff=false,features={},ready=false,refreshed=0,pending=null;
 const keys=()=>pair??=(async()=>{const seed=Buffer.from(hkdfSync('sha256',key,Buffer.from('apex-owner-bridge'),Buffer.from('ed25519-v1'),32));const priv=await crypto.subtle.importKey('pkcs8',Buffer.concat([PKCS8,seed]),{name:'Ed25519'},true,['sign']);const {x}=await crypto.subtle.exportKey('jwk',priv);return {priv,x};})();
 async function request(method,args,timeout){
  if(!enabled)throw err('bridge_disabled',0);
  const body=Buffer.from(JSON.stringify({method,args:args??{}})),time=String(now()),nonce=randomBytes(24).toString('base64url'),digest=createHash('sha256').update(body).digest('base64url');
  const sig=Buffer.from(await crypto.subtle.sign({name:'Ed25519'},(await keys()).priv,Buffer.from(['apex-owner-bridge-v1','apex-render',time,nonce,digest].join('\n')))).toString('base64url');
  let r;try{r=await fetchImpl(BRIDGE_ORIGIN+BRIDGE_PATH,{method:'POST',redirect:'error',signal:AbortSignal.timeout(timeout),headers:{'content-type':'application/json','x-apex-time':time,'x-apex-nonce':nonce,'x-apex-digest':digest,'x-apex-signature':sig},body});}catch{throw err('bridge_unreachable');}
  if(r.ok)return r;
  await r.body?.cancel?.().catch?.(()=>{});throw err(r.status===404?'bridge_not_ready':r.status===401?'bridge_rejected':'bridge_unreachable',r.status<500?0:undefined);
 }
 async function rpc(method,args,{timeout=90000}={}){
  const r=await request(method,args,timeout);let j;try{j=await r.json();}catch{throw err('bridge_unreachable');}
  if(j?.ok!==true)throw err(/^[a-z0-9_:-]{1,80}$/.test(String(j?.error?.code))?j.error.code:'bridge_failed',Number.isSafeInteger(j?.error?.cost)?j.error.cost:undefined);
  return j.result;
 }
 async function initialize(){const all=await storage.read(),s=all.bridge;githubOff=all.githubOff===true;if(s?.models){models=s.models;github=s.github??null;features=s.features??{};ready=true;}}
 /** What the server can offer right now. Kept in the store, so a sleeping server does not make its models disappear. */
 function refresh({force=false,timeout=70000}={}){
  if(!enabled||!force&&now()-refreshed<300000)return Promise.resolve(ready);
  return pending??=(async()=>{try{const hello=await rpc('hello',{},{timeout});models={};for(const m of Array.isArray(hello?.models)?hello.models:[])if(/^[a-z][a-z0-9_]{1,31}$/.test(m?.id)&&typeof m.model==='string'&&Array.isArray(m.rates)&&m.rates.length===2&&m.rates.every(n=>Number.isFinite(n)&&n>=0&&n<=100))models[m.id]={model:m.model.slice(0,150),rates:m.rates};github={ok:hello?.github?.ok===true,count:Number(hello?.github?.count)||0};features={antigravity:hello?.antigravity===true,screen:hello?.screen===true,image:hello?.image===true};ready=true;refreshed=now();await storage.tx(s=>{s.bridge={models,github,features,at:now()};return null;});return true;}catch(e){if(['bridge_not_ready','bridge_rejected'].includes(e?.code))ready=false;return false;}})().finally(()=>{pending=null;});
 }
 const repoCall=(name,timeout)=>(...args)=>rpc('repo.'+name,{args},{timeout});
 return {enabled,initialize,refresh,rpc,raw:(method,args,timeout=120000)=>request(method,args,timeout),publicKey:async()=>({kty:'OKP',crv:'Ed25519',x:(await keys()).x}),
  isReady:()=>enabled&&ready,/** "Ayır" in the app stops the use of the server's GitHub access until the owner taps "Bağla" again. */
  setGithub:async on=>{await storage.tx(s=>{if(on)delete s.githubOff;else s.githubOff=true;return null;});githubOff=!on;},githubOffered:()=>enabled&&ready&&github?.ok===true,
  github:()=>enabled&&ready&&!githubOff&&github?.ok===true?github:null,features:()=>enabled&&ready?features:{},has:p=>enabled&&ready&&Object.hasOwn(models,p),info:p=>models[p]??null,
  call:(p,ctx,limit,options)=>rpc('call',{provider:p,ctx,limit,options},{timeout:ctx.role==='chat'?135000:290000}),
  // Same interface the engine already uses for the owner's repositories; the server keeps its own checks (owner name, apex/multi-* branches, no workflow or secret files).
  repo:{health:repoCall('health',80000),catalog:repoCall('catalog',80000),listBranches:repoCall('branches',60000),resolveTarget:repoCall('resolveTarget',80000),list:repoCall('list',60000),read:repoCall('read',60000),write:repoCall('write',90000),review:repoCall('review',90000),resumeWrite:repoCall('resumeWrite',60000),integrate:repoCall('integrate',180000)}};
}

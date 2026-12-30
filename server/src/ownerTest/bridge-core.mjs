// Lets the owner's isolated Worker (APEX Test since 637) use what this server already has: Antigravity, "çek", the model
// accounts and GitHub access. Keys stay here. Each call carries an Ed25519 signature; the public key is read from the Worker's
// own address, the only place that can hold the private half. No signature, wrong time or a repeated number: 401, nothing runs.
import {createPublicKey,verify} from 'node:crypto';
import {createOwnerMultiAdapter} from './multi-adapter.mjs';
import {providerCredit} from './provider-credit.mjs';
import {openrouterImage} from './openrouter-image.mjs';
export const WORKER_KEY_URL='https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/bridge/key';
const REPO=new Set(['health','catalog','branches','resolveTarget','list','read','write','review','resumeWrite','integrate']);
const SKEW=120000;
export function createBridgeAuth({fetchImpl=fetch,now=Date.now,url=WORKER_KEY_URL}={}){
 let key=null,fetched=0,pending=null;const seen=new Map();
 async function load(){return pending??=(async()=>{fetched=now();const r=await fetchImpl(url,{redirect:'error',signal:AbortSignal.timeout(10000)});if(!r.ok)throw Error('bridge_key');const j=await r.json();if(j?.kty!=='OKP'||j.crv!=='Ed25519'||!/^[A-Za-z0-9_-]{43}$/.test(j.x??''))throw Error('bridge_key');key=createPublicKey({key:{kty:'OKP',crv:'Ed25519',x:j.x},format:'jwk'});})().finally(()=>{pending=null;});}
 return async function check(h){
  const {time,nonce,digest,signature}=h,t=Number(time);
  if(!/^\d{13}$/.test(time??'')||Math.abs(now()-t)>SKEW||!/^[A-Za-z0-9_-]{32}$/.test(nonce??'')||!/^[A-Za-z0-9_-]{43}$/.test(digest??'')||!/^[A-Za-z0-9_-]{86}$/.test(signature??''))return false;
  for(const [n,at] of seen)if(at<now()-2*SKEW)seen.delete(n);
  if(seen.has(nonce)||seen.size>5000)return false;
  const message=Buffer.from(['apex-owner-bridge-v1','apex-render',time,nonce,digest].join('\n')),sig=Buffer.from(signature,'base64url');
  const good=()=>!!key&&verify(null,message,key,sig);
  if(!key||now()-fetched>3600000)try{await load();}catch{if(!key)return false;}
  // A changed key is noticed within a minute; a stranger's signatures cannot make the server ask more often than that.
  if(!good()){if(now()-fetched<60000)return false;try{await load();}catch{return false;}if(!good())return false;}
  if(seen.has(nonce))return false;seen.set(nonce,now());return true;
 };
}
export function createBridgeRpc({providerConfigs,repoAdapter,antigravity,screen,fetchImpl=fetch}){
 // The free Muse route left OpenRouter's list; with the owner's credit the same key serves the paid one.
 // Opus and the picture model use that same OpenRouter key; no new secret is needed here.
 const openRouterKey=()=>providerConfigs().find(c=>c.id==='muse_ember'&&c.key&&c.baseUrl==='https://openrouter.ai/api/v1')?.key??'';
 const configs=()=>{const key=openRouterKey();return [...providerConfigs().map(c=>c.id==='muse_ember'&&key?{...c,model:'meta/muse-ember-1.1',alternates:[]}:c),...(key?[{id:'claude_opus',model:'anthropic/claude-opus-5.6',baseUrl:'https://openrouter.ai/api/v1',key,kind:'openai',configured:true}]:[])];};
 const adapter=createOwnerMultiAdapter({providerConfigs:configs,fetchImpl});
 const usable=()=>configs().filter(c=>c.configured&&adapter.rates(c.id));
 const agent={status:()=>antigravity.status(),list:()=>antigravity.list(),start:a=>antigravity.start(a.body??{}),detail:a=>antigravity.detail(a.id),cancel:a=>antigravity.cancel(a.id),file:a=>antigravity.file(a.id)};
 return async function run(method,args={}){
  // One question tells the Worker everything this server can offer; the repository list is read to prove the GitHub access.
  if(method==='hello'){
   const [github,agentStatus]=await Promise.all([Promise.resolve(repoAdapter?.catalog?.()).then(r=>Array.isArray(r)?{ok:true,count:r.length}:{ok:false},e=>({ok:false,code:/^[a-z0-9_]{1,60}$/.test(e?.code??'')?e.code:'github_unavailable'})),Promise.resolve(antigravity?.status()).catch(()=>null)]);
   return {models:usable().map(c=>({id:c.id,...adapter.rates(c.id)})),github,antigravity:agentStatus?.available===true,screen:!!screen,image:!!openRouterKey()};
  }
  if(method==='credit'){const c=usable().find(x=>x.id===args.id);if(!c)throw Object.assign(Error('provider_not_configured'),{code:'provider_not_configured'});return providerCredit({id:c.id,baseUrl:c.baseUrl,key:c.key,fetchImpl});}
  if(method==='image')return openrouterImage({key:openRouterKey(),prompt:args.prompt,fetchImpl});
  if(method==='call')return adapter.call(String(args.provider),args.ctx,args.limit,args.options);
  if(method==='screen'&&screen)return screen.answer(args);
  if(method==='repo.apk'&&typeof repoAdapter?.downloadVerifiedApk==='function'){const r=await repoAdapter.downloadVerifiedApk(args.item);return r?.apk?{file:r.apk,type:'application/vnd.android.package-archive'}:null;}
  const [area,name]=String(method).split('.');
  if(area==='antigravity'&&antigravity&&Object.hasOwn(agent,name))return agent[name](args);
  if(area==='repo'&&REPO.has(name)&&typeof repoAdapter?.[name]==='function')return repoAdapter[name](...(Array.isArray(args.args)?args.args:[]));
  throw Object.assign(Error('bridge_method_unknown'),{code:'bridge_method_unknown'});
 };
}

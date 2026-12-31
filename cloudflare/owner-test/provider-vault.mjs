// "Yapay zekâ bağlantıları": the owner's own model accounts, connected from the app in one place.
// Until 653 the app never accepted a key; the owner asked for an easy "Bağla" (2026-12-26), so a key now travels once, over
// TLS, from the masked field to this Worker. It is kept only in the owner's AES-GCM encrypted store, never returned by any
// route, never written to a log, a task or the phone. OpenRouter needs no key at all: its official consent page is used.
// Two more doors stay closed until the owner opens them: one shared monthly limit (20 $ unless he changes it, 2026-12-31) and "Bağla" itself.
import {randomBytes,createHash,timingSafeEqual} from 'node:crypto';
import {providerCredit} from '../../server/src/ownerTest/provider-credit.mjs';
export const CONNECT_CALLBACK='https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/connections/openrouter/callback';
export const MONTHLY_DEFAULT_USD=20;
export const MONTHLY_MAX_USD=100;
export const ACCOUNTS=Object.freeze({
 kimi:{title:'Kimi',providers:['kimi'],key:/^sk-[A-Za-z0-9_-]{20,200}$/,baseUrl:'https://api.moonshot.ai/v1'},
 openrouter:{title:'OpenRouter',providers:['amazon_ergo','muse_ember','claude_opus','nano_banana'],key:/^sk-or-v1-[A-Za-z0-9_-]{32,130}$/,baseUrl:'https://openrouter.ai/api/v1',oauth:true},
 deepseek:{title:'DeepSeek',providers:['deepseek_v41'],key:/^sk-[A-Za-z0-9_-]{20,200}$/,baseUrl:'https://api.deepseek.com/v1'},
 tripo:{title:'Tripo',providers:['tripo'],key:/^(?!sk-or-|gh[pousr]_|AIza)[A-Za-z0-9][A-Za-z0-9_-]{19,200}$/,baseUrl:'https://openapi.tripo3d.ai/v3'},
 openai:{title:'OpenAI',providers:['openai'],key:/^sk-[A-Za-z0-9_-]{20,250}$/,baseUrl:'https://api.openai.com/v1'}
});
export const MODELS=Object.freeze({
 kimi:{title:'Kimi K3.1 Pro',job:'Yönetici: işi böler, dağıtır, sonucu denetler',model:'kimi-k3.1-pro'},
 amazon_ergo:{title:'Amazon Ergo 1.0',job:'Kodu yazar',model:'amazon/ergo-1.0'},
 deepseek_v41:{title:'DeepSeek V4.1',job:'Testleri yazar, dener',model:'deepseek-flash'},
 muse_ember:{title:'Muse Ember 1.1',job:'Araştırır, yazılanı inceler',model:'meta/muse-ember-1.1'},
 claude_opus:{title:'Opus 5.6',job:'Ergo’nun çözemediği zor kodu yazar',model:'anthropic/claude-opus-5.6'},
 nano_banana:{title:'Nano Banana 3',job:'Görsel yapar',model:'google/gemini-nano-banana-3'},
 tripo:{title:'Tripo P2',job:'3D model yapar (GLB)',model:'P2-20260801'},
 openai:{title:'OpenAI',job:'Yedek',model:'gpt-6-luna'}
});
const accountOf=p=>Object.keys(ACCOUNTS).find(a=>ACCOUNTS[a].providers.includes(p));
const sha=x=>createHash('sha256').update(x).digest('hex'),token=()=>randomBytes(32).toString('base64url');
const eq=(a,b)=>typeof a==='string'&&typeof b==='string'&&a.length===b.length&&timingSafeEqual(Buffer.from(a),Buffer.from(b));
const err=code=>Object.assign(Error(code),{code,cost:0});
const STATE={provider_budget_unverified:'budget_unverified',provider_auth:'invalid_key',provider_balance:'no_credit',provider_rate_limit:'busy',provider_model_unavailable:'model_unavailable',provider_not_configured:'invalid_key'};
export function createProviderVault({storage,env={},bridge=null,now=Date.now,fetchImpl=fetch}){
 let mem={accounts:{},budget:{monthlyUsd:MONTHLY_DEFAULT_USD,ask:true}},attempts=[];
 const shape=s=>{s.vault??={};s.vault.accounts??={};// setAt is written only by the owner's own choice; a stopped limit (0) with setAt therefore stays stopped.
 if(!s.vault.budget?.setAt)s.vault.budget={monthlyUsd:MONTHLY_DEFAULT_USD,ask:true};return s.vault;};
 async function initialize(){mem=structuredClone(shape(await storage.read()));}
 const save=async fn=>{const v=await storage.tx(s=>{const x=shape(s);fn(x);return x;});mem=v;return v;};
 const row=a=>Object.hasOwn(mem.accounts,a)?mem.accounts[a]:null;
 const keyOf=p=>{const a=row(accountOf(p));return a&&a.source!=='server'&&a.state!=='invalid_key'?a.key??'':'';};
 const viaServer=p=>{const a=row(accountOf(p));return a?.source==='server'&&a.state!=='invalid_key'&&(p==='nano_banana'?bridge?.features?.()?.image===true:bridge?.has(p)===true);};
 const monthlyUsd=()=>mem.budget.monthlyUsd;
 function limited(){attempts=attempts.filter(t=>t>now()-600000);if(attempts.length>=20)throw err('connection_attempt_limit');attempts.push(now());}
 /** probe(provider,source,key): one real, very small answer. Returns {cost} or throws an adapter error. */
 async function check(account,{key,source},probe){
  const def=ACCOUNTS[account];let credit={state:'unknown'};
  if(source==='server')credit=await bridge.rpc('credit',{id:def.providers[0]}).catch(()=>credit);
  else credit=await providerCredit({id:def.providers[0],baseUrl:def.baseUrl,key,fetchImpl});
  if(['invalid_key','no_credit'].includes(credit.state))return {state:credit.state,balance:credit.balance,models:Object.fromEntries(def.providers.map(p=>[p,credit.state])),cost:0};
  let cost=0;const models={};
  // Tripo has no small question to ask: its free account page says whether the key works and a model can be paid.
  if(account==='tripo'){const state=credit.state==='ok'?'ready':'unreachable';return {state,balance:credit.balance,models:{tripo:state},cost};}
  await Promise.all(def.providers.filter(p=>p!=='nano_banana').map(async p=>{if(source==='server'&&!bridge.has(p)){models[p]='unreachable';return;}try{const r=await probe(p,{source,key});cost+=Number.isSafeInteger(r?.cost)?r.cost:0;models[p]='ready';}
   catch(e){cost+=Number.isSafeInteger(e?.cost)?e.cost:0;models[p]=STATE[e?.code]??'unreachable';}}));
  const all=Object.values(models);
  // A trial picture would cost money for nothing. It hangs on the same key and credit as the others.
  if(def.providers.includes('nano_banana'))models.nano_banana=source==='server'&&bridge.features?.().image!==true?'unreachable':all.includes('ready')?'ready':all[0];
  const state=all.includes('ready')?'ready':all.includes('no_credit')?'no_credit':all.every(x=>x==='invalid_key')?'invalid_key':all[0];
  return {state,balance:credit.balance,models,cost};
 }
 const stored=(source,key,r)=>({source,...(key?{key}:{}),state:r.state,models:r.models,...(r.balance?{balance:r.balance}:{}),checkedAt:now(),enabledAt:now()});
 async function connect(account,{approved,key,useServer}={},probe){
  const def=Object.hasOwn(ACCOUNTS,account)?ACCOUNTS[account]:null;if(!def||approved!==true)throw err('connection_request_invalid');
  const source=useServer===true?'server':'key';if(source==='key'&&(typeof key!=='string'||!def.key.test(key.trim())))throw err('connection_key_format');
  if(source==='server'&&!def.providers.some(p=>bridge?.has(p)))throw err('connection_server_unavailable');
  limited();const secret=source==='key'?key.trim():undefined,r=await check(account,{key:secret,source},probe);
  // A refused key is dropped at once. No credit or no answer keeps the connection, so "Yeniden dene" needs no second paste.
  if(r.state!=='invalid_key')await save(v=>{v.accounts[account]=stored(source,secret,r);});
  return {account,...r};
 }
 async function test(account,probe){const a=row(account);if(!a)throw err('connection_not_found');limited();const r=await check(account,{key:a.key,source:a.source},probe);await save(v=>{const x=v.accounts[account];if(x)Object.assign(x,{state:r.state,models:r.models,checkedAt:now()},r.balance?{balance:r.balance}:{});});return {account,...r};}
 async function disconnect(account,{approved}={}){if(approved!==true||!Object.hasOwn(ACCOUNTS,account))throw err('connection_request_invalid');await save(v=>{delete v.accounts[account];if(v.oauth&&account==='openrouter')delete v.oauth;});return {account,state:'disconnected'};}
 async function oauthBegin({approved}={},actor=''){
  if(approved!==true||!actor)throw err('connection_request_invalid');limited();
  const state=token(),verifier=token();await save(v=>{v.oauth={stateHash:sha(state),verifier,expiresAt:now()+600000};});
  const u=new URL('https://openrouter.ai/auth');u.searchParams.set('callback_url',CONNECT_CALLBACK);u.searchParams.set('state',state);u.searchParams.set('code_challenge',createHash('sha256').update(verifier).digest('base64url'));u.searchParams.set('code_challenge_method','S256');u.searchParams.set('key_label','APEX Test');
  return {url:u.href,expiresIn:600};
 }
 async function oauthFinish({state,code}={},probe){
  if(!/^[A-Za-z0-9_-]{43}$/.test(state??'')||!/^[A-Za-z0-9._~-]{8,1500}$/.test(code??''))throw err('connection_callback_invalid');
  let verifier=null;await save(v=>{if(v.oauth&&v.oauth.expiresAt>now()&&eq(v.oauth.stateHash,sha(state)))verifier=v.oauth.verifier;if(verifier)delete v.oauth;});
  if(!verifier)throw err('connection_callback_invalid');
  const r=await fetchImpl('https://openrouter.ai/api/v1/auth/keys',{method:'POST',redirect:'error',signal:AbortSignal.timeout(15000),headers:{'content-type':'application/json'},body:JSON.stringify({code,code_verifier:verifier,code_challenge_method:'S256'})});
  const key=r.ok?(await r.json())?.key:null;if(!ACCOUNTS.openrouter.key.test(key??''))throw err('connection_exchange_failed');
  return connect('openrouter',{approved:true,key},probe);
 }
 async function budget({approved,monthlyUsd:m,ask}={}){
  if(approved!==true||typeof m!=='number'||!Number.isFinite(m)||m<0||m>MONTHLY_MAX_USD||typeof ask!=='boolean')throw err('budget_invalid');
  await save(v=>{const x=Math.round(m*100)/100;v.budget={monthlyUsd:x,ask,lastUsd:x>0?x:v.budget.monthlyUsd||v.budget.lastUsd||MONTHLY_DEFAULT_USD,setAt:now()};});return mem.budget;
 }
 /** Balances only, from the providers' free account pages; no model is called. */
 async function refreshCredit(){
  for(const id of Object.keys(mem.accounts)){const a=row(id),def=ACCOUNTS[id];const c=a.source==='server'?await bridge.rpc('credit',{id:def.providers[0]}).catch(()=>({state:'unknown'})):await providerCredit({id:def.providers[0],baseUrl:def.baseUrl,key:a.key,fetchImpl});
   if(c.state!=='unknown')await save(v=>{const x=v.accounts[id];if(!x)return;if(c.balance)x.balance=c.balance;if(c.state!=='ok'){x.state=c.state;x.models=Object.fromEntries(def.providers.map(p=>[p,c.state]));}else if(['no_credit','invalid_key'].includes(x.state)){x.state=id==='tripo'?'ready':'unreachable';x.models=Object.fromEntries(def.providers.map(p=>[p,x.state]));}x.checkedAt=now();});}
  return Object.entries(mem.accounts).map(([id,a])=>({id,title:ACCOUNTS[id].title,state:a.state,balance:a.balance??null}));
 }
 return {initialize,chosen:()=>!!mem.budget.setAt,refreshCredit,keyOf,viaServer,connect,test,disconnect,oauthBegin,oauthFinish,budget,monthlyUsd,
  /** True only after the owner chose a limit above 0 and turned "her seferinde sor" off. */
  consent:()=>mem.budget.monthlyUsd>0&&mem.budget.ask===false,
  connected:p=>!!row(accountOf(p))&&(keyOf(p)!==''||viaServer(p)),
  mark(p,code){const a=accountOf(p),s=STATE[code];if(!row(a)||!['invalid_key','no_credit'].includes(s)||row(a).models?.[p]===s)return null;return save(v=>{const x=v.accounts[a];if(x){x.models={...x.models,[p]:s};x.state=Object.values(x.models).some(y=>y==='ready')?'ready':s;x.checkedAt=now();}});},
  ok(p){const a=accountOf(p);if(!row(a)||row(a).models?.[p]==='ready')return null;return save(v=>{const x=v.accounts[a];if(x){x.models={...x.models,[p]:'ready'};x.state='ready';x.checkedAt=now();}});},
  view:()=>({budget:{monthlyUsd:mem.budget.monthlyUsd,ask:mem.budget.ask!==false,maxUsd:MONTHLY_MAX_USD,lastUsd:mem.budget.lastUsd??(mem.budget.monthlyUsd||MONTHLY_DEFAULT_USD)},accounts:Object.entries(ACCOUNTS).map(([id,d])=>{const a=row(id);return {id,title:d.title,oauth:d.oauth===true,state:a?.state??'disconnected',source:a?.source??null,checkedAt:a?.checkedAt??null,balance:a?.balance??null,serverAvailable:!a&&id!=='tripo'&&d.providers.some(p=>bridge?.has(p)===true),models:d.providers.map(p=>({id:p,title:MODELS[p].title,job:MODELS[p].job,model:MODELS[p].model,state:a?a.models?.[p]??a.state:'disconnected'}))};})})};
}

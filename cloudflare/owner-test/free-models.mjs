import {createHash} from 'node:crypto';
import {WHISPER_677_MODEL,WHISPER_677_RESERVE,whisperWav677} from './whisper-677.mjs';
// Free chat models that run on the owner's own Cloudflare account (Workers AI binding "AI"): no provider key, no card.
// Workers AI gives every account 10,000 neurons a day; on the Free plan a call above that fails instead of being billed
// (developers.cloudflare.com/workers-ai/platform/pricing). Require the account Workers Free plan.
// Local admission quota is not the entire account usage; the provider enforces the actual Free plan ceiling.
import {TURKISH_CHAT_SYSTEM,knownBadTurkishReply} from '../../server/src/ownerTest/chat-dialogue.mjs';
export const FREE_DAILY_NEURONS=9000;
export const FREE_MODELS=Object.freeze({
 // Rates: neurons per million input / output tokens, from the same page.
 cf_gemma:{model:'@cf/google/gemma-4-26b-a4b-it',title:'Gemma 4',rate:[9091,27273],context:256000,vision:true,params:{chat_template_kwargs:{enable_thinking:false},store:false},limit:{chat:900,other:1800}},
 cf_gptoss:{model:'@cf/openai/gpt-oss-120b',title:'GPT-OSS 120B',rate:[31818,68182],context:128000,params:{},limit:{chat:1200,other:3000}}
});
const MAX_BYTES=60000,secret=/\b(?:sk-[A-Za-z0-9_-]{18,}|gh[pousr]_[A-Za-z0-9]{20,}|AKIA[A-Z0-9]{16}|AIza[0-9A-Za-z_-]{30,}|-----BEGIN [A-Z ]*PRIVATE KEY-----)/;
const day=t=>new Date(t).toISOString().slice(0,10); // the free allowance resets at 00:00 UTC
const err=code=>Object.assign(Error(code),{code,cost:0});
const CHAT=TURKISH_CHAT_SYSTEM+' Kısa ve sade yaz; istenmedikçe tablo ve uzun liste kullanma.';
function failure(e){const m=String(e?.message??e);if(e?.code===3036||e?.code==='3036'||/\b3036\b[^\n]*daily free allocation|daily free allocation[^\n]*\b3036\b/i.test(m)||/^You have used up your daily free allocation of 10,000 neurons\b/i.test(m))return 'provider_cf_quota_exhausted';if(/4006|neuron|quota|limit exceeded/i.test(m))return 'provider_rate_limit';if(/3040|capacity|overload|429/i.test(m))return 'provider_rate_limit';if(/5007|no such model|not found|deprecated|410/i.test(m))return 'provider_model_unavailable';if(/timeout|abort/i.test(m))return 'provider_network';return 'provider_upstream';}
const parse=text=>{try{return JSON.parse(text.replace(/^\s*\x60{3}(?:json)?\s*/i,'').replace(/\s*\x60{3}\s*$/,''));}catch{return undefined;}};
/** ai: Workers AI binding (or a fixture). storage: encrypted owner store, keeps only the day's neuron count. instructions(role): system text for task roles. */
export function createFreeModels({ai,storage,freePlanVerified=false,now=Date.now,instructions=()=>'Kısa, doğru ve kanıta dayalı Türkçe çıktı ver. Yapmadığın işi yaptım deme.',diagnostic=v=>console.warn('[owner-test/free-model]',v)}){
 let used={day:'',neurons:0},loaded=false;
 const planOk=()=>typeof freePlanVerified==='function'?freePlanVerified()===true:freePlanVerified===true;
 const valid=n=>Number.isSafeInteger(n)&&n>=0;
 const row=(s,d)=>{const x=s.freeModels;if(x===undefined)return {day:d,neurons:0};if(!x||typeof x.day!=='string'||!/^\d{4}-\d{2}-\d{2}$/.test(x.day)||!valid(x.neurons)||x.day>d)return {day:d,neurons:FREE_DAILY_NEURONS,blocked:true};return x.day===d?{day:d,neurons:x.blocked===true?FREE_DAILY_NEURONS:Math.min(x.neurons,FREE_DAILY_NEURONS),...(x.blocked===true?{blocked:true}:{}),...(valid(x.confirmed)&&x.confirmed<=x.neurons&&x.confirmed>0?{confirmed:x.confirmed}:{}),...(x.accountExhausted===true?{accountExhausted:true}:{}),...(Array.isArray(x.speechOps)&&x.speechOps.length<=200&&x.speechOps.every(k=>typeof k==='string'&&/^[a-f0-9]{64}$/.test(k))?{speechOps:x.speechOps}:x.speechOps===undefined?{}:{speechOps:[],blocked:true})}:{day:d,neurons:0};};
 const configured=id=>!!ai&&planOk()&&Object.hasOwn(FREE_MODELS,id)&&!(used.day===day(now())&&(used.neurons>=FREE_DAILY_NEURONS||used.accountExhausted===true));
 async function load(){if(loaded)return;used=row(await storage.read(),day(now()));loaded=true;}
 // Reserve the documented whole input-context bound + max output before any vendor call. This
 // safely covers tokenizer overhead and image tokenization without guessing tokens from UTF-8 bytes.
 const bound=(m,max)=>Math.max(1,Math.ceil((m.context*m.rate[0]+max*m.rate[1])/1e6));
 const exhausted=x=>x.accountExhausted===true||(!x.blocked&&(x.confirmed??0)>=FREE_DAILY_NEURONS);
 async function reserve(m,max){const d=day(now()),n=bound(m,max);
  const r=await storage.tx(s=>{const x=row(s,d);const admitted=!x.blocked&&!exhausted(x)&&x.neurons+n<=FREE_DAILY_NEURONS;if(admitted)x.neurons+=n;s.freeModels=x;return {x,admitted};});used=r.x;if(!r.admitted)throw err(exhausted(r.x)?'provider_cf_quota_exhausted':'provider_rate_limit');return {d,n};}
 async function settle(res,m,max,u){const i=u?.prompt_tokens,o=u?.completion_tokens;if(!valid(i)||!valid(o))return; // unknown/timeout retain whole reservation, even after restart
  const actual=Math.max(1,Math.ceil((i*m.rate[0]+o*m.rate[1])/1e6)),contradiction=i>m.context||o>max||actual>res.n;
  used=await storage.tx(s=>{const d=day(now()),x=row(s,d);if(x.day===res.d){if(contradiction){x.blocked=true;x.neurons=FREE_DAILY_NEURONS;}else if(!x.blocked){x.neurons=Math.max(0,x.neurons-(res.n-actual));x.confirmed=(x.confirmed??0)+actual;}s.freeModels=x;}return x;});
  if(contradiction)throw err('provider_usage_unverified');
 }
 async function run(id,messages,max,timeout){
  const m=FREE_MODELS[id];if(!ai||!m||!planOk())throw err('provider_not_configured');try{await load()}catch{throw err("provider_free_ledger_unavailable")}if(!configured(id))throw err(used.day===day(now())&&exhausted(used)?'provider_cf_quota_exhausted':'provider_rate_limit');
  if(!valid(max)||max<1||max>3000)throw err('provider_request_rejected');
  let res;try{res=await reserve(m,max)}catch(e){throw ['provider_rate_limit','provider_cf_quota_exhausted'].includes(e?.code)?e:err("provider_free_ledger_unavailable")}if(!planOk())throw err('provider_not_configured');let data,timer;
  try{data=await Promise.race([ai.run(m.model,{messages,...(id==='cf_gemma'?{max_completion_tokens:max}:{max_tokens:max}),...m.params}),new Promise((_,no)=>{timer=setTimeout(()=>no(Error('timeout')),timeout);})]);}
  catch(e){const code=failure(e);if(code==='provider_cf_quota_exhausted'){try{used=await storage.tx(s=>{const d=day(now()),x=row(s,d);if(d===res.d){x.accountExhausted=true;s.freeModels=x;}return x;});if(res.d!==day(now()))throw Error('day changed');}catch{throw err('provider_free_ledger_unavailable');}}try{diagnostic({model:id,code});}catch{}throw err(code);}
  finally{clearTimeout(timer);}
  const actualModel=data?.model??data?.result?.model;
  if(actualModel!==undefined&&![m.model,m.model.replace(/^@cf\//,''),m.model.split('/').at(-1)].includes(actualModel))throw err('provider_model_unavailable'); // keep the reservation, never count a mismatched model as confirmed
  const u=data?.usage??data?.result?.usage;
  try{await settle(res,m,max,u)}catch(e){throw e?.code==="provider_usage_unverified"?e:err("provider_free_ledger_unavailable")}
  const c=(data?.choices??data?.result?.choices)?.[0]?.message?.content??data?.response??data?.result?.response;
  const text=(typeof c==='string'?c:Array.isArray(c)?c.map(x=>typeof x?.text==='string'?x.text:'').join(''):'').trim();
  if(!text||secret.test(text)){try{diagnostic({model:id,code:'provider_empty_response'});}catch{}throw err('provider_empty_response');}
  return text;
 }
 return {ids:Object.keys(FREE_MODELS),load,configured,estimate:id=>configured(id)?0:null,
  async whisperStatus(){if(!ai||!planOk())return {available:false,state:'plan_unverified',model:WHISPER_677_MODEL};try{used=row(await storage.read(),day(now()));loaded=true;}catch{return {available:false,state:'ledger_unavailable',model:WHISPER_677_MODEL};}const state=exhausted(used)?'quota_exhausted':used.blocked?'ledger_unavailable':used.neurons+WHISPER_677_RESERVE>FREE_DAILY_NEURONS?'local_admission_blocked':'ready';return {available:state==='ready',state,model:WHISPER_677_MODEL,liveInferenceVerified:false};},
  async transcribe(b,identity,auth=async()=>true){
   const input=whisperWav677(b);
   if(!ai||!planOk()||typeof identity!=='string'||!/^devf_[a-f0-9]{64}$/.test(identity)||!await auth())throw err('voice_free_plan_unverified');
   const d=day(now()),key=createHash('sha256').update(identity+':'+input.requestId).digest('hex');
   let lease;
   try{lease=await storage.tx(s=>{const x=row(s,d);if(x.speechOps?.includes(key))return {x,code:'request_already_processed'};if(exhausted(x))return {x,code:'provider_cf_quota_exhausted'};if(x.blocked)return {x,code:'provider_free_ledger_unavailable'};if(x.neurons+WHISPER_677_RESERVE>FREE_DAILY_NEURONS||(x.speechOps?.length??0)>=200)return {x,code:'provider_free_admission_blocked'};x.neurons+=WHISPER_677_RESERVE;(x.speechOps??=[]).push(key);s.freeModels=x;return {x};});used=lease.x;}catch{throw err('provider_free_ledger_unavailable');}
   if(lease.code)throw err(lease.code);
   if(!planOk()||day(now())!==d||!await auth())throw err('voice_free_plan_unverified');
   let data,timer;
   try{data=await Promise.race([ai.run(WHISPER_677_MODEL,{audio:input.audio,task:'transcribe',language:'tr',vad_filter:true}),new Promise((_,reject)=>{timer=setTimeout(()=>reject(Error('timeout')),30000);})]);}
   catch(e){const code=failure(e);if(code==='provider_cf_quota_exhausted'){try{used=await storage.tx(s=>{const at=day(now()),x=row(s,at);if(at===d){x.accountExhausted=true;s.freeModels=x;}return x;});}catch{throw err('provider_free_ledger_unavailable');}}throw err(code);}
   finally{clearTimeout(timer);}
   const model=data?.model??data?.result?.model;if(model!==undefined&&model!==WHISPER_677_MODEL&&model!=='whisper-large-v3-turbo')throw err('provider_model_unavailable');
   const text=(data?.text??data?.result?.text);if(typeof text!=='string'||!text.trim()||text.length>4000||secret.test(text))throw err('voice_response_invalid');
   // No independently reported invoice receipt for audio: retain the entire bound, never conflate it with confirmed chat quota.
   if(!await auth())throw err('owner_auth_required');
   return {text:text.trim(),model:WHISPER_677_MODEL,free:true};
  },
  async chatAdmission(){if(!ai||!planOk())return {state:'plan_unverified'};try{used=row(await storage.read(),day(now()));loaded=true;}catch{return {state:'ledger_unavailable'};}if(exhausted(used))return {state:'exhausted'};if(used.blocked)return {state:'ledger_unavailable'};const id=Object.keys(FREE_MODELS).find(k=>used.neurons+bound(FREE_MODELS[k],FREE_MODELS[k].limit.chat)<=FREE_DAILY_NEURONS);return id?{state:'ready',id}:{state:'local_admission_blocked'};},

  usage:()=>({used:used.day===day(now())?used.neurons:0,limit:FREE_DAILY_NEURONS,planVerified:planOk(),confirmed:used.day===day(now())?(used.confirmed??0):0,exhausted:used.day===day(now())&&exhausted(used),scope:"owner_local_admission",accountUsageVerified:false}),
  async call(id,ctx,_limit){
   const chat=ctx.role==='chat',m=FREE_MODELS[id];if(!m)throw err('provider_not_configured');
   const payload=JSON.stringify(ctx);if(secret.test(payload)||Buffer.byteLength(payload)>MAX_BYTES)throw err('input_too_large_or_secret');
   const prior=chat&&Array.isArray(ctx.history)?ctx.history.filter(x=>['user','assistant'].includes(x?.role)&&typeof x.content==='string'&&x.content.trim()).map(x=>({role:x.role,content:x.content})):[];while(prior[0]?.role==='assistant')prior.shift();
   const messages=chat?[{role:'system',content:CHAT},...prior,{role:'user',content:String(ctx.prompt??'')}]:[{role:'system',content:instructions(ctx.role)},{role:'user',content:payload}];
   const text=await run(id,messages,chat?m.limit.chat:m.limit.other,chat?40000:90000);
   if(chat&&knownBadTurkishReply(text,ctx.prompt))throw err('provider_response_quality');
   return {text,data:parse(text),cost:0,estimated:false,model:m.title,provider:id};
  },
  /** A step of a connected service or a web answer: the smaller model first, the larger one when it cannot answer. */
  async ask(messages,{max=1400}={}){const text=JSON.stringify(messages);if(secret.test(text)||Buffer.byteLength(text)>90000)throw err('input_too_large_or_secret');let last=err('provider_rate_limit');for(const id of ['cf_gemma','cf_gptoss']){if(!configured(id))continue;try{return await run(id,messages,max,45000);}catch(e){last=e;}}throw last;},
  /** "Çek": one picture and a spoken question; the answer is read aloud, so markdown is removed. */
  async screen({system,history=[],question,image}){
   const prior=history.filter(x=>['user','assistant'].includes(x?.role)&&typeof x.content==='string');while(prior[0]?.role==='assistant')prior.shift();
   const text=await run('cf_gemma',[{role:'system',content:system},...prior,{role:'user',content:[{type:'image_url',image_url:{url:'data:image/jpeg;base64,'+image}},{type:'text',text:question}]}],700,30000);
   return {text:text.replace(/[*#\x60_]/g,'').replace(/\s+/g,' ').trim().slice(0,1200),model:FREE_MODELS.cf_gemma.title};
  }};
}

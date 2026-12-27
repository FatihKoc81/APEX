// Free chat models that run on the owner's own Cloudflare account (Workers AI binding "AI"): no provider key, no card.
// Workers AI gives every account 10,000 neurons a day; on the Free plan a call above that fails instead of being billed
// (developers.cloudflare.com/workers-ai/platform/pricing, read 2026-12-26). The daily stop below keeps the use under that
// line on any plan, so this file can never create a charge. Cloudflare-hosted models do not keep or train on the prompts.
import {TURKISH_CHAT_SYSTEM,knownBadTurkishReply} from '../../server/src/ownerTest/chat-dialogue.mjs';
export const FREE_DAILY_NEURONS=9000;
export const FREE_MODELS=Object.freeze({
 // Rates: neurons per million input / output tokens, from the same page.
 cf_gemma:{model:'@cf/google/gemma-4-26b-a4b-it',title:'Gemma 4',rate:[9091,27273],vision:true,params:{chat_template_kwargs:{enable_thinking:false}},limit:{chat:900,other:1800}},
 cf_gptoss:{model:'@cf/openai/gpt-oss-120b',title:'GPT-OSS 120B',rate:[31818,68182],params:{reasoning_effort:'low'},limit:{chat:1200,other:3000}}
});
const MAX_BYTES=60000,secret=/\b(?:sk-[A-Za-z0-9_-]{18,}|gh[pousr]_[A-Za-z0-9]{20,}|AKIA[A-Z0-9]{16}|AIza[0-9A-Za-z_-]{30,}|-----BEGIN [A-Z ]*PRIVATE KEY-----)/;
const day=t=>new Date(t).toISOString().slice(0,10); // the free allowance resets at 00:00 UTC
const err=code=>Object.assign(Error(code),{code,cost:0});
const CHAT=TURKISH_CHAT_SYSTEM+' Kısa ve sade yaz; istenmedikçe tablo ve uzun liste kullanma.';
function failure(e){const m=String(e?.message??e);if(/4006|neuron|daily free allocation|quota|limit exceeded/i.test(m))return 'provider_rate_limit';if(/3040|capacity|overload|429/i.test(m))return 'provider_rate_limit';if(/5007|no such model|not found|deprecated|410/i.test(m))return 'provider_model_unavailable';if(/timeout|abort/i.test(m))return 'provider_network';return 'provider_upstream';}
const parse=text=>{try{return JSON.parse(text.replace(/^\s*\x60{3}(?:json)?\s*/i,'').replace(/\s*\x60{3}\s*$/,''));}catch{return undefined;}};
/** ai: Workers AI binding (or a fixture). storage: encrypted owner store, keeps only the day's neuron count. instructions(role): system text for task roles. */
export function createFreeModels({ai,storage,now=Date.now,instructions=()=>'Kısa, doğru ve kanıta dayalı Türkçe çıktı ver. Yapmadığın işi yaptım deme.',diagnostic=v=>console.warn('[owner-test/free-model]',v)}){
 let used={day:'',neurons:0},loaded=false;
 const configured=id=>!!ai&&Object.hasOwn(FREE_MODELS,id)&&!(used.day===day(now())&&used.neurons>=FREE_DAILY_NEURONS);
 async function load(){if(loaded)return;const s=(await storage.read()).freeModels;if(s&&typeof s.day==='string'&&Number.isFinite(s.neurons))used={day:s.day,neurons:s.neurons};loaded=true;}
 async function count(neurons){const d=day(now());used=await storage.tx(s=>{const x=s.freeModels?.day===d?s.freeModels:{day:d,neurons:0};x.neurons+=Math.max(1,Math.ceil(neurons));s.freeModels=x;return x;});}
 async function run(id,messages,max,signal){
  const m=FREE_MODELS[id];if(!ai||!m)throw err('provider_not_configured');await load();if(!configured(id))throw err('provider_rate_limit');
  const bytes=Buffer.byteLength(JSON.stringify(messages));let data,timer;
  try{data=await Promise.race([ai.run(m.model,{messages,max_tokens:max,...m.params}),new Promise((_,no)=>{timer=setTimeout(()=>no(Error('timeout')),signal);})]);}
  catch(e){const code=failure(e);try{diagnostic({model:id,code});}catch{}await count(bytes*m.rate[0]/4e6);throw err(code);}
  finally{clearTimeout(timer);}
  const u=data?.usage??data?.result?.usage,i=Number.isFinite(u?.prompt_tokens)?u.prompt_tokens:bytes/3,o=Number.isFinite(u?.completion_tokens)?u.completion_tokens:max;
  await count((i*m.rate[0]+o*m.rate[1])/1e6);
  const c=(data?.choices??data?.result?.choices)?.[0]?.message?.content??data?.response??data?.result?.response;
  const text=(typeof c==='string'?c:Array.isArray(c)?c.map(x=>typeof x?.text==='string'?x.text:'').join(''):'').trim();
  if(!text||secret.test(text)){try{diagnostic({model:id,code:'provider_empty_response'});}catch{}throw err('provider_empty_response');}
  return text;
 }
 return {ids:Object.keys(FREE_MODELS),load,configured,estimate:id=>configured(id)?0:null,
  usage:()=>({used:used.day===day(now())?used.neurons:0,limit:FREE_DAILY_NEURONS}),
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

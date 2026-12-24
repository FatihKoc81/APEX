// Explicit, owner-only, free-tier Antigravity managed-agent connector.
// Does not reuse consumer/CLI credentials, chat, repo adapter or provider failover.
import {createHash,randomBytes,timingSafeEqual} from 'node:crypto';
const ROOT='https://generativelanguage.googleapis.com/v1beta/interactions';
export const ANTIGRAVITY_AGENT='antigravity-preview-09-2026', ANTIGRAVITY_MODEL='gemini-4-hydrogen';
const TOKENS=12000, DAY=86400000, MAX_DAILY=2, MAX_RECORDS=10, MAX_RUN_MS=10*60000, POLL_MS=15000, LEASE_MS=30000;
const terminal=new Set(['completed','failed','cancelled','incomplete']);
const statuses=new Set(['in_progress','requires_action','completed','failed','cancelled','incomplete','requires_continuation']);
const idRe=/^ag_[A-Za-z0-9_-]{32}$/, reqRe=/^[A-Za-z0-9_-]{16,90}$/, remoteRe=/^[A-Za-z0-9_-]{8,220}$/;
const sha=s=>createHash('sha256').update(s).digest('hex'), localId=()=> 'ag_'+randomBytes(24).toString('base64url');
const safeCode=(code)=>({status:code==='antigravity_quota'?429:code==='antigravity_auth'?503:503,body:{error:code}});
const response=(status,body)=>({status,body});
const day=t=>Math.floor(t/DAY);
const secretText=/-----BEGIN [A-Z ]*PRIVATE KEY-----|(?:AIza[A-Za-z0-9_-]{30,}|sk-[A-Za-z0-9_-]{15,}|gh[pousr]_[A-Za-z0-9_]{20,}|github_pat_[A-Za-z0-9_]{20,}|Bearer\s+[A-Za-z0-9._-]{16,})|(?:password|passwd|api[_ -]?key|secret|token|private[_ -]?key)\s*[:=]\s*\S{6,}/i;
const forbiddenTask=/(?:\b(?:git\s+push|deploy|rm\s+-rf|drop\s+table|send\s+(?:email|message)|purchase|buy|pay|publish|delete\s+(?:repo|account)|load\s+secrets|oauth|credential)\b|(?:ödeme yap|satın al|mesaj gönder|mail gönder|e-posta gönder|depo sil|hesabı sil|yayınla|yayına al|gizli anahtar|şifreyi gönder|github.*özel depo))/iu;
function config(env,now){
 const key=env.APEX_ANTIGRAVITY_API_KEY?.trim()||'',project=env.APEX_ANTIGRAVITY_FREE_PROJECT?.trim()||'',fingerprint=env.APEX_ANTIGRAVITY_FREE_KEY_SHA256?.trim()||'';
 const validKey=/^[A-Za-z0-9_-]{30,160}$/.test(key),binding=validKey&&/^[a-z][a-z0-9-]{4,40}$/.test(project)&&/^[a-f0-9]{64}$/.test(fingerprint)&&timingSafeEqual(Buffer.from(sha(key),'hex'),Buffer.from(fingerprint,'hex'));
 const checked=Number(env.APEX_ANTIGRAVITY_FREE_VERIFIED_AT_MS),until=Number(env.APEX_ANTIGRAVITY_FREE_VERIFIED_UNTIL_MS);
 const verified=!!binding&&env.APEX_ANTIGRAVITY_OWNER_REGION==='TR'&&env.APEX_ANTIGRAVITY_BILLING_DISABLED_VERIFIED==='true'&&Number.isFinite(checked)&&Number.isFinite(until)&&checked<=now&&until>now&&until-checked<=DAY;
 return {key,binding:binding?sha(project+':'+fingerprint):null,ready:env.APEX_ANTIGRAVITY_ENABLED==='true'&&verified,reason:env.APEX_ANTIGRAVITY_ENABLED!=='true'?'disabled':!validKey?'key_missing':!binding?'key_project_unverified':!verified?'free_project_unverified':'ready'};
}
async function bodyBounded(res){
 const len=Number(res.headers?.get('content-length'));if(len>512000)throw {code:'antigravity_protocol'};
 if(!res.body?.getReader)throw {code:'antigravity_protocol'};
 const r=res.body.getReader();let n=0;const data=[];
 try{for(;;){const q=await r.read();if(q.done)break;n+=q.value.byteLength;if(n>512000){await r.cancel().catch(()=>{});throw {code:'antigravity_protocol'};}data.push(Buffer.from(q.value));}}
 finally{r.releaseLock();}
 try{return JSON.parse(Buffer.concat(data).toString('utf8'));}catch{throw {code:'antigravity_protocol'};}
}
function httpCode(status){return status===429?'antigravity_quota':[401,403].includes(status)?'antigravity_auth':status===404?'antigravity_remote_not_found':status===402?'antigravity_billing_required':'antigravity_unavailable';}
function usageOf(v){const n=Number(v?.usage?.total_tokens);return Number.isSafeInteger(n)&&n>=0?n:null;}
function resultOf(v){
 // Never reveal raw tool results, thoughts, errors, input echoes, files or provider IDs.
 const text=(Array.isArray(v?.steps)?v.steps:[]).filter(s=>s?.type==='model_output').flatMap(s=>Array.isArray(s.content)?s.content:[]).filter(c=>c?.type==='text'&&typeof c.text==='string').map(c=>c.text).join('\n').slice(0,3000);
 return secretText.test(text)?'[Hassas içerik algılandı; sonuç gösterilmedi.]':text;
}
function failureOf(v){const e=Array.isArray(v?.errors)?v.errors:[];return e.some(x=>['RESOURCE_EXHAUSTED','rate_limit_exceeded','quota_exceeded','too_many_requests'].includes(x?.code)||x?.status==='RESOURCE_EXHAUSTED')?'antigravity_quota':'antigravity_failed';}
function scope(s){return s.antigravity??(s.antigravity={version:1,jobs:[],daily:null});}
const view=j=>({id:j.id,provider:'antigravity',state:j.state,createdAt:j.createdAt,updatedAt:j.updatedAt,result:j.result??'',totalTokens:j.totalTokens??null,tokenTarget:TOKENS,cancelRequested:!!j.cancelRequested,error:j.error??null});
function applyRemote(j,v,t){
 if(!v||!statuses.has(v.status)||v.id!==j.remoteId)throw {code:'antigravity_protocol'};
 if(v.agent&&v.agent!==ANTIGRAVITY_AGENT)throw {code:'antigravity_protocol'};
 if(v.model&&v.model!==ANTIGRAVITY_MODEL)throw {code:'antigravity_model_mismatch'};
 j.state=v.status;j.updatedAt=t;j.totalTokens=usageOf(v);j.error=v.status==='failed'?failureOf(v):v.status==='incomplete'?'antigravity_budget_incomplete':null;
 if(terminal.has(v.status))j.result=resultOf(v);
 if(v.status==='requires_action'||v.status==='requires_continuation')j.error='antigravity_action_not_supported';
}
export function createOwnerAntigravity({storage,env=process.env,fetchImpl=fetch,now=Date.now}){
 const tx=(fn)=>storage.tx(s=>fn(scope(s)));
 const read=()=>storage.read().then(s=>s.antigravity??{jobs:[],daily:null});
 const upstream=async(c,method,id=null,action=null,body=null)=>{
  if(!c.binding||!c.key)throw {code:'antigravity_auth'};
  if(id!==null&&!remoteRe.test(id))throw {code:'antigravity_protocol'};
  const url=ROOT+(id?'/'+encodeURIComponent(id):'')+(action==='/cancel'?action:'');
  let res;try{res=await fetchImpl(url,{method,headers:{'x-goog-api-key':c.key,'Content-Type':'application/json','Api-Revision':'2026-05-20'},redirect:'error',signal:AbortSignal.timeout(15000),...(body?{body:JSON.stringify(body)}:{})});}catch{throw {code:'antigravity_unavailable',uncertain:true};}
  if(!res.ok){const status=res.status;try{await res.body?.cancel();}catch{}throw {code:httpCode(status),uncertain:status>=500};}
  // Cancellation acknowledgement may have an empty body. GET is authoritative.
  if(action==='/cancel'){try{await res.body?.cancel();}catch{}return null;}
  return bodyBounded(res);
 };
 const status=async()=>{const c=config(env,now()),s=await read();return {provider:'antigravity',agent:ANTIGRAVITY_AGENT,model:ANTIGRAVITY_MODEL,available:c.ready,reason:c.reason,freeOnly:true,tokenTarget:TOKENS,remainingToday:Math.max(0,MAX_DAILY-(s.daily?.day===day(now())?s.daily.count:0)),googleRetentionDays:1,googleMayReview:true};};
 async function start(input){
  const t=now(),c=config(env,t);
  if(!c.ready)return response(503,{error:'antigravity_free_not_verified'});
  if(!input||Object.keys(input).some(k=>!['provider','requestId','prompt','acknowledgeGoogleStorage'].includes(k))||input.provider!=='antigravity'||!reqRe.test(input.requestId||'')||typeof input.prompt!=='string'||!input.prompt.trim()||input.prompt.length>3000)return response(400,{error:'antigravity_invalid_request'});
  if(input.acknowledgeGoogleStorage!==true)return response(400,{error:'antigravity_privacy_required'});
  const prompt=input.prompt.trim();if(secretText.test(prompt)||forbiddenTask.test(prompt))return response(400,{error:'antigravity_sensitive_or_external_task'});
  const requestHash=sha(input.requestId),digest=sha(prompt);
  const reserved=await tx(s=>{
   const same=s.jobs.find(j=>j.requestHash===requestHash);
   if(same)return {existing:same.digest===digest?view(same):null,conflict:same.digest!==digest};
   // Unknown creation can be accepted by Google even if its response was lost: no automatic resubmission.
   if(s.jobs.some(j=>!terminal.has(j.state)&&((j.state!=='unknown_start'&&j.state!=='starting')||t-j.createdAt<DAY)))return {blocked:'antigravity_active_job'};
   s.jobs=s.jobs.filter(j=>!(terminal.has(j.state)||j.state==='unknown_start'||j.state==='starting')||t-j.createdAt<DAY); // explicit 24h connector retention, documented to owner
   if(s.jobs.length>=MAX_RECORDS)return {blocked:'antigravity_history_limit'};
   if(s.daily?.day!==day(t))s.daily={day:day(t),count:0};
   if(s.daily.count>=MAX_DAILY)return {blocked:'antigravity_quota'};
   const j={id:localId(),requestHash,digest,binding:c.binding,state:'starting',createdAt:t,updatedAt:t,deadline:t+MAX_RUN_MS,lastPoll:0,totalTokens:null};
   s.daily.count++;s.jobs.unshift(j);return {id:j.id};
  });
  if(reserved.conflict)return response(409,{error:'antigravity_request_conflict'});
  if(reserved.existing)return response(200,reserved.existing);
  if(reserved.blocked)return response(reserved.blocked==='antigravity_quota'?429:409,{error:reserved.blocked});
  let answer=null,error=null;
  const current=config(env,now());
  if(!current.ready||current.binding!==c.binding)error={code:'antigravity_free_not_verified',uncertain:false};
  else try{
   answer=await upstream(c,'POST',null,null,{agent:ANTIGRAVITY_AGENT,environment:'remote',background:true,store:true,agent_config:{type:'antigravity',model:ANTIGRAVITY_MODEL,max_total_tokens:TOKENS},tools:[{type:'code_execution'}],system_instruction:'Work only on the isolated Google sandbox with non-sensitive example data. Do not contact people, send messages, access external repositories or websites, credentials, real personal records or payment services. No deployments, account modifications, spending, tool requests to APEX or changes outside this disposable sandbox. Do not install packages from the internet. Return a concise result in Turkish, clearly distinguish actual execution and verification.',input:prompt});
  }catch(e){error=e;}
  const result=await tx(s=>{
   const j=s.jobs.find(x=>x.id===reserved.id);if(!j)return null;
   if(answer&&remoteRe.test(answer.id||'')){
    j.remoteId=answer.id;
    try{applyRemote(j,answer,now());}catch(e){j.state='in_progress';j.error=e.code??'antigravity_protocol';j.cancelRequested=true;}
   }else{
    j.state=error&&!error.uncertain&&['antigravity_quota','antigravity_auth','antigravity_billing_required','antigravity_free_not_verified'].includes(error.code)?'failed':'unknown_start';
    j.error=error?.code??'antigravity_protocol';j.updatedAt=now();
   }
   return view(j);
  });
  if(!result)return response(503,{error:'antigravity_state_unavailable'});
  if(!terminal.has(result.state))scheduleMonitor();
  return response(result.state==='unknown_start'?202:result.state==='failed'?200:201,result);
 }
 async function detail(id,cancel=false,background=false){
  if(!idRe.test(id||''))return response(404,{error:'antigravity_not_found'});
  const t=now(),c=config(env,t),lease=randomBytes(12).toString('base64url');
  const claim=await tx(s=>{
   const j=s.jobs.find(x=>x.id===id);if(!j)return {missing:true};
   if(j.state==='starting'&&t-j.createdAt>LEASE_MS){j.state='unknown_start';j.error='antigravity_start_unconfirmed';j.updatedAt=t;}
   if(terminal.has(j.state)||!j.remoteId)return {value:view(j)};
   if(cancel)j.cancelRequested=true;
   if(t>=j.deadline||!c.ready)j.cancelRequested=true;
   if(!c.binding||c.binding!==j.binding){j.error='antigravity_key_changed';return {value:view(j)};}
   if(j.lease?.until>t)return {value:view(j)};
   const shouldCancel=j.cancelRequested&&!j.cancelSentAt;
   if(!shouldCancel&&t-j.lastPoll<POLL_MS)return {value:view(j)};
   // A cancellation may be issued once per accepted provider ID. Later GET proves its result.
   j.lease={id:lease,until:t+LEASE_MS};j.lastPoll=t;if(shouldCancel)j.cancelSentAt=t;
   return {remote:j.remoteId,shouldCancel};
  });
  if(claim.missing)return response(404,{error:'antigravity_not_found'});
  if(claim.value)return response(200,claim.value);
  let reply=null,error=null;
  if(claim.shouldCancel){try{await upstream(c,'POST',claim.remote,'/cancel');}catch(e){error=e;}}
  try{reply=await upstream(c,'GET',claim.remote);}catch(e){error=e;}
  const v=await tx(s=>{
   const j=s.jobs.find(x=>x.id===id);if(!j)return null;
   if(j.lease?.id!==lease)return view(j);
   delete j.lease;
   if(reply){try{applyRemote(j,reply,now());}catch(e){j.error=e.code??'antigravity_protocol';j.cancelRequested=true;}}
   else if(error){j.error=error.code??'antigravity_unavailable';j.updatedAt=now();}
   // Do not claim cancellation without Google's terminal status.
   if(j.cancelRequested&&!terminal.has(j.state)&&!j.error&&error)j.error='antigravity_cancel_unconfirmed';
   return view(j);
  });
  return v?response(200,v):response(404,{error:'antigravity_not_found'});
 }
 let timer=null,monitoring=false,stopped=false;
 async function monitor(){
  if(monitoring||stopped||!config(env,now()).binding)return;
  monitoring=true;let pending=false;
  try{
   const s=await read();for(const j of s.jobs.filter(x=>!terminal.has(x.state)&&now()-x.createdAt<DAY).slice(0,MAX_RECORDS)){
    if(j.remoteId||j.state==='starting'){const v=await detail(j.id,false,true);if(v.body&&!terminal.has(v.body.state)&&v.body.state!=='unknown_start')pending=true;}
   }
  }catch{ /* No secret or payload; explicit owner polling is still available. */ }
  finally{monitoring=false;}
  if(pending)scheduleMonitor();
 }
 function scheduleMonitor(){if(timer||stopped||!config(env,now()).binding)return;timer=setTimeout(()=>{timer=null;void monitor();},POLL_MS);timer.unref?.();}
 return {status,start,list:async()=>({jobs:(await read()).jobs.slice(0,MAX_RECORDS).map(view)}),detail,cancel:id=>detail(id,true),
  async tick(){await monitor();},
  startMonitor(){stopped=false;if(config(env,now()).binding)void monitor();},
  stopMonitor(){stopped=true;if(timer)clearTimeout(timer);timer=null;}
 };
}
// Only the existing owner gateway may mount these routes. Auth is rechecked after provider operations.
export function mountOwnerAntigravity({router,parser,ownerStore,agent}){
 const handler=fn=>async(req,res)=>{const send=(status,body)=>res.set({'Cache-Control':'no-store','X-Content-Type-Options':'nosniff'}).status(status).json(body);try{
  const token=/^Bearer (apxownertest1\.[A-Za-z0-9_-]{43})$/.exec(req.header('authorization')||'')?.[1];
  if(!token||!await ownerStore.auth(token)||!await ownerStore.sessionIdentity(token))return send(401,{error:'owner_auth_required'});
  const r=await fn(req);if(!await ownerStore.auth(token))return send(401,{error:'owner_auth_required'});return send(r?.status??200,r?.body??r);
 }catch{return send(503,{error:'antigravity_unavailable'});}};
 router.get('/owner-test/antigravity/status',handler(()=>agent.status()));
 router.get('/owner-test/antigravity/jobs',handler(()=>agent.list()));
 router.post('/owner-test/antigravity/jobs',parser,handler(req=>agent.start(req.body??{})));
 router.get('/owner-test/antigravity/jobs/:id',handler(req=>agent.detail(req.params.id)));
 router.post('/owner-test/antigravity/jobs/:id/cancel',parser,handler(req=>Object.keys(req.body??{}).length?response(400,{error:'antigravity_invalid_request'}):agent.cancel(req.params.id)));
}

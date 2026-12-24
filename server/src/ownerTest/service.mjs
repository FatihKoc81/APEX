// Framework-independent service core; real Google verification & durable store injected by mount.mjs.
import {createHash,timingSafeEqual} from 'node:crypto';
const hashMarker=s=>createHash('sha256').update('apex-owner-routing-v1:'+s).digest('hex');
const same=(a,b)=>typeof a==='string'&&typeof b==='string'&&timingSafeEqual(createHash('sha256').update(a).digest(),createHash('sha256').update(b).digest());
const MODEL_IDS=['kimi','amazon_ergo','openai','deepseek_v41','muse_ember'];
const tokenPattern=/^apxownertest1\.[A-Za-z0-9_-]{43}$/;const idPattern=/^task_[A-Za-z0-9_-]{43}$/;const noncePattern=/^[A-Za-z0-9_-]{43}$/;
const yes=(body,status=200)=>({status,body}),no=(status,error)=>({status,body:{error}});
const bounded=(v,max)=>typeof v==='string'&&v.trim().length>0&&v.length<=max;
export function createOwnerTestService({store,clientId,ownerSub,ownerEmail,verifyGoogle,adapters,media,publicChallenge,consumePublicOwnerNonce,revokeDeviceReceipts,now=Date.now}){
 if(!/^[0-9]+-[A-Za-z0-9_-]+\.apps\.googleusercontent\.com$/.test(clientId)||!/^[A-Za-z0-9_-]{6,255}$/.test(ownerSub)||!/^[^@\s]+@[^@\s]+$/.test(ownerEmail))throw Error('owner_test_identity_invalid');
 async function models(){const available=new Map((await adapters.listModels()).filter(r=>MODEL_IDS.includes(r.id)&&r.configured).map(r=>[r.id,r.model]));return MODEL_IDS.map(id=>({id,configured:available.has(id),model:available.get(id)??'',free:id==='muse_ember'&&available.get(id)==='meta/muse-ember-1.1:free'}));}
 async function invoke(provider,prompt,maxTokens){return adapters.text({provider,prompt,maxTokens});}
 function view(id,row){return{id,status:row.status,steps:row.payload.steps??[],result:row.payload.result};}
 async function runTask(token,id,prompt,allowed){const payload={prompt,steps:[]};try{if(!await store.reserveTaskCall(token,id)){await store.updateTask(token,id,payload,'failed');return;}const plan=await adapters.plan({provider:'kimi',prompt,allowed,maxSteps:4,maxTokens:2048});if(!Array.isArray(plan)||plan.length<1||plan.length>4||plan.some(x=>!x||Object.keys(x).some(k=>!['provider','prompt'].includes(k))||!allowed.includes(x.provider)||!bounded(x.prompt,2000))){await store.updateTask(token,id,payload,'failed');return;}
   for(const step of plan){if(!await store.reserveTaskCall(token,id)){await store.updateTask(token,id,payload,'failed');return;}const text=await invoke(step.provider,step.prompt,1024);if(!bounded(text,16000)){await store.updateTask(token,id,payload,'failed');return;}payload.steps.push({provider:step.provider,text});if(!await store.updateTask(token,id,payload))return;}
   if(!await store.reserveTaskCall(token,id)){await store.updateTask(token,id,payload,'failed');return;}const result=await adapters.summarize({provider:'kimi',prompt,results:payload.steps,maxTokens:2048});if(bounded(result,16000)){payload.result=result;await store.updateTask(token,id,payload,'completed');}else await store.updateTask(token,id,payload,'failed');
  }catch{await store.updateTask(token,id,payload,'failed').catch(()=>{});}}
 async function handle({method,path,token,body={},ip='unknown'}){try{
   if(method==='POST'&&path==='/owner-test/challenge'){const reservation=await store.issue(ip);if(!reservation)return no(429,'challenge_limit');if(typeof publicChallenge!=='function')return no(503,'challenge_unavailable');const nonce=await publicChallenge();return await store.bindPublicNonce(reservation,nonce)?yes({nonce,routingMarker:hashMarker(ownerSub)}):no(503,'challenge_unavailable');}
   if(method==='POST'&&path==='/owner-test/login'){
      if(!bounded(body.idToken,8192))return no(401,'owner_auth_required');let claims;try{claims=await verifyGoogle(body.idToken,clientId)}catch{return no(401,'owner_auth_required');}
      if(typeof claims?.nonce!=='string'||!noncePattern.test(claims.nonce))return no(401,'owner_auth_required');
      const owner=claims.iss==='https://accounts.google.com'&&claims.aud===clientId&&claims.email_verified===true&&same(claims.sub,ownerSub)&&same(claims.email,ownerEmail)&&typeof claims.exp==='number'&&claims.exp*1000>now();
      const scoped=await store.consume(claims.nonce,owner,body.deviceKey??null);if(!scoped)return no(403,'owner_auth_required');
      // Consume the matching public nonce too, so the owner's Google assertion cannot be replayed as a public member.
      try{if(typeof consumePublicOwnerNonce!=='function'||!await consumePublicOwnerNonce(body.idToken))throw Error('public_nonce_not_consumed');}
      catch{await store.logout(typeof scoped==='string'?scoped:scoped.token).catch(()=>{});return no(503,'owner_auth_unavailable');}
      return yes({...(typeof scoped==='string'?{token:scoped}:scoped),expiresIn:1800,capabilities:['models','text','bounded_tasks']});
   }
   if(method==='POST'&&path==='/owner-test/device/challenge'){const nonce=await store.deviceChallenge(body.deviceId);return nonce?yes({nonce}):no(401,'owner_auth_required');}
   if(method==='POST'&&path==='/owner-test/device/renew'){const v=await store.renewDevice(body.deviceId,body.nonce,body.signature);return v?.busy?no(429,'owner_renewal_limit'):v?.retry?no(409,'owner_renewal_retry'):v?yes(v):no(401,'owner_auth_required');}
   if(method==='POST'&&path==='/owner-test/device/logout'){const f=await store.revokeDevice(body.deviceId,body.nonce,body.signature);if(!f)return no(401,'owner_auth_required');if(revokeDeviceReceipts)await revokeDeviceReceipts(f);return yes({ok:true});}
   if(typeof token!=='string'||!tokenPattern.test(token)||!await store.auth(token))return no(401,'owner_auth_required');
   if(method==='POST'&&path==='/owner-test/logout'){await store.logout(token);return yes({ok:true});}
   if(method==='GET'&&path==='/owner-test/models')return yes({providers:await models(),creative:media?.capabilities().filter(x=>x.id==='image')??[]});
   if(method==='GET'&&path==='/owner-test/balances'){const rows=typeof adapters.listCredits==='function'?await adapters.listCredits():[];if(!await store.auth(token))return no(401,'owner_auth_required');return yes({balances:rows});}
   if(method==='POST'&&path==='/owner-test/media'){
      if(!media||body.kind!=='image'||!bounded(body.prompt,1500)||body.approvePaid!==true||!media.capabilities().some(x=>x.id===body.kind&&x.ready))return no(409,'media_or_cost_approval_required');
      const reservation=await store.reserve(token);if(!reservation)return no(429,'daily_or_concurrency_limit');try{const result=await media.generate(body.kind,body.prompt);if(!await store.auth(token))return no(401,'owner_auth_required');return yes(result);}finally{await store.release(token,reservation).catch(()=>{});}
   }
   if(method==='POST'&&path==='/owner-test/chat'){
      if(!MODEL_IDS.includes(body.provider)||!bounded(body.prompt,4000))return no(400,'invalid_request');const model=(await models()).find(x=>x.id===body.provider);if(!model?.configured||(!model.free&&body.approvePaid!==true))return no(409,'provider_or_cost_approval_required');
      const reservation=await store.reserve(token);if(!reservation)return no(429,'daily_or_concurrency_limit');try{const r=typeof adapters.textDetailed==='function'?await adapters.textDetailed({provider:body.provider,prompt:body.prompt,maxTokens:1024,automatic:model.free&&body.automatic===true}):{text:await invoke(body.provider,body.prompt,1024)};if(!await store.auth(token))return no(401,'owner_auth_required');return bounded(r.text,16000)?yes({text:r.text,provider:body.provider,model:r.model,fallback:r.fallback===true}):no(502,'provider_response_invalid');}catch(e){const statuses={provider_auth:502,provider_balance:402,provider_rate_limit:429,provider_model_unavailable:503,provider_upstream:503,provider_network:503,provider_empty_response:502,provider_request_rejected:502,provider_response_invalid:502,provider_not_configured:409};return Object.hasOwn(statuses,e?.code)?no(statuses[e.code],e.code):no(503,'owner_test_unavailable');}finally{await store.release(token,reservation).catch(()=>{});}
   }
   if(method==='POST'&&path==='/owner-test/tasks'){
      if(!bounded(body.prompt,4000)||body.approvePaid!==true)return no(409,'kimi_cost_approval_required');const configured=await models();if(!configured.some(x=>x.id==='kimi'&&x.configured))return no(409,'kimi_unavailable');const allowed=configured.filter(x=>x.id!=='kimi'&&x.configured).map(x=>x.id);if(!allowed.length)return no(409,'specialist_unavailable');
      const id=await store.createTask(token,body.prompt);if(!id)return no(429,'task_limit');void runTask(token,id,body.prompt,allowed);return yes({id,status:'running'},202);
   }
   const m=/^\/owner-test\/tasks\/(task_[A-Za-z0-9_-]{43})(\/cancel)?$/.exec(path);if(m&&idPattern.test(m[1])){if(method==='GET'&&!m[2]){const row=await store.readTask(token,m[1]);return row?yes(view(m[1],row)):no(404,'task_not_found');}if(method==='POST'&&m[2])return await store.cancelTask(token,m[1])?yes({ok:true}):no(404,'task_not_found');}
   return no(404,'unavailable');
  }catch{return no(503,'owner_test_unavailable');}}
 return {handle};
}

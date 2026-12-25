import {createHash,createHmac} from 'node:crypto';
const operationOk=v=>typeof v==='string'&&/^multi_[A-Za-z0-9_-]{32}:[A-Za-z0-9_-]{1,40}$/.test(v);
const roles=new Set(['analysis','research']);
const sha=v=>createHash('sha256').update(v).digest('hex');
const fail=code=>Object.assign(Error(code),{code,cost:0});
const secret=/\b(?:sk-[A-Za-z0-9_-]{18,}|gh[pousr]_[A-Za-z0-9]{20,}|AKIA[A-Z0-9]{16}|AIza[0-9A-Za-z_-]{30,}|-----BEGIN [A-Z ]*PRIVATE KEY-----)/;
export function createAntigravityAdapter({enabled=false,freePersonalConfirmed=false,baseUrl,key,fetchImpl=fetch,now=Date.now}={}){
 let base=null;try{const u=new URL(baseUrl);if(u.protocol==='https:'&&u.username===''&&u.password===''&&u.pathname==='/'&&!u.search&&!u.hash)base=u.origin;}catch{}
 const available=enabled===true&&freePersonalConfirmed===true&&!!base&&typeof key==='string'&&/^[a-f0-9]{64}$/.test(key);
 let blocked=false;
 async function request(path,body){
  const raw=JSON.stringify(body),time=String(Math.floor(now()/1000)),sig=createHmac('sha256',Buffer.from(key,'hex')).update('POST\n'+path+'\n'+time+'\n'+sha(raw)).digest('hex');
  let r;try{r=await fetchImpl(base+path,{method:'POST',headers:{'content-type':'application/json','x-apex-time':time,'x-apex-signature':sig},body:raw,redirect:'error',signal:AbortSignal.timeout(8000)});}catch{throw fail('antigravity_unavailable');}
  if(!r.ok)throw fail('antigravity_unavailable');
  const rawResponse=await r.text();if(rawResponse.length>20000)throw fail('antigravity_response_limit');
  try{return JSON.parse(rawResponse);}catch{throw fail('antigravity_response_invalid');}
 }
 async function run({operation,prompt,role,repository,commit}={}){
  if(!available||blocked||!operationOk(operation)||!roles.has(role)||typeof prompt!=='string'||!prompt.trim()||prompt.length>4000||secret.test(prompt))throw fail('antigravity_not_authorized');
  if((repository!==undefined||commit!==undefined)&&!(typeof repository==='string'&&/^FatihKoc81\/[A-Za-z0-9_.-]+$/.test(repository)&&typeof commit==='string'&&/^[a-f0-9]{40}$/.test(commit)))throw fail('antigravity_scope_invalid');
  const job={operation,prompt,role,...(repository?{repository,commit}:{})},result=await request('/v1/jobs',job);
  if(result.operation!==operation||result.digest!==sha(JSON.stringify(job)))throw fail('antigravity_response_invalid');
  if(['queued','running'].includes(result.state))throw fail('antigravity_pending');
  if(result.state==='blocked'&&['quota_exhausted','quota_unknown','authentication_required','policy_unverified'].includes(result.code)){blocked=true;throw fail('antigravity_'+result.code);}
  if(result.state==='cancelled')throw fail('antigravity_cancelled');
  if(result.state!=='completed'||typeof result.text!=='string'||!result.text.trim()||result.text.length>4000||secret.test(result.text))throw fail('antigravity_job_failed');
  return {text:result.text,estimated:false};
 }
 async function cancel(operation){if(!available||!operationOk(operation))return false;const r=await request('/v1/cancel',{operation});return r.operation===operation&&r.state==='cancelled';}
 return {get enabled(){return available&&!blocked;},run,cancel};
}

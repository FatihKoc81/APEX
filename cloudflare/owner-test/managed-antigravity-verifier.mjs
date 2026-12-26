// Dedicated exact-project read-only IAM service account. Never accepts credentials from owner app.
import {createHash,createSign} from 'node:crypto';
import {MANAGED_PROJECT} from './managed-antigravity.mjs';
const b64=v=>Buffer.from(JSON.stringify(v)).toString('base64url');
const fail=()=>Object.assign(new Error('project_verifier_unavailable'),{code:'project_verifier_unavailable'});
export function createManagedProjectVerifier({env,fetchImpl=fetch,now=Date.now}){
 const email=env.APEX_CF_TEST_MANAGED_VERIFY_SERVICE_ACCOUNT, pem=env.APEX_CF_TEST_MANAGED_VERIFY_PRIVATE_KEY, number=env.APEX_CF_TEST_MANAGED_VERIFY_PROJECT_NUMBER;
 const configured=env.APEX_CF_TEST_MANAGED_VERIFY_APPROVED==='true'&&typeof email==='string'&&email.endsWith('@'+MANAGED_PROJECT+'.iam.gserviceaccount.com')&&typeof pem==='string'&&pem.includes('BEGIN PRIVATE KEY')&&/^\d{5,24}$/.test(number??'');
 // Never fall back to another Google key, login session or user OAuth access token.
 if(!configured)return null;
 const fetchJson=async(url,opts)=>{try{const r=await fetchImpl(url,{...opts,redirect:'error',signal:AbortSignal.timeout(10000)});if(!r.ok)throw fail();const str=await r.text();if(str.length>32768)throw fail();return JSON.parse(str);}catch{throw fail();}};
 return async key=>{
  const t=now(),iat=Math.floor(t/1000),unsigned=b64({alg:'RS256',typ:'JWT'})+'.'+b64({iss:email,scope:'https://www.googleapis.com/auth/cloud-platform.read-only https://www.googleapis.com/auth/cloud-billing.readonly',aud:'https://oauth2.googleapis.com/token',iat,exp:iat+300});
  let assertion;try{assertion=unsigned+'.'+createSign('RSA-SHA256').update(unsigned).end().sign(pem).toString('base64url');}catch{throw fail();}
  const auth=await fetchJson('https://oauth2.googleapis.com/token',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams({grant_type:'urn:ietf:params:oauth:grant-type:jwt-bearer',assertion}).toString()});
  if(typeof auth.access_token!=='string'||auth.access_token.length<20||auth.token_type?.toLowerCase()!=='bearer')throw fail();
  const opts={method:'GET',headers:{Authorization:'Bearer '+auth.access_token}};
  const project=await fetchJson('https://cloudresourcemanager.googleapis.com/v1/projects/'+MANAGED_PROJECT,opts);
  if(project.projectId!==MANAGED_PROJECT||String(project.projectNumber)!==number||project.lifecycleState!=='ACTIVE')throw fail();
  const result=await fetchJson('https://apikeys.googleapis.com/v2/keys:lookupKey?keyString='+encodeURIComponent(key),opts);
  if(result.parent!==`projects/${number}/locations/global`||!new RegExp(`^projects/${number}/locations/global/keys/[A-Za-z0-9_-]{8,100}$`).test(result.name??''))throw fail();
  const billing=await fetchJson('https://cloudbilling.googleapis.com/v1/projects/'+MANAGED_PROJECT+'/billingInfo',opts);
  // Exact project's independent live billing status must be explicitly false and no linked account.
  if(billing.projectId!==MANAGED_PROJECT||billing.billingEnabled!==false||billing.billingAccountName)throw fail();
  return {projectId:MANAGED_PROJECT,source:'google-ai-studio-projects-verified-owner',tier:'free',billingDisabled:true,ownerApproved:true,verifiedAt:t,keySha256:createHash('sha256').update(key).digest('hex')};
 };
}

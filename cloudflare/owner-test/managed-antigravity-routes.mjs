import {createManagedProjectVerifier} from './managed-antigravity-verifier.mjs';
import {createManagedAntigravity} from './managed-antigravity.mjs';
const BASE='/owner-test/managed-antigravity/';
const methods=Object.freeze({status:'GET',list:'GET',verify:'POST',setup:'POST',disconnect:'POST',start:'POST',poll:'POST',cancel:'POST',artifact:'POST'});
export function isManagedAntigravityRoute(method,path){return path.startsWith(BASE)&&methods[path.slice(BASE.length)]===method;}
// Caller MUST supply actual owner-authenticated/encrypted multi-store only, never plain KV.
// `attestation` is operator-managed Worker configuration, NOT from incoming request or app.
export function buildManagedAntigravityRoutes({storage,env,now,fetchImpl}){
 const staticAttestation=()=>{try{const a=JSON.parse(env.APEX_CF_TEST_MANAGED_ANTIGRAVITY_ATTESTATION_JSON??'null');return a?.source==='google-ai-studio-projects-verified-owner'?a:null;}catch{return null;}};
 const verifier=createManagedProjectVerifier({env,now,fetchImpl}),verifierRequired=env.APEX_CF_TEST_MANAGED_VERIFY_APPROVED==='true';
 return async({method,path,body})=>{
  if(!isManagedAntigravityRoute(method,path))throw Object.assign(new Error('route_not_found'),{code:'route_not_found'});
  const name=path.slice(BASE.length), snapshot=await storage.read();
  // A configured live verifier always wins; its failure must NEVER fall back to operator observation.
  const operator=env.APEX_CF_TEST_GOOGLE_OPERATOR_TEMPORARY_INFERENCE_APPROVED==='true'?snapshot.managedAntigravity?.operatorAttestation??null:null;
  let a=verifierRequired?(verifier?snapshot.managedAntigravity?.verifiedAttestation??null:null):staticAttestation()??operator;
  const service=createManagedAntigravity({storage,enabled:env.APEX_CF_TEST_MANAGED_ANTIGRAVITY_ENABLED==='true',attestation:()=>a,now,fetchImpl});
  const refresh=async()=>{
    if(!verifier||env.APEX_CF_TEST_MANAGED_ANTIGRAVITY_ENABLED!=='true')return false;
    const before=(await storage.read()).managedAntigravity?.key;
    if(!before)return false;
    try{a=await verifier(before.value);}catch{a=null;}
    // Save only if the exact same encrypted key still exists. No cross-key attestation.
    return storage.tx(s=>{const m=s.managedAntigravity;if(!m?.key||m.key.fingerprint!==before.fingerprint){a=null;return false;}m.verifiedAttestation=a;m.lastVerificationAttempt=(now??Date.now)();return !!a;});
  };
  if(name==='status'){const t=(now??Date.now)(),m=snapshot.managedAntigravity;if(verifier&&m?.key&&(!a||t-a.verifiedAt>=23*3600000)&&t-(m.lastVerificationAttempt??0)>=5*60000)await refresh();return {json:await service.status()};}
  if(name==='list')return {json:await service.list()};
  if(name==='verify'){
    if(body?.provider!=='antigravity_managed'||body?.approved!==true)throw Object.assign(new Error('verification_not_approved'),{code:'verification_not_approved'});
    await refresh();return {json:await service.status()};
  }
  if(name==='setup'){await service.setup(body);await refresh();return {json:await service.status()};}
  if(name==='start'&&verifier){
    // A retry with existing stable operation must not submit a second provider interaction.
    if(!snapshot.managedAntigravity?.jobs?.some(j=>j.operation===body?.operation))await refresh();
  }
  if(name==='artifact'){const a=await service.artifact(body);return {binary:a.bytes,receipt:a.receipt,headers:{'Content-Type':'application/zip','Content-Disposition':'attachment; filename="sonuc.zip"','X-Content-SHA256':a.receipt.sha256,'Cache-Control':'no-store','X-Content-Type-Options':'nosniff'}};}
  return {json:await service[name](body)};
 };
}

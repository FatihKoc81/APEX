// Candidate only: no routes, no deployment, no changes to the existing owner-Test auth/store.
// This module verifies a fresh Play Google assertion and a new device proof. An authenticated
// owner-Test device must explicitly approve the exact claimed subject and key. No email-based role.
import {createHash,randomBytes,verify,timingSafeEqual} from 'node:crypto';
import {ownerDeviceKey} from '../../server/src/ownerTest/store.mjs';
import {createGoogleVerifier} from './google-verify.mjs';

const prefix='apexPlayOwnerCandidate/v1/';
const ttl=5*60_000, bindingTtl=24*60*60_000, requestTtl=30_000;
const nonce=()=>randomBytes(32).toString('base64url');
const digest=v=>createHash('sha256').update(v).digest('hex');
const validNonce=v=>typeof v==='string'&&/^[A-Za-z0-9_-]{43}$/.test(v);
const validSub=v=>typeof v==='string'&&/^[A-Za-z0-9_-]{1,255}$/.test(v);
const eq=(a,b)=>typeof a==='string'&&typeof b==='string'&&timingSafeEqual(Buffer.from(digest(a)),Buffer.from(digest(b)));
const signature=(key,bytes,sig)=>{
  if(!ownerDeviceKey(key)||typeof sig!=='string'||!/^[A-Za-z0-9_-]{70,120}$/.test(sig))return false;
  try{return verify('sha256',Buffer.from(bytes),ownerDeviceKey(key),Buffer.from(sig,'base64url'));}catch{return false;}
};
// Explicit, read-only route map. No existing privileged owner API route is accepted.
export const PLAY_OWNER_READ_SCOPES=Object.freeze(['team.read','connections.status.read','profile.read']);
const allowedScope=s=>PLAY_OWNER_READ_SCOPES.includes(s);
const challengePath=n=>prefix+'pair/'+digest(n);
const bindingPath=id=>prefix+'binding/'+digest(id);
export const playPairingProof=(phase,n,sub,key)=>['apex-play-owner-pair-v1',phase,n,sub,digest(key)].join('\n');
export const ownerApprovalProof=(action,id,subject="",fingerprint="")=>["apex-play-owner-approval-v1",action,id,subject,fingerprint].join("\n");
export const playRequestProof=(id,n,scope)=>['apex-play-owner-access-v1',id,n,scope].join('\n');

export function createPlayOwnerBindingCandidate({db,ownerSubject,allowedGoogleSubject,googleAudience,resolveOwnerDevice,ownerDeviceActive,now=Date.now,fetchImpl=fetch}){
  if(!db||typeof db.transaction!=='function'||typeof resolveOwnerDevice!=='function'||typeof ownerDeviceActive!=='function'||typeof ownerSubject!=='string'||!ownerSubject||!validSub(allowedGoogleSubject)||!/^\d+-[a-z0-9]+\.apps\.googleusercontent\.com$/.test(googleAudience??''))throw Error('play_owner_config_invalid');
  const verifyGoogle=createGoogleVerifier({now,fetchImpl});
  // The injected resolver must authenticate the existing Test session and obtain the registered
  // device public key from its server-side store, never from request JSON. The private device
  // must then sign the precise approval action; a valid bearer alone cannot approve.
  async function trustedOwner(credential,bytes,tx){
    const token=credential?.token;if(typeof token!=="string"||!/^apxownertest1\.[A-Za-z0-9_-]{43}$/.test(token))return false;
    let device;try{device=await resolveOwnerDevice(token,tx);}catch{return false;}
    return eq(device?.subject,ownerSubject)&&typeof device?.family==="string"&&/^devf_[a-f0-9]{64}$/.test(device.family)&&signature(device?.publicKey,bytes,credential?.deviceSignature)?device:null;
  }
  async function begin(publicKey){
    if(!ownerDeviceKey(publicKey))return null;
    const n=nonce(),t=now();await db.transaction(async tx=>tx.set(challengePath(n),{phase:'new',key:publicKey,exp:t+ttl}));
    return {nonce:n,expiresAt:t+ttl};
  }
  async function claim({nonce:n,idToken,deviceSignature}){
    if(!validNonce(n))return null;
    let c;try{c=await verifyGoogle(idToken,googleAudience);}catch{return null;}
    if(!validSub(c.sub)||!eq(c.sub,allowedGoogleSubject)||c.email_verified!==true||!eq(c.nonce,n)||!Number.isFinite(c.iat)||c.iat*1000<now()-ttl||c.iat*1000>now()+60_000)return null;
    return db.transaction(async tx=>{
      const path=challengePath(n),r=await tx.get(path),t=now();
      if(r?.phase!=='new'||r.exp<=t||c.exp*1000<=t||!signature(r.key,playPairingProof('claim',n,c.sub,r.key),deviceSignature))return null;
      const claimed={...r,phase:'claimed',sub:c.sub};
      tx.set(path,claimed);return {subject:c.sub,keyFingerprint:digest(r.key),expiresAt:r.exp};
    });
  }
  async function inspect({ownerCredential,nonce:n}){
    if(!validNonce(n))return null;
    return db.transaction(async tx=>{if(!await trustedOwner(ownerCredential,ownerApprovalProof("inspect",n),tx))return null;const r=await tx.get(challengePath(n));return r?.phase==='claimed'&&r.exp>now()?{subject:r.sub,keyFingerprint:digest(r.key),expiresAt:r.exp,scopes:[...PLAY_OWNER_READ_SCOPES]}:null;});
  }
  async function approve({ownerCredential,nonce:n,subject,keyFingerprint,approved}){
    if(approved!==true||!validNonce(n)||!validSub(subject)||typeof keyFingerprint!=="string"||!/^[a-f0-9]{64}$/.test(keyFingerprint))return false;
    return db.transaction(async tx=>{
      const approvingDevice=await trustedOwner(ownerCredential,ownerApprovalProof("approve",n,subject,keyFingerprint),tx);if(!approvingDevice)return false;
      const path=challengePath(n),r=await tx.get(path);
      if(r?.phase!=='claimed'||r.exp<=now()||!eq(r.sub,subject)||!eq(digest(r.key),keyFingerprint))return false;
      tx.set(path,{...r,phase:'approved',approvedBy:ownerSubject,approvedDevice:approvingDevice.family});return true;
    });
  }
  async function consume({nonce:n,idToken,deviceSignature}){
    if(!validNonce(n))return null;
    let c;try{c=await verifyGoogle(idToken,googleAudience);}catch{return null;}
    if(!validSub(c.sub)||!eq(c.sub,allowedGoogleSubject)||c.email_verified!==true||!eq(c.nonce,n)||!Number.isFinite(c.iat)||c.iat*1000<now()-ttl||c.iat*1000>now()+60_000)return null;
    return db.transaction(async tx=>{
      const path=challengePath(n),r=await tx.get(path),t=now();
      if(r?.phase!=='approved'||r.exp<=t||c.exp*1000<=t||!eq(r.approvedBy,ownerSubject)||!await ownerDeviceActive(r.approvedDevice,tx)||!eq(r.sub,c.sub)||!signature(r.key,playPairingProof('consume',n,c.sub,r.key),deviceSignature))return null;
      const id=nonce(),exp=t+bindingTtl;
      tx.set(path,{phase:'consumed',exp:r.exp});
      tx.set(bindingPath(id),{owner:ownerSubject,approvedDevice:r.approvedDevice,sub:r.sub,key:r.key,exp,revoked:false,scopes:[...PLAY_OWNER_READ_SCOPES]});
      return {bindingId:id,expiresAt:exp,scopes:[...PLAY_OWNER_READ_SCOPES]};
    });
  }
  async function requestChallenge({bindingId:id,scope}){
    if(!validNonce(id)||!allowedScope(scope))return null;
    return db.transaction(async tx=>{
      const r=await tx.get(bindingPath(id)),t=now();
      if(!r||r.revoked||r.exp<=t||!await ownerDeviceActive(r.approvedDevice,tx)||!r.scopes.includes(scope))return null;
      // One outstanding proof per binding and scope; overwritten challenges cannot be reused.
      const n=nonce(),exp=Math.min(t+requestTtl,r.exp);
      tx.set(bindingPath(id),{...r,pending:{hash:digest(n),scope,exp}});
      return {nonce:n,expiresAt:exp};
    });
  }
  async function authorizeRead({bindingId:id,nonce:n,scope,idToken,deviceSignature}){
    if(!validNonce(id)||!validNonce(n)||!allowedScope(scope))return null;
    let c;try{c=await verifyGoogle(idToken,googleAudience);}catch{return null;}
    if(!validSub(c.sub)||!eq(c.sub,allowedGoogleSubject)||c.email_verified!==true||!eq(c.nonce,n)||!Number.isFinite(c.iat)||c.iat*1000<now()-ttl||c.iat*1000>now()+60_000)return null;
    return db.transaction(async tx=>{
      const path=bindingPath(id),r=await tx.get(path),t=now(),p=r?.pending;
      if(!r||r.revoked||r.exp<=t||!await ownerDeviceActive(r.approvedDevice,tx)||c.exp*1000<=t||!eq(c.sub,r.sub)||!r.scopes.includes(scope)||!p||p.exp<=t||!eq(p.hash,digest(n))||p.scope!==scope||!signature(r.key,playRequestProof(id,n,scope),deviceSignature))return null;
      tx.set(path,{...r,pending:null});return {ownerSubject:r.owner,playSubject:r.sub,scope};
    });
  }
  // Server-internal final check before returning a scoped read. No client field grants authority.
  async function stillAuthorized({bindingId:id,principal}){
    if(!validNonce(id)||!allowedScope(principal?.scope))return false;
    return db.transaction(async tx=>{const r=await tx.get(bindingPath(id));return !!r&&!r.revoked&&r.exp>now()&&await ownerDeviceActive(r.approvedDevice,tx)&&eq(r.owner,principal.ownerSubject)&&eq(r.sub,principal.playSubject)&&r.scopes.includes(principal.scope);});
  }
  async function revoke({ownerCredential,bindingId:id}){
    if(!validNonce(id))return false;
    return db.transaction(async tx=>{if(!await trustedOwner(ownerCredential,ownerApprovalProof("revoke",id),tx))return false;const path=bindingPath(id),r=await tx.get(path);if(!r||!eq(r.owner,ownerSubject))return false;tx.set(path,{...r,revoked:true,pending:null});return true;});
  }
  return {begin,claim,inspect,approve,consume,requestChallenge,authorizeRead,stillAuthorized,revoke};
}

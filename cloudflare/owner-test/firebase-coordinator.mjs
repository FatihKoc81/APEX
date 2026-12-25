import {createHash} from 'node:crypto';
import {Buffer} from 'node:buffer';
import {createOwnerFirestore} from '../../server/src/ownerTest/firestore.mjs';
import {createIndependentFailoverStore} from './independent-failover-store.mjs';
export const ISOLATED_COORDINATOR_PROJECT='apex-isolated-test-fk26';
const uidPattern=/^[A-Za-z0-9_-]{12,128}$/,emailPattern=/^[A-Za-z0-9._+-]{3,64}@[A-Za-z0-9.-]{3,120}\.[A-Za-z]{2,15}$/;
const sha=v=>createHash('sha256').update(v).digest('hex');
export const coordinatorDoc=ownerSub=>{if(!/^[A-Za-z0-9_-]{6,255}$/.test(ownerSub??''))throw Error('owner_subject_required');return 'apexOwnerTestTasks/'+sha('apex-independent-failover-v1:'+ownerSub);};
function validatePrincipal(p){if(!p||!uidPattern.test(p.uid??'')||!emailPattern.test(p.email??''))throw Error('coordinator_principal_invalid');return p;}
// A fresh nonhuman Firebase Auth account for EACH host; no user OAuth or admin key fallback.
// Sign-in REST returns Firebase ID token over fixed TLS endpoint; Firestore validates signature and the exact UID/doc rule.
export function createIsolatedFirebaseAuth({project,apiKey,email,password,uid,fetchImpl=fetch,now=Date.now}){
 if(project!==ISOLATED_COORDINATOR_PROJECT||!/^[A-Za-z0-9_-]{25,100}$/.test(apiKey??'')||!uidPattern.test(uid??'')||!emailPattern.test(email??'')||typeof password!=='string'||password.length<43||password.length>128)throw Error('coordinator_auth_configuration');let cached=null,inflight=null;
 const readClaims=token=>{try{const p=token.split('.');if(p.length!==3||p[1].length>20000)return null;return JSON.parse(Buffer.from(p[1],'base64url').toString('utf8'));}catch{return null;}};
 const issue=async()=>{const r=await fetchImpl('https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?'+new URLSearchParams({key:apiKey}),{method:'POST',redirect:'error',signal:AbortSignal.timeout(12000),headers:{'Content-Type':'application/json'},body:JSON.stringify({email,password,returnSecureToken:true})});if(!r.ok)throw Error('coordinator_auth_unavailable');const j=await r.json(),t=now(),token=j?.idToken,c=typeof token==='string'?readClaims(token):null;if(j?.localId!==uid||!c||c.sub!==uid||c.email!==email||c.aud!==project||c.iss!=='https://securetoken.google.com/'+project||c.firebase?.sign_in_provider!=='password'||!Number.isFinite(c.exp)||c.exp*1000<=t+60000||c.exp*1000>t+3700000||typeof j.expiresIn!=='string'||!/^\d+$/.test(j.expiresIn))throw Error('coordinator_auth_identity_mismatch');const expires=Math.min(c.exp*1000,t+Number(j.expiresIn)*1000)-60000;if(expires<=t)throw Error('coordinator_auth_expired');cached={token,expires};return token;};
 return {accessToken:async()=>{if(cached?.expires>now())return cached.token;if(inflight)return inflight;inflight=issue().finally(()=>{inflight=null});return inflight;},invalidate:()=>{cached=null}};
}
// Strict one-document adapter, no read/list/delete anywhere else, even if rules are misconfigured.
export function createScopedFirebaseCoordinator({project,apiKey,email,password,uid,ownerSub,key,fetchImpl=fetch,now=Date.now}){
 const auth=createIsolatedFirebaseAuth({project,apiKey,email,password,uid,fetchImpl,now});const underlying=createOwnerFirestore({project,database:'(default)',accessToken:auth.accessToken,onAuthRejected:auth.invalidate,optimistic:true,fetchImpl});const path=coordinatorDoc(ownerSub),only=p=>{if(p!==path)throw Error('coordinator_document_scope');return p;};
 const db={get:p=>underlying.get(only(p)),transaction:fn=>underlying.transaction(async tx=>fn({get:p=>tx.get(only(p)),set:(p,data)=>{if(!data||typeof data.payload!=='string'||!(/^[a-f0-9]{64}$/.test(data.owner??''))||Object.keys(data).sort().join(',')!=='owner,payload'||data.payload.length>600000)throw Error('coordinator_document_shape');return tx.set(only(p),data);},remove:()=>{throw Error('coordinator_delete_forbidden');}}))};
 return {db,store:createIndependentFailoverStore({db,key,ownerSub}),path};
}
// Generate ONLY for verified, newly created distinct backend UIDs. Human owner email is never in rules.
// Current live project must remain deny-all until both accounts have been explicitly authorized and exact rules reviewed.
export function generateCoordinatorRules({ownerSub,cloudflare,render}){const a=validatePrincipal(cloudflare),b=validatePrincipal(render);if(a.uid===b.uid||a.email.toLowerCase()===b.email.toLowerCase())throw Error('separate_backend_principals_required');const path=coordinatorDoc(ownerSub);
 return `rules_version = '2';\nservice cloud.firestore {\n  match /databases/{database}/documents {\n    function backend() {\n      return request.auth != null && request.auth.token.firebase.sign_in_provider == 'password' && (\n        (request.auth.uid == '${a.uid}' && request.auth.token.email == '${a.email}') ||\n        (request.auth.uid == '${b.uid}' && request.auth.token.email == '${b.email}'));\n    }\n    function validRow() {\n      return request.resource.data.keys().hasOnly(['payload']) && request.resource.data.payload is string && request.resource.data.payload.size() <= 700000;\n    }\n    match /${path} {\n      allow get: if backend();\n      allow create, update: if backend() && validRow();\n      allow list, delete: if false;\n    }\n    match /{document=**} { allow read, write: if false; }\n  }\n}\n`;
}

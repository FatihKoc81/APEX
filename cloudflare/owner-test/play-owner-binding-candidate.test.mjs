import test from 'node:test';
import assert from 'node:assert/strict';
import {generateKeyPairSync,sign,randomBytes} from 'node:crypto';
import {createPlayOwnerBindingCandidate,playPairingProof,playRequestProof,ownerApprovalProof} from './play-owner-binding-candidate.mjs';
import {createOwnerStore} from '../../server/src/ownerTest/store.mjs';
import {createPlayOwnerRouteCandidate} from './play-owner-route-candidate.mjs';
const audience='123456789-fakeclient.apps.googleusercontent.com';
const ownerSubject='verified-private-fixture';
const ownerToken='apxownertest1.'+'A'.repeat(43),otherToken='apxownertest1.'+'B'.repeat(43);
const now0=1_800_000_000_000;
const google=generateKeyPairSync('rsa',{modulusLength:2048}), fake=generateKeyPairSync('rsa',{modulusLength:2048});
const jwk={...google.publicKey.export({format:'jwk'}),kid:'fixture',alg:'RS256',use:'sig'};
const b64=v=>Buffer.from(JSON.stringify(v)).toString('base64url');
function jwt(n,now,over={},key=google.privateKey){
 const claims={iss:'https://accounts.google.com',aud:audience,iat:Math.floor(now/1000),exp:Math.floor(now/1000)+300,sub:'google-sub-A',nonce:n,email_verified:true,...over};
 const body=b64({alg:'RS256',kid:'fixture'})+'.'+b64(claims);return body+'.'+sign('sha256',Buffer.from(body),key).toString('base64url');
}
function fixture(){
 let now=now0;
 const map=new Map();let queue=Promise.resolve();
 const db={transaction(fn){const out=queue.then(()=>fn({get:async k=>structuredClone(map.get(k)),set:(k,v)=>map.set(k,structuredClone(v))}));queue=out.catch(()=>{});return out;}};
 let ownerFamilyLive=true;const family='devf_'+'a'.repeat(64);
 const ownerDevice=generateKeyPairSync('ec',{namedCurve:'prime256v1'}),otherOwnerDevice=generateKeyPairSync('ec',{namedCurve:'prime256v1'});
 const pub=k=>k.publicKey.export({type:'spki',format:'der'}).toString('base64url');
 const cred=(action,n,subject='',fingerprint='',wrong=false)=>({token:wrong?otherToken:ownerToken,deviceSignature:sign('sha256',Buffer.from(ownerApprovalProof(action,n,subject,fingerprint)),wrong?otherOwnerDevice.privateKey:ownerDevice.privateKey).toString('base64url')});
 const api=createPlayOwnerBindingCandidate({db,ownerSubject,allowedGoogleSubject:'google-sub-A',googleAudience:audience,resolveOwnerDevice:async token=>token===ownerToken&&ownerFamilyLive?{subject:ownerSubject,publicKey:pub(ownerDevice),family}:token===otherToken?{subject:'other-owner',publicKey:pub(otherOwnerDevice),family:'devf_'+'b'.repeat(64)}:null,ownerDeviceActive:async f=>ownerFamilyLive&&f===family,now:()=>now,fetchImpl:async()=>new Response(JSON.stringify({keys:[jwk]}))});
 const device=generateKeyPairSync('ec',{namedCurve:'prime256v1'}),other=generateKeyPairSync('ec',{namedCurve:'prime256v1'});
 const key=device.publicKey.export({type:'spki',format:'der'}).toString('base64url');
 const sig=(value,k=device.privateKey)=>sign('sha256',Buffer.from(value),k).toString('base64url');
 const token=(n,claims={},k)=>jwt(n,now,claims,k);
 return {api,key,sig,token,other,cred,revokeFamily:()=>{ownerFamilyLive=false;},advance:t=>now+=t};
}
async function claimed(f){
 const {api,key,sig,token}=f;const {nonce:n}=await api.begin(key);
 const proof=sig(playPairingProof('claim',n,'google-sub-A',key));
 const result=await api.claim({nonce:n,idToken:token(n),deviceSignature:proof});
 assert.ok(result);return {n,...result};
}
async function approved(f){
 const r=await claimed(f);assert.equal(await f.api.approve({ownerCredential:f.cred("approve",r.n,r.subject,r.keyFingerprint),nonce:r.n,subject:r.subject,keyFingerprint:r.keyFingerprint,approved:true}),true);return r;
}
async function consumed(f){
 const r=await approved(f);
 const idToken=f.token(r.n),deviceSignature=f.sig(playPairingProof('consume',r.n,r.subject,f.key));
 const result=await f.api.consume({nonce:r.n,idToken,deviceSignature});assert.ok(result);return result;
}
test('Google JWT verifies signature, issuer, audience, nonce, immutable subject and fresh claims',async()=>{
 const f=fixture(),{api,key,sig,token}=f;
 const {nonce:n}=await api.begin(key),deviceSignature=sig(playPairingProof('claim',n,'google-sub-A',key));
 for(const changes of [{iss:'https://evil.example'},{aud:'wrong'},{nonce:'incorrect'},{sub:'other'},{email_verified:false},{exp:1},{iat:1}]){
  assert.equal(await api.claim({nonce:n,idToken:token(n,changes),deviceSignature}),null);
 }
 assert.equal(await api.claim({nonce:n,idToken:token(n,{},fake.privateKey),deviceSignature}),null);
 assert.equal(await api.claim({nonce:n,idToken:token(n,{sub:"other-verified-google"}),deviceSignature:sig(playPairingProof("claim",n,"other-verified-google",key))}),null);
 assert.equal(await api.claim({nonce:n,idToken:token(n),deviceSignature:sig(playPairingProof('claim',n,'google-sub-A',key),f.other.privateKey)}),null);
 assert.ok(await api.claim({nonce:n,idToken:token(n),deviceSignature}));
 assert.equal(await api.claim({nonce:n,idToken:token(n),deviceSignature}),null);
});
test('approval requires existing verified Test owner, exact subject and key, explicit affirmative consent',async()=>{
 const f=fixture(),r=await claimed(f),base={nonce:r.n,subject:r.subject,keyFingerprint:r.keyFingerprint,approved:true};
 const {api}=f;
 assert.equal(await api.inspect({ownerCredential:f.cred("inspect",r.n,"","",true),nonce:r.n}),null);
 assert.ok(await api.inspect({ownerCredential:f.cred("inspect",r.n),nonce:r.n}));
 const ownerCredential=f.cred("approve",r.n,r.subject,r.keyFingerprint);
 for(const p of [{...base,ownerCredential:f.cred("approve",r.n,r.subject,r.keyFingerprint,true)},{...base,ownerCredential:{token:ownerToken,deviceSignature:"forged"}},{...base,ownerCredential,approved:false},{...base,ownerCredential,subject:'other'},{...base,ownerCredential,keyFingerprint:'other'}]){
  assert.equal(await api.approve(p),false);
 }
 const proof=f.sig(playPairingProof('consume',r.n,r.subject,f.key));
 assert.equal(await api.consume({nonce:r.n,idToken:f.token(r.n),deviceSignature:proof}),null);
 const results=await Promise.all([api.approve({...base,ownerCredential}),api.approve({...base,ownerCredential})]);assert.deepEqual(results.sort(),[false,true]);
 const attempts=await Promise.all([api.consume({nonce:r.n,idToken:f.token(r.n),deviceSignature:proof}),api.consume({nonce:r.n,idToken:f.token(r.n),deviceSignature:proof})]);assert.equal(attempts.filter(Boolean).length,1);
});
test('expired challenge and wrong subject or device cannot consume an authorized pairing',async()=>{
 const f=fixture(),r=await approved(f),proof=f.sig(playPairingProof('consume',r.n,r.subject,f.key));
 assert.equal(await f.api.consume({nonce:r.n,idToken:f.token(r.n,{sub:'other'}),deviceSignature:proof}),null);
 assert.equal(await f.api.consume({nonce:r.n,idToken:f.token(r.n),deviceSignature:f.sig(playPairingProof('consume',r.n,r.subject,f.key),f.other.privateKey)}),null);
 f.advance(300001);assert.equal(await f.api.consume({nonce:r.n,idToken:f.token(r.n),deviceSignature:proof}),null);
});
test('access is scoped, bound to current Google principal and device, replay protected and revoked by Test owner',async()=>{
 const f=fixture(),{bindingId}=await consumed(f);const {api}=f,scope='team.read';
 assert.equal(await api.requestChallenge({bindingId,scope:'github.write'}),null);
 const {nonce:n}=await api.requestChallenge({bindingId,scope});
 const base={bindingId,nonce:n,scope,idToken:f.token(n),deviceSignature:f.sig(playRequestProof(bindingId,n,scope))};
 assert.equal(await api.authorizeRead({...base,idToken:f.token(n,{sub:'different-user'})}),null);
 assert.equal(await api.authorizeRead({...base,scope:'profile.read'}),null);
 assert.equal(await api.authorizeRead({...base,deviceSignature:f.sig(playRequestProof(bindingId,n,scope),f.other.privateKey)}),null);
 const access=await Promise.all([api.authorizeRead(base),api.authorizeRead(base)]);
 assert.equal(access.filter(Boolean).length,1);assert.equal(access.find(Boolean).playSubject,'google-sub-A');
 const fresh=await api.requestChallenge({bindingId,scope});
 assert.equal(await api.revoke({ownerCredential:f.cred("revoke",bindingId,"","",true),bindingId}),false);
 assert.equal(await api.revoke({ownerCredential:f.cred("revoke",bindingId),bindingId}),true);
 assert.equal(await api.authorizeRead({...base,nonce:fresh.nonce,idToken:f.token(fresh.nonce),deviceSignature:f.sig(playRequestProof(bindingId,fresh.nonce,scope))}),null);
 assert.equal(await api.requestChallenge({bindingId,scope}),null);
});
test('challenge expiry and replacement plus binding expiry are enforced',async()=>{
 const f=fixture(),{bindingId}=await consumed(f);const scope='profile.read';
 const a=await f.api.requestChallenge({bindingId,scope});const b=await f.api.requestChallenge({bindingId,scope});
 const attempt=n=>f.api.authorizeRead({bindingId,nonce:n,scope,idToken:f.token(n),deviceSignature:f.sig(playRequestProof(bindingId,n,scope))});
 assert.equal(await attempt(a.nonce),null);f.advance(30001);assert.equal(await attempt(b.nonce),null);
 f.advance(86400001);assert.equal(await f.api.requestChallenge({bindingId,scope}),null);
});

test('real owner store resolver rejects non-device, expired and revoked Test sessions inside a transaction',async()=>{
 let now=now0;const map=new Map();let queue=Promise.resolve();
 const db={get:async k=>structuredClone(map.get(k)),transaction(fn){const out=queue.then(()=>fn({get:async k=>structuredClone(map.get(k)),set:(k,v)=>map.set(k,structuredClone(v)),remove:k=>map.delete(k)}));queue=out.catch(()=>{});return out;}};
 const store=createOwnerStore({db,secretKey:randomBytes(32),ownerSub:ownerSubject,now:()=>now});
 const kp=generateKeyPairSync('ec',{namedCurve:'prime256v1'}),key=kp.publicKey.export({format:'der',type:'spki'}).toString('base64url');
 const resolve=token=>db.transaction(tx=>store.resolveOwnerDeviceInTransaction(token,tx));
 const legacy=await store.consume(await store.issue('legacy-fixture'),true);
 assert.equal(await resolve(legacy),null);
 const paired=await store.consume(await store.issue('paired-fixture'),true,key);
 const resolved=await resolve(paired.token);assert.equal(resolved.subject,ownerSubject);assert.equal(resolved.publicKey,key);assert.match(resolved.family,/^devf_[a-f0-9]{64}$/);
 assert.equal(await db.transaction(tx=>store.isOwnerDeviceFamilyActiveInTransaction(resolved.family,tx)),true);
 await store.logout(paired.token);assert.equal(await resolve(paired.token),null);assert.equal(await db.transaction(tx=>store.isOwnerDeviceFamilyActiveInTransaction(resolved.family,tx)),false);
 const renewed=await store.consume(await store.issue('expired-fixture'),true,key);
 now+=1800001;assert.equal(await resolve(renewed.token),null);
});

test('unmounted route gates admission, rejects arbitrary methods/scopes and returns only scoped DTO after fresh proofs',async()=>{
 const f=fixture(),{bindingId}=await consumed(f),scope='team.read';
 let reads=0;
 const router=createPlayOwnerRouteCandidate({api:f.api,admit:async req=>req.headers.get('x-fixture-admit')==='true',readViews:{
  'team.read':async()=>{reads++;return {members:[{name:'Negan fixture',role:'manager',available:true,secret:'never-return'}],rawToken:'never-return'};},
  'profile.read':async()=>({displayName:'Fixture',workspaceReady:true}),
  'connections.status.read':async()=>({connections:[]})
 }});
 const req=(path,payload,admit=true,method='POST')=>new Request('https://fixture.example/play-owner-candidate/v1/'+path,{method,headers:{'content-type':'application/json','x-fixture-admit':String(admit)},...(method==='POST'?{body:JSON.stringify(payload)}:{})});
 assert.equal((await router(req('begin',{publicKey:f.key},false))).status,429);
 assert.equal((await router(req('github/write',{}))).status,404);
 assert.equal((await router(req('begin',{},true,'GET'))).status,404);
 assert.equal((await router(req('challenge',{bindingId,scope:'github.write'}))).status,403);
 assert.equal((await router(req('begin',{publicKey:'x'.repeat(20000)}))).status,400);
 const c=await router(req('challenge',{bindingId,scope})),{result:{nonce:n}}=await c.json();
 const payload={bindingId,nonce:n,scope,idToken:f.token(n),deviceSignature:f.sig(playRequestProof(bindingId,n,scope))};
 const a=await router(req('read',payload));assert.equal(a.status,200);
 assert.deepEqual(await a.json(),{ok:true,result:{members:[{name:'Negan fixture',role:'manager',available:true}]}});
 assert.equal(reads,1);assert.equal((await router(req('read',payload))).status,403);assert.equal(reads,1);
});
test('router rechecks revocation after scoped read callback and fails closed',async()=>{
 const f=fixture(),{bindingId}=await consumed(f),scope='team.read';
 const router=createPlayOwnerRouteCandidate({api:f.api,admit:async()=>true,readViews:{
  'team.read':async()=>{await f.api.revoke({bindingId,ownerCredential:f.cred('revoke',bindingId)});return {members:[{name:'private'}]};},
  'profile.read':async()=>({}),'connections.status.read':async()=>({})
 }});
 const {nonce:n}=await f.api.requestChallenge({bindingId,scope});
 const req=new Request('https://fixture.example/play-owner-candidate/v1/read',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({bindingId,nonce:n,scope,idToken:f.token(n),deviceSignature:f.sig(playRequestProof(bindingId,n,scope))})});
 const r=await router(req);assert.equal(r.status,403);assert.equal(JSON.stringify(await r.json()).includes('private'),false);
});

test('revoking the approving Test device family invalidates its derived Play grant',async()=>{
 const f=fixture(),{bindingId}=await consumed(f);const scope='team.read',n=(await f.api.requestChallenge({bindingId,scope})).nonce;
 f.revokeFamily();
 assert.equal(await f.api.authorizeRead({bindingId,nonce:n,scope,idToken:f.token(n),deviceSignature:f.sig(playRequestProof(bindingId,n,scope))}),null);
 assert.equal(await f.api.requestChallenge({bindingId,scope}),null);
 const g=fixture(),r=await approved(g);g.revokeFamily();
 assert.equal(await g.api.consume({nonce:r.n,idToken:g.token(r.n),deviceSignature:g.sig(playPairingProof('consume',r.n,r.subject,g.key))}),null);
});

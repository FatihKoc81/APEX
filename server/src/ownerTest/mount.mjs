// This module is inert unless specifically mounted by reviewed owner-service branch.
// Uses packages already installed in APEX server; no credentials in source or requests from APK.
import express from 'express';
import {OAuth2Client,GoogleAuth} from 'google-auth-library';
import {readFileSync} from 'node:fs';
import {createOwnerFirestore} from './firestore.mjs';
import {createFirebaseServerAuth} from './firebase-password-auth.mjs';
import {ownerEnrollmentFallback} from './enrollment-fallback.mjs';
import {createOwnerStore,hash} from './store.mjs';
import {createOwnerMediaAdapter} from './media-adapter.mjs';
import {createOwnerTestService} from './service.mjs';
import {createResidentAdapter} from './resident-adapter.mjs';
import {createOwnerDubbingAdapter} from './dubbing-adapter.mjs';
import {createOwnerVideoAdapter} from './video-adapter.mjs';
import {ownerMediaJobsRouter} from './jobs-router.mjs';
import {gh,ghJson,streamArtifactFile} from '../dubbing.js';
import {githubToken} from '../githubAuth.js';
import {hkdfSync} from 'node:crypto';
import {createOwnerSocialPreviewCache} from './social-preview-cache.mjs';
import {mountSocialStudio} from './social/mount.mjs';
export function ownerTestRouterFromEnv(providerConfigs,env=process.env){
 if(env.APEX_OWNER_TEST_GATEWAY_ENABLED!=='true'&&env.APEX_OWNER_TEST_ENROLL_ENABLED!=='true')return null;
 // Explicit separate identities, not public Play PROJECT or old legacy storage.
 const project=env.APEX_OWNER_TEST_FIRESTORE_PROJECT?.trim(),database=env.APEX_OWNER_TEST_FIRESTORE_DATABASE?.trim()||'(default)';
 const clientId=env.APEX_OWNER_TEST_GOOGLE_CLIENT_ID?.trim(),ownerSub=env.APEX_OWNER_TEST_VERIFIED_SUB?.trim(),ownerEmail=env.APEX_OWNER_TEST_VERIFIED_EMAIL?.trim();
 const key=Buffer.from(env.APEX_OWNER_TEST_DATA_KEY_B64?.trim()||'','base64');
 if(!project||!clientId||!ownerEmail||key.length!==32)throw Error('owner_test_gateway_incomplete');
 const mode=env.APEX_OWNER_TEST_FIRESTORE_AUTH_MODE?.trim()||'service-account';
 let auth;
 if(mode==='firebase-password'){
   if(project!=='apex-owner-test'||database!=='(default)')throw Error('owner_test_storage_identity_mismatch');
   auth=createFirebaseServerAuth({project,apiKey:env.APEX_OWNER_TEST_FIREBASE_API_KEY?.trim(),email:env.APEX_OWNER_TEST_FIREBASE_EMAIL?.trim(),password:env.APEX_OWNER_TEST_FIREBASE_PASSWORD,uid:env.APEX_OWNER_TEST_FIREBASE_UID?.trim()});
 }else if(mode==='service-account'){
   const file=env.APEX_OWNER_TEST_FIRESTORE_CREDENTIALS_FILE?.trim();if(file!=='/etc/secrets/apex-owner-test-firebase.json')throw Error('owner_test_gateway_incomplete');
   const credential=JSON.parse(readFileSync(file,'utf8'));if(credential.project_id!==project||!credential.client_email?.endsWith('@'+project+'.iam.gserviceaccount.com')||!credential.private_key?.startsWith('-----BEGIN PRIVATE KEY-----'))throw Error('owner_test_storage_identity_mismatch');
   const serviceAuth=new GoogleAuth({credentials:{client_email:credential.client_email,private_key:credential.private_key},scopes:['https://www.googleapis.com/auth/datastore']});auth={accessToken:async()=>await serviceAuth.getAccessToken()??''};
 }else throw Error('owner_test_storage_auth_mode_invalid');
 const google=new OAuth2Client();const db=createOwnerFirestore({project,database,accessToken:auth.accessToken,onAuthRejected:auth.invalidate,optimistic:mode==='firebase-password'});
 const enrollmentEnabled=env.APEX_OWNER_TEST_ENROLL_ENABLED==='true';
 if(ownerSub&&enrollmentEnabled)throw Error('owner_test_enrollment_already_configured');
 if(!ownerSub&&!enrollmentEnabled)throw Error('owner_test_verified_subject_missing');
 if(ownerSub)return makeOwnerRouter({db,key,clientId,ownerSub,ownerEmail,providerConfigs,env,google}).router;
 // A single approved deployment may recruit the subject, then lazily activate the exact same owner router.
 // The enrollment doc is immutable by route, never exposed to clients; server account rules authorize only its exact path.
 let gateway=null,loading=null;
 const enrollment=ownerEnrollmentFallback({db,clientId,approvedEmail:ownerEmail,adminChallengeHash:env.APEX_OWNER_TEST_ENROLL_CHALLENGE_SHA256?.trim(),enabled:true,publicChallenge:publicNonce,onNativeEnrollment:async({record,idToken,nonce,ip})=>{
   // The same already-verified native Google assertion can be used for the initial owner session.
   // It is independently verified again by the owner service and consumes the matching public nonce once.
   try{if(env.APEX_OWNER_TEST_GATEWAY_ENABLED!=='true')return {requiresSignIn:true};gateway=makeOwnerRouter({db,key,clientId,ownerSub:record.subject,ownerEmail,providerConfigs,env,google});const reservation=await gateway.store.issue(ip);if(!reservation||!await gateway.store.bindPublicNonce(reservation,nonce))return {requiresSignIn:true};const reply=await gateway.service.handle({method:'POST',path:'/owner-test/login',body:{idToken},ip});return reply.status===200?reply.body:{requiresSignIn:true};}catch{return {requiresSignIn:true};}
 }});
 const outer=express.Router();outer.use(enrollment);
 outer.use(async(req,res,next)=>{
   if(!req.path.startsWith('/owner-test/'))return next();
   if(env.APEX_OWNER_TEST_GATEWAY_ENABLED!=='true')return res.set('Cache-Control','no-store').status(503).json({error:'owner_test_enrollment_only'});
   try{
     if(!gateway){if(!loading)loading=(async()=>{const record=await db.get('apexOwnerTest/enrollment-v1');if(!record?.adminUsed||typeof record.subject!=='string'||!record.verifiedAt||record.routingMarker!==hash('apex-owner-routing-v1:'+record.subject))return null;return makeOwnerRouter({db,key,clientId,ownerSub:record.subject,ownerEmail,providerConfigs,env,google});})().finally(()=>{loading=null});gateway=await loading;}
     if(!gateway)return res.set('Cache-Control','no-store').status(503).json({error:'owner_test_enrollment_required'});
     return gateway.router(req,res,next);
   }catch{return res.set('Cache-Control','no-store').status(503).json({error:'owner_test_unavailable'});}
 });
 return outer;
}
async function publicNonce(){
  const response=await fetch('https://apex-play-api.onrender.com/play/auth/challenge',{method:'POST',redirect:'error',signal:AbortSignal.timeout(15000),headers:{'Content-Type':'application/json'},body:'{}'});
  if(!response.ok)throw Error('public_challenge_unavailable');const body=await response.json();if(typeof body.nonce!=='string'||!/^[A-Za-z0-9_-]{43}$/.test(body.nonce))throw Error('public_challenge_invalid');return body.nonce;
}
function makeOwnerRouter({db,key,clientId,ownerSub,ownerEmail,providerConfigs,env,google}){
 const store=createOwnerStore({db,secretKey:key,ownerSub});
 const adapters=createResidentAdapter({providerConfigs});
 const mediaBase=createOwnerMediaAdapter({providerConfigs,env,ownerHash:hash('owner-media:'+ownerSub)});
 const dubbing=createOwnerDubbingAdapter({env}),video=createOwnerVideoAdapter({env,gh,ghJson,streamArtifactFile});
 const videoReady=()=>video.configured()&&Boolean(env.DUB_GITHUB_TOKEN?.trim()||githubToken());
 const media={...mediaBase,capabilities:()=>mediaBase.capabilities().map(c=>c.id==='dubbing'?{...c,ready:dubbing.configured()}:c.id==='video'?{...c,ready:videoReady()}:c)};
 const service=createOwnerTestService({store,clientId,ownerSub,ownerEmail,adapters,media,publicChallenge:publicNonce,consumePublicOwnerNonce:async idToken=>{
  const result=await fetch('https://apex-play-api.onrender.com/play/auth/google',{method:'POST',redirect:'error',signal:AbortSignal.timeout(20000),headers:{'Content-Type':'application/json'},body:JSON.stringify({idToken})});
  if(!result.ok)return false;const reply=await result.json();const token=reply?.token;
  if(typeof token!=='string'||!/^apxplay1\.[A-Za-z0-9_-]{43}$/.test(token)||reply.account?.role!=='member'||reply.account?.review===true)return false;
  const revoked=await fetch('https://apex-play-api.onrender.com/play/auth/logout',{method:'POST',redirect:'error',signal:AbortSignal.timeout(15000),headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},body:'{}'});return revoked.ok;
 },verifyGoogle:async (idToken,audience)=>{const ticket=await google.verifyIdToken({idToken,audience});const payload=ticket.getPayload();if(!payload)throw Error('owner_test_identity_missing');return payload;}});
 const r=express.Router(),parser=express.json({limit:'16kb'});
 r.use(ownerMediaJobsRouter({store,dubbing,video:{...video,configured:videoReady}}));
 const handler=async(req,res)=>{const match=/^Bearer (apxownertest1\.[A-Za-z0-9_-]{43})$/.exec(req.header('authorization')||'');const reply=await service.handle({method:req.method,path:req.path,token:match?.[1],body:req.body??{},ip:req.ip||'unknown'});res.set({'Cache-Control':'no-store','X-Content-Type-Options':'nosniff'}).status(reply.status).json(reply.body);};
 r.post('/owner-test/challenge',parser,handler);r.post('/owner-test/login',parser,handler);r.get('/owner-test/models',handler);r.post('/owner-test/chat',parser,handler);r.post('/owner-test/media',parser,handler);r.post('/owner-test/tasks',parser,handler);r.get('/owner-test/tasks/:id',handler);r.post('/owner-test/tasks/:id/cancel',parser,handler);r.post('/owner-test/logout',parser,handler);
 const previews=createOwnerSocialPreviewCache();
 const social=mountSocialStudio({db,ownerStore:store,ownerHash:hash('owner-social:'+ownerSub),secretKey:Buffer.from(hkdfSync('sha256',key,Buffer.from('apex-owner-test'),Buffer.from('social-v1'),32)),savePreview:previews.savePreview,getPreview:previews.getPreview,env:{...env,APEX_SOCIAL_TEST_LIVE_ENABLED:'false'}});
 if(social)r.use('/owner-test/social',social);
 r.use('/owner-test',(_req,res)=>res.set('Cache-Control','no-store').status(404).json({error:'unavailable'}));
 r.use((err,req,res,next)=>{if(!req.path.startsWith('/owner-test'))return next(err);res.set('Cache-Control','no-store').status(err?.type==='entity.too.large'?413:400).json({error:'invalid_request'});});
 return {router:r,store,service};
}

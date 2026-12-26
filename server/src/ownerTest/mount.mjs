// This module is inert unless specifically mounted by reviewed owner-service branch.
// Uses packages already installed in APEX server; no credentials in source or requests from APK.
import express from 'express';
import {configureOwnerRealtime} from './realtime.mjs';
import {makeGeminiCommandIngress} from './gemini-command-ingress.mjs';
import {createOwnerMultiEngine,createEncryptedMultiStore} from './multi-engine.mjs';
import {createOwnerMultiAdapter} from './multi-adapter.mjs';
import {OAuth2Client,GoogleAuth} from 'google-auth-library';
import {readFileSync} from 'node:fs';
import {createOwnerFirestore} from './firestore.mjs';
import {createFirebaseServerAuth} from './firebase-password-auth.mjs';
import {ownerEnrollmentFallback} from './enrollment-fallback.mjs';
import {createOwnerStore,hash} from './store.mjs';
import {createOwnerMediaAdapter} from './media-adapter.mjs';
import {createOwnerTestService} from './service.mjs';
import {createResidentAdapter} from './resident-adapter.mjs';
import {hkdfSync} from 'node:crypto';
import {createOwnerSocialPreviewCache} from './social-preview-cache.mjs';
import {mountSocialStudio} from './social/mount.mjs';
import {createOwnerAntigravity,verifiedFreeGeminiKey,mountOwnerAntigravity} from './antigravity.mjs';
import {createScreenGuide,mountScreenGuide} from './screen-guide.mjs';
import {createFtvGece,mountFtvGece} from './ftv-gece.mjs';
import {createBridgeRpc,mountOwnerBridge} from './bridge.mjs';
export function ownerTestRouterFromEnv(providerConfigs,env=process.env,multiDeps={}){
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
 if(ownerSub)return makeOwnerRouter({db,key,clientId,ownerSub,ownerEmail,providerConfigs,env,google,multiDeps}).router;
 // A single approved deployment may recruit the subject, then lazily activate the exact same owner router.
 // The enrollment doc is immutable by route, never exposed to clients; server account rules authorize only its exact path.
 let gateway=null,loading=null;
 const enrollment=ownerEnrollmentFallback({db,clientId,approvedEmail:ownerEmail,adminChallengeHash:env.APEX_OWNER_TEST_ENROLL_CHALLENGE_SHA256?.trim(),enabled:true,publicChallenge:publicNonce,onNativeEnrollment:async({record,idToken,nonce,ip})=>{
   // The same already-verified native Google assertion can be used for the initial owner session.
   // It is independently verified again by the owner service and consumes the matching public nonce once.
   try{if(env.APEX_OWNER_TEST_GATEWAY_ENABLED!=='true')return {requiresSignIn:true};gateway=makeOwnerRouter({db,key,clientId,ownerSub:record.subject,ownerEmail,providerConfigs,env,google,multiDeps});const reservation=await gateway.store.issue(ip);if(!reservation||!await gateway.store.bindPublicNonce(reservation,nonce))return {requiresSignIn:true};const reply=await gateway.service.handle({method:'POST',path:'/owner-test/login',body:{idToken},ip});return reply.status===200?reply.body:{requiresSignIn:true};}catch{return {requiresSignIn:true};}
 }});
 const getGateway=async()=>{if(!gateway){if(!loading)loading=(async()=>{const record=await db.get('apexOwnerTest/enrollment-v1');if(!record?.adminUsed||typeof record.subject!=='string'||!record.verifiedAt||record.routingMarker!==hash('apex-owner-routing-v1:'+record.subject))return null;return makeOwnerRouter({db,key,clientId,ownerSub:record.subject,ownerEmail,providerConfigs,env,google,multiDeps});})().finally(()=>{loading=null});gateway=await loading;}return gateway;};
 if(env.APEX_OWNER_MULTI_ENABLED==='true'&&env.APEX_OWNER_TEST_GATEWAY_ENABLED==='true')void getGateway().catch(()=>{});
 const outer=express.Router();outer.use(enrollment);
 outer.use(async(req,res,next)=>{
   if(!req.path.startsWith('/owner-test/'))return next();
   if(env.APEX_OWNER_TEST_GATEWAY_ENABLED!=='true')return res.set('Cache-Control','no-store').status(503).json({error:'owner_test_enrollment_only'});
   try{
     await getGateway();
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
function makeOwnerRouter({db,key,clientId,ownerSub,ownerEmail,providerConfigs,env,google,multiDeps}){
 const store=createOwnerStore({db,secretKey:key,ownerSub});
 const adapters=createResidentAdapter({providerConfigs});
 const media=createOwnerMediaAdapter({providerConfigs,env,ownerHash:hash('owner-media:'+ownerSub)});
 const service=createOwnerTestService({store,clientId,ownerSub,ownerEmail,adapters,media,publicChallenge:publicNonce,revokeDeviceReceipts:async identity=>{if(multiEngine)await multiEngine.revokeNotifications(identity);},consumePublicOwnerNonce:async idToken=>{
  const result=await fetch('https://apex-play-api.onrender.com/play/auth/google',{method:'POST',redirect:'error',signal:AbortSignal.timeout(20000),headers:{'Content-Type':'application/json'},body:JSON.stringify({idToken})});
  if(!result.ok)return false;const reply=await result.json();const token=reply?.token;
  if(typeof token!=='string'||!/^apxplay1\.[A-Za-z0-9_-]{43}$/.test(token)||reply.account?.role!=='member'||reply.account?.review===true)return false;
  const revoked=await fetch('https://apex-play-api.onrender.com/play/auth/logout',{method:'POST',redirect:'error',signal:AbortSignal.timeout(15000),headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},body:'{}'});return revoked.ok;
 },verifyGoogle:async (idToken,audience)=>{const ticket=await google.verifyIdToken({idToken,audience});const payload=ticket.getPayload();if(!payload)throw Error('owner_test_identity_missing');return payload;}});
 const r=express.Router(),parser=express.json({limit:'16kb'});let multiEngine=null;
 // Always expose sanitized disabled status to the verified personal owner, never public/member.
 const antigravity=createOwnerAntigravity({storage:createEncryptedMultiStore({db,key,ownerSub}),env});
 mountOwnerAntigravity({router:r,parser,ownerStore:store,agent:antigravity});antigravity.startMonitor();
 mountFtvGece({router:r,parser:express.json({limit:'64kb'}),gece:createFtvGece({agent:antigravity,freeGeminiKey:()=>verifiedFreeGeminiKey(env)})});
 const guide=createScreenGuide({freeGeminiKey:()=>verifiedFreeGeminiKey(env)});
 mountScreenGuide({router:r,parser:express.json({limit:'1mb'}),ownerStore:store,guide});
 // APEX Test 637 and later talk to the isolated Worker; it reaches the parts that only this server has through here.
 mountOwnerBridge({router:r,run:createBridgeRpc({providerConfigs,repoAdapter:multiDeps.repoAdapter,antigravity,screen:guide})});
 if(env.APEX_OWNER_MULTI_ENABLED==='true'&&multiDeps.repoAdapter){
   const engine=multiEngine=createOwnerMultiEngine({storage:createEncryptedMultiStore({db,key,ownerSub}),adapter:createOwnerMultiAdapter({providerConfigs,freeGeminiKey:()=>verifiedFreeGeminiKey(env)}),receiptSecret:Buffer.from(hkdfSync('sha256',key,Buffer.from('apex-owner-multi'),Buffer.from(ownerSub),32)),...multiDeps,monthlyBudgetUsd:Number(env.APEX_OWNER_TEST_MONTHLY_MODEL_BUDGET_USD??0),receiptAllowed:identity=>store.familyReceiptAllowed(identity)});
   engine.start();
   // Owner gateway precedes the general HTTP logger. Report only static ingress error codes/status,
   // never requestId, user text, history, tokens, account IDs, raw upstream bodies or exception messages.
   const multiDiagnostics=(req,status,body)=>{if(req.route?.path!=='/owner-test/ingress'||status<400)return;const code=body?.error;console.warn('[owner-test/multi-ingress]',{status,code:typeof code==='string'&&/^[a-z0-9_]{1,80}$/.test(code)?code:'owner_multi_unavailable'});};
   const multiHandler=fn=>async(req,res)=>{const send=(status,body)=>{multiDiagnostics(req,status,body);return res.set('Cache-Control','no-store').status(status).json(body);};try{const match=/^Bearer (apxownertest1\.[A-Za-z0-9_-]{43})$/.exec(req.header('authorization')||'');if(!match||!await store.auth(match[1]))return send(401,{error:'owner_auth_required'});const identity=await store.sessionIdentity(match[1]);if(!identity)return send(401,{error:'owner_auth_required'});const reply=await fn(req,identity);if(!await store.auth(match[1]))return send(401,{error:'owner_auth_required'});return send(reply.status??200,reply.body??reply);}catch{return send(503,{error:'owner_multi_unavailable'});}};

   r.get('/owner-test/repositories',multiHandler(async()=>({repositories:await multiDeps.repoAdapter.catalog()})));
   r.get('/owner-test/repositories/:name/branches',multiHandler(async(req)=>/^[A-Za-z0-9._-]{1,90}$/.test(req.params.name)?{branches:await multiDeps.repoAdapter.branches('FatihKoc81/'+req.params.name)}:{status:400,body:{error:'invalid_repository'}}));
   r.post('/owner-test/ingress',parser,multiHandler((req,sessionHash)=>engine.ingress(req.body??{},sessionHash)));
   r.post('/owner-test/task-notification',parser,async(req,res)=>{try{const id=req.body?.id;if(typeof id!=='string'||!/^multi_[A-Za-z0-9_-]{32}$/.test(id))return res.set('Cache-Control','no-store').status(404).json({error:'not_found'});const v=await engine.notification(id,req.body?.receipt);return res.set('Cache-Control','no-store').status(v?200:404).json(v??{error:'not_found'});}catch{return res.set('Cache-Control','no-store').status(503).json({error:'unavailable'});}});
   r.get('/owner-test/tasks',multiHandler(req=>typeof req.query?.cursor==='string'?engine.list(req.query.cursor):engine.list()));
   r.get('/owner-test/tasks/:id/apk/:index',async(req,res)=>{try{const match=/^Bearer (apxownertest1\.[A-Za-z0-9_-]{43})$/.exec(req.header('authorization')||'');if(!match||!await store.auth(match[1]))return res.set('Cache-Control','no-store').status(401).json({error:'owner_auth_required'});const id=req.params.id,index=Number(req.params.index);if(!/^multi_[A-Za-z0-9_-]{32}$/.test(id)||!Number.isInteger(index)||index<0||index>4)return res.status(404).json({error:'not_found'});const item=await engine.apk(id,index);if(!item||!await store.auth(match[1]))return res.set('Cache-Control','no-store').status(404).json({error:'not_found'});return res.set({'Cache-Control':'no-store','X-Content-Type-Options':'nosniff','Content-Type':'application/vnd.android.package-archive','Content-Disposition':'attachment; filename="'+item.name+'"','X-APK-SHA256':item.sha256}).send(item.apk);}catch{return res.set('Cache-Control','no-store').status(503).json({error:'verified_apk_unavailable'});}});
   r.get('/owner-test/tasks/:id',async(req,res,next)=>{if(!/^multi_[A-Za-z0-9_-]{32}$/.test(req.params.id))return next();return multiHandler(async()=>{const v=await engine.detail(req.params.id);return v??{status:404,body:{error:'task_not_found'}};})(req,res);});
   r.post('/owner-test/tasks/:id/control',parser,multiHandler(async (req,sessionHash)=>{const v=await engine.control(req.params.id,req.body??{},sessionHash);return v??{status:409,body:{error:'invalid_task_control'}};}));
   r.get('/owner-test/task-settings',multiHandler(()=>engine.settings()));
   r.put('/owner-test/task-settings',parser,multiHandler(async req=>{const v=await engine.settings(req.body??{});return v??{status:400,body:{error:'invalid_settings'}};}));
 }
 const voice=configureOwnerRealtime({store,ownerHash:hash('apex-realtime:'+ownerSub),providerConfigs,env,requireCommandIngress:true,commandIngress:multiEngine?makeGeminiCommandIngress({engine:multiEngine,store,hashSession:token=>store.sessionIdentity(token)}):null});
 r.get('/owner-test/realtime/status',async(req,res)=>{const token=/^Bearer (apxownertest1\.[A-Za-z0-9_-]{43})$/.exec(req.header('authorization')||'')?.[1];res.set({'Cache-Control':'no-store','X-Content-Type-Options':'nosniff'});try{if(!token||!await store.auth(token))return res.status(401).json({error:'owner_auth_required'});return res.json(voice.status());}catch{return res.status(503).json({error:'owner_test_unavailable'});}});
 const handler=async(req,res)=>{const match=/^Bearer (apxownertest1\.[A-Za-z0-9_-]{43})$/.exec(req.header('authorization')||'');if(req.path==='/owner-test/logout'&&match&&multiEngine){try{const identity=await store.sessionIdentity(match[1]);if(identity)await multiEngine.revokeNotifications(identity);}catch{return res.set('Cache-Control','no-store').status(503).json({error:'logout_retry_required'});}}const reply=await service.handle({method:req.method,path:req.path,token:match?.[1],body:req.body??{},ip:req.ip||'unknown'});res.set({'Cache-Control':'no-store','X-Content-Type-Options':'nosniff'}).status(reply.status).json(reply.body);};
 r.post('/owner-test/device/challenge',parser,handler);r.post('/owner-test/device/renew',parser,handler);r.post('/owner-test/device/logout',parser,handler);r.post('/owner-test/challenge',parser,handler);r.post('/owner-test/login',parser,handler);r.get('/owner-test/models',handler);r.get('/owner-test/balances',handler);r.post('/owner-test/chat',parser,handler);r.post('/owner-test/media',parser,handler);r.post('/owner-test/tasks',parser,handler);r.get('/owner-test/tasks/:id',handler);r.post('/owner-test/tasks/:id/cancel',parser,handler);r.post('/owner-test/logout',parser,handler);
 const previews=createOwnerSocialPreviewCache();
 const social=mountSocialStudio({db,ownerStore:store,ownerHash:hash('owner-social:'+ownerSub),secretKey:Buffer.from(hkdfSync('sha256',key,Buffer.from('apex-owner-test'),Buffer.from('social-v1'),32)),savePreview:previews.savePreview,getPreview:previews.getPreview,env:{...env,APEX_SOCIAL_TEST_LIVE_ENABLED:'false'}});
 if(social)r.use('/owner-test/social',social);
 r.use('/owner-test',(_req,res)=>res.set('Cache-Control','no-store').status(404).json({error:'unavailable'}));
 r.use((err,req,res,next)=>{if(!req.path.startsWith('/owner-test'))return next(err);res.set('Cache-Control','no-store').status(err?.type==='entity.too.large'?413:400).json({error:'invalid_request'});});
 return {router:r,store,service};
}

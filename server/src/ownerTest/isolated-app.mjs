import express from 'express';
import {createHash,timingSafeEqual} from 'node:crypto';
import {createOwnerStore,hash} from './store.mjs';
import {createOwnerEnrollment} from './enrollment-core.mjs';
const safeEq=(a,b)=>typeof a==='string'&&typeof b==='string'&&timingSafeEqual(createHash('sha256').update(a).digest(),createHash('sha256').update(b).digest());
const LEGACY_AUDIENCE='265748255738-9mj15l6bcdtn1ua4ashbci1e7o1cinrp.apps.googleusercontent.com';
const oauth=/^[0-9]+-[A-Za-z0-9_-]+\.apps\.googleusercontent\.com$/;
export function validateIsolatedConfig(c){
 if(!/^apex-isolated-test-[a-z0-9]{3,10}$/.test(c?.project)||c.project.length>30||c.database!=='(default)'||!oauth.test(c.clientId??'')||c.clientId===LEGACY_AUDIENCE||!Array.isArray(c.deniedAudiences)||!c.deniedAudiences.includes(LEGACY_AUDIENCE)||c.deniedAudiences.includes(c.clientId)||!c.deniedAudiences.every(x=>oauth.test(x))||!/^\S+@\S+\.\S+$/.test(c.ownerEmail??'')||!Buffer.isBuffer(c.key)||c.key.length!==32||!(/^[A-Za-z0-9_-]{6,255}$/.test(c.ownerSub??'')||/^[a-f0-9]{64}$/.test(c.enrollHash??''))||c.ownerSub&&c.enrollHash)throw Error('isolated_test_configuration_invalid');return c;
}
// Narrow read-only owner catalog staging. Explicit allowlist: no legacy app, media, models, tasks,
// background worker, keepalive, Play endpoint or remote action is mounted here.
export function createIsolatedOwnerTestApp({config,db,verifyGoogle,repoCatalog,now=Date.now}){
 const c=validateIsolatedConfig(config);if(!db||typeof db.transaction!=='function'||typeof db.get!=='function'||typeof verifyGoogle!=='function'||!repoCatalog)throw Error('isolated_test_dependency_invalid');
 const app=express();app.disable('x-powered-by');app.use(express.json({limit:'12kb'}));app.use((_q,r,n)=>{r.set({'Cache-Control':'no-store','X-Content-Type-Options':'nosniff','Referrer-Policy':'no-referrer'});n();});
 const send=(r,status,body)=>r.status(status).json(body);const fail=(r,status,code)=>send(r,status,{error:code});
 const endpoint=f=>async(q,r)=>{try{return await f(q,r)}catch{return fail(r,503,'isolated_test_unavailable');}};
 let owner=c.ownerSub??null,store=owner?createOwnerStore({db,secretKey:c.key,ownerSub:owner,now}):null;const marker=sub=>hash('apex-owner-routing-v1:'+sub);
 const getStore=async()=>{if(store)return store;const saved=await db.get('apexOwnerTest/enrollment-v1');if(!saved?.adminUsed||typeof saved.subject!=='string'||!saved.verifiedAt||saved.routingMarker!==marker(saved.subject))return null;owner=saved.subject;return store=createOwnerStore({db,secretKey:c.key,ownerSub:owner,now});};
 const auth=async q=>{const s=await getStore(),m=/^Bearer (apxownertest1\.[A-Za-z0-9_-]{43})$/.exec(q.get('authorization')??'');return s&&m&&await s.auth(m[1])?{s,token:m[1]}:null;};
 const guarded=f=>endpoint(async(q,r)=>{const a=await auth(q);if(!a)return fail(r,401,'owner_auth_required');const body=await f(q,a);if(!await a.s.auth(a.token)&&q.path!=='/owner-test/logout')return fail(r,401,'owner_auth_required');return send(r,200,body);});
 app.get('/health',(_q,r)=>send(r,200,{status:'ok',service:'apex-isolated-test',catalogOnly:true}));
 if(!owner){const enroll=createOwnerEnrollment({db,clientId:c.clientId,approvedEmail:c.ownerEmail,adminChallengeHash:c.enrollHash,now,verifyGoogle});
 app.post('/owner-test/enroll/challenge',endpoint(async(q,r)=>{const nonce=await enroll.challenge(q.body?.challenge);return nonce?send(r,200,{nonce}):fail(r,403,'enrollment_denied');}));
 app.post('/owner-test/enroll/native-verify',endpoint(async(q,r)=>{const record=await enroll.finish(q.body?.idToken,q.body?.nonce);if(!record)return fail(r,403,'enrollment_denied');await getStore();return send(r,200,{ok:true,routingMarker:record.routingMarker,requiresSignIn:true});}));}
 app.post('/owner-test/challenge',endpoint(async(q,r)=>{const s=await getStore();if(!s)return fail(r,503,'owner_test_enrollment_required');const nonce=await s.issue(q.ip??'unknown');return nonce?send(r,200,{nonce,routingMarker:marker(owner)}):fail(r,429,'challenge_limit');}));
 app.post('/owner-test/login',endpoint(async(q,r)=>{const s=await getStore(),id=q.body?.idToken;if(!s||typeof id!=='string'||id.length>8192||!id)return fail(r,401,'owner_auth_required');let x;try{x=await verifyGoogle(id,c.clientId)}catch{return fail(r,401,'owner_auth_required');}if(!/^[A-Za-z0-9_-]{43}$/.test(x?.nonce??''))return fail(r,401,'owner_auth_required');const verified=x.iss==='https://accounts.google.com'&&x.aud===c.clientId&&x.email_verified===true&&safeEq(x.email,c.ownerEmail)&&safeEq(x.sub,owner)&&Number.isFinite(x.exp)&&x.exp*1000>now();const v=await s.consume(x.nonce,verified,q.body?.deviceKey??null);return v?send(r,200,{...(typeof v==='string'?{token:v}:v),expiresIn:1800,capabilities:['repository_catalog_read_only']}):fail(r,403,'owner_auth_required');}));
 app.post('/owner-test/device/challenge',endpoint(async(q,r)=>{const s=await getStore(),nonce=await s?.deviceChallenge(q.body?.deviceId);return nonce?send(r,200,{nonce}):fail(r,401,'owner_auth_required');}));
 app.post('/owner-test/device/renew',endpoint(async(q,r)=>{const s=await getStore(),v=await s?.renewDevice(q.body?.deviceId,q.body?.nonce,q.body?.signature);return v?.busy?fail(r,429,'owner_renewal_limit'):v?.retry?fail(r,409,'owner_renewal_retry'):v?send(r,200,v):fail(r,401,'owner_auth_required');}));
 app.post('/owner-test/device/logout',endpoint(async(q,r)=>{const s=await getStore(),v=await s?.revokeDevice(q.body?.deviceId,q.body?.nonce,q.body?.signature);return v?send(r,200,{ok:true}):fail(r,401,'owner_auth_required');}));
 app.post('/owner-test/logout',guarded(async(_q,a)=>({ok:await a.s.logout(a.token)})));
 app.get('/owner-test/repositories',guarded(async()=>({repositories:await repoCatalog.catalog()})));
 app.get('/owner-test/repositories/:name/branches',endpoint(async(q,r)=>{const a=await auth(q);if(!a)return fail(r,401,'owner_auth_required');if(!/^[A-Za-z0-9._-]{1,90}$/.test(q.params.name))return fail(r,400,'invalid_repository');const branches=await repoCatalog.listBranches('FatihKoc81/'+q.params.name);if(!await a.s.auth(a.token))return fail(r,401,'owner_auth_required');return send(r,200,{branches});}));
 app.use((_q,r)=>fail(r,404,'isolated_test_route_not_enabled'));app.use((_e,_q,r,_n)=>fail(r,400,'invalid_request'));return app;
}

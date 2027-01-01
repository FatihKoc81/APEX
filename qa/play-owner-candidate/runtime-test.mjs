// Real workerd SQLite runtime. Synthetic keys and Google JWKS only, no actual cloud/provider calls.
import assert from 'node:assert/strict';
import {generateKeyPairSync,sign,createHash} from 'node:crypto';
import {mkdtempSync,writeFileSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join,resolve} from 'node:path';
import {spawn,spawnSync} from 'node:child_process';
const [workerd,esbuild]=process.argv.slice(2).map(x=>resolve(x)),dir=mkdtempSync(join(tmpdir(),'apex-runtime-play-owner-'));
const bundle=join(dir,'fixture.mjs'),compile=spawnSync(esbuild,[resolve('qa/play-owner-candidate/fixture.mjs'),'--bundle','--format=esm','--platform=node','--outfile='+bundle],{stdio:'inherit'});assert.equal(compile.status,0);
const h=x=>createHash('sha256').update(x).digest('hex'),make=()=>{const {privateKey,publicKey}=generateKeyPairSync('ec',{namedCurve:'prime256v1'}),key=publicKey.export({format:'der',type:'spki'}).toString('base64url');return {key,sign:v=>sign('sha256',Buffer.from(v),privateKey).toString('base64url'),proof:(a,n,s)=>sign('sha256',Buffer.from('apex-isolated-device-pair-v1\n'+a+'\n'+n+'\n'+h(key)+(s?'\n'+h(s):'')),privateKey).toString('base64url')}};
const initial=make(),testDevice=make(),play=make(),setup='fixture_'+'a'.repeat(35),owner='paired_'+'b'.repeat(30),key=Buffer.alloc(32,5),sub='fixture-verified-play-owner',aud='123456-fixture.apps.googleusercontent.com';
const google=generateKeyPairSync('rsa',{modulusLength:2048}),b64=v=>Buffer.from(JSON.stringify(v)).toString('base64url'),jwt=(n,subject=sub)=>{const now=Math.floor(Date.now()/1000),body=b64({alg:'RS256',kid:'fixture'})+'.'+b64({iss:'https://accounts.google.com',aud,sub:subject,nonce:n,email_verified:true,iat:now,exp:now+300});return body+'.'+sign('sha256',Buffer.from(body),google.privateKey).toString('base64url');};
const vars={APEX_CF_TEST_ENABLED:'true',APEX_CF_TEST_AUTH_MODE:'paired-device',APEX_CF_TEST_KEY_B64:key.toString('base64'),APEX_CF_TEST_PAIRED_SUB:owner,APEX_CF_TEST_PAIR_SETUP_SHA256:h(setup),APEX_CF_TEST_PAIR_PUBLIC_KEY_SHA256:h(initial.key),APEX_CF_TEST_PAIR_SETUP_EXPIRES_AT:String(Date.now()+600000),APEX_CF_TEST_MONTHLY_MODEL_BUDGET_USD:'0',
 APEX_CF_PLAY_OWNER_BINDING_ENABLED:'true',APEX_CF_PLAY_OWNER_BINDING_HOST:'fixture-owner.example',APEX_CF_PLAY_OWNER_BINDING_GOOGLE_CLIENT_ID:aud,APEX_CF_PLAY_OWNER_BINDING_VERIFIED_SUB:sub,APEX_CF_FIXTURE_PLAY_GOOGLE_JWK:JSON.stringify({...google.publicKey.export({format:'jwk'}),kid:'fixture',alg:'RS256',use:'sig'})};
const config=join(dir,'wrangler.json');writeFileSync(config,JSON.stringify({name:'fixture-play-owner',main:'fixture.mjs',no_bundle:true,compatibility_date:'2026-12-25',compatibility_flags:['nodejs_compat'],vars,durable_objects:{bindings:[{name:'TEST',class_name:'Fixture'}]},migrations:[{tag:'v1',new_sqlite_classes:['Fixture']}]}));
let child,token;const url='http://127.0.0.1:8798';
async function start(){child=spawn(workerd,['serve',config,'--socket-addr','http=127.0.0.1:8798','--data-dir',join(dir,'data')],{stdio:['ignore','ignore','inherit']});for(let i=0;i<60;i++){try{const r=await fetch(url+'/health');if(r.ok)return;}catch{}await new Promise(r=>setTimeout(r,250));}throw Error('fixture_runtime_unavailable');}
async function stop(){if(!child)return;const p=child;child=null;if(p.exitCode===null){p.kill('SIGTERM');await new Promise(r=>p.once('exit',r));}}
async function req(path,method='GET',body,expected=200,auth=token){const r=await fetch(url+path,{method,headers:{...(auth?{Authorization:'Bearer '+auth}:{}),...(body?{'Content-Type':'application/json'}:{})},...(body?{body:JSON.stringify(body)}:{})});const j=await r.json();assert.equal(r.status,expected,path+' '+JSON.stringify(j).slice(0,160));return j;}
const proof=(phase,n,subject=sub)=>play.sign(['apex-play-owner-pair-v1',phase,n,subject,h(play.key)].join('\n'));
const ownerProof=(phase,id,subject='',fp='')=>testDevice.sign(['apex-play-owner-approval-v1',phase,id,subject,fp].join('\n'));
const route=(name,body,expected=200,auth=null)=>req('/play-owner-candidate/v1/'+name,'POST',body,expected,auth);
async function pair(){
 const n=(await route('begin',{publicKey:play.key})).result.nonce;
 await route('claim',{nonce:n,idToken:jwt(n,'wrong-google-sub'),deviceSignature:proof('claim',n,'wrong-google-sub')},403);
 const claimed=(await route('claim',{nonce:n,idToken:jwt(n),deviceSignature:proof('claim',n)})).result;
 assert.equal(claimed.subject,sub);assert.equal(claimed.keyFingerprint,h(play.key));
 await route('consume',{nonce:n,idToken:jwt(n),deviceSignature:proof('consume',n)},403);
 await route('inspect',{nonce:n,ownerSignature:ownerProof('inspect',n)},403);
 const info=(await route('inspect',{nonce:n,ownerSignature:ownerProof('inspect',n)},200,token)).result;
 assert.equal(info.keyFingerprint,h(play.key));
 await route('approve',{nonce:n,subject:sub,keyFingerprint:h(play.key),approved:true,ownerSignature:ownerProof('approve',n,sub,h(play.key))},200,token);
 return (await route('consume',{nonce:n,idToken:jwt(n),deviceSignature:proof('consume',n)})).result.bindingId;
}
async function read(bindingId,scope){
 const n=(await route('challenge',{bindingId,scope})).result.nonce;
 return (await route('read',{bindingId,nonce:n,scope,idToken:jwt(n),deviceSignature:play.sign(['apex-play-owner-access-v1',bindingId,n,scope].join('\n'))})).result;
}
try{
 await start();const n=(await req('/owner-test/pair/begin','POST',{setupCode:setup,publicKey:initial.key})).nonce;await req('/owner-test/pair/finish','POST',{nonce:n,signature:initial.proof('enroll',n)});const n2=(await req('/owner-test/pair/challenge','POST',{})).nonce;token=(await req('/owner-test/pair/login','POST',{nonce:n2,signature:initial.proof('login',n2,testDevice.key),sessionKey:testDevice.key})).token;
 assert.equal((await req('/health')).ownerServicesReady,true);
 const before=await req('/fixture/state');const binding=await pair();
 const rows=await read(binding,'team.read');assert.ok(rows.members.some(m=>m.role==='Yönetici'));assert.ok(rows.members.some(m=>m.name==='Depo Nöbetçisi'));
 assert.ok(Array.isArray((await read(binding,'connections.status.read')).connections));
 assert.deepEqual(await req('/fixture/state'),before,'candidate status must not modify encrypted workspace');
 await stop();await start();assert.equal((await req('/health')).ownerServicesReady,true);
 assert.equal((await read(binding,'profile.read')).workspaceReady,true);
 assert.deepEqual(await req('/fixture/state'),before,'old workspace persists unchanged across restart');
 await route('revoke',{bindingId:binding,ownerSignature:ownerProof('revoke',binding)},200,token);
 await route('challenge',{bindingId:binding,scope:'team.read'},403);
 // Existing owner APIs remain live until owner logs out. Derived grant must die with approving device family.
 const second=await pair();
 await req('/owner-test/logout','POST',{});
 await route('challenge',{bindingId:second,scope:'team.read'},403);
 console.log('PASS real workerd exact Worker681 candidate: existing paired Test auth, Google JWT + exact owner subject + device proof, explicit Test consent, SQLite scoped snapshot and restart, no workspace mutation, candidate revoke and Test family logout');
}finally{await stop();rmSync(dir,{recursive:true,force:true});}

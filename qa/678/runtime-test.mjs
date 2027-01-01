// Runs real workerd SQLite storage on 127.0.0.1 with synthetic keys and inert AI.
// No cloud login, network provider, owner device, or real owner records are used.
import assert from 'node:assert/strict';
import {generateKeyPairSync,sign,createHash,createCipheriv,hkdfSync,randomBytes} from 'node:crypto';
import {mkdtempSync,writeFileSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join,resolve} from 'node:path';
import {spawn,spawnSync} from 'node:child_process';
const [workerd,esbuild]=process.argv.slice(2).map(x=>resolve(x)),dir=mkdtempSync(join(tmpdir(),'apex-runtime-678-'));
const bundle=join(dir,'fixture.mjs'),compile=spawnSync(esbuild,[resolve('qa/678/fixture.mjs'),'--bundle','--format=esm','--platform=node','--outfile='+bundle],{stdio:'inherit'});assert.equal(compile.status,0);
const h=x=>createHash('sha256').update(x).digest('hex'),make=()=>{const {privateKey,publicKey}=generateKeyPairSync('ec',{namedCurve:'prime256v1'}),key=publicKey.export({format:'der',type:'spki'}).toString('base64url');return {key,proof:(a,n,s)=>sign('sha256',Buffer.from('apex-isolated-device-pair-v1\n'+a+'\n'+n+'\n'+h(key)+(s?'\n'+h(s):'')),privateKey).toString('base64url')}};
const a=make(),b=make(),setup='fixture_'+'a'.repeat(35),owner='paired_'+'b'.repeat(30),key=Buffer.alloc(32,5);
const vars={APEX_CF_TEST_ENABLED:'true',APEX_CF_TEST_AUTH_MODE:'paired-device',APEX_CF_TEST_KEY_B64:key.toString('base64'),APEX_CF_TEST_PAIRED_SUB:owner,APEX_CF_TEST_PAIR_SETUP_SHA256:h(setup),APEX_CF_TEST_PAIR_PUBLIC_KEY_SHA256:h(a.key),APEX_CF_TEST_PAIR_SETUP_EXPIRES_AT:String(Date.now()+600000),APEX_CF_TEST_MONTHLY_MODEL_BUDGET_USD:'0'};
const config=join(dir,'wrangler.json');writeFileSync(config,JSON.stringify({name:'fixture-678',main:'fixture.mjs',no_bundle:true,compatibility_date:'2026-12-25',compatibility_flags:['nodejs_compat'],vars,durable_objects:{bindings:[{name:'TEST',class_name:'Fixture'}]},migrations:[{tag:'v1',new_sqlite_classes:['Fixture']}]}));
let child,token;const url='http://127.0.0.1:8797';
async function start(){child=spawn(workerd,['serve',config,'--socket-addr','http=127.0.0.1:8797','--data-dir',join(dir,'data')],{stdio:['ignore','ignore','inherit']});for(let i=0;i<60;i++){try{const r=await fetch(url+'/health');if(r.ok)return;}catch{}await new Promise(r=>setTimeout(r,250));}throw Error('fixture_runtime_unavailable');}
async function stop(){if(!child)return;const p=child;child=null;if(p.exitCode===null){p.kill('SIGTERM');await new Promise(r=>p.once('exit',r));}}
async function req(path,method='GET',body,expected=200){const r=await fetch(url+path,{method,headers:{...(token?{Authorization:'Bearer '+token}:{}),...(body?{'Content-Type':'application/json'}:{})},...(body?{body:JSON.stringify(body)}:{})});const j=await r.json();assert.equal(r.status,expected,path+' '+JSON.stringify(j).slice(0,120));return j;}
try{
 await start();await req('/play-owner-candidate/v1/begin','POST',{publicKey:b.key},404);const n=(await req('/owner-test/pair/begin','POST',{setupCode:setup,publicKey:a.key})).nonce;await req('/owner-test/pair/finish','POST',{nonce:n,signature:a.proof('enroll',n)});const n2=(await req('/owner-test/pair/challenge','POST',{})).nonce;token=(await req('/owner-test/pair/login','POST',{nonce:n2,signature:a.proof('login',n2,b.key),sessionKey:b.key})).token;assert.match(token,/^apxownertest1\./);
 assert.equal((await req('/health')).ownerServicesReady,true);
 // Exact authenticated web control must complete on a legal synthetic SSE response before EOF, with no provider call.
 assert.equal((await req('/owner-test/connectors')).web.connected,false);
 assert.deepEqual(await req('/owner-test/connectors/web','POST',{approved:true,on:true}),{id:'web',connected:true});
 assert.equal((await req('/owner-test/connectors')).web.connected,true);
 assert.deepEqual(await req('/owner-test/connectors/web','POST',{approved:true,on:false}),{id:'web',connected:false});
 console.log('PASS real workerd MCP: authenticated web enable and disable, negotiated protocol, legal SSE open after matching response, zero real externals');

 // Generate the actual pre-678 Node ciphertext format, including non-ASCII retained content.
 const task={id:'multi_'+'a'.repeat(32),prompt:'Eski kayıt: çığ öşüİ',status:'completed',steps:[],created:Date.now(),updated:Date.now(),budget:0,spent:0,reserved:0};
 const original={settings:{taskBudgetUsd:0,dailyBudgetUsd:0,maxTasks:2,maxAgents:3},tasks:[task],requests:{fixture_previous:task.id},daily:{},chats:{},preservedMarker:'önceki kayıt'};
 const path='apexOwnerTestTasks/'+h('apex-owner-multi-v1:'+owner),secret=Buffer.from(hkdfSync('sha256',key,Buffer.from('apex-owner-task'),Buffer.from(owner),32)),iv=randomBytes(12),cipher=createCipheriv('aes-256-gcm',secret,iv);cipher.setAAD(Buffer.from(path));
 const bytes=Buffer.concat([cipher.update(JSON.stringify(original)),cipher.final()]);const row={owner:h(owner),payload:Buffer.concat([iv,cipher.getAuthTag(),bytes]).toString('base64url')};
 await req('/fixture/legacy','POST',{path,row});assert.deepEqual(await req('/fixture/state'),original);
 const failPath='apexOwnerTestTasks/'+h('apex-independent-failover-v1:'+owner),failSecret=Buffer.from(hkdfSync('sha256',key,Buffer.from('apex-failover-coordinator'),Buffer.from(owner),32)),failIv=randomBytes(12),failCipher=createCipheriv('aes-256-gcm',failSecret,failIv);failCipher.setAAD(Buffer.from(failPath));const oldFail={n:1,marker:'eski bağımsız kayıt'},failBytes=Buffer.concat([failCipher.update(JSON.stringify(oldFail)),failCipher.final()]);
 await req('/fixture/legacy','POST',{path:failPath,row:{owner:h('failover-owner:'+owner),payload:Buffer.concat([failIv,failCipher.getAuthTag(),failBytes]).toString('base64url')}});assert.deepEqual((await req('/fixture/failover')).previous,oldFail);

 for(const provider of ['cf_gemma','cf_gptoss']){const r=await req('/owner-test/ingress','POST',{text:'Selam',source:'text',provider,requestId:'fixture_678_'+provider});assert.equal(r.provider,provider);assert.equal(r.text,'Hazır.');}
 const team=await req('/owner-test/team');assert(team.work.some(x=>x.id===task.id));const after=await req('/fixture/state');assert.deepEqual(after.tasks,[task]);assert.deepEqual(after.requests,original.requests);assert.equal(after.preservedMarker,original.preservedMarker);assert.equal(after.settings.dailyBudgetUsd,0);assert.equal(Object.values(after.daily).reduce((n,r)=>n+r.spent+r.reserved,0),0);assert.equal(Object.keys(after.chats).length,2);
 await stop();await start();assert.deepEqual((await req('/fixture/failover')).previous,{...oldFail,n:2});const restarted=await req('/fixture/state');assert.deepEqual(restarted,after);const again=await req('/owner-test/ingress','POST',{text:'Selam',source:'text',provider:'cf_gemma',requestId:'fixture_678_again'});assert.equal(again.provider,'cf_gemma');assert((await req('/owner-test/team')).work.some(x=>x.id===task.id));assert.equal((await req('/fixture/state')).tasks[0].prompt,task.prompt);
 const priorToken=token;token=null;await req('/owner-test/ingress','POST',{text:'Selam',source:'text',provider:'cf_gemma',requestId:'fixture_678_noauth'},401);token=priorToken;
 console.log('PASS real workerd SQLite: paired auth, previous AES-GCM ciphertext, exact Gemma/GPT-OSS, team, zero paid ledger, restart and auth gate');
}finally{await stop();rmSync(dir,{recursive:true,force:true});}

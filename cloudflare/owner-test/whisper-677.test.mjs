import test from 'node:test';
import assert from 'node:assert/strict';
import {generateKeyPairSync,sign,createHash} from 'node:crypto';
import {ApexOwnerTest} from './worker.mjs';
import {createFreeModels} from './free-models.mjs';
import {memory} from './fixture-655.mjs';
import {createDurableDb} from './storage.mjs';
import {createEncryptedMultiStore} from '../../server/src/ownerTest/multi-engine.mjs';
import {WHISPER_677_MODEL,WHISPER_677_RESERVE,whisperWav677} from './whisper-677.mjs';
const now=Date.parse('2026-12-28T10:00Z'),family='devf_'+'a'.repeat(64);
function wav(seconds=1){const pcm=Buffer.alloc(seconds*32000+44);pcm.write('RIFF',0);pcm.writeUInt32LE(pcm.length-8,4);pcm.write('WAVEfmt ',8);pcm.writeUInt32LE(16,16);pcm.writeUInt16LE(1,20);pcm.writeUInt16LE(1,22);pcm.writeUInt32LE(16000,24);pcm.writeUInt32LE(32000,28);pcm.writeUInt16LE(2,32);pcm.writeUInt16LE(16,34);pcm.write('data',36);pcm.writeUInt32LE(pcm.length-44,40);return pcm.toString('base64');}
const body=(id='fixture_voice_677_one')=>({approved:true,capture:'push_to_talk',requestId:id,audio:wav()});
function ledgerFixture(ai,verified=true){const raw=memory(),storage=createEncryptedMultiStore({db:createDurableDb(raw),key:Buffer.alloc(32,6),ownerSub:'voice-677'});return {storage,free:createFreeModels({ai:{run:ai},storage,freePlanVerified:verified,now:()=>now,diagnostic:()=>{}})};}
test('Whisper only accepts bounded canonical mono PCM WAV and explicit capture permission',()=>{
 assert.equal(whisperWav677(body()).seconds,1);assert.equal(whisperWav677({...body(),audio:wav(10)}).seconds,10);
 for(const v of [{approved:false},{capture:'background'},{audio:wav(11)},{audio:'a'.repeat(50)},{requestId:'short'},{audio:wav().slice(0,-2)}])assert.throws(()=>whisperWav677({...body(),...v}),/voice_input_invalid/);
});
test('Whisper reserves 47 on shared ledger before vendor, exact Turkish model input, no duplicate, no stored transcript',async()=>{
 const count=[];const f=ledgerFixture(async(model,input)=>{count.push(model);assert.equal(model,WHISPER_677_MODEL);assert.deepEqual(Object.keys(input).sort(),['audio','language','task','vad_filter']);assert.equal(input.language,'tr');assert.equal(input.task,'transcribe');assert.equal(input.vad_filter,true);const x=(await f.storage.read()).freeModels;assert.equal(x.neurons,WHISPER_677_RESERVE);return {text:'Hazır efendim.'};});
 assert.deepEqual(await f.free.transcribe(body(),family),{text:'Hazır efendim.',model:WHISPER_677_MODEL,free:true});await assert.rejects(f.free.transcribe(body(),family),/request_already_processed/);assert.deepEqual(count,[WHISPER_677_MODEL]);const ledger=JSON.stringify((await f.storage.read()).freeModels);assert(!ledger.includes('Hazır'));assert(!ledger.includes(body().audio));assert(!ledger.includes(body().requestId));assert(!ledger.includes(family));assert.equal((await f.free.chatAdmission()).state,'ready');
});
test('shared near-cap and plan invalid fail closed with no AI; unknown receipt retains conservative debit',async()=>{
 let calls=0;const f=ledgerFixture(async()=>{calls++;throw Error('timeout');});
 await f.storage.tx(s=>{s.freeModels={day:'2026-12-28',neurons:8980,confirmed:400};});
 await assert.rejects(f.free.transcribe(body(),family),/provider_free_admission_blocked/);assert.equal(calls,0);
 await f.storage.tx(s=>{s.freeModels={day:'2026-12-28',neurons:8900};});await assert.rejects(f.free.transcribe(body(),family),/provider_network/);assert.equal(calls,1);assert.equal((await f.storage.read()).freeModels.neurons,8947);
 await assert.rejects(f.free.transcribe(body(),family),/request_already_processed/);assert.equal(calls,1);
 const no=ledgerFixture(async()=>{calls++;return {text:'Hazır'}},false);await assert.rejects(no.free.transcribe(body(),family),/voice_free_plan_unverified/);assert.equal(calls,1);
});
async function workerFixture(){const storage=memory(),setup='a'.repeat(43),h=x=>createHash('sha256').update(x).digest('hex'),make=()=>{const {privateKey,publicKey}=generateKeyPairSync('ec',{namedCurve:'prime256v1'}),key=publicKey.export({format:'der',type:'spki'}).toString('base64url');return {key,proof:(a,n,s)=>sign('sha256',Buffer.from('apex-isolated-device-pair-v1\n'+a+'\n'+n+'\n'+h(key)+(s?'\n'+h(s):'')),privateKey).toString('base64url')}};const a=make(),b=make(),cfg={APEX_CF_TEST_ENABLED:'true',APEX_CF_TEST_AUTH_MODE:'paired-device',APEX_CF_TEST_KEY_B64:Buffer.alloc(32,5).toString('base64'),APEX_CF_TEST_PAIRED_SUB:'paired_'+'b'.repeat(30),APEX_CF_TEST_PAIR_SETUP_SHA256:h(setup),APEX_CF_TEST_PAIR_PUBLIC_KEY_SHA256:h(a.key),APEX_CF_TEST_PAIR_SETUP_EXPIRES_AT:String(now+600000),APEX_CF_TEST_MONTHLY_MODEL_BUDGET_USD:'0'},calls=[];
 const fixture={now:()=>now,specialistPipeline:true,services:{},ai:{run:async(m,p)=>{calls.push({m,p});return m===WHISPER_677_MODEL?{text:'Hazır.'}:{model:m,choices:[{message:{content:'Hazır.'}}],usage:{prompt_tokens:20,completion_tokens:1}};}},verify:async()=>{throw Error('no Google')}};
 const w=new ApexOwnerTest({storage},cfg,fixture),req=async(path,method='GET',b,token)=>{const r=await w.fetch(new Request('https://fixture.invalid'+path,{method,headers:token?{Authorization:'Bearer '+token}:{},...(b?{body:JSON.stringify(b)}:{})}));return {status:r.status,body:await r.json()};};
 const n=(await req('/owner-test/pair/begin','POST',{setupCode:setup,publicKey:a.key})).body.nonce;assert.equal((await req('/owner-test/pair/finish','POST',{nonce:n,signature:a.proof('enroll',n)})).status,200);const n2=(await req('/owner-test/pair/challenge','POST',{})).body.nonce,t=(await req('/owner-test/pair/login','POST',{nonce:n2,signature:a.proof('login',n2,b.key),sessionKey:b.key})).body.token;assert(t);return {w,req,t,calls,storage,cfg,fixture};
}
test('actual paired Worker Whisper route auth/consent, no live Gemini, real request shape fixture, explicit CF bypasses failed connector store',async()=>{
 const f=await workerFixture(),status='/owner-test/whisper/status',transcribe='/owner-test/whisper/transcribe';
 assert.equal((await f.req(status)).status,401);assert.equal((await f.req(transcribe,'POST',body())).status,401);
 const s=await f.req(status,'GET',null,f.t);assert.equal(s.body.available,true);assert.equal(s.body.liveInferenceVerified,false);
 assert.equal((await f.req('/owner-test/realtime/status','GET',null,f.t)).body.enabled,false);
 assert.equal((await f.req(transcribe,'POST',{...body(),approved:false},f.t)).status,400);assert.equal(f.calls.length,0);
 assert.equal((await f.req(transcribe,'POST',body(),f.t)).body.text,'Hazır.');assert.equal(f.calls[0].m,WHISPER_677_MODEL);
 // Simulate a stale connector operation blowing up for every text request; explicit CF selection is unaffected.
 f.w.connectors.chat=async()=>{throw Error('fixture private connector failure')};
 for(const p of ['cf_gemma','cf_gptoss']){const r=await f.req('/owner-test/ingress','POST',{text:'Selam',source:'text',provider:p,requestId:'explicit_677_'+p},f.t);assert.equal(r.body.provider,p,JSON.stringify(r));}
 assert.equal(f.calls.length,3);assert.equal(f.calls[1].p.max_completion_tokens,900);assert.equal(f.calls[2].p.max_tokens,1200);assert.equal(f.calls[2].p.reasoning_effort,undefined);
 const h=await f.req('/health');assert.equal(h.body.ownerServicesReady,true);assert.equal(h.body.ownerServicesStatus,'ready');
 const broken=new ApexOwnerTest({storage:f.storage},f.cfg,{...f.fixture,bridge:{initialize:async()=>{throw Error('PRIVATE KEY SHOULD NOT APPEAR')}}});
 const r=await broken.fetch(new Request('https://fixture.invalid/health'));const j=await r.json();assert.equal(j.ownerServicesReady,false);assert.equal(j.ownerServicesStatus,'owner_service_connections_unavailable');assert(!JSON.stringify(j).includes('PRIVATE KEY'));
});

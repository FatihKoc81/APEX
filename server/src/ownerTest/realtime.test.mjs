import test from 'node:test';
import assert from 'node:assert/strict';
import {createServer} from 'node:http';
import WebSocket,{WebSocketServer} from 'ws';
import {configureOwnerRealtime,attachOwnerRealtimeUpgrade,realtimeSessionUpdate,REALTIME_MODEL,REALTIME_VOICES,REALTIME_SECONDS} from './realtime.mjs';
import {createOwnerStore} from './store.mjs';
const token='apxownertest1.'+'A'.repeat(43),options={Authorization:'Bearer '+token,'X-Apex-Voice':'Kore','X-Apex-Realtime-Consent':'yes'};
const env={APEX_OWNER_GEMINI_LIVE_ENABLED:'true',APEX_GEMINI_LIVE_FREE_VERIFIED:'true',APEX_GEMINI_LIVE_FREE_API_KEY:'synthetic-key-v-pA'};
const wait=(ws,event)=>new Promise((resolve,reject)=>{const timer=setTimeout(()=>reject(Error('socket test timeout '+event)),6000);ws.once(event,(...args)=>{clearTimeout(timer);resolve(args)})});
const listen=async(s)=>{await new Promise(r=>s.listen(0,'127.0.0.1',r));return 'ws://127.0.0.1:'+s.address().port};
test('Gemini only, Turkish selectable voices, server VAD waits one second, barge-in and quiet mic sensitivity',()=>{
 const e=realtimeSessionUpdate('Kore').setup;assert.equal(e.model,'models/'+REALTIME_MODEL);assert.equal(e.generationConfig.speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName,'Kore');assert.equal(e.generationConfig.speechConfig.languageCode,'tr-TR');assert.equal(e.realtimeInputConfig.activityHandling,'START_OF_ACTIVITY_INTERRUPTS');assert.equal(e.realtimeInputConfig.automaticActivityDetection.silenceDurationMs,1000);assert.equal(e.realtimeInputConfig.automaticActivityDetection.startOfSpeechSensitivity,'START_SENSITIVITY_HIGH');assert.ok(REALTIME_VOICES.length>=5);assert.equal(REALTIME_SECONDS,300);assert.throws(()=>realtimeSessionUpdate('cedar'));
});
test('disabled or unverified free tier, bad identity/voice/consent never reserves/connects',async()=>{
 let count=0;const store={auth:async t=>t===token,reserveGeminiVoice:async()=>{count++;return 'lease'}};
 for(const e of [{},{...env,APEX_GEMINI_LIVE_FREE_VERIFIED:'false'},{...env,APEX_GEMINI_LIVE_FREE_API_KEY:'different-key'},env]){
  const g=configureOwnerRealtime({store,env:e,connectUpstream:()=>{throw Error('no call')}});
  assert.equal(g.status().enabled,e===env);
  assert.equal(await g.authorize({headers:{authorization:'Bearer public','x-apex-voice':'Kore','x-apex-realtime-consent':'yes'}}),null);
  assert.equal(await g.authorize({headers:{authorization:'Bearer '+token,'x-apex-voice':'cedar','x-apex-realtime-consent':'yes'}}),null);
  assert.equal(await g.authorize({headers:{authorization:'Bearer '+token,'x-apex-voice':'Kore'}}),null);
  if(e!==env)assert.equal(await g.authorize({headers:{authorization:'Bearer '+token,'x-apex-voice':'Kore','x-apex-realtime-consent':'yes'}}),null);
 }
 assert.equal(count,0);
});
test('Gemini separate free lease persists, limits concurrency, six daily, logout revokes; text work remains available',async()=>{
 let clock=1e8;const db={rows:new Map(),async get(p){return this.rows.get(p)},async transaction(fn){return fn({get:p=>this.rows.get(p),set:(p,r)=>this.rows.set(p,r),remove:p=>this.rows.delete(p)})}};
 const make=()=>createOwnerStore({db,secretKey:Buffer.alloc(32),ownerSub:'fixture-owner',now:()=>clock});
 let s=make(),n=await s.issue('x'),t=await s.consume(n,true);let lease=await s.reserveGeminiVoice(t);assert.ok(lease);assert.equal(await s.geminiVoiceLease(t,lease),true);assert.equal(await s.reserveGeminiVoice(t),null);
 const text=await s.reserve(t);assert.ok(text);await s.release(t,text);assert.ok(await s.releaseGeminiVoice(t,lease));
 s=make();for(let i=1;i<6;i++){lease=await s.reserveGeminiVoice(t);assert.ok(lease);assert.equal(await s.releaseGeminiVoice(t,lease),true)}
 assert.equal(await s.reserveGeminiVoice(t),null);clock+=86400000;n=await s.issue('x');t=await s.consume(n,true);lease=await s.reserveGeminiVoice(t);assert.ok(lease);await s.logout(t);assert.equal(await s.geminiVoiceLease(t,lease),false);
});
test('actual WebSocket relays quiet microphone 16k PCM and 24k native output, server interruption, no arbitrary actions, free key only',async(t)=>{
 let providerSocket=null,received=[],released=0,reserved=0;
 const upstreamServer=createServer(),peer=new WebSocketServer({server:upstreamServer,perMessageDeflate:false}),upstreamUrl=await listen(upstreamServer);
 const store={auth:async t=>t===token,reserveGeminiVoice:async()=>{reserved++;return 'lease'},geminiVoiceLease:async()=>true,releaseGeminiVoice:async()=>{released++}};
 const g=configureOwnerRealtime({store,env,connectUpstream:key=>{assert.equal(key,env.APEX_GEMINI_LIVE_FREE_API_KEY);return new WebSocket(upstreamUrl)}});
 const server=createServer(),relay=attachOwnerRealtimeUpgrade(server,()=>g),url=await listen(server);let client;
 t.after(()=>{client?.terminate();providerSocket?.terminate();relay.close();peer.close();server.close();upstreamServer.close()});
 peer.on('connection',s=>{providerSocket=s;s.on('message',raw=>{let e=JSON.parse(raw.toString());received.push(e);if(e.setup)s.send(JSON.stringify({setupComplete:{}}))})});
 const bad=new WebSocket(url+'/owner-test/realtime/socket',{headers:{...options,Authorization:'Bearer bad'}});bad.on('error',()=>{});await wait(bad,'close');assert.equal(reserved,0);
 client=new WebSocket(url+'/owner-test/realtime/socket',{headers:options});let events=[];client.on('message',raw=>events.push(JSON.parse(raw.toString())));
 async function until(fn){for(let i=0;i<120;i++){if(fn())return;await new Promise(r=>setTimeout(r,25))}throw Error('event missing')}
 await until(()=>events.some(e=>e.type==='ready'));assert.equal(reserved,1);assert.equal(received[0].setup.model,'models/gemini-live-1');
 let pcm=Buffer.alloc(640);for(let i=0;i<pcm.length/2;i++)pcm.writeInt16LE(i%2?7:-7,i*2);client.send(pcm);await until(()=>received.some(e=>e.realtimeInput));
 assert.deepEqual(Buffer.from(received.find(e=>e.realtimeInput).realtimeInput.audio.data,'base64'),pcm);assert.equal(received.find(e=>e.realtimeInput).realtimeInput.audio.mimeType,'audio/pcm;rate=16000');
 const send=e=>providerSocket.send(JSON.stringify(e)),audio={serverContent:{modelTurn:{parts:[{inlineData:{mimeType:'audio/pcm;rate=24000',data:Buffer.alloc(4800).toString('base64')}}]}}};
 send(audio);await until(()=>events.some(e=>e.type==='audio'));send({serverContent:{interrupted:true}});await until(()=>events.some(e=>e.type==='speech_started'));let count=events.filter(e=>e.type==='audio').length;send(audio);send({serverContent:{turnComplete:true}});await until(()=>events.some(e=>e.type==='response_done'));assert.equal(events.filter(e=>e.type==='audio').length,count);
 send(audio);await until(()=>events.filter(e=>e.type==='audio').length===count+1);client.send(JSON.stringify({type:'session.update',tools:[{type:'function'}]}));await until(()=>released===1);assert.ok(!received.some(e=>e.tools));
});

test('owner integrated Gemini voice refuses unclassified standalone audio when routing is absent',async()=>{
 const g=configureOwnerRealtime({store:{auth:async()=>true},env,requireCommandIngress:true,connectUpstream:()=>{throw Error('no call')}});
 assert.equal(g.status().enabled,false);assert.equal(g.status().commandsEnabled,false);
 assert.equal(await g.authorize({headers:{authorization:'Bearer '+token,'x-apex-voice':'Kore','x-apex-realtime-consent':'yes'}}),null);
});

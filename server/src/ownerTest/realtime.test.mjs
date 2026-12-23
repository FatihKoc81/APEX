import test from 'node:test';
import assert from 'node:assert/strict';
import {createServer} from 'node:http';
import WebSocket,{WebSocketServer} from 'ws';
import {configureOwnerRealtime,attachOwnerRealtimeUpgrade,realtimeSessionUpdate,REALTIME_MODEL,REALTIME_VOICES,normalizeRealtimeUsage,usageUsd} from './realtime.mjs';
import {createOwnerStore} from './store.mjs';
const token='apxownertest1.'+'A'.repeat(43);
const options={Authorization:'Bearer '+token,'X-Apex-Voice':'cedar','X-Apex-Realtime-Consent':'yes'};
const env={APEX_OWNER_REALTIME_ENABLED:'true',APEX_OWNER_REALTIME_DAILY_SESSIONS:'1',APEX_OWNER_REALTIME_TOTAL_SESSIONS:'1'};
const providers=()=>[{id:'openai',configured:true,kind:'openai',baseUrl:'https://api.openai.com/v1',key:'fixture'}];
const wait=(ws,event)=>new Promise((resolve,reject)=>{const timer=setTimeout(()=>reject(Error('socket test timeout '+event)),6000);const fn=(...args)=>{clearTimeout(timer);resolve(args)};ws.once(event,fn)});
const listen=async(s)=>{await new Promise(r=>s.listen(0,'127.0.0.1',r));return 'ws://127.0.0.1:'+s.address().port;};
test('Realtime configuration uses current model, server semantic low wait, automatic interruption, near-field NR and controlled voice',()=>{
 const e=realtimeSessionUpdate('cedar');assert.equal(e.session.model,REALTIME_MODEL);assert.equal(e.session.audio.output.voice,'cedar');assert.ok(REALTIME_VOICES.length>=5);
 assert.deepEqual(e.session.audio.input.turn_detection,{type:'semantic_vad',eagerness:'low',create_response:true,interrupt_response:true});
 assert.deepEqual(e.session.audio.input.noise_reduction,{type:'near_field',strength:.65});
 assert.equal(e.session.audio.input.transcription,null);assert.deepEqual(e.session.tools,[]);assert.equal(e.session.max_output_tokens,512);assert.throws(()=>realtimeSessionUpdate('not-a-voice'));
});
test('disabled / invalid / unconsented owner never reserves or connects',async()=>{
 let count=0;const store={auth:async t=>t===token,reserveVoice:async()=>{count++;return 'lease'}};
 for(const e of [{},{...env,APEX_OWNER_REALTIME_TOTAL_SESSIONS:'99'},env]){
 const g=configureOwnerRealtime({store,ownerHash:'fixture',providerConfigs:providers,env:e,connectUpstream:()=>{throw Error('no call')}});
 assert.equal(await g.authorize({headers:{authorization:'Bearer public','x-apex-voice':'cedar','x-apex-realtime-consent':'yes'}}),null);
 assert.equal(await g.authorize({headers:{authorization:'Bearer '+token,'x-apex-voice':'invalid','x-apex-realtime-consent':'yes'}}),null);
 assert.equal(await g.authorize({headers:{authorization:'Bearer '+token,'x-apex-voice':'cedar'}}),null);
 if(e!==env)assert.equal(await g.authorize({headers:{authorization:'Bearer '+token,'x-apex-voice':'cedar','x-apex-realtime-consent':'yes'}}),null);
 }
 assert.equal(count,0);
});
test('persistent voice budget single concurrent session and total survives new store instances',async()=>{
 let clock=100000000;const db={rows:new Map(),async get(p){return this.rows.get(p)},async transaction(fn){return fn({get:p=>this.rows.get(p),set:(p,r)=>this.rows.set(p,r),remove:p=>this.rows.delete(p)})}};
 const make=()=>createOwnerStore({db,secretKey:Buffer.alloc(32),ownerSub:'owner-test',now:()=>clock});
 let s=make(),n=await s.issue('x'),t=await s.consume(n,true);let lease=await s.reserveVoice(t,{daily:1,total:1});assert.ok(lease);assert.equal(await s.voiceLease(t,lease),true);assert.equal(await s.reserveVoice(t,{daily:1,total:1}),null);assert.equal(await s.reserve(t),null);assert.equal(await s.recordVoiceUsage(lease,{state:'ended',knownCostUsd:.01}),true);assert.equal(await s.release(t,lease),true);assert.equal((await s.voiceTrial(t)).report.knownCostUsd,.01);
 s=make();assert.equal(await s.reserveVoice(t,{daily:1,total:1}),null);clock+=86400000;n=await s.issue('x');t=await s.consume(n,true);lease=await s.reserveVoice(t,{daily:1,total:1});assert.equal(lease,null);await s.logout(t);assert.equal(await s.voiceLease(t,'invalid'),false);
 clock+=86400000;n=await s.issue('x');t=await s.consume(n,true);assert.equal(await s.reserveVoice(t,{daily:1,total:1}),null);
});
test('real websocket relay: no early mic, owner consent, quiet PCM forwards, turns and barge-in, exact truncate, rejects arbitrary events, release',async(t)=>{
 let providerSocket=null,received=[],released=0,authorizations=0;
 const upstreamServer=createServer(),peer=new WebSocketServer({server:upstreamServer,perMessageDeflate:false});
 const upstreamUrl=await listen(upstreamServer);
 const fakeStore={auth:async t=>t===token,reserveVoice:async()=>{authorizations++;return 'fixture-lease'},voiceLease:async()=>true,release:async()=>{released++;}};
 const g=configureOwnerRealtime({store:fakeStore,ownerHash:'synthetic',providerConfigs:providers,env,connectUpstream:()=>new WebSocket(upstreamUrl)});
 const server=createServer(),relay=attachOwnerRealtimeUpgrade(server,()=>g),url=await listen(server);
 let client;
 t.after(()=>{try{client?.terminate();providerSocket?.terminate();relay.close();peer.close();server.close();upstreamServer.close()}catch{}});
 peer.on('connection',s=>{providerSocket=s;s.send(JSON.stringify({type:'session.created'}));s.on('message',raw=>{let e=JSON.parse(raw.toString());received.push(e);if(e.type==='session.update')s.send(JSON.stringify({type:'session.updated',session:e.session}))})});
 const bad=new WebSocket(url+'/owner-test/realtime/socket',{headers:{...options,Authorization:'Bearer bad'}});bad.on('error',()=>{});await wait(bad,'close');assert.equal(authorizations,0);
 client=new WebSocket(url+'/owner-test/realtime/socket',{headers:options});let events=[];client.on('message',raw=>events.push(JSON.parse(raw.toString())));
 async function until(fn){for(let i=0;i<120;i++){if(fn())return;await new Promise(r=>setTimeout(r,25))}throw Error('event missing')}
 await until(()=>events.some(e=>e.type==='ready'));assert.equal(authorizations,1);assert.equal(received[0].session.audio.output.voice,'cedar');
 // Quiet signal (< -60 dB), no client-side VAD or amplitude rejection: backend receives exact waveform.
 let pcm=Buffer.alloc(960);for(let i=0;i<pcm.length/2;i++)pcm.writeInt16LE(i%2?7:-7,i*2);
 client.send(pcm);await until(()=>received.some(e=>e.type==='input_audio_buffer.append'));assert.deepEqual(Buffer.from(received.find(e=>e.type==='input_audio_buffer.append').audio,'base64'),pcm);
 const send=e=>providerSocket.send(JSON.stringify(e));
 send({type:'input_audio_buffer.speech_stopped'});send({type:'response.created'});send({type:'response.output_audio.delta',item_id:'item_123',content_index:0,delta:Buffer.alloc(4800).toString('base64')});
 await until(()=>events.some(e=>e.type==='audio'));send({type:'input_audio_buffer.speech_started'});await until(()=>events.some(e=>e.type==='speech_started'));
 assert.equal(events.find(e=>e.type==='speech_started').item_id,'item_123');let audioCount=events.filter(e=>e.type==='audio').length;
 send({type:'response.output_audio.delta',item_id:'item_123',content_index:0,delta:Buffer.alloc(4800).toString('base64')});client.send(JSON.stringify({type:'truncate',item_id:'item_123',content_index:0,audio_end_ms:30}));
 await until(()=>received.some(e=>e.type==='conversation.item.truncate'));assert.equal(received.find(e=>e.type==='conversation.item.truncate').audio_end_ms,30);assert.equal(events.filter(e=>e.type==='audio').length,audioCount);
 send({type:'response.done',response:{id:'resp_1',usage:{input_tokens:120,output_tokens:40,input_token_details:{audio_tokens:100,text_tokens:20,cached_tokens_details:{audio_tokens:20,text_tokens:5}},output_token_details:{audio_tokens:30,text_tokens:10}}}});
 await until(()=>events.some(e=>e.type==='response_done'));assert.equal(events.find(e=>e.type==='response_done').usage.knownCostUsd,0.001439);
 client.send(JSON.stringify({type:'session.update',session:{tools:[{type:'function'}]}}));await until(()=>released===1);assert.ok(!received.some(e=>e.session?.tools?.length));
});

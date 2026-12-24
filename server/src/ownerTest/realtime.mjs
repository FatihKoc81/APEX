// Owner-only, zero-paid-fallback Gemini Live. Dedicated verified Free-tier key required.
// Never accept client model/key, prompts/tools or arbitrary upstream events. No raw audio storage or logs.
import WebSocket,{WebSocketServer} from 'ws';
import {createGeminiTurnGate} from './gemini-command-ingress.mjs';
import {TURKISH_CHAT_SYSTEM} from './chat-dialogue.mjs';
export const REALTIME_MODEL='gemini-live-1';
export const REALTIME_VOICES=Object.freeze(['Kore','Zephyr','Puck','Charon','Aoede','Fenrir','Leda','Orus']);
export const REALTIME_SECONDS=300;
const PCM_BYTES_SEC=32000,OUTPUT_BYTES_SEC=48000,MAX_FRAME=3200,MAX_RESPONSE=32;
const TOKEN=/^Bearer (apxownertest1\.[A-Za-z0-9_-]{43})$/;
const PATH='/owner-test/realtime/socket';
const voiceChoice=v=>typeof v==='string'&&REALTIME_VOICES.includes(v);
export function realtimeSessionUpdate(voice,commands=false){
 if(!voiceChoice(voice))throw Error('voice_invalid');
 return {setup:{model:'models/'+REALTIME_MODEL,...(commands?{inputAudioTranscription:{languageCodes:['tr-TR']}}:{}),
  generationConfig:{responseModalities:['AUDIO'],maxOutputTokens:768,speechConfig:{voiceConfig:{prebuiltVoiceConfig:{voiceName:voice}},languageCode:'tr-TR'}},
  systemInstruction:{parts:[{text:TURKISH_CHAT_SYSTEM+' Sesli sohbette kısa cevap ver. Kullanıcının sözünü tamamlamasını bekle; bitirmediği sürece araya girme.'}]},
  realtimeInputConfig:{automaticActivityDetection:{disabled:false,startOfSpeechSensitivity:'START_SENSITIVITY_HIGH',endOfSpeechSensitivity:'END_SENSITIVITY_LOW',prefixPaddingMs:300,silenceDurationMs:1000},activityHandling:'START_OF_ACTIVITY_INTERRUPTS'}}};
}
let activeGateway=null;
export function configureOwnerRealtime({store,env=process.env,connectUpstream=key=>new WebSocket('wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent',{headers:{'x-goog-api-key':key},maxPayload:256*1024,handshakeTimeout:10000,perMessageDeflate:false,followRedirects:false}),now=Date.now,commandIngress=null,requireCommandIngress=false}){
 const key=()=>{const value=env.APEX_GEMINI_LIVE_FREE_API_KEY||env.GEMINI_API_KEY;return typeof value==='string'&&value.endsWith('v-pA')?value:null;};
 const enabled=()=>(!requireCommandIngress||typeof commandIngress==='function')&&env.APEX_OWNER_GEMINI_LIVE_ENABLED==='true'&&env.APEX_GEMINI_LIVE_FREE_VERIFIED==='true'&&typeof key()==='string'&&key().length>8;
 const status=()=>({enabled:enabled(),commandsEnabled:typeof commandIngress==='function',freeVerified:enabled(),provider:'gemini',model:REALTIME_MODEL,voices:REALTIME_VOICES,maxSeconds:REALTIME_SECONDS,maxResponses:MAX_RESPONSE,dailySessions:6});
 const gateway={
  status,
  async authorize(req){
   const token=TOKEN.exec(req.headers.authorization||'')?.[1],voice=req.headers['x-apex-voice'];
   if(!enabled()||req.headers.origin||!token||!voiceChoice(voice)||req.headers['x-apex-realtime-consent']!=='yes')return null;
   if(!await store.auth(token))return null;
   const lease=await store.reserveGeminiVoice(token);if(!lease)return null;
   return {token,voice,lease,commands:typeof commandIngress==='function',temporary:req.headers['x-apex-temporary']==='yes'};
  },
  relay(client,auth){
   const {token,voice,lease,commands,temporary}=auth;let upstream=null,closed=false,ready=false,started=now(),readyAt=0,received=0,produced=0,responses=0,current=null,seq=0,suppress=false,authCheck=false;
   let gate=null,queue=[],queuedBytes=0,queueTimer=null,donePending=false,turns=0;
   const clearQueue=()=>{if(queueTimer)clearTimeout(queueTimer);queueTimer=null;queue=[];queuedBytes=0;donePending=false;current=null;};
   const finish=(reason='ended')=>{
    if(closed)return;closed=true;gate?.close();clearQueue();clearTimeout(deadline);clearTimeout(handshake);clearInterval(leaseTimer);
    if(client.readyState===WebSocket.OPEN){try{client.send(JSON.stringify({type:'closed',reason}));client.close(1000,'ended')}catch{client.terminate()}}else client.terminate();
    try{upstream?.terminate()}catch{}
    void store.releaseGeminiVoice(token,lease).catch(()=>{});
   };
   const emit=(event)=>{if(closed||client.readyState!==WebSocket.OPEN)return;if(client.bufferedAmount>128*1024){finish('network');return}try{client.send(JSON.stringify(event))}catch{finish('network')}};
   const send=(event)=>{if(closed||upstream?.readyState!==WebSocket.OPEN)return;if(upstream.bufferedAmount>128*1024){finish('network');return}try{upstream.send(JSON.stringify(event))}catch{finish('network')}};
   const pump=()=>{if(closed)return;queueTimer=null;if(queue.length){if(client.bufferedAmount<64000){const b=queue.shift();queuedBytes-=b.length;if(!current){current='gemini_'+(++seq);emit({type:'thinking'});}emit({type:'audio',item_id:current,content_index:0,delta:b.toString('base64')});}queueTimer=setTimeout(pump,10);queueTimer.unref?.();return;}if(donePending){donePending=false;current=null;emit({type:'response_done'});}};
   const emitGatedAudio=bytes=>{for(let p=0;p<bytes.length;p+=9600){const b=bytes.subarray(p,Math.min(bytes.length,p+9600));queue.push(b);queuedBytes+=b.length;}if(queuedBytes>1440000){finish('session_limit');return;}if(!queueTimer)pump();};
   const gateEvent=event=>{if(event.type==='speech_started'){clearQueue();emit(event);return;}if(event.type==='response_done'){donePending=true;if(!queueTimer)pump();return;}emit(event);};
   if(commands)gate=createGeminiTurnGate({route:commandIngress,emit:gateEvent,emitAudio:emitGatedAudio,fail:finish,token,lease,temporary});
   const deadline=setTimeout(()=>finish('session_limit'),REALTIME_SECONDS*1000);
   const handshake=setTimeout(()=>finish('connection_failed'),15000);
   const leaseTimer=setInterval(async()=>{if(closed||authCheck)return;authCheck=true;try{if(!await store.geminiVoiceLease(token,lease))finish('session_ended')}catch{finish('session_ended')}finally{authCheck=false}},10000);
   deadline.unref?.();handshake.unref?.();leaseTimer.unref?.();
   client.on('close',()=>finish());client.on('error',()=>finish('network'));
   client.on('message',(data,isBinary)=>{
    if(closed)return;
    if(isBinary){
     if(!ready){finish('protocol');return}
     const len=data.length;
     if(len<2||len>MAX_FRAME||len%2||received+len>REALTIME_SECONDS*PCM_BYTES_SEC||received+len>(Math.max(0,now()-readyAt)+600)*PCM_BYTES_SEC/1000){finish('session_limit');return}
     received+=len;gate?.input(data);send({realtimeInput:{audio:{mimeType:'audio/pcm;rate=16000',data:data.toString('base64')}}});return;
    }
    if(data.length>512){finish('protocol');return}
    let e;try{e=JSON.parse(data.toString())}catch{finish('protocol');return}
    if(e?.type==='stop'){finish();return}
    // Gemini cancels server generation itself on input activity; no client OpenAI truncate or arbitrary upstream action.
    finish('protocol');
   });
   try{
    if(!enabled()){finish('disabled');return}
    upstream=connectUpstream(key());
    upstream.on('open',()=>send(realtimeSessionUpdate(voice,commands)));
    upstream.on('error',()=>finish('provider_unavailable'));upstream.on('close',()=>finish('provider_unavailable'));
    upstream.on('message',raw=>{
     if(closed||raw.length>256*1024){finish('protocol');return}
     let e;try{e=JSON.parse(raw.toString())}catch{finish('protocol');return}
     if(e.error||e.toolCall||e.toolCallCancellation){finish('provider_unavailable');return}
     if(e.goAway){finish('session_limit');return}
     if(e.setupComplete!==undefined&&!ready){ready=true;readyAt=now();clearTimeout(handshake);emit({type:'ready',seconds:Math.max(1,REALTIME_SECONDS-Math.floor((now()-started)/1000)),voice});return}
     if(!ready)return;
     const c=e.serverContent;
     if(e.voiceActivity?.type==='ACTIVITY_START'){if(gate)gate.start();else{emit({type:'speech_started'});current=null}}
     if(e.voiceActivity?.type==='ACTIVITY_END'){if(gate)gate.end();else{emit({type:'speech_stopped'});suppress=false;current=null}}
     if(c?.interrupted===true){if(gate)gate.interrupt();else{suppress=true;current=null;emit({type:'speech_started'});}}
     if(gate&&c?.inputTranscription)gate.transcription(c.inputTranscription);
     if(!suppress&&Array.isArray(c?.modelTurn?.parts)){
      for(const part of c.modelTurn.parts){
       const a=part.inlineData;if(!a)continue;
       if(typeof a.data!=='string'||a.data.length>250000||!/^audio\/pcm(?:;rate=24000)?$/i.test(a.mimeType||'')){finish('protocol');return}
       const bytes=Buffer.from(a.data,'base64');
       if(bytes.length<2||bytes.length%2||produced+bytes.length>REALTIME_SECONDS*OUTPUT_BYTES_SEC){finish('session_limit');return}
       produced+=bytes.length;if(gate){gate.audio(bytes);continue;}
       if(!current){if(++responses>MAX_RESPONSE){finish('session_limit');return}current='gemini_'+(++seq);emit({type:'thinking'})}
       emit({type:'audio',item_id:current,content_index:0,delta:bytes.toString('base64')});
      }
     }
     if(c?.turnComplete===true){if(gate){if(++turns>MAX_RESPONSE){finish('session_limit');return;}if(c.interactionStatus!=='IN_PROGRESS')gate.complete();}else{current=null;suppress=false;emit({type:'response_done'})}}
    });
   }catch{finish('provider_unavailable')}
  }
 };
 activeGateway=gateway;return gateway;
}
export function attachOwnerRealtimeUpgrade(server,resolve=()=>activeGateway){
 const wss=new WebSocketServer({noServer:true,maxPayload:MAX_FRAME+512,perMessageDeflate:false,clientTracking:false});
 function deny(socket){try{socket.end('HTTP/1.1 403 Forbidden\r\nConnection: close\r\nContent-Length: 0\r\n\r\n')}catch{socket.destroy()}}
 server.on('upgrade',async(req,socket,head)=>{
  if(req.url!==PATH){deny(socket);return}socket.on('error',()=>{});socket.pause();socket.setTimeout(15000,()=>socket.destroy());
  try{const gateway=resolve();if(!gateway){deny(socket);return}const auth=await gateway.authorize(req);if(!auth||socket.destroyed){deny(socket);return}socket.setTimeout(0);wss.handleUpgrade(req,socket,head,client=>{socket.resume();gateway.relay(client,auth)});}catch{deny(socket)}
 });
 return wss;
}

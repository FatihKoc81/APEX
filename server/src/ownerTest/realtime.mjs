// Owner-only, server-mediated OpenAI Realtime. No audio storage, no client API key,
// no client-controlled upstream events, no live use without explicit bounded activation.
import WebSocket,{WebSocketServer} from 'ws';
export const REALTIME_MODEL='gpt-realtime-2.1-mini';
export const REALTIME_VOICES=Object.freeze(['marin','cedar','alloy','coral','echo','sage','shimmer','verse']);
export const REALTIME_SECONDS=120;
const MAX_FRAME=4800, PCM_BYTES_SEC=48000, MAX_RESPONSE=4, MAX_OUTPUT_TOKENS=512;
const TOKEN=/^Bearer (apxownertest1\.[A-Za-z0-9_-]{43})$/;
const ITEM=/^[A-Za-z0-9_-]{1,120}$/;
const PATH='/owner-test/realtime/socket';
const voiceChoice=v=>typeof v==='string'&&REALTIME_VOICES.includes(v);
const providerKey=configs=>configs().find(c=>c.id==='openai'&&c.configured&&c.kind==='openai'&&c.baseUrl==='https://api.openai.com/v1'&&typeof c.key==='string'&&c.key)?.key;
const intCap=v=>v==='1'?1:0;
const count=v=>Number.isSafeInteger(v)&&v>=0&&v<=200000?v:null;
const emptyUsage=()=>({inputAudio:0,inputText:0,cachedAudio:0,cachedText:0,outputAudio:0,outputText:0,unknownInput:0,unknownOutput:0});
export function normalizeRealtimeUsage(u){
 const tin=count(u?.input_tokens),tout=count(u?.output_tokens);if(tin===null||tout===null)return null;
 const i=u.input_token_details??{},o=u.output_token_details??{},c=i.cached_tokens_details??{};
 const inputAudio=Math.min(tin,count(i.audio_tokens)??0),inputText=Math.min(tin-inputAudio,count(i.text_tokens)??0);
 const cachedAudio=Math.min(inputAudio,count(c.audio_tokens)??0),cachedText=Math.min(inputText,count(c.text_tokens)??0);
 const outputAudio=Math.min(tout,count(o.audio_tokens)??0),outputText=Math.min(tout-outputAudio,count(o.text_tokens)??0);
 return {inputAudio,inputText,cachedAudio,cachedText,outputAudio,outputText,unknownInput:tin-inputAudio-inputText,unknownOutput:tout-outputAudio-outputText};
}
export function usageUsd(t){
 // USD per million tokens: published gpt-realtime-2.1-mini rates; unclassified tokens charged conservatively as audio.
 return Number((((t.inputAudio-t.cachedAudio+t.unknownInput)*10+t.cachedAudio*.30+(t.inputText-t.cachedText)*.60+t.cachedText*.06+(t.outputAudio+t.unknownOutput)*20+t.outputText*2.40)/1e6).toFixed(6));
}
export function realtimeSessionUpdate(voice){
 if(!voiceChoice(voice))throw Error('voice_invalid');
 return {type:'session.update',session:{type:'realtime',model:REALTIME_MODEL,
  instructions:'Türkçe, doğal ve kısa biçimde konuş. Kullanıcı sözünü tamamlayana kadar bekle; dış araç veya işlem yok. Tıbbi, hukuki veya mali konularda sınırlamalarını açıkça belirt.',
  output_modalities:['audio'],max_output_tokens:MAX_OUTPUT_TOKENS,tools:[],tool_choice:'none',reasoning:{effort:'low'},
  audio:{input:{format:{type:'audio/pcm',rate:24000},noise_reduction:{type:'near_field',strength:0.65},
   transcription:null,turn_detection:{type:'semantic_vad',eagerness:'low',create_response:true,interrupt_response:true}},
   output:{format:{type:'audio/pcm',rate:24000},voice}}}};
}
const effective=(s,voice)=>s?.type==='realtime'&&s?.audio?.output?.voice===voice&&s?.audio?.input?.format?.rate===24000&&s?.audio?.output?.format?.rate===24000&&s?.audio?.input?.noise_reduction?.type==='near_field'&&s?.audio?.input?.turn_detection?.type==='semantic_vad'&&s?.audio?.input?.turn_detection?.eagerness==='low'&&s?.audio?.input?.turn_detection?.create_response===true&&s?.audio?.input?.turn_detection?.interrupt_response===true&&s?.max_output_tokens===MAX_OUTPUT_TOKENS&&s?.tools?.length===0;
let activeGateway=null;
export function configureOwnerRealtime({store,ownerHash,providerConfigs,env=process.env,connectUpstream=(key,id)=>new WebSocket('wss://api.openai.com/v1/realtime?model='+REALTIME_MODEL,{headers:{Authorization:'Bearer '+key,'OpenAI-Safety-Identifier':id},maxPayload:256*1024,handshakeTimeout:10000,perMessageDeflate:false,followRedirects:false}),now=Date.now}){
 const daily=intCap(env.APEX_OWNER_REALTIME_DAILY_SESSIONS),total=intCap(env.APEX_OWNER_REALTIME_TOTAL_SESSIONS);
 const enabled=()=>env.APEX_OWNER_REALTIME_ENABLED==='true'&&daily>0&&total>0&&!!providerKey(providerConfigs);
 const status=async(token)=>{const trial=await store.voiceTrial(token);return {enabled:enabled()&&trial?.spent===false,spent:trial?.spent===true,report:trial?.report??null,model:REALTIME_MODEL,voices:REALTIME_VOICES,maxSeconds:REALTIME_SECONDS,maxResponses:MAX_RESPONSE,dailySessions:daily,totalSessions:total};};
 const gateway={
  status,
  async authorize(req){
   const token=TOKEN.exec(req.headers.authorization||'')?.[1],voice=req.headers['x-apex-voice'];
   if(!enabled()||req.headers.origin||!token||!voiceChoice(voice)||req.headers['x-apex-realtime-consent']!=='yes')return null;
   if(!await store.auth(token))return null;
   const lease=await store.reserveVoice(token,{daily,total});if(!lease)return null;
   return {token,voice,lease};
  },
  relay(client,auth){
   const {token,voice,lease}=auth;let upstream=null,closed=false,ready=false,started=now(),readyAt=0,received=0,produced=0,responses=0,latest=null,interrupted=null,suppress=false;
   let authCheck=false,doneCount=0,usage=emptyUsage(),usageFailed=false,seen=new Set(),persist=Promise.resolve();
   const report=(state)=>({state,durationSeconds:Math.min(REALTIME_SECONDS,Math.max(0,Math.ceil((now()-started)/1000))),responses:doneCount,startedResponses:responses,tokens:{...usage},knownCostUsd:usageUsd(usage),complete:state!=='started'&&!usageFailed&&doneCount===responses,transcriptionEnabled:false});
   const save=state=>{const snapshot=report(state);persist=persist.then(()=>store.recordVoiceUsage?.(lease,snapshot)).catch(()=>{});return snapshot;};
   const finish=(reason='ended')=>{
    if(closed)return;closed=true;clearTimeout(deadline);clearTimeout(handshake);clearInterval(leaseTimer);
    const usageReport=save(reason);if(client.readyState===WebSocket.OPEN){try{client.send(JSON.stringify({type:'closed',reason,usage:usageReport}));client.close(1000,'ended')}catch{client.terminate()}}else client.terminate();
    try{upstream?.terminate()}catch{}
    void store.release(token,lease).catch(()=>{});
   };
   const emit=(event)=>{if(closed||client.readyState!==WebSocket.OPEN)return;if(client.bufferedAmount>256*1024){finish('network');return}try{client.send(JSON.stringify(event))}catch{finish('network')}};
   const send=(event)=>{if(closed||upstream?.readyState!==WebSocket.OPEN)return;if(upstream.bufferedAmount>256*1024){finish('network');return}try{upstream.send(JSON.stringify(event))}catch{finish('network')}};
   const deadline=setTimeout(()=>finish('session_limit'),REALTIME_SECONDS*1000);
   const handshake=setTimeout(()=>finish('connection_failed'),15000);
   const leaseTimer=setInterval(async()=>{if(closed||authCheck)return;authCheck=true;try{if(!await store.voiceLease(token,lease))finish('session_ended')}catch{finish('session_ended')}finally{authCheck=false}},10000);
   deadline.unref?.();handshake.unref?.();leaseTimer.unref?.();
   client.on('close',()=>finish());client.on('error',()=>finish('network'));
   client.on('message',(data,isBinary)=>{
    if(closed)return;
    if(isBinary){
     if(!ready){finish('protocol');return}
     const len=data.length;
     if(len<2||len>MAX_FRAME||len%2||received+len>REALTIME_SECONDS*PCM_BYTES_SEC||received+len>(Math.max(0,now()-readyAt)+600)*PCM_BYTES_SEC/1000){finish('session_limit');return}
     received+=len;send({type:'input_audio_buffer.append',audio:data.toString('base64')});return;
    }
    if(data.length>512){finish('protocol');return}
    let e;try{e=JSON.parse(data.toString())}catch{finish('protocol');return}
    if(e?.type==='stop'){finish();return}
    if(e?.type!=='truncate'||!interrupted||e.item_id!==interrupted.id||e.content_index!==interrupted.index||!Number.isInteger(e.audio_end_ms)||e.audio_end_ms<0||e.audio_end_ms>Math.floor(interrupted.bytes/48)){finish('protocol');return}
    // Only the currently interrupted assistant item, once. No arbitrary provider commands.
    const item=interrupted;interrupted=null;
    if(e.audio_end_ms<Math.floor(item.bytes/48))send({type:'conversation.item.truncate',item_id:item.id,content_index:item.index,audio_end_ms:e.audio_end_ms});
   });
   try{
    const key=providerKey(providerConfigs);if(!enabled()||!key){finish('disabled');return}
    upstream=connectUpstream(key,ownerHash);
    upstream.on('error',()=>finish('provider_unavailable'));upstream.on('close',()=>finish('provider_unavailable'));
    upstream.on('message',(raw,isBinary)=>{
     if(closed||isBinary||raw.length>256*1024){finish('protocol');return}
     let e;try{e=JSON.parse(raw.toString())}catch{finish('protocol');return}
     if(e.type==='error'){finish('provider_unavailable');return}
     if(e.type==='session.created'){if(!ready)send(realtimeSessionUpdate(voice));return}
     if(e.type==='session.updated'&&!ready){if(!effective(e.session,voice)){finish('configuration_failed');return}ready=true;readyAt=now();clearTimeout(handshake);emit({type:'ready',seconds:Math.max(1,REALTIME_SECONDS-Math.floor((now()-started)/1000)),voice});return}
     if(!ready)return;
     if(e.type==='input_audio_buffer.speech_started'){
      suppress=true;interrupted=latest?{...latest}:null;latest=null;
      emit({type:'speech_started',item_id:interrupted?.id,content_index:interrupted?.index});return;
     }
     if(e.type==='input_audio_buffer.speech_stopped'){emit({type:'speech_stopped'});return}
     if(e.type==='response.created'){
      if(++responses>MAX_RESPONSE){finish('session_limit');return}
      suppress=false;latest=null;emit({type:'thinking'});return;
     }
     if(e.type==='response.output_audio.delta'||e.type==='response.audio.delta'){
      if(suppress)return;
      if(typeof e.delta!=='string'||e.delta.length>250000||!ITEM.test(e.item_id)||!Number.isInteger(e.content_index)||e.content_index<0||e.content_index>9){finish('protocol');return}
      const bytes=Buffer.from(e.delta,'base64');
      if(bytes.length<2||bytes.length%2||produced+bytes.length>REALTIME_SECONDS*PCM_BYTES_SEC){finish('session_limit');return}
      if(!latest||latest.id!==e.item_id||latest.index!==e.content_index)latest={id:e.item_id,index:e.content_index,bytes:0};
      latest.bytes+=bytes.length;produced+=bytes.length;
      emit({type:'audio',item_id:latest.id,content_index:latest.index,delta:bytes.toString('base64')});return;
     }
     if(e.type==='response.done'){const id=e.response?.id;if(typeof id!=='string'||!ITEM.test(id)||seen.has(id)){if(!seen.has(id))usageFailed=true;return}seen.add(id);const row=normalizeRealtimeUsage(e.response?.usage);if(!row){usageFailed=true}else{doneCount++;for(const k of Object.keys(usage))usage[k]+=row[k];}emit({type:'response_done',usage:save('started')});return}
    });
   }catch{finish('provider_unavailable')}
  }
 };
 activeGateway=gateway;
 return gateway;
}
export function attachOwnerRealtimeUpgrade(server,resolve=()=>activeGateway){
 const wss=new WebSocketServer({noServer:true,maxPayload:MAX_FRAME+512,perMessageDeflate:false,clientTracking:false});
 function deny(socket){try{socket.end('HTTP/1.1 403 Forbidden\r\nConnection: close\r\nContent-Length: 0\r\n\r\n')}catch{socket.destroy()}}
 server.on('upgrade',async(req,socket,head)=>{
  if(req.url!==PATH){deny(socket);return}socket.on('error',()=>{});socket.pause();socket.setTimeout(15000,()=>socket.destroy());
  try{
   const gateway=resolve();if(!gateway){deny(socket);return}
   const auth=await gateway.authorize(req);if(!auth||socket.destroyed){deny(socket);return}
   socket.setTimeout(0);
   wss.handleUpgrade(req,socket,head,client=>{socket.resume();gateway.relay(client,auth)});
  }catch{deny(socket)}
 });
 return wss;
}

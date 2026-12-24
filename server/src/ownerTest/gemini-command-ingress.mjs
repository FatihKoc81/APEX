// Free Gemini native transcription, same owner ingress; no paid ASR or provider tool.
// Buffer only in memory until genuine final transcription is server-classified.
import {createHash} from 'node:crypto';
const sha=x=>createHash('sha256').update(String(x)).digest('hex');
const MAX_TEXT=4000,MAX_BUFFER=1440000,WAIT_MS=1800;
const trim=x=>String(x??'').trim();
export function makeGeminiCommandIngress({engine,store,hashSession}){
 return async({token,lease,turn,text,temporary,history})=>{
  if(!await store.auth(token)||typeof text!=='string'||!trim(text)||text.length>MAX_TEXT)return {kind:'clarify',text:'Tekrar söyler misin?'};
  const sessionHash=await hashSession(token);if(!sessionHash)return {kind:'clarify',text:'Şu anda görevi alamadım.'};
  const r=await engine.ingress({text,source:'realtime',provider:'auto',requestId:sha(lease+':gemini:'+turn),classifyOnly:true,temporary:temporary===true,history:temporary?[]:history},sessionHash);
  const v=r?.body;
  if(r?.status===202&&v?.kind==='command'&&/^multi_[A-Za-z0-9_-]{32}$/.test(v.id??'')&&/^[A-Za-z0-9_-]{43}$/.test(v.receipt??'')&&['queued','running','waiting_approval','completed','failed','cancelled','paused'].includes(v.status))return v;
  if(r?.status===200&&v?.kind==='chat')return {kind:'chat'};
  if(r?.status===200&&v?.kind==='clarify')return {kind:'clarify',text:trim(v.text).slice(0,200)||'Tekrar söyler misin?'};
  return {kind:'clarify',text:'Şu anda görevi alamadım.'};
 };
}
export function createGeminiTurnGate({route,emit,emitAudio,fail,token,lease,temporary=false,waitMs=WAIT_MS}){
 let seq=0,closed=false,speaking=false,history=[],skipCompletion=false;
 const fresh=()=>({id:++seq,text:'',final:false,buffer:[],bytes:0,complete:false,processing:false,decision:null,seenInput:false,done:false,timer:null,completedAt:0});
 let t=fresh();const clear=x=>{if(x.timer)clearTimeout(x.timer);x.timer=null;x.buffer=[];x.bytes=0;};
 const finish=x=>{if(x!==t||closed||x.done||!x.complete||!x.decision)return;x.done=true;clear(x);emit({type:'response_done'});t=fresh();};
 const say=(text)=>emit({type:'local_speech',text});
 const drain=x=>{if(x!==t||closed||speaking||!x.decision)return;if(x.decision.kind==='chat'){for(const b of x.buffer)emitAudio(b);x.buffer=[];x.bytes=0;}finish(x);};
 const decide=async x=>{if(closed||x!==t||x.processing||x.decision||speaking||!x.final||!x.seenInput)return;x.processing=true;if(x.timer)clearTimeout(x.timer);x.timer=null;
  let d;try{d=await route({token,lease,turn:x.id,text:x.text.trim(),temporary,history:[...history]});}catch{d={kind:'clarify',text:'Şu anda görevi alamadım.'};}
  if(closed)return;
  if(d?.kind==='command'){emit({type:'task_accepted',id:d.id,receipt:d.receipt,status:d.status,ack:x===t&&!speaking});}
  if(x!==t)return;
  x.decision=d?.kind==='chat'||d?.kind==='command'?d:{kind:'clarify',text:trim(d?.text).slice(0,200)||'Tekrar söyler misin?'};
  if(!temporary){history.push({role:'user',content:x.text.trim()});history=history.slice(-5);}
  if(x.decision.kind!=='chat'){x.buffer=[];x.bytes=0;if(x.decision.kind==='clarify'&&!speaking)say(x.decision.text);}
  drain(x);
 };
 const start=()=>{if(closed||speaking)return;const prev=t;clear(prev);t=fresh();speaking=true;t.seenInput=prev.seenInput;emit({type:'speech_started'});};
 const end=()=>{if(closed)return;speaking=false;emit({type:'speech_stopped'});};
 const schedule=x=>{if(x!==t||closed||!x.complete||x.processing||x.decision)return;if(x.timer)clearTimeout(x.timer);const remaining=Math.max(0,waitMs-(Date.now()-x.completedAt));const delay=trim(x.text)?Math.min(450,remaining):remaining;x.timer=setTimeout(()=>{if(x!==t||closed||x.processing||x.decision)return;x.timer=null;if(trim(x.text)&&x.seenInput&&!speaking){x.final=true;void decide(x);return;}x.decision={kind:'clarify',text:'Sesini tam anlayamadım, tekrar söyler misin?'};clear(x);if(!speaking)say(x.decision.text);finish(x);},delay);x.timer.unref?.();};
 return {input(bytes){if(!closed&&Buffer.isBuffer(bytes)){for(let i=0;i+1<bytes.length;i+=2)if(Math.abs(bytes.readInt16LE(i))>0){t.seenInput=true;break;}}},start,end,interrupt(){if(closed)return;skipCompletion=true;if(!speaking)start();},close(){closed=true;clear(t);},
  transcription(part){if(closed||!part||typeof part!=='object'||t.done)return;if(t.final||skipCompletion||!t.seenInput)return;
   if(typeof part.text==='string'&&part.text.length){const piece=part.text;if(piece.startsWith(t.text)&&t.text.length)t.text=piece;else t.text+=piece;}
   if(t.text.length>MAX_TEXT){fail('protocol');return;}
   // Current Gemini Live schema has distinct inputTranscription (not interimInputTranscription), no finished flag. Ordering independent; wait for turnComplete and bounded settle window.
   if(t.complete)schedule(t);
  },
  audio(bytes){if(closed||!Buffer.isBuffer(bytes)||skipCompletion||t.done)return;if(t.decision?.kind==='chat'){emitAudio(bytes);return;}if(t.decision)return;t.bytes+=bytes.length;if(t.bytes>MAX_BUFFER){fail('session_limit');return;}t.buffer.push(bytes);},
  complete(){if(closed||t.done)return;if(skipCompletion){skipCompletion=false;return;}const x=t;if(x.complete)return;x.complete=true;x.completedAt=Date.now();if(speaking)speaking=false;schedule(x);
  }
 };
}

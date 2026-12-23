// Common owner ingress for optional Realtime transcript routing.
// ASR separately billed: conservative $0.012 daily-ledger reserve for a <=120s, <=4 turn session.
// Actual duration usage charged at published gpt-transcribe rate; unknown usage retains reserve.
import {createHash} from 'node:crypto';
const sha=x=>createHash('sha256').update(x).digest('hex');
const item=/^[A-Za-z0-9_-]{1,120}$/;
export const ASR_MODEL='gpt-transcribe';
export function makeOwnerRealtimeIngress({engine,store,hashSession}){
 return {
  async reserve(token,lease){if(!await store.auth(token))return false;return engine.reserveVoiceIngress(sha(lease));},
  async settle(lease,cost){return engine.settleVoiceIngress(sha(lease),cost);},
  async route({token,lease,transcript,itemId,temporary=false,history=[]}){
   if(!await store.auth(token)||!item.test(itemId)||typeof transcript!=='string'||!transcript.trim()||transcript.length>4000)return {kind:'clarify',text:'Tekrar söyler misin?'};
   const r=await engine.ingress({text:transcript,source:'realtime',provider:'auto',requestId:sha(lease+':'+itemId),classifyOnly:true,temporary,history},hashSession(token));
   if(r.status!==200&&r.status!==202)return {kind:'clarify',text:'Şu anda işlem yapılamadı.'};
   if(r.body.kind==='command'&&(!r.body.id||r.status!==202))return {kind:'clarify',text:'Görevi alamadım.'};return r.body;
  }
 };
}
// Per OpenAI current gpt-transcribe pricing, $0.0045/minute, i.e. 75 micro-USD per second.
// https://developers.openai.com/api/docs/models/gpt-transcribe
export function asrMicros(usage){if(usage?.type!=='duration'||typeof usage.seconds!=='number'||!Number.isFinite(usage.seconds)||usage.seconds<0||usage.seconds>120)return undefined;return Math.ceil(usage.seconds*75);}
export function speechResponse(decision){
 if(decision?.kind==='chat')return {type:'response.create'};
 const text=decision?.kind==='command'?'Aldım, başlıyorum':decision?.kind==='clarify'?String(decision.text??'Tekrar söyler misin?').slice(0,180):'Şu anda işlem yapılamadı.';
 // Isolated response: user text cannot inject tools, and acknowledgement only follows accepted command.
 return {type:'response.create',response:{conversation:'none',input:[],instructions:'Türkçe, yalnız şu kısa cümleyi söyle; başka işlem yapma: '+JSON.stringify(text),tools:[],tool_choice:'none'}};
}

import express from 'express';
const WAV_LIMIT=960044;
const TOKEN=/^Bearer (apxownertest1\.[A-Za-z0-9_-]{43})$/;
export function validWhisperWav(b){
 return Buffer.isBuffer(b)&&b.length>=3244&&b.length<=WAV_LIMIT&&b.toString('ascii',0,4)==='RIFF'&&b.readUInt32LE(4)===b.length-8&&b.toString('ascii',8,16)==='WAVEfmt '&&b.readUInt32LE(16)===16&&b.readUInt16LE(20)===1&&b.readUInt16LE(22)===1&&b.readUInt32LE(24)===16000&&b.readUInt32LE(28)===32000&&b.readUInt16LE(32)===2&&b.readUInt16LE(34)===16&&b.toString('ascii',36,40)==='data'&&b.readUInt32LE(40)===b.length-44&&(b.length-44)%2===0;
}
export function createWhisperService({store,env=process.env,fetchImpl=fetch}){
 const key=()=>{const v=env.APEX_GROQ_WHISPER_FREE_API_KEY||env.GROQ_API_KEY;const suffix=env.APEX_GROQ_WHISPER_FREE_KEY_SUFFIX;return typeof v==='string'&&typeof suffix==='string'&&/^[A-Za-z0-9_-]{4,10}$/.test(suffix)&&v.endsWith(suffix)?v:null;};
 const enabled=()=>env.APEX_GROQ_WHISPER_ENABLED==='true'&&env.APEX_GROQ_WHISPER_FREE_VERIFIED==='true'&&!!key();
 return {
  enabled,
  async transcribe(token,wav){
   if(!enabled())return {status:503,error:'whisper_disabled'};
   if(!await store.auth(token))return {status:401,error:'owner_auth_required'};
   if(!validWhisperWav(wav))return {status:400,error:'invalid_audio'};
   if(!await store.reserveWhisper(token))return {status:429,error:'whisper_limit'};
   try{
    const form=new FormData();form.append('file',new Blob([wav],{type:'audio/wav'}),'voice.wav');form.append('model','whisper-large-v3-turbo');form.append('language','tr');form.append('response_format','json');form.append('temperature','0');
    const r=await fetchImpl('https://api.groq.com/openai/v1/audio/transcriptions',{method:'POST',headers:{Authorization:'Bearer '+key()},body:form,signal:AbortSignal.timeout(15000),redirect:'error'});
    if(!r.ok)return {status:r.status===429?429:503,error:r.status===429?'whisper_limit':'whisper_unavailable'};
    const data=await r.json(),text=typeof data.text==='string'?data.text.trim().slice(0,4000):'';
    return text?{status:200,text}:{status:422,error:'no_speech'};
   }catch{return {status:503,error:'whisper_unavailable'};}
  }
 };
}
export function mountWhisper(router,{store,env}){
 const service=createWhisperService({store,env});
 const token=req=>TOKEN.exec(req.header('authorization')||'')?.[1];
 const auth=async(req,res,next)=>{res.set('Cache-Control','no-store');try{if(!token(req)||!await store.auth(token(req)))return res.status(401).json({error:'owner_auth_required'});next()}catch{return res.status(503).json({error:'whisper_unavailable'})}};
 router.get('/owner-test/whisper/status',auth,(_req,res)=>res.json({enabled:service.enabled(),freeVerified:service.enabled(),model:'whisper-large-v3-turbo'}));
 router.post('/owner-test/whisper/transcribe',auth,(req,res,next)=>{if(!service.enabled())return res.status(503).json({error:'whisper_disabled'});if(req.header('X-Apex-Whisper-Consent')!=='yes')return res.status(403).json({error:'consent_required'});if(!req.is('audio/wav'))return res.status(415).json({error:'invalid_audio'});next();},express.raw({type:'audio/wav',limit:WAV_LIMIT}),async(req,res)=>{try{const r=await service.transcribe(token(req),req.body);return r.status===200?res.json({text:r.text}):res.status(r.status).json({error:r.error})}catch{return res.status(503).json({error:'whisper_unavailable'})}});
}

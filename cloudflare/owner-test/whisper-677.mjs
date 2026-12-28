// Cloudflare official model: https://developers.cloudflare.com/workers-ai/models/whisper-large-v3-turbo/
// Unit pricing 46.63 neurons/audio minute; reserve one whole minute (47) for each ≤10s bounded input.
export const WHISPER_677_MODEL='@cf/openai/whisper-large-v3-turbo';
export const WHISPER_677_BODY_MAX=440000;
export const WHISPER_677_RESERVE=47;
const fail=()=>Object.assign(Error('voice_input_invalid'),{code:'voice_input_invalid',cost:0});
export function whisperWav677(b){
 if(!b||b.approved!==true||!['push_to_talk','locally_verified_speaker'].includes(b.capture)||typeof b.requestId!=='string'||!/^[A-Za-z0-9_-]{16,90}$/.test(b.requestId)||typeof b.audio!=='string'||b.audio.length>427000||!/^[A-Za-z0-9+/]+={0,2}$/.test(b.audio))throw fail();
 const bytes=Buffer.from(b.audio,'base64');
 try{
  if(bytes.toString('base64')!==b.audio||bytes.length<44+3840||bytes.length>44+320000||bytes.length%2||bytes.toString('ascii',0,4)!=='RIFF'||bytes.readUInt32LE(4)!==bytes.length-8||bytes.toString('ascii',8,12)!=='WAVE'||bytes.toString('ascii',12,16)!=='fmt '||bytes.readUInt32LE(16)!==16||bytes.readUInt16LE(20)!==1||bytes.readUInt16LE(22)!==1||bytes.readUInt32LE(24)!==16000||bytes.readUInt32LE(28)!==32000||bytes.readUInt16LE(32)!==2||bytes.readUInt16LE(34)!==16||bytes.toString('ascii',36,40)!=='data'||bytes.readUInt32LE(40)!==bytes.length-44)throw fail();
  return {audio:b.audio,seconds:(bytes.length-44)/32000,requestId:b.requestId};
 }finally{bytes.fill(0);}
}

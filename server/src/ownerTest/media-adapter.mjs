// Actual opt-in resident media integrations. No generic URL, no history access, no server files,
// no user-controlled voice IDs, no provider fallback, and no automatic generation on readiness checks.
const IMG_MODELS=new Set(['gpt-image-2.5-flare','gpt-image-2.5-sunburst']);
const MAX=2*1024*1024;
async function boundedBytes(response,max=MAX){if(!response.ok)throw Error('media_provider_unavailable');const cl=Number(response.headers.get('content-length'));if(cl>max)throw Error('media_too_large');const reader=response.body?.getReader();if(!reader)throw Error('media_response_missing');const chunks=[];let n=0;try{while(true){const {done,value}=await reader.read();if(done)break;n+=value.length;if(n>max)throw Error('media_too_large');chunks.push(Buffer.from(value));}return Buffer.concat(chunks);}finally{await reader.cancel().catch(()=>{});}}
const jpg=b=>b.length>4&&b[0]===0xff&&b[1]===0xd8&&b[b.length-2]===0xff&&b[b.length-1]===0xd9;
const mp3=b=>b.length>16&&(b.subarray(0,3).toString()==='ID3'||(b[0]===0xff&&(b[1]&0xe0)===0xe0));
export function createOwnerMediaAdapter({providerConfigs,env,ownerHash,modelFetch=fetch}){
 const imageCfg=()=>providerConfigs().find(c=>c.id==='openai'&&c.configured&&c.baseUrl==='https://api.openai.com/v1'&&typeof c.key==='string'&&c.key);
 const imageModel=env.APEX_OWNER_TEST_IMAGE_MODEL?.trim();
 const eleven=()=>typeof env.ELEVENLABS_API_KEY==='string'&&env.ELEVENLABS_API_KEY.trim();
 const voice=()=>typeof env.ELEVENLABS_SELF_VOICE_ID==='string'&&/^[A-Za-z0-9_-]{10,80}$/.test(env.ELEVENLABS_SELF_VOICE_ID)&&env.ELEVENLABS_SELF_VOICE_ID===env.APEX_OWNER_TEST_APPROVED_VOICE_ID;
 const caps=()=>[
   {id:'image',ready:env.APEX_OWNER_TEST_IMAGE_ENABLED==='true'&&IMG_MODELS.has(imageModel)&&!!imageCfg()},
   {id:'speech',ready:env.APEX_OWNER_TEST_SPEECH_ENABLED==='true'&&!!eleven()&&!!voice()},
   {id:'music',ready:env.APEX_OWNER_TEST_MUSIC_ENABLED==='true'&&!!eleven()},
   {id:'video',ready:false},{id:'dubbing',ready:false}
 ];
 async function generate(kind,prompt){if(!caps().some(c=>c.id===kind&&c.ready)||typeof prompt!=='string'||!prompt.trim()||prompt.length>(kind==='speech'?1000:1500))throw Error('media_not_configured');
   if(kind==='image'){
     const cfg=imageCfg();const response=await modelFetch('https://api.openai.com/v1/images/generations',{method:'POST',redirect:'error',signal:AbortSignal.timeout(120000),headers:{Authorization:'Bearer '+cfg.key,'Content-Type':'application/json'},body:JSON.stringify({model:imageModel,prompt,n:1,size:'1024x1024',quality:'low',output_format:'jpeg',output_compression:70,safety_identifier:ownerHash})});
     const body=JSON.parse((await boundedBytes(response,3*MAX)).toString('utf8'));const encoded=body?.data?.[0]?.b64_json;if(typeof encoded!=='string'||encoded.length>Math.ceil(MAX*4/3)||!/^[A-Za-z0-9+/]+={0,2}$/.test(encoded))throw Error('image_response_invalid');const bytes=Buffer.from(encoded,'base64');if(bytes.length>MAX||!jpg(bytes))throw Error('image_response_invalid');return {mime:'image/jpeg',data:bytes.toString('base64')};
   }
   const speech=kind==='speech';const endpoint=speech?'https://api.elevenlabs.io/v1/text-to-speech/'+encodeURIComponent(env.ELEVENLABS_SELF_VOICE_ID)+'?output_format=mp3_44100_128':'https://api.elevenlabs.io/v1/music?output_format=mp3_44100_128';
   const body=speech?{text:prompt,model_id:'eleven_multilingual_v2'}:{prompt,music_length_ms:30000,model_id:'music_v1',force_instrumental:false};
   const response=await modelFetch(endpoint,{method:'POST',redirect:'error',signal:AbortSignal.timeout(120000),headers:{'xi-api-key':eleven(),'Content-Type':'application/json','Accept':'audio/mpeg'},body:JSON.stringify(body)});
   const bytes=await boundedBytes(response);if(!mp3(bytes))throw Error('audio_response_invalid');return {mime:'audio/mpeg',data:bytes.toString('base64')};
 }
 return {capabilities:caps,generate};
}

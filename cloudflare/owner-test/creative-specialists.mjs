import {createHash} from 'node:crypto';
import {Buffer} from 'node:buffer';
// Direct vendor APIs only. All fixtures use injected transport, never live in tests.
export const CREATIVE=Object.freeze({
 flux_pro:{title:'FLUX 1.1 Pro · görsel',model:'flux-pro-1.1',key:'APEX_CF_TEST_FLUX_KEY',roles:['image'],reserve:100000},
 nano_banana:{title:'Google Nano Banana 3 · görsel',model:'gemini-nano-banana-3',key:'APEX_CF_TEST_NANO_BANANA_KEY',roles:['image'],input:1.5,actualInput:1.5,output:30,reserve:2162688},
 tripo:{title:'Tripo H3.5 · GLB',model:'v3.5-20261108',key:'APEX_CF_TEST_TRIPO_KEY',roles:['model3d'],input:0,actualInput:0,output:0,reserve:400000}
});
const sha=x=>createHash('sha256').update(x).digest('hex'),fault=(code,cost)=>Object.assign(Error(code),{code,cost});
const PNG=Buffer.from([137,80,78,71,13,10,26,10]), MAX_IMAGE=4*1024*1024,MAX_GLB=16*1024*1024;
async function bounded(r,max){if(!r.ok||Number(r.headers.get('content-length')??0)>max)throw fault('specialist_creative_response_unverified');const x=r.body?.getReader();if(!x)throw fault('specialist_creative_response_unverified');const chunks=[];let n=0;try{for(;;){const z=await x.read();if(z.done)break;n+=z.value.length;if(n>max)throw fault('specialist_creative_response_unverified');chunks.push(Buffer.from(z.value));}}finally{await x.cancel().catch(()=>{});}return Buffer.concat(chunks);}
const readJson=async(r,max=65536)=>JSON.parse((await bounded(r,max)).toString('utf8'));
const crc32=b=>{let c=0xffffffff;for(const x of b){c^=x;for(let j=0;j<8;j++)c=c>>>1^((c&1)?0xedb88320:0);}return(c^0xffffffff)>>>0;};
export function validPng(b){if(b.length<57||b.length>MAX_IMAGE||!b.subarray(0,8).equals(PNG))return false;let i=8,ihdr=false,idat=false;while(i+12<=b.length){const n=b.readUInt32BE(i),end=i+12+n;if(end>b.length)return false;const tag=b.subarray(i+4,i+8).toString(),data=b.subarray(i+8,i+8+n);if(!/^[A-Za-z]{4}$/.test(tag)||crc32(b.subarray(i+4,i+8+n))!==b.readUInt32BE(i+8+n))return false;if(!ihdr){if(tag!=='IHDR'||n!==13||!data.readUInt32BE(0)||data.readUInt32BE(0)>4096||!data.readUInt32BE(4)||data.readUInt32BE(4)>4096||![0,2,3,4,6].includes(data[9])||data[10]||data[11]||data[12]>1)return false;ihdr=true;}else if(tag==='IHDR')return false;if(tag==='IDAT'&&n)idat=true;if(tag==='IEND')return n===0&&idat&&end===b.length;i=end;}return false;}
export function validGlb(b){if(b.length<24||b.length>MAX_GLB||b.subarray(0,4).toString()!=='glTF'||b.readUInt32LE(4)!==2||b.readUInt32LE(8)!==b.length)return false;const len=b.readUInt32LE(12);if(len%4||20+len>b.length||b.subarray(16,20).toString()!=='JSON')return false;try{const d=JSON.parse(b.subarray(20,20+len).toString().trim());if(d.asset?.version!=='2.0'||!Array.isArray(d.meshes)||!d.meshes.length||!d.meshes.every(m=>Array.isArray(m.primitives)&&m.primitives.length&&m.primitives.every(p=>p.attributes&&Number.isInteger(p.attributes.POSITION)))||[...(d.buffers??[]),...(d.images??[])].some(x=>x.uri!==undefined))return false;let at=20+len;if(!Array.isArray(d.buffers)||d.buffers.length!==1||!Number.isSafeInteger(d.buffers[0].byteLength)||d.buffers[0].byteLength<=0)return false;if(at<b.length){if(at+8>b.length||b.readUInt32LE(at)%4||b.readUInt32LE(at)+at+8!==b.length||b.readUInt32LE(at+4)!==0x004e4942||d.buffers[0].byteLength>b.readUInt32LE(at)||b.readUInt32LE(at)-d.buffers[0].byteLength>3)return false;}else return false;return true;}catch{return false;}}
const taskId=x=>typeof x==='string'&&/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(x);
const safeCDN=x=>{try{const u=new URL(x);return u.protocol==='https:'&&u.hostname==='cdn.tripo3d.ai'&&!u.username&&!u.password&&!u.port&&!u.hash&&u.pathname.endsWith('.glb')}catch{return false;}};
const promptSafe=p=>typeof p==='string'&&p.trim().length>0&&Buffer.byteLength(p)<=6000&&!/(?:sk-[A-Za-z0-9_-]{18,}|gh[pousr]_[A-Za-z0-9]{20,}|AIza[A-Za-z0-9_-]{30,}|-----BEGIN [A-Z ]*PRIVATE KEY-----)/.test(p);
export function createCreativeSpecialists({budget,env,store,artifacts,fetchImpl=fetch,now=Date.now}) {
 const configured=id=>!!store?.tx&&!!artifacts?.put&&budget.configured(id);
 const quote=id=>configured(id)?CREATIVE[id]?.reserve??null:null;
 const request=(url,opts)=>fetchImpl(url,{...opts,redirect:'error',signal:AbortSignal.timeout(45000)});
 async function remember(op,row){return store.tx(s=>{s??={};s.creativeOps??={};const k=sha(op);if(!s.creativeOps[k]&&Object.keys(s.creativeOps).length>=64)throw fault('specialist_creative_capacity');s.creativeOps[k]=row;return {state:s,value:true};});}
 async function existing(op){return store.tx(s=>({state:s,value:s?.creativeOps?.[sha(op)]??null}));}
 async function run(id,{role,prompt,operation,reference},reservation){const c=CREATIVE[id];if(!c||!configured(id)||role!==c.roles[0]||!promptSafe(prompt)||reservation!==c.reserve)throw fault('specialist_creative_not_ready',0);
  if(reference&&(!budget.referenceApproved?.()||id!=='tripo'||reference.verified!==true||reference.mime!=='image/png'||!['nano-banana.png','flux-pro.png'].includes(reference.name)||!/^[a-f0-9]{64}$/.test(reference.id??'')||!/^[a-f0-9]{64}$/.test(reference.sha256??'')||!Number.isSafeInteger(reference.size)||reference.size<1||reference.size>MAX_IMAGE||!Number.isSafeInteger(reference.chunks)||reference.chunks!==Math.ceil(reference.size/(320*1024))))throw fault('specialist_creative_reference_not_ready',0);
  const previous=await existing(operation);if(previous&&previous.id!==id)throw fault('specialist_creative_conflict',0);if(previous?.phase==='completed')return previous.result;
  if(previous?.phase==='submitting'||previous?.phase==='uncertain')throw fault('specialist_creative_uncertain',reservation);
  let row=previous;const key=env[c.key],headers={'content-type':'application/json',Authorization:'Bearer '+key};
  try {
   if(!row){await budget.reserve(id,operation,reservation);await remember(operation,{id,phase:'submitting'}); // atomic shared reserve prohibits second POST even after crash
    if(id==='nano_banana'){
     const d=await readJson(await request('https://generativelanguage.googleapis.com/v1beta/interactions',{method:'POST',headers:{'content-type':'application/json','x-goog-api-key':key,'Api-Revision':'2026-05-20'},body:JSON.stringify({model:c.model,input:[{type:'text',text:prompt}],response_format:{type:'image',image_size:'1K',aspect_ratio:'1:1'},generation_config:{thinking_level:'minimal'}})}),6*1024*1024);
     const imgs=(d.steps??[]).filter(x=>x.type==='model_output').flatMap(x=>x.content??[]).filter(x=>x.type==='image');
     if(d.status!=='completed'||d.model!==c.model||imgs.length!==1||imgs[0].mime_type!=='image/png'||typeof imgs[0].data!=='string')throw fault('specialist_creative_response_unverified');
     const b=Buffer.from(imgs[0].data,'base64');if(!validPng(b))throw fault('specialist_creative_artifact_invalid');const receipt=await artifacts.put(operation,b,'image/png','nano-banana.png');
     // Actual billed token categories are not yet independently verified; retain complete preauthorized worst-case reserve.
     await budget.settle(id,operation,undefined);const result={text:'Görsel dosyası doğrulandı; maliyet üst sınırı ayrıldı.',model:c.model,cost:reservation,estimated:true,proof:{artifact:receipt}};await remember(operation,{id,phase:'completed',result});return result;
    }
    if(id==='flux_pro'){
     const d=await readJson(await request('https://api.bfl.ai/v1/flux-pro-1.1',{
      method:'POST',headers:{'content-type':'application/json','x-key':key},
      body:JSON.stringify({prompt,width:1024,height:1024,output_format:'png',prompt_upsampling:false})
     }));
     const url=new URL(d.polling_url);
     if(!taskId(d.id)||!/^api(?:\.[a-z0-9-]+)?\.bfl\.ai$/.test(url.hostname)||url.protocol!=='https:'||url.port||url.username||url.password||url.pathname!=='/v1/get_result'||url.search!=='?id='+d.id)throw fault('specialist_creative_response_unverified');
     row={id,phase:'poll',taskId:d.id,origin:url.origin,started:now()};
     await remember(operation,row);
     return {pending:true,cost:0};
    }
    let input=null;
    if(reference){const chunks=[];for(let i=0;i<reference.chunks;i++){const x=await artifacts.get(reference.id,i);if(!x||x.sha256!==reference.sha256||x.index!==i||x.size!==reference.size||x.mime!=='image/png')throw fault('specialist_creative_reference_unverified');const b=Buffer.from(x.data,'base64');if(b.length!==Math.min(320*1024,reference.size-i*320*1024))throw fault('specialist_creative_reference_unverified');chunks.push(b);}const image=Buffer.concat(chunks);if(image.length!==reference.size||sha(image)!==reference.sha256||!validPng(image))throw fault('specialist_creative_reference_unverified');
     // Owner explicitly requested generated-reference transfer; upload only its verified PNG to the vendor's private file endpoint.
     const form=new FormData();form.set('file',new Blob([image],{type:'image/png'}),'reference.png');
     const upload=await readJson(await request('https://openapi.tripo3d.ai/v3/files',{method:'POST',headers:{Authorization:'Bearer '+key},body:form}));
     if(upload.code!==0||typeof upload.data?.file_token!=='string'||!/^file_[A-Za-z0-9_-]{3,140}$/.test(upload.data.file_token))throw fault('specialist_creative_reference_unverified');input=upload.data.file_token;
    }
    const d=await readJson(await request('https://openapi.tripo3d.ai/v3/generation/'+(input?'image-to-model':'text-to-model'),{method:'POST',headers,body:JSON.stringify({...(input?{input,upscale:true}:{prompt}),model:c.model,texture:true,pbr:true,texture_quality:'standard'})}));
    if(d.code!==0||!taskId(d.data?.task_id))throw fault('specialist_creative_response_unverified');row={id,phase:'poll',taskId:d.data.task_id,started:now(),reference:!!input};await remember(operation,row);
   }
   if(id==='flux_pro'){
    if(row.phase!=='poll'||!taskId(row.taskId)||now()-row.started>900000||!/^https:\/\/api(?:\.[a-z0-9-]+)?\.bfl\.ai$/.test(row.origin))throw fault('specialist_creative_uncertain');
    const d=await readJson(await request(row.origin+'/v1/get_result?id='+row.taskId,{method:'GET',headers:{'x-key':key}}));
    if(d.id!==row.taskId)throw fault('specialist_creative_response_unverified');
    if(d.status==='Pending')return {pending:true,cost:0};
    if(d.status!=='Ready'||typeof d.result?.sample!=='string')throw fault('specialist_creative_response_unverified');
    const u=new URL(d.result.sample);
    if(u.protocol!=='https:'||u.username||u.password||u.port||!/^delivery(?:-[a-z0-9-]+)?[.]bfl[.]ai$/.test(u.hostname))throw fault('specialist_creative_response_unverified');
    const b=await bounded(await request(u.href,{method:'GET'}),MAX_IMAGE);
    if(!validPng(b))throw fault('specialist_creative_artifact_invalid');
    const receipt=await artifacts.put(operation,b,'image/png','flux-pro.png');
    await budget.settle(id,operation,undefined);
    const result={text:'FLUX PNG doğrulandı.',model:c.model,cost:reservation,estimated:true,proof:{artifact:receipt}};
    await remember(operation,{id,phase:'completed',result});return result;
   }
   if(id!=='tripo'||row.phase!=='poll'||!taskId(row.taskId)||now()-row.started>900000)throw fault('specialist_creative_uncertain');
   const d=await readJson(await request('https://openapi.tripo3d.ai/v3/tasks/'+row.taskId,{method:'GET',headers})),t=d.data;if(d.code!==0||t?.task_id!==row.taskId)throw fault('specialist_creative_response_unverified');
   if(['queued','running'].includes(t.status))return {pending:true,cost:0};
   if(t.status!=='success'||t.progress!==100||row.reference===true&&t.type!=='image_to_model'||t.input?.model_version!==c.model||t.files_expired!==false||t.credits_consumed!==40||t.currency!=='USD'||String(t.cost_amount)!=='0.40'||!safeCDN(t.output?.model_url))throw fault('specialist_creative_response_unverified');
   const b=await bounded(await request(t.output.model_url,{method:'GET'}),MAX_GLB);if(!validGlb(b))throw fault('specialist_creative_artifact_invalid');
   const receipt=await artifacts.put(operation,b,'model/gltf-binary','tripo.glb');await budget.settle(id,operation,{cost:400000});const result={text:'GLB dosyası ve sağlayıcı makbuzu doğrulandı.',model:c.model,cost:400000,estimated:true,proof:{artifact:receipt}};await remember(operation,{id,phase:'completed',result});return result;
  }catch(e){if(e.code==='specialist_duplicate_operation')throw e;try{await budget.settle(id,operation,{uncertain:true});await remember(operation,{id,phase:'uncertain'});}catch{}throw fault(e.code??'specialist_creative_uncertain',reservation);}
 }
 return {configured,quote,run};
}

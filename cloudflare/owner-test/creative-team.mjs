// Pictures (Nano Banana 3, through the owner's OpenRouter connection) and 3D models (Tripo P2, the owner's own Tripo account).
// One paid request per step: the operation is written down before it is sent, so a restart can never order the same thing twice.
// https://developers.tripo3d.ai/en/models/p2 : 1.10 USD with a standard texture; "Failed and cancelled tasks are not charged."
import {createHash} from 'node:crypto';
import {openrouterImage,IMAGE_CEILING,secretText} from '../../server/src/ownerTest/openrouter-image.mjs';
import {validPng,validGlb} from './creative-specialists.mjs';
export const TRIPO_MODEL='P2-20260801',TRIPO_COST=1100000,TRIPO_URL='https://openapi.tripo3d.ai/v3';
const MAX_IMAGE=4*1024*1024,MAX_GLB=32*1024*1024,WAIT=900000;
const sha=x=>createHash('sha256').update(x).digest('hex'),fail=(code,cost,more={})=>Object.assign(Error(code),{code,cost,...more});
const uuid=x=>typeof x==='string'&&/^[A-Za-z0-9-]{16,64}$/.test(x);
const validJpeg=b=>b.length>1000&&b.length<=MAX_IMAGE&&b[0]===0xff&&b[1]===0xd8&&b[2]===0xff&&b.at(-2)===0xff&&b.at(-1)===0xd9;
const cdn=x=>{try{const u=new URL(x);return u.protocol==='https:'&&u.hostname==='cdn.tripo3d.ai'&&!u.username&&!u.password&&!u.port&&u.pathname.endsWith('.glb');}catch{return false;}};
async function bytes(r,max){
 if(!r.ok||Number(r.headers.get('content-length')??0)>max)throw fail('creative_file_unusable',0);
 const reader=r.body.getReader(),parts=[];let n=0;try{for(;;){const {done,value}=await reader.read();if(done)break;n+=value.length;if(n>max)throw fail('creative_file_unusable',0);parts.push(Buffer.from(value));}}finally{await reader.cancel().catch(()=>{});}return Buffer.concat(parts);
}
export function createCreativeTeam({vault,bridge,storage,artifacts,fetchImpl=(...a)=>fetch(...a),now=Date.now}){
 const ids=['nano_banana','tripo'],has=p=>ids.includes(p);
 const configured=p=>has(p)&&vault.connected(p)===true;
 const read=async op=>(await storage.read()).creativeOps?.[sha(op)]??null;
 const write=(op,row)=>storage.tx(s=>{s.creativeOps??={};const k=sha(op);if(row)s.creativeOps[k]=row;else delete s.creativeOps[k];const all=Object.keys(s.creativeOps);for(const old of all.slice(0,-60))if(old!==k)delete s.creativeOps[old];return null;});
 // Nothing was billed: the note is taken back and the step may ask again. Otherwise it stays, and nothing is ordered a second time.
 async function closed(op,e){await write(op,e?.cost===0?null:{phase:'uncertain',at:now()});throw e;}
 async function picture(op,prompt){
  await write(op,{phase:'sent',at:now()});let r;
  try{r=vault.viaServer('nano_banana')?await bridge.rpc('image',{prompt},{timeout:180000}):await openrouterImage({key:vault.keyOf('nano_banana'),prompt,fetchImpl});}catch(e){return closed(op,e);}
  const b=Buffer.from(String(r.b64??''),'base64'),png=validPng(b);if(!png&&!validJpeg(b))return closed(op,fail('creative_file_unusable',Number.isSafeInteger(r.cost)?r.cost:undefined));
  const receipt=await artifacts.put(op,b,png?'image/png':'image/jpeg',png?'nano-banana.png':'nano-banana.jpg');
  const result={text:'Görsel hazır.',model:r.model,proof:{artifact:receipt}};await write(op,{phase:'done',at:now(),result});return {...result,cost:r.cost,estimated:r.cost===undefined};
 }
 const auth=()=>({'content-type':'application/json',Authorization:'Bearer '+vault.keyOf('tripo')});
 async function tripo(path,o){
  let r,j;try{r=await fetchImpl(TRIPO_URL+path,{redirect:'error',signal:AbortSignal.timeout(45000),headers:auth(),...o});}catch{throw fail('provider_network');}
  try{j=JSON.parse((await r.text()).slice(0,65536));}catch{j=null;}
  if(r.ok&&j?.code===0)return j.data??{};
  // 2010 is Tripo's own number for "not enough credit".
  throw fail(j?.code===2010||r.status===402?'provider_balance':r.status===401||r.status===403?'provider_auth':r.status===429?'provider_rate_limit':r.status>=500?'provider_upstream':'provider_request_rejected',r.status>=500?undefined:0);
 }
 async function order(op,prompt){
  await write(op,{phase:'sent',at:now()});let d;
  try{d=await tripo('/generation/text-to-model',{method:'POST',body:JSON.stringify({prompt,model:TRIPO_MODEL,texture:true,pbr:true,texture_quality:'standard'})});}catch(e){return closed(op,e);}
  if(!uuid(d.task_id))return closed(op,fail('provider_response_invalid'));
  await write(op,{phase:'making',at:now(),taskId:d.task_id});return {pending:true,cost:TRIPO_COST,estimated:true};
 }
 async function look(op,row){
  if(now()-row.at>WAIT)throw fail('creative_timeout',0);
  let t;try{t=await tripo('/tasks/'+row.taskId,{method:'GET'});}catch(e){if(['provider_network','provider_upstream','provider_rate_limit'].includes(e.code))return {pending:true,cost:0};throw fail(e.code,0);}
  if(['failed','cancelled','banned','expired'].includes(t.status)){await write(op,{phase:'uncertain',at:now()});throw fail('creative_refused',0,{refund:true});}
  if(t.status!=='success')return {pending:true,cost:0};
  if(t.task_id!==row.taskId||t.files_expired===true||!cdn(t.output?.model_url))throw fail('provider_response_invalid',0);
  let b;try{b=await bytes(await fetchImpl(t.output.model_url,{method:'GET',redirect:'error',signal:AbortSignal.timeout(90000)}),MAX_GLB);}catch(e){if(e?.code)throw e;return {pending:true,cost:0};}
  if(!validGlb(b,MAX_GLB))throw fail('creative_file_unusable',0);
  const receipt=await artifacts.put(op,b,'model/gltf-binary','tripo.glb'),result={text:'3D model hazır (GLB).',model:TRIPO_MODEL,proof:{artifact:receipt}};
  await write(op,{phase:'done',at:now(),result});return {...result,cost:0,estimated:true};
 }
 return {has,configured,
  // An order that is being made is already paid; looking at it again costs nothing.
  estimate:(p,ctx)=>!configured(p)?null:ctx?.creativePending===true?0:p==='tripo'?TRIPO_COST:IMAGE_CEILING,
  async call(p,ctx){
   const op=ctx?.creativeOperation,prompt=String(ctx?.instruction||ctx?.prompt||'').trim().slice(0,p==='tripo'?1000:3000);
   if(!configured(p))throw fail('provider_not_configured',0);if(typeof op!=='string'||!op||!prompt||secretText.test(prompt)||ctx.role!==(p==='tripo'?'model3d':'image'))throw fail('provider_request_rejected',0);
   const row=await read(op);if(row?.phase==='done')return {...row.result,cost:0,estimated:true};
   if(row?.phase==='making')return look(op,row);if(row)throw fail('creative_uncertain',0);
   return p==='tripo'?order(op,prompt):picture(op,prompt);
  }};
}

// UNMOUNTED candidate. No production Worker routing is changed by this file.
import {PLAY_OWNER_READ_SCOPES} from './play-owner-binding-candidate.mjs';
const ROOT='/play-owner-candidate/v1/';
const limit=16_384, scopeSet=new Set(PLAY_OWNER_READ_SCOPES);
const routes=new Set(['begin','claim','inspect','approve','consume','challenge','read','revoke']);
const json=(status,data)=>new Response(JSON.stringify(data),{status,headers:{'content-type':'application/json; charset=utf-8','cache-control':'no-store','x-content-type-options':'nosniff'}});
const deny=(status=403)=>json(status,{ok:false,error:'play_owner_request_denied'});
async function body(req){
 if(!req.headers.get('content-type')?.toLowerCase().startsWith('application/json')||Number(req.headers.get('content-length')??0)>limit||!req.body)throw Error('request_invalid');
 const reader=req.body.getReader(),decoder=new TextDecoder('utf-8',{fatal:true});let size=0,out='';
 try{for(;;){const {done,value}=await reader.read();if(done)break;size+=value.length;if(size>limit){await reader.cancel();throw Error('request_invalid');}out+=decoder.decode(value,{stream:true});}
 out+=decoder.decode();const data=JSON.parse(out);if(!data||Array.isArray(data)||typeof data!=='object')throw Error('request_invalid');return data;}finally{reader.releaseLock();}
}
const safeText=(v,max=80)=>typeof v==='string'?v.slice(0,max):'';
const project=(scope,v)=>{
 // Only hard-coded non-secret result DTOs; no arbitrary provider, task payload or configuration.
 if(scope==='profile.read')return {displayName:safeText(v?.displayName),workspaceReady:v?.workspaceReady===true};
 if(scope==='team.read')return {members:Array.isArray(v?.members)?v.members.slice(0,20).map(m=>({name:safeText(m?.name),role:safeText(m?.role),available:m?.available===true})):[]};
 if(scope==='connections.status.read')return {connections:Array.isArray(v?.connections)?v.connections.slice(0,30).map(c=>({label:safeText(c?.label),connected:c?.connected===true})):[]};
 throw Error('scope_invalid');
};
export function createPlayOwnerRouteCandidate({api,admit,readViews}){
 if(typeof admit!=='function'||!api||!readViews||PLAY_OWNER_READ_SCOPES.some(s=>typeof readViews[s]!=='function'))throw Error('play_owner_route_configuration_invalid');
 return async req=>{
  const u=new URL(req.url),route=u.pathname.startsWith(ROOT)?u.pathname.slice(ROOT.length):'';
  if(req.method!=='POST'||!routes.has(route)||u.search||u.protocol!=='https:')return deny(404);
  try{
   // Must be a trusted server admission/rate-limit policy, not a client-provided boolean.
   if(await admit(req,route)!==true)return deny(429);
   const b=await body(req),ownerCredential={token:(/^Bearer (apxownertest1\.[A-Za-z0-9_-]{43})$/.exec(req.headers.get('authorization')??'')??[])[1],deviceSignature:b.ownerSignature};
   let v;
   if(route==='begin')v=await api.begin(b.publicKey);
   else if(route==='claim')v=await api.claim({nonce:b.nonce,idToken:b.idToken,deviceSignature:b.deviceSignature});
   else if(route==='inspect')v=await api.inspect({ownerCredential,nonce:b.nonce});
   else if(route==='approve')v=await api.approve({ownerCredential,nonce:b.nonce,subject:b.subject,keyFingerprint:b.keyFingerprint,approved:b.approved});
   else if(route==='consume')v=await api.consume({nonce:b.nonce,idToken:b.idToken,deviceSignature:b.deviceSignature});
   else if(route==='challenge')v=await api.requestChallenge({bindingId:b.bindingId,scope:b.scope});
   else if(route==='revoke')v=await api.revoke({ownerCredential,bindingId:b.bindingId});
   else if(route==='read'){
    if(!scopeSet.has(b.scope))return deny();
    const principal=await api.authorizeRead({bindingId:b.bindingId,nonce:b.nonce,scope:b.scope,idToken:b.idToken,deviceSignature:b.deviceSignature});
    if(!principal||principal.scope!==b.scope)return deny();
    const data=project(principal.scope,await readViews[principal.scope](principal));
    if(!await api.stillAuthorized({bindingId:b.bindingId,principal}))return deny();
    v=data;
   }
   return v?json(200,{ok:true,result:v}):deny();
  }catch{return deny(400);}
 };
}

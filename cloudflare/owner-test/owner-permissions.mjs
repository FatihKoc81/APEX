// Authenticated owner preference, never a provider credential or OAuth grant.
// Everything defaults to denied; a disconnected provider cannot be enabled here.
import {randomBytes,createHash} from 'node:crypto';
const repo=/^FatihKoc81\/[A-Za-z0-9._-]{1,90}$/i;
const definitions=Object.freeze({
 github_read:{title:'GitHub depo envanteri',description:'Sadece bağlanmış hesaptaki depo adları ve metadata; dosya içeriği veya yazma yok.',mode:'standing',implemented:true},
 github_candidate_write:{title:'GitHub aday dalında kod değişikliği',description:'Yalnız seçtiğin depo, sunucu tarafından doğrulanmış dosya kapsamı ve bağımsız CI; main, workflow ve üretim yasak.',mode:'standing',implemented:true},
 test_apk_build:{title:'Test APK derleme ve doğrulama',description:'İzole, doğrulanmış derleme/test bağlayıcısı gerekli. İzin tek başına derleme çalıştırmaz.',mode:'standing',implemented:false},
 test_apk_sign:{title:'Test APK imzalama',description:'Ayrı korumalı imzalama ortamı ve mevcut Test sertifikası gerekli. Anahtarlar APEX’e kopyalanmaz.',mode:'standing',implemented:false},
 play_release:{title:'Google Play sürüm gönderimi',description:'Her uygulama, sürüm ve kanal için açık talimat ve resmî Android Publisher erişimi gerekir. Üretim otomatik açılmaz.',mode:'per_release',implemented:false},
 ftv_nightly:{title:'F TV her gece 03:00',description:'Europe/Istanbul 03:00. Teşhis, doğrulanmış aday yama, test ve aynı imzalı APK için gerçek çalışan bağlayıcı gerekir; bu ekran tek başına işi etkinleştirmez.',mode:'standing',implemented:false}
});
const known=id=>typeof id==='string'&&Object.hasOwn(definitions,id);
const normScope=(id,scope)=>id==='github_read'&&scope==='catalog_metadata'?scope:id==='github_candidate_write'&&repo.test(scope??'')?scope.toLowerCase():null;
const opRe=/^[A-Za-z0-9_:-]{8,160}$/;
const key=(id,scope)=>id+':'+scope, digest=x=>createHash('sha256').update(x).digest('hex'),uid=()=>randomBytes(16).toString('base64url');
function stateOf(raw){
 if(raw===undefined||raw===null)return {revision:0,grants:{},audit:[]};
 if(!Number.isSafeInteger(raw.revision)||raw.revision<0||!raw.grants||!Array.isArray(raw.audit)||raw.audit.length>120||Object.keys(raw.grants).length>80)throw Error('owner_permission_state_invalid');
 return raw;
}
const add=(s,row)=>{s.audit.push(row);if(s.audit.length>120)s.audit=s.audit.slice(-120);};
export function createOwnerPermissions({storage,readiness,now=Date.now}={}){
 if(!storage?.read||!storage?.tx||typeof readiness!=='function')throw Error('owner_permission_storage_required');
 async function actual(id){if(!known(id)||!definitions[id].implemented)return [];try{const rows=await readiness(id);return [...new Set((Array.isArray(rows)?rows:[]).map(s=>normScope(id,s)).filter(Boolean))].slice(0,80);}catch{return [];}}
 async function list(){const s=stateOf((await storage.read()).ownerPermissions),rows=[];for(const [id,d] of Object.entries(definitions)){const scopes=await actual(id);rows.push({id,...d,ready:scopes.length>0,scopes,grants:Object.values(s.grants).filter(g=>g.id===id).map(g=>({scope:g.scope,active:g.active,at:g.at,revision:g.revision}))});}return {revision:s.revision,capabilities:rows,audit:s.audit.slice(-20).reverse().map(({receipt,capability,scope,event,at,status})=>({receipt,capability,scope,event,at,status}))};}
 async function control({id,scope,action,revision,approved}={},actor=''){
  if(!known(id)||definitions[id].mode!=='standing'||!['grant','revoke'].includes(action)||approved!==true||!Number.isSafeInteger(revision)||!actor)return null;
  const target=normScope(id,scope);if(!target)return null;
  if(action==='grant'&&!(await actual(id)).includes(target))return null;
  return storage.tx(s=>{const st=stateOf(s.ownerPermissions);if(st.revision!==revision)return null;const k=key(id,target),existing=st.grants[k];if(action==='revoke'&&!existing)return null;if(action==='grant'&&!existing&&Object.keys(st.grants).length>=80)return null;const active=action==='grant';st.revision++;const receipt=uid();st.grants[k]={id,scope:target,active,at:now(),revision:st.revision};add(st,{receipt,capability:id,scope:target,event:action,at:now(),status:active?'active':'revoked',actor:digest(actor)});s.ownerPermissions=st;return {ok:true,revision:st.revision,receipt};});
 }
 async function allowed(id,scope){const target=normScope(id,scope);if(!target||!(await actual(id)).includes(target))return false;return stateOf((await storage.read()).ownerPermissions).grants[key(id,target)]?.active===true;}
 const denied=()=>Object.assign(Error('owner_capability_required'),{code:'owner_capability_required',cost:0});
 // The existing connector remains the authority for exact repository, branch, files, credentials,
 // CI provenance and idempotent operations. Preference only narrows that permission.
 async function use({id,scope,operation},fn){
  const target=normScope(id,scope);if(!target||typeof fn!=='function'||!opRe.test(operation??'')||!(await actual(id)).includes(target))throw denied();
  const op=digest(id+':'+target+':'+operation),receipt=await storage.tx(s=>{const st=stateOf(s.ownerPermissions),g=st.grants[key(id,target)];if(!g?.active)return null;const old=st.audit.find(r=>r.op===op&&r.event==='use');if(old){old.status='started';old.at=now();delete old.finishedAt;s.ownerPermissions=st;return old.receipt;}const receipt=uid();add(st,{receipt,capability:id,scope:target,event:'use',at:now(),status:'started',op,grantRevision:g.revision});s.ownerPermissions=st;return receipt;});
  if(!receipt)throw denied();
  // Immediately recheck both live connection and revocable grant before external action.
  let status='denied';try{if(!await allowed(id,target))throw denied();status='failed';const result=await fn();status='returned';return result;}finally{await storage.tx(s=>{const st=stateOf(s.ownerPermissions),row=st.audit.find(r=>r.receipt===receipt);if(row){row.status=status;row.finishedAt=now();}s.ownerPermissions=st;return null;});}
 }
 return {list,control,allowed,use};
}
// The nightly feature is not schedulable until every actual adapter and exclusive handoff is proven.
export const FTV_NIGHTLY=Object.freeze({repository:'FatihKoc81/F_TV',timeZone:'Europe/Istanbul',localTime:'03:00',mode:'diagnose_fix_verify_test_apk',play:false});
export function nextFtvNightly(now=Date.now()){
 // Turkey uses UTC+03:00 year-round; 03:00 local is midnight UTC.
 if(!Number.isFinite(now))throw Error('invalid_time');
 return (Math.floor(now/86400000)+1)*86400000;
}

// Owner-authorized one-use operator provisioning ONLY, never a login or general admin route.
import {createHash,timingSafeEqual} from 'node:crypto';
import {MANAGED_PROJECT} from './managed-antigravity.mjs';
export const GOOGLE_OPERATOR_PATH='/owner-test/google/operator-setup';
export const GOOGLE_OPERATOR_ORIGIN='https://apex-owner-test-isolated.fatihkoc7.workers.dev';
const FIVE=5*60*1000;
const sha=v=>createHash('sha256').update(v).digest('hex');
const codeOk=v=>typeof v==='string'&&/^[A-Za-z0-9_-]{43}$/.test(v)&&Buffer.from(v,'base64url').toString('base64url')===v;
const keyOk=v=>typeof v==='string'&&/^[A-Za-z0-9_-]{30,150}$/.test(v);
const match=(a,b)=>/^[a-f0-9]{64}$/.test(a??'')&&/^[a-f0-9]{64}$/.test(b??'')&&timingSafeEqual(Buffer.from(a,'hex'),Buffer.from(b,'hex'));
const headers={'Cache-Control':'no-store, max-age=0','Pragma':'no-cache','Referrer-Policy':'no-referrer','X-Content-Type-Options':'nosniff','X-Frame-Options':'DENY','Cross-Origin-Opener-Policy':'same-origin','Cross-Origin-Resource-Policy':'same-origin','Permissions-Policy':'clipboard-read=(), clipboard-write=(), camera=(), microphone=(), geolocation=()'};
const respond=(status,body)=>new Response(JSON.stringify(body),{status,headers:{...headers,'Content-Type':'application/json; charset=utf-8','Content-Security-Policy':"default-src 'none'; frame-ancestors 'none'; base-uri 'none'"}});
const deny=()=>respond(403,{state:'rejected'});
const script=`const f=document.querySelector('form'),k=document.getElementById('google-key'),tf=document.getElementById('setup-token'),c=document.getElementById('observed'),out=document.getElementById('result'),send=document.getElementById('submit');f.addEventListener('submit',async e=>{e.preventDefault();if(send.disabled)return;let token='',key='';send.disabled=true;out.textContent='Güvenli kayıt deneniyor…';try{const file=tf.files?.[0];if(!file||file.size>64||!c.checked)throw Error('form');token=(await file.text()).trim();key=k.value.trim();if(!/^[A-Za-z0-9_-]{43}$/.test(token)||!/^[A-Za-z0-9_-]{30,150}$/.test(key))throw Error('form');const response=await fetch(location.pathname,{method:'POST',credentials:'omit',cache:'no-store',redirect:'error',headers:{'Content-Type':'application/json'},body:JSON.stringify({code:token,key,projectId:'apex-isolated-test-fk26',freeTierObserved:true,billingNotEnabled:true,directOfficialClipboard:true})});const reply=await response.json();if(!response.ok||reply.state!=='provisioned')throw Error('rejected');out.textContent='Anahtar güvenli kaydedildi. Son dört karakter: '+String(reply.maskedSuffix||'')+'. Bağlantı parmak izi: '+String(reply.fingerprint||'')+'. Ücretsiz proje gözlemi kısa sürelidir; sürekli doğrulama gerektiğinde bağlantı bekler.';}catch{out.textContent='Kayıt doğrulanamadı. Kod veya proje yetkisini kontrol et; otomatik tekrar yok.';}finally{k.value='';tf.value='';token='';key='';c.checked=false;send.disabled=true;}});`;
const csp="default-src 'none'; script-src 'sha256-"+createHash('sha256').update(script).digest('base64')+"'; connect-src 'self'; form-action 'none'; frame-ancestors 'none'; base-uri 'none'; object-src 'none'";
function page(){return new Response(`<!doctype html><html lang="tr"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>APEX Google tek kullanımlık güvenli kurulum</title><main><h1>APEX — Google AI Studio</h1><p>Yalnız yetkilendirilmiş operatör için, mevcut <strong>APEX Isolated Test</strong> (apex-isolated-test-fk26) projesinin anahtarı. Faturalandırmayı açma, başka projeden anahtar kullanma. Anahtar veya kodu sohbete yazma.</p><form autocomplete="off"><p><label for="setup-token">Tek kullanımlık kurulum kodu dosyası</label><br><input id="setup-token" type="file" accept=".txt,text/plain" required></p><p><label for="google-key">Google AI Studio API anahtarı</label><br><input type="password" id="google-key" autocomplete="off" spellcheck="false" autocapitalize="none" maxlength="150" required></p><p><label><input id="observed" type="checkbox" required> Resmî AI Studio ekranında tam bu projenin Free tier olduğunu, faturalandırma açılmadığını ve anahtarın aynı projede oluşturulduğunu bizzat gördüm; resmî kopyala denetiminden doğrudan buraya yapıştırdım.</label></p><button id="submit" type="submit">Bir kez güvenli kaydet</button></form><p role="status" id="result"></p><p>Bu işlem sağlayıcı isteği başlatmaz, medya işleme izni vermez ve başka hesap açmaz. Anahtar şifreli saklanır. Gözlem süresi dolunca yeni yapay zekâ çağrısı yapılmaz.</p></main><script>${script}</script></html>`,{status:200,headers:{...headers,'Content-Type':'text/html; charset=utf-8','Content-Security-Policy':csp}});}
export function isGoogleOperatorRoute(method,path){return path===GOOGLE_OPERATOR_PATH&&['GET','POST'].includes(method);}
export function createGoogleOperatorBootstrap({storage,env,now=Date.now}){
 const config=()=>{const issued=Number(env.APEX_CF_TEST_GOOGLE_OPERATOR_ISSUED_AT_MS),expires=Number(env.APEX_CF_TEST_GOOGLE_OPERATOR_EXPIRES_AT_MS),hash=env.APEX_CF_TEST_GOOGLE_OPERATOR_CODE_SHA256,t=now();if(env.APEX_CF_TEST_GOOGLE_OPERATOR_APPROVED!=='true'||env.APEX_CF_TEST_MANAGED_ANTIGRAVITY_ENABLED!=='true'||!Number.isSafeInteger(issued)||!Number.isSafeInteger(expires)||issued>t||expires<=t||expires<=issued||expires-issued>FIVE||!/^[a-f0-9]{64}$/.test(hash??''))return null;return {issued,expires,hash};};
 return async({method,path,request,body})=>{
  if(!isGoogleOperatorRoute(method,path))return respond(404,{state:'unavailable'});const cfg=config(),url=new URL(request.url);
  if(!cfg||url.origin!==GOOGLE_OPERATOR_ORIGIN||url.pathname!==GOOGLE_OPERATOR_PATH||url.search||url.username||url.password)return respond(404,{state:'unavailable'});
  if(method==='GET')return page();
  // Exact same origin HTTPS browser POST only; reject URL token, cross-origin, form submissions and cookies.
  const origin=request.headers.get('Origin'),site=request.headers.get('Sec-Fetch-Site'),type=request.headers.get('Content-Type');
  if(origin!==GOOGLE_OPERATOR_ORIGIN||(site&&site!=='same-origin')||type!=='application/json'||request.headers.has('Cookie')||request.headers.has('Authorization'))return deny();
  if(!body||Object.keys(body).sort().join(',')!=='billingNotEnabled,code,directOfficialClipboard,freeTierObserved,key,projectId'||body.projectId!==MANAGED_PROJECT||body.freeTierObserved!==true||body.billingNotEnabled!==true||body.directOfficialClipboard!==true||!keyOk(body.key)||!codeOk(body.code)||!match(sha(body.code),cfg.hash))return deny();
  const t=now(),fingerprint=sha(body.key);const r=await storage.tx(s=>{
   // Revalidate clock/config inside the atomic transaction; one code can never be replayed even after restart.
   const live=config();if(!live||live.hash!==cfg.hash)return {state:'rejected'};
   const m=s.managedAntigravity??(s.managedAntigravity={version:1,key:null,jobs:[],daily:null,blocked:null});
   const used=m.operatorUsed??(m.operatorUsed={});if(used[cfg.hash])return {state:'rejected'};
   // Mark consumed even if this authorized operation encounters existing key/work conflict. No automatic retry.
   if(Object.keys(used).length>=64)return {state:'rejected'};used[cfg.hash]=t;
   if(m.blocked||m.jobs.some(j=>!['completed','failed','cancelled','incomplete','requires_action','requires_continuation'].includes(j.state))||m.key&&m.key.fingerprint!==fingerprint)return {state:'rejected'};
   if(!m.key)m.key={value:body.key,fingerprint,projectId:MANAGED_PROJECT,createdAt:t};
   // Operator directly witnessed exact project Free tier and copied newly created key into protected field.
   // This observation is NOT an official live billing check; very short freshness, never override configured live verifier.
   m.operatorBinding={projectId:MANAGED_PROJECT,keySha256:fingerprint,operatorCodeHash:cfg.hash,provisionedAt:t};
   m.operatorAttestation={projectId:MANAGED_PROJECT,source:'google-ai-studio-operator-clipboard',tier:'free',billingDisabled:true,ownerApproved:true,verifiedAt:t,expiresAt:t+FIVE,operatorCodeHash:cfg.hash,keySha256:fingerprint};
   return {state:'provisioned',maskedSuffix:body.key.slice(-4),fingerprint,expiresAt:t+FIVE};
  });
  return r.state==='provisioned'?respond(200,r):deny();
 };
}

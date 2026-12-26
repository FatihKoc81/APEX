// Owner-only OpenRouter OAuth PKCE. No raw API key crosses the Android or browser boundary.
// The dedicated free route is price-checked and cannot use this grant for paid models.
import {randomBytes,createHash,timingSafeEqual} from 'node:crypto';
export const OPENROUTER_CALLBACK='https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/providers/openrouter/callback';
const token=()=>randomBytes(32).toString('base64url'),sha=x=>createHash('sha256').update(x).digest('hex'),eq=(a,b)=>typeof a==='string'&&typeof b==='string'&&a.length===b.length&&timingSafeEqual(Buffer.from(a),Buffer.from(b));
const prefix=/^sk-or-v1-[A-Za-z0-9_-]{32,130}$/,id=/^[A-Za-z0-9_-]{43}$/,codeRe=/^[A-Za-z0-9._~-]{8,1500}$/;
const MAX_CAP=0.01,TTL=30*86400000,AUTH_TTL=10*60000;
const err=code=>Object.assign(Error(code),{code,cost:0});
async function boundedJson(r){
 if(!r.ok||Number(r.headers?.get?.('content-length')??0)>65536)throw err('openrouter_response_invalid');
 if(!r.body?.getReader)return r.json();
 const reader=r.body.getReader(),chunks=[];let n=0;try{for(;;){const {done,value}=await reader.read();if(done)break;n+=value.byteLength;if(n>65536)throw err('openrouter_response_invalid');chunks.push(Buffer.from(value));}}finally{await reader.cancel().catch(()=>{});}
 return JSON.parse(Buffer.concat(chunks).toString('utf8'));
}
export function createOwnerOpenRouterOAuth({storage,now=Date.now,fetchImpl=fetch}={}){
 if(!storage?.read||!storage?.tx)throw Error('openrouter_storage_required');
 let current=null;
 async function initialize(){current=(await storage.read()).openrouterFree?.grant??null;}
 const key=()=>current?.expiresAt>now()&&prefix.test(current.key??'')?current.key:'';
 async function begin({approved,freeOnly}={},actor=''){
  if(approved!==true||freeOnly!==true||!actor)throw err('openrouter_approval_required');
  const state=token(),verifier=token(),u=new URL('https://openrouter.ai/auth');
  const ok=await storage.tx(s=>{s.openrouterFree??={};if(s.openrouterFree.grant?.expiresAt>now()||s.openrouterFree.pending?.status==='exchanging'&&s.openrouterFree.pending.expiresAt>now())return false;s.openrouterFree.pending={stateHash:sha(state),verifier,actorHash:sha(actor),expiresAt:now()+AUTH_TTL,status:'pending'};return true;});
  if(!ok)throw err('openrouter_connection_busy');
  u.searchParams.set('callback_url',OPENROUTER_CALLBACK);u.searchParams.set('state',state);u.searchParams.set('code_challenge',createHash('sha256').update(verifier).digest('base64url'));u.searchParams.set('code_challenge_method','S256');
  // Provider's OAuth prefill requires positive credit cap. APEX itself permits exactly zero-price calls only.
  // Verify the real issued key cap before accepting it; no purchase or paid inference is performed.
  u.searchParams.set('limit',String(MAX_CAP));u.searchParams.set('expiration','30-days');u.searchParams.set('key_label','APEX Test - Free only');
  return {url:u.href,expiresIn:AUTH_TTL/1000};
 }
 async function finish({state,code}={}){
  if(!id.test(state??'')||!codeRe.test(code??''))throw err('openrouter_callback_invalid');
  const claim=token(),pending=await storage.tx(s=>{const p=s.openrouterFree?.pending;if(!p||p.status!=='pending'||p.expiresAt<=now()||!eq(p.stateHash,sha(state)))return null;p.status='exchanging';p.claim=claim;return {verifier:p.verifier,expiresAt:p.expiresAt};});
  if(!pending)throw err('openrouter_callback_invalid');
  let receivedHash=null;
  try{
   const r=await fetchImpl('https://openrouter.ai/api/v1/auth/keys',{method:'POST',redirect:'error',signal:AbortSignal.timeout(15000),headers:{'content-type':'application/json'},body:JSON.stringify({code,code_verifier:pending.verifier,code_challenge_method:'S256'})});
   if(!r.ok)throw err('openrouter_exchange_failed');const secret=(await boundedJson(r))?.key;if(!prefix.test(secret??''))throw err('openrouter_exchange_failed');
   receivedHash=sha(secret);
   const m=await fetchImpl('https://openrouter.ai/api/v1/key',{method:'GET',redirect:'error',signal:AbortSignal.timeout(10000),headers:{Authorization:'Bearer '+secret,Accept:'application/json'}});
   if(!m.ok)throw err('openrouter_limit_unverified');const d=(await boundedJson(m))?.data;
   const limit=d?.limit,usage=d?.usage;
   if(typeof limit!=='number'||limit<0||limit>MAX_CAP||typeof usage!=='number'||usage!==0||d?.is_management_key===true)throw err('openrouter_limit_unverified');
   const grant={key:secret,keyHash:receivedHash,verifiedAt:now(),expiresAt:now()+TTL,maxProviderLimit:limit};
   const saved=await storage.tx(s=>{const p=s.openrouterFree?.pending;if(p?.claim!==claim||p.status!=='exchanging'||p.expiresAt<=now())return false;s.openrouterFree.grant=grant;delete s.openrouterFree.pending;delete s.openrouterFree.rejectedKeyHash;return true;});
   if(!saved)throw err('openrouter_callback_invalid');current=grant;return true;
  }catch(e){await storage.tx(s=>{if(s.openrouterFree?.pending?.claim===claim){delete s.openrouterFree.pending;if(receivedHash)s.openrouterFree.rejectedKeyHash=receivedHash;}else if(receivedHash&&!s.openrouterFree?.grant){s.openrouterFree??={};s.openrouterFree.rejectedKeyHash=receivedHash;}return null;});throw err(e?.code??'openrouter_exchange_failed');}
 }
 async function status(){
  const r=(await storage.read()).openrouterFree??{};const g=r.grant;const hashValue=g?.keyHash??r.rejectedKeyHash;
  return {connected:!!key(),state:key()?'key_verified':r.pending?.expiresAt>now()?'authorization_pending':r.rejectedKeyHash?'provider_limit_unverified':'disconnected',expiresAt:key()?g.expiresAt:null,manageUrl:/^[a-f0-9]{64}$/.test(hashValue??'')?'https://openrouter.ai/keys/'+hashValue:null};
 }
 async function disconnect({approved}={}){if(approved!==true)throw err('openrouter_approval_required');const previous=await storage.tx(s=>{const g=s.openrouterFree?.grant??null;const previousHash=g?.keyHash??s.openrouterFree?.rejectedKeyHash;delete s.openrouterFree;return previousHash??null;});current=null;return {disconnected:true,remoteRevoked:false,manageUrl:/^[a-f0-9]{64}$/.test(previous??'')?'https://openrouter.ai/keys/'+previous:null};}
 return {initialize,key,begin,finish,status,disconnect};
}

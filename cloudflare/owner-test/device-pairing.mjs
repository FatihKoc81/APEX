import {createHash,timingSafeEqual,randomBytes,verify} from 'node:crypto';
import {createOwnerStore,ownerDeviceKey} from '../../server/src/ownerTest/store.mjs';
const PATH='apexOwnerTest/enrollment-v1',sha=v=>createHash('sha256').update(v).digest('hex'),nonce=()=>randomBytes(32).toString('base64url'),validNonce=v=>typeof v==='string'&&/^[A-Za-z0-9_-]{43}$/.test(v),safeEq=(a,b)=>typeof a==='string'&&typeof b==='string'&&timingSafeEqual(Buffer.from(sha(a)),Buffer.from(sha(b)));
// Optional *alternative* to Google owner enrollment, not a bypass. Never enable alongside Google mode.
// Setup authorization is a separately approved private, high entropy one-time code; first-device only.
export function createOwnerDevicePairing({db,key,ownerSub,setupCodeHash,now=Date.now}){
 if(!db||!Buffer.isBuffer(key)||key.length!==32||!/^paired_[A-Za-z0-9_-]{24,90}$/.test(ownerSub??'')||!/^[a-f0-9]{64}$/.test(setupCodeHash??''))throw Error('pairing_configuration_invalid');const store=createOwnerStore({db,secretKey:key,ownerSub,now});
 const proof=(action,n,k,sig)=>{try{return validNonce(n)&&typeof sig==='string'&&/^[A-Za-z0-9_-]{70,120}$/.test(sig)&&verify('sha256',Buffer.from('apex-isolated-device-pair-v1\n'+action+'\n'+n+'\n'+sha(k)),ownerDeviceKey(k),Buffer.from(sig,'base64url'));}catch{return false;}};
 async function begin(code,publicKey){if(!validNonce(code)||!safeEq(sha(code),setupCodeHash)||!ownerDeviceKey(publicKey))return null;const n=nonce(),t=now();return db.transaction(async tx=>{let r=await tx.get(PATH);if(r?.subject||r?.mode&&r.mode!=='paired-device'||Number(r?.attempts??0)>=3||r?.last&&t-r.last<10000||r?.first&&t-r.first>900000)return null;tx.set(PATH,{mode:'paired-device',attempts:Number(r?.attempts??0)+1,first:r?.first??t,last:t,challengeHash:sha(n),publicKey,expires:t+300000});return n;});}
 async function finish(n,sig){if(!validNonce(n))return false;const t=now();return db.transaction(async tx=>{const r=await tx.get(PATH);if(r?.mode!=='paired-device'||r.subject||r.expires<=t||!safeEq(r.challengeHash,sha(n)))return false;const ok=proof('enroll',n,r.publicKey,sig);tx.set(PATH,ok?{mode:'paired-device',subject:ownerSub,publicKey:r.publicKey,verifiedAt:t,adminUsed:true}:{mode:'paired-device',attempts:r.attempts,first:r.first,last:r.last,expires:0});return ok;});}
 async function beginLogin(ip){const r=await db.get(PATH);if(r?.mode!=='paired-device'||r.subject!==ownerSub||!ownerDeviceKey(r.publicKey))return null;return store.issue(ip);}
 async function login(n,sig){const r=await db.get(PATH);if(r?.mode!=='paired-device'||r.subject!==ownerSub||!ownerDeviceKey(r.publicKey)||!validNonce(n))return null;return store.consume(n,proof('login',n,r.publicKey,sig),r.publicKey);}
 return {begin,finish,beginLogin,login,store};
}

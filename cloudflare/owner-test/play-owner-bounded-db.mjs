// Bounded candidate-only aggregate inside the existing SQLite Durable Object.
// No schema migration: only one exact KV key is added; old state/task paths are read-only
// through the resolver and never written by this wrapper.
import {createHash} from 'node:crypto';
const STATE='apexPlayOwnerCandidate/v1/state-v1';
const path=/^apexPlayOwnerCandidate\/v1\/(pair|binding)\/[a-f0-9]{64}$/;
const hash=v=>createHash('sha256').update(v).digest('hex');
const clean=(s,t)=>({rows:Object.fromEntries(Object.entries(s?.rows??{}).filter(([k,v])=>path.test(k)&&v?.exp>t)),
 buckets:Object.fromEntries(Object.entries(s?.buckets??{}).filter(([,v])=>v?.exp>t)),global:s?.global?.exp>t?s.global:{n:0,exp:t+300000}});
export function createBoundedPlayOwnerCandidateDb(ownerDb,now=Date.now){
 if(typeof ownerDb?.transaction!=='function')throw Error('candidate_durable_storage_required');
 return {
  transaction:fn=>ownerDb.transaction(async tx=>{
   const t=now(),s=clean(await tx.get(STATE),t);
   const value=await fn({
    get:async p=>p==='apexOwnerTest/state-v1'?tx.get(p):path.test(p)?s.rows[p]??null:Promise.reject(Error('candidate_path_denied')),
    set:(p,v)=>{
     if(!path.test(p)||!v||!Number.isSafeInteger(v.exp)||v.exp<=t||v.exp>t+86460000||JSON.stringify(v).length>1800)throw Error('candidate_record_invalid');
     if(!s.rows[p]){
      const type=p.includes('/pair/')?'/pair/':'/binding/';
      const count=Object.keys(s.rows).filter(k=>k.includes(type)).length;
      if(count>=(type==='/pair/'?32:10))throw Error('candidate_record_limit');
     }
     s.rows[p]=v;
    },
    remove:p=>{if(!path.test(p))throw Error('candidate_path_denied');delete s.rows[p];}
   });
   // An unsuccessful operation still prunes expired entries; old state and tasks untouched.
   tx.set(STATE,s);return value;
  }),
  admit:(clientIp,route)=>ownerDb.transaction(async tx=>{
   const t=now(),s=clean(await tx.get(STATE),t),ip=typeof clientIp==='string'?clientIp.slice(0,64):'unknown',id=hash('play-owner:'+ip),b=s.buckets[id]??{n:0,exp:t+300000};
   if(b.n>=32||s.global.n>=96||(!s.buckets[id]&&Object.keys(s.buckets).length>=48)){tx.set(STATE,s);return false;}
   b.n++;s.global.n++;s.buckets[id]=b;tx.set(STATE,s);return true;
  })
 };
}

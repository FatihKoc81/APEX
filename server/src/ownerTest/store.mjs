import {createHash,createCipheriv,createDecipheriv,randomBytes} from 'node:crypto';
export const hash = v => createHash('sha256').update(v).digest('hex');
export const randomId=()=>randomBytes(32).toString('base64url');
const day=t=>Math.floor(t/86400000);
const STATE='apexOwnerTest/state-v1',ENROLL='apexOwnerTest/enrollment-v1',SOCIAL='apexSocialTest/state-v1';
const taskPath=id=>'apexOwnerTestTasks/'+hash(id);
const cleanState=(s,t)=>({deleted:s?.deleted===true,challenges:Object.fromEntries(Object.entries(s?.challenges??{}).filter(([,v])=>v.exp>t)),sessions:Object.fromEntries(Object.entries(s?.sessions??{}).filter(([,v])=>v.exp>t)),buckets:Object.fromEntries(Object.entries(s?.buckets??{}).filter(([,v])=>v.exp>t)),budget:s?.budget?.day===day(t)?s.budget:{day:day(t),n:0},challengeBudget:s?.challengeBudget?.day===day(t)?s.challengeBudget:{day:day(t),n:0},inflight:Object.fromEntries(Object.entries(s?.inflight??{}).filter(([,v])=>v.exp>t)),taskIndex:s?.taskIndex??{},active:s?.active??null});
// AES-GCM wrapper with authenticated task id; never store raw prompts or model outputs.
function encrypt(key,id,payload){const iv=randomBytes(12),c=createCipheriv('aes-256-gcm',key,iv);c.setAAD(Buffer.from('apex-owner-test:v1:'+id));const b=Buffer.concat([c.update(JSON.stringify(payload),'utf8'),c.final()]);return Buffer.concat([iv,c.getAuthTag(),b]).toString('base64url');}
function decrypt(key,id,blob){const b=Buffer.from(blob,'base64url');const c=createDecipheriv('aes-256-gcm',key,b.subarray(0,12));c.setAAD(Buffer.from('apex-owner-test:v1:'+id));c.setAuthTag(b.subarray(12,28));return JSON.parse(Buffer.concat([c.update(b.subarray(28)),c.final()]).toString('utf8'));}
export function createOwnerStore({db,secretKey,ownerSub,now=Date.now,dailyLimit=30}){
 if(!Buffer.isBuffer(secretKey)||secretKey.length!==32||typeof ownerSub!=='string'||!ownerSub)throw Error('owner_test_store_configuration');
 const ownerHash=hash('google-owner:'+ownerSub),valid=(s,token,t)=>!s.deleted&&s.sessions[hash(token)]?.owner===ownerHash&&s.sessions[hash(token)].exp>t;
 const state=async(tx,t)=>cleanState(await tx.get(STATE),t);
 const purgeTasks=(tx,s,t)=>{for(const [id,expiry]of Object.entries(s.taskIndex))if(expiry<=t){delete s.taskIndex[id];tx.remove(taskPath(id));if(s.active?.id===id)s.active=null;}};
 const getTask=async(tx,id)=>tx.get(taskPath(id));
 const taskOpen=(row,id)=>row&&row.owner===ownerHash?{...row,payload:decrypt(secretKey,id,row.payload)}:null;
 const taskSave=(tx,row,id,payload)=>tx.set(taskPath(id),{...row,payload:encrypt(secretKey,id,payload)});
 return {
  async issue(ip){const nonce=randomId(),t=now();return db.transaction(async tx=>{const s=await state(tx,t),bucket=hash('challenge-ip:'+ip),b=s.buckets[bucket]??{n:0,exp:t+300000};if(s.deleted||b.n>=8||s.challengeBudget.n>=300||Object.keys(s.challenges).length>=100||Object.keys(s.buckets).length>=200)return null;b.n++;s.challengeBudget.n++;s.buckets[bucket]=b;s.challenges[hash(nonce)]={exp:t+300000};purgeTasks(tx,s,t);tx.set(STATE,s);return nonce;});},
  async bindPublicNonce(reservation,nonce){const t=now();if(!/^[A-Za-z0-9_-]{43}$/.test(nonce))return false;return db.transaction(async tx=>{const s=await state(tx,t),old=s.challenges[hash(reservation)];if(s.deleted||!old||old.exp<=t||s.challenges[hash(nonce)])return false;delete s.challenges[hash(reservation)];s.challenges[hash(nonce)]={exp:old.exp};tx.set(STATE,s);return true;});},
  async consume(nonce,verified){const t=now(),token='apxownertest1.'+randomId();return db.transaction(async tx=>{const s=await state(tx,t),n=hash(nonce),c=s.challenges[n];if(s.deleted||!c)return null;delete s.challenges[n];if(!verified||c.exp<=t){tx.set(STATE,s);return null;}if(Object.keys(s.sessions).length>=20){tx.set(STATE,s);return null;}s.sessions[hash(token)]={owner:ownerHash,exp:t+1800000};tx.set(STATE,s);return token;});},
  async auth(token){return valid(cleanState(await db.get(STATE),now()),token,now());},
  async logout(token){const t=now();return db.transaction(async tx=>{const s=await state(tx,t),h=hash(token),active=s.active?.session===h?s.active:null;const row=active?await getTask(tx,active.id):null;if(s.deleted)return false;delete s.sessions[h];for(const [id,entry] of Object.entries(s.inflight))if(entry.session===h)delete s.inflight[id];if(active){s.active=null;if(row&&row.status==='running')tx.set(taskPath(active.id),{...row,status:'cancelled',lease:0});}tx.set(STATE,s);return true;});},
  // Clear only the isolated workspace. A durable nonidentifying tombstone blocks all old
  // tokens, pending writes, challenges and reuse of the one-time enrollment code.
  async deleteAccount(token){const t=now();return db.transaction(async tx=>{
    const s=await state(tx,t);
    if(!valid(s,token,t))return false;
    // Read all documents first to participate in optimistic conflict detection.
    await tx.get(ENROLL);await tx.get(SOCIAL);
    const ids=Object.keys(s.taskIndex);
    if(ids.length>40||ids.some(id=>!/^(task|job)_[A-Za-z0-9_-]{43}$/.test(id)))throw Error('owner_delete_index_invalid');
    for(const id of ids)tx.remove(taskPath(id));
    tx.set(STATE,{deleted:true});tx.set(ENROLL,{deleted:true});tx.set(SOCIAL,{deleted:true});
    return true;
  });},
  async reserve(token){const t=now(),id=randomId();return db.transaction(async tx=>{const s=await state(tx,t);if(!valid(s,token,t)||s.budget.n>=dailyLimit||Object.keys(s.inflight).length>=1||s.active?.lease>t)return null;s.budget.n++;s.inflight[id]={exp:t+180000,session:hash(token)};tx.set(STATE,s);return id;});},
  async release(token,id){const t=now();return db.transaction(async tx=>{const s=await state(tx,t);if(s.inflight[id]?.session!==hash(token))return false;delete s.inflight[id];tx.set(STATE,s);return true;});},
  async createTask(token,prompt){const t=now(),id='task_'+randomId();return db.transaction(async tx=>{const s=await state(tx,t);const old=s.active?.lease<=t?s.active:null;const oldRow=old?await getTask(tx,old.id):null;if(!valid(s,token,t)||s.active&&!old||Object.keys(s.inflight).length)return null;purgeTasks(tx,s,t);if(Object.keys(s.taskIndex).length>=40)return null;if(oldRow&&oldRow.status==='running'&&oldRow.expires>t)tx.set(taskPath(old.id),{...oldRow,status:'interrupted',lease:0});s.active={id,session:hash(token),lease:t+180000};s.taskIndex[id]=t+86400000;tx.set(STATE,s);taskSave(tx,{owner:ownerHash,status:'running',lease:t+180000,created:t,expires:t+86400000},id,{prompt,steps:[]});return id;});},
  async reserveTaskCall(token,id){const t=now();return db.transaction(async tx=>{const s=await state(tx,t),r=await getTask(tx,id);if(!valid(s,token,t)||s.active?.id!==id||s.active.session!==hash(token)||s.active.lease<=t||r?.status!=='running'||s.budget.n>=dailyLimit)return false;s.budget.n++;s.active.lease=t+180000;tx.set(STATE,s);tx.set(taskPath(id),{...r,lease:t+180000});return true;});},
  async readTask(token,id){const t=now();return db.transaction(async tx=>{const s=await state(tx,t),r=await getTask(tx,id);if(!valid(s,token,t)||!r||r.expires<=t||r.owner!==ownerHash)return null;if(r.status==='running'&&r.lease<=t){if(s.active?.id===id){s.active=null;tx.set(STATE,s);}tx.set(taskPath(id),{...r,status:'interrupted',lease:0});return taskOpen({...r,status:'interrupted'},id);}return taskOpen(r,id);});},
  async updateTask(token,id,payload,status='running'){const t=now();return db.transaction(async tx=>{const s=await state(tx,t),r=await getTask(tx,id);if(!valid(s,token,t)||s.active?.id!==id||s.active.session!==hash(token)||r?.status!=='running'||r.lease<=t)return false;const final=status!=='running';if(final){s.active=null;tx.set(STATE,s);}taskSave(tx,{...r,status,lease:final?0:r.lease},id,payload);return true;});},
  async createMediaJob(token,kind){const t=now(),id='job_'+randomId();return db.transaction(async tx=>{const s=await state(tx,t);if(!valid(s,token,t)||s.budget.n>=dailyLimit||Object.keys(s.inflight).length||s.active?.lease>t)return null;purgeTasks(tx,s,t);if(Object.keys(s.taskIndex).length>=40)return null;s.budget.n++;s.inflight[id]={exp:t+180000,session:hash(token)};s.taskIndex[id]=t+86400000;tx.set(STATE,s);taskSave(tx,{owner:ownerHash,status:'starting',kind,lease:t+180000,created:t,expires:t+86400000},id,{});return id;});},
  async attachMediaJob(token,id,payload){const t=now();return db.transaction(async tx=>{const s=await state(tx,t),r=await getTask(tx,id);if(!valid(s,token,t)||s.inflight[id]?.session!==hash(token)||r?.owner!==ownerHash||r.status!=='starting'||r.lease<=t)return false;delete s.inflight[id];tx.set(STATE,s);taskSave(tx,{...r,status:'queued',lease:0},id,payload);return true;});},
  async listMediaJobs(token){const t=now();return db.transaction(async tx=>{const s=await state(tx,t);if(!valid(s,token,t))return [];const rows=[];for(const [id,exp]of Object.entries(s.taskIndex)){if(!id.startsWith('job_')||exp<=t)continue;const r=await getTask(tx,id);if(r?.owner===ownerHash&&r.status==='queued'&&['video','dubbing'].includes(r.kind))rows.push({id,kind:r.kind,created:r.created});}return rows.sort((a,b)=>b.created-a.created).slice(0,10);});},
  async readMediaJob(token,id,kind){const t=now();return db.transaction(async tx=>{const s=await state(tx,t),r=await getTask(tx,id);if(!valid(s,token,t)||r?.owner!==ownerHash||r.kind!==kind||r.expires<=t||r.status!=='queued')return null;return taskOpen(r,id);});},
  async cancelTask(token,id){const t=now();return db.transaction(async tx=>{const s=await state(tx,t),r=await getTask(tx,id);if(!valid(s,token,t)||r?.owner!==ownerHash)return false;if(s.active?.id===id){s.active=null;tx.set(STATE,s);}if(r.status==='running')tx.set(taskPath(id),{...r,status:'cancelled',lease:0});return true;});}
 };
}

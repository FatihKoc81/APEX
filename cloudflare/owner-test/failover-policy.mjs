// Transport-independent, transactional failover policy; no host credentials or network calls here.
// Observations must come from a TLS-pinned read-only health preflight, never a model or user prompt.
const TR=3*3600000;
export function nextIstanbulMonth(now){if(!Number.isFinite(now))throw Error('invalid_clock');const d=new Date(now+TR);return Date.UTC(d.getUTCFullYear(),d.getUTCMonth()+1,1)-TR;}
export function cloudflareHealthEvidence({requestedOrigin,finalUrl,status,headers,body}){
 try{const u=new URL(finalUrl),expected=new URL(requestedOrigin);if(u.protocol!=='https:'||u.origin!==expected.origin||u.pathname!=='/health'||u.search||u.hash||!/^apex-owner-test-isolated\.[a-z0-9-]+\.workers\.dev$/.test(expected.hostname))return 'transient';
 const text=typeof body==='string'?body.slice(0,16000):'';const server=String(headers?.get('server')??'').toLowerCase(),ray=String(headers?.get('cf-ray')??'');
 // Official Workers Free daily quota: Cloudflare error 1027. Generic 429, CPU or network failure is not proof.
 if(status>=400&&server==='cloudflare'&&/^[a-f0-9]{16,32}(?:-[A-Z]{3})?$/i.test(ray)&&/\b(?:error\s*(?:code\s*[:#]?)?\s*1027|1027\s*[:–-]?\s*(?:worker|rate))/i.test(text)&&/(?:free\s+tier|daily\s+request|rate\s+limit|worker[^<\n]{0,60}limit)/i.test(text))return 'verified_quota_exhausted';
 if(status===200){const v=JSON.parse(text);if(v.status==='ok'&&v.service==='apex-owner-test-isolated'&&v.configured===true)return 'healthy';}
 }catch{}return 'transient';
}
// A recent observation from a separately trusted Render billing monitor is required for every new Render dispatch.
// This is a conservative monitored admission target, not a provider hard cap or guarantee.
export function renderBudgetAllows(b,now){return b?.isolatedTestVerified===true&&b?.billingVerified===true&&b?.monthlyTargetUsd===10&&Number.isFinite(b.checkedAt)&&b.checkedAt<=now&&now-b.checkedAt<=15*60000&&Number.isFinite(b.spentUsd)&&b.spentUsd>=0&&Number.isFinite(b.projectedUsd)&&b.projectedUsd>=b.spentUsd&&Number.isFinite(b.pendingUsd)&&b.pendingUsd>=0&&Math.max(b.projectedUsd,b.spentUsd+b.pendingUsd)+1<=10;}
const validId=id=>typeof id==='string'&&/^[A-Za-z0-9_-]{8,90}$/.test(id);
const initial=()=>({provider:'cloudflare',until:null,generation:0,assignments:{}});
// Store must serialize the callback and commit atomically, not use independent per-provider stores.
export function createFailoverCoordinator(store){
 const update=async(now,evidence)=>store.tx(s=>{s??=initial();if(!['cloudflare','render'].includes(s.provider)||!Number.isSafeInteger(s.generation)||!s.assignments)throw Error('failover_state_invalid');
 if(s.provider==='cloudflare'&&evidence==='verified_quota_exhausted'){s.provider='render';s.until=nextIstanbulMonth(now);s.generation++;}
 else if(s.provider==='render'&&now>=s.until){if(evidence==='healthy'){s.provider='cloudflare';s.until=null;s.generation++;}else if(evidence==='verified_quota_exhausted'){s.until=nextIstanbulMonth(now);s.generation++;}}
 return {state:s,value:{provider:s.provider,until:s.until,generation:s.generation,probeDue:s.provider==='render'&&now>=s.until}};});
 const bind=async({id,now,billing})=>{if(!validId(id))throw Error('request_id_invalid');return store.tx(s=>{s??=initial();const existing=s.assignments[id];if(existing){const allowed=existing.provider!=='render'||renderBudgetAllows(billing,now);return {state:s,value:{...existing,allowed,alreadyBound:true,reason:allowed?undefined:'render_budget_pause'}};}
 if(s.provider==='render'&&!renderBudgetAllows(billing,now))return {state:s,value:{allowed:false,reason:'render_budget_pause'}};
 // Never prune unknown/pending receipts: pause new dispatch rather than lose cross-host idempotency.
 if(Object.keys(s.assignments).length>=1500)return {state:s,value:{allowed:false,reason:'binding_capacity'}};const row={provider:s.provider,generation:s.generation,state:'assigned'};s.assignments[id]=row;return {state:s,value:{...row,allowed:true,alreadyBound:false}};});};
 const receipt=async(id,provider,receiptId)=>store.tx(s=>{s??=initial();const row=s.assignments[id];if(!row||row.provider!==provider||typeof receiptId!=='string'||!receiptId.length||receiptId.length>160||row.receipt&&row.receipt!==receiptId)return {state:s,value:false};row.state='accepted';row.receipt=receiptId;return {state:s,value:true};});
 const authorize=async(id,provider,generation)=>store.tx(s=>{s??=initial();const row=s.assignments[id];return {state:s,value:!!row&&row.provider===provider&&row.generation===generation};});
 return {update,bind,receipt,authorize};
}

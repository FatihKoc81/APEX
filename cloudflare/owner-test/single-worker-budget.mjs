// Canonical APEX Test ledger for an explicitly attested, exclusive single Worker topology.
// All paired devices are dispatched through OWNER_TEST.idFromName('apex-owner-test-v1').
// Never enable alongside another host/coordinator or shared provider API key.
export const SINGLE_WORKER_TOPOLOGY='apex-owner-test-v1-exclusive';
const month=t=>new Date(t+3*3600000).toISOString().slice(0,7);
const integer=x=>Number.isSafeInteger(x)&&x>=0;
const fault=()=>Object.assign(Error('specialist_budget_unverified'),{code:'specialist_budget_unverified',cost:0});
function totals(s,m,{includeReserved=true}={}){
 const rows=Object.entries(s.daily??{}),ledger=s.monthlyBudgetLedger;
 if((!ledger&&rows.length)||ledger?.incompleteMonth===m)return null;
 let result=0;
 for(const [d,r] of rows){if(!/^\d{4}-\d{2}-\d{2}$/.test(d)||!integer(r?.spent)||!integer(r?.reserved))return null;
  if(d.startsWith(m+'-')){result+=r.spent+(includeReserved?r.reserved:0);if(!integer(result))return null;}}
 return result;
}
export async function createSingleWorkerBudgetStore({storage,approved,exclusive,paired,coordinator,now=Date.now}){
 if(approved!==true||exclusive!==SINGLE_WORKER_TOPOLOGY||paired!==true||coordinator===true||typeof storage?.tx!=='function')return null;
 const prepare=async()=>storage.tx(s=>{
  const m=month(now()),existing=s.singleWorkerBudgetV1;
  if(existing&&(existing.topology!==SINGLE_WORKER_TOPOLOGY||typeof existing.month!=='string'||existing.month>m||!existing.state||typeof existing.blocked!=='object'))throw fault();
  const row=existing??{topology:SINGLE_WORKER_TOPOLOGY,month:m,blocked:{},state:{provider:'cloudflare',until:null,generation:0,assignments:{},modelBudget:{months:{},ops:{}}}};
  const old=row.state.modelBudget?.months?.[m]??0,legacy=totals(s,m);
  if(!integer(old)||legacy===null||existing&&row.month===m&&legacy<old){row.blocked[m]=true;}
  else{
   // At startup only, before any new engine admission: retain both prior paid/unknown
   // usage and any in-flight reservation from 671 or an interrupted rollout. The
   // greater total is the conservative historical floor, not a duplicate debit.
   row.state.modelBudget.months[m]=Math.max(old,legacy);
  }
  row.month=m;s.singleWorkerBudgetV1=row;return !row.blocked[m];
 });
 try{if(!await prepare())return null;}catch{return null;}
 return {async tx(fn){return storage.tx(s=>{
   const m=month(now()),row=s.singleWorkerBudgetV1;
   if(!row||row.topology!==SINGLE_WORKER_TOPOLOGY||row.month>m||row.blocked[m])throw fault();
   if(row.month!==m){
    // No migration of the engine's new reservation: it is about to be reserved
    // independently in this canonical transaction. Unexpected realized historical
    // usage at a rollover is retained as a floor; malformed/incomplete ledger stops.
    const spent=totals(s,m,{includeReserved:false});if(spent===null)throw fault();
    const previous=row.state.modelBudget?.months?.[m]??0;if(!integer(previous))throw fault();
    row.state.modelBudget.months[m]=Math.max(previous,spent);row.month=m;
   }
   const result=fn(row.state);if(!result||typeof result!=='object'||!result.state||typeof result.state!=='object')throw fault();
   row.state=result.state;return result.value??null;
  });}};
}

// One adapter over three doors: free models on this Worker, the owner's keys kept here, and the owner's older server.
// The engine asks by model name only; which door answers is decided here and never changes the model silently.
import {quote} from '../../server/src/ownerTest/multi-adapter.mjs';
export function createModelRouter({direct,free,vault,bridge,allowLegacyPaid=true}){
 const isFree=p=>free?.ids.includes(p)===true,remote=p=>vault?.viaServer(p)===true;
 const estimate=(p,ctx,limit)=>{if(isFree(p))return free.estimate(p);if(remote(p)){const i=bridge.info(p);return i?quote({id:p,model:i.model},i.rates,ctx,limit):null;}return direct.estimate(p,ctx,limit);};
 const permitted=(p,ctx,limit)=>allowLegacyPaid||estimate(p,ctx,limit)===0;
 const denied=()=>Object.assign(Error('provider_budget_unverified'),{code:'provider_budget_unverified',cost:0});
 return {repo:direct.repo,freeRouteCatalogStatus:direct.freeRouteCatalogStatus,
  configured:p=>isFree(p)?free.configured(p):(remote(p)||direct.configured(p))&&permitted(p,{},1024),
  estimate(p,ctx,limit){return permitted(p,ctx,limit)?estimate(p,ctx,limit):null;},
  async call(p,ctx,limit,options){
   if(!permitted(p,ctx,limit))throw denied();
   if(isFree(p))return free.call(p,ctx,limit);
   try{const r=await(remote(p)?bridge.call(p,ctx,limit,options):direct.call(p,ctx,limit,options));void vault?.ok(p)?.catch?.(()=>{});return r;}
   catch(e){void vault?.mark(p,e?.code)?.catch?.(()=>{});throw e;}
  },
  /** The small real answer behind "Bağlı": the same road a normal message takes, with the key that is being connected. */
  probe:(p,{source,key},makeDirect)=>{if(!allowLegacyPaid)throw denied();const ctx={role:'chat',prompt:'Tek kelimeyle cevap ver: hazır',history:[]};return source==='server'?bridge.call(p,ctx,64,{}):makeDirect(p,key).call(p,ctx,64,{});}
 };
}
/** The owner's monthly limit for createNeganAdapter; real spending is counted by the engine, here only repeats are refused. */
export function createOwnerBudget({storage,capUsd}){
 return {get capUsd(){return capUsd();},async reserve({id,provider,cost}){
  if(typeof id!=='string'||!id||!Number.isSafeInteger(cost)||cost<0)throw Error('owner_budget_invalid');if(!(capUsd()>0))return {allowed:false,fresh:false};
  return storage.tx(s=>{s.paidOps??=[];if(s.paidOps.includes(id))return {allowed:true,fresh:false};s.paidOps.push(id);if(s.paidOps.length>400)s.paidOps=s.paidOps.slice(-300);return {allowed:true,fresh:true};});
 }};
}

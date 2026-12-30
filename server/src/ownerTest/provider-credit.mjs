// Is this key accepted and is there credit behind it? Free account endpoints only, no model call, nothing logged.
// platform.kimi.ai/docs/api/balance ; api-docs.deepseek.com/api/get-user-balance ; openrouter.ai/docs/api-reference/limits
const money=(v,currency)=>Number.isFinite(Number(v))?{amount:Number(v).toFixed(2),currency}:undefined;
export async function providerCredit({id,baseUrl,key,fetchImpl=fetch}){
 const get=async url=>{const r=await fetchImpl(url,{method:'GET',redirect:'error',signal:AbortSignal.timeout(12000),headers:{Authorization:'Bearer '+key,Accept:'application/json'}});return {status:r.status,body:r.ok?await r.json():(await r.body?.cancel?.().catch?.(()=>{}),null)};};
 const refused=s=>s===401||s===403;
 try{
  if(id==='kimi'){const r=await get(new URL(baseUrl).origin+'/v1/users/me/balance');if(refused(r.status))return {state:'invalid_key'};const v=r.body?.data?.available_balance;return typeof v==='number'?{state:v>0?'ok':'no_credit',balance:money(v,'USD')}:{state:'unknown'};}
  if(baseUrl==='https://openrouter.ai/api/v1'){
   const k=await get(baseUrl+'/key');if(refused(k.status))return {state:'invalid_key'};
   const c=await get(baseUrl+'/credits').catch(()=>null),d=c?.body?.data,left=typeof d?.total_credits==='number'&&typeof d?.total_usage==='number'?d.total_credits-d.total_usage:null,cap=k.body?.data?.limit_remaining;
   const v=[left,typeof cap==='number'?cap:null].filter(x=>x!==null);if(!v.length)return {state:'unknown'};const low=Math.min(...v);return {state:low>0?'ok':'no_credit',balance:money(low,'USD')};
  }
  if(id==='deepseek_v41'){const r=await get('https://api.deepseek.com/user/balance');if(refused(r.status))return {state:'invalid_key'};const b=(Array.isArray(r.body?.balance_infos)?r.body.balance_infos:[]).filter(x=>['USD','CNY'].includes(x?.currency)),row=b.find(x=>Number(x.total_balance)>0)??b[0];return row?{state:r.body.is_available===false||!(Number(row.total_balance)>0)?'no_credit':'ok',balance:money(row.total_balance,row.currency)}:{state:'unknown'};}
  // https://developers.tripo3d.ai/en/docs/billing : free balance page, 1 credit = 0.01 USD. One textured P2 model is 1.10 USD, less than that cannot make anything.
  if(id==='tripo'){const r=await get('https://openapi.tripo3d.ai/v3/account/balance');if(refused(r.status))return {state:'invalid_key'};const d=r.body?.code===0?r.body.data:null,v=d?.balance_amount!==undefined?Number(d.balance_amount):Number(d?.balance)/100;return d&&Number.isFinite(v)?{state:v>=1.1?'ok':'no_credit',balance:money(v,'USD')}:{state:'unknown'};}
  if(id==='openai'){const r=await get('https://api.openai.com/v1/models');return {state:refused(r.status)?'invalid_key':'unknown'};}
  return {state:'unknown'};
 }catch{return {state:'unknown'};}
}

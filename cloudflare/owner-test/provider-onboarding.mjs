// Read-only owner connection status. Credentials belong only in the dedicated
// host's encrypted secret store; the Android client never receives or uploads keys.
const hasKey=k=>typeof k==='string'&&k.trim().length>=16;
const flag=(e,k)=>e[k]==='true';
export function isolatedProviderConnectionStatus(e,{sharedBudget,adapter}={}){
 const budget=Number(sharedBudget?.capUsd??0)>0;
 const row=(id,key,policy)=>({id,status:!hasKey(key)?'missing_key':!policy?'approval_required':!budget?'budget_required':adapter?.configured(id)?'ready':'provider_unavailable'});
 return [
  row('kimi',e.APEX_CF_TEST_KIMI_KEY,flag(e,'APEX_CF_TEST_KIMI_USAGE_APPROVED')&&flag(e,'APEX_CF_TEST_KIMI_PROVIDER_LIMIT_VERIFIED')),
  row('codex',e.APEX_CF_TEST_CODEX_API_KEY,flag(e,'APEX_CF_TEST_CODEX_ENABLED')&&flag(e,'APEX_CF_TEST_CODEX_SPEND_RISK_APPROVED')&&flag(e,'APEX_CF_TEST_CODEX_PROVIDER_LIMIT_VERIFIED'))
 ];
}
export function approvedKimiKey(e){
 return hasKey(e.APEX_CF_TEST_KIMI_KEY)&&flag(e,'APEX_CF_TEST_KIMI_USAGE_APPROVED')&&flag(e,'APEX_CF_TEST_KIMI_PROVIDER_LIMIT_VERIFIED')?e.APEX_CF_TEST_KIMI_KEY:'';
}

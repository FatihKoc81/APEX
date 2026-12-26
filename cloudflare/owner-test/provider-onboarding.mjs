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

// Redacted connection status; never include credentials, raw provider response or claim live inference.
export function ownerProviderReadiness(e,{sharedBudget,adapter,openrouter,catalog}={}){
 const budget=Number(sharedBudget?.capUsd??0)>0;
 const rows=isolatedProviderConnectionStatus(e,{sharedBudget,adapter});
 const byId=Object.fromEntries(rows.map(r=>[r.id,r.status]));
 const paid=(id,key)=>!hasKey(key)?'missing_key':!budget?'budget_required':adapter?.configured(id)?'configured_unverified':'provider_unavailable';
 const status=(id,model,title,status,setup,free=false)=>({id,model,title,status,setup,free});
 return [
  status('kimi','kimi-k3.1-pro','Kimi · yönetici',byId.kimi==='ready'?'configured_unverified':byId.kimi,'Moonshot resmî hesabı: ayrı APEX Test anahtarı, sağlayıcı harcama sınırı ve ortak aylık bütçe gerekli.'),
  status('openai','gpt-4.1-mini','OpenAI / ChatGPT',paid('openai',e.APEX_CF_TEST_OPENAI_KEY),'OpenAI resmî API projesi, ayrı Test anahtarı ve doğrulanmış bütçe. ChatGPT aboneliği API kredisi değildir.'),
  status('deepseek_v41','deepseek-v4-flash','DeepSeek V4.1',paid('deepseek_v41',e.APEX_CF_TEST_DEEPSEEK_KEY),'DeepSeek resmî API hesabı, ayrı Test anahtarı ve doğrulanmış bütçe.'),
  status('amazon_ergo','amazon/ergo-1.0','Amazon Ergo 1.0',paid('amazon_ergo',e.APEX_CF_TEST_AMAZON_ERGO_KEY),'OpenRouter ayrı ücretli anahtarı ve ortak bütçe. Ücretsiz OAuth anahtarı bu modelde kullanılmaz.'),
  status('muse_ember','meta/muse-ember-1.1:free','Muse Ember 1.1',catalog?.muse===false?'model_unavailable':!hasKey(e.APEX_CF_TEST_OPENROUTER_FREE_KEY)?'missing_key':adapter?.configured('muse_ember')?'configured_unverified':'provider_unavailable','OpenRouter katalog fiyatı ve gerçek model erişimi doğrulanmalı; yoksa başka model adıyla gösterilmez.',true),
  status('openrouter_free','openrouter/free','OpenRouter · ücretsiz yönlendirici',catalog?.router===false?'model_unavailable':openrouter?.connected?'key_verified':openrouter?.state??'disconnected','Resmî OpenRouter OAuth: APEX yalnız doğrulanmış sıfır fiyatlı model çağrısı kullanır. Ücretli modele geçmez.',true),
  status('codex','gpt-6.1-terra','Codex · analiz uzmanı',byId.codex==='ready'?'configured_unverified':byId.codex,'OpenAI resmî Agents API anahtarı, sınırlı analiz rolü, doğrulanmış sağlayıcı sınırı ve ortak bütçe gerekir.'),
  status('antigravity','Google Antigravity Free Personal','Antigravity · araştırma uzmanı',adapter?.configured('antigravity')?'configured_unverified':'runner_required','Resmî agy CLI, kişisel Free OAuth, kalıcı yetkili host ve kota/sandbox kanıtı. Yazma ve oyun üretimi etkin değil.',true)
 ];
}

import {approvedKimiKey} from './provider-onboarding.mjs';
// Every configured key is a new explicitly scoped Test secret. No existing gateway/model token fallback.
export function isolatedProviders(e,ownerFreeOpenRouterKey){return [
 {id:'kimi',model:'kimi-k3.1-pro',baseUrl:'https://api.moonshot.ai/v1',key:approvedKimiKey(e)},
 {id:'amazon_ergo',model:'amazon/ergo-1.0',baseUrl:'https://openrouter.ai/api/v1',key:e.APEX_CF_TEST_AMAZON_ERGO_KEY},
 {id:'openai',model:'gpt-4.1-mini',baseUrl:'https://api.openai.com/v1',key:e.APEX_CF_TEST_OPENAI_KEY},
 {id:'deepseek_v41',model:'deepseek-v4-flash',baseUrl:'https://api.deepseek.com/v1',key:e.APEX_CF_TEST_DEEPSEEK_KEY},
 {id:'muse_ember',model:'meta/muse-ember-1.1:free',baseUrl:'https://openrouter.ai/api/v1',key:e.APEX_CF_TEST_OPENROUTER_FREE_KEY},
 {id:'openrouter_free',model:'openrouter/free',baseUrl:'https://openrouter.ai/api/v1',key:ownerFreeOpenRouterKey}
 ].map(c=>({...c,key:typeof c.key==='string'?c.key.trim():'',kind:'openai',configured:typeof c.key==='string'&&c.key.trim().length>0}));}

// New supported, reviewed provider configurations enter every specialist lane automatically.
// Kimi alone plans and finalizes; no specialist is hardwired to coding. Codex remains an
// explicitly selected optional read-only analyzer rather than the coding worker.
const specialistRoles=['writer','test_writer','test','research','review','security','analysis'];
export function neganModelRegistry(e,adapter,fixtureProviders,ownerFreeOpenRouterKey){
 const standard=(fixtureProviders??isolatedProviders(e,ownerFreeOpenRouterKey)).filter(p=>adapter.configured(p.id)).map(p=>({id:p.id,roles:p.id==='kimi'?['manager','final']:specialistRoles})).concat(adapter.configured('codex')?[{id:'codex',roles:['analysis']}]:[]);return [...(adapter.configured('antigravity')?[{id:'antigravity',roles:['analysis','research']}]:[]),...standard];
}

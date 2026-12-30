import {approvedKimiKey} from './provider-onboarding.mjs';
// Every configured key is a new explicitly scoped Test secret. No existing gateway/model token fallback.
// ownKey: what the owner connected in the app (provider-vault.mjs); it wins over a Worker secret and opens Muse's paid route.
export function isolatedProviders(e,ownerFreeOpenRouterKey,ownKey=()=>''){return [
 {id:'kimi',model:'kimi-k3.1-pro',baseUrl:'https://api.moonshot.ai/v1',key:approvedKimiKey(e)},
 {id:'amazon_ergo',model:'amazon/ergo-1.0',baseUrl:'https://openrouter.ai/api/v1',key:e.APEX_CF_TEST_AMAZON_ERGO_KEY},
 {id:'openai',model:'gpt-6-luna',baseUrl:'https://api.openai.com/v1',key:e.APEX_CF_TEST_OPENAI_KEY},
 {id:'deepseek_v41',model:'deepseek-flash',baseUrl:'https://api.deepseek.com/v1',key:e.APEX_CF_TEST_DEEPSEEK_KEY},
 {id:'muse_ember',model:e.APEX_CF_TEST_OPENROUTER_FREE_KEY?'meta/muse-ember-1.1:free':'meta/muse-ember-1.1',baseUrl:'https://openrouter.ai/api/v1',key:e.APEX_CF_TEST_OPENROUTER_FREE_KEY},
 {id:'claude_opus',model:'anthropic/claude-opus-5.6',baseUrl:'https://openrouter.ai/api/v1',key:''},
 {id:'openrouter_free',model:'openrouter/free',baseUrl:'https://openrouter.ai/api/v1',key:ownerFreeOpenRouterKey}
 ].map(c=>{const own=ownKey(c.id);return own?{...c,key:own,...(c.id==='muse_ember'?{model:'meta/muse-ember-1.1'}:{})}:c;}).map(c=>({...c,key:typeof c.key==='string'?c.key.trim():'',kind:'openai',configured:typeof c.key==='string'&&c.key.trim().length>0}));}

// New supported, reviewed provider configurations enter every specialist lane automatically.
// Kimi alone plans and finalizes; no specialist is hardwired to coding. Codex remains an
// explicitly selected optional read-only analyzer rather than the coding worker.
const specialistRoles=['writer','test_writer','test','research','review','security','analysis'],leaderRoles=['manager','final'];
// Who is asked first (owner 2026-12-26: "Kimi diğer 3 modeli kullansın"): Kimi leads, Ergo writes, DeepSeek tests, Muse researches
// and reviews. Behind each stands the next one that may take over, down to the free models, so an order never stops for one of them.
// Owner's drawing of 2026-12-29: Opus takes the code that Ergo could not solve (multi-engine.mjs moves it to the front then; an
// outage alone goes to the cheap DeepSeek first), Nano Banana makes pictures, Tripo makes 3D models. Only the needed one is paid.
const order={manager:['kimi','deepseek_v41','cf_gptoss'],writer:['amazon_ergo','deepseek_v41','claude_opus','cf_gptoss'],image:['nano_banana'],model3d:['tripo'],test_writer:['deepseek_v41','amazon_ergo','cf_gptoss'],test:['deepseek_v41','muse_ember','cf_gptoss'],research:['muse_ember','deepseek_v41','cf_gptoss','cf_gemma'],review:['muse_ember','deepseek_v41','cf_gptoss','cf_gemma'],security:['deepseek_v41','muse_ember','cf_gptoss'],analysis:['muse_ember','deepseek_v41','cf_gptoss','cf_gemma']};order.final=order.manager;
export const teamOrder=order,creativeIds=['nano_banana','tripo'];
const rankOf=id=>Object.fromEntries(Object.entries(order).filter(([,l])=>l.includes(id)).map(([role,l])=>[role,l.indexOf(id)]));
const rolesOf=id=>id==='kimi'?leaderRoles:id==='claude_opus'?['writer']:['deepseek_v41','cf_gptoss'].includes(id)?[...leaderRoles,...specialistRoles]:id==='cf_gemma'?['research','review','analysis']:specialistRoles;
export function neganModelRegistry(e,adapter,fixtureProviders,ownerFreeOpenRouterKey,freeIds=[]){
 const standard=[...(fixtureProviders??isolatedProviders(e,ownerFreeOpenRouterKey)),...freeIds.map(id=>({id}))].filter(p=>adapter.configured(p.id)).map(p=>({id:p.id,roles:rolesOf(p.id),rank:rankOf(p.id)})).concat(creativeIds.filter(id=>adapter.configured(id)).map(id=>({id,roles:[id==='tripo'?'model3d':'image']})),adapter.configured('codex')?[{id:'codex',roles:['analysis']}]:[]);return [...(adapter.configured('antigravity')?[{id:'antigravity',roles:['analysis','research']}]:[]),...standard];
}

import {approvedKimiKey} from './provider-onboarding.mjs';
// Every configured key is a new explicitly scoped Test secret. No existing gateway/model token fallback.
export function isolatedProviders(e){return [
 {id:'kimi',model:'kimi-k3.1-pro',baseUrl:'https://api.moonshot.ai/v1',key:approvedKimiKey(e)},
 {id:'openai',model:'gpt-4.1-mini',baseUrl:'https://api.openai.com/v1',key:e.APEX_CF_TEST_OPENAI_KEY},
 {id:'deepseek_v41',model:'deepseek-v4.1-flash',baseUrl:'https://api.deepseek.com/v1',key:e.APEX_CF_TEST_DEEPSEEK_KEY},
 {id:'muse_ember',model:'meta/muse-ember-1.1:free',baseUrl:'https://openrouter.ai/api/v1',key:e.APEX_CF_TEST_OPENROUTER_FREE_KEY}
 ].map(c=>({...c,key:typeof c.key==='string'?c.key.trim():'',kind:'openai',configured:typeof c.key==='string'&&c.key.trim().length>0}));}

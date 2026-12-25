import test from 'node:test';import assert from 'node:assert/strict';
import {isolatedProviderConnectionStatus,approvedKimiKey} from './provider-onboarding.mjs';
import {createNeganAdapter} from './negan-budget.mjs';
const fake='fixture-only-not-real-key-1234567890';
test('owner-facing status is redacted and fail closed on missing approval and budget',()=>{
 const e={APEX_CF_TEST_KIMI_KEY:fake,APEX_CF_TEST_CODEX_API_KEY:fake};
 const adapter={configured:()=>true};
 assert.deepEqual(isolatedProviderConnectionStatus(e,{adapter}),[{id:'kimi',status:'approval_required'},{id:'codex',status:'approval_required'}]);
 assert.equal(approvedKimiKey(e),'');
 Object.assign(e,{APEX_CF_TEST_KIMI_USAGE_APPROVED:'true',APEX_CF_TEST_KIMI_PROVIDER_LIMIT_VERIFIED:'true',APEX_CF_TEST_CODEX_ENABLED:'true',APEX_CF_TEST_CODEX_SPEND_RISK_APPROVED:'true',APEX_CF_TEST_CODEX_PROVIDER_LIMIT_VERIFIED:'true'});
 assert.equal(approvedKimiKey(e),fake);
 assert.equal(isolatedProviderConnectionStatus(e,{adapter,sharedBudget:{capUsd:0}})[0].status,'budget_required');
 const result=isolatedProviderConnectionStatus(e,{adapter,sharedBudget:{capUsd:8}});
 assert.deepEqual(result,[{id:'kimi',status:'ready'},{id:'codex',status:'ready'}]);assert(!JSON.stringify(result).includes(fake));
 assert.equal(isolatedProviderConnectionStatus({},{adapter})[0].status,'missing_key');
 assert.equal(isolatedProviderConnectionStatus(e,{adapter:{configured:()=>false},sharedBudget:{capUsd:8}})[1].status,'provider_unavailable');
});
test('zero shared budget does not advertise paid agents as configured',()=>{
 const base={repo:()=>{},configured:()=>true,estimate:p=>p==='free'?0:1000};
 const a=createNeganAdapter({base,codex:{enabled:true,reserveMicros:10},sharedBudget:{capUsd:0}});
 assert(!a.configured('kimi'));assert(!a.configured('codex'));assert(a.configured('free'));
});

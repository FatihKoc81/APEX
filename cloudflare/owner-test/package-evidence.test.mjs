import {test} from 'node:test';
import assert from 'node:assert/strict';
import {packageEvidence} from './package-evidence.mjs';
const repo='FatihKoc81/APEX',head='a'.repeat(40),branch='apex/multi-sample-integration',sig='b'.repeat(64);
const profile={verified:true,candidateOnly:true,noDeploy:true,android:{workflow:'.github/workflows/ci.yml',check:'android',signerSha256:sig},requiredChecks:['android']};
const checks=[{name:'android',status:'completed',app:{slug:'github-actions'},conclusion:'success',head_sha:head,details_url:'https://github.com/'+repo+'/actions/runs/42/job/17'}];
const run={id:42,status:'completed',conclusion:'success',head_sha:head,head_branch:branch,repository:{full_name:repo},head_repository:{full_name:repo},path:profile.android.workflow,event:'push',run_attempt:1};
const rows=['apk','aab'].map((ext,i)=>({id:i+1,expired:false,name:'apex-signed-'+ext+'-1-'+'d'.repeat(64)+'-'+sig,size_in_bytes:1234,digest:'sha256:'+'c'.repeat(64),workflow_run:{id:42,head_sha:head}}));
function verify(r=run,artifacts=rows){
 return packageEvidence({profile,repo,head,branch,checks,get:async path=>path==='actions/runs/42'?r:{artifacts,total_count:artifacts.length}});
}
test('APK and AAB from current pinned run only, not the ZIP digest',async()=>{
 const result=await verify();assert.equal(result.apks[0].sha256,'d'.repeat(64));
 assert.equal(result.bundles[0].url,'https://github.com/FatihKoc81/APEX/actions/runs/42/artifacts/2');
 for(const change of [{head_sha:'b'.repeat(40)},{run_attempt:2},{path:'unknown'},{event:'pull_request'},{head_branch:'main'}])
  assert.deepEqual(await verify({...run,...change}),{apks:[],bundles:[]});
 for(const change of [{expired:true},{name:'unsigned.apk'},{digest:'missing'},{name:rows[0].name.replace(sig,'e'.repeat(64))}])
  assert.equal((await verify(run,[{...rows[0],...change}])).apks.length,0);
 await assert.rejects(verify(run,[rows[0],rows[0]]),/ambiguous/);
});

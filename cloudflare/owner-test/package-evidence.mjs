// Only audited, owner-pinned workflows can attest a package. The digest on a
// GitHub artifact is for its ZIP, not the individual Android binary.
export async function packageEvidence({profile,repo,head,branch,checks,get}){
  const out={apks:[],bundles:[]};
  const policy=profile.android;
  if(!policy||!profile.verified||!profile.candidateOnly||!profile.noDeploy)return out;
  if(!/^[a-f0-9]{64}$/.test(policy.signerSha256)||!/^\.github\/workflows\/[\w.-]+\.ya?ml$/.test(policy.workflow))return out;
  const check=checks.find(c=>c.name===policy.check&&c.app?.slug==='github-actions'&&c.head_sha===head&&c.status==='completed'&&c.conclusion==='success');
  if(!check||!profile.requiredChecks.includes(check.name))return out;
  const root='https://github.com/'+repo+'/actions/runs/';
  if(!check.details_url?.startsWith(root))return out;
  const match=/^([1-9]\d*)\/job\/[1-9]\d*$/.exec(check.details_url.slice(root.length));
  if(!match)return out;
  const path='actions/runs/'+match[1];
  const run=await get(path);
  if(run.status!=='completed')return {...out,pending:true};
  if(run.conclusion!=='success'||run.head_sha!==head||run.head_branch!==branch||
    run.head_repository?.full_name!==repo||run.repository?.full_name!==repo||
    run.path!==policy.workflow||String(run.id)!==match[1]||run.event!=='push'||!Number.isSafeInteger(run.run_attempt))return out;
  const rows=await get(path+'/artifacts?per_page=100');
  if(!Array.isArray(rows.artifacts)||rows.total_count!==rows.artifacts.length)return out;
  for(const artifact of rows.artifacts){
    const m=/^apex-signed-(apk|aab)-(\d+)-([a-f0-9]{64})-([a-f0-9]{64})$/.exec(artifact.name);
    if(!m||m[2]!==String(run.run_attempt)||m[4]!==policy.signerSha256||artifact.expired!==false||
      !Number.isSafeInteger(artifact.id)||artifact.id<1||artifact.size_in_bytes<1||
      !/^sha256:[a-f0-9]{64}$/.test(artifact.digest)||artifact.workflow_run?.head_sha!==head||
      artifact.workflow_run.id!==run.id)continue;
    const bucket=m[1]==='apk'?out.apks:out.bundles;
    if(bucket.length)throw Error('ambiguous_signed_artifact');
    bucket.push({name:'candidate.'+m[1],verified:true,signed:true,head,sha256:m[3],
      archiveDigest:artifact.digest,url:root+run.id+'/artifacts/'+artifact.id});
  }
  return out;
}

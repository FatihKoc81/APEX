// Where the owner's repositories come from. The older server already reaches them, so nothing has to be connected again; the
// GitHub device flow of this Worker stays as the second way for the day that server's access ends. Which way is in use never
// widens what may be written: the owner's own permission per repository is still asked before every write (owner-permissions.mjs).
const serverGone=new Set(['owner_multi_github_unconfigured','owner_multi_github_identity_unverified','github_unavailable','bridge_not_ready','bridge_rejected','bridge_disabled']);
const fail=code=>Object.assign(Error(code),{code,cost:0}),low=v=>String(v??'').toLowerCase(),rows=list=>(Array.isArray(list)?list:[]).map(r=>({...r,branchAccess:true}));
const NAMES=['list','read','write','review','resumeWrite','integrate'];
export function createGithubSource({catalog,repo,bridge,direct=false,now=Date.now,patience=8000}){
 if(direct)return consented({catalog,repo,bridge,now,patience});
 const viaServer=()=>!!bridge?.github();
 const either=(remote,local)=>async(...args)=>{
  if(viaServer())try{return await remote(...args);}catch(e){if(!serverGone.has(e?.code)||!local)throw e;}
  if(!local)throw fail('owner_multi_github_unconfigured');return local(...args);
 };
 const joined={catalog:either(async()=>rows(await bridge.repo.catalog()),catalog.catalog),listBranches:either(repoName=>bridge.repo.listBranches(repoName),catalog.listBranches)};
 const out={...repo,catalog:joined.catalog,resolveTarget:either((...a)=>bridge.repo.resolveTarget(...a),repo.resolveTarget?.bind(repo))};
 for(const name of NAMES)if(typeof repo[name]==='function'||bridge?.enabled)out[name]=either((...a)=>bridge.repo[name](...a),typeof repo[name]==='function'?repo[name].bind(repo):null);
 return {catalog:joined,repo:out,serverRows:async()=>null};
}
// The owner said yes on GitHub's own page. That consent only lists the repositories, so by itself no code could ever be written:
// the older server, which already may, does the writing, and only in repositories this consent shows. Without the consent, or
// after "Ayır", it is not asked at all.
function consented({catalog,repo,bridge,now,patience}){
 let known=null,pending=null,failed=-Infinity;
 const offered=()=>bridge?.githubOffered?.()===true;
 /** The older server's repositories. A sleeping server never holds a screen up: after a few seconds the last answer counts. */
 async function serverRows(){
  if(!offered())return null;if(known&&now()-known.at<600000||now()-failed<30000)return known?.rows??null;
  pending??=Promise.resolve().then(()=>bridge.repo.catalog()).then(list=>{known={at:now(),rows:new Map((Array.isArray(list)?list:[]).map(r=>[low(r.fullName),r]))};}).catch(()=>{failed=now();}).finally(()=>{pending=null;});
  let timer;await Promise.race([pending,new Promise(done=>{timer=setTimeout(done,patience);})]);clearTimeout(timer);return known?.rows??null;
 }
 const all=async()=>{const own=await catalog.catalog(),server=await serverRows();return own.map(r=>{const s=server?.get(low(r.fullName));return s?{...r,branchAccess:true,canWrite:r.canWrite===true||s.canWrite===true}:r;});};
 const mine=async name=>{if(!(await catalog.catalog()).some(r=>low(r.fullName)===low(name)))throw fail('github_repository_not_consented');};
 const nameOf=a=>typeof a==='string'?a:a?.repo;
 const joined={catalog:all,listBranches:async name=>{await mine(name);return offered()?bridge.repo.listBranches(name):catalog.listBranches(name);}};
 const out={...repo,catalog:all,resolveTarget:async(...args)=>{
  const own=await catalog.catalog();
  if(offered())try{const r=await bridge.repo.resolveTarget(...args);return r?.kind!=='matched'||own.some(x=>low(x.fullName)===low(r.repo))?r:{kind:'readonly'};}catch(e){if(!serverGone.has(e?.code))throw e;}
  return repo.resolveTarget(...args);
 }};
 for(const name of NAMES)if(bridge?.enabled)out[name]=async(...args)=>{await mine(nameOf(args[0]));if(!offered())throw fail('owner_multi_github_unconfigured');return bridge.repo[name](...args);};
 return {catalog:joined,repo:out,serverRows};
}

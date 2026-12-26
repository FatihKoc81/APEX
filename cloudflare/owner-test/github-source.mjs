// Where the owner's repositories come from. The older server already reaches them, so nothing has to be connected again; the
// GitHub device flow of this Worker stays as the second way for the day that server's access ends. Which way is in use never
// widens what may be written: the owner's own permission per repository is still asked before every write (owner-permissions.mjs).
const serverGone=new Set(['owner_multi_github_unconfigured','owner_multi_github_identity_unverified','github_unavailable','bridge_not_ready','bridge_rejected','bridge_disabled']);
export function createGithubSource({catalog,repo,bridge}){
 const viaServer=()=>!!bridge?.github();
 const either=(remote,local)=>async(...args)=>{
  if(viaServer())try{return await remote(...args);}catch(e){if(!serverGone.has(e?.code)||!local)throw e;}
  if(!local)throw Object.assign(Error('owner_multi_github_unconfigured'),{code:'owner_multi_github_unconfigured',cost:0});return local(...args);
 };
 const rows=list=>(Array.isArray(list)?list:[]).map(r=>({...r,branchAccess:true}));
 const joined={catalog:either(async()=>rows(await bridge.repo.catalog()),catalog.catalog),listBranches:either(repoName=>bridge.repo.listBranches(repoName),catalog.listBranches)};
 const out={...repo,catalog:joined.catalog,resolveTarget:either((...a)=>bridge.repo.resolveTarget(...a),repo.resolveTarget?.bind(repo))};
 for(const name of ['list','read','write','review','resumeWrite','integrate'])if(typeof repo[name]==='function'||bridge?.enabled)out[name]=either((...a)=>bridge.repo[name](...a),typeof repo[name]==='function'?repo[name].bind(repo):null);
 return {catalog:joined,repo:out};
}

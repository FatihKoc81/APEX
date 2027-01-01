// Candidate adapter over the already-initialized private workspace. No scheduling,
// seed(), network, provider probes, task dispatch, budget mutation or arbitrary route.
export function createPlayOwnerPrivateReadViews({team,vault,profile,workspaceReady}){
 if(typeof team?.candidateReadOnlyStatus!=='function'||typeof vault?.view!=='function'||typeof workspaceReady!=='function')throw Error('private_read_views_unavailable');
 const ready=()=>workspaceReady()===true;
 return Object.freeze({
  'team.read':async()=>{if(!ready())throw Error('private_workspace_not_ready');return team.candidateReadOnlyStatus();},
  'connections.status.read':async()=>{
   if(!ready())throw Error('private_workspace_not_ready');
   const v=vault.view();return {connections:(v.accounts??[]).map(a=>({label:a.title,connected:a.state==='ready'||a.models?.some(m=>m.state==='ready')===true}))};
  },
  'profile.read':async()=>({displayName:ready()&&typeof profile?.displayName==='string'?profile.displayName:'',workspaceReady:ready()})
 });
}

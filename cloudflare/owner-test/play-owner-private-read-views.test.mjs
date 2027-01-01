import test from 'node:test';
import assert from 'node:assert/strict';
import {createTeamBots} from './team-bots.mjs';
import {createPlayOwnerPrivateReadViews} from './play-owner-private-read-views.mjs';
test('private scoped views use genuine initialized status and do not seed or run orders/providers',async()=>{
 let writes=0,network=0;const notAllowed=()=>{writes++;throw Error('unexpected side effect');};
 const networkForbidden=()=>{network++;throw Error('unexpected network');};
 const vault={view:()=>({accounts:[{title:'Fixture provider',state:'ready',secret:'must not return',balance:{amount:100}},{title:'Other',state:'disconnected'}]}),refreshCredit:networkForbidden};
 const team=createTeamBots({bridge:{enabled:true},vault,engine:{list:notAllowed,control:notAllowed},wake:networkForbidden,adapter:{configured:id=>id==='kimi'},storage:{tx:notAllowed,read:notAllowed}});
 team.use({list:notAllowed,create:notAllowed,control:notAllowed});
 const views=createPlayOwnerPrivateReadViews({team,vault,profile:{displayName:'Synthetic profile',email:'private'},workspaceReady:()=>true});
 const status=await views['team.read']();assert.ok(status.members.some(m=>m.role==='Yönetici'));assert.ok(status.members.some(m=>m.name==='Depo Nöbetçisi'));
 assert.deepEqual(await views['connections.status.read'](),{connections:[{label:'Fixture provider',connected:true},{label:'Other',connected:false}]});
 assert.deepEqual(await views['profile.read'](),{displayName:'Synthetic profile',workspaceReady:true});
 assert.equal(writes,0);assert.equal(network,0);
});
test('not-ready private workspace returns no team or connection data',async()=>{
 const views=createPlayOwnerPrivateReadViews({team:{candidateReadOnlyStatus:()=>{throw Error('should not read')}},vault:{view:()=>{throw Error('should not read')}},workspaceReady:()=>false});
 await assert.rejects(views['team.read']());await assert.rejects(views['connections.status.read']());assert.deepEqual(await views['profile.read'](),{displayName:'',workspaceReady:false});
});

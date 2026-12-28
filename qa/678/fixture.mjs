// Test only. This wrapper is not part of the production Worker bundle or deployment.
import {ApexOwnerTest} from '../../cloudflare/owner-test/worker.mjs';
import {createIndependentFailoverStore} from '../../cloudflare/owner-test/independent-failover-store.mjs';
import {createEncryptedMultiStore} from '../../server/src/ownerTest/multi-engine.mjs';
export class Fixture extends ApexOwnerTest{
 constructor(state,env){super(state,env,{specialistPipeline:true,services:{},ai:{run:async(model,p)=>({model,choices:[{message:{content:'Hazır.'}}],usage:{prompt_tokens:20,completion_tokens:1}})},verify:async()=>{throw Error('fixture_no_google')}});}
 async fetch(req){const u=new URL(req.url);
  if(u.pathname==='/fixture/legacy'&&req.method==='POST'){if(!await this.ownerServices())return new Response('no fixture owner',{status:503});const {path,row}=await req.json();if(!/^apexOwnerTestTasks\/[a-f0-9]{64}$/.test(path)||typeof row?.payload!=='string')return new Response(null,{status:400});await this.db.transaction(async tx=>{if(await tx.get(path))throw Error('fixture_seed_requires_empty');tx.set(path,row);});return Response.json({ok:true});}
  if(u.pathname==='/fixture/state'){if(!await this.ownerServices())return new Response(null,{status:503});const store=createEncryptedMultiStore({db:this.db,key:this.config.key,ownerSub:this.owner});return Response.json(await store.read());}
  if(u.pathname==='/fixture/failover'){const store=createIndependentFailoverStore({db:this.db,key:this.config.key,ownerSub:this.owner});return Response.json(await store.tx(old=>({state:{...old,n:old.n+1},value:{previous:old}})));}
  return super.fetch(req);
 }
}
export default{fetch(req,env){return env.TEST.get(env.TEST.idFromName('fixture')).fetch(req);}};

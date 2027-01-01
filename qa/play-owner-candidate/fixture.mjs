// Test only. This wrapper is not part of the production Worker bundle or deployment.
import {ApexOwnerTest} from '../../cloudflare/owner-test/worker.mjs';
import {createIndependentFailoverStore} from '../../cloudflare/owner-test/independent-failover-store.mjs';
import {createEncryptedMultiStore} from '../../server/src/ownerTest/multi-engine.mjs';
// Real Workerd streams; endpoint is a synthetic fixture and no external DNS or provider requests occur.
async function fakeWeb(url,opts){
 if(url!=='https://mcp.exa.ai/mcp?tools=web_search_exa')throw Error('fixture_outbound_denied');
 const q=JSON.parse(opts.body);
 if(q.method==='initialize')return Response.json({jsonrpc:'2.0',id:q.id,result:{protocolVersion:'2025-03-26',capabilities:{tools:{}},serverInfo:{name:'synthetic'}}});
 if(opts.headers['MCP-Protocol-Version']!=='2025-03-26')return new Response(null,{status:400});
 if(q.method==='notifications/initialized')return new Response(null,{status:202});
 if(q.method!=='tools/call'||q.params?.name!=='web_search_exa'||q.params?.arguments?.query!=='APEX test')throw Error('fixture_unapproved_request');
 const enc=new TextEncoder(),reply='event: message\r\ndata: '+JSON.stringify({jsonrpc:'2.0',id:q.id,result:{content:[{type:'text',text:'Synthetic test result'}]}})+'\r\n\r\n';
 return new Response(new ReadableStream({start(c){c.enqueue(enc.encode(reply.slice(0,21)));c.enqueue(enc.encode(reply.slice(21)));/* no EOF */}}),{headers:{'content-type':'text/event-stream'}});
}
export class Fixture extends ApexOwnerTest{
 constructor(state,env){super(state,env,{specialistPipeline:true,services:{},connectorFetch:fakeWeb,ai:{run:async(model,p)=>({model,choices:[{message:{content:'Hazır.'}}],usage:{prompt_tokens:20,completion_tokens:1}})},verify:async()=>{throw Error('fixture_no_google')},playBindingJwksFetch:async url=>{if(url!=='https://www.googleapis.com/oauth2/v3/certs')throw Error('fixture_outbound_denied');return Response.json({keys:[JSON.parse(env.APEX_CF_FIXTURE_PLAY_GOOGLE_JWK)]});}});}
 async fetch(req){const u=new URL(req.url);
  if(u.pathname==='/fixture/legacy'&&req.method==='POST'){if(!await this.ownerServices())return new Response('no fixture owner',{status:503});const {path,row}=await req.json();if(!/^apexOwnerTestTasks\/[a-f0-9]{64}$/.test(path)||typeof row?.payload!=='string')return new Response(null,{status:400});await this.db.transaction(async tx=>{if(await tx.get(path))throw Error('fixture_seed_requires_empty');tx.set(path,row);});return Response.json({ok:true});}
  if(u.pathname==='/fixture/state'){if(!await this.ownerServices())return new Response(null,{status:503});const store=createEncryptedMultiStore({db:this.db,key:this.config.key,ownerSub:this.owner});return Response.json(await store.read());}
  if(u.pathname==='/fixture/failover'){const store=createIndependentFailoverStore({db:this.db,key:this.config.key,ownerSub:this.owner});return Response.json(await store.tx(old=>({state:{...old,n:old.n+1},value:{previous:old}})));}
  if(u.pathname.startsWith('/play-owner-candidate/v1/'))return super.fetch(new Request('https://fixture-owner.example'+u.pathname,req));
  return super.fetch(req);
 }
}
export default{fetch(req,env){return env.TEST.get(env.TEST.idFromName('fixture')).fetch(req);}};

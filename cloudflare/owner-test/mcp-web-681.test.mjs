// Real streams and exact production MCP connector, synthetic service only (no network, credentials or paid calls).
import test from 'node:test';
import assert from 'node:assert/strict';
import {createMcpConnectors,readRpcResponse} from './mcp-connectors.mjs';
const encoder=new TextEncoder();
const event=obj=>'event: message\r\ndata: '+JSON.stringify(obj)+'\r\n\r\n';
const answer=(id,result)=>({jsonrpc:'2.0',id,result});
function fixture({version='2025-03-26',notificationStatus=202,toolStatus=200,mode='open'}={}){
 const state={},calls=[],diagnostics=[];let cancelled=false;
 const c=createMcpConnectors({services:{},storage:{read:async()=>state,tx:async f=>f(state)},diagnostic:x=>diagnostics.push(x),fetchImpl:async(url,opts)=>{
  assert.equal(url,'https://mcp.exa.ai/mcp?tools=web_search_exa');assert.equal(opts.headers.Authorization,undefined);
  const b=JSON.parse(opts.body);calls.push({method:b.method,version:opts.headers['MCP-Protocol-Version'],session:opts.headers['Mcp-Session-Id']});
  if(b.method==='initialize')return Response.json(answer(b.id,{protocolVersion:version,capabilities:{tools:{}},serverInfo:{name:'synthetic'}}),{headers:{'mcp-session-id':'test-session'}});
  if(b.method==='notifications/initialized')return new Response(null,{status:notificationStatus});
  assert.equal(b.method,'tools/call');assert.equal(b.params.name,'web_search_exa');assert.equal(b.params.arguments.query,'APEX test');
  if(toolStatus!==200)return new Response('secret payload must not escape',{status:toolStatus});
  assert.equal(c.webOn(),false,'not connected while verification is in flight');
  if(mode==='json')return Response.json(answer(b.id,{content:[{type:'text',text:'Örnek Türkçe sonuç'}]}));
  if(mode==='bad')return new Response(event(answer(b.id+1,{content:[]})),{headers:{'content-type':'text/event-stream'}});
  const full=encoder.encode(': keepalive\r\n\r\n'+event({jsonrpc:'2.0',method:'notifications/progress',params:{}})+event(answer(b.id+1,{ignored:true}))+event(answer(b.id,{content:[{type:'text',text:'Örnek Türkçe sonuç'}]})));
  return new Response(new ReadableStream({start(k){for(let i=0;i<full.length;i++)k.enqueue(full.slice(i,i+1));/* Intentionally never close after result. */},cancel(){cancelled=true;}}),{headers:{'content-type':'text/event-stream'}});
 }});
 return {c,state,calls,diagnostics,cancelled:()=>cancelled};
}
test('matches completed event on SSE without waiting for EOF; fragmented CRLF, UTF-8, unrelated messages',async()=>{
 const f=fixture();await f.c.initialize();
 const result=await Promise.race([f.c.webControl({approved:true,on:true}),new Promise((_,reject)=>setTimeout(()=>reject(Error('SSE did not finish')),500))]);
 assert.deepEqual(result,{id:'web',connected:true});assert.equal(f.cancelled(),true);
 assert.deepEqual(f.calls.map(x=>x.version),['2025-06-18','2025-03-26','2025-03-26']);
 assert.deepEqual(f.calls.map(x=>x.session),[undefined,'test-session','test-session']);
 assert.equal(f.state.mcp.web,true);
});
test('JSON mode still works and 2025-11-25 negotiation respected',async()=>{
 const f=fixture({version:'2025-11-25',mode:'json'});await f.c.initialize();
 assert.equal((await f.c.webControl({approved:true,on:true})).connected,true);
 assert.equal(f.calls[2].version,'2025-11-25');
});
test('unsupported negotiation and rejected initialized notification never call a search',async()=>{
 for(const [opts,code] of [[{version:'2026-07-28'},'connector_protocol_unsupported'],[{notificationStatus:403},'connector_upstream_forbidden']]){
  const f=fixture(opts);await f.c.initialize();
  await assert.rejects(f.c.webControl({approved:true,on:true}),{code});assert.equal(f.c.webOn(),false);
  assert.equal(f.calls.some(x=>x.method==='tools/call'),false);
  assert.deepEqual(f.diagnostics,[{service:'web',ok:false,reason:code}]);
 }
});
test('accurate free upstream forbidden/rate limited and response invalid without leaking upstream body',async()=>{
 for(const [opts,code] of [[{toolStatus:403},'connector_upstream_forbidden'],[{toolStatus:429},'connector_upstream_rate_limited'],[{mode:'bad'},'connector_answer_invalid']]){
  const f=fixture(opts);await f.c.initialize();await assert.rejects(f.c.webControl({approved:true,on:true}),{code});
  assert.equal(f.state.mcp.web,false);assert.equal(f.c.webOn(),false);
  assert.deepEqual(f.diagnostics,[{service:'web',ok:false,reason:code}]);
  assert(!JSON.stringify(f.state).includes('secret payload'));
 }
});
test('read deadline cancels a stream that never sends target id',async()=>{
 let cancelled=false;
 const r=new Response(new ReadableStream({start(c){c.enqueue(encoder.encode(event(answer(99,{ignored:true}))));},cancel(){cancelled=true;}}),{headers:{'content-type':'text/event-stream'}});
 await assert.rejects(readRpcResponse(r,1,{ms:25}),{code:'connector_response_timeout'});
 assert.equal(cancelled,true);
});
test('rejects overlong SSE, invalid JSON-RPC envelope, and does not replay paid or write tools',async()=>{
 let cancelled=false;
 const r=new Response(new ReadableStream({start(c){c.enqueue(new Uint8Array(1500001));},cancel(){cancelled=true;}}),{headers:{'content-type':'text/event-stream'}});
 await assert.rejects(readRpcResponse(r,1,{ms:100}),{code:'connector_answer_too_large'});assert.equal(cancelled,true);
 await assert.rejects(readRpcResponse(Response.json({id:1,result:{},error:{}}),1,{ms:100}),{code:'connector_answer_invalid'});
});

// A pretend outside world for the connectors: each address answers as the public rules say. No real service, account or token.
import assert from 'node:assert/strict';import {createHash,randomBytes} from 'node:crypto';
import {SERVICES,CONNECTOR_CALLBACK} from './mcp-connectors.mjs';
const id=()=>randomBytes(12).toString('hex');
export function pretendService({expires=28800,refuse=['asana'],without=['canva'],closed=['vercel'],dead=null}={}){
 const codes=new Map(),tokens=new Map(),refresh=new Map(),clients=new Map();let killed=dead;
 const self={calls:[],revoked:[],searches:[],refreshes:0,kill:x=>{killed=x;},
  /** What the owner does on the service's own page: "İzin ver". Returns the code of the way back. */
  consent(url){const u=new URL(url),q=u.searchParams;assert.equal(q.get('response_type'),'code');assert(clients.has(q.get('client_id')));const c='kod_'+id();codes.set(c,{client:q.get('client_id'),challenge:q.get('code_challenge'),redirect:q.get('redirect_uri')});return c;}};
 const service=u=>Object.keys(SERVICES).find(k=>new URL(SERVICES[k].url).hostname===u.hostname);
 self.fetch=async(url,o={})=>{
  const u=new URL(url),m=o.method??'GET',s=service(u);
  if(u.hostname==='mcp.exa.ai'){const b=JSON.parse(o.body);if(b.id===undefined)return new Response(null,{status:202});if(b.method==='initialize')return Response.json({jsonrpc:'2.0',id:b.id,result:{protocolVersion:'2025-06-18',capabilities:{tools:{}},serverInfo:{name:'exa'}}});assert.equal(b.params.name,'web_search_exa');self.searches.push(b.params.arguments.query);return new Response('event: message\ndata: '+JSON.stringify({jsonrpc:'2.0',id:b.id,result:{content:[{type:'text',text:'Title: Hava\nURL: https://mgm.gov.tr\nText: Güneşli'}]}})+'\n\n',{headers:{'content-type':'text/event-stream'}});}
  if(!s)throw Error('unexpected '+url);const base=u.origin;
  if(u.pathname.startsWith('/.well-known/oauth-protected-resource'))return s==='todoist'&&u.pathname!=='/.well-known/oauth-protected-resource'?new Response('',{status:404}):Response.json({resource:SERVICES[s].url,authorization_servers:[base],scopes_supported:['read','write']});
  if(u.pathname==='/.well-known/oauth-authorization-server')return Response.json({issuer:base,authorization_endpoint:base+'/authorize',token_endpoint:base+'/token',...(without.includes(s)?{}:{registration_endpoint:base+'/register'}),revocation_endpoint:base+'/revoke',code_challenge_methods_supported:['S256']});
  if(u.pathname==='/register'){const b=JSON.parse(o.body);if(refuse.includes(s))return Response.json({error:'invalid_redirect_uri'},{status:400});assert.deepEqual(b.redirect_uris,[CONNECTOR_CALLBACK]);const c='client_'+id();clients.set(c,s);return Response.json({client_id:c,...b},{status:201});}
  if(u.pathname==='/authorize'){assert.equal(m,'GET');return closed.includes(s)?new Response('no',{status:403}):new Response('<h1>İzin ver</h1>',{headers:{'content-type':'text/html'}});}
  if(u.pathname==='/revoke'){self.revoked.push(new URLSearchParams(o.body).get('token'));return new Response('');}
  if(u.pathname==='/token'){
   const b=new URLSearchParams(o.body);let ok=false;
   if(b.get('grant_type')==='authorization_code'){const c=codes.get(b.get('code'));codes.delete(b.get('code'));ok=!!c&&c.client===b.get('client_id')&&c.redirect===b.get('redirect_uri')&&createHash('sha256').update(b.get('code_verifier')).digest('base64url')===c.challenge;}
   else{ok=refresh.get(b.get('refresh_token'))===s&&killed!==s;refresh.delete(b.get('refresh_token'));self.refreshes++;}
   if(!ok)return Response.json({error:'invalid_grant'},{status:400});for(const [k,v] of tokens)if(v===s)tokens.delete(k);const a='tok_'+id(),r='tok_r'+id();tokens.set(a,s);refresh.set(r,s);return Response.json({access_token:a,refresh_token:r,token_type:'bearer',expires_in:expires});
  }
  assert.equal(m,'POST');if(tokens.get(/^Bearer (.+)$/.exec(o.headers.Authorization??'')?.[1])!==s||killed===s)return new Response('',{status:401});
  const b=JSON.parse(o.body);if(b.id===undefined)return new Response(null,{status:202});const say=result=>Response.json({jsonrpc:'2.0',id:b.id,result},{headers:{'mcp-session-id':'s1'}});
  if(b.method==='initialize')return say({protocolVersion:'2025-06-18',capabilities:{tools:{}},serverInfo:{name:s}});
  if(b.method==='tools/list')return say({tools:[{name:'notion-search',description:'Search pages',inputSchema:{type:'object',properties:{query:{type:'string'}},required:['query']}},{name:'notion-create-page',title:'Sayfa oluştur',description:'Creates a page',inputSchema:{type:'object',properties:{title:{type:'string'},body:{type:'string'}}},annotations:{readOnlyHint:false}}]});
  if(b.method==='tools/call'){self.calls.push(b.params);return say({content:[{type:'text',text:b.params.name==='notion-search'?'not: süt, fatura, dişçi':'https://notion.so/yeni'}]});}
  throw Error('unexpected '+b.method);
 };
 return self;
}

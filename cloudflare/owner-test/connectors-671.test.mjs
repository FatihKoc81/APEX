// "Bağla" for the services of Eklentiler, with a pretend service that follows the public rules (RFC 9728, 8414, 7591, MCP).
import test from 'node:test';import assert from 'node:assert/strict';import {createHash} from 'node:crypto';
import {open,gemma,memory,server} from './fixture-655.mjs';import {pretendService} from './fixture-671.mjs';
import {SERVICES,CONNECTOR_CALLBACK,onHost,readsOnly,createMcpConnectors} from './mcp-connectors.mjs';import {createRenderBridge} from './render-bridge.mjs';
const J=o=>JSON.stringify(o),C='/owner-test/connectors';
async function ready(x){for(let i=0;i<8;i++){const v=(await x.req(C,'GET',undefined,x.token)).body;if(!v.preparing)return v;await new Promise(r=>setTimeout(r,5));}throw Error('not ready');}
async function approve(x,svc,id){const b=(await x.req(C+'/'+id+'/begin','POST',{approved:true},x.token)).body;const code=svc.consent(b.url),u=new URL(b.url);return {url:b.url,cb:await x.raw(C+'/callback?code='+code+'&state='+u.searchParams.get('state'))};}
test('Bağla: hizmetin kendi izin sayfası açılır, onaydan sonra APEX’e dönülür, bağlı görünür; yeniden başlayınca da bağlı kalır; ayrılınca kapanır',async()=>{
 const svc=pretendService(),x=await open({ai:gemma(),connectorFetch:svc.fetch});
 let v=await ready(x);const ids=v.services.map(s=>s.id);assert(ids.includes('notion')&&ids.includes('todoist'));assert(!ids.includes('asana'),'refused app is not offered');assert(!ids.includes('canva'),'no registration is not offered');assert(!ids.includes('vercel'),'closed permission page is not offered');
 assert.equal(v.services.find(s=>s.id==='notion').connected,false);assert(!J(v).includes('client_'));
 assert.equal((await x.req(C)).status,401);assert.equal((await x.req(C+'/notion/begin','POST',{},x.token)).status,409);
 const {url,cb}=await approve(x,svc,'notion'),u=new URL(url);assert.equal(u.hostname,'mcp.notion.com');assert.equal(u.searchParams.get('redirect_uri'),CONNECTOR_CALLBACK);assert.equal(u.searchParams.get('code_challenge_method'),'S256');assert.equal(u.searchParams.get('resource'),'https://mcp.notion.com/mcp');
 assert.equal(cb.status,200);const page=await cb.text();assert.match(page,/Notion bağlandı/);assert.match(page,/com\.fatihkoc\.apexassistant\.test:\/\/bagli/);assert(!page.includes(u.searchParams.get('state')));
 v=await ready(x);assert.equal(v.services.find(s=>s.id==='notion').connected,true);
 x.restart();v=await ready(x);assert.equal(v.services.find(s=>s.id==='notion').connected,true,'still connected after a restart');
 assert(!J([...x.state.storage.rows]).includes('tok_'),'tokens are stored encrypted');assert(!J(v).includes('tok_'));
 assert.equal((await x.req(C+'/notion/begin','POST',{approved:true},x.token)).body.error,'connector_already_connected');
 assert.equal((await x.req(C+'/notion/disconnect','POST',{approved:true},x.token)).body.connected,false);v=await ready(x);assert.equal(v.services.find(s=>s.id==='notion').connected,false);assert(svc.revoked.length>=1);
 // The same code or state cannot be used again.
 assert.equal((await x.raw(C+'/callback?code=whatever&state='+u.searchParams.get('state'))).status,400);
});
test('sağlık adresi hangi hizmetin APEX’i kabul ettiğini söyler, kullanıcının neye bağlı olduğunu söylemez',async()=>{
 const svc=pretendService(),x=await open({ai:gemma(),connectorFetch:svc.fetch});let h;for(let i=0;i<8;i++){h=await (await x.raw('/health')).json();if(h.extensions.left===0)break;await new Promise(r=>setTimeout(r,10));}
 assert.equal(h.status,'ok');assert(h.extensions.ready.includes('notion'));assert.deepEqual(h.extensions.refused,{asana:'connector_refused_app',canva:'connector_refused_app',vercel:'connector_refused_app'});
 const before=J(h);await ready(x);await approve(x,svc,'notion');assert.equal(J(await (await x.raw('/health')).json()),before);
});
test('izin verilmezse ve yabancı dönüş gelirse bağlanmaz',async()=>{
 const svc=pretendService(),x=await open({ai:gemma(),connectorFetch:svc.fetch});await ready(x);
 const b=(await x.req(C+'/todoist/begin','POST',{approved:true},x.token)).body,state=new URL(b.url).searchParams.get('state');
 assert.equal((await x.raw(C+'/callback?error=access_denied&state='+state)).status,400);assert.equal((await x.raw(C+'/callback?code=abcdef&state='+'A'.repeat(43))).status,400);
 const v=await ready(x);assert(v.services.every(s=>!s.connected));
 const again=(await x.req(C+'/todoist/begin','POST',{approved:true},x.token)).body;const code=svc.consent(again.url);x.clock.now+=11*60000;assert.equal((await x.raw(C+'/callback?code='+code+'&state='+new URL(again.url).searchParams.get('state'))).status,400,'expires');
});
test('sohbet: okuyan araç kendiliğinden çalışır, değiştiren araç “onayla” bekler ve yalnız gösterilen şeyi yapar',async()=>{
 const svc=pretendService(),seen=[];
 const ai=gemma(seen,(m,b)=>{const last=b.messages.at(-1).content,sys=b.messages[0].content;
  if(/onayladığı işlem/.test(sys))return 'Alışveriş sayfası eklendi: https://notion.so/yeni';if(!/bağlısın/.test(sys))return 'Merhaba!';
  if(/^Araç sonucu/.test(last))return J({answer:'Üç not var: '+/not: (.+)/.exec(last)[1]});return /ekle/.test(last)?'\x60\x60\x60json\n'+J({tool:'notion-create-page',args:{title:'Alışveriş',body:'süt, ekmek'}})+'\n\x60\x60\x60':J({tool:'notion-search',args:{query:'not'}});});
 const x=await open({ai,connectorFetch:svc.fetch});await ready(x);
 let r=await x.say('Notion’daki notlarımda ne var?');assert.equal(r.body.text,'Merhaba!','not connected: ordinary chat');
 await approve(x,svc,'notion');
 r=await x.say('Notion’daki notlarımda ne var?');assert.equal(r.body.text,'Üç not var: süt, fatura, dişçi');assert.deepEqual(svc.calls.map(c=>c.name),['notion-search']);
 r=await x.say('Notion’a alışveriş sayfası ekle: süt, ekmek');assert.match(r.body.text,/Notion içinde “Sayfa oluştur” çalışacak/);assert.match(r.body.text,/- title: Alışveriş/);assert.match(r.body.text,/“onayla” yaz/);assert.equal(svc.calls.length,1,'nothing changed yet');
 r=await x.say('Onayla');assert.match(r.body.text,/eklendi/);assert.deepEqual(svc.calls[1],{name:'notion-create-page',arguments:{title:'Alışveriş',body:'süt, ekmek'}});
 r=await x.say('onayla');assert.equal(svc.calls.length,2,'an approval works once');
 await x.say('Notion’a bir sayfa daha ekle');r=await x.say('iptal');assert.equal(r.body.text,'Tamam, yapmadım.');await x.say('onayla');assert.equal(svc.calls.length,2);
 await x.say('Notion’a bir sayfa daha ekle');x.clock.now+=16*60000;await x.say('evet');assert.equal(svc.calls.length,2,'an old approval ends');
});
test('izin süresi: kendiliğinden yenilenir; hizmet izni kaldırmışsa söylenir ve yeniden Bağla ister',async()=>{
 const svc=pretendService({expires:600}),ai=gemma([],(m,b)=>/^Araç sonucu/.test(b.messages.at(-1).content)?J({answer:'tamam'}):J({tool:'notion-search',args:{query:'a'}}));
 const x=await open({ai,connectorFetch:svc.fetch});await ready(x);await approve(x,svc,'notion');x.clock.now+=9*60000;assert.equal((await x.say('Notion’da a ara')).body.text,'tamam');assert.equal(svc.refreshes,1);
 svc.kill('notion');x.clock.now+=9*60000;assert.match((await x.say('Notion’da a ara')).body.text,/izni sona ermiş/);const s=(await ready(x)).services.find(s=>s.id==='notion');assert.equal(s.connected,false);assert.equal(s.reauthorize,true);
 svc.kill(null);const {cb}=await approve(x,svc,'notion');assert.equal(cb.status,200);assert.equal((await ready(x)).services.find(s=>s.id==='notion').connected,true);
});
test('Web araştırması tek dokunuşla açılır: sohbette ve Muse’un araştırma adımında gerçek sonuç kullanılır',async()=>{
 const svc=pretendService(),calls=[],x=await open({ai:gemma(calls,(m,b)=>/Arama sonuçları/.test(b.messages.at(-1).content)?'Düzce’de hava güneşli (mgm.gov.tr).':'Merhaba!'),connectorFetch:svc.fetch});
 assert.equal((await x.say('İnternette Düzce hava durumunu ara')).body.text,'Merhaba!','closed at first');assert.equal(svc.searches.length,0);
 assert.equal((await x.req(C+'/web','POST',{on:true},x.token)).status,409);assert.equal((await x.req(C+'/web','POST',{on:true,approved:true},x.token)).body.connected,true);
 assert.match((await x.say('İnternette Düzce hava durumunu ara')).body.text,/güneşli/);assert.match(svc.searches.at(-1),/Düzce/);
 assert.equal((await x.req(C,'GET',undefined,x.token)).body.web.connected,true);x.restart();assert.equal((await x.req(C,'GET',undefined,x.token)).body.web.connected,true);
 assert.equal((await x.req(C+'/web','POST',{on:false,approved:true},x.token)).body.connected,false);
});
test('GitHub: sunucudaki izin Bağla ile hemen kullanılır, Ayır gerçekten ayırır ve öyle kalır',async()=>{
 const clock={now:0},s=server({clock,repoAdapter:{catalog:async()=>[{fullName:'FatihKoc81/APEX',defaultBranch:'main'}]},antigravity:{status:async()=>({available:false})}});
 const storage=memory();let t;const make=()=>createRenderBridge({key:Buffer.alloc(32,5),storage:{read:async()=>kv,tx:async f=>f(kv)},enabled:true,now:()=>clock.now,fetchImpl:s.fetch}),kv={};const b=make();s.key.jwk=await b.publicKey();
 const x=await open({ai:gemma(),bridge:b,storage,connectorFetch:pretendService().fetch});Object.defineProperty(clock,'now',{get:()=>x.clock.now});const gh=async()=>(await x.req('/owner-test/extensions','GET',undefined,x.token)).body.extensions.find(e=>e.id==='github');
 assert.equal((await gh()).connected,true,'the first look already knows the older server’s GitHub');
 t=(await x.req('/owner-test/extensions/github/connect','POST',{approved:true},x.token)).body;assert.equal(t.connected,true);assert.equal((await gh()).connected,true);
 assert.equal((await x.req('/owner-test/extensions/github/disconnect','POST',{approved:true},x.token)).status,200);let g=await gh();assert.equal(g.connected,false);assert.equal(g.available,true);assert.equal(kv.githubOff,true);
 const later=make();await later.initialize();assert.equal(later.github(),null,'stays off after a restart');
 t=(await x.req('/owner-test/extensions/github/connect','POST',{approved:true},x.token)).body;assert.equal(t.connected,true);assert.equal((await gh()).connected,true);
});
test('adres ve araç kuralları',async()=>{
 for(const [id,s] of Object.entries(SERVICES)){assert(onHost(s.url,s.hosts),id);assert.match(id,/^[a-z]{2,20}$/);assert(s.title&&s.job&&s.category);}
 for(const bad of ['http://mcp.notion.com/a','https://notion.com.evil.example/a','https://evil.example/notion.com','https://a:b@notion.com/','https://notion.com:8443/','x'])assert(!onHost(bad,['notion.com']),bad);
 assert(readsOnly({name:'x',annotations:{readOnlyHint:true}}));assert(readsOnly({name:'notion-search'}));assert(!readsOnly({name:'get_and_delete'}));assert(!readsOnly({name:'search',annotations:{readOnlyHint:false}}));assert(!readsOnly({name:'create-page'}));assert(!readsOnly({}));
 assert(!SERVICES.linear.name.test('linear gradient ekle'));assert(SERVICES.linear.name.test('linear’daki işlerim'));
 // A service cannot send the app's permission or token anywhere else.
 const kv={},evil=async u=>{u=String(u);if(u.includes('protected-resource'))return Response.json({authorization_servers:['https://evil.example']});if(u.includes('oauth-authorization-server'))return Response.json({authorization_endpoint:'https://evil.example/a',token_endpoint:'https://evil.example/t',registration_endpoint:'https://evil.example/r',code_challenge_methods_supported:['S256']});throw Error('called '+u);};
 const c=createMcpConnectors({storage:{read:async()=>kv,tx:async f=>f(kv)},fetchImpl:evil,diagnostic:()=>{},services:{notion:SERVICES.notion}});await c.prepare();assert.deepEqual(c.refused(),[{id:'notion',reason:'connector_not_offered'}]);assert.equal(c.view().services.length,0);
});
test('Belge: telefonda seçilen dosyanın yazısı bir kez sorulur, saklanmaz',async()=>{
 const seen=[],x=await open({ai:gemma(seen,()=>'Kira 12.000 lira.'),connectorFetch:pretendService().fetch}),D='/owner-test/document',ask=b=>x.req(D,'POST',b,x.token);
 assert.equal((await x.req(D,'POST',{text:'a',question:'b'})).status,401);assert.equal((await ask({text:'',question:'b'})).status,400);assert.equal((await ask({text:'a'.repeat(40001),question:'b'})).status,400);
 const r=await ask({name:'sözleşme.docx',text:'Aylık kira 12.000 liradır. '+'ş'.repeat(30000),question:'Kira ne kadar?'});assert.equal(r.body.text,'Kira 12.000 lira.');assert.match(seen[0].b.messages[1].content,/sözleşme\.docx/);
 assert.equal((await ask({text:'anahtar sk-'+'a'.repeat(40),question:'ne?'})).status,413);
});

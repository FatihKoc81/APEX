// Runs the real Worker code behind the app's own address on the test machine, with pretend model providers and a pretend older
// server. Starts with the Worker that is live now and switches to this branch's Worker over the same stored data, as a live update does.
// The services of Eklentiler are pretend too: their permission page opens in the phone's own browser and leads back to the app.
// usage: node host.mjs <new worker dir> <old worker dir|-> <crt> <key> [port]
import http from 'node:http';import https from 'node:https';import {readFileSync,appendFileSync} from 'node:fs';import {createHash,randomBytes} from 'node:crypto';import {resolve} from 'node:path';import {pathToFileURL} from 'node:url';
const [,,newDir,oldDir,crt,keyFile,port='18443']=process.argv,HOST='apex-owner-test-isolated.fatihkoc7.workers.dev',load=(d,f)=>import(pathToFileURL(resolve(d,f)));
const fx=await load(newDir,'fixture-655.mjs'),{pretendService}=await load(newDir,'fixture-671.mjs'),{SERVICES}=await load(newDir,'mcp-connectors.mjs'),svc=pretendService(),svcHosts=new Set(['github.com',...Object.values(SERVICES).map(x=>new URL(x.url).hostname)]),{createRenderBridge}=await load(newDir,'render-bridge.mjs'),sha=v=>createHash('sha256').update(v).digest('hex'),wait=ms=>new Promise(r=>setTimeout(r,ms));
const log=t=>{const l=new Date().toISOString().slice(11,19)+' '+t;console.log(l);};
let worker=null,current=oldDir==='-'?'new':'old',pairing=null,lastToken=null,timer=null;
const mem=fx.memory(),storage={...mem,setAlarm:async t=>{await mem.setAlarm(t);clearTimeout(timer);timer=setTimeout(ring,Math.max(20,t-Date.now()));}};
async function ring(){mem.fire();try{await worker?.alarm();}catch(e){log('ALARM '+e.message);}}
const J=o=>JSON.stringify(o),role=b=>/ekibinin (\w+) ajanısın/.exec(b.messages?.[0]?.content??'')?.[1]??'chat';
async function reply(b){
 const r=role(b),ctx=(()=>{try{return JSON.parse(b.messages[1].content);}catch{return {};}})(),order=String(ctx.prompt??'');log('MODEL '+b.model+' '+r);
 if(r==='chat'){await wait(700);return /hazır/i.test(b.messages.at(-1).content)&&b.messages.at(-1).content.length<80?'hazır':'Ankara. Türkiye’nin başkenti 13 Ekim 1923’ten beri Ankara.';}
 if(r==='manager'&&/logo/.test(order)){await wait(4000);const car=/araba/.test(order);return J({mode:'parallel',steps:[{id:'logo',role:'image',prompt:car?'A racing car logo':'A golden castle logo on navy',dependsOn:[]},{id:'model',role:'model3d',prompt:car?'A low poly racing car':'A stylized medieval castle',dependsOn:[]},{id:'yazi',role:'analysis',prompt:'Kısa bir tanıtım yaz',dependsOn:[]}]});}
 if(r==='analysis'){await wait(7000);return 'Kalenin kapıları açılıyor: kuşat, savun, büyüt.';}
 if(r==='manager'){await wait(5000);return J({mode:'parallel',steps:[{id:'kod',role:'writer',prompt:'Kumanda düğmesini düzelt',dependsOn:[],files:['src/a.js']},{id:'deneme',role:'test_writer',prompt:'Düğme için deneme yaz',dependsOn:[],files:['test/a.test.js']},{id:'inceleme',role:'review',prompt:'Değişikliği incele',dependsOn:['kod','deneme'],files:[]}]});}
 if(r==='writer'||r==='test_writer'){await wait(/zor/.test(order)?6000:r==='writer'?12000:9000);const f=JSON.parse(b.messages[1].content).files[0].path;return J({patch:[{path:f,old:'eski',new:'yeni'}],summary:'değişti'});}
 if(r==='review'&&/zor/.test(order)){await wait(4000);const ok=(ctx.prior??[]).every(x=>x.role!=='writer'||x.provider==='claude_opus');return J({approved:ok,summary:ok?'Uzun basma da çalışıyor.':'Uzun basma hâlâ çalışmıyor.'});}
 if(r==='review'){await wait(9000);return J({approved:true,summary:'Değişiklik doğru, denemeler yeterli.'});}
 if(/logo/.test(order)){await wait(4000);const gap=(ctx.prior??[]).some(x=>x.gap);return J({done:true,answer:gap?'Araba logosu ve tanıtım yazısı hazır. 3D araba modeli yapılamadı: Tripo isteği geri çevirdi, ücret alınmadı.':'Kale logosu, 3D kale modeli ve tanıtım yazısı hazır. Dosyalar görevin içinde.'});}
 if(/zor/.test(order)){await wait(4000);return J({done:true,answer:'Zor kumanda hatası çözüldü. Ergo iki kez denedi, Opus bitirdi; testler geçti.'});}
 await wait(5000);return J({done:true,answer:'Kumanda düğmesi düzeldi. Ergo yazdı, DeepSeek denedi, Muse inceledi; testler geçti. Değişiklik ayrı dalda bekliyor.'});
}
let made={prompt:'',at:0};
const providers=fx.providers({reply,picture:readFileSync(new URL('../../android-owner/app/src/main/res/drawable-nodpi/apex_mark.png',import.meta.url)),model:fx.glb(700000),image:async b=>{log('IMAGE '+b.model);await wait(7000);},order:b=>{log('TRIPO '+b.model);made={prompt:b.prompt,at:Date.now()};},status:()=>({status:/car/.test(made.prompt)?'failed':Date.now()-made.at<18000?'running':'success'})});
const ghRepo='FatihKoc81/F_TV',repoAdapter={catalog:async()=>[{fullName:ghRepo,defaultBranch:'main',private:false,canWrite:true,branchAccess:true},{fullName:'FatihKoc81/APEX',defaultBranch:'main',private:false,canWrite:true,branchAccess:true}],branches:async()=>['main'],resolveTarget:async()=>({kind:'matched',repo:ghRepo,sourceRef:{sourceBranch:'main',sourceSha:'a'.repeat(40)}}),list:async()=>['src/a.js','test/a.test.js'],read:async(r,br,f)=>f.map(path=>({path,content:'eski'})),resumeWrite:async()=>null,write:async w=>({repo:w.repo,branch:w.branch,sha:'b'.repeat(40)}),review:async()=>[{diff:'-eski +yeni'}],integrate:async()=>{await wait(6000);return {sha:'c'.repeat(40),testsPassed:true,checks:[{name:'test',status:'success'}],apks:[]};},health:async()=>[{repo:'F_TV',run:'Android derleme',ok:false,at:new Date(Date.now()-7200000).toISOString()},{repo:'APEX',run:'Build',ok:true,at:new Date().toISOString()}]};
const agJobs=[{id:'ag_'+'d'.repeat(32),title:'Telefonda parmakla oynanan basit bir penaltı oyunu',repo:null,round:1,continuable:true,provider:'antigravity',state:'completed',createdAt:Date.now()-3600000,updatedAt:Date.now()-1800000,result:'Penaltı oyunu hazır. Dosyası İndirilenler klasörüne indi.',totalTokens:1200,cancelRequested:false,error:null}];
// A real, tiny zip: one stored file named index.html.
const zip=(()=>{const name=Buffer.from('index.html'),data=Buffer.from('<p>APEX</p>');let c=~0;for(const x of data){c^=x;for(let i=0;i<8;i++)c=c>>>1^(c&1?0xedb88320:0);}c=~c>>>0;const l=Buffer.alloc(30),d=Buffer.alloc(46),e=Buffer.alloc(22);l.writeUInt32LE(0x04034b50);l.writeUInt16LE(20,4);l.writeUInt32LE(c,14);l.writeUInt32LE(data.length,18);l.writeUInt32LE(data.length,22);l.writeUInt16LE(name.length,26);d.writeUInt32LE(0x02014b50);d.writeUInt16LE(20,4);d.writeUInt16LE(20,6);d.writeUInt32LE(c,16);d.writeUInt32LE(data.length,20);d.writeUInt32LE(data.length,24);d.writeUInt16LE(name.length,28);const off=30+name.length+data.length;e.writeUInt32LE(0x06054b50);e.writeUInt16LE(1,8);e.writeUInt16LE(1,10);e.writeUInt32LE(46+name.length,12);e.writeUInt32LE(off,16);return Buffer.concat([l,name,data,d,name,e]);})();
const antigravity={status:async()=>({provider:'antigravity',available:true,reason:'ready',freeOnly:true,dailyLimit:10,remainingToday:7}),list:async()=>({jobs:agJobs}),start:async b=>{const j={...agJobs[0],id:'ag_'+randomBytes(16).toString('hex'),title:String(b.prompt).slice(0,80),state:'in_progress',continuable:false,createdAt:Date.now(),updatedAt:Date.now(),result:''};agJobs.unshift(j);setTimeout(()=>Object.assign(j,{state:'completed',continuable:true,updatedAt:Date.now(),result:'İş bitti.'}),20000);log('ANTIGRAVITY start');return {status:201,body:j};},detail:async id=>{const j=agJobs.find(j=>j.id===id);return j?{status:200,body:j}:{status:404,body:{error:'antigravity_not_found'}};},cancel:async id=>({status:200,body:{...agJobs.find(j=>j.id===id),state:'cancelled'}}),file:async()=>{log('ANTIGRAVITY file');return {status:200,file:zip};}};
const older=fx.server({clock:{get now(){return Date.now();}},repoAdapter,antigravity,screen:{answer:async()=>({status:200,body:{text:'Sağ üst köşedeki büyütece dokun.',model:'gemini'}})},fetchImpl:providers,configs:()=>[['kimi','kimi-k3.1-pro','https://api.moonshot.ai/v1'],['openai','gpt-4.1-mini','https://api.openai.com/v1'],['deepseek_v41','deepseek-flash','https://api.deepseek.com/v1'],['amazon_ergo','amazon/ergo-1.0','https://openrouter.ai/api/v1'],['muse_ember','meta/muse-ember-1.1:free','https://openrouter.ai/api/v1']].map(([id,model,baseUrl])=>({id,model,baseUrl,kind:'openai',key:id==='amazon_ergo'||id==='muse_ember'?fx.OR:fx.KIMI,configured:true}))});
// Nothing leaves this machine: every address the Worker asks is answered here or refused.
globalThis.fetch=async(url,o={})=>{const u=String(url?.url??url);log('OUT '+u.split('?')[0]);if(u.startsWith('https://github.com/login/device/code'))return Response.json({error:'Not Found'},{status:404});if(/api\.moonshot\.ai|openrouter\.ai|api\.deepseek\.com|(?:openapi|cdn)\.tripo3d\.ai/.test(u))return providers(url,o);if(u.startsWith('https://api.openai.com/'))return Response.json({model:'gpt-4.1-mini',choices:[{message:{content:'hazır'}}],usage:{prompt_tokens:20,completion_tokens:4}});throw Error('no outside access: '+u);};
const kvRows=new Map([['durum',J({sonGece:{gece:'2026-12-26',durum:'bitti',basladi:'2026-12-26T00:00Z',bitti:'2026-12-26T00:40Z',ozet:'Hata bulunmadı.'}})]]),kv={get:async(k,t)=>{const v=kvRows.get(k)??null;return v&&(t==='json'||t?.type==='json')?JSON.parse(v):v;},put:async(k,v)=>{kvRows.set(k,v);}};
const key=Buffer.alloc(32,7);
async function start(){
 const dir=current==='old'?oldDir:newDir,{ApexOwnerTest}=await load(dir,'worker.mjs');let bridge;
 const env={APEX_CF_TEST_ENABLED:'true',APEX_CF_TEST_AUTH_MODE:'paired-device',APEX_CF_TEST_KEY_B64:key.toString('base64'),APEX_CF_TEST_PAIRED_SUB:'paired_'+'q'.repeat(32),...pairing,APEX_CF_TEST_MONTHLY_MODEL_BUDGET_USD:'0',APEX_CF_TEST_BRIDGE_ENABLED:'true',APEX_CF_TEST_GITHUB_DEVICE_MODE:'true',APEX_CF_TEST_GITHUB_DEVICE_CATALOG_APPROVED:'true',APEX_CF_TEST_GITHUB_DEVICE_CATALOG_CLIENT_ID:'Iv23li'+'A'.repeat(14),APEX_CF_TEST_GITHUB_DEVICE_CATALOG_APP_ID:'12345',APEX_CF_TEST_GITHUB_DEVICE_CATALOG_INSTALLATION_ID:'67890',APEX_CF_TEST_GITHUB_DEVICE_CATALOG_WEB_APPROVED:'true',APEX_CF_TEST_GITHUB_DEVICE_CATALOG_WEB_CLIENT_SECRET:'f'.repeat(40),FTV_GECE:kv};
 const fixture={};
 if(current==='new'){
  fixture.connectorFetch=async(u,o)=>{log('SVC '+(o?.method??'GET')+' '+String(u).split('?')[0]);return svc.fetch(u,o);};
  // GitHub's own consent lists the owner's repositories; writing stays with the pretend older server (repoAdapter above).
  fixture.githubFetch=async u=>{u=String(u);log('GITHUB '+u.split('?')[0]);const who={login:'FatihKoc81',type:'User'};if(u.endsWith('/oauth/access_token'))return Response.json({access_token:'ghu_'+'a'.repeat(36),refresh_token:'ghr_'+'b'.repeat(60),expires_in:28800,refresh_token_expires_in:15897600,scope:'',token_type:'bearer'});if(u.endsWith('/user'))return Response.json(who);if(u.includes('/user/installations?'))return Response.json({total_count:1,installations:[{id:67890,app_id:12345,account:who,target_type:'User',repository_selection:'all',permissions:{metadata:'read'}}]});if(u.includes('/repositories?'))return Response.json({total_count:3,repositories:['F_TV','APEX','Hiz'].map(n=>({full_name:'FatihKoc81/'+n,owner:who,default_branch:'main'}))});throw Error('no outside access: '+u);};
  fixture.ai=fx.gemma([],(m,b)=>{const t=b.messages.at(-1).content,sys=b.messages[0].content;log('FREE '+m);
   if(/onayladığı işlem/.test(sys))return 'Alışveriş sayfası eklendi: https://notion.so/yeni';if(/Arama sonuçları/.test(t))return 'Düzce’de hava güneşli (mgm.gov.tr).';
   if(/bağlısın/.test(sys))return /^Araç sonucu/.test(t)?J({answer:'Üç kayıt var: süt, fatura, dişçi'}):J(/ekle/.test(t)?{tool:'notion-create-page',args:{title:'Alışveriş',body:'süt, ekmek'}}:{tool:'notion-search',args:{query:'son'}});
   if(/12\.000|sozlesme|sözleşme/.test(t))return 'Aylık kira 12.000 lira, depozito iki kira.';
   return /ba[sş]kent/i.test(t)?'Ankara. Türkiye’nin başkenti 13 Ekim 1923’ten beri Ankara.':'Merhaba! Nasıl yardımcı olayım?';});fixture.vaultFetch=(u,o)=>providers(u,o);
 }
 worker=new ApexOwnerTest({storage},env,fixture);
 if(current==='new'){await worker.ownerServices().catch(e=>log('SERVICES '+e.message));}
 log('WORKER '+current);
}
// The Worker's own bridge client talks to the pretend older server through the global fetch.
const outside=globalThis.fetch;globalThis.fetch=async(url,o={})=>{if(String(url).startsWith('https://apex-oknl.onrender.com/')){if(current!=='new')throw Error('no bridge');older.key.jwk??=await createRenderBridge({key,storage:{read:async()=>({}),tx:async f=>f({})},enabled:true}).publicKey();await wait(300);return older.fetch(url,o);}return outside(url,o);};
async function handle(req,res){
 const named=String(req.headers.host??HOST).split(':')[0];
 if(svcHosts.has(named)){
  // The service's own permission page, as the phone's browser shows it. The whole page is the one link "İzin ver".
  if(!req.url.startsWith(named==='github.com'?'/login/oauth/authorize?':'/authorize?')){res.writeHead(404);return res.end();}
  const u=new URL('https://'+named+req.url),back=named==='github.com'?u.searchParams.get('redirect_uri')+'?code=fixturecode123&state='+u.searchParams.get('state'):u.searchParams.get('redirect_uri')+'?code='+svc.consent(String(u))+'&state='+u.searchParams.get('state');log('PAGE '+named);
  res.writeHead(200,{'content-type':'text/html; charset=utf-8','cache-control':'no-store'});return res.end('<!doctype html><meta name=viewport content="width=device-width"><title>'+named+'</title><body style="margin:0;font:24px sans-serif"><a style="display:block;height:100vh;padding:35vh 0 0;text-align:center;box-sizing:border-box" href="'+back.replaceAll('&','&amp;')+'">'+named+' Izin ver</a>');
 }
 const chunks=[];for await(const c of req)chunks.push(c);const body=Buffer.concat(chunks),path=req.url;
 try{
  if(req.method==='POST'&&path==='/owner-test/pair/begin'&&!pairing){const b=JSON.parse(body);pairing={APEX_CF_TEST_PAIR_SETUP_SHA256:sha(b.setupCode),APEX_CF_TEST_PAIR_PUBLIC_KEY_SHA256:sha(b.publicKey),APEX_CF_TEST_PAIR_SETUP_EXPIRES_AT:String(Date.now()+840000)};await start();}
  if(!worker){res.writeHead(503,{'content-type':'application/json'});return res.end('{"error":"isolated_test_configuration_required"}');}
  const auth=req.headers.authorization;if(auth)lastToken=auth;
  const r=await worker.fetch(new Request('https://'+HOST+path,{method:req.method,headers:{...(auth?{authorization:auth}:{}),...(req.headers['content-type']?{'content-type':req.headers['content-type']}:{}),...(body.length?{'content-length':String(body.length)}:{})},...(body.length?{body}:{})}));
  const out=Buffer.from(await r.arrayBuffer());log(r.status+' '+req.method+' '+path.split('?')[0]+(r.status>=400?' '+out.toString().slice(0,120):''));
  res.writeHead(r.status,{...Object.fromEntries(r.headers),'content-length':String(out.length)});res.end(out);
 }catch(e){log('500 '+path+' '+e.stack?.split('\n').slice(0,2).join(' '));res.writeHead(500);res.end('{}');}
}
const tls=https.createServer({cert:readFileSync(crt),key:readFileSync(keyFile)},handle),proxy=http.createServer((q,s)=>{s.writeHead(403);s.end();});
proxy.on('connect',(req,socket)=>{socket.on('error',()=>{});if(req.url!==HOST+':443'&&!svcHosts.has(req.url.replace(/:443$/,''))){socket.end('HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n');return;}socket.write('HTTP/1.1 200 Connection Established\r\n\r\n');tls.emit('connection',socket);});
process.on('uncaughtException',e=>log('UNCAUGHT '+e.message));
proxy.listen(Number(port),'127.0.0.1');
// Test controls, only on this machine: the live update, and the one permission the owner gives in "Yetkiler ve izinler".
http.createServer(async(q,s)=>{try{if(q.url==='/new'){current='new';await start();}else if(q.url==='/grant'){const r=await worker.fetch(new Request('https://'+HOST+'/owner-test/permissions/control',{method:'POST',headers:{authorization:lastToken},body:J({id:'github_candidate_write',scope:ghRepo,action:'grant',revision:0,approved:true})}));log('GRANT '+r.status+' '+(await r.text()).slice(0,100));}s.end('ok');}catch(e){log('CONTROL '+e.message);s.statusCode=500;s.end();}}).listen(Number(port)+1,'127.0.0.1');
log('READY');

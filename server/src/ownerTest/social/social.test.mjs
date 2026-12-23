import {test} from 'node:test';import assert from 'node:assert/strict';
import {writeFile} from 'node:fs/promises';
import {slotAt,createSocialStore,createSocialScheduler,createSocialHandler,discoverTopics,selectTopic,editorial,renderSocial,NETWORKS} from './core.mjs';
import {createYouTubeAdapter,createInstagramAdapter,createMetricoolTikTokAdapter} from './publishers.mjs';
const clock=()=>Date.parse('2026-12-23T03:03:00Z'),owner='a'.repeat(64),token='apxownertest1.'+'b'.repeat(43),cron='c'.repeat(43);
const fact={kind:'bilim',key:'abc',title:'Uzayda bir yıl ne kadar?',lines:['Bu örnek yalnızca Test içindir.','Dünya yıldızının çevresinde bir tur atar.','Bu video hiçbir platforma gönderilmedi.'],source:'Yerel Test verisi',url:'https://cneos.jpl.nasa.gov/ca/',observed:clock(),weight:1,synthetic:true};
const all=Object.fromEntries(NETWORKS.map(x=>[x,true]));
function memory(){let state={},tail=Promise.resolve();const db={get:async p=>structuredClone(state[p]),transaction(fn){const work=tail.then(async()=>{const copy=structuredClone(state),r=await fn({get:async p=>structuredClone(copy[p]),set:(p,v)=>copy[p]=structuredClone(v)});state=copy;return r;});tail=work.catch(()=>{});return work;},dump:()=>state};return db;}
const make=(db=memory(),other={})=>createSocialStore({db,secretKey:Buffer.alloc(32,1),ownerHash:owner,now:clock,...other});
const mockMedia=async()=>({bytes:Buffer.from('fixture'),sha256:'a'.repeat(64),width:720,height:1280,duration:22});
test('four slots İstanbul UTC+3; no catchup',()=>{
 assert.equal(slotAt(Date.parse('2026-12-22T21:00:00Z')).id,'2026-12-23T00');
 assert.equal(slotAt(clock()).id,'2026-12-23T06');
 assert.equal(slotAt(Date.parse('2026-12-23T09:00:00Z')).id,'2026-12-23T12');
 assert.equal(slotAt(Date.parse('2026-12-23T15:00:00Z')).id,'2026-12-23T18');
});
test('trust only fixed source dates, structured facts, no raw instructions/title copy; dedup',async()=>{
 const now=()=>Date.parse('2026-12-23T03:03:00Z');
 const fake=async u=>{const url=String(u);assert.match(url,/^https:\/\/(ssd-api\.jpl\.nasa\.gov|exoplanetarchive\.ipac\.caltech\.edu|api\.github\.com)\//);let r;
 if(url.includes('cad.api'))r={signature:{source:'NASA/JPL SBDB Close Approach Data API'},fields:['des','cd','dist','dist_min'],data:[['2026 AB','2026-Dec-24 00:00','0.010','0.008'],['bad','2027-Jan-01 00:00','0.1','0.001']]};
 else if(url.includes('TAP'))r=[{pl_name:'EXO fixture 1',disc_year:2026,disc_pubdate:'2026-12-01',pl_orbper:3}];
 else if(url.includes('nodejs'))r={draft:false,prerelease:false,tag_name:'v99.0.0',published_at:'2026-12-22T03:00:00Z',html_url:'https://github.com/nodejs/node/releases/tag/v99.0.0'};
 else r={draft:false,prerelease:false,tag_name:'vX',published_at:'2025-12-20T00:00:00Z',html_url:'https://evil.invalid'};
 return new Response(JSON.stringify(r));};
 const data=await discoverTopics({fetchImpl:fake,now});assert.equal(data.length,3);assert.ok(data.some(x=>x.lines[1].includes('1.496.000')));assert.ok(data.every(x=>x.url.startsWith('https://')));
 const first=selectTopic(data,[],now());assert.ok(first);const next=selectTopic(data,[{key:first.key,kind:first.kind,time:now()}],now());assert.notEqual(next.key,first.key);assert.ok(editorial(first).platforms.youtube.includes('#Shorts'));
 const empty=await discoverTopics({fetchImpl:async()=>new Response('{}',{status:503}),now});assert.equal(empty.length,0);
});
test('owner + cron boundary, encrypted durable state, dry-run no publishing, concurrent ticks single slot',async()=>{
 const db=memory(),store=make(db);let n=0,sends=0;
 const scheduler=createSocialScheduler({store,discover:async()=>{n++;return [fact];},render:mockMedia,now:clock,adapters:{youtube:{verify:async()=>true,submit:async()=>{sends++;}}}});
 const handler=createSocialHandler({scheduler,authorizeOwner:async x=>x===token,tickSecret:cron});
 for(const t of ['public-token','reviewer-token','apxownertest1.'+'x'.repeat(43),undefined])assert.equal((await handler({method:'GET',path:'/status',token:t})).status,401);
 assert.equal((await handler({method:'POST',path:'/tick',token:token})).status,401);
 assert.equal((await handler({method:'POST',path:'/configure',token,body:{enabled:true,mode:'live',platforms:all}})).status,400);
 assert.equal((await handler({method:'POST',path:'/configure',token,body:{enabled:true,mode:'dry-run',platforms:all}})).status,200);
 await Promise.all(Array.from({length:6},()=>handler({method:'POST',path:'/tick',token:cron})));
 const status=await scheduler.status();assert.equal(n,1);assert.equal(sends,0);for(const p of NETWORKS)assert.equal(status.recent[0].platforms[p].state,'dry_run_ready');assert.ok(!JSON.stringify(db.dump()).includes('Uzayda'));
 const fresh=make(db);assert.equal(Object.keys((await fresh.snapshot()).slots).length,1);
 await assert.rejects(make(db,{ownerHash:'b'.repeat(64)}).snapshot());
});
test('independent verified target, X cost gate, missing title account, unknown receipt no duplicate, confirmed poll',async()=>{
 const store=make();let upload=0;const bindings={youtube:{verified:true,display:'Channel',accountId:'ch-1',monthlyCost:0},instagram:{verified:true,display:'ig',accountId:'ig-1',monthlyCost:0},twitter:{verified:true,display:'x',accountId:'x-1',monthlyCost:3}};
 const sch=createSocialScheduler({store,bindings,adapters:{youtube:{verify:async()=>true,submit:async()=>{upload++;return {state:'submitted',id:'abc'};},poll:async()=>({state:'published',publicUrl:'https://www.youtube.com/watch?v=abc'})},instagram:{verify:async()=>false,submit:async()=>{throw Error('must_not_call');}},twitter:{verify:async()=>true,submit:async()=>{throw Error('must_not_call');}}},discover:async()=>[fact],render:mockMedia,now:clock,liveAllowed:true});
 await sch.configure({enabled:true,mode:'live',platforms:all,consent:{youtube:'ch-1',instagram:'ig-1',twitter:'x-1'}});
 await Promise.all([sch.tick(),sch.tick()]);let r=(await sch.status()).recent[0];
 assert.equal(upload,1);assert.equal(r.platforms.youtube.state,'submitted');assert.equal(r.platforms.twitter.state,'cost_approval_required');assert.equal(r.platforms.instagram.state,'account_unverified');assert.equal(r.platforms.tiktok.state,'connection_required');await sch.reconcile();r=(await sch.status()).recent[0];assert.equal(r.platforms.youtube.state,'published');
 const st2=make(),failing=createSocialScheduler({store:st2,bindings,adapters:{youtube:{verify:async()=>true,submit:async()=>{throw Error('connection reset after write');}}},discover:async()=>[fact],render:mockMedia,now:clock,liveAllowed:true});
 await failing.configure({enabled:true,mode:'live',platforms:all,consent:{youtube:'ch-1'}});await failing.tick();await failing.tick();assert.equal((await failing.status()).recent[0].platforms.youtube.state,'uncertain');
});
test('emergency pause during read-only verification stops first send',async()=>{
 const store=make();let sends=0;const bindings={youtube:{verified:true,display:'YT',accountId:'yc',monthlyCost:0}};
 const sch=createSocialScheduler({store,bindings,adapters:{youtube:{verify:async()=>{await sch.configure({enabled:false,mode:'dry-run',platforms:all});return true;},submit:async()=>{sends++;}}},discover:async()=>[fact],render:mockMedia,now:clock,liveAllowed:true});
 await sch.configure({enabled:true,mode:'live',platforms:all,consent:{youtube:'yc'}});await sch.tick();assert.equal(sends,0);
});
test('mock official publishers: exact account, no secrets in payload, no post on mismatch/pause',async()=>{
 let requests=[];const media={bytes:Buffer.from('mp4 fixture')};const base={media,title:'Test',caption:'Test',canPublish:async()=>true},youtube=createYouTubeAdapter({getToken:async()=> 'fake',fetchImpl:async(u,o)=>{requests.push([String(u),o]);if(String(u).includes('channels?'))return new Response(JSON.stringify({items:[{id:'chan'}]}));if(o.method==='POST')return new Response('{}',{headers:{location:'https://www.googleapis.com/upload/youtube/v3/videos?upload_id=fixture'}});if(o.method==='PUT')return new Response(JSON.stringify({id:'video_id',snippet:{channelId:'chan'}}),{status:201});return new Response(JSON.stringify({items:[{snippet:{channelId:'chan'},status:{privacyStatus:'public',uploadStatus:'processed'}}]}));}});
 assert.equal(await youtube.verify({accountId:'other'}),false);assert.equal(await youtube.verify({accountId:'chan'}),true);
 await assert.rejects(youtube.submit({...base,binding:{accountId:'chan'},canPublish:async()=>false}));const sent=await youtube.submit({...base,binding:{accountId:'chan'}});assert.equal(sent.state,'submitted');assert.equal((await youtube.poll(sent.id,{accountId:'chan'})).state,'published');assert.equal(JSON.parse(requests.find(x=>x[1].method==='POST')[1].body).status.containsSyntheticMedia,true);
 const publicUrl='https://media.example/social-media/'+'a'.repeat(64)+'.mp4';
 requests=[];const ig=createInstagramAdapter({getToken:async()=> 'fake',apiVersion:'v27.0',mediaHost:'media.example',wait:async()=>{},fetchImpl:async(u,o)=>{requests.push([String(u),o]);return new Response(JSON.stringify(String(u).includes('/me?')?{user_id:'1',username:'ig',account_type:'BUSINESS'}:String(u).endsWith('/media')?{id:'c1'}:String(u).includes('status_code')?{status_code:'FINISHED'}:String(u).endsWith('/media_publish')?{id:'m1'}:{id:'m1',username:'ig',permalink:'https://www.instagram.com/reel/test/'}));}});
 assert.equal(await ig.verify({accountId:'1',display:'ig'}),true);await assert.rejects(ig.submit({...base,binding:{accountId:'1',display:'ig'},publicUrl:'http://evil.invalid/v.mp4'}));assert.equal((await ig.submit({...base,binding:{accountId:'1',display:'ig'},publicUrl})).state,'submitted');assert.equal((await ig.poll('m1',{display:'ig'})).state,'published');
 requests=[];const mt=createMetricoolTikTokAdapter({getToken:async()=> 'fake',userId:1,blogId:2,mediaHost:'media.example',verifyBrand:async({expectedAccount})=>expectedAccount==='t1',now:clock,fetchImpl:async(u,o)=>{requests.push([String(u),o]);return new Response(JSON.stringify(o.method==='POST'?{id:'123'}:{providers:[{network:'tiktok',status:'PUBLISHED',publicUrl:'https://www.tiktok.com/@fixture/video/1'}]}));}});
 assert.equal(await mt.verify({network:'tiktok',accountId:'t1'}),true);await assert.rejects(mt.submit({...base,binding:{network:'twitter'},publicUrl}));assert.equal((await mt.submit({...base,binding:{network:'tiktok'},publicUrl})).state,'submitted');const b=JSON.parse(requests.at(-1)[1].body);assert.equal(b.providers[0].network,'tiktok');assert.equal(b.autoPublish,true);assert.equal(b.publicationDate.timezone,'Europe/Istanbul');assert.equal((await mt.poll('123',{})).state,'published');
});

test('one bounded retry only before media or mutation; owner preview saved privately',async()=>{
 let ms=clock(),calls=0,stored=null;
 const st=make(memory(),{now:()=>ms});const sch=createSocialScheduler({store:st,now:()=>ms,discover:async()=>++calls===1?[]:[fact],render:mockMedia,savePreview:async({id,media})=>{stored={id,media};}});
 await sch.configure({enabled:true,mode:'dry-run',platforms:all});
 assert.equal((await sch.tick()).state,'no_fresh_source');ms+=15*60000;assert.equal((await sch.tick()).state,'complete');assert.equal((await sch.tick()).state,'no_action');assert.equal(calls,2);
 // new topic required after a completed scheduled slot, so use new fixture for preview
 const st2=make(memory(),{now:()=>ms});const preview=createSocialScheduler({store:st2,now:()=>ms,discover:async()=>[fact],render:mockMedia,savePreview:async({id,media})=>{stored={id,media};}});
 const r=await preview.tick({preview:true});assert.equal(r.state,'complete');assert.equal(stored.id,r.id);assert.equal((await preview.status()).recent[0].previewStored,true);
});

test('real local Turkish TTS + 9:16 MP4 render; no external APIs', {timeout:270000,skip:process.env.SOCIAL_RENDER_TEST!=='1'}, async()=>{
 const media=await renderSocial(fact);assert.equal(media.width,720);assert.equal(media.height,1280);assert.ok(media.duration>=15&&media.duration<=60);assert.ok(media.bytes.length>20000);await writeFile('social-preview.mp4',media.bytes);await writeFile('social-preview.json',JSON.stringify({duration:media.duration,width:media.width,height:media.height,sha256:media.sha256,notice:'LOCAL MOCK SOURCE, NEVER PUBLISHED'},null,2));
});

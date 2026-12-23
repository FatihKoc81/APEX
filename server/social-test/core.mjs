// APEX isolated owner Social Studio; inert on import.
import {createHash,createCipheriv,createDecipheriv,randomBytes,timingSafeEqual} from 'node:crypto';
import {mkdtemp,writeFile,readFile,rm} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
const exec=promisify(execFile);
export const NETWORKS=Object.freeze(['twitter','instagram','tiktok','youtube']);
const DAY=86400000,SIX=21600000,HOUR=3600000,ZONE='Europe/Istanbul';
const hash=s=>createHash('sha256').update(s).digest('hex');
const safe=(v,n)=>typeof v==='string'&&v.length>0&&v.length<=n&&!/[\x00-\x1f\x7f]/.test(v);
const fmt=n=>new Intl.NumberFormat('tr-TR',{maximumFractionDigits:1}).format(n);
const day=t=>new Date(t).toISOString().slice(0,10);
const dateTR=t=>new Intl.DateTimeFormat('tr-TR',{timeZone:ZONE,day:'numeric',month:'long',year:'numeric'}).format(new Date(t));
export function slotAt(t){
 const start=Math.floor((t+3*HOUR)/SIX)*SIX-3*HOUR;
 return {id:new Date(start+3*HOUR).toISOString().slice(0,13),start,late:t-start,next:start+SIX,timeZone:ZONE};
}
export const defaultConfig=()=>({enabled:false,mode:'dry-run',platforms:Object.fromEntries(NETWORKS.map(p=>[p,true])),consent:{},version:1});
export function createSocialStore({db,secretKey,ownerHash,now=Date.now}){
 if(!Buffer.isBuffer(secretKey)||secretKey.length!==32||!/^[a-f0-9]{64}$/.test(ownerHash))throw Error('social_storage_configuration');
 const path='apexSocialTest/state-v1',aad=Buffer.from('apex-social:v1:'+ownerHash);
 const encode=x=>{const iv=randomBytes(12),c=createCipheriv('aes-256-gcm',secretKey,iv);c.setAAD(aad);const enc=Buffer.concat([c.update(JSON.stringify(x)),c.final()]);return {v:1,ownerHash,cipher:Buffer.concat([iv,c.getAuthTag(),enc]).toString('base64url')};};
 const decode=r=>{if(!r)return {config:defaultConfig(),slots:{},history:[]};if(r.v!==1||r.ownerHash!==ownerHash||typeof r.cipher!=='string')throw Error('social_storage_owner_mismatch');const b=Buffer.from(r.cipher,'base64url'),d=createDecipheriv('aes-256-gcm',secretKey,b.subarray(0,12));d.setAAD(aad);d.setAuthTag(b.subarray(12,28));return JSON.parse(Buffer.concat([d.update(b.subarray(28)),d.final()]).toString('utf8'));};
 const change=fn=>db.transaction(async tx=>{const s=decode(await tx.get(path)),result=await fn(s);for(const [k,r] of Object.entries(s.slots))if(r.start<now()-14*DAY)delete s.slots[k];s.history=s.history.filter(x=>x.time>now()-30*DAY).slice(-120);const doc=encode(s);if(Buffer.byteLength(JSON.stringify(doc))>650000)throw Error('social_storage_limit');tx.set(path,doc);return structuredClone(result);});
 return {snapshot:async()=>decode(await db.get(path)),change,settings:async c=>change(s=>{s.config={...c,version:s.config.version+1};return s.config;})};
}
// Official structured figures only. No copied article or model hallucination.
export const SOURCES={
 cad:'https://ssd-api.jpl.nasa.gov/cad.api',cadInfo:'https://cneos.jpl.nasa.gov/ca/',
 exo:'https://exoplanetarchive.ipac.caltech.edu/TAP/sync',exoInfo:'https://exoplanetarchive.ipac.caltech.edu/',
 node:'https://api.github.com/repos/nodejs/node/releases/latest',python:'https://api.github.com/repos/python/cpython/releases/latest'
};
async function json(fetchImpl,u){const url=new URL(u);if(url.protocol!=='https:'||url.username||url.password||url.port||!['ssd-api.jpl.nasa.gov','exoplanetarchive.ipac.caltech.edu','api.github.com'].includes(url.hostname))throw Error('source_blocked');
 const r=await fetchImpl(url,{headers:{Accept:'application/json','User-Agent':'APEX-Social-Test/1'},redirect:'error',signal:AbortSignal.timeout(12000)});
 if(!r.ok||Number(r.headers?.get('content-length')||0)>512000)throw Error('source_unavailable');const body=await r.text();if(Buffer.byteLength(body)>512000)throw Error('source_size');return JSON.parse(body);}
function topic(kind,key,title,lines,source,url,observed,weight){if(!safe(title,92)||!lines.every(x=>safe(x,155)))return null;return {kind,key:hash(kind+':'+key),title,lines,source,url,observed,weight,synthetic:true};}
export async function discoverTopics({fetchImpl=fetch,now=Date.now}){
 const t=now(),year=new Date(t).getUTCFullYear(),out=[];
 const jobs=[
 (async()=>{const u=new URL(SOURCES.cad);u.search=new URLSearchParams({'date-min':day(t),'date-max':day(t+3*DAY),'dist-max':'0.05','limit':'50','sort':'date'});const r=await json(fetchImpl,u);if(!Array.isArray(r.fields)||!Array.isArray(r.data)||!String(r.signature?.source||'').includes('NASA/JPL'))return;
 for(const row of r.data.slice(0,50)){const v=Object.fromEntries(r.fields.map((k,i)=>[k,row[i]])),name=v.des,when=Date.parse(String(v.cd).replace(/-/g,' ')+' UTC'),dist=Number(v.dist),min=Number(v.dist_min);if(!safe(name,35)||!/^[\w ()/.-]+$/.test(name)||!Number.isFinite(when)||when<t-HOUR||when>t+3*DAY||!Number.isFinite(dist)||!Number.isFinite(min)||dist<=0||dist>0.05||min<0.002)continue;
 const km=Math.round(dist*149597870.7/1000)*1000,x=topic('uzay',name+':'+day(when),'Bir asteroit Dünya’ya ne kadar yakın geçecek?',[name+' için NASA/JPL, '+dateTR(when)+' tarihinde yakın geçiş öngörüyor.','Hesaplanan en yakın uzaklık yaklaşık '+fmt(km)+' kilometre.','Yakın geçiş, çarpışma demek değildir. Hesap yeni gözlemlerle güncellenebilir.'],'NASA/JPL CNEOS',SOURCES.cadInfo,t,4-(when-t)/DAY);if(x)out.push(x);}
 })(),
 (async()=>{const u=new URL(SOURCES.exo);u.search=new URLSearchParams({query:"select top 70 pl_name,disc_year,disc_pubdate,pl_orbper from pscomppars where pl_controv_flag=0 and disc_year="+year+" and pl_orbper is not null order by disc_pubdate desc",format:'json'});const r=await json(fetchImpl,u);if(!Array.isArray(r))return;
 for(const v of r.slice(0,70)){if(!safe(v.pl_name,42)||!/^[A-Za-z0-9 .+_-]+$/.test(v.pl_name))continue;const period=Number(v.pl_orbper),published=Date.parse(v.disc_pubdate?.length===7?v.disc_pubdate+'-01':v.disc_pubdate);if(Number(v.disc_year)!==year||!Number.isFinite(period)||period<=0||period>10000||!Number.isFinite(published)||published<t-60*DAY||published>t)continue;
 const x=topic('bilim',v.pl_name,'Başka bir dünyada bir yıl kaç gün?',['NASA ötegezegen arşivinde '+v.pl_name+' adlı gezegen bulunuyor.','Yıldızı çevresindeki dönüş süresi yaklaşık '+fmt(period<1?period*24:period)+' '+(period<1?'saat':'gün')+'.','Bu süre, gezegendeki bir yılın uzunluğudur. Keşif yılı '+year+'.'],'NASA Exoplanet Archive',SOURCES.exoInfo,t,2);if(x)out.push(x);}
 })(),
 ...[['Node.js','node','nodejs/node'],['Python','python','python/cpython']].map(async ([name,key,repo])=>{const v=await json(fetchImpl,SOURCES[key]),date=Date.parse(v.published_at),tag=v.tag_name;if(v.draft!==false||v.prerelease!==false||!safe(tag,35)||!/^v?[0-9][0-9A-Za-z.-]{0,33}$/.test(tag)||!Number.isFinite(date)||date>t||date<t-7*DAY)return;const exact='https://github.com/'+repo+'/releases/tag/'+encodeURIComponent(tag);if(v.html_url!==exact)return;const x=topic('teknoloji',name+tag,name+' için yeni kararlı sürüm',[name+' projesi '+tag+' sürümünü yayımladı.','Resmî yayın tarihi '+dateTR(date)+'.','Güncellemeden önce sürüm notlarını ve uygulama uyumluluğunuzu kontrol edin.'],name+' resmî sürüm kaydı',exact,date,5);if(x)out.push(x);})
 ];
 await Promise.allSettled(jobs);return out;
}
export function selectTopic(topics,history,t=Date.now()){
 const used=new Set(history.filter(h=>h.time>t-30*DAY).map(h=>h.key)),last=history.at(-1)?.kind;
 return topics.filter(x=>x&&!used.has(x.key)&&x.observed<=t&&x.observed>=t-7*DAY).sort((a,b)=>(b.weight+(b.kind!==last?3:0))-(a.weight+(a.kind!==last?3:0))||a.key.localeCompare(b.key))[0]??null;
}
export function editorial(t){
 if(!t||!safe(t.title,92)||!Array.isArray(t.lines)||t.lines.length!==3||t.lines.some(x=>!safe(x,155)))throw Error('invalid_topic');
 const caption=t.title+'\n'+t.lines.join(' ')+'\nKaynak: '+t.source+' — '+t.url+'\nOtomatik hazırlanmış seslendirme ve çizim; gerçek olay görüntüsü değildir.\n#GüncelBilgiler #Bilim #Keşfet';
 return {title:t.title,platforms:{twitter:t.title+' '+t.lines[1]+' Kaynak: '+t.source,instagram:caption+'\n#Reels #Bilgi',tiktok:caption.replace(/\n/g,' ')+' #Keşfet',youtube:caption+'\n#Shorts'}};
}
function wrap(s,n){let out=[],line='';for(const w of s.split(/\s+/)){if(line&&(line+' '+w).length>n){out.push(line);line=w;}else line+=(line?' ':'')+w;}if(line)out.push(line);return out.join('\n');}
export async function renderSocial(topic,{ffmpeg='ffmpeg',ffprobe='ffprobe',voice='espeak-ng',run=exec}={}){
 editorial(topic);const dir=await mkdtemp(join(tmpdir(),'apex-social-')),font='/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf',segments=[];
 try{for(const [i,scene] of [topic.title,...topic.lines].entries()){
 const txt=join(dir,'text'+i+'.txt'),wav=join(dir,'voice'+i+'.wav'),video=join(dir,'scene'+i+'.mp4'),source=join(dir,'source.txt');await writeFile(txt,wrap(scene,i===0?19:25));await writeFile(source,wrap('Kaynak: '+topic.source,30));
 await run(voice,['-v','tr','-s','145','-w',wav,scene],{timeout:15000,maxBuffer:65536});const dur=Number((await run(ffprobe,['-v','error','-show_entries','format=duration','-of','default=nw=1:nk=1',wav],{timeout:10000})).stdout);
 if(!Number.isFinite(dur)||dur>13.2)throw Error('narration_length');const seconds=Math.max(4,dur+0.8),accent=i%2?'0xF8C342':'0x5AE0DD';
 const filter=['drawbox=x=0:y=0:w=iw:h=14:color='+accent+':t=fill','drawbox=x=55:y=202:w=610:h=850:color=0x233D56@0.7:t=fill','drawbox=x=55:y=202:w=9:h=850:color='+accent+':t=fill','drawtext=fontfile='+font+':textfile='+txt+':expansion=none:fontcolor=white:fontsize='+(i===0?56:38)+':line_spacing=12:x=(w-text_w)/2:y=(h-text_h)/2','drawtext=fontfile='+font+':textfile='+source+':expansion=none:fontcolor='+accent+':fontsize=25:line_spacing=6:x=(w-text_w)/2:y=1090','drawbox=x=55:y=1150:w='+Math.floor(610*(i+1)/4)+':h=8:color='+accent+':t=fill'].join(',');
 await run(ffmpeg,['-hide_banner','-loglevel','error','-nostdin','-y','-f','lavfi','-i','color=c=0x112239:s=720x1280:r=30','-i',wav,'-vf',filter,'-af','apad','-t',String(seconds),'-c:v','libx264','-threads','2','-preset','veryfast','-crf','21','-pix_fmt','yuv420p','-c:a','aac','-ar','48000','-ac','1','-b:a','96k',video],{timeout:90000,maxBuffer:65536});segments.push("file '"+video+"'");}
 const list=join(dir,'concat.txt'),final=join(dir,'video.mp4');await writeFile(list,segments.join('\n')+'\n');await run(ffmpeg,['-hide_banner','-loglevel','error','-nostdin','-y','-f','concat','-safe','0','-i',list,'-c','copy','-movflags','+faststart',final],{timeout:30000,maxBuffer:65536});
 const d=JSON.parse((await run(ffprobe,['-v','error','-show_streams','-show_format','-of','json',final],{timeout:10000,maxBuffer:65536})).stdout),v=d.streams.find(s=>s.codec_type==='video'),a=d.streams.find(s=>s.codec_type==='audio'),duration=Number(d.format.duration),bytes=await readFile(final);
 if(v?.codec_name!=='h264'||v?.width!==720||v?.height!==1280||v?.pix_fmt!=='yuv420p'||a?.codec_name!=='aac'||duration<15||duration>60||bytes.length>28*1024*1024)throw Error('render_validation');return {bytes,sha256:hash(bytes),duration,width:720,height:1280,contentType:'video/mp4',synthetic:true};
 }finally{await rm(dir,{recursive:true,force:true});}
}
const code=e=>safe(e?.code,60)?e.code:'worker_error';
export function createSocialScheduler({store,bindings={},adapters={},discover=discoverTopics,render=renderSocial,putPublicMedia,now=Date.now,liveAllowed=false,savePreview}){
 const status=async()=>{const s=await store.snapshot();return {config:s.config,timeZone:ZONE,liveAvailable:liveAllowed,slots:[0,6,12,18],nextSlot:slotAt(now()).next,platforms:Object.fromEntries(NETWORKS.map(p=>[p,{desired:s.config.platforms[p],account:bindings[p]?.display??null,accountId:bindings[p]?.verified?bindings[p].accountId:null,state:p==='twitter'?'cost_approval_required':!bindings[p]?'connection_required':bindings[p].monthlyCost!==0?'cost_approval_required':!adapters[p]?'adapter_unavailable':bindings[p].verified?'connected':'connection_required'}])),recent:Object.values(s.slots).sort((a,b)=>b.start-a.start).slice(0,12)};};
 async function configure(input){if(typeof input?.enabled!=='boolean'||!['dry-run','live'].includes(input.mode)||!input.platforms||NETWORKS.some(p=>typeof input.platforms[p]!=='boolean'))throw Error('invalid_config');
 if(input.mode==='live'&&input.enabled&&!liveAllowed)throw Error('live_not_configured');const consent={};for(const p of NETWORKS){const b=bindings[p];if(input.mode==='live'&&input.enabled&&input.platforms[p]&&b?.verified&&adapters[p]&&b.monthlyCost===0&&input.consent?.[p]===b.accountId)consent[p]={accountId:b.accountId,at:now()};}
 return store.settings({enabled:input.enabled,mode:input.mode,platforms:Object.fromEntries(NETWORKS.map(p=>[p,input.platforms[p]])),consent});}
 async function tick({preview=false}={}){
 const t=now(),slot=slotAt(t),id=preview?'preview-'+slot.id:slot.id,leaseId=randomBytes(16).toString('hex');
 const job=await store.change(s=>{if(!preview&&(!s.config.enabled||slot.late>45*60000))return null;const old=s.slots[id];if(old){if(old.phase==='running'&&old.lease<=t){old.phase='interrupted';for(const p of NETWORKS)if(old.platforms[p]?.state==='sending')old.platforms[p].state='uncertain';return null;}const retrySafe=(old.phase==='no_fresh_source'||(old.phase==='failed'&&!old.topic))&&(old.attempts??1)<2&&old.configVersion===s.config.version;if(!retrySafe)return null;}const r={id,start:slot.start,attempts:(old?.attempts??0)+1,phase:'running',lease:t+15*60000,leaseId,preview,mode:preview?'dry-run':s.config.mode,configVersion:s.config.version,platforms:Object.fromEntries(NETWORKS.map(p=>[p,{state:s.config.platforms[p]?'pending':'disabled'}]))};s.slots[id]=r;return r;});
 if(!job)return {state:'no_action'};
 const update=fn=>store.change(s=>{const r=s.slots[id];if(!r||r.leaseId!==leaseId||r.phase!=='running')return false;fn(r,s);return true;});
 const canPublish=async p=>{const s=await store.snapshot(),r=s.slots[id],b=bindings[p];return !!(r?.leaseId===leaseId&&r.lease>now()&&r.phase==='running'&&s.config.version===job.configVersion&&s.config.enabled&&s.config.mode==='live'&&s.config.platforms[p]&&s.config.consent[p]?.accountId===b?.accountId&&b?.verified&&b.monthlyCost===0&&liveAllowed);};
 try{const s=await store.snapshot(),topic=selectTopic(await discover({now}),s.history,t);if(!topic){await update(r=>{r.phase='no_fresh_source';});return {state:'no_fresh_source'};}const art=editorial(topic),media=await render(topic);if(preview&&savePreview)await savePreview({id,media});
 if(!await update((r,s)=>{r.topic=topic;r.render={sha256:media.sha256,duration:media.duration,width:media.width,height:media.height};r.previewStored=preview&&!!savePreview;if(!preview)s.history.push({key:topic.key,kind:topic.kind,time:t});}))return {state:'interrupted'};
 let publicUrl=null;for(const p of NETWORKS){if(job.platforms[p].state==='disabled')continue;
 if(job.mode==='dry-run'){await update(r=>{r.platforms[p]={state:'dry_run_ready',caption:art.platforms[p]};});continue;}
 const b=bindings[p],adapter=adapters[p];if(p==='twitter'||(b?.monthlyCost!==undefined&&b.monthlyCost!==0)){await update(r=>{r.platforms[p]={state:'cost_approval_required'};});continue;}
 if(!b?.verified||!adapter){await update(r=>{r.platforms[p]={state:'connection_required'};});continue;}
 if(!await canPublish(p)){await update(r=>{r.platforms[p]={state:'paused_or_consent_required'};});continue;}
 let match=false;try{match=await adapter.verify(b);}catch{}
 if(!match){await update(r=>{r.platforms[p]={state:'account_unverified'};});continue;}
 if(adapter.needsPublicMedia&&!publicUrl){if(!putPublicMedia){await update(r=>{r.platforms[p]={state:'public_media_required'};});continue;}try{publicUrl=await putPublicMedia({media,slotId:id});}catch{await update(r=>{r.platforms[p]={state:'media_storage_failed'};});continue;}}
 if(!await canPublish(p)){await update(r=>{r.platforms[p]={state:'paused_or_consent_required'};});continue;}
 if(!await update(r=>{r.platforms[p]={state:'sending',account:b.display,started:now()};}))continue;
 try{const result=await adapter.submit({binding:b,media,publicUrl,title:art.title,caption:art.platforms[p],canPublish:()=>canPublish(p),slotId:id});if(!result||!safe(result.id,120)||!['submitted','published'].includes(result.state))throw Error('unknown_receipt');await update(r=>{r.platforms[p]={state:result.state,id:result.id,account:b.display,publicUrl:result.state==='published'?result.publicUrl??null:null};});}
 catch(e){await update(r=>{r.platforms[p]={state:e?.definite===true?'failed':'uncertain',code:code(e),account:b.display};});}}
 await update(r=>{r.phase=job.mode==='dry-run'?'dry_run_complete':'dispatch_complete';r.lease=0;});return {state:'complete',id,...(preview?{previewMedia:media}:{})};
 }catch(e){await update(r=>{r.phase='failed';r.error=code(e);r.lease=0;for(const p of NETWORKS)if(r.platforms[p].state==='sending')r.platforms[p].state='uncertain';});return {state:'failed',id};}}
 async function reconcile(){const s=await store.snapshot();for(const r of Object.values(s.slots).slice(-12))for(const p of NETWORKS){const q=r.platforms[p];if(q?.state!=='submitted'||!adapters[p]?.poll||!bindings[p]?.verified)continue;try{const a=await adapters[p].poll(q.id,bindings[p]);if(a?.state==='published'||a?.state==='failed')await store.change(x=>{const old=x.slots[r.id]?.platforms[p];if(old?.id===q.id&&old.state==='submitted')Object.assign(old,a);return true;});}catch{}}}
 return {status,configure,tick,reconcile};
}
export function createSocialHandler({scheduler,authorizeOwner,tickSecret}){if(typeof authorizeOwner!=='function')throw Error('owner_authorizer_required');
 const secret=typeof tickSecret==='string'&&/^[A-Za-z0-9_-]{43,120}$/.test(tickSecret)?Buffer.from(tickSecret):null;
 const tickAuth=t=>{const v=Buffer.from(t||'');return !!secret&&v.length===secret.length&&timingSafeEqual(v,secret);};
 return async({method,path,token,body={}})=>{if(method==='POST'&&path==='/tick'){if(!tickAuth(token))return {status:401,body:{error:'not_authorized'}};await scheduler.reconcile();const r=await scheduler.tick();return {status:200,body:{state:r.state}};}
 if(!/^apxownertest1\.[A-Za-z0-9_-]{43}$/.test(token||'')||!await authorizeOwner(token))return {status:401,body:{error:'not_authorized'}};
 try{if(method==='GET'&&path==='/status')return {status:200,body:await scheduler.status()};if(method==='POST'&&path==='/configure')return {status:200,body:await scheduler.configure(body)};if(method==='POST'&&path==='/preview'){const p=await scheduler.tick({preview:true});return {status:200,body:{state:p.state,id:p.id??null}};}
 return {status:404,body:{error:'unavailable'}};}catch(e){return {status:400,body:{error:code(e)}};}};
}

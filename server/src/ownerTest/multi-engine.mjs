// Owner-scoped durable orchestration extension. Existing hierarchy/worker/provider/Git adapters remain intact.
import {randomBytes,createHash,createCipheriv,createDecipheriv,hkdfSync,createHmac} from 'node:crypto';
import {turkishDialogue} from './chat-dialogue.mjs';
const uid=()=>randomBytes(24).toString('base64url'), sha=v=>createHash('sha256').update(v).digest('hex');
const MAX_TASKS=12, MAX_STEPS=8, MAX_ATTEMPTS=6, LEASE_MS=180000, MAX_PROMPT=4000, MAX_RESULT=2400, MAX_FINAL=6000, MAX_ROUNDS=3;
const PROVIDERS=['kimi','openai','amazon_ergo','deepseek_v41','muse_ember','openrouter_free','codex'];
const LANES={repair:['deepseek_v41'],repair_test:['amazon_ergo'],image:['nano_banana'],model3d:['tripo'],manager:['kimi','openai'],writer:['amazon_ergo','deepseek_v41','openai','kimi','claude_opus'],test:['deepseek_v41','muse_ember','openai'],test_writer:['deepseek_v41','amazon_ergo','openai'],research:['muse_ember','deepseek_v41','openai'],review:['muse_ember','openai','deepseek_v41'],security:['openai','muse_ember','deepseek_v41'],analysis:['openai','muse_ember','deepseek_v41'],final:['kimi','openai']};
const isWriter=r=>r==='writer'||r==='test_writer'||r==='repair';
const SPECIALIST='kimi-specialists-v2';
const specialistRoles={repair:'deepseek_v41',repair_test:'amazon_ergo',image:'nano_banana',model3d:'tripo',manager:'kimi',final:'kimi',writer:'amazon_ergo',test_writer:'deepseek_v41',test:'deepseek_v41',research:'muse_ember',review:'muse_ember',analysis:'muse_ember',security:'openai'};
const creativeIntent=(p,r)=>/(?:oluştur|üret|çiz|tasarla|generate|yap|hazırla)/iu.test(p)&&(r==='image'?/(?:görsel|resim|logo|afiş|illüstrasyon|image)/iu.test(p):r==='model3d'?/(?:glb|3[ -]?[db]|üç boyut|3 boyut)/iu.test(p):false);
const referenceCreative=p=>creativeIntent(p,'image')&&creativeIntent(p,'model3d')&&/(?:referans (?:görsel|resim|image)(?:i|ini)?[^.!?]{0,40}(?:oluştur|üret|çiz|tasarla|generate)|(?:oluştur|üret|çiz|tasarla|generate)[^.!?]{0,40}referans (?:görsel|resim|image))/iu.test(p);
// Steps the rest of an order can go on without: what is missing is told in the result instead of stopping everything.
const CREATIVE_ROLES=new Set(['image','model3d']),CAN_MISS=new Set(['image','model3d','research','analysis','security','test']);
const GAP={provider_not_configured:'bağlı değil',no_provider:'bu işi yapacak model bağlı değil ya da aylık sınır 0',provider_balance:'kredisi yetmedi',provider_auth:'anahtarı geçmedi',provider_rate_limit:'çok yoğundu',budget:'aylık harcama sınırına takıldı',creative_timeout:'on beş dakikada bitmedi',creative_refused:'isteği geri çevirdi, ücret alınmadı',creative_file_unusable:'gelen dosya bozuktu',creative_uncertain:'cevabı yarıda kaldı, ikinci kez ücret çıkmasın diye yeniden istenmedi'};
const WHAT={image:'Görsel',model3d:'3D model',research:'Araştırma',analysis:'İnceleme',security:'Güvenlik bakışı',test:'Deneme adımı'};
const gapText=(role,code)=>(WHAT[role]??'Bu adım')+' yapılamadı: '+(GAP[code]??'model cevap vermedi')+'.';
const MODES=['single','pipeline','parallel','write_review','competition'];
const FINAL=new Set(['completed','failed','cancelled']);
const str=(x,n)=>typeof x==='string'?x.trim().slice(0,n):'';
const units=x=>Math.round(Number(x)*1000000);
const boundedMoney=x=>Number.isFinite(Number(x))&&Number(x)>=0&&Number(x)<=100;
const jsonSafe=x=>JSON.parse(JSON.stringify(x));
const normalize=v=>v.toLocaleLowerCase('tr').normalize('NFKC');
const repoRe=/^FatihKoc81\/[A-Za-z0-9._-]{1,90}$/i;
const secretRe=/(^|\/)(\.git|\.env(?:\.[^/]*)?|[^/]*\.(?:keystore|jks|pem|key|p12)|id_rsa[^/]*|credentials[^/]*\.json|local\.properties)(\/|$)/i;
const restrictedPath=p=>typeof p!=='string'||p.length>200||p.startsWith('/')||p.includes('\\')||p.split('/').some(x=>!x||x==='..'||x==='.')||secretRe.test(p)||/^\.github\/workflows\//i.test(p);
const unsafe=/(?:\b(?:sil|silin|silmek|silsin|silinmesini|delete|drop|rm -rf|satın al|ödeme yap|para gönder|kredi yükle|abonelik|yayınla|paylaş|mesaj gönder|e-?posta gönder|whatsapp gönder|postala|tweet at|deploy|production|play store|google play|yayına al)\b)/iu;
const project=/(?:\b(?:apex|arena|reset[ -]?night|f[ -]?speed|f[ -]?tv|f[ -]?trade|nova|derbi|katip|github|depo|repo|android|apk|backend|sunucu|uygulama|kod|arayüz|buton|test|hata|dosya)\b)/iu;
// JavaScript \b is ASCII-only; Turkish suffixes can otherwise match fragments of a word.
const command=/(?<![\p{L}\p{N}_])(?:yap|yaz|düzelt|geliştir|uygula|kur|ekle|çıkar|kaldır|değiştir|güncelle|bitir|başla|tasarla|çiz|üret|incele|araştır|bul|test et|kontrol et|hazırla|derle|oluştur|çalıştır|birleştir|sil|paylaş|gönder|yayınla|yükle|indir|aç|göster)(?![\p{L}\p{N}_])/iu;
const politeCommand=/(?<![\p{L}\p{N}_])(?:yapar|yapabilir|yazar|yazabilir|düzeltir|düzeltebilir|geliştirir|geliştirebilir|uygular|uygulayabilir|kurar|kurabilir|ekler|ekleyebilir|çıkarır|çıkarabilir|kaldırır|kaldırabilir|değiştirir|değiştirebilir|günceller|güncelleyebilir|bitirir|bitirebilir|tasarlar|tasarlayabilir|çizer|çizebilir|üretir|üretebilir|inceler|inceleyebilir|araştırır|araştırabilir|bulur|bulabilir|test eder|test edebilir|kontrol eder|kontrol edebilir|hazırlar|hazırlayabilir|derler|derleyebilir|oluşturur|oluşturabilir|çalıştırır|çalıştırabilir|birleştirir|birleştirebilir|siler|silebilir|paylaşır|paylaşabilir|gönderir|gönderebilir|yayınlar|yayınlayabilir|yükler|yükleyebilir|indirir|indirebilir|açar|açabilir|gösterir|gösterebilir)\s+m[ıiuü]s[ıiuü]n(?:[ıiuü]z)?(?![\p{L}\p{N}_])/iu;
const greetingPrefix=/^(?:n['’]?aber|ne\s+haber|ne\s+var\s+ne\s+yok|n['’]?ap[ıi]yorsun|ne\s+yap[ıi]yorsun|nas[ıi]ls[ıi]n(?:[ıi]z)?|nas[ıi]l\s+gidiyor|selam(?:lar)?|merhaba(?:lar)?|günayd[ıi]n|iyi\s+(?:geceler|akşamlar|günler|sabahlar)|hoş\s+geldin|teşekkür(?:ler|\s+ederim)?|sağ\s*ol(?:un)?|saol|hey|alo|görüşürüz|hoş[çc]a\s+kal)(?![\p{L}\p{N}_])/iu;
const casual=/^(?:iyiyim|çok iyiyim|iyi(?:dir)?|fena değil|idare eder|kötüyüm|yorgunum|mutluyum|üzgünüm|açım|susadım|harika|süper|mükemmel|güzel|aynen|evet|hayır|rica ederim|bir şey değil|olur öyle|çok şükür|neyse|görüşürüz|sonra görüşürüz)(?:[\s.!?,;:…\p{Extended_Pictographic}])*$/iu;
const followup=/^(?:yap|devam et|başla|tamam|olur|uygula|düzelt|bitir)[.! ]*$/u;
// "çıkar" is also "comes out", "yaz" summer, "kur" exchange rate, "aç" hungry: inside a question they are not orders.
const question=/(?<![\p{L}\p{N}_])(?:hangi(?:si|leri)?|ne|neyi|neye|neler|neden|niye|niçin|nasıl|kaç|kim(?:in|e|i)?|nere(?:de|den|ye|si)|m[ıiuü])(?![\p{L}\p{N}_])/u;
const ambiguousVerb=/(?<![\p{L}\p{N}_])(?:çıkar|(?:yaz|kur|aç)(?=\s+\p{L}))(?![\p{L}\p{N}_])/gu;
// Preserve an explicitly named Antigravity action even before its connection is configured.
const antigravityName=/(?<![\p{L}\p{N}_])(?:ant[iı]grav[iı]ty|agy)(?![\p{L}\p{N}_])/iu;
const delegatedAction=/(?<![\p{L}\p{N}_])(?:yaptır|yapsın|yazdır|yazsın|oluşturt|oluştursun|geliştirsin|hazırlasın|düzeltmesini|inceletsin|incelet|incelesin|araştırsın|araştırtsın|analiz etsin|görevlendir|görev ver|çalıştırsın|kurmasını|yapmasını)(?![\p{L}\p{N}_])/iu;
const antigravityRead=/(?<![\p{L}\p{N}_])(?:incele|incelet|incelesin|araştır|araştırsın|araştırtsın|analiz et|analiz etsin|açıkla|açıklasın)(?![\p{L}\p{N}_])/iu;
const antigravityWrite=/(?<![\p{L}\p{N}_])(?:yap|yaptır|yapsın|yapmasını|yaz|yazdır|yazsın|oluştur|oluşturt|oluştursun|geliştir|geliştirsin|hazırla|hazırlasın|düzelt|düzeltsin|düzeltmesini|uygula|kur|kurmasını|ekle|çıkar|kaldır|değiştir|güncelle|tasarla|çalıştır|çalıştırsın|derle|indir|yükle)(?![\p{L}\p{N}_])/iu;
export function explicitAntigravity(text,selected){
 const t=normalize(str(text,MAX_PROMPT)).replace(/[’‘`´]/g,"'");
 return selected==='antigravity'||antigravityName.test(t)&&(command.test(t)||politeCommand.test(t)||delegatedAction.test(t));
}
export function classifyMessage(text,history=[],legacy){
 const t=normalize(str(text,MAX_PROMPT)).replace(/[’‘`´]/g,"'").replace(/\s+/g,' ');
 if(!t)return {kind:'clarify',text:'Ne yapmamı istiyorsun?'};
 const actionable=command.test(t)||politeCommand.test(t);
 if(explicitAntigravity(t))return {kind:'command',prompt:text};
 // A short, literal reply request is a chat, not a background task (e.g. Sadece HAZIR yaz).
 if(t.length<=120&&/^(?:sadece|yalnızca|yalnız) .+ (?:yaz|söyle|de|yanıtla|cevapla)[.!?]*$/u.test(t)&&!project.test(t)&&!unsafe.test(t))return {kind:'chat'};
 if(!actionable&&!unsafe.test(t)&&turkishDialogue(text,history)!==null)return {kind:'chat'};
 // Short followups refer only to the latest user turn, not an unrelated older command.
 if(followup.test(t)){
   const prior=[...history].reverse().find(x=>x.role==='user');
   if(prior&&project.test(normalize(prior.content))&&(command.test(normalize(prior.content))||politeCommand.test(normalize(prior.content))))return {kind:'command',prompt:prior.content+'\\n'+text};
   if(/^(?:tamam|olur)[.! ]*$/u.test(t)&&prior)return {kind:'chat'};
   return {kind:'clarify',text:'Hangi işi yapmamı istiyorsun?'};
 }
 // Greeting can mention a project, but cannot hide an action or dangerous request.
 if(greetingPrefix.test(t)&&!actionable&&!unsafe.test(t))return {kind:'chat'};
 if(casual.test(t)&&!actionable&&!unsafe.test(t))return {kind:'chat'};
 // Questions about concepts/status are conversations, not tools, unless explicitly requesting work.
 if(/^(?:nedir|ne demek|nasıl çalışır|ne zaman|ne durumda|kaç|kim|neden|niçin|hangi|nerede|nasıl|sence|acaba)(?![\p{L}\p{N}_])/u.test(t)&&!/(?:benim için|şu işi|bunu yap|kontrol et|düzelt|ekle)/u.test(t)&&!politeCommand.test(t))return {kind:'chat'};
 if(question.test(t)&&command.test(t)&&!command.test(t.replace(ambiguousVerb,' '))&&!project.test(t)&&!unsafe.test(t)&&!politeCommand.test(t))return {kind:'chat'};
 if(unsafe.test(t)||politeCommand.test(t)||command.test(t)&&(project.test(t)||!t.endsWith('?'))||legacy?.(text)===true&&!t.endsWith('?'))return {kind:'command',prompt:text};
 if(t.endsWith('?')||/(?<![\p{L}\p{N}_])(?:mı|mi|mu|mü|misin|mısın|musun|müsün)(?![\p{L}\p{N}_])/u.test(t))return {kind:'chat'};
 if(t.length>12&&!actionable)return {kind:'chat'};
 return {kind:'clarify',text:'Bir işlem yapmamı mı, yoksa yanıt vermemi mi istiyorsun?'};
}
export function explicitModel(text,selected,providers=PROVIDERS){
 if(providers.includes(selected)&&selected!=='auto')return selected;
 const t=normalize(text);
 const names=[['antigravity',/\b(?:antigravity|agy)\b/u],['codex',/\bcodex\b/u],['amazon_ergo',/\b(?:amazon|ergo)\b/u],['deepseek_v41',/\bdeepseek\b/u],['muse_ember',/\b(?:muse|ember)\b/u],['claude_opus',/\b(?:opus|claude)\b/u],['openai',/\b(?:openai|chatgpt|gpt)\b/u],['kimi',/\bkimi\b/u]];
 return names.find(([id,r])=>providers.includes(id)&&r.test(t)&&/(?:ile|kullan|yapsın|yazsın|versin|görevlendir|seç)\b/u.test(t))?.[0];
}
function baseState(){return {settings:{taskBudgetUsd:0,dailyBudgetUsd:0,maxTasks:2,maxAgents:3},tasks:[],requests:{},daily:{},chats:{}};}
export function createEncryptedMultiStore({db,key,ownerSub}){
 const path='apexOwnerTestTasks/'+sha('apex-owner-multi-v1:'+ownerSub),secret=Buffer.from(hkdfSync('sha256',key,Buffer.from('apex-owner-task'),Buffer.from(ownerSub),32)),owner=sha(ownerSub);
 // Backwards compatible aggregate AAD, distinct authenticated path for every archive/request/revocation.
 const indexed=(kind,id)=>'apexOwnerTestTasks/'+sha('apex-owner-multi-v1:'+ownerSub+':'+kind+':'+id);
 const encrypt=(s,p=path,expires)=>{const iv=randomBytes(12),c=createCipheriv('aes-256-gcm',secret,iv);c.setAAD(Buffer.from(p));const bytes=Buffer.concat([c.update(JSON.stringify(s),'utf8'),c.final()]);const row={owner,payload:Buffer.concat([iv,c.getAuthTag(),bytes]).toString('base64url'),...(Number.isFinite(expires)?{expires}:{})};if(Buffer.byteLength(JSON.stringify(row))>700000)throw Error('owner_multi_document_limit');return row;};
 const decrypt=(row,p=path)=>{if(!row)return p===path?baseState():null;if(row.owner!==owner)throw Error('owner_multi_storage_mismatch');const b=Buffer.from(row.payload,'base64url'),d=createDecipheriv('aes-256-gcm',secret,b.subarray(0,12));d.setAAD(Buffer.from(p));d.setAuthTag(b.subarray(12,28));return JSON.parse(Buffer.concat([d.update(b.subarray(28)),d.final()]).toString());};
 const validId=id=>typeof id==='string'&&/^multi_[A-Za-z0-9_-]{32}$/.test(id);
 const validReq=id=>typeof id==='string'&&/^[A-Za-z0-9_-]{8,90}$/.test(id);
 const ap=id=>{if(!validId(id))throw Error('owner_multi_invalid_archive_id');return indexed('archive',id);};
 const rp=id=>{if(!validReq(id))throw Error('owner_multi_invalid_request_id');return indexed('request',id);};
 const vp=h=>{if(typeof h!=='string'||!h||h.length>128)throw Error('owner_multi_invalid_session_hash');return indexed('revoked',h);};
 const getArchive=async id=>validId(id)?decrypt(await db.get(ap(id)),ap(id)):null;
 const read=async()=>decrypt(await db.get(path));
 const chunkBytes=320*1024, artifactMax=32*1024*1024;
 const artifactPath=(id,index)=>indexed('creative-artifact',id+':'+index);
 const validArtifact=id=>typeof id==='string'&&/^[a-f0-9]{64}$/.test(id);
 const creativeArtifacts={
  async put(operation,bytes,mime,name){if(!Buffer.isBuffer(bytes)||bytes.length<1||bytes.length>artifactMax||!['image/png','image/jpeg','model/gltf-binary'].includes(mime)||!['nano-banana.png','nano-banana.jpg','tripo.glb'].includes(name))throw Error('creative_artifact_invalid');const id=sha(operation),digest=sha(bytes),count=Math.ceil(bytes.length/chunkBytes),receipt={id,sha256:digest,size:bytes.length,mime,name,chunks:count,verified:true,downloadPath:'/owner-test/creative-artifacts/'+id};const existing=decrypt(await db.get(artifactPath(id,'meta')),artifactPath(id,'meta'));if(existing){if(JSON.stringify(existing)!==JSON.stringify(receipt))throw Error('creative_artifact_conflict');return existing;}
   for(let i=0;i<count;i++){const p=artifactPath(id,i),data=bytes.subarray(i*chunkBytes,(i+1)*chunkBytes).toString('base64');await db.transaction(async tx=>{const old=decrypt(await tx.get(p),p);if(old&&old.data!==data)throw Error('creative_artifact_conflict');if(!old)tx.set(p,encrypt({data},p));});}
   const p=artifactPath(id,'meta');await db.transaction(async tx=>{const old=decrypt(await tx.get(p),p);if(old&&JSON.stringify(old)!==JSON.stringify(receipt))throw Error('creative_artifact_conflict');if(!old)tx.set(p,encrypt(receipt,p));});return receipt;
  },
  async get(id,index){if(!validArtifact(id)||!Number.isSafeInteger(index)||index<0)return null;const p=artifactPath(id,'meta'),meta=decrypt(await db.get(p),p);if(!meta||index>=meta.chunks)return null;const f=artifactPath(id,index),row=decrypt(await db.get(f),f);if(!row?.data)return null;return {...meta,index,data:row.data};}
 };
 return {read,getArchive,creativeArtifacts,async getTask(id){if(!validId(id))return null;const s=await read(),active=s.tasks.find(t=>t.id===id);if(active)return active;const row=await getArchive(id);if(row?.active)return (await read()).tasks.find(t=>t.id===id)??null;return row?.task??null;},
 async archivePage(cursor){if(!validId(cursor))return {tasks:[],nextCursor:null};const out=[],seen=new Set();let cur=cursor;for(let i=0;i<16&&cur&&out.length<8;i++){if(seen.has(cur))throw Error('owner_multi_archive_cycle');seen.add(cur);const row=await getArchive(cur);if(!row||row.id!==cur)throw Error('owner_multi_archive_missing');if(!row.active)out.push(row.task);cur=row.prev??null;}return {tasks:out,nextCursor:cur};},
 async revoked(sessionHash,now){const p=vp(sessionHash),r=decrypt(await db.get(p),p);return Number(r?.expires)>now;},
 tx:fn=>db.transaction(async tx=>{const s=decrypt(await tx.get(path)),before=JSON.stringify(s),staged=new Map();
  const get=async p=>staged.has(p)?staged.get(p).data:decrypt(await tx.get(p),p);
  const put=(p,data,expires)=>staged.set(p,{data,expires});
  const io={getArchive:id=>get(ap(id)),putArchive:(id,row)=>put(ap(id),row),getRequest:id=>get(rp(id)),putRequest:(id,row)=>put(rp(id),row),revoke:(h,expires)=>put(vp(h),{expires},expires)};
  const result=await fn(s,io);
  // Firestore requires every read before writes; buffer all writes until callback completes.
  if(JSON.stringify(s)!==before)staged.set(path,{data:s});for(const [p,v] of staged)tx.set(p,encrypt(v.data,p,v.expires));
  return jsonSafe(result===undefined?null:result);
 })};
}
const errorCode=e=>/^[a-z0-9_:-]{1,80}$/.test(String(e?.code))?e.code:'provider_or_tool_failed';
const day=t=>new Date(t+3*3600000).toISOString().slice(0,10);
const month=t=>day(t).slice(0,7);
function budgetDay(s,now){
 const k=day(now),m=month(now);
 // Legacy state retained only three daily totals. Do not pretend its first month's older usage is known.
 if(!s.monthlyBudgetLedger){s.monthlyBudgetLedger={incompleteMonth:Object.keys(s.daily??{}).length?m:null};}
 s.daily[k]??={spent:0,reserved:0};
 for(const d of Object.keys(s.daily).sort().slice(0,-67))if(!s.daily[d].reserved)delete s.daily[d];
 return s.daily[k];
}
function budgetMonth(s,now){budgetDay(s,now);const m=month(now),rows=Object.entries(s.daily).filter(([d])=>d.startsWith(m+'-')).map(([,r])=>r);return {known:s.monthlyBudgetLedger.incompleteMonth!==m,spent:rows.reduce((n,r)=>n+r.spent,0),reserved:rows.reduce((n,r)=>n+r.reserved,0)};}
function withinMonthly(s,now,cost,cap){if(cost===0)return true;const m=budgetMonth(s,now);return m.known&&m.spent+m.reserved+cost<=cap;}

// A picture or a 3D model costs extra, so the team makes one only when the owner's own words ask for it, and one of each.
const onlyAsked=(raw,prompt)=>{if(!Array.isArray(raw?.steps))return raw;const seen=new Set(),out=new Set(),steps=raw.steps.filter(x=>{if(!CREATIVE_ROLES.has(x?.role))return true;if(!creativeIntent(prompt,x.role)||seen.has(x.role)){out.add(x.id);return false;}seen.add(x.role);return true;}).map(x=>({...x,...(CREATIVE_ROLES.has(x.role)?{files:[]}:{}),...(Array.isArray(x.dependsOn)?{dependsOn:x.dependsOn.filter(id=>!out.has(id))}:{})}));return {...raw,steps:steps.map(x=>Array.isArray(x.dependsOn)?{...x,dependsOn:x.dependsOn.filter(id=>!out.has(id))}:x)};};
function planFor(raw,prompt,override,repo,providers=PROVIDERS,strict=false,inventory=[],specialist=false){
 if(!strict&&!specialist)raw=onlyAsked(raw,prompt);
 if(raw?.mode&&!MODES.includes(raw.mode))throw Error('invalid_plan');
 const mode=raw?.mode??'pipeline';
 if(strict&&(!['pipeline','write_review'].includes(mode)||override)||specialist&&override)throw Error('strict_plan_invalid');
 if(!Array.isArray(raw?.steps)||!raw.steps.length||raw.steps.length>MAX_STEPS)throw Error('invalid_plan');
 const ids=new Set(),writers=new Map();
 const steps=raw.steps.map((x,i)=>{
   const id=str(x.id,32);if(!/^[a-z0-9_-]{1,32}$/i.test(id)||ids.has(id)||!Object.hasOwn(LANES,x.role)||!['writer','repair','repair_test','test_writer','test','research','review','security','analysis','image','model3d'].includes(x.role)||!str(x.prompt,1600))throw Error('invalid_plan');ids.add(id);
   const files=Array.isArray(x.files)?[...new Set(x.files)]:[];if(files.length>8||files.some(restrictedPath))throw Error('invalid_plan_files');
   if(strict&&(repo?!['writer','test_writer','review'].includes(x.role):!['analysis','research'].includes(x.role)||files.length))throw Error('strict_plan_role_invalid');
   if(specialist&&(['image','model3d'].includes(x.role)&&!creativeIntent(prompt,x.role)))throw Error('creative_scope_not_requested');
   if(specialist&&(!specialistRoles[x.role]||!repo&&(isWriter(x.role)||files.length)||!isWriter(x.role)&&files.length))throw Error('specialist_plan_role_invalid');
   if(isWriter(x.role)){if(x.role==='repair'&&(!specialist||files.length!==1||!/(?:küçük|ufak|basit|small|minor)/iu.test(prompt)))throw Error('repair_scope_not_requested');if((strict||specialist)&&files.some(p=>!inventory.includes(p)))throw Error('strict_plan_inventory_mismatch');if(specialist&&x.role==='test_writer'&&files.some(p=>!/(?:^|[\/._-])(?:tests?|spec|__tests__|androidTest)(?:[\/._-]|$)/i.test(p)))throw Error('specialist_test_file_scope');if(!repo||!files.length)throw Error('writer_requires_explicit_repo_and_file_scope');for(const p of files){if(writers.has(p)&&mode!=='competition')throw Error('overlapping_file_scope');writers.set(p,id);}}
   const dependsOn=Array.isArray(x.dependsOn)?[...new Set(x.dependsOn)]:[];
   if(dependsOn.some(v=>typeof v!=='string'||v===id))throw Error('invalid_dependency');
   return {id,role:x.role,prompt:str(x.prompt,1600),dependsOn,files,preferred:!strict&&!specialist&&providers.includes(x.provider)&&x.provider!=='codex'?x.provider:undefined,override:x.role==='review'||x.role==='security'||override==='codex'?undefined:override,status:'queued',attempts:0};
 });
 if(specialist&&referenceCreative(prompt)){const image=steps.find(x=>x.role==='image'),model=steps.find(x=>x.role==='model3d');if(!image||!model||!model.dependsOn.includes(image.id))throw Error('creative_reference_plan_invalid');}
 if(specialist){for(const role of ['image','model3d']){const wanted=creativeIntent(prompt,role),count=steps.filter(x=>x.role===role).length;if(count>1||wanted&&!count&&!repo)throw Error('creative_plan_invalid');}}
 for(const x of steps)if(x.dependsOn.some(id=>!ids.has(id)))throw Error('invalid_dependency');
 const walk=(id,seen)=>{if(seen.has(id))throw Error('cyclic_dependency');const next=new Set([...seen,id]);for(const dep of steps.find(x=>x.id===id).dependsOn)walk(dep,next);};steps.forEach(x=>walk(x.id,new Set()));
 // Writer never verifies their own output. Server owns final gates independently of the model plan.
 if(steps.some(x=>isWriter(x.role))&&mode==='single')throw Error('code_requires_review');
 for(const w of steps.filter(x=>isWriter(x.role)))if((!specialist||w.role==='test_writer')&&!steps.some(x=>x.role==='review'&&x.dependsOn.includes(w.id)))steps.push({id:'review_'+w.id,role:'review',prompt:'Bağımsız kod incelemesi. Gerçek değişikliği ve test gereğini değerlendir.',dependsOn:[w.id],files:[],status:'queued',attempts:0});
 if(override==='codex'){if(steps.some(x=>x.id==='negan_codex'))throw Error('invalid_plan');steps.push({id:'negan_codex',role:'analysis',prompt:'Independent read-only Codex analysis of the user prompt; no file or external action.',dependsOn:[],files:[],preferred:'codex',status:'queued',attempts:0});}
 if(specialist){
  for(const w of steps.filter(x=>isWriter(x.role))){const testRole=w.role==='repair'?'repair_test':'test';let t=steps.find(x=>x.role===testRole&&x.dependsOn.includes(w.id));if(!t){t={id:'test_'+w.id,role:testRole,prompt:'Gerçek değişiklikleri incele, test senaryolarını doğrula; CI çalıştırılmadıysa koştu deme.',dependsOn:[w.id],files:[],status:'queued',attempts:0};if(steps.some(x=>x.id===t.id))throw Error('specialist_step_collision');steps.push(t);}for(const v of steps.filter(x=>x.role==='review'&&x.dependsOn.includes(w.id)))if(!v.dependsOn.includes(t.id))v.dependsOn.push(t.id);}
  if(new Set(steps.map(x=>x.id)).size!==steps.length||steps.length>MAX_STEPS+4)throw Error('specialist_step_limit');steps.forEach(x=>walk(x.id,new Set()));
 }else if(steps.length>MAX_STEPS+3)throw Error('too_many_review_steps');
 return {mode,steps};
}
const roundsOf=t=>t.rounds??0;
const isAntigravityTask=t=>t?.antigravityOnly===true||t?.override==='antigravity'||explicitAntigravity(t?.prompt??'');
const antigravityError650=t=>!isAntigravityTask(t)||t.status==='completed'?t.error:!t.antigravityOnly?'Eski Antigravity görevinin kapsamı doğrulanamadı. Başka model kullanılmayacak; yeni salt okunur Antigravity isteği oluştur.':t.error&&/^(provider_|Kullanılabilir uygun sağlayıcı|Model sağlayıcısı)/i.test(t.error)?'Antigravity bağlantısı hazır değil veya uzak sonuç doğrulanmadı. Başka modele geçilmedi; bağlantıyı doğrulayıp aynı görevi denetle.':t.error;
function view(t){
 const steps=[t.planning,...(t.steps??[]),t.finalizing].filter(Boolean),done=steps.filter(x=>x.status==='completed').length;
 return {id:t.id,prompt:t.prompt,manager:t.manager??null,status:t.status,priority:t.priority,progress:t.status==='completed'?100:Math.min(99,Math.floor(100*done/Math.max(steps.length,1))),pipelineProfile:t.pipelineProfile??null,spentUsd:t.spent/1000000,reservedUsd:t.reserved/1000000,budgetUsd:t.budget/1000000,estimatedSpend:t.estimated===true,steps:steps.map(({id,role,provider,status,attempts,text,branch,error,dependsOn,model,usage,spentMicros,usageLedger,gap,waitSince,retryAt})=>({id,role,provider,status,attempts,text,branch,error,dependsOn,model,usage,spentUsd:(spentMicros??0)/1e6,usageLedger,...(gap?{gap}:{}),/* ordered elsewhere (Tripo, CI) and looked at again soon: work goes on although this step is queued here */...(status==='queued'&&waitSince&&retryAt?{waiting:true}:{})})),result:t.result,error:antigravityError650(t),approval:t.approval,created:t.created,updated:t.updated,repository:t.repo??null,sourceBranch:t.sourceRef?.sourceBranch??null,apks:(t.apks??[]).map((a,i)=>({name:a.name,sha256:a.sha256,packageName:a.packageName,versionCode:a.versionCode,versionName:a.versionName,verified:true,url:a.artifactId?'/owner-test/tasks/'+t.id+'/apk/'+i:a.url})),artifacts:steps.filter(x=>x.proof?.artifact?.verified).map(x=>x.proof.artifact),mode:t.mode,...(t.events?.length?{events:t.events}:{}),...(roundsOf(t)?{rounds:t.rounds}:{})};
}
export function createOwnerMultiEngine({storage,adapter,repoAdapter,legacyClassify,hierarchy,receiptSecret,receiptAllowed,monthlyBudgetUsd=0,autoSchedule=true,managerName=null,modelRegistry=null,strictKimiPipeline=false,specialistPipeline=false,strictPipelineReady=()=>true,freeChat=['openrouter_free','muse_ember'],automaticChat=()=>'openai',automaticTextPolicy=null,paidConsent=()=>false,now=Date.now}){
 const selectedProfile=specialistPipeline?SPECIALIST:strictKimiPipeline?'kimi-subscription-v1':null;
 // A function lets the owner's own stored cap apply at once; the absolute ceiling stays 100 USD a month either way.
 const monthlyCap=()=>{const v=typeof monthlyBudgetUsd==='function'?monthlyBudgetUsd():monthlyBudgetUsd;return typeof v==='number'&&Number.isFinite(v)&&v>=0&&v<=100?units(v):0;};
 const manager=id=>hierarchy?.MANAGERS?.find(m=>m.id===id)?.providers??[];
 const routes={...LANES,manager:hierarchy?.CEO?.providers??LANES.manager,final:hierarchy?.CEO?.providers??LANES.final,writer:[...manager('yazilim'),...LANES.writer],test:[...manager('kalite'),...LANES.test],test_writer:[...manager('sistem'),...LANES.test_writer],research:[...manager('gemini'),...LANES.research],security:[...manager('guvenlik'),...LANES.security],analysis:[...manager('gpt'),...LANES.analysis]};
 // Registry entries come from the authenticated host configuration, never a model's text.
 const registry=()=>typeof modelRegistry==='function'?modelRegistry().filter(r=>r&&/^[a-z][a-z0-9_]{1,31}$/.test(r.id)&&Array.isArray(r.roles)&&r.roles.every(role=>Object.hasOwn(LANES,role))&&adapter.configured(r.id)).slice(0,24):null;
 const registered=()=>registry()?.map(r=>r.id)??PROVIDERS;
 // rank: who is asked first for that role; an entry without a rank keeps its place after the ranked ones.
 const roleProviders=role=>registry()?.filter(r=>r.roles.includes(role)).map((r,i)=>[r.id,r.rank?.[role]??50+i]).sort((a,b)=>a[1]-b[1]).map(x=>x[0])??routes[role];
 // What the owner sees while the team works: who took over from whom and why. Provider ids and fixed codes only.
 const note=(t,type,x,extra={})=>{t.events=[...(t.events??[]),{at:now(),type,step:x?.id,role:x?.role,...extra}].slice(-24);};
 const instance=uid();let timer=null,ticking=false;const running=new Map();
 const reserve=(s,t,step,cost)=>{const d=budgetDay(s,now());if(cost<0||!Number.isSafeInteger(cost))return false;// A free call is never stopped by a money limit, also not on a day whose limit is already used up.
 if(cost>0&&(t.spent+t.reserved+cost>t.budget||d.spent+d.reserved+cost>units(s.settings.dailyBudgetUsd)||!withinMonthly(s,now(),cost,monthlyCap())))return false;t.reserved+=cost;d.reserved+=cost;step.reservation=cost;step.reservationDay=day(now());return true;};
 const settle=(s,t,x,cost,estimated)=>{if(x.reservation===undefined)return;const d=s.daily[x.reservationDay]??(s.daily[x.reservationDay]={spent:0,reserved:0}),r=x.reservation;const realized=Number.isSafeInteger(cost)&&cost>=0?cost:r;t.reserved=Math.max(0,t.reserved-r);d.reserved=Math.max(0,d.reserved-r);t.spent+=realized;d.spent+=realized;x.spentMicros=(x.spentMicros??0)+realized;if(estimated||cost===undefined||cost>r)t.estimated=true;delete x.reservation;delete x.reservationDay;};
 function requeueExpired(s){for(const [rid,x] of Object.entries(s.chats)){if(x.exp<=now()){if(x.state==='running'){const d=s.daily[x.day]??(s.daily[x.day]={spent:0,reserved:0});d.reserved=Math.max(0,d.reserved-x.cost);d.spent+=x.cost;}delete s.chats[rid];}}for(const t of s.tasks){if(t.pipelineProfile===SPECIALIST){const expired=[t.planning,t.finalizing,...(t.steps??[])].filter(x=>x?.status==='running'&&x.lease<=now());if(expired.length){for(const x of expired){settle(s,t,x,undefined,true);x.status=t.status==='cancelled'?'cancelled':'failed';x.error='specialist_inflight_uncertain';delete x.lease;delete x.worker;delete x.runId;}if(t.status!=='cancelled'){t.status='failed';t.error='Kesintide ücretli çağrı sonucu doğrulanamadı; aynı çağrı otomatik tekrarlanmadı.';}}continue;}for(const x of t.steps??[])if(x.status==='running'&&x.lease<=now()){settle(s,t,x,undefined,true);x.status='queued';x.error='restart_recovered';delete x.lease;delete x.worker;delete x.runId;}
 if(t.planning?.status==='running'&&t.planning.lease<=now()){settle(s,t,t.planning,undefined,true);t.planning.status='queued';delete t.planning.lease;delete t.planning.worker;delete t.planning.runId;} if(t.finalizing?.status==='running'&&t.finalizing.lease<=now()){settle(s,t,t.finalizing,undefined,true);t.finalizing.status='queued';delete t.finalizing.lease;delete t.finalizing.worker;delete t.finalizing.runId;}}}
 const limitFor=x=>(strictKimiPipeline||specialistPipeline)&&x.role==='manager'?2048:isWriter(x.role)?2048:1024;
 // Ergo gets its own mistake back once. When the same code fails a second time it is a hard one and goes to Opus (owner's drawing, 2026-12-29).
 const stuckOn=x=>(x.stuck??0)>=2;
 /** The order goes on without this step. False when nothing else is left of it or the profile forbids it; then it stops with the reason. */
 const goOnWithout=(t,x,code)=>{if(!managerName||t.pipelineProfile||t.antigravityOnly||!CAN_MISS.has(x.role)||!(t.steps??[]).some(y=>y!==x&&!y.gap))return false;x.status='completed';x.gap=/^[a-z0-9_]{1,60}$/.test(code)?code:'failed';x.text=gapText(x.role,code);note(t,'gap',x,{from:x.provider,reason:x.gap});delete x.error;delete x.creativePending;delete x.waitSince;t.updated=now();return true;};
 // Tripo gives the money back for a model it could not make; the owner's count follows.
 const refund=(s,t,x)=>{const back=Math.min(x.spentMicros??0,t.spent),d=s.daily[x.paidDay];if(!back||!d)return;t.spent-=back;d.spent=Math.max(0,d.spent-back);x.spentMicros-=back;};
 const candidates=(x,t)=>{if(t.pipelineProfile===SPECIALIST){const p=x.role==='test'&&x.dependsOn.some(id=>t.steps?.some(y=>y.id===id&&isWriter(y.role)&&y.provider==='deepseek_v41'))?'amazon_ergo':x.role==='writer'&&x.ergoFailures>=1?(x.deepseekFailures>=1?'claude_opus':'deepseek_v41'):specialistRoles[x.role];return p&&specialistPipeline&&adapter.configured(p)&&roleProviders(x.role).includes(p)?[p]:[];}if(t.pipelineProfile==='kimi-subscription-v1'){const p=x.role==='manager'||x.role==='final'?'kimi':isWriter(x.role)?'codex_cli':['review','analysis','research'].includes(x.role)?'claude_code':null;return p&&strictKimiPipeline&&adapter.configured(p)&&roleProviders(x.role).includes(p)?[p]:[];}if(x.preferred==='codex')return x.role==='analysis'&&adapter.configured('codex')&&(!modelRegistry||roleProviders(x.role).includes('codex'))?['codex']:[];const assigned=(x.override??x.preferred);if(t.antigravityOnly||x.override==='antigravity')return ['analysis','research'].includes(x.role)&&adapter.configured('antigravity')&&roleProviders(x.role).includes('antigravity')?['antigravity']:[];const blocked=x.role==='review'?new Set(x.dependsOn.map(id=>t.steps.find(y=>y.id===id)?.provider)):isWriter(x.role)&&t.mode==='competition'?new Set(t.steps.filter(y=>y!==x&&isWriter(y.role)&&y.provider).map(y=>y.provider)):new Set();const hard=x.role==='writer'&&!x.override&&stuckOn(x)?['claude_opus']:[];const available=[...new Set([...hard,...(assigned?[assigned]:[]),...roleProviders(x.role)])].filter(p=>p!=='codex'&&(!modelRegistry||roleProviders(x.role).includes(p))&&!blocked.has(p)&&adapter.configured(p)&&!x.failed?.includes(p));return available;};
 async function archiveOne(s,io){
  requeueExpired(s);
  const rows=s.tasks.filter(t=>FINAL.has(t.status)&&![t.planning,t.finalizing,...(t.steps??[])].some(x=>x?.status==='running')).sort((a,b)=>a.updated-b.updated||a.created-b.created);
  const t=rows[0];if(!t)return false;const old=await io.getArchive(t.id);if(old&&old.id!==t.id)throw Error('owner_multi_archive_mismatch');
  // Keep original linked position on re-archive; never append same task twice or create a loop.
  const row={id:t.id,task:t,active:false,prev:old?.prev??(old?null:s.archiveHead??null)};
  if(!old)s.archiveHead=t.id;
  io.putArchive(t.id,row);
  for(const [rid,id] of Object.entries(s.requests))if(id===t.id){io.putRequest(rid,{id:t.id});delete s.requests[rid];}
  s.tasks=s.tasks.filter(x=>x.id!==t.id);return true;
 }
 /** What a yes would also buy later in the same order. */
 const extras=t=>t.pipelineProfile?'':[...CREATIVE_ROLES].filter(r=>creativeIntent(t.prompt,r)).map(r=>[r,roleProviders(r).map(p=>adapter.estimate(p,{role:r},0)).find(c=>c>0)]).filter(x=>x[1]).map(([r,c])=>' '+WHAT[r]+' için en çok '+(c/1e6).toFixed(2)+' USD.').join('');
 const waitApproval=(t,action,description)=>{t.status='waiting_approval';t.approval={id:uid(),action,description};t.updated=now();};
 const prepTask=(t,s)=>{if(FINAL.has(t.status)||t.status==='paused'||t.status==='waiting_approval')return;if(t.approval)return;if(!t.antigravityOnly&&(t.pipelineProfile??null)!==selectedProfile){t.status='paused';t.error='Yönetici profili değişti. Yeni onaylı görev oluştur; eski görev otomatik başka modele geçirilmedi.';t.updated=now();return;}if(isAntigravityTask(t)&&!t.antigravityOnly){t.status='failed';t.error='Eski Antigravity görevinin kapsamı doğrulanamadı. Başka model kullanılmadı; yeni Antigravity isteği oluştur.';t.updated=now();return;}t.status='running';
   if(!t.steps&& !t.planning)t.planning={id:'plan',role:'manager',dependsOn:[],status:'queued',attempts:0};
   if(!t.antigravityOnly&&t.steps?.length&&t.steps.every(x=>x.status==='completed')&&!t.finalizing)t.finalizing={id:'final',role:'final',dependsOn:[],status:'queued',attempts:0};};
 function jobs(t){if(t.planning&&t.planning.status!=='completed')return [t.planning];if(t.steps?.some(x=>x.status!=='completed'))return t.steps;if(t.finalizing)return [t.finalizing];return [];}
 // The owner asked for a picture or a 3D model but nobody who makes it is connected: the manager still plans the step, and the result says so.
 const missingMakers=t=>{const m=[...CREATIVE_ROLES].filter(r=>creativeIntent(t.prompt,r)&&!roleProviders(r).length);return m.length?{askedButNotConnected:m}:{};};
 function context(t,x){const prior=(t.steps??[]).filter(y=>x.role==='final'&&!t.pipelineProfile||x.dependsOn.includes(y.id)).map(y=>({id:y.id,role:y.role,provider:y.provider,text:y.text,branch:y.branch,proof:y.proof,...(y.gap?{gap:y.gap}:{})}));return {prompt:t.prompt,repo:t.repo,mode:t.mode,role:x.role,...(x.role==='manager'&&modelRegistry?{availableAgents:registry(),...(t.pipelineProfile?{}:missingMakers(t))}:{}),instruction:x.prompt,ergoFailures:x.ergoFailures??0,deepseekFailures:x.deepseekFailures??0,independentDeepseekWriter:x.role==='test'&&x.dependsOn.some(id=>t.steps?.some(y=>y.id===id&&isWriter(y.role)&&y.provider==='deepseek_v41')),creativePending:x.creativePending===true,creativeReference:x.role==='model3d'&&referenceCreative(t.prompt)?prior.find(y=>y.role==='image'&&y.provider==='nano_banana')?.proof?.artifact:undefined,files:x.files??[],prior,steps:(t.steps??[]).map(y=>({id:y.id,role:y.role,status:y.status,provider:y.provider,model:y.model,text:y.text?.slice(0,800),branch:y.branch,proof:y.proof,usage:y.usage})),needRevision:x.needRevision===true,...(x.role==='final'&&!t.pipelineProfile?{canSendBack:roundsOf(t)<MAX_ROUNDS-1}:{}),winner:t.winner,strategy:x.attempts>=3?'Önceki yöntemi bırak; kapsamı daralt ve başka yöntemle çöz.':'Normal yöntem'};}
 async function claim(){
   return storage.tx(s=>{
     requeueExpired(s);const eligible=s.tasks.filter(t=>!FINAL.has(t.status)&&t.status!=='paused'&&t.status!=='waiting_approval'),busy=s.tasks.filter(t=>jobs(t).some(j=>j.status==='running'));const active=[...eligible.filter(t=>busy.includes(t)),...eligible.filter(t=>!busy.includes(t)).sort((a,b)=>b.priority-a.priority||a.updated-b.updated).slice(0,Math.max(0,s.settings.maxTasks-busy.length))];
     let count=s.tasks.reduce((n,t)=>n+jobs(t).filter(x=>x.status==='running').length,0);if(count>=s.settings.maxAgents)return null;
     for(const t of active){prepTask(t,s);if(FINAL.has(t.status)||t.status==='paused')continue;for(const x of jobs(t)){
       if(x.status!=='queued'||(x.retryAt??0)>now()||!x.dependsOn.every(id=>t.steps?.find(y=>y.id===id)?.status==='completed'))continue;
       // Durable ownership: no two writers can hold overlapping file locks across tasks.
       const overlap=isWriter(x.role)&&s.tasks.some(other=>other.repo===t.repo&&jobs(other).some(y=>y!==x&&y.status==='running'&&isWriter(y.role)&&y.files.some(f=>x.files.includes(f))));
       if(overlap)continue;
       if(x.attempts>=MAX_ATTEMPTS){if(goOnWithout(t,x,x.error))continue;t.status='failed';t.error='Aynı hata için yöntem değişikliği de sonuç vermedi.';t.updated=now();continue;}
       if(x.attempts===3&&!x.changedStrategy){x.failed=[];x.changedStrategy=true;}
       // A fixed profile (strict) keeps its own provider and its own yes; the owner's team moves on to the next connected model.
       const strict=[SPECIALIST,'kimi-subscription-v1'].includes(t.pipelineProfile),onlyFirst=strict||!managerName;
       const options=candidates(x,t);if(!options.length&&strict){x.status='failed';t.status='failed';x.error='pipeline_provider_not_ready';t.error='Kimi veya görev rolünün doğrudan sağlayıcısı/bütçesi doğrulanmadı; başka model kullanılmadı.';t.updated=now();continue;}if(!options.length&&t.antigravityOnly){x.status='failed';x.error='antigravity_not_ready';t.status='failed';t.error='Antigravity bağlantısı kapalı veya doğrulanmamış. Başka modele geçilmedi.';t.updated=now();continue;}if(!options.length&&CREATIVE_ROLES.has(x.role)&&!strict){if(goOnWithout(t,x,'no_provider'))continue;x.status='failed';t.status='failed';t.error=gapText(x.role,'no_provider')+' Yapay zekâ bağlantıları ekranından bağlayabilirsin.';t.updated=now();continue;}if(!options.length&&x.attempts<MAX_ATTEMPTS){x.failed=[];x.attempts++;x.retryAt=now()+1500;continue;}if(!options.length){t.status='failed';t.error='Kullanılabilir uygun sağlayıcı kalmadı.';t.updated=now();continue;}
       // The first model that is connected and inside the owner's limits works. When only the limit is in the way, a free
       // model takes over instead of leaving the task waiting; without one the owner is asked.
       const quoted=p=>p==='codex'&&x.codexReserved===true?0:adapter.estimate(p,context(t,x),limitFor(x));
       let p=null,cost=null,limited=null,ask=null;
       for(const option of options){const c=quoted(option);if(c===null){(x.failed??=[]).push(option);continue;}
         if(c>0&&!t.paidApproved&&(strict||!paidConsent())){ask??={option,c};if(onlyFirst)break;continue;}
         if(!reserve(s,t,x,c)){limited??=option;if(onlyFirst)break;continue;}
         p=option;cost=c;break;}
       if(p&&limited&&!ask)note(t,'limit',x,{from:limited,to:p});
       if(p&&ask){// A free model could do it, but the owner has a better paid one waiting for a yes: ask once, before anything is spent.
         settle(s,t,x,0,false);waitApproval(t,'paid_task','Ücretli model kullanımı gerekli. İlk çağrı üst sınırı '+(ask.c/1000000).toFixed(4)+' USD; görev bütçesi '+(t.budget/1000000).toFixed(2)+' USD.'+extras(t));continue;}
       if(!p&&ask){waitApproval(t,'paid_task',(referenceCreative(t.prompt)?'Bu görevde yalnız Nano Banana tarafından üretilmiş doğrulanmış referans PNG, 3B üretimi için Tripo’ya gönderilecek. ':'')+'Ücretli model kullanımı gerekli. İlk çağrı üst sınırı '+(ask.c/1000000).toFixed(4)+' USD; görev bütçesi '+(t.budget/1000000).toFixed(2)+' USD.'+extras(t));continue;}
       if(!p&&limited&&CREATIVE_ROLES.has(x.role)&&goOnWithout(t,x,'budget'))continue;
       if(!p&&limited){waitApproval(t,'budget','Görev, günlük veya aylık harcama sınırına ulaşıldı. Aylık sınırı Yapay zekâ bağlantıları ekranından sen belirlersin.');continue;}
       if(!p){x.attempts++;continue;}
       const ctx=context(t,x);
       if(x.lastProvider&&x.lastProvider!==p)note(t,p==='claude_opus'&&stuckOn(x)?'escalate':'takeover',x,{from:x.lastProvider,to:p,reason:x.error});x.lastProvider=p;
       x.status='running';x.provider=p;x.worker=instance;x.runId=uid();x.lease=now()+LEASE_MS;x.attempts++;t.updated=now();if(p==='codex')x.codexReserved=true;if(managerName==='Negan'){ctx.executionKey=t.id+':'+x.id+':'+x.runId;ctx.codexOperation=t.id+':'+x.id;ctx.antigravityOperation=t.id+':'+x.id;if(t.pipelineProfile===SPECIALIST){x.dispatchSequence=(x.dispatchSequence??0)+1;ctx.specialistOperation=t.id+':'+x.id+':'+x.dispatchSequence;if(['image','model3d'].includes(x.role))ctx.creativeOperation=t.id+':'+x.id+':1';}else if(CREATIVE_ROLES.has(x.role)){ctx.creativeOperation=t.id+':'+x.id+':'+(x.made??1);x.paidDay??=day(now());}if(t.pipelineProfile==='kimi-subscription-v1'){ctx.managerOperation=t.id+':'+x.id;ctx.runnerOperation=t.id+':'+x.id;ctx.runnerSourceRef=t.sourceRef??null;}}
       if(isWriter(x.role))x.branch='apex/multi-'+t.id.slice(6,18)+'-'+x.id;
       return {taskId:t.id,stepId:x.id,runId:x.runId,role:x.role,provider:p,branch:x.branch,repo:t.repo,sourceRef:t.sourceRef,ctx,limit:limitFor(x)};
     }}
     return null;
   });
 }
 async function run(j){
   let result,failed;
   const heartbeat=setInterval(()=>void storage.tx(s=>{const t=s.tasks.find(t=>t.id===j.taskId),x=[t?.planning,t?.finalizing,...(t?.steps??[])].find(x=>x?.runId===j.runId);if(x?.worker===instance)x.lease=now()+LEASE_MS;return null;}).catch(()=>{}),20000);heartbeat.unref?.();
   try{
     // Git operations limited to verified, owner-named repo and predeclared files. The model cannot directly execute a tool.
     if(isWriter(j.role)){
       if(!repoAdapter||!j.repo)throw Object.assign(Error('repo_unavailable'),{code:'repo_unavailable'});
       const existing=!j.ctx.needRevision?await repoAdapter.resumeWrite?.(j.repo,j.branch,j.taskId+'-'+j.stepId+'-'):null;
       if(existing){result={text:'Önceden kaydedilmiş Git değişikliği doğrulandı.',cost:0,proof:existing};}else{
       const files=await repoAdapter.read(j.repo,j.branch,j.ctx.files,j.sourceRef);
       result=await adapter.call(j.provider,{...j.ctx,files},j.limit);
       const patch=result?.data?.patch;if(j.role==='repair'&&(!Array.isArray(patch)||patch.length!==1||typeof patch[0]?.old!=='string'||typeof patch[0]?.new!=='string'||patch[0].old.split('\n').length+patch[0].new.split('\n').length>80||patch[0].old.length+patch[0].new.length>5000))throw Object.assign(Error('invalid_patch'),{code:'invalid_patch',cost:result?.cost});if(!Array.isArray(patch)||!patch.length||patch.some(f=>!j.ctx.files.includes(f.path)||restrictedPath(f.path)||typeof f.old!=='string'||typeof f.new!=='string'||f.old.length>50000||f.new.length>50000))throw Object.assign(Error('invalid_patch'),{code:'invalid_patch',cost:result?.cost});
       // Never apply a stale or stopped execution. Deterministic Git operation is restart-safe via operation id.
       const live=await storage.read();const t=live.tasks.find(x=>x.id===j.taskId),s=t?.steps?.find(x=>x.id===j.stepId);
       if(!t||t.status!=='running'||s?.runId!==j.runId)throw Object.assign(Error('cancelled_or_paused'),{code:'stopped',cost:result.cost});
       const proof=await repoAdapter.write({repo:j.repo,branch:j.branch,patch,operationId:j.taskId+'-'+j.stepId+'-'+sha(JSON.stringify(patch)).slice(0,16)});
       if(!proof?.sha)throw Object.assign(Error('write_unconfirmed'),{code:'write_unconfirmed',cost:result.cost});result.proof=proof;}
     }else if(specialistPipeline&&['test','repair_test'].includes(j.role)&&j.ctx.prior.some(x=>isWriter(x.role))){
       const writers=j.ctx.prior.filter(x=>isWriter(x.role));if(writers.some(x=>!x.proof?.sha))throw Object.assign(Error('actual_diff_required'),{code:'actual_diff_required',cost:0});const evidence=await repoAdapter?.review(j.repo,writers.map(x=>x.proof),j.sourceRef);if(!evidence)throw Object.assign(Error('actual_diff_required'),{code:'actual_diff_required',cost:0});result=await adapter.call(j.provider,{...j.ctx,evidence},j.limit);if(result.data?.approved!==true)throw Object.assign(Error('test_review_rejected'),{code:'test_review_rejected',cost:result.cost});
     }else if(j.role==='review'){
       const writers=j.ctx.prior.filter(x=>isWriter(x.role));
       if(writers.some(x=>x.provider===j.provider||!x.proof?.sha))throw Object.assign(Error('independent_review_required'),{code:'independent_review_required'});
       const evidence=writers.length?await repoAdapter?.review(j.repo,writers.map(x=>x.proof),j.sourceRef):null;
       result=await adapter.call(j.provider,{...j.ctx,evidence},j.limit);if(writers.length&&(!evidence||result.data?.approved!==true))throw Object.assign(Error('review_rejected'),{code:'review_rejected',cost:result.cost,note:result.data?.summary});
     }else if(j.role==='final'&&j.repo&&j.ctx.steps.some(x=>isWriter(x.role))){
       // Actual deterministic integration/check result is required; a model assertion is not evidence.
       const writers=j.ctx.steps.filter(x=>isWriter(x.role));
       const seen=await storage.read(),t=seen.tasks.find(x=>x.id===j.taskId);
       if(t?.status!=='running'||t?.finalizing?.runId!==j.runId)throw Object.assign(Error('stopped'),{code:'stopped'});
       const reviewComplete=writers.every(w=>t.steps.some(x=>(x.role==='review'||t.pipelineProfile===SPECIALIST&&['test','repair_test'].includes(x.role))&&x.status==='completed'&&x.dependsOn.includes(w.id)&&x.provider!==w.provider));
       if(!reviewComplete||t.pipelineProfile===SPECIALIST&&!writers.every(w=>t.steps.some(x=>x.role===(w.role==='repair'?'repair_test':'test')&&x.status==='completed'&&x.dependsOn.includes(w.id)&&x.provider===(w.role==='repair'||w.provider==='deepseek_v41'?'amazon_ergo':'deepseek_v41')&&x.provider!==w.provider)))throw Object.assign(Error('independent_review_required'),{code:'independent_review_required',cost:0});
       let chosen=writers;
       if(j.ctx.mode==='competition'&&!j.ctx.winner){const choice=await adapter.call(j.provider,{...j.ctx,instruction:'Yarışan çözümlerden yalnızca bir writer id seç; JSON {"winner":"..."}'},j.limit);if(!writers.some(x=>x.id===choice.data?.winner))throw Object.assign(Error('competition_no_winner'),{code:'competition_no_winner',cost:choice.cost});await storage.tx(s=>{const t=s.tasks.find(x=>x.id===j.taskId);if(t?.finalizing?.runId===j.runId){settle(s,t,t.finalizing,choice.cost,choice.estimated);t.winner=choice.data.winner;t.finalizing.status='queued';delete t.finalizing.runId;delete t.finalizing.lease;delete t.finalizing.worker;t.updated=now();}return null;});return;}
       if(j.ctx.mode==='competition')chosen=writers.filter(x=>x.id===j.ctx.winner);
       const evidence=await repoAdapter?.integrate({repo:j.repo,taskId:j.taskId,proofs:chosen.map(x=>x.proof),sourceRef:j.sourceRef});
       if(!evidence?.sha||!evidence?.testsPassed)throw Object.assign(Error('verification_pending_or_failed'),{code:evidence?.pending?'verification_pending':evidence?.conflict?'integration_conflict':'verification_failed',cost:0});
       if(/\bapk\b/iu.test(j.ctx.prompt)&&!evidence.apks?.length)throw Object.assign(Error('apk_not_verified'),{code:'apk_not_verified',cost:0});
       if(!result)result=await adapter.call(j.provider,{...j.ctx,evidence},j.limit);
       result.proof=evidence;
     }else if(specialistPipeline&&j.role==='model3d'&&referenceCreative(j.ctx.prompt)&&!j.ctx.creativeReference?.verified)throw Object.assign(Error('creative_reference_unverified'),{code:'creative_reference_unverified',cost:0});else if(j.role==='manager'&&j.repo&&repoAdapter?.list){const inventory=await repoAdapter.list(j.repo,j.sourceRef);result=await adapter.call(j.provider,{...j.ctx,inventory},j.limit);if(strictKimiPipeline||specialistPipeline)result.planInventory=inventory;}else result=await adapter.call(j.provider,j.ctx,j.limit);
     if(specialistPipeline&&j.role==='final'&&j.ctx.steps.some(x=>['image','model3d'].includes(x.role)&&(!x.proof?.artifact?.sha256||!x.proof?.artifact?.verified)))throw Object.assign(Error('creative_artifact_unverified'),{code:'creative_artifact_unverified',cost:result?.cost??0});
     if(specialistPipeline&&j.role==='final'&&result&&!(result.data?.approved===true&&Array.isArray(result.data?.missingSteps)&&result.data.missingSteps.length===0)){if(result.data?.approved===false&&Array.isArray(result.data.missingSteps)&&result.data.missingSteps.length>0&&result.data.missingSteps.length<=8)throw Object.assign(Error('manager_requeue_required'),{code:'manager_requeue_required',cost:result.cost,missingSteps:result.data.missingSteps});throw Object.assign(Error('manager_final_unverified'),{code:'manager_final_unverified',cost:result.cost});}
     if(result?.pending&&['image','model3d'].includes(j.role)){}else if(!result||typeof result.text!=='string')throw Object.assign(Error('invalid_model_response'),{code:'invalid_model_response'});
   }catch(e){failed=e;}finally{clearInterval(heartbeat);}
   await storage.tx(s=>{
     const t=s.tasks.find(x=>x.id===j.taskId);if(!t)return null;const x=[t.planning,t.finalizing,...(t.steps??[])].find(y=>y?.id===j.stepId);if(!x||x.runId!==j.runId)return null;
     settle(s,t,x,result?.cost??failed?.cost,Boolean(result?.estimated));delete x.lease;delete x.worker;delete x.runId;t.updated=now();
     if(t.status==='cancelled'){x.status='cancelled';return null;}if(result?.pending&&['image','model3d'].includes(x.role)){x.creativePending=true;x.waitSince??=now();if(now()-x.waitSince>=900000){if(goOnWithout(t,x,'creative_timeout'))return null;x.status='failed';t.status='failed';t.error='Uzak 3B iş zamanında doğrulanamadı; yeniden gönderilmedi.';return null;}x.status='queued';x.attempts=Math.max(0,x.attempts-1);x.retryAt=now()+15000;return null;}if(t.status==='paused'){if(t.pipelineProfile===SPECIALIST&&failed&&['specialist_provider_unavailable','specialist_usage_unverified','specialist_response_unverified'].includes(errorCode(failed))){x.status='failed';x.error=errorCode(failed);t.status='failed';t.error='Durdurma sırasında sağlayıcı sonucu doğrulanamadı; tekrar engellendi.';}else x.status='queued';return null;}
     if(result?.usage&&t.pipelineProfile===SPECIALIST){x.usage=result.usage;x.model=result.model;x.usageLedger=[...(x.usageLedger??[]),result.usage].slice(-12);}
     if(failed){
       const code=errorCode(failed);x.error=code;
       if(t.pipelineProfile===SPECIALIST){
         if(code==='verification_pending'){x.waitSince??=now();if(now()-x.waitSince<900000){x.status='queued';x.attempts=Math.max(0,x.attempts-1);x.retryAt=now()+30000;return null;}}
         const selected=code==='manager_requeue_required'?failed.missingSteps:['review_rejected','test_review_rejected'].includes(code)?x.dependsOn.filter(id=>t.steps.some(y=>y.id===id&&isWriter(y.role))):['verification_failed','integration_conflict'].includes(code)?t.steps.filter(y=>isWriter(y.role)).map(y=>y.id):[];
         if(['review_rejected','test_review_rejected','verification_failed'].includes(code)){for(const y of t.steps.filter(y=>selected.includes(y.id)&&y.proof?.sha)){if(y.provider==='amazon_ergo')y.ergoFailures=(y.ergoFailures??0)+1;else if(y.provider==='deepseek_v41'&&y.role==='writer')y.deepseekFailures=(y.deepseekFailures??0)+1;}}
         if(selected.length&&x.attempts<MAX_ATTEMPTS&&selected.every(id=>typeof id==='string'&&t.steps.some(y=>y.id===id&&y.attempts<MAX_ATTEMPTS&&!['image','model3d'].includes(y.role)))){const affected=new Set(selected);for(let i=0;i<t.steps.length;i++)for(const y of t.steps)if(y.dependsOn.some(id=>affected.has(id)))affected.add(y.id);if(t.steps.filter(y=>affected.has(y.id)).every(y=>(y===x||y.status!=='running')&&y.attempts<MAX_ATTEMPTS)){for(const y of t.steps.filter(y=>affected.has(y.id))){y.status='queued';y.needRevision=isWriter(y.role);y.error='manager_or_review_requeue';y.prompt=(y.prompt+'\nDoğrulanmış eksik veya başarısız kontrol: '+code+'. Önceki sonucu düzelt; kapsamı değiştirme.').slice(0,1600);delete y.proof;delete y.text;}if(t.finalizing){t.finalizing.status='queued';delete t.finalizing.waitSince;}x.status='queued';delete t.winner;return null;}}
         if(x.role==='writer'&&['amazon_ergo','deepseek_v41'].includes(j.provider)&&['invalid_patch','specialist_result_invalid','specialist_provider_unavailable','specialist_quota_reached'].includes(code)&&x.attempts<MAX_ATTEMPTS&&Number.isSafeInteger(failed.cost)&&failed.cost>0){if(j.provider==='amazon_ergo')x.ergoFailures=(x.ergoFailures??0)+1;else x.deepseekFailures=(x.deepseekFailures??0)+1;x.status='queued';x.needRevision=true;x.retryAt=now()+1500;return null;}
         x.status='failed';t.status='failed';t.error='Kimi görev hattı güvenli şekilde durdu: '+code+'. Başka model, otomatik ücretli yeniden çağrı veya doğrulanmamış APK yok.';return null;
       }
       if(t.pipelineProfile==='kimi-subscription-v1'){
         if(code==='subscription_runner_pending'||code==='verification_pending'){x.waitSince??=now();if(now()-x.waitSince<900000){x.status='queued';x.attempts=Math.max(0,x.attempts-1);x.retryAt=now()+(code==='verification_pending'?30000:15000);return null;}}
         x.status='failed';t.status='failed';t.error='Yönetici hattı güvenli şekilde durdu: '+code+'. Başka model, ücretli API veya yeni oturum kullanılmadı.';return null;
       }
       if(j.provider==='antigravity'&&code==='antigravity_pending'){x.waitSince??=now();if(now()-x.waitSince<900000){x.status='queued';x.attempts=Math.max(0,x.attempts-1);x.retryAt=now()+15000;return null;}x.status='failed';t.status='failed';t.error='Antigravity işi zamanında doğrulanamadı; uzak iş tekrar başlatılmadı.';return null;}
       if(t.antigravityOnly){x.status='failed';t.status='failed';t.error='Antigravity işi doğrulanamadı; başka model kullanılmadı: '+code;return null;}
       if(j.provider==='codex'){if(['codex_session_pending','codex_creation_uncertain','codex_api_unavailable'].includes(code)){x.waitSince??=now();if(now()-x.waitSince<900000){x.status='queued';x.attempts=Math.max(0,x.attempts-1);x.retryAt=now()+15000;return null;}}x.status='failed';t.status='failed';t.error='Codex görevi doğrulanamadı; ikinci uzak oturum oluşturulmadı: '+code;return null;}
       if(['negan_shared_budget_unavailable','negan_monthly_budget_reached','negan_paid_repeat_denied'].includes(code)){x.status='failed';t.status='failed';t.error='Ortak model bütçesi veya güvenli görev yetkisi doğrulanamadı.';return null;}
       if(code==='owner_capability_required'){x.status='failed';t.status='failed';t.error='Bu depo için aday kod değişikliği izni yok ya da kaldırıldı. Eklentiler > Yetkiler ve izinler bölümünden yetki kapsamını seç. Başka sağlayıcıya geçilmedi.';return null;}
       if(['owner_multi_github_unconfigured','owner_multi_github_identity_unverified'].includes(code)){x.status='failed';t.status='failed';t.error='GitHub sahibi doğrulanmadı. FatihKoc81 hesabını güvenli şekilde bağladıktan sonra yeniden dene; hiçbir kod değişikliği yapılmadı.';return null;}
       if(code==='review_rejected'){const writer=t.steps.find(y=>x.dependsOn.includes(y.id)&&isWriter(y.role));if(writer&&writer.attempts<MAX_ATTEMPTS){writer.stuck=(writer.stuck??0)+1;writer.status='queued';writer.needRevision=true;writer.prompt=(writer.prompt.split('\nDenetim notu:')[0].slice(0,1100)+'\nDenetim notu: '+(str(failed.note,450)||'Mevcut dalı ve testleri yeniden incele.'));note(t,'sent_back',writer,{by:j.provider});x.status='queued';return null;}}
       if(code==='verification_pending'){x.waitSince??=now();if(now()-x.waitSince>900000){t.status='failed';t.error='Gerçek CI sonucu 15 dakika içinde alınamadı.';x.status='failed';return null;}x.status='queued';x.attempts=Math.max(0,x.attempts-1);x.retryAt=now()+30000;return null;}
       if(['verification_failed','integration_conflict'].includes(code)){const retry=(t.steps??[]).filter(y=>isWriter(y.role)&&y.attempts<MAX_ATTEMPTS);if(retry.length&&x.attempts<MAX_ATTEMPTS){for(const y of retry){y.stuck=(y.stuck??0)+1;y.status='queued';y.needRevision=true;y.prompt=(y.prompt+'\nGerçek CI veya birleştirme başarısız: '+code+'. Dalı gözden geçir; önceki yöntemi değiştir.').slice(0,1600);for(const r of t.steps.filter(z=>z.role==='review'&&z.dependsOn.includes(y.id)))r.status='queued';}x.status='queued';delete t.winner;return null;}t.status='failed';t.error='Gerçek CI veya Git birleştirmesi geçmedi; iş tamamlanmadı.';x.status='failed';return null;}
       if(code==='apk_not_verified'){t.status='failed';t.error='Kod ve CI doğrulandı, ancak bu commit için imzalı APK bağlantısı bulunamadı.';x.status='failed';return null;}
       if(CREATIVE_ROLES.has(x.role)){// A picture or a model is paid per piece: only a refusal that cost nothing is asked once more, everything else ends here.
         if(failed.refund)refund(s,t,x);
         if(failed.cost===0&&['provider_rate_limit','provider_unavailable'].includes(code)&&!x.creativePending&&x.attempts<3){x.status='queued';x.retryAt=now()+20000;return null;}
         if(goOnWithout(t,x,code))return null;x.status='failed';t.status='failed';t.error=gapText(x.role,code);return null;}
       if(managerName&&x.role==='writer'&&code==='invalid_patch'){x.stuck=(x.stuck??0)+1;if(x.stuck<2&&x.attempts<MAX_ATTEMPTS){x.status='queued';x.prompt=(x.prompt.split('\nSunucu notu:')[0].slice(0,1300)+'\nSunucu notu: önceki yama dosyayla eşleşmedi. "old" alanını verilen dosyadan aynen al, yalnız verilen dosyaları değiştir.');return null;}}
       x.failed??=[];x.failed.push(j.provider);if(x.attempts>=MAX_ATTEMPTS&&goOnWithout(t,x,code))return null;x.status=x.attempts>=MAX_ATTEMPTS?'failed':'queued';if(x.status==='failed'){t.status='failed';t.error='Altı deneme ve yöntem değişikliğinden sonra görev durdu: '+code;}return null;
     }
     if(j.role==='manager'){try{const p=planFor(result.data,t.prompt,t.override,t.repo,registered(),t.pipelineProfile==='kimi-subscription-v1',result.planInventory??[],t.pipelineProfile===SPECIALIST);if(t.repo&&/(?:apk|kod|arayüz|test yaz|geliştir|düzelt|uygula|ekle|güncelle)/iu.test(t.prompt)&&!p.steps.some(y=>isWriter(y.role)))throw Error('execution_plan_missing_writer');t.mode=p.mode;t.steps=p.steps;x.status='completed';x.text=t.pipelineProfile===SPECIALIST?'Kimi görevleri ve bağımlılıkları planladı.':str(result.text,MAX_RESULT);}catch{x.status=t.pipelineProfile==='kimi-subscription-v1'||x.attempts>=MAX_ATTEMPTS?'failed':'queued';x.error='invalid_plan';(x.failed??=[]).push(j.provider);if(x.status==='failed'){t.status='failed';t.error='Yönetici geçerli bağımlılık veya dosya kapsamı içeren plan oluşturamadı.';}}return null;}
     // The manager reads every result. What is missing goes back to the same step with the reason, at most MAX_ROUNDS rounds.
     if(j.role==='final'&&!t.pipelineProfile&&result.data&&typeof result.data==='object'){
       const redo=result.data.done===false&&Array.isArray(result.data.redo)?result.data.redo.filter(q=>t.steps.some(y=>y.id===q?.id&&!CREATIVE_ROLES.has(y.role)&&!y.gap)).slice(0,4):[];
       if(redo.length&&roundsOf(t)<MAX_ROUNDS-1){t.rounds=roundsOf(t)+1;for(const q of redo){const y=t.steps.find(z=>z.id===q.id);y.status='queued';y.attempts=0;y.failed=[];if(isWriter(y.role)){y.needRevision=true;y.stuck=(y.stuck??0)+1;}y.prompt=(y.prompt.split('\nYönetici notu:')[0].slice(0,1100)+'\nYönetici notu: '+str(q.reason,450));note(t,'sent_back',y,{by:j.provider});}
         // Changed code is reviewed again before the manager sees it; nothing built on the old version counts.
         if(t.repo){const again=new Set(redo.map(q=>q.id));for(let i=0;i<t.steps.length;i++)for(const y of t.steps)if(!again.has(y.id)&&!CREATIVE_ROLES.has(y.role)&&!y.gap&&y.dependsOn.some(id=>again.has(id))){again.add(y.id);y.status='queued';y.attempts=0;y.failed=[];}delete t.winner;}
         delete t.finalizing;return null;}
       if(typeof result.data.answer==='string'&&result.data.answer.trim())result={...result,text:result.data.answer};
       else if(result.data.done===false)result={...result,text:'İşin yapılan kısmı hazır. Eksik kalan: '+((Array.isArray(result.data.redo)?result.data.redo:[]).map(q=>str(q?.reason,300)).filter(Boolean).join(' ')||'yönetici ayrıntı yazmadı.')};
     }
     x.status='completed';x.text=str(result.text,MAX_RESULT);x.proof=result.proof;delete x.creativePending;delete x.needRevision;delete x.error;
     // A plan of one plain step needs no second reading; its answer is the result.
     if(!t.repo&&t.mode==='single'&&t.steps?.length===1&&t.steps[0]===x){t.status='completed';t.result=str(result.text,MAX_FINAL);return null;}
     if(t.antigravityOnly){t.status='completed';t.result=str(result.text,MAX_RESULT);return null;}
     if(j.role==='final'){t.status='completed';t.result=str(result.text,MAX_FINAL);t.apks=(result.proof?.apks??[]).filter(y=>y?.verified===true&&/^[a-f0-9]{64}$/i.test(y.sha256??'')&&(Number.isSafeInteger(y.artifactId)||typeof y.url==='string'&&/^https:\/\/github\.com\/FatihKoc81\//i.test(y.url))).slice(0,5);delete t.approval;}
     return null;
   });
 }
 async function tick(){if(ticking)return 0;ticking=true;let started=0;try{const snap=await storage.read();if(!snap.tasks.some(t=>['queued','running'].includes(t.status))&&!running.size){close();return 0;}for(let i=0;i<6;i++){const j=await claim();if(!j)break;const k=j.runId,p=run(j).catch(()=>{}).finally(()=>running.delete(k));running.set(k,p);started++;}return started;}finally{ticking=false;}}
 function start(){if(!autoSchedule)return;if(!timer){timer=setInterval(()=>void tick().catch(()=>{}),4000);timer.unref?.();void tick().catch(()=>{});}}
 function close(){if(timer)clearInterval(timer);timer=null;}
 const cleanedHistory=h=>Array.isArray(h)?h.filter(x=>x&&['user','assistant'].includes(x.role)&&typeof x.content==='string').slice(-5).map(x=>({role:x.role,content:str(x.content,1000)})):[];
 const reqKey=b=>typeof b.requestId==='string'&&/^[a-zA-Z0-9_-]{8,90}$/.test(b.requestId)?b.requestId:null;
 async function ingress(b,sessionHash){if(b.pipelineProfile!==undefined&&b.pipelineProfile!==selectedProfile)return {status:409,body:{error:'manager_pipeline_profile_mismatch'}};const text=str(b.text,MAX_PROMPT),rid=reqKey(b),history=b.temporary?[]:cleanedHistory(b.history);if(!text||!rid||!['text','microphone','realtime'].includes(b.source))return {status:400,body:{error:'invalid_request'}};
   const receipt=receiptSecret&&sessionHash?createHmac('sha256',receiptSecret).update(sessionHash+':'+rid).digest('base64url'):randomBytes(32).toString('base64url'),receiptDigest=sha(receipt);const attach=t=>{if(!sessionHash)return; t.receipts??=[];t.receipts=t.receipts.filter(r=>r.exp>now()&&r.digest!==receiptDigest).slice(-4);t.receipts.push({digest:receiptDigest,sessionHash,exp:now()+48*3600000});};
   const findAccepted=async(s,io)=>{
     const archivedRequest=s.requests[rid]?null:await io.getRequest(rid),previousId=s.requests[rid]??archivedRequest?.id;
     if(!previousId)return null;
     let t=s.tasks.find(x=>x.id===previousId),archived=null;if(!t){archived=await io.getArchive(previousId);if(archived&&!archived.active)t=archived.task;}if(t){attach(t);if(archived)io.putArchive(previousId,archived);}return t?{kind:'command',id:t.id,status:t.status,text:'Aldım, başlıyorum',...(sessionHash?{receipt}:{})}:{kind:'clarify',text:'Bu istek daha önce alındı.'};
   };
   if(!b.temporary){const accepted=await storage.tx(findAccepted);if(accepted){start();return {status:accepted.kind==='command'?202:200,body:accepted};}}
   const antigravity=explicitAntigravity(text,b.provider);
   if(antigravity){
     if(b.temporary)return {status:409,body:{error:'antigravity_temporary_forbidden'}};
     if(!adapter.configured('antigravity')||!roleProviders('research').includes('antigravity'))return {status:503,body:{error:'antigravity_not_ready'}};
     const q=normalize(text);
     if(unsafe.test(q)||antigravityWrite.test(q)||!antigravityRead.test(q)||b.repository||b.sourceBranch)return {status:409,body:{error:'antigravity_scope_unsupported'}};
     const answer=await storage.tx(async(s,io)=>{
       const accepted=await findAccepted(s,io);if(accepted)return accepted;
       if(s.tasks.length>=MAX_TASKS&&!await archiveOne(s,io))return {kind:'clarify',text:'Görev kuyruğu dolu. Önce bir görevi durdur.'};
       const t={id:'multi_'+uid(),prompt:text,override:'antigravity',antigravityOnly:true,manager:managerName??undefined,mode:'single',steps:[{id:'antigravity',role:'research',prompt:text,dependsOn:[],files:[],override:'antigravity',status:'queued',attempts:0}],priority:5,status:'queued',budget:units(s.settings.taskBudgetUsd),spent:0,reserved:0,created:now(),updated:now(),apks:[]};
       attach(t);s.tasks.push(t);s.requests[rid]=t.id;return {kind:'command',id:t.id,status:t.status,text:'Antigravity araştırma görevi sıraya alındı; uzak sonuç henüz doğrulanmadı.',...(sessionHash?{receipt}:{})};
     });start();return {status:answer.kind==='command'?202:200,body:answer};
   }
 if(!b.temporary&&repoAdapter?.catalog&&!unsafe.test(normalize(text))&&/github/iu.test(text)&&/(?:depolar|depo[\s-]+envanter|repo list|repository)/iu.test(text)&&/(?:bağla|listele|göster|senkron|envanter)/iu.test(text)&&!/(?:geliştir|kod|düzelt|güncelle|yaz)/iu.test(text)){
   try{const catalog=await repoAdapter.catalog();return {status:200,body:{kind:'chat',provider:'apex_local',text:catalog.length+' erişilebilir GitHub depon doğrulandı. Depo ve dalları GitHub çalışma alanından seçebilirsin. Hiçbir dala kod yazılmadı.'}};}
   catch{return {status:200,body:{kind:'clarify',text:'GitHub depo envanteri doğrulanamadı. Hesap yetkisi veya bağlantı gerekiyor.'}};}
 }
 const decision=b.forceCommand===true?{kind:'command',prompt:text}:classifyMessage(text,history,legacyClassify);
 const missing=modelRegistry&&b.provider&&b.provider!=='auto'&&!registered().includes(b.provider)?b.provider:null;
 if(missing&&['cf_gemma','cf_gptoss'].includes(b.provider)&&decision.kind==='chat')return {status:503,body:{error:'provider_not_configured'}};
 if(missing&&(decision.kind==='command'||missing==='codex'||!freeChat.some(p=>adapter.configured(p))))return {status:200,body:{kind:'clarify',text:'Seçtiğin modelin yetkili bağlantısı artık hazır değil. Otomatik veya bağlı modeli seç.'}};
 if(decision.kind==='clarify')return {status:200,body:decision};
 if(decision.kind==='command'){
   if(b.temporary)return {status:200,body:{kind:'clarify',text:'Görev kaydedileceği için önce gizli oturumu kapatır mısın?'}};
   // A verified remote inventory is resolved independently of any retried Firestore transaction.
   const prompt=str(decision.prompt??text,MAX_PROMPT);const creativeRoles=['image','model3d'].filter(r=>creativeIntent(prompt,r));if(specialistPipeline&&creativeRoles.some(r=>!adapter.configured(specialistRoles[r])))return {status:200,body:{kind:'clarify',text:'İstenen doğrudan görsel/3B sağlayıcısı, harcama sınırı veya izin henüz doğrulanmadı. Ücretli çağrı başlatılmadı.'}};if(managerName==='Negan'&&!unsafe.test(normalize(prompt))&&!roleProviders('manager').some(p=>adapter.configured(p)))return {status:200,body:{kind:'clarify',text:'Negan hazır ancak doğrulanmış model bağlantısı yok. Henüz görev veya ücretli çağrı başlatılmadı.'}};const override=selectedProfile?undefined:explicitModel(text,b.provider,registered())??(/\bcodex\b/iu.test(text)?'codex':undefined);if(override==='codex'&&!adapter.configured('codex'))return {status:200,body:{kind:'clarify',text:'Codex bağlantısı veya ortak harcama sınırı hazır değil. Henüz uzak oturum açılmadı.'}};
   if(specialistPipeline&&creativeRoles.includes('model3d')&&/(?:referans|görselden|resimden|image.to.model)/iu.test(prompt)&&(!referenceCreative(prompt)||adapter.referenceApproved?.()!==true))return {status:200,body:{kind:'clarify',text:'Bu görevde üretilecek referans görselin Tripo’ya aktarımı için doğrulanmış sağlayıcı izni gerekli. Mevcut dosya yükleme akışı henüz desteklenmiyor. Ücretli çağrı başlatılmadı.'}};
   const standaloneCreative=creativeRoles.length&&!b.repository&&!/(?:koda|uygulamaya|depoya|github|entegre|ilave et|ekle|apk|güncelle)/iu.test(prompt);
   const needsRepo=!standaloneCreative&&project.test(prompt)&&/(?:apk|kod|github|depo|repo|uygulama|arayüz)/iu.test(prompt);
   let target;
   // Already-accepted UUIDs retain their original target and must not depend on today's catalogue.
   const previous=(await storage.read()).requests[rid];
   if(!previous&&repoAdapter?.resolveTarget&&(needsRepo||b.repository||!standaloneCreative&&adapter.repo(prompt))&&!unsafe.test(normalize(prompt))){
     try{target=await repoAdapter.resolveTarget(prompt,b.repository,b.sourceBranch);}
     catch(e){target={kind:e?.message==='github_device_not_connected'?'unlinked':'unavailable'};}
   }

   const answer=await storage.tx(async(s,io)=>{
     const accepted=await findAccepted(s,io);if(accepted)return accepted;
     if(s.tasks.length>=MAX_TASKS&&!await archiveOne(s,io))return {kind:'clarify',text:'Görev kuyruğu dolu. Önce bir görevi durdur.'};
     if(target?.kind==='unlinked')return {kind:'clarify',text:'GitHub bağlı değil. Menüden Eklentiler’i aç, GitHub’ın yanındaki Bağla’ya dokun, sonra aynı isteği yeniden gönder. Hiçbir kod değişikliği yapılmadı.'};
     if(target?.kind==='unavailable')return {kind:'clarify',text:'GitHub sahibi veya depo envanteri doğrulanamadı. Hiçbir kod değişikliği yapılmadı.'};
     if(target&&target.kind!=='matched'&&target.kind!=='none')return {kind:'clarify',text:target.kind==='permission_required'?'Bu depo için aday kod değişikliği izni yok. Eklentiler > Yetkiler ve izinler bölümünden kapsamı seç. Hiçbir model çağrısı veya kod değişikliği yapılmadı.':target.kind==='ambiguous'?'Birden fazla depo eşleşti. GitHub çalışma alanından birini seç.':target.kind==='readonly'?'Eşleşen depo yazmaya açık değil. Hiçbir kod değişikliği yapılmadı.':'Depo veya kaynak dalı doğrulanamadı. GitHub çalışma alanından seç.'};
     const repo=standaloneCreative?null:target?target.repo:adapter.repo(prompt);if(selectedProfile&&!unsafe.test(normalize(prompt))&&(!strictPipelineReady({repo:repo??null})||repo&&(!target?.sourceRef||!repoAdapter?.write||!repoAdapter?.integrate)))return {kind:'clarify',text:'Kimi yönetici veya gerekli uzman sağlayıcılar/bütçe ve doğrulanmış Git kaynak/CI kapsamı henüz hazır değil. Model çağrısı başlatılmadı.'};if(needsRepo&&!repo&&!unsafe.test(normalize(prompt)))return {kind:'clarify',text:'Hangi GitHub deposunda çalışmamı istiyorsun?'};const t={id:'multi_'+uid(),prompt,repo:repoRe.test(repo??'')?repo:undefined,sourceRef:target?.sourceRef,override,...(selectedProfile?{pipelineProfile:selectedProfile}:{}),manager:managerName??undefined,priority:5,status:'queued',budget:units(s.settings.taskBudgetUsd),spent:0,reserved:0,created:now(),updated:now(),apks:[]};
     if(unsafe.test(normalize(prompt)))waitApproval(t,'external_share','Silme, ücretli işlem veya dışarıya yayın/mesaj için açık onay gerekli. Bu işlem otomatik yürütülmez. İstek: '+prompt.slice(0,300));
     attach(t);s.tasks.push(t);s.requests[rid]=t.id;return {kind:'command',id:t.id,status:t.status,text:t.status==='waiting_approval'?'Görev kaydedildi, onay bekliyor.':'Görev kaydedildi, sırada.',...(sessionHash?{receipt}:{})};
   });start();return {status:answer.kind==='command'?202:200,body:answer};
 }
 if(b.classifyOnly===true&&b.source==='realtime')return {status:200,body:{kind:'chat',provider:'openai',text:''}};
 const explicit=registered().includes(b.provider)&&!missing,explicitCf=['cf_gemma','cf_gptoss'].includes(b.provider),ctx={role:'chat',prompt:text,history,executionKey:'chat:'+rid};
 const quote=p=>adapter.configured(p)?adapter.estimate(p,ctx,1024):null,free=p=>quote(p)===0;
 let preferred=explicitCf?b.provider:specialistPipeline?(explicit&&freeChat.includes(b.provider)&&free(b.provider)?b.provider:b.freeOnly===true||!adapter.configured('openai')?freeChat.find(free)??'openai':'openai'):explicit?b.provider:b.freeOnly===true||missing?(freeChat.find(free)??freeChat.at(-1)):automaticChat();
 // Local conversation only in automatic mode. Explicit provider selection remains authoritative.
 const local=!explicit&&!explicitCf?turkishDialogue(text,history):null;
 if(local!==null)return {status:200,body:{kind:'chat',provider:'apex_local',text:local}};
 const autoText=!!automaticTextPolicy&&b.source==='text'&&(!b.provider||b.provider==='auto');
 let quotaFallback=false;
 const allowQuotaPaid=()=>b.freeOnly!==true&&automaticTextPolicy?.paidFallbackApproved?.()===true&&Number.isSafeInteger(quote('openai'))&&quote('openai')>0;
 if(autoText){
   const admission=await automaticTextPolicy.admission();
   if(admission.state==='ready'&&['cf_gemma','cf_gptoss'].includes(admission.id)){preferred=admission.id;if(!free(preferred))return {status:503,body:{error:'provider_free_plan_unverified'}};}
   else if(admission.state==='exhausted'){
     if(!allowQuotaPaid())return {status:429,body:{error:'provider_cf_quota_exhausted'}};
     preferred='openai';quotaFallback=true;
   }else{return {status:503,body:{error:admission.state==='plan_unverified'?'provider_free_plan_unverified':admission.state==='local_admission_blocked'?'provider_free_admission_blocked':'provider_free_ledger_unavailable'}};}
 }

 if(specialistPipeline&&b.provider&&b.provider!=='auto'&&b.provider!=='openai'&&!(freeChat.includes(b.provider)&&free(b.provider)))return {status:200,body:{kind:'clarify',text:'Bu model Negan görev uzmanıdır; normal sohbet için OpenAI kullanılır.'}};
 if(strictKimiPipeline&&!specialistPipeline)return {status:200,body:{kind:'clarify',text:'Kimi yalnız onaylı yönetici görevlerinde kullanılır. Sohbet için ücretli ya da başka model çağrısı başlatılmadı.'}};
 if(b.provider==='codex')return {status:200,body:{kind:'clarify',text:'Codex uzmanı yalnızca onaylı görevlerde çalışır.'}};
 // Fallback is strictly free and known-price. A model the owner picked is replaced only when it cannot answer at all
 // (not connected, no credit, key refused), and the reply says so; a passing error of that model is reported as it is.
 const tried=new Set([preferred]);
 let provider=preferred,cost=quote(provider),fallback=quotaFallback,replaced=missing?'provider_not_configured':null;
 if(explicitCf&&cost!==0)return {status:503,body:{error:adapter.configured(b.provider)?'provider_free_quota_unavailable':'provider_not_configured'}};
 if(b.freeOnly===true&&cost!==0)return {status:409,body:{error:'free_provider_unavailable'}};
 const unusable=new Set(['provider_not_configured','provider_balance','provider_auth','provider_model_unavailable']);
 const switchFree=(reason='provider_not_configured')=>{if(autoText||specialistPipeline||explicitCf||explicit&&!unusable.has(reason))return false;const p=freeChat.find(x=>!tried.has(x)&&free(x));if(!p)return false;tried.add(p);provider=p;cost=0;fallback=true;if(explicit)replaced??=reason;return true;};
 if(cost===null&&!switchFree())return {status:adapter.configured(preferred)?409:503,body:{error:adapter.configured(preferred)?'provider_price_unknown':'provider_not_configured'}};
 if(cost>0&&!quotaFallback&&b.approvePaid!==true&&!paidConsent()&&(explicit||!switchFree()))return {status:200,body:{kind:'approval',text:'Bu sohbet ücretli API kullanır. Onaylıyor musun?',action:'paid_chat',requestId:rid}};
 const reserve=()=>storage.tx(s=>{requeueExpired(s);const d=budgetDay(s,now()),old=s.chats[rid];if(!old&&Object.keys(s.chats).length>=40)return {denied:true};if(old&&old.exp>now())return {duplicate:true};if(cost>0&&(cost>units(s.settings.taskBudgetUsd)||d.spent+d.reserved+cost>units(s.settings.dailyBudgetUsd)||!withinMonthly(s,now(),cost,monthlyCap())))return {denied:true};d.reserved+=cost;s.chats[rid]={state:'running',cost,day:day(now()),exp:now()+LEASE_MS};return {ok:true};});
 let reservation=await reserve();if(reservation.denied&&cost>0&&!explicit&&switchFree())reservation=await reserve();
 if(reservation.duplicate)return {status:409,body:{error:'request_already_processed'}};if(reservation.denied&&quotaFallback)return {status:429,body:{error:'provider_cf_quota_exhausted'}};if(reservation.denied)return {status:200,body:{kind:'approval',text:'Harcama sınırı yetersiz; Görevler ayarlarında sınır belirle.',action:'paid_chat',requestId:rid}};
 let reservedCost=cost;let actualCost=reservedCost;
 const adapterOptions={automatic:!explicit};
 const errorStatus={provider_auth:502,provider_balance:402,provider_rate_limit:429,provider_model_unavailable:503,provider_upstream:503,provider_network:503,provider_empty_response:502,provider_request_rejected:502,provider_rejected:502,provider_response_invalid:502,provider_response_quality:502,provider_not_configured:503,provider_price_unknown:409,provider_model_mismatch:502,provider_price_mismatch:502,provider_free_ledger_unavailable:503,provider_usage_unverified:502,provider_free_quota_unavailable:429,provider_cf_quota_exhausted:429,provider_free_admission_blocked:503,provider_free_plan_unverified:503,negan_model_unavailable:503,input_too_large_or_secret:400};
 try{
   let result;try{if(quotaFallback&&((await automaticTextPolicy.admission()).state!=='exhausted'||!allowQuotaPaid()))throw Object.assign(Error('provider_cf_quota_exhausted'),{code:'provider_cf_quota_exhausted',cost:0});result=await adapter.call(provider,ctx,1024,adapterOptions);actualCost=Number.isSafeInteger(result?.cost)?Math.max(0,result.cost):reservedCost;}
   catch(err){
     // Failed paid calls may still be billable; retain known usage or conservative reserved cost.
     actualCost=Number.isSafeInteger(err?.cost)?Math.max(0,err.cost):reservedCost;
     let last=err;
     // Only verified daily exhaustion can authorize this separate paid reservation, never generic 429,
     // model/plan errors, timeout, unknown usage, or concurrent local headroom denial.
     if(autoText&&cost===0&&['cf_gemma','cf_gptoss'].includes(provider)&&err?.code==='provider_cf_quota_exhausted'){
       const proof=await automaticTextPolicy.admission();
       if(proof.state==='exhausted'&&allowQuotaPaid()){
         const paid=quote('openai');
         const allowed=await storage.tx(s=>{const x=s.chats[rid],d=x&&s.daily[x.day];if(!x||x.state!=='running'||x.cost!==0||x.exp<=now()||!d||paid>units(s.settings.taskBudgetUsd)||d.spent+d.reserved+paid>units(s.settings.dailyBudgetUsd)||!withinMonthly(s,now(),paid,monthlyCap()))return false;d.reserved+=paid;x.cost=paid;return true;});
         if(allowed){provider='openai';cost=paid;reservedCost=paid;actualCost=paid;fallback=true;
           try{if((await automaticTextPolicy.admission()).state!=='exhausted'||!allowQuotaPaid())throw Object.assign(Error('provider_cf_quota_exhausted'),{code:'provider_cf_quota_exhausted',cost:0});result=await adapter.call(provider,ctx,1024,adapterOptions);actualCost=Number.isSafeInteger(result?.cost)?Math.max(0,result.cost):paid;}
           catch(second){actualCost=Number.isSafeInteger(second?.cost)?Math.max(0,second.cost):paid;last=second;}
         }else last={code:'provider_cf_quota_exhausted',cost:0};
       }
     }
     while(!result&&switchFree(last?.code)){
       try{result=await adapter.call(provider,ctx,1024,adapterOptions);if(Number.isSafeInteger(result?.cost)&&result.cost>0)actualCost+=result.cost;}
       catch(second){if(Number.isSafeInteger(second?.cost)&&second.cost>0)actualCost+=second.cost;last=second;if(explicit)last={...second,code:'provider_not_configured'};}
     }
     if(!result)throw last;
   }
   return {status:200,body:{kind:'chat',text:result.text,provider:['openrouter_free','gemini_free'].includes(result.provider)?result.provider:provider,...(result.model?{model:result.model}:{}),...(fallback||result.fallback===true?{fallback:true}:{}),...(autoText&&fallback&&provider==='openai'?{fallbackReason:'verified_free_quota_exhausted'}:{}),...(replaced?{replaced:{provider:b.provider,reason:replaced}}:{})}};
 }catch(err){const code=typeof err?.code==='string'&&Object.hasOwn(errorStatus,err.code)?err.code:'provider_or_tool_failed';if(code==='provider_response_quality')return {status:200,body:{kind:'chat',provider:'apex_local',text:'Yanıtı düzgün oluşturamadım. Tekrar dener misin?'}};return {status:errorStatus[code]??502,body:{error:code}};}
 finally{await storage.tx(s=>{const x=s.chats[rid];if(!x||x.state!=='running')return null;const d=s.daily[x.day]??(s.daily[x.day]={spent:0,reserved:0});d.reserved=Math.max(0,d.reserved-x.cost);d.spent+=actualCost;x.state='done';return null;}).catch(()=>{});}

 }
 async function control(id,b){if(!/^multi_[A-Za-z0-9_-]{32}$/.test(id??''))return null;return storage.tx(async(s,io)=>{
 let t=s.tasks.find(x=>x.id===id);if(!t){const row=await io.getArchive(id);if(!row||row.active||row.task?.status!=='failed'||b.action!=='retry')return null;if(s.tasks.length>=MAX_TASKS&&!await archiveOne(s,io))return null;t=row.task;row.active=true;io.putArchive(id,row);s.tasks.push(t);}if(b.action==='priority'&&Number.isInteger(b.priority)&&b.priority>=0&&b.priority<=9){t.priority=b.priority;}
 else if(b.action==='pause'&&['running','queued'].includes(t.status))t.status='paused';
 else if(b.action==='cancel'&&!FINAL.has(t.status)){t.status='cancelled';delete t.approval;}
 else if(b.action==='resume'&&t.status==='paused')t.status='queued';
 else if(b.action==='retry'&&t.status==='failed'){if(t.pipelineProfile===SPECIALIST&&[t.planning,t.finalizing,...(t.steps??[])].some(x=>x?.error==='specialist_inflight_uncertain'||['specialist_provider_unavailable','specialist_usage_unverified','specialist_response_unverified'].includes(x?.error)||x?.error?.startsWith('specialist_creative_'))){t.error='Önceki sağlayıcı sonucu/harcaması doğrulanmadı; otomatik tekrar engellendi. Sağlayıcı hesabını doğrula ve yeni görev oluştur.';t.updated=now();return view(t);}if(isAntigravityTask(t)&&(!t.antigravityOnly||!adapter.configured('antigravity')||!roleProviders('research').includes('antigravity'))){t.error=!t.antigravityOnly?'Eski Antigravity görevinin kapsamı doğrulanamadı; yeni salt okunur istek oluştur.':'Antigravity bağlantısı doğrulanmadı. Görev durduruldu, başka modele geçilmedi.';t.updated=now();return view(t);}for(const x of [t.planning,t.finalizing,...(t.steps??[])])if(x&&x.status!=='completed'){x.status='queued';x.attempts=0;x.failed=[];delete x.changedStrategy;}t.status='queued';delete t.error;}
 else if(b.action==='approve'&&t.status==='waiting_approval'&&t.approval?.id===b.approvalId){if(t.approval.action==='budget'&&boundedMoney(b.budgetUsd)&&units(b.budgetUsd)>=t.spent+t.reserved){t.budget=units(b.budgetUsd);t.status='queued';delete t.approval;}else if(t.approval.action==='paid_task'){t.paidApproved=true;t.status='queued';delete t.approval;}else if(t.approval.action==='external_share'){t.status='failed';t.error='Harici işlem için bu görev bağlayıcısı etkin değil; onay kaydedildi ama işlem yapılmadı.';delete t.approval;}else return null;}
 else return null;
 t.updated=now();return view(t);});}
 return {start,close,tick,recordSpend:micros=>storage.tx(s=>{if(Number.isSafeInteger(micros)&&micros>0)budgetDay(s,now()).spent+=micros;return null;}),async apkRecord(id,index){const t=await storage.getTask(id),a=t?.apks?.[index];return t?.status==='completed'&&a?.artifactId?a:null;},async apk(id,index){const t=await storage.getTask(id),a=t?.apks?.[index];if(t?.status!=='completed'||!a?.artifactId||!repoAdapter?.downloadVerifiedApk)return null;return repoAdapter.downloadVerifiedApk(a);},async notification(id,receipt){if(typeof receipt!=='string'||!/^[A-Za-z0-9_-]{43}$/.test(receipt))return null;const t=await storage.getTask(id),r=t?.receipts?.find(r=>r.digest===sha(receipt)&&r.exp>now());if(!r||await storage.revoked(r.sessionHash,now())||receiptAllowed&&!await receiptAllowed(r.sessionHash))return null;return {status:FINAL.has(t.status)?t.status:'pending'};},async revokeNotifications(sessionHash){return storage.tx((s,io)=>{for(const t of s.tasks)if(t.receipts)t.receipts=t.receipts.filter(r=>r.sessionHash!==sessionHash);io.revoke(sessionHash,now()+48*3600000);return null;});},waitIdle:async()=>{while(running.size)await Promise.allSettled([...running.values()]);},ingress,async list(cursor){if(cursor){const page=await storage.archivePage(cursor);return {tasks:page.tasks.map(view),nextCursor:page.nextCursor};}const s=await storage.read();return {tasks:s.tasks.map(view).reverse(),nextCursor:s.archiveHead??null};},async detail(id){const t=await storage.getTask(id);return t?view(t):null;},control:async(id,b,sessionHash)=>{const r=await control(id,b);if(r){if(['cancel','pause'].includes(b.action)){const t=await storage.getTask(id);for(const step of t?.steps??[]){if(['codex_cli','claude_code'].includes(step.provider)&&adapter.cancelSubscriptionRunner)await adapter.cancelSubscriptionRunner(id+':'+step.id).catch(()=>false);if(step.provider==='codex'&&adapter.cancelCodex)await adapter.cancelCodex(id+':'+step.id).catch(()=>{});if(step.provider==='antigravity'&&adapter.cancelAntigravity){const ok=await adapter.cancelAntigravity(id+':'+step.id).catch(()=>false);if(!ok)await storage.tx(s=>{const task=s.tasks.find(t=>t.id===id);if(task)task.error='Antigravity uzak iptal doğrulanamadı; yeni görev başlatılmadı.';return null;});}}}start();if(sessionHash&&['retry','resume'].includes(b.action)){const receipt=randomBytes(32).toString('base64url');await storage.tx(s=>{const t=s.tasks.find(x=>x.id===id);if(t){t.receipts=(t.receipts??[]).filter(x=>x.exp>now()).slice(-4);t.receipts.push({digest:sha(receipt),sessionHash,exp:now()+48*3600000});}return null;});r.receipt=receipt;}}return r;},async settings(b){return storage.tx(s=>{if(b){for(const k of ['taskBudgetUsd','dailyBudgetUsd'])if(k in b){if(!boundedMoney(b[k]))return null;s.settings[k]=units(b[k])/1000000;}for(const [k,max]of [['maxTasks',4],['maxAgents',6]])if(k in b){if(!Number.isInteger(b[k])||b[k]<1||b[k]>max)return null;s.settings[k]=b[k];}}const d=budgetDay(s,now()),m=budgetMonth(s,now());return {...s.settings,dailySpentUsd:d.spent/1000000,dailyReservedUsd:d.reserved/1000000,monthlyBudgetUsd:monthlyCap()/1000000,monthlySpentUsd:m.spent/1000000,monthlyReservedUsd:m.reserved/1000000,monthlyLedgerComplete:m.known};});}};
}

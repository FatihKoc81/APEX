import { randomUUID } from "node:crypto";
import { db, event } from "./db.js";
import { commentIssue, ensureTaskPullRequest, mergeTaskPullRequests, pullRequestDiff, type MergeGate, type MergeResult, type TaskPullRequest } from "./github.js";
import { chat } from "./llm.js";
import { askAny, askWithTools, providerStatus, ToolLoopError, type ProviderName } from "./providers.js";
import { CEO, MANAGERS, SPECIALISTS, WORKERS, executorCandidates, parseLaneOrder, runAgent, selectSpecialists, type Agent, type AgentReply } from "./hierarchy.js";
import { deliverApks, type ApkLink } from "./apkbuild.js";
import { scheduleBackup } from "./taskstore.js";
import { sanitizeError } from "./logger.js";
import { repoRuleFor, type RepoRule } from "./repolanes.js";
import { issueRefFrom } from "./issuejobs.js";
import { connectorsPrompt } from "./connectors.js";
import { skillFor } from "./skills.js";

const MAX_TASK_ATTEMPTS = Number(process.env.MAX_TASK_ATTEMPTS || 3);

const MAX_STEPS = Number(process.env.MAX_STEPS_PER_TASK || 300);
const MAX_MINUTES = Number(process.env.MAX_TASK_MINUTES || 1080);
const sleep = (ms:number) => new Promise(r => setTimeout(r, ms));

type Checkpoint = { notes: string; transcript: string[]; prs?: TaskPullRequest[]; merges?: MergeResult[]; apks?: ApkLink[]; repos?: string[]; imageNote?: string };
type TaskAttachment = { name:string; mimeType:string; data:string };
// attachments: images the models see; uploads: raw files (ZIPs…) the executor can commit with upload_files.
function unpackInstruction(raw:string):{instruction:string;attachments:TaskAttachment[];uploads:TaskAttachment[]} {
  try {
    const parsed=JSON.parse(raw);
    if (parsed && typeof parsed.instruction === "string")
      return {instruction:parsed.instruction,attachments:Array.isArray(parsed.attachments)?parsed.attachments:[],uploads:Array.isArray(parsed.uploads)?parsed.uploads:[]};
  } catch {}
  return {instruction:raw,attachments:[],uploads:[]};
}
function readCheckpoint(raw:string|null):Checkpoint {
  if (!raw) return {notes:"",transcript:[]};
  try { const x=JSON.parse(raw); return {notes:String(x.notes||""),transcript:Array.isArray(x.transcript)?x.transcript:[],prs:Array.isArray(x.prs)?x.prs:[],merges:Array.isArray(x.merges)?x.merges:undefined,apks:Array.isArray(x.apks)?x.apks:undefined,repos:Array.isArray(x.repos)?x.repos:[]}; }
  catch { return {notes:raw,transcript:[]}; }
}
function saveCheckpoint(id:string,step:number,cp:Checkpoint) {
  db.prepare("UPDATE tasks SET step=?,result=?,updated_at=? WHERE id=?")
    .run(step,JSON.stringify(cp),new Date().toISOString(),id);
  scheduleBackup(id,0);
}
export const IMAGE_NOTE_PROMPT="Ekteki görsel(ler) bir yazılım görevinin referansı (örn. istenen ekran tasarımı). Türkçe, ayrıntılı ve " +
  "uygulanabilir şekilde tarif et: ekranın bölümleri yukarıdan aşağı, her öğenin yeri, boyutu, renkleri (yaklaşık hex), yazı metinleri " +
  "birebir, simgeler, köşe yuvarlaklıkları, boşluklar. Görmediğin şeyi uydurma; yorum ve öneri yazma.";
/** Appends a vision model's description of the attached images to the order (cached in the checkpoint). */
export async function withImageNote(taskId:string,instruction:string,attachments:TaskAttachment[],cp:Checkpoint):Promise<string> {
  const images=attachments.filter(a=>a.mimeType?.startsWith("image/")&&a.data);
  if(!images.length) return instruction;
  if(!cp.imageNote) {
    try {
      event(taskId,"vision","running","Eklenen görsel inceleniyor");
      cp.imageNote=(await askAny(IMAGE_NOTE_PROMPT,"Görev: "+instruction.slice(0,2000),images)).text.trim().slice(0,8000);
      event(taskId,"vision","ok","Görsel tarifi komuta zincirine eklendi");
    } catch(e:any) {
      event(taskId,"vision","warning","Görsel okunamadı: "+sanitizeError(e?.message??e));
      return instruction+"\n\n(Not: emre bir görsel eklendi ama okunamadı.)";
    }
  }
  return `${instruction}\n\nREFERANS GÖRSEL (sahibin emre eklediği resim; değişikliği buna göre yap):\n${cp.imageNote}`;
}

export function createTask(instruction:string,attachments:TaskAttachment[] = [],uploads:TaskAttachment[] = []) {
  const id=randomUUID(), now=new Date().toISOString();
  db.prepare("INSERT INTO tasks(id,instruction,status,created_at,updated_at) VALUES(?,?,?,?,?)")
    .run(id,JSON.stringify({instruction,attachments,uploads}),"queued",now,now);
  event(id,"queued","ok","Görev kuyruğa alındı; otomatik devam motoru başlatıldı");
  scheduleBackup(id,0);
  return id;
}
export function getTask(id:string) {
  const task=db.prepare("SELECT * FROM tasks WHERE id=?").get(id) as any;
  if(!task) return null;
  const cp=readCheckpoint(task.result);
  return {...task,result:cp.transcript.join("\n\n"),workingNotes:cp.notes,pullRequests:cp.prs??[],merges:cp.merges??null,apks:cp.apks??[],
    events:db.prepare("SELECT * FROM events WHERE task_id=? ORDER BY id").all(id)};
}
/** Owner said "birleştir": merge the PRs this task opened (checks must be green). */
export async function mergeTask(id:string,force=false):Promise<MergeResult[]|null> {
  const task=db.prepare("SELECT result FROM tasks WHERE id=?").get(id) as any;
  if(!task) return null;
  const prs=readCheckpoint(task.result).prs??[];
  const results=await mergeTaskPullRequests(id,prs,force);
  for(const r of results) event(id,"merge",r.merged?"ok":"warning",r.merged?`PR birleştirildi (sahip onayı${force?", kontrollere rağmen":""}): ${r.url}`:`PR birleştirilmedi: ${r.url} • ${r.reason}`);
  return results;
}
export const SHIP_LABEL = "apex-onaylı";
const CLAUDE_REVIEW_PROMPT =
  "Sen APEX'in Baş Yöneticisi ve son kod denetçisisin. Ücretsiz modellerin yazdığı bir pull request'i, sahibin emrine göre " +
  "inceliyorsun. Onay verirsen PR hemen main'e birleştirilir ve canlıya çıkar. Şunlara bak: emir gerçekten yerine getirilmiş mi, " +
  "kod derlenir ve çalışır görünüyor mu (sözdizimi, eksik import, yarım dosya, silinmiş kod), emirle ilgisiz veya bozucu değişiklik, " +
  "sır/anahtar sızıntısı. Kısa Türkçe gerekçe yaz; son satır tam olarak \"KARAR: ONAY\" ya da \"KARAR: RET\" olsun.";
const MAX_REVIEW_DIFF = 120_000;

const reviewProvider=()=>(process.env.APEX_REVIEW_PROVIDER?.trim().toLowerCase()||"kimi") as any;
const reviewLabel=()=>reviewProvider()==="kimi"?"Kimi":reviewProvider()==="anthropic"?"Claude":reviewProvider();
/** Ship must have approved (label) and Claude must say ONAY before APEX merges on its own. */
export function shipAndClaudeGate(order:string):MergeGate {
  return async pr => {
    if (!pr.labels.includes(SHIP_LABEL)) return { ok:false, reason:`APEX Ship onayı yok (“${SHIP_LABEL}” etiketi eksik)` };
    let diff:string;
    try { diff=await pullRequestDiff(pr.repo,pr.number); } catch(e) { return { ok:false, reason:errText(e) }; }
    const cut=diff.length>MAX_REVIEW_DIFF;
    try {
      // Owner 2026-12-12 ("Claude çok kredi harcıyor, Kimi olsun"): Kimi reviews; APEX_REVIEW_PROVIDER overrides.
      const r=await chat({ provider:reviewProvider(), strict:true, system:CLAUDE_REVIEW_PROMPT, maxTokens:900, timeoutMs:90_000, budgetMs:100_000,
        messages:[{ role:"user", content:`SAHİBİN EMRİ:\n${order}\n\nPR: ${pr.repo} #${pr.number} • ${pr.title}\n${pr.body.slice(0,2000)}\n\nFARK${cut?` (çok büyük, ilk ${MAX_REVIEW_DIFF} karakter)`:""}:\n${diff.slice(0,MAX_REVIEW_DIFF)}` }] });
      const verdict=/KARAR:\s*(ONAY|RET)/i.exec(r.reply)?.[1]?.toUpperCase();
      const why=r.reply.replace(/KARAR:\s*(ONAY|RET)\s*$/i,"").trim().slice(0,400);
      if (verdict==="ONAY") return { ok:true };
      return { ok:false, reason:`${reviewLabel()} onaylamadı: ${why||"karar yok"}` };
    } catch(e) {
      return { ok:false, reason:`${reviewLabel()} incelemesi yapılamadı: ${errText(e).slice(0,200)}` };
    }
  };
}

/**
 * Owner decisions 2026-11-27: "Direkt birleştirsin" + "Kod yazmayı onlar yapsa da, ship kontrol etsin. Claude tamam derse
 * birleştirsin Apex." When a task completes, each PR it opened is merged without asking once (1) its checks are green,
 * (2) APEX Ship labelled it apex-onaylı and (3) Claude (anthropic, strict) answers KARAR: ONAY on the diff. Waits for
 * running checks up to APEX_AUTO_MERGE_WAIT_MIN (30); anything else is not merged and the app shows why — the owner's
 * "birleştir"/"yap" still merges it by hand. APEX_AUTO_MERGE=false brings back the "Birleştireyim mi?" question.
 */
export async function autoMergeTask(id:string,opts:{firstDelayMs?:number;waitMs?:number;pollMs?:number;gate?:MergeGate}={}):Promise<MergeResult[]> {
  const row=db.prepare("SELECT instruction,result FROM tasks WHERE id=?").get(id) as any;
  const cp=readCheckpoint(row?.result??null);
  const prs=cp.prs??[];
  if(!prs.length || process.env.APEX_AUTO_MERGE==="false") return [];
  const gate=opts.gate??shipAndClaudeGate(unpackInstruction(row.instruction).instruction);
  const firstDelay=opts.firstDelayMs??60_000, wait=opts.waitMs??Number(process.env.APEX_AUTO_MERGE_WAIT_MIN||30)*60_000, poll=opts.pollMs??20_000;
  event(id,"merge","running","Görev bitti; testler, APEX Ship ve Kimi onayı bekleniyor");
  await sleep(firstDelay); // let CI and Ship register before the first look
  const deadline=Date.now()+wait;
  const isWaiting=(r:MergeResult)=>!r.merged && /çalışıyor|Ship onayı yok/.test(r.reason||"");
  let results=await mergeTaskPullRequests(id,prs,false,gate);
  while(results.some(isWaiting) && Date.now()<deadline) { await sleep(poll); results=await mergeTaskPullRequests(id,prs,false,gate); }
  for(const r of results) event(id,"merge",r.merged?"ok":"warning",r.merged?`PR otomatik birleştirildi (Ship + Kimi onayı): ${r.url}`:`PR birleştirilmedi: ${r.url} • ${r.reason}`);
  cp.merges=results;
  db.prepare("UPDATE tasks SET result=?,updated_at=? WHERE id=?").run(JSON.stringify(cp),new Date().toISOString(),id);
  return results;
}
/** Owner 2026-12-12: after the code is in, wait for each changed repo's build and give the app the new APK. */
export async function deliverTaskApks(id:string,since:number,deliver=deliverApks):Promise<ApkLink[]> {
  if(process.env.APEX_TASK_APK==="false") return [];
  const row=db.prepare("SELECT instruction,result FROM tasks WHERE id=?").get(id) as any;
  const cp=readCheckpoint(row?.result??null);
  // Merged PR or a repo this task created → its default branch; a PR that did not merge → its task branch.
  const merged=new Set((cp.merges??[]).filter(m=>m.merged).map(m=>`${m.repo}#${m.number}`));
  const targets=[...(cp.repos??[]).map(repo=>({repo})),...(cp.prs??[]).map(p=>merged.has(`${p.repo}#${p.number}`)?{repo:p.repo}:{repo:p.repo,branch:p.branch})];
  if(!targets.length) return [];
  event(id,"apk","running",`Derleme bekleniyor: ${[...new Set(targets.map(t=>t.repo))].join(", ")}`);
  const apks=await deliver(targets,since,(ok,text)=>event(id,"apk",ok?"ok":"warning",text));
  cp.apks=apks;
  db.prepare("UPDATE tasks SET result=?,updated_at=? WHERE id=?").run(JSON.stringify(cp),new Date().toISOString(),id);
  return apks;
}
export function isCancelled(id:string) {
  return (db.prepare("SELECT status FROM tasks WHERE id=?").get(id) as any)?.status==="cancelled";
}

export function setTaskControl(id:string, action:"pause"|"resume"|"cancel") {
  const row=db.prepare("SELECT id,status FROM tasks WHERE id=?").get(id) as any;
  if(!row) return false;
  if(action==="cancel") db.prepare("UPDATE tasks SET status='cancelled',paused=0,updated_at=? WHERE id=?").run(new Date().toISOString(),id);
  else db.prepare("UPDATE tasks SET paused=?,status=?,updated_at=? WHERE id=?")
    .run(action==="pause"?1:0,action==="pause"?"paused":"queued",new Date().toISOString(),id);
  event(id,action,"ok",`Görev ${action==="pause"?"duraklatıldı":action==="resume"?"devam kuyruğuna alındı":"iptal edildi"}`);
  return true;
}

const manager=(id:string)=>MANAGERS.find(m=>m.id===id)!;
const workersOf=(id:string)=>WORKERS.filter(w=>w.parent===id).map(w=>w.title).join(", ");
const errText=(e:unknown)=>e instanceof Error?e.message:String(e);
// Shows why the first lane was skipped (e.g. "kimi: 401 …"), so a failing Kimi is visible in the app.
const fallbackNote=(r:AgentReply)=>r.fallbackUsed?` (${(r.skipped??[]).map(e=>e.slice(0,90)).join("; ")||"kota/hata"} → ${r.provider} devraldı)`:"";

/** Run agents in parallel; failures are reported but never stop the turn. */
async function runParallel(taskId:string,step:number,cp:Checkpoint,stage:string,jobs:{agent:Agent;system:string;prompt:string;offset?:number}[],configured:ProviderName[]) {
  const settled=await Promise.allSettled(jobs.map(j=>runAgent(j.agent,j.system,j.prompt,{configured,offset:j.offset})));
  const briefs:string[]=[];
  settled.forEach((r,i)=>{
    const a=jobs[i].agent, tier=`${a.tier}. Kademe`;
    if(r.status==="fulfilled") {
      briefs.push(`[${tier} • ${a.title} • ${r.value.provider}]\n${r.value.text}`);
      cp.transcript.push(`TUR ${step} • ${tier.toUpperCase()} • ${a.title.toLocaleUpperCase("tr")} (${r.value.provider})\n${r.value.text}`);
      event(taskId,stage,"ok",`${tier} • ${a.title} raporunu sundu${fallbackNote(r.value)}`,r.value.provider);
    } else {
      briefs.push(`[${tier} • ${a.title}] bu tur çalışamadı: ${errText(r.reason)}`);
      event(taskId,stage,"warning",`${tier} • ${a.title} bu tur çalışamadı; görev devam ediyor: ${errText(r.reason)}`);
    }
  });
  return briefs;
}

// Repos created per task (kept in memory across turns; a restart only makes later writes safer: PR instead of main).
const createdRepos=new Map<string,Set<string>>();

/** Repo-rule task ended (complete or turn limit): make sure its branch has a PR; the owner merges it. */
export async function finishRepoTask(id:string,rule:RepoRule,order:string,cp:Checkpoint,ensure=ensureTaskPullRequest,notify=commentIssue):Promise<TaskPullRequest|null> {
  // Owner 2026-12-17: a job that came from a GitHub issue gets "Closes #N" in its PR and the PR link on the issue.
  const issue=issueRefFrom(order);
  const sameRepo=issue&&issue.repo.split("/").pop()!.toLowerCase()===rule.repo.toLowerCase();
  try {
    const title=`APEX: ${order.replace(/\(APEX-ISSUE [^)]*\)/,"").replace(/\s+/g," ").trim().slice(0,80)}`;
    const pr=await ensure(rule.repo,rule.branch,title,id,sameRepo?issue!.number:undefined);
    if(!pr) {
      event(id,"pull_request","warning",`${rule.repo}: ${rule.branch} dalında yeni değişiklik yok; PR açılmadı`);
      if(issue) await notify(issue.repo,issue.number,`APEX görevi \`${id}\` bitti ama \`${rule.branch}\` dalında değişiklik yok; PR açılmadı.`).catch(()=>undefined);
      return null;
    }
    if(issue&&!cp.prs?.some(x=>x.repo===pr.repo&&x.number===pr.number))
      await notify(issue.repo,issue.number,`PR hazır: ${pr.url} (dal \`${pr.branch}\`). Birleştirme kararı sahibindir.`).catch(e=>event(id,"pull_request","warning",`Issue yorumu yazılamadı: ${errText(e)}`));
    cp.prs??=[]; if(!cp.prs.some(x=>x.repo===pr.repo&&x.number===pr.number)) cp.prs.push(pr);
    db.prepare("UPDATE tasks SET result=?,updated_at=? WHERE id=?").run(JSON.stringify(cp),new Date().toISOString(),id);
    event(id,"pull_request","ok",`PR hazır, birleştirme kararı sende: ${pr.url}`);
    return pr;
  } catch(e) { event(id,"pull_request","warning",`${rule.repo} PR açılamadı: ${errText(e)}`); return null; }
}

export type TurnResult = { decision:string; status:"CONTINUE"|"COMPLETE"|"BLOCKED" };

function defaultLane(env:string,fallback:ProviderName):ProviderName|undefined {
  const v=(process.env[env]??fallback).trim().toLowerCase();
  return v&&v!=="none"?v as ProviderName:undefined;
}
/**
 * One turn of the APEX command structure:
 *  1. Claude (CEO) analyses the order, plans it and names the specialist team.
 *  2. Tier 1 managers (GPT analysis, System) and the chosen tier 2 specialists brief in parallel.
 *  3. The Software manager executes with GitHub tools (tier 3: code writing, bug fixing).
 *  4. Gemini, Quality and Security managers audit the result (tier 3: review, tests, verification).
 *  5. Claude takes the final decision: CONTINUE, COMPLETE or BLOCKED.
 */
export async function runHierarchyTurn(taskId:string,instruction:string,cp:Checkpoint,step:number,configured:ProviderName[],uploads:TaskAttachment[]=[]):Promise<TurnResult> {
  const history=cp.transcript.slice(-6).join("\n\n").slice(-18000)||"(Yok)";
  const context=`KULLANICININ DEĞİŞMEZ ANA EMRİ:\n${instruction}\n\nÖNCEKİ ÇALIŞMA NOTLARI:\n${cp.notes||"(İlk tur)"}`;
  const honesty="Yapmadığın işlemi yapılmış gibi söyleme; varsayımlarını belirt; ana emrin dışına çıkma.";
  // Owner 2026-12-12: a task was BLOCKED for "ücretli işlem onayı" although the owner already approved these.
  const approved="SAHİBİN KALICI ONAYLARI: Kimi, Amazon Ergo, OpenAI ve Claude modellerini kullanmak onaylıdır (ücretli sayılmaz, onay sorma). Sahibin kendi GitHub depolarında (APEX, ARENA, RESET-NIGHT, F-SPEED, F-TRADE, DERBI, IPTV-PLAYER, NOVA, Katip, VIDEO-OTOMASYON) dosya okumak, değiştirmek, dal ve PR açmak onaylıdır. Yalnızca gerçek para harcayan bir satın alma/abonelik ya da eksik bir şifre/anahtar insan onayı gerektirir.";
  // Owner 2026-12-12: "Görevi Kimi yönetsin. Ergoya yazdırsın kodu" → those lanes first; otherwise free lanes first.
  // Owner 2026-12-12 (later): "Kimi alsın bütün emirlerimi, Ergoya yazdırsın kodu … onu seçmesem ve belirtmesem bile."
  // So Kimi leads and Ergo writes the code by default; a lane named in the order still wins. Free lanes stay as fallback.
  const named=parseLaneOrder(instruction);
  // Owner 2026-12-17: F-SPEED orders are coded by ChatGPT (repolanes.ts) on a feature/… or fix/… branch + PR.
  const rule=repoRuleFor(taskId,instruction);
  const lanes={ceo:named.ceo??defaultLane("APEX_DEFAULT_CEO","kimi"),exec:named.exec??rule?.exec??defaultLane("APEX_DEFAULT_EXECUTOR","amazon_ergo")};
  if(step===1) event(taskId,"assign","ok",`${named.ceo||named.exec?"Sahibin seçimi":rule?`${rule.repo} kuralı`:"Varsayılan"}: yönetici ${lanes.ceo??"ücretsiz"}, kodu yazan ${lanes.exec??"ücretsiz"}${rule?` • dal ${rule.branch}`:""}`);

  // 1. CEO plan
  const specialistList=SPECIALISTS.map(a=>`${a.id} (${a.title})`).join(", ");
  const plan=await runAgent(CEO,
    `Sen APEX'in Baş Yöneticisi (CEO) Kimi'sin ve en üst otoritesin. Kullanıcı emrini analiz et, küçük ve bağımlılıkları belli iş paketlerine böl (en fazla 8). Her paket için sorumlu genel müdürü (GPT, Muse, Yazılım, Sistem, Kalite, Güvenlik), kabul ölçütünü ve riski yaz. Ücretli bir işlem (ödeme, ücretli servis, ücretli API) gerekiyorsa bunu açıkça "ONAY GEREKLİ" diye işaretle. ${approved} ${connectorsPrompt()} ${skillFor(instruction)?.instructions??""} ${honesty}\nSon satıra görevlendirdiğin 2. kademe uzmanları tam olarak şu biçimde yaz: "EKİP: id1, id2" (en fazla 3). Uzmanlar: ${specialistList}.`,
    `${context}\n\nSON TUR KAYITLARI:\n${history}`,{configured,prefer:lanes.ceo?[lanes.ceo]:undefined});
  cp.transcript.push(`TUR ${step} • CEO PLANI (${plan.provider})\n${plan.text}`);
  event(taskId,"ceo_plan","ok",`Baş Yönetici görevi analiz etti ve planladı${fallbackNote(plan)}`,plan.provider);

  // 2. Tier 1 analysis + tier 2 specialists
  const team=selectSpecialists(instruction,plan.text);
  event(taskId,"assign","ok",`Görevlendirme: ${team.map(a=>a.title).join(", ")}`);
  const briefs=await runParallel(taskId,step,cp,"manager_brief",[
    {agent:manager("gpt"),system:`Sen APEX 1. kademe ${manager("gpt").title}sin. Görevin: ${manager("gpt").duty} CEO planını mantık ve çözüm açısından analiz et; eksik veya çelişkili adımları düzelt, somut uygulama sırası öner. ${honesty}`,prompt:`${context}\n\nCEO PLANI:\n${plan.text}`},
    {agent:manager("sistem"),system:`Sen APEX 1. kademe ${manager("sistem").title}sün. Görevin: ${manager("sistem").duty} Planın sunucu, API ve entegrasyon etkilerini değerlendir. ${honesty}`,prompt:`${context}\n\nCEO PLANI:\n${plan.text}`},
    ...team.map((a,i)=>({agent:a,offset:i+2,system:`Sen APEX 2. kademe uzman yöneticisisin: ${a.title}. Uzmanlığın: ${a.duty} CEO planındaki sana düşen paketleri somut, dosya düzeyinde adımlara çevir ve alt ajanlara (${workersOf("yazilim")}) iş dağıt. ${honesty}`,prompt:`${context}\n\nCEO PLANI:\n${plan.text}`})),
  ],configured);

  // 3. Execution with GitHub tools (Software manager, tier 3 workers)
  const execPrompt=`${context}\n\nCEO PLANI:\n${plan.text}\n\nYÖNETİCİ VE UZMAN RAPORLARI:\n${briefs.join("\n\n")}\n\nPlanı ve raporları kullanarak gerçek uygulamayı yap; sadece rapor yazıp bırakma. Görev bitmediyse sonraki tur için açık not bırak. Harici erişim veya ücretli işlem gerekiyorsa yapma, açıkça belirt.`;
  const ruleNote=rule?` BU GÖREVİN KURALI: ${rule.repo} deposundaki bütün değişiklikler "${rule.branch}" dalına gider (araçlar bunu kendiliğinden yapar), main'e asla yazılmaz. İş bitince open_pull_request ile repo "${rule.repo}" için PR aç; bu PR otomatik birleştirilmez, birleştirmeyi sahip yapar. İşi tek turda olabildiğince bitir; görev en fazla ${rule.maxTurns} tur sürer.`:"";
  const uploadNote=uploads.length?` Kullanıcı bu emre dosya ekledi (${uploads.map(u=>u.name).join(", ")}); depoya koymak için upload_files aracını kullan.`:"";
  const execSystem=`Sen APEX 1. kademe Yazılım Müdürüsün ve çalışan ajanları (${workersOf("yazilim")}) yönetiyorsun. GitHub araçların: create_repo, list_files, read_file, edit_file, write_files, upload_files, open_pull_request, dispatch_workflow. MEVCUT bir dosyayı değiştirirken asla write_files ile baştan yazma: önce read_file ile ilgili satırları bul (büyük dosyalar parça parça gelir; arama için start_line/end_line), sonra edit_file ile yalnızca o parçayı değiştir. İlgisiz dosya, test veya klasör uydurma. KURALLAR: (1) Kullanıcı yeni bir uygulama, site veya proje isterse onu KENDİ YENİ DEPOSUNDA yap: önce create_repo ile kısa, küçük harfli, tireli bir ad ver (örn. "hava-durumu-app"), sonra write_files ile çalışan, eksiksiz dosyaları tek seferde yaz (README.md'de nasıl çalıştırılacağını anlat; Android uygulamasıysa Gradle projesi ve APK üreten bir .github/workflows/android.yml ekle). (2) Kullanıcı "kendini güncelle", "APEX'i geliştir/düzelt" derse ya da başka depo adı vermeden APEX'in kendi ekranından, ana sayfasından, butonlarından, menüsünden veya başlığından (ör. sağ üstteki V ve D) söz ederse depo "APEX" olur; Android arayüzü android/app/src/main/java/com/apex/app/ altında (MainActivity.kt, VideoScreen.kt, DubScreen.kt), sunucu server/src/ altındadır. Önce list_files/read_file ile ilgili kodu bul, değişikliği KENDİN yap; kullanıcıya "şunu yapın" diye talimat verme. APEX'te ve kullanıcının MEVCUT projelerinde (ör. VIDEO-OTOMASYON) değişiklikler görev dalına gider, main'e asla yazılmaz; bitince open_pull_request (repo adıyla) ile PR aç; görev tamamlanınca APEX Ship ve Claude incelemesinden geçerse PR otomatik birleştirilir, o yüzden yalnızca çalışan, eksiksiz kod yaz. Yalnızca bu görevde create_repo ile açtığın yeni depoya doğrudan yazılır. APEX'te çok dosyalı veya test gerektiren işleri dispatch_workflow ile "opencode-task.yml" (inputs {"prompt": "<ayrıntılı Türkçe görev>", "task_id": "${taskId}"}) OpenCode ajanına da verebilirsin. (3) Kullanıcının mevcut depoları (sahip FatihKoc81): APEX, ARENA, RESET-NIGHT, F-SPEED, F-TRADE, DERBI, IPTV-PLAYER, NOVA, Katip, VIDEO-OTOMASYON. Emirde bunlardan biri geçerse (ör. "Arena'daki tank oyunu" → ARENA) önce o depoda list_files ile ilgili dosyaları bul, read_file ile oku ve değişikliği yap; kullanıcıya hangi motoru kullandığını sorma, kodu paylaşmasını isteme, öneri listesi yazma. (4) Sır, şifre, API anahtarı veya .env dosyası asla yazma. Her yazmadan sonra araç sonucunu kontrol et; depo ve PR bağlantılarını notlarına yaz.${ruleNote}${uploadNote} ${connectorsPrompt()} ${skillFor(instruction)?.instructions??""} ${honesty}`;
  // Remembered across executor providers in this turn, so a repo created here keeps direct writes.
  const toolCtx={taskId,uploads,branch:rule?.branch,createdRepos:createdRepos.get(taskId) ?? new Set<string>(),
    // PRs the task opens are kept with the task so the owner can say "birleştir" in the app.
    onPullRequest:(pr:TaskPullRequest)=>{ cp.prs??=[]; if(!cp.prs.some(x=>x.repo===pr.repo&&x.number===pr.number)) cp.prs.push(pr); }};
  const repoSeen=(r:string)=>{ cp.repos??=[]; if(!cp.repos.includes(r)) cp.repos.push(r); };
  createdRepos.set(taskId,toolCtx.createdRepos);
  let execution="", execProvider:ProviderName|undefined;
  const execErrors:string[]=[];
  for(const provider of executorCandidates(configured,lanes.exec?[lanes.exec]:[])) {
    try { execution=await askWithTools(execSystem,execPrompt,provider,toolCtx); execProvider=provider; break; }
    catch(e) {
      execErrors.push(`${provider}: ${errText(e)}`);
      event(taskId,"execution","warning",`Yazılım Müdürü ${provider} ile çalışamadı: ${errText(e)}`,provider);
      // Never replay writes on another model: the next turn continues from the notes.
      if(e instanceof ToolLoopError && e.toolsExecuted) break;
    }
  }
  for(const r of toolCtx.createdRepos) repoSeen(r);
  if(!execProvider) execution=`(Bu tur yürütme yapılamadı: ${execErrors.join("; ")||"araç çağırabilen sağlayıcı yok"})`;
  else event(taskId,"execution","ok",`Yazılım Müdürü ve çalışan ajanlar uygulamayı yürüttü`,execProvider);
  cp.transcript.push(`TUR ${step} • 1. KADEME • YAZILIM MÜDÜRÜ (${execProvider??"yok"})\n${execution}`);

  // 4. Audit
  const auditPrompt=`${context}\n\nCEO PLANI:\n${plan.text}\n\nYÜRÜTME ÇIKTISI:\n${execution}`;
  const audits=await runParallel(taskId,step,cp,"audit",[
    {agent:manager("gemini"),system:`Sen APEX 1. kademe ${manager("gemini").title}sin. Görevin: ${manager("gemini").duty} Alt ajanların: ${workersOf("gemini")}. Yürütme çıktısını kullanıcı emrine göre doğrula; somut eksikleri ve sonraki adımı raporla. Gerçekten bitmediyse tamamlandı deme. ${honesty}`,prompt:auditPrompt},
    {agent:manager("kalite"),system:`Sen APEX 1. kademe Kalite Müdürüsün. Görevin: ${manager("kalite").duty} Alt ajanların: ${workersOf("kalite")}. Hataları, eksik testleri ve performans risklerini bul. ${honesty}`,prompt:auditPrompt,offset:3},
    {agent:manager("guvenlik"),system:`Sen APEX 1. kademe Güvenlik Müdürüsün. Görevin: ${manager("guvenlik").duty} Sırlar, izinler, dış erişim ve ücretli işlem risklerini değerlendir. ${honesty}`,prompt:auditPrompt,offset:5},
  ],configured);

  // 5. CEO decision
  const decision=await runAgent(CEO,
    "Sen APEX'in Baş Yöneticisi (CEO) Kimi'sin ve nihai karar sende. Kademelerden gelen raporları denetle. Erken tamamlandı deme. Ücretli bir işlem kullanıcı onayı olmadan yapılamaz; böyle bir adım gerekiyorsa BLOCKED seç. "+approved+" BLOCKED seçersen ilk satırda nedenini tek cümleyle 'NEDEN: …' diye yaz (ör. hangi araç hangi hatayı verdi).",
    `${context}\n\nCEO PLANI:\n${plan.text}\n\nYÜRÜTME (${execProvider??"yok"}):\n${execution}\n\nDENETİM RAPORLARI:\n${audits.join("\n\n")}\n\nBir sonraki tur için kısa çalışma notlarını güncelle. Tüm isteklerin gerçekten tamamlanıp kontrol edildiğine dair kanıt yoksa TASK_STATUS: CONTINUE yaz. Dış erişim, insan kararı veya ücretli işlem onayı olmadan ilerlemek mümkün değilse TASK_STATUS: BLOCKED yaz. Yalnızca tüm iş tamam ve doğrulanmışsa TASK_STATUS: COMPLETE yaz. Son satırda durum etiketini yaz.`,{configured,prefer:lanes.ceo?[lanes.ceo]:undefined});
  cp.notes=decision.text;
  cp.transcript.push(`TUR ${step} • CEO KARARI (${decision.provider})\n${decision.text}`);
  event(taskId,"ceo_decision","ok",`Baş Yönetici turu denetledi ve kararını verdi${fallbackNote(decision)}`,decision.provider);
  const status=/TASK_STATUS:\s*BLOCKED/i.test(decision.text)?"BLOCKED":/TASK_STATUS:\s*COMPLETE/i.test(decision.text)?"COMPLETE":"CONTINUE";
  return {decision:decision.text,status};
}

// Owner 2026-12-12: "Arena'daki tank oyununu güzelleştir" fell into the fast path and came back as advice.
export const hasExecutionIntent = (t:string) => /(yap|yaz|kod|uygula|geliştir|güzelleştir|iyileştir|gerçekçi|tamamla|bitir|yerine getir|oyun|arena|reset|f-?speed|derbi|nova|katip|düzelt|kodla|oluştur|kur|entegre|yayınla|derle|build|deploy|commit|push|apk|repo|github|otomatikleştir|tasarla|değiştir|kaldır|sil|taşı|ekle|güncelle|yerleştir|düzenle)/i.test(t);

/** The CEO's own reason for BLOCKED, shown in the app instead of a generic line. */
export function blockedReason(decision:string):string {
  const lines=decision.split("\n").map(l=>l.replace(/[*#>`]/g,"").trim()).filter(l=>l&&!/TASK_STATUS/i.test(l));
  const why=lines.find(l=>/^NEDEN\s*:/i.test(l))?.replace(/^NEDEN\s*:\s*/i,"") ?? lines.find(l=>/onay|erişim|izin|token|github|hata|yetki|anahtar/i.test(l)) ?? lines[0] ?? "";
  return why ? `Görev durdu: ${why.slice(0,300)}` : "İnsan onayı, ücretli işlem onayı veya harici erişim gerekiyor. Ayrıntı görev kaydında.";
}

let busy=false;
export async function workerLoop() {
  if(busy) return; busy=true;
  try {
    while(true) {
      const task=db.prepare("SELECT * FROM tasks WHERE status IN ('queued','running') AND paused=0 ORDER BY created_at LIMIT 1").get() as any;
      if(!task) { await sleep(1500); continue; }
      const started=Date.now();
      let step=Number(task.step||0);
      const cp=readCheckpoint(task.result);
      const taskInput=unpackInstruction(task.instruction);
      db.prepare("UPDATE tasks SET status='running',updated_at=? WHERE id=?").run(new Date().toISOString(),task.id);
      event(task.id,"orchestrator","running","Baş Yönetici (Kimi) görevi devraldı; komuta zinciri hazırlanıyor");
      try {
        const configured=providerStatus().filter(x=>x.configured).map(x=>x.provider as ProviderName);
        if(!configured.length) throw new Error("Sunucuda yapılandırılmış yapay zekâ sağlayıcısı yok");
        // Fast path: ordinary questions bypass the multi-agent execution loop.
        const executionIntent = hasExecutionIntent(taskInput.instruction);
        if (!executionIntent) {
          step = 1;
          event(task.id,"fast_chat","running","Hızlı yanıt için yapay zekâ bağlantısı kuruluyor");
          const fast=await askAny("Sen APEX'sin. Kullanıcıya Türkçe, açık, doğrudan ve hızlı yanıt ver. Basit sorularda gereksiz ajan planlaması yapma. Bilmediğin şeyi uydurma.",taskInput.instruction,taskInput.attachments);
          const answer=fast.text;
          cp.transcript.push("APEX YANITI: "+answer);
          saveCheckpoint(task.id,step,cp);
          if(isCancelled(task.id)) continue;
          db.prepare("UPDATE tasks SET status='completed',error=NULL,updated_at=? WHERE id=?").run(new Date().toISOString(),task.id);
          event(task.id,"fast_chat","ok","Yanıt hazır; çoklu ajan döngüsü atlandı");
          continue;
        }
        if(!executorCandidates(configured).length) {
          db.prepare("UPDATE tasks SET status='blocked',error=?,updated_at=? WHERE id=?").run("Çok adımlı görev için araç çağırabilen bir ücretsiz sağlayıcı gerekli (GROQ_API_KEY, DEEPSEEK_API_KEY, OPENAI_API_KEY, OPENROUTER_API_KEY veya GEMINI_API_KEY).",new Date().toISOString(),task.id);
          event(task.id,"blocked","warning","Yazılım Müdürü için araç çağırabilen sağlayıcı yok");
          continue;
        }
        // Owner 2026-12-15 ("Apex'i bu şekilde güncelle" + photo → "referans resim belirtilmedi"): only the fast path saw
        // images; the command chain gets a detailed description of every attached picture once per task.
        const instruction=await withImageNote(task.id,taskInput.instruction,taskInput.attachments,cp);
        const rule=repoRuleFor(task.id,instruction);
        const maxSteps=rule?Math.min(MAX_STEPS,rule.maxTurns):MAX_STEPS;
        let terminal=false;
        while(!terminal && step<maxSteps) {
          let state=db.prepare("SELECT status,paused FROM tasks WHERE id=?").get(task.id) as any;
          while(state?.paused && state.status==="paused") { await sleep(1000); state=db.prepare("SELECT status,paused FROM tasks WHERE id=?").get(task.id) as any; }
          if(!state || ["cancelled","completed","blocked","failed"].includes(state.status)) { terminal=true; break; }
          if((Date.now()-started)/60000>MAX_MINUTES) throw new Error("Güvenli çalışma süresi sınırına ulaşıldı; kayıt korundu.");
          step++;
          event(task.id,"iteration","running",`Komuta zinciri çalışıyor • tur ${step}/${maxSteps}`);
          const turn=await runHierarchyTurn(task.id,instruction,cp,step,configured,taskInput.uploads);
          saveCheckpoint(task.id,step,cp);
          // Stopped from the app (■) while this turn ran: keep it cancelled, never complete or auto-merge it.
          if(isCancelled(task.id)) { terminal=true; break; }
          if(turn.status==="BLOCKED") {
            db.prepare("UPDATE tasks SET status='blocked',error=?,updated_at=? WHERE id=?").run(blockedReason(turn.decision),new Date().toISOString(),task.id);
            event(task.id,"blocked","warning","Görev erişim/izin bekliyor"); terminal=true;
          } else if(turn.status==="COMPLETE") {
            if(rule) await finishRepoTask(task.id,rule,taskInput.instruction,cp);
            if(!rule || rule.autoMerge) { try { await autoMergeTask(task.id); } catch(e) { event(task.id,"merge","warning",`Otomatik birleştirme yapılamadı: ${errText(e)}`); } }
            try { await deliverTaskApks(task.id,Date.parse(task.created_at)||started); } catch(e) { event(task.id,"apk","warning",`APK alınamadı: ${errText(e)}`); }
            db.prepare("UPDATE tasks SET status='completed',error=NULL,updated_at=? WHERE id=?").run(new Date().toISOString(),task.id);
            event(task.id,"completion","ok","Kademeli denetimden sonra Baş Yönetici görevi tamamlandı olarak işaretledi"); terminal=true;
          } else {
            event(task.id,"continue","running","Baş Yönetici yeni tur başlatıyor");
            await sleep(1200);
          }
        }
        if(!terminal) {
          if(rule) await finishRepoTask(task.id,rule,taskInput.instruction,cp);
          db.prepare("UPDATE tasks SET status='paused',error=?,updated_at=? WHERE id=?").run(`Otomatik güvenlik sınırı (${maxSteps} tur) doldu. Kayıt korundu; devam ettirilebilir.`,new Date().toISOString(),task.id);
          event(task.id,"checkpoint_limit","warning","Tur sınırında güvenli duraklatma; çalışma notları saklandı");
        }
      } catch(e:any) {
        const message=e.message||String(e);
        if(isCancelled(task.id)) continue;
        const attempts=Number(task.attempts||0)+1;
        if(attempts>=MAX_TASK_ATTEMPTS) {
          db.prepare("UPDATE tasks SET status='failed',attempts=?,error=?,updated_at=? WHERE id=?").run(attempts,message,new Date().toISOString(),task.id);
          event(task.id,"failed","error",`Görev ${attempts} denemeden sonra durduruldu: ${message}`);
        } else {
          db.prepare("UPDATE tasks SET status='queued',attempts=?,error=?,updated_at=? WHERE id=?").run(attempts,message,new Date().toISOString(),task.id);
          event(task.id,"retry","warning",`Geçici hata (${attempts}/${MAX_TASK_ATTEMPTS}); görev yeniden denenecek: ${message}`);
          await sleep(5000);
        }
      }
    }
  } finally { busy=false; }
}

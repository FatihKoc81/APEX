import { randomUUID } from "node:crypto";
import { db, event } from "./db.js";
import { askProvider, askOpenRouterWithTools, providerStatus, type ProviderName } from "./providers.js";

const MAX_STEPS = Number(process.env.MAX_STEPS_PER_TASK || 50);
const MAX_MINUTES = Number(process.env.MAX_TASK_MINUTES || 180);
const sleep = (ms:number) => new Promise(r => setTimeout(r, ms));

type Checkpoint = { notes: string; transcript: string[] };
type TaskAttachment = { name:string; mimeType:string; data:string };
function unpackInstruction(raw:string):{instruction:string;attachments:TaskAttachment[]} {
  try {
    const parsed=JSON.parse(raw);
    if (parsed && typeof parsed.instruction === "string")
      return {instruction:parsed.instruction,attachments:Array.isArray(parsed.attachments)?parsed.attachments:[]};
  } catch {}
  return {instruction:raw,attachments:[]};
}
function readCheckpoint(raw:string|null):Checkpoint {
  if (!raw) return {notes:"",transcript:[]};
  try { const x=JSON.parse(raw); return {notes:String(x.notes||""),transcript:Array.isArray(x.transcript)?x.transcript:[]}; }
  catch { return {notes:raw,transcript:[]}; }
}
function saveCheckpoint(id:string,step:number,cp:Checkpoint) {
  db.prepare("UPDATE tasks SET step=?,result=?,updated_at=? WHERE id=?")
    .run(step,JSON.stringify(cp),new Date().toISOString(),id);
}
export function createTask(instruction:string,attachments:TaskAttachment[] = []) {
  const id=randomUUID(), now=new Date().toISOString();
  db.prepare("INSERT INTO tasks(id,instruction,status,created_at,updated_at) VALUES(?,?,?,?,?)")
    .run(id,JSON.stringify({instruction,attachments}),"queued",now,now);
  event(id,"queued","ok","Görev kuyruğa alındı; otomatik devam motoru başlatıldı");
  return id;
}
export function getTask(id:string) {
  const task=db.prepare("SELECT * FROM tasks WHERE id=?").get(id) as any;
  if(!task) return null;
  const cp=readCheckpoint(task.result);
  return {...task,result:cp.transcript.join("\n\n"),workingNotes:cp.notes,
    events:db.prepare("SELECT * FROM events WHERE task_id=? ORDER BY id").all(id)};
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
      event(task.id,"orchestrator","running","Ücretsiz sağlayıcılarla otomatik devam döngüsü başlatıldı; FreeLLMAPI kalite denetimini yürütüyor");
      try {
        const configured=providerStatus().filter(x=>x.configured).map(x=>x.provider as ProviderName);
        if (taskInput.attachments.length) {
          event(task.id,"vision","running","Eklenen görsel ücretsiz sağlayıcı üzerinden analiz ediliyor");
          let answer:string;
          try {
            answer=(await askProvider("freellmapi","Sen APEX'sin. Kullanıcının eklediği görselleri dikkatle incele. Görseldeki nesne, yazı ve ayrıntılar hakkında Türkçe, açık ve doğru yanıt ver. Görmediğin ayrıntıyı uydurma.",taskInput.instruction,taskInput.attachments)).text;
          } catch (primaryError:any) {
            event(task.id,"vision","warning","FreeLLMAPI görsel analizi kullanılamadı; ücretsiz OpenRouter deneniyor: "+(primaryError.message||primaryError));
            answer=(await askProvider("openrouter","Sen APEX'sin. Kullanıcının eklediği görselleri dikkatle incele. Görseldeki nesne, yazı ve ayrıntılar hakkında Türkçe, açık ve doğru yanıt ver. Görmediğin ayrıntıyı uydurma.",taskInput.instruction,taskInput.attachments)).text;
          }
          cp.transcript.push("APEX GÖRSEL YANITI: "+answer);
          saveCheckpoint(task.id,step,cp);
          db.prepare("UPDATE tasks SET status='completed',error=NULL,updated_at=? WHERE id=?").run(new Date().toISOString(),task.id);
          event(task.id,"vision","ok","Görsel incelendi ve yanıt hazır");
          continue;
        }
        const executionIntent = /\b(yap|uygula|geliştir|düzelt|kodla|kod yaz|oluştur|kur|entegre|yayınla|derle|build|deploy|commit|push|apk|repo|github|otomatikleştir|tasarla|değiştir|çalıştır|çalışır hale getir|çalışan hale getir|tamir et|onar|hazırla|sunucu)\b/i.test(taskInput.instruction);
        if (!executionIntent) {
          const candidates: ProviderName[] = ["freellmapi","openrouter"];
          const available = candidates.filter(provider => configured.includes(provider));
          if (!available.length) throw new Error("Kullanılabilir AI sağlayıcısı yok. Render üzerinde en az bir sağlayıcının API anahtarını tanımlayın.");
          let answer = "";
          for (const provider of available) {
            try {
              event(task.id,"fast_chat","running",`${provider} hızlı sohbet bağlantısı kuruluyor`,provider);
              const reply = await askProvider(provider,"Sen APEX'sin. Kullanıcıya Türkçe, açık, doğrudan ve hızlı yanıt ver. Basit sorularda gereksiz ajan planlaması yapma. Bilmediğin şeyi uydurma.",taskInput.instruction,taskInput.attachments);
              if (!reply.text.trim()) throw new Error("Boş yanıt alındı");
              answer = reply.text.trim();
              event(task.id,"fast_chat","ok",`${provider} yanıtı hazırladı`,provider);
              break;
            } catch (error:any) {
              event(task.id,"fast_chat","warning",`${provider} yanıt veremedi; sıradaki sağlayıcı deneniyor: ${error.message || String(error)}`,provider);
            }
          }
          if (!answer) throw new Error("Hiçbir AI sağlayıcısından yanıt alınamadı. API anahtarlarını ve sağlayıcı limitlerini kontrol edin.");
          cp.transcript.push("APEX YANITI: " + answer);
          saveCheckpoint(task.id,step,cp);
          db.prepare("UPDATE tasks SET status='completed',error=NULL,updated_at=? WHERE id=?").run(new Date().toISOString(),task.id);
          event(task.id,"fast_chat","ok","Yanıt hazır; çoklu ajan döngüsü atlandı");
          continue;
        }
        if(!configured.includes("freellmapi") && !configured.includes("openrouter")) throw new Error("Geliştirme için FreeLLMAPI veya ücretsiz OpenRouter bağlantısı gerekli.");
        let terminal=false;
        while(!terminal && step<MAX_STEPS) {
          let state=db.prepare("SELECT status,paused FROM tasks WHERE id=?").get(task.id) as any;
          while(state?.paused && state.status==="paused") { await sleep(1000); state=db.prepare("SELECT status,paused FROM tasks WHERE id=?").get(task.id) as any; }
          if(!state || ["cancelled","completed","blocked","failed"].includes(state.status)) { terminal=true; break; }
          if((Date.now()-started)/60000>MAX_MINUTES) throw new Error("Güvenli çalışma süresi sınırına ulaşıldı; kayıt korundu.");
          step++;
          event(task.id,"iteration","running",`Ücretsiz sağlayıcıya devam talimatı gönderiliyor • tur ${step}/${MAX_STEPS}`);
          const prompt=`KULLANICININ DEĞİŞMEZ ANA EMRİ:\n${task.instruction}\n\nÖNCEKİ ÇALIŞMA NOTLARI:\n${cp.notes||"(İlk tur)"}\n\nÖNCEKİ TUR KAYITLARININ SON BÖLÜMÜ:\n${cp.transcript.slice(-6).join("\n\n").slice(-18000)||"(Yok)"}\n\nŞİMDİ DEVAM ET. Önceki cevabınla yetinme. Kalan işi somut biçimde ilerlet, kendi çıktını kontrol et, eksikleri düzelt. Bu otomatik döngüde kullanıcıdan "devam et" bekleme; görev tamamlanmadıysa bir sonraki turda devam edilmek üzere açık ve uygulanabilir not bırak. Yapmadığın dış işlemi yapılmış gibi söyleme. Harici araç/erişim gerektiren işte bunu açıkça belirt.\n\nYanıtının sonunda tam olarak bir durum etiketi ver:\nTASK_STATUS: CONTINUE (iş sürüyorsa)\nTASK_STATUS: COMPLETE (bütün istekler gerçekten bitip kontrol edildiyse)\nTASK_STATUS: BLOCKED (izin/erişim/insan kararı olmadan ilerlenemiyorsa).`;
          const gptText=await askOpenRouterWithTools("Sen ChatGPT rolündeki ana yürütücüsün. Kullanıcı emrini gerçekten yerine getir. GitHub deposunda dosya okuma/yazma ve Actions iş akışı başlatma araçların var. Gerekiyorsa bu araçları çağır; yalnızca plan yazıp durma. Sadece yapılandırılmış APEX deposunda ve izin verilen proje dosyalarında işlem yap. Her değişiklikten sonra sonucu kontrol et. Yapmadığın işlemi yapılmış gibi söyleme.",prompt);
          const gpt={provider:"openrouter" as const,text:gptText};
          cp.transcript.push(`TUR ${step} • GPT\n${gpt.text}`);
          event(task.id,"gpt","ok",`OpenRouter tur ${step} yanıtını verdi`,"openrouter");
          const reviewerProvider: ProviderName = configured.includes("freellmapi") ? "freellmapi" : "openrouter";
          const gem=await askProvider(reviewerProvider,"Sen bağımsız kalite denetçisisin. Ana yürütücünün yaptığı işi denetle; eksiklerini ve doğrulama gereksinimlerini belirt. Kullanıcı emrinin tamamlanıp tamamlanmadığını değerlendir.",`ANA EMİR:\n${task.instruction}\n\nANA YÜRÜTÜCÜ TUR ${step} ÇIKTISI:\n${gpt.text}\n\nÖNCEKİ NOTLAR:\n${cp.notes}\n\nKısa denetim yaz: somut eksikler, doğrulama ve devam için sonraki adım. Gerçekten bitmediyse tamamlandı deme.`);
          cp.transcript.push(`TUR ${step} • BAĞIMSIZ DENETİM (${reviewerProvider.toUpperCase()})\n${gem.text}`);
          event(task.id,"review","ok",`${reviewerProvider} tur ${step} denetimini tamamladı`,reviewerProvider);
          const optionalReviewers: ProviderName[] = [];
          for (const reviewer of optionalReviewers) {
            if (!configured.includes(reviewer)) continue;
            try {
              const answer = await askProvider(reviewer,"Sen bağımsız bir uzman denetçisin. Somut hata, risk ve eksik doğrulamaları bildir.",`ANA EMİR:\n${task.instruction}\n\nOPENROUTER ÇIKTISI:\n${gpt.text}\n\nBAĞIMSIZ DENETİM:\n${gem.text}`);
              cp.transcript.push(`TUR ${step} • ${reviewer.toUpperCase()} DENETİMİ\n${answer.text}`);
              event(task.id,reviewer,"ok",`${reviewer} tur ${step} denetimini tamamladı`,reviewer);
            } catch (err:any) {
              event(task.id,reviewer,"warning",`${reviewer} denetimi başarısız: ${err.message || String(err)}`,reviewer);
            }
          }
          const review=await askProvider(configured.includes("freellmapi") ? "freellmapi" : "openrouter","Sen son karar veren görev yöneticisisin. Bağımsız denetimi dikkate al. Erken tamamlandı deme. Görev tamamlanmadıysa CONTINUE seç.",`KULLANICI EMRİ:\n${task.instruction}\n\nGPT ÇIKTISI:\n${gpt.text}\n\nBAĞIMSIZ DENETİM:\n${gem.text}\n\nÖnceki çalışma notları:\n${cp.notes}\n\nBir sonraki tur için kısa çalışma notlarını güncelle. Tüm isteklerin gerçekten tamamlanıp kontrol edildiğine dair kanıt yoksa TASK_STATUS: CONTINUE yaz. Dış erişim/izin olmadan ilerlemek mümkün değilse TASK_STATUS: BLOCKED yaz. Yalnızca tüm iş tamam ve doğrulanmışsa TASK_STATUS: COMPLETE yaz. Son satırda durum etiketini yaz.`);
          cp.notes=review.text;
          cp.transcript.push(`TUR ${step} • OPENROUTER DEVAM KARARI\n${review.text}`);
          saveCheckpoint(task.id,step,cp);
          if(/TASK_STATUS:\s*BLOCKED/i.test(review.text)) {
            db.prepare("UPDATE tasks SET status='blocked',error=?,updated_at=? WHERE id=?").run("İnsan onayı veya harici erişim gerekiyor. Ayrıntı görev kaydında.",new Date().toISOString(),task.id);
            event(task.id,"blocked","warning","Görev erişim/izin bekliyor"); terminal=true;
          } else if(/TASK_STATUS:\s*COMPLETE/i.test(review.text)) {
            db.prepare("UPDATE tasks SET status='completed',error=NULL,updated_at=? WHERE id=?").run(new Date().toISOString(),task.id);
            event(task.id,"completion","ok","Ana yürütücü ve bağımsız denetim kontrolünden sonra görev tamamlandı olarak işaretlendi"); terminal=true;
          } else {
            event(task.id,"continue","running","OpenRouter'a otomatik devam turu için yeni talimat gönderilecek");
            await sleep(1200);
          }
        }
        if(!terminal) {
          db.prepare("UPDATE tasks SET status='paused',error=?,updated_at=? WHERE id=?").run(`Otomatik güvenlik sınırı (${MAX_STEPS} tur) doldu. Kayıt korundu; devam ettirilebilir.`,new Date().toISOString(),task.id);
          event(task.id,"checkpoint_limit","warning","Tur sınırında güvenli duraklatma; çalışma notları saklandı");
        }
      } catch(e:any) {
        const detail = e?.message || String(e);
        const row = db.prepare("SELECT attempts FROM tasks WHERE id=?").get(task.id) as any;
        const attempts = Number(row?.attempts || 0) + 1;
        const terminal = attempts >= 3;
        db.prepare("UPDATE tasks SET status=?,attempts=?,error=?,updated_at=? WHERE id=?")
          .run(terminal ? "failed" : "queued", attempts, detail, new Date().toISOString(), task.id);
        event(task.id, terminal ? "failed" : "retry", terminal ? "error" : "warning",
          terminal
            ? `Görev 3 denemede tamamlanamadı: ${detail}`
            : `Geçici hata; ${attempts}/3 deneme. 5 saniye sonra yeniden denenecek: ${detail}`);
        if (!terminal) await sleep(5000);
      }
    }
  } finally { busy=false; }
}

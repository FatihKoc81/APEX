// F TV gece bakımı Play'deki APEX'te (sahip 2026-12-26: "Evet, ona da ekle"). Yalnız sahibin doğrulanmış Google hesabında vardır;
// başka hesap ve inceleme hesabı onu göremez, durduramaz (yollar 404, sohbet eskisi gibi modele gider). Durum APEX Test'le ortaktır:
// ikisi de aynı kaydı (Cloudflare "ftv-rapor") okur ve aynı anahtarı değiştirir.
// Gizli anahtar yoktur: bu sunucu tek kullanımlık bir numara üretir, alıcı o numarayı bu sunucunun kendi adresinden geri sorar.
import { randomBytes } from "node:crypto";
import type { Request, Response, NextFunction, Router, RequestHandler } from "express";

const ALICI = "https://ftv-rapor.fatihkoc7.workers.dev/play";
const AYLAR = ["Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık"];
export type GeceIslem = "durum" | "durdur" | "baslat";
type Kayit = { acik: boolean; sonGece: { gece: string; durum: string; ozet: string } | null };

/** Yalnız bu konuyu soran kısa cümleler; geri kalan her şey sohbete gider. */
export function geceEmri(metin: unknown): GeceIslem | null {
  if (typeof metin !== "string" || metin.length > 90) return null;
  const s = metin.toLocaleLowerCase("tr-TR").replace(/[^a-zçğıöşü0-9 ]+/g, " ").replace(/\s+/g, " ").trim();
  const m = /^(?:apex )?(f ?tv ?(?:nin|yi)? )?(?:her )?gece (?:3 )?(iş|bakım|düzeltme)(?:i|ı|si|ini|ını|sini|inin|ının|sinin)?(?: (.+))?$/.exec(s);
  if (!m) return null;
  const son = (m[3] ?? "").replace(/(^| )lütfen( |$)/g, " ").trim();
  if (/^(durdur|dursun|kapat|kapansın|iptal et)$/.test(son)) return "durdur";
  if (/^(başlat|başlasın|aç|açılsın|devam et|devam etsin|çalıştır|yeniden başlat)$/.test(son)) return "baslat";
  if (/^(ne oldu|ne yaptı|ne durumda|nasıl|nasıl geçti|sonucu|sonucu ne|sonuç|sonuç ne|durumu|durumu ne|göster|çalıştı mı|çalışıyor mu|açık mı)$/.test(son)) return "durum";
  // "gece bakımı" tek başına cilt bakımı da olabilir; konu adıyla ya da "gece işi" diye sorulursa durum gösterilir
  return !son && (m[1] || m[2] === "iş") ? "durum" : null;
}

const gun = (v: string) => { const m = /^\d{4}-(\d{2})-(\d{2})$/.exec(v); return m && AYLAR[+m[1] - 1] ? `${+m[2]} ${AYLAR[+m[1] - 1]}` : ""; };
export function geceMetni(k: Kayit): string {
  const son = k.sonGece, tarih = son && gun(son.gece);
  const ilk = !son ? "Henüz bir gece çalışmadı." : son.durum === "calisiyor" ? "Şu an çalışıyor." : `${tarih ? tarih + " gecesi: " : ""}${son.ozet || "Sonuç yazılmadı."}`;
  return `F TV gece bakımı ${k.acik ? "açık" : "kapalı"}.\n\n${ilk}\n\n` + (k.acik ? "Her gece 03:00'te çalışır. Durdurmak için \"gece işini durdur\" yaz." : "Yeniden açmak için \"gece işini başlat\" yaz.");
}

export function createPlayGece(use: { fetchImpl?: typeof fetch; now?: () => number } = {}) {
  const istek = use.fetchImpl ?? ((...a: Parameters<typeof fetch>) => fetch(...a)), now = use.now ?? Date.now;
  const bekleyen = new Map<string, { islem: GeceIslem; son: number }>();
  async function yap(islem: GeceIslem): Promise<Kayit> {
    for (const [n, b] of bekleyen) if (b.son <= now()) bekleyen.delete(n);
    if (bekleyen.size >= 20) throw Error("gece_mesgul");
    const no = randomBytes(32).toString("base64url");
    bekleyen.set(no, { islem, son: now() + 30_000 });
    try {
      const r = await istek(ALICI, { method: "POST", redirect: "error", signal: AbortSignal.timeout(25_000), headers: { "Content-Type": "application/json" }, body: JSON.stringify({ no, islem }) });
      if (!r.ok) throw Error("gece_alici");
      const v = await r.json() as Kayit;
      if (typeof v?.acik !== "boolean") throw Error("gece_alici");
      const s = v.sonGece && typeof v.sonGece === "object" ? { gece: String(v.sonGece.gece ?? "").slice(0, 10), durum: String(v.sonGece.durum ?? "").slice(0, 20), ozet: String(v.sonGece.ozet ?? "").replace(/\s+/g, " ").trim().slice(0, 700) } : null;
      return { acik: v.acik, sonGece: s };
    } finally { bekleyen.delete(no); }
  }
  /** Alıcı "bu numarayı sen mi verdin, bu iş için mi" diye sorar. Numara bir kez geçer. */
  const dogrula: RequestHandler = (req, res) => {
    const { no, islem } = req.body ?? {}, b = typeof no === "string" ? bekleyen.get(no) : undefined;
    if (!b || b.islem !== islem || b.son <= now()) return void res.status(404).json({ ok: false });
    bekleyen.delete(no);
    res.json({ ok: true, no, islem });
  };
  return {
    dogrula,
    /** Sohbette sahibin gece işi cümlesi: modele gitmez, kotadan düşmez. */
    sohbet: (sahip: (req: Request) => boolean) => async (req: Request, res: Response, next: NextFunction) => {
      const son = req.body?.messages?.at?.(-1), islem = son?.role === "user" ? geceEmri(son.content) : null;
      if (!islem || !sahip(req)) return next();
      try { return res.json({ text: geceMetni(await yap(islem)), provider: req.body.provider }); }
      catch { return res.json({ text: "F TV gece bakımına şu an ulaşamadım, hiçbir şey değişmedi. Biraz sonra yeniden dene.", provider: req.body.provider }); }
    },
    /** Uygulamadaki satır ve düğme için (sonraki Play sürümü): GET durum, POST {islem}. */
    yollar(r: Router, giris: RequestHandler, json: RequestHandler, sahip: (req: Request) => boolean) {
      const kendi: RequestHandler = (req, res, next) => { if (sahip(req)) return next(); res.status(404).json({ error: "unavailable_in_play", code: "unavailable_in_play" }); };
      const cevap = (res: Response, islem: GeceIslem) => yap(islem).then(k => { res.json(k); }, () => { res.status(503).json({ error: "gece_unavailable", code: "gece_unavailable" }); });
      r.get("/play/ftv-gece", giris, kendi, (_req, res) => { void cevap(res, "durum"); });
      r.post("/play/ftv-gece", giris, kendi, json, (req, res) => {
        const islem = req.body?.islem;
        if (islem !== "durdur" && islem !== "baslat") return void res.status(400).json({ error: "invalid_gece", code: "invalid_gece" });
        void cevap(res, islem);
      });
    },
  };
}

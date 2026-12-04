import { chat } from "./llm.js";

/**
 * Phone orders (owner 2026-12-04: "Mesaj at diyince direk sms atsın", "Talimat almıyor, yapamıyorum diyor").
 * The app parses message orders itself; other phrasings and other phone jobs (call, open an app, alarm) reach /chat.
 * The server extracts the job as `action` and the app does it on the phone.
 */
export type PhoneAction =
  | { type: "message"; to: string; body: string; channel: "sms" | "whatsapp" }
  | { type: "call"; to: string }
  | { type: "open"; app: string }
  | { type: "alarm"; hour: number; minute: number; label: string };
export type MessageAction = Extract<PhoneAction, { type: "message" }>;

const MSG = /(?<![\p{L}])(mesaj|masaj|mesej|msj|sms|whats?app?|watsap+|vatsap+|wp)\p{L}*/iu;
const MSG_VERB = /(?<![\p{L}])(at|gönder|gonder|yolla|yaz|ilet|çek|cek|söyle|soyle|de)\p{L}*/iu;
const CALL = /(?<![\p{L}])(ara(?![\p{L}])|arasana|arar m[ıi]s[ıi]n|aramayı|arama yap|telefon et|çaldır|caldir)/iu;
const OPEN = /(?<![\p{L}])(aç|ac|açsana|açar m[ıi]s[ıi]n|başlat|calistir|çalıştır)(?![\p{L}])/iu;
const ALARM = /(?<![\p{L}])(alarm|uyandır|uyandir)\p{L}*/iu;
const QUESTION = /(nasıl|nedir|ne demek|neden|niçin|hangi|kaç)\b|\?\s*$/iu;
const WA = /(?<![\p{L}])(whats?app?|watsap+|vatsap+|wp)/iu;

export function isMessageIntent(text: string): boolean {
  const t = text.trim();
  if (!t || t.length > 400 || QUESTION.test(t)) return false;
  return MSG.test(t) && MSG_VERB.test(t);
}

export function isPhoneActionIntent(text: string): boolean {
  const t = text.trim();
  if (!t || t.length > 400) return false;
  if (isMessageIntent(t)) return true;
  if (QUESTION.test(t)) return false;
  return CALL.test(t) || OPEN.test(t) || ALARM.test(t);
}

const SYSTEM =
  "Türkçe bir telefon emrini çözümle. Yalnız tek satır JSON yaz, açıklama yok. Türler:\n" +
  "{\"type\":\"message\",\"to\":\"…\",\"body\":\"…\",\"channel\":\"sms|whatsapp\"} — mesaj gönder. to: rehberde aranacak ad, eksiz yalın hâli " +
  "(\"Aşkıma\" → \"Aşkım\", \"Ahmet'e\" → \"Ahmet\", \"anneme\" → \"Annem\") ya da numara; body: gönderilecek metnin kendisi (\"… yaz/de/diye\" çıkarılmış, tırnaksız), yoksa boş; " +
  "channel: WhatsApp geçiyorsa whatsapp, değilse sms.\n" +
  "{\"type\":\"call\",\"to\":\"…\"} — birini ara (to yine yalın ad: \"Annemi ara\" → \"Annem\").\n" +
  "{\"type\":\"open\",\"app\":\"…\"} — bir uygulamayı aç (uygulamanın adı: \"YouTube'u aç\" → \"YouTube\").\n" +
  "{\"type\":\"alarm\",\"hour\":7,\"minute\":30,\"label\":\"\"} — alarm kur (24 saat; \"sabah 7 buçuk\" → 7, 30).\n" +
  "Emir bunlardan biri değilse (sohbet, soru, kod, ışık açma, görsel vb.) {\"type\":\"none\"} yaz.";

export async function extractPhoneAction(text: string, requestId?: string): Promise<PhoneAction | null> {
  try {
    const r = await chat({ messages: [{ role: "user", content: text }], system: SYSTEM, maxTokens: 200,
      timeoutMs: 12_000, budgetMs: 20_000, requestId });
    return parsePhoneAction(r.reply, text);
  } catch { return null; }
}
export const extractMessageAction = extractPhoneAction;

const PRONOUN = /^(ben|sen|biz|siz|o|bu|şu|kim)$/iu;

export function parsePhoneAction(reply: string, text: string): PhoneAction | null {
  const json = reply.replace(/<think>[\s\S]*?<\/think>/g, "").match(/\{[\s\S]*\}/)?.[0];
  if (!json) return null;
  let o: any;
  try { o = JSON.parse(json); } catch { return null; }
  const clean = (v: unknown, max = 60) => String(v ?? "").trim().replace(/^["“'‘]+|["”'’]+$/g, "").slice(0, max).trim();
  const type = o?.type ?? (o?.to ? "message" : "none");
  if (type === "message" || type === "call") {
    const to = clean(o.to);
    if (!to || PRONOUN.test(to)) return null;
    if (type === "call") return { type, to };
    const channel = o?.channel === "whatsapp" || WA.test(text) ? "whatsapp" : "sms";
    return { type, to, body: clean(o.body, 1000), channel };
  }
  if (type === "open") { const app = clean(o.app, 40); return app ? { type, app } : null; }
  if (type === "alarm") {
    const hour = Number(o.hour), minute = Number(o.minute ?? 0);
    if (!Number.isInteger(hour) || hour < 0 || hour > 23 || !Number.isInteger(minute) || minute < 0 || minute > 59) return null;
    return { type, hour, minute, label: clean(o.label, 40) };
  }
  return null;
}
export const parseMessageAction = parsePhoneAction;

import { chat } from "./llm.js";

/**
 * Message orders (owner 2026-12-04: "Mesaj at diyince direk sms atsın. WhatsApp tan mesaj at diyince de atsın.").
 * The app parses most orders itself; a phrasing it missed (voice dictation) reaches /chat. Then the server extracts
 * {to, body, channel} and returns it as `action`, and the app sends the message from the phone.
 */
export type MessageAction = { type: "message"; to: string; body: string; channel: "sms" | "whatsapp" };

const INTENT = /(?<![\p{L}])(mesaj|masaj|mesej|msj|sms|whats?app?|watsap+|vatsap+|wp)\p{L}*/iu;
const VERB = /(?<![\p{L}])(at|gönder|gonder|yolla|yaz|ilet|çek|cek|söyle|soyle|de)\p{L}*/iu;
const QUESTION = /(nasıl|nedir|ne demek|neden|niçin|hangi|kaç)\b|\?\s*$/iu;
const WA = /(?<![\p{L}])(whats?app?|watsap+|vatsap+|wp)/iu;

export function isMessageIntent(text: string): boolean {
  const t = text.trim();
  if (!t || t.length > 400 || QUESTION.test(t)) return false;
  return INTENT.test(t) && VERB.test(t);
}

const SYSTEM =
  "Türkçe bir mesaj gönderme emrini çözümle. Yalnız JSON yaz: {\"to\":\"…\",\"body\":\"…\",\"channel\":\"sms|whatsapp\"}. " +
  "to: alıcının rehberde aranacak adı, eksiz yalın hâli (\"Aşkıma\" → \"Aşkım\", \"Ahmet'e\" → \"Ahmet\", \"anneme\" → \"Annem\") ya da numara. " +
  "body: gönderilecek metnin kendisi (\"… yaz/de/diye\" kısmı çıkarılmış, tırnaksız); yoksa boş. " +
  "channel: emirde WhatsApp geçiyorsa whatsapp, değilse sms. Emir mesaj göndermek değilse {\"to\":\"\"} yaz.";

export async function extractMessageAction(text: string, requestId?: string): Promise<MessageAction | null> {
  try {
    const r = await chat({ messages: [{ role: "user", content: text }], system: SYSTEM, maxTokens: 200,
      timeoutMs: 12_000, budgetMs: 20_000, requestId });
    return parseMessageAction(r.reply, text);
  } catch { return null; }
}

export function parseMessageAction(reply: string, text: string): MessageAction | null {
  const json = reply.replace(/<think>[\s\S]*?<\/think>/g, "").match(/\{[\s\S]*\}/)?.[0];
  if (!json) return null;
  let o: any;
  try { o = JSON.parse(json); } catch { return null; }
  const to = String(o?.to ?? "").trim().replace(/^["']|["']$/g, "");
  if (!to || to.length > 60 || /^(ben|sen|biz|siz|o|bu|şu|kim)$/iu.test(to)) return null;
  const body = String(o?.body ?? "").trim().replace(/^["“'‘]+|["”'’]+$/g, "").slice(0, 1000);
  const channel = o?.channel === "whatsapp" || WA.test(text) ? "whatsapp" : "sms";
  return { type: "message", to, body, channel };
}

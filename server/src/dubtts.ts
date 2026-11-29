// Film dublajı sesi (sahip 2026-11-29: telefonun sesi ve Edge sesleri "robot, duygusuz"; "OpenAI ile hazırla").
// DublajTR her satırı buraya gönderir: OpenAI gpt-4o-mini-tts, karaktere göre ses (erkek/kadın, sıraya göre farklı ses),
// satırın duygusu talimat olarak verilir. Anahtar yalnız sunucuda. Ücretli: OPENAI_API_KEY ile, sahibin onayıyla (2026-11-29).
// Yanıt: 24 kHz 16-bit mono WAV. Metin ve ses saklanmaz, loglanmaz.
import { sanitizeError, log } from "./logger.js";

export class DubTtsError extends Error { constructor(public status: number, public code: string, message: string) { super(message); } }

// Türkçe için denenmiş en iyi sesler sırayla: aynı cinsiyetten karakterler farklı ses alır.
export const ERKEK_SESLER = ["onyx", "ash", "echo", "ballad", "verse"];
export const KADIN_SESLER = ["nova", "coral", "shimmer", "sage", "alloy"];

export function sesSec(gender: string, rank: number): string {
  const l = gender === "f" ? KADIN_SESLER : ERKEK_SESLER;
  return l[Math.abs(rank | 0) % l.length];
}

export function talimat(duygu: string | undefined, speed: number): string {
  const d = (duygu || "").trim();
  return "Türkçe sinema dublajı yapıyorsun: doğal, akıcı, oyuncu gibi konuş; Türkçe telaffuz kusursuz olsun. " +
    (d ? `Bu replik ${d} bir tonda söyleniyor; duyguyu sesine yansıt. ` : "Sahneye uygun, canlı bir tonla konuş. ") +
    (speed > 1.15 ? "Biraz hızlı konuş, replik kısa sürede bitmeli." : "");
}

export async function dubTts(input: { text: string; gender: string; rank: number; emotion?: string; speed?: number; requestId?: string }): Promise<Buffer> {
  const key = process.env.OPENAI_API_KEY || process.env.OPENAI_KEY;
  if (!key) throw new DubTtsError(503, "tts_not_configured", "Ses servisi ayarlı değil");
  const speed = Math.max(1, Math.min(1.6, Number(input.speed) || 1));
  const body = {
    model: process.env.DUBLAJ_TTS_MODEL || "gpt-4o-mini-tts",
    voice: sesSec(input.gender, input.rank),
    input: input.text.slice(0, 600),
    instructions: talimat(input.emotion, speed),
    response_format: "wav",
    speed,
  };
  const r = await fetch((process.env.OPENAI_BASE_URL || "https://api.openai.com/v1") + "/audio/speech", {
    method: "POST", headers: { authorization: `Bearer ${key}`, "content-type": "application/json" },
    body: JSON.stringify(body), signal: AbortSignal.timeout(Number(process.env.DUBLAJ_TTS_TIMEOUT_MS || 25_000)),
  }).catch((e: any) => { throw new DubTtsError(502, "tts_unreachable", "Ses servisine ulaşılamadı"); });
  if (!r.ok) {
    const t = await r.text().catch(() => "");
    log.warn("dubtts.failed", { requestId: input.requestId, status: r.status, error: sanitizeError(t.slice(0, 300)) });
    throw new DubTtsError(r.status === 429 ? 429 : 502, r.status === 429 ? "tts_quota" : "tts_failed", r.status === 429 ? "Ses servisi kotası doldu" : "Ses üretilemedi");
  }
  return Buffer.from(await r.arrayBuffer());
}

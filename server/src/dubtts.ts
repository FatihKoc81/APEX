// Film dublajı sesi (sahip 2026-11-29: telefonun sesi ve Edge sesleri "robot, duygusuz"; "OpenAI ile hazırla").
// DublajTR her satırı buraya gönderir: OpenAI gpt-4o-mini-tts, karaktere göre ses (erkek/kadın, sıraya göre farklı ses),
// satırın duygusu talimat olarak verilir. Anahtar yalnız sunucuda. Ücretli: OPENAI_API_KEY ile, sahibin onayıyla (2026-11-29).
// Yanıt: Ogg Opus (WAV'ın ~1/5'i). Ortak kütüphane (2026-11-29): her ses içeriğinin özetiyle (model, ses, talimat, metin,
// hız) kalıcı depoya yazılır; aynı satırı isteyen ikinci kişi depodan alır, OpenAI'a tekrar ödenmez. Metin loglanmaz.
import { createHash } from "node:crypto";
import { blobStore } from "./blobstore.js";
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

export type DubTtsResult = { audio: Buffer; contentType: string; cached: boolean };

export function ttsBody(input: { text: string; gender: string; rank: number; emotion?: string; speed?: number }) {
  const speed = Math.round(Math.max(1, Math.min(1.6, Number(input.speed) || 1)) * 20) / 20; // 0.05 adım: aynı satır aynı anahtar
  return {
    model: process.env.DUBLAJ_TTS_MODEL || "gpt-4o-mini-tts",
    voice: sesSec(input.gender, input.rank),
    input: input.text.slice(0, 600),
    instructions: talimat(input.emotion, speed),
    response_format: "opus",
    speed,
  };
}
export function cacheKey(body: object): string { return "tts/" + createHash("sha256").update(JSON.stringify(body)).digest("hex") + ".ogg"; }

export async function dubTts(input: { text: string; gender: string; rank: number; emotion?: string; speed?: number; requestId?: string }): Promise<DubTtsResult> {
  const body = ttsBody(input);
  const ck = cacheKey(body);
  const hit = await blobStore().get(ck).catch(e => { log.warn("dubtts.cache_read_failed", { error: sanitizeError(e?.message) }); return null; });
  if (hit) return { audio: hit, contentType: "audio/ogg", cached: true };
  const key = process.env.OPENAI_API_KEY || process.env.OPENAI_KEY;
  if (!key) throw new DubTtsError(503, "tts_not_configured", "Ses servisi ayarlı değil");
  const r = await fetch((process.env.OPENAI_BASE_URL || "https://api.openai.com/v1") + "/audio/speech", {
    method: "POST", headers: { authorization: `Bearer ${key}`, "content-type": "application/json" },
    body: JSON.stringify(body), signal: AbortSignal.timeout(Number(process.env.DUBLAJ_TTS_TIMEOUT_MS || 25_000)),
  }).catch((e: any) => { throw new DubTtsError(502, "tts_unreachable", "Ses servisine ulaşılamadı"); });
  if (!r.ok) {
    const t = await r.text().catch(() => "");
    log.warn("dubtts.failed", { requestId: input.requestId, status: r.status, error: sanitizeError(t.slice(0, 300)) });
    throw new DubTtsError(r.status === 429 ? 429 : 502, r.status === 429 ? "tts_quota" : "tts_failed", r.status === 429 ? "Ses servisi kotası doldu" : "Ses üretilemedi");
  }
  const audio = Buffer.from(await r.arrayBuffer());
  await blobStore().put(ck, audio, "audio/ogg").catch(e => log.warn("dubtts.cache_write_failed", { error: sanitizeError(e?.message) }));
  return { audio, contentType: "audio/ogg", cached: false };
}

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

export type DubTtsResult = { audio: Buffer; contentType: string; cached: boolean; engine?: "elevenlabs" | "openai" };

// ElevenLabs (sahip 2026-12-01, isteğe bağlı): ELEVENLABS_API_KEY sunucuda tanımlıysa satırlar önce ElevenLabs ile
// seslendirilir (eleven_multilingual_v2, Türkçe). Kota dolarsa / anahtar geçersizse / hata olursa aynı istek OpenAI'a,
// o da yoksa uygulama telefonun sesine geçer. Sesler aynı ortak depoya yazılır (aynı satır ikinci kez ücret almaz).
// Ses listeleri ELEVENLABS_VOICES_M / ELEVENLABS_VOICES_F (virgülle voice_id) ile değiştirilebilir; varsayılanlar hazır çok dilli sesler.
export const ELEVEN_ERKEK = ["pNInz6obpgDQGcFmaJgB", "TxGEqnHWrfWFTfGW9XjX", "ErXwobaYiN019PkySvjV", "VR6AewLTigWG4xSOukaG", "yoZ06aMxZJJ28mfd3POQ"];
export const ELEVEN_KADIN = ["21m00Tcm4TlvDq8ikWAM", "EXAVITQu4vr4xnJE9KPd", "MF3mGyEYCl7XYWbV9V3O", "AZnzlk1XvdvUeBnXmlld", "XB0fDUnXU5powFXDhCwa"];
const liste = (env: string | undefined, def: string[]) => (env || "").split(",").map(s => s.trim()).filter(Boolean).length ? (env as string).split(",").map(s => s.trim()).filter(Boolean) : def;
export function elevenSes(gender: string, rank: number): string {
  const l = gender === "f" ? liste(process.env.ELEVENLABS_VOICES_F, ELEVEN_KADIN) : liste(process.env.ELEVENLABS_VOICES_M, ELEVEN_ERKEK);
  return l[Math.abs(rank | 0) % l.length];
}
export function elevenBody(input: { text: string; gender: string; rank: number; emotion?: string; speed?: number }) {
  const speed = Math.round(Math.max(0.7, Math.min(1.2, Number(input.speed) || 1)) * 20) / 20;
  return {
    engine: "elevenlabs",
    voice: elevenSes(input.gender, input.rank),
    model_id: process.env.ELEVENLABS_MODEL || "eleven_multilingual_v2",
    text: input.text.slice(0, 600),
    voice_settings: { stability: 0.4, similarity_boost: 0.8, style: input.emotion ? 0.45 : 0.25, use_speaker_boost: true, speed },
  };
}
let elevenKapaliAy = ""; // bu ay kota doldu / anahtar geçersiz: tekrar denenmez
async function elevenTts(input: { text: string; gender: string; rank: number; emotion?: string; speed?: number; requestId?: string }, onlyCache = false): Promise<DubTtsResult | null> {
  const key = (process.env.ELEVENLABS_API_KEY || "").trim();
  if (!key) return null;
  const body = elevenBody(input);
  const ck = cacheKey(body).replace(/\.ogg$/, ".mp3");
  const hit = await blobStore().get(ck).catch(() => null);
  if (hit) return { audio: hit, contentType: "audio/mpeg", cached: true, engine: "elevenlabs" };
  if (onlyCache || elevenKapaliAy === ay()) return null;
  const { voice, engine: _e, ...payload } = body;
  const r = await fetch(`${process.env.ELEVENLABS_BASE_URL || "https://api.elevenlabs.io"}/v1/text-to-speech/${voice}?output_format=mp3_44100_64`, {
    method: "POST", headers: { "xi-api-key": key, "content-type": "application/json", accept: "audio/mpeg" },
    body: JSON.stringify(payload), signal: AbortSignal.timeout(Number(process.env.DUBLAJ_TTS_TIMEOUT_MS || 25_000)),
  }).catch(() => null);
  if (!r || !r.ok) {
    const t = r ? await r.text().catch(() => "") : "unreachable";
    log.warn("dubtts.eleven_failed", { requestId: input.requestId, status: r?.status, error: sanitizeError(t.slice(0, 200)) });
    if (r && (r.status === 401 || r.status === 402 || r.status === 429 || /quota|credits/i.test(t))) elevenKapaliAy = ay();
    return null;
  }
  const audio = Buffer.from(await r.arrayBuffer());
  await blobStore().put(ck, audio, "audio/mpeg").catch(e => log.warn("dubtts.cache_write_failed", { error: sanitizeError(e?.message) }));
  return { audio, contentType: "audio/mpeg", cached: false, engine: "elevenlabs" };
}
export function _resetEleven() { elevenKapaliAy = ""; }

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

// Aylık harcama tavanı (sahip 2026-11-29 "Limit belirleyelim"): OpenAI'a giden (depoda olmayan) satırların karakteri sayılır,
// ay dolunca yeni satır seslendirilmez (429 tts_budget; uygulama telefonun sesine geçer, depodaki filmler çalmaya devam eder).
// Tahmin: gpt-4o-mini-tts ~1 $ / 64.000 karakter (bir film ~1 $). DUBLAJ_TTS_MONTHLY_USD (varsayılan 10), DUBLAJ_TTS_CHARS_PER_USD.
const ay = () => new Date().toISOString().slice(0, 7);
let harcama: { ay: string; chars: number } | undefined;
async function harcamaOku() {
  if (harcama?.ay === ay()) return harcama;
  const raw = await blobStore().get(`tts-usage/${ay()}.json`).catch(() => null);
  harcama = { ay: ay(), chars: raw ? Number(JSON.parse(raw.toString("utf8")).chars) || 0 : 0 };
  return harcama;
}
export function ttsButce() {
  const usd = Number(process.env.DUBLAJ_TTS_MONTHLY_USD ?? 10);
  const perUsd = Number(process.env.DUBLAJ_TTS_CHARS_PER_USD || 64_000);
  return { usd, maxChars: usd * perUsd };
}
export async function ttsHarcama() { const h = await harcamaOku(); const b = ttsButce(); return { month: h.ay, chars: h.chars, estimatedUsd: Math.round(h.chars / (b.maxChars / (b.usd || 1)) * 100) / 100, limitUsd: b.usd }; }
let yazilmadi = 0;
export async function harcamaYaz() {
  if (!harcama) return;
  await blobStore().put(`tts-usage/${harcama.ay}.json`, Buffer.from(JSON.stringify({ chars: harcama.chars })), "application/json").catch(() => {});
}
export function _resetHarcama() { harcama = undefined; yazilmadi = 0; }

export async function dubTts(input: { text: string; gender: string; rank: number; emotion?: string; speed?: number; requestId?: string }): Promise<DubTtsResult> {
  // Sıra: depodaki ElevenLabs sesi → depodaki OpenAI sesi (ücretsiz) → ElevenLabs → OpenAI
  const elevenHit = await elevenTts(input, true);
  if (elevenHit) return elevenHit;
  const body = ttsBody(input);
  const ck = cacheKey(body);
  const hit = await blobStore().get(ck).catch(e => { log.warn("dubtts.cache_read_failed", { error: sanitizeError(e?.message) }); return null; });
  if (hit) return { audio: hit, contentType: "audio/ogg", cached: true };
  const eleven = await elevenTts(input);
  if (eleven) return eleven;
  const key = process.env.OPENAI_API_KEY || process.env.OPENAI_KEY;
  if (!key) throw new DubTtsError(503, "tts_not_configured", "Ses servisi ayarlı değil");
  const h = await harcamaOku();
  if (h.chars + body.input.length > ttsButce().maxChars) throw new DubTtsError(429, "tts_budget", "Bu ayın ses bütçesi doldu; yeni satırlar telefonun sesiyle okunur.");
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
  h.chars += body.input.length;
  if (++yazilmadi >= 10) { yazilmadi = 0; await harcamaYaz(); }
  await blobStore().put(ck, audio, "audio/ogg").catch(e => log.warn("dubtts.cache_write_failed", { error: sanitizeError(e?.message) }));
  return { audio, contentType: "audio/ogg", cached: false };
}

/**
 * APEX live voice (owner 2026-12-04: "Ses kalitesi seninle aynı olsun"): natural OpenAI voice for spoken replies,
 * MP3, not cached, counted in the same monthly TTS budget. `APEX_VOICE_TTS_VOICE` (default marin).
 */
export async function voiceTts(text: string, requestId?: string): Promise<Buffer> {
  const key = process.env.OPENAI_API_KEY || process.env.OPENAI_KEY;
  if (!key) throw new DubTtsError(503, "tts_not_configured", "Ses servisi ayarlı değil");
  const input = text.slice(0, 1500);
  const h = await harcamaOku();
  if (h.chars + input.length > ttsButce().maxChars) throw new DubTtsError(429, "tts_budget", "Bu ayın ses bütçesi doldu");
  const r = await fetch((process.env.OPENAI_BASE_URL || "https://api.openai.com/v1") + "/audio/speech", {
    method: "POST", headers: { authorization: `Bearer ${key}`, "content-type": "application/json" },
    body: JSON.stringify({ model: process.env.APEX_VOICE_TTS_MODEL || "gpt-4o-mini-tts", voice: process.env.APEX_VOICE_TTS_VOICE || "marin", input,
      instructions: "Doğal, sıcak, akıcı ve canlı bir Türkçeyle, gerçek bir insan asistan gibi konuş; robotik olma, tempoyu sohbet gibi tut.",
      response_format: "mp3" }),
    signal: AbortSignal.timeout(20_000),
  }).catch(() => { throw new DubTtsError(502, "tts_unreachable", "Ses servisine ulaşılamadı"); });
  if (!r.ok) {
    log.warn("voicetts.failed", { requestId, status: r.status, error: sanitizeError((await r.text().catch(() => "")).slice(0, 300)) });
    throw new DubTtsError(r.status === 429 ? 429 : 502, r.status === 429 ? "tts_quota" : "tts_failed", "Ses üretilemedi");
  }
  h.chars += input.length;
  if (++yazilmadi >= 10) { yazilmadi = 0; await harcamaYaz(); }
  return Buffer.from(await r.arrayBuffer());
}

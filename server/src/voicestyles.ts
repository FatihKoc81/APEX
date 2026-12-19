// Anlatım tarzları (owner 2026-12-19: "Eleven Labs'teki benim sesimle ... aynı yap, Apex'e kaydet"). The voice is ALWAYS the owner's
// own ElevenLabs clone: either his own voice remixed by `.github/workflows/ses-tarzlari.yml` (saved in his account as
// "Fatih · <tarz>") or, when no remix exists, his own clone with the style's voice settings. Nobody else's recording is used.
// Same keys/names/settings as media/scripts/eleven_styles.py.
import { pickOwnVoice } from "./selfvoice.js";
import { log } from "./logger.js";

const API = () => (process.env.ELEVENLABS_BASE_URL || "https://api.elevenlabs.io").replace(/\/$/, "") + "/v1";

export interface VoiceStyle {
  key: "fikret" | "kiper"; label: string; desc: string; voiceName: string;
  settings: { stability: number; similarity_boost: number; style: number; use_speaker_boost: boolean; speed: number };
}

export const VOICE_STYLES: VoiceStyle[] = [
  { key: "fikret", label: "Fikret tarzı", desc: "Sıcak, doğal, sohbet eder gibi", voiceName: "Fatih · Fikret tarzı",
    settings: { stability: 0.5, similarity_boost: 1.0, style: 0.3, use_speaker_boost: true, speed: 0.95 } },
  { key: "kiper", label: "Kiper tarzı", desc: "Ağır, derin, duygulu, şiir okur gibi", voiceName: "Fatih · Kiper tarzı",
    settings: { stability: 0.4, similarity_boost: 1.0, style: 0.5, use_speaker_boost: true, speed: 0.85 } },
];

export function styleOf(key: unknown): VoiceStyle | undefined {
  return typeof key === "string" ? VOICE_STYLES.find(s => s.key === key.trim().toLowerCase()) : undefined;
}

export class VoiceStyleError extends Error { constructor(public status: number, public code: string, msg: string) { super(msg); } }

const elevenKey = () => process.env.ELEVENLABS_API_KEY?.trim() || "";
export const voiceStylesConfigured = () => Boolean(elevenKey());

let cache: { at: number; voices: any[] } | null = null;
export function resetVoiceStyleCache() { cache = null; }

async function voices(key: string): Promise<any[]> {
  if (cache && Date.now() - cache.at < 10 * 60_000) return cache.voices;
  const r = await fetch(API() + "/voices", { headers: { "xi-api-key": key }, signal: AbortSignal.timeout(15_000) });
  if (!r.ok) throw new VoiceStyleError(502, "eleven_failed", `ElevenLabs HTTP ${r.status}`);
  const list = ((await r.json()) as any).voices || [];
  cache = { at: Date.now(), voices: list };
  return list;
}

/** The style's own voice (remix of the owner's voice) when it exists, else the owner's own clone. */
// Owner 2026-12-19 after hearing the remixes ("Benim sesime hiç benzemiyor"): the remixed voices are NOT used; every style is his
// own clone with only voice settings (similarity 1.0 keeps his timbre).
export async function styleVoice(_style: VoiceStyle): Promise<{ voiceId: string; remix: boolean }> {
  const key = elevenKey();
  if (!key) throw new VoiceStyleError(503, "eleven_not_configured", "Sunucuda ELEVENLABS_API_KEY yok.");
  const list = await voices(key);
  const own = pickOwnVoice(list, process.env.ELEVENLABS_SELF_VOICE_ID?.trim() || "");
  if (!own?.voice_id) throw new VoiceStyleError(404, "eleven_no_voice", "ElevenLabs hesabında kendi sesin bulunamadı.");
  return { voiceId: own.voice_id, remix: false };
}

/** Poem lines keep their pauses: a line break → 0.8 s, a blank line (new stanza) → 1.6 s. */
export function poemBreaks(text: string): string {
  return text.replace(/\r/g, "").split(/\n\s*\n+/).map(stanza => stanza.split("\n").map(l => l.trim()).filter(Boolean)
    .join(' <break time="0.8s" /> ')).filter(Boolean).join(' <break time="1.6s" /> ');
}

export async function speakStyled(text: string, style: VoiceStyle, opts: { poem?: boolean; timeoutMs?: number } = {}): Promise<Buffer> {
  const key = elevenKey();
  if (!key) throw new VoiceStyleError(503, "eleven_not_configured", "Sunucuda ELEVENLABS_API_KEY yok.");
  const { voiceId, remix } = await styleVoice(style);
  const r = await fetch(`${API()}/text-to-speech/${voiceId}?output_format=mp3_44100_128`, {
    method: "POST", headers: { "xi-api-key": key, "content-type": "application/json" },
    body: JSON.stringify({ text: opts.poem ? poemBreaks(text) : text, model_id: process.env.ELEVENLABS_TTS_MODEL || "eleven_multilingual_v2",
      voice_settings: style.settings }),
    signal: AbortSignal.timeout(opts.timeoutMs || 120_000),
  });
  if (!r.ok) throw new VoiceStyleError(r.status === 401 || r.status === 402 || r.status === 429 ? 429 : 502, "eleven_failed", `ElevenLabs HTTP ${r.status}`);
  log.info("voicestyle.spoken", { style: style.key, remix, chars: text.length });
  return Buffer.from(await r.arrayBuffer());
}

/** For the app's picker: which styles exist and whether the owner's remixed voice for each is in his account. */
export async function listVoiceStyles(): Promise<{ key: string; label: string; desc: string; remix: boolean; available: boolean }[]> {
  const key = elevenKey();
  let list: any[] = [];
  if (key) { try { list = await voices(key); } catch { /* shown as not remixed */ } }
  return VOICE_STYLES.map(s => ({ key: s.key, label: s.label, desc: s.desc, available: Boolean(key) && list.length > 0, remix: false }));
}

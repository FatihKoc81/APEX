// Speech to text with Whisper (owner request 2026-11-26: "sesimi hep yanlış anlıyor… senin gibi güzel
// anlasın, kısık sesle söylesem bile"). The app records the dictation itself and sends the audio here;
// Groq's free Whisper large-v3 turbo transcribes it (much better than the phone's recognizer on quiet,
// fast Turkish speech). Audio is never stored or logged.
import { providerConfigs } from "./llm.js";
import { log, sanitizeError } from "./logger.js";

export class TranscribeError extends Error { constructor(public status: number, public code: string, message: string) { super(message); } }

/** Words that steer Whisper towards the owner's vocabulary (names it would otherwise misspell). */
const HINT = "APEX, GitHub, Render, Cloudflare, OpenAI, Gemini, Groq, görsel, uygulama, birleştir, limuzin.";

// Whisper invents these on silence, noise or music (seen live 2026-11-26: a plain tone → "Altyazı M.K.").
const HALLUCINATIONS = [/^altyaz[ıi]([\s.:]|$)/, /izledi[ğg]iniz i[çc]in te[şs]ekk[üu]r/i, /abone olmay[ıi] unutmay[ıi]n/i,
  /^(m\.?k\.?|\.+|…|-+)$/i, /^(teşekkürler|teşekkür ederim)[.!]?$/i, /altyaz[ıi] (m\.?k|by|:)/i, /amara\.org/i, /^\[.*\]$/];
export function cleanTranscript(text: string): string {
  const t = text.replace(/\s+/g, " ").trim();
  const low = t.toLocaleLowerCase("tr");
  return HALLUCINATIONS.some(re => re.test(low)) ? "" : t;
}

export type TranscribeOptions = {
  /** ISO code; null = let Whisper detect the language (live dubbing of any language). Default "tr". */
  language?: string | null;
  prompt?: string;
  /** Ask for verbose_json and return the detected language and the speech probability. */
  verbose?: boolean;
  timeoutMs?: number;
};
export type TranscribeResult = { text: string; model: string; ms: number; language?: string; noSpeech?: number; duration?: number };

export async function transcribe(audioBase64: string, mimeType: string, requestId?: string, opts: TranscribeOptions = {}): Promise<TranscribeResult> {
  const groq = providerConfigs().find(c => c.id === "groq");
  if (!groq?.key) throw new TranscribeError(503, "no_transcriber", "Sunucuda ses tanıma için Groq anahtarı yok.");
  const bytes = Buffer.from(audioBase64, "base64");
  if (bytes.length < 800) throw new TranscribeError(400, "audio_too_short", "Ses kaydı çok kısa.");
  const model = process.env.APEX_WHISPER_MODEL || "whisper-large-v3-turbo";
  const ext = /webm/.test(mimeType) ? "webm" : /ogg/.test(mimeType) ? "ogg" : /wav/.test(mimeType) ? "wav" : /mpeg|mp3/.test(mimeType) ? "mp3" : "m4a";
  const form = new FormData();
  form.append("file", new Blob([bytes], { type: mimeType || "audio/mp4" }), `ses.${ext}`);
  form.append("model", model);
  const language = opts.language === undefined ? "tr" : opts.language;
  if (language) form.append("language", language);
  form.append("temperature", "0");
  form.append("response_format", opts.verbose ? "verbose_json" : "json");
  const prompt = opts.prompt ?? HINT;
  if (prompt) form.append("prompt", prompt);
  const t0 = Date.now();
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), opts.timeoutMs ?? 45_000);
  try {
    const base = (groq.baseUrl || "https://api.groq.com/openai/v1").replace(/\/+$/, "");
    const r = await fetch(`${base}/audio/transcriptions`, { method: "POST", headers: { authorization: `Bearer ${groq.key}` }, body: form, signal: ctrl.signal });
    const data: any = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(`Groq HTTP ${r.status}: ${String(data?.error?.message ?? "").slice(0, 200)}`);
    const text = cleanTranscript(String(data?.text ?? ""));
    const ms = Date.now() - t0;
    log.info("transcribe.ok", { requestId, model, bytes: bytes.length, ms, chars: text.length });
    if (!opts.verbose) return { text, model, ms };
    const segs: any[] = Array.isArray(data?.segments) ? data.segments : [];
    // Average "no speech" probability over the segments, weighted by their length (music, effects).
    let w = 0, sum = 0;
    for (const sg of segs) { const d = Math.max(0.01, Number(sg?.end ?? 0) - Number(sg?.start ?? 0)); w += d; sum += d * Number(sg?.no_speech_prob ?? 0); }
    return { text, model, ms, language: String(data?.language ?? "").toLowerCase() || undefined, noSpeech: w ? sum / w : undefined, duration: Number(data?.duration) || undefined };
  } catch (e: any) {
    log.warn("transcribe.failed", { requestId, model, error: sanitizeError(e?.name === "AbortError" ? "timeout" : e?.message) });
    throw new TranscribeError(502, "transcribe_failed", "Ses yazıya çevrilemedi. Biraz sonra tekrar deneyin.");
  } finally { clearTimeout(timer); }
}

// Live dubbing (owner request 2026-11-27, app "Canlı Dublaj" in livedub/): the TV/phone app captures the audio
// another app plays (AudioPlaybackCapture), cuts it at pauses and sends each piece here. Whisper (Groq, free)
// detects the language and transcribes it, a fast free model translates it into short spoken Turkish, and the
// app speaks it with an on-device Turkish voice per speaker. Audio and text are never stored or logged.
import { chat, type ProviderId } from "./llm.js";
import { transcribe, TranscribeError } from "./transcribe.js";
import { log, sanitizeError } from "./logger.js";

export const LIVEDUB_SYSTEM_PROMPT =
  "Sen canlı film dublajı yapan bir çevirmensin. Sana bir film ya da videodan konuşma satırı gelecek; " +
  "onu doğal, akıcı, konuşma dilinde Türkçeye çevir. Yalnızca çeviriyi yaz: açıklama, tırnak, konuşmacı adı, " +
  "not ekleme. Çeviri sesli okunacak ve orijinal süreye sığmalı: kısa tut, anlamı koru, gerekirse sadeleştir. " +
  "Küfür ve argoyu yumuşatmadan ama doğal Türkçe karşılığıyla çevir. Önceki satırlar yalnızca bağlam içindir, onları çevirme.";

// Whisper language names (verbose_json) and codes for Turkish.
const TURKISH = new Set(["tr", "turkish"]);

export type LiveDubResult = {
  text: string;        // Turkish line to speak ("" = nothing to say)
  source: string;      // what was heard
  language?: string;   // detected source language
  skipped?: "silence" | "turkish" | "empty";
  sttMs: number;
  translateMs: number;
  provider?: string;
};

export async function liveDubSegment(input: {
  audio: string; mimeType: string; context: string[]; sourceLang?: string; provider?: ProviderId; requestId?: string;
}): Promise<LiveDubResult> {
  const stt = await transcribe(input.audio, input.mimeType, input.requestId, {
    language: input.sourceLang || null, prompt: "", verbose: true, timeoutMs: 20_000,
  });
  const source = stt.text;
  const base = { source, language: stt.language, sttMs: stt.ms, translateMs: 0 };
  const maxNoSpeech = Number(process.env.LIVEDUB_MAX_NO_SPEECH || 0.6);
  if (!source) return { ...base, text: "", skipped: "empty" };
  if ((stt.noSpeech ?? 0) > maxNoSpeech) return { ...base, text: "", skipped: "silence" };
  if (stt.language && TURKISH.has(stt.language)) return { ...base, text: "", skipped: "turkish" };

  const context = input.context.slice(-4).map(l => l.slice(0, 300)).filter(Boolean);
  const content = (context.length ? `Önceki satırlar (bağlam):\n${context.join("\n")}\n\n` : "") + `Çevrilecek satır:\n${source}`;
  const t0 = Date.now();
  try {
    const r = await chat({
      messages: [{ role: "user", content }], system: LIVEDUB_SYSTEM_PROMPT, provider: input.provider,
      maxTokens: 300, timeoutMs: 8_000, budgetMs: 15_000, requestId: input.requestId,
    });
    const text = cleanLine(r.reply);
    return { ...base, text, translateMs: Date.now() - t0, provider: r.provider };
  } catch (e: any) {
    log.warn("livedub.translate_failed", { requestId: input.requestId, error: sanitizeError(e?.message) });
    throw new TranscribeError(502, "translate_failed", "Çeviri yapılamadı. Biraz sonra tekrar denenecek.");
  }
}

/** Strips what models add around a translation: quotes, labels, markdown, think blocks. */
export function cleanLine(reply: string): string {
  return reply
    .replace(/<think>[\s\S]*?<\/think>/gi, "")
    .replace(/[*_`#]/g, "")
    .replace(/\s+/g, " ")
    .trim()
    .replace(/^["“”'«»]+|["“”'«»]+$/g, "")
    .replace(/^\s*(çeviri|türkçe|translation)\s*:\s*/i, "")
    .replace(/^["“”'«»]+|["“”'«»]+$/g, "")
    .trim();
}

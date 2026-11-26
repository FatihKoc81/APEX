// Image generation (owner request 2026-11-26: "araba bile çizemiyor").
//
// Default (free) engine: Cloudflare Workers AI Flux Schnell on the owner's own Cloudflare account
// (CLOUDFLARE_ACCOUNT_ID + CLOUDFLARE_AI_TOKEN); without it, or when it fails, Pollinations (no account;
// its anonymous tier answered with an off-prompt 768 px watermarked picture on 2026-11-26). If the owner writes "Open yapsın" /
// "OpenAI ile yap", the same picture is made with OpenAI's image model instead — that one is paid,
// so it only runs on that explicit word, never as an automatic fallback.
import { chat, providerConfigs, type ChatMessage } from "./llm.js";
import { log, sanitizeError } from "./logger.js";

export type ImageEngine = "free" | "openai";
export type ImageResult = { engine: "cloudflare" | "pollinations" | "openai"; label: string; model: string; mimeType: string; data: string; size: number; prompt: string };

export const IMAGE_REPLY_MARK = "Görsel hazır";

const NOUN = /(görsel|resim|resm|fotoğraf|foto($|\s)|çizim|illüstrasyon|logo|afiş|poster|duvar kağıdı|wallpaper|ikon|simge|karikatür|image|picture)/;
// Includes keyboard autocorrect / dictation slips seen on the owner's phone ("görseli olmuştur", 2026-11-26).
const VERB = /(ol[uü]?[sş]?t[uü]r|olmu[sş]tur|olu[sş]ur|yap|üret|uret|hazırla|hazirla|tasarla|çiz|ciz|ver|getir|göster|goster|gönder|gonder|istiyorum|lazım|(^|\s)at($|\s)|create|draw|generate|make)/;
const OPENAI_WORD = /\b(open ?ai|open|chatgpt|gpt|dall-?e)\b/;

const lower = (t: string) => t.toLocaleLowerCase("tr").trim();

/** "bir araba çiz", "kedi görseli oluştur", "logo yap" — not "görsel nedir?" or repo/GitHub orders. */
export function isImageRequest(text: string): boolean {
  const t = lower(text);
  if (!t || /(github|\brepo|\bdepo)/.test(t)) return false;
  if (/(nedir|nasıl|neden|ne demek)/.test(t)) return false;
  // JS \b is ASCII-only, so "ç" needs an explicit start-of-word check.
  if (/(^|[\s,.!])çiz(er|ebilir|sene|in|iver|er misin)?($|[\s,.!?])/.test(t)) return true;
  return NOUN.test(t) && VERB.test(t);
}

export function wantsOpenAI(text: string): boolean { return OPENAI_WORD.test(lower(text)); }

/**
 * Decide whether this turn makes an image and with which engine. A short follow-up like
 * "Beğenmedim, Open yapsın" right after an image reply redraws the previous request with OpenAI.
 */
export function imagePlan(messages: ChatMessage[]): { request: string; engine: ImageEngine } | null {
  const last = messages[messages.length - 1]?.content ?? "";
  if (isImageRequest(last)) return { request: last, engine: wantsOpenAI(last) ? "openai" : "free" };
  if (!wantsOpenAI(last) || !/(yap|çiz|oluştur|dene|üret|tekrar|bir daha)/.test(lower(last))) return null;
  const prevAssistant = [...messages.slice(0, -1)].reverse().find(m => m.role === "assistant");
  if (!prevAssistant?.content.startsWith(IMAGE_REPLY_MARK)) return null;
  const prevRequest = [...messages.slice(0, -1)].reverse().find(m => m.role === "user" && isImageRequest(m.content));
  return prevRequest ? { request: prevRequest.content, engine: "openai" } : null;
}

/** Image models understand English best: a free text model turns the order into a short English prompt. */
export async function englishPrompt(request: string): Promise<string> {
  try {
    const r = await chat({
      messages: [{ role: "user", content: request }],
      system: "Turn the user's image request into one short, vivid English prompt for an image generation model. " +
        "Output only the prompt, no quotes, no explanation, at most 60 words.",
      maxTokens: 200, timeoutMs: 15_000, budgetMs: 25_000,
    });
    const p = r.reply.replace(/^["'`]+|["'`]+$/g, "").replace(/\s+/g, " ").trim();
    return p && p.length < 600 ? p : request;
  } catch { return request; }
}

async function cloudflare(prompt: string, signal: AbortSignal): Promise<Omit<ImageResult, "prompt">> {
  const account = process.env.CLOUDFLARE_ACCOUNT_ID?.trim();
  const token = (process.env.CLOUDFLARE_AI_TOKEN || process.env.CLOUDFLARE_API_TOKEN)?.trim();
  if (!account || !token) throw new Error("Cloudflare Workers AI yapılandırılmamış");
  const model = process.env.CLOUDFLARE_IMAGE_MODEL || "@cf/black-forest-labs/flux-1-schnell";
  const r = await fetch(`https://api.cloudflare.com/client/v4/accounts/${encodeURIComponent(account)}/ai/run/${model}`, {
    method: "POST", signal,
    headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
    body: JSON.stringify({ prompt, steps: 8 }),
  });
  const data: any = await r.json().catch(() => ({}));
  const b64: string | undefined = data?.result?.image;
  if (!r.ok || !b64) throw new Error(`Cloudflare HTTP ${r.status}: ${String(data?.errors?.[0]?.message ?? "").slice(0, 200)}`);
  return { engine: "cloudflare", label: "Cloudflare Flux", model: model.split("/").pop()!, mimeType: "image/jpeg", data: b64, size: Buffer.from(b64, "base64").length };
}

export function cloudflareConfigured(): boolean {
  return Boolean(process.env.CLOUDFLARE_ACCOUNT_ID?.trim() && (process.env.CLOUDFLARE_AI_TOKEN || process.env.CLOUDFLARE_API_TOKEN)?.trim());
}

async function pollinations(prompt: string, signal: AbortSignal): Promise<Omit<ImageResult, "prompt">> {
  const base = (process.env.POLLINATIONS_BASE_URL || "https://image.pollinations.ai").replace(/\/+$/, "");
  const model = process.env.POLLINATIONS_MODEL || "flux";
  const seed = Math.floor(Math.random() * 1_000_000);
  const url = `${base}/prompt/${encodeURIComponent(prompt)}?width=1024&height=1024&nologo=true&private=true&model=${encodeURIComponent(model)}&seed=${seed}`;
  const token = process.env.POLLINATIONS_TOKEN?.trim();
  const r = await fetch(url, { signal, headers: token ? { authorization: `Bearer ${token}` } : {} });
  const type = r.headers.get("content-type") ?? "";
  if (!r.ok || !type.startsWith("image/")) throw new Error(`Pollinations HTTP ${r.status}: ${(await r.text().catch(() => "")).slice(0, 200)}`);
  const buf = Buffer.from(await r.arrayBuffer());
  return { engine: "pollinations", label: "Pollinations", model, mimeType: type.split(";")[0], data: buf.toString("base64"), size: buf.length };
}

async function openaiImage(prompt: string, signal: AbortSignal): Promise<Omit<ImageResult, "prompt">> {
  const cfg = providerConfigs().find(c => c.id === "openai");
  if (!cfg?.configured || !cfg.key) throw new Error("OpenAI anahtarı sunucuda yok");
  const model = process.env.OPENAI_IMAGE_MODEL || "gpt-image-1";
  const r = await fetch(`${cfg.baseUrl}/images/generations`, {
    method: "POST", signal,
    headers: { authorization: `Bearer ${cfg.key}`, "content-type": "application/json" },
    body: JSON.stringify({ model, prompt, size: "1024x1024", n: 1, quality: process.env.OPENAI_IMAGE_QUALITY || "medium" }),
  });
  const data: any = await r.json().catch(() => ({}));
  const b64: string | undefined = data?.data?.[0]?.b64_json;
  if (!r.ok || !b64) throw new Error(`OpenAI HTTP ${r.status}: ${String(data?.error?.message ?? "").slice(0, 200)}`);
  return { engine: "openai", label: "OpenAI", model, mimeType: "image/png", data: b64, size: Buffer.from(b64, "base64").length };
}

export async function generateImage(request: string, engine: ImageEngine, requestId?: string): Promise<ImageResult> {
  const prompt = await englishPrompt(request);
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), Number(process.env.APEX_IMAGE_TIMEOUT_MS ?? 120_000));
  try {
    let out: Omit<ImageResult, "prompt">;
    if (engine === "openai") out = await openaiImage(prompt, ctrl.signal);
    else if (cloudflareConfigured()) {
      try { out = await cloudflare(prompt, ctrl.signal); }
      catch (e: any) {
        if (ctrl.signal.aborted) throw e;
        log.warn("image.cloudflare_failed", { requestId, error: sanitizeError(e?.message) });
        out = await pollinations(prompt, ctrl.signal);
      }
    } else out = await pollinations(prompt, ctrl.signal);
    log.info("image.ok", { requestId, engine, model: out.model, bytes: out.size });
    return { ...out, prompt };
  } catch (e: any) {
    log.warn("image.failed", { requestId, engine, error: sanitizeError(e?.name === "AbortError" ? "timeout" : e?.message) });
    throw e;
  } finally { clearTimeout(timer); }
}

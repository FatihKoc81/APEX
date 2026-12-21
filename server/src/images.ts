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
  // Gallery / photo→video orders belong to the app's V panel, never a new picture (owner 2026-12-04).
  if (/galeri|videoya|video yap|video oluştur|videoya dönüştür/.test(t)) return false;
  // JS \b is ASCII-only, so "ç" needs an explicit start-of-word check.
  if (/(^|[\s,.!])çiz(er|ebilir|sene|in|iver|er misin)?($|[\s,.!?])/.test(t)) return true;
  return NOUN.test(t) && VERB.test(t);
}

// Plain toLowerCase: the Turkish locale turns "OpenAI" into "openaı" (dotless ı), which never matched.
export function wantsOpenAI(text: string): boolean { return OPENAI_WORD.test(text.toLowerCase()); }

// A follow-up that changes the last picture ("aslan resmi olsun", "teker sayısı fazla olsun", "rengi mavi olsun").
const EDIT = /(olsun|olmasın|ekle|çıkar|cikar|kaldır|kaldir|değiştir|degistir|yerine|daha |biraz|yap |yapsın|koy|renk|rengi|büyük|küçük|fazla|az olsun|tekrar|bir daha|yeniden)/;

/**
 * Decide whether this turn makes an image, with which engine, and from which requests. Follow-ups right
 * after an image reply ("Open yapsın", "aslan resmi olsun ve teker sayısı fazla olsun") redraw the picture
 * with all earlier requests of that picture, so changes add up instead of starting over.
 */
const FILLER = /(görsel\w*|resim\w*|resm\w*|fotoğraf\w*|foto\w*|çizim\w*|image|picture|istiyorum|isterim|lazım|ver\w*|yap\w*|oluştur\w*|olustur\w*|üret\w*|çiz\w*|ciz\w*|göster\w*|gönder\w*|bana|bir|bunu|şunu|onu|lütfen|şimdi|artık|hadi|olarak|yazı|yazi|metin|değil|degil|prompt|ile|da|de|ki|ama|sadece|direkt|direk)/g;

/** An image request without a subject of its own ("görsel ver, yazı değil"). */
export function isVagueImageRequest(text: string): boolean {
  return lower(text).replace(FILLER, " ").replace(/[^\p{L}\p{N}]+/gu, "").length < 4;
}

export function imagePlan(messages: ChatMessage[]): { request: string; requests: string[]; engine: ImageEngine } | null {
  const last = messages[messages.length - 1]?.content ?? "";
  const t = lower(last);
  const prev = messages.slice(0, -1);
  const prevAssistant = [...prev].reverse().find(m => m.role === "assistant");
  const afterImage = Boolean(prevAssistant?.content.startsWith(IMAGE_REPLY_MARK));
  // Earlier user requests of the current picture: walk back while the turns are image turns.
  const chain: string[] = [];
  if (afterImage) {
    for (let i = prev.length - 1; i >= 0; i--) {
      const m = prev[i];
      if (m.role === "assistant") { if (!m.content.startsWith(IMAGE_REPLY_MARK)) break; continue; }
      chain.unshift(m.content);
      if (isImageRequest(m.content)) break; // the request that started this picture
    }
  }
  const engine: ImageEngine = wantsOpenAI(last) ? "openai" : "free";
  // "Görsel istiyorum, yazı değil" names no subject (owner, 2026-11-28): the subject is in the turns before it.
  if (isImageRequest(last) && !afterImage && isVagueImageRequest(last)) {
    const before = prev.filter(m => m.role === "user").slice(-3).map(m => m.content).filter(c => c.length <= 400);
    if (before.length) return { request: before[0], requests: [...before, last], engine };
  }
  if (isImageRequest(last) && !afterImage) return { request: last, requests: [last], engine };
  if (afterImage && !/\?\s*$/.test(t) && last.length <= 400 && (isImageRequest(last) || EDIT.test(t) || wantsOpenAI(last))) {
    // "Open yapsın" alone only switches the engine; any other text is a change to the picture.
    const onlyEngine = wantsOpenAI(last) && last.toLowerCase().replace(OPENAI_WORD, "").replace(/(yapsın|yap|çiz|dene|ile|bir|daha|tekrar|beğenmedim|begenmedim|,|\.)/g, "").trim().length < 3;
    const requests = onlyEngine ? chain : [...chain, last];
    if (requests.length) return { request: requests[0], requests, engine };
  }
  if (isImageRequest(last)) return { request: last, requests: [last], engine };
  return null;
}

/** Image models understand English best: a free text model turns the order (and its changes) into one English prompt. */
// A prompt writer that refuses ("I can't help with that") must not become the picture's prompt.
const REFUSAL_RE = /^(i can['’]?t|i cannot|i['’]?m sorry|sorry|i am unable|i won['’]?t|as an ai)/i;

export async function englishPrompt(requests: string | string[]): Promise<string> {
  const list = (Array.isArray(requests) ? requests : [requests]).filter(Boolean).slice(-6);
  const content = list.length === 1 ? list[0]
    : "Original request and the user's later changes, in order (apply every change):\n" + list.map((r, i) => `${i + 1}. ${r}`).join("\n");
  try {
    const r = await chat({
      messages: [{ role: "user", content }],
      system: "Turn the user's image request into one vivid English prompt for an image generation model. " +
        "If later changes are listed, merge them all into the original subject (keep what was not changed). " +
        "Voice dictation may garble words: pick the most plausible object (e.g. 'kırmızı birliğimizin' after a car request = 'red limousine'). " +
        "Output only the prompt, no quotes, no explanation, at most 70 words.",
      provider: (process.env.APEX_IMAGE_PROMPT_PROVIDER as any) || "groq",
      maxTokens: 300, timeoutMs: 15_000, budgetMs: 25_000,
    });
    const p = r.reply.replace(/<think>[\s\S]*?<\/think>/g, "").replace(/^["'`]+|["'`]+$/g, "").replace(/\s+/g, " ").trim();
    return p && p.length < 700 && !REFUSAL_RE.test(p) ? p : list.join(". ");
  } catch { return list.join(". "); }
}

async function cloudflareModel(model: string, prompt: string, signal: AbortSignal): Promise<Omit<ImageResult, "prompt">> {
  const account = process.env.CLOUDFLARE_ACCOUNT_ID?.trim();
  const token = (process.env.CLOUDFLARE_AI_TOKEN || process.env.CLOUDFLARE_API_TOKEN)?.trim();
  if (!account || !token) throw new Error("Cloudflare Workers AI yapılandırılmamış");
  const flux = /flux/.test(model);
  const r = await fetch(`https://api.cloudflare.com/client/v4/accounts/${encodeURIComponent(account)}/ai/run/${model}`, {
    method: "POST", signal,
    headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
    body: JSON.stringify(flux ? { prompt, steps: 8 } : { prompt, width: 1024, height: 1024 }),
  });
  const type = r.headers.get("content-type") ?? "";
  const label = flux ? "Cloudflare Flux" : "Cloudflare SDXL";
  if (r.ok && type.startsWith("image/")) {
    const buf = Buffer.from(await r.arrayBuffer());
    return { engine: "cloudflare", label, model: model.split("/").pop()!, mimeType: type.split(";")[0], data: buf.toString("base64"), size: buf.length };
  }
  const data: any = await r.json().catch(() => ({}));
  const b64: string | undefined = data?.result?.image;
  if (!r.ok || !b64) throw new Error(`Cloudflare HTTP ${r.status}: ${String(data?.errors?.[0]?.message ?? "").slice(0, 200)}`);
  return { engine: "cloudflare", label, model: model.split("/").pop()!, mimeType: "image/jpeg", data: b64, size: Buffer.from(b64, "base64").length };
}

/** Flux first; its prompt filter flagged a harmless "red limousine with a lion" on 2026-11-26, so SDXL is next. */
async function cloudflare(prompt: string, signal: AbortSignal, requestId?: string): Promise<Omit<ImageResult, "prompt">> {
  const models = [process.env.CLOUDFLARE_IMAGE_MODEL || "@cf/black-forest-labs/flux-1-schnell",
    process.env.CLOUDFLARE_IMAGE_FALLBACK_MODEL || "@cf/bytedance/stable-diffusion-xl-lightning"];
  let lastError: unknown;
  for (const m of models) {
    try { return await cloudflareModel(m, prompt, signal); }
    catch (e: any) {
      lastError = e;
      if (signal.aborted) break;
      log.warn("image.cloudflare_failed", { requestId, model: m.split("/").pop(), error: sanitizeError(e?.message) });
    }
  }
  throw lastError;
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

let openaiImageModel: string | undefined;
export function resetOpenAIImageModel() { openaiImageModel = undefined; }

/** Newest gpt-image model the account can use, else dall-e-3 ("gpt-image-1 does not exist" on 2026-11-26). */
export function pickOpenAIImageModel(ids: string[]): string | undefined {
  const gpt = ids.filter(i => /^gpt-image/.test(i)).sort((a, b) => b.localeCompare(a, undefined, { numeric: true }));
  const nonMini = gpt.filter(i => !/mini/.test(i));
  return nonMini[0] ?? gpt[0] ?? ids.find(i => i === "dall-e-3") ?? ids.find(i => /^dall-e/.test(i));
}

async function openaiImageOnce(cfg: { baseUrl?: string; key?: string }, model: string, prompt: string, signal: AbortSignal) {
  const dalle = /^dall-e/.test(model);
  const body = dalle ? { model, prompt, size: "1024x1024", n: 1, response_format: "b64_json" }
    : { model, prompt, size: "1024x1024", n: 1, quality: process.env.OPENAI_IMAGE_QUALITY || "medium" };
  const r = await fetch(`${cfg.baseUrl}/images/generations`, {
    method: "POST", signal, headers: { authorization: `Bearer ${cfg.key}`, "content-type": "application/json" }, body: JSON.stringify(body),
  });
  const data: any = await r.json().catch(() => ({}));
  return { ok: r.ok, status: r.status, b64: data?.data?.[0]?.b64_json as string | undefined, message: String(data?.error?.message ?? "") };
}

async function openaiImage(prompt: string, signal: AbortSignal, requestId?: string): Promise<Omit<ImageResult, "prompt">> {
  const cfg = providerConfigs().find(c => c.id === "openai");
  if (!cfg?.configured || !cfg.key) throw new Error("OpenAI anahtarı sunucuda yok");
  let model = openaiImageModel ?? process.env.OPENAI_IMAGE_MODEL ?? "gpt-image-1";
  let res = await openaiImageOnce(cfg, model, prompt, signal);
  if (!res.ok && /does not exist|not found|model|verified|access/i.test(res.message)) {
    const list = await fetch(`${cfg.baseUrl}/models`, { headers: { authorization: `Bearer ${cfg.key}` }, signal }).then(r => r.json()).catch(() => ({}));
    const ids: string[] = (list?.data ?? []).map((m: any) => String(m?.id ?? "")).filter((i: string) => i && i !== model);
    const pick = pickOpenAIImageModel(ids);
    if (pick) {
      log.warn("image.openai_model_replaced", { requestId, from: model, to: pick });
      model = pick; res = await openaiImageOnce(cfg, model, prompt, signal);
      if (res.ok && res.b64) openaiImageModel = model;
    }
  }
  if (!res.ok || !res.b64) throw new Error(`OpenAI HTTP ${res.status}: ${res.message.slice(0, 200)}`);
  return { engine: "openai", label: "OpenAI", model, mimeType: "image/png", data: res.b64, size: Buffer.from(res.b64, "base64").length };
}

/** Cloudflare refused the prompt as NSFW and Pollinations only sent back its small placeholder (2026-11-27: 41 KB). */
export class ImageBlockedError extends Error {}

export async function generateImage(request: string | string[], engine: ImageEngine, requestId?: string): Promise<ImageResult> {
  const prompt = await englishPrompt(request);
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), Number(process.env.APEX_IMAGE_TIMEOUT_MS ?? 120_000));
  try {
    let out: Omit<ImageResult, "prompt">;
    if (engine === "openai") out = await openaiImage(prompt, ctrl.signal, requestId);
    else if (cloudflareConfigured()) {
      try { out = await cloudflare(prompt, ctrl.signal, requestId); }
      catch (e: any) {
        if (ctrl.signal.aborted) throw e;
        out = await pollinations(prompt, ctrl.signal);
        // After an NSFW refusal Pollinations answers with a small filler picture instead of the request.
        if (/nsfw/i.test(String(e?.message)) && out.size < Number(process.env.POLLINATIONS_MIN_BYTES ?? 60_000)) {
          throw new ImageBlockedError("blocked"); // refused by the filter: never sent to an unfiltered engine
        }
      }
    } else out = await pollinations(prompt, ctrl.signal);
    log.info("image.ok", { requestId, engine: out.engine, model: out.model, bytes: out.size });
    return { ...out, prompt };
  } catch (e: any) {
    log.warn("image.failed", { requestId, engine, error: sanitizeError(e?.name === "AbortError" ? "timeout" : e?.message) });
    throw e;
  } finally { clearTimeout(timer); }
}

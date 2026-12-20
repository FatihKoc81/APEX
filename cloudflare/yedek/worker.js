// APEX yedek sunucusu (owner 2026-12-20: "Render hakkı bitince Cloudflare geçsin, yenilenince tekrar Render").
// Cloudflare Workers free plan. The app calls Render first; when Render is down/suspended it retries here.
// Same device tokens as Render (HMAC with APEX_TOKEN_SECRET), same JSON shapes for the routes it serves:
// /health, /auth/*, /providers, /chat (text + images, free provider fallback), /voice/styles, /voice/tts, /voice/read.
// Also /voice/cover ("Sesimle çevir", owner 2026-12-20): passed straight to the APEX Klon Modal app with its own key KLON_YEDEK_KEY.
// Other long-running work (görevler, dublaj, video, ses klonu eğitimi…) needs Render; those routes answer 503 "fallback_unavailable".
//
// Keys: SEALED (plain binding) is the JSON of provider keys, encrypted by .github/workflows/cloudflare-yedek.yml with
// cloudflare/yedek/anahtar.pub.pem; SEALED_KEY (secret) is the private key. A secret set in the Cloudflare dashboard
// with the same name (e.g. APEX_TOKEN_SECRET, GEMINI_API_KEY) always wins.

const VERSION = "yedek-1";
const KEY_NAMES = ["APEX_TOKEN_SECRET", "APEX_ENROLLMENT_CODE", "GEMINI_API_KEY", "GROQ_API_KEY", "OPENROUTER_API_KEY",
  "OPENAI_API_KEY", "ELEVENLABS_API_KEY", "ELEVENLABS_SELF_VOICE_ID", "KLON_YEDEK_KEY", "APEX_KLON_URL"];
const KLON_URL = "https://fatihkoc7--apex-klon-web.us-east.modal.run";   // same default as server/src/proclone.ts
export const COVER_STYLES = ["auto", "dogal", "fikret", "kiper"];

export const SYSTEM_PROMPT =
  "Sen APEX'sin: çoklu yapay zekâ destekli bir komuta merkezi asistanı. Kullanıcıya varsayılan olarak Türkçe, " +
  "açık, doğrudan ve doğru yanıt ver. Basit sorulara kısa cevap ver; gerektiğinde madde ve kod blokları kullan. " +
  "Bilmediğin bir şeyi uydurma, emin değilsen söyle. Yapmadığın bir dış işlemi yapılmış gibi anlatma. " +
  "Kullanıcı bir iş isterse ona 'şunu yapın' diye talimat verme; metin, kod veya dosya olarak işi doğrudan kendin yap.";

export const PROVIDERS = [
  { id: "gemini", label: "Google Gemini", key: "GEMINI_API_KEY", base: "https://generativelanguage.googleapis.com/v1beta/openai",
    models: ["gemini-2.5-flash", "gemini-2.5-flash-lite"], vision: true },
  { id: "groq", label: "Groq", key: "GROQ_API_KEY", base: "https://api.groq.com/openai/v1",
    models: ["llama-3.3-70b-versatile", "openai/gpt-oss-120b", "moonshotai/kimi-k2-instruct"], vision: false },
  { id: "openrouter", label: "OpenRouter", key: "OPENROUTER_API_KEY", base: "https://openrouter.ai/api/v1",
    models: ["openrouter/free"], vision: true },
  { id: "openai", label: "OpenAI / ChatGPT", key: "OPENAI_API_KEY", base: "https://api.openai.com/v1",
    models: ["gpt-4.1-mini"], vision: true },
];

export const VOICE_STYLES = [
  { key: "fikret", label: "Fikret tarzı", desc: "Sıcak, doğal, sohbet eder gibi",
    settings: { stability: 0.5, similarity_boost: 1.0, style: 0.3, use_speaker_boost: true, speed: 0.95 } },
  { key: "kiper", label: "Kiper tarzı", desc: "Ağır, derin, duygulu, şiir okur gibi",
    settings: { stability: 0.4, similarity_boost: 1.0, style: 0.5, use_speaker_boost: true, speed: 0.85 } },
];

// ---- helpers -------------------------------------------------------------------
const enc = new TextEncoder(), dec = new TextDecoder();
const json = (body, status = 200, headers = {}) => new Response(JSON.stringify(body), {
  status, headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store", "x-apex-server": "cloudflare", ...headers } });
const b64 = s => Uint8Array.from(atob(s.replace(/\s+/g, "")), c => c.charCodeAt(0));
const b64url = bytes => btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const fromB64url = s => b64(s.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((s.length + 3) % 4));

let keyCache = null;
export function resetCache() { keyCache = null; }

/** Provider keys: sealed blob from GitHub secrets, overridden by any dashboard secret of the same name. */
export async function keys(env) {
  if (keyCache) return keyCache;
  const out = {};
  if (env.SEALED && env.SEALED_KEY) {
    try {
      const sealed = JSON.parse(env.SEALED);
      const der = b64(String(env.SEALED_KEY).replace(/-----[^-]+-----/g, ""));
      const priv = await crypto.subtle.importKey("pkcs8", der, { name: "RSA-OAEP", hash: "SHA-256" }, false, ["decrypt"]);
      const kiv = new Uint8Array(await crypto.subtle.decrypt({ name: "RSA-OAEP" }, priv, b64(sealed.k)));
      const aes = await crypto.subtle.importKey("raw", kiv.slice(0, 32), { name: "AES-CBC" }, false, ["decrypt"]);
      const plain = await crypto.subtle.decrypt({ name: "AES-CBC", iv: kiv.slice(32, 48) }, aes, b64(sealed.d));
      const obj = JSON.parse(dec.decode(plain));
      for (const k of KEY_NAMES) if (typeof obj[k] === "string" && obj[k].trim()) out[k] = obj[k].trim();
    } catch { console.log("sealed_keys_failed"); }
  }
  for (const k of KEY_NAMES) if (typeof env[k] === "string" && env[k].trim()) out[k] = env[k].trim();
  keyCache = out;
  return out;
}

async function sha256hex(s) {
  return [...new Uint8Array(await crypto.subtle.digest("SHA-256", enc.encode(s)))].map(b => b.toString(16).padStart(2, "0")).join("");
}
/** Same signing secret as server/src/auth.ts. */
async function signingSecret(k) {
  if (k.APEX_TOKEN_SECRET) return k.APEX_TOKEN_SECRET;
  return k.APEX_ENROLLMENT_CODE ? sha256hex("apex-device-token:" + k.APEX_ENROLLMENT_CODE) : null;
}
async function hmac(secret, payload) {
  const key = await crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return b64url(new Uint8Array(await crypto.subtle.sign("HMAC", key, enc.encode(payload))));
}
function sameString(a, b) {
  if (a.length !== b.length) return false;
  let x = 0; for (let i = 0; i < a.length; i++) x |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return x === 0;
}
export async function issueToken(k, id, name) {
  const secret = await signingSecret(k);
  if (!secret) return null;
  const payload = b64url(enc.encode(JSON.stringify({ d: id, n: name, iat: Math.floor(Date.now() / 1000), r: b64url(crypto.getRandomValues(new Uint8Array(6))) })));
  return `apx1.${payload}.${await hmac(secret, payload)}`;
}
export async function verifyToken(k, token) {
  const parts = String(token || "").split(".");
  if (parts.length !== 3 || parts[0] !== "apx1") return null;
  const secret = await signingSecret(k);
  if (!secret || !sameString(await hmac(secret, parts[1]), parts[2])) return null;
  try {
    const p = JSON.parse(dec.decode(fromB64url(parts[1])));
    return typeof p.d === "string" ? { id: p.d, name: String(p.n || "Android cihaz") } : null;
  } catch { return null; }
}

// ---- chat ----------------------------------------------------------------------
function buildMessages(messages, attachments, vision) {
  const out = [{ role: "system", content: SYSTEM_PROMPT }];
  let total = 0; const kept = [];
  for (let i = messages.length - 1; i >= 0; i--) { total += messages[i].content.length; if (total > 60_000 && kept.length) break; kept.unshift(messages[i]); }
  kept.forEach((m, i) => {
    if (i === kept.length - 1 && m.role === "user") {
      let text = m.content;
      const parts = [];
      for (const a of attachments) {
        const mt = String(a.mimeType || "");
        if (mt.startsWith("image/")) { if (vision) parts.push({ type: "image_url", image_url: { url: `data:${mt};base64,${a.data}` } }); }
        else if (mt.startsWith("text/") || /json|xml|csv|javascript/.test(mt)) {
          try { text += `\n\n--- ${a.name} ---\n${dec.decode(b64(a.data)).slice(0, 40_000)}`; } catch { /* skip */ }
        }
      }
      out.push(parts.length ? { role: "user", content: [{ type: "text", text: text || "Bu görseli açıkla." }, ...parts] } : { role: "user", content: text });
    } else out.push({ role: m.role, content: m.content });
  });
  return out;
}

async function callProvider(p, key, model, messages, signal) {
  const r = await fetch(p.base + "/chat/completions", {
    method: "POST", signal,
    headers: { authorization: `Bearer ${key}`, "content-type": "application/json", ...(p.id === "openrouter" ? { "x-title": "APEX" } : {}) },
    body: JSON.stringify({ model, messages, max_tokens: 4096 }),
  });
  if (!r.ok) { const t = (await r.text().catch(() => "")).slice(0, 200); const e = new Error(`HTTP ${r.status}`); e.status = r.status; e.modelIssue = /model/i.test(t) && (r.status === 400 || r.status === 404); throw e; }
  const data = await r.json();
  const reply = data?.choices?.[0]?.message?.content;
  const text = Array.isArray(reply) ? reply.map(x => x?.text || "").join("") : String(reply || "");
  if (!text.trim()) throw Object.assign(new Error("boş yanıt"), { status: 502 });
  return { text, model: data.model || model };
}

export async function chat(k, body) {
  const images = (body.attachments || []).some(a => String(a.mimeType || "").startsWith("image/"));
  let order = PROVIDERS.filter(p => k[p.key] && (!images || p.vision));
  if (body.provider && body.provider !== "auto") {
    const req = order.find(p => p.id === body.provider);
    if (req) order = body.strict ? [req] : [req, ...order.filter(p => p !== req)];
  }
  if (!order.length) return { status: 503, body: { error: "Yedek sunucuda yapay zekâ anahtarı yok", code: "no_provider" } };
  const t0 = Date.now(), attempts = [];
  for (const p of order) {
    for (const model of p.models) {
      if (Date.now() - t0 > 100_000) break;
      try {
        const out = await callProvider(p, k[p.key], model, buildMessages(body.messages, body.attachments || [], p.vision), AbortSignal.timeout(45_000));
        attempts.push({ provider: p.id, ok: true, latencyMs: Date.now() - t0 });
        return { status: 200, body: { reply: out.text, provider: p.id, providerLabel: p.label + " (yedek)", model: out.model,
          latencyMs: Date.now() - t0, fallbackUsed: attempts.length > 1, attempts } };
      } catch (e) {
        attempts.push({ provider: p.id, ok: false, error: String(e?.message || "hata").slice(0, 120) });
        if (!e?.modelIssue) break;   // only a missing model tries the provider's next model
      }
    }
  }
  return { status: 502, body: { error: "Yapay zekâ sağlayıcılarının hiçbiri yanıt vermedi", code: "all_providers_failed", attempts } };
}

// ---- voice ---------------------------------------------------------------------
const ELEVEN = "https://api.elevenlabs.io/v1";
let voiceCache = null;
async function ownVoiceId(k) {
  if (k.ELEVENLABS_SELF_VOICE_ID) return k.ELEVENLABS_SELF_VOICE_ID;
  if (!voiceCache || Date.now() - voiceCache.at > 10 * 60_000) {
    const r = await fetch(ELEVEN + "/voices", { headers: { "xi-api-key": k.ELEVENLABS_API_KEY }, signal: AbortSignal.timeout(15_000) });
    if (!r.ok) throw new Error("eleven " + r.status);
    voiceCache = { at: Date.now(), voices: (await r.json()).voices || [] };
  }
  const cat = v => String(v?.category || "").toLowerCase();
  const v = voiceCache.voices.find(v => cat(v) === "cloned" && v?.is_owner !== false && !v?.sharing?.original_voice_id)
    || voiceCache.voices.find(v => cat(v) === "professional" && v?.is_owner === true);
  if (!v?.voice_id) throw new Error("eleven no voice");
  return v.voice_id;
}
export function poemBreaks(text) {
  return text.replace(/\r/g, "").split(/\n\s*\n+/).map(s => s.split("\n").map(l => l.trim()).filter(Boolean)
    .join(' <break time="0.8s" /> ')).filter(Boolean).join(' <break time="1.6s" /> ');
}
async function speakStyled(k, text, style, poem) {
  const id = await ownVoiceId(k);
  const r = await fetch(`${ELEVEN}/text-to-speech/${id}?output_format=mp3_44100_128`, {
    method: "POST", headers: { "xi-api-key": k.ELEVENLABS_API_KEY, "content-type": "application/json" },
    body: JSON.stringify({ text: poem ? poemBreaks(text) : text, model_id: "eleven_multilingual_v2", voice_settings: style.settings }),
    signal: AbortSignal.timeout(120_000),
  });
  if (!r.ok) throw new Error("eleven " + r.status);
  return r.arrayBuffer();
}
async function openaiTts(k, text) {
  const r = await fetch("https://api.openai.com/v1/audio/speech", {
    method: "POST", headers: { authorization: `Bearer ${k.OPENAI_API_KEY}`, "content-type": "application/json" },
    body: JSON.stringify({ model: "gpt-4o-mini-tts", voice: "marin", input: text, response_format: "mp3" }), signal: AbortSignal.timeout(30_000),
  });
  if (!r.ok) throw new Error("openai tts " + r.status);
  return r.arrayBuffer();
}
const audio = (buf, voice) => new Response(buf, { headers: { "content-type": "audio/mpeg", "cache-control": "no-store", "x-apex-voice": voice, "x-apex-server": "cloudflare" } });

// ---- routes --------------------------------------------------------------------
const NOT_HERE = () => json({ error: "Bu özellik şu an yedek sunucuda (Cloudflare) yok; Render açılınca yine çalışır.", code: "fallback_unavailable" }, 503);

export default {
  async fetch(request, env) {
    const url = new URL(request.url), path = url.pathname.replace(/\/+$/, "") || "/", method = request.method;
    const k = await keys(env);
    const configured = PROVIDERS.filter(p => k[p.key]).map(p => p.id);
    if (method === "GET" && (path === "/" || path === "/health"))
      return json({ ok: true, service: "APEX", version: VERSION, server: "cloudflare", fallback: true, providersConfigured: configured.length,
        providers: configured, enrollmentConfigured: Boolean(k.APEX_ENROLLMENT_CODE), tokensAccepted: Boolean(await signingSecret(k)) });
    if (method === "GET" && path === "/auth/status") return json({ enrollmentConfigured: Boolean(k.APEX_ENROLLMENT_CODE) });
    if (method === "POST" && path === "/auth/enroll") {
      const b = await request.json().catch(() => ({}));
      const invite = String(b?.inviteCode || "").trim();
      if (!invite) return json({ error: "Davet kodu gerekli" }, 400);
      if (!k.APEX_ENROLLMENT_CODE || !sameString(await sha256hex(invite), await sha256hex(k.APEX_ENROLLMENT_CODE)))
        return json({ error: "Davet kodu geçersiz veya sunucuda tanımlı değil" }, 403);
      const id = crypto.randomUUID();
      return json({ id, token: await issueToken(k, id, String(b?.deviceName || "Android cihaz").slice(0, 80)) }, 201);
    }

    const auth = String(request.headers.get("authorization") || "").replace(/^Bearer\s+/i, "").trim();
    if (!auth) return json({ error: "Cihaz yetkilendirmesi gerekli", code: "auth_required" }, 401);
    const device = await verifyToken(k, auth);
    if (!device) return json({ error: "Cihaz yetkisi geçersiz veya iptal edilmiş. Cihazı yeniden yetkilendirin.", code: "auth_invalid" }, 401);

    if (method === "GET" && path === "/auth/me") return json({ ok: true, device });
    if (method === "GET" && path === "/providers")
      return json(PROVIDERS.map(p => ({ provider: p.id, label: p.label, configured: Boolean(k[p.key]), sourceEnv: k[p.key] ? p.key : null,
        missing: k[p.key] ? [] : [p.key], model: p.models[0], healthy: true, cooldownUntil: null, lastError: null })));
    if (method === "POST" && path === "/chat") {
      const b = await request.json().catch(() => null);
      const msgs = Array.isArray(b?.messages) ? b.messages.filter(m => (m?.role === "user" || m?.role === "assistant") && typeof m.content === "string").slice(-80) : [];
      if (!msgs.length || msgs[msgs.length - 1].role !== "user") return json({ error: "Geçersiz sohbet isteği", code: "invalid_request" }, 400);
      const atts = Array.isArray(b.attachments) ? b.attachments.filter(a => a && typeof a.data === "string").slice(0, 40) : [];
      if (!msgs[msgs.length - 1].content.trim() && !atts.length) return json({ error: "Mesaj boş olamaz", code: "invalid_request" }, 400);
      const out = await chat(k, { messages: msgs, attachments: atts, provider: b.provider, strict: b.strict === true });
      return json(out.body, out.status);
    }
    if (method === "GET" && path === "/voice/styles")
      return json({ styles: VOICE_STYLES.map(s => ({ key: s.key, label: s.label, desc: s.desc, available: Boolean(k.ELEVENLABS_API_KEY), remix: false })) });
    if (method === "POST" && (path === "/voice/tts" || path === "/voice/read")) {
      const b = await request.json().catch(() => ({}));
      const text = typeof b?.text === "string" ? b.text.trim() : "";
      if (!text || text.length > 1500) return json({ error: "Geçersiz ses isteği", code: "invalid_request" }, 400);
      const style = VOICE_STYLES.find(s => s.key === String(b?.voiceStyle || "").trim().toLowerCase());
      if (style && k.ELEVENLABS_API_KEY) {
        try { return audio(await speakStyled(k, text, style, path === "/voice/read" && b?.style !== "duz"), "style:" + style.key); }
        catch { /* falls back below */ }
      }
      if (path === "/voice/read") return json({ error: "Kendi ses klonun ayarlı değil", code: "own_voice_off" }, 503);
      if (k.OPENAI_API_KEY) { try { return audio(await openaiTts(k, text), "openai"); } catch { /* below */ } }
      return json({ error: "Ses şu an üretilemedi", code: "tts_failed" }, 502);
    }
    // "Sesimle çevir" (owner 2026-12-20): same shapes as Render's /voice/cover; the Modal job does the work.
    if (path === "/voice/cover" || path.startsWith("/voice/cover/")) {
      if (!k.KLON_YEDEK_KEY) return NOT_HERE();
      const klon = (k.APEX_KLON_URL || KLON_URL).replace(/\/+$/, "");
      const kh = { authorization: `Bearer ${k.KLON_YEDEK_KEY}` };
      if (method === "POST" && path === "/voice/cover") {
        const len = Number(request.headers.get("content-length") || "0");
        if (len && len < 4096) return json({ error: "Ses dosyası boş", code: "invalid_request" }, 400);
        if (len > 60 * 1024 * 1024) return json({ error: "Dosya 60 MB'tan büyük", code: "invalid_request" }, 413);
        const style = COVER_STYLES.includes(url.searchParams.get("style")) ? url.searchParams.get("style") : "auto";
        const body = await request.arrayBuffer();
        if (body.byteLength < 4096) return json({ error: "Ses dosyası boş", code: "invalid_request" }, 400);
        const r = await fetch(`${klon}/cover/start?style=${style}`, { method: "POST", headers: { ...kh, "content-type": "application/octet-stream" },
          body, signal: AbortSignal.timeout(180_000) }).catch(() => null);
        if (!r) return json({ error: "Ses klonu yanıt vermedi", code: "clone_timeout" }, 504);
        if (r.status === 409) return json({ error: "Ses klonun henüz eğitilmedi", code: "clone_not_trained" }, 409);
        if (!r.ok) return json({ error: `Ses klonu HTTP ${r.status}`, code: "clone_failed" }, 502);
        const id = String((await r.json().catch(() => ({})))?.id || "");
        if (!/^fc-[A-Za-z0-9]+$/.test(id)) return json({ error: "Ses klonu iş kimliği vermedi", code: "clone_failed" }, 502);
        return json({ id }, 202);
      }
      const id = path.slice("/voice/cover/".length);
      if (method !== "GET" || !/^fc-[A-Za-z0-9]{1,64}$/.test(id)) return json({ error: "İş bulunamadı", code: "not_found" }, 404);
      const r = await fetch(`${klon}/cover/result?id=${encodeURIComponent(id)}`, { headers: kh, signal: AbortSignal.timeout(60_000) }).catch(() => null);
      if (!r) return json({ error: "Ses klonu yanıt vermedi", code: "clone_timeout" }, 504);
      if (r.status === 202) return json({ state: "running" }, 202);
      if (!r.ok) return json({ error: "Şarkı senin sesinle hazırlanamadı", code: "cover_failed" }, 502);
      const h = { "content-type": "audio/mpeg", "cache-control": "no-store", "x-apex-server": "cloudflare" };
      if (r.headers.get("x-apex-style")) { h["x-apex-style"] = r.headers.get("x-apex-style"); h["x-apex-style-auto"] = r.headers.get("x-apex-style-auto") || "0"; }
      return new Response(r.body, { headers: h });
    }
    return NOT_HERE();
  },
};

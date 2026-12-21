// APEX multi-provider chat router.
//
// Every provider is called server-side only. A chat request walks an ordered
// provider list; each attempt has its own timeout and the whole request has a
// total time budget. A failing provider is put on a short cooldown so the next
// request does not wait on it again.
import Anthropic from "@anthropic-ai/sdk";
import { log, sanitizeError } from "./logger.js";

export type ProviderId =
  | "openai" | "anthropic" | "gemini" | "openrouter" | "groq" | "deepseek"
  | "freellmapi" | "omniroute" | "9router" | "evren" | "heretic" | "lebrel" | "nvidia" | "amazon_ergo" | "kimi"
  | "deepseek_v41" | "muse_ember";

export type ChatRole = "user" | "assistant";
export type ChatMessage = { role: ChatRole; content: string };
export type Attachment = { name: string; mimeType: string; data: string };

export type ProviderConfig = {
  id: ProviderId;
  label: string;
  kind: "openai" | "anthropic";
  baseUrl?: string;
  key?: string;
  keyEnv: string | null;
  model: string;
  configured: boolean;
  missing: string[];
  /** Further ways to reach the same model, tried in order when the first one fails (no key / no credit / down). */
  alternates?: { baseUrl: string; key: string; model: string; via: string }[];
};

/** One way to reach a model: key env(s), endpoint, model id. `paid` routes are used only once the owner approves the provider. */
type Route = { via: string; keyEnvs: string[]; baseUrl: string; model: string; paid?: boolean };

type Def = {
  id: ProviderId; label: string; kind: "openai" | "anthropic";
  keyEnvs: string[]; baseUrl?: string; baseUrlEnv?: string;
  modelEnv: string; defaultModel: string;
  /** Never part of automatic fallback; used only when the owner picks it in the app. */
  explicitOnly?: boolean;
  /** Bills per token: joins automatic fallback (after the free lanes) only when approved, see approvedPaid(). */
  paid?: boolean;
  /** Only when the owner picks it in the model list: never in automatic fallback or agent lanes (not "uncensored"). */
  pickOnly?: boolean;
  /** Several ways to the same model (see Route); keyEnvs/baseUrl/defaultModel come from the first route. */
  routes?: Route[];
};

const DEFS: Def[] = [
  { id: "openai", label: "OpenAI / ChatGPT", kind: "openai", keyEnvs: ["OPENAI_API_KEY", "OPENAI_KEY"], baseUrl: "https://api.openai.com/v1", modelEnv: "OPENAI_MODEL", defaultModel: "gpt-4.1-mini" },
  { id: "anthropic", label: "Anthropic Claude", kind: "anthropic", keyEnvs: ["ANTHROPIC_API_KEY", "CLAUDE_API_KEY"], modelEnv: "ANTHROPIC_MODEL", defaultModel: "claude-opus-5-5" },
  { id: "gemini", label: "Google Gemini", kind: "openai", keyEnvs: ["GEMINI_API_KEY", "GOOGLE_API_KEY", "GOOGLE_GENERATIVE_AI_API_KEY"], baseUrl: "https://generativelanguage.googleapis.com/v1beta/openai", modelEnv: "GEMINI_MODEL", defaultModel: "gemini-2.5-flash" },
  { id: "openrouter", label: "OpenRouter", kind: "openai", keyEnvs: ["OPENROUTER_API_KEY"], baseUrl: "https://openrouter.ai/api/v1", modelEnv: "OPENROUTER_MODEL", defaultModel: "openrouter/free" },
  { id: "groq", label: "Groq", kind: "openai", keyEnvs: ["GROQ_API_KEY"], baseUrl: "https://api.groq.com/openai/v1", modelEnv: "GROQ_MODEL", defaultModel: "llama-3.3-70b-versatile" },
  { id: "deepseek", label: "DeepSeek", kind: "openai", keyEnvs: ["DEEPSEEK_API_KEY"], baseUrl: "https://api.deepseek.com/v1", modelEnv: "DEEPSEEK_MODEL", defaultModel: "deepseek-chat" },
  // EVREN (SSB, Türkiye): OpenAI-compatible gateway, keys start with evren_llm_. Free until 1 Dec 2026.
  { id: "evren", label: "EVREN", kind: "openai", keyEnvs: ["EVREN_API_KEY", "FK_EVREN_API_KEY"], baseUrl: "https://evren-llmapi.ssyz.org.tr/v1", baseUrlEnv: "EVREN_BASE_URL", modelEnv: "EVREN_MODEL", defaultModel: "deepseek-v4.1-flash" },
  // Uncensored ("heretic") open model on the owner's Modal account (owner decision 2026-11-27, Modal free credits,
  // spend limit $0). No safety filter, so it only answers when chosen explicitly; never in auto fallback or agent lanes.
  // Deployed by .github/workflows/heretic-modal.yml; scales to zero, so the first answer waits for a cold start.
  { id: "heretic", label: "Heretic (sansürsüz)", kind: "openai", keyEnvs: ["HERETIC_API_KEY"], baseUrlEnv: "HERETIC_BASE_URL", modelEnv: "HERETIC_MODEL", defaultModel: "heretic", explicitOnly: true },
  // Lebrel (owner request 2026-11-27): OpenAI-compatible gateway, uncensored DeepSeek V4.1 Flash. Balance $0 → only its
  // free daily window (18:00-22:00 Türkiye) answers. Explicit-only like Heretic: never in auto fallback or agent lanes.
  { id: "lebrel", label: "DeepSeek V4.1 Sansürsüz", kind: "openai", keyEnvs: ["LEBREL_API_KEY"], baseUrl: "https://attested.lebrel.ai/v1", baseUrlEnv: "LEBREL_BASE_URL", modelEnv: "LEBREL_MODEL", defaultModel: "lebrel/deepseek-v4.1-flash-uncensored", explicitOnly: true },
  // NVIDIA NIM (build.nvidia.com, owner request 2026-11-27): free developer API, keys start with nvapi-. Part of auto
  // fallback after the other free lanes; the working model is looked up from /models (MODEL_PREFERENCES.nvidia).
  { id: "nvidia", label: "NVIDIA NIM", kind: "openai", keyEnvs: ["NVIDIA_API_KEY", "NVAPI_KEY", "NIM_API_KEY"], baseUrl: "https://integrate.api.nvidia.com/v1", baseUrlEnv: "NVIDIA_BASE_URL", modelEnv: "NVIDIA_MODEL", defaultModel: "meta/llama-3.3-70b-instruct" },
  // Amazon Ergo 1.0 (1.1T MoE, coding/agents). Bedrock (AWS_BEARER_TOKEN_BEDROCK) when set, else OpenRouter's
  // amazon/ergo-1.0 with the existing OPENROUTER_API_KEY (~$1/$3 per 1M tokens). Paid, owner approved 2026-12-07.
  { id: "amazon_ergo", label: "Amazon Ergo 1.0", kind: "openai", keyEnvs: ["AWS_BEARER_TOKEN_BEDROCK", "OPENROUTER_API_KEY"], baseUrlEnv: "AMAZON_ERGO_BASE_URL", modelEnv: "AMAZON_ERGO_MODEL", defaultModel: "global.amazon.ergo-1.0", paid: true },
  // Kimi K3.1 Pro (Moonshot, OpenAI-compatible, $2/$10 per 1M tokens, 1M context). Paid, owner approved 2026-12-07.
  { id: "kimi", label: "Kimi K3.1 Pro", kind: "openai", keyEnvs: ["KIMI_API_KEY", "MOONSHOT_API_KEY"], baseUrl: "https://api.moonshot.ai/v1", baseUrlEnv: "KIMI_BASE_URL", modelEnv: "KIMI_MODEL", defaultModel: "kimi-k3.1-pro", paid: true },
  // Owner 2026-12-20 (TikTok screenshot, "Fable hariç diğer ikisini ekle Apexe"): two cheap models as their own rows.
  // DeepSeek V4.1 Flash: EVREN serves it free; OpenRouter / DeepSeek's own API bill per token, so those two routes join
  // only with APEX_APPROVED_PAID_PROVIDERS=deepseek_v41. DeepSeek's id "deepseek-flash" always points at the newest Flash (V4.1).
  { id: "deepseek_v41", label: "DeepSeek V4.1", kind: "openai", keyEnvs: [], modelEnv: "DEEPSEEK_V41_MODEL", defaultModel: "deepseek-v4.1-flash",
    routes: [
      { via: "EVREN", keyEnvs: ["EVREN_API_KEY", "FK_EVREN_API_KEY"], baseUrl: "https://evren-llmapi.ssyz.org.tr/v1", model: "deepseek-v4.1-flash" },
      { via: "OpenRouter", keyEnvs: ["OPENROUTER_API_KEY"], baseUrl: "https://openrouter.ai/api/v1", model: "deepseek/deepseek-v4.1-flash", paid: true },
      { via: "DeepSeek", keyEnvs: ["DEEPSEEK_API_KEY"], baseUrl: "https://api.deepseek.com/v1", model: "deepseek-flash", paid: true },
    ] },
  // Meta Muse Ember 1.1 (1M context, text only) on OpenRouter's free variant with the existing OPENROUTER_API_KEY.
  // The paid variant (meta/muse-ember-1.1, ~$0.07/$0.35 per 1M tokens) joins only with APEX_APPROVED_PAID_PROVIDERS=muse_ember.
  { id: "muse_ember", label: "Muse Ember 1.1", kind: "openai", keyEnvs: [], modelEnv: "MUSE_EMBER_MODEL", defaultModel: "meta/muse-ember-1.1:free",
    routes: [
      { via: "OpenRouter (ücretsiz)", keyEnvs: ["OPENROUTER_API_KEY"], baseUrl: "https://openrouter.ai/api/v1", model: "meta/muse-ember-1.1:free" },
      { via: "OpenRouter", keyEnvs: ["OPENROUTER_API_KEY"], baseUrl: "https://openrouter.ai/api/v1", model: "meta/muse-ember-1.1", paid: true },
    ] },
  { id: "freellmapi", label: "FreeLLMAPI", kind: "openai", keyEnvs: ["FREELLMAPI_API_KEY"], baseUrlEnv: "FREELLMAPI_BASE_URL", modelEnv: "FREELLMAPI_MODEL", defaultModel: "auto" },
  { id: "omniroute", label: "OmniRoute", kind: "openai", keyEnvs: ["OMNIROUTE_API_KEY"], baseUrlEnv: "OMNIROUTE_BASE_URL", modelEnv: "OMNIROUTE_MODEL", defaultModel: "auto" },
  { id: "9router", label: "9Router", kind: "openai", keyEnvs: ["NINEROUTER_API_KEY"], baseUrlEnv: "NINEROUTER_BASE_URL", modelEnv: "NINEROUTER_MODEL", defaultModel: "auto" },
];

export const PROVIDER_IDS = DEFS.map(d => d.id);
export const EXPLICIT_ONLY_PROVIDERS = DEFS.filter(d => d.explicitOnly).map(d => d.id);
export const PAID_API_PROVIDERS = DEFS.filter(d => d.paid).map(d => d.id);
/**
 * Owner 2026-12-20: "Muse, deepseek, kimi, Openai ve Amazon Ergo hariç tüm modelleri sil. Görevleri Kimi alsın diğerlerini
 * yönetsin. Patron kimi olsun." Only these five answer chats and run task lanes; every other provider reads as not
 * configured (gone from the app's model list, auto fallback and agent lanes). Their code and keys stay (Groq's key still
 * serves Whisper speech-to-text, which is not a chat model). APEX_ACTIVE_MODELS=id,id,... overrides the list.
 */
// Owner 2026-12-20 (later): "Deepseek sansürsüz modelini de koy." → Lebrel's uncensored DeepSeek V4.1 Flash, pick-only as before.
export const OWNER_ACTIVE_MODELS: ProviderId[] = ["kimi", "openai", "amazon_ergo", "deepseek_v41", "muse_ember", "lebrel"];
export function activeModels(): ProviderId[] {
  const raw = env("APEX_ACTIVE_MODELS");
  if (raw?.toLowerCase() === "all") return [...PROVIDER_IDS];
  const list = raw ? raw.toLowerCase().split(",").map(s => s.trim()).filter((s): s is ProviderId => PROVIDER_IDS.includes(s as ProviderId)) : [];
  return list.length ? list : OWNER_ACTIVE_MODELS;
}
const REMOVED_NOTE = "kaldırıldı (sahip 2026-12-20: yalnız Muse, DeepSeek, DeepSeek Sansürsüz, Kimi, OpenAI, Ergo)";

export const PICK_ONLY_PROVIDERS = DEFS.filter(d => d.pickOnly).map(d => d.id);
const AUTO_PROVIDER_IDS = PROVIDER_IDS.filter(id => !EXPLICIT_ONLY_PROVIDERS.includes(id) && !PAID_API_PROVIDERS.includes(id) && !PICK_ONLY_PROVIDERS.includes(id));

/** Paid providers approved by the owner in chat (2026-12-07: "ikisini de bağla, onaylıyorum"). */
export const OWNER_APPROVED_PAID: ProviderId[] = ["kimi", "amazon_ergo"];

function env(name: string): string | undefined {
  const v = process.env[name]?.trim();
  return v ? v : undefined;
}

// Owner 2026-12-09: EVREN is credit-based and free for citizens (credits earned by tasks, no card), so it has no
// end date any more. EVREN_FREE_UNTIL still switches it off at a given time if ever needed.
export function evrenAllowed(now = Date.now()): boolean {
  const approved = (env("APEX_APPROVED_PAID_PROVIDERS") ?? "").toLowerCase().split(",").map(x => x.trim()).includes("evren");
  const raw = env("EVREN_FREE_UNTIL");
  if (!raw) return true;
  return approved || !(now >= Date.parse(raw));
}

/**
 * Approved paid providers: the owner's standing approvals plus APEX_APPROVED_PAID_PROVIDERS.
 * APEX_REVOKED_PAID_PROVIDERS=kimi,... takes an approval back without a deploy.
 */
export function approvedPaid(): ProviderId[] {
  const list = (name: string) => (env(name) ?? "").toLowerCase().split(",").map(x => x.trim()).filter(Boolean);
  const revoked = list("APEX_REVOKED_PAID_PROVIDERS");
  return [...new Set([...OWNER_APPROVED_PAID, ...list("APEX_APPROVED_PAID_PROVIDERS")])]
    .filter((p): p is ProviderId => PROVIDER_IDS.includes(p as ProviderId) && !revoked.includes(p));
}

/** Read provider configuration from the environment (at call time, so tests and restarts see changes). */
export function providerConfigs(): ProviderConfig[] {
  const active = activeModels();
  return DEFS.map(def => {
    const cfg = def.routes ? routedConfig(def) : plainConfig(def);
    if (!active.includes(def.id)) { cfg.configured = false; cfg.missing = [...cfg.missing, REMOVED_NOTE]; }
    return cfg;
  });
}

function plainConfig(def: Def): ProviderConfig {
  {
    const keyEnv = def.keyEnvs.find(n => env(n)) ?? null;
    const ergoViaOpenRouter = def.id === "amazon_ergo" && keyEnv === "OPENROUTER_API_KEY";
    const baseUrl = def.id === "amazon_ergo"
      ? env("AMAZON_ERGO_BASE_URL") ?? (ergoViaOpenRouter ? "https://openrouter.ai/api/v1" : `https://bedrock-runtime.${env("AWS_REGION") ?? "us-west-2"}.amazonaws.com/openai/v1`)
      : (def.baseUrlEnv ? env(def.baseUrlEnv) : undefined) ?? def.baseUrl;
    const defaultModel = ergoViaOpenRouter ? "amazon/ergo-1.0" : def.defaultModel;
    const missing: string[] = [];
    if (!keyEnv) missing.push(def.keyEnvs[0]);
    // EVREN's free quota ends on 1 Dec 2026; afterwards it stays off until the owner approves it.
    if (def.id === "evren" && !evrenAllowed()) missing.push("EVREN_FREE_UNTIL (ücretsiz dönem bitti; APEX_APPROVED_PAID_PROVIDERS=evren ile onaylayın)");
    if (def.kind === "openai" && !baseUrl && def.baseUrlEnv) missing.push(def.baseUrlEnv);
    // FreeLLMAPI ran in Termux on the owner's phone; Termux removed 2026-12-07 (battery). Off unless re-enabled.
    if (def.id === "freellmapi" && env("FREELLMAPI_ENABLED") !== "true") missing.push("FREELLMAPI_ENABLED (telefon/Termux kaldırıldı)");
    return {
      id: def.id, label: def.label, kind: def.kind,
      baseUrl: baseUrl?.replace(/\/+$/, ""),
      key: keyEnv ? env(keyEnv) : undefined,
      keyEnv, model: resolvedModels.get(def.id) ?? env(def.modelEnv) ?? defaultModel,
      configured: missing.length === 0, missing,
    };
  }
}

/** A model reachable several ways: the first route with a key answers, the others are its fallbacks. */
function routedConfig(def: Def): ProviderConfig {
  const approved = approvedPaid().includes(def.id);
  const usable = def.routes!.filter(r => !r.paid || approved)
    .map(r => ({ r, keyEnv: r.keyEnvs.find(n => env(n)) }))
    .filter((x): x is { r: Route; keyEnv: string } => !!x.keyEnv)
    // EVREN's free period can be switched off (EVREN_FREE_UNTIL); then that route is skipped.
    .filter(x => !(x.keyEnv.includes("EVREN") && !evrenAllowed()));
  const [first, ...rest] = usable;
  const override = env(def.modelEnv);
  const missing = first ? [] : [def.routes!.filter(r => !r.paid)[0]?.keyEnvs[0] ?? def.routes![0].keyEnvs[0]];
  return {
    id: def.id, label: def.label, kind: def.kind,
    baseUrl: first?.r.baseUrl, key: first ? env(first.keyEnv) : undefined, keyEnv: first?.keyEnv ?? null,
    model: override ?? first?.r.model ?? def.defaultModel,
    configured: !!first, missing,
    alternates: rest.map(x => ({ baseUrl: x.r.baseUrl, key: env(x.keyEnv)!, model: x.r.model, via: x.r.via })),
  };
}

/** Provider order used for automatic fallback. Override with APEX_PROVIDER_ORDER=gemini,openai,... */
export function providerOrder(): ProviderId[] {
  const raw = env("APEX_PROVIDER_ORDER");
  const auto = [...AUTO_PROVIDER_IDS, ...approvedPaid().filter(p => PAID_API_PROVIDERS.includes(p))];
  const custom = raw ? raw.split(",").map(s => s.trim().toLowerCase()).filter((s): s is ProviderId => auto.includes(s as ProviderId)) : [];
  return [...new Set([...custom, ...auto])];
}

// ---- health / cooldown -----------------------------------------------------

type Health = { failures: number; cooldownUntil: number; lastError?: string; lastErrorAt?: string; lastOkAt?: string; lastLatencyMs?: number };
const health = new Map<ProviderId, Health>();

function h(id: ProviderId): Health {
  let x = health.get(id);
  if (!x) { x = { failures: 0, cooldownUntil: 0 }; health.set(id, x); }
  return x;
}
function markOk(id: ProviderId, ms: number) {
  const x = h(id); x.failures = 0; x.cooldownUntil = 0; x.lastOkAt = new Date().toISOString(); x.lastLatencyMs = ms;
}
function markFail(id: ProviderId, err: ProviderError) {
  const x = h(id);
  x.failures++;
  x.lastError = err.message; x.lastErrorAt = new Date().toISOString();
  // Bad keys will not fix themselves; transient errors back off exponentially.
  // An empty balance / used-up quota also stays empty for a while: skip it for 30 minutes.
  const base = err.kind === "quota" ? 30 * 60_000 : err.kind === "auth" ? 10 * 60_000 : 15_000;
  x.cooldownUntil = Date.now() + Math.min(base * 2 ** Math.min(x.failures - 1, 4), Math.max(base, 15 * 60_000));
}
export function providerHealth(id: ProviderId) {
  const x = h(id);
  return {
    healthy: x.cooldownUntil <= Date.now(),
    cooldownUntil: x.cooldownUntil > Date.now() ? new Date(x.cooldownUntil).toISOString() : null,
    lastError: x.lastError ?? null, lastErrorAt: x.lastErrorAt ?? null,
    lastOkAt: x.lastOkAt ?? null, lastLatencyMs: x.lastLatencyMs ?? null,
  };
}
export function resetProviderHealth() { health.clear(); }

// ---- errors ----------------------------------------------------------------

export type ErrorKind = "timeout" | "auth" | "quota" | "rate_limit" | "upstream" | "bad_request" | "empty" | "network" | "refusal" | "config";
export class ProviderError extends Error {
  constructor(public provider: ProviderId, public kind: ErrorKind, message: string, public status?: number) {
    super(sanitizeError(message));
  }
}
const QUOTA_RE = /credit|balance|quota|billing|insufficient|payment/i;
export function kindFromStatus(status: number, message = ""): ErrorKind {
  if (status === 402 || ((status === 400 || status === 403 || status === 429) && QUOTA_RE.test(message))) return "quota";
  if (status === 401 || status === 403) return "auth";
  if (status === 408) return "timeout";
  if (status === 429) return "rate_limit";
  if (status >= 500) return "upstream";
  return "bad_request";
}

// ---- provider calls --------------------------------------------------------

export const SYSTEM_PROMPT =
  "Sen APEX'sin: çoklu yapay zekâ destekli bir komuta merkezi asistanı. Kullanıcıya varsayılan olarak Türkçe, " +
  "açık, doğrudan ve doğru yanıt ver. Basit sorulara kısa cevap ver; gerektiğinde madde ve kod blokları kullan. " +
  "Bilmediğin bir şeyi uydurma, emin değilsen söyle. Yapmadığın bir dış işlemi yapılmış gibi anlatma. " +
  "Kullanıcı bir iş isterse ona 'şunu yapın' diye talimat verme; metin, kod veya dosya olarak işi doğrudan kendin yap. " +
  "APEX sahibinin telefonunda çalışır ve SMS/WhatsApp mesajını kendisi gönderir; asla 'mesaj gönderemiyorum' deme. " +
  "Bir uygulamada veya depoda kod değişikliği gerekiyorsa bunu görev olarak yapabileceğini söyle: 'Kendini güncelle: …' ya da depo adıyla emir versin.";

type CallInput = { system: string; messages: ChatMessage[]; attachments: Attachment[]; maxTokens: number; signal: AbortSignal };

// ---- model discovery --------------------------------------------------------
// Providers retire models (Groq dropped llama-3.3-70b-versatile, Google retires
// Gemini versions). When the configured model is gone, APEX asks the provider's
// /models list once, picks the best available chat model and remembers it.

const resolvedModels = new Map<ProviderId, string>();
export function resetResolvedModels() { resolvedModels.clear(); }

const MODEL_PREFERENCES: Partial<Record<ProviderId, RegExp[]>> = {
  groq: [/^llama-3\.3-70b/, /^openai\/gpt-oss-120b$/, /^moonshotai\/kimi-k2/, /^meta-llama\/llama-4-maverick/, /^qwen\/qwen3/, /^openai\/gpt-oss-20b$/, /^meta-llama\/llama-4-scout/, /^llama-3\.1-8b/],
  // 2026-11-28: the list has many non-chat models (starcoder2, gliner2-pii…); the old fallback picked those.
  nvidia: [/^openai\/gpt-oss-120b$/, /^deepseek-ai\/deepseek-v[\d.]+/, /^moonshotai\/kimi-k2[\w.-]*instruct/, /^qwen\/qwen3[\w.-]*instruct/,
    /nemotron[\w.-]*super/, /^meta\/llama-[\d.]+-[\w-]*instruct$/, /^mistralai\/mistral-(large|medium)/],
  kimi: [/^kimi-k3\.1-pro$/, /^kimi-k3\.1/, /^kimi-k3/, /^kimi-k2/],
  evren: [/^deepseek-v4\.1-flash$/, /^glm-5/, /^qwen3\.8-flash/, /^mimo-v2/, /^deepseek-v4-flash$/, /^gemma-4/],
  // Pinned versions before the moving alias: gemini-flash-latest kept answering 503 (2026-11-24).
  gemini: [/^gemini-[\d.]+-flash$/, /^gemini-flash-latest$/, /^gemini-[\d.]+-flash-lite$/, /^gemini-[\d.]+-pro$/],
};
const NON_CHAT_RE = /whisper|tts|embed|guard|image|vision-only|audio|transcribe|moderation|aqa|imagen|veo|live|native-audio/i;

export function pickModel(provider: ProviderId, ids: string[]): string | undefined {
  const clean = ids.map(i => i.replace(/^models\//, "")).filter(i => !NON_CHAT_RE.test(i));
  // Newest version first within each preference (e.g. gemini-3.0-flash before gemini-2.5-flash).
  const byVersion = [...clean].sort((a, b) => b.localeCompare(a, undefined, { numeric: true }));
  for (const re of MODEL_PREFERENCES[provider] ?? []) {
    const hit = byVersion.find(i => re.test(i) && !/preview|exp/i.test(i)) ?? byVersion.find(i => re.test(i));
    if (hit) return hit;
  }
  // NVIDIA lists code, retrieval and PII models too: never fall back to one of those.
  if (provider === "nvidia") return clean.find(i => /instruct|chat|gpt-oss/i.test(i) && !/coder|starcoder|gliner|rerank|retriev|embed|guard|pii|parse|vlm|vision/i.test(i));
  return clean[0];
}

export async function discoverModel(cfg: ProviderConfig, signal: AbortSignal, failed: string | string[]): Promise<string | undefined> {
  const exclude = new Set(Array.isArray(failed) ? failed : [failed]);
  try {
    const r = await fetch(`${cfg.baseUrl}/models`, { headers: { authorization: `Bearer ${cfg.key}` }, signal });
    if (!r.ok) return undefined;
    const data: any = await r.json();
    const ids: string[] = (data?.data ?? data?.models ?? []).map((m: any) => String(m?.id ?? m?.name ?? "")).filter(Boolean);
    const pick = pickModel(cfg.id, ids.filter(i => !exclude.has(i.replace(/^models\//, ""))));
    if (pick) { resolvedModels.set(cfg.id, pick); log.warn("llm.model_replaced", { provider: cfg.id, from: [...exclude].join(","), to: pick }); }
    return pick;
  } catch { return undefined; }
}

/** Routed providers stand for one named model: never replace it with another model from /models. */
const ROUTED = new Set(DEFS.filter(d => d.routes).map(d => d.id));

export const MODEL_GONE_RE = /model|not found|does not exist|decommissioned|deprecated|no longer|end of life|gone/i;

async function callOpenAICompatible(cfg: ProviderConfig, input: CallInput): Promise<{ text: string; model: string }> {
  if (!cfg.alternates?.length) return callOpenAIRoute(cfg, input);
  // Same model, another way in: a missing credit, a bad key or a busy free variant on one route is tried on the next.
  let last: unknown;
  for (const route of [cfg, ...cfg.alternates.map(a => ({ ...cfg, baseUrl: a.baseUrl, key: a.key, model: a.model, alternates: undefined }))]) {
    try { return await callOpenAIRoute(route, input); }
    catch (e) {
      if (!(e instanceof ProviderError) || input.signal.aborted || e.kind === "timeout") throw e;
      last = e;
    }
  }
  throw last;
}

async function callOpenAIRoute(cfg: ProviderConfig, input: CallInput): Promise<{ text: string; model: string }> {
  const tried: string[] = [];
  let model = cfg.model;
  let rerolled = false;
  // Up to three models per attempt: a retired (404) or overloaded Gemini (503) model is swapped
  // for another available one, also when the replacement fails the same way.
  for (;;) {
    tried.push(model);
    try {
      return await callOpenAIOnce(cfg, model, input);
    } catch (e) {
      if (!(e instanceof ProviderError) || input.signal.aborted) throw e;
      // 410 Gone: NVIDIA retires models that way (meta/llama-3.3-70b-instruct, end of life 2026-08-26).
      const gone = (e.status === 404 || e.status === 410) && (MODEL_GONE_RE.test(e.message) || /^HTTP 4(04|10)/.test(e.message)) && cfg.id !== "openrouter" && !ROUTED.has(cfg.id);
      const overloaded = e.status === 503 && cfg.id === "gemini";
      if ((gone || overloaded) && tried.length < 3) {
        const next = await discoverModel(cfg, input.signal, tried);
        if (next && !tried.includes(next)) { model = next; continue; }
      }
      // openrouter/free routes each call to a random free model; some answer empty, so roll once more.
      if (e.kind === "empty" && cfg.id === "openrouter" && !rerolled) { rerolled = true; tried.pop(); continue; }
      throw e;
    }
  }
}

/**
 * Reasoning models (gpt-oss on Groq, many OpenRouter free models) spend part of
 * max_tokens on hidden thinking; a tiny cap leaves the answer empty. Keep a floor
 * (it is only a ceiling, short answers stay short) and ask gpt-oss to think briefly.
 */
/**
 * Strict chat templates (Gemma on Heretic, 2026-11-28: "Conversation roles must alternate user/assistant") refuse two
 * turns of the same role in a row, which a failed reply leaves behind. Text-only neighbours are merged.
 */
export function alternateRoles(messages: any[]): any[] {
  const out: any[] = [];
  for (const m of messages) {
    const prev = out[out.length - 1];
    if (prev && prev.role === m.role && m.role !== "system" && typeof prev.content === "string" && typeof m.content === "string") {
      out[out.length - 1] = { ...prev, content: `${prev.content}\n\n${m.content}` };
    } else out.push(m);
  }
  return out;
}

/**
 * Fixed thinking levels (owner 2026-12-21: "Deepseek Low, Muse Max modda çalışacak. Sabit."). Not changeable from the app.
 * Lebrel's uncensored DeepSeek is the same V4.1 Flash family, so it runs Low too.
 */
export const FIXED_EFFORT: Partial<Record<ProviderId, "low" | "max">> = { deepseek_v41: "low", lebrel: "low", muse_ember: "max" };
/** Routes that answered 400 to the effort setting: sent without it from then on (see callOpenAIOnce). */
const effortRejected = new Set<string>();
export const effortKey = (provider: ProviderId, baseUrl?: string) => `${provider}@${baseUrl ?? ""}`;
export function effortStatus(provider: ProviderId, baseUrl?: string): { effort: string | null; effortApplied: boolean | null } {
  const e = FIXED_EFFORT[provider];
  return { effort: e ?? null, effortApplied: e ? !effortRejected.has(effortKey(provider, baseUrl)) : null };
}

export function openAIBody(provider: ProviderId, model: string, messages: any[], maxTokens: number, baseUrl?: string) {
  const body: Record<string, unknown> = { model, messages: alternateRoles(messages), temperature: 0.3, max_tokens: provider === "amazon_ergo" ? Math.max(maxTokens, 8192) : provider === "kimi" ? Math.max(maxTokens, 16384) : Math.max(maxTokens, 1024), stream: false };
  // Ergo always reasons; AWS requires a non-none reasoning effort and at least 8,192 output tokens.
  if (provider === "amazon_ergo") body.reasoning_effort = "medium";
  // Kimi K3.x answers 400 "invalid temperature: only 1 is allowed for this model" (production log 2026-12-07).
  // K3.1 Pro always thinks; owner 2026-12-07 wants the full "max" effort (Kimi's default). KIMI_REASONING_EFFORT overrides.
  if (provider === "kimi") { body.temperature = 1; const effort = env("KIMI_REASONING_EFFORT"); if (effort) body.reasoning_effort = effort; }
  // gpt-oss and Gemini 3 flash think at length by default (gemini-3.7-flash took >19 s for "tamam").
  if ((/gpt-oss/i.test(model) && provider !== "openrouter") || (provider === "gemini" && /gemini-3/i.test(model))) body.reasoning_effort = "low";
  const effort = FIXED_EFFORT[provider];
  if (effort && !effortRejected.has(effortKey(provider, baseUrl))) {
    if (baseUrl?.startsWith("https://openrouter.ai")) body.reasoning = { effort };   // OpenRouter's unified reasoning setting
    else body.reasoning_effort = effort;                                            // DeepSeek API, EVREN, Lebrel (OpenAI form)
    if (baseUrl?.startsWith("https://api.deepseek.com")) body.thinking = { type: "enabled" };
    // Max effort spends most of max_tokens on thinking (OpenRouter reserves ~95%): leave room for the answer.
    if (effort === "max") body.max_tokens = Math.max(Number(body.max_tokens) || 0, 32768);
  }
  return body;
}

async function callOpenAIOnce(cfg: ProviderConfig, model: string, input: CallInput): Promise<{ text: string; model: string }> {
  const msgs: any[] = [{ role: "system", content: input.system }];
  input.messages.forEach((m, i) => {
    const isLast = i === input.messages.length - 1;
    if (isLast && m.role === "user" && input.attachments.length) {
      const parts: any[] = [{ type: "text", text: m.content }];
      for (const a of input.attachments) {
        if (a.mimeType.startsWith("image/") && a.data) parts.push({ type: "image_url", image_url: { url: `data:${a.mimeType};base64,${a.data}` } });
        else parts.push({ type: "text", text: `Ek dosya: ${a.name} (${a.mimeType}); bu dosya türünün içeriği henüz okunamıyor.` });
      }
      msgs.push({ role: "user", content: parts });
    } else msgs.push({ role: m.role, content: m.content });
  });
  const headers: Record<string, string> = { authorization: `Bearer ${cfg.key}`, "content-type": "application/json" };
  if (cfg.id === "openrouter" || cfg.baseUrl?.startsWith("https://openrouter.ai")) { headers["HTTP-Referer"] = "https://apexai.com.tr"; headers["X-Title"] = "APEX"; }
  let response: Response;
  try {
    response = await fetch(`${cfg.baseUrl}/chat/completions`, {
      method: "POST", headers, signal: input.signal,
      body: JSON.stringify(openAIBody(cfg.id, model, msgs, input.maxTokens, cfg.baseUrl)),
    });
  } catch (e: any) {
    if (input.signal.aborted) throw new ProviderError(cfg.id, "timeout", "Zaman aşımı");
    throw new ProviderError(cfg.id, "network", e?.cause?.code || e?.message || "Ağ hatası");
  }
  let raw = await response.text();
  // A gateway that does not take the fixed effort answers 400 about it: say so in the log and status, never fake it,
  // and send the request again without the setting.
  const key = effortKey(cfg.id, cfg.baseUrl);
  if (response.status === 400 && FIXED_EFFORT[cfg.id] && !effortRejected.has(key) && /reasoning|effort|thinking/i.test(raw)) {
    effortRejected.add(key);
    log.warn("llm.effort_unsupported", { provider: cfg.id, baseUrl: cfg.baseUrl, effort: FIXED_EFFORT[cfg.id] });
    response = await fetch(`${cfg.baseUrl}/chat/completions`, { method: "POST", headers, signal: input.signal,
      body: JSON.stringify(openAIBody(cfg.id, model, msgs, input.maxTokens, cfg.baseUrl)) });
    raw = await response.text();
  }
  let data: any = {};
  try { data = raw ? JSON.parse(raw) : {}; } catch { /* non-JSON error page */ }
  if (!response.ok) {
    const msg = data?.error?.message || data?.message || `HTTP ${response.status}${raw.trim() ? ": " + raw.trim().replace(/<[^>]+>/g, " ").replace(/\s+/g, " ").slice(0, 160) : ""}`;
    throw new ProviderError(cfg.id, kindFromStatus(response.status, msg), msg, response.status);
  }
  const content = data?.choices?.[0]?.message?.content;
  const text = Array.isArray(content) ? content.map((p: any) => p?.text ?? "").join("") : content;
  if (typeof text !== "string" || !text.trim()) throw new ProviderError(cfg.id, "empty", "Sağlayıcı boş yanıt döndürdü");
  return { text: text.trim(), model: data.model || model };
}

const anthropicClients = new Map<string, Anthropic>();
function anthropicClient(key: string): Anthropic {
  let c = anthropicClients.get(key);
  // Retries are handled by APEX's cross-provider fallback, so the SDK does not retry on its own.
  if (!c) { c = new Anthropic({ apiKey: key, maxRetries: 0 }); anthropicClients.set(key, c); }
  return c;
}

const ANTHROPIC_IMAGE_TYPES = new Set(["image/jpeg", "image/png", "image/gif", "image/webp"]);

function toAnthropicMessages(input: CallInput): Anthropic.Beta.Messages.BetaMessageParam[] {
  const out: Anthropic.Beta.Messages.BetaMessageParam[] = [];
  input.messages.forEach((m, i) => {
    const isLast = i === input.messages.length - 1;
    let content: Anthropic.Beta.Messages.BetaMessageParam["content"] = m.content;
    if (isLast && m.role === "user" && input.attachments.length) {
      const blocks: Anthropic.Beta.Messages.BetaContentBlockParam[] = [];
      for (const a of input.attachments) {
        if (ANTHROPIC_IMAGE_TYPES.has(a.mimeType) && a.data)
          blocks.push({ type: "image", source: { type: "base64", media_type: a.mimeType as "image/png", data: a.data } });
        else blocks.push({ type: "text", text: `Ek dosya: ${a.name} (${a.mimeType}); bu dosya türünün içeriği henüz okunamıyor.` });
      }
      blocks.push({ type: "text", text: m.content });
      content = blocks;
    }
    const prev = out[out.length - 1];
    // The Messages API expects alternating roles; merge consecutive same-role turns.
    if (prev && prev.role === m.role && typeof prev.content === "string" && typeof content === "string") prev.content += "\n\n" + content;
    else out.push({ role: m.role, content });
  });
  while (out.length && out[0].role !== "user") out.shift();
  return out;
}

async function callAnthropic(cfg: ProviderConfig, input: CallInput): Promise<{ text: string; model: string }> {
  const effort = (env("ANTHROPIC_EFFORT") ?? "low") as "low" | "medium" | "high" | "xhigh" | "max";
  try {
    const response = await anthropicClient(cfg.key!).beta.messages.create({
      model: cfg.model,
      max_tokens: Math.max(input.maxTokens, 1024),
      system: input.system,
      messages: toAnthropicMessages(input),
      output_config: { effort },
      // If Claude declines on safety grounds, the API retries on a fallback Claude model within the same call.
      betas: ["server-side-fallback-2026-07-01"],
      fallbacks: "default",
    }, { signal: input.signal });
    if (response.stop_reason === "refusal") throw new ProviderError(cfg.id, "refusal", "Claude bu isteği yanıtlamayı reddetti");
    const text = response.content.map(b => (b.type === "text" ? b.text : "")).join("").trim();
    if (!text) throw new ProviderError(cfg.id, "empty", "Claude boş yanıt döndürdü");
    return { text, model: response.model };
  } catch (e: any) {
    if (e instanceof ProviderError) throw e;
    if (input.signal.aborted || e instanceof Anthropic.APIUserAbortError) throw new ProviderError(cfg.id, "timeout", "Zaman aşımı");
    if (e instanceof Anthropic.APIConnectionError) throw new ProviderError(cfg.id, "network", e.message);
    if (e instanceof Anthropic.APIError && typeof e.status === "number") throw new ProviderError(cfg.id, kindFromStatus(e.status, e.message), e.message, e.status);
    throw new ProviderError(cfg.id, "upstream", e?.message || String(e));
  }
}

/** Override point for tests. */
export const transport = {
  call: (cfg: ProviderConfig, input: CallInput) => (cfg.kind === "anthropic" ? callAnthropic(cfg, input) : callOpenAICompatible(cfg, input)),
};

// ---- router ----------------------------------------------------------------

export type Attempt = { provider: ProviderId; ok: boolean; latencyMs: number; error?: string; errorKind?: ErrorKind; skipped?: boolean };
export type ChatResult = { reply: string; provider: ProviderId; providerLabel: string; model: string; latencyMs: number; fallbackUsed: boolean; attempts: Attempt[] };

export class AllProvidersFailedError extends Error {
  constructor(public attempts: Attempt[], message: string) { super(message); }
}

export type ChatOptions = {
  messages: ChatMessage[];
  attachments?: Attachment[];
  provider?: ProviderId | "auto";
  strict?: boolean;          // only use the requested provider
  system?: string;
  maxTokens?: number;
  timeoutMs?: number;        // per attempt
  budgetMs?: number;         // whole request
  requestId?: string;
};

export async function chat(opts: ChatOptions): Promise<ChatResult> {
  const started = Date.now();
  // Heretic runs on a GPU that scales to zero: a cold start takes 1-3 minutes (the app waits 180 s).
  const cold = opts.provider === "heretic";
  const perAttempt = opts.timeoutMs ?? Number(env(cold ? "HERETIC_TIMEOUT_MS" : "APEX_PROVIDER_TIMEOUT_MS") ?? (cold ? 170_000 : 45_000));
  const budget = opts.budgetMs ?? (cold ? perAttempt + 10_000 : Number(env("APEX_CHAT_BUDGET_MS") ?? 100_000));
  const configs = new Map(providerConfigs().map(c => [c.id, c]));
  const order = providerOrder().filter(id => configs.get(id)!.configured);
  const pickedExplicit = opts.provider && opts.provider !== "auto" && configs.get(opts.provider)?.configured;
  if (!order.length && !pickedExplicit) throw new AllProvidersFailedError([], "Sunucuda yapılandırılmış yapay zekâ sağlayıcısı yok. Render ortamına en az bir API anahtarı ekleyin.");

  let queue: ProviderId[];
  const requested = opts.provider && opts.provider !== "auto" ? opts.provider : undefined;
  if (requested) {
    if (!configs.get(requested)?.configured) {
      if (opts.strict) throw new AllProvidersFailedError([], `${requested} sağlayıcısı sunucuda yapılandırılmamış.`);
      queue = order;
    } else {
      const rest = order.filter(p => p !== requested);
      queue = opts.strict ? [requested] : [requested, ...rest.filter(p => providerHealth(p).healthy), ...rest.filter(p => !providerHealth(p).healthy)];
    }
  } else {
    // Healthy providers first; providers in cooldown stay at the end as a last resort.
    queue = [...order.filter(p => providerHealth(p).healthy), ...order.filter(p => !providerHealth(p).healthy)];
  }

  const attempts: Attempt[] = [];
  for (const id of queue) {
    const remaining = budget - (Date.now() - started);
    if (remaining < 2_000) { attempts.push({ provider: id, ok: false, latencyMs: 0, skipped: true, error: "Toplam süre bütçesi doldu", errorKind: "timeout" }); break; }
    const cfg = configs.get(id)!;
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), Math.min(perAttempt, remaining));
    const t0 = Date.now();
    try {
      const out = await transport.call(cfg, {
        system: opts.system ?? SYSTEM_PROMPT, messages: opts.messages, attachments: opts.attachments ?? [],
        maxTokens: opts.maxTokens ?? 4096, signal: controller.signal,
      });
      const ms = Date.now() - t0;
      markOk(id, ms);
      attempts.push({ provider: id, ok: true, latencyMs: ms });
      log.info("chat.provider_ok", { requestId: opts.requestId, provider: id, model: out.model, latencyMs: ms });
      return { reply: out.text, provider: id, providerLabel: cfg.label, model: out.model, latencyMs: Date.now() - started, fallbackUsed: attempts.length > 1, attempts };
    } catch (e: any) {
      const err = e instanceof ProviderError ? e : new ProviderError(id, controller.signal.aborted ? "timeout" : "upstream", e?.message || String(e));
      if (controller.signal.aborted && err.kind !== "timeout") err.kind = "timeout";
      markFail(id, err);
      const ms = Date.now() - t0;
      attempts.push({ provider: id, ok: false, latencyMs: ms, error: err.message, errorKind: err.kind });
      log.warn("chat.provider_failed", { requestId: opts.requestId, provider: id, kind: err.kind, status: err.status, latencyMs: ms, error: err.message });
    } finally {
      clearTimeout(timer);
    }
  }
  throw new AllProvidersFailedError(attempts, "Yapay zekâ sağlayıcılarının hiçbiri yanıt veremedi. Lütfen biraz sonra tekrar deneyin.");
}

/** Send a tiny real prompt to each configured provider and report the outcome. */
export async function testProviders(timeoutMs = 20_000) {
  const configs = providerConfigs();
  return Promise.all(configs.map(async cfg => {
    if (!cfg.configured) return { provider: cfg.id, label: cfg.label, configured: false, ok: false, missing: cfg.missing };
    try {
      const r = await chat({ messages: [{ role: "user", content: "Sadece 'tamam' yaz." }], provider: cfg.id, strict: true, maxTokens: 16, timeoutMs: cfg.id === "heretic" ? 150_000 : timeoutMs, budgetMs: (cfg.id === "heretic" ? 150_000 : timeoutMs) + 1000 });
      return { provider: cfg.id, label: cfg.label, configured: true, ok: true, model: r.model, latencyMs: r.latencyMs, sample: r.reply.slice(0, 40) };
    } catch (e: any) {
      const a: Attempt | undefined = e?.attempts?.[0];
      return { provider: cfg.id, label: cfg.label, configured: true, ok: false, error: a?.error ?? sanitizeError(e?.message), errorKind: a?.errorKind ?? null };
    }
  }));
}

// APEX multi-agent command structure.
//
//   Claude Code (CEO, the only approved paid model)
//     └─ Tier 1: general managers (GPT, Gemini, Software, System, Quality, Security)
//          └─ Tier 2: domain specialists (Android, Web, Backend, ...)
//               └─ Tier 3: workers (code, review, bug finding, fixing, tests, ...)
//
// Rules (from the approved APEX diagram):
// - Claude is always the highest authority: it plans, assigns and takes the final decision.
// - Every agent except the CEO runs on free / free-quota providers. Paid providers (Anthropic,
//   DeepSeek) are never used by a non-CEO lane, so no paid call happens without the owner's
//   approval. The CEO may use Anthropic (setting ANTHROPIC_API_KEY is that approval); any other
//   paid provider needs APEX_APPROVED_PAID_PROVIDERS (e.g. "deepseek"); kimi and amazon_ergo are owner-approved
//   (2026-12-07, llm.ts OWNER_APPROVED_PAID).
// - When a provider's quota runs out or it fails, the agent moves on to the next candidate.
import { approvedPaid, providerConfigs, providerHealth, type ProviderId } from "./llm.js";
import { askProvider } from "./providers.js";

/** Pay-per-token providers. DeepSeek bills every call from a prepaid balance. */
export const PAID_PROVIDERS: ProviderId[] = ["anthropic", "deepseek", "kimi", "amazon_ergo"];
// Owner 2026-12-20: only Muse, DeepSeek, Kimi, OpenAI and Ergo remain (llm.ts OWNER_ACTIVE_MODELS); Kimi is the boss.
/** Free / free-quota providers in the default preference order. */
export const FREE_PROVIDERS: ProviderId[] = ["openai", "deepseek_v41", "muse_ember"];
/** Providers whose OpenAI-compatible endpoint supports tool calling (used for GitHub writes). */
// Ergo first (owner 2026-12-07: fast, cheap coding model); Kimi after the free lanes.
// Owner 2026-12-12: free lanes first; Kimi/Ergo only when the free ones fail or the order names them ("Kimi yönetsin, Ergo yazsın").
export const TOOL_PROVIDERS: ProviderId[] = ["amazon_ergo", "openai", "deepseek_v41", "kimi"];

/** Paid providers the owner approved for every lane, via APEX_APPROVED_PAID_PROVIDERS=deepseek,... */
export function approvedPaidProviders(): ProviderId[] {
  return approvedPaid().filter(p => PAID_PROVIDERS.includes(p));
}
/** A paid provider is usable only if the owner approved it, or it is the paid agent's own provider. */
function paidAllowed(p: ProviderId, agent?: Agent): boolean {
  if (!PAID_PROVIDERS.includes(p)) return true;
  return approvedPaidProviders().includes(p) || (!!agent?.paid && agent.providers.includes(p));
}

export type Agent = {
  id: string;
  tier: 0 | 1 | 2 | 3;
  title: string;
  duty: string;
  providers: ProviderId[]; // preferred providers, best first
  parent?: string;
  paid?: boolean;
  keywords?: RegExp;       // tier 2: when the CEO plan does not name a team
};

// Owner 2026-12-12: "Claude çok kredi harcıyor. Kimi olsun bundan sonra." Claude only when an order names it.
export const CEO: Agent = {
  id: "ceo", tier: 0, title: "Kimi — Baş Yönetici / CEO",
  duty: "Strateji, görev dağıtımı, kodlama, denetim ve nihai karar.",
  // Owner 2026-12-12 (later): Kimi leads; OpenAI is the backup CEO, Claude Code the backup's backup.
  // Owner 2026-12-20: "Patron Kimi olsun" — Kimi takes every task and directs the others; OpenAI only if Kimi is down.
  providers: ["kimi", "openai"], paid: true,
};

export const MANAGERS: Agent[] = [
  { id: "gpt", tier: 1, parent: "ceo", title: "GPT Yöneticisi", duty: "Analiz, planlama, mantık ve çözüm.", providers: ["openai"] },
  { id: "gemini", tier: 1, parent: "ceo", title: "Muse Yöneticisi", duty: "Araştırma, doğrulama ve raporlama.", providers: ["muse_ember", "deepseek_v41"] },
  { id: "yazilim", tier: 1, parent: "ceo", title: "Yazılım Müdürü", duty: "Kod geliştirme, uygulama ve build.", providers: ["amazon_ergo"] },
  { id: "sistem", tier: 1, parent: "ceo", title: "Sistem Müdürü", duty: "Sunucu, API, entegrasyon ve otomasyon.", providers: ["deepseek_v41"] },
  { id: "kalite", tier: 1, parent: "ceo", title: "Kalite Müdürü", duty: "Test, hata kontrolü ve performans.", providers: ["deepseek_v41", "muse_ember"] },
  { id: "guvenlik", tier: 1, parent: "ceo", title: "Güvenlik Müdürü", duty: "Güvenlik, izinler ve veri koruma.", providers: ["openai", "deepseek_v41"] },
];

export const SPECIALISTS: Agent[] = [
  { id: "android", tier: 2, parent: "yazilim", title: "Android Geliştirme", duty: "Kotlin/Compose uygulama, Gradle ve APK.", providers: [], keywords: /android|apk|kotlin|compose|gradle|mobil|telefon/i },
  { id: "web", tier: 2, parent: "yazilim", title: "Web Geliştirme", duty: "Web arayüzü, HTML/CSS/JS.", providers: [], keywords: /\bweb\b|site|html|css|react|frontend|tarayıcı/i },
  { id: "backend", tier: 2, parent: "sistem", title: "Backend Geliştirme", duty: "Sunucu mantığı, Express, Node.js.", providers: [], keywords: /backend|sunucu|server|express|node|render|endpoint/i },
  { id: "veritabani", tier: 2, parent: "sistem", title: "Veritabanı Uzmanı", duty: "Şema, sorgu, migrasyon ve kalıcılık.", providers: [], keywords: /veritaban|database|sqlite|postgres|sql|tablo|migrasyon/i },
  { id: "api", tier: 2, parent: "sistem", title: "API Entegrasyon", duty: "Dış API'ler, sağlayıcılar ve webhooklar.", providers: [], keywords: /\bapi\b|entegr|webhook|sağlayıcı|provider|github/i },
  { id: "uiux", tier: 2, parent: "yazilim", title: "UI/UX Tasarım", duty: "Ekran akışı, erişilebilirlik ve görsel tasarım.", providers: [], keywords: /arayüz|tasarım|ekran|ui\b|ux\b|buton|düğme|tema|renk/i },
  { id: "performans", tier: 2, parent: "kalite", title: "Performans Optimizasyon", duty: "Hız, maliyet ve kaynak kullanımı.", providers: [], keywords: /performans|hız|yavaş|optimiz|gecikme|bellek|maliyet/i },
  { id: "otomasyon", tier: 2, parent: "sistem", title: "Otomasyon Uzmanı", duty: "CI/CD, GitHub Actions ve zamanlanmış işler.", providers: [], keywords: /otomasyon|otomatik|ci\b|cd\b|workflow|actions|deploy|yayınla/i },
];

export const WORKERS: Agent[] = [
  { id: "kod-yazma", tier: 3, parent: "yazilim", title: "Kod Yazma", duty: "Planı koda döker.", providers: [] },
  { id: "opencode", tier: 3, parent: "yazilim", title: "OpenCode Kodlama Ajanı", duty: "GitHub Actions'ta gerçek depoda kod yazar, testleri çalıştırır ve PR açar (opencode-task.yml).", providers: ["deepseek_v41", "muse_ember"] },
  { id: "kod-inceleme", tier: 3, parent: "kalite", title: "Kod İnceleme", duty: "Değişiklikleri satır satır inceler.", providers: [] },
  { id: "hata-bulma", tier: 3, parent: "kalite", title: "Hata Bulma", duty: "Hataları ve uç durumları bulur.", providers: [] },
  { id: "hata-duzeltme", tier: 3, parent: "yazilim", title: "Hata Düzeltme", duty: "Bulunan hataları düzeltir.", providers: [] },
  { id: "test", tier: 3, parent: "kalite", title: "Test Çalıştırma", duty: "Test senaryolarını yazar ve sonuçları raporlar.", providers: [] },
  { id: "dokumantasyon", tier: 3, parent: "gemini", title: "Dokümantasyon", duty: "Yapılanı belgeler.", providers: [] },
  { id: "arastirma", tier: 3, parent: "gemini", title: "Araştırma", duty: "Gerekli teknik bilgiyi toplar.", providers: [] },
  { id: "sonuc-dogrulama", tier: 3, parent: "gemini", title: "Sonuç Doğrulama", duty: "Sonucun kabul ölçütlerini karşıladığını doğrular.", providers: [] },
];

export const ALL_AGENTS: Agent[] = [CEO, ...MANAGERS, ...SPECIALISTS, ...WORKERS];
export const agentById = (id: string) => ALL_AGENTS.find(a => a.id === id);

function configuredIds(): ProviderId[] {
  return providerConfigs().filter(c => c.configured).map(c => c.id);
}

/**
 * Ordered providers an agent may use: its preferred providers first, then every other
 * configured free provider (rotated by `offset` so parallel agents spread the load).
 * Healthy providers come before providers in cooldown. Paid providers need the owner's approval.
 */
export function candidatesFor(agent: Agent, configured: ProviderId[] = configuredIds(), offset = 0, prefer: ProviderId[] = []): ProviderId[] {
  const allowed = (p: ProviderId) => configured.includes(p) && paidAllowed(p, agent);
  // Free lanes (rotated so parallel agents spread the load) always before approved paid ones.
  const rotated = FREE_PROVIDERS.map((_, i) => FREE_PROVIDERS[(i + offset) % FREE_PROVIDERS.length]);
  const list = [...new Set([...agent.providers, ...rotated, ...approvedPaidProviders()])].filter(allowed);
  const sorted = [...list.filter(p => providerHealth(p).healthy), ...list.filter(p => !providerHealth(p).healthy)];
  // The owner named this lane in the order: it goes first, whatever its health.
  // Naming a paid lane in the order is the owner's approval for this task ("Claude yönetsin").
  const named = prefer.filter(p => configured.includes(p));
  // The CEO keeps the owner's fixed chain (Kimi → OpenAI → Claude) whatever their health; free lanes only after.
  const fixed = agent.id === "ceo" ? agent.providers.filter(allowed) : [];
  return [...new Set([...named, ...fixed, ...sorted])];
}

/** Executor candidates: the Software manager's tool-capable providers. Override with APEX_EXECUTOR_ORDER. */
export function executorCandidates(configured: ProviderId[] = configuredIds(), prefer: ProviderId[] = []): ProviderId[] {
  const raw = process.env.APEX_EXECUTOR_ORDER?.trim();
  const custom = raw ? raw.split(",").map(s => s.trim().toLowerCase()).filter((s): s is ProviderId => TOOL_PROVIDERS.includes(s as ProviderId)) : [];
  return [...new Set([...prefer.filter(p => TOOL_PROVIDERS.includes(p)), ...custom, ...TOOL_PROVIDERS])].filter(p => configured.includes(p) && paidAllowed(p));
}

/** Lanes the owner names in an order: "Görevi Kimi yönetsin. Ergoya yazdırsın kodu" → CEO kimi, executor amazon_ergo. */
export type LaneOrder = { ceo?: ProviderId; exec?: ProviderId };
const LANE_NAMES: [RegExp, ProviderId][] = [
  [/kimi/, "kimi"], [/ergo/, "amazon_ergo"], [/claude/, "anthropic"], [/gemini/, "gemini"], [/groq/, "groq"],
  [/chatgpt|openai|\bgpt/, "openai"], [/deepseek/, "deepseek_v41"], [/muse/, "muse_ember"], [/openrouter/, "openrouter"],
];
const LEAD_RE = /^(yönet|yonet|ceo|başkan|lider|patron|planla|denetle|koordine|komuta|sorumlu)/;
const CODE_RE = /^(yaz|kodla|kod\b|uygula|geliştir|gelistir|programla|yapsın|yapsin|yaptır|yaptir)/;
export function parseLaneOrder(text: string): LaneOrder {
  const t = text.toLocaleLowerCase("tr");
  const words = t.split(/[^a-zçğıöşü0-9]+/).filter(Boolean);
  const out: LaneOrder = {};
  words.forEach((w, i) => {
    const hit = LANE_NAMES.find(([re]) => re.test(w));
    if (!hit || (hit[1] === "kimi" && (!/^kimi(ye|ya|nin)?$/.test(w) || /^(zaman|insan|kişi|yer|gün|şey|sefer)/.test(words[i + 1] ?? "")))) return;
    // The role is the nearest role word within 4 words after (or 2 before) the name.
    for (const j of [i + 1, i + 2, i + 3, i + 4, i - 1, i - 2]) {
      const v = words[j];
      if (!v) continue;
      if (LEAD_RE.test(v)) { out.ceo ??= hit[1]; return; }
      if (CODE_RE.test(v) || (v === "kodu" || v === "kodları")) { out.exec ??= hit[1]; return; }
    }
  });
  return out;
}

export type AgentReply = { agent: Agent; provider: ProviderId; text: string; fallbackUsed: boolean; skipped?: string[] };

/** Run one agent, falling back to its next candidate provider on failure (quota, timeout, ...). */
export async function runAgent(agent: Agent, system: string, prompt: string, opts: { configured?: ProviderId[]; offset?: number; maxAttempts?: number; prefer?: ProviderId[] } = {}): Promise<AgentReply> {
  const candidates = candidatesFor(agent, opts.configured, opts.offset, opts.prefer).slice(0, opts.maxAttempts ?? 3);
  if (!candidates.length) throw new Error(`${agent.title} için yapılandırılmış ücretsiz sağlayıcı yok`);
  const errors: string[] = [];
  for (const provider of candidates) {
    try {
      const r = await askProvider(provider, system, prompt);
      return { agent, provider, text: r.text, fallbackUsed: provider !== candidates[0], skipped: errors };
    } catch (e: any) {
      errors.push(`${provider}: ${e?.attempts?.[0]?.error ?? e?.message ?? String(e)}`);
    }
  }
  throw new Error(`${agent.title} yanıt alamadı (${errors.join("; ")})`);
}

/** Pick tier-2 specialists: the CEO's `EKİP:` line first, otherwise keyword matching. */
export function selectSpecialists(instruction: string, ceoPlan: string, max = Number(process.env.APEX_MAX_SPECIALISTS || 3)): Agent[] {
  const line = ceoPlan.match(/^\s*\**\s*EK[İI]P\s*\**\s*:\s*(.+)$/im)?.[1] ?? "";
  const named = line.toLowerCase().split(/[,;\s]+/).map(s => s.replace(/[^a-z0-9ıüşöçğ/-]/g, ""))
    .map(s => SPECIALISTS.find(a => a.id === s || a.id === s.replace("/", "")))
    .filter((a): a is Agent => !!a);
  const chosen = named.length ? named : SPECIALISTS.filter(a => a.keywords?.test(instruction));
  const list = [...new Set(chosen)];
  return (list.length ? list : [SPECIALISTS.find(a => a.id === "backend")!]).slice(0, Math.max(1, max));
}

/** Org chart with the provider each agent would use right now (never key values). */
export function orgChart() {
  const configured = configuredIds();
  const describe = (a: Agent, i = 0) => {
    const candidates = a.tier >= 2 ? candidatesFor({ ...a, providers: [] }, configured, i) : candidatesFor(a, configured);
    const exec = a.id === "yazilim" ? executorCandidates(configured) : candidates;
    return { id: a.id, tier: a.tier, parent: a.parent ?? null, title: a.title, duty: a.duty, paid: !!a.paid,
      preferred: a.providers, activeProvider: exec[0] ?? null, fallbacks: exec.slice(1), ready: exec.length > 0 };
  };
  return {
    rules: [
      "Kimi patrondur: her görevi o alır, diğer modelleri (OpenAI, Ergo, DeepSeek, Muse) o yönetir.",
      "Önce ücretsiz servisler çalışır; Kimi/Ergo gibi onaylı ücretli servisler ancak onlar yapamazsa ya da emirde adı geçerse kullanılır.",
      "Kotalar dolarsa otomatik alternatif modele geçilir.",
      "Ücretli işleme, sahibin onayı olmadan geçilmez.",
    ],
    ceo: describe(CEO),
    managers: MANAGERS.map(a => describe(a)),
    specialists: SPECIALISTS.map((a, i) => describe(a, i)),
    workers: WORKERS.map((a, i) => describe(a, i)),
  };
}

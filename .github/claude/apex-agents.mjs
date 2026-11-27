#!/usr/bin/env node
// APEX command structure for Claude Code (claude-task.yml). Claude Code is the CEO and pays per token,
// so it hands work down through this CLI first:
//   apex roles                                   → the APEX org chart (from server/src/hierarchy.ts)
//   apex ask --role <id> [-f file]... "<prompt>" → a FREE manager answers (Groq → Gemini → OpenRouter → EVREN)
//   apex ask --lane openai ... "<prompt>"        → OpenAI (token billed; only when the free lanes failed)
//   apex code "<task>"                           → OpenCode (free model) edits the checkout itself
//   apex ledger                                  → who did what (goes into the PR body)
// Keys come from the environment (Actions secrets); nothing is printed or logged except provider names.
import { appendFileSync, existsSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { spawnSync } from "node:child_process";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const HERE = dirname(fileURLToPath(import.meta.url));
const env = (k) => (process.env[k] || "").trim() || undefined;

export const LANES = {
  groq: { key: "GROQ_API_KEY", base: "https://api.groq.com/openai/v1", model: () => env("GROQ_MODEL") || "openai/gpt-oss-120b" },
  gemini: { key: "GEMINI_API_KEY", base: "https://generativelanguage.googleapis.com/v1beta/openai", model: () => env("GEMINI_MODEL") || "gemini-flash-latest" },
  openrouter: { key: "OPENROUTER_API_KEY", base: "https://openrouter.ai/api/v1", model: () => env("OPENROUTER_MODEL") || "openrouter/free" },
  evren: { key: "EVREN_API_KEY", base: env("EVREN_BASE_URL") || "https://evren-llmapi.ssyz.org.tr/v1", model: () => env("EVREN_MODEL") || "deepseek-v4.1-flash" },
  openai: { key: "OPENAI_API_KEY", base: "https://api.openai.com/v1", model: () => env("OPENAI_MODEL") || "gpt-4.1-mini", paid: true },
};
export const FREE_ORDER = ["groq", "gemini", "openrouter", "evren"];

/** Roles parsed from APEX's hierarchy.ts (one agent object per line). */
export function loadRoles(file = env("APEX_HIERARCHY") || join(HERE, "../../server/src/hierarchy.ts")) {
  if (!existsSync(file)) return [];
  const roles = [];
  for (const line of readFileSync(file, "utf8").split("\n")) {
    const m = line.match(/\{\s*id:\s*"([^"]+)",\s*tier:\s*(\d)[^}]*?title:\s*"([^"]+)",\s*duty:\s*"([^"]+)",\s*providers:\s*\[([^\]]*)\]/);
    if (m) roles.push({ id: m[1], tier: Number(m[2]), title: m[3], duty: m[4], providers: [...m[5].matchAll(/"([^"]+)"/g)].map(x => x[1]) });
  }
  return roles;
}

/** Free lanes for a role: its own free providers first, then the rest. */
export function laneOrder(role) {
  const own = (role?.providers || []).filter(p => FREE_ORDER.includes(p));
  return [...new Set([...own, ...FREE_ORDER])];
}

function ledger(entry) {
  const f = env("APEX_LEDGER");
  if (f) appendFileSync(f, JSON.stringify({ at: new Date().toISOString(), ...entry }) + "\n");
}

async function callLane(id, messages, timeoutMs) {
  const lane = LANES[id];
  const key = env(lane.key);
  if (!key) return { ok: false, error: "anahtar yok" };
  const t0 = Date.now();
  const ac = new AbortController();
  const timer = setTimeout(() => ac.abort(), timeoutMs);
  try {
    const r = await fetch(`${lane.base}/chat/completions`, {
      method: "POST", signal: ac.signal,
      headers: { authorization: `Bearer ${key}`, "content-type": "application/json" },
      body: JSON.stringify({ model: lane.model(), messages, max_tokens: 8000 }),
    });
    if (!r.ok) return { ok: false, error: `HTTP ${r.status}`, ms: Date.now() - t0 };
    const data = await r.json();
    const text = String(data.choices?.[0]?.message?.content || "").trim();
    if (!text) return { ok: false, error: "boş yanıt", ms: Date.now() - t0 };
    return { ok: true, text, model: data.model || lane.model(), tokens: data.usage?.total_tokens, ms: Date.now() - t0 };
  } catch (e) {
    return { ok: false, error: e?.name === "AbortError" ? "zaman aşımı" : "ağ hatası", ms: Date.now() - t0 };
  } finally { clearTimeout(timer); }
}

export async function ask({ roleId, lane = "free", prompt, files = [], timeoutMs = 120_000 }) {
  const roles = loadRoles();
  const role = roles.find(r => r.id === roleId) || roles.find(r => r.id === "yazilim");
  const context = files.map(f => `--- ${f} ---\n${readFileSync(f, "utf8")}`).join("\n\n").slice(0, 120_000);
  const system = `Sen APEX emir-komuta yapısında "${role?.title || "Yazılım Müdürü"}" rolündesin (${role?.duty || "kod geliştirme"}). ` +
    "Görevi Claude Code (CEO) verdi. Kısa, doğru ve doğrudan uygulanabilir yanıt ver; kod istenirse eksiksiz dosya veya net diff yaz. " +
    "Emin olmadığın şeyi uydurma, bilmiyorsan söyle.";
  const messages = [{ role: "system", content: system }, { role: "user", content: context ? `${prompt}\n\n${context}` : prompt }];
  const order = lane === "openai" ? ["openai"] : laneOrder(role);
  const tried = [];
  for (const id of order) {
    const out = await callLane(id, messages, timeoutMs);
    ledger({ kind: "ask", role: role?.id, lane: id, paid: Boolean(LANES[id].paid), ok: out.ok, model: out.model, tokens: out.tokens, ms: out.ms, error: out.error });
    if (out.ok) return { ok: true, provider: id, model: out.model, text: out.text, tried };
    tried.push(`${id}: ${out.error}`);
  }
  return { ok: false, tried };
}

export function code(task, { timeoutSec = 900, model = env("APEX_OPENCODE_MODEL") || "openrouter/openrouter/free" } = {}) {
  if (!/^(groq|openrouter|google)\//.test(model)) return { ok: false, error: "OpenCode yalnızca ücretsiz modellerle çalışır" };
  const cfg = "opencode.json";
  const hadCfg = existsSync(cfg);
  if (!hadCfg) writeFileSync(cfg, JSON.stringify({ $schema: "https://opencode.ai/config.json", small_model: "openrouter/openrouter/free", permission: { edit: "allow", bash: "allow", webfetch: "allow" } }));
  const t0 = Date.now();
  const prompt = "Sen APEX'in OpenCode kodlama ajanısın; görevi Claude Code (CEO) verdi. Depoda CLAUDE.md/AGENTS.md varsa kurallarına uy. " +
    "git commit/push yapma, sır yazma. Bitince kısa Türkçe özet yaz.\n\nGÖREV:\n" + task;
  const r = spawnSync("timeout", [`${timeoutSec}s`, "opencode", "run", "--model", model, prompt], { encoding: "utf8", maxBuffer: 64 * 1024 * 1024 });
  if (!hadCfg) rmSync(cfg, { force: true });
  const out = `${r.stdout || ""}${r.stderr || ""}`;
  const ok = r.status === 0 && !out.includes('"name": "UnknownError"');
  ledger({ kind: "code", lane: "opencode", model, paid: false, ok, ms: Date.now() - t0, error: ok ? undefined : `çıkış ${r.status}` });
  return { ok, output: out.split("\n").slice(-80).join("\n") };
}

export function summarizeLedger(file = env("APEX_LEDGER")) {
  if (!file || !existsSync(file)) return "APEX ajanları kullanılmadı.";
  const rows = readFileSync(file, "utf8").split("\n").filter(Boolean).map(l => JSON.parse(l));
  const okRows = rows.filter(r => r.ok);
  const by = {};
  for (const r of okRows) by[r.lane] = (by[r.lane] || 0) + 1;
  const paid = okRows.filter(r => r.paid);
  const parts = Object.entries(by).map(([k, v]) => `${k} ×${v}`).join(", ") || "başarılı çağrı yok";
  return `APEX ajanları: ${parts}; başarısız deneme ${rows.length - okRows.length}; ücretli (OpenAI) çağrı ${paid.length}` +
    (paid.length ? ` (${paid.reduce((s, r) => s + (r.tokens || 0), 0)} token)` : "") + ".";
}

async function main(argv) {
  const [cmd, ...rest] = argv;
  const opts = { files: [], words: [] };
  for (let i = 0; i < rest.length; i++) {
    const a = rest[i];
    if (a === "--role") opts.role = rest[++i];
    else if (a === "--lane") opts.lane = rest[++i];
    else if (a === "-f" || a === "--file") opts.files.push(rest[++i]);
    else opts.words.push(a);
  }
  const text = opts.words.join(" ").trim();
  if (cmd === "roles") {
    for (const r of loadRoles()) console.log(`${"  ".repeat(r.tier)}${r.id} — ${r.title}: ${r.duty}${r.providers.length ? ` [${r.providers.join(", ")}]` : ""}`);
    return 0;
  }
  if (cmd === "ask") {
    if (!text) { console.error("Kullanım: apex ask --role <id> [--lane free|openai] [-f dosya] \"istek\""); return 2; }
    const out = await ask({ roleId: opts.role, lane: opts.lane === "openai" ? "openai" : "free", prompt: text, files: opts.files });
    if (!out.ok) { console.error(`Hiçbir hat yanıt vermedi: ${out.tried.join("; ")}`); return 1; }
    console.error(`[${out.provider} / ${out.model}]`);
    console.log(out.text);
    return 0;
  }
  if (cmd === "code") {
    if (!text) { console.error("Kullanım: apex code \"ayrıntılı görev\""); return 2; }
    const out = code(text);
    console.log(out.output || out.error || "");
    return out.ok ? 0 : 1;
  }
  if (cmd === "ledger") { console.log(summarizeLedger()); return 0; }
  console.error("Komutlar: roles | ask | code | ledger");
  return 2;
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  main(process.argv.slice(2)).then(c => process.exit(c), () => process.exit(1));
}

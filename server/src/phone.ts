// Phone management through the Termux Command Bridge (owner order 2026-12-03: "Samsung telefonun yönetim emrini
// Termux yöntemiyle Apex'e ver"). The phone (Galaxy A52s, Termux) runs FatihKoc81/-TERMUX-COMMAND-BRIDGE agent.py,
// which pulls the private repo every 15 s, runs ONE allow-listed action from queue/task.json and pushes
// results/<id>.json. No inbound port on the phone, no shell strings: APEX only names an action.
import { randomBytes } from "node:crypto";
import { githubToken } from "./githubAuth.js";

export const PHONE_REPO = (process.env.PHONE_BRIDGE_REPO || "FatihKoc81/-TERMUX-COMMAND-BRIDGE").trim();
export const PHONE_ACTIONS = ["device_status", "services_status", "restart_services", "update_bridge", "pwd", "list_files",
  "git_status", "git_log", "read_file", "run_tests", "prepare_and_test", "paper_start_status", "shell"] as const;
export type PhoneAction = typeof PHONE_ACTIONS[number];
export const PHONE_WORKSPACES = ["F-TRADE", "freellmapi"] as const;
export const PHONE_ID_RE = /^apex-[a-z0-9]{6,16}-[a-f0-9]{6}$/;

export class PhoneError extends Error {
  constructor(public status: number, public code: string, message: string) { super(message); }
}

function token() {
  // Owner removed Termux on 2026-12-07 (battery drain): the bridge is off unless re-enabled.
  if (process.env.PHONE_BRIDGE_ENABLED !== "true") throw new PhoneError(503, "phone_disabled", "Telefon köprüsü kapalı (Termux kaldırıldı). Yeniden açmak için Render'da PHONE_BRIDGE_ENABLED=true.");
  const t = process.env.PHONE_BRIDGE_TOKEN || githubToken();
  if (!t) throw new PhoneError(503, "phone_not_configured", "Telefon köprüsü için Render ortamına GITHUB_TOKEN (veya PHONE_BRIDGE_TOKEN) eklenmeli.");
  return t;
}
async function gh(path: string, init: RequestInit = {}): Promise<{ status: number; data: any }> {
  const response = await fetch(`https://api.github.com/repos/${PHONE_REPO}/${path}`, {
    ...init,
    signal: AbortSignal.timeout(20_000),
    headers: { authorization: `Bearer ${token()}`, accept: "application/vnd.github+json", "x-github-api-version": "2022-11-28", "content-type": "application/json", ...(init.headers || {}) },
  });
  const data: any = await response.json().catch(() => ({}));
  return { status: response.status, data };
}
function decode(content: string) { return JSON.parse(Buffer.from(content, "base64").toString("utf8")); }

export type PhoneTask = { action: PhoneAction; workspace?: string; path?: string; command?: string; timeout?: number };
export type PhoneResult = { id: string; ok: boolean; completed_at?: string; result: any };

/** Puts one task into the bridge queue; returns its id. 409 when the phone has not taken the previous one yet. */
export async function sendPhoneTask(task: PhoneTask): Promise<string> {
  if (!PHONE_ACTIONS.includes(task.action)) throw new PhoneError(400, "invalid_request", "Bu telefon komutu tanınmıyor.");
  if (task.workspace && !(PHONE_WORKSPACES as readonly string[]).includes(task.workspace)) throw new PhoneError(400, "invalid_request", "Bu klasör telefonda izinli değil.");
  if (task.path != null && (typeof task.path !== "string" || task.path.length > 200 || task.path.startsWith("/") || task.path.split("/").includes(".."))) {
    throw new PhoneError(400, "invalid_request", "Geçersiz dosya yolu.");
  }
  const waiting = await gh("contents/queue/task.json?ref=main");
  if (waiting.status === 200) throw new PhoneError(409, "phone_busy", "Telefonda henüz alınmamış bir komut var; telefon köprüsü kapalı olabilir.");
  if (waiting.status !== 404) throw new PhoneError(502, "phone_unavailable", `Telefon köprüsü deposuna ulaşılamadı (HTTP ${waiting.status}).`);
  if (task.action === "shell" && (typeof task.command !== "string" || !task.command.trim() || task.command.length > 4000)) {
    throw new PhoneError(400, "invalid_request", "Çalıştırılacak komut boş ya da çok uzun.");
  }
  const id = `apex-${Date.now().toString(36)}-${randomBytes(3).toString("hex")}`;
  const body: Record<string, string> = { id, action: task.action };
  if (task.workspace) body.workspace = task.workspace;
  if (task.path) body.path = task.path;
  if (task.action === "shell") { body.command = task.command!; body.timeout = String(Math.max(5, Math.min(1800, task.timeout ?? 300))); }
  const put = await gh("contents/queue/task.json", { method: "PUT", body: JSON.stringify({
    message: `APEX telefon komutu: ${task.action} (${id})`, branch: "main",
    content: Buffer.from(JSON.stringify(body, null, 2) + "\n").toString("base64"),
  }) });
  if (put.status !== 201 && put.status !== 200) {
    if (put.status === 409 || put.status === 422) throw new PhoneError(409, "phone_busy", "Telefonda henüz alınmamış bir komut var.");
    throw new PhoneError(502, "phone_unavailable", `Telefona komut yazılamadı (HTTP ${put.status}${put.status === 403 || put.status === 404 ? ": token bu depoya Contents yazma iznine sahip olmalı" : ""}).`);
  }
  return id;
}

/** The phone's answer for `id`, or null while it has not answered. */
export async function phoneResult(id: string): Promise<PhoneResult | null> {
  if (!PHONE_ID_RE.test(id)) throw new PhoneError(400, "invalid_request", "Geçersiz komut kimliği.");
  const r = await gh(`contents/results/${id}.json?ref=main`);
  if (r.status === 404) return null;
  if (r.status !== 200 || !r.data?.content) throw new PhoneError(502, "phone_unavailable", `Telefon sonucu okunamadı (HTTP ${r.status}).`);
  return decode(r.data.content);
}

/** Last answer the phone pushed (any task): shows whether the bridge is alive. */
export async function phoneLatest(): Promise<PhoneResult | null> {
  const r = await gh("contents/results/latest.json?ref=main");
  if (r.status !== 200 || !r.data?.content) return null;
  return decode(r.data.content);
}

export const sleep = (ms: number) => new Promise(r => setTimeout(r, ms));

/** Send and wait (the agent polls every 15 s). Returns null on timeout; the task stays queued. */
export async function runPhoneTask(task: PhoneTask, waitMs = Number(process.env.PHONE_WAIT_MS || 110_000), stepMs = 5_000): Promise<{ id: string; result: PhoneResult | null }> {
  const id = await sendPhoneTask(task);
  const end = Date.now() + waitMs;
  while (Date.now() < end) {
    await sleep(stepMs);
    const r = await phoneResult(id).catch(() => null);
    if (r) return { id, result: r };
  }
  return { id, result: null };
}

// ---------------------------------------------------------------- chat orders
const PHONE_WORD = /(telefon|termux|a52)/;
/** Turkish order → bridge action. null: not a phone order. */
export function phoneOrder(text: string): PhoneTask | "help" | "latest" | null {
  // Owner decision 2026-12-03 ("Bütün yetkileri ver"): "telefonda çalıştır: <komut>", "termux: <komut>" or "$ <komut>"
  // runs the owner's own typed command in Termux, verbatim.
  const sh = text.match(/^\s*(?:(?:telefonda|termux'?(?:ta|da)?)\s+(?:çalıştır|calistir|komut)\s*[:：]|termux\s*[:：]|\$)\s*([\s\S]+)$/i);
  if (sh && sh[1].trim()) return { action: "shell", command: sh[1].trim(), timeout: 600 };
  const t = text.toLocaleLowerCase("tr");
  if (!PHONE_WORD.test(t) || /jokeri?/.test(t)) return null;
  if (/(son|en son)\s+(sonuç|sonucu|çıktı|çıktıyı|yanıt)/.test(t)) return "latest";
  if (/(servis|freellm|tünel|tunel|tunnel)/.test(t) && /(yeniden başlat|başlat|aç|canlandır|düzelt|restart)/.test(t)) return { action: "restart_services" };
  if (/(servis|freellm|tünel|tunel|tunnel)/.test(t)) return { action: "services_status" };
  if (/(köprü|kopru|bridge)/.test(t) && /(güncelle|yenile|update)/.test(t)) return { action: "update_bridge" };
  if (/f-?trade/.test(t) && /test/.test(t)) return { action: /(kur|hazırla|bağımlılık)/.test(t) ? "prepare_and_test" : "run_tests", workspace: "F-TRADE" };
  if (/f-?trade/.test(t) && /(git|commit|durum)/.test(t)) return { action: /(log|geçmiş|commit)/.test(t) ? "git_log" : "git_status", workspace: "F-TRADE" };
  if (/(pil|batarya|şarj|sarj|durum|bilgi|sağlık|hafıza|bellek|depolama|ram)/.test(t)) return { action: "device_status" };
  if (/(yönet|komut|emir|kontrol)/.test(t)) return "help";
  return null;
}

export const PHONE_HELP = "📱 Telefon (Termux köprüsü) komutları:\n" +
  "• **telefon durumu** — model, Android, pil, açık kalma süresi, bellek, depolama\n" +
  "• **telefon servisleri** — FreeLLMAPI ve Cloudflare tüneli çalışıyor mu\n" +
  "• **telefon servislerini yeniden başlat** — kapalı olanı başlatır\n" +
  "• **telefonda F-TRADE testlerini çalıştır** / **F-TRADE git durumu**\n" +
  "• **telefon köprüsünü güncelle**\n" +
  "• **telefonda çalıştır: <komut>** (ya da `$ <komut>`) — Termux'ta istediğin komut, olduğu gibi (en çok 10 dk)\n" +
  "• Galeri: **galerideki son resmi videoya dönüştür**, **galerideki 3 dakikalık videoyu benim sesimle dublaj yap** (uygulama galeriden alır)";

const yesNo = (v: any) => (v ? "✅" : "❌");
export function formatLatest(r: PhoneResult | null): string {
  if (!r) return "📱 Telefondan henüz bir sonuç yok.";
  return `📱 Son sonuç (${r.id}, ${r.completed_at ? new Date(r.completed_at).toLocaleString("tr-TR", { timeZone: "Europe/Istanbul" }) : "?"}):\n\`\`\`json\n` +
    JSON.stringify(r.result, null, 2).slice(0, 3500) + "\n```";
}
export function formatPhoneReply(task: PhoneTask, r: PhoneResult | null): string {
  if (!r && task.action === "shell") return "📱 Komut telefona gönderildi, 2 dakikada bitmedi (uzun sürüyor olabilir ya da telefon çevrimdışı). " +
    "Sonucu görmek için: **telefon son sonuç**";
  if (!r) return "📱 Komut telefona gönderildi ama telefon 2 dakika içinde yanıt vermedi. Telefon kapalı/çevrimdışı olabilir ya da " +
    "köprü çalışmıyor olabilir. Termux'ta bir kez şunu çalıştırın:\n`cd ~/-TERMUX-COMMAND-BRIDGE && git pull && bash kur.sh`\n" +
    "Komut kuyrukta bekliyor; telefon açılınca çalışır.";
  const x = r.result || {};
  if (!r.ok) return `📱 Telefon komutu başarısız: ${String(x.error || "bilinmeyen hata").slice(0, 300)}` +
    (/Unsupported action/i.test(String(x.error)) ? "\nTelefondaki köprü eski sürüm. Termux'ta: `cd ~/-TERMUX-COMMAND-BRIDGE && git pull && bash kur.sh`" : "");
  if (task.action === "device_status") {
    const b = x.battery;
    return "📱 **Telefon durumu**\n" +
      `• Cihaz: ${x.model || "?"} · Android ${x.android || "?"}\n` +
      (b ? `• Pil: %${b.percentage} · ${b.status === "CHARGING" ? "şarj oluyor" : b.status === "FULL" ? "dolu" : "şarjda değil"} · ${b.temperature != null ? Math.round(b.temperature) + " °C" : ""}\n` : `• Pil: okunamadı (${x.battery_note || "Termux:API gerekli"})\n`) +
      (x.uptime_hours != null ? `• Açık kalma: ${x.uptime_hours} saat\n` : "") +
      (x.memory_mb ? `• Bellek: ${x.memory_mb.MemAvailable} / ${x.memory_mb.MemTotal} MB boş\n` : "") +
      (x.storage_gb ? `• Depolama: ${x.storage_gb.free} / ${x.storage_gb.total} GB boş` : "");
  }
  if (task.action === "services_status") return `📱 **Telefon servisleri**\n• FreeLLMAPI: ${yesNo(x.freellmapi?.ok)}\n• Cloudflare tüneli: ${yesNo(x.tunnel_running)}`;
  if (task.action === "restart_services") {
    const s = x.started?.length ? `Başlatılan: ${x.started.join(", ")}` : "Hepsi zaten çalışıyordu (ya da başlatma betiği bulunamadı).";
    return `📱 **Servisler**\n${s}\n• FreeLLMAPI: ${yesNo(x.after?.freellmapi?.ok)}\n• Cloudflare tüneli: ${yesNo(x.after?.tunnel_running)}`;
  }
  if (task.action === "update_bridge") return "📱 Telefon köprüsü güncellendi ve yeniden başlıyor.";
  if (task.action === "shell") return `📱 \`${String(task.command).slice(0, 120)}\` → çıkış kodu ${x.returncode}\n\`\`\`\n${String((x.stdout || "") + (x.stderr ? "\n" + x.stderr : "")).trim().slice(-3500) || "(çıktı yok)"}\n\`\`\``;
  if (typeof x.returncode === "number") return `📱 ${task.action} (${task.workspace || ""}) → çıkış kodu ${x.returncode}\n\`\`\`\n${String(x.stdout || x.stderr || "").slice(-3000)}\n\`\`\``;
  return "📱 Telefon yanıtı:\n```json\n" + JSON.stringify(x, null, 2).slice(0, 3000) + "\n```";
}

// ---------------------------------------------------------------- executor tool
export const phoneToolDef = { type: "function", function: { name: "phone_command",
  description: "Run ONE allow-listed action on the owner's Samsung phone through the Termux bridge and wait for the answer (up to ~2 min). device_status, services_status (FreeLLMAPI + Cloudflare tunnel), restart_services, update_bridge, or project actions (pwd, list_files, git_status, git_log, read_file, run_tests, prepare_and_test, paper_start_status) with workspace F-TRADE or freellmapi. No shell commands.",
  parameters: { type: "object", properties: { action: { type: "string", enum: PHONE_ACTIONS.filter(a => a !== "shell") }, workspace: { type: "string", enum: [...PHONE_WORKSPACES] }, path: { type: "string" } }, required: ["action"], additionalProperties: false } } } as const;

export async function executePhoneTool(args: any): Promise<string> {
  // Free shell commands come only from the owner's own typed order, never from an AI agent.
  if (args.action === "shell") throw new PhoneError(400, "invalid_request", "shell yalnız sahibin kendi yazdığı komutla çalışır.");
  const task: PhoneTask = { action: args.action, workspace: args.workspace, path: args.path };
  const { id, result } = await runPhoneTask(task);
  return JSON.stringify(result ? { ...result, id } : { id, answered: false, note: "Telefon yanıt vermedi; komut kuyrukta bekliyor." }).slice(0, 20_000);
}

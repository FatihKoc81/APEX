// APEX extensions ("Eklentiler", owner request 2026-12-20: "Tıpkı sana eklediğimiz gibi eklentiler ekleyebilelim. İlk başta da
// github. Bağlı değilse. Sende ne varsa aynısı onda da olsun. Senin yaptığın her şeyi bi emrimle yapabilsin.").
//
// One registry of services APEX can use on the owner's behalf. Each entry says whether it is connected, how to connect it
// from the app, and which tools the task lanes (Kimi as boss, Ergo writing code) get from it. The task prompts list the
// connected ones, so a single order can use them, and say which ones are not connected yet. Secrets never leave the server.
import { githubAuthorizeUrl, githubLinkStatus, githubOAuthConfigured, unlinkGithub } from "./githubAuth.js";
import { githubToolDefs } from "./github.js";

export type ConnectorState = "connected" | "not_connected" | "unavailable" | "coming_soon";
export type ConnectorView = {
  id: string; name: string; description: string; state: ConnectorState;
  /** Account shown in the app ("FatihKoc81"), never a token. */
  account: string | null;
  /** "oauth": the app opens a sign-in page; "none": nothing to connect yet. */
  connect: "oauth" | "none";
  /** Can the owner disconnect it from the app (only an app-made link can be undone there). */
  canDisconnect: boolean;
  tools: string[];
  note?: string;
};

type Def = {
  id: string; name: string; description: string;
  view: () => Omit<ConnectorView, "id" | "name" | "description">;
  /** Returns the sign-in URL to open, or throws ConnectorError. */
  connectUrl?: () => string;
  disconnect?: () => void;
};

export class ConnectorError extends Error {
  constructor(public status: number, public code: string, message: string) { super(message); }
}

const githubTools = githubToolDefs.map(t => t.function.name);

const DEFS: Def[] = [
  {
    id: "github", name: "GitHub",
    description: "Depoları okur, kod yazar, dal ve PR açar, derlemeyi başlatır, yeni uygulama deposu kurar.",
    view: () => {
      const s = githubLinkStatus();
      if (s.connected) return { state: "connected", account: s.login, connect: "oauth", canDisconnect: s.source === "app", tools: githubTools,
        note: s.source === "env" ? "Sunucudaki anahtarla bağlı." : undefined };
      if (!githubOAuthConfigured()) return { state: "unavailable", account: null, connect: "oauth", canDisconnect: false, tools: githubTools,
        note: "Sunucuda GitHub giriş ayarı eksik (GITHUB_OAUTH_CLIENT_ID / GITHUB_OAUTH_CLIENT_SECRET)." };
      return { state: "not_connected", account: null, connect: "oauth", canDisconnect: false, tools: githubTools };
    },
    connectUrl: () => {
      if (!githubOAuthConfigured()) throw new ConnectorError(503, "github_oauth_not_configured", "Render ortamına GITHUB_OAUTH_CLIENT_ID ve GITHUB_OAUTH_CLIENT_SECRET eklenmeli.");
      return githubAuthorizeUrl();
    },
    disconnect: () => unlinkGithub(),
  },
  // Next in line (owner: "Sende ne varsa aynısı onda da olsun"). Listed so the owner sees what is coming; none of them
  // is reachable by a lane until it has a real connection here.
  ...([
    ["gmail", "Gmail", "Postaları okur, özetler, taslak hazırlar; gönderme her zaman senin onayınla."],
    ["google_calendar", "Google Takvim", "Takvimini okur, boş saat bulur, etkinlik ekler."],
    ["google_drive", "Google Drive", "Dosyalarını bulur, okur, belge ve tablo oluşturur."],
    ["web_search", "Web araması", "Güncel bilgiyi internetten arar ve kaynağıyla getirir."],
    ["slack", "Slack", "Kanallarda arar, mesajları özetler, taslak yazar."],
  ] as const).map(([id, name, description]): Def => ({
    id, name, description,
    view: () => ({ state: "coming_soon", account: null, connect: "none", canDisconnect: false, tools: [] }),
  })),
];

export function listConnectors(): ConnectorView[] {
  return DEFS.map(d => ({ id: d.id, name: d.name, description: d.description, ...d.view() }));
}

export function connectorConnectUrl(id: string): string {
  const d = DEFS.find(x => x.id === id);
  if (!d) throw new ConnectorError(404, "connector_not_found", "Böyle bir eklenti yok.");
  if (!d.connectUrl) throw new ConnectorError(409, "connector_coming_soon", `${d.name} henüz eklenmedi; yakında.`);
  return d.connectUrl();
}

export function disconnectConnector(id: string): ConnectorView {
  const d = DEFS.find(x => x.id === id);
  if (!d) throw new ConnectorError(404, "connector_not_found", "Böyle bir eklenti yok.");
  d.disconnect?.();
  return listConnectors().find(c => c.id === id)!;
}

/** One paragraph for the task lanes: what they can use now, and what the owner still has to connect. */
export function connectorsPrompt(): string {
  const all = listConnectors();
  const on = all.filter(c => c.state === "connected");
  const off = all.filter(c => c.state === "not_connected" || c.state === "unavailable");
  const soon = all.filter(c => c.state === "coming_soon");
  const parts = [
    on.length
      ? `BAĞLI EKLENTİLER (sahibin tek emriyle kullanabilirsin): ${on.map(c => `${c.name}${c.account ? ` (hesap ${c.account})` : ""} — araçlar: ${c.tools.join(", ")}`).join("; ")}.`
      : "BAĞLI EKLENTİ YOK.",
    off.length ? `BAĞLI DEĞİL: ${off.map(c => c.name).join(", ")}. Bunlar gereken bir işte uydurma; sahibe "APEX menüsü → Eklentiler'den ${off[0].name}'u bağla" de ve işi BLOCKED bırak.` : "",
    soon.length ? `HENÜZ YOK (yakında): ${soon.map(c => c.name).join(", ")}; bunlarla iş yapılmış gibi anlatma.` : "",
  ];
  return parts.filter(Boolean).join(" ");
}

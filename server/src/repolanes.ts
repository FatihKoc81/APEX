// Per-repository task rules (owner 2026-12-17: "F-SPEED'i ChatGPT yazsın; main'e doğrudan gönderme, yeni dal aç,
// iş bitince PR aç"; API ücreti onaylı). An order that names a listed repo:
//  - is coded by that repo's executor (default F-SPEED → openai), unless the order names another lane;
//  - writes to a readable branch feature/<konu>-<id> or fix/<konu>-<id> (never main), and the task opens a PR at the end;
//  - is not auto-merged (the owner merges) unless APEX_REPO_AUTO_MERGE=true;
//  - stops after APEX_REPO_TASK_MAX_TURNS turns (default 8) so a paid model cannot run without end.
// APEX_REPO_EXECUTOR="F-SPEED=openai,DERBI=openai" changes the list; "none" turns the feature off.
import type { ProviderName } from "./providers.js";

export type RepoRule = { repo: string; exec: ProviderName; maxTurns: number; autoMerge: boolean; branch: string };

const REPO_PATTERNS: Record<string, RegExp> = {
  "f-speed": /\bf[\s_-]?speed/i,
  derbi: /\bderb[iİı]/i,
  arena: /\barena/i,
  "reset-night": /\breset[\s_-]?night/i,
  "f-trade": /\bf[\s_-]?trade/i,
  nova: /\bnova\b/i,
  katip: /\bk[aâ]tip/i,
};

export function repoExecutors(): Map<string, ProviderName> {
  const raw = (process.env.APEX_REPO_EXECUTOR ?? "F-SPEED=openai").trim();
  const out = new Map<string, ProviderName>();
  if (!raw || raw.toLowerCase() === "none") return out;
  for (const part of raw.split(",")) {
    const [repo, exec] = part.split("=").map(s => s?.trim());
    if (repo && exec) out.set(repo.toLowerCase(), exec.toLowerCase() as ProviderName);
  }
  return out;
}

const fold = (s: string) => s.toLocaleLowerCase("tr").replace(/ı/g, "i").replace(/ğ/g, "g").replace(/ü/g, "u").replace(/ş/g, "s").replace(/ö/g, "o").replace(/ç/g, "c");
const FIX_RE = /(düzelt|duzelt|hata|bug|fix|onar|sorun|bozuk|çalışmıyor|calismiyor|çök)/i;
const STOP = new Set(["f", "speed", "fspeed", "de", "da", "ve", "bir", "bu", "su", "icin", "ile", "oyun", "oyunu", "oyununa", "oyununda", "yap", "ekle", "lutfen", "apex", "chatgpt", "gpt"]);

/** Readable, stable branch name for a task: feature/<konu>-<id6> or fix/<konu>-<id6>. */
export function taskBranchName(taskId: string, instruction: string): string {
  const kind = FIX_RE.test(instruction) ? "fix" : "feature";
  const words = fold(instruction).replace(/[^a-z0-9]+/g, " ").split(" ").filter(w => w.length > 1 && !STOP.has(w)).slice(0, 4);
  const slug = words.join("-").slice(0, 32).replace(/-+$/, "") || "gorev";
  return `${kind}/${slug}-${(taskId || "gorev").replace(/[^a-z0-9]/gi, "").slice(0, 6).toLowerCase()}`;
}

/** Rule for an order that names one of the configured repos, or null. */
export function repoRuleFor(taskId: string, instruction: string): RepoRule | null {
  for (const [repo, exec] of repoExecutors()) {
    const re = REPO_PATTERNS[repo] ?? new RegExp(`\\b${repo.replace(/[^a-z0-9]/g, "[\\s_-]?")}`, "i");
    if (!re.test(instruction)) continue;
    const name = repo.toUpperCase();
    return {
      repo: name, exec,
      maxTurns: Math.max(1, Number(process.env.APEX_REPO_TASK_MAX_TURNS || 8)),
      autoMerge: process.env.APEX_REPO_AUTO_MERGE === "true",
      branch: taskBranchName(taskId, instruction),
    };
  }
  return null;
}

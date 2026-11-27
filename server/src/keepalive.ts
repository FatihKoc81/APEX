import { db } from "./db.js";
import { log } from "./logger.js";

/**
 * Render's free tier spins the service down after ~15 minutes without inbound HTTP traffic,
 * which kills a running agent task (and the ephemeral SQLite file with it). While a task is
 * queued or running, ping our own public URL so the instance stays awake.
 */
const extraWork: Array<() => boolean> = [];
/** Other in-memory work (e.g. film dub scripts being prepared) that must keep the instance awake. */
export function registerActivity(fn: () => boolean) { extraWork.push(fn); }

export function hasActiveTasks(): boolean {
  if (extraWork.some(fn => { try { return fn(); } catch { return false; } })) return true;
  const row = db.prepare("SELECT COUNT(*) AS n FROM tasks WHERE status IN ('queued','running')").get() as { n: number };
  return row.n > 0;
}

export async function keepAliveTick(baseUrl: string | undefined = process.env.RENDER_EXTERNAL_URL): Promise<boolean> {
  if (!baseUrl?.trim() || !hasActiveTasks()) return false;
  try {
    await fetch(`${baseUrl.trim().replace(/\/+$/, "")}/health`, { signal: AbortSignal.timeout(20_000) });
    return true;
  } catch (e: any) {
    log.warn("keepalive.failed", { error: String(e?.name || "error") });
    return false;
  }
}

export function startKeepAlive(intervalMs = Number(process.env.APEX_KEEPALIVE_MS || 5 * 60_000)) {
  const timer = setInterval(() => { void keepAliveTick(); }, intervalMs);
  timer.unref();
  return timer;
}
